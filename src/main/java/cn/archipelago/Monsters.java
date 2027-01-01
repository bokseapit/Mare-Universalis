package cn.archipelago;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import dev.ryanhcode.sable.Sable;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDropsEvent;

public final class Monsters {
    static final String TAG = "archipelago_monster";
    private static final String ROSTER_TAG = "archipelago_monster_roster";
    private static final String WILD_TAG = "archipelago_monster_wild";
    private static final int RUIN_WARDEN = 5;
    private static final int SEA_KING = 9;
    private static final int SEA_AREA_RADIUS = 220;
    static final int WILD_REFRESH_TICKS = 900; // Land & dungeon cadence (45s)
    static final int SEA_REFRESH_TICKS = 1200; // 2.15.16 Slightly livelier open-sea monster cadence (60s)
    static final int SEA_AREA_CAP = 4;         // 2.15.16 Slightly higher open-sea cap (max 4 per 220-block sea zone)
    static final int LAND_SITE_CAP = 7;
    static final int DOCK_DROWNED_REFRESH_TICKS = 160; // 2.13.0 Nighttime vanilla Drowned cadence near docks (8s)
    static final int DOCK_DROWNED_CAP = 6;             // 2.13.0 Max vanilla Drowned per dock water zone
    private static final int[] LEGACY_KINDS = {6, 7, 8, 2, 3, 9, 2};

    private record Kind(String name, Supplier<? extends EntityType<? extends Mob>> type, double scale,
                        int health, int attack, int armor, int xp, int silver, int rep, int honor,
                        boolean sea, boolean boss, int variant) {}

    private static final List<Kind> KINDS = List.of(
        new Kind("古墓铁卫", CustomMonsters.STONE_COLOSSUS, 1.05, 94, 13, 13, 40, 72, 8, 5, false, false, 0),
        new Kind("渊雾行者", CustomMonsters.MIST_WRAITH, 1.05, 82, 12, 7, 42, 72, 8, 5, false, false, 0),
        new Kind("裂岩魔像", CustomMonsters.STONE_COLOSSUS, 1.32, 130, 15, 15, 48, 88, 9, 6, false, false, 1),
        new Kind("遗迹影剑士", CustomMonsters.MIST_WRAITH, 1.02, 90, 14, 8, 45, 78, 8, 5, false, false, 1),
        new Kind("失控炼金傀儡", CustomMonsters.STONE_COLOSSUS, 1.24, 118, 14, 14, 50, 88, 9, 6, false, false, 2),
        new Kind("沉眠守碑人", CustomMonsters.MIST_WRAITH, 1.48, 226, 17, 17, 122, 138, 12, 8, false, true, 2),
        new Kind("沧海巨兽", () -> EntityType.GUARDIAN, 2.50, 196, 16, 12, 84, 98, 10, 6, true, false, 0),
        new Kind("沧渊海蛟", CustomMonsters.ABYSS_SERPENT, 1.55, 180, 16, 13, 88, 104, 10, 6, true, false, 0),
        new Kind("海渊巨像", CustomMonsters.TIDE_TITAN, 1.65, 242, 18, 16, 102, 118, 11, 7, true, false, 0),
        new Kind("深渊海妖王", () -> EntityType.ELDER_GUARDIAN, 2.95, 328, 20, 16, 160, 160, 14, 9, true, true, 0),
        new Kind("玄铁镇海偶", CustomMonsters.STONE_COLOSSUS, 1.38, 150, 16, 17, 70, 102, 10, 6, false, false, 3),
        new Kind("礁牙海蜥", CustomMonsters.REEF_DRAKE, 1.15, 102, 14, 10, 48, 82, 9, 5, false, false, 0),
        new Kind("赤岩炎兽", CustomMonsters.REEF_DRAKE, 1.30, 126, 16, 12, 60, 95, 9, 6, false, false, 1),
        new Kind("白骨海龙", CustomMonsters.ABYSS_SERPENT, 1.75, 216, 18, 14, 98, 112, 11, 7, true, false, 1),
        new Kind("幽灵船长", CustomMonsters.TIDE_TITAN, 1.55, 202, 17, 15, 94, 112, 11, 7, true, false, 1),
        new Kind("雷翼魔鳐", CustomMonsters.STORM_RAY, 1.65, 188, 17, 11, 92, 105, 10, 6, true, false, 0),
        new Kind("渊潮教徒", CustomMonsters.ABYSSAL_CULTIST, 1.05, 118, 14, 10, 64, 95, 9, 6, false, false, 0),
        new Kind("渊潮潮祭司", CustomMonsters.ABYSSAL_CULTIST, 1.14, 158, 16, 12, 84, 124, 11, 8, false, false, 1),
        new Kind("渊潮大祭司", CustomMonsters.ABYSSAL_CULTIST, 1.28, 252, 19, 16, 140, 185, 15, 10, false, true, 2),
        new Kind("★深渊潮主 · 渊海古神化身", CustomMonsters.ABYSSAL_LEVIATHAN, 5.0, 1024, 26, 20, 380, 420, 25, 15, true, true, 0),
        // 2.8.0 Three large ship-hunting ocean monsters with hull-splintering attacks & rich occult drops
        new Kind("沧海巨章", CustomMonsters.KRAKEN_MAW, 2.05, 318, 19, 15, 152, 172, 14, 9, true, false, 0),
        new Kind("碎舰冰鲸", CustomMonsters.FROST_WHALE, 2.25, 380, 21, 18, 178, 195, 15, 10, true, false, 0),
        new Kind("溟海三首蛟", CustomMonsters.ABYSSAL_HYDRA, 2.10, 358, 20, 16, 172, 188, 15, 10, true, false, 0)
    );
    static final int KRAKEN_KIND = 20;
    static final int FROST_WHALE_KIND = 21;
    static final int ABYSSAL_HYDRA_KIND = 22;
    private static final int[] WILD_LAND = wildKinds(false);
    private static final int[] WILD_SEA = wildKinds(true);

    private static int[] wildKinds(boolean sea) {
        return java.util.stream.IntStream.range(0, KINDS.size())
            .filter(kind -> kind < 16 || kind >= 20)
            .filter(kind -> KINDS.get(kind).sea() == sea && !KINDS.get(kind).boss()).toArray();
    }

    static boolean isGiantSeaHunter(int kind) {
        return kind == KRAKEN_KIND || kind == FROST_WHALE_KIND || kind == ABYSSAL_HYDRA_KIND
            || kind == SEA_KING || kind == 19;
    }

    public static int kindCount() {
        return KINDS.size();
    }

    public static boolean isSeaMonster(int kind) {
        return kind >= 0 && kind < KINDS.size() && KINDS.get(kind).sea();
    }

    public static boolean isBoss(int kind) {
        return kind >= 0 && kind < KINDS.size() && KINDS.get(kind).boss();
    }

    public static boolean isMonster(Entity entity) {
        return kindOf(entity) >= 0;
    }

    static int kindOf(Entity entity) {
        if (!(entity instanceof Mob mob) || !mob.getPersistentData().contains(TAG)) return -1;
        var data = mob.getPersistentData();
        int kind = data.getInt(TAG);
        if (!data.getBoolean(ROSTER_TAG)) {
            return kind >= 0 && kind < LEGACY_KINDS.length ? LEGACY_KINDS[kind] : -1;
        }
        return kind >= 0 && kind < KINDS.size() ? kind : -1;
    }

    private static boolean islandOverworld(ServerLevel level) {
        return level.dimension().equals(Level.OVERWORLD)
            && level.getChunkSource().getGenerator() instanceof IslandGenerator;
    }

    private static boolean blocked(Entity entity) {
        if (entity instanceof CustomMonsters.ArchipelagoMonster) return false;
        var type = entity.getType();
        if (type == EntityType.SPIDER || type == EntityType.CAVE_SPIDER || type == EntityType.SILVERFISH
            || type == EntityType.ENDERMITE || type == EntityType.BEE
            || type.is(EntityTypeTags.SENSITIVE_TO_BANE_OF_ARTHROPODS)) return true;
        return entity instanceof Enemy && !isMonster(entity) && !(entity instanceof Folk)
            && type != EntityType.DROWNED && type != EntityType.PHANTOM;
    }

    static void onFinalizeSpawn(FinalizeSpawnEvent event) {
        if (event.getLevel() instanceof ServerLevel level && islandOverworld(level) && blocked(event.getEntity())) {
            event.setSpawnCancelled(true);
            event.setCanceled(true);
        }
    }

    /** 2.4.1 Weak live-monster registry eliminates full-world level.getAllEntities() scans every 20 ticks! */
    static final java.util.Set<Mob> LIVE = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    private static final String DUNGEON_POST = "dungeonPost";

