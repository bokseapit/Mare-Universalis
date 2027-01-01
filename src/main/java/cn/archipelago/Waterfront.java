package cn.archipelago;

import net.minecraft.world.level.block.*;
import static net.minecraft.core.Direction.*;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.HarborPlan.SIDES;

final class Waterfront {
    // 2.11.7 Town breakwater batteries stay at ±36, z=30; Capital harbor entrance batteries move to ±104, z=52 (zero overlap with halls/piers!)
    static final int BATTERY_X=36,BATTERY_Z=30,BATTERY_Y=5;
    static final int CAPITAL_BATTERY_X=104,CAPITAL_BATTERY_Z=52;
    static int batteryX(WorldChart.Site site) { return site!=null && site.capital()?CAPITAL_BATTERY_X:BATTERY_X; }
    static int batteryZ(WorldChart.Site site) { return site!=null && site.capital()?CAPITAL_BATTERY_Z:BATTERY_Z; }
    static int batteryY(WorldChart.Site site) { return BATTERY_Y; }

    /** 2.11.7 Canonical local (lx, lz, radius) arena position so Waterfront, Tournaments, CivicLife & Navigation stay 100% synced! */
    static int[] arenaLocalPos(WorldChart.Site site) {
        if (site == null) return new int[]{0, -53, 16};
        boolean capital = site.capital();
        var theme = Tournaments.arenaTheme(site);
        if (theme == Tournaments.ArenaTheme.LAND_PIT) {
            return capital ? new int[]{0, -121, 21} : new int[]{0, -53, 16};
        }
        boolean ruins = theme == Tournaments.ArenaTheme.MARINE_RUINS;
        // Relocated off the west flank completely outside front shipping lanes, piers & coastal battery fire arcs!
        if (capital) return new int[]{-168, 78, ruins ? 21 : 22};
        return new int[]{-62, 56, 16};
    }

    private final HarborPlan p;
    Waterfront(HarborPlan plan) { p=plan; }

    void build() {
        int side=switch(p.style) {
            case SOUTHERN, CORSAIR, SAFFRON, NEUTRAL, WINDMILL -> -1;
            default -> 1;
        };
        // Wider breakwater edge (±35) with mooring posts, stairs and freight lanes.
        for(int x=-35;x<=35;x++) {
            if(p.style==WINDMILL && Math.abs(x)<=2) continue;
            int edge=23-Math.max(0,Math.abs(x)-30);
            int depth=p.ground(p.ox+x,p.oz+edge)-IslandLayout.PLAZA_Y;
            p.fill(x,Math.min(-3,depth),19,x,0,edge,p.base);
            p.fill(x,0,19,x,0,edge-1,p.road);
            if(x%5==0) {
                p.fill(x,-3,edge,x,1,edge,p.beam);
                p.set(x,2,edge,x%10==0?LANTERN:SPRUCE_SLAB);
            }
        }
        if(p.style==WINDMILL) {
            p.fill(-2,-3,20,2,-3,23,p.base);
            p.fill(-2,-2,20,2,0,23,AIR);
            p.fill(-2,-2,20,2,-2,23,WATER);
            // 2.3.0 Canal climb-out ladders so players & NPCs never get trapped inside the lock channel
            for(int y=-2;y<=0;y++) {
                p.put(-2,y,22,LADDER.defaultBlockState().setValue(LadderBlock.FACING,EAST).setValue(LadderBlock.WATERLOGGED,y==-2));
                p.put(2,y,22,LADDER.defaultBlockState().setValue(LadderBlock.FACING,WEST).setValue(LadderBlock.WATERLOGGED,y==-2));
            }
        }
        // 2.4.0 Smooth any 2-block dry shore dips right behind the quay & add generous quay-edge ladders every 6 blocks!
        for(int x=-35;x<=35;x++) {
            if(p.style==WINDMILL && Math.abs(x)<=2) continue;
            for(int z=17;z<=19;z++) {
                int g=p.ground(p.ox+x,p.oz+z)-IslandLayout.PLAZA_Y;
                if(g<0 && g>=-3) p.fill(x,g,z,x,0,z,p.road);
            }
            if(x%6==0 && x!=0) {
                int edge=23-Math.max(0,Math.abs(x)-30);
                p.quayAccess.ladder(p,x,edge,SOUTH,-2,p.beam);
            }
        }
        int start=p.style==WINDMILL?24:23;
        int mainEnd=mainPierEnd(p.style);
        pier(0,start,mainEnd);
        // 2.11.7 Keep flanking town jetties compact & wide-set (±26, z=23..36) so harbor approaches stay wide open for ships!
        pier(side*26,23,36);
        pier(-side*26,23,p.style==LAGOON || p.style==CORSAIR?40:34);
        if(p.style==WINDMILL) p.fill(-5,0,23,5,0,25,p.deck);
        for(int s:SIDES) {
            int x=15*s;
            p.fill(x-1,1,17,x+1,1,18,BARREL);
            p.fill(x,2,17,x+1,2,17,HAY_BLOCK);
            p.set(x-1,2,18,LANTERN);
            p.fill(26*s-1,1,15,26*s+1,1,15,p.beam);
            p.set(26*s,2,15,p.beam);
        }
        crane(side*28,23);
        if(p.style==FOUNDRY || p.style==NEUTRAL) crane(-side*28,23);
        if(p.style==LAGOON || p.style==CORSAIR) {
            hut(-side*30,37);
        } else if(p.style==SOUTHERN || p.style==NORTHERN || p.style==WINDMILL) {
            beacon(-side*26,35);
        }
        wharfDetails(side);
        breakwaterBatteries();
        buildArena();
    }

