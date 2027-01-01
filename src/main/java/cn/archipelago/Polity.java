package cn.archipelago;

import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.saveddata.SavedData;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.MarketMath.*;

/** Strategic state belongs to the save. Simulation reads the atlas and ledgers only. */
final class Polity extends SavedData {
    static final List<HarborStyle> NATIONS = Arrays.stream(HarborStyle.values()).filter(n -> n != WILD).toList();
    static final int FLEETS_PER_NATION = 5;
    private static final String SAVE_NAME = "archipelago_polity";
    private static final Factory<Polity> FACTORY = new Factory<>(Polity::new, (tag, lookup) -> new Polity(tag));
    private static final int MOVE_INTERVAL = 1200, COUNCIL_INTERVAL = 6000;

    enum Stance {
        EXPANSION("扩张夺点"), TRADE_BOOM("兴商护航"), MILITARY_BUILDUP("扩军造舰"), AUSTERITY("休养生息");
        final String label;
        Stance(String label) { this.label = label; }
    }
    enum Office {
        RULER, ADMIRAL, MARSHAL, TREASURER, COMMODORE, CHANCELLOR, GUILDMASTER, INQUISITOR,
        WARLORD_1, WARLORD_2, WARLORD_3, WARLORD_4, WARLORD_5
    }
    static final String[] PIRATE_CODES = {
        "《黑湾分赃均等法》", "《自由港休战令》", "《黑旗私掠悬赏令》", "《弱肉强食约》"
    };
    static int fleetsFor(HarborStyle n) { return n == CORSAIR ? 6 : n == ASTRAL ? 1 : FLEETS_PER_NATION; }
    enum Personality {
        AGGRESSIVE("强势"), MERCANTILE("重商"), DEFENSIVE("持重"), OPPORTUNISTIC("善察时机");
        final String label;
        Personality(String label) { this.label = label; }
    }
    enum OfficerStatus { AT_COURT, AT_SEA, RECOVERING }
    enum Mission {
        PATROL("巡防"), TRADE_ESCORT("护航"), BLOCKADE("封锁"), ASSAULT("夺点"), RESUPPLY("补给"),
        ARCANE_SURVEY("秘仪探索"), PIRATE_RAID("劫掠码头"), ANTI_PIRATE("清剿海盗");
        final String label;
        Mission(String label) { this.label = label; }
    }
    enum FleetStatus { ACTIVE, REBUILDING, ENGAGED }

    /** 2.0.0 Five-tier faction Mystic hierarchy: bottom-up promotion when superiors fall in battle. */
    enum MysticRank {
        WARRIOR(1, "非凡战士"),
        CAPTAIN(2, "舰长/陆战指挥"),
        COMMANDER(3, "领主/舰队指挥"),
        CABINET(4, "内阁/海盗将军"),
        RULER(5, "势力领袖");
        final int level;
        final String label;
        MysticRank(int level, String label) { this.level = level; this.label = label; }
    }

    /** Unique persistent Mystic tracked in the numerical world and projected onto ships/cities when observed. */
    static final class MysticEntry {
        final String id;
        final HarborStyle nation;
        String name;
        int path, mysticTier;
        int leadership, seamanship, martial, commerce;
        MysticRank rank;
        String assignment; // "office:<officerId>", "ship:<fleetId>:<slot>", "site:<siteKey>", "reserve"
        int ageDays, lifespan;
        long recoverUntil;
        String previousAssignment = "";

        MysticEntry(String id, HarborStyle nation, String name, int path, int mysticTier,
                    int leadership, int seamanship, int martial, int commerce,
                    MysticRank rank, String assignment, int ageDays, int lifespan) {
            this.id = id; this.nation = nation; this.name = name;
            this.path = path; this.mysticTier = Math.clamp(mysticTier, 1, 3);
            this.leadership = leadership; this.seamanship = seamanship;
            this.martial = martial; this.commerce = commerce;
            this.rank = rank; this.assignment = assignment == null ? "reserve" : assignment;
            this.ageDays = ageDays; this.lifespan = Math.max(18, lifespan);
        }

        MysticEntry(CompoundTag t, HarborStyle nation) {
            this(t.getString("id"), nation, t.getString("name"), t.getInt("path"), t.getInt("mysticTier"),
                t.getInt("leadership"), t.getInt("seamanship"), t.getInt("martial"), t.getInt("commerce"),
                readEnum(MysticRank.class, t.getString("rank"), MysticRank.WARRIOR),
                t.getString("assignment"), t.getInt("ageDays"), t.getInt("lifespan"));
            recoverUntil = t.getLong("recoverUntil");
            previousAssignment = t.getString("previousAssignment");
        }

        boolean recovering() {
            return assignment.startsWith("recover:");
        }

        int powerScore() {
            return mysticTier * 36 + leadership * 2 + martial * 2 + seamanship + commerce / 2;
        }

        CompoundTag save() {
            var t = new CompoundTag();
            t.putString("id", id);
            t.putString("nation", nation.getSerializedName());
            t.putString("name", name);
            t.putInt("path", path);
            t.putInt("mysticTier", mysticTier);
            t.putInt("leadership", leadership);
            t.putInt("seamanship", seamanship);
            t.putInt("martial", martial);
            t.putInt("commerce", commerce);
            t.putString("rank", rank.name());
            t.putString("assignment", assignment);
            if (recoverUntil > 0) t.putLong("recoverUntil", recoverUntil);
            if (!previousAssignment.isEmpty()) t.putString("previousAssignment", previousAssignment);
            t.putInt("ageDays", ageDays);
            t.putInt("lifespan", lifespan);
            return t;
        }
    }

    /** 2.0.0 Per-faction Fog-of-War intelligence record about another faction (no omniscient global peeking!). */
    static final class IntelEntry {
        int estStrength, estShips, confidence;
        long lastSeenTick;

        IntelEntry(int estStrength, int estShips, int confidence, long lastSeenTick) {
            this.estStrength = estStrength;
            this.estShips = estShips;
            this.confidence = Math.clamp(confidence, 0, 100);
            this.lastSeenTick = lastSeenTick;
        }

        IntelEntry(CompoundTag t) {
            this(t.getInt("estStr"), t.getInt("estShips"), t.getInt("conf"), t.getLong("seen"));
        }

        CompoundTag save() {
            var t = new CompoundTag();
            t.putInt("estStr", estStrength);
            t.putInt("estShips", estShips);
            t.putInt("conf", confidence);
            t.putLong("seen", lastSeenTick);
            return t;
        }
    }

    /** 2.0.0 Regime-dependent interregnum duration (ticks) before strongest Cabinet Officer ascends to Ruler. */
    static long interregnumDuration(HarborStyle n) {
        if (n == null || n == WILD || !hasRuler(n)) return 0L;
        return switch (n) {
            case CORSAIR -> 36_000L; // 1.5 days: ruthless trial-by-strength among the 5 Pirate Warlords
            case SAKURA, SOUTHERN, SAFFRON -> 48_000L; // 2 days: court coronation / dynastic succession
            case ASTRAL -> 60_000L; // 2.5 days: Grand Conclave divination ritual
            default -> 72_000L; // 3 days: council/moot election (FOUNDRY, WINDMILL, LAGOON, NORTHERN)
        };
    }

    static boolean canConquerCities(HarborStyle n) {
        // 2.0.0 Only the 7 major mainstream nations conquer & annex cities; NEUTRAL/ASTRAL never do, CORSAIR only plunders docks!
        return n != null && n != WILD && doctrine(n).mainstream();
    }

    record Doctrine(boolean mainstream, boolean hasRuler, String regime, String traitSummary,
                    List<Office> cabinet, Map<Office, String> titles) {
        Doctrine {
            cabinet = List.copyOf(cabinet);
            titles = Map.copyOf(titles);
        }
        String title(Office office) { return titles.getOrDefault(office, office.name()); }
        int seatCount() { return cabinet.size(); }
    }

    private static Doctrine doc(boolean mainstream, boolean hasRuler, String regime, String trait, Object... pairs) {
        var seats = new ArrayList<Office>();
        var map = new EnumMap<Office, String>(Office.class);
        for (int i = 0; i < pairs.length; i += 2) {
            Office o = (Office) pairs[i];
            seats.add(o);
            map.put(o, (String) pairs[i + 1]);
        }
        return new Doctrine(mainstream, hasRuler, regime, trait, seats, map);
    }

    private static final Map<HarborStyle, Doctrine> DOCTRINES = Map.of(
        CORSAIR, doc(false, true, "海盗王廷与五大海盗将军（无内阁）",
            "无正式内阁；海盗王制定《黑湾海盗法典》并坐镇黑湾主力，五位非凡海盗将军各统独立舰队四海劫掠，偶发内部火并",
            Office.RULER, "海盗王",
            Office.WARLORD_1, "黑湾海盗将军", Office.WARLORD_2, "东海海盗将军",
            Office.WARLORD_3, "赤礁海盗将军", Office.WARLORD_4, "迷雾海盗将军", Office.WARLORD_5, "南洋海盗将军"),
        NEUTRAL, doc(false, false, "自由商港六董仲裁共和（6席）",
            "独立商港共和·永不主动宣战；享交易所手续费分红与免税价差，国际仲裁所提供全群岛8折停战调停",
            Office.RULER, "轮值大执政", Office.ADMIRAL, "港务护航总监", Office.MARSHAL, "城防雇佣司令",
            Office.TREASURER, "交易所首席董事", Office.COMMODORE, "远洋商队督办", Office.GUILDMASTER, "国际商会仲裁长"),
        ASTRAL, doc(false, true, "三圣环隐世秘仪议会（4席）",
            "独立隐世修会·绝不向外占岛；全员高阶非凡，主动巡海压制渊潮邪教仪式效率+50%，独占高阶秘材",
            Office.RULER, "观星大祭司", Office.ADMIRAL, "潮汐司铎",
            Office.INQUISITOR, "秘仪裁决官", Office.TREASURER, "星库掌司"),
        SAKURA, doc(true, true, "天朝六部水师府制（6席）",
            "主力舰队编制上限+1（最多9艘）；内阁首辅稳定城港税收、船坞库存与商号红利+15%",
            Office.RULER, "主君", Office.CHANCELLOR, "内阁首辅", Office.ADMIRAL, "水师提督",
            Office.MARSHAL, "兵马元帅", Office.TREASURER, "户部尚书", Office.COMMODORE, "海运督办"),
        FOUNDRY, doc(true, true, "蒸汽工业七人理事会（7席）",
            "造舰银币与物资成本-20%；七席工业理事加速火炮/钢材船坞产线，军工财报反哺+35%",
            Office.RULER, "总工理事长", Office.CHANCELLOR, "工业总规划师", Office.ADMIRAL, "铁甲舰队提督",
            Office.MARSHAL, "重炮司令", Office.TREASURER, "冶炼总司", Office.COMMODORE, "蒸汽航运督办",
            Office.GUILDMASTER, "军工行会总监"),
        NORTHERN, doc(true, true, "北境铁血战王议会（4席）",
            "精干军政府·动员极快；陆军征召+30%，本国城港与资源岛守军防御战力+20%",
            Office.RULER, "铁王", Office.ADMIRAL, "冰海提督", Office.MARSHAL, "铁盾元帅", Office.TREASURER, "矿税大臣"),
        WINDMILL, doc(true, true, "联省大议会航海公国（5席）",
            "商路护航收入+25%，舰队航速+12%，联省议长强化帆布织造与东洋商贸配额",
            Office.RULER, "大公", Office.GUILDMASTER, "联省商会议长", Office.ADMIRAL, "巡洋提督",
            Office.TREASURER, "商贸财政官", Office.COMMODORE, "东洋督办"),
        SOUTHERN, doc(true, true, "海洋骑士王廷（5席）",
            "夺岛与攻城的进攻战力+15%；王廷均衡海陆扩张与庄园航运贸易",
            Office.RULER, "国王", Office.ADMIRAL, "王家海军提督", Office.MARSHAL, "骑士团元帅",
            Office.TREASURER, "庄园财政官", Office.COMMODORE, "南海督办"),
        SAFFRON, doc(true, true, "苏丹金帆枢密院（6席）",
            "大维齐尔掌管金库生息3%（最高260银/周期），香料与票号商路红利冠绝群岛",
            Office.RULER, "苏丹", Office.CHANCELLOR, "大维齐尔", Office.ADMIRAL, "金帆提督",
            Office.MARSHAL, "沙骑统领", Office.TREASURER, "票号大掌柜", Office.COMMODORE, "香路总督"),
        LAGOON, doc(true, true, "群岛大酋长联席（4席）",
            "松散部族同盟；所属资源岛税收、物资与兵源+30%，舰队整补物资消耗-25%",
            Office.RULER, "大酋长", Office.ADMIRAL, "迅潮统领", Office.MARSHAL, "林海护卫长", Office.TREASURER, "渔粮司库"));

    static Doctrine doctrine(HarborStyle n) { return DOCTRINES.get(n); }
    static boolean hasRuler(HarborStyle n) { return n != null && n != WILD && doctrine(n).hasRuler(); }
    static String regime(HarborStyle n) { return doctrine(n).regime(); }
    static boolean canControl(HarborStyle n, Site site) {
        return n != ASTRAL || site.capital() && site.style() == ASTRAL;
    }
    static double garrisonPower(HarborStyle n, double power) { return n == NORTHERN ? power * 1.20 : power; }

    private static int scale(int value, int percent) { return (int) Math.round(value * percent / 100.0); }

    private record Founding(int treasury, int supplies, int army, int reserve, String... fleets) {}
    private static Founding founding(HarborStyle nation) {
        return switch (nation) {
            case SOUTHERN -> new Founding(5400, 950, 320, 2, "瓦伦王家舰队", "南海巡洋队", "葡园护航队");
            case NORTHERN -> new Founding(5000, 1050, 380, 2, "诺斯铁盾舰队", "峡湾巡洋队", "北境守峡队");
            case SAKURA -> new Founding(6000, 1150, 360, 2, "定海主舰队", "明州巡洋分队", "东洋护航队");
            case SAFFRON -> new Founding(6400, 880, 280, 2, "萨法尔王家舰队", "金帆巡洋队", "香路护航队");
            case LAGOON -> new Founding(4800, 1000, 260, 2, "南洋联合舰队", "椰林迅潮队", "南珠护航队");
            case FOUNDRY -> new Founding(5800, 1100, 350, 2, "铁炉主力舰队", "蒸汽破袭队", "重钢护航队");
            case WINDMILL -> new Founding(6600, 920, 270, 2, "泽兰公国舰队", "低地巡洋队", "联省商路队");
            case NEUTRAL -> new Founding(7500, 850, 200, 1, "自由港务舰队", "商盟护航队", "远洋商路队");
            case CORSAIR -> new Founding(3400, 680, 240, 1, "海盗王本队", "黑湾破袭舰队", "东海掠击舰队", "赤礁劫掠舰队", "迷雾私掠舰队", "南洋海盗舰队");
            case ASTRAL -> new Founding(4500, 760, 210, 1, "天驱护卫舰队");
            case WILD -> throw new IllegalArgumentException("WILD has no polity");
        };
    }

    static final class Ledger {
        int treasury, supplies, army, reserveShips;
        int defenseReportShipRemainder, islandRecruitRemainder, reserveShipProgress;
        Stance stance = Stance.TRADE_BOOM;
        long lastMoveTick = -1, lastPlanTick = -1;
        boolean leaderVacant;
        long interregnumUntil;

        Ledger(Founding start) {
            treasury = start.treasury;
            supplies = start.supplies;
            army = start.army;
            reserveShips = start.reserve;
        }

        Ledger(CompoundTag t) {
            change(t.getInt("treasury"), t.getInt("supplies"), t.getInt("army"), t.getInt("reserveShips"));
            stance = readEnum(Stance.class, t.getString("stance"), Stance.TRADE_BOOM);
            lastMoveTick = t.getLong("lastMoveTick");
            lastPlanTick = t.getLong("lastPlanTick");
            defenseReportShipRemainder = Math.clamp(t.getInt("defenseReportShipRemainder"), 0, 99);
            islandRecruitRemainder = Math.clamp(t.getInt("islandRecruitRemainder"), 0, 9);
            reserveShipProgress = Math.clamp(t.getInt("reserveShipProgress"), 0, 99);
            leaderVacant = t.getBoolean("leaderVacant");
            interregnumUntil = t.getLong("interregnumUntil");
        }

        void change(int silver, int goods, int soldiers, int ships) {
            treasury = Math.clamp((long) treasury + silver, 0, 500_000);
            supplies = Math.clamp((long) supplies + goods, 0, 50_000);
            army = Math.clamp((long) army + soldiers, 0, 5_000);
            reserveShips = Math.clamp((long) reserveShips + ships, 0, 24);
        }

        CompoundTag save() {
            var t = new CompoundTag();
            t.putInt("treasury", treasury);
            t.putInt("supplies", supplies);
            t.putInt("army", army);
            t.putInt("reserveShips", reserveShips);
            t.putString("stance", stance.name());
            t.putLong("lastMoveTick", lastMoveTick);
            t.putLong("lastPlanTick", lastPlanTick);
            t.putInt("defenseReportShipRemainder", defenseReportShipRemainder);
            t.putInt("islandRecruitRemainder", islandRecruitRemainder);
            t.putInt("reserveShipProgress", reserveShipProgress);
            t.putBoolean("leaderVacant", leaderVacant);
            t.putLong("interregnumUntil", interregnumUntil);
            return t;
        }
    }

    static final class Officer {
        final String id, fleetId;
        final HarborStyle nation;
        final Office office;
        Personality personality;
        int command, stewardship, loyalty;
        int mysticPath, mysticTier;
        String title, name, locationSite, mysticId;
        OfficerStatus status;
        long injuredUntil;

        Officer(CompoundTag t, HarborStyle nation, Office office) {
            this.nation = nation;
            this.office = office;
            id = officerId(nation, office);
            title = t.getString("title");
            name = t.getString("name");
            personality = readEnum(Personality.class, t.getString("personality"), Personality.DEFENSIVE);
            command = Math.clamp(t.getInt("command"), 40, 95);
            stewardship = Math.clamp(t.getInt("stewardship"), 40, 95);
            loyalty = Math.clamp(t.getInt("loyalty"), 60, 100);
            mysticPath = t.contains("mysticPath") ? t.getInt("mysticPath") : -1;
            mysticTier = Math.clamp(t.getInt("mysticTier"), 0, 3);
            locationSite = t.getString("locationSite");
            fleetId = t.getString("fleetId");
            mysticId = t.getString("mysticId");
            status = readEnum(OfficerStatus.class, t.getString("status"), OfficerStatus.AT_COURT);
            injuredUntil = t.getLong("injuredUntil");
        }

        int powerScore() {
            return mysticTier * 40 + command + stewardship / 2;
        }

