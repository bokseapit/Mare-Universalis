package cn.archipelago;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import static net.minecraft.world.level.block.Blocks.*;
import static net.minecraft.core.Direction.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.HarborPlan.SIDES;

/** The harbour opens south. The northern garrison, land gate and flank wards enclose the old quay. */
final class OuterCity {
    private static final int SIDE_WALL=150, NORTH_WALL=-164;
    static final int BATTERY_X=122,BATTERY_Z=44,BATTERY_Y=10;
    static final int[] BATTERY_XS={114,BATTERY_X,132,142};
    private final HarborPlan p;
    private final TownHouses houses;
    private final Skyline sky;
    private final Waterfront water;
    private final Block stone,cap;
    OuterCity(HarborPlan p) {
        this.p=p; houses=new TownHouses(p); sky=new Skyline(p);water=new Waterfront(p);
        stone=switch(p.style){
            case SAFFRON,SOUTHERN->CUT_SANDSTONE;
            case SAKURA->STONE_BRICKS;
            case LAGOON->STRIPPED_JUNGLE_LOG;
            case ASTRAL,FOUNDRY->POLISHED_BLACKSTONE_BRICKS;
            default->p.base;
        };
        cap=p.style==SAKURA?DARK_PRISMARINE:p.tile;
    }

    void build() {
        // Road reservations are independent of the number and uses of the buildings.
        for(int z:new int[]{-140,-100}) street(-142,z,142,z,2);
        for(int x:new int[]{-51,51}) street(x,-157,x,-100,2);
        street(0,-205,0,-91,3);
        for(int side:SIDES) {
            street(side*101,-157,side*101,32,1);
            for(int z:new int[]{-60,-20,20,32})street(side*101,z,side*142,z,2);
            street(side*142,-60,side*156,-60,3);
        }
        connectQuay();
        boolean urbanColosseum=Tournaments.arenaTheme(p.site)==Tournaments.ArenaTheme.LAND_PIT;
        for(int s:SIDES) {
            for(int i=0;i<5;i++) {
                // Replace the 6 central outer-city filler lots with either the grand Urban Colosseum or Free Port's Central Bank!
                if(i==0 && (urbanColosseum || p.style==NEUTRAL)) continue;
                int x=s*(i==0?13:i==1?37:i==2?64:i==3?87:118);
                for(int j=1;j<4;j++) {
                    // Clear 4 useless filler sheds per flank (8 total) to make room for monumental Corporate HQs!
                    if((i==2 || i==3) && (j==2 || j==3)) continue;
                    int z=-169+j*20;
                    plot(x,z,j%2==0?NORTH:SOUTH,i,j);
                }
            }
            buildGrandCorpHQ(s*76,-115,s<0?0:1);
            int band=p.random.nextBoolean()?0:2;
            int commonsZ=-80+20*band;
            street(136*s,-157,136*s,commonsZ-17,2);
            street(136*s,commonsZ+17,136*s,32,2);
            for(int j=0;j<6;j++) if(j<band || j>band+1)
                plot(s*118,-90+j*20,j%2==0?NORTH:SOUTH,6,j);
            commons(s,commonsZ,s<0);
            // Harbour-facing seaward batteries pushed forward to BATTERY_Z (44) with clear over-water embrasures.
            for(int x=104;x<=SIDE_WALL;x++) wall(x*s,BATTERY_Z,false);
            for(int z=NORTH_WALL;z<=BATTERY_Z;z++) if(Math.abs(z+60)>5)wall(SIDE_WALL*s,z,true);
            for(int z:new int[]{NORTH_WALL,-119,-8,BATTERY_Z}) bastion(SIDE_WALL*s,z);
            bastion(s*104,BATTERY_Z);
            for(int x:BATTERY_XS) {
                int gunX=x*s;
                p.fill(gunX-2,BATTERY_Y-3,BATTERY_Z-2,gunX+2,BATTERY_Y-2,BATTERY_Z+2,p.base);
                p.elevation=BATTERY_Y-2;
                water.cannon(gunX,BATTERY_Z);
                p.elevation=0;
                // 1.9.9 Smooth side steps from the y=8 artillery walk up onto each y=9 battery deck
                for(int d:SIDES){
                    int sx=gunX+d*3;
                    if(Math.abs(sx)>105 && Math.abs(sx)<SIDE_WALL-3){
                        p.step(sx,BATTERY_Y-1,BATTERY_Z-1,STONE_BRICK_STAIRS,d<0?EAST:WEST,false);
                        p.fill(sx,BATTERY_Y,BATTERY_Z-1,sx,BATTERY_Y+2,BATTERY_Z-1,AIR);
                    }
                }
            }
            p.at(s*SIDE_WALL,-60,s>0?EAST:WEST);gate();p.at(0,0,SOUTH);
        }
        for(int x=-SIDE_WALL+6;x<=SIDE_WALL-6;x++) if(Math.abs(x)>5)wall(x,NORTH_WALL,false);
        for(int x:new int[]{-110,-60,60,110})bastion(x,NORTH_WALL);
        p.at(0,NORTH_WALL,NORTH);gate();p.at(0,0,SOUTH);
        // 1.9.9 Stone stairs climbing cleanly SOUTH (z=34..41, y=1..8) onto the z=42 artillery walk with open landing!
        for(int s:SIDES) {
            for(int i=1;i<=8;i++) {
                int sz=33+i;
                p.fill(126*s-1,0,sz,126*s+1,i-1,sz,stone);
                for(int u=-1;u<=1;u++) p.step(126*s+u,i,sz,STONE_BRICK_STAIRS,SOUTH,false);
                p.fill(126*s-1,i+1,sz,126*s+1,i+3,sz,AIR);
            }
            p.fill(126*s-1,9,42,126*s+1,11,43,AIR);
        }
        for(int s:SIDES)for(int x=20;x<=140;x+=24) {
            int z=-173;
            p.fill(s*x,1,z,s*x,4,z,p.beam);
            p.set(s*x,5,z,LANTERN);
        }
        // A public lane and four empty work sites, outside the garrison.
        for(int x=-52;x<=52;x++)for(int z=-204;z<=-202;z++)p.set(x,0,z,p.road);
        for(int x:new int[]{-52,-28,-4,4,28,52}){
            p.fill(x,0,-205,x,2,-205,p.beam);
            p.set(x,3,-205,p.style==ASTRAL?SOUL_LANTERN:LANTERN);
        }
        grove();
    }

