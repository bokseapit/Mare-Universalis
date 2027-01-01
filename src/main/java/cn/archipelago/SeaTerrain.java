package cn.archipelago;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import com.mojang.serialization.MapCodec;
import java.util.stream.Stream;

/** One terrain definition shared by noise columns, biome selection and satellite structures. */
final class SeaTerrain extends BiomeSource {
    static final MapCodec<SeaTerrain> CODEC = Biome.CODEC.listOf().fieldOf("zones")
        .xmap(SeaTerrain::new, source -> source.zones);
    private final List<Holder<Biome>> zones;
    private volatile long seed;

    SeaTerrain(List<Holder<Biome>> zones) {
        if (zones.size()!=9) throw new IllegalArgumentException("Expected coast and eight ocean biomes");
        this.zones=List.copyOf(zones);
    }

    void bind(long worldSeed) { seed=worldSeed; }
    @Override protected MapCodec<? extends BiomeSource> codec() { return CODEC; }
    @Override protected Stream<Holder<Biome>> collectPossibleBiomes() { return zones.stream(); }

    private static final class BiomeCache {
        long seed = Long.MIN_VALUE;
        final long[] keys = new long[64];
        final int[] vals = new int[64];
        BiomeCache() { java.util.Arrays.fill(keys, Long.MIN_VALUE); }
    }
    private static final ThreadLocal<BiomeCache> BIOME_CACHE = ThreadLocal.withInitial(BiomeCache::new);

    @Override
    public Holder<Biome> getNoiseBiome(int x,int y,int z,Climate.Sampler sampler) {
        long s=seed;
        var cache=BIOME_CACHE.get();
        if(cache.seed!=s){java.util.Arrays.fill(cache.keys,Long.MIN_VALUE);cache.seed=s;}
        long k=(((long)x)<<32)|(z&0xffffffffL);
        int slot=((x*31)^z)&63;
        if(cache.keys[slot]==k)return zones.get(cache.vals[slot]);
        int v=zone(x*4,z*4,s);
        cache.keys[slot]=k;
        cache.vals[slot]=v;
        return zones.get(v);
    }

    static int zone(int x,int z,long seed) {
        var site=WorldChart.of(seed).at(x,z);
        int dx=site==null?0:x-site.x(),dz=site==null?0:z-site.z();
        if(site!=null && site.frontier() && dx*dx+dz*dz<=88*88)return 0;
        if(site!=null && site.capital()){
            int local=site.localX(dx,dz);dz=site.localZ(dx,dz);dx=local;
        }
        if(site!=null && ((site.capital() && Math.abs(dx)<102 && dz>=-96 && dz<96)
            || (!site.resource() && !site.frontier() && Math.abs(dx)<40 && dz>=-44 && dz<65))) return 0;
        int h=surface(x,z,seed);
        if (h>=62 || site!=null && Math.abs(dx)<=9 && Math.abs(dz)<=9) return 0;
        double temp=Math.sin(x*.0042+(seed&255)*.031)+.67*Math.cos(z*.0061)+.22*Math.sin((x-z)*.023);
        if(site!=null && site.kind()==10 && dx*dx+dz*dz<105*105) temp=2;
        if(h<38) return temp<-.8 ? 8 : temp>.6 ? 7 : 6;
        if(temp>1) return 1;
        if(temp>.32) return 2;
        if(temp< -1.5 && (site==null || Math.abs(dz)>96)) return 5;
        return temp<-.4 ? 4 : 3;
    }

    static long mix(long seed,int a,int b) {
        long v=seed+a*341873128712L+b*132897987541L;
        v=(v^(v>>>30))*0xbf58476d1ce4e5b9L;
        v=(v^(v>>>27))*0x94d049bb133111ebL;
        return v^(v>>>31);
    }

