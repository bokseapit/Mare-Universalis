package cn.archipelago;

import net.minecraft.core.Direction;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.*;
import static net.minecraft.core.Direction.*;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import cn.archipelago.IslandLayout.HarborStyle;
import java.util.Random;

/** A finished block plan is shared by chunk workers. No neighboring chunk reads or writes. */
final class HarborPlan {
    static final int[] SIDES = {-1, 1};
    private static final int MIN_Y = 12, MAX_Y = 142;
    private static final int Y_OFFSET = IslandLayout.PLAZA_Y - MIN_Y;
    final HarborStyle style;
    final Block wall, base, beam, tile, stair, slab, deck, road, accent, glass, door, shutter, fence;
    final Random random;
    final int ox, oz;
    final int R,SIZE;
    final WorldChart.Site site;
    net.minecraft.core.BlockPos bankDesk;
    final long seed;
    int ground(int x,int z){
        return SeaTerrain.surface(ox+site.rotateX(x-ox,z-oz),oz+site.rotateZ(x-ox,z-oz),seed);
    }
    private final BlockState[][] columns;
    final QuayAccess quayAccess = new QuayAccess();
    private int[] connectCol=new int[512];
    private int[] connectRow=new int[512];
    private int connectCount=0;
    private int tx,tz;
    private boolean placingFlag;
    final java.util.List<net.minecraft.core.BlockPos> flagCloth=new java.util.ArrayList<>();
    int elevation;
    private Rotation turn=Rotation.NONE;

    void at(int x,int z,Direction front) {
        tx=x; tz=z;
        turn=switch(front) {
            case NORTH -> Rotation.CLOCKWISE_180;
            case EAST -> Rotation.COUNTERCLOCKWISE_90;
            case WEST -> Rotation.CLOCKWISE_90;
            default -> Rotation.NONE;
        };
    }

    HarborPlan(WorldChart.Site site,long seed) { this(site,seed,false); }

    HarborPlan(WorldChart.Site site,long seed,boolean blueprint) {
        this.site=site;
        this.seed=seed;
        this.ox=site.x();
        this.oz=site.z();
        HarborStyle style=site.style();
        R=blueprint?20:site.capital()?256:108;
        SIZE=R*2+1;
        columns=new BlockState[SIZE*SIZE][];
        random = new Random(SeaTerrain.mix(seed,ox,oz));
        boolean outpost=style==WILD && !site.frontier();
        if(site.frontier())style=NEUTRAL;
        if(outpost) {
            style=Outpost.palette(site.kind());
            random.setSeed(SeaTerrain.mix(seed,ox,oz));
        }
        Block[] p = palette(style);
        this.style=style;
        wall=p[0]; base=p[1]; beam=p[2]; tile=p[3]; stair=p[4]; slab=p[5]; deck=p[6];
        road=p[7]; accent=p[8]; glass=p[9]; door=p[10]; shutter=p[11]; fence=p[12];
        if(blueprint || site.frontier())return;
        if(outpost) {
            new Outpost(this,seed).build();
        } else if(site.capital()) {
            new CapitalBuilder(this,CapitalMap.of(style)).build();
            new OuterCity(this).build();
            new Waterfront(this).buildArena();
        } else {
            streets();
            new TownHouses(this).build();
            new Skyline(this).build();
            new Waterfront(this).build();
        }
        if (HarborBank.service(site))BankHall.build(this);
        if (Underground.kindOf(site) != Underground.Kind.NONE) Underground.build(this);
        quayAccess.finish(this);
        connect();
        flagCloth.removeIf(q->{
            int dx=q.getX()-ox,dz=q.getZ()-oz;
            var state=get(site.localX(dx,dz),q.getY()-IslandLayout.PLAZA_Y,site.localZ(dx,dz));
            return state==null || !state.is(accent);
        });
    }

