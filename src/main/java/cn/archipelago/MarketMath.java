package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.util.Mth;
import cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.IslandLayout.HarborStyle.*;

/**
 * Standalone quantitative market engine for Archipelago 0.7.0.
 * Prices are tracked in deci-silver (10 units = 1.0 silver) for exact integer accounting without float drift,
 * while continuous log-price dynamics use Ornstein-Uhlenbeck mean reversion, EWMA/GARCH volatility clustering,
 * square-root multi-agent order-flow impact, cost-of-carry futures basis convergence, and news jump-diffusion.
 */
final class MarketMath {
    static final int HISTORY = 32;
    static final long SLICE_TICKS = 200L;          // 10s per market microstructure slice
    static final long FUTURES_CYCLE = 120_000L;    // 5 Minecraft days per front-month futures contract
    static final long DIVIDEND_CYCLE = 144_000L;   // 6 Minecraft days per corporate dividend payout
    static final long MONTH_TICKS = 240_000L;
    private static final double COMMODITY_DEPTH = 104_000.0;
    private static final double IMPACT_SCALE = 0.09;
    static final int LOT_SIZE = 10;                // 1 futures contract = 10 crates of commodity

    static final class Good {
        final int id, baseDeci, islandA, islandB;
        final String code, name;
        final double elasticity, storage, baseVol;
        final HarborStyle chiefProducer;
        Good(int id, String code, String name, int baseDeci, double elasticity, double storage,
             double baseVol, HarborStyle chiefProducer, int islandA, int islandB) {
            this.id = id; this.code = code; this.name = name; this.baseDeci = baseDeci;
            this.elasticity = elasticity; this.storage = storage; this.baseVol = baseVol;
            this.chiefProducer = chiefProducer; this.islandA = islandA; this.islandB = islandB;
        }
    }

    static final Good[] GOODS = {
        new Good(0, "WINE",   "瓦伦红酒", 280, 0.52, 0.03, 0.038, SOUTHERN, 13, 3),
        new Good(1, "ORE",    "北境精铁", 320, 0.58, 0.02, 0.042, NORTHERN, 0, 1),
        new Good(2, "SILK",   "明州丝绸", 540, 0.48, 0.02, 0.036, SAKURA,   2, 7),
        new Good(3, "SPICE",  "萨法尔香料", 480, 0.55, 0.03, 0.046, SAFFRON,  13, 8),
        new Good(4, "PEARL",  "南洋南珠", 620, 0.50, 0.01, 0.048, LAGOON,   10, 6),
        new Good(5, "STEEL",  "莱茵重钢", 580, 0.62, 0.02, 0.044, FOUNDRY,  5, 9),
        new Good(6, "CANVAS", "泽兰帆布", 260, 0.54, 0.02, 0.035, WINDMILL, 4, 14),
        new Good(7, "GRAIN",  "军需粮草", 160, 0.68, 0.05, 0.040, LAGOON,   3, 6)
    };

    enum Sector { TRADE("商贸"), SHIPPING("航运"), DEFENSE("军工"), INDUSTRY("实业"), FINANCE("金融"), CORSAIR("私掠"), ARCANE("秘仪");
        final String label; Sector(String l){label=l;}
    }

    static final class Corp {
        final int id, baseDeci, outGood, inGood, liquidity;
        final String ticker, name, polity;
        final HarborStyle nation;
        final Sector sector;
        final double baseVol;
        Corp(int id, String ticker, String name, HarborStyle nation, String polity,
             Sector sector, int baseDeci, int outGood, int inGood, double baseVol, int liquidity) {
            this.id = id; this.ticker = ticker; this.name = name; this.nation = nation;
            this.polity = polity; this.sector = sector; this.baseDeci = baseDeci;
            this.outGood = outGood; this.inGood = inGood; this.baseVol = baseVol; this.liquidity = liquidity;
        }
    }