        CompoundTag save() {
            var t = new CompoundTag();
            t.putString("id", id);
            t.putString("nation", nation.getSerializedName());
            t.putString("office", office.name());
            t.putString("title", title);
            t.putString("name", name);
            t.putString("personality", personality.name());
            t.putInt("command", command);
            t.putInt("stewardship", stewardship);
            t.putInt("loyalty", loyalty);
            t.putInt("mysticPath", mysticPath);
            t.putInt("mysticTier", mysticTier);
            t.putString("locationSite", locationSite);
            t.putString("fleetId", fleetId);
            t.putString("mysticId", mysticId);
            t.putString("status", status.name());
            if (injuredUntil > 0L) t.putLong("injuredUntil", injuredUntil);
            return t;
        }
    }

    static final class Fleet {
        final int index;
        final String id, name, commanderId;
        final HarborStyle nation;
        int maxShips;
        final boolean hasFlagship;
        Mission mission;
        FleetStatus status;
        int ships, troops, strength;
        int resupplyHullRemainder;
        double x, z, targetX, targetZ;
        String homeSite, targetSite;
        long playerOrderUntil;

        Fleet(CompoundTag t, HarborStyle nation, int index) {
            this.nation = nation;
            this.index = index;
            id = fleetId(nation, index);
            String savedName = t.getString("name");
            name = switch (savedName) {
                case "兄弟会破袭队" -> nation == CORSAIR && index < 3 ? founding(nation).fleets[index] : savedName;
                case "灯塔护卫舰队", "观象巡航队" -> nation == ASTRAL && index < founding(nation).fleets.length ? founding(nation).fleets[index] : savedName;
                default -> savedName;
            };
            commanderId = t.getString("commanderId");
            mission = readEnum(Mission.class, t.getString("mission"), Mission.PATROL);
            status = readEnum(FleetStatus.class, t.getString("status"), FleetStatus.ACTIVE);
            maxShips = Math.clamp(t.getInt("maxShips"), 4, 10);
            ships = Math.clamp(t.getInt("ships"), 0, maxShips);
            troops = Math.clamp(t.getInt("troops"), 0, 180);
            strength = Math.clamp(t.getInt("strength"), 0, 100);
            resupplyHullRemainder = t.contains("resupplyHullRemainder")
                ? Math.clamp(t.getInt("resupplyHullRemainder"), 0, 4) : nation == CORSAIR ? 4 : 0;
            x = t.getDouble("x");
            z = t.getDouble("z");
            targetX = t.getDouble("targetX");
            targetZ = t.getDouble("targetZ");
            homeSite = t.getString("homeSite");
            targetSite = t.getString("targetSite");
            playerOrderUntil = t.getLong("playerOrderUntil");
            hasFlagship = index == 0;
        }

        CompoundTag save() {
            var t = new CompoundTag();
            t.putString("id", id);
            t.putString("nation", nation.getSerializedName());
            t.putString("name", name);
            t.putString("commanderId", commanderId);
            t.putString("mission", mission.name());
            t.putString("status", status.name());
            t.putInt("ships", ships);
            t.putInt("maxShips", maxShips);
            t.putInt("troops", troops);
            t.putInt("strength", strength);
            t.putInt("resupplyHullRemainder", resupplyHullRemainder);
            t.putDouble("x", x);
            t.putDouble("z", z);
            t.putDouble("targetX", targetX);
            t.putDouble("targetZ", targetZ);
            t.putString("homeSite", homeSite);
            t.putString("targetSite", targetSite);
            if (playerOrderUntil > 0L) t.putLong("playerOrderUntil", playerOrderUntil);
            t.putBoolean("hasFlagship", hasFlagship);
            return t;
        }

        void suffer(int hulls, int marines, int damage) {
            ships = Math.max(0, ships - hulls);
            troops = Math.max(0, troops - marines);
            strength = Math.max(0, strength - damage);
        }

        boolean depleted() { return ships < 2 || strength < 35; }
    }

    /** 2.3.0 Numerical-world macro merchant trade voyage (multi-port cross-faction routes: NEUTRAL guild short/long haul + ASTRAL exclusive capital runs). */
    static final class TradeVoyage {
        final String id;
        HarborStyle nation;
        String name, originSite, destSite, nextDestSite;
        final List<String> routeStops = new ArrayList<>();
        int routeIdx, routeTier; // 0=short-haul NEUTRAL small/med, 1=long-haul cross-faction NEUTRAL med/large, 2=ASTRAL exclusive
        double x, z, targetX, targetZ;
        int goodId, cargoQty, cargoValue;
        boolean docked;
        long dockUntil;

        TradeVoyage(CompoundTag t) {
            id = t.getString("id");
            nation = HarborStyle.CODEC.byName(t.getString("nation"), NEUTRAL);
            name = t.getString("name");
            originSite = t.getString("originSite");
            destSite = t.getString("destSite");
            nextDestSite = t.getString("nextDestSite");
            routeTier = t.getInt("routeTier");
            routeIdx = t.getInt("routeIdx");
            var stops = t.getList("routeStops", Tag.TAG_STRING);
            for (int i = 0; i < stops.size(); i++) routeStops.add(stops.getString(i));
            x = t.getDouble("x");
            z = t.getDouble("z");
            targetX = t.getDouble("targetX");
            targetZ = t.getDouble("targetZ");
            goodId = Math.clamp(t.getInt("goodId"), 0, MarketMath.GOODS.length - 1);
            cargoQty = Math.max(4, t.getInt("cargoQty"));
            cargoValue = Math.max(80, t.getInt("cargoValue"));
            docked = t.getBoolean("docked");
            if(!routeStops.isEmpty()){
                routeIdx=Math.floorMod(routeIdx,routeStops.size());
                int previous=Math.floorMod(routeIdx-1,routeStops.size());
                if(docked && !originSite.equals(routeStops.get(routeIdx)) && originSite.equals(routeStops.get(previous)))
                    routeIdx=previous;
            }
            dockUntil = t.getLong("dockUntil");
        }

        CompoundTag save() {
            var t = new CompoundTag();
            t.putString("id", id);
            t.putString("nation", nation.getSerializedName());
            t.putString("name", name);
            t.putString("originSite", originSite);
            t.putString("destSite", destSite);
            t.putString("nextDestSite", nextDestSite);
            t.putInt("routeTier", routeTier);
            t.putInt("routeIdx", routeIdx);
            var stops = new ListTag();
            for (var s : routeStops) stops.add(StringTag.valueOf(s));
            t.put("routeStops", stops);
            t.putDouble("x", x);
            t.putDouble("z", z);
            t.putDouble("targetX", targetX);
            t.putDouble("targetZ", targetZ);
            t.putInt("goodId", goodId);
            t.putInt("cargoQty", cargoQty);
            t.putInt("cargoValue", cargoValue);
            t.putBoolean("docked", docked);
            t.putLong("dockUntil", dockUntil);
            return t;
        }
    }

    static final double OBSERVE_RANGE = 360.0;
    static final long MERCHANT_DAY_STAY_TICKS = 12_000L; // ~1 full Minecraft daytime at port for loading/passenger boarding

    private final Map<HarborStyle, Ledger> ledgers = new EnumMap<>(HarborStyle.class);
    private final Map<String, Officer> officers = new LinkedHashMap<>();
    private final Map<String, Fleet> fleets = new LinkedHashMap<>();
    private final Map<String, MysticEntry> mysticRoster = new LinkedHashMap<>();

    int[] relicRankPopulation(boolean astral){
        int[] counts=new int[3];
        for(var mystic:mysticRoster.values()){
            if((mystic.nation==ASTRAL)==astral)counts[mystic.mysticTier-1]++;
        }
        return counts;
    }
    private final Map<String, TradeVoyage> voyages = new LinkedHashMap<>();
    private final Map<HarborStyle, EnumMap<HarborStyle, IntelEntry>> intelMap = new EnumMap<>(HarborStyle.class);
    private final CompoundTag pirateThreat;
    int pirateCodeIdx;
    boolean playerPirateCodeLocked;
    long mysticSerial;
    private boolean initialized;

    private Polity() { this(new CompoundTag()); }

    private Polity(CompoundTag root) {
        var nations = root.getCompound("nations");
        for (var n : NATIONS) {
            String key = n.getSerializedName();
            if (nations.contains(key, Tag.TAG_COMPOUND)) ledgers.put(n, new Ledger(nations.getCompound(key)));
        }
        for (var entry : root.getList("officers", Tag.TAG_COMPOUND)) {
            var t = (CompoundTag) entry;
            var n = HarborStyle.CODEC.byName(t.getString("nation"));
            var office = readEnum(Office.class, t.getString("office"), null);
            if (n == null || n == WILD || office == null) continue;
            var officer = new Officer(t, n, office);
            officers.put(officer.id, officer);
        }
        for (var entry : root.getList("fleets", Tag.TAG_COMPOUND)) {
            var t = (CompoundTag) entry;
            var n = HarborStyle.CODEC.byName(t.getString("nation"));
            if (n == null || n == WILD) continue;
            for (int i = 0; i < fleetsFor(n); i++) {
                if (fleetId(n, i).equals(t.getString("id"))) fleets.put(t.getString("id"), new Fleet(t, n, i));
            }
        }
        for (var entry : root.getList("mystics", Tag.TAG_COMPOUND)) {
            var t = (CompoundTag) entry;
            var n = HarborStyle.CODEC.byName(t.getString("nation"));
            if (n == null || n == WILD || t.getString("id").isEmpty()) continue;
            var me = new MysticEntry(t, n);
            mysticRoster.put(me.id, me);
        }
        for (var entry : root.getList("voyages", Tag.TAG_COMPOUND)) {
            var t = (CompoundTag) entry;
            if (t.getString("id").isEmpty()) continue;
            var v = new TradeVoyage(t);
            voyages.put(v.id, v);
        }
        var intelRoot = root.getCompound("intel");
        for (var obs : NATIONS) {
            var obsTag = intelRoot.getCompound(obs.getSerializedName());
            if (obsTag.isEmpty()) continue;
            var map = new EnumMap<HarborStyle, IntelEntry>(HarborStyle.class);
            for (var tgt : NATIONS) {
                String tk = tgt.getSerializedName();
                if (obsTag.contains(tk, Tag.TAG_COMPOUND)) map.put(tgt, new IntelEntry(obsTag.getCompound(tk)));
            }
            if (!map.isEmpty()) intelMap.put(obs, map);
        }
        pirateThreat = root.getCompound("pirateThreat");
        pirateCodeIdx = Math.clamp(root.getInt("pirateCodeIdx"), 0, PIRATE_CODES.length - 1);
        playerPirateCodeLocked = root.getBoolean("playerPirateCodeLocked");
        mysticSerial = root.getLong("mysticSerial");
    }

    @Override public CompoundTag save(CompoundTag root, HolderLookup.Provider lookup) {
        var nations = new CompoundTag();
        ledgers.forEach((n, ledger) -> nations.put(n.getSerializedName(), ledger.save()));
        root.put("nations", nations);
        var staff = new ListTag();
        officers.values().forEach(o -> staff.add(o.save()));
        root.put("officers", staff);
        var navy = new ListTag();
        fleets.values().forEach(f -> navy.add(f.save()));
        root.put("fleets", navy);
        var mystics = new ListTag();
        mysticRoster.values().forEach(m -> mystics.add(m.save()));
        root.put("mystics", mystics);
        var vList = new ListTag();
        voyages.values().forEach(v -> vList.add(v.save()));
        root.put("voyages", vList);
        var intelRoot = new CompoundTag();
        intelMap.forEach((obs, map) -> {
            var ot = new CompoundTag();
            map.forEach((tgt, ie) -> ot.put(tgt.getSerializedName(), ie.save()));
            intelRoot.put(obs.getSerializedName(), ot);
        });
        root.put("intel", intelRoot);
        root.put("pirateThreat", pirateThreat.copy());
        root.putInt("pirateCodeIdx", pirateCodeIdx);
        root.putBoolean("playerPirateCodeLocked", playerPirateCodeLocked);
        root.putLong("mysticSerial", mysticSerial);
        return root;
    }

    String pirateCode() { return PIRATE_CODES[Math.clamp(pirateCodeIdx, 0, PIRATE_CODES.length - 1)]; }

    static Polity get(ServerLevel level) {
        var data = level.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
        if (!data.initialized) data.initialize(level);
        return data;
    }

    static void rulerAppointed(ServerLevel level, HarborStyle nation, String name) {
        if (!hasRuler(nation)) return;
        var data = get(level);
        data.ruler(nation).name = name;
        data.setDirty();
    }

    private void initialize(ServerLevel level) {
        var chart = WorldChart.of(level.getSeed());
        var realms = Realms.get(level);
        for (var home : chart.capitals) {
            var n = home.style();
            var start = founding(n);
            if (ledgers.putIfAbsent(n, new Ledger(start)) == null) setDirty();
            var doc = doctrine(n);
            for (var office : doc.cabinet()) {
                String id = officerId(n, office);
                String title = doc.title(office);
                var existing = officers.get(id);
                if (existing != null) {
                    if (!title.equals(existing.title)) {
                        existing.title = title;
                        setDirty();
                    }
                    continue;
                }
                long seed = SeaTerrain.mix(chart.seed, n.ordinal() + 873, office.ordinal());
                var r = new Random(seed);
                var t = new CompoundTag();
                t.putString("title", title);
                t.putString("name", office == Office.RULER ? realms.ruler(chart.nations.get(n)).name() : Folk.identity(n, seed));
                t.putString("personality", Personality.values()[r.nextInt(4)].name());
                t.putInt("command", n == CORSAIR && office == Office.RULER ? 88 + r.nextInt(8) : 40 + r.nextInt(56));
                t.putInt("stewardship", 40 + r.nextInt(56));
                t.putInt("loyalty", n == CORSAIR && office != Office.RULER ? 60 + r.nextInt(25) : 60 + r.nextInt(41));
                // Pirate King & all 5 Pirate Admirals are powerful Mystics carrying fixed random orthodox paths (NO pirate-only path!)
                if (n == CORSAIR || n == ASTRAL) {
                    t.putInt("mysticPath", Arcana.orthodoxPathFor(n, seed));
                    t.putInt("mysticTier", office == Office.RULER ? 3 : (r.nextInt(3) == 0 ? 3 : 2));
                } else {
                    t.putInt("mysticPath", -1);
                    t.putInt("mysticTier", 0);
                }
                boolean warlordAtSea = n == CORSAIR && office != Office.RULER;
                t.putString("locationSite", warlordAtSea ? "" : home.key());
                t.putString("status", warlordAtSea ? OfficerStatus.AT_SEA.name() : OfficerStatus.AT_COURT.name());
                t.putString("fleetId", n == CORSAIR ? switch (office) {
                    case RULER -> fleetId(n, 0);
                    case WARLORD_1 -> fleetId(n, 1);
                    case WARLORD_2 -> fleetId(n, 2);
                    case WARLORD_3 -> fleetId(n, 3);
                    case WARLORD_4 -> fleetId(n, 4);
                    case WARLORD_5 -> fleetId(n, 5);
                    default -> "";
                } : switch (office) {
                    case ADMIRAL -> fleetId(n, 0);
                    case COMMODORE -> fleetId(n, 1);
                    default -> "";
                });
                officers.put(id, new Officer(t, n, office));
                setDirty();
            }
            // Prune legacy offices not part of this nation's bespoke cabinet/hierarchy
            officers.entrySet().removeIf(e -> e.getValue().nation == n && !doc.cabinet().contains(e.getValue().office));
            int fCount = fleetsFor(n);
            for (int i = 0; i < fCount; i++) {
                String id = fleetId(n, i);
                var existing = fleets.get(id);
                if (existing != null) {
                    if (n == SAKURA && i == 0 && existing.maxShips != 9) {
                        existing.maxShips = 9;
                        existing.ships = Math.min(existing.ships, existing.maxShips);
                        setDirty();
                    } else if (n == ASTRAL && (existing.maxShips != 5 || existing.ships > 5)) {
                        existing.maxShips = 5;
                        existing.ships = Math.min(existing.ships, 5);
                        setDirty();
                    }
                    continue;
                }
                var r = new Random(SeaTerrain.mix(chart.seed, n.ordinal() + 953, i));
                var t = new CompoundTag();
                t.putString("name", i < start.fleets.length ? start.fleets[i] : home.founder().port()
                    + (i == 3 ? "快艇分队" : n == ASTRAL ? "巡海分队" : "破袭分队"));
                String cmdr = n == CORSAIR ? switch (i) {
                    case 0 -> officerId(n, Office.RULER);
                    case 1 -> officerId(n, Office.WARLORD_1);
                    case 2 -> officerId(n, Office.WARLORD_2);
                    case 3 -> officerId(n, Office.WARLORD_3);
                    case 4 -> officerId(n, Office.WARLORD_4);
                    default -> officerId(n, Office.WARLORD_5);
                } : (i == 0 ? officerId(n, Office.ADMIRAL)
                    : (i == 1 && doc.cabinet().contains(Office.COMMODORE) ? officerId(n, Office.COMMODORE) : ""));
                t.putString("commanderId", cmdr);
                boolean pirateKingFleet = n == CORSAIR && i == 0;
                t.putInt("ships", pirateKingFleet ? 6 : n == ASTRAL ? 3 : i == 0 ? 4 + r.nextInt(3) : i == 1 ? 3 + r.nextInt(2)
                    : i == 2 ? 2 + r.nextInt(2) : (n == CORSAIR ? 3 : 2));
                t.putInt("maxShips", (n == SAKURA || n == CORSAIR) && i == 0 ? 9 : n == ASTRAL ? 5 : (n == CORSAIR ? 6 : 8 - i));
                t.putInt("troops", pirateKingFleet ? 105 : i == 0 ? 60 + r.nextInt(31) : i == 1 ? 35 + r.nextInt(21)
                    : i == 2 ? 20 + r.nextInt(16) : (n == CORSAIR ? 32 + r.nextInt(16) : 12 + r.nextInt(9)));
                t.putInt("strength", pirateKingFleet ? 100 : 85 + r.nextInt(16));
                var berth = home.anchorage();
                double startX = berth.x() + i * 18, startZ = berth.z() - i * 18;
                String startTarget = home.key();
                // Disperse the 5 roving Pirate Warlords across distinct archipelago sea sectors from world start!
                if (n == CORSAIR && i >= 1 && !chart.resources.isEmpty()) {
                    var farRes = chart.resources.stream()
                        .filter(s -> !Arcana.isSanctum(s) && Math.hypot(s.x() - home.x(), s.z() - home.z()) >= 750.0)
                        .toList();
                    var pool = farRes.isEmpty() ? chart.resources : farRes;
                    int stride = Math.max(1, pool.size() / 5);
                    var scatterSite = pool.get(Math.floorMod((int) (Math.abs(chart.seed) % pool.size()) + (i - 1) * stride, pool.size()));
                    double ang = (i * 1.256637) + r.nextDouble() * 0.7;
                    startX = scatterSite.dockX() + Math.cos(ang) * 240.0;
                    startZ = scatterSite.landing() + Math.sin(ang) * 240.0;
                    startTarget = scatterSite.key();
                }
                t.putDouble("x", startX);
                t.putDouble("z", startZ);
                t.putString("homeSite", home.key());
                t.putDouble("targetX", startX);
                t.putDouble("targetZ", startZ);
                t.putString("targetSite", startTarget);
                fleets.put(id, new Fleet(t, n, i));
                setDirty();
            }
        }
        ensureMysticHierarchy(level);
        ensureInitialIntel(level);
        initialized = true;
    }

