package cn.archipelago;

import java.util.*;
import cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.IslandLayout.HarborStyle.*;

/** Immutable founding atlas. Political changes are stored separately in each save. */
final class WorldChart {
    enum Culture {
        LEVANT("南方航海","红酒","帆卫"), FJORD("北方海防","铁矿","盾卫"),
        HUAXIA("华夏","丝绸","神机营"), DUNE("沙海","香料","沙骑"),
        TIDE("热带群岛","珍珠","潜猎手"), STEAM("蒸汽工业","精钢","炮手"),
        DIKE("西方风堤","帆布","巡航兵");
        final String name,goods,troop;
        Culture(String name,String goods,String troop){this.name=name;this.goods=goods;this.troop=troop;}
    }
    record Ruler(String name) {}
    record Nation(HarborStyle flag,String name,String port,Culture culture,Ruler ruler,int reach) {
        boolean free(){return culture==null;}
        String id(){return flag.getSerializedName();}
    }
    record WaterZone(int x,int z,int radius) {
        boolean contains(double wx,double wz,double margin){
            double dx=wx-x,dz=wz-z,r=radius+margin;
            return dx*dx+dz*dz<=r*r;
        }
    }
    static final class Site {
        private final int x, z, kind, radius, turn, dockX, landing, yaw;
        private final HarborStyle style;
        private final boolean capital, frontier, resource;
        private final Nation founder;
        private final Culture culture;
        private final String key, displayName;
        private final WaterZone yard, anchorage;

        Site(int x, int z, HarborStyle style, boolean capital, int kind, Nation founder, Culture culture) {
            this.x = x; this.z = z; this.style = style; this.capital = capital;
            this.kind = kind; this.founder = founder; this.culture = culture;
            this.frontier = kind == -2;
            this.resource = style == WILD && kind >= 0;
            this.radius = frontier ? 144 : capital ? 292 : 128;
            this.key = x + "_" + z;
            this.turn = capital ? (int) (SeaTerrain.mix(7301, x, z) & 3) : 0;
            this.dockX = x + rotateX(0, resource ? 84 : 26);
            this.landing = z + rotateZ(0, resource ? 84 : 26);
            this.yard = capital ? zone(132, 138, 52) : zone(84, 108, 40);
            this.anchorage = capital ? zone(-52, 134, 62) : zone(-48, 114, 48);
            this.yaw = (180 + turn * 90) % 360;
            if (frontier) this.displayName = FRONTIER_NAMES[Math.floorMod(x * 31 + z, FRONTIER_NAMES.length)] + " · " + x + " / " + z;
            else if (capital) this.displayName = founder != null ? founder.port() : style.getSerializedName();
            else {
                String base = resource ? ISLANDS[kind] : (founder != null ? founder.port().replace("港", "") + "属港" : style.getSerializedName());
                this.displayName = base + " · " + x + " / " + z;
            }
        }
        int x() { return x; }
        int z() { return z; }
        HarborStyle style() { return style; }
        boolean capital() { return capital; }
        int kind() { return kind; }
        Nation founder() { return founder; }
        Culture culture() { return culture; }
        boolean frontier() { return frontier; }
        boolean resource() { return resource; }
        int radius() { return radius; }
        double landClearRadius() { return capital ? 245.0 : frontier ? 124.0 : resource ? 114.0 : 112.0; }
        String key() { return key; }
        int turn() { return turn; }
        int rotateX(int dx, int dz) { return switch (turn) { case 1 -> -dz; case 2 -> -dx; case 3 -> dz; default -> dx; }; }
        int rotateZ(int dx, int dz) { return switch (turn) { case 1 -> dx; case 2 -> -dz; case 3 -> -dx; default -> dz; }; }
        int localX(int dx, int dz) { return rotateX(dx, -dz); }
        int localZ(int dx, int dz) { return rotateZ(-dx, dz); }
        int dockX() { return dockX; }
        int landing() { return landing; }
        WaterZone yard() { return yard; }
        WaterZone anchorage() { return anchorage; }
        private WaterZone zone(int localX, int localZ, int r) {
            return new WaterZone(x + rotateX(localX, localZ), z + rotateZ(localX, localZ), r);
        }
        int yaw() { return yaw; }
        String name() { return displayName; }
        @Override public boolean equals(Object o) {
            return this == o || (o instanceof Site s && x == s.x && z == s.z && style == s.style && capital == s.capital && kind == s.kind);
        }
        @Override public int hashCode() { return 31 * (31 * x + z) + kind; }
    }
    static final String[] FRONTIER_NAMES={"孤帆荒屿","望海荒岛","赤礁空岛","白雾孤屿","苍松荒岛","落星荒岛"};
    static final String[] ISLANDS={"矿脊岛","铁壁岛","百帆集","金穗岛","青杉岛","焰心岛","渔灯屿",
        "月镜岛","白塔岬","龙骨湾","珊瑚环","潮汐遗址","晶簇峰","药泉屿","风信站"};
    private static final Map<Long,WorldChart> CACHE=new LinkedHashMap<>();
    private static final int OFFSHORE_GRID=440;
    private static final ThreadLocal<WorldChart> LOCAL=new ThreadLocal<>();
    static WorldChart of(long seed) {
        WorldChart chart=LOCAL.get();
        if(chart==null || chart.seed!=seed) {
            synchronized(CACHE) {
                chart=CACHE.computeIfAbsent(seed,WorldChart::new);
                if(CACHE.size()>5) CACHE.remove(CACHE.keySet().iterator().next());
            }
            LOCAL.set(chart);
        }
        return chart;
    }
    final long seed;
    final List<Site> capitals=new ArrayList<>(),towns=new ArrayList<>(),resources=new ArrayList<>();
    final List<Site> frontiers=new ArrayList<>();
    final EnumMap<HarborStyle,Nation> nations=new EnumMap<>(HarborStyle.class);
    final List<Site> strategic;
    final Map<String,Site> strategicByKey;
    private final List<Site> sites=new ArrayList<>(),ports=new ArrayList<>();
    private final Map<Long,List<Site>> index=new HashMap<>();
    private final ThreadLocal<Bin[]> tileCache=ThreadLocal.withInitial(()->new Bin[16]);
    private record Bin(int x,int z,List<Site> list) {}
    private void realm(HarborStyle flag,String name,String port,Culture culture,String leader,Random r) {
        nations.put(flag,new Nation(flag,name,port,culture,new Ruler(leader),culture==null?305:1390+r.nextInt(570)));
    }