    // 20 listed corporations: 2 under each of the 10 polities (2.15.18: 25x capital depth)
    static final Corp[] CORPS = {
        new Corp(0,  "DN01", "明州官织坊",     SAKURA,   "大宁",           Sector.TRADE,    680, 2,  7, 0.036, 170_000),
        new Corp(1,  "DN02", "江南船政厂",     SAKURA,   "大宁",           Sector.DEFENSE,  820, 5,  1, 0.042, 160_000),
        new Corp(2,  "LW01", "瓦伦庄园酒业",   SOUTHERN, "莱万特王国",     Sector.TRADE,    520, 0,  7, 0.034, 155_000),
        new Corp(3,  "LW02", "南海联合航运",   SOUTHERN, "莱万特王国",     Sector.SHIPPING, 640, -1, 6, 0.044, 160_000),
        new Corp(4,  "NS01", "北境矿业公司",   NORTHERN, "诺斯王国",       Sector.INDUSTRY, 590, 1,  7, 0.038, 162_500),
        new Corp(5,  "NS02", "诺斯军械局",     NORTHERN, "诺斯王国",       Sector.DEFENSE,  740, 5,  1, 0.045, 147_500),
        new Corp(6,  "SF01", "巴尔卡香料商行", SAFFRON,  "萨法尔苏丹国",   Sector.TRADE,    660, 3, -1, 0.043, 145_000),
        new Corp(7,  "SF02", "萨法尔汇兑票号", SAFFRON,  "萨法尔苏丹国",   Sector.FINANCE,  780, -1,-1, 0.035, 180_000),
        new Corp(8,  "NY01", "椰林采珠行会",   LAGOON,   "南洋群岛同盟",   Sector.TRADE,    710, 4, -1, 0.048, 130_000),
        new Corp(9,  "NY02", "南洋渔粮公司",   LAGOON,   "南洋群岛同盟",   Sector.SHIPPING, 460, 7,  6, 0.039, 135_000),
        new Corp(10, "LY01", "铁炉冶炼公司",   FOUNDRY,  "莱茵工业同盟",   Sector.INDUSTRY, 850, 5,  1, 0.041, 175_000),
        new Corp(11, "LY02", "莱茵火炮制造厂", FOUNDRY,  "莱茵工业同盟",   Sector.DEFENSE,  920, 5,  1, 0.049, 155_000),
        new Corp(12, "ZL01", "泽兰帆布织造厂", WINDMILL, "泽兰联省公国",   Sector.INDUSTRY, 500, 6, -1, 0.034, 160_000),
        new Corp(13, "ZL02", "联省东洋贸易公司",WINDMILL,"泽兰联省公国",   Sector.SHIPPING, 880, -1, 6, 0.040, 182_500),
        new Corp(14, "ZY01", HarborBank.NAME, NEUTRAL, "自由港共和", Sector.FINANCE, 960, -1,-1, 0.011, 700_000),
        new Corp(15, "ZY02", "自由港远洋船运", NEUTRAL,  "自由港共和",     Sector.SHIPPING, 610, -1, 6, 0.045, 175_000),
        new Corp(16, "XD01", "黑湾海上承保行", CORSAIR,  "黑湾私掠团",     Sector.CORSAIR,  550, -1, 5, 0.064, 120_000),
        new Corp(17, "XD02", "黑湾自由贸易行", CORSAIR,  "黑湾私掠团",     Sector.CORSAIR,  430, 0, -1, 0.058, 115_000),
        new Corp(18, "GX01", "天驱海图测绘局", ASTRAL,   "天驱隐修会",       Sector.ARCANE,   730, 4,  3, 0.046, 135_000),
        new Corp(19, "GX02", "天驱药剂材料行", ASTRAL,   "天驱隐修会",       Sector.ARCANE,   840, 3,  1, 0.062, 127_500)
    };

    static final Corp[] IPO_POOL = {
        new Corp(-1, "DN03", "江南盐铁转运司", SAKURA, "大宁", Sector.SHIPPING, 660, -1, 1, .042, 150_000),
        new Corp(-1, "DN04", "明州瓷业公行", SAKURA, "大宁", Sector.TRADE, 550, -1, 6, .038, 132_500),
        new Corp(-1, "LW03", "瓦伦海事保行", SOUTHERN, "莱万特王国", Sector.FINANCE, 720, -1, -1, .040, 157_500),
        new Corp(-1, "LW04", "南海橄榄油坊", SOUTHERN, "莱万特王国", Sector.INDUSTRY, 470, -1, 7, .036, 120_000),
        new Corp(-1, "NS03", "峡湾船木局", NORTHERN, "诺斯王国", Sector.INDUSTRY, 560, -1, 1, .041, 137_500),
        new Corp(-1, "NS04", "北海远洋渔社", NORTHERN, "诺斯王国", Sector.SHIPPING, 490, 7, 6, .045, 122_500),
        new Corp(-1, "SF03", "巴尔卡宝石商社", SAFFRON, "萨法尔苏丹国", Sector.TRADE, 780, -1, 4, .049, 145_000),
        new Corp(-1, "SF04", "萨法尔商驿行", SAFFRON, "萨法尔苏丹国", Sector.TRADE, 510, 3, 7, .041, 127_500),
        new Corp(-1, "NY03", "南洋珍木船材行", LAGOON, "南洋群岛同盟", Sector.INDUSTRY, 590, -1, 5, .044, 135_000),
        new Corp(-1, "NY04", "珊瑚药材坊", LAGOON, "南洋群岛同盟", Sector.TRADE, 620, -1, 4, .048, 125_000),
        new Corp(-1, "LY03", "铁炉机车工坊", FOUNDRY, "莱茵工业同盟", Sector.INDUSTRY, 840, -1, 5, .046, 160_000),
        new Corp(-1, "LY04", "莱茵蒸汽涡轮社", FOUNDRY, "莱茵工业同盟", Sector.INDUSTRY, 900, -1, 1, .050, 155_000),
        new Corp(-1, "ZL03", "泽兰海事保行", WINDMILL, "泽兰联省公国", Sector.FINANCE, 690, -1, -1, .039, 152_500),
        new Corp(-1, "ZL04", "低地捕鲸社", WINDMILL, "泽兰联省公国", Sector.SHIPPING, 580, -1, 6, .047, 130_000),
        new Corp(-1, "ZY03", "自由港仓单贴现行", NEUTRAL, "自由港共和", Sector.FINANCE, 760, -1, -1, .033, 175_000),
        new Corp(-1, "ZY04", "自由港船坞联社", NEUTRAL, "自由港共和", Sector.SHIPPING, 700, -1, 5, .042, 160_000),
        new Corp(-1, "XD03", "黑湾私掠补给行", CORSAIR, "黑湾私掠团", Sector.CORSAIR, 480, 7, 6, .057, 117_500),
        new Corp(-1, "XD04", "暗礁黑市行", CORSAIR, "黑湾私掠团", Sector.CORSAIR, 450, -1, 3, .061, 112_500),
        new Corp(-1, "GX03", "天驱天文镜坊", ASTRAL, "天驱隐修会", Sector.ARCANE, 680, -1, 4, .048, 132_500),
        new Corp(-1, "GX04", "天驱秘银工坊", ASTRAL, "天驱隐修会", Sector.ARCANE, 810, -1, 1, .055, 130_000)
    };

