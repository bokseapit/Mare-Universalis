package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

final class Sparring {
    static final double R=9;
    private static final List<Sparring> matches=new ArrayList<>();
    private static final Map<UUID,Long> recentGrace=new HashMap<>();
    final ServerLevel level;
    final ServerPlayer player;
    final Folk rival;
    final Vec3 center;
    int age, lastHit=-20, nextSwing=60, nextSpell=80, lastPrepWarn=-40;
    float yours, theirs;
    String result;

    private Sparring(ServerPlayer p,Folk f){
        player=p;rival=f;level=p.serverLevel();
        center=p.position().lerp(f.position(),.5);
        yours=p.getHealth();theirs=f.getHealth();
    }
    static void install(){
        var bus=NeoForge.EVENT_BUS;
        bus.addListener(EventPriority.HIGHEST,Sparring::hit);
        bus.addListener(Sparring::tick);
        bus.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e)->{
            if(e.getEntity() instanceof ServerPlayer sp)abortFor(sp,"");
        });
        bus.addListener((net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent e)->{
            if(e.getEntity() instanceof ServerPlayer sp)abortFor(sp,"跨维度切磋已中止。");
        });
        bus.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent e)->{matches.clear();recentGrace.clear();});
    }
    static boolean recentlySparred(ServerLevel l,ServerPlayer p){
        if(l==null || p==null)return false;
        long until=recentGrace.getOrDefault(p.getUUID(),0L);
        return l.getGameTime()<until;
    }
    static boolean canSpar(Folk f){
        if(f==null || !f.isAlive())return false;
        if(f.job==Folk.Job.BANDIT || Tournaments.isHerald(f) || Tournaments.isArenaFighter(f) || AstralOrder.isSeller(f))return false;
        if(f.key.startsWith("crime:") || f.key.startsWith("landing:") || f.key.startsWith("cpunitive:")
            || f.key.startsWith("jailguard:") || f.key.startsWith("piratebrawl:")
            || f.key.startsWith(RealEstate.SHOP_STAFF_PREFIX) || f.key.startsWith("nearfish:"))return false;
        return f.job.armed() || f.mystic || WanderingMystics.isWanderer(f) || f.effectiveMysticPath()>=0;
    }
    static boolean nearRing(ServerLevel l,BlockPos pos,double radius){
        if(l==null || pos==null || matches.isEmpty())return false;
        double r2=radius*radius;
        for(var m:matches){
            if(m.level!=l)continue;
            double dx=pos.getX()+0.5-m.center.x, dz=pos.getZ()+0.5-m.center.z;
            if(dx*dx+dz*dz<=r2 && Math.abs(pos.getY()-m.center.y)<=6.0)return true;
        }
        return false;
    }
    static void offer(Bulletin view,Folk f){
        if(!canSpar(f))return;
        view.add("邀请切磋 · 原地对练","按当前生命开场，出圈中止。消耗品照常消耗。","spar "+f.getId());
    }
    static void invite(ServerPlayer p,Folk f){
        if(!canSpar(f)){
            Campaign.msg(p,"对方并非战斗人员或非凡者，无法发起切磋。");
            return;
        }
        var v=new Bulletin("与"+f.person+"切磋","以双方当前生命开场，切磋不扣真实生命。");
        offer(v,f);v.open(p);
    }
    static boolean busy(Entity e){
        if(e.level().isClientSide)return false;
        for(var m:matches)if(m.player==e || m.rival==e)return true;
        return false;
    }
    static boolean isSparPair(Entity a,Entity b){
        if(a==null || b==null || a.level().isClientSide)return false;
        for(var m:matches)if((m.player==a && m.rival==b) || (m.player==b && m.rival==a))return true;
        return false;
    }
    static void abortFor(ServerPlayer p,String reason){
        if(p==null)return;
        for(var it=matches.iterator();it.hasNext();){
            var m=it.next();
            if(m.player!=p)continue;
            m.rival.drill.cancel();
            m.rival.getNavigation().stop();
            recentGrace.put(p.getUUID(),m.level.getGameTime()+100L);
            if(!p.isRemoved() && reason!=null && !reason.isEmpty())Campaign.msg(p,reason);
            it.remove();
        }
    }
    static void abortAtSite(ServerLevel l,WorldChart.Site site,String reason){
        if(l==null || site==null || matches.isEmpty())return;
        double lim=site.radius()+36.0;
        for(var m:new ArrayList<>(matches)){
            if(m.level!=l)continue;
            if(Math.hypot(m.center.x-site.x(),m.center.z-site.z())<=lim){
                abortFor(m.player,reason);
            }
        }
    }
    boolean inside(Entity e){
        return level==e.level() && Math.abs(e.getY()-center.y)<=4.5
            && e.position().subtract(center).horizontalDistanceSqr()<=R*R;
    }
    static int start(ServerPlayer p,String[] args){
        var l=p.serverLevel();
        int targetId;
        try {
            if(args.length!=2){Campaign.msg(p,"未找到可切磋的目标。");return 0;}
            targetId=Integer.parseInt(args[1]);
        } catch (NumberFormatException ex) {
            Campaign.msg(p,"未找到可切磋的目标。");return 0;
        }
        if(!(l.getEntity(targetId) instanceof Folk f)){
            Campaign.msg(p,"未找到可切磋的目标。");return 0;
        }
        if(!canSpar(f)){
            Campaign.msg(p,"只能向卫兵、军官、领主/统治者、战团随从或非凡者发起切磋。");return 0;
        }
        if(!p.isAlive() || !f.isAlive() || p.distanceToSqr(f)>36 || !p.hasLineOfSight(f)
            || f.onDeck || f.isPassenger() || p.isPassenger() || f.isInWater() || p.isInWater()
            || p.isSpectator() || f.hostile(p) || f.getTarget()!=null
            || f.captain!=null && !p.getUUID().equals(f.captain)
            || busy(p) || busy(f)
            || Tournaments.inActiveMatch(l,p.getUUID()) || Tournaments.isWatchingBet(l,p.getUUID())
            || RealEstate.isJailed(l,p.getUUID()) || RealEstate.isWantedAt(l,p.getUUID(),f.site)
            || (f.site!=null && Sieges.get(l).siegeAt(f.site)!=null)){
            Campaign.msg(p,"请在陆地上靠近空闲且无敌意的战斗人员或非凡者。");return 0;
        }
        var m=new Sparring(p,f);
        for(var other:matches)if(other.level==l && other.center.distanceToSqr(m.center)<18*18){
            Campaign.msg(p,"此处已有切磋，请换一处空地。");return 0;
        }
        matches.add(m);f.drill.cancel();f.getNavigation().stop();
        // Immediately ask bystanders already inside the circle to clear out
        for(var near:Folk.ALL_LIVE){
            if(near==null || near==f || near.level()!=l || !near.isAlive() || near.onDeck)continue;
            if(near.position().subtract(m.center).horizontalDistanceSqr()<=132){
                if(near.getTarget()==p || near.getTarget()==f)near.setTarget(null);
                near.getNavigation().stop();
            }
        }
        Campaign.msg(p,"切磋开始，3 秒准备。离开火焰圆环即中止（圈内误触旁观者已开启保护）。");
        return 1;
    }
    static boolean move(Folk f){
        for(var m:matches){
            if(f==m.rival){
                var p=m.player;
                f.setTarget(null);
                if(!m.inside(p) || !m.inside(f) || m.result!=null || m.age<60)return true;
                f.getLookControl().setLookAt(p,40,40);
                double gap=f.distanceToSqr(p);
                boolean visible=f.hasLineOfSight(p);
                f.drill.stride(f,p);
                if(m.age%6==0){
                    if(!visible || gap>6.5){
                        f.drill.cancel();
                        f.getNavigation().moveTo(p,1.18);
                    }else if(!f.drill.maneuver(f,p,false,2.45,false,m.center) && gap>4.5){
                        f.getNavigation().moveTo(p,1.12);
                    }
                }
                if(gap<=9.0 && visible){
                    if(m.age>=m.nextSwing){
                        int recovery=Math.max(15,30-f.tier*2);
                        m.nextSwing=m.age+recovery;
                        f.nextHit=f.tickCount+recovery;
                        f.swing(net.minecraft.world.InteractionHand.MAIN_HAND,true);
                        if(Arsenal.isHeavyPolearmOrAxe(f.getMainHandItem())){
                            Arsenal.playHeavyCleaveVfx(m.level,f,p,f.getMainHandItem());
                        }
                        if(p.isBlocking()){
                            m.level.playSound(null,p.blockPosition(),net.minecraft.sounds.SoundEvents.SHIELD_BLOCK,
                                net.minecraft.sounds.SoundSource.PLAYERS,1.0f,1.0f);
                            m.level.sendParticles(ParticleTypes.CRIT,p.getX(),p.getY()+1.1,p.getZ(),8,.25,.25,.25,.12);
                        }else{
                            float dealt=Math.max(1.0f,(2+f.tier+2*f.effectiveMysticTier())*Arcana.martialDamage(f.statMar)*mitigation(p));
                            m.yours-=dealt;
                            m.sendHurtFeedback(p,f,dealt,false,0xffe6c2);
                            m.showHud(0,Math.max(1,Math.round(dealt)));
                            if(m.yours<=0)m.result="对方胜出";
                        }
                    }
                }else if(f.effectiveMysticTier()>0 && gap<=36.0 && visible && m.age>=m.nextSpell){
                    // Mystic leaders/officers weave non-lethal spar techniques at mid-range
                    m.nextSpell=m.age+68;
                    f.swing(net.minecraft.world.InteractionHand.MAIN_HAND,true);
                    int path=f.effectiveMysticPath();
                    int color=path>=0 && path<Arcana.PATHS.length?Arcana.PATHS[path].color():0x7ee8ff;
                    Vec3 look=p.position().subtract(f.position()).multiply(1,0,1).normalize();
                    if(path>=0)ArcanaVfx.signature(m.level,f.position(),look,path,false,color);
                    ArcanaVfx.beam(m.level,f.getEyePosition(),p.getEyePosition(),color);
                    ArcanaVfx.shockRing(m.level,p.position().add(0,0.4,0),2.8,color);
                    ArcanaVfx.castSound(m.level,f.blockPosition(),net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_RESONATE,
                        1.05f,net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE,1.25f);
                    if(p.isBlocking()){
                        m.level.playSound(null,p.blockPosition(),net.minecraft.sounds.SoundEvents.SHIELD_BLOCK,
                            net.minecraft.sounds.SoundSource.PLAYERS,1.0f,0.9f);
                        ArcanaVfx.impactBurst(m.level,p.getEyePosition().add(0,-0.25,0),color);
                    }else{
                        float dealt=Math.max(1.0f,(2.5f+f.effectiveMysticTier()*2.5f)*mitigation(p));
                        m.yours-=dealt;
                        m.sendHurtFeedback(p,f,dealt,true,color);
                        m.showHud(0,Math.max(1,Math.round(dealt)));
                        if(m.yours<=0)m.result="对方胜出";
                    }
                }
                return true;
            }
            if(f.onDeck || f.isPassenger() || f.level()!=m.level || Math.abs(f.getY()-m.center.y)>4)continue;
            var delta=f.position().subtract(m.center).multiply(1,0,1);
            if(delta.lengthSqr()>144)continue;
            if(f.getTarget()==m.player || f.getTarget()==m.rival)f.setTarget(null);
            if(delta.lengthSqr()>121){f.getNavigation().stop();return true;}
            if((f.tickCount+f.getId())%8==0){
                double angle=delta.lengthSqr()<0.01?0.0:Math.atan2(delta.z,delta.x);
                for(int i=0;i<12;i++){
                    double a=angle+(i%2==0?1:-1)*((i+1)/2)*Math.PI/6;
                    var edge=BlockPos.containing(m.center.add(12.5*Math.cos(a),0,12.5*Math.sin(a)));
                    for(int y:new int[]{0,1,-1,2,-2}){
                        var pos=edge.above(y);
                        if(!Settlements.safe(m.level,pos))continue;
                        var path=f.getNavigation().createPath(pos,0);
                        if(path!=null && path.canReach() && f.getNavigation().moveTo(path,1.25))return true;
                    }
                }
            }
            return true;
        }
        return false;
    }
    private static float mitigation(LivingEntity e){return 1-Math.min(20,e.getArmorValue())*.025f;}
    void feedback(LivingEntity e){
        level.sendParticles(ParticleTypes.CRIT,e.getX(),e.getY()+1,e.getZ(),10,.28,.28,.28,.08);
    }
    void sendHurtFeedback(LivingEntity victim,LivingEntity attacker,float dealt,boolean mystic,int color){
        ArcanaVfx.sendHurtAnimation(level,victim,attacker);
        Vec3 body=victim.getBoundingBox().getCenter();
        int hearts=Math.clamp((int)Math.ceil(dealt/2.0f),2,10);
        level.sendParticles(ParticleTypes.DAMAGE_INDICATOR,body.x,body.y,body.z,hearts,.24,.28,.24,.10);
        level.sendParticles(ParticleTypes.CRIT,body.x,body.y,body.z,12,.30,.30,.30,.12);
        if(mystic)ArcanaVfx.impactBurst(level,body,color);
        if(victim instanceof ServerPlayer sp){
            level.playSound(null,sp.blockPosition(),net.minecraft.sounds.SoundEvents.PLAYER_HURT,
                net.minecraft.sounds.SoundSource.PLAYERS,1.15f,0.96f);
            if(mystic){
                level.playSound(null,sp.blockPosition(),net.minecraft.sounds.SoundEvents.AMETHYST_CLUSTER_BREAK,
                    net.minecraft.sounds.SoundSource.PLAYERS,0.85f,0.85f);
            }
        }else{
            level.playSound(null,victim.blockPosition(),net.minecraft.sounds.SoundEvents.GENERIC_HURT,
                net.minecraft.sounds.SoundSource.NEUTRAL,0.95f,1.02f);
            level.playSound(null,victim.blockPosition(),
                mystic?net.minecraft.sounds.SoundEvents.AMETHYST_CLUSTER_BREAK
                    :(dealt>=6f?net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_CRIT:net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_STRONG),
                net.minecraft.sounds.SoundSource.PLAYERS,0.90f,1.02f);
        }
        if(attacker!=null){
            var push=attacker.position().subtract(victim.position());
            if(push.horizontalDistanceSqr()>0.01){
                victim.knockback(mystic?0.34:0.28,push.x,push.z);
                victim.hurtMarked=true;
            }
        }
    }
    private void showHud(int rivalDealt,int yourDealt){
        if(player.isRemoved())return;
        String yourTag=yourDealt>0?" §c(-"+yourDealt+")§r":"";
        String rivalTag=rivalDealt>0?" §e(-"+rivalDealt+")§r":"";
        player.displayClientMessage(Component.literal(age<60?"准备 · "+((79-age)/20):
            "切磋体力   你 "+(int)Math.ceil(Math.max(0,yours))+yourTag+"    "+rival.person+" "+(int)Math.ceil(Math.max(0,theirs))+rivalTag),true);
    }
    static void hit(LivingIncomingDamageEvent e){
        var victim=e.getEntity();
        Entity attacker=e.getSource().getEntity();
        if(attacker==null && e.getSource().getDirectEntity() instanceof net.minecraft.world.entity.projectile.Projectile proj){
            attacker=proj.getOwner();
        }
        for(var m:matches){
            boolean involved=victim==m.player || victim==m.rival;
            boolean playerTroop=attacker instanceof Folk af && m.player.getUUID().equals(af.captain);
            // Protect player's companion troops from interfering with sparring or clipping bystanders
            if(playerTroop && (involved || victim instanceof Folk)){
                e.setCanceled(true);
                return;
            }
            // Protect ANY bystander accidentally clipped by the sparring player or rival inside/near the ring!
            if(!involved && (attacker==m.player || attacker==m.rival)){
                e.setCanceled(true);
                if(victim instanceof Mob mob){
                    if(mob.getTarget()==m.player || mob.getTarget()==m.rival)mob.setTarget(null);
                    if(mob.getLastHurtByMob()==m.player || mob.getLastHurtByMob()==m.rival)mob.setLastHurtByMob(null);
                }
                return;
            }
            if(!involved)continue;
            if(attacker==null){
                // Non-entity DOT/fire/poison/fall during sparring: cancel so sparring stays strictly non-lethal and isn't falsely aborted
                e.setCanceled(true);
                return;
            }
            if(attacker!=m.player && attacker!=m.rival){
                m.result="外界干扰，切磋中止";
                return;
            }
            e.setCanceled(true);
            if(victim==m.rival && attacker==m.player && m.result==null){
                if(m.age<60){
                    if(m.age-m.lastPrepWarn>=20){
                        m.lastPrepWarn=m.age;
                        Campaign.msg(m.player,"切磋准备中，请等待 3 秒倒计时结束再出手！");
                    }
                }else{
                    boolean isFirearm=Firearms.firing(m.player);
                    boolean isDirectMelee=e.getSource().getDirectEntity()==m.player && !isFirearm;
                    boolean isMystic=!isDirectMelee && !isFirearm
                        && (e.getSource().is(net.minecraft.world.damagesource.DamageTypes.INDIRECT_MAGIC)
                        || e.getSource().is(net.minecraft.world.damagesource.DamageTypes.MAGIC)
                        || e.getSource().is(net.minecraft.world.damagesource.DamageTypes.FREEZE)
                        || e.getSource().is(net.minecraft.world.damagesource.DamageTypes.LIGHTNING_BOLT));
                    // Only filter ultra-fast zero-charge spam (<4 ticks); allow all real swings, multi-pellet guns, projectiles & Arcana skills!
                    if(isDirectMelee && m.age-m.lastHit<4 && e.getAmount()<2.0f)return;
                    if(isDirectMelee)m.lastHit=m.age;
                    float raw=e.getAmount();
                    if(isDirectMelee){
                        var h=Campaign.get(m.level).hero(m.player.getUUID());
                        raw*=Arcana.martialDamage(Arcana.stat(h,"martial"));
                        if(Arsenal.isHeavyPolearmOrAxe(m.player.getMainHandItem())){
                            Arsenal.playHeavyCleaveVfx(m.level,m.player,m.rival,m.player.getMainHandItem());
                        }
                    }
                    float dealt=Math.max(1.0f,raw*mitigation(m.rival));
                    m.theirs-=dealt;
                    int pPath=Arcana.activePath(m.level,m.player.getUUID());
                    int color=pPath>=0 && pPath<Arcana.PATHS.length?Arcana.PATHS[pPath].color():0x7ee8ff;
                    m.sendHurtFeedback(m.rival,m.player,dealt,isMystic,color);
                    m.showHud(Math.max(1,Math.round(dealt)),0);
                    if(m.theirs<=0)m.result="你赢得了切磋";
                }
            }
            return;
        }
    }
    static void tick(LevelTickEvent.Post e){
        if(!(e.getLevel() instanceof ServerLevel l))return;
        for(var it=matches.iterator();it.hasNext();){
            var m=it.next();
            if(m.level!=l)continue;
            var p=m.player;var f=m.rival;
            if(!p.isAlive() || !f.isAlive() || p.isRemoved() || f.isRemoved() || p.isSpectator()
                || !m.inside(p) || !m.inside(f) || ++m.age>2400)m.result="切磋中止";
            if(m.result!=null){
                f.drill.cancel();f.getNavigation().stop();
                recentGrace.put(p.getUUID(),l.getGameTime()+100L);
                if(!p.isRemoved())Campaign.msg(p,m.result+"，双方无奖惩。");
                it.remove();continue;
            }
            if(m.age%5!=0)continue;
            for(int i=0;i<72;i++){
                double a=i*Math.PI/36;
                l.sendParticles(ParticleTypes.FLAME,m.center.x+R*Math.cos(a),m.center.y+.12,
                    m.center.z+R*Math.sin(a),1,0,0,0,0);
            }
            m.showHud(0,0);
        }
    }
}