    void buildArena() {
        if (p.site.resource()) return;
        boolean capital = p.site.capital();
        int[] spec = arenaLocalPos(p.site);
        int x = spec[0], z = spec[1], r = spec[2];
        if (Tournaments.arenaTheme(p.site) == Tournaments.ArenaTheme.LAND_PIT) {
            colosseum(z, capital ? 0 : 4, r);
            return;
        }
        boolean ruins = Tournaments.arenaTheme(p.site) == Tournaments.ArenaTheme.MARINE_RUINS;
        Block plank = ruins ? PRISMARINE_BRICKS : SPRUCE_PLANKS;
        Block postLog = ruins ? DARK_PRISMARINE : SPRUCE_LOG;
        Block lampBlk = ruins ? SEA_LANTERN : LANTERN;
        if (capital) {
            // Straight pier boardwalk north from arena gate (z-r) onto the solid outer-city west shoreline (z=45)
            int startZ = 45;
            p.fill(x-2,0,startZ,x+2,0,z-r,plank);
            for (int i=startZ+2; i<z-r-1; i+=5) for (int s:SIDES) {
                p.fill(x+2*s,-4,i,x+2*s,1,i,postLog);
                p.set(x+2*s,2,i,lampBlk);
            }
        } else {
            // Neat L-shaped boardwalk from Town west quay (-35, 20..22) behind battery causeway west to x=-62, then south to gate (z-r=40)
            p.fill(x-2,0,20,-35,0,22,plank);
            p.fill(x-2,0,22,x+2,0,z-r,plank);
            for (int i=25; i<z-r-1; i+=5) for (int s:SIDES) {
                p.fill(x+2*s,-4,i,x+2*s,1,i,postLog);
                p.set(x+2*s,2,i,lampBlk);
            }
        }
        if (ruins) sanctuary(x,z,r);
        else tournamentShip(x,z,r);
        gate(x,ruins?0:1,z-r,false,ruins ? DARK_PRISMARINE : DARK_OAK_PLANKS);
    }

    private void gate(int x,int y,int z,boolean south,Block lintel) {
        for (int s:SIDES) p.fill(x+3*s,y+1,z,x+3*s,y+4,z,lintel);
        p.fill(x-2,y+4,z,x+2,y+4,z,lintel);
        p.put(x,y+4,z+(south?1:-1),SPRUCE_WALL_SIGN.defaultBlockState()
                .setValue(WallSignBlock.FACING,south ? SOUTH : NORTH));
    }

    private void podium(int x,int y,int z,int r,Block tile,Block edge,Block stairs) {
        for (int i=-r;i<=r;i++) for (int j=-r;j<=r;j++) {
            int d=Math.abs(i)+Math.abs(j);
            if (d<=r+1) p.set(x+i,y+1,z+j,d==r+1 || Math.max(Math.abs(i),Math.abs(j))==r ? edge : tile);
        }
        for (int s:SIDES) for (int i=-1;i<=1;i++) {
            p.step(x+i,y+1,z+s*(r+1),stairs,s>0?NORTH:SOUTH,false);
            p.step(x+s*(r+1),y+1,z+i,stairs,s>0?WEST:EAST,false);
        }
    }

