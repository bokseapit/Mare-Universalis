package cn.archipelago;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import static net.minecraft.core.Direction.*;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.HarborPlan.SIDES;
import static cn.archipelago.CapitalMap.*;
import static cn.archipelago.CivicLife.BuildingType.*;
import java.util.*;

final class CapitalBuilder {
    private final HarborPlan p;
    private final CapitalMap map;
    private final TownHouses house;
    private final Skyline sky;
    private final Waterfront water;
    private final Set<Point> planked=new LinkedHashSet<>();
    private final Set<Point> paved=new LinkedHashSet<>();

    CapitalBuilder(HarborPlan plan,CapitalMap layout) {
        p=plan; map=layout;
        sky=new Skyline(p); house=new TownHouses(p); water=new Waterfront(p);
    }

    void build() {
        for(Path path:map.paths) {
            int r=path.radius();
            trace(path,(x,z)->{
                for(int i=-r;i<=r;i++) for(int j=-r;j<=r;j++) {
                    if(i*i+j*j>r*r+1) continue;
                    Point tile=new Point(x+i,z+j);
                    if(path.pier()) planked.add(tile); else paved.add(tile);
                }
            });
        }
        for(Point t:paved) {
            int x=t.x(),z=t.z();
            boolean edge=!paved.contains(new Point(x+1,z)) || !paved.contains(new Point(x-1,z))
                || !paved.contains(new Point(x,z+1)) || !paved.contains(new Point(x,z-1));
            p.set(x,0,z,p.roadTile(x,z,edge));
            // 2.11.7 Only place quay-edge ladders facing actual open harbor water (never inside isolated small puddles!)
            if(edge && Math.floorMod(x+z,8)==0) {
                for(Direction d:Direction.Plane.HORIZONTAL) {
                    int nx=x+d.getStepX(),nz=z+d.getStepZ();
                    var np=new Point(nx,nz);
                    if(paved.contains(np) || planked.contains(np)) continue;
                    int drop=p.ground(p.ox+nx,p.oz+nz)-IslandLayout.PLAZA_Y;
                    int beyond=p.ground(p.ox+nx+d.getStepX()*2,p.oz+nz+d.getStepZ()*2)-IslandLayout.PLAZA_Y;
                    if(drop<=-2 && beyond<=-2 && Math.abs(nx)<p.R-2 && Math.abs(nz)<p.R-2) {
                        p.quayAccess.ladder(p,x,z,d,Math.max(-2,drop+1),p.base);
                        break;
                    }
                }
            }
        }
        for(Point t:planked) {
            int x=t.x(),z=t.z();
            boolean edge=!planked.contains(new Point(x+1,z)) || !planked.contains(new Point(x-1,z))
                || !planked.contains(new Point(x,z+1)) || !planked.contains(new Point(x,z-1));
            p.set(x,0,z,edge?p.beam:p.deck);
            if(edge && Math.floorMod(x+3*z,7)==0)
                p.fill(x,Math.min(-1,p.ground(p.ox+x,p.oz+z)-65),z,x,-1,z,p.beam);
            // 2.4.0 Generous pier-edge ladders every 6 blocks along every capital wooden pier so NPCs never stay stuck below!
            if(edge && Math.floorMod(x+z,6)==0) {
                for(Direction d:Direction.Plane.HORIZONTAL) {
                    int nx=x+d.getStepX(),nz=z+d.getStepZ();
                    var np=new Point(nx,nz);
                    if(planked.contains(np) || paved.contains(np)) continue;
                    if(Math.abs(nx)<p.R-2 && Math.abs(nz)<p.R-2) {
                        p.quayAccess.ladder(p,x,z,d,-2,p.beam);
                        break;
                    }
                }
            }
        }
        civicQuarter();
        new StateHall(p,house,sky).build(map.palaceX);
        for(var lot:CivicLife.buildingCatalog(p.site,p.seed)) {
            if(lot.type()==CORP_HQ) continue;
            boolean large=lot.type()==EXCHANGE_HALL;
            boolean pirateGrandTavern=p.style==CORSAIR && lot.type()==TAVERN;
            p.at(lot.localX(),lot.localZ(),lot.front());
            boolean upper=lot.type()==TAVERN || p.style==WINDMILL || p.style!=LAGOON && p.random.nextInt(3)!=0;
            house.house(0,lot.floorY()-IslandLayout.PLAZA_Y,pirateGrandTavern?5:4,
                pirateGrandTavern?6:(large || lot.type()==TAVERN || lot.type()==GROCER?5:4),
                pirateGrandTavern?10:8,upper,lot.type());
            if(large) {
                for(int s:SIDES) {
                    p.set(s*4,1,6,BARREL);
                    p.set(s*4,2,6,s<0?LANTERN:CRAFTING_TABLE);
                }
            } else if(pirateGrandTavern) {
                // 2.15.0 Lively Pirate Grand Tavern facade: glowing lantern posts, rum barrels & night braziers!
                for(int s:SIDES) {
                    p.set(s*5,1,6,BARREL);
                    p.set(s*5,2,6,BARREL);
                    p.set(s*4,1,7,CAMPFIRE);
                    p.fill(s*3,1,6,s*3,3,6,p.fence);
                    p.set(s*3,4,6,LANTERN);
                }
            }
            // Pave each threshold out to its street, on piles if the lot is offshore.
            for(int u=-1;u<=1;u++) for(int v=5;v<=8;v++) p.set(u,0,v,p.style==LAGOON?p.deck:p.road);
            p.at(0,0,SOUTH);
        }
        for(Feature f:map.features) buildFeature(f);
        localDetails();
        streetFurniture();
        p.fill(-1,0,25,1,0,27,p.deck);
        water.capitalHarborBatteries();
    }

