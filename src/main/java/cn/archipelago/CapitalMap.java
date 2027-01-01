package cn.archipelago;

import cn.archipelago.IslandLayout.HarborStyle;
import java.util.*;
import net.minecraft.core.Direction;
import static net.minecraft.core.Direction.*;

/** The same survey drives both the terrain pass and the structure pass. Coordinates are local. */
final class CapitalMap {
    record Lot(int x,int z,Direction front,boolean hall) {}
    record Path(int radius,boolean pier,int[] points) {}
    record Ship(int x,int z,int berth) {}
    record Point(int x,int z) {}
    record Feature(int x,int z,String kind) {}
    final List<Lot> lots=new ArrayList<>();
    final List<Path> paths=new ArrayList<>();
    final List<Ship> ships=new ArrayList<>();
    final List<Feature> features=new ArrayList<>();
    final List<Point> ends=new ArrayList<>();
    final int coreX, coreZ, palaceX;
    private final byte[] height=new byte[256*256];
    private static final EnumMap<HarborStyle,CapitalMap> capitals=new EnumMap<>(HarborStyle.class);

    static {
        for(var s:HarborStyle.values()) if(s!=HarborStyle.WILD) capitals.put(s,new CapitalMap(s));
    }

    static CapitalMap of(HarborStyle style) { return capitals.get(style); }

