package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import static org.lwjgl.glfw.GLFW.*;

/**
 * Minimalist Naval Helm & Deck-Gun Console:
 * - High stern-top chase camera rigidly locked per-frame to Sable renderPose (Tab toggles First-Person)
 * - Live chunk streaming in chase mode (syncs ServerboundMovePlayerPacket + chaseEye.setPos + server ChunkMap.move)
 * - Ultra-compact bottom-right nautical instrument card (zero top/bottom banners, >96% unobstructed ocean!)
 */
final class Bridge extends Screen {
    private static final int MAP_X = 10, MAP_Y = 10, MAP_SIZE = 112, MAP_BAR = 14;
    // 2.3.0 Smaller scale / wider visible range while sailing (default 850m radius = 1700x1700 blocks, zoomable up to 2200m!)
    static final int[] MAP_RANGES = {450, 850, 1400, 2200};
    private static final String[] HEADINGS = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};
    private record MapSample(long seed, double x, double z, int radius) {
        int[] pixels() {
            double step = radius * 2.0 / MAP_SIZE;
            int[] xs = ChartArt.sampleAxis(MAP_SIZE, x, step), zs = ChartArt.sampleAxis(MAP_SIZE, z, step);
            byte[] heights = ChartArt.sampleTerrain(xs, zs, seed);
            int[] colors = new int[MAP_SIZE * MAP_SIZE];
            for (int y = 0; y < MAP_SIZE; y++) {
                for (int x = 0; x < MAP_SIZE; x++) {
                    colors[y * MAP_SIZE + x] = ChartArt.terrainColor(heights, (y + 1) * xs.length + x + 1, xs.length, false);
                }
            }
            return colors;
        }
    }

    final int id, gun;
    int gear, rudder, shell, tick, range = 55;
    boolean anchored, chaseCam;
    private int pendingShell = -1;
    private long pendingShellUntil = 0L;
    private Boolean pendingAnchor = null;
    private long pendingAnchorUntil = 0L;
    private CompoundTag optimisticShellSnapshot, optimisticAnchorSnapshot;
    private CameraType oldView;
    private Entity prevCam;
    private ArmorStand chaseEye;
    float camYawOff = 0f, camPitch = 38f, zoomScale = 1.0f;
    float lastCamYaw = 180f;
    private final boolean consoleHasSeed, consoleHasPosition, astralDiscovered;
    private final CompoundTag consoleState;
    private final long consoleSeed;
    private final double consoleX, consoleZ, consoleYaw;
    private int mapZoom = 1;
    private boolean mapCollapsed;
    private DynamicTexture mapTexture;
    private ResourceLocation mapTextureId;
    private MapSample drawnMap, requestedMap;
    private CompletableFuture<int[]> mapPixels;

    Bridge(CompoundTag t) {
        super(Component.literal(t.getString("title")));
        consoleState=t;
        astralDiscovered=t.getBoolean("astralDiscovered");
        id = t.getInt("id");
        gun = t.getInt("gun");
        gear = Math.clamp(t.getInt("gear"), -1, 3);
        rudder = Math.clamp(t.getInt("rudder"), -3, 3);
        shell = Math.floorMod(t.getInt("shell"), 5);
        anchored = t.getBoolean("anchored");
        consoleHasSeed = t.contains("worldSeed");
        consoleSeed = t.getLong("worldSeed");
        consoleHasPosition = t.contains("shipX") && t.contains("shipZ");
        consoleX = t.getDouble("shipX");
        consoleZ = t.getDouble("shipZ");
        consoleYaw = t.getDouble("shipYaw");
    }

    @Override protected void init() {
        if (gun < 0 && chaseEye == null && !chaseCam) {
            setChaseCam(true);
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    private void setChaseCam(boolean on) {
        if (gun >= 0 || chaseCam == on || minecraft == null || minecraft.level == null || minecraft.player == null) return;
        chaseCam = on;
        if (on) {
            prevCam = minecraft.getCameraEntity();
            oldView = minecraft.options.getCameraType();
            chaseEye = new ArmorStand(EntityType.ARMOR_STAND, minecraft.level);
            chaseEye.setInvisible(true);
            chaseEye.setNoGravity(true);
            minecraft.options.setCameraType(CameraType.FIRST_PERSON);
            syncChasePose(1.0f);
            minecraft.setCameraEntity(chaseEye);
        } else {
            restoreCamera();
        }
    }

    private void restoreCamera() {
        if (chaseEye != null && minecraft != null) {
            if (minecraft.getCameraEntity() == chaseEye) {
                minecraft.setCameraEntity(prevCam != null && prevCam.isAlive() ? prevCam : minecraft.player);
            }
            if (oldView != null) minecraft.options.setCameraType(oldView);
            chaseEye = null;
        }
        chaseCam = false;
    }

    void syncChasePose(float partial) {
        if (!chaseCam || chaseEye == null || minecraft == null || minecraft.player == null) return;
        var ship = Wind.clientShip(id);
        var center = ship != null ? SailRenderer.liveShipCenter(minecraft, ship, partial) : minecraft.player.position();
        double shipYaw = ship != null ? SailRenderer.liveShipYaw(minecraft, ship, partial)
            : Math.toRadians(Mth.wrapDegrees(minecraft.player.getYRot() + 180.0f));
        int len = ship != null ? Math.max(16, ship.getInt("length")) : 26;

        double lookAngle = shipYaw + Math.toRadians(camYawOff);
        double backDist = Math.max(20.0, len * 0.72 + 16.0) * zoomScale;
        double upDist = Math.max(18.0, len * 0.48 + 16.0) * zoomScale;

        double cx = center.x - Math.sin(lookAngle) * backDist;
        double cz = center.z + Math.cos(lookAngle) * backDist;
        double cy = center.y + upDist;

        float mcYaw = Mth.wrapDegrees(180.0f + (float) Math.toDegrees(lookAngle));
        lastCamYaw = mcYaw;

        // Use setPos (updates bounding box & chunkPosition for Sodium/LevelRenderer!) plus zero-lag interpolation fields
        if (chaseEye.distanceToSqr(cx, cy, cz) > 0.02 * 0.02) chaseEye.setPos(cx, cy, cz);
        cx = chaseEye.getX(); cy = chaseEye.getY(); cz = chaseEye.getZ();
        chaseEye.xo = cx; chaseEye.yo = cy; chaseEye.zo = cz;
        chaseEye.xOld = cx; chaseEye.yOld = cy; chaseEye.zOld = cz;
        chaseEye.setYRot(mcYaw); chaseEye.yRotO = mcYaw;
        chaseEye.setXRot(camPitch); chaseEye.xRotO = camPitch;
        chaseEye.yHeadRot = chaseEye.yHeadRotO = chaseEye.yBodyRot = chaseEye.yBodyRotO = mcYaw;
    }

    static void onRenderFrame(RenderFrameEvent.Pre e) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof Bridge b && b.chaseCam) {
            b.syncChasePose(e.getPartialTick().getGameTimeDeltaPartialTick(false));
        }
    }

    static void onCameraAngles(ViewportEvent.ComputeCameraAngles e) {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof Bridge b && b.chaseCam) {
            e.setYaw(b.lastCamYaw);
            e.setPitch(b.camPitch);
            e.setRoll(0.0f);
        }
    }

    @Override public void tick() {
        var p = minecraft.player;
        if (p == null || !p.isAlive()) { onClose(); return; }
        minecraft.options.keyUp.setDown(false);
        minecraft.options.keyDown.setDown(false);
        minecraft.options.keyLeft.setDown(false);
        minecraft.options.keyRight.setDown(false);
        minecraft.options.keyJump.setDown(false);

        var ship = Wind.clientShip(id);
        if (ship != null) {
            if (ship.getInt("boarding") > 0) { onClose(); return; }
            long time = gameTime();
            boolean serverAnchor = ship.getBoolean("anchored");
            int serverShell = ship.getInt("shell");
            // The snapshot we updated locally cannot acknowledge our own command.
            if (pendingAnchor == null || time > pendingAnchorUntil
                || (ship != optimisticAnchorSnapshot && serverAnchor == pendingAnchor)) {
                anchored = serverAnchor;
                pendingAnchor = null;
                optimisticAnchorSnapshot = null;
            }
            if (pendingShell < 0 || time > pendingShellUntil
                || (ship != optimisticShellSnapshot && serverShell == pendingShell)) {
                shell = serverShell;
                pendingShell = -1;
                optimisticShellSnapshot = null;
            }
        }
        if (chaseCam) {
            // LocalPlayer.sendPosition() is skipped while cameraEntity != player; send position packet so chunks always stream!
            if (minecraft.getConnection() != null && (p.tickCount % 4 == 0)) {
                minecraft.getConnection().send(new ServerboundMovePlayerPacket.Pos(p.getX(), p.getY(), p.getZ(), p.onGround()));
            }
        }
        if (gun >= 0) return;
        if (++tick >= 25) {
            tick = 0;
            Controls.send("nav steer " + id + " " + gear + " " + rudder);
        }
    }

    private long gameTime() {
        return minecraft != null && minecraft.level != null ? minecraft.level.getGameTime() : 0L;
    }

    private void selectShell(int next) {
        shell = Math.floorMod(next, 5);
        pendingShell = shell;
        pendingShellUntil = gameTime() + 25L;
        var ship = Wind.clientShip(id);
        optimisticShellSnapshot = ship;
        if (ship != null) ship.putInt("shell", shell);
        Controls.send("nav setshell " + id + " " + shell);
    }

    private void predictAnchor(boolean next) {
        anchored = next;
        pendingAnchor = next;
        pendingAnchorUntil = gameTime() + 25L;
        var ship = Wind.clientShip(id);
        optimisticAnchorSnapshot = ship;
        if (ship != null) ship.putBoolean("anchored", anchored);
    }

    private void sendSail() {
        tick = 0;
        if (gear != 0) predictAnchor(false);
        Controls.send("nav sail " + id + " " + gear);
    }

    private void sendRudder() {
        tick = 0;
        Controls.send("nav rudder " + id + " " + rudder);
    }

    private void triggerAnchor() {
        gear = 0; rudder = 0; tick = 0;
        predictAnchor(true);
        Controls.send("nav anchor " + id);
    }

    @Override public boolean keyPressed(int k, int scan, int mods) {
        if (k == GLFW_KEY_ESCAPE || k == GLFW_KEY_V) { onClose(); return true; }
        if (gun >= 0) {
            if (k == GLFW_KEY_SPACE) fire();
            if (k >= GLFW_KEY_1 && k <= GLFW_KEY_5) selectShell(k - GLFW_KEY_1);
            return true;
        }
        if (astralState().getBoolean("astralShip") && (k == GLFW_KEY_F || k == GLFW_KEY_T)) {
            useAstralSkill(k == GLFW_KEY_F ? 1 : 2);
            return true;
        }
        if (k == GLFW_KEY_TAB || k == GLFW_KEY_F5) { setChaseCam(!chaseCam); return true; }
        if (k == GLFW_KEY_R) { camYawOff = 0f; camPitch = 38f; zoomScale = 1.0f; return true; }
        if (k == GLFW_KEY_EQUAL || k == GLFW_KEY_KP_ADD) { stepMapZoom(-1); return true; }
        if (k == GLFW_KEY_MINUS || k == GLFW_KEY_KP_SUBTRACT) { stepMapZoom(1); return true; }
        if (k == GLFW_KEY_N || k == GLFW_KEY_H) { mapCollapsed = !mapCollapsed; return true; }
        if (k == GLFW_KEY_W) { gear = Math.clamp(gear + 1, -1, 3); sendSail(); return true; }
        if (k == GLFW_KEY_S) { gear = Math.clamp(gear - 1, -1, 3); sendSail(); return true; }
        if (k == GLFW_KEY_A) { rudder = Math.clamp(rudder - 1, -3, 3); sendRudder(); return true; }
        if (k == GLFW_KEY_D) { rudder = Math.clamp(rudder + 1, -3, 3); sendRudder(); return true; }
        if (k == GLFW_KEY_C) { rudder = 0; sendRudder(); return true; }
        if (k == GLFW_KEY_SPACE) { triggerAnchor(); return true; }
        if (k == GLFW_KEY_Q || k == GLFW_KEY_E) { Controls.send("nav " + (k == GLFW_KEY_Q ? "port " : "starboard ") + id); return true; }
        if (k == GLFW_KEY_Y || k == GLFW_KEY_B) { Controls.send("nav boardship " + id); return true; }
        if (k >= GLFW_KEY_1 && k <= GLFW_KEY_5) {
            selectShell(k - GLFW_KEY_1);
            return true;
        }
        return true;
    }

    void fire() { Controls.send("nav manual " + id + " " + gun + " " + range); }

    private CompoundTag astralState() {
        var ship=Wind.clientShip(id);
        return ship==null?consoleState:ship;
    }

    private void useAstralSkill(int skill) { Controls.send("nav astral "+id+" "+skill); }

    private int cardW() { return 184; }
    private int cardH() { return 64; }
    private int cardX() { return width - cardW() - 10; }
    private int cardY() { return height - cardH() - 10; }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (gun >= 0) {
            if (button == 0) fire();
            return true;
        }
        if (button != 0) return true;
        if (!mapCollapsed && mx >= MAP_X + MAP_SIZE - 35 && mx < MAP_X + MAP_SIZE
            && my >= MAP_Y + MAP_SIZE && my < MAP_Y + MAP_SIZE + MAP_BAR) {
            cycleMapZoom();
            return true;
        }
        int x = cardX(), y = cardY();
        if (astralState().getBoolean("astralShip") && my>=y-19 && my<y-4) {
            if(mx>=x+28 && mx<x+100)useAstralSkill(1);
            if(mx>=x+104 && mx<x+cardW()-4)useAstralSkill(2);
            return true;
        }
        // Click shell badge (row 1 right) -> cycle shell
        if (mx >= x + 132 && mx <= x + cardW() - 6 && my >= y + 6 && my <= y + 18) {
            selectShell(shell + 1);
            return true;
        }
        // Click sail badge (row 2 left) -> step sail gear
        if (mx >= x + 46 && mx <= x + 106 && my >= y + 23 && my <= y + 36) {
            gear = gear >= 3 ? 0 : gear + 1;
            if (gear == 0) triggerAnchor(); else sendSail();
            return true;
        }
        // Click rudder badge (row 2 right) -> center rudder
        if (mx >= x + 110 && mx <= x + cardW() - 6 && my >= y + 23 && my <= y + 36) {
            rudder = 0; sendRudder();
            return true;
        }
        // Row 3 compact action buttons: View, Port, Starboard, Boarding
        if (my >= y + 41 && my <= y + 56) {
            if (mx >= x + 46 && mx < x + 90) { setChaseCam(!chaseCam); return true; }
            if (mx >= x + 93 && mx < x + 121) { Controls.send("nav port " + id); return true; }
            if (mx >= x + 124 && mx < x + 152) { Controls.send("nav starboard " + id); return true; }
            if (mx >= x + 155 && mx < x + cardW() - 6) { Controls.send("nav boardship " + id); return true; }
        }
        return true;
    }

    @Override public boolean mouseDragged(double x, double y, int b, double dx, double dy) {
        if (gun >= 0 && minecraft.player != null) {
            minecraft.player.turn(dx * 4, dy * 4);
            return true;
        }
        if (chaseCam) {
            if (b == 1 || b == 2) {
                camYawOff = Mth.clamp(camYawOff + (float) dx * 0.45f, -120f, 120f);
                camPitch = Mth.clamp(camPitch + (float) dy * 0.35f, 18f, 68f);
            }
        } else if (b == 1 && minecraft.player != null) {
            minecraft.player.turn(dx * 4, dy * 4);
        }
        return true;
    }

    @Override public boolean mouseScrolled(double x, double y, double dx, double dy) {
        if (gun >= 0) {
            range = Math.clamp(range + (int) dy * 4, 12, 112);
        } else if (chaseCam) {
            zoomScale = Mth.clamp(zoomScale - (float) dy * 0.08f, 0.55f, 1.65f);
        }
        return true;
    }

    @Override public void removed() {
        if (mapPixels != null) mapPixels.cancel(false);
        mapPixels = null;
        if (mapTextureId != null) minecraft.getTextureManager().release(mapTextureId);
        mapTextureId = null;
        mapTexture = null;
        drawnMap = null;
        restoreCamera();
        if (gun < 0 && minecraft != null && minecraft.player != null) Controls.send("nav brake " + id);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float dt) {
        var ship = Wind.clientShip(id);
        long time = minecraft.level != null ? minecraft.level.getGameTime() : 0L;
        double windBias = ship != null ? ship.getDouble("windBias") : 0.0;
        double windAng = Wind.angle(time, windBias);
        float partial = minecraft.getTimer().getGameTimeDeltaPartialTick(false);
        double shipYaw = ship != null ? SailRenderer.liveShipYaw(minecraft, ship, partial) : consoleYaw;
        double relWind = windAng - shipYaw;

        if (gun >= 0) {
            renderGunHud(g);
            return;
        }

        if (!mapCollapsed) renderMinimap(g, ship, shipYaw, windAng, partial, mx, my);

        // Ultra-compact bottom-right nautical helm instrument card (zero top/bottom banners!)
        int w = cardW(), h = cardH(), x = cardX(), y = cardY();
        g.fill(x, y, x + w, y + h, 0xc80a1c27);
        g.fill(x, y, x + w, y + 1, 0xffd9ae6a);
        g.fill(x, y + h - 1, x + w, y + h, 0x88325a6a);

        var astral=astralState();
        if(astral.getBoolean("astralShip")){
            g.fill(x,y-21,x+w,y-3,0xd0181836);
            int shield=astral.getBoolean("astralShieldReady")?0xffc2a8ff:0xff555268;
            g.fill(x+8,y-14,x+15,y-7,shield);
            long mist=Math.max(0,astral.getLong("astralMistCd")-time);
            long jump=Math.max(0,astral.getLong("astralJumpCd")-time);
            drawPill(g,x+28,y-19,72,15,mist>0?"星雾 "+((mist+19)/20)+"s":"[F]星雾",mist==0,mx,my);
            drawPill(g,x+104,y-19,w-108,15,jump>0?"折跃 "+((jump+19)/20)+"s":"[T]折跃",jump==0,mx,my);
        }

        // Left: Mini Wind-vs-Bow Compass Dial (34x34) + point of sail
        int cx = x + 22, cy = y + 24;
        g.fill(cx - 15, cy - 15, cx + 16, cy + 16, 0xbb06141d);
        SailRenderer.drawArrow(g, cx, cy, relWind, 11.0, 0xff6ef0ff);
        String posTxt = Wind.pointOfSail(relWind);
        int posCol = Math.cos(relWind) > 0.25 ? 0xff76f2a6 : Math.cos(relWind) < -0.25 ? 0xffff867c : 0xffffdc91;
        g.drawCenteredString(font, posTxt, cx, y + 46, posCol);

        // Row 1: Hull HP%, Ammo, Clickable Shell badge
        int hp = ship != null ? ship.getInt("hp") : 100;
        int ammo = ship != null ? ship.getInt("ammo") : 0;
        g.drawString(font, "耐" + hp + "% 弹" + ammo, x + 46, y + 8, 0xffe4f0ee, false);
        drawPill(g, x + 132, y + 6, w - 138, 12, Gunnery.SHELL[shell].substring(0, 2) + "[" + (shell + 1) + "]", true, mx, my);

        // Row 2: Sail Gear (W/S) & Rudder (A/D)
        String sailStr = anchored ? "落锚" : Wind.SAIL_LABELS[gear + 1];
        String rudStr = rudder == 0 ? "正舵" : (rudder < 0 ? "左" + (-rudder) : "右" + rudder);
        drawPill(g, x + 46, y + 23, 60, 13, "帆:" + sailStr, !anchored, mx, my);
        drawPill(g, x + 110, y + 23, w - 116, 13, "舵:" + rudStr, rudder != 0, mx, my);

        // Row 3: View / Port / Starboard / Boarding tiny action buttons
        drawPill(g, x + 46, y + 41, 44, 15, chaseCam ? "尾顶" : "第一", true, mx, my);
        drawPill(g, x + 93, y + 41, 28, 15, "左Q", false, mx, my);
        drawPill(g, x + 124, y + 41, 28, 15, "右E", false, mx, my);
        drawPill(g, x + 155, y + 41, w - 161, 15, "接Y", false, mx, my);
    }

    private void cycleMapZoom() {
        mapZoom = (mapZoom + 1) % MAP_RANGES.length;
    }

    private void stepMapZoom(int delta) {
        mapZoom = Math.clamp(mapZoom + delta, 0, MAP_RANGES.length - 1);
    }

    private void updateMinimap(MapSample current) {
        if (mapPixels != null && mapPixels.isDone()) {
            int[] colors = mapPixels.join();
            mapPixels = null;
            if (requestedMap.seed == current.seed && requestedMap.radius == current.radius) {
                if (mapTexture == null) {
                    mapTexture = new DynamicTexture(MAP_SIZE, MAP_SIZE, false);
                    mapTextureId = minecraft.getTextureManager().register("archipelago_minimap", mapTexture);
                }
                ChartArt.writePixels(mapTexture.getPixels(), colors);
                mapTexture.upload();
                drawnMap = requestedMap;
            }
        }
        if (mapPixels != null) return;
        double threshold = Math.max(6.0, current.radius * .045);
        if (drawnMap == null || drawnMap.seed != current.seed || drawnMap.radius != current.radius
            || Mth.lengthSquared(current.x - drawnMap.x, current.z - drawnMap.z) >= threshold * threshold) {
            requestedMap = current;
            mapPixels = CompletableFuture.supplyAsync(current::pixels);
        }
    }

    @SuppressWarnings("deprecation")
    private void renderMinimap(GuiGraphics g, CompoundTag ship, double yaw, double wind, float partial, int mx, int my) {
        int right = MAP_X + MAP_SIZE, bottom = MAP_Y + MAP_SIZE;
        int cx = MAP_X + MAP_SIZE / 2, cy = MAP_Y + MAP_SIZE / 2;
        int radius = MAP_RANGES[mapZoom];
        double zoom = MAP_SIZE / (2.0 * radius);
        var center = ship == null ? minecraft.player.position() : SailRenderer.liveShipCenter(minecraft, ship, partial);
        double x = ship == null && consoleHasPosition ? consoleX : center.x;
        double z = ship == null && consoleHasPosition ? consoleZ : center.z;
        boolean hasSeed = consoleHasSeed || Wind.hasClientSeed;
        long seed = consoleHasSeed ? consoleSeed : Wind.clientSeed;
        if (hasSeed) updateMinimap(new MapSample(seed, x, z, radius));

        g.fill(MAP_X, MAP_Y, right, bottom, 0xff0a2133);
        g.enableScissor(MAP_X, MAP_Y, right, bottom);
        if (drawnMap != null && drawnMap.seed == seed) {
            int size = (int) Math.round(drawnMap.radius * 2 * zoom);
            int left = (int) Math.round(cx + (drawnMap.x - x) * zoom - size / 2.0);
            int top = (int) Math.round(cy + (drawnMap.z - z) * zoom - size / 2.0);
            g.blit(mapTextureId, left, top, size, size, 0f, 0f, MAP_SIZE, MAP_SIZE, MAP_SIZE, MAP_SIZE);
        }
        // Resolve the same atlas used by the completed raster, after its first background sample.
        var chart = drawnMap != null && drawnMap.seed == seed ? WorldChart.of(seed) : null;
        g.drawManaged(() -> {
            if (chart != null) {
                var labels = new ArrayList<int[]>();
                drawMapPorts(g, chart.capitals, labels, x, z, zoom, cx, cy);
                drawMapPorts(g, chart.towns, labels, x, z, zoom, cx, cy);
                drawMapPorts(g, chart.resources, labels, x, z, zoom, cx, cy);
            }
            var nearby = Wind.clientShips;
            for (int i = 0; i < nearby.size(); i++) {
                var other = nearby.getCompound(i);
                if (other.getInt("id") == id || other.getBoolean("wreck")) continue;
                var position = SailRenderer.liveShipCenter(minecraft, other, partial);
                double sx = cx + (position.x - x) * zoom, sy = cy + (position.z - z) * zoom;
                if (sx < MAP_X || sx >= right || sy < MAP_Y || sy >= bottom) continue;
                int color = other.getBoolean("own") ? 0xff52e59f
                    : other.getBoolean("hostile") || other.getBoolean("pirate") ? 0xffff6155 : 0xffede5ce;
                ChartArt.pennant(g, sx, sy, SailRenderer.liveShipYaw(minecraft, other, partial), 3.5, color, color);
            }
            if (ship != null && ship.getBoolean("hasDest")) {
                double dxW = ship.getDouble("destX"), dzW = ship.getDouble("destZ");
                double sx = cx + (dxW - x) * zoom, sy = cy + (dzW - z) * zoom;
                ChartArt.line(g, cx, cy, sx, sy, 1.3, 0xbbffe07a, 0xee4ef2d8);
                if (sx >= MAP_X && sx < right && sy >= MAP_Y && sy < bottom) {
                    ChartArt.diamond(g, sx, sy, 3.6, 0xff221808);
                    ChartArt.diamond(g, sx, sy, 2.3, 0xffffd85a);
                }
            }
            double dx = Math.sin(yaw), dy = -Math.cos(yaw);
            for (int d = 11; d < 60; d += 6) {
                ChartArt.line(g, cx + dx * d, cy + dy * d, cx + dx * (d + 3), cy + dy * (d + 3),
                    1, 0x85ffe4a7, 0x45ffe4a7);
            }
            ChartArt.pennant(g, cx, cy, yaw, 9, ChartArt.IVORY, 0xffffc557);
        });
        g.disableScissor();
        g.fill(MAP_X, bottom, right, bottom + MAP_BAR, 0xe6132934);
        ChartArt.frame(g, MAP_X, MAP_Y, MAP_SIZE, MAP_SIZE + MAP_BAR);
        g.hLine(MAP_X, right - 1, bottom, ChartArt.DARK_BRASS);
        g.fill(cx - 5, MAP_Y + 6, cx + 6, MAP_Y + 16, 0xd6102632);
        g.drawCenteredString(font, "N", cx, MAP_Y + 7, ChartArt.IVORY);
        double wx = Math.sin(wind), wy = -Math.cos(wind);
        double edge = (MAP_SIZE / 2.0 - 3) / Math.max(Math.abs(wx), Math.abs(wy));
        int windX = (int) Math.round(cx + wx * edge), windY = (int) Math.round(cy + wy * edge);
        g.fill(windX - 1, windY - 1, windX + 2, windY + 2, 0xff76ddd3);

        int degrees = Math.floorMod((int) Math.round(Math.toDegrees(yaw)), 360);
        String heading = HEADINGS[((degrees + 22) / 45) % 8];
        String reading = heading + " " + (degrees < 100 ? degrees < 10 ? "00" : "0" : "") + degrees + "°";
        g.drawString(font, reading, MAP_X + 4, bottom + 3, ChartArt.IVORY, false);
        boolean hover = mx >= right - 35 && mx < right && my >= bottom && my < bottom + MAP_BAR;
        g.fill(right - 35, bottom + 1, right, bottom + MAP_BAR, hover ? 0xff3c5351 : 0xff253f43);
        g.drawCenteredString(font, radius + "m", right - 17, bottom + 3, ChartArt.BRASS);
    }

    private void drawMapPorts(GuiGraphics g, List<WorldChart.Site> sites, List<int[]> labels, double x, double z,
                              double zoom, int cx, int cy) {
        for (var site : sites) {
            if(!astralDiscovered && !Wind.clientAstralDiscovered && Arcana.isSanctum(site))continue;
            int sx = (int) Math.round(cx + (site.x() - x) * zoom), sy = (int) Math.round(cy + (site.z() - z) * zoom);
            if (sx < MAP_X || sx >= MAP_X + MAP_SIZE || sy < MAP_Y || sy >= MAP_Y + MAP_SIZE) continue;
            if (site.capital()) {
                g.fill(sx - 3, sy - 3, sx + 4, sy + 4, 0xff463626);
                g.renderOutline(sx - 3, sy - 3, 7, 7, ChartArt.BRASS);
                g.fill(sx - 1, sy - 1, sx + 2, sy + 2, ChartArt.IVORY);
            } else if (site.resource()) {
                ChartArt.diamond(g, sx + .5, sy + .5, 3, ChartArt.AMBER);
            } else {
                g.fill(sx - 1, sy - 1, sx + 2, sy + 2, ChartArt.IVORY);
            }
            String name = site.capital() ? site.founder().port() : site.resource() ? WorldChart.ISLANDS[site.kind()]
                : site.founder().port().replace("港", "") + "属港";
            int textWidth = font.width(name);
            int left = Math.clamp(sx - textWidth / 2, MAP_X + 2, MAP_X + MAP_SIZE - textWidth - 2);
            int top = sy + 5;
            if (top + 9 > MAP_Y + MAP_SIZE) top = sy - 12;
            boolean overlaps = false;
            for (var label : labels) {
                if (left <= label[2] && left + textWidth >= label[0] && top < label[1] + 10 && top + 10 > label[1]) {
                    overlaps = true;
                    break;
                }
            }
            if (overlaps) continue;
            labels.add(new int[]{left, top, left + textWidth});
            g.drawString(font, name, left, top, site.resource() ? ChartArt.AMBER : ChartArt.IVORY, true);
        }
    }

    private void drawPill(GuiGraphics g, int x, int y, int w, int h, String label, boolean hi, int mx, int my) {
        boolean hov = mx >= x && mx < x + w && my >= y && my < y + h;
        g.fill(x, y, x + w, y + h, hi ? (hov ? 0xff3b7485 : 0xff245564) : (hov ? 0xff325666 : 0xff16303d));
        g.drawCenteredString(font, font.plainSubstrByWidth(label, w - 2), x + w / 2, y + (h - 8) / 2, hi ? 0xffffe49c : 0xffcce3e2);
    }

    private void renderGunHud(GuiGraphics g) {
        int w = 160, h = 24, x = width - w - 10, y = height - h - 10;
        g.fill(x, y, x + w, y + h, 0xc80a1c27);
        g.fill(x, y, x + w, y + 1, 0xffd9ae6a);
        g.drawCenteredString(font, "炮" + (gun + 1) + " · 距" + range + " · " + Gunnery.SHELL[shell], x + w / 2, y + 8, 0xffffdc91);
        g.fill(width / 2 - 6, height / 2, width / 2 + 7, height / 2 + 1, -1);
        g.fill(width / 2, height / 2 - 6, width / 2 + 1, height / 2 + 7, -1);
    }
}
