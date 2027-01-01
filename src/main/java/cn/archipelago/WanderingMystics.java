package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.saveddata.SavedData;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;

/**
 * Persistent roster of 48 roaming Mystic NPCs with unified 4-core attributes (Command/Seamanship/Martial/Commerce)
 * and per-player personal affection (-100..+100). They migrate between capitals, towns, and resource islands,
 * serve as ship captains/officers once recruited, and can permanently die if executed as prisoners.
 */
final class WanderingMystics extends SavedData {
    private static final String SAVE_NAME = "archipelago_wanderers";
    private static final Factory<WanderingMystics> FACTORY = new Factory<>(WanderingMystics::new, (t, r) -> new WanderingMystics(t));
    static final String KEY_PREFIX = "wanderer:";
    private static final int ESCORT_MINUTES = 8;
    private static final long ESCORT_TICKS = ESCORT_MINUTES * 60L * 20;
    static final int POOL_SIZE = 120;
    private static final int PLAYER_RANGE = 112;
    static final int PERS_CHIVALROUS = 0; // 侠义热肠：主动协防港口、保护平民
    static final int PERS_BELLIGERENT = 1; // 嗜战好斗：热衷参战、迎击强敌
    static final int PERS_ALOOF = 2;      // 独善其身：不问凡俗战火，仅自卫反击
    static final int PERS_CAUTIOUS = 3;   // 明哲保身：遇战避入内城，绝不轻涉险地
    static final int PERS_LOYALIST = 4;   // 忠于雇主：仅效力所属势力或深交玩家
    static final int PERS_SINISTER = 5;   // 阴险贪婪：嗜利冷血，荒岛/遗迹偶遇落单弱旅会主动伏击劫杀
    static final int PERS_ASCETIC = 6;    // 孤傲求道：敬重强者与高声望，潜心遗迹观星悟道
    static final String[] PERSONALITY_NAMES = {
        "侠义热肠", "嗜战好斗", "独善其身", "明哲保身", "忠于雇主", "阴险贪婪", "孤傲求道"
    };
    static final String[] ACTIVITY_NAMES = {
        "酒馆饮酒听风", "码头观潮悟道", "市集倒卖秘材", "城郊巡猎魔物",
        "探勘古迹秘境", "荒岛闭关修行", "暗中窥伺商旅", "访友切磋论道"
    };

    static String personalityName(int p) {
        return PERSONALITY_NAMES[Math.clamp(p, 0, PERSONALITY_NAMES.length - 1)];
    }

    static String activityName(int act) {
        return ACTIVITY_NAMES[Math.clamp(act, 0, ACTIVITY_NAMES.length - 1)];
    }

    /** Maps a Wanderer's personality onto Folk's 5 tactical combat styles. */
    static int combatStyleForPersonality(int pers) {
        return switch (pers) {
            case PERS_CHIVALROUS -> 0; // 稳健守阵
            case PERS_BELLIGERENT -> 1; // 狂猛突进
            case PERS_SINISTER -> 4;   // 诡谲伏击
            case PERS_ASCETIC -> 3;    // 冷静战术
            case PERS_CAUTIOUS -> 2;   // 游击拉扯
            default -> 3;
        };
    }

    /** 2.13.0 Dynamic reputation & honor impression modifier (-30..+30) layered on top of personal affection. */
    static int reputationAffectionMod(ServerLevel l, ServerPlayer p, CompoundTag m) {
        if (l == null || p == null || m == null) return 0;
        var h = Campaign.get(l).hero(p.getUUID());
        int rep = h.getInt("rep");
        int honor = h.getInt("honor");
        int pers = Math.clamp(m.getInt("personality"), 0, PERSONALITY_NAMES.length - 1);
        int mod = 0;
        switch (pers) {
            case PERS_CHIVALROUS -> {
                mod += Math.clamp(honor / 3, -28, 22);
                mod += Math.clamp(rep / 12, 0, 10);
                if (CorsairWay.isPirate(h) && CorsairWay.bounty(h) >= 400) mod -= 14;
            }
            case PERS_SINISTER -> {
                mod += Math.clamp(-honor / 4, -18, 18);
                if (CorsairWay.isPirate(h)) mod += 10;
            }
            case PERS_BELLIGERENT, PERS_ASCETIC -> {
                mod += Math.clamp(rep / 5, 0, 22);
                if (Arcana.highestRank(h) >= 2) mod += 8;
            }
            case PERS_LOYALIST -> {
                String allegStr = m.getString("allegiance");
                if (!allegStr.isEmpty() && !allegStr.equals("free")) {
                    var alleg = HarborStyle.CODEC.byName(allegStr);
                    if (alleg != null) mod += Math.clamp(Realms.get(l).standing(p.getUUID(), alleg) / 4, -20, 20);
                } else {
                    mod += Math.clamp(rep / 10, 0, 12);
                }
            }
            case PERS_CAUTIOUS -> {
                mod += Math.clamp(honor / 6, -10, 10);
                if (CorsairWay.isBlackFlagRaised(l, p.getUUID())) mod -= 12;
            }
            default -> mod += Math.clamp(rep / 15, 0, 8);
        }
        return Math.clamp(mod, -30, 30);
    }

    static int effectiveAffection(ServerLevel l, ServerPlayer p, CompoundTag m) {
        if (l == null || p == null || m == null) return 0;
        return Math.clamp(affection(l, p.getUUID(), m.getString("id")) + reputationAffectionMod(l, p, m), -100, 100);
    }

    /** 2.13.0 Evaluates whether a sinister wanderer considers player p isolated/weak enough to ambush in the wild! */
    static boolean shouldAmbushPlayer(ServerLevel l, Folk f, CompoundTag m, Site site, ServerPlayer p) {
        if (l == null || f == null || m == null || p == null || !p.isAlive() || p.isCreative() || p.isSpectator()) return false;
        if (Sparring.busy(p) || Sparring.busy(f) || RealEstate.isJailed(l, p.getUUID())) return false;
        if (f.escortOwner() != null) return false;
        int pers = Math.clamp(m.getInt("personality"), 0, PERSONALITY_NAMES.length - 1);
        boolean predatory = pers == PERS_SINISTER || (m.getString("allegiance").equals("corsair") && pers == PERS_BELLIGERENT);
        if (!predatory) return false;
        if (effectiveAffection(l, p, m) >= 15) return false;

        boolean wildSpot = site == null || site.frontier()
            || (site.resource() && Habitat.wild(site, p.getBlockX(), p.getBlockZ()))
            || (Underground.kindOf(site) != Underground.Kind.NONE
                && Underground.entrance(site).closerToCenterThan(p.position(), 36.0));
        if (!wildSpot) return false;
        if (f.distanceToSqr(p) > 20.0 * 20.0 || !f.hasLineOfSight(p)) return false;

        int escortCount = 0;
        for (var ally : l.getEntitiesOfClass(Folk.class, p.getBoundingBox().inflate(28.0, 10.0, 28.0))) {
            if (ally.isAlive() && p.getUUID().equals(ally.captain)) escortCount++;
        }
        var hero = Campaign.get(l).hero(p.getUUID());
        int playerPower = escortCount * 3 + Arcana.highestRank(hero) * 2 + Arcana.stat(hero, "martial") / 2;
        int wandererPower = Math.max(1, m.getInt("mysticTier")) * 4 + Arcana.unitStat(m, "martial") / 2;
        return escortCount <= 2 && playerPower <= wandererPower + 2;
    }

    /** 1.9.9 Decides whether a Wandering Mystic participates in a port battle (0=stay out, 1=defend port, 2=join attackers). */
    static int decideBattleSide(ServerLevel l, CompoundTag m, Site site, HarborStyle portOwner,
                                HarborStyle attackerFlag, List<ServerPlayer> players) {
        int pers = Math.clamp(m.getInt("personality"), 0, PERSONALITY_NAMES.length - 1);
        String allegStr = m.getString("allegiance");
        HarborStyle alleg = allegStr.isEmpty() || allegStr.equals("free") ? null : HarborStyle.CODEC.byName(allegStr);
        if (alleg == HarborStyle.CORSAIR) {
            if (portOwner == HarborStyle.CORSAIR) return pers == PERS_CAUTIOUS ? 0 : 1;
            return (pers == PERS_BELLIGERENT || pers == PERS_LOYALIST) ? 2 : 0;
        }
        if (pers == PERS_ALOOF || pers == PERS_CAUTIOUS || pers == PERS_ASCETIC || pers == PERS_SINISTER) return 0;
        if (pers == PERS_CHIVALROUS) {
            if (alleg != null && attackerFlag != null && alleg == attackerFlag) return 2;
            return 1;
        }
        if (pers == PERS_BELLIGERENT) {
            if (alleg != null && attackerFlag != null && alleg == attackerFlag) return 2;
            return 1;
        }
        // PERS_LOYALIST: join only for own allegiance or a trusted player (affection >= 30) present in the fight
        if (alleg != null) {
            if (portOwner != null && alleg == portOwner) return 1;
            if (attackerFlag != null && alleg == attackerFlag) return 2;
        }
        String id = m.getString("id");
        var realms = Realms.get(l);
        for (var sp : players) {
            if (affection(l, sp.getUUID(), id) >= 30) {
                return portOwner != null && realms.playerAtWar(sp.getUUID(), portOwner) ? 2 : 1;
            }
        }
        return 0;
    }

    final CompoundTag root;

    WanderingMystics() { this(new CompoundTag()); }
    WanderingMystics(CompoundTag t) { root = t; }

    static WanderingMystics get(ServerLevel l) {
        var data = l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
        data.ensurePool(l);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag out, HolderLookup.Provider p) {
        return root.copy();
    }

    static boolean isWanderer(Folk f) {
        return f != null && f.key.startsWith(KEY_PREFIX);
    }

    ListTag roster() {
        var list = root.getList("list", Tag.TAG_COMPOUND);
        if (!root.contains("list")) root.put("list", list);
        return list;
    }

