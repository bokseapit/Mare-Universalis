package cn.archipelago;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;

/** Short, contextual conversations. Keep recent lines in memory only for this login. */
final class HarborTalk {
    private HarborTalk(){}
    private static final String[] FIRST_STEPS={
        "刚到港？先在任务页看一眼主线。上头会写着这一步做什么，办完了还得回去领赏。",
        "想先赚一点盘缠，就从港口委托挑顺路的。方向都没定，别急着接三趟不同的活儿。",
        "船坞的菜单先打开看看。主线认你领了第一张图纸，攒钱下水可以慢慢来。",
        "不用一到港就把钱花光。先买口粮，再雇一个能跟你走的人，下一趟路就好办了。",
        "我喜欢出港前先在海图上认清自家港口。出了这片雾还能找回来，比认房顶管用。",
        "港口悬赏有些在本地就能办。先看委托写的是哪座岛，别空坐一趟船。"
    };
    private static final String[] NIGHT={
        "听见栈桥底下扑通一声没？夜里这儿有溺尸，收拾它们能攒经验。",
        "想练练手？等天黑沿码头走一圈。打溺尸有经验，记得给自己留条上岸的路。",
        "这会儿下水可得当心溺尸。要挣那点经验，在岸上等它游近些更稳当。",
        "码头今晚没什么人。想找溺尸，沿灯照得到的地方走，别一路追进深水。",
        "我关铺前总要看一眼水面。溺尸在木桩之间游动时，站在哪儿能退回街上，先想好。"
    };
    private static final String[] HARBOR={
        "去外港？看见那艘商船没？上甲板找船长，他会告诉你下一站去哪儿。",
        "还没攒够造船钱？我头一回出海也是搭的商船，跟船长买张票就走了。",
        "船在外头打转，多半是等泊位呢。等它靠稳了再去找船长买票。",
        "不赶时间就等他们快卸完货再买票。让整条船提前开，可得多掏银子。",
        "我头回出海，连回来的路都找不着。后来学乖了，先按 G 看一眼海图。",
        "天黑了我就收摊。码头边有时会爬上来溺尸，打倒它们倒是能得经验。",
        "要去别的城做买卖，顺手看看港口悬赏。捎一趟货，说不定船票钱就有了。",
        "下地牢前我总往银行跑一趟。万一回不来，身上那点钱得少两成。",
        "换旗那天，来收税的换了人。铁匠还是老铁匠，他做的甲跟从前一个样。",
        "我家靠大路，运粮的车一天过三回。去酒馆就顺着他们走，走到有香味的那家。",
        "昨晚雾散得迟，我挂到门口的鱼这会儿还没晾干。你要出远门，带熏鱼好些。",
        "上回那位船长搁浅，靠邻船捎回港才重新凑齐了人。你在公海实在走不了，就去舰队面板看看应急救援。"
    };
    private static final String[] SEA={
        "帆都吃不住风了，还往正前头顶？看右上角的风向，斜着跑一段再转回来。",
        "别看水面静，底下还有海妖呢。真碰上了，先把人从水里喊上来。",
        "我见过深渊海妖王。你那条船要是连炮手都没配齐，还是绕远些吧。",
        "风一变，我就先看帆，再看航线。顶风跑不动的时候，换个斜角试试。",
        "进港先把帆收小些。等船头挨上栈桥才想起落锚，那就晚啦。",
        "舵轮转过头了？掌舵时按 C 回正，别忙着往反方向又拧三档。",
        "船没动？瞧瞧锚还在不在水里。掌舵后往上加一档就能起锚。",
        "想换船员的差事？蹲下再右键点舵轮。站着点，你就亲自掌舵了。",
        "浅水看着近，可不一定能走。重船吃水深，我宁可绕过礁尖再进港。",
        "两条船并着抢一个泊位，谁也卸不了货。先在外头等一等，看看有没有空位。",
        "没军官的船收到了航令也开不远。给每条随行船都排好掌舵的人，再一起离港。",
        "昨晚收网，网里翻出个旧船铃。那条礁线我是不敢摸黑走了。",
        "见着漂在水面的战利品箱，靠近了再去捞。让船先稳住，别把捞箱的人甩下去。"
    };
    private static final String[] GUARD={
        "第一次下地牢？翻翻港口悬赏，挑写着「加入官方清剿队」的那张，咱们一起下去。",
        "想跟守军去清矿洞，先找块宽敞地方再接悬赏。巷子里连五个弟兄都站不开。",
        "接了带地点的委托，翻翻包里的任务罗盘。跟着它走，比挨家问路快。",
        "刚出过一趟勤，弟兄们得歇歇。要是急着清遗迹，也能接自行率队的那份。",
        "清剿队跟你出勤有时限。先把药和吃的备好，再来领悬赏。",
        "地牢口那几步路我都搜过了。好东西在怪物看守的箱子里，带个同伴再往里走。",
        "想试试新刀？开口约人切磋就行。走出圈就算收手，喝掉的药可没人赔。",
        "上回有人把家当存在地牢的箱子里。过几天再去，连箱里的东西都换了一遍！",
        "怪倒了就去看委托有没有计上。还差一只，就省着点药，办妥了再回去领赏。",
        "矿洞里遇上岔路，我习惯把火把留在入口这一侧。回来的时候，沿着它们走就认得路。",
        "别看炮台安静。港内守舰还浮着、广场上还有守军的时候，进了码头也没算拿下城。",
        "切磋就把圈子留空。你要试药，先备自己的，喝完没有补领这回事。"
    };
    private static final String[] TRADE={
        "我出海只带路费，余钱都存在银行。身上丢了两成，存折上的数可不会跟着少。",
        "借款前先算算回港的日子。到期银行先扣存款，不够才从你身上收。",
        "看一家商号赚不赚钱，我先翻电报找月报。光看今天的股价，容易看走眼。",
        "听说两国开战，先翻电报看看是哪条航线遭了殃，再决定手里的货往哪儿送。",
        "按 M 打开行情，看看大单小单各往哪边走。光瞧涨跌，可看不出是谁在买。",
        "赶着去交货？商船能买直达票，可海上的日子照样过，碰上海盗还得绕道。",
        "等船卸完货再走，票价能便宜些。你要包它提前起锚，船长可得另算钱。",
        "新买的股票得等下一交易日才能卖。急着拿现银交船款，就先看可卖的数。",
        "船舱里还有空也别全装同一种货。先看目的港有没有人收，再留点银子买回程的粮。",
        "上周同一箱货在这里和北港差了不少。先比两边价，再记上船钱和你打算走多久。",
        "我开仓前总从账上留一笔保证金。市价要是逆着走，手里没余钱，仓位会被平掉。",
        "货单归货单。你买直达票先到，商船的那批货还是等它真靠泊才结算。"
    };
    private static final String[] INN={
        "瞧见那桌生面孔没？有些游历的非凡者只在城里待几天，想结识就趁早。",
        "想找人上船？先把人招进战团，再去舰船管理里给他们分派差事。",
        "想招个好手又差点名望？跟游历者多走动，送点礼，交情深了就好商量。",
        "比武大会还得等？去问问传令官，平日里也能凑场六人乱战。",
        "上回有个客人问我怎么学秘方。拿在手上右键读呀，塞在包底哪学得会？",
        "要找活儿，按 U 翻翻港口悬赏。想要稳当些的，先挑趟顺路的货运。",
        "弟兄们好几天没靠港了吧？先给他们叫顿饭，再慢慢谈下一趟出海的事。",
        "来这儿招人，最好也算算他们的日薪。手头紧的时候，我宁愿给少几个人吃饱。",
        "你要借那位非凡者用一阵，先问雇多久、多少银。位阶高的，开的价也高。",
        "累了就坐一会儿。靠窗那桌能看见进港的船，就是风有点大。"
    };
    private static final String[] CRAFT={
        "修补附魔的家伙什儿，打完怪记得拿在手里再捡经验球。它也得分一口。",
        "你要找晋升的主料？先按 H 查清名字，不同海域出的灵材可不一样。",
        "这地方挖矿能得矿石，想攒晋升经验，还得去找怪物练手。",
        "刚学会的主能力默认按 X。到了二阶，再试试按住潜行使第二招。",
        "船漏水了，净火排漏能救急。破掉的船板，还得另外修。",
        "造船之前先看水深，再看看船尾留了多少空。图纸转个方向，有时就放得下了。",
        "在海上能把船抢修到七成，想把板缝全补齐，还是得找能接单的港口船坞。",
        "甲先挑能用得上的等级。银子有余，再给常站头阵的人换重些的。",
        "新的秘方记得对照自己的途径和位阶。买错了坊里也用不上，白跑船又费银。",
        "水手把船钉往这儿堆，我让他们另放一边。干得再快，漏装一箱料也得停工。"
    };
    private static final String[] CREW={
        "船长，进窄巷前把队形收一收吧。按 Z 就能调咱们的间距。",
        "您要独自进去谈事，就命咱们坚守。回来再喊一声跟随就成。",
        "船长，要是弟兄们追得太远，开战术面板下令归建吧。",
        "要练手咱们就划圈切磋。出了圈就停，可别把药都喝光了。",
        "船长，船停稳落锚后就能从船员面板喊咱们登船。到了别处，下船也从那里下令。",
        "船长，去打岸炮前先说好谁坚守。别叫端铳的弟兄追人追到水里。",
        "我这儿只剩一瓶药了。下回出战前，在队员面板看一眼咱们各带了什么吧。",
        "刚招来的兄弟还没排岗位。要叫他的炮响，得先在船上把他安排成炮手。",
        "这回要进窄门，我带着后面的人慢一步走。您到转角稍停一停就好。"
    };
    private static final String[] CIVIC={
        "要在岛上留下点东西，先把地契办了。港镇升一级要等上一轮完工，也得有足够繁荣度。",
        "海图上的旗是如今的归属。想知道原来是哪儿的人，看这城里的屋顶和守军的衣服就知道了。",
        "同一场围城，看战况和亲自守旗是两回事。破了防线，就去核心区站稳。",
        "在外海丢了本都，不等于全国的岛都丢了。先去海图上找还挂本国旗的港口，再问官员去了哪儿。",
        "硬熬围城最难熬的是断粮。要保本港，运来补给或击沉敌舰，比站在码头上看着管用。",
        "城里起了楼，也得有路搬货。哪天你置办自己的岛，先想想从栈桥到仓库怎么走。",
        "开战前去看一眼双方的条约。港口旗号一换，原来走惯的泊位也可能不给你靠了。",
        "守城那阵我们关了几处出海口。真要找人，就去正门或府署问，别往封住的路里钻。"
    };
    private static final String[] OUTPOST={
        "这座岛的货就从码头这边出。要找大酒馆、船坞和银行，得回附近的城港。",
        "礁后有条窄路，小艇进得来，重船我可不敢放。你要卸货，从外边转一圈再靠。",
        "前一拨守卫午后才换班。夜里从仓库去码头，我都带一把火把。",
        "我们这里就靠这片岛上的物产吃饭。跑商的话，先看附近哪几座城缺这批货。",
        "这里安静归安静，可别忘了看海图。外海一出事，回城的路可能比来时绕些。"
    };
    private static final class History {
        final ArrayDeque<String> recent=new ArrayDeque<>();
        long tick=-1;
        int person;
        String line;
    }
    private static final Map<ServerPlayer,History> HISTORY=new WeakHashMap<>();