    static Corp corpMeta(CompoundTag tag) {
        return new Corp(tag.getInt("id"), tag.getString("ticker"), tag.getString("name"),
            HarborStyle.CODEC.byName(tag.getString("nation")), tag.getString("polity"),
            Sector.valueOf(tag.getString("sector")), tag.getInt("baseDeci"), tag.getInt("outGood"),
            tag.getInt("inGood"), tag.getDouble("baseVol"), tag.getInt("liquidity"));
    }

    private static void fillCorpMeta(CompoundTag tag, Corp corp, int id) {
        var defaults = new CompoundTag();
        defaults.putString("ticker", corp.ticker);
        defaults.putString("name", corp.name);
        defaults.putString("nation", corp.nation.getSerializedName());
        defaults.putString("polity", corp.polity);
        defaults.putString("sector", corp.sector.name());
        defaults.putInt("baseDeci", corp.baseDeci);
        defaults.putInt("outGood", corp.outGood);
        defaults.putInt("inGood", corp.inGood);
        defaults.putDouble("baseVol", corp.baseVol);
        defaults.putInt("liquidity", corp.liquidity);
        defaults.putBoolean("listed", true);
        defaults.putInt("weakMonths", 0);
        defaults.putBoolean("stWarn", false);
        defaults.putString("delistReason", "");
        for (String key : defaults.getAllKeys()) {
            if (!tag.contains(key)) tag.put(key, defaults.get(key));
        }
        tag.putInt("id", id);
    }

    static CompoundTag newCorp(Corp corp, int id) {
        var tag = new CompoundTag();
        fillCorpMeta(tag, corp, id);
        tag.putInt("price", corp.baseDeci);
        tag.putInt("open", corp.baseDeci);
        tag.putInt("prevClose", corp.baseDeci);
        tag.putInt("fair", corp.baseDeci);
        tag.putDouble("vol", corp.baseVol);
        tag.putIntArray("hist", fillHistory(corp.baseDeci));
        tag.putString("lastReport", "首期经营中，静候月末财报");
        resetMonth(tag);
        resetYear(tag);
        initSliceFlow(tag, corp.baseDeci, corp.liquidity * .008, corp.liquidity * .013, corp.liquidity * .004, id);
        return tag;
    }

