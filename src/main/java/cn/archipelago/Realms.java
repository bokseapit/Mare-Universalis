package cn.archipelago;

import java.util.*;
import cn.archipelago.IslandLayout.HarborStyle;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.*;
import net.minecraft.ChatFormatting;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import com.mojang.brigadier.arguments.StringArgumentType;
import static net.minecraft.commands.Commands.*;
import static cn.archipelago.WorldChart.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;

/** Mutable city control, offices and diplomatic relations for a world. */
final class Realms extends SavedData {
    enum Relation {
        ALLY("同盟"), TRADE("通商"), PEACE("和平"), TRUCE("停战"), WAR("交战");
        final String label;
        Relation(String label){this.label=label;}
    }

    private static final List<HarborStyle> NATIONS=Arrays.stream(HarborStyle.values()).filter(s->s!=WILD).toList();
    private static final long DIP_INTERVAL=12000;
    private static final int HOSTILE_STANDING=-25;
    private final CompoundTag owners,leaders,playerSiteOwners;
    private final CompoundTag diplomacy,factionStanding,playerStanding,playerFaction,warSince,truceSince,playerConflictTick;
    private final CompoundTag independentName,playerMerc,playerPacts;
    private long lastDipTick;
    private ServerLevel level;
    Realms(){this(new CompoundTag());}
    Realms(CompoundTag root){
        owners=root.getCompound("Owners");leaders=root.getCompound("Leaders");
        playerSiteOwners=root.getCompound("playerSiteOwners");
        diplomacy=root.getCompound("diplomacy");playerStanding=root.getCompound("playerStanding");
        factionStanding=root.getCompound("factionStanding");
        playerFaction=root.getCompound("playerFaction");
        independentName=root.getCompound("independentName");
        playerMerc=root.getCompound("playerMerc");
        playerPacts=root.getCompound("playerPacts");
        warSince=root.getCompound("warSince");truceSince=root.getCompound("truceSince");
        playerConflictTick=root.getCompound("playerConflictTick");lastDipTick=root.getLong("lastDipTick");
    }
    static Realms get(ServerLevel level){
        var data=level.getDataStorage().computeIfAbsent(new Factory<>(Realms::new,
            (tag,lookup)->new Realms(tag)),"archipelago_realms");
        data.level=level;
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup) {
        tag.put("Owners",owners.copy());tag.put("Leaders",leaders.copy());
        tag.put("playerSiteOwners",playerSiteOwners.copy());
        tag.put("diplomacy",diplomacy.copy());tag.put("playerStanding",playerStanding.copy());
        tag.put("factionStanding",factionStanding.copy());
        tag.put("playerFaction",playerFaction.copy());
        tag.put("independentName",independentName.copy());
        tag.put("playerMerc",playerMerc.copy());
        tag.put("playerPacts",playerPacts.copy());
        tag.put("warSince",warSince.copy());tag.put("truceSince",truceSince.copy());
        tag.put("playerConflictTick",playerConflictTick.copy());tag.putLong("lastDipTick",lastDipTick);
        return tag;
    }

