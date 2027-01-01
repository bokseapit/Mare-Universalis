package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import static org.lwjgl.glfw.GLFW.*;

/**
 * Unified Multi-Tab Nautical Logbook & Command Center unifying P (Warband), V (Fleet),
 * J (Real Estate & Colonies), K (Arcana & Attributes), and Prisoners — matching BourseScreen
 * & ChartScreen's deep-sea navy + brass-gold visual art direction with a persistent left captain
 * dossier rail, graphical progress bars, 2-column quick cards, and instant tab switching.
 */
final class LogbookScreen extends Screen {
    static final int SCRIM = 0x6c051018;
    static final int BG = 0xf50d2028;
    static final int PANEL = 0xff132a35;
    static final int CARD = 0xff1a3846;
    static final int CARD_HOVER = 0xff285061;
    static final int BORDER = 0xff3b5f6e;
    static final int BRASS = 0xfff5ca7b;
    static final int GOLD_DARK = 0xffa88240;
    static final int WHITE = 0xffedf5f2;
    static final int IVORY = 0xfff7ecd6;
    static final int MUTED = 0xff92b8bf;
    static final int TEAL = 0xff70e2cc;
    static final int GREEN = 0xff5ce09b;
    static final int RED = 0xffff6f6f;
    static final int VIOLET = 0xffc69cff;
    static final int AMBER = 0xffffbd63;

    private static final String[] TAB_NAMES = {"战团", "舰队", "城镇", "非凡", "任务"};
    private static final String[] TAB_CMDS = {"party", "nav fleet", "estate open", "arcana", "quest open"};

    private static String tabLabel(int i) {
        return switch (i) {
            case 0 -> Controls.keyTag(Controls.PARTY) + " " + TAB_NAMES[0];
            case 1 -> Controls.keyTag(Controls.FLEET) + " " + TAB_NAMES[1];
            case 2 -> Controls.keyTag(Controls.CITY) + " " + TAB_NAMES[2];
            case 3 -> Controls.keyTag(Controls.ARCANA) + " " + TAB_NAMES[3];
            default -> TAB_NAMES[4];
        };
    }
    private static final int HEADER_H = 26;
    private static final int FOOTER_H = 16;
    private static final int PAGE_HEADING_H = 17;

