package cn.archipelago.mixin;

import cn.archipelago.IslandCombat;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ExperienceOrb.class)
abstract class ExperienceOrbMixin {
    // Reject before vanilla can merge disallowed awards into an existing combat orb.
    @Inject(method="award",at=@At("HEAD"),cancellable=true)
    private static void archipelago$filter(ServerLevel level,Vec3 pos,int amount,CallbackInfo ci){
        if(IslandCombat.restricted(level))ci.cancel();
    }

    @WrapMethod(method="playerTouch")
    private void archipelago$collect(Player player,Operation<Void> original){
        if(player instanceof ServerPlayer p && IslandCombat.restricted(p.serverLevel()))
            IslandCombat.pickup(p,()->original.call(p));
        else original.call(player);
    }
}
