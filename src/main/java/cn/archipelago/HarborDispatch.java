package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Coordinates harbor phases, berth reservations, and hull clearance. */
final class HarborDispatch {
    enum ControlLayer {
        MICRO_SAFETY(1, "微观避碰/战斗"),
        MACRO_TRAFFIC(2, "宏观港道调度"),
        NUMERICAL_WORLD(3, "数值世界航线");

        final int priority;
        final String label;
        ControlLayer(int priority, String label) { this.priority = priority; this.label = label; }
    }

    enum HarborPhase {
        OPEN_SEA,
        HOLDING_OUTER,
        INBOUND_GATE,
        APPROACHING_BERTH,
        BERTHED,
        DEPART_CLEAR;

        static HarborPhase of(String raw) {
            if (raw == null || raw.isEmpty()) return OPEN_SEA;
            try { return HarborPhase.valueOf(raw); } catch (IllegalArgumentException ex) { return OPEN_SEA; }
        }
    }

    enum YieldDecision {
        PROCEED,
        SLOW_PASS,
        YIELD,
        HARD_STOP
    }

    static final String TAG_PHASE = "harborPhase";
    static final String TAG_PORT = "harborPort";
    static final String TAG_LAYER = "ctrlLayer";
    static final String TAG_DEADLOCK = "deadlockTicks";
    static final String TAG_HOLD_SINCE = "holdSinceTick";
    static final String TAG_DEPART_PORT = "departPort";
    static final String TAG_DEPART_LX = "departLx";
    private static final int DEPARTURE_CLEARANCE = 40;

    static final String TAG_TRAFFIC_WAIT = "portTrafficWait";
    static final String TAG_LANE = "harborLane";
    static final String TAG_HOLD_X = "harborHoldX";
    static final String TAG_HOLD_Z = "harborHoldZ";
    static final String TAG_RETRY = "harborAdmissionRetry";
    static final String TAG_HOLD_RECHECK = "harborHoldRecheck";

    /** Seaward local-Z boundary where a port's pier basin ends and the fairway gate begins. */
    static int slipClearLz(WorldChart.Site port) {
        if (port == null) return 110;
        if (port.resource()) return 126;
        if (!port.capital()) return 96;
        return switch (port.style()) {
            case NEUTRAL, FOUNDRY -> 124;
            case ASTRAL -> 140;
            default -> 136;
        };
    }

    /** Seaward local-Z boundary where a departing ship is safely clear of all piers & inner berths. */
    static int fairwayClearLz(WorldChart.Site port) {
        if (port == null) return 155;
        if (port.resource()) return 160;
        if (!port.capital()) return 138;
        return switch (port.style()) {
            case NEUTRAL, FOUNDRY -> 186;
            case ASTRAL -> 196;
            default -> 192;
        };
    }

    /** Outer Staging Ring local-Z for waiting ships (strictly seaward of both berths and fairway gates!). */
    static int outerHoldLz(WorldChart.Site port) {
        return fairwayClearLz(port) + (port != null && port.capital() ? 48 : 38);
    }

    /** Control zone radius around port dock center managed by Layer 2 HarborDispatch. */
    static double controlRadius(WorldChart.Site port) {
        return port != null && port.capital() ? 310.0 : 225.0;
    }

    /** World coordinates of a port-local (lx, lz) point. */
    static Vec3 localToWorld(WorldChart.Site port, double lx, double lz) {
        int ix = Mth.floor(lx), iz = Mth.floor(lz);
        double fx = lx - ix, fz = lz - iz;
        double wx = port.x() + port.rotateX(ix, iz) + port.rotateX(1, 0) * fx + port.rotateX(0, 1) * fz;
        double wz = port.z() + port.rotateZ(ix, iz) + port.rotateZ(1, 0) * fx + port.rotateZ(0, 1) * fz;
        return new Vec3(wx, IslandLayout.SEA_LEVEL + 1.0, wz);
    }

    /** Unit horizontal vector pointing straight seaward (+lz) out of the given port. */
    static Vec3 seawardVector(WorldChart.Site port) {
        double sx = port.rotateX(0, 1), sz = port.rotateZ(0, 1);
        double len = Math.max(1e-4, Math.hypot(sx, sz));
        return new Vec3(sx / len, 0, sz / len);
    }

