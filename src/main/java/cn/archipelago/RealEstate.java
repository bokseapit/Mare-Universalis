package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerContainerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import cn.archipelago.CivicLife.BuildingSlot;
import cn.archipelago.CivicLife.BuildingType;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;

import static cn.archipelago.IslandLayout.PLAZA_Y;

/**
 * 2.7.0 Urban Real Estate, Dynamic Numerical-World Shop Simulation, Property Compass Guidance,
 * Witness-Based Crime & Guard Pursuit, and Differential City Jail system.
 */
final class RealEstate extends SavedData {
    private static final String SAVE_NAME = "archipelago_realestate";
    private static final Factory<RealEstate> FACTORY = new Factory<>(RealEstate::new, (t, r) -> new RealEstate(t));

    static final int JAIL_THEFT_TICKS = 300;   // 15 seconds (bail allowed)
    static final int JAIL_MURDER_TICKS = 1200; // 60 seconds (NO bail!)
    static final int JAIL_SENTENCE_TICKS = JAIL_THEFT_TICKS;
    static final int JAIL_BAIL_SILVER = 280;
    static final int TRESPASS_GRACE_TICKS = 200; // 10 seconds
    static final long ACCIDENTAL_HIT_WINDOW_TICKS = 160L;
    static final long ACCIDENTAL_DEBOUNCE_TICKS = 15L; // Same-swing sweep / multi-pellet / burn ticks count as the 1st accidental hit!
    static final String ESTATE_COMPASS_TAG = "archipelago_estate_compass";
    static final String SHOP_STAFF_PREFIX = "playershop:";

    static final int MAX_SHOP_STAFF = 4;
    static final String[] SHOP_ROLES = {"武器工坊", "盔甲工坊", "粮油杂货行", "海员酒馆", "船材帆缆行", "秘仪材料铺"};
    static final String[] SHOP_ROLE_DESCS = {
        "战时军需暴涨 · 平时平稳 · 需中等铁料",
        "守城战火热销 · 稳健利润 · 需中等钢料",
        "刚需日用薄利 · 抗衰退强 · 低波动稳赚",
        "商港人流驱动 · 太平旺市 · 围城易亏损",
        "航运商潮联动 · 交易所景气越高赚越多",
        "高毛利秘仪货 · 物料成本高 · 旺市暴利"
    };
    static final int[] SHOP_BASE_INCOME = {145, 140, 118, 155, 152, 185};
    static final int[] SHOP_WAGE_PER_STAFF = {28, 28, 22, 26, 27, 36};
    static final int[] SHOP_BASE_MAT_COST = {52, 50, 36, 46, 54, 78};
    static final String[] INVEST_LABELS = {"节俭备货", "标准备货", "精品满仓"};
    static final double[] INVEST_REV_MULT = {0.72, 1.00, 1.38};
    static final double[] INVEST_COST_MULT = {0.65, 1.00, 1.48};
    static final double[] STAFF_REV_MULT = {0.42, 1.00, 1.50, 1.92, 2.26};

    private static final class TrespassState {
        String siteKey = "";
        int slotIdx = -1;
        long enterTick;
        boolean warned;
        long pirateBrawlUntil;
    }

    private static final class ContainerWatch {
        final String siteKey;
        final BlockPos pos;
        final int slotIdx;
        final long openedTick;
        Map<Item, Integer> snapshot;
        boolean stealthNotified;

        ContainerWatch(String siteKey, BlockPos pos, int slotIdx, long openedTick, Map<Item, Integer> snapshot) {
            this.siteKey = siteKey;
            this.pos = pos.immutable();
            this.slotIdx = slotIdx;
            this.openedTick = openedTick;
            this.snapshot = snapshot;
        }
    }

    private final Map<UUID, TrespassState> trespass = new HashMap<>();
    private final Map<UUID, Long> lastAccidentalHit = new HashMap<>();
    private final Map<UUID, UUID> lastAccidentalVictim = new HashMap<>();
    private final Map<UUID, ContainerWatch> openWatches = new HashMap<>();
    private final Map<UUID, Long> lastPeekWarn = new HashMap<>();

    final CompoundTag root;

    RealEstate() { this(new CompoundTag()); }
    RealEstate(CompoundTag t) { root = t; }

