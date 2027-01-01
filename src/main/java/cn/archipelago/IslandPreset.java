package cn.archipelago;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.presets.WorldPreset;

public final class IslandPreset {
    static final ResourceKey<WorldPreset> KEY = ResourceKey.create(Registries.WORLD_PRESET,
        ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "islands"));

    public static boolean matches(Holder<WorldPreset> preset) {
        return preset != null && preset.is(KEY);
    }
}
