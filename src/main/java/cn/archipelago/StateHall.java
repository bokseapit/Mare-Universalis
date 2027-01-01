package cn.archipelago;

import net.minecraft.world.level.block.BarrelBlock;
import net.minecraft.world.level.block.LecternBlock;
import static net.minecraft.core.Direction.*;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.HarborPlan.SIDES;

/** A walk-in assembly hall with a faction-specific roofline, wings and forecourt. */
final class StateHall {
    private final HarborPlan p;
    private final TownHouses house;
    private final Skyline sky;

    StateHall(HarborPlan p,TownHouses house,Skyline sky) {
        this.p=p; this.house=house; this.sky=sky;
    }

    void build(int x) {
        p.at(x,-74,SOUTH);
        p.fill(-21,0,-16,21,0,16,p.road);
        p.rim(-20,0,-15,20,15,p.base);
        p.fill(-11,1,-13,11,3,10,p.base);
        for(int i=0;i<3;i++) for(int u=-6;u<=6;u++) {
            p.fill(u,0,13-i,u,i,13-i,p.base);
            p.step(u,i+1,13-i,STONE_BRICK_STAIRS,NORTH,false);
        }
        p.fill(-9,3,-12,9,3,7,p.deck);
        for(int y=4;y<=16;y++) {
            p.rim(-9,y,-12,9,6,y==9 || y==15?p.beam:y==4?p.base:p.wall);
        }
        for(int s:SIDES) {
            for(int z=-12;z<=6;z+=3) {
                p.fill(s*9,4,z,s*9,16,z,p.beam);
                if(z<6) for(int y:new int[]{5,11}) p.fill(s*9,y,z+1,s*9,y+2,z+2,p.glass);
                p.fill(s*10,4,z,s*10,14,z,p.base);
                p.step(s*10,15,z,STONE_BRICK_STAIRS,s<0?EAST:WEST,true);
            }
            for(int u:new int[]{3,6,9}) {
                p.fill(s*u,4,6,s*u,16,6,p.beam);
                p.fill(s*u,4,9,s*u,13,9,p.style==SOUTHERN || p.style==ASTRAL?QUARTZ_PILLAR:p.beam);
                p.set(s*u,4,9,p.base); p.set(s*u,13,9,p.base);
                if(u==9) continue;
                for(int y:new int[]{5,11}) p.fill(s*(u+1),y,6,s*(u+1),y+2,6,p.glass);
                p.fill(s*u,10,10,s*u,13,10,p.accent);
                p.set(s*u,12,11,GOLD_BLOCK);
            }
            for(int z:new int[]{-9,-3,3}) {
                p.fill(s*6,4,z,s*6,15,z,p.beam);
                p.fill(s*4,11,z,s*4,15,z,CHAIN);
                p.lamp(s*4,10,z);
            }
            p.fill(s*8,4,10,s*8,5,10,p.base);
            p.set(s*8,6,10,LANTERN);
        }
        p.fill(-2,4,6,2,10,6,AIR);
        p.fill(-10,14,7,10,14,10,p.base);
        p.fill(-10,15,7,10,15,10,p.slab);
        p.fill(-9,16,-12,9,16,6,p.deck);
        p.fill(-1,4,-7,1,4,9,p.style==ASTRAL?PURPLE_CARPET:p.style==NORTHERN?BLUE_CARPET:p.style==LAGOON?CYAN_CARPET:p.style==CORSAIR?BLACK_CARPET:RED_CARPET);
        buildFactionThrone();
        furnish();
        p.fill(-2,13,-3,2,13,-3,p.fence);
        p.fill(0,13,-5,0,13,-1,p.fence); p.fill(0,14,-3,0,15,-3,CHAIN);
        for(int s:SIDES) { p.lamp(2*s,12,-3); p.lamp(0,12,-3+2*s); }
        crown();
        p.at(0,0,SOUTH);
    }

