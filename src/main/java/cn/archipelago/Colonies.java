package cn.archipelago;

import cn.archipelago.Folk.Job;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Nation;
import cn.archipelago.WorldChart.Site;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

import java.util.*;
import java.util.function.Predicate;

import static cn.archipelago.IslandLayout.PLAZA_Y;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static net.minecraft.commands.Commands.*;
import static net.minecraft.world.level.block.Blocks.*;

/** Player-founded island cities. Colony NBT owns their people, money and war state. */
@EventBusSubscriber(modid=Archipelago.ID)
public final class Colonies extends SavedData {
    static final int DEED_COST=8500, MAX_LEVEL=4;
    private static final String CITIZEN_KEY="colony:", GARRISON_KEY="cgarrison:", RAID_KEY="cpunitive:";
    private static final int PRESENCE_RANGE=144;
    private static final int TRUCE_DAYS=7;
    private static final int DEFENSE_INTERVAL=100;
    private static final int CHUNKS_PER_BUILD=2;
    private static final int SOUTH_PORT_OFFSET=99;

    private record Tier(String name,int radius,int shops,int houses,int popCap,int cost,int prosperity) {}
    private static final List<Tier> TIERS=List.of(
        new Tier("垦荒港镇",36,1,2,24,3600,25),
        new Tier("商埠良港",52,3,4,56,7500,55),
        new Tier("自治港城",68,5,7,105,15000,85),
        new Tier("霸主王城",86,7,11,180,0,0)
    );
    private static Tier tier(int level){return TIERS.get(Math.clamp(level,1,MAX_LEVEL)-1);}
    static int radiusForLevel(int lv){return tier(lv).radius();}
    static int shopsForLevel(int lv){return tier(lv).shops();}
    static int upgradeCost(int curLv){return tier(curLv).cost();}
    static int upgradeProsperityReq(int curLv){return tier(curLv).prosperity();}
    static int dailyTax(int level,int prosperity){
        return Math.max(45,(int)Math.round((45+level*65)*(0.55+prosperity/60.0)));
    }

    private final CompoundTag root;
    private Colonies(){this(new CompoundTag());}
    private Colonies(CompoundTag root){this.root=root;}
    static Colonies get(ServerLevel l){
        return l.getDataStorage().computeIfAbsent(new Factory<>(Colonies::new,(tag,lookup)->new Colonies(tag)),
            "archipelago_colonies");
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup){return root.copy();}
    CompoundTag colony(String siteKey){return root.getCompound(siteKey);}
    static BlockPos southPort(Site site){return point(site,0,0,SOUTH_PORT_OFFSET);}

    static Nation nearestSeller(WorldChart chart,Site frontier){
        return chart.capitals.stream().filter(site->site.style()!=ASTRAL)
            .min(Comparator.comparingLong(site->{
                long dx=site.x()-frontier.x(),dz=site.z()-frontier.z();
                return dx*dx+dz*dz;
            })).orElseThrow().founder();
    }
    private static Site frontier(ServerLevel l,String key){
        for(var site:WorldChart.of(l.getSeed()).frontiers)if(site.key().equals(key))return site;
        return null;
    }
    private static boolean owns(CompoundTag colony,UUID player){
        return colony.hasUUID("owner") && colony.getUUID("owner").equals(player);
    }
    static boolean isOwnedBy(ServerLevel l,Folk f,UUID player){
        if(l==null || f==null || player==null)return false;
        if(!f.key.startsWith(CITIZEN_KEY) && !f.key.startsWith(GARRISON_KEY))return false;
        String sk=siteKey(f.key);
        return owns(get(l).colony(sk),player);
    }
    static int[] playerColonyStats(ServerLevel l,UUID player){
        if(l==null || player==null)return new int[]{0,0};
        var data=get(l);
        int count=0,maxLv=0;
        for(var site:WorldChart.of(l.getSeed()).frontiers){
            var col=data.colony(site.key());
            if(owns(col,player)){
                count++;
                maxLv=Math.max(maxLv,Math.max(1,col.getInt("level")));
            }
        }
        return new int[]{count,maxLv};
    }
    private static CompoundTag owned(ServerPlayer p,String key){
        var colony=get(p.serverLevel()).colony(key);
        if(frontier(p.serverLevel(),key)!=null && owns(colony,p.getUUID()) && !p.isSpectator())return colony;
        Campaign.msg(p,"此操作需要领地所有权。");
        return null;
    }
    private static HarborStyle style(CompoundTag colony){
        return HarborStyle.CODEC.byName(colony.getString("style"),NEUTRAL);
    }
    private static boolean near(ServerPlayer p,Site site,int distance){
        double dx=p.getX()-site.x(),dz=p.getZ()-site.z();
        return p.isAlive() && !p.isSpectator() && dx*dx+dz*dz<=distance*distance;
    }
    static void telegraph(ServerLevel l,String category,String message,UUID actor){
        Exchange.get(l).pushNews(l,category,message,-1,0,-1,0,true,actor);
    }