    /** 2.15.28 Upgrades pre-2.15.28 Polity save data: prunes excess Astral fleets, ensures 30 voyages, and deploys Corsair Warlords to sea! */
    int[] migrateTo21528(ServerLevel level) {
        var chart = WorldChart.of(level.getSeed());
        long now = WorldTime.now(level);
        int warlordsDeployed = 0, astralPruned = 0;

        // 1. Prune legacy excess Astral fleets beyond fleetsFor(ASTRAL) == 1 and cap astral:0 at 5 ships
        var it = fleets.entrySet().iterator();
        while (it.hasNext()) {
            var e = it.next();
            var fl = e.getValue();
            if (fl.nation == ASTRAL && fl.index >= fleetsFor(ASTRAL)) {
                it.remove();
                astralPruned++;
            } else if (fl.nation == ASTRAL) {
                fl.maxShips = 5;
                fl.ships = Math.min(fl.ships, 5);
            }
        }

        // 2. Clear expired/stuck RECOVERING officer statuses
        for (var o : officers.values()) {
            if (o.status == OfficerStatus.RECOVERING && o.injuredUntil > 0L && now >= o.injuredUntil) {
                o.injuredUntil = 0L;
                o.status = OfficerStatus.AT_COURT;
            }
        }

        // 3. Realign Corsair Pirate King (Black Bay) & 5 roving Pirate Warlords (at sea, dispersed across archipelago!)
        Site blackBay = chart.capitals.stream().filter(s -> s.style() == CORSAIR).findFirst().orElse(null);
        if (blackBay != null) {
            var corsairLedger = ledger(CORSAIR);
            corsairLedger.leaderVacant = false;
            corsairLedger.interregnumUntil = 0L;
            if (corsairLedger.treasury < 2600) corsairLedger.treasury = 2600;
            if (corsairLedger.supplies < 520) corsairLedger.supplies = 520;
            if (corsairLedger.army < 140) corsairLedger.army = 140;

            var king = officer(officerId(CORSAIR, Office.RULER));
            if (king != null) {
                king.status = OfficerStatus.AT_COURT;
                king.locationSite = blackBay.key();
                king.injuredUntil = 0L;
            }
            var kingFleet = fleets.get(fleetId(CORSAIR, 0));
            if (kingFleet != null && (kingFleet.ships < 4 || kingFleet.status == FleetStatus.REBUILDING)) {
                kingFleet.ships = Math.max(kingFleet.ships, 5);
                kingFleet.troops = Math.max(kingFleet.troops, 85);
                kingFleet.strength = Math.max(kingFleet.strength, 90);
                kingFleet.status = FleetStatus.ACTIVE;
                kingFleet.mission = Mission.PATROL;
            }

            var farRes = chart.resources.stream()
                .filter(s -> !Arcana.isSanctum(s) && Math.hypot(s.x() - blackBay.x(), s.z() - blackBay.z()) >= 750.0)
                .toList();
            var pool = farRes.isEmpty() ? chart.resources : farRes;
            Office[] warlordOffices = {Office.WARLORD_1, Office.WARLORD_2, Office.WARLORD_3, Office.WARLORD_4, Office.WARLORD_5};
            for (int w = 0; w < warlordOffices.length; w++) {
                int fIdx = w + 1;
                var wl = officer(officerId(CORSAIR, warlordOffices[w]));
                var fl = fleets.get(fleetId(CORSAIR, fIdx));
                if (wl != null) {
                    boolean wasAshored = wl.status != OfficerStatus.AT_SEA || !wl.locationSite.isEmpty();
                    wl.status = OfficerStatus.AT_SEA;
                    wl.locationSite = "";
                    wl.injuredUntil = 0L;
                    if (wasAshored) warlordsDeployed++;
                }
                if (fl != null) {
                    boolean nearBay = Math.hypot(fl.x - blackBay.x(), fl.z - blackBay.z()) < 420.0;
                    if (nearBay || fl.status == FleetStatus.REBUILDING || fl.ships < 3) {
                        fl.ships = Math.max(fl.ships, 3);
                        fl.troops = Math.max(fl.troops, 36);
                        fl.strength = Math.max(fl.strength, 88);
                        fl.status = FleetStatus.ACTIVE;
                        fl.mission = Mission.PATROL;
                        if (nearBay && !pool.isEmpty()) {
                            var r = new Random(SeaTerrain.mix(chart.seed ^ 0x21528L, CORSAIR.ordinal() + 953, fIdx));
                            int stride = Math.max(1, pool.size() / 5);
                            var scatterSite = pool.get(Math.floorMod((int) (Math.abs(chart.seed) % pool.size()) + w * stride, pool.size()));
                            double ang = (fIdx * 1.256637) + r.nextDouble() * 0.7;
                            fl.x = scatterSite.dockX() + Math.cos(ang) * 240.0;
                            fl.z = scatterSite.landing() + Math.sin(ang) * 240.0;
                            fl.targetX = fl.x;
                            fl.targetZ = fl.z;
                            fl.targetSite = scatterSite.key();
                        }
                    }
                }
            }
        }

        // 4. Ensure all 30 trade voyages, full 5-tier mystic hierarchy & initial faction intel
        ensureTradeVoyages(level);
        ensureMysticHierarchy(level);
        ensureInitialIntel(level);
        setDirty();
        return new int[]{warlordsDeployed, astralPruned, voyages.size()};
    }

    // ---- 2.0.0 Five-Tier Faction Mystic Hierarchy, Ship-to-Mystic Binding & Regime Succession ----

    private MysticEntry createMystic(long seed, HarborStyle nation, MysticRank rank, String assignment, String fixedName, int fixedPath, int fixedTier) {
        long serial = ++mysticSerial;
        var rng = new Random(SeaTerrain.mix(seed ^ 0x71E3L, nation.ordinal() * 97 + rank.level, (int) serial));
        String name = (fixedName != null && !fixedName.isEmpty()) ? fixedName : Folk.identity(nation, seed ^ (serial * 31L));
        int path = (fixedPath >= 0 && Arcana.isOrthodox(fixedPath)) ? fixedPath : Arcana.orthodoxPathFor(nation, seed ^ (serial * 47L));
        int mTier = fixedTier > 0 ? Math.clamp(fixedTier, 1, 3) : switch (rank) {
            case RULER -> 3;
            case CABINET -> rng.nextInt(3) == 0 ? 3 : 2;
            case COMMANDER -> 2;
            case CAPTAIN -> rng.nextInt(3) == 0 ? 2 : 1;
            default -> 1;
        };
        int base = 3 + rank.level * 2;
        int lead = Math.clamp(base + rng.nextInt(5), 3, 20);
        int seam = Math.clamp(base + rng.nextInt(5), 3, 20);
        int mart = Math.clamp(base + rng.nextInt(5), 3, 20);
        int comm = Math.clamp(base + rng.nextInt(5), 3, 20);
        var entry = new MysticEntry("m:" + nation.getSerializedName() + ":" + serial, nation, name, path, mTier,
            lead, seam, mart, comm, rank, assignment, rng.nextInt(14), 28 + rng.nextInt(32));
        mysticRoster.put(entry.id, entry);
        return entry;
    }

    private void ensureMysticHierarchy(ServerLevel level) {
        long seed = level.getSeed();
        var chart = WorldChart.of(seed);
        boolean changed = false;
        for (var n : NATIONS) {
            // 1. Bind every Cabinet Officer & Ruler (Tier 4 & 5) to a unique persistent MysticEntry
            for (var o : officersOf(n)) {
                if (o.mysticPath < 0 || !Arcana.isOrthodox(o.mysticPath)) {
                    o.mysticPath = Arcana.orthodoxPathFor(n, SeaTerrain.mix(seed, n.ordinal(), o.office.ordinal()));
                    changed = true;
                }
                if (o.mysticTier <= 0) {
                    o.mysticTier = o.office == Office.RULER ? 3 : 2;
                    changed = true;
                }
                if (o.mysticId == null || o.mysticId.isEmpty() || !mysticRoster.containsKey(o.mysticId)) {
                    MysticRank rk = o.office == Office.RULER ? MysticRank.RULER : MysticRank.CABINET;
                    var me = createMystic(seed, n, rk, "office:" + o.id, o.name, o.mysticPath, o.mysticTier);
                    o.mysticId = me.id;
                    changed = true;
                }
            }
            // 2. Ensure Tier 3 (City Lords / Fleet Commanders), Tier 2 (Ship Captains / Land Commanders) & Tier 1 (Mystic Warriors)
            int wantCmd = n == ASTRAL ? 4 : 3;
            int wantCap = n == ASTRAL ? 8 : 6;
            int wantWar = n == ASTRAL ? 12 : 8;
            long haveCmd = mysticsOf(n, MysticRank.COMMANDER).size();
            long haveCap = mysticsOf(n, MysticRank.CAPTAIN).size();
            long haveWar = mysticsOf(n, MysticRank.WARRIOR).size();
            var natFleets = fleetsOf(n);
            var natPorts = chart.ports().stream().filter(s -> s.style() == n).toList();
            for (long i = haveCmd; i < wantCmd; i++) {
                String assign = !natPorts.isEmpty() ? "site:" + natPorts.get((int) (i % natPorts.size())).key() : "reserve";
                createMystic(seed, n, MysticRank.COMMANDER, assign, null, -1, 2);
                changed = true;
            }
            for (long i = haveCap; i < wantCap; i++) {
                var fl = natFleets.get((int) (i % natFleets.size()));
                int slot = (int) (i / Math.max(1, natFleets.size()));
                createMystic(seed, n, MysticRank.CAPTAIN, "ship:" + fl.id + ":" + slot, null, -1, 0);
                changed = true;
            }
            for (long i = haveWar; i < wantWar; i++) {
                var fl = natFleets.get((int) (i % natFleets.size()));
                int slot = (int) ((i / Math.max(1, natFleets.size())) % Math.max(1, fl.maxShips));
                String assign = (i % 3 == 0 && !natPorts.isEmpty())
                    ? "site:" + natPorts.get((int) (i % natPorts.size())).key()
                    : "ship:" + fl.id + ":" + slot;
                createMystic(seed, n, MysticRank.WARRIOR, assign, null, -1, 1);
                changed = true;
            }
        }
        if (changed) setDirty();
    }

    private void ensureInitialIntel(ServerLevel level) {
        long now = WorldTime.now(level);
        for (var obs : NATIONS) {
            var map = intelMap.computeIfAbsent(obs, k -> new EnumMap<>(HarborStyle.class));
            for (var tgt : NATIONS) {
                if (obs == tgt || map.containsKey(tgt)) continue;
                // Initial rough diplomatic rumor (±20% noisy estimate, low confidence 45)
                var rng = new Random(SeaTerrain.mix(level.getSeed(), obs.ordinal() * 31, tgt.ordinal() * 17));
                double noise = 0.82 + rng.nextDouble() * 0.36;
                int roughStr = (int) Math.round(diplomaticStrength(tgt) * noise);
                int roughShips = Math.max(1, (int) Math.round(totalShips(tgt) * noise));
                map.put(tgt, new IntelEntry(roughStr, roughShips, 45, now));
            }
        }
    }

    List<MysticEntry> mysticsOf(HarborStyle nation) {
        return mysticRoster.values().stream().filter(m -> m.nation == nation).toList();
    }

    List<MysticEntry> mysticsOf(HarborStyle nation, MysticRank rank) {
        return mysticRoster.values().stream().filter(m -> m.nation == nation && m.rank == rank).toList();
    }

    /** Returns the exact numerical-world Mystics bound to a specific fleet ship slot (Captain + embarked Warriors). */
    List<MysticEntry> shipMystics(HarborStyle nation, String fleetId, int shipSlot, int limit) {
        if (nation == null || fleetId == null || fleetId.isEmpty() || limit <= 0) return List.of();
        String exact = "ship:" + fleetId + ":" + shipSlot;
        var exactMatches = new ArrayList<MysticEntry>();

        for (var m : mysticRoster.values()) {
            if (m.nation != nation) continue;
            if (exact.equals(m.assignment)) exactMatches.add(m);

        }
        exactMatches.sort(Comparator.comparingInt((MysticEntry m) -> -m.rank.level).thenComparingInt(m -> -m.powerScore()));
        return exactMatches.size() > limit ? exactMatches.subList(0, limit) : exactMatches;
    }

    boolean isLeaderless(HarborStyle nation, long now) {
        var l = ledger(nation);
        return l != null && hasRuler(nation) && l.leaderVacant && now < l.interregnumUntil;
    }

    /** 2.0.0 Combat multiplier applying the "群龙无首" debuff (-18%) while ruler seat is vacant. */
    double leaderlessCombatMult(HarborStyle nation, long now) {
        return isLeaderless(nation, now) ? 0.82 : 1.0;
    }

    /** 2.1.0 Severe-injury escape for a Ruler/Officer/Warlord: withdraws from physical world into numerical recovery without dying! */
    boolean onOfficerInjured(ServerLevel level, String officerId, String causeName) {
        var o = officers.get(officerId);
        if (o == null) return false;
        long now = WorldTime.now(level);
        o.status = OfficerStatus.RECOVERING;
        o.injuredUntil = now + 7200L;
        var refuge=Commonwealth.seat(level,o.nation);
        if(refuge==null && canConquerCities(o.nation) && !Commonwealth.extinct(level,o.nation))
            refuge=Commonwealth.asylum(level,o.nation);
        o.locationSite=refuge==null?"":refuge.key();
        setDirty();
        var chart = WorldChart.of(level.getSeed());
        String nationName = chart.nations.get(o.nation).name();
        Exchange.get(level).pushNews(level, "战报",
            "【重伤遁走】" + nationName + o.title + "「" + o.name + "」激战受创，施展秘术脱身返回后方休养（未陨落）。",
            Exchange.get(level).corpForNation(o.nation, false), -0.012, -1, 0.0, false);
        return true;
    }

    /** 2.1.0 Severe-injury escape for a subordinate faction Mystic: returns to numerical reserve instead of permanent death! */
    boolean onMysticInjured(ServerLevel level, String mysticId, String causeName) {
        if (mysticId == null || mysticId.isEmpty()) return false;
        var m = mysticRoster.get(mysticId);
        if (m == null) return false;
        if (m.assignment.startsWith("office:")) {
            return onOfficerInjured(level, m.assignment.substring("office:".length()), causeName);
        }
        if (m.recovering()) return false;
        m.previousAssignment = m.assignment;
        m.assignment = "recover:" + m.nation.getSerializedName();
        m.recoverUntil = WorldTime.now(level) + 7200;
        setDirty();
        return true;
    }

    void returnRecoveredMystics(ServerLevel level, long now) {
        for (var mystic : mysticRoster.values()) {
            if (!mystic.recovering() || now < mystic.recoverUntil) continue;
            var chart = WorldChart.of(level.getSeed());
            Site port = mystic.previousAssignment.startsWith("site:")
                ? Sieges.siteByKey(chart, mystic.previousAssignment.substring(5)) : null;
            var owner = port == null ? null : Realms.get(level).owner(chart, port);
            if (owner == null || owner.flag() != mystic.nation) port = Commonwealth.seat(level, mystic.nation);
            if (port == null && canConquerCities(mystic.nation) && !Commonwealth.extinct(level, mystic.nation))
                port = Commonwealth.asylum(level, mystic.nation);
            // A defeated shipboard mystic recuperates ashore after losing their berth.
            mystic.assignment = port == null ? "reserve" : "site:" + port.key();
            mystic.recoverUntil = 0;
            mystic.previousAssignment = "";
            setDirty();
        }
    }

    /** 2.0.0 Called whenever a Ruler, Pirate King, Pirate Warlord, or Cabinet Officer dies (physical or numerical). */
    void onOfficerKilled(ServerLevel level, String officerId, String causeName) {
        var o = officers.get(officerId);
        if (o == null) return;
        long now = WorldTime.now(level);
        var n = o.nation;
        var l = ledger(n);
        String oldName = o.name;
        String oldTitle = o.title;
        if (o.mysticId != null && !o.mysticId.isEmpty()) mysticRoster.remove(o.mysticId);

        var chart = WorldChart.of(level.getSeed());
        String nationName = chart.nations.get(n).name();
        var exchange = Exchange.get(level);

        if (o.office == Office.RULER && hasRuler(n)) {
            long dur = interregnumDuration(n);
            l.leaderVacant = true;
            l.interregnumUntil = now + dur;
            o.mysticId = "";
            setDirty();
            String daysStr = String.format(Locale.ROOT, "%.1f", dur / 24_000.0);
            String killerNote = (causeName == null || causeName.isEmpty()) ? "" : "（死于" + causeName + "）";
            var impacts = new ArrayList<Exchange.CorpImpact>();
            for (var corp : exchange.listedCorps()) {
                if (corp.nation == n) impacts.add(new Exchange.CorpImpact(corp.id, -0.055, -180, "monthWars"));
            }
            exchange.pushNews(level, "巨变",
                "【群龙无首】" + nationName + oldTitle + "「" + oldName + "」陨落" + killerNote
                    + "！国政陷入动荡，全军战力与税贸骤降，预计 " + daysStr + " 日后由最强重臣补位继任！",
                impacts, new int[]{6, 7}, 0.035, true);
            return;
        }

        // Cabinet Officer / Pirate Warlord killed -> immediate bottom-up promotion from Tier 3 -> 2 -> 1!
        var promoted = promoteSubordinateInto(level, n, MysticRank.CABINET, "office:" + o.id);
        if (promoted != null) {
            o.name = promoted.name;
            o.mysticPath = promoted.path;
            o.mysticTier = Math.max(2, promoted.mysticTier);
            o.command = Math.clamp(55 + promoted.leadership * 2, 50, 95);
            o.stewardship = Math.clamp(50 + promoted.commerce * 2, 45, 95);
            o.mysticId = promoted.id;
            o.status = OfficerStatus.AT_COURT;
            setDirty();
            exchange.pushNews(level, "政局",
                "【补位晋升】" + nationName + oldTitle + "「" + oldName + "」阵亡；下属非凡者「"
                    + promoted.name + "」临危受命，递补就任" + oldTitle + "！",
                exchange.corpForNation(n, false), -0.018, -1, 0.0, true);
        }
    }

    /** 2.0.0 Called when any subordinate faction Mystic dies in physical or numerical battle; promotes from below! */
    void onMysticKilled(ServerLevel level, String mysticId, String causeName) {
        if (mysticId == null || mysticId.isEmpty()) return;
        var dead = mysticRoster.remove(mysticId);
        if (dead == null) return;
        if (dead.assignment.startsWith("office:")) {
            String offId = dead.assignment.substring("office:".length());
            var o = officers.get(offId);
            if (o != null && mysticId.equals(o.mysticId)) {
                onOfficerKilled(level, offId, causeName);
                return;
            }
        }
        promoteSubordinateInto(level, dead.nation, dead.rank, dead.assignment);
        setDirty();
    }

