package cn.archipelago;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import static net.minecraft.core.Direction.*;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.HarborPlan.SIDES;

final class Skyline {
    private final HarborPlan p;
    private final TownHouses houses;

    Skyline(HarborPlan plan) { p=plan; houses=new TownHouses(p); }

    void build() { build(false); }

    void build(boolean capital) {
        switch(p.style) {
            case SOUTHERN -> {
                tower(0,4,-33,3,21);
                for(int s:SIDES) {
                    p.fill(s*3,22,-33,s*3,24,-33,p.glass);
                    p.fill(0,22,-33+s*3,0,24,-33,p.glass);
                }
                clock(0,18,-29);
                houses.hip(0,26,-33,4,4);
                p.flag(0,29,-33);
                arcade(-9,3); arcade(9,3);
                fountain(0,2);
            }
            case NORTHERN -> {
                tower(0,4,-33,5,16);
                battlements(0,20,-33,6);
                p.flag(0,21,-33);
                for(int s:SIDES) {
                    tower(7*s,0,6,3,11); battlements(7*s,11,6,4);
                    p.fill(s*7,6,10,s*7,9,10,BLUE_WOOL);
                    p.set(s*7,8,11,WHITE_WOOL);
                }
                p.fill(-4,6,4,4,8,8,p.base);
                p.fill(-4,9,4,4,9,8,p.deck);
                for(int x=-3;x<=3;x++) {
                    p.fill(x,5,8,x,5+Math.abs(x)/2,8,IRON_BARS);
                    if(x%2==0) p.set(x,10,8,p.base);
                    if(Math.abs(x)>1) p.fill(x,6-(Math.abs(x)-1),6,x,6,6,p.base);
                }
            }
            case NEUTRAL -> {
                tower(0,4,-34,4,11);
                houses.dome(0,16,-34,5);
                for(int s:SIDES) {
                    stall(s*9,1,s<0?CYAN_WOOL:YELLOW_WOOL);
                    stall(s*9,8,s<0?ORANGE_WOOL:BLUE_WOOL);
                }
                bunting(5,8);
            }
            case SAKURA -> {
                for(int i=0;i<4;i++) {
                    int r=5-i;
                    tower(0,4+i*6,-34,r,5);
                    houses.hip(0,9+i*6,-34,r+2,r+2);
                }
                // 2.3.0 Continuous aligned ladder shaft climbing all 4 stories of the Sakura Pagoda!
                stackLadder(0,5,27,-34);
                p.fill(0,30,-34,0,35,-34,p.beam);
                for(int j=31;j<=35;j+=2) p.set(0,j,-34,GOLD_BLOCK);
                Cathay.arch(p,0,6);
                p.set(0,7,6,GOLD_BLOCK);
            }
            case SAFFRON -> {
                tower(0,4,-33,5,9);
                houses.dome(0,14,-33,6);
                for(int s:SIDES) {
                    tower(s*7,4,-29,1,16);
                    houses.dome(s*7,21,-29,2);
                    stall(9*s,6,s<0?MAGENTA_WOOL:ORANGE_WOOL);
                    palm(11*s,0);
                    for(int i=-4;i<=4;i++) {
                        int y=7+Math.abs(i)/2;
                        p.fill(i,y,1,i,y,9,i%2==0?WHITE_WOOL:ORANGE_WOOL);
                    }
                    for(int z:new int[]{1,9}) p.fill(s*4,1,z,s*4,9,z,p.beam);
                }
                fountain(0,4);
            }
            case LAGOON -> {
                for(int s:SIDES) {
                    palm(s*10,2); palm(s*5,10);
                    for(int z:new int[]{-38,-27}) p.fill(5*s,5,z,5*s,12,z,p.beam);
                }
                p.fill(-6,10,-39,6,10,-26,p.deck);
                p.rim(-6,11,-39,6,-26,p.fence);
                houses.hip(0,13,-33,7,8);
                for(int y=5;y<=11;y++) p.put(5,y,-26,LADDER.defaultBlockState().setValue(LadderBlock.FACING,SOUTH));
                p.fill(5,5,-27,5,12,-27,p.beam);
                p.set(5,12,-26,AIR);
                p.fill(0,8,-33,0,9,-33,CHAIN);
                p.lamp(0,7,-33);
                bunting(6,7);
            }
            case CORSAIR -> {
                for(int s:SIDES) {
                    int x=6*s,h=s<0?13:18;
                    tower(x,4,-33,2,h);
                    houses.hip(x,5+h,-33,3,3);
                    p.flag(x,7+h,-33);
                }
                for(int x=-4;x<=4;x++) {
                    int y=12+Math.abs(x)/2;
                    p.fill(x,y,-34,x,y,-32,p.deck);
                    if(Math.abs(x)<4) for(int z:new int[]{-34,-32}) p.set(x,y+1,z,p.fence);
                    else p.fill(x,y+1,-33,x,y+2,-33,AIR);
                }
                for(int s:SIDES) p.fill(s*6,1,6,s*6,12,6,p.beam);
                p.fill(-7,12,6,7,12,6,p.beam);
                p.fill(-4,6,6,4,11,6,BLACK_WOOL);
                String[] skull={"01110","11111","10101","01110","01010"};
                for(int y=0;y<5;y++) for(int x=0;x<5;x++)
                    if(skull[y].charAt(x)=='1') p.set(x-2,11-y,6,BONE_BLOCK);
                for(int s:SIDES) p.fill(4*s,8,6,5*s,8,6,CHAIN);
            }
            case FOUNDRY -> {
                tower(0,4,-34,5,10);
                for(int x:new int[]{-4,0,4}) {
                    int top=30+x;
                    for(int y=15;y<=top;y++) p.rim(x-1,y,-35,x+1,-33,y%5==0?p.base:BRICKS);
                    p.rim(x-1,top+1,-35,x+1,-33,IRON_BARS);
                    p.put(x,top,-34,CAMPFIRE.defaultBlockState());
                    p.set(x,top-1,-34,BRICKS);
                }
                for(int s:SIDES) {
                    p.fill(s*9,1,4,s*9,8,4,p.base);
                    p.fill(s*9,3,5,s*9,9,5,WAXED_COPPER_BLOCK);
                }
                p.fill(-9,9,5,9,9,5,WAXED_COPPER_BLOCK);
                for(int x=-8;x<=8;x+=4) p.set(x,9,5,WAXED_OXIDIZED_COPPER);
                gear(0,11,6,4); gear(6,7,6,2);
            }
            case ASTRAL -> {
                tower(0,4,-33,4,13);
                houses.dome(0,18,-33,5);
                for(int s:SIDES) {
                    for(int i=0;i<4;i++) {
                        int y=1+i*3,r=3-i;
                        p.fill(s*10-r,y,6-r,s*10+r,y+2,6+r,i%2==0?p.base:p.tile);
                    }
                    p.set(s*10,13,6,SEA_LANTERN); p.set(s*10,14,6,END_ROD);
                }
                ring(0,29,-33,6);
                ring(0,9,6,6);
                p.fill(-1,1,6,1,3,6,p.base);
            }
            case WINDMILL -> {
                tower(0,4,-34,5,7); tower(0,12,-34,3,10);
                stackLadder(0,5,21,-34);
                houses.hip(0,23,-34,4,4);
                p.fill(0,19,-31,0,19,-27,p.beam);
                for(int s:SIDES) for(int i=1;i<=9;i++) {
                    int d=i/2;
                    p.set(s*i,19+s*d,-27,p.beam);
                    p.set(-s*d,19+s*i,-27,p.beam);
                    if(i>2) for(int j=1;j<=2;j++) {
                        p.set(s*i,19+s*(d+j),-27,WHITE_WOOL);
                        p.set(-s*(d+j),19+s*i,-27,WHITE_WOOL);
                    }
                }
                p.set(0,19,-26,GOLD_BLOCK);
                // an inset lock with two arched footbridges
                p.fill(-2,-3,-1,2,-3,20,p.base);
                p.fill(-2,-2,-1,2,0,20,AIR);
                p.fill(-2,-2,-1,2,-2,20,WATER);
                for(int s:SIDES) p.fill(3*s,-2,-1,3*s,0,20,p.base);
                // 2.4.0 Canal wall ladders so NPCs & players who drop into the lock channel can climb straight out
                for(int lz:new int[]{4,14}) for(int y=-2;y<=0;y++) {
                    p.put(-2,y,lz,LADDER.defaultBlockState().setValue(LadderBlock.FACING,EAST).setValue(LadderBlock.WATERLOGGED,y==-2));
                    p.put(2,y,lz,LADDER.defaultBlockState().setValue(LadderBlock.FACING,WEST).setValue(LadderBlock.WATERLOGGED,y==-2));
                }
                for(int z:new int[]{1,10}) for(int x=-4;x<=4;x++) {
                    int y=Math.min(2,4-Math.abs(x));
                    p.fill(x,y,z-1,x,y,z+1,p.deck);
                    for(int t:SIDES) p.set(x,y+1,z+t,p.fence);
                }
            }
            default -> throw new IllegalStateException();
        }
        if(capital) return;
        gardens();
        for(int s:SIDES) {
            if(p.style==LAGOON || p.style==SAFFRON) palm(35*s,10);
            else tree(s*35,7,p.style==SAKURA?CHERRY_LEAVES:p.style==NORTHERN?SPRUCE_LEAVES:OAK_LEAVES);
            tree(35*s,-12,p.style==SAKURA?CHERRY_LEAVES:AZALEA_LEAVES);
        }
    }