    private record EntryBox(int x, int y, int w, int h, CompoundTag row) {
        boolean hit(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private CompoundTag data;
    private CompoundTag hero;
    private ListTag rows;
    private int activeTab;
    private int scroll;
    private int contentH;
    private final List<EntryBox> visibleEntries = new ArrayList<>();
    private final List<EntryBox> leftButtons = new ArrayList<>();
    private String hoveredTip;

    LogbookScreen(CompoundTag t) {
        super(Component.literal(t.getString("title")));
        update(t);
    }

    void update(CompoundTag t) {
        int prevTab = data == null ? -1 : activeTab;
        String prevTitle = data == null ? "" : data.getString("title");
        data = t;
        hero = t.getCompound("heroBar");
        rows = t.getList("rows", Tag.TAG_COMPOUND);
        activeTab = Math.clamp(t.getInt("hubTab"), 0, TAB_NAMES.length - 1);
        if (prevTab != activeTab || !prevTitle.equals(t.getString("title"))) scroll = 0;
    }

    @Override public boolean isPauseScreen() { return false; }

    private int boxW() { return Math.min(width - 12, 480); }
    private int boxH() { return Math.min(height - 12, 276); }
    private int x0() { return (width - boxW()) / 2; }
    private int y0() { return (height - boxH()) / 2; }
    private int railW(int w) { return w >= 390 ? 132 : 0; }

    private static String compact(int v) {
        return v >= 10000 ? String.format(Locale.ROOT, "%.1f万", v / 10000.0) : Integer.toString(v);
    }

    private int tabBtnW(int w) { return w < 410 ? 44 : 50; }

    private int tabBtnX(int x, int w, int i) {
        return x + 7 + i * (tabBtnW(w) + 3);
    }

    private void drawFrame(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
        g.fill(x, y, x + w, y + h, fill);
        g.fill(x, y, x + w, y + 1, border);
        g.fill(x, y + h - 1, x + w, y + h, border);
        g.fill(x, y, x + 1, y + h, border);
        g.fill(x + w - 1, y, x + w, y + h, border);
    }

    private void drawProgressBar(GuiGraphics g, int x, int y, int w, int h, int pct, int color) {
        int clamped = Math.clamp(pct, 0, 100);
        g.fill(x, y, x + w, y + h, 0xff0b1921);
        int fillW = (int) Math.round(w * clamped / 100.0);
        if (fillW > 0) g.fill(x, y, x + fillW, y + h, color);
        g.fill(x, y, x + w, y + 1, 0x33ffffff);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partial) {
        hoveredTip = null;
        visibleEntries.clear();
        leftButtons.clear();

        int x = x0(), y = y0(), w = boxW(), h = boxH();
        int rW = railW(w);

        // Backdrop scrim + main brass-trimmed shell
        g.fill(0, 0, width, height, SCRIM);
        drawFrame(g, x, y, w, h, BG, BORDER);
        g.fill(x, y, x + w, y + 2, BRASS);
        g.fill(x + 1, y + 2, x + w - 1, y + HEADER_H, 0xff102631);
        g.fill(x + 1, y + HEADER_H, x + w - 1, y + HEADER_H + 1, GOLD_DARK);

        // Top Tab Bar: live key labels [战团] [舰队] [领地] [非凡] [任务]  ...  [交易] [海图] [×]
        int tw = tabBtnW(w);
        for (int i = 0; i < TAB_NAMES.length; i++) {
            int tx = tabBtnX(x, w, i);
            int ty = y + 5;
            boolean active = i == activeTab;
            boolean hov = mx >= tx && mx < tx + tw && my >= ty && my < ty + 18;
            int bg = active ? 0xff244c5c : hov ? CARD_HOVER : PANEL;
            drawFrame(g, tx, ty, tw, 18, bg, active ? BRASS : BORDER);
            if (active) g.fill(tx + 1, ty + 16, tx + tw - 1, ty + 18, BRASS);
            String lbl = tabLabel(i);
            if (i == 4 && hero.getInt("activeQuests") > 0) lbl = "任务" + hero.getInt("activeQuests");
            g.drawCenteredString(font, font.plainSubstrByWidth(lbl, tw - 4), tx + tw / 2, ty + 5,
                active ? BRASS : WHITE);
        }

        // Right quick bridge buttons [交易] [海图] [×]
        int closeX = x + w - 20;
        boolean closeHov = mx >= closeX && mx < closeX + 15 && my >= y + 5 && my < y + 23;
        drawFrame(g, closeX, y + 5, 15, 18, closeHov ? 0xff6b2c2c : PANEL, closeHov ? RED : BORDER);
        g.drawCenteredString(font, "×", closeX + 8, y + 10, WHITE);

        int chartW = 38, mktW = 38;
        int chartX = closeX - chartW - 4;
        int mktX = chartX - mktW - 3;
        if (mktX > tabBtnX(x, w, TAB_NAMES.length - 1) + tw + 6) {
            boolean chHov = mx >= chartX && mx < chartX + chartW && my >= y + 5 && my < y + 23;
            drawFrame(g, chartX, y + 5, chartW, 18, chHov ? CARD_HOVER : PANEL, chHov ? TEAL : BORDER);
            g.drawCenteredString(font, font.plainSubstrByWidth(Controls.keyTag(Controls.CHART) + "海图", chartW - 4), chartX + chartW / 2, y + 10, TEAL);

            boolean mkHov = mx >= mktX && mx < mktX + mktW && my >= y + 5 && my < y + 23;
            drawFrame(g, mktX, y + 5, mktW, 18, mkHov ? CARD_HOVER : PANEL, mkHov ? BRASS : BORDER);
            g.drawCenteredString(font, font.plainSubstrByWidth(Controls.keyTag(Controls.MARKET) + "交易", mktW - 4), mktX + mktW / 2, y + 10, BRASS);
        }

        // Body layout
        int bodyY = y + HEADER_H + 5;
        int bodyH = h - HEADER_H - FOOTER_H - 9;
        if (rW > 0) {
            renderLeftRail(g, x + 6, bodyY, rW, bodyH, mx, my);
        }

        int rightX = x + 6 + (rW > 0 ? rW + 6 : 0);
        int rightW = x + w - 6 - rightX;
        String pageTitle=data.getString("title");
        String titleText=font.plainSubstrByWidth(pageTitle,rightW-10);
        g.drawString(font,titleText,rightX+5,bodyY+4,BRASS,false);
        if(!titleText.equals(pageTitle) && mx>=rightX && mx<rightX+rightW && my>=bodyY && my<bodyY+PAGE_HEADING_H){
            hoveredTip=pageTitle;
        }
        renderRightContent(g, rightX, bodyY+PAGE_HEADING_H, rightW, bodyH-PAGE_HEADING_H, mx, my);

        // Footer bar
        int fy = y + h - FOOTER_H;
        g.fill(x + 1, fy, x + w - 1, y + h - 1, 0xff0f232d);
        g.fill(x + 1, fy, x + w - 1, fy + 1, BORDER);
        String footerLeft = data.getString("summary");
        g.drawString(font, font.plainSubstrByWidth(footerLeft, w - 96), x + 8, fy + 4, MUTED, false);
        if (data.getString("backCmd").isEmpty()) {
            g.drawString(font, "滚轮 · Esc关闭", x + w - 84, fy + 4, 0xff7aa0ab, false);
        } else {
            int bx=x+w-63;
            boolean hover=mx>=bx && mx<x+w-6 && my>=fy+1 && my<fy+15;
            drawFrame(g,bx,fy+1,57,14,hover?CARD_HOVER:CARD,BORDER);
            g.drawCenteredString(font,"‹ 返回",bx+28,fy+4,IVORY);
        }

        if (hoveredTip != null && !hoveredTip.isEmpty()) {
            g.renderTooltip(font, Component.literal(hoveredTip), mx, my);
        }
    }

    private void renderLeftRail(GuiGraphics g, int x, int y, int w, int h, int mx, int my) {
        drawFrame(g, x, y, w, h, PANEL, BORDER);
        int cy = y + 6;
        int pad = 6, innerW = w - pad * 2;

        // Faction / Realm Banner
        String faction = hero.getString("faction");
        if (faction.isEmpty()) faction = "自由中立";
        g.drawString(font, font.plainSubstrByWidth(faction, innerW), x + pad, cy, BRASS, false);
        cy += 11;
        String origin = hero.getString("origin");
        g.drawString(font, font.plainSubstrByWidth(origin.isEmpty() ? "未选出身" : origin, innerW), x + pad, cy, MUTED, false);
        cy += 12;
        g.fill(x + pad, cy, x + w - pad, cy + 1, 0x44f5ca7b);
        cy += 5;

        // Silver / Food / Rep / Honor 2x2 mini-tiles
        int half = (innerW - 3) / 2;
        drawStatPill(g, x + pad, cy, half, "银币", compact(hero.getInt("silver")), BRASS);
        drawStatPill(g, x + pad + half + 3, cy, half, "口粮", Integer.toString(hero.getInt("food")), TEAL);
        cy += 22;
        int honor = hero.getInt("honor");
        int honorCol = honor >= 15 ? GREEN : honor <= -15 ? RED : IVORY;
        drawStatPill(g, x + pad, cy, half, "名望", Integer.toString(hero.getInt("rep")), IVORY);
        drawStatPill(g, x + pad + half + 3, cy, half, "道德", (honor > 0 ? "+" : "") + honor, honorCol);
        cy += 24;

        // Graphical Progress Bars: Morale, Spirit, Fleet, MainQuest
        int morale = hero.getInt("morale");
        int mCol = morale >= 70 ? GREEN : morale >= 35 ? AMBER : RED;
        cy = drawLabeledBar(g, x + pad, cy, innerW, "士气 " + morale + "%", morale, mCol);

        int sp = hero.getInt("spirit"), spMax = Math.max(1, hero.getInt("spiritMax"));
        cy = drawLabeledBar(g, x + pad, cy, innerW, "灵力 " + sp + "/" + spMax, sp * 100 / spMax, VIOLET);

        int ships = hero.getInt("ships"), cap = Math.max(1, hero.getInt("fleetCap"));
        cy = drawLabeledBar(g, x + pad, cy, innerW, "舰队 " + ships + "/" + cap + " 艘", ships * 100 / cap, TEAL);

        int mq = hero.getInt("mqStage");
        cy = drawLabeledBar(g, x + pad, cy, innerW, "主线 " + Math.min(mq, 9) + "/9 章", Math.min(100, mq * 100 / 9), mq >= 6 ? VIOLET : BRASS);

        // Unified 4 Core Attributes compact strip
        cy += 2;
        String statsLine = "统" + hero.getInt("st_lead") + " 航" + hero.getInt("st_sea")
            + " 体" + hero.getInt("st_mar") + " 经" + hero.getInt("st_com");
        drawFrame(g, x + pad, cy, innerW, 15, CARD, BORDER);
        g.drawCenteredString(font, font.plainSubstrByWidth(statsLine, innerW - 4), x + w / 2, cy + 4, IVORY);
        cy += 19;

        // Bottom contextual quick action pills inside left rail
        int bottomLimit = y + h - 5;
        if (hero.getBoolean("jailed") && cy + 20 <= bottomLimit) {
            var r = new CompoundTag();
            boolean allowed = hero.getBoolean("allowBail");
            if (allowed) r.putString("cmd", "estate bail");
            boolean hov = mx >= x + pad && mx < x + w - pad && my >= cy && my < cy + 19;
            drawFrame(g, x + pad, cy, innerW, 19, hov ? 0xff702c2c : 0xff4d1f23, RED);
            g.drawCenteredString(font, allowed ? "⚖ 缴纳保释出狱" : "⚖ 重罪服刑 · 禁保", x + w / 2, cy + 5, 0xffffd2d2);
            if (allowed) leftButtons.add(new EntryBox(x + pad, cy, innerW, 19, r));
            cy += 22;
        } else if (!hero.getBoolean("originChosen") && cy + 20 <= bottomLimit) {
            var r = new CompoundTag();
            r.putString("cmd", "origin open");
            boolean hov = mx >= x + pad && mx < x + w - pad && my >= cy && my < cy + 19;
            drawFrame(g, x + pad, cy, innerW, 19, hov ? 0xff5a4620 : 0xff3b2f16, BRASS);
            g.drawCenteredString(font, "★ 选择开局出身", x + w / 2, cy + 5, BRASS);
            leftButtons.add(new EntryBox(x + pad, cy, innerW, 19, r));
            cy += 22;
        }
    }

    private void drawStatPill(GuiGraphics g, int x, int y, int w, String name, String val, int col) {
        drawFrame(g, x, y, w, 19, CARD, BORDER);
        g.drawString(font, name, x + 4, y + 2, MUTED, false);
        g.drawString(font, font.plainSubstrByWidth(val, w - 8), x + 4, y + 10, col, false);
    }

    private int drawLabeledBar(GuiGraphics g, int x, int y, int w, String label, int pct, int col) {
        g.drawString(font, font.plainSubstrByWidth(label, w), x, y, IVORY, false);
        drawProgressBar(g, x, y + 10, w, 4, pct, col);
        return y + 18;
    }

    private void renderRightContent(GuiGraphics g, int x, int y, int w, int h, int mx, int my) {
        drawFrame(g, x, y, w, h, PANEL, BORDER);

        // Compute virtual layout for all rows: consecutive compactCard rows flow in a 2-column grid!
        int pad = 5;
        int innerW = w - pad * 2 - 6; // leave 6px for scrollbar
        int halfW = (innerW - 4) / 2;

        boolean wrapDetails = data.getBoolean("wrapDetails");
        record LayoutItem(int rx, int ry, int rw, int rh, CompoundTag row,
                          List<net.minecraft.util.FormattedCharSequence> detailLines) {}
        var layout = new ArrayList<LayoutItem>(rows.size());
        int cursorY = 4;
        int i = 0;
        while (i < rows.size()) {
            var row = rows.getCompound(i);
            if (row.getBoolean("card")) {
                int col = 0;
                int rowH = 26;
                while (i < rows.size() && rows.getCompound(i).getBoolean("card")) {
                    var c = rows.getCompound(i);
                    int cx = pad + col * (halfW + 4);
                    layout.add(new LayoutItem(cx, cursorY, halfW, rowH, c, List.of()));
                    col++;
                    if (col == 2) {
                        col = 0;
                        cursorY += rowH + 4;
                    }
                    i++;
                }
                if (col == 1) cursorY += rowH + 4;
            } else {
                String detail = row.getString("detail");
                boolean hasBar = row.contains("bar", Tag.TAG_INT);
                int rh = detail.isEmpty() && !hasBar ? 20 : (hasBar ? 30 : 27);
                var detailLines = wrapDetails && !detail.isEmpty()
                    ? font.split(Component.literal(detail), Math.max(1,innerW-14)) : List.<net.minecraft.util.FormattedCharSequence>of();
                if(detailLines.size()>1)rh+=(detailLines.size()-1)*font.lineHeight;
                layout.add(new LayoutItem(pad, cursorY, innerW, rh, row, detailLines));
                cursorY += rh + 3;
                i++;
            }
        }
        contentH = Math.max(h, cursorY + 4);
        int maxScroll = Math.max(0, contentH - h);
        scroll = Math.clamp(scroll, 0, maxScroll);

        g.enableScissor(x + 1, y + 1, x + w - 1, y + h - 1);
        for (var it : layout) {
            int dy = y + it.ry - scroll;
            if (dy + it.rh < y || dy > y + h) continue;
            int dx = x + it.rx;
            var row = it.row;
            boolean action = !row.getString("cmd").isEmpty();
            boolean hov = mx >= dx && mx < dx + it.rw && my >= dy && my < dy + it.rh && my >= y && my < y + h;
            int accent = row.contains("accent", Tag.TAG_INT) ? row.getInt("accent")
                : (action ? BRASS : 0xff5a7a85);
            int bg = hov && action ? CARD_HOVER : (action ? CARD : 0xff16303c);
            drawFrame(g, dx, dy, it.rw, it.rh, bg, hov && action ? accent : BORDER);
            g.fill(dx + 1, dy + 1, dx + 3, dy + it.rh - 1, accent);

            String label = row.getString("label");
            String detail = row.getString("detail");
            String badge = row.getString("badge");
            int badgeW = badge.isEmpty() ? 0 : font.width(badge) + 8;
            int rightReserve = badgeW + (action ? 11 : 4);
            int textW = Math.max(24, it.rw - 10 - rightReserve);

            int labelY = detail.isEmpty() ? dy + (it.rh - font.lineHeight) / 2 : dy + 4;
            String drawnLabel = font.plainSubstrByWidth(label, textW);
            g.drawString(font, drawnLabel, dx + 7, labelY, action ? IVORY : WHITE, false);

            if (!badge.isEmpty()) {
                int bx = dx + it.rw - badgeW - (action ? 10 : 4);
                int by = dy + 3;
                g.fill(bx, by, bx + badgeW - 2, by + 11, 0x55000000 | (accent & 0x00ffffff));
                g.drawString(font, badge, bx + 3, by + 2, accent, false);
            }
            if (action) {
                g.drawString(font, "›", dx + it.rw - 9, dy + (it.rh - font.lineHeight) / 2, accent, false);
            }
            if (!it.detailLines.isEmpty()) {
                for(int line=0;line<it.detailLines.size();line++){
                    g.drawString(font,it.detailLines.get(line),dx+7,dy+15+line*font.lineHeight,MUTED,false);
                }
                if(hov && !drawnLabel.equals(label))hoveredTip=label;
            } else if (!detail.isEmpty()) {
                String drawnDet = font.plainSubstrByWidth(detail, it.rw - 14);
                g.drawString(font, drawnDet, dx + 7, dy + 15, MUTED, false);
                if (hov && (!drawnDet.equals(detail) || !drawnLabel.equals(label))) {
                    hoveredTip = label + " — " + detail;
                }
            } else if (hov && !drawnLabel.equals(label)) {
                hoveredTip = label;
            }
            if (row.contains("bar", Tag.TAG_INT)) {
                drawProgressBar(g, dx + 7, dy + it.rh - 5, it.rw - 14, 3, row.getInt("bar"), accent);
            }
            if (action) visibleEntries.add(new EntryBox(dx, dy, it.rw, it.rh, row));
        }
        g.disableScissor();

        // Scrollbar track & thumb
        if (maxScroll > 0) {
            int trackX = x + w - 5;
            g.fill(trackX, y + 4, trackX + 3, y + h - 4, 0xff0d1d24);
            int trackH = h - 8;
            int thumbH = Math.max(16, trackH * h / contentH);
            int thumbY = y + 4 + (int) ((long) (trackH - thumbH) * scroll / maxScroll);
            g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, BRASS);
        }
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        int maxScroll = Math.max(0, contentH - (boxH() - HEADER_H - FOOTER_H - PAGE_HEADING_H - 9));
        scroll = Math.clamp(scroll - (int) Math.signum(dy) * 24, 0, maxScroll);
        return true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int btn) {
        if (btn == 1) { onClose(); return true; }
        int x = x0(), y = y0(), w = boxW();
        int footer=y+boxH()-FOOTER_H;
        String back=data.getString("backCmd");
        if(btn==0 && !back.isEmpty() && mx>=x+w-63 && mx<x+w-6 && my>=footer+1 && my<footer+15){
            dispatchCmd(back);
            return true;
        }
        int closeX = x + w - 20;
        if (mx >= closeX && mx < closeX + 15 && my >= y + 5 && my < y + 23) { onClose(); return true; }

        int tw = tabBtnW(w);
        for (int i = 0; i < TAB_NAMES.length; i++) {
            int tx = tabBtnX(x, w, i);
            if (mx >= tx && mx < tx + tw && my >= y + 5 && my < y + 23) {
                if (i != activeTab || i==0 && !back.isEmpty()) Controls.send(TAB_CMDS[i]);
                return true;
            }
        }
        int chartW = 38, mktW = 38;
        int chartX = closeX - chartW - 4;
        int mktX = chartX - mktW - 3;
        if (mktX > tabBtnX(x, w, TAB_NAMES.length - 1) + tw + 6 && my >= y + 5 && my < y + 23) {
            if (mx >= chartX && mx < chartX + chartW) { Controls.send("chart"); return true; }
            if (mx >= mktX && mx < mktX + mktW) {
                Controls.send(activeTab==2?"mkt open auto town":activeTab==1?"mkt open auto fleet":"market");
                return true;
            }
        }

        for (var e : leftButtons) {
            if (e.hit(mx, my)) {
                dispatchCmd(e.row.getString("cmd"));
                return true;
            }
        }
        for (var e : visibleEntries) {
            if (my>=y+HEADER_H+5+PAGE_HEADING_H && my<footer-4 && e.hit(mx, my)) {
                dispatchCmd(e.row.getString("cmd"));
                return true;
            }
        }
        return super.mouseClicked(mx, my, btn);
    }

