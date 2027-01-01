package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.saveddata.SavedData;
import cn.archipelago.CivicLife.BuildingSlot;
import cn.archipelago.CivicLife.BuildingType;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.MarketMath.Corp;
import cn.archipelago.MarketMath.Sector;
import cn.archipelago.WorldChart.Site;

/**
 * 1.4.0 Living City Organizations & Dynamic Dockyard Supply Chain:
 * - Physical public headquarters for listed stock-market Corporations (CORP_HQ) and local
 *   Merchant Families / Gangs (GUILD_HALL) inside cities — freely enterable public buildings.
 * - Per-nation real-time naval material inventory (timber, iron, canvas, cannons) & dynamic
 *   price multiplier driven by wars, blockades, pirate raids, sieges, and corporate output.
 * - Powers both Corporate HQ business storefronts and one-click silver dockyard shipbuilding!
 */
final class CorpGuilds extends SavedData {
    private static final String SAVE_NAME = "archipelago_corpguilds";
    private static final Factory<CorpGuilds> FACTORY = new Factory<>(CorpGuilds::new, (t, r) -> new CorpGuilds(t));
    static final String CORP_PREFIX = "corphq:";
    static final String GUILD_PREFIX = "cityguild:";

    private static final int BASE_WOOD_SILVER = 3;
    private static final int BASE_IRON_SILVER = 9;
    private static final int BASE_CLOTH_SILVER = 6;
    private static final int BASE_CANNON_SILVER = 64;

    private static final Map<HarborStyle, String[]> LOCAL_GUILDS = Map.of(
        HarborStyle.SAKURA,   new String[]{"明州船帮世家", "掌柜世家 · 掌控东南船木与丝绸转运"},
        HarborStyle.SOUTHERN, new String[]{"孔塔里尼海商世家", "古老海贸家族 · 经营南海酒业与航运承保"},
        HarborStyle.NORTHERN, new String[]{"铁砧船匠行会", "北境工匠帮会 · 精通峡湾战船铸铁与盾甲"},
        HarborStyle.SAFFRON,  new String[]{"金驼商帮世家", "沙漠香料财阀 · 执掌远洋商驿与汇兑票号"},
        HarborStyle.LAGOON,   new String[]{"珊瑚采珠世家", "群岛渔民世族 · 掌控珍木船材与南珠航线"},
        HarborStyle.FOUNDRY,  new String[]{"黑烟炉火工团", "重工机械帮会 · 垄断蒸汽锅炉与舰炮铸造"},
        HarborStyle.WINDMILL, new String[]{"低地船东联合会", "联省商贾世家 · 掌控帆布工坊与东洋快船"},
        HarborStyle.NEUTRAL,  new String[]{"白鸥仲裁商会", "自由港名门商帮 · 主持国际停战调停与仓储"},
        HarborStyle.CORSAIR,  new String[]{"红骷髅黑市帮", "黑湾地下帮派 · 走私火药、赃货与冷门舰图"},
        HarborStyle.ASTRAL,   new String[]{"天驱典藏世家", "隐世秘仪家族 · 守护海图古籍与高阶秘材"}
    );

    static String guildName(HarborStyle style) {
        var pair = LOCAL_GUILDS.get(style);
        return pair != null ? pair[0] : "港埠商帮堂口";
    }

    static List<String> corpNamesFor(HarborStyle style) {
        var out = new ArrayList<String>();
        for (var c : MarketMath.CORPS) {
            if (c.nation == style) out.add(c.name);
        }
        return out;
    }

    final CompoundTag root;

    CorpGuilds() { this(new CompoundTag()); }
    CorpGuilds(CompoundTag t) { root = t; }

    static CorpGuilds get(ServerLevel l) {
        var data = l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
        data.ensureInit();
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag out, HolderLookup.Provider p) {
        return root.copy();
    }

    private void ensureInit() {
        var docks = Campaign.section(root, "docks");
        boolean changed = false;
        for (var n : Polity.NATIONS) {
            String k = n.getSerializedName();
            if (!docks.contains(k, 10)) {
                var d = new CompoundTag();
                int timber = switch (n) { case LAGOON, NORTHERN, SAKURA -> 380; case FOUNDRY -> 320; default -> 280; };
                int iron = switch (n) { case FOUNDRY -> 220; case NORTHERN, SAKURA -> 160; default -> 115; };
                int canvas = switch (n) { case WINDMILL -> 280; case NEUTRAL, SAKURA -> 220; default -> 160; };
                int cannons = switch (n) { case FOUNDRY -> 34; case SAKURA, SOUTHERN, NORTHERN -> 22; default -> 14; };
                d.putInt("timber", timber);
                d.putInt("iron", iron);
                d.putInt("canvas", canvas);
                d.putInt("cannons", cannons);
                d.putDouble("mult", 1.0);
                d.putString("note", "船坞备料正常");
                docks.put(k, d);
                changed = true;
            }
        }
        if (changed) setDirty();
    }

    CompoundTag dock(HarborStyle nation) {
        HarborStyle n = (nation == null || nation == HarborStyle.WILD) ? HarborStyle.NEUTRAL : nation;
        return Campaign.section(Campaign.section(root, "docks"), n.getSerializedName());
    }

    double priceMult(HarborStyle nation) {
        return Mth.clamp(dock(nation).getDouble("mult"), 0.72, 2.25);
    }