    /** Two-way fairway separation: West (starboard-inbound) Approach Gate. */
    static Vec3 inboundGate(WorldChart.Site port) {
        double lx = port.capital() ? -52.0 : -34.0;
        double lz = fairwayClearLz(port) + 12.0;
        return localToWorld(port, lx, lz);
    }

    /** Two-way fairway separation: East (starboard-outbound) Departure Gate. */
    static Vec3 outboundGate(WorldChart.Site port) {
        double lx = port.capital() ? 56.0 : 38.0;
        double lz = fairwayClearLz(port) + 26.0;
        return localToWorld(port, lx, lz);
    }

    static HarborPhase phaseOf(Keel ship) {
        return ship == null ? HarborPhase.OPEN_SEA : HarborPhase.of(ship.tag.getString(TAG_PHASE));
    }

    static void setPhase(Keel ship, HarborPhase phase, WorldChart.Site port) {
        var t = ship.tag;
        t.putString(TAG_PHASE, phase.name());
        if (port != null) t.putString(TAG_PORT, port.key());
        else if (phase == HarborPhase.OPEN_SEA) t.remove(TAG_PORT);
        if (phase != HarborPhase.HOLDING_OUTER) {
            t.remove(TAG_HOLD_SINCE);
            t.remove(TAG_HOLD_X);
            t.remove(TAG_HOLD_Z);
            t.remove(TAG_RETRY);
            t.remove(TAG_HOLD_RECHECK);
        }
        if (phase == HarborPhase.OPEN_SEA || phase == HarborPhase.BERTHED) t.remove(TAG_LANE);
        if (phase != HarborPhase.DEPART_CLEAR) {
            t.remove(TAG_DEPART_PORT);
            t.remove(TAG_DEPART_LX);
        }
    }

    static void setActiveLayer(Keel ship, ControlLayer layer) {
        if (ship != null && layer != null) ship.tag.putString(TAG_LAYER, layer.name());
    }

    static ControlLayer activeLayer(Keel ship) {
        if (ship == null) return ControlLayer.NUMERICAL_WORLD;
        String raw = ship.tag.getString(TAG_LAYER);
        if (raw.isEmpty()) return ControlLayer.NUMERICAL_WORLD;
        try { return ControlLayer.valueOf(raw); } catch (IllegalArgumentException ex) { return ControlLayer.NUMERICAL_WORLD; }
    }

    /**
     * Explicit Right-of-Way Priority Score (used by Layer 1 & Layer 2 to eliminate symmetric deadlocks!).
     * Higher score ALWAYS takes precedence over lower score; deterministic ship.id tie-breaker ensures strict total order.
     */
    static int rightOfWayScore(Keel ship, ServerLevel l) {
        if (ship == null) return 0;
        var t = ship.tag;
        int score = 0;
        if (t.hasUUID("owner")) {
            score += "helm".equals(t.getString("mode")) ? 1400 : 1150;
        }
        if (t.hasUUID("passengerId") || (!t.hasUUID("owner") && hasPlayerNearbyOnDeck(l, ship))) {
            score += 920;
        }
        var phase = phaseOf(ship);
        score += switch (phase) {
            case DEPART_CLEAR -> 680;       // Outbound ALWAYS clears harbor before inbound enters!
            case APPROACHING_BERTH -> 260;
            case INBOUND_GATE -> 160;
            case OPEN_SEA -> 120;
            case HOLDING_OUTER -> 50;
            case BERTHED -> 20;
        };
        if (t.getInt("boarding") > 0 || t.contains("tactic") || l.getGameTime() < t.getLong("engagedUntil")) {
            score += 460;
        }
        // Smaller, handier hulls clear bottlenecks faster on equal mission priority
        score += Math.max(0, 70 - Math.min(70, t.getInt("length")));
        return score;
    }

    /** Strict total-order comparator: returns true iff `a` has right-of-way over `b`. */
    static boolean hasRightOfWay(Keel a, Keel b, ServerLevel l) {
        if (a == null) return false;
        if (b == null) return true;
        int sa = rightOfWayScore(a, l);
        int sb = rightOfWayScore(b, l);
        if (sa != sb) return sa > sb;
        return a.id < b.id;
    }

    private static boolean hasPlayerNearbyOnDeck(ServerLevel l, Keel ship) {
        double rad = ship.tag.getInt("length") * 0.65 + 8.0;
        double r2 = rad * rad;
        var q = ship.position();
        for (var sp : l.players()) {
            if (sp.isAlive() && !sp.isSpectator() && sp.position().distanceToSqr(q) <= r2) return true;
        }
        return false;
    }