    private CompoundTag affectionRoot(UUID playerId) {
        var map = root.getCompound("affection");
        if (!root.contains("affection")) root.put("affection", map);
        String pk = playerId.toString();
        var pm = map.getCompound(pk);
        if (!map.contains(pk)) map.put(pk, pm);
        return pm;
    }

    static int affection(ServerLevel l, UUID playerId, String mysticId) {
        if (playerId == null || mysticId == null || mysticId.isEmpty()) return 0;
        return Math.clamp(get(l).affectionRoot(playerId).getInt(mysticId), -100, 100);
    }

    static int adjustAffection(ServerLevel l, UUID playerId, String mysticId, int delta) {
        if (playerId == null || mysticId == null || mysticId.isEmpty()) return 0;
        var data = get(l);
        var pm = data.affectionRoot(playerId);
        int next = Math.clamp(pm.getInt(mysticId) + delta, -100, 100);
        pm.putInt(mysticId, next);
        data.setDirty();
        return next;
    }

    static void adjustFactionMysticsAffection(ServerLevel l, UUID playerId, HarborStyle faction, int delta) {
        if (playerId == null || faction == null) return;
        var data = get(l);
        var list = data.roster();
        for (int i = 0; i < list.size(); i++) {
            var m = list.getCompound(i);
            if (m.getInt("style") == faction.ordinal()) {
                adjustAffection(l, playerId, m.getString("id"), delta);
            }
        }
        // Also adjust affection on player's recruited Mystics of that faction
        var camp = Campaign.get(l);
        var troops = Campaign.roster(camp.hero(playerId));
        for (int i = 0; i < troops.size(); i++) {
            var u = troops.getCompound(i);
            if (u.getBoolean("mystic") && Troops.style(u) == faction) {
                u.putInt("affection", Math.clamp(u.getInt("affection") + delta, -100, 100));
            }
        }
        camp.setDirty();
    }

    static String affectionLabel(int v) {
        if (v >= 60) return "生死之交";
        if (v >= 30) return "信赖友善";
        if (v >= 10) return "颇有好感";
        if (v <= -50) return "深仇大恨";
        if (v <= -20) return "冷淡戒备";
        return "初识点头";
    }

    /** Permanently removes a Mystic from the world pool and immediately replenishes a fresh successor (favoring Corsair ports if slain there). */
    static void permanentlyKill(ServerLevel l, String mysticId) {
        if (mysticId == null || mysticId.isEmpty()) return;
        var data = get(l);
        var list = data.roster();
        var chart = WorldChart.of(l.getSeed());
        boolean wasCorsair = false;
        for (int i = 0; i < list.size(); i++) {
            var m = list.getCompound(i);
            if (mysticId.equals(m.getString("id"))) {
                var prevSite = Sieges.siteByKey(chart, m.getString("site"));
                wasCorsair = prevSite != null && prevSite.style() == HarborStyle.CORSAIR;
                list.remove(i);
                data.setDirty();
                break;
            }
        }
        var dead = data.root.getCompound("dead");
        dead.putBoolean(mysticId, true);
        data.root.put("dead", dead);
        // 2.15.30 Fast replenishment: immediately recruit a next-gen replacement so Pirate Bay never dries up!
        var dests = destinations(chart);
        if (!dests.isEmpty() && list.size() < POOL_SIZE) {
            long serial = data.root.getLong("serial") + 1;
            data.root.putLong("serial", serial);
            var rookie = createWanderer(l, serial, dests, Exchange.tradingDay(l), 2);
            if (wasCorsair && l.random.nextInt(100) < 70) {
                Site blackBay = chart.capitals.stream().filter(s -> s.style() == HarborStyle.CORSAIR).findFirst().orElse(null);
                if (blackBay != null) {
                    rookie.putString("site", blackBay.key());
                    rookie.putString("siteName", blackBay.name());
                }
            }
            list.add(rookie);
        }
        data.setDirty();
        String entKey = KEY_PREFIX + mysticId;
        for (var f : Folk.ALL_LIVE) {
            if (f.level()==l && f.isAddedToLevel() && !f.isRemoved() && entKey.equals(f.key)) {
                f.discard();
                break;
            }
        }
    }

    static boolean isPermanentlyDead(ServerLevel l, String mysticId) {
        return mysticId != null && !mysticId.isEmpty() && get(l).root.getCompound("dead").getBoolean(mysticId);
    }

    /** 2.1.0 Severe-injury escape: pulls the Mystic out of the physical world to recover in the numerical world! */
    static boolean injureAndFlee(ServerLevel l, String mysticId) {
        if (mysticId == null || mysticId.isEmpty()) return false;
        var data = get(l);
        var m = data.findById(mysticId);
        if (m == null) return false;
        var chart = WorldChart.of(l.getSeed());
        var dests = destinations(chart);
        Site cur = Sieges.siteByKey(chart, m.getString("site"));
        Site far = null;
        double bestDist = -1;
        for (var d : dests) {
            if (cur != null && d.key().equals(cur.key())) continue;
            double dist = cur == null ? 1000.0 : Math.hypot(d.x() - cur.x(), d.z() - cur.z());
            if (dist > bestDist && !l.hasNearbyAlivePlayer(d.x(), IslandLayout.PLAZA_Y + 1, d.z(), 240.0)) {
                bestDist = dist;
                far = d;
            }
        }
        if (far == null && !dests.isEmpty()) far = dests.get(l.random.nextInt(dests.size()));
        if (far != null) {
            m.putString("prevName", m.getString("siteName"));
            m.putString("site", far.key());
            m.putString("siteName", far.name());
        }
        m.remove("escortOwner");
        m.remove("escortUntil");
        m.remove("escortHealth");
        FollowerTravel.clearRide(m);
        m.remove("disembarkedAt");
        m.putLong("injuredUntil", WorldTime.now(l) + 2400L);
        m.putLong("nextMoveDay", Exchange.tradingDay(l) + 1L);
        data.setDirty();
        String entKey = KEY_PREFIX + mysticId;
        for (var f : Folk.ALL_LIVE) {
            if (f.level()==l && f.isAddedToLevel() && !f.isRemoved() && entKey.equals(f.key)) {
                f.discard();
                break;
            }
        }
        return true;
    }

    static boolean isInjured(ServerLevel l, String mysticId) {
        if (mysticId == null || mysticId.isEmpty()) return false;
        var m = get(l).findById(mysticId);
        return m != null && WorldTime.now(l) < m.getLong("injuredUntil");
    }

    static ItemStack findMaritimeGift(ServerPlayer p) {
        if (MaritimeItems.isMaritimeGift(p.getMainHandItem())) return p.getMainHandItem();
        if (MaritimeItems.isMaritimeGift(p.getOffhandItem())) return p.getOffhandItem();
        for (var st : p.getInventory().items) {
            if (MaritimeItems.isMaritimeGift(st)) return st;
        }
        return ItemStack.EMPTY;
    }

    private static List<Site> destinations(WorldChart chart) {
        var all = new ArrayList<Site>(chart.capitals.size() + chart.towns.size() + chart.resources.size() + chart.frontiers.size());
        all.addAll(chart.capitals);
        all.addAll(chart.towns);
        all.addAll(chart.resources);
        all.addAll(chart.frontiers);
        return all;
    }

    private void ensurePool(ServerLevel l) {
        var list = roster();
        var chart = WorldChart.of(l.getSeed());
        var dests = destinations(chart);
        if (dests.isEmpty()) return;
        long today = Exchange.tradingDay(l);
        long serial = root.getLong("serial");
        boolean changed = false;
        // Backfill unified 4 attributes & lifecycle fields on any older wanderers
        for (int i = 0; i < list.size(); i++) {
            var m = list.getCompound(i);
            if (!m.contains("st_leadership")) {
                HarborStyle st = HarborStyle.values()[Math.clamp(m.getInt("style"), 0, HarborStyle.values().length - 1)];
                Arcana.initUnitStats(m, new Random(m.getLong("seed") ^ 41L), st, true);
                changed = true;
            }
            if (!m.contains("lifespan")) {
                var r = new Random(m.getLong("seed") ^ 991L);
                m.putInt("ageDays", r.nextInt(18));
                m.putInt("lifespan", 24 + r.nextInt(32));
                m.putInt("gen", 1);
                changed = true;
            }
            if (!m.contains("personality")) {
                var r = new Random(m.getLong("seed") ^ 7331L);
                m.putInt("personality", r.nextInt(PERSONALITY_NAMES.length));
                changed = true;
            }
            if (!m.contains("activity")) {
                var r = new Random(m.getLong("seed") ^ 3917L);
                m.putInt("activity", r.nextInt(ACTIVITY_NAMES.length));
                changed = true;
            }
        }
        while (list.size() < POOL_SIZE) {
            serial++;
            list.add(createWanderer(l, serial, dests, today, 1));
            changed = true;
        }
        if (changed) {
            root.putLong("serial", serial);
            setDirty();
        }
    }

    void markRebalanced21528() {
        if (!root.getBoolean("rebalanced21528")) {
            root.putBoolean("rebalanced21528", true);
            setDirty();
        }
    }

