package cn.archipelago;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.particles.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.tags.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.Campaign.*;

final class Gunnery {
    static final String[] SHELL={"实心弹","链弹","霰弹","燃烧弹","爆炸弹"};
    static final Map<ServerLevel,List<Round>> shots=new WeakHashMap<>();
    private static final Map<ServerLevel,Map<Long,Long>> batteryReloads=new WeakHashMap<>();
    private static int shotSerial=0;
    record Round(int id,int ship,int shell,Vec3 start,Vec3 speed,int age,HarborStyle batteryNation){}
    // Client-side live cannonball state synced only while broadsides are in flight (zero idle overhead)
    static volatile net.minecraft.nbt.ListTag clientShots=new net.minecraft.nbt.ListTag();
    static volatile long clientShotTick=0L;
    static boolean enemy(Keel a,Keel b){
        if(a==b || b.tag.getBoolean("wreck"))return false;
        if(a.tag.getInt("kind")==4 || b.tag.getInt("kind")==4)return a.pirate()!=b.pirate();
        if(raidTargets(a,b) || raidTargets(b,a))return true;
        boolean aPlayer=a.tag.hasUUID("owner"),bPlayer=b.tag.hasUUID("owner");
        if(a.pirate()!=b.pirate()){
            // Sworn Black Bay members / Warlords / Pirate King are NEVER fired upon by Black Bay AI pirate ships!
            if(aPlayer && b.pirate() && CorsairWay.isBlackBayAllied(a.level,a.tag.getUUID("owner")))return false;
            if(bPlayer && a.pirate() && CorsairWay.isBlackBayAllied(b.level,b.tag.getUUID("owner")))return false;
            return true;
        }
        if(a.pirate() && b.pirate()){
            int ca=a.tag.getInt("pirateClan"),cb=b.tag.getInt("pirateClan");
            return ca>0 && cb>0 && ca!=cb;
        }
        var aNation=a.nation();var bNation=b.nation();
        if(!aPlayer && !bPlayer)
            return aNation!=null && bNation!=null && Realms.get(a.level).atWar(aNation,bNation);
        if(aPlayer && !bPlayer && !b.pirate() && bNation!=null){
            UUID aOwner=a.tag.getUUID("owner");
            if(CorsairWay.isBlackFlagRaised(a.level,aOwner) && bNation!=HarborStyle.CORSAIR && bNation!=HarborStyle.ASTRAL)return true;
            return Realms.get(a.level).playerAtWar(aOwner,bNation);
        }
        if(bPlayer && !aPlayer && !a.pirate() && aNation!=null){
            UUID bOwner=b.tag.getUUID("owner");
            if(CorsairWay.isBlackFlagRaised(a.level,bOwner) && aNation!=HarborStyle.CORSAIR && aNation!=HarborStyle.ASTRAL)return true;
            return Realms.get(a.level).playerAtWar(bOwner,aNation);
        }
        return false;
    }
    private static boolean raidTargets(Keel raider,Keel ship){
        if(raider.tag.hasUUID("owner") || !ship.tag.hasUUID("owner"))return false;
        UUID owner=ship.tag.getUUID("owner");
        if(raider.tag.hasUUID("colonyRaidOwner") && owner.equals(raider.tag.getUUID("colonyRaidOwner")))return true;
        return raider.tag.hasUUID("pirateHunterOwner") && owner.equals(raider.tag.getUUID("pirateHunterOwner"));
    }
    static boolean selectable(Keel self,Keel candidate){
        return !("freefight".equals(self.tag.getString("mode")) && candidate.tag.getInt("boarding")>0)
            && enemy(self,candidate);
    }
    static Keel nearest(Keel a,List<Keel> ships,double range){
        int targetId=a.tag.getInt("target");
        Keel wanted=targetId>0?Keel.byId(ships,targetId):null;
        if(wanted!=null && wanted.position().distanceToSqr(a.position())<=range*range && selectable(a,wanted))return wanted;
        Keel target=null;
        double bestSq=range*range;
        for(var s:ships){
            double d=s.position().distanceToSqr(a.position());
            if(d<bestSq && selectable(a,s)){bestSq=d;target=s;}
        }
        return target;
    }
    static final double SPEED=2.5,GRAVITY=.023;

    /** Selects tactically varied cannon ammunition for NPC warships & pirate raiders based on range, boarding intent & faction doctrine. */
    static int chooseTacticalShell(Keel shooter,Keel target,boolean wantBoard){
        if(shooter==null || target==null)return 0;
        int ammo=shooter.tag.getInt("ammo");
        double dist=shooter.position().distanceTo(target.position());
        var rng=shooter.level.random;
        var nation=shooter.nation();
        boolean heavy=shooter.tag.getBoolean("flagship") || shooter.tag.getInt("length")>=42;

        // 1. Close-range / boarding preparation: Grapeshot (霰弹=2) sweeps enemy deck crew before grappling!
        if((wantBoard && dist<44.0) || dist<25.0){
            if(rng.nextInt(100)<76)return 2;
        }
        // 2. Long-range pursuit / uncrippled rigging: Chain-shot (链弹=1) shreds enemy sails & slows fleeing prey!
        if(dist>56.0 && target.tag.getInt("rigDamage")<42){
            int chainChance=(shooter.pirate() || nation==HarborStyle.WINDMILL || nation==HarborStyle.ASTRAL || nation==HarborStyle.NEUTRAL)?52:30;
            if(rng.nextInt(100)<chainChance)return 1;
        }
        // 3. Mid-range unburnt hull: Incendiary shot (燃烧弹=3) ignites enemy decks!
        if(target.tag.getInt("fire")==0 && dist>=24.0 && dist<=70.0){
            int fireChance=(nation==HarborStyle.SAFFRON || nation==HarborStyle.SAKURA || nation==HarborStyle.SOUTHERN || shooter.pirate())?35:18;
            if(rng.nextInt(100)<fireChance)return 3;
        }
        // 4. Heavy industrial / flagship / finishing blow: Explosive shell (爆炸弹=4, costs 2 ammo) punches hull breaches!
        if(ammo>=4 && (nation==HarborStyle.FOUNDRY || heavy || target.percent()<45)){
            int expChance=nation==HarborStyle.FOUNDRY?56:(heavy?40:34);
            if(rng.nextInt(100)<expChance)return 4;
        }
        // 5. Default armor-piercing solid round shot (实心弹=0)
        return 0;
    }

    /** 2.11.5 Finds the nearest threatening sea monster within ship cannon range (uses fast Monsters.LIVE set). */
    static net.minecraft.world.entity.Mob nearestHostileSeaMonster(Keel shooter,double range){
        if(shooter==null || shooter.tag.getBoolean("wreck") || shooter.tag.getBoolean("underConstruction"))return null;
        if(shooter.tag.getLongArray("guns").length==0)return null;
        var l=shooter.level;
        var q=shooter.position();
        double rangeSq=range*range;
        int alertedId=shooter.tag.getInt("seaMonsterId");
        net.minecraft.world.entity.Mob best=null;
        double bestSq=rangeSq;
        for(var mob:Monsters.LIVE){
            if(mob==null || mob.level()!=l || !mob.isAlive() || mob.isRemoved())continue;
            int kind=Monsters.kindOf(mob);
            if(!Monsters.isSeaMonster(kind))continue;
            double dSq=mob.position().distanceToSqr(q);
            if(dSq>rangeSq)continue;
            boolean alerted=alertedId>0 && mob.getId()==alertedId;
            if(!alerted && dSq>45.0*45.0 && Monsters.isRetreatingFromIsland(l,mob))continue;
            if(alerted)return mob;
            if(dSq<bestSq){bestSq=dSq;best=mob;}
        }
        return best;
    }

    /** 2.11.5 Selects cannon ammunition against sea monsters (explosive/solid vs giants, grapeshot/fire up close). */
    static int chooseMonsterShell(Keel shooter,net.minecraft.world.entity.Mob monster){
        if(shooter==null || monster==null)return 0;
        int ammo=shooter.tag.getInt("ammo");
        int kind=Monsters.kindOf(monster);
        double dist=shooter.position().distanceTo(monster.position());
        var rng=shooter.level.random;
        if(ammo>=4 && Monsters.isGiantSeaHunter(kind) && rng.nextInt(100)<55)return 4;
        if(dist<30.0 && rng.nextInt(100)<35)return 2;
        if(dist<55.0 && rng.nextInt(100)<25)return 3;
        return 0;
    }

