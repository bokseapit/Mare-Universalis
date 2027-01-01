package cn.archipelago;

import net.minecraft.server.level.ServerPlayer;

final class GameplayTips {
    private GameplayTips() {}

    private enum Topic {
        FIRST("first","刚到港","选出身、领图纸、找第一份活"),
        SAIL("sail","商船与舰队","客票、风向、船坞与自动炮火"),
        EXPLORE("explore","悬赏与地牢","去哪练手、怎么跟守军清剿"),
        TRADE("trade","跑商与银行","货价、存款、股票与电报"),
        CREW("crew","战团与非凡","招募、登船、配装与晋升"),
        CITY("city","领地与攻城","买岛建城、海防、登陆与占领");

        final String id;
        final String title;
        final String detail;
        Topic(String id,String title,String detail){
            this.id=id;
            this.title=title;
            this.detail=detail;
        }
    }

    static boolean open(ServerPlayer player,String id) {
        if(id.isEmpty()){
            openIndex(player);
            return true;
        }
        for(var topic:Topic.values()){
            if(!topic.id.equals(id))continue;
            openTopic(player,topic);
            return true;
        }
        return false;
    }

    private static void openIndex(ServerPlayer p) {
        var guide=new Bulletin("玩法指南","按主题查找操作");
        Campaign.attachPage(guide,p,4,"quest open");
        var hero=Campaign.get(p.serverLevel()).hero(p.getUUID());
        var suggested=switch(MainQuest.stage(hero)){
            case 0,1 -> Topic.FIRST;
            case 2 -> Topic.CREW;
            case 3,6,7,8 -> Topic.EXPLORE;
            case 4 -> Topic.CITY;
            default -> Topic.SAIL;
        };
        for(var topic:Topic.values()){
            guide.addRow(topic.title,topic.detail,"quest guide "+topic.id,0xff72b7e8,-1,
                topic==suggested?"当前主线相关":"",true);
        }
        guide.add("免费补领海权风云航海手册","拿在手上右键翻阅","quest book");
        guide.add("返回任务","","quest open");
        guide.open(p);
    }

    private static void openTopic(ServerPlayer p,Topic topic) {
        var tips=new Bulletin(topic.title,"玩法指南");
        Campaign.attachPage(tips,p,4,"quest guide");
        tips.data().putBoolean("wrapDetails",true);
        switch(topic){
            case FIRST -> {
                tips.add("先去任务页看当前目标","选好出身后从港口交易或招募入手。目标完成后回任务页领赏。","quest open");
                tips.add("领取第一份舰船图纸","打开船坞的建造菜单即可计入主线。造船和下水可以之后再做。","nav yard");
                tips.add("先找一桩顺路的委托","小额货运或本地悬赏适合攒盘缠。接单前看看目的地与所需货物。","contracts");
                tips.add("用海图确认自己在哪","找最近的港口和目的地。出海前记下回程港口。","chart");
                tips.add("默认入口","U 战团与任务 · G 海图 · V 舰队 · J 领地 · M 交易 · H 非凡。也可在控制设置里重绑。","");
            }
            case SAIL -> {
                tips.add("没船也能出海","上商船甲板右键船长，看下一站再买票。越临近开船，提前启航费越低。","");
                tips.add("直达票只送乘客","游戏时间同步推进，遇海盗可能绕行。商船货物按正常航次靠泊结算。","");
                tips.add("停船、转向和逆风","站着右键船舵掌舵。W/S 调帆，A/D 转舵，C 回正，空格落锚。逆风时斜着走。","");
                tips.add("让炮手自动开火","开自动开火，安排炮手，补足弹药，再把有炮的一舷转向敌舰或海怪。","nav fleet");
                tips.add("留出泊位和转向水域","见礁减速，泊位已占就等候。海上抢修最多恢复到七成，想修满就去船坞。","nav yard");
                tips.add("接舷前先清点人手","掌舵时靠近敌舰后按 Y 搭板。清空敌舰守军后，敌舰会沉没，可打捞战利品。","");
            }
            case EXPLORE -> {
                tips.add("去哪积攒经验","夜里沿码头找溺尸，记住回岸的路。也可接悬赏讨伐怪物，经验球能用于经验修补。","");
                tips.add("跟守军一起下地牢","在港口悬赏选择「加入官方清剿队」，在宽敞处集结，补足口粮与药再出发。","contracts");
                tips.add("战利品箱在守怪附近","不同地牢掉落各有偏向。刷新时整箱替换，别把自己的物品留在地牢箱里。","");
                tips.add("先试招再出海","右键 NPC 可约切磋。离开圆环会中止，已喝的药照常消耗。","");
                tips.add("迷路时先查海图","有地点的委托可看任务罗盘。主线推进后，任务页也会显示密坛的方向。","chart");
            }
            case TRADE -> {
                tips.add("先算一趟来回的账","看本港买价、异港卖价和舱位。给下一趟船费和补给留钱。","mkt open spot");
                tips.add("把不用随身带的银币存好","阵亡损失随身银币的两成，存款保留。要借款，先看还款日再安排远航。","bank open");
                tips.add("股票卖出要等下一交易日","先看可卖股数。新买的股票按 T+1 锁仓。","mkt open stocks");
                tips.add("用电报读行情","战争、船只沉没和公司月报都可以在电报里查。决定交易前先看事件影响了谁。","mkt open news");
                tips.add("期货留足保证金","价格朝不利方向走会消耗保证金，余额过低会被强制平仓。","mkt open futures");
            }
            case CREW -> {
                tips.add("在酒馆或募兵官处招人","招之前看看日薪和声望要求。战团页可以核对队员、装备与状态。","party");
                tips.add("先落锚再整队登船或下船","在舰船面板分配舰长、炮手和其他岗位。下船需要可站立的码头或岸边。","nav fleet");
                tips.add("进窄巷先收一收队伍","默认按 Z 调阵型和指令。单独办事时可命令部队坚守，出来再召回。","orders");
                tips.add("照面板要求准备晋升","右键研读本途径、本位阶的秘方，再备经验和灵材。随从晋升还需达到灵性要求。","arcana");
                tips.add("给非凡随从配装备和药品","打开该队员面板交接武器、护甲和消耗品；战斗中使用的药会实际扣除。","party");
            }
            case CITY -> {
                tips.add("从边缘无人岛开始","海图上找待售地契的岛，从领地面板购买。港镇完工并达到繁荣度要求之后才能扩建。","colony open");
                tips.add("先查港口归属与敌我关系","建筑和居民可能沿用旧文化，靠泊和守军敌我看港口现在挂的旗。","chart");
                tips.add("先破防再占核心","压制守舰、岸炮和守军，然后派人上岸站住核心区。攻城面板会列出尚未满足的条件。","");
                tips.add("失都后找现驻地","先看是否迁都、还有哪些属港和资源岛，再按当前驻地找官员。","chart");
            }
        }
        tips.add("返回玩法指南","","quest guide");
        tips.open(p);
    }
}
