package cn.archipelago;

import cn.archipelago.IslandLayout.HarborStyle;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static net.minecraft.world.level.block.Blocks.*;

/** Survey the ground before placing the workshop, two side lots and the landing. */
final class Outpost {
    private static final HarborStyle[] PALETTES = {
        FOUNDRY,NORTHERN,NEUTRAL,WINDMILL,NORTHERN,FOUNDRY,LAGOON,ASTRAL,
        SOUTHERN,CORSAIR,LAGOON,SAFFRON,ASTRAL,SAKURA,SOUTHERN
    };
    private final HarborPlan p;
    private final long seed;
    private final int kind;
    private final Skyline sky;
    private final Waterfront dock;
    private final TownHouses houses;

    static HarborStyle palette(int kind) { return PALETTES[kind]; }

    Outpost(HarborPlan plan,long seed) {
        p=plan;
        this.seed=seed;
        kind=p.site.kind();
        sky=new Skyline(p);
        dock=new Waterfront(p);
        houses=new TownHouses(p);
    }

    private int height(int x,int z) {
        return SeaTerrain.surface(p.ox+x,p.oz+z,seed)-IslandLayout.PLAZA_Y;
    }

    private int survey(int x,int z) {
        int[] heights=new int[9];
        int i=0;
        for(int u=-4;u<=4;u+=4) for(int v=-4;v<=4;v+=4)
            heights[i++]=height(x+u,z+v);
        java.util.Arrays.sort(heights);
        return Math.max(0,heights[4]);
    }

    private void foundation(int x,int y,int z,Block surface,boolean pile) {
        int ground=height(x,z);
        if(ground>y) p.fill(x,y+1,z,x,ground,z,AIR);
        if(ground<y) {
            if(ground>=-1) p.fill(x,ground,z,x,y-1,z,p.base);
            else if(pile) p.fill(x,ground,z,x,y-1,z,p.beam);
            else p.set(x,y-1,z,p.deck);
        }
        p.set(x,y,z,surface);
    }

    private void lot(int x,int z,int level,int radius) {
        for(int u=-radius;u<=radius;u++) for(int v=-radius;v<=radius;v++) {
            boolean corner=(u+radius)%4==0 && (v+radius)%4==0;
            foundation(x+u,level,z+v,height(x+u,z+v)<0?p.deck:p.road,corner);
        }
    }

    static int bend(int ox,int oz,long seed,int z) {
        if(z<=24 || z>=76) return 0;
        int swing=Math.floorMod(SeaTerrain.mix(seed,ox,oz),29)-14;
        double t=Math.sin(Math.PI*(z-24)/52);
        return (int)Math.round(swing*t*t);
    }

    void build() {
        int center=survey(0,-4);
        lot(0,-4,center,9);
        p.elevation=center;
        landmark();
        p.elevation=0;
        int[] levels=new int[87];
        levels[5]=center;
        for(int z=6;z<=86;z++) {
            int prior=levels[z-1];
            int offset=bend(p.ox,p.oz,seed,z);
            // 2.11.10 Begin descending by z=56 so the main dock cleanly reaches y=0 by z=72 on every seed (zero cliff gap to piers!)
            int target=Math.clamp(height(offset,z),0,Math.max(0,56-z));
            levels[z]=Math.clamp(target,prior-1,prior+1);
            for(int x=offset-2;x<=offset+2;x++) {
                int y=levels[z];
                foundation(x,y,z,height(x,z)<0?p.deck:p.road,Math.abs(x-offset)==2 && z%5==0);
                if(y<prior) p.step(x-offset+bend(p.ox,p.oz,seed,z-1),prior,z-1,STONE_BRICK_STAIRS,Direction.NORTH,false);
                if(y>prior) p.step(x,y,z,STONE_BRICK_STAIRS,Direction.SOUTH,false);
            }
        }
        for(int side:HarborPlan.SIDES) {
            int branch=10+p.random.nextInt(10);
            int distance=(kind==1 || kind==7 || kind==10 ? 33 : 22)+p.random.nextInt(9);
            int x=side*distance, z=branch-7;
            int rise=distance-10;
            int y=Math.clamp(survey(x,z),Math.max(0,levels[branch]-rise),levels[branch]+rise);
            lot(x,z,y,7);
            int last=levels[branch];
            for(int i=3;i<distance-7;i++) {
                int h=last+Integer.signum(y-last);
                for(int dz=-1;dz<=1;dz++) {
                    int u=i*side,v=branch+dz;
                    foundation(u,h,v,height(u,v)<0?p.deck:p.road,i%4==0 && dz!=0);
                    if(h!=last) p.step(h>last?u:u-side,Math.max(h,last),v,STONE_BRICK_STAIRS,
                        (h>last)==(side>0)?Direction.EAST:Direction.WEST,false);
                }
                last=h;
            }
            p.at(x,z,Direction.SOUTH);
            p.elevation=y;
            annex(side);
            p.set(3,1,6,station());
            p.set(-3,1,6,BARREL);
            p.set(-3,2,6,LANTERN);
            p.at(0,0,Direction.SOUTH);
            p.elevation=0;
            pier(side);
        }
        landscape();
    }

