package cn.archipelago;

import java.lang.reflect.Proxy;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.registries.GameData;
import static net.minecraft.world.level.block.Blocks.*;

public final class PortCheck {
    static BlockState block(HarborPlan p,BlockPos pos) {
        int x=pos.getX(),y=pos.getY(),z=pos.getZ();
        BlockState state=p.get(x,y,z);
        if(state!=null) return state;
        if(p.ground(x+p.ox,z+p.oz)>=y+65) return GRASS_BLOCK.defaultBlockState();
        return (y<=-2?WATER:AIR).defaultBlockState();
    }

    static void require(boolean ok,String detail) {
        if(!ok) throw new AssertionError(detail);
    }

    static boolean clear(BlockState s) {
        return s.isAir() || s.getBlock() instanceof DoorBlock || s.getBlock() instanceof CarpetBlock;
    }

    static Set<BlockPos> walk(HarborPlan p) {
        Set<BlockPos> seen=new HashSet<>();
        Queue<BlockPos> queue=new ArrayDeque<>();
        queue.add(new BlockPos(0,1,26));
        while(!queue.isEmpty()) {
            var pos=queue.remove();
            if(!seen.add(pos)) continue;
            for(Direction d : Direction.Plane.HORIZONTAL) for(int h=-1;h<=1;h++) {
                BlockPos n=pos.relative(d).above(h);
                if(Math.abs(n.getX())>205 || Math.abs(n.getZ())>205 || n.getY()<1 || n.getY()>5) continue;
                if(seen.contains(n) || !clear(block(p,n)) || !clear(block(p,n.above()))) continue;
                var floor=block(p,n.below());
                if(floor.isSolidRender(net.minecraft.world.level.EmptyBlockGetter.INSTANCE,n.below())
                    || floor.getBlock() instanceof StairBlock) queue.add(n);
            }
        }
        return seen;
    }

    static int validate(HarborPlan p) {
        var reader=(LevelReader)Proxy.newProxyInstance(PortCheck.class.getClassLoader(),
            new Class<?>[]{LevelReader.class},(self,method,args)->switch(method.getName()) {
                case "getBlockState" -> block(p,(BlockPos)args[0]);
                case "getFluidState" -> block(p,(BlockPos)args[0]).getFluidState();
                case "isEmptyBlock" -> block(p,(BlockPos)args[0]).isAir();
                case "isClientSide" -> false;
                default -> throw new IllegalArgumentException(method.getName());
            });
        Set<BlockPos> seen=walk(p);
        var landing=new BlockPos(0,1,26);
        require(block(p,landing).isAir() && block(p,landing.above()).isAir() && (block(p,landing.below()).is(p.deck) || block(p,landing.below()).is(p.beam)),"Landing "+p.style);
        int[] counts=new int[4];
        Set<Block> materials=new HashSet<>();
        Set<BlockPos> positions=new HashSet<>();
        for(int dx=-16;dx<=16;dx++) for(int dz=-16;dz<=16;dz++) {
            int l=p.ox-8+dx*16,b=p.oz-8+dz*16;
            BoundingBox box=new BoundingBox(l,12,b,l+15,142,b+15);
            p.emit(box,(x,y,z,s)->{
                var pos=new BlockPos(x-p.ox,y-65,z-p.oz);
                require(box.isInside(new BlockPos(x,y,z)) && positions.add(pos),"Chunk overlap "+pos);
                materials.add(s.getBlock());
                // Standalone bootstrap has no data-pack dirt tag. These plantings use grass blocks.
                boolean supported = s.is(LILY_PAD) ? block(p,pos.below()).is(WATER) : s.getBlock() instanceof BushBlock
                    ? block(p,pos.below()).is(GRASS_BLOCK) : s.canSurvive(reader,pos);
                if(!supported) {
                    if(counts[3]++<6) System.out.println(p.style+" unsupported "+s+" "+pos);
                }
                if(s.getBlock() instanceof DoorBlock && s.getValue(DoorBlock.HALF)==DoubleBlockHalf.LOWER) {
                    require(block(p,pos.above()).is(s.getBlock()),"Incomplete door "+pos);
                    if(pos.getY()==1) {
                        if(!seen.contains(pos) || !seen.contains(pos.relative(s.getValue(DoorBlock.FACING).getOpposite()))) { counts[3]++; System.out.println("Blocked "+p.style+" "+pos); }
                        counts[0]++;
                    }
                }
                if(s.is(BARREL)) counts[1]++;
                if(s.is(LANTERN)||s.is(SOUL_LANTERN)) counts[2]++;
            });
        }
        if(p.seed==42) Atlas.export(p);
        var city=CapitalMap.of(p.style);
        for(var ship:city.ships) {
            int touches=0;
            for(int i=-4;i<=4;i++) for(int j=-11;j<=11;j++) {
                if(Math.abs(i)+Math.abs(j)>11) continue;
                int bed=p.ground(p.ox+ship.x()+i,p.oz+ship.z()+j);
                if(bed>=62) touches++;
            }
            if(touches>0) { counts[3]++; System.out.println(p.style+" grounded "+ship+" "+touches); }
        }
        long doors=CivicLife.buildingCatalog(p.site,p.seed).stream().filter(l->l.type()!=CivicLife.BuildingType.CORP_HQ && l.type()!=CivicLife.BuildingType.EXCHANGE_HALL).count();
        require(counts[0]>=doors && counts[1]>=40 && counts[2]>=25,"Missing features "+p.style+" "+counts[0]+"/"+doors);
        for(var lot:city.lots) if(lot.hall()) {
            var entrance=new BlockPos(lot.x(),1,lot.z()).relative(lot.front(),3);
            if(!seen.contains(entrance)) { counts[3]++; System.out.println("Warehouse "+p.style+" "+lot); }
        }
        if(!seen.contains(new BlockPos(city.palaceX,4,-70))) { counts[3]++; System.out.println("Palace blocked "+p.style); }
        for(var end:city.ends) {
            boolean reachable=false;
            for(int i=-4;i<=4;i++) for(int j=-4;j<=4;j++)
                reachable |=seen.contains(new BlockPos(end.x()+i,1,end.z()+j));
            if(!reachable) { counts[3]++; System.out.println("Dock blocked "+p.style+" "+end); }
        }
        if(!seen.contains(new BlockPos(0,1,-194))) {counts[3]++;System.out.println("Land gate blocked "+p.style);}
        System.out.printf("%s  blocks=%d  materials=%d  doors=%d  barrels=%d  lights=%d  unsupported=%d%n",
            p.style,positions.size(),materials.size(),counts[0],counts[1],counts[2],counts[3]);
        return counts[3];
    }