    private CapitalMap(HarborStyle style) {
        switch(style) {
            case SOUTHERN -> {
                // Crescent waterfront and two converging merchant streets.
                coreX=-16; coreZ=0; palaceX=16;
                row(-72,-72,4,SOUTH); row(56,-72,2,SOUTH);
                row(-72,-40,3,SOUTH); row(8,-40,5,SOUTH);
                row(-72,-24,3,NORTH); row(24,-24,3,NORTH);
                row(-72,-8,3,SOUTH); row(8,-8,5,SOUTH);
                row(-72,8,2,NORTH); row(56,8,2,NORTH);
                hall(-72,24,SOUTH); hall(72,24,SOUTH); hall(40,8,WEST);
                road(3,-80,-64,-32,-56,16,-56,80,-64);
                road(2,-80,-64,-80,32,-48,32,-24,16,16,16,48,32,80,32,80,-64);
                road(2,-32,-56,-32,16); road(2,16,-56,16,16);
                road(2,-80,-32,80,-32); road(2,-80,0,-32,0); road(2,0,0,80,0);
                road(3,-16,12,0,20,16,16); road(2,32,0,32,24);
                pier(3,0,19,0,42,-20,54,-46,54);
                pier(2,48,32,48,64,70,64); pier(2,-80,32,-80,74,-60,74);
                ship(-70,57,-80); ship(58,53,48); ship(10,43,0); pier(2,0,42,0,48);
                feature(-60,74,"light"); feature(70,64,"light"); feature(-46,54,"crane");
            }
            case NORTHERN -> {
                // Walled naval citadel. Two flanking moles guard a narrow entrance.
                coreX=0; coreZ=0; palaceX=0;
                for(int s:new int[]{-1,1}) {
                    row(s*40,-72,6,s<0?EAST:WEST);
                    row(s*56,-72,6,s<0?WEST:EAST);
                    row(s*72,-40,3,s<0?WEST:EAST);
                    hall(s*24,-24,s<0?WEST:EAST); hall(s*24,8,SOUTH);
                    road(2,32*s,-80,32*s,16,64*s,16,64*s,-64,32*s,-64);
                    road(2,48*s,-80,48*s,16);
                    pier(3,64*s,16,64*s,58,44*s,78,16*s,78);
                    pier(2,32*s,16,32*s,52);
                    ship(42*s,42,32*s);
                    feature(16*s,78,"fort"); feature(64*s,58,"fort"); feature(32*s,52,"gun");
                }
                road(4,-64,-56,64,-56); road(3,-64,16,64,16);
                road(2,-64,-16,64,-16); road(3,-16,-56,-16,16); road(3,16,-56,16,16);
                pier(3,0,16,0,33); pier(2,-12,33,12,33);
                feature(-12,33,"gun"); feature(12,33,"gun");
            }
            case NEUTRAL -> {
                // 2.11.7 Grand open-front commercial harbor: wide straight promenade quay + 3 widely-spaced finger piers (74b clear bays!)
                coreX=0; coreZ=-16; palaceX=-32;
                row(8,-72,5,SOUTH); row(-72,-72,2,EAST);
                for(int x:new int[]{-72,-40,40,72}) {
                    row(x,-40,4,x<0?EAST:WEST);
                    hall(x,22,SOUTH);
                    int t=x<0?8:-8;
                    road(2,x+t,-48,x+t,32);
                }
                road(2,-64,-56,80,-56); road(1,0,-56,0,-64); road(1,64,-56,64,-64);
                road(3,-80,32,80,32); // Wide continuous commercial quay apron (no enclosed water pockets)
                pier(2,-64,-48,-64,-56); pier(2,64,-48,64,-56);
                pier(2,-64,-16,64,-16); pier(2,-64,16,64,16);
                pier(2,0,-4,0,32);
                // Three widely-spaced commercial piers at x = -80, 0, +80 (74 blocks of open dredged water between each pier!)
                pier(3,-80,32,-80,68);
                pier(3,0,32,0,64);
                pier(3,80,32,80,68);
                feature(0,48,"market");
                feature(-80,58,"crane"); feature(80,58,"crane");
                feature(-80,68,"light"); feature(80,68,"light");
                feature(32,16,"market"); feature(-32,16,"market");
            }
            case SAKURA -> {
                // Canal landing lined with three ceremonial arches and a palace quarter.
                coreX=32; coreZ=-16; palaceX=-32;
                row(8,-72,5,SOUTH); row(-72,-72,4,EAST);
                row(-40,-40,3,SOUTH); row(-40,-24,3,NORTH);
                row(56,-40,4,EAST); row(72,-40,4,WEST);
                row(-72,8,5,NORTH); row(-72,24,4,SOUTH);
                hall(24,8,SOUTH); hall(40,8,SOUTH);
                road(2,-64,-80,-64,0,48,0,48,-56,80,-56);
                road(2,64,-56,64,16,0,16); road(2,-64,-56,16,-56,16,0);
                road(2,-64,-32,16,-32); road(2,-80,0,-80,32,-16,32,-16,0);
                road(2,-48,-56,-48,0); road(2,0,0,0,16);
                pier(2,0,16,0,84); pier(2,64,16,84,16,84,48);
                pier(2,-80,32,-80,56,-46,56);
                ship(74,37,84); ship(-36,54,-46);
                feature(0,40,"gate"); feature(0,62,"gate"); feature(0,84,"gate");
                feature(-46,56,"light"); feature(84,48,"crane");
            }
            case SAFFRON -> {
                // Courtyard caravanserais and a forked bazaar leading to the docks.
                coreX=0; coreZ=0; palaceX=48;
                row(-72,-72,6,SOUTH);
                for(int s:new int[]{-1,1}) {
                    row(72*s,-40,4,s<0?EAST:WEST);
                    row(40*s,-40,3,s<0?WEST:EAST);
                    row(24*s,-40,3,s<0?EAST:WEST);
                    hall(40*s,8,SOUTH); hall(56*s,8,SOUTH);
                    road(2,16*s,-56,16*s,16,80*s,16,80*s,-56);
                    road(2,32*s,-56,32*s,0,64*s,0,64*s,-56);
                    road(2,48*s,-56,48*s,0); road(2,16*s,16,0,22);
                    feature(56*s,-24,"well");
                }
                road(3,-80,-56,80,-56); road(2,-80,-48,80,-48);
                pier(3,0,22,0,38,-28,62,-64,62);
                pier(3,0,38,28,62,64,62); pier(2,-64,62,-64,86); pier(2,64,62,64,86);
                ship(-74,74,-64); ship(74,74,64); feature(0,38,"market");
                feature(-64,86,"light"); feature(64,86,"light");
            }
            case LAGOON -> {
                // Dispersed stilt clusters, connected only by footbridges.
                coreX=-32; coreZ=-16; palaceX=32;
                row(-80,-72,4,SOUTH); row(8,-40,5,SOUTH);
                row(-80,-35,4,EAST); row(64,-12,4,WEST);
                row(-48,16,3,SOUTH); row(16,0,2,EAST);
                row(16,54,4,NORTH); row(-80,58,3,NORTH);
                hall(-48,74,EAST); hall(80,4,WEST);
                pier(1,-72,-64,-72,24,-48,24,-16,24,0,26,24,16,24,-32,72,-32);
                pier(1,-72,-64,-32,-64,-32,-58); pier(1,24,-32,32,-56);
                pier(1,-72,-16,-32,-16,-32,24); pier(1,16,-32,0,-32,0,26);
                pier(1,24,16,56,20,56,-32); pier(1,56,20,56,46,16,46,0,26);
                pier(1,56,4,72,4); pier(1,-72,24,-72,50,-40,50,-40,74);
                pier(1,-40,50,-16,24); pier(1,56,46,72,46,88,62);
                ship(-6,60,-16); pier(2,-16,24,-16,74);
                feature(88,62,"hut"); feature(-16,74,"hut"); feature(56,20,"market");
            }
            case CORSAIR -> {
                // Two pirate strongholds around a deep inlet, zigzagging smuggler walks.
                coreX=-32; coreZ=0; palaceX=-48;
                row(-88,-72,7,EAST); row(-64,-40,5,WEST);
                row(-8,-72,6,EAST); row(24,-72,4,WEST);
                row(56,-56,6,EAST); row(80,-24,5,WEST);
                hall(-48,32,SOUTH); hall(56,40,EAST);
                road(2,-80,32,-80,-64,-72,-64,-72,40,-48,40,-32,16);
                road(2,-72,-56,0,-56,0,16,-32,16); road(2,-72,-16,0,-16);
                road(2,0,-80,16,-80,16,-16,48,-16,48,-64,64,-64,64,48);
                road(2,72,-32,72,48,64,48);
                pier(2,0,16,0,36,16,48,16,78);
                pier(2,-48,40,-48,66,-24,66,-24,86);
                pier(2,64,48,64,76,42,76,42,60);
                ship(-38,59,-48); ship(6,65,16); ship(74,66,64);
                feature(-24,86,"gun"); feature(42,60,"gun"); feature(16,78,"light");
            }
            case FOUNDRY -> {
                // 2.11.7 Solid industrial quay apron (zero 3-block trapped water pits!) + 3 wide-spaced heavy piers (70b bays!)
                coreX=-48; coreZ=0; palaceX=0;
                row(-88,-72,6,EAST); row(-72,-72,6,WEST); row(-56,-72,2,EAST);
                row(-24,-40,4,EAST); row(-8,-40,4,WEST);
                row(72,-72,6,WEST); row(88,-72,6,WEST);
                for(int x:new int[]{8,24,40,56}) {
                    hall(x,-40,SOUTH); hall(x,-8,SOUTH); hall(x,8,SOUTH);
                    road(2,x+8,-56,x+8,16);
                }
                road(3,-80,-56,80,-56);
                road(4,-80,20,80,20); // Solid continuous quay from z=16..28 (fills all old narrow road-to-pier water pits!)
                road(3,-80,25,80,25);
                for(int x:new int[]{-80,-64,-32,-16,0,64,80}) road(2,x,-80,x,20);
                road(2,-32,-32,80,-32); road(2,-32,0,80,0);
                for(int x:new int[]{-76,0,76}) {
                    pier(3,x,26,x,62);
                    feature(x,54,"crane");
                }
            }
            case ASTRAL -> {
                // Processional octagon with diagonal spokes and a circular offshore sanctuary.
                coreX=0; coreZ=0; palaceX=0;
                for(int s:new int[]{-1,1}) {
                    row(72*s,-40,5,s<0?EAST:WEST);
                    row(40*s,-40,3,s<0?WEST:EAST);
                    row(24*s,-40,3,s<0?EAST:WEST);
                    hall(40*s,24,SOUTH);
                    road(2,0,-56,32*s,-56,64*s,-32,64*s,16,32*s,44,0,44);
                    road(2,32*s,-56,32*s,32,48*s,32); road(2,16*s,-56,16*s,16,64*s,16);
                    road(2,16*s,-16,64*s,-16); road(2,16*s,16,0,26);
                    pier(2,0,44,28*s,58,32*s,76,16*s,90,0,94);
                    feature(32*s,76,"obelisk"); feature(64*s,16,"obelisk");
                    pier(2,64*s,16,64*s,62); ship(74*s,50,64*s);
                }
                pier(2,0,14,0,44); feature(0,94,"star");
            }
            case WINDMILL -> {
                // Narrow canal blocks, cross streets and staggered ferry landings.
                coreX=0; coreZ=0; palaceX=-48;
                row(-8,-72,6,SOUTH);
                for(int s:new int[]{-1,1}) {
                    for(int x:new int[]{24,56,88}) {
                        row(x*s,-40,4,s<0?WEST:EAST);
                        hall(x*s,24,SOUTH);
                        road(1,(x+8)*s,-48,(x+8)*s,32,x*s,32);
                    }
                    pier(2,8*s,16,96*s,16);
                    pier(2,16*s,-48,96*s,-48);
                    pier(2,16*s,-16,96*s,-16);
                    pier(2,32*s,32,32*s,52,56*s,52);
                    pier(2,96*s,32,96*s,68,80*s,68);
                    ship(86*s,51,96*s);
                    feature(80*s,68,"light"); feature(56*s,52,"crane");
                }
                for(int u:new int[]{0,48,80}) road(1,u,-64,u,-56);
                road(2,-80,-56,96,-56); road(2,-16,-56,-16,16); road(2,16,-56,16,16);
                pier(2,-16,16,-16,26,16,26,16,16);
            }
            default -> throw new IllegalArgumentException();
        }
        grade(style);
    }

