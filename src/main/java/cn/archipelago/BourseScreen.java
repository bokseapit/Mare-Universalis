package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import static org.lwjgl.glfw.GLFW.*;
import static cn.archipelago.MarketMath.fmt;
import static cn.archipelago.MarketMath.pct;

final class BourseScreen extends Screen {
    static final int BG=LogbookScreen.BG, PANEL=LogbookScreen.PANEL, CARD=LogbookScreen.CARD, HOVER=LogbookScreen.CARD_HOVER;
    static final int BRASS=LogbookScreen.BRASS, WHITE=LogbookScreen.WHITE, MUTED=LogbookScreen.MUTED, TEAL=LogbookScreen.TEAL;
    static final int UP=LogbookScreen.GREEN, DOWN=LogbookScreen.RED;
    private static final int LIST_W = 152, ACTION_H = 17, ACTION_BOTTOM = 20;
    private static final int FILTER_OFFSET = 59, FILTER_W = 34, FILTER_STEP = 38, FILTER_H = 18;
    private static final int NEWS_OFFSET = FILTER_OFFSET + 20, NEWS_LINE_H = 11, NEWS_GAP = 5;
    private static final String[] TABS = {"股票市场", "商品期货", "港口现货", "电报账本"};
    private static final String[] NEWS_LABELS = {"全部", "战报", "月报", "商讯"};
    private static final String[] NEWS_CATEGORIES = {"", "war", "report", "trade"};

    CompoundTag data;
    ListTag corps, goods, news, synds;
    private final List<CompoundTag> filteredNews = new ArrayList<>();
    private record NewsArticle(List<FormattedCharSequence> lines, int color, int offset) {}

    private final List<NewsArticle> newsLayout = new ArrayList<>();
    private int newsLayoutWidth = -1, newsContentHeight;
    private int newsFilter = 0;
    private String hoveredTooltip;
    private final String backCommand;
    int tab = 0;        // 0=Stocks, 1=Futures, 2=Spot Cargo, 3=News & Ledger
    int selCorp = 0, selGood = 2, scroll = 0, newsScroll = 0, tick = 0;

    BourseScreen(CompoundTag t) {
        super(Component.literal("群岛交易所"));
        backCommand=t.getString("backCmd");
        tab=Math.clamp(t.getInt("marketTab"),0,TABS.length-1);
        update(t);
    }

    void update(CompoundTag t) {
        int selectedId = corps != null && selCorp < corps.size() ? corps.getCompound(selCorp).getInt("id") : -1;
        data = t;
        corps = t.getList("corps", 10);
        selCorp = 0;
        for (int i = 0; i < corps.size(); i++) {
            if (corps.getCompound(i).getInt("id") == selectedId) {
                selCorp = i;
                break;
            }
        }
        goods = t.getList("goods", 10);
        news = t.getList("news", 10);
        synds = t.getList("syndicates", 10);
        refreshNewsFilter();
    }

