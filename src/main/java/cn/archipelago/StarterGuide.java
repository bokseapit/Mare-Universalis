package cn.archipelago;

import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.network.Filterable;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.WrittenBookContent;

final class StarterGuide {
    static final String ISSUED = "harborGuideIssued";
    // Explicit line breaks keep the default book font within 114 x 128 pixels.
    static final List<String> PAGES = List.of(
        "海权风云航海手册\n\n一 起步与指令 2\n二 舰队与海战 5\n三 港市与金融 11\n四 战团与非凡 14\n五 治安与地产 18\n六 建国与征战 20\n七 上手提示 27\n\n遗失后打开任务页\n在玩法指南补领。",
        "一 初来港市\n先选文化，再选过往\n背景。前者影响装备\n和好感，后者影响\n资金、物资和属性。\n\n按 U 看主线目标和\n领取奖励。可先找\n商贩采买或招兵，\n也可按M去证交所。",
        "默认快捷键\nU 战团与任务\nJ 城镇与地产\nV 舰队与船坞\nG 实时航海图\nM 证券与商贸\nH 非凡与素养\nX 施放主能力\nShift+X 第二能力\nZ 陆军战术\nO 近岛地产公海图\n改键请看控制设置。",
        "陆战指挥\n按 Z 打开战术菜单\n用数字 1 至 4 选组。\n跟随、坚守、冲锋、\n移动至准星、自由\n攻击、停止攻击、\n保护队长、撤退及\n指挥与阵型可另行\n绑定快捷键。\n海难时在 U 或 V 找\n应急救援返回港口。",
        "二 造第一艘船\n按 V 进入海上船坞\n造船。先核对图纸、\n船型、物资和银币。\n在深水处留出船身\n和转向的空间。\n船坞里按 R 旋转，\nTab 切换战略图。\n下水后进舰船管理\n安排船员和补给。",
        "掌舵与风向\n右键船舵掌舵，潜行\n右键进入管理。\nW 加档，S 减档。\n由低至高为倒帆、\n收帆、半帆、巡航、\n满帆。留意风向，\n逆风慢时改走斜线。\nA 左舵，D 右舵，\n各三档，C 回正。\n空格落锚，加档起锚。",
        "驾驶视角\nTab 或 F5 切视角\nR 复位镜头\nN 或 H 收展地图\n加减键调整地图\nV 或 Esc 退出\n\n驾驶时 Q 左舷齐射\nE 右舷齐射\n数字 1 至 5 选弹。\n单炮操作时空格\n开火，注意区别。",
        "炮战与阵型\nV 进舰队战略指挥\n可选纵列、横列、\n楔形、护航环或\n双纵列。给各舰配\n舰长或舵手再下令。\n主力沿敌阵平行驶过\n让炮手看清整侧目标\n再齐射。检查弹药、\n装填和自动开火。",
        "快船切入\n趁敌方转舵时抢风，\n从舰尾绕入或横穿\n舰首，避开侧舷炮。\n靠帮后掌舵按 Y\n发起接舷。沿跳板\n登舰，清空守军后\n敌舰会沉没。\n注意海面的战利品箱。",
        "损管与撤退\n船体受损先拉开距离\n检查火势和进水。\n备好维修物资，海上\n抢修上限为七成。\n到非敌对港口船坞\n检查大修费用，可将\n船体修至满耐久。\n\n出航前检查船员、\n弹药及维修库存。",
        "三 港口生意\n在酒馆找掌柜招人，\n到船坞造船和修船，\n银行合设证券交易。\n按 M 切港口现货，\n靠港装卸，核对数量\n和本港报价。先比较\n异港售价再决定航线\n并预留返航资金。",
        "股票市场\n股票和期货开市时间\n06:00 至 17:30。\n夜间休市。今日新买\n股票按 T+1 锁仓，\n下一交易日才可卖。\n看可卖数再下单。\n融券需五成保证金，\n价格上涨会增加空头\n亏损，有强平风险。",
        "商品期货\n一手对应十箱，开仓\n要备约三成三保证金\n可做多或做空。维持\n保证金低于百分之\n十四会触发强平。\n\n查看电报账本，留意\n战争和港口消息。\n夜间积压的电报在\n次日开盘集中更新。",
        "四 战团与军官\n右键募兵官或酒馆\n掌柜招人。按 U 看\n队员状态和成长。\nV 选船查看船员，\n可一键最优配置。\n舰长或舵手负责航行\n炮手负责齐射。检查\n军官对航速、转向、\n装填和维修的加成。",
        "四维与配方\n按 H 用经验提升\n统御、航海、体魄、\n经略。提升统御可\n扩大舰队规模。\n在天驱商店或游历\n非凡者处购秘方，\n击败相应途径的\n非凡者也可能掉落。\n核对途径及配方阶数\n再准备晋升。",
        "启灵与施法\n生存需对应一阶配方\n在 H 选定唯一途径。\n晋升前按提示备齐\n本阶配方、灵材及\n经验。创造可直接\n启灵与晋升。\nX 主能力，二阶起\nShift+X 第二能力。\n注意灵力和冷却，\n过载会引发黑暗。",
        "海洋秘技与法宝\n按 H 点选海上技能。\n一阶顺风鼓帆提速，\n净火排漏灭火排水，\n船体另行抢修。\n二阶旋涡滞舰减速\n并损帆。三阶海天\n雷暴打击敌舰海怪。\n手持法宝右键使用，\n留意物品冷却。",
        "五 港口治安\n公共建筑可以进入。\n仓库公物勿随意翻动\n商铺与民宅看产权。\n闯入他人私宅遭目击\n请立即离开，滞留\n可能招致通缉。\n黑湾无警卫和监狱，\n目击的海盗可能\n直接对你动武。",
        "保释与房产\n治安案入狱后按 J\n缴银保释或等刑满。\n杀人重罪不得保释。\n\n进入港市后按 J 看\n本港私宅、商铺及\n价格。购买商铺后\n可调整经营定位，\n每日结算后在地产\n面板领取商铺收益。",
        "六 建城与攻岛\n按 G 找边缘无人岛\n设航点。到岛按 J\n进入自立领地，购地\n建城，逐级发展。\n\n攻城前看外交关系，\n准备舰队和登陆兵。\n先压制守舰及岸炮，\n再登陆，按攻城面板\n的目标夺取港市。",
        "政局变化\n失去本都后留意迁都\n消息。失去全部领土\n会进入流亡。流亡军\n可夺回领土，五日未\n收复则政府解散，\n进入灭国状态。\n留意复国起义和电报\n再看海图核对归属。\n换旗后重新检查敌我\n关系再进港。",
        "地牢与比武\n探索岛屿时留意地牢\n入口与无人岛试炼\n秘境。入内前补给，\n记好回船路线。\n\n比武大会在城邦港口\n报名，先查看本届\n开放情况及报名费，\n按赛程参赛。出战前\n检查装备和生命。",
        "附录 角色成长\n统御每级增加四名\n兵员上限。航海三级\n水肺、五级避礁、\n六级提升游速。体魄\n增加生命、移速和伤害\n经略提高物资售卖\n和委托收益。\n游历者可赠礼结交，\n好感达六十时降低\n招募声望门槛。",
        "晋升备忘\n秘方到手后右键研读\n再检查已掌握的\n途径和位阶。\n在 H 面板查看\n对应的灵材、银币\n以及经验等级要求。\n\n带队的非凡者也需\n相应秘方、材料和\n灵性才可晋升。",
        "港市探险\n矿洞和遗迹分布在\n部分城邦，留意地面\n入口。海洋试炼和\n无人岛试炼在外海。\n\n找城邦比武大会看榜\n报名费五十银，每港\n每届可参加一次。\n先结束切磋再报名，\n弃权可取回自备武器。",
        "战时外交\n在外交面板查敌对\n关系。赔款停战后再\n尝试靠港。自由中立\n船长可受雇助战，\n已有契约先等到期。\n\n天驱舰驾驶界面可用\nF 和 T 发动舰技。\n接舷后视角退出，\n留意敌方登船兵。",
        "七 起步的一天\n选好出身后打开任务页。\n先做一件主线目标，\n办完要回来领赏。\n如果缺盘缠，翻港口\n委托挑顺路的。\n去船坞开建造菜单\n就能取得首张图纸。\n还没造好船时，右键\n商船甲板上的船长，\n看价钱和目的地。",
        "上船以前\n先记下海图上的港口\n和回程方向。\n配好掌舵的人、\n炮手、弹药和口粮。\n\n买直达票只送乘客。\n旅途时间照样流逝，\n货物等商船靠泊\n才会正常结算。\n触礁后先检查进水。",
        "岸上的练习场\n夜间可沿码头\n找溺尸练手。\n想和守军清地牢，\n在港口委托选\n官方清剿队。\n守怪旁边才有宝箱，\n箱里物品会整批刷新。\n临行前把余钱存银行，\n随身银币阵亡扣两成。\n想试招也可以切磋。",
        "关于与支持\n\n感谢游玩海权风云，\n欢迎前往爱发电支持\n作者持续更新优化：\n\nafdian.com\n/a/zjuiyxy\n\n祝你顺风扬帆，\n纵横十海风云！"
    );

    static ItemStack book() {
        var stack = new ItemStack(Items.WRITTEN_BOOK);
        var pages = PAGES.stream().map(s -> Filterable.<Component>passThrough(Component.literal(s))).toList();
        stack.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(
            Filterable.passThrough("海权风云航海手册"), "海权风云港务局", 0, pages, true));
        return stack;
    }

    static boolean give(ServerPlayer player, boolean replacement) {
        var data = Campaign.get(player.serverLevel());
        var hero = data.hero(player.getUUID());
        if (!replacement && hero.getBoolean(ISSUED)) return false;
        var stack = book();
        var inventory = player.getInventory();
        // Creative Inventory.add can discard overflow and report success.
        if (inventory.getFreeSlot() < 0 || !inventory.add(stack)) {
            var dropped = player.drop(stack, false);
            if (dropped == null) return false;
            dropped.setTarget(player.getUUID());
            Campaign.msg(player, "背包已满，海权风云航海手册已放在脚边。");
        }
        hero.putBoolean(ISSUED, true);
        data.setDirty();
        return true;
    }
}
