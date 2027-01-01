package cn.archipelago;
import cn.archipelago.Armada.ShipClass;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.util.Mth;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import org.joml.Vector3f;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import static cn.archipelago.Campaign.*;

final class Navigation {
    private static final Map<ServerPlayer,ChunkPos> HELM_CHUNKS=new WeakHashMap<>();
    private static final int[] COURSE_OFFSETS={0,20,-20,42,-42,70,-70,102,-102,138,-138};
    static final String[] FORM={"纵列","横列","楔形","护航环","双纵列"};
    static String mode(CompoundTag t){
        if(t.getInt("boarding")>0)return "接舷战";
        if(t.contains("tactic"))return switch(t.getString("tactic")){
            case "line"->"战列齐射";case "board"->"靠帮接舷";default->"穿插缠斗";};
        String m=t.getString("mission");
        if(!t.hasUUID("owner") && !m.isEmpty()){
            String badge=HarborDispatch.statusBadge(t);
            if(!badge.isEmpty())return badge;
            if(t.getBoolean("waitingBerth"))return "外海候泊";
            return switch(m){
                case "guard" -> t.getBoolean("guardStationed")?"守港驻泊":"归位驻防";
                case "trade" -> t.getBoolean("anchored")?"靠港装卸":"商路货运";
                case "patrol_route" -> t.getBoolean("anchored")?"巡航休整":"定线巡航";
                case "fish" -> t.getBoolean("anchored")?"抛锚捕鱼":"出海捕捞";
                case "raid" -> "破袭游猎";
                default -> "巡航";
            };
        }
        return switch(t.getString("mode")){
            case "helm"->"掌舵";case "go"->"航行";case "follow"->"护航";case "attack"->"攻击";case "home"->"返航";
            case "patrol"->"巡航";case "freefight"->"自由作战";default->"停泊";};
    }
    static Vec3 offset(int form,int i,int n,double space){
        double x=0,z=i;
        switch(form){
            case 1->{x=i-(n-1)*.5;z=0;}
            case 2->{z=(i+1)/2;x=(i%2==0?1:-1)*z;}
            case 3->{double a=2*Math.PI*i/n,r=Math.max(1,n*.2);x=Math.sin(a)*r;z=Math.cos(a)*r;}
            case 4->{x=(i%2-.5)*1.35;z=i/2;}
        }
        return new Vec3(x*space,0,z*space);
    }
    static void order(Keel s,String mode,double x,double z,int target){
        var t=s.tag;
        t.putString("mode",mode);t.putInt("target",target);
        t.remove("reservedBerth");t.remove("waitingBerth");t.remove("destinationPort");
        t.remove("berthR");
        t.remove(HarborDispatch.TAG_PHASE);t.remove(HarborDispatch.TAG_PORT);
        t.remove(HarborDispatch.TAG_DEPART_PORT);t.remove(HarborDispatch.TAG_DEPART_LX);
        t.remove(HarborDispatch.TAG_DEADLOCK);t.remove(HarborDispatch.TAG_HOLD_SINCE);
        t.remove(HarborDispatch.TAG_TRAFFIC_WAIT);
        t.remove(HarborDispatch.TAG_LANE);
        t.remove(HarborDispatch.TAG_HOLD_X);t.remove(HarborDispatch.TAG_HOLD_Z);
        t.remove(HarborDispatch.TAG_RETRY);t.remove(HarborDispatch.TAG_HOLD_RECHECK);
        t.remove("aiStuckTick");t.remove("aiStuckCount");t.remove("aiBackoffUntil");
        t.remove(HarborDispatch.TAG_DEADLOCK);
        t.putDouble("x",x);t.putDouble("z",z);t.remove("waypoints");
        t.remove("avoidUntil");t.remove("avoidDir");
        t.putInt("throttle",0);t.putInt("rudder",0);
        t.remove("patrolRestUntil");t.remove("patrolBrakeUntil");
        t.remove("nearestTargetId");
        t.remove("lineUntil");t.remove("tactic");t.remove("wantBoardNow");t.remove("boardingApproachId");
        t.remove("aiCourseYaw");t.remove("aiBaseSpeed");
        t.remove("aiCourseSide");t.remove("prevYaw");
        t.remove("aiEscapeUntil");t.remove("aiEscapeSide");
        if(mode.equals("anchor"))lockAnchor(s);
        else raiseAnchor(s);
        Campaign.get(s.level).setDirty();
    }
    static void lockAnchor(Keel s){
        var t=s.tag;
        t.putDouble("smoothTurn",0);
        t.putInt("rudderAngle",0);t.putInt("sailGear",0);
        t.putDouble("anchorYaw",s.yaw());
        t.putBoolean("anchored",true);
    }
    static void raiseAnchor(Keel s){
        s.tag.putBoolean("anchored",false);
        s.tag.remove("anchorYaw");
    }
    static void dropAnchor(Keel s){
        order(s,"anchor",0,0,0);
        s.level.playSound(null,BlockPos.containing(s.helm),SoundEvents.ANVIL_LAND,SoundSource.BLOCKS,0.75f,0.65f);
    }
    // Keel is a one-tick pose snapshot. Share its exact five collision samples
    // across avoidance, boarding and overlap checks without changing thresholds.
    static Vec3[] hullSamples(Keel ship){
        if(ship.hullSamples==null){
            var points=new Vec3[5];
            double span=ship.tag.getInt("length")*.40;
            for(int i=-2;i<=2;i++)points[i+2]=ship.position().add(ship.forward.scale(i*.5*span));
            ship.hullSamples=points;
        }
        return ship.hullSamples;
    }
    /** 2.15.30 Full bow-to-stern hull gap (±0.50L) used by anti-stacking & anti-climb so bow tips cannot wedge unseen! */
    static double fullHullGap(Keel a,Keel b){
        if(a==null || b==null)return Double.POSITIVE_INFINITY;
        double spanA=a.tag.getInt("length")*.50,spanB=b.tag.getInt("length")*.50;
        double minSq=Double.POSITIVE_INFINITY;
        for(int i=-2;i<=2;i++){
            Vec3 sa=a.position().add(a.forward.scale(i*.5*spanA));
            for(int j=-2;j<=2;j++){
                Vec3 sb=b.position().add(b.forward.scale(j*.5*spanB));
                double dx=sa.x-sb.x,dz=sa.z-sb.z;
                double d2=dx*dx+dz*dz;
                if(d2<minSq)minSq=d2;
            }
        }
        return Math.sqrt(minSq)-(a.tag.getInt("width")+b.tag.getInt("width"))*0.5;
    }
    static double hullGap(Keel a,Keel b){
        if(a==null || b==null)return Double.POSITIVE_INFINITY;
        var left=hullSamples(a);var right=hullSamples(b);
        double minSq=Double.POSITIVE_INFINITY;
        for(var sa:left)for(var sb:right){
            double dx=sa.x-sb.x,dz=sa.z-sb.z;
            double d2=dx*dx+dz*dz;
            if(d2<minSq)minSq=d2;
        }
        return Math.sqrt(minSq)-(a.tag.getInt("width")+b.tag.getInt("width"))*0.5;
    }
    private static void killMotion(Keel s){
        var handle=SubLevelPhysicsSystem.require(s.level).getPhysicsHandle(s.body);
        if(!handle.isValid())return;
        var v=handle.getLinearVelocity(new org.joml.Vector3d());
        var w=handle.getAngularVelocity(new org.joml.Vector3d());
        if(v.isFinite() && w.isFinite())handle.addLinearAndAngularVelocity(v.mul(-1),w.mul(-1));
    }
    static boolean startBoarding(ServerLevel l,Keel a,Keel b,List<Keel> ships){
        if(a==b || a.tag.getBoolean("wreck") || b.tag.getBoolean("wreck"))return false;
        long now=l.getGameTime();
        if(!boardable(a,now) || !boardable(b,now))return false;
        double maxDist=(a.tag.getInt("length")+b.tag.getInt("length"))*0.5+14.0;
        if(a.position().distanceToSqr(b.position())>maxDist*maxDist && hullGap(a,b)>14.0)return false;
        if(a.tag.getInt("boarding")!=0 || b.tag.getInt("boarding")!=0)return false;
        killMotion(a);
        killMotion(b);
        boolean playerOnA=a.tag.hasUUID("owner") || hasPlayerAboard(l,a);
        boolean playerOnB=b.tag.hasUUID("owner") || hasPlayerAboard(l,b);
        double baseYaw=playerOnA?a.yaw():playerOnB?b.yaw():a.yaw();
        long until=now+1200L;
        for(var pair:new Keel[][]{{a,b},{b,a}}){
            var s=pair[0];var foe=pair[1];
            boolean fixed=(s==a && playerOnA) || (s==b && playerOnB);
            // 2.14.2 Preserve pre-boarding sailing mode & destination port so NPC vessels cleanly resume sailing after boarding!
            String prevMode=s.tag.getString("mode");
            if(!prevMode.isEmpty() && !prevMode.equals("anchor") && !prevMode.equals("helm")){
                s.tag.putString("preBoardMode",prevMode);
                s.tag.putInt("preBoardTarget",s.tag.getInt("target"));
            }
            String prevDest=s.tag.getString("destinationPort");
            if(!prevDest.isEmpty())s.tag.putString("preBoardDestPort",prevDest);
            order(s,"anchor",0,0,foe.id);
            double alignedYaw=fixed?s.yaw():(Math.cos(s.yaw()-baseYaw)>=0?baseYaw:angleDiff(baseYaw+Math.PI,0));
            s.tag.putDouble("anchorYaw",alignedYaw);
            s.tag.putBoolean("boardAnchorFixed",fixed);
            s.tag.remove("wantBoardNow");
            s.tag.remove("boardingApproachId");
            s.tag.putInt("boarding",foe.id);
            s.tag.putLong("boardStarted",now);
            s.tag.putLong("boardUntil",until);
        }
        layGangplanks(l,a,b,ships);
        a.tag.putLong("boardReplankAt",now+24L);
        l.playSound(null,BlockPos.containing(a.position()),SoundEvents.CHAIN_PLACE,SoundSource.BLOCKS,1.4f,0.8f);
        // Steady any player standing/helming on either ship so momentum cancellation NEVER flings them off deck!
        for(var s:List.of(a,b)){
            double rad=s.tag.getInt("length")*0.65+10.0;
            for(var sp:l.players()){
                if(!sp.isAlive() || sp.isSpectator() || sp.position().distanceToSqr(s.position())>rad*rad)continue;
                sp.setDeltaMovement(Vec3.ZERO);
                sp.hurtMarked=true;
                sp.fallDistance=0f;
            }
            if(!s.tag.hasUUID("owner"))continue;
            UUID ownerId=s.tag.getUUID("owner");
            var owner=l.getServer().getPlayerList().getPlayer(ownerId);
            if(owner!=null){
                owner.setDeltaMovement(Vec3.ZERO);
                owner.hurtMarked=true;
                owner.fallDistance=0f;
                var pkt=new Bulletin("","");
                pkt.data().putBoolean("forceFirstPerson",true);
                pkt.open(owner);
                msg(owner,"接舷战爆发！「"+a.name()+"」与「"+b.name()+"」勾舷白刃交锋，已切回第一人称，其余友舰自动自由协同作战！");
            }
            for(var ally:ships){
                if(ally==a || ally==b || !ally.tag.hasUUID("owner") || !ownerId.equals(ally.tag.getUUID("owner")))continue;
                if(ally.tag.getBoolean("wreck") || ally.tag.getInt("boarding")>0 || "helm".equals(ally.tag.getString("mode")))continue;
                if(ally.position().distanceTo(a.position())<165){
                    order(ally,"freefight",0,0,0);
                    ally.tag.putBoolean("auto",true);
                }
            }
        }
        Campaign.get(l).setDirty();
        return true;
    }
    static boolean settleClearedBoarding(Keel first,Keel second){
        if(first==second || first.tag.getBoolean("wreck") || second.tag.getBoolean("wreck")
            || first.tag.getInt("boarding")!=second.id || second.tag.getInt("boarding")!=first.id)return false;
        var firstCrew=Watch.crew(first);
        var secondCrew=Watch.crew(second);
        boolean firstCleared=!first.tag.hasUUID("owner") && Watch.aliveCrew(firstCrew)==0;
        boolean secondCleared=!second.tag.hasUUID("owner") && Watch.aliveCrew(secondCrew)==0;
        if(!firstCleared && !secondCleared)return false;

        if(firstCleared && secondCleared){
            Gunnery.sinkAfterBoarding(first,second,firstCrew);
            Gunnery.sinkAfterBoarding(second,first,secondCrew);
        }else{
            Keel survivor=firstCleared?second:first;
            Keel cleared=firstCleared?first:second;
            Gunnery.sinkAfterBoarding(cleared,survivor,firstCleared?firstCrew:secondCrew);
            if(survivor.tag.getInt("kind")==2 && !survivor.tag.hasUUID("owner")){
                survivor.tag.putLong("postBoardFleeUntil",survivor.level.getGameTime()+240);
                survivor.tag.putInt("postBoardFleeId",cleared.id);
            }else if(survivor.pirate() && cleared.tag.getInt("kind")==2 && !cleared.tag.getBoolean("exercise")){
                Polity.get(survivor.level).ledger(IslandLayout.HarborStyle.CORSAIR).change(140,20,0,0);
            }
        }
        return true;
    }
    // Both crews share the same lanes, with reversed ship-local endpoints.
    private static BlockPos rail(Keel ship,Vec3 origin,Vec3 toward,Vec3 across,double offset,Set<Long> used){
        BlockPos best=null;
        double score=Double.NEGATIVE_INFINITY;
        for(long key:ship.tag.getLongArray("deck")){
            if(used.contains(key))continue;
            var tile=BlockPos.of(key);
            if(!Watch.validDeck(ship,tile))continue;
            Vec3 delta=ship.world(tile).subtract(origin);
            double error=delta.dot(across)-offset;
            double rank=delta.dot(toward)-error*error;
            if(rank>score){score=rank;best=tile;}
        }
        return best;
    }

    private static boolean hasPlayerAboard(ServerLevel l,Keel ship){
        double rad=ship.tag.getInt("length")*0.65+8.0;
        for(var sp:l.players()){
            if(sp.isAlive() && !sp.isSpectator() && sp.position().distanceToSqr(ship.position())<=rad*rad)return true;
        }
        return false;
    }

    private static void removePlanks(ServerLevel l,CompoundTag t){
        for(long key:t.getLongArray("gangplanks")){
            var pos=BlockPos.of(key);
            var st=l.getBlockState(pos);
            if(st.is(Blocks.BARRIER) || st.is(Blocks.DARK_OAK_PLANKS))l.removeBlock(pos,false);
        }
        t.remove("gangplanks");
        t.remove("boardBridgePts");
    }

    private static void layGangplanks(ServerLevel level,Keel a,Keel b,List<Keel> ships){
        removePlanks(level,a.tag);
        removePlanks(level,b.tag);
        Vec3 origin=a.position().lerp(b.position(),.5);
        Vec3 diff=b.position().subtract(a.position()).multiply(1,0,1);
        Vec3 along=diff.lengthSqr()<1e-4?a.right:diff.normalize();
        Vec3 across=new Vec3(-along.z,0,along.x);
        int size=Math.min(a.tag.getInt("length"),b.tag.getInt("length"));
        double span=Math.clamp(size*.16,2,7);
        var placed=new ArrayList<Long>();
        var placedSet=new HashSet<Long>();
        var paths=new ArrayList<Long>();
        var reverse=new ArrayList<Long>();
        var bridgePts=new ListTag();
        var from=new HashSet<Long>();var to=new HashSet<Long>();
        for(double offset:size>=22?new double[]{-span,0,span}:new double[]{-span,span}){
            var start=rail(a,origin,along,across,offset,from);
            var end=rail(b,origin,along.scale(-1),across,offset,to);
            if(start==null || end==null)continue;
            from.add(start.asLong());to.add(end.asLong());
            paths.add(start.asLong());paths.add(end.asLong());
            reverse.add(end.asLong());reverse.add(start.asLong());
            Vec3 p=a.world(start),q=b.world(end);
            var pt=new CompoundTag();
            pt.putDouble("x1",p.x);pt.putDouble("y1",p.y-0.42);pt.putDouble("z1",p.z);
            pt.putDouble("x2",q.x);pt.putDouble("y2",q.y-0.42);pt.putDouble("z2",q.z);
            bridgePts.add(pt);
            int n=Math.max(1,(int)Math.ceil(p.distanceTo(q)*3));
            BlockPos prev=null;
            for(int i=0;i<=n;i++){
                Vec3 v=p.lerp(q,i/(double)n);
                int py=(int)Math.round(v.y-.5)-1;
                var block=BlockPos.containing(v.x,py+.5,v.z);
                if(!block.equals(prev)){
                    if(prev!=null && prev.getX()!=block.getX() && prev.getZ()!=block.getZ())
                        placePlank(level,new BlockPos(prev.getX(),block.getY(),block.getZ()),ships,placed,placedSet);
                    placePlank(level,block,ships,placed,placedSet);
                    prev=block;
                }
                // 2-block-wide invisible collision bridge under the 3D rendered angled wooden gangplank!
                var widen=BlockPos.containing(v.x+across.x*.95,py+.5,v.z+across.z*.95);
                placePlank(level,widen,ships,placed,placedSet);
            }
        }
        a.tag.putLongArray("gangplanks",placed);
        a.tag.putLongArray("boardLanes",paths);
        b.tag.putLongArray("boardLanes",reverse);
        a.tag.put("boardBridgePts",bridgePts);
        Wind.syncNearby(level,ships,true);
    }

    private static void placePlank(ServerLevel level,BlockPos pos,List<Keel> ships,List<Long> placed,Set<Long> placedSet){
        long key=pos.asLong();
        if(!placedSet.add(key) || !level.getBlockState(pos).is(Blocks.AIR))return;
        // Sable hulls occupy separate plots even when the overworld cell reads as air.
        Vec3 world=Vec3.atCenterOf(pos);
        for(var ship:ships){
            if(ship.position().distanceToSqr(world)>Math.pow(ship.tag.getInt("length")+6,2))continue;
            if(!ship.get(BlockPos.containing(ship.local(world))).isAir())return;
        }
        // 2.2.0 Invisible walkable support paired with SailRenderer's realistic 3D angled timber gangplank & grappling chains!
        if(level.setBlock(pos,Blocks.BARRIER.defaultBlockState(),3))placed.add(key);
    }

    static void clearBoarding(ServerLevel l,Keel ship){
        var data=Campaign.get(l);
        var t=ship.tag;
        int other=t.getInt("boarding");
        var allLive=Keel.all(l);
        Keel otherLive=other>0?Keel.byId(allLive,other):null;
        // The other plot may already be unloaded. Its campaign record still owns the bridge.
        var foe=Keel.register(data).getCompound("s"+other);
        if(foe.getInt("boarding")==ship.id)endBoarding(l,foe);
        endBoarding(l,t);
        if(otherLive!=null)separateAfterBoarding(l,ship,otherLive,l.getGameTime());
        var chart=WorldChart.of(l.getSeed());
        if(!t.hasUUID("owner") && !t.getBoolean("wreck")){
            Watch.ensureOfficerAlive(ship,Watch.crew(ship));
            restorePostBoardingCourse(l,chart,ship);
        }
        if(otherLive!=null && !otherLive.tag.hasUUID("owner") && !otherLive.tag.getBoolean("wreck")){
            Watch.ensureOfficerAlive(otherLive,Watch.crew(otherLive));
            restorePostBoardingCourse(l,chart,otherLive);
        }
        data.setDirty();
    }

    private static void endBoarding(ServerLevel l,CompoundTag t){
        removePlanks(l,t);
        t.remove("boardReplankAt");
        t.remove("boardAnchorFixed");
        t.remove("boardLanes");
        t.remove("boarding");
        t.remove("boardStarted");
        t.remove("boardUntil");
        t.remove("captureReady");
        t.remove("captureReadyFor");
        long now=l.getGameTime();
        t.putLong("boardCooldownUntil",Math.max(t.getLong("boardCooldownUntil"),now+400L));
        // 2.14.2 Restore NPC ships from "anchor" back to active sailing so ships NEVER stay frozen after boarding ends!
        if(!t.hasUUID("owner") && !t.getBoolean("wreck")){
            String prevMode=t.getString("preBoardMode");
            if(prevMode.isEmpty() || prevMode.equals("anchor") || prevMode.equals("helm"))prevMode="patrol";
            t.putString("mode",prevMode);
            if(prevMode.equals("follow"))t.putInt("target",t.getInt("preBoardTarget"));
            else t.putInt("target",0);
            String prevDest=t.getString("preBoardDestPort");
            if(!prevDest.isEmpty())t.putString("destinationPort",prevDest);
            t.putBoolean("anchored",false);
            t.remove("anchorYaw");
            t.remove("aiCourseYaw");
            t.remove("prevYaw");
        }
        t.remove("preBoardMode");
        t.remove("preBoardTarget");
        t.remove("preBoardDestPort");
        Watch.recallBoarders(l,t.getInt("id"));
    }

    /** 2.14.2 Applies a gentle lateral separation impulse when two hulls cut grappling cables so they unstick cleanly. */
    private static void separateAfterBoarding(ServerLevel l,Keel a,Keel b,long now){
        if(a==null || b==null || a==b)return;
        double dx=b.position().x-a.position().x,dz=b.position().z-a.position().z;
        double dist=Math.hypot(dx,dz);
        double nx=dist>0.01?dx/dist:a.right.x,nz=dist>0.01?dz/dist:a.right.z;
        var phys=SubLevelPhysicsSystem.require(l);
        if(!a.tag.hasUUID("owner") && !a.tag.getBoolean("wreck")){
            var ha=phys.getPhysicsHandle(a.body);
            if(ha.isValid()){
                a.tag.putLong("sepUntil",now+26);
                ha.addLinearAndAngularVelocity(new org.joml.Vector3d(-nx*0.48,0,-nz*0.48),new org.joml.Vector3d());
            }
        }
        if(!b.tag.hasUUID("owner") && !b.tag.getBoolean("wreck")){
            var hb=phys.getPhysicsHandle(b.body);
            if(hb.isValid()){
                b.tag.putLong("sepUntil",now+26);
                hb.addLinearAndAngularVelocity(new org.joml.Vector3d(nx*0.48,0,nz*0.48),new org.joml.Vector3d());
            }
        }
    }

    /** 2.14.2 Restores destination port / trade itinerary / patrol waypoints for an NPC ship after boarding ends. */
    static void restorePostBoardingCourse(ServerLevel l,WorldChart chart,Keel s){
        if(s==null || s.tag.hasUUID("owner") || s.tag.getBoolean("wreck"))return;
        var t=s.tag;
        String mission=t.getString("mission");
        if(mission.equals("trade") || t.getInt("kind")==2){
            WorldChart.Site dest=siteByKey(chart,t.getString("destinationPort"));
            if(dest==null){
                var stops=t.getList("routeStops",Tag.TAG_STRING);
                if(!stops.isEmpty()){
                    int idx=Math.floorMod(t.getInt("routeIdx"),stops.size());
                    dest=siteByKey(chart,stops.getString(idx));
                }
            }
            if(dest==null)dest=siteByKey(chart,t.getInt("routeLeg")==0?t.getString("routeB"):t.getString("routeA"));
            if(dest==null)dest=pickTradeDestination(l,chart,s.nation(),null,s.position());
            if(dest!=null){
                setDestination(s,dest);
                t.putString("mode","patrol");
                t.putBoolean("anchored",false);
                t.remove("anchorYaw");
                return;
            }
        }
        if(Math.hypot(t.getDouble("x")-s.position().x,t.getDouble("z")-s.position().z)<12.0){
            patrol(s,chart);
        }
    }

    /**
     * 2.14.2 Evaluates NPC-vs-NPC boarding outcome so repelled raiders & victorious merchants/warships
     * break off immediately with clear post-boarding tactics instead of stalling stationary for 60s+!
     */
    static boolean evaluateNpcBoardingOutcome(ServerLevel l,Keel s,Keel foe,List<CompoundTag> myCrew,List<CompoundTag> foeCrew,long tick){
        if(s==null || foe==null || s.tag.hasUUID("owner") || foe.tag.hasUUID("owner"))return false;
        long elapsed=tick-s.tag.getLong("boardStarted");
        if(elapsed<60L)return false;
        int myAlive=Watch.aliveCrew(myCrew);
        int foeAlive=Watch.aliveCrew(foeCrew);

        // 2. Merchant repels Pirate boarding attempt!
        boolean sMer=s.tag.getInt("kind")==2,fMer=foe.tag.getInt("kind")==2;
        if((sMer && foe.pirate()) || (fMer && s.pirate())){
            Keel merchant=sMer?s:foe;
            Keel pirate=sMer?foe:s;
            int mAlive=sMer?myAlive:foeAlive;
            int pAlive=sMer?foeAlive:myAlive;
            boolean pirateRepelled=elapsed>=140L && (
                pAlive<=1
                || (pAlive<=2 && mAlive>=pAlive+1)
                || (pAlive*2<=mAlive && elapsed>=180L)
                || (pirate.percent()<45 && mAlive>=2)
                || (elapsed>=340L && mAlive>=pAlive)
            );
            if(pirateRepelled){
                resolveNpcBoardingEnd(l,merchant,pirate,tick);
                return true;
            }
            return false;
        }

        // 3. Warship / Pirate boarding decisive repel
        if(elapsed>=220L){
            if(myAlive<=2 && foeAlive>=myAlive*2){
                resolveNpcBoardingEnd(l,foe,s,tick);
                return true;
            }
            if(foeAlive<=2 && myAlive>=foeAlive*2){
                resolveNpcBoardingEnd(l,s,foe,tick);
                return true;
            }
        }
        return false;
    }

    private static void resolveNpcBoardingEnd(ServerLevel l,Keel winner,Keel loser,long tick){
        clearBoarding(l,winner);
        long cd=tick+540L; // 27s boarding cooldown so ships never instantly re-grapple
        winner.tag.putLong("boardCooldownUntil",cd);
        loser.tag.putLong("boardCooldownUntil",cd);

        boolean winnerMerchant=winner.tag.getInt("kind")==2;
        // Both ships have survivors:
        // 2.14.3 If boarding fails, a still-healthy pirate/warship breaks off and switches to CANNON BROADSIDE pursuit!
        // It only retreats to open sea once its hull HP drops below the existing shouldFleeCombat threshold!
        boolean loserMustFlee=shouldFleeCombat(loser,winner);
        if(loserMustFlee){
            loser.tag.putLong("postBoardFleeUntil",tick+480L); // Hull below flee threshold -> retreat into open sea
            loser.tag.putInt("postBoardFleeId",winner.id);
        }else{
            loser.tag.remove("postBoardFleeUntil");
            loser.tag.remove("postBoardFleeId");
            loser.tag.putLong("engagedUntil",Math.max(loser.tag.getLong("engagedUntil"),tick+COMBAT_ENGAGE_LINGER_TICKS));
            loser.tag.putInt("nearestTargetId",winner.id);
            loser.tag.putString("tactic","line"); // Switch directly into broadside cannon bombardment!
        }
        if(winnerMerchant){
            winner.tag.putLong("postBoardFleeUntil",tick+340L); // 17s breakaway sprint before resuming trade voyage
            winner.tag.putInt("postBoardFleeId",loser.id);
            if(loserMustFlee){
                broadcastNearShip(l,winner,"⚓ 商船「"+winner.name()+"」成功击退重创的「"+loser.name()+"」，海盗船体受损严重只得转向公海撤退！");
            }else{
                broadcastNearShip(l,winner,"⚓ 商船「"+winner.name()+"」成功击退「"+loser.name()+"」的跳帮！商船砍缆全速突围，海盗脱离后改以舰炮追击炮轰！");
            }
        }
        Campaign.get(l).setDirty();
    }