    static int surface(int x,int z,long seed) {
        int floor=38+(int)Math.round(7*Math.sin(.029*x+(seed&127))+5*Math.cos(.034*z)
            +3*Math.sin(.085*(x+z))+2*Math.cos(.13*x-.09*z));
        var site=WorldChart.of(seed).at(x,z);
        if(site==null) return floor;
        int dx=x-site.x(),dz=z-site.z();
        if(site.frontier()) {
            double distance=Math.hypot(dx,dz);
            if(distance<=88)return IslandLayout.PLAZA_Y;
            // A shallow indentation on the south coast opens the landing to boats.
            double inlet=Math.max(0,1-Math.abs(dx)/22.0)*Math.clamp((dz-88)/9.0,0,1);
            double slope=Math.clamp((distance-88)/34.0+inlet*.23,0,1);
            double blend=slope*slope*(3-2*slope);
            return (int)Math.round(IslandLayout.PLAZA_Y+(floor-IslandLayout.PLAZA_Y)*blend);
        }
        long noise=mix(seed,site.x(),site.z());
        if(site.capital()) return capital(site,site.localX(dx,dz),site.localZ(dx,dz),noise,floor);
        if(!site.resource()) {
            double edge=Math.clamp((128-Math.max(Math.abs(dx),Math.abs(dz)))/23.0,0,1);
            return (int)Math.round(floor+edge*(IslandLayout.town(dx,dz,noise)-floor));
        }
        int type=site.kind();
        double angle=(noise&1023)*.00614;
        double u=dx*Math.cos(angle)+dz*Math.sin(angle);
        double v=dz*Math.cos(angle)-dx*Math.sin(angle);
        double radius=36+((noise>>>10)&31);
        double stretch=.78+((noise>>>17)&7)*.055;
        double dist=Math.hypot(u*stretch,v/stretch);
        double heading=Math.atan2(v,u);
        double ripples=6*Math.sin(heading*(3+type%4))+3*Math.sin(.17*u+.11*v)+2*Math.cos(.29*v);
        double radial=radius+ripples-dist;
        double height=64+radial*.61;
        double ridge=5*Math.sin(u*.09+angle)*Math.cos(v*.12)+2*Math.sin(.21*(u-v));
        double peak=switch(type) {
            case 0,1,5,12 -> 103+ridge-.63*dist;
            case 6,10,13 -> 69+ridge*.4;
            case 7,11 -> 93+ridge-Math.abs(dist-26)*.83;
            default -> 80+ridge-dist*.23;
        };
        if(type==6 || type==10 || type==13) {
            height=Math.min(height,55+Math.hypot(u-24,v+12)*.56);
        }
        if(type==5 || type==11) height=Math.min(height,59+Math.hypot(u+26,v)*.75);
        // Large landforms stay at least 20 blocks from the cell boundary.
        double terrain=Math.min(height,peak);
        double r=Math.hypot(dx,dz);
        double cove=Math.hypot(u-35,v+9);
        switch(type) {
            case 1,8 -> terrain=Math.min(terrain,47+cove*.55);
            case 2,9 -> terrain=Math.min(terrain,50+Math.abs(u+10*Math.sin(v*.06))*.86+Math.max(0,24-v));
            case 4 -> terrain=Math.max(terrain,78-Math.hypot(u+32,v-24)*.42+ridge*.5);
            case 5 -> terrain=Math.max(terrain,86-Math.abs(Math.hypot(u+33,v-5)-14)*1.3);
            case 6,13 -> terrain=Math.min(terrain,52+Math.abs(u+25+7*Math.cos(.09*v))*1.22);
            case 7,11 -> terrain=Math.min(terrain,46+Math.abs(v+25+5*Math.cos(u*.11))*1.46);
            case 10 -> {
                double atoll=Math.hypot(dx,dz-8)+3.5*Math.sin(heading*3+angle)+ridge*.5;
                terrain=Math.max(terrain,65+ridge*.6-Math.abs(atoll-57)*.68);
                terrain=Math.min(terrain,47+Math.abs(atoll-31)*1.26);
            }
            case 12 -> terrain=Math.min(terrain,45+Math.min(Math.abs(v+32),Math.abs(v-37))*.95);
        }
        // A narrow low shelf softens the edge of the outer islands.
        if(r>86) terrain=Math.min(terrain,78-(r-86)*1.6);
        // Break up the shelf with rock stacks and low reefs, leaving a southern boat lane.
        if(dist>radius && Math.abs(dx)>12 && Math.hypot(dx,dz)<106) {
            for(int k=0;k<2+type%5;k++) {
                double phase=k*1.31+angle+((noise>>>(k*5))&15)*.045;
                double reef=Math.hypot(u-(radius+17)*Math.cos(phase),v-(radius+16)*Math.sin(phase));
                terrain=Math.max(terrain,65+((noise>>>(k*6))&7)-reef*1.6);
            }
        }
        terrain=Math.min(terrain,65+(76-dz)*.68);
        if(Math.abs(dx)<12 && dz>66) terrain=Math.min(terrain,61-(dz-66)*.6);
        if((type==2 || type==6 || type==9) && dx>=11 && dx<=23 && dz>=69)
            terrain=Math.min(terrain,59);
        if(Math.abs(dx)<17 && Math.abs(dz)<20) {
            double bank=Math.max(Math.abs(dx)-10,Math.abs(dz)-13);
            terrain=Math.max(terrain,65-1.5*Math.max(0,bank));
        }
        return Math.max(floor,(int)Math.floor(terrain));
    }