    private void furnish() {
        for(int s:SIDES) {
            int wall=s*8,table=s*4;
            p.fill(wall,4,-11,wall,4,-5,p.beam);
            p.fill(wall,5,-11,wall,9,-5,BOOKSHELF);
            p.fill(wall,10,-11,wall,10,-5,p.beam);
            p.fill(wall,4,1,wall,4,4,BARREL);
            for(int z:new int[]{1,3}) {
                p.put(wall,5,z,BARREL.defaultBlockState().setValue(BarrelBlock.FACING,s<0?EAST:WEST));
            }
            p.set(wall,5,4,POTTED_BLUE_ORCHID);
            for(int z:new int[]{-10,-5,2}) {
                p.set(s*7,11,z,p.beam);
                p.set(wall,11,z,p.beam);
                p.lamp(s*7,10,z);
            }

            p.fill(table,4,-5,table,4,2,p.deck);
            p.step(table,4,-5,SPRUCE_STAIRS,SOUTH,true);
            p.step(table,4,2,SPRUCE_STAIRS,NORTH,true);
            p.set(table,4,-2,CARTOGRAPHY_TABLE);
            p.set(table,5,-4,LANTERN);
            p.set(table,5,1,POTTED_FERN);
            net.minecraft.world.level.block.Block councilSeat=councilChairBlock();
            for(int z:new int[]{-4,-2,0,2}) {
                p.step(s*3,4,z,councilSeat,s<0?EAST:WEST,false);
                p.step(s*5,4,z,councilSeat,s<0?WEST:EAST,false);
            }

            p.put(s*2,4,-7,LECTERN.defaultBlockState().setValue(LecternBlock.FACING,SOUTH));
            p.set(table,4,-9,CHISELED_STONE_BRICKS);
            p.set(table,5,-9,SOUL_LANTERN);
        }
    }

    private net.minecraft.world.level.block.Block councilChairBlock() {
        return switch(p.style) {
            case SAKURA -> DARK_OAK_STAIRS;
            case SOUTHERN,NEUTRAL -> QUARTZ_STAIRS;
            case NORTHERN -> SPRUCE_STAIRS;
            case SAFFRON -> ACACIA_STAIRS;
            case LAGOON -> DARK_PRISMARINE_STAIRS;
            case FOUNDRY -> WAXED_CUT_COPPER_STAIRS;
            case WINDMILL -> OAK_STAIRS;
            case CORSAIR -> BLACKSTONE_STAIRS;
            case ASTRAL -> PURPUR_STAIRS;
            default -> SPRUCE_STAIRS;
        };
    }