    private static void broadcastNearShip(ServerLevel l,Keel ship,String text){
        Vec3 pos=ship.position();
        for(var p:l.players()){
            if(!p.isSpectator() && p.isAlive() && p.position().distanceToSqr(pos)<=180*180)msg(p,text);
        }
    }
    static void next(Keel s){
        var t=s.tag;var w=t.getList("waypoints",10);
        if(w.isEmpty())dropAnchor(s);
        else {
            var q=w.getCompound(0);t.putDouble("x",q.getDouble("x"));t.putDouble("z",q.getDouble("z"));w.remove(0);
            Campaign.get(s.level).setDirty();
        }
    }
    static boolean blockedAlong(Keel ship,Vec3 origin,double heading,double dist){
        var l=ship.level;
        int depth=Math.max(2,ship.tag.getInt("seaDepth"));
        double beam=ship.tag.getInt("width")*(dist<=0.01?.43:.48)+(dist<=0.01?0.0:1.5);
        double fx=Math.sin(heading),fz=-Math.cos(heading);
        double rx=Math.cos(heading),rz=Math.sin(heading);
        var pos=new BlockPos.MutableBlockPos();
        int bottomY=IslandLayout.SEA_LEVEL-depth+1;
        int midY=IslandLayout.SEA_LEVEL-depth/2;
        if(dist<=0.01){
            for(int lane=-1;lane<=1;lane++){
                int px=Mth.floor(origin.x+lane*beam*rx),pz=Mth.floor(origin.z+lane*beam*rz);
                pos.set(px,IslandLayout.SEA_LEVEL,pz);
                if(!l.hasChunkAt(pos) || !Slipway.openWater(l.getBlockState(pos)))return true;
                if(!l.isEmptyBlock(pos.setY(IslandLayout.SEA_LEVEL+1)))return true;
                if(!Slipway.openWater(l.getBlockState(pos.setY(bottomY))))return true;
            }
            return false;
        }
        // Step every 3 blocks (+ exact endpoint): 25x fewer world block lookups with wide hull-margin safety!
        for(double d=Math.min(3.0,dist);;d=Math.min(dist,d+3.0)){
            double x=origin.x+fx*d,z=origin.z+fz*d;
            for(int lane=-1;lane<=1;lane++){
                int px=Mth.floor(x+lane*beam*rx),pz=Mth.floor(z+lane*beam*rz);
                pos.set(px,IslandLayout.SEA_LEVEL,pz);
                if(!l.hasChunkAt(pos) || !Slipway.openWater(l.getBlockState(pos)))return true;
                if(!l.isEmptyBlock(pos.setY(IslandLayout.SEA_LEVEL+1)))return true;
                if(depth>=4 && !Slipway.openWater(l.getBlockState(pos.setY(midY))))return true;
                if(!Slipway.openWater(l.getBlockState(pos.setY(bottomY))))return true;
            }
            if(d>=dist)break;
        }
        return false;
    }

    private static boolean deepWaterCell(ServerLevel l,BlockPos.MutableBlockPos pos,int x,int z,int bottomY){
        pos.set(x,IslandLayout.SEA_LEVEL,z);
        if(!l.hasChunkAt(pos) || !Slipway.openWater(l.getBlockState(pos)))return false;
        if(!l.isEmptyBlock(pos.setY(IslandLayout.SEA_LEVEL+1)))return false;
        return Slipway.openWater(l.getBlockState(pos.setY(bottomY)));
    }

    /** 2.11.3 Verifies (x, z) sits in 8/8 wide, open deep water (ZERO land/cliff rays allowed inside hull radius!). */
    static boolean openSeaClear(ServerLevel l,WorldChart chart,double x,double z,int depth,double radius){
        var pos=new BlockPos.MutableBlockPos();
        int bottomY=IslandLayout.SEA_LEVEL-Math.max(2,depth)+1;
        if(!deepWaterCell(l,pos,Mth.floor(x),Mth.floor(z),bottomY))return false;
        double midR=radius*0.55;
        for(int i=0;i<8;i++){
            double ang=i*(Math.PI/4.0);
            double ca=Math.cos(ang),sa=Math.sin(ang);
            if(!deepWaterCell(l,pos,Mth.floor(x+ca*midR),Mth.floor(z+sa*midR),bottomY))return false;
            if(!deepWaterCell(l,pos,Mth.floor(x+ca*radius),Mth.floor(z+sa*radius),bottomY))return false;
        }
        return true;
    }

    /**
     * 1.9.6 Computes a cove/nook confinement penalty along a candidate heading.
     * Returns 0.0 for wide-open sea corridors and positive penalties when flanking shoals or dead-end bays narrow ahead.
     */
    static double waterOpennessPenalty(Keel ship,Vec3 origin,double yaw,double ahead){
        var l=ship.level;
        int bottomY=IslandLayout.SEA_LEVEL-Math.max(2,ship.tag.getInt("seaDepth"))+1;
        double halfBeam=ship.tag.getInt("width")*0.5;
        double fx=Math.sin(yaw),fz=-Math.cos(yaw);
        double rx=Math.cos(yaw),rz=Math.sin(yaw);
        var pos=new BlockPos.MutableBlockPos();
        double penalty=0.0;
        // Check wide side-corridor margins (+7 & +14 blocks beyond beam) and far lookahead (1.75x) to spot coves early!
        double nearW=halfBeam+7.0,wideW=halfBeam+14.0;
        for(double frac:new double[]{0.75,1.25,1.75}){
            double d=ahead*frac;
            double cx=origin.x+fx*d,cz=origin.z+fz*d;
            if(frac>1.5 && !deepWaterCell(l,pos,Mth.floor(cx),Mth.floor(cz),bottomY))penalty+=1.4;
            int sideBlocked=0;
            for(int side:new int[]{-1,1}){
                if(!deepWaterCell(l,pos,Mth.floor(cx+side*nearW*rx),Mth.floor(cz+side*nearW*rz),bottomY)){
                    penalty+=0.85;
                    sideBlocked++;
                }else if(!deepWaterCell(l,pos,Mth.floor(cx+side*wideW*rx),Mth.floor(cz+side*wideW*rz),bottomY)){
                    penalty+=0.30;
                }
            }
            // Pinch-point (blocked on BOTH port and starboard) = narrow strait/cove trap!
            if(sideBlocked==2)penalty+=2.4;
        }
        return penalty;
    }

    private static double angleDiff(double a,double b){
        return Math.atan2(Math.sin(a-b),Math.cos(a-b));
    }

    private static boolean entersYard(WorldChart chart,Vec3 origin,Vec3 end,double margin){
        double dx=end.x-origin.x,dz=end.z-origin.z;
        double lengthSq=dx*dx+dz*dz;
        if(lengthSq==0)return chart.yardAt(end.x,end.z,margin)!=null;
        double bound=Math.abs(dx)+Math.abs(dz)+margin+72.0;
        for(var port:chart.ports()){
            var yard=port.yard();
            if(Math.abs(yard.x()-origin.x)>bound || Math.abs(yard.z()-origin.z)>bound)continue;
            double projection=((yard.x()-origin.x)*dx+(yard.z()-origin.z)*dz)/lengthSq;
            // Allow a ship already in a yard to sail out without steering deeper into it.
            if(projection<=0 && yard.contains(origin.x,origin.z,margin))continue;
            double f=Mth.clamp(projection,0,1);
            if(yard.contains(origin.x+dx*f,origin.z+dz*f,margin))return true;
        }
        return false;
    }

    private static boolean clearAstern(Keel ship,List<Keel> ships,WorldChart chart){
        return !routeBlocked(ship,ships,chart,ship.position(),ship.yaw()+Math.PI,ship.tag.getInt("length")*.55+5);
    }

    private static boolean routeBlocked(Keel ship,List<Keel> ships,WorldChart chart,Vec3 origin,double yaw,double dist){
        double fx=Math.sin(yaw),fz=-Math.cos(yaw);
        double length=ship.tag.getInt("length"),beam=ship.tag.getInt("width")*.5;
        if(!ship.tag.hasUUID("owner") && entersYard(chart,origin,origin.add(fx*dist,0,fz*dist),length*.53))return true;
        int approachBoardId=ship.tag.getBoolean("wantBoardNow")?ship.tag.getInt("boardingApproachId"):0;
        for(var other:ships){
            if(other.id==ship.id || other.id==approachBoardId)continue;
            var delta=other.position().subtract(origin);
            double along=delta.x*fx+delta.z*fz;
            if(along<=-length*0.35)continue;
            double halfLength=other.tag.getInt("length")*.5,halfBeam=other.tag.getInt("width")*.5;
            double c=Math.abs(Math.cos(other.yaw()-yaw)),s=Math.abs(Math.sin(other.yaw()-yaw));
            double longitudinal=halfLength*c+halfBeam*s+length*.5;
            double lateral=halfLength*s+halfBeam*c+beam+3.5;
            // The leading ship moves with the column. Keep the hard hull/relative-velocity
            // check in collisionAhead, but do not route around a parallel ship a full station ahead.
            if(along-longitudinal>8 && NavalTactics.inColumn(ship,other,yaw))continue;
            if(along-longitudinal<=dist && Math.abs(delta.x*fz-delta.z*fx)<lateral)return true;
        }
        return blockedAlong(ship,origin,yaw,dist);
    }

    /**
     * 2.11.3 Island-aware circumnavigation router: when the straight path origin -> dest cuts across
     * an island landmass (such as a ship spawned behind a 584-block capital trying to reach the front harbor),
     * returns a clean offshore cape tangent waypoint around the shorter side instead of driving into the back beach!
     */
    static Vec3 islandBypassPoint(WorldChart chart,Vec3 origin,Vec3 dest,double shipMargin){
        double dx=dest.x-origin.x,dz=dest.z-origin.z;
        double segLenSq=dx*dx+dz*dz;
        if(segLenSq<900.0)return null;
        double segLen=Math.sqrt(segLenSq);
        double ux=dx/segLen,uz=dz/segLen;
        WorldChart.Site blocking=null;
        double bestProj=Double.POSITIVE_INFINITY;
        for(var list:List.of(chart.strategic,chart.frontiers)){
            for(var site:list){
                double landR=site.landClearRadius();
                double sx=site.x()-origin.x,sz=site.z()-origin.z;
                double proj=sx*ux+sz*uz;
                if(proj<=12.0 || proj>=segLen-12.0)continue;
                double closestX=origin.x+ux*proj,closestZ=origin.z+uz*proj;
                double perpSq=(site.x()-closestX)*(site.x()-closestX)+(site.z()-closestZ)*(site.z()-closestZ);
                double hitR=landR+shipMargin*0.5;
                if(perpSq>=hitR*hitR)continue;
                // Skip if destination itself is inside the harbor on the SAME side and not across the island core
                double destR2=(dest.x-site.x())*(dest.x-site.x())+(dest.z-site.z())*(dest.z-site.z());
                double origR2=sx*sx+sz*sz;
                if(destR2<landR*landR && origR2<landR*landR)continue;
                if(proj<bestProj){bestProj=proj;blocking=site;}
            }
        }
        if(blocking==null)return null;
        double safeR=blocking.landClearRadius()+Math.max(18.0,shipMargin)+28.0;
        double px=-uz,pz=ux;
        Vec3 left=new Vec3(blocking.x()+px*safeR,origin.y,blocking.z()+pz*safeR);
        Vec3 right=new Vec3(blocking.x()-px*safeR,origin.y,blocking.z()-pz*safeR);
        double leftCost=origin.distanceTo(left)+left.distanceTo(dest);
        double rightCost=origin.distanceTo(right)+right.distanceTo(dest);
        return leftCost<=rightCost?left:right;
    }
    private static WorldChart.Site siteByKey(WorldChart chart,String key){
        if(key==null || key.isEmpty())return null;
        return chart.strategicByKey.get(key);
    }

    private static double[] siteOffshorePoint(WorldChart.Site site){
        if(site.capital() || !site.resource())return new double[]{site.anchorage().x(),site.anchorage().z()};
        return new double[]{site.dockX()+site.rotateX(0,56),site.landing()+site.rotateZ(0,56)};
    }

    /** 1.9.8 Assigns a purposeful fixed mission & deterministic route so NPC ships never wander aimlessly. */
    static void assignMission(ServerLevel l,WorldChart chart,Keel s,WorldChart.Site nearPort,Polity.Fleet fleet){
        var t=s.tag;
        if(t.hasUUID("owner"))return;
        int kind=t.getInt("kind");
        var pos=s.position();
        int depth=Math.max(2,t.getInt("seaDepth"));
        double clearR=kind==4?14.0:Math.max(18.0,t.getInt("length")*0.65+8.0);

        if(kind==2){
            // 2.3.0 Multi-stop cross-faction merchant route (short-haul small/med NEUTRAL, long-haul cross-faction med/large NEUTRAL, or ASTRAL exclusive capital runs)
            t.putString("mission","trade");
            var stops=t.getList("routeStops",Tag.TAG_STRING);
            if(stops.size()<2){
                var built=buildMerchantItinerary(l,chart,s,nearPort);
                stops=new ListTag();
                for(var st:built)stops.add(StringTag.valueOf(st.key()));
                t.put("routeStops",stops);
                int startIdx=nearPort!=null?0:Math.min(1,stops.size()-1);
                // 2.11.6 Scale simultaneous inbound/docked merchant cap with each port's dedicated berth count (Free Port handles more traffic!)
                if(nearPort!=null && stops.size()>=2){
                    int cap=Math.max(2,portBerthCapacity(nearPort)/2);
                    int inbound=0;
                    for(var other:Keel.all(l)){
                        if(other.id==s.id || other.tag.getBoolean("wreck") || other.tag.getInt("kind")!=2)continue;
                        if(nearPort.key().equals(other.tag.getString("destinationPort"))
                            || other.position().distanceToSqr(nearPort.anchorage().x(),65,nearPort.anchorage().z())<=160*160){
                            inbound++;
                        }
                    }
                    if(inbound>=cap)startIdx=1;
                }
                t.putInt("routeIdx",startIdx);
            }
            if(!stops.isEmpty()){
                int idx=Math.floorMod(t.getInt("routeIdx"),stops.size());
                var targetPort=siteByKey(chart,stops.getString(idx));
                var nextPort=siteByKey(chart,stops.getString((idx+1)%stops.size()));
                if(targetPort==null)targetPort=nearPort!=null?nearPort:chart.nearestPort(pos.x,pos.z,Double.POSITIVE_INFINITY);
                if(nextPort==null || nextPort.equals(targetPort))nextPort=pickTradeDestination(l,chart,s.nation(),targetPort,pos);
                if(targetPort!=null){
                    t.putString("routeA",targetPort.key());
                    if(nextPort!=null)t.putString("routeB",nextPort.key());
                    t.putInt("routeLeg",0);
                    setDestination(s,targetPort);
                    Exchange.loadMerchantCargoForPort(l,s,targetPort);
                    return;
                }
            }
        }else if(kind==3){
            // Warships split cleanly into Harbor Guard Duty (moored still at guard post) vs Fixed Patrol Circuit
            boolean guardDuty=nearPort!=null && (fleet==null || (fleet.mission==Polity.Mission.PATROL && (s.id&1)==0));
            if(guardDuty){
                t.putString("mission","guard");
                t.putString("guardPort",nearPort.key());
                t.putBoolean("guardStationed",false);
                setDestination(s,nearPort);
                return;
            }
            // Fixed multi-site territorial patrol circuit
            t.putString("mission","patrol_route");
            var loop=buildPatrolLoop(l,chart,s.nation(),pos);
            var list=new ListTag();
            for(var site:loop)list.add(StringTag.valueOf(site.key()));
            t.put("patrolLoop",list);
            t.putInt("patrolIndex",0);
            if(fleet!=null && (Math.abs(fleet.targetX-pos.x)>60 || Math.abs(fleet.targetZ-pos.z)>60)){
                order(s,"patrol",fleet.targetX,fleet.targetZ,0);
            }else if(!loop.isEmpty()){
                double[] pt=siteOffshorePoint(loop.getFirst());
                order(s,"patrol",pt[0],pt[1],0);
            }else{
                order(s,"patrol",t.getDouble("homeX"),t.getDouble("homeZ"),0);
            }
            return;
        }else if(kind==4){
            // Coastal fishing boat: fixed Home Port <-> Offshore Fishing Bank loop
            t.putString("mission","fish");
            var homeSite=nearPort!=null?nearPort:chart.nearestPort(pos.x,pos.z,360.0);
            double px=homeSite!=null?homeSite.anchorage().x():pos.x;
            double pz=homeSite!=null?homeSite.anchorage().z():pos.z;
            if(homeSite!=null)t.putString("homePort",homeSite.key());
            t.putDouble("portX",px);t.putDouble("portZ",pz);
            double[] bank=pickFixedBank(l,chart,px,pz,s.id,depth,14.0);
            t.putDouble("bankX",bank[0]);t.putDouble("bankZ",bank[1]);
            t.putInt("fishLeg",0); // 0 = head out to bank & anchor to fish, 1 = return to port to unload
            order(s,"patrol",bank[0],bank[1],0);
            return;
        }else if(kind==1){
            // Pirate raiders: follow assigned Corsair fleet objective or fixed open-sea trade-lane ambush route
            t.putString("mission","raid");
            double ax=pos.x,az=pos.z,bx=pos.x+90,bz=pos.z;
            if(fleet!=null && (Math.abs(fleet.targetX-pos.x)>50 || Math.abs(fleet.targetZ-pos.z)>50)){
                bx=fleet.targetX;bz=fleet.targetZ;
            }else{
                double ang=(Math.floorMod(s.id*37,360))*Math.PI/180.0;
                for(int k=0;k<8;k++){
                    double a=ang+k*(Math.PI/4.0);
                    double cx=pos.x+Math.cos(a)*145.0,cz=pos.z+Math.sin(a)*145.0;
                    if(chart.yardAt(cx,cz,t.getInt("length")*.6)==null && openSeaClear(l,chart,cx,cz,depth,clearR)){
                        bx=cx;bz=cz;break;
                    }
                }
            }
            t.putDouble("raidAX",ax);t.putDouble("raidAZ",az);
            t.putDouble("raidBX",bx);t.putDouble("raidBZ",bz);
            t.putInt("raidLeg",1);
            order(s,"patrol",bx,bz,0);
            return;
        }
        order(s,"patrol",t.getDouble("homeX"),t.getDouble("homeZ"),0);
    }

    /** Checks whether a candidate berth/guard coordinate is already occupied or claimed by another active ship. */
    private static double radius(Keel ship){
        return ship==null?12:Math.hypot(ship.tag.getInt("length"),ship.tag.getInt("width"))*.5;
    }

    static boolean berthSpotOccupied(ServerLevel l,int selfId,double x,double z,double minClear){
        var fleet=Keel.all(l);
        double own=radius(Keel.byId(fleet,selfId));
        for(var other:fleet){
            if(other.id==selfId)continue;
            var t=other.tag;
            double need=Math.max(minClear,own+radius(other)+7);
            var pos=other.position();
            if(Math.hypot(pos.x-x,pos.z-z)<need)return true;
            if(!t.hasUUID("owner") && !t.getBoolean("wreck") && t.getBoolean("reservedBerth")
                    && t.getString("mode").equals("patrol")
                    && Math.hypot(t.getDouble("x")-x,t.getDouble("z")-z)<need)return true;
        }
        return false;
    }

    // Long-distance voyages target the approach, never reserve a pier across the ocean.
    static void setDestination(Keel ship,WorldChart.Site port){
        var a=port.anchorage();
        order(ship,"patrol",a.x(),a.z(),0);
        ship.tag.putString("destinationPort",port.key());
        if("trade".equals(ship.tag.getString("mission")))MerchantRoute.select(ship.tag,port);
        ship.tag.remove("aiStuckTick");
    }

    static boolean approachPort(Keel ship,WorldChart chart,boolean guard,long tick){
        var t=ship.tag;
        var phase=HarborDispatch.phaseOf(ship);
        // Layer 2: Never re-berth or block a ship currently executing a priority harbor departure!
        if(phase==HarborDispatch.HarborPhase.DEPART_CLEAR)return true;
        var q=ship.position();
        var port=siteByKey(chart,t.getString("destinationPort"));
        if(port==null){
            // Pre-2.4.5 saves have itinerary keys but no explicit destination.
            port=siteByKey(chart,t.getString(guard?"guardPort":t.getInt("routeLeg")==1?"routeB":"routeA"));
            if(port==null)port=chart.nearestPort(t.getDouble("x"),t.getDouble("z"),300);
            if(port==null)return false;
            setDestination(ship,port);
        }
        double distance=Math.hypot(q.x-port.dockX(),q.z-port.landing());
        if(distance>HarborDispatch.controlRadius(port)+45 && phase==HarborDispatch.HarborPhase.OPEN_SEA)return true;
        if(t.getBoolean("reservedBerth") && phase!=HarborDispatch.HarborPhase.HOLDING_OUTER){
            if((tick+ship.id)%12!=0)return true;
            double x=t.getDouble("berthX"),z=t.getDouble("berthZ");
            if(!berthSpotOccupied(ship.level,ship.id,x,z,guard?34:28)
                    && openSeaClear(ship.level,chart,x,z,Math.max(2,t.getInt("seaDepth")),Math.max(14,radius(ship)+2)))return true;
        }
        HarborDispatch.hold(ship,port,tick);
        Vec3 point=HarborDispatch.holdingPoint(ship,port);
        if(q.subtract(point).horizontalDistanceSqr()<=10*10){
            if(!t.getBoolean("anchored"))lockAnchor(ship);
            return false;
        }
        if(t.getBoolean("anchored"))raiseAnchor(ship);
        return true;
    }

    // 2.11.7 Dock-coupled close berths matched directly to each redesigned open harbor's pier geometry (all >= 46b apart!)
    // Free Port (3 wide piers at x=-80, 0, +80, z=32..68 -> 74b wide open bays, bank/arena relocated): 10 close berths!
    private static final int[][] FREEPORT_BERTH_SLOTS={
        {-40,82}, {40,82}, {-88,96}, {0,106}, {-44,132}, {44,132},
        {-96,144}, {0,154}, {-142,138}, {60,178}
    };
    // Iron Forge Port (3 wide industrial piers at x=-76, 0, +76, z=28..62 -> 70b wide open bays): 7 close berths!
    private static final int[][] FOUNDRY_BERTH_SLOTS={
        {-38,80}, {38,80}, {-84,98}, {0,108}, {-44,132}, {44,132}, {-92,146}
    };
    // Standard Capitals (piers end z=56..86, wide dredged mouth): 6-7 close berths!
    private static final int[][] CAPITAL_BERTH_SLOTS={
        {-42,108}, {12,112}, {-96,112}, {-64,152}, {-12,158}, {-118,154}, {46,154}
    };
    // Astral Sanctum (star pier ends z=94): 4 berths
    private static final int[][] ASTRAL_CAPITAL_SLOTS={
        {-42,118}, {14,122}, {-96,122}, {-42,166}
    };
    // Towns (center pier ends z=44..48, side jetties z=34..36, Marine Arena moved to (-62, 56)): 4 close berths!
    private static final int[][] TOWN_BERTH_SLOTS={
        {-6,78}, {-54,104}, {-8,128}, {-102,116}
    };
    // Resource Islands (pier ends z=84): 3 close berths!
    private static final int[][] RESOURCE_BERTH_SLOTS={
        {-46,116}, {46,116}, {0,146}
    };

    /** 2.11.7 Returns dedicated local (lx, lz) mooring berth coordinates matched to each port's redesigned pier layout & capacity. */
    static int[][] portBerthOffsets(WorldChart.Site port){
        if(port==null)return TOWN_BERTH_SLOTS;
        if(port.resource())return RESOURCE_BERTH_SLOTS;
        if(!port.capital())return TOWN_BERTH_SLOTS;
        return switch(port.style()){
            case NEUTRAL -> FREEPORT_BERTH_SLOTS; // 自由港商贸枢纽：10 个贴港宽阔泊位
            case FOUNDRY -> FOUNDRY_BERTH_SLOTS;  // 铁炉工业大港：7 个工业栈桥宽泊位
            case SOUTHERN, SAKURA, WINDMILL, SAFFRON -> CAPITAL_BERTH_SLOTS; // 主要海贸主城：7 个泊位
            case ASTRAL -> ASTRAL_CAPITAL_SLOTS;  // 天驱总坛：4 个泊位
            default -> Arrays.copyOf(CAPITAL_BERTH_SLOTS,6); // 诺斯/南洋/黑湾主城：6 个泊位
        };
    }

    static int portBerthCapacity(WorldChart.Site port){
        return portBerthOffsets(port).length;
    }

    /** 2.11.7 Assigns a dock-coupled, snag-free dedicated berth slot clear of piers, relocated Marine Arena & Shipyard. */
    static double[] merchantBerthPoint(ServerLevel l,WorldChart chart,WorldChart.Site port,int shipId,int depth){
        return merchantBerthPoint(l,chart,port,shipId,depth,null,null);
    }

    static double[] merchantBerthPoint(ServerLevel l,WorldChart chart,WorldChart.Site port,Keel ship,List<Keel> fleet,int depth){
        return merchantBerthPoint(l,chart,port,ship.id,depth,ship,fleet);
    }

    private static double[] merchantBerthPoint(ServerLevel l,WorldChart chart,WorldChart.Site port,int shipId,int depth,
                                                Keel approaching,List<Keel> fleet){
        var yard=port.yard();
        int[][] slots=portBerthOffsets(port);
        int count=slots.length;
        int inner=Math.min(count,4);
        int start=Math.floorMod(shipId,inner);
        double radius=Math.max(14,radius(Keel.byId(Keel.all(l),shipId))+2);
        // Relocated Marine Arena / Tournament Ship exclusion zone via canonical Waterfront.arenaLocalPos
        boolean waterArena=!port.resource() && Tournaments.arenaTheme(port)!=Tournaments.ArenaTheme.LAND_PIT;
        int[] aSpec=waterArena?Waterfront.arenaLocalPos(port):null;
        double arenaX=waterArena?port.x()+port.rotateX(aSpec[0],aSpec[1]):0;
        double arenaZ=waterArena?port.z()+port.rotateZ(aSpec[0],aSpec[1]):0;
        double arenaR=waterArena?(aSpec[2]+3.0+radius*0.75):0;
        // Prefer inner dock-side slots first (nearest clear berth when approaching, else rotated by shipId), then second-row commercial slots
        Vec3 approachPos=approaching!=null?approaching.position():null;
        for(int pass=0;pass<2;pass++){
            int from=pass==0?0:inner;
            int len=pass==0?inner:count-inner;
            if(len<=0)continue;
            int off=pass==0?start:Math.floorMod(shipId,len);
            double[] best=null;
            double bestDistSq=Double.POSITIVE_INFINITY;
            for(int k=0;k<len;k++){
                int[] slot=slots[from+(off+k)%len];
                double mx=port.x()+port.rotateX(slot[0],slot[1]);
                double mz=port.z()+port.rotateZ(slot[0],slot[1]);
                if(waterArena && Math.hypot(mx-arenaX,mz-arenaZ)<arenaR)continue;
                if(yard.contains(mx,mz,Math.max(18,radius)) || !openSeaClear(l,chart,mx,mz,Math.max(2,depth),radius))continue;
                if(berthSpotOccupied(l,shipId,mx,mz,34.0))continue;
                if(approaching!=null && !HarborDispatch.isApproachCorridorClear(approaching,port,mx,mz,fleet))continue;
                if(approachPos==null)return new double[]{mx,mz};
                double d2=(mx-approachPos.x)*(mx-approachPos.x)+(mz-approachPos.z)*(mz-approachPos.z);
                if(d2<bestDistSq){
                    bestDistSq=d2;
                    best=new double[]{mx,mz};
                }
            }
            if(best!=null)return best;
        }
        return null;
    }

