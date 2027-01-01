package cn.archipelago;

import cn.archipelago.CivicLife.BuildingType;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import static net.minecraft.core.Direction.*;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.HarborPlan.SIDES;

final class TownHouses {
    static final int INN=4;
    private final HarborPlan p;

    TownHouses(HarborPlan plan) { p=plan; }

    void build() {
        for(var lot:CivicLife.buildingCatalog(p.site,p.seed)) {
            int x=lot.localX(),y=lot.floorY()-IslandLayout.PLAZA_Y;
            boolean hall=lot.type()==BuildingType.EXCHANGE_HALL;
            int r=hall?x<0?6:5:Math.abs(x)==25?5:4;
            int depth=hall?10:8;
            boolean tall=switch(lot.type()) {
                case RESIDENCE -> x>0 || p.style==WINDMILL;
                case WEAPON_SHOP -> true;
                case ARMOR_SHOP -> p.style==SAKURA;
                case GROCER -> p.style==CORSAIR;
                case TAVERN -> true;
                default -> false;
            };
            house(x,y,lot.localZ()+depth/2,r,depth,tall,lot.type());
        }
        for(int side:SIDES) terrace(side);
        if(p.style==CORSAIR) {
            pirateStreet(37,10);
            pirateStreet(-37,10);
        }
    }

    void pirateStreet(int x,int z) {
        p.fill(x-2,0,z-1,x+2,0,z+1,p.base);
        p.fill(x-2,1,z,x-2,6,z,STRIPPED_DARK_OAK_LOG);
        p.fill(x-2,6,z,x+1,6,z,STRIPPED_DARK_OAK_LOG);
        p.set(x,5,z,CHAIN);
        p.fill(x-1,3,z-1,x+1,3,z+1,IRON_BARS);
        p.rim(x-1,4,z-1,x+1,z+1,IRON_BARS);
        p.set(x,4,z,IRON_BARS);
        p.set(x-2,5,z+1,RED_WOOL);
        p.set(x-1,5,z+1,BLACK_WOOL);
        p.set(x-2,4,z+1,BLACK_WOOL);
        p.set(x-2,1,z+1,CAULDRON);
        p.set(x-2,2,z+1,CAMPFIRE);
        p.fill(x+2,1,z-1,x+2,2,z-1,BARREL);
        p.put(x+2,1,z+1,BARREL.defaultBlockState().setValue(BarrelBlock.FACING,SOUTH));
    }

    private void terrace(int side) {
        int x=28*side;
        p.fill(x-4,4,-32,x+4,4,-26,GRASS_BLOCK);
        p.fill(x-2,4,-31,x+2,4,-26,p.road);
        p.step(x-2,5,-30,SPRUCE_STAIRS,EAST,false);
        p.step(x+2,5,-30,SPRUCE_STAIRS,WEST,false);
        for(int s:SIDES) {
            p.set(x+s*3,5,-31,BARREL);
            p.set(x+s*3,6,-31,LANTERN);
            p.set(x+s*4,5,-28,s<0?POPPY:FERN);
            p.set(x+s*3,5,-27,DANDELION);
        }
    }

    void house(int c,int y,int f,int r,int depth,boolean tall,boolean hall,int type) {
        house(c,y,f,r,depth,tall,hall,type,null);
    }

    void house(int c,int y,int f,int r,int depth,boolean tall,BuildingType use) {
        int facade=switch(use) {
            case RESIDENCE -> 0;
            case WEAPON_SHOP -> 3;
            case ARMOR_SHOP -> 2;
            case GROCER, ASTRAL_SHOP -> 1;
            case TAVERN, EXCHANGE_HALL, CORP_HQ, GUILD_HALL -> INN;
        };
        house(c,y,f,r,depth,tall,use==BuildingType.EXCHANGE_HALL,facade,use);
    }

