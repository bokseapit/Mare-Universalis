package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustColorTransitionOptions;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundHurtAnimationPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 2.11.2 Multi-Stage 3D Construct + Live-Ribbon Volumetric Arcane VFX & Hurt-Feedback Engine.
 * Combines fullbright glowing 3D Display constructs (trailing golden qi shields, sky-splitting thunder pillars,
 * erupting glacier crowns, solar war-standards, prismarine maelstroms, spinning brass forge-gears,
 * blast bulkheads, astral obelisks, plunging celestial swords & mirage decoys) with timed multi-beat shockwaves
 * and unmistakable mystic impact hurt feedback.
 */
final class ArcanaVfx {
    private static final double TURN = 2 * Math.PI;
    private static final int MAX_CONSTRUCTS_PER_LEVEL = 128;
    private static final int MAX_WAVES_PER_LEVEL = 48;
    static final String VFX_TAG = "archipelago_vfx";

    private enum Motion {
        ORBIT,       // Orbits & gently rises around origin
        PLUNGE,      // Plunges vertically from sky into deck/ground with impact burst
        LINEAR,      // Streaks from origin to target (flying swords, qi whips, lances, bulkheads)
        ERUPT,       // Bursts upward out of ground/deck and holds before receding
        HELIX_RISE   // Accelerating double-helix ascending vortex pillar
    }

    private static final class Construct {
        final Entity entity;
        final Motion motion;
        final Vec3 origin;
        final Vec3 target;
        final long born;
        final int duration;
        final double radius;
        final double baseAngle;
        final double angularVel;
        final double riseTotal;
        final ParticleOptions trail;
        boolean impacted;

        Construct(Entity entity, Motion motion, Vec3 origin, Vec3 target, long born, int duration,
                  double radius, double baseAngle, double angularVel, double riseTotal, ParticleOptions trail) {
            this.entity = entity;
            this.motion = motion;
            this.origin = origin;
            this.target = target;
            this.born = born;
            this.duration = Math.max(4, duration);
            this.radius = radius;
            this.baseAngle = baseAngle;
            this.angularVel = angularVel;
            this.riseTotal = riseTotal;
            this.trail = trail;
        }
    }

    /** Lightweight delayed multi-beat shockwave so spells unfold in 2-3 choreographed visual beats. */
    private record Wave(Vec3 center, long fireAt, double radius, double yOffset, int rgbA, int rgbB,
                        ParticleOptions accent, boolean sonic) {}

    private static final Map<ServerLevel, List<Construct>> ACTIVE = new WeakHashMap<>();
    private static final Map<ServerLevel, List<Wave>> WAVES = new WeakHashMap<>();

    static int activeConstructCount(ServerLevel l) {
        var list = ACTIVE.get(l);
        return list == null ? 0 : list.size();
    }

    /** Advances and cleanly expires all transient 3D Display constructs & multi-beat waves every server tick. */
    static void tick(ServerLevel l) {
        tick(l, l.getGameTime());
    }

    static void tick(ServerLevel l, long now) {
        var waves = WAVES.get(l);
        if (waves != null && !waves.isEmpty()) {
            var wit = waves.iterator();
            while (wit.hasNext()) {
                Wave w = wit.next();
                if (now < w.fireAt) continue;
                wit.remove();
                emitWave(l, w);
            }
            if (waves.isEmpty()) WAVES.remove(l);
        }

        var list = ACTIVE.get(l);
        if (list == null || list.isEmpty()) return;
        var it = list.iterator();
        while (it.hasNext()) {
            Construct c = it.next();
            if (c.entity == null || c.entity.isRemoved() || now >= c.born + c.duration) {
                if (c.entity != null && !c.entity.isRemoved()) c.entity.discard();
                it.remove();
                continue;
            }
            long age = now - c.born;
            double t = Math.clamp(age / (double) c.duration, 0.0, 1.0);
            Vec3 pos;
            switch (c.motion) {
                case ORBIT -> {
                    double ang = c.baseAngle + age * c.angularVel;
                    double r = c.radius * (t > 0.80 ? (1.0 + (t - 0.80) * 1.9) : 1.0);
                    double y = c.origin.y + c.riseTotal * t + Math.sin(age * 0.35 + c.baseAngle) * 0.14;
                    pos = new Vec3(c.origin.x + Math.cos(ang) * r, y, c.origin.z + Math.sin(ang) * r);
                    c.entity.setPos(pos.x, pos.y, pos.z);
                    c.entity.setYRot((float) Math.toDegrees(-ang));
                }
                case HELIX_RISE -> {
                    double ang = c.baseAngle + age * c.angularVel * (1.0 + 0.55 * t);
                    double r = c.radius * (0.48 + 0.72 * t);
                    double y = c.origin.y + c.riseTotal * t;
                    pos = new Vec3(c.origin.x + Math.cos(ang) * r, y, c.origin.z + Math.sin(ang) * r);
                    c.entity.setPos(pos.x, pos.y, pos.z);
                    c.entity.setYRot((float) Math.toDegrees(-ang));
                }
                case PLUNGE -> {
                    double dropT = Math.min(1.0, t / 0.50);
                    double eased = dropT * dropT;
                    pos = c.origin.lerp(c.target, eased);
                    c.entity.setPos(pos.x, pos.y, pos.z);
                    if (dropT >= 1.0 && !c.impacted) {
                        c.impacted = true;
                        l.sendParticles(ParticleTypes.FLASH, c.target.x, c.target.y + 0.35, c.target.z, 1, 0, 0, 0, 0);
                        l.sendParticles(ParticleTypes.SWEEP_ATTACK, c.target.x, c.target.y + 0.4, c.target.z, 2, 0.25, 0.12, 0.25, 0);
                        l.sendParticles(ParticleTypes.END_ROD, c.target.x, c.target.y + 0.3, c.target.z, 8, 0.3, 0.3, 0.3, 0.12);
                    }
                }
                case LINEAR -> {
                    double eased = 1.0 - Math.pow(1.0 - t, 2.0);
                    pos = c.origin.lerp(c.target, eased);
                    c.entity.setPos(pos.x, pos.y, pos.z);
                }
                case ERUPT -> {
                    double riseT = Math.min(1.0, t / 0.24);
                    double sinkT = t > 0.76 ? (t - 0.76) / 0.24 : 0.0;
                    double frac = riseT - sinkT * 0.75;
                    pos = c.origin.lerp(c.target, Math.clamp(frac, 0.0, 1.0));
                    c.entity.setPos(pos.x, pos.y, pos.z);
                }
                default -> pos = c.entity.position();
            }
            // Emit continuous luminous ribbon trail every 2 ticks while the 3D construct is in motion
            if (c.trail != null && age > 0 && age % 2 == 0 && t < 0.90) {
                l.sendParticles(c.trail, pos.x, pos.y, pos.z, 2, 0.14, 0.14, 0.14, 0.02);
            }
        }
        if (list.isEmpty()) ACTIVE.remove(l);
    }

    private static void scheduleWave(ServerLevel l, Vec3 center, int delayTicks, double radius, double yOffset,
                                     int rgbA, int rgbB, ParticleOptions accent, boolean sonic) {
        var list = WAVES.computeIfAbsent(l, k -> new ArrayList<>());
        while (list.size() >= MAX_WAVES_PER_LEVEL) list.removeFirst();
        list.add(new Wave(center, l.getGameTime() + Math.max(1, delayTicks), radius, yOffset, rgbA, rgbB, accent, sonic));
    }

    private static void emitWave(ServerLevel l, Wave w) {
        if (!l.hasChunkAt(BlockPos.containing(w.center))) return;
        var gDust = grad(w.rgbA, w.rgbB, 1.65f);
        int segs = Math.clamp((int) Math.round(w.radius * 5.2), 18, 36);
        for (int i = 0; i < segs; i++) {
            double a = TURN * i / segs;
            Vec3 p = polar(w.center, w.radius, a, w.yOffset);
            point(l, gDust, p);
            if (i % 3 == 0 && w.accent != null) {
                l.sendParticles(w.accent, p.x, p.y + 0.15, p.z, 0, Math.cos(a) * 0.22, 0.12, Math.sin(a) * 0.22, 0.26);
            }
        }
        if (w.sonic) {
            l.sendParticles(ParticleTypes.SONIC_BOOM, w.center.x, w.center.y + Math.max(0.9, w.yOffset + 0.4), w.center.z, 1, 0, 0, 0, 0);
        }
    }

    /**
     * Broadcasts a genuine client-side red hurt flash & directional camera tilt to BOTH the victim (if player)
     * and all nearby observers. Used by Sparring (where vanilla damage is canceled) and Mystic strikes.
     */
    static void sendHurtAnimation(ServerLevel l, LivingEntity victim, Entity attacker) {
        if (l == null || victim == null || victim.isRemoved()) return;
        float hurtDir = 0f;
        if (attacker != null && attacker != victim) {
            double dx = attacker.getX() - victim.getX();
            double dz = attacker.getZ() - victim.getZ();
            if (dx * dx + dz * dz > 1.0e-5) {
                hurtDir = (float) (Math.toDegrees(Math.atan2(dz, dx)) - victim.getYRot());
            }
        }
        victim.hurtTime = 10;
        victim.hurtDuration = 10;
        l.getChunkSource().broadcastAndSend(victim, new ClientboundHurtAnimationPacket(victim.getId(), hurtDir));
    }

    /** Vivid arcane impact burst at the victim's body so mystic hits are unmistakably visible. */
    static void impactBurst(ServerLevel l, Vec3 pos, int rgbHex) {
        var gDust = grad(brighten(rgbHex), rgbHex, 1.55f);
        l.sendParticles(ParticleTypes.FLASH, pos.x, pos.y, pos.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.CRIT, pos.x, pos.y, pos.z, 10, 0.32, 0.35, 0.32, 0.14);
        l.sendParticles(ParticleTypes.END_ROD, pos.x, pos.y, pos.z, 6, 0.26, 0.28, 0.26, 0.10);
        for (int i = 0; i < 10; i++) {
            double a = TURN * i / 10.0;
            point(l, gDust, polar(pos, 0.72, a, (i % 2 == 0 ? 0.18 : -0.18)));
        }
    }

