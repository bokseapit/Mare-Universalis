package cn.archipelago;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.tags.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.phys.*;
import net.minecraft.util.Mth;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3i;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;
import org.joml.Vector3d;
import static cn.archipelago.Campaign.*;

final class Keel {
    final ServerLevel level;
    final ServerSubLevel body;
    final CompoundTag tag;
    final BlockPos center;
    final int id;
    final Vec3 helm,forward,right,pos;
    final double cachedYaw;
    private String cachedNationKey;
    private IslandLayout.HarborStyle cachedNation;
    List<CompoundTag> tickCrew;
    List<BlockPos> firingPoints;
    Vec3[] hullSamples;
    Keel(ServerLevel l,ServerSubLevel b,CompoundTag t){
        level=l;body=b;tag=t;id=t.getInt("id");center=b.getPlot().getCenterBlock();
        helm=world(BlockPos.ZERO);
        pos=world(BlockPos.of(t.getLong("mid")));
        int bt=Math.floorMod(t.getInt("bowTurn"),4);
        Vec3 localFwd=switch(bt){case 1->new Vec3(1,0,0);case 2->new Vec3(0,0,1);case 3->new Vec3(-1,0,0);default->new Vec3(0,0,-1);};
        Vec3 localRight=switch(bt){case 1->new Vec3(0,0,1);case 2->new Vec3(-1,0,0);case 3->new Vec3(0,0,-1);default->new Vec3(1,0,0);};
        forward=b.logicalPose().transformNormal(localFwd);
        right=b.logicalPose().transformNormal(localRight);
        cachedYaw=Math.atan2(forward.x,-forward.z);
    }
    Vec3 world(BlockPos at){return body.logicalPose().transformPosition(Vec3.atCenterOf(center.offset(at)));}
    Vec3 local(Vec3 at){return body.logicalPose().transformPositionInverse(at).subtract(Vec3.atLowerCornerOf(center));}
    BlockState get(BlockPos pos){return level.getBlockState(center.offset(pos));}
    boolean own(ServerPlayer p){return tag.hasUUID("owner") && p.getUUID().equals(tag.getUUID("owner"));}
    boolean pirate(){return tag.getInt("kind")==1;}
    IslandLayout.HarborStyle nation(){
        String k=tag.getString("nation");
        if(k.equals(cachedNationKey))return cachedNation;
        cachedNationKey=k;
        return cachedNation=IslandLayout.HarborStyle.CODEC.byName(k);
    }
    String name(){return tag.getString("name");}
    String key(){return "s"+id;}
    Vec3 position(){return pos;}
    private record TickCache(long tick, List<Keel> ships) {}
    private static final Map<ServerLevel, TickCache> CACHE = new WeakHashMap<>();
    // 2.14.0 20-tick crew drive bonus cache per ship id: {tick, efficiency, speedMult, turnMult, soloHelmFlag}
    private static final Map<Integer, double[]> DRIVE_CREW_CACHE = new HashMap<>();
    static void invalidate(ServerLevel l){CACHE.remove(l);}
    static CompoundTag register(Campaign d){return section(d.root,"ships");}
    static List<Keel> all(ServerLevel l){
        long now=l.getGameTime();
        var hit=CACHE.get(l);
        if(hit!=null && hit.tick==now)return hit.ships;
        var c=SubLevelContainer.getContainer(l);
        var list=new ArrayList<Keel>();if(c==null)return list;
        var rec=register(Campaign.get(l));
        for(String key:rec.getAllKeys()){
            var t=rec.getCompound(key);
            if(t.hasUUID("uuid") && c.getSubLevel(t.getUUID("uuid")) instanceof ServerSubLevel b && !b.isRemoved()){
                if(!t.contains("astralShip") && t.getString("nation").equals("astral")){
                    t.putBoolean("astralShip",true);
                    t.putLong("astralShieldAt",now+500);
                    Campaign.get(l).setDirty();
                }
                list.add(new Keel(l,b,t));
            }
        }
        list.sort(Comparator.comparingInt(k->k.id));
        CACHE.put(l,new TickCache(now,list));
        return list;
    }
    static Keel byId(List<Keel> all,int id){
        for(var s:all)if(s.id==id)return s;return null;
    }
    static Keel launch(ServerLevel l,ServerPlayer p,BlockPos o,Collection<BlockPos> blocks,int kind,String name,int bowTurn){
        return launch(l,p,o,blocks,kind,name,bowTurn,0);
    }
    static Keel launch(ServerLevel l,ServerPlayer p,BlockPos o,Collection<BlockPos> blocks,int kind,String name,int bowTurn,int helmRise){
        var d=Campaign.get(l);
        var bounds=BoundingBox3i.from(blocks);
        var t=new CompoundTag();var guns=new ArrayList<Long>();var deck=new ArrayList<Long>();var hatches=new ArrayList<Long>();
        var colTop=new HashMap<Long,Integer>();var colCnt=new HashMap<Long,Integer>();
        int sails=0,bunks=0,ammo=0,station=0,anchor=0,holds=0;
        for(BlockPos q:blocks){
            var state=l.getBlockState(q);BlockPos rel=q.subtract(o);
            if(state.is(Rig.GUN.get()))guns.add(rel.asLong());
            if(state.is(BlockTags.WOOL))sails++;
            if(q.getY()>o.getY() && state.is(BlockTags.LOGS)){
                long ck=(((long)q.getX())<<32)|(q.getZ()&0xffffffffL);
                colCnt.merge(ck,1,Integer::sum);
                colTop.merge(ck,q.getY()-o.getY(),Math::max);
            }
            if(state.is(Rig.BERTH.get())){bunks++;t.putLong("sickbay",rel.asLong());}
            if(state.is(Rig.LOCKER.get()))ammo++;
            if(state.is(Rig.PATCH.get())){station++;t.putLong("workbench",rel.asLong());}
            if(state.is(Rig.CAPSTAN.get()))anchor++;
            if(state.is(Blocks.BARREL)||state.is(Blocks.CHEST)||state.is(Rig.CHEST.get())||state.is(Rig.WINCH.get()))holds++;
            if(q.getY()==o.getY()-helmRise-1 && state.isFaceSturdy(l,q,Direction.UP) &&
                l.isEmptyBlock(q.above()) && l.isEmptyBlock(q.above(2)))deck.add(rel.above().asLong());
            if(q.getY()>=o.getY()-helmRise-2 && q.getY()<=o.getY()-helmRise+1
                && (state.is(BlockTags.STAIRS) || state.is(Blocks.LADDER))){
                // Record nearby companionway / ladder deck exit tiles so below-deck reserve crew emerge realistically from hatches
                for(var dDir:Direction.Plane.HORIZONTAL){
                    BlockPos adj=q.relative(dDir);
                    BlockPos deckTile=new BlockPos(adj.getX(),o.getY()-helmRise,adj.getZ());
                    if(l.getBlockState(deckTile.below()).isFaceSturdy(l,deckTile.below(),Direction.UP)
                        && l.isEmptyBlock(deckTile) && l.isEmptyBlock(deckTile.above())){
                        long hk=deckTile.subtract(o).asLong();
                        if(!hatches.contains(hk))hatches.add(hk);
                    }
                }
            }
        }
        var b=SubLevelAssemblyHelper.assembleBlocks(l,o,blocks,bounds);
        for(BlockPos q:blocks)
            if(q.getY()<=IslandLayout.SEA_LEVEL && l.getBlockState(q).isAir())
                l.setBlock(q,Blocks.WATER.defaultBlockState(),2|16);
        int id=d.root.getInt("shipSerial")+1;d.root.putInt("shipSerial",id);
        t.putInt("id",id);t.putUUID("uuid",b.getUniqueId());
        if(p!=null)t.putUUID("owner",p.getUUID());
        t.putString("name",name+" · "+id);b.setName(t.getString("name"));
        t.putLong("born",l.getGameTime());t.putInt("kind",kind);t.putInt("sails",sails);t.putInt("bunks",bunks);t.putInt("locker",ammo);
        t.putInt("repair",station);t.putInt("anchor",anchor);
        t.putInt("max",blocks.size());t.putInt("hp",blocks.size());
        int lenX=bounds.maxX-bounds.minX+1,lenZ=bounds.maxZ-bounds.minZ+1;
        int shipLen=Math.max(lenX,lenZ),shipWid=Math.min(lenX,lenZ);
        t.putInt("length",shipLen);t.putInt("width",shipWid);
        t.putInt("cargoCap",Math.clamp(lenX*lenZ/12+bunks*2+holds*4,8,320));
        t.putIntArray("cargo",new int[MarketMath.GOODS.length]);
        t.putInt("draft",o.getY()-bounds.minY);t.putInt("seaDepth",Math.max(2,64-bounds.minY));
        t.putLong("mid",new BlockPos((bounds.minX+bounds.maxX)/2-o.getX(),-1,(bounds.minZ+bounds.maxZ)/2-o.getZ()).asLong());
        t.putLongArray("guns",guns);t.putLongArray("deck",deck);
        if(!hatches.isEmpty())t.putLongArray("hatches",hatches);
        // Scale crew capacity cleanly by ship tonnage & berths: dinghy 4, sloop 10-16, cruiser 28-42, flagship 48-60
        int tonnageCap=shipLen<=12?4:Mth.clamp(shipLen*shipWid/21+bunks*4,6,60);
        t.putInt("cap",Math.min(tonnageCap,deck.size()));
        t.putInt("ammo",p==null || p.isCreative()?120:0);
        t.putInt("patches",p==null || p.isCreative()?32:0);
        var dock=o.offset(BlockPos.of(t.getLong("mid")));
        t.putDouble("homeX",dock.getX()+.5);t.putDouble("homeZ",dock.getZ()+.5);
        t.putDouble("px",dock.getX()+.5);t.putDouble("pz",dock.getZ()+.5);
        t.putDouble("waterline",Math.clamp(o.getY()+.5,64.5,78.5));
        t.putInt("bowTurn",bowTurn);
        t.putString("mode","anchor");
        t.putBoolean("anchored",true);
        t.putInt("sailGear",0);
        t.putInt("rudderAngle",0);
        // Auto-detect vertical wooden masts on static-edited / freehand ships so they also get dynamic sails
        var autoMasts=new ListTag();
        int autoArea=0;
        for(var entry:colCnt.entrySet()){
            if(entry.getValue()<6)continue;
            int mx=(int)(entry.getKey()>>32),mz=(int)(long)entry.getKey();
            int top=colTop.get(entry.getKey());
            int mw=Math.clamp(Math.min(lenX,lenZ)/2+1,3,8);
            int mh=Math.max(4,top-4);
            var mt=new CompoundTag();
            mt.putFloat("x",mx-o.getX());mt.putFloat("y",4);mt.putFloat("z",mz-o.getZ());
            mt.putFloat("w",mw);mt.putFloat("h",mh);
            mt.putInt("shape",1);mt.putInt("colA",0xfff2eee4);mt.putInt("colB",0xff2e8b8b);
            autoMasts.add(mt);autoArea+=mw*mh;
        }
        if(!autoMasts.isEmpty()){
            t.put("masts",autoMasts);
            t.putInt("sails",Math.max(sails,autoArea));
        }
        register(d).put("s"+id,t);d.setDirty();invalidate(l);
        var launched=new Keel(l,b,t);
        t.putDouble("anchorYaw",launched.yaw());
        if(p!=null){
            t.putLong("launchHighlightUntil",l.getGameTime()+600L);
            celebratePlayerShipLaunch(l,p,launched);
        }
        return launched;
    }
    private static void celebratePlayerShipLaunch(ServerLevel l,ServerPlayer p,Keel ship){
        var center=ship.position();
        double halfLen=Math.max(6.0,ship.tag.getInt("length")*0.5);
        ArcanaVfx.shockRing(l,center.add(0,1.2,0),Math.min(18.0,halfLen*0.75),0xffdc70,net.minecraft.core.particles.ParticleTypes.END_ROD);
        ArcanaVfx.shockRing(l,center.add(0,2.4,0),Math.min(14.0,halfLen*0.55),0x6ef0ff,net.minecraft.core.particles.ParticleTypes.GLOW);
        for(int dy=2;dy<=26;dy+=2){
            l.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,center.x,center.y+dy,center.z,3,0.35,0.4,0.35,0.02);
        }
        l.playSound(null,BlockPos.containing(center),net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE,
            net.minecraft.sounds.SoundSource.PLAYERS,1.25f,1.15f);
        l.playSound(null,p.blockPosition(),net.minecraft.sounds.SoundEvents.BELL_BLOCK,
            net.minecraft.sounds.SoundSource.PLAYERS,0.95f,1.2f);
        double dx=center.x-p.getX(),dz=center.z-p.getZ();
        int dist=(int)Math.round(Math.hypot(dx,dz));
        String dir=compassBearing(dx,dz);
        Campaign.msg(p,"✦ 你的舰船「"+ship.name()+"」已下水！方位："+dir+"约 "+dist+" 格（"
            +(int)Math.round(center.x)+", "+(int)Math.round(center.z)+"）——已点亮金色光柱与舰船标识！");
        Wind.syncNearby(l,all(l),true);
    }
    private static String compassBearing(double dx,double dz){
        double deg=Math.toDegrees(Math.atan2(dx,-dz));
        int idx=Math.floorMod((int)Math.round(deg/45.0),8);
        return new String[]{"正北","东北","正东","东南","正南","西南","正西","西北"}[idx];
    }
    int percent(){return 100*tag.getInt("hp")/Math.max(1,tag.getInt("max"));}
    double weight(){
        long now=level.getGameTime();
        if(!tag.contains("cachedMass") || now-tag.getLong("massTick")>=40){
            double m=body.getMassTracker().getMass();
            tag.putDouble("cachedMass",m);tag.putLong("massTick",now);
            return m;
        }
        return tag.getDouble("cachedMass");
    }
    double yaw(){return cachedYaw;}
    double windBias(long now){
        if(now>=tag.getLong("arcanaTailwindUntil"))return tag.getDouble("windBias");
        double bias=yaw()-Wind.angle(now);
        return Math.atan2(Math.sin(bias),Math.cos(bias));
    }
    /**
     * Authoritative cruising speed in blocks/second for both physical 3D sailing and Polity strategic map movement.
     * Ensures map-level fleet travel speed equals actual in-world ship sailing speed.
     */
    static double cruisingSpeedBlocksPerSec(IslandLayout.HarborStyle nation,Armada.ShipClass shipClass,double heading,long now){
        int type=Armada.type(nation,shipClass);
        var plan=Armada.plan(type);
        int len=plan!=null?plan.length():switch(shipClass){case SMALL->25;case MEDIUM->35;case CRUISER->43;case FLAGSHIP->71;};
        int wid=plan!=null?plan.beam():switch(shipClass){case SMALL->9;case MEDIUM->11;case CRUISER->13;case FLAGSHIP->19;};
        int rig=Wind.rigClass(nation,Math.max(0,type),0);
        double relWind=Wind.angle(now)-heading;
        double windFactor=Wind.polar(rig,relWind)*Wind.force(now);
        boolean astral=nation==IslandLayout.HarborStyle.ASTRAL;
        boolean corsair=nation==IslandLayout.HarborStyle.CORSAIR;
        windFactor=Math.max(astral?0.92:corsair?0.74:0.62,windFactor);
        double speed=(2.6+6.2*windFactor)*sizeSpeedFactor(len,wid);
        if(astral)speed*=1.42;
        else if(nation==IslandLayout.HarborStyle.WINDMILL)speed*=1.12;
        else if(corsair)speed*=1.12;
        return speed;
    }
    static double sizeSpeedFactor(int length,int width){
        double factor=length<=18?Mth.clampedMap(length,12,18,1.24,1.16)
            :length<=22?Mth.clampedMap(length,18,22,1.16,1.05)
            :length<=32?Mth.clampedMap(length,22,32,1.05,0.95)
            :length<=38?Mth.clampedMap(length,32,38,0.95,0.84)
            :Mth.clampedMap(length,38,56,0.84,0.73);
        return factor-beamAdjustment(length,width);
    }
    static double sizeTurnFactor(int length,int width){
        double factor=length<=18?Mth.clampedMap(length,12,18,1.26,1.16)
            :length<=22?Mth.clampedMap(length,18,22,1.16,0.99)
            :length<=32?Mth.clampedMap(length,22,32,0.99,0.89)
            :length<=38?Mth.clampedMap(length,32,38,0.89,0.71)
            :Mth.clampedMap(length,38,56,0.71,0.57);
        return factor-beamAdjustment(length,width);
    }
    private static double beamAdjustment(int length,int width){
        return width<=0?0:Math.clamp((width-Mth.clampedMap(length,12,56,5,15))*0.005,-0.01,0.01);
    }
    void drive(double throttle,double turn,int sailors){
        drive(throttle,turn,sailors,false,false,null);
    }
    void drive(double throttle,double turn,int sailors,boolean dashBrake){
        drive(throttle,turn,sailors,dashBrake,false,null);
    }
    void drive(double throttle,double turn,int sailors,boolean dashBrake,boolean emergencyBrake,List<Keel> ships){
        var handle=SubLevelPhysicsSystem.require(level).getPhysicsHandle(body);
        if(!handle.isValid())return;
        long now=level.getGameTime();
        boolean sunk=tag.getBoolean("wreck");
        boolean dash=!sunk && Navigation.astralDash(this,now);
        boolean dashEnded=tag.contains("astralDashUntil") && (!dash || dashBrake);
        double dashYaw=tag.getDouble("astralDashYaw");
        if(dashEnded){
            tag.remove("astralDashUntil");
            tag.remove("astralDashYaw");
            tag.remove("astralDashLimit");
        }
        boolean separating=!sunk && now<tag.getLong("sepUntil");
        boolean anchored=!dash && !separating && (tag.getBoolean("underConstruction") || tag.getBoolean("anchored") || tag.getString("mode").equals("anchor")) && Math.abs(throttle)<.01;
        double yaw=yaw();
        if(anchored && !tag.contains("anchorYaw")){
            tag.putDouble("anchorYaw",yaw);
            Campaign.get(level).setDirty();
        }
        double yawDelta=tag.getDouble("anchorYaw")-yaw;
        double yawErr=anchored?Math.atan2(Math.sin(yawDelta),Math.cos(yawDelta)):0;
        boolean moored=!sunk && Math.abs(throttle)<.01 && Math.abs(turn)<.01;
        boolean storm=level.isThundering();
        boolean rain=level.isRaining();
        boolean calmAnchor=anchored && !sunk && !rain && !storm;

        var v=handle.getLinearVelocity(new Vector3d());var w=handle.getAngularVelocity(new Vector3d());
        if(!v.isFinite() || !w.isFinite())return;
        var up=body.logicalPose().transformNormal(new Vec3(0,1,0));
        double tilt=Math.hypot(up.x,up.z);
        // Minecraft compass headings increase opposite to Sable's world-space +Y rotation.
        double headingVelocity=-w.y;
        // 2.11.3 Always sample waterline at geometric hull center (mid), never stern helm, so pitched bows/sterns never invert buoyancy!
        double waterY=world(BlockPos.of(tag.getLong("mid")).above()).y;
        double waterline=tag.getDouble("waterline")-tag.getInt("flood")*.04;
        double depthErr=waterline-waterY;
        int boardId=tag.getInt("boarding");
        if(!sunk && !dash && boardId>0){
            double targetVx=0,targetVz=0;
            // 2.2.0 Ship carrying a player stays rock-steady (zero lateral shove / yaw snap) so helmsmen are NEVER flung overboard!
            boolean fixedDeck=tag.getBoolean("boardAnchorFixed") || tag.hasUUID("owner");
            var partner=byId(ships!=null?ships:all(level),boardId);
            if(!fixedDeck && partner!=null && !partner.tag.getBoolean("wreck")){
                Vec3 delta=position().subtract(partner.position()).multiply(1,0,1);
                double idealGap=(tag.getInt("width")+partner.tag.getInt("width"))*0.5+3.8;
                double lateral=delta.dot(partner.right);
                double sideSign=lateral>=0?1.0:-1.0;
                if(Math.abs(lateral)<0.5)sideSign=id<partner.id?-1.0:1.0;
                double absLat=Math.abs(lateral);
                double along=delta.dot(partner.forward);
                // Only the NPC ship gently slides parallel alongside the player's steady hull!
                if(absLat<idealGap-0.5){
                    double push=Mth.clamp((idealGap-absLat)*0.18,0.06,0.26);
                    targetVx+=partner.right.x*sideSign*push;
                    targetVz+=partner.right.z*sideSign*push;
                }else if(absLat>idealGap+2.6){
                    double pull=Mth.clamp((absLat-(idealGap+1.2))*0.16,0.06,0.24);
                    targetVx-=partner.right.x*sideSign*pull;
                    targetVz-=partner.right.z*sideSign*pull;
                }
                if(Math.abs(along)>3.2){
                    double slide=Mth.clamp(-along*0.14,-0.26,0.26);
                    targetVx+=partner.forward.x*slide;
                    targetVz+=partner.forward.z*slide;
                }
            }
            double lift=Mth.clamp(depthErr*.55-v.y*.65+.32,-1.5,2.2);
            double dwy=-headingVelocity+(fixedDeck?0.0:Mth.clamp(yawErr*.18,-.05,.05));
            handle.addLinearAndAngularVelocity(new Vector3d(targetVx-v.x,lift,targetVz-v.z),
                new Vector3d(-up.z*.55-w.x*.96,-dwy,up.x*.55-w.z*.96));
            return;
        }
        if(calmAnchor){
            // 2.11.3 Must ALSO check Math.abs(depthErr) < 0.25 so a submerged hull resting flat on the seabed ALWAYS floats back up!
            if(v.lengthSquared()<1e-4 && w.lengthSquared()<1e-4 && Math.abs(yawErr)<.004
                && Math.abs(up.x)<.008 && Math.abs(up.z)<.008 && Math.abs(depthErr)<0.25){
                if(v.lengthSquared()>0 || w.lengthSquared()>0)
                    handle.addLinearAndAngularVelocity(v.mul(-1),w.mul(-1));
                return;
            }
            double liftGain=depthErr>1.2?0.78:0.55;
            double lift=Mth.clamp(depthErr*liftGain-v.y*.55+.32,-1.8,2.8);
            double anchorRight=tilt>0.14?0.60+Mth.clamp((tilt-0.14)*2.8,0,2.2):0.42;
            double dwy=-headingVelocity+Mth.clamp(yawErr*.16,-.05,.05);
            handle.addLinearAndAngularVelocity(new Vector3d(-v.x,lift,-v.z),
                new Vector3d(-up.z*anchorRight-w.x*.96,-dwy,up.x*anchorRight-w.z*.96));
            return;
        }
        int length=tag.getInt("length"),width=tag.getInt("width");
        boolean sailing=!anchored && !sunk && Math.abs(throttle)>0;
        double efficiency=1,officerSpeed=1,officerTurn=1;
        boolean playerHelm=tag.hasUUID("owner") && tag.getString("mode").equals("helm");
        boolean soloHelm=false;
        if(sailing || !anchored && !sunk && Math.abs(turn)>=.01){
            double[] cd=DRIVE_CREW_CACHE.get(id);
            if(cd==null || now-(long)cd[0]>=20 || now<(long)cd[0]){
                var crew=Watch.crew(this);
                var officers=Watch.officerBonuses(this,crew);
                boolean sh=playerHelm && Watch.aliveCrew(crew)==0;
                double eff=Watch.crewEfficiency(this,crew);
                if(sh)eff=Math.max(0.78,eff);
                cd=new double[]{now,eff,officers.speedMult(),officers.turnMult(),sh?1.0:0.0};
                if(DRIVE_CREW_CACHE.size()>128)DRIVE_CREW_CACHE.clear();
                DRIVE_CREW_CACHE.put(id,cd);
            }
            efficiency=cd[1];
            officerSpeed=cd[2];
            officerTurn=cd[3];
            soloHelm=cd[4]>0.5;
        }
        boolean maelstrom=now<tag.getLong("maelstromUntil");
        double ritualSpeed=(now<tag.getLong("seaSurgeUntil")?1.25:1)*(maelstrom?0.45:1);
        double speed=0;
        if(sailing){
            double relWind=Wind.angle(now,windBias(now))-yaw;
            double windFactor=Wind.polar(tag.getInt("rigClass"),relWind)*Wind.force(now);
            if(!tag.getString("mode").equals("helm"))windFactor=Math.max(0.62,windFactor);
            boolean astral=tag.getBoolean("astralShip");
            boolean corsairShip=pirate() || nation()==IslandLayout.HarborStyle.CORSAIR;
            if(astral)windFactor=Math.max(.92,windFactor);
            else if(corsairShip)windFactor=Math.max(.74,windFactor);
            double area=Math.max(0,tag.getInt("sails")-tag.getInt("rigDamage"));
            double sail=Math.min(1,area*12/Math.max(weight(),12));
            speed=(2.6+6.2*sail*windFactor)*(sailors>0 || soloHelm?1:.78)*(percent()<35?.55:1);
            speed*=sizeSpeedFactor(length,width)*efficiency*officerSpeed*ritualSpeed;
            if(astral)speed*=Navigation.astralMist(this,now)?1.42*1.12:1.42;
            else if(nation()==IslandLayout.HarborStyle.WINDMILL)speed*=1.12;
            else if(corsairShip)speed*=1.12;
            if(area>0 && tag.hasUUID("owner")){
                UUID ownerId=tag.getUUID("owner");
                if(CorsairWay.isBlackFlagRaised(level,ownerId))speed*=1.12;
                var owner=level.getPlayerByUUID(ownerId);
                if(owner!=null && owner.distanceToSqr(position())<65*65){
                    int tier=Arcana.passiveTier(level,owner.getUUID(),8);
                    if(tier>0)speed*=tier>=2?1.08:1.05;
                }
            }
        }
        // Weather-driven ocean swell: calm clear sailing is subtle (0.22x), rain gentle (0.70x), thunder rough (1.65x)
        double weatherAmp=sunk||dash?0.0:storm?1.65:rain?0.70:(anchored?0.0:0.22);
        double len=Math.max(9.0,tag.getInt("length"));
        double sizeScale=Mth.clamp(22.0/len,0.28,1.15);
        double wForce=Wind.force(now)*weatherAmp;
        double phase=id*1.732;
        double rollFreq=(storm?0.062:0.044)*Math.sqrt(sizeScale);
        double pitchFreq=(storm?0.046:0.032)*Math.sqrt(sizeScale);
        double swellHeave=Math.sin(now*rollFreq*0.85+phase*0.7)*0.06*sizeScale*wForce;
        double yTarget=waterline+swellHeave;
        double liftGain=depthErr>1.4?0.78:0.54;
        double lift=Mth.clamp((yTarget-waterY)*liftGain-v.y*.42+.32,-2.0,2.8);
        if(dash){
            double targetSpeed=dashBrake?0:26*ritualSpeed;
            double response=dashBrake?1:.72;
            double yawError=Math.atan2(Math.sin(dashYaw-yaw),Math.cos(dashYaw-yaw));
            handle.addLinearAndAngularVelocity(
                new Vector3d((Math.sin(dashYaw)*targetSpeed-v.x)*response,lift,(-Math.cos(dashYaw)*targetSpeed-v.z)*response),
                new Vector3d(-up.z*.36-w.x*.96,-w.y*.96-Mth.clamp(yawError*.18,-.05,.05),up.x*.36-w.z*.96));
            return;
        }
        double yawRate=-turn*Math.clamp(10.0/Math.max(8,length),.24,.78)
            *sizeTurnFactor(length,width)*efficiency*officerTurn*(maelstrom?0.60:1);
        if(tag.getBoolean("legendaryShip")){
            speed*=1.22;
            yawRate*=1.28;
        }
        double drag=anchored||dashEnded?1:emergencyBrake?0.85:moored && Math.hypot(v.x,v.z)<.15?.8:Math.abs(throttle)<.01?.36:.096;
        // Project thrust horizontally so pitched/tilted bows never drive the keel downward into seabed blocks
        double fLen=Math.hypot(forward.x,forward.z);
        double fx=fLen>1e-4?forward.x/fLen:Math.sin(yaw);
        double fz=fLen>1e-4?forward.z/fLen:-Math.cos(yaw);
        double horizSpeed=Math.hypot(v.x,v.z);
        boolean wedged=!sunk && !anchored && !emergencyBrake
            && (tilt>.30 || up.y<.95 || Math.abs(throttle)>.23 && horizSpeed<.085);
        int stuckTicks=tag.getInt("stuckTicks");
        if(wedged){
            stuckTicks=Math.min(80,stuckTicks+1);
            tag.putInt("stuckTicks",stuckTicks);
        }else if(stuckTicks>0 && (emergencyBrake || anchored || horizSpeed>=.12 && tilt<.16)){
            stuckTicks=0;
            tag.remove("stuckTicks");
        }
        // 2.14.0 Skip expensive O(N²) OBB hullGap neighbor scan on smoothly sailing hulls (only needed when separating or wedged!)
        List<Keel> fleet=null;
        Keel closestOther=null;
        double closestGap=Double.POSITIVE_INFINITY;
        if(separating || (!sunk && !anchored && stuckTicks>=8)){
            fleet=ships!=null?ships:all(level);
            for(var other:fleet){
                if(other.id==id || other.tag.getBoolean("wreck"))continue;
                if(position().distanceToSqr(other.position())>6400)continue;
                double g=Navigation.fullHullGap(this,other);
                if(g<closestGap){closestGap=g;closestOther=other;}
            }
        }
        boolean nearShip=closestOther!=null && closestGap<4.8;
        double pushX=0,pushZ=0,extraLift=0;
        double effThrottle=throttle;
        if(separating && closestOther!=null && closestGap<4.5){
            Vec3 away=position().subtract(closestOther.position()).multiply(1,0,1);
            double al=away.length();
            double nx=al>0.01?away.x/al:(id<closestOther.id?-1.0:1.0);
            double nz=al>0.01?away.z/al:0.0;
            // Cut forward thrust if driving straight into the overlapping vessel so Sable stops wedging hulls!
            if((fx*effThrottle)*nx+(fz*effThrottle)*nz<0.0)effThrottle=0.0;
            pushX=nx*0.95;
            pushZ=nz*0.95;
        }else if(!sunk && !anchored && !emergencyBrake && stuckTicks>=8){
            if(stuckTicks%8==0 || !tag.contains("escDx")){
                Vec3 escape=openWaterDirection(position(),yaw,Math.max(4,tag.getInt("width")/2+3),fleet);
                tag.putDouble("escDx",escape.x);
                tag.putDouble("escDz",escape.z);
            }
            double strength=Mth.clamp(0.40+(stuckTicks-8)*0.025,0.40,0.95);
            pushX=tag.getDouble("escDx")*strength;
            pushZ=tag.getDouble("escDz")*strength;
            // 2.11.3 / 2.15.30 NEVER apply upward extraLift when touching/near another ship — prevents climbing onto neighbor's deck!
            extraLift=nearShip?0.0:(tilt>0.18?0.36:0.18);
        }
        // When separating or close to another hull and lifted above waterline, clamp positive upward lift so hulls settle flat instead of climbing!
        double appliedLift=lift+extraLift;
        if(!sunk && (separating || nearShip) && (waterY>yTarget+0.35 || v.y>0.12)){
            appliedLift=Math.min(appliedLift,-0.45-Math.max(0.0,v.y)*0.55);
        }
        var dv=new Vector3d(
            (fx*speed*effThrottle-v.x)*drag+pushX,
            sunk?Math.clamp((-2-v.y)*.35-1,-3,0):Mth.clamp(appliedLift,-2.0,3.0),
            (fz*speed*effThrottle-v.z)*drag+pushZ);

        double targetRoll=Math.sin(now*rollFreq+phase)*0.018*sizeScale*wForce
            +Math.sin(now*rollFreq*0.53+phase*2.1)*0.008*sizeScale*wForce;
        double targetPitch=Math.sin(now*pitchFreq+phase*1.63)*0.012*sizeScale*wForce;
        double tupX=right.x*targetRoll+fx*targetPitch;
        double tupZ=right.z*targetRoll+fz*targetPitch;
        // Progressive upright righting torque prevents collided/tilted hulls from capsizing or wedging on their side
        double righting=tilt>0.12?0.42+Mth.clamp((tilt-0.12)*3.2,0,2.4):0.34;
        if(separating || nearShip)righting=Math.max(righting,1.65);
        double angDamp=(separating || nearShip)?0.96:(tilt>0.16?0.95:0.88);
        double dwx=(tupZ-up.z)*righting-w.x*angDamp;
        double dwz=(up.x-tupX)*righting-w.z*angDamp;
        double anchorTurn=-headingVelocity*.96+Mth.clamp(yawErr*.18,-.05,.05);
        double dwy=anchored&&!sunk?-anchorTurn
            :!sunk && Math.abs(turn)<.01?-w.y*.55
            :moored?-w.y*.88:(yawRate-w.y)*.36;
        var dw=new Vector3d(dwx,dwy,dwz);
        if(sunk)dw.z+=.08;
        handle.addLinearAndAngularVelocity(dv,dw);
    }
    /** Finds the clearest open-water horizontal escape vector around a collided/wedged hull, strictly avoiding OTHER Sable ships! */
    Vec3 openWaterDirection(Vec3 origin,double curYaw,int probeDist,List<Keel> ships){
        double bestScore=-1e9;
        double bestX=-Math.sin(curYaw),bestZ=Math.cos(curYaw); // default: back astern
        var pos=new BlockPos.MutableBlockPos();
        int selfHalfW=Math.max(3,tag.getInt("width")/2);
        for(int i=0;i<8;i++){
            double ang=curYaw+Math.PI+i*(Math.PI/4.0);
            double dx=Math.sin(ang),dz=-Math.cos(ang);
            double score=0;
            for(int step=1;step<=3;step++){
                int d=probeDist*step/2+2;
                int px=Mth.floor(origin.x+dx*d),pz=Mth.floor(origin.z+dz*d);
                pos.set(px,IslandLayout.SEA_LEVEL,pz);
                if(!level.hasChunkAt(pos))break;
                boolean clear=Slipway.openWater(level.getBlockState(pos))
                    && level.getBlockState(pos.setY(IslandLayout.SEA_LEVEL+1)).isAir()
                    && level.getBlockState(pos.setY(IslandLayout.SEA_LEVEL+2)).isAir();
                if(clear)score+=1.0;
                else break;
            }
            // Heavily penalize any escape ray pointing toward another live Sable ship so wedged ships NEVER climb onto neighbors!
            if(ships!=null){
                for(var other:ships){
                    if(other.id==id || other.tag.getBoolean("wreck"))continue;
                    double ox=other.position().x-origin.x,oz=other.position().z-origin.z;
                    double d2=ox*ox+oz*oz;
                    double safeR=selfHalfW+other.tag.getInt("length")*0.55+10.0;
                    if(d2>safeR*safeR*2.25)continue;
                    double dist=Math.max(0.5,Math.sqrt(d2));
                    double dot=(ox*dx+oz*dz)/dist;
                    if(dot>0.15)score-=6.0*dot*(safeR/Math.max(6.0,dist));
                    else if(dot<-0.25 && dist<safeR)score+=1.8*(-dot);
                }
            }
            if(i==0)score+=0.25; // slight preference for backing cleanly out of a collision
            if(score>bestScore){bestScore=score;bestX=dx;bestZ=dz;}
        }
        return new Vec3(bestX,0,bestZ);
    }
}
