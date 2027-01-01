package cn.archipelago;

import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.util.Mth;
import net.minecraft.world.level.saveddata.SavedData;
import static cn.archipelago.MarketMath.*;
import static cn.archipelago.WorldChart.Site;
import cn.archipelago.IslandLayout.HarborStyle;

final class Exchange extends SavedData {
    static final int PERSONAL_CAP = 12;
    static final int MAX_NEWS = 40;
    static final int MAX_OVERNIGHT_NEWS = 24;
    static final long MARKET_OPEN_TOD = 0L;      // 06:00 sunrise (immediately after waking from bed)
    static final long MARKET_CLOSE_TOD = 11500L; // 17:30 dusk (before bed sleep window 12010/12542)
    private static final int QF02 = 15;
    private static final long ADVANCE_TICKS = 60L;
    final CompoundTag root;
    private transient boolean inOpeningAuction;

    Exchange() { this(new CompoundTag()); }
    Exchange(CompoundTag t) { root = t; }

    static long tradingDay(ServerLevel l) {
        return Math.floorDiv(l.getDayTime(), 24000L);
    }

    static boolean isDaytimeSession(ServerLevel l) {
        long tod = Math.floorMod(l.getDayTime(), 24000L);
        return tod >= MARKET_OPEN_TOD && tod < MARKET_CLOSE_TOD;
    }

    boolean isClosed() {
        return root.contains("marketOpen") && !root.getBoolean("marketOpen");
    }

    boolean isMarketOpen(ServerLevel l) {
        syncSession(l, WorldTime.now(l));
        return !isClosed();
    }

    private void ensurePrevClose() {
        var corpsList = corps();
        for (int i = 0; i < corpsList.size(); i++) {
            var ct = corpsList.getCompound(i);
            if (ct.getInt("prevClose") <= 0) {
                ct.putInt("prevClose", ct.getInt("open") > 0 ? ct.getInt("open") : ct.getInt("price"));
            }
        }
        var goodsList = root.getList("goods", 10);
        for (int i = 0; i < goodsList.size(); i++) {
            var gt = goodsList.getCompound(i);
            if (gt.getInt("spotPrevClose") <= 0) {
                gt.putInt("spotPrevClose", gt.getInt("open") > 0 ? gt.getInt("open") : gt.getInt("spot"));
            }
            if (gt.getInt("futPrevClose") <= 0) {
                gt.putInt("futPrevClose", gt.getInt("futOpen") > 0 ? gt.getInt("futOpen") : gt.getInt("fut"));
            }
        }
    }

    private void snapshotPrevClose() {
        var corpsList = corps();
        for (int i = 0; i < corpsList.size(); i++) {
            var ct = corpsList.getCompound(i);
            if (ct.getInt("price") > 0) ct.putInt("prevClose", ct.getInt("price"));
        }
        var goodsList = root.getList("goods", 10);
        for (int i = 0; i < goodsList.size(); i++) {
            var gt = goodsList.getCompound(i);
            if (gt.getInt("spot") > 0) gt.putInt("spotPrevClose", gt.getInt("spot"));
            if (gt.getInt("fut") > 0) gt.putInt("futPrevClose", gt.getInt("fut"));
        }
    }

    static Exchange get(ServerLevel l) {
        var ex = l.getDataStorage().computeIfAbsent(
            new Factory<>(Exchange::new, (t, r) -> new Exchange(t)), "archipelago_exchange");
        boolean opening = !ex.root.getBoolean("ready");
        if (opening || !ex.root.getBoolean("marketUpgrade")) {
            MarketMath.initState(ex.root, WorldTime.now(l));
            for (var entry : ex.root.getList("news", 10)) {
                var news = (CompoundTag) entry;
                news.putString("cat", newsCategory(news.getString("tag")));
                if (!news.contains("impactTick")) {
                    news.putLong("impactTick", news.getLong("tick"));
                    news.putBoolean("applied", true);
                    news.putBoolean("archived", true);
                    news.putInt("infoTier", 0);
                    news.put("notifiedPlayers", new CompoundTag());
                }
            }
            ex.root.putBoolean("marketUpgrade", true);
            ex.setDirty();
        }
        if(!ex.root.getBoolean("jointBank") && ex.corpCount()>HarborBank.STOCK){
            var bank=ex.corps().getCompound(HarborBank.STOCK);
            var meta=CORPS[HarborBank.STOCK];
            bank.putString("name",meta.name);
            bank.putDouble("baseVol",meta.baseVol);
            bank.putDouble("vol",meta.baseVol);
            bank.putInt("liquidity",meta.liquidity);
            bank.putBoolean("listed",true);
            bank.putString("delistReason","");
            bank.putBoolean("stWarn",false);
            bank.putInt("weakMonths",0);
            ex.root.putBoolean("jointBank",true);
            ex.setDirty();
        }
        if (!ex.root.getBoolean("capitalScale21518")) {
            MarketMath.migrateCapitalScale(ex.root);
            ex.root.putBoolean("capitalScale21518", true);
            ex.setDirty();
        }
        if (!ex.root.contains("marketOpen")) {
            long day = tradingDay(l);
            boolean daytime = isDaytimeSession(l);
            ex.root.putBoolean("marketOpen", daytime);
            ex.root.putLong("lastOpenDay", day);
            ex.root.putLong("lastCloseDay", daytime ? day - 1 : day);
            ex.ensurePrevClose();
            ex.setDirty();
        }
        if (opening) {
            boolean wasClosed = ex.isClosed();
            if (wasClosed) ex.root.putBoolean("marketOpen", true);
            ex.pushNews(l, "开市", "自由港联合银行交易大厅鸣钟开市，二十家列国商号与八大期货挂牌交易",
                14, 0.04, -1, 0.0, false);
            if (wasClosed) ex.root.putBoolean("marketOpen", false);
        }
        return ex;
    }

    private ListTag corps() {
        return root.getList("corps", Tag.TAG_COMPOUND);
    }

    int corpCount() {
        return corps().size();
    }

    Corp corpMeta(int id) {
        return MarketMath.corpMeta(corps().getCompound(id));
    }

    boolean isListed(int id) {
        return id >= 0 && id < corpCount() && corps().getCompound(id).getBoolean("listed");
    }

    List<Corp> listedCorps() {
        var result = new ArrayList<Corp>();
        var quotes = corps();
        for (int id = 0; id < quotes.size(); id++) {
            var quote = quotes.getCompound(id);
            if (quote.getBoolean("listed")) result.add(MarketMath.corpMeta(quote));
        }
        return result;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        return root.copy();
    }

    // ---- Precise 0.1-silver wallet synchronized with Campaign.hero("silver") ----
    CompoundTag acct(UUID id) {
        var all = Campaign.section(root, "accounts");
        var a = Campaign.section(all, id.toString());
        if (!a.contains("carry")) {
            a.putIntArray("carry", new int[GOODS.length]);
            setDirty();
        }
        if (!a.contains("stocks", Tag.TAG_COMPOUND)) {
            a.put("stocks", new CompoundTag());
            setDirty();
        }
        if (!a.contains("futures", Tag.TAG_COMPOUND)) {
            a.put("futures", new CompoundTag());
            setDirty();
        }
        return a;
    }

    long cashDeci(ServerLevel l, UUID id) {
        var h = Campaign.get(l).hero(id);
        return h.getInt("silver") * 10L + acct(id).getInt("deci");
    }

    void setCashDeci(ServerLevel l, UUID id, long totalDeci) {
        long clamped = Math.max(0L, totalDeci);
        var camp = Campaign.get(l);
        var h = camp.hero(id);
        h.putInt("silver", (int) Math.min(200_000_000L, clamped / 10L));
        acct(id).putInt("deci", (int) (clamped % 10L));
        camp.setDirty();
        setDirty();
    }

    void addCashDeci(ServerLevel l, UUID id, long deltaDeci) {
        setCashDeci(l, id, cashDeci(l, id) + deltaDeci);
    }