    private void colosseum(int cz,int y,int r) {
        int cut = r >= 20 ? 11 : r >= 15 ? 8 : 6;
        Block flag = switch (p.style) {
            case NORTHERN -> LIGHT_BLUE_BANNER;
            case SAFFRON -> YELLOW_BANNER;
            case FOUNDRY -> BLACK_BANNER;
            case WINDMILL -> ORANGE_BANNER;
            default -> RED_BANNER;
        };
        for (int x=-r;x<=r;x++) for (int z=-r;z<=r;z++) {
            int a=Math.abs(x), b=Math.abs(z), t=cz+z;
            int depth=Math.min(r-Math.max(a,b),(r+cut-a-b)/2);
            if (a+b>r+cut) continue;
            p.fill(x,y-2,t,x,y-1,t,p.base);
            p.fill(x,y+1,t,x,y+12,t,AIR);
            int ring=(int)Math.round(Math.hypot(x,z));
            Block sand=ring==r-5 ? CUT_SANDSTONE : a+b==r-4 ? SMOOTH_SANDSTONE :
                    (x*x+z*z+3*x*z)%17==0 ? COARSE_DIRT : SAND;
            p.set(x,y,t,depth<4 ? STONE_BRICKS : sand);
            if (a<=2 && b>=r-3) {
                p.set(x,y,t,a==2 ? CUT_SANDSTONE : SMOOTH_SANDSTONE);
                if (z>0 && b==r) continue;
            } else if (depth>=1 && depth<=3) {
                int h=4-depth;
                p.fill(x,y+1,t,x,y+h-1,t,CUT_SANDSTONE);
                p.step(x,y+h,t,h==2 ? SMOOTH_SANDSTONE_STAIRS : SANDSTONE_STAIRS,
                        a>b ? (x>0?EAST:WEST) : (z>0?SOUTH:NORTH),false);
            }
            if (depth!=0) continue;
            boolean diagonal=Math.max(a,b)<r;
            int u=Math.min(a,b);
            boolean portal=a<=2 && b>=r-1;
            int bay=diagonal ? (a+2*b)%4 : (u+1)%4;
            boolean pier=!portal && (bay==0 || u==cut);
            for (int h:new int[]{0,5}) {
                if (pier) {
                    p.fill(x,y+h+1,t,x,y+h+4,t,SMOOTH_SANDSTONE);
                    p.set(x,y+h+1,t,STONE_BRICKS);
                    p.set(x,y+h+4,t,CHISELED_SANDSTONE);
                } else if (!portal && bay!=2) {
                    boolean positive=(a>b?z:x)>0;
                    boolean high=positive==(bay==3);
                    p.step(x,y+h+4,t,SANDSTONE_STAIRS,a>b?(high?SOUTH:NORTH):(high?EAST:WEST),true);
                }
                p.set(x,y+h+5,t,h==0 ? CUT_SANDSTONE : STONE_BRICKS);
            }
            if (!diagonal && !portal && !pier) {
                // Low sill beneath the arches.
                p.set(x,y+1,t,CUT_SANDSTONE);
            }
            if (pier && !diagonal) p.set(x,y+11,t,u==cut ? CAMPFIRE : flag);
        }
        // Recess the lintel one block so even its outward sign stays inside the footprint.
        gate(0,y,cz+r-1,true,CHISELED_SANDSTONE);
        int awning = r >= 20 ? 7 : 5;
        for (int s:SIDES) {
            for (int d=1;d<=4;d++) for (int i=-awning;i<=awning;i++) {
                int h=y+8-(d-1)/2;
                p.set(s*(r-d),h,cz+i,i%2==0 ? p.accent : WHITE_WOOL);
                if (d==4) p.set(s*(r-d),h-1,cz+i,i%2==0 ? DARK_OAK_SLAB : BIRCH_SLAB);
            }
            for (int k:SIDES) {
                int x=s*(r-4), z=cz+awning*k;
                p.fill(x,y+1,z,x,y+6,z,DARK_OAK_FENCE);
                p.set(x,y+5,z-k,CHAIN);
                p.lamp(x,y+4,z-k);
                int off=r>=20 ? 10 : r>=15 ? 7 : 4;
                x=s*off;
                z=cz+k*off;
                p.set(x,y+1,z,CHISELED_SANDSTONE);
                p.set(x,y+2,z,STONE_BRICK_WALL);
                p.set(x,y+3,z,LANTERN);
                p.set(x+s,y+1,z,SPRUCE_PLANKS);
                p.set(x+s,y+2,z,IRON_BARS);
                p.set(x+s,y+1,z-k,Rig.SHIELD.get());
            }
        }
        podium(0,y,cz,r >= 20 ? 4 : 3,SMOOTH_SANDSTONE,CUT_SANDSTONE,SANDSTONE_STAIRS);
    }