    private static Vec3 leadSeaMonster(Vec3 muzzle,net.minecraft.world.entity.Mob monster){
        double targetY=Math.max(IslandLayout.SEA_LEVEL-0.15,monster.getY()+monster.getBbHeight()*0.55);
        if(Monsters.kindOf(monster)==AbyssalCult.ABYSSAL_BOSS){
            targetY=Math.min(monster.getBoundingBox().maxY-.45,Math.max(IslandLayout.SEA_LEVEL+.9,targetY));
        }
        Vec3 center=new Vec3(monster.getX(),targetY,monster.getZ());
        double eta=muzzle.distanceTo(center)/SPEED;
        Vec3 vel=monster.getDeltaMovement();
        return center.add(vel.x*eta*0.65,0,vel.z*eta*0.65);
    }

    static int volley(Keel s,List<Keel> ships,List<CompoundTag> crew,int side,int specific,Vec3 aim){
        var t=s.tag;var l=s.level;long tick=l.getGameTime();
        if(t.getBoolean("wreck") || t.getBoolean("underConstruction"))return 0;
        String salvoReload=side<0?"reloadPort":side>0?"reloadStarboard":"reloadAuto";
        if(specific<0 ? t.getLong(salvoReload)>tick
            : t.getLong("reload"+specific)>tick || t.getLong("manualReload")>tick)return 0;
        int shell=t.getInt("shell"),price=shell==4?2:1;
        double reloadScale=Watch.officerBonuses(s,crew).reloadMult()/Watch.crewEfficiency(s,crew);
        if(t.hasUUID("owner"))reloadScale*=CorsairWay.cannonReloadMult(l,t.getUUID("owner"));
        boolean legendary=t.getBoolean("legendaryShip");
        if(legendary)reloadScale*=.88;
        var guns=t.getLongArray("guns");int fired=0,minDelay=Integer.MAX_VALUE;
        var gunners=crew.stream().filter(m->m.getInt("hp")>0 && m.getInt("role")==3 && m.getLong("gunnerReload")<=tick).toList();
        // 2.14.3 If an armed NPC ship has only 1 lone surviving officer left after boarding, let them still fire 1 cannon!
        if(gunners.isEmpty() && !t.hasUUID("owner") && guns.length>0){
            gunners=crew.stream().filter(m->m.getInt("hp")>0 && m.getLong("gunnerReload")<=tick).limit(1).toList();
        }
        var target=nearest(s,ships,118);
        var monsterTarget=(target==null && aim==null && specific<0)?nearestHostileSeaMonster(s,96.0):null;
        Vec3 batteryTarget=(target==null && monsterTarget==null && aim==null && specific<0)?nearestHostileBattery(s):null;
        // Stop auto cannon broadsides against the ship currently grappled in deck-to-deck boarding combat
        if(specific<0 && side==0 && t.getInt("boarding")>0 && target!=null && target.id==t.getInt("boarding"))return 0;
        for(int i=0;i<guns.length;i++){
            if(specific>=0 && i!=specific || specific<0&&fired>=gunners.size())continue;
            if(t.getInt("ammo")<price||t.getLong("reload"+i)>tick)continue;
            var pos=BlockPos.of(guns[i]);var state=s.get(pos);
            if(!state.is(Rig.GUN.get()))continue;
            var direction=state.getValue(HorizontalDirectionalBlock.FACING);
            var normal=s.body.logicalPose().transformNormal(Vec3.atLowerCornerOf(direction.getNormal()));
            int gunSide=direction.getStepX();
            if(legendary){
                gunSide=switch(Math.floorMod(t.getInt("bowTurn"),4)){
                    case 1 -> direction.getStepZ();
                    case 2 -> -direction.getStepX();
                    case 3 -> -direction.getStepZ();
                    default -> direction.getStepX();
                };
            }
            if(side!=0 && Integer.signum(gunSide)!=side)continue;
            Vec3 muzzle=s.world(pos).add(normal.scale(1.1)).add(0,.24,0);
            boolean aimedAtTarget=aim==null && target!=null;
            boolean aimedAtMonster=aim==null && target==null && monsterTarget!=null;
            Vec3 mark=aim;
            if(mark==null && target!=null)mark=leadTarget(muzzle,target,shell);
            if(mark==null && monsterTarget!=null)mark=leadSeaMonster(muzzle,monsterTarget);
            if(mark==null && batteryTarget!=null)mark=batteryTarget;
            if(mark==null && side==0)continue;
            Vec3 delta=mark==null?normal.scale(65):mark.subtract(muzzle);
            boolean inArc;
            if(aimedAtMonster){
                Vec3 hDelta=delta.multiply(1,0,1);
                Vec3 hNorm=normal.multiply(1,0,1);
                inArc=hDelta.lengthSqr()>=4.0 && hNorm.lengthSqr()>1e-4 && hDelta.normalize().dot(hNorm.normalize())>=0.52;
            }else{
                inArc=delta.normalize().dot(normal)>=.71;
            }
            if(!inArc){
                if(side==0 || aim!=null)continue;
                delta=normal.scale(65);
                aimedAtTarget=false;
                aimedAtMonster=false;
            }
            if(side==0 && specific<0 && aimedAtTarget && NavalTactics.obstructed(s,target,ships,muzzle,delta))continue;
            var gunner=specific<0?gunners.get(fired):null;
            double scatter=gunner==null?0:.018*(1-gunner.getInt("gun")*.008);
            if(aimedAtTarget && Navigation.astralMist(target,tick)
                || aim!=null && aimsAtMist(s,ships,tick,muzzle,delta))scatter+=.09;
            if(legendary)scatter*=.80;
            Vec3 speed=launchVelocity(delta).add(l.random.nextGaussian()*scatter,0,l.random.nextGaussian()*scatter);
            if(speed.length()>3.5)continue;
            int delay=gunner==null?65:Math.max(45,95-gunner.getInt("gun")/2-gunner.getInt("tier")*3);
            if(t.hasUUID("owner")){
                int morale=Campaign.get(l).hero(t.getUUID("owner")).getInt("morale");
                if(morale>=85)delay=Math.max(36,(int)Math.round(delay*0.85));
                else if(morale<40)delay=(int)Math.round(delay*1.18);
            }
            delay=reloadTicks(delay,reloadScale);
            if(gunner!=null){
                gunner.putLong("gunnerReload",tick+delay);
                Watch.learn(gunner,"gun");
                minDelay=Math.min(minDelay,delay);
            }
            t.putLong("reload"+i,tick+delay);inc(t,"ammo",-price);fired++;
            shots.computeIfAbsent(l,k->new ArrayList<>()).add(new Round(++shotSerial,s.id,shell,muzzle,speed,0,null));
            muzzleBlast(l,muzzle,normal,fired==1);
        }
        if(fired>0){
            t.putLong("lastCombatTick",tick);
            if(specific>=0)t.putLong("manualReload",tick+reloadTicks(55,reloadScale));
            else t.putLong(salvoReload,tick+(side==0?Math.min(reloadTicks(55,reloadScale),minDelay):minDelay));
            var opponent=aim==null && target!=null ? target.nation() : null;
            Exchange.onNavalVolley(l,fired,s.nation(),opponent,s.tag.hasUUID("owner")?s.tag.getUUID("owner"):null);
            Campaign.get(l).setDirty();
            pendingSync.add(l);
        }
        return fired;
    }
    private static boolean aimsAtMist(Keel shooter,List<Keel> ships,long tick,Vec3 muzzle,Vec3 delta){
        var direction=delta.normalize();
        for(var target:ships){
            if(target==shooter || target.tag.getBoolean("wreck") || !Navigation.astralMist(target,tick))continue;
            if(!enemy(shooter,target) && !playerCanStrike(shooter,target))continue;
            var offset=target.position().add(0,3,0).subtract(muzzle);
            double along=offset.dot(direction);
            if(along>0 && along<=118 && offset.subtract(direction.scale(along)).lengthSqr()
                <= Math.pow(target.tag.getInt("width")*.5+2,2))return true;
        }
        return false;
    }
    private static Vec3 leadTarget(Vec3 muzzle,Keel target,int shell){
        Vec3 center=target.position().add(0,shell==1?6:shell==2?2:.7,0);
        double eta=muzzle.distanceTo(center)/SPEED;
        return center.add(target.tag.getDouble("vx")*eta,0,target.tag.getDouble("vz")*eta);
    }

    private static Vec3 launchVelocity(Vec3 delta){
        double time=Math.max(1,delta.horizontalDistance()/SPEED);
        return delta.scale(1/time).add(0,time*GRAVITY*.5,0);
    }