    private void gardens() {
        // Irregular orchard line behind the upper street. Leave sight lines to the central landmark.
        for(int s:SIDES) {
            for(int i=0;i<4;i++) {
                int x=s*(9+i*8+p.random.nextInt(3)),z=-40-p.random.nextInt(2);
                int h=5+p.random.nextInt(5);
                Block foliage=switch(p.style) {
                    case SAKURA -> CHERRY_LEAVES;
                    case NORTHERN, FOUNDRY -> SPRUCE_LEAVES;
                    case ASTRAL, SOUTHERN -> FLOWERING_AZALEA_LEAVES;
                    case SAFFRON, LAGOON -> JUNGLE_LEAVES;
                    default -> OAK_LEAVES;
                };
                if(p.style==SAFFRON || p.style==LAGOON) {
                    p.fill(x,5,z,x,4+h,z,JUNGLE_LOG);
                    for(int a=-1;a<=1;a++) for(int b=-1;b<=1;b++) for(int k=0;k<=3;k++)
                        leaves(x+a*k,5+h-k/2,z+b*k,foliage);
                } else {
                    p.fill(x,5,z,x,4+h,z,foliage==CHERRY_LEAVES?CHERRY_LOG:SPRUCE_LOG);
                    boolean pine=foliage==SPRUCE_LEAVES;
                    for(int dy=-3;dy<=2;dy++) {
                        int r=pine ? (dy==2?0:dy<0?3:1) : Math.abs(dy)>=2?2:3;
                        for(int a=-r;a<=r;a++) for(int b=-r;b<=r;b++)
                            if((a!=0 || b!=0 || dy>0) && a*a+b*b<=r*r+p.random.nextInt(3))
                                leaves(x+a,4+h+dy,z+b,foliage);
                    }
                }
            }
            for(int i=0;i<22;i++) {
                int x=s*(33+p.random.nextInt(4)),z=p.random.nextInt(32)-17;
                if(p.get(x,1,z)==null && p.get(x,0,z)==null)
                    p.set(x,1,z,i%5==0?CORNFLOWER:i%4==0?POPPY:SHORT_GRASS);
            }
        }
    }