    static Block flagColor(HarborStyle style){return palette(style)[8];}
    private static Block[] palette(HarborStyle style){
        return switch (style) {
            case SOUTHERN -> new Block[]{CALCITE, SMOOTH_SANDSTONE, STRIPPED_OAK_LOG, BRICKS, BRICK_STAIRS, BRICK_SLAB,
                OAK_PLANKS, CUT_SANDSTONE, RED_WOOL, LIGHT_BLUE_STAINED_GLASS_PANE, OAK_DOOR, WARPED_TRAPDOOR, OAK_FENCE};
            case NORTHERN -> new Block[]{SPRUCE_PLANKS, STONE_BRICKS, DARK_OAK_LOG, DEEPSLATE_TILES, DEEPSLATE_TILE_STAIRS,
                DEEPSLATE_TILE_SLAB, DARK_OAK_PLANKS, ANDESITE, BLUE_WOOL, YELLOW_STAINED_GLASS_PANE, SPRUCE_DOOR, SPRUCE_TRAPDOOR, DARK_OAK_FENCE};
            case NEUTRAL -> new Block[]{WHITE_TERRACOTTA, MUD_BRICKS, STRIPPED_DARK_OAK_LOG, WAXED_WEATHERED_CUT_COPPER,
                WAXED_WEATHERED_CUT_COPPER_STAIRS, WAXED_WEATHERED_CUT_COPPER_SLAB, SPRUCE_PLANKS, PACKED_MUD, CYAN_WOOL,
                GLASS_PANE, JUNGLE_DOOR, JUNGLE_TRAPDOOR, SPRUCE_FENCE};
            case SAKURA -> new Block[]{CALCITE, STONE_BRICKS, STRIPPED_MANGROVE_LOG, DARK_PRISMARINE,
                DEEPSLATE_BRICK_STAIRS, DEEPSLATE_BRICK_SLAB, DARK_OAK_PLANKS, POLISHED_ANDESITE, RED_WOOL,
                WHITE_STAINED_GLASS_PANE, DARK_OAK_DOOR, DARK_OAK_TRAPDOOR, MANGROVE_FENCE};
            case SAFFRON -> new Block[]{SMOOTH_SANDSTONE, CUT_RED_SANDSTONE, STRIPPED_ACACIA_LOG, PRISMARINE_BRICKS,
                PRISMARINE_BRICK_STAIRS, PRISMARINE_BRICK_SLAB, BIRCH_PLANKS, CUT_SANDSTONE, MAGENTA_WOOL,
                CYAN_STAINED_GLASS_PANE, ACACIA_DOOR, ACACIA_TRAPDOOR, BIRCH_FENCE};
            case LAGOON -> new Block[]{BAMBOO_MOSAIC, JUNGLE_LOG, STRIPPED_JUNGLE_LOG, BAMBOO_PLANKS, BAMBOO_STAIRS,
                BAMBOO_SLAB, JUNGLE_PLANKS, MUD_BRICKS, LIME_WOOL, GLASS_PANE, BAMBOO_DOOR, BAMBOO_TRAPDOOR, BAMBOO_FENCE};
            case CORSAIR -> new Block[]{DARK_OAK_PLANKS, COBBLED_DEEPSLATE, SPRUCE_LOG, MANGROVE_PLANKS, MANGROVE_STAIRS,
                MANGROVE_SLAB, SPRUCE_PLANKS, COARSE_DIRT, BLACK_WOOL, ORANGE_STAINED_GLASS_PANE, SPRUCE_DOOR, DARK_OAK_TRAPDOOR, SPRUCE_FENCE};
            case FOUNDRY -> new Block[]{BRICKS, POLISHED_BLACKSTONE_BRICKS, POLISHED_BASALT, WAXED_EXPOSED_CUT_COPPER,
                WAXED_EXPOSED_CUT_COPPER_STAIRS, WAXED_EXPOSED_CUT_COPPER_SLAB, SPRUCE_PLANKS, TUFF_BRICKS,
                ORANGE_WOOL, GRAY_STAINED_GLASS_PANE, SPRUCE_DOOR, IRON_TRAPDOOR, NETHER_BRICK_FENCE};
            case ASTRAL -> new Block[]{SMOOTH_QUARTZ, POLISHED_BLACKSTONE, QUARTZ_PILLAR, PURPUR_BLOCK, PURPUR_STAIRS,
                PURPUR_SLAB, WARPED_PLANKS, SMOOTH_STONE, PURPLE_WOOL, PURPLE_STAINED_GLASS_PANE, WARPED_DOOR, WARPED_TRAPDOOR, WARPED_FENCE};
            case WINDMILL -> new Block[]{BRICKS, STONE_BRICKS, STRIPPED_SPRUCE_LOG, DARK_PRISMARINE, DARK_PRISMARINE_STAIRS,
                DARK_PRISMARINE_SLAB, OAK_PLANKS, STONE_BRICKS, GREEN_WOOL, GLASS_PANE, DARK_OAK_DOOR, SPRUCE_TRAPDOOR, OAK_FENCE};
            default -> throw new IllegalArgumentException("No settlement on a wild island");
        };
    }