    private void sanctuary(int cx,int cz,int r) {
        for (int i=-r;i<=r;i++) for (int j=-r;j<=r;j++) {
            int x=cx+i,z=cz+j,a=Math.abs(i),b=Math.abs(j),d=Math.max(a,b);
            if (a+b>2*r-5) continue;
            boolean rim=d==r || a+b==2*r-5;
            boolean pool=Math.min(a,b)>=3 && d>=5 && d<=r-5;
            p.fill(x,1,z,x,13,z,AIR);
            p.fill(x,rim ? Math.min(-5,p.ground(p.ox+x,p.oz+z)-IslandLayout.PLAZA_Y) : -1,z,x,-1,z,DARK_PRISMARINE);
            if (pool) {
                if ((a+b)%4==0) p.set(x,-1,z,SEA_LANTERN);
                p.set(x,0,z,d==r-5 && a==3 ? KELP : WATER);
            } else {
                p.set(x,0,z,rim || a+b==5 ? DARK_PRISMARINE : Math.min(a,b)==2 ?
                        SMOOTH_QUARTZ : (i*i+j*7)%11==0 ? MOSSY_STONE_BRICKS : PRISMARINE_BRICKS);
            }
            if (!rim || j==-r && a<3) continue;
            p.set(x,1,z,PRISMARINE_WALL);
            int u=a>b?j:i;
            if (d<r || Math.abs(u)>r-5) continue;
            int bay=Math.floorMod(u+3,6);
            boolean broken=(i==r && j>0 || j==r && i<0);
            for (int h:new int[]{0,5}) {
                if (broken && h>0) break;
                if (bay==0) {
                    p.set(x,h+1,z,CHISELED_STONE_BRICKS);
                    p.fill(x,h+2,z,x,h+3,z,PRISMARINE_BRICKS);
                    p.set(x,h+4,z,broken ? MOSSY_STONE_BRICKS : SEA_LANTERN);
                } else if (bay==1 || bay==5) {
                    p.step(x,h+4,z,PRISMARINE_BRICK_STAIRS,a>b?(bay==1?NORTH:SOUTH):(bay==1?WEST:EAST),true);
                }
                if (!broken || bay==0 || bay==1) p.set(x,h+5,z,h==0 ? DARK_PRISMARINE : OXIDIZED_CUT_COPPER);
            }
        }
        for (int s:SIDES) {
            for (int i=-5;i<=5;i++) {
                int h=13-(Math.abs(i)+1)/2;
                if (s>0 && i>1) continue;
                p.fill(cx+i,10,cz+s*r,cx+i,h-1,cz+s*r,PRISMARINE_BRICKS);
                p.set(cx+i,h,cz+s*r,WEATHERED_CUT_COPPER_SLAB);
            }
            p.set(cx,11,cz+s*r,SEA_LANTERN);
            for (int k:SIDES) {
                int x=cx+s*(r-4),z=cz+k*(r-4);
                for (int h:new int[]{0,5,10}) {
                    p.fill(x-1,h,z-1,x+1,h,z+1,h==5 ? WEATHERED_COPPER : OXIDIZED_CUT_COPPER);
                    if (h<10) {
                        p.fill(x,h+1,z,x,h+4,z,SEA_LANTERN);
                        for (int a:SIDES) for (int b:SIDES)
                            p.fill(x+a,h+1,z+b,x+a,h+4,z+b,PRISMARINE_BRICKS);
                    }
                }
                p.set(x,11,z,WEATHERED_COPPER);
                p.set(x,12,z,LIGHTNING_ROD);
                // Broken spans frame the lateral causeways, with water visible below.
                x=cx+s*(r-6);
                z=cz+k*4;
                p.fill(x,0,z,x,3,z,MOSSY_STONE_BRICKS);
                p.set(x,4,z,CHISELED_STONE_BRICKS);
                p.put(x-s,2,z,GLOW_LICHEN.defaultBlockState().setValue(
                        MultifaceBlock.getFaceProperty(s>0?EAST:WEST),true));
                p.step(x,4,z-k,PRISMARINE_BRICK_STAIRS,k>0?SOUTH:NORTH,true);
                p.set(x,5,z,SEA_LANTERN);
                for (int i=1;i<=(s==1 && k==1 ? 1 : 4);i++) {
                    if (s==1 && k==-1 && i==4) break;
                    p.set(x,5,z-k*i,PRISMARINE_BRICKS);
                    p.set(x,6,z-k*i,PRISMARINE_SLAB);
                }
                if (s<0 || k<0) p.put(x,4,z-2*k,VINE.defaultBlockState().setValue(VineBlock.UP,true));
            }
        }
        podium(cx,0,cz,r >= 20 ? 3 : 2,PRISMARINE_BRICKS,SMOOTH_QUARTZ,PRISMARINE_BRICK_STAIRS);
        p.set(cx,1,cz,SEA_LANTERN);
    }