    /** 2.15.28 Expands old-save Wandering Mystics to 108 and rebalances un-interacted wanderers toward Pirate Bay & unruly personalities. */
    int[] migrateTo21528(ServerLevel l, boolean force) {
        ensurePool(l);
        var chart = WorldChart.of(l.getSeed());
        var dests = destinations(chart);
        var list = roster();
        long today = Exchange.tradingDay(l);
        long nowWorld = WorldTime.now(l);

        // Protect any wanderer who already has non-zero player affection
        var bondedIds = new HashSet<String>();
        var affAll = root.getCompound("affection");
        for (String pk : affAll.getAllKeys()) {
            var pm = affAll.getCompound(pk);
            for (String wid : pm.getAllKeys()) {
                if (pm.getInt(wid) != 0) bondedIds.add(wid);
            }
        }

        int currentCorsair = 0;
        for (int i = 0; i < list.size(); i++) {
            var s = Sieges.siteByKey(chart, list.getCompound(i).getString("site"));
            if (s != null && s.style() == HarborStyle.CORSAIR) currentCorsair++;
        }

        int relocated = 0;
        if (!dests.isEmpty() && (force || !root.getBoolean("rebalanced21528") || currentCorsair < 18)) {
            for (int i = 0; i < list.size(); i++) {
                var m = list.getCompound(i);
                String id = m.getString("id");
                if (bondedIds.contains(id) || m.hasUUID("escortOwner") || nowWorld < m.getLong("injuredUntil")) continue;
                var rng = new Random(SeaTerrain.mix(m.getLong("seed") ^ 0x21528L, i, 37));
                int pers = rollPersonality(rng);
                Site next = pickWandererSite(chart, dests, pers, m.getString("allegiance"), "", rng);
                m.putInt("personality", pers);
                m.putString("site", next.key());
                m.putString("siteName", next.name());
                m.putInt("activity", next.frontier() ? (rng.nextBoolean() ? 4 : 5) : rng.nextInt(ACTIVITY_NAMES.length));
                m.putLong("nextMoveDay", today + 1 + rng.nextInt(2));
                relocated++;
            }
            root.putBoolean("rebalanced21528", true);
            setDirty();
        }
        int finalCorsair = 0;
        for (int i = 0; i < list.size(); i++) {
            var s = Sieges.siteByKey(chart, list.getCompound(i).getString("site"));
            if (s != null && s.style() == HarborStyle.CORSAIR) finalCorsair++;
        }
        return new int[]{list.size(), finalCorsair, relocated};
    }

    /** 2.15.26 Rolls Wanderer personality with higher weight for unruly sinister/belligerent types drawn to Pirate Bay. */
    private static int rollPersonality(Random rng) {
        int roll = rng.nextInt(100);
        if (roll < 24) return PERS_SINISTER;
        if (roll < 44) return PERS_BELLIGERENT;
        int[] others = {PERS_CHIVALROUS, PERS_ALOOF, PERS_CAUTIOUS, PERS_LOYALIST, PERS_ASCETIC};
        return others[rng.nextInt(others.length)];
    }

    /** 2.15.26 Weighted site picker concentrating unruly & roaming mystics heavily in Corsair ports (mid/late-game PvE & loot arena). */
    static Site pickWandererSite(WorldChart chart, List<Site> dests, int pers, String alleg, String avoidKey, Random rng) {
        var corsairPorts = chart.ports().stream().filter(s -> s.style() == HarborStyle.CORSAIR).toList();
        boolean unruly = pers == PERS_SINISTER || pers == PERS_BELLIGERENT || "corsair".equals(alleg);
        int corsairPct = unruly ? 54 : 22;
        if (!corsairPorts.isEmpty() && rng.nextInt(100) < corsairPct) {
            Site cap = corsairPorts.stream().filter(Site::capital).findFirst().orElse(corsairPorts.getFirst());
            Site pick = (corsairPorts.size() > 1 && rng.nextInt(100) >= 75)
                ? corsairPorts.get(1 + rng.nextInt(corsairPorts.size() - 1)) : cap;
            if (!pick.key().equals(avoidKey)) return pick;
            for (var alt : corsairPorts) if (!alt.key().equals(avoidKey)) return alt;
        }
        for (int tries = 0; tries < 10; tries++) {
            var cand = dests.get(rng.nextInt(dests.size()));
            if (!cand.key().equals(avoidKey)) return cand;
        }
        for (var cand : dests) if (!cand.key().equals(avoidKey)) return cand;
        return dests.get(rng.nextInt(dests.size()));
    }

    private static CompoundTag createWanderer(ServerLevel l, long serial, List<Site> dests, long today, int gen) {
        long seed = SeaTerrain.mix(l.getSeed() ^ 0x51A9L, (int) serial, (int) (serial * 31 + gen * 17));
        var rng = new Random(seed);
        HarborStyle[] valid = Arrays.stream(HarborStyle.values()).filter(s -> s != HarborStyle.WILD).toArray(HarborStyle[]::new);
        // Weight new-generation mystics slightly toward thriving polities and Astral Order
        HarborStyle style = valid[rng.nextInt(valid.length)];
        if (gen > 1 && rng.nextInt(3) == 0) {
            var polity = Polity.get(l);
            HarborStyle best = HarborStyle.ASTRAL;
            int bestScore = -1;
            for (var n : Polity.NATIONS) {
                int sc = polity.ledger(n).treasury / 200 + (n == HarborStyle.ASTRAL ? 18 : 0) + rng.nextInt(25);
                if (sc > bestScore) { bestScore = sc; best = n; }
            }
            style = best;
        }
        // Every mystic walks one fixed orthodox path from birth (Corsair & Neutral have NO exclusive path!)
        int pathIdx = (style == HarborStyle.CORSAIR || style == HarborStyle.NEUTRAL || rng.nextInt(4) == 0)
            ? Arcana.randomOrthodoxPath(rng)
            : Arcana.orthodoxPathFor(style, seed);
        int tierRoll = rng.nextInt(100);
        int mTier = tierRoll < 16 ? 3 : tierRoll < 50 ? 2 : 1;
        int pers = rollPersonality(rng);
        Site site = pickWandererSite(WorldChart.of(l.getSeed()), dests, pers, "free", "", rng);
        Site prev = dests.get(rng.nextInt(dests.size()));

        var tag = new CompoundTag();
        tag.putString("id", "w" + serial);
        tag.putString("name", Folk.identity(style, seed));
        tag.putInt("style", style.ordinal());
        tag.putString("allegiance", "free"); // Starts as a free wandering mystic; may later join a faction or turn pirate without changing path!
        tag.putInt("path", pathIdx);
        tag.putInt("mysticTier", mTier);
        tag.putInt("branch", rng.nextInt(3));
        tag.putString("site", site.key());
        tag.putString("siteName", site.name());
        tag.putString("prevName", prev.name());
        tag.putLong("nextMoveDay", today + 1 + rng.nextInt(2));
        tag.putLong("seed", seed);
        tag.putInt("ageDays", gen > 1 ? 0 : rng.nextInt(18));
        tag.putInt("lifespan", 24 + rng.nextInt(32));
        tag.putInt("gen", gen);
        tag.putInt("personality", pers);
        tag.putInt("activity", rng.nextInt(ACTIVITY_NAMES.length));
        Arcana.initUnitStats(tag, rng, style, true);
        return tag;
    }

    /** Dynamic generational equilibrium: aging/wartime mystics pass away and new-generation mystics emerge. */
    int stepGenerations(ServerLevel l, boolean forceOne) {
        var chart = WorldChart.of(l.getSeed());
        var dests = destinations(chart);
        if (dests.isEmpty()) return 0;
        var list = roster();
        var realms = Realms.get(l);
        long today = Exchange.tradingDay(l);
        int retired = 0;
        int maxRetire = forceOne ? 1 : 2;
        for (int i = list.size() - 1; i >= 0 && retired < maxRetire; i--) {
            var m = list.getCompound(i);
            int age = m.getInt("ageDays") + 1;
            int life = Math.max(18, m.getInt("lifespan"));
            m.putInt("ageDays", age);
            HarborStyle st = HarborStyle.values()[Math.clamp(m.getInt("style"), 0, HarborStyle.values().length - 1)];
            boolean wartimeRisk = realms.warCount(st) > 0 && age > life / 2
                && Math.floorMod(SeaTerrain.mix(m.getLong("seed"), (int) today, 41), 28) == 0;
            boolean due = forceOne || age >= life || wartimeRisk;
            if (!due) continue;
            String oldId = m.getString("id");
            String oldName = m.getString("name");
            String pathName = Arcana.PATHS[Math.clamp(m.getInt("path"), 0, Arcana.PATHS.length - 1)].name();
            list.remove(i);
            var dead = root.getCompound("dead");
            dead.putBoolean(oldId, true);
            root.put("dead", dead);
            // Discard active world entity if present
            String entKey = KEY_PREFIX + oldId;
            for (var f : Folk.ALL_LIVE) {
                if (f.level()==l && f.isAddedToLevel() && !f.isRemoved() && entKey.equals(f.key)) { f.discard(); break; }
            }
            // Spawn fresh next-generation Mystic to maintain world equilibrium
            long serial = root.getLong("serial") + 1;
            root.putLong("serial", serial);
            int nextGen = Math.max(2, m.getInt("gen") + 1);
            var rookie = createWanderer(l, serial, dests, today, nextGen);
            list.add(rookie);
            String cause = wartimeRisk ? "在战火海域陨落" : "云游功成、隐退深海";
            String newName = rookie.getString("name");
            String newPath = Arcana.PATHS[Math.clamp(rookie.getInt("path"), 0, Arcana.PATHS.length - 1)].name();
            Exchange.get(l).pushNews(l, "秘闻",
                "【非凡更迭】" + pathName + "前辈「" + oldName + "」" + cause + "；新锐非凡者「"
                    + newName + "」（" + newPath + "）于" + rookie.getString("siteName") + "崭露头角。",
                Exchange.get(l).corpForNation(HarborStyle.ASTRAL, false), 0.006, -1, 0.0, false);
            retired++;
        }
        if (retired > 0 || !list.isEmpty()) setDirty();
        return retired;
    }

    void stepMigration(ServerLevel l, boolean forceAll) {
        long today = Exchange.tradingDay(l);
        if (!forceAll && root.getLong("lastCheckDay") == today) return;
        root.putLong("lastCheckDay", today);
        if (!forceAll) {
            stepGenerations(l, false);
            stepAllegiances(l, false);
        }
        var chart = WorldChart.of(l.getSeed());
        var dests = destinations(chart);
        if (dests.size() < 2) return;
        var list = roster();
        boolean moved = false;
        for (int i = 0; i < list.size(); i++) {
            var m = list.getCompound(i);
            if (m.hasUUID("escortOwner") || !forceAll && today < m.getLong("nextMoveDay")) continue;
            var rng = new Random(SeaTerrain.mix(m.getLong("seed") ^ today * 97L, i, 73));
            String curKey = m.getString("site");
            Site next = pickWandererSite(chart, dests, m.getInt("personality"), m.getString("allegiance"), curKey, rng);
            if (next == null || next.key().equals(curKey)) continue;
            m.putString("prevName", m.getString("siteName"));
            m.putString("site", next.key());
            m.putString("siteName", next.name());
            m.putInt("activity", next.frontier() ? (rng.nextBoolean() ? 4 : 5) : rng.nextInt(ACTIVITY_NAMES.length));
            m.putLong("nextMoveDay", today + 1 + rng.nextInt(2));
            moved = true;
        }
        if (moved) setDirty();
    }

