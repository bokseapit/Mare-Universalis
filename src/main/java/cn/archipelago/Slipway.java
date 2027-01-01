package cn.archipelago;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.tags.*;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.*;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.Campaign.*;

final class Slipway {
    static final String[] NAMES={"港湾划艇","单桅帆船","飞剪侦察艇","远洋商船","武装私掠船","双桅护卫舰"};
    static final int[] LENGTH={9,19,27,31,35,43},BEAM={5,7,7,11,11,15},PAIRS={0,2,3,3,5,7};
    static final String[] BOW={"快船首","包铁艏","平艏楼"},RIG={"素帆","赤帆","靛帆","硬帆","裸桅"},
        CABIN={"敞篷","货舱","舰长室"},BATTERY={"标准炮列","卸炮","加强炮列"};
    record MastSpec(int x,int y,int z,int w,int h,int shape,int colA,int colB){}
    final Map<BlockPos,BlockState> cells=new LinkedHashMap<>();
    private final Set<BlockPos> clearance=new HashSet<>();
    private final Set<BlockPos> gunAisle=new HashSet<>();
    final List<MastSpec> masts=new ArrayList<>();
    final int length,width,type,mid,turn,rigClass;
    final String name;
    int wood,iron,cloth;
    final Armada.Plan plan;
    int depth=4, height=18, reach, spanX, spanZ;
    void put(int x,int y,int z,Block b){cells.put(new BlockPos(x,y,z),b.defaultBlockState());}
    void mast(int z,int top,int sail,int w){
        for(int y=0;y<=top+1;y++)put(0,y,z,SPRUCE_LOG);
        put(0,0,z,STRIPPED_DARK_OAK_LOG);
        for(int y=1;y<top;y++)ratline(0,y,z+1,Direction.SOUTH);
        for(int dx=-1;dx<=1;dx++)for(int dz=0;dz<=1;dz++)
            if(dx!=0)put(dx,top-1,z+dz,DARK_OAK_SLAB);
        // The yardarm and ratline stay in place when the sails furl.
        for(int x=-Math.min(w,3);x<=Math.min(w,3);x++)if(x!=0)put(x,top-2,z,STRIPPED_SPRUCE_LOG);
        if(sail==4)return;
        int colA=new int[]{0xfff2eee4,0xffb83228,0xff2b5797,0xffd67d2c}[sail];
        int colB=sail==0?0xff2e8b8b:0xfff4efe4;
        masts.add(new MastSpec(0,4,z,w,Math.max(4,top-4),sail==3?0:1,colA,colB));
    }
    // Private military tender. Not selectable as a player blueprint.
    Slipway(int facing,IslandLayout.HarborStyle nation){
        type=0;turn=Math.floorMod(facing,4);plan=null;rigClass=0;
        name="浅吃水运兵艇";length=15;width=7;mid=7;reach=3;depth=2;height=6;
        Block trim=switch(nation){
            case SAKURA,CORSAIR -> RED_WOOL;
            case NORTHERN,LAGOON -> BLUE_WOOL;
            case SOUTHERN,SAFFRON -> YELLOW_WOOL;
            case FOUNDRY -> BLACK_WOOL;
            default -> GREEN_WOOL;
        };
        for(int z=-7;z<=7;z++){
            int w=Math.abs(z)==7?1:Math.abs(z)==6?2:3;
            for(int x=-w;x<=w;x++){
                put(x,-1,z,Math.abs(x)==w?DARK_OAK_PLANKS:SPRUCE_PLANKS);
                if(Math.abs(x)<w)put(x,-2,z,x==0?Rig.KEEL.get():DARK_OAK_PLANKS);
                if(z>=-5 && Math.abs(x)==w)put(x,0,z,z%3==0?trim:STRIPPED_DARK_OAK_LOG);
            }
        }
        for(int side:new int[]{-1,1}){
            put(side*2,0,4,Rig.BERTH.get());put(side*2,0,5,Rig.BERTH.get());
            put(side,0,6,BARREL);put(side,1,6,LANTERN);
            for(int z=-4;z<=2;z+=3)put(side*2,0,z,SPRUCE_SLAB);
        }
        put(0,0,4,Rig.HELM.get());put(0,0,7,Rig.CAPSTAN.get());
        for(int y=0;y<=5;y++)put(0,y,6,SPRUCE_FENCE);
        for(int x=1;x<=3;x++)put(x,5,6,trim);
        put(1,4,6,WHITE_WOOL);put(2,4,6,trim);
        applyRotation();
    }
    Slipway(int type,int bow,int sail,int cabin,int battery,int sections){
        this(type,bow,sail,cabin,battery,sections,0);
    }
    Slipway(int type,int bow,int sail,int cabin,int battery,int sections,int turn){
        this.type=type;
        this.turn=Math.floorMod(turn,4);
        plan=Armada.plan(type);
        rigClass=type==ShipBlueprints.STARCREST_TYPE?1:Wind.rigClass(plan==null?null:plan.style(),type,sail);
        if(plan!=null){
            length=plan.length();width=plan.beam();mid=length/2;name=plan.name();
            new Armada(this,battery).build();
            reach=width/2;
            for(var q:cells.keySet()){
                height=Math.max(height,q.getY());
                reach=Math.max(reach,Math.abs(q.getX()));
                depth=Math.max(depth,-q.getY());
            }
            clearGunnerAisles();
            applyRotation();
            price();
            return;
        }
        reach=BEAM[type]/2+1;
        length=LENGTH[type]+sections*4;width=BEAM[type];mid=length/2;name=NAMES[type];
        int r=width/2;
        Block plank=type==4?DARK_OAK_PLANKS:type==3?ACACIA_PLANKS:SPRUCE_PLANKS;
        Block trim=type==4?POLISHED_BLACKSTONE:STRIPPED_DARK_OAK_LOG;
        for(int z=-mid;z<=mid;z++){
            int front=z+mid,rear=mid-z;
            int w=Math.max(1,Math.min(r,Math.min(1+front*(bow==2?2:1)/2,r-Math.max(0,2-rear))));
            int prevW=z>-mid?Math.max(1,Math.min(r,Math.min(1+(front-1)*(bow==2?2:1)/2,r-Math.max(0,2-(rear+1))))):0;
            int nextW=z<mid?Math.max(1,Math.min(r,Math.min(1+(front+1)*(bow==2?2:1)/2,r-Math.max(0,2-(rear-1))))):0;
            int wallInner=Math.min(w,Math.min(prevW,nextW));
            for(int x=-w;x<=w;x++){
                int abs=Math.abs(x);
                boolean edge=abs==w;
                put(x,-1,z,edge?trim:OAK_PLANKS);
                if(!edge)put(x,-2,z,x==0?Rig.KEEL.get():plank);
                if(abs>=wallInner || front==0 || rear==0)put(x,0,z,plank);
                if((edge && front<2 || rear==0) && type>=2)put(x,1,z,SPRUCE_FENCE);
            }
            // Curved bow/stern sheer molding & rubbing-wale accents along hull transitions
            if(type>=2 && front>=1 && front<=3 && w<r){
                for(int side:new int[]{-1,1}){
                    cells.put(new BlockPos(side*w,1,z),SPRUCE_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING,side>0?Direction.WEST:Direction.EAST)
                        .setValue(StairBlock.HALF,net.minecraft.world.level.block.state.properties.Half.BOTTOM));
                }
            }
        }
        if(bow==1)for(int z=-mid;z<=-mid+2;z++){put(0,-1,z,IRON_BLOCK);put(0,0,z,CUT_COPPER);}
        if(bow==2 && type>0)for(int x=-1;x<=1;x++)put(x,0,-mid+1,plank);
        if(type>0){
            put(0,0,-mid+2,Rig.CAPSTAN.get());
            if(type>=2){
                // Curved stepped bowsprit & foredeck fittings (bell + coiled rope)
                put(0,1,-mid+1,STRIPPED_SPRUCE_LOG);
                cells.put(new BlockPos(0,2,-mid),SPRUCE_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING,Direction.SOUTH));
                put(0,1,-mid+3,Rig.BELL.get());
                cells.put(new BlockPos(1,0,-mid+2),Rig.COIL.get().defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING,Direction.NORTH));
            }
            int high=8+width/2;
            mast(-mid/2+1,high,sail,r+1);
            if(type>=3)mast(mid/3,high+2,sail,r+1);
            int guns=Math.min(mid-4,battery==1?0:PAIRS[type]+(battery==2?1:0));
            for(int side:new int[]{-1,1}){
                for(int i=0;i<guns;i++){
                    int z=2*i-guns+1;
                    cells.put(new BlockPos(side*r,0,z),Rig.GUN.get().defaultBlockState()
                        .setValue(HorizontalDirectionalBlock.FACING,side==1?Direction.EAST:Direction.WEST));
                }
                put(side*(r-1),0,mid-3,side<0?Rig.LOCKER.get():Rig.PATCH.get());
                put(side*(r-1),0,mid-2,side<0?BARREL:Rig.BERTH.get());
                if(type>1){put(side*(r-1),0,mid-4,Rig.BERTH.get());}
                if(type>=4)put(side*(r-1),0,mid-5,Rig.BERTH.get());
            }
            if(type>=3){
                // Cargo hatch & loading winch midships
                for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++)
                    if(dx!=0||dz!=0)put(dx,-1,dz,OAK_TRAPDOOR);
                cells.put(new BlockPos(-2,0,0),Rig.WINCH.get().defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING,Direction.EAST));
            }
            if(type>=5){
                // Stowed ship's tender on frigate deck
                cells.put(new BlockPos(2,0,-1),Rig.DINGHY.get().defaultBlockState()
                    .setValue(HorizontalDirectionalBlock.FACING,Direction.NORTH));
            }
            if(type>=2){
                for(int side:new int[]{-1,1}){
                    for(int z=-mid+2*r-2;z<=mid-2;z++){
                        int x=r*side;
                        var rail=cells.get(new BlockPos(x,0,z));
                        if(rail==null||rail.is(Rig.GUN.get()))continue;
                        put(x,0,z,(z+mid)%5==0?CUT_COPPER:plank);
                        if(Math.abs(z)>guns+1)put(x,1,z,SPRUCE_FENCE);
                        else if(z%2==0)put(x,1,z,DARK_OAK_SLAB);
                    }
                    int sx=(r-1)*side;
                    put(sx,0,mid-1,trim);put(sx,1,mid-1,trim);put(sx,2,mid-1,LANTERN);
                }
                for(int z=0;z<4;z++)put(0,1,-mid+z,DARK_OAK_SLAB);
                put(0,0,-mid,trim);
                put(0,1,-mid,CUT_COPPER);
            }
            if(cabin==1)for(int x=-r+2;x<=r-2;x++)put(x,0,mid-1,BARREL);
            if(cabin==2){
                for(int z=mid-4;z<mid;z++)for(int x=1-r;x<r;x++){
                    if(Math.abs(x)==r-1 || z==mid-1){
                        if(z==mid-1)put(x,0,z,plank);
                        put(x,1,z,Math.abs(x)==r-1&&z!=mid-2?trim:GLASS);
                        put(x,2,z,plank);
                    }
                    put(x,3,z,SPRUCE_SLAB);
                }
                put(0,0,mid-2,CARTOGRAPHY_TABLE);
                cells.put(new BlockPos(0,2,mid-3),LANTERN.defaultBlockState().setValue(LanternBlock.HANGING,true));
                if(r>=5){
                    for(int x=2-r;x<=r-2;x++)for(int z=mid-3;z<=mid-2;z++)
                        if(!cells.containsKey(new BlockPos(x,0,z)))put(x,0,z,RED_CARPET);
                    put(r-2,0,mid-3,LECTERN);
                    put(2-r,0,mid-3,BARREL);
                    put(2-r,1,mid-3,POTTED_FERN);
                }
                for(int x=1-r;x<r;x++){
                    put(x,3,mid-1,trim);
                    put(x,4,mid-1,SPRUCE_FENCE);
                }
                for(int side:new int[]{-1,1}){
                    put(side*(r-1),5,mid-1,LANTERN);
                    for(int z=mid-4;z<mid-1;z++)put(side*(r-1),3,z,trim);
                    for(int z=mid-4;z<=mid-1;z++)put(side*r,2,z,CUT_COPPER);
                    put(side*(r-2),0,mid-2,BOOKSHELF);
                    put(side*(r-2),1,mid-2,side<0?POTTED_ORANGE_TULIP:LANTERN);
                }
            }
            if(type>=2){
                for(int side:new int[]{-1,1}){
                    for(int z=-mid+2*r-1;z<mid-3;z+=5)put(side*r,-1,z,STRIPPED_SPRUCE_LOG);
                    if(type>=3){
                        put(side*2,0,-mid/2+1,BARREL);put(side*2,1,-mid/2+1,LANTERN);
                        put(side*2,0,mid/3,BARREL);
                    }
                }
            }
            put(0,0,mid-6,Rig.HELM.get());
            put(0,0,mid-1,BARREL);
        }else {put(0,0,2,Rig.HELM.get());put(0,0,-2,BARREL);}
        finishStructure();
        furnishGeneric(r,cabin,sail);
        clearGunnerAisles();
        for(int sign:new int[]{-1,1})for(int offset=0;offset<=mid/2;offset++){
            int aft=mid/5+offset,fore=mid/5-offset;
            if(boardingLadder(sign,r,r,aft,type==0?-1:-2,0,0,trim)
                || offset>0 && boardingLadder(sign,r,r,fore,type==0?-1:-2,0,0,trim))break;
        }
        applyRotation();
        price();
    }
    private void ratline(int x,int y,int z,Direction facing){
        cells.put(new BlockPos(x,y,z),Rig.NET.get().defaultBlockState().setValue(HorizontalDirectionalBlock.FACING,facing));
    }
    boolean boardingLadder(int sign,int outer,int deckEdge,int z,int bottom,int deck,int top,Block backing){
        Direction facing=sign<0?Direction.WEST:Direction.EAST;
        int ladder=sign*(outer+1);
        for(var entry:cells.entrySet()){
            var pos=entry.getKey();
            if(pos.getZ()==z && pos.getX()*sign>0 && entry.getValue().is(Rig.GUN.get()))return false;
        }
        var fill=new ArrayList<BlockPos>();
        for(int y=bottom;y<=deck;y++){
            var rung=new BlockPos(ladder,y,z);
            var molding=cells.get(rung);
            if(clearance.contains(rung) || molding!=null && !(molding.getBlock() instanceof SlabBlock))return false;
            int x=outer;
            while(x>0 && vacant(new BlockPos(sign*x,y,z)))x--;
            var support=new BlockPos(sign*x,y,z);
            var state=cells.get(support);
            if(state==null || !state.isFaceSturdy(EmptyBlockGetter.INSTANCE,support,facing))return false;
            for(int edge=x+1;edge<=outer;edge++)fill.add(new BlockPos(sign*edge,y,z));
        }
        if(top>deck && !vacant(new BlockPos(ladder,top,z)))return false;
        var gap=new ArrayList<BlockPos>();
        for(int x=deckEdge;x<=outer+1;x++){
            if(top>deck && x<=outer){
                var rail=new BlockPos(sign*x,deck+1,z);
                var state=cells.get(rail);
                if(state!=null && x==outer && top>deck){
                    if(!state.isFaceSturdy(EmptyBlockGetter.INSTANCE,rail,facing) && !isBoardingRail(state))return false;
                }else if(state!=null){
                    if(!isBoardingRail(state) && (plan==null || x!=deckEdge || !state.isFaceSturdy(EmptyBlockGetter.INSTANCE,rail,facing)))return false;
                    gap.add(rail);
                }
            }
            for(int y=top+1;y<=top+2;y++){
                var pos=new BlockPos(sign*x,y,z);
                var state=cells.get(pos);
                if(state==null)continue;
                if(x>outer || y!=top+1 || !isBoardingRail(state))return false;
                gap.add(pos);
            }
        }
        for(var pos:fill)cells.put(pos,backing.defaultBlockState());
        for(var pos:gap)cells.remove(pos);
        if(top>deck){
            var rail=new BlockPos(sign*outer,top,z);
            var state=cells.get(rail);
            if(state==null || !state.isFaceSturdy(EmptyBlockGetter.INSTANCE,rail,facing))
                cells.put(rail,backing.defaultBlockState());
        }
        for(int y=bottom;y<=top;y++)ratline(ladder,y,z,facing);
        return true;
    }
    private static boolean isBoardingRail(BlockState state){
        return state.getBlock() instanceof SlabBlock || state.getBlock() instanceof FenceBlock
            || state.is(WAXED_CUT_COPPER) || state.is(Rig.SHIELD.get());
    }
    void reserveLanding(int x,int y,int z){
        for(int h=1;h<=3;h++)clearance.add(new BlockPos(x,y+h,z));
    }
    private static boolean isRemovableGunClutter(BlockState s){
        if(s==null)return false;
        Block b=s.getBlock();
        return b==BARREL || b==CHEST || b==HAY_BLOCK || b==AMETHYST_BLOCK
            || b==Rig.CHEST.get() || b==Rig.COIL.get() || b==Rig.RACK.get() || b==Rig.DINGHY.get()
            || b==Rig.BLOCK.get() || b==Rig.BELL.get() || b==Rig.STANDARD.get() || b==Rig.VENT.get()
            || b==Rig.DRUM.get() || b==Rig.CHART.get() || b==Rig.COMPASS.get()
            || b==BOOKSHELF || b==CRAFTING_TABLE || b==CARTOGRAPHY_TABLE || b==ANVIL
            || b==SMITHING_TABLE || b==GRINDSTONE || b==SMOKER || b==CAULDRON || b==LECTERN
            || b==OAK_FENCE || b==SPRUCE_PRESSURE_PLATE || b==POTTED_FERN || b==POTTED_BLUE_ORCHID || b==POTTED_ORANGE_TULIP
            || b==LANTERN || b==SOUL_LANTERN || s.is(BlockTags.WOOL_CARPETS);
    }
    private static boolean isRelocatableGunFitting(BlockState s){
        return s!=null && (s.is(Rig.LOCKER.get()) || s.is(Rig.PATCH.get()) || s.is(Rig.BERTH.get()));
    }
    private boolean relocateFitting(BlockPos oldPos,BlockState state){
        int y=oldPos.getY();
        BlockPos best=null;
        double bestDist=Double.POSITIVE_INFINITY;
        for(int dz=-18;dz<=18;dz++)for(int dx=-8;dx<=8;dx++){
            var cand=new BlockPos(oldPos.getX()+dx,y,oldPos.getZ()+dz);
            if(cand.equals(oldPos) || gunAisle.contains(cand) || clearance.contains(cand) || cells.containsKey(cand))continue;
            if(!solidFloor(cand.below()))continue;
            double d=cand.distSqr(oldPos);
            if(d<bestDist){bestDist=d;best=cand;}
        }
        if(best==null)return false;
        cells.remove(oldPos);
        cells.put(best,state);
        return true;
    }
    private void clearGunnerAisles(){
        gunAisle.clear();
        var gunList=new ArrayList<Map.Entry<BlockPos,BlockState>>();
        for(var entry:cells.entrySet()){
            var q=entry.getKey();var state=entry.getValue();
            if(state.is(Rig.GUN.get())){
                Direction in=state.getValue(HorizontalDirectionalBlock.FACING).getOpposite();
                var gunner=q.relative(in);
                var exit=gunner.relative(in);
                gunAisle.add(gunner);gunAisle.add(gunner.above());
                gunAisle.add(exit);gunAisle.add(exit.above());
                gunList.add(entry);
            }
        }
        for(var pos:new ArrayList<>(gunAisle)){
            var st=cells.get(pos);
            if(st==null)continue;
            if(isRemovableGunClutter(st)){
                cells.remove(pos);
                var above=cells.get(pos.above());
                if(above!=null && isRemovableGunClutter(above))cells.remove(pos.above());
            }else if(isRelocatableGunFitting(st)){
                relocateFitting(pos,st);
            }
        }
        // If direct inboard exit is blocked by a permanent structural mast/bulkhead/stair, keep lateral deck steps clear too!
        for(var ge:gunList){
            var q=ge.getKey();
            Direction in=ge.getValue().getValue(HorizontalDirectionalBlock.FACING).getOpposite();
            var gunner=q.relative(in);
            var exit=gunner.relative(in);
            if(cells.containsKey(exit) || !solidFloor(exit.below())){
                for(var sideDir:new Direction[]{in.getClockWise(),in.getCounterClockWise()}){
                    var lat=gunner.relative(sideDir);
                    gunAisle.add(lat);gunAisle.add(lat.above());
                    var st=cells.get(lat);
                    if(isRemovableGunClutter(st)){
                        cells.remove(lat);
                        var above=cells.get(lat.above());
                        if(above!=null && isRemovableGunClutter(above))cells.remove(lat.above());
                    }else if(isRelocatableGunFitting(st)){
                        relocateFitting(lat,st);
                    }
                }
            }
        }
    }
    void finishStructure(){
        BlockPos helm=null;
        for(var entry:cells.entrySet()){
            var q=entry.getKey();var state=entry.getValue();
            if(state.is(SPRUCE_STAIRS)){
                clearance.add(q.above());
                clearance.add(q.above(2));
            }else if(state.is(Rig.GUN.get())){
                clearance.add(q.relative(state.getValue(HorizontalDirectionalBlock.FACING)));
            }else if(state.is(Rig.HELM.get()))helm=q;
        }
        cells.keySet().removeAll(clearance);
        clearGunnerAisles();
        // Keep the hull component, including only trim that meets it face to face.
        var connected=new it.unimi.dsi.fastutil.longs.LongOpenHashSet(cells.size());
        var probe=new BlockPos.MutableBlockPos();
        var directions=Direction.values();
        var queue=new ArrayDeque<BlockPos>();
        connected.add(helm.asLong());queue.add(helm);
        while(!queue.isEmpty()){
            var q=queue.removeFirst();
            for(var dir:directions){
                probe.setWithOffset(q,dir);
                if(cells.containsKey(probe) && connected.add(probe.asLong()))queue.addLast(probe.immutable());
            }
        }
        cells.keySet().removeIf(p->!connected.contains(p.asLong()));
    }
    private boolean vacant(BlockPos q){
        return !cells.containsKey(q) && !clearance.contains(q);
    }
    private boolean solidFloor(BlockPos q){
        var floor=cells.get(q);
        return floor!=null && floor.isSolidRender(EmptyBlockGetter.INSTANCE,q);
    }
    boolean bed(int x,int y,int z,Direction facing,Block bedBlock){
        var foot=new BlockPos(x,y,z);
        var head=foot.relative(facing);
        if(!vacant(foot) || !vacant(head) || gunAisle.contains(foot) || gunAisle.contains(head)
            || !solidFloor(foot.below()) || !solidFloor(head.below()))return false;
        var state=bedBlock.defaultBlockState().setValue(BedBlock.FACING,facing);
        cells.put(foot,state.setValue(BedBlock.PART,BedPart.FOOT));
        cells.put(head,state.setValue(BedBlock.PART,BedPart.HEAD));
        return true;
    }
    private boolean lanternSupport(BlockPos q,Direction side){
        var state=cells.get(q);
        return state!=null && state.isFaceSturdy(EmptyBlockGetter.INSTANCE,q,side,SupportType.CENTER);
    }
    boolean lantern(int x,int y,int z,Block block,boolean hanging){
        var q=new BlockPos(x,y,z);
        var support=hanging?q.above():q.below();
        if(!vacant(q) || gunAisle.contains(q) || !lanternSupport(support,hanging?Direction.DOWN:Direction.UP))return false;
        cells.put(q,block.defaultBlockState().setValue(LanternBlock.HANGING,hanging));
        return true;
    }
    void lightRun(int x,int floor,int ceiling,int start,int end,Block lamp){
        for(int z=start;z<=end;z+=5){
            for(int dz:new int[]{0,1,-1,2,-2}){
                int spot=z+dz;
                if(spot<start || spot>end)continue;
                if(lantern(x,ceiling-1,spot,lamp,true) || lantern(x,floor+1,spot,lamp,false))break;
            }
        }
    }
    boolean store(int x,int y,int z,Block block){
        var q=new BlockPos(x,y,z);
        if(!vacant(q) || gunAisle.contains(q) || !solidFloor(q.below()))return false;
        if(block==CHEST){
            for(var dir:Direction.Plane.HORIZONTAL){
                var neighbor=cells.get(q.relative(dir));
                if(neighbor!=null && neighbor.is(CHEST))return false;
            }
            cells.put(q,CHEST.defaultBlockState().setValue(ChestBlock.TYPE,ChestType.SINGLE));
        }else cells.put(q,block.defaultBlockState());
        return true;
    }
    private void furnishGeneric(int r,int cabin,int sail){
        int aft=type==0?mid-1:mid-2;
        int forward=type==0?1:-mid+4;
        long berths=cells.values().stream().filter(state->state.is(Rig.BERTH.get())).count();
        for(int z=aft;z>=forward && berths<4;z--)
            for(int sign:new int[]{-1,1})if(berths<4 && store(sign*Math.max(1,r-1),0,z,Rig.BERTH.get()))berths++;
        if(type==0)return;

        Block bedding=switch(sail){
            case 1->RED_BED;case 2->BLUE_BED;case 3->ORANGE_BED;default->WHITE_BED;
        };
        int beds=switch(type){case 2->2;case 3->2;case 4->4;case 5->4;default->0;};
        for(int z=aft;z>=forward && beds>0;z--)
            for(int sign:new int[]{-1,1}){
                if(beds>0 && bed(sign*(r-2),0,z,Direction.NORTH,bedding))beds--;
            }
        for(int sign:new int[]{-1,1}){
            int x=sign*(r-1);
            lightRun(x,-1,cabin==2?3:0,forward,aft,LANTERN);
            for(int z=forward;z<=aft;z+=4)
                store(x,0,z,BARREL);
            for(int z=forward+2;z<=aft;z+=5){
                if(store(x,0,z,BARREL))lantern(x,1,z,LANTERN,false);
                else if(store(sign*Math.max(1,r-2),0,z,BARREL))lantern(sign*Math.max(1,r-2),1,z,LANTERN,false);
            }
        }
        if(cabin==2)lightRun(0,-1,3,mid-4,mid-2,LANTERN);
    }
    private static BlockPos rotPos(BlockPos q,int t){
        return switch(t){
            case 1->new BlockPos(-q.getZ(),q.getY(),q.getX());
            case 2->new BlockPos(-q.getX(),q.getY(),-q.getZ());
            case 3->new BlockPos(q.getZ(),q.getY(),-q.getX());
            default->q;
        };
    }
    private static Rotation rotEnum(int t){
        return switch(t){case 1->Rotation.CLOCKWISE_90;case 2->Rotation.CLOCKWISE_180;case 3->Rotation.COUNTERCLOCKWISE_90;default->Rotation.NONE;};
    }
    private void applyRotation(){
        spanX=turn%2==0?Math.max(width/2+2,reach):mid+1;
        spanZ=turn%2==0?mid+1:Math.max(width/2+2,reach);
        if(type==ShipBlueprints.STARCREST_TYPE){
            if(turn%2==0)spanZ=mid+5;
            else spanX=mid+5;
        }
        if(turn==0)return;
        var rot=rotEnum(turn);
        var next=new LinkedHashMap<BlockPos,BlockState>(cells.size());
        for(var e:cells.entrySet())next.put(rotPos(e.getKey(),turn),e.getValue().rotate(rot));
        cells.clear();cells.putAll(next);
        if(!gunAisle.isEmpty()){
            var rotAisle=new HashSet<BlockPos>(gunAisle.size());
            for(var p:gunAisle)rotAisle.add(rotPos(p,turn));
            gunAisle.clear();gunAisle.addAll(rotAisle);
        }
        // MastSpec coordinates stay in bow-forward local frame because SailRenderer transforms by ship.yaw()!
    }
    int sailArea(){
        int area=0;
        for(var m:masts)area+=m.w()*m.h();
        return area;
    }
    private void price(){
        wood=5+cells.size()/5;iron=1;cloth=0;
        for(var state:cells.values()){
            if(state.is(Rig.GUN.get()))iron+=3;
            if(state.is(IRON_BLOCK))iron+=plan!=null?1:9;
            if(state.is(BlockTags.WOOL))cloth++;
        }
        cloth+=sailArea()/3;
        cloth=(cloth+5)/6;
        // Large hulls consume sawn timber. A single order must fit in a survival inventory.
        if(plan!=null){wood=(cells.size()+9)/10;iron+=width;cloth=Math.min(180,(cloth+1)/2);}
    }
    static Slipway read(String[] a,int i){
        int[] v=new int[6];int[] max={ShipBlueprints.STARCREST_TYPE,2,4,2,2,2};
        for(int k=0;k<6;k++){v[k]=Integer.parseInt(a[i+k]);if(v[k]<0 || v[k]>max[k])throw new NumberFormatException();}
        int turn=a.length>i+6?Math.floorMod(Integer.parseInt(a[i+6]),4):0;
        return new Slipway(v[0],v[1],v[2],v[3],v[4],v[5],turn);
    }
    static boolean openWater(BlockState state){
        return state.is(WATER)||state.is(KELP)||state.is(KELP_PLANT)||state.is(SEAGRASS)||state.is(TALL_SEAGRASS);
    }
    String issue(net.minecraft.world.level.Level l,BlockPos o){
        for(int x=-spanX;x<=spanX;x++)for(int z=-spanZ;z<=spanZ;z++){
            var a=o.offset(x,-2,z);
            if(!l.hasChunkAt(a) || !l.getWorldBorder().isWithinBounds(a))return "区域未加载";
            for(int y=0;y<depth;y++)if(!openWater(l.getBlockState(a.below(y))))return "需要至少 "+depth+" 格深的开阔海面";
            for(int y=1;y<=2;y++)if(!l.isEmptyBlock(a.above(y)))return "船坞被占用";
        }
        for(var q:cells.keySet())if(q.getY()>0 && !l.isEmptyBlock(o.offset(q)))return "桅杆上方有障碍";
        return "";
    }
    static boolean material(ServerPlayer p,int need,java.util.function.Predicate<ItemStack> check,boolean take){
        for(var i:p.getInventory().items)if(check.test(i)){
            int n=Math.min(need,i.getCount());if(take)i.shrink(n);need-=n;if(need==0)return true;
        }
        return need==0;
    }
    boolean materials(ServerPlayer p,boolean take){
        return material(p,wood,s->s.is(ItemTags.LOGS),take) && material(p,iron,s->s.is(Items.IRON_INGOT),take)
            && material(p,cloth,s->s.is(ItemTags.WOOL),take);
    }
    /** 2.3.0 Equips merchant ships (kind==2) with unmistakable midship cargo crates, barrels, lanterns & guild/Astral banners! */
    private void decorateMerchantDeck(){
        boolean astral=plan!=null && plan.style()==IslandLayout.HarborStyle.ASTRAL;
        var floorSpots=new ArrayList<BlockPos>();
        for(var e:cells.entrySet()){
            var pos=e.getKey();
            if(pos.getY()==0 && e.getValue().isSolidRender(EmptyBlockGetter.INSTANCE,pos)
                && !cells.containsKey(pos.above()) && !cells.containsKey(pos.above(2))){
                floorSpots.add(pos.above());
            }
        }
        int crates=0,banners=0,lanterns=0;
        for(var spot:floorSpots){
            if(gunAisle.contains(spot))continue;
            int ax=Math.abs(spot.getX()),az=Math.abs(spot.getZ());
            if(ax>=2 && ax<=Math.max(2,width/2-1) && az<=Math.max(3,length/4) && crates<8 && ((spot.getX()+spot.getZ())&1)==0){
                Block b=astral?(crates%2==0?AMETHYST_BLOCK:BARREL):(crates%2==0?BARREL:HAY_BLOCK);
                cells.put(spot,b.defaultBlockState());
                crates++;
            }else if(ax==0 && az>=Math.max(4,length/3) && banners<2){
                cells.put(spot,(astral?PURPLE_BANNER:YELLOW_BANNER).defaultBlockState());
                banners++;
            }else if(ax>=Math.max(2,width/2-1) && az%5==0 && lanterns<4){
                cells.put(spot,(astral?SEA_LANTERN:LANTERN).defaultBlockState());
                lanterns++;
            }
        }
    }

    Keel build(ServerLevel l,ServerPlayer p,BlockPos o,int kind,boolean assemble){
        return build(l,p,o,kind,assemble,false,false);
    }
    Keel buildWithDockOption(ServerLevel l,ServerPlayer p,BlockPos o,int kind,boolean assemble,boolean preferSilver){
        return build(l,p,o,kind,assemble,false,preferSilver);
    }

    /** Main quest reward. Call after unlocking the blueprint and marking Campaign dirty. */
    static Keel launchStarcrest(ServerPlayer p,BlockPos origin,int turn){
        var l=p.serverLevel();
        var data=Campaign.get(l);
        var hero=data.hero(p.getUUID());
        if(hero.getBoolean("starcrestRewardLaunched"))return null;
        var ship=new Slipway(ShipBlueprints.STARCREST_TYPE,0,0,0,0,0,turn).build(l,p,origin,0,true,true,false);
        if(ship!=null){
            hero.putBoolean("starcrestRewardLaunched",true);
            data.setDirty();
        }
        return ship;
    }

    private Keel build(ServerLevel l,ServerPlayer p,BlockPos o,int kind,boolean assemble,boolean questReward,boolean preferSilver){
        boolean legendary=type==ShipBlueprints.STARCREST_TYPE;
        if(legendary && (p==null || p.isSpectator() || kind!=0 || !ShipBlueprints.unlocked(p,type))){
            if(p!=null)msg(p,"北辰号图纸须通过主线终章解锁。");
            return null;
        }
        if(legendary && !assemble){
            msg(p,"北辰号须在船坞直接下水。");
            return null;
        }
        if(p!=null && !p.isCreative() && !Admiralty.hasFleetRoom(l,p))return null;
        if(p!=null && !legendary && !ShipBlueprints.unlocked(p,type)){
            msg(p,"需要舰船图纸。可通过击沉敌舰、入籍后向领主兑换，或在黑湾与自由港商铺购买。");
            return null;
        }
        String error=issue(l,o);
        if(!error.isEmpty()){if(p!=null)msg(p,error);return null;}
        error=berthConflict(l,o,p!=null);
        if(!error.isEmpty()){if(p!=null)msg(p,error);return null;}
        if(p!=null){
            for(var q:cells.keySet())if(!l.mayInteract(p,o.offset(q))){msg(p,"地块受保护。");return null;}
            if(!questReward && !p.isCreative()){
                if(preferSilver){
                    if(!CorpGuilds.purchaseDockBuild(l,p,this))return null;
                }else if(materials(p,false)){
                    materials(p,true);
                }else{
                    var q=CorpGuilds.quoteShip(l,p,this);
                    if(q.hasStock() && Campaign.get(l).hero(p.getUUID()).getInt("silver")>=q.silverCost()){
                        if(!CorpGuilds.purchaseDockBuild(l,p,this))return null;
                    }else{
                        String extra=q.hasStock()
                            ? ("，或备足 "+q.silverCost()+" 银按【"+q.portName()+"】码头价现造")
                            : ("；且【"+q.portName()+"】"+q.shortageReason()+"，只能自带材料！");
                        msg(p,"需要原木 "+wood+"、铁锭 "+iron+"、羊毛 "+cloth+extra);
                        return null;
                    }
                }
            }
        }
        var set=new ArrayList<BlockPos>();BlockPos helm=null;BlockPos helmLocal=BlockPos.ZERO;
        if(kind==2)decorateMerchantDeck();
        for(var entry:cells.entrySet()){
            var q=o.offset(entry.getKey());set.add(q);
            if(entry.getValue().is(Rig.HELM.get())){helm=q;helmLocal=entry.getKey();}
            l.setBlock(q,entry.getValue(),2|16);
        }
        if(!assemble){
            if(p!=null)msg(p,"船体已放置，可逐格修改。空手右键黄铜船舵检查下水。");
            return null;
        }
        String label=plan!=null&&kind>0?(kind==1?"黑湾 · "+name:kind==2?plan.nation()+"商船 · "+name:plan.nation()+"水师 · "+name)
            :(kind==1?"海盗快船":kind==2?"自由港商船":kind==3?"巡防舰":name);
        var ship=Keel.launch(l,p,helm,set,kind,label,turn,legendary?4:0);
        if(ship==null)return null;
        for(int x=-spanX;x<=spanX;x++)for(int z=-spanZ;z<=spanZ;z++)
            for(int y=IslandLayout.SEA_LEVEL+1-depth;y<=IslandLayout.SEA_LEVEL;y++){
                var q=o.offset(x,y-o.getY(),z);
                if(l.getBlockState(q).isAir())l.setBlock(q,WATER.defaultBlockState(),2|16);
            }
        ship.tag.putInt("rigClass",rigClass);
        ship.tag.putInt("sails",Math.max(ship.tag.getInt("sails"),sailArea()));
        // Store dynamic masts in bow-forward coordinates relative to helm
        BlockPos unrotHelm=rotPos(helmLocal,Math.floorMod(4-turn,4));
        var mastList=new ListTag();
        for(var m:masts){
            var mt=new CompoundTag();
            mt.putFloat("x",m.x()-unrotHelm.getX());
            mt.putFloat("y",m.y()-unrotHelm.getY());
            mt.putFloat("z",m.z()-unrotHelm.getZ());
            mt.putFloat("w",m.w());mt.putFloat("h",m.h());
            mt.putInt("shape",m.shape());mt.putInt("colA",m.colA());mt.putInt("colB",m.colB());
            mastList.add(mt);
        }
        ship.tag.put("masts",mastList);
        if(plan!=null){
            ship.tag.putInt("designType",type);
            if(!legendary)ship.tag.putString("nation",plan.style().getSerializedName());
            ship.tag.putBoolean("flagship",plan.flagship());
            if(plan.style()==IslandLayout.HarborStyle.ASTRAL){
                ship.tag.putBoolean("astralShip",true);
                ship.tag.putLong("astralShieldAt",l.getGameTime()+500);
            }
        }
        if(legendary){
            ship.tag.putBoolean("legendaryShip",true);
            ship.tag.putString("name",name);
            ship.body.setName(name);
            int hp=(int)Math.round(ship.tag.getInt("max")*1.30);
            ship.tag.putInt("max",hp);
            ship.tag.putInt("hp",hp);
        }
        if(legendary){
            Exchange.get(l).pushNews(l,"下水",p.getScoreboardName()+"的传奇战舰「"+name+"」已下水。",
                -1,0,-1,0,true,p.getUUID());
        }else if(p!=null)Exchange.onShipLaunched(l,p,this,ship);
        return ship;
    }

    /** Applies pirate refit styling (tattered black/crimson sails + dark repair patches) to any captured foreign or generic hull! */
    Slipway applyPirateRefit(long seed){
        masts.replaceAll(m->new MastSpec(m.x(),m.y(),m.z(),m.w(),m.h(),m.shape(),0xff121015,0xff8c1b1b));
        cells.replaceAll((pos,st)->{
            int h=Math.floorMod(Long.hashCode(SeaTerrain.mix(seed,pos.getX()+31*pos.getY(),pos.getZ())),16);
            Block dye=null;
            if(st.is(BlockTags.WOOL))dye=h<3?RED_WOOL:BLACK_WOOL;
            else if(st.is(BlockTags.WOOL_CARPETS))dye=h<3?RED_CARPET:BLACK_CARPET;
            else if(st.getBlock() instanceof WallBannerBlock)dye=h<4?RED_WALL_BANNER:BLACK_WALL_BANNER;
            else if(st.getBlock() instanceof BannerBlock)dye=h<4?RED_BANNER:BLACK_BANNER;
            else if(st.getBlock() instanceof StainedGlassBlock || st.is(GLASS))dye=h<5?RED_STAINED_GLASS:BLACK_STAINED_GLASS;
            else if(h<14){
                if(st.is(BlockTags.PLANKS) || st.is(BAMBOO_MOSAIC))dye=h<3?POLISHED_BLACKSTONE:DARK_OAK_PLANKS;
                else if(st.is(BlockTags.LOGS))dye=STRIPPED_DARK_OAK_LOG;
                else if(st.is(BlockTags.WOODEN_STAIRS))dye=DARK_OAK_STAIRS;
                else if(st.is(BlockTags.WOODEN_SLABS) || st.is(BAMBOO_MOSAIC_SLAB))dye=DARK_OAK_SLAB;
                else if(st.is(BlockTags.WOODEN_FENCES))dye=DARK_OAK_FENCE;
            }
            return dye==null?st:dye.withPropertiesOf(st);
        });
        return this;
    }

    String berthConflict(ServerLevel l,BlockPos origin,boolean playerBuild){
        var box=AABB.encapsulatingFullBlocks(origin.offset(-spanX,-depth,-spanZ),origin.offset(spanX,height,spanZ));
        double ox=origin.getX()+.5,oz=origin.getZ()+.5;
        double pad=1.5;
        var sableBox=new dev.ryanhcode.sable.companion.math.BoundingBox3d(
            box.minX-pad,box.minY-2,box.minZ-pad,box.maxX+pad,box.maxY+2,box.maxZ+pad);
        for(var sub:dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem.require(l).queryIntersecting(sableBox)){
            if(sub!=null && !sub.isRemoved())return "附近有其他舰船。";
        }
        double selfMaxSpan=Math.max(spanX,spanZ);
        for(var ship:Keel.all(l)){
            var position=ship.position();
            boolean building=ship.tag.getBoolean("underConstruction");
            double shipPad=building?12.0:pad;
            double hl=ship.tag.getInt("length")*0.52,hw=ship.tag.getInt("width")*0.52;
            double ex=Math.abs(ship.forward.x)*hl+Math.abs(ship.right.x)*hw+shipPad;
            double ez=Math.abs(ship.forward.z)*hl+Math.abs(ship.right.z)*hw+shipPad;
            var otherBox=new AABB(position.x-ex,position.y-14,position.z-ez,position.x+ex,position.y+30,position.z+ez);
            if(box.intersects(otherBox))return building?"船坞已有正在建造的舰船。":"附近有其他舰船。";
            double dist=Math.hypot(position.x-ox,position.z-oz);
            if(building && dist<selfMaxSpan+Math.max(hl,hw)+10.0)return "船坞已有正在建造的舰船。";
            if(!playerBuild && dist<Math.min(spanX,spanZ)+hw+2.0)return "附近有其他舰船。";
        }
        boolean occupied=!l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,box,
            e->playerBuild?!(e instanceof net.minecraft.world.entity.animal.WaterAnimal)
                :e instanceof net.minecraft.world.entity.player.Player || e instanceof Folk).isEmpty();
        return occupied?"请移开船坞里的生物或玩家。":"";
    }
}