    private void tournamentShip(int cx,int cz,int r) {
        int baseW = r >= 20 ? 13 : 12;
        for (int j=-r;j<=r;j++) {
            int z=cz+j, end=r-Math.abs(j);
            int w=baseW-Math.max(0,7-end)*Math.max(0,7-end)/(j<0?10:7);
            int sheer=end<2 ? 2 : end<5 ? 1 : 0;
            for (int i=-w;i<=w;i++) {
                int x=cx+i,a=Math.abs(i);
                p.fill(x,2,z,x,21,z,AIR);
                if (a<=w-2) p.fill(x,-5,z,x,-3,z,DARK_OAK_PLANKS);
                if (a<w) p.set(x,-2,z,POLISHED_BLACKSTONE_BRICKS);
                p.set(x,-1,z,a==w ? BLACKSTONE : DARK_OAK_PLANKS);
                p.set(x,0,z,a==w && j%4==0 ? STRIPPED_OAK_LOG : SPRUCE_PLANKS);
                p.set(x,1,z,a==w ? DARK_OAK_PLANKS : a<=1 ? RED_WOOL :
                        a==2 ? STRIPPED_OAK_WOOD : a%3==0 ? SPRUCE_PLANKS : OAK_PLANKS);
                if (end==0 && j<0 && a<=2) {
                    p.step(x,1,z,SPRUCE_STAIRS,SOUTH,false);
                } else if (a==w || end==0) {
                    p.fill(x,2,z,x,1+sheer,z,DARK_OAK_PLANKS);
                    p.set(x,2+sheer,z,j%4==0 ? STRIPPED_SPRUCE_LOG : DARK_OAK_FENCE);
                    if (j%4==0) p.set(x,3+sheer,z,LANTERN);
                }
            }
        }
        int bw = r >= 20 ? 6 : 5;
        for (int s:SIDES) {
            int z=cz+s*(r-4);
            // Balcony over an open passage; paired stairs climb from midships.
            for (int i=-bw;i<=bw;i++) {
                int x=cx+i;
                for (int d=-1;d<=2;d++) {
                    int t=z+s*d;
                    p.set(x,5,t,DARK_OAK_PLANKS);
                    if (Math.abs(i)==bw || d==2 || d==-1 && Math.abs(i)<3)
                        p.set(x,6,t,SPRUCE_FENCE);
                    if (Math.abs(i)==bw && (d==-1 || d==2))
                        p.fill(x,2,t,x,8,t,STRIPPED_DARK_OAK_LOG);
                    p.set(x,9-Math.abs(i)/3,t,i%2==0 ? WHITE_WOOL : p.accent);
                }
                if (Math.abs(i)==3 || Math.abs(i)==4) for (int h=0;h<4;h++) {
                    int t=z+s*(h-5);
                    p.fill(x,2,t,x,1+h,t,SPRUCE_PLANKS);
                    p.step(x,2+h,t,SPRUCE_STAIRS,s>0?SOUTH:NORTH,false);
                }
            }
            for (int k:SIDES) {
                int x=cx+k*(baseW-3),t=cz+4*s;
                p.set(x,2,t,BARREL);
                p.set(x,3,t,Rig.COIL.get());
                p.set(x-k,2,t,s>0 ? Rig.RACK.get() : Rig.CAPSTAN.get());
                p.lamp(cx+k*2,4,z);
            }
            mast(cx,z,s);
        }
        for (int i=0;i<=3;i++) {
            p.fill(cx,6+i,cz+r-3+i,cx,7+i,cz+r-3+i,DARK_OAK_LOG);
        }
        p.set(cx,11,cz+r,Rig.EYE.get());
    }

    private void mast(int x,int z,int s) {
        int height=s>0 ? 18 : 21;
        // The forward mast rakes toward the prow above the awning.
        int lean=s>0 ? 1 : 0;
        p.fill(x,5,z,x,11,z,SPRUCE_LOG);
        p.fill(x,11,z+lean,x,height,z+lean,SPRUCE_LOG);
        z+=lean;
        p.fill(x+1,height,z,x+3,height,z,p.accent);
        p.set(x+1,height-1,z,p.accent);
        for (int i=-6;i<=6;i++) {
            int top=height-2-(i+6)/5;
            p.set(x+i,top,z,STRIPPED_SPRUCE_WOOD);
            int drop=3+(36-i*i)/12;
            for (int d=1;d<=drop;d++) {
                int bow=d>1 && d<drop ? 2 : 1;
                Block cloth=d==drop || Math.abs(i)==5 ? p.accent : WHITE_WOOL;
                p.set(x+i,top-d,z-s*bow,cloth);
                if (d==1 || d==drop) p.set(x+i,top-d,z-2*s,cloth);
                if (d==1) p.set(x+i,top,z-s,SPRUCE_FENCE);
            }
        }
        for (int k:SIDES) {
            int h=height-(k>0?4:2);
            p.set(x+6*k,h-1,z,Rig.BLOCK.get());
            p.set(x+6*k,h-2,z,CHAIN);
            p.lamp(x+6*k,h-3,z);
            for (int y=3;y<h;y++) {
                int span=8-(y-3)*7/(h-3);
                p.set(x+span*k,y,z-s*3,CHAIN);
                int next=8-(y-2)*7/(h-3);
                if (next<span) p.set(x+next*k,y,z-s*3,CHAIN);
            }
            p.fill(x+k,h,Math.min(z,z-3*s),x+k,h,Math.max(z,z-3*s),SPRUCE_FENCE);
            p.set(x+k*8,2,z-s*3,Rig.BLOCK.get());
        }
    }