    static RealEstate get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        return root.copy();
    }

    private CompoundTag houses() { return Campaign.section(root, "houses"); }
    private CompoundTag shops() { return Campaign.section(root, "shops"); }
    private CompoundTag jails() { return Campaign.section(root, "jails"); }
    private CompoundTag battleHeat() { return Campaign.section(root, "battleHeat"); }
    private CompoundTag stockedChests() { return Campaign.section(root, "stockedChests"); }
    CompoundTag wanted() { return Campaign.section(root, "wanted"); }

    static void clearWanted(ServerLevel l, UUID playerId) {
        var data = get(l);
        data.wanted().remove(playerId.toString());
        data.lastAccidentalHit.remove(playerId);
        data.lastAccidentalVictim.remove(playerId);
        data.setDirty();
    }

    /** Cascades city sovereignty changes to clear obsolete regime warrants & liberate eligible prisoners. */
    static void onSiteOwnershipChanged(ServerLevel l, Site site, HarborStyle newOwner, UUID newPlayerOwner) {
        if (l == null || site == null) return;
        var data = get(l);
        String key = site.key();
        boolean dirty = false;
        var wMap = data.wanted();
        for (String uid : new ArrayList<>(wMap.getAllKeys())) {
            if (key.equals(wMap.getCompound(uid).getString("wantedSite"))) {
                wMap.remove(uid);
                dirty = true;
            }
        }
        var jMap = data.jails();
        var realms = Realms.get(l);
        for (String uid : new ArrayList<>(jMap.getAllKeys())) {
            var j = jMap.getCompound(uid);
            if (!j.getBoolean("active") || !key.equals(j.getString("siteKey"))) continue;
            UUID pid;
            try { pid = UUID.fromString(uid); } catch (IllegalArgumentException ex) { continue; }
            boolean liberate = newOwner == HarborStyle.CORSAIR
                || pid.equals(newPlayerOwner)
                || (newOwner != null && realms.faction(pid) == newOwner);
            if (!liberate) continue;
            var sp = l.getServer().getPlayerList().getPlayer(pid);
            if (sp != null && sp.serverLevel() == l) {
                releaseFromJail(l, sp, false);
                Campaign.msg(sp, "⚖ 「" + site.name() + "」易主，旧政权牢狱解散，你已获释！");
            } else {
                j.putBoolean("active", false);
                dirty = true;
            }
        }
        if (dirty) data.setDirty();
    }

    static String propKey(Site site, int slotIdx) {
        return site.key() + ":" + slotIdx;
    }

    /** Records nearby battle intensity (siege, raids, naval clashes) to depress local property prices temporarily. */
    static void recordBattleHeat(ServerLevel l, Site site, int delta) {
        if (l == null || site == null || delta <= 0) return;
        var data = get(l);
        var heat = data.battleHeat();
        heat.putInt(site.key(), Math.clamp(heat.getInt(site.key()) + delta, 0, 100));
        data.setDirty();
    }

    /** Computes local battle intensity [0..100] from active sieges, national wars, engaged nearby fleets, and recent battle heat. */
    static int battleIntensity(ServerLevel l, Site site) {
        if (l == null || site == null) return 0;
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var ctrl = WorldDirector.controlOf(l, chart, site);
        int score = get(l).battleHeat().getInt(site.key());
        if (Sieges.get(l).siegeAt(site) != null) score += 45;
        if (ctrl.kind() == WorldDirector.ControlKind.PLAYER_FIEF && ctrl.playerOwner() != null) {
            int pWars = 0;
            for (var n : Polity.NATIONS) if (n != HarborStyle.CORSAIR && realms.playerAtWar(ctrl.playerOwner(), n)) pWars++;
            score += Math.min(30, pWars * 10);
        } else if (ctrl.flag() != null) {
            score += Math.min(30, realms.warCount(ctrl.flag()) * 11);
        }
        var pol = Polity.get(l);
        for (var fl : pol.fleets()) {
            if (fl.status == Polity.FleetStatus.ENGAGED && Math.hypot(fl.x - site.x(), fl.z - site.z()) < 480) {
                score += 14;
            }
        }
        return Math.clamp(score, 0, 100);
    }

    /** Computes local pirate risk [0..100] from lawless Corsair ownership, Polity.pirateThreat, and active nearby Corsair raiders. */
    static int pirateRisk(ServerLevel l, Site site) {
        if (l == null || site == null) return 0;
        int score = isLawlessSite(l, site) ? 62 : 0;
        var pol = Polity.get(l);
        score += Math.max(0, pol.pirateThreat(site));
        for (var fl : pol.fleets()) {
            if (fl.nation == HarborStyle.CORSAIR && fl.ships > 0
                && (site.key().equals(fl.targetSite) || Math.hypot(fl.x - site.x(), fl.z - site.z()) < 420)) {
                score += 18;
            }
        }
        return Math.clamp(score, 0, 100);
    }

    /** Computes numerical-world local trade prosperity multiplier [0.52 .. 1.55] driving both real estate & shop revenue! */
    static double tradeProsperity(ServerLevel l, Site site) {
        if (l == null || site == null) return 1.0;
        var chart = WorldChart.of(l.getSeed());
        var ctrl = WorldDirector.controlOf(l, chart, site);
        var flag = ctrl.dressStyle();
        double mult = site.capital() ? 1.14 : 0.94;
        if (flag == HarborStyle.NEUTRAL || flag == HarborStyle.WINDMILL || flag == HarborStyle.SAFFRON) mult += 0.12;
        if (ctrl.lawless()) mult -= 0.14;

        var pol = Polity.get(l);
        var ledger = pol.ledger(flag);
        if (ledger != null) {
            if (ledger.stance == Polity.Stance.TRADE_BOOM) mult += 0.16;
            else if (ledger.stance == Polity.Stance.AUSTERITY) mult -= 0.08;
            else if (ledger.stance == Polity.Stance.EXPANSION) mult -= 0.05;
        }
        // Link directly to Exchange listed corporations of this nation
        var ex = Exchange.get(l);
        double stockRatioSum = 0.0;
        int stockCount = 0;
        var corps = ex.root.getList("corps", 10);
        for (int i = 0; i < corps.size(); i++) {
            var c = corps.getCompound(i);
            if (!c.getBoolean("listed")) continue;
            if (i < MarketMath.CORPS.length && MarketMath.CORPS[i].nation == flag) {
                int p = Math.max(1, c.getInt("price"));
                int base = Math.max(1, MarketMath.CORPS[i].baseDeci);
                stockRatioSum += Mth.clamp((double) p / base, 0.55, 1.65);
                stockCount++;
            }
        }
        if (stockCount > 0) {
            double avgRatio = stockRatioSum / stockCount;
            mult *= (0.72 + 0.28 * avgRatio);
        }
        // Dockyard supply stability also reflects port commercial health
        double dockMult = CorpGuilds.get(l).priceMult(flag);
        if (dockMult <= 0.92) mult += 0.06;
        else if (dockMult >= 1.45) mult -= 0.08;

        int battle = battleIntensity(l, site);
        int pirate = pirateRisk(l, site);
        mult -= battle * 0.0038;
        mult -= pirate * 0.0028;
        return Mth.clamp(mult, 0.50, 1.58);
    }

    /** Dynamic property price multiplier [0.45 .. 1.38] driven by nearby battle intensity, pirate activity & trade prosperity. */
    static double priceFactor(ServerLevel l, Site site) {
        if (l == null || site == null) return 1.0;
        int battle = battleIntensity(l, site);
        int pirate = pirateRisk(l, site);
        double prosp = tradeProsperity(l, site);
        double factor = 1.0
            - battle * 0.0046
            - pirate * 0.0042
            + (prosp - 1.0) * 0.45;
        if (isLawlessSite(l, site)) factor = Math.min(factor, 0.68);
        return Mth.clamp(factor, 0.45, 1.38);
    }

    static String priceTrendLabel(ServerLevel l, Site site) {
        double f = priceFactor(l, site);
        int pct = (int) Math.round((f - 1.0) * 100.0);
        String sign = pct >= 0 ? ("+" + pct + "%") : (pct + "%");
        int battle = battleIntensity(l, site);
        int pirate = pirateRisk(l, site);
        if (isLawlessSite(l, site) || pirate >= 38) return "海盗频发 " + sign;
        if (battle >= 32) return "战火压低 " + sign;
        if (pct >= 8) return "商潮看涨 " + sign;
        if (pct <= -8) return "行情低迷 " + sign;
        return "行情平稳 " + sign;
    }

    static int housePrice(Site site) {
        return site.capital() ? 2200 : 1250;
    }

    static int shopPrice(Site site) {
        return site.capital() ? 4200 : 2500;
    }

    static int housePrice(ServerLevel l, Site site) {
        return Math.max(500, (int) Math.round(housePrice(site) * priceFactor(l, site) / 10.0) * 10);
    }

    static int shopPrice(ServerLevel l, Site site) {
        return Math.max(1000, (int) Math.round(shopPrice(site) * priceFactor(l, site) / 10.0) * 10);
    }

    static BlockPos propertyWorldPos(Site site, long seed, int slotIdx) {
        if (site == null) return null;
        var slots = CivicLife.buildingCatalog(site, seed);
        if (slotIdx < 0 || slotIdx >= slots.size()) return null;
        return CivicLife.slotEntrance(site, slots.get(slotIdx));
    }

    /** Gives/updates a dedicated Lodestone Property Compass pointing straight to the player's house or shop (without disturbing Quest Compasses). */
    static void givePropertyCompass(ServerLevel l, ServerPlayer p, String label, BlockPos target) {
        if (l == null || p == null || target == null) return;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            var st = p.getInventory().getItem(i);
            if (!st.is(Items.COMPASS)) continue;
            var cd = st.get(DataComponents.CUSTOM_DATA);
            if (cd != null && cd.copyTag().getBoolean(ESTATE_COMPASS_TAG)) {
                p.getInventory().removeItemNoUpdate(i);
            }
        }
        var stack = new ItemStack(Items.COMPASS);
        stack.set(DataComponents.LODESTONE_TRACKER,
            new LodestoneTracker(Optional.of(GlobalPos.of(l.dimension(), target)), false));
        stack.set(DataComponents.CUSTOM_NAME,
            Component.literal("🧭 地产罗盘 · " + label + " (" + target.getX() + ", " + target.getZ() + ")")
                .withStyle(ChatFormatting.AQUA));
        var tag = new CompoundTag();
        tag.putBoolean(ESTATE_COMPASS_TAG, true);
        tag.putInt("tx", target.getX());
        tag.putInt("ty", target.getY());
        tag.putInt("tz", target.getZ());
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        if (!p.getInventory().add(stack)) p.drop(stack, false);
    }

    static void guideToProperty(ServerPlayer p, Site site, int slotIdx, boolean isShop) {
        var l = p.serverLevel();
        BlockPos pos = propertyWorldPos(site, l.getSeed(), slotIdx);
        if (pos == null) {
            Campaign.msg(p, "未能定位该房产坐标。");
            return;
        }
        String label = site.name() + (isShop ? " 商铺#" : " 私宅#") + slotIdx;
        givePropertyCompass(l, p, label, pos);
        int dx = pos.getX() - p.getBlockX();
        int dz = pos.getZ() - p.getBlockZ();
        int dist = (int) Math.round(Math.hypot(dx, dz));
        String dir = bearing(dx, dz);
        if (l.hasChunkAt(pos)) {
            for (int y = 0; y < 14; y++) {
                l.sendParticles(ParticleTypes.END_ROD, pos.getX() + 0.5, pos.getY() + 1.0 + y * 0.7, pos.getZ() + 0.5,
                    2, 0.15, 0.1, 0.15, 0.01);
            }
        }
        l.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.9f, 1.25f);
        Campaign.msg(p, "🧭 已配发「地产罗盘」指引你的" + (isShop ? "商铺" : "私宅") + "【" + label
            + "】：位于" + dir + "约 " + dist + " 格，坐标 (" + pos.getX() + ", " + pos.getY() + ", " + pos.getZ() + ")，门口已挂发光招牌！");
    }

    private static String bearing(int dx, int dz) {
        double deg = Math.toDegrees(Math.atan2(dx, -dz));
        int idx = Math.floorMod((int) Math.round(deg / 45.0), 8);
        return new String[]{"正北", "东北", "正东", "东南", "正南", "西南", "正西", "西北"}[idx];
    }

    static void refreshPortSigns(ServerLevel l, Site site, List<BuildingSlot> slots) {
        if (l == null || site == null || slots == null) return;
        var data = get(l);
        for (int i = 0; i < slots.size(); i++) {
            var sl = slots.get(i);
            String k = propKey(site, i);
            if (sl.type() == BuildingType.RESIDENCE) {
                var h = data.houses().getCompound(k);
                if (h.hasUUID("owner")) {
                    CivicLife.setSlotSign(l, site, sl, "🏠 玩家私宅 #" + i,
                        "屋主：" + h.getString("ownerName"), "私产免驱逐", DyeColor.LIGHT_BLUE);
                }
            } else if (isShopSlotType(sl.type())) {
                var s = data.shops().getCompound(k);
                if (s.hasUUID("owner")) {
                    int role = Math.clamp(s.getInt("role"), 0, SHOP_ROLES.length - 1);
                    int staff = Math.clamp(s.contains("staff") ? s.getInt("staff") : 1, 0, MAX_SHOP_STAFF);
                    CivicLife.setSlotSign(l, site, sl, "🏪 " + SHOP_ROLES[role],
                        "东家：" + s.getString("ownerName"), "伙计 " + staff + " 人 · 营业中", DyeColor.YELLOW);
                }
            }
        }
    }

    static boolean isShopSlotType(BuildingType t) {
        return t == BuildingType.WEAPON_SHOP || t == BuildingType.ARMOR_SHOP
            || t == BuildingType.GROCER || t == BuildingType.TAVERN;
    }

    static boolean handleEmployeeTalk(ServerPlayer p, Folk f) {
        if (p == null || f == null || !f.key.startsWith(SHOP_STAFF_PREFIX)) return false;
        String rest = f.key.substring(SHOP_STAFF_PREFIX.length());
        String[] parts = rest.split(":");
        if (parts.length < 3) return false;
        String siteKey = parts[0];
        int slotIdx = Integer.parseInt(parts[1]);
        var data = get(p.serverLevel());
        var rec = data.shops().getCompound(siteKey + ":" + slotIdx);
        if (rec.hasUUID("owner") && rec.getUUID("owner").equals(p.getUUID())) {
            openShopManage(p, siteKey, slotIdx);
            return true;
        }
        Campaign.msg(p, "🏪 「" + rec.getString("ownerName") + "」的商铺伙计：欢迎光临本号！");
        return true;
    }

    boolean ownsHouse(Site site, int slotIdx, UUID playerId) {
        if (site == null || playerId == null) return false;
        var h = houses().getCompound(propKey(site, slotIdx));
        return h.hasUUID("owner") && h.getUUID("owner").equals(playerId);
    }

    boolean isHouseOwned(Site site, int slotIdx) {
        return houses().getCompound(propKey(site, slotIdx)).hasUUID("owner");
    }

    boolean ownsShop(Site site, int slotIdx, UUID playerId) {
        if (site == null || playerId == null) return false;
        var s = shops().getCompound(propKey(site, slotIdx));
        return s.hasUUID("owner") && s.getUUID("owner").equals(playerId);
    }

    boolean isShopOwned(Site site, int slotIdx) {
        return shops().getCompound(propKey(site, slotIdx)).hasUUID("owner");
    }

    static boolean serving(CompoundTag jail, long now) {
        return jail.getBoolean("active") && now < jail.getLong("releaseTick");
    }

    static boolean isJailed(ServerLevel l, UUID playerId) {
        if (playerId == null) return false;
        var j = get(l).jails().getCompound(playerId.toString());
        return serving(j,l.getGameTime());
    }

    static long jailRemainingSeconds(ServerLevel l, UUID playerId) {
        var j = get(l).jails().getCompound(playerId.toString());
        if (!j.getBoolean("active")) return 0;
        return Math.max(0, (j.getLong("releaseTick") - l.getGameTime() + 19) / 20);
    }

    /** Returns the index in CivicLife.buildingCatalog if (wx, wy, wz) is inside a RESIDENCE slot, else -1. */
    static int insideResidenceSlot(Site site, long seed, double wx, double wy, double wz) {
        if (site == null || site.resource() || site.frontier()) return -1;
        var slots = CivicLife.buildingCatalog(site, seed);
        int dx = (int) Math.floor(wx) - site.x();
        int dz = (int) Math.floor(wz) - site.z();
        int lx = site.localX(dx, dz);
        int lz = site.localZ(dx, dz);
        for (int i = 0; i < slots.size(); i++) {
            var sl = slots.get(i);
            if (sl.type() != BuildingType.RESIDENCE) continue;
            if (Math.abs(lx - sl.localX()) <= 4 && Math.abs(lz - sl.localZ()) <= 4
                && wy >= sl.floorY() - 0.5 && wy <= sl.floorY() + 5.5) {
                return i;
            }
        }
        return -1;
    }

    static boolean isContainerBlock(Block b) {
        return b instanceof ChestBlock || b instanceof BarrelBlock || b instanceof FurnaceBlock
            || b instanceof SmokerBlock || b instanceof BlastFurnaceBlock || b instanceof ShulkerBoxBlock
            || b instanceof DispenserBlock || b instanceof HopperBlock || b instanceof BrewingStandBlock
            || b instanceof CrafterBlock || b instanceof ChiseledBookShelfBlock;
    }

    private static boolean isCitySovereign(ServerLevel l, Site site, UUID uid) {
        return uid != null && site != null && uid.equals(Realms.get(l).sitePlayerOwner(site));
    }

    static boolean isBailAllowed(ServerLevel l, UUID playerId) {
        if (playerId == null) return false;
        var j = get(l).jails().getCompound(playerId.toString());
        return serving(j,l.getGameTime()) && j.getBoolean("allowBail");
    }

    static boolean isWantedAt(ServerLevel l, UUID playerId, Site site) {
        if (playerId == null) return false;
        var w = get(l).wanted().getCompound(playerId.toString());
        if (l.getGameTime() >= w.getLong("wantedUntil")) return false;
        return site == null || site.key().equals(w.getString("wantedSite"));
    }

    static boolean isWantedMurder(ServerLevel l, UUID playerId) {
        if (playerId == null) return false;
        var w = get(l).wanted().getCompound(playerId.toString());
        return l.getGameTime() < w.getLong("wantedUntil") && w.getBoolean("murder");
    }

    /** 2.3.0 Witness check: returns true ONLY if a local alive NPC (not player's troop, not bandit, not excluded victim) sees the player. */
    static boolean hasWitness(ServerLevel l, ServerPlayer p, Site site, Entity exclude) {
        var box = p.getBoundingBox().inflate(26.0, 12.0, 26.0);
        for (var f : l.getEntitiesOfClass(Folk.class, box)) {
            if (f == exclude || !f.isAlive() || f.captain != null || f.onDeck) continue;
            if (f.job == Folk.Job.BANDIT || Tournaments.isArenaFighter(f) || f.key.startsWith("crime:")
                || f.key.startsWith(SHOP_STAFF_PREFIX) || f.key.startsWith("jailguard:") || f.key.startsWith("piratebrawl:") || f.key.startsWith("pirategang:")
                || f.key.startsWith("colony:") || f.key.startsWith("cgarrison:") || f.key.startsWith("cpunitive:")
                || f.key.startsWith("nearfish:")) continue;
            if (site != null && f.site != null && !f.site.key().equals(site.key())) continue;
            if (f.key.startsWith("sortie:") || f.key.startsWith("landing:") || Contracts.sweepOwner(f) != null) continue;
            if (f.hasLineOfSight(p)) return true;
        }
        return false;
    }

    static boolean isLawlessSite(ServerLevel l, Site site) {
        if (site == null) return true;
        return WorldDirector.controlOf(l, WorldChart.of(l.getSeed()), site).lawless();
    }

    static boolean ownsAt(ServerLevel l, Site site, BlockPos pos, UUID uid) {
        if (site == null || site.resource() || site.frontier()) return false;
        int dx = pos.getX() - site.x(), dz = pos.getZ() - site.z();
        int x = site.localX(dx, dz), z = site.localZ(dx, dz);
        var slots = CivicLife.buildingCatalog(site, l.getSeed());
        var data = get(l);
        for (int i = 0; i < slots.size(); i++) {
            var sl = slots.get(i);
            int a = x - sl.localX(), b = z - sl.localZ();
            int along = a * sl.front().getStepX() + b * sl.front().getStepZ();
            int across = a * sl.front().getStepZ() - b * sl.front().getStepX();
            int width = sl.type() == BuildingType.GROCER || sl.type() == BuildingType.TAVERN ? 5 : 4;
            if (Math.abs(across) > width || along < -4 || along > 5
                || pos.getY() < sl.floorY() || pos.getY() > sl.floorY() + 10) continue;
            if (sl.type() == BuildingType.RESIDENCE ? data.ownsHouse(site, i, uid) : data.ownsShop(site, i, uid)) return true;
        }
        return false;
    }

    static boolean isProtectedContainer(ServerLevel l, Site site, BlockPos pos, UUID playerId) {
        if (site == null || site.frontier() || isCitySovereign(l, site, playerId)) return false;
        if (site.resource()) return !Habitat.wild(site, pos.getX(), pos.getZ()) && pos.getY() >= IslandLayout.SEA_LEVEL;
        if (ownsAt(l, site, pos, playerId)) return false;
        if (insideResidenceSlot(site, l.getSeed(), pos.getX()+.5, pos.getY(), pos.getZ()+.5) >= 0) return true;
        // Public access and municipal property are independent. Read the same rotated plan
        // used by worldgen, including uncatalogued warehouses, without claiming player chests.
        if (pos.getY() < IslandLayout.SEA_LEVEL) return false;
        int dx = pos.getX() - site.x(), dz = pos.getZ() - site.z();
        var state = HarborPiece.plan(site, l.getSeed()).get(site.localX(dx,dz), pos.getY()-PLAZA_Y, site.localZ(dx,dz));
        if (state != null && (isContainerBlock(state.getBlock()) || state.getBlock() instanceof DoorBlock)) return true;
        // Older saves may have completed warehouse projects outside the original plan.
        var projects = Works.projects(Campaign.get(l));
        for (int i = 0; i < projects.size(); i++) {
            var job = projects.getCompound(i);
            if (!job.getBoolean("done") || !site.key().equals(job.getString("site"))) continue;
            var delta = pos.subtract(BlockPos.of(job.getLong("base")));
            if (Math.abs(delta.getX()) > 8 || Math.abs(delta.getZ()) > 8) continue;
            var bp = Works.blueprint(job);
            if (bp.kind == Blueprint.Kind.STORE && bp.blocks.stream().anyMatch(c -> c.delta().equals(delta)))
                return !job.hasUUID("builder") || !job.getUUID("builder").equals(playerId);
        }
        return false;
    }

    static final int RESPONSE_RANGE = 64;

    static boolean regularGuard(Folk f, Site site) {
        return f.isAlive() && !Sparring.busy(f) && !f.key.startsWith("jailguard:")
            && (f.job == Folk.Job.GUARD || f.job == Folk.Job.OFFICER || f.job == Folk.Job.LORD || f.job == Folk.Job.RULER)
            && localEnforcer(f,site);
    }

    private static void respond(Folk f, ServerPlayer p, Site site) {
        respond(f, p, site, false);
    }

    private static void respond(Folk f, ServerPlayer p, Site site, boolean urgentAlarm) {
        if (!regularGuard(f,site) || f.distanceToSqr(p) > RESPONSE_RANGE * RESPONSE_RANGE) return;
        boolean skipForCloser = f.getTarget() != null && f.getTarget().isAlive()
            && f.distanceToSqr(f.getTarget()) < f.distanceToSqr(p)
            && !(urgentAlarm && f.distanceToSqr(p) <= 256.0 && !(f.getTarget() instanceof net.minecraft.world.entity.player.Player));
        if (skipForCloser) return;
        f.setTarget(p);
    }

    static boolean pursuing(ServerLevel l, Folk f) {
        return f.getTarget() instanceof ServerPlayer p && regularGuard(f,f.site)
            && p.isAlive() && !p.isCreative() && !p.isSpectator() && p.level() == l
            && f.distanceToSqr(p) <= RESPONSE_RANGE * RESPONSE_RANGE
            && isWantedAt(l,p.getUUID(),f.site)
            && f.site.equals(WorldChart.of(l.getSeed()).at(p.getBlockX(),p.getBlockZ()));
    }

    private static boolean localEnforcer(Folk f, Site site) {
        return site != null && f.site != null && site.key().equals(f.site.key()) && !f.onDeck
            && f.captain == null && f.job.armed() && f.job != Folk.Job.BANDIT && f.job != Folk.Job.TROOP
            && !Tournaments.isArenaFighter(f) && Contracts.sweepOwner(f) == null
            && !f.key.startsWith("landing:") && !f.key.startsWith("sortie:") && !f.key.startsWith("crime:")
            && !f.key.startsWith("colony:") && !f.key.startsWith("cgarrison:") && !f.key.startsWith("cpunitive:")
            && !f.key.startsWith("piratebrawl:") && !f.key.startsWith("pirategang:") && !f.key.startsWith(SHOP_STAFF_PREFIX);
    }

    static boolean isHighValueCityBlock(Block b) {
        return b == Blocks.GOLD_BLOCK || b == Blocks.EMERALD_BLOCK || b == Blocks.DIAMOND_BLOCK
            || b == Blocks.IRON_BLOCK || b == Blocks.LAPIS_BLOCK || b == Blocks.REDSTONE_BLOCK
            || b == Blocks.AMETHYST_BLOCK || b == Blocks.GILDED_BLACKSTONE
            || b == Blocks.COPPER_BLOCK || b == Blocks.WAXED_COPPER_BLOCK
            || b == Blocks.WAXED_EXPOSED_COPPER || b == Blocks.WAXED_OXIDIZED_COPPER
            || b instanceof AnvilBlock || b instanceof EnchantingTableBlock || b instanceof BrewingStandBlock
            || b == Rig.OCCULT_ALTAR.get() || b == Rig.ASTRAL_FORGE.get();
    }

    static boolean isProtectedCityValuable(ServerLevel l, Site site, BlockPos pos, BlockState state, UUID playerId) {
        if (site == null || site.frontier() || state == null || !isHighValueCityBlock(state.getBlock())) return false;
        if (isCitySovereign(l, site, playerId) || ownsAt(l, site, pos, playerId)) return false;
        if (pos.getY() < IslandLayout.SEA_LEVEL) return false;
        if (site.resource()) return !Habitat.wild(site, pos.getX(), pos.getZ());
        int dx = pos.getX() - site.x(), dz = pos.getZ() - site.z();
        var planState = HarborPiece.plan(site, l.getSeed()).get(site.localX(dx, dz), pos.getY() - PLAZA_Y, site.localZ(dx, dz));
        return planState != null && isHighValueCityBlock(planState.getBlock());
    }

    private static Container containerAt(ServerLevel l, BlockPos pos) {
        if (l == null || pos == null || !l.hasChunkAt(pos)) return null;
        BlockState st = l.getBlockState(pos);
        if (st.getBlock() instanceof ChestBlock chest) {
            return ChestBlock.getContainer(chest, st, l, pos, true);
        }
        return l.getBlockEntity(pos) instanceof Container c ? c : null;
    }

    private static Map<Item, Integer> snapshotContainer(ServerLevel l, BlockPos pos) {
        Container c = containerAt(l, pos);
        var map = new HashMap<Item, Integer>();
        if (c == null) return map;
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack st = c.getItem(i);
            if (!st.isEmpty()) map.merge(st.getItem(), st.getCount(), Integer::sum);
        }
        return map;
    }

    private static boolean hasItemRemoved(Map<Item, Integer> before, Map<Item, Integer> after) {
        for (var entry : before.entrySet()) {
            if (after.getOrDefault(entry.getKey(), 0) < entry.getValue()) return true;
        }
        return false;
    }

    /**
     * 2.12.0 Lazily stocks unowned city residential chests/barrels with culturally tailored valuables
     * (compatible with both newly generated residences and existing saves; refreshes at most once every 3 trading days).
     */
    static boolean maybeStockResidenceContainer(ServerLevel l, Site site, BlockPos pos, int slotIdx) {
        if (l == null || site == null || site.resource() || site.frontier() || slotIdx < 0) return false;
        var data = get(l);
        if (data.isHouseOwned(site, slotIdx)) return false;
        Container c = containerAt(l, pos);
        if (c == null) return false;
        for (int i = 0; i < c.getContainerSize(); i++) {
            if (!c.getItem(i).isEmpty()) return false; // Never overwrite existing contents
        }
        long today = Exchange.tradingDay(l);
        String key = Long.toString(pos.asLong());
        var stocked = data.stockedChests();
        if (stocked.contains(key) && today - stocked.getLong(key) < 3L) return false;

        boolean upstairs = pos.getY() >= PLAZA_Y + 5;
        boolean wealthy = site.capital() || upstairs || tradeProsperity(l, site) >= 1.08;
        var rng = new Random(SeaTerrain.mix(l.getSeed() ^ today * 919L, pos.getX() * 31 + pos.getY(), pos.getZ()));
        var style = site.style();
        var loot = new ArrayList<ItemStack>();

        // 1. Household valuables (gold, emeralds, iron, lapis)
        loot.add(new ItemStack(Items.GOLD_NUGGET, 5 + rng.nextInt(wealthy ? 10 : 6)));
        if (wealthy || rng.nextInt(100) < 65) {
            loot.add(new ItemStack(Items.GOLD_INGOT, 1 + rng.nextInt(wealthy ? 3 : 2)));
        }
        if (wealthy && rng.nextInt(100) < 60) {
            loot.add(new ItemStack(Items.EMERALD, 1 + rng.nextInt(3)));
        }
        loot.add(new ItemStack(Items.IRON_INGOT, 2 + rng.nextInt(wealthy ? 5 : 3)));
        if (rng.nextInt(100) < 45) {
            loot.add(new ItemStack(Items.LAPIS_LAZULI, 2 + rng.nextInt(5)));
        }

        // 2. Culturally themed nautical drink or keepsake
        var specs = MaritimeItems.portSpecialties(style);
        if (!specs.isEmpty() && rng.nextInt(100) < 75) {
            var pick = specs.get(rng.nextInt(specs.size()));
            loot.add(new ItemStack(pick.item().get(), 1));
        }

        // 3. Household provisions / ammo / rare occult curiosity
        if (rng.nextInt(100) < 55) {
            loot.add(new ItemStack(rng.nextBoolean() ? Items.COOKED_BEEF : Items.BREAD, 2 + rng.nextInt(4)));
        }
        if (rng.nextInt(100) < 35) {
            loot.add(new ItemStack(Firearms.LEAD_SHOT.get(), 4 + rng.nextInt(6)));
        }
        if (rng.nextInt(100) < (wealthy ? 26 : 12)) {
            Item[] curios = {
                OccultItems.ESSENCE_SHARD.get(), OccultItems.EARTH_CRYSTAL.get(),
                OccultItems.MIST_RESIDUE.get(), Items.AMETHYST_SHARD, OccultItems.TIDE_DRAUGHT.get()
            };
            loot.add(new ItemStack(curios[rng.nextInt(curios.length)], 1 + (wealthy && rng.nextBoolean() ? 1 : 0)));
        }
        if (wealthy && rng.nextInt(100) < 12) {
            loot.add(new ItemStack(Items.DIAMOND, 1));
        }

        int size = c.getContainerSize();
        for (var stack : loot) {
            if (stack.isEmpty()) continue;
            for (int tries = 0; tries < 10; tries++) {
                int slot = rng.nextInt(size);
                if (c.getItem(slot).isEmpty()) {
                    c.setItem(slot, stack);
                    break;
                }
            }
        }
        c.setChanged();
        stocked.putLong(key, today);
        data.setDirty();
        return true;
    }

    /**
     * 2.12.0 Checks whether player p removed any original item from a watched city container.
     * Opening alone only warns; removing items while witnessed triggers theft wanted;
     * removing items unseen succeeds as stealth burglary!
     */
    static boolean checkContainerTheft(ServerLevel l, ServerPlayer p, boolean closing) {
        if (l == null || p == null || p.isCreative() || p.isSpectator()) return false;
        var data = get(l);
        ContainerWatch w = data.openWatches.get(p.getUUID());
        if (w == null) return false;

        Map<Item, Integer> current = snapshotContainer(l, w.pos);
        boolean stolen = hasItemRemoved(w.snapshot, current);
        if (stolen) {
            w.snapshot = current;
            Site site = findSite(WorldChart.of(l.getSeed()), w.siteKey);
            if (site != null && !ownsAt(l, site, w.pos, p.getUUID()) && !isCitySovereign(l, site, p.getUUID())) {
                if (hasWitness(l, p, site, null)) {
                    declareCrime(l, p, site, w.slotIdx, "当众盗窃箱中财物", false);
                } else if (!w.stealthNotified) {
                    w.stealthNotified = true;
                    Campaign.msg(p, "🗝 你趁无人察觉，悄然顺走了箱中财物……");
                    CorsairWay.onStealthTheft(l, p, site, false);
                }
            }
        }

        boolean far = p.distanceToSqr(Vec3.atCenterOf(w.pos)) > 81.0;
        boolean menuClosed = (l.getGameTime() - w.openedTick) >= 2L && p.containerMenu == p.inventoryMenu;
        if (closing || far || menuClosed) {
            data.openWatches.remove(p.getUUID());
        }
        return stolen;
    }

    static void onContainerClose(PlayerContainerEvent.Close e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        var l = p.serverLevel();
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        checkContainerTheft(l, p, true);
    }

    /** 2.12.0 Blocks survival players from placing hoppers under/adjacent to protected city containers to siphon loot! */
    static void onBlockPlace(BlockEvent.EntityPlaceEvent e) {
        if (!(e.getLevel() instanceof ServerLevel l) || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        if (!(e.getPlacedBlock().getBlock() instanceof HopperBlock)) return;
        BlockPos pos = e.getPos();
        Site site = WorldChart.of(l.getSeed()).at(pos.getX(), pos.getZ());
        if (site == null || site.frontier()) return;
        if (isProtectedContainer(l, site, pos.above(), p.getUUID())) {
            e.setCanceled(true);
            p.inventoryMenu.sendAllDataToRemote();
            Campaign.msg(p, "⚠ 严禁在城邦箱柜下方安放漏斗窃取财物！");
            if (hasWitness(l, p, site, null)) {
                declareCrime(l, p, site, -1, "当众试图架设漏斗窃取箱柜", false);
            }
        }
    }

    /** 2.12.0 Opening a protected city container ONLY warns when witnessed; actually taking items triggers wanted! */
    static void onBlockInteract(PlayerInteractEvent.RightClickBlock e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        var l = p.serverLevel();
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (isJailed(l, p.getUUID())) {
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.FAIL);
            boolean bailOk = isBailAllowed(l, p.getUUID());
            Campaign.msg(p, bailOk
                ? "⚖ 你正在服刑中，无法操作物品！按 J 可缴纳保释金。"
                : "⚖ 你因杀人重罪服刑中（严禁保释），无法操作物品！");
            return;
        }
        // 2.14.2 Block placing a hopper under a protected city container BEFORE item consumption!
        if (e.getItemStack().getItem() instanceof net.minecraft.world.item.BlockItem bi
                && bi.getBlock() instanceof HopperBlock && e.getFace() != null) {
            BlockPos placePos = e.getPos().relative(e.getFace());
            Site hSite = WorldChart.of(l.getSeed()).at(placePos.getX(), placePos.getZ());
            if (hSite != null && !hSite.frontier() && isProtectedContainer(l, hSite, placePos.above(), p.getUUID())) {
                e.setUseItem(net.neoforged.neoforge.common.util.TriState.FALSE);
                e.setCanceled(true);
                e.setCancellationResult(InteractionResult.FAIL);
                p.inventoryMenu.sendAllDataToRemote();
                Campaign.msg(p, "⚠ 严禁在城邦箱柜下方安放漏斗窃取财物！");
                if (hasWitness(l, p, hSite, null)) {
                    declareCrime(l, p, hSite, -1, "当众试图架设漏斗窃取箱柜", false);
                }
                return;
            }
        }
        var block = l.getBlockState(e.getPos()).getBlock();
        if (!isContainerBlock(block)) return;
        if (p.isSecondaryUseActive() && (!p.getMainHandItem().isEmpty() || !p.getOffhandItem().isEmpty())) return;
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(e.getPos().getX(), e.getPos().getZ());
        if (!isProtectedContainer(l, site, e.getPos(), p.getUUID())) return;

        int slotIdx = site.resource() ? -1 : insideResidenceSlot(site, l.getSeed(), e.getPos().getX() + 0.5, e.getPos().getY(), e.getPos().getZ() + 0.5);
        if (slotIdx >= 0) maybeStockResidenceContainer(l, site, e.getPos(), slotIdx);

        var data = get(l);
        long now = l.getGameTime();
        data.openWatches.put(p.getUUID(), new ContainerWatch(site.key(), e.getPos(), slotIdx, now, snapshotContainer(l, e.getPos())));

        // 2.12.0 Opening alone NEVER triggers wanted; if witnessed, issue a clear warning instead!
        if (hasWitness(l, p, site, null)) {
            long prevWarn = data.lastPeekWarn.getOrDefault(p.getUUID(), -1000L);
            if (now - prevWarn >= 30L) {
                data.lastPeekWarn.put(p.getUUID(), now);
                Campaign.msg(p, isLawlessSite(l, site)
                    ? "⚠ 目击海盗盯住了你：随便翻看看看行，敢拿里面的东西就拔刀！"
                    : "⚠ 目击警告：这是他人私宅/城邦箱柜！只打开查看不会通缉，若取走其中物品被发现将立即遭通缉！");
                l.playSound(null, p.blockPosition(), SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.BLOCKS, 0.7f, 0.85f);
            }
        }
    }

    static void onBlockBreak(BlockEvent.BreakEvent e) {
        if (!(e.getPlayer() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        var l = p.serverLevel();
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (isJailed(l, p.getUUID())) {
            e.setCanceled(true);
            Campaign.msg(p, isBailAllowed(l, p.getUUID())
                ? "⚖ 监狱严禁破坏设施或越狱！请按 J 缴纳保释金或静候刑满。"
                : "⚖ 杀人重犯严禁越狱与保释！请静候 60 秒刑满。");
            return;
        }
        if (!p.gameMode.isSurvival()) return;
        var pos = e.getPos();
        var state = e.getState();
        var block = state.getBlock();
        var site = WorldChart.of(l.getSeed()).at(pos.getX(), pos.getZ());
        boolean protectedContainer = (block instanceof DoorBlock || isContainerBlock(block))
            && isProtectedContainer(l, site, pos, p.getUUID());
        boolean protectedValuable = !protectedContainer && isProtectedCityValuable(l, site, pos, state, p.getUUID());
        if (!protectedContainer && !protectedValuable) return;
        if (!hasWitness(l, p, site, null)) {
            if (protectedValuable) CorsairWay.onStealthTheft(l, p, site, true);
            return; // 2.3.0 Unseen -> stealth burglary succeeds without alarm!
        }
        int slotIdx = site.resource() ? -1 : insideResidenceSlot(site, l.getSeed(), pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        declareCrime(l, p, site, slotIdx, protectedValuable ? "当众盗挖城邦贵重财物" : "当众破门盗窃财物", false);
    }

    /** 2.3.0 Handles BOTH (A) guard defeating a wanted player -> send to jail, and (B) player assaulting an innocent NPC on any island! */
    static void onLivingDamage(LivingDamageEvent.Pre e) {
        if (!(e.getEntity().level() instanceof ServerLevel l) || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var chart = WorldChart.of(l.getSeed());
        if (e.getNewDamage() <= 0) return;
        // Use post-mitigation damage. A warrant cannot turn falls, duels or distant battles into arrests.
        if (e.getEntity() instanceof ServerPlayer p) {
            if (p.isCreative() || p.isSpectator() || p.getHealth() > e.getNewDamage()
                || !(e.getSource().getEntity() instanceof Folk f)) return;
            var site = chart.at(p.getBlockX(), p.getBlockZ());
            if (site == null || Sieges.get(l).siegeAt(site) != null) return;
            if (!localEnforcer(f, site) || !isWantedAt(l, p.getUUID(), site)) return;
            var warrant = get(l).wanted().getCompound(p.getUUID().toString());
            if (arrestPlayer(l, p, site, warrant.getString("wantedReason"), warrant.getBoolean("murder"))) {
                e.setNewDamage(0);
                p.clearFire();
                p.removeEffect(net.minecraft.world.effect.MobEffects.POISON);
                p.removeEffect(net.minecraft.world.effect.MobEffects.WITHER);
                p.fallDistance = 0;
            }
            return;
        }

        // (B) Player (or player's troop) attacks a Pirate Bay gang member -> only that gang side turns on the player!
        if (!(e.getEntity() instanceof Folk victim)) return;
        ServerPlayer p = resolveAttacker(l, e.getSource().getEntity());
        if (p == null) return;
        Site site = victim.site != null ? victim.site : chart.at(victim.getBlockX(), victim.getBlockZ());
        if (victim.key.startsWith("pirategang:") && !p.isCreative() && !p.isSpectator() && !Sparring.busy(p)) {
            engageLawlessVictim(l, p, victim, site);
            return;
        }
        boolean allowSameSwingDebounce = Firearms.firing(p)
            || e.getSource().is(net.minecraft.tags.DamageTypeTags.IS_FIRE)
            || e.getSource().is(net.minecraft.world.damagesource.DamageTypes.INDIRECT_MAGIC)
            || e.getSource().is(net.minecraft.world.damagesource.DamageTypes.MAGIC)
            || (e.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK) && e.getNewDamage() > 0);
        handleNpcAssaultHit(l, p, victim, site, e.getNewDamage(), allowSameSwingDebounce);
    }

    /** 2.4.0 Evaluates a non-lethal player hit on an innocent NPC (Mystic or ordinary): 1st hit = accidental-hit grace warning; 2nd hit within 8s = Wanted! */
    static boolean handleNpcAssaultHit(ServerLevel l, ServerPlayer p, Folk victim, Site site, float amount) {
        return handleNpcAssaultHit(l, p, victim, site, amount, false);
    }

    static boolean handleNpcAssaultHit(ServerLevel l, ServerPlayer p, Folk victim, Site site, float amount, boolean liveEventDebounce) {
        if (p == null || victim == null || !isInnocentLocalNpc(victim)) return false;
        if (Sparring.busy(p) || Sparring.busy(victim) || Sparring.recentlySparred(l, p)) return false;
        if (p.isCreative() || p.isSpectator()) return false;
        var chart = WorldChart.of(l.getSeed());
        if (site == null || site.frontier() || isCitySovereign(l, site, p.getUUID())) return false;
        if (Sieges.get(l).siegeAt(site) != null) return false;

        // 2.15.26 Lawless Pirate Bay: NO 1st-hit accidental warning, NO wanted warrant!
        // Attacking pirates or wandering mystics immediately makes them fight back regardless of faction diplomacy!
        if (isLawlessSite(l, site)) {
            engageLawlessVictim(l, p, victim, site);
            return true;
        }

        var owner = Realms.get(l).owner(chart, site);
        if (owner != null && Realms.get(l).playerHostileTo(l, p.getUUID(), owner.flag()) && !isWantedAt(l, p.getUUID(), site)) return false;

        // If lethal, defer to onNpcDeath so a silent 1-shot kill with no other witness stays unseen!
        if (victim.getHealth() - amount <= 0.0f) return false;
        boolean seen = victim.hasLineOfSight(p) || hasWitness(l, p, site, victim);
        if (!seen) return false;

        long now = l.getGameTime();
        // 2.4.0 Accidental-hit grace: 1st hit on ANY innocent NPC (Mystic or ordinary!) is treated as possible accidental friendly fire;
        // Same-tick sweep / multi-pellet firearm / fire-DOT / AoE skill hits from that same 1st hit stay inside the 1st-hit grace!
        if (!isWantedAt(l, p.getUUID(), site)) {
            var data = get(l);
            long prev = data.lastAccidentalHit.getOrDefault(p.getUUID(), -10_000L);
            UUID prevVictim = data.lastAccidentalVictim.get(p.getUUID());
            long elapsed = now - prev;
            boolean sameMultiHitAttack = liveEventDebounce && elapsed <= ACCIDENTAL_DEBOUNCE_TICKS
                && (Firearms.firing(p) || elapsed == 0L || (prevVictim != null && !prevVictim.equals(victim.getUUID())));
            if (sameMultiHitAttack) {
                if (victim.getTarget() == p) victim.setTarget(null);
                if (victim.getLastHurtByMob() == p) victim.setLastHurtByMob(null);
                return false;
            }
            if (elapsed > ACCIDENTAL_HIT_WINDOW_TICKS) {
                data.lastAccidentalHit.put(p.getUUID(), now);
                data.lastAccidentalVictim.put(p.getUUID(), victim.getUUID());
                if (victim.getTarget() == p) victim.setTarget(null);
                if (victim.getLastHurtByMob() == p) victim.setLastHurtByMob(null);
                Campaign.msg(p, "⚠ 误伤警告：你击中了「" + victim.person + "」。8 秒内再伤当地居民被发现，"
                    + (isLawlessSite(l, site) ? "海盗将拔刀反击！" : "将遭通缉！"));
                return false;
            }
            data.lastAccidentalHit.remove(p.getUUID());
            data.lastAccidentalVictim.remove(p.getUUID());
        }
        declareCrime(l, p, site, -1, "当众连续袭击" + victim.job.title, false);
        return true;
    }

    /** 2.3.0 Handles killing an innocent NPC: unseen = nothing happens; witnessed = Murder Wanted (60s jail, NO bail)! */
    static void onNpcDeath(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof Folk victim) || !(victim.level() instanceof ServerLevel l)) return;
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (!isInnocentLocalNpc(victim)) return;
        ServerPlayer p = resolveAttacker(l, e.getSource().getEntity());
        if (p == null || p.isCreative() || p.isSpectator()) return;
        if (Sparring.busy(p) || Sparring.busy(victim) || Sparring.recentlySparred(l, p)) return;
        var chart = WorldChart.of(l.getSeed());
        Site site = victim.site != null ? victim.site : chart.at(victim.getBlockX(), victim.getBlockZ());
        if (site == null || site.frontier() || isCitySovereign(l, site, p.getUUID())) return;
        if (Sieges.get(l).siegeAt(site) != null) return;
        // 2.15.26 Lawless Pirate Bay has no police/murder warrants: defeating pirates or wanderers triggers no arrest alarm.
        if (isLawlessSite(l, site)) return;
        // Strict witness check EXCLUDING the slain victim! Unseen kill -> ZERO alarm!
        if (!hasWitness(l, p, site, victim)) return;
        declareCrime(l, p, site, -1, "当众杀害" + victim.job.title, true);
    }

    /** 2.15.26-2.15.27 Immediate lawless retaliation in Pirate Bay: attacked pirates, gang members & wanderers fight back on the 1st hit; unarmed vendors flee! */
    private static void engageLawlessVictim(ServerLevel l, ServerPlayer p, Folk victim, Site site) {
        long now = l.getGameTime();
        boolean civilianVendor = (victim.job == Folk.Job.TRADE || victim.job == Folk.Job.INN || victim.job == Folk.Job.SMITH)
            && !WanderingMystics.isWanderer(victim);
        if (!civilianVendor) {
            victim.getPersistentData().putUUID("lawlessFoe", p.getUUID());
            victim.getPersistentData().putLong("lawlessFoeUntil", now + 1200L);
            victim.mode = "free";
            if (WanderingMystics.isWanderer(victim)) {
                victim.ambushTarget = p.getUUID();
            }
            victim.setTarget(p);
        }
        // If attacking a pirate gang member, ONLY their same-serial same-side gangmates turn on the player!
        // If attacking a Corsair officer/ruler, close armed Corsair buddies within 10 blocks jump in!
        String gangTag = victim.getPersistentData().getString("pirateGangSide");
        long gangSerial = victim.getPersistentData().getLong("pirateGangSerial");
        boolean rallyClosePirates = !gangTag.isEmpty() || !victim.officerId.isEmpty() || victim.job == Folk.Job.RULER || victim.job == Folk.Job.OFFICER;
        if (rallyClosePirates) {
            for (var ally : l.getEntitiesOfClass(Folk.class, victim.getBoundingBox().inflate(14.0, 5.0, 14.0))) {
                if (ally == victim || !ally.isAlive() || ally.captain != null || Sparring.busy(ally)) continue;
                boolean sameGang = !gangTag.isEmpty()
                    && gangSerial == ally.getPersistentData().getLong("pirateGangSerial")
                    && gangTag.equals(ally.getPersistentData().getString("pirateGangSide"));
                boolean closeCorsair = gangTag.isEmpty() && !WanderingMystics.isWanderer(ally)
                    && !ally.key.startsWith("pirategang:") && ally.style == HarborStyle.CORSAIR
                    && (ally.job.armed() || ally.job == Folk.Job.CITIZEN);
                if (sameGang || closeCorsair) {
                    ally.getPersistentData().putUUID("lawlessFoe", p.getUUID());
                    ally.getPersistentData().putLong("lawlessFoeUntil", now + 1200L);
                    ally.mode = "free";
                    ally.setTarget(p);
                }
            }
        }
    }

    private static boolean isInnocentLocalNpc(Folk f) {
        if (f == null || f.captain != null || f.onDeck || Sparring.busy(f)) return false;
        if (f.job == Folk.Job.BANDIT || Tournaments.isArenaFighter(f) || Contracts.sweepOwner(f) != null) return false;
        return !f.key.startsWith("crime:") && !f.key.startsWith("sortie:")
            && !f.key.startsWith("landing:") && !f.key.startsWith("jailguard:") && !f.key.startsWith(SHOP_STAFF_PREFIX)
            && !f.key.startsWith("piratebrawl:") && !f.key.startsWith("pirategang:") && !f.key.startsWith("nearfish:")
            && !f.key.startsWith("colony:") && !f.key.startsWith("cgarrison:") && !f.key.startsWith("cpunitive:");
    }

    private static ServerPlayer resolveAttacker(ServerLevel l, Entity cause) {
        if (cause instanceof ServerPlayer p) return p;
        if (cause instanceof Folk f && f.captain != null && l.getPlayerByUUID(f.captain) instanceof ServerPlayer p) return p;
        return null;
    }

    static void triggerTrespassViolation(ServerLevel l, ServerPlayer p, Site site, int slotIdx, String reason) {
        declareCrime(l, p, site, slotIdx, reason, false);
    }

    static void declareCrime(ServerLevel l, ServerPlayer p, Site site, int slotIdx, String reason, boolean murder) {
        if (site == null || p == null || p.isCreative() || p.isSpectator() || isJailed(l,p.getUUID())) return;
        var data = get(l);
        var state = data.trespass.computeIfAbsent(p.getUUID(), k -> new TrespassState());
        long now = l.getGameTime();
        if (isLawlessSite(l, site)) {
            if (now >= state.pirateBrawlUntil) {
                state.pirateBrawlUntil = now + 120;
                Campaign.msg(p, "☠ 「" + site.name() + "」没有城防警卫与监狱，目击海盗怒骂拔刀冲了上来！");
                summonEnforcer(l, p, site, Folk.Job.BANDIT, "怒气海盗", "piratebrawl:" + p.getUUID() + ":0");
            }
            return;
        }
        var warrant = Campaign.section(data.wanted(), p.getUUID().toString());
        boolean wasActive = now < warrant.getLong("wantedUntil") && site.key().equals(warrant.getString("wantedSite"));
        boolean wasMurder = wasActive && warrant.getBoolean("murder");
        boolean isMurder = murder || wasMurder;
        warrant.putLong("wantedUntil", now + (isMurder ? 1800L : 1200L));
        warrant.putString("wantedSite", site.key());
        warrant.putString("wantedReason", isMurder && !murder ? warrant.getString("wantedReason") : reason);
        warrant.putBoolean("murder", isMurder);
        data.setDirty();

        double respSq = RESPONSE_RANGE * RESPONSE_RANGE;
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.level() == l && !f.isRemoved() && f.isAlive()
                && f.distanceToSqr(p) <= respSq) {
                respond(f, p, site, true);
            }
        }
        var respBox = p.getBoundingBox().inflate(RESPONSE_RANGE, 24.0, RESPONSE_RANGE);
        for (var f : l.getEntitiesOfClass(Folk.class, respBox)) {
            if (f != null && f.isAlive() && !f.isRemoved()) {
                respond(f, p, site, true);
            }
        }

        if (!wasActive || (murder && !wasMurder)) {
            String crimeHint = isMurder
                ? "【杀人重罪通缉 · 战败入狱 60 秒且不准保释】"
                : "【盗窃/治安通缉 · 战败入狱 15 秒允许保释】";
            Campaign.msg(p, "🚨 目击者高呼报警！你在「" + site.name() + "」因「" + reason + "」被宣布通缉！"
                + crimeHint + " 附近守军将赶来缉拿你，被击败将被押入大牢！");
            l.playSound(null, p.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.3f, isMurder ? 0.7f : 0.95f);
        }
    }

    private static Folk summonEnforcer(ServerLevel l, ServerPlayer p, Site site, Folk.Job job, String title, String key) {
        BlockPos around = Settlements.nearby(l, p.blockPosition().offset(l.random.nextInt(9) - 4, 0, l.random.nextInt(9) - 4), 5);
        if (around == null) around = p.blockPosition();
        var f = new Folk(Folk.TYPE.get(), l);
        f.key = key;
        f.site = site;
        f.home = around;
        f.customTitle = title;
        var owner = Realms.get(l).owner(WorldChart.of(l.getSeed()), site);
        var style = owner != null ? owner.flag() : (site.resource() ? Outpost.palette(site.kind()) : site.style());
        f.dress(job, style, Folk.identity(style, SeaTerrain.mix(l.getSeed(), p.getBlockX(), key.hashCode())), 4, 0, key.hashCode());
        f.moveTo(around.getX() + 0.5, around.getY(), around.getZ() + 0.5, 0, 0);
        f.setTarget(p);
        return l.addFreshEntity(f) ? f : null;
    }

    static boolean arrestPlayer(ServerLevel l, ServerPlayer p, Site site, String reason) {
        return arrestPlayer(l, p, site, reason, false);
    }

    /** Arrests a defeated wanted player on ANY non-pirate island (15s + bail for theft/trespass; 60s NO bail for murder!). */
    static boolean arrestPlayer(ServerLevel l, ServerPlayer p, Site site, String reason, boolean murder) {
        if (site == null || isLawlessSite(l, site) || p.isCreative() || p.isSpectator()) return false;
        var data = get(l);
        var camp = Campaign.get(l);
        var h = camp.hero(p.getUUID());
        int silver = h.getInt("silver");
        int fine = silver > 0 ? Math.min(silver, Math.clamp(silver / (murder ? 6 : 10), murder ? 80 : 35, murder ? 350 : 180)) : 0;
        if (fine > 0) Campaign.inc(h, "silver", -fine);
        Campaign.addHonor(l, p.getUUID(), murder ? -12 : -4);
        camp.setDirty();

        int sentenceTicks = murder ? JAIL_MURDER_TICKS : JAIL_THEFT_TICKS;
        boolean allowBail = !murder;
        BlockPos cell = ensureJailCell(l, site);
        var j = Campaign.section(data.jails(), p.getUUID().toString());
        j.putBoolean("active", true);
        j.putBoolean("murder", murder);
        j.putBoolean("allowBail", allowBail);
        j.putString("siteKey", site.key());
        j.putString("siteName", site.name());
        j.putInt("cellX", cell.getX());
        j.putInt("cellY", cell.getY());
        j.putInt("cellZ", cell.getZ());
        j.putLong("releaseTick", l.getGameTime() + sentenceTicks);
        j.putInt("bail", allowBail ? JAIL_BAIL_SILVER : 0);
        j.putString("reason", reason == null || reason.isEmpty() ? (murder ? "当众行凶杀人" : "盗窃扰乱治安") : reason);
        data.setDirty();

        data.wanted().remove(p.getUUID().toString());
        data.trespass.remove(p.getUUID());
        data.lastAccidentalHit.remove(p.getUUID());
        clearJailGuards(l, p.getUUID());
        // 2.4.0 Entering jail immediately fails all active accepted quests & aborts active sparring/arena/voyage/solo-siege sessions!
        Contracts.failAllOnJail(l, p);
        Sparring.abortFor(p, "遭缉捕入狱，切磋中止。");
        Tournaments.abortForArrest(l, p);
        WorldDirector.onPlayerArrested(l, p, site);
        // Clear aggro from remaining island guards so they don't camp outside jail
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.level() == l && f.isAddedToLevel() && !f.isRemoved() && f.getTarget() == p) {
                f.setTarget(null);
            }
        }

        p.teleportTo(l, cell.getX() + 0.5, cell.getY() + 0.1, cell.getZ() + 0.5, p.getYRot(), 0);
        p.setHealth(Math.max(p.getHealth(), 8.0f));
        l.playSound(null, cell, SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1.1f, 0.75f);
        String bailMsg = allowBail
            ? ("请按 J 缴纳 " + JAIL_BAIL_SILVER + " 银保释金，或静候 " + (sentenceTicks / 20) + " 秒刑满释放。")
            : ("杀人重罪严禁保释！必须关押满 " + (sentenceTicks / 20) + " 秒方可获释。");
        Campaign.msg(p, "⚖ 你被卫兵击败，因「" + j.getString("reason") + "」押入「" + site.name() + "」牢房！"
            + (fine > 0 ? "没收罚金 " + fine + " 银。" : "") + bailMsg);
        return true;
    }

    private static void clearJailGuards(ServerLevel l, UUID playerId) {
        String prefix = "jailguard:" + playerId + ":";
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.level() == l && f.key.startsWith(prefix)) f.discard();
        }
    }

    private static Site findSite(WorldChart chart, String key) {
        if (key == null || key.isEmpty()) return null;
        for (var pt : chart.ports()) if (pt.key().equals(key)) return pt;
        for (var res : chart.resources) if (res.key().equals(key)) return res;
        return null;
    }

    /** Ensures a physical 5x4x5 Stone Brick + Iron Bars Jail cell exists at a safe dry spot on ANY island (main, town, resource). */
    static BlockPos ensureJailCell(ServerLevel l, Site site) {
        int ox = site.resource() ? site.x() + 10 : site.x() + site.rotateX(-16, -24);
        int oz = site.resource() ? site.z() - 10 : site.z() + site.rotateZ(-16, -24);
        int oy = site.resource() ? Math.max(PLAZA_Y + 1, SeaTerrain.surface(ox, oz, l.getSeed()) + 1) : PLAZA_Y + 1;
        BlockPos origin = new BlockPos(ox, oy, oz);
        if (l.hasChunkAt(origin)) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    for (int dy = -1; dy <= 3; dy++) {
                        BlockPos pos = origin.offset(dx, dy, dz);
                        if (!l.hasChunkAt(pos)) continue;
                        boolean border = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                        if (dy == -1 || dy == 3) {
                            l.setBlock(pos, Blocks.STONE_BRICKS.defaultBlockState(), 2);
                        } else if (border) {
                            boolean window = dz == 2 && Math.abs(dx) <= 1 && (dy == 1 || dy == 2);
                            l.setBlock(pos, (window ? Blocks.IRON_BARS : Blocks.STONE_BRICKS).defaultBlockState(), 2);
                        } else {
                            l.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                        }
                    }
                }
            }
            l.setBlock(origin.offset(0, 2, 0), Blocks.LANTERN.defaultBlockState(), 2);
        }
        return origin;
    }

    static void onPlayerRespawn(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerRespawnEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        var overworld = p.server.overworld();
        if (!(overworld.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var j = get(overworld).jails().getCompound(p.getUUID().toString());
        if (j.getBoolean("active") && serving(j, overworld.getGameTime())) {
            p.teleportTo(overworld, j.getInt("cellX") + 0.5, j.getInt("cellY") + 0.1, j.getInt("cellZ") + 0.5, p.getYRot(), 0);
            Campaign.msg(p, "⚖ 刑期尚未届满，你已被押回原牢房继续服刑（剩 " + jailRemainingSeconds(overworld, p.getUUID()) + " 秒）。");
        }
    }

    static void onPlayerChangedDimension(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        var overworld = p.server.overworld();
        if (!(overworld.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (p.serverLevel() == overworld) return;
        var j = get(overworld).jails().getCompound(p.getUUID().toString());
        if (j.getBoolean("active") && serving(j, overworld.getGameTime())) {
            p.teleportTo(overworld, j.getInt("cellX") + 0.5, j.getInt("cellY") + 0.1, j.getInt("cellZ") + 0.5, p.getYRot(), 0);
            Campaign.msg(p, "⚖ 服刑期间严禁跨维度越狱，你已被押回牢房！");
        }
    }

    static boolean payBail(ServerPlayer p) {
        var l = p.serverLevel();
        var data = get(l);
        var j = data.jails().getCompound(p.getUUID().toString());
        if (!j.getBoolean("active")) {
            Campaign.msg(p, "你当前并未在监狱服刑。");
            return false;
        }
        if (!serving(j,l.getGameTime())) {
            releaseFromJail(l, p, false);
            return true;
        }
        if (!j.getBoolean("allowBail")) {
            Campaign.msg(p, "⚖ 你因杀人重罪入狱（60秒），严禁保释！还剩 " + jailRemainingSeconds(l, p.getUUID()) + " 秒刑期。");
            return false;
        }
        int bail = Math.max(50, j.getInt("bail"));
        var camp = Campaign.get(l);

        if (!Campaign.pay(p, camp.hero(p.getUUID()), bail)) return false;
        camp.setDirty();
        releaseFromJail(l, p, true);
        return true;
    }

    static void releaseFromJail(ServerLevel l, ServerPlayer p, boolean bailed) {
        var data = get(l);
        var j = data.jails().getCompound(p.getUUID().toString());
        if (!j.getBoolean("active")) return;
        String siteKey = j.getString("siteKey");
        j.putBoolean("active", false);
        data.setDirty();
        var chart = WorldChart.of(l.getSeed());
        Site target = findSite(chart, siteKey);
        if (target != null) {
            BlockPos out = new BlockPos(target.dockX(), PLAZA_Y + 1, target.landing());
            p.teleportTo(l, out.getX() + 0.5, out.getY() + 0.1, out.getZ() + 0.5, p.getYRot(), 0);
        }
        l.playSound(null, p.blockPosition(), SoundEvents.IRON_DOOR_OPEN, SoundSource.BLOCKS, 1.0f, 1.0f);
        Campaign.msg(p, bailed ? "⚖ 已缴纳保释金，你获准立即走出监狱。" : "⚖ 刑期已满，狱卒打开牢门放你回归码头广场。");
    }

    static void tick(ServerLevel l, Map<String, Folk> live, Set<String> active) {
        var data = get(l);
        data.settleDaily(l);
        long now = l.getGameTime();
        var chart = WorldChart.of(l.getSeed());
        if (now % 40 == 0) data.populateOwnedShops(l, chart, live, active);
        else {
            for (var k : live.keySet()) if (k.startsWith(SHOP_STAFF_PREFIX)) active.add(k);
        }

        for (var p : l.players()) {
            if (p.isSpectator() || !p.isAlive()) continue;
            UUID uid = p.getUUID();

            // 1. Jail sentence countdown & strict anti-jailbreak confinement
            var j = data.jails().getCompound(uid.toString());
            if (j.getBoolean("active")) {
                if (now >= j.getLong("releaseTick")) {
                    releaseFromJail(l, p, false);
                } else if (!p.isCreative()) {
                    double cx = j.getInt("cellX") + 0.5, cy = j.getInt("cellY"), cz = j.getInt("cellZ") + 0.5;
                    if (p.distanceToSqr(cx, cy, cz) > 8.5) {
                        p.teleportTo(l, cx, cy + 0.1, cz, p.getYRot(), 0);
                        Campaign.msg(p, j.getBoolean("allowBail")
                            ? ("⚖ 狱卒严防死守，无法越狱！剩 " + jailRemainingSeconds(l, uid) + " 秒刑期（按 J 可保释）。")
                            : ("⚖ 杀人重犯严禁越狱与保释！还剩 " + jailRemainingSeconds(l, uid) + " 秒刑期。"));
                    }
                }
                continue;
            }
            if (p.isCreative()) continue;
            if (data.openWatches.containsKey(uid)) checkContainerTheft(l, p, false);
            var brawler = live.get("piratebrawl:" + uid + ":0");
            if (brawler != null && brawler.distanceToSqr(p) < 48*48 && brawler.tickCount < 120)
                active.add(brawler.key);

            // 2. Active Wanted guard combat pursuit (NO instant proximity arrest — guards fight until player is defeated!)
            var st = data.trespass.computeIfAbsent(uid, k -> new TrespassState());
            var warrant = data.wanted().getCompound(uid.toString());
            if (now < warrant.getLong("wantedUntil")) {
                Site site = chart.at(p.getBlockX(), p.getBlockZ());
                if (site == null || !site.key().equals(warrant.getString("wantedSite"))) continue;
                if (isLawlessSite(l, site)) {
                    clearWanted(l, uid);
                    clearJailGuards(l, uid);
                    continue;
                }
                for (var f : live.values()) respond(f,p,site);
                continue;
            }
            if (data.wanted().contains(uid.toString())) {
                data.wanted().remove(uid.toString());
                data.setDirty();
            }

            // 3. Unowned residence trespassing detection — ONLY triggers if witnessed (paused during sieges/arena)!
            Site site = chart.at(p.getBlockX(), p.getBlockZ());
            int slotIdx = insideResidenceSlot(site, l.getSeed(), p.getX(), p.getY(), p.getZ());
            boolean exempt = site != null && (Sieges.get(l).siegeAt(site) != null
                || Tournaments.inActiveMatch(l, uid) || Tournaments.isWatchingBet(l, uid));
            if (site != null && !exempt && slotIdx >= 0 && !data.ownsHouse(site, slotIdx, uid) && !isCitySovereign(l, site, uid)
                && hasWitness(l, p, site, null)) {
                if (!site.key().equals(st.siteKey) || st.slotIdx != slotIdx) {
                    st.siteKey = site.key();
                    st.slotIdx = slotIdx;
                    st.enterTick = now;
                    st.warned = true;
                    if (isLawlessSite(l, site)) {
                        Campaign.msg(p, "⚠ 目击海盗发现了你闯入私屋！立刻离开，否则对方将直接拔刀！");
                    } else {
                        Campaign.msg(p, "⚠ 屋主发现了你的行踪：此处为他人私宅，请 10 秒内离开！拒不离开将触发通缉引来卫兵围攻！");
                    }
                } else if (now - st.enterTick >= TRESPASS_GRACE_TICKS) {
                    declareCrime(l, p, site, slotIdx, "当众私闯民宅且拒不离开", false);
                    st.enterTick = now + 200;
                }
            } else {
                st.siteKey = "";
                st.slotIdx = -1;
                st.warned = false;
            }
        }
    }

    /** Spawns physically hired employee NPCs inside/at the door of player-owned shops when any player visits that port! */
    private void populateOwnedShops(ServerLevel l, WorldChart chart, Map<String, Folk> live, Set<String> active) {
        var sh = shops();
        for (String key : sh.getAllKeys()) {
            var s = sh.getCompound(key);
            if (!s.hasUUID("owner")) continue;
            String[] parts = key.split(":");
            if (parts.length < 2) continue;
            Site site = findSite(chart, parts[0]);
            if (site == null) continue;
            boolean playerNear = false;
            for (var p : l.players()) {
                if (Math.hypot(p.getX() - site.x(), p.getZ() - site.z()) < 160) { playerNear = true; break; }
            }
            if (!playerNear) continue;
            int slotIdx;
            try { slotIdx = Integer.parseInt(parts[1]); } catch (NumberFormatException ex) { continue; }
            var slots = CivicLife.buildingCatalog(site, l.getSeed());
            if (slotIdx < 0 || slotIdx >= slots.size()) continue;
            var sl = slots.get(slotIdx);
            int role = Math.clamp(s.getInt("role"), 0, SHOP_ROLES.length - 1);
            int staffCount = Math.clamp(s.contains("staff") ? s.getInt("staff") : 1, 0, MAX_SHOP_STAFF);
            for (int e = 0; e < MAX_SHOP_STAFF; e++) {
                String ek = SHOP_STAFF_PREFIX + parts[0] + ":" + slotIdx + ":" + e;
                Folk existing = live.get(ek);
                if (e >= staffCount) {
                    if (existing != null && existing.isAlive()) existing.discard();
                    continue;
                }
                if (existing != null && existing.isAlive()) {
                    active.add(ek);
                    continue;
                }
                BlockPos base = e == 0 ? CivicLife.insideSlot(l, site, sl) : CivicLife.slotEntrance(site, sl);
                if (base == null) base = CivicLife.slotEntrance(site, sl);
                BlockPos pos = Settlements.nearby(l, base.offset(e % 2 == 0 ? 0 : 1, 0, e / 2), 3);
                if (pos == null || !l.hasChunkAt(pos)) continue;
                var clerk = new Folk(Folk.TYPE.get(), l);
                clerk.site = site;
                clerk.key = ek;
                clerk.home = pos;
                clerk.customTitle = SHOP_ROLES[role] + "伙计";
                Folk.Job job = (role == 0 || role == 1) ? Folk.Job.SMITH : role == 3 ? Folk.Job.INN : Folk.Job.TRADE;
                long seed = SeaTerrain.mix(l.getSeed(), slotIdx * 31 + e * 17, site.x() ^ site.z());
                clerk.dress(job, site.style(), Folk.identity(site.style(), seed), 2, 0, seed);
                clerk.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
                if (l.addFreshEntity(clerk)) {
                    live.put(ek, clerk);
                    active.add(ek);
                }
            }
        }
    }

    private static void dismissShopStaff(ServerLevel l, String siteKey, int slotIdx) {
        String prefix = SHOP_STAFF_PREFIX + siteKey + ":" + slotIdx + ":";
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.level() == l && f.key.startsWith(prefix)) f.discard();
        }
    }

    /** Computes a single day's P&L (gross revenue, wages, material/goods cost, net profit) coupled to the numerical world. */
    record ShopDayReport(int gross, int wages, int matCost, int net, double prosperity, String condition) {}

    static ShopDayReport simulateShopDay(ServerLevel l, Site site, CompoundTag rec, long daySeed) {
        int role = Math.clamp(rec.getInt("role"), 0, SHOP_ROLES.length - 1);
        int staff = Math.clamp(rec.contains("staff") ? rec.getInt("staff") : 1, 0, MAX_SHOP_STAFF);
        int invest = Math.clamp(rec.contains("invest") ? rec.getInt("invest") : 1, 0, 2);

        double prosp = site != null ? tradeProsperity(l, site) : 1.0;
        int battle = site != null ? battleIntensity(l, site) : 0;
        int pirate = site != null ? pirateRisk(l, site) : 0;
        boolean siege = site != null && Sieges.get(l).siegeAt(site) != null;

        // Industry-specific macro coupling with wars, trade booms, piracy & site character
        double industryFactor = 1.0;
        String cond = "市况平稳";
        switch (role) {
            case 0, 1 -> { // 武器/盔甲工坊: wartime & military buildup boost demand!
                if (battle >= 20) {
                    industryFactor += Math.min(0.45, battle * 0.0065);
                    cond = "战事拉动军备热销";
                } else if (prosp >= 1.15) {
                    industryFactor += 0.12;
                    cond = "商旅护卫订单充足";
                }
            }
            case 2 -> { // 粮油杂货行: defensive staple, stable in hard times
                prosp = 0.60 + 0.40 * prosp;
                cond = battle >= 30 ? "战时刚需稳健" : "街坊日常稳定";
            }
            case 3 -> { // 海员酒馆: thrives on capital foot-traffic & trade booms, hurt by sieges
                if (site != null && site.capital()) industryFactor += 0.15;
                if (siege) { industryFactor *= 0.62; cond = "围城宵禁客流骤减"; }
                else if (prosp >= 1.15) cond = "水手云集高朋满座";
            }
            case 4 -> { // 船材帆缆行: strongly coupled to port trade volume & shipping activity
                industryFactor *= (0.70 + 0.35 * prosp);
                cond = pirate >= 35 ? "海盗阻航船单缩水" : (prosp >= 1.15 ? "航运兴旺帆缆紧俏" : "港务修船平缓");
            }
            case 5 -> { // 秘仪材料铺: high-margin luxury, shines in high-prosperity / Astral / capital hubs
                if (site != null && (site.style() == HarborStyle.ASTRAL || site.capital())) industryFactor += 0.18;
                if (pirate >= 40 || battle >= 40) { industryFactor *= 0.72; cond = "动荡导致秘材客源外流"; }
                else cond = "非凡客源高利成交";
            }
        }
        // Small deterministic daily market fluctuation (±10%)
        double noise = 0.90 + (Math.floorMod(SeaTerrain.mix(daySeed, role * 19 + staff * 7, site != null ? site.x() : 1), 21) * 0.01);
        int gross = Math.max(0, (int) Math.round(
            SHOP_BASE_INCOME[role] * STAFF_REV_MULT[staff] * INVEST_REV_MULT[invest] * prosp * industryFactor * noise));
        int wages = staff * SHOP_WAGE_PER_STAFF[role];
        // Material & goods cost scales with investment tier, staff throughput, and wartime inflation (CorpGuilds dock mult)
        double matInflation = 1.0;
        if (site != null) {
            var owner = Realms.get(l).owner(WorldChart.of(l.getSeed()), site);
            var flag = owner != null ? owner.flag() : site.style();
            matInflation = Mth.clamp(0.75 + 0.25 * CorpGuilds.get(l).priceMult(flag), 0.85, 1.35);
        }
        int matCost = (int) Math.round(
            SHOP_BASE_MAT_COST[role] * INVEST_COST_MULT[invest] * (0.45 + 0.30 * staff) * matInflation);
        int net = gross - wages - matCost;
        return new ShopDayReport(gross, wages, matCost, net, prosp, cond);
    }

    void settleDaily(ServerLevel l) {
        long today = Exchange.tradingDay(l);
        if (!root.contains("lastDay")) {
            root.putLong("lastDay", today);
            setDirty();
            return;
        }
        long diff = Math.clamp(today - root.getLong("lastDay"), 0, 14);
        if (diff <= 0) return;
        root.putLong("lastDay", today);
        // Decay recent battle heat smoothly each day
        var heat = battleHeat();
        for (String hk : new ArrayList<>(heat.getAllKeys())) {
            int next = Math.max(0, heat.getInt(hk) - (int) (diff * 12));
            if (next <= 0) heat.remove(hk);
            else heat.putInt(hk, next);
        }
        var chart = WorldChart.of(l.getSeed());
        var sh = shops();
        for (String key : sh.getAllKeys()) {
            var s = sh.getCompound(key);
            if (!s.hasUUID("owner")) continue;
            String siteKey = key.contains(":") ? key.substring(0, key.indexOf(':')) : "";
            Site site = findSite(chart, siteKey);
            ShopDayReport last = null;
            int totalNet = 0;
            int lossStreak = s.getInt("lossStreak");
            for (int d = 0; d < diff; d++) {
                last = simulateShopDay(l, site, s, today - d);
                totalNet += last.net();
                if (last.net() < 0) lossStreak++;
                else lossStreak = 0;
            }
            if (last != null) {
                s.putInt("lastGross", last.gross());
                s.putInt("lastWages", last.wages());
                s.putInt("lastMat", last.matCost());
                s.putInt("lastNet", last.net());
                s.putString("lastCond", last.condition());
                s.putInt("lossStreak", lossStreak);
            }
            s.putInt("treasury", Math.clamp(s.getInt("treasury") + totalNet, -2000, 60000));
        }
        setDirty();
    }

    int totalShopTreasury(UUID playerId) {
        int sum = 0;
        var sh = shops();
        for (String key : sh.getAllKeys()) {
            var s = sh.getCompound(key);
            if (s.hasUUID("owner") && s.getUUID("owner").equals(playerId)) sum += Math.max(0, s.getInt("treasury"));
        }
        return sum;
    }

    int totalShopDebt(UUID playerId) {
        int sum = 0;
        var sh = shops();
        for (String key : sh.getAllKeys()) {
            var s = sh.getCompound(key);
            if (s.hasUUID("owner") && s.getUUID("owner").equals(playerId) && s.getInt("treasury") < 0) {
                sum += -s.getInt("treasury");
            }
        }
        return sum;
    }

    int ownedPropertyCount(UUID playerId) {
        int n = 0;
        for (String k : houses().getAllKeys()) {
            var h = houses().getCompound(k);
            if (h.hasUUID("owner") && h.getUUID("owner").equals(playerId)) n++;
        }
        for (String k : shops().getAllKeys()) {
            var s = shops().getCompound(k);
            if (s.hasUUID("owner") && s.getUUID("owner").equals(playerId)) n++;
        }
        return n;
    }

    boolean buyHouse(ServerPlayer p, Site site, int slotIdx) {
        if (site == null || site.resource() || site.frontier()) return false;
        var l = p.serverLevel();
        if (isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法购置房产。");
            return false;
        }
        if (isWantedAt(l, p.getUUID(), site)) {
            Campaign.msg(p, "⚖ 你正被本港通缉，无法在当地购置房产！");
            return false;
        }
        var slots = CivicLife.buildingCatalog(site, l.getSeed());
        if (slotIdx < 0 || slotIdx >= slots.size() || slots.get(slotIdx).type() != BuildingType.RESIDENCE) {
            Campaign.msg(p, "该地块不是可购置的空房。");
            return false;
        }
        if (isHouseOwned(site, slotIdx)) {
            Campaign.msg(p, "该房产已有屋主。");
            return false;
        }
        int cost = housePrice(l, site);
        var camp = Campaign.get(l);
        if (!Campaign.pay(p, camp.hero(p.getUUID()), cost)) return false;
        var rec = new CompoundTag();
        rec.putUUID("owner", p.getUUID());
        rec.putString("ownerName", p.getScoreboardName());
        rec.putString("siteName", site.name());
        rec.putInt("buyPrice", cost);
        rec.putLong("buyDay", Exchange.tradingDay(l));
        houses().put(propKey(site, slotIdx), rec);
        setDirty();
        camp.setDirty();
        CivicLife.setSlotSign(l, site, slots.get(slotIdx), "🏠 玩家私宅 #" + slotIdx,
            "屋主：" + p.getScoreboardName(), "私产免驱逐", DyeColor.LIGHT_BLUE);
        Campaign.msg(p, "🏠 已在「" + site.name() + "」购置私宅（#" + slotIdx + "，花费 " + cost + " 银 · " + priceTrendLabel(l, site) + "）！现可自由进出与存放物品。");
        guideToProperty(p, site, slotIdx, false);
        return true;
    }

    boolean buyShop(ServerPlayer p, Site site, int slotIdx) {
        if (site == null || site.resource() || site.frontier()) return false;
        var l = p.serverLevel();
        if (isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法购置商铺。");
            return false;
        }
        if (isWantedAt(l, p.getUUID(), site)) {
            Campaign.msg(p, "⚖ 你正被本港通缉，无法在当地购置商铺！");
            return false;
        }
        var slots = CivicLife.buildingCatalog(site, l.getSeed());
        if (slotIdx < 0 || slotIdx >= slots.size()) return false;
        var type = slots.get(slotIdx).type();
        if (!isShopSlotType(type)) {
            Campaign.msg(p, "该建筑不是可购置的商铺。");
            return false;
        }
        if (isShopOwned(site, slotIdx)) {
            Campaign.msg(p, "该商铺已被他人购得。");
            return false;
        }
        int cost = shopPrice(l, site);
        var camp = Campaign.get(l);
        if (!Campaign.pay(p, camp.hero(p.getUUID()), cost)) return false;
        int initRole = switch (type) {
            case WEAPON_SHOP -> 0;
            case ARMOR_SHOP -> 1;
            case GROCER -> 2;
            default -> 3;
        };
        var rec = new CompoundTag();
        rec.putUUID("owner", p.getUUID());
        rec.putString("ownerName", p.getScoreboardName());
        rec.putString("siteName", site.name());
        rec.putInt("role", initRole);
        rec.putInt("staff", 1);
        rec.putInt("invest", 1);
        rec.putInt("treasury", 0);
        rec.putInt("buyPrice", cost);
        rec.putInt("lossStreak", 0);
        rec.putLong("buyDay", Exchange.tradingDay(l));
        shops().put(propKey(site, slotIdx), rec);
        setDirty();
        camp.setDirty();
        CivicLife.setSlotSign(l, site, slots.get(slotIdx), "🏪 " + SHOP_ROLES[initRole],
            "东家：" + p.getScoreboardName(), "伙计 1 人 · 营业中", DyeColor.YELLOW);
        Campaign.msg(p, "🏪 已在「" + site.name() + "」购下商铺（#" + slotIdx + " · 行业：" + SHOP_ROLES[initRole]
            + " · 花费 " + cost + " 银），已配发地产罗盘并安排 1 名伙计坐镇，可在 J 面板调配员工、物料投入与行业！");
        guideToProperty(p, site, slotIdx, true);
        return true;
    }

    boolean sellHouse(ServerPlayer p, String siteKey, int slotIdx) {
        var l = p.serverLevel();
        String key = siteKey + ":" + slotIdx;
        var h = houses().getCompound(key);
        if (!h.hasUUID("owner") || !h.getUUID("owner").equals(p.getUUID())) return false;
        Site site = findSite(WorldChart.of(l.getSeed()), siteKey);
        int market = site != null ? housePrice(l, site) : Math.max(800, h.getInt("buyPrice"));
        int payout = Math.max(250, (int) Math.round(market * 0.80));
        houses().remove(key);
        setDirty();
        var camp = Campaign.get(l);
        Campaign.inc(camp.hero(p.getUUID()), "silver", payout);
        camp.setDirty();
        if (site != null) {
            var slots = CivicLife.buildingCatalog(site, l.getSeed());
            if (slotIdx >= 0 && slotIdx < slots.size()) CivicLife.restoreDefaultSlotSign(l, site, slots.get(slotIdx));
        }
        Campaign.msg(p, "🏠 已按当前行情出售「" + h.getString("siteName") + "」私宅 #" + slotIdx + "，回收 +" + payout + " 银币！");
        return true;
    }

    boolean sellShop(ServerPlayer p, String siteKey, int slotIdx) {
        var l = p.serverLevel();
        String key = siteKey + ":" + slotIdx;
        var s = shops().getCompound(key);
        if (!s.hasUUID("owner") || !s.getUUID("owner").equals(p.getUUID())) return false;
        Site site = findSite(WorldChart.of(l.getSeed()), siteKey);
        int market = site != null ? shopPrice(l, site) : Math.max(1600, s.getInt("buyPrice"));
        int treasury = s.getInt("treasury");
        int baseSale = (int) Math.round(market * 0.80);
        int payout = Math.max((int) Math.round(market * 0.25), baseSale + treasury);
        shops().remove(key);
        setDirty();
        dismissShopStaff(l, siteKey, slotIdx);
        var camp = Campaign.get(l);
        Campaign.inc(camp.hero(p.getUUID()), "silver", payout);
        camp.setDirty();
        if (site != null) {
            var slots = CivicLife.buildingCatalog(site, l.getSeed());
            if (slotIdx >= 0 && slotIdx < slots.size()) CivicLife.restoreDefaultSlotSign(l, site, slots.get(slotIdx));
        }
        Campaign.msg(p, "🏪 已盘出「" + s.getString("siteName") + "」商铺 #" + slotIdx
            + "（按时价 80% 折现" + (treasury < 0 ? "并抵扣亏损欠账 " + (-treasury) + " 银" : treasury > 0 ? "含未领盈余 " + treasury + " 银" : "")
            + "），到账 +" + payout + " 银币！");
        return true;
    }

    boolean setShopRole(ServerPlayer p, String key, int role) {
        var s = shops().getCompound(key);
        if (!s.hasUUID("owner") || !s.getUUID("owner").equals(p.getUUID())) return false;
        int r = Math.clamp(role, 0, SHOP_ROLES.length - 1);
        s.putInt("role", r);
        setDirty();
        syncShopPhysical(p.serverLevel(), key, s);
        Campaign.msg(p, "🏪 已将商铺产业调整为「" + SHOP_ROLES[r] + "」（" + SHOP_ROLE_DESCS[r] + "）。");
        return true;
    }

    boolean setShopStaff(ServerPlayer p, String key, int delta) {
        var s = shops().getCompound(key);
        if (!s.hasUUID("owner") || !s.getUUID("owner").equals(p.getUUID())) return false;
        int cur = s.contains("staff") ? s.getInt("staff") : 1;
        int next = Math.clamp(cur + delta, 0, MAX_SHOP_STAFF);
        if (next == cur) {
            Campaign.msg(p, delta > 0 ? "雇员已达上限（" + MAX_SHOP_STAFF + " 人）。" : "当前已无在雇伙计（0 人）。");
            return false;
        }
        if (delta > 0) {
            var camp = Campaign.get(p.serverLevel());
            if (!Campaign.pay(p, camp.hero(p.getUUID()), 120)) return false;
            camp.setDirty();
        }
        s.putInt("staff", next);
        setDirty();
        syncShopPhysical(p.serverLevel(), key, s);
        int role = Math.clamp(s.getInt("role"), 0, SHOP_ROLES.length - 1);
        Campaign.msg(p, "🏪 商铺雇员调整为 " + next + "/" + MAX_SHOP_STAFF + " 人（日薪共 " + (next * SHOP_WAGE_PER_STAFF[role]) + " 银）。");
        return true;
    }

    boolean setShopInvest(ServerPlayer p, String key, int invest) {
        var s = shops().getCompound(key);
        if (!s.hasUUID("owner") || !s.getUUID("owner").equals(p.getUUID())) return false;
        int next = Math.clamp(invest, 0, 2);
        s.putInt("invest", next);
        setDirty();
        Campaign.msg(p, "📦 商铺物料与商品投入调整为【" + INVEST_LABELS[next] + "】！");
        return true;
    }

    private static void syncShopPhysical(ServerLevel l, String key, CompoundTag s) {
        String[] parts = key.split(":");
        if (parts.length < 2) return;
        Site site = findSite(WorldChart.of(l.getSeed()), parts[0]);
        if (site == null) return;
        int slotIdx = Integer.parseInt(parts[1]);
        var slots = CivicLife.buildingCatalog(site, l.getSeed());
        if (slotIdx >= 0 && slotIdx < slots.size()) {
            int role = Math.clamp(s.getInt("role"), 0, SHOP_ROLES.length - 1);
            int staff = Math.clamp(s.contains("staff") ? s.getInt("staff") : 1, 0, MAX_SHOP_STAFF);
            CivicLife.setSlotSign(l, site, slots.get(slotIdx), "🏪 " + SHOP_ROLES[role],
                "东家：" + s.getString("ownerName"), "伙计 " + staff + " 人 · 营业中", DyeColor.YELLOW);
        }
        dismissShopStaff(l, parts[0], slotIdx);
    }

    int collectAll(ServerPlayer p) {
        var l = p.serverLevel();
        int sum = 0;
        var sh = shops();
        for (String key : sh.getAllKeys()) {
            var s = sh.getCompound(key);
            if (s.hasUUID("owner") && s.getUUID("owner").equals(p.getUUID()) && s.getInt("treasury") > 0) {
                sum += s.getInt("treasury");
                s.putInt("treasury", 0);
            }
        }
        if (sum > 0) {
            var camp = Campaign.get(l);
            Campaign.inc(camp.hero(p.getUUID()), "silver", sum);
            camp.setDirty();
            setDirty();
            Campaign.msg(p, "💰 已一次性收取全部名下商铺经营净利润 +" + sum + " 银币！");
        } else {
            int debt = totalShopDebt(p.getUUID());
            Campaign.msg(p, debt > 0
                ? ("名下商铺暂无可领盈余（当前存在经营亏损欠账 " + debt + " 银，建议裁员/降投入、切换产业或及时盘出）。")
                : "名下商铺目前暂无待领取利润（每日自动按数值世界景气度结算）。");
        }
        return sum;
    }

    /** Unified top-level Real Estate, Colony & Law Hub (hotkey J / B on land). Most useful actions first! */
    static void openHub(ServerPlayer p) {
        var l = p.serverLevel();
        var data = get(l);
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(p.getBlockX(), p.getBlockZ());
        int totalProps = data.ownedPropertyCount(p.getUUID());
        int pending = data.totalShopTreasury(p.getUUID());
        int debt = data.totalShopDebt(p.getUUID());

        var v = new Bulletin(site!=null?"城镇事务 · "+site.name():"城镇事务",
            "名下地产 " + totalProps + " 处 · 待领利润 " + pending + "银" + (debt > 0 ? (" · 经营亏欠 " + debt + "银") : ""));
        Campaign.attachHub(v, p, 2);

        if (isJailed(l, p.getUUID())) {
            long rem = jailRemainingSeconds(l, p.getUUID());
            boolean bailOk = isBailAllowed(l, p.getUUID());
            v.addRow(bailOk
                    ? ("⚖ 服刑中 · 剩 " + rem + " 秒（" + JAIL_BAIL_SILVER + "银保释）")
                    : ("⚖ 杀人重罪服刑中 · 剩 " + rem + " 秒（严禁保释）"),
                "", bailOk ? "estate bail" : "", 0xffff6f6f, -1, bailOk ? "保释" : "禁保", false);
        }

        boolean port=site!=null && !site.resource() && !site.frontier();
        if(port){
            v.addRow("港口交易","买卖船载现货","mkt open spot town",0xff70e2cc,-1,"",true);
            v.addRow("本港置业",priceTrendLabel(l,site),"estate local",0xfff5ca7b,-1,"",true);
            v.addRow("联合银行","到码头或柜台办理存取款与贷款","bank open",0xffedc579,-1,"",true);
        }else{
            v.addRow("市场与电报","股票、期货和电报","mkt open auto town",0xff70e2cc,-1,"",true);
        }
        v.addRow("名下房产与商铺","管理、导航及领取收益","estate mine",0xffc69cff,-1,totalProps+"处",true);
        v.addRow("领地与无人岛","经营已占领的城池或建立据点","colony open",0xff5ce09b,-1,"",true);
        if(site!=null && site.frontier())
            v.addRow("当前荒岛 · "+site.name(),"查看据点与建设","colony view "+site.key(),0xff5ce09b,-1,"",true);
        v.addRow("港口悬赏","","contracts",0xffc69cff,-1,"",true);
        v.open(p);
    }

    static void openLocal(ServerPlayer p) {
        var l = p.serverLevel();
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(p.getBlockX(), p.getBlockZ());
        if (site == null || site.resource() || site.frontier()) {
            Campaign.msg(p, "请先进入任意城邦港口再选购当地房产与商铺。");
            openHub(p);
            return;
        }
        var data = get(l);
        var slots = CivicLife.buildingCatalog(site, l.getSeed());
        int hp = housePrice(l, site), sp = shopPrice(l, site);
        int battle = battleIntensity(l, site), pirate = pirateRisk(l, site);
        int prospPct = (int) Math.round(tradeProsperity(l, site) * 100.0);
        var v = new Bulletin("本港地产 · " + site.name(),
            "私宅 " + hp + "银 · 商铺 " + sp + "银 · " + priceTrendLabel(l, site)
                + "（战火" + battle + " / 海盗" + pirate + " / 商贸景气" + prospPct + "%）");
        Campaign.attachPage(v,p,2,"estate open");

        int hShown = 0;
        for (int i = 0; i < slots.size(); i++) {
            var sl = slots.get(i);
            if (isShopSlotType(sl.type())) {
                BlockPos wp = CivicLife.slotEntrance(site, sl);
                boolean mine = data.ownsShop(site, i, p.getUUID());
                boolean taken = data.isShopOwned(site, i);
                if (mine) {
                    var rec = data.shops().getCompound(propKey(site, i));
                    int role = Math.clamp(rec.getInt("role"), 0, SHOP_ROLES.length - 1);
                    int staff = Math.clamp(rec.contains("staff") ? rec.getInt("staff") : 1, 0, MAX_SHOP_STAFF);
                    v.addRow("★ [名下商铺 #" + i + "] " + SHOP_ROLES[role],
                        "坐标 (" + wp.getX() + "," + wp.getZ() + ") · 伙计" + staff + "人 · 账面 " + rec.getInt("treasury") + "银 · 点击管理/导航/盘出",
                        "estate manage " + site.key() + " " + i + " local", 0xff5ce09b, -1, "经营", false);
                } else if (!taken) {
                    v.addRow("🏪 购置临街商铺 #" + i + "（" + sp + "银）",
                        "世界坐标 (" + wp.getX() + "," + wp.getZ() + ") · 买下配发罗盘、挂专属招牌、可雇伙计与自选6大产业",
                        "estate buyshop " + site.key() + " " + i, 0xfff5ca7b, -1, sp + "银", false);
                }
            }
        }
        for (int i = 0; i < slots.size(); i++) {
            var sl = slots.get(i);
            if (sl.type() != BuildingType.RESIDENCE) continue;
            hShown++;
            if (hShown > 8) break;
            BlockPos wp = CivicLife.slotEntrance(site, sl);
            boolean mine = data.ownsHouse(site, i, p.getUUID());
            boolean taken = data.isHouseOwned(site, i);
            if (mine) {
                v.addRow("★ [名下私宅 #" + i + "] 坐标 (" + wp.getX() + "," + wp.getZ() + ")",
                    "个人居住与安全储物 · 点击配发罗盘导航或出售", "estate house " + site.key() + " " + i + " local", 0xff70e2cc, -1, "查看", false);
            } else if (!taken) {
                v.addRow("🏠 购置空房私宅 #" + i + "（" + hp + "银）",
                    "世界坐标 (" + wp.getX() + "," + wp.getZ() + ") · 买下后配发罗盘导航、自由出入存放物品",
                    "estate buyhouse " + site.key() + " " + i, 0xff70e2cc, -1, hp + "银", false);
            }
        }
        v.open(p);
    }

    static void openMine(ServerPlayer p) {
        var l = p.serverLevel();
        var data = get(l);
        var chart = WorldChart.of(l.getSeed());
        var v = new Bulletin("名下房产与商铺总览",
            "待领利润 " + data.totalShopTreasury(p.getUUID()) + " 银 · 点击任意商铺进入经营管理与导航");
        Campaign.attachPage(v,p,2,"estate open");
        if (data.totalShopTreasury(p.getUUID()) > 0) {
            v.add("💰 一键领取全部商铺利润（+" + data.totalShopTreasury(p.getUUID()) + "银）", "", "estate collect mine");
        }
        for (String key : data.shops().getAllKeys()) {
            var s = data.shops().getCompound(key);
            if (!s.hasUUID("owner") || !s.getUUID("owner").equals(p.getUUID())) continue;
            String[] parts = key.split(":");
            if (parts.length < 2) continue;
            int idx = Integer.parseInt(parts[1]);
            int role = Math.clamp(s.getInt("role"), 0, SHOP_ROLES.length - 1);
            int staff = Math.clamp(s.contains("staff") ? s.getInt("staff") : 1, 0, MAX_SHOP_STAFF);
            int lastNet = s.getInt("lastNet");
            int streak = s.getInt("lossStreak");
            Site site = findSite(chart, parts[0]);
            BlockPos wp = propertyWorldPos(site, l.getSeed(), idx);
            String loc = wp != null ? ("(" + wp.getX() + "," + wp.getZ() + ")") : "";
            String netStr = (lastNet >= 0 ? "+" : "") + lastNet + "银/日";
            v.addRow("🏪 " + s.getString("siteName") + " · 商铺#" + idx + " [" + SHOP_ROLES[role] + "]",
                loc + " · 伙计" + staff + "人 · 账面 " + s.getInt("treasury") + "银 · 日盈亏 " + netStr
                    + (streak >= 2 ? (" · ⚠连亏" + streak + "日") : ""),
                "estate manage " + parts[0] + " " + idx, streak >= 2 ? 0xffff6f6f : 0xff5ce09b, -1, "经营", false);
        }
        for (String key : data.houses().getAllKeys()) {
            var h = data.houses().getCompound(key);
            if (!h.hasUUID("owner") || !h.getUUID("owner").equals(p.getUUID())) continue;
            String[] parts = key.split(":");
            if (parts.length < 2) continue;
            int idx = Integer.parseInt(parts[1]);
            Site site = findSite(chart, parts[0]);
            BlockPos wp = propertyWorldPos(site, l.getSeed(), idx);
            String loc = wp != null ? ("坐标 (" + wp.getX() + "," + wp.getZ() + ")") : "";
            v.addRow("🏠 " + h.getString("siteName") + " · 私宅#" + idx,
                loc + " · 个人居住与安全储物 · 点击导航或出售",
                "estate house " + parts[0] + " " + idx, 0xff70e2cc, -1, "私宅", false);
        }
        v.open(p);
    }

    static void openShopManage(ServerPlayer p, String siteKey, int slotIdx) {
        openShopManage(p, siteKey, slotIdx, false);
    }

    private static void openShopManage(ServerPlayer p, String siteKey, int slotIdx, boolean fromLocal) {
        var l = p.serverLevel();
        var data = get(l);
        String key = siteKey + ":" + slotIdx;
        var s = data.shops().getCompound(key);
        if (!s.hasUUID("owner") || !s.getUUID("owner").equals(p.getUUID())) {
            if (fromLocal) openLocal(p); else openMine(p);
            return;
        }
        Site site = findSite(WorldChart.of(l.getSeed()), siteKey);
        int role = Math.clamp(s.getInt("role"), 0, SHOP_ROLES.length - 1);
        int staff = Math.clamp(s.contains("staff") ? s.getInt("staff") : 1, 0, MAX_SHOP_STAFF);
        int invest = Math.clamp(s.contains("invest") ? s.getInt("invest") : 1, 0, 2);
        var est = simulateShopDay(l, site, s, Exchange.tradingDay(l));
        int market = site != null ? shopPrice(l, site) : Math.max(1600, s.getInt("buyPrice"));
        int sellEst = Math.max((int) Math.round(market * 0.25), (int) Math.round(market * 0.80) + s.getInt("treasury"));
        BlockPos wp = propertyWorldPos(site, l.getSeed(), slotIdx);
        String coord = wp != null ? ("(" + wp.getX() + ", " + wp.getY() + ", " + wp.getZ() + ")") : "未知";

        var v = new Bulletin("商铺经营 · " + s.getString("siteName") + " #" + slotIdx,
            "产业：" + SHOP_ROLES[role] + " · 位置 " + coord + " · 景气度 " + Math.round(est.prosperity() * 100) + "%");
        Campaign.attachPage(v, p, 2, fromLocal ? "estate local" : "estate mine");
        String origin = fromLocal ? " local" : "";
        v.addRow("🧭 寻路导航（配发地产罗盘）", "直指商铺门口坐标 " + coord + "（门口已挂发光招牌）",
            "estate guide " + siteKey + " " + slotIdx + " 1", 0xff70e2cc, -1, "导航", true);
        v.addRow("💰 账面结余：" + s.getInt("treasury") + " 银",
            "预估日营业额 " + est.gross() + " - 工资 " + est.wages() + " - 物料进货 " + est.matCost()
                + " = " + (est.net() >= 0 ? "+" : "") + est.net() + "银/日（" + est.condition() + "）",
            s.getInt("treasury") > 0 ? "estate collect " + siteKey + " " + slotIdx + origin : "",
            est.net() >= 0 ? 0xff5ce09b : 0xffff6f6f, -1, est.net() >= 0 ? "盈利" : "亏损", false);
        v.addRow("👥 雇佣伙计（当前 " + staff + "/" + MAX_SHOP_STAFF + " 人 · 日薪 " + est.wages() + "银）",
            "点击增雇 1 名伙计（安家费 120 银，增派实体伙计并大幅提升日营业额）",
            staff < MAX_SHOP_STAFF ? ("estate staff " + siteKey + " " + slotIdx + " 1" + origin) : "",
            0xfff5ca7b, staff * 25, staff < MAX_SHOP_STAFF ? "+1人" : "满编", true);
        v.addRow("➖ 辞退伙计（降低固定工资）",
            "市况低迷或战火频发时及时裁员可止损",
            staff > 0 ? ("estate staff " + siteKey + " " + slotIdx + " -1" + origin) : "",
            0xffc69cff, -1, staff > 0 ? "-1人" : "0人", true);
        int nextInv = (invest + 1) % 3;
        v.addRow("📦 物料与进货投入：" + INVEST_LABELS[invest] + "（日耗 " + est.matCost() + "银）",
            "点击切换为【" + INVEST_LABELS[nextInv] + "】· 高投入旺市暴利，淡市易亏",
            "estate invest " + siteKey + " " + slotIdx + " " + nextInv + origin, 0xffedc579, (invest + 1) * 33, "切换", false);
        for (int r = 0; r < SHOP_ROLES.length; r++) {
            boolean cur = r == role;
            v.addRow((cur ? "✦ 当前产业 · " : "切换产业 · ") + SHOP_ROLES[r],
                SHOP_ROLE_DESCS[r] + " · 日薪 " + SHOP_WAGE_PER_STAFF[r] + "/人",
                cur ? "" : ("estate role " + siteKey + " " + slotIdx + " " + r + origin),
                cur ? 0xff5ce09b : 0xff70e2cc, -1, cur ? "营业中" : "转行", false);
        }
        v.addRow("🏷 盘出并出售商铺（回收约 " + sellEst + " 银）",
            "当前市场估价 " + market + "银（" + (site != null ? priceTrendLabel(l, site) : "平稳")
                + "）· 长期亏损可随时止损卖出",
            "estate sellshop " + siteKey + " " + slotIdx + origin, 0xffff6f6f, -1, "出售", false);
        v.open(p);
    }

    static void openHouseManage(ServerPlayer p, String siteKey, int slotIdx) {
        openHouseManage(p, siteKey, slotIdx, false);
    }

    private static void openHouseManage(ServerPlayer p, String siteKey, int slotIdx, boolean fromLocal) {
        var l = p.serverLevel();
        var data = get(l);
        String key = siteKey + ":" + slotIdx;
        var h = data.houses().getCompound(key);
        if (!h.hasUUID("owner") || !h.getUUID("owner").equals(p.getUUID())) {
            if (fromLocal) openLocal(p); else openMine(p);
            return;
        }
        Site site = findSite(WorldChart.of(l.getSeed()), siteKey);
        BlockPos wp = propertyWorldPos(site, l.getSeed(), slotIdx);
        String coord = wp != null ? ("(" + wp.getX() + ", " + wp.getY() + ", " + wp.getZ() + ")") : "未知";
        int market = site != null ? housePrice(l, site) : Math.max(800, h.getInt("buyPrice"));
        int sellEst = Math.max(250, (int) Math.round(market * 0.80));
        var v = new Bulletin("私宅管理 · " + h.getString("siteName") + " #" + slotIdx,
            "坐标 " + coord + " · 个人居住与安全储物（免驱逐与通缉）");
        Campaign.attachPage(v, p, 2, fromLocal ? "estate local" : "estate mine");
        String origin = fromLocal ? " local" : "";
        v.addRow("🧭 寻路导航（配发地产罗盘）", "直指私宅门口坐标 " + coord + "（门口已挂私宅铭牌）",
            "estate guide " + siteKey + " " + slotIdx + " 0", 0xff70e2cc, -1, "导航", false);
        v.addRow("🏷 出售私宅（回收 " + sellEst + " 银）",
            "当前本港私宅市价 " + market + "银（" + (site != null ? priceTrendLabel(l, site) : "平稳") + "）",
            "estate sellhouse " + siteKey + " " + slotIdx + origin, 0xffff6f6f, -1, "出售", false);
        v.open(p);
    }

    static int route(ServerPlayer p, String[] a) {
        var l = p.serverLevel();
        var data = get(l);
        var chart = WorldChart.of(l.getSeed());
        String verb = a.length > 1 ? a[1] : "open";
        boolean local = a.length > 4 && a[a.length - 1].equals("local");
        try {
        switch (verb) {
            case "open" -> { openHub(p); return 1; }
            case "local" -> { openLocal(p); return 1; }
            case "mine" -> { openMine(p); return 1; }
            case "collect" -> {
                data.collectAll(p);
                if(a.length>=4)openShopManage(p,a[2],Integer.parseInt(a[3]),local);
                else if(a.length>=3 && a[2].equals("mine"))openMine(p);
                else openHub(p);
                return 1;
            }
            case "bail" -> {
                if (!payBail(p)) return 0;
                openHub(p);
                return 1;
            }
            case "buyhouse", "buyshop" -> {
                if (a.length < 4) return 0;
                Site site = findSite(chart, a[2]);
                int idx = Integer.parseInt(a[3]);
                boolean ok = verb.equals("buyhouse") ? data.buyHouse(p, site, idx) : data.buyShop(p, site, idx);
                openLocal(p);
                return ok ? 1 : 0;
            }
            case "manage" -> {
                if (a.length < 4) return 0;
                openShopManage(p, a[2], Integer.parseInt(a[3]), local);
                return 1;
            }
            case "house" -> {
                if (a.length < 4) return 0;
                openHouseManage(p, a[2], Integer.parseInt(a[3]), local);
                return 1;
            }
            case "guide" -> {
                if (a.length < 5) return 0;
                Site site = findSite(chart, a[2]);
                guideToProperty(p, site, Integer.parseInt(a[3]), Integer.parseInt(a[4]) == 1);
                return 1;
            }
            case "role" -> {
                if (a.length < 5) return 0;
                boolean ok = data.setShopRole(p, a[2] + ":" + a[3], Integer.parseInt(a[4]));
                openShopManage(p, a[2], Integer.parseInt(a[3]), local);
                return ok ? 1 : 0;
            }
            case "staff" -> {
                if (a.length < 5) return 0;
                boolean ok = data.setShopStaff(p, a[2] + ":" + a[3], Integer.parseInt(a[4]));
                openShopManage(p, a[2], Integer.parseInt(a[3]), local);
                return ok ? 1 : 0;
            }
            case "invest" -> {
                if (a.length < 5) return 0;
                boolean ok = data.setShopInvest(p, a[2] + ":" + a[3], Integer.parseInt(a[4]));
                openShopManage(p, a[2], Integer.parseInt(a[3]), local);
                return ok ? 1 : 0;
            }
            case "sellshop" -> {
                if (a.length < 4) return 0;
                boolean ok = data.sellShop(p, a[2], Integer.parseInt(a[3]));
                if (local) openLocal(p); else openMine(p);
                return ok ? 1 : 0;
            }
            case "sellhouse" -> {
                if (a.length < 4) return 0;
                boolean ok = data.sellHouse(p, a[2], Integer.parseInt(a[3]));
                if (local) openLocal(p); else openMine(p);
                return ok ? 1 : 0;
            }
            default -> { return 0; }
        }
        } catch (NumberFormatException ex) { return 0; }
    }
}