    private static void migrateCorps(CompoundTag root) {
        var corps = root.getList("corps", 10);
        for (int id = 0; id < corps.size(); id++) {
            var tag = corps.getCompound(id);
            Corp defaults = id < CORPS.length ? CORPS[id] : null;
            if (defaults == null) {
                for (var candidate : IPO_POOL) {
                    if (candidate.ticker.equals(tag.getString("ticker"))) {
                        defaults = candidate;
                        break;
                    }
                }
            }
            if (defaults != null) {
                fillCorpMeta(tag, defaults, id);
                if (tag.getInt("liquidity") < defaults.liquidity) {
                    tag.putInt("liquidity", defaults.liquidity);
                    if (tag.getBoolean("listed")) {
                        initSliceFlow(tag, Math.max(25, tag.getInt("price")),
                            defaults.liquidity * .008, defaults.liquidity * .013, defaults.liquidity * .004, id);
                    }
                }
            }
            if (tag.getInt("prevClose") <= 0) {
                tag.putInt("prevClose", tag.getInt("open") > 0 ? tag.getInt("open") : tag.getInt("price"));
            }
            if (tag.getInt("turnover") == 0 && tag.getBoolean("listed")) {
                int liquidity = tag.getInt("liquidity");
                initSliceFlow(tag, tag.getInt("price"), liquidity * .008, liquidity * .013, liquidity * .004, id);
            }
        }
        var goods = root.getList("goods", 10);
        for (var g : GOODS) {
            var tag = goods.getCompound(g.id);
            if (tag.getInt("spotPrevClose") <= 0) {
                tag.putInt("spotPrevClose", tag.getInt("open") > 0 ? tag.getInt("open") : tag.getInt("spot"));
            }
            if (tag.getInt("futPrevClose") <= 0) {
                tag.putInt("futPrevClose", tag.getInt("futOpen") > 0 ? tag.getInt("futOpen") : tag.getInt("fut"));
            }
            if (tag.getInt("turnover") < 50_000) initSliceFlow(tag, Math.max(20, tag.getInt("fut")), 1240, 3400, 880, g.id);
        }
        var syndicates = root.getList("syndicates", 10);
        for (var syn : SYNDICATES) {
            if (syn.id < syndicates.size()) {
                var st = syndicates.getCompound(syn.id);
                st.putString("name", syn.name);
                if (st.getInt("cash") < syn.baseCapital) st.putInt("cash", syn.baseCapital);
            }
        }
    }

    static void migrateCapitalScale(CompoundTag root) {
        migrateCorps(root);
    }

    static final class Syndicate {
        final int id, baseCapital;
        final String name;
        final Sector focusA, focusB;
        Syndicate(int id, String name, Sector focusA, Sector focusB, int baseCapital) {
            this.id = id; this.name = name; this.focusA = focusA; this.focusB = focusB; this.baseCapital = baseCapital;
        }
    }
    static final Syndicate[] SYNDICATES = {
        new Syndicate(0, "自由港银团",     Sector.FINANCE,  Sector.SHIPPING, 6_000_000),
        new Syndicate(1, "明州皇商行",     Sector.TRADE,    Sector.DEFENSE,  5_250_000),
        new Syndicate(2, "南海商会",       Sector.TRADE,    Sector.SHIPPING, 4_875_000),
        new Syndicate(3, "莱茵工业财团",   Sector.INDUSTRY, Sector.DEFENSE,  5_625_000),
        new Syndicate(4, "泽兰海事信托",   Sector.ARCANE,   Sector.CORSAIR,  4_375_000)
    };

    static void initState(CompoundTag root, long gameTime) {
        if (root.getBoolean("ready")) {
            migrateCorps(root);
            if (!root.contains("reportTick")) initReporting(root, gameTime);
            var syndicates = root.getList("syndicates", 10);
            for (var syn : SYNDICATES) syndicates.getCompound(syn.id).putString("name", syn.name);
            return;
        }
        root.putBoolean("ready", true);
        root.putLong("lastSlice", gameTime);
        root.putLong("expiryTick", ((gameTime / FUTURES_CYCLE) + 1) * FUTURES_CYCLE);
        root.putLong("dividendTick", ((gameTime / DIVIDEND_CYCLE) + 1) * DIVIDEND_CYCLE);
        root.putInt("contractSeq", 1);

        var goodsTag = new ListTag();
        for (var g : GOODS) {
            var t = new CompoundTag();
            t.putInt("spot", g.baseDeci);
            t.putInt("open", g.baseDeci);
            t.putInt("spotPrevClose", g.baseDeci);
            t.putInt("fut", (int) Math.round(g.baseDeci * (1.0 + g.storage * 0.5)));
            t.putInt("futOpen", t.getInt("fut"));
            t.putInt("futPrevClose", t.getInt("fut"));
            t.putDouble("vol", g.baseVol);
            t.putDouble("shock", 0.0);
            t.putDouble("supply", 1000.0);
            t.putDouble("demand", 1000.0);
            t.putIntArray("spotHist", fillHistory(g.baseDeci));
            t.putIntArray("futHist", fillHistory(t.getInt("fut")));
            t.putInt("fairFut", t.getInt("fut"));
            initSliceFlow(t, t.getInt("fut"), 1240, 3400, 880, g.id);
            goodsTag.add(t);
        }
        root.put("goods", goodsTag);

        var corpsTag = new ListTag();
        for (var c : CORPS) corpsTag.add(newCorp(c, c.id));
        root.put("corps", corpsTag);

        var synds = new ListTag();
        for (var s : SYNDICATES) {
            var t = new CompoundTag();
            t.putString("name", s.name);
            t.putInt("cash", s.baseCapital);
            t.putInt("targetCorp", -1);
            t.putInt("stance", 0);
            synds.add(t);
        }
        root.put("syndicates", synds);
        initReporting(root, gameTime);
    }