    private void wharfDetails(int side) {
        switch(p.style) {
            case SOUTHERN, SAFFRON -> {
                // Fabric sun arcade over the promenade
                for(int x=-12;x<=12;x+=4) {
                    p.fill(x,1,18,x,4,18,p.fence);
                    p.fill(x,1,21,x,4,21,p.fence);
                    p.fill(x,5,18,x,5,21,p.beam);
                    p.lamp(x,4,19);
                }
                for(int x=-12;x<=12;x++) for(int z=17;z<=22;z++)
                    p.set(x,5+(z==19 || z==20?1:0),z,x%2==0?p.accent:WHITE_WOOL);
            }
            case NORTHERN -> {
                for(int s:SIDES) {
                    p.fill(10*s-5,1,23,10*s+5,1,23,p.base);
                    for(int i=-4;i<=4;i+=2) p.set(10*s+i,2,23,p.base);
                    p.flag(13*s,2,23);
                }
            }
            case SAKURA -> {
                for(int i:new int[]{-6,-3,3,6})p.fill(i,p.ground(p.ox+i,p.oz+53)-65,53,i,0,53,p.base);
                Cathay.arch(p,0,53);
            }
            case LAGOON, CORSAIR -> {
                // Nets weighted with trapdoors beside the fish sheds
                for(int x=-6;x<=6;x+=6) {
                    int c=-side*20+x+side*3;
                    post(c,27,false);
                    p.fill(c,1,27,c,5,27,p.beam);
                    p.set(c,6,27,LANTERN);
                }
                for(int x=-6;x<=6;x++) {
                    int c=-side*20+x+side*3;
                    p.set(c,5,27,p.deck);
                    if(x%6!=0) p.fill(c,3+Math.abs(x%2),27,c,4,27,COBWEB);
                }
            }
            case NEUTRAL, FOUNDRY -> {
                // Keep side quay cargo crates on the quay edge (z=18..21) instead of protruding into ship slips!
                for(int s:SIDES) {
                    int c=18*s;
                    p.fill(c-1,1,19,c+1,1,20,p.style==FOUNDRY?IRON_BLOCK:HAY_BLOCK);
                    p.fill(c,2,19,c,2,20,BARREL);
                }
            }
            case WINDMILL -> {
                for(int s:SIDES) {
                    p.fill(3*s,1,15,3*s,1,21,p.fence);
                    p.set(3*s,2,21,LANTERN);
                    p.fill(5*s,1,17,5*s,1,20,GRASS_BLOCK);
                    for(int z=17;z<=20;z++) p.set(5*s,2,z,s<0?RED_TULIP:ORANGE_TULIP);
                }
            }
            case ASTRAL -> {
                for(int s:SIDES) for(int z=25;z<50;z+=10) {
                    p.fill(2*s,1,z,2*s,4,z,QUARTZ_PILLAR);
                    p.set(2*s,5,z,SEA_LANTERN); p.set(2*s,6,z,END_ROD);
                }
            }
            default -> throw new IllegalStateException();
        }
    }

    void post(int x,int z,boolean light) {
        int floor=p.ground(p.ox+x,p.oz+z)-IslandLayout.PLAZA_Y;
        p.fill(x,floor,z,x,1,z,p.beam);
        p.set(x,2,z,light?LANTERN:SPRUCE_SLAB);
    }

    private void pier(int x,int start,int end) {
        p.fill(x-2,0,start,x+2,0,end,p.deck);
        p.fill(x-3,0,end-2,x+3,0,end,p.deck);
        for(int z=start+2;z<end-1;z+=5) {
            p.fill(x-2,0,z,x+2,0,z,p.beam);
            for(int s:SIDES) {
                post(x+2*s,z,(z-start)%10==2);
                p.step(x+2*s,-1,z+1,SPRUCE_STAIRS,NORTH,true);
                p.step(x+2*s,-1,z-1,SPRUCE_STAIRS,SOUTH,true);
            }
        }
        // 2.4.0 Side climb-out ladders along BOTH pier flanks every 7 blocks so NPCs & players climb straight back up!
        for(int z=start+4;z<end-3;z+=7) {
            for(int s:SIDES) {
                p.quayAccess.ladder(p,x+2*s,z,s>0?EAST:WEST,-2,p.beam);
            }
        }
        for(int s:SIDES) post(x+3*s,end,true);
        p.set(x-1,1,end-1,BARREL);
        p.set(x+1,1,end-1,CRAFTING_TABLE);
        p.quayAccess.ladder(p,x,end,SOUTH,-2,p.beam);
    }

    void crane(int x,int z) {
        p.fill(x-1,1,z-2,x+1,2,z,p.base);
        p.fill(x,3,z-1,x,10,z-1,p.beam);
        p.fill(x,9,z-4,x,9,z+6,p.beam);
        for(int i=1;i<=4;i++) p.set(x,4+i,z-1+i,p.beam);
        p.fill(x,7,z-4,x,8,z-3,p.base);
        p.fill(x,4,z+6,x,8,z+6,CHAIN);
        p.fill(x-1,2,z+5,x+1,3,z+7,SPRUCE_PLANKS);
        p.fill(x,2,z+5,x,3,z+7,BARREL);
        for(int s:SIDES) {
            p.set(x+s,5,z-1,GRINDSTONE);
            p.set(x+s,4,z-1,p.deck);
        }
        p.set(x,10,z+6,LANTERN);
    }

