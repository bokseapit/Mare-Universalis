package cn.archipelago;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import static net.minecraft.world.level.block.Blocks.*;
import static cn.archipelago.HarborPlan.SIDES;
import static cn.archipelago.IslandLayout.HarborStyle.NEUTRAL;

/** North-facing waterfront banking houses, using the same rotated frame as the port. */
final class BankHall {
    static BlockPos desk(WorldChart.Site s,long seed){return HarborPiece.plan(s,seed).bankDesk;}

    static void label(net.minecraft.world.level.WorldGenLevel level,BlockPos pos,HarborPlan plan){
        if(plan.bankDesk==null || pos.getY()!=IslandLayout.PLAZA_Y+5)return;
        var site=plan.site;
        boolean central=site.capital() && site.style()==NEUTRAL;
        int offset=central?18:-6;
        if(!pos.equals(plan.bankDesk.offset(site.rotateX(0,offset),4,site.rotateZ(0,offset))))return;
        if(level.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.SignBlockEntity sign){
            var text=sign.getFrontText().setColor(net.minecraft.world.item.DyeColor.YELLOW).setHasGlowingText(true)
                .setMessage(0,net.minecraft.network.chat.Component.literal("◆ 银行 · 证交所 ◆"))
                .setMessage(1,net.minecraft.network.chat.Component.literal(HarborBank.NAME))
                .setMessage(2,net.minecraft.network.chat.Component.literal(central?"总行 · 联合证券交易所":"港务分行 · 证券交易厅"))
                .setMessage(3,net.minecraft.network.chat.Component.literal("右键柜台 · 存取/股期"));
            // ProtoChunk signs are not attached to a Level. Interactive setters send client updates.
            var registries=level.registryAccess();
            var tag=sign.saveWithoutMetadata(registries);
            var ops=registries.createSerializationContext(net.minecraft.nbt.NbtOps.INSTANCE);
            tag.put("front_text",net.minecraft.world.level.block.entity.SignText.DIRECT_CODEC.encodeStart(ops,text).getOrThrow());
            tag.putBoolean("is_waxed",true);
            sign.loadWithComponents(tag,registries);
        }
    }