    private void civicQuarter() {
        p.at(map.coreX,map.coreZ,SOUTH);
        p.fill(-14,0,-17,14,0,13,p.road);
        p.rim(-13,0,-16,13,12,p.base);
        p.fill(-13,0,-43,13,4,-21,p.base);
        p.fill(-12,4,-42,12,4,-22,p.road);
        for(int i=1;i<=4;i++) {
            p.fill(-9,0,-17-i,9,i-1,-17-i,p.base);
            for(int x=-9;x<=9;x++) p.step(x,i,-17-i,STONE_BRICK_STAIRS,NORTH,false);
        }
        for(int s:SIDES) {
            for(int j=-40;j<=-24;j+=4) {
                p.fill(s*13,1,j,s*13,5,j,p.beam);
                p.set(s*13,6,j,LANTERN);
            }
            for(int j=-15;j<=13;j+=7) {
                p.fill(s*14,1,j,s*14,3,j,p.fence);
                p.set(s*14,4,j,LANTERN);
            }
            for(int j=-39;j<=-26;j+=7) {
                p.fill(s*11,5,j,s*11,5,j+2,p.deck);
                p.set(s*11,6,j+1,POTTED_FERN);
            }
        }
        sky.build(true);
        p.at(0,0,SOUTH);
    }

    private void buildFeature(Feature f) {
        int x=f.x(),z=f.z();
        int r=switch(f.kind()) {
            case "gate" -> 2;
            case "gun","crane","obelisk" -> 3;
            default -> 5;
        };
        p.fill(x-r,0,z-r,x+r,0,z+r,p.deck);
        for(int s:SIDES) for(int t:SIDES) {
            int u=x+s*r,v=z+t*r;
            p.fill(u,Math.min(-1,p.ground(p.ox+u,p.oz+v)-65),v,u,0,v,p.beam);
        }
        switch(f.kind()) {
            case "light" -> water.beacon(x,z);
            case "gun" -> water.cannon(x,z);
            case "fort" -> {
                sky.tower(x,0,z,4,13); sky.battlements(x,13,z,5);
                p.flag(x,14,z);
            }
            case "gate" -> {
                for(int i:new int[]{-6,-3,3,6})p.fill(x+i,p.ground(p.ox+x+i,p.oz+z)-65,z,x+i,0,z,p.base);
                Cathay.arch(p,x,z);
            }
            case "market" -> sky.stall(x,z,p.random.nextBoolean()?p.accent:ORANGE_WOOL);
            case "hut" -> water.hut(x,z);
            case "crane" -> water.crane(x,z);
            case "well" -> {
                sky.fountain(x,z);
                for(int i:SIDES) for(int j:SIDES) p.fill(x+i*3,1,z+j*3,x+i*3,6,z+j*3,p.beam);
                house.dome(x,7,z,4);
                p.fill(x-3,6,z-3,x+3,6,z+3,p.wall);
            }
            case "obelisk" -> {
                for(int i=0;i<3;i++) p.fill(x-2+i,1+4*i,z-2+i,x+2-i,4+4*i,z+2-i,i==1?p.tile:p.base);
                p.set(x,13,z,SEA_LANTERN); p.set(x,14,z,END_ROD);
            }
            case "star" -> {
                p.fill(x-1,1,z,x+1,4,z,p.base);
                sky.ring(x,10,z,6);
            }
            default -> throw new IllegalStateException(f.kind());
        }
    }