    private void street(int x,int z,int X,int Z,int w) {
        int dx=x==X?w:0,dz=z==Z?w:0;
        for(int u=Math.min(x,X)-dx;u<=Math.max(x,X)+dx;u++)
            for(int v=Math.min(z,Z)-dz;v<=Math.max(z,Z)+dz;v++){
                boolean lip=x==X?Math.abs(u-x)==w:Math.abs(v-z)==w;
                p.set(u,0,v,p.roadTile(u,v,lip));
            }
    }
    private void connectQuay() {
        int x=switch(p.style){
            case SOUTHERN->-32;
            case SAFFRON->-80;
            case NEUTRAL,CORSAIR->64;
            case ASTRAL,NORTHERN->32;
            case SAKURA->-64;
            case FOUNDRY->-80;
            case LAGOON->-72;
            case WINDMILL->32;
            default->throw new IllegalStateException();
        };
        // Follow an existing street out through the northern landward passage.
        int end=p.style==LAGOON?-64:p.style==CORSAIR?-64:-56;
        for(int i=x-1;i<=x+1;i++)for(int z=-100;z<=end;z++) {
            int h=p.ground(p.ox+i,p.oz+z)-65;
            if(z%5==0 && i!=x && h<0)p.fill(i,h,z,i,-1,z,p.beam);
            p.set(i,0,z,h<0?p.deck:p.road);
            for(int y=1;y<=3;y++)p.set(i,y,z,AIR);
        }
    }

