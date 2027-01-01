package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import static org.lwjgl.glfw.GLFW.*;

final class ChartScreen extends Screen {
    private static final int MARGIN = 8, GAP = 3, BUTTON_H = 16;
    private static final int SEA = 0xff0b202d, PANEL = 0xff102632, CARD = 0xff172f3b;
    private static final int GOLD = 0xffedc579, TEXT = 0xffe9ede3, MUTED = 0xffa6c7ce;
    private static final int UP = 0xff8fda9d, DOWN = 0xffffa193, UNOWNED = 0xffbbc7c6;
    private static final String[] LEGEND = {"主城", "属港", "资源岛", "舰队", "我方", "无人岛"};
    private static final int QUICK_H = 36, OVERVIEW_H = 133, FLEET_H = 58, OFFICER_H = 38, CORP_H = 47, NEWS_H = 16;
    private static final long PAN_IDLE_NS = 120_000_000L;
    private static final int[] NATION_COL = {
        0xffd94b3b, 0xff5a9bd4, 0xff9bd688, 0xffe06050, 0xffe2a83e,
        0xff46b872, 0xff9687ad, 0xffd47936, 0xffb276eb, 0xff5ec0c8
    };

    private enum Layer {
        TERRITORIES("势力域"), FLEETS("舰队"), LINKS("外交线"), HAZARDS("暗礁/宝"),
        ISLANDS("资源岛"), SIDEBAR("势力栏"), MARKET("交易所");
        final String label;
        Layer(String label) { this.label = label; }
    }

    private enum Page {
        FLEETS("舰队"), OFFICERS("内阁"), ECONOMY("政经");
        final String label;
        Page(String label) { this.label = label; }
    }

    private record Box(int x, int y, int w, int h) {
        int right() { return x + w; }
        int bottom() { return y + h; }
        boolean contains(double px, double py) { return px >= x && px < right() && py >= y && py < bottom(); }
    }

    private record Layout(Box map, Box sidebar, Box body, Box footer, int buttonY, int buttonX, boolean compactSidebar) {}
    private record Hit(int owner, CompoundTag fleet, String status, String detail) {}
    private record Claim(int x, int z, int owner, double inverseReachSquared) {}
    private record AtlasSample(double x, double z, double scale, int spanX, int spanZ,
                               int width, int height, boolean territories, int selection) {}

    private final CompoundTag data;
    private final ListTag ports, ships, links, hazards, strategicFleets, polities, news;
    private final boolean hasSeed;
    private final long worldSeed;
    private final List<Claim> claims;
    private double camX, camZ, scale = 0.085;
    private double pressX, pressY, lastMx, lastMy;
    private long lastPanTime;
    private boolean mapPressed, dragging;
    private boolean showTerritories = true, showFleets = true, showLinks = true, showHazards = true, showIslands = true;
    private boolean fleetDestActive;
    private int fleetDestX, fleetDestZ;
    private Boolean sidebarPreference;
    private int selectedNation, sidebarScroll;
    private Page page = Page.FLEETS;
    private String tooltip;
    private DynamicTexture atlasTexture;
    private ResourceLocation atlasTextureId;
    private AtlasSample drawnAtlas, requestedAtlas;
    private CompletableFuture<int[]> atlasPixels;

