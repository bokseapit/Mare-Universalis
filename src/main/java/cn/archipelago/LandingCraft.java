package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import cn.archipelago.WorldChart.Site;
import cn.archipelago.IslandLayout.HarborStyle;

/** A shallow hull and its manifest exist only for a fleet committed to an amphibious assault. */
final class LandingCraft {
    static boolean ready(ServerLevel l,BlockPos p){
        return l.hasChunkAt(p) && l.isPositionEntityTicking(p);
    }
    static BlockPos point(Site site,int x,int z){
        return new BlockPos(site.x()+site.rotateX(x,z),66,site.z()+site.rotateZ(x,z));
    }
    static boolean theater(ServerLevel l,Site s){
        int end=s.resource()?90:s.capital()?56:Waterfront.mainPierEnd(s.style())-3;
        for(int z=s.resource()?32:0;z<end;z+=12)if(!l.hasChunkAt(point(s,0,z)))return false;
        return l.hasChunkAt(point(s,0,end));
    }
    static boolean assigned(Polity.Fleet f,Site site,HarborStyle side){
        return f!=null && f.nation==side && f.ships>0 && f.status!=Polity.FleetStatus.REBUILDING
            && f.mission==Polity.Mission.ASSAULT && site.key().equals(f.targetSite)
            && Math.hypot(f.x-site.dockX(),f.z-site.landing())<=225;
    }
    static void loss(ServerLevel l,String id,int count){
        var polity=Polity.get(l);
        var fleet=polity.fleetById(id);
        if(fleet!=null && count>0){fleet.suffer(0,count,0);polity.setDirty();}
    }
    static void sunk(Keel ship){
        if(ship.tag.getBoolean("manifestLost"))return;
        ship.tag.putBoolean("manifestLost",true);
        int casualties=0;
        for(var soldier:Watch.crew(ship))if(soldier.getInt("hp")>0)casualties++;
        loss(ship.level,ship.tag.getString("assaultFleet"),casualties);
    }
    static void update(ServerLevel l,Site site,CompoundTag st,HarborStyle side,List<Folk> active,long now){
        var fleet=Polity.get(l).fleetById(st.getString("fleetId"));
        if(!assigned(fleet,site,side))return;
        var registry=Keel.register(Campaign.get(l));
        int id=st.getInt("transport");
        if(id!=0 && registry.contains("s"+id)){
            var ship=Keel.byId(Keel.all(l),id);
            if(ship==null || ship.tag.getBoolean("wreck"))return;
            if(ship.tag.getBoolean("returning") || ship.tag.hasUUID("owner") || ship.tag.getInt("boarding")!=0)return;
            if(ship.tag.getBoolean("beached") && ready(l,BlockPos.of(ship.tag.getLong("pier"))))unload(ship,site,active,now);
            return;
        }
        int cap=site.capital()?24:site.resource()?10:16;
        int free=Math.min(cap,fleet.troops)-active.size();
        if(free<=0 || now<st.getLong("nextLift") || st.getInt("liftCount")>=(site.capital()?6:4))return;
        st.putLong("nextLift",now+100);
        Sieges.get(l).setDirty();
        // Probe the actual dry edge, not the nominal pier length. Allow side wharfs and rotated islands.
        int end=site.resource()?94:site.capital()?62:Waterfront.mainPierEnd(site.style());
        var hull=new Slipway(site.turn(),side);
        int attempt=0;
        for(int x:new int[]{0,-2,2,-12,12,-24,24,-32,32}){
            for(int z=end+30;z>=end-22;z--){
                var pier=point(site,x,z);
                if(!ready(l,pier) || !BattleDrill.ground(l,pier))continue;
                var outside=point(site,x,z+1);
                if(!l.hasChunkAt(outside) || !Slipway.openWater(l.getBlockState(outside.below(3))))continue;
                if(++attempt>8)return;
                var spawn=point(site,x,z+40).below();
                if(!l.hasChunkAt(spawn) || WorldChart.of(l.getSeed()).yardAt(spawn.getX(),spawn.getZ(),9)!=null)continue;
                if(!lane(l,site,x,z) || !hull.issue(l,spawn).isEmpty() || !hull.berthConflict(l,spawn,false).isEmpty())continue;
                var ship=hull.build(l,null,spawn,3,true);
                if(ship==null)return;
                int n=Math.min(free,site.capital()?12:site.resource()?6:9);
                configure(ship,site,pier,fleet,n);
                st.putInt("transport",ship.id);
                st.putInt("liftCount",st.getInt("liftCount")+1);
                st.putLong("nextLift",now+380);
                st.putString("lastEvent","运兵艇向码头突进 · "+n+" 人");
                return;
            }
        }
    }
    static boolean lane(ServerLevel l,Site s,int x,int z){
        for(int a=2;a<=40;a++)for(int b=-3;b<=3;b++){
            var q=point(s,x+b,z+a).below(3);
            if(!l.hasChunkAt(q) || !Slipway.openWater(l.getBlockState(q)) || !l.isEmptyBlock(q.above())
                || !l.isEmptyBlock(q.above(2)))return false;
        }
        return true;
    }
    static void configure(Keel ship,Site site,BlockPos pier,Polity.Fleet fleet,int n){
        var t=ship.tag;
        t.putBoolean("landingCraft",true);t.putString("assaultFleet",fleet.id);
        t.putString("assaultSite",site.key());t.putLong("pier",pier.asLong());
        t.putString("nation",fleet.nation.getSerializedName());
        t.putString("name",fleet.name+" · 抢滩运兵艇");ship.body.setName(t.getString("name"));
        var manifest=new ListTag();
        for(int i=0;i<n;i++){
            long seed=ship.id*1000L+i;
            int line=i<2?0:i%3;
            var man=Troops.create(fleet.nation,site.capital()?4:3,line,seed);
            if(n>=5 && i==n-2){
                man.putBoolean("mystic",true);man.putInt("path",Arcana.orthodoxPathFor(fleet.nation,seed));
                man.putInt("mysticTier",site.capital()?2:1);
            }
            manifest.add(man);
        }
        t.put("hands",manifest);t.putBoolean("historical_hands",true);
        ship.tickCrew=null;Watch.arrange(ship,Watch.crew(ship));
        Navigation.order(ship,"landing",pier.getX()+.5,pier.getZ()+.5,0);
        Keel.invalidate(ship.level);
    }
    static void sail(Keel s,List<Keel> all){
        var l=s.level;var t=s.tag;var pos=s.position();
        var pier=BlockPos.of(t.getLong("pier"));
        var delta=Vec3.atCenterOf(pier).subtract(pos).multiply(1,0,1);
        double distance=delta.length();
        if((l.getGameTime()+s.id)%20==0){
            var site=Sieges.siteByKey(WorldChart.of(l.getSeed()),t.getString("assaultSite"));
            var st=site==null?null:Sieges.get(l).siegeAt(site);
            if(st==null || st.getInt("transport")!=s.id || !assigned(Polity.get(l).fleetById(t.getString("assaultFleet")),site,s.nation())
                || Watch.aliveCrew(Watch.crew(s))==0 || l.getGameTime()-t.getLong("born")>1800)t.putBoolean("returning",true);
        }
        boolean back=t.getBoolean("returning");
        if(back && (distance>39 || l.getGameTime()-t.getLong("born")>2100)){t.putBoolean("expressDone",true);return;}
        boolean arrived=!back && distance<=10.5;
        t.putBoolean("beached",arrived);
        double throttle=back?-.85:distance<15?.38:1;
        if(arrived || !l.hasChunkAt(pier) || Navigation.collisionAhead(s,all,throttle)){
            if(!t.getBoolean("anchored"))Navigation.lockAnchor(s);
            s.drive(0,0,0);return;
        }
        Navigation.raiseAnchor(s);
        double err=Math.atan2(delta.dot(s.right),delta.dot(s.forward));
        s.drive(throttle,back?0:Math.clamp(err*1.6,-1,1),8);
    }
    static void unload(Keel ship,Site site,List<Folk> active,long now){
        var l=ship.level;var t=ship.tag;
        var pier=BlockPos.of(t.getLong("pier"));
        if(!ready(l,pier) || !BattleDrill.ground(l,pier))return;
        var bow=ship.position().add(ship.forward.scale(6.6));
        if(bow.distanceToSqr(Vec3.atCenterOf(pier))>36)return;
        // Wait for the previous squad to clear the lip instead of stacking on a blocked jetty.
        if(l.getEntitiesOfClass(Folk.class,new net.minecraft.world.phys.AABB(pier).inflate(2.5,2,2.5),
            f->f.isAlive() && f.key.startsWith("landing:")).size()>=3)return;
        int batch=0;
        var spots=new HashSet<BlockPos>();
        for(var man:Watch.crew(ship)){
            if(man.getInt("hp")<=0)continue;
            var dest=Settlements.nearby(l,pier,2,spots);
            if(dest==null || !ready(l,dest))break;
            spots.add(dest);
            String key="n:"+ship.id+":"+man.getLong("id");
            Folk f=null;
            for(var candidate:Folk.ALL_LIVE)if(candidate.level()==l && candidate.isAlive() && key.equals(candidate.key)){f=candidate;break;}
            boolean fresh=f==null;
            if(fresh){
                f=new Folk(Folk.TYPE.get(),l);
                f.dress(Folk.Job.GUARD,ship.nation(),man.getString("name"),man.getInt("tier"),man.getInt("line"),man.getLong("id"));
                if(man.getBoolean("mystic"))Watch.applyNpcMysticProfile(f,man,false);
                f.setHealth(f.getMaxHealth()*man.getInt("hp")/100f);
            }
            f.onDeck=false;f.syncDeckState(false);f.deckShip=null;f.atSea=null;f.setNoGravity(false);f.setNoAi(false);f.noPhysics=false;
            f.site=site;f.home=dest;f.order=dest;f.mode="free";
            f.key="landing:"+site.key()+":"+ship.id+":"+man.getLong("id");
            f.getPersistentData().putString("assaultFleet",t.getString("assaultFleet"));
            f.getPersistentData().putString("archipelago.landing.role",f.branch==1?"battery":"plaza");
            var launch=bow.add(ship.right.scale((batch-1)*.85));
            f.moveTo(launch.x,Math.max(65,launch.y+1),launch.z,site.yaw()+180,0);
            var jump=Vec3.atBottomCenterOf(dest).subtract(f.position());
            f.setDeltaMovement(jump.x*.13,.56,jump.z*.13);f.hasImpulse=true;
            if(fresh && !l.addFreshEntity(f))continue;
            man.putInt("hp",0);man.putBoolean("disembarked",true);
            active.add(f);Campaign.get(l).setDirty();
            if(++batch==3)break;
        }
        if(Watch.aliveCrew(Watch.crew(ship))==0)t.putBoolean("returning",true);
    }
}