    private static void initReporting(CompoundTag root, long gameTime) {
        root.putLong("reportTick", ((gameTime / MONTH_TICKS) + 1) * MONTH_TICKS);
        root.putInt("monthSeq", 0);
        var corps = root.getList("corps", 10);
        for (int i = 0; i < corps.size(); i++) {
            var ct = corps.getCompound(i);
            if (!ct.getBoolean("listed")) continue;
            resetMonth(ct);
            resetYear(ct);
            if (!ct.contains("lastReport")) ct.putString("lastReport", "首期经营中，静候月末财报");
        }
    }

    static void resetMonth(CompoundTag ct) {
        ct.putDouble("monthRev", 0.0);
        ct.putInt("monthVoyages", 0);
        ct.putInt("monthShips", 0);
        ct.putInt("monthBuilds", 0);
        ct.putInt("monthWars", 0);
        ct.putInt("monthRaids", 0);
        ct.putInt("monthFinds", 0);
        ct.putInt("monthStartPrice", ct.getInt("price"));
    }

    static void resetYear(CompoundTag ct) {
        ct.putDouble("yearRev", 0);
        for (String field : new String[]{"yearShips", "yearWars", "yearRaids", "yearFinds", "yearGrowth", "yearMonths"}) {
            ct.putInt(field, 0);
        }
    }

    static void accumulateYear(CompoundTag ct, int growth) {
        ct.putDouble("yearRev", ct.getDouble("yearRev") + ct.getDouble("monthRev"));
        for (String event : new String[]{"Ships", "Wars", "Raids", "Finds"}) {
            ct.putInt("year" + event, ct.getInt("year" + event) + ct.getInt("month" + event));
        }
        ct.putInt("yearGrowth", ct.getInt("yearGrowth") + growth);
        ct.putInt("yearMonths", ct.getInt("yearMonths") + 1);
    }

    private static int[] fillHistory(int val) {
        int[] h = new int[HISTORY];
        Arrays.fill(h, val);
        return h;
    }

    static int[] pushHistory(int[] old, int next) {
        int[] res = new int[HISTORY];
        if (old.length >= HISTORY) {
            System.arraycopy(old, old.length - HISTORY + 1, res, 0, HISTORY - 1);
        } else {
            Arrays.fill(res, next);
        }
        res[HISTORY - 1] = next;
        return res;
    }

    /**Time-to-maturity fraction tau in [0.0, 1.0] for the front-month futures contract. */
    static double tau(CompoundTag root, long now) {
        long rem = Math.max(0L, root.getLong("expiryTick") - now);
        return Mth.clamp(rem / (double) FUTURES_CYCLE, 0.0, 1.0);
    }

