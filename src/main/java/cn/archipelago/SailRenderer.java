package cn.archipelago;

import com.mojang.blaze3d.vertex.*;
import com.mojang.math.Axis;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.*;
import org.joml.Matrix4f;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;

/**
 * Renders 144-FPS Sable-locked 3D dynamic sails with lean distance-LOD (zero mid-pass Iris flushes),
 * a permanent compact Wind Compass HUD widget, and deck-gun ballistic arcs.
 */
public final class SailRenderer {
    private static final ResourceLocation CLOTH_TEX = ResourceLocation.withDefaultNamespace("textures/block/white_wool.png");
    private static final ResourceLocation WOOD_TEX = ResourceLocation.withDefaultNamespace("textures/block/stripped_spruce_log.png");

    // Per-ship smoothed animation state: [deploy, yardYaw, lightCache, lastLightTick, cachedYaw]
    private static final Map<Integer, float[]> ANIM = new HashMap<>();
    private static final Quaternionf SCRATCH_QUAT = new Quaternionf();
    private static final Vec3[] LOCAL_FWD = {
        new Vec3(0, 0, -1), new Vec3(1, 0, 0), new Vec3(0, 0, 1), new Vec3(-1, 0, 0)
    };
    static void retainShips(Set<Integer> visible){ANIM.keySet().retainAll(visible);}
    private static long lastFrameNanos = System.nanoTime();
    private static long hudCacheTick = Long.MIN_VALUE;
    private static double hudWindAng = 0.0;
    private static String hudSailStatus = null;
    private static int hudSailColor = 0xff8ce8d8;