    /**
     * Canonical offensive Mystic damage helper:
     * 1) Clears vanilla i-frames right before hurt() so Mystic skills NEVER silently drop to 0 damage;
     * 2) Broadcasts ClientboundHurtAnimationPacket (camera tilt + red flash), DAMAGE_INDICATOR hearts,
     *    colored arcane impact burst, crisp hurt audio, directional jolt, and player HUD damage feedback!
     */
    static boolean mysticHurt(ServerLevel l, LivingEntity attacker, LivingEntity victim,
                              DamageSource src, float damage, int color) {
        if (l == null || victim == null || !victim.isAlive() || damage <= 0f) return false;
        float hpBefore = victim.getHealth() + victim.getAbsorptionAmount();
        if (!Monsters.dungeonGuard(victim)) victim.invulnerableTime = 0;
        boolean hit = victim.hurt(src, damage);
        if (!hit) return false;
        // Sparring handles its own tailored non-lethal feedback inside Sparring.hit()
        if (Sparring.busy(victim)) return true;

        sendHurtAnimation(l, victim, attacker);
        float lost = Math.max(0f, hpBefore - (victim.getHealth() + victim.getAbsorptionAmount()));
        Vec3 body = victim.getBoundingBox().getCenter();
        impactBurst(l, body, color);
        int hearts = Math.clamp((int) Math.ceil(Math.max(lost, damage * 0.45f) / 2.0f), 2, 10);
        l.sendParticles(ParticleTypes.DAMAGE_INDICATOR, body.x, body.y, body.z, hearts, 0.26, 0.30, 0.26, 0.12);

        if (victim instanceof ServerPlayer sp) {
            l.playSound(null, sp.blockPosition(), SoundEvents.PLAYER_HURT, SoundSource.PLAYERS, 1.15f, 0.96f);
            l.playSound(null, sp.blockPosition(), SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 0.85f, 0.82f);
            if (attacker != null && !sp.isPassenger()) {
                Vec3 push = sp.position().subtract(attacker.position()).multiply(1, 0, 1);
                if (push.lengthSqr() > 1.0e-4) {
                    Vec3 unit = push.normalize();
                    sp.push(unit.x * 0.24, 0.08, unit.z * 0.24);
                    sp.hurtMarked = true;
                }
            }
            if (!sp.isPassenger()) {
                int shown = Math.max(1, Math.round(lost));
                String cue = lost >= 0.4f
                    ? "§c✦ 受到秘仪打击  -" + shown + " 生命"
                    : "§e✦ 秘仪冲击（护盾抵挡）";
                sp.displayClientMessage(Component.literal(cue), true);
            }
        } else {
            l.playSound(null, victim.blockPosition(), SoundEvents.GENERIC_HURT, SoundSource.NEUTRAL, 0.85f, 1.02f);
        }
        return true;
    }

    /** Wide, weighty metallic cleave arc for Halberds, Battleaxes, Northern Great-Axes & Thunder Halberd! */
    static void heavyCleaveArc(ServerLevel l, Vec3 origin, Vec3 look, double radius, int mainRgb, int edgeRgb) {
        Vec3 dir = look.multiply(1, 0, 1);
        double facing = dir.lengthSqr() > 1.0e-5 ? Math.atan2(dir.z, dir.x) : 0.0;
        var bladeGrad = grad(edgeRgb, mainRgb, 1.55f);
        var coreDust = dust(brighten(edgeRgb), 1.10f);
        int steps = 22;
        for (int i = 0; i < steps; i++) {
            double frac = i / (double) (steps - 1);
            double ang = facing + Math.toRadians(-78 + 156 * frac);
            double y = 0.85 + 0.48 * Math.sin((frac - 0.5) * Math.PI) + 0.16 * Math.sin(frac * Math.PI);
            point(l, bladeGrad, polar(origin, radius, ang, y));
            if (i % 2 == 0) point(l, coreDust, polar(origin, radius * 0.80, ang, y - 0.08));
            if (i == 4 || i == 10 || i == 16) {
                Vec3 sw = polar(origin, radius * 0.78, ang, y);
                l.sendParticles(ParticleTypes.SWEEP_ATTACK, sw.x, sw.y, sw.z, 1, 0, 0, 0, 0);
            }
        }
        Vec3 front = polar(origin, radius * 0.72, facing, 1.0);
        l.sendParticles(ParticleTypes.SWEEP_ATTACK, front.x, front.y, front.z, 2, 0.55, 0.16, 0.55, 0);
        l.sendParticles(ParticleTypes.CRIT, front.x, front.y, front.z, 10, 0.65, 0.25, 0.65, 0.14);
    }

    private static ListTag floats(float... vals) {
        var list = new ListTag();
        for (float v : vals) list.add(FloatTag.valueOf(v));
        return list;
    }

    private static void registerConstruct(ServerLevel l, Construct c) {
        var list = ACTIVE.computeIfAbsent(l, k -> new ArrayList<>());
        while (list.size() >= MAX_CONSTRUCTS_PER_LEVEL) {
            var old = list.removeFirst();
            if (old.entity != null && !old.entity.isRemoved()) old.entity.discard();
        }
        list.add(c);
    }

