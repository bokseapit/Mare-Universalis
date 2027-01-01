package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import static net.minecraft.world.level.block.Blocks.*;
import cn.archipelago.IslandLayout.HarborStyle;

final class Blueprint {
    enum Kind {
        HOUSE("民居","house",8,14,6),FARM("农田","farm",5,6,2),MARKET("集市","market",6,9,4),
        BARRACKS("军营","barracks",9,18,12),SMITH("铁匠铺","smith",8,12,10),
        WALL("城墙","wall",1,2,12),GATE("城门","gate",3,10,18),TOWER("箭塔","tower",6,12,18),
        INN("酒馆","inn",8,16,8),HALL("议事厅","hall",10,24,24),CLINIC("医馆","clinic",8,12,8),
        STORE("仓库","store",8,14,6),EXCHANGE("交易所","exchange",9,20,20);
        final String title,key;final int radius,timber,stone;
        Kind(String n,String k,int r,int w,int s){title=n;key=k;radius=r;timber=w;stone=s;}
    }
    record Cell(BlockPos delta,BlockState state){}
    record Survey(int y,int extra,String issue){
        boolean valid(){return issue.isEmpty();}
    }
    final Kind kind;
    final HarborStyle style;
    final int turn,w,d,height;
    final List<Cell> blocks;
    private static final Map<Integer,Blueprint> cache=new HashMap<>();
    static synchronized Blueprint of(Kind k,HarborStyle s,int rotation){
        int id=k.ordinal()*100+s.ordinal()*4+rotation;
        return cache.computeIfAbsent(id,i->new Blueprint(k,s,rotation));
    }
    private Blueprint(Kind k,HarborStyle s,int rot){
        kind=k;style=s;turn=rot;
        var p=new HarborPlan(new WorldChart.Site(0,0,s,false,-1,null,null),512,true);
        var house=new TownHouses(p);var sky=new Skyline(p);
        int a=k==Kind.WALL?5:k==Kind.GATE?9:k.radius,b=k.radius;
        w=rot%2==0?a:b;d=rot%2==0?b:a;
        p.at(0,0,new Direction[]{Direction.SOUTH,Direction.WEST,Direction.NORTH,Direction.EAST}[rot]);
        p.fill(-a,0,-b,a,0,b,p.base);
        p.fill(-a+1,0,-b+1,a-1,0,b-1,p.deck);
        switch(k){
            case HOUSE,INN,SMITH,CLINIC,BARRACKS,STORE->{
                boolean hall=k==Kind.BARRACKS || k==Kind.STORE;
                int type=k==Kind.SMITH?3:k==Kind.INN?TownHouses.INN:1;
                house.house(0,0,4,hall?6:5,8,k==Kind.INN || k==Kind.CLINIC,hall,type);
                p.set(4,1,6,switch(k){case SMITH->ANVIL;case BARRACKS->SMITHING_TABLE;
                    case CLINIC->BREWING_STAND;case INN->SMOKER;default->BARREL;});
                if(k==Kind.CLINIC){p.fill(-1,5,5,1,5,5,RED_WOOL);p.fill(0,4,5,0,6,5,RED_WOOL);p.set(-3,1,6,POTTED_BLUE_ORCHID);p.set(3,1,6,POTTED_ORANGE_TULIP);}
                if(k==Kind.INN){p.fill(3,3,6,3,4,6,p.beam);p.set(3,2,6,LANTERN);p.set(-3,1,6,BARREL);}
                if(k==Kind.BARRACKS)for(int x:new int[]{-8,8}){
                    p.set(x,1,1,HAY_BLOCK);p.set(x,2,1,TARGET);p.set(x,1,4,GRINDSTONE);
                }
                if(k==Kind.SMITH){p.fill(-6,1,6,-3,1,6,BLAST_FURNACE);p.set(-4,2,6,LANTERN);}
            }
            case MARKET->{sky.stall(0,-3,p.accent);sky.stall(0,3,WHITE_WOOL);}
            case FARM->{
                for(int x=-4;x<=4;x++)for(int z=-4;z<=4;z++){
                    if(x==0)p.set(x,0,z,WATER);
                    else{p.put(x,0,z,FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
                        p.put(x,1,z,(x<0?WHEAT:CARROTS).defaultBlockState().setValue(CropBlock.AGE,4));}
                }
                p.set(-5,1,-5,COMPOSTER);p.set(5,1,-5,HAY_BLOCK);
            }
            case TOWER->{sky.tower(0,0,0,4,14);sky.battlements(0,14,0,5);p.flag(0,15,0);}
            case WALL->{
                p.fill(-5,1,-1,5,6,1,p.base);
                for(int x=-5;x<=5;x+=2)p.set(x,7,1,p.base);
                p.fill(0,1,1,0,6,1,p.beam);
            }
            case GATE->{
                for(int x:new int[]{-6,6}){sky.tower(x,0,0,2,10);sky.battlements(x,10,0,3);}
                p.fill(-4,6,-2,4,8,2,p.base);p.fill(-3,5,1,3,5,1,IRON_BARS);
                for(int x:new int[]{-3,3}){p.fill(x,1,-2,x,6,2,p.beam);p.set(x,7,3,p.accent);p.lamp(x,6,3);}
            }
            case HALL->{
                sky.tower(0,0,0,6,11);
                if(s==HarborStyle.SAKURA)Cathay.roof(p,0,12,0,9,8,true);
                else house.hip(0,12,0,8,8);
                p.set(0,1,-3,LECTERN);p.set(-3,1,-2,BOOKSHELF);
            }
            case EXCHANGE->{
                house.house(0,0,4,6,8,true,true,2);
                p.set(0,1,4,LECTERN);p.set(0,1,0,BELL);
                p.fill(-1,5,5,1,5,5,GOLD_BLOCK);
                p.set(-4,1,5,CARTOGRAPHY_TABLE);p.set(4,1,5,BOOKSHELF);
                p.set(-4,2,5,LANTERN);p.set(4,2,5,LANTERN);
            }
        }
        p.connect();var out=new ArrayList<Cell>();int max=0;
        for(int y=0;y<45;y++)for(int x=-20;x<=20;x++)for(int z=-20;z<=20;z++){
            var state=p.get(x,y,z);if(state==null || state.isAir())continue;
            if(Math.abs(x)>w || Math.abs(z)>d)throw new IllegalArgumentException("Blueprint bounds "+k+" "+x+","+z);
            out.add(new Cell(new BlockPos(x,y,z),state));max=y;
        }
        blocks=List.copyOf(out);height=max;
    }
    static boolean ground(BlockState b){
        return b.is(BlockTags.DIRT)||b.is(BlockTags.SAND)||b.is(STONE)||b.is(GRAVEL)||b.is(DEEPSLATE)||b.is(SANDSTONE);
    }
    static boolean vacant(BlockState b){
        return b.isAir() || b.is(SHORT_GRASS) || b.is(TALL_GRASS) || b.is(FERN) || b.is(BlockTags.FLOWERS);
    }
    Survey survey(Level l,BlockPos origin){
        int high=origin.getY(),low=high;
        for(int x=-w;x<=w;x++)for(int z=-d;z<=d;z++){
            var top=origin.offset(x,4,z);
            if(!l.hasChunkAt(top) || !l.getWorldBorder().isWithinBounds(top))return new Survey(high,0,"地块未加载");
            while(top.getY()>origin.getY()-5 && vacant(l.getBlockState(top)))top=top.below();
            var state=l.getBlockState(top);
            if(!ground(state) || l.getBlockEntity(top)!=null)return new Survey(high,0,"需要未开发的陆地");
            high=Math.max(high,top.getY());low=Math.min(low,top.getY());
        }
        if(high-low>4 || high+height+2>=l.getMaxBuildHeight())return new Survey(high,0,"地势过陡或高度不足");
        // Include clearance inside rooms. Never replace roofs, player blocks or containers.
        for(int x=-w;x<=w;x++)for(int z=-d;z<=d;z++)
            for(int y=high+1;y<=high+height+1;y++)
                if(!vacant(l.getBlockState(new BlockPos(origin.getX()+x,y,origin.getZ()+z))))return new Survey(high,0,"上方有建筑或树木");
        return new Survey(high+1,high-low,"");
    }
}
