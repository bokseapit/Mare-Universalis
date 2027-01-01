package cn.archipelago;
import cn.archipelago.IslandLayout.HarborStyle;
import net.minecraft.nbt.CompoundTag;
import java.util.*;

final class Troops {
    // Two common ranks followed by defence, assault and marksman branches.
    static final String[][] TREE={
        {"瓦伦水手","瓦伦民兵","弯刀兵","海军剑士","王家禁卫","金狮近卫","水兵","海军陆战兵","登舰突击手","王家海卫","海军射手","海军火枪兵","王家火枪卫","王家海防射手"},
        {"诺斯征召兵","北境民兵","盾斧兵","重盾卫士","铁壁卫队","王室近卫","战斧兵","狂战士","血誓勇士","北境勇士","诺斯射手","边军射手","诺斯火枪兵","王庭射卫"},
        {"商队学徒","佣兵","商队护卫","行会卫兵","金衡护卫","金衡禁卫","雇佣剑士","自由剑客","佣兵队长","执剑官","护航射手","海商火枪兵","行会精锐射手","自由港射卫"},
        {"大宁乡勇","大宁团练","刀盾手","藤牌兵","戚家刀盾卫","金甲御林卫","长枪手","长枪卫","虎贲枪卫","龙骧禁卫","神机营火铳兵","神机营鸟铳手","神机营铳卫","神机营精锐"},
        {"沙海部民","沙漠卫兵","弯刀手","沙漠剑士","月刃卫队","苏丹禁卫","沙海斥候","沙漠猎手","风沙游侠","金隼猎卫","沙海射手","萨法尔火枪兵","绿洲卫队射手","苏丹射卫"},
        {"南洋岛民","部族战士","藤盾兵","部族守卫","图腾勇士","海灵守护者","鱼叉手","猎鲨勇士","深海猎手","海神卫士","林中射手","南洋散兵","海岸射手","同盟射卫"},
        {"流浪水手","海盗喽啰","甲板卫兵","海盗刀手","船长卫士","黑湾禁卫","劫掠者","登船暴徒","血鲨突击手","黑湾船长","甲板射手","黑湾火枪兵","私掠火枪手","黑湾精锐射手"},
        {"莱茵劳工","工厂民兵","战锤兵","重型工兵","铁甲卫队","熔炉禁卫","工兵","破阵兵","碎甲锤兵","钢铁先锋","莱茵火枪兵","莱茵转轮铳兵","莱茵重火器兵","莱茵重火器卫"},
        {"修会侍从","天驱学徒","神殿守卫","圣堂盾卫","祭司护卫","修会骑士","巡礼者","秘仪学者","天驱司铎","圣殿执事","修会射手","天驱射手","天驱守备射手","修会精锐射手"},
        {"泽兰农兵","城镇民兵","剑盾兵","领地卫士","联省骑士","公爵近卫","长矛兵","方阵枪兵","钢铁方阵","公爵枪卫","堤防射手","泽兰火枪兵","联省射手","公爵火枪卫"}
    };
    static final String[] ORDERS={"follow","hold","charge","move","free","peace","guard","retreat"};
    static final String[] HELP={"随行军方向保持队形","守阵 · 远程原地射击","追敌 · 离阵超36格归队","准星定点 · 抵达坚守","扩大警戒 · 搜索视野内敌军","停火 · 跟随队长","环护队长 · 优先拦截","后撤12格 · 停火"};
    static final String[] LABELS={"跟随","坚守","冲锋","移动","自由攻击","停战","保护","撤退"};
    static final String[] SHAPES={"横排","纵队","盾墙","楔形","环形"};
    static final String[] TRAITS={"强壮","敏捷","神射","忠诚","勇敢","坚韧"};
    static final int[] COST={0,15,35,80,155,310,560};
    static String title(HarborStyle style,int tier,int branch){
        return TREE[style.ordinal()][tier<=2?tier-1:2+Math.max(0,branch)*4+tier-3];
    }
    static int need(int tier){return 60*tier;}
    static int promotionCost(int tier){return 18*tier;}
    static int wage(int tier){return 2*tier;}
    static int recruitCost(HarborStyle style,int tier){
        int cost=COST[tier];
        return switch(style){
            case CORSAIR -> cost*4/5;
            case NEUTRAL -> cost*5/4;
            default -> cost;
        };
    }
    static int rank(int tier){return tier<3?1:tier<5?2:tier==5?3:4;}
    static HarborStyle style(CompoundTag s){return HarborStyle.CODEC.byName(s.getString("culture"),HarborStyle.SOUTHERN);}
    static String title(CompoundTag s){return title(style(s),s.getInt("tier"),s.getInt("line"));}
    static CompoundTag create(HarborStyle style,int tier,int line,long id){
        CompoundTag s=new CompoundTag();
        s.putLong("id",id);s.putString("culture",style.getSerializedName());
        s.putString("name",Folk.identity(style,id));s.putInt("age",18+Math.floorMod(id/31,22));
        s.putInt("trait",Math.floorMod(id/17,TRAITS.length));
        s.putInt("tier",tier);s.putInt("line",line);s.putInt("hp",100);s.putInt("loyalty",75);
        return s;
    }
    static boolean upgrade(CompoundTag s,int line){
        int t=s.getInt("tier");
        if(t>=6 || s.getInt("xp")<need(t) || line<0 || line>2 || t>2 && line!=s.getInt("line"))return false;
        s.putInt("xp",s.getInt("xp")-need(t));s.putInt("tier",t+1);
        if(t==2)s.putInt("line",line);
        return true;
    }
    static int[] offset(int formation,int i,int n){
        int width=Math.max(1,(int)Math.ceil(Math.sqrt(n*2.0)));
        int row=i/width,col=i%width;
        int lateral=col*2-Math.min(width,n-row*width)+1;
        return switch(formation){
            case 1->new int[]{(i/11)*2-(n-1)/11,2*(i%11)+3};
            case 2->new int[]{lateral,-4+row*2};
            case 3->new int[]{lateral,3+Math.abs(lateral)+row*3};
            case 4->new int[]{(int)Math.round(Math.sin(2*Math.PI*i/n)*Math.max(4,n*.42)),
                (int)Math.round(Math.cos(2*Math.PI*i/n)*Math.max(4,n*.42))};
            default->new int[]{lateral,3+row*2};
        };
    }
}