    private void refreshNewsFilter() {
        newsLayoutWidth = -1;
        filteredNews.clear();
        for (int i = 0; i < news.size(); i++) {
            var item = news.getCompound(i);
            if (newsFilter == 0 || NEWS_CATEGORIES[newsFilter].equals(item.getString("cat"))) filteredNews.add(item);
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void tick() {
        if (++tick % 40 == 0) Controls.send("mkt refresh");
    }

    int boxW() { return Math.min(width - 10, 456); }
    int boxH() { return Math.min(height - 10, 266); }
    int x0() { return (width - boxW()) / 2; }
    int y0() { return (height - boxH()) / 2; }
    int listRows() { return Math.max(4, (boxH() - 56) / 18); }
    private int tabWidth(int w) { return w < 430 ? 48 : 55; }
    private int tabX(int x, int w, int i) { return x + 6 + i * (tabWidth(w) + (w < 430 ? 2 : 3)); }
    private int filterX(int x, int i) { return x + 10 + i * FILTER_STEP; }

    private static String compactSilver(long v) {
        if (v >= 100_000_000L) return String.format(Locale.ROOT, "%.2f亿", v / 100_000_000.0);
        if (v >= 10_000L) return String.format(Locale.ROOT, "%.1f万", v / 10_000.0);
        return Long.toString(v);
    }

    private static String compactSilver(int v) {
        return compactSilver((long) v);
    }

    private static String orderFlow(CompoundTag item, String label, String tier) {
        return label + " 进" + compactSilver(item.getInt(tier + "In")) + "/出" + compactSilver(item.getInt(tier + "Out"));
    }

    private static String companyName(CompoundTag company) {
        return (company.getBoolean("stWarn") ? "§e*ST §r" : "") + company.getString("name");
    }

    private static long netFlow(CompoundTag item) {
        return (long) item.getInt("bigIn") + item.getInt("midIn") + item.getInt("smallIn")
            - item.getInt("bigOut") - item.getInt("midOut") - item.getInt("smallOut");
    }

    private static String netFlowLabel(long net) {
        long abs = Math.abs(net);
        return "净流 " + (net >= 0 ? "+" : "-") + compactSilver(abs) + "银";
    }

    private void drawLine(GuiGraphics g, String text, int x, int y, int w, int color) {
        g.drawString(font, font.plainSubstrByWidth(text, Math.max(0, w)), x, y, color, false);
    }

    private void drawPair(GuiGraphics g, String left, String right, int x, int y, int w, int gap, int leftColor, int rightColor) {
        String fittedRight = font.plainSubstrByWidth(right, Math.max(0, w));
        int rightWidth = font.width(fittedRight);
        drawLine(g, left, x, y, w - gap - rightWidth, leftColor);
        g.drawString(font, fittedRight, x + w - rightWidth, y, rightColor, false);
    }

    private void drawTooltipLine(GuiGraphics g, String text, int x, int y, int w, int color, int mx, int my, int hitHeight) {
        String fitted = font.plainSubstrByWidth(text, w);
        g.drawString(font, fitted, x, y, color, false);
        if (!fitted.equals(text) && mx >= x && mx < x + w && my >= y && my < y + hitHeight) hoveredTooltip = text;
    }

    long computeNetWorthDeci() {
        long total = data.getLong("cashDeci");
        for (int i = 0; i < corps.size(); i++) {
            var c = corps.getCompound(i);
            int q = c.getInt("qty"), p = c.getInt("price");
            if (q > 0) total += (long) q * p;
            else if (q < 0) total += Math.max(0L, c.getLong("margin") + (long) (c.getInt("avg") - p) * (-q));
        }
        for (int i = 0; i < goods.size(); i++) {
            var g = goods.getCompound(i);
            int lots = g.getInt("lots");
            if (lots != 0) {
                total += Math.max(0L, g.getLong("margin") + (long) (g.getInt("fut") - g.getInt("entry")) * MarketMath.LOT_SIZE * lots);
            }
            total += (long) g.getInt("held") * g.getInt("spot");
        }
        return total;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        hoveredTooltip = null;
        g.fill(0,0,width,height,LogbookScreen.SCRIM);
        int x = x0(), y = y0(), w = boxW(), h = boxH();
        g.fill(x, y, x + w, y + h, BG);
        g.renderOutline(x,y,w,h,LogbookScreen.BORDER);
        g.fill(x, y, x + w, y + 22, PANEL);
        g.fill(x, y, x + w, y + 2, BRASS);

        // Top Tabs
        int tw = tabWidth(w);
        for (int i = 0; i < TABS.length; i++) {
            int tx = tabX(x, w, i);
            boolean on = tab == i, hov = mx >= tx && mx < tx + tw && my >= y + 3 && my < y + 20;
            g.fill(tx, y + 3, tx + tw, y + 20, on ? BRASS : hov ? HOVER : CARD);
            g.drawCenteredString(font, font.plainSubstrByWidth(TABS[i], tw - 4), tx + tw / 2, y + 7, on ? 0xff102229 : WHITE);
        }

        String cashStr = "现金 " + fmt((int) Math.min(Integer.MAX_VALUE, data.getLong("cashDeci"))) + " 银";
        int rightX = x + w - 22;
        if (data.getBoolean("creative")) {
            int gx = rightX - 46;
            boolean gh = mx >= gx && mx < gx + 42 && my >= y + 3 && my < y + 20;
            g.fill(gx, y + 4, gx + 42, y + 19, gh ? HOVER : 0xff264a3e);
            g.drawCenteredString(font, font.plainSubstrByWidth("+2000银", 38), gx + 21, y + 7, UP);
            rightX = gx - 4;
        }
        int cashLeft = tabX(x, w, TABS.length - 1) + tw + 4;
        cashStr = font.plainSubstrByWidth(cashStr, Math.max(0, rightX - 4 - cashLeft));
        g.drawString(font, cashStr, rightX - font.width(cashStr) - 4, y + 7, BRASS, false);
        g.drawString(font, "×", x + w - 14, y + 7, WHITE, false);

        if (tab == 0) renderStocks(g, mx, my, x, y + 25, w, h - 44);
        else if (tab == 1) renderFutures(g, mx, my, x, y + 25, w, h - 44);
        else if (tab == 2) renderSpot(g, mx, my, x, y + 25, w, h - 44);
        else renderNewsLedger(g, mx, my, x, y + 25, w, h - 44);

        // Bottom News Ticker & Fee Bar
        int by = y + h - 18;
        g.fill(x + 1, by, x + w - 1, y + h - 1, PANEL);
        boolean marketOpen = !data.contains("marketOpen") || data.getBoolean("marketOpen");
        int overnight = data.getInt("overnightCount");
        String feeTag = marketOpen
            ? "交易中 · 佣金1%(最低2银) · T+1"
            : "夜间休市(06:00开盘)" + (overnight > 0 ? " · 积压" + overnight + "电报" : "");
        var first = news.getCompound(0);
        String latest = news.isEmpty() ? "暂无电报" : (first.getBoolean("early") ? "§d[内幕] §r" : "")
            + "[" + first.getString("tag") + "] " + first.getString("text");
        int buttonX=x+w-63;
        drawPair(g,latest,feeTag,x+8,by+5,w-(backCommand.isEmpty()?16:76),6,BRASS,marketOpen?TEAL:DOWN);
        if(!backCommand.isEmpty()){
            boolean over=mx>=buttonX && mx<x+w-6 && my>=by+2 && my<by+16;
            g.fill(buttonX,by+2,x+w-6,by+16,over?HOVER:CARD);
            g.renderOutline(buttonX,by+2,57,14,LogbookScreen.BORDER);
            g.drawCenteredString(font,"‹ 返回",buttonX+28,by+5,WHITE);
        }
        if (hoveredTooltip != null) {
            g.renderTooltip(font, font.split(Component.literal(hoveredTooltip), Math.min(260, width - 20)), mx, my);
        }
    }

    private static int prevClose(CompoundTag tag, String prevKey, String fallbackKey) {
        int prev = tag.getInt(prevKey);
        return prev > 0 ? prev : tag.getInt(fallbackKey);
    }

    private void renderStocks(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        boolean marketOpen = !data.contains("marketOpen") || data.getBoolean("marketOpen");
        int lw = LIST_W, rows = listRows();
        scroll = Math.clamp(scroll, 0, Math.max(0, corps.size() - rows));
        g.fill(x + 6, y, x + lw, y + h, PANEL);
        for (int i = 0; i < rows && i + scroll < corps.size(); i++) {
            int idx = i + scroll, ry = y + 3 + i * 18;
            var c = corps.getCompound(idx);
            boolean sel = idx == selCorp, hov = mx >= x + 8 && mx < x + lw - 2 && my >= ry && my < ry + 17;
            g.fill(x + 8, ry, x + lw - 2, ry + 17, sel ? 0xff315e70 : hov ? HOVER : CARD);
            int price = c.getInt("price"), ref = prevClose(c, "prevClose", "open"), qty = c.getInt("qty");
            int col = price > ref ? UP : price < ref ? DOWN : WHITE;
            String badge = qty > 0 ? "§a多 " : qty < 0 ? "§c空 " : "";
            String pStr = fmt(price);
            drawPair(g, badge + companyName(c), pStr, x + 11, ry + 4, lw - 17, 3, WHITE, col);
        }

        int rx = x + lw + 6, rw = w - lw - 12;
        if (selCorp < 0 || selCorp >= corps.size()) return;
        var c = corps.getCompound(selCorp);
        int price = c.getInt("price"), open = c.getInt("open"), ref = prevClose(c, "prevClose", "open"), fair = c.getInt("fair");
        int col = price > ref ? UP : price < ref ? DOWN : WHITE;

        g.fill(rx, y, rx + rw, y + h, PANEL);
        String quote = "现价 " + fmt(price) + " (" + pct(price, ref) + ")";
        drawPair(g, c.getString("ticker") + " · " + companyName(c), quote, rx + 8, y + 5, rw - 16, 4, BRASS, col);
        String meta = c.getString("polity") + " · 昨收 " + fmt(ref) + " · 今开 " + fmt(open)
            + " · 估值 " + fmt(fair) + " · 成交 " + compactSilver(c.getInt("turnover")) + "银";
        drawTooltipLine(g, meta, rx + 8, y + 16, rw - 16, MUTED, mx, my, 11);

        // 32-point stock chart + intrinsic value line
        int cy = y + 28, ch = Math.max(26, h - 115);
        drawChart(g, rx + 8, cy, rw - 16, ch, c.getIntArray("hist"), null, fair, col);

        int fy = cy + ch + 4;
        drawLine(g, orderFlow(c, "大单", "big") + "  " + orderFlow(c, "中单", "mid"), rx + 8, fy, rw - 16, TEAL);
        long net = netFlow(c);
        drawLine(g, orderFlow(c, "小单", "small") + "  ·  " + netFlowLabel(net),
            rx + 8, fy + 11, rw - 16, net >= 0 ? UP : DOWN);
        drawTooltipLine(g, c.getString("lastReport"), rx + 8, fy + 22, rw - 16, BRASS, mx, my, 11);

        int qty = c.getInt("qty"), avg = c.getInt("avg");
        long margin = c.getLong("margin");
        String posText;
        int posCol = MUTED;
        if (qty > 0) {
            int pnl = (price - avg) * qty;
            posText = "多 " + qty + "股 · 均价 " + fmt(avg) + " · 浮盈 " + (pnl >= 0 ? "+" : "") + fmt(pnl);
            posCol = pnl >= 0 ? UP : DOWN;
        } else if (qty < 0) {
            int pnl = (avg - price) * (-qty);
            posText = "融券空 " + (-qty) + "股 · 均价 " + fmt(avg) + " · 保证金 " + fmt((int) margin) + " · 浮盈 " + (pnl >= 0 ? "+" : "") + fmt(pnl);
            posCol = pnl >= 0 ? UP : DOWN;
        } else {
            posText = "空仓 · 买入100%现款 · 融券50%保证金 · 6日一分红";
        }
        drawTooltipLine(g, posText, rx + 8, fy + 33, rw - 16, posCol, mx, my, 11);
        if (qty > 0) {
            int locked = c.getInt("boughtToday");
            String available = "可卖 " + c.getInt("sellable") + "股" + (locked > 0 ? " · T+1锁 " + locked + "股" : "");
            if (!marketOpen) available += " · 休市中";
            drawTooltipLine(g, available, rx + 8, fy + 44, rw - 16, marketOpen ? WHITE : DOWN, mx, my, 11);
        } else if (!marketOpen) {
            drawTooltipLine(g, "夜间休市（06:00–17:30 开市）· 明日开盘集合竞价更新", rx + 8, fy + 44, rw - 16, DOWN, mx, my, 11);
        }

        String[] btns = {"买 5股", "买 10股", qty > 0 ? "卖 5股" : "空 5股",
            qty > 0 ? "卖 10股" : "空 10股", qty > 0 ? "平可卖股" : "全部平仓"};
        drawActionRow(g, mx, my, rx + 8, y + h - ACTION_BOTTOM, rw - 16, btns, marketOpen);
    }

    private void renderFutures(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        boolean marketOpen = !data.contains("marketOpen") || data.getBoolean("marketOpen");
        int lw = LIST_W;
        g.fill(x + 6, y, x + lw, y + h, PANEL);
        for (int i = 0; i < goods.size(); i++) {
            int ry = y + 4 + i * 22;
            if (ry + 20 > y + h) break;
            var gd = goods.getCompound(i);
            boolean sel = i == selGood, hov = mx >= x + 8 && mx < x + lw - 2 && my >= ry && my < ry + 20;
            g.fill(x + 8, ry, x + lw - 2, ry + 20, sel ? 0xff315e70 : hov ? HOVER : CARD);
            int fut = gd.getInt("fut"), ref = prevClose(gd, "futPrevClose", "futOpen"), lots = gd.getInt("lots");
            int col = fut > ref ? UP : fut < ref ? DOWN : WHITE;
            String badge = lots > 0 ? "§a多" + lots + " " : lots < 0 ? "§c空" + (-lots) + " " : "";
            String fStr = fmt(fut);
            drawPair(g, badge + gd.getString("name"), fStr, x + 11, ry + 6, lw - 17, 3, WHITE, col);
        }

        int rx = x + lw + 6, rw = w - lw - 12;
        var gd = goods.getCompound(selGood);
        int fut = gd.getInt("fut"), spot = gd.getInt("spot"), ref = prevClose(gd, "futPrevClose", "futOpen");
        int col = fut > ref ? UP : fut < ref ? DOWN : WHITE;

        g.fill(rx, y, rx + rw, y + h, PANEL);
        String quote = "期价 " + fmt(fut) + " (" + pct(fut, ref) + ")";
        drawPair(g, gd.getString("name") + " · 第" + data.getInt("contractSeq") + "期主力", quote,
            rx + 8, y + 5, rw - 16, 4, BRASS, col);

        int basis = fut - spot;
        String meta = "昨收 " + fmt(ref) + " · 现货 " + fmt(spot) + " · 基差 " + (basis >= 0 ? "+" : "") + fmt(basis)
            + " · 交割余 " + data.getInt("remSlices") + "期 · 成交 " + compactSilver(gd.getInt("turnover")) + "银";
        drawTooltipLine(g, meta, rx + 8, y + 16, rw - 16, MUTED, mx, my, 11);

        int cy = y + 28, ch = Math.max(44, h - 104);
        drawChart(g, rx + 8, cy, rw - 16, ch, gd.getIntArray("futHist"), gd.getIntArray("spotHist"), gd.getInt("fairFut"), BRASS);

        int fy = cy + ch + 4;
        drawLine(g, orderFlow(gd, "大单", "big") + "  " + orderFlow(gd, "中单", "mid"), rx + 8, fy, rw - 16, TEAL);
        long net = netFlow(gd);
        drawLine(g, orderFlow(gd, "小单", "small") + "  ·  " + netFlowLabel(net),
            rx + 8, fy + 11, rw - 16, net >= 0 ? UP : DOWN);
        drawTooltipLine(g, marketOpen ? "黄期货/青现货 · 1手=10箱 · 3倍杠杆 · 强平14%" : "夜间休市（06:00–17:30 开市）· 明日开盘集合竞价更新",
            rx + 8, fy + 22, rw - 16, marketOpen ? MUTED : DOWN, mx, my, 11);

        int lots = gd.getInt("lots"), entry = gd.getInt("entry");
        long margin = gd.getLong("margin");
        String posText;
        int posCol = MUTED;
        if (lots != 0) {
            int pnl = (fut - entry) * MarketMath.LOT_SIZE * lots;
            long equity = margin + pnl;
            long notional = (long) fut * MarketMath.LOT_SIZE * Math.abs(lots);
            int ratio = notional > 0 ? (int) (equity * 100L / notional) : 0;
            posText = (lots > 0 ? "多单 " + lots : "空单 " + (-lots)) + " 手 @ " + fmt(entry)
                + " · 权益 " + fmt((int) equity) + " · 维持率" + ratio + "% · 浮盈 " + (pnl >= 0 ? "+" : "") + fmt(pnl);
            posCol = pnl >= 0 ? UP : DOWN;
        } else {
            posText = "空仓 · 到期现金交割（全球现货指数）";
        }
        drawTooltipLine(g, posText, rx + 8, fy + 33, rw - 16, posCol, mx, my, 11);

        String[] btns = {"开多 1手", "开多 5手", "开空 1手", "开空 5手", "平仓"};
        drawActionRow(g, mx, my, rx + 8, y + h - ACTION_BOTTOM, rw - 16, btns, marketOpen);
    }

    private void renderSpot(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        int lw = LIST_W;
        boolean docked = data.getBoolean("docked");
        g.fill(x + 6, y, x + lw, y + h, PANEL);
        for (int i = 0; i < goods.size(); i++) {
            int ry = y + 4 + i * 22;
            if (ry + 20 > y + h) break;
            var gd = goods.getCompound(i);
            boolean sel = i == selGood, hov = mx >= x + 8 && mx < x + lw - 2 && my >= ry && my < ry + 20;
            g.fill(x + 8, ry, x + lw - 2, ry + 20, sel ? 0xff315e70 : hov ? HOVER : CARD);
            int held = gd.getInt("held");
            String pStr = docked ? fmt(gd.getInt("ask")) : fmt(gd.getInt("spot"));
            drawPair(g, gd.getString("name") + (held > 0 ? " ×" + held : ""), pStr,
                x + 11, ry + 6, lw - 17, 3, WHITE, docked ? BRASS : MUTED);
        }

        int rx = x + lw + 6, rw = w - lw - 12;
        var gd = goods.getCompound(selGood);
        g.fill(rx, y, rx + rw, y + h, PANEL);
        String capStr = "货舱 " + data.getInt("cargoUsed") + "/" + data.getInt("cargoCap") + " (" + data.getInt("shipCount") + "船)";
        drawPair(g, "泊位 " + data.getString("port"), capStr, rx + 8, y + 5, rw - 16, 4, BRASS, TEAL);

        int spot = gd.getInt("spot");
        if (docked) {
            int ask = gd.getInt("ask"), bid = gd.getInt("bid"), stock = gd.getInt("stock");
            int diffPct = (int) Math.round((ask - spot) * 100.0 / Math.max(1, spot));
            String tag = diffPct <= -10 ? "低价 " + diffPct + "%" : diffPct >= 10 ? "紧缺 +" + diffPct + "%" : "平价";
            drawPair(g, "买" + fmt(ask) + " / 卖" + fmt(bid) + " · 港存" + stock + "箱", tag,
                rx + 8, y + 16, rw - 16, 8, WHITE, diffPct <= -10 ? UP : diffPct >= 10 ? BRASS : MUTED);
        } else {
            drawLine(g, gd.getString("name") + " · 全球现货 " + fmt(spot) + " · 靠港装卸", rx + 8, y + 16, rw - 16, MUTED);
        }

        int cy = y + 33, ch = Math.max(54, h - 110);
        drawChart(g, rx + 8, cy, rw - 16, ch, gd.getIntArray("spotHist"), null, spot, TEAL);

        int fy = cy + ch + 6;
        drawTooltipLine(g, "已装 " + gd.getInt("held") + "箱 · 关税入公库 · 售粮补粮仓",
            rx + 8, fy, rw - 16, MUTED, mx, my, 11);

        String[] btns = {"买 1箱", "买 10箱", "买满舱", "卖 1箱", "卖 10箱", "全卖出"};
        drawActionRow(g, mx, my, rx + 8, y + h - ACTION_BOTTOM, rw - 16, btns);
    }

    private void renderNewsLedger(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        g.fill(x + 6, y, x + w - 6, y + 55, PANEL);
        int mapW = font.width("势力地图") + 12;
        int mapX = x + w - 10 - mapW;
        boolean mapHover = mx >= mapX && mx < mapX + mapW && my >= y + 3 && my < y + 17;
        g.fill(mapX, y + 3, mapX + mapW, y + 17, mapHover ? HOVER : CARD);
        g.drawCenteredString(font, "势力地图", mapX + mapW / 2, y + 6, BRASS);
        long nw = computeNetWorthDeci();
        long real = data.getLong("realized"), div = data.getLong("dividends");
        drawTooltipLine(g, "总净值 " + fmt((int) Math.min(Integer.MAX_VALUE, nw)) + "银 · 现金 " + fmt((int) data.getLong("cashDeci"))
            + " · 现货 " + data.getInt("cargoUsed") + "箱", x + 12, y + 6, Math.max(0, mapX - x - 18), BRASS, mx, my, 11);
        drawTooltipLine(g, "证券/期货已实现 " + (real >= 0 ? "+" : "") + fmt((int) real)
            + "银 · 累计净股息 " + (div >= 0 ? "+" : "") + fmt((int) div) + "银",
            x + 12, y + 19, w - 24, real >= 0 ? UP : DOWN, mx, my, 11);

        String fStatus = data.getString("factionStatusLabel");
        String intel = "情报 " + data.getInt("statusTier") + "级 · " + data.getString("statusLabel")
            + (fStatus.isEmpty() ? "" : "（" + fStatus + "）")
            + " · " + data.getString("intelHint");
        drawTooltipLine(g, intel, x + 12, y + 32, w - 24, TEAL, mx, my, 11);

        var moves = new java.util.StringJoiner(" · ", "财团动向 ", "");
        for (int i = 0; i < Math.min(3, synds.size()); i++) {
            var syndicate = synds.getCompound(i);
            moves.add(syndicate.getString("name") + " " + syndicate.getString("move"));
        }
        drawTooltipLine(g, moves.toString(), x + 12, y + 44, w - 24, MUTED, mx, my, 11);

        int ny = y + FILTER_OFFSET;
        g.fill(x + 6, ny, x + w - 6, ny + FILTER_H, PANEL);
        for (int i = 0; i < NEWS_LABELS.length; i++) {
            int bx = filterX(x, i);
            boolean on = i == newsFilter;
            boolean hov = mx >= bx && mx < bx + FILTER_W && my >= ny && my < ny + FILTER_H;
            g.fill(bx, ny + 1, bx + FILTER_W, ny + FILTER_H - 1, on ? BRASS : hov ? HOVER : CARD);
            g.drawCenteredString(font, font.plainSubstrByWidth(NEWS_LABELS[i], FILTER_W - 4),
                bx + FILTER_W / 2, ny + 5, on ? 0xff102229 : WHITE);
        }
        int reportRight = x + w - 12;
        int reportSpace = reportRight - (filterX(x, NEWS_LABELS.length - 1) + FILTER_W + 6);
        String countdown = font.plainSubstrByWidth("距月报 " + data.getInt("remReportSlices") + "期", Math.max(0, reportSpace));
        g.drawString(font, countdown, reportRight - font.width(countdown), ny + 5, TEAL, false);

        int listY = y + NEWS_OFFSET;
        int listX = x + 6, listW = w - 12, listBottom = y + h;
        if (listBottom <= listY || listW <= 14) return;
        g.fill(listX, listY, listX + listW, listBottom, PANEL);
        layoutNews(listW);
        newsScroll = Math.clamp(newsScroll, 0, Math.max(0, newsContentHeight - (listBottom - listY)));
        g.enableScissor(listX, listY, listX + listW, listBottom);
        for (var article : newsLayout) {
            int rowY = listY + article.offset() - newsScroll;
            int rowBottom = rowY + article.lines().size() * NEWS_LINE_H;
            if (rowBottom <= listY) continue;
            if (rowY >= listBottom) break;
            g.fill(listX + 3, rowY, listX + 5, rowBottom, article.color());
            for (var line : article.lines()) {
                g.drawString(font, line, listX + 8, rowY, WHITE, false);
                rowY += NEWS_LINE_H;
            }
        }
        g.disableScissor();
    }

    private void layoutNews(int listW) {
        if (newsLayoutWidth == listW) return;
        newsLayoutWidth = listW;
        newsLayout.clear();
        newsContentHeight = 4;
        for (var item : filteredNews) {
            String prefix = item.getBoolean("early") ? "§d[内幕] §r" : "";
            String line = prefix + "第" + item.getLong("day") + "日 [" + item.getString("tag") + "] " + item.getString("text");
            var lines = font.split(Component.literal(line), Math.max(1, listW - 14));
            int bias = item.getInt("bias");
            int color = bias > 0 ? UP : bias < 0 ? DOWN : MUTED;
            newsLayout.add(new NewsArticle(lines, color, newsContentHeight));
            newsContentHeight += lines.size() * NEWS_LINE_H + NEWS_GAP;
        }
    }

    private void drawChart(GuiGraphics g, int x, int y, int w, int h, int[] primary, int[] secondary, int refLine, int color) {
        g.fill(x, y, x + w, y + h, 0xff0b1b22);
        g.renderOutline(x, y, w, h, 0xff244552);
        if (primary == null || primary.length < 2) return;
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (int v : primary) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (secondary != null) for (int v : secondary) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (refLine > 0) { lo = Math.min(lo, refLine); hi = Math.max(hi, refLine); }
        int pad = Math.max(4, (hi - lo) / 8);
        lo = Math.max(1, lo - pad);
        hi = Math.max(lo + 4, hi + pad);

        // Dotted reference/intrinsic value line
        if (refLine >= lo && refLine <= hi) {
            int ry = y + h - 4 - (refLine - lo) * (h - 8) / (hi - lo);
            for (int px = x + 4; px < x + w - 4; px += 5) g.fill(px, ry, px + 3, ry + 1, 0x88f5ca7b);
        }
        if (secondary != null && secondary.length >= 2) plotSeries(g, x + 4, y + 4, w - 8, h - 8, secondary, lo, hi, TEAL);
        plotSeries(g, x + 4, y + 4, w - 8, h - 8, primary, lo, hi, color);

        drawLine(g, fmt(hi), x + 4, y + 3, w - 8, MUTED);
        drawLine(g, fmt(lo), x + 4, y + h - 11, w - 8, MUTED);
    }

    // Merge consecutive opaque 2x2 samples on the same row or column.
    static void drawSegment(GuiGraphics g,int x1,int y1,int x2,int y2,int steps,int col){
        int ax=x1,ay=y1,bx=x1,by=y1;
        boolean horizontal=Math.abs(x2-x1)>=Math.abs(y2-y1);
        for(int i=1;i<=steps;i++){
            int x=x1+(x2-x1)*i/steps,y=y1+(y2-y1)*i/steps;
            if((col>>>24)!=255 || (horizontal?y!=by:x!=bx)){
                g.fill(Math.min(ax,bx),Math.min(ay,by),Math.max(ax,bx)+2,Math.max(ay,by)+2,col);
                ax=x;ay=y;
            }
            bx=x;by=y;
        }
        g.fill(Math.min(ax,bx),Math.min(ay,by),Math.max(ax,bx)+2,Math.max(ay,by)+2,col);
    }

    private void plotSeries(GuiGraphics g, int x, int y, int w, int h, int[] pts, int lo, int hi, int col) {
        int n = pts.length;
        for (int i = 0; i < n - 1; i++) {
            int x1 = x + i * w / (n - 1), x2 = x + (i + 1) * w / (n - 1);
            int y1 = y + h - (pts[i] - lo) * h / (hi - lo);
            int y2 = y + h - (pts[i + 1] - lo) * h / (hi - lo);
            int steps = Math.max(1, Math.max(Math.abs(x2 - x1), Math.abs(y2 - y1)));
            drawSegment(g,x1,y1,x2,y2,steps,col);
        }
    }

    private void drawActionRow(GuiGraphics g, int mx, int my, int x, int y, int w, String[] labels) {
        drawActionRow(g, mx, my, x, y, w, labels, true);
    }

    private void drawActionRow(GuiGraphics g, int mx, int my, int x, int y, int w, String[] labels, boolean enabled) {
        int n = labels.length, gap = 4, bw = (w - gap * (n - 1)) / n;
        for (int i = 0; i < n; i++) {
            int bx = x + i * (bw + gap);
            boolean hov = mx >= bx && mx < bx + bw && my >= y && my < y + ACTION_H;
            int bg = !enabled ? (hov ? 0xff22323a : 0xff18262d)
                : hov ? HOVER : (labels[i].contains("多") || labels[i].startsWith("买")) ? 0xff1e473d
                : (labels[i].contains("空") || labels[i].startsWith("卖")) ? 0xff4b262c : CARD;
            g.fill(bx, y, bx + bw, y + ACTION_H, bg);
            g.renderOutline(bx, y, bw, ACTION_H, enabled ? 0xff365f6d : 0xff2a3d45);
            g.drawCenteredString(font, font.plainSubstrByWidth(labels[i], Math.max(8, bw - 4)),
                bx + bw / 2, y + 4, enabled ? WHITE : MUTED);
        }
    }

    private int clickedAction(double mx, double my, int x, int y, int w, int n) {
        if (my < y || my >= y + ACTION_H) return -1;
        int gap = 4, bw = (w - gap * (n - 1)) / n;
        for (int i = 0; i < n; i++) {
            int bx = x + i * (bw + gap);
            if (mx >= bx && mx < bx + bw) return i;
        }
        return -1;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 1) { onClose(); return true; }
        int x = x0(), y = y0(), w = boxW(), h = boxH();
        if(!backCommand.isEmpty() && mx>=x+w-63 && mx<x+w-6 && my>=y+h-16 && my<y+h-2){
            Controls.send(backCommand);
            return true;
        }
        if (mx >= x + w - 18 && mx <= x + w && my >= y && my < y + 22) { onClose(); return true; }
        if (data.getBoolean("creative")) {
            int gx = x + w - 22 - 46;
            if (mx >= gx && mx < gx + 42 && my >= y + 3 && my < y + 20) {
                Controls.send("mkt grant");
                return true;
            }
        }
        for (int i = 0; i < TABS.length; i++) {
            int tx = tabX(x, w, i);
            if (mx >= tx && mx < tx + tabWidth(w) && my >= y + 3 && my < y + 20) { tab = i; return true; }
        }

        int cy = y + 25, ch = h - 44, lw = LIST_W, rx = x + lw + 6, rw = w - lw - 12;
        if (tab == 0) {
            if (mx >= x + 8 && mx < x + lw - 2 && my >= cy + 3 && my < cy + ch) {
                int idx = scroll + (int) ((my - cy - 3) / 18);
                if (idx >= 0 && idx < corps.size()) selCorp = idx;
                return true;
            }
            int act = clickedAction(mx, my, rx + 8, cy + ch - ACTION_BOTTOM, rw - 16, 5);
            if (act >= 0) {
                if (selCorp >= corps.size()) return true;
                int corpId = corps.getCompound(selCorp).getInt("id");
                String cmd = switch (act) {
                    case 0 -> "mkt stock " + corpId + " 5 1";
                    case 1 -> "mkt stock " + corpId + " 10 1";
                    case 2 -> "mkt stock " + corpId + " 5 -1";
                    case 3 -> "mkt stock " + corpId + " 10 -1";
                    default -> "mkt sclose " + corpId;
                };
                Controls.send(cmd);
                return true;
            }
        } else if (tab == 1 || tab == 2) {
            if (mx >= x + 8 && mx < x + lw - 2 && my >= cy + 4 && my < cy + ch) {
                int idx = (int) ((my - cy - 4) / 22);
                if (idx >= 0 && idx < goods.size()) selGood = idx;
                return true;
            }
            if (tab == 1) {
                int act = clickedAction(mx, my, rx + 8, cy + ch - ACTION_BOTTOM, rw - 16, 5);
                if (act >= 0) {
                    String cmd = switch (act) {
                        case 0 -> "mkt fut " + selGood + " 1 1";
                        case 1 -> "mkt fut " + selGood + " 5 1";
                        case 2 -> "mkt fut " + selGood + " 1 -1";
                        case 3 -> "mkt fut " + selGood + " 5 -1";
                        default -> "mkt fclose " + selGood;
                    };
                    Controls.send(cmd);
                    return true;
                }
            } else {
                int act = clickedAction(mx, my, rx + 8, cy + ch - ACTION_BOTTOM, rw - 16, 6);
                if (act >= 0) {
                    String cmd = switch (act) {
                        case 0 -> "mkt spot " + selGood + " 1 1";
                        case 1 -> "mkt spot " + selGood + " 10 1";
                        case 2 -> "mkt spot " + selGood + " 320 1";
                        case 3 -> "mkt spot " + selGood + " 1 0";
                        case 4 -> "mkt spot " + selGood + " 10 0";
                        default -> "mkt spot " + selGood + " 999 0";
                    };
                    Controls.send(cmd);
                    return true;
                }
            }
        } else if (button == 0 && my >= cy + 3 && my < cy + 17
            && mx >= x + w - 22 - font.width("势力地图") && mx < x + w - 10) {
            Controls.send("chart");
            return true;
        } else if (button == 0 && my >= cy + FILTER_OFFSET && my < cy + FILTER_OFFSET + FILTER_H) {
            for (int i = 0; i < NEWS_LABELS.length; i++) {
                int bx = filterX(x, i);
                if (mx >= bx && mx < bx + FILTER_W) {
                    newsFilter = i;
                    newsScroll = 0;
                    refreshNewsFilter();
                    return true;
                }
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        int step = -(int) Math.signum(dy);
        if (tab == 0) scroll = Math.clamp(scroll + step * 2, 0, Math.max(0, corps.size() - listRows()));
        else if (tab == 3) {
            layoutNews(boxW() - 12);
            int viewHeight = Math.max(0, boxH() - 44 - NEWS_OFFSET);
            newsScroll = Math.clamp(newsScroll + step * NEWS_LINE_H, 0, Math.max(0, newsContentHeight - viewHeight));
        }
        else selGood = Math.floorMod(selGood + step, goods.size());
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW_KEY_TAB) { tab = (tab + 1) % 4; return true; }
        if (key >= GLFW_KEY_1 && key <= GLFW_KEY_4) { tab = key - GLFW_KEY_1; return true; }
        if (Controls.MARKET.matches(key, scan)) { onClose(); return true; }
        return super.keyPressed(key, scan, modifiers);
    }
}