    /**
     * Advance one market microstructure slice:
     * 1) Update commodity spot prices (OU mean reversion to D/S equilibrium + order flow + shock + GARCH vol)
     * 2) Update commodity futures prices (Cost-of-carry + convenience yield + agent hedging/speculation + basis convergence)
     * 3) Update listed corporate intrinsic fundamentals & 4-agent order-flow price formation
     */
    static void stepSlice(CompoundTag root, long now, double[] polityHealth, Random rng) {
        var goodsTag = root.getList("goods", 10);
        var corpsTag = root.getList("corps", 10);
        var syndsTag = root.getList("syndicates", 10);
        double tau = tau(root, now);

        // Rotate syndicate active campaign occasionally
        if (rng.nextInt(18) == 0) {
            int si = rng.nextInt(SYNDICATES.length);
            var st = syndsTag.getCompound(si);
            var syn = SYNDICATES[si];
            List<Integer> pool = new ArrayList<>();
            for (int id = 0; id < corpsTag.size(); id++) {
                var quote = corpsTag.getCompound(id);
                if (!quote.getBoolean("listed")) continue;
                var c = corpMeta(quote);
                if (c.sector == syn.focusA || c.sector == syn.focusB) pool.add(id);
            }
            if (!pool.isEmpty()) {
                int pick = pool.get(rng.nextInt(pool.size()));
                var ct = corpsTag.getCompound(pick);
                double misprice = (ct.getInt("fair") - ct.getInt("price")) / (double) Math.max(10, ct.getInt("price"));
                st.putInt("targetCorp", pick);
                st.putInt("stance", misprice >= -0.04 ? 1 : -1);
            }
        }

        // 1 & 2: Commodity Spot & Futures evolution
        int[] spotNow = new int[GOODS.length];
        for (int i = 0; i < GOODS.length; i++) {
            var g = GOODS[i];
            var gt = goodsTag.getCompound(i);
            double sup = Math.max(120.0, gt.getDouble("supply"));
            double dem = Math.max(120.0, gt.getDouble("demand"));
            double ratio = Mth.clamp(dem / sup, 0.35, 3.20);
            double eqPrice = Mth.clamp(g.baseDeci * Math.pow(ratio, g.elasticity), g.baseDeci * 0.35, g.baseDeci * 3.80);

            int prevSpot = Math.max(20, gt.getInt("spot"));
            double vol = Mth.clamp(gt.getDouble("vol"), g.baseVol * 0.5, g.baseVol * 3.5);
            double pFlow = gt.getDouble("playerSpotFlow");
            double shock = gt.getDouble("shock");

            double merchFlow = 10_400.0 * Math.log(eqPrice / prevSpot);
            double dLogSpot = 0.14 * Math.log(eqPrice / prevSpot)
                + sqrtImpact(pFlow + merchFlow, COMMODITY_DEPTH, IMPACT_SCALE)
                + shock * 0.45
                + vol * 0.28 * Mth.clamp(rng.nextGaussian(), -2.8, 2.8);
            dLogSpot = Mth.clamp(dLogSpot, -0.18, 0.18);

            int nextSpot = Mth.clamp((int) Math.round(prevSpot * Math.exp(dLogSpot)),
                (int) (g.baseDeci * 0.30), (int) (g.baseDeci * 4.20));
            if (nextSpot == prevSpot && Math.abs(dLogSpot) > 0.004) {
                nextSpot = Math.max(20, prevSpot + (dLogSpot > 0 ? 1 : -1));
            }
            spotNow[i] = nextSpot;

            // EWMA / GARCH(1,1) volatility update
            double newVol = Math.sqrt(0.12 * g.baseVol * g.baseVol + 0.26 * dLogSpot * dLogSpot + 0.62 * vol * vol);
            gt.putDouble("vol", Mth.clamp(newVol, g.baseVol * 0.5, g.baseVol * 3.5));
            gt.putInt("spot", nextSpot);
            gt.putDouble("shock", shock * 0.62);
            gt.putDouble("playerSpotFlow", pFlow * 0.30);
            // Gently relax macro supply/demand back toward baseline while keeping regional imbalances
            gt.putDouble("supply", sup + (1000.0 - sup) * 0.04);
            gt.putDouble("demand", dem + (1000.0 - dem) * 0.04);
            gt.putIntArray("spotHist", pushHistory(gt.getIntArray("spotHist"), nextSpot));

            // Futures cost-of-carry + convenience yield + multi-agent futures flow + basis convergence
            double convYield = ratio > 1.0 ? 0.20 * Math.log(ratio) : 0.0;
            double carry = 0.03 + g.storage - convYield;
            double fairFut = nextSpot * Math.exp(carry * tau);

            int prevFut = Math.max(20, gt.getInt("fut"));
            double basisPull = (0.16 + 0.78 * Math.pow(1.0 - tau, 2)) * Math.log(fairFut / prevFut);
            double futPFlow = gt.getDouble("playerFutFlow");
            double basisGap = Math.log(fairFut / prevFut);
            double strategicFlow = (i == 1 || i == 5 || i == 7) ? 4_800.0 * Math.max(0.0, ratio - 1.1) : 0.0;
            double hedgerFlow = 10_800.0 * basisGap + merchFlow * 0.25;
            double arbitrageFlow = (8_400.0 + 13_200.0 * (1.0 - tau)) * basisGap;
            double specFlow = shock * 4_400.0 + 1_600.0 * dLogSpot;
            double dLogFut = basisPull
                + sqrtImpact(futPFlow + strategicFlow + hedgerFlow + arbitrageFlow + specFlow,
                    COMMODITY_DEPTH, IMPACT_SCALE)
                + shock * 0.52
                + newVol * 0.32 * Mth.clamp(rng.nextGaussian(), -2.8, 2.8);
            dLogFut = Mth.clamp(dLogFut, -0.20, 0.20);

            int nextFut = tau <= 0.01 ? nextSpot : Mth.clamp((int) Math.round(prevFut * Math.exp(dLogFut)),
                (int) (g.baseDeci * 0.28), (int) (g.baseDeci * 4.50));
            gt.putInt("fut", nextFut);
            gt.putInt("fairFut", (int) Math.round(fairFut));
            gt.putDouble("playerFutFlow", futPFlow * 0.25);
            gt.putDouble("futAgentFlow", strategicFlow + hedgerFlow + arbitrageFlow + specFlow);
            var institutions = new OrderFlow(1240.0);
            institutions.add(strategicFlow);
            var merchants = new OrderFlow(3400.0);
            merchants.add(hedgerFlow);
            merchants.add(arbitrageFlow);
            var retail = new OrderFlow(880.0);
            retail.add(specFlow);
            writeSliceFlow(gt, prevFut, institutions, merchants, retail);
            gt.putIntArray("futHist", pushHistory(gt.getIntArray("futHist"), nextFut));
        }

        // Exchange and remittance fees support ZY01 and SF02 (scaled to 25x capital depth)
        double turnoverBoost = Mth.clamp(root.getDouble("sliceVolume") / 50_000.0, 0.0, 0.25);
        root.putDouble("sliceVolume", root.getDouble("sliceVolume") * 0.5);

        // 3: Corporate Intrinsic Valuation & 4-Agent Order Flow (Consortium, Faction, Retail, Player)
        for (int i = 0; i < corpsTag.size(); i++) {
            var ct = corpsTag.getCompound(i);
            if (!ct.getBoolean("listed")) continue;
            var c = corpMeta(ct);
            int prev = Math.max(25, ct.getInt("price"));
            double health = polityHealth != null && c.nation.ordinal() < polityHealth.length
                ? polityHealth[c.nation.ordinal()] : 1.0;

            double marginMult = 1.0;
            if (c.outGood >= 0) {
                marginMult += 0.42 * (spotNow[c.outGood] / (double) GOODS[c.outGood].baseDeci - 1.0);
            }
            if (c.inGood >= 0) {
                marginMult -= 0.18 * (spotNow[c.inGood] / (double) GOODS[c.inGood].baseDeci - 1.0);
            }
            if (c.sector == Sector.FINANCE) marginMult += turnoverBoost;

            double ops = ct.getDouble("ops");
            double intrinsic = c.baseDeci * Mth.clamp(health * marginMult + ops * 0.015, 0.35, 3.60);
            int fair = Math.max(30, (int) Math.round(intrinsic));
            ct.putInt("fair", fair);
            ct.putDouble("ops", ops * 0.94);

            // Institutional orders grow when market price leaves the fair-value band.
            double valGap = Math.log(fair / (double) prev);
            double deviation = prev / (double) fair - 1.0;
            double stabilization = -Math.signum(deviation) * Math.max(0.0, Math.abs(deviation) - 0.08);
            double flowC = c.liquidity * (0.12 * valGap + 1.05 * stabilization);
            var institutions = new OrderFlow(c.liquidity * 0.008);
            institutions.add(flowC);
            for (int si = 0; si < syndsTag.size(); si++) {
                var st = syndsTag.getCompound(si);
                if (st.getInt("targetCorp") == i) {
                    double campaign = st.getInt("stance") * Math.max(450.0, c.liquidity * 0.0065);
                    flowC += campaign;
                    institutions.add(campaign);
                }
            }
            double flowF = c.liquidity * 0.65 * stabilization * health;
            double flowM = c.liquidity * 0.09 * valGap;

            // Agent 3: Retail Crowd (chases recent momentum & reacts strongly to news shock)
            int[] hist = ct.getIntArray("hist");
            int anchor = hist.length >= 4 ? hist[hist.length - 4] : prev;
            double momentum = Math.log(prev / (double) Math.max(25, anchor));
            double shock = ct.getDouble("shock");
            double relScale = c.liquidity / 6400.0;
            double flowR = (42.0 * Mth.clamp(momentum, -0.25, 0.25) + shock * 320.0
                + 14.0 * Mth.clamp(rng.nextGaussian(), -2.2, 2.2)) * relScale;

            // Agent 4: Player order flow accumulated in this slice
            double flowP = ct.getDouble("playerFlow");

            double netFlow = flowC + flowF + flowM + flowR + flowP;
            double vol = Mth.clamp(ct.getDouble("vol"), c.baseVol * 0.5, c.baseVol * 3.5);
            double dLog = sqrtImpact(netFlow, c.liquidity, IMPACT_SCALE)
                + shock * 0.36 + vol * 0.24 * Mth.clamp(rng.nextGaussian(), -2.8, 2.8);
            if(c.id==HarborBank.STOCK)dLog=Mth.clamp(dLog*.55,-.018,.018);
            dLog = Mth.clamp(dLog, -0.20, Math.log1p(0.20));

            int next = Mth.clamp((int) Math.round(prev * Math.exp(dLog)),
                (int) (c.baseDeci * 0.22), (int) (c.baseDeci * 4.80));
            if (next == prev && Math.abs(dLog) > 0.004) {
                next = Math.max(25, prev + (dLog > 0 ? 1 : -1));
            }

            double newVol = Math.sqrt(0.12 * c.baseVol * c.baseVol + 0.28 * dLog * dLog + 0.60 * vol * vol);
            ct.putInt("price", next);
            ct.putDouble("vol", Mth.clamp(newVol, c.baseVol * 0.5, c.baseVol * 3.5));
            ct.putDouble("shock", shock * 0.60);
            ct.putDouble("playerFlow", flowP * 0.25);
            ct.putInt("flowC", (int) Math.round(flowC));
            ct.putInt("flowF", (int) Math.round(flowF));
            ct.putInt("flowR", (int) Math.round(flowR));
            ct.putInt("flowP", (int) Math.round(flowP));
            institutions.add(flowF);
            var merchants = new OrderFlow(c.liquidity * 0.013);
            merchants.add(flowM);
            var retail = new OrderFlow(c.liquidity * 0.004);
            retail.add(flowR);
            writeSliceFlow(ct, prev, institutions, merchants, retail);
            ct.putIntArray("hist", pushHistory(hist, next));
        }
    }