    /** 2.11.7 Guard warships station cleanly on the outer harbor screen just seaward of merchant berths. */
    static double[] pickGuardPost(ServerLevel l,WorldChart chart,WorldChart.Site port,int shipId,int depth,double clearR){
        var berth=port.anchorage();
        var yard=port.yard();
        double dockX=port.dockX(),dockZ=port.landing();
        double dx=berth.x()-dockX,dz=berth.z()-dockZ;
        double d=Math.max(1.0,Math.hypot(dx,dz));
        double ux=dx/d,uz=dz/d;
        double minDockDist=port.capital()?172.0:142.0;
        double outerX=berth.x()+ux*42.0,outerZ=berth.z()+uz*42.0;
        double baseAng=Math.floorMod(shipId*137,360)*Math.PI/180.0;
        for(double r:new double[]{Math.max(20.0,Math.min(berth.radius()*0.62,32.0)),48.0}){
            for(int i=0;i<12;i++){
                double a=baseAng+i*(Math.PI/6.0);
                double gx=outerX+Math.cos(a)*r,gz=outerZ+Math.sin(a)*r;
                if(Math.hypot(gx-dockX,gz-dockZ)<minDockDist)continue;
                if(yard.contains(gx,gz,Math.max(18,clearR)) || !openSeaClear(l,chart,gx,gz,depth,clearR))continue;
                if(!berthSpotOccupied(l,shipId,gx,gz,34.0))return new double[]{gx,gz};
            }
        }
        return null;
    }

    /** 2.0.0 Proactive anti-jam check: returns true if the forward corridor ahead is blocked by dock/shoal/hull. */
    static boolean tightGapAhead(Keel ship,List<Keel> ships,WorldChart chart,Vec3 origin,double yaw,double ahead){
        return routeBlocked(ship,ships,chart,origin,yaw,ahead*0.72);
    }

    /** 2.0.0 Corsair & Commerce vessels actively disengage and flee when outgunned or damaged! */
    static boolean shouldFleeCombat(Keel self,Keel foe){
        if(self==null || foe==null || self.tag.hasUUID("owner"))return false;
        if(self.level.getGameTime()<self.tag.getLong("postBoardFleeUntil"))return true;
        boolean corsair=self.pirate() || self.nation()==IslandLayout.HarborStyle.CORSAIR;
        boolean commerce=self.nation()==IslandLayout.HarborStyle.NEUTRAL;
        if(!corsair && !commerce)return false;
        int myHp=self.percent();
        if(myHp<48)return true;
        int myLen=self.tag.getInt("length"),foeLen=foe.tag.getInt("length");
        if(foeLen>=myLen+10 && myHp<78)return true;
        return commerce && myHp<62 && foe.percent()>myHp+15;
    }

    private static double[] pickFixedBank(ServerLevel l,WorldChart chart,double px,double pz,int shipId,int depth,double clearR){
        double baseAng=Math.floorMod(shipId*97,360)*Math.PI/180.0;
        // 2.0.0 Mid/far-sea offshore fishing banks (160..240 blocks out, clear of harbors!)
        for(double dist:new double[]{185.0,230.0,155.0}){
            for(int i=0;i<12;i++){
                double a=baseAng+i*(Math.PI/6.0);
                double bx=px+Math.cos(a)*dist,bz=pz+Math.sin(a)*dist;
                if(chart.yardAt(bx,bz,24)==null && openSeaClear(l,chart,bx,bz,depth,clearR)){
                    return new double[]{bx,bz};
                }
            }
        }
        return new double[]{px+Math.cos(baseAng)*170.0,pz+Math.sin(baseAng)*170.0};
    }

    private static List<WorldChart.Site> buildPatrolLoop(ServerLevel l,WorldChart chart,IslandLayout.HarborStyle nation,Vec3 pos){
        if(nation==null || nation==IslandLayout.HarborStyle.WILD)return List.of();
        var realms=Realms.get(l);
        var list=new ArrayList<WorldChart.Site>();
        for(var p:chart.ports()){
            var owner=realms.owner(chart,p);
            if(owner!=null && owner.flag()==nation)list.add(p);
        }
        for(var r:chart.resources){
            var owner=realms.owner(chart,r);
            if(owner!=null && owner.flag()==nation)list.add(r);
        }
        if(list.isEmpty())return list;
        // Order deterministically by distance/angle around current position so the circuit never zigzags
        list.sort(Comparator.comparingDouble(s->Math.hypot(s.dockX()-pos.x,s.landing()-pos.z)));
        if(list.size()>4)list=new ArrayList<>(list.subList(0,4));
        return list;
    }

    private static void patrol(Keel s,WorldChart chart){
        var t=s.tag;
        String mission=t.getString("mission");
        if(mission.isEmpty() && !t.hasUUID("owner")){
            assignMission(s.level,chart,s,chart.portNear(Mth.floor(s.position().x),Mth.floor(s.position().z)),null);
            return;
        }
        switch(mission){
            case "trade" -> {
                var from=MerchantRoute.target(chart,t);
                var next=MerchantRoute.after(chart,t,from);
                if(next==null)next=pickTradeDestination(s.level,chart,s.nation(),from,s.position());
                if(next!=null)setDestination(s,next);
                else {
                    MerchantRoute.remember(t,null);
                    t.putLong("patrolRestUntil",WorldTime.now(s.level)+200);
                    lockAnchor(s);
                }
                return;
            }
            case "guard" -> {
                t.putDouble("x",t.getDouble("guardX"));
                t.putDouble("z",t.getDouble("guardZ"));
                return;
            }
            case "patrol_route" -> {
                var loop=t.getList("patrolLoop",Tag.TAG_STRING);
                if(!loop.isEmpty()){
                    int nextIdx=(t.getInt("patrolIndex")+1)%loop.size();
                    t.putInt("patrolIndex",nextIdx);
                    var nextSite=siteByKey(chart,loop.getString(nextIdx));
                    if(nextSite!=null){
                        double[] pt=siteOffshorePoint(nextSite);
                        t.putDouble("x",pt[0]);t.putDouble("z",pt[1]);
                        return;
                    }
                }
                var nextSite=pickFactionPatrolSite(s.level,chart,s.nation(),s.position(),t.getString("patrolSite"));
                if(nextSite!=null){
                    t.putString("patrolSite",nextSite.key());
                    double[] pt=siteOffshorePoint(nextSite);
                    t.putDouble("x",pt[0]);t.putDouble("z",pt[1]);
                    return;
                }
            }
            case "fish" -> {
                int nextLeg=t.getInt("fishLeg")==0?1:0;
                t.putInt("fishLeg",nextLeg);
                if(nextLeg==0){
                    t.putDouble("x",t.getDouble("bankX"));t.putDouble("z",t.getDouble("bankZ"));
                }else{
                    t.putDouble("x",t.getDouble("portX"));t.putDouble("z",t.getDouble("portZ"));
                }
                return;
            }
            case "raid" -> {
                int nextLeg=t.getInt("raidLeg")==0?1:0;
                t.putInt("raidLeg",nextLeg);
                if(nextLeg==0){
                    t.putDouble("x",t.getDouble("raidAX"));t.putDouble("z",t.getDouble("raidAZ"));
                }else{
                    t.putDouble("x",t.getDouble("raidBX"));t.putDouble("z",t.getDouble("raidBZ"));
                }
                return;
            }
        }
        // Fallback only for legacy saves lacking a mission tag
        double homeX=t.getDouble("homeX"),homeZ=t.getDouble("homeZ");
        patrolPoint(s,chart,homeX,homeZ,70);
    }
    /** 2.3.0 Builds a multi-stop merchant itinerary: short-haul regional, long-haul cross-faction, or Astral Sanctum <-> Capitals. */
    static List<WorldChart.Site> buildMerchantItinerary(ServerLevel l,WorldChart chart,Keel ship,WorldChart.Site nearPort){
        var out=new ArrayList<WorldChart.Site>();
        int routeTier=ship.tag.getInt("routeTier");
        boolean astral=ship.tag.getBoolean("astralMerchant") || routeTier==2 || ship.nation()==IslandLayout.HarborStyle.ASTRAL;
        if(astral){
            var sanctum=chart.capitals.stream().filter(c->c.style()==IslandLayout.HarborStyle.ASTRAL).findFirst().orElse(null);
            var caps=chart.capitals.stream().filter(c->c.style()!=IslandLayout.HarborStyle.CORSAIR && c.style()!=IslandLayout.HarborStyle.ASTRAL).toList();
            if(sanctum!=null && !caps.isEmpty()){
                int seed=Math.floorMod(ship.id*17+3,caps.size());
                var capA=caps.get(seed);
                var capB=caps.get((seed+2)%caps.size());
                if(nearPort!=null && !nearPort.equals(sanctum)){
                    out.add(nearPort);out.add(sanctum);out.add(capA.equals(nearPort)?capB:capA);
                }else{
                    out.add(sanctum);out.add(capA);
                    if(!capB.equals(capA)){out.add(sanctum);out.add(capB);}
                }
                return out;
            }
        }
        var ports=chart.ports().stream().filter(s->s.style()!=IslandLayout.HarborStyle.CORSAIR && s.style()!=IslandLayout.HarborStyle.ASTRAL).toList();
        if(ports.isEmpty())return out;
        var startPick=nearPort!=null && nearPort.style()!=IslandLayout.HarborStyle.CORSAIR && nearPort.style()!=IslandLayout.HarborStyle.ASTRAL
            ?nearPort:chart.nearestPort(ship.position().x,ship.position().z,Double.POSITIVE_INFINITY);
        final var start=startPick!=null?startPick:ports.getFirst();
        out.add(start);
        if(routeTier==0){
            // Short-haul regional loop (2-3 nearby ports)
            var near=ports.stream().filter(p->!p.equals(start)
                && Math.hypot(p.dockX()-start.dockX(),p.landing()-start.landing())<=2200.0)
                .sorted(Comparator.comparingDouble(p->Math.hypot(p.dockX()-start.dockX(),p.landing()-start.landing()))).toList();
            for(int i=0;i<Math.min(2,near.size());i++)out.add(near.get(i));
        }else{
            // Long-haul cross-faction multi-port loop (3-4 different factions!)
            var used=new HashSet<IslandLayout.HarborStyle>();
            used.add(start.style());
            var caps=new ArrayList<>(chart.capitals.stream()
                .filter(c->c.style()!=IslandLayout.HarborStyle.CORSAIR && c.style()!=IslandLayout.HarborStyle.ASTRAL && !c.equals(start)).toList());
            Collections.shuffle(caps,new Random(SeaTerrain.mix(l.getSeed(),ship.id,97)));
            for(var c:caps){
                if(out.size()>=4)break;
                if(used.add(c.style()))out.add(c);
            }
        }
        if(out.size()<2){
            var fallback=pickTradeDestination(l,chart,IslandLayout.HarborStyle.NEUTRAL,start,ship.position());
            if(fallback!=null)out.add(fallback);
        }
        return out;
    }

    static final int ASTRAL_BOARD_GRACE_TICKS = 200; // 2.13.1: 10 seconds to leave an Astral vessel before crew attacks
    static final int ASTRAL_BOARD_STANDING = 25;     // 2.13.1: Astral standing >= 25 (or Sanctum discovered) grants free deck access

    private static final class AstralBoardState {
        int shipId;
        long enterTick;
        boolean hostile;
        long hostileUntil;
    }

    private static final Map<UUID, AstralBoardState> ASTRAL_BOARD = new HashMap<>();

    static boolean isAstralNpcShip(Keel ship) {
        return ship != null && !ship.tag.hasUUID("owner") && !ship.tag.getBoolean("wreck")
            && (ship.tag.getBoolean("astralMerchant") || ship.nation() == IslandLayout.HarborStyle.ASTRAL);
    }

    /** 2.13.1 Players may freely board Astral vessels once they discover the Astral HQ, join Astral, or reach Astral standing >= 25. */
    static boolean canBoardAstralShip(ServerLevel l, ServerPlayer p) {
        if (p == null || p.isCreative() || p.isSpectator()) return true;
        if (Campaign.astralDiscovered(p)) return true;
        var realms = Realms.get(l);
        return realms.faction(p.getUUID()) == IslandLayout.HarborStyle.ASTRAL
            || realms.standing(p.getUUID(), IslandLayout.HarborStyle.ASTRAL) >= ASTRAL_BOARD_STANDING;
    }

    /** 2.13.1 True when an unpermitted player ignored the 10-second Astral deck warning and crew is actively attacking them. */
    static boolean isAstralDeckHostile(ServerLevel l, Keel ship, net.minecraft.world.entity.player.Player p) {
        if (l == null || ship == null || !(p instanceof ServerPlayer sp) || !isAstralNpcShip(ship)) return false;
        if (canBoardAstralShip(l, sp)) return false;
        var st = ASTRAL_BOARD.get(sp.getUUID());
        return st != null && st.shipId == ship.id && st.hostile && l.getGameTime() < st.hostileUntil;
    }

    static void clearAstralBoardState(UUID playerId) {
        if (playerId != null) ASTRAL_BOARD.remove(playerId);
    }

    /**
     * 2.13.1 Replaces the old Astral teleport ward ("护船星阵"):
     * warns unpermitted boarders to leave within 10 seconds, then alerts crew to attack if they refuse.
     * Returns 0 = permitted/clear, 1 = warning countdown active, 2 = hostile crew attacking.
     */
    static int tickAstralBoardTrespass(ServerLevel l, ServerPlayer p, Keel ship, long now, boolean aboard) {
        if (l == null || p == null || !isAstralNpcShip(ship)) return 0;
        UUID uid = p.getUUID();
        if (canBoardAstralShip(l, p)) {
            var st = ASTRAL_BOARD.get(uid);
            if (st != null && st.shipId == ship.id) ASTRAL_BOARD.remove(uid);
            return 0;
        }
        var st = ASTRAL_BOARD.get(uid);
        if (!aboard) {
            if (st != null && st.shipId == ship.id) {
                if (!st.hostile) {
                    ASTRAL_BOARD.remove(uid);
                    msg(p, "✦ 你已离开天驱舰船甲板，天驱船员收起了戒备。");
                } else if (now >= st.hostileUntil) {
                    ASTRAL_BOARD.remove(uid);
                }
            }
            return 0;
        }
        if (st == null || st.shipId != ship.id) {
            st = new AstralBoardState();
            st.shipId = ship.id;
            st.enterTick = now;
            st.hostile = false;
            st.hostileUntil = 0L;
            ASTRAL_BOARD.put(uid, st);
            l.playSound(null, p.blockPosition(), SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.BLOCKS, 1.0f, 0.9f);
            msg(p, "⚠ 天驱船员厉声警告：此乃天驱隐修会舰船，请于 10 秒内下船！否则船员将发动攻击（发现天驱总坛或天驱好感 ≥ "
                + ASTRAL_BOARD_STANDING + " 可自由登船）。");
            return 1;
        }
        if (!st.hostile && now - st.enterTick >= ASTRAL_BOARD_GRACE_TICKS) {
            st.hostile = true;
            st.hostileUntil = now + 600L;
            ship.tag.putLong("engagedUntil", Math.max(ship.tag.getLong("engagedUntil"), now + 600L));
            ship.tag.putLong("astralTrespassUntil", now + 600L);
            l.playSound(null, p.blockPosition(), SoundEvents.BELL_RESONATE, SoundSource.HOSTILE, 1.0f, 1.15f);
            msg(p, "⚔ 你在 10 秒内未离开天驱甲板，天驱船员已拔刃催动秘术向你发动攻击！");
            return 2;
        }
        if (st.hostile) {
            st.hostileUntil = now + 400L;
            ship.tag.putLong("engagedUntil", Math.max(ship.tag.getLong("engagedUntil"), now + 400L));
            ship.tag.putLong("astralTrespassUntil", now + 400L);
            return 2;
        }
        return 1;
    }

    private static WorldChart.Site pickTradeDestination(ServerLevel l,WorldChart chart,IslandLayout.HarborStyle nation,
        WorldChart.Site exclude,Vec3 pos){
        var realms=Realms.get(l);
        WorldChart.Site best=null;
        double bestScore=Double.POSITIVE_INFINITY;
        for(var port:chart.ports()){
            if(port==exclude)continue;
            var owner=realms.owner(chart,port);
            if(nation!=null && owner!=null && realms.hostileAtSea(nation,owner.flag()))continue;
            double d=Math.hypot(port.anchorage().x()-pos.x,port.anchorage().z()-pos.z);
            if(d<140 || d>1600)continue;
            double score=d*(0.7+l.random.nextDouble()*0.6);
            if(score<bestScore){bestScore=score;best=port;}
        }
        return best;
    }
    private static WorldChart.Site pickFactionPatrolSite(ServerLevel l,WorldChart chart,IslandLayout.HarborStyle nation,
        Vec3 pos,String previousKey){
        if(nation==null || nation==IslandLayout.HarborStyle.WILD)return null;
        var realms=Realms.get(l);
        var candidates=new ArrayList<WorldChart.Site>();
        for(var p:chart.ports()){
            var owner=realms.owner(chart,p);
            if(owner!=null && owner.flag()==nation && !p.key().equals(previousKey))candidates.add(p);
        }
        for(var r:chart.resources){
            var owner=realms.owner(chart,r);
            if(owner!=null && owner.flag()==nation && !r.key().equals(previousKey))candidates.add(r);
        }
        if(candidates.isEmpty())return null;
        candidates.sort(Comparator.comparingDouble(s->Math.hypot(s.dockX()-pos.x,s.landing()-pos.z)));
        return candidates.get(l.random.nextInt(Math.min(3,candidates.size())));
    }
    private static void patrolPoint(Keel s,WorldChart chart,double x,double z,int radius){
        var pos=s.position();
        Vec3 fallback=null,openFallback=null;
        double margin=s.tag.getInt("length")*.53;
        int depth=Math.max(2,s.tag.getInt("seaDepth"));
        double clearR=s.tag.getInt("kind")==4?14.0:Math.max(18.0,s.tag.getInt("length")*0.65+8.0);
        for(int i=0;i<20;i++){
            double angle=s.level.random.nextDouble()*2*Math.PI;
            double range=radius*(.35+.55*s.level.random.nextDouble());
            var point=new Vec3(x+Math.cos(angle)*range,pos.y,z+Math.sin(angle)*range);
            var delta=point.subtract(pos);
            if(delta.lengthSqr()<16 || chart.yardAt(point.x,point.z,margin)!=null)continue;
            double yaw=Math.atan2(delta.x,-delta.z);
            if(blockedAlong(s,point,yaw,0))continue;
            boolean wideOpen=openSeaClear(s.level,chart,point.x,point.z,depth,clearR);
            if(fallback==null)fallback=point;
            if(wideOpen && openFallback==null)openFallback=point;
            Vec3 start=pos;
            boolean clear=true;
            double previous=0;
            for(double fraction:new double[]{.33,.67,1.0}){
                Vec3 end=pos.lerp(point,fraction);
                if(entersYard(chart,start,end,margin) || blockedAlong(s,start,yaw,delta.length()*(fraction-previous))){
                    clear=false;
                    break;
                }
                start=end;
                previous=fraction;
            }
            if(clear && wideOpen){openFallback=point;break;}
            if(clear && fallback==null)fallback=point;
        }
        Vec3 chosen=openFallback!=null?openFallback:fallback;
        if(chosen!=null){
            s.tag.putDouble("x",chosen.x);s.tag.putDouble("z",chosen.z);
        }
    }

    /** 1.5.0 Tactical boarding evaluation: raiders, crew-advantaged warships, or low-ammo vessels close in to grapple & board! */
    static boolean shouldAttemptBoarding(Keel self,Keel foe,List<CompoundTag> myCrew,List<CompoundTag> foeCrew){
        if(self==null || foe==null || self==foe)return false;
        if(self.tag.getBoolean("wreck") || foe.tag.getBoolean("wreck"))return false;
        if(self.tag.getInt("boarding")>0 || foe.tag.getInt("boarding")>0)return false;
        long now=self.level.getGameTime();
        if(now<self.tag.getLong("boardCooldownUntil") || now<foe.tag.getLong("boardCooldownUntil"))return false;
        if(now<self.tag.getLong("postBoardFleeUntil"))return false;
        if(!self.tag.hasUUID("owner") && self.tag.getInt("kind")==2)return false; // peaceful merchants flee, never board
        if(self.percent()<28)return false;
        int myAlive=Watch.aliveCrew(myCrew);
        int foeAlive=Watch.aliveCrew(foeCrew);
        if(myAlive<3)return false;
        double dist=self.position().distanceTo(foe.position());
        double closeRange=(self.tag.getInt("width")+foe.tag.getInt("width"))*0.5+14.0;
        var style=self.nation();
        boolean raider=self.pirate() || style==IslandLayout.HarborStyle.CORSAIR
            || style==IslandLayout.HarborStyle.NORTHERN || style==IslandLayout.HarborStyle.WINDMILL;
        if(self.level.getGameTime()-self.tag.getLong("born")<140)return false;
        if(raider && myAlive>=Math.max(3,(int)(foeAlive*0.90)))return true;
        if(myAlive>=4 && myAlive>=foeAlive*1.25)return true;
        if(self.tag.getInt("ammo")<6 && myAlive>=Math.max(3,foeAlive))return true;
        return dist<=closeRange && myAlive>=foeAlive;
    }

    static boolean boardable(Keel ship,long tick){
        var t=ship.tag;
        return !t.getBoolean("wreck") && !t.getBoolean("underConstruction") && !t.getBoolean("expressDone")
            && t.getInt("boarding")==0 && !astralDash(ship,tick)
            && tick>=t.getLong("boardCooldownUntil");
    }

    private static Vec3 alongside(Keel ship,Keel foe){
        var offset=ship.position().subtract(foe.position());
        double side=offset.dot(foe.right)>=0?1:-1;
        double beam=(ship.tag.getInt("width")+foe.tag.getInt("width"))*.5+4.5;
        return foe.position().add(foe.right.scale(side*beam));
    }

    private static void planCourse(Keel ship,List<Keel> ships,WorldChart chart,Vec3 origin,double curYaw,
        double desiredYaw,double distance,long tick){
        var t=ship.tag;
        double ahead=t.getInt("length")*.58+11;
        boolean directClear=!routeBlocked(ship,ships,chart,origin,desiredYaw,ahead*1.35);
        double directOpenPen=directClear?waterOpennessPenalty(ship,origin,desiredYaw,ahead):99.0;
        // Fast open-water path: only commit straight ahead when both clear AND wide open (not heading into a small bay/nook)!
        if(directClear && directOpenPen<0.75){
            t.remove("aiCourseSide");
            t.remove("aiEscapeUntil");
            t.remove("aiEscapeSide");
            t.putDouble("aiCourseYaw",desiredYaw);
            t.putDouble("aiBaseSpeed",Math.min(1,distance/16));
            return;
        }
        double bestCost=Double.POSITIVE_INFINITY,bestYaw=curYaw,bestSpeed=0;
        int lastSide=t.getInt("aiCourseSide"),bestSide=0;
        for(int offset:COURSE_OFFSETS){
            double ray=desiredYaw+Math.toRadians(offset);
            if(offset==0 && !directClear && routeBlocked(ship,ships,chart,origin,ray,ahead*.65))continue;
            if(offset!=0 && routeBlocked(ship,ships,chart,origin,ray,ahead*.65))continue;
            boolean shortRoute=offset==0?!directClear:routeBlocked(ship,ships,chart,origin,ray,ahead*1.35);
            double openPen=offset==0 && directClear?directOpenPen:waterOpennessPenalty(ship,origin,ray,ahead);
            int side=Integer.signum(offset);
            double cost=Math.abs(angleDiff(ray,desiredYaw))+.25*Math.abs(angleDiff(ray,curYaw))+openPen*0.72;
            if(side!=0 && lastSide!=0 && side!=lastSide)cost+=.55;
            if(shortRoute)cost+=Math.PI;
            // In confined water, favor a turn with room to rejoin the route past the obstacle.
            if(offset!=0 && !shortRoute && directOpenPen>=.75){
                Vec3 exit=origin.add(Math.sin(ray)*ahead,0,-Math.cos(ray)*ahead);
                if(blockedAlong(ship,exit,desiredYaw,ahead*.65))cost+=.48;
            }
            if(cost>=bestCost)continue;
            bestCost=cost;
            bestYaw=ray;
            bestSide=side;
            bestSpeed=Math.min(1,distance/16)*(shortRoute?.45:(openPen>=2.0?.65:1));
            // 2.4.1 Early-exit once a clean open-water slight turn (<=42 deg) is verified — cuts ~75% ray block lookups!
            if(!shortRoute && openPen<0.75 && Math.abs(offset)<=42 && cost<.56)break;
        }
        if(bestCost==Double.POSITIVE_INFINITY){
            if(tick>=t.getLong("aiEscapeUntil")){
                // Pick the most open-sea escape heading instead of blindly turning into a cove wall!
                double bestEscapePen=Double.POSITIVE_INFINITY;
                int chosenSide=lastSide!=0?lastSide:(angleDiff(desiredYaw,curYaw)<0?-1:1);
                double chosenYaw=curYaw+chosenSide*Math.toRadians(95);
                for(int deg:new int[]{75,-75,115,-115,155,-155}){
                    double cand=curYaw+Math.toRadians(deg);
                    double pen=waterOpennessPenalty(ship,origin,cand,ahead)+(routeBlocked(ship,ships,chart,origin,cand,ahead*.65)?4.0:0.0);
                    if(pen<bestEscapePen){
                        bestEscapePen=pen;
                        chosenSide=Integer.signum(deg);
                        chosenYaw=cand;
                    }
                }
                t.putInt("aiEscapeSide",chosenSide);
                t.putLong("aiEscapeUntil",tick+24);
                bestYaw=chosenYaw;
            }else bestYaw=t.getDouble("aiCourseYaw");
            bestSide=t.getInt("aiEscapeSide");
            if(t.getLong("aiEscapeUntil")-tick>8
                && !routeBlocked(ship,ships,chart,origin,curYaw+Math.PI,ahead*.65))bestSpeed=-.22;
        }else{
            t.remove("aiEscapeUntil");
            t.remove("aiEscapeSide");
        }
        if(bestSide!=0)t.putInt("aiCourseSide",bestSide);
        t.putDouble("aiCourseYaw",bestYaw);
        t.putDouble("aiBaseSpeed",bestSpeed);
    }
    private static final int ASTRAL_COLOR=0xc1a2ff;
    private static final DustParticleOptions ASTRAL_MIST_DUST=new DustParticleOptions(new Vector3f(.66f,.52f,1f),2.4f);
    private static final DustParticleOptions ASTRAL_TRAIL_DUST=new DustParticleOptions(new Vector3f(.62f,.32f,.94f),1.8f);
    private static final DustParticleOptions ASTRAL_TRAIL_GOLD=new DustParticleOptions(new Vector3f(1f,.76f,.28f),1.4f);

