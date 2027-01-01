package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import cn.archipelago.Armada.ShipClass;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;

final class ShipBlueprints {
    static final int STARCREST_TYPE = 46;
    private static final String BLUEPRINTS="shipBlueprints";
    private static final double TALK_RANGE=8;

    static boolean requiresBlueprint(int type){return type>=4;}

    static boolean unlocked(ServerPlayer p,int type){
        if(type==STARCREST_TYPE)return hasStarcrest(Campaign.get(p.serverLevel()).hero(p.getUUID()));
        return p.isCreative() || !requiresBlueprint(type)
            || owns(Campaign.get(p.serverLevel()).hero(p.getUUID()),type);
    }

    private static boolean owns(CompoundTag hero,int type){
        for(int unlocked:unlockedTypes(hero))if(unlocked==type)return true;
        return false;
    }

    static boolean unlock(ServerLevel l,UUID playerId,int type){
        if(type==STARCREST_TYPE || !requiresBlueprint(type) || type>=6 && Armada.plan(type)==null)return false;
        var campaign=Campaign.get(l);
        var hero=campaign.hero(playerId);
        var types=unlockedTypes(hero);
        for(int unlocked:types)if(unlocked==type)return false;
        types=Arrays.copyOf(types,types.length+1);
        types[types.length-1]=type;
        hero.putIntArray(BLUEPRINTS,types);
        campaign.setDirty();
        return true;
    }

    static void giveStarter(CompoundTag hero){
        // Record the freely available starter design without bypassing any research.
        if(unlockedTypes(hero).length==0)hero.putIntArray(BLUEPRINTS,new int[]{0});
    }

    static void unlockStarcrest(CompoundTag hero){
        if(hasStarcrest(hero))return;
        int[] types=unlockedTypes(hero);
        types=Arrays.copyOf(types,types.length+1);
        types[types.length-1]=STARCREST_TYPE;
        hero.putIntArray(BLUEPRINTS,types);
    }

    static boolean hasStarcrest(CompoundTag hero){return owns(hero,STARCREST_TYPE);}

    static int[] unlockedTypes(CompoundTag hero){return hero.getIntArray(BLUEPRINTS);}

    static String shipTitle(int type){
        if(type==STARCREST_TYPE)return Armada.plan(type).name();
        if(type>=0 && type<Slipway.NAMES.length)return Slipway.NAMES[type];
        var plan=Armada.plan(type);
        return plan==null?"未知舰船":plan.nation()+" · "+plan.name();
    }

    static int exchangeRep(int type){
        if(type==4)return 80;
        if(type==5)return 135;
        var plan=Armada.plan(type);
        return plan==null?0:switch(plan.shipClass()){
            case SMALL->40;case MEDIUM->85;case CRUISER->145;case FLAGSHIP->240;
        };
    }

    static int exchangeSilver(int type){
        if(type==4)return 580;
        if(type==5)return 1350;
        var plan=Armada.plan(type);
        return plan==null?0:switch(plan.shipClass()){
            case SMALL->420;case MEDIUM->950;case CRUISER->2200;case FLAGSHIP->4800;
        };
    }

    static int onEnemyShipSunk(ServerLevel l,ServerPlayer killer,Keel sunk){
        var nation=sunk.nation();
        if(killer==null || killer.serverLevel()!=l || nation==null || nation==HarborStyle.WILD
            || sunk.tag.getBoolean("exercise") || sunk.tag.getBoolean("blueprintRolled"))return -1;
        var realms=Realms.get(l);
        var faction=realms.faction(killer.getUUID());
        if(faction==nation || sunk.own(killer) || !sunk.pirate()
            && !realms.playerAtWar(killer.getUUID(),nation) && !realms.hostileAtSea(faction,nation)
            && !CorsairWay.isBlackFlagRaised(l,killer.getUUID()))return -1;

        var campaign=Campaign.get(l);
        var hero=campaign.hero(killer.getUUID());
        var missing=new ArrayList<Integer>();
        for(var shipClass:ShipClass.values()){
            int type=Armada.type(nation,shipClass);
            if(type>=0 && !owns(hero,type))missing.add(type);
        }
        if(missing.isEmpty())return -1;

        var shipClass=Navigation.shipClass(sunk);
        int chance=switch(shipClass){case SMALL->22;case MEDIUM->28;case CRUISER->36;case FLAGSHIP->60;};
        sunk.tag.putBoolean("blueprintRolled",true);
        campaign.setDirty();
        if(l.random.nextInt(100)>=chance)return -1;
        int preferred=Armada.type(nation,shipClass);
        int type=missing.contains(preferred)?preferred:missing.get(l.random.nextInt(missing.size()));
        if(!unlock(l,killer.getUUID(),type))return -1;
        learned(killer,type,"缴获舰船图纸：");
        return type;
    }

    private static boolean lordAt(Folk lord,HarborStyle nation){
        if(lord.site==null || !lord.isAlive() || lord.job!=Folk.Job.LORD && lord.job!=Folk.Job.RULER)return false;
        var l=(ServerLevel)lord.level();
        var owner=Realms.get(l).owner(WorldChart.of(l.getSeed()),lord.site);
        return owner!=null && owner.flag()==nation && (lord.job!=Folk.Job.RULER || lord.style==nation);
    }