    static void grid(long seed) {
        var chart=WorldChart.of(seed);
        require(chart.capitals.size()==10 && chart.resources.size()==30 && chart.resources.stream().map(WorldChart.Site::kind).distinct().count()==WorldChart.ISLANDS.length,"Missing sites");
        require(chart.capitals.stream().filter(c->c.founder().free()).count()==3,"Free ports");
        for(var c:chart.capitals) {
            require(chart.territory(c.x(),c.z())==c.founder(),"Capital outside territory");
            long n=chart.towns.stream().filter(t->t.founder()==c.founder()).count();
            require(c.founder().free()?n==0:n>=3 && n<=4,"Invalid town count "+n);
        }
        var all=new ArrayList<>(chart.capitals);all.addAll(chart.resources);all.addAll(chart.towns);
        for(var c:all) {
            require(chart.at(c.x(),c.z()).equals(c),"Overlap");
            int dx=c.rotateX(18,-37),dz=c.rotateZ(18,-37);
            require(c.localX(dx,dz)==18 && c.localZ(dx,dz)==-37,"Rotation");
            require(SeaTerrain.zone(c.x(),c.z(),seed)==0,"Missing coast");
            for(var t:all) if(t!=c)
                require(Math.max(Math.abs(c.x()-t.x()),Math.abs(c.z()-t.z()))>c.radius()+t.radius(),"Collision");
        }
    }
    private static void checkBattery(HarborPlan p,int x,int z,int y){
        var site=p.site;
        int wx=site.x()+site.rotateX(x,z),wz=site.z()+site.rotateZ(x,z),wy=IslandLayout.PLAZA_Y+y;
        var facing=Direction.fromDelta(site.rotateX(0,1),0,site.rotateZ(0,1));
        var gun=new ArrayList<BlockState>();
        p.emitWorld(new BoundingBox(wx,wy,wz,wx,wy,wz),(a,b,c,state)->gun.add(state));
        require(gun.size()==1 && gun.getFirst().is(Rig.GUN.get())
            && gun.getFirst().getValue(HorizontalDirectionalBlock.FACING)==facing,"Battery gun "+site+" at "+x+","+z);
        for(int dx:HarborPlan.SIDES)for(int dz:HarborPlan.SIDES){
            int u=x+dx*2,v=z+dz*2;
            int bottom=y==Waterfront.BATTERY_Y?Math.min(0,p.ground(p.ox+u,p.oz+v)-IslandLayout.PLAZA_Y):y-3;
            for(int h=bottom;h<y;h++)require(p.get(u,h,v).is(p.base),"Battery support "+site+" at "+u+","+v);
        }
    }

