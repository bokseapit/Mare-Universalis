package cn.archipelago;

import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.*;
import static net.minecraft.world.level.block.Blocks.*;

final class Atlas {
    static void export(HarborPlan p) {
        export(p,p.seed,"capital-"+p.style.getSerializedName());
    }

    static void export(HarborPlan p,long seed,String name) {
        int n=585;
        var pixels=new BufferedImage(n,n,BufferedImage.TYPE_INT_RGB);
        int[][] levels=new int[n][n];
        for(int j=0;j<n;j++) for(int i=0;i<n;i++) {
            int x=i-n/2,z=j-n/2;
            int ground=p.ground(p.ox+x,p.oz+z)-65;
            int color=ground>=0?0x85a45c:ground>=-2?0xe0c889:ground>-9?0x42959f:0x205571;
            int y=77;
            for(;y>=-2;y--) {
                BlockState s=p.get(x,y,z);
                if(s==null) { if(y<=ground) break; continue; }
                if(s.isAir()) continue;
                if(s.is(WATER)) {color=0x3692aa; break;}
                if(s.is(p.tile)||s.is(p.slab)||s.is(p.stair)||s.is(HAY_BLOCK)) color=switch(p.style) {
                    case NORTHERN -> 0x52617d; case SOUTHERN -> 0xbd5538; case SAKURA -> 0x393444;
                    case LAGOON -> 0xe4b954; case ASTRAL -> 0xaa73c3; case SAFFRON -> 0x54a9af;
                    case CORSAIR -> 0x892c28; case NEUTRAL -> 0x57ae8a; case FOUNDRY -> 0xb4693d;
                    default -> 0x2f655d;
                };
                else if(s.is(p.road)) color=0xead9b6;
                else if(s.is(p.deck)||s.is(p.beam)) color=s.is(p.deck)?0xbd9061:0x82512d;
                else if(s.getBlock() instanceof LeavesBlock) color=s.is(CHERRY_LEAVES)?0xffaff0:0x437043;
                else if(s.is(p.base)) color=0xb0a988;
                else if(s.is(LANTERN)||s.is(SOUL_LANTERN)) color=0xffe3a0;
                else color=s.getMapColor(EmptyBlockGetter.INSTANCE,BlockPos.ZERO).col;
                break;
            }
            levels[i][j]=y;
            double diff=(j>0?y-levels[i][j-1]:0)+(i>0?y-levels[i-1][j]:0);
            double k= y<=-2?1:Math.clamp(1+diff*.062,.63,1.22);
            pixels.setRGB(i,j,Math.min(255,(int)((color>>16&255)*k))*65536+
                Math.min(255,(int)((color>>8&255)*k))*256+Math.min(255,(int)((color&255)*k)));
        }
        try { ImageIO.write(pixels,"png",new File(name+".png")); }
        catch(IOException e) { throw new UncheckedIOException(e); }
    }
}