    /** Periodic replenishment synced with Polity strategic council & resource islands! */
    static void onStrategicCouncil(ServerLevel l, HarborStyle nation, int resourceCount, int wars, Polity.Stance stance) {
        var data = get(l);
        var d = data.dock(nation);
        int addWood = 28 + resourceCount * 8 + (nation == HarborStyle.LAGOON || nation == HarborStyle.SAKURA ? 16 : 0);
        int addIron = 12 + resourceCount * 4 + (nation == HarborStyle.FOUNDRY ? 22 : nation == HarborStyle.NORTHERN ? 10 : 0);
        int addCanvas = 18 + resourceCount * 5 + (nation == HarborStyle.WINDMILL ? 22 : nation == HarborStyle.NEUTRAL ? 10 : 0);
        int addCannons = 2 + (nation == HarborStyle.FOUNDRY ? 3 : nation == HarborStyle.SAKURA || nation == HarborStyle.NORTHERN ? 1 : 0);
        if (wars > 0) {
            addWood = Math.max(4, addWood - wars * 12);
            addIron = Math.max(2, addIron - wars * 8);
            addCanvas = Math.max(4, addCanvas - wars * 9);
            addCannons = Math.max(0, addCannons - wars);
        }
        d.putInt("timber", Math.clamp(d.getInt("timber") + addWood, 0, 750));
        d.putInt("iron", Math.clamp(d.getInt("iron") + addIron, 0, 420));
        d.putInt("canvas", Math.clamp(d.getInt("canvas") + addCanvas, 0, 520));
        d.putInt("cannons", Math.clamp(d.getInt("cannons") + addCannons, 0, 64));

        double cur = d.getDouble("mult");
        if (cur <= 0.1) cur = 1.0;
        double target = 1.0 + wars * 0.24
            + (stance == Polity.Stance.TRADE_BOOM ? -0.10 : stance == Polity.Stance.MILITARY_BUILDUP ? 0.14 : 0.0)
            + (d.getInt("iron") < 40 ? 0.22 : 0.0)
            + (d.getInt("timber") < 80 ? 0.16 : 0.0);
        double next = Mth.clamp(cur + (target - cur) * 0.35, 0.72, 2.25);
        d.putDouble("mult", next);
        if (wars > 0) d.putString("note", "战时军工征调，船材紧俏（" + String.format(Locale.ROOT, "%.2fx", next) + "）");
        else if (next <= 0.90) d.putString("note", "商路畅通，船材丰裕平价（" + String.format(Locale.ROOT, "%.2fx", next) + "）");
        else if (next >= 1.25) d.putString("note", "近期突发波动，码头建材溢价（" + String.format(Locale.ROOT, "%.2fx", next) + "）");
        else d.putString("note", "港口备料平稳（" + String.format(Locale.ROOT, "%.2fx", next) + "）");
        data.setDirty();
    }

    /** Called on wars, blockades, pirate raids, sieges, or shipwrecks to shock dockyard inventory & prices! */
    static void onShock(ServerLevel l, HarborStyle nation, double drainFrac, double priceBump, String reason) {
        if (nation == null || nation == HarborStyle.WILD) return;
        var data = get(l);
        var d = data.dock(nation);
        double keep = Mth.clamp(1.0 - drainFrac, 0.35, 1.0);
        d.putInt("timber", (int) Math.floor(d.getInt("timber") * keep));
        d.putInt("iron", (int) Math.floor(d.getInt("iron") * keep));
        d.putInt("canvas", (int) Math.floor(d.getInt("canvas") * keep));
        d.putInt("cannons", (int) Math.floor(d.getInt("cannons") * keep));
        double cur = d.getDouble("mult");
        if (cur <= 0.1) cur = 1.0;
        double next = Mth.clamp(cur + priceBump, 0.72, 2.25);
        d.putDouble("mult", next);
        if (reason != null && !reason.isEmpty()) {
            d.putString("note", reason + "（" + String.format(Locale.ROOT, "%.2fx", next) + "）");
        }
        data.setDirty();
    }

    /** Quotes real-time silver price for one-click dockyard shipbuilding using the nearest port's live stock. */
    record DockQuote(HarborStyle nation, String portName, int silverCost, double mult,
                     boolean hasStock, String shortageReason, int needWood, int needIron, int needCloth) {}

    static DockQuote quoteShip(ServerLevel l, ServerPlayer p, Slipway design) {
        var chart = WorldChart.of(l.getSeed());
        var port = chart.nearestPort(p.getX(), p.getZ(), 260.0);
        HarborStyle nation = HarborStyle.NEUTRAL;
        String portName = "公海临时船坞";
        if (port != null) {
            portName = port.name();
            var owner = Realms.get(l).owner(chart, port);
            nation = owner == null ? port.style() : owner.flag();
        }
        var data = get(l);
        var d = data.dock(nation);
        double mult = data.priceMult(nation);
        // Apply faction membership, Trade Pact, and Foundry doctrine discounts
        var realms = Realms.get(l);
        double discount = 1.0;
        if (realms.faction(p.getUUID()) == nation) discount *= 0.85;
        else if (realms.hasTradePact(p.getUUID(), nation)) discount *= 0.90;
        if (nation == HarborStyle.FOUNDRY) discount *= 0.88;
        int rawSilver = design.wood * BASE_WOOD_SILVER + design.iron * BASE_IRON_SILVER + design.cloth * BASE_CLOTH_SILVER;
        int finalSilver = Math.max(40, (int) Math.round(rawSilver * mult * discount));

        int curW = d.getInt("timber"), curI = d.getInt("iron"), curC = d.getInt("canvas");
        String shortage = "";
        if (curW < design.wood) shortage = "船木库存不足（余" + curW + "/需" + design.wood + "）";
        else if (curI < design.iron) shortage = "精铁库存不足（余" + curI + "/需" + design.iron + "）";
        else if (curC < design.cloth) shortage = "帆布库存不足（余" + curC + "/需" + design.cloth + "）";
        return new DockQuote(nation, portName, finalSilver, mult, shortage.isEmpty(), shortage,
            design.wood, design.iron, design.cloth);
    }

    /** Consumes player silver + real port dockyard material inventory and credits the local shipbuilding Corp! */
    static boolean purchaseDockBuild(ServerLevel l, ServerPlayer p, Slipway design) {
        var q = quoteShip(l, p, design);
        if (!q.hasStock()) {
            Campaign.msg(p, "【" + q.portName() + "】" + q.shortageReason() + "，请自带材料建造或前往库存充足的港口！");
            return false;
        }
        var camp = Campaign.get(l);
        var h = camp.hero(p.getUUID());
        if (!Campaign.pay(p, h, q.silverCost())) return false;
        var data = get(l);
        var d = data.dock(q.nation());
        d.putInt("timber", Math.max(0, d.getInt("timber") - q.needWood()));
        d.putInt("iron", Math.max(0, d.getInt("iron") - q.needIron()));
        d.putInt("canvas", Math.max(0, d.getInt("canvas") - q.needCloth()));
        // Large order gently tightens local dockyard pricing
        d.putDouble("mult", Mth.clamp(data.priceMult(q.nation()) + 0.04, 0.72, 2.25));
        data.setDirty();
        var ex = Exchange.get(l);
        int corpId = ex.corpForNation(q.nation(), true);
        if (corpId >= 0) ex.creditMonth(corpId, q.silverCost() * 0.85, "monthShips");
        Campaign.msg(p, "⚓ 已按【" + q.portName() + "】实时船坞价（" + String.format(Locale.ROOT, "%.2fx", q.mult())
            + "）支付 " + q.silverCost() + " 银币现造「" + design.name + "」（已消耗本港船坞备料）！");
        return true;
    }