    static double sqrtImpact(double netFlow, double depth, double scale) {
        double x = Math.abs(netFlow) / Math.max(100.0, depth);
        return Math.signum(netFlow) * scale * (Math.sqrt(1.0 + 4.0 * x) - 1.0) * 0.5;
    }

    private static final String[] FLOW_FIELDS = {
        "bigIn", "bigOut", "midIn", "midOut", "smallIn", "smallOut"
    };
    private static final String[] PLAYER_FLOW_FIELDS = {
        "pBigIn", "pBigOut", "pMidIn", "pMidOut", "pSmallIn", "pSmallOut"
    };

    private static void initSliceFlow(CompoundTag asset, int price, double big, double mid, double small, int id) {
        var institutions = new OrderFlow(big);
        var merchants = new OrderFlow(mid);
        var retail = new OrderFlow(small);
        institutions.add(big * (id % 2 == 0 ? .24 : -.24));
        merchants.add(mid * (id % 2 == 0 ? -.07 : .07));
        retail.add(small * (id % 2 == 0 ? .10 : -.10));
        publishFlow(asset, price, institutions, merchants, retail, false);
    }

    static void recordPlayerOrder(CompoundTag asset, int dir, long notionalDeci) {
        int tier = notionalDeci >= 30_000L ? 0 : notionalDeci >= 5_000L ? 2 : 4;
        String key = PLAYER_FLOW_FIELDS[tier + (dir > 0 ? 0 : 1)];
        // Keep order amounts in deci-silver until publishing the slice.
        asset.putLong(key, asset.getLong(key) + notionalDeci);
    }

