package cn.archipelago;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ArmorMaterial;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

// ArmorItem skips CustomHeadLayer. Render the item's
// baked crown and brim with the same head transform used for ordinary headwear.
@EventBusSubscriber(modid="archipelago",value=Dist.CLIENT)
final class CorsairHeadLayer<T extends LivingEntity> extends RenderLayer<T, PlayerModel<T>> {
    CorsairHeadLayer(RenderLayerParent<T,PlayerModel<T>> parent) {
        super(parent);
    }

    // The original flat visor covers both eyes. Keep it only on renderers without
    // our head layer (e.g. armor stands).
    @SubscribeEvent
    public static void helmetLining(RegisterClientExtensionsEvent event) {
        var lining = new IClientItemExtensions() {
            @Override public int getArmorLayerTintColor(ItemStack stack, LivingEntity entity,
                    ArmorMaterial.Layer layer, int index, int fallback) {
                if (entity instanceof Player || entity instanceof Folk) return 0;
                return IClientItemExtensions.super.getArmorLayerTintColor(stack, entity, layer, index, fallback);
            }
        };
        for (int rank = 1; rank <= 4; rank++) {
            var path = FactionGear.prefix("corsair", rank) + "_helmet";
            event.registerItem(lining, BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, path)));
        }
    }

    @SubscribeEvent
    public static void players(EntityRenderersEvent.AddLayers event) {
        for (var skin : event.getSkins()) {
            if (event.getSkin(skin) instanceof PlayerRenderer renderer)
                renderer.addLayer(new CorsairHeadLayer<>(renderer));
        }
    }

    @Override
    public void render(PoseStack pose, MultiBufferSource buffers, int light, T wearer,
                       float swing, float amount, float partial, float age, float yaw, float pitch) {
        var stack = wearer.getItemBySlot(EquipmentSlot.HEAD);
        if (!(stack.getItem() instanceof FactionGear.CulturalArmor armor)
                || armor.getEquipmentSlot() != EquipmentSlot.HEAD
                || !"corsair".equals(armor.trait.id())) return;
        pose.pushPose();
        getParentModel().head.translateAndRotate(pose);
        pose.translate(0, -.25, 0);
        pose.mulPose(Axis.YP.rotationDegrees(180));
        pose.scale(.625f, -.625f, -.625f);
        Minecraft.getInstance().getItemRenderer().renderStatic(wearer, stack, ItemDisplayContext.HEAD,
                false, pose, buffers, wearer.level(), light, OverlayTexture.NO_OVERLAY, wearer.getId());
        pose.popPose();
    }
}
