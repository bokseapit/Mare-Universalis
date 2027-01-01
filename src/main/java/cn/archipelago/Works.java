package cn.archipelago;

import net.minecraft.nbt.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import static cn.archipelago.Campaign.*;
import static cn.archipelago.Blueprint.*;
import static cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.WorldChart.*;

final class Works {
    static ListTag projects(Campaign d){
        if(!d.root.contains("works"))d.root.put("works",new ListTag());
        return d.root.getList("works",10);
    }
    static Blueprint blueprint(CompoundTag job){
        return Blueprint.of(Kind.values()[job.getInt("kind")],HarborStyle.values()[job.getInt("style")],job.getInt("turn"));
    }
    static boolean licensed(ServerPlayer p,CompoundTag h,Site site,CompoundTag t){
        if(p.isCreative())return true;
        var l=p.serverLevel();
        if(Realms.get(l).owner(WorldChart.of(l.getSeed()),site)!=null)return h.getBoolean("permit:"+site.key());
        return !t.hasUUID("owner") || t.getUUID("owner").equals(p.getUUID());
    }
    static int action(Campaign d,ServerPlayer p,CompoundTag h,String[] a){
        var l=p.serverLevel();var chart=WorldChart.of(l.getSeed());
        Site site=chart.at(p.getBlockX(),p.getBlockZ());
        if(a[0].equals("build")) {
            msg(p,"旧版逐方块手动建房已取消！请按 J 打开「地产与自立领地中心」，在地图边缘无人岛购地自动建设 1–4 级模块化城邦，或在现有港市购置房产与商铺。");
            return 0;
        }
        if(a[0].equals("plan")){
            if(site==null)Admiralty.chart(p,Keel.all(l),"map");
            else RealEstate.openHub(p);
            return 1;
        }
        if(a[0].equals("city")){
            RealEstate.openHub(p);
            return 1;
        }
        if(site==null){msg(p,"当前位于公海，请靠近陆地。");return 0;}
        var t=d.town(site,l);
        if(!a[0].equals("deposit") && !a[0].equals("recall") && !a[0].equals("collect"))return 0;
        var reserve=section(h,"guard:"+site.key());
        if(!reserve.contains("list"))reserve.put("list",new ListTag());
        var stationed=reserve.getList("list",10);
        if(a[0].equals("deposit") && !roster(h).isEmpty()){
            if(roster(h).getCompound(roster(h).size()-1).getInt("ship")!=0){msg(p,"请先让这名士兵下船。");return 0;}
            stationed.add(roster(h).remove(roster(h).size()-1));inc(t,"militia",1);
        }
        if(a[0].equals("recall") && !stationed.isEmpty() && roster(h).size()<capacity(h)){
            var soldier=stationed.getCompound(stationed.size()-1);
            soldier.putString("order","follow");roster(h).add(stationed.remove(stationed.size()-1));inc(t,"militia",-1);
        }
        boolean owns=Realms.get(l).owner(chart,site)==null && t.hasUUID("owner") && t.getUUID("owner").equals(p.getUUID());
        if(a[0].equals("collect") && owns){
            inc(h,"silver",t.getInt("fund"));t.putInt("fund",0);
        }
        d.setDirty();
        RealEstate.openHub(p);
        return 1;
    }
    static void advance(Campaign data,ServerLevel l,CompoundTag job,int until){
        var b=blueprint(job);var base=BlockPos.of(job.getLong("base"));
        for(int x:new int[]{-b.w,b.w})for(int z:new int[]{-b.d,b.d})if(!l.hasChunkAt(base.offset(x,0,z)))return;
        int from=job.getInt("layer");
        if(from>until)return;
        // Pause if somebody changes the site while it is under construction.
        for(Cell c:b.blocks)if(c.delta().getY()>=from && c.delta().getY()<=until && !vacant(l.getBlockState(base.offset(c.delta()))))return;
        for(Cell c:b.blocks)if(c.delta().getY()>=from && c.delta().getY()<=until)
            l.setBlock(base.offset(c.delta()),c.state(),2|16);
        job.putInt("layer",until+1);data.setDirty();
        if(until>=b.height){
            job.putBoolean("done",true);
            var t=section(data.root,"c:"+job.getString("site"));inc(t,b.kind.key,1);
            if(b.kind==Kind.BARRACKS)inc(t,"stock",4);

            var site=WorldChart.of(l.getSeed()).at(base.getX(),base.getZ());
            if(site!=null && (b.kind==Kind.TOWER || b.kind==Kind.GATE))Commonwealth.reinforce(l,site,t,3);
            if(site!=null)Exchange.onBuildingCompleted(l,site,b.kind,job.hasUUID("builder")?job.getUUID("builder"):null);
        }
    }
    static void tick(Campaign d,ServerLevel l){
        if(WorldTime.now(l)%20!=0)return;
        var list=projects(d);
        for(int i=0;i<list.size();i++){
            var j=list.getCompound(i);
            if(j.getBoolean("done"))continue;
            int from=j.getInt("layer"),until=Math.min(blueprint(j).height,from+j.getInt("savedLayers"));
            advance(d,l,j,until);
            if(j.getInt("layer")>from)j.remove("savedLayers");
            else if(WorldTime.travelling(l)){
                j.putInt("savedLayers",Math.min(blueprint(j).height,until-from+1));
                d.setDirty();
            }
        }
    }
}