    private void row(int x,int z,int n,Direction d) {
        boolean vertical=d.getAxis()==Direction.Axis.X;
        for(int j=0;j<n;j++) lots.add(new Lot(x+(vertical?0:j*16),z+(vertical?j*16:0),d,false));
        int a=x+d.getStepX()*8,b=z+d.getStepZ()*8;
        paths.add(new Path(1,false,new int[]{a-(vertical?0:8),b-(vertical?8:0),
            a+(vertical?0:n*16-8),b+(vertical?n*16-8:0)}));
    }
    private void hall(int x,int z,Direction d) { lots.add(new Lot(x,z,d,true)); }
    private void road(int r,int... points) { paths.add(new Path(r,false,points)); }
    private void pier(int r,int... points) {
        paths.add(new Path(r,true,points));
        ends.add(new Point(points[points.length-2],points[points.length-1]));
    }
    private void ship(int x,int z,int berth) { ships.add(new Ship(x,z,berth)); }
    private void feature(int x,int z,String type) { features.add(new Feature(x,z,type)); }

    interface Plot { void at(int x,int z); }
    static void trace(Path p,Plot plot) {
        int[] v=p.points;
        for(int i=2;i<v.length;i+=2) {
            int x=v[i-2],z=v[i-1],dx=v[i]-x,dz=v[i+1]-z;
            int n=Math.max(Math.abs(dx),Math.abs(dz));
            for(int j=0;j<=n;j++) plot.at(x+Math.round((float)dx*j/n),z+Math.round((float)dz*j/n));
        }
    }