    void tower(int c,int y,int z,int r,int h) {
        p.fill(c-r,y,z-r,c+r,y,z+r,p.base);
        for(int j=1;j<=h;j++) {
            p.rim(c-r,y+j,z-r,c+r,z+r,j%5==0 || j<=1?p.base:p.wall);
            if(j%5==3 && r>=2) for(int s:SIDES) {
                p.fill(c+s*r,y+j-1,z,c+s*r,y+j,z,p.glass);
                p.fill(c,y+j-1,z+s*r,c,y+j,z+s*r,p.glass);
            }
        }
        for(int s:SIDES) for(int t:SIDES) p.fill(c+s*r,y+1,z+t*r,c+s*r,y+h,z+t*r,p.beam);
        p.fill(c-r-1,y+h,z-r-1,c+r+1,y+h,z+r+1,p.base);
        if(r>=2) {
            p.fill(c,y+1,z+r,c,y+3,z+r,AIR);
            int lx=c-r+1,lz=z-r+1;
            p.fill(lx,y+1,lz,lx,y+h+2,lz,AIR);
            p.fill(lx+1,y+h+1,lz,lx+1,y+h+2,lz,AIR);
            p.set(c+1,y+1,z-1,BARREL); p.set(c+1,y+2,z-1,LANTERN);
            p.set(c-1,y+1,z,CARTOGRAPHY_TABLE);
            for(int j=5;j<h-2;j+=5) {
                p.fill(c-r+1,y+j,z-r+2,c+r-1,y+j,z+r-1,p.deck);
                p.fill(lx,y+j,lz,lx,y+j+2,lz,AIR);
                p.fill(lx+1,y+j+1,lz,lx+1,y+j+2,lz,AIR);
                p.fill(lx,y+j+1,lz+1,lx,y+j+2,lz+1,AIR);
                p.set(c,y+j+1,z,LANTERN);
            }
            for(int j=1;j<=h;j++) p.put(lx,y+j,lz,LADDER.defaultBlockState().setValue(LadderBlock.FACING,EAST));
        }
    }