    interface Sink { void place(int x, int y, int z, BlockState state); }

    void emitWorld(BoundingBox clip,Sink sink) {
        if(site.turn()==0){emit(clip,sink);return;}
        var rotation=switch(site.turn()){
            case 1->Rotation.CLOCKWISE_90;
            case 2->Rotation.CLOCKWISE_180;
            default->Rotation.COUNTERCLOCKWISE_90;
        };
        int a=clip.minX()-ox,b=clip.minZ()-oz,c=clip.maxX()-ox,d=clip.maxZ()-oz;
        int x1=site.localX(a,b),x2=site.localX(c,d),z1=site.localZ(a,b),z2=site.localZ(c,d);
        var local=new BoundingBox(ox+Math.min(x1,x2),clip.minY(),oz+Math.min(z1,z2),
            ox+Math.max(x1,x2),clip.maxY(),oz+Math.max(z1,z2));
        emit(local,(x,y,z,state)->sink.place(ox+site.rotateX(x-ox,z-oz),y,
            oz+site.rotateZ(x-ox,z-oz),state.rotate(rotation)));
    }

    void emit(BoundingBox clip, Sink sink) {
        for (int x = Math.max(-R, clip.minX()-ox); x <= Math.min(R, clip.maxX()-ox); x++) {
            for (int z = Math.max(-R, clip.minZ()-oz); z <= Math.min(R, clip.maxZ()-oz); z++) {
                BlockState[] col = columns[index(x,z)];
                if (col == null) continue;
                for (int i = 0; i < col.length; i++) {
                    int y = i + MIN_Y;
                    if (col[i] != null && y >= clip.minY() && y <= clip.maxY())
                        sink.place(ox+x, y, oz+z, col[i]);
                }
            }
        }
    }

    private int index(int x, int z) { return (x+R)*SIZE+z+R; }

    BlockState get(int x, int y, int z) {
        if (Math.abs(x)>R || Math.abs(z)>R || y+Y_OFFSET<0 || y+Y_OFFSET>MAX_Y-MIN_Y) return null;
        BlockState[] col = columns[index(x,z)];
        return col == null ? null : col[y+Y_OFFSET];
    }

    BlockPos planPoint(int x,int y,int z) {
        int local=x;
        switch(turn) {
            case CLOCKWISE_90 -> { x=-z; z=local; }
            case CLOCKWISE_180 -> { x=-x; z=-z; }
            case COUNTERCLOCKWISE_90 -> { x=z; z=-local; }
        }
        return new BlockPos(x+tx,y+elevation,z+tz);
    }

    void replaceQuayBlock(BlockPos local,BlockState state) {
        columns[index(local.getX(),local.getZ())][local.getY()+Y_OFFSET]=state;
    }

    BlockState atQuay(BlockPos local) {
        return get(local.getX(),local.getY(),local.getZ());
    }

    BlockState terrainAtQuay(BlockPos local) {
        int top = ground(ox+local.getX(),oz+local.getZ());
        return IslandGenerator.terrainBlockAt(local.getY()+IslandLayout.PLAZA_Y,top,-64);
    }