    /** Cascades the strongest living Mystic upward from lower ranks into a vacated rank & assignment. */
    private MysticEntry promoteSubordinateInto(ServerLevel level, HarborStyle nation, MysticRank targetRank, String assignment) {
        MysticEntry best = null;
        for (int lv = targetRank.level - 1; lv >= 1 && best == null; lv--) {
            final int searchLv = lv;
            best = mysticRoster.values().stream()
                .filter(m -> m.nation == nation && m.rank.level == searchLv && !m.recovering())
                .max(Comparator.comparingInt(MysticEntry::powerScore)).orElse(null);
        }
        if (best == null) {
            // Replenish a fresh Tier-1/rank recruit from outside the physical world
            return createMystic(level.getSeed() ^ WorldTime.now(level), nation, targetRank, assignment, null, -1,
                targetRank.level >= 3 ? 2 : 1);
        }
        MysticRank oldRank = best.rank;
        String oldAssign = best.assignment;
        best.rank = targetRank;
        best.assignment = assignment;
        if (targetRank.level >= 3 && best.mysticTier < 2) best.mysticTier = 2;
        if (targetRank.level >= 5 && best.mysticTier < 3) best.mysticTier = 3;
        // Recursively cascade the lower seat if above Tier 1
        if (oldRank.level > 1) {
            promoteSubordinateInto(level, nation, oldRank, oldAssign);
        }
        return best;
    }

    /** Completes any matured regime interregnums by elevating the strongest Cabinet Officer (or Pirate Warlord) to Ruler! */
    void resolveSuccessions(ServerLevel level, long now) {
        var chart = WorldChart.of(level.getSeed());
        var realms = Realms.get(level);
        var exchange = Exchange.get(level);
        for (var n : NATIONS) {
            var l = ledger(n);
            if (!hasRuler(n) || !l.leaderVacant || now < l.interregnumUntil) continue;
            var ruler = ruler(n);
            if (ruler == null) { l.leaderVacant = false; continue; }
            Officer strongest = officersOf(n).stream()
                .filter(o -> o.office != Office.RULER)
                .max(Comparator.comparingInt(Officer::powerScore))
                .orElse(null);
            if (strongest != null) {
                String oldSeatTitle = strongest.title;
                String successorName = strongest.name;
                // Elevate strongest Cabinet Officer / Pirate Warlord to Ruler!
                ruler.name = successorName;
                ruler.mysticPath = strongest.mysticPath;
                ruler.mysticTier = Math.max(3, strongest.mysticTier);
                ruler.command = Math.max(ruler.command, strongest.command);
                ruler.stewardship = Math.max(ruler.stewardship, strongest.stewardship);
                ruler.personality = strongest.personality;
                ruler.mysticId = strongest.mysticId;
                var me = mysticRoster.get(ruler.mysticId);
                if (me != null) {
                    me.rank = MysticRank.RULER;
                    me.assignment = "office:" + ruler.id;
                    me.mysticTier = Math.max(3, me.mysticTier);
                }
                realms.appoint(chart.nations.get(n), successorName);
                // Fill the vacated Cabinet / Warlord seat from Tier 3 -> 2 -> 1!
                var sub = promoteSubordinateInto(level, n, MysticRank.CABINET, "office:" + strongest.id);
                if (sub != null) {
                    strongest.name = sub.name;
                    strongest.mysticPath = sub.path;
                    strongest.mysticTier = Math.max(2, sub.mysticTier);
                    strongest.command = Math.clamp(55 + sub.leadership * 2, 50, 95);
                    strongest.stewardship = Math.clamp(50 + sub.commerce * 2, 45, 95);
                    strongest.mysticId = sub.id;
                }
                l.leaderVacant = false;
                l.interregnumUntil = 0L;
                setDirty();
                String nationName = chart.nations.get(n).name();
                exchange.pushNews(level, "政局",
                    "【新君继位】" + nationName + oldSeatTitle + "「" + successorName + "」众望所归，正式接任"
                        + ruler.title + "，结束「群龙无首」局面！",
                    exchange.corpForNation(n, false), 0.032, -1, 0.0, true);
            } else {
                l.leaderVacant = false;
                l.interregnumUntil = 0L;
                setDirty();
            }
        }
    }

    /** 2.0.0 Updates a faction's Fog-of-War intelligence ONLY from direct observations (own ships/ports) or noisy news. */
    void recordIntel(HarborStyle observer, HarborStyle target, int observedStr, int observedShips, int confidence, long now) {
        if (observer == null || target == null || observer == target || observer == WILD || target == WILD) return;
        var map = intelMap.computeIfAbsent(observer, k -> new EnumMap<>(HarborStyle.class));
        var cur = map.get(target);
        if (cur == null || confidence >= cur.confidence - 10 || now - cur.lastSeenTick >= 2400L) {
            map.put(target, new IntelEntry(Math.max(1, observedStr), Math.max(0, observedShips), confidence, now));
            setDirty();
        }
    }

    /** Returns what observerNation BELIEVES targetNation's strength is (never peeking at live global state!). */
    int perceivedStrength(HarborStyle observer, HarborStyle target, long now) {
        if (observer == target) return diplomaticStrength(observer);
        var map = intelMap.get(observer);
        var ie = map == null ? null : map.get(target);
        if (ie == null) return 35; // Unscouted unknown faction baseline
        return Math.max(1, ie.estStrength);
    }

    IntelEntry intel(HarborStyle observer, HarborStyle target) {
        var map = intelMap.get(observer);
        return map == null ? null : map.get(target);
    }

    private static <E extends Enum<E>> E readEnum(Class<E> type, String value, E fallback) {
        try { return Enum.valueOf(type, value); }
        catch (IllegalArgumentException e) { return fallback; }
    }

    static String officerId(HarborStyle n, Office role) {
        return n.getSerializedName() + ":" + role.name().toLowerCase(Locale.ROOT);
    }

    private static String fleetId(HarborStyle n, int i) { return n.getSerializedName() + ":" + i; }

    Ledger ledger(HarborStyle nation) { return ledgers.get(nation); }
    Officer officer(String id) { return officers.get(id); }
    Officer ruler(HarborStyle n) { return hasRuler(n) ? officers.get(officerId(n, Office.RULER)) : null; }
    Fleet fleetById(String id){return fleets.get(id);}
    Collection<Fleet> fleets() { return Collections.unmodifiableCollection(fleets.values()); }
    Collection<TradeVoyage> voyages() { return Collections.unmodifiableCollection(voyages.values()); }
    TradeVoyage voyageById(String id) { return id == null ? null : voyages.get(id); }

    /** 2.2.0 True if any real player is currently observing (x, z) in the physical world (pauses macro numerical battle auto-resolve!). */
    static boolean isObserved(ServerLevel level, double x, double z) {
        if (level == null) return false;
        double r2 = OBSERVE_RANGE * OBSERVE_RANGE;
        for (var p : level.players()) {
            if (WorldTime.inTransit(p)) continue;
            if (p.isAlive() && !p.isSpectator() && (p.getX()-x)*(p.getX()-x)+(p.getZ()-z)*(p.getZ()-z) <= r2) {
                return true;
            }
        }
        return false;
    }

    TradeVoyage nearestVoyageNear(double x, double z, double maxRadius, Set<String> projectedIds) {
        TradeVoyage best = null;
        double bestD = maxRadius;
        for (var v : voyages.values()) {
            if (projectedIds != null && projectedIds.contains(v.id)) continue;
            double d = Math.hypot(v.x - x, v.z - z);
            if (d <= bestD) { bestD = d; best = v; }
        }
        return best;
    }

    static final int TOTAL_VOYAGES = 30; // 2.14.0: 12 short-haul NEUTRAL + 14 cross-faction long-haul NEUTRAL + 4 ASTRAL exclusive

    void ensureTradeVoyages(ServerLevel level) {
        if (voyages.size() > TOTAL_VOYAGES) {
            voyages.keySet().removeIf(k -> {
                if (!k.startsWith("v")) return false;
                try { return Integer.parseInt(k.substring(1)) > TOTAL_VOYAGES; } catch (NumberFormatException ex) { return false; }
            });
            setDirty();
        }
        if (voyages.size() >= TOTAL_VOYAGES) return;
        var chart = WorldChart.of(level.getSeed());
        var ports = chart.ports().stream().filter(s -> s.style() != CORSAIR && s.style() != ASTRAL).toList();
        var capitals = chart.capitals.stream().filter(s -> s.style() != CORSAIR && s.style() != ASTRAL).toList();
        Site astralSanctum = chart.capitals.stream().filter(s -> s.style() == ASTRAL).findFirst().orElse(null);
        if (ports.size() < 2) return;
        long now = WorldTime.now(level);
        int shortNum = 0, longNum = 0, astralNum = 0;
        for (int i = 0; i < TOTAL_VOYAGES; i++) {
            // Preserve legacy v1..v18 tier layout (0..5 short, 6..13 long, 14..17 Astral), then add 6 short (18..23) + 6 long (24..29)
            int routeTier = (i < 6 || (i >= 18 && i < 24)) ? 0 : (i >= 14 && i < 18 ? 2 : 1);
            if (routeTier == 0) shortNum++;
            else if (routeTier == 1) longNum++;
            else astralNum++;
            String vid = "v" + (i + 1);
            if (voyages.containsKey(vid)) continue;
            var r = new Random(SeaTerrain.mix(chart.seed ^ 0x230BB9L, i * 43 + 7, 19));
            HarborStyle nat = routeTier == 2 ? ASTRAL : NEUTRAL;
            var stops = new ArrayList<Site>();
            if (routeTier == 2 && astralSanctum != null && !capitals.isEmpty()) {
                // Celestial Order exclusive supply vessels: Sanctum <-> other faction Capitals!
                Site capA = capitals.get(Math.floorMod(i * 2, capitals.size()));
                Site capB = capitals.get(Math.floorMod(i * 2 + 3, capitals.size()));
                stops.add(astralSanctum);
                stops.add(capA);
                if (!capB.equals(capA)) {
                    stops.add(astralSanctum);
                    stops.add(capB);
                }
            } else if (routeTier == 0) {
                // Short-haul regional multi-stop loop (2-3 neighboring ports < 2200 blocks)
                Site start = ports.get(Math.floorMod(i * 5 + r.nextInt(ports.size()), ports.size()));
                stops.add(start);
                var nearby = ports.stream().filter(s -> !s.equals(start)
                    && Math.hypot(s.dockX() - start.dockX(), s.landing() - start.landing()) <= 2200.0)
                    .sorted(Comparator.comparingDouble(s -> Math.hypot(s.dockX() - start.dockX(), s.landing() - start.landing())))
                    .toList();
                for (int k = 0; k < Math.min(2, nearby.size()); k++) stops.add(nearby.get(k));
                if (stops.size() < 2) stops.add(ports.get((ports.indexOf(start) + 1) % ports.size()));
            } else {
                // Long-haul cross-faction multi-port trade circuit (3-4 ports across DIFFERENT factions!)
                var shuffled = new ArrayList<>(capitals.isEmpty() ? ports : capitals);
                Collections.shuffle(shuffled, r);
                var usedFactions = new HashSet<HarborStyle>();
                for (var s : shuffled) {
                    if (stops.size() >= 4) break;
                    if (usedFactions.add(s.style())) stops.add(s);
                }
                if (stops.size() < 3) {
                    for (var s : ports) {
                        if (stops.size() >= 3) break;
                        if (!stops.contains(s)) stops.add(s);
                    }
                }
            }
            Site origin = stops.get(0);
            Site dest = stops.get(1 % stops.size());
            Site nextDest = stops.get(2 % stops.size());
            boolean startDocked = (i % 3 == 0);
            double frac = startDocked ? 0.0 : (0.15 + r.nextDouble() * 0.70);
            var t = new CompoundTag();
            t.putString("id", vid);
            t.putString("nation", nat.getSerializedName());
            String title = routeTier == 2
                ? ("天驱专属秘船 · " + astralNum + "号")
                : (routeTier == 0 ? ("自由港近海商船 · " + shortNum + "号") : ("自由港远洋跨国商船 · " + longNum + "号"));
            t.putString("name", title);
            t.putInt("routeTier", routeTier);
            t.putInt("routeIdx", startDocked ? 0 : 1 % stops.size());
            var stopTags = new ListTag();
            for (var st : stops) stopTags.add(StringTag.valueOf(st.key()));
            t.put("routeStops", stopTags);
            t.putString("originSite", origin.key());
            t.putString("destSite", dest.key());
            t.putString("nextDestSite", nextDest.key());
            t.putDouble("x", Mth.lerp(frac, origin.dockX(), dest.dockX()));
            t.putDouble("z", Mth.lerp(frac, origin.landing(), dest.landing()));
            t.putDouble("targetX", dest.dockX());
            t.putDouble("targetZ", dest.landing());
            t.putInt("goodId", r.nextInt(MarketMath.GOODS.length));
            t.putInt("cargoQty", (routeTier == 1 ? 26 : 14) + r.nextInt(routeTier == 1 ? 24 : 14));
            t.putInt("cargoValue", (routeTier == 1 ? 340 : 180) + r.nextInt(routeTier == 1 ? 320 : 180));
            t.putBoolean("docked", startDocked);
            t.putLong("dockUntil", startDocked ? now + MERCHANT_DAY_STAY_TICKS : 0L);
            voyages.put(vid, new TradeVoyage(t));
            setDirty();
        }
    }

    void onVoyageSunk(ServerLevel level, String voyageId) {
        var v = voyageById(voyageId);
        if (v == null) return;
        var chart = WorldChart.of(level.getSeed());
        var origin = Sieges.siteByKey(chart, v.originSite);
        if (origin != null) {
            if(!v.routeStops.isEmpty()){
                int prev=Math.floorMod(v.routeIdx-1,v.routeStops.size());
                if(v.routeStops.get(prev).equals(v.originSite))v.routeIdx=prev;
            }
            v.x = origin.dockX();
            v.z = origin.landing();
            v.docked = true;
            v.dockUntil = WorldTime.now(level) + MERCHANT_DAY_STAY_TICKS;
        }
        setDirty();
    }

    // Use the same encounter radius and active pirate fleets as merchantEncounters.
    int passageRaids(double x,double z,double tx,double tz) {
        double dx=tx-x,dz=tz-z,len2=dx*dx+dz*dz;
        if(len2<1)return 0;
        int encounters=0;
        for(var fleet:fleets.values()){
            if(fleet.nation!=CORSAIR || fleet.status!=FleetStatus.ACTIVE || fleet.ships<=0)continue;
            double u=Math.clamp(((fleet.x-x)*dx+(fleet.z-z)*dz)/len2,0.0,1.0);
            if(Math.hypot(x+u*dx-fleet.x,z+u*dz-fleet.z)<=220){
                // 2.15.0 Active deep-sea faction naval patrol screening this sea lane deters ambush on passing merchants!
                if(!hasNearbyNavalPatrol(fleet.x,fleet.z,280.0))encounters++;
            }
        }
        return encounters;
    }

    void onVoyageArrived(ServerLevel level, String voyageId, Site arrived, Site nextStop) {
        var v = voyageById(voyageId);
        if (v == null || arrived == null) return;
        // An Astral route visits its sanctuary twice. Preserve the leg, even
        // when an observed ship hands the voyage back to strategic simulation.
        int index = v.routeIdx;
        if(index<0 || index>=v.routeStops.size() || !arrived.key().equals(v.routeStops.get(index))){
            index=v.routeStops.indexOf(arrived.key());
            if(nextStop!=null)for(int i=0;i<v.routeStops.size();i++)
                if(arrived.key().equals(v.routeStops.get(i)) && nextStop.key().equals(v.routeStops.get((i+1)%v.routeStops.size()))){
                    index=i;break;
                }
        }
        if (index >= 0) v.routeIdx = index;
        v.originSite = arrived.key();
        v.x = arrived.dockX();
        v.z = arrived.landing();
        v.docked = true;
        v.dockUntil = WorldTime.now(level) + MERCHANT_DAY_STAY_TICKS;
        if (nextStop != null) {
            v.destSite = nextStop.key();
            v.targetX = nextStop.dockX();
            v.targetZ = nextStop.landing();
            v.nextDestSite = nextStop.key();
        }
        setDirty();
    }
    List<Officer> officersOf(HarborStyle nation) {
        if (!ledgers.containsKey(nation)) return List.of();
        var cabinet = doctrine(nation).cabinet();
        var staff = new ArrayList<Officer>(cabinet.size());
        for (var office : cabinet) {
            var o = officers.get(officerId(nation, office));
            if (o != null) staff.add(o);
        }
        return List.copyOf(staff);
    }

    Officer officerOr(HarborStyle nation, Office primary, Office fallback) {
        var o = officers.get(officerId(nation, primary));
        if (o != null) return o;
        o = officers.get(officerId(nation, fallback));
        if (o != null) return o;
        var all = officersOf(nation);
        return all.isEmpty() ? null : all.getFirst();
    }

    List<Fleet> fleetsOf(HarborStyle nation) {
        if (!ledgers.containsKey(nation)) return List.of();
        return java.util.stream.IntStream.range(0, fleetsFor(nation)).mapToObj(i -> fleets.get(fleetId(nation, i))).toList();
    }

    List<Officer> stationedAt(Site site) {
        return officers.values().stream()
            .filter(o -> o.locationSite.equals(site.key()) && o.status != OfficerStatus.AT_SEA && o.injuredUntil == 0L).toList();
    }

    /** Numerical-world faction Mystics stationed in a city or aboard fleets currently docked at that city. */
    List<MysticEntry> mysticsAtSite(Site site) {
        if (site == null) return List.of();
        String sk = site.key();
        String exactSite = "site:" + sk;
        Set<String> dockedFleetPrefixes = new HashSet<>();
        for (var f : fleets.values()) {
            if (f.status != FleetStatus.REBUILDING && f.ships > 0
                && (Math.hypot(f.x - site.x(), f.z - site.z()) <= 260.0 || sk.equals(f.homeSite) && Math.hypot(f.x - site.x(), f.z - site.z()) <= 380.0)) {
                dockedFleetPrefixes.add("ship:" + f.id + ":");
            }
        }
        var out = new ArrayList<MysticEntry>();
        for (var m : mysticRoster.values()) {
            if (m.recovering() || m.assignment.startsWith("office:")) continue;
            if (exactSite.equals(m.assignment)) {
                out.add(m);
            } else if (!dockedFleetPrefixes.isEmpty() && m.assignment.startsWith("ship:")) {
                for (var pref : dockedFleetPrefixes) {
                    if (m.assignment.startsWith(pref)) {
                        out.add(m);
                        break;
                    }
                }
            }
        }
        return out;
    }

    int totalShips(HarborStyle nation) {
        int count = ledger(nation).reserveShips;
        for (var f : fleets.values()) if (f.nation == nation && f.status != FleetStatus.REBUILDING) count += f.ships;
        return count;
    }

    int fleetCount(HarborStyle nation) {
        return (int) fleets.values().stream().filter(f -> f.nation == nation && f.ships > 0 && f.status != FleetStatus.REBUILDING).count();
    }

