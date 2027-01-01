package cn.archipelago;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.structure.StructureType;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePieceType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import java.util.function.Supplier;
import net.minecraft.server.level.ServerLevel;

@Mod(Archipelago.ID)
public final class Archipelago {
    public static boolean usesArchipelagoWorld(net.minecraft.server.MinecraftServer server) {
        var overworld=server.overworld();
        return overworld!=null && overworld.getChunkSource().getGenerator() instanceof IslandGenerator;
    }

    public static final String ID = "archipelago";

    private static final DeferredRegister<MapCodec<? extends ChunkGenerator>> GENERATORS =
        DeferredRegister.create(Registries.CHUNK_GENERATOR, ID);
    private static final DeferredRegister<StructureType<?>> STRUCTURES =
        DeferredRegister.create(Registries.STRUCTURE_TYPE, ID);
    private static final DeferredRegister<StructurePieceType> PIECES =
        DeferredRegister.create(Registries.STRUCTURE_PIECE, ID);

    private static final DeferredRegister<MapCodec<? extends net.minecraft.world.level.biome.BiomeSource>> SOURCES =
        DeferredRegister.create(Registries.BIOME_SOURCE, ID);

    static { SOURCES.register("seas", () -> SeaTerrain.CODEC); }
    static { GENERATORS.register("islands", () -> IslandGenerator.CODEC); }
    static final Supplier<StructureType<HarborStructure>> HARBOR = STRUCTURES.register("harbor", () -> () -> HarborStructure.CODEC);
    static final Supplier<StructurePieceType> HARBOR_PIECE = PIECES.register("harbor", () -> (StructurePieceType.ContextlessType) HarborPiece::new);

    public Archipelago(IEventBus bus) {
        CompanionMenu.register(bus);
        FactionGear.install(bus);
        Arsenal.install(bus);
        Firearms.install(bus);
        Relics.install(bus);
        OccultItems.install(bus);
        MaritimeItems.install(bus);
        Folk.install(bus);
        CustomMonsters.install(bus);
        Rig.install(bus);
        HarborMusic.install(bus);
        bus.addListener(Bulletin::register);
        NeoForge.EVENT_BUS.addListener(Bulletin::commands);
        NeoForge.EVENT_BUS.addListener(Campaign::combat);
        IslandCombat.install();
        Sparring.install();
        NeoForge.EVENT_BUS.addListener(HarborBank::interact);
        NeoForge.EVENT_BUS.addListener(Monsters::onFinalizeSpawn);
        NeoForge.EVENT_BUS.addListener(Monsters::onJoinLevel);

        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, Monsters::onDeath);
        NeoForge.EVENT_BUS.addListener(Monsters::onDrops);
        NeoForge.EVENT_BUS.addListener(Reefs::interact);
        NeoForge.EVENT_BUS.addListener(Arcana::tickPlayer);
        NeoForge.EVENT_BUS.addListener(MysticCombat::onLeaveLevel);
        NeoForge.EVENT_BUS.addListener(AbyssalCult::onBossLeaveLevel);
        NeoForge.EVENT_BUS.addListener(Arcana::onDamage);
        NeoForge.EVENT_BUS.addListener(Arcana::onHeal);
        NeoForge.EVENT_BUS.addListener(ArcanaSkills::shieldBlock);
        NeoForge.EVENT_BUS.addListener(ArcanaSkills::critical);
        NeoForge.EVENT_BUS.addListener(ArcanaSkills::tick);
        NeoForge.EVENT_BUS.addListener(Admiralty::interact);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, Shipyard::onRightClickBlock);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, Shipyard::onBlockBreak);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, Shipyard::onBlockPlace);
        NeoForge.EVENT_BUS.addListener(RealEstate::onBlockInteract);
        NeoForge.EVENT_BUS.addListener(RealEstate::onContainerClose);
        NeoForge.EVENT_BUS.addListener(RealEstate::onBlockPlace);
        NeoForge.EVENT_BUS.addListener(RealEstate::onBlockBreak);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, RealEstate::onLivingDamage);
        NeoForge.EVENT_BUS.addListener(RealEstate::onNpcDeath);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, TownRepair::onBlockPlace);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, TownRepair::onBlockBreak);
        NeoForge.EVENT_BUS.addListener(TownRepair::onExplosion);
        NeoForge.EVENT_BUS.addListener(Salvage::interact);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGH, Tournaments::onPreparationDamage);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, Tournaments::onDamage);
        NeoForge.EVENT_BUS.addListener(Tournaments::onItemToss);
        NeoForge.EVENT_BUS.addListener(Tournaments::onPlayerLogin);
        NeoForge.EVENT_BUS.addListener(Tournaments::onPlayerLogout);
        NeoForge.EVENT_BUS.addListener(Tournaments::onPlayerChangedDimension);
        NeoForge.EVENT_BUS.addListener(Tournaments::onServerStopping);
        NeoForge.EVENT_BUS.addListener(RealEstate::onPlayerRespawn);
        NeoForge.EVENT_BUS.addListener(RealEstate::onPlayerChangedDimension);
        NeoForge.EVENT_BUS.addListener(Navigation::onPlayerLogout);
        NeoForge.EVENT_BUS.addListener(Navigation::onPlayerChangedDimension);
        NeoForge.EVENT_BUS.addListener(Settlements::tick);
        NeoForge.EVENT_BUS.addListener(Realms::commands);
        NeoForge.EVENT_BUS.addListener(Origin::onPlayerLogin);
        NeoForge.EVENT_BUS.addListener(Origin::onPlayerRespawn);
        SOURCES.register(bus);
        GENERATORS.register(bus);
        STRUCTURES.register(bus);
        PIECES.register(bus);
        NeoForge.EVENT_BUS.addListener(Archipelago::createSpawn);
    }

    private static void createSpawn(LevelEvent.CreateSpawnPosition event) {
        if (event.getLevel() instanceof ServerLevel level
            && level.getChunkSource().getGenerator() instanceof IslandGenerator) {
            var start=WorldChart.of(level.getSeed()).capitals.getFirst();
            event.getSettings().setSpawn(new BlockPos(start.dockX(), IslandLayout.PLAZA_Y + 1, start.landing()), start.yaw());
            event.setCanceled(true);
        }
    }
}