    static int capital(WorldChart.Site site,int x,int z,long noise,int floor) {
        int ax=Math.abs(x);
        // Four expansion parcels beyond the land gate, with a sloped edge into the hills.
        if(ax<=56 && z>=-228 && z<=-199)return 65;
        // Preserve the surveyed inner quays, including deep channels beside the ships.
        int core=ax<128 && Math.abs(z)<128 ? CapitalMap.of(site.style()).surface(x,z,floor) : floor;
        if(ax<=94 && z>=-90) return core;
        double phase=(noise&1023)*.00614;
        double side=217+((noise>>>12)&15)+13*Math.cos(.045*z+phase)+9*Math.sin(.081*z-x*.018);
        double north=232+((noise>>>18)&15)+11*Math.cos(x*.051+phase)+8*Math.sin(.13*x);
        // 2.11.7 Recede flanking headlands cleanly north of z=64 so capital harbor mouths open wide & never pinch ships!
        double cape=58+(x>0?1:-1)*8*Math.cos(phase)+7*Math.sin(x*.047+phase)+4*Math.cos(.13*x);
        double bay=108+Math.clamp((z-42)*.65,0,58)*(1.1+0.2*Math.sin(z*.09+phase));
        double cut=15*Math.sin(x*.06+z*.04+phase)+9*Math.sin(z*.113-x*.043);
        switch(site.style()) {
            case LAGOON,NEUTRAL -> {cape-=8; side+=13*Math.sin(z*.086); north+=14*Math.cos(x*.11);}
            case NORTHERN,FOUNDRY -> {cape+=4; north+=15;}
            case SAKURA,WINDMILL -> {cape+=x<0?4:-4; side+=9*Math.sin(z*.09);}
            case ASTRAL,CORSAIR -> {cape+=x<0?-6:6; north+=13*Math.cos(x*.041);}
            default -> cape+=4*Math.sin(x*.074);
        }
        double depth=Math.min(Math.min(north+z,side-ax),Math.min(cape-z,Math.max(ax-bay,-z-91)));
        depth=Math.min(depth,Math.min(397-ax+z+cut,310-ax-z+cut));
        depth=Math.max(depth,Math.min(196-ax,Math.min(z+205,Math.min(50-z,Math.max(ax-99,-z-91)))));
        double ridge=8+6*Math.sin(x*.067+phase)+4*Math.cos(z*.105)+4*Math.sin(z*.04+x*.05);
        int h=(int)Math.floor(Math.min(65+Math.max(0,ridge),65+depth*1.18));
        if(ax<=195 && z>=-205 && z<=47) {
            if(z<=-91 || ax>=98) return 65;
            return Math.max(core,Math.min(h,65));
        }
        // 2.11.7 Keep entire seaward harbor approach cleanly dredged down to navigable deep water!
        if(z>=54 && ax<=130) return Math.min(Math.max(core,Math.min(h,55)),55);
        if(z>=68 && ax<=195) return Math.min(Math.max(core,Math.min(h,55)),55);
        // Rounded rocky hinterland and clean recessed headlands.
        double rise=Math.max(0,Math.max(ax-195,Math.max(z-47,-205-z)));
        return Math.max(core,Math.min(h,65+(int)(rise*.58)));
    }
}