    private void dispatchCmd(String cmd) {
        if (cmd.isEmpty()) return;
        if (cmd.startsWith("order ") || cmd.startsWith("nav embark ") || cmd.startsWith("nav launch ")
            || cmd.startsWith("nav copy ") || cmd.startsWith("nav encounter ") || cmd.startsWith("nav boardship ")) {
            onClose();
        }
        Controls.send(cmd);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW_KEY_ESCAPE) { onClose(); return true; }
        if (Controls.PARTY.matches(key, scan)) {
            if (activeTab == 0) onClose(); else Controls.send(TAB_CMDS[0]);
            return true;
        }
        if (Controls.FLEET.matches(key, scan)) {
            if (activeTab == 1) onClose(); else Controls.send(TAB_CMDS[1]);
            return true;
        }
        if (Controls.CITY.matches(key, scan)) {
            if (activeTab == 2) onClose(); else Controls.send(TAB_CMDS[2]);
            return true;
        }
        if (Controls.ARCANA.matches(key, scan)) {
            if (activeTab == 3) onClose(); else Controls.send(TAB_CMDS[3]);
            return true;
        }
        if (Controls.MARKET.matches(key, scan)) { Controls.send("market"); return true; }
        if (Controls.CHART.matches(key, scan)) { Controls.send("chart"); return true; }
        return super.keyPressed(key, scan, mods);
    }
}