    /** 1.9.5 Monumental 2-story colonnaded Corporate Headquarters fronting the main outer-city boulevard. */
    private void buildGrandCorpHQ(int cx,int cz,int idx) {
        p.at(cx,cz,SOUTH);
        p.fill(-16,1,-13,16,22,14,AIR);
        p.fill(-16,0,-13,16,0,14,p.road);
        p.rim(-16,0,-13,16,14,stone);
        // Grand stone forecourt & twin corporate flagpoles facing z = -100 avenue
        p.fill(-14,0,8,14,0,14,p.style==FOUNDRY?POLISHED_DEEPSLATE:p.style==SAKURA?STONE_BRICKS:SMOOTH_STONE);
        for(int s:SIDES) {
            p.flag(s*13,1,11);
            p.set(s*10,1,11,p.base); p.set(s*10,2,11,LANTERN);
            p.set(s*6,1,11,p.base); p.set(s*6,2,11,POTTED_BLUE_ORCHID);
        }
        // Main monumental building shell: 27 wide (-13..13) x 18 deep (-10..7), walkable ground floor at y=1
        Block pillar=switch(p.style) {
            case SOUTHERN,NEUTRAL,SAFFRON -> QUARTZ_PILLAR;
            case FOUNDRY,ASTRAL,CORSAIR -> POLISHED_BLACKSTONE_BRICKS;
            case SAKURA -> STRIPPED_MANGROVE_LOG;
            default -> p.beam;
        };
        Block trim=switch(p.style) {
            case FOUNDRY -> WAXED_COPPER_BLOCK;
            case ASTRAL -> AMETHYST_BLOCK;
            case CORSAIR -> RED_NETHER_BRICKS;
            default -> GOLD_BLOCK;
        };
        Block carpet=idx==0
            ? (p.style==ASTRAL?PURPLE_CARPET:p.style==WINDMILL?ORANGE_CARPET:RED_CARPET)
            : (p.style==FOUNDRY?YELLOW_CARPET:p.style==CORSAIR?BLACK_CARPET:CYAN_CARPET);
        // Polished checkerboard atrium floor at y=0
        for(int x=-12;x<=12;x++) for(int z=-9;z<=6;z++) {
            p.set(x,0,z,((x+z)&1)==0?p.deck:stone);
        }
        for(int y=1;y<=11;y++) {
            Block b=y==1?stone:(y==6 || y==11?p.beam:p.wall);
            p.rim(-13,y,-10,13,7,b);
        }
        // Structural pilasters & tall two-tier stained-glass windows along side and back walls
        for(int s:SIDES) {
            for(int z=-10;z<=7;z+=4) p.fill(s*13,1,z,s*13,11,z,pillar);
            for(int z=-8;z<=4;z+=4) {
                p.fill(s*13,2,z,s*13,4,z+1,p.glass);
                p.fill(s*13,7,z,s*13,9,z+1,p.glass);
            }
        }
        for(int x=-10;x<=10;x+=4) {
            p.fill(x,2,-10,x+1,4,-10,p.glass);
            p.fill(x,7,-10,x+1,9,-10,p.glass);
        }
        // Grand colonnaded South Portico (dz = 7..9) with wide walk-in entrance & solid fascia at z=9 for glowing sign at z=10
        p.fill(-12,0,7,12,0,9,stone);
        for(int x:new int[]{-11,-7,-3,3,7,11}) {
            p.fill(x,1,9,x,9,9,pillar);
            p.set(x,1,9,stone);
            p.set(x,9,9,CHISELED_STONE_BRICKS);
        }
        p.fill(-12,6,9,12,10,9,stone);
        p.fill(-12,10,9,12,10,9,trim);
        p.fill(-12,11,7,12,11,9,p.beam);
        // Open wide ceremonial entrance archway (-2..2, y=1..5, z=7..9)
        p.fill(-2,1,7,2,5,9,AIR);
        p.fill(-2,1,8,2,5,8,AIR);
        p.fill(-1,1,-6,1,1,9,carpet);
        // Crest medallion above sign mount (sign sits cleanly at (0, 6, 10) attached to solid (0, 6, 9))
        p.fill(-2,8,9,2,9,9,p.accent);
        p.set(0,8,9,trim);
        for(int s:SIDES) {
            p.fill(s*5,2,7,s*9,4,7,p.glass);
            p.fill(s*5,7,7,s*9,9,7,p.glass);
            p.lamp(s*5,5,9);
            p.lamp(s*9,5,9);
        }
        // Ceiling & 2nd-floor wrap-around mezzanine gallery (y=6)
        p.fill(-12,11,-9,12,11,6,p.deck);
        p.fill(-12,6,-9,12,6,-6,p.deck);
        for(int s:SIDES) {
            p.fill(s*8,6,-6,s*12,6,6,p.deck);
            p.fill(s*8,7,-5,s*8,7,5,p.fence);
            p.set(s*8,8,-4,LANTERN); p.set(s*8,8,3,LANTERN);
        }
        p.fill(-8,7,-6,8,7,-6,p.fence);
        // 2.3.0 Twin grand staircases climbing smoothly from ground floor (y=1) to 2nd-floor mezzanine (y=6)!
        for(int s:SIDES) {
            int sx=s*9;
            for(int step=0;step<6;step++) {
                int sz=0-step; // z=0..-5, climbing NORTH
                int sy=1+step;
                p.fill(sx-1,1,sz,sx+1,sy-1,sz,stone);
                for(int dx=-1;dx<=1;dx++) p.step(sx+dx,sy,sz,STONE_BRICK_STAIRS,NORTH,false);
                p.fill(sx-1,sy+1,sz,sx+1,Math.min(10,sy+3),sz,AIR);
            }
            // Clear top mezzanine landing opening at z=-6..-7
            p.fill(sx-1,7,-7,sx+1,9,-5,AIR);
            p.fill(sx-1,6,-7,sx+1,6,-6,p.deck);
        }
        // Ground-floor Executive Reception Counter (z=-3, leaving (0,1,2) NPC spawn & center aisle wide open!)
        p.fill(-4,1,-4,4,1,-4,p.beam);
        p.fill(-3,1,-5,3,1,-5,p.deck);
        p.set(-3,2,-4,LANTERN); p.set(3,2,-4,LANTERN);
        p.set(0,1,-4,CARTOGRAPHY_TABLE);
        p.put(-2,1,-4,LECTERN.defaultBlockState().setValue(LecternBlock.FACING,SOUTH));
        p.put(2,1,-4,LECTERN.defaultBlockState().setValue(LecternBlock.FACING,SOUTH));
        // Corporate Bullion Vault (West wing) & Trade Cargo Showcase (East wing)
        p.fill(-12,1,-9,-8,1,-9,BOOKSHELF);
        p.fill(-12,2,-9,-8,4,-9,BOOKSHELF);
        p.fill(-12,1,-1,-11,2,4,GOLD_BLOCK);
        p.set(-11,2,1,idx==0?EMERALD_BLOCK:trim);
        p.fill(-10,1,-1,-10,3,4,IRON_BARS);
        p.fill(11,1,-2,12,2,4,BARREL);
        for(int z=-1;z<=3;z+=2) p.put(10,1,z,BARREL.defaultBlockState().setValue(BarrelBlock.FACING,WEST));
        p.set(11,1,-6,SMITHING_TABLE); p.set(11,1,-7,ANVIL); p.set(11,1,-8,LOOM);
        // Twin hanging atrium chandeliers
        for(int z:new int[]{-1,3}) {
            p.fill(-2,9,z,2,9,z,p.fence);
            p.fill(0,9,z-1,0,9,z+1,p.fence);
            p.set(0,10,z,CHAIN);
            p.lamp(-2,8,z); p.lamp(2,8,z); p.lamp(0,8,z);
        }
        // Monumental Faction Roofline above y=12
        switch(p.style) {
            case SAKURA -> Cathay.roof(p,0,12,-1,16,12,true);
            case SAFFRON,ASTRAL,NEUTRAL -> {
                houses.dome(0,12,-1,10);
                for(int s:SIDES) {
                    p.fill(s*12,12,-9,s*12,16,-9,pillar);
                    p.set(s*12,17,-9,trim);
                    p.fill(s*12,12,6,s*12,16,6,pillar);
                    p.set(s*12,17,6,trim);
                }
            }
            case FOUNDRY -> {
                for(int i=-2;i<=2;i++) {
                    p.fill(i*4-1,12,-10,i*4+1,13,7,p.tile);
                    p.fill(i*4,14,-10,i*4,14,7,GLASS);
                }
                for(int s:SIDES) {
                    for(int y=12;y<=22;y++) p.rim(s*10-1,y,-9,s*10+1,-7,y%4==0?BLACKSTONE:BRICKS);
                    p.set(s*10,21,-8,MAGMA_BLOCK); p.set(s*10,22,-8,CAMPFIRE);
                }
                sky.gear(0,14,10,3);
            }
            default -> {
                houses.hip(0,12,-1,15,11);
                if(p.style==SOUTHERN || p.style==WINDMILL) sky.clock(0,13,10);
            }
        }
        p.at(0,0,SOUTH);
    }

