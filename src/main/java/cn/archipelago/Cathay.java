package cn.archipelago;

import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.HarborPlan.SIDES;

/** Vermilion columns, painted brackets, raised corners and glazed ridges. */
final class Cathay {
    static void roof(HarborPlan p,int x,int y,int z,int w,int d,boolean gold) {
        var tile=gold?WAXED_CUT_COPPER:DARK_PRISMARINE;
        var ridge=gold?GOLD_BLOCK:POLISHED_DEEPSLATE;
        int n=Math.min(w-1,d);
        for(int i=0;i<=n;i++) {
            int u=w-i,v=d-i,h=y+(i+1)/2;
            p.rim(x-u,h,z-v,x+u,z+v,i==0?DEEPSLATE_TILE_SLAB:tile);
            if(i==n) p.fill(x-u,h,z-v,x+u,h,z+v,tile);
            for(int s:SIDES) for(int t:SIDES) {
                p.set(x+s*u,h,z+t*v,ridge);
                if(i<2)p.set(x+s*u,h+1,z+t*v,i==0?ridge:DARK_PRISMARINE_SLAB);
                if(i==0)p.set(x+s*u,h+2,z+t*v,gold?GOLD_BLOCK:DEEPSLATE_TILE_WALL);
            }
        }
        int height=y+(n+1)/2+1;
        p.fill(x-w+n,height,z,x+w-n,height,z,ridge);
        p.set(x,height+1,z,gold?GOLD_BLOCK:CHISELED_STONE_BRICKS);
        for(int s:SIDES){
            p.set(x+s*(w-n),height+1,z,gold?GOLD_BLOCK:POLISHED_DEEPSLATE_WALL);
            p.set(x+s*(w-n),height+2,z,gold?WAXED_CUT_COPPER_SLAB:DEEPSLATE_TILE_SLAB);
        }
        for(int u=-w+2;u<=w-2;u+=3)for(int s:SIDES){
            p.set(x+u,y-1,z+s*(d-1),WARPED_PLANKS);
            p.fill(x+u-1,y-1,z+s*d,x+u+1,y-1,z+s*d,STRIPPED_MANGROVE_LOG);
            p.set(x+u,y-1,z+s*d,YELLOW_TERRACOTTA);
        }
    }
    static void arch(HarborPlan p,int x,int z) {
        for(int s:SIDES) {
            for(int i:new int[]{3,6}) {
                p.fill(x+s*i,0,z,x+s*i,1,z,CHISELED_STONE_BRICKS);
                p.fill(x+s*i,2,z,x+s*i,i==3?10:7,z,STRIPPED_MANGROVE_LOG);
            }
            int a=x+s*5;
            p.fill(a-2,6,z,a+2,6,z,WARPED_PLANKS);
            p.set(a,5,z,RED_WOOL);p.lamp(a,4,z);
            roof(p,a,8,z,3,2,false);
        }
        p.fill(x-3,7,z,x+3,10,z,STRIPPED_MANGROVE_LOG);
        p.fill(x-2,8,z+1,x+2,9,z+1,POLISHED_BLACKSTONE);
        for(int s:SIDES)p.set(x+s,9,z+1,GOLD_BLOCK);
        roof(p,x,11,z,5,3,true);
    }
}
