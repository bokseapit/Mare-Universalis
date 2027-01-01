package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.*;
import net.minecraft.util.Mth;
import cn.archipelago.IslandLayout.HarborStyle;

/**
 * Global wind simulation, ship sail polar curves, and lightweight client sail-sync state.
 */
final class Wind {
    static final String[] COMPASS = {"北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风"};
    static final String[] SAIL_LABELS = {"倒帆", "收帆", "半帆", "巡航", "满帆"};

    // Client-side live snapshot of nearby ships for dynamic 3D sail & HUD rendering
    static volatile boolean clientAstralDiscovered;
    static volatile ListTag clientShips = new ListTag();
    static volatile long clientSeed = 0L;
    static volatile boolean hasClientSeed = false;
    static volatile long clientSyncTick = 0L;
    static volatile double clientWindOffset = 0.0;
    static final Map<Integer, ListTag> clientMasts = new HashMap<>();
    // Client-side live Spirit/Mana HUD bar state
    static volatile int clientSpirit = 0, clientSpiritMax = 0, clientSpiritOverload = 0;
    static volatile int clientReserveMax;
    static volatile float clientReserve;
    static volatile boolean clientMantle;
    static volatile int clientPath = -1, clientPathRank = 0;
    static volatile long clientCd1 = 0L, clientCd2 = 0L, clientSpiritTick = 0L;

    /** Global wind direction in radians (direction the wind blows TOWARD: 0 = -Z North, +PI/2 = +X East). */
    static double angle(long gameTime, double offset) {
        double raw = gameTime * 0.00016 + 0.65 * Math.sin(gameTime * 0.000037) + offset;
        return Math.atan2(Math.sin(raw), Math.cos(raw));
    }

    static double angle(long gameTime) {
        return angle(gameTime, 0.0);
    }

    /** Wind force multiplier in [0.62, 1.32]. */
    static double force(long gameTime) {
        return 0.96 + 0.26 * Math.sin(gameTime * 0.000091 + 1.1) + 0.10 * Math.cos(gameTime * 0.00023);
    }

    static String forceLabel(double f) {
        if (f < 0.78) return "微风";
        if (f < 1.02) return "轻风";
        if (f < 1.18) return "劲风";
        return "强风";
    }

    static String compass(double rad) {
        double deg = Math.toDegrees(rad);
        int idx = Math.floorMod((int) Math.round(deg / 45.0), 8);
        return COMPASS[idx];
    }

    /**
     * Rig aerodynamic class:
     * 0 = Western square rig (fastest downwind, slow upwind)
     * 1 = Fore-and-aft / Junk / Lateen / Crab-claw (best beam reach & strong upwind)
     * 2 = Steam paddle ironclad (nearly wind-independent)
     * 3 = Oars / dinghy / bare mast
     */
    static int rigClass(HarborStyle style, int type, int sailOpt) {
        if (type == 0 || (type < 6 && sailOpt == 4)) return 3;
        if (type < 6) return sailOpt == 3 ? 1 : 0;
        if (style == HarborStyle.FOUNDRY) return 2;
        if (style == HarborStyle.SAKURA || style == HarborStyle.SAFFRON
            || style == HarborStyle.LAGOON || style == HarborStyle.CORSAIR) return 1;
        return 0;
    }

    /**
     * Relative angle between ship heading and wind blowing direction:
     * cos = +1 => dead downwind (顺风); cos = 0 => beam reach (横风); cos = -1 => dead headwind (逆风).
     */
    static double polar(int rigClass, double relRad) {
        double c = Math.cos(relRad);
        return switch (rigClass) {
            case 0 -> { // Square rig
                if (c >= 0) yield 1.04 + 0.31 * c;
                yield Mth.clamp(1.04 + 0.66 * c, 0.38, 1.04);
            }
            case 1 -> { // Junk / Lateen / Claw fore-and-aft
                double beam = 1.0 - Math.abs(c);
                double base = 0.96 + 0.16 * c + 0.30 * beam;
                yield Mth.clamp(base, 0.76, 1.28);
            }
            case 2 -> 0.98 + 0.09 * c; // Steam paddle
            default -> 0.95;            // Oars / small craft
        };
    }

    static String pointOfSail(double relRad) {
        double c = Math.cos(relRad);
        if (c > 0.72) return "顺风";
        if (c > 0.25) return "侧顺风";
        if (c > -0.25) return "横风";
        if (c > -0.70) return "抢风";
        return "逆风";
    }

    /** Visual yardarm/sail rotation relative to ship centerline in radians. */
    static double yardTrim(int rigClass, double relRad) {
        double s = Math.sin(relRad);
        double max = rigClass == 1 ? 0.82 : 0.64;
        return Mth.clamp(s * max, -max, max);
    }

    private static final Map<ServerPlayer,Set<Integer>> SENT_MASTS=new WeakHashMap<>();
    private static final Map<ServerPlayer,ResourceKey<Level>> MAST_DIMENSIONS=new WeakHashMap<>();