    private static boolean isNation(HarborStyle style){return style!=null && style!=WILD;}
    static boolean isLockedHostile(HarborStyle a,HarborStyle b){
        if(a!=CORSAIR && b!=CORSAIR)return false;
        var other=a==CORSAIR?b:a;
        // 2.0.0 Corsair is permanently mutually hostile with the 7 major nations AND Free Port Commerce (NEUTRAL)
        return isNation(other) && other!=CORSAIR && other!=ASTRAL;
    }
    private static final String[][] PAIRS=pairKeys();
    private static String[][] pairKeys(){
        int n=HarborStyle.values().length;
        String[][] keys=new String[n][n];
        for(int i=0;i<n;i++)for(int j=i;j<n;j++)keys[i][j]=keys[j][i]=i+":"+j;
        return keys;
    }
    private static String pairKey(HarborStyle a,HarborStyle b){
        return PAIRS[a.ordinal()][b.ordinal()];
    }
    private static boolean freeTradePartner(HarborStyle style){
        return style==SAKURA || style==WINDMILL || style==SAFFRON || style==SOUTHERN;
    }
    Relation relation(HarborStyle a,HarborStyle b){
        if(!isNation(a)||!isNation(b))return Relation.PEACE;
        if(a==b)return Relation.ALLY;
        String key=pairKey(a,b);
        if(diplomacy.contains(key)){
            var relation=Relation.valueOf(diplomacy.getString(key));
            return !Statecraft.permitsTreaty(a,b) && (relation==Relation.ALLY || relation==Relation.TRADE)
                ?Relation.PEACE:relation;
        }
        if(a==NEUTRAL && freeTradePartner(b) || b==NEUTRAL && freeTradePartner(a) ||
            a==FOUNDRY && b==NORTHERN || a==NORTHERN && b==FOUNDRY ||
            a==SAKURA && b==LAGOON || a==LAGOON && b==SAKURA)return Relation.TRADE;
        return Relation.PEACE;
    }
    boolean atWar(HarborStyle a,HarborStyle b){return relation(a,b)==Relation.WAR;}
    boolean hostileAtSea(HarborStyle a,HarborStyle b){
        if(!isNation(a) || !isNation(b) || a==b)return false;
        var relation=relation(a,b);
        return relation==Relation.WAR || (relation==Relation.PEACE && (isLockedHostile(a,b) || a==CORSAIR || b==CORSAIR));
    }
    int warCount(HarborStyle a){
        int count=0;
        for(var b:NATIONS)if(atWar(a,b))count++;
        return count;
    }
    List<HarborStyle> warEnemies(HarborStyle a){return NATIONS.stream().filter(b->atWar(a,b)).toList();}
    void setRelation(ServerLevel l,HarborStyle a,HarborStyle b,Relation rel,String reason,boolean announce){
        setRelation(l,a,b,rel,reason,announce,null);
    }
    void setRelation(ServerLevel l,HarborStyle a,HarborStyle b,Relation rel,String reason,boolean announce,UUID actor){
        if(!isNation(a)||!isNation(b)||a==b)return;
        if(rel==Relation.WAR && (Commonwealth.extinct(l,a)||Commonwealth.extinct(l,b)))return;
        if((rel==Relation.ALLY || rel==Relation.TRADE) && !Statecraft.permitsTreaty(a,b))return;
        var prev=relation(a,b);
        if(prev==rel)return;
        String key=pairKey(a,b);
        // Apply the change to the standing before switching the relation used as its default.
        int current=factionStanding(a,b);
        switch(rel){
            case WAR -> adjustFactionStanding(a,b,Math.min(-35,-50-current));
            case ALLY -> adjustFactionStanding(a,b,Math.max(25,45-current));
            case TRADE -> adjustFactionStanding(a,b,Math.max(15,20-current));
            case TRUCE -> adjustFactionStanding(a,b,-15-current);
            case PEACE -> {
                if(!isLockedHostile(a,b))factionStanding.putInt(key,current);
            }
        }
        diplomacy.putString(key,rel.name());
        if(prev==Relation.WAR && rel!=Relation.WAR){
            var chart=WorldChart.of(l.getSeed());var data=Sieges.get(l);
            for(var site:chart.strategic){
                var st=data.siegeAt(site);
                if(st==null || st.getBoolean("playerActive"))continue;
                var owner=owner(chart,site);
                var atk=HarborStyle.CODEC.byName(st.getString("attacker"));
                if(owner!=null && ((atk==a && owner.flag()==b)||(atk==b && owner.flag()==a)))data.endSiege(l,site);
            }
        }
        if(rel==Relation.WAR)warSince.putLong(key,WorldTime.now(l));
        else warSince.remove(key);
        if(rel==Relation.TRUCE)truceSince.putLong(key,WorldTime.now(l));
        else truceSince.remove(key);
        setDirty();
        if(rel==Relation.WAR){
            CorpGuilds.onShock(l,a,0.18,0.20,"战争爆发，军工紧急征调船坞材料");
            CorpGuilds.onShock(l,b,0.18,0.20,"战争爆发，军工紧急征调船坞材料");
        }
        Exchange.onDiplomacyChanged(l,a,b,prev,rel,reason,announce,actor);
    }

    int factionStanding(HarborStyle a,HarborStyle b){
        if(a==b)return 100;
        if(isLockedHostile(a,b))return -100;
        if(!isNation(a)||!isNation(b))return 0;
        String key=pairKey(a,b);
        if(factionStanding.contains(key,Tag.TAG_ANY_NUMERIC))return Math.clamp(factionStanding.getInt(key),-100,100);
        if(a==ASTRAL||b==ASTRAL||a==CORSAIR&&b==NEUTRAL||a==NEUTRAL&&b==CORSAIR)return 0;
        return switch(relation(a,b)){
            case ALLY -> 55;
            case TRADE -> 20;
            case WAR -> -60;
            case TRUCE -> -15;
            case PEACE -> 0;
        };
    }
    void adjustFactionStanding(HarborStyle a,HarborStyle b,int delta){
        if(a==b||!isNation(a)||!isNation(b)||isLockedHostile(a,b))return;
        int next=(int)Math.clamp((long)factionStanding(a,b)+delta,-100L,100L);
        factionStanding.putInt(pairKey(a,b),next);
        setDirty();
    }

    int standing(UUID player,HarborStyle style){
        if(!isNation(style))return 0;
        return Math.clamp(playerStanding.getCompound(player.toString()).getInt(style.getSerializedName()),-100,100);
    }
    void adjustPlayerStanding(ServerLevel l,UUID player,HarborStyle style,int delta){
        if(!isNation(style))return;
        int next=(int)Math.clamp((long)standing(player,style)+delta,-100L,100L);
        Campaign.section(playerStanding,player.toString()).putInt(style.getSerializedName(),next);
        setDirty();
    }
    static String standingLabel(int val){
        if(val<=-50)return "仇恨";
        if(val<=-25)return "敌对";
        if(val<0)return "冷淡";
        if(val<20)return "中立";
        if(val<50)return "友善";
        if(val<80)return "信赖";
        return "崇敬";
    }
    static String signedStanding(int value){return value>0?"+"+value:Integer.toString(value);}
    boolean playerAtWar(UUID player,HarborStyle style){return standing(player,style)<=HOSTILE_STANDING;}
    void recordPlayerHostility(ServerLevel l,ServerPlayer p,HarborStyle style,int delta,String where,String action){
        if(!isNation(style))return;
        var player=p.getUUID();
        int prev=standing(player,style);
        adjustPlayerStanding(l,player,style,delta);
        int next=standing(player,style);
        String key=player+":"+style.getSerializedName();
        long now=WorldTime.now(l);
        if(delta<0)Campaign.addHonor(l,player,-Math.min(12,Math.max(4,(-delta)/3)));
        if(next<=HOSTILE_STANDING && (prev>HOSTILE_STANDING || now-playerConflictTick.getLong(key)>600)){
            playerConflictTick.putLong(key,now);
            // Flow consistency: crossing into hostility revokes any active Trade Pact or Mercenary Charter with this nation
            var pacts=playerPacts.getCompound(player.toString());
            if(pacts.getBoolean(style.getSerializedName())){
                pacts.remove(style.getSerializedName());
                Campaign.msg(p,"⚠ 因敌对交火，你与该势力的通商特许协定已自动作废！");
            }
            if(mercenaryEmployer(l,player)==style){
                playerMerc.remove(player.toString());
                Campaign.msg(p,"⚠ 因敌对交火，战时雇佣契约已立即解除！");
            }
            setDirty();
            Exchange.onPlayerConflict(l,p,style,where,action);
        }
    }
    void setPlayerPeace(ServerLevel l,UUID player,HarborStyle style){
        if(!isNation(style))return;
        String nation=style.getSerializedName();
        playerStanding.getCompound(player.toString()).remove(nation);
        playerConflictTick.remove(player+":"+nation);
        setDirty();
    }