    private static final class OrderFlow {
        double buy, sell;

        OrderFlow(double baseline) {
            buy = baseline;
            sell = baseline;
        }

        void add(double net) {
            buy += Math.max(0.0, net);
            sell += Math.max(0.0, -net);
        }
    }

    private static void writeSliceFlow(CompoundTag asset, int price, OrderFlow big, OrderFlow mid, OrderFlow small) {
        publishFlow(asset, price, big, mid, small, true);
    }

    private static void publishFlow(CompoundTag asset, int price, OrderFlow big, OrderFlow mid, OrderFlow small,
                                    boolean includePlayerOrders) {
        double[] quantities = {
            big.buy, big.sell, mid.buy, mid.sell, small.buy, small.sell
        };
        long total = 0L;
        for (int i = 0; i < quantities.length; i++) {
            String pending = PLAYER_FLOW_FIELDS[i];
            long playerNotional = includePlayerOrders ? asset.getLong(pending) : 0L;
            long silver = (Math.round(quantities[i] * price) + playerNotional) / 10L;
            if (includePlayerOrders) asset.putLong(pending, 0L);
            int value = (int) Math.min(Integer.MAX_VALUE, silver);
            asset.putInt(FLOW_FIELDS[i], value);
            total += value;
        }
        asset.putInt("turnover", (int) Math.min(Integer.MAX_VALUE, total / 2L));
    }

    static void copySliceFlow(CompoundTag asset, CompoundTag snapshot) {
        for (String key : FLOW_FIELDS) snapshot.putInt(key, asset.getInt(key));
        snapshot.putInt("turnover", asset.getInt("turnover"));
    }

    /** Format deci-silver (e.g. 543 -> "54.3") cleanly for UI & ticker. */
    static String fmt(long deci) {
        long abs = Math.abs(deci);
        return (deci < 0 ? "-" : "") + (abs / 10) + "." + (abs % 10);
    }

    static String pct(int current, int ref) {
        if (ref <= 0) return "0.0%";
        double p = (current - ref) * 100.0 / ref;
        return String.format(Locale.ROOT, "%+.1f%%", p);
    }
}