    private static int index(int x,int z) { return (x+128)*256+z+128; }
    private void pad(int x,int z,int w,int d) {
        for(int i=x-w;i<=x+w;i++) for(int j=z-d;j<=z+d;j++) height[index(i,j)]=65;
    }

    private void grade(HarborStyle style) {
        Arrays.fill(height,(byte)40);
        pad(coreX,coreZ-14,15,30);
        pad(palaceX,-74,22,17);
        for(var lot:lots) pad(lot.x,lot.z,6,6);
        int skirt=switch(style) {
            case WINDMILL, LAGOON, NEUTRAL -> 0;
            case CORSAIR, ASTRAL -> 2;
            default -> 5;
        };
        for(Path path:paths) if(!path.pier) trace(path,(x,z)->pad(x,z,path.radius+skirt,path.radius+skirt));
        if(style==HarborStyle.NORTHERN) {
            pad(0,-87,88,4);
            for(int s:new int[]{-1,1}) pad(s*86,-37,4,51);
        }
        // Back-country contour, broken cliffs, and a natural beach around the engineered quays.
        double phase=style.ordinal()*3.71;
        for(int i=-116;i<=116;i++) for(int j=-116;j< -58;j++) {
            double north=-91+Math.sin(i*.061+phase)*10+Math.cos(i*.137)*5;
            double edge=90+6*Math.cos(j*.12+phase)+7*Math.sin(j*.037);
            if(j>north && Math.abs(i)<edge && j< -69 && style!=HarborStyle.LAGOON) height[index(i,j)]=65;
            if(Math.abs(i)<edge && j< -58 && j>north && (style==HarborStyle.SOUTHERN || style==HarborStyle.SAKURA
                || style==HarborStyle.NORTHERN || style==HarborStyle.SAFFRON)) height[index(i,j)]=65;
        }
        for(int i=0;i<2;i++) {
            int step=i==0?1:-1;
            for(int j=step>0?257:height.length-258;j>256 && j<height.length-257;j+=step) {
                int near=Math.max(height[j-step],height[j-256*step]);
                // 2.3.0 Gentle 1-block max shoreline grading above y=62 so docks never form 2-block-deep NPC traps!
                int drop=near>=64?1:2;
                height[j]=(byte)Math.max(height[j],near-drop);
            }
        }
        // 2.11.7 Eliminate isolated/narrow landlocked water pits inside urban/quay areas via sea-connectivity BFS!
        boolean[] seaReach=new boolean[256*256];
        int[] bfs=new int[256*256];
        int head=0,tail=0;
        for(int i=-124;i<=124;i++) {
            int sIdx=index(i,118);
            if(height[sIdx]<65 && !seaReach[sIdx]) { seaReach[sIdx]=true; bfs[tail++]=sIdx; }
        }
        for(int j=-120;j<=118;j++) {
            for(int edge:new int[]{-124,124}) {
                int eIdx=index(edge,j);
                if(height[eIdx]<65 && !seaReach[eIdx]) { seaReach[eIdx]=true; bfs[tail++]=eIdx; }
            }
        }
        while(head<tail) {
            int cur=bfs[head++];
            int cx=cur/256-128,cz=cur%256-128;
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                int nx=cx+d[0],nz=cz+d[1];
                if(nx<-125 || nx>125 || nz<-125 || nz>120) continue;
                int nIdx=index(nx,nz);
                if(!seaReach[nIdx] && height[nIdx]<65) { seaReach[nIdx]=true; bfs[tail++]=nIdx; }
            }
        }
        for(int i=-116;i<=116;i++) for(int j=-116;j<=38;j++) {
            int idx=index(i,j);
            if(height[idx]<65 && !seaReach[idx]) height[idx]=65;
        }
        // Fill narrow 1-to-3 block dry/water crevices flanked on opposite sides by quay/road pads
        for(int pass=0;pass<3;pass++) {
            for(int i=-116;i<=116;i++) for(int j=-116;j<=40;j++) {
                int idx=index(i,j);
                if(height[idx]>=65) continue;
                boolean hPinch=(height[index(i-1,j)]>=65 && (height[index(i+1,j)]>=65 || (i+2<=118 && height[index(i+2,j)]>=65) || (i+3<=118 && height[index(i+3,j)]>=65)));
                boolean vPinch=(height[index(i,j-1)]>=65 && (height[index(i,j+1)]>=65 || (j+2<=44 && height[index(i,j+2)]>=65) || (j+3<=44 && height[index(i,j+3)]>=65)));
                int highNeighbors=0;
                if(height[index(i-1,j)]>=65) highNeighbors++;
                if(height[index(i+1,j)]>=65) highNeighbors++;
                if(height[index(i,j-1)]>=65) highNeighbors++;
                if(height[index(i,j+1)]>=65) highNeighbors++;
                boolean keepCanal=(style==HarborStyle.WINDMILL || style==HarborStyle.LAGOON);
                if(highNeighbors>=3 || (!keepCanal && (highNeighbors>=2 || hPinch || vPinch))) height[idx]=65;
            }
        }
        for(int i=-119;i<=119;i++) for(int j=-119;j<=60;j++) {
            int idx=index(i,j);
            if(height[idx]>=65 || height[idx]<43) continue;
            double ripple=2*Math.sin(i*.22+j*.15+phase)+2*Math.sin(j*.33-i*.06);
            boolean channel=style==HarborStyle.LAGOON || style==HarborStyle.NEUTRAL || style==HarborStyle.WINDMILL;
            if(channel && j> -65) continue;
            if(j< -64 || Math.abs(i)>85 && j<0) {
                int rise=(int)Math.round(8+2.5*ripple);
                height[idx]=(byte)Math.min(65, height[idx]+Math.max(0,rise));
            } else if(height[idx]<63) height[idx]=(byte)Math.min(64,height[idx]+(int)ripple);
        }
        // Raised rocky headlands behind the capital, outside all streets and building lots.
        for(int i=-110;i<=110;i++) for(int j=-112;j< -91;j++) {
            int idx=index(i,j);
            double ridge=Math.max(0,1-Math.abs(j+101)/10.0);
            double rise=ridge*(8+Math.sin(i*.086+phase)*5+Math.sin(i*.35+j*.27)*2);
            if(height[idx]>=61) height[idx]=(byte)(height[idx]+(int)rise);
        }
        // 2.11.7 Dredge the open front harbor basin cleanly so no shallow sandbars snag ships approaching any pier!
        for(int i=-118;i<=118;i++) for(int j=38;j<=120;j++) {
            int idx=index(i,j);
            if(height[idx]<65) {
                int capBed=j>=56?54:57;
                height[idx]=(byte)Math.min(height[idx],capBed);
            }
        }
        // Shore smoothing must not raise the seabed through a surveyed berth.
        for(var ship:ships)for(int u=-4;u<=4;u++)for(int v=-11;v<=11;v++){
            if(Math.abs(u)+Math.abs(v)>11)continue;
            int cell=index(ship.x()+u,ship.z()+v);
            height[cell]=(byte)Math.min(58,height[cell]);
        }
    }

    int surface(int dx,int dz,int floor) { return Math.max(floor,height[index(dx,dz)]); }
}