    /**
     * Initiates a priority 2-stage seaward harbor departure (used by early-departure passenger sails,
     * post-rest merchant departures, and any ship leaving a port basin!).
     */
    static void beginDeparture(Keel ship, WorldChart chart, WorldChart.Site fromPort) {
        if (ship == null) return;
        var q = ship.position();
        if (fromPort == null) fromPort = chart.nearestPort(q.x, q.z, 240.0);
        if (fromPort == null) {
            setPhase(ship, HarborPhase.OPEN_SEA, null);
            return;
        }
        int lx = fromPort.localX((int) Math.round(q.x - fromPort.x()), (int) Math.round(q.z - fromPort.z()));
        int lz = fromPort.localZ((int) Math.round(q.x - fromPort.x()), (int) Math.round(q.z - fromPort.z()));
        int clearLz = fairwayClearLz(fromPort);
        if (lz >= clearLz || Math.abs(lx) > (fromPort.capital() ? 190 : 125)) {
            setPhase(ship, HarborPhase.OPEN_SEA, null);
            return;
        }
        var t = ship.tag;
        Navigation.raiseAnchor(ship);
        t.remove("reservedBerth");
        t.remove("waitingBerth");
        t.remove("patrolRestUntil");
        t.remove("patrolBrakeUntil");
        t.remove("aiCourseYaw");
        t.remove("aiEscapeUntil");
        t.remove(TAG_DEADLOCK);
        setPhase(ship, HarborPhase.DEPART_CLEAR, fromPort);
        t.putString(TAG_DEPART_PORT, fromPort.key());
        t.putInt(TAG_DEPART_LX, lx);
        t.putDouble(TAG_LANE, chooseLane(ship, fromPort, true));
        Campaign.get(ship.level).setDirty();
    }

    /**
     * Layer 3 Spawn Congestion Gate: prevents ambient/numerical spawns from piling additional hulls
     * into an already busy harbor or directly inside the inner pier basin!
     */
    static boolean isPortCongestedForSpawn(ServerLevel l, WorldChart.Site port, List<Keel> ships) {
        if (port == null) return false;
        double rad = controlRadius(port);
        double r2 = rad * rad;
        int nearby = 0;
        for (var s : ships) {
            if (s.tag.getBoolean("wreck") || s.tag.getBoolean("expressDone")) continue;
            var q = s.position();
            double dx = q.x - port.dockX(), dz = q.z - port.landing();
            if (dx * dx + dz * dz <= r2) nearby++;
        }
        int cap = Math.max(2, Math.min(Navigation.portBerthCapacity(port), port.capital()
            ? (port.style() == IslandLayout.HarborStyle.NEUTRAL ? 6 : 4) : 3));
        return nearby >= cap;
    }

    /** Returns true if candidate spawn coordinate (x, z) lies inside a port's inner fairway or pier slips. */
    static boolean insideInnerBasin(WorldChart.Site port, double x, double z) {
        if (port == null) return false;
        int lx = port.localX((int) Math.round(x - port.x()), (int) Math.round(z - port.z()));
        int lz = port.localZ((int) Math.round(x - port.x()), (int) Math.round(z - port.z()));
        int halfX = port.capital() ? 175 : 115;
        return Math.abs(lx) <= halfX && lz >= -20 && lz < fairwayClearLz(port) - 6;
    }

    /** A fairway admits one direction at a time. Ships following the same direction can keep their spacing. */
    private static final class PortTraffic {
        final WorldChart.Site port;
        final List<Keel> departing = new ArrayList<>();
        final List<Keel> inbound = new ArrayList<>();
        final List<Keel> holding = new ArrayList<>();
        final List<Keel> playerInbound = new ArrayList<>();
        boolean manualInFairway;

        PortTraffic(WorldChart.Site port) { this.port = port; }
    }

    private static int localX(WorldChart.Site port,Vec3 pos){
        return port.localX(Mth.floor(pos.x-port.x()),Mth.floor(pos.z-port.z()));
    }

    private static int localZ(WorldChart.Site port,Vec3 pos){
        return port.localZ(Mth.floor(pos.x-port.x()),Mth.floor(pos.z-port.z()));
    }