    static void build(HarborPlan p){
        boolean central=p.site.capital() && p.style==NEUTRAL;
        // 2.11.7 Relocate Free Port's monumental Central Bank & Exchange out of the harbor basin onto the grand northern financial boulevard (0, -121)!
        int x=0,z=-121,w=16,d=12,h=12;
        if(!central){
            w=5;d=4;h=6;
            // Score existing quay approaches closely (z=24..40), preserving open front shipping lanes!
            int best=Integer.MAX_VALUE;
            for(int cz=24;cz<=40;cz+=2)for(int side:SIDES)for(int cx=12;cx<=44;cx+=2){
                int score=(cz-24)*2+cx;
                if(score>=best)continue;
                for(int u=-6;u<=6 && score<best;u++)for(int v=-5;v<=5;v++){
                    int a=side*cx+u,b=cz+v;
                    for(int y:new int[]{1,3,5,7}){
                        var state=p.get(a,y,b);
                        if(state!=null && !state.isAir())score+=1000;
                    }
                    var floor=p.get(a,0,b);
                    if(floor!=null && !floor.isAir())score+=4;
                }
                if(score>=best)continue;
                for(int n=cz-6;n>=16;n--){
                    for(int k=-1;k<=1;k++){
                        var obstacle=p.get(side*cx+k,1,n);
                        if(obstacle!=null && !obstacle.isAir())score+=150;
                    }
                    var path=p.get(side*cx,0,n);
                    if(path!=null && !path.isAir())break;
                    score+=2;
                }
                if(score<best){best=score;x=side*cx;z=cz;}
            }
        }
        p.elevation=0;
        p.at(0,0,Direction.SOUTH);
        if(central){
            // Clear the grand plaza footprint & pave southern approach onto the z=-100 financial boulevard
            p.fill(x-w-2,1,z-d-2,x+w+2,26,z+d+3,AIR);
            p.fill(x-w-2,0,z-d-2,x+w+2,0,z+d+3,p.road);
            for(int n=z+d+2;n<=-98;n++){
                p.fill(x-2,0,n,x+2,0,n,SMOOTH_QUARTZ);
                if(n%5==0)for(int side:SIDES){
                    p.fill(x+side*3,1,n,x+side*3,2,n,QUARTZ_PILLAR);
                    p.set(x+side*3,3,n,LANTERN);
                }
            }
        }else{
            for(int n=z-d-2;n>=12;n--){
                var existing=p.get(x,0,n);
                if(existing!=null && !existing.isAir())break;
                p.fill(x-1,0,n,x+1,0,n,SPRUCE_PLANKS);
                if(n%5==0)for(int side:SIDES){
                    p.fill(x+side*2,-5,n,x+side*2,1,n,DARK_OAK_LOG);
                    p.set(x+side*2,2,n,LANTERN);
                }
            }
        }
        p.at(x,z,central?Direction.SOUTH:Direction.NORTH);
        int counter=central?-5:-1;
        var s=p.site;
        int deskZ=central?z+counter:z-counter;
        p.bankDesk=new BlockPos(s.x()+s.rotateX(x,deskZ),IslandLayout.PLAZA_Y+1,s.z()+s.rotateZ(x,deskZ));
        p.fill(-w-1,-1,-d-1,w+1,0,d+1,POLISHED_DEEPSLATE);
        for(int u=-w;u<=w;u++)for(int v=-d;v<=d;v++){
            if((Math.abs(u)==w || Math.abs(v)==d) && (u%4==0 || v%4==0))
                p.fill(u,-8,v,u,-1,v,STONE_BRICKS);
            int r=u*u+v*v;
            Block tile=central && r>=32 && r<=43?WAXED_CUT_COPPER:
                (u+v)%2==0?CALCITE:POLISHED_DIORITE;
            p.set(u,0,v,tile);
        }
        p.fill(-w,1,-d,w,h,d,AIR);
        for(int y=1;y<=h;y++){
            p.rim(-w,y,-d,w,d,y==1 || y==h?CHISELED_QUARTZ_BLOCK:SMOOTH_QUARTZ);
        }
        for(int side:SIDES){
            for(int u=-w+2;u<=w-2;u+=4){
                if(side>0 && Math.abs(u)<4)continue;
                p.fill(u-1,2,side*d,u+1,h-2,side*d,CYAN_STAINED_GLASS_PANE);
                p.fill(u,2,side*d,u,h-2,side*d,QUARTZ_PILLAR);
                p.set(u,h-1,side*d,SEA_LANTERN);
            }
            for(int v=-d+2;v<=d-2;v+=4){
                p.fill(side*w,2,v-1,side*w,h-2,v+1,LIGHT_BLUE_STAINED_GLASS_PANE);
                p.fill(side*w,2,v,side*w,h-2,v,QUARTZ_PILLAR);
            }
            for(int v=-d;v<=d;v+=4){
                p.fill(side*w,1,v,side*w,h,v,QUARTZ_PILLAR);
                p.set(side*w,h, v,WAXED_CUT_COPPER);
            }
            for(int u=central?4:3;u<=w;u+=central?4:2){
                p.fill(side*u,1,d+1,side*u,h-1,d+1,QUARTZ_PILLAR);
                p.set(side*u,1,d+1,CHISELED_QUARTZ_BLOCK);
                p.set(side*u,h-1,d+1,WAXED_CUT_COPPER);
            }
            p.fill(side*(w-1),1,-d+1,side*(w-1),3,-d+3,BOOKSHELF);
            p.set(side*(w-2),1,-d+2,LECTERN);
            p.fill(side*(w-2),1,2,side*(w-2),1,3,DARK_OAK_STAIRS);
        }
        p.fill(-1,1,d,1,4,d,AIR);
        p.fill(-1,1,counter+1,1,1,d+1,RED_CARPET);
        p.fill(-w-1,h,-d-1,w+1,h,d+1,SMOOTH_QUARTZ);
        p.rim(-w-1,h,-d-1,w+1,d+1,WAXED_CUT_COPPER);
        p.fill(-w-2,h+1,-d-2,w+2,h+1,d+2,WAXED_WEATHERED_CUT_COPPER_SLAB);
        for(int j=0;j<(central?5:3);j++){
            int half=(central?9:5)-j*2;
            p.fill(-half,h+j,d+1,half,h+j,d+2,QUARTZ_BRICKS);
            p.fill(-half,h+1+j,d+1,half,h+1+j,d+2,WAXED_WEATHERED_CUT_COPPER);
        }
        p.set(0,h+1,d+2,CHISELED_COPPER);
        p.set(0,5,d,SEA_LANTERN);
        p.put(0,5,d+1,DARK_OAK_WALL_SIGN.defaultBlockState()
            .setValue(net.minecraft.world.level.block.WallSignBlock.FACING,Direction.SOUTH));
        p.fill(-3,1,counter,3,1,counter,DARK_OAK_PLANKS);
        p.set(0,1,counter,LODESTONE);
        for(int side:SIDES){
            p.set(side*2,2,counter,LANTERN);
            p.fill(side*3,2,counter,side*3,3,counter,IRON_BARS);
            p.set(side,1,counter-1,CARTOGRAPHY_TABLE);
            p.set(side,1,-d+1,CHISELED_COPPER);
        }
        if(central)exchange(p,h);
        p.at(0,0,Direction.SOUTH);
    }