    int[] controlledSites(ServerLevel level, HarborStyle nation) { return siteCounts(level)[nation.ordinal()]; }

    static int[][] siteCounts(ServerLevel level) {
        var chart = WorldChart.of(level.getSeed());
        var realms = Realms.get(level);
        var counts = new int[HarborStyle.values().length][3];
        for (var site : strategicSites(chart)) {
            var owner = realms.owner(chart, site);
            if (owner != null) counts[owner.flag().ordinal()][site.capital() ? 0 : site.resource() ? 2 : 1]++;
        }
        return counts;
    }

    static List<Site> strategicSites(WorldChart chart) {
        return chart.strategic;
    }

    String summary(ServerLevel level, HarborStyle nation) {
        var l = ledger(nation);
        var chart = WorldChart.of(level.getSeed());
        var realms = Realms.get(level);
        int count = 0, silver = 0, supplies = 0, recruitTenths = 0, shipProgress = 0;
        for (var site : chart.resources) {
            var owner = realms.owner(chart, site);
            if (owner == null || owner.flag() != nation) continue;
            var yield = resourceYield(nation, site);
            count++;
            silver += yield.silver;
            supplies += yield.supplies;
            recruitTenths += yield.recruitTenths;
            shipProgress += yield.shipProgress;
        }
        String vacantTag = isLeaderless(nation, WorldTime.now(level)) ? "  ⚠群龙无首" : "";
        return "国库 " + l.treasury + "  物资 " + l.supplies + "  总兵力 " + Commonwealth.forces(level,nation).total()+"  厌战 "+Commonwealth.wear(level,nation)
            + "  舰船 " + totalShips(nation) + "  舰队 " + fleetCount(nation)
            + "  非凡者 " + mysticsOf(nation).size() + "  " + l.stance.label + vacantTag
            + "  资源岛 " + count + "（每周期 +" + silver + " 银 / +" + supplies
            + " 物资 / +" + ((recruitTenths + l.islandRecruitRemainder) / 10) + " 兵 / +" + shipProgress
            + " 预备舰进度，" + l.reserveShipProgress + "/100）";
    }

    private double readiness(HarborStyle nation) {
        double effective = 0, capacity = 0;
        for (var f : fleets.values()) if (f.nation == nation) {
            effective += f.ships * f.strength / 100.0;
            capacity += f.maxShips;
        }
        return effective / Math.max(1, capacity);
    }

    double marketAdjustment(HarborStyle nation, int resources) {
        var l = ledger(nation);
        return 0.07 * (l.treasury / (l.treasury + 5000.0) - 0.5)
            + 0.08 * (l.supplies / (l.supplies + 900.0) - 0.5)
            + 0.06 * (l.army / (l.army + 280.0) - 0.5)
            + 0.08 * (readiness(nation) - 0.45)
            + 0.07 * (resources / (resources + 3.0) - 0.35);
    }

    int diplomaticStrength(HarborStyle nation) {
        return (int) Math.round(ledger(nation).army / 20.0 + 15 * readiness(nation));
    }

    static void tick(ServerLevel level) {
        long now = WorldTime.now(level);
        if (now > 0 && now % MOVE_INTERVAL == 0) stepSimulation(level, now, now % COUNCIL_INTERVAL == 0);
    }

    public static void stepSimulation(ServerLevel level, long now, boolean runCouncil) {
        var polity = get(level);
        polity.ensureTradeVoyages(level);
        for (var o : polity.officers.values()) {
            if (o.injuredUntil > 0L && now >= o.injuredUntil) {
                o.injuredUntil = 0L;
                if (o.status == OfficerStatus.RECOVERING) o.status = OfficerStatus.AT_COURT;
                polity.setDirty();
            }
        }
        polity.returnRecoveredMystics(level, now);
        polity.resolveSuccessions(level, now);
        var step = polity.new Simulation(level, now);
        if (polity.ledgers.values().stream().anyMatch(l -> now > l.lastMoveTick)) step.advanceFleets();
        if (runCouncil && polity.ledgers.values().stream().anyMatch(l -> now > l.lastPlanTick)){
            step.strategicCouncil();
            Commonwealth.council(level,now);
        }
    }

    static int[] islandGoodsFor(Site site) {
        return islandGoods(site);
    }

    String formationName(Fleet f) {
        var commander = officer(f.commanderId);
        return f.name + (commander == null ? "" : "（" + commander.title + " " + commander.name + "）");
    }

    private static int[] islandGoods(Site site) {
        if (!site.resource()) return new int[]{7};
        return switch (site.kind()) {
            case 0, 1, 12 -> new int[]{1};
            case 2, 7 -> new int[]{2};
            case 3 -> new int[]{0, 7};
            case 4, 14 -> new int[]{6};
            case 5, 9 -> new int[]{5};
            case 6 -> new int[]{4, 7};
            case 8 -> new int[]{3};
            case 10 -> new int[]{4};
            case 11 -> new int[]{6, 7};
            case 13 -> new int[]{0, 3};
            default -> new int[]{7};
        };
    }

    private record ResourceYield(int silver,int supplies,int recruitTenths,int shipProgress) {}

    private static ResourceYield resourceYield(HarborStyle nation, Site site) {
        int silver = 35, supplies = 16, recruits = 2;
        for (int good : islandGoods(site)) {
            silver += GOODS[good].baseDeci / 12;
            supplies += switch (good) { case 1, 5, 6, 7 -> 15; default -> 6; };
            if (good == 7) recruits += 2;
        }
        int progress = switch (site.kind()) {
            case 1, 5, 9 -> 25;
            case 0, 4 -> 20;
            case 11, 12, 14 -> 10;
            default -> 0;
        };
        int percent = nation == LAGOON ? 130 : 100;
        return new ResourceYield(scale(silver, percent), scale(supplies, percent), recruits * percent / 10, progress);
    }

    private final class Simulation {
        private final Set<String> projectedVoyages = new HashSet<>();
        private final Set<String> visibleFleets = new HashSet<>();
        final ServerLevel level;
        final long now;
        final WorldChart chart;
        final Realms realms;
        final Campaign campaign;
        final Exchange exchange;
        final List<Site> sites;
        final Map<String, Site> byKey;

        Simulation(ServerLevel level, long now) {
            projectedVoyages.addAll(Projection.read(level).voyages);
            for(var ship:Keel.all(level)){
                String id=ship.tag.getString("voyageId");
                if(ship.tag.hasUUID("owner") || ship.tag.getBoolean("wreck") || ship.tag.getBoolean("expressDone")
                    || ship.tag.getBoolean("exercise") || ship.tag.getBoolean("underConstruction"))continue;
                if(!id.isEmpty())projectedVoyages.add(id);
                String fleet=ship.tag.getString(ship.tag.getBoolean("landingCraft")?"assaultFleet":"fleetId");
                if(!fleet.isEmpty() && isObserved(level,ship.position().x,ship.position().z))visibleFleets.add(fleet);
            }
            this.level = level;
            this.now = now;
            chart = WorldChart.of(level.getSeed());
            realms = Realms.get(level);
            campaign = Campaign.get(level);
            exchange = Exchange.get(level);
            sites = strategicSites(chart);
            byKey = chart.strategicByKey;
        }

        HarborStyle owner(Site site) {
            var owner = realms.owner(chart, site);
            return owner == null ? null : owner.flag();
        }

        Site home(HarborStyle n) {
            var founder = chart.capitals.stream().filter(s -> s.style() == n).findFirst().orElseThrow();
            if (n == ASTRAL || owner(founder) == n) return founder;
            for (var port : chart.capitals) if (owner(port) == n) return port;
            for (var port : chart.towns) if (owner(port) == n) return port;
            // A surviving outpost can supply crews, but cannot commission hulls.
            for (var port : chart.resources) if (owner(port) == n) return port;
            return founder; // Historical location only. Never replenish in an occupied homeland.
        }

        Random random(Fleet f, String salt) {
            return new Random(SeaTerrain.mix(chart.seed ^ now, f.id.hashCode(), salt.hashCode()));
        }

        boolean friendly(HarborStyle a, HarborStyle b) {
            return b != null && (a == b || realms.relation(a, b) == Realms.Relation.ALLY
                || realms.relation(a, b) == Realms.Relation.TRADE);
        }

        boolean assaultTarget(Fleet f, Site site) {
            if (!canControl(f.nation, site) || Arcana.isSanctum(site)
                || campaign.root.getCompound("c:" + site.key()).hasUUID("owner")) return false;
            var ctrl = WorldDirector.controlOf(level, chart, site);
            var owner = ctrl.flag();
            if (owner == f.nation) return false;
            // 2.0.0 NEUTRAL (Commerce) & ASTRAL NEVER launch city-conquest assaults; CORSAIR only plunders via PIRATE_RAID!
            if (!canConquerCities(f.nation)) {
                if (f.nation == CORSAIR) return site.resource() && WorldDirector.isNationHostileToSite(level, chart, CORSAIR, site);
                return false;
            }
            if (ctrl.kind() == WorldDirector.ControlKind.PLAYER_FIEF) {
                return WorldDirector.isNationHostileToSite(level, chart, f.nation, site);
            }
            if (site.capital()) {
                if (owner == null || !realms.atWar(f.nation, owner)) return false;
                int[] defCounts = controlledSites(level, owner);
                // Use local Fog-of-War intelligence to judge whether enemy capital is vulnerable
                int estStr = perceivedStrength(f.nation, owner, now);
                return defCounts[1] == 0 || estStr < 22;
            }
            if (owner == null) return site.resource();
            return site.resource() ? realms.hostileAtSea(f.nation, owner) : realms.atWar(f.nation, owner);
        }

        double distance(Fleet f, Site site) { return Math.hypot(f.x - site.dockX(), f.z - site.landing()); }

        Site nearest(Fleet f, java.util.function.Predicate<Site> eligible) {
            return sites.stream().filter(eligible).min(Comparator.comparingDouble(s -> distance(f, s))).orElse(null);
        }

        Site assaultDestination(Fleet f, boolean war) {
            boolean corsairRaid = f.nation == CORSAIR;
            return sites.stream()
                .filter(s -> {
                    var ctrl = WorldDirector.controlOf(level, chart, s);
                    boolean unclaimed = ctrl.kind() == WorldDirector.ControlKind.UNCLAIMED;
                    boolean hostilePlayerFief = ctrl.kind() == WorldDirector.ControlKind.PLAYER_FIEF
                        && WorldDirector.isNationHostileToSite(level, chart, f.nation, s);
                    return (war || hostilePlayerFief || (corsairRaid && s.resource()) || unclaimed)
                        && assaultTarget(f, s) && available(f, s);
                })
                .min(Comparator.<Site>comparingInt(s -> WorldDirector.controlOf(level, chart, s).kind() == WorldDirector.ControlKind.UNCLAIMED
                        ? 0 : s.resource() ? 1 : s.capital() ? 3 : 2)
                    .thenComparingDouble(s -> distance(f, s)))
                .orElse(null);
        }

        boolean arcaneIsland(Site site) {
            return site.resource() && switch (site.kind()) {
                case 7, 8, 10, 11, 12, 13 -> true;
                default -> false;
            };
        }

        void target(Fleet f, Mission mission, Site site) {
            f.mission = mission;
            f.targetSite = site.key();
            f.targetX = site.capital() ? site.anchorage().x() : site.dockX() + site.rotateX(0, 18);
            f.targetZ = site.capital() ? site.anchorage().z() : site.landing() + site.rotateZ(0, 18);
            var commander = officer(f.commanderId);
            if (commander != null) {
                commander.status = OfficerStatus.AT_SEA;
                commander.locationSite = "";
            }
        }

        void returnHome(Fleet f) {
            var port = home(f.nation);
            if(owner(port)!=f.nation){
                f.homeSite="";
                f.targetSite="";
                f.targetX=f.x; f.targetZ=f.z;
                f.mission=Mission.RESUPPLY;
                if(f.ships==0)f.status=FleetStatus.REBUILDING;
                return;
            }
            f.homeSite = port.key();
            target(f, Mission.RESUPPLY, port);
            if (f.ships == 0) {
                f.x = f.targetX;
                f.z = f.targetZ;
                f.status = FleetStatus.REBUILDING;
            }
        }

        void plan(Fleet f, String previous) {
            if (f.depleted()) {
                f.playerOrderUntil = 0L;
                returnHome(f);
                return;
            }
            f.status = FleetStatus.ACTIVE;
            var n = f.nation;
            // Respect active Pirate King player fleet raid order until completed or expired!
            if (n == CORSAIR && now < f.playerOrderUntil && f.mission == Mission.PIRATE_RAID
                && !f.targetSite.isEmpty() && byKey.containsKey(f.targetSite)
                && owner(byKey.get(f.targetSite)) != CORSAIR) {
                return;
            }
            // Priority 0: Relieve any home/controlled island currently under enemy siege
            Site besieged = Sieges.besiegedSiteOf(level, n);
            if (besieged != null && f.ships >= 2 && f.strength >= 40) {
                target(f, Mission.PATROL, besieged);
                return;
            }
            // Priority 0.3: Active interception when a hostile fleet threatens our controlled waters (within 680 blocks)
            if (n != ASTRAL && f.ships >= 2 && f.strength >= 45 && (f.hasFlagship || f.index == 1 || f.index == 3)) {
                Fleet intruder = findIntrudingFleet(n);
                if (intruder != null) {
                    Site nearHome = nearest(f, s -> owner(s) == n);
                    f.mission = Mission.PATROL;
                    f.targetSite = nearHome != null ? nearHome.key() : home(n).key();
                    f.targetX = intruder.x;
                    f.targetZ = intruder.z;
                    var commander = officer(f.commanderId);
                    if (commander != null) {
                        commander.status = OfficerStatus.AT_SEA;
                        commander.locationSite = "";
                    }
                    return;
                }
            }
            // Priority 0.5: Dispatch Allied Relief Fleet when a close ALLY's island is under siege!
            if (f.ships >= 3 && f.strength >= 55 && n != ASTRAL && n != CORSAIR) {
                for (var ally : NATIONS) {
                    if (ally != n && realms.relation(n, ally) == Realms.Relation.ALLY) {
                        Site allySiege = Sieges.besiegedSiteOf(level, ally);
                        if (allySiege != null) {
                            target(f, Mission.PATROL, allySiege);
                            return;
                        }
                    }
                }
            }
            var policy = ledger(n).stance;
            boolean war = realms.warCount(n) > 0;
            // Priority 0.7: Anti-Cultist Expedition when Abyssal Cult ritual surges!
            if (AbyssalCult.get(level).ritual() >= 45 && !war && policy != Stance.AUSTERITY
                && (n == ASTRAL || f.id.endsWith(":2")) && f.ships >= 2) {
                Site scout = nearest(f, s -> arcaneIsland(s) && !previous.equals(s.key()));
                if (scout != null) {
                    target(f, Mission.ARCANE_SURVEY, scout);
                    return;
                }
            }
            // Corsair bespoke behavior: Pirate King frequently holds Black Bay and periodically sallies out;
            // the 5 Pirate Warlords spend most of their time at sea commanding their own fleets and only occasionally visit Black Bay!
            if (n == CORSAIR) {
                var r = random(f, "piratePlan");
                boolean earlyGrace = now < 2_400L;
                Site blackBay = home(CORSAIR);
                if (f.index == 0) {
                    // Pirate King's Royal Fleet: usually stationed in Black Bay (~68-72%), periodically sails out to raid/blockade!
                    int sallyPct = earlyGrace || isLeaderless(CORSAIR, now) ? 0 : (pirateCodeIdx == 2 ? 40 : 30);
                    if (f.ships >= 3 && f.strength >= 65 && r.nextInt(100) < sallyPct) {
                        Site raidPort = nearest(f, s -> !s.resource() && !previous.equals(s.key()) && owner(s) != null && owner(s) != CORSAIR);
                        if (raidPort != null) {
                            target(f, r.nextBoolean() ? Mission.PIRATE_RAID : Mission.BLOCKADE, raidPort);
                            return;
                        }
                    }
                    target(f, Mission.PATROL, blackBay);
                    var king = officer(f.commanderId);
                    if (king != null) {
                        king.status = OfficerStatus.AT_COURT;
                        king.locationSite = blackBay.key();
                    }
                    return;
                }
                // One of the 5 Pirate Warlords: primarily commands fleet at sea; ~18% chance to swing by Black Bay briefly
                var warlord = officer(f.commanderId);
                boolean nearBlackBay = Math.hypot(f.x - blackBay.anchorage().x(), f.z - blackBay.anchorage().z()) < 180.0;
                if (nearBlackBay && !previous.equals("visit:" + blackBay.key()) && r.nextInt(100) < 42) {
                    target(f, Mission.PATROL, blackBay);
                    if (warlord != null) {
                        warlord.status = OfficerStatus.AT_COURT;
                        warlord.locationSite = blackBay.key();
                    }
                    return;
                }
                int roll = r.nextInt(100);
                if (!nearBlackBay && roll < 18) {
                    target(f, Mission.PATROL, blackBay);
                    return;
                }
                if (!earlyGrace && roll < 58) {
                    var raidPool = sites.stream()
                        .filter(s -> !previous.equals(s.key()) && !Arcana.isSanctum(s) && owner(s) != CORSAIR
                            && WorldDirector.controlOf(level, chart, s).kind() != WorldDirector.ControlKind.UNCLAIMED)
                        .toList();
                    Site raidSite = pickWarlordTarget(f, raidPool, r, true);
                    if (raidSite != null) { target(f, Mission.PIRATE_RAID, raidSite); return; }
                }
                if (!earlyGrace && roll < 80) {
                    var portPool = sites.stream()
                        .filter(s -> !s.resource() && !previous.equals(s.key()) && !Arcana.isSanctum(s) && owner(s) != CORSAIR
                            && WorldDirector.controlOf(level, chart, s).kind() != WorldDirector.ControlKind.UNCLAIMED)
                        .toList();
                    Site port = pickWarlordTarget(f, portPool, r, r.nextInt(100) < 70);
                    if (port != null) { target(f, Mission.BLOCKADE, port); return; }
                }
                var rovePool = sites.stream()
                    .filter(s -> !previous.equals(s.key()) && !Arcana.isSanctum(s) && owner(s) != CORSAIR)
                    .toList();
                Site rove = pickWarlordTarget(f, rovePool, r, true);
                if (rove == null) rove = blackBay;
                target(f, Mission.PATROL, rove);
                // 55% of Warlord sea-roving patrols drift onto randomized deep-sea ambush coordinates around the chosen region!
                if (r.nextInt(100) < 55) {
                    double ang = r.nextDouble() * Math.PI * 2.0;
                    double rad = 180.0 + r.nextDouble() * 260.0;
                    f.targetX = rove.dockX() + Math.cos(ang) * rad;
                    f.targetZ = rove.landing() + Math.sin(ang) * rad;
                }
                return;
            }
            // 2.0.0 Anti-Pirate Purge Expedition: ANY of the other 9 polities (incl. Commerce & Astral) may probabilistically purge Corsair docks!
            if (f.ships >= 3 && f.strength >= 65 && policy != Stance.AUSTERITY && !war && (f.hasFlagship || f.index == 2)) {
                int maxThreat = sites.stream().filter(s -> owner(s) == n).mapToInt(Polity.this::pirateThreat).max().orElse(0);
                int myStr = diplomaticStrength(n);
                int estCorsair = perceivedStrength(n, CORSAIR, now);
                int purgeChance = (maxThreat >= 20 ? 22 : 7) + (myStr > estCorsair ? 10 : 0);
                if (now >= 12_000L && random(f, "antiPirate").nextInt(100) < purgeChance) {
                    Site corsairDock = nearest(f, s -> owner(s) == CORSAIR && !s.resource() && !previous.equals(s.key()));
                    if (corsairDock != null) {
                        target(f, Mission.ANTI_PIRATE, corsairDock);
                        return;
                    }
                }
            }
            // Fast light patrol flotillas (slots 3 & 4): patrol inter-island circuits & deep-sea shipping corridors!
            if (f.index >= 3) {
                Site patrol = sites.stream()
                    .filter(s -> !previous.equals(s.key()) && owner(s) == n && canControl(n, s))
                    .max(Comparator.<Site>comparingInt(s -> pirateThreat(s) + (s.resource() ? 10 : 0))
                        .thenComparingDouble(s -> -distance(f, s)))
                    .orElse(home(n));
                target(f, Mission.PATROL, patrol);
                assignDeepSeaPatrolWaypoint(f, patrol, random(f, "deepPatrol"));
                return;
            }
            // Raider/Blockade squadron (slot 2): in wartime (7 major nations only), starve enemy resource islands first!
            if (canConquerCities(n) && f.index == 2 && policy != Stance.AUSTERITY && war) {
                Site enemyRes = sites.stream()
                    .filter(s -> s.resource() && assaultTarget(f, s) && available(f, s))
                    .min(Comparator.comparingDouble(s -> distance(f, s))).orElse(null);
                if (enemyRes != null) {
                    target(f, Mission.ASSAULT, enemyRes);
                    return;
                }
            }
            boolean canAssault = f.hasFlagship || (policy == Stance.EXPANSION && f.index != 1);
            if (canConquerCities(n) && canAssault && policy != Stance.AUSTERITY) {
                Site island = assaultDestination(f, war);
                if (island != null) {
                    target(f, Mission.ASSAULT, island);
                    return;
                }
            }
            if (canConquerCities(n) && policy != Stance.AUSTERITY && war && (f.hasFlagship || f.index == 2)) {
                Site port = nearest(f, s -> !s.resource() && !previous.equals(s.key()) && realms.hostileAtSea(n, owner(s)));
                if (port != null) {
                    target(f, Mission.BLOCKADE, port);
                    return;
                }
            }
            if (n == ASTRAL && !war && policy != Stance.AUSTERITY
                && (f.index == 2 || fleetsFor(n) == 1 && random(f, "astralSurvey").nextInt(100) < 45)) {
                Site island = nearest(f, s -> arcaneIsland(s) && !previous.equals(s.key())
                    && (owner(s) == null || friendly(n, owner(s))));
                if (island != null) {
                    target(f, Mission.ARCANE_SURVEY, island);
                    return;
                }
            }
            if (policy != Stance.AUSTERITY && (!war && !f.hasFlagship || f.index == 1)) {
                Site port = nearest(f, s -> !s.resource() && !previous.equals(s.key()) && friendly(n, owner(s)));
                if (port != null) {
                    target(f, Mission.TRADE_ESCORT, port);
                    assignDeepSeaPatrolWaypoint(f, port, random(f, "escortSea"));
                    return;
                }
            }
            Site patrol = sites.stream()
                .filter(s -> !previous.equals(s.key()) && owner(s) == n && canControl(n, s))
                .max(Comparator.<Site>comparingInt(s -> pirateThreat(s))
                    .thenComparingDouble(s -> -distance(f, s)))
                .orElse(home(n));
            target(f, Mission.PATROL, patrol);
            if (!war && n != ASTRAL) assignDeepSeaPatrolWaypoint(f, patrol, random(f, "deepSea"));
        }