    static int mainPierEnd(IslandLayout.HarborStyle style) {
        return switch(style) {
            case NORTHERN, SAKURA -> 60;
            case LAGOON, CORSAIR -> 35;
            case NEUTRAL, FOUNDRY -> 46;
            default -> 52;
        };
    }

    void breakwaterBatteries() {
        for(int side:SIDES){
            int x=side*BATTERY_X,z=BATTERY_Z;
            // Solid elevated seaward bastion extending out to z=30 with clear open-water firing arc
            int floor=Math.min(-3,p.ground(p.ox+x,p.oz+z)-IslandLayout.PLAZA_Y);
            for(int u=x-2;u<=x+2;u++)for(int v=z-2;v<=z+2;v++){
                int bed=Math.min(floor,p.ground(p.ox+u,p.oz+v)-IslandLayout.PLAZA_Y);
                p.fill(u,bed,v,u,BATTERY_Y-2,v,p.base);
            }
            // Stone causeway connecting bastion cleanly back to the quay at z=19 (closing z=19..22 flank gap)
            int quayX = Math.min(x - 1, side * 34), quayX2 = Math.max(x + 1, side * 34);
            p.fill(quayX, Math.min(-2, floor), 19, quayX2, 0, 23, p.base);
            p.fill(quayX, 0, 19, quayX2, 0, 23, p.road);
            p.fill(quayX, 1, 19, quayX2, 3, 23, AIR);
            p.fill(x-1,Math.min(-2,floor),23,x+1,0,z-2,p.base);
            p.fill(x-1,0,23,x+1,0,z-2,p.road);
            for(int u=x-1;u<=x+1;u++){
                var plant=p.get(u,1,23);
                if(plant!=null && plant.getBlock() instanceof net.minecraft.world.level.block.BushBlock)p.set(u,1,23,AIR);
            }
            // 1.9.9 Ascending 3-wide stone stairs climbing smoothly SOUTH from quay (z=24,y=1) onto bastion deck (z=28,y=4)
            int topY=BATTERY_Y-1;
            int startZ=z-2-topY;
            for(int step=1;step<=topY;step++){
                int sz=startZ+step-1;
                p.fill(x-1,0,sz,x+1,step-1,sz,p.base);
                for(int u=-1;u<=1;u++) p.step(x+u,step,sz,STONE_BRICK_STAIRS,SOUTH,false);
                p.fill(x-1,step+1,sz,x+1,step+3,sz,AIR);
            }
            p.elevation=BATTERY_Y-2;
            cannon(x,z);
            p.elevation=0;
        }
    }

    /** 2.11.7 Capital harbor entrance batteries at (±104, 52), cleanly south of the outer-city bastions with zero building overlap! */
    void capitalHarborBatteries() {
        for(int side:SIDES){
            int x=side*CAPITAL_BATTERY_X,z=CAPITAL_BATTERY_Z;
            int floor=Math.min(-3,p.ground(p.ox+x,p.oz+z)-IslandLayout.PLAZA_Y);
            for(int u=x-2;u<=x+2;u++)for(int v=z-2;v<=z+2;v++){
                int bed=Math.min(floor,p.ground(p.ox+u,p.oz+v)-IslandLayout.PLAZA_Y);
                p.fill(u,bed,v,u,BATTERY_Y-2,v,p.base);
            }
            // 2.11.10 Connect harbor entrance battery stair foot cleanly inward to the quay promenade (x=±96..±104, z=45..47)
            int inLo = Math.min(x - 1, side * 96), inHi = Math.max(x + 1, side * 96);
            p.fill(inLo, Math.min(-2, floor), 45, inHi, 0, 47, p.base);
            p.fill(inLo, 0, 45, inHi, 0, 47, p.road);
            p.fill(inLo, 1, 45, inHi, 3, 47, AIR);
            p.fill(x-1,Math.min(-2,floor),44,x+1,0,z-2,p.base);
            p.fill(x-1,0,44,x+1,0,z-2,p.road);
            int topY=BATTERY_Y-1;
            int startZ=z-2-topY;
            for(int step=1;step<=topY;step++){
                int sz=startZ+step-1;
                p.fill(x-1,0,sz,x+1,step-1,sz,p.base);
                for(int u=-1;u<=1;u++) p.step(x+u,step,sz,STONE_BRICK_STAIRS,SOUTH,false);
                p.fill(x-1,step+1,sz,x+1,step+3,sz,AIR);
            }
            p.elevation=BATTERY_Y-2;
            cannon(x,z);
            p.elevation=0;
        }
    }