    private boolean available(int x,int z,int radius) {
        for(int i=x-radius;i<=x+radius;i++) for(int j=z-radius;j<=z+radius;j++) {
            if(p.get(i,1,j)!=null || p.get(i,2,j)!=null || p.get(i,5,j)!=null
                || p.get(i,0,j)!=null || p.ground(p.ox+i,p.oz+j)!=65) return false;
        }
        return true;
    }

    private void localDetails() {
        switch(p.style) {
            case NORTHERN -> {
                for(int s:SIDES) {
                    for(int z=-87;z<=12;z++) {
                        int x=86*s;
                        p.fill(x-1,1,z,x+1,6,z,p.base);
                        if(z%2==0) p.set(x+s,7,z,p.base);
                        if(z%8==0) {
                            p.fill(x-2*s,1,z,x-2*s,7,z,p.beam);
                            p.set(x-2*s,8,z,LANTERN);
                        }
                    }
                    for(int z:new int[]{-87,-40,12}) {
                        sky.tower(s*86,0,z,4,13);
                        sky.battlements(s*86,13,z,5);
                        p.flag(s*86,14,z);
                        p.fill(s*86-1,1,z-4,s*86+1,3,z+4,AIR);
                    }
                }
                for(int x=-81;x<=81;x++) {
                    p.fill(x,1,-88,x,6,-86,p.base);
                    if(x%2==0) p.set(x,7,-88,p.base);
                }
            }
            case FOUNDRY -> {
                // Overhead service pipes cross the alleys between industrial sheds.
                for(int x:new int[]{0,32,64}) {
                    for(int z=-48;z<=16;z+=16) {
                        p.fill(x-2,1,z,x-2,7,z,p.base);
                        p.fill(x-2,7,z,x+1,7,z,p.base);
                        p.lamp(x,6,z);
                    }
                    for(int z=-48;z<=16;z++) {
                        p.set(x,8,z,z%8==0?WAXED_OXIDIZED_COPPER:WAXED_COPPER_BLOCK);
                        p.set(x+1,8,z,z%8==0?IRON_BLOCK:WAXED_EXPOSED_COPPER);
                    }
                }
            }
            case SAKURA -> {
                for(int x=-41;x<=-6;x+=5) sky.tree(x,-4,FLOWERING_AZALEA_LEAVES);
                for(int j=22;j<84;j+=7) {
                    for(int s:SIDES) {
                        p.fill(2*s,1,j,2*s,3,j,p.beam);
                        p.set(2*s,4,j,SHROOMLIGHT);
                        p.set(2*s,5,j,p.slab);
                    }
                }
            }
            case SAFFRON -> {
                for(int x:new int[]{-32,32}) for(int z=-46;z<0;z+=8) {
                    for(int s:SIDES) p.fill(x+2*s,1,z,x+2*s,5,z,p.fence);
                    for(int dx=-2;dx<=2;dx++) p.fill(x+dx,5,z,x+dx,5,z+5,
                        dx%2==0?ORANGE_WOOL:WHITE_WOOL);
                    p.lamp(x,4,z);
                }
            }
            case SOUTHERN -> {
                // Arcade along the sloping upper trade road.
                for(int i=-5;i<=5;i++) {
                    int x=i*5;
                    int z=-56;
                    p.fill(x,1,z+3,x,6,z+3,QUARTZ_PILLAR);
                    p.set(x,6,z+3,p.base);
                    if(i<5) {
                        p.step(x+1,6,z+3,QUARTZ_STAIRS,WEST,true);
                        p.step(x+4,6,z+3,QUARTZ_STAIRS,EAST,true);
                        p.fill(x,7,z+2,x+5,7,z+4,p.wall);
                        p.fill(x,8,z+2,x+5,8,z+4,p.slab);
                        p.lamp(x+2,6,z+3);
                    }
                }
            }
            case CORSAIR -> {
                for(int x:new int[]{-72,48}) {
                    p.fill(x,1,-6,x,9,-6,p.beam);
                    p.fill(x,1,-26,x,9,-26,p.beam);
                    for(int z=-26;z<=-6;z++) {
                        int y=6+Math.abs(z+16)/3;
                        p.put(x,y,z,CHAIN.defaultBlockState().setValue(ChainBlock.AXIS,Direction.Axis.Z));
                        if(z%3==0) { p.set(x,y,z,p.beam); p.lamp(x,y-1,z); }
                    }
                }
                house.pirateStreet(-72,-16);
                house.pirateStreet(48,-16);
            }
            case LAGOON -> {
                for(int i=0;i<4;i++) {
                    int x=20+10*i;
                    for(int s:SIDES) p.fill(x+s*2,1,46,x+s*2,4,46,p.fence);
                    p.fill(x-2,5,46,x+2,5,46,p.beam);
                    p.lamp(x,4,46);
                    for(int s:SIDES) p.fill(x+s*2,p.ground(p.ox+x+s*2,p.oz+46)-65,46,x+s*2,0,46,p.beam);
                }
            }
            case ASTRAL -> {
                for(int j=-14;j<=13;j++) for(int x=-13;x<=13;x++) {
                    int r2=x*x+j*j;
                    if(Math.abs(r2-121)<10 || Math.abs(r2-49)<7)
                        p.set(x,0,j,Math.abs(x)==Math.abs(j) || x*j==0 ? SEA_LANTERN : p.tile);
                }
            }
            case NEUTRAL -> {
                for(int x:new int[]{-56,-24,24,56}) {
                    for(int s:SIDES) {
                        p.fill(x+3*s,p.ground(p.ox+x+3*s,p.oz+16)-65,16,x+3*s,0,16,p.beam);
                        p.fill(x+3*s,1,16,x+3*s,6,16,p.fence);
                    }
                    for(int i=-3;i<=3;i++) p.fill(x+i,6,14,x+i,6,18,
                        i%2==0?WHITE_WOOL:x<0?CYAN_WOOL:RED_WOOL);
                    p.lamp(x,5,16);
                }
            }
            case WINDMILL -> {
                for(int s:SIDES) for(int i=0;i<3;i++) for(int j=0;j<3;j++) {
                    int x=s*(16+32*i),z=-48+j*32;
                    for(int dx=-4;dx<=4;dx++) for(int dz:new int[]{-2,2}) {
                        if(Math.abs(dx)==4) {
                            p.set(x+dx,1,z+dz,p.beam); p.set(x+dx,2,z+dz,LANTERN);
                        } else if(Math.abs(dx)>1) p.set(x+dx,1,z+dz,p.fence);
                    }
                }
            }
            default -> throw new IllegalStateException();
        }
    }