    static boolean astralMist(Keel ship,long now){
        return now<ship.tag.getLong("astralMistUntil");
    }
    static boolean astralDash(Keel ship,long now){
        return now<ship.tag.getLong("astralDashUntil");
    }

    private static void mistParticles(ServerLevel level,List<ServerPlayer> viewers,ParticleOptions particle,
                                      Vec3 point,int count,double spreadX,double spreadY,double spreadZ,double speed){
        for(var viewer:viewers)
            level.sendParticles(viewer,particle,true,point.x,point.y,point.z,count,spreadX,spreadY,spreadZ,speed);
    }

    private static void emitAstralMist(ServerLevel level,Keel ship,boolean burst){
        var center=ship.position();
        var viewers=level.players().stream().filter(p->p.distanceToSqr(center)<96*96).toList();
        if(viewers.isEmpty())return;
        double halfLength=ship.tag.getInt("length")*.48;
        double halfWidth=ship.tag.getInt("width")*.55;
        double spreadX=Math.hypot(ship.forward.x*halfLength/6,ship.right.x*halfWidth*.35);
        double spreadZ=Math.hypot(ship.forward.z*halfLength/6,ship.right.z*halfWidth*.35);
        double sea=IslandLayout.SEA_LEVEL+1;
        int density=burst?2:1;
        for(int section=-3;section<=3;section++)for(int lane=-1;lane<=1;lane++){
            var point=center.add(ship.forward.scale(section*halfLength/3)).add(ship.right.scale(lane*halfWidth));
            mistParticles(level,viewers,ParticleTypes.CLOUD,point.with(net.minecraft.core.Direction.Axis.Y,sea+.5),
                4*density,spreadX,.55,spreadZ,.035);
            mistParticles(level,viewers,ParticleTypes.CAMPFIRE_COSY_SMOKE,point.with(net.minecraft.core.Direction.Axis.Y,sea+3.5),
                3*density,spreadX,1.35,spreadZ,.025);
            double height=lane==0?Math.max(sea+6.5,ship.helm.y+1):sea+2.5;
            var sparks=point.with(net.minecraft.core.Direction.Axis.Y,height);
            mistParticles(level,viewers,ASTRAL_MIST_DUST,sparks,4*density,spreadX,1,spreadZ,.035);
            if(lane!=0)mistParticles(level,viewers,lane<0?ParticleTypes.END_ROD:ParticleTypes.PORTAL,sparks,
                3*density,spreadX,1.35,spreadZ,.12);
        }
    }

    private static void emitAstralTrail(Keel ship,Vec3 center){
        var level=ship.level;
        var stern=center.subtract(ship.forward.scale(ship.tag.getInt("length")*.47));
        double beam=ship.tag.getInt("width")*.48;
        for(int lane=-1;lane<=1;lane++){
            var point=stern.add(ship.right.scale(lane*beam));
            double water=IslandLayout.SEA_LEVEL+1.2;
            level.sendParticles(ParticleTypes.SPLASH,point.x,water,point.z,6,.65,.2,.65,.24);
            level.sendParticles(ParticleTypes.END_ROD,point.x,water+1.35,point.z,3,.45,.55,.45,.10);
            level.sendParticles(lane==0?ASTRAL_TRAIL_GOLD:ASTRAL_TRAIL_DUST,
                point.x,water+1.6,point.z,5,.65,.55,.65,.1);
        }
    }

    private static int astralJumpDistance(Keel ship,List<Keel> ships,Vec3 from,double yaw){
        var l=ship.level;
        var chart=WorldChart.of(l.getSeed());
        var direction=new Vec3(Math.sin(yaw),0,-Math.cos(yaw));
        var bounds=ship.body.boundingBox();
        var swept=new BoundingBox3d();
        // Every newly swept water column must clear the keel and the rig.
        Set<Long> checked=new HashSet<>();
        var pos=new BlockPos.MutableBlockPos();
        int bottom=Math.min(Mth.floor(bounds.minY()),IslandLayout.SEA_LEVEL+1-ship.tag.getInt("seaDepth"));
        int top=Mth.floor(bounds.maxY());
        for(int step=1;step<=22;step++){
            var offset=direction.scale(step);
            bounds.move(offset.x,0,offset.z,swept);
            if(routeBlocked(ship,ships,chart,from,yaw,step))return step-1;
            for(var other:Sable.HELPER.getAllIntersecting(l,swept)){
                if(other!=ship.body && swept.intersects(other.boundingBox()))return step-1;
            }
            var next=swept.toMojang();
            for(int x=Mth.floor(next.minX);x<=Mth.floor(next.maxX);x++){
                for(int z=Mth.floor(next.minZ);z<=Mth.floor(next.maxZ);z++){
                    if(!checked.add(ChunkPos.asLong(x,z)))continue;
                    pos.set(x,bottom,z);
                    if(!l.hasChunkAt(pos) || !l.getWorldBorder().isWithinBounds(pos))return step-1;
                    for(int y=bottom;y<=top;y++){
                        var block=l.getBlockState(pos.setY(y));
                        if(y<=IslandLayout.SEA_LEVEL?!Slipway.openWater(block):!block.isAir())return step-1;
                    }
                }
            }
        }
        return 22;
    }

    static boolean astralSkill(Keel s,List<Keel> ships,int skill,ServerPlayer pilot){
        var t=s.tag;var l=s.level;long now=l.getGameTime();
        if(skill!=1 && skill!=2 || !t.getBoolean("astralShip") || t.getBoolean("wreck"))return false;
        String cooldown=skill==1?"astralMistCd":"astralJumpCd";
        long remaining=t.getLong(cooldown)-now;
        if(remaining>0){
            if(pilot!=null)msg(pilot,"星技冷却："+((remaining+19)/20)+" 秒");
            return false;
        }
        Vec3 origin=s.position();
        double yaw=s.yaw();
        int distance=0;
        if(skill==2){
            var handle=SubLevelPhysicsSystem.require(l).getPhysicsHandle(s.body);
            if(!handle.isValid())return false;
            distance=astralJumpDistance(s,ships,origin,yaw);
            if(distance<8){
                if(pilot!=null)msg(pilot,"前方没有足够的开阔水域，星轨折跃未发动。");
                return false;
            }
        }
        if(pilot!=null && !pilot.isCreative()){
            var hero=Arcana.hero(l,pilot.getUUID());
            int spirit=Arcana.spirit(hero);
            if(spirit>=25)hero.putInt("spiritCur",spirit-25);
            else if(!take(pilot,OccultItems.ESSENCE_SHARD.get(),1)){
                msg(pilot,"星技需要 25 灵力或 1 份灵性微尘。");
                return false;
            }
        }
        if(skill==1){
            t.putLong("astralMistUntil",now+160);
            emitAstralMist(l,s,true);
            ArcanaVfx.castSound(l,BlockPos.containing(origin),SoundEvents.AMETHYST_BLOCK_CHIME,1,
                SoundEvents.BEACON_ACTIVATE,1.4f);
        }else{
            int boarding=t.getInt("boarding");
            if(boarding>0){
                clearBoarding(l,s);
                if(pilot==null && t.getString("mode").equals("anchor"))t.putString("mode","attack");
            }
            raiseAnchor(s);
            t.putInt("sailGear",Math.max(1,t.getInt("sailGear")));
            t.putLong("astralDashUntil",now+16);
            t.putDouble("astralDashYaw",yaw);
            t.putDouble("astralDashLimit",origin.x*Math.sin(yaw)-origin.z*Math.cos(yaw)+distance);
            t.putLong("pulse",now);
            var effect=origin.add(0,2,0);
            double radius=t.getInt("width")*.55;
            ArcanaVfx.shockRing(l,effect,radius,ASTRAL_COLOR);
            ArcanaVfx.runeCircle(l,effect,radius,5,ASTRAL_COLOR);
            ArcanaVfx.castSound(l,BlockPos.containing(origin),SoundEvents.CHORUS_FRUIT_TELEPORT,1.2f,
                SoundEvents.AMETHYST_BLOCK_CHIME,1.5f);
        }
        long readyAt=now+(skill==1?480:560);
        t.putLong(cooldown,readyAt);
        t.putLong("astralCd",Math.max(t.getLong("astralMistCd"),t.getLong("astralJumpCd")));
        if(pilot!=null)t.putLong("pulse",now);
        Campaign.get(l).setDirty();
        Wind.syncNearby(l,ships,true);
        return true;
    }

    private static void tickAstralShip(Keel ship,long now){
        var t=ship.tag;
        if(!t.getBoolean("astralShip") || t.getBoolean("wreck"))return;
        if(!t.getBoolean("astralShield") && now>=t.getLong("astralShieldAt")){
            t.putBoolean("astralShield",true);
            Campaign.get(ship.level).setDirty();
        }
        if(astralMist(ship,now) && (now+ship.id)%4==0)emitAstralMist(ship.level,ship,false);
    }

    // Sweep the two oriented hulls over the next second. Use both ships' axes
    // so a parallel vessel alongside can still depart without a circular deadlock.
    static boolean collisionAhead(Keel s,List<Keel> fleet,double throttle){
        var t=s.tag;
        var q=s.position();
        double vx=t.getDouble("vx"),vz=t.getDouble("vz");
        double planned=throttle*.55;
        if(Math.abs(planned)>Math.hypot(vx,vz)){
            vx=s.forward.x*planned;
            vz=s.forward.z*planned;
        }
        for(var b:fleet){
            if(s.id==b.id || (t.getBoolean("wantBoardNow") && t.getInt("boardingApproachId")==b.id))continue;
            var p=b.position();
            double dx=p.x-q.x,dz=p.z-q.z;
            double range=radius(s)+radius(b)+44;
            if(dx*dx+dz*dz>range*range)continue;
            double rx=vx-b.tag.getDouble("vx"),rz=vz-b.tag.getDouble("vz");
            if(dx*rx+dz*rz<=0)continue;
            double enter=0,exit=20;
            for(var axis:new Vec3[]{s.forward,s.right,b.forward,b.right}){
                double gap=dx*axis.x+dz*axis.z, rate=rx*axis.x+rz*axis.z;
                double half=extent(s,axis)+extent(b,axis)+4;
                if(Math.abs(rate)<1e-6){
                    if(Math.abs(gap)>half){exit=-1;break;}
                }else{
                    double center=gap/rate,span=half/Math.abs(rate);
                    enter=Math.max(enter,center-span);
                    exit=Math.min(exit,center+span);
                    if(enter>exit)break;
                }
            }
            if(enter<=exit)return true;
        }
        return false;
    }

    private static double extent(Keel s,Vec3 axis){
        return .5*(s.tag.getInt("length")*Math.abs(s.forward.dot(axis))
            +s.tag.getInt("width")*Math.abs(s.right.dot(axis)));
    }

