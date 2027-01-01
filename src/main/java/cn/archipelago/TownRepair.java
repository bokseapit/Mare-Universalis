package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.ExplosionEvent;

/**
 * Progressive post-damage harbor & town building restoration.
 * Records structural blocks destroyed inside settled ports/towns (by cannonballs, explosions, or combat),
 * ignores all player-placed blocks as well as workstations/valuables/multi-part blocks to prevent duplication,
 * and once a town experiences no new destruction for a calm cooldown (90s) and is not under active siege,
 * gradually rebuilds damaged structures bottom-up at a steady, natural pace (1 block every 5 seconds).
 */
final class TownRepair extends SavedData {
    private static final String SAVE_NAME = "archipelago_town_repair";
    private static final Factory<TownRepair> FACTORY = new Factory<>(TownRepair::new, (t, r) -> new TownRepair(t));

    static final long CALM_DELAY_TICKS = 1800L; // 90 seconds without new damage before restoration begins
    static final long REPAIR_INTERVAL_TICKS = 100L; // 5 seconds between live restoration steps
    private static final int MAX_BLOCKS_PER_SITE = 512;
    private static final int MAX_PLAYER_PLACED_PER_SITE = 4096;
    private static final int LIVE_RESTORE_PER_STEP = 1; // 1 block every 5s (~12 blocks/min)
    private static final int RESTORE_PER_SECOND = 2; // Legacy batch budget for deterministic GameTest helper

    final CompoundTag root;

    TownRepair() { this(new CompoundTag()); }
    TownRepair(CompoundTag t) { root = t; }