    /** 1.9.5 Ten culturally distinct high-tier thrones on the 1st-floor dais of StateHall. */
    private void buildFactionThrone() {
        net.minecraft.world.level.block.Block dais=switch(p.style) {
            case SAKURA -> RED_NETHER_BRICKS;
            case SOUTHERN,NEUTRAL -> CHISELED_QUARTZ_BLOCK;
            case NORTHERN -> POLISHED_DEEPSLATE;
            case SAFFRON -> CUT_SANDSTONE;
            case LAGOON -> PRISMARINE_BRICKS;
            case FOUNDRY -> POLISHED_BLACKSTONE_BRICKS;
            case WINDMILL -> BRICKS;
            case CORSAIR -> POLISHED_BLACKSTONE;
            case ASTRAL -> DEEPSLATE_TILES;
            default -> p.base;
        };
        net.minecraft.world.level.block.Block seat=councilChairBlock();
        net.minecraft.world.level.block.Block arm=switch(p.style) {
            case SAKURA,SAFFRON,SOUTHERN -> GOLD_BLOCK;
            case NORTHERN -> IRON_BLOCK;
            case LAGOON -> SEA_LANTERN;
            case FOUNDRY -> WAXED_COPPER_BLOCK;
            case CORSAIR -> BONE_BLOCK;
            case ASTRAL -> AMETHYST_BLOCK;
            case WINDMILL -> STRIPPED_OAK_LOG;
            default -> QUARTZ_PILLAR;
        };
        net.minecraft.world.level.block.Block light=switch(p.style) {
            case SAKURA -> SHROOMLIGHT;
            case LAGOON,ASTRAL,SAFFRON -> SEA_LANTERN;
            case CORSAIR,NORTHERN -> SOUL_LANTERN;
            default -> LANTERN;
        };
        // Stepped dais at y=4, dz=-11..-8, leaving dz=-7 completely open for the ruler to stand in front of the throne!
        p.fill(-3,4,-11,3,4,-9,dais);
        for(int x=-2;x<=2;x++) p.step(x,4,-8,seat,NORTH,false);
        p.fill(-1,5,-11,1,10,-11,p.accent);
        p.fill(-2,5,-11,-2,9,-11,arm);
        p.fill(2,5,-11,2,9,-11,arm);
        // Ornate throne chair at (0, 5, -10) with gilded/carved armrests & high canopy crown
        p.step(0,5,-10,seat,NORTH,false);
        p.set(-1,5,-10,arm);
        p.set(1,5,-10,arm);
        p.set(-1,6,-10,p.slab);
        p.set(1,6,-10,p.slab);
        p.fill(-2,10,-11,2,10,-9,dais);
        p.set(0,11,-10,GOLD_BLOCK);
        p.set(-3,5,-9,dais); p.set(-3,6,-9,light);
        p.set(3,5,-9,dais); p.set(3,6,-9,light);
        if(p.style==ASTRAL) {
            p.set(-2,11,-10,END_ROD); p.set(2,11,-10,END_ROD);
            p.set(0,8,-11,AMETHYST_BLOCK);
        } else if(p.style==CORSAIR) {
            p.set(-2,7,-10,IRON_BARS); p.set(2,7,-10,IRON_BARS);
            p.set(0,9,-11,BONE_BLOCK);
        } else if(p.style==FOUNDRY) {
            p.set(-2,11,-10,LIGHTNING_ROD); p.set(2,11,-10,LIGHTNING_ROD);
            p.set(0,8,-11,WAXED_COPPER_BLOCK);
        } else {
            p.set(0,9,-11,GOLD_BLOCK);
        }
    }