    /** Populates 2 Listed Corporate HQ Directors + 1 Local Clan/Gang Leader inside public city buildings. */
    static void populateCity(ServerLevel l, Site site, List<BuildingSlot> slots, List<ServerPlayer> players,
                             Map<String, Folk> live, Set<String> active) {
        if (!site.capital()) return;
        var hqSlots = new ArrayList<BuildingSlot>();
        BuildingSlot guildSlot = null;
        for (var sl : slots) {
            if (sl.type() == BuildingType.CORP_HQ) hqSlots.add(sl);
            else if (sl.type() == BuildingType.GUILD_HALL && guildSlot == null) guildSlot = sl;
        }
        // 1. Spawn the nation's 2 listed stock-market Corporate HQ Directors
        var corps = nationCorps(site.style());
        for (int i = 0; i < Math.min(corps.size(), hqSlots.size()); i++) {
            Corp corp = corps.get(i);
            String key = CORP_PREFIX + corp.id + ":" + site.key();
            BlockPos pos = CivicLife.insideSlot(l, site, hqSlots.get(i));
            keepOrgNpc(l, site, key, pos, players, live, active, "🏢 " + corp.name + "总部 · 掌事", 5, i, site.style());
        }
        // 2. Spawn Local Merchant Family / Gang Leader in GUILD_HALL
        if (guildSlot != null) {
            String[] gInfo = LOCAL_GUILDS.getOrDefault(site.style(), new String[]{"港市商帮会馆", "本地行会"});
            String key = GUILD_PREFIX + site.key();
            BlockPos pos = CivicLife.insideSlot(l, site, guildSlot);
            keepOrgNpc(l, site, key, pos, players, live, active, "🏛 " + gInfo[0] + " · 话事人", 5, 2, site.style());
        }
    }

    private static List<Corp> nationCorps(HarborStyle style) {
        var out = new ArrayList<Corp>(2);
        for (var c : MarketMath.CORPS) if (c.nation == style) out.add(c);
        return out;
    }

