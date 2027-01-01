package cn.archipelago;

import java.util.*;
import java.util.function.ToDoubleFunction;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.shapes.CollisionContext;
import static cn.archipelago.Campaign.*;

// Ship duty and land formation are mutually exclusive projections of the same roster.
final class Watch {
    static final String[] JOB={"舰长","航海长","水手","炮术长","修船长","陆战兵","瞭望员","军医"};
    private static final int[] CREW_BRANCH={2,0,1,2,2};
    private static final int[] MERCHANT_CREW_BRANCH={2,2,2,0,2,1};
    private static final int[] DECK_DUTIES={3,2,5,3,2,6};
    private static final ResourceLocation BOARDING_COMMAND=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"boarding_command");
    // Lightweight active deck-crew registry avoids scanning all world entities every tick
    private static final Set<Folk> DECK_CREW=Collections.newSetFromMap(new WeakHashMap<>());
    private record FiringCache(int foeId,long untilTick,List<BlockPos> tiles){}
    private static final Map<ServerLevel,Map<Integer,FiringCache>> FIRING_CACHE=new WeakHashMap<>();

    private static boolean distantDeckCrew(ServerLevel level,Keel ship,Folk crew){
        if(ship.tag.getInt("boarding")!=0)return false;
        for(var player:level.players())if(crew.distanceToSqr(player)<=64*64)return false;
        return true;
    }

    static List<CompoundTag> crew(Keel ship){
        if(ship.tickCrew!=null)return ship.tickCrew;
        var result=new ArrayList<CompoundTag>();var t=ship.tag;
        var data=Campaign.get(ship.level);
        if(t.hasUUID("owner")){
            var list=roster(data.hero(t.getUUID("owner")));
            for(int i=0;i<list.size();i++){
                var s=list.getCompound(i);if(s.getInt("ship")==ship.id)result.add(s);
            }
        }else {
            if(!t.contains("hands")){
                var hands=new ListTag();t.put("hands",hands);
                var fallback=ship.pirate()?IslandLayout.HarborStyle.CORSAIR:t.getInt("kind")==2?IslandLayout.HarborStyle.NEUTRAL:IslandLayout.HarborStyle.NORTHERN;
                var style=t.contains("nation")?IslandLayout.HarborStyle.CODEC.byName(t.getString("nation"),fallback):fallback;
                // 2.15.20 Aligned crew sizes (Plan A+B): small 5, medium 8-11, merchant 6-9, cruiser 16-21, flagship 26-32
                int len=t.getInt("length"),guns=t.getLongArray("guns").length;
                boolean flag=t.getBoolean("flagship") || len>=60;
                int desired=flag?(24+Math.min(8,guns/4))
                    :len>=42?(15+Math.min(6,guns/4))
                    :t.getInt("kind")==2?(6+Math.min(3,len/12))
                    :len>=24?(7+Math.min(4,guns/3))
                    :5;
                if(ship.pirate() && !flag)desired=Math.min(desired+2,20);
                int n=Math.min(t.getInt("cap"),Math.max(3,desired));
                int kind=t.getInt("kind");
                long shipSeed=SeaTerrain.mix(ship.level.getSeed()^0x6a09e667f3bcc908L,ship.id*37+kind,len);
                int mysticQuota=rollShipMysticCount(style,kind,len,flag,n,shipSeed);
                // 2.0.0 Project exact numerical-world Mystics bound to this fleet/ship slot instead of random generation!
                String fid=t.getString("fleetId");
                int shipSlot=Math.max(0,t.getInt("fleetSlot"));
                String cmdrId=t.getString("commanderId");
                Polity.Officer seaCmdr=!cmdrId.isEmpty() && kind!=4 ? Polity.get(ship.level).officer(cmdrId) : null;
                if(seaCmdr!=null && (seaCmdr.status!=Polity.OfficerStatus.AT_SEA || seaCmdr.injuredUntil>0L))seaCmdr=null;
                var boundMystics=!fid.isEmpty() && kind!=4
                    ? Polity.get(ship.level).shipMystics(style,fid,shipSlot,Math.max(1,mysticQuota))
                    : List.<Polity.MysticEntry>of();
                int mysticCursor=0;
                for(int i=0;i<n;i++){
                    long handSeed=ship.id*712L+i;
                    int branch=kind==2?MERCHANT_CREW_BRANCH[i%MERCHANT_CREW_BRANCH.length]:CREW_BRANCH[i%CREW_BRANCH.length];
                    var s=Troops.create(style,flag?4:3,branch,handSeed);
                    if(i==0 && seaCmdr!=null){
                        s.putString("name",seaCmdr.name);
                        s.putString("officerId",seaCmdr.id);
                        s.putString("officerTitle",seaCmdr.title);
                        int cTier=seaCmdr.office==Polity.Office.RULER?6:5;
                        s.putInt("tier",cTier);
                        if(seaCmdr.mysticPath>=0 && seaCmdr.mysticTier>0){
                            s.putBoolean("mystic",true);
                            s.putInt("path",seaCmdr.mysticPath);
                            s.putInt("mysticTier",Math.clamp(seaCmdr.mysticTier,1,3));
                        }
                        s.putInt("st_leadership",Math.clamp(seaCmdr.command/10,5,10));
                        s.putInt("st_seamanship",Math.clamp(seaCmdr.command/11+1,5,10));
                        s.putInt("st_martial",Math.clamp(seaCmdr.command/10,5,10));
                        s.putInt("st_commerce",Math.clamp(seaCmdr.stewardship/12,3,9));
                    }else if(mysticCursor<boundMystics.size()){
                        var bm=boundMystics.get(mysticCursor++);
                        s.putBoolean("mystic",true);
                        s.putString("name",bm.name);
                        s.putString("polityMysticId",bm.id);
                        s.putInt("path",bm.path);
                        s.putInt("mysticTier",bm.mysticTier);
                        s.putInt("tier",Math.max(s.getInt("tier"),bm.mysticTier>=2?5:4));
                        s.putInt("st_leadership",bm.leadership);
                        s.putInt("st_seamanship",bm.seamanship);
                        s.putInt("st_martial",bm.martial);
                        s.putInt("st_commerce",bm.commerce);
                    }else if(i<mysticQuota && boundMystics.isEmpty()){
                        long mSeed=SeaTerrain.mix(shipSeed,i*131+17,style.ordinal());
                        int mTier=flag?(i==0?3:2):(len>=42 && i==0 && Math.floorMod(mSeed,100)<55 ? 2 : 1);
                        int pathIdx=Arcana.orthodoxPathFor(style,mSeed);
                        s.putBoolean("mystic",true);
                        s.putInt("path",pathIdx);
                        s.putInt("mysticTier",mTier);
                        s.putInt("tier",Math.max(s.getInt("tier"),mTier>=2?5:4));
                        Arcana.initUnitStats(s,new Random(mSeed),style,true);
                    }
                    hands.add(s);result.add(s);
                }
                t.putBoolean("historical_hands",true);
                arrange(ship,result);data.setDirty();
            }else {
                var list=t.getList("hands",10);
                boolean migrate=!t.getBoolean("historical_hands");
                for(int i=0;i<list.size();i++){
                    var hand=list.getCompound(i);
                    if(migrate){
                        hand.putInt("line",CREW_BRANCH[i%CREW_BRANCH.length]);
                        hand.putString("name",Folk.identity(Troops.style(hand),hand.getLong("id")));
                    }
                    result.add(hand);
                }
                if(migrate){
                    t.putBoolean("historical_hands",true);
                    data.setDirty();
                }
            }
        }
        return ship.tickCrew=result;
    }
    private static int rollShipMysticCount(IslandLayout.HarborStyle style,int kind,int len,boolean flag,int crewSize,long seed){
        if(kind==4 || crewSize<=0)return 0; // peaceful coastal fishing boats carry no battle mystics
        if(style==IslandLayout.HarborStyle.ASTRAL){
            return Math.min(crewSize,flag?4:len>=24?3:2);
        }
        int roll=Math.floorMod((int)seed,100);
        int extraRoll=Math.floorMod((int)(seed>>>11),100);
        if(flag){
            return Math.min(crewSize,2+(extraRoll<45?1:0)); // 2..3 Mystics on every flagship
        }
        if(len>=42){
            return roll<85 ? Math.min(crewSize,1+(extraRoll<35?1:0)) : 0; // 1..2 Mystics on 85% of cruisers
        }
        if(len>=24){
            int chance=kind==2?25:58;
            return roll<chance ? 1 : 0;
        }
        int smallChance=kind==2?18:32;
        return roll<smallChance ? 1 : 0;
    }

    static void arrange(Keel ship,List<CompoundTag> crew){
        int n=ship.tag.getLongArray("guns").length;
        int g=0;int i=0;
        for(var s:crew)if(!s.getBoolean("locked")){
            int k=i++;
            int role=k==0?0:k==1&&n>0?3:k==2?1:k==3?2:k==4?4:g<n?3:k==n+4?6:k==n+5?7:5;
            s.putInt("role",role);if(role==3)g++;
        }
    }
    static int ratedCrew(Keel ship){
        int length=ship.tag.getInt("length");
        boolean flag=ship.tag.getBoolean("flagship") || length>=60;
        int rated=flag?20:length>=42?14:length>=30?9:length>=22?5:3;
        return Math.min(rated,Math.max(1,ship.tag.getInt("cap")));
    }
    static int aliveCrew(List<CompoundTag> crew){
        int alive=0;
        for(var unit:crew)if(unit.getInt("hp")>0)alive++;
        return alive;
    }
    /** 2.14.2-2.14.3 Promotes highest-HP surviving crewman to Acting Captain (role=0) & ensures NPC ships with cannons keep a gunner! */
    static boolean ensureOfficerAlive(Keel ship,List<CompoundTag> crew){
        if(ship==null || crew==null || crew.isEmpty())return false;
        boolean changed=false;
        if(count(crew,0)+count(crew,1)==0){
            CompoundTag best=null;
            for(var unit:crew){
                if(unit.getInt("hp")<=0)continue;
                if(ship.tag.hasUUID("owner") && unit.getBoolean("locked"))continue;
                if(best==null || unit.getInt("hp")>best.getInt("hp"))best=unit;
            }
            if(best==null)return false;
            best.putInt("role",0);
            changed=true;
        }
        // On armed NPC ships, if all gunners died during boarding, reassign an extra surviving non-captain sailor to gunner (role=3)
        if(!ship.tag.hasUUID("owner") && ship.tag.getLongArray("guns").length>0 && count(crew,3)==0){
            CompoundTag spare=null;
            for(var unit:crew){
                if(unit.getInt("hp")<=0 || unit.getInt("role")==0)continue;
                if(spare==null || unit.getInt("hp")>spare.getInt("hp"))spare=unit;
            }
            if(spare!=null){
                spare.putInt("role",3);
                changed=true;
            }
        }
        if(changed)Campaign.get(ship.level).setDirty();
        return true;
    }
    static double crewEfficiency(Keel ship,List<CompoundTag> crew){
        if(!ship.tag.hasUUID("owner"))return 1.0;
        return Math.clamp(0.55+0.45*aliveCrew(crew)/ratedCrew(ship),0.55,1.0);
    }
    record OfficerBonus(double speedMult,double turnMult,double reloadMult,double repairMult,double boardMult,double healBonus){}
    static OfficerBonus officerBonuses(Keel ship,List<CompoundTag> crew){
        double captain=0,navigator=0,gunner=0,shipwright=0,medic=0;
        if(ship.tag.getString("mode").equals("helm") && ship.tag.hasUUID("owner")
            && ship.level.getPlayerByUUID(ship.tag.getUUID("owner")) instanceof ServerPlayer pilot && pilot.isAlive()){
            var profile=Campaign.get(ship.level).hero(pilot.getUUID());
            int rank=Arcana.highestRank(profile);
            double specialty=rank>0?1.05:1.0;
            captain=Arcana.stat(profile,"leadership")*specialty;
            navigator=Arcana.stat(profile,"seamanship")*specialty;
            shipwright=Arcana.stat(profile,"commerce")*specialty;
            medic=(Arcana.stat(profile,"commerce")+(rank>0?rank*2:0))*specialty;
        }
        for(var unit:crew){
            if(unit.getInt("hp")<=0)continue;
            double specialty=unit.getBoolean("mystic")?1.05:1.0;
            switch(unit.getInt("role")){
                case 0->captain=Math.max(captain,Arcana.unitStat(unit,"leadership")*specialty);
                case 1->navigator=Math.max(navigator,Arcana.unitStat(unit,"seamanship")*specialty);
                case 3->gunner=Math.max(gunner,gunneryScore(unit)*0.5*specialty);
                case 4->shipwright=Math.max(shipwright,Arcana.unitStat(unit,"commerce")*specialty);
                case 7->medic=Math.max(medic,(Arcana.unitStat(unit,"commerce")
                    +(unit.getBoolean("mystic")?unit.getInt("mysticTier")*2:0))*specialty);
            }
        }
        return new OfficerBonus(1+captain*0.015+navigator*0.025,1+navigator*0.03,
            Math.max(0.72,1-gunner*0.026),1+shipwright*0.05,1+captain*0.04,medic*0.15);
    }
    private static int gunneryScore(CompoundTag unit){
        return Arcana.unitStat(unit,"seamanship")+Arcana.unitStat(unit,"martial");
    }
    static int optimize(ServerPlayer p,Keel ship){
        if(!ship.own(p)||ship.tag.getBoolean("wreck"))return 0;
        var data=Campaign.get(ship.level);
        var aboard=crew(ship);
        var available=new ArrayList<CompoundTag>();
        for(var unit:aboard)if(unit.getInt("hp")>0)available.add(unit);
        int needed=Math.min(ratedCrew(ship)-available.size(),ship.tag.getInt("cap")-aboard.size());
        int joined=0;
        if(needed>0 && near(ship,p)){
            var roster=roster(data.hero(p.getUUID()));
            for(int i=0;i<roster.size() && joined<needed;i++){
                var unit=roster.getCompound(i);
                if(unit.getInt("ship")!=0 || unit.getInt("hp")<=0)continue;
                String order=unit.getString("order");
                if((order.equals("hold")||order.equals("move")||order.equals("retreat"))
                    && !BlockPos.of(unit.getLong("pos")).closerToCenterThan(ship.position(),ship.tag.getInt("length")*.55+14))continue;
                unit.putInt("ship",ship.id);
                available.add(unit);joined++;
            }
        }
        int optimized=available.size();
        assignBest(available,0,u->Arcana.unitStat(u,"leadership")+(u.getBoolean("mystic")?3:0));
        assignBest(available,1,u->Arcana.unitStat(u,"seamanship"));
        assignBest(available,3,Watch::gunneryScore);
        assignBest(available,4,u->Arcana.unitStat(u,"commerce"));
        if(available.size()>=2)assignBest(available,7,u->Arcana.unitStat(u,"commerce")+(u.getBoolean("mystic")?4:0));
        for(int i=0;i<available.size();i++)setDuty(available.get(i),DECK_DUTIES[i%DECK_DUTIES.length]);
        ship.tickCrew=null;
        if(optimized>0)data.setDirty();
        msg(p,optimized==0?"舰上暂无可配置的健康船员。":
            "已优化「"+ship.name()+"」的 "+optimized+" 名船员"+(joined>0?"，其中 "+joined+" 人从陆地调入":"")+"。");
        return optimized;
    }
    private static void assignBest(List<CompoundTag> pool,int role,ToDoubleFunction<CompoundTag> score){
        if(pool.isEmpty())return;
        int best=0;
        for(int i=1;i<pool.size();i++)if(score.applyAsDouble(pool.get(i))>score.applyAsDouble(pool.get(best)))best=i;
        setDuty(pool.remove(best),role);
    }
    private static void setDuty(CompoundTag unit,int role){
        unit.putInt("role",role);
        unit.putBoolean("locked",true);
    }
    static boolean near(Keel ship,ServerPlayer p){
        if(ship==null||!ship.own(p))return false;
        return ship.position().distanceTo(p.position())<ship.tag.getInt("length")*.55+14;
    }
    static void disembark(CompoundTag s){
        s.remove("ship");s.putString("order","follow");s.remove("locked");
    }
    static void rosterMenu(ServerPlayer p,Keel ship){
        var h=Campaign.get(p.serverLevel()).hero(p.getUUID());var list=roster(h);int id=ship.id;
        var crew=crew(ship);
        int escorts=WanderingMystics.embarkedEscorts(p,ship);
        var b=new Bulletin(ship.name()+" · 船员 "+crew.size()+"/"+ship.tag.getInt("cap"),
            "临时护卫 "+escorts+" 名 · ◆ 已锁岗位");
        Campaign.attachPage(b,p,1,"nav open "+id);
        b.addRow("整队登船","附近队员与临时护卫","nav board "+id,0xff70e2cc,-1,"",true)
            .addRow("整队下船","安全码头或岸边集合","nav unload "+id,0xff70e2cc,-1,"",true)
            .add("自动配置军官与船员","","nav optimize "+id+" crew")
            .add("重排岗位","重置当前岗位","nav auto "+id);
        for(int i=0;i<list.size();i++){
            var s=list.getCompound(i);String key=id+" "+s.getLong("id");
            if(s.getInt("ship")==id){
                b.add(s.getString("name")+"    "+JOB[s.getInt("role")]+(s.getBoolean("locked")?"  ◆":""),
                    "生命 "+s.getInt("hp")+"% · 点击安排岗位或单独下船","nav posts "+key);
            }else if(s.getInt("ship")==0)b.add("登船  "+s.getString("name"),Troops.title(s),"nav on "+key);
        }
        b.open(p);
    }
    private static void posts(ServerPlayer p,Keel ship,CompoundTag person){
        long unit=person.getLong("id");
        var view=new Bulletin("安排岗位 · "+person.getString("name"),ship.name());
        for(int i=0;i<JOB.length;i++){
            view.add(JOB[i]+(person.getInt("role")==i?" · 当前":""),"", "nav duty "+ship.id+" "+unit+" "+i);
        }
        Campaign.attachPage(view,p,1,"nav crew "+ship.id);
        view.add("让此船员下船","需有安全落脚点","nav off "+ship.id+" "+unit);
        view.open(p);
    }

    static void assign(ServerPlayer p,Keel ship,String[] a){
        if(!near(ship,p)){msg(p,"请靠近自己的舰船。");return;}
        var data=Campaign.get(p.serverLevel());
        var list=roster(data.hero(p.getUUID()));
        String action=a[1];
        boolean boarding=action.equals("on") || action.equals("board");
        boolean unloading=action.equals("off") || action.equals("unload");
        BlockPos landing=null;
        if(unloading){
            landing=FollowerTravel.landing(ship,p);
            if(landing==null){msg(p,"请先停稳并落锚，确认船边有安全的码头或岸边落脚点。");return;}
        }else if(boarding){
            if(!FollowerTravel.moored(ship)){msg(p,"请先停稳并落锚后再安排登船。");return;}
            landing=FollowerTravel.landing(ship,p);
        }
        int slots=ship.tag.getInt("cap")-crew(ship).size();
        Long selected=a.length>3?Long.parseLong(a[3]):null;
        var occupied=new HashSet<BlockPos>();
        occupied.add(p.blockPosition());
        var units=new HashMap<String,Folk>();
        if(boarding || unloading){
            for(var folk:Folk.ALL_LIVE){
                if(folk.level()==ship.level && folk.isAlive() && !folk.isRemoved() && p.getUUID().equals(folk.captain))
                    units.put(folk.key,folk);
            }
        }
        int transferred=0;
        if(action.equals("board") && landing!=null)transferred+=WanderingMystics.transferEscorts(p,ship,true,landing,occupied);
        if(action.equals("unload"))transferred+=WanderingMystics.transferEscorts(p,ship,false,landing,occupied);
        for(int i=0;i<list.size();i++){
            var unit=list.getCompound(i);
            long id=unit.getLong("id");
            if(selected!=null && id!=selected)continue;
            var folk=units.get("u:"+id);
            if(folk!=null && Sparring.busy(folk))continue;
            if(unit.getInt("ship")==ship.id){
                switch(action){
                    case "posts"->{posts(p,ship,unit);return;}
                    case "role"->setDuty(unit,(unit.getInt("role")+1)%JOB.length);
                    case "duty"->{
                        if(a.length<5)return;
                        int duty=Integer.parseInt(a[4]);
                        if(duty<0 || duty>=JOB.length)return;
                        setDuty(unit,duty);
                    }
                    case "auto"->unit.remove("locked");
                    case "off","unload"->{
                        var tile=FollowerTravel.nextLanding(ship,p,landing,occupied);
                        if(tile==null)continue;
                        disembark(unit);
                        FollowerTravel.markAshore(unit,tile);
                        if(folk!=null)landFollower(folk,tile);
                        transferred++;
                    }
                }
            }else if(boarding && unit.getInt("ship")==0 && unit.getInt("hp")>0 && slots>0){
                String order=unit.getString("order");
                boolean ashoreUnit=folk!=null || unit.contains("disembarkedAt")
                    || ((order.equals("hold") || order.equals("move") || order.equals("retreat")) && unit.contains("pos"));
                if(ashoreUnit && landing==null)continue;
                if(folk!=null && (!FollowerTravel.withinBoardingRange(ship,folk.position())
                        || folk.isInWater() || folk.onDeck || folk.getTarget()!=null))continue;
                if(folk==null && unit.contains("disembarkedAt") && !FollowerTravel.withinBoardingRange(ship,
                        Vec3.atBottomCenterOf(BlockPos.of(unit.getLong("disembarkedAt")))))continue;
                if(folk==null && (order.equals("hold") || order.equals("move") || order.equals("retreat"))
                        && unit.contains("pos") && !FollowerTravel.withinBoardingRange(ship,
                            Vec3.atBottomCenterOf(BlockPos.of(unit.getLong("pos")))))continue;
                FollowerTravel.clearRide(unit);
                unit.remove("disembarkedAt");
                unit.putInt("ship",ship.id);
                slots--;
                transferred++;
            }
        }
        ship.tickCrew=null;
        if(boarding || unloading || action.equals("auto") || action.equals("role") || action.equals("duty")){
            arrange(ship,crew(ship));
            data.setDirty();
        }
        if(boarding){
            if(transferred==0 && landing==null)msg(p,"请先停稳并落锚，确认船边有安全的码头或岸边落脚点。");
            else msg(p,"已安排 "+transferred+" 人登船。请留意船上空位与码头旁的队员。");
        }
        if(unloading)msg(p,"已有 "+transferred+" 人在岸边集合。没有安全站位的队员会留在船上。");
        rosterMenu(p,ship);
    }

    static int count(List<CompoundTag> crew,int job){
        int n=0;for(var s:crew)if(s.getInt("role")==job && s.getInt("hp")>0)n++;return n;
    }
    static void learn(CompoundTag s,String skill){s.putInt(skill,Math.min(100,s.getInt(skill)+1));}
    /** True if a deck tile has at least one walkable/climbable neighbor so a stationed soldier is never boxed in. */
    private static boolean hasDeckExit(Keel ship,BlockPos tile){
        for(var d:Direction.Plane.HORIZONTAL){
            var nxt=tile.relative(d);
            if(passage(ship,nxt))return true;
            if(ship.get(tile.above(2)).isAir() && passage(ship,nxt.above()))return true;
            if(ship.get(nxt.above()).isAir() && passage(ship,nxt.below()))return true;
        }
        return false;
    }

    static boolean openAir(net.minecraft.world.level.block.state.BlockState s){
        return s.isAir() || s.is(net.minecraft.tags.BlockTags.WOOL_CARPETS)
            || s.is(Rig.STAY.get()) || s.is(Rig.SPLICE.get()) || s.is(Rig.KNOT.get())
            || s.is(Rig.COIL.get()) || s.is(Rig.BELL.get()) || s.is(Rig.BATTEN.get());
    }

    static BlockPos station(Keel ship,BlockPos target,Set<Long> used){
        var floor=ship.level;
        var block=ship.get(target);
        var inboard=block.is(Rig.GUN.get())?block.getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING).getOpposite():null;
        BlockPos fallback=null;
        for(int i=0;i<5;i++){
            Direction d=i==0?inboard:Direction.from2DDataValue(i-1);
            if(d==null||inboard!=null&&d==inboard.getOpposite())continue;
            var at=target.relative(d);
            if(!used.contains(at.asLong())&&openAir(ship.get(at))&&openAir(ship.get(at.above()))&&
                ship.get(at.below()).isFaceSturdy(floor,ship.center.offset(at.below()),Direction.UP)){
                if(hasDeckExit(ship,at))return at;
                if(fallback==null)fallback=at;
            }
        }
        return fallback;
    }

    static BlockPos passengerTile(Keel ship,Vec3 near,Vec3 from,ServerPlayer owner){
        var used=new HashSet<BlockPos>();
        for(var folk:DECK_CREW){
            if(folk.deckShip!=null && folk.deckShip.level==ship.level && folk.deckShip.id==ship.id && folk.isAlive()){
                if(folk.deckStation!=null)used.add(folk.deckStation);
                if(folk.deckLocal!=null)used.add(BlockPos.containing(folk.deckLocal));
            }
        }
        BlockPos best=null;
        double bestDistance=Double.POSITIVE_INFINITY;
        for(long key:ship.tag.getLongArray("deck")){
            var tile=BlockPos.of(key);
            if(tile.distSqr(BlockPos.ZERO)<=2 || used.contains(tile))continue;
            var pos=feet(ship,Vec3.atCenterOf(tile));
            double distance=pos.distanceToSqr(from==null?near:from);
            if(distance>=bestDistance || pos.distanceToSqr(owner.position())<1 || from!=null && distance>76)continue;
            if(validDeck(ship,tile) && (from==null || FollowerTravel.usableTransfer(ship,from,pos,owner))){
                best=tile;
                bestDistance=distance;
            }
        }
        return best;
    }

    static void boardFollower(Folk folk,Keel ship,BlockPos tile){
        folk.resetMovement();
        folk.setTarget(null);
        folk.order=null;
        folk.castaway=false;
        folk.onDeck=true;
        folk.deckShip=ship;
        folk.deckStation=tile;
        folk.deckLocal=Vec3.atCenterOf(tile);
        folk.deckFreeRoam=false;
        folk.deckSteps.clear();
        folk.setNoGravity(true);
        folk.setNoAi(true);
        folk.noPhysics=false;
        folk.setSwimming(false);
        folk.setDeltaMovement(Vec3.ZERO);
        folk.setPos(feet(ship,folk.deckLocal));
        folk.syncDeckState(false);
        DECK_CREW.add(folk);
    }

    static void releaseFollower(Folk folk){
        DECK_CREW.remove(folk);
        folk.onDeck=false;
        folk.deckShip=null;
        folk.deckStation=null;
        folk.deckLocal=null;
        folk.deckSteps.clear();
        folk.atSea=null;
        folk.boardTargetShip=null;
        folk.boardRoute.clear();
        folk.setNoGravity(false);
        folk.setNoAi(false);
        folk.resetMovement();
        folk.setDeltaMovement(Vec3.ZERO);
        folk.syncDeckState(false);
    }

    static void landFollower(Folk folk,BlockPos tile){
        releaseFollower(folk);
        var feet=Vec3.atBottomCenterOf(tile);
        folk.teleportTo(feet.x,feet.y,feet.z);
    }

    static boolean validDeck(Keel ship,BlockPos pos){
        return openAir(ship.get(pos)) && openAir(ship.get(pos.above()))
            && ship.get(pos.below()).isFaceSturdy(ship.level,ship.center.offset(pos.below()),Direction.UP);
    }

    /** Picks a nearby connected walkable deck tile for natural off-duty strolling. */
    private static BlockPos pickRoamGoal(Keel ship,Vec3 cur,net.minecraft.util.RandomSource rng){
        long[] deck=ship.tag.getLongArray("deck");
        if(deck.length==0)return null;
        int cy=(int)Math.floor(cur.y);
        for(int tries=0;tries<12;tries++){
            var cand=BlockPos.of(deck[rng.nextInt(deck.length)]);
            if(Math.abs(cand.getY()-cy)>1)continue;
            double dx=cand.getX()+0.5-cur.x,dz=cand.getZ()+0.5-cur.z;
            double d2=dx*dx+dz*dz;
            if(d2<4.0 || d2>121.0)continue;
            if(!validDeck(ship,cand))continue;
            return cand; // Full path checked before taking the first step.
        }
        return null;
    }

    private static boolean armedRanged(Folk f){
        return BattleDrill.gun(f.getMainHandItem());
    }

    private static boolean rangedStation(Folk f){
        int path=f.effectiveMysticPath();
        return armedRanged(f) || BattleDrill.gun(f.getOffhandItem()) || path==5 || path==9 || path==10;
    }

    static void recallBoarders(ServerLevel level,int home){
        for(var f:DECK_CREW)if(f.level()==level && f.deckShip!=null && f.deckShip.id==home
            && f.boardTargetShip!=null && f.isAlive())recall(f);
    }

    private static void recall(Folk f){
        f.boardTargetShip=null;
        f.boardStart=f.boardLanding=f.boardGoal=null;
        f.boardProgress=0;
        f.boardLocal=null;
        f.boardRoute.clear();
        f.deckSteps.clear();f.deckPathGoal=null;
        f.deckWalkGoal=null;
        f.setTarget(null);
        var home=f.deckShip;
        var tile=f.homeStation!=null?f.homeStation:f.deckStation;
        f.homeStation=null;
        if(!home.body.isRemoved() && !home.tag.getBoolean("wreck")){
            if(tile==null || !validDeck(home,tile))tile=station(home,tile==null?BlockPos.ZERO:tile,Set.of());
            if(tile!=null){
                f.deckStation=tile;
                f.deckLocal=Vec3.atCenterOf(tile);
                f.setPos(feet(home,f.deckLocal));
                f.setDeltaMovement(Vec3.ZERO);
            }
        }
        f.syncDeckState(false);
    }

    // Use deck cells for horizontal movement. Where decks are split by a raised
    // companionway, approach the closest reachable tile before climbing.
    private static boolean rung(Keel ship,BlockPos p){
        return ship.get(p).is(net.minecraft.tags.BlockTags.CLIMBABLE);
    }
    // A stair supports traversal but isn't a flat fighting station. Allow a ladder's top exit too.
    private static boolean passage(Keel ship,BlockPos p){
        if(!openAir(ship.get(p)) && !rung(ship,p))return false;
        if(!openAir(ship.get(p.above())) && !rung(ship,p.above()))return false;
        var below=ship.get(p.below());
        return rung(ship,p) || rung(ship,p.below()) || below.is(net.minecraft.tags.BlockTags.STAIRS)
            || below.isFaceSturdy(ship.level,ship.center.offset(p.below()),Direction.UP);
    }
    private static void expandDeck(Keel ship,BlockPos p,Map<BlockPos,BlockPos> parents,ArrayDeque<BlockPos> queue){
        if(rung(ship,p) || rung(ship,p.below())){
            for(int dy:new int[]{1,-1}){
                var q=p.above(dy);
                if(!parents.containsKey(q) && (rung(ship,p) || rung(ship,q)) && passage(ship,q)){
                    parents.put(q,p);queue.addLast(q);
                }
            }
        }
        for(var dir:Direction.Plane.HORIZONTAL){
            var next=p.relative(dir);
            if(parents.containsKey(next))continue;
            if(!passage(ship,next)){
                if(ship.get(p.above(2)).isAir() && passage(ship,next.above()))next=next.above();
                else if(ship.get(next.above()).isAir() && passage(ship,next.below()))next=next.below();
                else continue;
                if(parents.containsKey(next))continue;
            }
            parents.put(next,p);queue.addLast(next);
        }
    }
    // Compute the connected boarding area once for the shared firing station cache.
    private static Set<BlockPos> connectedDeck(Keel ship){
        var parents=new HashMap<BlockPos,BlockPos>();
        var queue=new ArrayDeque<BlockPos>();
        long[] lanes=ship.tag.getLongArray("boardLanes");
        for(int i=0;i+1<lanes.length;i+=2){
            var start=BlockPos.of(lanes[i]);
            if(validDeck(ship,start) && parents.put(start,start)==null)queue.add(start);
        }
        while(!queue.isEmpty() && parents.size()<1024)expandDeck(ship,queue.removeFirst(),parents,queue);
        return parents.keySet();
    }
    private static boolean route(Folk f,Keel ship,Vec3 local,BlockPos goal,Set<Long> occupied){
        return route(f.boardRoute,ship,local,goal,occupied);
    }
    private static boolean route(ArrayDeque<BlockPos> path,Keel ship,Vec3 local,BlockPos goal,Set<Long> occupied){
        path.clear();
        var start=BlockPos.containing(local);
        if(start.equals(goal)){path.add(goal);return true;}
        var parents=new HashMap<BlockPos,BlockPos>();
        var queue=new ArrayDeque<BlockPos>();
        parents.put(start,start);queue.add(start);
        BlockPos closest=start;
        double bestDistance=Double.MAX_VALUE;
        while(!queue.isEmpty() && parents.size()<1024){
            var p=queue.removeFirst();
            double distance=p.distSqr(goal);
            if(distance<bestDistance && !occupied.contains(p.asLong()) && validDeck(ship,p)){
                bestDistance=distance;closest=p;
                if(p.equals(goal))break;
            }
            if(p.equals(start) || !occupied.contains(p.asLong()))expandDeck(ship,p,parents,queue);
        }

        if(closest.equals(start))path.add(start);
        for(var p=closest;!p.equals(start);p=parents.get(p))path.addFirst(p);
        if(!closest.equals(start) && local.distanceToSqr(Vec3.atCenterOf(start))>.001)
            path.addFirst(start);
        return closest.equals(goal);
    }

    private static Vec3 walkRoute(Folk f,Vec3 local,BlockPos goal){
        var tile=f.boardRoute.peekFirst();
        if(tile==null)return local;
        var point=Vec3.atCenterOf(tile);
        var next=deckAdvance(local,point,.17);
        if(next.equals(point))f.boardRoute.pollFirst();
        return next;
    }

    // Clear the riser before stepping across it. On descent, clear the edge first.
    static Vec3 deckAdvance(Vec3 here,Vec3 goal,double speed){
        if(goal.y>here.y+.001)return advance(here,new Vec3(here.x,goal.y,here.z),speed);
        if(goal.y<here.y-.001 && here.subtract(goal).horizontalDistanceSqr()>.00001)
            return advance(here,new Vec3(goal.x,here.y,goal.z),speed);
        return advance(here,goal,speed);
    }

    static Vec3 feet(Keel ship,Vec3 local){
        return ship.body.logicalPose().transformPosition(Vec3.atLowerCornerOf(ship.center).add(local.x,local.y-.46,local.z));
    }

    private static boolean clearOfCrew(Folk self,Vec3 next,List<Folk> crew){
        for(var other:crew){
            if(other==self || other.deckLocal==null || Math.abs(other.deckLocal.y-next.y)>=1.83)continue;
            double dx=next.x-other.deckLocal.x,dz=next.z-other.deckLocal.z;
            if(Math.abs(dx)<.62 && Math.abs(dz)<.62 && next.distanceToSqr(other.deckLocal)<=self.deckLocal.distanceToSqr(other.deckLocal))return false;
        }
        return true;
    }

    private static void walkDeck(Folk f,Keel ship,BlockPos goal,double speed,long now,List<Folk> crew){
        if(goal==null || f.deckLocal.equals(Vec3.atCenterOf(goal)))return;
        var path=f.deckSteps;
        if(path.isEmpty()){
            if(now<f.retryDeckPath)return;
            f.deckPathGoal=goal;
            var occupied=new HashSet<Long>();
            for(var mate:crew)if(mate!=f && mate.deckLocal!=null)occupied.add(BlockPos.containing(mate.deckLocal).asLong());
            if(!route(path,ship,f.deckLocal,goal,occupied)){
                path.clear();f.retryDeckPath=now+30;
                if(f.deckFreeRoam){f.deckWalkGoal=null;f.deckPause=60;}
                return;
            }
        }
        var tile=path.peekFirst();
        if(tile==null || !passage(ship,tile)){
            path.clear();f.retryDeckPath=now+5;return;
        }
        var point=Vec3.atCenterOf(tile);
        var next=deckAdvance(f.deckLocal,point,speed);
        if(!clearOfCrew(f,next,crew)){
            path.clear();f.retryDeckPath=now+8+f.getId()%9;
            if(f.deckFreeRoam){f.deckWalkGoal=null;f.deckPause=25;}
            return;
        }
        f.deckLocal=next;
        if(next.equals(point)){
            path.pollFirst();
            if(!goal.equals(f.deckPathGoal))path.clear();
        }
    }

    // Score cardinal neighbors in ship space. The deck can rotate or pitch during the step.
    static BlockPos deckStep(Folk f,Keel ship,Vec3 local,LivingEntity enemy,Set<Long> used,boolean blocked){
        var origin=BlockPos.containing(local);
        var to=ship.local(enemy.position()).subtract(local).multiply(1,0,1);
        var forward=to.normalize();
        int hand=f.drill.hand(f);
        double preferred=f.drill.spacing(f,enemy,armedRanged(f),2.65);
        double best=-Math.abs(to.length()-preferred)-.12;
        BlockPos chosen=origin;
        for(var dir:Direction.Plane.HORIZONTAL){
            var tile=origin.relative(dir);
            if(used.contains(tile.asLong()) || !validDeck(ship,tile))continue;
            var delta=Vec3.atCenterOf(tile).subtract(local);
            double gap=to.subtract(delta).horizontalDistance();
            if(gap<1.1)continue;
            double lateral=hand*(forward.x*delta.z-forward.z*delta.x);
            double score=-Math.abs(gap-preferred)+lateral*.46+(blocked?Math.abs(lateral)*2:0);
            if(score>best){best=score;chosen=tile;}
        }
        return chosen;
    }

    private static void assault(Folk f,Keel foe,long id,List<LivingEntity> candidates,Set<Long> claimed){
        if(f.boardTargetShip==null){
            long[] lanes=f.deckShip.tag.getLongArray("boardLanes");
            if(lanes.length<2)return;
            int lane=2*Math.floorMod(id+f.tickCount/30,lanes.length/2);
            f.boardStart=BlockPos.of(lanes[lane]);
            f.boardLanding=BlockPos.of(lanes[lane+1]);
            f.boardGoal=f.boardLanding;
            if(!validDeck(foe,f.boardLanding) || !route(f,f.deckShip,f.deckLocal,f.boardStart,Set.of())){
                // Try a different plank on the next crew update, never walk across a gap.
                f.boardRoute.clear();return;
            }
        }
        f.boardTargetShip=foe;
        if(f.boardProgress<1)return;
        // Select an approach tile on the hostile deck, including raised firing platforms, using shared ship target scan.
        LivingEntity defender=null;
        double best=Double.MAX_VALUE;
        double maxRange=foe.tag.getInt("length")*.65+6;
        double maxRangeSq=maxRange*maxRange;
        Vec3 foeCenter=foe.position();
        for(var e:candidates){
            if(!e.isAlive() || !f.hostile(e))continue;
            if(e.position().distanceToSqr(foeCenter)>maxRangeSq)continue;
            if(e instanceof Folk other && (other.deckShip==null || other.deckShip.id!=foe.id || other.boardProgress>0))continue;
            if(!(e instanceof Folk || e instanceof net.minecraft.world.entity.player.Player))continue;
            double dist=f.distanceToSqr(e);
            if(dist<best){best=dist;defender=e;}
        }
        if(defender==null){f.boardRoute.clear();f.boardGoal=null;return;}
        if(best<10.24 && f.hasLineOfSight(defender) && validDeck(foe,BlockPos.containing(f.boardLocal))){
            var tile=deckStep(f,foe,f.boardLocal,defender,claimed,false);
            claimed.add(tile.asLong());
            f.boardGoal=tile;
            f.boardRoute.clear();f.boardRoute.add(tile);
            return;
        }
        BlockPos target=BlockPos.containing(foe.local(defender.position().add(0,.4,0)));
        BlockPos next=station(foe,target,claimed);
        if(next==null && !claimed.contains(target.asLong()) && validDeck(foe,target))next=target;
        if(next==null)next=target;
        var endpoint=f.boardRoute.isEmpty()?BlockPos.containing(f.boardLocal):f.boardRoute.peekLast();
        if(!next.equals(f.boardGoal) || claimed.contains(endpoint.asLong())){
            f.boardGoal=next;
            route(f,foe,f.boardLocal,next,claimed);
            if(!f.boardRoute.isEmpty())endpoint=f.boardRoute.peekLast();
        }
        claimed.add(endpoint.asLong());
    }

    private static Vec3 advance(Vec3 start,Vec3 end,double speed){
        double distance=start.distanceTo(end);
        return distance<=speed?end:start.lerp(end,speed/distance);
    }

    private record Lane(int ship,long start) {}
    private static void moveBoarder(Folk f,Map<Lane,List<Folk>> lanes){
        var home=f.deckShip;var foe=f.boardTargetShip;
        if(foe.body.isRemoved() || foe.tag.getBoolean("wreck") || home.tag.getInt("boarding")!=foe.id){
            recall(f);return;
        }
        // Opposing boarding parties can meet on the same plank.
        boolean fighting=f.boardProgress>0 && f.boardProgress<1 && f.getTarget()!=null
            && f.hostile(f.getTarget()) && f.distanceToSqr(f.getTarget())<6.25 && f.hasLineOfSight(f.getTarget());
        Vec3 launch=Vec3.atCenterOf(f.boardStart);
        Vec3 pos;
        if(f.boardProgress==0 && f.deckLocal.distanceToSqr(launch)>.01){
            f.deckLocal=walkRoute(f,f.deckLocal,f.boardStart);
            pos=feet(home,f.deckLocal);
        }else if(f.boardProgress<1){
            Vec3 a=feet(home,launch),b=feet(foe,Vec3.atCenterOf(f.boardLanding));
            double dist=Math.max(1,a.distanceTo(b));
            var line=lanes.get(new Lane(home.id,f.boardStart.asLong()));
            double advance=fighting?0:.24;
            if(line!=null)for(var other:line){
                double gap=(other.boardProgress-f.boardProgress)*dist;
                if(gap>0 || gap==0 && other.getId()<f.getId())
                    advance=Math.min(advance,Math.max(0,gap-.94));
            }
            if(advance==0 && f.boardProgress==0){
                f.setPos(feet(home,f.deckLocal));f.setDeltaMovement(Vec3.ZERO);f.syncDeckState(false);return;
            }
            f.boardProgress=Math.min(1,f.boardProgress+advance/dist);
            double t=f.boardProgress;
            // Vault each rail, running at bridge height between the two jumps.
            double edge=Math.min(t,1-t)*dist;
            double arc=Math.min(1,dist/6);
            pos=a.lerp(b,t).add(0,1.45*arc*Math.sin(Math.PI*Math.min(1,edge/(3*arc))),0);
            f.boardRoute.clear();
            f.boardLocal=Vec3.atCenterOf(f.boardLanding);
        }else{
            f.boardLocal=walkRoute(f,f.boardLocal,f.boardGoal);
            pos=feet(foe,f.boardLocal);
        }
        Vec3 motion=pos.subtract(f.position());
        boolean moving=motion.horizontalDistanceSqr()>.001;
        if(f.getTarget()!=null && f.getTarget().isAlive() && f.distanceToSqr(f.getTarget())<16){
            f.lookAt(Anchor.EYES,f.getTarget().getEyePosition());
            f.setYHeadRot(f.getYRot());f.setYBodyRot(f.getYRot());
        }else if(moving){
            float yaw=(float)Math.toDegrees(Math.atan2(-motion.x,motion.z));
            f.setYRot(yaw);f.setYHeadRot(yaw);f.setYBodyRot(yaw);
        }
        f.setPos(pos);f.setDeltaMovement(Vec3.ZERO);f.syncDeckState(moving);
    }

    /** Smoothly updates deck-bound crew positions and off-duty free strolling in ship-local frame. */
    static void syncPositions(ServerLevel level){
        long now=level.getGameTime();
        if(now%100==0 && FIRING_CACHE.containsKey(level))
            FIRING_CACHE.get(level).values().removeIf(entry->entry.untilTick()<=now);
        var walkingPerShip=new HashMap<Integer,Integer>();
        var groups=new HashMap<Integer,List<Folk>>();
        for(var f:DECK_CREW)if(f!=null && f.level()==level && f.onDeck && f.deckShip!=null && f.isAlive() && f.boardTargetShip==null)
            groups.computeIfAbsent(f.deckShip.id,k->new ArrayList<>()).add(f);
        Map<Lane,List<Folk>> lanes=new HashMap<>();
        for(var f:DECK_CREW)if(f!=null && f.boardTargetShip!=null && f.boardStart!=null
            && f.level()==level && f.deckShip!=null && f.isAlive() && f.boardProgress<1
            && (f.boardProgress>0 || f.deckLocal.distanceToSqr(Vec3.atCenterOf(f.boardStart))<=.01))
            lanes.computeIfAbsent(new Lane(f.deckShip.id,f.boardStart.asLong()),key->new ArrayList<>()).add(f);
        var it=DECK_CREW.iterator();
        while(it.hasNext()){
            Folk f=it.next();
            if(f==null || !f.isAlive() || !f.onDeck || f.deckShip==null){
                it.remove();continue;
            }
            if(f.level()!=level)continue;
            var ship=f.deckShip;
            if(ship.body.isRemoved() || ship.tag.getBoolean("wreck")){it.remove();continue;}
            if(f.boardTargetShip!=null){moveBoarder(f,lanes);continue;}
            // Stagger updates on far or stationary anchored ships; keep moving ships crisp every tick
            boolean far=distantDeckCrew(level,ship,f);
            boolean anchored=ship.tag.getBoolean("anchored");
            if(far && anchored){if((now+f.getId())%30!=0)continue;}
            else if(anchored && (now+f.getId())%2!=0)continue;
            int stepTicks=anchored?(far?1:2):1;

            if(f.deckLocal==null)f.deckLocal=Vec3.atCenterOf(f.deckStation);
            var before=f.deckLocal;
            if(!passage(ship,BlockPos.containing(before)) && f.deckSteps.isEmpty() && validDeck(ship,f.deckStation)){
                f.deckLocal=Vec3.atCenterOf(f.deckStation);
                f.deckWalkGoal=null;
            }
            if(f.deckFreeRoam){
                if(f.deckWalkGoal==null && (f.deckPause-=stepTicks)<=0){
                    if(walkingPerShip.getOrDefault(ship.id,0)<3 && f.getRandom().nextFloat()<.45f)
                        f.deckWalkGoal=pickRoamGoal(ship,f.deckLocal,f.getRandom());
                    if(f.deckWalkGoal==null)f.deckPause=100+f.getRandom().nextInt(140);
                }
                if(f.deckWalkGoal!=null)walkingPerShip.merge(ship.id,1,Integer::sum);
            }else f.deckWalkGoal=null;
            var goal=f.deckFreeRoam?f.deckWalkGoal:f.deckStation;
            walkDeck(f,ship,goal,(f.deckFreeRoam?.08:.14)*stepTicks,now,groups.get(ship.id));
            if(f.deckWalkGoal!=null && f.deckLocal.equals(Vec3.atCenterOf(f.deckWalkGoal))){
                f.deckWalkGoal=null;f.deckPause=110+f.getRandom().nextInt(150);
            }
            double walkDx=f.deckLocal.x-before.x,walkDz=f.deckLocal.z-before.z;
            boolean moved=walkDx*walkDx+walkDz*walkDz>1e-7;
            f.syncDeckState(moved);
            Vec3 pos=feet(ship,f.deckLocal);
            if(!level.hasChunkAt(BlockPos.containing(pos)))continue;
            f.setPos(pos);
            float angle;
            if(moved && (f.getTarget()==null || !f.getTarget().isAlive())){
                Vec3 wDir=ship.body.logicalPose().transformNormal(new Vec3(walkDx,0,walkDz));
                angle=(float)Math.toDegrees(Math.atan2(-wDir.x,wDir.z));
                f.deckFacing=angle;
            }else if(f.getTarget()!=null && f.getTarget().isAlive()){
                Vec3 to=f.getTarget().position().subtract(pos);
                angle=(float)Math.toDegrees(Math.atan2(-to.x,to.z));
                f.deckFacing=angle;
            }else{
                angle=f.deckFreeRoam ? f.deckFacing : (180-(float)Math.toDegrees(ship.yaw())+f.deckYawOffset);
            }
            f.setYRot(angle);f.setYHeadRot(angle);f.setYBodyRot(angle);
            f.setDeltaMovement(Vec3.ZERO);
        }
    }

    private record FiringPoint(BlockPos tile,double score){}

    private static List<FiringPoint> firingPoints(Keel ship,Keel foe){
        var points=new ArrayList<FiringPoint>();
        var connected=connectedDeck(ship);
        Vec3 direction=foe.position().subtract(ship.position()).multiply(1,0,1).normalize();
        Vec3 aim=foe.position().add(0,2,0);
        for(long key:ship.tag.getLongArray("deck")){
            BlockPos base=BlockPos.of(key);
            // Keel records only the helm level. Probe the roof above each column too.
            for(int h=7;h>=0;h--){
                BlockPos tile=base.above(h);
                if(!connected.contains(tile) || !validDeck(ship,tile))continue;
                Vec3 eye=ship.world(tile).add(0,1.1,0);
                double score=eye.subtract(ship.position()).dot(direction)+h*2.5;
                points.add(new FiringPoint(tile,score));
                break;
            }
        }
        points.sort(Comparator.comparingDouble(FiringPoint::score).reversed());
        var clear=new ArrayList<FiringPoint>();
        for(var p:points){
            var ray=new ClipContext(ship.world(p.tile()).add(0,1.1,0),aim,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,CollisionContext.empty());
            if(ship.level.clip(ray).getType()==HitResult.Type.MISS)clear.add(p);
            if(clear.size()>=16)break;
        }
        points.removeAll(clear);
        clear.addAll(points);
        return clear;
    }

    /** 2.8.0 Fast O(live monsters) sea-monster proximity check for shipboard bow defense (zero chunk AABB scan!). */
    static Mob nearestSeaMonster(Keel ship,double range){
        if(ship==null)return null;
        double bestSq=range*range;
        Mob best=null;
        Vec3 sp=ship.position();
        for(Mob m:Monsters.LIVE){
            if(m==null || !m.isAlive() || m.isRemoved() || m.level()!=ship.level)continue;
            if(!Monsters.isSeaMonster(Monsters.kindOf(m)))continue;
            double dSq=m.position().distanceToSqr(sp);
            if(dSq<bestSq){bestSq=dSq;best=m;}
        }
        return best;
    }

    /** 2.8.0 Picks forward bow & gunwale rail firing stations facing an approaching ocean monster! */
    private static BlockPos pickBowMonsterStation(Keel ship,LivingEntity monster,Set<Long> used){
        var deck=ship.tag.getLongArray("deck");
        boolean keepHelmClear=ship.tag.hasUUID("owner") && deck.length>6;
        Vec3 toMonster=monster.position().subtract(ship.position()).multiply(1,0,1);
        Vec3 mDir=toMonster.lengthSqr()>0.01?toMonster.normalize():ship.forward;
        // Favor the bow (ship.forward * 0.65) combined with monster bearing (0.35) so crew visibly rally to the ship's bow!
        Vec3 bowBias=ship.forward.scale(0.65).add(mDir.scale(0.35)).normalize();
        BlockPos best=null;
        double bestScore=Double.NEGATIVE_INFINITY;
        for(int i=0;i<deck.length;i+=Math.max(1,deck.length/56)){
            if(used.contains(deck[i]))continue;
            var tile=BlockPos.of(deck[i]);
            if(keepHelmClear && tile.distSqr(BlockPos.ZERO)<=2)continue;
            double score=ship.world(tile).subtract(ship.position()).dot(bowBias);
            if(score>bestScore && validDeck(ship,tile)){bestScore=score;best=tile;}
        }
        return best;
    }

    private static BlockPos pickBattleRailStation(Keel ship,Keel foe,Set<Long> used,boolean ranged){
        if(foe!=null && ranged && ship.tag.getInt("boarding")>0){
            long now=ship.level.getGameTime();
            var cache=FIRING_CACHE.computeIfAbsent(ship.level,k->new HashMap<>());
            var cached=cache.get(ship.id);
            if(cached==null || cached.foeId()!=foe.id || now>=cached.untilTick()){
                cached=new FiringCache(foe.id,now+40L,firingPoints(ship,foe).stream().map(FiringPoint::tile).toList());
                cache.put(ship.id,cached);
            }
            for(var tile:cached.tiles())if(!used.contains(tile.asLong()))return tile;
        }
        var deck=ship.tag.getLongArray("deck");
        boolean keepHelmClear=ship.tag.hasUUID("owner") && deck.length>6;
        BlockPos best=null;
        double bestScore=Double.NEGATIVE_INFINITY;
        Vec3 direction=foe==null?ship.right:foe.position().subtract(ship.position()).normalize();
        for(int i=0;i<deck.length;i+=Math.max(1,deck.length/48)){
            if(used.contains(deck[i]))continue;
            var tile=BlockPos.of(deck[i]);
            if(keepHelmClear && tile.distSqr(BlockPos.ZERO)<=2)continue;
            double score=ship.world(tile).subtract(ship.position()).dot(direction);
            if(score>bestScore && validDeck(ship,tile)){bestScore=score;best=tile;}
        }
        return best;
    }

    static void project(Keel ship,List<CompoundTag> crew,Map<String,Folk> live,Set<String> active){
        project(ship,Keel.all(ship.level),crew,live,active);
    }

    private record TargetSnapshot(long tick, List<LivingEntity> list) {}
    private static final Map<Integer, TargetSnapshot> TARGET_CACHE = new HashMap<>();

    static void project(Keel ship,List<Keel> allShips,List<CompoundTag> crew,Map<String,Folk> live,Set<String> active){
        var tag=ship.tag;var l=ship.level;long time=l.getGameTime();
        long[] deck=tag.getLongArray("deck"),guns=tag.getLongArray("guns");
        if(deck.length==0)return;
        if(ship.tag.getBoolean("underConstruction"))return;
        // 2.14.0 High-density multi-ship FPS optimization: distance & crowd-scaled visual deck crew puppets!
        boolean owned=tag.hasUUID("owner");
        boolean boarding=tag.getInt("boarding")>0;
        boolean landing=tag.getBoolean("landingCraft");
        boolean hasPlayers=!l.players().isEmpty();
        boolean deckTrespass=time<tag.getLong("astralTrespassUntil");
        String mode=tag.getString("mode");
        boolean preAlert=boarding || deckTrespass || mode.equals("attack") || mode.equals("freefight")
            || time<tag.getLong("engagedUntil") || time<tag.getLong("astralHitUntil")
            || time<tag.getLong("seaMonsterAlertUntil");
        double projDist=owned?120.0:(boarding||landing||preAlert?96.0:74.0);
        if(!boarding && hasPlayers && !l.hasNearbyAlivePlayer(ship.position().x,ship.position().y,ship.position().z,projDist))return;
        boolean closePlayer=!hasPlayers || l.hasNearbyAlivePlayer(ship.position().x,ship.position().y,ship.position().z,52);
        var foeShip=boarding?Keel.byId(allShips,tag.getInt("boarding")):Gunnery.nearest(ship,allShips,115);
        var seaMonster=nearestSeaMonster(ship,56.0);
        boolean monsterAlert=seaMonster!=null || time<tag.getLong("seaMonsterAlertUntil");
        boolean alert=preAlert || foeShip!=null || monsterAlert;
        boolean underway=!tag.getBoolean("anchored") && !mode.equals("anchor");
        // 2.14.0 Staggered 4-tick ship-wide target query cache (75% fewer 116-block entity scans during multi-ship battles!)
        List<LivingEntity> nearbyTargets=List.of();
        if(alert){
            var snap=TARGET_CACHE.get(ship.id);
            if(snap==null || time-snap.tick>=4 || time<snap.tick){
                var fresh=l.getEntitiesOfClass(LivingEntity.class,new AABB(ship.position(),ship.position()).inflate(58),
                    e->e.isAlive() && (e instanceof Folk || e instanceof net.minecraft.world.entity.player.Player
                        || e instanceof net.minecraft.world.entity.monster.Enemy || Monsters.isMonster(e)));
                if(TARGET_CACHE.size()>128)TARGET_CACHE.clear();
                TARGET_CACHE.put(ship.id,new TargetSnapshot(time,fresh));
                nearbyTargets=fresh;
            }else{
                nearbyTargets=snap.list;
            }
        }
        int len=tag.getInt("length");
        boolean flag=tag.getBoolean("flagship") || len>=60;
        boolean cruiser=!flag && len>=42;
        boolean crowded=allShips.size()>=8;
        int kind=tag.getInt("kind");
        int maxVisual;
        if(landing)maxVisual=12;
        else if(owned){
            int fullCap=flag?26:cruiser?20:15;
            maxVisual=closePlayer?fullCap:(crowded?(flag?12:cruiser?9:7):(flag?16:cruiser?12:10));
        }else if(boarding){
            // Plan B: align boarding projection closely with ship roster so almost the entire crew fights visibly at once
            maxVisual=flag?(crowded?20:24):cruiser?(crowded?16:20):(crowded?10:12);
        }else if(!closePlayer && !alert){
            maxVisual=flag?(crowded?6:8):cruiser?(crowded?4:5):(crowded?2:3);
        }else if(crowded){
            if(kind==2 || kind==4)maxVisual=closePlayer?3:2;
            else maxVisual=closePlayer?(flag?16:cruiser?12:5):(flag?7:cruiser?5:3);
        }else{
            maxVisual=flag?22:cruiser?16:len>=24?8:5;
        }
        boolean keepHelmClear=owned && deck.length>6;
        boolean firstProjection=!tag.getBoolean("deckProjInit");
        int projected=0,spawnedReserves=0;
        var data=Campaign.get(l);
        boolean healing=time%100==0;
        var officers=boarding || healing?officerBonuses(ship,crew):null;
        double healBonus=healing?officers.healBonus():0;
        double boardMult=boarding?officers.boardMult():1;
        Set<Long> used=new HashSet<>(),claimed=new HashSet<>();int gun=0;
        if(owned){
            for(var passenger:DECK_CREW){
                if(passenger.deckShip!=null && passenger.deckShip.level==l && passenger.deckShip.id==ship.id
                        && passenger.onDeck && passenger.atSea==null && passenger.deckStation!=null)
                    used.add(passenger.deckStation.asLong());
            }
        }
        for(var s:crew){
            if(projected>=maxVisual)break;
            long id=s.getLong("id");int role=s.getInt("role");
            String key=(owned?"u:":"n:"+ship.id+":")+id;
            if(s.getInt("hp")<=0){
                if(!owned||WorldTime.now(l)<s.getLong("recover"))continue;
                s.putInt("hp",60);data.setDirty();
            }
            if(time%200==0 && underway){learn(s,"nav");data.setDirty();}

            Folk existing=live.get(key);
            if(existing!=null && existing.onDeck && existing.deckShip!=null && existing.deckShip.id==ship.id
                && existing.deckStation!=null && time%30!=0 && distantDeckCrew(l,ship,existing)){
                active.add(key);
                used.add(existing.deckStation.asLong());
                if(role==3 && guns.length>0)gun++;
                if(healBonus>0)existing.heal((float)(2+healBonus));
                projected++;
                continue;
            }
            boolean rangedUnit=existing!=null?rangedStation(existing):s.getInt("line")==2;
            boolean mustManStation=alert ? (role==0 || role==1 || role==3 || role==4 || role==5 || rangedUnit || s.getBoolean("mystic"))
                : (role==1 && underway);
            BlockPos helmAside=owned?(role==0?new BlockPos(-2,0,-1):new BlockPos(2,0,-1)):BlockPos.ZERO;
            BlockPos goal=role==3&&guns.length>0?BlockPos.of(guns[gun++%guns.length]):
                role==0||role==1?helmAside:BlockPos.of(deck[Math.floorMod(id,deck.length)]);
            String fitting=role==4?"workbench":role==7?"sickbay":null;
            boolean assigned=role==3&&guns.length>0;
            if(fitting!=null&&tag.contains(fitting)){goal=BlockPos.of(tag.getLong(fitting));assigned=true;}

            BlockPos stand=null;
            // 2.8.0 When a sea monster threatens the ship, ranged crew, Mystics, Relic-bearers & bow marines rally to the BOW!
            if(seaMonster!=null && (!assigned || role==5 || rangedUnit || s.getBoolean("mystic"))){
                stand=pickBowMonsterStation(ship,seaMonster,used);
            }
            // In ship-to-ship combat, ranged crew & marines take broadside/boarding rail battle stations facing the enemy ship!
            if(stand==null && alert && (!assigned || boarding && rangedUnit) && (rangedUnit || role==5 || boarding || s.getBoolean("mystic"))){
                stand=pickBattleRailStation(ship,foeShip,used,rangedUnit);
            }
            // Fast path: reuse verified station if already on this ship (avoids O(deck.length) scan every 10 ticks!)
            if(stand==null && existing!=null && existing.onDeck && existing.deckShip!=null && existing.deckShip.id==ship.id
                && existing.deckStation!=null && (boarding || existing.deckStation.getY()==0)
                && (!keepHelmClear || existing.deckStation.distSqr(BlockPos.ZERO)>2)
                && !used.contains(existing.deckStation.asLong()) && validDeck(ship,existing.deckStation)
                && (!mustManStation || !assigned || existing.deckStation.distManhattan(goal)==1)){
                stand=existing.deckStation;
            }
            if(stand==null && assigned)stand=station(ship,goal,used);
            if(stand==null){
                // Sampled O(24) search instead of scanning 500+ deck blocks per crewman
                int step=Math.max(1,deck.length/24);
                int start=Math.floorMod((int)id,step);
                double best=Double.POSITIVE_INFINITY;
                for(int idx=start;idx<deck.length;idx+=step){
                    long k=deck[idx];
                    if(used.contains(k))continue;
                    var pos=BlockPos.of(k);
                    if(keepHelmClear && pos.distSqr(BlockPos.ZERO)<=2)continue;
                    double dist=goal.distSqr(pos);
                    if(dist<best && validDeck(ship,pos)){best=dist;stand=pos;}
                }
                if(stand==null){
                    for(long k:deck){
                        if(used.contains(k))continue;
                        var pos=BlockPos.of(k);
                        if(keepHelmClear && pos.distSqr(BlockPos.ZERO)<=2)continue;
                        if(validDeck(ship,pos)){stand=pos;break;}
                    }
                }
                if(stand==null){
                    for(long k:deck){
                        if(used.contains(k))continue;
                        var pos=BlockPos.of(k);
                        if(validDeck(ship,pos)){stand=pos;break;}
                    }
                }
            }
            if(stand==null)continue;used.add(stand.asLong());
            projected++;
            Vec3 w=feet(ship,Vec3.atCenterOf(stand));
            if(!l.hasChunkAt(BlockPos.containing(w)))continue;
            active.add(key);
            Folk f=existing;
            String person=s.getString("name")+" · "+JOB[role];
            boolean unitMystic=s.getBoolean("mystic");
            if(f!=null && (!f.onDeck || f.tier!=s.getInt("tier") || f.branch!=s.getInt("line")
                || f.mystic!=unitMystic || !f.person.equals(person)
                || unitMystic && (f.mysticTier!=Math.clamp(s.getInt("mysticTier"),1,3)
                    || f.mysticPath!=Math.clamp(s.getInt("path"),0,Arcana.PATHS.length-1)))){f.discard();f=null;}
            if(f==null){
                f=new Folk(Folk.TYPE.get(),l);f.key=key;f.onDeck=true;
                if(owned)f.captain=tag.getUUID("owner");
                boolean merchantCaptain=!owned && ship.tag.getInt("kind")==2 && role==0;
                boolean astralCapt=merchantCaptain && ship.tag.getBoolean("astralMerchant");
                var roleJob=owned?Folk.Job.TROOP:merchantCaptain?Folk.Job.TRADE:ship.tag.getInt("kind")==4?Folk.Job.FISH:ship.pirate()?Folk.Job.BANDIT:Folk.Job.GUARD;
                if(merchantCaptain)f.customTitle=astralCapt?"✦ 天驱秘船司航":"⚑ 商船船长";
                f.dress(roleJob,Troops.style(s),
                    person,s.getInt("tier"),s.getInt("line"),id);
                if(merchantCaptain){
                    // 2.15.16 Arm & armor merchant captains with guild/astral coat-of-plates, tricorn hat & sidearm pistol while keeping Job.TRADE for passenger talk!
                    int capRank=ship.tag.getInt("length")>=36?3:2;
                    String capPref=FactionGear.prefix((astralCapt?IslandLayout.HarborStyle.ASTRAL:IslandLayout.HarborStyle.NEUTRAL).getSerializedName(),capRank);
                    f.setItemSlot(EquipmentSlot.HEAD,new net.minecraft.world.item.ItemStack(
                        capRank>=3?MaritimeItems.ADMIRAL_BICORNE.get()
                            :net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID,capPref+"_helmet"))));
                    f.setItemSlot(EquipmentSlot.CHEST,new net.minecraft.world.item.ItemStack(
                        net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID,capPref+"_chestplate"))));
                    f.setItemSlot(EquipmentSlot.LEGS,new net.minecraft.world.item.ItemStack(
                        net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID,capPref+"_leggings"))));
                    f.setItemSlot(EquipmentSlot.FEET,new net.minecraft.world.item.ItemStack(
                        net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID,capPref+"_boots"))));
                    f.setItemSlot(EquipmentSlot.MAINHAND,Arsenal.applyQuality(new net.minecraft.world.item.ItemStack(
                        capRank>=3?Firearms.REVOLVER.get():Firearms.FLINTLOCK.get()),Arsenal.Quality.EXQUISITE));
                    f.setItemSlot(EquipmentSlot.OFFHAND,new net.minecraft.world.item.ItemStack(MaritimeItems.MARITIME_COMPASS.get()));
                    var hpAttr=f.getAttribute(Attributes.MAX_HEALTH);
                    if(hpAttr!=null && hpAttr.getBaseValue()<32)hpAttr.setBaseValue(32);
                    f.setHealth(f.getMaxHealth());
                    f.setCustomName(net.minecraft.network.chat.Component.literal((astralCapt?"✦ 天驱秘船司航 · ":"⚑ 商船船长 · ")+s.getString("name"))
                        .withStyle(astralCapt?net.minecraft.ChatFormatting.LIGHT_PURPLE:net.minecraft.ChatFormatting.GOLD));
                    f.setCustomNameVisible(true);
                }else if(!owned && ship.tag.getInt("kind")==2 && s.getInt("line")==2 && !(f.getMainHandItem().getItem() instanceof Firearms.GunItem)){
                    // 2.15.16 Ensure merchant deck marksmen reliably carry muskets/flintlocks instead of wooden bows
                    boolean useMusket=Math.floorMod(id,3)!=0;
                    f.setItemSlot(EquipmentSlot.MAINHAND,new net.minecraft.world.item.ItemStack(
                        useMusket?Firearms.MUSKET.get():Firearms.FLINTLOCK.get()));
                }
                if(owned){
                    Campaign.applyCompanionProfile(l,f,s);
                }else{
                    String seaOffId=s.getString("officerId");
                    if(!seaOffId.isEmpty()){
                        f.officerId=seaOffId;
                        String offTitle=s.getString("officerTitle");
                        f.customTitle=offTitle.isEmpty()?"舰队统帅":offTitle;
                        if(unitMystic)applyNpcMysticProfile(f,s,ship.pirate());
                        f.setItemSlot(EquipmentSlot.HEAD,new net.minecraft.world.item.ItemStack(
                            ship.pirate()?MaritimeItems.PIRATE_TRICORN.get():MaritimeItems.ADMIRAL_BICORNE.get()));
                        f.setCustomName(net.minecraft.network.chat.Component.literal("★ "+f.customTitle+" · "+s.getString("name"))
                            .withStyle(ship.pirate()?net.minecraft.ChatFormatting.RED:net.minecraft.ChatFormatting.GOLD));
                        f.setCustomNameVisible(true);
                    }else if(unitMystic){
                        applyNpcMysticProfile(f,s,ship.pirate());
                        f.polityMysticId=s.getString("polityMysticId");
                    }
                }
                f.trait=s.getInt("trait");
                f.setHealth(f.getMaxHealth()*s.getInt("hp")/100f);
                f.setNoGravity(true);f.setNoAi(true);f.noPhysics=false;f.syncDeckState(false);
                // Plan A: during active combat/boarding, reserve reinforcements emerge from companionway hatches instead of popping onto open rails
                boolean reserveEmergence=!firstProjection && !owned && (boarding || alert);
                BlockPos spawnTile=reserveEmergence?pickReserveHatchTile(ship,stand):stand;
                Vec3 spawnWorld=spawnTile.equals(stand)?w:feet(ship,Vec3.atCenterOf(spawnTile));
                f.deckLocal=Vec3.atCenterOf(spawnTile);
                f.deckPause=20+f.getRandom().nextInt(70);
                f.moveTo(spawnWorld.x,spawnWorld.y,spawnWorld.z,0,0);
                if(!l.addFreshEntity(f))continue;
                live.put(key,f);
                if(reserveEmergence){
                    spawnedReserves++;
                    l.sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,
                        spawnWorld.x,spawnWorld.y+0.5,spawnWorld.z,4,0.22,0.18,0.22,0.02);
                }
            }
            DECK_CREW.add(f);
            if(f.isSwimming())f.setSwimming(false);
            if(boarding && foeShip!=null && !rangedStation(f) && f.boardTargetShip==null)
                f.homeStation=f.deckStation!=null && f.deckShip!=null && f.deckShip.id==ship.id?f.deckStation:stand;
            f.atSea=s;f.deckShip=ship;f.deckStation=stand;
            if(owned){
                f.rosterRef=s;
                if(f.mystic){
                    Arcana.applyFolkStats(f,s);
                    CompanionLoadout.sync(l,f,s);
                }
                f.morale=data.hero(tag.getUUID("owner")).getInt("morale");
            }
            f.deckYawOffset=role==3?(goal.getX()<0?-90:90):0;
            f.deckFreeRoam=!alert && !mustManStation;
            if(boarding && foeShip!=null && !rangedStation(f)){
                assault(f,foeShip,id,nearbyTargets,claimed);
            }else if(f.boardTargetShip!=null)recall(f);
            if(f.deckLocal==null)f.deckLocal=Vec3.atCenterOf(stand);
            if(healBonus>0)f.heal((float)(2+healBonus));
            int hp=Math.max(1,Math.round(100*f.getHealth()/f.getMaxHealth()));
            if(hp!=s.getInt("hp")){s.putInt("hp",hp);data.setDirty();}
            if(f.astralReady(time) && (alert || role==5 || wasAttacked(f)))castFromDeck(f,nearbyTargets);
            boolean rangedCapable=armedRanged(f);
            boolean hasRelic=!f.equippedRelic.isEmpty();
            if(role==5 || boarding || monsterAlert || deckTrespass || rangedCapable && alert || (f.mystic || hasRelic) && alert){
                deckCombat(l,f,nearbyTargets,boarding,time,boardMult,seaMonster);
                var enemy=f.getTarget();
                if(enemy!=null && enemy.isAlive() && f.boardTargetShip==null && !assigned && role!=0 && role!=1
                    && !Monsters.isMonster(enemy) && f.distanceToSqr(enemy)<144 && f.drill.ready(f,enemy)){
                    BlockPos tile=deckStep(f,ship,f.deckLocal,enemy,used,rangedCapable && !f.clearShot(enemy));
                    if(!used.contains(tile.asLong()) || tile.equals(stand)){
                        used.remove(stand.asLong());used.add(tile.asLong());f.deckStation=tile;
                    }
                }
            }else f.setTarget(null);
        }
        if(projected>0 && firstProjection){
            tag.putBoolean("deckProjInit",true);
            data.setDirty();
        }
        if(spawnedReserves>0 && !owned && (boarding || alert)
            && (!tag.contains("lastReserveMsgTick") || time>=tag.getLong("lastReserveMsgTick")+100L)){
            tag.putLong("lastReserveMsgTick",time);
            int totalAlive=aliveCrew(crew);
            int belowDeck=Math.max(0,totalAlive-projected);
            var cue=net.minecraft.network.chat.Component.literal(
                "⚔ 「"+ship.name()+"」底舱预备队从舱口涌出！（还剩 "+totalAlive+" 名船员：甲板 "+projected+" · 底舱 "+belowDeck+"）");
            for(var sp:boardingWitnesses(ship,boardingPartner(ship))){
                sp.playNotifySound(net.minecraft.sounds.SoundEvents.WOODEN_TRAPDOOR_OPEN,
                    net.minecraft.sounds.SoundSource.HOSTILE,.75f,.95f);
                sp.displayClientMessage(cue,true);
            }
        }
    }

    /** Plan A: selects a valid deck tile at a recorded companionway hatch/stair landing (or midship deck center fallback). */
    static BlockPos pickReserveHatchTile(Keel ship,BlockPos fallback){
        long[] hatches=ship.tag.getLongArray("hatches");
        BlockPos best=null;
        double bestDist=Double.POSITIVE_INFINITY;
        for(long k:hatches){
            var tile=BlockPos.of(k);
            if(!validDeck(ship,tile))continue;
            double d=tile.distSqr(fallback);
            if(d<bestDist){bestDist=d;best=tile;}
        }
        if(best!=null)return best;
        // Fallback for older saved ships without recorded hatches: pick a valid deck tile nearest midship/centerline
        BlockPos mid=ship.tag.contains("mid")?BlockPos.of(ship.tag.getLong("mid")).above():BlockPos.ZERO;
        long[] deck=ship.tag.getLongArray("deck");
        for(int i=0;i<deck.length;i+=Math.max(1,deck.length/32)){
            var tile=BlockPos.of(deck[i]);
            if(!validDeck(ship,tile))continue;
            double d=tile.distSqr(mid);
            if(d<bestDist){bestDist=d;best=tile;}
        }
        return best!=null?best:fallback;
    }

    private static Keel boardingPartner(Keel ship){
        int id=ship.tag.getInt("boarding");
        if(id<=0)return null;
        var other=Keel.byId(Keel.all(ship.level),id);
        return other!=null && other.tag.getInt("boarding")==ship.id?other:null;
    }

    static List<ServerPlayer> boardingWitnesses(Keel ship,Keel other){
        var decks=other==null?List.of(ship):List.of(ship,other);
        var observers=new ArrayList<ServerPlayer>();
        for(var player:ship.level.players()){
            if(player.isAlive() && !player.isSpectator() && FollowerTravel.shipUnder(player,decks)!=null)
                observers.add(player);
        }
        return observers;
    }

    static void notifyDeckCasualty(ServerLevel l,Keel ship){
        if(l==null || ship==null || ship.tag.hasUUID("owner") || ship.tag.getBoolean("wreck"))return;
        var crew=crew(ship);
        int totalAlive=aliveCrew(crew);
        var other=boardingPartner(ship);
        if(totalAlive==0 && other!=null)return; // The actual sinking sends the completion message.
        long now=l.getGameTime();
        if(totalAlive>0 && ship.tag.contains("lastCrewMsgTick") && now-ship.tag.getLong("lastCrewMsgTick")<35)return;
        var observers=boardingWitnesses(ship,other);
        if(observers.isEmpty())return;
        ship.tag.putLong("lastCrewMsgTick",now);
        int onDeckAlive=0;
        for(var f:DECK_CREW){
            if(f!=null && f.level()==l && f.isAlive() && !f.isRemoved() && f.onDeck && f.deckShip!=null && f.deckShip.id==ship.id)
                onDeckAlive++;
        }
        // Current dying Folk may still sit in DECK_CREW until next sync; clamp onDeckAlive to totalAlive
        onDeckAlive=Math.min(onDeckAlive,totalAlive);
        int belowDeck=Math.max(0,totalAlive-onDeckAlive);
        String text;
        if(totalAlive<=0){
            text="⚓ 「"+ship.name()+"」舰上守军已全灭！";
        }else{
            text="⚔ 「"+ship.name()+"」剩余敌船员 "+totalAlive+" 名（甲板 "+onDeckAlive+" · 底舱预备 "+belowDeck+"）";
        }
        var msg=net.minecraft.network.chat.Component.literal(text);
        for(var sp:observers)sp.displayClientMessage(msg,true);
    }

    private static boolean wasAttacked(Folk f){
        var attacker=f.getLastHurtByMob();
        return attacker!=null && f.tickCount-f.getLastHurtByMobTimestamp()<130 && f.hostile(attacker);
    }

    private static void castFromDeck(Folk caster,List<LivingEntity> candidates){
        double reach=Math.max(14,caster.astralReach());
        double monsterReach=38.0;
        double nearest=monsterReach*monsterReach;
        net.minecraft.world.entity.LivingEntity target=null;
        for(var enemy:candidates){
            if(enemy==caster || !enemy.isAlive())continue;
            boolean isMon=Monsters.isMonster(enemy);
            double cap=isMon?monsterReach:reach;
            double distance=caster.distanceToSqr(enemy);
            if(distance>cap*cap || distance>=nearest || !caster.hostile(enemy) || !caster.hasLineOfSight(enemy))continue;
            target=enemy;
            nearest=distance;
        }
        int ePath=caster.effectiveMysticPath();
        if(target!=null && Monsters.isMonster(target) && nearest>reach*reach && caster.level() instanceof ServerLevel sl){
            caster.lookAt(Anchor.EYES,target.getEyePosition());
            caster.deckFacing=caster.getYRot();
            caster.castSeaMonsterSpell(sl,target);
            return;
        }
        if(target!=null || ePath==0 || ePath==2 || ePath==5 || ePath==7 || ePath==10){
            if(target==null || caster.drill.ready(caster,target))caster.castAstral(target,10);
        }
    }

    private static void deckCombat(ServerLevel level,Folk marine,List<LivingEntity> candidates,boolean boarding,long time,double boardMult,Mob seaMonster){
        boolean ranged=armedRanged(marine) || BattleDrill.gun(marine.companionAlternate);
        boolean hasRelic=!marine.equippedRelic.isEmpty();
        if(!ranged && !boarding && !hasRelic && seaMonster==null && time%20!=0)return;
        double reach=ranged?48:(seaMonster!=null || hasRelic)?38:boarding?8:3.2;
        if(ranged && marine.getMainHandItem().getItem() instanceof Firearms.GunItem gun)reach=Math.min(reach,Math.max(gun.range,36));
        double nearest=reach*reach;
        net.minecraft.world.entity.LivingEntity target=null;
        for(var enemy:candidates){
            if(enemy==marine || !enemy.isAlive())continue;
            double distance=marine.distanceToSqr(enemy);
            if(distance>=nearest || !marine.hostile(enemy) || !marine.hasLineOfSight(enemy))continue;
            target=enemy;
            nearest=distance;
        }
        if(target==null && seaMonster!=null && seaMonster.isAlive() && marine.distanceToSqr(seaMonster)<=reach*reach
            && (marine.hasLineOfSight(seaMonster) || seaMonster.getY()+seaMonster.getBbHeight()>=IslandLayout.SEA_LEVEL-2.5)){
            target=seaMonster;
            nearest=marine.distanceToSqr(seaMonster);
        }
        marine.setTarget(target);
        if(target==null){marine.drill.ready(marine,null);marine.drill.arm(marine,null);return;}

        if(!marine.drill.ready(marine,target) || marine.drill.arm(marine,target))return;
        marine.tryUseMysticConsumable(level,target);
        ranged=BattleDrill.gun(marine.getMainHandItem());
        // 2.8.0 Relic-bearing deck defenders unleash ranged Relic counter-strikes!
        if(hasRelic && time>=marine.nextRelicTick && marine.hasLineOfSight(target)){
            marine.lookAt(Anchor.EYES,target.getEyePosition());
            marine.deckFacing=marine.getYRot();
            if(Relics.npcUseRangedRelic(level,marine,target)){
                marine.nextRelicTick=time+140;
            }
        }
        boolean isMon=Monsters.isMonster(target);
        if(!ranged && isMon && nearest>3.2*3.2){
            // Bow defenders without firearms throw deck harpoons / volley sea monsters!
            marine.lookAt(Anchor.EYES,target.getEyePosition());
            marine.deckFacing=marine.getYRot();
            marine.setYHeadRot(marine.getYRot());
            marine.setYBodyRot(marine.getYRot());
            if(marine.effectiveMysticPath()>=0 && marine.astralReady(time))marine.castSeaMonsterSpell(level,target);
            else marine.fireDeckHarpoon(level,target);
            return;
        }
        if(!ranged && (nearest>3.2*3.2 || marine.tickCount<marine.nextHit))return;
        if(marine.mystic)marine.tryUseMysticConsumable(level,target);
        marine.drill.supply(marine,level,target);
        if(ranged){
            marine.lookAt(Anchor.EYES,target.getEyePosition());
            marine.deckFacing=marine.getYRot();
            marine.setYHeadRot(marine.getYRot());
            marine.setYBodyRot(marine.getYRot());
            if(marine.tickCount>=marine.nextHit && marine.clearShot(target))marine.fireAt(target);
        }else {
            marine.lookAt(Anchor.EYES,target.getEyePosition());
            marine.deckFacing=marine.getYRot();
            marine.nextHit=marine.tickCount+20;
            marine.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
            var attack=marine.getAttribute(Attributes.ATTACK_DAMAGE);
            if(attack==null || boardMult==1)marine.doHurtTarget(target);
            else{
                attack.addTransientModifier(new AttributeModifier(BOARDING_COMMAND,boardMult-1,AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
                try{marine.doHurtTarget(target);}
                finally{attack.removeModifier(BOARDING_COMMAND);}
            }
        }
    }

    static void applyNpcMysticProfile(Folk f,CompoundTag s,boolean pirate){
        f.mystic=true;
        f.mysticPath=Math.clamp(s.getInt("path"),0,Arcana.PATHS.length-1);
        f.mysticTier=Math.clamp(s.getInt("mysticTier"),1,3);
        Arcana.applyFolkStats(f,s);
        f.applyMysticPassives();
        f.setCustomName(net.minecraft.network.chat.Component.literal("★ "+s.getString("name"))
            .withStyle(pirate?net.minecraft.ChatFormatting.RED:net.minecraft.ChatFormatting.LIGHT_PURPLE));
        f.setCustomNameVisible(true);
        f.syncAura();
    }

    /**
     * Releases surviving crewmen overboard into the sea when a ship sinks (pure water-survival, shore rout & combat).
     * Player crew swim toward their captain or nearby friendly vessels to auto-reboard;
     * NPC crew flee swimming toward the nearest island/horizon while armed raiders & Mystics fight back in the water.
     */
    static int abandonShip(ServerLevel l,Keel ship,List<CompoundTag> crew){
        if(ship==null)return 0;
        var tag=ship.tag;
        boolean owned=tag.hasUUID("owner");
        UUID ownerId=owned?tag.getUUID("owner"):null;
        long now=l.getGameTime();
        Vec3 center=ship.position();

        // Map any currently projected deck Folk on this sinking ship by their key
        var onShipEntities=new HashMap<String,Folk>();
        int worldCastaways=0;
        for(Folk f:new ArrayList<>(Folk.ALL_LIVE)){
            if(f==null || !f.isAddedToLevel() || f.isRemoved() || !f.isAlive() || f.level()!=l)continue;
            if(f.castaway && f.captain==null)worldCastaways++;
            if(f.deckShip!=null && f.deckShip.id==ship.id){
                onShipEntities.put(f.key,f);
            }
        }

        // Compute escape swim direction for NPC survivors (toward nearest island/shore, or away from nearest attacker/player)
        double escapeX=center.x+160,escapeZ=center.z;
        if(!owned){
            var chart=WorldChart.of(l.getSeed());
            var nearSite=chart.at((int)center.x,(int)center.z);
            if(nearSite==null)nearSite=chart.nearestPort(center.x,center.z,850.0);
            if(nearSite!=null){
                escapeX=nearSite.x();escapeZ=nearSite.z();
            }else{
                var p=l.getNearestPlayer(center.x,center.y,center.z,160.0,false);
                if(p!=null){
                    double dx=center.x-p.getX(),dz=center.z-p.getZ();
                    double len=Math.max(1.0,Math.hypot(dx,dz));
                    escapeX=center.x+(dx/len)*180.0;
                    escapeZ=center.z+(dz/len)*180.0;
                }
            }
        }

        if(owned){
            for(var m:crew)disembark(m);
        }

        // Prioritize Mystics & surviving crew up to a clean per-ship cap
        var survivors=new ArrayList<CompoundTag>();
        for(var s:crew)if(s.getInt("hp")>0)survivors.add(s);
        survivors.sort(Comparator.comparingInt((CompoundTag u)->u.getBoolean("mystic")?0:1));

        int cap=owned?Math.min(10,survivors.size()):Math.min(7,Math.max(0,Math.min(survivors.size(),28-worldCastaways)));
        int released=0;
        double radius=Math.max(2.5,tag.getInt("width")*0.42);
        for(int i=0;i<survivors.size();i++){
            var s=survivors.get(i);
            long id=s.getLong("id");
            String oldKey=(owned?"u:":"n:"+ship.id+":")+id;
            Folk f=onShipEntities.remove(oldKey);
            if(i>=cap){
                if(f!=null)f.discard();
                continue;
            }
            double ang=(Math.TAU*i/Math.max(1,cap))+(l.random.nextDouble()-0.5)*0.45;
            double dist=1.6+l.random.nextDouble()*radius;
            double wx=f!=null?f.getX():(center.x+Math.cos(ang)*dist);
            double wz=f!=null?f.getZ():(center.z+Math.sin(ang)*dist);
            double wy=IslandLayout.SEA_LEVEL-0.42;

            if(f==null){
                if(!l.hasChunkAt(BlockPos.containing(wx,wy,wz)))continue;
                f=new Folk(Folk.TYPE.get(),l);
                if(owned)f.captain=ownerId;
                var roleJob=owned?Folk.Job.TROOP:tag.getInt("kind")==4?Folk.Job.FISH:ship.pirate()?Folk.Job.BANDIT:
                    (tag.getInt("kind")==2 && !s.getBoolean("mystic") ? Folk.Job.CITIZEN : Folk.Job.GUARD);
                f.dress(roleJob,Troops.style(s),s.getString("name"),s.getInt("tier"),s.getInt("line"),id);
                if(owned)Campaign.applyCompanionProfile(l,f,s);
                else if(s.getBoolean("mystic"))applyNpcMysticProfile(f,s,ship.pirate());
                f.trait=s.getInt("trait");
                f.setHealth(Math.max(2f,f.getMaxHealth()*s.getInt("hp")/100f));
                f.moveTo(wx,wy,wz,l.random.nextFloat()*360f,0);
                f.key=owned?oldKey:("castaway:"+ship.id+":"+id);
                if(!l.addFreshEntity(f))continue;
            }else{
                DECK_CREW.remove(f);
                f.onDeck=false;
                f.deckShip=null;
                f.boardTargetShip=null;
                f.boardRoute.clear();
                f.deckFreeRoam=false;
                f.setNoGravity(false);
                f.setNoAi(false);
                f.noPhysics=false;
                f.syncDeckState(false);
                if(!owned)f.key="castaway:"+ship.id+":"+id;
                f.setPos(wx,wy,wz);
            }
            f.atSea=owned?null:s;
            f.castaway=true;
            f.castawayUntil=now+(owned?1800L:(1100L+l.random.nextInt(400)));
            if(owned){
                var ownerPlayer=l.getPlayerByUUID(ownerId);
                f.order=ownerPlayer!=null?ownerPlayer.blockPosition():BlockPos.containing(wx,IslandLayout.SEA_LEVEL,wz);
                f.mode="follow";
            }else{
                f.castawayGoalX=escapeX+(l.random.nextDouble()-0.5)*16.0;
                f.castawayGoalZ=escapeZ+(l.random.nextDouble()-0.5)*16.0;
                f.home=BlockPos.containing(f.castawayGoalX,IslandLayout.SEA_LEVEL+1,f.castawayGoalZ);
                boolean fighter=f.mystic || f.astralPath>=0 || ship.pirate() || tag.getInt("kind")==3;
                f.mode=fighter?(f.mystic || armedRanged(f) ? "free" : "follow"):"retreat";
                f.order=f.home;
            }
            f.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.WATER_BREATHING,1600,0,false,false));
            double pushX=Math.cos(ang)*0.22,pushZ=Math.sin(ang)*0.22;
            f.setDeltaMovement(pushX,0.12,pushZ);
            f.hurtMarked=true;
            l.sendParticles(net.minecraft.core.particles.ParticleTypes.SPLASH,wx,IslandLayout.SEA_LEVEL+0.2,wz,14,0.45,0.2,0.45,0.12);
            released++;
        }
        // Discard any remaining unpicked deck entities on the sunken hull
        for(Folk leftover:onShipEntities.values())leftover.discard();
        ship.tickCrew=null;
        return released;
    }

    /** Keeps overboard castaways active while swimming/fighting, fades escaped NPC swimmers, and auto-reboards player sailors onto nearby friendly ships. */
    static void tickCastaways(ServerLevel l,List<Keel> allShips,Map<String,Folk> live,Set<String> active){
        long now=l.getGameTime();
        var data=Campaign.get(l);
        var notifiedOwners=new HashSet<UUID>();
        for(var f:live.values()){
            if(f==null || !f.isAlive() || f.onDeck)continue;
            if(!f.castaway && (f.captain==null || !f.isInWater()))continue;
            // 1. Player overboard warband sailors swimming near an owned ship automatically climb aboard!
            if(f.captain!=null && f.isInWater() && f.key.startsWith("u:")){
                for(var ally:allShips){
                    if(ally.tag.getBoolean("wreck") || !ally.tag.hasUUID("owner") || !f.captain.equals(ally.tag.getUUID("owner")))continue;
                    double boardDist=ally.tag.getInt("length")*0.55+6.5;
                    if(ally.position().distanceToSqr(f.position())>boardDist*boardDist)continue;
                    var aboard=crew(ally);
                    if(aboard.size()>=ally.tag.getInt("cap"))continue;
                    var hero=data.hero(f.captain);
                    long uid;
                    try{uid=Long.parseLong(f.key.substring(2));}catch(NumberFormatException ex){break;}
                    var unit=Campaign.find(hero,uid);
                    if(unit!=null && unit.getInt("ship")==0 && unit.getInt("hp")>0){
                        unit.putInt("ship",ally.id);
                        ally.tickCrew=null;
                        data.setDirty();
                        active.remove(f.key);
                        f.discard();
                        if(notifiedOwners.add(f.captain) && l.getPlayerByUUID(f.captain) instanceof ServerPlayer sp){
                            Campaign.msg(sp,"⚓ 落水船员已游抵并重新登上「"+ally.name()+"」！");
                        }
                    }
                    break;
                }
                continue;
            }
            // 2. NPC shipwreck castaways swim away / fight in water, then fade out on timeout, distance, or reaching shore out of sight
            if(f.castaway && f.captain==null && f.key.startsWith("castaway:")){
                if(now>=f.castawayUntil)continue;
                if(!l.players().isEmpty() && !l.hasNearbyAlivePlayer(f.getX(),f.getY(),f.getZ(),128))continue;
                if(!f.isInWater() && f.onGround() && !l.players().isEmpty() && !l.hasNearbyAlivePlayer(f.getX(),f.getY(),f.getZ(),26))continue;
                active.add(f.key);
            }
        }
    }
}