    HarborStyle faction(UUID player){
        String raw=playerFaction.getString(player.toString());
        if(raw.isEmpty())return null;
        var st=HarborStyle.CODEC.byName(raw);
        return isNation(st)?st:null;
    }
    boolean isIndependent(UUID player){return !independentName(player).isEmpty();}
    String independentName(UUID player){return independentName.getString(player.toString());}
    boolean foundIndependent(ServerLevel l,ServerPlayer p,String customName){
        UUID player=p.getUUID();
        if(isIndependent(player))return false;
        foundIndependentById(l,player,customName,p.getScoreboardName());
        return true;
    }
    String foundIndependentById(ServerLevel l,UUID player,String customName,String actorName){
        if(isIndependent(player))return independentName(player);
        var oldFaction=faction(player);
        String baseActor=(actorName==null || actorName.isBlank())?"自由船长":actorName.strip();
        String name=customName==null || customName.isBlank()?baseActor+"领":customName.strip();
        playerFaction.remove(player.toString());
        playerMerc.remove(player.toString());
        independentName.putString(player.toString(),name);
        setDirty();
        WorldDirector.onPlayerAllegianceChanged(l,player,oldFaction,null,true);
        Colonies.telegraph(l,"政局","「"+baseActor+"」竖旗自立，建立新势力「"+name+"」!",player);
        return name;
    }
    String factionName(ServerLevel l,UUID player){
        if(isIndependent(player))return independentName(player)+"（自立）";
        var f=faction(player);
        return f==null?"自由中立":WorldChart.of(l.getSeed()).nations.get(f).name();
    }
    static String joinRequirement(HarborStyle style){
        String fame="名望 >= "+Reputation.nationRequirement(style);
        return switch(style){
            case SAKURA,SOUTHERN,WINDMILL -> fame+" 且 道德 >= 10";
            case NORTHERN -> fame+" 且 道德 >= 0";
            case FOUNDRY -> fame+"（入籍享莱茵火器 65 折优惠）";
            case NEUTRAL -> fame+" 且 缴纳 850 银币行会保证金";
            case CORSAIR -> "道德 <= -10 或 "+fame;
            case ASTRAL -> fame+"（偏重秘仪灵觉探索）";
            default -> fame+" 且 道德 >= -10";
        };
    }
    String canJoin(ServerLevel l,ServerPlayer p,HarborStyle style){
        if(isIndependent(p.getUUID()))return "你已自立势力，无法再宣誓效忠他国。";
        if(!isNation(style))return "无主地区无法加入。";
        if(Commonwealth.extinct(l,style))return "该势力已灭国解散，无法宣誓入籍。";
        if(faction(p.getUUID())==style)return "你已是该势力成员。";
        if(faction(p.getUUID())!=null)return "请先脱离当前所属势力。";
        if(playerAtWar(p.getUUID(),style))return "你正与该势力处于敌对状态，无法入籍。";
        if(p.isCreative())return "";
        var h=Campaign.get(l).hero(p.getUUID());
        int rep=h.getInt("rep"),honor=h.getInt("honor"),silver=h.getInt("silver");
        boolean enough=rep>=Reputation.nationRequirement(style);
        boolean allowed=switch(style){
            case SAKURA,SOUTHERN,WINDMILL -> enough && honor>=10;
            case NORTHERN -> enough && honor>=0;
            case FOUNDRY,ASTRAL -> enough;
            case NEUTRAL -> enough && silver>=850;
            case CORSAIR -> honor<=-10 || enough;
            default -> enough && honor>=-10;
        };
        return allowed?"":"需要 "+joinRequirement(style);
    }
    boolean joinFaction(ServerLevel l,ServerPlayer p,HarborStyle style){
        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.ALLEGIANCE_CHANGE))return false;
        String err=canJoin(l,p,style);
        if(!err.isEmpty()){Campaign.msg(p,err);return false;}
        if(style==NEUTRAL && !p.isCreative()){
            var h=Campaign.get(l).hero(p.getUUID());
            if(!Campaign.pay(p,h,850))return false;
        }
        playerMerc.remove(p.getUUID().toString());
        playerFaction.putString(p.getUUID().toString(),style.getSerializedName());
        adjustPlayerStanding(l,p.getUUID(),style,Math.max(0,40-standing(p.getUUID(),style)));
        setDirty();
        WorldDirector.onPlayerAllegianceChanged(l,p.getUUID(),null,style,false);
        Arcana.onEnlist(l,p,style);
        var nation=WorldChart.of(l.getSeed()).nations.get(style);
        Campaign.msg(p,"已正式宣誓加入「"+nation.name()+"」！享本国港口关税与装备/军械优惠。");
        var exchange=Exchange.get(l);
        exchange.pushNews(l,"政局","自由船长 "+p.getScoreboardName()+" 宣誓效忠"+nation.name()+"，引起港埠热议",
            exchange.corpForNation(style,false),0.02,-1,0.0,false,p.getUUID());
        return true;
    }
    boolean leaveFaction(ServerLevel l,ServerPlayer p){
        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.ALLEGIANCE_CHANGE))return false;
        var cur=faction(p.getUUID());
        if(cur==null){Campaign.msg(p,"你当前属于自由中立派系。");return false;}
        playerFaction.remove(p.getUUID().toString());
        int nextStand=Math.max(-20,standing(p.getUUID(),cur)-15);
        adjustPlayerStanding(l,p.getUUID(),cur,nextStand-standing(p.getUUID(),cur));
        Campaign.inc(Campaign.get(l).hero(p.getUUID()),"rep",-5);
        setDirty();
        WorldDirector.onPlayerAllegianceChanged(l,p.getUUID(),cur,null,false);
        Campaign.msg(p,"已脱离「"+WorldChart.of(l.getSeed()).nations.get(cur).name()+"」，恢复自由中立身份。");
        return true;
    }
    void onNationExtinct(ServerLevel l,HarborStyle style){
        if(style==null || !isNation(style))return;
        String target=style.getSerializedName();
        var released=new ArrayList<String>();
        for(String uidKey:playerFaction.getAllKeys()){
            if(target.equals(playerFaction.getString(uidKey)))released.add(uidKey);
        }
        if(released.isEmpty())return;
        String nationName=WorldChart.of(l.getSeed()).nations.get(style).name();
        for(String uidKey:released){
            playerFaction.remove(uidKey);
            try{
                UUID uid=UUID.fromString(uidKey);
                WorldDirector.onPlayerAllegianceChanged(l,uid,style,null,false);
                var sp=l.getServer().getPlayerList().getPlayer(uid);
                if(sp!=null)Campaign.msg(sp,"你效忠的「"+nationName+"」流亡五日未能复国、已正式灭亡，你自动恢复自由中立身份。");
            }catch(IllegalArgumentException ignored){}
        }
        setDirty();
    }

    static void tick(ServerLevel l){
        long now=WorldTime.now(l);
        if(now<6000||now%6000!=0)return;
        var data=get(l);
        var policy=new Statecraft(l);
        policy.trade(now);
        if(now-data.lastDipTick<DIP_INTERVAL)return;
        data.lastDipTick=now;data.setDirty();
        policy.council(now,data.warSince,data.truceSince);
    }
    Nation owner(WorldChart chart,Site city){
        if(city.frontier() || sitePlayerOwner(city)!=null)return null;
        if(!owners.contains(city.key()))return city.founder();
        return chart.nations.getOrDefault(IslandLayout.HarborStyle.CODEC.byName(owners.getString(city.key())),city.founder());
    }
    UUID sitePlayerOwner(Site site){
        return playerSiteOwners.hasUUID(site.key())?playerSiteOwners.getUUID(site.key()):null;
    }
    int ownedSiteCount(UUID player){
        if(player==null)return 0;
        int n=0;
        for(String k:playerSiteOwners.getAllKeys()){
            if(playerSiteOwners.hasUUID(k) && player.equals(playerSiteOwners.getUUID(k)))n++;
        }
        return n;
    }
    int tradePactCount(UUID player){
        if(player==null)return 0;
        int n=0;
        for(var style:NATIONS)if(hasTradePact(player,style))n++;
        return n;
    }
    void transferToPlayer(Site site,UUID playerId){
        if(site.frontier() || Arcana.isSanctum(site) || !isIndependent(playerId))return;
        var oldCtrl=level==null?null:WorldDirector.controlOf(level,WorldChart.of(level.getSeed()),site);
        owners.remove(site.key());
        playerSiteOwners.putUUID(site.key(),playerId);
        setDirty();
        onSiteOwnershipChanged(site,null,playerId,oldCtrl);
    }
    Ruler ruler(Nation nation){
        return leaders.contains(nation.id())?new Ruler(leaders.getString(nation.id())):nation.ruler();
    }
    boolean transfer(Site city,Nation nation){
        if(city.frontier() || !Polity.canControl(nation.flag(),city))return false;
        var oldCtrl=level==null?null:WorldDirector.controlOf(level,WorldChart.of(level.getSeed()),city);
        playerSiteOwners.remove(city.key());
        owners.putString(city.key(),nation.id());setDirty();
        onSiteOwnershipChanged(city,nation.flag(),null,oldCtrl);
        return true;
    }
    private void onSiteOwnershipChanged(Site site,HarborStyle newOwner,UUID newPlayerOwner,WorldDirector.SiteControl oldCtrl){
        if(level==null)return;
        ShipConstruction.ownershipChanged(level,site,newOwner);
        CivicLife.onSiteOwnershipChanged(level,site);
        RealEstate.onSiteOwnershipChanged(level,site,newOwner,newPlayerOwner);
        Tournaments.abortForSiege(level,site);
        WorldDirector.afterSiteSovereigntyChanged(level,site,oldCtrl);
    }
    String appoint(Nation nation,String name){
        if(nation.flag()==CORSAIR)return "黑湾私掠团实行无领袖船长议会制，不设单一君主";
        if(!Polity.hasRuler(nation.flag()))return "自由港共和由行会执政委员会治理，不设单一君主";
        leaders.putString(nation.id(),name);setDirty();
        if(level!=null)Polity.rulerAppointed(level,nation.flag(),name);
        return "";
    }
    record Administration(Nation sovereign,Nation taxReceiver,Nation garrison,Ruler ruler) {}
    Administration control(WorldChart chart,Site s){
        var nation=owner(chart,s);
        return new Administration(nation,nation,nation,nation==null?null:currentRuler(nation));
    }
    private Ruler currentRuler(Nation nation){
        if(!Polity.hasRuler(nation.flag()))return null;
        return level==null?ruler(nation):new Ruler(Polity.get(level).ruler(nation.flag()).name);
    }

    static void commands(RegisterCommandsEvent event) {
        Colonies.commands(event);
        var root=literal("archipelago");
        for(String page:List.of("ports","towns","islands","inspect","frontier","plots"))
            root.then(literal(page).executes(c->show(c.getSource(),page)));
        var cede=literal("cede").requires(s->s.hasPermission(2));
        for(var style:NATIONS)cede.then(literal(commandNation(style)).executes(c->change(c.getSource(),style,null)));
        root.then(cede);
        root.then(literal("diplomacy").executes(c->showDiplomacy(c.getSource())));
        root.then(literal("factions").executes(c->showFactions(c.getSource())));
        root.then(diplomacyCommand("war",Relation.WAR));
        root.then(diplomacyCommand("peace",Relation.PEACE));
        root.then(literal("appoint").requires(s->s.hasPermission(2))
            .then(argument("name",StringArgumentType.greedyString()).executes(c->
                change(c.getSource(),null,StringArgumentType.getString(c,"name")))));
        root.then(literal("refreshsave").requires(s->s.hasPermission(2)).executes(c->{
            var src=c.getSource();
            if(!valid(src))return 0;
            String summary=SaveMigration.migrate(src.getLevel(),true);
            src.sendSuccess(()->Component.literal("§6[群岛] §a"+summary),false);
            return 1;
        }));
        event.getDispatcher().register(root);
    }
    private static String commandNation(HarborStyle style){return style==SAKURA?"dalan":style.getSerializedName();}
    private static LiteralArgumentBuilder<CommandSourceStack> diplomacyCommand(String name,Relation rel){
        var command=literal(name).requires(s->s.hasPermission(2));
        for(var a:NATIONS){
            var first=literal(commandNation(a));
            for(var b:NATIONS)if(a!=b)
                first.then(literal(commandNation(b)).executes(c->changeDiplomacy(c.getSource(),a,b,rel)));
            command.then(first);
        }
        return command;
    }
    private static int changeDiplomacy(CommandSourceStack src,HarborStyle a,HarborStyle b,Relation rel){
        if(!valid(src))return 0;
        var l=src.getLevel();
        var data=get(l);
        boolean pairChanged=data.relation(a,b)!=rel;
        var playerPeace=new ArrayList<String>();
        if(rel==Relation.PEACE && src.getEntity() instanceof ServerPlayer p){
            var chart=WorldChart.of(l.getSeed());
            for(var style:List.of(a,b))if(data.playerAtWar(p.getUUID(),style)){
                data.setPlayerPeace(l,p.getUUID(),style);
                playerPeace.add(chart.nations.get(style).name());
            }
        }
        String reason=rel==Relation.WAR?"行政宣战":"双方签署和平协议";
        if(!playerPeace.isEmpty())reason+="，玩家 "+src.getTextName()+" 与 "+String.join("、",playerPeace)+" 同时停火";
        UUID actor=src.getEntity() instanceof ServerPlayer player?player.getUUID():null;
        if(pairChanged)data.setRelation(l,a,b,rel,reason,true,actor);
        else if(!playerPeace.isEmpty())Exchange.get(l).pushNews(l,"战报","【停战】"+reason,-1,0,-1,0,true,actor);
        else src.sendSystemMessage(Component.literal("双方已处于"+rel.label+"状态。"));
        return 1;
    }
    private static int showDiplomacy(CommandSourceStack src){
        if(!valid(src))return 0;
        var l=src.getLevel();
        var chart=WorldChart.of(l.getSeed());
        var data=get(l);
        var last=Exchange.get(l).root.getString("lastFreight");
        if(!last.isEmpty())src.sendSystemMessage(Component.literal("【最近商路】"+last));
        var wars=new ArrayList<String>();
        var trade=new ArrayList<String>();
        for(var a:NATIONS)for(var b:NATIONS){
            if(a.ordinal()>=b.ordinal())continue;
            var rel=data.relation(a,b);
            String pair=chart.nations.get(a).name()+" / "+chart.nations.get(b).name();
            if(rel==Relation.WAR)wars.add(pair);
            if(rel==Relation.TRADE || rel==Relation.ALLY)trade.add(pair+"（"+rel.label+"）");
        }
        src.sendSystemMessage(Component.literal("【交战】"+(wars.isEmpty()?"无":String.join("、",wars))));
        src.sendSystemMessage(Component.literal("【通商与同盟】"+(trade.isEmpty()?"无":String.join("、",trade))));
        if(src.getEntity() instanceof ServerPlayer p){
            var standings=new ArrayList<String>();
            for(var style:NATIONS){
                int standing=data.standing(p.getUUID(),style);
                standings.add(chart.nations.get(style).name()+" "+standing+
                    (data.playerAtWar(p.getUUID(),style)?"（敌对）":""));
            }
            src.sendSystemMessage(Component.literal("【个人关系】"+String.join("、",standings)));
        }
        return 1;
    }
    private static boolean valid(CommandSourceStack src) {
        if(src.getLevel().getChunkSource().getGenerator() instanceof IslandGenerator)return true;
        src.sendFailure(Component.literal("请在新版海岛主世界使用。"));return false;
    }
    private static int showFactions(CommandSourceStack src){
        if(!valid(src))return 0;
        var l=src.getLevel();
        var chart=WorldChart.of(l.getSeed());
        var polity=Polity.get(l);
        for(var n:NATIONS){
            var doctrine=Polity.doctrine(n);
            src.sendSystemMessage(Component.literal((n==ASTRAL?"[隐世中立] ":doctrine.mainstream()?"[主流] ":"[混乱中立] ")
                +chart.nations.get(n).name()+" · "+doctrine.regime()+" · "+(doctrine.hasRuler()?"有领袖":"无单一领袖")
                +" · "+polity.summary(l,n)));
        }
        return NATIONS.size();
    }
    private static Site here(CommandSourceStack src,WorldChart chart) {
        var v=src.getPosition();
        return chart.at((int)Math.floor(v.x),(int)Math.floor(v.z));
    }
    private static int change(CommandSourceStack src,IslandLayout.HarborStyle flag,String name) {
        if(!valid(src))return 0;
        var chart=WorldChart.of(src.getLevel().getSeed());
        var city=here(src,chart);
        var data=get(src.getLevel());
        if(city!=null && city.frontier()){
            src.sendFailure(Component.literal("边缘无人岛由地契管理，请使用 /colony open。"));return 0;
        }
        if(city==null || city.resource() && name!=null || name!=null && (name.isBlank() || name.length()>28)){
            src.sendFailure(Component.literal("请在城内操作，统治者姓名最多 28 个字符。"));return 0;
        }
        if(name==null){
            var old=data.owner(chart,city);
            var next=chart.nations.get(flag);
            if(!data.transfer(city,next)){
                src.sendFailure(Component.literal("天驱隐修会只管辖自己的主岛。"));return 0;
            }
            Exchange.onCityConquered(src.getLevel(),city,old==null?null:old.flag(),next,
                src.getEntity() instanceof ServerPlayer player?player.getUUID():null);
        }
        else {
            var curOwner=data.owner(chart,city);
            if(curOwner==null){
                src.sendFailure(Component.literal("该城池当前属于玩家自立领地或无主岛，不设列国君主。"));return 0;
            }
            String error=data.appoint(curOwner,name);
            if(!error.isEmpty()){src.sendFailure(Component.literal(error));return 0;}
        }
        return show(src,"inspect");
    }
    private static int show(CommandSourceStack src,String page) {
        if(!valid(src))return 0;
        var chart=WorldChart.of(src.getLevel().getSeed());
        var data=get(src.getLevel());
        if(page.equals("plots")){
            var s=here(src,chart);
            if(s==null || !s.capital()){src.sendFailure(Component.literal("请先前往主城。"));return 0;}
            int x=s.x()+s.rotateX(0,-203),z=s.z()+s.rotateZ(0,-203);
            String cmd="/tp @s "+(x+.5)+" 66 "+(z+.5)+" "+s.yaw()+" 12";
            src.sendSystemMessage(Component.literal("【"+s.name()+" · 城门外建设区】  "+x+" / 66 / "+z+"    沿道路两侧选地，按 O 建设")
                .withStyle(st->st.withColor(ChatFormatting.AQUA).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,cmd))));
            return 1;
        }
        if(page.equals("inspect")){
            var s=here(src,chart);
            if(s==null){
                var n=chart.territory((int)Math.floor(src.getPosition().x),(int)Math.floor(src.getPosition().z));
                src.sendSystemMessage(Component.literal(n==null?"公海":"初始海域 · "+n.name()
                    +(Polity.hasRuler(n.flag())?"":" · "+Polity.regime(n.flag()))));return 1;
            }
            var ctrl=WorldDirector.controlOf(src.getLevel(),chart,s);
            var admin=data.control(chart,s);
            var n=admin.sovereign();
            var culture=s.culture();
            String ownerHeader=ctrl.isPlayerOwned()?(ctrl.displayName()+" 〔玩家直辖〕")
                :(n==null?"无主岛":n.name()+" · "+(Polity.hasRuler(n.flag())?admin.ruler().name():Polity.regime(n.flag())));
            String line=s.name()+"  |  "+ownerHeader+
                (n==null || Polity.doctrine(n.flag()).mainstream()?"":n.flag()==ASTRAL?" 〔隐世中立〕":" 〔混乱中立〕")+"\n"+
                (culture==null?"多文化聚居":culture.name+"文化    特产 "+culture.goods+"    本地兵种 "+culture.troop);
            if(n!=null)line+="\n税收归属 "+admin.taxReceiver().name()+"    驻军 "+admin.garrison().name();
            else if(ctrl.isPlayerOwned())line+="\n税收归属 "+ctrl.displayName()+"    驻军 领地直辖守备";
            src.sendSystemMessage(Component.literal(line).withStyle(ChatFormatting.GOLD));return 1;
        }
        List<Site> sites=switch(page){case "ports"->chart.capitals;case "towns"->chart.towns;default->chart.resources;};
        if(page.equals("frontier")){
            var pos=src.getPosition();
            int a=(int)Math.floor(pos.x)>>7,b=(int)Math.floor(pos.z)>>7;
            var found=new HashSet<Site>();var campaign=Campaign.get(src.getLevel());
            for(int x=a-32;x<=a+32;x++)for(int z=b-32;z<=b+32;z++)
                for(var s:chart.tile(x,z))if(s.resource() && data.owner(chart,s)==null && data.sitePlayerOwner(s)==null &&
                    !campaign.root.getCompound("c:"+s.key()).hasUUID("owner"))found.add(s);
            sites=found.stream().sorted(Comparator.comparingDouble(s->Math.hypot(pos.x-s.x(),pos.z-s.z()))).limit(6).toList();
            if(sites.isEmpty()){src.sendFailure(Component.literal("附近未找到无主岛。"));return 0;}
        }
        src.sendSystemMessage(Component.literal("本世界航图   ·   点击地名靠岸，悬停查看归属").withStyle(ChatFormatting.GOLD));
        var row=Component.empty();
        int i=0;
        for(var s:sites) {
            var ctrl=WorldDirector.controlOf(src.getLevel(),chart,s);
            Nation nation=data.owner(chart,s);
            String cmd="/tp @s "+(s.dockX()+.5)+" 66 "+(s.landing()+.5)+" "+s.yaw()+" -6";
            String title=s.resource()?ISLANDS[s.kind()]:s.capital()?s.name():s.founder().port()+" "+(i+1);
            String hint=(ctrl.isPlayerOwned()?ctrl.displayName()+" 〔玩家直辖〕":nation==null?"无主岛":nation.name()+" · "
                +(Polity.hasRuler(nation.flag())?data.currentRuler(nation).name():Polity.regime(nation.flag())))
                +"\n"+s.dockX()+", 66, "+s.landing();
            row.append(Component.literal("【"+title+"】").withStyle(st->st
                .withColor(nation!=null && nation.free()?ChatFormatting.LIGHT_PURPLE:ChatFormatting.AQUA)
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,Component.literal(hint)))
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,cmd))));
            if(++i%3==0 || i==sites.size()){src.sendSystemMessage(row);row=Component.empty();}
        }
        return i;
    }

    // ---- 1.3.0 Interactive Player Diplomacy: Mercenary Charters, Trade Pacts, Mediation & Prisoner Exchange ----

    HarborStyle mercenaryEmployer(ServerLevel l, UUID player) {
        var entry = playerMerc.getCompound(player.toString());
        if (entry.isEmpty()) return null;
        if (WorldTime.now(l) >= entry.getLong("until")) {
            playerMerc.remove(player.toString());
            setDirty();
            return null;
        }
        return HarborStyle.CODEC.byName(entry.getString("nation"));
    }

    boolean hasTradePact(UUID player, HarborStyle nation) {
        return isNation(nation) && !playerAtWar(player, nation)
            && playerPacts.getCompound(player.toString()).getBoolean(nation.getSerializedName());
    }

    boolean playerHostileTo(ServerLevel l, UUID player, HarborStyle nation) {
        if (!isNation(nation) || player == null) return false;
        if (playerAtWar(player, nation)) return true;
        if (nation != CORSAIR && nation != ASTRAL && CorsairWay.isBlackFlagRaised(l, player)) return true;
        var emp = mercenaryEmployer(l, player);
        return emp != null && atWar(emp, nation);
    }

    static int mediateCost(int standing) {
        return Math.clamp(450 + Math.max(0, -standing - 25) * 12, 450, 1350);
    }

    static int mediateCostFor(ServerLevel l, ServerPlayer p, int standing) {
        int base = mediateCost(standing);
        var site = WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ());
        boolean freeportDiscount = (site != null && site.style() == NEUTRAL)
            || get(l).standing(p.getUUID(), NEUTRAL) >= 30;
        return freeportDiscount ? (int) Math.round(base * 0.80) : base;
    }

    static void openDiplomacy(ServerPlayer p) {
        var l = p.serverLevel();
        var realms = get(l);
        var chart = WorldChart.of(l.getSeed());
        var polity = Polity.get(l);
        var hero = Campaign.get(l).hero(p.getUUID());
        var merc = realms.mercenaryEmployer(l, p.getUUID());

        var v = new Bulletin("🕊 群岛外交总览 · 条约、雇佣契约与停战调停",
            "身份：" + realms.factionName(l, p.getUUID())
                + (merc == null ? "" : " · 雇佣契约：" + chart.nations.get(merc).name())
                + " · 银 " + hero.getInt("silver"));

        // Summary of active NPC wars & alliances
        var wars = new ArrayList<String>();
        var allies = new ArrayList<String>();
        for (var a : NATIONS) for (var b : NATIONS) {
            if (a.ordinal() >= b.ordinal()) continue;
            var rel = realms.relation(a, b);
            String pair = chart.nations.get(a).name() + "×" + chart.nations.get(b).name();
            if (rel == Relation.WAR) wars.add(pair);
            else if (rel == Relation.ALLY) allies.add(pair);
        }
        v.addRow("当前交战阵线", wars.isEmpty() ? "群岛暂无全面战争" : String.join(" · ", wars), "", 0xffff6f6f, -1, wars.size() + "场", true);
        v.addRow("现存军事同盟", allies.isEmpty() ? "暂无正式军事同盟" : String.join(" · ", allies), "", 0xff7ae3a0, -1, allies.size() + "盟", true);

        for (var n : NATIONS) {
            var nat = chart.nations.get(n);
            int st = realms.standing(p.getUUID(), n);
            boolean hostile = realms.playerAtWar(p.getUUID(), n);
            boolean pact = realms.hasTradePact(p.getUUID(), n);
            int nWars = realms.warCount(n);
            String state = hostile ? "敌对交战" : pact ? "通商特许" : standingLabel(st);
            String detail = "好感 " + signedStanding(st) + " · " + polity.ledger(n).stance.label
                + " · 舰 " + polity.totalShips(n) + (nWars > 0 ? " · 交战中(" + nWars + ")" : "");
            boolean offerMerc = !hostile && nWars > 0 && realms.faction(p.getUUID()) == null && !realms.isIndependent(p.getUUID())
                && merc == null && n != ASTRAL && n != NEUTRAL;
            if (hostile) {
                int cost = mediateCostFor(l, p, st);
                v.addRow("🕊 赔款停战 · " + nat.name() + "（" + cost + "银）",
                    detail + " · 立即恢复中立航行（自由港仲裁可享8折）",
                    "dip mediate " + n.getSerializedName(), 0xffff9e5e, -1, "停战", false);
            } else if (offerMerc) {
                v.addRow("⚔ 签署战时雇佣契约 · " + nat.name() + "（+260银）",
                    detail + " · 保留中立身份，领战时津贴并协防助战",
                    "dip merc " + n.getSerializedName(), 0xffedc579, -1, "雇佣", false);
            }
            if (!hostile && !pact && (st >= 25 || p.isCreative()) && n != CORSAIR) {
                v.addRow("📜 缔结通商特许 · " + nat.name() + "（650银）",
                    detail + " · 永久降低本国港口商贸关税并增进好感 +10",
                    "dip trade " + n.getSerializedName(), 0xff7ae3a0, -1, "通商", false);
            } else if (!hostile && !offerMerc) {
                v.addRow(nat.name() + " · " + state, detail, "",
                    pact ? 0xff7ae3a0 : st >= 20 ? 0xff6fd1c4 : 0xff9ec2d8, Math.clamp((st + 100) / 2, 0, 100), state, true);
            }
        }
        v.addRow("返回航海手账 · U", "", "party", 0xff8ea6b5, -1, "返回", false);
        v.open(p);
    }

    static int routeDiplomacy(ServerPlayer p, String[] a) {
        String verb = a.length > 1 ? a[1] : "open";
        if (verb.equals("open")) { openDiplomacy(p); return 1; }
        if (!WorldDirector.ensureActionAllowed(p, WorldDirector.ActionKind.ALLEGIANCE_CHANGE)) return 0;
        if (a.length < 3) return 0;
        var style = HarborStyle.CODEC.byName(a[2]);
        if (!isNation(style)) return 0;
        var l = p.serverLevel();
        var realms = get(l);
        var chart = WorldChart.of(l.getSeed());
        var nat = chart.nations.get(style);
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        switch (verb) {
            case "mediate" -> {
                if (!realms.playerAtWar(p.getUUID(), style)) {
                    Campaign.msg(p, "你与「" + nat.name() + "」并未处于敌对状态。");
                    return 0;
                }
                int cost = mediateCostFor(l, p, realms.standing(p.getUUID(), style));
                if (!Campaign.pay(p, hero, cost)) return 0;
                realms.setPlayerPeace(l, p.getUUID(), style);
                Exchange.get(l).pushNews(l, "政局", "自由船长「" + p.getScoreboardName() + "」向"
                    + nat.name() + "缴纳 " + cost + " 银币和解金，双方恢复通航。", -1, 0, -1, 0, false, p.getUUID());
                Campaign.msg(p, "🕊 已与「" + nat.name() + "」达成停战和解！所有港口恢复正常通商。");
                openDiplomacy(p);
                return 1;
            }
            case "merc" -> {
                if (realms.faction(p.getUUID()) != null || realms.isIndependent(p.getUUID())
                    || realms.mercenaryEmployer(l,p.getUUID()) != null || style == ASTRAL || style == NEUTRAL
                    || realms.playerAtWar(p.getUUID(),style)) {
                    Campaign.msg(p, "仅自由中立船长可签署战时雇佣契约。");
                    return 0;
                }
                if (realms.warCount(style) == 0) {
                    Campaign.msg(p, "「" + nat.name() + "」当前并未处于战争状态。");
                    return 0;
                }
                var entry = Campaign.section(realms.playerMerc, p.getUUID().toString());
                entry.putString("nation", style.getSerializedName());
                entry.putLong("until", WorldTime.now(l) + 72_000L);
                realms.adjustPlayerStanding(l, p.getUUID(), style, 12);
                realms.setDirty();
                Campaign.inc(hero, "silver", 260);
                Campaign.inc(hero, "rep", 3);
                camp.setDirty();
                Campaign.msg(p, "⚔ 已与「" + nat.name() + "」签署战时私掠/助战雇佣契约！获签约金 260银、好感 +12（保留中立身份）。");
                openDiplomacy(p);
                return 1;
            }
            case "trade" -> {
                if (style==CORSAIR || realms.playerAtWar(p.getUUID(),style) || realms.hasTradePact(p.getUUID(), style)) return 0;
                if (realms.standing(p.getUUID(), style) < 25 && !p.isCreative()) {
                    Campaign.msg(p, "需与「" + nat.name() + "」好感达到 +25 以上方可缔结通商特许。");
                    return 0;
                }
                if (!Campaign.pay(p, hero, 650)) return 0;
                Campaign.section(realms.playerPacts, p.getUUID().toString()).putBoolean(style.getSerializedName(), true);
                realms.adjustPlayerStanding(l, p.getUUID(), style, 10);
                realms.setDirty();
                Campaign.msg(p, "📜 已与「" + nat.name() + "」缔结通商特许协定！该国港口贸易关税大幅减免！");
                openDiplomacy(p);
                return 1;
            }
            default -> { return 0; }
        }
    }
}