    ChartScreen(CompoundTag data) {
        super(Component.literal("势力战略地图与实时海图 · " + Controls.keyTag(Controls.CHART)));
        this.data = data;
        ports = data.getList("ports", Tag.TAG_COMPOUND);
        ships = data.getList("ships", Tag.TAG_COMPOUND);
        links = data.getList("links", Tag.TAG_COMPOUND);
        hazards = data.getList("hazards", Tag.TAG_COMPOUND);
        strategicFleets = data.getList("strategicFleets", Tag.TAG_COMPOUND);
        polities = data.getList("polities", Tag.TAG_COMPOUND);
        news = data.getList("news", Tag.TAG_COMPOUND);
        hasSeed = data.contains("worldSeed");
        worldSeed = data.getLong("worldSeed");
        claims = readClaims();
        selectedNation = data.getInt("defaultNation");
        fleetDestActive = data.getBoolean("fleetDestActive");
        fleetDestX = data.getInt("fleetDestX");
        fleetDestZ = data.getInt("fleetDestZ");
        centerPlayer();
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void removed() {
        if (atlasPixels != null) atlasPixels.cancel(false);
        atlasPixels = null;
        if (atlasTextureId != null) minecraft.getTextureManager().release(atlasTextureId);
        atlasTextureId = null;
        atlasTexture = null;
        drawnAtlas = null;
    }

    private List<Claim> readClaims() {
        var result = new ArrayList<Claim>();
        for (int i = 0; i < ports.size(); i++) {
            var port = ports.getCompound(i);
            int owner = port.getInt("owner");
            if (owner < 0 || port.getBoolean("res")) continue;
            int reach = 285;
            if (port.getBoolean("cap")) {
                var founder = nation(port.contains("founder") ? port.getInt("founder") : owner);
                reach = founder == null ? 900 : founder.getBoolean("free") ? 336 : Math.max(336, founder.getInt("reach"));
            }
            result.add(new Claim(port.getInt("x"), port.getInt("z"), owner, 1.0 / (reach * (double) reach)));
        }
        return List.copyOf(result);
    }

    private boolean sidebarVisible() {
        return !polities.isEmpty() && (sidebarPreference == null ? width >= 380 : sidebarPreference);
    }

    private int buttonWidth(Layer layer) {
        int count = Layer.values().length;
        int available = (width - 2 * MARGIN - (count - 1) * GAP) / count;
        return Math.min(font.width(layer.label) + 6, available);
    }

    private Layout layout() {
        int controls = -GAP;
        for (var layer : Layer.values()) controls += buttonWidth(layer) + GAP;
        int buttonsX = width - MARGIN - controls;
        int buttonY = buttonsX - MARGIN < 150 ? 27 : 7;
        int top = buttonY + BUTTON_H + 5;
        int bottom = Math.max(top + 1, height - 30);
        int sideWidth = Math.min(182, Math.max(144, width / 3));
        Box side = sidebarVisible() ? new Box(width - MARGIN - sideWidth, top, sideWidth, bottom - top) : null;
        int mapRight = side == null ? width - MARGIN : side.x - 5;
        Box map = new Box(MARGIN, top, Math.max(1, mapRight - MARGIN), bottom - top);
        boolean compact = side != null && side.h < 190;
        int bodyTop = top + QUICK_H + 6 + (compact ? BUTTON_H + GAP : 0);
        Box body = side == null ? null : new Box(side.x + 5, bodyTop, side.w - 13, Math.max(0, bottom - 5 - bodyTop));
        return new Layout(map, side, body, new Box(MARGIN, bottom + 4, width - 2 * MARGIN, 22), buttonY, buttonsX, compact);
    }

    private int toSx(Box map, double x) { return (int) Math.round(map.x + map.w / 2.0 + (x - camX) * scale); }
    private int toSy(Box map, double z) { return (int) Math.round(map.y + map.h / 2.0 + (z - camZ) * scale); }
    private double toWx(Box map, double x) { return camX + (x - map.x - map.w / 2.0) / scale; }
    private double toWz(Box map, double y) { return camZ + (y - map.y - map.h / 2.0) / scale; }

    private void centerPlayer() { center(data.getDouble("px"), data.getDouble("pz")); }

    private void center(double x, double z) {
        camX = x;
        camZ = z;
    }

    static int color(int owner) { return owner >= 0 && owner < NATION_COL.length ? NATION_COL[owner] : UNOWNED; }
    private static int alpha(int color, int opacity) { return (color & 0xffffff) | (opacity << 24); }

    @Override
    public void render(GuiGraphics g, int mx, int my, float dt) {
        var layout = layout();
        tooltip = null;
        g.fill(0, 0, width, height, 0xd9030c12);
        renderHeader(g, layout, mx, my);
        Hit hit = mapHit(layout.map, mx, my);
        renderMap(g, layout.map, hit);
        if (layout.sidebar != null) renderSidebar(g, layout, mx, my);
        var footer = layout.footer;
        fill(g, footer, PANEL);
        String status = hit == null
            ? ("左键拖拽/选国 · 右键设定全舰队点到点航线" + (fleetDestActive ? " · C取消航线" : "") + " · 滚轮缩放 · R回中 · " + Controls.keyTag(Controls.CHART) + "/Esc关")
            : hit.status;
        if (hit == null && layout.map.contains(mx, my)) {
            status = Math.round(toWx(layout.map, mx)) + " / " + Math.round(toWz(layout.map, my)) + " · " + status;
        }
        if (hit != null && hit.fleet != null) {
            lineText(g, status, footer.x + 5, footer.y + 2, footer.w - 10, GOLD);
            lineText(g, fleetStats(hit.fleet), footer.x + 5, footer.y + 12, footer.w - 10, MUTED);
        } else {
            lineText(g, status, footer.x + 5, footer.y + 7, footer.w - 10, MUTED);
        }
        if (hit != null && !dragging) tooltip = hit.detail;
        if (tooltip != null && !tooltip.isEmpty()) {
            g.renderTooltip(font, font.split(Component.literal(tooltip), Math.min(230, width - 20)), mx, my);
        }
    }

    private void renderHeader(GuiGraphics g, Layout layout, int mx, int my) {
        fill(g, new Box(MARGIN, 4, width - 2 * MARGIN, layout.map.y - 8), PANEL);
        int limit = layout.buttonY == 7 ? layout.buttonX - 5 : width - MARGIN - 5;
        int left = MARGIN + 5;
        String heading = "势力战略地图";
        lineText(g, heading, left, 11, limit - left, GOLD);
        int summaryX = left + font.width(heading) + 9;
        lineText(g, "风向 " + data.getString("wind") + " · 阵营 " + data.getString("faction"),
            summaryX, 11, limit - summaryX, MUTED);
        int x = layout.buttonX;
        for (var layer : Layer.values()) {
            int w = buttonWidth(layer);
            boolean active = switch (layer) {
                case TERRITORIES -> showTerritories;
                case FLEETS -> showFleets;
                case LINKS -> showLinks;
                case HAZARDS -> showHazards;
                case ISLANDS -> showIslands;
                case SIDEBAR -> sidebarVisible();
                case MARKET -> false;
            };
            button(g, new Box(x, layout.buttonY, w, BUTTON_H), layer.label, active, mx, my);
            x += w + GAP;
        }
    }

    @SuppressWarnings("deprecation")
    private void renderMap(GuiGraphics g, Box map, Hit hit) {
        fill(g, map, SEA);
        g.enableScissor(map.x, map.y, map.right(), map.bottom());
        renderAtlas(g, map);
        g.drawManaged(() -> renderMapMarks(g, map, hit));
        g.disableScissor();
        ChartArt.frame(g, map.x, map.y, map.w, map.h);
    }

    private void renderMapMarks(GuiGraphics g, Box map, Hit hit) {
        renderGrid(g, map);
        if (showLinks) renderLinks(g, map);
        if (showFleets) renderRoutes(g, map, hit == null ? null : hit.fleet);
        if (showHazards) {
            for (int i = 0; i < hazards.size(); i++) {
                var h = hazards.getCompound(i);
                int x = toSx(map, h.getInt("x")), y = toSy(map, h.getInt("z"));
                if (!map.contains(x, y)) continue;
                int k = h.getInt("kind");
                if (k == 3) {
                    ChartArt.diamond(g, x, y, 6.5, 0xff280c1c);
                    ChartArt.diamond(g, x, y, 4.5, 0xffff4268);
                    ChartArt.diamond(g, x, y, 2.2, 0xff42f8e0);
                    lineText(g, "★深渊潮主", x + 7, y - 4, map.right() - x - 10, 0xffff7a92);
                } else if (k == 2) {
                    ChartArt.diamond(g, x, y, 4.5, 0xff220d2e);
                    ChartArt.diamond(g, x, y, 2.8, 0xffd05cff);
                } else if (k == 4) {
                    ChartArt.diamond(g, x, y, 3.2, 0xff4ad9a4);
                } else if (k == Reefs.KIND_OCEAN_TRIAL) {
                    ChartArt.diamond(g, x, y, 5.2, 0xff0d2f3c);
                    ChartArt.diamond(g, x, y, 3.6, 0xff44e5ff);
                    ChartArt.diamond(g, x, y, 1.8, 0xffffdc72);
                } else if (k == Reefs.KIND_FRONTIER_TRIAL) {
                    ChartArt.diamond(g, x, y, 5.2, 0xff162e22);
                    ChartArt.diamond(g, x, y, 3.6, 0xff62f2a0);
                    ChartArt.diamond(g, x, y, 1.8, 0xffffdc72);
                } else {
                    g.fill(x - 2, y - 2, x + 3, y + 3, k == 0 ? 0xff59bacb : 0xfff6d36a);
                }
            }
        }
        for (int i = 0; i < ports.size(); i++) drawPort(g, map, ports.getCompound(i));
        if (showFleets) {
            for (int i = 0; i < strategicFleets.size(); i++) {
                var f = strategicFleets.getCompound(i);
                drawFleet(g, map, f, hit != null && hit.fleet == f);
            }
        }
        for (int i = 0; i < ships.size(); i++) {
            var ship = ships.getCompound(i);
            int x = toSx(map, ship.getDouble("x")), y = toSy(map, ship.getDouble("z"));
            if (fleetDestActive) {
                int dx = toSx(map, fleetDestX), dy = toSy(map, fleetDestZ);
                dashedRoute(g, map, x, y, dx, dy, 0xff5ef2c8, 170, 1.2);
            }
            if (!map.contains(x, y)) continue;
            ChartArt.diamond(g, x, y, 4, 0xff193431);
            ChartArt.diamond(g, x, y, 2.5, 0xff63d9b6);
            lineText(g, ship.getString("name"), x + 5, y - 4, map.right() - x - 8, 0xffa1f9e7);
        }
        if (fleetDestActive) {
            double fromX = data.contains("fleetLeadX") ? data.getDouble("fleetLeadX") : data.getDouble("px");
            double fromZ = data.contains("fleetLeadZ") ? data.getDouble("fleetLeadZ") : data.getDouble("pz");
            int fx = toSx(map, fromX), fy = toSy(map, fromZ);
            int dx = toSx(map, fleetDestX), dy = toSy(map, fleetDestZ);
            dashedRoute(g, map, fx, fy, dx, dy, GOLD, 245, 2.1);
            if (map.contains(dx, dy)) {
                double yaw = Math.atan2((double) dx - fx, (double) fy - dy);
                ChartArt.diamond(g, dx, dy, 6.2, 0xff2b1e0a);
                ChartArt.diamond(g, dx, dy, 4.4, GOLD);
                ChartArt.pennant(g, dx, dy, yaw, 5.5, 0xff4ef2d8, 0xff4ef2d8);
                int dist = (int) Math.round(Math.hypot(fleetDestX - fromX, fleetDestZ - fromZ));
                lineText(g, "⚑全舰队目标 " + dist + "m", dx + 7, dy - 4, map.right() - dx - 10, GOLD);
            }
        }
        int px = toSx(map, data.getDouble("px")), py = toSy(map, data.getDouble("pz"));
        if (map.contains(px, py)) {
            double yaw = data.getDouble("pyaw");
            ChartArt.pennant(g, px, py, yaw, 10, 0xff302b29, 0xff302b29);
            ChartArt.pennant(g, px, py, yaw, 8, 0xfffff2dc, 0xfff56856);
        }
        if (map.w >= 80 && map.h >= 70) drawWind(g, map);
        drawLegend(g, map);
    }

    private void renderGrid(GuiGraphics g, Box map) {
        int step = scale > .22 ? 250 : scale > .09 ? 500 : 1000;
        int startX = (int) Math.ceil(toWx(map, map.x) / step) * step;
        int startZ = (int) Math.ceil(toWz(map, map.y) / step) * step;
        for (int x = startX; x < toWx(map, map.right()); x += step) {
            int sx = toSx(map, x);
            g.fill(sx, map.y, sx + 1, map.bottom(), 0x34c5c6a2);
            g.vLine(sx, map.y, map.y + 4, 0xffb99a64);
            if (sx > map.x + 27 && sx < map.right() - 60) {
                g.drawString(font, Integer.toString(x), sx + 3, map.y + 3, 0xffccbea0, true);
            }
        }
        for (int z = startZ; z < toWz(map, map.bottom()); z += step) {
            int sy = toSy(map, z);
            g.fill(map.x, sy, map.right(), sy + 1, 0x34c5c6a2);
            g.hLine(map.x, map.x + 4, sy, 0xffb99a64);
            if (sy > map.y + 13 && sy < map.bottom() - 23) {
                g.drawString(font, Integer.toString(z), map.x + 5, sy - 9, 0xffccbea0, true);
            }
        }
    }

    private AtlasSample sampleFor(Box map) {
        int spanX = map.w + 2 * (map.w / 8), spanZ = map.h + 2 * (map.h / 8);
        double aspect = spanX / (double) spanZ;
        int w = Math.clamp((int) Math.round(Math.sqrt(35_200 * aspect)), 24, 384);
        int h = Math.clamp((int) Math.round(w / aspect), 24, 320);
        w = Math.clamp((int) Math.round(h * aspect), 24, 384);
        return new AtlasSample(camX, camZ, scale, spanX, spanZ, w, h, showTerritories,
            showTerritories ? selectedNation : -1);
    }

    private void renderAtlas(GuiGraphics g, Box map) {
        if (atlasPixels != null && atlasPixels.isDone()) {
            int[] colors = atlasPixels.join();
            atlasPixels = null;
            if (requestedAtlas.territories == showTerritories) uploadAtlas(requestedAtlas, colors);
        }
        var desired = sampleFor(map);
        boolean moving = dragging && System.nanoTime() - lastPanTime < PAN_IDLE_NS;
        if (atlasPixels == null && !desired.equals(drawnAtlas) && (!moving || drawnAtlas == null)) {
            requestedAtlas = desired;
            atlasPixels = CompletableFuture.supplyAsync(() -> rasterAtlas(desired));
        }
        if (drawnAtlas == null || drawnAtlas.territories != showTerritories) return;
        double zoom = scale / drawnAtlas.scale;
        int w = Math.max(1, (int) Math.round(drawnAtlas.spanX * zoom));
        int h = Math.max(1, (int) Math.round(drawnAtlas.spanZ * zoom));
        int x = (int) Math.round(map.x + map.w * .5 + (drawnAtlas.x - camX) * scale - w * .5);
        int y = (int) Math.round(map.y + map.h * .5 + (drawnAtlas.z - camZ) * scale - h * .5);
        g.blit(atlasTextureId, x, y, w, h, 0f, 0f, drawnAtlas.width, drawnAtlas.height, drawnAtlas.width, drawnAtlas.height);
    }

    private void uploadAtlas(AtlasSample sample, int[] colors) {
        if (atlasTexture == null || sample.width != drawnAtlas.width || sample.height != drawnAtlas.height) {
            if (atlasTextureId != null) minecraft.getTextureManager().release(atlasTextureId);
            atlasTexture = new DynamicTexture(sample.width, sample.height, false);
            atlasTextureId = minecraft.getTextureManager().register("archipelago_strategy", atlasTexture);
        }
        ChartArt.writePixels(atlasTexture.getPixels(), colors);
        atlasTexture.upload();
        drawnAtlas = sample;
    }

    private int[] rasterAtlas(AtlasSample sample) {
        int[] xs = ChartArt.sampleAxis(sample.width, sample.x, sample.spanX / (sample.width * sample.scale));
        int[] zs = ChartArt.sampleAxis(sample.height, sample.z, sample.spanZ / (sample.height * sample.scale));
        byte[] heights = hasSeed ? ChartArt.sampleTerrain(xs, zs, worldSeed) : null;
        int[] owners = sample.territories ? new int[xs.length * zs.length] : null;
        float[] influence = sample.territories ? new float[owners.length] : null;
        if (owners != null) paintClaims(xs, zs, owners, influence);
        int[] colors = new int[sample.width * sample.height];
        for (int y = 0; y < sample.height; y++) {
            for (int x = 0; x < sample.width; x++) {
                int cell = (y + 1) * xs.length + x + 1;
                int color = heights == null ? SEA : ChartArt.terrainColor(heights, cell, xs.length, true);
                if (owners != null && (heights == null || heights[cell] < 63)) {
                    int owner = owners[cell];
                    if (owner >= 0) {
                        int tint = color(owner);
                        color = ChartArt.mix(color, tint, .12 + .14 * influence[cell]);
                        if (owners[cell - 1] != owner || owners[cell + 1] != owner
                            || owners[cell - xs.length] != owner || owners[cell + xs.length] != owner) {
                            double blocksPerPixel = sample.spanX / (sample.width * sample.scale);
                            long phase = (long) Math.floor((xs[x + 1] + zs[y + 1] * .8) / blocksPerPixel);
                            boolean dash = Math.floorMod(phase, 8) < 5;
                            int edge = ChartArt.mix(tint, ChartArt.IVORY, owner == sample.selection ? .65 : .37);
                            color = ChartArt.mix(color, edge, dash ? owner == sample.selection ? .76 : .58 : .16);
                        }
                    }
                }
                colors[y * sample.width + x] = color;
            }
        }
        return colors;
    }

    private void paintClaims(int[] xs, int[] zs, int[] owners, float[] influence) {
        for (int y = 0; y < zs.length; y++) {
            double eastShift = 42 * Math.sin(zs[y] * .008);
            for (int x = 0; x < xs.length; x++) {
                double wx = xs[x] + eastShift;
                double wz = zs[y] + 54 * Math.cos(xs[x] * .006);
                double best = 1;
                int owner = -1;
                for (var claim : claims) {
                    double dx = wx - claim.x, dz = wz - claim.z;
                    double score = (dx * dx + dz * dz) * claim.inverseReachSquared;
                    if (score < best) {
                        best = score;
                        owner = claim.owner;
                    }
                }
                owners[y * xs.length + x] = owner;
                influence[y * xs.length + x] = (float) (1 - best);
            }
        }
    }

    private void renderLinks(GuiGraphics g, Box map) {
        for (int i = 0; i < links.size(); i++) {
            var link = links.getCompound(i);
            int col = switch (link.getString("rel")) {
                case "WAR" -> 0xccff6557;
                case "ALLY" -> 0xbbf4c55a;
                default -> 0x8856d68a;
            };
            segment(g, map, toSx(map, link.getInt("ax")), toSy(map, link.getInt("az")),
                toSx(map, link.getInt("bx")), toSy(map, link.getInt("bz")), col, 1, true);
        }
    }

    private void renderRoutes(GuiGraphics g, Box map, CompoundTag hovered) {
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < strategicFleets.size(); i++) {
                var fleet = strategicFleets.getCompound(i);
                if (fleet.getBoolean("rebuilding") || fleet.getInt("ships") == 0) continue;
                int owner = fleet.getInt("owner");
                boolean highlight = owner == selectedNation || fleet == hovered;
                if (highlight != (pass == 1)) continue;
                int x = toSx(map, fleet.getDouble("x")), y = toSy(map, fleet.getDouble("z"));
                int endX = toSx(map, fleet.getDouble("targetX")), endY = toSy(map, fleet.getDouble("targetZ"));
                if (x == endX && y == endY) continue;
                int col = color(owner);
                if (highlight) segment(g, map, x, y, endX, endY, alpha(col, 45), 3, false);
                int opacity = highlight ? 236 : 154;
                dashedRoute(g, map, x, y, endX, endY, col, opacity, highlight ? 1.45 : 1.0);
                if (map.contains(endX, endY)) {
                    double yaw = Math.atan2((double) endX - x, (double) y - endY);
                    ChartArt.pennant(g, endX, endY, yaw, 4, alpha(col, opacity), alpha(col, opacity));
                }
            }
        }
    }

    private boolean portVisible(CompoundTag port) { return showIslands || !port.getBoolean("res"); }

    private static int portRadius(CompoundTag port) {
        return port.getBoolean("cap") ? 6 : 4;
    }

    private void drawPort(GuiGraphics g, Box map, CompoundTag port) {
        if (!portVisible(port)) return;
        int x = toSx(map, port.getInt("x")), y = toSy(map, port.getInt("z"));
        if (!map.contains(x, y)) return;
        int r = portRadius(port);
        boolean capital = port.getBoolean("cap"), resource = port.getBoolean("res");
        int owner = port.getInt("owner"), tint = color(owner);
        boolean playerOwned = port.getBoolean("playerOwned");
        boolean frontier = port.getBoolean("frontier") && owner < 0 && !playerOwned;
        if (port.contains("siegePct", Tag.TAG_INT)) {
            int atkCol = port.getInt("siegeAttacker") >= 0 ? color(port.getInt("siegeAttacker")) : 0xffff5e52;
            double rr = r + 4.5;
            for (int i = 0; i < 12; i += 2) {
                double a = Math.TAU * i / 12, b = Math.TAU * (i + 1) / 12;
                ChartArt.line(g, x + rr * Math.cos(a), y + rr * Math.sin(a),
                    x + rr * Math.cos(b), y + rr * Math.sin(b), 1.4, atkCol, 0xffff6050);
            }
        }
        if (playerOwned) drawCrown(g, x, y);
        else if (frontier) drawFrontier(g, x, y);
        else if (capital) drawFort(g, x, y, tint);
        else if (resource) drawMine(g, x, y);
        else drawShield(g, x, y, tint, owner == selectedNation ? ChartArt.IVORY : ChartArt.BRASS);
        if (playerOwned || capital || scale >= (frontier ? .08 : .16)) {
            int left = Math.max(map.x + 2, x - font.width(port.getString("name")) / 2);
            String label = font.plainSubstrByWidth(port.getString("name"), Math.max(0, map.right() - left - 2));
            int labelY = Math.min(map.bottom() - font.lineHeight - 1, y + r + 2);
            g.drawString(font, label, left, labelY, playerOwned ? 0xffffde83 : capital ? ChartArt.IVORY : TEXT, true);
        }
    }

    private static void drawFrontier(GuiGraphics g, int x, int y) {
        ChartArt.diamond(g, x, y, 6, 0xff62e6b0);
        ChartArt.diamond(g, x, y, 4.7, 0xff123f38);
        g.fill(x - 2, y - 3, x - 1, y + 4, 0xffb6f6d1);
        ChartArt.triangle(g, x - 1, y - 4, x + 4, y - 1, x - 1, y + 1, 0xff47e6a3);
    }

    private static void drawCrown(GuiGraphics g, int x, int y) {
        ChartArt.diamond(g, x, y, 7, 0xffc88b34);
        ChartArt.diamond(g, x, y, 5.6, 0xff453019);
        int gold = 0xffffd555;
        g.fill(x - 4, y, x + 5, y + 3, gold);
        ChartArt.triangle(g, x - 4, y + 1, x - 5, y - 3, x - 1, y + 1, gold);
        ChartArt.triangle(g, x - 3, y + 1, x, y - 5, x + 3, y + 1, gold);
        ChartArt.triangle(g, x + 1, y + 1, x + 5, y - 3, x + 4, y + 1, gold);
    }

    private static void drawFort(GuiGraphics g, int x, int y, int tint) {
        for (int i = 0; i < 8; i++) {
            double a = (i + .5) * Math.PI / 4, b = (i + 1.5) * Math.PI / 4;
            ChartArt.triangle(g, x, y, x + 7 * Math.sin(a), y + 7 * Math.cos(a),
                x + 7 * Math.sin(b), y + 7 * Math.cos(b), ChartArt.BRASS);
        }
        g.fill(x - 4, y - 4, x + 4, y + 4, 0xff352d26);
        g.fill(x - 3, y - 2, x + 3, y + 3, tint);
        g.fill(x - 3, y - 3, x - 1, y - 1, tint);
        g.fill(x + 1, y - 3, x + 3, y - 1, tint);
        g.fill(x - 1, y + 1, x + 1, y + 3, 0xff352d26);
    }

    private static void drawShield(GuiGraphics g, int x, int y, int tint, int edge) {
        g.fill(x - 4, y - 4, x + 4, y + 1, edge);
        ChartArt.triangle(g, x - 4, y, x, y + 5, x + 4, y, edge);
        g.fill(x - 3, y - 3, x + 3, y + 1, tint);
        ChartArt.triangle(g, x - 3, y, x, y + 3, x + 3, y, tint);
    }

    private static void drawMine(GuiGraphics g, int x, int y) {
        ChartArt.diamond(g, x, y, 5, 0xff47382b);
        ChartArt.diamond(g, x, y, 3.7, ChartArt.AMBER);
        ChartArt.diamond(g, x, y, 1.4, ChartArt.IVORY);
    }

    private void drawFleet(GuiGraphics g, Box map, CompoundTag fleet, boolean hovered) {
        int x = toSx(map, fleet.getDouble("x")), y = toSy(map, fleet.getDouble("z"));
        if (!map.contains(x, y)) return;
        boolean flagship = fleet.getBoolean("flagship");
        int tint = color(fleet.getInt("owner"));
        if (flagship || hovered) {
            int ring = flagship ? 0xbbffe09a : 0xaaede5ce;
            double radius = flagship ? 8 : 7;
            for (int i = 0; i < 16; i++) {
                double a = Math.TAU * i / 16, b = Math.TAU * (i + 1) / 16;
                ChartArt.line(g, x + radius * Math.cos(a), y + radius * Math.sin(a),
                    x + radius * Math.cos(b), y + radius * Math.sin(b), 1.05, ring, ring);
            }
        }
        if (fleet.getBoolean("rebuilding")) {
            ChartArt.diamond(g, x, y, 4, tint);
            ChartArt.diamond(g, x, y, 2, SEA);
            return;
        }
        double dx = fleet.getDouble("targetX") - fleet.getDouble("x");
        double dz = fleet.getDouble("targetZ") - fleet.getDouble("z");
        double yaw = dx == 0 && dz == 0 ? 0 : Math.atan2(dx, -dz);
        double size = flagship ? 7 : 6;
        ChartArt.pennant(g, x, y, yaw, size + 1.5, 0xff182528, 0xff182528);
        ChartArt.pennant(g, x, y, yaw, size, ChartArt.mix(tint, ChartArt.IVORY, .35), tint);
    }

    private void drawWind(GuiGraphics g, Box map) {
        int x = map.right() - 32, y = map.y + 33;
        for (int i = 0; i < 32; i++) {
            double a = Math.TAU * i / 32, b = Math.TAU * (i + 1) / 32;
            double ax = x + 20 * Math.sin(a), ay = y - 20 * Math.cos(a);
            double bx = x + 20 * Math.sin(b), by = y - 20 * Math.cos(b);
            ChartArt.triangle(g, x, y, bx, by, ax, ay, 0xc518323d);
            ChartArt.line(g, ax, ay, bx, by, .8, 0xbebf9c63, 0xbebf9c63);
        }
        for (int i = 0; i < 8; i++) {
            double a = Math.PI * i / 4, dx = Math.sin(a), dy = -Math.cos(a);
            int length = i % 2 == 0 ? 18 : 12;
            var edge = i % 2 == 0 ? 0xffad8c60 : 0xff7c735e;
            ChartArt.line(g, x + dx * 21, y + dy * 21, x + dx * 30, y + dy * 30, .65, 0x62d1ab69, 0x12d1ab69);
            ChartArt.triangle(g, x + dx * length, y + dy * length, x + dy * 3.5 - dx * 2, y - dx * 3.5 - dy * 2,
                x, y, i % 2 == 0 ? ChartArt.IVORY : 0xffc0ad86);
            ChartArt.triangle(g, x + dx * length, y + dy * length, x, y,
                x - dy * 3.5 - dx * 2, y + dx * 3.5 - dy * 2, edge);
        }
        double bearing = data.getDouble("windRad");
        ChartArt.pennant(g, x, y, bearing, 15, 0xffa8f4da, 0xff4bbbaf);
        g.drawCenteredString(font, "N", x, y - 29, ChartArt.IVORY);
        g.drawCenteredString(font, "E", x + 24, y - 4, ChartArt.IVORY);
        g.drawCenteredString(font, "S", x, y + 22, ChartArt.IVORY);
        g.drawCenteredString(font, "W", x - 24, y - 4, ChartArt.IVORY);
    }

    private void drawLegend(GuiGraphics g, Box map) {
        int legendWidth = 4;
        for (String label : LEGEND) legendWidth += font.width(label) + 15;
        if (map.w < legendWidth + 10 || map.h < 70) return;
        int left = map.x + 5, bottom = map.bottom() - 5, y = bottom - 8;
        g.fill(left, bottom - 17, left + legendWidth, bottom, 0xc9102733);
        g.hLine(left, left + legendWidth - 1, bottom - 17, 0xaabb9b62);
        int x = left + 8;
        for (int i = 0; i < LEGEND.length; i++) {
            switch (i) {
                case 0 -> drawFort(g, x, y, 0xffaf8157);
                case 1 -> drawShield(g, x, y, 0xff839e8a, ChartArt.BRASS);
                case 2 -> drawMine(g, x, y);
                case 3 -> ChartArt.pennant(g, x, y, .7, 5.5, ChartArt.IVORY, ChartArt.BRASS);
                case 4 -> ChartArt.pennant(g, x, y, 0, 5.5, 0xfffff2dc, 0xfff56856);
                case 5 -> drawFrontier(g, x, y);
            }
            g.drawString(font, LEGEND[i], x + 8, y - 4, ChartArt.IVORY, true);
            x += font.width(LEGEND[i]) + 15;
        }
    }

    private Hit mapHit(Box map, double mx, double my) {
        if (!map.contains(mx, my)) return null;
        Hit hit = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < ports.size(); i++) {
            var port = ports.getCompound(i);
            if (!portVisible(port)) continue;
            double d = distanceOnMap(map, mx, my, port.getInt("x"), port.getInt("z"));
            if (d > portRadius(port) + 4 || d > nearest) continue;
            nearest = d;
            String label = port.getString("name") + " · " + port.getString("nation");
            String details = port.getString("strategy");
            String siege = port.getString("siegeSummary");
            if (!siege.isEmpty()) {
                label += " [⚔ " + port.getInt("siegePct") + "%]";
                details = (details.isEmpty() ? "" : details + "\n") + "⚔ " + siege;
            }
            hit = new Hit(port.getInt("owner"), null, label, details.isEmpty() ? label : label + "\n" + details);
        }
        if (showFleets) {
            for (int i = 0; i < strategicFleets.size(); i++) {
                var fleet = strategicFleets.getCompound(i);
                double d = distanceOnMap(map, mx, my, fleet.getDouble("x"), fleet.getDouble("z"));
                if (d > 8 || d > nearest) continue;
                nearest = d;
                String label = fleet.getString("name") + " · " + commander(fleet) + " · " + fleet.getString("mission");
                String stats = fleetStats(fleet);
                hit = new Hit(fleet.getInt("owner"), fleet, label, label + "\n" + stats);
            }
        }
        if (hit == null) {
            for (int i = 0; i < ships.size(); i++) {
                var ship = ships.getCompound(i);
                if (distanceOnMap(map, mx, my, ship.getDouble("x"), ship.getDouble("z")) <= 6) {
                    String label = "己舰 " + ship.getString("name") + " · " + ship.getString("mode") + " · 耐久 " + ship.getInt("hp") + "%";
                    return new Hit(-1, null, label, label);
                }
            }
            if (showHazards) {
                for (int i = 0; i < hazards.size(); i++) {
                    var h = hazards.getCompound(i);
                    if (distanceOnMap(map, mx, my, h.getInt("x"), h.getInt("z")) <= 5) {
                        String label = h.getString("label") + " · " + h.getInt("x") + " / " + h.getInt("z");
                        return new Hit(-1, null, label, label);
                    }
                }
            }
        }
        return hit;
    }

    private double distanceOnMap(Box map, double mx, double my, double x, double z) {
        return Math.hypot(mx - toSx(map, x), my - toSy(map, z));
    }

    private static String commander(CompoundTag fleet) {
        String name = fleet.getString("commander");
        return name.isEmpty() ? "分舰长" : name;
    }

    private static String fleetStats(CompoundTag fleet) {
        String ships = Integer.toString(fleet.getInt("ships"));
        if (fleet.contains("maxShips")) ships += "/" + fleet.getInt("maxShips");
        return "舰 " + ships + "  陆战队 " + fleet.getInt("troops") + "  战力 " + fleet.getInt("strength") + "%";
    }

    private CompoundTag nation(int id) {
        for (int i = 0; i < polities.size(); i++) {
            var n = polities.getCompound(i);
            if (n.getInt("id") == id) return n;
        }
        return null;
    }

    private void renderSidebar(GuiGraphics g, Layout layout, int mx, int my) {
        Box side = layout.sidebar, body = layout.body;
        fill(g, side, PANEL);
        g.enableScissor(side.x, side.y, side.right(), side.bottom());
        for (int i = 0; i < polities.size(); i++) {
            var n = polities.getCompound(i);
            int id = n.getInt("id");
            Box cell = quickCell(side, i);
            fill(g, cell, id == selectedNation ? 0xff375360 : cell.contains(mx, my) ? 0xff2b4855 : CARD);
            g.fill(cell.x, cell.y, cell.x + 2, cell.bottom(), color(id));
            lineText(g, n.getString("shortName"), cell.x + 4, cell.y + 4, cell.w - 5, id == selectedNation ? GOLD : TEXT);
            if (cell.contains(mx, my)) tooltip = n.getString("name");
        }
        var n = nation(selectedNation);
        if (n != null) {
            List<CompoundTag> headlines = page == Page.ECONOMY ? headlines(n) : List.of();
            int maxScroll = maxSidebarScroll(layout, headlines.size());
            sidebarScroll = Math.clamp(sidebarScroll, 0, maxScroll);
            if (layout.compactSidebar) drawTabs(g, layout, mx, my);
            if (body.h > 0) {
                g.enableScissor(body.x, body.y, body.right(), body.bottom());
                var overview = overview(layout);
                drawOverview(g, overview, body, n, mx, my);
                if (!layout.compactSidebar) drawTabs(g, layout, mx, my);
                int y = cardsTop(layout);
                switch (page) {
                    case FLEETS -> {
                        var fleets = n.getList("fleets", Tag.TAG_COMPOUND);
                        for (int i = 0; i < fleets.size(); i++) {
                            Box card = new Box(body.x, y, body.w, FLEET_H - GAP);
                            drawFleetCard(g, card, body, fleets.getCompound(i), mx, my);
                            y += FLEET_H;
                        }
                    }
                    case OFFICERS -> {
                        var officers = n.getList("officers", Tag.TAG_COMPOUND);
                        for (int i = 0; i < officers.size(); i++) {
                            Box card = new Box(body.x, y, body.w, OFFICER_H - GAP);
                            drawOfficerCard(g, card, body, officers.getCompound(i), mx, my);
                            y += OFFICER_H;
                        }
                    }
                    case ECONOMY -> drawEconomy(g, body, y, n, headlines, mx, my);
                }
                g.disableScissor();
                if (maxScroll > 0) drawScrollbar(g, layout, maxScroll);
            }
        }
        g.disableScissor();
        g.renderOutline(side.x, side.y, side.w, side.h, 0xff487080);
    }

    private Box quickCell(Box side, int index) {
        int col = index % 5, inner = side.w - 10;
        int left = side.x + 5 + col * inner / 5;
        int right = side.x + 5 + (col + 1) * inner / 5 - 2;
        return new Box(left, side.y + 5 + (index / 5) * 18, right - left, 16);
    }

    private Box overview(Layout layout) {
        Box b = layout.body;
        return new Box(b.x, b.y - sidebarScroll, b.w, OVERVIEW_H);
    }

    private Box locateButton(Box overview) {
        int w = font.width("定位") + 8;
        return new Box(overview.right() - w - 4, overview.y + 3, w, 14);
    }

    private Box tab(Layout layout, Page p) {
        Box b = layout.body;
        int y = layout.compactSidebar ? b.y - BUTTON_H - GAP : overview(layout).bottom() + GAP;
        int x = b.x + p.ordinal() * b.w / Page.values().length;
        int right = b.x + (p.ordinal() + 1) * b.w / Page.values().length - GAP;
        return new Box(x, y, right - x, BUTTON_H);
    }

    private int cardsTop(Layout layout) {
        return layout.compactSidebar ? overview(layout).bottom() + GAP : tab(layout, Page.FLEETS).bottom() + GAP;
    }

    private void drawTabs(GuiGraphics g, Layout layout, int mx, int my) {
        for (var p : Page.values()) button(g, tab(layout, p), p.label, page == p, mx, my);
    }

    private int maxSidebarScroll(Layout layout, int headlines) {
        int listHeight = switch (page) {
            case FLEETS -> 3 * FLEET_H;
            case OFFICERS -> 5 * OFFICER_H;
            case ECONOMY -> 2 * CORP_H + 13 + Math.max(1, headlines) * NEWS_H;
        };
        int tabs = layout.compactSidebar ? 0 : BUTTON_H + GAP;
        return Math.max(0, OVERVIEW_H + GAP + tabs + listHeight - layout.body.h);
    }

    private void drawScrollbar(GuiGraphics g, Layout layout, int maxScroll) {
        Box body = layout.body;
        int x = layout.sidebar.right() - 5;
        int thumb = Math.min(body.h, Math.max(7, body.h * body.h / (body.h + maxScroll)));
        int y = body.y + (body.h - thumb) * sidebarScroll / maxScroll;
        g.fill(x, body.y, x + 2, body.bottom(), SEA);
        g.fill(x, y, x + 2, y + thumb, GOLD);
    }

    private void drawOverview(GuiGraphics g, Box card, Box body, CompoundTag n, int mx, int my) {
        fill(g, card, CARD);
        Box locate = locateButton(card);
        String heading = n.getString("name");
        sideLine(g, body, heading, card.x + 4, card.y + 5, locate.x - card.x - 7, GOLD, mx, my);
        if(!n.getBoolean("hidden") && !n.getBoolean("noSeat"))button(g, locate, "定位", false, mx, my);
        String stance = n.getString("stance");
        int end = card.right() - 4, x = card.x + 4, w = end - x;
        int stanceWidth = Math.min(font.width(stance), w / 2);
        String regime = n.getString("regime");
        String leadership = n.getBoolean("hasRuler") ? "领 " + n.getString("ruler") : "制: " + regime;
        sideLine(g, body, leadership, x, card.y + 19, w - stanceWidth - 3, TEXT, mx, my);
        sideLine(g, body, stance, end - stanceWidth, card.y + 19, stanceWidth, GOLD, mx, my);
        int doctrineY = card.y + 31;
        String alignment = n.getInt("id") == IslandLayout.HarborStyle.ASTRAL.ordinal() ? "[隐世中立] "
            : n.getBoolean("mainstream") ? "[主流] " : "[混乱中立] ";
        if(n.getBoolean("hidden")){
            sideLine(g, body, "坐标未知 · 探索远海", x, doctrineY, w, MUTED, mx, my);
            sideLine(g, body, "或在城邦天驱分店提升好感购海图", x, doctrineY+11, w, MUTED, mx, my);
            drawStandings(g, card, body, n, x, w, mx, my);
            return;
        }
        sideLine(g, body, n.contains("government")?n.getString("government"):alignment + regime,
            x, doctrineY, w, MUTED, mx, my);
        if (body.contains(mx, my) && new Box(x, doctrineY, w, font.lineHeight).contains(mx, my)) {
            tooltip = alignment+regime+" · "+n.getString("trait");
        }
        int silver = n.getInt("treasury"), supply = n.getInt("supplies"), army = n.getInt("army");
        String navy = "舰" + n.getInt("ships") + "(" + n.getInt("reserveShips") + ")";
        String stats = "资" + silver + " 物" + supply + " 军" + army + " " + navy;
        if (font.width(stats) > w) {
            String compact = "资" + compactNumber(silver) + "物" + compactNumber(supply) + "军" + compactNumber(army) + navy;
            lineText(g, compact, x, card.y + 42, w, TEXT);
            if (body.contains(mx, my) && new Box(x, card.y + 42, w, 10).contains(mx, my)) tooltip = stats;
        } else {
            lineText(g, stats, x, card.y + 42, w, TEXT);
        }
        sideLine(g, body, "城" + n.getInt("capitals") + "  港" + n.getInt("towns") + "  资源岛" + n.getInt("resources"),
            x, card.y + 53, w, MUTED, mx, my);
        sideLine(g, body, "战: " + n.getString("wars"), x, card.y + 64, w, DOWN, mx, my);
        sideLine(g, body, "盟: " + n.getString("allies"), x, card.y + 75, w, UP, mx, my);
        drawStandings(g, card, body, n, x, w, mx, my);
    }

    private void drawStandings(GuiGraphics g, Box card, Box body, CompoundTag n, int x, int w, int mx, int my) {
        if (!n.contains("playerStanding", Tag.TAG_INT)) return;
        int value = n.getInt("playerStanding");
        sideLine(g, body, "对玩家好感 " + Realms.signedStanding(value) + "(" + n.getString("playerStandingLabel") + ")",
            x, card.y + 86, w, TEXT, mx, my);
        var standings = n.getList("standings", Tag.TAG_COMPOUND);
        if (standings.isEmpty()) return;
        CompoundTag highest = null, lowest = null;
        var details = new StringJoiner(" · ");
        for (int i = 0; i < standings.size(); i++) {
            var entry = standings.getCompound(i);
            if (entry.getInt("id") == n.getInt("id")) continue;
            int standing = entry.getInt("value");
            if (highest == null || standing > highest.getInt("value")) highest = entry;
            if (lowest == null || standing <= lowest.getInt("value")) lowest = entry;
            details.add(standingText(entry));
        }
        if (highest == null) return;
        int headingY = card.y + 97;
        sideLine(g, body, "列国好感关系", x, headingY, w, MUTED, mx, my);
        sideLine(g, body, "最高 " + standingText(highest), x, card.y + 108, w, TEXT, mx, my);
        sideLine(g, body, "最低 " + standingText(lowest), x, card.y + 119, w, TEXT, mx, my);
        if (body.contains(mx, my) && new Box(x, headingY, w, 33).contains(mx, my)) tooltip = details.toString();
    }

    private static String standingText(CompoundTag entry) {
        return entry.getString("shortName") + " " + Realms.signedStanding(entry.getInt("value"));
    }

    private static String compactNumber(int value) {
        if (value < 1000) return Integer.toString(value);
        if (value < 10_000) return Math.round(value / 1000.0) + "千";
        return Math.round(value / 10_000.0) + "万";
    }

    private void drawFleetCard(GuiGraphics g, Box card, Box body, CompoundTag f, int mx, int my) {
        boolean hover = body.contains(mx, my) && card.contains(mx, my);
        fill(g, card, hover ? 0xff2a4855 : CARD);
        int x = card.x + 4, w = card.w - 8;
        String name = (f.getBoolean("flagship") ? "◆ " : "") + f.getString("name");
        sideLine(g, body, name, x, card.y + 3, w, GOLD, mx, my);
        sideLine(g, body, f.getString("mission") + " · 舰 " + f.getInt("ships") + "/" + f.getInt("maxShips"),
            x, card.y + 13, w, TEXT, mx, my);
        sideLine(g, body, "陆战队 " + f.getInt("troops") + " · 战力 " + f.getInt("strength") + "%",
            x, card.y + 23, w, TEXT, mx, my);
        sideLine(g, body, "统帅 " + commander(f), x, card.y + 33, w, MUTED, mx, my);
        String target = f.getString("targetName");
        sideLine(g, body, "目标 " + (target.isEmpty() ? "待命" : target), x, card.y + 43, w, MUTED, mx, my);
    }

    private void drawOfficerCard(GuiGraphics g, Box card, Box body, CompoundTag officer, int mx, int my) {
        fill(g, card, CARD);
        int x = card.x + 4, w = card.w - 8;
        sideLine(g, body, officer.getString("title") + " · " + officer.getString("name"), x, card.y + 3, w, GOLD, mx, my);
        sideLine(g, body, officer.getString("personality") + " · " + officer.getString("status"), x, card.y + 13, w, TEXT, mx, my);
        sideLine(g, body, "统" + officer.getInt("command") + "  政" + officer.getInt("stewardship") + "  忠" + officer.getInt("loyalty"),
            x, card.y + 23, w, MUTED, mx, my);
    }

    private void drawEconomy(GuiGraphics g, Box body, int y, CompoundTag n, List<CompoundTag> headlines, int mx, int my) {
        var corps = n.getList("corps", Tag.TAG_COMPOUND);
        for (int i = 0; i < corps.size(); i++) {
            var corp = corps.getCompound(i);
            fill(g, new Box(body.x, y, body.w, CORP_H - GAP), CARD);
            int x = body.x + 4, w = body.w - 8;
            int price = corp.getInt("price"), ref = corp.getInt("prevClose") > 0 ? corp.getInt("prevClose") : corp.getInt("open");
            sideLine(g, body, corp.getString("ticker") + " · " + (corp.getBoolean("stWarn") ? "§e*ST " : "") + corp.getString("name"), x, y + 3, w, GOLD, mx, my);
            sideLine(g, body, MarketMath.fmt(price) + " 银  " + MarketMath.pct(price, ref), x, y + 13, w,
                price == ref ? TEXT : price > ref ? UP : DOWN, mx, my);
            sideLine(g, body, reportLine(corp, "lastReport", "月报"), x, y + 23, w, MUTED, mx, my);
            sideLine(g, body, reportLine(corp, "lastAnnual", "年报"), x, y + 33, w, MUTED, mx, my);
            y += CORP_H;
        }
        lineText(g, "最新电报", body.x + 4, y + 2, body.w - 8, GOLD);
        y += 13;
        if (headlines.isEmpty()) lineText(g, "暂无电报", body.x + 4, y + 3, body.w - 8, MUTED);
        for (var news : headlines) {
            Box row = new Box(body.x, y, body.w, NEWS_H - 2);
            fill(g, row, CARD);
            String label = (news.getBoolean("early") ? "§d[内幕] §r" : "") + "第" + news.getLong("day") + "日 [" + news.getString("tag") + "] " + news.getString("text");
            int bias = news.getInt("bias");
            sideLine(g, body, label, row.x + 4, row.y + 3, row.w - 8, bias > 0 ? UP : bias < 0 ? DOWN : TEXT, mx, my);
            y += NEWS_H;
        }
    }

    private static String reportLine(CompoundTag corp, String key, String label) {
        String text = corp.getString(key);
        return label + " · " + (text.isEmpty() ? "尚未发布" : text);
    }

    private List<CompoundTag> headlines(CompoundTag n) {
        var keys = new ArrayList<String>();
        keys.add(n.getString("name"));
        keys.add(n.getString("port"));
        var corps = n.getList("corps", Tag.TAG_COMPOUND);
        for (int i = 0; i < corps.size(); i++) keys.add(corps.getCompound(i).getString("name"));
        var selected = new ArrayList<CompoundTag>();
        for (int i = 0; i < news.size(); i++) {
            var item = news.getCompound(i);
            if (keys.stream().anyMatch(k -> !k.isEmpty() && item.getString("text").contains(k))) selected.add(item);
        }
        if (selected.isEmpty()) for (int i = 0; i < Math.min(5, news.size()); i++) selected.add(news.getCompound(i));
        return selected;
    }

    private void sideLine(GuiGraphics g, Box body, String text, int x, int y, int w, int color, int mx, int my) {
        if (w <= 0 || y + font.lineHeight <= body.y || y >= body.bottom()) return;
        String visible = font.plainSubstrByWidth(text, w);
        g.drawString(font, visible, x, y, color, false);
        if (!visible.equals(text) && body.contains(mx, my) && new Box(x, y, w, font.lineHeight).contains(mx, my)) tooltip = text;
    }

    private void lineText(GuiGraphics g, String text, int x, int y, int w, int color) {
        if (w > 0) g.drawString(font, font.plainSubstrByWidth(text, w), x, y, color, false);
    }

    private static void fill(GuiGraphics g, Box b, int color) { g.fill(b.x, b.y, b.right(), b.bottom(), color); }

    private void button(GuiGraphics g, Box b, String label, boolean active, int mx, int my) {
        fill(g, b, active ? 0xff39606a : b.contains(mx, my) ? 0xff294956 : CARD);
        String text = font.plainSubstrByWidth(label, Math.max(0, b.w - 4));
        g.drawString(font, text, b.x + (b.w - font.width(text)) / 2, b.y + (b.h - font.lineHeight) / 2,
            active ? GOLD : TEXT, false);
    }

    /** Clips long routes to the visible map before sampling pixels. */
    private static void dashedRoute(GuiGraphics g, Box map, double x, double y, double endX, double endY,
                                    int tint, int opacity, double thickness) {
        segment(g, map, x, y, endX, endY, alpha(tint, opacity / 3), alpha(tint, opacity), thickness, true);
    }

    private static void segment(GuiGraphics g, Box map, double x, double y, double endX, double endY,
                                int color, int thickness, boolean dashed) {
        segment(g, map, x, y, endX, endY, color, color, thickness, dashed);
    }

    private static void segment(GuiGraphics g, Box map, double x, double y, double endX, double endY,
                                int start, int end, double thickness, boolean dashed) {
        double dx = endX - x, dy = endY - y;
        double from = 0, to = 1;
        if (dx != 0) {
            double a = (map.x - x) / dx, b = (map.right() - x) / dx;
            from = Math.max(from, Math.min(a, b));
            to = Math.min(to, Math.max(a, b));
        } else if (x < map.x || x >= map.right()) return;
        if (dy != 0) {
            double a = (map.y - y) / dy, b = (map.bottom() - y) / dy;
            from = Math.max(from, Math.min(a, b));
            to = Math.min(to, Math.max(a, b));
        } else if (y < map.y || y >= map.bottom()) return;
        if (from > to) return;
        if (!dashed) {
            ChartArt.line(g, x + dx * from, y + dy * from, x + dx * to, y + dy * to, thickness, start, end);
            return;
        }
        double length = Math.hypot(dx, dy);
        if (length < .01) return;
        double period = 8 / length, dash = 5 / length;
        for (double t = Math.floor(from / period) * period; t < to; t += period) {
            double a = Math.max(from, t), b = Math.min(to, t + dash);
            if (b <= a) continue;
            int ca = alpha(start, Math.round(Mth.lerp((float) a, start >>> 24, end >>> 24)));
            int cb = alpha(end, Math.round(Mth.lerp((float) b, start >>> 24, end >>> 24)));
            ChartArt.line(g, x + dx * a, y + dy * a, x + dx * b, y + dy * b, thickness, ca, cb);
        }
    }

    private void toggle(Layer layer) {
        switch (layer) {
            case TERRITORIES -> showTerritories = !showTerritories;
            case FLEETS -> showFleets = !showFleets;
            case LINKS -> showLinks = !showLinks;
            case HAZARDS -> showHazards = !showHazards;
            case ISLANDS -> showIslands = !showIslands;
            case SIDEBAR -> sidebarPreference = !sidebarVisible();
            case MARKET -> Controls.send("market");
        }
    }

    private void selectNation(int id) {
        if (nation(id) == null) return;
        if (selectedNation != id) {
            selectedNation = id;
            sidebarScroll = 0;
        }
        sidebarPreference = true;
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        var layout = layout();
        if (button == GLFW_MOUSE_BUTTON_LEFT) {
            int x = layout.buttonX;
            for (var layer : Layer.values()) {
                int w = buttonWidth(layer);
                if (new Box(x, layout.buttonY, w, BUTTON_H).contains(mx, my)) {
                    toggle(layer);
                    return true;
                }
                x += w + GAP;
            }
            if (layout.sidebar != null && layout.sidebar.contains(mx, my)) {
                clickSidebar(layout, mx, my);
                return true;
            }
            if (layout.map.contains(mx, my)) {
                mapPressed = true;
                dragging = false;
                lastMx = pressX = mx;
                lastMy = pressY = my;
                return true;
            }
        }
        if (button == GLFW_MOUSE_BUTTON_RIGHT && layout.map.contains(mx, my)) {
            int wx = (int) Math.round(toWx(layout.map, mx));
            int wz = (int) Math.round(toWz(layout.map, my));
            fleetDestActive = true;
            fleetDestX = wx;
            fleetDestZ = wz;
            Controls.send("nav waypoint " + wx + " " + wz);
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    private void clickSidebar(Layout layout, double mx, double my) {
        for (int i = 0; i < polities.size(); i++) {
            if (quickCell(layout.sidebar, i).contains(mx, my)) {
                selectNation(polities.getCompound(i).getInt("id"));
                return;
            }
        }
        var n = nation(selectedNation);
        if (n == null) return;
        boolean insideBody = layout.body.contains(mx, my);
        if (layout.compactSidebar || insideBody) {
            for (var p : Page.values()) {
                if (tab(layout, p).contains(mx, my)) {
                    page = p;
                    sidebarScroll = layout.compactSidebar ? OVERVIEW_H + GAP : 0;
                    return;
                }
            }
        }
        if (!insideBody) return;
        if (!n.getBoolean("hidden") && !n.getBoolean("noSeat") && locateButton(overview(layout)).contains(mx, my)) {
            center(n.getInt("capX"), n.getInt("capZ"));
            return;
        }
        if (page == Page.FLEETS) {
            var fleets = n.getList("fleets", Tag.TAG_COMPOUND);
            for (int i = 0; i < fleets.size(); i++) {
                Box card = new Box(layout.body.x, cardsTop(layout) + i * FLEET_H, layout.body.w, FLEET_H - GAP);
                if (card.contains(mx, my)) {
                    var f = fleets.getCompound(i);
                    center(f.getDouble("x"), f.getDouble("z"));
                    return;
                }
            }
        }
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (button == GLFW_MOUSE_BUTTON_LEFT && mapPressed) {
            if (!dragging && Math.hypot(mx - pressX, my - pressY) < 5) {
                Hit hit = mapHit(layout().map, mx, my);
                if (hit != null) selectNation(hit.owner);
            }
            mapPressed = dragging = false;
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (button == GLFW_MOUSE_BUTTON_LEFT && mapPressed) {
            if (Math.hypot(mx - pressX, my - pressY) >= 5) dragging = true;
            if (dragging && (mx != lastMx || my != lastMy)) {
                camX -= (mx - lastMx) / scale;
                camZ -= (my - lastMy) / scale;
                lastMx = mx;
                lastMy = my;
                lastPanTime = System.nanoTime();
            }
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double dx, double dy) {
        if (dy == 0) return false;
        var layout = layout();
        if (layout.sidebar != null && layout.sidebar.contains(mx, my)) {
            var n = nation(selectedNation);
            int count = n != null && page == Page.ECONOMY ? headlines(n).size() : 0;
            sidebarScroll = Math.clamp(sidebarScroll - (int) Math.round(dy * 22), 0, maxSidebarScroll(layout, count));
            return true;
        }
        if (layout.map.contains(mx, my)) {
            double x = toWx(layout.map, mx), z = toWz(layout.map, my);
            scale = Mth.clamp(scale * Math.pow(1.22, dy), .035, .55);
            camX += x - toWx(layout.map, mx);
            camZ += z - toWz(layout.map, my);
            return true;
        }
        return super.mouseScrolled(mx, my, dx, dy);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (Controls.CHART.matches(key, scan) || key == GLFW_KEY_ESCAPE) { onClose(); return true; }
        if (key == GLFW_KEY_R) { centerPlayer(); return true; }
        if (key == GLFW_KEY_C && fleetDestActive) {
            fleetDestActive = false;
            Controls.send("nav waypoint clear");
            return true;
        }
        return super.keyPressed(key, scan, mods);
    }
}