    static String choose(ServerPlayer p,Folk f,boolean siege,String greeting){
        if(siege || f.job==Folk.Job.BANDIT || Tournaments.isHerald(f)
                || WanderingMystics.isWanderer(f) || CorpGuilds.isOrgNpc(f) || AstralOrder.isSeller(f)
                || f.job==Folk.Job.TROOP && (f.morale<35 || !p.getUUID().equals(f.captain)))return greeting;
        var l=p.serverLevel();
        var h=HISTORY.computeIfAbsent(p,k->new History());
        var rng=l.random;
        h.tick=-1;
        if(!h.recent.isEmpty() && rng.nextInt(4)==0)return greeting;
        String[] pool=switch(f.job){
            case GUARD,OFFICER -> GUARD;
            case LORD,RULER -> CIVIC;
            case FISH -> SEA;
            case TRADE -> TRADE;
            case INN -> INN;
            case MINE,SMITH,WOOD -> CRAFT;
            case TROOP -> CREW;
            default -> HARBOR;
        };
        var site=f.site;
        boolean monsters=l.getDifficulty()!=Difficulty.PEACEFUL;
        String[] context=pool;
        if(f.job!=Folk.Job.TROOP && pool!=CIVIC){
            if(site!=null && site.resource() && rng.nextInt(3)==0)context=OUTPOST;
            else if(monsters && l.isNight() && site!=null && !site.frontier()
                && (pool==HARBOR || pool==SEA || pool==GUARD) && rng.nextInt(3)==0)context=NIGHT;
            else if((pool==HARBOR || pool==INN || pool==TRADE) && site!=null && !site.resource()
                && MainQuest.stage(Campaign.get(l).hero(p.getUUID()))<=1 && rng.nextInt(3)==0)context=FIRST_STEPS;
        }
        String line=unheard(context,h,rng,monsters);
        if(line==null && context!=pool)line=unheard(pool,h,rng,monsters);
        if(line==null){
            h.recent.pollFirst();
            return greeting;
        }
        h.recent.addLast(line);
        if(h.recent.size()>8)h.recent.removeFirst();
        h.tick=l.getGameTime();h.person=f.getId();h.line=line;
        return line;
    }

    private static String unheard(String[] pool,History h,net.minecraft.util.RandomSource random,boolean monsters){
        int start=random.nextInt(pool.length);
        for(int i=0;i<pool.length;i++){
            var line=pool[(start+i)%pool.length];
            if(!h.recent.contains(line) && (monsters || !line.contains("溺尸")))return line;
        }
        return null;
    }

    static String passengerTip(boolean inbound,boolean aboard,boolean resting){
        if(inbound)return "泊位还没腾出来。等我把这批货靠岸交接完，再来问下一班的票。";
        if(aboard)return "你已经买过票了。留在甲板上，到了我会叫你。赶时间也可以补票直达。";
        if(resting)return "离开船还有一阵。愿意等的话可以晚点再买，越接近启航，票价越低。";
        return "我这有随船票和直达票。直达只送你过去，这船还得照航线走，遇海盗也会多花些时间。";
    }

    static void show(Bulletin view,ServerPlayer p,Folk f){
        var h=HISTORY.get(p);
        if(h!=null && h.person==f.getId() && h.tick==p.serverLevel().getGameTime())
            view.add("「"+(f.person.isBlank()?f.job.title:f.person)+"」",h.line,"");
    }
}