        /** 2.15.0 Periodically sends non-Corsair naval fleets onto open-ocean shipping lanes to suppress wild solo pirates! */
        private void assignDeepSeaPatrolWaypoint(Fleet f, Site anchor, Random r) {
            if (f == null || anchor == null || f.nation == CORSAIR || f.nation == ASTRAL) return;
            if (r.nextInt(100) >= 52) return; // ~52% of peacetime patrols sweep open-sea shipping corridors!
            var homePort = home(f.nation);
            if (!voyages.isEmpty() && r.nextInt(100) < 60) {
                // Sweep along an active merchant TradeVoyage midpoint in open sea!
                var cand = voyages.values().stream()
                    .filter(v -> v.routeTier < 2 && Math.hypot(v.x - homePort.x(), v.z - homePort.z()) <= 2600.0)
                    .toList();
                if (!cand.isEmpty()) {
                    var v = cand.get(r.nextInt(cand.size()));
                    f.targetX = (v.x + v.targetX) * 0.5 + (r.nextDouble() - 0.5) * 160.0;
                    f.targetZ = (v.z + v.targetZ) * 0.5 + (r.nextDouble() - 0.5) * 160.0;
                    return;
                }
            }
            double ang = r.nextDouble() * Math.PI * 2.0;
            double rad = 220.0 + r.nextDouble() * 320.0;
            f.targetX = anchor.dockX() + Math.cos(ang) * rad;
            f.targetZ = anchor.landing() + Math.sin(ang) * rad;
        }

        private Site pickWarlordTarget(Fleet f, List<Site> pool, Random r, boolean preferDistant) {
            if (pool.isEmpty()) return null;
            if (preferDistant && r.nextInt(100) < 68) {
                var distant = pool.stream().filter(s -> distance(f, s) >= 900.0).toList();
                if (!distant.isEmpty()) return distant.get(r.nextInt(distant.size()));
            }
            return pool.get(r.nextInt(pool.size()));
        }

        private Fleet findIntrudingFleet(HarborStyle nation) {
            Fleet closest = null;
            double best = 680.0;
            for (var enemy : fleets.values()) {
                if (enemy.nation == nation || enemy.status != FleetStatus.ACTIVE || enemy.ships <= 0) continue;
                if (!realms.hostileAtSea(nation, enemy.nation)) continue;
                for (var s : sites) {
                    if (owner(s) != nation) continue;
                    double d = Math.hypot(enemy.x - s.dockX(), enemy.z - s.landing());
                    if (d < best) { best = d; closest = enemy; }
                }
            }
            return closest;
        }

        boolean available(Fleet f, Site site) {
            if (Sieges.contestedByOther(level, site, f.nation)) return false;
            return fleets.values().stream().noneMatch(other -> other != f && other.nation == f.nation
                && other.mission == Mission.ASSAULT && other.targetSite.equals(site.key()));
        }

        void advanceFleets() {
            var moving = EnumSet.noneOf(HarborStyle.class);
            for (var n : NATIONS) {
                if (!Commonwealth.extinct(level,n) && now > ledger(n).lastMoveTick) {
                    moving.add(n);
                    ledger(n).lastMoveTick = now;
                }
            }
            var arrivals = new LinkedHashMap<Fleet, Site>();
            for (var f : fleets.values()) {
                if (!moving.contains(f.nation)) continue;
                if (f.status == FleetStatus.ENGAGED) f.status = FleetStatus.ACTIVE;
                if (f.depleted() && f.mission != Mission.RESUPPLY) returnHome(f);
                var site = byKey.get(f.targetSite);
                if (site == null || hasAstralOffensiveMission(f)) {
                    plan(f, "");
                    site = byKey.get(f.targetSite);
                }
                if (f.mission == Mission.RESUPPLY && (site==null || owner(site)!=f.nation || !home(f.nation).key().equals(f.targetSite))) {
                    returnHome(f);
                    site = byKey.get(f.targetSite);
                }
                if (site!=null && move(f)) arrivals.put(f, site);
            }
            updateFogOfWarIntel();
            seaBattles(moving);
            advanceVoyages();
            merchantEncounters();
            arrivals.forEach((f, site) -> {
                if (f.targetSite.equals(site.key()) && f.status != FleetStatus.ENGAGED) arrive(f, site);
            });
            Sieges.cleanupOrphaned(level, Polity.this);
            setDirty();
        }

        /** 2.0.0 Updates each faction's local Fog-of-War intel ONLY from own fleets' sightings & own ports' coast watches. */
        void updateFogOfWarIntel() {
            // Decay confidence of stale intelligence
            for (var map : intelMap.values()) {
                for (var ie : map.values()) {
                    if (ie.confidence > 20) ie.confidence = Math.max(20, ie.confidence - 6);
                }
            }
            var activeFleets = fleets.values().stream().filter(f -> f.status == FleetStatus.ACTIVE && f.ships > 0).toList();
            for (var f : activeFleets) {
                // Own fleet spots enemy fleets within 540 blocks
                for (var other : activeFleets) {
                    if (other.nation == f.nation) continue;
                    if (Math.hypot(f.x - other.x, f.z - other.z) <= 540.0) {
                        int est = (int) Math.round(diplomaticStrength(other.nation) * (0.92 + random(f, other.id).nextDouble() * 0.16));
                        recordIntel(f.nation, other.nation, est, totalShips(other.nation), 95, now);
                    }
                }
                // Own ports/resource islands spot passing foreign fleets within 420 blocks
                for (var s : sites) {
                    var sOwner = owner(s);
                    if (sOwner == null || sOwner == f.nation) continue;
                    if (Math.hypot(f.x - s.dockX(), f.z - s.landing()) <= 420.0) {
                        int est = (int) Math.round(diplomaticStrength(f.nation) * (0.88 + random(f, s.key()).nextDouble() * 0.24));
                        recordIntel(sOwner, f.nation, est, totalShips(f.nation), 85, now);
                    }
                }
            }
        }

        boolean hasAstralOffensiveMission(Fleet f) {
            return f.nation == ASTRAL && (f.mission == Mission.ASSAULT || f.mission == Mission.BLOCKADE);
        }

        boolean move(Fleet f) {
            double dx = f.targetX - f.x, dz = f.targetZ - f.z;
            double distance = Math.hypot(dx, dz);
            if (distance < 0.01) return true;
            double heading = Math.atan2(dx, -dz);
            // Map fleet travel speed matches actual in-world Keel sailing speed (blocks/second * interval seconds)!
            double speedBps = fleetSpeedBlocksPerSec(f, heading, now);
            double stride = speedBps * (MOVE_INTERVAL / 20.0);
            if (distance <= stride) {
                f.x = f.targetX;
                f.z = f.targetZ;
                return true;
            }
            f.x += dx * stride / distance;
            f.z += dz * stride / distance;
            return false;
        }

        void arrive(Fleet f, Site site) {
            var n = f.nation;
            var l = ledger(n);
            switch (f.mission) {
                case ASSAULT -> {
                    if (assaultTarget(f, site)) assault(f, site);
                    else plan(f, site.key());
                }
                case BLOCKADE -> {
                    if (realms.hostileAtSea(n, owner(site))) blockade(f, site);
                    plan(f, site.key());
                }
                case TRADE_ESCORT -> {
                    if (friendly(n, owner(site)) && Sieges.get(level).siegeAt(site)==null) {
                        var r = random(f, site.key());
                        int income = n == NEUTRAL ? 135 : n == WINDMILL ? 125 : 100;
                        int silver = scale(120 + r.nextInt(141), income);
                        int supply = scale(25 + r.nextInt(26), n == NEUTRAL ? income : 100);
                        l.change(silver, supply, 0, 0);
                        creditTrade(n, silver * 0.65, "monthVoyages");
                    }
                    plan(f, site.key());
                }
                case PATROL -> {
                    f.strength = Math.min(100, f.strength + 5);
                    if (owner(site) == n) changeThreat(site, -8);
                    plan(f, site.key());
                }
                case RESUPPLY -> resupply(f, site);
                case ARCANE_SURVEY -> {
                    AbyssalCult.npcDisruptRitual(level, n, f.name);
                    plan(f, site.key());
                }
                case PIRATE_RAID -> {
                    if (n == CORSAIR && owner(site) != CORSAIR) executePirateDockRaid(f, site);
                    plan(f, site.key());
                }
                case ANTI_PIRATE -> {
                    if (n != CORSAIR && owner(site) == CORSAIR) executeAntiPiratePurge(f, site);
                    plan(f, site.key());
                }
            }
        }

        /** 2.0.0 Corsair King/Warlord fleet plunders ONLY the waterfront dock district (never annexes city ownership!). */
        void executePirateDockRaid(Fleet f, Site site) {
            var victim = owner(site);
            if (victim == null || victim == CORSAIR) return;
            if (Sieges.hasLiveObserver(level, site)) {
                Sieges.get(level).startPirateDockRaid(level, site, f, now);
                return;
            }
            var r = random(f, "dockRaid:" + site.key());
            double atkPow = attack(f) * (0.55 + 0.45 * f.strength / 100.0);
            var town = campaign.town(site, level);
            double defPow = Math.max(25.0, Polity.garrisonPower(victim, town.getInt("guard") * 1.3) + (site.resource() ? 15 : 42));
            if (atkPow * jitter(r) < defPow * 0.85) {
                // Corsair retreats swiftly when dock resistance is too stiff!
                f.suffer(r.nextInt(3) == 0 ? 1 : 0, 5 + r.nextInt(5), 14);
                if (f.depleted()) returnHome(f);
                exchange.pushNews(level, "战报", "【海盗退却】" + formation(f) + "企图抢滩劫掠" + site.name()
                    + "码头区，遭岸炮与守军迎头痛击后凭借快船迅速撤离。",
                    exchange.corpForNation(victim, false), 0.014, -1, 0.0, false);
                return;
            }
            var vl = ledger(victim);
            int silver = Math.min(vl.treasury, 130 + f.ships * 28);
            int goods = Math.min(vl.supplies, 24 + f.ships * 7);
            vl.change(-silver, -goods, 0, 0);
            town.putInt("guard", Math.max(0, town.getInt("guard") - 3));
            int haulSilver = scale(silver * 3 / 4, 135), haulGoods = scale(goods * 3 / 4, 135);
            ledger(CORSAIR).change(haulSilver, haulGoods, 0, 0);
            f.suffer(0, 4 + r.nextInt(4), 10);
            changeThreat(site, 18);
            realms.adjustFactionStanding(CORSAIR, victim, -25);
            var impacts = new ArrayList<Exchange.CorpImpact>();
            sectorImpacts(impacts, victim, -0.048, -silver, "monthRaids", Sector.SHIPPING, Sector.TRADE);
            sectorImpacts(impacts, CORSAIR, 0.025, haulSilver, "monthRaids", Sector.CORSAIR);
            exchange.pushNews(level, "战报", "【码头劫掠】" + formation(f) + "突袭登陆" + site.name()
                + "码头区大肆破坏与洗劫，掠走 " + haulSilver + " 银币与 " + haulGoods + " 军需后扬帆撤离（未占领城池）。",
                impacts, new int[]{6, 7}, 0.030, true);
            CorpGuilds.onShock(level, victim, 0.20, 0.20, "海盗登岸劫掠破坏码头区");
            campaign.setDirty();
        }

        /** 2.0.0 Anti-pirate purge expedition from any of the other 9 polities attacking Corsair docks & hunting Warlords/King! */
        void executeAntiPiratePurge(Fleet f, Site site) {
            var r = random(f, "purge:" + site.key());
            double atkPow = attack(f) * (0.55 + 0.45 * f.strength / 100.0);
            var town = campaign.town(site, level);
            double defPow = Math.max(45.0, town.getInt("guard") * 1.4 + 45.0) * leaderlessCombatMult(CORSAIR, now);
            boolean won = atkPow * jitter(r) >= defPow * 0.92;
            if (!won) {
                f.suffer(1, 10 + r.nextInt(8), 22);
                if (f.depleted()) returnHome(f);
                exchange.pushNews(level, "战报", "【清剿受挫】" + formation(f) + "进攻" + site.name()
                    + "清剿海盗码头遇挫撤回。", exchange.corpForNation(f.nation, false), -0.015, -1, 0.0, false);
                return;
            }
            f.suffer(r.nextInt(3) == 0 ? 1 : 0, 7 + r.nextInt(6), 14);
            var cl = ledger(CORSAIR);
            int seized = Math.min(cl.treasury, 180 + f.ships * 25);
            cl.change(-seized, -Math.min(cl.supplies, 45), -Math.min(cl.army, 12), 0);
            ledger(f.nation).change(seized, 30, 0, 0);
            for (var s : sites) if (owner(s) == f.nation) changeThreat(s, -14);
            // Chance to slay a stationed Corsair Warlord or Pirate King during the purge!
            String slainNote = "";
            var corsairLeaders = officersOf(CORSAIR).stream()
                .filter(o -> !(o.office == Office.RULER && isLeaderless(CORSAIR, now))).toList();
            if (!corsairLeaders.isEmpty() && r.nextInt(100) < (f.hasFlagship ? 42 : 26)) {
                var target = corsairLeaders.get(r.nextInt(corsairLeaders.size()));
                slainNote = "，并击毙" + target.title + "「" + target.name + "」";
                onOfficerKilled(level, target.id, formation(f));
            }
            var impacts = new ArrayList<Exchange.CorpImpact>();
            sectorImpacts(impacts, f.nation, 0.032, seized, "monthWars", Sector.SHIPPING, Sector.TRADE, Sector.DEFENSE);
            sectorImpacts(impacts, CORSAIR, -0.055, -seized, "monthWars", Sector.CORSAIR);
            exchange.pushNews(level, "捷报", "【清剿海盗】" + formation(f) + "突入" + site.name()
                + "捣毁海盗码头据点" + slainNote + "，收缴赃银 " + seized + " 银币！",
                impacts, new int[]{6, 7}, -0.024, true);
        }

