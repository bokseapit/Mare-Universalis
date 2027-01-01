package cn.archipelago;

import java.util.*;
import net.minecraft.world.phys.Vec3;
import cn.archipelago.Armada.ShipClass;

final class NavalTactics {
    static boolean line(ShipClass size, boolean raider, int count, double distance, boolean broken) {
        if (distance < (broken ? 49 : 33)) return false;
        return size == ShipClass.FLAGSHIP || size == ShipClass.CRUISER
            || !raider && (count >= 3 || size == ShipClass.MEDIUM && count >= 2);
    }

    private static boolean squadron(Keel a, Keel b) {
        if (a.tag.hasUUID("owner")) return b.tag.hasUUID("owner")
            && a.tag.getUUID("owner").equals(b.tag.getUUID("owner"));
        return !b.tag.hasUUID("owner") && a.nation() != null && a.nation() == b.nation()
            && a.pirate() == b.pirate() && (!a.pirate() || a.tag.getInt("pirateClan") == b.tag.getInt("pirateClan"));
    }

    static boolean inColumn(Keel self, Keel other, double yaw) {
        return "line".equals(self.tag.getString("tactic")) && "line".equals(other.tag.getString("tactic"))
            && !other.tag.getBoolean("anchored") && squadron(self,other)
            && Math.cos(other.yaw()-yaw)>.97 && self.forward.dot(other.forward)>.97;
    }

    // Order by along-track position so ships never need to overtake to reach their station.
    static Vec3 station(Vec3 origin, Vec3 target, Vec3 course, Vec3 normal, double lag) {
        Vec3 relative = target.subtract(origin);
        double error = relative.dot(normal) - 70;
        // Close into gun range before taking a station on the enemy beam.
        if (relative.lengthSqr() > 102*102)
            return origin.add(relative.normalize().scale(52)).add(course.scale(10));
        double advance = Math.clamp(24 + lag * .45, 9, 42);
        return origin.add(course.scale(advance)).add(normal.scale(Math.clamp(error, -38, 42)));
    }

    static Vec3 cut(Vec3 origin, Vec3 target, Vec3 heading, Vec3 beam, Vec3 wind, double length, int end) {
        Vec3 gate = target.add(heading.scale(end * (length * .5 + 15)));
        double side = origin.subtract(gate).dot(beam);
        // Stage to windward then run across the bow/stern, beyond the hull.
        if (origin.distanceToSqr(gate) > 48 * 48)
            return gate.subtract(wind.scale(15));
        return gate.add(beam.scale(side >= 0 ? -26 : 26));
    }

    static Vec3 destination(Keel self, Keel foe, List<Keel> ships, long tick) {
        var t = self.tag;
        Vec3 q = self.position(), target = foe.position();
        Vec3 delta = target.subtract(q).multiply(1,0,1);
        double distance = delta.length();
        var group = new ArrayList<Keel>();
        group.add(self);
        for (var other : ships) {
            var b = other.tag;
            if (self == other || b.getBoolean("wreck") || b.getBoolean("anchored") || b.getInt("boarding") != 0
                || b.getBoolean("underConstruction") || b.getBoolean("landingCraft")
                || other.position().distanceToSqr(q) > 180*180 || !squadron(self,other)) continue;
            String mode = b.getString("mode");
            if (mode.equals("attack") || mode.equals("freefight") || mode.equals("follow")
                || !b.hasUUID("owner") && b.getInt("kind")==3) group.add(other);
        }
        boolean raid = self.pirate() || self.nation()==IslandLayout.HarborStyle.CORSAIR
            || self.nation()==IslandLayout.HarborStyle.NORTHERN;
        boolean battle = line(Navigation.shipClass(self),raid,group.size(),distance,"cut".equals(t.getString("tactic")));
        t.putString("tactic", battle ? "line" : "cut");
        if (!battle) {
            double angle = Wind.angle(tick,self.windBias(tick));
            Vec3 wind = new Vec3(Math.sin(angle),0,-Math.cos(angle));
            if (tick >= t.getLong("passUntil") || t.getInt("passTarget") != foe.id) {
                t.putInt("passEnd",delta.dot(foe.forward) < -8 ? 1 : -1);
                t.putInt("passTarget",foe.id);
                t.putLong("passUntil",tick+100);
            }
            int end = t.getInt("passEnd");
            Vec3 gate = target.add(foe.forward.scale(end*(foe.tag.getInt("length")*.5+15)));
            if (q.distanceToSqr(gate)<12*12) {
                t.putInt("passEnd",-end);
                t.putLong("passUntil",tick+120);
            }
            return cut(q,target,foe.forward,foe.right,wind,foe.tag.getInt("length"),end);
        }

        var lead = Collections.min(group,Comparator.comparingInt(s -> s.id));
        var orders = lead.tag;
        if (tick >= orders.getLong("lineUntil") || !orders.contains("lineX")
            || Math.abs(delta.x*orders.getDouble("lineX")+delta.z*orders.getDouble("lineZ")) > 48 && lead==self) {
            Vec3 radial = target.subtract(lead.position()).multiply(1,0,1).normalize();
            Vec3 axis = Math.abs(foe.forward.dot(radial)) < .32 ? foe.forward.multiply(1,0,1).normalize()
                : new Vec3(radial.z,0,-radial.x);
            if (axis.dot(lead.forward)<0) axis=axis.scale(-1);
            orders.putDouble("lineX",axis.x);
            orders.putDouble("lineZ",axis.z);
            orders.putLong("lineUntil",tick+140);
        }
        Vec3 course = new Vec3(orders.getDouble("lineX"),0,orders.getDouble("lineZ"));
        Vec3 normal = new Vec3(-course.z,0,course.x);
        if (delta.dot(normal)<0) normal=normal.scale(-1);
        double ahead = Double.MAX_VALUE;
        for (var mate:group) {
            if (mate == self) continue;
            Vec3 gap = mate.position().subtract(q);
            double along = gap.dot(course);
            if (along < 0 || along == 0 && mate.id > self.id || Math.abs(gap.dot(normal))>42) continue;
            ahead = Math.min(ahead,along-(mate.tag.getInt("length")+t.getInt("length"))*.5-12);
        }
        double lag = ahead == Double.MAX_VALUE ? 0 : ahead;
        t.putDouble("lineSpeed",Math.clamp(.72+lag*.018,.18,1));
        return station(q,target,course,normal,lag);
    }

    static boolean blocks(Vec3 start, Vec3 delta, Vec3 point, double radius) {
        double length = delta.horizontalDistanceSqr();
        if (length < .01) return false;
        Vec3 offset = point.subtract(start).multiply(1,0,1);
        double f = offset.dot(delta)/length;
        return f > 0 && f < 1 && offset.subtract(delta.scale(f)).horizontalDistanceSqr() < radius*radius;
    }

    static boolean obstructed(Keel shooter, Keel foe, List<Keel> ships, Vec3 muzzle, Vec3 delta) {
        for (var ship : ships) {
            if (ship == shooter || ship == foe || ship.tag.getBoolean("wreck") || Gunnery.enemy(shooter,ship)) continue;
            for (var p : Navigation.hullSamples(ship))
                if (blocks(muzzle,delta,p,ship.tag.getInt("width")*.5+2)) return true;
        }
        return false;
    }
}