    private void plot(int x,int z,Direction facing,int row,int col) {
        p.at(x,z,facing);
        int v=Math.floorMod(row*3+col+p.style.ordinal()+p.random.nextInt(4),9);
        p.fill(-2,0,4,2,0,10,p.road);
        if(row==4 && col==1 || row==6 && col==4) {
            // Guard barracks, weapons racks, drill yard and signal mast.
            houses.house(0,0,3,6,9,false,true,4);
            for(int s:SIDES) {
                p.fill(s*9,1,-5,s*9,1,2,HAY_BLOCK);
                p.set(s*9,2,-4,TARGET);p.set(s*9,2,0,TARGET);
                p.set(s*5,1,5,SMITHING_TABLE);
                p.set(s*4,1,5,ANVIL);
            }
            p.flag(-10,1,5);
        } else if(v==0 || v==1) {
            sky.stall(-4,-2,p.accent); sky.stall(4,-2,v==0?WHITE_WOOL:YELLOW_WOOL);
            p.fill(-7,0,0,7,0,5,p.road);
            p.set(5,1,4,COMPOSTER);
            p.set(-5,1,4,BARREL);
            p.set(-5,2,4,LANTERN);
        } else if(v==2) {
            if(p.style==SAKURA) garden();
            else {
                sky.fountain(0,-2);
                for(int s:SIDES){sky.tree(s*6,-4,p.style==NORTHERN?SPRUCE_LEAVES:FLOWERING_AZALEA_LEAVES);
                    for(int i=-2;i<=2;i++)p.step(s*6,1,3+i,SPRUCE_STAIRS,s<0?WEST:EAST,false);}
            }
        } else if(v==3 && row>3) {
            sky.tower(0,0,-1,4,12);
            if(p.style==SAKURA) Cathay.roof(p,0,13,-1,7,6,false);
            else if(p.style==SAFFRON || p.style==ASTRAL)houses.dome(0,13,-1,5);
            else sky.battlements(0,12,-1,5);
        } else {
            boolean warehouse=v==4;
            int w=5+p.random.nextInt(2);
            houses.house(0,0,4,w,9,v>=6 && !warehouse,warehouse,v%4);
            for(int s:SIDES) {
                p.fill(s*8,1,-6,s*8,1,3,p.fence);
                p.set(s*8,2,3,LANTERN);
                p.set(s*8,2,-6,LANTERN);
            }
            p.set(-5,1,6,BARREL);
            p.set(5,1,6,switch(p.style){
                case SAKURA,SAFFRON->LOOM;case NORTHERN,FOUNDRY->BLAST_FURNACE;
                case ASTRAL->LECTERN;case LAGOON->SMOKER;default->CARTOGRAPHY_TABLE;});
        }
        p.at(0,0,SOUTH);
    }
    private void commons(int side,int z,boolean muster) {
        p.at(122*side,z,SOUTH);
        p.fill(-20,0,-16,20,0,16,p.road);
        p.rim(-20,0,-16,20,16,stone);
        for(int u:SIDES) for(int v:SIDES) {
            p.fill(u*19,1,v*15,u*19,5,v*15,p.beam);
            p.set(u*19,6,v*15,LANTERN);
        }
        if(muster) {
            // Open drill court, covered viewing stand and range.
            p.fill(-19,0,-10,19,0,10,COARSE_DIRT);
            for(int x=-18;x<=18;x+=6) {
                p.fill(x,1,-14,x,6,-14,p.beam);
                p.step(x,1,-10,SPRUCE_STAIRS,NORTH,false);
                p.fill(x,2,-13,x,2,-11,p.deck);
                p.set(x,3,-12,BARREL);
                p.set(x,4,-12,LANTERN);
            }
            p.fill(-19,7,-15,19,7,-9,p.tile);
            if(p.style==SAKURA)Cathay.roof(p,0,8,-12,19,4,false);
            for(int x=-16;x<=16;x+=4) if(Math.abs(x)>2){
                p.fill(x,1,9,x,2,9,HAY_BLOCK);p.set(x,3,9,TARGET);
                p.set(x,0,1,WHITE_CONCRETE);
            }
            for(int s:SIDES){
                p.flag(s<0?-19:14,1,-6);
                p.set(s*18,1,4,GRINDSTONE);p.set(s*18,1,5,SMITHING_TABLE);
                for(int j=-2;j<=2;j++)p.set(s*18,1,j,BARREL);
            }
        } else switch(p.style) {
            case SAKURA -> {
                // Axial drum hall, paired pavilions, lotus pools and a southern paifang.
                p.fill(-10,1,-13,10,2,2,STONE_BRICKS);
                for(int i=1;i<=2;i++)for(int x=-4;x<=4;x++)p.step(x,i,5-i,STONE_BRICK_STAIRS,NORTH,false);
                for(int x=-8;x<=8;x+=4)for(int j:new int[]{-11,0}){
                    p.fill(x,3,j,x,11,j,p.beam);p.set(x,3,j,CHISELED_STONE_BRICKS);
                    p.set(x,9,j+1,RED_WOOL);p.lamp(x,8,j+1);
                }
                p.fill(-8,3,-11,8,10,-11,RED_TERRACOTTA);
                p.fill(-2,3,-7,2,4,-5,DARK_OAK_PLANKS);
                p.fill(-2,5,-6,2,8,-6,RED_CONCRETE);
                p.fill(-1,5,-5,1,8,-5,BONE_BLOCK);
                p.fill(-9,11,-12,9,11,1,p.beam);
                Cathay.roof(p,0,12,-5,12,9,true);
                Cathay.arch(p,0,13);
                for(int u:SIDES) {
                    int x=15*u;
                    p.fill(x-5,-1,-9,x+5,0,8,PRISMARINE);
                    p.fill(x-4,0,-8,x+4,0,7,WATER);
                    for(int v:SIDES) for(int t:SIDES)p.fill(x+3*v,0,4*t,x+3*v,6,4*t,p.beam);
                    p.fill(x-3,1,-4,x+3,1,9,p.deck);
                    p.fill(x-4,6,-5,x+4,6,5,p.beam);
                    Cathay.roof(p,x,7,0,5,6,false);
                }
            }
            case WINDMILL,FOUNDRY -> {
                for(int s:SIDES) {
                    int x=11*s;
                    sky.tower(x,0,-3,6,20);
                    houses.hip(x,21,-3,8,8);
                    if(p.style==WINDMILL) {
                        for(int i=-9;i<=9;i++){
                            p.set(x+i,13+i,5,p.beam);p.set(x-i,13+i,5,p.beam);
                            if(Math.abs(i)>3) for(int k=1;k<=2;k++){
                                p.set(x+i,13+i+k,5,WHITE_WOOL);p.set(x-i,13+i-k,5,WHITE_WOOL);
                            }
                        }
                        p.fill(x,13,3,x,13,6,p.base);
                    } else {
                        sky.gear(x,13,4,6);p.fill(x,13,3,x,13,5,WAXED_COPPER_BLOCK);
                        for(int y=1;y<=31;y++)p.rim(x-2,y,-15,x+2,-11,y%5==0?BLACKSTONE:BRICKS);
                        p.set(x,30,-13,MAGMA_BLOCK);p.set(x,31,-13,CAMPFIRE);
                    }
                }
                p.fill(-5,17,-4,5,17,-2,p.deck);
                p.fill(-5,18,-4,5,18,-4,p.fence);p.fill(-5,18,-2,5,18,-2,p.fence);
            }
            case LAGOON,CORSAIR -> {
                p.fill(-18,-5,-14,18,0,14,PRISMARINE);
                p.fill(-17,-4,-13,17,-1,13,WATER);
                p.fill(-17,0,-13,17,0,13,AIR);
                p.fill(-2,0,-14,2,0,14,p.deck);
                for(int s:SIDES) {
                    water.crane(19*s,-3);
                    p.set(2*s,1,11,BARREL);
                    p.set(2*s,2,11,LANTERN);
                }
            }
            case ASTRAL,SAFFRON -> {
                for(int s:SIDES){
                    sky.tower(16*s,0,-2,3,18);
                    houses.dome(16*s,19,-2,4);
                }
                for(int x=-9;x<=9;x+=6)for(int v:SIDES)p.fill(x,1,9*v,x,12,9*v,QUARTZ_PILLAR);
                p.fill(-11,13,-11,11,13,11,p.base);
                houses.dome(0,14,0,11);
                sky.fountain(0,0);
                if(p.style==ASTRAL)sky.ring(0,28,0,6);
            }
            case NORTHERN -> {
                sky.tower(0,0,-3,9,22);
                sky.battlements(0,22,-3,10);
                sky.tower(0,23,-3,4,11);p.flag(0,34,-3);
                sky.stackLadder(0,1,33,-3);
                for(int s:SIDES) {
                    sky.tower(15*s,0,-2,4,16);
                    sky.battlements(15*s,16,-2,5);
                    p.fill(15*s-1,1,10,15*s+1,2,10,p.base);
                    p.set(15*s,3,10,CAMPFIRE);
                    p.flag(15*s,17,-2);
                }
            }
            default -> {
                for(int x=-18;x<=18;x+=6)for(int t:SIDES){
                    p.fill(x,1,11*t,x,8,11*t,QUARTZ_PILLAR);
                    p.set(x,8,11*t,CHISELED_QUARTZ_BLOCK);
                    if(x<18){
                        p.fill(x,9,11*t-2,x+6,9,11*t+2,p.tile);
                        p.step(x+1,8,11*t,QUARTZ_STAIRS,WEST,true);
                        p.step(x+5,8,11*t,QUARTZ_STAIRS,EAST,true);
                        p.lamp(x+3,8,11*t);
                    }
                }
                for(int x:new int[]{-15,-7,7,15})sky.stall(x,0,x<0?p.accent:BLUE_WOOL);
                sky.fountain(0,0);
            }
        }
        p.at(0,0,SOUTH);
    }