    static void render(RenderLevelStageEvent e) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        // Render once in AFTER_TRANSLUCENT_BLOCKS so Iris/Sodium never suffers mid-pass shader flushes in AFTER_ENTITIES
        if (e.getStage() == RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) {
            VertexConsumer sharedWood = renderSails(e, mc);
            renderGangplanks(e, mc, sharedWood);
            renderShots(e, mc);
            renderPlayerShipHighlights(e, mc);
            renderOverlays(e, mc);
        }
    }

    /** Permanent compact top-right Wind Compass HUD so players always see general wind direction at a glance. */
    static void renderWindHud(RenderGuiEvent.Post e) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null || mc.screen != null || mc.options.hideGui) return;
        long time = mc.level.getGameTime();
        double windF = Wind.force(time);
        if (time - hudCacheTick >= 4 || time < hudCacheTick) {
            hudCacheTick = time;
            hudWindAng = Wind.angle(time);
            hudSailStatus = null;
            hudSailColor = 0xff8ce8d8;
            var ships = Wind.clientShips;
            if (ships != null && !ships.isEmpty()) {
                double bestD2 = 42.0 * 42.0;
                CompoundTag nearest = null;
                for (int i = 0; i < ships.size(); i++) {
                    var s = ships.getCompound(i);
                    if (s.getBoolean("wreck")) continue;
                    double d2 = mc.player.distanceToSqr(s.getDouble("px"), s.getDouble("py"), s.getDouble("pz"));
                    if (d2 < bestD2) { bestD2 = d2; nearest = s; }
                }
                if (nearest != null) {
                    hudWindAng = Wind.angle(time, nearest.getDouble("windBias"));
                    float[] st = ANIM.get(nearest.getInt("id"));
                    double shipYaw = st != null ? st[4] : nearest.getDouble("yaw");
                    double relShip = hudWindAng - shipYaw;
                    hudSailStatus = Wind.pointOfSail(relShip);
                    double c = Math.cos(relShip);
                    hudSailColor = c > 0.25 ? 0xff76f2a6 : c < -0.25 ? 0xffff867c : 0xffffdc91;
                }
            }
        }
        double windAng = hudWindAng;
        String sailStatus = hudSailStatus;
        int sailColor = hudSailColor;

        GuiGraphics g = e.getGuiGraphics();
        var font = mc.font;
        int w = 108, h = 28;
        int x = g.guiWidth() - w - 8, y = 8;

        g.fill(x, y, x + w, y + h, 0xc80d222e);
        g.fill(x, y, x + w, y + 1, 0xffd9ae6a);
        g.fill(x, y + h - 1, x + w, y + h, 0x88355e6e);

        int cx = x + 14, cy = y + 14;
        g.fill(cx - 9, cy - 9, cx + 10, cy + 10, 0xbb07161e);
        double playerHeading = Math.toRadians(Mth.wrapDegrees(mc.player.getYRot() + 180.0f));
        drawArrow(g, cx, cy, windAng - playerHeading, 7.5, 0xff6ef0ff);

        String line1 = Wind.compass(windAng) + " · " + Wind.forceLabel(windF);
        g.drawString(font, line1, x + 28, y + 4, 0xffffdc91, false);
        String line2 = sailStatus != null ? ("航向: " + sailStatus) : ("方位 " + Math.floorMod((int) Math.round(Math.toDegrees(windAng)), 360) + "°");
        g.drawString(font, line2, x + 28, y + 15, sailColor, false);

        renderSpiritBar(g, mc);
    }

    static void keepChatOffHearts(CustomizeGuiOverlayEvent.Chat event) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.getCameraEntity() != mc.player || Wind.clientReserve <= 0
            || mc.gui.leftHeight <= 49) return;

        var gui = event.getGuiGraphics();
        int leftEdge = gui.guiWidth() / 2 - 91;
        int rightEdge = leftEdge + 81;
        var chat = mc.gui.getChat();
        if (event.getPosX() < rightEdge && event.getPosX() + chat.getWidth() + 12 * chat.getScale() > leftEdge) {
            event.setPosY(Math.min(event.getPosY(), gui.guiHeight() - mc.gui.leftHeight - 2));
        }
    }

    public static float displayedAbsorption(float absorption) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.getCameraEntity() != mc.player) return absorption;
        return absorption + Math.clamp(Wind.clientReserve, 0, Wind.clientReserveMax);
    }

    /** Spirit meter above the right-hand vanilla HUD stack. */
    private static void renderSpiritBar(GuiGraphics g, Minecraft mc) {
        if (mc.player.isSpectator()) return;
        int maxSp = Wind.clientSpiritMax;
        if (maxSp <= 0) return;
        int curSp = Mth.clamp(Wind.clientSpirit, 0, maxSp);
        var font = mc.font;
        int gw = g.guiWidth(), gh = g.guiHeight();
        int barW = 81, barH = 9;
        int bx = gw / 2 + 10;
        int by = gh - Math.max(49, mc.gui.rightHeight) - 2;

        boolean overload = Wind.clientSpiritOverload >= 85;
        int border = Wind.clientMantle ? 0xffffcf70 : overload ? 0xffd066ff : 0xff3f88c5;
        g.fill(bx - 1, by - 1, bx + barW + 1, by + barH + 1, 0xd8071622);
        g.fill(bx - 1, by - 1, bx + barW + 1, by, border);
        g.fill(bx - 1, by + barH, bx + barW + 1, by + barH + 1, border);
        g.fill(bx - 1, by, bx, by + barH, border);
        g.fill(bx + barW, by, bx + barW + 1, by + barH, border);

        int fillW = (int) Math.round((barW - 2) * (curSp / (double) maxSp));
        if (fillW > 0) {
            int fx = bx + 1, fy = by + 1, fh = barH - 2;
            int topCol = overload ? 0xffb366ff : 0xff4fc3f7;
            int botCol = overload ? 0xff7030b8 : 0xff1565c0;
            g.fill(fx, fy, fx + fillW, fy + fh / 2, topCol);
            g.fill(fx, fy + fh / 2, fx + fillW, fy + fh, botCol);
            g.fill(fx, fy, fx + fillW, fy + 1, 0x77ffffff);
        }
        // Subtle quarter-segment ticks for quick reading
        for (int q = 1; q <= 3; q++) {
            int tx = bx + barW * q / 4;
            g.fill(tx, by + 1, tx + 1, by + barH - 1, 0x44041018);
        }
        // Crisp spirit readout centered in/above bar + compact cooldown indicator only while cooling down
        String label = curSp + "/" + maxSp;
        g.drawCenteredString(font, label, bx + barW / 2, by + 1, 0xfff0f8ff);

        long now = mc.level != null ? Math.max(Wind.clientSpiritTick, mc.level.getGameTime()) : Wind.clientSpiritTick;
        long cd1 = Math.max(0, (Wind.clientCd1 - now + 19) / 20);
        long cd2 = Math.max(0, (Wind.clientCd2 - now + 19) / 20);
        if (cd1 > 0 || cd2 > 0) {
            String ck = Controls.keyTag(Controls.CAST);
            String cdTxt = (cd1 > 0 ? ck + ":" + cd1 + "s" : "") + (cd1 > 0 && cd2 > 0 ? " " : "") + (cd2 > 0 ? "S+" + ck + ":" + cd2 + "s" : "");
            g.drawCenteredString(font, cdTxt, bx + barW / 2, by - 10, 0xff9ed8ff);
        }
        if (Wind.clientMantle) {
            g.drawCenteredString(font, "维持中 · " + Controls.keyTag(Controls.CAST) + "关闭",
                bx + barW / 2, by - (cd1 > 0 || cd2 > 0 ? 20 : 10), 0xffffcf70);
        }
    }

    static void drawArrow(GuiGraphics g, int cx, int cy, double angleRad, double len, int col) {
        double dx = Math.sin(angleRad), dy = -Math.cos(angleRad);
        int tipX = cx + (int) Math.round(dx * len);
        int tipY = cy + (int) Math.round(dy * len);
        int tailX = cx - (int) Math.round(dx * (len * 0.65));
        int tailY = cy - (int) Math.round(dy * (len * 0.65));
        int steps = Math.max(4, (int) Math.ceil(len * 2));
        BourseScreen.drawSegment(g,tailX,tailY,tipX,tipY,steps,col);
        g.fill(tipX - 1, tipY - 1, tipX + 2, tipY + 2, 0xffffdc91);
    }

    /** Exact frame-interpolated Sable ClientSubLevel yaw for chase camera & HUD. */
    static double liveShipYaw(Minecraft mc, CompoundTag s, float partial) {
        if (mc.level != null && s.hasUUID("uuid")) {
            var container = SubLevelContainer.getContainer(mc.level);
            if (container != null && container.getSubLevel(s.getUUID("uuid")) instanceof ClientSubLevel csub && !csub.isRemoved()) {
                Pose3dc rp = csub.renderPose(partial);
                int bt = Math.floorMod(s.getInt("bowTurn"), 4);
                Vec3 localFwd = switch (bt) {
                    case 1 -> new Vec3(1, 0, 0); case 2 -> new Vec3(0, 0, 1);
                    case 3 -> new Vec3(-1, 0, 0); default -> new Vec3(0, 0, -1);
                };
                Vec3 fwd = rp.transformNormal(localFwd);
                return Math.atan2(fwd.x, -fwd.z);
            }
        }
        return s.getDouble("yaw");
    }

    /** Exact frame-interpolated Sable ClientSubLevel center for Bridge stern-top camera. */
    static Vec3 liveShipCenter(Minecraft mc, CompoundTag s, float partial) {
        if (mc.level != null && s.hasUUID("uuid")) {
            var container = SubLevelContainer.getContainer(mc.level);
            if (container != null && container.getSubLevel(s.getUUID("uuid")) instanceof ClientSubLevel csub && !csub.isRemoved()) {
                Pose3dc rp = csub.renderPose(partial);
                return rp.transformPosition(Vec3.atCenterOf(csub.getPlot().getCenterBlock()));
            }
        }
        return new Vec3(s.getDouble("px"), s.getDouble("py"), s.getDouble("pz"));
    }

    private static VertexConsumer renderSails(RenderLevelStageEvent e, Minecraft mc) {
        var ships = Wind.clientShips;
        if (ships == null || ships.isEmpty()) return null;

        long nowNanos = System.nanoTime();
        float dtSec = Mth.clamp((nowNanos - lastFrameNanos) / 1_000_000_000f, 0.001f, 0.1f);
        lastFrameNanos = nowNanos;
        float smooth = 1.0f - (float) Math.exp(-dtSec * 6.5f);

        var cam = e.getCamera().getPosition();
        var look = e.getCamera().getLookVector();
        var pose = e.getPoseStack();
        var bufferSource = mc.renderBuffers().bufferSource();
        var container = SubLevelContainer.getContainer(mc.level);
        long time = mc.level.getGameTime();
        float partial = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        double animTime = time + partial;
        double windForce = Wind.force(time);
        boolean crowded = ships.size() >= 7; // 2.14.0 Adaptive crowd LOD when 7+ ships are in view!
        double detailLimSq = crowded ? 52.0 * 52.0 : 70.0 * 70.0;
        double hiSegLimSq = crowded ? 28.0 * 28.0 : 46.0 * 46.0;
        double pennantLimSq = crowded ? 40.0 * 40.0 : 54.0 * 54.0;
        double starLimSq = crowded ? 44.0 * 44.0 : 68.0 * 68.0;

        VertexConsumer clothBuf = null, woodBuf = null;

        for (int i = 0; i < ships.size(); i++) {
            var s = ships.getCompound(i);
            if (s.getBoolean("wreck")) continue;
            int id = s.getInt("id");
            ListTag masts = s.contains("masts", 9) ? s.getList("masts", 10) : Wind.clientMasts.get(id);
            if (masts == null || masts.isEmpty()) continue;

            double sx = s.getDouble("x"), sy = s.getDouble("y"), sz = s.getDouble("z");
            double shipYaw = s.getDouble("yaw");
            int bowTurn = Math.floorMod(s.getInt("bowTurn"), 4);
            Pose3dc renderPose = null;
            if (container != null && s.hasUUID("uuid") && container.getSubLevel(s.getUUID("uuid")) instanceof ClientSubLevel csub && !csub.isRemoved()) {
                renderPose = csub.renderPose(partial);
                Vec3 helmWorld = renderPose.transformPosition(Vec3.atCenterOf(csub.getPlot().getCenterBlock()));
                sx = helmWorld.x; sy = helmWorld.y; sz = helmWorld.z;
            }

            double distSq = cam.distanceToSqr(sx, sy, sz);
            if (distSq > 155 * 155) continue;
            // Keep a conservative envelope for heel, spars, flutter and animated pennants.
            double reach=Math.max(42,s.getInt("length")+14);
            if(distSq>reach*reach && !e.getFrustum().isVisible(new net.minecraft.world.phys.AABB(
                sx-reach,sy-reach,sz-reach,sx+reach,sy+reach,sz+reach)))continue;
            double forward = (sx - cam.x) * look.x() + (sy - cam.y) * look.y() + (sz - cam.z) * look.z();
            if (forward < -(s.getInt("length") + 14)) continue;
            Quaternionf subRot = null;
            if (renderPose != null) {
                Quaterniondc ori = renderPose.orientation();
                subRot = SCRATCH_QUAT.set((float) ori.x(), (float) ori.y(), (float) ori.z(), (float) ori.w());
                Vec3 fwd = renderPose.transformNormal(LOCAL_FWD[bowTurn]);
                shipYaw = Math.atan2(fwd.x, -fwd.z);
            }
            boolean isMerchant = s.getInt("kind") == 2;
            boolean drawDetails = distSq <= detailLimSq;
            boolean drawPennants = isMerchant ? distSq <= (crowded ? 120 * 120 : 135 * 135) : distSq <= pennantLimSq;
            boolean starPattern = s.getBoolean("astralShip") && distSq <= starLimSq;
            int segs = distSq < hiSegLimSq ? 3 : drawDetails ? 2 : 1;

            int gear = s.getInt("gear");
            int rig = s.getInt("rig");
            double windAng = Wind.angle(time, s.getDouble("windBias"));
            double relWind = windAng - shipYaw;
            float targetYard = (float) Wind.yardTrim(rig, relWind);
            float targetDeploy = gear == 0 ? 0.14f : gear < 0 ? 0.42f : gear == 1 ? 0.48f : gear == 2 ? 0.76f : 1.0f;

            float initYaw = (float) shipYaw;
            float[] state = ANIM.computeIfAbsent(id, k -> new float[]{targetDeploy, targetYard, 0f, -100f, initYaw});
            state[0] = Mth.lerp(smooth, state[0], targetDeploy);
            state[1] = Mth.lerp(smooth, state[1], targetYard);
            state[4] = (float) shipYaw;
            if (time - state[3] >= 15 || state[2] == 0f) {
                state[2] = Float.intBitsToFloat(LevelRenderer.getLightColor(mc.level, BlockPos.containing(sx, sy + 6, sz)));
                state[3] = time;
            }
            float deploy = state[0];
            if (deploy <= 0.18f) {
                segs = 1;
                starPattern = false;
            }
            float yardYaw = state[1];
            int light = Float.floatToRawIntBits(state[2]);
            float belly = (float) ((gear < 0 ? -0.55 : 1.0) * deploy * (0.75 + 0.55 * windForce));

            if (clothBuf == null) clothBuf = bufferSource.getBuffer(RenderType.entityCutoutNoCull(CLOTH_TEX));
            if (drawDetails && woodBuf == null) woodBuf = bufferSource.getBuffer(RenderType.entityCutoutNoCull(WOOD_TEX));

            pose.pushPose();
            pose.translate(sx - cam.x, sy - cam.y, sz - cam.z);
            if (subRot != null) {
                pose.mulPose(subRot);
                if (bowTurn != 0) pose.mulPose(Axis.YP.rotation((float) (-bowTurn * Math.PI * 0.5)));
            } else {
                pose.mulPose(Axis.YP.rotation((float) (-shipYaw)));
            }

            for (int m = 0; m < masts.size(); m++) {
                var mt = masts.getCompound(m);
                float mx = mt.getFloat("x"), my = mt.getFloat("y"), mz = mt.getFloat("z");
                float w = mt.getFloat("w"), h = mt.getFloat("h");
                int shape = mt.getInt("shape");
                int colA = isMerchant ? 0xfffdf1d0 : mt.getInt("colA");
                int colB = isMerchant ? 0xffe69c1e : mt.getInt("colB");

                pose.pushPose();
                pose.translate(mx, my, mz);

                if (drawPennants) {
                    pose.pushPose();
                    pose.translate(0, h + 0.6f, 0);
                    pose.mulPose(Axis.YP.rotation((float) (-relWind)));
                    if (isMerchant) {
                        // 2.2.0 Unmistakable long double-band Golden Merchant Guild streamer visible from 135 blocks!
                        drawMerchantPennant(pose.last(), clothBuf, light, (float) animTime);
                    } else {
                        drawPennant(pose.last(), clothBuf, colB, light, (float) animTime);
                    }
                    pose.popPose();
                }

                pose.mulPose(Axis.YP.rotation(-yardYaw));
                if (shape == 0) {
                    pose.mulPose(Axis.YP.rotation((float) (Math.PI * 0.44)));
                    if (drawDetails) drawYard(pose.last(), woodBuf, w * 0.95f, h - 0.5f, light);
                    drawCurvedSail(pose.last(), clothBuf, w * 0.95f, h, deploy, belly * 1.15f, colA, colB, light, true, false, animTime, segs, starPattern);
                } else if (shape == 2) {
                    if (drawDetails) drawYard(pose.last(), woodBuf, w * 1.05f, h * 0.82f, light);
                    drawCurvedSail(pose.last(), clothBuf, w * 1.05f, h, deploy, belly, colA, colB, light, false, true, animTime, segs, starPattern);
                } else if (shape == 3) {
                    drawCurvedSail(pose.last(), clothBuf, w * 0.95f, h, deploy, belly * 0.95f, colA, colB, light, false, true, animTime, segs, starPattern);
                } else {
                    int tiers = (h >= 14f && segs >= 2) ? 2 : 1;
                    for (int t = 0; t < tiers; t++) {
                        float yLo = tiers == 1 ? 0f : (t == 0 ? 0f : h * 0.54f);
                        float th = tiers == 1 ? h : (t == 0 ? h * 0.48f : h * 0.44f);
                        float tw = tiers == 1 ? w : (t == 0 ? w : w * 0.78f);
                        pose.pushPose();
                        pose.translate(0, yLo, 0);
                        if (drawDetails) drawYard(pose.last(), woodBuf, tw + 0.4f, th, light);
                        drawCurvedSail(pose.last(), clothBuf, tw, th, deploy, belly, colA, colB, light, false, false, animTime + t * 13, segs, starPattern);
                        pose.popPose();
                    }
                }
                pose.popPose();
            }
            pose.popPose();
        }
        if (clothBuf != null) bufferSource.endBatch(RenderType.entityCutoutNoCull(CLOTH_TEX));
        return woodBuf; // Shared with renderGangplanks to eliminate redundant WOOD_TEX shader flush!
    }

    private static void drawYard(PoseStack.Pose pose, VertexConsumer vc, float halfW, float yTop, int light) {
        float t = 0.22f;
        quad(pose, vc, -halfW, yTop + t, -0.35f, halfW, yTop + t, -0.35f, halfW, yTop - t, -0.35f, -halfW, yTop - t, -0.35f, 0xffd0b088, light);
    }

    private static final float[] SIN_U = new float[8];
    private static final float[] SIN_V = new float[8];

    private static void drawCurvedSail(PoseStack.Pose pose, VertexConsumer vc, float halfW, float fullH,
                                       float deploy, float belly, int colA, int colB, int light,
                                       boolean battens, boolean triangular, double animTime, int segs, boolean starPattern) {
        // 2.4.1 Precompute sin tables & use crisp 5x5 star grid -> ~92% fewer Math.sin calls per frame!
        int cols = starPattern ? 5 : segs, rows = starPattern ? 5 : (deploy <= 0.18f ? 1 : Math.max(2, segs));
        float activeH = Math.max(0.8f, fullH * deploy);
        float yTop = fullH;
        float yBot = yTop - activeH;
        float flutter = (float) (Math.sin(animTime * 0.14) * 0.12 * deploy);
        float bellyScale = belly * 1.45f;
        for (int c = 0; c <= cols; c++) SIN_U[c] = (float) Math.sin((c / (float) cols) * Math.PI);
        for (int r = 0; r <= rows; r++) SIN_V[r] = (float) Math.sin((r / (float) rows) * Math.PI);
        int starCenter = cols / 2;

        for (int r = 0; r < rows; r++) {
            float v0 = r / (float) rows, v1 = (r + 1) / (float) rows;
            float y0 = Mth.lerp(v0, yTop, yBot);
            float y1 = Mth.lerp(v1, yTop, yBot);
            float w0 = triangular ? Mth.lerp(v0, halfW * 0.25f, halfW) : halfW * (0.92f + 0.08f * (1f - v0));
            float w1 = triangular ? Mth.lerp(v1, halfW * 0.25f, halfW) : halfW * (0.92f + 0.08f * (1f - v1));
            float sv0 = SIN_V[r] * bellyScale, sv1 = SIN_V[r + 1] * bellyScale;
            float fl0 = v0 > 0.7f ? flutter : 0f, fl1 = v1 > 0.7f ? flutter : 0f;
            for (int c = 0; c < cols; c++) {
                float u0 = c / (float) cols, u1 = (c + 1) / (float) cols;
                float x00 = Mth.lerp(u0, -w0, w0), x10 = Mth.lerp(u1, -w0, w0);
                float x01 = Mth.lerp(u0, -w1, w1), x11 = Mth.lerp(u1, -w1, w1);
                float su0 = SIN_U[c], su1 = SIN_U[c + 1];

                float z00 = -0.55f - (su0 * sv0 + fl0 * su0);
                float z10 = -0.55f - (su1 * sv0 + fl0 * su1);
                float z01 = -0.55f - (su0 * sv1 + fl1 * su0);
                float z11 = -0.55f - (su1 * sv1 + fl1 * su1);

                boolean stripe = battens ? (r == 1) : (cols >= 3 && (c == 0 || c == cols - 1));
                int sx = Math.abs(c - starCenter), sy = Math.abs(r - starCenter);
                boolean star = starPattern && (sx + sy <= 1 || (sx == 0 || sy == 0) && sx + sy <= 2);
                int col = stripe || star ? colB : colA;
                quad(pose, vc, x00, y0, z00, x10, y0, z10, x11, y1, z11, x01, y1, z01, col, light);
            }
        }
    }

    private static void drawPennant(PoseStack.Pose pose, VertexConsumer vc, int col, int light, float time) {
        float len = 3.2f, h = 0.55f;
        float wave1 = (float) Math.sin(time * 0.22) * 0.25f;
        float wave2 = (float) Math.sin(time * 0.22 - 1.4f) * 0.45f;
        quad(pose, vc, 0, h, 0, wave1, h * 0.7f, -len * 0.5f, wave1, -h * 0.3f, -len * 0.5f, 0, -h * 0.4f, 0, col, light);
        quad(pose, vc, wave1, h * 0.7f, -len * 0.5f, wave2, 0.1f, -len, wave2, -0.05f, -len, wave1, -h * 0.3f, -len * 0.5f, col, light);
    }

    /** 2.2.0 High-visibility long golden-amber & cream twin-tailed merchant guild streamer. */
    private static void drawMerchantPennant(PoseStack.Pose pose, VertexConsumer vc, int light, float time) {
        float len = 6.2f, h = 0.95f;
        float w1 = (float) Math.sin(time * 0.20) * 0.32f;
        float w2 = (float) Math.sin(time * 0.20 - 1.5f) * 0.62f;
        int gold = 0xffffc93c, cream = 0xfffff6d6;
        // Upper golden band
        quad(pose, vc, 0, h, 0, w1, h * 0.85f, -len * 0.5f, w1, 0.08f, -len * 0.5f, 0, 0.08f, 0, gold, light);
        quad(pose, vc, w1, h * 0.85f, -len * 0.5f, w2, 0.42f, -len, w2, 0.12f, -len, w1, 0.08f, -len * 0.5f, gold, light);
        // Lower cream band
        quad(pose, vc, 0, 0.08f, 0, w1, 0.08f, -len * 0.5f, w1, -h * 0.65f, -len * 0.5f, 0, -h * 0.75f, 0, cream, light);
        quad(pose, vc, w1, 0.08f, -len * 0.5f, w2, -0.10f, -len, w2, -0.45f, -len, w1, -h * 0.65f, -len * 0.5f, cream, light);
    }

    /**
     * 2.2.0 Renders realistic angled 3D wooden boarding gangplanks with cross-cleats, rope handrails,
     * and taut iron grappling chains spanning exact gunwale-to-gunwale boarding lanes!
     */
    private static void renderGangplanks(RenderLevelStageEvent e, Minecraft mc, VertexConsumer woodBuf) {
        var ships = Wind.clientShips;
        var source = mc.renderBuffers().bufferSource();
        if (ships == null || ships.isEmpty()) {
            if (woodBuf != null) source.endBatch(RenderType.entityCutoutNoCull(WOOD_TEX));
            return;
        }
        var cam = e.getCamera().getPosition();
        var stack = e.getPoseStack();

        for (int i = 0; i < ships.size(); i++) {
            var s = ships.getCompound(i);
            if (!s.contains("bridges", 9)) continue;
            var bridges = s.getList("bridges", 10);
            if (bridges.isEmpty()) continue;
            if (cam.distanceToSqr(s.getDouble("px"), s.getDouble("py"), s.getDouble("pz")) > 130 * 130) continue;
            if (woodBuf == null) woodBuf = source.getBuffer(RenderType.entityCutoutNoCull(WOOD_TEX));
            float[] animSt = ANIM.get(s.getInt("id"));
            int light = (animSt != null && animSt[2] != 0f)
                ? Float.floatToRawIntBits(animSt[2])
                : LevelRenderer.getLightColor(mc.level, BlockPos.containing(s.getDouble("px"), s.getDouble("py") + 2, s.getDouble("pz")));

            for (int bi = 0; bi < bridges.size(); bi++) {
                var pt = bridges.getCompound(bi);
                Vec3 p1 = new Vec3(pt.getDouble("x1"), pt.getDouble("y1"), pt.getDouble("z1"));
                Vec3 p2 = new Vec3(pt.getDouble("x2"), pt.getDouble("y2"), pt.getDouble("z2"));
                Vec3 dir = p2.subtract(p1);
                double len = dir.length();
                if (len < 0.8 || len > 32.0) continue;
                Vec3 fwd = dir.scale(1.0 / len);
                Vec3 side = new Vec3(-fwd.z, 0, fwd.x);
                if (side.lengthSqr() < 1e-4) side = new Vec3(1, 0, 0);
                else side = side.normalize();
                Vec3 up = side.cross(fwd).normalize();
                if (up.y < 0) up = up.scale(-1);

                stack.pushPose();
                stack.translate(p1.x - cam.x, p1.y - cam.y, p1.z - cam.z);
                var pose = stack.last();

                float hw = 0.92f;
                float thick = 0.16f;
                int plankTop = 0xff7b5434, plankSide = 0xff543720, cleatCol = 0xff9a6d45, ropeCol = 0xffc8ae7d, ironCol = 0xff3b4048;

                // Top & bottom continuous angled timber deck
                Vec3 aL = side.scale(-hw), aR = side.scale(hw);
                Vec3 bL = dir.add(aL), bR = dir.add(aR);
                Vec3 dn = up.scale(-thick);
                quad(pose, woodBuf, (float) aL.x, (float) aL.y, (float) aL.z, (float) aR.x, (float) aR.y, (float) aR.z,
                    (float) bR.x, (float) bR.y, (float) bR.z, (float) bL.x, (float) bL.y, (float) bL.z, plankTop, light);
                quad(pose, woodBuf, (float) (aL.x + dn.x), (float) (aL.y + dn.y), (float) (aL.z + dn.z),
                    (float) (bL.x + dn.x), (float) (bL.y + dn.y), (float) (bL.z + dn.z),
                    (float) (bR.x + dn.x), (float) (bR.y + dn.y), (float) (bR.z + dn.z),
                    (float) (aR.x + dn.x), (float) (aR.y + dn.y), (float) (aR.z + dn.z), plankSide, light);
                // Side beams
                quad(pose, woodBuf, (float) aL.x, (float) aL.y, (float) aL.z, (float) bL.x, (float) bL.y, (float) bL.z,
                    (float) (bL.x + dn.x), (float) (bL.y + dn.y), (float) (bL.z + dn.z),
                    (float) (aL.x + dn.x), (float) (aL.y + dn.y), (float) (aL.z + dn.z), plankSide, light);
                quad(pose, woodBuf, (float) aR.x, (float) aR.y, (float) aR.z,
                    (float) (aR.x + dn.x), (float) (aR.y + dn.y), (float) (aR.z + dn.z),
                    (float) (bR.x + dn.x), (float) (bR.y + dn.y), (float) (bR.z + dn.z),
                    (float) bR.x, (float) bR.y, (float) bR.z, plankSide, light);

                // Anti-slip wooden cross-cleats every 0.85 blocks + twin rope handrails & iron grappling chains!
                int cleats = Math.max(2, (int) Math.floor(len / 0.85));
                for (int c = 1; c < cleats; c++) {
                    double t = c / (double) cleats;
                    Vec3 c0 = dir.scale(t).add(up.scale(0.04));
                    Vec3 c1 = c0.add(fwd.scale(0.14));
                    Vec3 cl0 = c0.add(side.scale(-hw * 0.92)), cr0 = c0.add(side.scale(hw * 0.92));
                    Vec3 cl1 = c1.add(side.scale(-hw * 0.92)), cr1 = c1.add(side.scale(hw * 0.92));
                    quad(pose, woodBuf, (float) cl0.x, (float) cl0.y, (float) cl0.z, (float) cr0.x, (float) cr0.y, (float) cr0.z,
                        (float) cr1.x, (float) cr1.y, (float) cr1.z, (float) cl1.x, (float) cl1.y, (float) cl1.z, cleatCol, light);
                }
                for (float sgn : new float[]{-1f, 1f}) {
                    Vec3 sEdge = side.scale(sgn * (hw + 0.04));
                    Vec3 r1 = sEdge.add(up.scale(0.75)), r2 = dir.add(sEdge).add(up.scale(0.75));
                    Vec3 rLo = up.scale(-0.08);
                    // Side hemp rope handrail
                    quad(pose, woodBuf, (float) r1.x, (float) r1.y, (float) r1.z, (float) r2.x, (float) r2.y, (float) r2.z,
                        (float) (r2.x + rLo.x), (float) (r2.y + rLo.y), (float) (r2.z + rLo.z),
                        (float) (r1.x + rLo.x), (float) (r1.y + rLo.y), (float) (r1.z + rLo.z), ropeCol, light);
                    // Taut iron grappling chain & hook plates at both bulwark ends
                    Vec3 ch1 = sEdge.add(up.scale(0.28)), ch2 = dir.add(sEdge).add(up.scale(0.28));
                    quad(pose, woodBuf, (float) ch1.x, (float) ch1.y, (float) ch1.z, (float) ch2.x, (float) ch2.y, (float) ch2.z,
                        (float) (ch2.x + rLo.x), (float) (ch2.y + rLo.y), (float) (ch2.z + rLo.z),
                        (float) (ch1.x + rLo.x), (float) (ch1.y + rLo.y), (float) (ch1.z + rLo.z), ironCol, light);
                    // End stanchion posts
                    for (Vec3 base : new Vec3[]{sEdge, dir.add(sEdge)}) {
                        Vec3 postTop = base.add(up.scale(0.85));
                        Vec3 pf = fwd.scale(0.10);
                        quad(pose, woodBuf, (float) base.x, (float) base.y, (float) base.z,
                            (float) (base.x + pf.x), (float) (base.y + pf.y), (float) (base.z + pf.z),
                            (float) (postTop.x + pf.x), (float) (postTop.y + pf.y), (float) (postTop.z + pf.z),
                            (float) postTop.x, (float) postTop.y, (float) postTop.z, ironCol, light);
                    }
                }
                stack.popPose();
            }
        }
        if (woodBuf != null) source.endBatch(RenderType.entityCutoutNoCull(WOOD_TEX));
    }

    private static void quad(PoseStack.Pose pose, VertexConsumer vc,
                             float x0, float y0, float z0, float x1, float y1, float z1,
                             float x2, float y2, float z2, float x3, float y3, float z3,
                             int argb, int light) {
        Matrix4f m = pose.pose();
        int a = (argb >>> 24) & 0xff, r = (argb >>> 16) & 0xff, g = (argb >>> 8) & 0xff, b = argb & 0xff;
        if (a == 0) a = 255;
        vc.addVertex(m, x0, y0, z0).setColor(r, g, b, a).setUv(0, 0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
        vc.addVertex(m, x1, y1, z1).setColor(r, g, b, a).setUv(1, 0).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
        vc.addVertex(m, x2, y2, z2).setColor(r, g, b, a).setUv(1, 1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
        vc.addVertex(m, x3, y3, z3).setColor(r, g, b, a).setUv(0, 1).setOverlay(OverlayTexture.NO_OVERLAY).setLight(light).setNormal(pose, 0, 0, 1);
    }

    /** Renders 3D live cannonballs and luminous tapered trajectory ribbons for all active broadsides. */
    private static void renderShots(RenderLevelStageEvent e, Minecraft mc) {
        var shots = Gunnery.clientShots;
        if (shots == null || shots.isEmpty()) return;
        long now = mc.level.getGameTime();
        if (now - Gunnery.clientShotTick > 30) {
            Gunnery.clientShots = new ListTag();
            return;
        }
        float partial = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        double elapsed = Math.clamp((now - Gunnery.clientShotTick) + partial, 0.0, 4.0);
        var cam = e.getCamera().getPosition();
        var stack = e.getPoseStack();
        var source = mc.renderBuffers().bufferSource();
        var type = RenderType.debugFilledBox();
        var buf = source.getBuffer(type);

        stack.pushPose();
        boolean heavySalvo = shots.size() > 22; // 2.14.0 Adaptive cannonball ribbon LOD during big fleet broadsides!
        double haloLimSq = heavySalvo ? 55.0 * 55.0 : 76.0 * 76.0;
        for (int i = 0; i < shots.size(); i++) {
            var s = shots.getCompound(i);
            int shell = s.getInt("sh");
            int age = s.getInt("age");
            double sx = s.getDouble("x"), sy = s.getDouble("y"), sz = s.getDouble("z");
            double vx = s.getDouble("vx"), vy = s.getDouble("vy"), vz = s.getDouble("vz");

            // Frame-interpolated ballistic head position
            double hx = sx + vx * elapsed;
            double hy = sy + vy * elapsed - 0.5 * Gunnery.GRAVITY * elapsed * elapsed;
            double hz = sz + vz * elapsed;
            double shotDistSq = cam.distanceToSqr(hx, hy, hz);
            if (shotDistSq > 220 * 220) continue;

            // Shell-coded colors [r, g, b] for glowing tracer trail & core
            float cr, cg, cb;
            switch (shell) {
                case 1 -> { cr = 0.55f; cg = 0.88f; cb = 1.0f; }  // 链弹: 冷钢青弧
                case 2 -> { cr = 1.0f;  cg = 0.86f; cb = 0.45f; } // 霰弹: 金黄弹幕
                case 3 -> { cr = 1.0f;  cg = 0.36f; cb = 0.12f; } // 燃烧弹: 炽焰赤轨
                case 4 -> { cr = 1.0f;  cg = 0.58f; cb = 0.14f; } // 爆炸弹: 烈金爆轨
                default -> { cr = 0.96f; cg = 0.92f; cb = 0.80f; } // 实心弹: 银白硝烟尾迹
            }

            // 1. Cannonball 3D core at current ballistic head
            double rx = hx - cam.x, ry = hy - cam.y, rz = hz - cam.z;
            double core = shell == 4 ? 0.28 : 0.21;
            LevelRenderer.addChainedFilledBoxVertices(stack, buf,
                rx - core, ry - core, rz - core, rx + core, ry + core, rz + core,
                shell == 0 ? 0.18f : cr, shell == 0 ? 0.19f : cg, shell == 0 ? 0.22f : cb, 0.98f);
            // Hot glowing halo around head (culled at long range / heavy salvo for FPS)
            if (shotDistSq <= haloLimSq) {
                double halo = core + 0.11;
                LevelRenderer.addChainedFilledBoxVertices(stack, buf,
                    rx - halo, ry - halo, rz - halo, rx + halo, ry + halo, rz + halo,
                    cr, cg, cb, 0.45f);
            }

            // 2. Smooth parabolic trajectory ribbon trailing backward along the exact ballistic curve!
            int tailTicks = Math.min(10, Math.max(2, age + 2));
            boolean coarseTrail = heavySalvo || shotDistSq > 85.0 * 85.0;
            int samples = coarseTrail ? Math.min(5, Math.max(2, (tailTicks + 1) / 2)) : tailTicks * 2;
            double stepDt = coarseTrail ? 0.95 : 0.48;
            for (int k = 1; k <= samples; k++) {
                double bt = k * stepDt; // ticks backward along parabolic flight path
                double tx = hx - vx * bt;
                double ty = hy - (vy - Gunnery.GRAVITY * elapsed) * bt - 0.5 * Gunnery.GRAVITY * bt * bt;
                double tz = hz - vz * bt;
                float fade = 1.0f - (k / (float) (samples + 1));
                double w = 0.06 + 0.14 * fade;
                double px = tx - cam.x, py = ty - cam.y, pz = tz - cam.z;
                LevelRenderer.addChainedFilledBoxVertices(stack, buf,
                    px - w, py - w, pz - w, px + w, py + w, pz + w,
                    cr, cg, cb, fade * 0.62f);
            }
        }
        stack.popPose();
        source.endBatch(type);
    }

    /**
     * 2.15.17 Highlights all player-owned vessels:
     * - Always-on subtle golden-cyan masthead beacon + floating distance nameplate (visible through harbor clutter, hidden while aboard);
     * - Dramatic 30-second launch highlight (tall golden-cyan sky beacon pillar + pulsing waterline hull halo) right after launch!
     */
    private static void renderPlayerShipHighlights(RenderLevelStageEvent e, Minecraft mc) {
        if (mc.options.hideGui) return;
        var ships = Wind.clientShips;
        if (ships == null || ships.isEmpty()) return;
        long time = mc.level.getGameTime();
        float partial = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        double anim = time + partial;
        var cam = e.getCamera().getPosition();
        var stack = e.getPoseStack();
        var source = mc.renderBuffers().bufferSource();
        var boxType = RenderType.debugFilledBox();
        VertexConsumer boxBuf = null;

        record LabelSpec(Vec3 worldPos, String text, boolean launching, double dist) {}
        List<LabelSpec> labels = null;

        for (int i = 0; i < ships.size(); i++) {
            var s = ships.getCompound(i);
            if (!s.getBoolean("own") || s.getBoolean("wreck")) continue;
            Vec3 center = liveShipCenter(mc, s, partial);
            double distSq = cam.distanceToSqr(center);
            if (distSq > 300.0 * 300.0) continue;
            double dist = Math.sqrt(distSq);
            long launchUntil = s.getLong("launchHighlightUntil");
            boolean launching = launchUntil > time;
            double len = Math.max(10.0, s.getInt("length"));
            double wid = Math.max(5.0, s.getInt("width"));
            // Hide subtle normal beacon when player is already right aboard this ship
            boolean playerAboard = mc.player.distanceToSqr(center) < Math.pow(len * 0.52 + 4.5, 2);
            if (playerAboard && !launching) continue;

            // Compute masthead top height from cached mast specs if present
            int id = s.getInt("id");
            ListTag masts = s.contains("masts", 9) ? s.getList("masts", 10) : Wind.clientMasts.get(id);
            double mastTop = Math.max(8.0, len * 0.42 + 4.0);
            if (masts != null && !masts.isEmpty()) {
                double maxM = 6.0;
                for (int m = 0; m < masts.size(); m++) {
                    var mt = masts.getCompound(m);
                    maxM = Math.max(maxM, mt.getFloat("y") + mt.getFloat("h"));
                }
                mastTop = Math.min(34.0, maxM + 2.5);
            }

            if (boxBuf == null) {
                boxBuf = source.getBuffer(boxType);
                stack.pushPose();
            }

            double rx = center.x - cam.x, ry = center.y - cam.y, rz = center.z - cam.z;
            double bob = Math.sin(anim * 0.10 + id) * 0.45;
            double pulse = 0.65 + 0.35 * Math.sin(anim * 0.18 + id);

            if (launching) {
                float fade = Mth.clamp((float) (launchUntil - anim) / 60.0f, 0.2f, 1.0f);
                // 1. Tall unmistakable Golden-Cyan Sky Pillar (38 blocks) so newly launched ships (e.g. 北辰号) pop immediately!
                double beamH = mastTop + 26.0;
                double coreW = 0.34 + 0.10 * pulse;
                double outerW = 0.78 + 0.22 * pulse;
                LevelRenderer.addChainedFilledBoxVertices(stack, boxBuf,
                    rx - coreW, ry + 1.0, rz - coreW, rx + coreW, ry + beamH, rz + coreW,
                    1.0f, 0.90f, 0.42f, 0.58f * fade);
                LevelRenderer.addChainedFilledBoxVertices(stack, boxBuf,
                    rx - outerW, ry + 1.0, rz - outerW, rx + outerW, ry + beamH * 0.92, rz + outerW,
                    0.38f, 0.94f, 1.0f, 0.24f * fade);

                // 2. Pulsing waterline hull outline ring around the newly launched ship
                double shipYaw = liveShipYaw(mc, s, partial);
                double fwdX = Math.sin(shipYaw), fwdZ = -Math.cos(shipYaw);
                double rightX = Math.cos(shipYaw), rightZ = Math.sin(shipYaw);
                double hl = len * 0.54 + 1.2 + pulse * 0.6;
                double hw = wid * 0.56 + 1.2 + pulse * 0.6;
                double ringY = (IslandLayout.SEA_LEVEL + 1.15) - cam.y;
                int segs = 20;
                for (int k = 0; k < segs; k++) {
                    double ang = k * (Math.TAU / segs) + anim * 0.03;
                    double lx = Math.cos(ang) * hw, lz = Math.sin(ang) * hl;
                    double px = rx + rightX * lx + fwdX * lz;
                    double pz = rz + rightZ * lx + fwdZ * lz;
                    double dot = 0.26 + 0.08 * pulse;
                    boolean gold = (k & 1) == 0;
                    LevelRenderer.addChainedFilledBoxVertices(stack, boxBuf,
                        px - dot, ringY - 0.14, pz - dot, px + dot, ringY + 0.32, pz + dot,
                        gold ? 1.0f : 0.40f, gold ? 0.85f : 0.95f, gold ? 0.35f : 1.0f, 0.82f * fade);
                }
            } else {
                // Subtle always-on masthead guide light (8 blocks tall slim golden-cyan line + glowing diamond crystal)
                double beaconY = ry + mastTop + bob;
                double beamW = 0.13;
                LevelRenderer.addChainedFilledBoxVertices(stack, boxBuf,
                    rx - beamW, ry + mastTop - 1.5, rz - beamW, rx + beamW, ry + mastTop + 7.5, rz + beamW,
                    0.42f, 0.94f, 1.0f, 0.26f);
                double cSz = 0.42 + 0.08 * pulse;
                LevelRenderer.addChainedFilledBoxVertices(stack, boxBuf,
                    rx - cSz, beaconY - cSz, rz - cSz, rx + cSz, beaconY + cSz, rz + cSz,
                    1.0f, 0.88f, 0.40f, 0.82f);
                double hSz = cSz + 0.22;
                LevelRenderer.addChainedFilledBoxVertices(stack, boxBuf,
                    rx - hSz, beaconY - hSz, rz - hSz, rx + hSz, beaconY + hSz, rz + hSz,
                    0.40f, 0.94f, 1.0f, 0.32f);
            }

            if (labels == null) labels = new ArrayList<>();
            String shipName = s.getString("shipName");
            if (shipName.isEmpty()) shipName = "己方舰船";
            String labelTxt = (launching ? "★ 新下水 · " : "") + "⚓ " + shipName + " · " + (int) Math.round(dist) + "m";
            labels.add(new LabelSpec(center.add(0, mastTop + (launching ? 6.5 : 3.2) + bob, 0), labelTxt, launching, dist));
        }

        if (boxBuf != null) {
            stack.popPose();
            source.endBatch(boxType);
        }

        if (labels != null) {
            var font = mc.font;
            var camRot = e.getCamera().rotation();
            for (var lb : labels) {
                stack.pushPose();
                stack.translate(lb.worldPos.x - cam.x, lb.worldPos.y - cam.y, lb.worldPos.z - cam.z);
                stack.mulPose(camRot);
                float scale = (float) Mth.clamp(0.032 * Math.max(14.0, lb.dist) / 14.0, 0.032, 0.24);
                stack.scale(scale, -scale, scale);
                Matrix4f mat = stack.last().pose();
                int tw = font.width(lb.text);
                float x0 = -tw / 2.0f;
                int bgCol = lb.launching ? 0xCC1a2b3c : 0xA80b1d2a;
                int txtCol = lb.launching ? 0xFFFFE066 : 0xFF7AEFFF;
                font.drawInBatch(lb.text, x0, 0f, txtCol, false, mat, source,
                    net.minecraft.client.gui.Font.DisplayMode.SEE_THROUGH, bgCol, LightTexture.FULL_BRIGHT);
                stack.popPose();
            }
            source.endBatch();
        }
    }

    private static void renderOverlays(RenderLevelStageEvent e, Minecraft mc) {
        if (!(mc.screen instanceof Bridge bridge) || bridge.gun < 0) return;
        var cam = e.getCamera().getPosition();
        var stack = e.getPoseStack();
        var source = mc.renderBuffers().bufferSource();
        var type = RenderType.debugFilledBox();
        var buffer = source.getBuffer(type);
        Vec3 start = mc.player.getEyePosition();
        Vec3 look = mc.player.getLookAngle();
        Vec3 aim = start.add(look.scale(bridge.range));
        double hDist = Math.max(1.0, Math.hypot(aim.x - start.x, aim.z - start.z));
        double flight = Math.max(1.0, hDist / Gunnery.SPEED);
        Vec3 vel = aim.subtract(start).scale(1.0 / flight).add(0, flight * Gunnery.GRAVITY * 0.5, 0);

        stack.pushPose();
        Vec3 cur = start;
        for (int step = 0; step < 34; step++) {
            cur = cur.add(vel);
            vel = vel.add(0, -Gunnery.GRAVITY, 0);
            if (cur.y < 63.0) {
                double lx = cur.x - cam.x, ly = 64.1 - cam.y, lz = cur.z - cam.z;
                LevelRenderer.addChainedFilledBoxVertices(stack, buffer, lx - 1.1, ly, lz - 1.1, lx + 1.1, ly + 0.18, lz + 1.1, 1f, 0.35f, 0.25f, 0.75f);
                break;
            }
            if (step % 2 == 0) {
                double px = cur.x - cam.x, py = cur.y - cam.y, pz = cur.z - cam.z;
                LevelRenderer.addChainedFilledBoxVertices(stack, buffer, px - 0.14, py - 0.14, pz - 0.14, px + 0.14, py + 0.14, pz + 0.14, 1f, 0.85f, 0.3f, 0.65f);
            }
        }
        stack.popPose();
        source.endBatch(type);
    }
}
