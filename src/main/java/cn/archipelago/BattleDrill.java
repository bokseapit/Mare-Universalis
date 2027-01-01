package cn.archipelago;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Blocks;
import static cn.archipelago.OccultItems.*;

final class BattleDrill {
    private int seen=-1, ready, swapAt, thinkAt;
    private ItemStack[] kit;
    private int pressUntil, coverUntil, angleUntil, nextStep, side, turnAt, stepEnd, foeId;
    private Vec3 step,lastStride;
    void used(Folk f,ItemStack stack){
        int now=f.tickCount;
        if(stack.is(MIST_SCROLL.get()) || stack.is(TIDE_DRAUGHT.get()))coverUntil=now+24;
        else if(stack.is(AEGIS_TALISMAN.get()) || stack.is(MITHRIL_OIL.get()))pressUntil=now+32;
        else angleUntil=now+20;
        nextStep=0;
    }
    void spell(Folk f,int path,boolean secondary){
        if(path==3 || path==11 || path==0 || path==7 || path==4 && secondary)pressUntil=f.tickCount+24;
        else if((path==5 || path==10) && f.getHealth()<f.getMaxHealth()*.6)coverUntil=f.tickCount+18;
        else angleUntil=f.tickCount+24;
        nextStep=0;
    }
    int hand(Folk f){
        if(f.tickCount>=turnAt || side==0){
            side=side==0?((f.getId()&1)==0?1:-1):-side;
            turnAt=f.tickCount+26+f.getRandom().nextInt(23);
        }
        return side;
    }
    double spacing(Folk f,LivingEntity e,boolean ranged,double reach){
        int t=f.tickCount;
        double d=f.distanceTo(e);
        if(t<coverUntil)return Math.max(5,d+2);
        if(ranged){
            if(f.combatStyle==2 || f.combatStyle==4)return Math.clamp(d,9,16);
            if(f.combatStyle==1)return Math.clamp(d,5,11);
            return Math.clamp(d,7,14);
        }
        if(f.combatStyle==1)return reach*.70;
        if(t<pressUntil || e.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN))return reach*.72;
        if(t<angleUntil || f.combatStyle==2 || f.combatStyle==4)return reach*.93;
        return f.nextHit-t>8 || (e.isBlocking() && e.getViewVector(1).dot(f.position().subtract(e.position()))>0)
            ?reach+.15:(f.combatStyle==0?reach*.86:reach*.81);
    }
    // A short committed stride uses move control. Reserve path searches for pursuit and blocked lanes.
    void cancel(){step=null;lastStride=null;nextStep=0;}
    void stride(Folk f,LivingEntity e){
        if(step==null)return;
        if(e==null || !e.isAlive() || e.getId()!=foeId || f.tickCount>=stepEnd || !f.onGround()
            || f.position().distanceToSqr(step)<.13 || !ground(f.level(),BlockPos.containing(step))){
            step=null;return;
        }
        f.getMoveControl().setWantedPosition(step.x,step.y,step.z,1.04);
        f.getLookControl().setLookAt(e,42,35);
    }
    boolean maneuver(Folk f,LivingEntity e,boolean ranged,double reach,boolean blocked,Vec3 ring){
        if(f.onDeck || !f.onGround() || f.isPassenger() || ring==null && f.held){cancel();return false;}
        int aiLv=f.aiTier();
        if(aiLv==1 && !blocked && !ranged && f.getRandom().nextInt(100)<65)return false;
        int now=f.tickCount;
        if(foeId!=e.getId()){cancel();foeId=e.getId();}
        if(now<nextStep && (step!=null || ranged || f.distanceToSqr(e)<reach*reach))return step!=null;
        nextStep=now+(aiLv>=4?6:aiLv==3?8:10)+f.getRandom().nextInt(aiLv>=3?4:6);
        Vec3 here=f.position(),toward=e.position().subtract(here).multiply(1,0,1);
        double d=toward.length();
        if(d<.01 || d>36)return false;
        Vec3 forward=toward.normalize();
        int direction=hand(f);
        if(!ranged && now<angleUntil && e.isBlocking())direction=-direction;
        Vec3 across=new Vec3(-forward.z,0,forward.x).scale(direction);
        double wanted=spacing(f,e,ranged,reach);
        boolean retreat=now<coverUntil || ranged && d<6;
        double push=Math.clamp((d-wanted)*.85,-1,1);
        if(blocked)push=0;
        var near=f.level().getEntitiesOfClass(Folk.class,f.getBoundingBox().inflate(2.9,1,2.9),
            a->a!=f && a!=e && a.isAlive() && !a.onDeck);
        double best=-100;Vec3 pick=null;
        for(int i=0;i<7;i++){
            double lateral=switch(i){case 0,3->1;case 1,4->-1;default->0;};
            double radial=switch(i){case 0,1->push;case 2->Math.signum(push);case 5->-1;case 6->1;default->0;};
            if(radial==0 && lateral==0)continue;
            Vec3 delta=forward.scale(radial).add(across.scale(lateral)).normalize().scale(blocked?1.84:1.42);
            Vec3 p=here.add(delta);
            if(ring!=null && p.subtract(ring).horizontalDistanceSqr()>36)continue;
            if(!ground(f.level(),BlockPos.containing(p)) || !ground(f.level(),BlockPos.containing(here.add(delta.scale(.5)))))continue;
            if(!f.level().noCollision(f,f.getBoundingBox().expandTowards(delta)))continue;
            double gap=p.subtract(e.position()).horizontalDistance();
            if(gap<1 || retreat && gap<d-.05 || !ranged && !retreat && d>reach && gap>=d-.08)continue;
            double score=-Math.abs(gap-wanted)*1.6+(lateral>0?.65:lateral<0?.38:0);
            if(f.combatStyle==2 || f.combatStyle==4)score+=Math.abs(lateral)*(aiLv>=3?1.35:0.85);
            else if(f.combatStyle==1 && !ranged && !retreat)score-=Math.abs(lateral)*0.45;
            if(blocked)score+=Math.abs(lateral)*3;
            // Re-enter diagonally after knockback when both lanes are open.
            if(!ranged && !retreat && d>reach && d<5.45 && f.hurtTime>0 && lateral>0)score+=1.35;
            else if(!ranged && !retreat && d>reach && d<4.65 && lateral>0)score+=.85;
            if(!retreat && !blocked && lastStride!=null && lastStride.dot(delta)<-1.25)score-=1.25;
            if(now<angleUntil || e.isBlocking())score+=Math.abs(lateral);
            if(retreat)score+=gap;
            for(var a:near){
                double sq=a.distanceToSqr(p);
                if(sq<2.56)score-=(2.56-sq)*(a.getTarget()==e?4:2);
                if(sq<.85 || a.distanceToSqr(here.add(delta.scale(.55)))<.50)score-=15;
                if(a.getTarget()==e && a.drill.step!=null && a.drill.stepEnd> a.tickCount
                    && a.drill.step.distanceToSqr(p)<1.44)score-=6;
            }
            if(score>best){pick=p;best=score;}
        }
        step=pick;
        if(step!=null)lastStride=step.subtract(here);
        if(step==null)return false;
        f.getNavigation().stop();f.lastGoal=null;f.retry=0;
        stepEnd=now+9;stride(f,e);return true;
    }
    boolean ready(Folk f,LivingEntity target){
        if(target==null){seen=-1;return true;}
        if(seen!=target.getId()){
            seen=target.getId();
            int aiLv=f.aiTier();
            int delay=switch(aiLv){case 4->2;case 3->4;case 2->6;default->9;};
            ready=f.tickCount+delay+f.getRandom().nextInt(aiLv>=3?3:6);
        }
        return f.tickCount>=ready;
    }
    static boolean gun(ItemStack stack){
        return stack.getItem() instanceof Firearms.GunItem || stack.getItem() instanceof BowItem;
    }
    boolean arm(Folk f,LivingEntity enemy){
        boolean companion=f.rosterRef!=null && f.mystic;
        var main=f.getMainHandItem();
        var spare=companion?f.companionAlternate:f.getOffhandItem();
        int judgment=f.aiTier();
        if(enemy==null || judgment==1 || Tournaments.isArenaFighter(f) || f.tickCount<swapAt
            || !gun(main) && !gun(spare) || spare.isEmpty() || spare.is(Items.SHIELD))return false;
        double d=f.distanceToSqr(enemy);
        double meleeDistance=companion && judgment>=3?4.5:4;
        double rangedDistance=companion && judgment>=3?6:7;
        if(!(gun(main) && !gun(spare) && d<meleeDistance*meleeDistance
            || !gun(main) && gun(spare) && d>rangedDistance*rangedDistance && (!companion || f.clearShot(enemy))))return false;
        if(f.isUsingItem())f.stopUsingItem();
        f.setItemSlot(EquipmentSlot.MAINHAND,spare);
        if(companion)f.companionAlternate=main;
        if(!companion || f.companionUsesOffhand)f.setItemSlot(EquipmentSlot.OFFHAND,main);
        swapAt=f.tickCount+(companion && judgment==2?30:18);
        f.nextHit=Math.max(f.nextHit,f.tickCount+6);
        return true;
    }
    // Issued rations belong to this projection only. Never mix them into transferable equipment.
    void supply(Folk f,ServerLevel l,LivingEntity target){
        if(target==null || f.aiTier()==1 || f.tickCount<thinkAt || Tournaments.isArenaFighter(f)
            || f.mystic && f.rosterRef!=null
            || l.getGameTime()<f.nextConsumableTick)return;
        var r=f.getRandom();
        thinkAt=f.tickCount+16+r.nextInt(19);
        boolean mystic=f.effectiveMysticTier()>0;
        if(kit==null){
            int n=Math.clamp(1+(f.tier>=3?1:0)+(f.tier>=5?1:0)+(mystic?1:0)
                +(f.job==Folk.Job.OFFICER || f.job==Folk.Job.LORD || f.job==Folk.Job.RULER?1:0),1,4);
            kit=new ItemStack[n];
            var specialty=f.combatStyle==4 || f.job==Folk.Job.BANDIT?MIST_SCROLL
                :f.combatStyle==1?MITHRIL_OIL
                :f.combatStyle==0?AEGIS_TALISMAN
                :f.branch==2?STAR_BOMB:MITHRIL_OIL;
            for(int i=0;i<n;i++){
                var item=i==0 && r.nextBoolean()?specialty:switch(r.nextInt(7)){
                    case 0,1 -> TIDE_DRAUGHT;
                    case 2 -> mystic?SPIRIT_NEEDLE:AEGIS_TALISMAN;
                    case 3 -> MIST_SCROLL;
                    case 4 -> f.branch==2?STAR_BOMB:MITHRIL_OIL;
                    default -> specialty;
                };
                kit[i]=new ItemStack(item.get());
            }
        }
        if(r.nextInt(100)>=(f.getHealth()<f.getMaxHealth()*.45?78:38))return;
        int start=r.nextInt(kit.length);
        for(int i=0;i<kit.length;i++){
            var item=kit[(start+i)%kit.length];
            if(item.isEmpty())continue;
            if(item.is(STAR_BOMB.get()) && (f.distanceToSqr(target)<25 || !f.clearShot(target)))continue;
            if(item.is(MIST_SCROLL.get()) && f.getHealth()>f.getMaxHealth()*.6)continue;
            if(item.is(AEGIS_TALISMAN.get()) && f.getHealth()>f.getMaxHealth()*.85 && f.distanceToSqr(target)>25)continue;
            if(useByCompanion(l,f,target,item)){
                f.nextConsumableTick=l.getGameTime()+100+r.nextInt(61);
                f.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                return;
            }
        }
    }
    static boolean ground(net.minecraft.world.level.Level l,BlockPos p){
        if(!Settlements.safe(l,p) || !l.getBlockState(p.below()).isFaceSturdy(l,p.below(),net.minecraft.core.Direction.UP))return false;
        var b=l.getBlockState(p);
        return !b.is(Blocks.FIRE) && !b.is(Blocks.SOUL_FIRE) && !b.is(Blocks.SWEET_BERRY_BUSH)
            && !b.is(Blocks.POWDER_SNOW) && b.getFluidState().isEmpty();
    }
    static BlockPos flank(Folk f,LivingEntity e,boolean ranged){
        var dir=f.position().subtract(e.position()).multiply(1,0,1).normalize();
        int side=(f.mysticSeed&1)==0?1:-1;
        for(int sign:new int[]{side,-side}){
            var offset=new Vec3(-dir.z,0,dir.x).scale(sign*(ranged?3:1.5));
            var spot=BlockPos.containing((ranged?f.position():e.position().add(dir.scale(.8))).add(offset));
            var safe=Settlements.nearby(f.level(),spot,1);
            if(safe!=null && ground(f.level(),safe) && (!f.held || f.order==null || safe.distSqr(f.order)<=16))return safe;
        }
        return e.blockPosition();
    }
    static boolean detour(Folk f,BlockPos dest,double speed){
        var dir=Vec3.atCenterOf(dest).subtract(f.position()).multiply(1,0,1).normalize();
        int side=(f.mysticSeed&1)==0?1:-1;
        for(int sign:new int[]{side,-side}){
            var spot=BlockPos.containing(f.position().add(dir.scale(2)).add(-dir.z*sign*2,0,dir.x*sign*2));
            var safe=Settlements.nearby(f.level(),spot,1);
            if(safe!=null && ground(f.level(),safe) && f.getNavigation().moveTo(safe.getX()+.5,safe.getY(),safe.getZ()+.5,speed))return true;
        }
        return false;
    }
}