    static void sail(Keel s,List<Keel> ships,Map<Integer,Keel> byId,List<CompoundTag> crew){
        var t=s.tag;var l=s.level;long tick=l.getGameTime();
        var q=s.position();
        if(t.contains("px")){
            t.putDouble("vx",Math.clamp(q.x-t.getDouble("px"),-.7,.7));t.putDouble("vz",Math.clamp(q.z-t.getDouble("pz"),-.7,.7));
        }
        t.putDouble("px",q.x);t.putDouble("pz",q.z);
        if(t.getBoolean("wreck") || t.getBoolean("underConstruction")){
            if(t.getInt("boarding")>0 || t.contains("gangplanks"))clearBoarding(l,s);
            s.drive(0,0,0);return;
        }
        if(t.getBoolean("landingCraft") && !t.hasUUID("owner") && t.getInt("boarding")==0){LandingCraft.sail(s,ships);return;}
        if(astralDash(s,tick)){
            double yaw=t.getDouble("astralDashYaw");
            double along=q.x*Math.sin(yaw)-q.z*Math.cos(yaw);
            boolean blocked=t.getBoolean("anchored") || t.getDouble("astralDashLimit")-along<1.4
                || blockedAlong(s,q,s.yaw(),t.getInt("length")*.55+6)
                || routeBlocked(s,ships,WorldChart.of(l.getSeed()),q,yaw,2);
            t.putLong("pulse",tick);
            if(t.getString("mode").equals("helm") && t.hasUUID("owner")
                && l.getPlayerByUUID(t.getUUID("owner")) instanceof ServerPlayer player)updateHelmChunks(l,player);
            s.drive(0,0,0,blocked);
            if(!blocked)emitAstralTrail(s,q);
            return;
        }
        // Boarding grapple lock keeps both ships moored side-by-side while melee rages on deck
        int boardId=t.getInt("boarding");
        boolean npcAstral=t.getBoolean("astralShip") && !t.hasUUID("owner");
        if(npcAstral && boardId>0 && (tick+s.id)%20==0 && astralSkill(s,ships,2,null))return;
        if(boardId>0){
            var foe=byId.get(boardId);
            if(foe!=null && settleClearedBoarding(s,foe))return;
            double maxD=foe==null?0:(t.getInt("length")+foe.tag.getInt("length"))*0.5+22.0;
            if(foe==null || foe.tag.getInt("boarding")!=s.id || foe.tag.getBoolean("wreck") || tick>t.getLong("boardUntil")
                || (q.distanceToSqr(foe.position())>maxD*maxD && hullGap(s,foe)>22.0)){
                clearBoarding(l,s);
            }else{
                if((!t.contains("boardLanes") && !foe.tag.contains("boardLanes"))
                    || (t.contains("boardReplankAt") && tick>=t.getLong("boardReplankAt"))){
                    t.remove("boardReplankAt");
                    layGangplanks(l,s,foe,ships);
                    Campaign.get(l).setDirty();
                }
                if(tick%10==0 && !t.hasUUID("owner") && !foe.tag.hasUUID("owner")
                    && evaluateNpcBoardingOutcome(l,s,foe,crew,Watch.crew(foe),tick)){
                    return;
                }
                t.putInt("sailGear",0);t.putBoolean("anchored",true);
                s.drive(0,0,Watch.count(crew,2));
                return;
            }
        }
        String mode=t.getString("mode");double speed=0,turn=0;
        int mariners=Watch.count(crew,2);int officers=Watch.count(crew,0)+Watch.count(crew,1);
        boolean player=t.hasUUID("owner");
        if(!player && !t.getBoolean("wreck") && officers==0 && Watch.aliveCrew(crew)>0){
            if(Watch.ensureOfficerAlive(s,crew))officers=Watch.count(crew,0)+Watch.count(crew,1);
        }
        int kind=t.getInt("kind");
        boolean merchant=!player && kind==2;
        boolean fisher=!player && kind==4;
        int targetRange=Watch.count(crew,6)>0?142:106;
        // Preserve a designated attack during the approach, before the guns are in range.
        var ordered=mode.equals("attack")?byId.get(t.getInt("target")):null;
        if(ordered!=null && Gunnery.enemy(s,ordered) && q.distanceToSqr(ordered.position())<=440*440)targetRange=440;
        Keel target;
        if((tick+s.id)%4==0 || !t.contains("nearestTargetId") || ordered!=null && ordered.id!=t.getInt("nearestTargetId")){
            target=Gunnery.nearest(s,ships,targetRange);
            t.putInt("nearestTargetId",target==null?0:target.id);
        }else{
            target=byId.get(t.getInt("nearestTargetId"));
            if(target!=null && (target.position().distanceToSqr(q)>targetRange*targetRange || !Gunnery.enemy(s,target)))target=null;
        }
        boolean freeFight=mode.equals("freefight");
        if(freeFight && target!=null && target.tag.getInt("boarding")>0)target=Gunnery.nearest(s,ships,targetRange);
        var escortLeader=mode.equals("follow")?byId.get(t.getInt("target")):null;
        boolean support=escortLeader!=null && !escortLeader.tag.getBoolean("wreck")
            && escortLeader.position().distanceToSqr(q)<125*125 && t.getBoolean("auto")
            && target!=null && target.position().distanceToSqr(escortLeader.position())<105*105;
        boolean engage=target!=null && (mode.equals("attack") || freeFight || support || !player && !mode.equals("follow") && kind!=2 && kind!=4);
        var chart=WorldChart.of(l.getSeed());
        boolean docking=!player && mode.equals("patrol") && (t.contains("destinationPort") || t.contains("berthR")) && (t.getString("mission").equals("trade") || t.getString("mission").equals("guard"));
        if(!docking && !player && (!engage||merchant||fisher||kind==3) && (tick+s.id)%6==0){
            var port=chart.yardAt(q.x,q.z,t.getInt("length")*.53);
            if(port==null && !mode.equals("anchor"))port=chart.yardAt(t.getDouble("x"),t.getDouble("z"),t.getInt("length")*.53);
            if(port!=null){
                engage=false;
                var berth=port.anchorage();
                if(!mode.equals("patrol") || !t.contains("berthR")
                    || t.getDouble("berthX")!=berth.x() || t.getDouble("berthZ")!=berth.z()){
                    order(s,"patrol",berth.x(),berth.z(),0);
                    t.putDouble("berthX",berth.x());t.putDouble("berthZ",berth.z());
                    t.putInt("berthR",berth.radius());
                }
                mode="patrol";
            }
        }
        if(engage)t.putLong("engagedUntil",Math.max(t.getLong("engagedUntil"),tick+COMBAT_ENGAGE_LINGER_TICKS));
        else t.remove("tactic");
        if(npcAstral && (tick+s.id)%20==0 && (engage || tick<t.getLong("astralHitUntil"))){
            if(s.percent()<65 && astralSkill(s,ships,2,null))return;
            astralSkill(s,ships,1,null);
        }
        if(!player && mode.equals("patrol") && t.getString("mission").equals("guard") && t.getBoolean("guardStationed")){
            if(!engage && Math.hypot(q.x-t.getDouble("guardX"),q.z-t.getDouble("guardZ"))<18.0){
                if(!t.getBoolean("anchored"))lockAnchor(s);
                s.drive(0,0,mariners);
                return;
            }
            t.putBoolean("guardStationed",false);
            raiseAnchor(s);
        }
        if(!player && mode.equals("patrol") && t.contains("patrolRestUntil")){
            long until=t.getLong("patrolRestUntil")-Campaign.get(l).root.getLong(WorldTime.OFFSET);
            if(!engage && tick<until){
                if(!t.getBoolean("anchored") && tick>=t.getLong("patrolBrakeUntil"))lockAnchor(s);
                if(fisher && t.getInt("fishLeg")==0 && (tick+s.id)%25==0){
                    l.sendParticles(ParticleTypes.SPLASH,q.x+s.right.x*3.2,IslandLayout.SEA_LEVEL+0.9,q.z+s.right.z*3.2,4,.4,.2,.4,.05);
                }
                s.drive(0,0,mariners);
                return;
            }
            t.remove("patrolRestUntil");t.remove("patrolBrakeUntil");
            t.putBoolean("routeReady",true);
            var leavePort=merchant?MerchantRoute.target(chart,t):chart.nearestPort(q.x,q.z,240.0);
            raiseAnchor(s);
            if(!engage){
                patrol(s,chart);
                if(t.contains("patrolRestUntil")){s.drive(0,0,mariners);return;}
                if(leavePort!=null)HarborDispatch.beginDeparture(s,chart,leavePort);
            }
        }
        long pbfUntil=t.getLong("postBoardFleeUntil");
        Keel pbfThreat=(!player && tick<pbfUntil)?byId.get(t.getInt("postBoardFleeId")):null;
        if(!player && pbfUntil>0 && tick>=pbfUntil){
            t.remove("postBoardFleeUntil");
            t.remove("postBoardFleeId");
            restorePostBoardingCourse(l,chart,s);
        }
        boolean postBoardBreakaway=!player && tick<pbfUntil && (pbfThreat!=null || target!=null);
        if(postBoardBreakaway)engage=false;
        boolean fleeing=postBoardBreakaway
            || (merchant || fisher) && target!=null && target.position().distanceToSqr(q)<(merchant?92*92:58*58);
        if(docking && (engage || fleeing)){
            if(t.getBoolean("waitingBerth"))raiseAnchor(s);
            t.remove("reservedBerth");t.remove("waitingBerth");
        }else if(docking && !approachPort(s,chart,!merchant,tick)){
            s.drive(0,0,mariners);
            return;
        }
        boolean aiControl=false,emergencyBrake=false;
        if(!engage && !fleeing && !mode.equals("helm") && tick<t.getLong(HarborDispatch.TAG_TRAFFIC_WAIT)){
            t.putInt("sailGear",0);
            s.drive(0,0,mariners,false,true,ships);
            return;
        }
        if(mode.equals("helm") && player){
            var owner=l.getPlayerByUUID(t.getUUID("owner"));
            if(owner==null || !owner.isAlive()||owner.position().distanceTo(s.helm)>10||tick-t.getLong("pulse")>75){
                dropAnchor(s);
            }else{
                if(owner instanceof ServerPlayer sp)updateHelmChunks(l,sp);
                int gear=Math.clamp(t.getInt("sailGear"),-1,3);
                int rud=Math.clamp(t.getInt("rudderAngle"),-3,3);
                speed=switch(gear){case -1->-0.45;case 0->0.0;case 1->0.40;case 2->0.72;default->1.0;};
                if(t.getBoolean("anchored"))speed=0.0;
                // Realistic rudder authority with enough low-speed pivot to unstick cleanly from docks/reefs
                double steerAuth=Math.abs(speed)<0.05?0.42:(0.48+0.52*Math.abs(speed));
                turn=t.getBoolean("anchored")?0:(rud/3.0)*steerAuth*(speed<-0.05?-1.0:1.0);
            }
        }else if(!mode.equals("anchor") && (officers>0 || freeFight)){
            aiControl=true;
            double curYaw=s.yaw();
            double yawVel=t.contains("prevYaw")?angleDiff(curYaw,t.getDouble("prevYaw")):0;
            t.putDouble("prevYaw",curYaw);
            if(!engage){
                t.remove("wantBoardNow");
                t.remove("boardingApproachId");
            }
            boolean farCruise=!player && !engage && !t.contains("aiEscapeUntil")
                && !l.players().isEmpty() && !l.hasNearbyAlivePlayer(q.x,q.y,q.z,88.0);
            int planPeriod=engage || t.contains("aiEscapeUntil")?4:(farCruise?12:6);
            if(tick>=t.getLong("aiBackoffUntil") && ((tick+s.id)%planPeriod==0 || !t.contains("aiCourseYaw"))){
                var dest=new Vec3(t.getDouble("x"),q.y,t.getDouble("z"));
                if(mode.equals("follow") && !support){
                    var leader=byId.get(t.getInt("target"));
                    dest=leader==null?q:leader.position().add(leader.right.scale(t.getDouble("ox")))
                        .subtract(leader.forward.scale(t.getDouble("oz")));
                    if(player && leader!=null && HarborDispatch.phaseOf(s)==HarborDispatch.HarborPhase.DEPART_CLEAR){
                        var port=siteByKey(chart,t.getString(HarborDispatch.TAG_DEPART_PORT));
                        if(port!=null)dest=leader.position().subtract(HarborDispatch.seawardVector(port)
                            .scale(Math.max(t.getDouble("oz"),(t.getInt("length")+leader.tag.getInt("length"))*.5+10)));
                    }
                }else if(fleeing){
                    // 2.2.0 + 2.14.2 Peaceful merchants/fishers & repelled post-boarding ships actively break away into open sea!
                    Keel threat=pbfThreat!=null?pbfThreat:target;
                    Vec3 away=threat!=null?q.subtract(threat.position()).multiply(1,0,1):s.forward;
                    dest=q.add((away.lengthSqr()<1?s.forward:away.normalize()).scale(merchant?84:(postBoardBreakaway?76:42)));
                }else if(engage){
                    if(shouldFleeCombat(s,target)){
                        t.remove("tactic");
                        // 2.0.0 Corsair & Commerce ships turn away into open sea when losing!
                        t.remove("wantBoardNow");
                        t.remove("boardingApproachId");
                        Vec3 away=q.subtract(target.position()).multiply(1,0,1);
                        dest=q.add((away.lengthSqr()<1?s.forward:away.normalize()).scale(64));
                    }else{
                        boolean wantBoard=!support && !t.getBoolean("exercise") && hullGap(s,target)<22
                            && boardable(target,tick) && shouldAttemptBoarding(s,target,crew,Watch.crew(target));
                        t.putBoolean("wantBoardNow",wantBoard);
                        t.putInt("boardingApproachId",wantBoard?target.id:0);
                        if(wantBoard)t.putString("tactic","board");
                        dest=wantBoard?alongside(s,target):NavalTactics.destination(s,target,ships,tick);
                        if(wantBoard && hullGap(s,target)<=7.5 && !t.getBoolean("exercise")
                            && startBoarding(l,s,target,ships)){
                            s.drive(0,0,mariners);
                            return;
                        }
                    }
                }else if(freeFight){
                    dest=q.add(s.right.scale(26)).add(s.forward.scale(22));
                }else if(!player && (kind==1 || kind==3)){
                    // 1.9.9 When enemy warships wipe out a port's guard fleet, stage cleanly off the main pier for dock landing!
                    var siegeSite=Sieges.activeAttackTargetForShip(l,chart,s);
                    if(siegeSite!=null){
                        double[] pt=Sieges.landingApproachPoint(l,chart,siegeSite,s);
                        dest=new Vec3(pt[0],q.y,pt[1]);
                        if(q.distanceToSqr(dest)<=18.0*18.0){
                            if(!t.getBoolean("anchored"))lockAnchor(s);
                            s.drive(0,0,mariners);
                            return;
                        }
                        if(t.getBoolean("anchored"))raiseAnchor(s);
                    }
                }else if(mode.equals("attack") && player){dropAnchor(s);s.drive(0,0,0);return;}
                // 2.11.9 Explicit 3-Layer Control Resolution:
                //   Layer 1 (MICRO_SAFETY)    : engage / fleeing / boarding / helm (already resolved above)
                //   Layer 2 (MACRO_TRAFFIC)   : HarborDispatch separated fairway lanes (DEPART_CLEAR / INBOUND_GATE / HOLDING_OUTER)
                //   Layer 3 (NUMERICAL_WORLD) : strategic itinerary / Polity target + island circumnavigation
                boolean intermediate=false;
                Vec3 goal=dest;
                if(engage || fleeing){
                    HarborDispatch.setActiveLayer(s,HarborDispatch.ControlLayer.MICRO_SAFETY);
                }else{
                    boolean convoyTail=player && escortLeader!=null && mode.equals("follow")
                        && HarborDispatch.phaseOf(s)==HarborDispatch.HarborPhase.DEPART_CLEAR
                        && !escortLeader.tag.getBoolean("wreck");
                    // A convoy tail follows the lead hull around the obstacle. Giving both hulls the
                    // same gate as a target makes the tail try to pass when the lead hull slows down.
                    Vec3 macroDest=convoyTail?null:HarborDispatch.guideMacroDestination(s,chart,dest,tick);
                    if(macroDest!=null){
                        dest=macroDest;
                        intermediate=macroDest.subtract(goal).horizontalDistanceSqr()>1;
                    }else{
                        HarborDispatch.setActiveLayer(s,HarborDispatch.ControlLayer.NUMERICAL_WORLD);
                        Vec3 bypass=convoyTail?null:islandBypassPoint(chart,q,dest,Math.max(14.0,t.getInt("length")*0.55));
                        if(bypass!=null && q.distanceToSqr(bypass)>36){
                            dest=bypass;
                            intermediate=true;
                        }
                    }
                }
                var delta=dest.subtract(q).multiply(1,0,1);
                double distance=delta.length();
                String mission=t.getString("mission");
                var hPhase=HarborDispatch.phaseOf(s);
                boolean inTransitPhase=hPhase==HarborDispatch.HarborPhase.DEPART_CLEAR
                    || hPhase==HarborDispatch.HarborPhase.HOLDING_OUTER
                    || hPhase==HarborDispatch.HarborPhase.INBOUND_GATE;
                double arriveDist=mode.equals("follow")?8:(mission.equals("trade")||mission.equals("guard")?14:(mission.isEmpty()?4:10));
                // A blocked approach, macro fairway transit, or evasive waypoint is never a completed voyage.
                if(!engage && !fleeing && !intermediate && !inTransitPhase
                        && q.distanceToSqr(goal)<Math.pow(docking?6:arriveDist,2)
                        && (!docking || t.getBoolean("reservedBerth"))){
                    if(!player && mode.equals("patrol") && !engage){
                        if(mission.equals("guard")){
                            t.putBoolean("guardStationed",true);
                            var gPort=siteByKey(chart,t.getString("destinationPort"));
                            HarborDispatch.setPhase(s,HarborDispatch.HarborPhase.BERTHED,gPort);
                            lockAnchor(s);
                            t.remove("aiCourseYaw");t.remove("prevYaw");
                            s.drive(0,0,mariners);
                            return;
                        }
                        if(merchant && docking){
                            var arrived=siteByKey(chart,t.getString("destinationPort"));
                            HarborDispatch.setPhase(s,HarborDispatch.HarborPhase.BERTHED,arrived);
                            var nextPort=MerchantRoute.after(chart,t,arrived);
                            if(nextPort==null)nextPort=pickTradeDestination(l,chart,s.nation(),arrived,q);
                            MerchantRoute.remember(t,nextPort);
                            if(arrived!=null){
                                Exchange.dockMerchantTrade(l,s,arrived,nextPort);
                                Polity.get(l).onVoyageArrived(l,t.getString("voyageId"),arrived,nextPort);
                                if(t.hasUUID("passengerId") && l.getPlayerByUUID(t.getUUID("passengerId")) instanceof ServerPlayer pass){
                                    msg(pass,"⚓ 所乘商船「"+s.name()+"」已平稳靠泊「"+arrived.name()+"」码头！您可随时下船。");
                                }
                                t.remove("passengerId");
                                if(l.hasNearbyAlivePlayer(q.x,q.y,q.z,72)){
                                    l.sendParticles(ParticleTypes.HAPPY_VILLAGER,q.x,q.y+4.0,q.z,6,1.6,0.8,1.6,0.02);
                                }
                            }
                            t.remove("reservedBerth");
                        }
                        int restTicks=switch(mission){
                            case "trade" -> (int)Polity.MERCHANT_DAY_STAY_TICKS; // 2.2.0 ~1 full Minecraft daytime at port for loading & passenger boarding!
                            case "fish" -> t.getInt("fishLeg")==0?l.random.nextInt(500,700):l.random.nextInt(220,300);
                            case "patrol_route" -> l.random.nextInt(180,280);
                            case "raid" -> l.random.nextInt(140,220);
                            default -> l.random.nextInt(140,240);
                        };
                        t.putLong("patrolBrakeUntil",tick+12);
                        t.putLong("patrolRestUntil",WorldTime.now(l)+restTicks);
                        t.remove("aiCourseYaw");t.remove("prevYaw");t.putDouble("smoothTurn",0);
                        t.putInt("rudderAngle",0);t.putInt("sailGear",0);
                        t.remove("aiEscapeUntil");t.remove("aiEscapeSide");
                        s.drive(0,0,mariners);
                        return;
                    }
                    if(!player && !mode.equals("follow"))patrol(s,chart);
                    else if(!mode.equals("follow") && !freeFight)next(s);
                    t.putDouble("aiCourseYaw",curYaw);
                    t.putDouble("aiBaseSpeed",0);
                }else {
                    planCourse(s,ships,chart,q,curYaw,Math.atan2(delta.x,-delta.z),distance,tick);
                }
            }
            double err=angleDiff(t.getDouble("aiCourseYaw"),curYaw);
            double previous=t.getDouble("smoothTurn");
            if(Math.abs(err)<.04 && Math.abs(yawVel)<.012)turn=0;
            else{
                double rawTurn=Mth.clamp(err*.90-yawVel*5.8,-1.0,1.0);
                turn=previous+Math.clamp(rawTurn-previous,-.22,.22);
            }
            double baseSpeed=t.getDouble("aiBaseSpeed");
            // A sustained stall can use a short reverse, provided the entire stern corridor is free.
            if(baseSpeed>.25 && tick>=t.getLong("aiBackoffUntil")){
                long marked=t.getLong("aiStuckTick");
                if(marked==0 || tick-marked>=48){
                    double progress=Math.hypot(q.x-t.getDouble("aiStuckX"),q.z-t.getDouble("aiStuckZ"));
                    if(marked!=0 && progress<1.6 && clearAstern(s,ships,chart)){
                        t.putLong("aiBackoffUntil",tick+16);
                        t.putDouble("aiCourseYaw",curYaw);
                        t.putDouble("aiBaseSpeed",-.24);
                        baseSpeed=-.24;
                        turn=0;
                    }
                    t.putLong("aiStuckTick",tick);
                    t.putDouble("aiStuckX",q.x);
                    t.putDouble("aiStuckZ",q.z);
                }
            }else if(baseSpeed<=.05 && tick>=t.getLong("aiBackoffUntil")){
                t.remove("aiStuckTick");
            }
            double alignment=Math.cos(err);
            speed=baseSpeed>0?baseSpeed*Math.max(0,alignment):baseSpeed;
            // 2.11.9 Reverse-out slip assist: if departing a tight pier slip while nose faces shoreward,
            // smoothly back out & swing bow seaward instead of attempting an impossible tight forward U-turn!
            if(HarborDispatch.phaseOf(s)==HarborDispatch.HarborPhase.DEPART_CLEAR){
                var depPort=siteByKey(chart,t.getString(HarborDispatch.TAG_DEPART_PORT));
                if(depPort!=null){
                    int lzDep=depPort.localZ((int)Math.round(q.x-depPort.x()),(int)Math.round(q.z-depPort.z()));
                    Vec3 seaVec=HarborDispatch.seawardVector(depPort);
                    if(lzDep<HarborDispatch.slipClearLz(depPort) && s.forward.dot(seaVec)<-0.25){
                        double seaYaw=Math.atan2(seaVec.x,-seaVec.z);
                        double seaErr=angleDiff(seaYaw,curYaw);
                        speed=-0.38;
                        turn=seaErr>=0?0.82:-0.82;
                    }
                }
            }
            if(speed>0 && "line".equals(t.getString("tactic")))speed*=t.getDouble("lineSpeed");
            if(fisher && target==null)speed*=0.62;
            var decision=HarborDispatch.evaluateCollision(s,ships,speed,l);
            if(decision==HarborDispatch.YieldDecision.SLOW_PASS){
                speed*=.65;
            }else if(decision==HarborDispatch.YieldDecision.YIELD || decision==HarborDispatch.YieldDecision.HARD_STOP){
                speed=0;
                emergencyBrake=true;
                // Keep the selected heading. A conflicting steering bias used to turn ships back into the obstacle.
                if(decision==HarborDispatch.YieldDecision.HARD_STOP)turn=0;
            }
            if(speed>0 && Math.abs(err)>.40 && (tick+s.id)%3==0
                    && blockedAlong(s,q,curYaw,t.getInt("length")*.48+4)){
                speed=0;
                emergencyBrake=true;
            }
            if(speed<0 && !clearAstern(s,ships,chart)){
                speed=0;
                emergencyBrake=true;
            }
            var phase=HarborDispatch.phaseOf(s);
            if(Math.hypot(t.getDouble("vx"),t.getDouble("vz"))>.075 && !emergencyBrake){
                HarborDispatch.clearDeadlock(s);
            }else if(!player && !t.getBoolean("anchored") && phase==HarborDispatch.HarborPhase.APPROACHING_BERTH){
                HarborDispatch.recoverApproach(s,chart,tick);
            }
            t.putInt("sailGear",speed>.72?3:speed>.35?2:speed>.04?1:speed<-.04?-1:0);
        }else{
            t.putInt("sailGear",0);
        }
        if(!aiControl){
            double previous=t.getDouble("smoothTurn");
            turn=previous+Math.clamp(turn-previous,-.15,.15);
            t.remove("prevYaw");
        }
        t.putDouble("smoothTurn",turn);
        s.drive(speed,turn,mariners,false,emergencyBrake,ships);
        if(isAstralNpcShip(s) && tick%10==0){
            double rad=Math.max(9.0,t.getInt("length")*0.50+1.5);
            for(var sp:l.players()){
                if(!sp.isAlive())continue;
                boolean aboard=Sable.HELPER.getTrackingOrVehicleSubLevel(sp)==s.body
                    || (!sp.isInWater() && sp.position().distanceToSqr(q)<=rad*rad && Math.abs(sp.getY()-q.y)<=6.5);
                tickAstralBoardTrespass(l,sp,s,tick,aboard);
            }
        }
        // 2.2.0 Keep chunks streaming for ANY player riding/commanding a moving ship (waypoint "go", helm, passenger merchant, etc.)!
        if(Math.abs(speed)>0.02 || Math.hypot(t.getDouble("vx"),t.getDouble("vz"))>0.03){
            double rideR=t.getInt("length")*0.75+18.0;
            for(var sp:l.players()){
                if(sp.isAlive() && !sp.isSpectator() && sp.position().distanceToSqr(q)<=rideR*rideR){
                    updateHelmChunks(l,sp);
                }
            }
        }
        if((tick+s.id)%4==0)Reefs.checkGrounding(l,s,speed);
        if(tick%10==0 && t.getBoolean("auto")){
            if(target!=null && target.position().distanceTo(q)<105){
                if(!player)t.putInt("shell",Gunnery.chooseTacticalShell(s,target,t.getBoolean("wantBoardNow")));
                Gunnery.volley(s,ships,crew,0,-1,null);
            }else{
                var batAim=(!merchant && !fisher)?Gunnery.nearestHostileBattery(s):null;
                if(batAim!=null){
                    if(!player){
                        boolean heavy=t.getInt("length")>=34 || s.nation()==IslandLayout.HarborStyle.FOUNDRY;
                        t.putInt("shell",heavy && t.getInt("ammo")>=4 ? 4 : 0);
                    }
                    Gunnery.volley(s,ships,crew,0,-1,batAim);
                }else{
                    var seaFoe=Gunnery.nearestHostileSeaMonster(s,96.0);
                    if(seaFoe!=null){
                        if(!player)t.putInt("shell",Gunnery.chooseMonsterShell(s,seaFoe));
                        Gunnery.volley(s,ships,crew,0,-1,null);
                    }
                }
            }
        }
    }
    private static void updateHelmChunks(ServerLevel level,ServerPlayer player){
        var chunk=player.chunkPosition();
        if(!chunk.equals(HELM_CHUNKS.get(player))){
            level.getChunkSource().move(player);
            HELM_CHUNKS.put(player,chunk);
        }
    }
    static void onPlayerDetach(ServerPlayer p){
        if(p==null)return;
        HELM_CHUNKS.remove(p);
        var l=p.server.overworld();
        if(!(l.getChunkSource().getGenerator() instanceof IslandGenerator))return;
        UUID uid=p.getUUID();
        boolean dirty=false;
        for(var s:Keel.all(l)){
            if(s.tag.hasUUID("owner") && uid.equals(s.tag.getUUID("owner")) && "helm".equals(s.tag.getString("mode"))){
                dropAnchor(s);
                dirty=true;
            }
        }
        WorldDirector.clearMerchantPassenger(l,uid);
        if(dirty)Campaign.get(l).setDirty();
    }
    static void onPlayerLogout(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p){
            HarborMusic.clearPlayer(p.getUUID());
            onPlayerDetach(p);
        }
    }
    static void onPlayerChangedDimension(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p){
            HarborMusic.clearPlayer(p.getUUID());
            onPlayerDetach(p);
        }
    }
    static WorldChart.Site merchantNextPort(ServerLevel l,Keel ship){
        return ship==null?null:MerchantRoute.next(WorldChart.of(l.getSeed()),ship.tag);
    }

    static int passageFare(long remaining,boolean fast){
        long stay=Polity.MERCHANT_DAY_STAY_TICKS;
        return (fast?65:45)+(int)((Math.clamp(remaining,0L,stay)*60+stay-1)/stay);
    }

    record Passage(long sailing,int raids){
        long delay(){return raids*Math.max(600L,sailing/4);}
        long duration(){return sailing+delay();}
    }

    static Passage passage(Keel ship,WorldChart.Site port){
        var l=ship.level;
        var q=ship.position();
        double dx=port.dockX()-q.x,dz=port.landing()-q.z;
        var voyage=Polity.get(l).voyageById(ship.tag.getString("voyageId"));
        var size=voyage!=null && voyage.routeTier==1?Armada.ShipClass.CRUISER:
            ship.tag.getInt("length")>30?Armada.ShipClass.MEDIUM:Armada.ShipClass.SMALL;
        double speed=Keel.cruisingSpeedBlocksPerSec(ship.nation()==null?IslandLayout.HarborStyle.NEUTRAL:ship.nation(),
            size,Math.atan2(dx,-dz),l.getGameTime());
        return new Passage(Math.max(20L,Math.round(20*Math.hypot(dx,dz)/speed)),
            Polity.get(l).passageRaids(q.x,q.z,port.dockX(),port.landing()));
    }

    private static String travelTime(long ticks){
        long minutes=Math.round(ticks*.06);
        return (minutes/60)+"小时"+(minutes%60)+"分";
    }

    /** 2.2.0 Merchant Captain deck dialogue: reveals next destination port & offers live or fast-travel passenger passage! */
    static void openMerchantCaptain(ServerPlayer p,Keel ship,Folk captain){
        var l=p.serverLevel();
        var t=ship.tag;
        if(t.getBoolean("astralMerchant")){
            if(!canBoardAstralShip(l,p)){
                int state=tickAstralBoardTrespass(l,p,ship,l.getGameTime(),true);
                if(state==1){
                    var st=ASTRAL_BOARD.get(p.getUUID());
                    long remSec=st==null?10L:Math.max(1L,(ASTRAL_BOARD_GRACE_TICKS-(l.getGameTime()-st.enterTick)+19L)/20L);
                    msg(p,"✦ 天驱秘船司航冷声道：此船谢绝外人，请于 "+remSec+" 秒内下船！");
                }
                return;
            }
            msg(p,"✦ 天驱秘船司航向你致意：你已获天驱隐修会信任，可自由在甲板行走（秘船仅承运会内秘材，暂不对外售票）。");
            return;
        }
        var chart=WorldChart.of(l.getSeed());
        boolean resting=t.contains("patrolRestUntil");
        boolean inbound=MerchantRoute.inbound(t);
        var curPort=MerchantRoute.target(chart,t);
        var nextPort=inbound?MerchantRoute.after(chart,t,curPort):merchantNextPort(l,ship);
        long remaining=Math.max(0L,t.getLong("patrolRestUntil")-WorldTime.now(l));
        long remSec=(remaining+19)/20;
        String status=HarborDispatch.statusBadge(t);
        if(resting && curPort!=null){
            status="停泊于 "+curPort.name()+(remSec>0
                ?" · 装卸中，约 "+(remSec/60)+" 分 "+(remSec%60)+" 秒后离港":" · 准备离港");
        }else if(inbound && curPort!=null){
            status=curPort.name()+" · "+(t.getBoolean("waitingBerth") || HarborDispatch.phaseOf(ship)==HarborDispatch.HarborPhase.HOLDING_OUTER
                ?"外海候泊":"正在进港");
        }else if(status.isEmpty())status="航行中";
        int[] cargo=Exchange.shipCargo(ship);
        var cargoDesc=new StringJoiner("、").setEmptyValue("杂货压舱");
        for(int g=0;g<Math.min(cargo.length,MarketMath.GOODS.length);g++){
            if(cargo[g]>0)cargoDesc.add(MarketMath.GOODS[g].name+"×"+cargo[g]);
        }
        var b=new Bulletin("⚑ 商船船长 · "+(captain!=null?captain.person:"老船长"),
            ship.name()+" · "+status);
        b.add("📦 本航次货单",cargoDesc.toString(),"");
        if(nextPort!=null){
            b.add((inbound?"🧭 靠泊后前往 · ":"🧭 下一停泊港 · ")+nextPort.name(),
                "目的坐标 ("+nextPort.dockX()+", "+nextPort.landing()+") · 距当前 "
                    +(int)Math.round(Math.hypot(nextPort.dockX()-ship.position().x,nextPort.landing()-ship.position().z))+" 格","");
            if(inbound)b.add("尚未靠岸",HarborTalk.passengerTip(true,false,false),"");
            else{
                var trip=passage(ship,nextPort);
                int premium=passageFare(remaining,false)-45;
                boolean aboard=t.hasUUID("passengerId") && p.getUUID().equals(t.getUUID("passengerId"));
                b.add("船长提醒",HarborTalk.passengerTip(false,aboard,resting && remaining>0),"");
                if(!aboard)b.add("⛵ 随船前往 "+nextPort.name()+" · "+passageFare(remaining,false)+"银",
                    "实时航行 · 含提前启航费 "+premium+" 银，越接近离港越便宜","mpass sail "+ship.id+" "+nextPort.key());
                b.add((aboard?"⚡ 补票直达 ":"⚡ 直达 ")+nextPort.name()+" · "+(aboard?20:passageFare(remaining,true))+"银",
                    "全服时间推进约 "+travelTime(trip.duration())+(trip.raids()>0?" · 含海盗绕行 "+travelTime(trip.delay()):""),
                    "mpass fast "+ship.id+" "+nextPort.key());
            }
        }else{
            b.add("🧭 航线规划中","船长正在核对海图与货单","");
        }
        b.open(p);
    }

    static int routeMerchantPassenger(ServerPlayer p,String[] a){
        if(a.length<3)return 0;
        var l=p.serverLevel();
        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.TRAVEL_OR_RESCUE))return 0;
        var ship=Keel.byId(Keel.all(l),Integer.parseInt(a[2]));
        if(ship==null || ship.tag.getBoolean("wreck") || ship.tag.getInt("kind")!=2){
            msg(p,"该商船已驶离或不可搭乘。");
            return 0;
        }
        if(ship.tag.getBoolean("astralMerchant")){
            if(!canBoardAstralShip(l,p))tickAstralBoardTrespass(l,p,ship,l.getGameTime(),true);
            else msg(p,"✦ 天驱隐修会专属秘船仅承运会内秘材，暂不对外售卖客票。");
            return 0;
        }
        if(ship.position().distanceToSqr(p.position())>Math.pow(ship.tag.getInt("length")*0.8+24.0,2)){
            msg(p,"请先登上商船甲板再与船长购票。");
            return 0;
        }
        var nextPort=merchantNextPort(l,ship);
        if(nextPort==null){
            msg(p,"该商船暂无下一停泊港计划。");
            return 0;
        }
        var camp=Campaign.get(l);
        var hero=camp.hero(p.getUUID());
        String verb=a[1];
        if(a.length>3 && !nextPort.key().equals(a[3])){
            msg(p,"航次已变更，请重新向船长确认目的港。");
            return 0;
        }
        if(ship.tag.hasUUID("owner") || MerchantRoute.inbound(ship.tag) || ship.tag.getBoolean("expressDone")
                || ship.tag.getInt("boarding")>0 || ship.tag.getBoolean("underConstruction")
                || (ship.tag.hasUUID("passengerId") && !p.getUUID().equals(ship.tag.getUUID("passengerId")))){
            msg(p,"该船目前无法载客，请稍候。");
            return 0;
        }
        long remaining=ship.tag.getLong("patrolRestUntil")-WorldTime.now(l);
        if(verb.equals("sail")){
            if(ship.tag.hasUUID("passengerId")){
                msg(p,"商船已载客或正在候泊，请稍候。");
                return 0;
            }
            if(!Campaign.pay(p,hero,passageFare(remaining,false)))return 0;
            var t=ship.tag;
            t.putUUID("passengerId",p.getUUID());
            // Joining an underway voyage must not reset steering or reopen the departure lane.
            if(t.contains("patrolRestUntil")){
                var chart=WorldChart.of(l.getSeed());
                var departPort=MerchantRoute.target(chart,t);
                setDestination(ship,nextPort);
                HarborDispatch.beginDeparture(ship,chart,departPort);
            }
            camp.setDirty();
            msg(p,"⛵ 已购票登船！「"+ship.name()+"」已获优先离港调度，即刻起锚驶往「"+nextPort.name()+"」！请留在甲板上勿跳海。");
            return 1;
        }else if(verb.equals("fast")){
            for(var other:l.players())if(other!=p && !other.isSpectator() && other.isAlive()
                    && other.position().distanceTo(ship.position())<radius(ship)+3){
                msg(p,"附近还有其他乘客，请选择随船航行。");
                return 0;
            }
            var trip=passage(ship,nextPort);
            int fare=ship.tag.hasUUID("passengerId")?20:passageFare(remaining,true);
            if(!Campaign.pay(p,hero,fare))return 0;
            onPlayerDetach(p);
            double tx=nextPort.dockX()+0.5,ty=IslandLayout.PLAZA_Y+1.5,tz=nextPort.landing()+0.5;
            p.stopRiding();
            p.teleportTo(l,tx,ty,tz,nextPort.yaw(),0f);
            if(p instanceof net.neoforged.neoforge.common.util.FakePlayer)p.moveTo(tx,ty,tz,nextPort.yaw(),0f);
            p.fallDistance=0f;
            WorldTime.advance(p,trip.duration());
            // The ticket transports the passenger; the freight retains its original voyage.
            camp.setDirty();
            l.playSound(null,BlockPos.containing(tx,ty,tz),SoundEvents.BOAT_PADDLE_WATER,SoundSource.PLAYERS,1.0f,1.0f);
            msg(p,"⚓ 抵达「"+nextPort.name()+"」，船费 "+fare+" 银，航程 "+travelTime(trip.duration())
                +(trip.raids()>0?"，遭遇海盗 "+trip.raids()+" 次，绕行多耗 "+travelTime(trip.delay()):"")+"。");
            return 1;
        }
        return 0;
    }

    static void tick(ServerLevel l){
        var d=Campaign.get(l);long now=l.getGameTime();
        var ships=Keel.all(l);
        // Timeouts must also run when neither Sable plot is currently loaded.
        if(now%20==0){
            var registry=Keel.register(d);
            for(String key:registry.getAllKeys()){
                var t=registry.getCompound(key);
                if(t.getInt("boarding")==0 && !t.contains("gangplanks"))continue;
                var foe=registry.getCompound("s"+t.getInt("boarding"));
                if(now<=t.getLong("boardUntil") && !t.getBoolean("wreck") && !foe.getBoolean("wreck")
                    && foe.getInt("boarding")==t.getInt("id"))continue;
                if(foe.getInt("boarding")==t.getInt("id"))endBoarding(l,foe);
                endBoarding(l,t);
                d.setDirty();
            }
        }
        for(var iter=ships.iterator();iter.hasNext();){
            var s=iter.next();
            if(!s.tag.getBoolean("expressDone") || s.tag.hasUUID("owner"))continue;
            SubLevelContainer.getContainer(l).removeSubLevel(s.body,SubLevelRemovalReason.REMOVED);
            Keel.register(d).remove(s.key());iter.remove();d.setDirty();
        }
        for(var s:ships)tickAstralShip(s,now);
        // 2.11.9 Layer 2 Top-Level Macro Harbor Traffic Coordination (runs before per-ship micro steering!)
        HarborDispatch.coordinate(l,WorldChart.of(l.getSeed()),ships,now);
        var byId=new HashMap<Integer,Keel>();
        for(var s:ships)byId.put(s.id,s);
        Gunnery.tick(l,ships,byId);
        for(var iter=ships.iterator();iter.hasNext();){
            var s=iter.next();var t=s.tag;var crew=Watch.crew(s);
            if(t.hasUUID("passengerId") && (t.getBoolean("wreck") || now%100==0
                    && (!(l.getPlayerByUUID(t.getUUID("passengerId")) instanceof ServerPlayer passenger)
                        || !passenger.isAlive() || passenger.position().distanceTo(s.position())>radius(s)+32))){
                t.remove("passengerId");d.setDirty();
            }
            if(now%20==0){
                Gunnery.damage(s,crew);
                Gunnery.tickFieldRepair(s,ships,crew);
                Gunnery.tickNpcPortOverhaul(s,ships);
            }
            if(t.getInt("kind")==2 && !t.hasUUID("owner") && !t.getBoolean("wreck")){
                if(!t.contains("lastVoyage"))Exchange.loadMerchantCargo(l,s);
                else if(!t.getString("mission").equals("trade") && now-t.getLong("lastVoyage")>=1600)Exchange.onMerchantVoyage(l,s);
            }
            sail(s,ships,byId,crew);
            // 2.14.0 / 2.15.29 5-Tier Ship Retention Priority (P0=Never auto-despawn, P1=Core combatant 240m/30s, P2-P4=155m; fast retire at >280m!)
            if(t.hasUUID("owner") || t.hasUUID("passengerId"))continue;
            boolean wreck=t.getBoolean("wreck");
            boolean retire=wreck && now-t.getLong("sunk")>220;
            long born=t.getLong("born");
            if(!wreck && t.getInt("boarding")==0 && now>=t.getLong("engagedUntil")){
                int priority=retentionPriority(l,s,now);
                double retireDist=priority==1?COMBAT_DESPAWN_DIST:NORMAL_DESPAWN_DIST;
                retire=priority>0 && ((born>0L && now-born>200 && !l.players().isEmpty() && farFromPlayers(l,s,280.0))
                    || (now-born>1200 && farFromPlayers(l,s,retireDist)));
            }
            if(retire){
                SubLevelContainer.getContainer(l).removeSubLevel(s.body,SubLevelRemovalReason.REMOVED);
                Keel.register(d).remove(s.key());byId.remove(s.id);iter.remove();d.setDirty();
            }
        }
        // Keep the registry entry when Sable unloads a plot. Retirement above removes the physical hull
        // and its record together, and a suspended voyage keeps its one existing projection.
        if(now%10==0)Gunnery.tickBatteries(l,ships);
        // 2.11.3 / 2.15.30 Real full-hull anti-stacking, slipway protection & anti-climb recovery pass (runs every 5 ticks!).
        if(now%5==0 && ships.size()>=2){
            var removedIds=new HashSet<Integer>();
            var stillOverlapping=new HashSet<Integer>();
            var phys=SubLevelPhysicsSystem.require(l);
            for(int i=0;i<ships.size();i++){
                var a=ships.get(i);
                if(removedIds.contains(a.id) || a.tag.getBoolean("wreck") || a.tag.getInt("boarding")>0)continue;
                for(int j=i+1;j<ships.size();j++){
                    var b=ships.get(j);
                    if(removedIds.contains(b.id) || b.tag.getBoolean("wreck") || b.tag.getInt("boarding")>0)continue;
                    double dx=b.position().x-a.position().x,dz=b.position().z-a.position().z;
                    int lengths=a.tag.getInt("length")+b.tag.getInt("length");
                    double reach=Math.max(lengths*.50+(a.tag.getInt("width")+b.tag.getInt("width"))*.5+3.0,lengths*.56)+.001;
                    if(dx*dx+dz*dz>reach*reach)continue;
                    double gap=fullHullGap(a,b);
                    double dist=Math.hypot(dx,dz);
                    boolean aBuild=a.tag.getBoolean("underConstruction"),bBuild=b.tag.getBoolean("underConstruction");
                    boolean elevated=a.position().y>IslandLayout.SEA_LEVEL+2.3 || b.position().y>IslandLayout.SEA_LEVEL+2.3;
                    boolean verticalClimb=dist<lengths*0.54 && gap<2.8
                        && (Math.abs(a.position().y-b.position().y)>1.0 || elevated);
                    boolean hardOverlap=gap<-0.2 || verticalClimb || ((aBuild || bBuild) && gap<2.0);
                    // Proactive horizontal cushion before hulls physically wedge and lift each other!
                    if(!hardOverlap && gap<1.6){
                        double nx=dist>0.01?dx/dist:1.0,nz=dist>0.01?dz/dist:0.0;
                        var hA=phys.getPhysicsHandle(a.body);
                        var hB=phys.getPhysicsHandle(b.body);
                        if(hA.isValid() && !aBuild){
                            a.tag.putLong("sepUntil",now+14);
                            hA.addLinearAndAngularVelocity(new org.joml.Vector3d(-nx*0.42,0,-nz*0.42),new org.joml.Vector3d());
                        }
                        if(hB.isValid() && !bBuild){
                            b.tag.putLong("sepUntil",now+14);
                            hB.addLinearAndAngularVelocity(new org.joml.Vector3d(nx*0.42,0,nz*0.42),new org.joml.Vector3d());
                        }
                        continue;
                    }
                    if(!hardOverlap)continue;
                    stillOverlapping.add(a.id);stillOverlapping.add(b.id);
                    int ovA=a.tag.getInt("overlapTicks")+5,ovB=b.tag.getInt("overlapTicks")+5;
                    a.tag.putInt("overlapTicks",ovA);b.tag.putInt("overlapTicks",ovB);
                    int pa=retentionPriority(l,a,now),pb=retentionPriority(l,b,now);
                    // Immediately retire any intruding non-player NPC ship overlapping an underConstruction slipway hull!
                    boolean slipwayIntruder=(aBuild && !bBuild && pb>0) || (bBuild && !aBuild && pa>0);
                    boolean deepClip=slipwayIntruder || dist<11.0 || gap<-2.6 || verticalClimb || Math.max(ovA,ovB)>=30;
                    if(slipwayIntruder || (deepClip && Math.max(ovA,ovB)>=15)){
                        // 2.14.0 Priority-aware anti-stacking: NEVER remove P0; always sacrifice the lower-importance hull!
                        Keel dup=null;
                        if(aBuild && !bBuild && pb>0)dup=b;
                        else if(bBuild && !aBuild && pa>0)dup=a;
                        else if(pb>=pa && pb>0)dup=b;
                        else if(pa>0)dup=a;
                        if(dup!=null){
                            SubLevelContainer.getContainer(l).removeSubLevel(dup.body,SubLevelRemovalReason.REMOVED);
                            Keel.register(d).remove(dup.key());
                            byId.remove(dup.id);
                            removedIds.add(dup.id);
                            d.setDirty();
                            Keel.invalidate(l);
                            if(dup==a)break;
                            continue;
                        }
                    }
                    // Strong pure-horizontal separation + cancel upward Y velocity & pitch/roll tilt so ships settle flat apart!
                    double nx=dist>0.01?dx/dist:1.0,nz=dist>0.01?dz/dist:0.0;
                    var hA=phys.getPhysicsHandle(a.body);
                    var hB=phys.getPhysicsHandle(b.body);
                    if(hA.isValid() && !aBuild){
                        a.tag.putLong("sepUntil",now+28);
                        var va=hA.getLinearVelocity(new org.joml.Vector3d());
                        var wa=hA.getAngularVelocity(new org.joml.Vector3d());
                        double settleY=va.y>0.05 || a.position().y>IslandLayout.SEA_LEVEL+1.6 ? -Math.min(1.2,Math.max(0.35,va.y*0.85)) : 0.0;
                        hA.addLinearAndAngularVelocity(new org.joml.Vector3d(-nx*1.05,settleY,-nz*1.05),new org.joml.Vector3d(-wa.x*0.9,0,-wa.z*0.9));
                    }
                    if(hB.isValid() && !bBuild){
                        b.tag.putLong("sepUntil",now+28);
                        var vb=hB.getLinearVelocity(new org.joml.Vector3d());
                        var wb=hB.getAngularVelocity(new org.joml.Vector3d());
                        double settleY=vb.y>0.05 || b.position().y>IslandLayout.SEA_LEVEL+1.6 ? -Math.min(1.2,Math.max(0.35,vb.y*0.85)) : 0.0;
                        hB.addLinearAndAngularVelocity(new org.joml.Vector3d(nx*1.05,settleY,nz*1.05),new org.joml.Vector3d(-wb.x*0.9,0,-wb.z*0.9));
                    }
                }
            }
            for(var s:ships)if(!stillOverlapping.contains(s.id) && s.tag.contains("overlapTicks"))s.tag.remove("overlapTicks");
            if(!removedIds.isEmpty())ships.removeIf(s->removedIds.contains(s.id));
        }
        Gunnery.flushShots(l);
        Wind.syncNearby(l,ships);
        if(now%100==0&&!ships.isEmpty())d.setDirty();
        // 2.14.1 Plan A + Plan B Coordinator: cohesive formation staging, 2nd-echelon reserves & major-battle bystander clearing!
        if(now%10==2)tickFleetCoordinator(l,ships,now);
        // Numerical-world-coupled sea traffic: merchants & coastal fishers dominate peacetime waters;
        // warships & pirate fleets only materialize where Polity strategic fleets are actually present!
        if(now%360==160){
            int merchants=0,fishers=0,warships=0,pirates=0;
            for(var s:ships){
                if(s.tag.hasUUID("owner") || s.tag.getBoolean("exercise") || s.tag.getBoolean("wreck") || s.tag.getBoolean("underConstruction"))continue;
                switch(s.tag.getInt("kind")){
                    case 1 -> pirates++;
                    case 2 -> merchants++;
                    case 3 -> warships++;
                    case 4 -> fishers++;
                }
            }
            var engagedFleets=activeBattleFleetIds(l,ships,now);
            // 2.14.1 Plan A+B: Tonnage compute budget (incl. player fleet load) + pause peacetime clutter during active fleet battles!
            int totalAmbient=merchants+fishers+warships+pirates;
            double curTonnage=totalTonnage(ships);
            for(var p:l.players()){
                if(p.isSpectator()||!p.isAlive()||p.getY()>120)continue;
                if(isPlayerInMajorFleetBattle(l,ships,engagedFleets,p))continue;
                // 2.0.0 Ephemeral vanilla nearshore fishing boats (outside numerical world!)
                tickNearshoreVanillaBoats(l,p);
                int kind=chooseAmbientKind(l,p,merchants,fishers,warships,pirates);
                if(kind<=0)continue;
                if(totalAmbient>=MAX_AMBIENT_SHIPS || curTonnage>=NORMAL_TONNAGE_BUDGET){
                    // During combat/warship/pirate arrivals at cap or tonnage ceiling, retire distant idle P4/P3 (or unrelated P2 bystanders)!
                    Keel retired=(kind==1 || kind==3)?retireLowestPriorityForCombat(l,ships,p,now):null;
                    if(retired==null && (kind==1 || kind==3)){
                        if(retireBystandersForBattle(l,ships,engagedFleets,NORMAL_TONNAGE_BUDGET-2.5,now)>0){
                            totalAmbient=Math.max(0,totalAmbient-1);
                            curTonnage=totalTonnage(ships);
                        }else{
                            continue;
                        }
                    }else if(retired!=null){
                        totalAmbient--;
                        curTonnage=totalTonnage(ships);
                    }else{
                        continue;
                    }
                }
                if(kind==4){
                    if(spawnFishingBoat(l,p)!=null)break;
                }else if(encounter(p,kind)!=null)break;
            }
        }
    }

    /** 2.0.0 Spawns lightweight vanilla wooden Boat entities with a coastal fisherman near ports (outside Polity math). */
    static void tickNearshoreVanillaBoats(ServerLevel l,ServerPlayer p){
        var chart=WorldChart.of(l.getSeed());
        var nearPort=chart.nearestPort(p.getX(),p.getZ(),220.0);
        // Clean up distant ephemeral nearshore boats
        for(var b:l.getEntitiesOfClass(net.minecraft.world.entity.vehicle.Boat.class,
            p.getBoundingBox().inflate(180),e->e.getTags().contains("archipelago.nearshore_fisher"))){
            if(!l.hasNearbyAlivePlayer(b.getX(),b.getY(),b.getZ(),115)){
                for(var pass:new ArrayList<>(b.getPassengers()))pass.discard();
                b.discard();
            }
        }
        if(nearPort==null || nearPort.frontier())return;
        int nearby=l.getEntitiesOfClass(net.minecraft.world.entity.vehicle.Boat.class,
            new AABB(nearPort.x()-120,56,nearPort.z()-120,nearPort.x()+120,76,nearPort.z()+120),
            e->e.getTags().contains("archipelago.nearshore_fisher")).size();
        if(nearby>=2)return;
        var realm=Realms.get(l).owner(chart,nearPort);
        var style=realm!=null?realm.flag():nearPort.style();
        for(int i=0;i<8;i++){
            double ang=l.random.nextDouble()*Math.TAU;
            double dist=48+l.random.nextDouble()*42;
            double bx=nearPort.dockX()+Math.cos(ang)*dist,bz=nearPort.landing()+Math.sin(ang)*dist;
            var pos=BlockPos.containing(bx,IslandLayout.SEA_LEVEL,bz);
            if(!l.hasChunkAt(pos) || !Slipway.openWater(l.getBlockState(pos))
                || !l.getBlockState(pos.above()).isAir() || chart.yardAt(bx,bz,8)!=null)continue;
            var boat=new net.minecraft.world.entity.vehicle.Boat(l,bx,IslandLayout.SEA_LEVEL+0.6,bz);
            boat.setVariant(style==IslandLayout.HarborStyle.CORSAIR?net.minecraft.world.entity.vehicle.Boat.Type.DARK_OAK
                :style==IslandLayout.HarborStyle.LAGOON?net.minecraft.world.entity.vehicle.Boat.Type.JUNGLE
                :net.minecraft.world.entity.vehicle.Boat.Type.SPRUCE);
            boat.addTag("archipelago.nearshore_fisher");
            if(l.addFreshEntity(boat)){
                var fisher=new Folk(Folk.TYPE.get(),l);
                fisher.key="nearfish:"+boat.getId();
                fisher.site=nearPort;
                fisher.home=pos.above();
                long sid=SeaTerrain.mix(l.getSeed(),pos.getX(),pos.getZ());
                fisher.dress(Folk.Job.FISH,style,Folk.identity(style,sid),1,0,sid);
                fisher.moveTo(bx,IslandLayout.SEA_LEVEL+0.9,bz,l.random.nextFloat()*360f,0);
                if(l.addFreshEntity(fisher))fisher.startRiding(boat,true);
            }
            return;
        }
    }

    /** 2.11.3 Recognizes the FULL island footprint (including Capital 292-block back coast!) as lawful port waters. */
    static WorldChart.Site nearPortForPlayer(WorldChart chart,ServerPlayer p){
        var inside=chart.portNear(p.getBlockX(),p.getBlockZ());
        if(inside!=null)return inside;
        return chart.nearestPort(p.getX(),p.getZ(),380.0);
    }

    static final long SOLO_PIRATE_COOLDOWN_TICKS=3000L; // 2.15.0 Solo wild pirates spawn much less frequently (150s cooldown)
    static final double NAVAL_PATROL_SUPPRESS_RADIUS=520.0;
    private static final Map<ServerLevel,Long> LAST_SOLO_PIRATE_TICK=new WeakHashMap<>();

    static int countSoloPiratesNear(ServerLevel l,double x,double z,double radius){
        double r2=radius*radius;
        int n=0;
        for(var s:Keel.all(l)){
            if(s.tag.getBoolean("wreck") || s.tag.hasUUID("owner") || !s.tag.getBoolean("soloPirate"))continue;
            double dx=s.position().x-x,dz=s.position().z-z;
            if(dx*dx+dz*dz<=r2)n++;
        }
        return n;
    }

    /** 2.15.0 True when a faction deep-sea naval fleet (or live patrolling warship) covers these waters, suppressing wild solo pirates. */
    static boolean isNavalPatrolCovering(ServerLevel l,double x,double z){
        if(Polity.get(l).hasNearbyNavalPatrol(x,z,NAVAL_PATROL_SUPPRESS_RADIUS))return true;
        double r2=280.0*280.0;
        for(var s:Keel.all(l)){
            if(s.tag.getBoolean("wreck") || s.tag.hasUUID("owner") || s.tag.getInt("kind")!=3)continue;
            double dx=s.position().x-x,dz=s.position().z-z;
            if(dx*dx+dz*dz<=r2)return true;
        }
        return false;
    }

    static boolean isRidingMerchantPassenger(ServerLevel l,ServerPlayer p){
        if(p==null)return false;
        UUID uid=p.getUUID();
        for(var s:Keel.all(l)){
            if(!s.tag.getBoolean("wreck") && s.tag.getInt("kind")==2 && s.tag.hasUUID("passengerId")
                && uid.equals(s.tag.getUUID("passengerId")))return true;
        }
        return false;
    }

    /** 2.15.26 Solo wild pirate cooldown scales gently by player rank (still capped at 1 solo pirate per 480 blocks). */
    static long soloPirateCooldownTicks(int playerRank) {
        return switch (Math.clamp(playerRank, 0, 3)) {
            case 0 -> 3800L; // 190s
            case 1 -> 3200L; // 160s
            case 2 -> 2700L; // 135s
            default -> 2200L; // 110s
        };
    }

    /** 2.15.26 Computes wild solo-pirate spawn weight scaled gently with player rank (suppressed by patrols; exempts numerical Pirate Fleets!). */
    static int soloPirateWeight(ServerLevel l,ServerPlayer p,int corsairShips,int threat){
        if(corsairShips<=0 || !canSpawnSoloPirate(l,p))return 0;
        int rank=p!=null?Arcana.highestRank(Arcana.hero(l,p.getUUID())):0;
        if(isNavalPatrolCovering(l,p.getX(),p.getZ())){
            // Deep-sea faction naval patrol still strongly suppresses wild solo pirates (3%/5%/7%/9% residual by rank)
            return l.random.nextInt(100)<(3+rank*2)?1:0;
        }
        if(isRidingMerchantPassenger(l,p)){
            int chance=18+rank*8; // 18% / 26% / 34% / 42%
            return l.random.nextInt(100)<chance?(rank>=2?2:1):0;
        }
        int rankBase=switch(Math.clamp(rank,0,3)){case 0->1;case 1->2;case 2->4;default->6;};
        return Math.min(11,rankBase+Math.min(3,corsairShips/6)+threat/8);
    }

    static boolean canSpawnSoloPirate(ServerLevel l,ServerPlayer p){
        if(p==null)return false;
        int rank=Arcana.highestRank(Arcana.hero(l,p.getUUID()));
        long now=l.getGameTime();
        if(now-LAST_SOLO_PIRATE_TICK.getOrDefault(l,-10_000L)<soloPirateCooldownTicks(rank))return false;
        return countSoloPiratesNear(l,p.getX(),p.getZ(),480.0)<1;
    }

    static boolean canSpawnSoloPirate(ServerLevel l,double x,double z){
        long now=l.getGameTime();
        if(now-LAST_SOLO_PIRATE_TICK.getOrDefault(l,-10_000L)<SOLO_PIRATE_COOLDOWN_TICKS)return false;
        return countSoloPiratesNear(l,x,z,480.0)<1;
    }

    static final int MAX_AMBIENT_SHIPS = 11;
    static final int MAX_AMBIENT_MERCHANTS = 3;
    static final int MAX_AMBIENT_WARSHIPS_WAR = 4;
    static final int MAX_AMBIENT_WARSHIPS_PEACE = 3;
    static final int MAX_AMBIENT_PIRATES = 3;
    static final int MAX_AMBIENT_FISHERS = 1;
    static final long COMBAT_ENGAGE_LINGER_TICKS = 600L; // 30 seconds post-combat retention so pursued targets never vanish mid-battle
    static final double NORMAL_DESPAWN_DIST = 155.0;
    static final double COMBAT_DESPAWN_DIST = 240.0;

    // 2.14.1 Plan A (Cohesive Fleet Formation Projection + Tonnage Compute Budget) & Plan B (Major Battle Bystander Clearing)
    static final double NORMAL_TONNAGE_BUDGET = 19.5; // Normal cruising budget across ALL ships (incl. player fleet GPU/physics load)
    static final double BATTLE_TONNAGE_BUDGET = 22.0; // Dedicated fleet-battle compute budget once distant bystanders yield
    static final int MAX_FLEET_WAVE_SHIPS = 6;        // Max simultaneous hulls per engaged fleet wave (7-10 ship super-fleets use 2nd-echelon reserves)
    static final int MIN_ENGAGED_FLEET_FLOOR = 4;     // Guaranteed minimum wave even if player brings a huge personal armada
    static final double BATTLE_CLEAR_DIST = 110.0;    // Plan B: gracefully retire unrelated non-engaged bystanders >= 110m from players
    static final long FORMATION_STEP_TICKS = 10L;     // 0.5s stagger per companion hull (zero single-tick lag spike!)
    static final long RESERVE_REINFORCE_TICKS = 100L; // 5s flank delay when 2nd-echelon reserve replaces a sunk ship

    private static final class FleetStage {
        final String fleetId;
        int leaderShipId;
        int targetWave;
        long nextSpawnTick;
        long lastAlertTick;
        boolean battleEscalated;
        int peakProjected;
        FleetStage(String fleetId, int leaderShipId, int targetWave, long nextSpawnTick) {
            this.fleetId = fleetId;
            this.leaderShipId = leaderShipId;
            this.targetWave = targetWave;
            this.nextSpawnTick = nextSpawnTick;
            this.peakProjected = 1;
        }
    }
    private static final Map<ServerLevel, Map<String, FleetStage>> FLEET_STAGES = new WeakHashMap<>();

    /** 2.14.1 Tonnage compute weight reflecting real Sable physics + Iris shadow geometry + deck crew cost. */
    static double tonnageWeight(ShipClass sc){
        if(sc==null)return 1.0;
        return switch(sc){
            case SMALL -> 1.0;
            case MEDIUM -> 1.5;
            case CRUISER -> 2.5;
            case FLAGSHIP -> 3.5;
        };
    }

    static double tonnageWeight(Keel s){
        if(s==null || s.tag.getBoolean("wreck") || s.tag.getBoolean("expressDone"))return 0.0;
        if(s.tag.getInt("kind")==4)return 0.8;
        return tonnageWeight(shipClass(s));
    }

    /** Total live compute tonnage across ALL vessels (including player-owned ships). */
    static double totalTonnage(List<Keel> ships){
        double sum=0.0;
        for(var s:ships)sum+=tonnageWeight(s);
        return sum;
    }

    /** True when a numerical Polity fleet is hostile to the given player (or a non-allied Corsair warlord fleet). */
    static boolean isFleetHostileToPlayer(ServerLevel l, Polity.Fleet fleet, ServerPlayer p){
        if(fleet==null || p==null)return false;
        if(fleet.nation==IslandLayout.HarborStyle.CORSAIR){
            return !CorsairWay.isBlackBayAllied(l,p.getUUID());
        }
        if(CorsairWay.isBlackFlagRaised(l,p.getUUID()) && fleet.nation!=IslandLayout.HarborStyle.ASTRAL)return true;
        return Realms.get(l).playerAtWar(p.getUUID(),fleet.nation);
    }

    /** Computes cohesive formation wave target for a Polity fleet (cruising vs active battle). */
    static int desiredFleetWaveSize(ServerLevel l, Polity.Fleet fleet, ServerPlayer nearPlayer, boolean inBattle){
        if(fleet==null || fleet.ships<=0)return 0;
        if(inBattle)return Math.min(fleet.ships,MAX_FLEET_WAVE_SHIPS);
        boolean hostile=isFleetHostileToPlayer(l,fleet,nearPlayer)
            || fleet.nation==IslandLayout.HarborStyle.CORSAIR
            || Realms.get(l).warCount(fleet.nation)>0;
        return Math.min(fleet.ships,hostile?Math.min(5,MAX_FLEET_WAVE_SHIPS):3);
    }

    /** 2.14.1 Plan B: Detects all multi-ship numerical fleets actively engaged in combat near any alive player. */
    static Set<String> activeBattleFleetIds(ServerLevel l, List<Keel> ships, long now){
        var out=new HashSet<String>();
        var polity=Polity.get(l);
        for(var s:ships){
            var t=s.tag;
            if(t.hasUUID("owner") || t.getBoolean("wreck") || t.getBoolean("exercise") || t.getBoolean("underConstruction"))continue;
            int kind=t.getInt("kind");
            if(kind!=1 && kind!=3)continue;
            String fid=t.getString("fleetId");
            if(fid.isEmpty())continue;
            boolean fighting=now<t.getLong("engagedUntil") || t.getInt("boarding")>0;
            if(!fighting)continue;
            var pos=s.position();
            if(!l.hasNearbyAlivePlayer(pos.x,pos.y,pos.z,COMBAT_DESPAWN_DIST))continue;
            var fleet=polity.fleetById(fid);
            if(fleet!=null && fleet.ships>=2)out.add(fid);
        }
        return out;
    }

    /** True when the given player is within a live Major Fleet Battle zone (suspends peacetime clutter spawns). */
    static boolean isPlayerInMajorFleetBattle(ServerLevel l, List<Keel> ships, Set<String> engagedFleetIds, ServerPlayer p){
        if(engagedFleetIds==null || engagedFleetIds.isEmpty() || p==null)return false;
        double r2=COMBAT_DESPAWN_DIST*COMBAT_DESPAWN_DIST;
        for(var s:ships){
            if(s.tag.getBoolean("wreck") || s.tag.hasUUID("owner"))continue;
            String fid=s.tag.getString("fleetId");
            if(!fid.isEmpty() && engagedFleetIds.contains(fid) && s.position().distanceToSqr(p.position())<=r2)return true;
        }
        return false;
    }

    /**
     * 2.14.1 Plan B: Gracefully retires unrelated distant (>= BATTLE_CLEAR_DIST) non-engaged bystanders
     * (P4 fishers -> P3 merchants -> P2 uninvolved bystander warships/pirates) back to the numerical world
     * with ZERO damage and ZERO fleet loss, freeing 100% of GPU & Sable physics capacity for the engaged fleet battle!
     * NEVER retires P0 (player/passenger/boarding/construction/landingCraft), P1 (engaged/flagship/wounded),
     * or any ship belonging to an engaged fleet.
     */
    static int retireBystandersForBattle(ServerLevel l, List<Keel> ships, Set<String> engagedFleetIds, double targetTonnage, long now){
        var candidates=new ArrayList<Keel>();
        for(var s:ships){
            var t=s.tag;
            int prio=retentionPriority(l,s,now);
            if(prio<2 || t.getBoolean("wreck") || t.getBoolean("exercise"))continue;
            if(now<t.getLong("engagedUntil"))continue;
            String fid=t.getString("fleetId");
            if(!fid.isEmpty() && engagedFleetIds!=null && engagedFleetIds.contains(fid))continue;
            var pos=s.position();
            if(l.hasNearbyAlivePlayer(pos.x,pos.y,pos.z,BATTLE_CLEAR_DIST))continue;
            candidates.add(s);
        }
        if(candidates.isEmpty())return 0;
        // Retire lowest importance first: P4 fisher -> P3 merchant -> P2 unrelated bystander warship; farthest first!
        candidates.sort((a,b)->{
            int pa=retentionPriority(l,a,now),pb=retentionPriority(l,b,now);
            if(pa!=pb)return Integer.compare(pb,pa);
            double da=nearestPlayerDistSq(l,a.position()),db=nearestPlayerDistSq(l,b.position());
            return Double.compare(db,da);
        });
        int retired=0;
        var d=Campaign.get(l);
        double curTonnage=totalTonnage(ships);
        for(var victim:candidates){
            if(targetTonnage>=0.0 && curTonnage<=targetTonnage)break;
            SubLevelContainer.getContainer(l).removeSubLevel(victim.body,SubLevelRemovalReason.REMOVED);
            Keel.register(d).remove(victim.key());
            ships.remove(victim);
            curTonnage-=tonnageWeight(victim);
            retired++;
        }
        if(retired>0){
            d.setDirty();
            Keel.invalidate(l);
        }
        return retired;
    }

    private static double nearestPlayerDistSq(ServerLevel l, Vec3 pos){
        double best=Double.MAX_VALUE;
        for(var p:l.players()){
            if(p.isSpectator() || !p.isAlive())continue;
            double d2=p.position().distanceToSqr(pos);
            if(d2<best)best=d2;
        }
        return best;
    }

    /** Queues cohesive formation staging for a numerical Polity fleet (both cruising encounters & battle escalation). */
    static void stageFleetFormation(ServerLevel l, Polity.Fleet fleet, Keel leader, ServerPlayer nearPlayer, boolean inBattle){
        if(fleet==null || leader==null || fleet.ships<2)return;
        long now=l.getGameTime();
        int targetWave=desiredFleetWaveSize(l,fleet,nearPlayer,inBattle);
        if(targetWave<=1)return;
        var map=FLEET_STAGES.computeIfAbsent(l,k->new HashMap<>());
        var st=map.get(fleet.id);
        if(st==null){
            st=new FleetStage(fleet.id,leader.id,targetWave,now+FORMATION_STEP_TICKS);
            st.battleEscalated=inBattle;
            map.put(fleet.id,st);
        }else{
            st.leaderShipId=leader.id;
            st.targetWave=Math.max(st.targetWave,targetWave);
            if(inBattle)st.battleEscalated=true;
            st.nextSpawnTick=Math.min(st.nextSpawnTick,now+FORMATION_STEP_TICKS);
        }
    }

    /** Selects authentic naval ShipClass for the next vessel in a Polity fleet formation. */
    static ShipClass chooseFleetShipClass(ServerLevel l, Polity.Fleet fleet, int alreadyProjected, boolean flagshipPresent, int activeCruisers){
        if(fleet.hasFlagship && !flagshipPresent && !hasActiveFlagship(l,fleet.nation))return ShipClass.FLAGSHIP;
        if(fleet.index<=2 && alreadyProjected<=1 && activeCruisers<4)return ShipClass.CRUISER;
        if(alreadyProjected%2==1)return ShipClass.MEDIUM;
        return ShipClass.SMALL;
    }

    /**
     * 2.14.1 Unified Plan A + Plan B Coordinator (runs every 10 ticks):
     * 1) Detects engaged multi-ship fleets, clears distant unrelated bystanders (Plan B),
     *    and deploys full battle waves (up to 6 hulls) + 2nd-echelon flanking reserves for 7-10 ship super-fleets;
     * 2) Smoothly finishes staggered cruising formation projection (0.5s per hull, zero lag spike) within tonnage budget.
     */
    static void tickFleetCoordinator(ServerLevel l, List<Keel> ships, long now){
        if(l.players().isEmpty())return;
        var polity=Polity.get(l);
        var chart=WorldChart.of(l.getSeed());
        var stages=FLEET_STAGES.computeIfAbsent(l,k->new HashMap<>());
        var engagedFleetIds=activeBattleFleetIds(l,ships,now);

        // Escalate any engaged multi-ship fleet into full battle wave staging!
        for(String fid:engagedFleetIds){
            var fleet=polity.fleetById(fid);
            if(fleet==null || fleet.status!=Polity.FleetStatus.ACTIVE || fleet.ships<=1)continue;
            Keel anchor=findFleetAnchor(ships,fid);
            if(anchor==null)continue;
            var nearP=nearestAlivePlayer(l,anchor.position(),COMBAT_DESPAWN_DIST);
            if(nearP==null)continue;
            stageFleetFormation(l,fleet,anchor,nearP,true);
        }
        if(stages.isEmpty())return;

        // Plan B: While a major fleet battle is active, proactively clear distant unrelated bystanders when load > 15.5 tonnage!
        if(!engagedFleetIds.isEmpty() && totalTonnage(ships)>BATTLE_TONNAGE_BUDGET-6.5){
            retireBystandersForBattle(l,ships,engagedFleetIds,BATTLE_TONNAGE_BUDGET-7.5,now);
        }

        var projections=Projection.read(l);
        var byId=new HashMap<Integer,Keel>();
        int activeCruisers=0;
        for(var s:ships){
            byId.put(s.id,s);
            if(!s.tag.hasUUID("owner") && !s.tag.getBoolean("wreck") && shipClass(s)==ShipClass.CRUISER)activeCruisers++;
        }

        var iter=stages.entrySet().iterator();
        while(iter.hasNext()){
            var entry=iter.next();
            String fid=entry.getKey();
            var st=entry.getValue();
            var fleet=polity.fleetById(fid);
            boolean inBattle=engagedFleetIds.contains(fid);
            if(fleet==null || fleet.status!=Polity.FleetStatus.ACTIVE || fleet.ships<=0){
                iter.remove();continue;
            }
            Keel leader=byId.get(st.leaderShipId);
            if(leader==null || leader.tag.getBoolean("wreck") || !fid.equals(leader.tag.getString("fleetId"))){
                leader=findFleetAnchor(ships,fid);
                if(leader==null){iter.remove();continue;}
                st.leaderShipId=leader.id;
            }
            var nearP=nearestAlivePlayer(l,leader.position(),inBattle?COMBAT_DESPAWN_DIST:220.0);
            if(nearP==null){iter.remove();continue;}

            int projected=projections.counts.getOrDefault(fid,0);
            st.peakProjected=Math.max(st.peakProjected,projected);
            int desired=Math.min(fleet.ships,inBattle?MAX_FLEET_WAVE_SHIPS:Math.min(st.targetWave,fleet.ships));
            if(projected>=desired || projected>=fleet.ships){
                if(!inBattle)iter.remove(); // Cruising formation complete!
                continue;
            }
            if(now<st.nextSpawnTick)continue;

            boolean flagshipPresent=hasFleetFlagshipOnMap(ships,fid);
            var nextClass=chooseFleetShipClass(l,fleet,projected,flagshipPresent,activeCruisers);
            double nextWeight=tonnageWeight(nextClass);
            double budget=inBattle?BATTLE_TONNAGE_BUDGET:NORMAL_TONNAGE_BUDGET;
            double curTonnage=totalTonnage(ships);

            if(curTonnage+nextWeight>budget){
                if(inBattle || isFleetHostileToPlayer(l,fleet,nearP)){
                    retireBystandersForBattle(l,ships,engagedFleetIds,Math.max(0.0,budget-nextWeight),now);
                    curTonnage=totalTonnage(ships);
                }
            }
            // Guarantee engaged battle fleets at least MIN_ENGAGED_FLEET_FLOOR hulls even if player brought a massive personal armada!
            boolean guaranteedFloor=inBattle && projected<Math.min(fleet.ships,MIN_ENGAGED_FLEET_FLOOR);
            if(curTonnage+nextWeight>budget+0.5 && !guaranteedFloor){
                st.nextSpawnTick=now+40L;
                continue;
            }

            boolean isReserveReplacement=inBattle && projected<st.peakProjected;
            Keel companion=spawnFleetCompanion(l,chart,fleet,leader,nearP,projections,nextClass,projected,inBattle);
            if(companion!=null){
                ships.add(companion);
                byId.put(companion.id,companion);
                if(nextClass==ShipClass.CRUISER)activeCruisers++;
                st.peakProjected=Math.max(st.peakProjected,projections.counts.getOrDefault(fid,projected+1));
                st.nextSpawnTick=now+(isReserveReplacement?RESERVE_REINFORCE_TICKS:FORMATION_STEP_TICKS);
                if(inBattle && now-st.lastAlertTick>=240L){
                    st.lastAlertTick=now;
                    String alert=isReserveReplacement
                        ?("⚔ 敌方「"+fleet.name+"」后备梯队战舰正从侧翼投入战场！（该舰队现存 "+fleet.ships+" 艘）")
                        :("⚔ 侦测到「"+fleet.name+"」整编主力舰队（共 "+fleet.ships+" 艘）正列阵压境！");
                    for(var pl:l.players())if(!pl.isSpectator() && pl.isAlive()
                        && pl.position().distanceToSqr(leader.position())<=COMBAT_DESPAWN_DIST*COMBAT_DESPAWN_DIST){
                        msg(pl,alert);
                    }
                }
                break; // At most 1 SubLevel hull constructed per 10-tick beat for butter-smooth FPS!
            }else{
                st.nextSpawnTick=now+40L;
            }
        }
    }

    private static Keel findFleetAnchor(List<Keel> ships, String fleetId){
        Keel best=null;
        for(var s:ships){
            if(s.tag.hasUUID("owner") || s.tag.getBoolean("wreck"))continue;
            if(!fleetId.equals(s.tag.getString("fleetId")))continue;
            if(best==null || s.tag.getBoolean("flagship") && !best.tag.getBoolean("flagship"))best=s;
        }
        return best;
    }

    private static boolean hasFleetFlagshipOnMap(List<Keel> ships, String fleetId){
        for(var s:ships){
            if(s.tag.hasUUID("owner") || s.tag.getBoolean("wreck"))continue;
            if(fleetId.equals(s.tag.getString("fleetId")) && (s.tag.getBoolean("flagship") || shipClass(s)==ShipClass.FLAGSHIP))return true;
        }
        return false;
    }

    private static ServerPlayer nearestAlivePlayer(ServerLevel l, Vec3 pos, double maxDist){
        double best=maxDist*maxDist;
        ServerPlayer chosen=null;
        for(var p:l.players()){
            if(p.isSpectator() || !p.isAlive() || p.getY()>120)continue;
            double d2=p.position().distanceToSqr(pos);
            if(d2<=best){best=d2;chosen=p;}
        }
        return chosen;
    }

    /** Spawns one companion hull for a staged Polity fleet in clean line-abreast/echelon formation (supports all 10 factions incl. Corsair fleets!). */
    static Keel spawnFleetCompanion(ServerLevel l, WorldChart chart, Polity.Fleet fleet, Keel leader, ServerPlayer anchorPlayer,
        Projection projections, ShipClass shipClass, int slotIndex, boolean inBattle){
        var style=fleet.nation;
        boolean corsair=style==IslandLayout.HarborStyle.CORSAIR;
        int kind=corsair?1:3;
        var rng=l.random;
        long seed=rng.nextLong();
        Slipway design=null;
        String customLabel="";
        if(corsair){
            boolean foreignRefit=shipClass!=ShipClass.FLAGSHIP && rng.nextInt(100)<45;
            if(foreignRefit){
                var donors=new IslandLayout.HarborStyle[]{
                    IslandLayout.HarborStyle.SOUTHERN,IslandLayout.HarborStyle.NORTHERN,IslandLayout.HarborStyle.SAKURA,
                    IslandLayout.HarborStyle.SAFFRON,IslandLayout.HarborStyle.LAGOON,IslandLayout.HarborStyle.FOUNDRY,
                    IslandLayout.HarborStyle.WINDMILL,IslandLayout.HarborStyle.NEUTRAL
                };
                int t=Armada.type(donors[rng.nextInt(donors.length)],shipClass);
                if(t>=0){
                    design=new Slipway(t,0,0,0,rng.nextBoolean()?0:2,0).applyPirateRefit(seed);
                    customLabel=fleet.name+" · 改装"+design.plan.name();
                }
            }
            if(design==null){
                int t=Armada.type(IslandLayout.HarborStyle.CORSAIR,shipClass);
                if(t<0)t=Armada.type(IslandLayout.HarborStyle.CORSAIR,ShipClass.MEDIUM);
                if(t>=0){
                    design=new Slipway(t,0,0,0,0,0).applyPirateRefit(seed);
                    customLabel=fleet.name+" · "+design.name;
                }
            }
        }else{
            int t=Armada.type(style,shipClass);
            if(t<0)t=Armada.type(style,ShipClass.MEDIUM);
            if(t<0)t=Armada.type(style,ShipClass.SMALL);
            if(t>=0)design=new Slipway(t,0,0,0,0,0);
        }
        if(design==null)return null;

        var nearPort=anchorPlayer!=null?nearPortForPlayer(chart,anchorPlayer):null;
        var lPos=leader.position();
        // Structured echelon / line-abreast offsets around the fleet flagship/leader (32-64 blocks apart -> zero stacking!)
        double[][] offsets={
            {34,-14},{-34,-14},{60,-32},{-60,-32},{30,28},{-30,28},{0,-44},{46,16},{-46,16}
        };
        var candidates=new ArrayList<BlockPos>();
        int startOff=Math.floorMod(slotIndex,offsets.length);
        for(int k=0;k<offsets.length;k++){
            double[] off=offsets[(startOff+k)%offsets.length];
            Vec3 pt=lPos.add(leader.right.scale(off[0])).add(leader.forward.scale(off[1]));
            candidates.add(BlockPos.containing(pt.x,65,pt.z));
        }
        // Fallback: flanking open-sea horizon ring around the anchor player (112-148 blocks away)
        if(anchorPlayer!=null){
            double baseAng=Math.atan2(lPos.z-anchorPlayer.getZ(),lPos.x-anchorPlayer.getX());
            for(int ring=0;ring<2;ring++)for(int step=0;step<12;step++){
                double ang=baseAng+(step-6)*(Math.PI/9.0);
                double rad=114.0+ring*18.0;
                candidates.add(BlockPos.containing(anchorPlayer.getX()+Math.cos(ang)*rad,65,anchorPlayer.getZ()+Math.sin(ang)*rad));
            }
        }

        for(var o:candidates){
            if(l.hasNearbyAlivePlayer(o.getX()+.5,65,o.getZ()+.5,68.0))continue;
            if(chart.yardAt(o.getX()+.5,o.getZ()+.5,design.length*.55)!=null)continue;
            if(nearPort!=null && HarborDispatch.insideInnerBasin(nearPort,o.getX()+.5,o.getZ()+.5))continue;
            if(!openSeaClear(l,chart,o.getX()+.5,o.getZ()+.5,Math.max(3,design.depth),Math.max(20.0,design.length*0.60)))continue;
            if(!design.issue(l,o).isEmpty() || !design.berthConflict(l,o,false).isEmpty() || ambientShipTooClose(l,o,design))continue;
            if(!l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(o).inflate(22),
                e->e instanceof net.minecraft.world.entity.player.Player || e instanceof Folk).isEmpty())continue;
            var s=design.build(l,null,o,kind,true);
            if(s==null)continue;
            var polity=Polity.get(l);
            var cmdr=polity.officer(fleet.commanderId);
            s.tag.putString("nation",style.getSerializedName());
            if(shipClass==ShipClass.FLAGSHIP)s.tag.putBoolean("flagship",true);
            if(corsair){
                s.tag.putBoolean("pirateRefit",true);
                s.tag.putInt("pirateClan",polity.pirateCodeIdx==3 && fleet.index>=1 ? 10+fleet.index : 0);
                if(!customLabel.isEmpty()){
                    s.tag.putString("name",customLabel+" · "+s.id);
                    s.body.setName(s.tag.getString("name"));
                }
            }
            projections.attach(s.tag,fleet.id);
            projections.counts.merge(fleet.id,1,Integer::sum);
            s.tag.putString("fleetName",fleet.name);
            s.tag.putString("commanderName",cmdr==null?"":cmdr.name);
            s.tag.putLong("born",l.getGameTime());
            s.tag.putBoolean("auto",true);
            assignMission(l,chart,s,nearPort,fleet);
            if(inBattle){
                s.tag.putLong("engagedUntil",l.getGameTime()+COMBAT_ENGAGE_LINGER_TICKS);
                order(s,"patrol",lPos.x,lPos.z,0);
            }else{
                double side=(slotIndex%2==0?1.0:-1.0)*(24.0+(slotIndex/2)*14.0);
                double back=16.0+(slotIndex/2)*12.0;
                s.tag.putDouble("ox",side);
                s.tag.putDouble("oz",back);
                order(s,"follow",lPos.x,lPos.z,leader.id);
            }
            return s;
        }
        return null;
    }

    /**
     * 2.14.0 Five-tier ship retention priority (0 = highest protection, 4 = retired first):
     * P0: Player ships, passenger ships, player aboard, under construction, active boarding, siege landingCraft (NEVER auto-despawn/evict)
     * P1: Engaging warships/pirates, flagships, wounded combat ships (<80% HP) — 30s linger + 240m retention radius
     * P2: Active theater/patrol warships & pirates
     * P3: Peaceful merchants (retirable back to numerical world when combat fleets need a slot)
     * P4: Offshore fishers & sunk wrecks (first to yield)
     */
    static int retentionPriority(ServerLevel l, Keel s, long now){
        if(s==null)return 4;
        var t=s.tag;
        if(t.hasUUID("owner") || t.hasUUID("passengerId") || t.getBoolean("underConstruction")
            || t.getInt("boarding")>0 || t.getBoolean("landingCraft") || hasPlayerAboard(l,s))return 0;
        if(t.getBoolean("wreck"))return 4;
        int kind=t.getInt("kind");
        if(kind==1 || kind==3){
            if(now<t.getLong("engagedUntil") || t.getBoolean("flagship") || s.percent()<80)return 1;
            return 2;
        }
        if(kind==2)return 3;
        return 4;
    }

    /** Retires the farthest idle P4 fisher or P3 merchant (>=95m from players) back to numerical world when combat ships need a slot. */
    static Keel retireLowestPriorityForCombat(ServerLevel l, List<Keel> ships, ServerPlayer requester, long now){
        Keel victim=null;
        int bestPrio=-1;
        double bestDistSq=-1.0;
        for(var s:ships){
            int prio=retentionPriority(l,s,now);
            if(prio<3 || s.tag.getBoolean("wreck") || s.tag.getBoolean("exercise"))continue;
            if(now<s.tag.getLong("engagedUntil"))continue;
            var pos=s.position();
            if(l.hasNearbyAlivePlayer(pos.x,pos.y,pos.z,95.0))continue;
            double d2=requester!=null?pos.distanceToSqr(requester.position()):0.0;
            if(prio>bestPrio || (prio==bestPrio && d2>bestDistSq)){
                bestPrio=prio;bestDistSq=d2;victim=s;
            }
        }
        if(victim==null)return null;
        var d=Campaign.get(l);
        SubLevelContainer.getContainer(l).removeSubLevel(victim.body,SubLevelRemovalReason.REMOVED);
        Keel.register(d).remove(victim.key());
        ships.remove(victim);
        d.setDirty();
        Keel.invalidate(l);
        return victim;
    }

    /** Selects next ambient vessel category strictly coupled to Polity numerical fleet positions with independent per-type caps. */
    static int chooseAmbientKind(ServerLevel l,ServerPlayer p,int merchants,int fishers,int warships,int pirates){
        var chart=WorldChart.of(l.getSeed());
        var polity=Polity.get(l);
        var realms=Realms.get(l);
        var nearPort=nearPortForPlayer(chart,p);
        var nearSite=nearPort!=null?nearPort:chart.at(p.getBlockX(),p.getBlockZ());
        var midSeaPort=chart.nearestPort(p.getX(),p.getZ(),540.0);
        boolean offshoreFishingZone=midSeaPort!=null && nearPort==null;
        var portRealm=nearPort!=null?realms.owner(chart,nearPort):null;
        boolean corsairWaters=nearPort!=null && portRealm!=null && portRealm.flag()==IslandLayout.HarborStyle.CORSAIR;
        boolean guardedLawfulPort=nearPort!=null && !corsairWaters;

        // 1. Compute independent per-type caps (backed by real numerical Polity fleets & voyages)
        var presentFleet=polity.nearestActiveFleetNear(p.getX(),p.getZ(),420.0,false);
        var localFlag=presentFleet!=null?presentFleet.nation:(portRealm!=null?portRealm.flag():null);
        int nearbyFleetShips=localFlag!=null?polity.nearbyFleetShips(localFlag,p.getX(),p.getZ(),420.0):0;
        boolean playerHostileFleet=presentFleet!=null && isFleetHostileToPlayer(l,presentFleet,p);
        boolean activeConflict=playerHostileFleet
            || (nearSite!=null && Sieges.get(l).siegeAt(nearSite)!=null)
            || (localFlag!=null && realms.warCount(localFlag)>0 && nearbyFleetShips>0);
        var projectedCounts=Projection.read(l).counts;
        boolean unprojectedNearbyWarFleet=presentFleet!=null && presentFleet.ships>0 && projectedCounts.getOrDefault(presentFleet.id,0)==0;
        int warshipCap=nearbyFleetShips>0
            ? Math.min(activeConflict?MAX_AMBIENT_WARSHIPS_WAR:MAX_AMBIENT_WARSHIPS_PEACE,nearbyFleetShips)
            : (guardedLawfulPort && localFlag!=null && polity.totalShips(localFlag)>0 ? 1 : 0);
        // 2.14.1 Plan A: An unprojected nearby Polity fleet is NEVER blocked from projecting its lead hull by third-party bystander warships!
        if(unprojectedNearbyWarFleet && (playerHostileFleet || activeConflict))warshipCap=Math.max(warshipCap,warships+1);

        var nearbyCorsairFleet=polity.nearestCorsairFleet(p.getX(),p.getZ(),460.0);
        boolean unprojectedCorsairFleet=nearbyCorsairFleet!=null && nearbyCorsairFleet.ships>0
            && projectedCounts.getOrDefault(nearbyCorsairFleet.id,0)==0
            && (!guardedLawfulPort || l.getGameTime()>=6000L);
        int pirateCap;
        if(corsairWaters){
            pirateCap=MAX_AMBIENT_PIRATES;
        }else if(guardedLawfulPort){
            pirateCap=(nearbyCorsairFleet!=null && l.getGameTime()>=6000L)?Math.min(MAX_AMBIENT_PIRATES,nearbyCorsairFleet.ships):0;
        }else{
            pirateCap=nearbyCorsairFleet!=null?Math.min(MAX_AMBIENT_PIRATES,Math.max(2,nearbyCorsairFleet.ships))
                :(polity.totalShips(IslandLayout.HarborStyle.CORSAIR)>0 && canSpawnSoloPirate(l,p)?1:0);
        }
        if(unprojectedCorsairFleet)pirateCap=Math.max(pirateCap,pirates+1);
        // 2.15.29 Pure numerical-world merchant projection: never spawn orphan non-voyage merchants or Free Port merchants inside Corsair Bay!
        var nearbyVoyage=corsairWaters?null:polity.nearestVoyageNear(p.getX(),p.getZ(),780.0,Projection.read(l).voyages);
        int merchantCap=nearbyVoyage!=null?MAX_AMBIENT_MERCHANTS:0;
        int fisherCap=offshoreFishingZone?MAX_AMBIENT_FISHERS:0;

        // 2. Wartime / Siege Priority: project combat warships & raiding pirates FIRST before peaceful merchants!
        if(activeConflict){
            if(warships<warshipCap && (pirates>=pirateCap || l.random.nextInt(100)<68))return 3;
            if(pirates<pirateCap)return 1;
        }

        // 3. Peacetime independent-cap selection
        if(offshoreFishingZone && fishers<fisherCap && l.random.nextInt(100)<20)return 4;
        if(!activeConflict && merchants<merchantCap && l.random.nextInt(100)<48)return 2;

        int picked=chooseEncounterKind(l,p);
        if(picked==1 && pirates>=pirateCap)picked=warships<warshipCap?3:(merchants<merchantCap?2:(fishers<fisherCap?4:0));
        if(picked==3 && warships>=warshipCap)picked=pirates<pirateCap?1:(merchants<merchantCap?2:(fishers<fisherCap?4:0));
        if(picked==2 && merchants>=merchantCap)picked=warships<warshipCap?3:(pirates<pirateCap?1:(fishers<fisherCap?4:0));
        if(picked==4 && fishers>=fisherCap)picked=merchants<merchantCap?2:0;
        // Final strict cap guard so each category strictly respects its own independent ceiling
        if(picked==1 && pirates>=pirateCap)return 0;
        if(picked==2 && merchants>=merchantCap)return 0;
        if(picked==3 && warships>=warshipCap)return 0;
        if(picked==4 && fishers>=fisherCap)return 0;
        return picked;
    }

    /** Ensures ambient & slipway spawns keep generous open-water clearance from all live vessels (extra buffer around underConstruction!). */
    static boolean ambientShipTooClose(ServerLevel l,BlockPos o,Slipway design){
        double ox=o.getX()+.5,oz=o.getZ()+.5;
        for(var s:Keel.all(l)){
            if(s.tag.getBoolean("wreck"))continue;
            boolean building=s.tag.getBoolean("underConstruction");
            double minGap=building
                ? (design.length+s.tag.getInt("length"))*0.65+26.0
                : (design.length+s.tag.getInt("length"))*0.58+20.0;
            if(Math.hypot(s.position().x-ox,s.position().z-oz)<minGap)return true;
        }
        return false;
    }

    /** 2.0.0 Spawns a sparse numerical-world offshore small/medium fishing vessel (kind=4) in mid/far sea waters. */
    static Keel spawnFishingBoat(ServerLevel l,ServerPlayer p){
        var chart=WorldChart.of(l.getSeed());
        var site=chart.nearestPort(p.getX(),p.getZ(),460.0);
        if(site==null || site.frontier())return null;
        var realm=Realms.get(l).owner(chart,site);
        var style=realm!=null?realm.flag():(site.style()==IslandLayout.HarborStyle.WILD?IslandLayout.HarborStyle.NEUTRAL:site.style());
        if(Polity.get(l).totalShips(style)<=0)return null; // Backed by numerical-world maritime capacity
        int type=l.random.nextInt(100)<60?1:2; // offshore small/medium wooden fishing vessel
        var design=new Slipway(type,0,0,1,1,0);
        int startI=l.random.nextInt(12);
        for(int ring=0;ring<3;ring++)for(int k=0;k<12;k++){
            int i=(startI+k)%12;
            double radius=86+ring*20;
            double angle=i*Math.PI/6.0;
            var o=BlockPos.containing(p.getX()+Math.cos(angle)*radius,65,p.getZ()+Math.sin(angle)*radius);
            if(l.hasNearbyAlivePlayer(o.getX()+.5,65,o.getZ()+.5,52)
                || chart.yardAt(o.getX()+.5,o.getZ()+.5,design.length*.65)!=null
                || HarborDispatch.insideInnerBasin(site,o.getX()+.5,o.getZ()+.5)
                || !openSeaClear(l,chart,o.getX()+.5,o.getZ()+.5,3,18.0))continue;
            if(!design.issue(l,o).isEmpty() || !design.berthConflict(l,o,false).isEmpty() || ambientShipTooClose(l,o,design))continue;
            var s=design.build(l,null,o,4,true);
            if(s==null)continue;
            String fishName=switch(style){
                case SAKURA -> "明州远海渔船";
                case SOUTHERN -> "瓦伦远洋渔船";
                case NORTHERN -> "峡湾捕鱼船";
                case SAFFRON -> "巴尔卡渔船";
                case LAGOON -> "南洋捕鱼船";
                case FOUNDRY -> "铁炉捕鱼艇";
                case WINDMILL -> "泽兰远海渔船";
                case CORSAIR -> "黑湾捕鱼船";
                default -> "自由港渔船";
            };
            s.tag.putString("nation",style.getSerializedName());
            s.tag.putString("name",fishName+" · "+s.id);
            s.body.setName(s.tag.getString("name"));
            s.tag.putLong("born",l.getGameTime());
            s.tag.putBoolean("auto",false);
            assignMission(l,chart,s,site,null);
            return s;
        }
        return null;
    }

    /** Macro-Driven Ship Encounter Logic: strictly derives pirate/merchant/warship weights from local Polity fleet positions, Trade & Threat! */
    static int chooseEncounterKind(ServerLevel l,ServerPlayer p){
        var chart=WorldChart.of(l.getSeed());
        var polity=Polity.get(l);
        var realms=Realms.get(l);
        var nearPort=nearPortForPlayer(chart,p);
        var site=nearPort!=null?nearPort:chart.at(p.getBlockX(),p.getBlockZ());
        var presentFleet=polity.nearestActiveFleetNear(p.getX(),p.getZ(),420.0,false);
        var realm=site!=null?realms.owner(chart,site):chart.territory(p.getBlockX(),p.getBlockZ());
        var nation=presentFleet!=null?presentFleet.nation:(realm!=null?realm.flag():IslandLayout.HarborStyle.NEUTRAL);

        int corsairShips=polity.totalShips(IslandLayout.HarborStyle.CORSAIR);
        var nearbyCorsair=polity.nearestCorsairFleet(p.getX(),p.getZ(),460.0);
        int nearbyNavy=polity.nearbyFleetShips(nation,p.getX(),p.getZ(),420.0);
        int wars=realms.warCount(nation);
        int threat=Math.max(0,polity.pirateThreat(site));
        var stance=polity.ledger(nation).stance;
        double tradeVol=Exchange.get(l).root.getDouble("sliceVolume");

        boolean guardedLawfulPort=nearPort!=null && (realm==null || realm.flag()!=IslandLayout.HarborStyle.CORSAIR);
        int pirateW;
        if(nation==IslandLayout.HarborStyle.CORSAIR && nearPort!=null){
            pirateW=56;
        }else if(guardedLawfulPort){
            // At lawful ports, pirates only appear if an actual Polity Corsair fleet is raiding within 460 blocks after early grace!
            pirateW=(nearbyCorsair!=null && l.getGameTime()>=6000L)?(22+nearbyCorsair.ships*5+threat):0;
        }else{
            // Open sea: full encounter weight for numerical Pirate Warlord fleets (exempt from suppression!);
            // solo independent pirates (wild sea mobs) are heavily suppressed near patrolling faction naval fleets!
            pirateW=corsairShips<=0?0:(nearbyCorsair!=null?(28+nearbyCorsair.ships*5)
                :soloPirateWeight(l,p,corsairShips,threat));
        }

        int merchantW=28+(int)Math.min(36,tradeVol/2000.0)+(stance==Polity.Stance.TRADE_BOOM?22:0)
            +(nation==IslandLayout.HarborStyle.NEUTRAL?24:0)-(wars*8)-(threat/4);
        merchantW=Math.max(10,merchantW);

        // Warships only spawn where Polity fleets actually operate nearby (or 1 light harbor watch in a port)
        int warshipW=nearbyNavy>0
            ?(10+nearbyNavy*5+wars*20+(stance==Polity.Stance.MILITARY_BUILDUP || stance==Polity.Stance.EXPANSION?14:0)
                +(site!=null && Sieges.get(l).siegeAt(site)!=null?32:0))
            :(guardedLawfulPort && polity.totalShips(nation)>0 ? 8 : 0);

        int total=pirateW+merchantW+warshipW;
        if(total<=0)return 0;
        int roll=l.random.nextInt(total);
        if(roll<pirateW)return 1;
        if(roll<pirateW+merchantW)return 2;
        return 3;
    }
    private static boolean farFromPlayers(ServerLevel l,Keel ship,double dist){
        var center=ship.position();
        return !l.hasNearbyAlivePlayer(center.x,center.y,center.z,dist);
    }
    static int flagshipPlan(IslandLayout.HarborStyle style){
        return Armada.type(style,ShipClass.FLAGSHIP);
    }
    static ShipClass shipClass(Keel ship){
        var plan=Armada.plan(ship.tag.getInt("designType"));
        if(plan!=null)return plan.shipClass();
        if(ship.tag.getBoolean("flagship"))return ShipClass.FLAGSHIP;
        var nation=ship.nation();
        String name=ship.name();
        int serial=name.lastIndexOf(" · ");
        if(serial>=0)name=name.substring(0,serial);
        for(var legacy:Armada.plans())
            if(legacy.style()==nation && name.endsWith(legacy.name()))return legacy.shipClass();
        int length=ship.tag.getInt("length");
        return length>=60?ShipClass.FLAGSHIP:length>=39?ShipClass.CRUISER:length>=30?ShipClass.MEDIUM:ShipClass.SMALL;
    }
    /** Enforces lore & perf rule: each faction may have at most ONE active maximum-tonnage flagship in the world. */
    static boolean hasActiveFlagship(ServerLevel l,IslandLayout.HarborStyle style){
        String nat=style.getSerializedName();
        var registry=Keel.register(Campaign.get(l));
        for(String key:registry.getAllKeys()){
            var tag=registry.getCompound(key);
            if(!tag.hasUUID("uuid") || tag.getBoolean("wreck") || tag.getBoolean("expressDone")
                    || !nat.equals(tag.getString("nation")))continue;
            var plan=Armada.plan(tag.getInt("designType"));
            if(tag.getBoolean("flagship") || (plan!=null ? plan.shipClass()==ShipClass.FLAGSHIP : tag.getInt("length")>=60))
                return true;
        }
        for(var s:Keel.all(l))if(!s.tag.getBoolean("wreck") && !s.tag.getBoolean("expressDone")
            && nat.equals(s.tag.getString("nation")) && shipClass(s)==ShipClass.FLAGSHIP)return true;
        return false;
    }
    private static boolean heavyNearSpawn(ServerLevel level,List<Keel> heavy,Vec3 spawn){
        double rangeSq=220*220;
        for(var ship:heavy){
            var pos=ship.position();
            if(pos.distanceToSqr(spawn)<=rangeSq)return true;
            for(var player:level.players())
                if(player.distanceToSqr(spawn)<=rangeSq && player.distanceToSqr(pos)<=rangeSq)return true;
        }
        return false;
    }
    static Keel encounter(ServerPlayer p,int kind){
        return encounter(p,kind,false);
    }
    static Keel encounter(ServerPlayer p,int kind,boolean exercise){
        var l=p.serverLevel();
        var chart=WorldChart.of(l.getSeed());
        var port=chart.portNear(p.getBlockX(),p.getBlockZ());
        var site=port!=null?port:chart.at(p.getBlockX(),p.getBlockZ());
        var polity=Polity.get(l);
        var realm=site!=null?Realms.get(l).owner(chart,site):chart.territory(p.getBlockX(),p.getBlockZ());
        var presentFleet=!exercise && kind==3?polity.nearestActiveFleetNear(p.getX(),p.getZ(),420.0,false):null;
        Polity.TradeVoyage linkedVoyage=null;
        int merchantRouteTier=0; // 0=short-haul NEUTRAL small/med, 1=long-haul cross-faction NEUTRAL med/large, 2=ASTRAL exclusive
        if(kind==2){
            if(!exercise){
                var activeVoyages=Projection.read(l).voyages;
                linkedVoyage=polity.nearestVoyageNear(p.getX(),p.getZ(),780.0,activeVoyages);
                if(linkedVoyage==null && site!=null && site.style()==IslandLayout.HarborStyle.CORSAIR)return null;
            }
            if(linkedVoyage!=null){
                merchantRouteTier=linkedVoyage.routeTier;
            }else if(exercise){
                boolean atAstral=site!=null && site.style()==IslandLayout.HarborStyle.ASTRAL;
                int mr=l.random.nextInt(100);
                merchantRouteTier=atAstral?2:(mr<55?0:1);
            }else{
                // 2.13.2 Pure numerical-world fidelity: Astral exclusive merchants ONLY materialize from real nearby Polity TradeVoyages!
                merchantRouteTier=l.random.nextInt(100)<55?0:1;
            }
        }
        // 2.3.0 Standard trade vessels are uniformly provided by NEUTRAL (商贸势力), EXCEPT Celestial Order (ASTRAL) exclusive supply ships!
        var style=kind==1?IslandLayout.HarborStyle.CORSAIR
            :kind==2?(merchantRouteTier==2?IslandLayout.HarborStyle.ASTRAL:IslandLayout.HarborStyle.NEUTRAL)
            :presentFleet!=null?presentFleet.nation
            :(realm!=null?realm.flag():IslandLayout.HarborStyle.NORTHERN);

        if(!exercise && port!=null && HarborDispatch.isPortCongestedForSpawn(l,port,Keel.all(l)))return null;
        if(kind==1){
            return spawnIrregularPirate(p,exercise);
        }
        var heavy=new ArrayList<Keel>();
        // Count active NPC heavy ships & projected fleet vessels
        int activeCruisers=0,activeFlagships=0,activeWarships=0;
        var projections=Projection.read(l);
        var projected=projections.counts;
        for(var s:Keel.all(l)){
            if(s.tag.hasUUID("owner")||s.tag.getBoolean("wreck"))continue;
            if(s.tag.getInt("kind")==3)activeWarships++;

            switch(shipClass(s)){
                case FLAGSHIP->{activeFlagships++;heavy.add(s);}
                case CRUISER->{activeCruisers++;heavy.add(s);}
                default->{}
            }
        }
        // Strict numerical-world rule for warships (kind==3): must correspond to a real nearby Polity fleet
        // (or at most 1 light harbor watch cutter inside a controlled port)!
        Polity.Fleet nearbyWarFleet=null;
        if(kind==3 && !exercise){
            nearbyWarFleet=polity.anyNearbyFleet(style,p.getX(),p.getZ(),420.0,projected);
            if(nearbyWarFleet==null){
                if(port==null || activeWarships>=1 || polity.totalShips(style)<=0)return null;
            }
        }
        var candidates=new ArrayList<ShipClass>();
        var flagship=!exercise && kind!=2 && activeFlagships<1 && !hasActiveFlagship(l,style)
            ?polity.projectionNear(style,p.getX(),p.getZ(),420.0,ShipClass.FLAGSHIP,projected):null;
        int roll=l.random.nextInt(100);
        if(kind==2){
            // 2.3.0 Merchant hull sizing by haul distance: short-haul = SMALL/MEDIUM, long-haul cross-faction = MEDIUM/CRUISER(/FLAGSHIP), ASTRAL = SMALL/MEDIUM/CRUISER
            if(merchantRouteTier==0){
                candidates.add(roll<55?ShipClass.SMALL:ShipClass.MEDIUM);
                candidates.add(roll<55?ShipClass.MEDIUM:ShipClass.SMALL);
            }else if(merchantRouteTier==1){
                if(roll>=92 && activeFlagships<1 && !hasActiveFlagship(l,IslandLayout.HarborStyle.NEUTRAL))candidates.add(ShipClass.FLAGSHIP);
                if(activeCruisers<3 && roll>=38)candidates.add(ShipClass.CRUISER);
                candidates.add(ShipClass.MEDIUM);
                candidates.add(ShipClass.CRUISER);
            }else{
                candidates.add(roll<45?ShipClass.MEDIUM:roll<80?ShipClass.SMALL:ShipClass.CRUISER);
                candidates.add(ShipClass.MEDIUM);
            }
        }else if(kind==3 && !exercise && nearbyWarFleet==null){
            candidates.add(ShipClass.SMALL);
        }else{
            if(roll>=96 && flagship!=null)candidates.add(ShipClass.FLAGSHIP);
            else if(activeCruisers<2 && ((roll>=82 && roll<96 && (exercise || kind!=3 || nearbyWarFleet.index<=2))
                || exercise && p.isCreative() && kind==3)){
                candidates.add(ShipClass.CRUISER);
            }
            boolean light=roll<54 || roll>=82 && l.random.nextInt(82)<54;
            candidates.add(light?ShipClass.SMALL:ShipClass.MEDIUM);
            candidates.add(light?ShipClass.MEDIUM:ShipClass.SMALL);
        }
        for(var shipClass:candidates){
            int type=Armada.type(style,shipClass);
            if(type<0)continue;
            var design=new Slipway(type,0,0,0,0,0);
            boolean drill=exercise && p.isCreative();
            int nearShips=0;
            for(var ex:Keel.all(l))if(!ex.tag.getBoolean("wreck") && ex.position().distanceToSqr(p.position())<=260*260)nearShips++;
            int startI=nearShips==0?0:Math.floorMod(nearShips*5,18);
            for(int ring=0;ring<4;ring++)for(int step=0;step<18;step++){
                int i=(startI+step)%18;
                double radius=(drill?86:116)+ring*12.5;
                double angle=i*Math.PI/9;
                var o=BlockPos.containing(p.getX()+Math.cos(angle)*radius,65,p.getZ()+Math.sin(angle)*radius);
                if(l.hasNearbyAlivePlayer(o.getX()+.5,65,o.getZ()+.5,70) ||
                    chart.yardAt(o.getX()+.5,o.getZ()+.5,design.length*.55)!=null
                    || (!exercise && port!=null && HarborDispatch.insideInnerBasin(port,o.getX()+.5,o.getZ()+.5))
                    || !openSeaClear(l,chart,o.getX()+.5,o.getZ()+.5,Math.max(3,design.depth),Math.max(20.0,design.length*0.65)))continue;
                // 2.11.3 Prefer spawning port-bound merchants/warships in seaward waters rather than directly behind a 584-block capital island!
                if(!exercise && port!=null && ring<2 && islandBypassPoint(chart,Vec3.atCenterOf(o),
                    new Vec3(port.anchorage().x(),65,port.anchorage().z()),design.length*0.55)!=null)continue;
                if(!exercise && shipClass.ordinal()>=ShipClass.CRUISER.ordinal() && heavyNearSpawn(l,heavy,Vec3.atCenterOf(o)))continue;
                if(!design.issue(l,o).isEmpty() || !design.berthConflict(l,o,false).isEmpty()
                    || (!exercise && ambientShipTooClose(l,o,design))
                    || !l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(o).inflate(25),
                    e->e instanceof net.minecraft.world.entity.player.Player||e instanceof Folk).isEmpty())continue;
                var s=design.build(l,null,o,kind,true);
                if(s==null)continue;
                s.tag.putString("nation",style.getSerializedName());
                if(exercise)s.tag.putBoolean("exercise",true);
                Polity.Fleet assignedFleet=null;
                if(kind!=2 && !exercise){
                    assignedFleet=s.tag.getBoolean("flagship")?flagship
                        :polity.projectionNear(style,o.getX(),o.getZ(),460.0,shipClass,projected);
                    if(assignedFleet==null)assignedFleet=nearbyWarFleet;
                    if(assignedFleet!=null){
                        var commander=polity.officer(assignedFleet.commanderId);
                        projections.attach(s.tag,assignedFleet.id);
                        s.tag.putString("fleetName",assignedFleet.name);
                        s.tag.putString("commanderName",commander==null?"":commander.name);
                        attachSeaCommander(l,polity,s,commander);
                    }
                }
                s.tag.putLong("born",l.getGameTime());s.tag.putBoolean("auto",kind!=2);
                if(kind==2){
                    s.tag.putInt("routeTier",merchantRouteTier);
                    if(merchantRouteTier==2 || style==IslandLayout.HarborStyle.ASTRAL){
                        s.tag.putBoolean("astralMerchant",true);
                        s.tag.putString("nation",IslandLayout.HarborStyle.ASTRAL.getSerializedName());
                    }else{
                        s.tag.putString("nation",IslandLayout.HarborStyle.NEUTRAL.getSerializedName());
                    }
                    if(linkedVoyage!=null && !exercise){
                        s.tag.putString("voyageId",linkedVoyage.id);
                        s.tag.putString("routeA",linkedVoyage.originSite);
                        s.tag.putString("routeB",linkedVoyage.destSite);
                        s.tag.putString("name",linkedVoyage.name);
                        s.body.setName(linkedVoyage.name);
                        var stList=new ListTag();
                        for(var k:linkedVoyage.routeStops)stList.add(StringTag.valueOf(k));
                        if(!stList.isEmpty()){
                            s.tag.put("routeStops",stList);
                            s.tag.putInt("routeIdx",linkedVoyage.routeIdx);
                        }
                    }else if(merchantRouteTier==2){
                        String nLabel="天驱专属秘船 · "+s.id;
                        s.tag.putString("name",nLabel);
                        s.body.setName(nLabel);
                    }else{
                        String nLabel=(merchantRouteTier==0?"自由港短途商船 · ":"自由港跨国远洋商船 · ")+s.id;
                        s.tag.putString("name",nLabel);
                        s.body.setName(nLabel);
                    }
                }
                assignMission(l,chart,s,port,assignedFleet);
                if(kind==3 && !exercise && assignedFleet!=null && assignedFleet.ships>=2){
                    // 2.14.1 Plan A: Stage full cohesive fleet formation instead of 30% single escort!
                    stageFleetFormation(l,assignedFleet,s,p,false);
                }
                return s;
            }
        }
        return null;
    }
    /**
     * Spawns an irregular pirate vessel: ~72% solo independent pirate captains sailing converted foreign hulls
     * or randomized custom sloops/brigs (with tattered black/crimson sails & hull patches, and rival clans that can infight),
     * ~28% (or near Black Bay) linked to the Pirate King or one of the 5 Pirate Admirals' fleets.
     */
    private static Keel spawnIrregularPirate(ServerPlayer p,boolean exercise){
        var l=p.serverLevel();
        var chart=WorldChart.of(l.getSeed());
        var port=chart.portNear(p.getBlockX(),p.getBlockZ());
        var nearPort=nearPortForPlayer(chart,p);
        var polity=Polity.get(l);
        var realms=Realms.get(l);
        var rng=l.random;
        long seed=rng.nextLong();
        var portOwner=nearPort!=null?realms.owner(chart,nearPort):null;
        boolean nearCorsairPort=nearPort!=null && portOwner!=null && portOwner.flag()==IslandLayout.HarborStyle.CORSAIR;
        boolean guardedLawfulPort=nearPort!=null && !nearCorsairPort;

        var projections=Projection.read(l);
        var projected=projections.counts;
        var nearbyCorsairFleet=!exercise?polity.anyNearbyFleet(IslandLayout.HarborStyle.CORSAIR,p.getX(),p.getZ(),460.0,projected):null;
        if(!exercise && guardedLawfulPort && (nearbyCorsairFleet==null || l.getGameTime()<6000L)){
            // Never spawn solo roaming pirates inside guarded non-Corsair harbor waters!
            return null;
        }
        boolean fleetVessel=!exercise && (nearbyCorsairFleet!=null || nearCorsairPort);
        if(!exercise && !fleetVessel){
            if(!canSpawnSoloPirate(l,p))return null;
            int rank=Arcana.highestRank(Arcana.hero(l,p.getUUID()));
            if(isNavalPatrolCovering(l,p.getX(),p.getZ()) && rng.nextInt(100)>=(3+rank*2))return null;
        }

        Slipway design=null;
        String customLabel="";
        boolean isFlagship=false;
        Polity.Fleet linkedFleet=null;
        if(fleetVessel){
            var cFleets=polity.fleetsOf(IslandLayout.HarborStyle.CORSAIR);
            linkedFleet=nearbyCorsairFleet!=null?nearbyCorsairFleet:(nearCorsairPort && !cFleets.isEmpty()?cFleets.getFirst():null);
            if(linkedFleet!=null && linkedFleet.ships>0){
                boolean wantFlag=linkedFleet.hasFlagship && !hasActiveFlagship(l,IslandLayout.HarborStyle.CORSAIR) && rng.nextInt(100)<35;
                var sc=wantFlag?ShipClass.FLAGSHIP:(rng.nextInt(100)<32?ShipClass.CRUISER:rng.nextBoolean()?ShipClass.MEDIUM:ShipClass.SMALL);
                isFlagship=sc==ShipClass.FLAGSHIP;
                // Even Pirate Admirals frequently command refitted captured foreign hulls!
                boolean foreignRefit=!wantFlag && rng.nextInt(100)<45;
                if(foreignRefit){
                    var donors=new IslandLayout.HarborStyle[]{
                        IslandLayout.HarborStyle.SOUTHERN,IslandLayout.HarborStyle.NORTHERN,IslandLayout.HarborStyle.SAKURA,
                        IslandLayout.HarborStyle.SAFFRON,IslandLayout.HarborStyle.LAGOON,IslandLayout.HarborStyle.FOUNDRY,
                        IslandLayout.HarborStyle.WINDMILL,IslandLayout.HarborStyle.NEUTRAL
                    };
                    var donor=donors[rng.nextInt(donors.length)];
                    int t=Armada.type(donor,sc);
                    if(t>=0){
                        design=new Slipway(t,0,0,0,rng.nextBoolean()?0:2,0).applyPirateRefit(seed);
                        customLabel=linkedFleet.name+" · 改装"+design.plan.name();
                    }
                }
                if(design==null){
                    int t=Armada.type(IslandLayout.HarborStyle.CORSAIR,sc);
                    if(t>=0){
                        design=new Slipway(t,0,0,0,0,0).applyPirateRefit(seed);
                        customLabel=linkedFleet.name+" · "+design.name;
                    }
                }
            }
        }
        if(design==null){
            // Independent solo pirate captain — irregular non-uniform hull!
            String capName=Folk.identity(IslandLayout.HarborStyle.CORSAIR,seed);
            int modeRoll=rng.nextInt(100);
            if(modeRoll<45){
                // Captured foreign warship/merchant converted with black-crimson pirate sails & patchwork planks
                var donors=new IslandLayout.HarborStyle[]{
                    IslandLayout.HarborStyle.SOUTHERN,IslandLayout.HarborStyle.NORTHERN,IslandLayout.HarborStyle.SAKURA,
                    IslandLayout.HarborStyle.SAFFRON,IslandLayout.HarborStyle.LAGOON,IslandLayout.HarborStyle.FOUNDRY,
                    IslandLayout.HarborStyle.WINDMILL,IslandLayout.HarborStyle.NEUTRAL
                };
                var donor=donors[rng.nextInt(donors.length)];
                var sc=rng.nextInt(100)<20?ShipClass.CRUISER:(rng.nextBoolean()?ShipClass.MEDIUM:ShipClass.SMALL);
                int t=Armada.type(donor,sc);
                if(t>=0){
                    design=new Slipway(t,0,0,0,rng.nextInt(3)==0?2:0,0).applyPirateRefit(seed);
                    customLabel="海盗船长 · "+capName+"（改装"+design.plan.nation()+design.plan.name()+"）";
                }
            }else if(modeRoll<75){
                // Randomized custom generic sloop/brig/privateer
                int genType=1+rng.nextInt(4); // 1..4
                int bow=rng.nextInt(3),cabin=rng.nextInt(3),bat=rng.nextBoolean()?0:2,sec=genType<=3?rng.nextInt(2):0;
                design=new Slipway(genType,bow,1,cabin,bat,sec).applyPirateRefit(seed);
                customLabel="海盗船长 · "+capName+"（"+design.name+"）";
            }
            if(design==null){
                var sc=rng.nextInt(100)<22?ShipClass.CRUISER:(rng.nextBoolean()?ShipClass.MEDIUM:ShipClass.SMALL);
                int t=Armada.type(IslandLayout.HarborStyle.CORSAIR,sc);
                design=new Slipway(t>=0?t:2,0,1,1,0,0).applyPirateRefit(seed);
                customLabel="海盗船长 · "+capName+"（"+design.name+"）";
            }
        }

        boolean drill=exercise && p.isCreative();
        int startI=l.random.nextInt(18);
        for(int ring=0;ring<4;ring++)for(int k=0;k<18;k++){
            int i=(startI+k)%18;
            double radius=(drill?86:116)+ring*12.5;
            double angle=i*Math.PI/9;
            var o=BlockPos.containing(p.getX()+Math.cos(angle)*radius,65,p.getZ()+Math.sin(angle)*radius);
            if(l.hasNearbyAlivePlayer(o.getX()+.5,65,o.getZ()+.5,70)
                || chart.yardAt(o.getX()+.5,o.getZ()+.5,design.length*.55)!=null
                || (!exercise && port!=null && HarborDispatch.insideInnerBasin(port,o.getX()+.5,o.getZ()+.5))
                || !openSeaClear(l,chart,o.getX()+.5,o.getZ()+.5,Math.max(3,design.depth),Math.max(20.0,design.length*0.65)))continue;
            if(!design.issue(l,o).isEmpty() || !design.berthConflict(l,o,false).isEmpty()
                || (!exercise && ambientShipTooClose(l,o,design))
                || !l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(o).inflate(25),
                e->e instanceof net.minecraft.world.entity.player.Player||e instanceof Folk).isEmpty())continue;
            var s=design.build(l,null,o,1,true);
            if(s==null)continue;
            s.tag.putString("nation",IslandLayout.HarborStyle.CORSAIR.getSerializedName());
            s.tag.putBoolean("flagship",isFlagship);
            s.tag.putBoolean("pirateRefit",true);
            if(exercise)s.tag.putBoolean("exercise",true);
            if(!customLabel.isEmpty()){
                s.tag.putString("name",customLabel+" · "+s.id);
                s.body.setName(s.tag.getString("name"));
            }
            if(linkedFleet!=null){
                var cmdr=polity.officer(linkedFleet.commanderId);
                projections.attach(s.tag,linkedFleet.id);
                s.tag.putString("fleetName",linkedFleet.name);
                s.tag.putString("commanderName",cmdr==null?"":cmdr.name);
                attachSeaCommander(l,polity,s,cmdr);
                // Rival pirate admirals may clash under chaotic pirate code
                s.tag.putInt("pirateClan",polity.pirateCodeIdx==3 && linkedFleet.index>=1 ? 10+linkedFleet.index : 0);
            }else{
                s.tag.putBoolean("soloPirate",true);
                if(!exercise)LAST_SOLO_PIRATE_TICK.put(l,l.getGameTime());
                // Independent pirate captains belong to rival clans so they can infight on the open sea!
                s.tag.putInt("pirateClan",1+rng.nextInt(4));
            }
            s.tag.putLong("born",l.getGameTime());
            s.tag.putBoolean("auto",true);
            assignMission(l,chart,s,port,linkedFleet);
            if(!exercise && linkedFleet!=null && linkedFleet.ships>=2){
                // 2.14.1 Plan A: Stage Pirate King / Pirate Warlord full raiding fleet formation!
                stageFleetFormation(l,linkedFleet,s,p,false);
            }
            return s;
        }
        return null;
    }

    /** 2.15.26 Binds an AT_SEA Polity Fleet Commander (e.g., Pirate King or Pirate Warlord) as the physical captain of their fleet's lead hull. */
    private static void attachSeaCommander(ServerLevel l,Polity polity,Keel ship,Polity.Officer cmdr){
        if(cmdr==null || cmdr.status!=Polity.OfficerStatus.AT_SEA || cmdr.injuredUntil>0L)return;
        if(cmdr.office==Polity.Office.RULER && polity.isLeaderless(cmdr.nation,WorldTime.now(l)))return;
        for(var other:Keel.all(l)){
            if(other.id!=ship.id && !other.tag.getBoolean("wreck") && cmdr.id.equals(other.tag.getString("commanderId")))return;
        }
        ship.tag.putString("commanderId",cmdr.id);
    }

    private static void spawnPatrolEscort(ServerLevel l,WorldChart chart,Keel leader,IslandLayout.HarborStyle style){
        int escortType=Armada.type(style,ShipClass.SMALL);
        if(escortType<0)return;
        var design=new Slipway(escortType,0,0,0,0,0);
        var pos=leader.position();
        for(int side:new int[]{1,-1}){
            var o=BlockPos.containing(pos.x+side*24,65,pos.z+18);
            if(chart.yardAt(o.getX()+.5,o.getZ()+.5,design.length*.55)!=null)continue;
            if(!design.issue(l,o).isEmpty() || !design.berthConflict(l,o,false).isEmpty() || ambientShipTooClose(l,o,design))continue;
            var escort=design.build(l,null,o,3,true);
            if(escort==null)continue;
            escort.tag.putString("nation",style.getSerializedName());
            Projection.read(l).attach(escort.tag,leader.tag.getString("fleetId"));
            escort.tag.putString("fleetName",leader.tag.getString("fleetName"));
            escort.tag.putLong("born",l.getGameTime());
            escort.tag.putBoolean("auto",true);
            escort.tag.putDouble("ox",side*20.0);
            escort.tag.putDouble("oz",16.0);
            order(escort,"follow",pos.x,pos.z,leader.id);
            return;
        }
    }
}