    /**
     * Free wandering mystics dynamically join thriving factions or turn pirate while keeping their birth orthodox path intact!
     */
    int stepAllegiances(ServerLevel l, boolean forceOne) {
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var polity = Polity.get(l);
        long today = Exchange.tradingDay(l);
        var list = roster();
        int changed = 0;
        for (int i = 0; i < list.size() && changed < (forceOne ? 1 : 2); i++) {
            var m = list.getCompound(i);
            if(m.hasUUID("escortOwner"))continue;
            String cur = m.getString("allegiance");
            if (!cur.isEmpty() && !cur.equals("free")) continue;
            String siteKey = m.getString("site");
            Site site = null;
            for (var s : chart.ports()) if (s.key().equals(siteKey)) { site = s; break; }
            if (site == null) continue;
            var owner = realms.owner(chart, site);
            if (owner == null || owner.flag() == HarborStyle.WILD || owner.flag() == HarborStyle.ASTRAL) continue;
            var targetNation = owner.flag();
            int roll = Math.floorMod(SeaTerrain.mix(m.getLong("seed"), (int) today, 89), 100);
            boolean turnPirate = targetNation == HarborStyle.CORSAIR
                ? (forceOne || roll < 14)
                : (polity.pirateThreat(site) >= 20 && roll < 6);
            boolean joinState = !turnPirate && targetNation != HarborStyle.NEUTRAL
                && polity.ledger(targetNation).treasury >= 2400 && (forceOne || roll < 8);
            if (!turnPirate && !joinState) continue;

            HarborStyle joined = turnPirate ? HarborStyle.CORSAIR : targetNation;
            m.putString("allegiance", joined.getSerializedName());
            m.putInt("style", joined.ordinal()); // Allegiance shifts, birth orthodox path NEVER changes!
            String name = m.getString("name");
            int pathIdx = Math.clamp(m.getInt("path"), 0, Arcana.PATHS.length - 1);
            String pathName = Arcana.PATHS[pathIdx].name();
            String headline = turnPirate
                ? "【人物】自由非凡者「" + name + "」（" + pathName + "）落草黑湾，自立为海盗非凡者！"
                : "【人物】自由非凡者「" + name + "」（" + pathName + "）已投效" + chart.nations.get(joined).name() + "！";
            Exchange.get(l).pushNews(l, "人物", headline,
                Exchange.get(l).corpForNation(joined, false), 0.008, -1, 0.0, false);
            changed++;
        }
        if (changed > 0) setDirty();
        return changed;
    }

    static void migrateNow(ServerLevel l) {
        get(l).stepMigration(l, true);
    }

    static List<CompoundTag> atSite(ServerLevel l, Site site) {
        if (site == null) return List.of();
        var list = get(l).roster();
        var out = new ArrayList<CompoundTag>();
        for (int i = 0; i < list.size(); i++) {
            var m = list.getCompound(i);
            if (site.key().equals(m.getString("site"))) out.add(m);
        }
        return out;
    }

    static void tick(ServerLevel l, Map<String, Folk> live, Set<String> active) {
        var data = get(l);
        var chart = WorldChart.of(l.getSeed());
        if (l.getGameTime() % 100 == 0) {
            data.ensurePool(l);
            data.stepMigration(l, false);
        }
        if (l.getGameTime() % 600 == 120) {
            data.fastReplenishCorsairBay(l, chart);
        }
        Map<Site, List<ServerPlayer>> visited = new LinkedHashMap<>();
        for (var p : l.players()) {
            if (p.isSpectator() || !p.isAlive()) continue;
            var site = chart.at(p.getBlockX(), p.getBlockZ());
            if (site != null) visited.computeIfAbsent(site, unused -> new ArrayList<>()).add(p);
        }
        var list = data.roster();
        long now=l.getGameTime();
        for(int i=0;i<list.size();i++){
            var entry=list.getCompound(i);
            if(entry.hasUUID("escortOwner"))data.maintainEscort(l,chart,entry,live,active,now);
        }
        if (visited.isEmpty()) return;
        var realms = Realms.get(l);
        for (var entry : visited.entrySet()) {
            Site site = entry.getKey();
            var players = entry.getValue();
            boolean warAlert = !site.resource() && CivicLife.isPortWarAlert(l, site);
            var owner = realms.owner(chart, site);
            HarborStyle portOwner = owner != null ? owner.flag() : site.style();
            var siegeTag = Sieges.get(l).siegeAt(site);
            HarborStyle atkFlag = siegeTag != null ? HarborStyle.CODEC.byName(siegeTag.getString("attacker")) : null;
            int idx = 0;
            for (int i = 0; i < list.size(); i++) {
                var m = list.getCompound(i);
                if (m.hasUUID("escortOwner") || !site.key().equals(m.getString("site"))) continue;
                if (WorldTime.now(l) < m.getLong("injuredUntil")) continue;
                String id = m.getString("id");
                String key = KEY_PREFIX + id;
                Folk old = live.get(key);
                if (old != null && old.isAlive()) {
                    if (old.site != null && old.site.key().equals(site.key())
                        && players.stream().anyMatch(p -> p.distanceToSqr(old) <= (warAlert ? 156 * 156 : PLAYER_RANGE * PLAYER_RANGE))) {
                        active.add(key);
                        if (!Sparring.busy(old)) {
                            guideWandererInBattle(l, old, m, site, warAlert, portOwner, atkFlag, players);
                            if (l.getGameTime() % 40 == 0) evaluateWildAmbush(l, old, m, site, players);
                        }
                        if (l.getGameTime() % 60 == 0) {
                            l.sendParticles(ParticleTypes.ENCHANT, old.getX(), old.getY() + 1.4, old.getZ(), 2, 0.25, 0.3, 0.25, 0.01);
                        }
                    }
                    idx++;
                    continue;
                }
                if (l.getGameTime() % 40 != 0) {
                    idx++;
                    continue;
                }
                BlockPos anchor = spawnAnchor(site, idx, m.getInt("activity"), m.getLong("seed"));
                if (players.stream().noneMatch(p -> anchor.distSqr(p.blockPosition()) <= PLAYER_RANGE * PLAYER_RANGE)) {
                    idx++;
                    continue;
                }
                BlockPos pos = Settlements.nearby(l, anchor, 8);
                if (pos == null) { idx++; continue; }
                var f=spawnWanderer(l,data,m,site,pos,pos);
                if(f!=null){
                    live.put(key,f);
                    active.add(key);
                    guideWandererInBattle(l,f,m,site,warAlert,portOwner,atkFlag,players);
                }
                idx++;
            }
            if (site.style() == HarborStyle.CORSAIR && l.getGameTime() % 240 == 0
                && Math.floorMod(l.getDayTime(), 24000L) >= 12500L) {
                tickCorsairNightMysticBrawls(l, data, site, live, players);
            }
        }
    }

    /** 2.15.30 Keeps Black Bay briskly stocked with >= 20 active uninjured Wandering Mystics by fast-refilling or rotating idle off-screen wanderers. */
    void fastReplenishCorsairBay(ServerLevel l, WorldChart chart) {
        Site blackBay = chart.capitals.stream().filter(s -> s.style() == HarborStyle.CORSAIR).findFirst().orElse(null);
        if (blackBay == null) return;
        long nowWorld = WorldTime.now(l);
        long today = Exchange.tradingDay(l);
        var list = roster();
        int healthyAtBay = 0;
        for (int i = 0; i < list.size(); i++) {
            var m = list.getCompound(i);
            if (blackBay.key().equals(m.getString("site")) && nowWorld >= m.getLong("injuredUntil") && !m.hasUUID("escortOwner")) {
                healthyAtBay++;
            }
        }
        if (healthyAtBay >= 20) return;
        int need = Math.min(3, 20 - healthyAtBay);
        int added = 0;
        var dests = destinations(chart);
        // 1. Fill any open pool slots directly into Black Bay first
        while (added < need && list.size() < POOL_SIZE && !dests.isEmpty()) {
            long serial = root.getLong("serial") + 1;
            root.putLong("serial", serial);
            var rookie = createWanderer(l, serial, dests, today, 2);
            rookie.putString("site", blackBay.key());
            rookie.putString("siteName", blackBay.name());
            list.add(rookie);
            added++;
        }
        // 2. Rotate idle un-bonded off-screen mystics from non-Corsair distant ports into Black Bay
        if (added < need) {
            var bonded = new HashSet<String>();
            var affAll = root.getCompound("affection");
            for (String pk : affAll.getAllKeys()) {
                var pm = affAll.getCompound(pk);
                for (String wid : pm.getAllKeys()) if (pm.getInt(wid) != 0) bonded.add(wid);
            }
            for (int pass = 0; pass < 2 && added < need; pass++) {
                for (int i = 0; i < list.size() && added < need; i++) {
                    var m = list.getCompound(i);
                    String id = m.getString("id");
                    if (blackBay.key().equals(m.getString("site")) || bonded.contains(id)
                        || m.hasUUID("escortOwner") || nowWorld < m.getLong("injuredUntil")) continue;
                    int pers = m.getInt("personality");
                    if (pass == 0 && pers != PERS_SINISTER && pers != PERS_BELLIGERENT) continue;
                    var curSite = Sieges.siteByKey(chart, m.getString("site"));
                    if (curSite != null && (curSite.style() == HarborStyle.CORSAIR
                        || l.hasNearbyAlivePlayer(curSite.x(), IslandLayout.PLAZA_Y + 1, curSite.z(), 180.0))) continue;
                    m.putString("prevName", m.getString("siteName"));
                    m.putString("site", blackBay.key());
                    m.putString("siteName", blackBay.name());
                    m.putInt("activity", l.random.nextInt(ACTIVITY_NAMES.length));
                    m.putLong("nextMoveDay", today + 2 + l.random.nextInt(2));
                    added++;
                }
            }
        }
        if (added > 0) setDirty();
    }

