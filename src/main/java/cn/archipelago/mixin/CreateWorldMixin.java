package cn.archipelago.mixin;

import cn.archipelago.IslandPreset;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(CreateWorldScreen.class)
abstract class CreateWorldMixin {
    // Only fresh creation, after datapack loading. Recreate and reload retain their choices.
    @ModifyArg(method = "openFresh", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/client/Minecraft;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V"), index = 0)
    private static Screen archipelago$chooseIslands(Screen screen) {
        if (screen instanceof CreateWorldScreen create) {
            var state = create.getUiState();
            state.getNormalPresetList().stream().filter(entry -> IslandPreset.matches(entry.preset()))
                .findFirst().ifPresent(state::setWorldType);
        }
        return screen;
    }
}