    static TownRepair get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        return root.copy();
    }

    private CompoundTag sites() {
        return Campaign.section(root, "sites");
    }

    /**
     * 2.11.11 Excludes workstations, mod crafting stations/ship parts, multi-part blocks, falling blocks,
     * temporary utilities, and valuable mineral/ore blocks so TownRepair only rebuilds town architecture
     * and can never duplicate placed or mined utility/valuable items.
     */
    static boolean isRestorable(ServerLevel l, BlockPos pos, BlockState state) {
        if (state == null || state.isAir() || !state.getFluidState().isEmpty()) return false;
        if (pos.getY() < IslandLayout.SEA_LEVEL || pos.getY() > IslandLayout.PLAZA_Y + 48) return false;
        if (state.hasBlockEntity()) return false;
        Block b = state.getBlock();
        // Multi-part or falling blocks corrupt/duplicate if restored cell-by-cell
        if (b instanceof DoorBlock || b instanceof DoublePlantBlock || b instanceof BedBlock || b instanceof FallingBlock) {
            return false;
        }
        // Mod interactive benches & ship parts (no BlockEntity, must never be duplicated!)
        if (state.is(Rig.OCCULT_ALTAR.get()) || state.is(Rig.ASTRAL_FORGE.get())
            || state.is(Rig.GUN.get()) || state.is(Rig.HELM.get())
            || state.is(Rig.KEEL.get()) || state.is(Rig.LOCKER.get())
            || state.is(Rig.NET.get())
            || net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getNamespace().equals(Archipelago.ID)) {
            return false;
        }
        // Fire, foliage, crops, snow/ice, loose utilities & redstone fixtures
        if (state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
            || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.TALL_GRASS)
            || state.is(BlockTags.CROPS) || state.is(BlockTags.SMALL_FLOWERS)
            || state.is(BlockTags.SAPLINGS) || state.is(BlockTags.LEAVES)
            || state.is(BlockTags.RAILS) || state.is(BlockTags.CANDLES)
            || state.is(BlockTags.BANNERS) || state.is(BlockTags.WOOL_CARPETS)
            || state.is(BlockTags.BUTTONS) || state.is(BlockTags.PRESSURE_PLATES)
            || state.is(BlockTags.ANVIL)) {
            return false;
        }
        // Workstations, temporary fixtures & player utility blocks
        if (state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.SMITHING_TABLE)
            || state.is(Blocks.CARTOGRAPHY_TABLE) || state.is(Blocks.FLETCHING_TABLE)
            || state.is(Blocks.LOOM) || state.is(Blocks.STONECUTTER)
            || state.is(Blocks.GRINDSTONE) || state.is(Blocks.COMPOSTER)
            || state.is(Blocks.CAULDRON) || state.is(Blocks.WATER_CAULDRON)
            || state.is(Blocks.LAVA_CAULDRON) || state.is(Blocks.POWDER_SNOW_CAULDRON)
            || state.is(Blocks.RESPAWN_ANCHOR) || state.is(Blocks.LODESTONE)
            || state.is(Blocks.SCAFFOLDING) || state.is(Blocks.TNT)
            || state.is(Blocks.TORCH) || state.is(Blocks.WALL_TORCH)
            || state.is(Blocks.SOUL_TORCH) || state.is(Blocks.SOUL_WALL_TORCH)
            || state.is(Blocks.REDSTONE_TORCH) || state.is(Blocks.REDSTONE_WALL_TORCH)
            || state.is(Blocks.LEVER) || state.is(Blocks.REDSTONE_WIRE)
            || state.is(Blocks.REPEATER) || state.is(Blocks.COMPARATOR)
            || state.is(Blocks.TRIPWIRE) || state.is(Blocks.TRIPWIRE_HOOK)
            || state.is(Blocks.SNOW) || state.is(Blocks.ICE) || state.is(Blocks.FROSTED_ICE)
            || state.is(Blocks.SLIME_BLOCK) || state.is(Blocks.HONEY_BLOCK)) {
            return false;
        }
        // Valuable mineral, ore & storage blocks (blocks infinite resource farming/duplication)
        if (state.is(Blocks.GOLD_BLOCK) || state.is(Blocks.IRON_BLOCK)
            || state.is(Blocks.DIAMOND_BLOCK) || state.is(Blocks.EMERALD_BLOCK)
            || state.is(Blocks.NETHERITE_BLOCK) || state.is(Blocks.LAPIS_BLOCK)
            || state.is(Blocks.REDSTONE_BLOCK) || state.is(Blocks.COAL_BLOCK)
            || state.is(Blocks.AMETHYST_BLOCK) || state.is(Blocks.BUDDING_AMETHYST)
            || state.is(Blocks.AMETHYST_CLUSTER)
            || state.is(Blocks.RAW_IRON_BLOCK) || state.is(Blocks.RAW_COPPER_BLOCK) || state.is(Blocks.RAW_GOLD_BLOCK)
            || state.is(Blocks.OBSIDIAN) || state.is(Blocks.CRYING_OBSIDIAN) || state.is(Blocks.ANCIENT_DEBRIS)
            || state.is(BlockTags.COAL_ORES) || state.is(BlockTags.IRON_ORES) || state.is(BlockTags.COPPER_ORES)
            || state.is(BlockTags.GOLD_ORES) || state.is(BlockTags.REDSTONE_ORES) || state.is(BlockTags.LAPIS_ORES)
            || state.is(BlockTags.DIAMOND_ORES) || state.is(BlockTags.EMERALD_ORES)) {
            return false;
        }
        return state.getDestroySpeed(l, pos) >= 0f;
    }

    static boolean tracksEdit(ServerLevel level,WorldChart.Site site,BlockPos pos) {
        var data=get(level).sites().getCompound(site.key());
        String key=Long.toString(pos.asLong());
        return data.getCompound("playerPlaced").contains(key) || data.getCompound("blocks").contains(key);
    }

    /** Records a player-placed position inside a settled site so breaking/blasting it never restores it. */
    static void markPlayerPlaced(ServerLevel l, BlockPos pos, BlockState placedState) {
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var site = WorldChart.of(l.getSeed()).at(pos.getX(), pos.getZ());
        if (site == null || site.frontier()) return;
        var data = get(l);
        var siteTag = Campaign.section(data.sites(), site.key());
        var blocks = siteTag.getCompound("blocks");
        var placed = Campaign.section(siteTag, "playerPlaced");
        markSinglePlaced(blocks, placed, pos);
        if (placedState != null && (placedState.getBlock() instanceof DoorBlock || placedState.getBlock() instanceof DoublePlantBlock)) {
            markSinglePlaced(blocks, placed, pos.above());
        }
        data.setDirty();
    }

    private static void markSinglePlaced(CompoundTag blocks, CompoundTag placed, BlockPos pos) {
        String pk = Long.toString(pos.asLong());
        if (blocks.contains(pk)) return; // Preserve pending original town block if player built into an existing crater
        if (placed.size() >= MAX_PLAYER_PLACED_PER_SITE) {
            var it = placed.getAllKeys().iterator();
            if (it.hasNext()) placed.remove(it.next());
        }
        placed.putBoolean(pk, true);
    }

    private static boolean consumePlayerPlaced(TownRepair data, CompoundTag siteTag, BlockPos pos, BlockState state) {
        if (!siteTag.contains("playerPlaced")) return false;
        var placed = siteTag.getCompound("playerPlaced");
        String pk = Long.toString(pos.asLong());
        boolean hit = placed.contains(pk);
        if (hit) placed.remove(pk);
        if (state != null && state.getBlock() instanceof DoorBlock && state.hasProperty(DoorBlock.HALF)) {
            BlockPos other = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos.above() : pos.below();
            String ok = Long.toString(other.asLong());
            if (placed.contains(ok)) {
                placed.remove(ok);
                hit = true;
            }
        }
        if (hit) data.setDirty();
        return hit;
    }

    static boolean isPlayerPlaced(ServerLevel l, BlockPos pos) {
        var site = WorldChart.of(l.getSeed()).at(pos.getX(), pos.getZ());
        if (site == null || site.frontier()) return false;
        var sites = get(l).sites();
        if (!sites.contains(site.key())) return false;
        return sites.getCompound(site.key()).getCompound("playerPlaced").contains(Long.toString(pos.asLong()));
    }

    static void onBlockPlace(BlockEvent.EntityPlaceEvent e) {
        if (e.isCanceled() || !(e.getLevel() instanceof ServerLevel l)
            || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (!(e.getEntity() instanceof Player)) return;
        if (e instanceof BlockEvent.EntityMultiPlaceEvent multi) {
            for (var snap : multi.getReplacedBlockSnapshots()) {
                BlockPos p = snap.getPos();
                markPlayerPlaced(l, p, l.getBlockState(p));
            }
            return;
        }
        markPlayerPlaced(l, e.getPos(), e.getPlacedBlock());
    }

    /** Records a damaged block inside a settled harbor/town and resets that town's calm timer. */
    static boolean recordBlock(ServerLevel l, BlockPos pos, BlockState state) {
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return false;
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(pos.getX(), pos.getZ());
        if (site == null || site.frontier()) return false;
        var data = get(l);
        var siteTag = Campaign.section(data.sites(), site.key());
        // Never restore blocks placed by players (even if later broken or blasted!)
        if (consumePlayerPlaced(data, siteTag, pos, state)) return false;
        if (!isRestorable(l, pos, state)) return false;
        siteTag.putLong("lastDamage", WorldTime.now(l));
        var blocks = Campaign.section(siteTag, "blocks");
        String pk = Long.toString(pos.asLong());
        if (!blocks.contains(pk)) {
            if (blocks.size() >= MAX_BLOCKS_PER_SITE) {
                data.setDirty();
                return false;
            }
            var entry = new CompoundTag();
            entry.putLong("pos", pos.asLong());
            entry.put("state", NbtUtils.writeBlockState(state));
            blocks.put(pk, entry);
        }
        data.setDirty();
        return true;
    }

    static void onExplosion(ExplosionEvent.Detonate e) {
        if (!(e.getLevel() instanceof ServerLevel l)
            || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        for (var pos : e.getAffectedBlocks()) {
            if (!l.hasChunkAt(pos)) continue;
            var state = l.getBlockState(pos);
            if (!state.isAir()) recordBlock(l, pos, state);
        }
    }

    static void onBlockBreak(BlockEvent.BreakEvent e) {
        if (e.isCanceled() || !(e.getLevel() instanceof ServerLevel l)
            || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var pos = e.getPos();
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(pos.getX(), pos.getZ());
        if (site == null || site.frontier()) return;
        // Respect players renovating their own purchased urban house or shop
        if (e.getPlayer() != null && RealEstate.ownsAt(l, site, pos, e.getPlayer().getUUID())) {
            var data = get(l);
            var sites = data.sites();
            if (sites.contains(site.key())) consumePlayerPlaced(data, sites.getCompound(site.key()), pos, e.getState());
            return;
        }
        recordBlock(l, pos, e.getState());
    }

    /** Returns how many damaged blocks are currently awaiting gradual restoration at a site. */
    static int pendingCount(ServerLevel l, String siteKey) {
        var sites = get(l).sites();
        if (!sites.contains(siteKey)) return 0;
        return sites.getCompound(siteKey).getCompound("blocks").size();
    }

    /** 2.1.0 Marks a newly conquered site (numerical or live) with a randomized post-conquest ruin level (28–65%). */
    static void markConquestDamage(ServerLevel l, WorldChart.Site site, long seed) {
        if (site == null || site.frontier()) return;
        var data = get(l);
        var siteTag = Campaign.section(data.sites(), site.key());
        long now = WorldTime.now(l);
        if (siteTag.getLong("conquestMarkedTick") == now && siteTag.getInt("conquestRuinPct") > 0) return;
        var rng = new Random(SeaTerrain.mix(seed ^ 0x41B9C3L, site.x(), site.z()));
        int pct = 28 + rng.nextInt(38); // 28%..65% randomized post-conquest ruin severity
        siteTag.putInt("conquestRuinPct", pct);
        siteTag.putLong("conquestSeed", seed);
        siteTag.putBoolean("conquestRealized", false);
        siteTag.putLong("conquestMarkedTick", now);
        siteTag.putLong("lastDamage", now);
        data.setDirty();
    }

    static int conquestRuinPct(ServerLevel l, String siteKey) {
        var sites = get(l).sites();
        if (!sites.contains(siteKey)) return 0;
        return sites.getCompound(siteKey).getInt("conquestRuinPct");
    }

    static boolean isUnderRepair(ServerLevel l, String siteKey) {
        var sites = get(l).sites();
        if (!sites.contains(siteKey)) return false;
        var st = sites.getCompound(siteKey);
        return st.getInt("conquestRuinPct") > 0 || !st.getCompound("blocks").isEmpty();
    }

    /**
     * 2.1.0 Materializes randomized post-conquest battle scars onto loaded island structures so the player
     * observes the conquered settlement in a damaged & actively repairing state!
     */
    static int realizeConquestDamage(ServerLevel l, WorldChart.Site site) {
        if (site == null || site.frontier()) return 0;
        var data = get(l);
        var sites = data.sites();
        if (!sites.contains(site.key())) return 0;
        var siteTag = sites.getCompound(site.key());
        int ruinPct = siteTag.getInt("conquestRuinPct");
        if (ruinPct <= 0 || siteTag.getBoolean("conquestRealized")) return 0;
        var center = new BlockPos(site.x(), IslandLayout.PLAZA_Y + 1, site.z());
        if (!l.hasChunkAt(center)) return 0;

        var rng = new Random(SeaTerrain.mix(siteTag.getLong("conquestSeed") ^ 0x7E31L, site.x(), site.z()));
        int targetScars = Math.clamp(ruinPct / 2, 12, 36);
        int radius = site.resource() ? 22 : site.capital() ? 38 : 28;
        var blocks = Campaign.section(siteTag, "blocks");
        var chosen = new HashSet<Long>();
        int scarred = 0;

        for (int attempt = 0; attempt < targetScars * 18 && scarred < targetScars; attempt++) {
            int dx = rng.nextInt(radius * 2 + 1) - radius;
            int dz = rng.nextInt(radius * 2 + 1) - radius;
            int dy = 1 + rng.nextInt(10);
            var pos = new BlockPos(site.x() + dx, IslandLayout.PLAZA_Y + dy, site.z() + dz);
            if (!l.hasChunkAt(pos) || !chosen.add(pos.asLong())) continue;
            var state = l.getBlockState(pos);
            if (!isRestorable(l, pos, state)) continue;
            if (state.is(Rig.GUN.get()) || state.is(Rig.HELM.get()) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT)) continue;
            String pk = Long.toString(pos.asLong());
            if (!blocks.contains(pk) && blocks.size() < MAX_BLOCKS_PER_SITE) {
                var entry = new CompoundTag();
                entry.putLong("pos", pos.asLong());
                entry.put("state", NbtUtils.writeBlockState(state));
                entry.putBoolean("conquestScar", true);
                blocks.put(pk, entry);
            }
            BlockState scar = rng.nextInt(100) < 62 ? Blocks.AIR.defaultBlockState()
                : (rng.nextBoolean() ? Blocks.CRACKED_STONE_BRICKS.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState());
            if (l.setBlock(pos, scar, Block.UPDATE_ALL)) {
                l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, pos.getX() + 0.5, pos.getY() + 0.7, pos.getZ() + 0.5,
                    2, 0.2, 0.25, 0.2, 0.01);
                scarred++;
            }
        }
        siteTag.putBoolean("conquestRealized", true);
        siteTag.putLong("lastDamage", WorldTime.now(l));
        data.setDirty();
        return scarred;
    }

    static void tick(ServerLevel l) {
        if (WorldTime.now(l) % REPAIR_INTERVAL_TICKS != 0) return;
        tickWithDelay(l, CALM_DELAY_TICKS, LIVE_RESTORE_PER_STEP);
    }

    /** Package-private helper allowing deterministic GameTest verification of gradual repair behavior. */
    static int tickWithDelay(ServerLevel l, long calmDelayTicks) {
        return tickWithDelay(l, calmDelayTicks, RESTORE_PER_SECOND);
    }

    static int tickWithDelay(ServerLevel l, long calmDelayTicks, int maxBlocksPerSite) {
        var data = get(l);
        var sites = data.sites();
        if (sites.isEmpty()) return 0;
        long now = WorldTime.now(l);
        var chart = WorldChart.of(l.getSeed());
        var sieges = Sieges.get(l);
        var blockLookup = l.holderLookup(Registries.BLOCK);
        int totalRestored = 0;
        boolean dirty = false;

        for (String siteKey : new ArrayList<>(sites.getAllKeys())) {
            var siteTag = sites.getCompound(siteKey);
            WorldChart.Site site = Sieges.siteByKey(chart, siteKey);
            // 2.1.0 When the player visits a numerically conquered site, materialize its randomized battle scars first!
            if (site != null && siteTag.getInt("conquestRuinPct") > 0 && !siteTag.getBoolean("conquestRealized")) {
                var center = new BlockPos(site.x(), IslandLayout.PLAZA_Y + 1, site.z());
                if (l.hasChunkAt(center) && l.hasNearbyAlivePlayer(site.x(), IslandLayout.PLAZA_Y + 1, site.z(), 180.0)) {
                    realizeConquestDamage(l, site);
                    dirty = true;
                }
            }
            var blocks = siteTag.getCompound("blocks");
            if (blocks.isEmpty()) {
                if (siteTag.getCompound("playerPlaced").isEmpty()
                    && (siteTag.getInt("conquestRuinPct") <= 0 || siteTag.getBoolean("conquestRealized"))) {
                    sites.remove(siteKey);
                    dirty = true;
                }
                continue;
            }
            if (now - siteTag.getLong("lastDamage") < calmDelayTicks) continue;

            // Pause building restoration if a siege is actively raging at this port
            if (site != null && sieges.siegeAt(site) != null) continue;

            // Sort candidates bottom-up (lowest Y first) so foundations/walls rebuild before roofs & fixtures
            List<String> keys = new ArrayList<>(blocks.getAllKeys());
            keys.sort(Comparator.comparingInt(k -> BlockPos.of(blocks.getCompound(k).getLong("pos")).getY()));

            int repairedHere = 0;
            for (String k : keys) {
                if (repairedHere >= maxBlocksPerSite) break;
                var entry = blocks.getCompound(k);
                var pos = BlockPos.of(entry.getLong("pos"));
                if (!l.hasChunkAt(pos)) continue;

                BlockState saved = NbtUtils.readBlockState(blockLookup, entry.getCompound("state"));
                if (saved.isAir() || !isRestorable(l, pos, saved)) {
                    blocks.remove(k);
                    dirty = true;
                    continue;
                }
                BlockState current = l.getBlockState(pos);
                if (current.equals(saved)) {
                    blocks.remove(k);
                    dirty = true;
                    continue;
                }
                // Defer if an entity is currently occupying a solid block's space
                if (!saved.getCollisionShape(l, pos).isEmpty()
                    && !l.getEntitiesOfClass(LivingEntity.class, new AABB(pos)).isEmpty()) {
                    continue;
                }
                // Only rebuild into empty/fire/replaceable space OR conquest battle-scar blocks (cracked brick/cobble)
                boolean isScar = entry.getBoolean("conquestScar")
                    && (current.is(Blocks.CRACKED_STONE_BRICKS) || current.is(Blocks.COBBLESTONE));
                if (!isScar && !current.isAir() && !current.is(Blocks.FIRE) && !current.is(Blocks.SOUL_FIRE) && !current.canBeReplaced()) {
                    blocks.remove(k);
                    dirty = true;
                    continue;
                }
                if (l.getBlockState(pos.above()).is(Blocks.FIRE)) {
                    l.removeBlock(pos.above(), false);
                }
                if (l.setBlock(pos, saved, Block.UPDATE_ALL)) {
                    var snd = saved.getSoundType(l, pos, null).getPlaceSound();
                    l.playSound(null, pos, snd, SoundSource.BLOCKS, 0.55f, 0.95f + l.random.nextFloat() * 0.2f);
                    l.sendParticles(ParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5, 4, 0.25, 0.25, 0.25, 0.02);
                    l.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5, 2, 0.3, 0.25, 0.3, 0.01);
                    blocks.remove(k);
                    repairedHere++;
                    totalRestored++;
                    dirty = true;
                }
            }
            if (blocks.isEmpty() && siteTag.getCompound("playerPlaced").isEmpty()
                && (siteTag.getInt("conquestRuinPct") <= 0 || siteTag.getBoolean("conquestRealized"))) {
                sites.remove(siteKey);
                dirty = true;
            }
        }
        if (dirty) data.setDirty();
        return totalRestored;
    }
}