    static final int MAX_CONCURRENT_MYSTIC_BRAWLERS = 2; // 2.15.30 Max 1 active 1v1 mystic street brawl per Corsair port, spaced by cooldown

    /** 2.15.26-2.15.30 Sparks spaced-out nighttime mystic-vs-mystic street brawls inside lawless Corsair Bay (1 pair at a time, 1.7-2.8 min cooldown, never stacking with gang clashes). */
    static boolean tickCorsairNightMysticBrawls(ServerLevel l, WanderingMystics data, Site site,
                                                Map<String, Folk> live, List<ServerPlayer> players) {
        long now = l.getGameTime();
        var cdMap = Campaign.section(data.root, "corsairBrawlNext");
        if (now < cdMap.getLong(site.key())) return false;
        // Do not pile mystic street brawls on top of an active pirate gang clash!
        String gangPref = "pirategang:" + site.key() + ":";
        for (var f : live.values()) {
            if (f.key.startsWith(gangPref) && f.isAlive()) return false;
        }
        int activeBrawlers = 0;
        var candidates = new ArrayList<Folk>();
        var tags = new HashMap<Folk, CompoundTag>();
        for (var f : live.values()) {
            if (!isWanderer(f) || !f.isAlive() || f.site == null || !site.key().equals(f.site.key())) continue;
            if (now < f.getPersistentData().getLong("brawlUntil")) {
                activeBrawlers++;
                continue;
            }
            if (Sparring.busy(f) || Sparring.nearRing(l, f.blockPosition(), 14.0)
                || f.escortOwner() != null || f.ambushTarget != null || f.getTarget() != null) continue;
            var rec = data.findById(f.key.substring(KEY_PREFIX.length()));
            if (rec == null) continue;
            candidates.add(f);
            tags.put(f, rec);
        }
        if (activeBrawlers >= MAX_CONCURRENT_MYSTIC_BRAWLERS || candidates.size() < 2) return false;
        for (int i = 0; i < candidates.size(); i++) {
            Folk a = candidates.get(i);
            var ma = tags.get(a);
            int pa = ma.getInt("personality");
            boolean aHot = pa == PERS_SINISTER || pa == PERS_BELLIGERENT || "corsair".equals(ma.getString("allegiance"));
            for (int j = i + 1; j < candidates.size(); j++) {
                Folk b = candidates.get(j);
                if (a.distanceToSqr(b) > 26.0 * 26.0) continue;
                var mb = tags.get(b);
                int pb = mb.getInt("personality");
                boolean bHot = pb == PERS_SINISTER || pb == PERS_BELLIGERENT || "corsair".equals(mb.getString("allegiance"));
                if (!aHot && !bHot) continue;
                if (l.random.nextInt(100) >= 35) continue;
                long until = now + 520L;
                a.getPersistentData().putUUID("brawlFoe", b.getUUID());
                a.getPersistentData().putLong("brawlUntil", until);
                b.getPersistentData().putUUID("brawlFoe", a.getUUID());
                b.getPersistentData().putLong("brawlUntil", until);
                a.mode = "free"; b.mode = "free";
                a.setTarget(b); b.setTarget(a);
                cdMap.putLong(site.key(), now + 2000L + l.random.nextInt(1400));
                data.setDirty();
                for (var sp : players) {
                    if (sp.distanceToSqr(a) <= 52.0 * 52.0) {
                        Campaign.msg(sp, "⚔ [黑湾夜乱] 「" + a.person + "」与「" + b.person + "」在夜街一言不合，祭出非凡秘术当街混战！");
                    }
                }
                return true;
            }
        }
        return false;
    }

    static int transferEscorts(ServerPlayer player,Keel ship,boolean board,BlockPos landing,Set<BlockPos> occupied){
        var l=player.serverLevel();
        long now=l.getGameTime();
        var data=get(l);
        var entries=data.roster();
        var nearby=new HashMap<String,Folk>();
        for(var folk:Folk.ALL_LIVE){
            if(folk.level()==l && folk.isAlive() && folk.isAddedToLevel() && !folk.isRemoved()
                    && player.getUUID().equals(folk.escortOwner()))nearby.put(folk.key,folk);
        }
        int count=0;
        for(int i=0;i<entries.size();i++){
            var entry=entries.getCompound(i);
            if(!entry.hasUUID("escortOwner") || !player.getUUID().equals(entry.getUUID("escortOwner"))
                    || now>=entry.getLong("escortUntil"))continue;
            var folk=nearby.get(KEY_PREFIX+entry.getString("id"));
            if(folk!=null && Sparring.busy(folk))continue;
            if(board){
                if(folk==null || folk.onDeck || folk.isInWater() || !folk.onGround() || folk.getTarget()!=null
                        || FollowerTravel.wasRiding(entry) || !FollowerTravel.withinBoardingRange(ship,folk.position()))continue;
                var seat=Watch.passengerTile(ship,player.position(),folk.position(),player);
                if(seat==null)continue;
                FollowerTravel.boardPassenger(entry,folk,ship,seat);
            }else{
                if(!FollowerTravel.riding(entry,ship))continue;
                var tile=FollowerTravel.nextLanding(ship,player,landing,occupied);
                if(tile==null)continue;
                FollowerTravel.clearRide(entry);
                FollowerTravel.markAshore(entry,tile);
                if(folk!=null)Watch.landFollower(folk,tile);
            }
            count++;
        }
        if(count>0)data.setDirty();
        return count;
    }

    static int embarkedEscorts(ServerPlayer player,Keel ship){
        var entries=get(player.serverLevel()).roster();
        int count=0;
        for(int i=0;i<entries.size();i++){
            var entry=entries.getCompound(i);
            if(FollowerTravel.riding(entry,ship) && entry.hasUUID("escortOwner")
                    && player.getUUID().equals(entry.getUUID("escortOwner")))count++;
        }
        return count;
    }

    private static void bindEscort(Folk folk,UUID owner,long until){
        folk.hiredEscortOwner=owner;
        folk.hiredEscortUntil=until;
        folk.wandererSide=0;
        folk.ambushTarget=null;
        folk.held=false;
        folk.mode="follow";
        folk.order=null;
        folk.setTarget(null);
        folk.resetMovement();
    }

    private void maintainEscort(ServerLevel l,WorldChart chart,CompoundTag record,
                                Map<String,Folk> live,Set<String> active,long now){
        String key=KEY_PREFIX+record.getString("id");
        UUID owner=record.getUUID("escortOwner");
        var folk=live.get(key);
        var site=chart.strategicByKey.get(record.getString("site"));
        long until=record.getLong("escortUntil");
        if(now>=until){
            record.remove("escortOwner");
            record.remove("escortUntil");
            record.remove("escortHealth");
            FollowerTravel.clearRide(record);
            record.remove("disembarkedAt");
            setDirty();
            if(l.getPlayerByUUID(owner) instanceof ServerPlayer p)
                Campaign.msg(p,"✦ 临时护航期满，游历非凡者「"+record.getString("name")+"」拱手辞行。");
            if(folk!=null){
                folk.hiredEscortOwner=null;
                folk.hiredEscortUntil=0;
                folk.order=null;
                folk.setTarget(null);
                folk.resetMovement();
                if(folk.onDeck || site==null || chart.at(folk.getBlockX(),folk.getBlockZ())!=site){
                    folk.discard();
                    live.remove(key);
                }
            }
            return;
        }
        if(!(l.getPlayerByUUID(owner) instanceof ServerPlayer p) || !p.isAlive() || p.isSpectator()
                || site==null || WorldTime.now(l)<record.getLong("injuredUntil"))return;
        if(folk!=null && record.getFloat("escortHealth")!=folk.getHealth()){
            record.putFloat("escortHealth",folk.getHealth());
            setDirty();
        }
        if(folk!=null && Sparring.busy(folk)){active.add(key);return;}
        boolean riding=FollowerTravel.wasRiding(record);
        if(folk==null && FollowerTravel.hasBerth(p,record)){
            var spawn=FollowerTravel.deckSpawn(p,record);
            if(spawn==null)return;
            var anchor=spawnAnchor(site,0,record.getInt("activity"),record.getLong("seed"));
            folk=spawnWanderer(l,this,record,site,BlockPos.containing(spawn),anchor);
            if(folk==null)return;
            bindEscort(folk,owner,until);
            if(record.getFloat("escortHealth")>0)
                folk.setHealth(Math.min(folk.getMaxHealth(),record.getFloat("escortHealth")));
            if(!FollowerTravel.restoreOnDeck(p,folk,record)){folk.discard();return;}
            live.put(key,folk);
        }
        var shorePost=FollowerTravel.shoreWait(p,record);
        boolean transferring=shorePost==null && FollowerTravel.maintainPassenger(p,folk,record);
        if(riding!=FollowerTravel.wasRiding(record))setDirty();
        if(transferring){
            if(folk!=null)active.add(key);
            return;
        }
        if(shorePost!=null && folk!=null){
            folk.order=shorePost;
            active.add(key);
            return;
        }
        if(folk!=null && folk.distanceToSqr(p)<=16 && !p.isInWater() && Math.abs(folk.getY()-p.getY())<1.5){
            if(folk.order!=null){folk.order=null;if(folk.getTarget()==null)folk.stopWalking();}
            active.add(key);
            return;
        }
        var rally=shorePost!=null
            ? Settlements.safe(l,shorePost)?shorePost:null
            : Settlements.nearby(l,p.blockPosition(),3,Set.of(p.blockPosition()));
        if(folk==null){
            if(rally==null || now%40!=0)return;
            var anchor=spawnAnchor(site,0,record.getInt("activity"),record.getLong("seed"));
            var home=Settlements.nearby(l,anchor,8);
            folk=spawnWanderer(l,this,record,site,rally,home!=null?home:anchor);
            if(folk==null)return;
            bindEscort(folk,owner,until);
            if(record.getFloat("escortHealth")>0)
                folk.setHealth(Math.min(folk.getMaxHealth(),record.getFloat("escortHealth")));
            live.put(key,folk);
        }
        active.add(key);
        if(shorePost!=null){
            folk.order=shorePost;
            return;
        }
        if(rally!=null){
            // Reserve the last usable destination until the employer has actually moved.
            if(folk.order==null || folk.order.distSqr(p.blockPosition())>16 || !BattleDrill.ground(l,folk.order))
                folk.order=rally;
            folk.catchUpTo(p,rally,48);
        }else if(p.isInWater())folk.order=p.blockPosition();
        else if(folk.order!=null && folk.order.distSqr(p.blockPosition())>36){
            folk.order=null;
            if(folk.getTarget()==null)folk.stopWalking();
        }
    }

