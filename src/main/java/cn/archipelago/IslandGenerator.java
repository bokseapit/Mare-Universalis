package cn.archipelago;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;

final class IslandGenerator extends ChunkGenerator {
    static final MapCodec<IslandGenerator> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        BiomeSource.CODEC.fieldOf("biome_source").forGetter(IslandGenerator::getBiomeSource)
    ).apply(instance, IslandGenerator::new));

    private volatile long terrainSeed;

    @Override
    public net.minecraft.world.level.chunk.ChunkGeneratorStructureState createState(
            net.minecraft.core.HolderLookup<net.minecraft.world.level.levelgen.structure.StructureSet> lookup,
            RandomState random, long seed) {
        terrainSeed=seed;
        if(biomeSource instanceof SeaTerrain sea) sea.bind(seed);
        return super.createState(lookup,random,seed);
    }

    private int surface(int x,int z) {
        return SeaTerrain.surface(x,z,terrainSeed);
    }

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState WATER = Blocks.WATER.defaultBlockState();
    private static final BlockState BEDROCK = Blocks.BEDROCK.defaultBlockState();
    private static final BlockState STONE = Blocks.STONE.defaultBlockState();
    private static final BlockState DEEPSLATE = Blocks.DEEPSLATE.defaultBlockState();
    private static final BlockState SAND = Blocks.SAND.defaultBlockState();
    private static final BlockState SANDSTONE = Blocks.SANDSTONE.defaultBlockState();
    private static final BlockState GRASS = Blocks.GRASS_BLOCK.defaultBlockState();
    private static final BlockState DIRT = Blocks.DIRT.defaultBlockState();

    IslandGenerator(BiomeSource biomeSource) {
        super(biomeSource);
    }

    @Override
    protected MapCodec<IslandGenerator> codec() {
        return CODEC;
    }

    @Override
    public int getSeaLevel() {
        return IslandLayout.SEA_LEVEL;
    }

    @Override
    public int getMinY() {
        return -64;
    }

    @Override
    public int getGenDepth() {
        return 384;
    }

    @Override
    public CompletableFuture<ChunkAccess> fillFromNoise(
        Blender blender, RandomState random, StructureManager structures, ChunkAccess chunk
    ) {
        Heightmap floor = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
        Heightmap surface = chunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // Only fresh noise-stage chunks contain exclusively inert terrain and source water.
        // Keep the general ChunkAccess write path for upgrades and prefilled sections.
        int bottom=chunk.getMinBuildHeight();
        boolean fresh=chunk.getClass()==net.minecraft.world.level.chunk.ProtoChunk.class && !chunk.isUpgrading()
            && !chunk.getPersistedStatus().isOrAfter(net.minecraft.world.level.chunk.status.ChunkStatus.SURFACE);
        if(fresh)for(var section:chunk.getSections())if(!section.hasOnlyAir()){fresh=false;break;}
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int top = surface(chunk.getPos().getBlockX(x), chunk.getPos().getBlockZ(z));
                int ceiling=Math.max(top,getSeaLevel());
                if(fresh){
                    for(int y=bottom;y<=ceiling;y++){
                        chunk.getSection(chunk.getSectionIndex(y)).setBlockState(x,y&15,z,terrainBlockAt(y,top,bottom));
                    }
                    floor.update(x,top,z,terrainBlockAt(top,top,bottom));
                    surface.update(x,ceiling,z,terrainBlockAt(ceiling,top,bottom));
                    continue;
                }
                for (int y = bottom; y <= ceiling; y++) {
                    BlockState state = terrainBlockAt(y, top, chunk.getMinBuildHeight());
                    chunk.setBlockState(pos.set(x, y, z), state, false);
                    floor.update(x, y, z, state);
                    surface.update(x, y, z, state);
                }
            }
        }
        return CompletableFuture.completedFuture(chunk);
    }

    static BlockState terrainBlockAt(int y, int top, int bottom) {
        if (y > top) {
            return y <= IslandLayout.SEA_LEVEL ? WATER : AIR;
        }
        if (y == bottom) {
            return BEDROCK;
        }
        if (y >= top - 2) {
            if (top < 38) return y==top ? Blocks.GRAVEL.defaultBlockState() : STONE;
            if (top <= IslandLayout.SEA_LEVEL + 1) {
                return y == top ? SAND : SANDSTONE;
            }
            return y == top ? GRASS : DIRT;
        }
        return y < 0 ? DEEPSLATE : STONE;
    }

    @Override
    public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor height, RandomState random) {
        int top = surface(x, z);
        return (type.isOpaque().test(WATER) ? Math.max(top, getSeaLevel()) : top) + 1;
    }

    @Override
    public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor height, RandomState random) {
        int top = surface(x, z);
        int minY = height.getMinBuildHeight();
        BlockState[] column = new BlockState[height.getHeight()];
        for (int index = 0; index < column.length; index++) {
            column[index] = terrainBlockAt(minY + index, top, minY);
        }
        return new NoiseColumn(minY, column);
    }

    @Override
    public void applyCarvers(WorldGenRegion region, long seed, RandomState random, BiomeManager biomes,
        StructureManager structures, ChunkAccess chunk, GenerationStep.Carving step) {}

    @Override
    public void buildSurface(WorldGenRegion region, StructureManager structures, RandomState random, ChunkAccess chunk) {
        Habitat.grow(chunk,terrainSeed);
    }

    @Override
    public void spawnOriginalMobs(WorldGenRegion region) {
        var chunk=region.getCenter();
        var random=new net.minecraft.world.level.levelgen.WorldgenRandom(
            new net.minecraft.world.level.levelgen.LegacyRandomSource(0L));
        random.setDecorationSeed(region.getSeed(),chunk.getMinBlockX(),chunk.getMinBlockZ());
        var biome=region.getBiome(chunk.getMiddleBlockPosition(68));
        net.minecraft.world.level.NaturalSpawner.spawnMobsForChunkGeneration(region,biome,chunk,random);
    }

    @Override
    public void addDebugScreenInfo(List<String> info, RandomState random, BlockPos pos) {
        var site=WorldChart.of(terrainSeed).at(pos.getX(),pos.getZ());
        info.add("Harbor region: "+(site==null?"open sea":site.name()));
    }
}