    static void addLordExchangeRow(Bulletin view,ServerPlayer p,Folk lord,WorldChart.Nation national){
        if(national!=null && Realms.get(p.serverLevel()).faction(p.getUUID())==national.flag()
            && lord.level()==p.serverLevel() && lordAt(lord,national.flag())){
            view.add("兑换本国舰船图纸","轻型快艇 / 中型护航舰 / 巡洋舰 / 旗舰","bp menu "+national.id());
        }
    }

    static void openLordMenu(ServerPlayer p,HarborStyle nation){
        var l=p.serverLevel();
        if(nation==null || nation==HarborStyle.WILD || Realms.get(l).faction(p.getUUID())!=nation)return;
        var hero=Campaign.get(l).hero(p.getUUID());
        var view=new Bulletin("本国舰船图纸","声望 "+hero.getInt("rep")+" · 银币 "+hero.getInt("silver"));
        for(var shipClass:ShipClass.values()){
            int type=Armada.type(nation,shipClass);
            if(type<0)continue;
            boolean known=owns(hero,type);
            view.add(shipTitle(type),known?"已掌握":"声望≥"+exchangeRep(type)+" · "+exchangeSilver(type)+" 银币",
                known?"":"bp lord "+type);
        }
        view.open(p);
    }

    static List<Integer> blackMarketOffers(ServerLevel l,Site site){
        if(site==null || site.resource() || site.style()!=HarborStyle.CORSAIR && site.style()!=HarborStyle.NEUTRAL)return List.of();
        long day=Exchange.tradingDay(l);
        long daySeed=SeaTerrain.mix(l.getSeed(),(int)day,(int)(day>>>32));
        var random=new Random(SeaTerrain.mix(daySeed,site.x(),site.z()));
        if(random.nextInt(10)>=3)return List.of();
        var pool=new ArrayList<>(List.of(4,5));
        for(int i=0;i<Armada.plans().length;i++)if(!Armada.plans()[i].flagship())pool.add(i+6);
        int first=pool.remove(random.nextInt(pool.size()));
        return random.nextBoolean()?List.of(first):List.of(first,pool.get(random.nextInt(pool.size())));
    }

    static int blackMarketPrice(int type){return (exchangeSilver(type)*135+50)/100;}

    static int route(ServerPlayer p,String[] args){
        if(args.length<3 || !args[0].equals("bp") || !p.isAlive() || p.isSpectator())return 0;
        var l=p.serverLevel();
        var faction=Realms.get(l).faction(p.getUUID());
        try {
            switch(args[1]){
                case "menu" -> {
                    var nation=HarborStyle.CODEC.byName(args[2]);
                    if(args.length!=3 || nation==null || faction!=nation || !nearLord(p,nation))return 0;
                    openLordMenu(p,nation);
                    return 1;
                }
                case "lord" -> {
                    int type=Integer.parseInt(args[2]);
                    if(type==STARCREST_TYPE)return 0;
                    var plan=Armada.plan(type);
                    if(args.length!=3 || plan==null || faction!=plan.style() || !nearLord(p,faction))return 0;
                    if(!purchase(p,type,exchangeRep(type),exchangeSilver(type)))return 0;
                    openLordMenu(p,faction);
                    return 1;
                }
                case "market" -> {
                    if(args.length!=4)return 0;
                    int type=Integer.parseInt(args[3]);
                    var site=WorldChart.of(l.getSeed()).portNear(p.getBlockX(),p.getBlockZ());
                    if(site==null || !site.key().equals(args[2]) || !blackMarketOffers(l,site).contains(type))return 0;
                    boolean shop=!l.getEntitiesOfClass(Folk.class,p.getBoundingBox().inflate(TALK_RANGE),
                        f->f.job==Folk.Job.TRADE && f.isAlive() && f.site!=null && f.site.key().equals(site.key())
                            && p.distanceToSqr(f)<=TALK_RANGE*TALK_RANGE).isEmpty();
                    return shop && purchase(p,type,0,blackMarketPrice(type))?1:0;
                }
                default -> {return 0;}
            }
        } catch(NumberFormatException e){return 0;}
    }

    private static boolean nearLord(ServerPlayer p,HarborStyle nation){
        return !p.serverLevel().getEntitiesOfClass(Folk.class,p.getBoundingBox().inflate(TALK_RANGE),
            f->p.distanceToSqr(f)<=TALK_RANGE*TALK_RANGE && lordAt(f,nation)).isEmpty();
    }

    private static boolean purchase(ServerPlayer p,int type,int reputation,int price){
        var l=p.serverLevel();
        var hero=Campaign.get(l).hero(p.getUUID());
        if(owns(hero,type)){Campaign.msg(p,"这张图纸已经掌握。");return false;}
        if(reputation>0 && !p.isCreative() && hero.getInt("rep")<reputation){
            Campaign.msg(p,"兑换这张图纸需要 "+reputation+" 点声望。");
            return false;
        }
        if(!Campaign.pay(p,hero,price) || !unlock(l,p.getUUID(),type))return false;
        learned(p,type,"已掌握舰船图纸：");
        return true;
    }

    private static void learned(ServerPlayer p,int type,String message){
        p.playNotifySound(SoundEvents.PLAYER_LEVELUP,SoundSource.PLAYERS,0.75f,1.1f);
        Campaign.msg(p,message+shipTitle(type));
    }
}