    private static Folk spawnWanderer(ServerLevel l,WanderingMystics data,CompoundTag m,Site site,BlockPos pos,BlockPos home){
        Folk folk=createWanderer(l,data,m,site,home);
        folk.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, site.yaw(), 0);
        return l.addFreshEntity(folk)?folk:null;
    }

    private static Folk createWanderer(ServerLevel l,WanderingMystics data,CompoundTag m,Site site,BlockPos home){
        String key=KEY_PREFIX+m.getString("id");
        HarborStyle st = HarborStyle.values()[Math.clamp(m.getInt("style"), 0, HarborStyle.values().length - 1)];
        int pathIdx = Math.clamp(m.getInt("path"), 0, Arcana.PATHS.length - 1);
        if (!Arcana.isOrthodox(pathIdx)) {
            pathIdx = Arcana.orthodoxPathFor(st, m.getLong("seed"));
            m.putInt("path", pathIdx);
            data.setDirty();
        }
        int mTier = Math.clamp(m.getInt("mysticTier"), 1, 3);
        String alleg = m.getString("allegiance");
        int pers = Math.clamp(m.getInt("personality"), 0, PERSONALITY_NAMES.length - 1);
        String rolePrefix = alleg.equals("corsair") ? "海盗非凡者"
            : pers == PERS_SINISTER ? "诡秘游历者"
            : (!alleg.isEmpty() && !alleg.equals("free") ? "客卿非凡者" : "游历非凡者");
        var f = new Folk(Folk.TYPE.get(), l);
        f.site = site;
        f.key = key;
        f.home = home;
        f.mystic = true;
        f.mysticPath = pathIdx;
        f.mysticTier = mTier;
        f.customTitle = rolePrefix;
        int br = m.getInt("branch");
        long wSeed = m.getLong("seed");
        f.dress(Folk.Job.TRADE, st, m.getString("name"), mTier >= 2 ? 4 : 3, br, wSeed);
        // Sync persistent 4-core stats & personality-matched tactical AI style onto entity
        Arcana.applyFolkStats(f,m);
        f.combatStyle = combatStyleForPersonality(pers);
        // 2.13.0 Highly randomized weapons, armor & maritime hats per wandering mystic
        var gRng = new Random(wSeed ^ 0x41C64E6DL);
        var gSrc = net.minecraft.util.RandomSource.create(wSeed ^ 0x41C64E6DL);
        var qual = Arsenal.rollQuality(gSrc, mTier >= 2 ? 2 : 1, mTier >= 2 ? 4 : 3);
        ItemStack wpn = br == 2
            ? Folk.rangedWeapon(st, mTier >= 2 ? 4 : 3, wSeed)
            : (gRng.nextBoolean() ? Arsenal.randomWeapon(gSrc, mTier >= 2 ? 3 : 2, qual)
                : FactionGear.forgeEnchanted(l, st, mTier >= 2 ? 3 : 2, "weapon"));
        f.setItemSlot(net.minecraft.world.entity.EquipmentSlot.MAINHAND, wpn);
        if (br == 0 && gRng.nextInt(100) < 75) f.setItemSlot(net.minecraft.world.entity.EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        HarborStyle armorStyle = gRng.nextInt(3) == 0
            ? HarborStyle.values()[gRng.nextInt(Math.max(1, HarborStyle.values().length - 1))] : st;
        if (armorStyle == HarborStyle.WILD) armorStyle = st;
        int armTier = Math.clamp(mTier + 1 + gRng.nextInt(2), 2, 4);
        ItemStack helm = gRng.nextInt(4) == 0
            ? new ItemStack(switch (gRng.nextInt(3)) {
                case 0 -> MaritimeItems.PIRATE_TRICORN.get();
                case 1 -> MaritimeItems.PIRATE_BANDANA.get();
                default -> MaritimeItems.ADMIRAL_BICORNE.get();
            })
            : Arsenal.randomArmor(gSrc, armorStyle, armTier, qual);
        f.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD,
            helm.getItem() instanceof ArmorItem ai && ai.getEquipmentSlot() != net.minecraft.world.entity.EquipmentSlot.HEAD
                ? new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Archipelago.ID,
                        FactionGear.prefix(armorStyle.getSerializedName(), Math.min(3, armTier)) + "_helmet")))
                : helm);
        String chestPrefix = FactionGear.prefix(armorStyle.getSerializedName(), mTier >= 2 ? 3 : 2);
        f.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST,
            new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Archipelago.ID, chestPrefix + "_chestplate"))));
        if (gRng.nextBoolean()) {
            f.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS,
                new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.get(
                    net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Archipelago.ID, chestPrefix + "_leggings"))));
        }
        f.showCarriedRelic();
        f.setCustomName(Component.literal("✦ " + rolePrefix + " · " + m.getString("name"))
            .withStyle(alleg.equals("corsair") || pers == PERS_SINISTER ? ChatFormatting.RED : ChatFormatting.LIGHT_PURPLE));
        f.setCustomNameVisible(true);
        f.applyMysticPassives();
        f.setHealth(f.getMaxHealth());
        return f;
    }

    /** 2.13.0 Sinister wandering mystics size up isolated/weak players on frontier/wild islands or ruins and may ambush them! */
    private static void evaluateWildAmbush(ServerLevel l, Folk f, CompoundTag m, Site site, List<ServerPlayer> players) {
        long now = l.getGameTime();
        if (f.escortOwner()!=null)return;
        if (f.ambushTarget != null) {
            var tgt = l.getPlayerByUUID(f.ambushTarget);
            if (!(tgt instanceof ServerPlayer sp) || !sp.isAlive() || sp.isCreative() || f.distanceToSqr(sp) > 48.0 * 48.0) {
                f.ambushTarget = null;
                if (f.getTarget() == tgt) f.setTarget(null);
            }
            return;
        }
        var mem = f.getPersistentData();
        if (now < mem.getLong("nextAmbushRoll")) return;
        mem.putLong("nextAmbushRoll", now + 120L);
        for (var p : players) {
            if (!shouldAmbushPlayer(l, f, m, site, p)) continue;
            if (l.random.nextInt(100) < 42) {
                f.ambushTarget = p.getUUID();
                f.wandererSide = 0;
                f.setTarget(p);
                l.playSound(null, p.blockPosition(), SoundEvents.PILLAGER_AMBIENT, SoundSource.HOSTILE, 1.0f, 0.8f);
                Campaign.msg(p, "☠ [" + f.customTitle + " · " + f.person
                    + "] 「哼，这荒僻之地四下无人，你身边护卫又单薄……身上的银币与秘材归我了！」（对方主动发起伏击！）");
                return;
            }
        }
    }

    static void guideWandererInBattle(ServerLevel l, Folk f, CompoundTag m, Site site, boolean warAlert,
                                      HarborStyle portOwner, HarborStyle atkFlag, List<ServerPlayer> players) {
        if(f.escortOwner()!=null || f.ambushTarget!=null)return;
        long now = l.getGameTime();
        var pd = f.getPersistentData();
        if (now < pd.getLong("brawlUntil") || now < pd.getLong("lawlessFoeUntil")) return;
        if (!warAlert) {
            f.wandererSide = 0;
            if (f.getLastHurtByMob() == null) {
                f.setTarget(null);
                f.mode = "peace";
                f.order = null;
            }
            return;
        }
        int side = decideBattleSide(l, m, site, portOwner, atkFlag, players);
        f.wandererSide = side;
        int pers = Math.clamp(m.getInt("personality"), 0, PERSONALITY_NAMES.length - 1);
        if (side == 0) {
            if (f.getLastHurtByMob() == null) f.setTarget(null);
            if (pers == PERS_CAUTIOUS) {
                // Retreat inland away from waterfront combat
                BlockPos safe = Settlements.nearby(l, new BlockPos(site.x() + site.rotateX(0, -22),
                    IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(0, -22)), 6);
                f.mode = "retreat";
                f.order = safe != null ? safe : f.home;
            } else {
                f.mode = "peace";
                f.order = f.home;
            }
            return;
        }
        // Combatant Wandering Mystic: adopt pathway-guided frontline vs ranged/support tactics!
        boolean backline = CivicLife.isRangedOrSupportMystic(f);
        int lz = side == 1 ? (backline ? 18 : 23) : 20;
        BlockPos station = Settlements.nearby(l, new BlockPos(site.x() + site.rotateX(0, lz),
            IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(0, lz)), 6);
        f.mode = backline ? "follow" : "free";
        f.order = station != null ? station : f.home;
    }

    private static BlockPos spawnAnchor(Site site, int slot, int activity, long seed) {
        if (site.frontier()) {
            int ox = (int) Math.floorMod(seed, 56) - 28;
            int oz = (int) Math.floorMod(seed >>> 8, 56) - 28;
            return new BlockPos(site.x() + ox, IslandLayout.PLAZA_Y + 1, site.z() + oz);
        }
        if (site.resource()) {
            if (activity == 4 || activity == 5 || activity == 6) {
                int ox = (slot % 2 == 0 ? -1 : 1) * (24 + (int) Math.floorMod(seed, 24));
                int oz = -16 + (int) Math.floorMod(seed >>> 8, 42);
                return new BlockPos(site.x() + site.rotateX(ox, oz), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(ox, oz));
            }
            int dx = (slot % 2 == 0 ? -3 : 3) + (slot / 2) * 2;
            int dz = 74 + (slot % 3) * 3;
            return new BlockPos(site.x() + site.rotateX(dx, dz), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(dx, dz));
        }
        // Spread across city quarters according to their current activity (wider spread in bustling Corsair ports!)
        if (site.style() == HarborStyle.CORSAIR && site.capital()) {
            int ring = (slot / 4) % 4;
            int lx = switch (slot % 4) {
                case 0 -> -26 + ring * 6;
                case 1 -> 26 - ring * 6;
                case 2 -> -14 + ring * 9;
                default -> 14 - ring * 9;
            };
            int lz = switch ((slot + activity) % 4) {
                case 0 -> -14 + ring * 6;
                case 1 -> 6 + ring * 5;
                case 2 -> 24 - ring * 4;
                default -> -24 + ring * 7;
            };
            return new BlockPos(site.x() + site.rotateX(lx, lz), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(lx, lz));
        }
        int lx = switch (activity % 4) {
            case 0 -> -18 + (slot % 3) * 4; // Tavern / West quarter
            case 1 -> 18 - (slot % 3) * 4;  // Market / East quarter
            case 2 -> (slot % 2 == 0 ? -10 : 10); // Waterfront promenade
            default -> -6 + (slot % 4) * 4; // Central plaza / outskirts
        };
        int lz = switch (activity % 4) {
            case 0 -> -6 + (slot % 3) * 4;
            case 1 -> 4 + (slot % 3) * 4;
            case 2 -> site.capital() ? 22 : 18;
            default -> -18 + (slot % 3) * 5;
        };
        return new BlockPos(site.x() + site.rotateX(lx, lz), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(lx, lz));
    }

    private CompoundTag findById(String id) {
        var list = roster();
        for (int i = 0; i < list.size(); i++) {
            var m = list.getCompound(i);
            if (id.equals(m.getString("id"))) return m;
        }
        return null;
    }

    static String statSummary(CompoundTag m) {
        return "统御" + Arcana.unitStat(m, "leadership")
            + " 航海" + Arcana.unitStat(m, "seamanship")
            + " 体魄" + Arcana.unitStat(m, "martial")
            + " 经略" + Arcana.unitStat(m, "commerce");
    }

    static boolean present(CompoundTag record, Site site, long now) {
        return record != null && site != null && site.key().equals(record.getString("site"))
            && now >= record.getLong("injuredUntil");
    }

    static boolean handleTalk(ServerPlayer p, Folk f) {
        if (!isWanderer(f)) return false;
        var l = p.serverLevel();
        String id = f.key.substring(KEY_PREFIX.length());
        var data = get(l);
        var m = data.findById(id);
        if (!present(m,f.site,WorldTime.now(l))) return true;

        // First daily greeting subtly builds acquaintance (+2 once per day)
        long today = Exchange.tradingDay(l);
        var h = Campaign.get(l).hero(p.getUUID());
        String meetKey = "wmeet:" + id + ":" + today;
        if (!h.getBoolean(meetKey)) {
            h.putBoolean(meetKey, true);
            adjustAffection(l, p.getUUID(), id, 2);
            MainQuest.onMysticInteract(l,p.getUUID());
            Campaign.get(l).setDirty();
        }
        openConversation(p,f,m,"profile");
        return true;
    }

    static int escortPrice(int tier) {
        return switch (Math.clamp(tier,1,3)) {
            case 1 -> 180;
            case 2 -> 320;
            default -> 520;
        };
    }

    private static int hirePrice(int tier,int affection) {
        int base=tier>=2?680:420;
        return (int)Math.round(base*(affection>=60?.65:affection>=30?.78:1));
    }

    private static Folk liveWanderer(ServerLevel level,String id) {
        String key=KEY_PREFIX+id;
        for(var folk:Folk.ALL_LIVE){
            if(folk.level()==level && folk.isAddedToLevel() && folk.isAlive() && !folk.isRemoved() && key.equals(folk.key))
                return folk;
        }
        return null;
    }

    static Bulletin conversation(ServerPlayer p,Folk f,CompoundTag m,String page) {
        var l=p.serverLevel();
        var h=Campaign.get(l).hero(p.getUUID());
        String id=m.getString("id");
        int aff=effectiveAffection(l,p,m);
        int pathIdx=Math.clamp(m.getInt("path"),0,Arcana.PATHS.length-1);
        var path=Arcana.PATHS[pathIdx];
        int rank=Math.clamp(m.getInt("mysticTier"),1,3);
        String summary=path.name()+" · "+Arcana.RANKS[rank]+" · 好感 "+aff;
        if(page.equals("trade")){
            var view=new Bulletin(m.getString("name")+" · 灵材与秘方",summary);
            view.add("返回游历者","","wanderer profile "+id);
            double discount=aff>=30?.85:1;
            int price=(int)Math.round((rank>=2?420:200)*discount);
            view.add("晋升秘方 · "+Arcana.formulaStageName(rank),
                price+"银 · "+(Arcana.knowsFormula(h,pathIdx,rank)?"已参悟":"右键研读掌握此阶配方"),"wanderer buy "+id+" 2");
            view.add(path.material().get().getDescription().getString(),
                Math.round(65*discount)+"银 · 每日限购 2 份","wanderer buy "+id+" 0");
            var offers=OccultItems.branchOffers();
            if(!offers.isEmpty()){
                long today=Exchange.tradingDay(l);
                var pick=offers.get(Math.floorMod((int)(m.getLong("seed")+today),offers.size()));
                view.add(pick.item().get().getDescription().getString(),
                    Math.round(pick.silver()*discount)+"银 · 战斗消耗品","wanderer buy "+id+" 1");
            }
            return view;
        }
        if(page.equals("talk")){
            var view=new Bulletin(m.getString("name")+" · 交谈与结交",summary);
            view.add("返回游历者","","wanderer profile "+id);
            view.add(statSummary(m),personalityName(m.getInt("personality"))+" · "+activityName(m.getInt("activity")),"");
            view.add("打听附近秘境","每日一次 · 好感+4","wanderer rumor "+id);
            view.add("请教灵性","50银 · 好感≥15 · 回满灵能并获得经验","wanderer mentor "+id);
            Sparring.offer(view,f);
            var gift=findMaritimeGift(p);
            if(!gift.isEmpty()){
                var style=HarborStyle.values()[Math.clamp(m.getInt("style"),0,HarborStyle.values().length-1)];
                view.add("赠予 "+gift.getHoverName().getString(),
                    "好感 +"+MaritimeItems.giftAffectionValue(gift,style),"wanderer giftitem "+id);
            }
            view.add("赠礼结交","30银 · 好感+10 · 好感达60降低入队声望门槛","wanderer gift "+id);
            return view;
        }
        var view=new Bulletin("游历非凡者 · "+m.getString("name"),summary);
        long remaining=m.hasUUID("escortOwner")?m.getLong("escortUntil")-l.getGameTime():0;
        if(remaining>0){
            long seconds=(remaining+19)/20;
            boolean own=p.getUUID().equals(m.getUUID("escortOwner"));
            view.add(own?"随行护航中":"已有护航合约","剩余 "+(seconds/60)+"分"+(seconds%60)+"秒","");
        }else{
            view.add("雇佣护航 · "+ESCORT_MINUTES+"分钟",
                escortPrice(rank)+"银 · "+(aff<=-25?"好感过低":"陪同作战"),aff<=-25?"":"wanderer escort "+id);
        }
        view.add("邀请入队",hirePrice(rank,aff)+"银 · 声望≥"+Reputation.mysticRequirement(rank,aff)
            +" · 名额 "+Campaign.mysticCount(h)+"/"+Campaign.mysticCap(h),"wanderer hire "+id);
        view.add("购买灵材与秘方","","wanderer trade "+id);
        view.add("交谈、送礼与切磋","","wanderer talk "+id);
        return view;
    }

    private static void openConversation(ServerPlayer player,Folk folk,CompoundTag record,String page) {
        if(folk!=null && folk.distanceToSqr(player)<=12*12)conversation(player,folk,record,page).open(player);
    }

    static int route(ServerPlayer p, String[] a) {
        if (a.length < 3) return 0;
        var l = p.serverLevel();
        var data = get(l);
        String verb = a[1], id = a[2];
        var m = data.findById(id);
        if (m == null || WorldTime.now(l) < m.getLong("injuredUntil")) {
            Campaign.msg(p, "这位游历非凡者已启程离港。");
            return 0;
        }
        var camp = Campaign.get(l);
        var h = camp.hero(p.getUUID());
        int aff = effectiveAffection(l, p, m);
        int pathIdx = Math.clamp(m.getInt("path"), 0, Arcana.PATHS.length - 1);
        int mTier = Math.clamp(m.getInt("mysticTier"), 1, 3);
        long today = Exchange.tradingDay(l);

        if(verb.equals("profile") || verb.equals("trade") || verb.equals("talk")){
            openConversation(p,liveWanderer(l,id),m,verb);
            return 1;
        }
        if (verb.equals("rumor")) {
            String rKey = "wrumor:" + id + ":" + today;
            if (h.getBoolean(rKey)) {
                Campaign.msg(p, "今日已与「" + m.getString("name") + "」畅聊过见闻了，改日再来吧。");
                return 0;
            }
            h.putBoolean(rKey, true);
            int next = adjustAffection(l, p.getUUID(), id, 4);
            camp.setDirty();
            var chart = WorldChart.of(l.getSeed());
            var nearFeats = Reefs.nearby(l.getSeed(), chart, p.getBlockX(), p.getBlockZ(), 2600);
            Reefs.Feature pick = null;
            for (var rf : nearFeats) if (rf.isTrial() || rf.kind() == 2) { pick = rf; break; }
            if (pick != null) {
                Campaign.msg(p, "💬 「" + m.getString("name") + "」压低声音告诉你：『我在 (" + pick.x() + ", " + pick.z()
                    + ") 一带见过一座【" + pick.label() + "】，里面藏着不少秘材与奇珍！』好感 +4 → " + next + "。");
            } else {
                Campaign.msg(p, "💬 与「" + m.getString("name") + "」相谈甚欢，聊了不少外海异闻与灵性心得（好感 +4 → " + next + "）。");
            }
            return 1;
        }

        if (verb.equals("escort")) {
            if(m.hasUUID("escortOwner") && l.getGameTime()<m.getLong("escortUntil")){
                Campaign.msg(p,"这位非凡者已有护航合约。");
                return 0;
            }
            if (aff <= -25) {
                Campaign.msg(p, "「" + m.getString("name") + "」冷哼一声，拒绝受你雇佣。");
                return 0;
            }
            Folk entity=liveWanderer(l,id);
            if(entity==null || entity.distanceToSqr(p)>12*12 || Sparring.busy(entity)){
                Campaign.msg(p,"请靠近这位非凡者，等对方空闲时再商谈护航。");
                return 0;
            }
            int fee=escortPrice(mTier);
            if (!Campaign.pay(p,h,fee)) return 0;
            m.putUUID("escortOwner",p.getUUID());
            m.putLong("escortUntil",l.getGameTime()+ESCORT_TICKS);
            m.putFloat("escortHealth",entity.getHealth());
            bindEscort(entity,p.getUUID(),m.getLong("escortUntil"));
            data.setDirty();
            adjustAffection(l, p.getUUID(), id, 5);
            camp.setDirty();
            l.playSound(null, p.blockPosition(), SoundEvents.VILLAGER_YES, SoundSource.PLAYERS, 0.9f, 1.1f);
            Campaign.msg(p,"已雇佣「"+m.getString("name")+"」护航 "+ESCORT_MINUTES+" 分钟，支付 "+fee+" 银，好感+5。");
            openConversation(p,entity,m,"profile");
            return 1;
        }

        if (verb.equals("mentor")) {
            if (!p.isCreative() && aff < 15) {
                Campaign.msg(p, "请先将与「" + m.getString("name") + "」的综合好感提升至 ≥ 15 再请教灵性秘诀。");
                return 0;
            }
            String mKey = "wmentor:" + id + ":" + today;
            if (h.getBoolean(mKey)) {
                Campaign.msg(p, "今日已向「" + m.getString("name") + "」请教过论道，明日再来吧。");
                return 0;
            }
            if (!Campaign.pay(p, h, 50)) return 0;
            h.putBoolean(mKey, true);
            h.putInt("spiritCur", Arcana.maxSpirit(h));
            p.giveExperiencePoints(18);
            adjustAffection(l, p.getUUID(), id, 4);
            camp.setDirty();
            ArcanaVfx.runeCircle(l, p.position(), 2.0, 6, Arcana.PATHS[pathIdx].color());
            Campaign.msg(p, "✦ 与「" + m.getString("name") + "」论道印证！经验 +18、灵能完全充盈、好感 +4！");
            return 1;
        }

        if (verb.equals("giftitem")) {
            ItemStack gift = findMaritimeGift(p);
            if (gift.isEmpty()) {
                Campaign.msg(p, "背包中没有可赠予的大航海特色酒饮、帽饰或航海物件。");
                return 0;
            }
            HarborStyle wStyle = HarborStyle.values()[Math.clamp(m.getInt("style"), 0, HarborStyle.values().length - 1)];
            int gain = MaritimeItems.giftAffectionValue(gift, wStyle);
            String gName = gift.getHoverName().getString();
            if (!p.isCreative()) gift.shrink(1);
            int next = adjustAffection(l, p.getUUID(), id, gain);
            MainQuest.onMysticInteract(l, p.getUUID());
            camp.setDirty();
            l.playSound(null, p.blockPosition(), SoundEvents.VILLAGER_YES, SoundSource.PLAYERS, 0.9f, 1.15f);
            Campaign.msg(p, "「" + m.getString("name") + "」珍重收下「" + gName + "」！好感度 +" + gain + " → " + next + "（" + affectionLabel(next) + "）。");
            return 1;
        }

        if (verb.equals("gift")) {
            String giftKey = "wgift:" + id + ":" + today;
            if (h.getInt(giftKey) >= 2) {
                Campaign.msg(p, "今日已向「" + m.getString("name") + "」赠礼两次，改日再叙。");
                return 0;
            }
            if (!Campaign.pay(p, h, 30)) return 0;
            h.putInt(giftKey, h.getInt(giftKey) + 1);
            int next = adjustAffection(l, p.getUUID(), id, 10);
            MainQuest.onMysticInteract(l, p.getUUID());
            camp.setDirty();
            Campaign.msg(p, "「" + m.getString("name") + "」欣然收下厚礼！好感度 → " + next + "（" + affectionLabel(next) + "）。");
            return 1;
        }

        if (verb.equals("buy") && a.length >= 4) {
            int slot = Integer.parseInt(a[3]);
            String limKey = "wbuy:" + id + ":" + today + ":" + slot;
            if (h.getInt(limKey) >= 2) {
                Campaign.msg(p, "今日向该游历者采购的此物已达上限。");
                return 0;
            }
            double disc = aff >= 30 ? 0.85 : 1.0;
            if (slot == 0) {
                if (!Campaign.pay(p, h, (int) Math.round(65 * disc))) return 0;
                ItemStack st = new ItemStack(Arcana.PATHS[pathIdx].material().get(), 1);
                String purchased=st.getHoverName().getString();
                if (!p.addItem(st)) p.drop(st, false);
                h.putInt(limKey, h.getInt(limKey) + 1);
                adjustAffection(l, p.getUUID(), id, 3);
                camp.setDirty();
                Campaign.msg(p, "已向「" + m.getString("name") + "」购得「" + purchased + "」（好感+3）。");
                return 1;
            } else if (slot == 1) {
                var offers = OccultItems.branchOffers();
                if (offers.isEmpty()) return 0;
                var pick = offers.get(Math.floorMod((int) (m.getLong("seed") + today), offers.size()));
                if (!Campaign.pay(p, h, (int) Math.round(pick.silver() * disc))) return 0;
                ItemStack st = new ItemStack(pick.item().get(), 1);
                String purchased=st.getHoverName().getString();
                if (!p.addItem(st)) p.drop(st, false);
                h.putInt(limKey, h.getInt(limKey) + 1);
                adjustAffection(l, p.getUUID(), id, 3);
                camp.setDirty();
                Campaign.msg(p, "已向「" + m.getString("name") + "」购得「" + purchased + "」（好感+3）。");
                return 1;
            } else if (slot == 2) {
                int fPrice = (int) Math.round((mTier >= 2 ? 420 : 200) * disc);
                if (!Campaign.pay(p, h, fPrice)) return 0;
                ItemStack st = OccultItems.formulaStack(pathIdx, mTier);
                String purchased=st.getHoverName().getString();
                if (!p.addItem(st)) p.drop(st, false);
                h.putInt(limKey, h.getInt(limKey) + 1);
                adjustAffection(l, p.getUUID(), id, 4);
                camp.setDirty();
                Campaign.msg(p, "已向「" + m.getString("name") + "」购得「" + purchased + "」（好感+4）！");
                return 1;
            }
            return 0;
        }

        if (verb.equals("hire")) {
            if(m.hasUUID("escortOwner") && l.getGameTime()<m.getLong("escortUntil")
                    && !p.getUUID().equals(m.getUUID("escortOwner"))){
                Campaign.msg(p,"这位非凡者正受雇替别人护航。");
                return 0;
            }
            int hireFee=hirePrice(mTier,aff);
            int reqRep = Reputation.mysticRequirement(mTier,aff);
            if (aff <= -30) {
                Campaign.msg(p, "「" + m.getString("name") + "」对你心怀芥蒂（好感 " + aff + "），拒绝效力。");
                return 0;
            }
            if (!p.isCreative() && h.getInt("rep") < reqRep) {
                Campaign.msg(p, "声望不足（招揽需名望 ≥ " + reqRep + "；好感达 60 可降低门槛）。");
                return 0;
            }
            if (Campaign.mysticCount(h) >= Campaign.mysticCap(h)) {
                Campaign.msg(p, "非凡者随从上限已满（" + Campaign.mysticCount(h) + "/" + Campaign.mysticCap(h) + "），提升声望可扩容至 10 名。");
                return 0;
            }
            if (!Campaign.pay(p, h, hireFee)) return 0;
            HarborStyle st = HarborStyle.values()[Math.clamp(m.getInt("style"), 0, HarborStyle.values().length - 1)];
            String name = m.getString("name");
            Folk visible=liveWanderer(l,id);
            Folk equipped=visible!=null?visible:createWanderer(l,data,m,null,p.blockPosition());
            var unit=Campaign.createMysticUnit(l,st,name,pathIdx,mTier,m.getInt("branch"),
                "游历招揽 · "+m.getString("siteName"),m.getLong("seed"));
            CompanionLoadout.captureNative(l,unit,equipped);
            var spirit=equipped.getPersistentData();
            for(String key:List.of("mysticReserve","mysticReserveCap","mysticReservePath","mysticReserveHit","spiritCur","arcanaCd","arcanaCd2")){
                if(spirit.contains(key))unit.put(key,spirit.get(key).copy());
            }
            unit.putInt("hp",Math.clamp(Math.round(100*equipped.getHealth()/equipped.getMaxHealth()),1,100));
            unit.putInt("combatStyle",equipped.combatStyle);
            for(String k:Arcana.STAT_KEYS)unit.putInt("st_"+k,Arcana.unitStat(m,k));
            unit.putString("wandererId",id);
            unit.putInt("affection",Math.clamp(aff+10,-100,100));
            if(aff>=60)unit.putInt("loyalty",100);
            Campaign.roster(h).add(unit);
            MainQuest.onHire(l,p.getUUID());
            camp.setDirty();
            data.roster().remove(m);
            data.setDirty();
            if(visible!=null)visible.discard();
            l.playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,0.9f,1.15f);
            Campaign.msg(p,"✦ 游历非凡者「"+name+"」带着自己的装备加入战团。可在随从档案中调整配装。");
            camp.unit(p,unit.getLong("id"));
            return 1;
        }
        return 0;
    }
}