    private static boolean buy(ServerPlayer p,String key,String customName){
        var l=p.serverLevel();
        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.COLONY_OR_ESTATE))return false;
        var site=frontier(l,key);
        var data=get(l);
        if(site==null || data.root.contains(key) || p.isSpectator()){
            Campaign.msg(p,"这座岛没有可购买的地契。");return false;
        }
        var campaign=Campaign.get(l);
        if(!Campaign.pay(p,campaign.hero(p.getUUID()),DEED_COST))return false;
        var seller=nearestSeller(WorldChart.of(l.getSeed()),site);
        var realms=Realms.get(l);
        var oldFaction=realms.faction(p.getUUID());
        var colony=Campaign.section(data.root,key);
        colony.putUUID("owner",p.getUUID());
        colony.putString("style",(oldFaction==null?seller.flag():oldFaction).getSerializedName());
        colony.putInt("level",1);
        colony.putInt("builtLevel",0);
        colony.putInt("population",6);
        colony.putLong("lastDay",Exchange.tradingDay(l));
        colony.put("garrison",new ListTag());
        if(!p.isCreative())creditNation(l,seller.flag(),DEED_COST,0);
        campaign.setDirty();
        realms.foundIndependent(l,p,customName);
        colony.putString("name",realms.independentName(p.getUUID()));
        data.setDirty();
        buildModularTier(l,site,1,style(colony));
        Campaign.msg(p,"已向"+seller.name()+"购得「"+site.name()+"」地契，垦荒港镇开始施工。");
        return true;
    }
    private static void creditNation(ServerLevel l,HarborStyle style,int silver,int supplies){
        var polity=Polity.get(l);
        polity.ledger(style).change(silver,supplies,0,0);
        polity.setDirty();
    }
    private static boolean upgrade(ServerPlayer p,String key){
        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.COLONY_OR_ESTATE))return false;
        var colony=owned(p,key);
        if(colony==null)return false;
        if(colony.getCompound("punitive").getInt("strength")>0){
            Campaign.msg(p,"领地正遭讨伐军进攻，请先击退敌军或议和后再扩建城市。");return false;
        }
        int level=colony.getInt("level");
        if(level>=MAX_LEVEL || colony.getInt("builtLevel")!=level || colony.getInt("prosperity")<upgradeProsperityReq(level)){
            Campaign.msg(p,"请确认城市未达最高级、当前工程已完工且繁荣度满足升级要求。");return false;
        }
        var l=p.serverLevel();
        var campaign=Campaign.get(l);
        if(!Campaign.pay(p,campaign.hero(p.getUUID()),upgradeCost(level)))return false;
        colony.putInt("level",level+1);
        colony.putInt("builtLevel",level);
        campaign.setDirty();
        get(l).setDirty();
        buildModularTier(l,frontier(l,key),level+1,style(colony));
        Campaign.msg(p,"已开工扩建「"+tier(level+1).name()+"」。");
        return true;
    }
    private static boolean collect(ServerPlayer p,String key){
        var colony=owned(p,key);
        if(colony==null)return false;
        var l=p.serverLevel();
        var campaign=Campaign.get(l);
        var hero=campaign.hero(p.getUUID());
        int amount=Math.min(colony.getInt("treasury"),Integer.MAX_VALUE-hero.getInt("silver"));
        if(amount<=0){Campaign.msg(p,"公库没有可领取的银币。");return false;}
        Campaign.inc(hero,"silver",amount);
        Campaign.inc(colony,"treasury",-amount);
        campaign.setDirty();
        get(l).setDirty();
        Campaign.msg(p,"领取领地税收 "+amount+" 银币。");
        return true;
    }

    static int garrisonCount(CompoundTag colony){return garrison(colony).size();}
    private static ListTag garrison(CompoundTag colony){return colony.getList("garrison",Tag.TAG_COMPOUND);}
    static boolean depositGarrison(ServerPlayer p,String siteKey){
        var colony=owned(p,siteKey);
        if(colony==null)return false;
        var l=p.serverLevel();
        var campaign=Campaign.get(l);
        var roster=Campaign.roster(campaign.hero(p.getUUID()));
        for(int i=roster.size()-1;i>=0;i--){
            var unit=roster.getCompound(i);
            if(unit.getInt("ship")!=0 || unit.getInt("hp")<=0)continue;
            var deployed=findFolk(l,p.getBoundingBox().inflate(PRESENCE_RANGE),"u:"+unit.getLong("id"));
            if(deployed!=null && (!deployed.isAlive() || deployed.onDeck || Sparring.busy(deployed)))continue;
            if(deployed!=null){saveHealth(unit,deployed);deployed.discard();}
            garrison(colony).add(roster.remove(i));
            campaign.setDirty();
            get(l).setDirty();
            Campaign.msg(p,unit.getString("name")+" 已派驻领地。");
            return true;
        }
        Campaign.msg(p,"战团中没有已下船且健康的士兵或随从。");
        return false;
    }
    static boolean recallGarrison(ServerPlayer p,String siteKey){
        var colony=owned(p,siteKey);
        if(colony==null)return false;
        var units=garrison(colony);
        if(units.isEmpty()){Campaign.msg(p,"领地当前没有驻军。");return false;}
        var l=p.serverLevel();
        var campaign=Campaign.get(l);
        var hero=campaign.hero(p.getUUID());
        var bounds=new AABB(point(frontier(l,siteKey),0,0,0)).inflate(PRESENCE_RANGE);
        for(int i=units.size()-1;i>=0;i--){
            var unit=units.getCompound(i);
            boolean full=unit.getBoolean("mystic")?Campaign.mysticCount(hero)>=Campaign.mysticCap(hero)
                :Campaign.regularCount(hero)>=Campaign.regularCap(hero);
            if(full)continue;
            var projected=findFolk(l,bounds,garrisonKey(siteKey,unit));
            if(projected!=null){saveHealth(unit,projected);projected.discard();}
            unit.putString("order","follow");
            Campaign.roster(hero).add(units.remove(i));
            campaign.setDirty();
            get(l).setDirty();
            Campaign.msg(p,unit.getString("name")+" 已归队。");
            return true;
        }
        Campaign.msg(p,"战团相应编制已满。");
        return false;
    }
    private static String garrisonKey(String key,CompoundTag unit){return GARRISON_KEY+key+":"+unit.getLong("id");}
    private static Folk findFolk(ServerLevel l,AABB bounds,String key){
        return l.getEntitiesOfClass(Folk.class,bounds,f->f.key.equals(key)).stream().findFirst().orElse(null);
    }
    private static void saveHealth(CompoundTag unit,Folk f){
        unit.putInt("hp",Math.clamp(Math.round(f.getHealth()*100/f.getMaxHealth()),1,100));
    }

    static void commands(RegisterCommandsEvent event){
        event.getDispatcher().register(colonyCommand());
        event.getDispatcher().register(literal("crew").then(colonyCommand()));
    }
    private static LiteralArgumentBuilder<CommandSourceStack> colonyCommand(){
        var command=literal("colony");
        command.then(literal("open").executes(c->route(c.getSource().getPlayerOrException(),new String[]{"colony","open"})));
        for(String action:List.of("buy","view","upgrade","collect","deposit","recall","defend","peace")){
            var key=argument("siteKey",StringArgumentType.word()).executes(c->route(c.getSource().getPlayerOrException(),
                new String[]{"colony",action,StringArgumentType.getString(c,"siteKey")}));
            if(action.equals("buy"))key.then(argument("name",StringArgumentType.greedyString()).executes(c->
                route(c.getSource().getPlayerOrException(),new String[]{"colony",action,
                    StringArgumentType.getString(c,"siteKey"),StringArgumentType.getString(c,"name")})));
            command.then(literal(action).then(key));
        }
        return command;
    }
    static int route(ServerPlayer p,String[] a){
        if(!(p.serverLevel().getChunkSource().getGenerator() instanceof IslandGenerator)){
            Campaign.msg(p,"请在群岛世界中管理领地。");return 0;
        }
        if(a.length>=2 && a[1].equals("open")){openOverview(p);return 1;}
        if(a.length<3){Campaign.msg(p,"请使用 /colony open 打开领地总览。");return 0;}
        String key=a[2];
        if(a[1].startsWith("fief_"))return WorldDirector.handleFiefAction(p,a[1],key)?1:0;
        if(a[1].equals("shop"))return a.length==4 && shopAction(p,key,a[3])?1:0;
        if(a[1].equals("view"))return openColony(p,key)?1:0;
        boolean changed=switch(a[1]){
            case "buy" -> buy(p,key,a.length>3?String.join(" ",Arrays.copyOfRange(a,3,a.length)):"");
            case "upgrade" -> upgrade(p,key);
            case "collect" -> collect(p,key);
            case "deposit" -> depositGarrison(p,key);
            case "recall" -> recallGarrison(p,key);
            case "defend" -> defendPunitiveTickOrStrike(p,key);
            case "peace" -> payPunitivePeace(p,key);
            default -> false;
        };
        if(changed)openColony(p,key);
        return changed?1:0;
    }
    static void openOverview(ServerPlayer p){
        var l=p.serverLevel();
        var chart=WorldChart.of(l.getSeed());
        var data=get(l);
        WorldDirector.settleConqueredFiefs(l);
        var camp=Campaign.get(l);
        var view=new Bulletin("领地与无人岛",Realms.get(l).factionName(l,p.getUUID()));
        Campaign.attachPage(view,p,2,"estate open");
        for(var fief:WorldDirector.playerConqueredSites(l,p.getUUID())){
            var town=camp.town(fief,l);
            int tax=town.getInt("fiefTreasury");
            view.add("🏛 直辖占领 · "+fief.name(),
                "驻军 "+town.getInt("guard")+"/"+WorldDirector.fiefMaxGarrison(fief)
                    +" · 待领税银 "+tax+" 银 · 日税 +"+WorldDirector.fiefDailyTax(l,fief)+" 银",
                "colony fief_view "+fief.key());
        }
        for(var site:chart.frontiers){
            var colony=data.colony(site.key());
            if(owns(colony,p.getUUID()))view.add("我的领地 · "+site.name(),
                colony.getString("name")+" · Lv"+colony.getInt("level"),"colony view "+site.key());
        }
        for(var site:chart.frontiers){
            var colony=data.colony(site.key());
            if(owns(colony,p.getUUID()))continue;
            int level=colony.getInt("level");
            String offer=nearestSeller(chart,site).name()+" · 地契 "+DEED_COST+" 银币";
            view.add(site.name(),level==0?offer+" · 点击购地":colony.getString("name")+" · Lv"+level+" · "+offer,
                "colony "+(level==0?"buy ":"view ")+site.key());
        }
        view.add("战略海图","查看无人岛位置并设定航点","chart").open(p);
    }
    static boolean openColony(ServerPlayer p,String siteKey){
        var l=p.serverLevel();
        var site=frontier(l,siteKey);
        if(site==null){Campaign.msg(p,"未找到该边缘无人岛。");return false;}
        var colony=get(l).colony(siteKey);
        int level=colony.getInt("level");
        var view=new Bulletin(site.name(),level==0?"无主无人岛":colony.getString("name")+" · Lv"+level+" "+tier(level).name());
        Campaign.attachPage(view,p,2,"colony open");
        if(level==0){
            view.add("购买地契",nearestSeller(WorldChart.of(l.getSeed()),site).name()+" · "+DEED_COST+" 银币","colony buy "+siteKey);
        }else{
            var tier=tier(level);
            view.add("城市规模","半径 "+tier.radius()+" · 商铺 "+tier.shops()+" · 民居 "+tier.houses(),"");
            view.add("领地民生","人口 "+colony.getInt("population")+"/"+tier.popCap()
                +" · 繁荣度 "+colony.getInt("prosperity")+"/100 · 驻军 "+garrisonCount(colony),"");
            view.add("公库","存银 "+colony.getInt("treasury")+" · 每日税收 "+dailyTax(level,colony.getInt("prosperity")),"");
            if(colony.getInt("builtLevel")<level)view.add("施工中","离港期间施工队继续建设","");
            else if(placedLevel(colony)<level)view.add("工程竣工","返回领地后分区呈现建筑","");
            var war=colony.getCompound("punitive");
            if(war.getInt("strength")>0)view.add("讨伐警报",nationName(l,attacker(war))+" · 剩余战力 "+war.getInt("strength"),"");
            if(owns(colony,p.getUUID())){
                if(level<MAX_LEVEL)view.add("升级至 Lv"+(level+1),tier.cost()+" 银币 · 繁荣度 ≥ "+tier.prosperity(),"colony upgrade "+siteKey);
                view.add("领取公库税收","","colony collect "+siteKey);
                view.add("派驻战团成员","","colony deposit "+siteKey);
                view.add("召回驻军","","colony recall "+siteKey);
                if(war.getInt("strength")>0){
                    view.add("迎击讨伐军","在岛上亲征，与驻军合力推进","colony defend "+siteKey);
                    view.add("缴纳贡赋议和",tribute(war),"colony peace "+siteKey);
                }
            }
        }
        view.open(p);
        return true;
    }

    static void settleEconomy(ServerLevel l){
        WorldDirector.settleConqueredFiefs(l);
        var data=get(l);
        var chart=WorldChart.of(l.getSeed());
        for(var site:chart.frontiers){
            var colony=data.colony(site.key());
            if(colony.hasUUID("owner"))data.settleThrough(l,chart,site,colony,Exchange.tradingDay(l));
        }
    }
    private void settleThrough(ServerLevel l,WorldChart chart,Site site,CompoundTag colony,long today){
        long lastDay=colony.getLong("lastDay");
        for(long day=lastDay+1;day<=today && day-lastDay<=32;day++){
            settleDay(l,chart,site,colony,day);
            colony.putLong("lastDay",day);
            setDirty();
        }
    }
    static void tick(ServerLevel l,Map<String,Folk> live,Set<String> active){
        var data=get(l);
        long today=Exchange.tradingDay(l);
        var chart=WorldChart.of(l.getSeed());
        for(var site:chart.frontiers){
            var colony=data.colony(site.key());
            if(!colony.hasUUID("owner"))continue;
            var visitors=l.players().stream().filter(p->near(p,site,PRESENCE_RANGE+40)).toList();
            int built=colony.getInt("builtLevel"),level=colony.getInt("level");
            int placed=placedLevel(colony);
            if(!visitors.isEmpty() && placed<level){
                buildModularTier(l,site,placed+1,style(colony));
                placed=placedLevel(colony);
            }
            built=placed;
            data.settleThrough(l,chart,site,colony,today);
            if(!visitors.isEmpty() && built>0)projectPopulation(l,site,colony,built,live,active);
            if(colony.getCompound("punitive").getInt("strength")>0){
                boolean landing=visitors.stream().anyMatch(p->owns(colony,p.getUUID()) && near(p,site,PRESENCE_RANGE));
                var port=southPort(site);
                if(landing || l.hasNearbyAlivePlayer(port.getX(),port.getY(),port.getZ(),PRESENCE_RANGE))
                    projectRaid(l,site,colony,live,active,landing);
            }
        }
    }
    private static void settleDay(ServerLevel l,WorldChart chart,Site site,CompoundTag colony,long day){
        int built=colony.getInt("builtLevel"),level=colony.getInt("level");
        boolean atWar=colony.getCompound("punitive").getInt("strength")>0;
        int guards=garrisonCount(colony);
        int delta=atWar?-6:built>0 || guards>0?4+level+(guards>=2?2:0):0;
        int prosperity=Math.clamp(colony.getInt("prosperity")+delta,0,100);
        colony.putInt("prosperity",prosperity);
        if(!atWar && built>0)colony.putInt("population",Math.min(tier(built).popCap(),
            colony.getInt("population")+built+prosperity/18));
        long treasury=(long)colony.getInt("treasury")+dailyTax(level,prosperity);
        colony.putInt("treasury",(int)Math.min(Integer.MAX_VALUE,treasury));
        if(atWar || built==0 || colony.getLong("peaceUntil")>day)return;

        var realms=Realms.get(l);
        var polity=Polity.get(l);
        UUID owner=colony.getUUID("owner");
        HarborStyle threatening=null;
        int worst=0;
        for(var nation:chart.nations.values()){
            var flag=nation.flag();
            if(flag==ASTRAL || flag==NEUTRAL || Commonwealth.extinct(l,flag))continue;
            int standing=realms.standing(owner,flag);
            boolean expansion=polity.ledger(flag).stance==Polity.Stance.EXPANSION && standing<20
                && Math.floorMod(SeaTerrain.mix(l.getSeed()+day,site.x()+flag.ordinal(),site.z()),12)==0;
            if((standing<=-20 || expansion) && (threatening==null || standing<worst)){
                threatening=flag;
                worst=standing;
            }
        }
        if(threatening!=null)launchPunitiveWar(l,threatening,owner,site.key());
    }
    static boolean launchPunitiveWar(ServerLevel l,HarborStyle attacker,UUID targetPlayer,String siteKey){
        if(attacker==null || attacker==ASTRAL || attacker==WILD)return false;
        var site=frontier(l,siteKey);
        var data=get(l);
        var colony=data.colony(siteKey);
        var realms=Realms.get(l);
        if(site==null || !owns(colony,targetPlayer) || !realms.isIndependent(targetPlayer)
            || colony.getCompound("punitive").getInt("strength")>0)return false;
        int level=colony.getInt("level");
        var war=Campaign.section(colony,"punitive");
        war.putInt("attacker",attacker.ordinal());
        war.putInt("strength",30+level*15);
        war.putInt("peaceSilver",900+level*450);
        war.putInt("peaceLogs",16);
        war.putInt("peaceIron",8);
        war.putInt("peaceFood",24);
        int standing=realms.standing(targetPlayer,attacker);
        if(standing>-50)realms.adjustPlayerStanding(l,targetPlayer,attacker,-50-standing);
        data.setDirty();
        telegraph(l,"战报",nationName(l,attacker)+"对「"+colony.getString("name")+"」的"+site.name()+"发动讨伐！",targetPlayer);
        return true;
    }
    private static HarborStyle attacker(CompoundTag war){
        HarborStyle[] vals=HarborStyle.values();
        return vals[Math.clamp(war.getInt("attacker"),0,vals.length-1)];
    }
    private static String nationName(ServerLevel l,HarborStyle style){
        var nat=WorldChart.of(l.getSeed()).nations.get(style);
        return nat!=null?nat.name():style.name();
    }
    private static String tribute(CompoundTag war){
        return war.getInt("peaceSilver")+" 银币 · 原木 "+war.getInt("peaceLogs")+" · 铁锭 "+war.getInt("peaceIron")
            +" · 战团口粮 "+war.getInt("peaceFood");
    }
    static boolean defendPunitiveTickOrStrike(ServerPlayer p,String siteKey){
        var colony=owned(p,siteKey);
        if(colony==null)return false;
        var l=p.serverLevel();
        var site=frontier(l,siteKey);
        var war=colony.getCompound("punitive");
        int strength=war.getInt("strength");
        if(strength<=0 || !near(p,site,PRESENCE_RANGE)){
            Campaign.msg(p,"请在遭讨伐的领地内迎击敌军。");return false;
        }
        long now=l.getGameTime();
        if(war.getLong("nextStrike")>now){Campaign.msg(p,"驻军正在整队，请稍后再发起进攻。");return false;}
        int power=8;
        var units=garrison(colony);
        for(int i=0;i<units.size();i++){
            var unit=units.getCompound(i);
            power+=Math.max(1,(2+unit.getInt("tier")*2)*unit.getInt("hp")/100);
        }
        war.putLong("nextStrike",now+DEFENSE_INTERVAL);
        weakenRaid(l,siteKey,colony,power);
        if(strength>power)Campaign.msg(p,"击溃 "+power+" 点讨伐战力，敌军仍有 "+(strength-power)+" 点战力。");
        return true;
    }
    private static void weakenRaid(ServerLevel l,String key,CompoundTag colony,int damage){
        var war=colony.getCompound("punitive");
        int strength=war.getInt("strength")-damage;
        if(strength>0){
            war.putInt("strength",strength);
            get(l).setDirty();
            return;
        }
        UUID owner=colony.getUUID("owner");
        var campaign=Campaign.get(l);
        var hero=campaign.hero(owner);
        Campaign.inc(hero,"rep",12);
        hero.putInt("silver",(int)Math.min(Integer.MAX_VALUE,(long)hero.getInt("silver")+300));
        campaign.setDirty();
        colony.putInt("prosperity",Math.min(100,colony.getInt("prosperity")+12));
        endRaid(l,key,colony);
        telegraph(l,"战报","「"+colony.getString("name")+"」击退"+nationName(l,attacker(war))+"讨伐军！名望 +12，繁荣度 +12，获战利品 300 银币。",owner);
    }

    static void onRaidShipSunk(ServerLevel l,String key){
        var colony=get(l).colony(key);
        var war=colony.getCompound("punitive");
        if(war.getInt("strength")<=0)return;
        war.remove("shipId");
        war.putLong("nextShipAt",l.getGameTime()+200);
        var owner=l.getServer().getPlayerList().getPlayer(colony.getUUID("owner"));
        if(owner!=null)Campaign.msg(owner,"讨伐军战舰已沉没，讨伐战力 -28。");
        weakenRaid(l,key,colony,28);
    }
    static boolean payPunitivePeace(ServerPlayer p,String siteKey){
        if(RealEstate.isJailed(p.serverLevel(),p.getUUID())){Campaign.msg(p,"服刑期间无法签订停战协议。");return false;}
        var colony=owned(p,siteKey);
        if(colony==null)return false;
        var war=colony.getCompound("punitive");
        if(war.getInt("strength")<=0){Campaign.msg(p,"领地当前没有讨伐战争。");return false;}
        var l=p.serverLevel();
        var campaign=Campaign.get(l);
        var hero=campaign.hero(p.getUUID());
        int silver=war.getInt("peaceSilver"),logs=war.getInt("peaceLogs"),iron=war.getInt("peaceIron"),food=war.getInt("peaceFood");
        HarborStyle attacker=attacker(war);
        if(!p.isCreative()){
            Predicate<ItemStack> log=stack->stack.is(ItemTags.LOGS), ingot=stack->stack.is(Items.IRON_INGOT);
            if(hero.getInt("silver")<silver || hero.getInt("food")<food
                || countInventory(p,log)<logs || countInventory(p,ingot)<iron){
                Campaign.msg(p,"贡赋不足，需要 "+tribute(war)+"。");return false;
            }
            Campaign.inc(hero,"silver",-silver);
            Campaign.inc(hero,"food",-food);
            removeInventory(p,log,logs);
            removeInventory(p,ingot,iron);
            p.getInventory().setChanged();
            campaign.setDirty();
            creditNation(l,attacker,silver,logs+iron+food);
        }
        endRaid(l,siteKey,colony);
        Realms.get(l).setPlayerPeace(l,p.getUUID(),attacker);
        telegraph(l,"停战","「"+colony.getString("name")+"」与"+nationName(l,attacker)+"签订停战协议，讨伐军已撤离。",p.getUUID());
        return true;
    }
    private static int countInventory(ServerPlayer p,Predicate<ItemStack> matches){
        var inventory=p.getInventory();
        int count=0;
        for(int i=0;i<inventory.getContainerSize();i++){
            var stack=inventory.getItem(i);
            if(matches.test(stack))count+=stack.getCount();
        }
        return count;
    }
    private static void removeInventory(ServerPlayer p,Predicate<ItemStack> matches,int remaining){
        var inventory=p.getInventory();
        for(int i=0;i<inventory.getContainerSize() && remaining>0;i++){
            var stack=inventory.getItem(i);
            if(!matches.test(stack))continue;
            int removed=Math.min(remaining,stack.getCount());
            inventory.removeItem(i,removed);
            remaining-=removed;
        }
    }
    private static void endRaid(ServerLevel l,String key,CompoundTag colony){
        int shipId=colony.getCompound("punitive").getInt("shipId");
        var site=frontier(l,key);
        if(shipId>0){
            var campaign=Campaign.get(l);
            var tag=Keel.register(campaign).getCompound("s"+shipId);
            tag.remove("colonyRaidKey");
            tag.remove("colonyRaidOwner");
            campaign.setDirty();
            // Order the physical punitive warship to withdraw so paying peace immediately stops combat!
            boolean loaded=false;
            for(var ship:Keel.all(l)){
                if(ship.id==shipId && !ship.tag.getBoolean("wreck")){
                    loaded=true;
                    int rx=site!=null?site.x()+260:(int)ship.position().x+200;
                    int rz=site!=null?site.z()+260:(int)ship.position().z+200;
                    Navigation.order(ship,"go",rx,rz,0);
                    break;
                }
            }
            if(!loaded && !tag.isEmpty() && !tag.hasUUID("owner")){
                tag.putBoolean("expressDone",true);
                campaign.setDirty();
            }
        }
        colony.remove("punitive");
        colony.putLong("peaceUntil",Exchange.tradingDay(l)+TRUCE_DAYS);
        get(l).setDirty();
        if(site!=null)l.getEntitiesOfClass(Folk.class,new AABB(southPort(site)).inflate(PRESENCE_RANGE),
            f->f.isAlive() && f.key.startsWith(RAID_KEY+key+":")).forEach(Folk::discard);
    }

    private static void projectPopulation(ServerLevel l,Site site,CompoundTag colony,int built,Map<String,Folk> live,Set<String> active){
        int residents=(colony.getInt("population")+7)/8;
        HarborStyle style=style(colony);
        String key=site.key();
        var houses=new ArrayList<Plot>();
        int shop=0;
        for(int level=1;level<=built;level++){
            for(var plot:PLOTS.get(level-1)){
                if(plot.residence())houses.add(plot);
                if(plot.job()==null)continue;
                var pos=point(site,plot.x()+2,1,plot.z()+3);
                project(l,live,active,CITIZEN_KEY+key+":shop:"+shop++,pos,style,plot.job(),plot.label(),null);
            }
        }
        for(int i=0;i<residents;i++){
            var house=houses.get(i%houses.size());
            int offset=i/houses.size();
            var pos=point(site,house.x()+offset-1,1,house.z()+6);
            project(l,live,active,CITIZEN_KEY+key+":resident:"+i,pos,style,Job.CITIZEN,"定居市民",null);
        }
        var units=garrison(colony);
        boolean underAttack=colony.getCompound("punitive").getInt("strength")>0;
        int[][] patrolPts={{0,-6},{22,8},{0,56},{-22,8},{0,-28}};
        long patrolStep=(WorldTime.now(l)/160L);
        for(int i=0;i<units.size();i++){
            var unit=units.getCompound(i);
            double angle=i*2.3999632297;
            double radius=15+(i%5)*4;
            var pos=point(site,(int)Math.round(radius*Math.cos(angle)),1,(int)Math.round(radius*Math.sin(angle)));
            var f=project(l,live,active,garrisonKey(key,unit),pos,style,Job.GUARD,"领地驻军",unit);
            if(f!=null){
                if(unit.getInt("hp")!=Math.clamp(Math.round(f.getHealth()*100/f.getMaxHealth()),1,100)){
                    saveHealth(unit,f);
                    get(l).setDirty();
                }
                if(!underAttack && !Sparring.busy(f) && f.getTarget()==null && (i&1)==1){
                    int[] wp=patrolPts[Math.floorMod((int)(patrolStep+i),patrolPts.length)];
                    var dest=Settlements.nearby(l,point(site,wp[0],1,wp[1]),4);
                    if(dest!=null && dest.distSqr(f.blockPosition())>16)f.walk(dest,0.92);
                }
            }
        }
    }
    private static void projectRaid(ServerLevel l,Site site,CompoundTag colony,Map<String,Folk> live,Set<String> active,
                                    boolean landing){
        var war=colony.getCompound("punitive");
        int strength=war.getInt("strength");
        if(strength<=0)return;
        projectRaidShip(l,site,colony,war);
        if(!landing)return;
        int soldiers=(strength+11)/12;
        for(int i=0;i<soldiers;i++){
            int x=i%2==0?-9-i*2:9+i*2;
            var pos=point(site,x,1,81-i%3*3);
            project(l,live,active,RAID_KEY+site.key()+":"+i,pos,attacker(war),Job.BANDIT,"讨伐先遣兵",null);
        }
    }

    private static void projectRaidShip(ServerLevel l,Site site,CompoundTag colony,CompoundTag war){
        long now=l.getGameTime();
        if(war.getLong("nextShipAt")>now)return;
        var data=Campaign.get(l);
        int id=war.getInt("shipId");
        if(id>0){
            var previous=Keel.register(data).getCompound("s"+id);
            if(!previous.getBoolean("wreck") && site.key().equals(previous.getString("colonyRaidKey"))){
                if(!previous.hasUUID("owner"))return;
                previous.remove("colonyRaidKey");
                previous.remove("colonyRaidOwner");
                data.setDirty();
            }
            war.remove("shipId");
        }
        war.putLong("nextShipAt",now+100);
        get(l).setDirty();
        var nation=attacker(war);
        int type=Armada.type(nation,Armada.ShipClass.MEDIUM);
        if(type<0)return;
        var design=new Slipway(type,0,0,0,0,0);
        var port=southPort(site);
        for(int distance:new int[]{105,120,95})for(int offset:new int[]{0,-32,32}){
            var origin=port.offset(offset,0,distance);
            if(!l.hasChunkAt(origin) || !l.hasNearbyAlivePlayer(origin.getX(),origin.getY(),origin.getZ(),128)
                || !design.issue(l,origin).isEmpty())continue;
            var ship=design.build(l,null,origin,3,true);
            if(ship==null)continue;
            ship.tag.putString("colonyRaidKey",site.key());
            ship.tag.putUUID("colonyRaidOwner",colony.getUUID("owner"));
            ship.tag.putBoolean("auto",true);
            Navigation.order(ship,"attack",origin.getX(),origin.getZ(),0);
            war.putInt("shipId",ship.id);
            var player=l.getServer().getPlayerList().getPlayer(colony.getUUID("owner"));
            if(player!=null && player.serverLevel()==l)Campaign.msg(player,"南港外海发现"+nationName(l,nation)+"讨伐舰！");
            return;
        }
    }
    private static Folk project(ServerLevel l,Map<String,Folk> live,Set<String> active,String key,BlockPos point,
                                HarborStyle style,Job role,String title,CompoundTag unit){
        active.add(key);
        var existing=live.get(key);
        if(existing!=null && existing.isAlive())return existing;
        if(!l.hasChunkAt(point) || Campaign.get(l).cooling(key,l.getGameTime()))return null;
        var pos=Settlements.nearby(l,point,3);
        if(pos==null)return null;
        long id=unit==null?SeaTerrain.mix(l.getSeed(),key.hashCode(),point.getZ()):unit.getLong("id");
        var f=new Folk(Folk.TYPE.get(),l);
        f.key=key;
        f.home=pos;
        f.customTitle=title;
        f.dress(role,style,unit==null?Folk.identity(style,id):unit.getString("name"),
            unit==null?2:unit.getInt("tier"),unit==null?Math.floorMod(id,3):unit.getInt("line"),id);
        if(unit!=null){
            Campaign.applyCompanionProfile(l,f,unit);
            f.setHealth(f.getMaxHealth()*unit.getInt("hp")/100f);
            // Keep colony equipment and appearance without inheriting an NPC nation's wars.
            f.style=WILD;
        }
        f.moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5,0,0);
        if(!l.addFreshEntity(f))return null;
        live.put(key,f);
        return f;
    }

    @SubscribeEvent
    public static void keepFrontiersUnsettled(EntityJoinLevelEvent event){
        // The legacy harbor, tournament and civic projections also see indexed frontier sites.
        if(event.getLevel() instanceof ServerLevel && event.getEntity() instanceof Folk f
            && f.site!=null && f.site.frontier())event.setCanceled(true);
    }
    @SubscribeEvent
    public static void onNpcInteraction(PlayerInteractEvent.EntityInteract event){
        if(event.getHand()!=InteractionHand.MAIN_HAND || !(event.getEntity() instanceof ServerPlayer p)
            || !(event.getTarget() instanceof Folk f) || !f.key.startsWith(CITIZEN_KEY))return;
        if(validShop(p,f)?openShop(p,f):openColony(p,siteKey(f.key))){
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    private static boolean validShop(ServerPlayer p,Folk f){
        return p.isAlive() && !p.isSpectator() && f.isAlive() && f.key.startsWith(CITIZEN_KEY)
            && f.key.contains(":shop:") && f.distanceToSqr(p)<=49 && p.hasLineOfSight(f)
            && get(p.serverLevel()).colony(siteKey(f.key)).getInt("builtLevel")>0;
    }

    private static boolean openShop(ServerPlayer p,Folk f){
        var hero=Campaign.get(p.serverLevel()).hero(p.getUUID());
        var view=new Bulletin(f.customTitle,"银币 "+hero.getInt("silver")+" · 战团口粮 "+hero.getInt("food"));
        String act="colony shop "+f.getId()+" ";
        switch(f.job){
            case TRADE -> view.add("交易所","现货 / 股票 / 期货",act+"market")
                .add("购入 24 份口粮","20 银币",act+"ration")
                .add("出售 4 个面包","收入 14 银币",act+"bread");
            case INN -> view.add("酒馆犒劳全军",feastCost(hero)+" 银币 · 士气 +18 · 忠诚 +6",act+"feast")
                .add("招募 "+Troops.title(f.style,1,-1),Troops.recruitCost(f.style,1)+" 银币",act+"hire");
            case SMITH -> view.add("购入铁剑","90 银币",act+"sword")
                .add("购入铁胸甲","120 银币",act+"armor");
            default -> {return openColony(p,siteKey(f.key));}
        }
        view.add("返回领地总览","","colony open").open(p);
        return true;
    }

    private static int feastCost(CompoundTag hero){return 60+Campaign.roster(hero).size()*2;}

    private static boolean shopAction(ServerPlayer p,String id,String action){
        int entityId;
        try{entityId=Integer.parseInt(id);}catch(NumberFormatException ex){return false;}
        var l=p.serverLevel();
        if(!(l.getEntity(entityId) instanceof Folk f) || !validShop(p,f))return false;
        var data=Campaign.get(l);
        var hero=data.hero(p.getUUID());
        switch(action){
            case "market" -> {
                if(f.job!=Job.TRADE)return false;
                return Exchange.route(p,new String[]{"mkt","open"})!=0;
            }
            case "ration" -> {
                if(f.job!=Job.TRADE || !Campaign.pay(p,hero,20))return false;
                Campaign.inc(hero,"food",24);
            }
            case "bread" -> {
                if(f.job!=Job.TRADE)return false;
                if(countInventory(p,stack->stack.is(Items.BREAD))<4){
                    Campaign.msg(p,"需要 4 个面包。");
                    return false;
                }
                removeInventory(p,stack->stack.is(Items.BREAD),4);
                Campaign.inc(hero,"silver",14);
            }
            case "feast" -> {
                if(f.job!=Job.INN || !Campaign.pay(p,hero,feastCost(hero)))return false;
                Campaign.addMorale(l,p.getUUID(),18);
                hero.putInt("variety",Math.min(10,hero.getInt("variety")+3));
                var roster=Campaign.roster(hero);
                for(int i=0;i<roster.size();i++){
                    var unit=roster.getCompound(i);
                    unit.putInt("loyalty",Math.min(100,unit.getInt("loyalty")+6));
                    if(unit.getInt("hp")<=0)unit.putLong("recover",unit.getLong("recover")-2400);
                }
            }
            case "hire" -> {
                if(f.job!=Job.INN)return false;
                if(Campaign.regularCount(hero)>=Campaign.regularCap(hero)){
                    Campaign.msg(p,"普通士兵编制已满。");
                    return false;
                }
                if(!Campaign.pay(p,hero,Troops.recruitCost(f.style,1)))return false;
                var site=frontier(l,siteKey(f.key));
                var unit=Troops.create(f.style,1,-1,l.random.nextLong()&Long.MAX_VALUE);
                unit.putString("origin",site.name());
                Campaign.roster(hero).add(unit);
                Exchange.onTroopMobilized(l,site,1,p.getUUID());
                Campaign.msg(p,unit.getString("name")+" 已入队。");
            }
            case "sword","armor" -> {
                if(f.job!=Job.SMITH || !Campaign.pay(p,hero,action.equals("sword")?90:120))return false;
                var stack=new ItemStack(action.equals("sword")?Items.IRON_SWORD:Items.IRON_CHESTPLATE);
                if(!p.addItem(stack))p.drop(stack,false);
            }
            default -> {return false;}
        }
        data.setDirty();
        return openShop(p,f);
    }
    @SubscribeEvent
    public static void onNpcDeath(LivingDeathEvent event){
        if(!(event.getEntity() instanceof Folk f) || !(f.level() instanceof ServerLevel l))return;
        if(f.key.startsWith(GARRISON_KEY)){
            String key=siteKey(f.key);
            var data=get(l);
            var colony=data.colony(key);
            var units=garrison(colony);
            for(int i=0;i<units.size();i++)if(garrisonKey(key,units.getCompound(i)).equals(f.key)){
                var unit=units.getCompound(i);
                boolean mystic=unit.getBoolean("mystic");
                UUID ownerId=colony.hasUUID("owner")?colony.getUUID("owner"):null;
                if(mystic && ownerId!=null)Campaign.get(l).returnGearOnLoss(l,ownerId,unit);
                units.remove(i);
                data.setDirty();
                if(ownerId!=null && l.getPlayerByUUID(ownerId) instanceof ServerPlayer owner){
                    Campaign.msg(owner,"领地驻军「"+unit.getString("name")+"」阵亡"+(mystic?"（其自备装备已回收）。":"。"));
                }
                break;
            }
        }else if(f.key.startsWith(RAID_KEY)){
            String key=siteKey(f.key);
            var colony=get(l).colony(key);
            if(colony.getCompound("punitive").getInt("strength")>0)weakenRaid(l,key,colony,12);
        }
    }
    private static String siteKey(String npcKey){return npcKey.split(":",3)[1];}

    private record Plot(int x,int z,Blueprint.Kind kind,String label,Job job,boolean residence) {
        int halfWidth(){return kind==null?3:kind==Blueprint.Kind.WALL?5:kind.radius;}
        int halfDepth(){return kind==null?3:kind.radius;}
        boolean contains(int px,int pz){
            return Math.abs(px-x)<=halfWidth() && Math.abs(pz-z)<=halfDepth();
        }
    }
    private static Plot building(int x,int z,Blueprint.Kind kind,String label){
        return new Plot(x,z,kind,label,null,false);
    }
    private static Plot house(int x,int z,boolean manor){
        return new Plot(x,z,manor?Blueprint.Kind.INN:Blueprint.Kind.HOUSE,manor?"贵族府邸":"民居",null,true);
    }
    private static Plot shop(int x,int z,Blueprint.Kind kind,String label,Job job){
        return new Plot(x,z,kind,label,job,false);
    }
    private static final List<List<Plot>> PLOTS=List.of(
        List.of(building(0,-11,Blueprint.Kind.HALL,"市政核心厅"),house(-21,-8,false),house(20,-15,false),
            shop(20,5,Blueprint.Kind.STORE,"杂货铺",Job.TRADE)),
        List.of(shop(-39,-8,Blueprint.Kind.SMITH,"武器铺",Job.SMITH),shop(38,8,Blueprint.Kind.INN,"酒馆",Job.INN),
            house(-21,34,false),house(21,34,false),building(-32,-29,Blueprint.Kind.TOWER,"西侧望楼"),
            building(32,-29,Blueprint.Kind.TOWER,"东侧望楼")),
        List.of(shop(20,-49,Blueprint.Kind.SMITH,"盔甲铺",Job.SMITH),
            shop(-20,-49,Blueprint.Kind.EXCHANGE,"联合银行 · 证交所分号",Job.TRADE),
            house(-49,25,false),house(49,25,false),house(0,53,false),
            building(-44,-43,Blueprint.Kind.WALL,""),building(44,-43,Blueprint.Kind.WALL,""),
            building(-56,-24,Blueprint.Kind.WALL,""),building(56,-24,Blueprint.Kind.WALL,""),
            building(34,49,null,"岸防炮位")),
        List.of(building(0,-72,Blueprint.Kind.TOWER,"主城高塔"),
            house(-59,-39,true),house(59,-39,true),house(-40,59,true),house(40,59,true),
            shop(-22,-69,Blueprint.Kind.HALL,"秘仪殿 · 秘仪阁",Job.TRADE),
            shop(22,-68,Blueprint.Kind.EXCHANGE,"大商行",Job.TRADE),
            building(-21,74,null,"西港炮台"),building(21,74,null,"东港炮台"))
    );

    private record PlanKey(int tier,HarborStyle style) {}
    private record OffsetChunk(int x,int z) {
        String key(){return x+"_"+z;}
    }
    private static final class ChunkWorks {
        final Map<BlockPos,BlockState> blocks=new LinkedHashMap<>();
        final Map<BlockPos,String> signs=new LinkedHashMap<>();
        final List<BlockPos> piles=new ArrayList<>();
    }
    private static final Map<PlanKey,Map<OffsetChunk,ChunkWorks>> PLANS=new HashMap<>();

    private static int placedLevel(CompoundTag colony){
        return colony.contains("placedLevel")?colony.getInt("placedLevel"):colony.getInt("builtLevel");
    }
    // A construction crew can work off-screen. Keep the placement cursor independent
    // so a return visit never overwrites completed chunks or forces remote generation.
    static void advanceWorks(ServerLevel l){
        var data=get(l);
        if(data.root.isEmpty())return;
        for(var site:WorldChart.of(l.getSeed()).frontiers){
            if(!data.root.contains(site.key()))continue;
            var colony=data.colony(site.key());
            int built=colony.getInt("builtLevel");
            if(!colony.hasUUID("owner") || built>=colony.getInt("level"))continue;
            int total=plan(built+1,style(colony)).size();
            int placed=placedLevel(colony);
            int done=placed==built?colony.getCompound("builtChunks").size():0;
            int progress=Math.max(done,colony.getInt("workChunks"))+CHUNKS_PER_BUILD;
            if(progress>=total){
                colony.putInt("placedLevel",placed);
                colony.putInt("builtLevel",built+1);
                colony.remove("workChunks");
            }else colony.putInt("workChunks",progress);
            data.setDirty();
        }
    }

    static void buildModularTier(ServerLevel l,Site site,int tier,HarborStyle style){
        if(site==null || !site.frontier() || tier<1 || tier>MAX_LEVEL)return;
        var data=get(l);
        var colony=data.colony(site.key());
        if(colony.getInt("level")<tier || placedLevel(colony)!=tier-1)return;
        var plan=plan(tier,style);
        var completed=Campaign.section(colony,"builtChunks");
        int written=0;
        for(var entry:plan.entrySet()){
            var chunk=entry.getKey();
            if(completed.getBoolean(chunk.key()))continue;
            var first=point(site,chunk.x()*16-8,0,chunk.z()*16-8);
            // The whole work area must be loaded before its first block is written.
            if(!l.hasChunksAt(first,first.offset(15,0,15)))continue;
            writeChunk(l,site,entry.getValue());
            completed.putBoolean(chunk.key(),true);
            data.setDirty();
            if(++written==CHUNKS_PER_BUILD)break;
        }
        if(completed.size()==plan.size()){
            colony.putInt("placedLevel",tier);
            if(colony.getInt("builtLevel")<tier){
                colony.putInt("builtLevel",tier);
                colony.remove("workChunks");
            }
            colony.remove("builtChunks");
            data.setDirty();
        }
    }
    private static synchronized Map<OffsetChunk,ChunkWorks> plan(int tier,HarborStyle style){
        return PLANS.computeIfAbsent(new PlanKey(tier,style),key->preparePlan(key.tier(),key.style()));
    }
    private static Map<OffsetChunk,ChunkWorks> preparePlan(int tier,HarborStyle style){
        var chunks=new LinkedHashMap<OffsetChunk,ChunkWorks>();
        var slab=SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.DOUBLE);
        if(tier==1){
            for(int x=-10;x<=10;x++)for(int z=0;z<=12;z++)place(chunks,x,0,z,slab);
            for(int z=13;z<=107;z++)for(int x=-3;x<=3;x++)place(chunks,x,0,z,OAK_PLANKS.defaultBlockState());
            for(int z=91;z<=107;z+=8){
                for(int x:new int[]{-3,3}){
                    chunk(chunks,x,z).piles.add(new BlockPos(x,0,z));
                    place(chunks,x,1,z,OAK_LOG.defaultBlockState());
                    place(chunks,x,2,z,LANTERN.defaultBlockState());
                }
            }
            for(int x=-2;x<=2;x++)place(chunks,x,-1,108,OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING,Direction.NORTH));
        }else{
            int ring=switch(tier){case 2 -> 30;case 3 -> 50;default -> 67;};
            var occupied=PLOTS.subList(0,tier).stream().flatMap(Collection::stream).toList();
            for(int x=-ring-1;x<=ring+1;x++)for(int z=-ring-1;z<=ring+1;z++){
                if(Math.abs(Math.hypot(x,z)-ring)>1.4 || Math.abs(x)<=3 && z>0)continue;
                boolean clear=true;
                for(var plot:occupied)if(plot.contains(x,z)){clear=false;break;}
                if(clear)place(chunks,x,0,z,slab);
            }
        }
        for(var plot:PLOTS.get(tier-1)){
            if(plot.kind()==null)battery(chunks,plot);
            else{
                var blueprint=Blueprint.of(plot.kind(),style,0);
                for(var cell:blueprint.blocks){
                    var d=cell.delta();
                    place(chunks,plot.x()+d.getX(),d.getY(),plot.z()+d.getZ(),cell.state());
                }
            }
            if(!plot.label().isEmpty()){
                int x=plot.x()-plot.halfWidth()+1,z=plot.z()+plot.halfDepth();
                place(chunks,x,1,z,OAK_SIGN.defaultBlockState());
                chunk(chunks,x,z).signs.put(new BlockPos(x,1,z),plot.label());
            }
        }
        return chunks;
    }
    private static void battery(Map<OffsetChunk,ChunkWorks> chunks,Plot plot){
        int x=plot.x(),z=plot.z();
        boolean harborFlank = Math.abs(x)==21 && z==74;
        for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++){
            place(chunks,x+dx,0,z+dz,STONE_BRICKS.defaultBlockState());
            if(Math.abs(dx)==3 && Math.abs(dz)==3) chunk(chunks,x+dx,z+dz).piles.add(new BlockPos(x+dx,0,z+dz));
            boolean northGate = dz==-3 && Math.abs(dx)<=1;
            boolean pierGate = harborFlank && ((x>0 && dx==-3) || (x<0 && dx==3)) && Math.abs(dz)<=1;
            if((Math.abs(dx)==3 || dz==-3) && !northGate && !pierGate) {
                place(chunks,x+dx,1,z+dz,STONE_BRICK_WALL.defaultBlockState());
            }
        }
        place(chunks,x,1,z,OAK_LOG.defaultBlockState());
        place(chunks,x,2,z,Rig.GUN.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,Direction.SOUTH));
        place(chunks,x+2,1,z-2,Rig.LOCKER.get().defaultBlockState());
        place(chunks,x-2,1,z-2,LANTERN.defaultBlockState());
        // Seaward climb-out ladder on the battery edge
        for(int y=-2;y<=0;y++) {
            place(chunks,x,y,z+4,LADDER.defaultBlockState().setValue(LadderBlock.FACING,Direction.SOUTH)
                .setValue(LadderBlock.WATERLOGGED,y==-2));
        }
        // 2.11.10 Connect every colony coastal battery cleanly to the main pier or ring road (zero water disconnect!)
        if(harborFlank) {
            int sign = x > 0 ? 1 : -1;
            for(int u=4;u<=18;u++) {
                int bx = sign * u;
                for(int bz=z-1;bz<=z+1;bz++) place(chunks,bx,0,bz,OAK_PLANKS.defaultBlockState());
                if(u%5==0 || u==18) {
                    chunk(chunks,bx,z-1).piles.add(new BlockPos(bx,0,z-1));
                    chunk(chunks,bx,z+1).piles.add(new BlockPos(bx,0,z+1));
                }
                if(u==11) {
                    place(chunks,bx,1,z-1,OAK_FENCE.defaultBlockState());
                    place(chunks,bx,2,z-1,LANTERN.defaultBlockState());
                }
            }
        } else {
            // Tier 3 inland-shore battery at (34, 49): stone walkway straight back to the r=50 ring road
            double len = Math.hypot(x, z);
            if(len > 1.0) {
                for(int step=3;step<=14;step++) {
                    int bx = (int) Math.round(x - (x / len) * step);
                    int bz = (int) Math.round(z - (z / len) * step);
                    for(int ox=-1;ox<=1;ox++) for(int oz=-1;oz<=1;oz++) {
                        place(chunks,bx+ox,0,bz+oz,STONE_BRICKS.defaultBlockState());
                    }
                }
            }
        }
    }
    private static ChunkWorks chunk(Map<OffsetChunk,ChunkWorks> chunks,int x,int z){
        // Surveyed frontier centers are at offset 8 within their center chunk.
        var offset=new OffsetChunk(Math.floorDiv(x+8,16),Math.floorDiv(z+8,16));
        return chunks.computeIfAbsent(offset,key->new ChunkWorks());
    }
    private static void place(Map<OffsetChunk,ChunkWorks> chunks,int x,int y,int z,BlockState state){
        chunk(chunks,x,z).blocks.put(new BlockPos(x,y,z),state);
    }
    private static BlockPos point(Site site,int x,int y,int z){return new BlockPos(site.x()+x,PLAZA_Y+y,site.z()+z);}
    private static BlockPos world(Site site,BlockPos relative){
        return point(site,relative.getX(),relative.getY(),relative.getZ());
    }
    private static void writeChunk(ServerLevel l,Site site,ChunkWorks works){
        int flags=Block.UPDATE_CLIENTS|Block.UPDATE_KNOWN_SHAPE;
        for(var pile:works.piles){
            var pos=world(site,pile);
            int bottom=SeaTerrain.surface(pos.getX(),pos.getZ(),l.getSeed());
            for(var b=pos.below();b.getY()>bottom;b=b.below()){
                l.setBlock(b,OAK_LOG.defaultBlockState(),flags);
            }
        }
        for(var entry:works.blocks.entrySet()){
            var pos=world(site,entry.getKey());
            if(entry.getKey().getY()==0){
                var above=pos.above();
                if(Blueprint.vacant(l.getBlockState(above)) && !l.isEmptyBlock(above))
                    l.setBlock(above,AIR.defaultBlockState(),flags);
            }
            l.setBlock(pos,entry.getValue(),flags);
        }
        for(var entry:works.signs.entrySet()){
            var pos=world(site,entry.getKey());
            if(l.getBlockEntity(pos) instanceof SignBlockEntity sign){
                var message=Component.literal(entry.getValue());
                sign.setText(sign.getFrontText().setMessage(0,message),true);
                sign.setText(sign.getBackText().setMessage(0,message),false);
            }
        }
    }
}