    private static double chooseLane(Keel ship,WorldChart.Site port,boolean outbound){
        int clear=fairwayClearLz(port);
        double preferred=outbound?(port.capital()?56:38):(port.capital()?-52:-34);
        double current=localX(port,ship.position());
        boolean hasBerth=!outbound && ship.tag.contains("berthX");
        double berthLx=hasBerth?localX(port,new Vec3(ship.tag.getDouble("berthX"),ship.position().y,ship.tag.getDouble("berthZ"))):preferred;
        double best=preferred,bestCost=Double.POSITIVE_INFINITY;
        Vec3 sea=seawardVector(port);
        double yaw=Math.atan2(sea.x,-sea.z);
        for(double x:new double[]{preferred,current,berthLx,0,-preferred,preferred*.5,-preferred*.5,preferred*1.5,-preferred*1.5}){
            if(Math.abs(x)>(port.capital()?168:105))continue;
            var entry=localToWorld(port,x,clear-18);
            if(Navigation.blockedAlong(ship,entry,yaw,40))continue;
            double cost=Math.abs(current-x)+.65*Math.abs(preferred-x)+(hasBerth?.55*Math.abs(berthLx-x):0);
            if(cost<bestCost){best=x;bestCost=cost;}
        }
        return best;
    }

    static void hold(Keel ship,WorldChart.Site port,long now){
        var t=ship.tag;
        t.remove("reservedBerth");
        t.putBoolean("waitingBerth",true);
        setPhase(ship,HarborPhase.HOLDING_OUTER,port);
        if(!t.contains(TAG_HOLD_SINCE))t.putLong(TAG_HOLD_SINCE,now);
    }

    static Vec3 holdingPoint(Keel ship,WorldChart.Site port){
        var t=ship.tag;
        if(t.contains(TAG_HOLD_X))return new Vec3(t.getDouble(TAG_HOLD_X),ship.position().y,t.getDouble(TAG_HOLD_Z));
        var l=ship.level;
        long now=l.getGameTime();
        if(now<t.getLong(TAG_HOLD_RECHECK))return ship.position();
        t.putLong(TAG_HOLD_RECHECK,now+24);
        var chart=WorldChart.of(l.getSeed());
        int depth=Math.max(2,t.getInt("seaDepth"));
        double radius=Math.max(10,Math.hypot(t.getInt("length"),t.getInt("width"))*.5+3);
        int side=localX(port,ship.position())<0?-1:1;
        int spacing=port.capital()?38:34;
        int outside=port.capital()?88:74;
        for(int i=0;i<12;i++){
            int bank=i<6?side:-side;
            int row=i%6;
            // Never put waiting hulls on the centerline or beyond the end of a departure lane.
            var point=localToWorld(port,bank*(outside+(row%2)*spacing),
                outerHoldLz(port)+(row/2)*spacing+(row%2)*12);
            if(!Navigation.openSeaClear(l,chart,point.x,point.z,depth,radius)
                    || Navigation.berthSpotOccupied(l,ship.id,point.x,point.z,radius+7))continue;
            boolean reserved=false;
            for(var other:Keel.all(l)){
                if(other.id==ship.id || !other.tag.contains(TAG_HOLD_X))continue;
                double minSpacing=radius+Math.hypot(other.tag.getInt("length"),other.tag.getInt("width"))*.5+7;
                if(Math.hypot(point.x-other.tag.getDouble(TAG_HOLD_X),point.z-other.tag.getDouble(TAG_HOLD_Z))<minSpacing){
                    reserved=true;
                    break;
                }
            }
            if(reserved)continue;
            t.putDouble(TAG_HOLD_X,point.x);
            t.putDouble(TAG_HOLD_Z,point.z);
            return point;
        }
        return ship.position();
    }

