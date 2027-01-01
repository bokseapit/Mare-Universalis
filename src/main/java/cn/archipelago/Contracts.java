package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;

/**
 * Dynamic Port Commissions & Bounty Board:
 * Contract kinds 0–3 retain their original meanings. Sweeps use 4 and 5; Astral study uses 6.
 * 2.4.0: Global MAX_ACTIVE = 1 across all quest boards; strict city precondition filtering;
 * automatic Lodestone-Tracker Quest Guidance Compass for location-specific quests; jail fails active quests.
 */
final class Contracts {
    static final int MAX_ACTIVE = 1;
    static final String COMPASS_TAG = "archipelagoQuestCompass";
    static final int SELF_SWEEP = 4, OFFICIAL_SWEEP = 5, ASTRAL_STUDY = 6;
    static final int MYSTIC_BOUNTY = 7;
    static final long OFFICIAL_SWEEP_COOLDOWN_TICKS = 48_000L; // 2.13.0: 2 Minecraft days cooldown to prevent farming official guard sweeps
    static final String SWEEP_OWNER = "sweepOwner", SWEEP_UNTIL = "sweepUntil";
    private static final String SWEEP_PREFIX = "sweep:";
    private static final int SQUAD_SIZE = 5, SQUAD_DURATION = 9600, COOP_RANGE = 42;
    private static final String SQUAD_RETURN = "官方清剿队完成任务，整队返回城防营";

    static long officialSweepCooldownRemaining(ServerLevel l, UUID playerId) {
        if (l == null || playerId == null) return 0L;
        long until = Campaign.get(l).hero(playerId).getLong("officialSweepCooldownUntil");
        return Math.max(0L, until - WorldTime.now(l));
    }

    private static void markOfficialSweepCooldown(ServerLevel l, CompoundTag hero) {
        if (l == null || hero == null) return;
        hero.putLong("officialSweepCooldownUntil", WorldTime.now(l) + OFFICIAL_SWEEP_COOLDOWN_TICKS);
    }

    private static boolean isStudy(CompoundTag contract) {
        // Pre-0.9.0 saves used kind 4 for study and always stored this reward.
        return contract.contains("arcanaReward", Tag.TAG_INT);
    }

    private static boolean isSweep(CompoundTag contract) {
        int kind = contract.getInt("kind");
        return !isStudy(contract) && (kind == SELF_SWEEP || kind == OFFICIAL_SWEEP);
    }

    static ListTag active(CompoundTag h) {
        if (!h.contains("contracts", 9)) h.put("contracts", new ListTag());
        return h.getList("contracts", 10);
    }

    /** 2.4.0 Total active non-main-story quests across Port Contracts, Astral Order & Civic Daily Errands (global max = 1). */
    static int totalActiveQuests(ServerLevel l, ServerPlayer p) {
        var h = Campaign.get(l).hero(p.getUUID());
        return active(h).size() + AstralOrder.activeQuestCount(h) + CivicLife.activeErrandCount(l, p);
    }

    /** 2.4.0 / 2.15.31 Grants a Lodestone-Tracked Quest Guidance Compass pointing straight to (tx, ty, tz) without requiring a physical lodestone! */
    static void giveQuestCompass(ServerLevel l, ServerPlayer p, long questId, String label, int tx, int ty, int tz) {
        giveQuestCompass(l, p, questId, label, tx, ty, tz, false);
    }

    static void giveQuestCompass(ServerLevel l, ServerPlayer p, long questId, String label, int tx, int ty, int tz, boolean assassination) {
        clearQuestCompasses(p);
        var stack = new ItemStack(Items.COMPASS);
        String prefix = assassination ? "🧭 暗杀罗盘 · " : "🧭 任务罗盘 · ";
        ChatFormatting color = assassination ? ChatFormatting.DARK_RED : ChatFormatting.GOLD;
        updateCompassStack(l, stack, questId, prefix, label, color, tx, ty, tz);
        if (!p.getInventory().add(stack)) p.drop(stack, false);
        p.inventoryMenu.sendAllDataToRemote();
        Campaign.msg(p, (assassination ? "🧭 已配发「暗杀罗盘」" : "🧭 已配发「任务罗盘」")
            + "，指针直指目标方位 (" + tx + ", " + tz + ")！任务达成后将自动收回。");
    }

    private static void updateCompassStack(ServerLevel l, ItemStack stack, long questId, String prefix, String label,
                                           ChatFormatting color, int tx, int ty, int tz) {
        stack.set(DataComponents.LODESTONE_TRACKER,
            new LodestoneTracker(Optional.of(GlobalPos.of(l.dimension(), new BlockPos(tx, ty, tz))), false));
        stack.set(DataComponents.CUSTOM_NAME,
            Component.literal(prefix + label + " (" + tx + ", " + tz + ")").withStyle(color));
        var tag = new CompoundTag();
        tag.putBoolean(COMPASS_TAG, true);
        tag.putLong("questId", questId);
        tag.putInt("tx", tx);
        tag.putInt("ty", ty);
        tag.putInt("tz", tz);
        tag.putString("label", label);
        tag.putString("prefix", prefix);
        tag.putBoolean("assassination", color == ChatFormatting.DARK_RED);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
    }