        void resupply(Fleet f, Site site) {
            if(owner(site)!=f.nation){returnHome(f);return;}
            f.status = FleetStatus.REBUILDING;
            var commander = officer(f.commanderId);
            if (commander != null) {
                commander.status = OfficerStatus.RECOVERING;
                commander.locationSite = site.key();
            }
            var n = f.nation;
            var l = ledger(n);
            int resupplyCost = n == LAGOON ? 75 : 100;
            int reserveCost = scale(12, resupplyCost);
            if (l.supplies < reserveCost) return;
            int hullGoal = n == ASTRAL ? Math.min(f.maxShips, 5)
                : f.hasFlagship && n == SAKURA ? f.maxShips
                : Math.min(f.maxShips, f.hasFlagship ? 5 : f.id.endsWith(":1") ? 4 : 3);
            int hullLimit = 2;
            if (n == CORSAIR && f.ships < hullGoal) {
                // Carry the fractional part of 2.8 hulls across resupply intervals and reloads.
                int fifths = 14 + f.resupplyHullRemainder;
                hullLimit = fifths / 5;
                f.resupplyHullRemainder = fifths % 5;
            }
            int hulls = Math.min(hullGoal - f.ships, hullLimit);
            if (hulls > 0) {
                int reserve = Math.min(Math.min(l.reserveShips, hulls), l.supplies / reserveCost);
                l.change(0, -reserve * reserveCost, 0, -reserve);
                f.ships += reserve;
                int needBuild = hulls - reserve;
                if (needBuild > 0 && !site.resource()) {
                    var buildClass = fleetClass(f);
                    int silverCost = n == FOUNDRY ? scale(220, 80) : 220;
                    int buildSupply = scale(48, n == FOUNDRY ? 80 : resupplyCost);
                    int ordered = Math.min(needBuild, Math.min(l.treasury / silverCost, l.supplies / buildSupply));
                    int queued = 0;
                    for (int k = 0; k < ordered; k++) {
                        if (ShipConstruction.queueOrder(level, n, site, f.id, buildClass) > 0) queued++;
                    }
                    if (queued > 0) l.change(-queued * silverCost, -queued * buildSupply, 0, 0);
                }
            }
            int goal = f.hasFlagship ? 75 : f.id.endsWith(":1") ? 50 : 30;
            int supplyBudget = l.supplies * 100 / resupplyCost;
            var manpower=Commonwealth.forces(level,n);
            int navalRoom=Math.max(0,(manpower.total()+3)/4-manpower.navy());
            int troops = Math.max(0, Math.min(goal-f.troops,Math.min(25,Math.min(l.army/4,supplyBudget/2))));
            if(f.troops>=goal/2)troops=Math.min(troops,navalRoom);
            int repairs = Math.min(n == CORSAIR ? 35 : 25, Math.min(100 - f.strength, supplyBudget - troops * 2));
            l.change(0, -scale(troops * 2 + repairs, resupplyCost), -troops, 0);
            f.troops += troops;
            f.strength += repairs;
            // The commander remains ashore for at least one movement interval.
            if (f.ships >= hullGoal && f.troops >= goal / 2 && f.strength >= 75) {
                f.status = FleetStatus.ACTIVE;
                f.targetSite = "";
            }
        }

        int command(Fleet f) {
            var o = officer(f.commanderId);
            return o == null ? 50 : o.command;
        }

        double attack(Fleet f) {
            return (f.ships * 14 + f.troops * .5 + command(f) * .6) * leaderlessCombatMult(f.nation, now);
        }
        double jitter(Random r) { return .8 + r.nextDouble() * .4; }

        String formation(Fleet f) {
            return formationName(f);
        }

        void assault(Fleet f, Site site) {
            var outcome = Sieges.stepStrategicAssault(level, Polity.this, f, site, now);
            if (outcome == Sieges.StepOutcome.REPELLED) {
                returnHome(f);
            } else if (outcome == Sieges.StepOutcome.CONQUERED) {
                if (f.depleted()) returnHome(f);
                else plan(f, site.key());
            }
        }

        void blockade(Fleet f, Site site) {
            var victim = owner(site);
            realms.adjustFactionStanding(f.nation, victim, -25);
            var l = ledger(victim);
            int silver = Math.min(l.treasury, 110 + f.ships * 20);
            int goods = Math.min(l.supplies, 18 + f.ships * 5);
            l.change(-silver, -goods, 0, 0);
            int lootRate = f.nation == CORSAIR ? 145 : 100;
            int lootSilver = scale(silver * 2 / 3, lootRate), lootGoods = scale(goods * 2 / 3, lootRate);
            ledger(f.nation).change(lootSilver, lootGoods, 0, 0);
            changeThreat(site, 10);
            var impacts = new ArrayList<Exchange.CorpImpact>();
            sectorImpacts(impacts, victim, -.05, -silver, "monthRaids", Sector.SHIPPING, Sector.TRADE);
            sectorImpacts(impacts, f.nation, .019, silver * .65 * lootRate / 100, "monthRaids", Sector.CORSAIR, Sector.SHIPPING, Sector.TRADE);
            exchange.pushNews(level, "战报", formation(f) + "封锁" + site.name() + "，缴获 " + lootSilver
                + " 银币与 " + lootGoods + " 军需。", impacts, new int[]{6, 7}, .026, true);
            CorpGuilds.onShock(level, victim, 0.22, 0.22, "遭封锁劫掠，船坞物料紧缺");
        }

        void seaBattles(Set<HarborStyle> moving) {
            var active = fleets.values().stream()
                .filter(f -> moving.contains(f.nation) && f.status == FleetStatus.ACTIVE && f.ships > 0
                    && !visibleFleets.contains(f.id) && !isObserved(level,f.x,f.z)).toList();
            for (int i = 0; i < active.size(); i++) {
                var a = active.get(i);
                if (a.status != FleetStatus.ACTIVE) continue;
                for (int j = i + 1; j < active.size(); j++) {
                    var b = active.get(j);
                    if (b.status != FleetStatus.ACTIVE) continue;
                    // Corsair Pirate Admirals occasionally infight over disputed sea lanes & loot!
                    if (a.nation == CORSAIR && b.nation == CORSAIR && a.index >= 1 && b.index >= 1
                        && Math.hypot(a.x - b.x, a.z - b.z) <= 240) {
                        int chance = pirateCodeIdx == 3 ? 45 : pirateCodeIdx == 0 ? 12 : 25;
                        if (random(a, b.id + "infight").nextInt(100) < chance) {
                            pirateInfight(a, b);
                            break;
                        }
                        continue;
                    }
                    if (!realms.hostileAtSea(a.nation, b.nation) || Math.hypot(a.x - b.x, a.z - b.z) > 260) continue;
                    // 2.2.0 Macro vs Micro separation: if either fleet is currently observed by a player, defer to micro physical ship combat/retreat AI!

                    seaBattle(a, b);
                    break;
                }
            }
        }

        /** 2.2.0 Advances all numerical-world macro TradeVoyages between ports at realistic merchant sailing speed. */
        void advanceVoyages() {
            ensureTradeVoyages(level);
            var ports = chart.ports().stream().filter(s -> s.style() != CORSAIR && s.style() != ASTRAL).toList();
            if (ports.size() < 2) return;
            for (var v : voyages.values()) {
                // Skip macro relocation while a player is physically observing/riding this voyage!
                if (projectedVoyages.contains(v.id) || isObserved(level, v.x, v.z)) continue;
                if (v.docked) {
                    if (now >= v.dockUntil) {
                        Site next = null;
                        Site after = null;
                        if (v.routeStops.size() >= 2) {
                            v.routeIdx = (v.routeIdx + 1) % v.routeStops.size();
                            next = byKey.get(v.routeStops.get(v.routeIdx));
                            after = byKey.get(v.routeStops.get((v.routeIdx + 1) % v.routeStops.size()));
                        }
                        if (next == null || next.key().equals(v.originSite)) {
                            next = byKey.get(v.nextDestSite);
                        }
                        if (next == null || next.key().equals(v.originSite)) {
                            next = pickSafeTradePort(v.nation, v.originSite, ports, new Random(SeaTerrain.mix(now, v.id.hashCode(), 17)));
                        }
                        if (next != null) {
                            v.destSite = next.key();
                            v.targetX = next.dockX();
                            v.targetZ = next.landing();
                            if (after == null || after.key().equals(next.key())) {
                                after = pickSafeTradePort(v.nation, next.key(), ports, new Random(SeaTerrain.mix(now, v.id.hashCode(), 31)));
                            }
                            v.nextDestSite = after != null ? after.key() : v.originSite;
                            v.goodId = Math.floorMod(v.id.hashCode() + (int) (now / 1200L), MarketMath.GOODS.length);
                            v.cargoQty = (v.routeTier == 1 ? 26 : 14) + Math.floorMod(v.id.hashCode() * 7 + (int) now, 18);
                            v.cargoValue = (v.routeTier == 1 ? 300 : 180) + v.cargoQty * 12;
                            v.docked = false;
                            v.dockUntil = 0L;
                        }
                    }
                    continue;
                }
                double dx = v.targetX - v.x, dz = v.targetZ - v.z;
                double dist = Math.hypot(dx, dz);
                double heading = dist < 0.01 ? 0.0 : Math.atan2(dx, -dz);
                Armada.ShipClass speedClass = v.routeTier == 0 ? Armada.ShipClass.SMALL
                    : v.routeTier == 1 ? Armada.ShipClass.CRUISER : Armada.ShipClass.MEDIUM;
                double stride = Keel.cruisingSpeedBlocksPerSec(v.nation, speedClass, heading, now) * (MOVE_INTERVAL / 20.0);
                if (dist <= stride) {
                    v.x = v.targetX;
                    v.z = v.targetZ;
                    v.originSite = v.destSite;
                    v.docked = true;
                    v.dockUntil = now + MERCHANT_DAY_STAY_TICKS;
                    creditTrade(v.nation, v.cargoValue * 0.45, "monthVoyages");
                    ledger(v.nation).change(Math.min(60, v.cargoValue / 6), 4, 0, 0);
                } else {
                    v.x += dx * stride / dist;
                    v.z += dz * stride / dist;
                }
            }
        }

        private Site pickSafeTradePort(HarborStyle nation, String excludeKey, List<Site> ports, Random r) {
            var eligible = ports.stream().filter(s -> !s.key().equals(excludeKey) && !realms.hostileAtSea(nation, owner(s))).toList();
            if (eligible.isEmpty()) eligible = ports.stream().filter(s -> !s.key().equals(excludeKey)).toList();
            return eligible.isEmpty() ? null : eligible.get(r.nextInt(eligible.size()));
        }

        /** 2.2.0 Macro numerical-world resolution when an unobserved TradeVoyage crosses paths with an unobserved Pirate fleet! */
        void merchantEncounters() {
            var corsairFleets = fleets.values().stream()
                .filter(f -> f.nation == CORSAIR && f.status == FleetStatus.ACTIVE && f.ships > 0
                    && !visibleFleets.contains(f.id) && !isObserved(level, f.x, f.z)).toList();
            if (corsairFleets.isEmpty()) return;
            for (var v : voyages.values()) {
                if (v.docked || projectedVoyages.contains(v.id) || isObserved(level, v.x, v.z)) continue;
                for (var pir : corsairFleets) {
                    if (Math.hypot(v.x - pir.x, v.z - pir.z) > 220.0) continue;
                    resolveMacroMerchantEncounter(v, pir);
                    break;
                }
            }
        }

        boolean resolveMacroMerchantEncounter(TradeVoyage v, Fleet pir) {
            var r = random(pir, "mraid:" + v.id);
            boolean escorted = fleets.values().stream().anyMatch(esc -> esc.nation != CORSAIR && esc.status == FleetStatus.ACTIVE
                && esc.ships > 0 && !realms.hostileAtSea(esc.nation, v.nation)
                && Math.hypot(esc.x - v.x, esc.z - v.z) <= 340.0);
            int escapeChance = (escorted ? 68 : 34) + (v.nation == WINDMILL || v.nation == NEUTRAL ? 14 : 0);
            if (r.nextInt(100) < escapeChance) {
                // Merchant outruns or slips past pirates under escort!
                return false;
            }
            int lootSilver = Math.max(60, v.cargoValue * 3 / 4);
            int lootGoods = Math.max(6, v.cargoQty / 2);
            ledger(CORSAIR).change(scale(lootSilver, 135), lootGoods, 0, 0);
            ledger(v.nation).change(-Math.min(ledger(v.nation).treasury, lootSilver / 2), -Math.min(ledger(v.nation).supplies, lootGoods), 0, 0);
            var impacts = new ArrayList<Exchange.CorpImpact>();
            sectorImpacts(impacts, v.nation, -0.028, -lootSilver, "monthRaids", Sector.SHIPPING, Sector.TRADE);
            sectorImpacts(impacts, CORSAIR, 0.022, lootSilver, "monthRaids", Sector.CORSAIR);
            exchange.pushNews(level, "商讯", "【海盗截商】" + formation(pir) + "在航道拦截并洗劫了「" + v.name
                + "」（" + MarketMath.GOODS[v.goodId].name + "），掠走 " + lootSilver + " 银币货值！",
                impacts, new int[]{v.goodId}, 0.022, false);
            var homePort = byKey.get(v.originSite);
            if (homePort != null) {
                v.x = homePort.dockX();
                v.z = homePort.landing();
            }
            v.docked = true;
            v.dockUntil = now + MERCHANT_DAY_STAY_TICKS;
            setDirty();
            return true;
        }

        void pirateInfight(Fleet a, Fleet b) {
            var r = random(a, b.id + "clash");
            long x = Math.round((a.x + b.x) / 2), z = Math.round((a.z + b.z) / 2);
            double pA = attack(a) * a.strength * jitter(r), pB = attack(b) * b.strength * jitter(r);
            Fleet winner = pA >= pB ? a : b, loser = winner == a ? b : a;
            winner.suffer(0, 4 + r.nextInt(5), 10 + r.nextInt(8));
            loser.suffer(1, 9 + r.nextInt(8), 20 + r.nextInt(10));
            if (loser.depleted()) returnHome(loser);
            a.status = FleetStatus.ENGAGED;
            b.status = FleetStatus.ENGAGED;
            exchange.pushNews(level, "战报", "黑湾内讧：" + formation(a) + "与" + formation(b)
                + "为争抢战利品在 (" + x + ", " + z + ") 展开火并，" + winner.name + "夺得航道！",
                exchange.corpForNation(CORSAIR, false), -0.014, -1, 0, false);
        }

        void seaBattle(Fleet a, Fleet b) {
            var r = random(a, b.id);
            long x = Math.round((a.x + b.x) / 2), z = Math.round((a.z + b.z) / 2);
            double powerA = attack(a) * a.strength * jitter(r), powerB = attack(b) * b.strength * jitter(r);
            // 2.0.0 Corsair & Commerce fleets disengage and flee when outmatched rather than fighting to annihilation!
            Fleet underdog = powerA < powerB ? a : b;
            Fleet stronger = underdog == a ? b : a;
            double ratio = Math.min(powerA, powerB) / Math.max(1.0, Math.max(powerA, powerB));
            if ((underdog.nation == CORSAIR || underdog.nation == NEUTRAL) && (ratio < 0.84 || underdog.strength < 55)) {
                int escapeLoss = underdog.nation == CORSAIR ? 0 : (r.nextInt(3) == 0 ? 1 : 0);
                underdog.suffer(escapeLoss, 3 + r.nextInt(4), 9 + r.nextInt(6));
                stronger.suffer(0, 2 + r.nextInt(3), 5 + r.nextInt(5));
                returnHome(underdog);
                underdog.status = FleetStatus.ENGAGED;
                stronger.status = FleetStatus.ENGAGED;
                exchange.pushNews(level, "战报", formation(underdog) + "在 (" + x + ", " + z + ") 遭遇强敌"
                    + formation(stronger) + "，见势不妙果断转舵撤离！",
                    exchange.corpForNation(underdog.nation, false), -0.012, -1, 0, false);
                return;
            }
            Fleet winner = powerA >= powerB ? a : b, loser = winner == a ? b : a;
            winner.suffer(1, 5 + r.nextInt(8), 12 + r.nextInt(10));
            loser.suffer(1 + r.nextInt(2), 12 + r.nextInt(11), 24 + r.nextInt(11));
            var impacts = new ArrayList<Exchange.CorpImpact>();
            for (var f : List.of(a, b)) {
                ledger(f.nation).change(0, f == winner ? -18 : -32, 0, 0);
                if (f.depleted()) returnHome(f);
                f.status = FleetStatus.ENGAGED;
                sectorImpacts(impacts, f.nation, .035, 180, "monthWars", Sector.DEFENSE);
                sectorImpacts(impacts, f.nation, f == winner ? -.017 : -.041, f == winner ? -75 : -145,
                    "monthWars", Sector.SHIPPING, Sector.TRADE, Sector.CORSAIR);
            }
            exchange.pushNews(level, "战报", formation(a) + "与" + formation(b) + "在 (" + x
                + ", " + z + ") 附近交战，" + winner.name + "占据航道。",
                impacts, new int[]{5, 6}, .034, true);
        }

        void strategicCouncil() {
            var planning = EnumSet.noneOf(HarborStyle.class);
            for (var n : NATIONS) if (!Commonwealth.extinct(level,n) && now > ledger(n).lastPlanTick) planning.add(n);
            for (var site : sites) {
                var n = owner(site);
                if (n == null || !planning.contains(n)) continue;
                if (site.resource()) produce(n, site);
                else {
                    int portYield = n == SAKURA ? 115 : 100;
                    if (isLeaderless(n, now)) portYield = scale(portYield, 80); // 2.0.0 Leaderless -20% governance yield
                    ledger(n).change(scale(site.capital() ? 65 : 28, portYield),
                        scale(site.capital() ? 18 : 8, portYield), site.capital() ? 3 : 1, 0);
                }
            }
            for (var n : planning) {
                var l = ledger(n);
                l.lastPlanTick = now;
                if(canConquerCities(n) && owner(home(n))!=n)continue;
                if (n == NEUTRAL) {
                    // The exchange already tracks rolling turnover for its transaction-fee income.
                    int fees = (int) Math.clamp(exchange.root.getDouble("sliceVolume") * .01, 0, 130);
                    l.change(90 + fees, 0, 0, 0);
                } else if (n == SAFFRON) {
                    l.change(Math.min(260, l.treasury * 3 / 100), 0, 0, 0);
                } else if (n == CORSAIR && !playerPirateCodeLocked && Math.floorMod(now / COUNCIL_INTERVAL, 3) == 0) {
                    // Pirate King issues or updates the Black Bay Pirate Code!
                    int nextCode = Math.floorMod((int) (now / COUNCIL_INTERVAL + chart.seed), PIRATE_CODES.length);
                    if (nextCode != pirateCodeIdx) {
                        pirateCodeIdx = nextCode;
                        var king = ruler(CORSAIR);
                        String kingName = king != null ? king.name : "黑湾海盗王";
                        exchange.scheduleNews(level, "政令", "黑湾海盗王 " + kingName + " 召集五位海盗将军，颁行新法典" + pirateCode() + "！",
                            List.of(), new int[]{6, 7}, 0.008, false);
                    }
                }
                // 1.3.0 Anti-Deadlock Economic Bailout: surviving port nations never permanently freeze at 0 ships & 0 supplies
                int[] counts = controlledSites(level, n);
                if (counts[0] + counts[1] > 0 && l.treasury < 320 && l.supplies < 110 && totalShips(n) == 0) {
                    l.change(680, 190, 24, 1);
                    var impacts = new ArrayList<Exchange.CorpImpact>();
                    nationalImpacts(impacts, n, -0.015, -40, null);
                    exchange.scheduleNews(level, "财讯", chart.nations.get(n).name()
                        + "发行海防应急公债并征调商船重整水师，渡过财政危机。", impacts, new int[]{6, 7}, -0.01, false);
                }
                var home = home(n);
                String base=owner(home)==n?home.key():"";
                // A court may be in asylum while fleets have no friendly home.
                if(!base.isEmpty())for(var o:officers.values())
                    if(o.nation==n && o.status!=OfficerStatus.AT_SEA)o.locationSite=base;
                for (var f : fleets.values()) if (f.nation == n) f.homeSite = base;
                decidePolicy(n);
                stepFactionMysticLifecycle(n);
                CorpGuilds.onStrategicCouncil(level, n, counts[2], realms.warCount(n), l.stance);
            }
            for (var f : fleets.values()) {
                if (!planning.contains(f.nation) || f.status != FleetStatus.ACTIVE) continue;
                var destination = byKey.get(f.targetSite);
                if (hasAstralOffensiveMission(f) || destination == null && f.mission != Mission.RESUPPLY
                    || f.mission == Mission.PATROL && f.hasFlagship
                    || f.mission == Mission.ASSAULT && destination != null && !assaultTarget(f, destination)
                    || f.mission == Mission.BLOCKADE && destination != null && !realms.hostileAtSea(f.nation, owner(destination))) {
                    plan(f, "");
                }
            }
            setDirty();
        }

