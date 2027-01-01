package cn.archipelago.mixin;

import cn.archipelago.SailRenderer;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.gui.Gui;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Gui.class)
abstract class HealthHudMixin {
    // Feed the combined reserve into vanilla's heart count before it lays out health and armor rows.
    @ModifyExpressionValue(method = "renderHealthLevel", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/player/Player;getAbsorptionAmount()F"))
    private float archipelago$displayShieldHearts(float absorption) {
        return SailRenderer.displayedAbsorption(absorption);
    }
}
