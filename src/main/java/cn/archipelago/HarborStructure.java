package cn.archipelago;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureType;

final class HarborStructure extends Structure {
    static final MapCodec<HarborStructure> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
        settingsCodec(instance),
        IslandLayout.HarborStyle.CODEC.fieldOf("style").forGetter(structure -> structure.style)
    ).apply(instance, HarborStructure::new));

    private final IslandLayout.HarborStyle style;

    HarborStructure(StructureSettings settings, IslandLayout.HarborStyle style) {
        super(settings);
        this.style = style;
    }

    @Override
    protected Optional<GenerationStub> findGenerationPoint(GenerationContext context) {
        if (!(context.chunkGenerator() instanceof IslandGenerator)) {
            return Optional.empty();
        }
        // The engine looks for starts within eight chunks. Use non-overlapping
        // eight-chunk tiles so even the far wall has a local structure start.
        int x=context.chunkPos().getMinBlockX(),z=context.chunkPos().getMinBlockZ();
        var chart=WorldChart.of(context.seed());
        var sites=chart.tile(x>>7,z>>7).stream()
            .filter(s->!s.frontier() && HarborPiece.intersects(s,x,z)).toList();
        if(sites.isEmpty() || sites.getFirst().style()!=style) return Optional.empty();
        return Optional.of(new GenerationStub(new BlockPos(x+8,65,z+8), pieces -> {
            for(var site:sites) pieces.addPiece(new HarborPiece(site,context.seed(),x,z));
        }));
    }

    @Override
    public StructureType<?> type() {
        return Archipelago.HARBOR.get();
    }
}