    private void garden() {
        p.fill(-8,0,-6,8,0,4,STONE_BRICKS);
        p.fill(-7,0,-5,7,0,3,WATER);
        p.fill(-7,-1,-5,7,-1,3,PRISMARINE);
        for(int s:SIDES){
            p.fill(5*s,1,-3,5*s,3,-3,MOSSY_COBBLESTONE);
            p.set(6*s,1,2,LILY_PAD);
            p.set(4*s,1,1,LILY_PAD);
        }
        p.fill(-1,1,-5,1,1,3,p.deck);
        for(int s:SIDES) p.fill(2*s,1,-4,2*s,2,2,MANGROVE_FENCE);
    }
    private void wall(int x,int z,boolean vertical) {
        int nx=vertical?Integer.signum(x):0,nz=vertical?0:Integer.signum(z);
        int t=vertical?z:x;
        for(int u=-2;u<=2;u++) {
            int a=x+u*nx,b=z+u*nz;
            p.fill(a,1,b,a,8,b,stone);
            if(u==2 && t%2==0) p.set(a,9,b,stone);
            if(u==2 && t%8==0) {
                p.fill(a+nx,1,b+nz,a+nx,7,b+nz,p.base);
                p.set(a,10,b,LANTERN);
            }
            if(u==-2 && t%3!=0)p.set(a,9,b,p.fence);
            if(u==2 && t%4==1)p.set(a,5,b,IRON_BARS);
            if(u==2 && t%6==0)p.set(a,6,b,p.accent);
        }
    }
    private void bastion(int x,int z) {
        sky.tower(x,0,z,5,16);
        p.fill(x-5,0,z-5,x+5,0,z+5,stone);
        p.fill(x-2,1,z-5,x+2,4,z+5,AIR);
        p.fill(x-5,1,z-2,x+5,4,z+2,AIR);
        p.fill(x-5,9,z-1,x+5,12,z+1,AIR);
        p.fill(x-1,9,z-5,x+1,12,z+5,AIR);
        p.fill(x-5,8,z-1,x+5,8,z+1,stone);
        p.fill(x-1,8,z-5,x+1,8,z+5,stone);
        if(p.style==SAKURA) Cathay.roof(p,x,17,z,7,7,false);
        else {
            sky.battlements(x,16,z,6);
            p.flag(x,17,z);
        }
    }
    private void gate() {
        for(int s:SIDES) {
            sky.tower(s*10,0,0,4,15);
            if(p.style==SAKURA)Cathay.roof(p,s*10,16,0,6,6,false);
            else sky.battlements(s*10,15,0,5);
            p.fill(s*5,1,-3,s*5,10,3,stone);
            p.fill(s*4,1,-3,s*4,7,-3,p.beam);
            p.fill(s*4,1,3,s*4,7,3,p.beam);
            p.fill(s*3,6,-3,s*3,7,3,stone);
            p.fill(s*4,8,4,s*4,12,4,p.accent);
            p.set(s*4,12,5,GOLD_BLOCK);
            p.lamp(s*4,7,4);
        }
        p.fill(-6,8,-4,6,9,4,stone);
        p.fill(-3,7,1,3,7,1,IRON_BARS);
        p.rim(-6,10,-4,6,4,p.fence);
        p.set(6,10,-3,stone);
        for(int s:SIDES) for(int t:SIDES) p.fill(s*5,10,t*3,s*5,14,t*3,p.beam);
        p.fill(-6,14,-4,6,14,4,cap);
        if(p.style==SAKURA) Cathay.roof(p,0,15,0,8,5,true);
        else houses.hip(0,15,0,7,5);
    }
    private void grove() {
        for(int i=0;i<1500;i++) {
            int x=p.random.nextInt(485)-242,z=p.random.nextInt(351)-239;
            int ax=Math.abs(x);
            if(Underground.reservesSurface(p.site,x,z,4))continue;
            // Include the canopy margin along the work sites, expanded colosseum arena, and gate approaches.
            if(ax<=64 && z>=-236 && z<=-192)continue;
            if(ax<=24 && z>=-212 && z<=-164)continue;
            if(ax<=6 && z>=-205 && z<=NORTH_WALL)continue;
            if(ax<=159 && Math.abs(z+60)<=6)continue;
            if(ax<156 && z>-170 && (z<53 || ax<103))continue;
            int y=p.ground(p.ox+x,p.oz+z)-65;
            if(y<0 || p.get(x,0,z)!=null || p.get(x,y+1,z)!=null)continue;
            if(i%5!=0) {
                p.set(x,y+1,z,switch(p.random.nextInt(8)){
                    case 0->POPPY;case 1->DANDELION;case 2->OXEYE_DAISY;case 3->CORNFLOWER;
                    case 4->FERN;default->SHORT_GRASS;
                });
                continue;
            }
            if(!canopyClear(x,y,z))continue;
            p.elevation=y;
            sky.tree(x,z,switch(p.style){case FOUNDRY,NORTHERN->SPRUCE_LEAVES;
                case LAGOON,SAFFRON->JUNGLE_LEAVES;case SAKURA->FLOWERING_AZALEA_LEAVES;
                default->OAK_LEAVES;});
            p.elevation=0;
        }
    }

    private boolean canopyClear(int x,int y,int z) {
        for(int u=x-3;u<=x+3;u++) for(int v=z-3;v<=z+3;v++) {
            for(int h=y+4;h<=y+8;h++) if(p.get(u,h,v)!=null) return false;
        }
        for(int h=y+2;h<=y+3;h++) if(p.get(x,h,z)!=null) return false;
        return true;
    }
}