    static void coordinate(ServerLevel l,WorldChart chart,List<Keel> ships,long now){
        if(ships.isEmpty())return;
        Map<String,PortTraffic> traffic=new HashMap<>();
        Map<Integer,Keel> byId=new HashMap<>();
        for(var ship:ships)byId.put(ship.id,ship);
        for(var ship:ships){
            var t=ship.tag;
            if(t.getBoolean("wreck") || t.getBoolean("underConstruction") || t.getBoolean("expressDone") || t.getInt("boarding")>0)continue;
            var pos=ship.position();
            var phase=phaseOf(ship);
            var port=chart.strategicByKey.get(t.getString(TAG_PORT));
            if(port==null)port=chart.strategicByKey.get(t.getString("destinationPort"));
            if(port==null || Math.hypot(pos.x-port.dockX(),pos.z-port.landing())>controlRadius(port)+65)
                port=chart.nearestPort(pos.x,pos.z,controlRadius(port)+35);
            if(port==null){
                if(phase!=HarborPhase.OPEN_SEA)setPhase(ship,HarborPhase.OPEN_SEA,null);
                continue;
            }
            final var trafficPort=port;
            var area=traffic.computeIfAbsent(port.key(),key->new PortTraffic(trafficPort));
            int z=localZ(port,pos),clear=fairwayClearLz(port);
            boolean owned=t.hasUUID("owner");
            String mode=t.getString("mode");
            boolean automatic=owned && (mode.equals("go") || mode.equals("follow"));
            if(owned && !automatic){
                if(phase!=HarborPhase.OPEN_SEA)setPhase(ship,HarborPhase.OPEN_SEA,null);
                var sea=seawardVector(port);
                double speed=t.getDouble("vx")*sea.x+t.getDouble("vz")*sea.z;
                if(mode.equals("helm") && !t.getBoolean("anchored") && z>=slipClearLz(port)-14
                        && z<clear+DEPARTURE_CLEARANCE
                        && (Math.abs(speed)>.035 || t.getInt("sailGear")>0))area.manualInFairway=true;
                continue;
            }
            if(phase==HarborPhase.DEPART_CLEAR){
                if(t.getBoolean("anchored") || z>=clear+DEPARTURE_CLEARANCE || Math.abs(localX(port,pos))>(port.capital()?212:140)){
                    setPhase(ship,HarborPhase.OPEN_SEA,null);
                }else area.departing.add(ship);
                continue;
            }
            if(automatic){
                var goal=new Vec3(t.getDouble("x"),pos.y,t.getDouble("z"));
                if(mode.equals("follow")){
                    var lead=byId.get(t.getInt("target"));
                    if(lead==null)continue;
                    goal=lead.position();
                    if(phaseOf(lead)==HarborPhase.DEPART_CLEAR)
                        goal=goal.add(seawardVector(port).scale(clear+30));
                    else if(lead.tag.getString("mode").equals("go") && localZ(port,lead.position())>=z)
                        goal=new Vec3(lead.tag.getDouble("x"),pos.y,lead.tag.getDouble("z"));
                }
                int goalZ=localZ(port,goal);
                if(!t.getBoolean("anchored") && insideInnerBasin(port,pos.x,pos.z) && goalZ>=clear+25){
                    beginDeparture(ship,chart,port);
                    if(phaseOf(ship)==HarborPhase.DEPART_CLEAR)area.departing.add(ship);
                }else if(!t.getBoolean("anchored") && goalZ<clear-12 && z>goalZ+10
                        && (Math.abs(localX(port,goal))<175)){
                    area.playerInbound.add(ship);
                    if(z<clear-8)area.inbound.add(ship);
                }
                continue;
            }
            boolean resting=t.contains("patrolRestUntil") || t.getBoolean("guardStationed");
            boolean portMission="trade".equals(t.getString("mission")) || "guard".equals(t.getString("mission"));
            boolean bound=port.key().equals(t.getString("destinationPort"));
            if(resting){
                if(insideInnerBasin(port,pos.x,pos.z) && phase!=HarborPhase.BERTHED)setPhase(ship,HarborPhase.BERTHED,port);
                continue;
            }
            if(!bound && insideInnerBasin(port,pos.x,pos.z) && !t.getBoolean("anchored")
                    && (portMission && !t.getString("destinationPort").isEmpty()
                        || localZ(port,new Vec3(t.getDouble("x"),pos.y,t.getDouble("z")))>clear+30)){
                beginDeparture(ship,chart,port);
                if(phaseOf(ship)==HarborPhase.DEPART_CLEAR)area.departing.add(ship);
                continue;
            }
            if(!portMission || !bound)continue;
            if(Math.hypot(pos.x-port.dockX(),pos.z-port.landing())>controlRadius(port)+35)continue;
            if(phase==HarborPhase.INBOUND_GATE || phase==HarborPhase.APPROACHING_BERTH)area.inbound.add(ship);
            else{
                hold(ship,port,now);
                area.holding.add(ship);
            }
        }

        for(var area:traffic.values()){
            var port=area.port;
            int clear=fairwayClearLz(port);
            boolean inboundClearing=area.inbound.stream().anyMatch(ship->{
                int z=localZ(port,ship.position());
                return z>=slipClearLz(port)-12 && z<=clear+16;
            });
            boolean outboundClearing=area.manualInFairway || area.departing.stream()
                .anyMatch(ship->localZ(port,ship.position())>=slipClearLz(port)-9);
            if(inboundClearing && !outboundClearing){
                for(var departure:area.departing){
                    if(localZ(port,departure.position())<slipClearLz(port)-9)
                        departure.tag.putLong(TAG_TRAFFIC_WAIT,now+2);
                }
            }
            if(outboundClearing || !area.departing.isEmpty()){
                for(var inbound:area.playerInbound){
                    if(localZ(port,inbound.position())>=clear-8)inbound.tag.putLong(TAG_TRAFFIC_WAIT,now+2);
                }
                continue;
            }
            // One approach at a time through the narrowed mouth avoids head-on or mouth bottlenecks;
            // once the leading inbound hull clears the mouth into the inner basin, the next queued ship may enter.
            boolean approachInUse=area.inbound.stream().anyMatch(ship->phaseOf(ship)==HarborPhase.INBOUND_GATE
                || localZ(port,ship.position())>=clear-16);
            if(approachInUse){
                for(var inbound:area.playerInbound){
                    if(localZ(port,inbound.position())>=clear-8)inbound.tag.putLong(TAG_TRAFFIC_WAIT,now+2);
                }
                continue;
            }
            if(!area.playerInbound.isEmpty() || area.inbound.size()>=2)continue;
            area.holding.sort(Comparator.<Keel>comparingLong(ship->ship.tag.getLong(TAG_HOLD_SINCE))
                .thenComparingInt(ship->ship.id));
            for(var ship:area.holding){
                var t=ship.tag;
                if(now<t.getLong(TAG_RETRY))continue;
                t.putLong(TAG_RETRY,now+24);
                boolean guard="guard".equals(t.getString("mission"));
                int depth=Math.max(2,t.getInt("seaDepth"));
                double radius=Math.max(14,Math.hypot(t.getInt("length"),t.getInt("width"))*.5+2);
                double[] berth=guard?Navigation.pickGuardPost(l,chart,port,ship.id,depth,radius)
                    :Navigation.merchantBerthPoint(l,chart,port,ship,ships,depth);
                if(berth==null || guard && !isApproachCorridorClear(ship,port,berth[0],berth[1],ships))continue;
                Navigation.raiseAnchor(ship);
                t.remove("waitingBerth");
                t.remove("aiCourseYaw");
                t.remove("aiEscapeUntil");
                t.putBoolean("reservedBerth",true);
                t.putDouble("x",berth[0]);t.putDouble("z",berth[1]);
                t.putDouble("berthX",berth[0]);t.putDouble("berthZ",berth[1]);
                t.putInt("berthR",port.anchorage().radius());
                if(guard){t.putDouble("guardX",berth[0]);t.putDouble("guardZ",berth[1]);}
                setPhase(ship,localZ(port,ship.position())>clear-12
                    ?HarborPhase.INBOUND_GATE:HarborPhase.APPROACHING_BERTH,port);
                t.putDouble(TAG_LANE,chooseLane(ship,port,false));
                break;
            }
        }
    }