    /** 2.4.0 / 2.15.31 Removes any existing Quest Guidance Compasses from the player's inventory, offhand & cursor. */
    static void clearQuestCompasses(ServerPlayer p) {
        if (p == null) return;
        boolean removed = false;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var st = inv.getItem(i);
            if (isQuestCompass(st)) {
                inv.setItem(i, ItemStack.EMPTY);
                removed = true;
            }
        }
        if (p.containerMenu != null && isQuestCompass(p.containerMenu.getCarried())) {
            p.containerMenu.setCarried(ItemStack.EMPTY);
            removed = true;
        }
        if (removed) p.inventoryMenu.sendAllDataToRemote();
    }

    /** 2.15.31 Dynamically snaps active assassination / mystic-bounty compasses to live loaded targets or migrated ports! */
    static void tickTrackingCompasses(ServerLevel l, ServerPlayer p) {
        if (p == null || !p.isAlive() || p.isSpectator()) return;
        var list = active(Campaign.get(l).hero(p.getUUID()));
        if (list.isEmpty()) return;
        CompoundTag bounty = null;
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            if (c.getInt("kind") == MYSTIC_BOUNTY && c.getInt("prog") < c.getInt("need")) {
                bounty = c;
                break;
            }
        }
        if (bounty == null) return;
        ItemStack compass = ItemStack.EMPTY;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var st = inv.getItem(i);
            if (isQuestCompass(st)) { compass = st; break; }
        }
        if (compass.isEmpty()) return;

        String targetId = bounty.getString("targetMysticId");
        String targetName = bounty.getString("targetMysticName");
        if (targetId.isEmpty()) return;

        int nx = bounty.getInt("targetX"), ny = bounty.getInt("targetY"), nz = bounty.getInt("targetZ");
        boolean foundLive = false;
        String wantWandererKey = targetId.startsWith("w:") ? WanderingMystics.KEY_PREFIX + targetId.substring(2) : "";
        for (var f : Folk.ALL_LIVE) {
            if (f == null || f.level() != l || !f.isAlive() || f.isRemoved()) continue;
            boolean match = (!wantWandererKey.isEmpty() && wantWandererKey.equals(f.key))
                || targetId.equals(f.officerId)
                || targetId.equals(f.polityMysticId)
                || targetId.equals(f.key);
            if (match) {
                nx = f.getBlockX();
                ny = f.getBlockY();
                nz = f.getBlockZ();
                foundLive = true;
                break;
            }
        }
        if (!foundLive && targetId.startsWith("w:")) {
            var chart = WorldChart.of(l.getSeed());
            String wid = targetId.substring(2);
            var wList = WanderingMystics.get(l).roster();
            for (int i = 0; i < wList.size(); i++) {
                var wm = wList.getCompound(i);
                if (wid.equals(wm.getString("id"))) {
                    var loc = Sieges.siteByKey(chart, wm.getString("site"));
                    if (loc != null) {
                        nx = loc.dockX();
                        ny = IslandLayout.PLAZA_Y + 1;
                        nz = loc.landing();
                    }
                    break;
                }
            }
        } else if (!foundLive && !targetId.startsWith("c:")) {
            var chart = WorldChart.of(l.getSeed());
            var o = Polity.get(l).officer(targetId);
            if (o != null && !o.locationSite.isEmpty()) {
                var loc = Sieges.siteByKey(chart, o.locationSite);
                if (loc != null) {
                    var hall = officerHallPos(loc, o.office == Polity.Office.RULER);
                    nx = hall.getX(); ny = hall.getY(); nz = hall.getZ();
                }
            }
        }

        var cd = compass.get(DataComponents.CUSTOM_DATA);
        var ctag = cd != null ? cd.copyTag() : new CompoundTag();
        int ox = ctag.getInt("tx"), oz = ctag.getInt("tz");
        if (Math.abs(nx - ox) + Math.abs(nz - oz) >= 6) {
            boolean assass = bounty.getBoolean("corsairAssassination");
            bounty.putInt("targetX", nx);
            bounty.putInt("targetY", ny);
            bounty.putInt("targetZ", nz);
            updateCompassStack(l, compass, bounty.getLong("id"),
                assass ? "🧭 暗杀罗盘 · " : "🧭 任务罗盘 · ",
                bounty.getString("targetLabel").isEmpty() ? targetName : bounty.getString("targetLabel"),
                assass ? ChatFormatting.DARK_RED : ChatFormatting.GOLD, nx, ny, nz);
            Campaign.get(l).setDirty();
            p.inventoryMenu.sendAllDataToRemote();
        }
    }

    static boolean isQuestCompass(ItemStack st) {
        if (st == null || st.isEmpty() || !st.is(Items.COMPASS)) return false;
        var cd = st.get(DataComponents.CUSTOM_DATA);
        return cd != null && cd.copyTag().getBoolean(COMPASS_TAG);
    }

    /** 2.4.0 Entering jail immediately fails ALL active accepted quests (Port Contracts, Astral Order & Civic Errands)! */
    static int failAllOnJail(ServerLevel l, ServerPlayer p) {
        if (p == null) return 0;
        var d = Campaign.get(l);
        var h = d.hero(p.getUUID());
        var list = active(h);
        int failed = list.size();
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            if (c.getInt("kind") == OFFICIAL_SWEEP) {
                markOfficialSweepCooldown(l, h);
                dismissSquad(p, c);
            }
        }
        if (failed > 0) {
            list.clear();
            d.setDirty();
        }
        failed += AstralOrder.failActiveOnJail(l, p);
        failed += CivicLife.failActiveOnJail(l, p);
        clearQuestCompasses(p);
        if (failed > 0) {
            Campaign.msg(p, "📜 因被押入大牢服刑，你已领取的 " + failed + " 项委托任务全部判定失败，任务罗盘已收回！");
        }
        return failed;
    }

    static boolean isCorsairBoard(ServerLevel l, Site site) {
        if (site == null) return false;
        if (site.style() == HarborStyle.CORSAIR) return true;
        var owner = Realms.get(l).owner(WorldChart.of(l.getSeed()), site);
        return owner != null && owner.flag() == HarborStyle.CORSAIR;
    }

    private static BlockPos officerHallPos(Site loc, boolean ruler) {
        if (loc.resource()) {
            return new BlockPos(loc.x() + loc.rotateX(0, 78), IslandLayout.PLAZA_Y + 1, loc.z() + loc.rotateZ(0, 78));
        }
        if (loc.capital()) {
            int palaceX = CapitalMap.of(loc.style()).palaceX;
            int z = ruler ? -4 : -1;
            return new BlockPos(loc.x() + loc.rotateX(palaceX, z), IslandLayout.PLAZA_Y + 4, loc.z() + loc.rotateZ(palaceX, z));
        }
        int lx = -(loc.style() == HarborStyle.NORTHERN ? 22 : 21);
        return new BlockPos(loc.x() + loc.rotateX(lx, 5), IslandLayout.PLAZA_Y + 1, loc.z() + loc.rotateZ(lx, 5));
    }

    /** Generates deterministic daily port commissions for a given site, strictly filtering out invalid/nonexistent local targets! */
    static List<CompoundTag> board(ServerLevel l, Site site) {
        var out = new ArrayList<CompoundTag>();
        if (site == null) return out;
        if (isCorsairBoard(l, site)) return buildCorsairAssassinationBoard(l, site);
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        long day = Campaign.day(l);
        long seed = SeaTerrain.mix(l.getSeed() ^ 0x6c8e9cf570932bd5L, site.x() + (int) day * 31, site.z());
        var rng = new Random(seed);
        var siteOwner = realms.owner(chart, site);
        var localFlag = siteOwner != null ? siteOwner.flag() : site.style();

        // Pick another valid non-hostile capital as delivery destination (never hidden Astral Sanctum or enemy Corsair port!)
        var dests = new ArrayList<Site>();
        for (var c : chart.capitals) {
            if (c.key().equals(site.key()) || Arcana.isSanctum(c)) continue;
            var sovereign=realms.owner(chart,c);
            if(sovereign!=null && (localFlag!=HarborStyle.CORSAIR && sovereign.flag()==HarborStyle.CORSAIR
                || realms.hostileAtSea(localFlag,sovereign.flag())))continue;
            dests.add(c);
        }
        if (!dests.isEmpty()) {
            Site dest = dests.get(rng.nextInt(dests.size()));
            // 0: Cargo Delivery (with target compass!)
            int good0 = rng.nextInt(MarketMath.GOODS.length);
            int qty0 = 6 + rng.nextInt(5);
            var c0 = make(0, day * 100 + 1, site, dest, good0, qty0, 210 + qty0 * 14, 3, 4,
                "货运委托：运送 " + qty0 + " 箱" + MarketMath.GOODS[good0].name + "至 " + dest.name());
            setTargetPos(c0, dest.dockX(), IslandLayout.PLAZA_Y + 1, dest.landing(), dest.name());
            out.add(c0);

            // 1: Wartime Supply Run — ONLY display when an actual non-hostile capital is at war!
            Site warDest = null;
            for (var c : dests) {
                var sovereign=realms.owner(chart,c);
                if (sovereign!=null && realms.warCount(sovereign.flag()) > 0) { warDest = c; break; }
            }
            if (warDest != null) {
                int[] mil = {1, 5, 7};
                int good1 = mil[rng.nextInt(mil.length)];
                int qty1 = 8 + rng.nextInt(5);
                var c1 = make(1, day * 100 + 2, site, warDest, good1, qty1, 280 + qty1 * 16, 4, 5,
                    "军需急运：补给 " + qty1 + " 箱" + MarketMath.GOODS[good1].name + "至 " + warDest.name());
                setTargetPos(c1, warDest.dockX(), IslandLayout.PLAZA_Y + 1, warDest.landing(), warDest.name());
                out.add(c1);
            }
        }

        // 2: Hunt Bandits / Sea & Land Monsters
        int need2 = 2 + rng.nextInt(2);
        out.add(make(2, day * 100 + 3, site, site, -1, need2, 240 + need2 * 45, 4, 8,
            "清剿悬赏：讨伐 " + need2 + " 名海盗匪徒或群岛妖怪"));

        // 3: Sink Pirate / Hostile Warship
        out.add(make(3, day * 100 + 4, site, site, -1, 1, 380, 5, 8,
            "海战悬赏：击沉 1 艘海盗或敌对势力舰船"));

        // 7: Targeted Mystic Bounty (with target compass to Mystic's current port!)
        var mysticBounty = generateMysticBounty(l, site, day, rng);
        if (mysticBounty != null) out.add(mysticBounty);

        if (Arcana.isSanctum(site)) {
            for (int path = Arcana.STAR_DIVINATION; path < Arcana.PATHS.length; path++) {
                int offset = path - Arcana.STAR_DIVINATION;
                var study = make(ASTRAL_STUDY, day * 100 + 5 + offset, site, site, -1, 3, 0, 2, 2,
                    "天驱授业 · " + Arcana.PATHS[path].name() + " · 讨伐 3 名群岛妖怪");
                study.putInt("arcanaReward", path);
                out.add(study);
            }
        }
        // 2.4.0 STRICT city precondition check: ONLY show Dungeon/Mine/Ruin sweep quests if THIS city actually has a dungeon!
        if (!site.resource()) {
            var underground = Underground.kindOf(site);
            if (underground != Underground.Kind.NONE) {
                var entry = Underground.entrance(site);
                String target = (underground == Underground.Kind.MINE ? "清剿本地地下矿洞" : "清剿本地古代遗迹")
                    + "（入口 " + entry.getX() + ", " + entry.getZ() + "）";
                var sSelf = sweep(SELF_SWEEP, day * 100 + 40, site, underground, target);
                setTargetPos(sSelf, entry.getX(), entry.getY(), entry.getZ(), underground == Underground.Kind.MINE ? "地下矿洞入口" : "古代遗迹入口");
                var sOff = sweep(OFFICIAL_SWEEP, day * 100 + 41, site, underground, target);
                setTargetPos(sOff, entry.getX(), entry.getY(), entry.getZ(), underground == Underground.Kind.MINE ? "地下矿洞入口" : "古代遗迹入口");
                out.add(sSelf);
                out.add(sOff);
            } else {
                // No local dungeon -> ONLY show Ocean Trial sea-monster sweep if an actual Ocean Trial Realm exists within 1500 blocks!
                var oceanTrial = Reefs.nearest(l.getSeed(), chart, site.x(), site.z(), 1500, Reefs.KIND_OCEAN_TRIAL);
                if (oceanTrial != null) {
                    String target = "清剿近海试炼秘境巨怪（" + oceanTrial.x() + ", " + oceanTrial.z() + "）";
                    var sSea = sweep(SELF_SWEEP, day * 100 + 42, site, Underground.Kind.NONE, target);
                    setTargetPos(sSea, oceanTrial.x(), IslandLayout.SEA_LEVEL + 1, oceanTrial.z(), "海洋试炼秘境");
                    out.add(sSea);
                }
            }
        }
        return out;
    }

    private static void setTargetPos(CompoundTag c, int x, int y, int z, String label) {
        c.putBoolean("hasTarget", true);
        c.putInt("targetX", x);
        c.putInt("targetY", y);
        c.putInt("targetZ", z);
        c.putString("targetLabel", label);
    }

    private static CompoundTag sweep(int kind, long id, Site site, Underground.Kind underground, String target) {
        boolean official = kind == OFFICIAL_SWEEP;
        var contract = make(kind, id, site, site, -1, 4, official ? 210 : 420,
            official ? 3 : 6, official ? 6 : 8, (official ? "加入官方清剿队" : "自行率队清剿") + " · " + target);
        contract.putString("sweepTarget", underground.name());
        return contract;
    }

    /** 2.15.31 Dedicated Pirate Bay Assassination Board: replaces ordinary commissions with high-payout headhunts on Rulers, Cabinet Officers, Town-Lord Mystics & Wandering Mystics! */
    private static List<CompoundTag> buildCorsairAssassinationBoard(ServerLevel l, Site site) {
        var out = new ArrayList<CompoundTag>();
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var polity = Polity.get(l);
        var camp = Campaign.get(l);
        long day = Campaign.day(l);
        long nowWorld = WorldTime.now(l);
        long seed = SeaTerrain.mix(l.getSeed() ^ 0x51C0A5A551L, site.x() + (int) day * 41, site.z());
        var rng = new Random(seed);

        record Target(String id, String name, String roleLabel, String nationName, int path, int stage,
                      String locName, int tx, int ty, int tz) {}

        var rulerPool = new ArrayList<Target>();
        var officerPool = new ArrayList<Target>();
        for (var n : Polity.NATIONS) {
            if (n == HarborStyle.CORSAIR || n == HarborStyle.ASTRAL || Commonwealth.extinct(l, n)) continue;
            var nat = chart.nations.get(n);
            String natName = nat != null ? nat.name() : n.name();
            for (var o : polity.officersOf(n)) {
                if (o.injuredUntil > 0L || o.status == Polity.OfficerStatus.AT_SEA || o.locationSite.isEmpty()) continue;
                if (o.office == Polity.Office.RULER && polity.isLeaderless(n, nowWorld)) continue;
                var locSite = Sieges.siteByKey(chart, o.locationSite);
                if (locSite == null) continue;
                int p = Arcana.isOrthodox(o.mysticPath) ? o.mysticPath : Arcana.orthodoxPathFor(n, o.id.hashCode());
                int st = Math.clamp(o.mysticTier, o.office == Polity.Office.RULER ? 3 : 2, 3);
                var hall = officerHallPos(locSite, o.office == Polity.Office.RULER);
                var t = new Target(o.id, o.name, o.title, natName, p, st, locSite.name(), hall.getX(), hall.getY(), hall.getZ());
                if (o.office == Polity.Office.RULER) rulerPool.add(t);
                else officerPool.add(t);
            }
        }

        var townLordPool = new ArrayList<Target>();
        for (var town : chart.towns) {
            if (town.style() == HarborStyle.CORSAIR || town.style() == HarborStyle.ASTRAL) continue;
            var owner = realms.owner(chart, town);
            if (owner == null || owner.flag() == HarborStyle.CORSAIR || owner.flag() == HarborStyle.ASTRAL) continue;
            String key = "c:" + town.key() + ":15";
            if (camp.cooling(key, l.getGameTime())) continue;
            var tData = camp.town(town, l);
            int gen = tData.getInt("localMysticSuccessor_15");
            long idSeed = SeaTerrain.mix(l.getSeed() + 15 + 65537L * gen, town.x(), town.z());
            HarborStyle stFlag = owner.flag();
            String lordName = Folk.identity(stFlag, idSeed);
            int path = Arcana.orthodoxPathFor(stFlag, idSeed);
            var hall = officerHallPos(town, false);
            townLordPool.add(new Target(key, lordName, "属港城主非凡者", owner.name(), path, 2,
                town.name(), hall.getX(), hall.getY(), hall.getZ()));
        }

        var localWanderers = new ArrayList<Target>();
        var highWanderers = new ArrayList<Target>();
        var allWanderers = new ArrayList<Target>();
        var wList = WanderingMystics.get(l).roster();
        for (int i = 0; i < wList.size(); i++) {
            var wm = wList.getCompound(i);
            if (nowWorld < wm.getLong("injuredUntil") || wm.hasUUID("escortOwner")) continue;
            var locSite = Sieges.siteByKey(chart, wm.getString("site"));
            if (locSite == null || Arcana.isSanctum(locSite)) continue;
            int p = Math.clamp(wm.getInt("path"), 0, Arcana.PATHS.length - 1);
            int st = Math.clamp(wm.getInt("mysticTier"), 1, 3);
            String wid = "w:" + wm.getString("id");
            String wName = wm.getString("name");
            String role = (st >= 3 ? "三阶" : st == 2 ? "二阶" : "一阶") + "游历非凡者";
            var t = new Target(wid, wName, role, "", p, st, locSite.name(), locSite.dockX(), IslandLayout.PLAZA_Y + 1, locSite.landing());
            allWanderers.add(t);
            if (locSite.key().equals(site.key()) || locSite.style() == HarborStyle.CORSAIR) localWanderers.add(t);
            else if (st >= 2) highWanderers.add(t);
        }

        var usedIds = new HashSet<String>();
        // 1. Faction Ruler Assassination (Ultra-high payout!)
        if (!rulerPool.isEmpty()) {
            var pick = rulerPool.get(rng.nextInt(rulerPool.size()));
            usedIds.add(pick.id);
            int silver = 2600 + pick.stage * 450;
            String title = "☠ 绝密刺杀：" + pick.nationName + pick.roleLabel + "「" + pick.name + "」（"
                + Arcana.PATHS[pick.path].name() + " · 驻地：" + pick.locName + "）";
            out.add(makeAssassination(day * 100 + 81, site, pick.id, pick.name, pick.path, pick.stage,
                pick.locName, pick.tx, pick.ty, pick.tz, silver, 18, -6, title));
        }
        // 2. Faction Cabinet Mystic Assassination (High payout!)
        if (!officerPool.isEmpty()) {
            var pick = officerPool.get(rng.nextInt(officerPool.size()));
            usedIds.add(pick.id);
            int silver = 1750 + pick.stage * 350;
            String title = "🗡 重臣暗杀：" + pick.nationName + pick.roleLabel + "「" + pick.name + "」（"
                + Arcana.PATHS[pick.path].name() + " · 驻地：" + pick.locName + "）";
            out.add(makeAssassination(day * 100 + 82, site, pick.id, pick.name, pick.path, pick.stage,
                pick.locName, pick.tx, pick.ty, pick.tz, silver, 14, -4, title));
        }
        // 3. Faction Town-Lord Mystic Assassination
        if (!townLordPool.isEmpty()) {
            var pick = townLordPool.get(rng.nextInt(townLordPool.size()));
            usedIds.add(pick.id);
            int silver = 1450 + pick.stage * 300;
            String title = "🎯 势力非凡刺杀：" + pick.nationName + pick.roleLabel + "「" + pick.name + "」（"
                + Arcana.PATHS[pick.path].name() + " · 驻地：" + pick.locName + "）";
            out.add(makeAssassination(day * 100 + 83, site, pick.id, pick.name, pick.path, pick.stage,
                pick.locName, pick.tx, pick.ty, pick.tz, silver, 11, -2, title));
        }
        // 4. High-tier Cross-Sea Wandering Mystic Assassination
        var highCandidates = highWanderers.isEmpty() ? allWanderers : highWanderers;
        Target highPick = null;
        for (int tries = 0; tries < 8 && !highCandidates.isEmpty(); tries++) {
            var cand = highCandidates.get(rng.nextInt(highCandidates.size()));
            if (usedIds.add(cand.id)) { highPick = cand; break; }
        }
        if (highPick != null) {
            int silver = 1400 + highPick.stage * 380;
            String title = "⚔ 血金追杀：" + highPick.roleLabel + "「" + highPick.name + "」（"
                + Arcana.PATHS[highPick.path].name() + " · 出没：" + highPick.locName + "）";
            out.add(makeAssassination(day * 100 + 84, site, highPick.id, highPick.name, highPick.path, highPick.stage,
                highPick.locName, highPick.tx, highPick.ty, highPick.tz, silver, 10, 0, title));
        }
        // 5. Local / Pirate Bay Wandering Mystic Assassination
        var localCandidates = localWanderers.isEmpty() ? allWanderers : localWanderers;
        Target localPick = null;
        for (int tries = 0; tries < 10 && !localCandidates.isEmpty(); tries++) {
            var cand = localCandidates.get(rng.nextInt(localCandidates.size()));
            if (usedIds.add(cand.id)) { localPick = cand; break; }
        }
        if (localPick != null) {
            int silver = 980 + localPick.stage * 320;
            String title = "⚔ 黑湾血单：" + localPick.roleLabel + "「" + localPick.name + "」（"
                + Arcana.PATHS[localPick.path].name() + " · 出没：" + localPick.locName + "）";
            out.add(makeAssassination(day * 100 + 85, site, localPick.id, localPick.name, localPick.path, localPick.stage,
                localPick.locName, localPick.tx, localPick.ty, localPick.tz, silver, 8, 0, title));
        }
        return out;
    }

    private static CompoundTag makeAssassination(long id, Site origin, String targetId, String targetName, int path,
                                                 int stage, String hint, int tx, int ty, int tz,
                                                 int silver, int rep, int honor, String title) {
        var c = make(MYSTIC_BOUNTY, id, origin, origin, -1, 1, silver, rep, honor, title);
        c.putBoolean("corsairAssassination", true);
        c.putString("targetMysticId", targetId);
        c.putString("targetMysticName", targetName);
        c.putInt("targetPath", path);
        c.putInt("targetStage", stage);
        c.putString("targetHint", hint);
        setTargetPos(c, tx, ty, tz, "暗杀目标 · " + targetName);
        return c;
    }

    /** 2.1.0 Generates a bounty contract specifically targeting a living hostile named Mystic! */
    private static CompoundTag generateMysticBounty(ServerLevel l, Site site, long day, Random rng) {
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var polity = Polity.get(l);
        var owner = realms.owner(chart, site);
        var localFlag = owner != null ? owner.flag() : site.style();

        // Collect living hostile named Mystics (Corsair Warlords, hostile nation Officers, or rogue Wandering Mystics)
        record Candidate(String id, String name, String title, int path, int stage, String hint, int tx, int tz) {}
        var pool = new ArrayList<Candidate>();
        for (var n : Polity.NATIONS) {
            if (n == localFlag || Commonwealth.extinct(l,n)) continue;
            if (!realms.hostileAtSea(localFlag, n) && n != HarborStyle.CORSAIR) continue;
            Site nationCap = chart.capitals.stream().filter(cap -> cap.style() == n).findFirst().orElse(site);
            for (var o : polity.officersOf(n)) {
                if (o.injuredUntil > 0L || o.office==Polity.Office.RULER && polity.isLeaderless(n,WorldTime.now(l))
                    || o.status!=Polity.OfficerStatus.AT_SEA && o.locationSite.isEmpty())continue;
                int p = Arcana.isOrthodox(o.mysticPath) ? o.mysticPath : Arcana.orthodoxPathFor(n, o.id.hashCode());
                int st = Math.clamp(o.mysticTier, 1, 3);
                var locSite = Sieges.siteByKey(chart, o.locationSite);
                String hint = locSite != null ? locSite.name() : chart.nations.get(n).name() + "海域";
                int tx = locSite != null ? locSite.dockX() : nationCap.dockX();
                int tz = locSite != null ? locSite.landing() : nationCap.landing();
                pool.add(new Candidate(o.id, o.name, o.title, p, st, hint, tx, tz));
            }
        }
        var wList = WanderingMystics.get(l).roster();
        for (int i = 0; i < wList.size(); i++) {
            var wm = wList.getCompound(i);
            if (WorldTime.now(l) < wm.getLong("injuredUntil")) continue;
            String alleg = wm.getString("allegiance");
            int pers = wm.getInt("personality");
            if (alleg.equals("corsair") || (localFlag != HarborStyle.CORSAIR && pers == WanderingMystics.PERS_BELLIGERENT)) {
                int p = Math.clamp(wm.getInt("path"), 0, Arcana.PATHS.length - 1);
                int st = Math.clamp(wm.getInt("mysticTier"), 1, 2);
                var locSite = Sieges.siteByKey(chart, wm.getString("site"));
                int tx = locSite != null ? locSite.dockX() : site.dockX();
                int tz = locSite != null ? locSite.landing() : site.landing();
                pool.add(new Candidate("w:" + wm.getString("id"), wm.getString("name"),
                    alleg.equals("corsair") ? "海盗非凡者" : "悍勇游历者", p, st, wm.getString("siteName"), tx, tz));
            }
        }
        if (pool.isEmpty()) return null;
        var pick = pool.get(rng.nextInt(pool.size()));
        int silver = 520 + pick.stage * 180;
        String title = "🎯 非凡者通缉：" + pick.title + "「" + pick.name + "」（" + Arcana.PATHS[pick.path].name()
            + " · 出没：" + pick.hint + "）";
        var c = make(MYSTIC_BOUNTY, day * 100 + 70, site, site, -1, 1, silver, 8 + pick.stage * 2, 10, title);
        c.putString("targetMysticId", pick.id);
        c.putString("targetMysticName", pick.name);
        c.putInt("targetPath", pick.path);
        c.putInt("targetStage", pick.stage);
        c.putString("targetHint", pick.hint);
        setTargetPos(c, pick.tx, IslandLayout.PLAZA_Y + 1, pick.tz, "通缉目标 · " + pick.name);
        return c;
    }

    /** 2.1.0 Settles matching active Mystic Bounties when a named Mystic is defeated (killed or forced into severe-injury escape). */
    static boolean onMysticDefeated(ServerLevel l, String mysticId, String mysticName, boolean killed, Entity cause) {
        UUID killerId = cause instanceof ServerPlayer sp ? sp.getUUID()
            : cause instanceof Folk kf && kf.captain != null ? kf.captain : null;
        if (killerId == null) return false;
        var d = Campaign.get(l);
        var list = active(d.hero(killerId));
        boolean matched = false;
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            if (c.getInt("kind") != MYSTIC_BOUNTY || c.getInt("prog") >= c.getInt("need")) continue;
            String wantId = c.getString("targetMysticId");
            String wantName = c.getString("targetMysticName");
            boolean idHit = !wantId.isEmpty() && wantId.equals(mysticId);
            boolean nameHit = !wantName.isEmpty() && wantName.equals(mysticName);
            if (idHit || nameHit) {
                c.putInt("prog", c.getInt("need"));
                c.putBoolean("bountyKilled", killed);
                if (!killed) {
                    // Severe-injury escape pays 75% bounty silver; confirmed kill pays full 100% + bonus formula scroll!
                    c.putInt("silver", (int) Math.round(c.getInt("silver") * 0.75));
                }
                matched = true;
                var p = l.getServer().getPlayerList().getPlayer(killerId);
                if (p != null) {
                    clearQuestCompasses(p);
                    boolean assass = c.getBoolean("corsairAssassination");
                    Campaign.msg(p, (assass ? "☠ 黑湾刺杀悬赏达成！" : "🎯 非凡者通缉悬赏达成！")
                        + "「" + c.getString("title") + "」（"
                        + (killed ? "目标已当场伏诛 · 全额赏银+额外秘方" : "目标重伤遁逃 · 折算 75% 赏银")
                        + "）追踪罗盘已自动收回，可随时领赏！");
                }
            }
        }
        if (matched) d.setDirty();
        return matched;
    }

    private static CompoundTag make(int kind, long id, Site origin, Site dest, int good, int need,
                                    int silver, int rep, int honor, String title) {
        var c = new CompoundTag();
        c.putLong("id", id);
        c.putInt("kind", kind);
        c.putString("origin", origin.key());
        c.putString("originName", origin.name());
        c.putString("dest", dest.key());
        c.putString("destName", dest.name());
        c.putInt("good", good);
        c.putInt("need", need);
        c.putInt("prog", 0);
        c.putInt("silver", silver);
        c.putInt("rep", rep);
        c.putInt("honor", honor);
        c.putString("title", title);
        return c;
    }

    static boolean accept(ServerLevel l, ServerPlayer p, Site site, int slot) {
        var d = Campaign.get(l);
        var h = d.hero(p.getUUID());
        var list = active(h);
        if (totalActiveQuests(l, p) >= MAX_ACTIVE) {
            Campaign.msg(p, "📜 每次最多只能同时领取 " + MAX_ACTIVE + " 项委托任务！请先完成或放弃当前任务后再接取新任务。");
            return false;
        }
        var b = board(l, site);
        if (slot < 0 || slot >= b.size()) return false;
        var offer = b.get(slot);
        boolean study = isStudy(offer);
        boolean official = offer.getInt("kind") == OFFICIAL_SWEEP;
        if (study && Arcana.unlocked(l, p.getUUID(), offer.getInt("arcanaReward"))) {
            Campaign.msg(p, "你已启灵此密派。");
            return false;
        }
        if (official && !p.isCreative()) {
            long rem = officialSweepCooldownRemaining(l, p.getUUID());
            if (rem > 0L) {
                long mins = (rem + 1199L) / 1200L;
                Campaign.msg(p, "⏳ 近期已协助守军执行过清剿行动，城防营整备休整中（冷却剩余约 " + mins
                    + " 分钟，约 " + String.format(java.util.Locale.ROOT, "%.1f", rem / 24000.0)
                    + " 游戏日）。请稍后再领，或改选「自行率队清剿」。");
                return false;
            }
        }
        var contract = offer.copy();
        list.add(contract);
        if (official) {
            contract.putLong(SWEEP_UNTIL, l.getGameTime() + SQUAD_DURATION);
            if (!spawnOfficialSquad(l, p, site, isDungeonSweep(contract))) {
                list.remove(list.size() - 1);
                Campaign.msg(p, "清剿队需要五处安全站位，请到港内开阔陆地或地下城入口再承接。");
                return false;
            }
            markOfficialSweepCooldown(l, h);
        }
        d.setDirty();
        Campaign.msg(p, "已承接委托：" + offer.getString("title") + "（赏银 " + offer.getInt("silver") + "）。");
        if (contract.getBoolean("hasTarget")) {
            giveQuestCompass(l, p, contract.getLong("id"), contract.getString("targetLabel"),
                contract.getInt("targetX"), contract.getInt("targetY"), contract.getInt("targetZ"),
                contract.getBoolean("corsairAssassination"));
        }
        return true;
    }

    static boolean abandon(ServerLevel l, ServerPlayer p, long id) {
        var d = Campaign.get(l);
        var list = active(d.hero(p.getUUID()));
        for (int i = 0; i < list.size(); i++) {
            var contract = list.getCompound(i);
            if (contract.getLong("id") == id) {
                list.remove(i);
                if (contract.getInt("kind") == OFFICIAL_SWEEP) {
                    markOfficialSweepCooldown(l, d.hero(p.getUUID()));
                    dismissSquad(p, contract);
                }
                d.setDirty();
                clearQuestCompasses(p);
                Campaign.msg(p, "已放弃该项委托。");
                return true;
            }
        }
        return false;
    }

    /** Progress delivery commissions when player sells goods at a matching destination port. */
    static void onSpotSold(ServerLevel l, ServerPlayer p, Site port, int goodId, int qty) {
        if (p == null || port == null || qty <= 0) return;
        var d = Campaign.get(l);
        var list = active(d.hero(p.getUUID()));
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            int kind = c.getInt("kind");
            if ((kind == 0 || kind == 1) && c.getInt("good") == goodId && port.key().equals(c.getString("dest"))) {
                int next = Math.min(c.getInt("need"), c.getInt("prog") + qty);
                if (next != c.getInt("prog")) {
                    c.putInt("prog", next);
                    changed = true;
                    if (next >= c.getInt("need")) {
                        Campaign.msg(p, "委托达成！「" + c.getString("title") + "」已完成，可在港口或委托面板一键领赏！");
                    }
                }
            }
        }
        if (changed) d.setDirty();
    }

    /** Progress hunting commissions when player/troops slay bandits or archipelago monsters. */
    static void onHuntKill(ServerLevel l, UUID playerId) {
        onHuntKill(l, playerId, false);
    }

    static void onHuntKill(ServerLevel l, UUID playerId, boolean occultMonster) {
        onHuntKill(l, playerId, occultMonster, null, -1, false);
    }

    static void onHuntKill(ServerLevel l, UUID playerId, Entity slain, int monsterKind) {
        onHuntKill(l, playerId, true, slain, monsterKind, false);
    }

    private static void onHuntKill(ServerLevel l, UUID playerId, boolean occultMonster, Entity slain,
                                   int monsterKind, boolean officialKill) {
        if (playerId == null) return;
        if (occultMonster && !officialKill) AstralOrder.recordHunt(l, playerId);
        var d = Campaign.get(l);
        var list = active(d.hero(playerId));
        var player = l.getPlayerByUUID(playerId);
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            int kind = c.getInt("kind");
            if (c.getInt("prog") >= c.getInt("need")) continue;
            boolean hunt = !officialKill && (kind == 2 || occultMonster && isStudy(c));
            boolean sweep = isSweep(c) && matchesSweep(c, slain, monsterKind)
                && (kind == OFFICIAL_SWEEP
                    ? officialKill || player instanceof ServerPlayer p && squadParticipating(l, p, c, slain)
                    : !officialKill);
            if (hunt || sweep) {
                c.putInt("prog", c.getInt("prog") + 1);
                changed = true;
                if (c.getInt("prog") >= c.getInt("need")) {
                    var online = l.getServer().getPlayerList().getPlayer(playerId);
                    if (online != null) {
                        Campaign.msg(online, "悬赏达成！「" + c.getString("title") + "」可随时领赏！");
                        if (kind == OFFICIAL_SWEEP) dismissSquad(online, c);
                    }
                }
            }
        }
        if (changed) d.setDirty();
    }

    private static boolean isDungeonSweep(CompoundTag c) {
        return !Underground.Kind.NONE.name().equals(c.getString("sweepTarget"));
    }

    private static boolean matchesSweep(CompoundTag c, Entity slain, int monsterKind) {
        // Any Archipelago monster can substitute for the local dungeon roster.
        return slain != null && (isDungeonSweep(c)
            ? c.getString("origin").equals(slain.getPersistentData().getString(Underground.SITE_TAG)) || monsterKind >= 0
            : Monsters.isSeaMonster(monsterKind));
    }

    static boolean onOfficialKill(ServerLevel l, Folk soldier, Entity slain, int monsterKind) {
        var tag = soldier.getPersistentData();
        if (!(l.getPlayerByUUID(tag.getUUID(SWEEP_OWNER)) instanceof ServerPlayer p)
            || !p.isAlive() || p.isSpectator() || p.distanceToSqr(slain) > COOP_RANGE * COOP_RANGE) return false;
        var contract = officialContract(Campaign.get(l).hero(p.getUUID()));
        if (contract == null || !onDuty(l, soldier, contract) || !matchesSweep(contract, slain, monsterKind)) return false;
        onHuntKill(l, p.getUUID(), true, slain, monsterKind, true);
        return true;
    }

    private static boolean squadParticipating(ServerLevel l, ServerPlayer p, CompoundTag contract, Entity slain) {
        if (!p.isAlive() || p.isSpectator() || l.getGameTime() >= contract.getLong(SWEEP_UNTIL)) return false;
        return !l.getEntitiesOfClass(Folk.class, slain.getBoundingBox().inflate(COOP_RANGE), soldier ->
            soldier.isAlive() && p.getUUID().equals(sweepOwner(soldier)) && onDuty(l, soldier, contract)
            && soldier.distanceToSqr(slain) <= COOP_RANGE * COOP_RANGE).isEmpty();
    }

    static UUID sweepOwner(Folk soldier) {
        var tag = soldier.getPersistentData();
        return tag.hasUUID(SWEEP_OWNER) ? tag.getUUID(SWEEP_OWNER) : null;
    }

    private static CompoundTag officialContract(CompoundTag hero) {
        var list = active(hero);
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            if (c.getInt("kind") == OFFICIAL_SWEEP && c.getInt("prog") < c.getInt("need")) return c;
        }
        return null;
    }

    private static boolean onDuty(ServerLevel l, Folk soldier, CompoundTag contract) {
        long until = contract.getLong(SWEEP_UNTIL);
        return l.getGameTime() < until && soldier.getPersistentData().getLong(SWEEP_UNTIL) == until;
    }

    private static String squadKey(UUID owner, int index) {
        return SWEEP_PREFIX + owner + ":" + index;
    }

    static boolean spawnOfficialSquad(ServerLevel l, ServerPlayer p, Site site, boolean dungeon) {
        var c = officialContract(Campaign.get(l).hero(p.getUUID()));
        if (c == null || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return false;
        var entry = dungeon ? Underground.entrance(site) : null;
        BlockPos center = p.blockPosition();
        if (entry != null && entry.distSqr(center) <= COOP_RANGE * COOP_RANGE && Settlements.safe(l, entry))
            center = entry;
        var placed = new ArrayList<Folk>(SQUAD_SIZE);
        var reserved = new HashSet<BlockPos>();
        reserved.add(p.blockPosition());
        for (int index = 0; index < SQUAD_SIZE; index++) {
            var soldier = spawnSquadMember(l, p, site, c, index, center, reserved);
            if (soldier == null) {
                placed.forEach(Folk::discard);
                return false;
            }
            placed.add(soldier);
        }
        return true;
    }

    private static Folk spawnSquadMember(ServerLevel l, ServerPlayer p, Site site, CompoundTag c,
                                         int index, BlockPos center, Set<BlockPos> reserved) {
        String title = switch (index) {
            case 0 -> "官方清剿队长";
            case 1, 2 -> "官方清剿火枪手";
            case 3 -> "官方清剿突击卫兵";
            default -> "天驱协战非凡者";
        };
        var realm = Realms.get(l).owner(WorldChart.of(l.getSeed()), site);
        HarborStyle style = index == 4 ? HarborStyle.ASTRAL : realm == null ? site.style() : realm.flag();
        var soldier = new Folk(Folk.TYPE.get(), l);
        soldier.key = squadKey(p.getUUID(), index);
        soldier.index = index;
        soldier.customTitle = title;
        var tag = soldier.getPersistentData();
        tag.putUUID(SWEEP_OWNER, p.getUUID());
        tag.putLong(SWEEP_UNTIL, c.getLong(SWEEP_UNTIL));
        long identity = SeaTerrain.mix(l.getSeed() + index, site.x(), site.z());
        if (index == 4) identity += 1 - Math.floorMod(identity, 3);
        int line = switch (index) { case 1, 2 -> 2; case 3 -> 1; default -> 0; };
        soldier.dress(Folk.Job.GUARD, style, Folk.identity(style, identity), index == 0 ? 4 : 3, line, identity);
        if (line == 2) soldier.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Firearms.MUSKET.get()));
        soldier.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE).setBaseValue(48);
        float hp = c.getFloat("sweepHealth" + index);
        if (hp > 0) soldier.setHealth(hp);

        // Try locally first (including safe dungeon floors), then nearby surface land.
        for (int distance = 0; distance <= 8; distance++) {
            for (int dx = -distance; dx <= distance; dx++) for (int dz = -distance; dz <= distance; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != distance) continue;
                BlockPos column = center.offset(dx, 0, dz);
                if (!l.hasChunkAt(column)) continue;
                int surface = l.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column.getX(), column.getZ());
                if (Math.abs(surface - center.getY()) > 5) surface = center.getY();
                for (int y : new int[]{center.getY(), center.getY() + 1, center.getY() - 1, surface}) {
                    BlockPos pos = column.atY(y);
                    if (reserved.contains(pos) || !Settlements.safe(l, pos)) continue;
                    soldier.moveTo(pos.getX() + .5, y, pos.getZ() + .5, p.getYRot(), 0);
                    if (!l.noCollision(soldier, soldier.getBoundingBox()) || !l.isUnobstructed(soldier)) continue;
                    soldier.home = pos;
                    soldier.order = p.blockPosition();
                    if (!l.addFreshEntity(soldier)) return null;
                    reserved.add(pos);
                    return soldier;
                }
            }
        }
        return null;
    }

    static void maintainSquad(ServerLevel l, ServerPlayer p, Map<String, Folk> live,
                              Set<String> activeKeys, Campaign data, WorldChart chart) {
        var c = officialContract(data.hero(p.getUUID()));
        if (c == null) return;
        if (l.getGameTime() >= c.getLong(SWEEP_UNTIL)) {
            if (!c.getBoolean("sweepReturned")) {
                c.putBoolean("sweepReturned", true);
                data.setDirty();
                Campaign.msg(p, "官方清剿队协战时间已结束，队伍已返回城防营。");
            }
            return;
        }
        Site site = null;
        var reserved = new HashSet<BlockPos>();
        reserved.add(p.blockPosition());
        for (int i = 0; i < SQUAD_SIZE; i++) {
            if ((c.getInt("sweepCasualties") & (1 << i)) != 0) continue;
            String key = squadKey(p.getUUID(), i);
            Folk soldier = live.get(key);
            if ((soldier == null || soldier.isRemoved()) && l.getGameTime() % 40 == 0) {
                if (site == null) site = originSite(chart, c.getString("origin"));
                if (site != null) soldier = spawnSquadMember(l, p, site, c, i, p.blockPosition(), reserved);
            }
            if (soldier == null || soldier.isRemoved() || !p.getUUID().equals(sweepOwner(soldier))
                || !onDuty(l, soldier, c)) continue;
            activeKeys.add(key);
            soldier.order = p.blockPosition();
            BlockPos rally = Settlements.nearby(l, soldier.order, 3, reserved);
            if (rally != null) {
                reserved.add(rally);
                soldier.order = rally;
                soldier.catchUpTo(p,rally,32);
            }
            if (c.getFloat("sweepHealth" + i) != soldier.getHealth()) {
                c.putFloat("sweepHealth" + i, soldier.getHealth());
                data.setDirty();
            }
        }
    }

    static void squadCasualty(ServerLevel l, Folk soldier, UUID owner) {
        var data = Campaign.get(l);
        var c = officialContract(data.hero(owner));
        if (c != null && onDuty(l, soldier, c)) {
            c.putInt("sweepCasualties", c.getInt("sweepCasualties") | (1 << soldier.index));
            data.setDirty();
        }
    }

    private static void dismissSquad(ServerPlayer p, CompoundTag c) {
        for (var level : p.serverLevel().getServer().getAllLevels()) {
            for (var soldier : Folk.ALL_LIVE) {
                if (soldier.level()==level && soldier.isAddedToLevel() && !soldier.isRemoved() && p.getUUID().equals(sweepOwner(soldier))) soldier.discard();
            }
        }
        if (!c.getBoolean("sweepReturnAnnounced")) {
            c.putBoolean("sweepReturnAnnounced", true);
            Campaign.msg(p, SQUAD_RETURN);
        }
    }

    /** Progress naval bounty when player sinks a pirate or hostile warship. */
    static void onShipSunk(ServerLevel l, UUID attackerId, boolean hostile) {
        if (attackerId == null || !hostile) return;
        var d = Campaign.get(l);
        var list = active(d.hero(attackerId));
        boolean changed = false;
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            if (c.getInt("kind") == 3 && c.getInt("prog") < c.getInt("need")) {
                c.putInt("prog", c.getInt("prog") + 1);
                changed = true;
                var p = l.getServer().getPlayerList().getPlayer(attackerId);
                if (p != null) Campaign.msg(p, "海战悬赏达成！「" + c.getString("title") + "」可随时领赏！");
            }
        }
        if (changed) d.setDirty();
    }

    static boolean claim(ServerLevel l, ServerPlayer p, long id) {
        var d = Campaign.get(l);
        var h = d.hero(p.getUUID());
        var list = active(h);
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            if (c.getLong("id") != id) continue;
            if (c.getInt("prog") < c.getInt("need")) {
                Campaign.msg(p, "该委托尚未完成（当前 " + c.getInt("prog") + "/" + c.getInt("need") + "）。");
                return false;
            }
            double bonus = 1.0 + Arcana.stat(h, "commerce") * 0.015 + Arcana.commerceBonus(l, p.getUUID());
            boolean sweep = isSweep(c);
            boolean official = c.getInt("kind") == OFFICIAL_SWEEP;
            int pay = sweep ? c.getInt("silver") : (int) Math.round(c.getInt("silver") * bonus);
            int rep = c.getInt("rep");
            int hon = c.getInt("honor");
            Campaign.inc(h, "silver", pay);
            Campaign.inc(h, "rep", rep);
            Campaign.addHonor(l, p.getUUID(), hon);
            var chart = WorldChart.of(l.getSeed());
            var origin = originSite(chart, c.getString("origin"));
            if (origin != null) {
                var realms = Realms.get(l);
                var owner = realms.owner(chart, origin);
                if (owner != null) realms.adjustPlayerStanding(l, p.getUUID(), owner.flag(), sweep ? (official ? 10 : 12) : 6);
                if (isStudy(c) && Arcana.isSanctum(origin)) {
                    Arcana.learnFromAstralContract(l, p, c.getInt("arcanaReward"));
                }
            }
            if (sweep) {
                var materials = new ItemStack(OccultItems.ESSENCE_SHARD.get(), official ? 1 : 2);
                if (!p.getInventory().add(materials)) p.drop(materials, false);
            }
            if (c.getInt("kind") == MYSTIC_BOUNTY) {
                int tPath = Math.clamp(c.getInt("targetPath"), 0, Arcana.PATHS.length - 1);
                int tStage = Math.clamp(c.getInt("targetStage"), 1, 3);
                var mat = new ItemStack(Arcana.PATHS[tPath].material().get(), 2);
                if (!p.getInventory().add(mat)) p.drop(mat, false);
                if (c.getBoolean("bountyKilled")) {
                    var scroll = OccultItems.formulaStack(tPath, tStage);
                    if (!p.getInventory().add(scroll)) p.drop(scroll, false);
                }
            }
            list.remove(i);
            if (official) {
                markOfficialSweepCooldown(l, h);
                dismissSquad(p, c);
            }
            d.setDirty();
            clearQuestCompasses(p);
            String honText = hon > 0 ? ("、道德 +" + hon) : (hon < 0 ? ("、道德 " + hon) : "");
            Campaign.msg(p, (c.getBoolean("corsairAssassination") ? "☠ 黑湾暗杀赏金结算！获得 " : "委托结算！获得 ")
                + pay + " 银币、名望 +" + rep + honText + "！");
            return true;
        }
        return false;
    }

    private static Site originSite(WorldChart chart, String key) {
        int separator = key.indexOf('_');
        if (separator < 0) return null;
        try {
            int x = Integer.parseInt(key.substring(0, separator));
            int z = Integer.parseInt(key.substring(separator + 1));
            return chart.tile(x >> 7, z >> 7).stream().filter(site -> site.x() == x && site.z() == z)
                .findFirst().orElse(null);
        } catch (NumberFormatException invalidKey) {
            return null;
        }
    }

    static void open(ServerPlayer p, Site site) {
        var l = p.serverLevel();
        var h = Campaign.get(l).hero(p.getUUID());
        var list = active(h);
        boolean corsair = isCorsairBoard(l, site);
        var view = new Bulletin((corsair ? "☠ 黑湾暗杀悬赏榜（" : "📜 港口委托与海事悬赏（") + list.size() + "/" + MAX_ACTIVE + "）",
            site != null ? ("当前港：" + site.name() + " · " + Campaign.finances(h)) : Campaign.finances(h));
        Campaign.attachHub(view, p, 4);
        view.addRow("📖 返回全部任务总览", "主线剧情 · 港口委托 · 天驱密令 · 市民跑腿", "quest open", 0xffedc579, -1, "总览", true);
        view.addRow("🗺 打开战略海图 · G", "查看目标港口方位与航线", "chart", 0xff70e2cc, -1, "海图", true);
        if (list.isEmpty()) {
            view.addRow(corsair ? "当前暂无已接黑湾暗杀单" : "当前暂无已接港口委托",
                corsair ? "海盗湾仅发布非凡者与势力重臣刺杀暗单，接单配发实时追踪罗盘，完结自动收回"
                    : "靠泊任意港口或在下表直接点击即可接取货运、军需或清剿悬赏",
                "", 0xff5a7a85, -1, "0/" + MAX_ACTIVE, false);
        }
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            int prog = c.getInt("prog"), need = Math.max(1, c.getInt("need"));
            boolean done = prog >= need;
            int pct = Math.clamp(prog * 100 / need, 0, 100);
            String status = done ? "★ 已达成 · 点击结算领赏" : ("进度 " + prog + "/" + need + " · 点击可放弃委托");
            view.addRow(c.getString("title"),
                status + " · 赏银 " + c.getInt("silver") + " · 名望 +" + c.getInt("rep"),
                done ? ("contracts claim " + c.getLong("id")) : ("contracts drop " + c.getLong("id")),
                done ? 0xff5ce09b : 0xfff5ca7b, pct, done ? "可领赏" : (prog + "/" + need), false);
        }
        if (site != null) {
            var offers = board(l, site);
            long sweepCd = p.isCreative() ? 0L : officialSweepCooldownRemaining(l, p.getUUID());
            for (int i = 0; i < offers.size(); i++) {
                var o = offers.get(i);
                boolean isOffSweep = o.getInt("kind") == OFFICIAL_SWEEP;
                boolean cdBlocked = isOffSweep && sweepCd > 0L;
                boolean isAssass = o.getBoolean("corsairAssassination");
                String detail = isAssass
                    ? "🧭 配发暗杀追踪罗盘（达成自动收回）"
                    : isSweep(o)
                        ? (isOffSweep
                            ? (cdBlocked
                                ? "⏳ 整备冷却中（剩余约 " + ((sweepCd + 1199L) / 1200L) + " 分钟）· 短期内不可重复领取"
                                : "NPC 助战 · 部分报酬 · 协战 8 分钟 · 领后冷却 2 日")
                            : "全额赏金 · 玩家及麾下部队")
                            + " · 讨伐 4 只"
                        : "";
                int honVal = o.getInt("honor");
                String honStr = honVal > 0 ? (" · 道德 +" + honVal) : (honVal < 0 ? (" · 道德 " + honVal) : "");
                view.addRow((cdBlocked ? "⏳ 冷却中 · " : isAssass ? "☠ 暗杀单 · " : "➕ 可接委托 · ") + o.getString("title"),
                    (detail.isEmpty() ? "" : detail + " · ") + "赏银 " + o.getInt("silver")
                        + " · 名望 +" + o.getInt("rep") + honStr,
                    "contracts accept " + i, cdBlocked ? 0xff7c8b96 : isAssass ? 0xffe86b6b : 0xff70e2cc, -1,
                    cdBlocked ? "冷却中" : ("+" + o.getInt("silver") + "银"), false);
            }
        } else {
            view.addRow("靠泊任意港口可接取新委托", "已接委托随时可在本「任务」标签页查看进度与领赏", "", 0xff5a7a85, -1, "公海", false);
        }
        view.open(p);
    }

    static int route(ServerPlayer p, String[] a) {
        var l = p.serverLevel();
        var site = WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ());
        if (a.length >= 3) {
            switch (a[1]) {
                case "accept" -> accept(l, p, site, Integer.parseInt(a[2]));
                case "claim" -> claim(l, p, Long.parseLong(a[2]));
                case "drop" -> abandon(l, p, Long.parseLong(a[2]));
            }
        }
        open(p, site);
        return 1;
    }
}