    boolean onExchangeFloor(ServerLevel l, ServerPlayer p) {
        var site = WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ());
        if (site == null) return false;
        if (site.capital() || site.style() == HarborStyle.NEUTRAL) return true;
        return Campaign.get(l).town(site, l).getInt("exchange") > 0;
    }

    int feeDeci(long notionalDeci, boolean floor) {
        return (int) Math.max(20L, (notionalDeci + 50L) / 100L);
    }

    private void creditExchangeRevenue(long notionalDeci, int feeDeci) {
        root.putDouble("sliceVolume", root.getDouble("sliceVolume") + notionalDeci / 10.0);
        addOps(14, Math.min(6.0, feeDeci * 0.003));
        addOps(7, Math.min(4.0, feeDeci * 0.002));
        creditMonth(14, feeDeci * 0.075, null);
        root.putDouble("bankFees",root.getDouble("bankFees")+feeDeci*.075);
        creditMonth(7, feeDeci * 0.025, null);
    }

    // ---- Port Spot Inventories & Pricing ----
    static boolean produces(Site site, CompoundTag town, Good g) {
        if (site.culture() != null && g.chiefProducer != null) {
            var chartStyle = site.style();
            if (chartStyle == g.chiefProducer) return true;
        }
        if (site.style() == g.chiefProducer) return true;
        if (site.resource() && (site.kind() == g.islandA || site.kind() == g.islandB)) return true;
        if (g.id == 7 && town.getInt("farm") > 0) return true;
        if ((g.id == 1 || g.id == 5) && town.getInt("smith") > 0) return true;
        return false;
    }

    static int targetPortStock(Site site, CompoundTag town, Good g) {
        boolean prod = produces(site, town, g);
        int base = prod ? (site.capital() ? 220 : 145) : (site.capital() ? 46 : 26);
        base += town.getInt("store") * 25 + town.getInt("market") * 12;
        if (g.id == 7) base += town.getInt("farm") * 35;
        return base;
    }

    private static boolean militaryGood(int goodId) {
        return goodId == 1 || goodId == 5 || goodId == 7;
    }

    int[] portInventory(Site site, ServerLevel l) {
        var ports = Campaign.section(root, "ports");
        var pt = Campaign.section(ports, site.key());
        var town = Campaign.get(l).town(site, l);
        long today = tradingDay(l);
        int[] inv = pt.contains("inv") ? pt.getIntArray("inv") : new int[0];
        if (inv.length != GOODS.length) {
            inv = new int[GOODS.length];
            for (int i = 0; i < GOODS.length; i++) inv[i] = targetPortStock(site, town, GOODS[i]);
            pt.putIntArray("inv", inv);
            pt.putLong("day", today);
            setDirty();
            return inv;
        }
        long days = today - pt.getLong("day");
        if (days > 0) {
            int step = (int) Math.min(days, 30);
            var realms = Realms.get(l);
            var owner = realms.owner(WorldChart.of(l.getSeed()), site);
            int wars = owner == null ? 0 : realms.warCount(owner.flag());
            for (int i = 0; i < GOODS.length; i++) {
                int target = targetPortStock(site, town, GOODS[i]);
                int prod = produces(site, town, GOODS[i]) ? (site.capital() ? 18 : 12) + town.getInt("market") * 4 : 3;
                int cons = Math.max(2, town.getInt("pop") / 110 + (militaryGood(i) ? town.getInt("guard") / 20 : 0));
                if (militaryGood(i)) cons += wars * 4;
                int drift = (target - inv[i]) / 5 + (prod - cons);
                inv[i] = Mth.clamp(inv[i] + drift * step, 6, 600);
            }
            pt.putIntArray("inv", inv);
            pt.putLong("day", today);
            setDirty();
        }
        return inv;
    }

    void savePortInventory(Site site, int[] inv) {
        Campaign.section(Campaign.section(root, "ports"), site.key()).putIntArray("inv", inv);
        setDirty();
    }

    private record PortTerms(HarborStyle owner, CompoundTag town, boolean atWar, boolean hostile, boolean freeTrade) {}

    private static PortTerms portTerms(Site site, ServerLevel l, ServerPlayer p) {
        var realms = Realms.get(l);
        var owner = realms.owner(WorldChart.of(l.getSeed()), site);
        var style = owner == null ? null : owner.flag();
        var town = Campaign.get(l).town(site, l);
        return new PortTerms(style, town, realms.warCount(style) > 0,
            p != null && realms.playerAtWar(p.getUUID(), style),
            site.style() == HarborStyle.NEUTRAL || town.getInt("exchange") > 0
                || (p != null && realms.hasTradePact(p.getUUID(), style)));
    }

    /** Returns [askDeci (player buy price), bidDeci (player sell price)] at a given port. */
    int[] localPrices(Site site, ServerLevel l, int goodId, int stock) {
        return localPrices(portTerms(site, l, null), goodId, stock);
    }

    private int[] localPrices(PortTerms port, int goodId, int stock) {
        int globalSpot = root.getList("goods", 10).getCompound(goodId).getInt("spot");
        double factor = Mth.clamp(Math.pow(95.0 / Math.max(10, stock), 0.34), 0.60, 1.72);
        double halfSpread = port.freeTrade() ? 0.015 : 0.038;
        double mid = globalSpot * factor;
        if (port.atWar() && militaryGood(goodId)) mid *= 1.16;
        double smuggling = port.hostile() ? 0.12 : 0.0;
        int ask = Math.max(15, (int) Math.round(mid * (1.0 + halfSpread) * (1.0 + smuggling)));
        int bid = Math.max(10, Math.min(ask - 1, (int) Math.round(mid * (1.0 - halfSpread) * (1.0 - smuggling))));
        return new int[]{ask, bid};
    }

    private static void creditPortTrade(PortTerms port, int goodId, int qty, long notionalDeci, boolean buy) {
        var town = port.town();
        double rate = port.hostile() ? 0.06 : port.freeTrade() ? 0.015 : 0.035;
        long duty = Math.max(1L, Math.round(notionalDeci * rate / 10.0));
        town.putInt("fund", (int) Math.min(50000L, town.getInt("fund") + duty));
        if (goodId == 7) {
            int grain = town.getInt("grain");
            town.putInt("grain", buy ? grain - Math.min(Math.max(0, grain - 20), qty * 2)
                : Math.min(5000, grain + qty * 4));
        }
    }

    // ---- Ship Cargo Hold Helpers ----
    static int shipCapacity(Keel s) {
        if (s.tag.contains("cargoCap")) return s.tag.getInt("cargoCap");
        int area = s.tag.getInt("length") * s.tag.getInt("width");
        int cap = Math.clamp(area / 9 + s.tag.getInt("bunks") * 3, 8, 260);
        s.tag.putInt("cargoCap", cap);
        return cap;
    }

    static int[] shipCargo(Keel s) {
        int[] c = s.tag.getIntArray("cargo");
        if (c.length != GOODS.length) {
            c = new int[GOODS.length];
            s.tag.putIntArray("cargo", c);
        }
        return c;
    }

    static int sum(int[] arr) {
        int t = 0;
        for (int v : arr) t += Math.max(0, v);
        return t;
    }

    static List<Keel> dockedShips(ServerLevel l, ServerPlayer p, Site site) {
        var res = new ArrayList<Keel>();
        for (var s : Keel.all(l)) {
            if (!s.own(p) || s.tag.getBoolean("wreck")) continue;
            double limit = Math.max(125.0, s.tag.getInt("length") + 75.0);
            boolean nearPlayer = s.position().distanceTo(p.position()) <= limit;
            boolean nearDock = site != null && Math.hypot(s.position().x - site.dockX(), s.position().z - site.landing()) <= limit + 45.0;
            if (nearPlayer || nearDock) res.add(s);
        }
        return res;
    }

    int[] totalPlayerCargo(ServerLevel l, ServerPlayer p, List<Keel> ships) {
        int[] total = Arrays.copyOf(acct(p.getUUID()).getIntArray("carry"), GOODS.length);
        if (total.length != GOODS.length) total = new int[GOODS.length];
        for (var s : ships) {
            int[] sc = shipCargo(s);
            for (int i = 0; i < GOODS.length; i++) total[i] += sc[i];
        }
        return total;
    }

    int totalCargoCapacity(List<Keel> ships) {
        int cap = PERSONAL_CAP;
        for (var s : ships) cap += shipCapacity(s);
        return cap;
    }

    void tradeSpot(ServerPlayer p, int goodId, int amount, boolean buy) {
        if (goodId < 0 || goodId >= GOODS.length || amount <= 0) return;
        var l = p.serverLevel();
        if (RealEstate.isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法进行港口现货贸易。");
            return;
        }
        var site = WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ());
        if (site == null) {
            Campaign.msg(p, "现货装卸需靠泊在港口或岛屿范围内（海上可交易股票与期货）。");
            return;
        }
        var ships = dockedShips(l, p, site);
        var port = portTerms(site, l, p);
        int[] inv = portInventory(site, l);
        var gt = root.getList("goods", 10).getCompound(goodId);
        var g = GOODS[goodId];

        if (buy) {
            int freeSpace = totalCargoCapacity(ships) - sum(totalPlayerCargo(l, p, ships));
            int avail = Math.max(0, inv[goodId] - 4);
            int qty = Math.min(amount, Math.min(freeSpace, avail));
            if (qty <= 0) {
                Campaign.msg(p, freeSpace <= 0 ? "船舱与随身货位已满，请将商船停靠岸边或先卸货。" : "本港该商品现货已售罄。");
                return;
            }
            // Dynamic slippage across large bulk purchases
            long totalCost = 0;
            int simStock = inv[goodId];
            int bought = 0;
            long cash = cashDeci(l, p.getUUID());
            for (int k = 0; k < qty; k++) {
                int ask = localPrices(port, goodId, simStock)[0];
                if (totalCost + ask > cash) break;
                totalCost += ask;
                simStock--;
                bought++;
            }
            if (bought <= 0) {
                Campaign.msg(p, "银币不足，无法采购现货。");
                return;
            }
            addCashDeci(l, p.getUUID(), -totalCost);
            inv[goodId] -= bought;
            savePortInventory(site, inv);
            distributeCargoLoad(p, ships, goodId, bought);
            creditPortTrade(port, goodId, bought, totalCost, true);
            var a = acct(p.getUUID());
            var spotCost = Campaign.section(a, "spotCost");
            String gKey = String.valueOf(goodId);
            spotCost.putLong(gKey, Math.max(0L, spotCost.getLong(gKey)) + totalCost);

            gt.putDouble("demand", gt.getDouble("demand") + bought * 2.2);
            gt.putDouble("playerSpotFlow", gt.getDouble("playerSpotFlow") + bought * 3.0);
            creditExchangeRevenue(totalCost, (int) Math.max(1, totalCost / 200));
            creditSpotCorps(port.owner(), goodId, bought * 0.12, totalCost / 10.0);
            long nowTick = l.getGameTime();
            if (bought >= 8 && nowTick - a.getLong("lastSpotRepTick") >= 600L) {
                Realms.get(l).adjustPlayerStanding(l, p.getUUID(), port.owner(), 1);
                a.putLong("lastSpotRepTick", nowTick);
            }
            Campaign.msg(p, "已装船买入 " + bought + " 箱" + g.name + "，花费 " + fmt((int) totalCost) + " 银币。");
            if (bought >= 24) {
                pushNews(l, "商讯", p.getScoreboardName() + "在" + site.name() + "大举扫货 " + bought + " 箱" + g.name + "，当地现货紧俏",
                    corpForGood(goodId), 0.045, goodId, 0.055, false, p.getUUID());
            }
        } else {
            int[] held = totalPlayerCargo(l, p, ships);
            int qty = Math.min(amount, held[goodId]);
            if (qty <= 0) {
                Campaign.msg(p, "船舱与随身没有可出售的" + g.name + "。");
                return;
            }
            long revenue = 0;
            int simStock = inv[goodId];
            for (int k = 0; k < qty; k++) {
                revenue += localPrices(port, goodId, simStock)[1];
                simStock++;
            }
            // Anti-arbitrage cost-basis tracking: Commerce skill amplifies real cross-port trading profit, never same-port wash trades!
            var a = acct(p.getUUID());
            var spotCost = Campaign.section(a, "spotCost");
            String gKey = String.valueOf(goodId);
            long heldCost = Math.max(0L, spotCost.getLong(gKey));
            long soldCost = held[goodId] > 0 ? Math.min(heldCost, heldCost * qty / held[goodId]) : 0L;
            spotCost.putLong(gKey, Math.max(0L, heldCost - soldCost));
            long realProfit = Math.max(0L, revenue - soldCost);
            long proceeds = revenue + Math.round(realProfit * Arcana.commerceBonus(l, p.getUUID()));
            addCashDeci(l, p.getUUID(), proceeds);
            inv[goodId] = Math.min(800, inv[goodId] + qty);
            savePortInventory(site, inv);
            removeCargoLoad(p, ships, goodId, qty);
            creditPortTrade(port, goodId, qty, revenue, false);

            gt.putDouble("supply", gt.getDouble("supply") + qty * 2.2);
            gt.putDouble("playerSpotFlow", gt.getDouble("playerSpotFlow") - qty * 2.8);
            creditExchangeRevenue(revenue, (int) Math.max(1, revenue / 200));
            creditSpotCorps(port.owner(), goodId, qty * 0.16, revenue / 10.0);
            a.putLong("tradeProfit", a.getLong("tradeProfit") + proceeds);
            long nowTick = l.getGameTime();
            if (qty >= 8 && realProfit > 0L && nowTick - a.getLong("lastSpotRepTick") >= 600L) {
                Realms.get(l).adjustPlayerStanding(l, p.getUUID(), port.owner(), 1);
                a.putLong("lastSpotRepTick", nowTick);
            }
            Contracts.onSpotSold(l, p, site, goodId, qty);
            Campaign.msg(p, "已在" + site.name() + "卸货售出 " + qty + " 箱" + g.name + "，入账 " + fmt((int) proceeds) + " 银币。");
            if (qty >= 24) {
                pushNews(l, "商讯", "远洋船队运抵 " + qty + " 箱" + g.name + "在" + site.name() + "集中抛售，航运商号获利丰厚",
                    3, 0.04, goodId, -0.05, false, p.getUUID());
            }
        }
        Campaign.get(l).setDirty();
        setDirty();
    }

    private void distributeCargoLoad(ServerPlayer p, List<Keel> ships, int goodId, int qty) {
        int rem = qty;
        for (var s : ships) {
            if (rem <= 0) break;
            int[] sc = shipCargo(s);
            int space = Math.max(0, shipCapacity(s) - sum(sc));
            int put = Math.min(rem, space);
            if (put > 0) {
                sc[goodId] += put;
                s.tag.putIntArray("cargo", sc);
                rem -= put;
            }
        }
        if (rem > 0) {
            var a = acct(p.getUUID());
            int[] carry = Arrays.copyOf(a.getIntArray("carry"), GOODS.length);
            carry[goodId] += rem;
            a.putIntArray("carry", carry);
        }
    }

    private void removeCargoLoad(ServerPlayer p, List<Keel> ships, int goodId, int qty) {
        int rem = qty;
        for (var s : ships) {
            if (rem <= 0) break;
            int[] sc = shipCargo(s);
            int take = Math.min(rem, sc[goodId]);
            if (take > 0) {
                sc[goodId] -= take;
                s.tag.putIntArray("cargo", sc);
                rem -= take;
            }
        }
        if (rem > 0) {
            var a = acct(p.getUUID());
            int[] carry = Arrays.copyOf(a.getIntArray("carry"), GOODS.length);
            carry[goodId] = Math.max(0, carry[goodId] - rem);
            a.putIntArray("carry", carry);
        }
    }

    private static void warnClosed(ServerPlayer p) {
        Campaign.msg(p, "交易所夜间休市中（06:00–17:30 开市），当前不可买卖股票与期货；明日开盘集合竞价后恢复交易。");
    }

    // ---- Stock Trading (Cash Long & 50%-Margin Short Selling) ----
    void tradeStock(ServerPlayer p, int corpId, int shares, int dir) {
        if (!isListed(corpId) || shares <= 0 || (dir != 1 && dir != -1)) return;
        var l = p.serverLevel();
        if (RealEstate.isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法进行证券交易。");
            return;
        }
        if (!isMarketOpen(l)) {
            warnClosed(p);
            return;
        }
        var corp = corpMeta(corpId);
        var ct = root.getList("corps", 10).getCompound(corpId);
        int price = ct.getInt("price");
        boolean floor = onExchangeFloor(l, p);
        var a = acct(p.getUUID());
        var stocks = a.getCompound("stocks");
        var pos = Campaign.section(stocks, String.valueOf(corpId));
        long today = tradingDay(l);
        int boughtToday = boughtToday(pos, today);
        int qty = pos.getInt("qty");
        int avg = pos.getInt("avg");
        long margin = pos.getLong("margin");
        int executed = 0;

        if (dir == 1) {
            int rem = shares;
            // 1. Cover existing short position first
            if (qty < 0) {
                int cover = Math.min(rem, -qty);
                long relMargin = margin * cover / (-qty);
                long pnl = (long) (avg - price) * cover;
                int fee = feeDeci((long) price * cover, floor);
                long settle = relMargin + pnl - fee;
                long cash = cashDeci(l, p.getUUID());
                if (settle < 0 && cash + settle < 0) {
                    Campaign.msg(p, "现金不足以补足空单亏损差额。");
                    return;
                }
                addCashDeci(l, p.getUUID(), settle);
                a.putLong("realized", a.getLong("realized") + pnl - fee);
                qty += cover;
                margin -= relMargin;
                if (qty == 0) { avg = 0; margin = 0; }
                rem -= cover;
                executed += cover;
                creditExchangeRevenue((long) price * cover, fee);
            }
            // 2. Open / add cash long position
            if (rem > 0) {
                long cash = cashDeci(l, p.getUUID());
                int affordable = affordableShares(Math.min(rem, Integer.MAX_VALUE - qty), price, cash, 1, floor);
                if (affordable > 0) {
                    long notional = (long) price * affordable;
                    int fee = feeDeci(notional, floor);
                    addCashDeci(l, p.getUUID(), -(notional + fee));
                    a.putLong("realized", a.getLong("realized") - fee);
                    avg = (int) (((long) qty * avg + (long) affordable * price) / (qty + affordable));
                    qty += affordable;
                    pos.putInt("boughtToday", boughtToday + affordable);
                    pos.putLong("buyDay", today);
                    executed += affordable;
                    creditExchangeRevenue(notional, fee);
                } else if (executed == 0) {
                    Campaign.msg(p, "银币不足，无法买入 " + corp.name + "。");
                    return;
                }
            }
            Campaign.msg(p, "已买入/平空 " + executed + " 股「" + corp.name + "」，成交价 " + fmt(price) + " 银币。");
        } else {
            int rem = shares;
            boolean hadLong = qty > 0;
            // 1. Sell existing long shares first
            if (hadLong) {
                int locked = Math.min(qty, boughtToday);
                int sellable = Math.max(0, qty - locked);
                if (sellable == 0) {
                    warnLocked(p, corp, locked);
                    return;
                }
                int sell = Math.min(rem, sellable);
                long notional = (long) price * sell;
                int fee = feeDeci(notional, floor);
                long pnl = (long) (price - avg) * sell - fee;
                addCashDeci(l, p.getUUID(), Math.max(0L, notional - fee));
                a.putLong("realized", a.getLong("realized") + pnl);
                qty -= sell;
                if (qty == 0) {
                    avg = 0;
                    pos.putInt("boughtToday", 0);
                }
                rem -= sell;
                executed += sell;
                creditExchangeRevenue(notional, fee);
            }
            // 2. Open / add 50%-margin short position (only when not selling a long position)
            if (!hadLong && rem > 0 && qty <= 0) {
                long cash = cashDeci(l, p.getUUID());
                int shortable = affordableShares(Math.min(rem, Integer.MAX_VALUE + qty), price, cash, 2, floor);
                if (shortable > 0) {
                    long notional = (long) price * shortable;
                    long reqMargin = (notional + 1) / 2;
                    int fee = feeDeci(notional, floor);
                    addCashDeci(l, p.getUUID(), -(reqMargin + fee));
                    a.putLong("realized", a.getLong("realized") - fee);
                    int curShort = -qty;
                    avg = (int) (((long) curShort * avg + (long) shortable * price) / (curShort + shortable));
                    qty -= shortable;
                    margin += reqMargin;
                    executed += shortable;
                    creditExchangeRevenue(notional, fee);
                } else if (executed == 0) {
                    Campaign.msg(p, "保证金不足（融券做空需 50% 初始保证金）。");
                    return;
                }
            }
            Campaign.msg(p, (hadLong ? "已卖出 " : "已融券做空 ") + executed + " 股「" + corp.name + "」，成交价 " + fmt(price) + " 银币。");
        }

        pos.putInt("qty", qty);
        pos.putInt("avg", avg);
        pos.putLong("margin", margin);
        ct.putDouble("playerFlow", ct.getDouble("playerFlow") + (double) dir * executed);
        recordPlayerOrder(ct, dir, (long) price * executed);
        if (executed >= 120) {
            pushNews(l, "异动", "大户在二级市场单笔" + (dir > 0 ? "抢筹" : "抛空") + " " + executed + " 股「" + corp.name + "」",
                -1, dir * 0.01, -1, 0.0, false, p.getUUID());
        }
        setDirty();
    }

    private int affordableShares(int requested, int price, long cash, int marginDivisor, boolean floor) {
        int low = 0;
        int high = (int) Math.min(requested, cash * marginDivisor / price);
        while (low < high) {
            int shares = low + (int) ((high - (long) low + 1) / 2);
            long notional = (long) price * shares;
            long cost = (notional + marginDivisor - 1) / marginDivisor + feeDeci(notional, floor);
            if (cost <= cash) low = shares;
            else high = shares - 1;
        }
        return low;
    }

    private int boughtToday(CompoundTag pos, long today) {
        if (!pos.contains("buyDay") || pos.getLong("buyDay") != today) {
            pos.putInt("boughtToday", 0);
            pos.putLong("buyDay", today);
            setDirty();
        }
        return Math.max(0, pos.getInt("boughtToday"));
    }

    private static void warnLocked(ServerPlayer p, Corp corp, int locked) {
        Campaign.msg(p, "T+1 锁仓：「" + corp.name + "」今日买入的 " + locked + " 股需下一个交易日方可卖出。");
    }

    void closeStock(ServerPlayer p, int corpId) {
        if (!isListed(corpId)) return;
        var l = p.serverLevel();
        if (RealEstate.isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法平仓或交易证券。");
            return;
        }
        if (!isMarketOpen(l)) {
            warnClosed(p);
            return;
        }
        var pos = acct(p.getUUID()).getCompound("stocks").getCompound(String.valueOf(corpId));
        int qty = pos.getInt("qty");
        int locked = Math.min(Math.max(0, qty), boughtToday(pos, tradingDay(l)));
        int sellable = Math.max(0, qty - locked);
        if (sellable > 0) tradeStock(p, corpId, sellable, -1);
        else if (qty > 0) warnLocked(p, corpMeta(corpId), locked);
        else if (qty < 0) tradeStock(p, corpId, -qty, 1);
    }

    // ---- Commodity Futures Trading (3x Leverage: 33.3% Initial Margin, 14% Maintenance) ----
    void tradeFuture(ServerPlayer p, int goodId, int count, int dir) {
        if (goodId < 0 || goodId >= GOODS.length || count <= 0 || (dir != 1 && dir != -1)) return;
        var l = p.serverLevel();
        if (RealEstate.isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法进行期货交易。");
            return;
        }
        if (!isMarketOpen(l)) {
            warnClosed(p);
            return;
        }
        var g = GOODS[goodId];
        var gt = root.getList("goods", 10).getCompound(goodId);
        int fut = gt.getInt("fut");
        boolean floor = onExchangeFloor(l, p);
        var a = acct(p.getUUID());
        var futs = a.getCompound("futures");
        var pos = Campaign.section(futs, String.valueOf(goodId));
        int lots = pos.getInt("lots");
        int entry = pos.getInt("entry");
        long margin = pos.getLong("margin");
        int rem = count;
        int executed = 0;

        // 1. Close opposite futures contracts first
        if (lots != 0 && Integer.signum(lots) == -dir) {
            int close = Math.min(rem, Math.abs(lots));
            long relMargin = margin * close / Math.abs(lots);
            long pnl = (long) (fut - entry) * LOT_SIZE * Integer.signum(lots) * close;
            long notional = (long) fut * LOT_SIZE * close;
            int fee = feeDeci(notional, floor);
            long settle = relMargin + pnl - fee;
            long cash = cashDeci(l, p.getUUID());
            if (settle < 0 && cash + settle < 0) {
                Campaign.msg(p, "可用资金不足以了结亏损期货仓位。");
                return;
            }
            addCashDeci(l, p.getUUID(), settle);
            a.putLong("realized", a.getLong("realized") + pnl - fee);
            lots += dir * close;
            margin -= relMargin;
            if (lots == 0) { entry = 0; margin = 0; }
            rem -= close;
            executed += close;
            creditExchangeRevenue(notional, fee);
        }

        // 2. Open / add leveraged contracts
        if (rem > 0) {
            long cash = cashDeci(l, p.getUUID());
            int openable = rem;
            while (openable > 0) {
                long notional = (long) fut * LOT_SIZE * openable;
                long reqMargin = (notional + 2) / 3;
                int fee = feeDeci(notional, floor);
                if (reqMargin + fee <= cash) break;
                openable--;
            }
            if (openable > 0) {
                long notional = (long) fut * LOT_SIZE * openable;
                long reqMargin = (notional + 2) / 3;
                int fee = feeDeci(notional, floor);
                addCashDeci(l, p.getUUID(), -(reqMargin + fee));
                a.putLong("realized", a.getLong("realized") - fee);
                int curAbs = Math.abs(lots);
                entry = (int) (((long) curAbs * entry + (long) openable * fut) / (curAbs + openable));
                lots += dir * openable;
                margin += reqMargin;
                executed += openable;
                creditExchangeRevenue(notional, fee);
            } else if (executed == 0) {
                Campaign.msg(p, "保证金不足（期货合约需 33% 初始保证金，1 手 = 10 箱）。");
                return;
            }
        }

        pos.putInt("lots", lots);
        pos.putInt("entry", entry);
        pos.putLong("margin", margin);
        gt.putDouble("playerFutFlow", gt.getDouble("playerFutFlow") + (double) dir * executed * LOT_SIZE);
        recordPlayerOrder(gt, dir, (long) fut * executed * LOT_SIZE);
        Campaign.msg(p, "期货成交：" + (dir > 0 ? "做多 " : "做空 ") + executed + " 手「" + g.name + "主力」，合约价 " + fmt(fut) + "。");
        if (executed >= 12) {
            pushNews(l, "期市", g.name + "期货主力合约出现 " + executed + " 手大单" + (dir > 0 ? "买入" : "卖出"),
                -1, 0.0, -1, dir * 0.01, false, p.getUUID());
        }
        setDirty();
    }

    void closeFuture(ServerPlayer p, int goodId) {
        if (goodId < 0 || goodId >= GOODS.length) return;
        var l = p.serverLevel();
        if (RealEstate.isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法平仓或交易期货。");
            return;
        }
        if (!isMarketOpen(l)) {
            warnClosed(p);
            return;
        }
        int lots = acct(p.getUUID()).getCompound("futures").getCompound(String.valueOf(goodId)).getInt("lots");
        if (lots > 0) tradeFuture(p, goodId, lots, -1);
        else if (lots < 0) tradeFuture(p, goodId, -lots, 1);
    }

    // ---- Trading Session Lifecycle: Night Closure, Overnight Calculation & Opening Auction ----
    void syncSession(ServerLevel l, long now) {
        long day = tradingDay(l);
        boolean daytime = isDaytimeSession(l);
        if (!root.contains("marketOpen")) {
            root.putBoolean("marketOpen", daytime);
            root.putLong("lastOpenDay", day);
            root.putLong("lastCloseDay", daytime ? day - 1 : day);
            ensurePrevClose();
            if (!daytime) snapshotPrevClose();
            setDirty();
            return;
        }
        boolean open = root.getBoolean("marketOpen");
        long lastOpenDay = root.getLong("lastOpenDay");
        if (open && !daytime) {
            closeTradingDay(l, now, day);
        } else if (daytime && (!open || day > lastOpenDay)) {
            if (open) snapshotPrevClose();
            openTradingDay(l, now, day);
        }
    }

    private void closeTradingDay(ServerLevel l, long now, long day) {
        root.putBoolean("marketOpen", false);
        root.putLong("lastCloseDay", day);
        snapshotPrevClose();
        // The closing bell belongs in the ledger, never a global chat broadcast.
        addNews(l,"收市","今日收盘，夜间电报将在下一交易日开盘时统一发布。",0,false,now,true,null,new int[0],new int[0]);
        setDirty();
    }

    private void openTradingDay(ServerLevel l, long now, long day) {
        long prevDay = Math.max(root.getLong("lastOpenDay"), root.getLong("lastCloseDay"));
        int nights = (int) Mth.clamp(day - prevDay, 1L, 3L);
        root.putBoolean("marketOpen", false);
        ensurePrevClose();

        // Fold any pre-close pending shocks into overnight accumulators before auction
        applyPending(l, Long.MAX_VALUE);

        // Compute overnight developments & macro events while players slept
        Random rng = new Random(SeaTerrain.mix(l.getSeed(), (int) day, 919));
        simulateOvernight(l, rng, nights);

        var corpShocks = Campaign.section(root, "overnightCorpShocks");
        var goodShocks = Campaign.section(root, "overnightGoodShocks");
        int[] wars = activeWars(l);
        double[] health = computePolityHealth(l, wars);

        double[] goodGaps = new double[GOODS.length];
        int gapUp = 0, gapDown = 0;
        String topMoverName = "";
        double topMoverAbs = 0.0;
        double topMoverPct = 0.0;

        inOpeningAuction = true;
        try {
            // 1. Commodities opening auction from previous close + overnight shocks
            var goodsList = root.getList("goods", 10);
            for (int i = 0; i < GOODS.length; i++) {
                var g = GOODS[i];
                var gt = goodsList.getCompound(i);
                int spotPrev = gt.getInt("spotPrevClose") > 0 ? gt.getInt("spotPrevClose") : gt.getInt("spot");
                int futPrev = gt.getInt("futPrevClose") > 0 ? gt.getInt("futPrevClose") : gt.getInt("fut");
                gt.putInt("spotPrevClose", spotPrev);
                gt.putInt("futPrevClose", futPrev);

                double gShock = goodShocks.getDouble(String.valueOf(i));
                double sup = Math.max(100.0, gt.getDouble("supply"));
                double dem = Math.max(100.0, gt.getDouble("demand"));
                double imbalance = Mth.clamp(Math.log(dem / sup) * 0.14, -0.04, 0.04);
                double noise = Mth.clamp(rng.nextGaussian(), -2.0, 2.0) * g.baseVol * 0.30;
                double spotGap = Mth.clamp(gShock * 0.85 + imbalance + noise * 0.7, -0.12, 0.12);
                double futGap = Mth.clamp(gShock + imbalance + noise, -0.14, 0.14);

                int nextSpot = Mth.clamp((int) Math.round(spotPrev * Math.exp(spotGap)),
                    (int) (g.baseDeci * 0.30), (int) (g.baseDeci * 4.20));
                int nextFut = Mth.clamp((int) Math.round(futPrev * Math.exp(futGap)),
                    (int) (g.baseDeci * 0.28), (int) (g.baseDeci * 4.50));
                if (Math.abs(gShock) >= 0.01 && nextFut == futPrev) nextFut = Math.max(20, futPrev + (gShock > 0 ? 1 : -1));

                gt.putInt("spot", nextSpot);
                gt.putInt("open", nextSpot);
                gt.putInt("fut", nextFut);
                gt.putInt("futOpen", nextFut);
                gt.putDouble("shock", Mth.clamp(gShock * 0.40, -0.18, 0.18));
                gt.putIntArray("spotHist", pushHistory(gt.getIntArray("spotHist"), nextSpot));
                gt.putIntArray("futHist", pushHistory(gt.getIntArray("futHist"), nextFut));
                goodGaps[i] = Math.log(Math.max(1, nextFut) / (double) Math.max(1, futPrev));
            }

            // 2. Equities opening auction from previous close + overnight shocks + commodity spillover
            var corpsList = corps();
            for (var c : listedCorps()) {
                var ct = corpsList.getCompound(c.id);
                int prev = ct.getInt("prevClose") > 0 ? ct.getInt("prevClose") : ct.getInt("price");
                ct.putInt("prevClose", prev);

                double cShock = corpShocks.getDouble(String.valueOf(c.id));
                double spillover = 0.0;
                if (c.outGood >= 0) spillover += 0.32 * goodGaps[c.outGood];
                if (c.inGood >= 0) spillover -= 0.14 * goodGaps[c.inGood];
                double nationPull = (health[c.nation.ordinal()] - 1.0) * 0.06;
                int warCount = Math.min(3, wars[c.nation.ordinal()]);
                if (warCount > 0) {
                    if (c.sector == Sector.DEFENSE) nationPull += 0.012 * warCount;
                    else if (maritimeTrade(c)) nationPull -= 0.010 * warCount;
                }
                int fair = Math.max(30, ct.getInt("fair"));
                double meanRev = Mth.clamp(Math.log(fair / (double) Math.max(25, prev)) * 0.12, -0.035, 0.035);
                double noise = Mth.clamp(rng.nextGaussian(), -2.0, 2.0) * c.baseVol * 0.40;
                double dLog = Mth.clamp(cShock + spillover + nationPull + meanRev + noise, -0.14, 0.14);
                if(c.id==HarborBank.STOCK)dLog=Mth.clamp(dLog*.4,-.035,.035);

                int next = Mth.clamp((int) Math.round(prev * Math.exp(dLog)),
                    (int) (c.baseDeci * 0.22), (int) (c.baseDeci * 4.80));
                if (Math.abs(cShock) >= 0.01 && next == prev) next = Math.max(25, prev + (cShock > 0 ? 1 : -1));

                ct.putInt("price", next);
                ct.putInt("open", next);
                ct.putDouble("shock", Mth.clamp(cShock * 0.40, -0.18, 0.18));
                ct.putIntArray("hist", pushHistory(ct.getIntArray("hist"), next));

                if (next > prev) gapUp++;
                else if (next < prev) gapDown++;
                double gapPct = (next - prev) * 100.0 / Math.max(1, prev);
                if (Math.abs(gapPct) > topMoverAbs) {
                    topMoverAbs = Math.abs(gapPct);
                    topMoverPct = gapPct;
                    topMoverName = c.name;
                }
            }
        } finally {
            inOpeningAuction = false;
        }

        // 3. Reopen session & flush all overnight telegraphs together
        root.putBoolean("marketOpen", true);
        root.putLong("lastOpenDay", day);
        root.putLong("lastSlice", now);
        root.remove("overnightCorpShocks");
        root.remove("overnightGoodShocks");

        var queued = root.contains("overnightNews", Tag.TAG_LIST)
            ? root.getList("overnightNews", Tag.TAG_COMPOUND) : new ListTag();
        int queuedCount = queued.size();
        if (!root.contains("news")) root.put("news", new ListTag());
        var liveNews = root.getList("news", 10);
        var flushed = new ArrayList<CompoundTag>(queuedCount);
        long releaseImpact = now - revealOffsetTicks(0);
        for (int i = 0; i < queuedCount; i++) {
            var item = queued.getCompound(i).copy();
            item.putLong("day", day + 1);
            item.putLong("tick", now);
            item.putLong("impactTick", releaseImpact);
            item.putInt("infoTier", 0);
            item.putBoolean("applied", true);
            item.put("notifiedPlayers", new CompoundTag());
            liveNews.add(0, item);
            flushed.add(item);
        }
        root.remove("overnightNews");

        String mover = !topMoverName.isEmpty()
            ? String.format(Locale.ROOT, "，领动「%s」(%+.1f%%)", topMoverName, topMoverPct) : "";
        String openSummary = "第 " + (day + 1) + " 交易日开盘集合竞价：高开 " + gapUp + " 家 / 低开 " + gapDown
            + " 家" + mover + "；夜间累计 " + queuedCount + " 条电报已统一更新";
        var bell = new CompoundTag();
        bell.putLong("day", day + 1);
        bell.putLong("tick", now);
        bell.putLong("impactTick", releaseImpact);
        bell.putString("tag", "开市");
        bell.putString("cat", newsCategory("开市"));
        bell.putString("text", openSummary);
        bell.putBoolean("major", true);
        bell.putBoolean("applied", true);
        bell.putInt("infoTier", 0);
        bell.putInt("bias", gapUp > gapDown ? 1 : gapUp < gapDown ? -1 : 0);
        bell.put("notifiedPlayers", new CompoundTag());
        liveNews.add(0, bell);
        trimNews(now);

        // Evaluate every overnight item; an unrelated headline cannot preempt a holding.
        for (var player : l.players()) {
            int tier = statusTierFor(l,player.getUUID());
            for (var item : flushed) if (canSeeNews(item,player.getUUID(),tier,now))
                deliverNews(player,item,now);
        }

        checkLiquidations(l);
        setDirty();
    }

    private void simulateOvernight(ServerLevel l, Random rng, int nights) {
        int existing = root.contains("overnightNews", Tag.TAG_LIST)
            ? root.getList("overnightNews", Tag.TAG_COMPOUND).size() : 0;
        int targetEvents = Math.min(4, Math.max(1, nights + 1));
        int toGenerate = Math.max(0, targetEvents - existing);
        for (int i = 0; i < toGenerate; i++) {
            emitOvernightMacroEvent(l, rng);
        }
        // Subtle syndicate overnight positioning
        var synds = root.getList("syndicates", 10);
        for (int i = 0; i < synds.size(); i++) {
            var st = synds.getCompound(i);
            int target = st.getInt("targetCorp");
            int stance = st.getInt("stance");
            if (isListed(target) && stance != 0 && rng.nextDouble() < 0.45) {
                accumulateOvernightCorpShock(target, stance * (0.015 + rng.nextDouble() * 0.02));
            }
        }
    }

    private void emitOvernightMacroEvent(ServerLevel l, Random rng) {
        int kind = rng.nextInt(8);
        switch (kind) {
            case 0 -> {
                var listed = listedCorps();
                if (!listed.isEmpty()) {
                    var c = listed.get(rng.nextInt(listed.size()));
                    boolean bull = rng.nextBoolean();
                    String clue = rng.nextBoolean()
                        ? "外海商埠夜盘传闻：" + c.polity + c.sector.label + "板块隔夜拆借趋紧，似有大行暗中调仓"
                        : "外海夜航邮船捎回风声：" + c.polity + "商帮在" + c.sector.label + "席位隔夜换手偏活，方向尚不明朗";
                    pushNews(l, "夜盘", clue, c.id, bull ? 0.032 : -0.032, c.outGood, bull ? 0.018 : -0.018, false);
                }
            }
            case 1 -> pushNews(l, "丰收", "夜间货栈清点完毕，瓦伦红酒与军需粮草到港充裕", 2, 0.035, 0, -0.045, false);
            case 2 -> pushNews(l, "矿讯", "北境夜间霜雪阻港，北境精铁与莱茵重钢外运受限", 4, -0.03, 1, 0.055, false);
            case 3 -> pushNews(l, "风潮", "东洋夜航商船满载抵港，明州丝绸订货价坚挺", 0, 0.045, 2, 0.04, false);
            case 4 -> pushNews(l, "秘闻", "天驱隐修会夜间观星异动，秘药原料与南珠求购升温", 19, 0.055, 4, 0.045, false);
            case 5 -> triggerIslandRaid(l, rng);
            case 6 -> triggerTreasureDiscovery(l, rng);
            default -> pushNews(l, "船政", "列国船坞连夜赶工修船，泽兰帆布与重钢需求走高", 12, 0.04, 6, 0.04, false);
        }
    }

    private void accumulateOvernightCorpShock(int corpId, double shock) {
        if (!isListed(corpId) || shock == 0) return;
        var map = Campaign.section(root, "overnightCorpShocks");
        String key = String.valueOf(corpId);
        map.putDouble(key, Mth.clamp(map.getDouble(key) + shock, -0.25, 0.25));
        setDirty();
    }

    private void accumulateOvernightGoodShock(int goodId, double shock) {
        if (goodId < 0 || goodId >= GOODS.length || shock == 0) return;
        var map = Campaign.section(root, "overnightGoodShocks");
        String key = String.valueOf(goodId);
        map.putDouble(key, Mth.clamp(map.getDouble(key) + shock, -0.25, 0.25));
        setDirty();
    }

    // ---- Tick: Market Step, Margin Liquidation, Dividends, Expiry & Macro News ----
    static void tick(ServerLevel l) {
        var ex = get(l);
        long now = WorldTime.now(l);
        if (now % 10L != 0L) return;
        ex.syncSession(l, now);
        if (ex.isClosed()) return;
        flushPending(l, now);
        if (now - ex.root.getLong("lastSlice") >= SLICE_TICKS) ex.stepMarket(l, now);
    }

    void stepMarket(ServerLevel l, long now) {
        root.putLong("lastSlice", now);
        int[] wars = activeWars(l);
        double[] health = computePolityHealth(l, wars);
        for (var c : listedCorps()) {
            int count = Math.min(3, wars[c.nation.ordinal()]);
            if (count == 0 || c.sector != Sector.DEFENSE) continue;
            addOps(c.id, 0.65 * count);
            addDemand(c.inGood, 4.0 * count);
            addDemand(c.outGood, 2.0 * count);
        }
        Random rng = new Random(SeaTerrain.mix(l.getSeed(), (int) (now / SLICE_TICKS), 707));
        MarketMath.stepSlice(root, now, health, rng);

        checkLiquidations(l);
        if (now >= root.getLong("dividendTick")) distributeDividends(l, now);
        if (now >= root.getLong("expiryTick")) settleExpiredFutures(l, now);
        if (now >= root.getLong("reportTick")) publishMonthlyReports(l, now);

        // Occasional organic macro/syndicate headline so the world breathes continuously
        if (rng.nextInt(24) == 0) emitMacroEvent(l, rng);
        setDirty();
    }

    private static int[] activeWars(ServerLevel l) {
        var wars = new int[HarborStyle.values().length];
        var realms = Realms.get(l);
        for (var style : HarborStyle.values()) wars[style.ordinal()] = realms.warCount(style);
        return wars;
    }

    private double[] computePolityHealth(ServerLevel l, int[] wars) {
        double[] h = new double[wars.length];
        Arrays.fill(h, 1.0);
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var camp = Campaign.get(l);
        var polity = Polity.get(l);
        var sites = Polity.siteCounts(l);
        int[] cities = new int[h.length];
        double[] score = new double[h.length];
        for (var c : chart.capitals) {
            var owner = realms.owner(chart, c);
            if (owner == null) continue;
            int idx = owner.flag().ordinal();
            var t = camp.root.contains("c:" + c.key(), 10) ? camp.root.getCompound("c:" + c.key()) : null;
            double s = 1.0;
            if (t != null) {
                s = 0.85 + Math.min(0.45, t.getInt("pop") / 4800.0)
                    + t.getInt("market") * 0.04 + t.getInt("exchange") * 0.07
                    + t.getInt("store") * 0.03 + t.getInt("smith") * 0.03 + t.getInt("farm") * 0.02
                    + Math.min(0.12, t.getInt("fund") / 40000.0) + Math.min(0.10, t.getInt("grain") / 15000.0);
            }
            cities[idx]++;
            score[idx] += s;
        }
        for (var nation : Polity.NATIONS) {
            int i = nation.ordinal();
            if (cities[i] == 0) h[i] = 0.68; // Lost capital penalty
            else h[i] = Mth.clamp((score[i] / cities[i]) * (1.0 + (cities[i] - 1) * 0.08), 0.65, 1.65);
            h[i] = Mth.clamp(h[i] - 0.05 * Math.min(3, wars[i]) + polity.marketAdjustment(nation, sites[i][2]), 0.65, 1.65);
        }
        return h;
    }

    private void checkLiquidations(ServerLevel l) {
        var accounts = Campaign.section(root, "accounts");
        var corps = root.getList("corps", 10);
        var goods = root.getList("goods", 10);
        for (String key : accounts.getAllKeys()) {
            UUID uid;
            try { uid = UUID.fromString(key); } catch (IllegalArgumentException e) { continue; }
            var a = accounts.getCompound(key);
            var stocks = a.getCompound("stocks");
            for (String cid : stocks.getAllKeys()) {
                var pos = stocks.getCompound(cid);
                int qty = pos.getInt("qty");
                if (qty >= 0) continue; // Only short positions carry maintenance margin risk
                int id = Integer.parseInt(cid);
                if (!isListed(id)) continue;
                var ct = corps.getCompound(id);
                int price = ct.getInt("price");
                long notional = (long) price * (-qty);
                long equity = pos.getLong("margin") + (long) (pos.getInt("avg") - price) * (-qty);
                if (equity * 100L < notional * 20L) {
                    int covered = -qty;
                    addCashDeci(l, uid, Math.max(0L, equity));
                    a.putLong("realized", a.getLong("realized") + (equity - pos.getLong("margin")));
                    pos.putInt("qty", 0); pos.putInt("avg", 0); pos.putLong("margin", 0);
                    ct.putDouble("playerFlow", ct.getDouble("playerFlow") + covered);
                    recordPlayerOrder(ct, 1, notional);
                    notifyPlayer(l, uid, "风控警报：「" + corpMeta(id).name + "」空头仓位低于 20% 维持保证金，已被交易所强制买回平仓！");
                    if (covered >= 40) pushNews(l, "逼空", "「" + corpMeta(id).name + "」空头保证金击穿遭强平买回，盘面出现轧空急涨",
                        id, 0.04, -1, 0.0, false, uid);
                }
            }
            var futs = a.getCompound("futures");
            for (String gid : futs.getAllKeys()) {
                var pos = futs.getCompound(gid);
                int lots = pos.getInt("lots");
                if (lots == 0) continue;
                int id = Integer.parseInt(gid);
                var gt = goods.getCompound(id);
                int fut = gt.getInt("fut");
                long notional = (long) fut * LOT_SIZE * Math.abs(lots);
                long equity = pos.getLong("margin") + (long) (fut - pos.getInt("entry")) * LOT_SIZE * lots;
                if (equity * 100L < notional * 14L) {
                    int dir = Integer.signum(lots);
                    addCashDeci(l, uid, Math.max(0L, equity));
                    a.putLong("realized", a.getLong("realized") + (equity - pos.getLong("margin")));
                    pos.putInt("lots", 0); pos.putInt("entry", 0); pos.putLong("margin", 0);
                    gt.putDouble("playerFutFlow", gt.getDouble("playerFutFlow") - (double) dir * Math.abs(lots) * LOT_SIZE);
                    recordPlayerOrder(gt, -dir, notional);
                    notifyPlayer(l, uid, "风控警报：「" + GOODS[id].name + "期货」低于 14% 维持保证金，已被清算所强制平仓！");
                }
            }
        }
    }

    private void distributeDividends(ServerLevel l, long now) {
        root.putLong("dividendTick", now + DIVIDEND_CYCLE);
        var accounts = Campaign.section(root, "accounts");
        var corps = root.getList("corps", 10);
        for (String key : accounts.getAllKeys()) {
            UUID uid;
            try { uid = UUID.fromString(key); } catch (IllegalArgumentException e) { continue; }
            var a = accounts.getCompound(key);
            var stocks = a.getCompound("stocks");
            long netDiv = 0;
            for (String cid : stocks.getAllKeys()) {
                var pos = stocks.getCompound(cid);
                int qty = pos.getInt("qty");
                if (qty == 0) continue;
                int id = Integer.parseInt(cid);
                if (!isListed(id)) continue;
                int fair = corps.getCompound(id).getInt("fair");
                int divPerShare = Math.max(1, fair / (id == HarborBank.STOCK ? 80 : 120));
                netDiv += (long) qty * divPerShare;
            }
            if (netDiv != 0) {
                addCashDeci(l, uid, netDiv);
                a.putLong("dividends", a.getLong("dividends") + netDiv);
                notifyPlayer(l, uid, netDiv > 0
                    ? "季度分红：收到持股商号现金红利 " + fmt((int) netDiv) + " 银币。"
                    : "融券扣息：支付借券分红补偿 " + fmt((int) (-netDiv)) + " 银币。");
            }
        }
    }

    private void settleExpiredFutures(ServerLevel l, long now) {
        int seq = root.getInt("contractSeq");
        root.putInt("contractSeq", seq + 1);
        root.putLong("expiryTick", now + FUTURES_CYCLE);
        var goods = root.getList("goods", 10);
        var accounts = Campaign.section(root, "accounts");

        for (String key : accounts.getAllKeys()) {
            UUID uid;
            try { uid = UUID.fromString(key); } catch (IllegalArgumentException e) { continue; }
            var a = accounts.getCompound(key);
            var futs = a.getCompound("futures");
            long returned = 0, totalPnl = 0;
            int settledCount = 0;
            for (String gid : futs.getAllKeys()) {
                var pos = futs.getCompound(gid);
                int lots = pos.getInt("lots");
                if (lots == 0) continue;
                int id = Integer.parseInt(gid);
                int finalSpot = goods.getCompound(id).getInt("spot");
                long pnl = (long) (finalSpot - pos.getInt("entry")) * LOT_SIZE * lots;
                long payout = Math.max(0L, pos.getLong("margin") + pnl);
                returned += payout;
                totalPnl += pnl;
                settledCount += Math.abs(lots);
                pos.putInt("lots", 0); pos.putInt("entry", 0); pos.putLong("margin", 0);
            }
            if (settledCount > 0) {
                addCashDeci(l, uid, returned);
                a.putLong("realized", a.getLong("realized") + totalPnl);
                notifyPlayer(l, uid, "期货交割：第 " + seq + " 期主力合约按现货指数现金交割 " + settledCount + " 手，盈亏 " + fmt((int) totalPnl) + " 银币。");
            }
        }
        for (int i = 0; i < GOODS.length; i++) {
            var gt = goods.getCompound(i);
            int spot = gt.getInt("spot");
            int nextOpen = (int) Math.round(spot * (1.0 + GOODS[i].storage * 0.5));
            gt.putInt("fut", nextOpen);
            gt.putInt("futOpen", nextOpen);
            gt.putInt("futPrevClose", nextOpen);
            gt.putInt("open", spot);
            gt.putInt("spotPrevClose", spot);
        }
        for (var c : listedCorps()) {
            var ct = corps().getCompound(c.id);
            ct.putInt("open", ct.getInt("price"));
        }
        pushNews(l, "交割", "自由港清算所完成第 " + seq + " 期八大商品期货现金交割，新一期主力合约正式挂牌", 14, 0.025, -1, 0.0, false);
    }

    void restoreNation(ServerLevel l,HarborStyle nation){
        var owned=Polity.get(l).controlledSites(l,nation);
        if(owned[0]+owned[1]==0)return;
        for(int i=0;i<corpCount();i++){
            var q=corps().getCompound(i);
            if(!isListed(i) && MarketMath.corpMeta(q).nation==nation
                && "所属势力已失去全部主城和属港".equals(q.getString("delistReason"))){
                q.putBoolean("listed",true);q.remove("delistReason");
                q.putInt("prevClose",Math.max(1,q.getInt("price")));
                setDirty();
            }
        }
    }

    void checkNationDelisting(ServerLevel l, HarborStyle nation) {
        checkNationDelisting(l, nation, null);
    }

    private void checkNationDelisting(ServerLevel l, HarborStyle nation, UUID actor) {
        if (nation != null && nation != HarborStyle.WILD) {
            checkNationDelisting(l, nation, Polity.get(l).controlledSites(l, nation), actor);
        }
    }

    private void checkNationDelisting(ServerLevel l, HarborStyle nation, int[] controlled, UUID actor) {
        if (controlled[0] != 0 || controlled[1] != 0) return;
        for (var corp : listedCorps()) {
            if (corp.nation == nation) delist(l, corp, 35, "所属势力已失去全部主城和属港", actor);
        }
    }

    private void delist(ServerLevel l, Corp corp, int residualPercent, String reason, UUID actor) {
        if(corp.id==HarborBank.STOCK)return;
        var quote = corps().getCompound(corp.id);
        int price = quote.getInt("price");
        quote.putBoolean("listed", false);
        quote.putString("delistReason", reason);
        var syndicates = root.getList("syndicates", 10);
        for (var value : syndicates) {
            var syndicate = (CompoundTag) value;
            if (syndicate.getInt("targetCorp") == corp.id) {
                syndicate.putInt("targetCorp", -1);
                syndicate.putInt("stance", 0);
            }
        }

        var accounts = root.getCompound("accounts");
        String positionKey = String.valueOf(corp.id);
        for (String key : accounts.getAllKeys()) {
            UUID uid;
            try { uid = UUID.fromString(key); } catch (IllegalArgumentException e) { continue; }
            var account = accounts.getCompound(key);
            var stocks = account.getCompound("stocks");
            if (!stocks.contains(positionKey, Tag.TAG_COMPOUND)) continue;
            var pos = stocks.getCompound(positionKey);
            int qty = pos.getInt("qty"), avg = pos.getInt("avg");
            stocks.remove(positionKey);
            if (qty == 0) continue;
            long margin = pos.getLong("margin");
            long returned = qty > 0 ? ((long) price * qty * residualPercent + 50) / 100
                : Math.max(0L, margin + (long) (avg - price) * (-qty));
            long cost = qty > 0 ? (long) avg * qty : margin;
            addCashDeci(l, uid, returned);
            account.putLong("realized", account.getLong("realized") + returned - cost);
            String notice = "「" + corp.name + "」退市强制清算，" + (qty > 0 ? "多头残值" : "空头净保证金")
                + "到账 " + fmt(returned) + " 银币。";
            notifyPlayer(l,uid,notice);
        }
        pushNews(l, "退市", "「" + corp.name + "」终止挂牌：" + reason + "。多头按现价 " + residualPercent
            + "% 残值清算，空头按现价平仓。", -1, -.05, -1, 0, true, actor);
    }

    void tryTriggerIpo(ServerLevel l, Random rng) {
        tryTriggerIpo(l, rng, computePolityHealth(l, activeWars(l)), Polity.siteCounts(l));
    }

    private void tryTriggerIpo(ServerLevel l, Random rng, double[] health, int[][] controlled) {
        int listedCount = listedCorps().size();
        if (listedCount >= 30) return;
        var issued = new HashSet<String>();
        for (var value : corps()) issued.add(((CompoundTag) value).getString("ticker"));
        var polity = Polity.get(l);
        Corp best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (var candidate : IPO_POOL) {
            int nation = candidate.nation.ordinal();
            if (issued.contains(candidate.ticker) || controlled[nation][0] + controlled[nation][1] == 0) continue;
            var ledger = polity.ledger(candidate.nation);
            if (listedCount >= 20 && (health[nation] < 1.03 || ledger.treasury < 5000)) continue;
            double score = health[nation] + controlled[nation][2] * .08 + ledger.treasury / 25000.0;
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        if (best == null || listedCount >= 20 && rng.nextDouble() >= (listedCount < 24 ? .45 : .25)) return;
        corps().add(newCorp(best, corpCount()));
        polity.ledger(best.nation).change(420, 0, 0, 0);
        polity.setDirty();
        pushNews(l, "新股", "「" + best.name + "」（" + best.ticker + "）正式挂牌，发行价 "
            + fmt(best.baseDeci) + " 银币，为" + best.polity + "国库募集 420 银币。", -1, .03, -1, 0, true);
    }

    private record MonthlyReport(int corpId, int growth, int events, String text) {}

    void publishMonthlyReports(ServerLevel l, long now) {
        long due = root.getLong("reportTick");
        if (now < due) return;
        long months = (now - due) / MONTH_TICKS + 1L;
        int previous = root.getInt("monthSeq");
        int seq = previous + (int) months;
        boolean annual = seq % 4 == 0;
        boolean skippedYear = previous / 4 != (seq - 1) / 4;
        var controlled = Polity.siteCounts(l);
        for (var nation : Polity.NATIONS) checkNationDelisting(l, nation, controlled[nation.ordinal()], null);
        double[] health = computePolityHealth(l, activeWars(l));
        var corps = corps();
        var goods = root.getList("goods", 10);
        var listed = listedCorps();
        var reports = new ArrayList<MonthlyReport>();
        var annualReports = new ArrayList<MonthlyReport>();
        boolean performanceDelisting = false;
        var pending = new ListTag();
        long impactTick = WorldTime.now(l) + ADVANCE_TICKS;
        for (var c : listed) {
            var ct = corps.getCompound(c.id);
            int voyages = ct.getInt("monthVoyages"), ships = ct.getInt("monthShips");
            int builds = ct.getInt("monthBuilds"), wars = ct.getInt("monthWars");
            int raids = ct.getInt("monthRaids"), finds = ct.getInt("monthFinds");
            double growth = 0.13 * (health[c.nation.ordinal()] - 1.0);
            if (c.outGood >= 0) {
                growth += 0.18 * (goods.getCompound(c.outGood).getInt("spot") / (double) GOODS[c.outGood].baseDeci - 1.0);
            }
            if (c.inGood >= 0) {
                growth -= 0.08 * (goods.getCompound(c.inGood).getInt("spot") / (double) GOODS[c.inGood].baseDeci - 1.0);
            }
            double normalRevenue = c.baseDeci * 8.0;
            growth += 0.23 * Math.tanh(ct.getDouble("monthRev") / normalRevenue);
            growth += 0.003 * Math.min(12L, (long) voyages + ships * 2L + builds + finds);
            if (c.sector == Sector.DEFENSE) growth += 0.006 * Math.min(10, wars);
            if (maritimeTrade(c)) growth -= 0.006 * Math.min(10L, (long) wars + raids);
            int pct = (int) Math.round(Mth.clamp(growth, -0.18, 0.28) * 100.0);
            boolean weak = (ct.getInt("fair") < c.baseDeci * .48 || health[c.nation.ordinal()] < .78) && pct <= -5;
            int weakMonths = c.id==HarborBank.STOCK?0:Math.max(0, ct.getInt("weakMonths") + (weak ? 1 : -1));
            ct.putInt("weakMonths", weakMonths);
            if (weakMonths >= 3 && !ct.getBoolean("stWarn")) {
                ct.putBoolean("stWarn", true);
                pushNews(l, "财讯", "「" + c.name + "」连续经营承压，交易所标记 *ST。", -1, -.025, -1, 0, false);
            }
            if (weakMonths >= 5 && listed.size() > 20 && !performanceDelisting) {
                delist(l, c, 65, "经营状况持续恶化", null);
                performanceDelisting = true;
                continue;
            }
            String rating = pct >= 12 ? "超预期" : pct >= 4 ? "稳健增长" : pct <= -4 ? "业绩承压" : "基本持平";
            var events = new StringJoiner("/");
            if (voyages > 0) events.add("跑商" + voyages + "航次");
            if (ships > 0) events.add("新舰下水" + ships + "艘");
            if (builds > 0) events.add("营建" + builds + "处");
            if (wars > 0) events.add("战事" + wars + "起");
            if (raids > 0) events.add("劫掠" + raids + "起");
            if (finds > 0) events.add("寻获财宝" + finds + "次");
            if(c.id==HarborBank.STOCK){
                var bank=HarborBank.ledger(l);
                events.add("存款 "+bank.getLong("deposits")+" 银");
                events.add("本期净利息 "+bank.getLong("netInterest")+" 银");
                bank.putLong("netInterest",0);Campaign.get(l).setDirty();
            }
            String line = String.format(Locale.ROOT, "第%d月报 营收%+d%%(%s)", seq, pct, rating);
            if (events.length() > 0) line += " · " + events;
            var report = new CompoundTag();
            report.putInt("corp", c.id);
            report.putInt("pct", pct);
            setReport(ct, "lastReport", line, impactTick);
            report.putDouble("revenue", ct.getDouble("monthRev"));
            reports.add(new MonthlyReport(c.id, pct, voyages + ships + builds + wars + raids + finds, line));
            if (skippedYear) resetYear(ct);
            accumulateYear(ct, pct);
            if (annual) {
                int recorded = ct.getInt("yearMonths");
                int annualPct = (int) Math.round(ct.getInt("yearGrowth") / (double) recorded);
                int yearShips = ct.getInt("yearShips"), yearWars = ct.getInt("yearWars");
                int yearRaids = ct.getInt("yearRaids"), yearFinds = ct.getInt("yearFinds");
                String yearLine = String.format(Locale.ROOT,
                    "第%d年 · %d期营收累计 %,.0f 银 · 平均增速 %+d%% · 舰船 %d / 战事 %d / 劫掠 %d / 财宝 %d",
                    seq / 4, recorded, ct.getDouble("yearRev"), annualPct, yearShips, yearWars, yearRaids, yearFinds);
                setReport(ct, "lastAnnualReport", yearLine, impactTick);
                report.putInt("annualPct", annualPct);
                report.putDouble("annualRevenue", ct.getDouble("yearRev"));
                annualReports.add(new MonthlyReport(c.id, annualPct, yearShips + yearWars + yearRaids + yearFinds, yearLine));
                resetYear(ct);
            }
            resetMonth(ct);
            pending.add(report);
        }
        if (!pending.isEmpty()) {
            var batch = new CompoundTag();
            batch.put("reports", pending);
            enqueue(batch, impactTick);
        }
        reports.sort(Comparator.comparingInt(MonthlyReport::growth).reversed());
        var headlines = new LinkedHashSet<MonthlyReport>();
        if (!reports.isEmpty()) {
            headlines.add(reports.getFirst());
            headlines.add(reports.getLast());
        }
        reports.stream().sorted(Comparator.comparingInt(MonthlyReport::events).reversed())
            .filter(r -> r.events() > 0 && !headlines.contains(r)).limit(2).toList().forEach(headlines::add);
        for (var report : reports) {
            if (headlines.size() >= 3) break;
            headlines.add(report);
        }
        for (var report : headlines) {
            addNews(l, "月报", corpMeta(report.corpId()).name + " · " + report.text(),
                report.growth() / 100.0, false, impactTick, false, null,new int[]{report.corpId()},new int[0]);
        }
        if (!annualReports.isEmpty()) {
            annualReports.sort(Comparator.comparingInt(MonthlyReport::growth).reversed());
            var annualHeadlines = new LinkedHashSet<>(List.of(annualReports.getFirst(), annualReports.getLast()));
            for (var report : annualHeadlines) {
                addNews(l, "年报", corpMeta(report.corpId()).name + " · " + report.text(),
                    report.growth() / 100.0, false, impactTick, false, null,new int[]{report.corpId()},new int[0]);
            }
        }
        root.putLong("monthVoyages", 0L);
        root.putInt("monthSeq", seq);
        root.putLong("reportTick", due + months * MONTH_TICKS);
        Random rng = new Random(SeaTerrain.mix(l.getSeed(), seq, 908));
        tryTriggerIpo(l, rng, health, controlled);
        setDirty();
    }

    private void applyReport(ServerLevel l, CompoundTag report) {
        int id = report.getInt("corp");
        if (!isListed(id)) return;
        var quote = corps().getCompound(id);
        var corp = MarketMath.corpMeta(quote);
        int pct = report.getInt("pct");
        if (Math.abs(pct) >= 4) shockCorp(id, Mth.clamp(pct * .003, -.05, .06));
        Polity.onCorporateReport(l, corp, pct, false, report.getDouble("revenue"));
        if (report.contains("annualPct")) {
            int annualPct = report.getInt("annualPct");
            if (Math.abs(annualPct) >= 4) shockCorp(id, Mth.clamp(annualPct * .004, -.07, .08));
            Polity.onCorporateReport(l, corp, annualPct, true, report.getDouble("annualRevenue"));
        }
        quote.putInt("monthStartPrice", quote.getInt("price"));
    }

    private static void setReport(CompoundTag quote, String key, String report, long impactTick) {
        quote.putString(key + "Previous", quote.getString(key));
        quote.putString(key, report);
        quote.putLong(key + "Impact", impactTick);
    }

    static String visibleReport(CompoundTag quote, String key, int tier, long now) {
        if (quote.contains(key + "Impact") && now < quote.getLong(key + "Impact") + revealOffsetTicks(tier)) {
            return quote.getString(key + "Previous");
        }
        return quote.getString(key);
    }

    void triggerIslandRaid(ServerLevel l, Random rng) {
        var chart = WorldChart.of(l.getSeed());
        var sites = new ArrayList<>(chart.towns);
        sites.addAll(chart.resources);
        var realms = Realms.get(l);
        sites.removeIf(site -> {
            var owner = realms.owner(chart, site);
            return owner != null && !realms.hostileAtSea(HarborStyle.CORSAIR, owner.flag());
        });
        if (sites.isEmpty()) return;
        var site = sites.get(rng.nextInt(sites.size()));
        int[] inventory = portInventory(site, l);
        var town = Campaign.get(l).town(site, l);
        var cargo = new ArrayList<Good>();
        for (var g : GOODS) if (inventory[g.id] > 0 && produces(site, town, g)) cargo.add(g);
        if (cargo.isEmpty()) for (var g : GOODS) if (inventory[g.id] > 0) cargo.add(g);
        if (cargo.isEmpty()) return;
        var good = cargo.get(rng.nextInt(cargo.size()));
        int threat = Polity.get(l).pirateThreat(site);
        int lost = Math.min(inventory[good.id], Math.max(3, 12 + rng.nextInt(25) + threat / 4));
        inventory[good.id] -= lost;
        savePortInventory(site, inventory);
        var gt = root.getList("goods", 10).getCompound(good.id);
        gt.putDouble("supply", Math.max(120.0, gt.getDouble("supply") - lost * 2.2));
        double loss = lost * gt.getInt("spot") / 10.0;
        Polity.onIslandRaid(l, site, lost, loss);
        for (var c : listedCorps()) if (c.sector == Sector.SHIPPING) {
            shockCorp(c.id, -0.04);
            creditMonth(c.id, -loss * 0.18, "monthRaids");
        }
        creditMonth(16, loss * 0.10, "monthRaids");
        pushNews(l, "劫掠", "黑湾私掠团突袭 " + site.name() + "，劫掠 " + lost + " 箱" + good.name + "，航运险费飙升",
            16, 0.045, good.id, 0.055, true);
    }

    void triggerTreasureDiscovery(ServerLevel l, Random rng) {
        var chart = WorldChart.of(l.getSeed());
        var site = chart.resources.get(rng.nextInt(chart.resources.size()));
        var harbor = chart.nearestPort(site.x(), site.z(), Double.POSITIVE_INFINITY);
        var owner = Realms.get(l).owner(chart, harbor);
        var islandOwner = Realms.get(l).owner(chart, site);
        int local = corpForNation(islandOwner != null ? islandOwner.flag() : owner == null ? harbor.style() : owner.flag(), false);
        Polity.onTreasure(l, islandOwner == null ? harbor : site, 140);
        boolean iron = site.kind() == GOODS[1].islandA || site.kind() == GOODS[1].islandB;
        boolean pearls = site.kind() == GOODS[4].islandA || site.kind() == GOODS[4].islandB;
        int goodId = iron ? 1 : pearls ? 4 : 6;
        String find = iron ? "富矿脉" : pearls ? "天然珠礁" : "古沉船财宝";
        // A new deposit expands supply. A salvage expedition consumes canvas for its fleet.
        double commodityShock = iron || pearls ? -0.035 : 0.025;
        creditMonth(local, iron || pearls ? 620.0 : 460.0, "monthFinds");
        pushNews(l, "财宝", "探险船队在 " + site.name() + " 发现" + find + "，引发" + harbor.name() + "资本热潮",
            local, 0.055, goodId, commodityShock, true);
    }

    private void emitMacroEvent(ServerLevel l, Random rng) {
        int kind = rng.nextInt(8);
        switch (kind) {
            case 0 -> {
                var synds = root.getList("syndicates", 10);
                int si = rng.nextInt(SYNDICATES.length);
                int target = synds.getCompound(si).getInt("targetCorp");
                int stance = synds.getCompound(si).getInt("stance");
                if (isListed(target) && stance != 0) {
                    var mc = corpMeta(target);
                    String headline = switch (rng.nextInt(3)) {
                        case 0 -> SYNDICATES[si].name + "近期频密调度" + mc.polity + mc.sector.label + "板块票据贴现，席位头寸似有调整";
                        case 1 -> "港务风声：" + SYNDICATES[si].name + "旗下承兑席位近两日与" + mc.polity + "商帮往来频仍，意图难测";
                        default -> SYNDICATES[si].name + "在" + mc.sector.label + "板块大宗交割量异动，市面揣测其正悄然换仓";
                    };
                    scheduleNews(l, "财团", headline, target, stance * 0.032, -1, 0.0, false);
                }
            }
            case 1 -> scheduleNews(l, "丰收", "瓦伦庄园与金穗岛迎来晴暖丰年，红酒与军需粮草产区库存充盈", 2, 0.035, 0, -0.06, false);
            case 2 -> scheduleNews(l, "矿讯", "北境寒潮封冻部分矿井航道，北境精铁近期发运趋紧", 4, -0.03, 1, 0.07, false);
            case 3 -> scheduleNews(l, "风潮", "东洋季风顺畅，明州丝绸与萨法尔香料远洋订货会成交火热", 0, 0.045, 2, 0.05, false);
            case 4 -> scheduleNews(l, "秘闻", "天驱总坛观测到双月潮汐异象，天驱药剂材料行高价收购南洋南珠与香料", 19, 0.065, 4, 0.06, false);
            case 5 -> triggerIslandRaid(l, rng);
            case 6 -> triggerTreasureDiscovery(l, rng);
            default -> scheduleNews(l, "船政", "列国商船队集中换装新帆，泽兰帆布与铁炉重钢订单稳步增长", 12, 0.04, 6, 0.045, false);
        }
    }

    private static String newsCategory(String tag) {
        return switch (tag) {
            case "战报", "停战", "劫掠", "捷报", "海难", "战损", "政局", "征兵", "军工", "军政", "资源" -> "war";
            case "月报", "分红", "交割", "年报", "财讯", "新股", "退市" -> "report";
            default -> "trade";
        };
    }

    // ---- Dynamic World Event Hooks (Player & NPC Actions -> News & Market Shocks) ----
    record CorpImpact(int corp, double shock, double revenue, String counter) {}

    void pushNews(ServerLevel l, String tag, String text, List<CorpImpact> impacts,
                  int[] goods, double goodShock, boolean major) {
        double sentiment = impacts.stream().mapToDouble(CorpImpact::shock).average().orElse(0);
        applyImpacts(impacts, goods, goodShock);
        addNews(l, tag, text, sentiment + goodShock, major, WorldTime.now(l), true, null,
            impacts.stream().mapToInt(CorpImpact::corp).distinct().toArray(),goods);
    }

    void scheduleNews(ServerLevel l, String tag, String text, List<CorpImpact> impacts,
                      int[] goods, double goodShock, boolean major) {
        long impactTick = WorldTime.now(l) + ADVANCE_TICKS;
        var pending = new CompoundTag();
        var companies = new ListTag();
        for (var impact : impacts) {
            var entry = new CompoundTag();
            entry.putInt("corp", impact.corp());
            entry.putDouble("shock", impact.shock());
            entry.putDouble("revenue", impact.revenue());
            if (impact.counter() != null) entry.putString("counter", impact.counter());
            companies.add(entry);
        }
        pending.put("companies", companies);
        pending.putIntArray("goods", goods);
        pending.putDouble("goodShock", goodShock);
        enqueue(pending, impactTick);
        double sentiment = impacts.stream().mapToDouble(CorpImpact::shock).average().orElse(0);
        addNews(l, tag, text, sentiment + goodShock, major, impactTick, false, null,
            impacts.stream().mapToInt(CorpImpact::corp).distinct().toArray(),goods);
    }

    private void scheduleNews(ServerLevel l, String tag, String text, int corp, double corpShock,
                              int good, double goodShock, boolean major) {
        var companies = List.of(new CorpImpact(corp, corpShock, 0, null));
        scheduleNews(l, tag, text, companies, good < 0 ? new int[0] : new int[]{good}, goodShock, major);
    }

    private void enqueue(CompoundTag entry, long impactTick) {
        entry.putLong("impactTick", impactTick);
        if (!root.contains("pendingShocks")) root.put("pendingShocks", new ListTag());
        root.getList("pendingShocks", 10).add(entry);
        setDirty();
    }

    private void applyImpacts(List<CorpImpact> impacts, int[] goods, double goodShock) {
        for (var impact : impacts) {
            shockCorp(impact.corp(), impact.shock());
            if (impact.revenue() != 0 || impact.counter() != null) {
                creditMonth(impact.corp(), impact.revenue(), impact.counter());
            }
        }
        for (int good : goods) shockGood(good, goodShock);
    }

    static void flushPending(ServerLevel l, long now) {
        var exchange = get(l);
        exchange.applyPending(l, now);
        for (var player : l.players()) exchange.deliverNotices(player, now);
        exchange.trimNews(now);
    }

    private void applyPending(ServerLevel l, long now) {
        var pending = root.getList("pendingShocks", 10);
        for (int i = 0; i < pending.size();) {
            var entry = pending.getCompound(i);
            if (now < entry.getLong("impactTick")) {
                i++;
                continue;
            }
            if (entry.contains("reports", Tag.TAG_LIST)) {
                for (var report : entry.getList("reports", 10)) applyReport(l, (CompoundTag) report);
            } else {
                var impacts = new ArrayList<CorpImpact>();
                for (var value : entry.getList("companies", 10)) {
                    var c = (CompoundTag) value;
                    impacts.add(new CorpImpact(c.getInt("corp"), c.getDouble("shock"), c.getDouble("revenue"),
                        c.contains("counter") ? c.getString("counter") : null));
                }
                applyImpacts(impacts, entry.getIntArray("goods"), entry.getDouble("goodShock"));
            }
            pending.remove(i);
            setDirty();
        }
        for (var value : root.getList("news", 10)) {
            var item = (CompoundTag) value;
            if (!item.getBoolean("applied") && now >= item.getLong("impactTick")) {
                item.putBoolean("applied", true);
                setDirty();
            }
        }
    }

    void pushNews(ServerLevel l, String tag, String text, int corpId, double corpShock, int goodId, double goodShock,
                  boolean major) {
        pushNews(l, tag, text, corpId, corpShock, goodId, goodShock, major, null);
    }

    void pushNews(ServerLevel l, String tag, String text, int corpId, double corpShock, int goodId, double goodShock,
                  boolean major, UUID actor) {
        shockCorp(corpId, corpShock);
        shockGood(goodId, goodShock);
        addNews(l, tag, text, corpShock + goodShock, major, WorldTime.now(l), true, actor,
            corpId<0?new int[0]:new int[]{corpId},goodId<0?new int[0]:new int[]{goodId});
    }

    private void addNews(ServerLevel l, String tag, String text, double sentiment, boolean major,
                         long impactTick, boolean applied, UUID actor, int[] companies, int[] goods, HarborStyle... belligerents) {
        var item = new CompoundTag();
        long now = WorldTime.now(l);
        if(belligerents.length==2){
            item.putString("warA",belligerents[0].getSerializedName());
            item.putString("warB",belligerents[1].getSerializedName());
        }
        item.putIntArray("companies",companies);
        item.putIntArray("goods",goods);
        item.putLong("day", tradingDay(l) + 1);
        item.putLong("tick", now);
        item.putLong("impactTick", impactTick);
        item.putString("tag", tag);
        item.putString("cat", newsCategory(tag));
        item.putString("text", text);
        item.putBoolean("major", major);
        item.putBoolean("applied", applied);
        item.put("notifiedPlayers", new CompoundTag());
        item.putInt("infoTier", switch (tag) {
            case "财团", "秘闻", "异动", "逼空" -> 2;
            case "商讯", "期市", "征兵", "军工", "军政", "资源", "船政", "矿讯", "丰收", "风潮", "夜盘" -> major ? 0 : 1;
            default -> 0;
        });
        item.putInt("bias", sentiment > .005 ? 1 : sentiment < -.005 ? -1 : 0);
        if (actor != null) item.putUUID("actor", actor);

        // During night market closure, stack telegraphs for unified release at morning open
        boolean urgent=tag.equals("巨变") || belligerents.length==2 || tag.equals("战报") && actor!=null;
        if (isClosed() && !inOpeningAuction && !urgent && !tag.equals("收市")) {
            if (!root.contains("overnightNews", Tag.TAG_LIST)) root.put("overnightNews", new ListTag());
            var overnight = root.getList("overnightNews", Tag.TAG_COMPOUND);
            overnight.add(item);
            while (overnight.size() > MAX_OVERNIGHT_NEWS) overnight.remove(0);
            setDirty();
            return;
        }

        if (!root.contains("news")) root.put("news", new ListTag());
        var list = root.getList("news", 10);
        list.add(0, item);
        trimNews(now);

        for (var player : l.players()) {
            int tier = statusTierFor(l, player.getUUID());
            if (urgent || canSeeNews(item, player.getUUID(), tier, now)) deliverNews(player, item, now);
        }
        setDirty();
    }

    private static long newsExpiryTicks() {
        return revealOffsetTicks(0) + 60L;
    }

    private void trimNews(long now) {
        var list = root.getList("news", 10);
        long keep = newsExpiryTicks();
        while (list.size() > MAX_NEWS && now > list.getCompound(list.size() - 1).getLong("impactTick") + keep) {
            list.remove(list.size() - 1);
            setDirty();
        }
    }

    static int statusTier(ServerLevel l, UUID uid) {
        return get(l).statusTierFor(l, uid);
    }

    /** 2.15.18 Political / faction status rank (0..4) across Lawful Nations, Independent Sovereigns, Corsair Way & Neutral Diplomacy. */
    static int factionStatusLevel(ServerLevel l, UUID uid) {
        var realms = Realms.get(l);
        var hero = Campaign.get(l).hero(uid);
        int best = 0;

        // 1. Sworn to a lawful nation (standing reflects court trust & noble/ministerial office)
        var sworn = realms.faction(uid);
        if (sworn != null && sworn != HarborStyle.CORSAIR) {
            int st = realms.standing(uid, sworn);
            if (st >= 80) best = Math.max(best, 4);
            else if (st >= 55) best = Math.max(best, 3);
            else if (st >= 30) best = Math.max(best, 2);
            else if (st >= 0) best = Math.max(best, 1);
        }

        // 2. Independent sovereign (founded colonies + conquered player cities)
        if (realms.isIndependent(uid)) {
            int[] colStats = Colonies.playerColonyStats(l, uid);
            int totalSites = colStats[0] + realms.ownedSiteCount(uid);
            int maxColLv = colStats[1];
            if (totalSites >= 3 || maxColLv >= 4) best = Math.max(best, 4);
            else if (totalSites >= 2 || maxColLv >= 3) best = Math.max(best, 3);
            else if (totalSites >= 1) best = Math.max(best, 2);
            else best = Math.max(best, 1);
        }

        // 3. Corsair Way (0..4 maps directly: Privateer -> Captain -> Raider -> Pirate Warlord -> Pirate King)
        if (CorsairWay.isPirate(hero) || sworn == HarborStyle.CORSAIR) {
            int pRank = CorsairWay.rank(hero);
            best = Math.max(best, sworn == HarborStyle.CORSAIR ? Math.max(1, pRank) : pRank);
        }

        // 4. Unaligned diplomatic merchant standing (caps at level 2 unless holding formal realm/sovereign/pirate status)
        int maxStand = -100;
        for (var n : Polity.NATIONS) maxStand = Math.max(maxStand, realms.standing(uid, n));
        int pacts = realms.tradePactCount(uid);
        if (maxStand >= 75 && pacts >= 2) best = Math.max(best, 2);
        else if (maxStand >= 40 || pacts >= 1 || realms.mercenaryEmployer(l, uid) != null) best = Math.max(best, 1);

        return best;
    }

    static String factionStatusLabel(ServerLevel l, UUID uid) {
        var realms = Realms.get(l);
        var hero = Campaign.get(l).hero(uid);
        int lv = factionStatusLevel(l, uid);
        if (CorsairWay.isPirate(hero) || realms.faction(uid) == HarborStyle.CORSAIR) {
            return CorsairWay.rankTitle(Math.max(CorsairWay.rank(hero), realms.faction(uid) == HarborStyle.CORSAIR ? 1 : 0))
                + " · 地位" + lv + "阶";
        }
        if (realms.isIndependent(uid)) {
            return switch (lv) {
                case 4 -> "群岛霸主 · 地位4阶";
                case 3 -> "自治领主 · 地位3阶";
                case 2 -> "开埠城主 · 地位2阶";
                default -> "自立旗主 · 地位1阶";
            };
        }
        var sworn = realms.faction(uid);
        if (sworn != null) {
            String title = switch (lv) {
                case 4 -> "柱国勋爵";
                case 3 -> "封疆重臣";
                case 2 -> "在籍官绅";
                default -> "入籍船长";
            };
            return title + " · 地位" + lv + "阶";
        }
        return switch (lv) {
            case 2 -> "特许大商 · 地位2阶";
            case 1 -> "通商船长 · 地位1阶";
            default -> "无籍散客 · 地位0阶";
        };
    }

    private int statusTierFor(ServerLevel l, UUID uid) {
        var player = l.getServer().getPlayerList().getPlayer(uid);
        if (player != null && player.isCreative()) return 4;
        var hero = Campaign.get(l).hero(uid);
        var account = root.getCompound("accounts").getCompound(uid.toString());
        long worth = hero.getInt("silver") * 10L + account.getInt("deci");
        var stocks = account.getCompound("stocks");
        for (String key : stocks.getAllKeys()) {
            int id = Integer.parseInt(key);
            if (!isListed(id)) continue;
            var pos = stocks.getCompound(key);
            int qty = pos.getInt("qty"), price = corps().getCompound(id).getInt("price");
            if (qty > 0) worth += (long) price * qty;
            if (qty < 0) worth += Math.max(0L, pos.getLong("margin") + (long) (pos.getInt("avg") - price) * (-qty));
        }
        var futures = account.getCompound("futures");
        var goods = root.getList("goods", 10);
        for (var good : GOODS) {
            var pos = futures.getCompound(String.valueOf(good.id));
            int lots = pos.getInt("lots");
            if (lots == 0) continue;
            int price = goods.getCompound(good.id).getInt("fut");
            worth += Math.max(0L, pos.getLong("margin") + (long) (price - pos.getInt("entry")) * LOT_SIZE * lots);
        }
        int rep = hero.getInt("rep");
        int fStatus = factionStatusLevel(l, uid);
        if (rep >= 260 && fStatus >= 4 && worth >= 1_500_000L) return 4;
        if (rep >= 150 && fStatus >= 3 && worth >= 450_000L) return 3;
        if (rep >= 75 && fStatus >= 2 && worth >= 120_000L) return 2;
        if (rep >= 25 && (fStatus >= 1 || worth >= 40_000L)) return 1;
        return 0;
    }

    static long revealOffsetTicks(int tier) {
        return switch (tier) {
            case 4 -> -40L;
            case 3 -> 60L;
            case 2 -> 160L;
            case 1 -> 300L;
            default -> 480L;
        };
    }

    static int maxInfoTier(int tier) {
        return Math.clamp(tier, 0, 2);
    }

    static String statusLabel(int tier) {
        return switch (tier) {
            case 4 -> "群岛巨擘";
            case 3 -> "列国勋贵";
            case 2 -> "商界名流";
            case 1 -> "初露锋芒";
            default -> "草根散户";
        };
    }

    private static String intelHint(int tier) {
        return switch (tier) {
            case 4 -> "密电提前 2 秒 · 含暗盘风声（已达最高情报等级）";
            case 3 -> "行情后 3 秒 · 升4级需名望260+地位4阶+净值15万银";
            case 2 -> "行情后 8 秒 · 升3级需名望150+地位3阶+净值4.5万银";
            case 1 -> "行情后 15 秒 · 升2级需名望75+地位2阶+净值1.2万银";
            default -> "行情后 24 秒 · 升1级需名望25+(势力立足或净值4千银)";
        };
    }

    private static boolean canSeeNews(CompoundTag item, UUID uid, int tier, long now) {
        if (now < item.getLong("tick")) return false;
        if(item.contains("warA") || item.getString("tag").equals("巨变"))return true;
        if (item.hasUUID("actor") && uid.equals(item.getUUID("actor"))) return true;
        if (item.getInt("infoTier") > maxInfoTier(tier)) return false;
        return (tier >= 4 || item.getBoolean("applied")) && now >= item.getLong("impactTick") + revealOffsetTicks(tier);
    }

    ListTag visibleNews(ServerLevel l, UUID uid) {
        return visibleNews(uid, statusTierFor(l, uid), WorldTime.now(l));
    }

    ListTag visibleNews(UUID uid, int tier, long now) {
        var result = new ListTag();
        var personal=root.getCompound("accounts").getCompound(uid.toString()).getList("personalFeed",10);
        int cursor=0;
        for (var value : root.getList("news", 10)) {
            var item = (CompoundTag) value;
            if (!canSeeNews(item, uid, tier, now)) continue;
            while(cursor<personal.size() && personal.getCompound(cursor).getLong("tick")>=item.getLong("tick")){
                result.add(personal.getCompound(cursor++).copy());
                if(result.size()>=MAX_NEWS)return result;
            }
            var copy = new CompoundTag();
            copy.putLong("day", item.getLong("day"));
            copy.putString("tag", item.getString("tag"));
            copy.putString("text", item.getString("text"));
            copy.putString("cat", item.getString("cat"));
            copy.putInt("bias", item.getInt("bias"));
            copy.putBoolean("major", item.getBoolean("major"));
            copy.putBoolean("early", now < item.getLong("impactTick"));
            result.add(copy);
            // Reserve space for account receipts even on a crowded war-news day.
            if (result.size() - cursor >= MAX_NEWS - personal.size()) break;
        }
        while(cursor<personal.size() && result.size()<MAX_NEWS)result.add(personal.getCompound(cursor++).copy());
        return result;
    }

    private void deliverNotices(ServerPlayer player, long now) {
        var account = root.getCompound("accounts").getCompound(player.getUUID().toString());
        var settlements = account.getList("delistNotices", Tag.TAG_STRING);
        if (!settlements.isEmpty()) {
            for (int i = 0; i < settlements.size(); i++) Campaign.msg(player, settlements.getString(i));
            account.remove("delistNotices");
            setDirty();
        }
        var news = root.getList("news", 10);
        int tier=-1;
        String uid=player.getUUID().toString();
        for (int i = news.size() - 1; i >= 0; i--) {
            var item = news.getCompound(i);
            // Avoid repricing every holding on idle passage steps. Messages stay in the ledger.
            if(item.getBoolean("archived") || now>item.getLong("impactTick")+newsExpiryTicks()
                || now<item.getLong("tick") || item.contains("notifiedPlayers") && item.getCompound("notifiedPlayers").getBoolean(uid))continue;
            if(tier<0)tier=statusTierFor(player.serverLevel(),player.getUUID());
            if (canSeeNews(item, player.getUUID(), tier, now)) deliverNews(player, item, now);
        }
    }

    private record Alert(int priority,String text) {}
    private final Map<UUID,Alert> passageAlerts=new HashMap<>();
    private final Map<UUID,Long> lastFinancialAlert=new HashMap<>();

    int priority(ServerPlayer player,CompoundTag item){
        String tag=item.getString("tag");
        UUID uid=player.getUUID();
        if(tag.equals("巨变") || (tag.equals("政局") && item.getString("text").startsWith("【新君继位】")))return 3;
        if(item.hasUUID("actor") && uid.equals(item.getUUID("actor"))){
            if(tag.equals("战报") || tag.equals("停战") || tag.equals("海难"))return 3;
            return 0; // The action itself already returned a receipt.
        }
        if(item.contains("warA")){
            var l=player.serverLevel();
            var chart=WorldChart.of(l.getSeed());
            for(var port:chart.ports()){
                if(Math.hypot(port.x()-player.getX(),port.z()-player.getZ())>600)continue;
                var owner=Realms.get(l).owner(chart,port);
                if(owner==null)continue;
                String id=owner.flag().getSerializedName();
                if(id.equals(item.getString("warA")) || id.equals(item.getString("warB")))return 2;
            }
        }
        var account=root.getCompound("accounts").getCompound(uid.toString());
        var stocks=account.getCompound("stocks");
        for(int id:item.getIntArray("companies"))
            if(id>=0 && stocks.getCompound(String.valueOf(id)).getInt("qty")!=0)return 1;
        var futures=account.getCompound("futures");
        for(int id:item.getIntArray("goods"))
            if(id>=0 && futures.getCompound(String.valueOf(id)).getInt("lots")!=0)return 1;
        return 0;
    }

    private void alert(ServerPlayer p,int priority,String text){
        if(WorldTime.travelling(p.serverLevel())){
            passageAlerts.merge(p.getUUID(),new Alert(priority,text),(a,b)->a.priority>b.priority?a:b);
            return;
        }
        if(priority==1){
            long now=WorldTime.now(p.serverLevel());
            if(now-lastFinancialAlert.getOrDefault(p.getUUID(),-200L)<200)return;
            lastFinancialAlert.put(p.getUUID(),now);
        }
        p.sendSystemMessage(Component.literal(text));
    }

    void finishPassage(ServerLevel l){
        for(var p:l.players()){
            var alert=passageAlerts.get(p.getUUID());
            if(alert!=null)p.sendSystemMessage(Component.literal(alert.text));
        }
        passageAlerts.clear();
    }

    private void deliverNews(ServerPlayer player, CompoundTag item, long now) {
        // The ledger keeps older articles. Chat only delivers current dispatches.
        if (item.getBoolean("archived") || now > item.getLong("impactTick") + newsExpiryTicks()) return;
        var notified = Campaign.section(item, "notifiedPlayers");
        String key = player.getUUID().toString();
        if (notified.getBoolean(key)) return;
        String early = now < item.getLong("impactTick") ? "§d[内幕] " : "";
        int priority=priority(player,item);
        if(priority>0) alert(player,priority,early+"§b[群岛电报 · "+item.getString("tag")+"] §f"+item.getString("text"));
        notified.putBoolean(key, true);
        setDirty();
    }

    private void addOps(int corpId, double ops) {
        if (!isListed(corpId)) return;
        var corp = root.getList("corps", 10).getCompound(corpId);
        corp.putDouble("ops", Mth.clamp(corp.getDouble("ops") + ops, -25.0, 25.0));
    }

    void creditMonth(int corpId, double revenue, String counter) {
        if (!isListed(corpId)) return;
        var corp = root.getList("corps", 10).getCompound(corpId);
        corp.putDouble("monthRev", corp.getDouble("monthRev") + revenue);
        if (counter != null) corp.putInt(counter, corp.getInt(counter) + 1);
        setDirty();
    }

    private void recordWarOrders(HarborStyle a, HarborStyle b, double orders, double disruption) {
        for (var c : listedCorps()) {
            if (c.nation != a && c.nation != b) continue;
            if (c.sector == Sector.DEFENSE) creditMonth(c.id, orders, "monthWars");
            if (maritimeTrade(c)) creditMonth(c.id, -disruption, "monthWars");
        }
    }

    private void addDemand(int goodId, double demand) {
        if (goodId < 0) return;
        var good = root.getList("goods", 10).getCompound(goodId);
        good.putDouble("demand", good.getDouble("demand") + demand);
    }

    private void shockCorp(int corpId, double shock) {
        if (!isListed(corpId) || shock == 0) return;
        if(corpId==HarborBank.STOCK)shock=Mth.clamp(shock*.35,-.025,.025);
        addOps(corpId, shock * 8.0);
        if (isClosed() && !inOpeningAuction) {
            accumulateOvernightCorpShock(corpId, shock);
            return;
        }
        var corp = corps().getCompound(corpId);
        shockQuote(corp, "price", "hist", shock, corp.getInt("baseDeci"), .22, 4.8);
        corp.putDouble("shock", Mth.clamp(corp.getDouble("shock") + shock, -0.30, 0.30));
    }

    private void shockGood(int goodId, double shock) {
        if (goodId < 0 || goodId >= GOODS.length || shock == 0) return;
        var good = root.getList("goods", 10).getCompound(goodId);
        if (shock > 0) addDemand(goodId, shock * 900.0);
        else if (shock < 0) good.putDouble("supply", good.getDouble("supply") - shock * 900.0);
        if (isClosed() && !inOpeningAuction) {
            accumulateOvernightGoodShock(goodId, shock);
            return;
        }
        int base = GOODS[goodId].baseDeci;
        shockQuote(good, "spot", "spotHist", shock, base, .30, 4.20);
        shockQuote(good, "fut", "futHist", shock, base, .28, 4.50);
        good.putDouble("shock", Mth.clamp(good.getDouble("shock") + shock, -0.30, 0.30));
    }

    private static void shockQuote(CompoundTag asset, String quote, String history, double shock,
                                   int base, double minimum, double maximum) {
        int previous = asset.getInt(quote);
        int next = Mth.clamp((int) Math.round(previous * Math.exp(shock)), (int) (base * minimum), (int) (base * maximum));
        if (next == previous) return;
        asset.putInt(quote, next);
        asset.putIntArray(history, pushHistory(asset.getIntArray(history), next));
    }

    private static boolean maritimeTrade(Corp c) {
        return c.sector == Sector.TRADE || c.sector == Sector.SHIPPING;
    }

    private void shockPolities(HarborStyle a, HarborStyle b, double trade, double defense) {
        for (var c : listedCorps()) {
            if (c.nation != a && c.nation != b) continue;
            if (trade != 0 && maritimeTrade(c)) shockCorp(c.id, trade);
            if (defense != 0 && c.sector == Sector.DEFENSE) shockCorp(c.id, defense);
        }
    }

    static void onDiplomacyChanged(ServerLevel l, HarborStyle a, HarborStyle b, Realms.Relation prev,
                                   Realms.Relation next, String reason, boolean announce) {
        onDiplomacyChanged(l, a, b, prev, next, reason, announce, null);
    }

    static void onDiplomacyChanged(ServerLevel l, HarborStyle a, HarborStyle b, Realms.Relation prev,
                                   Realms.Relation next, String reason, boolean announce, UUID actor) {
        var ex = get(l);
        var chart = WorldChart.of(l.getSeed());
        String parties = chart.nations.get(a).name() + "与" + chart.nations.get(b).name();
        if (next == Realms.Relation.WAR) {
            ex.shockPolities(a, b, -0.06, 0.07);
            ex.recordWarOrders(a, b, 420.0, 320.0);
            for (int good : new int[]{1, 5, 7}) ex.shockGood(good, 0.065);
            int[] companies=ex.listedCorps().stream().filter(c->(c.nation==a || c.nation==b)
                && (maritimeTrade(c) || c.sector==Sector.DEFENSE)).mapToInt(c->c.id).toArray();
            ex.addNews(l,"战报","【战报】"+parties+"进入交战状态，起因："+reason,
                .065,announce,WorldTime.now(l),true,actor,companies,new int[]{1,5,7},a,b);
        } else if (next == Realms.Relation.TRUCE || next == Realms.Relation.PEACE) {
            if (prev == Realms.Relation.WAR) {
                ex.shockPolities(a, b, 0.05, -0.045);
                ex.shockGood(7, -0.04);
            }
            if (prev == Realms.Relation.WAR || prev == Realms.Relation.TRUCE || announce) {
                String status = next == Realms.Relation.TRUCE ? "达成停战" : "恢复和平";
                ex.pushNews(l, "战报", "【停战】" + parties + status + "，" + reason,
                    -1, 0.05, -1, 0.0, announce, actor);
            }
        } else {
            ex.shockPolities(a, b, 0.04, 0.0);
            ex.pushNews(l, "商讯", parties + "缔结" + next.label + "协议，" + reason,
                -1, 0.04, -1, 0.0, announce, actor);
        }
    }

    static void onPlayerConflict(ServerLevel l, ServerPlayer p, HarborStyle style, String where, String action) {
        var ex = get(l);
        var nation = WorldChart.of(l.getSeed()).nations.get(style);
        ex.shockPolities(style, null, -0.055, 0.045);
        ex.recordWarOrders(style, null, 240.0, 180.0);
        ex.shockGood(5, 0.045);
        ex.shockGood(7, 0.045);
        ex.pushNews(l, "战报", "玩家 " + p.getScoreboardName() + " 在 " + where + " " + action
            + "，与 " + nation.name() + " 爆发武装冲突！", -1, -0.055, -1, 0.0, true, p.getUUID());
    }

    static String describeSeaPos(ServerLevel l, double x, double z) {
        var chart = WorldChart.of(l.getSeed());
        int bx = Mth.floor(x), bz = Mth.floor(z);
        var port = chart.portNear(bx, bz);
        if (port == null || Math.hypot(x - port.x(), z - port.z()) > 320)
            port = chart.nearestPort(x, z, 320);
        if (port != null) return port.name() + "近海";
        var nation = chart.territory(bx, bz);
        return nation == null ? "公海 (" + bx + ", " + bz + ")" : nation.name() + "海域";
    }

    static void loadMerchantCargo(ServerLevel l, Keel s) {
        if(s.tag.getInt("voyageQty")>0)return;
        var q=s.position();
        var dest=WorldChart.of(l.getSeed()).nearestPort(q.x,q.z,340);
        loadMerchantCargoForPort(l,s,dest);
    }

    static void loadMerchantCargoForPort(ServerLevel l, Keel s, WorldChart.Site targetPort) {
        if(s.tag.getInt("voyageQty")>0)return;
        var t=s.tag;
        t.putLong("lastVoyage",l.getGameTime());
        Campaign.get(l).setDirty();
        if(targetPort==null)return;
        var council=new Statecraft(l);
        for(var port:council.ports)if(port.site().equals(targetPort)){
            var f=council.best(port,s.nation(),t.contains("voyageGood")?t.getInt("voyageGood"):-1);
            if(f==null)return;
            council.dispatch(f);
            t.putString("freightFrom",f.from().flag().getSerializedName());
            t.putString("freightPort",targetPort.key());
            t.putInt("voyageQty",f.units());t.putInt("voyageGood",f.good());
            t.putInt("freightCost",f.silver());
            return;
        }
    }

    /** 1.9.8 Fixed-route merchant port call: automatically unloads cargo into arrivedPort & reloads for nextPort (purely numerical). */
    static boolean dockMerchantTrade(ServerLevel l, Keel s, WorldChart.Site arrivedPort, WorldChart.Site nextPort) {
        return dockMerchantTrade(l,s,arrivedPort,nextPort,true);
    }
    static boolean dockMerchantTrade(ServerLevel l, Keel s, WorldChart.Site arrivedPort, WorldChart.Site nextPort, boolean reload) {
        var t=s.tag;
        if(t.getInt("kind")!=2||t.hasUUID("owner")||t.getBoolean("wreck")||arrivedPort==null)return false;
        t.putLong("lastVoyage",l.getGameTime());
        t.putString("lastPort",arrivedPort.key());
        boolean settled=false;
        int qty=t.getInt("voyageQty"),good=t.getInt("voyageGood");
        var council=new Statecraft(l);
        if(qty>0 && good>=0 && good<GOODS.length){
            for(var port:council.ports)if(port.site().equals(arrivedPort)){
                var source=HarborStyle.CODEC.byName(t.getString("freightFrom"),s.nation()==null?port.flag():s.nation());
                if(!council.realms.atWar(s.nation(),port.flag()) && !council.realms.atWar(source,port.flag())
                    && port.stock()[good]+qty<=800){
                    int silver=t.contains("freightCost")?t.getInt("freightCost")
                        :council.exchange.localPrices(arrivedPort,l,good,port.stock()[good])[1]*qty/10;
                    council.deliver(port,source,good,qty,silver);
                    var ex=council.exchange;
                    for(var c:ex.listedCorps())if(c.id==QF02||c.nation==s.nation()&&maritimeTrade(c)){
                        ex.addOps(c.id,silver*.006);
                        if(c.id!=QF02)ex.creditMonth(c.id,silver*.18,"monthVoyages");
                    }
                    // Merchant port delivery gently replenishes local dockyard supply stocks
                    var dock=CorpGuilds.get(l).dock(port.flag());
                    dock.putInt("timber",Math.min(750,dock.getInt("timber")+4));
                    dock.putInt("iron",Math.min(420,dock.getInt("iron")+2));
                    dock.putInt("canvas",Math.min(520,dock.getInt("canvas")+3));
                    CorpGuilds.get(l).setDirty();
                    settled=true;
                }
                break;
            }
            t.putInt("voyageQty",0);t.remove("freightPort");t.remove("freightCost");t.remove("freightFrom");
        }
        // Reload fresh cargo for the next fixed-route destination port
        if(reload)loadMerchantCargoForPort(l,s,nextPort!=null?nextPort:arrivedPort);
        if(t.getInt("voyageQty")==0)t.putInt("voyageGood",-1);
        t.putInt("cargoTrips",t.getInt("cargoTrips")+1);
        Campaign.get(l).setDirty();
        return settled || t.getInt("voyageQty")>0;
    }
    static void onMerchantVoyage(ServerLevel l,Keel s){
        var t=s.tag;
        if(t.getInt("kind")!=2||t.hasUUID("owner")||t.getBoolean("wreck"))return;
        var q=s.position();var chart=WorldChart.of(l.getSeed());
        var dest=chart.nearestPort(q.x,q.z,340);
        t.putLong("lastVoyage",l.getGameTime());Campaign.get(l).setDirty();
        if(dest==null)return;
        int qty=t.getInt("voyageQty"),good=t.getInt("voyageGood");
        if(qty<=0||good<0||good>=GOODS.length){loadMerchantCargo(l,s);return;}
        var council=new Statecraft(l);
        for(var port:council.ports)if(port.site().equals(dest)){
            var source=HarborStyle.CODEC.byName(t.getString("freightFrom"),s.nation()==null?port.flag():s.nation());
            if(council.realms.atWar(s.nation(),port.flag())||council.realms.atWar(source,port.flag()))return;
            if(t.contains("freightPort")&&!dest.key().equals(t.getString("freightPort")))return;
            // Old saves used abstract voyage units; migrate them once when they reach a port.
            if(!t.contains("freightPort"))qty=Math.clamp(6+(qty-18)/4,1,12);
            if(port.stock()[good]+qty>800)return;
            int silver=t.contains("freightCost")?t.getInt("freightCost"):council.exchange.localPrices(dest,l,good,port.stock()[good])[1]*qty/10;
            council.deliver(port,source,good,qty,silver);
            var ex=council.exchange;
            for(var c:ex.listedCorps())if(c.id==QF02||c.nation==s.nation()&&maritimeTrade(c)){
                ex.addOps(c.id,silver*.006);
                if(c.id!=QF02)ex.creditMonth(c.id,silver*.18,"monthVoyages");
            }
            t.putInt("voyageQty",0);t.remove("freightPort");t.remove("freightCost");t.remove("freightFrom");
            loadMerchantCargo(l,s);
            if(t.getInt("voyageQty")==0)t.putInt("voyageGood",-1);
            return;
        }
    }

    int corpForGood(int goodId) {
        int preferred = switch (goodId) {
            case 0 -> 2;  // CF01 赤帆庄园酒业
            case 1 -> 4;  // SL01 北境矿业公司
            case 2 -> 0;  // DL01 云津官织坊
            case 3 -> 6;  // XS01 鎏沙香料商行
            case 4 -> 8;  // CL01 椰湾采珠行会
            case 5 -> 10; // CT01 炉潮冶炼公司
            case 6 -> 12; // FD01 白翼帆布织造厂
            default -> 9; // CL02 潮林渔粮公司
        };
        if (isListed(preferred)) return preferred;
        for (var c : listedCorps()) if (c.outGood == goodId) return c.id;
        return -1;
    }

    int corpForNation(HarborStyle style, boolean second) {
        int first = -1;
        for (var c : listedCorps()) {
            if (c.nation != style) continue;
            if (!second || first >= 0) return c.id;
            first = c.id;
        }
        return first;
    }

    private void creditSpotCorps(HarborStyle portStyle, int goodId, double boost, double revenue) {
        int local = corpForNation(portStyle, false);
        int producer = corpForGood(goodId);
        addOps(local, boost);
        addOps(producer, boost * 0.8);
        addOps(QF02, boost * 0.6);
        creditMonth(local, revenue * 0.12, null);
        creditMonth(producer, revenue * 0.35, null);
        creditMonth(QF02, revenue * 0.08, null);
    }

    static void onShipSunk(ServerLevel l, Keel s) {
        if(s.tag.getBoolean("exercise") || s.tag.getBoolean("underConstruction") || s.tag.getBoolean("lossPublished"))return;
        s.tag.putBoolean("lossPublished",true);
        var ex = get(l);
        var pos = s.position();
        String where = describeSeaPos(l, pos.x, pos.z);
        var chart = WorldChart.of(l.getSeed());
        var flag = s.nation();
        if (flag == null && s.pirate()) flag = HarborStyle.CORSAIR;
        Polity.onShipSunk(l, s, flag);
        var nation = flag == null ? null : chart.nations.get(flag);
        String fleet = nation != null ? nation.name() + "的" : s.tag.hasUUID("owner") ?
            "玩家 " + shipPlayerName(l, s.tag.getUUID("owner"), "") + " 的" : "";
        if (!s.tag.getString("fleetName").isEmpty()) {
            String commander = s.tag.getString("commanderName");
            fleet += s.tag.getString("fleetName") + (commander.isEmpty() ? "" : "（" + commander + "统领）") + "所属";
        }
        UUID actor = s.tag.hasUUID("attacker") ? s.tag.getUUID("attacker") : null;
        String loss = "在" + where + "沉没";
        if (s.tag.hasUUID("attacker")) {
            loss = "在" + where + "被玩家 " + shipPlayerName(l, s.tag.getUUID("attacker"),
                s.tag.getString("attackerName")) + " 击沉";
        } else if (s.tag.contains("attackerName")) {
            var attackerFlag = HarborStyle.CODEC.byName(s.tag.getString("attackerNation"));
            var attacker = attackerFlag == null ? null : chart.nations.get(attackerFlag);
            loss = "在" + where + "被" + (attacker == null ? "" : attacker.name() + "的")
                + "「" + s.tag.getString("attackerName") + "」击沉";
        }
        int[] cargo = s.tag.getIntArray("cargo");
        int maxGood = -1, maxQty = 0, totalCargo = 0;
        for (int i = 0; i < Math.min(cargo.length, GOODS.length); i++) {
            totalCargo += cargo[i];
            if (cargo[i] > maxQty) { maxQty = cargo[i]; maxGood = i; }
        }
        s.tag.putIntArray("cargo", new int[GOODS.length]);

        if (s.pirate()) {
            for (var c : ex.listedCorps()) if (c.sector == Sector.SHIPPING) {
                ex.creditMonth(c.id, 135.0, null);
                ex.shockCorp(c.id, c.id == QF02 ? 0.05 : 0.045);
            }
            ex.shockCorp(17, -0.05);
            ex.pushNews(l, "捷报", fleet + "海盗船「" + s.name() + "」" + loss + "，航道安全回升，黑湾海上承保行跳水、远洋航运普涨",
                16, -0.075, -1, 0.0, true, actor);
        } else if (s.tag.getInt("kind") == 2 || s.tag.getInt("kind") != 3 && totalCargo >= 6) {
            int voyageGood = s.tag.contains("voyageGood") ? s.tag.getInt("voyageGood") : -1;
            int gId = maxGood >= 0 ? maxGood : voyageGood >= 0 && voyageGood < GOODS.length ?
                voyageGood : Math.floorMod(s.id, GOODS.length);
            int lost = Math.max(totalCargo, s.tag.getInt("voyageQty"));
            if (lost <= 0) lost = 28;
            var gt = ex.root.getList("goods", 10).getCompound(gId);
            gt.putDouble("supply", Math.max(120.0, gt.getDouble("supply") - lost * 3.5));
            double lostRevenue = lost * gt.getInt("spot") / 10.0;
            for (var c : ex.listedCorps()) if (c.sector == Sector.SHIPPING && (c.nation == flag || c.id == QF02)) {
                ex.creditMonth(c.id, -lostRevenue * (c.nation == flag ? 0.65 : 0.25), null);
                if (c.id != QF02) ex.shockCorp(c.id, -0.05);
            }
            ex.shockCorp(16, 0.06);
            ex.pushNews(l, "海难", fleet + "商船「" + s.name() + "」" + loss + "，损毁" + lost + "箱"
                + GOODS[gId].name + "等货物，现货供给骤紧、海运股受挫",
                15, -0.06, gId, 0.085, true, actor);
        } else {
            ex.creditMonth(11, 240.0, null);
            ex.pushNews(l, "战损", fleet + "战舰「" + s.name() + "」" + loss + "，列国船厂追加修造与重钢订单",
                11, 0.045, 5, 0.04, false, actor);
        }
    }

    private static String shipPlayerName(ServerLevel l, UUID player, String remembered) {
        if (l.getPlayerByUUID(player) instanceof ServerPlayer p) return p.getScoreboardName();
        if (!remembered.isBlank()) return remembered;
        var cache = l.getServer().getProfileCache();
        return cache == null ? player.toString() :
            cache.get(player).map(com.mojang.authlib.GameProfile::getName).orElse(player.toString());
    }

    static void onNavalVolley(ServerLevel l, int shots, HarborStyle attacker, HarborStyle defender, UUID actor) {
        if (shots <= 0) return;
        var ex = get(l);
        ex.recordWarOrders(attacker, defender, 28.0 * shots, 18.0 * shots);
        int acc = ex.root.getInt("shotsAcc") + shots;
        if (acc >= 28) {
            ex.root.putInt("shotsAcc", 0);
            ex.addOps(1, 2.5);
            ex.addOps(5, 2.5);
            ex.pushNews(l, "军工", "海域炮战白热化，火炮弹药消耗激增，莱茵火炮制造厂与重钢期货走强",
                11, 0.055, 5, 0.045, false, actor);
        } else {
            ex.root.putInt("shotsAcc", acc);
            ex.setDirty();
        }
    }

    static void onShipLaunched(ServerLevel l, ServerPlayer p, Slipway design, Keel ship) {
        var ex = get(l);
        var style = design.plan != null ? design.plan.style() : HarborStyle.WINDMILL;
        int corpId = ex.corpForNation(style, true);
        double contract = design.wood * 2.0 + design.iron * 5.0 + design.cloth * 3.0;
        ex.creditMonth(corpId, contract, "monthShips");
        ex.creditMonth(12, design.cloth * 3.0, "monthShips");
        ex.setDirty();
        if (design.length < 35 && design.plan == null) return;
        ex.shockCorp(12, 0.035);
        String who = p != null ? p.getScoreboardName() : "水师船厂";
        ex.pushNews(l, "下水", who + "建成下水大型舰船「" + ship.name() + "」，船政重工与白翼帆布需求旺盛",
            corpId, 0.05, 6, 0.045, design.plan != null && design.plan.flagship(), p == null ? null : p.getUUID());
    }

    static void onBuildingCompleted(ServerLevel l, Site site, Blueprint.Kind kind, UUID actor) {
        var ex = get(l);
        var owner = Realms.get(l).owner(WorldChart.of(l.getSeed()), site);
        var style = owner != null ? owner.flag() : site.style() == HarborStyle.WILD ? HarborStyle.NEUTRAL : site.style();
        Polity.onBuildingCompleted(l, owner == null ? null : owner.flag(), kind);
        int local = ex.corpForNation(style, kind == Blueprint.Kind.BARRACKS || kind == Blueprint.Kind.SMITH || kind == Blueprint.Kind.TOWER);
        int corpId = kind == Blueprint.Kind.EXCHANGE ? 14 : local;
        int goodId = switch (kind) {
            case FARM -> 7;
            case SMITH -> 5;
            case MARKET, STORE, EXCHANGE -> 2;
            default -> -1;
        };
        double gShock = kind == Blueprint.Kind.FARM ? -0.04 : kind == Blueprint.Kind.BARRACKS ? 0.035 : 0.0;
        double contract = kind.timber * 6.0 + kind.stone * 5.0;
        ex.creditMonth(local, contract, "monthBuilds");
        if (corpId != local) ex.creditMonth(corpId, contract * 0.25, "monthBuilds");
        ex.pushNews(l, "营建", site.name() + "新建落成" + kind.title + "，地方商贸繁荣度与关联商号估值提升",
            corpId, 0.045, goodId, gShock, kind == Blueprint.Kind.EXCHANGE, actor);
    }

    static void onCityConquered(ServerLevel l, Site city, HarborStyle oldStyle, WorldChart.Nation newNation) {
        onCityConquered(l, city, oldStyle, newNation, null);
    }

    static void onCityConquered(ServerLevel l, Site city, HarborStyle oldStyle, WorldChart.Nation newNation, UUID actor) {
        if (oldStyle == newNation.flag()) return;
        var ex = get(l);
        Polity.onCityConquered(l, city, oldStyle, newNation.flag());
        ex.checkNationDelisting(l, oldStyle, actor);
        if (oldStyle != null && oldStyle != HarborStyle.WILD) {
            int loser = ex.corpForNation(oldStyle, false);
            ex.shockCorp(loser, -0.11);
            ex.creditMonth(loser, -550.0, "monthWars");
        }
        int winner = ex.corpForNation(newNation.flag(), true);
        ex.creditMonth(winner, 380.0, "monthWars");
        ex.pushNews(l, "政局", city.name() + "政权更迭归属" + newNation.name() + "，相关城邦股价剧烈重估、军需粮草看涨",
            winner, 0.085, 7, 0.055, true, actor);
    }

    static void onTroopMobilized(ServerLevel l, Site site, int count, UUID actor) {
        if (count <= 0) return;
        var ex = get(l);
        var style = site != null && site.style() != HarborStyle.WILD ? site.style() : HarborStyle.SAKURA;
        for (var c : ex.listedCorps()) if (c.nation == style && c.sector == Sector.DEFENSE) {
            ex.creditMonth(c.id, count * 22.0, null);
        }
        int acc = ex.root.getInt("hireAcc") + count;
        if (acc >= 6) {
            ex.root.putInt("hireAcc", 0);
            ex.pushNews(l, "征兵", (site != null ? site.name() : "列国港口") + "连续扩编兵员，军需粮草与精铁兵甲采购升温",
                ex.corpForNation(style, true), 0.035, 7, 0.045, false, actor);
        } else {
            ex.root.putInt("hireAcc", acc);
            ex.setDirty();
        }
    }

    static void onTreasureClaimed(ServerLevel l, ServerPlayer p, String label, int x, int z, int silver) {
        var ex = get(l);
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(x, z);
        Polity.onTreasure(l, site != null ? site : chart.nearestPort(x, z, 950), Math.max(1, silver / 5));
        String who = p != null ? p.getScoreboardName() : "远洋探险队";
        String where = describeSeaPos(l, x, z);
        ex.creditMonth(14, silver * 0.45, null);
        ex.creditMonth(15, silver * 0.35, null);
        ex.pushNews(l, "财宝", "【财宝】" + who + " 在" + where + "发掘" + label + "，起获 " + silver
            + " 银币与奇珍法宝，远洋打捞与交易所成交活跃！", 15, 0.045, 4, -0.025, true, p == null ? null : p.getUUID());
    }

    void notifyPlayer(ServerLevel l, UUID uid, String text) {
        var p = l.getServer().getPlayerList().getPlayer(uid);
        var account=acct(uid);
        if(!account.contains("personalFeed"))account.put("personalFeed",new ListTag());
        var feed=account.getList("personalFeed",Tag.TAG_COMPOUND);
        var item=new CompoundTag();
        item.putLong("tick",WorldTime.now(l));
        item.putLong("day",tradingDay(l)+1);
        item.putString("cat","report");
        item.putString("tag","账户");
        item.putString("text",text);
        boolean critical=text.contains("强制") || text.contains("逾期");
        item.putBoolean("major",critical);
        feed.add(0,item);
        while(feed.size()>12)feed.remove(feed.size()-1);
        setDirty();
        if(p!=null)alert(p,critical?4:1,"§6[交易所] §f"+text);
    }

    // ---- Client Snapshot Packet Builder & Command Router ----
    void openScreen(ServerPlayer p, boolean refreshOnly) {
        openScreen(p,refreshOnly,"auto","party");
    }

    private void openScreen(ServerPlayer p,boolean refreshOnly,String preferred,String back) {
        var l = p.serverLevel();
        long now = WorldTime.now(l);
        syncSession(l, now);
        var site = WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ());
        var ships = dockedShips(l, p, site);
        var a = acct(p.getUUID());
        int tier = p.isCreative() ? 4 : statusTierFor(l, p.getUUID());
        long today = tradingDay(l);

        var b = new Bulletin("群岛证券与远洋商贸终端", "");
        var t = b.data();
        t.putBoolean("market", true);
        t.putBoolean("refresh", refreshOnly);
        if(!refreshOnly){
            t.putInt("marketTab",switch(preferred){
                case "stocks" -> 0;
                case "futures" -> 1;
                case "spot" -> 2;
                case "news" -> 3;
                default -> site==null?0:2;
            });
            t.putString("backCmd",back);
        }
        t.putBoolean("marketOpen", !isClosed());
        t.putLong("tradingDay", today + 1);
        t.putInt("overnightCount", root.contains("overnightNews", Tag.TAG_LIST)
            ? root.getList("overnightNews", Tag.TAG_COMPOUND).size() : 0);
        t.putLong("cashDeci", cashDeci(l, p.getUUID()));
        t.putBoolean("floor", onExchangeFloor(l, p));
        t.putInt("contractSeq", root.getInt("contractSeq"));
        t.putInt("monthSeq", root.getInt("monthSeq"));
        long reportRemaining = Math.max(0L, root.getLong("reportTick") - WorldTime.now(l));
        t.putInt("remReportSlices", (int) ((reportRemaining + SLICE_TICKS - 1L) / SLICE_TICKS));
        t.putInt("remSlices", (int) Math.max(0L, (root.getLong("expiryTick") - WorldTime.now(l)) / SLICE_TICKS));
        t.putLong("realized", a.getLong("realized"));
        t.putLong("dividends", a.getLong("dividends"));
        t.putBoolean("creative", p.isCreative());

        t.putString("port", site != null ? site.name() : "公海远洋电报（靠港可装卸现货）");
        t.putBoolean("docked", site != null);
        int[] heldCargo = totalPlayerCargo(l, p, ships);
        t.putInt("cargoUsed", sum(heldCargo));
        t.putInt("cargoCap", totalCargoCapacity(ships));
        t.putInt("shipCount", ships.size());

        int[] inv = site != null ? portInventory(site, l) : new int[GOODS.length];
        var port = site != null ? portTerms(site, l, p) : null;
        var goodsOut = new ListTag();
        var futsAcct = a.getCompound("futures");
        var goodsList = root.getList("goods", 10);
        for (int i = 0; i < GOODS.length; i++) {
            var g = GOODS[i];
            var gt = goodsList.getCompound(i);
            var item = new CompoundTag();
            item.putString("code", g.code);
            item.putString("name", g.name);
            item.putInt("spot", gt.getInt("spot"));
            item.putInt("open", gt.getInt("open"));
            item.putInt("spotPrevClose", gt.getInt("spotPrevClose") > 0 ? gt.getInt("spotPrevClose") : gt.getInt("open"));
            item.putInt("fut", gt.getInt("fut"));
            item.putInt("futOpen", gt.getInt("futOpen"));
            item.putInt("futPrevClose", gt.getInt("futPrevClose") > 0 ? gt.getInt("futPrevClose") : gt.getInt("futOpen"));
            item.putInt("fairFut", gt.getInt("fairFut"));
            item.putInt("sup", (int) Math.round(gt.getDouble("supply")));
            item.putInt("dem", (int) Math.round(gt.getDouble("demand")));
            copySliceFlow(gt, item);
            item.putInt("aFlow", (int) Math.round(gt.getDouble("futAgentFlow")));
            item.putIntArray("spotHist", gt.getIntArray("spotHist"));
            item.putIntArray("futHist", gt.getIntArray("futHist"));
            if (port != null) {
                int[] ab = localPrices(port, i, inv[i]);
                item.putInt("ask", ab[0]);
                item.putInt("bid", ab[1]);
                item.putInt("stock", inv[i]);
            }
            item.putInt("held", heldCargo[i]);
            var fp = futsAcct.getCompound(String.valueOf(i));
            item.putInt("lots", fp.getInt("lots"));
            item.putInt("entry", fp.getInt("entry"));
            item.putLong("margin", fp.getLong("margin"));
            goodsOut.add(item);
        }
        t.put("goods", goodsOut);

        var corpsOut = new ListTag();
        var stocksAcct = a.getCompound("stocks");
        var corpsList = root.getList("corps", 10);
        for (var c : listedCorps()) {
            var ct = corpsList.getCompound(c.id);
            var item = new CompoundTag();
            item.putInt("id", c.id);
            item.putBoolean("stWarn", ct.getBoolean("stWarn"));
            item.putString("ticker", c.ticker);
            item.putString("name", c.name);
            item.putString("polity", c.polity);
            item.putString("sector", c.sector.label);
            item.putString("product", c.outGood >= 0 ? GOODS[c.outGood].name : "综合金融/航运");
            item.putInt("price", ct.getInt("price"));
            item.putInt("open", ct.getInt("open"));
            item.putInt("prevClose", ct.getInt("prevClose") > 0 ? ct.getInt("prevClose") : ct.getInt("open"));
            item.putInt("fair", ct.getInt("fair"));
            copySliceFlow(ct, item);
            item.putString("lastReport", visibleReport(ct, "lastReport", tier, now));
            item.putInt("flowC", ct.getInt("flowC"));
            item.putInt("flowF", ct.getInt("flowF"));
            item.putInt("flowR", ct.getInt("flowR"));
            item.putInt("flowP", ct.getInt("flowP"));
            item.putIntArray("hist", ct.getIntArray("hist"));
            String positionKey = String.valueOf(c.id);
            var sp = stocksAcct.getCompound(positionKey);
            int qty = sp.getInt("qty");
            int locked = stocksAcct.contains(positionKey, Tag.TAG_COMPOUND)
                ? Math.min(Math.max(0, qty), boughtToday(sp, today)) : 0;
            item.putInt("boughtToday", locked);
            item.putInt("sellable", Math.max(0, qty - locked));
            item.putInt("qty", qty);
            item.putInt("avg", sp.getInt("avg"));
            item.putLong("margin", sp.getLong("margin"));
            corpsOut.add(item);
        }
        t.put("corps", corpsOut);

        var syndOut = new ListTag();
        var syndList = root.getList("syndicates", 10);
        for (int i = 0; i < SYNDICATES.length; i++) {
            var st = syndList.getCompound(i);
            var item = new CompoundTag();
            item.putString("name", SYNDICATES[i].name);
            int tc = st.getInt("targetCorp");
            int stance = st.getInt("stance");
            boolean active = isListed(tc) && stance != 0;
            String focus = SYNDICATES[i].focusA.label + "/" + SYNDICATES[i].focusB.label;
            String move;
            if (tier < 2) {
                move = "行踪隐秘 · 偏重" + focus + "板块";
            } else if (tier == 2) {
                move = active
                    ? "近期活跃于" + corpMeta(tc).polity + corpMeta(tc).sector.label + "一带，动向未明"
                    : "按兵不动 · 关注" + focus;
            } else if (tier == 3) {
                move = active
                    ? "似有资金流向" + corpMeta(tc).polity + "「" + corpMeta(tc).sector.label + "」席位"
                    : "暂未见明显异动 · 聚焦" + focus;
            } else {
                move = active
                    ? "传闻正围绕" + corpMeta(tc).polity + "「" + corpMeta(tc).name + "」暗中调仓（方向待核）"
                    : "观望套利 · 聚焦" + focus;
            }
            item.putString("move", move);
            syndOut.add(item);
        }
        t.put("syndicates", syndOut);
        t.putInt("statusTier", tier);
        t.putString("statusLabel", statusLabel(tier));
        t.putString("factionStatusLabel", factionStatusLabel(l, p.getUUID()));
        t.putString("intelHint", intelHint(tier));
        t.put("news", visibleNews(p.getUUID(), tier, now));
        b.open(p);
    }

    static int route(ServerPlayer p, String[] a) {
        var ex = get(p.serverLevel());
        String verb = a.length > 1 ? a[1] : "open";
        try {
            switch (verb) {
                case "open" -> {
                    String tab=a.length>2?a[2]:"auto";
                    String back=a.length<4?"party":switch(a[3]){
                        case "town" -> "estate open";
                        case "fleet" -> "nav fleet";
                        case "bank" -> "bank open";
                        case "ship" -> a.length>4?"nav open "+Integer.parseInt(a[4]):"nav fleet";
                        default -> "party";
                    };
                    ex.openScreen(p,false,tab,back);
                }
                case "refresh" -> ex.openScreen(p, true);
                case "stock" -> {
                    if (a.length < 5) return 0;
                    ex.tradeStock(p, Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
                    MainQuest.onTrade(p.serverLevel(), p.getUUID());
                    ex.openScreen(p, true);
                }
                case "sclose" -> {
                    if (a.length < 3) return 0;
                    ex.closeStock(p, Integer.parseInt(a[2]));
                    ex.openScreen(p, true);
                }
                case "fut" -> {
                    if (a.length < 5) return 0;
                    ex.tradeFuture(p, Integer.parseInt(a[2]), Integer.parseInt(a[3]), Integer.parseInt(a[4]));
                    ex.openScreen(p, true);
                }
                case "fclose" -> {
                    if (a.length < 3) return 0;
                    ex.closeFuture(p, Integer.parseInt(a[2]));
                    ex.openScreen(p, true);
                }
                case "spot" -> {
                    if (a.length < 5) return 0;
                    ex.tradeSpot(p, Integer.parseInt(a[2]), Integer.parseInt(a[3]), a[4].equals("1"));
                    MainQuest.onTrade(p.serverLevel(), p.getUUID());
                    ex.openScreen(p, true);
                }
                case "grant" -> {
                    if (p.isCreative()) {
                        ex.addCashDeci(p.serverLevel(), p.getUUID(), 20_000L);
                        Campaign.msg(p, "创造模式：已拨付 2000.0 银币测试资本。");
                        ex.openScreen(p, true);
                    }
                }
                default -> { return 0; }
            }
            return 1;
        } catch (NumberFormatException exn) {
            return 0;
        }
    }
}
