package cn.archipelago;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.*;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import static cn.archipelago.WorldChart.*;
import static cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.Folk.Job.*;

final class Campaign extends SavedData {
    final CompoundTag root;
    transient ServerPlayer traveller;
    transient long lastWorldStep = Long.MIN_VALUE;
    Campaign(){this(new CompoundTag());}
    Campaign(CompoundTag t){root=t;}
    static Campaign get(ServerLevel l){
        return l.getDataStorage().computeIfAbsent(new Factory<>(Campaign::new,(t,r)->new Campaign(t)),"archipelago_campaign");
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider access){return root.copy();}
    static CompoundTag section(CompoundTag t,String key){
        if(!t.contains(key,10))t.put(key,new CompoundTag());
        return t.getCompound(key);
    }
    static void inc(CompoundTag t,String k,int x){
        long next=(long)t.getInt(k)+x;
        t.putInt(k,(int)Math.clamp(next,0L,(long)Integer.MAX_VALUE));
    }
    static void msg(ServerPlayer p,String s){p.sendSystemMessage(Component.literal("§6[群岛] §f"+s));}
    static long day(ServerLevel l){return WorldTime.now(l)/24000;}
    CompoundTag hero(UUID uuid){
        var t=section(root,"p:"+uuid);
        if(!t.contains("roster")){
            t.putInt("silver",420);t.putInt("food",48);t.putInt("morale",85);
            t.putString("order","follow");t.put("roster",new ListTag());setDirty();
        }
        return t;
    }
    static boolean astralDiscovered(ServerPlayer p){
        return p.isCreative() || get(p.serverLevel()).hero(p.getUUID()).getBoolean("astralDiscovered");
    }
    static ListTag roster(CompoundTag h){return h.getList("roster",10);}
    static CompoundTag find(CompoundTag h,long id){
        for(int i=0;i<roster(h).size();i++)if(roster(h).getCompound(i).getLong("id")==id)return roster(h).getCompound(i);
        return null;
    }
    static int wages(CompoundTag h){
        int w=0;
        for(int i=0;i<roster(h).size();i++){
            var s=roster(h).getCompound(i);
            w+=Troops.wage(s.getInt("tier"))+(s.getBoolean("mystic")?4:0);
        }
        return w;
    }
    static int regularCap(CompoundTag h){
        return Reputation.soldierCapacity(h.getInt("rep"))+Arcana.leadership(h)*4;
    }
    static int capacity(CompoundTag h){return regularCap(h);}
    static int mysticCap(CompoundTag h){
        return Math.min(10,1+Math.max(0,h.getInt("rep"))/Reputation.MYSTIC_SLOT_STEP);
    }
    static int regularCount(CompoundTag h){
        int n=0;
        for(int i=0;i<roster(h).size();i++)if(!roster(h).getCompound(i).getBoolean("mystic"))n++;
        return n;
    }
    static int mysticCount(CompoundTag h){
        int n=0;
        for(int i=0;i<roster(h).size();i++)if(roster(h).getCompound(i).getBoolean("mystic"))n++;
        return n;
    }
    static String moraleLabel(int m){
        if(m>=85)return "高昂";if(m>=45)return "稳定";if(m>=20)return "低迷";return "崩溃";
    }
    static void addMorale(ServerLevel l,UUID id,int delta){
        var d=get(l);var h=d.hero(id);
        int eff=delta<0?(int)Math.min(-1,Math.round(delta*(1.0-Arcana.leadership(h)*0.05))):delta;
        if(eff<0 && CorsairWay.isPirate(l,id) && CorsairWay.hasCode(l,0))eff=Math.min(-1,(eff-1)/2);
        h.putInt("morale",Math.clamp(h.getInt("morale")+eff,0,100));
        d.setDirty();
    }
    static void addHonor(ServerLevel l,UUID id,int delta){
        var d=get(l);var h=d.hero(id);
        h.putInt("honor",Math.clamp(h.getInt("honor")+delta,-100,100));
        d.setDirty();
    }
    static String honorLabel(int h){
        if(h>=35)return "侠义";if(h>=10)return "守序";if(h>-10)return "中立";if(h>-35)return "桀骜";return "恶名";
    }
    static String finances(CompoundTag h){
        int hon=h.getInt("honor"),mor=h.getInt("morale");
        return "银 "+h.getInt("silver")+"  粮 "+h.getInt("food")+"  士气 "+mor+"("+moraleLabel(mor)+")  名望 "+h.getInt("rep")+
            "  道德 "+hon+"("+honorLabel(hon)+")  日薪 "+wages(h);
    }
    boolean cooling(String key,long now){return section(root,"respawn").getLong(key)>now+root.getLong(WorldTime.OFFSET);}
    CompoundTag town(Site site,ServerLevel l){
        var t=section(root,"c:"+site.key());
        if(!t.contains("day")){
            t.putLong("day",day(l));t.putInt("pop",site.capital()?720:site.resource()?20:154);
            t.putInt("stock",site.capital()?16:6);t.putInt("guard",site.capital()?50:8);
            t.putInt("grain",100);t.putInt("fund",120);setDirty();
        }
        long days=day(l)-t.getLong("day");
        if(days>0){
            int n=(int)Math.min(days,365);
            t.putInt("stock",Math.min(20,t.getInt("stock")+n*(3+t.getInt("barracks"))));
            if(Sieges.get(l).siegeAt(site)==null)t.putInt("grain",Math.min(5000,t.getInt("grain")+n*(5+t.getInt("farm")*15)));
            t.putInt("fund",Math.min(50000,t.getInt("fund")+n*(t.getInt("pop")/12+t.getInt("market")*9)));
            Commonwealth.reinforce(l,site,t,n);
            t.putInt("pop",Math.min((site.capital()?850:site.resource()?30:200)+t.getInt("house")*20,t.getInt("pop")+n*2));
            t.putLong("day",day(l));setDirty();
        }
        return t;
    }
    static void talk(ServerPlayer user,Folk f){
        var l=user.serverLevel();var data=get(l);
        if(f.onDeck && f.deckShip!=null && f.deckShip.tag.getInt("kind")==2 && !f.deckShip.tag.getBoolean("wreck")){
            Navigation.openMerchantCaptain(user,f.deckShip,f);
            return;
        }
        speakGreeting(user,f);
        if(Tournaments.isHerald(f)){
            Tournaments.openBoard(user,f.site);
            return;
        }
        if(WanderingMystics.handleTalk(user,f))return;
        if(RealEstate.handleEmployeeTalk(user,f))return;
        if(CorpGuilds.handleTalk(user,f))return;
        if(AstralOrder.isSeller(f)){
            AstralOrder.openShop(user,f,f.key.startsWith("astral_hq:"));
            return;
        }
        if(CivicLife.handleTalk(user,f))return;
        if(f.job==TROOP){
            if(user.getUUID().equals(f.captain))data.unit(user,Long.parseLong(f.key.substring(2)));
            else msg(user,"这是其他队长的士兵。");
        }else if(f.site!=null)data.contact(user,f);
    }
    private static void speakGreeting(ServerPlayer p,Folk f){
        if(p==null || f==null || !f.isAlive())return;
        var l=p.serverLevel();
        long now=l.getGameTime();
        var mem=f.getPersistentData();
        if(now-mem.getLong("lastGreetTick")<25 && p.getUUID().toString().equals(mem.getString("lastGreetWho")))return;
        mem.putLong("lastGreetTick",now);
        mem.putString("lastGreetWho",p.getUUID().toString());

        var rng=l.random;
        String speaker=(f.customTitle.isEmpty()?f.job.title:f.customTitle)
            +(f.person.isEmpty()?"":(" · "+f.person));
        boolean atSiege=f.site!=null && Sieges.get(l).siegeAt(f.site)!=null;
        String[] lines;

        if(Tournaments.isHerald(f)){
            if(f.site!=null && !Tournaments.isTournamentDay(l,f.site)){
                int wait=Tournaments.daysUntilNextTournament(l,f.site);
                lines=new String[]{
                    "今日并无正式比武大会，下次可参加还要等 "+wait+" 天！休赛期可以随时来打一场六人随机乱战！",
                    "本港正式比武将在 "+wait+" 天后召开，今天想活动筋骨的话，无限制六人乱战随时开场！"
                };
            }else{
                lines=new String[]{
                    "今日正是本港正式比武开赛日！你既可亲自下场争冠，也能坐上看台赛前下注赌斗！",
                    "各路好手与非凡者齐聚一堂！正式比武可亲自参赛或观战押注，六人随机乱战也随时开放！"
                };
            }
        }else if(WanderingMystics.isWanderer(f)){
            String wid=f.key.substring(WanderingMystics.KEY_PREFIX.length());
            int aff=WanderingMystics.affection(l,p.getUUID(),wid);
            if(aff>=40){
                lines=new String[]{
                    "老朋友，海风正顺！若需副官掌舰或登舷破阵，尽管开口。",
                    "与船长并肩总有痛快仗打，今日想去哪片海域闯闯？",
                    "药给我放在随从面板，我会看时机用。到了战场才发现忘带，谁都帮不了我。",
                    "我到了晋升的时候，先跟我核对你读过的配方。咱们要用的灵材是一样的。"
                };
            }else if(aff<=-15){
                lines=new String[]{
                    "有事直说，莫耽搁了我的修行。",
                    "海上刀剑无眼，咱们井水不犯河水。"
                };
            }else if(f.effectiveMysticPath()==3){
                lines=new String[]{
                    "性命双修，金光护体；若遇海渊妖邪，便叫它尝尝绛宫五雷！",
                    "修道之人亦需行万里海路，船长船上可缺压阵之人？"
                };
            }else{
                lines=new String[]{
                    "群岛十海潮汐诡谲，我在各港游历磨砺序列，船长可要交换秘材？",
                    "非凡之路贵在实战历练，若有好船好炮，我倒不介意随航一程。",
                    "我在这儿只歇几天。你要问秘方，趁我还没去下一座港。",
                    "你打到不认得的灵材，先看看配方缺哪一味。旧识上回把主材卖了，后来又买回来。",
                    "急着升阶也得给自己留点药。我的人见过灵力用空还想接着施法的，那一仗很不好打。"
                };
            }
        }else if(CorpGuilds.isOrgNpc(f)){
            if(f.key.startsWith(CorpGuilds.CORP_PREFIX)){
                lines=new String[]{
                    "欢迎莅临本商号总部！本号现货直通船坞大库，大宗采购皆按实时牌价结算。",
                    "近来海运与战局牵动大盘，船长除了采购特产，也不妨在交易所多留意本号行情！",
                    "只要银币到位，无论是紧俏军械、精工甲胄还是压舱特产，本号即刻调拨！"
                };
            }else{
                lines=new String[]{
                    "本城各大船行与堂口同气连枝，船长若肯赞助备料，日后修船造舰自当优先照拂。",
                    "码头上的风吹草动都瞒不过商帮的耳朵，想打听政局与船材行情找我就对了。"
                };
            }
        }else if(AstralOrder.isSeller(f)){
            lines=new String[]{
                "群星与海渊皆有定数，隐修会的秘材只售予有缘之人。",
                "若在海外斩获异兽灵材，或愿替修会护送典籍，总坛自不吝惜真传。",
                "渊潮暗流渐起，备好灵剂与法宝再出远海吧。"
            };
        }else if(f.job==TROOP && p.getUUID().equals(f.captain)){
            lines=f.morale>=75?new String[]{
                "船长！弟兄们士气高昂，随时听令登船或冲锋！",
                "刀已磨快、铳已上膛，您指哪儿咱们就打哪儿！"
            }:f.morale<35?new String[]{
                "船长……军粮和饷银有些吃紧，弟兄们肚里实在没底啊。",
                "连日奔波大伙都有些疲乏，若能靠港去酒馆犒劳一顿就好了。"
            }:new String[]{
                "在！请船长下达作战与编队号令！",
                "装备与阵位均已就绪，随时可以拔锚起航。"
            };
        }else if(f.job==RULER){
            lines=atSiege?new String[]{
                "敌寇犯境！传令全城守军与内阁随我迎击，决不退让半步！",
                "敢踏上本港滩头，定叫来犯之敌有来无回！"
            }:switch(f.style){
                case SAKURA -> new String[]{"四海商路以水师为屏藩，壮士若愿效力大宁，朝廷必不负功臣。","明州船政与六部法度井然，大洋之上当扬我天朝威仪。"};
                case SOUTHERN -> new String[]{"以圣剑与骑士之名，莱万特的舰旗终将遍插南洋诸海！","瓦伦的美酒敬勇敢的船长，王廷随时欢迎强者效命。"};
                case NORTHERN -> new String[]{"北境不养怯懦之辈！唯有寒铁与战斧能守住峡湾航道！","风雪越烈，维京儿郎的战意越盛！"};
                case SAFFRON -> new String[]{"黄金、香料与弯刀铸就了巴尔卡的荣光，愿真风助你远航。","在萨法尔，守信的商人能赚尽金币，背信的敌人只配喂沙暴。"};
                case LAGOON -> new String[]{"潮汐养育百岛，顺应海灵者方能在暗礁与风暴间安然归航。","南洋诸部同进同退，朋友来了有珍珠鲜鱼，豺狼来了有鱼叉怒潮！"};
                case FOUNDRY -> new String[]{"煤炭、重钢与蒸汽火炮才是新时代的海洋法则！","入籍莱茵工业同盟，你将见识真正碾压旧木船的重工火力。"};
                case WINDMILL -> new String[]{"风车转一圈，联省的商船便已赚回一舱白银！","海洋属于最懂风向与金融的人，欢迎来到泽兰议事厅。"};
                case NEUTRAL -> new String[]{"自由港不问出身与旗号——唯有契约、银币与公允仲裁高于一切。","若与他国结怨，本港国际仲裁所随时可为你斡旋停战。"};
                case CORSAIR -> new String[]{"哈哈哈！在黑湾只有火炮口径和《海盗法典》说了算！","想要发财就挂起黑旗去劫那些肥得流油的商船队吧！"};
                case ASTRAL -> new String[]{"凡俗争霸不过沧海一粟，天驱隐修会只为镇守深渊裂隙而存。","星轨已示警兆，愿你的罗盘莫在黑潮中迷失。"};
                default -> new String[]{"远来是客，本港政务与军需皆可在此商议。"};
            };
        }else if(f.job==LORD || !f.officerId.isEmpty() || f.job==OFFICER){
            lines=atSiege?new String[]{
                "港口正处战时戒严！随我拔刃出厅，把登陆之敌赶下大海！",
                "岸防吃紧，所有军官听令，与守备军协同死守街巷！"
            }:new String[]{
                "本港防务、兵源征募与官方悬赏皆由府署统筹，船长请讲。",
                "近来外海不太平，若你麾下战舰得力，不妨接几桩海事公干。",
                "治军如行船，粮饷、火器与阵法缺一不可。"
            };
        }else if(f.job==INN){
            lines=new String[]{
                "客官里面请！刚开桶的麦酒和热腾腾的炖肉，犒劳弟兄最提士气！",
                "酒馆里坐着的不少好汉和游历非凡者都在等一位出手阔绰的船长呢！"
            };
        }else if(f.job==SMITH || f.key.startsWith("civic:wpn:") || f.key.startsWith("civic:arm:")){
            lines=new String[]{
                "好钢配好汉！刚出炉的制式兵刃、重甲与火铳，挑一件趁手的吧！",
                "出海打接舷战，甲胄薄一分便是生死之别，尽管放心本铺手艺！"
            };
        }else if(f.key.startsWith("civic:gro:") || f.job==FARM || f.job==FISH){
            lines=new String[]{
                "远航最怕断粮坏血，多备些干粮、熏鱼和果蔬才稳当！",
                "今早刚靠岸的新鲜渔获与军粮，价钱公道童叟无欺！"
            };
        }else if(f.job==GUARD){
            lines=atSiege?new String[]{
                "敌军压境！守住街口与炮台，绝不后退！",
                "刀剑出鞘！保护城港！"
            }:f.style==HarborStyle.CORSAIR?new String[]{
                "在黑湾走路把招子放亮些，没人替你管钱袋！",
                "只要不惹海盗王和五位将军的船队，爱干啥干啥。"
            }:new String[]{
                "港口重地，请遵守城邦法度，切勿擅闯私宅。",
                "海面风平浪静，岸防炮台一切正常。"
            };
        }else{
            lines=f.style==HarborStyle.CORSAIR?new String[]{
                "听说东海将军昨晚又劫了一艘满载丝绸的大商船，酒馆正闹腾呢！",
                "嘿，新面孔！来黑湾是销赃还是招水手？"
            }:new String[]{
                "看这风向，今天出港顺风得很呐！",
                "最近电报上说外海常有商船队往来，码头生意越发热闹了。",
                "船长好！若是顺路，能不能帮街坊捎个口信或带点物资？"
            };
        }
        String chosen=HarborTalk.choose(p,f,atSiege,lines[rng.nextInt(lines.length)]);
        p.sendSystemMessage(Component.literal("§6["+speaker+"] §f「"+chosen+"」"));
    }
    static boolean recruiter(Folk.Job j){return j==OFFICER || j==INN || j==LORD || j==RULER || j==CITIZEN;}
    static int maxRank(Folk f){
        return switch(f.job){case LORD,RULER->5;case OFFICER->4;case INN->3;default->1;};
    }
    static HarborStyle local(Folk f){
        return f.site.resource()?Outpost.palette(f.site.kind()):f.site.style();
    }
    static boolean permits(Folk f){
        return f.job==LORD || f.job==RULER || f.site.resource() && f.job==GUARD;
    }
    static int price(Folk f,int tier){
        return Troops.recruitCost(local(f),tier);
    }
    static int required(int tier){return Reputation.soldierRequirement(tier);}
    private static boolean canIssueRelic(Folk f,Nation national,HarborStyle sworn){
        if(national==null || sworn!=national.flag() || f.style!=sworn)return false;
        return Polity.hasRuler(sworn)?f.job==RULER:f.job==LORD;
    }
    void contact(ServerPlayer p,Folk f){
        var l=p.serverLevel();var t=town(f.site,l);var h=hero(p.getUUID());
        String prefix=f.getId()+" ";
        var view=new Bulletin((f.customTitle.isEmpty()?f.job.title:f.customTitle)+" · "+f.person,finances(h));
        HarborTalk.show(view,p,f);
        Sparring.offer(view,f);
        var realms=Realms.get(l);
        var national=realms.owner(WorldChart.of(l.getSeed()),f.site);
        String standing="";
        if(national!=null){
            int value=realms.standing(p.getUUID(),national.flag());
            standing="好感 "+Realms.signedStanding(value)+"("+Realms.standingLabel(value)+")    ";
        }
        if(!f.officerId.isEmpty() || f.job==RULER){
            var polity=Polity.get(l);
            var officer=f.officerId.isEmpty() && national!=null?polity.ruler(national.flag()):polity.officer(f.officerId);
            if(officer!=null){
                var doctrine=Polity.doctrine(officer.nation);
                view.add("国策 · "+doctrine.regime(),doctrine.traitSummary(),"");
                view.add(officer.title+" · "+officer.personality.label,polity.summary(l,officer.nation),"");
            }
            view.add("势力战略地图 · G","疆域 / 外交 / 舰队","chart");
        }
        var chart=WorldChart.of(l.getSeed());
        var ctrl=WorldDirector.controlOf(l,chart,f.site);
        var sworn=realms.faction(p.getUUID());
        boolean sameFaction=national!=null && sworn==national.flag();
        boolean ownFief=p.getUUID().equals(ctrl.playerOwner());
        view.add(f.site.name()+"    "+ctrl.displayName()+"  ·  阵营:"+realms.factionName(l,p.getUUID()),
            standing+"人口 "+t.getInt("pop")+"    驻军 "+t.getInt("guard")+"    可招募 "+t.getInt("stock")+"    "+(f.site.culture()==null?"多文化":f.site.culture().name),"");
        if(ownFief && (f.job==LORD || f.job==OFFICER || f.job==GUARD)){
            WorldDirector.settleConqueredFiefs(l);
            view.add("🏛 直辖城池政务与防务",
                "待领税银 "+t.getInt("fiefTreasury")+" 银 · 驻军 "+t.getInt("guard")+"/"+WorldDirector.fiefMaxGarrison(f.site)+" · 岸防维护",
                "colony fief_view "+f.site.key());
        }
        if((f.job==LORD || f.job==RULER && (f.officerId.isEmpty() || national!=null && f.style==national.flag())) && national!=null){
            boolean hostile=realms.playerAtWar(p.getUUID(),national.flag()) || (sworn!=null && realms.atWar(sworn,national.flag()));
            if(hostile){
                view.add("议和 · "+national.name(),"200银停战","truce "+prefix.trim());
                var siegePlan=WorldDirector.planPlayerSiege(l,p,f.site,false);
                if(siegePlan.mode()!=WorldDirector.SiegeMode.BLOCKED && siegePlan.mode()!=WorldDirector.SiegeMode.DEFEND){
                    String capTitle=siegePlan.mode()==WorldDirector.SiegeMode.PIRATE_PLUNDER?"劫掠此城码头"
                        :siegePlan.mode()==WorldDirector.SiegeMode.ANTI_PIRATE_PURGE?"清剿海盗港口":"攻占此城";
                    view.add(capTitle,p.isCreative()?"直接接管":"驻军 "+t.getInt("guard")+" · 需≤"+Sieges.guardBreachLimit(f.site)+" · 破防后占守核心","capture "+prefix.trim());
                }
            }
            if(sworn==null && !realms.isIndependent(p.getUUID()))view.add("宣誓加入 "+national.name(),Realms.joinRequirement(national.flag())
                .replace(" >= ","≥").replace(" <= ","≤").replace(" 且 "," · ")
                .replace("缴纳 300 银币行会保证金","保证金300银").replace("（入籍享莱茵火器 65 折优惠）"," · 莱茵火器65折")
                .replace("（偏重秘仪灵觉探索）",""),"join "+prefix.trim());
            else if(sameFaction)view.add("脱离 "+national.name(),"自由中立 · 声望-5 · 好感-15","leave "+prefix.trim());
            if(canIssueRelic(f,national,sworn)){
                var relic=Relics.forFaction(national.flag());
                view.add("请领法宝 · "+relic.getDescription().getString(),"380银 · 名望≥100","trade "+prefix+"relic");
            }
            ShipBlueprints.addLordExchangeRow(view,p,f,national);
        }
        if(f.site.style()==HarborStyle.CORSAIR && (f.job==RULER || f.job==LORD || f.job==OFFICER || f.job==INN)){
            view.add("☠ 黑旗海盗之路 · 黑湾夺位与销赃",
                CorsairWay.isPirate(h)
                    ?("位阶 "+CorsairWay.rankTitle(CorsairWay.rank(h))+" · 恶名 "+CorsairWay.infamy(h)+" · 待销赃货 "+CorsairWay.booty(h)+"银")
                    :"双旗切换 / 黑市销赃 / 挑战五大海盗将军与海盗王",
                "corsair open");
        }
        if(f.job==LORD || f.job==RULER || f.job==OFFICER || f.job==TRADE || (f.site.style()==HarborStyle.CORSAIR && f.job==INN)){
            boolean corsairBoard=Contracts.isCorsairBoard(l,f.site);
            view.add(corsairBoard?"☠ 黑湾暗杀悬赏榜":"港口委托与悬赏",
                corsairBoard?("刺杀列国领袖 / 势力非凡者 / 游历非凡者 · 高额赏银 · 上限"+Contracts.MAX_ACTIVE)
                    :("货运 / 军需 / 剿怪 / 海战 · 上限"+Contracts.MAX_ACTIVE),
                "contracts");
        }
        if(!f.site.resource() && (f.job==LORD || f.job==RULER || f.job==OFFICER || f.job==INN)){
            view.add("城邦竞技场","六人随机乱战 / 正式比武参赛与赌斗观战","tourney open "+f.site.key());
        }
        OccultItems.addShopRows(view,f);
        if(f.mystic && f.captain==null){
            String mKey=!f.officerId.isEmpty()?f.officerId:(!f.polityMysticId.isEmpty()?f.polityMysticId:f.key);
            int mAff=WanderingMystics.affection(l,p.getUUID(),mKey);
            view.add("✦ 非凡者私交好感 · "+mAff+" ("+WanderingMystics.affectionLabel(mAff)+")",
                "仅非凡者 NPC 具备个人好感度，可赠予大航海特产酒饮/帽饰/罗盘增进私交","");
            ItemStack seaGift=WanderingMystics.findMaritimeGift(p);
            if(!seaGift.isEmpty()){
                int gain=MaritimeItems.giftAffectionValue(seaGift,f.style);
                view.add("🎁 赠予航海特产 · "+seaGift.getHoverName().getString()+"（好感 +"+gain+"）",
                    "消耗 1 份，契合其势力文化可获额外好感","giftmystic "+prefix.trim());
            }
        }
        if(f.job==INN){
            int feastCost=60+roster(h).size()*2;
            view.add("酒馆犒劳全军",feastCost+"银 · 士气+18 · 全员忠诚+6 · 伤员加速恢复","feast "+prefix.trim());
            var specs=MaritimeItems.portSpecialties(local(f));
            for(int si=0;si<specs.size();si++){
                var sp=specs.get(si);
                view.add("⚓ 大航海特产 · "+sp.item().get().getDescription().getString(),
                    sp.silver()+"银 · 可饮用/佩戴/赠予非凡者增好感","trade "+prefix+"sea_"+si);
            }
            addMysticRecruitRows(view,p,f);
        }
        if(recruiter(f.job)){
            for(int rank=1;rank<=maxRank(f);rank++)for(int line=0;line<(rank<3?1:3);line++){
                int cost=price(f,rank);
                view.add("招募    T"+rank+"   "+Troops.title(local(f),rank,line),
                    cost+"银 · 日薪"+Troops.wage(rank)+"银 · 声望≥"+required(rank),"hire "+prefix+rank+" "+line);
            }
        }
        if(f.job==OFFICER || f.job==GUARD)view.add("军营操练","健康士兵 · 每人10银 · +40经验","train "+prefix.trim());
        if(permits(f) && (national!=null || ownFief)) {
            view.add("地产与自立领地 · J","购置本港房产/商铺 · 直辖城池与边缘无人岛总览","estate open");
        }
        if(f.job==TRADE || f.job==LORD || f.job==RULER || f.job==INN)
            view.add("港口交易","现货、股票、期货及交易电报","mkt open spot town");
        if(f.job==TRADE || f.job==INN || f.job==FARM || f.job==FISH){
            view.add("购买口粮 ×24","18银","trade "+prefix+"ration");
            view.add("出售面包 ×4","+6银","trade "+prefix+"bread");
        }
        if(f.job==TRADE || f.job==SMITH || f.job==MINE || f.job==WOOD){
            view.add("出售铁锭 ×1","+7银","trade "+prefix+"iron");
            view.add("购买铁锭 ×1","10银","trade "+prefix+"buyiron");
            view.add("出售橡木原木 ×8","+10银","trade "+prefix+"oak");
        }
        if(f.job==TRADE || f.job==SMITH){
            int wCost=sameFaction?85:105;
            view.add("购买本地制式武器",wCost+"银","trade "+prefix+"weapon");
            view.add("锻造本地精工武器",(sameFaction?195:240)+"银 · 势力附魔","trade "+prefix+"fweapon");
            boolean foundry=local(f)==HarborStyle.FOUNDRY || (national!=null && national.flag()==HarborStyle.FOUNDRY);
            double disc=foundry && sworn==HarborStyle.FOUNDRY ? 0.65 : (sameFaction ? 0.85 : 1.0);
        if(f.site!=null && local(f)==HarborStyle.CORSAIR)disc*=CorsairWay.blackBayDiscountMult(l,p.getUUID());
            view.add("购买燧发手铳",(int)Math.round(110*disc)+"银 · 近中距火器","trade "+prefix+"pistol");
            view.add("购买海军滑膛长枪",(int)Math.round(185*disc)+"银 · 远距火枪","trade "+prefix+"musket");
            view.add("购买标准铅弹 ×12",(int)Math.round(12*disc)+"银 · 通用","trade "+prefix+"shot");
            if(foundry){
                String discount=sworn==HarborStyle.FOUNDRY?" · 65折":"";
                view.add("莱茵 · 三管转轮铳",(int)Math.round(420*disc)+"银 · 三连速射"+discount,"trade "+prefix+"revolver");
                view.add("莱茵 · 蒸汽霰弹臼炮",(int)Math.round(520*disc)+"银 · 接舷扇面破盾"+discount,"trade "+prefix+"mortar");
                view.add("莱茵 · 穿甲蒸汽弹 ×8",(int)Math.round(26*disc)+"银 · 火器穿甲伤+30%","trade "+prefix+"slug");
                view.add("莱茵 · 秘钢修补锭",(int)Math.round(68*disc)+"银 · 修复凡人武器/火器/护甲50%耐久"+discount,"trade "+prefix+"temper_ingot");
                int ingots=p.getInventory().countItem(OccultItems.FOUNDRY_TEMPER_INGOT.get());
                int repShown=0;
                for(int slot=0;slot<p.getInventory().items.size() && repShown<6;slot++){
                    ItemStack st=p.getInventory().items.get(slot);
                    if(!Arsenal.isMundaneModGear(st) || !st.isDamaged())continue;
                    int curDur=st.getMaxDamage()-st.getDamageValue();
                    view.add("🔧 莱茵精工修补 · "+st.getHoverName().getString(),
                        "耐久 "+curDur+"/"+st.getMaxDamage()+" · 耗 1 莱茵秘钢修补锭（背包 "+ingots+"）","trade "+prefix+"repairgear_"+slot);
                    repShown++;
                }
            }
        }
        var jobGoods=CivicLife.citizenJobOffers(l,f,Exchange.tradingDay(l));
        for(int ji=0;ji<jobGoods.size();ji++){
            var go=jobGoods.get(ji);
            view.add("🛍 "+f.job.title+"特供 · "+go.stack().getHoverName().getString()+" ×"+go.stack().getCount(),
                go.silver()+" 银币","trade "+prefix+"job_"+ji);
        }
        if(!AstralOrder.isSeller(f) && (f.job==TRADE || f.job==SMITH || f.job==INN)){
            String sellRole=f.job==SMITH?"smith":f.job==INN?"inn":"trade";
            CivicLife.appendOrdinarySellRows(view,p,sellRole,"trade "+prefix+"sellslot_");
        }
        view.add("我的部队",roster(h).size()+"/"+capacity(h),"party");view.open(p);
    }
    static boolean pay(ServerPlayer p,CompoundTag h,int cost){
        if(p.isCreative())return true;
        if(h.getInt("silver")<cost){msg(p,"银币不足。");return false;}
        inc(h,"silver",-cost);return true;
    }
    static boolean take(ServerPlayer p,Item item,int count){
        if(p.getInventory().countItem(item)<count)return false;
        p.getInventory().clearOrCountMatchingItems(s->s.is(item),count,p.inventoryMenu.getCraftSlots());
        return true;
    }
    static Item weapon(HarborStyle style,int rank){
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("archipelago",
            FactionGear.prefix(style.getSerializedName(),rank)+"_weapon"));
    }
    void trade(ServerPlayer p,Folk f,CompoundTag h,String item){
        if(!item.equals("relic") && !List.of(TRADE,SMITH,FARM,FISH,INN,MINE,WOOD,RULER,CITIZEN).contains(f.job))return;
        boolean grocer=List.of(TRADE,FARM,FISH,INN).contains(f.job);
        boolean supplier=List.of(TRADE,SMITH,MINE,WOOD).contains(f.job);
        var l=p.serverLevel();
        if(item.startsWith("sellslot_")){
            if(AstralOrder.isSeller(f) || (f.job!=TRADE && f.job!=SMITH && f.job!=INN))return;
            int invSlot;
            try{invSlot=Integer.parseInt(item.substring(9));}catch(NumberFormatException ex){return;}
            String sellRole=f.job==SMITH?"smith":f.job==INN?"inn":"trade";
            CivicLife.sellOrdinarySlot(p,sellRole,invSlot);
            return;
        }
        if(item.startsWith("repairgear_")){
            if(f.job!=TRADE && f.job!=SMITH)return;
            var nat0=f.site==null?null:Realms.get(l).owner(WorldChart.of(l.getSeed()),f.site);
            boolean isFoundry=f.site!=null && (local(f)==HarborStyle.FOUNDRY || (nat0!=null && nat0.flag()==HarborStyle.FOUNDRY));
            if(!isFoundry)return;
            int invSlot;
            try{invSlot=Integer.parseInt(item.substring(11));}catch(NumberFormatException ex){return;}
            if(invSlot<0 || invSlot>=p.getInventory().items.size())return;
            ItemStack targetGear=p.getInventory().items.get(invSlot);
            if(!Arsenal.isMundaneModGear(targetGear) || !targetGear.isDamaged()){
                msg(p,"该装备无需修补或不属于可修补的凡人模组装备。");return;
            }
            if(!p.isCreative() && !take(p,OccultItems.FOUNDRY_TEMPER_INGOT.get(),1)){
                msg(p,"缺少「莱茵秘钢修补锭」（可在莱茵工业港口商铺购得）。");return;
            }
            Arsenal.repairMundaneStack(targetGear);
            p.inventoryMenu.sendAllDataToRemote();
            l.playSound(null,p.blockPosition(),net.minecraft.sounds.SoundEvents.ANVIL_USE,net.minecraft.sounds.SoundSource.BLOCKS,0.9f,1.15f);
            msg(p,"🔧 已耗 1 块「莱茵秘钢修补锭」修复「"+targetGear.getHoverName().getString()+"」（当前耐久 "
                +(targetGear.getMaxDamage()-targetGear.getDamageValue())+"/"+targetGear.getMaxDamage()+"）！");
            return;
        }
        if(item.startsWith("job_")){
            int idx;
            try{idx=Integer.parseInt(item.substring(4));}catch(NumberFormatException ex){return;}
            var list=CivicLife.citizenJobOffers(l,f,Exchange.tradingDay(l));
            if(idx<0 || idx>=list.size())return;
            var go=list.get(idx);
            if(!pay(p,h,go.silver()))return;
            if(go.rations()>0)inc(h,"food",go.rations());
            else {
                ItemStack stack=go.stack().copy();
                if(!p.addItem(stack))p.drop(stack,false);
            }
            setDirty();
            MainQuest.onTrade(l,p.getUUID());
            msg(p,"已向"+f.job.title+"「"+f.person+"」购入 "+go.stack().getHoverName().getString()+" ×"+go.stack().getCount()+"。");
            return;
        }
        var realms=Realms.get(l);
        var national=f.site==null?null:realms.owner(WorldChart.of(l.getSeed()),f.site);
        var sworn=realms.faction(p.getUUID());
        boolean sameFaction=national!=null && sworn==national.flag();
        boolean foundry=f.site!=null && (local(f)==HarborStyle.FOUNDRY || (national!=null && national.flag()==HarborStyle.FOUNDRY));
        double disc=foundry && sworn==HarborStyle.FOUNDRY ? 0.65 : (sameFaction ? 0.85 : 1.0);
        if(f.site!=null && local(f)==HarborStyle.CORSAIR)disc*=CorsairWay.blackBayDiscountMult(l,p.getUUID());
        double tradeBonus=Arcana.commerceBonus(l,p.getUUID());
        switch(item) {
            case "relic"->{
                if(!canIssueRelic(f,national,sworn))return;
                if(!p.isCreative() && h.getInt("rep")<100){msg(p,"请领本国镇港法宝需名望 ≥ 100。");return;}
                if(!pay(p,h,780))return;
                ItemStack stack=new ItemStack(Relics.forFaction(national.flag()));
                if(!p.addItem(stack))p.drop(stack,false);
                msg(p,"已请领本国法宝「"+stack.getHoverName().getString()+"」。");
            }
            case "ration"->{
                if(!grocer || !pay(p,h,18))return;
                inc(h,"food",24);
            }
            case "weapon","buyiron"->{
                boolean blade=item.equals("weapon");
                if(!supplier || blade && f.job!=TRADE && f.job!=SMITH)return;
                if(!pay(p,h,blade?(sameFaction?85:105):10))return;
                ItemStack stack=blade?Arsenal.applyQuality(new ItemStack(weapon(f.style,2)),Arsenal.Quality.FINE):new ItemStack(Items.IRON_INGOT);
                if(!p.addItem(stack))p.drop(stack,false);
            }
            case "fweapon"->{
                if(f.job!=TRADE && f.job!=SMITH)return;
                if(!pay(p,h,sameFaction?195:240))return;
                ItemStack stack=Arsenal.applyQuality(FactionGear.forgeEnchanted(l,f.style,3,"weapon"),Arsenal.Quality.EXQUISITE);
                if(!p.addItem(stack))p.drop(stack,false);
            }
            case "pistol","musket","shot","revolver","mortar","slug","temper_ingot"->{
                if(f.job!=TRADE && f.job!=SMITH)return;
                boolean special=item.equals("revolver")||item.equals("mortar")||item.equals("slug")||item.equals("temper_ingot");
                if(special && !foundry)return;
                int base=switch(item){case "pistol"->110;case "musket"->185;case "shot"->12;case "revolver"->420;case "mortar"->520;case "temper_ingot"->68;default->26;};
                if(!pay(p,h,(int)Math.round(base*disc)))return;
                ItemStack stack=switch(item){
                    case "pistol"->Arsenal.applyQuality(new ItemStack(Firearms.FLINTLOCK.get()),Arsenal.Quality.FINE);
                    case "musket"->Arsenal.applyQuality(new ItemStack(Firearms.MUSKET.get()),Arsenal.Quality.FINE);
                    case "shot"->new ItemStack(Firearms.LEAD_SHOT.get(),12);
                    case "revolver"->Arsenal.applyQuality(new ItemStack(Firearms.REVOLVER.get()),Arsenal.Quality.EXQUISITE);
                    case "mortar"->Arsenal.applyQuality(new ItemStack(Firearms.MORTAR.get()),Arsenal.Quality.EXQUISITE);
                    case "temper_ingot"->new ItemStack(OccultItems.FOUNDRY_TEMPER_INGOT.get(),1);
                    default->new ItemStack(Firearms.STEAM_SLUG.get(),8);
                };
                if(!p.addItem(stack))p.drop(stack,false);
            }
            case "oak","iron","bread"->{
                boolean b=item.equals("bread"),iron=item.equals("iron");
                if(b?!grocer:!supplier)return;
                if(take(p,b?Items.BREAD:iron?Items.IRON_INGOT:Items.OAK_LOG,b?4:iron?1:8))
                    inc(h,"silver",(int)Math.ceil((b?6:iron?7:10)*(1+tradeBonus)));
                else {msg(p,"没有足够的货物。");return;}
            }
            default->{
                if(item.startsWith("sea_")){
                    int idx=Integer.parseInt(item.substring(4));
                    var specs=MaritimeItems.portSpecialties(local(f));
                    if(idx<0 || idx>=specs.size())return;
                    var sp=specs.get(idx);
                    if(!pay(p,h,sp.silver()))return;
                    ItemStack st=new ItemStack(sp.item().get(),1);
                    if(!p.addItem(st))p.drop(st,false);
                    msg(p,"已购得大航海特产「"+st.getHoverName().getString()+"」。");
                }else if(!OccultItems.buy(p,f,item,h))return;
            }
        }
        if(national!=null)realms.adjustPlayerStanding(l,p.getUUID(),national.flag(),1);
    }
    boolean hire(ServerPlayer p,Folk f,CompoundTag h,int tier,int line){
        if(!recruiter(f.job) || tier<1 || tier>maxRank(f) || line<0 || line>2 || tier<3 && line!=0)return false;
        var t=town(f.site,p.serverLevel());
        if(regularCount(h)>=regularCap(h) || t.getInt("stock")<=0){msg(p,"普通士兵队伍已满（提升统略或声望可扩容）或本地兵源耗尽。");return false;}
        if(!p.isCreative() && h.getInt("rep")<required(tier)){msg(p,"声望不足，低阶士兵也可通过训练晋升。");return false;}
        if(!pay(p,h,price(f,tier)))return false;
        long id=p.getRandom().nextLong()&Long.MAX_VALUE;
        var s=Troops.create(local(f),tier,tier<3?-1:line,id);
        s.putString("origin",f.site.name());
        roster(h).add(s);inc(t,"stock",-1);setDirty();
        Exchange.onTroopMobilized(p.serverLevel(),f.site,1,p.getUUID());
        MainQuest.onHire(p.serverLevel(),p.getUUID());
        msg(p,s.getString("name")+" 已入队 · "+Troops.title(s));return true;
    }

    private record MysticOffer(String name,HarborStyle style,int pathIdx,int mysticTier,int branch,int fee,long seed) {}

    private static List<MysticOffer> mysticOffersAt(ServerLevel l,Folk seller){
        if(seller==null || seller.site==null)return List.of();
        boolean astralShop=AstralOrder.isSeller(seller);
        if(seller.job!=INN && !astralShop)return List.of();
        long day=Exchange.tradingDay(l);
        int count=astralShop?2:(seller.site.capital()?2:1);
        var list=new ArrayList<MysticOffer>(count);
        for(int slot=0;slot<count;slot++){
            long seed=SeaTerrain.mix(l.getSeed()^day*97L,seller.site.key().hashCode()+slot*131,astralShop?709:503);
            Random r=new Random(seed);
            HarborStyle st=astralShop?HarborStyle.ASTRAL:(r.nextInt(3)==0?HarborStyle.values()[r.nextInt(10)]:local(seller));
            if(st==HarborStyle.WILD)st=HarborStyle.NEUTRAL;
            int path=Arcana.orthodoxPathFor(st,seed);
            if(path<0)path=2;
            int mTier=(astralShop && Arcana.isSanctum(seller.site))||r.nextInt(3)==0?2:1;
            int branch=r.nextInt(3);
            int fee=mTier==2?740:460;
            list.add(new MysticOffer(Folk.identity(st,seed),st,path,mTier,branch,fee,seed));
        }
        return list;
    }

    static void addMysticRecruitRows(Bulletin view,ServerPlayer p,Folk seller){
        var l=p.serverLevel();
        var h=get(l).hero(p.getUUID());
        var offers=mysticOffersAt(l,seller);
        if(offers.isEmpty())return;
        for(int i=0;i<offers.size();i++){
            var o=offers.get(i);
            String rank=o.mysticTier>=2?"中阶执仪":"初阶启灵";
            view.add("★ 招募非凡者 · "+o.name,"途径:"+Arcana.PATHS[o.pathIdx].name()+" · "+rank+" · "+o.fee+"银 · 声望≥"+Reputation.mysticRequirement(o.mysticTier,0)+"（上限 "+mysticCount(h)+"/"+mysticCap(h)+"）",
                "hiremystic "+seller.getId()+" "+i);
        }
    }

    boolean hireMystic(ServerPlayer p,Folk seller,CompoundTag h,int slot){
        var l=p.serverLevel();
        var offers=mysticOffersAt(l,seller);
        if(slot<0 || slot>=offers.size())return false;
        if(mysticCount(h)>=mysticCap(h)){
            msg(p,"非凡者随从已达上限（"+mysticCount(h)+"/"+mysticCap(h)+"，提升声望最高可扩至 10 名）。");
            return false;
        }
        var o=offers.get(slot);
        int reputation=Reputation.mysticRequirement(o.mysticTier,0);
        if(!p.isCreative() && h.getInt("rep")<reputation){msg(p,"招募这名非凡者需要 "+reputation+" 点声望。");return false;}
        String takenKey="mrec:"+seller.site.key()+":"+Exchange.tradingDay(l)+":"+slot;
        if(h.getBoolean(takenKey)){msg(p,"这位非凡者今日已被招募。");return false;}
        if(!pay(p,h,o.fee))return false;
        var unit=createMysticUnit(l,o.style,o.name,o.pathIdx,o.mysticTier,o.branch,seller.site.name(),o.seed);
        roster(h).add(unit);
        MainQuest.onHire(l,p.getUUID());
        h.putBoolean(takenKey,true);
        setDirty();
        msg(p,"★ 非凡者「"+o.name+"」（"+Arcana.PATHS[o.pathIdx].name()+"）已加入战团！按 U 可为其配备专属武器、盔甲与非凡消耗品。");
        return true;
    }

    static boolean recruitTournamentMystic(ServerLevel l,ServerPlayer p,HarborStyle style,String name,int pathIdx,int mysticTier,String origin){
        var d=get(l);var h=d.hero(p.getUUID());
        if(mysticCount(h)>=mysticCap(h))return false;
        int reputation=Reputation.mysticRequirement(mysticTier,0);
        if(!p.isCreative() && h.getInt("rep")<reputation){msg(p,"招募这名非凡者需要 "+reputation+" 点声望。");return false;}
        long seed=l.random.nextLong()&Long.MAX_VALUE;
        roster(h).add(createMysticUnit(l,style,name,pathIdx,mysticTier,Math.floorMod(seed,3),origin,seed));
        MainQuest.onHire(l,p.getUUID());
        d.setDirty();
        return true;
    }

    static CompoundTag createMysticUnit(ServerLevel l,HarborStyle style,String name,int pathIdx,int mysticTier,int branch,String origin,long seed){
        long id=l.random.nextLong()&Long.MAX_VALUE;
        var s=Troops.create(style,mysticTier>=2?5:4,branch,id);
        s.putString("name",name);
        s.putString("origin",origin);
        s.putBoolean("mystic",true);
        s.putInt("path",Math.clamp(pathIdx,0,Arcana.PATHS.length-1));
        s.putInt("mysticTier",Math.clamp(mysticTier,1,3));
        s.putInt("loyalty",88);
        s.putInt("affection",20);
        Arcana.initUnitStats(s,new Random(seed),style,true);
        var pouch=new ListTag();
        pouch.add(new ItemStack(OccultItems.TIDE_DRAUGHT.get(),2).save(l.registryAccess()));
        s.put("consumables",pouch);
        return s;
    }

    boolean awakenUnit(ServerPlayer p,CompoundTag h,CompoundTag s){
        var l=p.serverLevel();
        if(s.getBoolean("mystic")){msg(p,"该成员已是非凡者。");return false;}
        if(s.getInt("tier")<5){msg(p,"普通士兵需晋升至 T5 或 T6 方可进行秘仪启灵。");return false;}
        if(mysticCount(h)>=mysticCap(h)){
            msg(p,"非凡者上限已满（"+mysticCount(h)+"/"+mysticCap(h)+"），请先提升声望。");return false;
        }
        var style=Troops.style(s);
        int path=Arcana.orthodoxPathFor(style,s.getLong("id"));
        if(path<0)path=2;
        if(!p.isCreative()){
            if(!Arcana.knowsFormula(h,path,1)){
                msg(p,"尚未掌握「"+Arcana.PATHS[path].name()+"」的一阶启灵配方。");return false;
            }
            int dust=Arcana.essenceCost(l,p.getUUID(),path);
            if(p.getInventory().countItem(OccultItems.ESSENCE_SHARD.get())<dust){
                msg(p,"启灵需要 "+dust+" 份灵性微尘和 320 银币。");return false;
            }
            if(!pay(p,h,320))return false;
            take(p,OccultItems.ESSENCE_SHARD.get(),dust);
        }
        s.putBoolean("mystic",true);
        s.putInt("path",path);
        s.putInt("mysticTier",1);
        s.putInt("loyalty",Math.min(100,s.getInt("loyalty")+15));
        s.putInt("affection",Math.max(25,s.getInt("affection")));
        Arcana.initUnitStats(s,new Random(s.getLong("id")),style,true);
        s.putInt("hp",100);
        setDirty();
        ArcanaVfx.runeCircle(l,p.position(),2.4,6,Arcana.PATHS[path].color());
        msg(p,"✨ 「"+s.getString("name")+"」成功启灵，晋升为「"+Arcana.PATHS[path].name()+"」非凡者随从！（已腾出 1 个普通士兵名额）");
        return true;
    }

    boolean equipCompanion(ServerPlayer p,CompoundTag s){
        if(!s.getBoolean("mystic")){msg(p,"仅非凡者随从支持自定义配装。");return false;}
        var hand=p.getMainHandItem();
        if(hand.isEmpty()){msg(p,"请先将要交予的武器、盾牌或盔甲拿在主手。");return false;}
        int index=CompanionLoadout.equipmentIndex(hand);
        if(index<0){msg(p,"主手物品不是可用的武器、盾牌或盔甲。");return false;}
        String slotKey=CompanionLoadout.KEYS[index];
        var l=p.serverLevel();
        var gear=section(s,"gear");
        ItemStack prev=gear.contains(slotKey,10)?ItemStack.parseOptional(l.registryAccess(),gear.getCompound(slotKey)):ItemStack.EMPTY;
        ItemStack given=hand.copyWithCount(1);
        gear.put(slotKey,given.save(l.registryAccess()));
        hand.shrink(1);
        if(!prev.isEmpty() && !p.addItem(prev))p.drop(prev,false);
        CompanionLoadout.changed(s);
        syncCompanionGear(p,s);
        setDirty();
        msg(p,"已将「"+given.getHoverName().getString()+"」配发给非凡者「"+s.getString("name")+"」。");
        return true;
    }

    boolean giveCompanionConsumable(ServerPlayer p,CompoundTag s){
        if(!s.getBoolean("mystic")){msg(p,"仅非凡者随从可使用非凡战斗消耗品。");return false;}
        var hand=p.getMainHandItem();
        if(hand.isEmpty() || !OccultItems.isCombatConsumable(hand) && !hand.is(OccultItems.CALMING_ELIXIR.get())){
            msg(p,"请将非凡战斗消耗品（星辉爆弹/凝雾符卷/破甲秘银油/潮汐愈合剂/灵盾晶符/镇灵针等）拿在主手。");
            return false;
        }
        var l=p.serverLevel();
        if(!s.contains("consumables",9))s.put("consumables",new ListTag());
        var pouch=s.getList("consumables",10);
        int slot=0;
        while(slot<CompanionLoadout.POUCH_SIZE && !CompanionLoadout.pouchItem(l,pouch,slot).isEmpty())slot++;
        if(slot==CompanionLoadout.POUCH_SIZE){msg(p,"该非凡者消耗品行囊已满（最多 4 格）。");return false;}
        int giveCount=Math.min(CompanionLoadout.POUCH_LIMIT,hand.getCount());
        String name=hand.getHoverName().getString();
        CompanionLoadout.setPouch(l,pouch,slot,hand.copyWithCount(giveCount));
        hand.shrink(giveCount);
        setDirty();
        msg(p,"已补给「"+name+" ×"+giveCount+"」至「"+s.getString("name")+"」的战斗行囊。");
        return true;
    }

    void unequipCompanion(ServerPlayer p,CompoundTag s){
        if(!s.getBoolean("mystic"))return;
        var l=p.serverLevel();
        var gear=s.getCompound("gear");
        int returned=0;
        for(String k:new ArrayList<>(gear.getAllKeys())){
            var st=ItemStack.parseOptional(l.registryAccess(),gear.getCompound(k));
            if(!st.isEmpty()){
                if(!p.addItem(st))p.drop(st,false);
                returned++;
            }
            gear.remove(k);
        }
        var pouch=s.getList("consumables",10);
        for(int i=0;i<pouch.size();i++){
            var st=ItemStack.parseOptional(l.registryAccess(),pouch.getCompound(i));
            if(!st.isEmpty()){
                if(!p.addItem(st))p.drop(st,false);
                returned++;
            }
        }
        s.remove("consumables");
        CompanionLoadout.changed(s);
        syncCompanionGear(p,s);
        setDirty();
        msg(p,returned>0?"已取回「"+s.getString("name")+"」携带的 "+returned+" 宗装备与消耗品。":"该非凡者身上没有玩家配发的物品。");
    }

    static void applyCompanionProfile(ServerLevel l,Folk f,CompoundTag s){
        boolean m=s.getBoolean("mystic");
        f.mystic=m;
        f.rosterRef=s;
        if(!m){f.mysticPath=-1;return;}
        int path=Math.clamp(s.getInt("path"),0,Arcana.PATHS.length-1);
        int mTier=Math.max(1,s.getInt("mysticTier"));
        f.mysticPath=path;
        f.mysticTier=mTier;
        var hp=f.getAttribute(Attributes.MAX_HEALTH);
        if(hp!=null)hp.setBaseValue(Math.max(hp.getBaseValue(),34+mTier*8));
        var dmg=f.getAttribute(Attributes.ATTACK_DAMAGE);
        if(dmg!=null)dmg.setBaseValue(Math.max(dmg.getBaseValue(),4.5+mTier*1.2));
        Arcana.applyFolkStats(f,s);
        if(s.contains("combatStyle"))f.combatStyle=s.getInt("combatStyle");
        String title="★ "+Arcana.PATHS[path].name();
        f.setCustomName(Component.literal(title+" · "+s.getString("name")).withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
        f.setCustomNameVisible(true);
        f.applyMysticPassives();
        CompanionLoadout.sync(l,f,s);
        f.syncAura();
    }

    static void syncCompanionGear(ServerPlayer owner,CompoundTag unit){
        var level=owner.serverLevel();
        String key="u:"+unit.getLong("id");
        for(var folk:Folk.ALL_LIVE){
            if(folk.level()==level && folk.isAlive() && !folk.isRemoved() && key.equals(folk.key)
                && owner.getUUID().equals(folk.captain)){
                CompanionLoadout.sync(level,folk,unit);
                return;
            }
        }
    }

    void returnGearOnLoss(ServerLevel l,UUID ownerId,CompoundTag s){
        if(!(l.getPlayerByUUID(ownerId) instanceof ServerPlayer p))return;
        var gear=s.getCompound("gear");
        for(String k:gear.getAllKeys()){
            var st=ItemStack.parseOptional(l.registryAccess(),gear.getCompound(k));
            if(!st.isEmpty() && !p.addItem(st))p.drop(st,false);
        }
        var pouch=s.getList("consumables",10);
        for(int i=0;i<pouch.size();i++){
            var st=ItemStack.parseOptional(l.registryAccess(),pouch.getCompound(i));
            if(!st.isEmpty() && !p.addItem(st))p.drop(st,false);
        }
    }

    void supplyMenu(ServerPlayer p,CompoundTag h){
        int m=h.getInt("morale"),v=h.getInt("variety");
        var b=new Bulletin("军需与补给","丰盛度 "+v+"/10 · 士气 "+m+"（"+moraleLabel(m)+"）");
        attachHub(b,p,0);
        b.data().putString("backCmd","party services");
        b.add("普通口粮 · 1面包 → +5口粮","","supply bread");
        b.add("肉食补给 · 1熟肉/鱼 → +8口粮 · 丰盛+2","","supply meat");
        b.add("果蔬防病 · 2苹果/浆果 → +6口粮 · 丰盛+2","","supply fruit");
        b.add("美酒鼓舞 · 1蜂蜜/酒 → 士气+10 · 丰盛+3","","supply drink");
        b.add("全队登船","","embarkall");
        b.add("全队下船","","disembarkall");
        b.open(p);
    }

    /** Attaches unified LogbookScreen multi-tab metadata & persistent captain dossier rail stats. */
    static void attachHub(Bulletin view,ServerPlayer p,int tab){
        var l=p.serverLevel();
        var camp=get(l);
        var h=camp.hero(p.getUUID());
        var d=view.data();
        d.putBoolean("logbook",true);
        d.putInt("hubTab",tab);
        var bar=new CompoundTag();
        bar.putString("faction",Realms.get(l).factionName(l,p.getUUID()));
        bar.putString("origin",Origin.summary(h));
        bar.putBoolean("originChosen",Origin.chosen(h));
        bar.putInt("silver",h.getInt("silver"));
        bar.putInt("food",h.getInt("food"));
        bar.putInt("rep",h.getInt("rep"));
        bar.putInt("honor",h.getInt("honor"));
        bar.putInt("morale",h.getInt("morale"));
        bar.putInt("spirit",Arcana.spirit(h));
        bar.putInt("spiritMax",Arcana.maxSpirit(h));
        bar.putInt("ships",Admiralty.ownedShipCount(l,p.getUUID()));
        bar.putInt("fleetCap",Arcana.fleetCap(h));
        bar.putInt("mqStage",MainQuest.stage(h));
        bar.putInt("activeQuests",MainQuest.activeSideQuestCount(l,p,h));
        bar.putInt("st_lead",Arcana.stat(h,"leadership"));
        bar.putInt("st_sea",Arcana.stat(h,"seamanship"));
        bar.putInt("st_mar",Arcana.stat(h,"martial"));
        bar.putInt("st_com",Arcana.stat(h,"commerce"));
        bar.putBoolean("jailed",RealEstate.isJailed(l,p.getUUID()));
        bar.putBoolean("allowBail",RealEstate.isBailAllowed(l,p.getUUID()));
        d.put("heroBar",bar);
    }

    static void attachPage(Bulletin view,ServerPlayer player,int tab,String back){
        attachHub(view,player,tab);
        if(!back.isEmpty())view.data().putString("backCmd",back);
    }

    void overview(ServerPlayer p){
        overview(p,false);
    }

    private void overview(ServerPlayer p,boolean services){
        var h=hero(p.getUUID());
        if(services){
            var view=new Bulletin("战团事务",finances(h));
            attachHub(view,p,0);
            view.data().putString("backCmd","party");
            view.add("军需与补给","口粮、犒赏及整队登船","supply open");
            view.add("港口悬赏",Contracts.active(h).size()+"/"+Contracts.MAX_ACTIVE+" 份已接委托","contracts");
            view.add("外交与条约","","dip open");
            view.add("各文化兵种晋升树","查看普通士兵的训练路线","trees");
            view.add("黑旗海盗之路","","corsair open");
            view.add("渊潮教团","","cult open");
            view.open(p);
            return;
        }
        var list=roster(h);
        var view=new Bulletin("战团成员","士兵 "+regularCount(h)+"/"+regularCap(h)+" · 非凡 "+mysticCount(h)+"/"+mysticCap(h));
        attachHub(view,p,0);
        if(Tournaments.inBetSession(p.serverLevel(),p.getUUID())){
            if(Tournaments.isWatchingBet(p.serverLevel(),p.getUUID())){
                view.addRow("⏩ 立即跳过本场观战（数值结算）","按当前血量、实力与运气立即决出胜负并赔付","tourney bet_skip",0xff70e2cc,-1,"跳过",false);
            }
            view.addRow("🎲 打开竞技场观战赌斗面板","查看赔率 / 下注 / 离开看台","tourney open",0xffd066ff,-1,"赌斗",false);
        }else if(Tournaments.inActiveMatch(p.serverLevel(),p.getUUID())){
            view.addRow("🏆 返回当前竞技场面板","查看战况或退赛","tourney open",0xfff5ca7b,-1,"竞技中",false);
        }
        var nearChart=WorldChart.of(p.serverLevel().getSeed());
        var nearSite=Sieges.siteNear(nearChart,p.getX(),p.getZ(),Sieges.OBSERVE_RADIUS);
        if(nearSite!=null && !Arcana.isSanctum(nearSite)){
            var st=Sieges.get(p.serverLevel()).siegeAt(nearSite);
            var nearCtrl=WorldDirector.controlOf(p.serverLevel(),nearChart,nearSite);
            if(st!=null){
                int pct=(int)Math.round(st.getDouble("progress"));
                view.addRow("⚔ 夺岛战况 · "+nearSite.name(),
                    Sieges.stageLabel(st.getDouble("progress"))+" · 点击查看攻防条件","siege",0xffff6f6f,pct,pct+"%",false);
            }else if(p.getUUID().equals(nearCtrl.playerOwner())){
                view.addRow("🏛 直辖领地政务 · "+nearSite.name(),
                    "征税 / 增募驻军 / 抢修岸防炮","colony fief_view "+nearSite.key(),0xfff5ca7b,-1,"直辖",false);
            }else{
                var siegePlan=WorldDirector.planPlayerSiege(p.serverLevel(),p,nearSite,false);
                if(siegePlan.mode()!=WorldDirector.SiegeMode.BLOCKED && siegePlan.mode()!=WorldDirector.SiegeMode.DEFEND){
                    String sTitle=siegePlan.mode()==WorldDirector.SiegeMode.PIRATE_PLUNDER?"⚔ 发起码头劫掠 · "+nearSite.name()
                        :siegePlan.mode()==WorldDirector.SiegeMode.ANTI_PIRATE_PURGE?"⚔ 发起清剿海盗 · "+nearSite.name()
                        :"⚔ 发起夺岛攻城 · "+nearSite.name();
                    view.addRow(sTitle,"拔除岸炮 / 肃清守军 / 驻守广场升旗","siege",0xffffbd63,-1,"攻城",false);
                }
            }
        }
        if(RealEstate.isJailed(p.serverLevel(),p.getUUID())){
            long rem=RealEstate.jailRemainingSeconds(p.serverLevel(),p.getUUID());
            boolean bailOk=RealEstate.isBailAllowed(p.serverLevel(),p.getUUID());
            view.addRow("⚖ 监狱服刑中（剩 "+rem+" 秒）",
                bailOk?("点击立即缴纳 "+RealEstate.JAIL_BAIL_SILVER+" 银保释出狱"):"杀人重罪严禁保释，须服满刑期",
                bailOk?"estate bail":"",0xffff6f6f,-1,bailOk?"保释":"禁保",false);
        }
        if(!Origin.chosen(h)){
            view.addRow("★ 选择开局文化与出身","","origin open",0xfff5ca7b,-1,"必选",false);
        }
        view.addRow("阵型与指令","","orders",0xff72b7e8,-1,"",true);
        view.addRow("战团事务","","party services",0xff5ce09b,-1,"",true);
        if(Admiralty.ownedShipCount(p.serverLevel(),p.getUUID())==0 || h.getInt("silver")<80){
            view.addRow("🆘 海难应急救援","免费返港领应急盘缠","rescue",0xffff9e5e,-1,"救急",false);
        }

        // Sort Mystics (officers/heroes) first for fast access, then regular troops
        var ordered=new ArrayList<CompoundTag>(list.size());
        for(int i=0;i<list.size();i++)ordered.add(list.getCompound(i));
        ordered.sort(Comparator.comparingInt((CompoundTag u)->u.getBoolean("mystic")?0:1)
            .thenComparingInt(u->-u.getInt("mysticTier")).thenComparingInt(u->-u.getInt("tier")));
        if(ordered.isEmpty()){
            view.addRow("暂无随行成员","港口酒馆/募兵官招募","",0xff5a7a85,-1,"",false);
        }
        for(var s:ordered){
            boolean m=s.getBoolean("mystic");
            int hp=s.getInt("hp");
            String head=m?("★ "+s.getString("name")+" · "+Arcana.PATHS[Math.clamp(s.getInt("path"),0,Arcana.PATHS.length-1)].name())
                :(s.getString("name")+" · T"+s.getInt("tier")+" "+Troops.title(s));
            String badge=s.getInt("ship")>0?"在舰":(m?Arcana.RANKS[Math.clamp(s.getInt("mysticTier"),1,3)]:("忠"+s.getInt("loyalty")));
            int accent=hp<=0?0xffff6f6f:(m?0xffc69cff:0xff70e2cc);
            String detail=hp<=0?"休养中":"生命 "+hp+"%";
            if(s.getInt("ship")>0 && m)detail+=" · "+Arcana.RANKS[Math.clamp(s.getInt("mysticTier"),1,3)];
            view.addRow(head,detail,"unit "+s.getLong("id"),accent,Math.max(0,hp),badge,false);
        }
        view.open(p);
    }
    // Only plain, undamaged, unequipped pieces may be handed in. Check the entire kit first.
    static boolean supplyKit(ServerPlayer p,CompoundTag s){
        int tier=s.getInt("tier");
        if(Troops.rank(tier+1)==Troops.rank(tier))return false;
        String prefix=FactionGear.prefix(Troops.style(s).getSerializedName(),Troops.rank(tier+1));
        var items=new ArrayList<ItemStack>();
        for(String slot:List.of("helmet","chestplate","leggings","boots","weapon")){
            var item=BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("archipelago",prefix+"_"+slot));
            var stack=p.getInventory().items.stream().filter(i->!i.isEmpty() && i.is(item)
                && ItemStack.isSameItemSameComponents(i,item.getDefaultInstance())).findFirst();
            if(stack.isEmpty()){msg(p,"背包中缺少未改装的新装备 · "+item.getDescription().getString());return false;}
            items.add(stack.get());
        }
        if(!p.isCreative())items.forEach(i->i.shrink(1));
        return true;
    }
    void unit(ServerPlayer p,long id){
        unit(p,id,false);
    }

    private void unit(ServerPlayer p,long id,boolean management){
        var h=hero(p.getUUID());
        var s=find(h,id);
        if(s==null){overview(p);return;}
        int t=s.getInt("tier");
        int hp=s.getInt("hp");
        boolean mystic=s.getBoolean("mystic");
        int rank=Math.clamp(s.getInt("mysticTier"),1,3);
        int path=Math.clamp(s.getInt("path"),0,Arcana.PATHS.length-1);
        String role=mystic?Arcana.PATHS[path].name()+" · "+Arcana.RANKS[rank]:Troops.title(s);
        var view=new Bulletin(s.getString("name")+(management?" · 管理":" · "+role),
            (hp<=0?"休养中":"生命 "+hp+"%")+" · 忠诚 "+s.getInt("loyalty")+" · 日薪 "+(Troops.wage(t)+(mystic?4:0))+"银");
        attachHub(view,p,0);
        view.data().putString("backCmd",management?"unit "+id:"party");
        if(management){
            if(mystic){
                for(int i=0;i<Arcana.STAT_KEYS.length;i++){
                    int current=Arcana.unitStat(s,Arcana.STAT_KEYS[i]);
                    if(current>=Arcana.MAX_STAT)continue;
                    int cost=90+current*35;
                    view.add("特训 "+Arcana.STAT_NAMES[i]+" · "+current+" → "+(current+1),
                        cost+"银 · 好感+3","mtrain "+id+" "+Arcana.STAT_KEYS[i]);
                }
                if(!s.getCompound("gear").isEmpty() || !s.getList("consumables",10).isEmpty())
                    view.add("取回全部配发物品","随从恢复原装","unequip "+id);
            }else if(t<6 && Troops.rank(t)!=Troops.rank(t+1)){
                for(int line=0;line<(t==2?3:1);line++){
                    int nextLine=t>2?s.getInt("line"):line;
                    view.add("自备装备晋升 · "+Troops.title(Troops.style(s),t+1,nextLine),
                        Troops.need(t)+"经验 · 本文化"+Troops.rank(t+1)+"阶新甲与武器","kitup "+id+" "+nextLine);
                }
            }
            if(s.getInt("ship")==0){
                int order=Arrays.asList(Troops.ORDERS).indexOf(s.getString("order"));
                view.add("召回随行","当前 · "+Troops.LABELS[Math.max(0,order)],"recall "+id);
            }
            view.add("调整编组 · "+(1+s.getInt("group"))+"/3","","group "+id);
            view.add("让成员离队","需二次确认","confirm "+id);
        }else if(mystic){
            Arcana.initUnitStats(s,new Random(s.getLong("id")),Troops.style(s),true);
            view.add("装备与战斗行囊","战术判断 "+Folk.companionAiTier(s)+"/4","loadout "+id);
            if(rank<3) view.add("晋升非凡位阶 · "+Arcana.RANKS[rank+1],
                Arcana.companionPromotionCost(p.serverLevel(),p,s),"mpromote "+id);
            view.add("四维素养 · "+WanderingMystics.statSummary(s),
                "好感 "+s.getInt("affection")+" · 阵亡率 "+mysticLossChance(s.getInt("trait")==5)+"%","");
        }else{
            view.add("兵种晋升树","T"+t+" · "+(t==6?"已满阶":"经验 "+s.getInt("xp")+"/"+Troops.need(t)),"unittree "+id);
            if(t>=5){
                int awakening=Arcana.orthodoxPathFor(Troops.style(s),s.getLong("id"));
                if(awakening<0)awakening=2;
                String requirement=Arcana.knowsFormula(h,awakening,1)?"已掌握配方":"需要一阶配方";
                view.add("秘仪启灵 · "+Arcana.PATHS[awakening].name(),
                    requirement+" · "+Arcana.essenceCost(p.serverLevel(),p.getUUID(),awakening)+"灵性微尘 · 320银","awaken "+id);
            }
        }
        if(!management)view.add("成员管理",mystic?"特训、编组、召回与取回装备":"编组、召回与离队","unit "+id+" manage");
        view.open(p);
    }
    private static HarborStyle treeFaction(ServerPlayer p){
        var level=p.serverLevel();
        var realms=Realms.get(level);
        var sworn=realms.faction(p.getUUID());
        if(sworn!=null)return sworn;
        var chart=WorldChart.of(level.getSeed());
        var port=chart.nearestPort(p.getX(),p.getZ(),Double.POSITIVE_INFINITY);
        if(port==null)return HarborStyle.SOUTHERN;
        var owner=realms.owner(chart,port);
        return owner==null?port.style():owner.flag();
    }
    private static void openTree(ServerPlayer p,CompoundTag h,int nation,CompoundTag unit,boolean refresh){
        var view=new Bulletin("兵种晋升树","");
        var data=view.data();
        data.putBoolean("troopTree",true);
        data.putBoolean("refresh",refresh);
        data.putInt("nation",nation);
        data.putInt("silver",h.getInt("silver"));
        data.putBoolean("creative",p.isCreative());
        if(unit!=null){
            data.putLong("unitId",unit.getLong("id"));
            data.putString("unitName",unit.getString("name"));
            data.putInt("unitTier",unit.getInt("tier"));
            data.putInt("unitLine",unit.getInt("line"));
            data.putInt("unitXp",unit.getInt("xp"));
            data.putInt("unitHp",unit.getInt("hp"));
        }
        view.open(p);
    }
    static boolean emergencyRescue(ServerPlayer p){
        var l=p.serverLevel();
        var chart=WorldChart.of(l.getSeed());
        var curSite=chart.at(p.getBlockX(),p.getBlockZ());
        if(RealEstate.isJailed(l,p.getUUID())){
            msg(p,"服刑期间无法呼叫港务救援，请先缴纳保释金或服满刑期。");
            return false;
        }
        if(RealEstate.isWantedAt(l,p.getUUID(),curSite)){
            msg(p,"你正在被当地通缉缉拿，无法呼叫港务救援逃脱！");
            return false;
        }
        if(Tournaments.inActiveMatch(l,p.getUUID()) || Tournaments.isWatchingBet(l,p.getUUID()) || Sparring.busy(p)){
            msg(p,"请先结束当前竞技场或切磋，再使用港务救援。");
            return false;
        }
        var d=get(l);var h=d.hero(p.getUUID());
        long now=l.getGameTime();
        long cd=h.getLong("rescueUntil")-now;
        if(cd>0 && !p.isCreative()){
            msg(p,"海难应急救援冷却中：还需 "+((cd+19)/20)+" 秒。");
            return false;
        }
        var realms=Realms.get(l);
        WorldChart.Site safePort=null;
        double best=Double.POSITIVE_INFINITY;
        for(var c:chart.capitals){
            if(Arcana.isSanctum(c))continue;
            var owner=realms.owner(chart,c);
            if(owner!=null && realms.playerAtWar(p.getUUID(),owner.flag()))continue;
            double dist=Math.hypot(c.x()-p.getX(),c.z()-p.getZ());
            if(dist<best){best=dist;safePort=c;}
        }
        if(safePort==null)safePort=chart.capitals.getFirst();
        p.teleportTo(safePort.dockX()+0.5,IslandLayout.PLAZA_Y+1.0,safePort.landing()+0.5);
        long liquid=(long)h.getInt("silver")+HarborBank.account(l,p.getUUID()).getInt("savings");
        int bonusSilver=liquid<80L?(int)(80L-liquid):0;
        int bonusFood=h.getInt("food")<10?10-h.getInt("food"):0;
        if(bonusSilver>0)inc(h,"silver",bonusSilver);
        if(bonusFood>0)inc(h,"food",bonusFood);
        h.putLong("rescueUntil",now+12_000L);
        d.setDirty();
        msg(p,"🆘 港务救援船已将你安全护送至【"+safePort.name()+"】码头！"
            +(bonusSilver>0?" 发放应急盘缠 +"+bonusSilver+"银":"")
            +(bonusFood>0?" 口粮 +"+bonusFood:""));
        return true;
    }

    static int action(ServerPlayer p,String input){
        var l=p.serverLevel();
        if(!(l.getChunkSource().getGenerator() instanceof IslandGenerator) || !p.isAlive() || p.isSpectator())return 0;
        var d=get(l);var h=d.hero(p.getUUID());
        String[] a=input.trim().split(" +");
        d.setDirty();
        try{
            int selection=h.getInt("select");
            switch(a[0]){
                case "nav"->{return Admiralty.route(p,a);}
                case "spar"->{return Sparring.start(p,a);}
                case "bank"->{return HarborBank.route(p,a);}
                case "mpass"->{return Navigation.routeMerchantPassenger(p,a);}
                case "market","mkt"->{return Exchange.route(p,a[0].equals("market")?new String[]{"mkt","open"}:a);}
                case "arcana"->{return Arcana.route(p,a);}
                case "cast"->{return Arcana.cast(l,p)?1:0;}
                case "cast2"->{return Arcana.cast(l,p,2)?1:0;}
                case "astral"->{return AstralOrder.route(p,a);}
                case "civic"->{return CivicLife.route(p,a);}
                case "tourney"->{return Tournaments.route(p,a);}
                case "wanderer"->{return WanderingMystics.route(p,a);}
                case "colony"->{return Colonies.route(p,a);}
                case "estate"->{return RealEstate.route(p,a);}
                case "mcraft"->{return MysticCraft.route(p,a);}
                case "origin"->{return Origin.route(p,a);}
                case "quest"->{return MainQuest.route(p,a);}
                case "cult"->{return AbyssalCult.route(p,a);}
                case "dip"->{return Realms.routeDiplomacy(p,a);}
                case "corsair"->{return CorsairWay.route(p,a);}
                case "corp"->{return CorpGuilds.route(p,a);}
                case "rescue"->{return emergencyRescue(p)?1:0;}
                case "bp"->{return ShipBlueprints.route(p,a);}
                case "contracts"->{return Contracts.route(p,a);}
                case "siege"->{return Sieges.startOrInspectCommand(p)?1:0;}
                case "chart"->{Admiralty.openWorldChart(p);return 1;}
                case "party"->d.overview(p,a.length>1 && a[1].equals("services"));
                case "unit"->d.unit(p,Long.parseLong(a[1]),a.length>2 && a[2].equals("manage"));
                case "trees","tree"->{
                    int nation=a[0].equals("tree") && a.length>1?Integer.parseInt(a[1]):treeFaction(p).ordinal();
                    if(nation<0 || nation>=Troops.TREE.length)return 0;
                    openTree(p,h,nation,null,false);
                }
                case "unittree"->{
                    var unit=find(h,Long.parseLong(a[1]));
                    if(unit==null)return 0;
                    if(unit.getBoolean("mystic")){
                        d.unit(p,unit.getLong("id"));
                        return 1;
                    }
                    openTree(p,h,Troops.style(unit).ordinal(),unit,false);
                }
                case "supply"->{
                    if(a.length<2){
                        if(take(p,Items.BREAD,1)){inc(h,"food",5);msg(p,"已补充 5 份口粮。");d.overview(p);}
                        else d.supplyMenu(p,h);
                    }else{
                        switch(a[1]){
                            case "bread"->{if(take(p,Items.BREAD,1)){inc(h,"food",5);msg(p,"已补充 5 份基础口粮。");}else msg(p,"需要面包。");}
                            case "meat"->{if(take(p,Items.COOKED_BEEF,1)||take(p,Items.COOKED_COD,1)||take(p,Items.COOKED_SALMON,1)||take(p,Items.COOKED_PORKCHOP,1)){
                                inc(h,"food",8);h.putInt("variety",Math.min(10,h.getInt("variety")+2));msg(p,"已补充 8 份肉食口粮，膳食丰盛度 +2！");}
                                else msg(p,"需要熟牛肉、烤鱼或熟猪排。");}
                            case "fruit"->{if(take(p,Items.APPLE,2)||take(p,Items.SWEET_BERRIES,2)||take(p,Items.MELON_SLICE,2)){
                                inc(h,"food",6);h.putInt("variety",Math.min(10,h.getInt("variety")+2));msg(p,"已补充果蔬口粮，膳食丰盛度 +2！");}
                                else msg(p,"需要 2 个苹果、甜浆果或西瓜片。");}
                            case "drink"->{if(take(p,Items.HONEY_BOTTLE,1)||take(p,Items.POTION,1)){
                                addMorale(l,p.getUUID(),10);h.putInt("variety",Math.min(10,h.getInt("variety")+3));msg(p,"美酒犒赏！全军士气 +10，丰盛度 +3！");}
                                else msg(p,"需要蜂蜜瓶或药水瓶。");}
                        }
                        d.supplyMenu(p,h);
                    }
                }
                case "embarkall","disembarkall"->{
                    Keel nearest=null;double best=Double.POSITIVE_INFINITY;
                    var ships=Keel.all(l);
                    var aboard=FollowerTravel.shipUnder(p,ships);
                    if(aboard!=null && aboard.own(p)){nearest=aboard;best=0;}
                    for(var s:ships){
                        if(!s.own(p)||s.tag.getBoolean("wreck"))continue;
                        double dist=s.position().distanceTo(p.position());
                        if(dist<s.tag.getInt("length")*.6+26 && dist<best){best=dist;nearest=s;}
                    }
                    if(nearest==null){msg(p,"附近没有停泊的己方舰船。");return 1;}
                    if(a[0].equals("embarkall")){
                        Watch.assign(p,nearest,new String[]{"nav","board",Integer.toString(nearest.id)});
                    }else{
                        Watch.assign(p,nearest,new String[]{"nav","unload",Integer.toString(nearest.id)});
                    }
                    return 1;
                }
                case "hire","hiremystic","giftmystic","feast","trade","train","permit","join","leave","truce","capture"->{
                    if(!(l.getEntity(Integer.parseInt(a[1])) instanceof Folk f) || f.site==null || !f.isAlive() ||
                        f.distanceToSqr(p)>49 || !p.hasLineOfSight(f)) {msg(p,"请回到交谈对象身边。");return 0;}
                    if(a[0].equals("hire"))d.hire(p,f,h,Integer.parseInt(a[2]),Integer.parseInt(a[3]));
                    if(a[0].equals("hiremystic"))d.hireMystic(p,f,h,Integer.parseInt(a[2]));
                    if(a[0].equals("giftmystic")){
                        // 2.1.0 Strictly ONLY Mystic NPCs have personal affection & accept maritime gifts!
                        if(!f.mystic && !WanderingMystics.isWanderer(f)){
                            msg(p,"普通凡人 NPC 没有个人好感度设定，仅非凡者接受赠礼。");
                            return 0;
                        }
                        ItemStack gift=WanderingMystics.findMaritimeGift(p);
                        if(gift.isEmpty()){
                            msg(p,"背包中没有可赠予的大航海特色物品。");
                            return 0;
                        }
                        int gain=MaritimeItems.giftAffectionValue(gift,f.style);
                        String gName=gift.getHoverName().getString();
                        if(!p.isCreative())gift.shrink(1);
                        String mKey=!f.officerId.isEmpty()?f.officerId:(!f.polityMysticId.isEmpty()?f.polityMysticId:f.key);
                        int next=WanderingMystics.adjustAffection(l,p.getUUID(),mKey,gain);
                        l.playSound(null,p.blockPosition(),net.minecraft.sounds.SoundEvents.VILLAGER_YES,net.minecraft.sounds.SoundSource.PLAYERS,0.9f,1.15f);
                        msg(p,"非凡者「"+f.person+"」收下了「"+gName+"」！私交好感 +"+gain+" → "+next+"（"+WanderingMystics.affectionLabel(next)+"）。");
                    }
                    if(a[0].equals("feast") && f.job==INN){
                        int cost=60+roster(h).size()*2;
                        if(pay(p,h,cost)){
                            addMorale(l,p.getUUID(),18);
                            h.putInt("variety",Math.min(10,h.getInt("variety")+3));
                            for(int i=0;i<roster(h).size();i++){
                                var u=roster(h).getCompound(i);
                                u.putInt("loyalty",Math.min(100,u.getInt("loyalty")+6));
                                if(u.getInt("hp")<=0)u.putLong("recover",u.getLong("recover")-2400);
                            }
                            msg(p,"酒馆设宴犒劳三军！全军士气 +18、全员忠诚 +6、伤员恢复加速！");
                        }
                    }
                    if(a[0].equals("trade"))d.trade(p,f,h,a[2]);
                    if(a[0].equals("join") && (f.job==LORD || f.job==RULER)){
                        var nat=Realms.get(l).owner(WorldChart.of(l.getSeed()),f.site);
                        if(nat!=null)Realms.get(l).joinFaction(l,p,nat.flag());
                    }
                    if(a[0].equals("leave") && (f.job==LORD || f.job==RULER))Realms.get(l).leaveFaction(l,p);
                    if(a[0].equals("truce") && (f.job==LORD || f.job==RULER)){
                        var realms=Realms.get(l);var nat=realms.owner(WorldChart.of(l.getSeed()),f.site);
                        if(nat!=null && pay(p,h,200)){
                            realms.setPlayerPeace(l,p.getUUID(),nat.flag());
                            msg(p,"已向「"+nat.name()+"」赔款 200 银币达成停战协议。");
                        }
                    }
                    if(a[0].equals("capture") && (f.job==LORD || f.job==RULER)){
                        d.captureCity(l,p,f.site);
                    }
                    if(a[0].equals("train") && (f.job==GUARD || f.job==OFFICER)){
                        for(int i=0;i<roster(h).size();i++){
                            var s=roster(h).getCompound(i);
                            if(s.getInt("hp")>0 && s.getInt("tier")<6 && pay(p,h,10))inc(s,"xp",40);
                        }
                        msg(p,"操练结束，按 U 查看晋升路线。");
                    }
                    if(a[0].equals("permit") && permits(f) && Realms.get(l).owner(WorldChart.of(l.getSeed()),f.site)!=null){
                        String k="permit:"+f.site.key();
                        if(h.getBoolean(k))msg(p,"已持有本岛许可。");
                        else if(!p.isCreative() && h.getInt("rep")<10)msg(p,"需 10 点声望。");
                        else if(pay(p,h,100)){h.putBoolean(k,true);msg(p,"已取得本岛建设许可。");}
                    }
                    if(AstralOrder.isSeller(f))AstralOrder.openShop(p,f,f.key.startsWith("astral_hq:"));
                    else d.contact(p,f);
                }
                case "promote","kitup","awaken","mpromote","mtrain","equip","giveitem","unequip","loadout","group","confirm","dismiss","recall"->{
                    if(a[0].equals("recall") && a.length<2)return Works.action(d,p,h,a);
                    boolean tree=a[0].equals("promote") && a.length>3 && a[3].equals("tree");
                    long id=Long.parseLong(a[1]);var s=find(h,id);
                    if(s==null){
                        if(tree)openTree(p,h,treeFaction(p).ordinal(),null,true);
                        return 0;
                    }
                    if(s.getBoolean("mystic") && (a[0].equals("promote") || a[0].equals("kitup"))){
                        msg(p,"非凡随从请在档案中晋升非凡位阶。");
                        d.unit(p,id);
                        return 0;
                    }
                    if(a[0].equals("awaken")){d.awakenUnit(p,h,s);d.unit(p,id);return 1;}
                    if(a[0].equals("mpromote")){Arcana.promoteMysticCompanion(l,p,h,s);d.unit(p,id);return 1;}
                    if(a[0].equals("mtrain") && a.length>2){Arcana.trainMysticStat(l,p,h,s,a[2]);d.unit(p,id,true);return 1;}
                    if(a[0].equals("loadout")){CompanionMenu.open(p,s);return 1;}
                    if(a[0].equals("equip")){d.equipCompanion(p,s);d.unit(p,id);return 1;}
                    if(a[0].equals("giveitem")){d.giveCompanionConsumable(p,s);d.unit(p,id);return 1;}
                    if(a[0].equals("unequip")){d.unequipCompanion(p,s);d.unit(p,id,true);return 1;}
                    if(a[0].equals("confirm")){
                        new Bulletin("确认解散 "+s.getString("name"),"解散后无法找回该队员")
                            .add("取消","","unit "+id+" manage").add("让这名队员离队","","dismiss "+id).open(p);return 1;
                    }
                    if(a[0].equals("dismiss")){
                        d.returnGearOnLoss(l,p.getUUID(),s);
                        roster(h).remove(s);
                        d.setDirty();
                        d.overview(p);return 1;
                    }
                    if(a[0].equals("recall")){if(s.getInt("ship")==0)s.putString("order","follow");}
                    else if(a[0].equals("group"))s.putInt("group",(s.getInt("group")+1)%3);
                    else {
                        int line=Integer.parseInt(a[2]);int tier=s.getInt("tier");
                        if(s.getInt("hp")==0 || !Troops.upgrade(s.copy(),line))msg(p,"经验不足、正在养伤或路线不可用。");
                        else if(a[0].equals("kitup")?supplyKit(p,s):pay(p,h,Troops.promotionCost(tier))){Troops.upgrade(s,line);msg(p,"已晋升为 "+Troops.title(s));}
                    }
                    if(tree)openTree(p,h,Troops.style(s).ordinal(),s,true);
                    else d.unit(p,id,!a[0].equals("promote"));
                }
                case "orders","select","shape","interval","protect","sortlines","rally"->{
                    if(a[0].equals("interval"))h.putInt("interval",(h.getInt("interval")+1)%3);
                    if(a[0].equals("protect"))h.putBoolean("protect",!h.getBoolean("protect"));
                    if(a[0].equals("sortlines")||a[0].equals("rally")){
                        for(int i=0;i<roster(h).size();i++){
                            var unit=roster(h).getCompound(i);
                            if(unit.getInt("ship")!=0)continue;
                            if(a[0].equals("sortlines"))unit.putInt("group",Math.clamp(unit.getInt("line"),0,2));
                            else unit.putString("order","follow");
                        }
                        h.putInt("select",0);
                    }
                    if(a[0].equals("select")){
                        h.putInt("select",a.length>1?Math.clamp(Integer.parseInt(a[1]),0,3):(selection+1)%4);
                        if(a.length>1){msg(p,"指挥对象："+(h.getInt("select")==0?"全队":"第 "+h.getInt("select")+" 组"));return 1;}
                    }
                    if(a[0].equals("shape"))h.putInt("shape",Math.floorMod(Integer.parseInt(a[1]),5));
                    var view=new Bulletin("战术指挥 · "+Troops.SHAPES[h.getInt("shape")],"移动 · 准星定点");
                    view.add("指挥对象 · "+(h.getInt("select")==0?"全队":"第 "+h.getInt("select")+" 组"),"轮换","select");
                    view.add("全队归建","陆军随队","rally");
                    view.add("队形间距 · "+new String[]{"标准","紧密","疏开"}[h.getInt("interval")],"全队切换","interval");
                    view.add("伤员保护 · "+(h.getBoolean("protect")?"开启":"关闭"),"脱战阈值 · 开<42% / 关<20%","protect");
                    view.add("按兵种重编","1盾卫/新兵 · 2突击 · 3远射","sortlines");
                    for(int i=0;i<Troops.ORDERS.length;i++)view.add(Troops.LABELS[i],Troops.HELP[i],"order "+Troops.ORDERS[i]);
                    for(int i=0;i<5;i++)view.add(Troops.SHAPES[i],"全队阵型","shape "+i);
                    view.add("返回队伍","","party");view.open(p);
                }
                case "order"->{
                    int k=Arrays.asList(Troops.ORDERS).indexOf(a[1]);if(k<0)return 0;
                    BlockPos point=p.blockPosition();
                    if(k==3){
                        var hit=p.pick(52,1,false);
                        if(!(hit instanceof net.minecraft.world.phys.BlockHitResult b) || b.getType()==net.minecraft.world.phys.HitResult.Type.MISS){msg(p,"请先对准地面。");return 0;}
                        point=b.getBlockPos().above();
                    }
                    if(k==7)point=point.offset((int)(-p.getLookAngle().x*12),0,(int)(-p.getLookAngle().z*12));
                    for(int i=0;i<roster(h).size();i++){
                        var s=roster(h).getCompound(i);if(s.getInt("ship")!=0)continue;if(selection>0 && s.getInt("group")!=selection-1)continue;
                        s.putString("order",a[1]);s.putLong("pos",point.asLong());s.putFloat("yaw",p.getYRot());
                    }
                    msg(p,"号令 · "+Troops.LABELS[k]);
                }
                default->{return Works.action(d,p,h,a);}
            }
        }catch(NumberFormatException|IndexOutOfBoundsException bad){return 0;}
        return 1;
    }

    void upkeep(ServerLevel l,CompoundTag h,UUID playerId){
        long today=Exchange.tradingDay(l);
        if(!h.contains("day")){
            h.putLong("day",today);
            setDirty();
            return;
        }
        int n=(int)Math.clamp(today-h.getLong("day"),0,7);
        if(n==0)return;
        h.putLong("day",today);
        int rosterSize=roster(h).size();
        int due=wages(h)*n,foodNeed=rosterSize*n;

        // Auto-draw grain & wine rations from owned ships' cargo holds when personal rations run short!
        if(playerId!=null && h.getInt("food")<foodNeed){
            for(var ship:Keel.all(l)){
                if(!ship.tag.hasUUID("owner") || !playerId.equals(ship.tag.getUUID("owner")) || ship.tag.getBoolean("wreck"))continue;
                int[] cargo=Exchange.shipCargo(ship);
                while(cargo[7]>0 && h.getInt("food")<foodNeed){
                    cargo[7]--;inc(h,"food",20);
                }
                if(cargo[0]>0 && h.getInt("variety")<4){
                    cargo[0]--;h.putInt("variety",Math.min(10,h.getInt("variety")+3));
                }
                ship.tag.putIntArray("cargo",cargo);
                if(h.getInt("food")>=foodNeed)break;
            }
        }

        boolean paid=h.getInt("silver")>=due;
        boolean fed=h.getInt("food")>=foodNeed;
        boolean supplied=paid && fed;
        inc(h,"silver",-due);inc(h,"food",-foodNeed);

        // Voyage fatigue when sailing at sea without port rest
        int daysAtSea=h.getInt("daysAtSea");
        var player=playerId==null?null:l.getPlayerByUUID(playerId);
        if(player!=null && WorldChart.of(l.getSeed()).at(player.getBlockX(),player.getBlockZ())==null)daysAtSea+=n;
        else daysAtSea=0;
        h.putInt("daysAtSea",daysAtSea);

        int variety=h.getInt("variety");
        int varietyBonus=variety>=6?5:variety>=3?3:variety>0?1:0;
        if(variety>0)h.putInt("variety",Math.max(0,variety-n));
        int fatigue=(daysAtSea>4 && variety<2)?-3*n:0;
        int moraleDelta=supplied?(3+varietyBonus)*n+fatigue:(int)Math.round((-14*n)*(1.0-Arcana.leadership(h)*0.05));
        if(moraleDelta<0 && playerId!=null && CorsairWay.isPirate(l,playerId) && CorsairWay.hasCode(l,0))
            moraleDelta=Math.min(-1,moraleDelta/2);
        int nextMorale=Math.clamp(h.getInt("morale")+moraleDelta,0,100);
        h.putInt("morale",nextMorale);

        var list=roster(h);
        var deserters=new ArrayList<String>();
        for(int i=list.size()-1;i>=0;i--){
            var s=list.getCompound(i);
            int lDelta=supplied?(2+(varietyBonus>0?1:0)):(s.getInt("trait")==3?-4:-9);
            int loy=Math.clamp(s.getInt("loyalty")+lDelta*n,0,100);
            s.putInt("loyalty",loy);
            if(!s.getBoolean("mystic") && nextMorale<20 && loy<25 && !supplied && l.random.nextInt(3)==0){
                deserters.add(s.getString("name"));
                list.remove(i);
            }
        }
        if(player instanceof ServerPlayer sp && (!supplied || !deserters.isEmpty())){
            if(!supplied)msg(sp,"战团日结警报："+(!paid?"军饷不足 ":"")+(!fed?"口粮短缺 ":"")+"当前士气 "+nextMorale+"("+moraleLabel(nextMorale)+")！");
            if(!deserters.isEmpty())msg(sp,"士气崩溃！"+String.join("、",deserters)+" 趁夜逃离了战团！");
        }
        setDirty();
    }
    void upkeep(ServerLevel l,CompoundTag h){upkeep(l,h,null);}
    void party(ServerLevel l,ServerPlayer p,Map<String,Folk> live,Set<String> active){
        var h=hero(p.getUUID());upkeep(l,h,p.getUUID());
        var at=WorldChart.of(l.getSeed()).at(p.getBlockX(),p.getBlockZ());
        boolean clinic=at!=null && town(at,l).getInt("clinic")>0;
        var list=roster(h);int ordinal=0;
        var reserved=new HashSet<BlockPos>();reserved.add(p.blockPosition());
        if(!h.contains("marchYaw")||
            Math.hypot(p.getX()-h.getDouble("marchX"),p.getZ()-h.getDouble("marchZ"))>1.6){
            double heading=h.contains("marchYaw")?Math.toDegrees(Math.atan2(h.getDouble("marchX")-p.getX(),p.getZ()-h.getDouble("marchZ"))):p.getYRot();
            h.putFloat("marchYaw",(float)(Math.round(heading/15)*15));h.putDouble("marchX",p.getX());h.putDouble("marchZ",p.getZ());
        }
        List<CompoundTag> troops=new ArrayList<>();
        for(int i=0;i<list.size();i++)if(list.getCompound(i).getInt("ship")==0)troops.add(list.getCompound(i));
        troops.sort(Comparator.comparingInt(s->s.getInt("line")));
        boolean refreshForm=l.getGameTime()%40==0
            || Math.hypot(p.getX()-h.getDouble("formX"),p.getZ()-h.getDouble("formZ"))>0.75
            || h.getInt("formShape")!=h.getInt("shape")
            || h.getInt("formInt")!=h.getInt("interval")
            || h.getInt("formCnt")!=troops.size();
        if(refreshForm){
            h.putDouble("formX",p.getX());h.putDouble("formZ",p.getZ());
            h.putInt("formShape",h.getInt("shape"));h.putInt("formInt",h.getInt("interval"));
            h.putInt("formCnt",troops.size());
        }
        for(var s:troops){
            String key="u:"+s.getLong("id");Folk f=live.get(key);
            if(f!=null && f.onDeck && !FollowerTravel.wasRiding(s)){f.discard();live.remove(key);f=null;}
            if(s.getInt("hp")<=0){
                if(clinic){s.putLong("recover",s.getLong("recover")-10);setDirty();}
                if(WorldTime.now(l)<s.getLong("recover"))continue;
                s.putInt("hp",60);setDirty();
            }
            active.add(key);
            String order=s.contains("order")?s.getString("order"):"follow";
            boolean fixed=order.equals("hold") || order.equals("move") || order.equals("retreat");
            var shorePost=FollowerTravel.shoreWait(p,s);
            if(shorePost==null && !fixed && FollowerTravel.maintainPassenger(p,f,s))continue;
            if(shorePost!=null)fixed=true;
            BlockPos center=shorePost!=null?shorePost:fixed?BlockPos.of(s.getLong("pos")):p.blockPosition();
            if(shorePost!=null && (!l.hasChunkAt(shorePost) || !Settlements.safe(l,shorePost)))continue;
            if(center.distSqr(p.blockPosition())>110*110){
                if(f!=null)f.discard();continue;
            }
            int slotOrdinal=ordinal++;
            BlockPos goal;
            if(shorePost!=null){
                goal=shorePost;
                reserved.add(goal);
            }else if(!refreshForm && f!=null && f.order!=null && order.equals(f.mode) && !reserved.contains(f.order) && BattleDrill.ground(l,f.order)){
                goal=f.order;
                reserved.add(goal);
            }else{
                double yaw=Math.toRadians(fixed?s.getFloat("yaw"):h.getFloat("marchYaw"));
                int[] offset=Troops.offset(order.equals("guard")?4:h.getInt("shape"),slotOrdinal,troops.size());
                int x=(int)Math.round(offset[0]*Math.cos(yaw)+offset[1]*Math.sin(yaw));
                int z=(int)Math.round(offset[0]*Math.sin(yaw)-offset[1]*Math.cos(yaw));
                double spread=switch(h.getInt("interval")){case 1->.68;case 2->1.48;default->1;};
                double scale=Math.min(spread,27.0/Math.max(1,Math.hypot(x,z)));
                var desired=center.offset((int)Math.round(x*scale),0,(int)Math.round(z*scale));
                goal=Settlements.nearby(l,desired,2,reserved);
                if(goal==null && !fixed){
                    var trail=center.offset((int)Math.round((3+slotOrdinal)*Math.sin(yaw)),0,(int)Math.round(-(3+slotOrdinal)*Math.cos(yaw)));
                    goal=Settlements.nearby(l,trail,2,reserved);
                }
                if(goal==null)goal=Settlements.nearby(l,center,4,reserved);
                if(goal!=null)reserved.add(goal);
                if(goal==null){
                    // Keep overboard warband sailors alive & swimming alongside their captain in deep water!
                    if(f!=null && f.isAlive()){
                        f.conserve=h.getBoolean("protect");
                        f.trait=s.getInt("trait");f.morale=h.getInt("morale");
                        if(!order.equals(f.mode))f.resetMovement();
                        f.mode=order;f.held=fixed;f.order=center;
                        int hp=Math.max(1,(int)Math.round(f.getHealth()*100/f.getMaxHealth()));
                        if(s.getInt("hp")!=hp){s.putInt("hp",hp);setDirty();}
                    }
                    continue;
                }
            }
            if(f==null){
                f=new Folk(Folk.TYPE.get(),l);f.key=key;f.captain=p.getUUID();f.home=goal;
                f.moveTo(goal.getX()+.5,goal.getY(),goal.getZ()+.5,p.getYRot(),0);
            }
            if(f.job!=TROOP || f.tier!=s.getInt("tier") || f.mystic!=s.getBoolean("mystic")){
                f.dress(TROOP,Troops.style(s),s.getString("name"),s.getInt("tier"),s.getInt("line"),s.getLong("id"));
                applyCompanionProfile(l,f,s);
                int trait=s.getInt("trait");
                if(trait==0)f.getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(f.getAttribute(Attributes.ATTACK_DAMAGE).getBaseValue()+1);
                if(trait==1)f.getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(.36);
                if(trait==5){
                    var vitality=f.getAttribute(Attributes.MAX_HEALTH);
                    vitality.setBaseValue(vitality.getBaseValue()+6);
                }
                f.setHealth(f.getMaxHealth()*s.getInt("hp")/100f);
                if(!live.containsKey(key))l.addFreshEntity(f);
            }else if(s.getBoolean("mystic")){
                applyCompanionProfile(l,f,s);
            }
            f.conserve=h.getBoolean("protect");
            if(!fixed)f.catchUpTo(p,goal,48);
            if(!order.equals(f.mode))f.resetMovement();
            f.trait=s.getInt("trait");f.morale=h.getInt("morale");
            f.mode=order;f.held=fixed;f.order=goal;
            if(l.getGameTime()%100==0 && f.getTarget()==null && h.getInt("food")>0)f.heal(clinic?3:1);
            int hp=(int)Math.round(f.getHealth()*100/f.getMaxHealth());
            hp=Math.max(1,hp);
            if(s.getInt("hp")!=hp){s.putInt("hp",hp);setDirty();}
        }
    }
    static int mysticLossChance(boolean resilient){return resilient?10:15;}

    static void fallen(ServerLevel l,Folk f,Entity cause){
        if(CorsairWay.onDuelEntityKilled(l,f,cause))return;
        if(Tournaments.onFighterKilled(l,f))return;
        if(f.key.startsWith("landing:")){
            LandingCraft.loss(l,f.getPersistentData().getString("assaultFleet"),1);
            return;
        }
        if(f.key.startsWith("colony:")){
            var data=get(l);
            section(data.root,"respawn").putLong(f.key,WorldTime.now(l)+12000);
            data.setDirty();
            return;
        }
        // Temporary / player-shop / ephemeral fishers are not part of city garrison or siege rosters.
        if(f.key.startsWith("piratebrawl:") || f.key.startsWith("jailguard:")
            || f.key.startsWith("nearfish:") || f.key.startsWith(RealEstate.SHOP_STAFF_PREFIX)
            || f.key.startsWith("cgarrison:") || f.key.startsWith("cpunitive:"))return;
        if(f.key.startsWith("crime:")){
            CivicLife.onNpcKilled(l,f,cause);
            return;
        }
        UUID sweepOwner=Contracts.sweepOwner(f);
        if(sweepOwner!=null){
            Contracts.squadCasualty(l,f,sweepOwner);
            return;
        }
        var d=get(l);d.setDirty();
        if(WanderingMystics.isWanderer(f) && f.escortOwner()!=null){
            var employer=l.getPlayerByUUID(f.escortOwner());
            boolean lost=l.random.nextInt(100)<mysticLossChance(f.trait==5);
            resolveMysticDefeat(l,f,cause,lost?2:1);
            if(employer instanceof ServerPlayer p && employer!=cause)
                msg(p,f.person+(lost?"在护航中阵亡。":"在护航中重伤退场，临时合约已结束。"));
            return;
        }
        if(f.captain==null){
            boolean tracked=WanderingMystics.isWanderer(f) || !f.officerId.isEmpty() || !f.polityMysticId.isEmpty();
            boolean withdrawn=(tracked || f.mystic) && resolveMysticDefeat(l,f,cause,0);
            if(tracked){
                section(d.root,"respawn").remove(f.key);
            }else{
                section(d.root,"respawn").putLong(f.key,WorldTime.now(l)+(withdrawn?7200:12000));
                if(!withdrawn && f.mystic && f.site!=null && f.key.startsWith("c:")){
                    var town=d.town(f.site,l);
                    String generation="localMysticSuccessor_"+f.index;
                    town.putInt(generation,town.getInt(generation)+1);
                }
            }
            if(f.site!=null && !f.site.frontier()){
                var settlement=d.town(f.site,l);
                String pool=f.job.armed()?"guard":"pop";
                if(f.job!=BANDIT && f.officerId.isEmpty())settlement.putInt(pool,Math.max(0,settlement.getInt(pool)-1));
                if(f.job!=BANDIT){
                    boolean lawlessBrawl=RealEstate.isLawlessSite(l,f.site) && (WanderingMystics.isWanderer(f) || f.officerId.isEmpty());
                    var attacker=cause instanceof Folk soldier && soldier.captain!=null
                        ? l.getPlayerByUUID(soldier.captain):cause;
                    if(!lawlessBrawl && attacker instanceof ServerPlayer p && !p.isCreative() && RealEstate.hasWitness(l,p,f.site,f)){
                        var realms=Realms.get(l);
                        var owner=realms.owner(WorldChart.of(l.getSeed()),f.site);
                        if(owner!=null)realms.recordPlayerHostility(l,p,owner.flag(),-25,f.site.name(),
                            "当众杀害"+f.site.name()+f.job.title);
                    }
                }
                if(f.job!=BANDIT && f.job.armed() && f.officerId.isEmpty()){
                    Sieges.onGarrisonKilled(l,f.site,f.job,cause);
                    RealEstate.recordBattleHeat(l,f.site,6);
                }
            }
        }else {
            var h=d.hero(f.captain);var s=find(h,Long.parseLong(f.key.substring(2)));if(s==null)return;
            boolean mystic=s.getBoolean("mystic");
            int lossChance=mystic?mysticLossChance(s.getInt("trait")==5):(s.getInt("trait")==5?5:15);
            boolean lost=l.random.nextInt(100)<lossChance;
            if(lost){
                if(mystic)d.returnGearOnLoss(l,f.captain,s);
                roster(h).remove(s);
            }else {
                s.putInt("hp",0);
                s.putLong("recover",WorldTime.now(l)+(mystic?4800:6000));
            }
            addMorale(l,f.captain,mystic?-6:-4);
            var u=l.getPlayerByUUID(f.captain);
            if(u instanceof ServerPlayer user)msg(user,s.getString("name")+(lost?(mystic?" 不幸陨落（其自备装备已回收）。":" 已阵亡。")
                :(mystic?" 重伤退场休养，约 4 分钟后归队。":" 重伤离队休养，约 5 分钟后归队。")));
        }
    }
    /**
     * 2.1.0 Resolves defeating a named Mystic NPC: rolls Severe-Injury Escape (vanishes from physical world into numerical recovery)
     * vs Confirmed Death (permanent numerical death + succession/promotion + high-chance Pathway Promotion Formula drop!).
     * @param forceOutcome 0=normal probability roll, 1=force severe-injury escape, 2=force confirmed death (returns true if escaped).
     */
    static boolean resolveMysticDefeat(ServerLevel l,Folk f,Entity cause,int forceOutcome){
        String killerName=cause instanceof ServerPlayer sp?sp.getScoreboardName()
            :cause instanceof Folk kf?kf.person:"";
        ServerPlayer killerPlayer=cause instanceof ServerPlayer sp?sp
            :(cause instanceof Folk kf && kf.captain!=null && l.getPlayerByUUID(kf.captain) instanceof ServerPlayer sp?sp:null);
        int path=f.effectiveMysticPath();
        if(!Arcana.isOrthodox(path))path=Arcana.orthodoxPathFor(f.style,f.mysticSeed);
        int mTier=Math.clamp(f.effectiveMysticTier(),1,3);

        int escapeChance=mTier>=3?68:(mTier==2?62:56);
        boolean escaped=forceOutcome==1 || (forceOutcome==0 && l.random.nextInt(100)<escapeChance);
        String mysticId=WanderingMystics.isWanderer(f)
            ?("w:"+f.key.substring(WanderingMystics.KEY_PREFIX.length()))
            :(!f.officerId.isEmpty()?f.officerId:(!f.polityMysticId.isEmpty()?f.polityMysticId:f.key));

        // 2.15.1 Drop regional-native occult material (local faction Mystics' signature material IS already native to their home region!)
        var dropRegion=OccultItems.regionAt(l,f.blockPosition());
        Item pathMat=Arcana.PATHS[path].material().get();
        Item mat=OccultItems.isNativeRegion(l.getSeed(),pathMat,dropRegion)
            ? pathMat : OccultItems.pickRegionalMaterial(l.getSeed(),dropRegion,l.random,mTier>=3);
        ItemStack matDrop=new ItemStack(mat,escaped?1:2);
        ItemStack crystalDrop=new ItemStack(Items.AMETHYST_SHARD,escaped?2:3+l.random.nextInt(3));
        boolean dropFormula=!escaped
            ?(forceOutcome==2 || mTier>=2 || l.random.nextInt(100)<82)
            :(l.random.nextInt(100)<35);
        ItemStack formulaDrop=dropFormula?OccultItems.formulaStack(path,mTier):ItemStack.EMPTY;
        ItemStack relicDrop=ItemStack.EMPTY;
        if(!f.equippedRelic.isEmpty()){
            int rChance=!escaped?52:18;
            if(l.random.nextInt(100)<rChance)relicDrop=f.equippedRelic.copy();
        }
        if(killerPlayer!=null){
            int lootSilver=(escaped?35:70)*mTier;
            inc(get(l).hero(killerPlayer.getUUID()),"silver",lootSilver);
            get(l).setDirty();
            if(!killerPlayer.addItem(matDrop))killerPlayer.drop(matDrop,false);
            if(!killerPlayer.addItem(crystalDrop))killerPlayer.drop(crystalDrop,false);
            if(!formulaDrop.isEmpty()){
                if(!killerPlayer.addItem(formulaDrop))killerPlayer.drop(formulaDrop,false);
            }
            if(!relicDrop.isEmpty()){
                if(!killerPlayer.addItem(relicDrop))killerPlayer.drop(relicDrop,false);
                msg(killerPlayer,"✦ 缴获非凡者随身法宝："+relicDrop.getHoverName().getString()+"！");
            }
        }else{
            f.spawnAtLocation(matDrop);
            f.spawnAtLocation(crystalDrop);
            if(!formulaDrop.isEmpty())f.spawnAtLocation(formulaDrop);
            if(!relicDrop.isEmpty())f.spawnAtLocation(relicDrop);
        }

        if(escaped){
            // Severe Injury Escape -> exits physical world and enters numerical-world recovery!
            l.sendParticles(net.minecraft.core.particles.ParticleTypes.PORTAL,f.getX(),f.getY()+1.0,f.getZ(),24,0.6,0.9,0.6,0.2);
            l.sendParticles(net.minecraft.core.particles.ParticleTypes.CAMPFIRE_COSY_SMOKE,f.getX(),f.getY()+0.8,f.getZ(),12,0.5,0.5,0.5,0.03);
            l.playSound(null,f.blockPosition(),net.minecraft.sounds.SoundEvents.ENDERMAN_TELEPORT,net.minecraft.sounds.SoundSource.HOSTILE,1.0f,1.1f);
            if(WanderingMystics.isWanderer(f)){
                WanderingMystics.injureAndFlee(l,f.key.substring(WanderingMystics.KEY_PREFIX.length()));
            }else if(!f.officerId.isEmpty()){
                Polity.get(l).onOfficerInjured(l,f.officerId,killerName);
            }else if(!f.polityMysticId.isEmpty()){
                Polity.get(l).onMysticInjured(l,f.polityMysticId,killerName);
            }
            if(killerPlayer!=null){
                msg(killerPlayer,"✦ 非凡者「"+f.person+"」重伤施展秘术脱身，已遁离物理视野转入数值世界休养！"
                    +(formulaDrop.isEmpty()?"":"（遗落「"+formulaDrop.getHoverName().getString()+"」）"));
            }
        }else{
            // Confirmed Death -> permanent death in numerical world, triggers bottom-up promotion & succession!
            if(WanderingMystics.isWanderer(f)){
                WanderingMystics.permanentlyKill(l,f.key.substring(WanderingMystics.KEY_PREFIX.length()));
            }else if(!f.officerId.isEmpty()){
                Polity.get(l).onOfficerKilled(l,f.officerId,killerName);
            }else if(!f.polityMysticId.isEmpty()){
                Polity.get(l).onMysticKilled(l,f.polityMysticId,killerName);
            }
            if(killerPlayer!=null){
                msg(killerPlayer,"⚔ 非凡者「"+f.person+"」已当场陨落！"
                    +(formulaDrop.isEmpty()?"":"缴获「"+formulaDrop.getHoverName().getString()+"」与途径秘材！"));
            }
        }
        Contracts.onMysticDefeated(l,mysticId,f.person,!escaped,cause);
        return escaped;
    }

    static void combat(LivingDeathEvent e){
        if(!(e.getEntity().level() instanceof ServerLevel l) || !(l.getChunkSource().getGenerator() instanceof IslandGenerator))return;
        if(e.getEntity() instanceof Folk f && (Tournaments.isArenaFighter(f) || CorsairWay.isDuelFighter(f)
            || f.key.startsWith("crime:") || f.key.startsWith("piratebrawl:")))return;
        if(!(e.getEntity() instanceof Enemy) && !(e.getEntity() instanceof Folk b && b.job==BANDIT))return;
        var killer=e.getSource().getEntity();
        UUID id=killer instanceof ServerPlayer p?p.getUUID():killer instanceof Folk f?f.captain:null;
        if(id==null)return;
        var d=get(l);var h=d.hero(id);
        if(!(e.getEntity() instanceof Folk))inc(h,"silver",10);
        else Reputation.combat(l,h,1,false);
        addMorale(l,id,1);
        if(e.getEntity() instanceof Folk b && b.job==BANDIT){
            addHonor(l,id,3);
            Contracts.onHuntKill(l,id);
        }
        Set<CompoundTag> mysticParticipants=Collections.newSetFromMap(new IdentityHashMap<>());
        if(mysticCount(h)>0){
            for(var ally:l.getEntitiesOfClass(Folk.class,e.getEntity().getBoundingBox().inflate(24),f->
                id.equals(f.captain) && f.isAlive() && f.mystic && f.rosterRef!=null && f.getTarget()==e.getEntity())){
                mysticParticipants.add(ally.rosterRef);
            }
        }
        for(int i=0;i<roster(h).size();i++){
            var s=roster(h).getCompound(i);
            if(s.getInt("hp")>0){
                boolean selfKill=killer instanceof Folk f && f.key.equals("u:"+s.getLong("id"));
                inc(s,"xp",selfKill?36:12);
                if(s.getBoolean("mystic") && (selfKill || mysticParticipants.contains(s)))
                    inc(s,"arcanaXp",selfKill?28:12);
            }
        }
        d.setDirty();
    }
    boolean captureCity(ServerLevel l,ServerPlayer p,Site site){
        if(site==null)return false;
        if(Arcana.isSanctum(site)){msg(p,"天驱隐修会主岛受秘仪庇护，无法攻占。");return false;}
        var plan=WorldDirector.planPlayerSiege(l,p,site,true);
        if(plan.mode()==WorldDirector.SiegeMode.BLOCKED || plan.mode()==WorldDirector.SiegeMode.DEFEND){
            msg(p,plan.blockReason().isEmpty()?"此岛已归属己方势力。":plan.blockReason());
            return false;
        }
        var t=town(site,l);
        int limit=Sieges.guardBreachLimit(site);
        if(!p.isCreative() && t.getInt("guard")>limit){
            msg(p,"城防尚稳，需先削弱守军至 ≤ "+limit+" 人（当前 "+t.getInt("guard")+"），或按 U/V 发起攻城战击破岸炮与守军！");
            return false;
        }
        var chart=WorldChart.of(l.getSeed());
        var realms=Realms.get(l);
        var ctrl=WorldDirector.controlOf(l,chart,site);
        if(ctrl.flag()!=null && !realms.playerAtWar(p.getUUID(),ctrl.flag())){
            realms.recordPlayerHostility(l,p,ctrl.flag(),-30,site.name(),"强攻接管「"+site.name()+"」");
        }
        return Sieges.get(l).completePlayerConquest(l,p,site);
    }
    void update(ServerLevel l){Works.tick(this,l);}
}