    private static void checkBatteries(HarborPlan p){
        for(int side:HarborPlan.SIDES){
            checkBattery(p,side*Waterfront.BATTERY_X,Waterfront.BATTERY_Z,Waterfront.BATTERY_Y);
            if(p.site.capital())for(int x:new int[]{114,OuterCity.BATTERY_X,132,142})
                checkBattery(p,side*x,OuterCity.BATTERY_Z,OuterCity.BATTERY_Y);
        }
    }

    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        net.neoforged.fml.loading.LoadingModList.of(List.of(),List.of(),List.of(),List.of(),Map.of());
        Bootstrap.bootStrap();
        // The standalone checker lacks the mod-loading events that bind the harbor blocks.
        GameData.unfreezeData();
        Registry.register(BuiltInRegistries.BLOCK,Rig.GUN.getId(),
            new Rig.GunBlock(BlockBehaviour.Properties.ofFullCopy(IRON_BLOCK).strength(3,6).noOcclusion()));
        Registry.register(BuiltInRegistries.BLOCK,Rig.LOCKER.getId(),
            new Block(BlockBehaviour.Properties.ofFullCopy(OAK_PLANKS).strength(2.5f,6f).noOcclusion()));
        for(var fitting:List.of(Rig.SHIELD,Rig.RACK,Rig.EYE,Rig.COIL,Rig.BLOCK)){
            var props=BlockBehaviour.Properties.ofFullCopy(OAK_PLANKS).strength(1.5f).noOcclusion();
            if(fitting==Rig.COIL || fitting==Rig.BLOCK)props.noCollission();
            Registry.register(BuiltInRegistries.BLOCK,fitting.getId(),new Rig.GunBlock(props));
        }
        Registry.register(BuiltInRegistries.BLOCK,Rig.CAPSTAN.getId(),
            new Block(BlockBehaviour.Properties.ofFullCopy(SPRUCE_PLANKS).strength(2.5f,6f).noOcclusion()));
        GameData.freezeData();
        require(Troops.TREE.length==10,"Missing culture");
        for(var tree:Troops.TREE)require(tree.length==14 && Set.of(tree).size()==14,"Invalid troop names");
        for(int branch=0;branch<3;branch++){
            var s=new net.minecraft.nbt.CompoundTag();
            s.putInt("tier",1);
            for(int tier=1;tier<=6;tier++){
                s.putInt("xp",Troops.need(tier)-1);
                require(!Troops.upgrade(s,branch),"Insufficient experience");
                s.putInt("xp",Troops.need(tier));
                if(tier>2)require(!Troops.upgrade(s,(branch+1)%3),"Branch switching");
                require(Troops.upgrade(s,branch)==(tier<6),"Promotion at T"+tier);
            }
        }
        for(int shape=0;shape<5;shape++)for(int count=1;count<=50;count++){
            var positions=new HashSet<String>();
            for(int i=0;i<count;i++)require(positions.add(Arrays.toString(Troops.offset(shape,i,count))),"Overlapping formation");
        }
        System.out.println("Checked 140 troop nodes, XP gates, locked branches and 250 formations");
        int errors=0;
        for(long i=0;i<128;i++)grid(i*34187L-9);
        System.out.println("128 seed charts checked.");
        for(long seed:new long[]{42,0,-156,712}){
            var chart=WorldChart.of(seed);
            var report=new java.util.ArrayList<String>();
            for(var c:chart.capitals){
                for(int cx:new int[]{-40,-16,16,40})for(int dx=-10;dx<=10;dx++)for(int dz=-10;dz<=10;dz++){
                    int xx=c.x()+c.rotateX(cx+dx,-216+dz),zz=c.z()+c.rotateZ(cx+dx,-216+dz);
                    require(SeaTerrain.surface(xx,zz,seed)==65,"Building lot "+c.name());
                }
                int old=0,land=0;
                for(int x=-292;x<=292;x++)for(int z=-292;z<=292;z++){
                    if(Math.abs(x)<128 && Math.abs(z)<128 && CapitalMap.of(c.style()).surface(x,z,40)>63)old++;
                    if(SeaTerrain.surface(c.x()+x,c.z()+z,seed)>63)land++;
                }
                System.out.printf("LAND %s %d %d %.2fx%n",c.style(),old,land,(double)land/old);
                require(land>=4*old,"Too small "+c.style());
                report.add(c.name()+","+c.x()+","+c.z()+","+c.style()+","+old+","+land+","+c.founder().reach()+","+c.dockX()+","+c.landing()+","+c.yaw());
                if(seed==42 || Boolean.getBoolean("full")){
                    var plan=new HarborPlan(c,seed);
                    checkBatteries(plan);
                    errors+=validate(plan);
                }
            }
            for(var t:chart.towns) {
                report.add("town,"+t.x()+","+t.z()+","+t.style());
                if(seed==42){
                    var plan=new HarborPlan(t,seed);
                    require(plan.get(0,0,26)!=null,"Missing dock");
                    checkBatteries(plan);
                }
            }
            for(var s:chart.resources){
                report.add(s.name().split(" ")[0]+","+s.x()+","+s.z()+",WILD");
                var p=new HarborPlan(s,seed);
                int previous=0;
                for(int z=84;z>=5;z--){
                    int x=Outpost.bend(p.ox,p.oz,seed,z);
                    int y=45;
                    while(y>=0 && (p.get(x,y,z)==null || p.get(x,y,z).isAir()))y--;
                    require(y>=0 && Math.abs(y-previous)<=1,"Road gap "+s+" seed "+seed+" z "+z);
                    if(z==84)require(y==0 && p.get(0,0,z).is(p.deck),"Invalid spawn "+s);
                    previous=y;
                }
            }
            java.nio.file.Files.write(java.nio.file.Path.of("chart-"+seed+".csv"),report);
        }
        require(errors==0,"Invalid layouts "+errors);
        Survey.maps();
        Survey.ports();
        System.out.println("Checked capital area, ports and 120 resource routes.");
    }
}