    private static void muzzleBlast(ServerLevel l,Vec3 muzzle,Vec3 normal,boolean sound){
        Vec3 blast=muzzle.add(normal.scale(.8));
        l.sendParticles(ParticleTypes.FLASH,muzzle.x,muzzle.y,muzzle.z,1,0,0,0,0);
        l.sendParticles(ParticleTypes.FLAME,muzzle.x,muzzle.y,muzzle.z,14,.28,.22,.28,.12);
        l.sendParticles(ParticleTypes.LAVA,muzzle.x,muzzle.y,muzzle.z,4,.18,.15,.18,.08);
        l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,blast.x,blast.y,blast.z,8,.38,.28,.38,.05);
        l.sendParticles(ParticleTypes.CLOUD,blast.x,blast.y,blast.z,5,.32,.22,.32,.06);
        if(sound)l.playSound(null,BlockPos.containing(muzzle),SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,2.4f,.66f);
    }

    private static boolean batteryHostile(ServerLevel l,HarborStyle nation,Keel ship){
        if(nation==null || ship.tag.getBoolean("wreck"))return false;
        if(ship.pirate())return nation!=HarborStyle.CORSAIR;
        var realms=Realms.get(l);
        if(ship.tag.hasUUID("owner"))return realms.playerAtWar(ship.tag.getUUID("owner"),nation);
        return ship.nation()!=null && realms.atWar(nation,ship.nation());
    }

    /** 2.1.0 Finds the nearest intact hostile coastal battery emplacement within warship bombardment range! */
    static Vec3 nearestHostileBattery(Keel shooter){
        if(shooter==null || shooter.tag.getBoolean("wreck") || shooter.tag.getBoolean("underConstruction"))return null;
        if(!shooter.tag.hasUUID("owner") && (shooter.tag.getInt("kind")==2 || shooter.tag.getInt("kind")==4))return null;
        var l=shooter.level;
        var chart=WorldChart.of(l.getSeed());
        var q=shooter.position();
        var site=Sieges.siteNear(chart,q.x,q.z,240.0);
        if(site==null || Arcana.isSanctum(site))return null;
        var ctrl=WorldDirector.controlOf(l,chart,site);
        if(ctrl.kind()==WorldDirector.ControlKind.UNCLAIMED || !WorldDirector.isShipHostileToSite(l,chart,site,shooter))return null;
        Vec3 best=null;
        double bestD2=128.0*128.0;
        for(var bp:Sieges.batteryPositions(site)){
            if(Sieges.isBatteryDisabled(l,site,bp))continue;
            if(l.hasChunkAt(bp) && !l.getBlockState(bp).is(Rig.GUN.get()))continue;
            Vec3 c=Vec3.atCenterOf(bp);
            double d2=c.distanceToSqr(q);
            if(d2<bestD2){bestD2=d2;best=c;}
        }
        return best;
    }

    static void tickBatteries(ServerLevel l,List<Keel> all){
        if(all.isEmpty())return;
        long tick=l.getGameTime();
        var reloads=batteryReloads.computeIfAbsent(l,k->new HashMap<>());
        reloads.values().removeIf(until->until<=tick);
        var chart=WorldChart.of(l.getSeed());
        boolean fired=false;
        for(var port:chart.ports()){
            var center=new BlockPos(port.x(),IslandLayout.PLAZA_Y,port.z());
            if(!l.hasChunkAt(center))continue;
            var ctrl=WorldDirector.controlOf(l,chart,port);
            if(ctrl.kind()==WorldDirector.ControlKind.UNCLAIMED)continue;
            var nation=ctrl.dressStyle();
            var targets=all.stream().filter(ship->ship.position().distanceToSqr(Vec3.atCenterOf(center))<=195*195
                && WorldDirector.isShipHostileToSite(l,chart,port,ship)).toList();
            if(targets.isEmpty())continue;
            for(int side:HarborPlan.SIDES){
                fired|=fireBattery(l,port,side*Waterfront.batteryX(port),Waterfront.batteryZ(port),Waterfront.batteryY(port),nation,targets,reloads,tick);
                if(port.capital()){
                    for(int bx:OuterCity.BATTERY_XS){
                        fired|=fireBattery(l,port,side*bx,OuterCity.BATTERY_Z,OuterCity.BATTERY_Y,nation,targets,reloads,tick);
                    }
                }
            }
        }
        // 1.5.0 Resource Fortress Islands (kind == 1) also operate live seaward coastal artillery (including player-conquered fiefs)!
        for(var res:chart.resources){
            if(res.kind()!=1)continue;
            var center=new BlockPos(res.x(),IslandLayout.PLAZA_Y,res.z());
            if(!l.hasChunkAt(center))continue;
            var ctrl=WorldDirector.controlOf(l,chart,res);
            if(ctrl.kind()==WorldDirector.ControlKind.UNCLAIMED)continue;
            var nation=ctrl.dressStyle();
            var targets=all.stream().filter(ship->ship.position().distanceToSqr(Vec3.atCenterOf(center))<=175*175
                && WorldDirector.isShipHostileToSite(l,chart,res,ship)).toList();
            if(targets.isEmpty())continue;
            for(int side:HarborPlan.SIDES){
                // Pier headland batteries (placed at (side*16, 85), gun at y=PLAZA_Y+2)
                fired|=fireBattery(l,res,side*16,85,2,nation,targets,reloads,tick);
            }
        }
        if(fired)pendingSync.add(l);
    }

    /** Ensures coastal batteries never shoot into their own harbor buildings along the initial ballistic arc. */
    private static boolean hasClearFireLine(ServerLevel l,Vec3 muzzle,Vec3 vel,Keel target){
        Vec3 cur=muzzle;
        Vec3 v=vel;
        for(int step=1;step<=16;step++){
            Vec3 next=cur.add(v);
            for(int sub=1;sub<=3;sub++){
                Vec3 pt=cur.lerp(next,sub/3.0);
                if(pt.distanceToSqr(muzzle)<7.5)continue; // clear of battery's own embrasure parapet
                if(pt.distanceToSqr(target.position())<144)return true;
                var pos=BlockPos.containing(pt);
                if(!l.hasChunkAt(pos))return false;
                if(pt.y<=IslandLayout.SEA_LEVEL+0.5)return true;
                var st=l.getBlockState(pos);
                if(!st.getCollisionShape(l,pos).isEmpty())return false;
            }
            cur=next;
            v=v.add(0,-GRAVITY,0);
        }
        return true;
    }

    static boolean hasHostileShipInRange(ServerLevel l,WorldChart.Site site){
        if(site==null || site.resource() || Arcana.isSanctum(site))return false;
        var chart=WorldChart.of(l.getSeed());
        var ctrl=WorldDirector.controlOf(l,chart,site);
        if(ctrl.kind()==WorldDirector.ControlKind.UNCLAIMED)return false;
        double cx=site.x()+0.5,cz=site.z()+0.5;
        double rangeSq=165.0*165.0;
        for(var ship:Keel.all(l)){
            if(ship.tag.getBoolean("wreck"))continue;
            if(!ship.tag.hasUUID("owner") && (ship.tag.getInt("kind")==2 || ship.tag.getInt("kind")==4))continue;
            double dx=ship.position().x-cx,dz=ship.position().z-cz;
            if(dx*dx+dz*dz<=rangeSq && WorldDirector.isShipHostileToSite(l,chart,site,ship))return true;
        }
        return false;
    }

    static Folk batteryGunner(ServerLevel l,BlockPos pos,HarborStyle nation){
        if(nation==null || !l.hasChunkAt(pos))return null;
        var box=new AABB(pos).inflate(4.5,3.0,4.5);
        Folk best=null;
        double bestDist=Double.MAX_VALUE;
        for(var f:l.getEntitiesOfClass(Folk.class,box,e->e.isAlive() && !e.onDeck && e.captain==null
            && e.job.armed() && !e.key.startsWith("landing:")
            && (e.style==nation || WorldDirector.isLocalSiteDefender(e,e.site)))){
            double d=f.distanceToSqr(Vec3.atCenterOf(pos));
            if(d<bestDist){bestDist=d;best=f;}
        }
        return best;
    }

    static boolean isBatteryManned(ServerLevel l,BlockPos pos,HarborStyle nation){
        return batteryGunner(l,pos,nation)!=null;
    }

    private static boolean fireBattery(ServerLevel l,WorldChart.Site port,int x,int z,int y,HarborStyle nation,
        List<Keel> targets,Map<Long,Long> reloads,long tick){
        var pos=new BlockPos(port.x()+port.rotateX(x,z),IslandLayout.PLAZA_Y+y,port.z()+port.rotateZ(x,z));
        if(reloads.containsKey(pos.asLong()) || !l.hasChunkAt(pos) || !l.getBlockState(pos).is(Rig.GUN.get())
            || Sieges.isBatteryDisabled(l,port,pos))return false;
        var center=Vec3.atCenterOf(pos);
        var normal=new Vec3(port.rotateX(0,1),0,port.rotateZ(0,1));
        var muzzle=center.add(normal.scale(1.25)).add(0,.30,0);
        Keel target=null;
        Vec3 bestSpeed=null;
        double best=126*126;
        int shell=nation==HarborStyle.FOUNDRY && l.random.nextFloat()<.35f?4:0;
        for(var ship:targets){
            double distance=ship.position().distanceToSqr(center);
            if(distance>best)continue;
            // Enforce forward seaward firing cone (avoid firing backward over own city!)
            Vec3 dir=ship.position().subtract(center).multiply(1,0,1);
            if(dir.lengthSqr()<16 || dir.normalize().dot(normal)<0.18)continue;
            var speed=launchVelocity(leadTarget(muzzle,ship,shell).subtract(muzzle));
            if(!hasClearFireLine(l,muzzle,speed,ship))continue;
            target=ship;best=distance;bestSpeed=speed;
        }
        if(target==null || bestSpeed==null)return false;
        var speed=bestSpeed;
        Folk gunner=batteryGunner(l,pos,nation);
        boolean manned=gunner!=null;
        if(!manned)speed=speed.add(l.random.nextGaussian()*.035,0,l.random.nextGaussian()*.035);
        if(Navigation.astralMist(target,tick))speed=speed.add(l.random.nextGaussian()*.09,0,l.random.nextGaussian()*.09);
        shots.computeIfAbsent(l,k->new ArrayList<>()).add(new Round(++shotSerial,-1,shell,muzzle,speed,0,nation));
        reloads.put(pos.asLong(),tick+(manned?54:92));
        if(gunner!=null){
            gunner.getLookControl().setLookAt(target.position().x,target.position().y+2.0,target.position().z,45,30);
            gunner.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        }
        muzzleBlast(l,muzzle,normal,true);
        return true;
    }
    // AI ships and batteries can all fire in one server tick. Publish the final
    // snapshot once, after all hulls, including the empty state after impact.
    private static final Set<ServerLevel> pendingSync=Collections.newSetFromMap(new WeakHashMap<>());
    static void flushShots(ServerLevel l){
        if(pendingSync.remove(l))syncShots(l,shots.get(l));
    }
    private static void syncShots(ServerLevel l,List<Round> list){
        if(l.players().isEmpty())return;
        var out=new ListTag();
        if(list!=null){
            for(var r:list){
                var st=new CompoundTag();
                st.putInt("id",r.id());st.putInt("sh",r.shell());st.putInt("age",r.age());
                st.putDouble("x",r.start().x);st.putDouble("y",r.start().y);st.putDouble("z",r.start().z);
                st.putDouble("vx",r.speed().x);st.putDouble("vy",r.speed().y);st.putDouble("vz",r.speed().z);
                out.add(st);
            }
        }
        for(var p:l.players()){
            var b=new Bulletin("","");
            b.data().putBoolean("shotSync",true);
            b.data().put("shots",out);
            b.data().putLong("tick",l.getGameTime());
            b.open(p);
        }
    }
    static void tick(ServerLevel l,List<Keel> all,Map<Integer,Keel> byId){
        var list=shots.get(l);if(list==null||list.isEmpty())return;
        // Reuse the broad phase buffer for the entire salvo. Preserve ship
        // order and the original per-sample radius at the edge of the sweep.
        var candidates=new ArrayList<Keel>(all.size());
        var liveSeaMonsters=new ArrayList<net.minecraft.world.entity.Mob>();
        for(var mob:Monsters.LIVE){
            if(mob!=null && mob.level()==l && mob.isAlive() && !mob.isRemoved() && Monsters.isSeaMonster(Monsters.kindOf(mob)))
                liveSeaMonsters.add(mob);
        }
        var monsterCandidates=new ArrayList<net.minecraft.world.entity.Mob>();
        for(int i=list.size()-1;i>=0;i--){
            var r=list.get(i);
            boolean battery=r.ship()<0;
            var origin=battery?null:byId.get(r.ship());
            if((!battery && origin==null) || r.age()>(battery?72:55)){list.remove(i);continue;}
            Vec3 end=r.start().add(r.speed());
            boolean hit=false,hitWater=false,hitShip=false,hitMonster=false,unloaded=false;
            Vec3 hitAt=end;
            candidates.clear();
            monsterCandidates.clear();
            double travel=r.speed().length();
            double reach=80+travel+1e-6;
            // Sable bounds cover sails, rigging and rebuilt sections. Leave a block
            // margin for voxel rounding and newly placed blocks at the edge.
            double minX=Math.min(r.start().x,end.x)-1.5, maxX=Math.max(r.start().x,end.x)+1.5;
            double minY=Math.min(r.start().y,end.y)-1.5, maxY=Math.max(r.start().y,end.y)+1.5;
            double minZ=Math.min(r.start().z,end.z)-1.5, maxZ=Math.max(r.start().z,end.z)+1.5;
            for(var ship:all){
                if(ship==origin || ship.position().distanceToSqr(r.start())>reach*reach)continue;
                var bounds=ship.body.boundingBox();
                if(bounds.maxX()<minX || bounds.minX()>maxX || bounds.maxY()<minY || bounds.minY()>maxY
                    || bounds.maxZ()<minZ || bounds.minZ()>maxZ)continue;
                candidates.add(ship);
            }
            // The same candidates feed direct hits and the water-impact splash.
            // Include the largest splash radius beyond the swept flight bounds.
            double splashMargin=5.4;
            for(var mob:liveSeaMonsters)if(mob.isAlive() && mob.getBoundingBox().intersects(
                minX-splashMargin,minY-splashMargin,minZ-splashMargin,
                maxX+splashMargin,maxY+splashMargin,maxZ+splashMargin))monsterCandidates.add(mob);
            BlockPos previous=null;
            net.minecraft.world.level.block.state.BlockState terrain=null;
            for(int step=1;step<=7&&!hit;step++){
                var q=r.start().lerp(end,step/7.0);
                var pos=BlockPos.containing(q);
                if(!pos.equals(previous)){
                    if(!l.hasChunkAt(pos)){
                        hit=true;unloaded=true;break;
                    }
                    terrain=l.getBlockState(pos);
                    if(!terrain.getCollisionShape(l,pos).isEmpty()){
                        hit=true;hitAt=q;break;
                    }
                    previous=pos;
                }
                for(var ship:candidates){
                    if(ship.position().distanceToSqr(q)>6400)continue;
                    var b=BlockPos.containing(ship.local(q));
                    var state=ship.get(b);
                    if(state.isAir()||state.is(Blocks.WATER))continue;
                    if(battery){
                        if(batteryHostile(l,r.batteryNation(),ship))impact(ship,b,q,r.shell(),null,r.batteryNation());
                    }else if(enemy(origin,ship) || playerCanStrike(origin,ship))impact(ship,b,q,r.shell(),origin);
                    hit=true;hitShip=true;hitAt=q;break;
                }
                if(!hit && !monsterCandidates.isEmpty()){
                    for(var mob:monsterCandidates){
                        if(!mob.isAlive())continue;
                        if(mob.getBoundingBox().inflate(1.35).contains(q)){
                            impactSeaMonster(l,mob,q,r.shell(),origin);
                            hit=true;hitMonster=true;hitAt=q;break;
                        }
                    }
                }
                var fluid=terrain.getFluidState();
                if(!hit && fluid.is(FluidTags.WATER) && q.y<pos.getY()+fluid.getHeight(l,pos)){
                    hit=true;hitWater=true;hitAt=q;
                }
            }
            if(hit){
                list.remove(i);
                if(unloaded)continue;
                if(hitMonster){
                    // Explosive & grapeshot broadsides also splash adjacent sea monsters
                    if(r.shell()==4 || r.shell()==2){
                        double splashR=r.shell()==4?5.2:4.4;
                        for(var mob:monsterCandidates){
                            if(!mob.isAlive() || mob.getBoundingBox().inflate(1.35).contains(hitAt))continue;
                            if(mob.position().distanceToSqr(hitAt)<=splashR*splashR)impactSeaMonster(l,mob,hitAt,r.shell(),origin);
                        }
                    }
                }else if(hitWater){
                    // 2.11.5 Surface-impact shockwave damages shallowly submerged sea monsters under the splash!
                    if(!monsterCandidates.isEmpty()){
                        double splashR=r.shell()==4?5.4:r.shell()==2?4.5:3.4;
                        boolean multi=r.shell()==4 || r.shell()==2;
                        net.minecraft.world.entity.Mob closest=null;
                        double closestSq=Double.POSITIVE_INFINITY;
                        for(var mob:monsterCandidates){
                            if(!mob.isAlive())continue;
                            var box=mob.getBoundingBox();
                            double dx=Math.max(0.0,Math.max(box.minX-hitAt.x,hitAt.x-box.maxX));
                            double dz=Math.max(0.0,Math.max(box.minZ-hitAt.z,hitAt.z-box.maxZ));
                            double dy=Math.max(0.0,Math.max(box.minY-hitAt.y,hitAt.y-box.maxY));
                            double d2=dx*dx+dz*dz;
                            if(d2<=splashR*splashR && dy<=5.0){
                                if(multi){
                                    impactSeaMonster(l,mob,hitAt,r.shell(),origin);
                                }else if(d2<closestSq){
                                    closestSq=d2;
                                    closest=mob;
                                }
                            }
                        }
                        if(!multi && closest!=null)impactSeaMonster(l,closest,hitAt,r.shell(),origin);
                    }
                    // Towering water plume geyser on ocean miss/near-miss (scaled cleanly during massive fleet salvos)
                    boolean heavySalvo=list.size()>18;
                    l.sendParticles(ParticleTypes.SPLASH,hitAt.x,64.2,hitAt.z,heavySalvo?12:24,.75,.45,.75,.22);
                    l.sendParticles(ParticleTypes.CLOUD,hitAt.x,65.2,hitAt.z,heavySalvo?4:7,.45,1.1,.45,.07);
                    if(!heavySalvo)l.sendParticles(ParticleTypes.BUBBLE_POP,hitAt.x,64.1,hitAt.z,10,.6,.3,.6,.12);
                    l.playSound(null,BlockPos.containing(hitAt),SoundEvents.GENERIC_SPLASH,SoundSource.BLOCKS,1.3f,0.75f);
                }else if(!hitShip){
                    blastTerrain(l,hitAt,r.shell());
                    if(!battery && origin!=null)Sieges.onShellHitTerrain(l,hitAt,r.shell(),origin);
                    l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,hitAt.x,hitAt.y,hitAt.z,list.size()>18?5:10,.5,.5,.5,.05);
                    l.sendParticles(ParticleTypes.LAVA,hitAt.x,hitAt.y,hitAt.z,list.size()>18?3:6,.35,.35,.35,.08);
                }
            }else{
                // 2.14.0 Adaptive flight-trail particle throttling during massive broadsides (client 3D ribbons remain 100% smooth!)
                int activeCount=list.size();
                boolean emitTrail=activeCount<=14 || (activeCount<=28 ? ((r.age()+r.id())%2==0) : ((r.age()+r.id())%3==0));
                if(emitTrail){
                    int maxSamples=activeCount>14?1:2;
                    for(int sample=0;sample<maxSamples;sample++){
                        double f=maxSamples==1?.65:(sample==0?.35:.85);
                        Vec3 tp=r.start().lerp(end,f);
                        switch(r.shell()){
                            case 1 -> { // 链弹
                                l.sendParticles(ParticleTypes.CRIT,tp.x,tp.y,tp.z,1,.12,.12,.12,.02);
                                l.sendParticles(ParticleTypes.SMOKE,tp.x,tp.y,tp.z,1,.08,.08,.08,.01);
                            }
                            case 2 -> { // 霰弹
                                l.sendParticles(ParticleTypes.CRIT,tp.x,tp.y,tp.z,2,.26,.22,.26,.04);
                                if(activeCount<=18)l.sendParticles(ParticleTypes.CLOUD,tp.x,tp.y,tp.z,1,.14,.14,.14,.01);
                            }
                            case 3 -> { // 燃烧弹
                                l.sendParticles(ParticleTypes.FLAME,tp.x,tp.y,tp.z,activeCount>18?2:3,.15,.15,.15,.03);
                                l.sendParticles(ParticleTypes.LARGE_SMOKE,tp.x,tp.y,tp.z,1,.10,.10,.10,.01);
                            }
                            case 4 -> { // 爆炸弹
                                l.sendParticles(ParticleTypes.FLAME,tp.x,tp.y,tp.z,activeCount>18?2:3,.12,.12,.12,.02);
                                l.sendParticles(ParticleTypes.END_ROD,tp.x,tp.y,tp.z,1,.06,.06,.06,.01);
                                if(activeCount<=18)l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,tp.x,tp.y,tp.z,1,.10,.10,.10,.01);
                            }
                            default -> { // 实心弹
                                l.sendParticles(ParticleTypes.SMOKE,tp.x,tp.y,tp.z,activeCount>18?1:2,.09,.09,.09,.01);
                                if(activeCount<=14 && r.age()%2==0)l.sendParticles(ParticleTypes.CLOUD,tp.x,tp.y,tp.z,1,.06,.06,.06,.005);
                            }
                        }
                    }
                }
                list.set(i,new Round(r.id(),r.ship(),r.shell(),end,r.speed().add(0,-GRAVITY,0),r.age()+1,r.batteryNation()));
            }
        }
        if(l.getGameTime()%2==0 || list.isEmpty())pendingSync.add(l);
    }
    private static void blastTerrain(ServerLevel l,Vec3 hit,int shell){
        double radius=switch(shell){case 0->1.35;case 1->.9;case 3->1.25;case 4->2.25;default->0;};
        int remaining=switch(shell){case 0->5;case 1->2;case 3->4;case 4->18;default->0;};
        if(remaining==0)return;
        var blocks=new ArrayList<BlockPos>();
        for(var p:BlockPos.betweenClosed(BlockPos.containing(hit.subtract(radius,radius,radius)),
            BlockPos.containing(hit.add(radius,radius,radius)))){
            double dx=Math.max(0,Math.abs(hit.x-p.getX()-.5)-.5);
            double dy=Math.max(0,Math.abs(hit.y-p.getY()-.5)-.5);
            double dz=Math.max(0,Math.abs(hit.z-p.getZ()-.5)-.5);
            if(dx*dx+dy*dy+dz*dz<=radius*radius)blocks.add(p.immutable());
        }
        blocks.sort(Comparator.comparingDouble(p->Vec3.atCenterOf(p).distanceToSqr(hit)));
        for(var p:blocks){
            if(p.getY()<IslandLayout.SEA_LEVEL || !l.hasChunkAt(p))continue;
            var state=l.getBlockState(p);
            if(state.isAir() || !state.getFluidState().isEmpty() || state.hasBlockEntity()
                || state.getDestroySpeed(l,p)<0 || state.getExplosionResistance(l,p,null)>=1200f
                || state.is(Rig.HELM.get()) || state.is(Rig.KEEL.get()) || state.is(Rig.GUN.get()) || state.is(Rig.LOCKER.get())
                || state.is(Blocks.SPAWNER) || state.is(Blocks.END_PORTAL_FRAME))continue;
            TownRepair.recordBlock(l,p,state);
            if(l.removeBlock(p,false) && --remaining==0)break;
        }
        if(shell==3){
            int fires=1+l.random.nextInt(3);
            for(var p:blocks){
                if(p.getY()<=IslandLayout.SEA_LEVEL || !l.hasChunkAt(p) || !l.isEmptyBlock(p)
                    || !l.getBlockState(p.below()).isFaceSturdy(l,p.below(),Direction.UP))continue;
                if(l.setBlockAndUpdate(p,Blocks.FIRE.defaultBlockState()) && --fires==0)break;
            }
        }
        l.sendParticles(shell==4?ParticleTypes.EXPLOSION_EMITTER:ParticleTypes.EXPLOSION,hit.x,hit.y,hit.z,1,0,0,0,0);
        l.playSound(null,BlockPos.containing(hit),SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,1.4f,.85f);
    }
    private static boolean playerCanStrike(Keel attacker,Keel ship){
        return attacker.tag.hasUUID("owner") && !ship.tag.hasUUID("owner") &&
            !ship.tag.getBoolean("wreck") && !ship.pirate() && ship.nation()!=null;
    }

    /** 2.11.5 Applies ship cannonball impact damage, knockback, VFX & player kill credit to a sea monster! */
    static void impactSeaMonster(ServerLevel l,net.minecraft.world.entity.Mob mob,Vec3 hit,int shell,Keel attacker){
        if(mob==null || !mob.isAlive())return;
        int sh=Math.clamp(shell,0,4);
        float dmg=new float[]{38f,22f,28f,32f,58f}[sh];
        ServerPlayer owner=(attacker!=null && attacker.tag.hasUUID("owner")
            && l.getPlayerByUUID(attacker.tag.getUUID("owner")) instanceof ServerPlayer sp)?sp:null;
        var source=owner!=null?l.damageSources().playerAttack(owner):l.damageSources().explosion(null,null);
        mob.invulnerableTime=0;
        if(mob.hurt(source,dmg)){
            if(owner!=null)mob.setLastHurtByPlayer(owner);
            ArcanaVfx.sendHurtAnimation(l,mob,owner);
            if(sh==1)mob.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN,80,1));
            if(sh==3)mob.igniteForSeconds(5);
            if(sh==0 || sh==4){
                Vec3 push=mob.position().subtract(hit).multiply(1,0,1);
                if(push.lengthSqr()>1e-4)mob.push(push.normalize().x*(sh==4?0.9:0.55),0.18,push.normalize().z*(sh==4?0.9:0.55));
            }
        }
        if(attacker!=null)attacker.tag.putLong("lastCombatTick",l.getGameTime());
        l.sendParticles(sh==4?ParticleTypes.EXPLOSION_EMITTER:ParticleTypes.EXPLOSION,hit.x,hit.y,hit.z,sh==4?1:2,.4,.4,.4,0);
        l.sendParticles(ParticleTypes.SPLASH,hit.x,Math.max(hit.y,IslandLayout.SEA_LEVEL+0.2),hit.z,24,.9,.6,.9,.18);
        l.sendParticles(ParticleTypes.FLAME,hit.x,hit.y,hit.z,sh==3||sh==4?18:8,.5,.4,.5,.12);
        l.playSound(null,BlockPos.containing(hit),SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,1.5f,0.9f);
    }
    static void impact(Keel ship,BlockPos at,Vec3 hit,int shell,Keel attacker){
        impact(ship,at,hit,shell,attacker,null);
    }
    static void impact(Keel ship,BlockPos at,Vec3 hit,int shell,Keel attacker,HarborStyle batteryNation){
        var tag=ship.tag;var l=ship.level;
        if(tag.getBoolean("astralShip")){
            tag.putLong("astralHitUntil",l.getGameTime()+120);
            if(tag.getBoolean("astralShield")){
                recordAttack(ship,hit,attacker,batteryNation,"炮击");
                tag.putBoolean("astralShield",false);
                tag.putLong("astralShieldAt",l.getGameTime()+500);
                ArcanaVfx.shockRing(l,hit,3.2,0xc6a1ff);
                l.playSound(null,BlockPos.containing(hit),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.BLOCKS,1.4f,1.2f);
                return;
            }
        }
        int amount=new int[]{27,9,5,13,46}[shell];
        if(ship.get(at).is(Rig.KEEL.get())||ship.get(at).is(Blocks.IRON_BLOCK))amount/=2;
        if(ship.get(at).is(Rig.LOCKER.get())&&tag.getInt("ammo")>0){amount+=30;tag.putInt("ammo",0);inc(tag,"fire",4);}
        if(shell==3)inc(tag,"fire",6);
        if(shell==1||ship.get(at).is(BlockTags.WOOL))inc(tag,"rigDamage",18);
        if(hit.y<65.1&&shell!=2)inc(tag,"leaks",1);
        inc(tag,"hp",-amount);
        if(shell!=2){
            int count=shell==4?5:1;
            for(var delta:List.of(at,at.east(),at.west(),at.above(),at.below())){
                if(count==0)break;
                var state=ship.get(delta);var pos=ship.center.offset(delta);
                if(state.isAir()||state.is(Blocks.WATER)||state.hasBlockEntity()||state.is(Rig.HELM.get())||
                    state.is(Rig.KEEL.get()) || state.is(Blocks.BEDROCK))continue;
                if(!tag.contains("holes"))tag.put("holes",new ListTag());
                var holes=tag.getList("holes",10);
                if(holes.size()<256){var hole=NbtUtils.writeBlockState(state);hole.putLong("pos",delta.asLong());holes.add(hole);}
                l.removeBlock(pos,false);count--;
            }
        }
        double range=shell==2?6:shell==4?3.4:1.8;
        for(var f:l.getEntitiesOfClass(Folk.class,new AABB(hit,hit).inflate(range),m->m.onDeck && (m.job==Folk.Job.BANDIT)==ship.pirate()))
            f.hurt(l.damageSources().generic(),shell==2?18:8);
        l.sendParticles(shell==4?ParticleTypes.EXPLOSION_EMITTER:ParticleTypes.EXPLOSION,hit.x,hit.y,hit.z,shell==4?1:2,.3,.3,.3,0);
        l.sendParticles(ParticleTypes.FLAME,hit.x,hit.y,hit.z,shell==3||shell==4?22:10,.5,.5,.5,.14);
        l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,hit.x,hit.y+0.5,hit.z,12,.6,.6,.6,.06);
        l.sendParticles(ParticleTypes.LAVA,hit.x,hit.y,hit.z,8,.4,.4,.4,.10);
        l.playSound(null,BlockPos.containing(hit),SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,1.6f,0.95f);
        recordAttack(ship,hit,attacker,batteryNation,"炮击");
    }
    private static void recordAttack(Keel ship,Vec3 hit,Keel attacker,HarborStyle batteryNation,String action){
        var l=ship.level;var tag=ship.tag;
        long now=l.getGameTime();
        tag.putLong("lastCombatTick",now);
        tag.putLong("engagedUntil",Math.max(tag.getLong("engagedUntil"),now+Navigation.COMBAT_ENGAGE_LINGER_TICKS));
        if(attacker!=null){
            attacker.tag.putLong("lastCombatTick",now);
            attacker.tag.putLong("engagedUntil",Math.max(attacker.tag.getLong("engagedUntil"),now+Navigation.COMBAT_ENGAGE_LINGER_TICKS));
        }
        tag.remove("attacker");tag.remove("attackerName");tag.remove("attackerNation");
        if(attacker==null){
            if(batteryNation!=null)tag.putString("attackerNation",batteryNation.getSerializedName());
            tag.putString("attackerName","岸防炮台");
        }else if(attacker.tag.hasUUID("owner")){
            var owner=attacker.tag.getUUID("owner");
            tag.putUUID("attacker",owner);
            if(l.getPlayerByUUID(owner) instanceof ServerPlayer p){
                tag.putString("attackerName",p.getScoreboardName());
                if(playerCanStrike(attacker,ship))
                    Realms.get(l).recordPlayerHostility(l,p,ship.nation(),-30,
                        Exchange.describeSeaPos(l,hit.x,hit.z),action+"「"+ship.name()+"」");
            }
        }else{
            var nation=attacker.nation();
            if(nation==null && attacker.pirate())nation=IslandLayout.HarborStyle.CORSAIR;
            if(nation!=null)tag.putString("attackerNation",nation.getSerializedName());
            tag.putString("attackerName",attacker.name());
        }
        Campaign.get(l).setDirty();
    }
    private static int reloadTicks(int delay,double scale){
        return Math.max(1,(int)Math.round(delay*scale));
    }
    static boolean hasDamageEffects(CompoundTag t){
        return !t.getList("holes",10).isEmpty() || t.getInt("leaks")>0 || t.getInt("fire")>0
            || t.getInt("flood")>0 || t.getInt("rigDamage")>0;
    }
    static int fieldRepairCap(Keel s){
        return (int)Math.ceil(s.tag.getInt("max")*0.70);
    }
    static boolean repair(Keel s){
        var t=s.tag;var holes=t.getList("holes",10);
        int hp=t.getInt("hp"),fieldCap=fieldRepairCap(s);
        if(t.getInt("patches")<1 || t.getBoolean("wreck") || hp>=fieldCap && !hasDamageEffects(t))return false;
        inc(t,"patches",-1);inc(t,"leaks",-1);inc(t,"fire",-3);inc(t,"flood",-12);inc(t,"rigDamage",-12);
        if(hp<fieldCap){
            double repairMult=Watch.officerBonuses(s,Watch.crew(s)).repairMult();
            t.putInt("hp",Math.min(fieldCap,hp+(int)Math.round(18*repairMult)));
        }
        if(!holes.isEmpty())restoreHole(s,holes.remove(holes.size()-1));
        Campaign.get(s.level).setDirty();return true;
    }

    /** 2.1.0 Returns true if the ship is currently engaged in combat (boarding, recent gunfire/hits, or enemy vessel within 95 blocks). */
    static boolean isInCombat(Keel s,List<Keel> ships){
        if(s==null || s.tag.getBoolean("wreck"))return false;
        var t=s.tag;
        long now=s.level.getGameTime();
        if(t.getInt("boarding")>0)return true;
        long lastHit=t.getLong("lastCombatTick");
        if(lastHit>0L && now-lastHit<200L)return true;
        return ships!=null && nearest(s,ships,95)!=null;
    }

    private static boolean consumeRepairSupply(ServerPlayer p,Keel s){
        var t=s.tag;
        if(t.getInt("patches")>=1){
            inc(t,"patches",-1);
            return true;
        }
        if(p==null)return false;
        if(p.isCreative())return true;
        return Slipway.material(p,1,v->v.is(net.minecraft.tags.ItemTags.LOGS),true)
            || Slipway.material(p,4,v->v.is(net.minecraft.tags.ItemTags.PLANKS),true);
    }

    /**
     * 2.1.0 Fleet-panel gradual field repair up to 70% max HP (~1%/sec) consuming ONLY player supplies/materials:
     * Strictly requires the ship to be OUT OF COMBAT; interrupts automatically if combat resumes!
     */
    static boolean startSupplyRepair(ServerPlayer p,Keel s,List<Keel> ships){
        if(p==null || s==null || !s.own(p) || s.tag.getBoolean("wreck"))return false;
        var t=s.tag;
        if(t.getBoolean("fieldRepairing")){
            t.putBoolean("fieldRepairing",false);
            Campaign.get(s.level).setDirty();
            msg(p,"🔧 已暂停「"+s.name()+"」的物资抢修（当前耐久 "+s.percent()+"%）。");
            return true;
        }
        if(isInCombat(s,ships)){
            msg(p,"⚔ 「"+s.name()+"」正处于交战状态（或 95 格内有敌舰），脱离战斗后方可使用物资抢修！");
            return false;
        }
        int hp=t.getInt("hp"),fieldCap=fieldRepairCap(s);
        if(hp>=fieldCap && !hasDamageEffects(t)){
            msg(p,"海上物资抢修最高仅能修至 70% 结构耐久（当前 "+s.percent()+"%），请靠港船坞花费银币大修至 100%。");
            return false;
        }
        if(t.getInt("repairCharge")<=0){
            if(!consumeRepairSupply(p,s)){
                msg(p,"物资不足：抢修（至 70% 上限）需要 1 份船载维修料，或背包中 1 原木 / 4 木板。");
                return false;
            }
            t.putInt("repairCharge",15);
        }
        t.putBoolean("fieldRepairing",true);
        tickFieldRepair(s,ships,Watch.crew(s));
        Campaign.get(s.level).setDirty();
        s.level.playSound(null,p.blockPosition(),SoundEvents.WOOD_PLACE,SoundSource.BLOCKS,0.85f,1.0f);
        msg(p,"🔧 「"+s.name()+"」开始物资抢修（约每秒 +1%，上限 70%；当前 "+s.percent()+"%，进入交战将自动中断）。");
        return true;
    }

    /** Advances gradual ~1%/sec non-combat supply repair on a player ship (called once per second from Navigation.tick). */
    static boolean tickFieldRepair(Keel s,List<Keel> ships,List<CompoundTag> crew){
        var t=s.tag;
        if(!t.getBoolean("fieldRepairing") || t.getBoolean("wreck"))return false;
        var l=s.level;
        ServerPlayer owner=t.hasUUID("owner") && l.getPlayerByUUID(t.getUUID("owner")) instanceof ServerPlayer sp?sp:null;
        if(isInCombat(s,ships)){
            t.putBoolean("fieldRepairing",false);
            Campaign.get(l).setDirty();
            if(owner!=null)msg(owner,"⚔ 「"+s.name()+"」进入交战状态，物资抢修被迫中断！");
            return false;
        }
        int max=Math.max(100,t.getInt("max"));
        int hp=t.getInt("hp"),fieldCap=fieldRepairCap(s);
        if(hp>=fieldCap && !hasDamageEffects(t)){
            t.putBoolean("fieldRepairing",false);
            Campaign.get(l).setDirty();
            if(owner!=null)msg(owner,"🔧 「"+s.name()+"」物资抢修完毕（耐久 "+s.percent()+"%，已达海上抢修上限 70%）。");
            return false;
        }
        int charge=t.getInt("repairCharge");
        if(charge<=0){
            if(!consumeRepairSupply(owner,s)){
                t.putBoolean("fieldRepairing",false);
                Campaign.get(l).setDirty();
                if(owner!=null)msg(owner,"🔧 「"+s.name()+"」维修物资耗尽，物资抢修已停止（当前耐久 "+s.percent()+"%）。");
                return false;
            }
            charge=15;
        }
        double repairMult=Watch.officerBonuses(s,crew).repairMult();
        int stepHp=Math.max(1,(int)Math.round(max*0.01*repairMult));
        if(hp<fieldCap)t.putInt("hp",Math.min(fieldCap,hp+stepHp));
        if(charge%4==0){
            inc(t,"leaks",-1);inc(t,"fire",-1);inc(t,"flood",-4);inc(t,"rigDamage",-3);
            var holes=t.getList("holes",10);
            if(!holes.isEmpty())restoreHole(s,holes.remove(holes.size()-1));
        }
        t.putInt("repairCharge",charge-1);
        var pos=s.position();
        if(l.hasNearbyAlivePlayer(pos.x,pos.y,pos.z,64.0)){
            l.sendParticles(ParticleTypes.CLOUD,pos.x,pos.y+2.2,pos.z,3,1.2,0.4,1.2,0.01);
        }
        if(t.getInt("hp")>=fieldCap && !hasDamageEffects(t)){
            t.putBoolean("fieldRepairing",false);
            if(owner!=null)msg(owner,"🔧 「"+s.name()+"」物资抢修完毕（耐久 "+s.percent()+"%，已达海上抢修上限 70%）。");
        }
        Campaign.get(l).setDirty();
        return true;
    }
    private static void restoreHole(Keel s,Tag entry){
        if(!(entry instanceof CompoundTag hole))return;
        var pos=s.center.offset(BlockPos.of(hole.getLong("pos")));
        var l=s.level;
        if(l.isEmptyBlock(pos)||l.getBlockState(pos).is(Blocks.WATER))
            l.setBlock(pos,NbtUtils.readBlockState(l.holderLookup(net.minecraft.core.registries.Registries.BLOCK),hole),2);
    }
    /**
     * 2.11.15 Finds a friendly or allied harbor within 195 blocks where an entity NPC warship or merchant
     * can undergo full dockside shipyard overhaul back to 100% hull integrity.
     */
    static WorldChart.Site npcRepairPortNear(ServerLevel l,Keel s){
        if(l==null || s==null || s.tag.hasUUID("owner") || s.tag.getBoolean("wreck")
            || s.tag.getBoolean("underConstruction") || s.tag.getBoolean("landingCraft"))return null;
        var chart=WorldChart.of(l.getSeed());
        var port=chart.nearestPort(s.position().x,s.position().z,195.0);
        if(port==null || port.frontier() || Sieges.get(l).siegeAt(port)!=null)return null;
        var shipNation=s.pirate()?IslandLayout.HarborStyle.CORSAIR:s.nation();
        if(shipNation==null || shipNation==IslandLayout.HarborStyle.WILD)return null;
        var ctrl=WorldDirector.controlOf(l,chart,port);
        var realms=Realms.get(l);
        if(ctrl.isNpcOwned() && ctrl.flag()!=null){
            if(ctrl.flag()==shipNation)return port;
            var rel=realms.relation(shipNation,ctrl.flag());
            if(rel==Realms.Relation.ALLY)return port;
            if(s.tag.getInt("kind")==2 && rel==Realms.Relation.TRADE && !realms.hostileAtSea(shipNation,ctrl.flag()))return port;
            return null;
        }
        if(ctrl.kind()==WorldDirector.ControlKind.PLAYER_FIEF && ctrl.playerOwner()!=null){
            if(!WorldDirector.isShipHostileToSite(l,chart,port,s)
                && (s.tag.getInt("kind")==2 || realms.standing(ctrl.playerOwner(),shipNation)>=20)){
                return port;
            }
        }
        return null;
    }

    /**
     * 2.11.15 Gradually overhauls a moored entity NPC warship or merchant ship back to 100% HP & full stores
     * while berthed at an own or allied port (out of combat).
     */
    static boolean tickNpcPortOverhaul(Keel s,List<Keel> ships){
        if(s==null || s.tag.hasUUID("owner") || s.tag.getBoolean("wreck")
            || s.tag.getBoolean("underConstruction") || s.tag.getBoolean("landingCraft"))return false;
        var l=s.level;
        var t=s.tag;
        int max=Math.max(100,t.getInt("max"));
        int hp=t.getInt("hp");
        boolean needsWork=hp<max || hasDamageEffects(t) || t.getInt("patches")<32 || t.getInt("ammo")<120;
        if(!needsWork)return false;
        boolean docked=t.getBoolean("anchored") || t.getBoolean("guardStationed")
            || HarborDispatch.phaseOf(s)==HarborDispatch.HarborPhase.BERTHED
            || WorldTime.now(l)<t.getLong("patrolRestUntil");
        if(!docked || isInCombat(s,ships))return false;
        if(npcRepairPortNear(l,s)==null)return false;

        int stepHp=Math.max(4,(int)Math.ceil(max*0.03));
        if(hp<max)t.putInt("hp",Math.min(max,hp+stepHp));
        inc(t,"leaks",-2);inc(t,"fire",-4);inc(t,"flood",-15);inc(t,"rigDamage",-15);
        var holes=t.getList("holes",10);
        for(int k=0;k<2 && !holes.isEmpty();k++)restoreHole(s,holes.remove(holes.size()-1));
        if(t.getInt("hp")>=max && !hasDamageEffects(t)){
            if(t.getInt("patches")<32)t.putInt("patches",32);
            if(t.getInt("ammo")<120)t.putInt("ammo",120);
        }
        var pos=s.position();
        if(l.hasNearbyAlivePlayer(pos.x,pos.y,pos.z,64.0)){
            l.sendParticles(ParticleTypes.CLOUD,pos.x,pos.y+2.4,pos.z,2,1.1,0.35,1.1,0.01);
        }
        Campaign.get(l).setDirty();
        return true;
    }

    static WorldChart.Site repairPortNear(ServerLevel l,ServerPlayer p,Keel s){
        var chart=WorldChart.of(l.getSeed());
        var realms=Realms.get(l);
        var ship=s.position();
        WorldChart.Site nearest=null;
        double best=150;
        for(var port:chart.ports()){
            double distance=Math.min(Math.hypot(ship.x-port.dockX(),ship.z-port.landing()),
                Math.hypot(p.getX()-port.dockX(),p.getZ()-port.landing()));
            if(distance>best)continue;
            var owner=realms.owner(chart,port);
            if(!p.isCreative() && owner!=null && realms.playerAtWar(p.getUUID(),owner.flag()))continue;
            nearest=port;best=distance;
        }
        if(nearest==null)best=160;
        var colonies=Colonies.get(l);
        for(var port:chart.frontiers){
            var colony=colonies.colony(port.key());
            if(!colony.hasUUID("owner") || !p.getUUID().equals(colony.getUUID("owner")) || colony.getInt("builtLevel")<1)continue;
            var dock=Colonies.southPort(port);
            double distance=Math.min(Math.hypot(ship.x-dock.getX(),ship.z-dock.getZ()),
                Math.hypot(p.getX()-dock.getX(),p.getZ()-dock.getZ()));
            distance=Math.min(distance,Math.min(Math.hypot(ship.x-port.x(),ship.z-port.z()),
                Math.hypot(p.getX()-port.x(),p.getZ()-port.z())));
            if(distance<=best){nearest=port;best=distance;}
        }
        return nearest;
    }
    static int portRepairCost(ServerLevel l,UUID playerId,Keel s){
        var t=s.tag;
        int max=Math.max(1,t.getInt("max"));
        double missingPct=100.0*Math.max(0,max-t.getInt("hp"))/max;
        if(missingPct==0 && !hasDamageEffects(t))return 0;
        double price=missingPct*(1.8+t.getInt("length")*0.08)+t.getInt("leaks")*12
            +t.getList("holes",10).size()*10+t.getInt("rigDamage")*0.8;
        return Math.max(25,(int)Math.round(price*(1-Arcana.commerceBonus(l,playerId)*0.5)));
    }
    static boolean portRepair(ServerPlayer p,Keel s){
        if(!s.own(p) || s.tag.getBoolean("wreck"))return false;
        var l=s.level;
        if(repairPortNear(l,p,s)==null){msg(p,"请靠近 150 格内的非敌对港口，或 160 格内的自建领地船坞。");return false;}
        int cost=portRepairCost(l,p.getUUID(),s);
        if(cost==0){msg(p,"舰体完好，无需大修。");return false;}
        var data=Campaign.get(l);
        if(!pay(p,data.hero(p.getUUID()),cost))return false;
        var t=s.tag;
        var holes=t.getList("holes",10);
        for(int i=holes.size()-1;i>=0;i--)restoreHole(s,holes.get(i));
        t.put("holes",new ListTag());
        t.putInt("hp",t.getInt("max"));
        t.remove("fieldRepairing");
        t.putInt("leaks",0);t.putInt("fire",0);t.putInt("flood",0);t.putInt("rigDamage",0);
        data.setDirty();
        msg(p,"⚓ 已在港口船坞完成大修，舰体恢复至 100% 完好状态！");
        return true;
    }
    static void damage(Keel s,List<CompoundTag> crew){
        var t=s.tag;var l=s.level;var d=Campaign.get(l);
        if(t.getBoolean("wreck"))return;
        if(t.getInt("fire")>0){
            var q=s.position();l.sendParticles(ParticleTypes.FLAME,q.x,q.y+1,q.z,30,1,1,1,.04);
            inc(t,"hp",-3);inc(t,"fire",-1);d.setDirty();
        }
        if(t.getInt("leaks")>0){inc(t,"flood",t.getInt("leaks"));d.setDirty();}
        if(t.getInt("repair")>0 && l.getGameTime()%60==0)
            for(var hand:crew)if(hand.getInt("hp")>0 && hand.getInt("role")==4 && repair(s))Watch.learn(hand,"fix");
        if(t.getInt("hp")==0||t.getInt("flood")>=100)sink(s,crew);
    }

    static void sinkAfterBoarding(Keel ship,Keel opponent,List<CompoundTag> crew){
        if(ship.tag.getBoolean("wreck"))return;
        var level=ship.level;
        var participants=Watch.boardingWitnesses(ship,opponent);
        ship.tag.putBoolean("boardingLoot",true);
        ship.tag.putInt("hp",0);
        if(!ship.tag.getBoolean("exercise"))recordAttack(ship,ship.position(),opponent,null,"接舷");
        sink(ship,crew);
        var message=net.minecraft.network.chat.Component.literal("⚓ 「"+ship.name()+"」守军已肃清，舰船正在沉没。到海面打捞战利品！");
        for(var player:participants)player.displayClientMessage(message,true);
    }

    private static void sink(Keel s,List<CompoundTag> crew){
        var t=s.tag;var l=s.level;var d=Campaign.get(l);
        if(t.getBoolean("wreck"))return;
        t.putBoolean("wreck",true);
        t.putLong("sunk",l.getGameTime());
        d.setDirty();
        Navigation.clearBoarding(l,s);
        int overboard=t.getBoolean("landingCraft") || t.getBoolean("boardingLoot")?0:Watch.abandonShip(l,s,crew);
        if(t.getBoolean("underConstruction"))ShipConstruction.onConstructionDestroyed(l,s);
        String raidKey=t.getString("colonyRaidKey");
        if(!raidKey.isEmpty())Colonies.onRaidShipSunk(l,raidKey);
        if(!t.getBoolean("underConstruction")){
            Exchange.onShipSunk(l,s);
            Sieges.onShipSunk(l,s);
        }
        Salvage.spawnShipwreckLoot(l,s);
        if(t.hasUUID("owner")){
            var user=l.getServer().getPlayerList().getPlayer(t.getUUID("owner"));
            if(user!=null)msg(user,"⚓ "+s.name()+" 已沉没！"+(overboard>0?(overboard+" 名落水船员正在海面游向你或附近友舰！"):"幸存船员已撤离。"));
        }
        if(t.hasUUID("attacker") && !t.getBoolean("exercise") && !t.getBoolean("underConstruction")){
            var att=t.getUUID("attacker");
            if(t.hasUUID("owner") && att.equals(t.getUUID("owner")))return;
            var realms=Realms.get(l);
            var attackerFaction=realms.faction(att);
            var defenderFaction=t.hasUUID("owner")?realms.faction(t.getUUID("owner")):s.nation();
            if(attackerFaction!=null && attackerFaction==defenderFaction && !s.pirate())return;
            if(s.pirate()){
                var h=d.hero(att);inc(h,"silver",120);inc(h,"rep",5);
                if(!CorsairWay.isPirate(l,att))Campaign.addHonor(l,att,8);
                for(int i=0;i<roster(h).size();i++)inc(roster(h).getCompound(i),"xp",50);
            }
            boolean hostile=s.pirate() || defenderFaction!=null
                && (realms.playerAtWar(att,defenderFaction) || realms.hostileAtSea(attackerFaction,defenderFaction));
            Contracts.onShipSunk(l,att,hostile);
            if(hostile && t.getInt("kind")!=2 && t.getInt("kind")!=4 && !t.getBoolean("landingCraft"))
                MainQuest.onNavalVictory(l,att);
            CorsairWay.onShipSunk(l,att,s);
            var killerPlayer=l.getServer().getPlayerList().getPlayer(att);
            if(killerPlayer!=null)ShipBlueprints.onEnemyShipSunk(l,killerPlayer,s);
        }
    }
}

