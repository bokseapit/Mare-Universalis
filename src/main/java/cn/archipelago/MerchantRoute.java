package cn.archipelago;

import cn.archipelago.WorldChart.Site;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** routeIdx is the port being approached, or the port being serviced during a layover. */
final class MerchantRoute {
    private MerchantRoute() {}

    static Site target(WorldChart chart, CompoundTag t) {
        var ports=chart.strategicByKey;
        var site=ports.get(t.getString("destinationPort"));
        if(site!=null)return site;
        var stops=t.getList("routeStops",Tag.TAG_STRING);
        if(!stops.isEmpty()){
            site=ports.get(stops.getString(Math.floorMod(t.getInt("routeIdx"),stops.size())));
            if(site!=null)return site;
        }
        return ports.get(t.getString(t.getInt("routeLeg")==1?"routeB":"routeA"));
    }

    static int index(CompoundTag t, Site site) {
        var stops=t.getList("routeStops",Tag.TAG_STRING);
        if(site==null || stops.isEmpty())return -1;
        int start=Math.floorMod(t.getInt("routeIdx"),stops.size());
        for(int i=0;i<stops.size();i++){
            int idx=(start+i)%stops.size();
            if(site.key().equals(stops.getString(idx)))return idx;
        }
        return -1;
    }

    static Site after(WorldChart chart, CompoundTag t, Site current) {
        if(current==null)return null;
        var stops=t.getList("routeStops",Tag.TAG_STRING);
        int index=index(t,current);
        if(index>=0){
            for(int i=1;i<stops.size();i++){
                var candidate=chart.strategicByKey.get(stops.getString((index+i)%stops.size()));
                if(candidate!=null && !candidate.key().equals(current.key()))return candidate;
            }
        }
        for(String field:new String[]{"nextPortKey","routeB","routeA"}){
            var candidate=chart.strategicByKey.get(t.getString(field));
            if(candidate!=null && !candidate.key().equals(current.key()))return candidate;
        }
        return null;
    }

    static boolean inbound(CompoundTag t) {
        if(t.contains("patrolRestUntil"))return false;
        return t.getBoolean("waitingBerth") || t.getBoolean("reservedBerth")
            || switch(HarborDispatch.HarborPhase.of(t.getString(HarborDispatch.TAG_PHASE))){
                case HOLDING_OUTER, INBOUND_GATE, APPROACHING_BERTH -> true;
                default -> false;
            };
    }

    static Site next(WorldChart chart, CompoundTag t) {
        var target=target(chart,t);
        return t.contains("patrolRestUntil") ? after(chart,t,target) : target;
    }

    static void remember(CompoundTag t,Site next) {
        if(next==null){
            t.remove("nextPortKey");
            t.remove("nextPortName");
        }else{
            t.putString("nextPortKey",next.key());
            t.putString("nextPortName",next.name());
        }
    }

    static void select(CompoundTag t,Site next) {
        int idx=index(t,next);
        if(idx>=0)t.putInt("routeIdx",idx);
        t.putInt("routeLeg",next.key().equals(t.getString("routeB"))?1:0);
        remember(t,next);
    }
}
