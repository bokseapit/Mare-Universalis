package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import cn.archipelago.IslandLayout.HarborStyle;

final class TreeScreen extends Screen {
    private static final String[] NATIONS = {"莱万特", "诺斯", "自由港", "大宁", "萨法尔", "南洋", "黑湾", "莱茵", "天驱", "泽兰"};
    private static final String[] BRANCHES = {"盾卫", "突击", "远射/火枪"};
    private static final int[] BRANCH_COLORS = {0xff90b4d4, 0xfff28a62, 0xff67d6bb};
    private static final int PANEL = 0xff102632, CARD = 0xff1b3644, HOVER = 0xff294755;
    private static final int TEXT = 0xfff2f1e9, MUTED = 0xffacd0d7, GOLD = 0xffffd479, GREEN = 0xff9cf890;
    private static final int EDGE = 0xff527688, CARD_H = 40, TAB_H = 19;
    private static final List<Node> NODES = nodes();

    private record Node(int tier, int line) {}

    private record Box(int x, int y, int w, int h) {
        int right() { return x + w; }
        int bottom() { return y + h; }
        int midY() { return y + h / 2; }
        boolean contains(double mx, double my) {
            return mx >= x && mx < right() && my >= y && my < bottom();
        }
    }

    private record Layout(Box panel, int footer, int graphTop, int graphBottom, int gap, int cardWidth) {
        Box tab(int nation) {
            int span = panel.w - 71;
            int left = panel.x + 6 + nation * span / NATIONS.length;
            int right = panel.x + 6 + (nation + 1) * span / NATIONS.length;
            return new Box(left, panel.y + 5, right - left - 2, TAB_H);
        }
        Box back() { return new Box(panel.right() - 63, panel.y + 5, 35, TAB_H); }
        Box close() { return new Box(panel.right() - 25, panel.y + 5, 19, TAB_H); }
        Box card(Node node) {
            int row = node.tier <= 2 ? 1 : node.line;
            int center = graphTop + (graphBottom - graphTop) * (2 * row + 1) / 6;
            int left = panel.x + (panel.w - 6 * cardWidth - 5 * gap) / 2;
            return new Box(left + (node.tier - 1) * (cardWidth + gap), center - CARD_H / 2, cardWidth, CARD_H);
        }
    }

    private CompoundTag data;
    private int nation;
    private Node selected;
    private boolean pending;

    TreeScreen(CompoundTag data) {
        super(Component.literal("兵种晋升树"));
        update(data);
    }

    void update(CompoundTag next) {
        if (data == null || data.getLong("unitId") != next.getLong("unitId")) {
            nation = Math.clamp(next.getInt("nation"), 0, NATIONS.length - 1);
            selected = null;
        }
        data = next;
        pending = false;
    }

    @Override public boolean isPauseScreen() { return false; }

    private static List<Node> nodes() {
        var nodes = new ArrayList<Node>();
        nodes.add(new Node(1, -1));
        nodes.add(new Node(2, -1));
        for (int line = 0; line < BRANCHES.length; line++) {
            for (int tier = 3; tier <= 6; tier++) nodes.add(new Node(tier, line));
        }
        return List.copyOf(nodes);
    }

    private Layout layout() {
        int w = Math.min(width - 16, 920);
        int h = Math.min(height - 16, 430);
        var panel = new Box((width - w) / 2, (height - h) / 2, w, h);
        int footer = panel.bottom() - 31;
        int gap = Math.clamp(w / 32, 10, 26);
        return new Layout(panel, footer, panel.y + 34, footer - 2, gap, (w - 16 - 5 * gap) / 6);
    }

    private Node current() {
        if (data.getLong("unitId") <= 0 || nation != data.getInt("nation")) return null;
        int tier = data.getInt("unitTier");
        return new Node(tier, tier <= 2 ? -1 : data.getInt("unitLine"));
    }

    private boolean nextRank(Node node, Node current) {
        return current != null && node.tier == current.tier + 1
            && (current.tier <= 2 || node.line == current.line);
    }

    private boolean canPromote(Node current) {
        return current != null && current.tier < 6 && data.getInt("unitHp") > 0
            && data.getInt("unitXp") >= Troops.need(current.tier)
            && (data.getBoolean("creative") || data.getInt("silver") >= Troops.promotionCost(current.tier));
    }