    /** Checks that the straight seaward approach corridor from the fairway mouth to (bx, bz) isn't blocked by a parked hull. */
    static boolean isApproachCorridorClear(Keel self, WorldChart.Site port, double bx, double bz, List<Keel> ships) {
        Vec3 sea = seawardVector(port);
        double halfBeam = self.tag.getInt("width") * 0.5;
        for (var other : ships) {
            if (other.id == self.id) continue;
            Vec3 rel = other.position().subtract(bx, other.position().y, bz).multiply(1, 0, 1);
            double seawardDist = rel.dot(sea);
            if (seawardDist < 4.0 || seawardDist > 68.0) continue;
            double perp = Math.abs(rel.x * sea.z - rel.z * sea.x);
            double minLat = halfBeam + extent(other,new Vec3(-sea.z,0,sea.x)) + 3.5;
            if (perp < minLat) return false;
        }
        return true;
    }

    /**
     * Layer 2 Macro Fairway Router: intercepts a ship's Layer 3 strategic destination when inside/entering/leaving
     * a port and produces the clean lane-separated waypoint (or returns null to keep Layer 3 destination).
     */
    static Vec3 guideMacroDestination(Keel ship, WorldChart chart, Vec3 strategicDest, long now) {
        if (ship == null) return null;
        var phase = phaseOf(ship);
        if (phase == HarborPhase.OPEN_SEA) return null;

        var t = ship.tag;
        var q = ship.position();
        var port = chart.strategicByKey.get(t.getString(phase == HarborPhase.DEPART_CLEAR ? TAG_DEPART_PORT : TAG_PORT));
        if (port == null) port = chart.nearestPort(q.x, q.z, 310.0);
        if (port == null) {
            setPhase(ship, HarborPhase.OPEN_SEA, null);
            return null;
        }

        int lx = port.localX((int) Math.round(q.x - port.x()), (int) Math.round(q.z - port.z()));
        int lz = port.localZ((int) Math.round(q.x - port.x()), (int) Math.round(q.z - port.z()));
        int slipLz = slipClearLz(port);
        int clearLz = fairwayClearLz(port);

        switch (phase) {
            case DEPART_CLEAR -> {
                setActiveLayer(ship, ControlLayer.MACRO_TRAFFIC);
                if (lz >= clearLz+DEPARTURE_CLEARANCE) {
                    setPhase(ship, HarborPhase.OPEN_SEA, null);
                    return null;
                }
                // Stage 1: Clear pier slip straight seaward (+lz) along current bay lane so we NEVER turn into a pier!
                if (lz < slipLz) {
                    double laneLx = t.contains(TAG_DEPART_LX)?t.getInt(TAG_DEPART_LX):lx;
                    double fairway=t.contains(TAG_LANE)?t.getDouble(TAG_LANE):laneLx;
                    if(Math.abs(fairway-laneLx)>10 && lz>slipLz-24)laneLx=fairway;
                    return localToWorld(port, laneLx, slipLz + 23.0);
                }
                // Stage 2: Once clear of pier tips, exit through the East (starboard-outbound) Departure Gate!
                double fairway=t.contains(TAG_LANE)?t.getDouble(TAG_LANE):localX(port,outboundGate(port));
                Vec3 gate=localToWorld(port,fairway,clearLz+DEPARTURE_CLEARANCE+8);
                if (q.distanceToSqr(gate) <= 6.0 * 6.0) {
                    setPhase(ship, HarborPhase.OPEN_SEA, null);
                    return null;
                }
                return gate;
            }
            case HOLDING_OUTER -> {
                setActiveLayer(ship, ControlLayer.MACRO_TRAFFIC);
                Vec3 hold = holdingPoint(ship,port);
                if (q.distanceToSqr(hold) <= 18.0 * 18.0) {
                    if (!t.getBoolean("anchored")) Navigation.lockAnchor(ship);
                    return hold;
                }
                if (t.getBoolean("anchored")) Navigation.raiseAnchor(ship);
                return hold;
            }
            case INBOUND_GATE -> {
                setActiveLayer(ship, ControlLayer.MACRO_TRAFFIC);
                Vec3 gate = t.contains(TAG_LANE)?localToWorld(port,t.getDouble(TAG_LANE),clearLz-6):inboundGate(port);
                if (q.distanceToSqr(gate) <= 12.0 * 12.0 || lz < clearLz - 12) {
                    setPhase(ship, HarborPhase.APPROACHING_BERTH, port);
                    return strategicDest;
                }
                return gate;
            }
            case APPROACHING_BERTH -> {
                setActiveLayer(ship, ControlLayer.MACRO_TRAFFIC);
                return strategicDest;
            }
            default -> {
                return null;
            }
        }
    }