    /** 2.3.0 Carves a continuous unobstructed vertical ladder shaft through stacked multi-story towers/pagodas/keeps. */
    void stackLadder(int c,int fromY,int toY,int z) {
        int lx=c-1,lz=z-1;
        for(int y=fromY;y<=toY;y++) {
            p.set(lx-1,y,lz,p.beam);
            p.set(lx,y,lz,AIR);
            p.set(lx+1,y,lz,AIR);
            p.put(lx,y,lz,LADDER.defaultBlockState().setValue(LadderBlock.FACING,EAST));
        }
        p.fill(lx,toY+1,lz,lx+1,toY+2,lz,AIR);
    }

    void battlements(int c,int y,int z,int r) {
        p.rim(c-r,y+1,z-r,c+r,z+r,p.base);
        for(int s:SIDES) for(int i=-r;i<=r;i+=2) {
            p.set(c+i,y+2,z+s*r,p.base); p.set(c+s*r,y+2,z+i,p.base);
        }
    }

    private void arcade(int x,int z) {
        for(int i=-4;i<=4;i+=4) {
            p.fill(x+i,1,z,x+i,5,z,QUARTZ_PILLAR);
            for(int s:SIDES) p.step(x+i+s,5,z,QUARTZ_STAIRS,s<0?EAST:WEST,true);
        }
        p.fill(x-4,6,z-1,x+4,6,z+1,p.wall);
        p.fill(x-4,7,z-1,x+4,7,z+1,p.slab);
        for(int s:SIDES) p.lamp(x+2*s,5,z);
    }

    void fountain(int x,int z) {
        p.rim(x-2,1,z-2,x+2,z+2,p.base);
        p.fill(x-1,1,z-1,x+1,1,z+1,WATER);
        p.fill(x,1,z,x,3,z,QUARTZ_PILLAR); p.set(x,4,z,SEA_LANTERN);
    }

