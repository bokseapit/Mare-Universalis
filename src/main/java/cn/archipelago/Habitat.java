package cn.archipelago;

import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import static net.minecraft.world.level.block.Blocks.*;

// Operate inside a single generating chunk. Keep the surveyed districts and building plots clear.
final class Habitat {
    static boolean wild(WorldChart.Site site,int x,int z) {
        if(site==null)return false;
        int dx=x-site.x(),dz=z-site.z();
        int a=Math.abs(site.localX(dx,dz)),b=site.localZ(dx,dz);
        if(site.capital())return a>200 || b< -231 || b>52&&a>100;
        if(site.resource())return (a>25||b< -28)&&b<58;
        return a>43||b< -48;
    }
    static void grow(ChunkAccess chunk,long seed){
        var cp=chunk.getPos();
        var chart=WorldChart.of(seed);
        var rng=new Random(SeaTerrain.mix(seed^85303,cp.x,cp.z));
        for(int i=0;i<50;i++){
            int x=cp.getBlockX(rng.nextInt(16)),z=cp.getBlockZ(rng.nextInt(16));
            int y=chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,x,z)+1;
            if(y<66)continue;
            var site=chart.at(x,z);
            if(!wild(site,x,z))continue;
            var q=new BlockPos(x,y,z);
            if(!chunk.getBlockState(q.below()).is(GRASS_BLOCK)||!chunk.getBlockState(q).isAir())continue;
            boolean pine=site.style()==IslandLayout.HarborStyle.NORTHERN||site.kind()==0||y>82;
            boolean forest=site.kind()==4||site.style()==IslandLayout.HarborStyle.LAGOON;
            if(i<(forest?7:3)&&(x&15)>=2&&(x&15)<=13&&(z&15)>=2&&(z&15)<=13){
                int height=4+rng.nextInt(3);
                boolean birch=!pine&&rng.nextInt(4)==0;
                var log=pine?SPRUCE_LOG:birch?BIRCH_LOG:forest?JUNGLE_LOG:OAK_LOG;
                var leaf=(pine?SPRUCE_LEAVES:birch?BIRCH_LEAVES:forest?JUNGLE_LEAVES:OAK_LEAVES)
                    .defaultBlockState().setValue(LeavesBlock.DISTANCE,1);
                for(int k=0;k<height;k++)chunk.setBlockState(q.above(k),log.defaultBlockState(),false);
                for(int k=-2;k<=1;k++){
                    int radius=k==1?0:k==0||pine&&k==-1?1:2;
                    for(int a=-radius;a<=radius;a++)for(int b=-radius;b<=radius;b++){
                        if(a*a+b*b>radius*radius+1)continue;
                        var p=q.offset(a,height+k,b);
                        if(chunk.getBlockState(p).isAir())chunk.setBlockState(p,leaf,false);
                    }
                }
            }else{
                Block plant=switch(rng.nextInt(17)){
                    case 0->POPPY;case 1->DANDELION;case 2->OXEYE_DAISY;case 3->CORNFLOWER;
                    default->pine||forest?FERN:SHORT_GRASS;};
                chunk.setBlockState(q,plant.defaultBlockState(),false);
            }
        }
        Reefs.generate(chunk,seed);
    }
}
