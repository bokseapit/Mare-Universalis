package cn.archipelago.mixin;

import cn.archipelago.Archipelago;
import dev.ryanhcode.sable.network.udp.SableUDPServer;
import dev.ryanhcode.sable.sublevel.system.SubLevelTrackingSystem;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Send pose snapshots in the same ordered stream as Sable's plot creation and removal. */
@Mixin(value=SubLevelTrackingSystem.class, remap=false)
abstract class SableTrackingOrderMixin {
    @Redirect(method="sendMovementUpdates", at=@At(value="INVOKE", remap=false,
        target="Ldev/ryanhcode/sable/network/udp/SableUDPServer;isConnectedTo(Lnet/minecraft/server/level/ServerPlayer;)Z"))
    private boolean archipelago$orderSnapshots(SableUDPServer udp, ServerPlayer player) {
        return !Archipelago.usesArchipelagoWorld(player.serverLevel().getServer()) && udp.isConnectedTo(player);
    }
}