    void clock(int x,int y,int z) {
        for(int i=-2;i<=2;i++) for(int j=-2;j<=2;j++) if(i*i+j*j<=6)
            p.set(x+i,y+j,z,i*i+j*j>=4?p.beam:WHITE_CONCRETE);
        p.fill(x,y,z+1,x,y+1,z+1,BLACK_CONCRETE); p.set(x+1,y,z+1,BLACK_CONCRETE);
    }

    void gear(int c,int y,int z,int r) {
        for(int x=-r;x<=r;x++) for(int j=-r;j<=r;j++) {
            double d=Math.hypot(x,j);
            if(d<=r+.45 && (d>r-.65 || x==0 || j==0)) p.set(c+x,y+j,z,WAXED_CUT_COPPER);
            if(d>r && d<=r+1 && (x==0 || j==0 || Math.abs(x)==Math.abs(j))) p.set(c+x,y+j,z,p.base);
        }
        p.set(c,y,z+1,IRON_BLOCK);
    }

    void ring(int c,int y,int z,int r) {
        for(int x=-r;x<=r;x++) for(int j=-r;j<=r;j++) {
            double d=Math.hypot(x,j);
            if(Math.abs(r-d)<.58) p.set(c+x,y+j,z,x==0 || j==0?SEA_LANTERN:AMETHYST_BLOCK);
        }
        p.fill(c,y-1,z,c,y+1,z,AMETHYST_BLOCK); p.fill(c-1,y,z,c+1,y,z,SEA_LANTERN);
        p.fill(c,y+2,z,c,y+r-1,z,CHAIN);
    }

    void stall(int x,int z,Block cloth) {
        for(int s:SIDES) for(int t:SIDES) p.fill(x+3*s,1,z+t,x+3*s,4,z+t,p.fence);
        for(int dx=-3;dx<=3;dx++) for(int dz=-2;dz<=2;dz++) {
            int y=5-Math.abs(dz)/2;
            p.set(x+dx,y,z+dz,dx%2==0?cloth:WHITE_WOOL);
        }
        p.fill(x-2,1,z+1,x+2,1,z+1,BARREL);
        p.set(x-2,2,z+1,MELON); p.set(x-1,2,z+1,PUMPKIN);
        p.set(x+2,2,z+1,POTTED_CACTUS); p.lamp(x,4,z);
    }

    private void bunting(int z,int width) {
        for(int s:SIDES) p.fill(width*s,1,z,width*s,8,z,p.beam);
        for(int x=-width+1;x<width;x++) {
            int h=6+Math.abs(x)/3;
            p.put(x,h,z,CHAIN.defaultBlockState().setValue(ChainBlock.AXIS,Direction.Axis.X));
            if(x%2==0) p.set(x,h-1,z,x%4==0?p.accent:YELLOW_WOOL);
        }
    }

    private void leaves(int x,int y,int z,Block b) {
        p.put(x,y,z,b.defaultBlockState().setValue(LeavesBlock.PERSISTENT,true));
    }

    void tree(int x,int z,Block b) {
        p.fill(x,1,z,x,6,z,b==CHERRY_LEAVES?CHERRY_LOG:b==SPRUCE_LEAVES?SPRUCE_LOG:OAK_LOG);
        for(int j=-2;j<=2;j++) for(int i=-3;i<=3;i++) for(int k=-3;k<=3;k++)
            if(i*i+k*k+2*j*j<=10+p.random.nextInt(4) && (i!=0 || k!=0 || j>0)) leaves(x+i,6+j,z+k,b);
    }

    private void palm(int x,int z) {
        p.fill(x,1,z,x,4,z,JUNGLE_LOG); p.fill(x+1,4,z,x+1,7,z,JUNGLE_LOG);
        for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) for(int i=0;i<=3;i++)
            leaves(x+1+dx*i,8-i/2,z+dz*i,JUNGLE_LEAVES);
        p.set(x,7,z,BROWN_TERRACOTTA);
    }
}