    private Node hovered(Layout layout, double mx, double my) {
        for (Node node : NODES) if (layout.card(node).contains(mx, my)) return node;
        return null;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        Layout layout = layout();
        Box panel = layout.panel;
        Node current = current();
        Node hover = hovered(layout, mx, my);
        Node focus = hover != null ? hover : selected != null ? selected : current != null ? current : NODES.getFirst();
        boolean ready = !pending && canPromote(current);
        g.fill(0, 0, width, height, 0xaa050d13);
        fill(g, panel, PANEL);
        g.renderOutline(panel.x, panel.y, panel.w, panel.h, EDGE);
        for (int i = 0; i < NATIONS.length; i++) {
            Box tab = layout.tab(i);
            int color = ChartScreen.color(i);
            button(g, tab, NATIONS[i], mx, my, nation == i);
            g.fill(tab.x, tab.bottom() - 2, tab.right(), tab.bottom(), color);
        }
        button(g, layout.back(), "返回", mx, my, false);
        button(g, layout.close(), "×", mx, my, false);

        drawLinks(g, layout, focus);
        for (int line = 0; line < BRANCHES.length; line++) {
            Box start = layout.card(new Node(3, line));
            label(g, BRANCHES[line], start.x, start.y - 11, start.w, BRANCH_COLORS[line]);
        }
        HarborStyle style = HarborStyle.values()[nation];
        for (Node node : NODES) {
            drawCard(g, layout.card(node), style, node, node.equals(hover), node.equals(current), ready && nextRank(node, current));
        }
        drawFooter(g, layout, style, focus, current, ready);
    }

    private void drawLinks(GuiGraphics g, Layout layout, Node focus) {
        Box first = layout.card(NODES.get(0));
        Box second = layout.card(NODES.get(1));
        int fork = second.right() + layout.gap / 2;
        int middle = second.midY();
        int top = layout.card(new Node(3, 0)).midY();
        int bottom = layout.card(new Node(3, 2)).midY();
        arrow(g, first.right(), second.x, middle, focus.tier >= 2 ? GOLD : EDGE);
        horizontal(g, second.right(), fork, middle, EDGE);
        vertical(g, fork, top, bottom, EDGE);
        for (int line = 0; line < BRANCHES.length; line++) {
            Box start = layout.card(new Node(3, line));
            arrow(g, fork, start.x, start.midY(), focus.line == line ? GOLD : EDGE);
            for (int tier = 4; tier <= 6; tier++) {
                Box target = layout.card(new Node(tier, line));
                Box source = layout.card(new Node(tier - 1, line));
                arrow(g, source.right(), target.x, target.midY(),
                    focus.line == line && focus.tier >= tier ? GOLD : EDGE);
            }
        }
        if (focus.tier >= 3) {
            horizontal(g, second.right(), fork, middle, GOLD);
            vertical(g, fork, middle, layout.card(focus).midY(), GOLD);
        }
    }

    private static void horizontal(GuiGraphics g, int from, int to, int y, int color) {
        g.fill(from, y - 1, to, y + 1, color);
    }

    private static void vertical(GuiGraphics g, int x, int from, int to, int color) {
        if (from != to) g.fill(x, Math.min(from, to) - 1, x + 2, Math.max(from, to) + 1, color);
    }

    private static void arrow(GuiGraphics g, int from, int to, int y, int color) {
        horizontal(g, from, to, y, color);
        g.fill(to - 4, y - 3, to - 3, y + 3, color);
        g.fill(to - 3, y - 2, to - 2, y + 2, color);
    }