    static void onJoinLevel(EntityJoinLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !islandOverworld(level)) return;
        Entity entity = event.getEntity();
        if (blocked(entity)) {
            event.setCanceled(true);
        } else if (entity instanceof Mob mob && isMonster(mob)) {
            LIVE.add(mob);
            if (!mob.getPersistentData().getBoolean(ROSTER_TAG)) {
                float healthFraction = mob.getHealth() / mob.getMaxHealth();
                configure(mob, kindOf(mob));
                mob.getPersistentData().putBoolean(WILD_TAG, true);
                mob.setHealth(mob.getMaxHealth() * healthFraction);
            }
            if (event.loadedFromDisk() && kindOf(mob) == AbyssalCult.ABYSSAL_BOSS) {
                var stats = KINDS.get(AbyssalCult.ABYSSAL_BOSS);
                var scale = mob.getAttribute(Attributes.SCALE);
                if (scale.getBaseValue() != stats.scale()) {
                    float fraction = mob.getHealth() / mob.getMaxHealth();
                    scale.setBaseValue(stats.scale());
                    mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(stats.health());
                    mob.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(stats.attack());
                    mob.refreshDimensions();
                    mob.setHealth(mob.getMaxHealth() * fraction);
                }
            }
            if (event.loadedFromDisk() && dungeonGuard(mob)) restoreDungeonPost(level, mob);
        }
    }

    private static void restoreDungeonPost(ServerLevel level, Mob mob) {
        var data = mob.getPersistentData();
        BlockPos post = mob.blockPosition();
        if (data.contains(DUNGEON_POST)) {
            post = BlockPos.of(data.getLong(DUNGEON_POST));
        } else if (data.contains(Underground.POCKET_TAG)) {
            var site = Sieges.siteByKey(WorldChart.of(level.getSeed()), data.getString(Underground.SITE_TAG));
            if (site != null) {
                var points = Underground.spawnPoints(site);
                int index = data.getInt(Underground.POCKET_TAG);
                if (index >= 0 && index < points.size()) post = points.get(index);
            }
        }
        setDungeonPost(mob, post);
    }

    private static void setDungeonPost(Mob mob, BlockPos post) {
        mob.getPersistentData().putLong(DUNGEON_POST, post.asLong());
        mob.restrictTo(post, isBoss(kindOf(mob)) ? 9 : 12);
    }

    /**
     * Spawns a monster for a cave, ruin or hunt. Returns null if the kind or location is unsuitable,
     * or if another listener prevents the entity from joining.
     */
    public static Mob spawn(ServerLevel level, int kind, BlockPos pos) {
        return spawn(level, kind, pos, false);
    }

    private static Mob spawn(ServerLevel level, int kind, BlockPos pos, boolean wild) {
        return spawn(level, kind, pos, wild, null);
    }

    static Mob spawnDungeon(ServerLevel level, int kind, BlockPos pos, WorldChart.Site site) {
        return spawn(level, kind, pos, true, site);
    }

    static boolean hasDungeonWarden(ServerLevel level, WorldChart.Site site) {
        for (Mob entity : LIVE) {
            if (entity != null && entity.level() == level && entity.isAlive() && !entity.isRemoved()
                && kindOf(entity) == RUIN_WARDEN
                && site.key().equals(entity.getPersistentData().getString(Underground.SITE_TAG))) return true;
        }
        return false;
    }

    /** 2.3.0 Spatial anti-clumping guard: returns true if >= maxLocal custom monsters already occupy a small pocket around pos! */
    static boolean hasLocalCrowd(ServerLevel level, BlockPos pos, double radius, int maxLocal) {
        var box = new net.minecraft.world.phys.AABB(pos).inflate(radius, 8.0, radius);
        double r2 = radius * radius;
        int n = 0;
        for (var mob : level.getEntitiesOfClass(Mob.class, box)) {
            if (!mob.isAlive() || !isMonster(mob)) continue;
            double dx = mob.getX() - (pos.getX() + 0.5), dz = mob.getZ() - (pos.getZ() + 0.5);
            if (dx * dx + dz * dz <= r2 && ++n >= maxLocal) return true;
        }
        return false;
    }

    private static Mob spawn(ServerLevel level, int kind, BlockPos pos, boolean wild, WorldChart.Site dungeon) {
        if (kind < 0 || kind >= KINDS.size() || !islandOverworld(level)
            || level.getDifficulty() == Difficulty.PEACEFUL || !level.hasChunkAt(pos)) return null;
        Mob mob = KINDS.get(kind).type().get().create(level);
        if (mob == null) return null;
        mob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, level.random.nextFloat() * 360, 0);
        configure(mob, kind);
        mob.setHealth(mob.getMaxHealth());
        mob.getPersistentData().putBoolean(WILD_TAG, wild);
        if (!wild || dungeon != null) mob.setPersistenceRequired();
        if (dungeon != null) {
            mob.getPersistentData().putString(Underground.SITE_TAG, dungeon.key());
            setDungeonPost(mob, pos);
        }

        var bounds = mob.getBoundingBox();
        BlockPos min = BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ);
        BlockPos max = BlockPos.containing(bounds.maxX - 1e-5, bounds.maxY - 1e-5, bounds.maxZ - 1e-5);
        if (min.getY() < level.getMinBuildHeight() || max.getY() >= level.getMaxBuildHeight()
            || !level.hasChunksAt(min, max) || !level.getWorldBorder().isWithinBounds(bounds)
            || !level.noCollision(mob, bounds) || !level.isUnobstructed(mob)) return null;
        if (isSeaMonster(kind)) {
            for (BlockPos block : BlockPos.betweenClosed(min, max)) {
                if (kind == AbyssalCult.ABYSSAL_BOSS && block.getY() >= IslandLayout.SEA_LEVEL) continue;
                if (!Slipway.openWater(level.getBlockState(block))) return null;
            }
        } else if (level.containsAnyLiquid(bounds)) {
            return null;
        }
        if (level.addFreshEntity(mob)) {
            LIVE.add(mob);
            return mob;
        }
        return null;
    }

    private static void configure(Mob mob, int kind) {
        Kind stats = KINDS.get(kind);
        mob.getPersistentData().putInt(TAG, kind);
        mob.getPersistentData().putBoolean(ROSTER_TAG, true);
        mob.setCustomName(Component.literal(stats.name()).withStyle(ChatFormatting.LIGHT_PURPLE));
        mob.setCustomNameVisible(true);
        mob.getAttribute(Attributes.MAX_HEALTH).setBaseValue(stats.health());
        mob.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(stats.attack());
        mob.getAttribute(Attributes.ARMOR).setBaseValue(stats.armor());
        mob.getAttribute(Attributes.SCALE).setBaseValue(stats.scale());
        mob.refreshDimensions();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            mob.setItemSlot(slot, ItemStack.EMPTY);
            mob.setDropChance(slot, 0);
        }
        if (mob instanceof CustomMonsters.ArchipelagoMonster custom) custom.setVariant(stats.variant());
        switch (kind) {
            case 0 -> mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.27);
            case 1 -> mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.33);
            case 2 -> mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0.90);
            case 3 -> mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.35);
            case 4, 12 -> {
                mob.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, -1, 0, true, false));
                if (kind == 12) mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.35);
            }
            case RUIN_WARDEN -> {
                mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.33);
                mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0.85);
            }
            case 8, 10 -> mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0.95);
            case 11 -> mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.35);
            case 16 -> mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.35);
            case 17 -> mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.33);
            case 18 -> {
                mob.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(0.34);
                mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE).setBaseValue(0.60);
            }
        }
        mob.setCanPickUpLoot(false);
    }

    static boolean farFromCapitals(WorldChart chart, int x, int z) {
        for (var capital : chart.capitals) {
            if (Math.hypot(x - capital.x(), z - capital.z()) < 240) return false;
        }
        return true;
    }

    /** 2.11.5 Safe coastal standoff radius around human-activity islands (capitals, towns, resource outposts, built colonies). */
    static double humanIslandSafeRadius(ServerLevel level, WorldChart.Site site) {
        if (site == null) return 0.0;
        if (site.capital()) return 340.0;
        if (site.frontier()) {
            var col = Colonies.get(level).colony(site.key());
            return col.getInt("builtLevel") >= 1 ? 215.0 : 0.0;
        }
        return site.resource() ? 195.0 : 215.0;
    }

    /** 2.11.5 Returns the nearest human-activity island whose coastal sanctuary (plus extraMargin) contains (x, z), or null in open sea. */
    static WorldChart.Site nearestHumanIsland(ServerLevel level, WorldChart chart, double x, double z, double extraMargin) {
        WorldChart.Site best = null;
        double bestDepth = Double.POSITIVE_INFINITY;
        for (var s : chart.ports()) {
            double lim = humanIslandSafeRadius(level, s) + extraMargin;
            double d = Math.hypot(x - s.x(), z - s.z());
            if (d < lim && d - lim < bestDepth) { bestDepth = d - lim; best = s; }
        }
        for (var s : chart.resources) {
            double lim = humanIslandSafeRadius(level, s) + extraMargin;
            double d = Math.hypot(x - s.x(), z - s.z());
            if (d < lim && d - lim < bestDepth) { bestDepth = d - lim; best = s; }
        }
        for (var s : chart.frontiers) {
            double safe = humanIslandSafeRadius(level, s);
            if (safe <= 0.0) continue;
            double lim = safe + extraMargin;
            double d = Math.hypot(x - s.x(), z - s.z());
            if (d < lim && d - lim < bestDepth) { bestDepth = d - lim; best = s; }
        }
        int tx = (int) Math.floor(x) >> 7;
        int tz = (int) Math.floor(z) >> 7;
        for (int da = -2; da <= 2; da++) {
            for (int db = -2; db <= 2; db++) {
                for (var s : chart.tile(tx + da, tz + db)) {
                    if (!s.resource()) continue;
                    double lim = humanIslandSafeRadius(level, s) + extraMargin;
                    double d = Math.hypot(x - s.x(), z - s.z());
                    if (d < lim && d - lim < bestDepth) { bestDepth = d - lim; best = s; }
                }
            }
        }
        return best;
    }

    /** 2.11.5 True when a sea monster is in coastal waters of a human island or actively retreating seaward. */
    static boolean isRetreatingFromIsland(ServerLevel level, Mob mob) {
        if (mob == null) return false;
        int kind = kindOf(mob);
        if (!isSeaMonster(kind) || kind == 19) return false;
        if (mob.getPersistentData().getLong("seaRetreatUntil") > level.getGameTime()) return true;
        return nearestHumanIsland(level, WorldChart.of(level.getSeed()), mob.getX(), mob.getZ(), 0.0) != null;
    }

    /** 2.11.5 Breaks off pursuit and drives a sea monster seaward away from human-activity islands. */
    static boolean retreatFromHumanIsland(ServerLevel level, WorldChart chart, Mob mob, int kind, long now) {
        if (!isSeaMonster(kind) || kind == 19) return false;
        var data = mob.getPersistentData();
        var near = nearestHumanIsland(level, chart, mob.getX(), mob.getZ(), 0.0);
        double fromX, fromZ;
        if (near != null) {
            data.putLong("seaRetreatUntil", now + 200L);
            data.putDouble("seaRetreatFromX", near.x());
            data.putDouble("seaRetreatFromZ", near.z());
            fromX = near.x();
            fromZ = near.z();
        } else if (data.getLong("seaRetreatUntil") > now) {
            fromX = data.getDouble("seaRetreatFromX");
            fromZ = data.getDouble("seaRetreatFromZ");
        } else {
            return false;
        }
        mob.setTarget(null);
        mob.setLastHurtByMob(null);
        mob.setAggressive(false);
        double dx = mob.getX() - fromX;
        double dz = mob.getZ() - fromZ;
        double len = Math.hypot(dx, dz);
        double nx = len > 1e-3 ? dx / len : 1.0;
        double nz = len > 1e-3 ? dz / len : 0.0;
        double destX = mob.getX() + nx * 46.0;
        double destZ = mob.getZ() + nz * 46.0;
        double destY = Math.min(IslandLayout.SEA_LEVEL - 2.0, mob.getY());
        mob.getNavigation().moveTo(destX, destY, destZ, 1.35);
        if (mob.isInWater() || Slipway.openWater(level.getBlockState(mob.blockPosition()))) {
            Vec3 dir = new Vec3(nx, Math.clamp((destY - mob.getY()) * 0.12, -0.25, 0.25), nz).normalize();
            mob.setDeltaMovement(mob.getDeltaMovement().scale(0.45).add(dir.scale(0.32)));
            float yaw = (float) Math.toDegrees(Math.atan2(-nx, nz));
            mob.setYRot(yaw);
            mob.yBodyRot = yaw;
            mob.yHeadRot = yaw;
        }
        if (level.hasNearbyAlivePlayer(mob.getX(), mob.getY(), mob.getZ(), 72.0)) {
            level.sendParticles(ParticleTypes.BUBBLE_POP, mob.getX(), Math.min(IslandLayout.SEA_LEVEL + 0.2, mob.getY() + 1.0), mob.getZ(), 6, 0.9, 0.4, 0.9, 0.05);
            level.sendParticles(ParticleTypes.SPLASH, mob.getX(), IslandLayout.SEA_LEVEL + 0.3, mob.getZ(), 8, 1.0, 0.2, 1.0, 0.08);
        }
        return true;
    }

    /** 2.15.26 Open-sea monster spawn probability scales gently with player mystic rank while staying bounded overall. */
    static float seaMonsterSpawnChance(ServerLevel level, ServerPlayer player) {
        int rank = player != null ? Arcana.highestRank(Arcana.hero(level, player.getUUID())) : 0;
        return switch (Math.clamp(rank, 0, 3)) {
            case 0 -> 0.46f;
            case 1 -> 0.58f;
            case 2 -> 0.70f;
            default -> 0.82f;
        };
    }

    static int seaAreaCapForPlayer(ServerLevel level, ServerPlayer player) {
        int rank = player != null ? Arcana.highestRank(Arcana.hero(level, player.getUUID())) : 0;
        return rank >= 2 ? SEA_AREA_CAP : Math.max(1, SEA_AREA_CAP - 1);
    }

    static boolean needsTick(ServerLevel level) {
        return level.getGameTime()%20==0 && islandOverworld(level);
    }

    static void tick(ServerLevel level, List<Mob> loadedMonsters) {
        if(!needsTick(level))return;
        long now = level.getGameTime();
        var chart = WorldChart.of(level.getSeed());
        boolean landRefresh = now % WILD_REFRESH_TICKS == 120 && level.getDifficulty() != Difficulty.PEACEFUL;
        boolean seaRefresh = now % SEA_REFRESH_TICKS == 120 && level.getDifficulty() != Difficulty.PEACEFUL;
        boolean refresh = landRefresh || seaRefresh;
        List<Mob> monsters = refresh ? new ArrayList<>() : List.of();
        List<Keel> activeShips = null;
        for (Mob mob : loadedMonsters) {
            if (!mob.isAlive()) continue;
            int kind = kindOf(mob);
            if (kind < 0) continue;
            if (mob.getPersistentData().getBoolean(WILD_TAG) && !mob.getPersistentData().contains(Underground.SITE_TAG)
                && !level.hasNearbyAlivePlayer(mob.getX(), mob.getY(), mob.getZ(), 125)) {
                mob.discard();
                continue;
            }
            if (refresh) monsters.add(mob);
            boolean sea = isSeaMonster(kind);
            if (sea && retreatFromHumanIsland(level, chart, mob, kind, now)) continue;
            retargetNearestVictim(level, mob, sea);
            if (sea) {
                if (activeShips == null) activeShips = Keel.all(level);
                if (!activeShips.isEmpty()) pursueNearbyShip(level, mob, kind, activeShips, now);
            }
            int period = (kind == 1 || kind == 16 || kind == 17 || kind == 18) ? 40 : 60;
            if ((now + mob.getId() * 20L) % period == 0) useSkill(level, mob, kind, activeShips != null ? activeShips : List.of());
        }
        Underground.tick(level);
        if (now % DOCK_DROWNED_REFRESH_TICKS == 60 && level.isNight() && level.getDifficulty() != Difficulty.PEACEFUL) {
            tickNightDockDrowned(level, chart);
        }
        if (!refresh) return;
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || !player.isAlive() || player.getY() > 110) continue;
            tickTrialRealms(level, chart, player, monsters, landRefresh, seaRefresh);
            if (!farFromCapitals(chart, player.getBlockX(), player.getBlockZ())) continue;
            var site = chart.at(player.getBlockX(), player.getBlockZ());
            if (site != null && !site.resource() && !site.frontier()) continue;
            boolean openSea = site == null;
            if (openSea) {
                if (!seaRefresh || level.random.nextFloat() >= seaMonsterSpawnChance(level, player)) continue;
            } else if (!landRefresh) {
                continue;
            }
            int maxSpawn = openSea ? 1 : 2;
            int maxAttempts = openSea ? 3 : 5;
            int spawned = 0;
            for (int attempt = 0; attempt < maxAttempts && spawned < maxSpawn; attempt++) {
                Mob mob = tryRefresh(level, chart, site, player, monsters);
                if (mob != null) {
                    monsters.add(mob);
                    spawned++;
                }
            }
        }
    }

    /** 2.13.0 Boosts nighttime vanilla-strength Drowned spawning in waters around port & resource docks. */
    static int tickNightDockDrowned(ServerLevel level, WorldChart chart) {
        if (!islandOverworld(level) || !level.isNight() || level.getDifficulty() == Difficulty.PEACEFUL) return 0;
        var visited = new java.util.HashSet<String>();
        int total = 0;
        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || !player.isAlive() || player.getY() > 110) continue;
            var site = chart.at(player.getBlockX(), player.getBlockZ());
            if (site == null) {
                double bestD2 = 160.0 * 160.0;
                for (var list : java.util.List.of(chart.capitals, chart.towns, chart.resources)) {
                    for (var s : list) {
                        var wz = s.anchorage();
                        double dx = player.getX() - wz.x(), dz = player.getZ() - wz.z();
                        double d2 = dx * dx + dz * dz;
                        if (d2 < bestD2) { bestD2 = d2; site = s; }
                    }
                }
            }
            if (site == null || site.frontier() || !visited.add(site.key())) continue;
            var wz = site.anchorage();
            double dx = player.getX() - wz.x(), dz = player.getZ() - wz.z();
            double dDockX = player.getX() - site.dockX(), dDockZ = player.getZ() - site.landing();
            if (dx * dx + dz * dz > 160.0 * 160.0 && dDockX * dDockX + dDockZ * dDockZ > 150.0 * 150.0) continue;
            total += spawnDockDrownedNear(level, site, false, 2);
        }
        return total;
    }

    /** Spawns up to maxCount pure vanilla-strength EntityType.DROWNED in dockside harbor anchorage water around site. */
    static int spawnDockDrownedNear(ServerLevel level, WorldChart.Site site, boolean ignoreNightCheck, int maxCount) {
        if (site == null || !islandOverworld(level) || level.getDifficulty() == Difficulty.PEACEFUL) return 0;
        if (!ignoreNightCheck && !level.isNight()) return 0;
        var wz = site.anchorage();
        int cx0 = wz.x(), cz0 = wz.z();
        int r = Math.clamp(wz.radius(), 24, 48);
        var box = new net.minecraft.world.phys.AABB(
            cx0 - r - 16, IslandLayout.SEA_LEVEL - 14, cz0 - r - 16,
            cx0 + r + 16, IslandLayout.SEA_LEVEL + 16, cz0 + r + 16);
        int existing = level.getEntitiesOfClass(net.minecraft.world.entity.monster.Drowned.class, box, LivingEntity::isAlive).size();
        if (existing >= DOCK_DROWNED_CAP) return 0;
        int want = Math.min(maxCount, DOCK_DROWNED_CAP - existing);
        int spawned = 0;
        for (int attempt = 0; attempt < want * 12 && spawned < want; attempt++) {
            int ox = cx0 + level.random.nextIntBetweenInclusive(-r, r);
            int oz = cz0 + level.random.nextIntBetweenInclusive(-r, r);
            BlockPos waterPos = new BlockPos(ox, IslandLayout.SEA_LEVEL - 2, oz);
            if (!level.hasChunkAt(waterPos)) continue;
            if (!Slipway.openWater(level.getBlockState(waterPos))
                || !Slipway.openWater(level.getBlockState(waterPos.above()))) continue;
            if (!ignoreNightCheck) {
                if (level.hasNearbyAlivePlayer(ox + 0.5, waterPos.getY(), oz + 0.5, 10.0)) continue;
                if (!level.hasNearbyAlivePlayer(ox + 0.5, waterPos.getY(), oz + 0.5, 140.0)) continue;
            }
            var drowned = EntityType.DROWNED.create(level);
            if (drowned == null) continue;
            drowned.moveTo(ox + 0.5, waterPos.getY(), oz + 0.5, level.random.nextFloat() * 360.0f, 0.0f);
            if (!level.noCollision(drowned, drowned.getBoundingBox())) continue;
            drowned.finalizeSpawn(level, level.getCurrentDifficultyAt(waterPos),
                net.minecraft.world.entity.MobSpawnType.NATURAL, null);
            if (level.addFreshEntity(drowned)) spawned++;
        }
        return spawned;
    }

    /** 2.3.0 Populates Ocean Trial Realms & Uninhabited Island Trial Realms with diverse, well-spaced monster packs! */
    private static void tickTrialRealms(ServerLevel level, WorldChart chart, ServerPlayer player, List<Mob> monsters,
                                        boolean landRefresh, boolean seaRefresh) {
        var near = Reefs.nearby(level.getSeed(), chart, player.getBlockX(), player.getBlockZ(), 140);
        int[] oceanKinds = {6, 7, 8, 13, 14, 15, 20, 21, 22};
        int[] frontierKinds = {0, 1, 2, 3, 4, 10, 11, 12, 16, 17};
        for (var f : near) {
            if (!f.isTrial()) continue;
            boolean ocean = f.kind() == Reefs.KIND_OCEAN_TRIAL;
            if (ocean && !seaRefresh) continue;
            if (!ocean && !landRefresh) continue;
            if (ocean && nearestHumanIsland(level, chart, f.x(), f.z(), 24.0) != null) continue;
            int cap = ocean ? 4 : 7;
            int maxWave = ocean ? 1 : 2;
            int count = 0;
            boolean hasBoss = false;
            for (Mob m : monsters) {
                double d = Math.hypot(m.getX() - f.x(), m.getZ() - f.z());
                if (d <= 44.0) {
                    count++;
                    if (isBoss(kindOf(m))) hasBoss = true;
                }
            }
            if (count >= cap) continue;
            int wave = 0;
            for (int attempt = 0; attempt < 6 && count < cap && wave < maxWave; attempt++) {
                double ang = level.random.nextDouble() * Math.TAU;
                double dist = 8.0 + level.random.nextDouble() * 18.0;
                int sx = (int) Math.floor(f.x() + Math.cos(ang) * dist);
                int sz = (int) Math.floor(f.z() + Math.sin(ang) * dist);
                int kind;
                if (!hasBoss && level.random.nextInt(ocean ? 7 : 5) == 0) {
                    kind = ocean ? SEA_KING : RUIN_WARDEN;
                } else {
                    int[] pool = ocean ? oceanKinds : frontierKinds;
                    kind = pool[level.random.nextInt(pool.length)];
                }
                BlockPos pos;
                if (isSeaMonster(kind)) {
                    pos = new BlockPos(sx, IslandLayout.SEA_LEVEL - 4, sz);
                } else {
                    int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, sx, sz);
                    pos = new BlockPos(sx, y, sz);
                    if (y < IslandLayout.SEA_LEVEL || !Settlements.safe(level, pos)) continue;
                }
                if (hasLocalCrowd(level, pos, ocean ? 18.0 : 10.0, ocean ? 1 : 2)) continue;
                Mob m = spawn(level, kind, pos, true);
                if (m != null) {
                    monsters.add(m);
                    count++;
                    wave++;
                    if (isBoss(kind)) hasBoss = true;
                }
            }
        }
    }

    private static Mob tryRefresh(ServerLevel level, WorldChart chart, WorldChart.Site site,
                                  ServerPlayer player, List<Mob> monsters) {
        boolean sea = site == null;
        double angle = level.random.nextDouble() * Math.PI * 2;
        double distance = sea ? 44 + level.random.nextInt(42) : 26 + level.random.nextInt(28);
        int x = (int) Math.floor(player.getX() + Math.cos(angle) * distance);
        int z = (int) Math.floor(player.getZ() + Math.sin(angle) * distance);
        var probe = new BlockPos(x, level.getSeaLevel() - 8, z);
        if (!level.hasChunkAt(probe) || !farFromCapitals(chart, x, z) || !Objects.equals(site, chart.at(x, z))) {
            return null;
        }
        if (sea) {
            if (nearestHumanIsland(level, chart, x, z, 45.0) != null) return null;
            if (!Slipway.openWater(level.getBlockState(probe))) return null;
            if (hasLocalCrowd(level, probe, 48.0, 1)) return null;
            int count = 0;
            boolean kingPresent = false;
            for (Mob mob : monsters) {
                int kind = kindOf(mob);
                if (!isSeaMonster(kind) || Math.hypot(mob.getX() - x, mob.getZ() - z) > SEA_AREA_RADIUS) continue;
                count++;
                kingPresent |= kind == SEA_KING;
            }
            if (count >= seaAreaCapForPlayer(level, player)) return null;
            int kind = !kingPresent && level.random.nextInt(12) == 0
                ? SEA_KING : WILD_SEA[level.random.nextInt(WILD_SEA.length)];
            return spawn(level, kind, probe, true);
        }
        if (site.resource() && !Habitat.wild(site, x, z)) return null;
        long count = monsters.stream()
            .filter(mob -> !isSeaMonster(kindOf(mob)) && site.equals(chart.at(mob.getBlockX(), mob.getBlockZ())))
            .count();
        if (count >= LAND_SITE_CAP) return null;
        int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        var pos = new BlockPos(x, y, z);
        if (y < 66 || !Settlements.safe(level, pos) || hasLocalCrowd(level, pos, 11.0, 2)) return null;
        return spawn(level, WILD_LAND[level.random.nextInt(WILD_LAND.length)], pos, true);
    }

    /** Unified monster target eligibility for both land and sea monsters (Folk NPCs & Players, excluding arena/sparring). */
    static boolean dungeonGuard(Entity mob) {
        return mob.getPersistentData().contains(Underground.SITE_TAG);
    }

    static boolean isValidTarget(Mob mob, LivingEntity target, boolean sea) {
        if (mob == null || target == null || target == mob || !target.isAlive() || target.isSpectator()) return false;
        if (sea && mob.level() instanceof ServerLevel sl) {
            if (isRetreatingFromIsland(sl, mob)) return false;
            int k = kindOf(mob);
            if (k != 19 && nearestHumanIsland(sl, WorldChart.of(sl.getSeed()), target.getX(), target.getZ(), 0.0) != null) {
                return false;
            }
        }
        double maxR = sea ? 44.0 : 30.0;
        if (mob.distanceToSqr(target) > maxR * maxR) return false;
        if (dungeonGuard(mob) && (Math.abs(mob.getY() - target.getY()) > 5
            || !mob.isWithinRestriction(target.blockPosition()))) return false;
        if (target instanceof Folk f) {
            if (Tournaments.isArenaFighter(f) || Sparring.busy(f)) return false;
            if (!sea) return true;
            return f.isInWater() || f.onDeck
                || (f.getY() <= IslandLayout.SEA_LEVEL + 10
                    && Slipway.openWater(mob.level().getBlockState(f.blockPosition().below())));
        }
        if (target instanceof Player p) {
            if (p.isCreative() || Sparring.busy(p)) return false;
            if (mob.level() instanceof ServerLevel sl
                && (Tournaments.inActiveMatch(sl, p.getUUID()) || Tournaments.isWatchingBet(sl, p.getUUID()))) return false;
            if (!sea) return true;
            return p.isInWater() || (p.getY() <= IslandLayout.SEA_LEVEL + 12
                && (dev.ryanhcode.sable.Sable.HELPER.getTrackingOrVehicleSubLevel(p) != null
                    || (p.getY() >= IslandLayout.SEA_LEVEL - 1
                        && Slipway.openWater(mob.level().getBlockState(p.blockPosition().below())))));
        }
        return false;
    }

    /** Retargets monsters toward the nearest Folk NPC first (falling back to nearest Player only when no closer NPC is in range). */
    static void retargetNearestVictim(ServerLevel level, Mob mob, boolean sea) {
        if (dungeonGuard(mob)) {
            retargetDungeonGuard(level, mob);
            return;
        }
        double maxR = sea ? 44.0 : 30.0;
        double maxSq = maxR * maxR;
        Folk bestNpc = null;
        double bestNpcSq = maxSq;
        for (Folk f : Folk.ALL_LIVE) {
            if (f.level() != level || !f.isAddedToLevel() || f.isRemoved() || !f.isAlive()) continue;
            double dSq = mob.distanceToSqr(f);
            if (dSq < bestNpcSq && isValidTarget(mob, f, sea)) {
                bestNpcSq = dSq;
                bestNpc = f;
            }
        }
        LivingEntity cur = mob.getTarget();
        if (bestNpc != null) {
            // Switch to nearest NPC whenever no target, or target is a Player, or another NPC is clearly closer!
            if (cur == null || !cur.isAlive() || cur instanceof Player || bestNpcSq < mob.distanceToSqr(cur) * 0.72) {
                mob.setTarget(bestNpc);
            }
            return;
        }
        // No valid NPC nearby -> target nearest eligible Player so solo exploration remains challenging
        if (cur == null || !cur.isAlive() || !isValidTarget(mob, cur, sea)) {
            ServerPlayer bestPlayer = null;
            double bestPSq = maxSq;
            for (ServerPlayer p : level.players()) {
                double dSq = mob.distanceToSqr(p);
                if (dSq < bestPSq && isValidTarget(mob, p, sea)) {
                    bestPSq = dSq;
                    bestPlayer = p;
                }
            }
            if (bestPlayer != null) mob.setTarget(bestPlayer);
        }
    }

    private static void retargetDungeonGuard(ServerLevel level, Mob guard) {
        LivingEntity current = guard.getTarget();
        LivingEntity attacker = guard.getLastHurtByMob();
        if (isValidTarget(guard, attacker, false) && guard.tickCount - guard.getLastHurtByMobTimestamp() < 120
            && guard.hasLineOfSight(attacker)) {
            if (current != attacker) guard.setTarget(attacker);
            return;
        }
        if (isValidTarget(guard, current, false) && guard.getSensing().hasLineOfSight(current)) return;

        LivingEntity closest = null;
        double best = 18 * 18;
        for (var candidate : level.getEntitiesOfClass(LivingEntity.class, guard.getBoundingBox().inflate(18, 5, 18),
            target -> target instanceof Folk || target instanceof ServerPlayer)) {
            double distance = candidate.distanceToSqr(guard);
            if (distance < best && isValidTarget(guard, candidate, false) && guard.getSensing().hasLineOfSight(candidate)) {
                best = distance;
                closest = candidate;
            }
        }
        if (current != closest) guard.setTarget(closest);
    }

    /** 2.15.25 Land & dungeon custom monster combat AI: conflict-free tactical lunges, abyssal blink-steps, and pack alerts! */
    static void stepLandTactics(ServerLevel level, Mob mob) {
        if (!mob.isAlive() || mob.isNoAi() || !islandOverworld(level)) return;
        int kind = kindOf(mob);
        if (kind < 0 || isSeaMonster(kind)) return;
        LivingEntity target = mob.getTarget();
        if (target == null || !target.isAlive() || !isValidTarget(mob, target, false)) return;
        long now = level.getGameTime();
        var data = mob.getPersistentData();
        double distSq = mob.distanceToSqr(target);
        boolean rangedCaster = kind == 1 || kind == 17 || kind == 18;
        boolean agileStriker = kind == 3 || kind == 11 || kind == 12 || kind == 16 || kind == RUIN_WARDEN;
        // Pack alert when freshly hurt (15-block sanctum/dungeon alert radius)
        if (mob.tickCount - mob.getLastHurtByMobTimestamp() <= 14 && mob.getLastHurtByMob() instanceof LivingEntity attacker
            && isValidTarget(mob, attacker, false)) {
            for (var ally : level.getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(15.0, 6.0, 15.0),
                m -> m != mob && m.isAlive() && isMonster(m) && !isSeaMonster(kindOf(m)) && m.getTarget() == null)) {
                if (isValidTarget(ally, attacker, false)) ally.setTarget(attacker);
            }
        }
        Vec3 toTarget = target.position().subtract(mob.position()).multiply(1, 0, 1);
        double len = toTarget.length();
        if (len < 0.2) return;
        Vec3 fwd = toTarget.scale(1.0 / len);
        int side = data.contains("landStrafeDir") ? data.getInt("landStrafeDir") : ((mob.getId() & 1) == 0 ? 1 : -1);
        if (now >= data.getLong("landStrafeFlip")) {
            side = -side;
            data.putInt("landStrafeDir", side);
            data.putLong("landStrafeFlip", now + 55L + level.random.nextInt(45));
        }
        Vec3 lat = new Vec3(-fwd.z * side, 0, fwd.x * side);
        if (rangedCaster) {
            // Strafing is handled conflict-free inside TacticalCombatGoal; High Priest adds a crisp solid-ground abyssal sidestep when cornered!
            if (kind == 18 && distSq < 13.0 && mob.onGround() && now >= data.getLong("landLungeCd")) {
                Vec3 cand = mob.position().add(lat.scale(3.2)).subtract(fwd.scale(2.2));
                BlockPos bp = BlockPos.containing(cand);
                if (BattleDrill.ground(level, bp) && level.noCollision(mob, mob.getBoundingBox().move(cand.subtract(mob.position())))) {
                    data.putLong("landLungeCd", now + 100L);
                    ArcanaVfx.shadowStep(level, mob.position(), cand, 0xd85cff, ParticleTypes.SOUL_FIRE_FLAME);
                    mob.teleportTo(cand.x, bp.getY(), cand.z);
                    mob.getLookControl().setLookAt(target, 45, 40);
                }
            }
        } else if (agileStriker && distSq >= 12.0 && distSq <= 110.0 && mob.onGround() && now >= data.getLong("landLungeCd")) {
            // Agile strikers, cultist zealots & wardens execute a swift flanking lunge every ~4s
            data.putLong("landLungeCd", now + (kind == 16 ? 75L : 85L));
            Vec3 lunge = fwd.scale(kind == 16 ? 0.56 : 0.52).add(lat.scale(0.18));
            mob.setDeltaMovement(lunge.x, 0.24, lunge.z);
            mob.hurtMarked = true;
            if (level.hasNearbyAlivePlayer(mob.getX(), mob.getY(), mob.getZ(), 48.0)) {
                level.sendParticles(kind == 16 ? ParticleTypes.SOUL_FIRE_FLAME : ParticleTypes.CLOUD,
                    mob.getX(), mob.getY() + 0.3, mob.getZ(), 6, 0.3, 0.1, 0.3, 0.04);
            }
        } else if (!rangedCaster && !agileStriker && distSq >= 22.0 && distSq <= 144.0 && mob.onGround() && now >= data.getLong("landLungeCd")) {
            // Heavy colossi / golems surge forward steadily to close gaps
            data.putLong("landLungeCd", now + 100L);
            mob.setDeltaMovement(mob.getDeltaMovement().add(fwd.x * 0.34, 0.12, fwd.z * 0.34));
            mob.hurtMarked = true;
        }
    }

    /** 2.15.16 High-frequency orbiting & strafing sea-monster combat driver (runs every 4t on SeaMonster, 20t on Guardians). */
    static void stepSeaOrbit(ServerLevel level, Mob mob) {
        if (!mob.isAlive() || mob.isNoAi() || !islandOverworld(level)) return;
        int kind = kindOf(mob);
        if (!isSeaMonster(kind)) return;
        long now = level.getGameTime();
        var chart = WorldChart.of(level.getSeed());
        if (retreatFromHumanIsland(level, chart, mob, kind, now)) return;
        var ships = Keel.all(level);
        if (ships.isEmpty()) return;
        pursueNearbyShip(level, mob, kind, ships, now);
    }

    /** 2.15.16 Orbiting & strafing ship engagement: sea monsters circle around vessels instead of stopping dead beside the hull! */
    private static void pursueNearbyShip(ServerLevel level, Mob mob, int kind, List<Keel> ships, long now) {
        double maxSense = isGiantSeaHunter(kind) ? 76.0 : 56.0;
        double bestSq = maxSense * maxSense;
        Keel targetShip = null;
        var chart = WorldChart.of(level.getSeed());
        for (var ship : ships) {
            if (ship.tag.getBoolean("wreck") || ship.tag.getBoolean("underConstruction") || ship.tag.getInt("hp") <= 0) continue;
            // 2.11.5 Do not chase ships inside coastal sanctuary waters of any human-activity island
            if (kind != 19 && nearestHumanIsland(level, chart, ship.position().x, ship.position().z, 0.0) != null) continue;
            double dSq = ship.position().distanceToSqr(mob.position());
            if (dSq < bestSq) {
                bestSq = dSq;
                targetShip = ship;
            }
        }
        if (targetShip == null) return;
        double dist = Math.sqrt(bestSq);
        double halfLen = targetShip.tag.getInt("length") * 0.5;
        // Raise shipboard sea-monster alert whenever a sea beast closes within 56 blocks!
        if (dist <= halfLen + 44.0) {
            targetShip.tag.putLong("seaMonsterAlertUntil", now + 100L);
            targetShip.tag.putInt("seaMonsterId", mob.getId());
        }
        var data = mob.getPersistentData();
        int orbitDir = data.getInt("seaOrbitDir");
        if (orbitDir == 0 || now >= data.getLong("seaOrbitFlip")) {
            orbitDir = (orbitDir == 0) ? ((mob.getId() & 1) == 0 ? 1 : -1) : -orbitDir;
            data.putInt("seaOrbitDir", orbitDir);
            data.putLong("seaOrbitFlip", now + 140L + level.random.nextInt(100));
        }
        // Alternate between wide broadside orbiting (8..16 blocks off hull, great firing arc for crew!) & periodic ramming dives
        boolean giant = isGiantSeaHunter(kind);
        long diveUntil = data.getLong("seaDiveUntil");
        long nextDive = data.getLong("seaNextDive");
        if (nextDive == 0L) {
            nextDive = now + 80L + level.random.nextInt(80);
            data.putLong("seaNextDive", nextDive);
        } else if (now >= nextDive && dist <= halfLen + 26.0) {
            diveUntil = now + 38L;
            data.putLong("seaDiveUntil", diveUntil);
            data.putLong("seaNextDive", now + (giant ? 150L : 190L) + level.random.nextInt(60));
        }
        boolean diving = now < diveUntil;
        double desiredRadius = kind == AbyssalCult.ABYSSAL_BOSS ? halfLen + 18.0 : diving
            ? Math.max(halfLen + 4.5, targetShip.tag.getInt("width") * 0.5 + 3.0)
            : (halfLen + (giant ? 13.0 : 10.5));

        Vec3 shipPos = targetShip.position();
        double dx = mob.getX() - shipPos.x;
        double dz = mob.getZ() - shipPos.z;
        double horiz = Math.hypot(dx, dz);
        double rx = horiz > 0.5 ? dx / horiz : 1.0;
        double rz = horiz > 0.5 ? dz / horiz : 0.0;
        // Tangent vector circling around the ship (never stalling stationary!)
        double tx = -rz * orbitDir;
        double tz = rx * orbitDir;
        double radialError = Math.clamp((desiredRadius - horiz) * 0.14, -1.0, 1.0);
        // Far away -> close in swiftly; near orbit band -> circle strongly around the vessel
        double tangentWeight = horiz > desiredRadius + 10.0 ? 0.35 : (diving ? 0.45 : 0.92);
        double vx = rx * radialError + tx * tangentWeight;
        double vz = rz * radialError + tz * tangentWeight;
        double vLen = Math.hypot(vx, vz);
        if (vLen > 1e-4) { vx /= vLen; vz /= vLen; }

        // Keep prowling near the ocean surface so the beast is visible & targetable by deck musketeers and mystics!
        double desiredY = IslandLayout.SEA_LEVEL - (kind == AbyssalCult.ABYSSAL_BOSS ? 6.0 : diving ? 0.5 : 0.85);
        double aimX = mob.getX() + vx * 12.0;
        double aimZ = mob.getZ() + vz * 12.0;
        mob.getNavigation().moveTo(aimX, desiredY, aimZ, giant ? 1.35 : 1.24);
        if (mob.isInWater() || Slipway.openWater(level.getBlockState(mob.blockPosition()))) {
            double thrust = diving ? (giant ? 0.38 : 0.30) : (giant ? 0.31 : 0.26);
            double vy = Math.clamp((desiredY - mob.getY()) * 0.20, -0.22, 0.24);
            mob.setDeltaMovement(mob.getDeltaMovement().scale(0.45).add(vx * thrust, vy, vz * thrust));
            float yaw = (float) Math.toDegrees(Math.atan2(-vx, vz));
            mob.setYRot(yaw);
            mob.yBodyRot = yaw;
            mob.yHeadRot = yaw;
        }
        if (now % 16 == 0 && level.hasNearbyAlivePlayer(mob.getX(), mob.getY(), mob.getZ(), 72.0)) {
            level.sendParticles(ParticleTypes.SPLASH, mob.getX(), IslandLayout.SEA_LEVEL + 0.15, mob.getZ(), 5, 0.7, 0.15, 0.7, 0.08);
        }
    }

    /** 2.8.0 Sea monster physical hull-slam / ramming / splintering attack against passing ships! */
    static boolean attackNearbyShip(ServerLevel level, Mob mob, int kind, List<Keel> ships) {
        if (ships == null || ships.isEmpty()) return false;
        Keel targetShip = null;
        double bestDist = Double.POSITIVE_INFINITY;
        var chart = WorldChart.of(level.getSeed());
        for (var ship : ships) {
            if (ship.tag.getBoolean("wreck") || ship.tag.getBoolean("underConstruction") || ship.tag.getInt("hp") <= 0) continue;
            if (kind != 19 && nearestHumanIsland(level, chart, ship.position().x, ship.position().z, 0.0) != null) continue;
            double reach = ship.tag.getInt("length") * 0.5 + (isGiantSeaHunter(kind) ? 11.5 : 8.0);
            double d = ship.position().distanceTo(mob.position());
            if (d <= reach && d < bestDist) {
                bestDist = d;
                targetShip = ship;
            }
        }
        if (targetShip == null) return false;
        return strikeShipHull(level, mob, kind, targetShip);
    }

    static boolean strikeShipHull(ServerLevel level, Mob mob, int kind, Keel ship) {
        var tag = ship.tag;
        if (tag.getBoolean("wreck") || tag.getBoolean("underConstruction")) return false;
        long now = level.getGameTime();
        tag.putLong("seaMonsterAlertUntil", now + 220L);
        tag.putInt("seaMonsterId", mob.getId());
        tag.putLong("lastCombatTick", now);
        if (mob instanceof CustomMonsters.ArchipelagoMonster) mob.swing(InteractionHand.MAIN_HAND, true);

        Vec3 from = mob.getEyePosition();
        Vec3 shipPos = ship.position();
        Vec3 hitWorld = shipPos.add(from.subtract(shipPos).multiply(1, 0, 1).normalize()
            .scale(Math.max(2.0, tag.getInt("width") * 0.45))).add(0, 1.0, 0);

        if (tag.getBoolean("astralShip") && tag.getBoolean("astralShield")) {
            tag.putBoolean("astralShield", false);
            tag.putLong("astralShieldAt", now + 500L);
            ArcanaVfx.shockRing(level, hitWorld, 4.2, 0xc6a1ff);
            level.playSound(null, BlockPos.containing(hitWorld), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1.4f, 1.2f);
            return true;
        }

        boolean giant = isGiantSeaHunter(kind);
        int hullDmg = switch (kind) {
            case FROST_WHALE_KIND -> 34;
            case ABYSSAL_HYDRA_KIND -> 30;
            case KRAKEN_KIND -> 28;
            case 19 -> 40;
            case SEA_KING -> 26;
            default -> 14;
        };
        Campaign.inc(tag, "hp", -hullDmg);
        Campaign.inc(tag, "flood", giant ? 4 : 2);
        if (giant || level.random.nextInt(3) == 0) Campaign.inc(tag, "leaks", 1);

        // Controlled outer-hull block splintering (1-2 blocks for giant sea beasts, recorded in "holes" so repair restores them 100%!)
        int splinterBudget = giant ? (kind == FROST_WHALE_KIND || kind == 19 ? 2 : 1) : (level.random.nextInt(3) == 0 ? 1 : 0);
        int broken = 0;
        if (splinterBudget > 0) {
            long[] deck = tag.getLongArray("deck");
            if (deck.length > 0) {
                var holes = tag.contains("holes") ? tag.getList("holes", 10) : new net.minecraft.nbt.ListTag();
                tag.put("holes", holes);
                int step = Math.max(1, deck.length / 28);
                BlockPos bestTile = null;
                double bestD = Double.POSITIVE_INFINITY;
                for (int i = 0; i < deck.length; i += step) {
                    BlockPos t = BlockPos.of(deck[i]);
                    double dSq = ship.world(t).distanceToSqr(mob.position());
                    if (dSq < bestD) { bestD = dSq; bestTile = t; }
                }
                if (bestTile != null) {
                    for (BlockPos delta : List.of(bestTile.below(), bestTile.east(), bestTile.west(), bestTile.north(), bestTile.south(), bestTile)) {
                        if (broken >= splinterBudget) break;
                        var state = ship.get(delta);
                        BlockPos worldBlock = ship.center.offset(delta);
                        if (state.isAir() || state.is(net.minecraft.world.level.block.Blocks.WATER)
                            || state.hasBlockEntity() || state.is(Rig.HELM.get()) || state.is(Rig.KEEL.get())
                            || state.is(Rig.GUN.get()) || state.is(Rig.LOCKER.get())
                            || state.is(net.minecraft.world.level.block.Blocks.BEDROCK)) continue;
                        if (holes.size() < 256) {
                            var hole = net.minecraft.nbt.NbtUtils.writeBlockState(state);
                            hole.putLong("pos", delta.asLong());
                            holes.add(hole);
                        }
                        level.removeBlock(worldBlock, false);
                        broken++;
                    }
                }
            }
        }

        // Dramatic per-species VFX & audio
        int fxColor = switch (kind) {
            case KRAKEN_KIND -> 0x9b48e8;
            case FROST_WHALE_KIND -> 0x8ae8ff;
            case ABYSSAL_HYDRA_KIND -> 0x45f5c8;
            default -> 0x45c8ff;
        };
        ArcanaVfx.beam(level, from, hitWorld, fxColor);
        ArcanaVfx.shockRing(level, hitWorld, giant ? 7.5 : 4.5, fxColor, ParticleTypes.SPLASH);
        level.sendParticles(kind == FROST_WHALE_KIND ? ParticleTypes.SNOWFLAKE : ParticleTypes.SPLASH,
            hitWorld.x, hitWorld.y + 0.8, hitWorld.z, giant ? 38 : 20, 1.8, 1.0, 1.8, 0.16);
        level.playSound(null, BlockPos.containing(hitWorld),
            broken > 0 ? SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR : SoundEvents.ELDER_GUARDIAN_AMBIENT,
            SoundSource.HOSTILE, 1.5f, kind == FROST_WHALE_KIND ? 0.6f : 0.8f);

        // Splash damage to nearby crew or players right at the impact side
        for (var e : level.getEntitiesOfClass(LivingEntity.class, new net.minecraft.world.phys.AABB(hitWorld, hitWorld).inflate(5.5),
            ent -> ent.isAlive() && (ent instanceof Player pl && !pl.isCreative() || ent instanceof Folk f && f.onDeck))) {
            e.hurt(level.damageSources().mobAttack(mob), giant ? 6.0f : 3.5f);
            if (kind == FROST_WHALE_KIND) e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80, 1));
        }

        if (tag.hasUUID("owner") && level.getPlayerByUUID(tag.getUUID("owner")) instanceof ServerPlayer captain) {
            Campaign.msg(captain, "⚠ 海洋巨兽【" + KINDS.get(kind).name() + "】猛击「" + ship.name()
                + "」（船体 -" + hullDmg + (broken > 0 ? "，撕裂船壳 " + broken + " 处" : "") + "，进水加剧）！船员已赴船头迎击！");
        }
        Campaign.get(level).setDirty();
        return true;
    }

    /** 2.15.16 Sea monster mid/close-range orbiting skill: fires species-specific water/ink/frost/lightning surges while circling ships! */
    static boolean seaMidRangeSkill(ServerLevel level, Mob mob, int kind, List<Keel> ships) {
        if (!isSeaMonster(kind) || ships == null || ships.isEmpty()) return false;
        Keel targetShip = null;
        double bestDist = Double.POSITIVE_INFINITY;
        var chart = WorldChart.of(level.getSeed());
        for (var ship : ships) {
            if (ship.tag.getBoolean("wreck") || ship.tag.getBoolean("underConstruction") || ship.tag.getInt("hp") <= 0) continue;
            if (kind != 19 && nearestHumanIsland(level, chart, ship.position().x, ship.position().z, 0.0) != null) continue;
            double maxRange = ship.tag.getInt("length") * 0.5 + (isGiantSeaHunter(kind) ? 26.0 : 22.0);
            double d = ship.position().distanceTo(mob.position());
            if (d <= maxRange && d < bestDist) { bestDist = d; targetShip = ship; }
        }
        if (targetShip == null) return false;
        // Prefer hitting an alive defender or player on deck; fallback to targeting the ship's deck center
        var deckTargets = level.getEntitiesOfClass(LivingEntity.class,
            new net.minecraft.world.phys.AABB(targetShip.position(), targetShip.position()).inflate(targetShip.tag.getInt("length") * 0.55 + 6.0, 12.0, targetShip.tag.getInt("length") * 0.55 + 6.0),
            e -> e.isAlive() && !e.isSpectator() && isValidTarget(mob, e, true));
        LivingEntity primary = deckTargets.isEmpty() ? null
            : deckTargets.stream().min(java.util.Comparator.comparingDouble(mob::distanceToSqr)).orElse(null);
        Vec3 from = new Vec3(mob.getX(), Math.max(mob.getEyeY(), IslandLayout.SEA_LEVEL + 0.6), mob.getZ());
        Vec3 hit = primary != null ? primary.getBoundingBox().getCenter() : targetShip.position().add(0, 2.2, 0);
        if (mob instanceof CustomMonsters.ArchipelagoMonster) mob.swing(InteractionHand.MAIN_HAND, true);

        int color = switch (kind) {
            case KRAKEN_KIND -> 0x8b46e8;
            case FROST_WHALE_KIND -> 0x8cecff;
            case ABYSSAL_HYDRA_KIND -> 0x45f5c8;
            case 15 -> 0xffd44f;
            case 13 -> 0xc6f0c0;
            case 19 -> 0xff4868;
            default -> 0x45c8ff;
        };
        ArcanaVfx.beam(level, from, hit, color);
        if (kind == ABYSSAL_HYDRA_KIND || kind == 19) {
            ArcanaVfx.beam(level, from.add(1.1, 0.4, 0), hit.add(0.6, 0.2, 0), 0x7ae8ff);
            ArcanaVfx.beam(level, from.add(-1.1, 0.4, 0), hit.add(-0.6, 0.2, 0), color);
        }
        var splashParticle = switch (kind) {
            case KRAKEN_KIND -> ParticleTypes.SQUID_INK;
            case FROST_WHALE_KIND -> ParticleTypes.SNOWFLAKE;
            case 15, ABYSSAL_HYDRA_KIND -> ParticleTypes.ELECTRIC_SPARK;
            case 13 -> ParticleTypes.SOUL;
            default -> ParticleTypes.SPLASH;
        };
        ArcanaVfx.shockRing(level, hit, isGiantSeaHunter(kind) ? 5.2 : 3.6, color, splashParticle);
        level.playSound(null, mob.blockPosition(),
            kind == 15 ? SoundEvents.LIGHTNING_BOLT_THUNDER : SoundEvents.GUARDIAN_ATTACK,
            SoundSource.HOSTILE, 1.05f, kind == FROST_WHALE_KIND ? 0.72f : 1.05f);

        int hitCount = 0;
        for (var victim : deckTargets) {
            if (hitCount >= (isGiantSeaHunter(kind) ? 3 : 2)) break;
            if (victim.position().distanceToSqr(hit) <= 5.5 * 5.5 || victim == primary) {
                strike(level, mob, victim, kind);
                hitCount++;
            }
        }
        // Light wave-shock & spray onto the hull from the mid-range barrage
        int chip = isGiantSeaHunter(kind) ? 10 : 5;
        Campaign.inc(targetShip.tag, "hp", -chip);
        Campaign.inc(targetShip.tag, "flood", isGiantSeaHunter(kind) ? 2 : 1);
        targetShip.tag.putLong("seaMonsterAlertUntil", level.getGameTime() + 180L);
        targetShip.tag.putInt("seaMonsterId", mob.getId());
        targetShip.tag.putLong("lastCombatTick", level.getGameTime());
        Campaign.get(level).setDirty();
        return true;
    }

    private static void useSkill(ServerLevel level, Mob mob, int kind, List<Keel> activeShips) {
        if (kind == AbyssalCult.ABYSSAL_BOSS) return;
        if (isSeaMonster(kind)) {
            // Pull back out into orbit right after a close hull slam so the beast never camps stationary beside the hull!
            if (attackNearbyShip(level, mob, kind, activeShips)) {
                mob.getPersistentData().putLong("seaDiveUntil", 0L);
                return;
            }
            if (seaMidRangeSkill(level, mob, kind, activeShips)) return;
            if (surgeAtDeck(level, mob, kind)) return;
        }
        double range = switch (kind) {
            case 0 -> 4;
            case 1 -> 10;
            case 2, 4, 11, 12 -> 5;
            case 3, 10 -> 6;
            case RUIN_WARDEN -> 7;
            case 6, 7, 8, 13, 14 -> 9;
            case 15 -> 12;
            case SEA_KING -> 16;
            case 16, 17 -> 11;
            case 18 -> 14;
            case 19 -> 22;
            case KRAKEN_KIND -> 14;
            case FROST_WHALE_KIND -> 15;
            case ABYSSAL_HYDRA_KIND -> 18;
            default -> throw new IllegalArgumentException("Unknown monster kind " + kind);
        };
        LivingEntity target = mob.getTarget();
        if (dungeonGuard(mob) && !isValidTarget(mob, target, false)) return;
        if (!canHit(mob, target, range)) {
            if (!isSeaMonster(kind)) return;
            target = level.getNearestPlayer(mob.getX(), mob.getY(), mob.getZ(), range,
                candidate -> candidate instanceof Player player && canHit(mob, player, range));
            if (target == null) {
                var folks = level.getEntitiesOfClass(Folk.class, mob.getBoundingBox().inflate(range),
                    f -> canHit(mob, f, range) && (f.isInWater() || f.onDeck));
                if (!folks.isEmpty()) target = folks.getFirst();
            }
            if (target == null) return;
        }

        if (mob instanceof CustomMonsters.ArchipelagoMonster) mob.swing(InteractionHand.MAIN_HAND, true);
        Vec3 center = mob.position();
        if (isSeaMonster(kind)) center = center.add(0, mob.getBbHeight() * 0.45, 0);
        Vec3 facing = target.position().subtract(mob.position()).multiply(1, 0, 1).normalize();
        switch (kind) {
            case 0 -> ArcanaVfx.slashArc(level, center, facing, range, 0xb7bec7);
            case 1 -> ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0x8e48c8);
            case 2 -> ArcanaVfx.shockRing(level, center, range, 0xbb925d);
            case 3 -> ArcanaVfx.slashArc(level, center, facing, range, 0xa981fa);
            case 4 -> ArcanaVfx.vortex(level, center, range, 2.4, 0xff8b32, ParticleTypes.FLAME);
            case RUIN_WARDEN -> ArcanaVfx.runeCircle(level, center, range, 8, 0xffd375);
            case 6 -> ArcanaVfx.shockRing(level, center, range, 0x59ddf2, ParticleTypes.BUBBLE);
            case 7 -> ArcanaVfx.vortex(level, center, range, 4, 0x57b4bb, ParticleTypes.BUBBLE);
            case 8 -> ArcanaVfx.shockRing(level, center, range, 0x2874c4, ParticleTypes.BUBBLE);
            case SEA_KING -> {
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0xa4edff);
                ArcanaVfx.shockRing(level, center, range, 0x388ded, ParticleTypes.BUBBLE);
            }
            case 10 -> ArcanaVfx.runeCircle(level, center, range, 6, 0xe3b556);
            case 11 -> ArcanaVfx.vortex(level, center, range, 1.6, 0x69bd63, ParticleTypes.SPORE_BLOSSOM_AIR);
            case 12 -> ArcanaVfx.shockRing(level, center, range, 0xff5319, ParticleTypes.FLAME);
            case 13 -> {
                ArcanaVfx.shockRing(level, center, range, 0xdce8c1, ParticleTypes.SOUL);
                ArcanaVfx.fallingBlades(level, target.position(), 2.0, 0xa8eac0, true);
            }
            case 14 -> ArcanaVfx.vortex(level, center, range, 3.5, 0x5fe7d5, ParticleTypes.BUBBLE);
            case 15 -> {
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0xffd44f);
                ArcanaVfx.shockRing(level, center, range, 0x73b8ff, ParticleTypes.ELECTRIC_SPARK);
            }
            case 16 -> {
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0xff4c6c);
                ArcanaVfx.runeCircle(level, center, 3.0, 6, 0xbb3e6a);
                mob.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 45, 0, true, false));
            }
            case 17 -> {
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0x42f8e0);
                ArcanaVfx.runeCircle(level, center, 3.6, 6, 0x42f8e0);
                for (var ally : level.getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(9.0),
                    m -> m.isAlive() && (kindOf(m) == 16 || kindOf(m) == 17 || kindOf(m) == 18) && m.getHealth() < m.getMaxHealth())) {
                    ally.heal(5.0f);
                }
            }
            case 18 -> {
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0xd85cff);
                ArcanaVfx.vortex(level, center, 6.8, 3.4, 0xc248ff, ParticleTypes.SOUL_FIRE_FLAME);
                ArcanaSkills.shield(mob, 60, 4.0f);
            }
            case 19 -> {
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0x42f8e0);
                ArcanaVfx.shockRing(level, center, Math.min(18.0, range), 0xff4868, ParticleTypes.SOUL_FIRE_FLAME);
                ArcanaVfx.vortex(level, target.position(), 5.0, 4.5, 0x42f8e0, ParticleTypes.SPLASH);
            }
            case KRAKEN_KIND -> {
                ArcanaVfx.vortex(level, target.position(), 5.5, 3.8, 0x9b48e8, ParticleTypes.SQUID_INK);
                ArcanaVfx.shockRing(level, center, 8.5, 0x6236ff, ParticleTypes.BUBBLE);
            }
            case FROST_WHALE_KIND -> {
                ArcanaVfx.shockRing(level, center, 10.0, 0x9beeff, ParticleTypes.SNOWFLAKE);
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0xb8f4ff);
            }
            case ABYSSAL_HYDRA_KIND -> {
                ArcanaVfx.beam(level, mob.getEyePosition(), target.getEyePosition(), 0x45f5c8);
                ArcanaVfx.beam(level, mob.getEyePosition().add(1.2, 0.5, 0), target.getEyePosition(), 0x76bfff);
                ArcanaVfx.shockRing(level, target.position(), 5.5, 0x45f5c8, ParticleTypes.ELECTRIC_SPARK);
            }
        }
        level.playSound(null, mob.blockPosition(), isSeaMonster(kind) ? SoundEvents.GUARDIAN_ATTACK
            : SoundEvents.IRON_GOLEM_ATTACK, SoundSource.HOSTILE, 0.8f, isBoss(kind) ? 0.65f : 0.95f);

        strike(level, mob, target, kind);
        if (kind == 1) return;
        boolean dungeon = dungeonGuard(mob);
        boolean aoeAll = dungeon || kind == 17 || kind == 18 || isSeaMonster(kind);
        for (LivingEntity victim : level.getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(range),
            e -> e instanceof Player || aoeAll && e instanceof Folk)) {
            if (victim == target || !canHit(mob, victim, range)) continue;
            if (aoeAll && !isValidTarget(mob, victim, isSeaMonster(kind))) continue;
            if (kind == 0 || kind == 3) {
                Vec3 direction = victim.position().subtract(mob.position()).multiply(1, 0, 1).normalize();
                if (facing.dot(direction) < 0.42) continue;
            }
            if (kind == SEA_KING) {
                victim.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 1));
            } else {
                strike(level, mob, victim, kind);
            }
        }
    }

    private static boolean surgeAtDeck(ServerLevel level,Mob mob,int kind){
        Keel deck=null;
        ServerPlayer target=null;
        double nearest=24*24;
        var ships=Keel.all(level);
        if(ships.isEmpty())return false;
        for(var player:level.players()){
            double distance=mob.distanceToSqr(player);
            if(distance>nearest || !canHit(mob,player,24))continue;
            var riding=Sable.HELPER.getTrackingOrVehicleSubLevel(player);
            if(riding==null)continue;
            for(var ship:ships){
                if(ship.body!=riding || ship.tag.getBoolean("wreck"))continue;
                target=player;
                deck=ship;
                nearest=distance;
                break;
            }
        }
        if(target==null)return false;
        boolean storm=kind==15 || kind==SEA_KING;
        Vec3 impact=target.position();
        Vec3 surface=new Vec3(mob.getX(),IslandLayout.SEA_LEVEL+1,mob.getZ());
        for(int height=0;height<=5;height++)
            level.sendParticles(ParticleTypes.SPLASH,surface.x,surface.y+height*.8,surface.z,8,.45,.2,.45,.12);
        ArcanaVfx.beam(level,surface.add(0,4,0),target.getEyePosition(),storm?0x92bfff:0x50dbee);
        level.sendParticles(storm?ParticleTypes.ELECTRIC_SPARK:ParticleTypes.SPLASH,
            impact.x,impact.y+.8,impact.z,20,.65,.45,.65,.12);
        level.playSound(null,target.blockPosition(),SoundEvents.GUARDIAN_ATTACK,SoundSource.HOSTILE,1.1f,storm?.7f:1.0f);
        strike(level,mob,target,kind);

        var notified=new java.util.HashSet<java.util.UUID>();
        notified.add(target.getUUID());
        for(var ship:ships){
            if(ship.tag.getBoolean("wreck") || ship!=deck && ship.position().distanceToSqr(impact)>14*14)continue;
            if(ship!=deck && !ship.tag.hasUUID("owner") && !Gunnery.enemy(deck,ship))continue;
            Campaign.inc(ship.tag,"flood",4);
            if(ship.tag.hasUUID("owner")){
                var owner=ship.tag.getUUID("owner");
                if(notified.add(owner) && level.getPlayerByUUID(owner) instanceof ServerPlayer captain)
                    Campaign.msg(captain,"海怪的浪涌震动了「"+ship.name()+"」！进水 +4。");
            }
        }
        Campaign.msg(target,"海怪破水袭来，「"+deck.name()+"」船体震荡，进水 +4！");
        Campaign.get(level).setDirty();
        return true;
    }

    private static boolean canHit(Mob mob, LivingEntity target, double range) {
        return target != null && target.isAlive() && !target.isSpectator() && !Sparring.busy(target)
            && !(target instanceof Player player && player.isCreative())
            && mob.distanceToSqr(target) <= range * range && mob.hasLineOfSight(target);
    }

    private static void strike(ServerLevel level, Mob mob, LivingEntity target, int kind) {
        boolean occultBeam = kind == 1 || kind == 16 || kind == 17 || kind == 18;
        float damage = KINDS.get(kind).attack() * (occultBeam ? 0.65f : 0.85f);
        var source = occultBeam ? level.damageSources().indirectMagic(mob, mob) : level.damageSources().mobAttack(mob);
        if (!target.hurt(source, damage)) return;
        switch (kind) {
            case 0, 2, 6, 8, 10 -> target.knockback(kind == 8 || kind == 10 ? 1.45 : 0.9,
                mob.getX() - target.getX(), mob.getZ() - target.getZ());
            case 1 -> target.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 60));
            case 3 -> target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 80));
            case 4, 12 -> target.igniteForSeconds(kind == 12 ? 5 : 3);
            case 11 -> target.addEffect(new MobEffectInstance(MobEffects.POISON, 80));
            case 13 -> {
                target.knockback(1.1, mob.getX() - target.getX(), mob.getZ() - target.getZ());
                target.addEffect(new MobEffectInstance(MobEffects.WITHER, 60));
            }
            case 15 -> target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 65, 2));
            case RUIN_WARDEN, SEA_KING -> target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 1));
            case 7, 14 -> {
                Vec3 pull = mob.position().subtract(target.position()).normalize().scale(kind == 14 ? 1.05 : 0.65);
                target.push(pull.x, pull.y, pull.z);
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60));
            }
            case 16, 17, 18 -> {
                target.addEffect(new MobEffectInstance(MobEffects.WITHER, kind == 18 ? 90 : 50));
                if (kind >= 17) target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 80));
            }
            case 19 -> {
                target.knockback(1.35, mob.getX() - target.getX(), mob.getZ() - target.getZ());
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 1));
                target.addEffect(new MobEffectInstance(MobEffects.WITHER, 80));
            }
            case KRAKEN_KIND -> {
                Vec3 pull = mob.position().subtract(target.position()).normalize().scale(0.95);
                target.push(pull.x, 0.15, pull.z);
                target.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 70));
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 90, 1));
            }
            case FROST_WHALE_KIND -> {
                target.knockback(1.55, mob.getX() - target.getX(), mob.getZ() - target.getZ());
                target.setTicksFrozen(Math.max(target.getTicksFrozen(), 220));
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 2));
            }
            case ABYSSAL_HYDRA_KIND -> {
                target.addEffect(new MobEffectInstance(MobEffects.POISON, 80, 1));
                target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 90, 0));
            }
        }
    }

    static int experience(int kind){return KINDS.get(kind).xp();}

    static void onDeath(LivingDeathEvent event) {
        var entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level) || !islandOverworld(level)) return;
        int kind = kindOf(entity);
        if (kind < 0) return;
        var killer = event.getSource().getEntity();
        if (killer instanceof Folk folk && folk.getPersistentData().hasUUID(Contracts.SWEEP_OWNER)) {
            if (Contracts.onOfficialKill(level, folk, entity, kind)) {
                var owner = level.getPlayerByUUID(folk.getPersistentData().getUUID(Contracts.SWEEP_OWNER));
                if (owner != null) entity.setLastHurtByPlayer(owner);
            }
            if (kind == AbyssalCult.ABYSSAL_BOSS) AbyssalCult.finishBossEncounter(level, entity);
            return;
        }
        ServerPlayer player = IslandCombat.resolveCreditPlayer(level, entity, event.getSource());
        if (player == null) {
            if (kind == AbyssalCult.ABYSSAL_BOSS) AbyssalCult.finishBossEncounter(level, entity);
            return;
        }
        if (killer instanceof Folk) entity.setLastHurtByPlayer(player);
        Kind stats = KINDS.get(kind);
        var data = Campaign.get(level);
        var hero = data.hero(player.getUUID());
        Campaign.inc(hero, "silver", stats.silver());
        int rep=Reputation.combat(level,hero,isBoss(kind)?Math.max(1,stats.rep()/3):1,isBoss(kind));
        Campaign.addHonor(level, player.getUUID(), stats.honor());
        Contracts.onHuntKill(level, player.getUUID(), entity, kind);
        MainQuest.onMonsterKill(level, player.getUUID());
        AbyssalCult.onEntityKilled(level, player, entity, kind);
        data.setDirty();
        Campaign.msg(player, "讨伐【" + stats.name() + "】成功！获得 " + stats.silver()
            + " 银币、名望 +" + rep + "、道德 +" + stats.honor() + "！");
    }

    static void onDrops(LivingDropsEvent event) {
        var entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level) || !islandOverworld(level)) return;
        int kind = kindOf(entity);
        if (kind < 0 || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBLOOT)) return;

        var drops = event.getDrops();
        drops.clear();
        var loot = new Loot(entity, drops, level.random);
        switch (kind) {
            case 0 -> {
                loot.add(Items.BONE, 3, 6);
                loot.add(Items.IRON_INGOT, 2, 4);
                loot.add(Items.AMETHYST_SHARD, 1, 3);
                loot.add(Items.ROTTEN_FLESH, 2, 4);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 1, 3);
                loot.chance(OccultItems.ANCIENT_IRON_CORE.get(), 75);
                loot.chance(OccultItems.MITHRIL_DUST.get(), 42);
                loot.chance(OccultItems.SOUL_EMBER.get(), 36);
            }
            case 1 -> {
                loot.add(Items.GUNPOWDER, 3, 6);
                loot.add(Items.ENDER_PEARL, 1, 2);
                loot.add(Items.AMETHYST_SHARD, 1, 3);
                loot.add(loot.random().nextBoolean() ? Items.REDSTONE : Items.GLOWSTONE_DUST, 2, 4);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 1, 3);
                loot.chance(OccultItems.MIST_RESIDUE.get(), 75);
                loot.chance(OccultItems.SOUL_EMBER.get(), 45);
                loot.chance(OccultItems.PHANTOM_INCENSE.get(), 40);
            }
            case 2 -> {
                loot.add(Items.GUNPOWDER, 2, 5);
                loot.add(Items.REDSTONE, 4, 8);
                loot.add(Items.IRON_INGOT, 2, 4);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(Items.COBBLESTONE, 6, 10);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 2, 3);
                loot.chance(OccultItems.EARTH_CRYSTAL.get(), 80);
                loot.chance(OccultItems.MITHRIL_DUST.get(), 45);
                loot.chance(OccultItems.ETHER_STEAM_CORE.get(), 40);
            }
            case 3 -> {
                loot.add(Items.STRING, 5, 9);
                loot.add(Items.ARROW, 6, 12);
                loot.add(Items.LEATHER, 2, 4);
                loot.add(Items.AMETHYST_SHARD, 1, 3);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 2, 3);
                loot.chance(OccultItems.MIST_RESIDUE.get(), 65);
                loot.chance(OccultItems.ASTRAL_SAND.get(), 45);
                loot.chance(OccultItems.FROST_RUNE_STONE.get(), 38);
            }
            case 4 -> {
                loot.add(Items.GUNPOWDER, 4, 8);
                loot.add(Items.BLAZE_POWDER, 1, 2);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(loot.random().nextBoolean() ? Items.COPPER_INGOT : Items.REDSTONE, 3, 6);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 2, 3);
                loot.chance(OccultItems.EARTH_CRYSTAL.get(), 75);
                loot.chance(OccultItems.ANCIENT_IRON_CORE.get(), 60);
                loot.chance(OccultItems.SUN_GOLD_DUST.get(), 45);
                loot.chance(OccultItems.SOUL_EMBER.get(), 42);
            }
            case RUIN_WARDEN -> {
                loot.add(Items.DIAMOND, 1, 2);
                loot.add(Items.GOLD_INGOT, 3, 6);
                loot.add(Items.AMETHYST_SHARD, 4, 7);
                loot.add(Items.GUNPOWDER, 6, 10);
                loot.add(Items.STRING, 6, 10);
                loot.add(Items.ENDER_PEARL, 2);
                loot.add(OccultItems.STAR_MARROW.get(), 1, 2);
                loot.add(OccultItems.ANCIENT_IRON_CORE.get(), 2, 3);
                loot.add(OccultItems.MITHRIL_DUST.get(), 1, 2);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 3, 5);
                loot.chance(OccultItems.VOID_QUARTZ.get(), 65);
                loot.chance(OccultItems.SOUL_EMBER.get(), 65);
                if(entity.getPersistentData().contains(Underground.SITE_TAG)){
                    if(loot.random().nextInt(100)<50)loot.add(Relics.randomRelic(loot.random(),1,3));
                }else loot.relic(50);
            }
            case 6 -> {
                loot.add(Items.PRISMARINE_SHARD, 6, 12);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(Items.STRING, 5, 8);
                loot.add(Items.BONE, 4, 8);
                loot.add(Items.GUNPOWDER, 3, 6);
                loot.add(loot.random().nextBoolean() ? Items.COD : Items.SALMON, 4, 6);
                loot.add(OccultItems.ABYSS_PEARL.get(), 1);
                loot.add(OccultItems.ABYSSAL_SALT.get(), 1, 2);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 2, 3);
                loot.chance(OccultItems.TIDAL_CORAL_CORE.get(), 48);
            }
            case 7 -> {
                loot.add(Items.GUNPOWDER, 5, 10);
                loot.add(Items.IRON_INGOT, 3, 6);
                loot.add(Items.GOLD_INGOT, 2, 5);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(Items.NAUTILUS_SHELL, 1);
                loot.add(Items.ROTTEN_FLESH, 4, 6);
                loot.add(OccultItems.MIST_RESIDUE.get(), 2, 3);
                loot.add(OccultItems.ABYSS_PEARL.get(), 1);
                loot.chance(OccultItems.ABYSSAL_SALT.get(), 75);
                loot.chance(OccultItems.SOUL_EMBER.get(), 50);
            }
            case 8 -> {
                loot.add(Items.GUNPOWDER, 4, 8);
                loot.add(Items.OBSIDIAN, 2, 4);
                loot.add(Items.PRISMARINE_CRYSTALS, 6, 10);
                loot.add(Items.AMETHYST_SHARD, 2, 5);
                loot.add(Items.STRING, 4, 6);
                loot.add(Items.BONE, 4, 6);
                loot.add(OccultItems.EARTH_CRYSTAL.get(), 2, 3);
                loot.add(OccultItems.ABYSS_PEARL.get(), 1);
                loot.chance(OccultItems.TIDAL_CORAL_CORE.get(), 55);
                loot.chance(OccultItems.VOID_QUARTZ.get(), 35);
            }
            case SEA_KING -> {
                loot.add(Items.DIAMOND, 1, 2);
                loot.add(Items.PRISMARINE_SHARD, 10, 16);
                loot.add(Items.AMETHYST_SHARD, 5, 8);
                loot.add(Items.GUNPOWDER, 8, 12);
                loot.add(Items.STRING, 6, 10);
                loot.add(Items.ENDER_PEARL, 2);
                loot.add(Items.NAUTILUS_SHELL, 1, 2);
                loot.add(OccultItems.STAR_MARROW.get(), 1, 2);
                loot.add(OccultItems.ABYSS_PEARL.get(), 2);
                loot.add(OccultItems.TIDAL_CORAL_CORE.get(), 1, 2);
                loot.add(OccultItems.ABYSSAL_SALT.get(), 2, 3);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 4, 6);
                loot.chance(OccultItems.VOID_QUARTZ.get(), 65);
                loot.relic(60);
            }
            case 10 -> {
                loot.add(Items.IRON_INGOT, 4, 7);
                loot.add(Items.OBSIDIAN, 2, 4);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(OccultItems.ANCIENT_IRON_CORE.get(), 1, 2);
                loot.chance(OccultItems.EARTH_CRYSTAL.get(), 75);
                loot.chance(OccultItems.MITHRIL_DUST.get(), 55);
            }
            case 11 -> {
                loot.add(Items.PRISMARINE_SHARD, 3, 6);
                loot.add(Items.AMETHYST_SHARD, 1, 3);
                loot.add(Items.LEATHER, 2, 4);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 2, 3);
                loot.chance(OccultItems.ABYSSAL_SALT.get(), 65);
                loot.chance(OccultItems.ABYSS_PEARL.get(), 42);
            }
            case 12 -> {
                loot.add(Items.MAGMA_CREAM, 2, 4);
                loot.add(Items.BLAZE_POWDER, 2, 5);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(OccultItems.EARTH_CRYSTAL.get(), 1, 2);
                loot.chance(OccultItems.SOUL_EMBER.get(), 65);
                loot.chance(OccultItems.SUN_GOLD_DUST.get(), 55);
                loot.chance(OccultItems.ESSENCE_SHARD.get(), 80);
            }
            case 13 -> {
                loot.add(Items.BONE, 8, 13);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(Items.NAUTILUS_SHELL, 1);
                loot.add(OccultItems.ABYSS_PEARL.get(), 1);
                loot.chance(OccultItems.ABYSSAL_SALT.get(), 70);
                loot.chance(OccultItems.TIDAL_CORAL_CORE.get(), 45);
                loot.chance(OccultItems.STAR_MARROW.get(), 28);
            }
            case 14 -> {
                loot.add(Items.GOLD_INGOT, 3, 6);
                loot.add(Items.PRISMARINE_CRYSTALS, 4, 7);
                loot.add(Items.AMETHYST_SHARD, 2, 5);
                loot.add(OccultItems.MIST_RESIDUE.get(), 1, 2);
                loot.chance(OccultItems.ASTRAL_SAND.get(), 60);
                loot.chance(OccultItems.ABYSS_PEARL.get(), 75);
            }
            case 15 -> {
                loot.add(Items.REDSTONE, 4, 8);
                loot.add(Items.GLOWSTONE_DUST, 2, 5);
                loot.add(Items.AMETHYST_SHARD, 2, 4);
                loot.add(OccultItems.ABYSS_PEARL.get(), 1);
                loot.chance(OccultItems.THUNDER_AMBER.get(), 60);
                loot.chance(OccultItems.STAR_MARROW.get(), 25);
            }
            case 16, 17 -> {
                loot.add(Items.AMETHYST_SHARD, 3, 6);
                loot.add(Items.PRISMARINE_CRYSTALS, 3, 6);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 2, 4);
                loot.chance(OccultItems.MIST_RESIDUE.get(), 75);
                loot.chance(OccultItems.ASTRAL_SAND.get(), 60);
                loot.chance(OccultItems.VOID_QUARTZ.get(), kind == 17 ? 58 : 35);
                loot.chance(OccultItems.ABYSS_PEARL.get(), kind == 17 ? 50 : 28);
            }
            case 18 -> {
                loot.add(Items.DIAMOND, 1, 2);
                loot.add(Items.GOLD_INGOT, 4, 8);
                loot.add(Items.AMETHYST_SHARD, 4, 8);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 4, 6);
                loot.add(OccultItems.STAR_MARROW.get(), 1, 2);
                loot.add(OccultItems.ABYSS_PEARL.get(), 1, 2);
                loot.add(OccultItems.VOID_QUARTZ.get(), 1, 2);
                loot.chance(OccultItems.SOUL_EMBER.get(), 70);
                if(entity.getPersistentData().contains(Underground.SITE_TAG)){
                    if(loot.random().nextInt(100)<55)loot.add(Relics.randomRelic(loot.random(),1,3));
                }else loot.relic(55);
            }
            case 19 -> {
                loot.add(Items.DIAMOND, 4, 7);
                loot.add(Items.NETHERITE_SCRAP, 1, 2);
                loot.add(Items.AMETHYST_SHARD, 6, 12);
                loot.add(Items.NAUTILUS_SHELL, 2, 4);
                loot.add(OccultItems.STAR_MARROW.get(), 3, 5);
                loot.add(OccultItems.ABYSS_PEARL.get(), 3, 4);
                loot.add(OccultItems.VOID_QUARTZ.get(), 2, 3);
                loot.add(OccultItems.TIDAL_CORAL_CORE.get(), 2, 3);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 6, 10);
                loot.relic(100);
            }
            case KRAKEN_KIND -> {
                loot.add(Items.AMETHYST_SHARD, 4, 8);
                loot.add(Items.NAUTILUS_SHELL, 1, 2);
                loot.add(Items.PRISMARINE_CRYSTALS, 6, 10);
                loot.add(OccultItems.ABYSS_PEARL.get(), 2, 3);
                loot.add(OccultItems.TIDAL_CORAL_CORE.get(), 2, 3);
                loot.add(OccultItems.ABYSSAL_SALT.get(), 2, 4);
                loot.add(OccultItems.MIST_RESIDUE.get(), 2, 3);
                loot.add(OccultItems.VOID_QUARTZ.get(), 1, 2);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 4, 6);
                loot.relic(45);
            }
            case FROST_WHALE_KIND -> {
                loot.add(Items.DIAMOND, 1, 2);
                loot.add(Items.AMETHYST_SHARD, 5, 8);
                loot.add(Items.PRISMARINE_SHARD, 8, 14);
                loot.add(OccultItems.FROST_RUNE_STONE.get(), 2, 4);
                loot.add(OccultItems.ABYSSAL_SALT.get(), 3, 5);
                loot.add(OccultItems.TIDAL_CORAL_CORE.get(), 1, 2);
                loot.add(OccultItems.STAR_MARROW.get(), 1, 2);
                loot.add(OccultItems.DRAGON_MARROW.get(), 1, 2);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 4, 7);
                loot.relic(50);
            }
            case ABYSSAL_HYDRA_KIND -> {
                loot.add(Items.DIAMOND, 1, 2);
                loot.add(Items.AMETHYST_SHARD, 5, 8);
                loot.add(Items.NAUTILUS_SHELL, 1, 2);
                loot.add(OccultItems.DRAGON_MARROW.get(), 2, 3);
                loot.add(OccultItems.THUNDER_AMBER.get(), 2, 3);
                loot.add(OccultItems.ABYSS_PEARL.get(), 2);
                loot.add(OccultItems.VOID_QUARTZ.get(), 1, 2);
                loot.add(OccultItems.SOUL_EMBER.get(), 1, 2);
                loot.add(OccultItems.ESSENCE_SHARD.get(), 5, 7);
                loot.relic(55);
            }
        }
        var memory=entity.getPersistentData();
        if(!isBoss(kind) && memory.contains(Underground.SITE_TAG) && memory.getInt(Underground.POCKET_TAG)>=12
                && loot.random().nextInt(100)<6)loot.add(Relics.randomRelic(loot.random(),0,1));
    }

    private record Loot(LivingEntity entity, Collection<ItemEntity> drops, RandomSource random) {
        void add(Item item, int min, int max) {
            add(item, random.nextIntBetweenInclusive(min, max));
        }

        void add(Item item, int count) {
            add(new ItemStack(item, count));
        }

        void chance(Item item, int percentage) {
            if (random.nextInt(100) < percentage) add(item, 1);
        }

        void relic(int percentage) {
            if (random.nextInt(100) < percentage) add(Relics.randomRelic(random));
        }

        private void add(ItemStack stack) {
            var drop = new ItemEntity(entity.level(), entity.getX(), entity.getY(), entity.getZ(), stack);
            drop.setDefaultPickUpDelay();
            drops.add(drop);
        }
    }
}