        /** 2.0.0 Dynamic outside-world Mystic roster replenishment & aging (strictly in numerical world!). */
        void stepFactionMysticLifecycle(HarborStyle n) {
            var list = mysticsOf(n);
            for (var m : list) {
                if (m.rank == MysticRank.RULER || m.rank == MysticRank.CABINET) continue;
                m.ageDays++;
                if (m.ageDays >= m.lifespan) {
                    onMysticKilled(level, m.id, "年迈隐退");
                    break; // At most 1 natural retirement per faction per council cycle
                }
            }
            int minTotal = doctrine(n).seatCount() + (n == ASTRAL ? 20 : 14);
            if (mysticsOf(n).size() < minTotal) {
                var fls = fleetsOf(n);
                var fl = fls.get(Math.floorMod((int) (now / COUNCIL_INTERVAL + n.ordinal()), fls.size()));
                int slot = Math.floorMod((int) mysticSerial, Math.max(1, fl.maxShips));
                createMystic(chart.seed ^ now, n, MysticRank.WARRIOR, "ship:" + fl.id + ":" + slot, null, -1, 1);
            }
        }

        void produce(HarborStyle n, Site site) {
            int[] goods = islandGoods(site);
            var yield = resourceYield(n, site);
            var l = ledger(n);
            int tenths = yield.recruitTenths + l.islandRecruitRemainder;
            int progress = yield.shipProgress + l.reserveShipProgress;
            l.islandRecruitRemainder = tenths % 10;
            l.reserveShipProgress = progress % 100;
            l.change(yield.silver, yield.supplies, tenths / 10, progress / 100);
            for (int good : goods) {
                int producer = exchange.corpForGood(good);
                int local = exchange.corpForNation(n, false);
                exchange.creditMonth(local, yield.silver * .32 / goods.length, null);
                exchange.creditMonth(producer, yield.silver * .20 / goods.length, null);
            }
        }

        void decidePolicy(HarborStyle n) {
            var l = ledger(n);
            var prior = l.stance;
            var marshal = officerOr(n, Office.MARSHAL, Office.ADMIRAL);
            var treasurer = officerOr(n, Office.TREASURER, Office.RULER);
            var admiral = officerOr(n, Office.ADMIRAL, Office.RULER);
            int wars = realms.warCount(n);
            int liquidity = 850 + (treasurer != null && treasurer.personality == Personality.MERCANTILE ? 200 : 0);
            if (n == CORSAIR) liquidity /= 2;
            HarborBank.nationalLoan(level,n,l,wars>0,home(n));
            int upkeep = 12 + wars * 10 + totalShips(n) * 2;
            if (l.treasury < liquidity || l.supplies < 180) {
                l.stance = Stance.AUSTERITY;
                l.change(-upkeep / 4, -Math.min(8, l.supplies / 10), l.army > 100 ? -3 : 0, 0);
                if (prior != l.stance || Math.floorMod(now / COUNCIL_INTERVAL, 4) == 0) {
                    var impacts = new ArrayList<Exchange.CorpImpact>();
                    nationalImpacts(impacts, n, -.028, -85, null);
                    exchange.scheduleNews(level, "财讯", chart.nations.get(n).name() + "削减舰队维护与驻军开支，优先保障军需。",
                        impacts, new int[]{6, 7}, -.022, false);
                }
                return;
            }
            l.change(-upkeep, -12 - 6 * wars, 0, 0);
            if (wars > 0 || l.army < 200 || supportsPolicy(n, Personality.DEFENSIVE) && readiness(n) < .5
                || marshal != null && marshal.personality == Personality.AGGRESSIVE && l.supplies >= 1100 && l.reserveShips < 5) {
                l.stance = Stance.MILITARY_BUILDUP;
                mobilize(n, marshal);
            } else if (n != ASTRAL && (supportsPolicy(n, Personality.AGGRESSIVE, Personality.OPPORTUNISTIC)
                || admiral != null && admiral.personality == Personality.OPPORTUNISTIC && l.supplies >= 1050)) {
                l.stance = Stance.EXPANSION;
            } else {
                l.stance = Stance.TRADE_BOOM;
            }
        }

        boolean supportsPolicy(HarborStyle n, Personality... personalities) {
            var positions = EnumSet.copyOf(Arrays.asList(personalities));
            if (hasRuler(n)) return positions.contains(ruler(n).personality);
            var staff = officersOf(n);
            return staff.stream().filter(o -> positions.contains(o.personality)).count() * 2 >= staff.size();
        }

        void mobilize(HarborStyle n, Officer marshal) {
            var l = ledger(n);
            int cmd = marshal == null ? 65 : marshal.command;
            int wantHull = l.reserveShips < 24 && l.treasury >= 1250 && l.supplies >= 280 ? 1 : 0;
            int recruits = l.army < 5000 && l.treasury >= 1100 && l.supplies >= 220
                ? Math.min(5000 - l.army, scale(12 + cmd / 10, n == NORTHERN ? 130 : 100)) : 0;
            int queued = 0;
            if (wantHull > 0 && !home(n).resource() && owner(home(n))==n) {
                var buildClass = l.treasury >= 3600 && !Navigation.hasActiveFlagship(level, n)
                    ? Armada.ShipClass.CRUISER : (l.treasury >= 2200 ? Armada.ShipClass.MEDIUM : Armada.ShipClass.SMALL);
                if (ShipConstruction.queueOrder(level, n, home(n), "", buildClass) > 0) queued = 1;
            }
            if (queued == 0 && recruits == 0) return;
            int buildCost = n == FOUNDRY ? 80 : 100;
            l.change(-queued * scale(380, buildCost) - recruits * 5, -queued * scale(82, buildCost) - recruits * 2, recruits, 0);
            var impacts = new ArrayList<Exchange.CorpImpact>();
            sectorImpacts(impacts, n, .032, queued * 160 + recruits * 5, queued > 0 ? "monthShips" : null, Sector.DEFENSE);
            String who = marshal == null ? "国防枢密院" : marshal.title + " " + marshal.name;
            exchange.scheduleNews(level, "军政", chart.nations.get(n).name() + "增编 " + recruits + " 名正规军"
                + (queued > 0 ? "并在船坞开工 1 艘新舰，" : "，") + who + "部署补给。",
                impacts, new int[]{5, 6}, .022, false);
        }

        void creditTrade(HarborStyle n, double revenue, String counter) {
            var impacts = new ArrayList<Exchange.CorpImpact>();
            sectorImpacts(impacts, n, 0, revenue, counter, Sector.TRADE, Sector.SHIPPING);
            impacts.forEach(i -> exchange.creditMonth(i.corp(), i.revenue(), i.counter()));
        }

        private void nationalImpacts(List<Exchange.CorpImpact> impacts, HarborStyle n,
                                     double shock, double revenue, String counter) {
            var matching = exchange.listedCorps().stream().filter(c -> c.nation == n).toList();
            for (var corp : matching) impacts.add(new Exchange.CorpImpact(corp.id, shock, revenue / matching.size(), counter));
        }

        private void sectorImpacts(List<Exchange.CorpImpact> impacts, HarborStyle n, double shock,
                                   double revenue, String counter, Sector... sectors) {
            var eligible = EnumSet.copyOf(Arrays.asList(sectors));
            var matching = exchange.listedCorps().stream().filter(c -> c.nation == n && eligible.contains(c.sector)).toList();
            for (var corp : matching) impacts.add(new Exchange.CorpImpact(corp.id, shock, revenue / matching.size(), counter));
            int fallback = exchange.corpForNation(n, false);
            if (matching.isEmpty() && fallback >= 0) impacts.add(new Exchange.CorpImpact(fallback, shock * .6, revenue, counter));
        }
    }

    int pirateThreat(Site site) { return site == null ? 0 : pirateThreat.getInt(site.key()); }

    private void changeThreat(Site site, int delta) {
        pirateThreat.putInt(site.key(), Math.clamp(pirateThreat(site) + delta, -32, 100));
        setDirty();
    }

    Fleet projection(HarborStyle nation, double x, double z, Armada.ShipClass shipClass, Map<String, Integer> projected) {
        return projectionNear(nation, x, z, Double.POSITIVE_INFINITY, shipClass, projected);
    }

    Fleet projectionNear(HarborStyle nation, double x, double z, double maxRadius, Armada.ShipClass shipClass, Map<String, Integer> projected) {
        return fleets.values().stream().filter(f -> f.nation == nation && f.status == FleetStatus.ACTIVE
                && projects(f, shipClass) && f.ships > projected.getOrDefault(f.id, 0)
                && Math.hypot(f.x - x, f.z - z) <= maxRadius)
            .min(Comparator.comparingDouble(f -> Math.hypot(f.x - x, f.z - z))).orElse(null);
    }

    Fleet anyNearbyFleet(HarborStyle nation, double x, double z, double maxRadius, Map<String, Integer> projected) {
        return fleets.values().stream().filter(f -> f.nation == nation && f.status == FleetStatus.ACTIVE
                && f.ships > projected.getOrDefault(f.id, 0)
                && Math.hypot(f.x - x, f.z - z) <= maxRadius)
            .min(Comparator.comparingDouble(f -> Math.hypot(f.x - x, f.z - z))).orElse(null);
    }

    Fleet nearestActiveFleetNear( double x, double z, double maxRadius, boolean includeCorsair) {
        return fleets.values().stream().filter(f -> (includeCorsair || f.nation != CORSAIR)
                && f.status == FleetStatus.ACTIVE && f.ships > 0
                && Math.hypot(f.x - x, f.z - z) <= maxRadius)
            .min(Comparator.comparingDouble(f -> Math.hypot(f.x - x, f.z - z))).orElse(null);
    }

    int nearbyFleetShips(HarborStyle nation, double x, double z, double maxRadius) {
        if (nation == null || nation == WILD) return 0;
        int sum = 0;
        for (var f : fleets.values()) {
            if (f.nation == nation && f.status == FleetStatus.ACTIVE && f.ships > 0
                && Math.hypot(f.x - x, f.z - z) <= maxRadius) sum += f.ships;
        }
        return sum;
    }

    Fleet nearestCorsairFleet(double x, double z, double maxRadius) {
        return fleets.values().stream().filter(f -> f.nation == CORSAIR && f.status == FleetStatus.ACTIVE
                && f.ships > 0 && Math.hypot(f.x - x, f.z - z) <= maxRadius)
            .min(Comparator.comparingDouble(f -> Math.hypot(f.x - x, f.z - z))).orElse(null);
    }

    /** 2.15.0 True when any non-Corsair faction strategic naval fleet is actively patrolling within maxRadius blocks. */
    boolean hasNearbyNavalPatrol(double x, double z, double maxRadius) {
        for (var f : fleets.values()) {
            if (f.nation == CORSAIR || f.status != FleetStatus.ACTIVE || f.ships <= 0) continue;
            if (Math.hypot(f.x - x, f.z - z) <= maxRadius) return true;
        }
        return false;
    }

    static Armada.ShipClass fleetClass(Fleet fleet) {
        if (fleet.hasFlagship) return Armada.ShipClass.FLAGSHIP;
        if (fleet.index == 1 || fleet.index == 2) return fleet.ships >= 3 ? Armada.ShipClass.CRUISER : Armada.ShipClass.MEDIUM;
        return Armada.ShipClass.SMALL;
    }

    static double fleetSpeedBlocksPerSec(Fleet fleet, double heading, long now) {
        double bps = Keel.cruisingSpeedBlocksPerSec(fleet.nation, fleetClass(fleet), heading, now);
        if (fleet.strength < 35) bps *= 0.55;
        return bps;
    }

    private static boolean projects(Fleet fleet, Armada.ShipClass shipClass) {
        return switch (shipClass) {
            case FLAGSHIP -> fleet.hasFlagship;
            case CRUISER, MEDIUM -> fleet.index == 1 || fleet.index == 2;
            case SMALL -> fleet.index >= 3;
        };
    }

    static void onCorporateReport(ServerLevel level, Corp corp, int pct, boolean annual) {
        var exchange = Exchange.get(level);
        if (!exchange.isListed(corp.id)) return;
        var quote = exchange.root.getList("corps", Tag.TAG_COMPOUND).getCompound(corp.id);
        onCorporateReport(level, corp, pct, annual, quote.getDouble(annual ? "yearRev" : "monthRev"));
    }

    static void onCorporateReport(ServerLevel level, Corp corp, int pct, boolean annual, double revenue) {
        var data = get(level);
        var l = data.ledger(corp.nation);
        int period = annual ? 3 : 1;
        boolean foundryDefense = corp.nation == FOUNDRY && corp.sector == Sector.DEFENSE;
        int payout = corp.nation == ASTRAL && corp.sector == Sector.ARCANE ? 130 : 100;
        int supplies = foundryDefense ? 135 : payout;
        if (pct >= 12) {
            int dividend = (int) Math.clamp(revenue * .035, 0, 280 * period);
            int hulls = 0;
            if (corp.sector == Sector.DEFENSE && pct >= 15) {
                int hundredths = period * (foundryDefense ? 135 : 100) + l.defenseReportShipRemainder;
                hulls = hundredths / 100;
                l.defenseReportShipRemainder = hundredths % 100;
                for (var f : data.fleets.values()) if (f.nation == corp.nation && f.ships > 0)
                    f.strength = Math.min(100, f.strength + scale(pct / 3 * period, foundryDefense ? 135 : 100));
            }
            l.change(scale((70 + pct * 8) * period + dividend, payout), scale((14 + pct * 2) * period, supplies),
                annual ? scale(pct / 2, payout) : 0, hulls);
        } else if (pct >= 4) {
            l.change(scale((25 + pct * 4) * period, payout), scale((5 + pct) * period, supplies), 0, 0);
        } else if (pct <= -4) {
            l.change(pct * 14 * period, pct * 5 * period, pct <= -10 ? pct * period : 0,
                annual && pct <= -10 && corp.sector == Sector.DEFENSE ? -1 : 0);
        } else return;
        data.setDirty();
    }

    static void onIslandRaid(ServerLevel level, Site site, int lost, double value) {
        var data = get(level);
        var realms = Realms.get(level);
        var owner = realms.owner(WorldChart.of(level.getSeed()), site);
        if (owner != null && owner.flag() == CORSAIR) return;
        int haul = (int) Math.clamp(value * .3, 0, 350);
        if (owner != null) {
            realms.adjustFactionStanding(CORSAIR, owner.flag(), -25);
            data.ledger(owner.flag()).change(-haul, -lost * 2, -lost / 5, 0);
            CorpGuilds.onShock(level, owner.flag(), 0.16, 0.15, "海盗袭港劫掠，码头船材损毁");
        }
        data.ledger(CORSAIR).change(scale(haul / 2, 145), scale(lost, 145), 0, 0);
        data.changeThreat(site, 16);
    }

    static void onShipSunk(ServerLevel level, Keel ship, HarborStyle nation) {
        if (ship.tag.hasUUID("owner") || nation == null || nation == WILD || ship.tag.getBoolean("strategicLoss") || ship.tag.getBoolean("exercise")) return;
        var data = get(level);
        if (!ship.tag.getString("voyageId").isEmpty()) {
            data.onVoyageSunk(level, ship.tag.getString("voyageId"));
        }
        if(ship.tag.getBoolean("landingCraft")){
            LandingCraft.sunk(ship);ship.tag.putBoolean("strategicLoss",true);return;
        }
        var f = data.fleets.get(ship.tag.getString("fleetId"));
        if (f != null && f.nation == nation && f.ships > 0) {
            f.suffer(1, 8, 12);
            data.ledger(nation).change(0, -24, 0, 0);
        } else {
            data.ledger(nation).change(0, -18, 0, -1);
        }
        ship.tag.putBoolean("strategicLoss", true);
        data.setDirty();
    }

    static void onTreasure(ServerLevel level, Site site, int silver) {
        if (site == null || silver <= 0) return;
        var owner = Realms.get(level).owner(WorldChart.of(level.getSeed()), site);
        if (owner == null) return;
        var data = get(level);
        int payout = owner.flag() == ASTRAL ? 130 : 100;
        data.ledger(owner.flag()).change(scale(silver, payout), scale(Math.min(35, silver / 10), payout), 0, 0);
        data.setDirty();
    }

    static void onBuildingCompleted(ServerLevel level, HarborStyle nation, Blueprint.Kind kind) {
        if (nation == null || nation == WILD) return;
        var data = get(level);
        int recruits = switch (kind) {
            case BARRACKS -> 22;
            case WALL, TOWER -> 10;
            default -> 0;
        };
        data.ledger(nation).change(kind == Blueprint.Kind.MARKET || kind == Blueprint.Kind.EXCHANGE ? 160 : 30,
            15 + kind.timber / 2 + kind.stone / 2, recruits, 0);
        data.setDirty();
    }

    static void onCityConquered(ServerLevel level, Site site, HarborStyle loser, HarborStyle winner) {
        if (loser == winner) return;
        var data = get(level);
        if (loser != null && loser != WILD) data.ledger(loser).change(-170, -85, 0, 0);
        if(winner!=null)data.ledger(winner).change(site.capital() ? 220 : 100, 55, 0, 0);
        var simulation = data.new Simulation(level, WorldTime.now(level));
        for (var o : data.officers.values()) {
            if (o.nation != loser && o.nation != winner || o.status == OfficerStatus.AT_SEA) continue;
            var base=simulation.home(o.nation);
            o.locationSite=simulation.owner(base)==o.nation?base.key():"";
        }
        if(loser!=null && loser!=WILD){
            var base=simulation.home(loser);
            for(var fleet:data.fleets.values())if(fleet.nation==loser){
                fleet.homeSite=simulation.owner(base)==loser?base.key():"";
                if(fleet.mission==Mission.RESUPPLY && site.key().equals(fleet.targetSite))simulation.returnHome(fleet);
            }
        }
        Commonwealth.strain(level,loser,site.capital()?30:site.resource()?6:12);
        Commonwealth.relocate(level,loser,WorldTime.now(level));
        Commonwealth.relocate(level,winner,WorldTime.now(level));
        TownRepair.markConquestDamage(level, site, level.getSeed() ^ WorldTime.now(level));
        data.setDirty();
    }
}