    /** Periodically push compact nearby-ship pose + mast data to clients for live 3D dynamic sails & HUD. */
    static void writeAstralShip(CompoundTag state,Keel s){
        state.putBoolean("astralShip",s.tag.getBoolean("astralShip"));
        state.putBoolean("astralShieldReady",s.tag.getBoolean("astralShield"));
        state.putLong("astralCd",s.tag.getLong("astralCd"));
        state.putLong("astralMistCd",s.tag.getLong("astralMistCd"));
        state.putLong("astralJumpCd",s.tag.getLong("astralJumpCd"));
        state.putLong("astralMistUntil",s.tag.getLong("astralMistUntil"));
        state.putLong("astralDashUntil",s.tag.getLong("astralDashUntil"));
    }

    static void syncNearby(ServerLevel l, List<Keel> ships) {
        syncNearby(l,ships,false);
    }
    static void syncNearby(ServerLevel l,List<Keel> ships,boolean force) {
        long now = l.getGameTime();
        if ((!force && now % 10 != 0) || l.players().isEmpty()) return;
        var realms = Realms.get(l);
        for (var p : l.players()) {
            var list = new ListTag();
            if(!l.dimension().equals(MAST_DIMENSIONS.put(p,l.dimension())))SENT_MASTS.remove(p);
            var sent = SENT_MASTS.get(p);
            var visible=new HashSet<Integer>();
            for (var s : ships) {
                boolean isOwn = s.own(p);
                double syncRange = isOwn ? 320.0 : 240.0;
                if (s.position().distanceToSqr(p.position()) > syncRange * syncRange) continue;
                var st = new CompoundTag();
                st.putInt("id", s.id);
                writeAstralShip(st,s);
                st.putUUID("uuid", s.body.getUniqueId());
                st.putInt("bowTurn", s.tag.getInt("bowTurn"));
                var helm=s.world(net.minecraft.core.BlockPos.ZERO);
                st.putDouble("x", helm.x);
                st.putDouble("y", helm.y);
                st.putDouble("z", helm.z);
                st.putDouble("px", s.position().x);
                st.putDouble("py", s.position().y);
                st.putDouble("pz", s.position().z);
                st.putDouble("yaw", s.yaw());
                var nation = s.nation();
                st.putBoolean("own", isOwn);
                st.putLong("launchHighlightUntil", s.tag.getLong("launchHighlightUntil"));
                st.putInt("width", s.tag.getInt("width"));
                st.putBoolean("pirate", s.pirate());
                st.putBoolean("hostile", s.pirate() || (nation != null && realms.playerAtWar(p.getUUID(), nation)));
                st.putInt("gear", s.tag.getInt("sailGear"));
                st.putInt("rudder", s.tag.getInt("rudderAngle"));
                st.putBoolean("anchored", s.tag.getBoolean("anchored"));
                st.putBoolean("wreck", s.tag.getBoolean("wreck"));
                st.putInt("rig", s.tag.getInt("rigClass"));
                st.putInt("length", s.tag.getInt("length"));
                st.putInt("hp", s.percent());
                st.putInt("flood", s.tag.getInt("flood"));
                st.putInt("fire", s.tag.getInt("fire"));
                st.putInt("ammo", s.tag.getInt("ammo"));
                st.putInt("shell", s.tag.getInt("shell"));
                st.putInt("boarding", s.tag.getInt("boarding"));
                st.putInt("kind", s.tag.getInt("kind"));
                st.putString("shipName", s.name());
                if (s.own(p) && ("go".equals(s.tag.getString("mode")) || s.tag.getBoolean("fleetVoyage"))) {
                    st.putBoolean("hasDest", true);
                    st.putDouble("destX", s.tag.getDouble("x"));
                    st.putDouble("destZ", s.tag.getDouble("z"));
                }
                if ("trade".equals(s.tag.getString("mission"))) {
                    var next = Navigation.merchantNextPort(l,s);
                    if(next!=null)st.putString("nextPort",next.name());
                }
                if (s.tag.contains("boardBridgePts", 9)) {
                    st.put("bridges", s.tag.getList("boardBridgePts", 10).copy());
                }
                st.putDouble("windBias", s.windBias(l.getGameTime()));
                visible.add(s.id);
                if (sent==null || !sent.contains(s.id)) {
                    st.put("masts", s.tag.getList("masts", 10).copy());
                }
                list.add(st);
            }
            var b = new Bulletin("", "");
            SENT_MASTS.put(p,visible);
            b.data().putBoolean("sailSync", true);
            b.data().putBoolean("astralDiscovered",Campaign.astralDiscovered(p));
            b.data().put("ships", list);
            b.data().putLong("tick", now);
            b.data().putLong("worldSeed", l.getSeed());
            Arcana.writeHud(b.data(), l, p);
            b.open(p);
        }
    }

    static CompoundTag clientShip(int id) {
        var list = clientShips;
        for (int i = 0; i < list.size(); i++) {
            var c = list.getCompound(i);
            if (c.getInt("id") == id) return c;
        }
        return null;
    }
}
