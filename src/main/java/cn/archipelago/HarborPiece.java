package cn.archipelago;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceSerializationContext;

final class HarborPiece extends StructurePiece {
    private final IslandLayout.HarborStyle style;
    private final long appearanceSeed;
    private final int ox,oz;

    static boolean intersects(WorldChart.Site s,int x,int z) {
        int r=s.capital()?256:108;
        return x<=s.x()+r && x+127>=s.x()-r && z<=s.z()+r && z+127>=s.z()-r;
    }
    private static BoundingBox box(WorldChart.Site s,int x,int z) {
        int r=s.capital()?256:108;
        return new BoundingBox(Math.max(x,s.x()-r),12,Math.max(z,s.z()-r),
            Math.min(x+127,s.x()+r),142,Math.min(z+127,s.z()+r));
    }
    HarborPiece(WorldChart.Site s,long seed,int x,int z) {
        super(Archipelago.HARBOR_PIECE.get(),0,box(s,x,z));
        this.style=s.style();
        this.appearanceSeed=seed;
        this.ox=s.x(); this.oz=s.z();
    }

    HarborPiece(CompoundTag tag) {
        super(Archipelago.HARBOR_PIECE.get(), tag);
        this.style = IslandLayout.HarborStyle.CODEC.byName(tag.getString("Style"), IslandLayout.HarborStyle.NEUTRAL);
        this.appearanceSeed = tag.getLong("Appearance");
        ox=tag.getInt("ChartX"); oz=tag.getInt("ChartZ");
    }

    @Override
    protected void addAdditionalSaveData(StructurePieceSerializationContext context, CompoundTag tag) {
        tag.putString("Style", style.getSerializedName());
        tag.putLong("Appearance", appearanceSeed);
        tag.putInt("ChartX",ox);tag.putInt("ChartZ",oz);
    }

    @Override
    public void postProcess(WorldGenLevel level, StructureManager structures, ChunkGenerator generator,
        RandomSource chunkRandom, BoundingBox clip, ChunkPos chunk, BlockPos position) {
        var site=WorldChart.of(appearanceSeed).at(ox,oz);
        if(site==null || site.x()!=ox || site.z()!=oz || site.style()!=style)return;
        var plan=plan(site,appearanceSeed);
        boolean market=site.kind()==2;
        plan.emitWorld(clip, (x, y, z, state) -> {
            var pos = new BlockPos(x, y, z);
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
            if(state.is(Blocks.DARK_OAK_WALL_SIGN))BankHall.label(level,pos,plan);
            if(state.is(Blocks.CHEST) && !Underground.vault(site,pos)
                && RealEstate.insideResidenceSlot(site,appearanceSeed,x+0.5,y,z+0.5)<0) {
                RandomizableContainer.setBlockEntityLootTable(level,chunkRandom,pos,BuiltInLootTables.BURIED_TREASURE);
            }
            // Each marker belongs to exactly one chunk in the clipped structure.
            if(market && z==oz-3 && Math.abs(x-ox)==4 &&
                    (state.is(Blocks.CARTOGRAPHY_TABLE) || state.is(Blocks.COMPOSTER))) {
                var trader=new Villager(net.minecraft.world.entity.EntityType.VILLAGER,level.getLevel());
                trader.setVillagerData(trader.getVillagerData().setProfession(x>ox
                    ? VillagerProfession.CARTOGRAPHER : VillagerProfession.FARMER));
                trader.moveTo(x+.5,y,z+1.5,0,0);
                // Retain the assigned profession while the job-site POI loads.
                trader.setVillagerXp(1);
                trader.setPersistenceRequired();
                level.addFreshEntityWithPassengers(trader);
            }
        });
    }

    private record Key(long seed,int x,int z) {}
    private static final java.util.Map<Key,java.lang.ref.SoftReference<HarborPlan>> PLANS=
        new java.util.LinkedHashMap<>(16,.75f,true);
    static synchronized HarborPlan plan(WorldChart.Site site,long seed) {
        Key key=new Key(seed,site.x(),site.z());
        var ref=PLANS.get(key);
        HarborPlan plan=ref==null?null:ref.get();
        if(plan==null) {
            plan=new HarborPlan(site,seed);
            PLANS.put(key,new java.lang.ref.SoftReference<>(plan));
            if(PLANS.size()>12) PLANS.remove(PLANS.keySet().iterator().next());
        }
        return plan;
    }
}
