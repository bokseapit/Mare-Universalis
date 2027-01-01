package cn.archipelago;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.model.*;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.item.ItemProperties;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.*;

@EventBusSubscriber(modid="archipelago",value=Dist.CLIENT)
public final class IslandClient {
    private static final ModelLayerLocation FOLK_REGALIA = new ModelLayerLocation(
        ResourceLocation.fromNamespaceAndPath("archipelago","folk_regalia"),"main");
    private static final ModelLayerLocation ASTRAL_ROBE = new ModelLayerLocation(
        ResourceLocation.fromNamespaceAndPath("archipelago","astral_robe"),"main");
    private static final ResourceLocation CAPE_TEX = ResourceLocation.fromNamespaceAndPath("archipelago","textures/entity/regalia.png");
    private static final ResourceLocation ASTRAL_ROBE_TEX = ResourceLocation.fromNamespaceAndPath("archipelago","textures/entity/astral_robe.png");
    private static final ResourceLocation[] RESIDENT_SKINS = new ResourceLocation[48];
    static {
        for (int i = 0; i < RESIDENT_SKINS.length; i++) {
            RESIDENT_SKINS[i] = ResourceLocation.fromNamespaceAndPath("archipelago", "textures/entity/resident_" + i + ".png");
        }
    }

    @SubscribeEvent public static void clientSetup(FMLClientSetupEvent e){
        e.enqueueWork(() -> {
            var bow = Arsenal.HEAVY_LONGBOW.get();
            ItemProperties.register(bow, ResourceLocation.withDefaultNamespace("pull"),
                (stack, level, entity, seed) -> entity == null || entity.getUseItem() != stack
                    ? 0.0f : (stack.getUseDuration(entity) - entity.getUseItemRemainingTicks()) / 20.0f);
            ItemProperties.register(bow, ResourceLocation.withDefaultNamespace("pulling"),
                (stack, level, entity, seed) -> entity != null && entity.isUsingItem() && entity.getUseItem() == stack
                    ? 1.0f : 0.0f);
        });
    }
    @SubscribeEvent public static void companionScreen(RegisterMenuScreensEvent event) {
        event.register(CompanionMenu.TYPE.get(), CompanionScreen::new);
    }
    @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e){
        Controls.bind(e);
    }
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e){
        e.registerEntityRenderer(Folk.TYPE.get(),PersonRenderer::new);
        MonsterModels.renderers(e);
    }
    @SubscribeEvent public static void monsterLayers(EntityRenderersEvent.RegisterLayerDefinitions e){
        MonsterModels.layers(e);
        e.registerLayerDefinition(FOLK_REGALIA, FolkRegaliaLayer::layerDefinition);
        e.registerLayerDefinition(ASTRAL_ROBE, FolkRegaliaLayer::robeDefinition);
    }
    private static final class PersonRenderer extends HumanoidMobRenderer<Folk,PlayerModel<Folk>> {
        PersonRenderer(EntityRendererProvider.Context c){
            super(c,new PlayerModel<>(c.bakeLayer(ModelLayers.PLAYER),false),.48f);
            addLayer(new HumanoidArmorLayer<>(this,new HumanoidModel<>(c.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(c.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)),c.getModelManager()));
            addLayer(new CorsairHeadLayer<>(this));
            addLayer(new FolkRegaliaLayer(this, c.bakeLayer(FOLK_REGALIA), c.bakeLayer(ASTRAL_ROBE)));
        }
        @Override public boolean shouldShowName(Folk f) {
            if (!super.shouldShowName(f)) return false;
            int packed = f.getEntityData().get(Folk.AURA);
            double maxSq = (packed & 3) != 0 ? 44.0 * 44.0 : 28.0 * 28.0;
            return this.entityRenderDispatcher.distanceToSqr(f) <= maxSq;
        }
        @Override public ResourceLocation getTextureLocation(Folk f){
            int look = f.getEntityData().get(Folk.LOOK);
            if (look >= 0 && look < RESIDENT_SKINS.length) return RESIDENT_SKINS[look];
            return ResourceLocation.fromNamespaceAndPath("archipelago","textures/entity/resident_"+look+".png");
        }
    }

    /** Renders flowing faction capes, Astral occult long robes/hooded mantles/bell-sleeves, and Mystic arcane halos. */
    private static final class FolkRegaliaLayer extends RenderLayer<Folk, PlayerModel<Folk>> {
        private final ModelPart[] capes = new ModelPart[10];
        private final ModelPart astralCape;
        private final ModelPart[] rings = new ModelPart[3];
        private final ModelPart mantle;
        private final ModelPart hood;
        private final ModelPart robeSkirt;
        private final ModelPart sash;
        private final ModelPart leftSleeve;
        private final ModelPart rightSleeve;

        FolkRegaliaLayer(RenderLayerParent<Folk, PlayerModel<Folk>> parent, ModelPart root, ModelPart robeRoot){
            super(parent);
            for(int i=0;i<capes.length;i++) capes[i]=root.getChild("cape"+i);
            for(int i=0;i<rings.length;i++) rings[i]=root.getChild("ring"+i);
            this.astralCape = robeRoot.getChild("astral_cape");
            this.mantle = robeRoot.getChild("mantle");
            this.hood = robeRoot.getChild("hood");
            this.robeSkirt = robeRoot.getChild("robe_skirt");
            this.sash = robeRoot.getChild("sash");
            this.leftSleeve = robeRoot.getChild("left_sleeve");
            this.rightSleeve = robeRoot.getChild("right_sleeve");
        }

        static LayerDefinition layerDefinition(){
            MeshDefinition mesh = new MeshDefinition();
            var root = mesh.getRoot();
            for(int i=0;i<10;i++){
                root.addOrReplaceChild("cape"+i,
                    CubeListBuilder.create().texOffs(i%2*24,i/2*20).addBox(-5f,0f,-.5f,10f,16f,1f),
                    PartPose.offset(0f,.5f,2.5f));
            }
            // Three sparks, a segmented orbit, then a corona of alternating long and short rays.
            for(int i=0;i<3;i++){
                var ring=root.addOrReplaceChild("ring"+i,CubeListBuilder.create(),PartPose.offset(0,-5,7+i*.65f));
                int count=i==0?3:i==1?8:12;
                float radius=i==0?4.4f:i==1?6.6f:9f;
                for(int k=0;k<count;k++){
                    float a=k*Mth.TWO_PI/count;
                    float length=i==0?2.2f:i==1?4f:k%3==0?4.5f:2.2f;
                    ring.addOrReplaceChild("ray"+k,
                        CubeListBuilder.create().texOffs(2,108).addBox(-length/2,-.55f,-.5f,length,1.1f,1f),
                        PartPose.offsetAndRotation(Mth.cos(a)*radius,Mth.sin(a)*radius,0,0,0,i==2?a:a+Mth.HALF_PI));
                }
            }
            return LayerDefinition.create(mesh,64,128);
        }

        static LayerDefinition robeDefinition(){
            MeshDefinition mesh = new MeshDefinition();
            var root = mesh.getRoot();
            root.addOrReplaceChild("astral_cape",
                CubeListBuilder.create().texOffs(0, 0).addBox(-5.4f, 0f, -0.5f, 10.8f, 18.5f, 1f),
                PartPose.offset(0f, 0.2f, 2.6f));
            root.addOrReplaceChild("mantle",
                CubeListBuilder.create().texOffs(0, 20).addBox(-5.6f, -0.4f, -2.9f, 11.2f, 5.2f, 5.8f),
                PartPose.offset(0f, 0f, 0f));
            // Open-front pointed mystic hood framing the head without blocking the face
            root.addOrReplaceChild("hood",
                CubeListBuilder.create()
                    .texOffs(0, 14).addBox(-4.6f, -8.8f, -4.5f, 9.2f, 1.4f, 9.2f)
                    .texOffs(0, 14).addBox(-4.6f, -7.4f, 3.6f, 9.2f, 7.6f, 1.2f)
                    .texOffs(18, 14).addBox(-4.6f, -7.4f, -4.4f, 1.2f, 7.6f, 8.2f)
                    .texOffs(18, 14).addBox(3.4f, -7.4f, -4.4f, 1.2f, 7.6f, 8.2f)
                    .texOffs(24, 14).addBox(-3.0f, -7.0f, 4.7f, 6.0f, 5.8f, 2.4f),
                PartPose.offset(0f, 0f, 0f));
            root.addOrReplaceChild("robe_skirt",
                CubeListBuilder.create()
                    .texOffs(0, 32).addBox(-4.6f, 0f, -2.6f, 9.2f, 11.4f, 5.2f),
                PartPose.offset(0f, 11.1f, 0f));
            root.addOrReplaceChild("sash",
                CubeListBuilder.create().texOffs(34, 0).addBox(-1.6f, 0.5f, -2.95f, 3.2f, 18.5f, 0.6f),
                PartPose.offset(0f, 0f, 0f));
            root.addOrReplaceChild("left_sleeve",
                CubeListBuilder.create().texOffs(0, 48).addBox(-1.5f, 1.5f, -2.5f, 5.0f, 9.2f, 5.0f),
                PartPose.offset(0f, 0f, 0f));
            root.addOrReplaceChild("right_sleeve",
                CubeListBuilder.create().texOffs(24, 48).addBox(-3.5f, 1.5f, -2.5f, 5.0f, 9.2f, 5.0f),
                PartPose.offset(0f, 0f, 0f));
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        public void render(PoseStack poses, MultiBufferSource buffers, int light, Folk f,
                           float walk, float amount, float partialTick, float age, float yaw, float pitch){
            if(f.isInvisible())return;
            // 2.4.1 Cull distant regalia/halos (>44b) to slash GPU RenderType state switches in dense capitals
            var cam = net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
            if(cam.distanceToSqr(f.getX(), f.getY(), f.getZ()) > 44.0 * 44.0) return;
            int packed = f.getEntityData().get(Folk.AURA);
            int flags = packed & 0x3;
            if(flags == 0)return;
            int styleIdx = Math.clamp((packed >> 4) & 0x0f, 0, capes.length - 1);
            boolean astralCapeStyle = styleIdx == IslandLayout.HarborStyle.ASTRAL.ordinal();
            // 2.0.0 Keep Astral Order's flowing cape (no long robe/hood/skirt/sleeves)
            if((flags & 1) != 0){
                poses.pushPose();
                getParentModel().body.translateAndRotate(poses);
                float sway = 0.16f + Math.min(0.68f, amount * 0.74f) + Mth.sin(age * 0.12f) * 0.05f;
                if(astralCapeStyle){
                    astralCape.xRot = sway;
                    astralCape.render(poses, buffers.getBuffer(RenderType.entityCutoutNoCull(ASTRAL_ROBE_TEX)),
                        light, OverlayTexture.NO_OVERLAY, 0xffeae2ff);
                }else{
                    var cape=capes[styleIdx];
                    cape.xRot = sway;
                    cape.render(poses, buffers.getBuffer(RenderType.entityCutoutNoCull(CAPE_TEX)),
                        light, OverlayTexture.NO_OVERLAY, 0xffffffff);
                }
                poses.popPose();
            }
            if((flags & 2) != 0){
                poses.pushPose();
                getParentModel().body.translateAndRotate(poses);
                poses.translate(0f, Mth.sin(age * 0.14f) * 0.04f, 0f);
                int rank=Math.max(1,(packed>>>8)&3);
                int path=(packed>>>10)-1;
                int tint=path>=0 && path<Arcana.PATHS.length ? 0xff000000|Arcana.PATHS[path].color() : 0xffb896ff;
                var glow=buffers.getBuffer(RenderType.eyes(CAPE_TEX));
                for(int i=0;i<rank;i++){
                    rings[i].zRot=age*(i==0?.035f:i==1?-.019f:.012f)%Mth.TWO_PI;
                    rings[i].render(poses,glow,0xF000F0,OverlayTexture.NO_OVERLAY,
                        i==2?0xffffd06a:i==1?0xffe1f6ff:tint);
                }
                poses.popPose();
            }
        }
    }
}