    private void annex(int side) {
        boolean store=side<0 && (kind==0 || kind==2 || kind==4 || kind==9 || kind==12);
        if(kind==1) {
            sky.tower(0,0,0,5,side<0?10:7);
            sky.battlements(0,side<0?10:7,0,6);
            p.elevation+=side<0?10:7;
            dock.outpostCannon(-3,0);
            p.elevation-=side<0?10:7;
            p.set(0,1,-3,side<0?ANVIL:SMITHING_TABLE);
        } else if(kind==11 || (kind==7 && side<0)) {
            for(int i=0;i<12;i++) {
                double a=i*Math.PI/6;
                int x=(int)Math.round(Math.cos(a)*5),z=(int)Math.round(Math.sin(a)*5);
                if(z==5 || (kind==11 && p.random.nextInt(5)==0)) continue;
                int n=kind==7?5:2+p.random.nextInt(6);
                p.fill(x,1,z,x,n,z,kind==7?QUARTZ_PILLAR:MOSSY_STONE_BRICKS);
                p.set(x,n+1,z,kind==7?AMETHYST_BLOCK:CHISELED_SANDSTONE);
            }
            p.fill(-2,1,-2,2,1,2,p.base);
            p.set(0,2,0,kind==7?LECTERN:SEA_LANTERN);
        } else if(side<0 && (kind==6 || kind==10)) {
            p.rim(-6,1,-6,6,6,p.fence);
            p.fill(-1,1,6,1,1,6,AIR);
            p.fill(-4,-4,-4,4,0,4,PRISMARINE);
            p.fill(-3,-3,-3,3,0,3,WATER);
            for(int i:HarborPlan.SIDES) for(int j:HarborPlan.SIDES) {
                p.set(i*2,-3,j*2,SEA_LANTERN);
                p.set(i*2,-2,j*2,i>0?BUBBLE_CORAL_BLOCK:FIRE_CORAL_BLOCK);
                p.fill(i*5,1,j*5,i*5,4,j*5,p.beam);
                p.set(i*5,5,j*5,LANTERN);
            }
        } else if(side>0 && (kind==3 || kind==4 || kind==13)) {
            for(int u=-5;u<=5;u+=2) for(int v=-5;v<=3;v+=2) {
                if(u==-1 || u==1) continue;
                p.set(u,0,v,GRASS_BLOCK);
                p.set(u,1,v,kind==3?MELON:kind==4?SPRUCE_SAPLING:
                    (v%3==0?ALLIUM:CORNFLOWER));
            }
            for(int i:HarborPlan.SIDES) {
                p.fill(i*6,1,-6,i*6,1,5,p.fence);
                p.fill(i*2,1,5,i*2,4,5,p.beam);
            }
            p.fill(-2,4,5,2,4,5,p.beam);
            p.lamp(0,3,5);
        } else if(side>0 && (kind==0 || kind==5 || kind==12)) {
            dock.crane(3,-2);
            for(int u=-5;u<=-2;u++) for(int v=-5;v<=1;v++) {
                int h=p.random.nextInt(3)+1;
                p.fill(u,1,v,u,h,v,kind==0?RAW_COPPER_BLOCK:kind==5?COAL_BLOCK:AMETHYST_BLOCK);
            }
            p.fill(-5,1,3,-2,1,3,BLAST_FURNACE);
        } else if(side>0 && (kind==2 || kind==9 || kind==14)) {
            sky.stall(0,-3,p.accent);
            sky.stall(0,3,WHITE_WOOL);
            p.flag(-5,1,-2);
        } else {
            houses.house(0,0,4,5,8,!store && p.random.nextBoolean(),store,side<0?3:1);
        }
    }