    /**
     * Layer 1 Micro Collision & Asymmetric Right-of-Way Evaluator.
     * Replaces symmetric dead-stops so higher-priority vessels (Player > Passenger > Departing > Combat > Inbound > Holding)
     * keep moving while lower-priority vessels yield and steer starboard/seaward!
     */
    static YieldDecision evaluateCollision(Keel s, List<Keel> ships, double throttle, ServerLevel l) {
        var t = s.tag;
        var q = s.position();
        double vx = t.getDouble("vx"), vz = t.getDouble("vz");
        double planned = throttle * 0.55;
        if (Math.abs(planned) > Math.hypot(vx, vz)) {
            vx = s.forward.x * planned;
            vz = s.forward.z * planned;
        }
        YieldDecision worst = YieldDecision.PROCEED;
        for (var b : ships) {
            if (s.id == b.id || (t.getBoolean("wantBoardNow") && t.getInt("boardingApproachId") == b.id)) continue;
            var p = b.position();
            double dx = p.x - q.x, dz = p.z - q.z;
            double range = Math.hypot(t.getInt("length"), t.getInt("width")) * 0.5
                + Math.hypot(b.tag.getInt("length"), b.tag.getInt("width")) * 0.5 + 44.0;
            if (dx * dx + dz * dz > range * range) continue;
            double rx = vx - b.tag.getDouble("vx"), rz = vz - b.tag.getDouble("vz");
            if (dx * rx + dz * rz <= 0) continue;
            if (!sweptBoxesIntersect(s, b, dx, dz, rx, rz)) continue;

            double gap = Navigation.hullGap(s, b);
            boolean otherStationary = b.tag.getBoolean("anchored") || b.tag.getBoolean("wreck")
                || b.tag.getBoolean("underConstruction")
                || Math.hypot(b.tag.getDouble("vx"), b.tag.getDouble("vz")) < 0.04;

            if (gap < 3.8 || otherStationary && gap < 6.5) {
                return YieldDecision.HARD_STOP;
            }
            if (hasRightOfWay(s, b, l) && !b.tag.getBoolean("anchored") && !b.tag.getBoolean("wreck")
                    && !b.tag.getBoolean("underConstruction") && gap >= 8.0) {
                // Higher priority vessel slows slightly & passes cleanly instead of dead-stopping!
                if (worst == YieldDecision.PROCEED) worst = YieldDecision.SLOW_PASS;
            } else {
                worst = YieldDecision.YIELD;
            }
        }
        return worst;
    }