    private void streetFurniture() {
        for(int x=-95;x<=95;x++) for(int z=-90;z<=65;z++) {
            if(p.random.nextInt(7)!=0 || !available(x,z,1)) continue;
            if(p.random.nextInt(4)==0 && available(x,z,3)) {
                sky.tree(x,z,switch(p.style) {
                    case SAKURA -> FLOWERING_AZALEA_LEAVES;
                    case NORTHERN,FOUNDRY -> SPRUCE_LEAVES;
                    case LAGOON,SAFFRON -> JUNGLE_LEAVES;
                    case ASTRAL -> FLOWERING_AZALEA_LEAVES;
                    default -> OAK_LEAVES;
                });
            } else {
                p.set(x,1,z,p.random.nextBoolean()?POPPY:SHORT_GRASS);
            }
        }
        int count=0;
        for(Point t:paved) {
            if(count++%11!=0) continue;
            for(Direction d:Direction.Plane.HORIZONTAL) {
                int x=t.x()+d.getStepX()*2,z=t.z()+d.getStepZ()*2;
                if(!available(x,z,1)) continue;
                p.set(x,1,z,p.base);
                if(count%3==0) {
                    p.set(x,2,z,POTTED_FERN);
                    p.step(x+1,1,z,SPRUCE_STAIRS,NORTH,false);
                    p.step(x-1,1,z,SPRUCE_STAIRS,NORTH,false);
                } else {
                    p.fill(x,2,z,x,4,z,p.fence);
                    p.set(x,5,z,p.style==ASTRAL?SOUL_LANTERN:LANTERN);
                }
                break;
            }
        }
    }
}