    private static Display.BlockDisplay spawnBlockConstruct(ServerLevel l, Vec3 pos, BlockState state,
                                                            Vector3f scale, Quaternionf rot, int glowRgb) {
        if (!l.hasChunkAt(BlockPos.containing(pos))) return null;
        var disp = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, l);
        disp.setPos(pos.x, pos.y, pos.z);
        disp.noPhysics = true;
        var dTag = new CompoundTag();
        disp.saveWithoutId(dTag);
        dTag.put("block_state", NbtUtils.writeBlockState(state));
        var trans = new CompoundTag();
        trans.put("translation", floats(-0.5f * scale.x, -0.5f * scale.y, -0.5f * scale.z));
        trans.put("left_rotation", floats(rot.x, rot.y, rot.z, rot.w));
        trans.put("scale", floats(scale.x, scale.y, scale.z));
        trans.put("right_rotation", floats(0f, 0f, 0f, 1f));
        dTag.put("transformation", trans);
        var bright = new CompoundTag();
        bright.putInt("block", 15);
        bright.putInt("sky", 15);
        dTag.put("brightness", bright);
        dTag.putInt("glow_color_override", glowRgb & 0x00ffffff);
        dTag.putInt("teleport_duration", 2);
        disp.load(dTag);
        disp.addTag(VFX_TAG);
        disp.setGlowingTag(true);
        if (!l.addFreshEntity(disp)) return null;
        return disp;
    }

    private static Display.ItemDisplay spawnItemConstruct(ServerLevel l, Vec3 pos, ItemStack stack,
                                                          Vector3f scale, Quaternionf rot, int glowRgb) {
        if (!l.hasChunkAt(BlockPos.containing(pos))) return null;
        var disp = new Display.ItemDisplay(EntityType.ITEM_DISPLAY, l);
        disp.setPos(pos.x, pos.y, pos.z);
        disp.noPhysics = true;
        var dTag = new CompoundTag();
        disp.saveWithoutId(dTag);
        dTag.put("item", stack.save(l.registryAccess()));
        dTag.putString("item_display", "fixed");
        var trans = new CompoundTag();
        trans.put("translation", floats(0f, 0f, 0f));
        trans.put("left_rotation", floats(rot.x, rot.y, rot.z, rot.w));
        trans.put("scale", floats(scale.x, scale.y, scale.z));
        trans.put("right_rotation", floats(0f, 0f, 0f, 1f));
        dTag.put("transformation", trans);
        var bright = new CompoundTag();
        bright.putInt("block", 15);
        bright.putInt("sky", 15);
        dTag.put("brightness", bright);
        dTag.putInt("glow_color_override", glowRgb & 0x00ffffff);
        dTag.putInt("teleport_duration", 2);
        disp.load(dTag);
        disp.addTag(VFX_TAG);
        disp.setGlowingTag(true);
        if (!l.addFreshEntity(disp)) return null;
        return disp;
    }

    /** Harmless sky-splitting visual lightning bolt (never ignites wooden ships or destroys blocks). */
    static void lightningFlash(ServerLevel l, Vec3 pos) {
        if (!l.hasChunkAt(BlockPos.containing(pos))) return;
        LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(l);
        if (bolt != null) {
            bolt.moveTo(pos.x, pos.y, pos.z);
            bolt.setVisualOnly(true);
            l.addFreshEntity(bolt);
        }
    }

    private static BlockState crystalForColor(int rgb) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        if (r > 210 && g > 150 && b < 130) return Blocks.SHROOMLIGHT.defaultBlockState();
        if (b > 210 && r > 170) return Blocks.AMETHYST_CLUSTER.defaultBlockState();
        if (b > 200 && g > 200) return Blocks.SEA_LANTERN.defaultBlockState();
        if (g > 210) return Blocks.VERDANT_FROGLIGHT.defaultBlockState();
        return Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState();
    }

    // Local axes keep the silhouette readable from both the caster and target.
    static void signature(ServerLevel l, Vec3 at, Vec3 look, int path, boolean second, int color) {
        CompoundTag packet = null;
        for (var player : l.players()) {
            double d2 = player.distanceToSqr(at);
            if (d2 > 48 * 48) continue;
            if (d2 > 24 * 24) {
                signaturePoints(at, look, path, second, color, (particle, q) ->
                    l.sendParticles(player, particle, false, q.x, q.y, q.z, 1, 0, 0, 0, 0));
                continue;
            }
            if (packet == null) {
                packet = new CompoundTag();
                packet.putInt("signature", path); packet.putInt("color", color); packet.putBoolean("second", second);
                packet.putDouble("x", at.x); packet.putDouble("y", at.y); packet.putDouble("z", at.z);
                packet.putDouble("dx", look.x); packet.putDouble("dz", look.z);
            }
            new Bulletin(packet).open(player);
        }
        // Overhead luminous cast halo around the caster so every spell reads immediately at range
        var haloDust = grad(brighten(color), color, 1.45f);
        double haloR = second ? 1.65 : 1.30;
        for (int i = 0; i < 12; i++) {
            double a = TURN * i / 12.0;
            point(l, i % 3 == 0 ? ParticleTypes.END_ROD : haloDust, polar(at, haloR, a, 2.35));
        }
    }

    static void signaturePoints(Vec3 at, Vec3 look, int path, boolean second, int color,
                                java.util.function.BiConsumer<ParticleOptions, Vec3> emit) {
        Vec3 dir = look.multiply(1, 0, 1).normalize();
        if (dir.lengthSqr() < .01) dir = new Vec3(0, 0, 1);
        Vec3 side = new Vec3(-dir.z, 0, dir.x);
        int accentRgb = path == 2 ? 0x8ce2ff : path == 6 ? 0xff8642 : brighten(color);
        var main = grad(accentRgb, color, 1.45f);
        var light = dust(accentRgb, 1.05f);
        ParticleOptions spark = switch (path) {
            case 0, 4 -> ParticleTypes.FLAME;
            case 1 -> ParticleTypes.SNOWFLAKE;
            case 3 -> ParticleTypes.ELECTRIC_SPARK;
            case 5, 10 -> ParticleTypes.BUBBLE_POP;
            case 7 -> ParticleTypes.LAVA;
            case 8 -> ParticleTypes.CLOUD;
            default -> ParticleTypes.END_ROD;
        };
        double size = second ? 1.25 : 1.0;
        for (int line = 0; line < 3; line++) {
            for (int i = 0; i < 10; i++) {
                double t = i / 9., k = line - 1, a = t * 5 + k * 2.094;
                double x = k, y = 1, z = .7;
                switch (path) {
                    case 0 -> { x = k * 2.4 * t; y = .8 + 2 * t + .3 * Math.sin(9 * t); z = -.65 * t; }
                    case 1 -> { x = k * (.25 + t); z = .6 + 4 * t; y = .12 + ((i + line) % 2) * (1.7 - t); }
                    case 2 -> { x = .58 * Math.cos(a); y = 1.3 + .58 * Math.sin(a); z = .3 + 3 * t; }
                    case 3 -> { x = k * t * 1.35 + .14 * Math.sin(i * 4); y = 4 - 3.8 * t; z = 2 + .17 * Math.cos(i * 3); }
                    case 4 -> { x = 3 * t - 1.5 + k * .4; y = .3 + 1.6 * t + k * .45; z = 1 + Math.sin(t * Math.PI); }
                    case 5 -> { x = k * 1.15; y = .2 + 1.1 * (1 - Math.cos(t * 4)); z = 1.7 + 1.1 * Math.sin(t * 4); }
                    case 6 -> { x = k * (.65 - .4 * t) + .8 * t; y = 2.7 - 2.6 * t; z = .7 + 2 * t * t; }
                    case 7 -> { x = k * (.4 + .35 * t); y = .55 + t * 1.6; z = -.2 - .95 * t; }
                    case 8 -> { x = k * (.6 + 1.6 * Math.sin(t * 3)); y = .3 + 2.5 * t; z = .6 + 1.7 * t; }
                    case 9 -> { x = t * 3 - 1.5; y = 2.8 + .4 * Math.sin(7 * t + k); z = k + .55 * Math.cos(5 * t); }
                    case 10 -> { x = 1.5 * Math.sin(6 * t + k); y = 2.6 - 2.4 * t; z = 1.4 + .5 * k; }
                    default -> { x = k * (1.35 - t); y = 2.6 - t * 1.35; z = .3 + t * 2.7; }
                }
                Vec3 pos = at.add(dir.scale(z * size)).add(side.scale(x * size)).add(0, y * size, 0);
                emit.accept(i % 5 == 0 ? spark : (path == 2 && line == 1 || i % 4 == 0) ? light : main, pos);
            }
        }
    }

    private static Vector3f rgbVec(int rgb) {
        return new Vector3f((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f);
    }

    private static DustParticleOptions dust(int rgb, float scale) {
        return new DustParticleOptions(rgbVec(rgb), scale);
    }

    private static DustColorTransitionOptions grad(int fromRgb, int toRgb, float scale) {
        return new DustColorTransitionOptions(rgbVec(fromRgb), rgbVec(toRgb), scale);
    }

    private static int brighten(int rgb) {
        int r = Math.min(255, ((rgb >> 16) & 255) + 84);
        int g = Math.min(255, ((rgb >> 8) & 255) + 84);
        int b = Math.min(255, (rgb & 255) + 84);
        return (r << 16) | (g << 8) | b;
    }

    private static int deepen(int rgb) {
        int r = Math.max(0, ((rgb >> 16) & 255) - 55);
        int g = Math.max(0, ((rgb >> 8) & 255) - 55);
        int b = Math.max(0, (rgb & 255) - 55);
        return (r << 16) | (g << 8) | b;
    }

    private static void point(ServerLevel level, ParticleOptions particle, Vec3 pos) {
        level.sendParticles(particle, pos.x, pos.y, pos.z, 1, 0, 0, 0, 0);
    }

    private static Vec3 polar(Vec3 center, double radius, double angle, double height) {
        return center.add(radius * Math.cos(angle), height, radius * Math.sin(angle));
    }

    /** Grand concentric geometric sigil circle + center flash + 4–6 orbiting 3D glowing Rune Crystals with live trails! */
    static void runeCircle(ServerLevel l, Vec3 center, double radius, int starPoints, int rgbHex) {
        boolean elaborate = starPoints >= 8;
        int tips = elaborate ? 8 : 6;
        var mainDust = grad(brighten(rgbHex), rgbHex, 1.65f);
        var coreDust = dust(brighten(rgbHex), 1.25f);
        int rings = elaborate ? 36 : 28;
        for (int i = 0; i < rings; i++) {
            double angle = TURN * i / rings;
            point(l, mainDust, polar(center, radius, angle, 0.12));
            if (i % 2 == 0) {
                point(l, coreDust, polar(center, radius * 0.70, angle + 0.14, 0.22));
            }
        }
        int step = elaborate ? 3 : 2;
        for (int i = 0; i < tips; i++) {
            Vec3 a = polar(center, radius * 0.90, TURN * i / tips, 0.16);
            Vec3 b = polar(center, radius * 0.90, TURN * (i + step) / tips, 0.16);
            for (int k = 0; k <= 4; k++) {
                point(l, k == 0 ? coreDust : mainDust, a.lerp(b, k / 4.0));
            }
            l.sendParticles(ParticleTypes.END_ROD, a.x, a.y + 0.18, a.z, 0, 0, 0.28, 0, 0.22);
        }
        l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 0.4, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.ENCHANT, center.x, center.y + 0.65, center.z,
            20, radius * 0.42, 0.35, radius * 0.42, 0.65);
        l.sendParticles(ParticleTypes.END_ROD, center.x, center.y + 0.75, center.z,
            12, radius * 0.32, 0.35, radius * 0.32, 0.09);

        long now = l.getGameTime();
        BlockState crystal = crystalForColor(rgbHex);
        int motes = elaborate ? 6 : 4;
        ParticleOptions trail = grad(brighten(rgbHex), deepen(rgbHex), 1.05f);
        for (int i = 0; i < motes; i++) {
            double ang = TURN * i / motes;
            Vec3 start = polar(center, radius * 0.85, ang, 0.55);
            var q = new Quaternionf().rotateXYZ(0.6f, (float) ang, 0.6f);
            var disp = spawnBlockConstruct(l, start, crystal, new Vector3f(0.42f, 0.68f, 0.42f), q, rgbHex);
            if (disp != null) {
                registerConstruct(l, new Construct(disp, Motion.ORBIT, center.add(0, 0.55, 0), start,
                    now, 24, radius * 0.85, ang, 0.28, 1.55, trail));
            }
        }
        scheduleWave(l, center, 5, radius * 1.15, 0.25, brighten(rgbHex), rgbHex, ParticleTypes.END_ROD, false);
    }

    /** Stitched dual-color patchwork sigil + asymmetric orbiting 3D plundered relic shards. */
    static void patchworkCircle(ServerLevel l, Vec3 center, double radius, int colorA, int colorB, ParticleOptions accent) {
        var dustA = grad(colorA, colorB, 1.60f);
        var dustB = grad(colorB, colorA, 1.50f);
        int pts = 26;
        for (int i = 0; i < pts; i++) {
            double angle = TURN * i / pts;
            double jitter = (i % 3 == 0 ? 1.10 : 0.92);
            point(l, i % 2 == 0 ? dustA : dustB, polar(center, radius * jitter, angle, 0.14 + (i % 2) * 0.18));
        }
        for (int i = 0; i < 5; i++) {
            Vec3 a = polar(center, radius * 0.85, TURN * i / 5.0, 0.18);
            Vec3 b = polar(center, radius * 0.85, TURN * (i + 2) / 5.0, 0.18);
            point(l, i % 2 == 0 ? dustA : dustB, a);
            point(l, i % 2 == 0 ? dustB : dustA, a.lerp(b, 0.5));
        }
        l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 0.4, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(accent, center.x, center.y + 0.55, center.z, 18, radius * 0.42, 0.35, radius * 0.42, 0.10);

        long now = l.getGameTime();
        BlockState[] shards = {
            Blocks.GOLD_BLOCK.defaultBlockState(),
            Blocks.DARK_PRISMARINE.defaultBlockState(),
            Blocks.CRYING_OBSIDIAN.defaultBlockState(),
            Blocks.AMETHYST_BLOCK.defaultBlockState()
        };
        for (int i = 0; i < 4; i++) {
            double ang = TURN * i / 4.0;
            Vec3 p = polar(center, radius * 0.80, ang, 0.65);
            var q = new Quaternionf().rotateXYZ(0.75f, (float) ang, 0.4f);
            var disp = spawnBlockConstruct(l, p, shards[i], new Vector3f(0.44f, 0.44f, 0.44f), q, i % 2 == 0 ? colorA : colorB);
            if (disp != null) {
                registerConstruct(l, new Construct(disp, Motion.ORBIT, center.add(0, 0.65, 0), p,
                    now, 20, radius * 0.80, ang, -0.30, 1.15, i % 2 == 0 ? dustA : dustB));
            }
        }
    }

    /** Triple-braided starlight/arcane lance beam + giant streaking 3D Star-Spear + SONIC_BOOM impact burst! */
    static void beam(ServerLevel l, Vec3 from, Vec3 to, int rgbHex) {
        beams(l, from, List.of(to), rgbHex);
    }

    static void beams(ServerLevel l, Vec3 from, List<Vec3> endpoints, int rgbHex) {
        var mainGrad = grad(brighten(rgbHex), rgbHex, 1.65f);
        var altGrad = grad(0xffffff, deepen(rgbHex), 1.30f);
        int count = Math.min(3, endpoints.size());
        if (count == 0) return;
        int segments = Math.max(18, 52 / count);
        long now = l.getGameTime();
        for (Vec3 to : endpoints.subList(0, count)) {
            Vec3 dir = to.subtract(from);
            double len = dir.length();
            if (len < 0.05) continue;
            Vec3 unit = dir.scale(1.0 / len);
            Vec3 side = Math.abs(unit.y) > 0.92 ? new Vec3(1, 0, 0) : unit.cross(new Vec3(0, 1, 0)).normalize();
            Vec3 up = side.cross(unit).normalize();
            for (int i = 1; i <= segments; i++) {
                double t = i / (double) segments;
                Vec3 base = from.lerp(to, t);
                double theta = t * TURN * 3.5;
                double helixR = 0.30 * Math.sin(t * Math.PI);
                Vec3 spA = base.add(side.scale(Math.cos(theta) * helixR)).add(up.scale(Math.sin(theta) * helixR));
                Vec3 spB = base.add(side.scale(Math.cos(theta + Math.PI) * helixR)).add(up.scale(Math.sin(theta + Math.PI) * helixR));
                point(l, i % 2 == 0 ? ParticleTypes.END_ROD : altGrad, base);
                point(l, mainGrad, spA);
                if (i % 2 == 0) point(l, altGrad, spB);
            }
            float yaw = (float) Math.atan2(unit.x, unit.z);
            float pitch = (float) -Math.asin(Math.clamp(unit.y, -1.0, 1.0));
            var q = new Quaternionf().rotateY(yaw).rotateX(pitch);
            var lance = spawnBlockConstruct(l, from, Blocks.SEA_LANTERN.defaultBlockState(),
                new Vector3f(0.32f, 0.32f, 2.25f), q, rgbHex);
            if (lance != null) {
                registerConstruct(l, new Construct(lance, Motion.LINEAR, from, to, now, 11, 0, 0, 0, 0, ParticleTypes.END_ROD));
            }
            var halo = spawnBlockConstruct(l, from, Blocks.AMETHYST_BLOCK.defaultBlockState(),
                new Vector3f(0.62f, 0.62f, 0.32f), q, brighten(rgbHex));
            if (halo != null) {
                registerConstruct(l, new Construct(halo, Motion.LINEAR, from, to, now, 10, 0, 0, 0, 0, mainGrad));
            }
            l.sendParticles(ParticleTypes.SONIC_BOOM, to.x, to.y, to.z, 1, 0, 0, 0, 0);
            l.sendParticles(ParticleTypes.FLASH, to.x, to.y, to.z, 1, 0, 0, 0, 0);
            l.sendParticles(ParticleTypes.END_ROD, to.x, to.y, to.z, 16, 0.35, 0.35, 0.35, 0.18);
            l.sendParticles(ParticleTypes.FIREWORK, to.x, to.y, to.z, 12, 0.28, 0.28, 0.28, 0.14);
            scheduleWave(l, to.add(0, -0.4, 0), 3, 2.6, 0.4, brighten(rgbHex), rgbHex, ParticleTypes.END_ROD, false);
        }
    }

    /** 3-tier blazing crescent blade-qi wave + 5 giant 3D Glowing Swords slicing forward with live trails! */
    static void slashArc(ServerLevel l, Vec3 origin, Vec3 look, double radius, int rgbHex) {
        var mainGrad = grad(brighten(rgbHex), rgbHex, 1.80f);
        var edgeDust = dust(brighten(rgbHex), 1.35f);
        double facing = Math.atan2(look.z, look.x);
        int steps = 32;
        for (int i = 0; i < steps; i++) {
            double frac = i / (double) (steps - 1);
            double angle = facing + Math.toRadians(-82 + 164 * frac);
            double tiltY = 0.45 + 0.68 * Math.sin((frac - 0.5) * Math.PI) + 0.40 * Math.sin(frac * Math.PI);
            point(l, mainGrad, polar(origin, radius, angle, tiltY));
            point(l, i % 2 == 0 ? ParticleTypes.END_ROD : edgeDust, polar(origin, radius * 0.85, angle, tiltY * 0.90));
            if (i % 2 == 0) point(l, mainGrad, polar(origin, radius * 0.66, angle, tiltY * 0.72));
        }
        Vec3 front = polar(origin, Math.min(3.5, radius * 0.58), facing, 1.0);
        l.sendParticles(ParticleTypes.FLASH, front.x, front.y, front.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.SWEEP_ATTACK, front.x, front.y, front.z, 6, 1.05, 0.28, 1.05, 0);
        l.sendParticles(ParticleTypes.CRIT, front.x, front.y, front.z, 20, 0.95, 0.4, 0.95, 0.20);

        long now = l.getGameTime();
        double reach = Math.max(4.0, Math.min(radius * 1.1, 9.5));
        ItemStack swordStack = new ItemStack(((rgbHex >> 16) & 255) > 205 ? Items.GOLDEN_SWORD : Items.DIAMOND_SWORD);
        for (int s = -2; s <= 2; s++) {
            double ang = facing + Math.toRadians(s * 20.0);
            Vec3 start = polar(origin, 1.15, ang, 1.0 + s * 0.08);
            Vec3 end = polar(origin, reach, ang, 1.05 + s * 0.14);
            var q = new Quaternionf()
                .rotateY((float) (-ang + Math.PI * 0.5))
                .rotateX((float) (Math.PI * 0.5))
                .rotateZ((float) (-Math.PI * 0.25));
            var blade = spawnItemConstruct(l, start, swordStack, new Vector3f(2.45f, 2.45f, 1.55f), q, brighten(rgbHex));
            if (blade != null) {
                registerConstruct(l, new Construct(blade, Motion.LINEAR, start, end, now, 13, 0, 0, 0, 0, mainGrad));
            }
        }
        var waveQ = new Quaternionf().rotateY((float) (-facing + Math.PI * 0.5)).rotateZ(0.24f);
        BlockState glass = ((rgbHex >> 16) & 255) > 200
            ? Blocks.MAGENTA_STAINED_GLASS.defaultBlockState()
            : Blocks.CYAN_STAINED_GLASS.defaultBlockState();
        var wave = spawnBlockConstruct(l, polar(origin, 1.3, facing, 1.0), glass,
            new Vector3f(3.2f, 0.20f, 1.05f), waveQ, rgbHex);
        if (wave != null) {
            registerConstruct(l, new Construct(wave, Motion.LINEAR,
                polar(origin, 1.3, facing, 1.0), polar(origin, reach * 0.95, facing, 1.0), now, 13, 0, 0, 0, 0, ParticleTypes.END_ROD));
        }
        scheduleWave(l, polar(origin, reach * 0.55, facing, 0.2), 5, Math.min(4.2, radius * 0.65), 0.7, brighten(rgbHex), rgbHex, ParticleTypes.SWEEP_ATTACK, false);
    }

    /** Towering 5-block triple-helix cyclone + 8 ascending 3D Elemental Vortex Pillars with live trails & SONIC_BOOM! */
    static void vortex(ServerLevel l, Vec3 center, double radius, double height, int rgbHex) {
        vortex(l, center, radius, height, rgbHex, ParticleTypes.SOUL_FIRE_FLAME);
    }

    static void vortex(ServerLevel l, Vec3 center, double radius, double height, int rgbHex, ParticleOptions accent) {
        double hTotal = Math.max(4.4, height * 1.25);
        var mainGrad = grad(brighten(rgbHex), rgbHex, 1.70f);
        var coreDust = dust(brighten(rgbHex), 1.25f);
        int pts = 38;
        for (int i = 0; i < pts; i++) {
            double t = i / (double) (pts - 1);
            double sweep = TURN * 2.8 * t;
            double width = radius * (0.34 + 0.72 * t);
            double y = hTotal * t;
            point(l, mainGrad, polar(center, width, sweep, y));
            point(l, i % 2 == 0 ? accent : coreDust, polar(center, width, sweep + TURN / 3.0, y));
            if (i % 2 == 0) point(l, mainGrad, polar(center, width * 0.82, sweep + 2 * TURN / 3.0, y));
        }
        for (int i = 0; i < 20; i++) {
            double a = TURN * i / 20.0;
            Vec3 base = polar(center, radius * 0.92, a, 0.22);
            l.sendParticles(accent, base.x, base.y, base.z, 0, -Math.sin(a) * 0.28, 0.16, Math.cos(a) * 0.28, 0.34);
        }
        l.sendParticles(ParticleTypes.SONIC_BOOM, center.x, center.y + 1.1, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 0.8, center.z, 1, 0, 0, 0, 0);

        BlockState primaryBlock, secondaryBlock;
        ParticleOptions trailPart;
        if (accent == ParticleTypes.SPLASH || accent == ParticleTypes.BUBBLE_POP) {
            primaryBlock = Blocks.PRISMARINE.defaultBlockState();
            secondaryBlock = Blocks.SEA_LANTERN.defaultBlockState();
            trailPart = ParticleTypes.BUBBLE_POP;
        } else if (accent == ParticleTypes.FLAME) {
            primaryBlock = Blocks.CHISELED_SANDSTONE.defaultBlockState();
            secondaryBlock = Blocks.MAGMA_BLOCK.defaultBlockState();
            trailPart = ParticleTypes.FLAME;
        } else if (accent == ParticleTypes.CLOUD) {
            primaryBlock = Blocks.WHITE_STAINED_GLASS.defaultBlockState();
            secondaryBlock = Blocks.SEA_LANTERN.defaultBlockState();
            trailPart = ParticleTypes.CLOUD;
        } else {
            primaryBlock = Blocks.CRYING_OBSIDIAN.defaultBlockState();
            secondaryBlock = Blocks.AMETHYST_BLOCK.defaultBlockState();
            trailPart = ParticleTypes.DRAGON_BREATH;
        }
        long now = l.getGameTime();
        double orbitR = Math.clamp(radius * 0.58, 1.5, 4.2);
        for (int i = 0; i < 8; i++) {
            double ang = TURN * i / 8.0;
            double hOff = 0.25 + (i % 4) * 0.55;
            Vec3 p = polar(center, orbitR * 0.55, ang, hOff);
            var q = new Quaternionf().rotateXYZ(0.42f, (float) ang, 0.32f);
            var disp = spawnBlockConstruct(l, p, i % 2 == 0 ? primaryBlock : secondaryBlock,
                new Vector3f(0.56f, 1.35f, 0.56f), q, rgbHex);
            if (disp != null) {
                registerConstruct(l, new Construct(disp, Motion.HELIX_RISE, center.add(0, hOff, 0), p,
                    now, 28, orbitR, ang, 0.38, hTotal * 0.72, trailPart));
            }
        }
        scheduleWave(l, center, 4, radius * 0.85, 0.45, brighten(rgbHex), rgbHex, accent, false);
        scheduleWave(l, center, 10, radius * 1.12, 1.15, rgbHex, deepen(rgbHex), accent, false);
    }

    /** Multi-beat radial shockwave + SONIC_BOOM + towering culturally themed 3D constructs with live trails! */
    static void shockRing(ServerLevel l, Vec3 center, double radius, int rgbHex) {
        shockRing(l, center, radius, rgbHex, ParticleTypes.END_ROD);
    }

    static void shockRing(ServerLevel l, Vec3 center, double radius, int rgbHex, ParticleOptions accent) {
        var mainGrad = grad(brighten(rgbHex), rgbHex, 1.75f);
        var bright = dust(brighten(rgbHex), 1.30f);
        int segs = 34;
        for (int i = 0; i < segs; i++) {
            double angle = TURN * i / segs;
            point(l, mainGrad, polar(center, radius, angle, 0.22));
            if (i % 2 == 0) point(l, bright, polar(center, radius * 0.70, angle, 0.88));
            Vec3 start = polar(center, radius * 0.42, angle, 0.30);
            l.sendParticles(accent, start.x, start.y, start.z, 0,
                Math.cos(angle), 0.12, Math.sin(angle), Math.max(0.18, radius * 0.056));
        }
        l.sendParticles(ParticleTypes.SONIC_BOOM, center.x, center.y + 0.9, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 0.6, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(accent, center.x, center.y + 0.75, center.z, 18, 0.55, 0.6, 0.55, 0.14);

        long now = l.getGameTime();
        double ringR = Math.clamp(radius * 0.74, 1.9, 6.0);
        if (accent == ParticleTypes.SNOWFLAKE) {
            // Northern Frost: 10 towering jagged 3D Blue-Ice & Packed-Ice Glacier Spires erupting in a double crown!
            for (int i = 0; i < 10; i++) {
                double a = TURN * i / 10.0;
                double r = i % 2 == 0 ? ringR : ringR * 0.62;
                Vec3 underground = polar(center, r, a, -0.95);
                Vec3 erupted = polar(center, r, a, i % 2 == 0 ? 1.15 : 0.85);
                var q = new Quaternionf().rotateY((float) -a).rotateZ(-0.38f);
                var ice = spawnBlockConstruct(l, underground,
                    i % 2 == 0 ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState(),
                    new Vector3f(0.68f, 2.45f, 0.68f), q, rgbHex);
                if (ice != null) {
                    registerConstruct(l, new Construct(ice, Motion.ERUPT, underground, erupted, now, 28, 0, 0, 0, 0, ParticleTypes.SNOWFLAKE));
                }
            }
            scheduleWave(l, center, 4, radius * 0.85, 0.4, 0xd8f8ff, rgbHex, ParticleTypes.SNOWFLAKE, false);
            scheduleWave(l, center, 9, radius * 1.15, 0.7, rgbHex, 0x3b8dff, ParticleTypes.SNOWFLAKE, false);
        } else if (accent == ParticleTypes.FLAME) {
            // Southern Solar Aegis: central erupting Solar Pillar + 8 blazing orbiting 3D Golden Sun-Shields!
            var sunPillar = spawnBlockConstruct(l, center.add(0, -0.5, 0), Blocks.GLOWSTONE.defaultBlockState(),
                new Vector3f(0.68f, 3.6f, 0.68f), new Quaternionf(), 0xffd25a);
            if (sunPillar != null) {
                registerConstruct(l, new Construct(sunPillar, Motion.ERUPT,
                    center.add(0, -0.5, 0), center.add(0, 1.85, 0), now, 26, 0, 0, 0, 0, ParticleTypes.FLAME));
            }
            ItemStack shield = new ItemStack(Items.SHIELD);
            for (int i = 0; i < 8; i++) {
                double a = TURN * i / 8.0;
                Vec3 p = polar(center, 1.85, a, 1.05);
                var q = new Quaternionf().rotateY((float) (-a + Math.PI * 0.5));
                var disp = spawnItemConstruct(l, p, shield, new Vector3f(1.65f, 1.65f, 1.65f), q, 0xffd25a);
                if (disp != null) {
                    registerConstruct(l, new Construct(disp, Motion.ORBIT, center.add(0, 1.05, 0), p,
                        now, 28, 2.05, a, 0.30, 0.45, ParticleTypes.FLAME));
                }
            }
            l.sendParticles(ParticleTypes.LAVA, center.x, center.y + 0.9, center.z, 16, 1.0, 0.4, 1.0, 0.10);
            scheduleWave(l, center, 5, radius * 1.05, 0.5, 0xfff0a0, 0xff7b22, ParticleTypes.FLAME, false);
        } else if (accent == ParticleTypes.CLOUD) {
            // Windmill Gale: dense 1.21 Breeze GUST bursts + 8 fast-rising 3D Wind-Scythe Ribbons!
            l.sendParticles(ParticleTypes.GUST, center.x, center.y + 1.0, center.z, 6, 1.6, 0.5, 1.6, 0.0);
            l.sendParticles(ParticleTypes.GUST_EMITTER_SMALL, center.x, center.y + 1.1, center.z, 2, 0.8, 0.3, 0.8, 0.0);
            for (int i = 0; i < 8; i++) {
                double a = TURN * i / 8.0;
                Vec3 p = polar(center, ringR * 0.55, a, 0.85);
                var q = new Quaternionf().rotateY((float) -a).rotateX(0.45f);
                var disp = spawnBlockConstruct(l, p,
                    i % 2 == 0 ? Blocks.WHITE_STAINED_GLASS.defaultBlockState() : Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState(),
                    new Vector3f(1.85f, 0.20f, 0.65f), q, rgbHex);
                if (disp != null) {
                    registerConstruct(l, new Construct(disp, Motion.HELIX_RISE, center.add(0, 0.75, 0), p,
                        now, 22, ringR * 0.82, a, 0.48, 1.65, ParticleTypes.CLOUD));
                }
            }
            scheduleWave(l, center, 4, radius * 1.12, 0.65, 0xffffff, rgbHex, ParticleTypes.CLOUD, false);
        } else {
            // Astral / Mithril Array: 8 erupting 3D Amethyst & Sea-Lantern Obelisks + 4 plunging glowing Mithril Swords!
            for (int i = 0; i < 8; i++) {
                double a = TURN * i / 8.0;
                Vec3 low = polar(center, ringR * 0.85, a, -0.6);
                Vec3 high = polar(center, ringR * 0.85, a, 1.15);
                var q = new Quaternionf().rotateY((float) a).rotateX(0.18f);
                var ob = spawnBlockConstruct(l, low,
                    i % 2 == 0 ? Blocks.AMETHYST_BLOCK.defaultBlockState() : Blocks.SEA_LANTERN.defaultBlockState(),
                    new Vector3f(0.48f, 2.05f, 0.48f), q, rgbHex);
                if (ob != null) {
                    registerConstruct(l, new Construct(ob, Motion.ERUPT, low, high, now, 26, 0, 0, 0, 0, ParticleTypes.END_ROD));
                }
            }
            if (radius >= 4.0) {
                ItemStack mithrilSword = new ItemStack(Items.DIAMOND_SWORD);
                for (int i = 0; i < 4; i++) {
                    double a = TURN * (i + 0.5) / 4.0;
                    Vec3 ground = polar(center, ringR * 0.55, a, 0.9);
                    Vec3 sky = ground.add(0, 4.5, 0);
                    var q = new Quaternionf().rotateY((float) a).rotateZ((float) (-3.0 * Math.PI / 4.0));
                    var sw = spawnItemConstruct(l, sky, mithrilSword, new Vector3f(2.25f, 2.25f, 1.5f), q, brighten(rgbHex));
                    if (sw != null) {
                        registerConstruct(l, new Construct(sw, Motion.PLUNGE, sky, ground, now, 18, 0, 0, 0, 0, mainGrad));
                    }
                }
            }
            scheduleWave(l, center, 5, radius * 1.12, 0.45, brighten(rgbHex), rgbHex, accent, false);
        }
    }

    /** 8 Colossal 3D Glowing Celestial Swords materializing overhead and plunging straight down into deck/ground! */
    static void fallingBlades(ServerLevel l, Vec3 center, double radius, int rgbHex, boolean last) {
        var mainGrad = grad(brighten(rgbHex), rgbHex, 1.60f);
        var bright = dust(brighten(rgbHex), 1.25f);
        int blades = last ? 8 : 6;
        long now = l.getGameTime();
        ItemStack celestialSword = new ItemStack(Items.DIAMOND_SWORD);
        for (int i = 0; i < blades; i++) {
            double ang = TURN * (i + (last ? 0.5 : 0)) / blades;
            Vec3 base = polar(center, radius * (last ? 0.74 : 0.48), ang, 0.15);
            Vec3 sky = base.add(0, 5.4 + (i % 2) * 0.7, 0);
            var q = new Quaternionf().rotateY((float) ang).rotateZ((float) (-3.0 * Math.PI / 4.0));
            var swordDisp = spawnItemConstruct(l, sky, celestialSword,
                new Vector3f(2.65f, 2.65f, 1.75f), q, brighten(rgbHex));
            if (swordDisp != null) {
                registerConstruct(l, new Construct(swordDisp, Motion.PLUNGE, sky, base.add(0, 1.0, 0),
                    now, last ? 24 : 18, 0, 0, 0, 0, mainGrad));
            }
            for (int h = 0; h <= 5; h++) {
                point(l, h == 0 ? bright : mainGrad, base.add(0, 0.4 + h * 0.85, 0));
            }
            l.sendParticles(ParticleTypes.END_ROD, base.x, base.y + 4.4, base.z, 0, 0, -1.25, 0, 0.42);
            l.sendParticles(ParticleTypes.CRIT, base.x, base.y + 0.25, base.z, 8, 0.30, 0.18, 0.30, 0.12);
        }
        if (last) {
            l.sendParticles(ParticleTypes.SONIC_BOOM, center.x, center.y + 0.9, center.z, 1, 0, 0, 0, 0);
            l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 0.7, center.z, 1, 0, 0, 0, 0);
            shockRing(l, center, radius * 0.95, rgbHex, ParticleTypes.END_ROD);
        }
    }

    static void goldenWard(ServerLevel level,LivingEntity caster,int rank,int phase) {
        Vec3 at=caster.position();
        int r=Math.clamp(rank,1,3);
        var packet=new CompoundTag();
        packet.putBoolean("goldWard",true);
        packet.putDouble("x",at.x);
        packet.putDouble("y",at.y);
        packet.putDouble("z",at.z);
        packet.putFloat("heading",caster.getYRot());
        packet.putInt("rank",r);
        packet.putInt("phase",phase);
        packet.putLong("clock",level.getGameTime());
        packet.putBoolean("moving",caster.getDeltaMovement().horizontalDistanceSqr()>.012);
        for(var viewer:level.players()){
            if(viewer.distanceToSqr(at)<=46*46)new Bulletin(packet).open(viewer);
        }
        // Opening 3D golden qi constructs scaled dramatically by rank (T1 talismans -> T2 golden blades -> T3 blazing golden bell armor)
        if(phase==0 && (level.players().isEmpty() || level.hasNearbyAlivePlayer(at.x,at.y,at.z,46))){
            long now=level.getGameTime();
            int plates=r==1?3:r==2?5:6;
            double orbitR=1.15+r*0.24;
            BlockState matA=r>=3?Blocks.GLOWSTONE.defaultBlockState():Blocks.GOLD_BLOCK.defaultBlockState();
            BlockState matB=Blocks.YELLOW_STAINED_GLASS.defaultBlockState();
            ParticleOptions trail=r>=3?ParticleTypes.FLAME:ParticleTypes.ELECTRIC_SPARK;
            for(int i=0;i<plates;i++){
                double ang=TURN*i/plates;
                Vec3 start=polar(at,orbitR,ang,0.85);
                var q=new Quaternionf().rotateY((float)(-ang+Math.PI*0.5)).rotateX(r>=3?0.12f:0.22f);
                var disp=spawnBlockConstruct(level,start,i%2==0?matA:matB,
                    new Vector3f(r>=3?0.78f:0.54f,r>=3?1.85f:(r==2?1.40f:1.05f),0.16f),q,r>=3?0xffdf5a:0xffcc44);
                if(disp!=null){
                    registerConstruct(level,new Construct(disp,Motion.ORBIT,at.add(0,0.85,0),start,
                        now,r>=3?28:(r==2?22:16),orbitR,ang,0.28+r*0.05,0.45+r*0.18,trail));
                }
            }
            level.sendParticles(ParticleTypes.FLASH,at.x,at.y+1.1,at.z,1,0,0,0,0);
            if(r>=2){
                scheduleWave(level,at,4,2.2+r*0.7,0.35,0xfff8c8,0xffb828,r>=3?ParticleTypes.FLAME:ParticleTypes.ELECTRIC_SPARK,r>=3);
            }
        }
    }

    static void goldenScorchRetaliation(ServerLevel l,Vec3 defenderCenter,Vec3 attackerCenter){
        var blaze=grad(0xfff8c4,0xff6a14,1.55f);
        for(int i=0;i<=10;i++){
            Vec3 pt=defenderCenter.lerp(attackerCenter,i/10.0);
            point(l,i%2==0?blaze:ParticleTypes.FLAME,pt);
        }
        l.sendParticles(ParticleTypes.FLASH,attackerCenter.x,attackerCenter.y,attackerCenter.z,1,0,0,0,0);
        l.sendParticles(ParticleTypes.FLAME,attackerCenter.x,attackerCenter.y,attackerCenter.z,14,0.35,0.45,0.35,0.12);
        l.sendParticles(ParticleTypes.ELECTRIC_SPARK,attackerCenter.x,attackerCenter.y,attackerCenter.z,10,0.30,0.35,0.30,0.18);
        l.playSound(null,BlockPos.containing(attackerCenter),SoundEvents.BLAZE_SHOOT,SoundSource.PLAYERS,0.75f,1.35f);
    }

    static void goldenWardPoints(Vec3 at,float heading,int rank,int phase,long clock,boolean moving,
                                 java.util.function.BiConsumer<ParticleOptions,Vec3> emit) {
        int r=Math.clamp(rank,1,3);
        var bright=grad(0xfffce4,0xffd24d,r>=3?1.45f:1.30f);
        var gold=grad(0xffdc56,0xd47614,r>=3?1.22f:1.08f);
        var ember=grad(0xffb830,0xff4e12,1.25f);
        double yaw=Math.toRadians(heading)+Math.PI/2;
        if(phase>=0){
            double wave=phase/12.0;
            double radius=.62+wave*(1.85+.35*r);
            // Ground octagonal / Bagua golden seal expanding outward
            int sides=r==1?4:r==2?6:8;
            for(int side=0;side<sides;side++){
                double angle=yaw+TURN*side/sides+wave*0.35;
                double y=.14+Math.sin(wave*Math.PI)*.42;
                Vec3 tip=polar(at,radius,angle,y);
                Vec3 left=polar(at,radius*.66,angle-.28,y);
                Vec3 right=polar(at,radius*.66,angle+.28,y);
                goldStroke(emit,gold,left,tip,5);
                goldStroke(emit,bright,tip,right,5);
                emit.accept(r>=3&&side%2==0?ParticleTypes.FLAME:ParticleTypes.WAX_ON,tip);
            }
            // Ascending golden qi lotus / lightning ribbons
            int rays=r==1?2:r==2?4:6;
            for(int i=0;i<rays;i++){
                double angle=yaw+TURN*i/rays+wave*1.35;
                Vec3 low=polar(at,.42,angle,.22);
                Vec3 peak=polar(at,.90+wave*(.45+.12*r),angle,1.45+wave*(.85+.18*r));
                Vec3 fork=polar(at,.36,angle+.38,1.95+wave*(.85+.15*r));
                goldStroke(emit,bright,low,peak,9);
                goldStroke(emit,r>=3?ember:gold,peak,fork,4);
                emit.accept(r>=3&&i%2==0?ParticleTypes.END_ROD:ParticleTypes.ELECTRIC_SPARK,peak);
            }
            // Tier 3 blazing overhead halo burst
            if(r>=3){
                for(int k=0;k<12;k++){
                    double a=TURN*k/12.0+wave*1.2;
                    emit.accept(k%3==0?ParticleTypes.FLAME:bright,polar(at,0.72+wave*0.45,a,2.15+wave*0.35));
                }
            }
            return;
        }
        // Sustained Golden Light Armor: T1=3 light plates, T2=4 twin-ringed plates, T3=5 blazing lotus bell ribs + crown!
        double radius=.72+r*.13;
        double orbit=clock*(.10+.015*r);
        int plates=r==1?3:r==2?4:5;
        for(int plate=0;plate<plates;plate++){
            double angle=orbit+plate*TURN/plates;
            double y=.96+Math.sin(clock*.17+plate*TURN/plates)*.30;
            Vec3 top=polar(at,radius,angle,y+.42+.06*r);
            Vec3 edge=polar(at,radius*1.06,angle-.28,y);
            Vec3 heel=polar(at,radius,angle,y-.38-.05*r);
            goldStroke(emit,bright,top,edge,4);
            goldStroke(emit,r>=3?ember:gold,edge,heel,4);
            emit.accept(r>=3&&plate%2==0?ParticleTypes.FLAME:ParticleTypes.WAX_ON,heel);
            if(r>=2)emit.accept(ParticleTypes.ELECTRIC_SPARK,top);
        }
        if(r>=2){
            // Mid/High tier twin golden qi rings around waist and shoulders
            int segs=r>=3?10:8;
            for(int i=0;i<segs;i++){
                double a=-orbit*0.8+TURN*i/segs;
                emit.accept(i%2==0?bright:gold,polar(at,radius*0.92,a,0.32));
                if(r>=3)emit.accept(i%3==0?ParticleTypes.END_ROD:ember,polar(at,radius*0.78,a+0.3,2.08));
            }
        }
        if(moving){
            for(int side=-1;side<=1;side+=2){
                Vec3 tail=polar(at,.90,yaw+Math.PI+.46*side,.38);
                Vec3 tip=polar(at,1.55+.15*r,yaw+Math.PI+.22*side,.14);
                goldStroke(emit,r>=3?ember:gold,tail,tip,5);
                if(r>=2)emit.accept(r>=3?ParticleTypes.FLAME:ParticleTypes.ELECTRIC_SPARK,tip);
            }
        }
    }

    private static void goldStroke(java.util.function.BiConsumer<ParticleOptions,Vec3> emit,ParticleOptions particle,
                                   Vec3 from,Vec3 to,int samples){
        for(int i=0;i<samples;i++)emit.accept(particle,from.lerp(to,i/(samples-1.0)));
    }

    /**
     * Longhushan 《五雷正法 · 阳五雷掌心雷》:
     * Overhead glowing Taiji Thunder Seal + jagged multi-branch white-gold plasma lances + real sky-splitting
     * visual LightningBolts + towering 4.4-block 3D Celestial Thunder Pillars + SONIC_BOOM shockwaves!
     */
    static void fiveThundersArt(ServerLevel l, Vec3 fromPalm, Vec3 center, List<Vec3> targets, double radius, boolean followUp) {
        int yangGold = 0xfff08a;
        int yangWhite = 0xbef2ff;
        var thunderGrad = grad(0xffffff, yangGold, 1.75f);
        var cyanGrad = grad(yangWhite, 0x4fd2ff, 1.55f);
        long now = l.getGameTime();

        List<Vec3> points = new ArrayList<>();
        if (targets != null && !targets.isEmpty()) {
            for (int i = 0; i < Math.min(5, targets.size()); i++) points.add(targets.get(i));
        } else {
            for (int i = 0; i < 4; i++) {
                points.add(polar(center, Math.min(4.8, radius * 0.56), TURN * (i + (followUp ? 0.5 : 0)) / 4.0, 0.2));
            }
        }

        // Overhead glowing Taiji Thunder Array above the strike zone!
        Vec3 skySeal = center.add(0, 5.2, 0);
        for (int i = 0; i < 24; i++) {
            double a = TURN * i / 24.0;
            point(l, i % 2 == 0 ? thunderGrad : cyanGrad, polar(skySeal, 3.2, a, 0));
        }
        if (!followUp) {
            l.sendParticles(ParticleTypes.FLASH, fromPalm.x, fromPalm.y, fromPalm.z, 1, 0, 0, 0, 0);
            l.sendParticles(ParticleTypes.ELECTRIC_SPARK, fromPalm.x, fromPalm.y, fromPalm.z, 26, 0.42, 0.42, 0.42, 0.30);
        }

        for (int idx = 0; idx < points.size(); idx++) {
            Vec3 hit = points.get(idx);
            if (!followUp && fromPalm.distanceToSqr(hit) > 0.5) {
                Vec3 delta = hit.add(0, 1.0, 0).subtract(fromPalm);
                double len = delta.length();
                Vec3 unit = delta.scale(1.0 / len);
                int steps = Math.min(28, Math.max(10, (int) (len * 2.5)));
                for (int s = 1; s <= steps; s++) {
                    double t = s / (double) steps;
                    double jagX = (s < steps ? Math.sin(s * 2.7 + idx) * 0.34 : 0);
                    double jagY = (s < steps ? Math.cos(s * 3.1 + idx) * 0.28 : 0);
                    Vec3 pt = fromPalm.lerp(hit.add(0, 1.0, 0), t).add(jagX, jagY, -jagX * 0.7);
                    point(l, s % 2 == 0 ? cyanGrad : thunderGrad, pt);
                    if (s % 2 == 0) point(l, ParticleTypes.ELECTRIC_SPARK, pt);
                }
                float yaw = (float) Math.atan2(unit.x, unit.z);
                float pitch = (float) -Math.asin(Math.clamp(unit.y, -1.0, 1.0));
                var q = new Quaternionf().rotateY(yaw).rotateX(pitch);
                var boltLance = spawnBlockConstruct(l, fromPalm, Blocks.SEA_LANTERN.defaultBlockState(),
                    new Vector3f(0.32f, 0.32f, 2.55f), q, yangGold);
                if (boltLance != null) {
                    registerConstruct(l, new Construct(boltLance, Motion.LINEAR, fromPalm, hit.add(0, 1.0, 0),
                        now, 10, 0, 0, 0, 0, ParticleTypes.ELECTRIC_SPARK));
                }
            }

            // Real sky-splitting visual LightningBolt (100% visual-only, never burns wood!)
            if (idx < 4) lightningFlash(l, hit);

            // Towering 4.4-block 3D White-Gold Celestial Thunder Pillar (阳五雷光柱)
            var pillar = spawnBlockConstruct(l, hit.add(0, -0.4, 0),
                idx % 2 == 0 ? Blocks.SEA_LANTERN.defaultBlockState() : Blocks.GLOWSTONE.defaultBlockState(),
                new Vector3f(0.62f, 4.4f, 0.62f), new Quaternionf(), yangGold);
            if (pillar != null) {
                registerConstruct(l, new Construct(pillar, Motion.ERUPT,
                    hit.add(0, -0.4, 0), hit.add(0, 2.1, 0), now, 18, 0, 0, 0, 0, ParticleTypes.ELECTRIC_SPARK));
            }
            if (idx == 0) {
                l.sendParticles(ParticleTypes.SONIC_BOOM, hit.x, hit.y + 1.0, hit.z, 1, 0, 0, 0, 0);
            }
            l.sendParticles(ParticleTypes.FLASH, hit.x, hit.y + 0.9, hit.z, 1, 0, 0, 0, 0);
            l.sendParticles(ParticleTypes.ELECTRIC_SPARK, hit.x, hit.y + 1.1, hit.z, 28, 0.65, 1.05, 0.65, 0.36);
            l.sendParticles(ParticleTypes.FIREWORK, hit.x, hit.y + 1.2, hit.z, 14, 0.48, 0.72, 0.48, 0.16);
        }
        scheduleWave(l, center, 4, Math.min(6.2, radius * 0.72), 0.35, 0xffffff, yangGold, ParticleTypes.ELECTRIC_SPARK, false);
    }

    /** Industrial Foundry body-tempering aura: 6 interlocking 3D Copper/Gold/Iron Forge Gears + steam geysers! */
    static void forgeBodyAura(ServerLevel l, Vec3 center, double radius, int rgbHex) {
        var brass = grad(0xffe094, rgbHex, 1.60f);
        var molten = grad(0xffffff, 0xff7b22, 1.25f);
        int teeth = 24;
        for (int i = 0; i < teeth; i++) {
            double a = TURN * i / teeth;
            double rOuter = radius * (i % 2 == 0 ? 1.14 : 0.86);
            double rUpper = radius * (i % 2 == 0 ? 0.74 : 0.94);
            point(l, brass, polar(center, rOuter, a, 0.38));
            point(l, molten, polar(center, rUpper, a + 0.2, 1.35));
            if (i % 3 == 0) {
                Vec3 vent = polar(center, radius * 0.65, a, 1.0);
                l.sendParticles(ParticleTypes.CLOUD, vent.x, vent.y, vent.z, 0,
                    Math.cos(a) * 0.30, 0.34, Math.sin(a) * 0.30, 0.30);
            }
        }
        l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 1.1, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.GUST, center.x, center.y + 1.0, center.z, 3, 0.7, 0.4, 0.7, 0.0);
        l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, center.x, center.y + 1.1, center.z, 14, 0.6, 0.7, 0.6, 0.06);
        l.sendParticles(ParticleTypes.LAVA, center.x, center.y + 1.0, center.z, 14, 0.55, 0.55, 0.55, 0.10);
        l.sendParticles(ParticleTypes.FLAME, center.x, center.y + 0.9, center.z, 18, 0.55, 0.55, 0.55, 0.09);

        long now = l.getGameTime();
        for (int i = 0; i < 6; i++) {
            double a = TURN * i / 6.0;
            Vec3 p = polar(center, 1.55, a, 1.05);
            var q = new Quaternionf().rotateY((float) -a).rotateZ(0.78f);
            BlockState mat = i % 3 == 0 ? Blocks.COPPER_BLOCK.defaultBlockState()
                : i % 3 == 1 ? Blocks.GOLD_BLOCK.defaultBlockState()
                : Blocks.IRON_BLOCK.defaultBlockState();
            var gear = spawnBlockConstruct(l, p, mat, new Vector3f(0.78f, 0.78f, 0.24f), q, 0xff9438);
            if (gear != null) {
                registerConstruct(l, new Construct(gear, Motion.ORBIT, center.add(0, 1.05, 0), p,
                    now, 30, 1.55, a, i % 2 == 0 ? 0.34 : -0.34, 0.30, ParticleTypes.FLAME));
            }
        }
        scheduleWave(l, center, 5, radius * 1.1, 0.55, 0xffe094, rgbHex, ParticleTypes.CLOUD, false);
    }

    /** Industrial pressurized steam screen: 8 slamming 3D Iron/Copper Blast-Shield Bulkheads + GUST + SONIC_BOOM! */
    static void steamVentRing(ServerLevel l, Vec3 center, double radius, int rgbHex) {
        var brass = grad(0xffe094, rgbHex, 1.65f);
        int segs = 32;
        for (int i = 0; i < segs; i++) {
            double a = TURN * i / segs;
            point(l, brass, polar(center, radius, a, 0.48));
            Vec3 jet = polar(center, Math.min(2.4, radius * 0.35), a, 0.90);
            l.sendParticles(i % 2 == 0 ? ParticleTypes.CLOUD : ParticleTypes.CAMPFIRE_COSY_SMOKE,
                jet.x, jet.y, jet.z, 0, Math.cos(a), 0.14, Math.sin(a), Math.max(0.32, radius * 0.072));
        }
        l.sendParticles(ParticleTypes.SONIC_BOOM, center.x, center.y + 1.0, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.GUST, center.x, center.y + 1.0, center.z, 5, 1.4, 0.35, 1.4, 0.0);
        l.sendParticles(ParticleTypes.LAVA, center.x, center.y + 0.95, center.z, 16, 0.85, 0.4, 0.85, 0.10);

        long now = l.getGameTime();
        double endR = Math.clamp(radius * 0.82, 2.8, 6.0);
        for (int i = 0; i < 8; i++) {
            double a = TURN * i / 8.0;
            Vec3 start = polar(center, 1.15, a, 1.05);
            Vec3 end = polar(center, endR, a, 1.05);
            var q = new Quaternionf().rotateY((float) (-a + Math.PI * 0.5));
            var bulkhead = spawnBlockConstruct(l, start,
                i % 2 == 0 ? Blocks.IRON_BLOCK.defaultBlockState() : Blocks.COPPER_BLOCK.defaultBlockState(),
                new Vector3f(1.30f, 1.65f, 0.28f), q, 0xff9a44);
            if (bulkhead != null) {
                registerConstruct(l, new Construct(bulkhead, Motion.LINEAR, start, end, now, 17, 0, 0, 0, 0, ParticleTypes.CLOUD));
            }
        }
        scheduleWave(l, center, 5, radius * 1.05, 0.5, 0xffffff, rgbHex, ParticleTypes.CLOUD, false);
    }

    /** Soaring 4.2-block 3D Radiant War-Standard Pillar + Giant Floating Crest + Ascending Aura Ribbons! */
    static void rallyBanner(ServerLevel l, Vec3 center, double radius, int rgbHex, ParticleOptions accent) {
        var mainGrad = grad(brighten(rgbHex), rgbHex, 1.65f);
        var bright = dust(brighten(rgbHex), 1.25f);
        for (int h = 0; h < 16; h++) {
            double y = 0.25 + h * 0.42;
            double r = 0.55 + 0.22 * Math.sin(h * 0.7);
            double a = h * 0.85;
            point(l, bright, polar(center, r, a, y));
            point(l, mainGrad, polar(center, r, a + Math.PI, y));
        }
        int segs = 28;
        for (int i = 0; i < segs; i++) {
            double a = TURN * i / segs;
            point(l, i % 2 == 0 ? mainGrad : bright, polar(center, Math.min(radius, 6.4), a, 0.26));
        }
        l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 2.6, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(accent, center.x, center.y + 1.8, center.z, 24, 1.0, 1.6, 1.0, 0.10);
        l.sendParticles(ParticleTypes.FIREWORK, center.x, center.y + 3.4, center.z, 16, 0.55, 0.65, 0.55, 0.12);

        long now = l.getGameTime();
        BlockState pillarBlock = accent == ParticleTypes.SNOWFLAKE ? Blocks.BLUE_ICE.defaultBlockState()
            : accent == ParticleTypes.FLAME ? Blocks.GOLD_BLOCK.defaultBlockState()
            : Blocks.AMETHYST_BLOCK.defaultBlockState();
        var pillar = spawnBlockConstruct(l, center.add(0, -0.5, 0), pillarBlock,
            new Vector3f(0.48f, 3.85f, 0.48f), new Quaternionf(), rgbHex);
        if (pillar != null) {
            registerConstruct(l, new Construct(pillar, Motion.ERUPT,
                center.add(0, -0.5, 0), center.add(0, 1.95, 0), now, 34, 0, 0, 0, 0, accent));
        }
        ItemStack crestItem = new ItemStack(accent == ParticleTypes.SNOWFLAKE ? Items.TRIDENT : Items.GOLDEN_SWORD);
        var crestQ = new Quaternionf().rotateZ((float) (Math.PI * 0.25));
        var crest = spawnItemConstruct(l, center.add(0, 4.1, 0), crestItem,
            new Vector3f(2.65f, 2.65f, 1.85f), crestQ, brighten(rgbHex));
        if (crest != null) {
            registerConstruct(l, new Construct(crest, Motion.ORBIT, center.add(0, 4.1, 0), center.add(0, 4.1, 0),
                now, 34, 0.08, 0.0, 0.28, 0.45, ParticleTypes.END_ROD));
        }
        for (int i = 0; i < 4; i++) {
            double a = TURN * i / 4.0;
            Vec3 p = polar(center, 1.35, a, 0.6);
            var mote = spawnBlockConstruct(l, p, crystalForColor(rgbHex), new Vector3f(0.42f, 0.62f, 0.42f),
                new Quaternionf().rotateY((float) a), brighten(rgbHex));
            if (mote != null) {
                registerConstruct(l, new Construct(mote, Motion.HELIX_RISE, center.add(0, 0.5, 0), p,
                    now, 28, 1.55, a, 0.36, 3.2, mainGrad));
            }
        }
        scheduleWave(l, center, 5, Math.min(6.4, radius * 1.1), 0.35, brighten(rgbHex), rgbHex, accent, false);
    }

    /** 3D Mirage Decoy Afterimage Statue left at origin + 3 streaking spinning Blades trailing the dash! */
    static void shadowStep(ServerLevel l, Vec3 from, Vec3 to, int rgbHex, ParticleOptions accent) {
        var mainGrad = grad(brighten(rgbHex), rgbHex, 1.65f);
        l.sendParticles(ParticleTypes.FLASH, from.x, from.y + 1.0, from.z, 1, 0, 0, 0, 0);
        l.sendParticles(accent, from.x, from.y + 1.0, from.z, 20, 0.48, 0.72, 0.48, 0.09);
        int steps = 22;
        for (int i = 0; i <= steps; i++) {
            double t = i / (double) steps;
            Vec3 p = from.lerp(to, t).add(0, 0.95 + Math.sin(t * Math.PI) * 0.55, 0);
            point(l, mainGrad, p);
            if (i % 2 == 0) point(l, accent, p.add(0, -0.25, 0));
        }
        l.sendParticles(ParticleTypes.FLASH, to.x, to.y + 1.0, to.z, 1, 0, 0, 0, 0);
        l.sendParticles(accent, to.x, to.y + 1.0, to.z, 18, 0.45, 0.65, 0.45, 0.11);

        long now = l.getGameTime();
        BlockState decoyMat = accent == ParticleTypes.CLOUD ? Blocks.WHITE_STAINED_GLASS.defaultBlockState()
            : accent == ParticleTypes.SQUID_INK ? Blocks.CRYING_OBSIDIAN.defaultBlockState()
            : Blocks.CHISELED_SANDSTONE.defaultBlockState();
        var decoy = spawnBlockConstruct(l, from.add(0, 0.95, 0), decoyMat,
            new Vector3f(0.68f, 1.92f, 0.46f), new Quaternionf(), rgbHex);
        if (decoy != null) {
            registerConstruct(l, new Construct(decoy, Motion.ERUPT,
                from.add(0, 0.85, 0), from.add(0, 1.05, 0), now, 22, 0, 0, 0, 0, accent));
        }
        for (int k = -1; k <= 1; k++) {
            Vec3 off = new Vec3(k * 0.35, 1.0 + Math.abs(k) * 0.25, -k * 0.35);
            var blade = spawnItemConstruct(l, from.add(off), new ItemStack(Items.GOLDEN_SWORD),
                new Vector3f(2.05f, 2.05f, 1.5f), new Quaternionf().rotateX((float) (Math.PI * 0.5)), brighten(rgbHex));
            if (blade != null) {
                registerConstruct(l, new Construct(blade, Motion.LINEAR, from.add(off), to.add(off),
                    now, 12, 0, 0, 0, 0, mainGrad));
            }
        }
    }

    /** Purifying hydro-mirror lotus wave + 6 rising 3D Sea-Lantern & Cyan-Glass Water Mirrors + healing petals! */
    static void tideHealWave(ServerLevel l, Vec3 center, double radius, int rgbHex) {
        var aquaGrad = grad(0xe0ffff, rgbHex, 1.60f);
        var pearl = dust(brighten(rgbHex), 1.20f);
        int segs = 30;
        for (int i = 0; i < segs; i++) {
            double a = TURN * i / segs;
            point(l, aquaGrad, polar(center, Math.min(radius, 5.8), a, 0.28));
            if (i % 2 == 0) point(l, pearl, polar(center, Math.min(radius * 0.62, 3.6), a, 1.05));
        }
        l.sendParticles(ParticleTypes.FLASH, center.x, center.y + 0.9, center.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.SPLASH, center.x, center.y + 0.85, center.z, 30, 1.5, 0.65, 1.5, 0.16);
        l.sendParticles(ParticleTypes.BUBBLE_POP, center.x, center.y + 1.0, center.z, 20, 1.3, 0.7, 1.3, 0.08);
        l.sendParticles(ParticleTypes.GLOW, center.x, center.y + 1.25, center.z, 22, 1.2, 0.75, 1.2, 0.07);
        l.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, center.x, center.y + 1.1, center.z, 10, 0.9, 0.6, 0.9, 0.14);

        long now = l.getGameTime();
        for (int i = 0; i < 6; i++) {
            double a = TURN * i / 6.0;
            Vec3 p = polar(center, 1.85, a, 0.90);
            var q = new Quaternionf().rotateY((float) (-a + Math.PI * 0.5)).rotateX(0.24f);
            var mirror = spawnBlockConstruct(l, p,
                i % 2 == 0 ? Blocks.SEA_LANTERN.defaultBlockState() : Blocks.CYAN_STAINED_GLASS.defaultBlockState(),
                new Vector3f(0.95f, 1.45f, 0.20f), q, rgbHex);
            if (mirror != null) {
                registerConstruct(l, new Construct(mirror, Motion.ORBIT, center.add(0, 0.90, 0), p,
                    now, 28, 1.85, a, 0.28, 0.75, ParticleTypes.BUBBLE_POP));
            }
        }
        scheduleWave(l, center, 5, Math.min(6.2, radius * 1.1), 0.45, 0xe0ffff, rgbHex, ParticleTypes.GLOW, false);
    }

    /** Crisp visual tell when a Mystic passive activates in combat (parry heal, backstab, steam vent, mirage evade). */
    static void passivePulse(ServerLevel l, Vec3 pos, int rgbHex, ParticleOptions accent) {
        var d = grad(brighten(rgbHex), rgbHex, 1.40f);
        for (int i = 0; i < 12; i++) {
            double a = TURN * i / 12.0;
            point(l, d, polar(pos, 0.95, a, 0.95));
        }
        l.sendParticles(accent, pos.x, pos.y + 1.05, pos.z, 10, 0.40, 0.45, 0.40, 0.07);
    }

    static void castSound(ServerLevel l, BlockPos pos, SoundEvent primary, float pitchA, SoundEvent chime, float pitchB) {
        l.playSound(null, pos, primary, SoundSource.PLAYERS, 1.0f, pitchA);
        l.playSound(null, pos, chime, SoundSource.PLAYERS, 0.78f, pitchB);
    }
}
