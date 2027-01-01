package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class AbyssalAssault {
    private static final int INK=0x9c46ee, BLOOD=0xdf3865, PALE=0x65f0cc;
    private static final double SURFACE=IslandLayout.SEA_LEVEL+.35;

    private AbyssalAssault() {}

    private enum Rite {
        GAZE("裂海凝视", 40), MAW("葬潮涡眼", 55), RAIN("倒悬黑雨", 45);
        final String caption;
        final int warning;
        Rite(String caption,int warning){this.caption=caption;this.warning=warning;}
    }

    static void tick(ServerLevel l, Mob boss, long now) {
        if(boss.isNoAi())return;
        var state=boss.getPersistentData();
        var cast=state.getCompound("abyssalCast");
        if(!cast.isEmpty()){
            var rite=Rite.values()[Math.clamp(cast.getInt("kind"),0,Rite.values().length-1)];
            var aim=new Vec3(cast.getDouble("x"),SURFACE,cast.getDouble("z"));
            var origin=new Vec3(cast.getDouble("fromX"),SURFACE,cast.getDouble("fromZ"));
            var zones=zones(rite,origin,aim);
            long resolve=cast.getLong("resolve");
            if(now>=resolve){
                state.remove("abyssalCast");
                state.putLong("abyssalNextCast",now+(cast.getInt("phase")==3?80:110));
                // An attack interrupted by an unload may expire while nobody was there to see its warning.
                if(now-resolve<15)resolve(l,boss,rite,origin,aim,zones);
            }else if(now%10==0 && l.hasNearbyAlivePlayer(aim.x,SURFACE,aim.z,110)){
                telegraph(l,rite,origin,aim,zones);
            }
            return;
        }
        if(now%20!=0 || now<state.getLong("abyssalNextCast"))return;
        if(!l.hasNearbyAlivePlayer(boss.getX(),SURFACE,boss.getZ(),108))return;
        Vec3 aim=target(l,boss);
        if(aim==null)return;
        int phase=Math.clamp(state.getInt("bossPhase"),1,3);
        int sequence=state.getInt("abyssalSequence");
        var rite=switch(phase){
            case 1 -> Rite.GAZE;
            case 2 -> sequence%2==0?Rite.MAW:Rite.GAZE;
            default -> Rite.values()[Math.floorMod(sequence,3)];
        };
        // Commit to a point before the warning appears. A changing course can evade it.
        double scatter=rite==Rite.GAZE?6.0:rite==Rite.MAW?3.5:4.0;
        aim=new Vec3(aim.x+(l.random.nextDouble()*2-1)*scatter,SURFACE,
            aim.z+(l.random.nextDouble()*2-1)*scatter);
        Vec3 from=new Vec3(boss.getX(),SURFACE,boss.getZ());
        cast=Campaign.section(state,"abyssalCast");
        cast.putInt("kind",rite.ordinal());
        cast.putInt("phase",phase);
        cast.putLong("resolve",now+rite.warning);
        cast.putDouble("x",aim.x);
        cast.putDouble("z",aim.z);
        cast.putDouble("fromX",from.x);
        cast.putDouble("fromZ",from.z);
        state.putInt("abyssalSequence",sequence+1);
        boss.swing(net.minecraft.world.InteractionHand.MAIN_HAND,true);
        l.playSound(null,BlockPos.containing(aim),SoundEvents.SCULK_SHRIEKER_SHRIEK,SoundSource.HOSTILE,1.6f,.67f);
        l.sendParticles(ParticleTypes.SQUID_INK,from.x,SURFACE+2,from.z,24,3,2,3,.16);
        for(var player:l.players())if(player.distanceToSqr(aim.x,SURFACE,aim.z)<62*62)
            player.displayClientMessage(net.minecraft.network.chat.Component.literal("§5深渊潮主正在施展「"+rite.caption+"」"),true);
        telegraph(l,rite,from,aim,zones(rite,from,aim));
    }

    private static Vec3 target(ServerLevel l,Mob boss) {
        Vec3 target=null;
        double best=86*86;
        for(var ship:Keel.all(l)){
            var tag=ship.tag;
            if(tag.getBoolean("wreck") || tag.getBoolean("underConstruction") || tag.getBoolean("exercise")
                || tag.getInt("kind")==4 || tag.getInt("hp")<=0)continue;
            double d=ship.position().distanceToSqr(boss.position());
            if(d>=best)continue;
            best=d;
            target=ship.position();
        }
        if(target!=null)return target;
        for(var player:l.players()){
            if(!player.isAlive() || player.isSpectator() || player.isCreative() || WorldTime.inTransit(player))continue;
            double d=player.distanceToSqr(boss);
            if(d>=best)continue;
            best=d;
            target=player.position();
        }
        return target;
    }

    private static List<Vec3> zones(Rite rite, Vec3 origin,Vec3 aim) {
        if(rite==Rite.GAZE)return List.of();
        Vec3 toward=aim.subtract(origin).normalize();
        if(toward.lengthSqr()<.01)toward=new Vec3(1,0,0);
        var across=new Vec3(-toward.z,0,toward.x);
        if(rite==Rite.MAW)return List.of(aim,aim.add(across.scale(13)),aim.subtract(across.scale(13)));
        var result=new ArrayList<Vec3>();
        for(int i=-2;i<=2;i++)result.add(aim.add(across.scale(7*i)).add(toward.scale((i&1)==0?4:-4)));
        return result;
    }

    private static void telegraph(ServerLevel l,Rite rite,Vec3 from,Vec3 aim,List<Vec3> zones) {
        if(rite==Rite.GAZE){
            ArcanaVfx.beam(l,from.add(0,.4,0),aim.add(0,.4,0),INK);
            ArcanaVfx.runeCircle(l,aim,3.9,6,PALE);
            return;
        }
        for(var p:zones){
            ArcanaVfx.runeCircle(l,p,rite==Rite.MAW?4.9:3.8,rite==Rite.MAW?6:4,rite==Rite.MAW?PALE:BLOOD);
            l.sendParticles(rite==Rite.MAW?ParticleTypes.SQUID_INK:ParticleTypes.CRIMSON_SPORE,
                p.x,p.y+2,p.z,5,1.5,2,1.5,.02);
        }
    }

    private static void resolve(ServerLevel l,Mob boss,Rite rite,Vec3 from,Vec3 aim,List<Vec3> zones) {
        switch(rite){
            case GAZE -> {
                ArcanaVfx.beam(l,from.add(0,1.1,0),aim.add(0,1.1,0),PALE);
                ArcanaVfx.beam(l,from.add(0,2.4,0),aim.add(0,2.4,0),BLOOD);
                for(int i=1;i<=6;i++)ArcanaVfx.shockRing(l,from.lerp(aim,i/6.0),2.8,INK,ParticleTypes.SQUID_INK);
            }
            case MAW -> {
                for(var p:zones){
                    ArcanaVfx.vortex(l,p,5.2,9.0,INK,ParticleTypes.SQUID_INK);
                    ArcanaVfx.shockRing(l,p,6.0,PALE,ParticleTypes.SPLASH);
                }
            }
            case RAIN -> {
                for(var p:zones){
                    ArcanaVfx.beam(l,p.add(0,19,0),p,BLOOD);
                    ArcanaVfx.fallingBlades(l,p,3.8,INK,true);
                    ArcanaVfx.shockRing(l,p,4.0,BLOOD,ParticleTypes.SOUL_FIRE_FLAME);
                }
            }
        }
        l.playSound(null,BlockPos.containing(aim),SoundEvents.WARDEN_SONIC_BOOM,SoundSource.HOSTILE,1.8f,rite==Rite.RAIN?.67f:.83f);
        for(var unit:l.getEntitiesOfClass(LivingEntity.class,new AABB(from,aim).inflate(20,17,20),ent->ent.isAlive()
            && (ent instanceof Player player && !player.isCreative() && !player.isSpectator() || ent instanceof Folk))){
            double width=rite==Rite.MAW?5.2:rite==Rite.RAIN?3.8:3.0;
            if(!hits(rite,from,aim,zones,unit.position(),width))continue;
            if(unit.hurt(l.damageSources().indirectMagic(boss,boss),rite==Rite.GAZE?12f:rite==Rite.MAW?9f:15f)){
                unit.addEffect(new MobEffectInstance(rite==Rite.MAW?MobEffects.DARKNESS:MobEffects.WITHER,60));
                if(rite==Rite.MAW){
                    var p=zones.stream().min(java.util.Comparator.comparingDouble(z->z.distanceToSqr(unit.position()))).orElse(aim);
                    var pull=p.subtract(unit.position()).multiply(1,0,1).normalize();
                    unit.push(pull.x*.7,.08,pull.z*.7);
                }
            }
        }
        for(var ship:Keel.all(l)){
            var tag=ship.tag;
            if(tag.getBoolean("wreck") || tag.getBoolean("underConstruction") || tag.getBoolean("exercise"))continue;
            double reach=Math.min(5.5,tag.getInt("width")*.26);
            if(!hits(rite,from,aim,zones,ship.position(),reach+(rite==Rite.MAW?5.2:rite==Rite.RAIN?3.8:3.0)))continue;
            Campaign.inc(tag,"hp",rite==Rite.RAIN?-24:rite==Rite.MAW?-14:-18);
            if(rite==Rite.MAW)Campaign.inc(tag,"flood",3);
            tag.putLong("lastCombatTick",l.getGameTime());
            tag.putInt("seaMonsterId",boss.getId());
            tag.putLong("seaMonsterAlertUntil",l.getGameTime()+180);
            Campaign.get(l).setDirty();
        }
    }

    private static boolean hits(Rite rite,Vec3 from,Vec3 aim,List<Vec3> zones,Vec3 at,double radius) {
        if(Math.abs(at.y-SURFACE)>17)return false;
        var point=new Vec3(at.x,SURFACE,at.z);
        if(rite!=Rite.GAZE)return zones.stream().anyMatch(p->p.distanceToSqr(point)<=radius*radius);
        var delta=aim.subtract(from);
        double along=delta.lengthSqr()>0?Math.clamp(point.subtract(from).dot(delta)/delta.lengthSqr(),0,1):0;
        return from.add(delta.scale(along)).distanceToSqr(point)<=radius*radius;
    }
}
