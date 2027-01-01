package cn.archipelago;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import static net.minecraft.world.level.block.Blocks.*;
import static net.minecraft.core.Direction.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import cn.archipelago.IslandLayout.HarborStyle;
import net.neoforged.neoforge.registries.DeferredBlock;

// +Z aft, X athwartships. Y=-1 is the dry sole, just above the sea.
final class Armada {
    enum ShipClass {
        SMALL("轻型快艇"), MEDIUM("中型护航舰"), CRUISER("主力巡洋舰"), FLAGSHIP("主力旗舰");
        final String title;
        ShipClass(String title){this.title=title;}
    }
    record Plan(HarborStyle style,String nation,String name,int length,int beam,int pairs,ShipClass shipClass){
        Plan(HarborStyle style,String nation,String name,int length,int beam,int pairs,boolean flagship){
            this(style,nation,name,length,beam,pairs,flagship?ShipClass.FLAGSHIP:ShipClass.CRUISER);
        }
        boolean flagship(){return shipClass==ShipClass.FLAGSHIP;}
    }
    static final Plan[] LIST={
        new Plan(SAKURA,"大宁","镇潮福船",47,13,11,false),new Plan(SAKURA,"大宁","镇海楼船",75,21,18,true),
        new Plan(SOUTHERN,"莱万特","瓦伦护卫舰",43,13,9,false),new Plan(SOUTHERN,"莱万特","圣马可号",75,19,17,true),
        new Plan(NORTHERN,"诺斯","北海长船",39,11,7,false),new Plan(NORTHERN,"诺斯","北海长龙号",67,17,14,true),
        new Plan(SAFFRON,"萨法尔","巴尔卡快船",41,11,7,false),new Plan(SAFFRON,"萨法尔","苏丹大帆船",69,17,12,true),
        new Plan(LAGOON,"南洋","南洋双体战舟",37,15,5,false),new Plan(LAGOON,"南洋","大酋长双体舟",65,25,10,true),
        new Plan(FOUNDRY,"莱茵","铁炉蒸汽巡洋舰",45,15,9,false),new Plan(FOUNDRY,"莱茵","莱茵铁甲舰",77,23,16,true),
        new Plan(WINDMILL,"泽兰","联省盖伦舰",45,13,11,false),new Plan(WINDMILL,"泽兰","七省号",81,21,22,true),
        new Plan(NEUTRAL,"自由港","武装商船",43,13,6,false),new Plan(NEUTRAL,"自由港","远洋大商船",73,21,11,true),
        new Plan(CORSAIR,"黑湾","黑湾武装快船",37,11,8,false),new Plan(CORSAIR,"黑湾","复仇女王号",65,17,14,true),
        new Plan(ASTRAL,"天驱","天驱哨船",39,11,6,false),new Plan(ASTRAL,"天驱","观星轻巡舰",53,13,10,true),
        new Plan(SAKURA,"大宁","巡潮哨艇",25,9,3,ShipClass.SMALL),
        new Plan(SAKURA,"大宁","明州巡海船",35,11,5,ShipClass.MEDIUM),
        new Plan(SOUTHERN,"莱万特","赤帆联络艇",25,9,3,ShipClass.SMALL),
        new Plan(SOUTHERN,"莱万特","海风护航舰",35,11,5,ShipClass.MEDIUM),
        new Plan(NORTHERN,"诺斯","峡湾盾艇",23,7,2,ShipClass.SMALL),
        new Plan(NORTHERN,"诺斯","北海护卫长船",33,9,4,ShipClass.MEDIUM),
        new Plan(SAFFRON,"萨法尔","香路三角帆艇",25,7,3,ShipClass.SMALL),
        new Plan(SAFFRON,"萨法尔","琥珀炮舰",35,11,5,ShipClass.MEDIUM),
        new Plan(LAGOON,"南洋","近海双舟",25,11,3,ShipClass.SMALL),
        new Plan(LAGOON,"南洋","椰林双体护船",35,13,4,ShipClass.MEDIUM),
        new Plan(FOUNDRY,"莱茵","蒸汽快艇",27,9,4,ShipClass.SMALL),
        new Plan(FOUNDRY,"莱茵","重炮炮艇",37,13,6,ShipClass.MEDIUM),
        new Plan(WINDMILL,"泽兰","浅滩巡艇",25,9,3,ShipClass.SMALL),
        new Plan(WINDMILL,"泽兰","低地护航舰",35,11,5,ShipClass.MEDIUM),
        new Plan(NEUTRAL,"自由港","信风快邮艇",27,9,2,ShipClass.SMALL),
        new Plan(NEUTRAL,"自由港","银帆武装商船",37,13,4,ShipClass.MEDIUM),
        new Plan(CORSAIR,"黑湾","轻帆私掠艇",25,9,4,ShipClass.SMALL),
        new Plan(CORSAIR,"黑湾","双桅私掠船",35,11,6,ShipClass.MEDIUM),
        new Plan(ASTRAL,"天驱","测绘哨艇",25,9,3,ShipClass.SMALL),
        new Plan(ASTRAL,"天驱","海图巡航舰",35,11,5,ShipClass.MEDIUM)
    };
    static Plan[] plans(){return LIST;}
    private static final Plan STARCREST=new Plan(NEUTRAL,"主线快船","北辰号",35,11,7,ShipClass.MEDIUM);
    static Plan plan(int type){
        if(type==ShipBlueprints.STARCREST_TYPE)return STARCREST;
        return type>=6 && type<6+LIST.length?LIST[type-6]:null;
    }
    static int type(HarborStyle style,ShipClass shipClass){
        for(int i=0;i<LIST.length;i++)if(LIST[i].style()==style && LIST[i].shipClass()==shipClass)return 6+i;
        return -1;
    }
    final Slipway yard;
    final Plan plan;
    final HarborStyle style;
    final boolean royal,twin;
    final int r,m,deck,pairs,gate,bridge;
    final Map<BlockPos,BlockState> cells;
    final Block timber,trim,stripe,canvas,accent,boards,glass;
    private final List<BlockPos> lanternSites=new ArrayList<>();
    static final int[] BOTH={-1,1};
    Armada(Slipway yard,int battery){
        this.yard=yard;plan=yard.plan;style=plan.style();royal=plan.flagship();twin=style==LAGOON;
        r=yard.width/2;m=yard.mid;cells=yard.cells;
        pairs=battery==1?0:plan.pairs()+(battery==2?2:0);
        deck=compact()||twin||!royal&&(style==NORTHERN||style==CORSAIR||style==SAFFRON)?3:7;
        gate=style==SAKURA&&royal?m-21:royal?m-16:m-10;
        bridge=gate-3;
        Block[] p=switch(style){
            case SAKURA -> palette(SPRUCE_PLANKS,DARK_OAK_PLANKS,MANGROVE_PLANKS,ORANGE_WOOL,RED_WOOL,BIRCH_PLANKS,YELLOW_STAINED_GLASS);
            case SOUTHERN -> palette(DARK_OAK_PLANKS,STRIPPED_OAK_LOG,RED_TERRACOTTA,RED_WOOL,YELLOW_WOOL,OAK_PLANKS,RED_STAINED_GLASS);
            case NORTHERN -> palette(SPRUCE_PLANKS,POLISHED_BLACKSTONE,POLISHED_ANDESITE,LIGHT_GRAY_WOOL,BLUE_WOOL,SPRUCE_PLANKS,CYAN_STAINED_GLASS);
            case SAFFRON -> palette(ACACIA_PLANKS,DARK_OAK_PLANKS,CUT_SANDSTONE,WHITE_WOOL,ORANGE_WOOL,BIRCH_PLANKS,YELLOW_STAINED_GLASS);
            case LAGOON -> palette(JUNGLE_PLANKS,STRIPPED_BAMBOO_BLOCK,BAMBOO_MOSAIC,LIME_WOOL,YELLOW_WOOL,BAMBOO_PLANKS,CYAN_STAINED_GLASS);
            case FOUNDRY -> palette(POLISHED_ANDESITE,POLISHED_BLACKSTONE,WAXED_CUT_COPPER,GRAY_WOOL,ORANGE_WOOL,SPRUCE_PLANKS,YELLOW_STAINED_GLASS);
            case WINDMILL -> palette(DARK_OAK_PLANKS,POLISHED_BLACKSTONE,BIRCH_PLANKS,WHITE_WOOL,LIGHT_BLUE_WOOL,OAK_PLANKS,WHITE_STAINED_GLASS);
            case NEUTRAL -> palette(OAK_PLANKS,SPRUCE_PLANKS,STRIPPED_OAK_LOG,WHITE_WOOL,GREEN_WOOL,BIRCH_PLANKS,YELLOW_STAINED_GLASS);
            case CORSAIR -> palette(DARK_OAK_PLANKS,POLISHED_BLACKSTONE,POLISHED_BLACKSTONE_BRICKS,BLACK_WOOL,RED_WOOL,DARK_OAK_PLANKS,RED_STAINED_GLASS);
            default -> palette(WARPED_PLANKS,POLISHED_BLACKSTONE,BLUE_TERRACOTTA,BLUE_WOOL,YELLOW_WOOL,WARPED_PLANKS,CYAN_STAINED_GLASS);
        };
        timber=p[0];trim=p[1];stripe=p[2];canvas=p[3];accent=p[4];boards=p[5];glass=p[6];
    }
    private boolean compact(){return plan.shipClass()==ShipClass.SMALL || plan.shipClass()==ShipClass.MEDIUM;}
    static Block[] palette(Block... v){return v;}
    Direction side(int x){return x<0?WEST:EAST;}
    void b(int x,int y,int z,Block block){yard.put(x,y,z,block);}
    void f(int x,int y,int z,Block block,Direction dir){
        cells.put(new BlockPos(x,y,z),block.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,dir));
    }
    void fit(int x,int y,int z,DeferredBlock<?> block,Direction dir){f(x,y,z,block.get(),dir);}
    void clear(int x,int y,int z){cells.remove(new BlockPos(x,y,z));}
    boolean empty(int x,int y,int z){return !cells.containsKey(new BlockPos(x,y,z));}
    void post(int x,int lo,int hi,int z,Block block){for(int y=lo;y<=hi;y++)b(x,y,z,block);}
    void floor(int w,int y,int a,int end,Block material){
        for(int x=-w;x<=w;x++)for(int z=a;z<=end;z++)b(x,y,z,material);
    }
    int beam(int z){
        double fore=(z+m)/(double)(2*m),aft=1-fore;
        double stem=switch(style){
            case NORTHERN,SAFFRON,CORSAIR->.32; case SAKURA->.23;case FOUNDRY,NEUTRAL->.15;default->.25;};
        double stern=switch(style){
            case NORTHERN->.1;case CORSAIR,SAFFRON->.38;case FOUNDRY,SAKURA->.85;default->.62;};
        double w=fore<stem?Math.sin(fore/stem*Math.PI/2):aft<.24?1-(1-stern)*Math.pow(1-aft/.24,2):1;
        return Math.max(0,(int)Math.round(r*w));
    }
    int bulge(int y){
        if(y<0)return y==-1?1:2;
        if(style==NEUTRAL&&y>4||style==WINDMILL&&y>=7)return 1;
        return 0;
    }
    private int hullDepth(int z){
        int nose=z+m,tail=m-z;
        return Math.min(royal?5:4,2+Math.min(nose,tail));
    }
    private int hullWidth(int z,int y){
        if(z<-m || z>m)return -1;
        int d=hullDepth(z);
        if(y<-d || y>deck)return -1;
        int outer=beam(z);
        return y<-1?(int)Math.round(Math.max(0,outer-1)*(y+d)/(double)(d-1)):Math.max(0,outer-bulge(y));
    }
    void hull(){
        for(int z=-m;z<=m;z++){
            int outer=beam(z),nose=z+m,tail=m-z;
            int shear=Math.max(0,Math.max((9-nose)/2,(7-tail)/2));
            if(style==NORTHERN)shear+=Math.max(0,4-Math.min(nose,tail));
            int depth=hullDepth(z);
            for(int y=-depth;y<=deck;y++){
                int w=hullWidth(z,y);
                int prevW=hullWidth(z-1,y),nextW=hullWidth(z+1,y),aboveW=hullWidth(z,y+1);
                int minAdj=Math.min(prevW<0?0:prevW,nextW<0?0:nextW);
                if(y>=1 && y<deck && aboveW>=0)minAdj=Math.min(minAdj,aboveW);
                boolean full=y==-1||y==3||y==deck||nose<2||tail==0||w<=1;
                int inner=full?0:Math.max(0,Math.min(y<=0?Math.max(0,w-2):w,minAdj));
                for(int x=-w;x<=w;x++){
                    int abs=Math.abs(x);if(abs<inner&&!(x==0&&y<0))continue;
                    Block block=y==-depth?Rig.KEEL.get():y<0?trim:timber;
                    if(full&&abs<w)block=abs==0||z%8==0?(style==CORSAIR?STRIPPED_DARK_OAK_LOG:STRIPPED_SPRUCE_LOG):boards;
                    if(abs==w&&y>=0){
                        if(y==0||y==deck||y==3)block=trim;
                        else if(y==2||y==6)block=stripe;
                        if(y==1&&z%4==0&&nose>6&&tail>2)block=glass;
                        if(style==ASTRAL && y>=4 && y<=6 && nose>6 && tail>6){
                            int arm=Math.abs(Math.floorMod(z+4,9)-4);
                            int rise=Math.abs(y-5);
                            if(arm==0 && rise==0)block=SEA_LANTERN;
                            else if(arm+rise==1)block=AMETHYST_BLOCK;
                            else if(arm==2 && rise==0)block=LAPIS_BLOCK;
                            else if(arm+rise==3)block=CRYING_OBSIDIAN;
                        }
                        if(style==CORSAIR&&Math.floorMod(z*7+y,11)<2)block=z%2==0?STRIPPED_DARK_OAK_LOG:POLISHED_BLACKSTONE_BRICKS;
                    }
                    b(x,y,z,block);
                }
            }
            int w=Math.max(0,outer-bulge(deck));
            int prevDeckW=z>-m?Math.max(0,beam(z-1)-bulge(deck)):0;
            int nextDeckW=z<m?Math.max(0,beam(z+1)-bulge(deck)):0;
            int bulwarkInner=Math.min(w,Math.min(prevDeckW,nextDeckW));
            for(int sign:BOTH){
                for(int k=bulwarkInner;k<=w;k++){
                    int bx=sign*k;
                    post(bx,deck+1,deck+shear+1,z,shear>0?timber:stripe);
                    if(k==w){
                        if(shear>0||z%6==0)b(bx,deck+2+shear,z,z%4==0?WAXED_CUT_COPPER:DARK_OAK_SLAB);
                        else b(bx,deck+2,z,SPRUCE_SLAB);
                    }else{
                        b(bx,deck+2+shear,z,SPRUCE_SLAB);
                    }
                }
                int x=sign*w;
                // Stepped bow/stern sheer bevels smooth hull transitions without blocking broadsides
                if(nose>=1 && nose<=5 && w>0 && w<r){
                    cells.put(new BlockPos(x,deck+shear+2,z),SPRUCE_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING,sign>0?WEST:EAST));
                }
                if(Math.abs(z)<m-5&&z%6==0){
                    post(sign*(outer-1),0,2,z,STRIPPED_SPRUCE_LOG);
                    b(sign*outer,2,z,WAXED_CUT_COPPER);
                }
                if(style==NORTHERN&&z%2==0)fit(x,deck+1,z,Rig.SHIELD,side(x));
                if(nose==4)fit(x,deck+1,z,style==SAKURA?Rig.EYE:Rig.SHIELD,side(x));
                if(nose==7){int aw=Math.max(0,outer-bulge(deck-2));fit(sign*(aw+1),deck-2,z,Rig.ANCHOR,side(x));}
            }
            if(tail==0||nose==0)for(int x=-w;x<=w;x++)post(x,deck+1,deck+1+shear,z,trim);
            // Tapered stem post profile at bow nose
            if(nose==1){
                cells.put(new BlockPos(0,deck+shear+2,z),DARK_OAK_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING,SOUTH));
            }
        }
    }
    // A central cross deck spans open water between two independently keeled canoes.
    void catamaran(){
        int a=royal?3:2;
        for(int z=-m;z<=m;z++){
            int end=m-Math.abs(z),w=Math.min(a,(end+1)/2);
            for(int sign:BOTH){
                int cx=sign*(r-a);
                b(cx,-3,z,Rig.KEEL.get());
                for(int x=-w;x<=w;x++){
                    if(Math.abs(x)<2)b(cx+x,-2,z,trim);
                    b(cx+x,-1,z,boards);
                    if(Math.abs(x)==w||end==0)post(cx+x,0,2,z,timber);
                    b(cx+x,3,z,stripe);
                }
                int x=cx+sign*w;
                post(x,4,4+Math.max(0,4-end),z,end<4?trim:JUNGLE_FENCE);
                if(end==3)fit(x,5,z,Rig.SHIELD,side(sign));
                if(end>5&&end%5==0){
                    fit(cx,0,z,Rig.CHEST,NORTH);
                    lightAt(cx,2,z);
                }
            }
            if(end>=5){
                for(int x=a-r;x<=r-a;x++){
                    b(x,3,z,z%5==0?trim:boards);
                    if(z%5==0)b(x,2,z,trim);
                }
            }
        }
    }
    void build(){
        if(plan==STARCREST){
            buildStarcrest();
            return;
        }
        if(twin)catamaran();else hull();
        if(style==CORSAIR){
            for(int sign:BOTH){
                int x=sign*(beam(-m+5)-1);
                b(x,deck+1,-m+5,RED_STAINED_GLASS);
                yard.lantern(x,deck+2,-m+5,LANTERN,false);
                b(sign*beam(3),1,3,BLACK_STAINED_GLASS);
            }
        }
        if(compact()){
            buildCompact();
            return;
        }
        if(!twin)below();
        if(style==SAKURA)dalan();else castle();
        forecastle();topsides();battery();rigging();
        if(style==SAKURA)finishDalan();
        if(!twin){
            // Offset lower (-1->3) and upper (3->7) flights across port/starboard so they never stack or crush headroom.
            int aft=Math.min(m/2-2,bridge-2);
            int foreZ=-m/2+3;
            stairs(-2,-1,foreZ,1);
            stairs(2,-1,aft-1,-1);
            if(deck>=7){
                stairs(2,3,foreZ,1);
                stairs(-2,3,aft-1,-1);
            }
            // Guarantee clear headroom above forecastle stairways after topsides/rigging
            int n=-m,len=royal?10:7;
            for(int sign:BOTH){
                yard.reserveLanding(sign,deck,n+len+4);
                for(int i=0;i<=4;i++){
                    int zz=n+len+4-i,baseY=deck+Math.min(3,i);
                    for(int h=1;h<=3;h++)clear(sign,baseY+h,zz);
                }
            }
        }else for(int sign:BOTH)stairs(sign*(r-(royal?3:2)),-1,-6,1);
        b(0,deck+1,bridge,Rig.HELM.get());
        for(int x=-1;x<=1;x++)for(int y=1;y<=3;y++)if(x!=0||y!=1)clear(x,deck+y,bridge);
        yard.finishStructure();
        furnish();
        for(int sign:BOTH)for(int offset=0;offset<=m/2;offset++){
            int aft=m/5+offset,fore=m/5-offset;
            if(boardingLadder(sign,aft) || offset>0 && boardingLadder(sign,fore))break;
        }
    }
    private static int starBeam(int z){
        if(z<=-17)return 0;
        if(z<=-15)return 1;
        if(z<=-13)return 2;
        if(z<=-11)return 3;
        if(z<=-9)return 4;
        if(z<=8)return 5;
        if(z<=13)return 4;
        return 3;
    }

    private void oakBeam(int x,int y,int z,Block log,Axis axis){
        cells.put(new BlockPos(x,y,z),log.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis));
    }

    private void darkStair(int x,int y,int z,Direction facing,Half half){
        cells.put(new BlockPos(x,y,z),DARK_OAK_STAIRS.defaultBlockState()
            .setValue(StairBlock.FACING,facing).setValue(StairBlock.HALF,half));
    }

    private void buildStarcrest(){
        // 1. Classic 35x11 Clipper-Frigate Hull: smooth curved entry, ochre/birch gunport strake, copper moldings & dark-oak wales
        for(int z=-m;z<=16;z++){
            int w=starBeam(z);
            if(z>=-14 && z<=13)b(0,-4,z,Rig.KEEL.get());
            else if(z>=-16 && z<=15)b(0,-3,z,POLISHED_BLACKSTONE);
            for(int y=-3;y<=deck;y++){
                int span=Math.max(0,w-(y==-3?2:y==-2?1:0));
                boolean fullFloor=y==-1 || y==deck || z<=-16 || z==16;
                for(int x=-span;x<=span;x++){
                    boolean edge=Math.abs(x)==span;
                    if(!edge && !fullFloor && !(y<-1 && x==0))continue;
                    if(y==deck){
                        if(edge)spar(x,y,z,Axis.Z);
                        else if(x==0)oakBeam(0,y,z,STRIPPED_SPRUCE_LOG,Axis.Z);
                        else b(x,y,z,Math.abs(x)==span-1?SPRUCE_PLANKS:OAK_PLANKS);
                    }else if(y==-1){
                        if(edge)spar(x,y,z,Axis.Z);
                        else if(x==0)oakBeam(0,y,z,STRIPPED_OAK_LOG,Axis.Z);
                        else b(x,y,z,SPRUCE_PLANKS);
                    }else if(edge){
                        if(y<0)b(x,y,z,DARK_OAK_PLANKS);
                        else if(y==0)spar(x,y,z,Axis.Z);
                        else if(y==1){
                            if(z%4==0 && z>=-8 && z<=8 && span>=4)b(x,y,z,YELLOW_STAINED_GLASS);
                            else b(x,y,z,z%2==0?BIRCH_PLANKS:OAK_PLANKS);
                        }else{
                            b(x,y,z,z%4==0?WAXED_CUT_COPPER:DARK_OAK_PLANKS);
                        }
                    }else{
                        b(x,y,z,z==16 && y>=0?DARK_OAK_PLANKS:SPRUCE_PLANKS);
                    }
                }
            }
        }
        post(0,-2,4,-m,STRIPPED_DARK_OAK_LOG);

        // 2. Raised Forecastle (z = -16..-11, floor y=5, fittings y=6) & Sleek Raked Bowsprit
        for(int z=-16;z<=-11;z++){
            int w=starBeam(z);
            for(int x=-w;x<=w;x++){
                boolean edge=Math.abs(x)==w;
                if(edge || z==-11 && Math.abs(x)<=1){
                    b(x,4,z,z==-13 && edge?WAXED_CUT_COPPER:DARK_OAK_PLANKS);
                }
                if(edge)spar(x,5,z,Axis.Z);
                else b(x,5,z,x==0?SPRUCE_PLANKS:OAK_PLANKS);
                if(edge && z>=-15){
                    if(z==-15)darkStair(x,6,z,SOUTH,Half.BOTTOM);
                    else b(x,6,z,z==-13?WAXED_CUT_COPPER:SPRUCE_SLAB);
                }
            }
        }
        for(int sign:BOTH){
            b(sign,4,-11,BARREL);
            b(sign*2,4,-10,DARK_OAK_PLANKS);
            darkStair(sign*2,4,-9,NORTH,Half.BOTTOM);
            darkStair(sign*2,5,-10,NORTH,Half.BOTTOM);
            fit(sign*(starBeam(-13)+1),4,-13,Rig.ANCHOR,side(sign));
        }
        b(0,6,-13,Rig.CAPSTAN.get());
        b(0,6,-11,Rig.BELL.get());
        fit(1,6,-12,Rig.COIL,NORTH);
        bowSprit();

        // 3. 14 Unobstructed Broadside Cannons (7 port + 7 starboard), Waist Bulwarks & Sea Boarding Ladders
        for(int sign:BOTH){
            for(int z=-8;z<=5;z++){
                if(Math.floorMod(z,2)==1){
                    fit(sign*r,4,z,Rig.GUN,side(sign));
                }else{
                    b(sign*r,4,z,z%4==0?WAXED_CUT_COPPER:DARK_OAK_SLAB);
                }
            }
            b(sign*3,4,-8,sign<0?Rig.LOCKER.get():Rig.PATCH.get());
            fit(sign*3,4,-2,Rig.COIL,NORTH);
            // Sea-to-deck climbable ratline boarding ladders at z = 6
            for(int y=-2;y<=3;y++){
                b(sign*r,y,6,DARK_OAK_PLANKS);
                fit(sign*(r+1),y,6,Rig.NET,side(sign));
            }
            clear(sign*r,4,6);
            b(sign*r,4,7,DARK_OAK_SLAB);
        }
        fit(-1,4,2,Rig.WINCH,EAST);

        // 4. Main deck compass
        fit(2,4,3,Rig.COMPASS,NORTH);

        // 5. Aft Captain's Cabin (z = 8..15), Bayed Stained-Glass Stern Gallery & Poop Quarterdeck (y = 7..8)
        for(int z=8;z<=15;z++){
            int cw=starBeam(z);
            for(int x=-cw;x<=cw;x++){
                boolean sideWall=Math.abs(x)==cw;
                if(z==8){
                    if(Math.abs(x)>=2){
                        boolean pillar=Math.abs(x)==cw || Math.abs(x)==2;
                        post(x,4,6,z,pillar?STRIPPED_DARK_OAK_LOG:DARK_OAK_PLANKS);
                        if(!pillar)b(x,5,z,YELLOW_STAINED_GLASS);
                    }else if(Math.abs(x)==1){
                        darkStair(x,6,z,x<0?WEST:EAST,Half.TOP);
                    }
                }else if(z==15){
                    if(sideWall || Math.abs(x)==3){
                        post(x,4,6,z,STRIPPED_DARK_OAK_LOG);
                    }else{
                        b(x,4,z,DARK_OAK_PLANKS);
                        Block pane=x==0 || Math.abs(x)==2?WHITE_STAINED_GLASS:YELLOW_STAINED_GLASS;
                        b(x,5,z,pane);
                        b(x,6,z,pane);
                    }
                }else if(sideWall){
                    if(z%2==1){
                        post(x,4,6,z,STRIPPED_DARK_OAK_LOG);
                    }else{
                        b(x,4,z,DARK_OAK_PLANKS);
                        b(x,5,z,YELLOW_STAINED_GLASS);
                        b(x,6,z,YELLOW_STAINED_GLASS);
                    }
                }
                // Poop Quarterdeck Floor (y=7) & Balustrade (y=8)
                if(sideWall){
                    spar(x,7,z,Axis.Z);
                    b(x,8,z,(z==8 || z==15)?WAXED_CUT_COPPER:SPRUCE_SLAB);
                }else{
                    b(x,7,z,x==0?SPRUCE_PLANKS:OAK_PLANKS);
                }
            }
            if(z>=9 && z<=13){
                for(int sign:BOTH)darkStair(sign*5,4,z,side(-sign),Half.BOTTOM);
            }
        }
        // Twin exterior Quarterdeck stairs (x = +-3, z = 5..8) climbing cleanly to Poop Deck (y=8)
        for(int sign:BOTH){
            int sx=sign*3;
            darkStair(sx,4,5,SOUTH,Half.BOTTOM);
            b(sx,4,6,DARK_OAK_PLANKS);
            darkStair(sx,5,6,SOUTH,Half.BOTTOM);
            post(sx,4,5,7,DARK_OAK_PLANKS);
            darkStair(sx,6,7,SOUTH,Half.BOTTOM);
            clear(sx,8,8);
            yard.lantern(sign*2,6,7,LANTERN,false);
            b(sign*2,5,7,DARK_OAK_FENCE);
        }
        // Overhanging Stern Transom Cornice & Triple Brass Stern Lanterns (z = 16)
        for(int x=-3;x<=3;x++){
            if(x==0)b(0,4,16,GILDED_BLACKSTONE);
            else if(Math.abs(x)==2)b(x,4,16,WAXED_CUT_COPPER);
            else darkStair(x,4,16,NORTH,Half.TOP);
            spar(x,7,16,Axis.X);
            b(x,8,16,Math.abs(x)%2==0?LANTERN:DARK_OAK_FENCE);
        }
        for(int x=-2;x<=2;x++)b(x,8,15,SPRUCE_SLAB);

        // Captain's Cabin Interior (y = 4, z = 9..14)
        for(int z=9;z<=12;z++)for(int x=-1;x<=1;x++)b(x,4,z,x==0?RED_CARPET:BLUE_CARPET);
        b(-3,4,10,BOOKSHELF);b(-3,5,10,BOOKSHELF);
        b(-3,4,11,LECTERN);
        b(-3,4,12,CARTOGRAPHY_TABLE);
        yard.lantern(-3,5,12,LANTERN,false);
        b(3,4,12,BARREL);b(3,5,12,POTTED_FERN);
        fit(0,4,13,Rig.CHART,NORTH);
        fit(-1,4,13,Rig.COMPASS,NORTH);
        fit(1,4,13,Rig.RACK,NORTH);
        yard.lantern(0,6,11,LANTERN,true);

        // 6. Raised helm with an open walkway behind it, clear of both masts.
        b(0,8,10,Rig.HELM.get());
        mast(-10,19,4,1,WHITE_WOOL);
        mast(0,24,5,1,WHITE_WOOL);

        // 7. Interior Companionway Staircase to Furnished Lower Crew Berth Deck (y = 0)
        stairs(-2,-1,-5,1);
        for(int z=-8;z<=10;z++)if(empty(0,0,z))b(0,0,z,RED_CARPET);
        b(3,0,-8,Rig.LOCKER.get());
        b(-3,0,8,Rig.PATCH.get());
        fit(3,0,-1,Rig.RACK,WEST);
        b(2,0,10,CARTOGRAPHY_TABLE);
        b(-2,0,10,CRAFTING_TABLE);
        for(int sign:BOTH){
            b(sign*3,0,7,Rig.BERTH.get());
            b(sign*3,0,9,Rig.BERTH.get());
            b(sign*2,0,12,BARREL);
        }

        yard.finishStructure();

        // Post-finish furnishings (beds, barrels & lower-deck hanging lanterns)
        yard.bed(2,4,10,SOUTH,RED_BED);
        yard.store(-2,4,14,BARREL);
        yard.bed(3,0,-6,NORTH,BLUE_BED);
        yard.bed(3,0,-3,NORTH,WHITE_BED);
        yard.bed(-3,0,1,NORTH,BLUE_BED);
        yard.bed(3,0,1,NORTH,WHITE_BED);
        yard.bed(-3,0,4,NORTH,WHITE_BED);
        yard.bed(3,0,4,NORTH,BLUE_BED);
        yard.store(-3,0,-7,BARREL);
        yard.store(3,0,11,BARREL);
        for(int lz:new int[]{-7,-2,3,8})yard.lantern(0,2,lz,LANTERN,true);
    }

    private void spar(int x,int y,int z,Axis axis){
        cells.put(new BlockPos(x,y,z),STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis));
    }

    private void bowSprit(){
        b(0,5,-m,WAXED_CUT_COPPER);
        fit(0,5,-m-1,Rig.EYE,NORTH);
        for(int z=-m-2;z<=-m;z++)spar(0,6,z,Axis.Z);
        for(int z=-m-4;z<=-m-2;z++)spar(0,7,z,Axis.Z);
        yard.lantern(0,6,-m-3,LANTERN,true);
        for(int sign:BOTH){
            b(sign,5,-15,WAXED_CUT_COPPER);
            for(int z=-17;z<=-16;z++)cells.put(new BlockPos(sign,5,z),
                CHAIN.defaultBlockState().setValue(ChainBlock.AXIS,Axis.Z));
        }
    }
    private void buildCompact(){
        boolean medium=plan.shipClass()==ShipClass.MEDIUM;
        int aft=medium?10:6;
        int shape=switch(style){
            case SAKURA->0;case SAFFRON->2;case LAGOON->3;case NORTHERN->4;default->1;
        };
        for(int sign:BOTH){
            int x=sign*(twin?r-2:r-1);
            for(int z=aft-2;z<=aft+2;z++)b(x,deck+1,z,trim);
            if(medium)for(int z=aft-2;z<=aft+2;z++)post(x,deck+2,deck+3,z,glass);
        }
        if(medium)floor(twin?r-2:r-1,deck+4,aft-2,aft+2,boards);
        b(0,deck+1,aft,Rig.HELM.get());
        b(0,deck+1,-m+5,Rig.CAPSTAN.get());
        b(-1,deck+1,aft+1,Rig.LOCKER.get());
        b(1,deck+1,aft+1,Rig.PATCH.get());
        mast(-m/3,medium?19:15,r-1,shape,canvas);
        if(medium)mast(m/5,15,r-2,shape,canvas);
        if(medium && !twin)stairs(-1,-1,0,1);
        else if(!medium && !twin){
            // 2.3.0 Every SMALL ship has a clear lower-deck companionway ladder hatch down to y=-1!
            int hz=1;
            for(int y=-1;y<=deck;y++){
                b(-2,y,hz,trim);
                cells.put(new BlockPos(-1,y,hz),LADDER.defaultBlockState().setValue(LadderBlock.FACING,EAST));
            }
            if(empty(-1,-1,hz))b(-1,-1,hz,boards);
            if(empty(0,-1,hz))b(0,-1,hz,boards);
            for(int y=0;y<=2;y++)clear(0,y,hz);
            for(int y=deck+1;y<=deck+3;y++){clear(-1,y,hz);clear(0,y,hz);}
            yard.reserveLanding(-1,deck,hz);
            yard.reserveLanding(0,deck,hz);
        }else if(twin){
            // 2.3.0 Compact LAGOON catamarans get climbable hatch ladders into BOTH lower canoe holds!
            int hz=1;
            for(int sign:BOTH){
                int cx=sign*(r-2);
                Direction face=sign>0?WEST:EAST;
                for(int y=0;y<=deck;y++){
                    b(cx+sign,y,hz,trim);
                    cells.put(new BlockPos(cx,y,hz),LADDER.defaultBlockState().setValue(LadderBlock.FACING,face));
                }
                for(int y=deck+1;y<=deck+3;y++){clear(cx,y,hz);clear(cx-sign,y,hz);}
                yard.reserveLanding(cx,deck,hz);
                yard.reserveLanding(cx-sign,deck,hz);
            }
        }
        for(int i=0;i<pairs;i++){
            int z=2*i-pairs+1;
            int w=twin?r:beam(z);
            for(int sign:BOTH)fit(sign*w,deck+1,z,Rig.GUN,side(sign));
        }
        yard.finishStructure();
        for(int sign:BOTH){
            int x=sign*(r-(twin?3:2));
            yard.store(x,deck+1,aft,Rig.BERTH.get());
            if(medium)yard.store(x,deck+1,aft+1,Rig.BERTH.get());
            for(int z=m/4;z<m/2+2;z++){
                if(yard.boardingLadder(sign,twin?r:beam(z),twin?r:beam(z),z,-2,deck,deck+1,trim))break;
            }
        }
    }
    private boolean boardingLadder(int sign,int z){
        if(z<=-m+10 || z>=Math.min(m-6,gate-1))return false;
        int outer=twin?r:beam(z);
        int deckEdge=twin?outer:outer-bulge(deck);
        return yard.boardingLadder(sign,outer,deckEdge,z,-2,deck,deck+1,trim);
    }
    void stairs(int x,int y,int z,int dz){
        yard.reserveLanding(x,y,z-dz);
        // Bottom landing (j=-1): solid floor + 3-block headroom
        if(empty(x,y,z-dz))b(x,y,z-dz,boards);
        for(int h=1;h<=3;h++)clear(x,y+h,z-dz);
        // 4 steps (j=0..3): solid support beneath, 3 full blocks clear overhead (punching deck y+4 cleanly)
        for(int j=0;j<=3;j++){
            int zz=z+j*dz;
            if(j==0 && empty(x,y,zz))b(x,y,zz,boards);
            if(j>0)b(x,y+j,zz,trim);
            f(x,y+j+1,zz,SPRUCE_STAIRS,dz>0?SOUTH:NORTH);
            yard.reserveLanding(x,y+j+1,zz);
            for(int h=2;h<=4;h++)clear(x,y+j+h,zz);
        }
        // Top landing (j=4): solid deck floor + 3-block headroom
        int topZ=z+4*dz;
        yard.reserveLanding(x,y+4,topZ);
        b(x,y+4,topZ,boards);
        for(int h=1;h<=3;h++)clear(x,y+4+h,topZ);
    }
    void stairs5(int x,int y,int z,int dz){
        yard.reserveLanding(x,y,z-dz);
        if(empty(x,y,z-dz))b(x,y,z-dz,boards);
        for(int h=1;h<=3;h++)clear(x,y+h,z-dz);
        for(int j=0;j<=4;j++){
            int zz=z+j*dz;
            if(j==0 && empty(x,y,zz))b(x,y,zz,boards);
            if(j>0)b(x,y+j,zz,trim);
            f(x,y+j+1,zz,SPRUCE_STAIRS,dz>0?SOUTH:NORTH);
            for(int h=2;h<=4;h++)clear(x,y+j+h,zz);
        }
        int topZ=z+5*dz;
        yard.reserveLanding(x,y+5,topZ);
        b(x,y+5,topZ,boards);
        for(int h=1;h<=3;h++)clear(x,y+5+h,topZ);
    }
    private void lightAt(int x,int y,int z){
        lanternSites.add(new BlockPos(x,y,z));
    }
    private void furnish(){
        Block lamp=style==ASTRAL?SOUL_LANTERN:LANTERN;
        Block bedding=switch(style){
            case SAKURA,SOUTHERN->RED_BED;
            case NORTHERN,WINDMILL->BLUE_BED;
            case LAGOON,NEUTRAL->GREEN_BED;
            case SAFFRON,FOUNDRY->ORANGE_BED;
            case CORSAIR->BLACK_BED;
            default->PURPLE_BED;
        };
        int cabinWidth=style==SAKURA?(royal?7:4):Math.min(r-2,royal?6:4);
        int cabinEnd=m-(style==SAKURA?2:style==NORTHERN?5:twin?6:3);
        int cabinMid=(gate+cabinEnd)/2;
        int cabinStart=twin?gate-1:gate;
        int captainBeds=yard.bed(cabinWidth-1,deck+1,cabinStart+2,SOUTH,bedding)?1:0;
        for(int offset=0;offset<cabinEnd-gate && captainBeds==0;offset++){
            int z=cabinMid+(offset%2==0?offset/2:-(offset+1)/2);
            if(z<=gate || z>=cabinEnd)continue;
            if(yard.bed(cabinWidth-1,deck+1,z,NORTH,bedding)
                || yard.bed(cabinWidth-1,deck+1,z,SOUTH,bedding))captainBeds++;
        }
        int gunBeds=berthRow(deck==7?4:deck+1,-m/3,m/4,royal?2:1,bedding);
        int goal=royal?8:4;
        int lowerBeds=berthRow(0,-m/2,m/2,goal-captainBeds-gunBeds,bedding);
        int remaining=goal-captainBeds-gunBeds-lowerBeds;
        if(remaining>0)remaining-=berthRow(0,-m+5,m-4,remaining,bedding);
        if(remaining>0)berthRow(deck==7?4:deck+1,-m+6,gate-3,remaining,bedding);

        for(var q:lanternSites)
            if(!yard.lantern(q.getX(),q.getY(),q.getZ(),lamp,true))
                yard.lantern(q.getX(),q.getY(),q.getZ(),lamp,false);
        for(int sign:BOTH){
            int x=sign*(twin?r-(royal?3:2):Math.max(2,r-3));
            yard.lightRun(twin?x:sign,-1,3,-m+5,m-5,lamp);
            if(!twin)yard.lightRun(x,-1,3,-m/2,m/2,lamp);
            if(deck==7)yard.lightRun(sign*2,3,7,-m+6,m-6,lamp);
            yard.lightRun(sign*(twin?4:2),deck,deck+4,-m+7,gate-3,lamp);
            int foreEnd=-m+(royal?10:7);
            if(!twin)yard.lightRun(sign,deck,deck+3,-m+3,foreEnd,lamp);
            yard.lightRun(sign,deck,deck+5,gate+1,cabinEnd-1,lamp);
            if(style==SAKURA && royal){
                yard.lightRun(sign,deck+5,deck+10,gate+3,cabinEnd-3,lamp);
                yard.lightRun(sign,deck+10,deck+15,gate+5,cabinEnd-5,lamp);
            }else if(royal && (style==SOUTHERN||style==WINDMILL||style==NEUTRAL)){
                yard.lightRun(sign,deck+5,deck+10,gate+3,cabinEnd-2,lamp);
            }
            for(int z=-m+5;z<=m-5;z+=4){
                int side=twin?x:sign*Math.min(r-2,beam(z)-2);
                if(Math.abs(side)<2)continue;
                Block cargo=BARREL;
                if(!yard.store(side,0,z,cargo))yard.store(side-sign,0,z,cargo);
                if(deck==7){
                    if(!yard.store(side,4,z+1,cargo))yard.store(side-sign,4,z+1,cargo);
                }
                if(z<gate-2)yard.store(side,deck+1,z,cargo);
            }
            for(int z=gate+2;z<cabinEnd;z+=3){
                int side=sign*(cabinWidth-1);
                Block cargo=BARREL;
                if(!yard.store(side,deck+1,z,cargo))yard.store(side,deck+1,z+1,cargo);
            }
        }
    }
    private int berthRow(int y,int start,int end,int limit,Block bedding){
        int count=0;
        for(int z=end;z>=start && count<limit;z--){
            for(int sign:BOTH){
                int x=twin?sign*(r-(royal?3:2)):sign*Math.min(r-2,beam(z)-2);
                if(Math.abs(x)<2 || count>=limit)continue;
                if(yard.bed(x,y,z,NORTH,bedding) || yard.bed(x-sign,y,z,NORTH,bedding))count++;
            }
        }
        return count;
    }
    private Block cabinCarpet(){
        return switch(style){
            case SAKURA,SOUTHERN,CORSAIR -> RED_CARPET;
            case NORTHERN,WINDMILL -> BLUE_CARPET;
            case SAFFRON,FOUNDRY -> ORANGE_CARPET;
            case LAGOON,NEUTRAL -> GREEN_CARPET;
            default -> PURPLE_CARPET;
        };
    }
    void below(){
        // Transverse frames divide magazine, armory, mess hall, bunks and officers' quarters.
        Block rug=cabinCarpet();
        for(int z:new int[]{-m/2-2,-m/4,0,m/4,m/2+2}){
            int w=beam(z);
            for(int x=1-w;x<w;x++){
                if(Math.abs(x)>1)post(x,0,2,z,Math.abs(x)==2?trim:timber);
                else b(x,2,z,STRIPPED_OAK_LOG);
            }
            lightAt(0,2,z-1);
        }
        // Central companionway carpet runner on lower deck (and gun deck when deck==7)
        for(int z=-m/2;z<=m/2;z++){
            if(empty(0,0,z))b(0,0,z,rug);
            if(deck==7 && empty(0,4,z))b(0,4,z,rug);
        }
        for(int sign:BOTH){
            for(int z=-m+6;z<=m-4;z++){
                int w=beam(z)-2,x=sign*w;
                if(w<3||!empty(x,0,z)||Math.abs(z)%3!=1)continue;
                if(z< -m/2||z>m/2)b(x,0,z,z>0?BARREL:Rig.LOCKER.get());
                else if(z< -m/4)fit(x,0,z,Rig.RACK,side(-sign));
                else if(z>=m/4)b(x,0,z,sign>0?BOOKSHELF:SMOKER);
                if(Math.floorMod(z,8)==0)lightAt(x,2,z);
                if(deck==7&&Math.floorMod(z,8)==0&&w>4){
                    b(x,6,z,STRIPPED_SPRUCE_LOG);lightAt(x,5,z);
                }
            }
            // Crew berthing alcoves with sea chests
            for(int j=0;j<(royal?5:2);j++){
                int z=-5+j*2,x=sign*Math.max(3,r-2);
                b(x,0,z,Rig.BERTH.get());
            }
            // Aft Officers' Mess & Galley (dining tables, benches, cauldron, barrels) well inside hull ribs
            if(r>=6){
                int messZ=m/4+2;
                if(messZ<m-6 && beam(messZ+3)>=6){
                    int tx=sign*3;
                    if(empty(tx,0,messZ)&&empty(tx,1,messZ)){b(tx,0,messZ,OAK_FENCE);b(tx,1,messZ,SPRUCE_PRESSURE_PLATE);}
                    if(empty(tx,0,messZ+1)&&empty(tx,1,messZ+1)){b(tx,0,messZ+1,OAK_FENCE);b(tx,1,messZ+1,SPRUCE_PRESSURE_PLATE);}
                    if(empty(sign*4,0,messZ)&&empty(sign*4,1,messZ)&&empty(sign*4,2,messZ))f(sign*4,0,messZ,SPRUCE_STAIRS,side(sign));
                    if(empty(sign*4,0,messZ+1)&&empty(sign*4,1,messZ+1)&&empty(sign*4,2,messZ+1))f(sign*4,0,messZ+1,SPRUCE_STAIRS,side(sign));
                    if(sign<0){b(tx,0,messZ+3,CAULDRON);b(sign*4,0,messZ+3,SMOKER);if(empty(sign*4,1,messZ+3))b(sign*4,1,messZ+3,POTTED_FERN);}
                    else {b(tx,0,messZ+3,BARREL);b(sign*4,0,messZ+3,CRAFTING_TABLE);if(empty(sign*4,1,messZ+3))lightAt(sign*4,1,messZ+3);}
                }
            }
            // Midships Bosun's Workshop & Fore Magazine
            if(r>=6){
                int workZ=-m/4+2;
                if(beam(workZ+1)>=5){
                    b(sign*3,0,workZ,sign<0?ANVIL:SMITHING_TABLE);
                    b(sign*3,0,workZ+1,sign<0?GRINDSTONE:CARTOGRAPHY_TABLE);
                }
                if(deck==7 && r>=7){
                    b(sign*3,4,0,BARREL);
                    b(sign*3,4,2,sign<0?CRAFTING_TABLE:CARTOGRAPHY_TABLE);
                    lightAt(sign*3,5,2);
                }
            }
            if(r>=7)for(int z=m/4+5;z<=m/2-1;z+=2){
                if(beam(z)<6)continue;
                fit(sign*3,0,z,sign<0?Rig.CHEST:Rig.CHART,NORTH);
                if(empty(sign*4,0,z)&&empty(sign*4,1,z)&&empty(sign*4,2,z))f(sign*4,0,z,SPRUCE_STAIRS,side(sign));
            }
        }
        b(-3,0,2,Rig.PATCH.get());b(3,0,-2,Rig.LOCKER.get());
        lightAt(-3,1,2);
    }

    void room(int w,int base,int a,int end,boolean chinese,int tier){
        floor(w,base,a,end,boards);
        Block rug=cabinCarpet();
        for(int x=-w;x<=w;x++)for(int z=a;z<=end;z++){
            boolean wall=Math.abs(x)==w;
            if(!wall&&z!=a&&z!=end)continue;
            int step=wall?z-a:x+w;
            boolean column=step%4==0||wall&&(z==a||z==end);
            if(z==a&&Math.abs(x)<2){b(x,base+4,z,trim);continue;}
            post(x,base+1,base+4,z,column?(chinese?MANGROVE_PLANKS:trim):timber);
            Direction d=wall?side(x):z==a?NORTH:SOUTH;
            if(!column){
                for(int y=2;y<=3;y++){
                    if(chinese)fit(x,base+y,z,Rig.WINDOW,d);else b(x,base+y,z,glass);
                }
            }else if(chinese)fit(x+d.getStepX(),base+4,z+d.getStepZ(),Rig.BRACKET,d);
        }
        floor(w,base+5,a,end,trim);
        // Plush faction carpet runner inside cabin
        for(int x=Math.max(-(w-2),-2);x<=Math.min(w-2,2);x++)
            for(int z=a+1;z<=end-1;z++)
                if(empty(x,base+1,z))b(x,base+1,z,rug);
        for(int sign:BOTH){
            int x=sign*(w-1);
            post(x,base+1,base+2,end-1,tier==0?BOOKSHELF:trim);
            b(x,base+3,end-1,sign<0?POTTED_FERN:POTTED_ORANGE_TULIP);
            lightAt(x,base+4,end-1);
            if(w>=3){
                fit(x,base+1,a+1,tier==0?Rig.RACK:Rig.STANDARD,side(-sign));
                f(sign,base+1,end-1,SPRUCE_STAIRS,SOUTH);
            }
            // Side study desk & captain's bunk/bookshelves
            if(w>=4 && end-a>=5){
                int midZ=(a+end)/2;
                if(sign<0){
                    // Captain's logbook lectern & map desk
                    b(x,base+1,midZ-1,BOOKSHELF);b(x,base+2,midZ-1,BOOKSHELF);
                    b(x,base+1,midZ,CARTOGRAPHY_TABLE);lightAt(x,base+2,midZ);
                    b(x,base+1,midZ+1,LECTERN);
                }else{
                    // Leave two floor tiles for the captain's bed.
                    int barrelZ=tier==0?end-2:midZ+1;
                    if(tier!=0 || barrelZ>a+3){
                        b(x,base+1,barrelZ,BARREL);
                        b(x,base+2,barrelZ,POTTED_BLUE_ORCHID);
                    }
                }
            }
        }
        if(end-a>=5&&w>=3){
            int z=(a+end)/2;
            for(int x=-1;x<=1;x++)fit(x,base+1,z,Rig.CHART,NORTH);
            fit(0,base+1,end-1,Rig.COMPASS,NORTH);
            lightAt(0,base+4,z);
            f(-2,base+1,z,SPRUCE_STAIRS,WEST);
            if(tier!=0 || w>3 || z>a+3)f(2,base+1,z,SPRUCE_STAIRS,EAST);
            if(tier==1&&chinese)for(int zz=a;zz<z;zz++)b(0,base+1,zz,RED_CARPET);
        }
    }
    void eaves(int w,int y,int a,int end,boolean top){
        for(int x=-w-1;x<=w+1;x++)for(int z=a-1;z<=end+1;z++){
            int dx=w-Math.abs(x),dz=Math.min(z-a,end-z),dist=Math.min(dx,dz);
            if(dist>0&&!top)continue;
            int rise=top?Math.min(3,dist+1):dist+1;
            boolean corner=dx<=0&&dz<=0;
            if(dist<0){
                b(x,y-1,z,corner?WAXED_CUT_COPPER:DARK_PRISMARINE_SLAB);
                if(corner)lightAt(x,y-2,z);
            }
            Direction d=dx<dz?side(-x):z<(a+end)/2?SOUTH:NORTH;
            if(top)post(x,y,y+rise-1,z,DARK_PRISMARINE);
            if(top&&rise==3)b(x,y+rise,z,DARK_PRISMARINE_SLAB);
            else f(x,y+rise,z,DARK_PRISMARINE_STAIRS,d);
            if(corner){
                b(x,y+rise+1,z,WAXED_CUT_COPPER);
                b(x,y+rise+2,z,DARK_PRISMARINE_SLAB);
            }
        }
        if(top){
            int center=(a+end)/2;
            for(int x=-w;x<=w;x++){
                b(x,y+3,center,DARK_PRISMARINE);
                b(x,y+4,center,Math.abs(x)==w?WAXED_CUT_COPPER:DARK_PRISMARINE_SLAB);
            }
        }
    }
    void dalan(){
        int tiers=royal?3:1;
        for(int i=0;i<tiers;i++){
            int w=royal?7-2*i:4,y=deck+i*5,a=gate+i*2,end=m-2-i*2;
            room(w,y,a,end,true,i);
            eaves(w,y+5,a,end,i+1==tiers);
            if(i>0){
                // Clear a doorway through the lower roof skirt.
                for(int x=-1;x<=1;x++)for(int z=a-3;z<a;z++)post(x,y,y,z,DARK_PRISMARINE);
                for(int x=-1;x<=1;x++)for(int z=a-3;z<a;z++)for(int j=1;j<=3;j++)clear(x,y+j,z);
            }
            if(i==tiers-1){
                int z=(a+end)/2;
                post(0,y+4,y+16,z,STRIPPED_DARK_OAK_LOG);
                pennant(z,y+16,RED_WOOL,5);
                for(int sign:BOTH)fit(sign*2,y+1,a+1,Rig.DRUM,NORTH);
            }
        }
        if(royal){
            // Enclosed 5-step stairwells between upper stories with full 3-block headroom
            for(int i=0;i<2;i++){
                int x=i==0?-4:2,z=gate+3+i*2,y=deck+5*i;
                stairs5(x,y,z,1);
            }
            for(int sign:BOTH){
                for(int z=-10;z<gate-4;z++){
                    int x=sign*(r-1);
                    if((z+10)%5==0){
                        post(x,deck+1,deck+3,z,MANGROVE_PLANKS);
                        lightAt(x-sign,deck+3,z);
                    }
                    b(x,deck+4,z,DARK_PRISMARINE);
                    f(x+sign,deck+4,z,DARK_PRISMARINE_STAIRS,side(-sign));
                    b(x-sign,deck+4,z,DARK_PRISMARINE_SLAB);
                }
                fit(sign*5,deck+1,gate-2,Rig.STANDARD,NORTH);
            }
        }
        for(int sign:BOTH){
            fit(sign*3,deck+1,gate-1,Rig.DRUM,NORTH);
            for(int z=gate+1;z<m-1;z+=3){
                int x=sign*(royal?8:5);
                b(x,deck+1,z,MANGROVE_PLANKS);lightAt(x,deck+2,z);
            }
        }
    }
    void castle(){
        int w=Math.min(r-2,royal?6:4),end=m-(twin?6:3);
        int start=twin?gate-1:gate;
        if(style==NORTHERN)end=m-5;
        room(w,deck,start,end,false,0);
        int y=deck+5,c=(start+end)/2;
        if(royal&&(style==SOUTHERN||style==WINDMILL||style==NEUTRAL)){
            room(w-1,y,start+2,end-1,false,1);
            stairs5(-3,y-5,start+3,1);
            y+=5;
        }else if(style!=NORTHERN && style!=LAGOON && style!=SAFFRON && style!=ASTRAL){
            // 2.3.0 Provide a clear interior hatch ladder onto the open poop roof!
            int lx=w-1,lz=start+1;
            for(int ly=deck+1;ly<=y;ly++){
                b(w,ly,lz,trim);
                cells.put(new BlockPos(lx,ly,lz),LADDER.defaultBlockState().setValue(LadderBlock.FACING,WEST));
            }
            for(int ly=y+1;ly<=y+3;ly++){clear(lx,ly,lz);clear(lx-1,ly,lz);}
            yard.reserveLanding(lx,y,lz);
            yard.reserveLanding(lx-1,y,lz);
        }
        for(int x=-w;x<=w;x++){
            b(x,y,end,trim);
            b(x,y+1,end,Math.abs(x)%2==0?stripe:SPRUCE_SLAB);
        }
        switch(style){
            case SOUTHERN,WINDMILL -> {
                for(int sign:BOTH){
                    for(int z=start;z<=end;z++){
                        int x=sign*w;
                        b(x,y,z,trim);
                        b(x,y+1,z,z%3==0?WAXED_CUT_COPPER:SPRUCE_SLAB);
                        if(z%3==0)lightAt(x,y+2,z);
                    }
                    for(int h=deck+1;h<y;h+=5){
                        int back=h>deck+5?end:end+1,bw=h>deck+5?w-1:w;
                        for(int x=-bw;x<=bw;x++){
                            b(x,h,back,stripe);b(x,h+3,back,trim);
                            if(x%3==0)post(x,h+1,h+2,back,WAXED_CUT_COPPER);
                        }
                    }
                }
                if(style==SOUTHERN){
                    for(int x=-3;x<=3;x++)post(x,y+1,y+4-Math.abs(x),end,STRIPPED_OAK_LOG);
                    fit(0,y+3,end+1,Rig.SHIELD,SOUTH);
                }
            }
            case NORTHERN,LAGOON -> {
                for(int x=-w-1;x<=w+1;x++)for(int z=start-1;z<=end+1;z++){
                    int h=y+(w+1-Math.abs(x))/2;
                    b(x,h,z,twin?BAMBOO_MOSAIC:SPRUCE_PLANKS);
                    if(Math.abs(x)%2==w%2)b(x,h+1,z,twin?BAMBOO_MOSAIC_SLAB:SPRUCE_SLAB);
                }
                for(int sign:BOTH)for(int z=start;z<end;z+=2)fit(sign*w,deck+2,z,Rig.SHIELD,side(sign));
            }
            case SAFFRON,ASTRAL -> {
                int rad=w-1;
                for(int j=0;j<rad;j++){
                    int a=(int)Math.round(Math.sqrt(rad*rad-j*j));
                    for(int x=-a;x<=a;x++)for(int z=-a;z<=a;z++)if(x*x+z*z<=a*a)
                        b(x,y+j,c+z,style==ASTRAL?(x==0||z==0?GILDED_BLACKSTONE:DARK_PRISMARINE):WAXED_CUT_COPPER);
                }
                fit(0,y+rad,c,Rig.COMPASS,NORTH);
                for(int sign:BOTH)post(sign*w,y+1,y+3,end,STRIPPED_OAK_LOG);
                if(style==ASTRAL){
                    for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                        if(Math.abs(x)+Math.abs(z)==2)b(x,deck,c+z,AMETHYST_BLOCK);
                    }
                    b(0,deck,c,SEA_LANTERN);
                    // Keep the lapis inlay clear of broadside gun ports.
                    if(plan.flagship() && pairs>plan.pairs())for(int sign:BOTH)b(sign,deck,c,LAPIS_BLOCK);
                    for(int sign:BOTH)b(sign*w,y+4,end,END_ROD);
                }
                else for(int x=-w+1;x<w;x++)b(x,deck+1,end-2,ORANGE_CARPET);
            }
            case FOUNDRY -> {
                for(int z=start+1;z<end;z+=3)for(int sign:BOTH)fit(sign*w,deck+2,z,Rig.VENT,side(sign));
                for(int z=-5;z<=4;z+=8)for(int x=-1;x<=1;x++)for(int j=-1;j<=1;j++){
                    if(x==0&&j==0)continue;
                    for(int h=0;h<=12;h++)b(x,deck+h,z+j,h%4==0?stripe:trim);
                }
                wheel();
            }
            case NEUTRAL -> {
                for(int x=-w;x<=w;x++)for(int z=start;z<=end;z++)
                    b(x,y+4,z,x%2==0?WHITE_WOOL:GREEN_WOOL);
                for(int sign:BOTH)for(int z:new int[]{start,end})post(sign*w,y+1,y+3,z,SPRUCE_FENCE);
                for(int x=-w+1;x<w;x++)fit(x,y+1,c,Rig.CHEST,NORTH);
            }
            case CORSAIR -> {
                for(int x=-w;x<=w;x++)for(int z=start;z<=end;z++){
                    if(x==-w||x==w||z==end)b(x,y+1,z,DARK_OAK_FENCE);
                    else if(z==end-2)fit(x,y+1,z,Rig.CHEST,NORTH);
                }
                for(int z=-5;z<=0;z++)b(r+1,deck,z,DARK_OAK_PLANKS);
                for(int x=r;x<=r+3;x++)for(int z=-4;z<=-3;z++){
                    b(x,deck,z,DARK_OAK_PLANKS);clear(x,deck+1,z);clear(x,deck+2,z);
                }
            }
            default -> {}
        }
        if(style!=CORSAIR&&style!=ASTRAL&&style!=SAFFRON){
            post(0,y,y+6,end,STRIPPED_SPRUCE_LOG);pennant(end,y+6,accent,Math.min(4,m-end));
        }
        if(twin)for(int sign:BOTH){
            for(int j=0;j<(royal?5:2);j++)b(sign*(r-2),4,4+j*2,Rig.BERTH.get());
            fit(sign*4,4,-8,Rig.DRUM,NORTH);
        }
    }
    void wheel(){
        for(int sign:BOTH){
            for(int z=-5;z<=5;z++)for(int h=-4;h<=4;h++){
                double d=Math.hypot(z,h);
                if(d>5.35)continue;
                int x=sign*(r+1);
                if(d>=4.25||h==0||z==0||Math.abs(z)==Math.abs(h)){
                    b(x,3+h,z,d>=4.25?stripe:trim);
                    if(d>=4.25)b(x+sign,3+h,z,timber);
                }
                if(d<1.6)b(x+sign,3+h,z,WAXED_CUT_COPPER);
            }
            for(int z=-5;z<=5;z++)for(int k=1;k<=2;k++)b(sign*(r+k),8,z,trim);
        }
    }

    void forecastle(){
        if(twin)return;
        int n=-m;
        int len=royal?10:7;
        for(int z=n+2;z<=n+len;z++){
            int w=Math.max(0,beam(z)-1);
            int prevW=z>n+2?Math.max(0,beam(z-1)-1):0;
            int sealInner=Math.min(w,prevW);
            for(int x=-w;x<=w;x++){
                int abs=Math.abs(x);
                b(x,deck+3,z,boards);
                if(z==n+2 || abs>=sealInner){
                    post(x,deck+1,deck+2,z,trim);
                    if(abs==w)b(x,deck+4,z,style==SAKURA?MANGROVE_SLAB:SPRUCE_SLAB);
                }
            }
        }
        for(int sign:BOTH){
            for(int i=1;i<=3;i++){
                if(i>1)post(sign,deck+1,deck+i-1,n+len+4-i,trim);
                f(sign,deck+i,n+len+4-i,SPRUCE_STAIRS,NORTH);
            }
            fit(sign*2,deck+4,n+len-1,Rig.WINCH,NORTH);
        }
        b(0,deck+4,n+len-2,Rig.CAPSTAN.get());
        b(0,deck+4,n+len-1,Rig.BELL.get());
        fit(1,deck+4,n+len-2,Rig.COIL,NORTH);
        if(royal && r>=8)fit(-2,deck+1,0,Rig.DINGHY,NORTH);
        if(style==SAKURA){
            for(int x=-2;x<=2;x++)for(int z=n+4;z<=n+len;z++){
                if(Math.abs(x)==2&&(z==n+4||z==n+len))post(x,deck+4,deck+6,z,MANGROVE_PLANKS);
                b(x,deck+7,z,DARK_PRISMARINE);
                if(x==0)b(x,deck+8,z,DARK_PRISMARINE_SLAB);
                if(Math.abs(x)==2)f(x+Integer.signum(x),deck+7,z,DARK_PRISMARINE_STAIRS,side(-x));
            }
            for(int sign:BOTH)lightAt(sign*2,deck+6,n+3);
        }else if(style==NORTHERN){
            for(int i=0;i<5;i++)post(0,deck+6+i,deck+9+i,n+i,STRIPPED_SPRUCE_LOG);
            for(int x=-1;x<=1;x++){
                post(x,deck+12,deck+13,n+2,trim);b(x,deck+13,n+3,trim);b(x,deck+14,n+3,IRON_BLOCK);
            }
            post(0,deck+12,deck+13,n+1,trim);
        }else if(style==ASTRAL){
            b(0,deck+4,n+5,GILDED_BLACKSTONE);
            b(0,deck+5,n+5,CRYING_OBSIDIAN);
            b(0,deck+6,n+5,SEA_LANTERN);
            fit(0,deck+7,n+5,Rig.COMPASS,NORTH);
            b(0,deck+8,n+5,END_ROD);
            for(int sign:BOTH){
                b(sign,deck+6,n+5,AMETHYST_BLOCK);
                b(sign,deck+7,n+5,END_ROD);
            }
        }else{
            for(int j=0;j<=len;j++)post(0,deck+3+(len-j)/2,deck+4+(len-j)/2,n+j,STRIPPED_DARK_OAK_LOG);
            fit(0,deck+5+len/2,n,Rig.BELL,NORTH);
        }
    }
    void topsides(){
        int y=deck+1;
        if(twin)b(0,y,-m+7,Rig.CAPSTAN.get());
        for(int s:BOTH){
            int x=s*(r-2);
            if(twin)x=s*4;
            b(x,y,-1,s<0?Rig.LOCKER.get():Rig.PATCH.get());
            fit(x,y,1,Rig.COIL,NORTH);
            fit(s*2,y,bridge,s>0?Rig.COMPASS:Rig.BELL,NORTH);
            if(!twin&&r>=7&&style!=FOUNDRY)fit(x,y,-5,Rig.DINGHY,NORTH);
            if(style==NEUTRAL||style==SAFFRON){
                int z=-3;
                post(x,y,y+6,z,STRIPPED_DARK_OAK_LOG);
                for(int j=0;j<=4;j++)b(x,y+6,z+j,trim);
                post(x,y+3,y+5,z+4,CHAIN);
                fit(x,y+2,z+4,Rig.BLOCK,NORTH);
                for(int i=-7;i<-3;i++)b(x,y,i,BARREL);
            }
            if(style==FOUNDRY){
                for(int z=-5;z<6;z+=2)fit(s*3,4,z,Rig.VENT,side(s));
            }
            if(style==NORTHERN)for(int z=-5;z<=3;z+=2)fit(s*2,y,z,Rig.RACK,NORTH);
        }
    }
    private boolean isStructuralPassable(int x,int y,int z){
        var st=cells.get(new BlockPos(x,y,z));
        return st!=null && (st.is(Rig.HELM.get()) || st.is(Rig.GUN.get()) || st.is(Rig.BERTH.get())
            || st.is(Rig.LOCKER.get()) || st.is(Rig.PATCH.get())
            || st.is(SPRUCE_STAIRS) || st.is(LADDER) || st.is(net.minecraft.tags.BlockTags.LOGS));
    }
    void battery(){
        // Reserve the paddle boxes. Alternate fore/aft and port/starboard for a small crew.
        int limit=m-6,placed=0;
        for(int layer=0;layer<3&&placed<pairs;layer++){
            int y=layer==0&&deck==7?4:layer==2&&deck==7?0:deck+1;
            if(style==WINDMILL&&royal)y=new int[]{4,0,8}[layer];
            if((twin||deck==3)&&layer>0)y=0;
            for(int j=0;j<=limit&&placed<pairs;j+=3)for(int dir:BOTH){
                if(j==0&&dir==1||placed>=pairs)continue;
                int z=j*dir;
                if(style==FOUNDRY&&j<=6||style==CORSAIR&&z==-3&&y==deck+1||y<=1&&z==-m+7)continue;
                if(y>deck&&(z<=-m+(twin?5:9)||z>=gate-1))continue;
                int w=twin?r:beam(z)-bulge(y);
                if(w<4)continue;
                var existing=cells.get(new BlockPos(w,y,z));
                if(existing!=null&&existing.is(Rig.GUN.get()))continue;
                for(int sign:BOTH){
                    int x=sign*w;
                    fit(x,y,z,Rig.GUN,side(x));
                    for(int k=0;k<=1;k++){
                        clear(x+sign,y+k,z);
                        clear(x-sign,y+k,z);
                        if(Math.abs(x-sign*2)>=2 && !isStructuralPassable(x-sign*2,y+k,z))clear(x-sign*2,y+k,z);
                        if(k==1)clear(x,y+k,z);
                    }
                    if(empty(x-sign,y-1,z))b(x-sign,y-1,z,boards);
                    if(Math.abs(x-sign*2)>=2 && empty(x-sign*2,y-1,z))b(x-sign*2,y-1,z,boards);
                    if(y<deck){
                        b(x,y+2,z,style==SAKURA?MANGROVE_SLAB:DARK_OAK_SLAB);
                        if(empty(x,y+3,z)&&empty(x-sign,y+2,z))b(x-sign,y+2,z,trim);
                    }
                    for(int step:BOTH)if(y<deck&&Math.abs(z+step)<m-4&&beam(z+step)==w)
                        b(x,y+1,z+step,trim);
                }
                placed++;
            }
        }
    }
    void pennant(int z,int top,Block wool,int len){
        for(int j=1;j<=len;j++){
            b(0,top,z+j,wool);
            if(j<len)b(0,top-1,z+j,j==2?accent:wool);
        }
        b(0,top+1,z,WAXED_CUT_COPPER);
    }
    void stay(int x,int y,int z,int steps,Direction d){
        // One splice crosses each grid boundary. All pieces meet face to face.
        for(int i=0;i<steps;i++){
            if(empty(x,y,z))fit(x,y,z,Rig.STAY,d);
            if(empty(x,++y,z))fit(x,y,z,Rig.SPLICE,d);
            x+=d.getStepX();z+=d.getStepZ();
            if(empty(x,y,z))fit(x,y,z,Rig.KNOT,d);
            y++;
        }
    }
    private static int woolTint(Block b){
        if(b==RED_WOOL)return 0xffb83228;
        if(b==ORANGE_WOOL)return 0xffd67d2c;
        if(b==YELLOW_WOOL)return 0xffe8c547;
        if(b==LIME_WOOL)return 0xff6cb43f;
        if(b==GREEN_WOOL)return 0xff3b7d42;
        if(b==BLUE_WOOL)return 0xff2b5797;
        if(b==LIGHT_BLUE_WOOL)return 0xff5fa8d3;
        if(b==BLACK_WOOL)return 0xff282a30;
        if(b==GRAY_WOOL)return 0xff6e757c;
        if(b==LIGHT_GRAY_WOOL)return 0xffb8bec4;
        return 0xfff2eee4;
    }
    void mast(int z,int h,int w,int shape,Block cloth){
        int top=deck+h;
        post(0,deck,top,z,STRIPPED_DARK_OAK_LOG);
        for(int y=deck+1;y<top;y+=6)b(0,y,z,STRIPPED_OAK_LOG);
        for(int sign:BOTH){
            int a=Math.min(Math.min(r-1,(h-2)/2),twin?r-2:beam(z)-1);
            if(a>1){
                stay(sign*a,deck+1,z,a,side(-sign));
                if(empty(sign*a,deck+1,z+1))fit(sign*a,deck+1,z+1,Rig.BLOCK,side(sign));
            }
        }
        for(int y=deck+1;y<=top-2;y++)if(empty(0,y,z+1))fit(0,y,z+1,Rig.NET,SOUTH);
        // Physical horizontal yardarm spar stays connected on mast while cloth sails render dynamically with live wind
        int yardW=Math.min(w,style==ASTRAL?r:6);
        int yardY=top-3;
        for(int x=-yardW;x<=yardW;x++)if(x!=0)b(x,yardY,z,STRIPPED_SPRUCE_LOG);
        fit(-yardW,yardY-1,z,Rig.BLOCK,NORTH);
        fit(yardW,yardY-1,z,Rig.BLOCK,NORTH);
        if(h>=24){
            int lowerY=deck+h/2;
            int lowerW=Math.min(w,style==ASTRAL?r:7);
            for(int x=-lowerW;x<=lowerW;x++)if(x!=0)b(x,lowerY,z,STRIPPED_SPRUCE_LOG);
        }
        if(plan==STARCREST)for(int x=-yardW;x<=yardW;x++)if(x!=0)spar(x,yardY,z,Axis.X);
        int colA=style==ASTRAL?0xff1b2b52:woolTint(cloth);
        int colB=style==ASTRAL?0xffd6b96a:woolTint(style==SAKURA?RED_WOOL:accent);
        if(plan==STARCREST){
            colA=cloth==WHITE_WOOL?0xfffff1cf:0xff192e50;
            colB=z<0?0xff192e50:0xffd6b96a;
        }else if(style==CORSAIR){
            colA=0xff121015;
            colB=0xff8c1b1b;
        }
        yard.masts.add(new Slipway.MastSpec(0,deck+5,z,w,Math.max(6,h-7),shape,colA,colB));
        for(int x=-1;x<=1;x++)for(int i=-1;i<=1;i++)if(x!=0||i<0)b(x,top-2,z+i,DARK_OAK_SLAB);
        fit(1,top-1,z,Rig.BLOCK,EAST);
    }
    // Curved cloth is a connected stepped surface. Fill changes of depth across both +/-Z seams.
    void panel(int x,int y,int z,int base,Block cloth){
        b(x,y,z,cloth);
        for(int[] nb:new int[][]{{x-1,y},{x,y-1}}){
            int nx=nb[0],ny=nb[1];
            if(!empty(nx,ny,z))continue;
            for(int k=1;k<=4;k++){
                if(z+k<=base&&!empty(nx,ny,z+k)){
                    for(int j=1;j<=k;j++)if(empty(x,y,z+j))b(x,y,z+j,cloth);
                    break;
                }
                if(!empty(nx,ny,z-k)){
                    for(int j=1;j<=k;j++)if(empty(x,y,z-j))b(x,y,z-j,cloth);
                    break;
                }
            }
        }
    }
    // Junk rigs set fore and aft. Each bamboo rib opens at a wider angle towards the head.
    void fan(int z,int top,int w,Block cloth){
        int lo=royal?(z< -10?-5:-6):(z<0?-5:z==0?-4:-3);
        int hi=royal?(z< -10?10:14):(z<0?7:z==0?7:5);
        int foot=deck+(royal?8:6),height=top-2-foot;
        int ribs=Math.max(4,height/3);
        for(int j=lo;j<=hi;j++){
            double u=(j-lo)/(double)(hi-lo);
            int bottom=foot+(int)Math.round(u*2);
            int head=top-2-(int)Math.round((1-u)*height*.34);
            int back=1+(int)Math.round(1.7*Math.sin(u*Math.PI));
            for(int y=bottom;y<=head;y++){
                double v=(y-bottom)/(double)(head-bottom);
                double k=v*ribs;
                boolean edge=j==lo||j==hi||y==head||y==bottom;
                boolean spar=Math.abs(k-Math.rint(k))<.48*ribs/(head-bottom);
                int x=back+(int)Math.round(1.4*Math.sin(v*Math.PI));
                if(j==lo||j==hi)x=1;
                Block tile=edge?MANGROVE_PLANKS:cloth;
                if(j==hi-1&&y%4==0)tile=STRIPPED_OAK_LOG;
                if(j==0&&spar)for(int i=1;i<x;i++)b(i,y,z,STRIPPED_DARK_OAK_LOG);
                for(int offset:new int[]{0,-1,1,-2,2,-3,3}){
                    int i=x+offset;
                    if(i>=1&&i<=4&&!empty(i,y,z+j-1)){
                        for(int p=Math.min(i,x);p<=Math.max(i,x);p++)b(p,y,z+j,tile);break;
                    }
                }
                if(y>bottom&&empty(x,y-1,z+j)){
                    if(!empty(x+1,y-1,z+j))b(x+1,y,z+j,tile);else if(x>1)b(x-1,y,z+j,tile);
                }
                b(x,y,z+j,tile);
            }
        }
        for(int j=lo;j<=hi;j++){
            double u=(j-lo)/(double)(hi-lo);
            int bottom=foot+(int)Math.round(u*2),head=top-2-(int)Math.round((1-u)*height*.34);
            for(int n=0;n<=ribs;n++){
                int y=bottom+(int)Math.round(n*(head-bottom)/(double)ribs);
                int a=1,b=4;
                while(a<4&&empty(a,y,z+j))a++;
                while(b>1&&empty(b,y,z+j))b--;
                if(empty(a-1,y,z+j))fit(a-1,y,z+j,Rig.BATTEN,WEST);
                if(empty(b+1,y,z+j))fit(b+1,y,z+j,Rig.BATTEN,EAST);
            }
        }
    }
    void finishDalan(){
        for(int sign:BOTH){
            for(int z=-m+3;z<=m-1;z++){
                int x=sign*(beam(z)+1);
                for(int y:new int[]{2,7}){
                    if(empty(x,y,z))b(x,y,z,y==2?DARK_OAK_SLAB:MANGROVE_SLAB);
                }
                if(z%6==1&&Math.abs(z)<m-8){
                    b(x,7,z,WAXED_CUT_COPPER);
                    lightAt(x,8,z);
                }
                if(z%4==0&&Math.abs(z)<m-6)fit(x-sign,1,z,Rig.WINDOW,side(sign));
            }
            for(int z=-m+12;z<gate-4;z+=6){
                int x=sign*(r-3);
                if(empty(x,deck+1,z)&&empty(x,deck+2,z)){
                    fit(x,deck+1,z,sign<0?Rig.RACK:Rig.WINCH,side(-sign));
                    if(empty(x,deck+1,z+1))fit(x,deck+1,z+1,Rig.COIL,NORTH);
                }
            }
            for(int z=gate+3;z<m-4;z+=4){
                int x=sign*(royal?5:3);
                if(empty(x,deck+1,z))lightAt(x,deck+4,z);
            }
            for(int z=-m+8;z<m-5;z+=5){
                int x=sign*(beam(z)-3);
                if(empty(x,6,z))lightAt(x,6,z);
            }
        }
        // Captain's table and carpet runner, keeping the port stairwell clear.
        for(int z=gate+1;z<(gate+m-2)/2;z++)for(int x=-1;x<=1;x++)
            if(empty(x,deck+1,z))b(x,deck+1,z,x==0?RED_CARPET:YELLOW_CARPET);
        if(royal){
            for(int x:new int[]{-5,5})for(int z=gate+3;z<=m-4;z+=4){
                if(empty(x,deck+1,z+1))f(x,deck+1,z+1,SPRUCE_STAIRS,SOUTH);
            }
        }
    }
    void square(int z,int top,int w,Block cloth){
        int sections=top-deck>=27?3:2;
        for(int n=0;n<sections;n++){
            int low=deck+6+(top-deck-8)*n/sections,high=deck+4+(top-deck-8)*(n+1)/sections;
            int width=w-n*2;
            for(int x=-width;x<=width;x++){
                b(x,high,z,STRIPPED_SPRUCE_LOG);
                if(Math.abs(x)==width){fit(x,high-1,z,Rig.BLOCK,NORTH);continue;}
                int bottom=low+(Math.abs(x)<width*.6?1:0);
                for(int y=bottom;y<=high;y++){
                    double u=x/(double)width,t=(y-low)/(double)(high-low);
                    int d=1+(int)Math.round(3.3*(1-u*u)*Math.sin(Math.PI*t));
                    if(style==CORSAIR&&Math.floorMod(x*7+n*3,11)<2&&y<=bottom+1)continue;
                    boolean mark=style==ASTRAL?Math.abs(x)+Math.abs(y-(high+low)/2)==3:
                        style==SOUTHERN?x==0||y==(high+low)/2:style==NEUTRAL?x%4==0:
                        style==CORSAIR?Math.abs(x)==Math.abs(y-(high+low)/2):y==bottom;
                    panel(x,y,z-d,z,mark?accent:cloth);
                }
            }
        }
    }
    void lateen(int z,int top,int w,Block cloth){
        int h=top-deck-7,prev=-w;
        for(int j=0;j<h;j++){
            int width=Math.max(0,(h-j)*w/h),y=deck+5+j;
            int lead=-width+j*w/h;
            for(int x=lead;x<=w;x++){
                int d=1+Math.min(3,Math.min(x-lead,w-x));
                panel(x,y,z-d,z,x==lead||j==0?accent:cloth);
            }
            int end=Math.min(w,Math.max(lead+2,j==0?lead+2:prev));
            for(int x=Math.min(lead,prev);x<=end;x++)b(x,y,z,STRIPPED_SPRUCE_LOG);
            prev=lead;
        }
    }
    void claw(int z,int top,int w){
        for(int d=1;d<=2;d++)b(0,deck+4,z-d,trim);
        for(int j=0;j<=top-deck-7;j++){
            int n=1+j*(w-1)/(top-deck-7),y=deck+4+j;
            for(int x=-n;x<=n;x++){
                if(Math.abs(x)<(n-3)&&j>top-deck-12)continue;
                int d=1+Math.min(n-Math.abs(x),2);
                panel(x,y,z-d,z,Math.abs(x)==n?trim:j%5==0?accent:canvas);
            }
        }
    }
    void longship(int z,int top,int w){
        for(int x=-w;x<=w;x++){
            b(x,top-3,z,trim);
            for(int j=0;j<=top-deck-9;j++){
                int d=1+(int)Math.round((1-x*x/(double)(w*w))*Math.sin(j*Math.PI/(top-deck-9))*3);
                panel(x,deck+6+j,z-d,z,Math.floorMod(x,4)<2?canvas:accent);
            }
        }
    }
    void rigging(){
        switch(style){
            case SAKURA -> {
                mast(royal?-21:-14,royal?27:21,royal?9:7,0,YELLOW_WOOL);
                mast(royal?-3:0,royal?36:29,royal?13:10,0,royal?RED_WOOL:canvas);
                if(!royal)mast(11,20,6,0,RED_WOOL);
            }
            case NORTHERN -> {
                mast(-4,royal?26:21,r+2,4,canvas);
                if(royal)mast(10,19,6,4,canvas);
            }
            case SAFFRON,CORSAIR -> {
                mast(-m/2,21,r+1,2,canvas);
                mast(1,royal?30:24,r+3,style==CORSAIR?1:2,canvas);
                if(royal)mast(11,20,r-1,2,canvas);
            }
            case LAGOON -> {
                mast(-m/2,22,r,3,canvas);if(royal)mast(5,29,r+1,3,canvas);
            }
            case FOUNDRY -> {mast(-m/2,21,r-1,1,canvas);if(royal)mast(11,19,6,1,canvas);}
            case ASTRAL -> {
                mast(-m/2,royal?24:19,r,1,canvas);
                mast(0,royal?30:24,r+1,1,canvas);
                if(royal)mast(m/3,19,r-1,1,canvas);
            }
            default -> {
                mast(-m/2,royal?29:23,r+1,1,canvas);
                mast(0,royal?37:28,r+3,1,canvas);
                if(royal)mast(m/3,25,r,style==SOUTHERN?2:1,canvas);
            }
        }
        int fore=style==SAKURA?(royal?-21:-14):style==NORTHERN?-4:-m/2;
        int step=Math.min(8,fore+m-3);
        stay(0,deck+4,fore-step,step,SOUTH);
    }
}