    private static boolean sweptBoxesIntersect(Keel s, Keel b, double dx, double dz, double rx, double rz) {
        double enter = 0, exit = 20;
        for (var axis : new Vec3[]{s.forward, s.right, b.forward, b.right}) {
            double gap = dx * axis.x + dz * axis.z;
            double rate = rx * axis.x + rz * axis.z;
            double half = extent(s, axis) + extent(b, axis) + 3.5;
            if (Math.abs(rate) < 1e-6) {
                if (Math.abs(gap) > half) { exit = -1; break; }
            } else {
                double center = gap / rate, span = half / Math.abs(rate);
                enter = Math.max(enter, center - span);
                exit = Math.min(exit, center + span);
                if (enter > exit) break;
            }
        }
        return enter <= exit;
    }

    private static double extent(Keel s, Vec3 axis) {
        return 0.5 * (s.tag.getInt("length") * Math.abs(s.forward.dot(axis))
            + s.tag.getInt("width") * Math.abs(s.right.dot(axis)));
    }

    /** Retry a blocked berth through the queue. Cargo and itineraries advance only after mooring. */
    static void recoverApproach(Keel ship,WorldChart chart,long tick){
        var t=ship.tag;
        int stalled=t.getInt(TAG_DEADLOCK)+1;
        t.putInt(TAG_DEADLOCK,stalled);
        if(stalled<120 || phaseOf(ship)!=HarborPhase.APPROACHING_BERTH || !t.getBoolean("reservedBerth"))return;
        var port=chart.strategicByKey.get(t.getString(TAG_PORT));
        if(port==null)return;
        hold(ship,port,tick);
        t.putLong(TAG_RETRY,tick+100);
        t.remove("aiCourseYaw");
        clearDeadlock(ship);
    }

    static void clearDeadlock(Keel ship){
        ship.tag.remove(TAG_DEADLOCK);
    }

    /** Human-readable status tag combining phase & control layer for UI/inspection. */
    static String statusBadge(CompoundTag t) {
        var phase = HarborPhase.of(t.getString(TAG_PHASE));
        return switch (phase) {
            case DEPART_CLEAR -> "出港离泊";
            case HOLDING_OUTER -> "外海候泊";
            case INBOUND_GATE -> "进港航道";
            case APPROACHING_BERTH -> "靠泊入位";
            default -> "";
        };
    }
}