    private void drawCard(GuiGraphics g, Box box, HarborStyle style, Node node, boolean hover, boolean current, boolean ready) {
        int accent = node.line < 0 ? ChartScreen.color(nation) : BRANCH_COLORS[node.line];
        fill(g, box, hover ? HOVER : ready ? 0xff214536 : CARD);
        g.renderOutline(box.x, box.y, box.w, box.h, current ? GOLD : ready ? GREEN : EDGE);
        int x = box.x + 5, y = box.y + 4;
        g.fill(x, y, x + 20, y + 12, accent);
        label(g, "T" + node.tier, x + 3, y + 2, 16, 0xff0f2028);
        String kit = switch (node.line) {
            case 0 -> "盾";
            case 2 -> {
                int chance = Folk.firearmChance(style);
                yield chance == 100 ? "铳" : chance == 0 ? "弓" : "铳/弓";
            }
            default -> "刃";
        };
        int kitWidth = Math.min(box.w - 30, font.width(kit));
        label(g, kit, box.right() - 4 - kitWidth, y + 2, kitWidth, ready ? GREEN : accent);
        String title = Troops.title(style, node.tier, node.line);
        String first = font.plainSubstrByWidth(title, box.w - 10);
        boolean wraps = first.length() < title.length();
        label(g, first, x, box.y + (wraps ? 18 : 24), box.w - 10, TEXT);
        if (wraps) label(g, title.substring(first.length()), x, box.y + 28, box.w - 10, TEXT);
    }

    private void drawFooter(GuiGraphics g, Layout layout, HarborStyle style, Node focus, Node current, boolean ready) {
        Box panel = layout.panel;
        int tier = focus.tier;
        int x = panel.x + 8, w = panel.w - 16;
        g.fill(panel.x + 1, layout.footer, panel.right() - 1, panel.bottom() - 1, 0xff0d1e29);
        String stats = "T" + tier + " " + Troops.title(style, tier, focus.line)
            + " · 招募" + Troops.recruitCost(style, tier) + "银 · 日薪" + Troops.wage(tier) + "银"
            + (tier < 6 ? " · 升阶" + Troops.need(tier) + "经验/" + Troops.promotionCost(tier) + "银" : " · 满阶")
            + " · 装备" + Troops.rank(tier) + "阶"
            + (focus.line == 2 ? " · 火枪率" + Folk.firearmChance(style) + "%" : "");
        long unitId = data.getLong("unitId");
        label(g, stats, x, layout.footer + (unitId > 0 ? 5 : 11), w, TEXT);
        if (unitId > 0) {
            String status;
            if (pending) status = "晋升中";
            else if (current == null) status = "所属：" + NATIONS[data.getInt("nation")];
            else if (current.tier == 6) status = "满阶";
            else if (data.getInt("unitHp") <= 0) status = "养伤";
            else if (data.getInt("unitXp") < Troops.need(current.tier)) status = "经验不足";
            else if (ready) status = "点绿框晋升";
            else status = "银币不足";
            String unit = data.getString("unitName") + " · T" + data.getInt("unitTier")
                + " · 经验" + data.getInt("unitXp") + " · " + data.getInt("silver") + "银"
                + " · 生命" + data.getInt("unitHp") + "% · " + status;
            label(g, unit, x, layout.footer + 17, w, ready ? GREEN : MUTED);
        }
    }

    private void button(GuiGraphics g, Box box, String text, int mx, int my, boolean active) {
        fill(g, box, active || box.contains(mx, my) ? HOVER : CARD);
        if (active) g.renderOutline(box.x, box.y, box.w, box.h, MUTED);
        String fitted = font.plainSubstrByWidth(text, box.w - 4);
        label(g, fitted, box.x + (box.w - font.width(fitted)) / 2, box.y + 4, box.w, TEXT);
    }

    private void label(GuiGraphics g, String text, int x, int y, int width, int color) {
        g.drawString(font, font.plainSubstrByWidth(text, width), x, y, color, false);
    }

    private static void fill(GuiGraphics g, Box box, int color) {
        g.fill(box.x, box.y, box.right(), box.bottom(), color);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0) return super.mouseClicked(mx, my, button);
        Layout layout = layout();
        if (layout.close().contains(mx, my)) {
            onClose();
            return true;
        }
        if (layout.back().contains(mx, my)) {
            long unitId = data.getLong("unitId");
            Controls.send(unitId > 0 ? "unit " + unitId : "party");
            return true;
        }
        for (int i = 0; i < NATIONS.length; i++) {
            if (layout.tab(i).contains(mx, my)) {
                nation = i;
                selected = null;
                return true;
            }
        }
        Node node = hovered(layout, mx, my);
        if (node == null) return super.mouseClicked(mx, my, button);
        selected = node;
        Node current = current();
        if (!pending && nextRank(node, current) && canPromote(current)) {
            pending = true;
            Controls.send("promote " + data.getLong("unitId") + " " + Math.max(0, node.line) + " tree");
        }
        return true;
    }
}