    void put(int x, int y, int z, BlockState state) {
        if (turn!=Rotation.NONE || tx!=0 || tz!=0 || elevation!=0) {
            int local=x;
            switch(turn) {
                case CLOCKWISE_90 -> { x=-z; z=local; }
                case CLOCKWISE_180 -> { x=-x; z=-z; }
                case COUNTERCLOCKWISE_90 -> { x=z; z=-local; }
            }
            x+=tx; z+=tz; y+=elevation;
            if(turn!=Rotation.NONE) state=state.rotate(turn);
        }
        if (Math.abs(x)>R || Math.abs(z)>R) throw new IllegalArgumentException("Outside harbor "+x+","+z);
        int i = index(x,z);
        int row = y+Y_OFFSET;
        if (row<0 || row>MAX_Y-MIN_Y) throw new IllegalArgumentException("Outside harbor height "+(y+IslandLayout.PLAZA_Y));
        if (columns[i] == null) columns[i] = new BlockState[MAX_Y-MIN_Y+1];
        columns[i][row] = state;
        if(placingFlag && state.is(accent))
            flagCloth.add(new net.minecraft.core.BlockPos(ox+site.rotateX(x,z),IslandLayout.PLAZA_Y+y,oz+site.rotateZ(x,z)));
        if (state.getBlock() instanceof CrossCollisionBlock) {
            if (connectCount == connectCol.length) {
                connectCol = java.util.Arrays.copyOf(connectCol, connectCount * 2);
                connectRow = java.util.Arrays.copyOf(connectRow, connectCount * 2);
            }
            connectCol[connectCount] = i;
            connectRow[connectCount] = row;
            connectCount++;
        }
    }

    void set(int x,int y,int z,Block b) { put(x,y,z,b.defaultBlockState()); }

    void fill(int x,int y,int z,int u,int v,int w,Block b) {
        for(int i=x;i<=u;i++) for(int j=z;j<=w;j++) for(int k=y;k<=v;k++) set(i,k,j,b);
    }

    void rim(int x,int y,int z,int u,int w,Block b) {
        fill(x,y,z,u,y,z,b); fill(x,y,w,u,y,w,b);
        fill(x,y,z+1,x,y,w-1,b); fill(u,y,z+1,u,y,w-1,b);
    }

    void step(int x,int y,int z,Block stairs,Direction d,boolean top) {
        put(x,y,z,stairs.defaultBlockState().setValue(StairBlock.FACING,d)
            .setValue(StairBlock.HALF,top ? Half.TOP : Half.BOTTOM));
    }

    void panel(int x,int y,int z,Direction d) {
        put(x,y,z,shutter.defaultBlockState().setValue(TrapDoorBlock.OPEN,true).setValue(TrapDoorBlock.FACING,d));
    }

    void lamp(int x,int y,int z) {
        put(x,y,z,(style==ASTRAL ? SOUL_LANTERN : LANTERN).defaultBlockState().setValue(LanternBlock.HANGING,true));
    }

    void flag(int x,int y,int z) {
        fill(x,y,z,x,y+5,z,fence);
        placingFlag=true;
        fill(x+1,y+3,z,x+3,y+5,z,accent);
        fill(x+4,y+2,z,x+5,y+4,z,accent);
        placingFlag=false;
        set(x+2,y+4,z,WHITE_WOOL);
        set(x,y+6,z,LANTERN);
    }