    private static void exchange(HarborPlan p,int h){
        // Two mezzanines overlook a central trading floor and a glazed copper rotunda.
        for(int side:SIDES){
            for(int i=8;i<=15;i++)p.fill(i*side,6,-11,i*side,6,11,DARK_OAK_PLANKS);
            p.fill(side*8,7,-11,side*8,7,11,DARK_OAK_FENCE);
            for(int i=0;i<6;i++){
                p.fill(side*12-1,6,9-i,side*12+1,7,9-i,AIR);
                for(int dx=-1;dx<=1;dx++)
                    p.step(side*12+dx,i+1,9-i,DARK_OAK_STAIRS,Direction.NORTH,false);
            }
            for(int v:new int[]{-8,0,8}){
                p.fill(side*8,1,v,side*8,11,v,QUARTZ_PILLAR);
                p.set(side*8,5,v,CHISELED_QUARTZ_BLOCK);
                p.set(side*8,10,v,SEA_LANTERN);
            }
            for(int i=0;i<3;i++){
                int v=-7+i*4;
                p.fill(side*13-2,1,v,side*13+2,1,v,DARK_OAK_PLANKS);
                p.set(side*13,2,v,LANTERN);
                p.set(side*11,1,v+1,LECTERN);
                p.fill(side*13-2,7,v,side*13+2,7,v,BOOKSHELF);
                p.set(side*13,8,v,LANTERN);
            }
            for(int v:new int[]{-7,-2,3}){
                p.fill(side*5-1,1,v,side*5+1,1,v,DARK_OAK_PLANKS);
                p.set(side*5,1,v+1,LECTERN);
                p.set(side*5,2,v,LANTERN);
            }
        }
        p.fill(-7,3,-11,7,10,-11,POLISHED_BLACKSTONE_BRICKS);
        for(int i=-6;i<=6;i++){
            int high=4+Math.floorMod(i*i+2*i,5);
            p.fill(i,4,-10,i,high,-10,i%3==0?RED_CONCRETE:GREEN_CONCRETE);
            p.set(i,9,-10,i%2==0?SEA_LANTERN:WAXED_CUT_COPPER);
        }
        for(int y=0;y<=9;y++)for(int x=-10;x<=10;x++)for(int z=-10;z<=10;z++){
            double r=Math.sqrt(x*x+z*z+y*y);
            if(r<9)p.set(x,h+y,z,AIR);
            else if(r<10)p.set(x,h+y,z,x==0 || z==0 || Math.abs(x)==Math.abs(z)?
                WAXED_CUT_COPPER:(y%3==0?WAXED_WEATHERED_CUT_COPPER:LIGHT_BLUE_STAINED_GLASS));
        }
        p.fill(-2,22,-2,2,22,2,CHISELED_COPPER);
        p.fill(0,23,0,0,25,0,LIGHTNING_ROD);
        p.fill(0,11,0,0,20,0,CHAIN);
        p.fill(-3,10,0,3,10,0,WAXED_CUT_COPPER);
        p.fill(0,10,-3,0,10,3,WAXED_CUT_COPPER);
        for(int side:SIDES){
            p.set(side*3,9,0,SEA_LANTERN);
            p.set(0,9,side*3,SEA_LANTERN);
        }
    }
}
