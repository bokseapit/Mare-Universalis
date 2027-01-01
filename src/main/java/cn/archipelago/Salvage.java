package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.Display.BlockDisplay;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import org.joml.Quaternionf;
import cn.archipelago.IslandLayout.HarborStyle;

/**
 * Floating shipwreck loot crates spawned on the ocean surface when vessels sink.
 * Merchant crates yield rich mixed trade goods, rare materials and silver;
 * Warship crates yield quality-rolled weapons, armor, firearms ammo, rations and occult combat consumables.
 */
final class Salvage extends SavedData {
    private static final String SAVE_NAME = "archipelago_salvage";
    private static final Factory<Salvage> FACTORY = new Factory<>(Salvage::new, (t, r) -> new Salvage(t));
    private static final long LIFETIME_TICKS = 6000L; // 5 minutes before sinking to the seabed
    private static final int MAX_ACTIVE_CRATES = 48;
    static final String TAG_CRATE_ID = "archipelago.salvage_id";

    final CompoundTag root;

    Salvage() { this(new CompoundTag()); }
    Salvage(CompoundTag t) { root = t; }

    static Salvage get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        return root.copy();
    }

    CompoundTag crates() {
        return Campaign.section(root, "crates");
    }

    static int crateCountFor(Keel ship) {
        int len = ship.tag.getInt("length");
        boolean flag = ship.tag.getBoolean("flagship") || len >= 60;
        if (flag) return 5 + ship.level.random.nextInt(3);       // 5..7 crates
        if (len >= 42) return 3 + ship.level.random.nextInt(3);  // 3..5 crates
        if (len >= 24) return 2 + ship.level.random.nextInt(2);  // 2..3 crates
        return 1 + ship.level.random.nextInt(2);                 // 1..2 crates
    }

    static int shipTier(Keel ship) {
        int len = ship.tag.getInt("length");
        if (ship.tag.getBoolean("flagship") || len >= 60) return 4;
        if (len >= 42) return 3;
        if (len >= 24) return 2;
        return 1;
    }

    static int spawnShipwreckLoot(ServerLevel l, Keel ship) {
        if (ship == null || ship.tag.getBoolean("exercise") || ship.tag.getBoolean("salvageSpawned")
            || ship.tag.getBoolean("underConstruction")
            || ship.tag.hasUUID("owner") && !ship.tag.getBoolean("boardingLoot")) return 0;
        ship.tag.putBoolean("salvageSpawned", true);
        var data = get(l);
        var map = data.crates();
        boolean boarded=ship.tag.getBoolean("boardingLoot");
        int count=crateCountFor(ship)+(boarded?1:0);

        // Make room for the entire wreck at once.
        while (map.size()+count > MAX_ACTIVE_CRATES) {
            String oldest = null;
            long minTick = Long.MAX_VALUE;
            for (String k : map.getAllKeys()) {
                long born = map.getCompound(k).getLong("born");
                if (born < minTick) { minTick = born; oldest = k; }
            }
            if (oldest == null) break;
            data.removeCrate(l, oldest);
        }

        boolean merchant = !ship.tag.hasUUID("owner") && ship.tag.getInt("kind") == 2;
        int tier = shipTier(ship);
        var style = ship.nation() != null ? ship.nation() : (ship.pirate() ? HarborStyle.CORSAIR : HarborStyle.NEUTRAL);
        Vec3 center = ship.position();
        long now = l.getGameTime();
        var rng = l.random;
        double spread = Math.max(5.0, ship.tag.getInt("length") * 0.28);

        for (int i = 0; i < count; i++) {
            double ang = Math.TAU * i / count + (rng.nextDouble() - 0.5) * 0.6;
            double dist = 2.5 + rng.nextDouble() * spread;
            double cx = center.x + Math.cos(ang) * dist;
            double cz = center.z + Math.sin(ang) * dist;
            String id = "c_" + now + "_" + ship.id + "_" + i + "_" + rng.nextInt(10000);

            var ct = new CompoundTag();
            ct.putString("id", id);
            ct.putString("shipName", ship.name());
            ct.putString("style", style.getSerializedName());
            ct.putBoolean("merchant", merchant);
            ct.putInt("tier", tier);
            ct.putDouble("x", cx);
            ct.putDouble("z", cz);
            ct.putFloat("yaw", rng.nextFloat() * 360f);
            ct.putLong("born", now);
            ct.putLong("expires", now + LIFETIME_TICKS);

            // Roll rich loot contents right at spawn so NBT persistence & inspection are exact
            int silver = merchant
                ? (55 + tier * 38 + rng.nextInt(45 + tier * 20))
                : (25 + tier * 18 + rng.nextInt(25 + tier * 10));
            int rations = merchant
                ? (10 + tier * 6 + rng.nextInt(10))
                : (14 + tier * 8 + rng.nextInt(12));
            if(boarded){
                silver+=25+tier*16;
                rations+=5+tier*3;
                ct.putBoolean("boarded",true);
            }
            ct.putInt("silver", silver);
            ct.putInt("rations", rations);

            var items = new ListTag();
            var loot=rollLoot(l,merchant,tier,style);
            if(boarded){
                Item bonus=merchant?OccultItems.pickRegionalMaterial(l.getSeed(),style,rng,tier>=3):Firearms.LEAD_SHOT.get();
                loot.add(new ItemStack(bonus,merchant?1+(tier>=3?1:0):6+tier*3));
            }
            for (var stack : loot) {
                if (!stack.isEmpty()) items.add(stack.save(l.registryAccess()));
            }
            ct.put("items", items);

            map.put(id, ct);
            spawnVisualEntities(l, ct);
        }
        data.setDirty();
        return count;
    }

    private static List<ItemStack> rollLoot(ServerLevel l, boolean merchant, int tier, HarborStyle style) {
        var rng = l.random;
        var out = new ArrayList<ItemStack>();
        int minQ = tier >= 4 ? 2 : tier >= 3 ? 1 : 0;
        int maxQ = tier >= 4 ? 4 : tier >= 3 ? 3 : tier >= 2 ? 2 : 1;

        if (merchant) {
            // Merchant ships: abundant diverse trade materials, ingots, gems, occult curios, food & occasional fine gear
            out.add(new ItemStack(Items.IRON_INGOT, 3 + tier * 2 + rng.nextInt(5)));
            out.add(new ItemStack(Items.GOLD_INGOT, 1 + tier + rng.nextInt(4)));
            if (rng.nextInt(3) < 2) out.add(new ItemStack(Items.EMERALD, 1 + tier + rng.nextInt(3)));
            if (tier >= 2 && rng.nextInt(3) == 0) out.add(new ItemStack(Items.DIAMOND, 1 + (tier >= 4 ? 1 : 0)));
            Item[] tradeMats = {
                Items.LEATHER, Items.OAK_LOG, Items.WHITE_WOOL, Items.COPPER_INGOT,
                Items.LAPIS_LAZULI, Items.REDSTONE, Items.SUGAR, Items.GUNPOWDER, Items.PRISMARINE_SHARD
            };
            int matPicks = 2 + Math.min(3, tier);
            for (int k = 0; k < matPicks; k++) {
                Item m = tradeMats[rng.nextInt(tradeMats.length)];
                out.add(new ItemStack(m, 3 + rng.nextInt(6 + tier * 2)));
            }
            if (rng.nextInt(3) == 0) {
                // 2.15.1 Shipwreck salvage occult reagents strictly obey the sea region's native materials!
                var reg = style != null && style != HarborStyle.WILD ? style : HarborStyle.NEUTRAL;
                Item regMat = OccultItems.pickRegionalMaterial(l.getSeed(), reg, rng, tier >= 3);
                out.add(new ItemStack(regMat, 1 + (tier >= 3 ? 1 : 0)));
            }
            if (tier >= 3 && rng.nextInt(4) == 0) {
                var reg = style != null && style != HarborStyle.WILD ? style : HarborStyle.NEUTRAL;
                Item rareReg = OccultItems.isNativeRegion(l.getSeed(), OccultItems.ABYSS_PEARL.get(), reg)
                    ? OccultItems.ABYSS_PEARL.get()
                    : OccultItems.pickRegionalMaterial(l.getSeed(), reg, rng, true);
                out.add(new ItemStack(rareReg, 1));
            }
            if (rng.nextInt(2) == 0) {
                var q = Arsenal.rollQuality(rng, minQ, maxQ);
                out.add(rng.nextBoolean() ? Arsenal.randomWeapon(rng, Math.min(3, tier), q)
                    : Arsenal.randomArmor(rng, style, Math.min(4, tier), q));
            }
        } else {
            // Warships & Pirate vessels: weapons, armor, ammo, gunpowder, rations, occult combat consumables
            var wq = Arsenal.rollQuality(rng, minQ, maxQ);
            out.add(Arsenal.randomWeapon(rng, Math.max(1, Math.min(4, tier)), wq));
            if (tier >= 2 || rng.nextBoolean()) {
                var aq = Arsenal.rollQuality(rng, minQ, maxQ);
                out.add(Arsenal.randomArmor(rng, style, Math.max(1, Math.min(4, tier)), aq));
            }
            out.add(new ItemStack(Items.BREAD, 4 + tier * 2 + rng.nextInt(4)));
            out.add(new ItemStack(Items.COOKED_BEEF, 2 + tier + rng.nextInt(4)));
            out.add(new ItemStack(Items.GUNPOWDER, 3 + tier * 2 + rng.nextInt(5)));
            out.add(new ItemStack(Items.IRON_INGOT, 2 + tier + rng.nextInt(4)));
            out.add(new ItemStack(Firearms.LEAD_SHOT.get(), 6 + tier * 4 + rng.nextInt(6)));
            if (style == HarborStyle.FOUNDRY || tier >= 3 && rng.nextInt(3) == 0) {
                out.add(new ItemStack(Firearms.STEAM_SLUG.get(), 4 + rng.nextInt(5)));
            }
            if (tier >= 2 && rng.nextInt(3) == 0) {
                out.add(new ItemStack(style == HarborStyle.FOUNDRY && tier >= 3
                    ? Firearms.REVOLVER.get() : Firearms.FLINTLOCK.get(), 1));
            }
            if (rng.nextInt(3) == 0) {
                var offers = OccultItems.branchOffers();
                if (!offers.isEmpty()) {
                    var pick = offers.get(rng.nextInt(offers.size()));
                    out.add(new ItemStack(pick.item().get(), 1 + (tier >= 3 ? 1 : 0)));
                }
            }
        }
        return out;
    }

    private static void spawnVisualEntities(ServerLevel l, CompoundTag ct) {
        double x = ct.getDouble("x"), z = ct.getDouble("z");
        double y = IslandLayout.SEA_LEVEL + 0.55;
        var pos = BlockPos.containing(x, y, z);
        if (!l.hasChunkAt(pos)) return;
        String id = ct.getString("id");
        boolean merchant = ct.getBoolean("merchant");
        float yaw = ct.getFloat("yaw");

        var disp = new BlockDisplay(EntityType.BLOCK_DISPLAY, l);
        disp.setPos(x, y, z);
        var dTag = new CompoundTag();
        disp.saveWithoutId(dTag);
        dTag.put("block_state", NbtUtils.writeBlockState((merchant ? Blocks.CHEST : Blocks.BARREL).defaultBlockState()));
        var trans = new CompoundTag();
        trans.put("translation", floatList(-0.42f, -0.15f, -0.42f));
        var q = new Quaternionf().rotateY((float) Math.toRadians(yaw));
        trans.put("left_rotation", floatList(q.x, q.y, q.z, q.w));
        trans.put("scale", floatList(0.84f, 0.84f, 0.84f));
        trans.put("right_rotation", floatList(0f, 0f, 0f, 1f));
        dTag.put("transformation", trans);
        disp.load(dTag);
        disp.getPersistentData().putString(TAG_CRATE_ID, id);
        disp.setGlowingTag(merchant || ct.getInt("tier") >= 3);
        l.addFreshEntity(disp);

        var box = new Interaction(EntityType.INTERACTION, l);
        box.setPos(x, y - 0.1, z);
        var bTag = new CompoundTag();
        box.saveWithoutId(bTag);
        bTag.putFloat("width", 1.35f);
        bTag.putFloat("height", 1.25f);
        bTag.putBoolean("response", true);
        box.load(bTag);
        box.getPersistentData().putString(TAG_CRATE_ID, id);
        box.setCustomName(Component.literal(merchant ? "§6漂浮商船货箱 · 右键打捞" : "§e沉船军备箱 · 右键打捞"));
        box.setCustomNameVisible(true);
        l.addFreshEntity(box);

        ct.putUUID("dispId", disp.getUUID());
        ct.putUUID("boxId", box.getUUID());
    }

    private static ListTag floatList(float... vals) {
        var list = new ListTag();
        for (float v : vals) list.add(FloatTag.valueOf(v));
        return list;
    }

    static void tick(ServerLevel l) {
        long now = l.getGameTime();
        if (now % 5 != 0) return;
        var data = get(l);
        var map = data.crates();
        if (map.isEmpty()) return;

        for (String id : new ArrayList<>(map.getAllKeys())) {
            var ct = map.getCompound(id);
            if (now >= ct.getLong("expires")) {
                data.removeCrate(l, id);
                continue;
            }
            double x = ct.getDouble("x"), z = ct.getDouble("z");
            var pos = BlockPos.containing(x, IslandLayout.SEA_LEVEL, z);
            if (!l.hasChunkAt(pos)) continue;

            Entity disp = ct.hasUUID("dispId") ? l.getEntity(ct.getUUID("dispId")) : null;
            Entity box = ct.hasUUID("boxId") ? l.getEntity(ct.getUUID("boxId")) : null;
            if (disp == null || !disp.isAlive() || box == null || !box.isAlive()) {
                if (disp != null) disp.discard();
                if (box != null) box.discard();
                spawnVisualEntities(l, ct);
                data.setDirty();
                continue;
            }
            double bob = Math.sin(now * 0.11 + id.hashCode() * 0.37) * 0.14;
            double y = IslandLayout.SEA_LEVEL + 0.55 + bob;
            disp.setPos(x, y, z);
            box.setPos(x, y - 0.1, z);
            if (now % 25 == 0 && l.hasNearbyAlivePlayer(x, y, z, 96)) {
                boolean merchant = ct.getBoolean("merchant");
                l.sendParticles(merchant ? ParticleTypes.END_ROD : ParticleTypes.SPLASH,
                    x, y + 0.85, z, merchant ? 2 : 4, 0.3, 0.25, 0.3, 0.02);
            }
        }
    }

    static void interact(PlayerInteractEvent.EntityInteract e) {
        if (e.getHand() != InteractionHand.MAIN_HAND) return;
        var target = e.getTarget();
        String id = target.getPersistentData().getString(TAG_CRATE_ID);
        if (id.isEmpty()) return;
        e.setCanceled(true);
        e.setCancellationResult(InteractionResult.SUCCESS);
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isSpectator() || !p.isAlive()) return;
        lootCrate(p, id);
    }

    static boolean lootCrate(ServerPlayer p, String id) {
        var l = p.serverLevel();
        var data = get(l);
        var map = data.crates();
        if (!map.contains(id, Tag.TAG_COMPOUND)) return false;
        var ct = map.getCompound(id);

        int silver = ct.getInt("silver");
        int rations = ct.getInt("rations");
        boolean merchant = ct.getBoolean("merchant");
        String shipName = ct.getString("shipName");

        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        Campaign.inc(hero, "silver", silver);
        Campaign.inc(hero, "food", rations);
        camp.setDirty();

        var itemsTag = ct.getList("items", Tag.TAG_COMPOUND);
        int itemCount = 0;
        for (int i = 0; i < itemsTag.size(); i++) {
            var stack = ItemStack.parseOptional(l.registryAccess(), itemsTag.getCompound(i));
            if (stack.isEmpty()) continue;
            itemCount++;
            if (!p.addItem(stack)) p.drop(stack, false);
        }

        Vec3 pos = new Vec3(ct.getDouble("x"), IslandLayout.SEA_LEVEL + 0.7, ct.getDouble("z"));
        l.sendParticles(ParticleTypes.SPLASH, pos.x, pos.y, pos.z, 18, 0.5, 0.3, 0.5, 0.14);
        l.playSound(null, BlockPos.containing(pos), SoundEvents.CHEST_OPEN, SoundSource.PLAYERS, 1.0f, 1.05f);
        l.playSound(null, BlockPos.containing(pos), SoundEvents.GENERIC_SPLASH, SoundSource.PLAYERS, 0.8f, 1.1f);

        Campaign.msg(p, "打捞「" + shipName + "」" + (merchant ? "商船货箱" : "战舰军备箱")
            + "：银币 +" + silver + "、战团口粮 +" + rations + "、战利品 " + itemCount + " 宗！");
        CorsairWay.onCrateLooted(l, p, merchant, silver);
        data.removeCrate(l, id);
        return true;
    }

    private void removeCrate(ServerLevel l, String id) {
        var map = crates();
        if (!map.contains(id, Tag.TAG_COMPOUND)) return;
        var ct = map.getCompound(id);
        if (ct.hasUUID("dispId")) {
            var e = l.getEntity(ct.getUUID("dispId"));
            if (e != null) e.discard();
        }
        if (ct.hasUUID("boxId")) {
            var e = l.getEntity(ct.getUUID("boxId"));
            if (e != null) e.discard();
        }
        map.remove(id);
        setDirty();
    }
}