    void cannon(int x,int z) {
        p.fill(x-2,1,z-2,x+2,1,z+2,p.base);
        p.set(x,1,z,p.beam);
        p.put(x,2,z,Rig.GUN.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,SOUTH));
        p.fill(x,2,z+1,x,3,z+2,AIR);
        p.fill(x,2,z-2,x,4,z-1,AIR);
        for(int s:SIDES){
            p.step(x+s,2,z+2,p.stair,NORTH,false);
            p.set(x+s*2,2,z+2,p.slab);
            p.put(x+s,2,z,GRINDSTONE.defaultBlockState().setValue(GrindstoneBlock.FACING,s<0?WEST:EAST));
            p.set(x+s*2,2,z-1,BARREL);
            p.set(x+s,2,z-2,Rig.LOCKER.get());
            p.set(x+s*2,2,z-2,p.beam);
            p.set(x+s*2,3,z-2,LANTERN);
        }
    }

    /** 1.5.0 Real operational coastal cannon emplacement for resource fortress islands (replaces decorative dispenser). */
    void outpostCannon(int x,int z) {
        p.fill(x-1,1,z-1,x+1,1,z+1,p.base);
        p.set(x,1,z,p.beam);
        p.put(x,2,z,Rig.GUN.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,SOUTH));
        p.fill(x,2,z+1,x,3,z+2,AIR);
        // 2.11.10 Clear rear entry & stone stair so players and gunners walk smoothly onto the raised gun deck
        p.fill(x,2,z-2,x,3,z-1,AIR);
        p.step(x,1,z-2,STONE_BRICK_STAIRS,SOUTH,false);
        for(int s:SIDES){
            p.put(x+s,2,z,GRINDSTONE.defaultBlockState().setValue(GrindstoneBlock.FACING,s<0?WEST:EAST));
            p.set(x+s,2,z-1,s<0?Rig.LOCKER.get():BARREL);
        }
    }

    void hut(int c,int z) {
        int x=Math.abs(c)>30?c:c<0?-20:20;
        p.fill(Math.min(c,x),0,z-1,Math.max(x,c),0,z+1,p.deck);
        p.fill(c-4,0,z-4,c+4,0,z+4,p.deck);
        for(int s:SIDES) for(int t:SIDES) {
            post(c+s*3,z+t*3,false);
            p.fill(c+s*3,1,z+t*3,c+s*3,5,z+t*3,p.beam);
        }
        p.fill(c-2,1,z-3,c+2,3,z-3,p.wall);
        p.fill(c-2,1,z-2,c+2,1,z-2,BARREL);
        p.set(c,2,z-2,SMOKER);
        p.fill(c-3,5,z-3,c+3,5,z+3,p.deck);
        p.lamp(c,4,z);
        new TownHouses(p).hip(c,5,z,4,4);
    }

    void beacon(int c,int z) {
        p.fill(c-4,0,z-3,c+4,0,z+4,p.base);
        for(int s:SIDES) for(int t:SIDES) {
            if(p.site.resource()) {
                p.set(c+s*4,1,z+t*3,p.beam);
                p.set(c+s*4,2,z+t*3,LANTERN);
            } else post(c+s*4,z+t*3,true);
        }
        for(int y=1;y<=13;y++) {
            int r=y<6?3:2;
            Block b=y<=2?p.base:(y/3)%2==0?WHITE_CONCRETE:p.accent;
            for(int i=-r;i<=r;i++) for(int j=-r;j<=r;j++) {
                int a=Math.abs(i)+Math.abs(j);
                if(a<2*r && (Math.abs(i)==r || Math.abs(j)==r || a==2*r-1)) p.set(c+i,y,z+j,b);
            }
            if(y%4==0) p.set(c,y,z+r,p.glass);
            p.put(c-1,y,z,LADDER.defaultBlockState().setValue(LadderBlock.FACING,EAST));
            p.set(c-2,y,z,p.beam);
        }
        p.fill(c,1,z-3,c,3,z-3,AIR);
        p.fill(c-3,14,z-3,c+3,14,z+3,p.base);
        p.put(c-1,14,z,LADDER.defaultBlockState().setValue(LadderBlock.FACING,EAST));
        p.fill(c-1,15,z,c-1,16,z,AIR);
        p.fill(c-1,15,z+1,c-1,16,z+1,AIR);
        p.rim(c-3,15,z-3,c+3,z+3,p.fence);
        for(int y=15;y<=17;y++) p.rim(c-2,y,z-2,c+2,z+2,GLASS_PANE);
        for(int s:SIDES) for(int t:SIDES) p.fill(c+2*s,15,z+2*t,c+2*s,18,z+2*t,p.beam);
        p.fill(c,15,z,c,17,z,SEA_LANTERN);
        p.fill(c-3,18,z-3,c+3,18,z+3,p.tile);
        p.fill(c-2,19,z-2,c+2,19,z+2,p.tile);
        p.fill(c-1,20,z-1,c+1,20,z+1,p.tile);
        p.set(c,21,z,LANTERN);
    }
}