    private void pier(int side) {
        int length=switch(kind) {
            case 1,7,10 -> 19;
            case 2,6,9 -> side<0?24:7;
            case 0,4,5,12 -> side<0?14:6;
            case 3,8,13 -> side>0?11:4;
            default -> 6;
        };
        int start=kind==1?73:(kind==2 || kind==9 || kind==10)?78:80;
        // 2.11.10 Bridge any main-road bend offset at z=start..86 so piers & headland cannons always join the main dock flush at y=0
        for(int z=start;z<=86;z++) {
            int offset=bend(p.ox,p.oz,seed,z);
            int fromX=Math.min(offset, side*3), toX=Math.max(offset, side*3);
            for(int x=fromX;x<=toX;x++) foundation(x,0,z,p.deck,Math.abs(x)==3 && z%5==0);
        }
        for(int u=3;u<=length;u++) {
            int back=u<8?start:kind==1?77:80;
            int front=u<8?86:kind==1?86:kind==10?83:85;
            if(kind==1 && u>=14) { back=70; front=89; }
            if((kind==2 || kind==9) && u>18) { back=74; front=95; }
            for(int z=back;z<=front;z++)
                foundation(side*u,0,z,p.deck,(u==3 || u%5==0 || u==length) && (z==back || z==front || z%6==0));
            // 2.4.0 Add climb-out ladders along resource-island pier edges every 5 blocks so NPCs can climb back up!
            if(u%5==0 || u==length) {
                p.quayAccess.ladder(p,side*u,front,Direction.SOUTH,-2,p.beam);
                p.quayAccess.ladder(p,side*u,back,Direction.NORTH,-2,p.beam);
            }
            if(u==length) {
                p.fill(side*u,1,front,side*u,3,front,p.fence);
                p.set(side*u,4,front,LANTERN);
                // 2.11.10 Outer-headland water climb-out ladders right beside fortress coastal cannons
                if(kind==1) {
                    Direction outFace = side > 0 ? Direction.EAST : Direction.WEST;
                    for(int lz : new int[]{75, 85}) {
                        p.quayAccess.ladder(p,side*u,lz,outFace,-2,p.beam);
                    }
                }
            }
        }
        p.set(Math.min(5,length)*side,1,82,BARREL);
        if(kind==9 || kind==2) dock.crane(side*5,81);
        if(kind==1) {
            sky.tower(side*16,0,74,2,7);
            sky.battlements(side*16,7,74,3);
            dock.outpostCannon(side*16,85);
        }
        if(side<0 && (kind==0 || kind==4 || kind==5 || kind==12)) dock.crane(-11,82);
        if(side<0 && kind==2) sky.stall(-21,79,BLUE_WOOL);
        if(kind==7 || kind==10) {
            for(int u=7;u<=19;u+=4) {
                p.fill(u*side,1,80,u*side,2,80,p.base);
                p.set(u*side,3,80,SEA_LANTERN);
            }
        }
    }