    private void crown() {
        switch(p.style) {
            case SOUTHERN -> {
                house.hip(0,17,-3,11,11);
                sky.clock(0,18,8);
                for(int s:SIDES) {
                    int x=16*s;
                    sky.tower(x,0,-6,3,23);
                    house.hip(x,24,-6,4,4);
                    for(int z=0;z<=12;z+=4) p.fill(x,1,z,x,6,z,QUARTZ_PILLAR);
                    p.fill(x-2,7,-3,x+2,7,13,p.base);
                    house.hip(x,8,5,3,9);
                }
            }
            case NORTHERN -> {
                sky.battlements(0,16,-3,10);
                sky.tower(0,17,-3,5,13); sky.battlements(0,30,-3,6); p.flag(0,31,-3);
                sky.stackLadder(0,18,29,-3);
                for(int s:SIDES) {
                    for(int z:new int[]{-10,8}) {
                        sky.tower(s*16,0,z,4,21); sky.battlements(s*16,21,z,5);
                    }
                    p.fill(s*16,1,-6,s*16,10,4,p.base);
                    for(int z=-6;z<=4;z+=2) p.set(s*16,11,z,p.base);
                }
            }
            case NEUTRAL -> {
                house.dome(0,17,-3,10);
                for(int s:SIDES) {
                    sky.tower(16*s,0,-8,4,10); house.dome(16*s,11,-8,5);
                    sky.stall(16*s,3,p.accent); sky.stall(16*s,11,YELLOW_WOOL);
                }
            }
            case SAKURA -> {
                // A two-eave throne hall on a stone terrace with a gold ridge.
                Cathay.roof(p,0,17,-3,13,11,false);
                p.fill(-9,18,-10,9,23,4,STRIPPED_MANGROVE_LOG);
                for(int i=-8;i<=8;i+=2)p.fill(i,19,4,i,22,4,YELLOW_STAINED_GLASS);
                Cathay.roof(p,0,24,-3,12,9,true);
                for(int s:SIDES){
                    sky.tower(16*s,0,-8,3,9);
                    Cathay.roof(p,16*s,10,-8,5,5,false);
                    for(int z=0;z<=10;z+=5)sky.tree(s*16,z,FLOWERING_AZALEA_LEAVES);
                }
            }
            case SAFFRON -> {
                house.dome(0,17,-3,10);
                for(int s:SIDES) for(int z:new int[]{-11,10}) {
                    int x=s*16;
                    sky.tower(x,0,z,2,25);
                    p.rim(x-3,21,z-3,x+3,z+3,p.base);
                    house.dome(x,26,z,3);
                }
                for(int s:SIDES) sky.fountain(s*16,0);
            }
            case LAGOON -> {
                house.hip(0,17,-3,12,12);
                for(int s:SIDES) for(int z:new int[]{-10,7}) {
                    int x=17*s;
                    for(int a:SIDES) for(int b:SIDES) p.fill(x+a*3,1,z+b*3,x+a*3,8,z+b*3,p.beam);
                    p.fill(x-3,8,z-3,x+3,8,z+3,p.deck);
                    p.lamp(x,7,z); house.hip(x,9,z,4,4);
                }
            }
            case CORSAIR -> {
                house.hip(0,17,-3,11,11);
                for(int s:SIDES) {
                    sky.tower(s*16,0,-8,4,17+s*4); sky.battlements(s*16,17+s*4,-8,5);
                    p.flag(s*16,18+s*4,-8);
                    p.fill(s*15,1,7,s*15,20,7,p.beam);
                }
                p.fill(-16,20,7,16,20,7,p.beam);
                for(int x=-12;x<=12;x++) p.fill(x,18-Math.abs(x)/4,7,x,19,7,x%4==0?RED_WOOL:BLACK_WOOL);
            }
            case FOUNDRY -> {
                for(int i=-2;i<=2;i++) {
                    int x=i*4;
                    p.fill(x-1,17,-13,x+1,18,6,p.tile);
                    p.fill(x,19,-13,x,19,6,GLASS);
                }
                for(int s:SIDES) {
                    int x=16*s;
                    for(int z:new int[]{-10,1}) {
                        for(int i=1;i<=29+4*s;i++) p.rim(x-2,i,z-2,x+2,z+2,i%5==0?p.base:BRICKS);
                        p.set(x,28+4*s,z,p.base); p.set(x,29+4*s,z,CAMPFIRE);
                    }
                    p.fill(x,1,10,x,9,10,p.base);
                    sky.gear(x,10,11,4);
                }
                p.fill(-16,10,10,16,10,10,WAXED_COPPER_BLOCK);
                sky.gear(0,15,11,4);
            }
            case ASTRAL -> {
                house.dome(0,17,-3,9); sky.ring(0,34,-3,7);
                for(int s:SIDES) for(int z:new int[]{-10,9}) {
                    int x=s*16;
                    for(int i=0;i<4;i++) p.fill(x-3+i,1+i*5,z-3+i,x+3-i,5+i*5,z+3-i,i%2==0?p.base:p.tile);
                    p.set(x,21,z,SEA_LANTERN); p.set(x,22,z,END_ROD);
                }
            }
            case WINDMILL -> {
                for(int i=0;i<=10;i++) {
                    for(int s:SIDES) {
                        int x=(10-i)*s;
                        for(int z=-13;z<=7;z++) p.step(x,17+i,z,p.stair,s<0?EAST:WEST,false);
                        p.fill(x,17+i,7,x,18+i,7,p.wall);
                        p.set(x,19+i,7,QUARTZ_SLAB);
                    }
                    p.fill(i-9,17+i,6,9-i,17+i,6,p.wall);
                }
                sky.clock(0,21,8);
                for(int s:SIDES) {
                    sky.tower(s*16,0,-6,4,14);
                    house.hip(s*16,15,-6,5,5);
                    sky.stall(s*16,7,s<0?GREEN_WOOL:ORANGE_WOOL);
                }
            }
            default -> throw new IllegalStateException();
        }
    }
}