    private void house(int c,int y,int f,int r,int depth,boolean tall,boolean hall,int type,BuildingType use) {
        tall=tall && !hall;
        int l=c-r, e=c+r, b=f-depth;
        int h=hall?7:tall?10:5;
        int roof=y+h;
        int facade=!hall && type==INN?1:type;
        Block plaster=switch(p.style) {
            case SOUTHERN -> facade==1 ? WHITE_TERRACOTTA : facade==3 ? SMOOTH_SANDSTONE : p.wall;
            case NEUTRAL -> facade==3 ? YELLOW_TERRACOTTA : facade==1 ? TERRACOTTA : p.wall;
            case CORSAIR -> facade%2==0 ? SPRUCE_PLANKS : p.wall;
            case WINDMILL -> facade==2 ? RED_TERRACOTTA : facade==1 ? WHITE_TERRACOTTA : p.wall;
            default -> p.wall;
        };
        p.fill(l,y,b,e,y,f,p.base);
        p.fill(l+1,y,b+1,e-1,y,f-1,p.deck);
        p.fill(c-1,y,f+1,c+1,y,f+2,p.road);
        for(int j=1;j<=h;j++) {
            Block material=j==1?p.base:j%5==0 || j==h?p.beam:plaster;
            p.rim(l,y+j,b,e,f,material);
        }
        if(tall) p.fill(l+1,y+5,b+1,e-1,y+5,f-1,p.deck);
        for(int x:new int[]{l,e}) {
            for(int z:new int[]{b,f,(b+f)/2}) {
                p.fill(x,y+1,z,x,roof,z,p.beam);
                p.set(x,y+1,z,p.base);
                p.set(x,roof,z,p.deck);
            }
            for(int j=y;j<=(tall?y+5:y);j+=5) {
                for(int z:new int[]{b+2,f-2}) p.fill(x,j+2,z,x,j+3,z,p.glass);
                p.fill(x,j+2,b,x,j+3,b,p.beam);
                int outside=x+(x==l?-1:1);
                for(int z:new int[]{b+2,f-2}) {
                    // Lagoon walkways sometimes run directly along the wall.
                    if(p.style==LAGOON && j==y) {
                        p.set(outside,j+4,z,p.deck);
                        if(z==b+2) p.lamp(outside,j+3,z);
                        else p.panel(outside,j+3,z,x==l?WEST:EAST);
                        continue;
                    }
                    p.step(outside,j+1,z,p.stair,x==l?EAST:WEST,true);
                    if(hall) {
                        p.fill(outside,j+2,z,outside,j+3,z,IRON_BARS);
                    } else {
                        p.set(outside,j+2,z,switch(p.style) {
                            case FOUNDRY, CORSAIR -> LANTERN;
                            case SAKURA -> POTTED_BAMBOO;
                            case SAFFRON -> POTTED_CACTUS;
                            case LAGOON -> POTTED_BAMBOO;
                            case NORTHERN -> POTTED_SPRUCE_SAPLING;
                            default -> z==b+2 ? POTTED_FERN : POTTED_ORANGE_TULIP;
                        });
                        p.panel(outside,j+2,z+1,x==l?WEST:EAST);
                        p.panel(outside,j+3,z+1,x==l?WEST:EAST);
                    }
                }
            }
            for(int j=y+4;j<roof;j+=5)
                for(int z:new int[]{b,f}) p.step(x+(x==l?-1:1),j,z,SPRUCE_STAIRS,x==l?EAST:WEST,true);
        }
        for(int side:SIDES) {
            int x=c+side*(r-2);
            for(int j=y;j<=(tall?y+5:y);j+=5) {
                p.fill(x,j+2,b,x,j+3,b,p.glass);
                p.fill(x,j+2,f,x,j+3,f,p.glass);
                for(int dx:SIDES) for(int k=2;k<=3;k++) p.panel(x+dx,j+k,f+1,SOUTH);
                p.set(x,j+1,f+1,p.deck);
                p.set(x,j+2,f+1,hall?LANTERN:side<0?POTTED_BLUE_ORCHID:POTTED_RED_TULIP);
                if(!hall) p.fill(c+side,j+1,f,c+side,j+4,f,p.beam);
            }
        }
        if(hall) {
            p.fill(c-1,y+1,f,c+1,y+4,f,AIR);
            for(int side:SIDES) {
                p.fill(c+2*side,y+1,f,c+2*side,y+5,f,p.beam);
                p.step(c+side,y+4,f,SPRUCE_STAIRS,side<0?WEST:EAST,true);
            }
            p.fill(c-1,y+5,f,c+1,y+5,f,p.beam);
            p.put(c,y+5,f+1,SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING,SOUTH));
            p.fill(c,y+6,f,c,y+6,f+3,p.beam);
            p.fill(c,y+4,f+3,c,y+5,f+3,CHAIN);
            p.lamp(c,y+3,f+3);
            hallInterior(c,y,b,f,r);
        } else {
            door(c,y,f,use!=null);
            if(use==null || use==BuildingType.RESIDENCE) room(c,y,b,f,r,type);
            else shopRoom(c,y,b,f,r,use);
            // The entry and return destination stay clear for residents and stallkeepers.
            if(use==BuildingType.RESIDENCE) p.fill(c,y+1,f-2,c,y+1,f-1,AIR);
            if(tall) {
                room(c,y+5,b,f,r,0);
                // 2.3.0 Guarantee unobstructed 2nd-floor ladder stairwell + walk-off headroom on BOTH floors!
                p.fill(l+1,y+1,b+1,l+2,y+4,b+1,AIR);
                p.fill(l+1,y+5,b+1,l+1,y+8,b+1,AIR);
                p.fill(l+2,y+6,b+1,l+2,y+8,b+1,AIR);
                p.fill(l+1,y+6,b+2,l+2,y+8,b+2,AIR);
                p.set(l+2,y+5,b+1,p.deck);
                p.set(l+1,y+5,b+2,p.deck);
                ladder(l+1,y+1,y+5,b+1,EAST);
                door(c,y+5,f);
                p.fill(c-2,y+5,f+1,c+2,y+5,f+2,p.deck);
                p.fill(c-2,y+6,f+2,c+2,y+6,f+2,p.fence);
                for(int s:SIDES) {
                    p.set(c+2*s,y+6,f+1,p.fence);
                    p.fill(c+2*s,y+1,f+2,c+2*s,y+4,f+2,p.fence);
                }
                p.lamp(c,y+4,f+2);
            } else if(use==null) {
                for(int dx=-2;dx<=2;dx++) {
                    Block cloth=dx%2==0?p.accent:WHITE_WOOL;
                    p.set(c+dx,y+4,f+1,cloth);
                    p.set(c+dx,y+3,f+2,cloth);
                }
                for(int s:SIDES) p.fill(c+s*2,y+1,f+2,c+s*2,y+2,f+2,p.fence);
            }
        }
        p.fill(l+1,roof,b+1,e-1,roof,f-1,p.deck);
        switch(p.style) {
            case SAFFRON -> windcatcher(c,roof,b,f,r,hall);
            case ASTRAL -> {
                p.rim(l-1,roof,b-1,e+1,f+1,p.slab);
                p.rim(l,roof+1,b,e,f,GOLD_BLOCK);
                dome(c,roof+1,(b+f)/2,Math.min(4,r-1));
                for(int x:new int[]{l,e}) for(int z:new int[]{b,f}) {
                    p.fill(x,roof+1,z,x,roof+2,z,p.base);
                    p.set(x,roof+3,z,END_ROD);
                }
            }
            case SAKURA -> {
                hip(c,roof,(b+f)/2,r+2,depth/2+2);
                for(int x:new int[]{l-1,e+1}) {
                    p.set(x,roof-1,f+1,RED_WOOL); p.lamp(x,roof-2,f+1);
                }
            }
            case LAGOON -> {
                // Double-tier tropical bamboo overhang with ventilated clerestory ring
                hip(c,roof,(b+f)/2,r+2,depth/2+2);
                int mz=(b+f)/2;
                int cr=Math.max(2,r-2), cd=Math.max(2,depth/2-2);
                p.rim(c-cr,roof+2,mz-cd,c+cr,mz+cd,BAMBOO_FENCE);
                p.fill(c-cr,roof+3,mz-cd,c+cr,roof+3,mz+cd,HAY_BLOCK);
                p.fill(c-cr+1,roof+4,mz-cd+1,c+cr-1,roof+4,mz+cd-1,BAMBOO_SLAB);
            }
            case SOUTHERN -> {
                // Mediterranean terracotta hip roof with brick-stair cornice corbels & ridge crest
                for(int x=l;x<=e;x+=2) {
                    p.step(x,roof-1,f+1,BRICK_STAIRS,NORTH,true);
                    p.step(x,roof-1,b-1,BRICK_STAIRS,SOUTH,true);
                }
                hip(c,roof,(b+f)/2,r+1,depth/2+1);
                p.fill(c-1,roof+Math.min(r+1,depth/2+1)/2+1,(b+f)/2,c+1,roof+Math.min(r+1,depth/2+1)/2+1,(b+f)/2,BRICK_SLAB);
            }
            case FOUNDRY -> {
                // Industrial sawtooth monitor skylight + copper duct + active smokestack
                if(hall) {
                    for(int x=c-3;x<=c+3;x+=6) gable(x,roof,b,f,2,p.wall);
                    p.fill(l,roof,b,e,roof,b,p.base);
                } else {
                    gable(c,roof,b,f,r,plaster);
                    p.fill(c-2,roof+2,b+2,c+2,roof+2,f-2,GLASS);
                    p.fill(c-1,roof+3,b+2,c+1,roof+3,f-2,WAXED_EXPOSED_CUT_COPPER_SLAB);
                }
                chimney(l+1,roof,b+2,7);
                p.set(l+1,roof+8,b+2,CAMPFIRE);
            }
            case NEUTRAL -> {
                // Hanseatic oxidized-copper Mansard roof with attic dormer window
                mansard(c,roof,b,f,r,plaster);
            }
            case CORSAIR -> {
                // Weathered patched driftwood roof with crow's-nest watch rail
                gable(c,roof,b,f,r,plaster);
                p.fill(c-1,roof+r+2,b+2,c+1,roof+r+2,b+4,SPRUCE_PLANKS);
                p.rim(c-1,roof+r+3,b+2,c+1,b+4,DARK_OAK_FENCE);
                p.set(c+1,roof+r+4,b+2,LANTERN);
            }
            default -> {
                gable(c,roof,b,f,r,plaster);
                if(facade%2==0 || p.style==NORTHERN) chimney(e-1,roof,b+2,5);
            }
        }
        if(use!=null && use!=BuildingType.RESIDENCE && !hall) shopFront(c,y,f,use);
        if(use!=null && p.style==CORSAIR) corsairFront(c,y,f,r,hall);
    }

    private void shopFront(int c,int y,int f,BuildingType use) {
        Block[] cloth=switch(use) {
            case WEAPON_SHOP -> new Block[]{RED_WOOL,GRAY_WOOL};
            case ARMOR_SHOP -> new Block[]{BLUE_WOOL,LIGHT_GRAY_WOOL};
            case GROCER -> new Block[]{GREEN_WOOL,YELLOW_WOOL};
            case TAVERN -> new Block[]{ORANGE_WOOL,RED_WOOL};
            case ASTRAL_SHOP -> new Block[]{PURPLE_WOOL,GOLD_BLOCK};
            case CORP_HQ -> new Block[]{BLUE_WOOL,GOLD_BLOCK};
            case GUILD_HALL -> new Block[]{RED_WOOL,YELLOW_WOOL};
            default -> throw new IllegalArgumentException("No shop front for " + use);
        };
        for(int dx=-2;dx<=2;dx++) {
            p.set(c+dx,y+4,f+1,cloth[Math.floorMod(dx,2)]);
            p.set(c+dx,y+3,f+2,cloth[Math.floorMod(dx,2)]);
        }
        // Clear street-facing functional signboard right on the awning fascia + elevated landmark mast
        p.put(c,y+4,f+2,SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING,SOUTH));
        p.fill(c-2,y+5,f+1,c-2,y+6,f+1,p.fence);
        p.set(c-2,y+7,f+1,cloth[0]);
        p.set(c-1,y+7,f+1,cloth[1]);
        Block lantern=use==BuildingType.ASTRAL_SHOP?SOUL_LANTERN:LANTERN;
        p.put(c+1,y+2,f+2,lantern.defaultBlockState().setValue(LanternBlock.HANGING,true));
        p.put(c-1,y+2,f+2,lantern.defaultBlockState().setValue(LanternBlock.HANGING,true));
        switch(use) {
            case WEAPON_SHOP -> {
                p.set(c-2,y+1,f+1,ANVIL);
                p.set(c+2,y+1,f+1,GRINDSTONE);
                p.set(c-2,y+1,f+2,IRON_BARS);
            }
            case ARMOR_SHOP -> {
                p.set(c-2,y+1,f+1,IRON_BLOCK);
                p.set(c-2,y+2,f+1,IRON_BARS);
                p.set(c+2,y+1,f+1,LOOM);
            }
            case GROCER -> {
                p.set(c-2,y+1,f+1,HAY_BLOCK);
                p.set(c-2,y+2,f+1,PUMPKIN);
                p.set(c+2,y+1,f+1,BARREL);
                p.set(c+2,y+2,f+1,MELON);
            }
            case TAVERN -> {
                p.step(c-2,y+1,f+1,SPRUCE_STAIRS,SOUTH,false);
                p.set(c+2,y+1,f+1,BARREL);
            }
            case ASTRAL_SHOP -> {
                p.set(c-2,y+1,f+1,PURPUR_BLOCK);
                p.set(c-2,y+2,f+1,AMETHYST_CLUSTER);
                p.set(c+2,y+1,f+1,AMETHYST_BLOCK);
            }
            case CORP_HQ -> {
                p.set(c-2,y+1,f+1,GILDED_BLACKSTONE);
                p.set(c-2,y+2,f+1,GOLD_BLOCK);
                p.set(c+2,y+1,f+1,BARREL);
                p.set(c+2,y+2,f+1,LANTERN);
            }
            case GUILD_HALL -> {
                p.set(c-2,y+1,f+1,POLISHED_BLACKSTONE_BRICKS);
                p.set(c-2,y+2,f+1,LANTERN);
                p.set(c+2,y+1,f+1,BARREL);
                p.set(c+2,y+2,f+1,BELL);
            }
            default -> throw new IllegalArgumentException("No shop front for " + use);
        }
        for(int s:SIDES) p.set(c+s*2,y,f+1,p.deck);
    }

    private void shopRoom(int c,int y,int b,int f,int r,BuildingType use) {
        int l=c-r+1,e=c+r-1;
        p.put(e,y+1,b+1,BARREL.defaultBlockState().setValue(BarrelBlock.FACING,SOUTH));
        p.set(e,y+1,b+2,BARREL);
        p.lamp(c,y+4,b+4);
        // The back-left corner is reserved for the upper-floor ladder.
        switch(use) {
            case WEAPON_SHOP -> {
                p.set(c,y+1,b+1,BLAST_FURNACE);
                p.set(c-1,y+1,b+1,SMITHING_TABLE);
                p.set(l,y+1,b+3,ANVIL);
                p.set(l,y+1,b+4,GRINDSTONE);
                for(int z=b+3;z<=f-1;z++) {
                    p.set(e,y+1,z,IRON_BARS);
                    p.put(e,y+2,z,SPRUCE_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF,Half.TOP));
                }
            }
            case ARMOR_SHOP -> {
                p.set(c,y+1,b+1,LOOM);
                p.set(c+1,y+1,b+1,CRAFTING_TABLE);
                for(int z:new int[]{b+3,f-2}) {
                    p.set(l,y+1,z,SMOOTH_STONE);
                    p.set(l,y+2,z,IRON_BARS);
                    p.set(l,y+4,z,CHAIN);
                    p.lamp(l,y+3,z);
                }
            }
            case GROCER -> {
                p.set(c,y+1,b+1,SMOKER);
                p.set(c-1,y+1,b+1,COMPOSTER);
                p.fill(e,y+1,b+3,e,y+1,f-2,BARREL);
                p.fill(l,y+1,b+3,l,y+1,b+4,HAY_BLOCK);
                p.set(l,y+2,b+3,HAY_BLOCK);
                for(int x=l;x<c;x++) p.step(x,y+1,f-2,SPRUCE_STAIRS,SOUTH,true);
            }
            case TAVERN -> {
                p.set(c,y+1,b+1,SMOKER);
                p.set(c+1,y+1,b+1,BREWING_STAND);
                for(int z=b+2;z<=b+4;z++) {
                    p.set(l,y+1,z,BARREL);
                    p.put(l,y+2,z,IRON_TRAPDOOR.defaultBlockState());
                    p.step(l+1,y+1,z,SPRUCE_STAIRS,EAST,true);
                }
                for(int z:new int[]{b+3,f-2}) {
                    p.set(e-1,y+1,z,p.fence);
                    p.set(e-1,y+2,z,SPRUCE_PRESSURE_PLATE);
                    p.step(e,y+1,z,SPRUCE_STAIRS,EAST,false);
                }
            }
            case ASTRAL_SHOP -> {
                p.fill(l,y+1,b+2,l,y+3,f-1,BOOKSHELF);
                p.set(c,y+1,b+1,ENCHANTING_TABLE);
                p.set(c+1,y+1,b+1,BREWING_STAND);
                p.set(e,y+1,b+3,AMETHYST_BLOCK);
                p.set(e,y+2,b+3,AMETHYST_CLUSTER);
                p.set(e,y+1,f-1,SOUL_LANTERN);
                p.fill(c-1,y+1,b+3,c+1,y+1,f-3,PURPLE_CARPET);
            }
            case CORP_HQ -> {
                p.fill(l,y+1,b+2,l,y+3,b+4,BOOKSHELF);
                p.set(c,y+1,b+1,LECTERN);
                p.set(c+1,y+1,b+1,CARTOGRAPHY_TABLE);
                p.set(e,y+1,b+3,GOLD_BLOCK);
                p.set(e,y+1,b+4,BARREL);
                p.fill(c-1,y+1,b+3,c+1,y+1,f-3,BLUE_CARPET);
            }
            case GUILD_HALL -> {
                p.set(c,y+1,b+1,LECTERN);
                p.set(c-1,y+1,b+1,SMITHING_TABLE);
                p.fill(l,y+1,b+3,l,y+1,f-2,BARREL);
                p.set(e,y+1,b+3,ANVIL);
                p.fill(c-1,y+1,b+3,c+1,y+1,f-3,RED_CARPET);
            }
            default -> throw new IllegalArgumentException("No shop interior for " + use);
        }
    }

    private void corsairFront(int c,int y,int f,int r,boolean hall) {
        int x=c+r;
        p.fill(x,y+1,f,x,y+4,f,STRIPPED_DARK_OAK_LOG);
        p.fill(x-2,y+4,f,x,y+4,f,STRIPPED_DARK_OAK_LOG);
        p.set(x,y+4,f+1,RED_WOOL);
        p.set(x,y+3,f+1,BLACK_WOOL);
        p.set(x-1,y+4,f+1,BLACK_WOOL);
        if(hall) {
            p.set(x,y,f+1,p.base);
            p.set(x,y+1,f+1,BARREL);
            p.set(x,y+2,f+1,BARREL);
            p.set(x-1,y,f+1,p.base);
            p.put(x-1,y+1,f+1,BARREL.defaultBlockState().setValue(BarrelBlock.FACING,SOUTH));
        }
    }

    private void mansard(int c,int y,int b,int f,int r,Block plaster) {
        int l=c-r, e=c+r;
        // Steep copper-clad lower skirt
        for(int x=l-1;x<=e+1;x++) {
            p.step(x,y,b-1,p.stair,SOUTH,false);
            p.step(x,y,f+1,p.stair,NORTH,false);
        }
        for(int z=b;z<=f;z++) {
            p.step(l-1,y,z,p.stair,EAST,false);
            p.step(e+1,y,z,p.stair,WEST,false);
        }
        p.rim(l,y+1,b,e,f,p.tile);
        p.rim(l,y+2,b,e,f,p.tile);
        // Upper Mansard deck + cornice rim
        p.fill(l+1,y+3,b+1,e-1,y+3,f-1,p.tile);
        p.rim(l,y+3,b,e,f,p.slab);
        p.fill(l+1,y+4,b+1,e-1,y+4,f-1,p.slab);
        // Front dormer window
        p.fill(c-1,y+1,f,c+1,y+2,f,plaster);
        p.set(c,y+1,f,p.glass); p.set(c,y+2,f,p.glass);
        p.fill(c-1,y+3,f,c+1,y+3,f,p.beam);
        p.set(c,y+4,f,p.slab);
    }

    private void door(int c,int y,int f) {
        door(c,y,f,false);
    }

    private void door(int c,int y,int f,boolean open) {
        BlockState d=p.door.defaultBlockState().setValue(DoorBlock.FACING,SOUTH).setValue(DoorBlock.OPEN,open);
        p.put(c,y+1,f,d); p.put(c,y+2,f,d.setValue(DoorBlock.HALF,DoubleBlockHalf.UPPER));
        p.set(c,y+3,f,p.glass);
    }

    private void room(int c,int y,int b,int f,int r,int type) {
        int l=c-r+1,e=c+r-1;
        p.fill(c-1,y+1,b+3,c+1,y+1,f-3,type==1 || type==2?CYAN_CARPET:type==3?GRAY_CARPET:RED_CARPET);
        p.put(e,y+1,b+1,BARREL.defaultBlockState().setValue(BarrelBlock.FACING,SOUTH));
        p.set(e,y+1,b+2,BARREL);
        p.set(e,y+2,b+2,POTTED_FERN);
        p.fill(l,y+1,f-2,l,y+3,f-1,BOOKSHELF);
        p.set(c,y+1,b+1,switch(type) {
            case 1,2->CARTOGRAPHY_TABLE;case 3->BLAST_FURNACE;default->SMOKER;
        });
        p.put(l,y+3,b+3,SPRUCE_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.HALF,Half.TOP));
        p.set(l,y+4,b+3,type==3?FLOWER_POT:POTTED_FERN);
        p.lamp(c,y+4,b+4);

        switch(type) {
            case 1,2 -> {
                p.set(l,y+1,b+3,type==2?LOOM:BOOKSHELF);
                p.put(l,y+1,b+4,LECTERN.defaultBlockState().setValue(LecternBlock.FACING,EAST));
                p.set(c-1,y+1,b+1,BOOKSHELF);
            }
            case 3 -> {
                p.set(l,y+1,b+3,SMITHING_TABLE);
                p.set(l,y+1,b+4,CRAFTING_TABLE);
                p.set(c-1,y+1,b+1,ANVIL);
            }
            default -> {
                p.set(c,y+1,b+2,p.fence);
                p.set(c,y+2,b+2,SPRUCE_PRESSURE_PLATE);
                p.step(c-1,y+1,b+2,SPRUCE_STAIRS,WEST,false);
                p.step(c+1,y+1,b+2,SPRUCE_STAIRS,EAST,false);
                p.set(l,y+1,b+3,type==INN?BREWING_STAND:CAULDRON);
                if(type==INN)p.set(l,y+1,b+4,CAULDRON);
            }
        }

        Block bed=switch(p.style) {
            case NORTHERN->BLUE_BED;case NEUTRAL->CYAN_BED;case SAFFRON->MAGENTA_BED;
            case LAGOON->LIME_BED;case CORSAIR->BLACK_BED;case FOUNDRY->ORANGE_BED;
            case ASTRAL->PURPLE_BED;case WINDMILL->GREEN_BED;default->RED_BED;
        };
        BlockState bedState=bed.defaultBlockState().setValue(BedBlock.FACING,SOUTH);
        // 2.4.2 Keep 1 vanilla bed per room + 2.12.0 bedside residential treasure chest for burglary gameplay.
        p.put(e,y+1,f-2,bedState.setValue(BedBlock.PART,BedPart.FOOT));
        p.put(e,y+1,f-1,bedState.setValue(BedBlock.PART,BedPart.HEAD));
        p.put(e-1,y+1,f-1,CHEST.defaultBlockState().setValue(ChestBlock.FACING,NORTH));
        p.set(e-2,y+1,f-1,p.deck);
        p.set(e-2,y+2,f-1,type==1?POTTED_BLUE_ORCHID:LANTERN);
    }

    private void hallInterior(int c,int y,int b,int f,int r) {
        for(int s:SIDES) {
            int outer=c+s*(r-1),inner=outer-s;
            p.fill(inner,y+1,b,inner,y+5,b,p.beam);
            p.fill(Math.min(outer,inner),y+4,b+2,Math.max(outer,inner),y+4,f-1,p.deck);
            p.fill(inner,y+1,b+1,inner,y+6,b+1,AIR);
            p.fill(inner,y+5,b+2,inner,y+6,b+2,AIR);
            ladder(inner,y+1,y+5,b+1,SOUTH);
            for(int z=b+2;z<=f-2;z++) {
                p.set(outer,y+1,z,BARREL);
                if((z-b)%2==0) {
                    p.put(outer,y+5,z,BARREL.defaultBlockState().setValue(BarrelBlock.FACING,s<0?EAST:WEST));
                } else {
                    p.set(outer,y+5,z,BARREL);
                }
            }
            p.set(outer,y+1,b+1,s<0?CRAFTING_TABLE:SMITHING_TABLE);
            p.step(inner,y+1,f-1,SPRUCE_STAIRS,SOUTH,true);
            p.put(inner,y+2,f-1,SPRUCE_TRAPDOOR.defaultBlockState());
            p.set(inner,y+1,f-2,p.deck);
            p.set(inner,y+2,f-2,LANTERN);
        }
        if(!p.site.capital() && c<0) {
            // 1.9.5 Town West Grand Hall doubles as the 1st-floor Lord's Audience Hall with a faction throne!
            Block seat=switch(p.style) {
                case SAKURA -> DARK_OAK_STAIRS;
                case SOUTHERN,NEUTRAL -> QUARTZ_STAIRS;
                case SAFFRON -> ACACIA_STAIRS;
                case LAGOON -> DARK_PRISMARINE_STAIRS;
                case FOUNDRY -> WAXED_CUT_COPPER_STAIRS;
                case CORSAIR -> BLACKSTONE_STAIRS;
                case ASTRAL -> PURPUR_STAIRS;
                default -> SPRUCE_STAIRS;
            };
            Block arm=switch(p.style) {
                case SAKURA,SAFFRON,SOUTHERN -> GOLD_BLOCK;
                case FOUNDRY -> WAXED_COPPER_BLOCK;
                case CORSAIR -> BONE_BLOCK;
                case ASTRAL -> AMETHYST_BLOCK;
                default -> CHISELED_STONE_BRICKS;
            };
            Block carpet=p.style==ASTRAL?PURPLE_CARPET:p.style==NORTHERN?BLUE_CARPET:p.style==CORSAIR?BLACK_CARPET:RED_CARPET;
            p.fill(c-1,y+1,b+1,c+1,y+3,b+1,p.accent);
            p.set(c,y+4,b+1,GOLD_BLOCK);
            p.step(c,y+1,b+2,seat,NORTH,false);
            p.set(c-1,y+1,b+2,arm); p.set(c-1,y+2,b+2,LANTERN);
            p.set(c+1,y+1,b+2,arm); p.set(c+1,y+2,b+2,LANTERN);
            p.fill(c-1,y+1,b+3,c+1,y+1,f-1,carpet);
            // Keep center floor (c, y+1, b+3..f-2) unobstructed for the town Lord & officers!
        } else {
            p.set(c-1,y+1,b+1,CARTOGRAPHY_TABLE);
            p.set(c,y+1,b+1,p.deck);
            p.set(c,y+2,b+1,LANTERN);
            p.put(c+1,y+1,b+1,LECTERN.defaultBlockState().setValue(LecternBlock.FACING,SOUTH));
        }
        for(int z:new int[]{b+3,f-2}) {
            p.fill(c-1,y+6,z,c+1,y+6,z,p.beam);
            for(int x=c-1;x<=c+1;x+=2) {
                p.fill(x,y+4,z,x,y+5,z,CHAIN);
                p.lamp(x,y+3,z);
            }
        }
    }

    private void ladder(int x,int from,int to,int z,Direction facing) {
        BlockState rung=LADDER.defaultBlockState().setValue(LadderBlock.FACING,facing);
        for(int y=from;y<=to;y++)p.put(x,y,z,rung);
    }

    private void chimney(int x,int y,int z,int h) {
        p.fill(x,y,z,x,y+h,z,BRICKS);
        p.set(x,y+h-1,z,p.base);
        p.set(x,y+h+1,z,FLOWER_POT);
    }

    private void gable(int c,int y,int b,int f,int r,Block plaster) {
        for(int i=0;i<=r;i++) {
            int width=r+1-i;
            for(int s:SIDES) {
                int x=c+s*width;
                for(int z=b-1;z<=f+1;z++)
                    p.step(x,y+i,z,p.stair,s<0?EAST:WEST,false);
                for(int z:new int[]{b,f}) {
                    p.fill(c-width+1,y+i,z,c+width-1,y+i,z,i==0?p.beam:plaster);
                    p.set(c,y+i,z,p.beam);
                }
                if(p.style==WINDMILL) {
                    p.fill(x,y+i,f+1,x,y+i+1,f+1,plaster);
                    p.set(x,y+i+2,f+1,QUARTZ_SLAB);
                } else if(i>0) p.step(x,y+i-1,f+1,SPRUCE_STAIRS,s<0?WEST:EAST,true);
            }
        }
        p.fill(c,y+r+1,b-1,c,y+r+1,f+1,p.tile);
        p.fill(c,y+r+2,b-1,c,y+r+2,f+1,p.slab);
        if(r>2) {
            p.fill(c,y+1,f,c,y+2,f,p.glass);
            for(int s:SIDES) p.set(c+s,y+1,f,p.beam);
        }
        if(p.style==NORTHERN) {
            for(int z:new int[]{b-1,f+1}) for(int s:SIDES) {
                p.set(c+s,y+r+2,z,p.beam);
                p.step(c+2*s,y+r+3,z,SPRUCE_STAIRS,s<0?WEST:EAST,false);
            }
        }
        if(p.style==WINDMILL) {
            p.fill(c,y+r+1,f+1,c,y+r+3,f+1,plaster);
            p.set(c,y+r+4,f+1,QUARTZ_SLAB);
            // Rear stepped gable mirror & side roof dormer
            p.fill(c,y+r+1,b-1,c,y+r+3,b-1,plaster);
            p.set(c,y+r+4,b-1,QUARTZ_SLAB);
        }
    }

    void hip(int c,int y,int z,int rx,int rz) {
        if(p.style==SAKURA){Cathay.roof(p,c,y,z,rx,rz,false);return;}
        int rise=Math.min(rx,rz);
        for(int i=0;i<=rise;i++) {
            int dy=p.style==LAGOON?i:i/2;
            int w=rx-i, d=rz-i;
            Block b=p.style==LAGOON && i>0?HAY_BLOCK:i%2==0?p.slab:p.tile;
            p.rim(c-w,y+dy,z-d,c+w,z+d,b);
            if(w==0 || d==0) p.fill(c-w,y+dy,z-d,c+w,y+dy,z+d,p.tile);
        }
    }

    void dome(int c,int y,int z,int r) {
        for(int j=0;j<=r;j++) for(int x=-r;x<=r;x++) for(int k=-r;k<=r;k++) {
            double dist=Math.sqrt(x*x+j*j+k*k);
            if(dist<=r+.35 && dist>=r-.85) p.set(c+x,y+j,z+k,j==0?p.base:p.tile);
        }
        p.set(c,y+r+1,z,GOLD_BLOCK); p.set(c,y+r+2,z,END_ROD);
    }

    private void windcatcher(int c,int y,int b,int f,int r,boolean hall) {
        p.rim(c-r-1,y,b-1,c+r+1,f+1,p.slab);
        p.rim(c-r,y+1,b,c+r,f,p.wall);
        // Crenellated desert parapet merlons around roof rim
        for(int x=c-r;x<=c+r;x+=2){p.set(x,y+2,b,CUT_RED_SANDSTONE_SLAB);p.set(x,y+2,f,CUT_RED_SANDSTONE_SLAB);}
        for(int z=b;z<=f;z+=2){p.set(c-r,y+2,z,CUT_RED_SANDSTONE_SLAB);p.set(c+r,y+2,z,CUT_RED_SANDSTONE_SLAB);}
        if(hall) dome(c,y+1,(b+f)/2,Math.min(4,r-1));
        else {
            int x=c-r+2,z=b+2;
            for(int j=1;j<=5;j++) p.rim(x-1,y+j,z-1,x+1,z+1,j==5?p.base:p.wall);
            for(int s:SIDES) {
                p.fill(x+s,y+3,z,x+s,y+4,z,p.fence);
                p.fill(x,y+3,z+s,x,y+4,z+s,p.fence);
            }
            p.fill(x-1,y+6,z-1,x+1,y+6,z+1,p.slab);
            p.fill(c+1,y+2,f-3,c+3,y+2,f-1,p.accent);
            p.set(c+2,y+3,f-2,LANTERN);
        }
    }
}