    private Block station() {
        return switch(kind) {
            case 0,5,12 -> BLAST_FURNACE;
            case 1,9 -> SMITHING_TABLE;
            case 3 -> COMPOSTER;
            case 4 -> CRAFTING_TABLE;
            case 6,10 -> SMOKER;
            case 7,11 -> BOOKSHELF;
            case 13 -> BREWING_STAND;
            default -> CARTOGRAPHY_TABLE;
        };
    }

    private void landmark() {
        switch(kind) {
            case 0,12 -> {
                dock.crane(5,-7);
                for(int x=-7;x<=1;x++) for(int z=-11;z<=-3;z++) {
                    int depth=Math.min(4,5-Math.max(Math.abs(x+3),Math.abs(z+7)));
                    p.fill(x,-depth+1,z,x,0,z,AIR);
                    Block ore=kind==12?AMETHYST_BLOCK:(x+z)%2==0?IRON_ORE:COPPER_ORE;
                    p.set(x,-depth,z,p.random.nextInt(3)==0?ore:STONE);
                    if(kind==12 && depth>1 && x%2==0 && z%2==0) {
                        p.set(x,-depth,z,BUDDING_AMETHYST);
                        p.set(x,1-depth,z,AMETHYST_CLUSTER);
                    }
                }
                p.fill(-7,1,0,-4,1,0,FURNACE);
                p.set(-5,2,0,LANTERN);
            }
            case 1 -> {
                for(int s:HarborPlan.SIDES) {
                    sky.tower(s*5,0,-7,3,11);
                    sky.battlements(s*5,11,-7,4);
                    dock.outpostCannon(s*5,1);
                }
                p.fill(-2,6,-7,2,8,-6,p.base);
                p.flag(0,9,-7);
                p.set(-5,1,-7,SMITHING_TABLE);
                p.set(5,1,-7,GRINDSTONE);
            }
            case 2 -> {
                for(int x:new int[]{-5,5}) for(int z:new int[]{-9,-2})
                    sky.stall(x,z,x*z>0?CYAN_WOOL:ORANGE_WOOL);
                sky.fountain(0,-6);
                p.set(4,1,-3,CARTOGRAPHY_TABLE);
                p.set(-4,1,-3,COMPOSTER);
            }
            case 3,13 -> {
                for(int s:HarborPlan.SIDES) {
                    for(int i=2;i<=7;i++) for(int z=-10;z<=1;z++) {
                        int x=s*i;
                        if(i==5) { p.set(x,0,z,WATER); continue; }
                        if(kind==3) {
                            p.put(x,0,z,FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE,7));
                            p.put(x,1,z,(s<0?WHEAT:CARROTS).defaultBlockState().setValue(CropBlock.AGE,7));
                        } else {
                            p.set(x,0,z,SOUL_SAND);
                            p.put(x,1,z,NETHER_WART.defaultBlockState().setValue(NetherWartBlock.AGE,3));
                        }
                    }
                    if(kind==13) {
                        for(int dx:new int[]{2,7}) for(int z:new int[]{-11,2})
                            p.fill(s*dx,1,z,s*dx,4,z,p.beam);
                        p.fill(s*5-4,5,-11,s*5+3,5,2,GLASS);
                    } else p.fill(s*6-1,1,3,s*6+1,2,4,HAY_BLOCK);
                }
            }
            case 4 -> {
                for(int i=0;i<4;i++) for(int j=0;j<4-i;j++)
                    for(int z=-10;z<0;z++) p.put(-7+j*2+i,i+1,z,
                        SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.Z));
                houses.house(4,0,-2,4,8,false,false,2);
            }
            case 5 -> {
                for(int x:new int[]{-5,5}) {
                    for(int y=1;y<16;y++) p.rim(x-2,y,-9,x+2,-5,y%4==0?POLISHED_BASALT:BLACKSTONE);
                    p.set(x,14,-7,MAGMA_BLOCK);
                    p.set(x,15,-7,CAMPFIRE);
                    p.fill(x-1,1,-5,x+1,2,-5,BLAST_FURNACE);
                    p.set(x,1,-2,ANVIL);
                }
                sky.gear(0,7,-5,4);
                p.fill(-3,7,-6,3,7,-6,p.beam);
            }
            case 6,10 -> {
                for(int s:HarborPlan.SIDES) {
                    int x=5*s;
                    p.fill(x-3,-4,-11,x+3,0,0,PRISMARINE_BRICKS);
                    p.fill(x-2,-3,-10,x+2,0,-1,WATER);
                    for(int z=-9;z<=-2;z+=3) {
                        p.set(x,-3,z,SEA_LANTERN);
                        p.set(x+s,-2,z,kind==10?BRAIN_CORAL_BLOCK:TUBE_CORAL_BLOCK);
                    }
                    if(kind==6) {
                        for(int i:new int[]{-3,3}) p.fill(x+i,1,0,x+i,5,0,p.beam);
                        p.fill(x-3,5,0,x+3,5,0,p.beam);
                        p.fill(x-2,3,0,x+2,4,0,COBWEB);
                    }
                }
                if(kind==10) {
                    p.set(0,1,-11,SEA_LANTERN);
                    sky.ring(0,7,-11,5);
                }
            }
            case 7 -> {
                sky.tower(0,0,-6,5,7);
                houses.dome(0,8,-6,6);
                sky.ring(0,21,-6,6);
                p.set(0,1,-6,ENCHANTING_TABLE);
            }
            case 8 -> {
                dock.beacon(0,-5);
                p.fill(0,1,-2,0,3,-2,AIR);
                p.set(4,1,1,CARTOGRAPHY_TABLE);
            }
            case 9 -> {
                p.fill(0,1,-12,0,1,2,p.beam);
                for(int s:HarborPlan.SIDES) for(int z=-11;z<=1;z+=2) {
                    int w=Math.min(5,7-Math.abs(z+5));
                    for(int i=1;i<=w;i++) p.set(i*s,1+i/2,z,p.deck);
                    p.fill(w*s,1+w/2,z,w*s,5,z,p.beam);
                }
                dock.crane(7,-7);
            }
            case 11 -> {
                for(int x:new int[]{-6,-3,3,6}) for(int z:new int[]{-10,-4,2}) {
                    int h=3+p.random.nextInt(6);
                    p.fill(x,1,z,x,h,z,CHISELED_SANDSTONE);
                    p.set(x,h+1,z,MOSSY_STONE_BRICKS);
                }
                p.fill(-2,1,-8,2,1,-4,DARK_PRISMARINE);
                p.set(0,2,-6,CHEST);
                p.set(0,1,-6,SEA_LANTERN);
            }
            case 14 -> {
                sky.tower(0,0,-6,4,14);
                houses.hip(0,15,-6,5,5);
                sky.clock(0,10,-1);
                p.flag(0,18,-6);
                p.set(-3,1,1,LECTERN);
            }
            default -> throw new IllegalArgumentException("Unknown island "+kind);
        }
    }

    private void landscape() {
        int attempts=kind==4?220:95;
        for(int i=0;i<attempts;i++) {
            int x=p.random.nextInt(139)-69,z=p.random.nextInt(135)-72;
            if(Math.abs(x)<53 && z>=-18 && z<26 || Math.abs(x-bend(p.ox,p.oz,seed,z))<8 && z>0) continue;
            int y=height(x,z);
            if(y<1 || z>=65 || p.get(x,y+1,z)!=null) continue;
            if(kind==0 || kind==5 || kind==12) {
                Block b=kind==0?IRON_ORE:kind==5?OBSIDIAN:AMETHYST_BLOCK;
                p.fill(x,y-1,z,x,y+1,z,b);
            } else {
                p.elevation=y;
                sky.tree(x,z,kind==4?SPRUCE_LEAVES:kind==13?CHERRY_LEAVES:OAK_LEAVES);
                p.elevation=0;
            }
        }
    }
}