    private WorldChart(long seed) {
        this.seed=seed;
        Random r=new Random(SeaTerrain.mix(seed,171,59));
        realm(SOUTHERN,"莱万特王国","瓦伦港",Culture.LEVANT,"阿方索",r);
        realm(NORTHERN,"诺斯王国","峡湾港",Culture.FJORD,"哈康",r);
        realm(SAKURA,"大宁","明州府",Culture.HUAXIA,"沈廷玉",r);
        realm(SAFFRON,"萨法尔苏丹国","巴尔卡港",Culture.DUNE,"曼苏尔",r);
        realm(LAGOON,"南洋群岛同盟","椰林港",Culture.TIDE,"图帕伊",r);
        realm(FOUNDRY,"莱茵工业同盟","铁炉港",Culture.STEAM,"奥托",r);
        realm(WINDMILL,"泽兰联省公国","泽兰港",Culture.DIKE,"鲁伊特",r);
        realm(NEUTRAL,"自由港共和","自由港",null,"莫罗西尼",r);
        realm(CORSAIR,"黑湾私掠团","黑湾寨",null,"罗伯茨",r);
        realm(ASTRAL,"天驱隐修会","天驱总坛",null,"希帕蒂娅",r);
        var order=new ArrayList<>(nations.values());
        Collections.shuffle(order,r);
        int spawnX=8+16*(r.nextInt(47)-23),spawnZ=8+16*(r.nextInt(47)-23);
        double sector=r.nextDouble()*Math.TAU;
        for(int i=0;i<order.size();i++) {
            var nation=order.get(i);
            double angle=sector+(i-1)*Math.TAU/9;
            int radius=i==0?0:4200+350*(i%2)+r.nextInt(240);
            int x=i==0?spawnX:grid(radius*Math.cos(angle));
            int z=i==0?spawnZ:grid(radius*Math.sin(angle));
            var site=new Site(x,z,nation.flag,true,-1,nation,nation.culture);
            capitals.add(site);sites.add(site);
        }
        var kinds=new ArrayList<Integer>();
        for(int i=0;i<ISLANDS.length;i++) kinds.add(i);
        Collections.shuffle(kinds,r);
        var nationsOnly=capitals.stream().filter(c->!c.founder.free()).toList();
        for(int n=0;n<nationsOnly.size();n++) {
            var c=nationsOnly.get(n);
            double angle=r.nextDouble()*Math.TAU;
            int count=3+r.nextInt(2);
            for(int i=0;i<count;i++) {
                var town=near(c,-1,650,angle+i*Math.TAU/count);
                towns.add(town);sites.add(town);
            }
            for(int i=0;i<4;i++) {
                var resource=near(c,kinds.get((i*nationsOnly.size()+n)%kinds.size()),1160,angle+(i+.5)*Math.TAU/4);
                resources.add(resource);sites.add(resource);
            }
        }
        ports.addAll(capitals);ports.addAll(towns);
        for(int i=0;i<2;i++) {
            int kind=kinds.get(kinds.size()-2+i);
            double angle=sector+(i*4+.5)*Math.TAU/9;
            for(int step=0;;step++) {
                int radius=2200+step*160;
                int x=grid(radius*Math.cos(angle)),z=grid(radius*Math.sin(angle));
                if(territory(x,z)!=null || !clear(x,z,sites,310))continue;
                var site=new Site(x,z,WILD,false,kind,null,null);
                resources.add(site);sites.add(site);break;
            }
        }
        resources.sort(Comparator.comparingInt(Site::kind));
        for(int i=0;i<FRONTIER_NAMES.length;i++) {
            var frontier=frontier(sector+i*Math.TAU/FRONTIER_NAMES.length);
            frontiers.add(frontier);
            sites.add(frontier);
        }
        var ordered = new ArrayList<>(ports);
        ordered.addAll(resources);
        strategic = List.copyOf(ordered);
        var bySite = new HashMap<String,Site>();
        for (Site site : strategic) bySite.put(site.key(),site);
        strategicByKey = Map.copyOf(bySite);
        for(Site s:sites) {
            for(int a=(s.x-s.radius())>>7;a<=(s.x+s.radius())>>7;a++)
                for(int b=(s.z-s.radius())>>7;b<=(s.z+s.radius())>>7;b++)
                    index.computeIfAbsent(key(a,b),k->new ArrayList<>()).add(s);
        }
    }
    private Site frontier(double heading) {
        // Try the sector's centerline first, then alternate to either side.
        for(int offset=0;offset<=58;offset++) {
            double angle=heading+Math.toRadians((offset+1)/2*(offset%2==0?-1:1));
            for(int radius=6032;radius>=5464;radius-=8) {
                int x=grid(radius*Math.cos(angle)),z=grid(radius*Math.sin(angle));
                if(clear(x,z,sites,400))return new Site(x,z,WILD,false,-2,null,null);
            }
        }
        throw new IllegalStateException("No clear frontier island sector for seed "+seed);
    }
    private static long key(int x,int z){return ((long)x<<32) ^ (z&0xffffffffL);}
    private static boolean clear(int x,int z,List<Site> others,int min) {
        for(Site s:others) if(Math.max(Math.abs(x-s.x),Math.abs(z-s.z))<Math.max(min,s.radius()+167)) return false;
        return true;
    }
    private static int grid(double coord){return 8+16*(int)Math.floor(coord/16);}
    private static Site near(Site c,int kind,int radius,double angle) {
        int x=grid(c.x+radius*Math.cos(angle)),z=grid(c.z+radius*Math.sin(angle));
        return new Site(x,z,kind<0?c.style:WILD,false,kind,c.founder,c.culture);
    }
    private Site wild(int x,int z,int kind) {
        Nation owner=territory(x,z);
        if(owner!=null && owner.flag()==ASTRAL)owner=null;
        return new Site(x,z,WILD,false,kind,owner,owner==null?null:owner.culture);
    }
    Nation territory(int x,int z) {
        double best=1;
        Nation result=null;
        double u=x+75*Math.sin(z*.008+(seed&127))+36*Math.sin((x+z)*.014);
        double v=z+88*Math.cos(x*.006+((seed>>>11)&255));
        for(Site c:capitals) {
            if(c.founder.free()) {
                double dx=x-c.x,dz=z-c.z;
                double radius=336+12*Math.sin(.035*x+.021*z)+16*Math.cos(.018*x-.033*z);
                if(dx*dx+dz*dz<radius*radius)return c.founder;
                continue;
            }
            double dist=((u-c.x)*(u-c.x)+(v-c.z)*(v-c.z))/(c.founder.reach*c.founder.reach);
            if(dist<best){best=dist;result=c.founder;}
        }
        return result;
    }
    // Offshore clusters are calculated on demand. Empty sectors form open sea.
    private long candidate(int i,int j) {
        long n=SeaTerrain.mix(seed,i,j);
        double cluster=.66+.12*Math.cos(i*.65+(seed&31))+.10*Math.sin(j*.88+(seed&127));
        return (n&65535)>cluster*65536?0:n;
    }
    private static int east(int i,long n){return grid((long)i*OFFSHORE_GRID+(n>>>16)%OFFSHORE_GRID);}
    private static int south(int j,long n){return grid((long)j*OFFSHORE_GRID+(n>>>32)%OFFSHORE_GRID);}
    // Local priority makes minimum distance independent of exploration order.
    private boolean separated(int i,int j,int x,int z,long priority) {
        for(int a=i-1;a<=i+1;a++) for(int b=j-1;b<=j+1;b++) {
            if(a==i && b==j)continue;
            long other=candidate(a,b);
            if(other==0 || other<priority)continue;
            int dx=x-east(a,other),dz=z-south(b,other);
            if(Math.max(Math.abs(dx),Math.abs(dz))<274 || dx*dx+dz*dz<320*320)return false;
        }
        return true;
    }
    private List<Site> compute(int a,int b) {
        var found=new ArrayList<>(index.getOrDefault(key(a,b),List.of()));
        int left=a*128,top=b*128;
        for(int i=Math.floorDiv(left-136,OFFSHORE_GRID);i<=Math.floorDiv(left+263,OFFSHORE_GRID);i++)
            for(int j=Math.floorDiv(top-136,OFFSHORE_GRID);j<=Math.floorDiv(top+263,OFFSHORE_GRID);j++) {
                long n=candidate(i,j);
                if(n==0)continue;
                int x=east(i,n),z=south(j,n);
                if(x<left-128||x>left+255||z<top-128||z>top+255||!clear(x,z,sites,310))continue;
                if(!separated(i,j,x,z,n))continue;
                found.add(wild(x,z,Math.floorMod(n,15)));
            }
        return found;
    }
    List<Site> tile(int a,int b) {
        Bin[] cache=tileCache.get();
        int slot=((a*73856093)^(b*19349663))&15;
        Bin bin=cache[slot];
        if(bin==null||bin.x!=a||bin.z!=b){bin=new Bin(a,b,compute(a,b));cache[slot]=bin;}
        return bin.list;
    }
    Site at(int x,int z) {
        var list=tile(x>>7,z>>7);
        for(int i=0;i<list.size();i++){
            var s=list.get(i);
            if(Math.abs(x-s.x)<=s.radius() && Math.abs(z-s.z)<=s.radius())return s;
        }
        return null;
    }
    Site yardAt(double x,double z,double margin){
        for(var port:ports)if(port.yard().contains(x,z,margin))return port;
        return null;
    }
    List<Site> ports() { return ports; }
    Site portNear(int x,int z){
        var site=at(x,z);
        if(site!=null && !site.resource() && !site.frontier())return site;
        for(var port:ports)
            if(port.yard().contains(x,z,0)||port.anchorage().contains(x,z,0))return port;
        return null;
    }
    Site nearestPort(double x,double z,double range){
        Site nearest=null;
        double best=range*range;
        for(var port:ports){
            double dx=x-port.x(),dz=z-port.z();
            double distance=dx*dx+dz*dz;
            if(distance<best || distance==best && nearest==null){
                nearest=port;
                best=distance;
            }
        }
        return nearest;
    }
}