    private static void keepOrgNpc(ServerLevel l, Site site, String key, BlockPos pos, List<ServerPlayer> players,
                                   Map<String, Folk> live, Set<String> active, String title, int tier, int idx, HarborStyle style) {
        var old = live.get(key);
        if (old != null && old.isAlive()) {
            if (players.stream().anyMatch(p -> p.distanceToSqr(old) <= 104 * 104)
                || pos != null && players.stream().anyMatch(p -> pos.distSqr(p.blockPosition()) <= 104 * 104)) {
                active.add(key);
            }
            return;
        }
        if (pos == null || l.getGameTime() % 40 != 0 || Campaign.get(l).cooling(key, l.getGameTime())) return;
        if (players.stream().noneMatch(p -> pos.distSqr(p.blockPosition()) <= 104 * 104)) return;
        var f = new Folk(Folk.TYPE.get(), l);
        f.site = site;
        f.key = key;
        f.home = pos;
        f.index = 80 + idx;
        f.customTitle = title;
        long seed = SeaTerrain.mix(l.getSeed() ^ key.hashCode(), site.x(), site.z());
        f.dress(Folk.Job.TRADE, style, Folk.identity(style, seed), tier, 0, seed);
        f.setCustomName(Component.literal(title + " · " + f.person).withStyle(ChatFormatting.GOLD));
        f.setCustomNameVisible(true);
        f.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, site.yaw(), 0);
        if (l.addFreshEntity(f)) {
            live.put(key, f);
            active.add(key);
        }
    }

    static boolean isOrgNpc(Folk f) {
        return f != null && (f.key.startsWith(CORP_PREFIX) || f.key.startsWith(GUILD_PREFIX));
    }

    static boolean handleTalk(ServerPlayer p, Folk f) {
        if (!isOrgNpc(f) || f.site == null) return false;
        if (f.key.startsWith(CORP_PREFIX)) {
            String[] parts = f.key.split(":");
            int corpId = Integer.parseInt(parts[1]);
            openCorpHQ(p, corpId, f.site);
            return true;
        }
        openCityGuild(p, f.site);
        return true;
    }

    static void openCorpHQ(ServerPlayer p, int corpId, Site site) {
        if (corpId < 0 || corpId >= MarketMath.CORPS.length) return;
        var l = p.serverLevel();
        var corp = MarketMath.CORPS[corpId];
        var ex = Exchange.get(l);
        var quote = ex.root.getList("corps", 10).getCompound(corpId);
        int priceDeci = quote.getInt("price");
        int prev = Math.max(1, quote.getInt("prevClose"));
        double pct = (priceDeci - prev) * 100.0 / prev;

        var data = get(l);
        var d = data.dock(corp.nation);
        double mult = data.priceMult(corp.nation);
        int woodP = Math.max(8, (int) Math.round(16 * BASE_WOOD_SILVER * mult));
        int ironP = Math.max(16, (int) Math.round(8 * BASE_IRON_SILVER * mult));
        int clothP = Math.max(12, (int) Math.round(12 * BASE_CLOTH_SILVER * mult));
        int cannonP = Math.max(24, (int) Math.round(BASE_CANNON_SILVER * mult));

        var v = new Bulletin("🏢 " + corp.name + "总部（" + corp.ticker + " · " + corp.sector.label + "）",
            String.format(Locale.ROOT, "实时股价 %.1f 银（%+.1f%%） · 本港船坞价 %.2fx · 公共建筑自由出入",
                priceDeci / 10.0, pct, mult));
        v.addRow("本国船坞库存概况",
            "船木 " + d.getInt("timber") + " · 精铁 " + d.getInt("iron") + " · 帆布 " + d.getInt("canvas")
                + " · 舰炮 " + d.getInt("cannons") + "  |  " + d.getString("note"),
            "", 0xff6fd1c4, -1, String.format(Locale.ROOT, "%.2fx", mult), false);

        // 1.9.5 Company-specific signature merchandise reflecting each enterprise's core business!
        addCompanySpecialties(v, corp, mult);

        // Business-aligned physical dockyard supplies linked to real nation dock stock
        v.addRow("🪵 采购船用原木 ×16（" + woodP + "银）", "库存 " + d.getInt("timber") + " · 造船与修船基料",
            "corp buy " + corpId + " timber", 0xffedc579, -1, "库存" + d.getInt("timber"), true);
        v.addRow("⛓ 采购精铁锭 ×8（" + ironP + "银）", "库存 " + d.getInt("iron") + " · 舰炮与装甲钢材",
            "corp buy " + corpId + " iron", 0xff9ec2d8, -1, "库存" + d.getInt("iron"), true);
        v.addRow("⛵ 采购舰用帆布(羊毛) ×12（" + clothP + "银）", "库存 " + d.getInt("canvas") + " · 制帆与索具",
            "corp buy " + corpId + " canvas", 0xff7ae3a0, -1, "库存" + d.getInt("canvas"), true);
        v.addRow("💣 采购现货舰炮 ×1（" + cannonP + "银）", "库存 " + d.getInt("cannons") + " · 甲板实装火炮",
            "corp buy " + corpId + " cannon", 0xffff8c66, -1, "库存" + d.getInt("cannons"), true);

        v.addRow("📈 打开证券交易所 · M", "交易 " + corp.ticker + " 股票与大宗商品期货", "market", 0xffedc579, -1, "股市", true);
        v.addRow("⚓ 船坞银币一键造船 · V", "可直接使用本港库存按当前价一键造船", "nav yard", 0xff6fd1c4, -1, "造船", true);
        v.open(p);
    }

    private static void addCompanySpecialties(Bulletin v, Corp corp, double mult) {
        int id = corp.id;
        int pSmall = Math.max(24, (int) Math.round(68 * mult));
        int pMed = Math.max(58, (int) Math.round(145 * mult));
        int pHigh = Math.max(120, (int) Math.round(265 * mult));
        switch (corp.ticker) {
            case "DN01" -> {
                v.addRow("🧵 锦缎双层快帆料 ×24（" + pSmall + "银）", "明州官织坊特供 · 红白丝绸帆布与细线",
                    "corp buy " + id + " silk_sail", 0xffffb884, -1, "官织特供", true);
                v.addRow("🛡 名匠·大宁明光锦甲（" + pHigh + "银）", "官坊精绣水师锦甲 · 轻灵抗浪",
                    "corp buy " + id + " ming_armor", 0xff7fd9ff, -1, "名匠胸甲", true);
            }
            case "DN02" -> {
                v.addRow("🔧 船政战损抢修包（" + pMed + "银）", "原木×24 + 精铁×6 + 帆布×8 整套海战抢修料",
                    "corp buy " + id + " repair_kit", 0xff7ae3a0, -1, "船政直供", true);
                v.addRow("⚔ 名匠·江南钢制长戟（" + pHigh + "银）", "江南船政厂精铸水师长兵",
                    "corp buy " + id + " daning_halberd", 0xffff9e7a, -1, "名匠兵刃", true);
            }
            case "LW01" -> {
                v.addRow("🍷 瓦伦陈年红酒桶（" + pMed + "银）", "犒劳战团全军 · 士气 +14 · 补给口粮 +25",
                    "corp buy " + id + " vintage_wine", 0xffff7aa2, -1, "犒军+士气", true);
                v.addRow("🍖 庄园精制军粮箱（" + pSmall + "银）", "瓦伦庄园腌肉干粮 · 战团口粮 +45",
                    "corp buy " + id + " feast_rations", 0xff9ee68c, -1, "+45口粮", true);
            }
            case "LW02" -> {
                v.addRow("🧭 远洋领航补给包（" + pMed + "银）", "望远镜 + 指南针 + 熟牛肉×16 + 火把×16",
                    "corp buy " + id + " voyage_kit", 0xff7fd9ff, -1, "航运套装", true);
                v.addRow("⚔ 名匠·南海贵族细剑（" + pHigh + "银）", "莱万特商船护卫军官佩剑",
                    "corp buy " + id + " rapier", 0xffedc579, -1, "名匠兵刃", true);
            }
            case "NS01" -> {
                v.addRow("⛏ 北境精铁大宗包（" + pMed + "银）", "精铁锭×16 + 煤炭×16 · 矿业源头批发价",
                    "corp buy " + id + " iron_bulk", 0xffb6d0e4, -1, "矿业批发", true);
                v.addRow("🔩 古铁核心 ×2（" + pMed + "银）", "深矿伴生非凡锻造灵材",
                    "corp buy " + id + " ancient_core", 0xffc69cff, -1, "矿脉秘材", true);
            }
            case "NS02" -> {
                v.addRow("🪓 名匠·诺斯钢制战斧（" + pHigh + "银）", "诺斯军械局重铸破盾战斧",
                    "corp buy " + id + " viking_axe", 0xffff8866, -1, "名匠兵刃", true);
                v.addRow("🔥 军用黑火药 ×16（" + Math.max(24, (int) Math.round(44 * mult)) + "银）", "军械局高纯舰炮火药",
                    "corp buy " + id + " powder", 0xffff6f6f, -1, "军工直供", true);
            }
            case "SF01" -> {
                v.addRow("🌙 名匠·巴尔卡钢制弯刀（" + pHigh + "银）", "沙漠商行精锻弧刃弯刀",
                    "corp buy " + id + " desert_scimitar", 0xffffbe66, -1, "名匠兵刃", true);
                v.addRow("🏺 异域香料秘匣（" + pMed + "银）", "迷雾残渣×2 + 定神灵剂×1 · 远洋珍稀香料提炼",
                    "corp buy " + id + " spice_mist", 0xffd2a6ff, -1, "香料秘材", true);
            }
            case "SF02" -> {
                v.addRow("📜 萨法尔皇家商业特许状（" + pHigh + "银）", "票号担保背书 · 萨法尔好感 +10 · 名望 +3（每日商帮名望上限4）",
                    "corp buy " + id + " charter", 0xffedc579, -1, "+好感名望", true);
                v.addRow("🪙 汇兑金条储备 ×8（" + pMed + "银）", "标准成色金锭 · 跨海硬通货",
                    "corp buy " + id + " gold_bullion", 0xffffdf66, -1, "金融贵金属", true);
            }
            case "NY01" -> {
                v.addRow("🦪 深渊珍品南珠 ×1（" + pHigh + "银）", "采珠行会深海采掘稀世秘材",
                    "corp buy " + id + " abyss_pearl", 0xff80f5e8, -1, "稀世秘材", true);
                v.addRow("💎 珊瑚大地灵晶 ×2（" + pMed + "银）", "群岛海底矿脉结晶 · 非凡晋升材料",
                    "corp buy " + id + " earth_crystal", 0xff7ae3a0, -1, "海岛秘材", true);
            }
            case "NY02" -> {
                v.addRow("🐟 远洋熏鱼军粮大包（" + pSmall + "银）", "战团口粮 +60 + 烤鳕鱼×16 · 远航必备",
                    "corp buy " + id + " sea_rations", 0xff7ae3a0, -1, "+60口粮", true);
                v.addRow("🌊 潮汐秘仪药剂 ×2（" + pMed + "银）", "南洋海祭调配水战灵剂",
                    "corp buy " + id + " tide_draught", 0xff72d5ff, -1, "海战灵剂", true);
            }
            case "LY01" -> {
                v.addRow("🔨 名匠·莱茵重型战锤（" + pHigh + "银）", "铁炉高炉精钢破甲战锤",
                    "corp buy " + id + " steel_hammer", 0xffff9966, -1, "名匠重兵", true);
                v.addRow("🛡 名匠·莱茵蒸汽重甲（" + pHigh + "银）", "抗火防爆 · 提升火器装填速度",
                    "corp buy " + id + " foundry_armor", 0xff9ec2d8, -1, "名匠胸甲", true);
            }
            case "LY02" -> {
                v.addRow("🔫 厂家直供·莱茵三管转轮铳（" + Math.max(260, (int) Math.round(340 * mult)) + "银）", "三发连射精密转轮手铳 · 附赠蒸汽弹×12",
                    "corp buy " + id + " revolver", 0xffff7055, -1, "军工旗舰", true);
                v.addRow("💥 穿甲蒸汽弹药箱（" + pMed + "银）", "蒸汽重弹×24 + 黑火药×12 · 重火器专用",
                    "corp buy " + id + " steam_ammo", 0xffffaa66, -1, "重弹补给", true);
            }
            case "ZL01" -> {
                v.addRow("⛵ 特级联省双层快帆布（" + pSmall + "银）", "白羊毛×24 + 细线×16 · 极速风帆用料",
                    "corp buy " + id + " premium_sail", 0xff9ef0c0, -1, "织造特供", true);
                v.addRow("🌫 顺风迷雾卷轴 ×2（" + pMed + "银）", "海雾脱战与护航灵符",
                    "corp buy " + id + " mist_scroll", 0xffb8e0ff, -1, "护航秘符", true);
            }
            case "ZL02" -> {
                v.addRow("⚔ 名匠·东洋商团细剑（" + pHigh + "银）", "联省东洋贸易公司护航佩剑",
                    "corp buy " + id + " rapier", 0xff7fd9ff, -1, "名匠兵刃", true);
                v.addRow("📜 东洋商社特许状（" + pHigh + "银）", "联省商会推荐信 · 泽兰好感 +10 · 名望 +3（每日商帮名望上限4）",
                    "corp buy " + id + " charter", 0xffedc579, -1, "+好感名望", true);
            }
            case "ZY01" -> {
                v.add("联合银行柜台","在码头办理存取款与借贷","bank open");
                v.addRow("📜 自由港公债凭证（" + pHigh + "银）", "交易所信用认购 · 名望 +3（每日商帮名望上限4） · 自由港好感 +10",
                    "corp buy " + id + " charter", 0xffedc579, -1, "+名望好感", true);
                v.addRow("🔭 商团观潮望远镜套组（" + pSmall + "银）", "望远镜 + 指南针 + 航海钟 · 远洋瞭望必备",
                    "corp buy " + id + " voyage_kit", 0xff6fd1c4, -1, "航海仪器", true);
            }
            case "ZY02" -> {
                v.addRow("🗡 名匠·水手海员弯刀（" + pMed + "银）", "自由港远洋船队制式接舷弯刀",
                    "corp buy " + id + " cutlass", 0xff7ae3a0, -1, "接舷名刃", true);
                v.addRow("🏹 名匠·船队重型长弓（" + pHigh + "银）", "甲板远程压制精制长弓 · 附箭矢×32",
                    "corp buy " + id + " longbow", 0xffffbe66, -1, "甲板长弓", true);
            }
            case "XD01" -> {
                v.addRow("🏴 黑市冷门舰船图纸盲盒（380银）", "黑湾承保行暗市特供 · 随机解锁势力战舰图纸",
                    "corp buy " + id + " blueprint", 0xffd066ff, -1, "暗市图纸", true);
                v.addRow("💣 走私星火炸弹 ×2（" + pMed + "银）", "高爆范围秘仪爆弹 · 破阵劫掠利器",
                    "corp buy " + id + " star_bomb", 0xffff6666, -1, "黑市违禁", true);
            }
            case "XD02" -> {
                v.addRow("🎁 劫掠名匠武器盲盒（" + pHigh + "银）", "黑湾自由贸易行销赃货箱 · 随机名匠/大师兵刃",
                    "corp buy " + id + " loot_crate", 0xffff85d0, -1, "赃货盲盒", true);
                v.addRow("🔥 烈性黑市火药 ×16（" + Math.max(22, (int) Math.round(40 * mult)) + "银）", "私掠船队专用高燃黑火药",
                    "corp buy " + id + " powder", 0xffff6f6f, -1, "黑市弹药", true);
            }
            case "GX01" -> {
                v.addRow("🗺 天驱秘仪海图（180银）", "标示隐世天驱总坛与群岛秘境航道",
                    "corp buy " + id + " astral_chart", 0xffc69cff, -1, "天驱秘图", true);
                v.addRow("🌫 隐修会迷雾卷轴 ×2（" + pMed + "银）", "遮蔽踪迹的秘仪海雾卷轴",
                    "corp buy " + id + " mist_scroll", 0xff9ec2ff, -1, "秘仪卷轴", true);
            }
            case "GX02" -> {
                v.addRow("✨ 灵性微尘 ×3（95银）", "天驱商社专供非凡启灵与晋升秘材",
                    "corp buy " + id + " essence", 0xffc69cff, -1, "秘仪核心", true);
                v.addRow("⚗ 秘仪战斗消耗礼盒（240银）", "定神灵剂 + 秘银剑油 + 护身符 + 灵针各×1",
                    "corp buy " + id + " occult_pack", 0xffd7a6ff, -1, "秘仪套装", true);
            }
            default -> {
                if (corp.sector == Sector.DEFENSE || corp.sector == Sector.CORSAIR) {
                    int gpP = Math.max(18, (int) Math.round(36 * mult));
                    v.addRow("🔥 采购军用火药 ×12（" + gpP + "银）", "弹药与炮弹核心补给",
                        "corp buy " + id + " powder", 0xffff6f6f, -1, "军工", true);
                } else if (corp.sector == Sector.ARCANE) {
                    v.addRow("✨ 采购灵性微尘 ×3（95银）", "秘仪商社非凡晋升材料",
                        "corp buy " + id + " essence", 0xffc69cff, -1, "秘仪", true);
                } else {
                    v.addRow("🍖 商社补给军粮箱（" + pSmall + "银）", "远航干粮 · 战团口粮 +40",
                        "corp buy " + id + " feast_rations", 0xff7ae3a0, -1, "+40口粮", true);
                }
            }
        }
    }

    private static ItemStack factionChestplate(HarborStyle style, int rank, Arsenal.Quality q) {
        var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
            Archipelago.ID, FactionGear.prefix(style.getSerializedName(), rank) + "_chestplate");
        var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.get(id);
        return Arsenal.applyQuality(new ItemStack(item == Items.AIR ? Items.IRON_CHESTPLATE : item), q);
    }

    static void openCityGuild(ServerPlayer p, Site site) {
        var l = p.serverLevel();
        var style = site.style();
        String[] gInfo = LOCAL_GUILDS.getOrDefault(style, new String[]{"港市商帮会馆", "本地行会"});
        var data = get(l);
        var d = data.dock(style);
        var polity = Polity.get(l);
        var doc = Polity.doctrine(style);

        var v = new Bulletin("🏛 " + site.name() + " · " + gInfo[0],
            gInfo[1] + " · 政体：" + doc.regime());
        v.addRow("本城政局与商帮动向",
            "内阁 " + polity.officersOf(style).size() + " 席 · 国策：" + polity.ledger(style).stance.label
                + " · 船坞行情：" + d.getString("note"),
            "", 0xffedc579, -1, doc.seatCount() + "席", false);
        v.addRow("🤝 赞助商帮扩充船坞备料（100银）",
            "为本国船坞立即补充 +36船木 / +14精铁 / +24帆布，并获得本国好感 +6 · 名望 +1（每日商帮名望上限4）",
            "corp sponsor " + style.getSerializedName(), 0xff7ae3a0, -1, "+备料", false);
        if (style == HarborStyle.NEUTRAL) {
            v.addRow("⚖ 自由港国际仲裁所（停战 8 折）",
                "自由港独立特权：在此调停与任意他国的敌对关系享 20% 赔款减免！",
                "dip open", 0xff6fd1c4, -1, "8折调停", false);
        }
        var corps = nationCorps(style);
        for (var c : corps) {
            v.addRow("🏢 前往查看 " + c.name + "（" + c.ticker + "）",
                "主营：" + c.sector.label + " · 采购船材与军械",
                "corp open " + c.id, 0xff9ec2d8, -1, c.ticker, true);
        }
        v.addRow("🕊 外交与条约总览", "查看各国同盟、战争与停战调停", "dip open", 0xff70e2cc, -1, "外交", true);
        v.open(p);
    }

    static int route(ServerPlayer p, String[] a) {
        var l = p.serverLevel();
        String verb = a.length > 1 ? a[1] : "";
        var chart = WorldChart.of(l.getSeed());
        var site = chart.nearestPort(p.getX(), p.getZ(), 260.0);
        if (verb.equals("open") && a.length >= 3) {
            openCorpHQ(p, Integer.parseInt(a[2]), site);
            return 1;
        }
        if (verb.equals("sponsor") && a.length >= 3) {
            var style = HarborStyle.CODEC.byName(a[2]);
            if (style == null || style == HarborStyle.WILD) return 0;
            var camp = Campaign.get(l);
            var h = camp.hero(p.getUUID());
            if (!Campaign.pay(p, h, 100)) return 0;
            var data = get(l);
            var d = data.dock(style);
            d.putInt("timber", Math.min(750, d.getInt("timber") + 36));
            d.putInt("iron", Math.min(420, d.getInt("iron") + 14));
            d.putInt("canvas", Math.min(520, d.getInt("canvas") + 24));
            d.putDouble("mult", Mth.clamp(data.priceMult(style) - 0.05, 0.72, 2.25));
            data.setDirty();
            Realms.get(l).adjustPlayerStanding(l, p.getUUID(), style, 6);
            int repGain = Reputation.corporate(l, h, 1);
            camp.setDirty();
            Campaign.msg(p, "🤝 已赞助本地商帮 100 银币！船坞备料增加，且本国好感 +6"
                + (repGain > 0 ? "、名望 +" + repGain : "（今日商帮名望已达上限）") + "！");
            if (site != null) openCityGuild(p, site);
            return 1;
        }
        if (verb.equals("buy") && a.length >= 4) {
            int corpId = Integer.parseInt(a[2]);
            if (corpId < 0 || corpId >= MarketMath.CORPS.length) return 0;
            var corp = MarketMath.CORPS[corpId];
            String itemKey = a[3];
            var data = get(l);
            var d = data.dock(corp.nation);
            double mult = data.priceMult(corp.nation);
            var camp = Campaign.get(l);
            var h = camp.hero(p.getUUID());
            int cost;
            List<ItemStack> rewards = new ArrayList<>();
            String stockKey = null;
            int stockNeed = 0;
            String customMsg = null;
            int pSmall = Math.max(24, (int) Math.round(68 * mult));
            int pMed = Math.max(58, (int) Math.round(145 * mult));
            int pHigh = Math.max(120, (int) Math.round(265 * mult));
            switch (itemKey) {
                case "timber" -> { cost = Math.max(8, (int) Math.round(16 * BASE_WOOD_SILVER * mult)); rewards.add(new ItemStack(Items.OAK_LOG, 16)); stockKey = "timber"; stockNeed = 16; }
                case "iron" -> { cost = Math.max(16, (int) Math.round(8 * BASE_IRON_SILVER * mult)); rewards.add(new ItemStack(Items.IRON_INGOT, 8)); stockKey = "iron"; stockNeed = 8; }
                case "canvas" -> { cost = Math.max(12, (int) Math.round(12 * BASE_CLOTH_SILVER * mult)); rewards.add(new ItemStack(Items.WHITE_WOOL, 12)); stockKey = "canvas"; stockNeed = 12; }
                case "cannon" -> { cost = Math.max(24, (int) Math.round(BASE_CANNON_SILVER * mult)); rewards.add(new ItemStack(Rig.GUN.get(), 1)); stockKey = "cannons"; stockNeed = 1; }
                case "powder" -> { cost = Math.max(22, (int) Math.round(42 * mult)); rewards.add(new ItemStack(Items.GUNPOWDER, 16)); }
                case "essence" -> { cost = 95; rewards.add(new ItemStack(OccultItems.ESSENCE_SHARD.get(), 3)); }
                case "silk_sail" -> { cost = pSmall; rewards.add(new ItemStack(Items.WHITE_WOOL, 16)); rewards.add(new ItemStack(Items.RED_WOOL, 8)); rewards.add(new ItemStack(Items.STRING, 12)); }
                case "ming_armor" -> { cost = pHigh; rewards.add(factionChestplate(HarborStyle.SAKURA, 3, Arsenal.Quality.EXQUISITE)); }
                case "repair_kit" -> { cost = pMed; rewards.add(new ItemStack(Items.OAK_LOG, 24)); rewards.add(new ItemStack(Items.IRON_INGOT, 6)); rewards.add(new ItemStack(Items.WHITE_WOOL, 8)); }
                case "daning_halberd" -> { cost = pHigh; rewards.add(Arsenal.applyQuality(new ItemStack(Arsenal.STEEL_HALBERD.get()), Arsenal.Quality.EXQUISITE)); }
                case "vintage_wine" -> {
                    cost = pMed;
                    if (!Campaign.pay(p, h, cost)) return 0;
                    Campaign.inc(h, "morale", 14);
                    h.putInt("morale", Math.min(100, h.getInt("morale")));
                    Campaign.inc(h, "rations", 25);
                    camp.setDirty();
                    Exchange.get(l).creditMonth(corpId, cost * 0.85, "monthVoyages");
                    Campaign.msg(p, "🍷 已购入瓦伦陈年红酒犒劳全军！战团士气 +14，口粮 +25！");
                    openCorpHQ(p, corpId, site);
                    return 1;
                }
                case "feast_rations" -> {
                    cost = pSmall;
                    if (!Campaign.pay(p, h, cost)) return 0;
                    Campaign.inc(h, "rations", 45);
                    camp.setDirty();
                    Exchange.get(l).creditMonth(corpId, cost * 0.85, "monthVoyages");
                    Campaign.msg(p, "🍖 已采购庄园精制军粮箱！战团口粮 +45！");
                    openCorpHQ(p, corpId, site);
                    return 1;
                }
                case "voyage_kit" -> { cost = pMed; rewards.add(new ItemStack(Items.SPYGLASS, 1)); rewards.add(new ItemStack(Items.COMPASS, 1)); rewards.add(new ItemStack(Items.COOKED_BEEF, 16)); rewards.add(new ItemStack(Items.TORCH, 16)); }
                case "rapier" -> { cost = pHigh; rewards.add(Arsenal.applyQuality(new ItemStack(Arsenal.STEEL_RAPIER.get()), Arsenal.Quality.EXQUISITE)); }
                case "iron_bulk" -> { cost = pMed; rewards.add(new ItemStack(Items.IRON_INGOT, 16)); rewards.add(new ItemStack(Items.COAL, 16)); }
                case "ancient_core" -> { cost = pMed; rewards.add(new ItemStack(OccultItems.ANCIENT_IRON_CORE.get(), 2)); }
                case "viking_axe" -> { cost = pHigh; rewards.add(Arsenal.applyQuality(new ItemStack(Arsenal.STEEL_BATTLEAXE.get()), Arsenal.Quality.EXQUISITE)); }
                case "desert_scimitar" -> { cost = pHigh; rewards.add(Arsenal.applyQuality(new ItemStack(Arsenal.STEEL_SCIMITAR.get()), Arsenal.Quality.EXQUISITE)); }
                case "spice_mist" -> { cost = pMed; rewards.add(new ItemStack(OccultItems.MIST_RESIDUE.get(), 2)); rewards.add(new ItemStack(OccultItems.CALMING_ELIXIR.get(), 1)); }
                case "charter" -> {
                    cost = pHigh;
                    if (!Campaign.pay(p, h, cost)) return 0;
                    Realms.get(l).adjustPlayerStanding(l, p.getUUID(), corp.nation, 10);
                    int repGain = Reputation.corporate(l, h, 3);
                    camp.setDirty();
                    Exchange.get(l).creditMonth(corpId, cost * 0.9, "monthVoyages");
                    Campaign.msg(p, "📜 已取得「" + corp.name + "」商业特许凭据！" + corp.polity + "好感 +10"
                        + (repGain > 0 ? "，名望 +" + repGain : "（今日商帮名望已达上限）") + "！");
                    openCorpHQ(p, corpId, site);
                    return 1;
                }
                case "gold_bullion" -> { cost = pMed; rewards.add(new ItemStack(Items.GOLD_INGOT, 8)); }
                case "abyss_pearl" -> { cost = pHigh; rewards.add(new ItemStack(OccultItems.ABYSS_PEARL.get(), 1)); }
                case "earth_crystal" -> { cost = pMed; rewards.add(new ItemStack(OccultItems.EARTH_CRYSTAL.get(), 2)); }
                case "sea_rations" -> {
                    cost = pSmall;
                    if (!Campaign.pay(p, h, cost)) return 0;
                    Campaign.inc(h, "rations", 60);
                    camp.setDirty();
                    var fish = new ItemStack(Items.COOKED_COD, 16);
                    if (!p.addItem(fish)) p.drop(fish, false);
                    Exchange.get(l).creditMonth(corpId, cost * 0.85, "monthVoyages");
                    Campaign.msg(p, "🐟 已采购远洋熏鱼军粮大包！战团口粮 +60 并获赠烤鳕鱼 ×16！");
                    openCorpHQ(p, corpId, site);
                    return 1;
                }
                case "tide_draught" -> { cost = pMed; rewards.add(new ItemStack(OccultItems.TIDE_DRAUGHT.get(), 2)); }
                case "steel_hammer" -> { cost = pHigh; rewards.add(Arsenal.applyQuality(new ItemStack(Arsenal.STEEL_WARHAMMER.get()), Arsenal.Quality.EXQUISITE)); }
                case "foundry_armor" -> { cost = pHigh; rewards.add(factionChestplate(HarborStyle.FOUNDRY, 3, Arsenal.Quality.EXQUISITE)); }
                case "revolver" -> { cost = Math.max(260, (int) Math.round(340 * mult)); rewards.add(new ItemStack(Firearms.REVOLVER.get(), 1)); rewards.add(new ItemStack(Firearms.STEAM_SLUG.get(), 12)); }
                case "steam_ammo" -> { cost = pMed; rewards.add(new ItemStack(Firearms.STEAM_SLUG.get(), 24)); rewards.add(new ItemStack(Items.GUNPOWDER, 12)); }
                case "premium_sail" -> { cost = pSmall; rewards.add(new ItemStack(Items.WHITE_WOOL, 24)); rewards.add(new ItemStack(Items.STRING, 16)); }
                case "mist_scroll" -> { cost = pMed; rewards.add(new ItemStack(OccultItems.MIST_SCROLL.get(), 2)); }
                case "cutlass" -> { cost = pMed; rewards.add(Arsenal.applyQuality(new ItemStack(Arsenal.NAVAL_CUTLASS.get()), Arsenal.Quality.EXQUISITE)); }
                case "longbow" -> { cost = pHigh; rewards.add(Arsenal.applyQuality(new ItemStack(Arsenal.HEAVY_LONGBOW.get()), Arsenal.Quality.EXQUISITE)); rewards.add(new ItemStack(Items.ARROW, 32)); }
                case "star_bomb" -> { cost = pMed; rewards.add(new ItemStack(OccultItems.STAR_BOMB.get(), 2)); }
                case "astral_chart" -> { cost = 180; rewards.add(new ItemStack(OccultItems.ASTRAL_CHART.get(), 1)); }
                case "occult_pack" -> {
                    cost = 240;
                    rewards.add(new ItemStack(OccultItems.CALMING_ELIXIR.get(), 1));
                    rewards.add(new ItemStack(OccultItems.MITHRIL_OIL.get(), 1));
                    rewards.add(new ItemStack(OccultItems.AEGIS_TALISMAN.get(), 1));
                    rewards.add(new ItemStack(OccultItems.SPIRIT_NEEDLE.get(), 1));
                }
                case "loot_crate" -> {
                    cost = pHigh;
                    var pool = List.of(Arsenal.STEEL_HALBERD.get(), Arsenal.STEEL_BATTLEAXE.get(),
                        Arsenal.STEEL_SCIMITAR.get(), Arsenal.STEEL_RAPIER.get(), Arsenal.STEEL_WARHAMMER.get(), Arsenal.NAVAL_CUTLASS.get());
                    var picked = pool.get(l.random.nextInt(pool.size()));
                    var qual = l.random.nextInt(4) == 0 ? Arsenal.Quality.MASTERWORK : Arsenal.Quality.EXQUISITE;
                    rewards.add(Arsenal.applyQuality(new ItemStack(picked), qual));
                    customMsg = "🎁 黑市盲盒开箱！获得「" + qual.label + "」" + rewards.getFirst().getHoverName().getString() + "！";
                }
                case "blueprint" -> {
                    cost = 380;
                    if (!Campaign.pay(p, h, cost)) return 0;
                    int type = 6 + l.random.nextInt(Armada.plans().length);
                    ShipBlueprints.unlock(l, p.getUUID(), type);
                    camp.setDirty();
                    Exchange.get(l).creditMonth(corpId, cost * 0.85, "monthVoyages");
                    Campaign.msg(p, "🏴 黑市交易成交！获得舰船图纸【" + Armada.plan(type).name() + "】！");
                    openCorpHQ(p, corpId, site);
                    return 1;
                }
                default -> { return 0; }
            }
            if (stockKey != null && d.getInt(stockKey) < stockNeed) {
                Campaign.msg(p, corp.name + "当前" + stockKey + "库存不足（余 " + d.getInt(stockKey) + " / 需 " + stockNeed + "），请等待船坞补货或转往他港！");
                return 0;
            }
            if (!Campaign.pay(p, h, cost)) return 0;
            if (stockKey != null) {
                d.putInt(stockKey, Math.max(0, d.getInt(stockKey) - stockNeed));
                data.setDirty();
            }
            for (var reward : rewards) {
                if (!p.addItem(reward)) p.drop(reward, false);
            }
            Exchange.get(l).creditMonth(corpId, cost * 0.8, "monthVoyages");
            MainQuest.onTrade(l, p.getUUID());
            l.playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.7f, 1.15f);
            if (customMsg != null) Campaign.msg(p, customMsg);
            else Campaign.msg(p, "🏢 已在「" + corp.name + "」以 " + cost + " 银购得 " + rewards.getFirst().getHoverName().getString()
                + (rewards.size() > 1 ? " 等套组货品" : " ×" + rewards.getFirst().getCount()) + "！");
            openCorpHQ(p, corpId, site);
            return 1;
        }
        return 0;
    }
}