    void connect() {
        for (int idx=0;idx<connectCount;idx++) {
            int i=connectCol[idx], j=connectRow[idx];
            BlockState[] c = columns[i];
            if (c==null || c[j]==null || !(c[j].getBlock() instanceof CrossCollisionBlock)) continue;
            BlockState st=c[j];
            int cx=i/SIZE-R, cy=j-Y_OFFSET, cz=i%SIZE-R;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockState n=get(cx+d.getStepX(),cy,cz+d.getStepZ());
                if(n!=null && (n.is(st.getBlock()) || n.isSolidRender(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,net.minecraft.core.BlockPos.ZERO)))
                    st=st.setValue(PipeBlock.PROPERTY_BY_DIRECTION.get(d),true);
            }
            c[j]=st;
        }
        connectCol=null;
        connectRow=null;
    }

    /** 10-culture deterministic multi-block street paving with distinctive curbs and inlays. */
    Block roadTile(int x,int z,boolean edge) {
        int h=Math.floorMod((int)SeaTerrain.mix(seed^7919,x,z),16);
        boolean band=Math.floorMod(x,4)==0 || Math.floorMod(z,4)==0;
        boolean node=Math.floorMod(x,6)==0 && Math.floorMod(z,6)==0;
        return switch(style) {
            case SAKURA -> edge ? DEEPSLATE_BRICKS : node ? CHISELED_STONE_BRICKS : band ? STONE_BRICKS : h<3 ? CRACKED_STONE_BRICKS : POLISHED_ANDESITE;
            case SOUTHERN -> edge ? BRICKS : node ? TERRACOTTA : (x+z)%2==0 ? CUT_SANDSTONE : h<3 ? SANDSTONE : SMOOTH_SANDSTONE;
            case NORTHERN -> edge ? DEEPSLATE_TILES : h<4 ? COBBLESTONE : h==4 ? MOSSY_COBBLESTONE : h==5 ? GRAVEL : ANDESITE;
            case SAFFRON -> edge ? CUT_RED_SANDSTONE : node ? YELLOW_TERRACOTTA : Math.floorMod(x+z,4)==0 ? SMOOTH_RED_SANDSTONE : h<3 ? SANDSTONE : CUT_SANDSTONE;
            case LAGOON -> edge ? STRIPPED_JUNGLE_LOG : Math.floorMod(z,3)==0 ? JUNGLE_PLANKS : h<4 ? PACKED_MUD : MUD_BRICKS;
            case FOUNDRY -> edge ? POLISHED_BLACKSTONE_BRICKS : node ? WAXED_EXPOSED_CUT_COPPER : Math.floorMod(x,3)==0 ? POLISHED_BASALT : h<3 ? DEEPSLATE_BRICKS : TUFF_BRICKS;
            case WINDMILL -> edge ? POLISHED_ANDESITE : ((x+z)&3)==0 ? BRICKS : h<3 ? COBBLESTONE : STONE_BRICKS;
            case NEUTRAL -> edge ? STONE_BRICKS : node ? LIGHT_GRAY_TERRACOTTA : band ? SMOOTH_STONE : h<4 ? MUD_BRICKS : PACKED_MUD;
            case CORSAIR -> edge ? DARK_OAK_PLANKS : Math.floorMod(x*3+z,5)==0 ? SPRUCE_PLANKS : h<4 ? COBBLED_DEEPSLATE : h<6 ? GRAVEL : COARSE_DIRT;
            case ASTRAL -> edge ? QUARTZ_BRICKS : node ? PURPUR_BLOCK : Math.floorMod(x-z,6)==0 ? POLISHED_BLACKSTONE : h<4 ? POLISHED_DIORITE : SMOOTH_STONE;
            default -> edge ? base : road;
        };
    }

    private void paving(int x,int y,int z,int u,int w) {
        for(int i=x;i<=u;i++) for(int j=z;j<=w;j++) {
            boolean edge=i==x || i==u || j==z || j==w;
            set(i,y,j,roadTile(i,j,edge));
        }
    }

    private void streets() {
        paving(-32,4,-25,32,-21);
        paving(-32,0,-6,32,-2);
        paving(-33,0,12,33,19);
        int avenue = style==WINDMILL ? 7 : style==NORTHERN ? 5 : 3;
        paving(-avenue,0,-17,avenue,16);
        paving(-13,0,-1,13,12);
        for(int x=-34;x<=34;x++) {
            if(Math.abs(x)<=3 || Math.abs(Math.abs(x)-17)<=1) {
                for(int i=1;i<=4;i++) step(x,i,-17-i,STONE_BRICK_STAIRS,NORTH,false);
            } else {
                fill(x,0,-20,x,4,-18,base);
                set(x,4,-18,road);
                set(x,5,-18,x%4==0 ? beam : fence);
                if(x%8==0) set(x,5,-19,LANTERN);
            }
        }
        for(int s:SIDES) {
            paving(17*s-1,0,-17,17*s+1,-4);
            paving(32*s-1,0,-4,32*s+1,14);
            for(int z : new int[]{-3,13}) {
                int x=s*31;
                set(x,1,z,base); fill(x,2,z,x,4,z,fence);
                set(x,5,z,deck); set(x-s,5,z,deck); lamp(x-s,4,z);
            }
            for(int x:new int[]{10,28}) {
                fill(x*s-1,5,-20,x*s+1,5,-20,beam);
                for(int i=-1;i<=1;i++) set(x*s+i,6,-20,i==0?POTTED_FERN:POTTED_RED_TULIP);
            }
            for(int x:new int[]{8,30}) {
                fill(x*s-1,1,14,x*s+1,1,14,deck);
                set(x*s,2,14,POTTED_FERN);
            }
        }
    }
}

