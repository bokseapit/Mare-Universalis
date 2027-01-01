package cn.archipelago;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.List;
import java.util.function.Function;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@OnlyIn(Dist.CLIENT)
final class MonsterModels {
    private static final ModelLayerLocation STONE_COLOSSUS = layer("stone_colossus");
    private static final ModelLayerLocation MIST_WRAITH = layer("mist_wraith");
    private static final ModelLayerLocation REEF_DRAKE = layer("reef_drake");
    private static final ModelLayerLocation ABYSS_SERPENT = layer("abyss_serpent");
    private static final ModelLayerLocation TIDE_TITAN = layer("tide_titan");
    private static final ModelLayerLocation STORM_RAY = layer("storm_ray");
    private static final ModelLayerLocation ABYSSAL_CULTIST = layer("abyssal_cultist");
    private static final ModelLayerLocation ABYSSAL_LEVIATHAN = layer("abyssal_leviathan");
    private static final ModelLayerLocation KRAKEN_MAW = layer("kraken_maw");
    private static final ModelLayerLocation FROST_WHALE = layer("frost_whale");
    private static final ModelLayerLocation ABYSSAL_HYDRA = layer("abyssal_hydra");

    static void layers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(STONE_COLOSSUS, StoneColossusModel::layerDefinition);
        event.registerLayerDefinition(MIST_WRAITH, MistWraithModel::layerDefinition);
        event.registerLayerDefinition(REEF_DRAKE, ReefDrakeModel::layerDefinition);
        event.registerLayerDefinition(ABYSS_SERPENT, AbyssSerpentModel::layerDefinition);
        event.registerLayerDefinition(TIDE_TITAN, TideTitanModel::layerDefinition);
        event.registerLayerDefinition(STORM_RAY, StormRayModel::layerDefinition);
        event.registerLayerDefinition(ABYSSAL_CULTIST, AbyssalCultistModel::layerDefinition);
        event.registerLayerDefinition(ABYSSAL_LEVIATHAN, AbyssalLeviathanModel::layerDefinition);
        event.registerLayerDefinition(KRAKEN_MAW, KrakenMawModel::layerDefinition);
        event.registerLayerDefinition(FROST_WHALE, FrostWhaleModel::layerDefinition);
        event.registerLayerDefinition(ABYSSAL_HYDRA, AbyssalHydraModel::layerDefinition);
    }

    static void renderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(CustomMonsters.STONE_COLOSSUS.get(),
            renderer(STONE_COLOSSUS, StoneColossusModel::new, "stone_colossus", 4, 0.68f));
        event.registerEntityRenderer(CustomMonsters.MIST_WRAITH.get(),
            renderer(MIST_WRAITH, MistWraithModel::new, "mist_wraith", 3, 0.52f));
        event.registerEntityRenderer(CustomMonsters.REEF_DRAKE.get(),
            renderer(REEF_DRAKE, ReefDrakeModel::new, "reef_drake", 2, 0.66f));
        event.registerEntityRenderer(CustomMonsters.ABYSS_SERPENT.get(),
            renderer(ABYSS_SERPENT, AbyssSerpentModel::new, "abyss_serpent", 2, 0.66f));
        event.registerEntityRenderer(CustomMonsters.TIDE_TITAN.get(),
            renderer(TIDE_TITAN, TideTitanModel::new, "tide_titan", 2, 0.7f));
        event.registerEntityRenderer(CustomMonsters.STORM_RAY.get(),
            renderer(STORM_RAY, StormRayModel::new, "storm_ray", 1, 0.8f));
        event.registerEntityRenderer(CustomMonsters.ABYSSAL_CULTIST.get(),
            renderer(ABYSSAL_CULTIST, AbyssalCultistModel::new, "abyssal_cultist", 3, 0.56f));
        event.registerEntityRenderer(CustomMonsters.ABYSSAL_LEVIATHAN.get(),
            renderer(ABYSSAL_LEVIATHAN, AbyssalLeviathanModel::new, "abyssal_leviathan", 1, 1.45f));
        event.registerEntityRenderer(CustomMonsters.KRAKEN_MAW.get(),
            renderer(KRAKEN_MAW, KrakenMawModel::new, "kraken_maw", 1, 1.35f));
        event.registerEntityRenderer(CustomMonsters.FROST_WHALE.get(),
            renderer(FROST_WHALE, FrostWhaleModel::new, "frost_whale", 1, 1.50f));
        event.registerEntityRenderer(CustomMonsters.ABYSSAL_HYDRA.get(),
            renderer(ABYSSAL_HYDRA, AbyssalHydraModel::new, "abyssal_hydra", 1, 1.40f));
    }

    private MonsterModels() {}

    private static ModelLayerLocation layer(String id) {
        return new ModelLayerLocation(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, id), "main");
    }

    private static PartDefinition box(PartDefinition parent, String name, PartPose pose, int u, int v,
                                      float x, float y, float z, float w, float h, float d) {
        return parent.addOrReplaceChild(name, CubeListBuilder.create().texOffs(u, v).addBox(x, y, z, w, h, d), pose);
    }

    private static PartDefinition shell(PartDefinition parent, String name, PartPose pose, int u, int v,
                                        float x, float y, float z, float w, float h, float d) {
        return parent.addOrReplaceChild(name, CubeListBuilder.create().texOffs(u, v)
            .addBox(x, y, z, w, h, d, new CubeDeformation(0.18f)), pose);
    }

    private static <T extends CustomMonsters.ArchipelagoMonster> EntityRendererProvider<T> renderer(
        ModelLayerLocation layer, Function<ModelPart, MonsterModel<T>> model, String id, int variants, float shadow
    ) {
        return context -> new MonsterRenderer<>(context, model.apply(context.bakeLayer(layer)), id, variants, shadow);
    }

    private abstract static class MonsterModel<T extends CustomMonsters.ArchipelagoMonster>
        extends HierarchicalModel<T> {
        private final ModelPart root;
        private final List<ModelPart> parts;
        private final List<ModelPart> lights;

        MonsterModel(ModelPart root, String... lights) {
            this.root = root;
            this.parts = root.getAllParts().toList();
            this.lights = java.util.Arrays.stream(lights).map(this::part).toList();
        }

        final ModelPart part(String name) {
            return getAnyDescendantWithName(name).orElseThrow();
        }

        @Override
        public final ModelPart root() {
            return root;
        }

        @Override
        public final void setupAnim(T entity, float walk, float amount, float age, float yaw, float pitch) {
            parts.forEach(ModelPart::resetPose);
            animate(walk, Mth.clamp(amount, 0, 1), age, yaw, pitch);
        }

        final float attack() {
            return Mth.sin(Mth.clamp(attackTime, 0, 1) * Mth.PI);
        }

        abstract void animate(float walk, float amount, float age, float yaw, float pitch);
    }

    private static final class MonsterRenderer<T extends CustomMonsters.ArchipelagoMonster>
        extends MobRenderer<T, MonsterModel<T>> {
        private final ResourceLocation[] textures;

        MonsterRenderer(EntityRendererProvider.Context context, MonsterModel<T> model, String id,
                        int variants, float shadow) {
            super(context, model, shadow);
            textures = new ResourceLocation[variants];
            for (int index = 0; index < variants; index++) {
                textures[index] = ResourceLocation.fromNamespaceAndPath(
                    Archipelago.ID, "textures/entity/monster/" + id + "_" + index + ".png");
            }
            addLayer(new RenderLayer<T, MonsterModel<T>>(this) {
                @Override
                public void render(PoseStack poses, MultiBufferSource buffers, int light, T entity,
                                   float walk, float amount, float partialTick, float age, float yaw, float pitch) {
                    if (entity.isInvisible()) return;
                    // Keep parent transforms active while drawing just the luminous cubes.
                    model.parts.forEach(part -> part.skipDraw = true);
                    model.lights.forEach(part -> part.skipDraw = false);
                    try {
                        model.renderToBuffer(poses, buffers.getBuffer(RenderType.eyes(getTextureLocation(entity))),
                            0xF000F0, OverlayTexture.NO_OVERLAY);
                    } finally {
                        model.parts.forEach(part -> part.skipDraw = false);
                    }
                }
            });
        }

        @Override
        public ResourceLocation getTextureLocation(T entity) {
            int variant = entity.variant();
            return textures[variant >= 0 && variant < textures.length ? variant : 0];
        }
    }

    private static final class StoneColossusModel extends MonsterModel<CustomMonsters.StoneColossus> {
        private final ModelPart head = part("head");
        private final ModelPart leftLeg = part("left_leg");
        private final ModelPart rightLeg = part("right_leg");
        private final ModelPart leftArm = part("left_arm");
        private final ModelPart rightArm = part("right_arm");
        private final ModelPart leftGauntlet = part("left_gauntlet");
        private final ModelPart rightGauntlet = part("right_gauntlet");
        private final ModelPart body = part("body");

        StoneColossusModel(ModelPart root) {
            super(root, "core", "visor");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition body = box(root, "body", PartPose.offset(0f, 7f, 0f),
                0, 0, -6f, -10f, -4f, 12f, 12f, 8f);
            PartDefinition coreMount = box(body, "core_mount", PartPose.offset(0f, -4f, -4f),
                48, 46, -3f, -3f, -2f, 6f, 6f, 2f);
            box(coreMount, "core", PartPose.offset(0f, 0f, -2f),
                52, 41, -2f, -2f, -1f, 4f, 4f, 1f);
            PartDefinition head = box(body, "head", PartPose.offset(0f, -10f, 0f),
                32, 21, -4f, -7f, -3f, 8f, 7f, 6f);
            box(head, "visor", PartPose.offset(0f, -4f, -3f),
                0, 53, -3f, -1f, -1f, 6f, 2f, 1f);
            box(head, "left_horn", PartPose.offsetAndRotation(3f, -6f, 0f, 0f, 0f, 0.46f),
                52, 34, -1f, -4f, -1f, 2f, 5f, 2f);
            PartDefinition leftArm = box(body, "left_arm", PartPose.offset(8f, -7f, 0f),
                0, 32, -3f, -2f, -3f, 6f, 10f, 6f);
            box(leftArm, "left_pauldron", PartPose.ZERO,
                0, 20, -4f, -2f, -4f, 8f, 4f, 8f);
            PartDefinition leftGauntlet = shell(leftArm, "left_gauntlet", PartPose.offset(0f, 6f, 0f),
                24, 46, -3f, 0f, -3f, 6f, 7f, 6f);
            box(leftGauntlet, "left_knuckles", PartPose.ZERO,
                0, 48, -3f, 2f, -4f, 6f, 3f, 2f);
            PartDefinition leftLeg = box(root, "left_leg", PartPose.offset(3.25f, 9f, 0f),
                40, 0, -3f, 0f, -3f, 6f, 15f, 6f);
            shell(leftLeg, "left_boot", PartPose.offset(0f, 14f, 0f),
                24, 34, -3f, -3f, -5f, 6f, 4f, 8f);
            box(head, "right_horn", PartPose.offsetAndRotation(-3f, -6f, 0f, 0f, 0f, -0.46f),
                52, 34, -1f, -4f, -1f, 2f, 5f, 2f);
            PartDefinition rightArm = box(body, "right_arm", PartPose.offset(-8f, -7f, 0f),
                0, 32, -3f, -2f, -3f, 6f, 10f, 6f);
            box(rightArm, "right_pauldron", PartPose.ZERO,
                0, 20, -4f, -2f, -4f, 8f, 4f, 8f);
            PartDefinition rightGauntlet = shell(rightArm, "right_gauntlet", PartPose.offset(0f, 6f, 0f),
                24, 46, -3f, 0f, -3f, 6f, 7f, 6f);
            box(rightGauntlet, "right_knuckles", PartPose.ZERO,
                0, 48, -3f, 2f, -4f, 6f, 3f, 2f);
            PartDefinition rightLeg = box(root, "right_leg", PartPose.offset(-3.25f, 9f, 0f),
                40, 0, -3f, 0f, -3f, 6f, 15f, 6f);
            shell(rightLeg, "right_boot", PartPose.offset(0f, 14f, 0f),
                24, 34, -3f, -3f, -5f, 6f, 4f, 8f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            head.yRot = yaw * Mth.DEG_TO_RAD;
            head.xRot = pitch * Mth.DEG_TO_RAD;
            float stride = Mth.cos(walk * 0.58f) * amount;
            float slam = attack();
            leftLeg.xRot = stride * 0.62f;
            rightLeg.xRot = -leftLeg.xRot;
            body.y = 7 - Mth.abs(stride) * 0.65f;
            body.xRot = slam * 0.26f;
            leftArm.xRot = -stride * 0.50f - slam * 1.80f;
            rightArm.xRot = stride * 0.50f - slam * 2.14f;
            leftGauntlet.xRot = -slam * 0.52f;
            rightGauntlet.xRot = -slam * 0.63f;
        }
    }

    private static final class MistWraithModel extends MonsterModel<CustomMonsters.MistWraith> {
        private final ModelPart body = part("body");
        private final ModelPart hood = part("hood");
        private final ModelPart halo = part("halo");
        private final ModelPart leftRing = part("left_ring");
        private final ModelPart rightRing = part("right_ring");
        private final ModelPart rearCloak = part("rear_cloak");
        private final ModelPart leftCloak = part("left_cloak");
        private final ModelPart rightCloak = part("right_cloak");
        private final ModelPart leftArm = part("left_arm");
        private final ModelPart rightArm = part("right_arm");

        MistWraithModel(ModelPart root) {
            super(root, "left_eye", "right_eye", "rune_0", "rune_1", "rune_2", "rune_3",
                "rune_4", "rune_5", "rune_6", "rune_7", "left_blade", "right_blade");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition body = box(root, "body", PartPose.offset(0f, 4f, 0f),
                0, 0, -4f, -7f, -3f, 8f, 11f, 6f);
            box(body, "mantle", PartPose.offset(0f, -4f, 0f),
                28, 14, -5f, -3f, -3f, 10f, 3f, 6f);
            PartDefinition hood = box(body, "hood", PartPose.offset(0f, -7f, 0f),
                28, 0, -4f, -7f, -3f, 8f, 8f, 6f);
            PartDefinition shadow = box(hood, "shadow", PartPose.offset(0f, -0.5f, -3f),
                46, 23, -3f, -5f, -1f, 6f, 5f, 1f);
            box(shadow, "left_eye", PartPose.offset(1.6f, -2f, -1f),
                18, 21, -1f, -1f, -1f, 2f, 1f, 1f);
            box(shadow, "right_eye", PartPose.offset(-1.6f, -2f, -1f),
                18, 21, -1f, -1f, -1f, 2f, 1f, 1f);
            PartDefinition halo = hood.addOrReplaceChild("halo", CubeListBuilder.create(), PartPose.offset(0f, -4f, 5f));
            box(halo, "rune_0", PartPose.offset(0f, -6.1f, 0f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(halo, "rune_1", PartPose.offsetAndRotation(4.313f, -4.313f, 0f, 0f, 0f, 0.785f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(halo, "rune_2", PartPose.offsetAndRotation(6.1f, -0f, 0f, 0f, 0f, 1.571f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(halo, "rune_3", PartPose.offsetAndRotation(4.313f, 4.313f, 0f, 0f, 0f, 2.356f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(halo, "rune_4", PartPose.offsetAndRotation(0f, 6.1f, 0f, 0f, 0f, 3.142f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(halo, "rune_5", PartPose.offsetAndRotation(-4.313f, 4.313f, 0f, 0f, 0f, 3.927f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(halo, "rune_6", PartPose.offsetAndRotation(-6.1f, 0f, 0f, 0f, 0f, 4.712f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(halo, "rune_7", PartPose.offsetAndRotation(-4.313f, -4.313f, 0f, 0f, 0f, 5.498f),
                18, 17, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(body, "rear_cloak", PartPose.offsetAndRotation(0f, 3f, 3f, 0.14f, 0f, 0f),
                0, 17, -4f, 0f, -0.5f, 8f, 13f, 1f);
            box(body, "left_cloak", PartPose.offsetAndRotation(2.6f, 3f, 0.5f, 0f, 0f, -0.14f),
                18, 23, -2f, 0f, -1f, 4f, 12f, 2f);
            PartDefinition leftRing = body.addOrReplaceChild("left_ring", CubeListBuilder.create(), PartPose.offsetAndRotation(7f, -5f, 0f, 0.24f, 0f, 0.22f));
            box(leftRing, "left_orb_0", PartPose.offset(0f, -2.25f, 0f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(leftRing, "left_orb_1", PartPose.offsetAndRotation(2.25f, -0f, 0f, 0f, 0f, 1.571f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(leftRing, "left_orb_2", PartPose.offsetAndRotation(0f, 2.25f, 0f, 0f, 0f, 3.142f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(leftRing, "left_orb_3", PartPose.offsetAndRotation(-2.25f, 0f, 0f, 0f, 0f, 4.712f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            PartDefinition leftArm = box(body, "left_arm", PartPose.offsetAndRotation(6.5f, -1f, 0f, 0f, 0f, -0.25f),
                56, 0, -1f, -1f, -1f, 2f, 9f, 2f);
            PartDefinition leftHilt = box(leftArm, "left_hilt", PartPose.offset(0f, 7f, 0f),
                30, 23, -2f, -1f, -2f, 4f, 2f, 4f);
            PartDefinition leftBlade = box(leftHilt, "left_blade", PartPose.offsetAndRotation(0f, 0f, -1f, 0.4f, 0f, 0.1f),
                30, 29, -1f, 0f, -0.5f, 2f, 10f, 1f);
            box(leftBlade, "left_edge", PartPose.offset(0.8f, 0f, -0.2f),
                60, 11, -0.5f, 0f, -0.5f, 1f, 8f, 1f);
            box(body, "right_cloak", PartPose.offsetAndRotation(-2.6f, 3f, 0.5f, 0f, 0f, 0.14f),
                18, 23, -2f, 0f, -1f, 4f, 12f, 2f);
            PartDefinition rightRing = body.addOrReplaceChild("right_ring", CubeListBuilder.create(), PartPose.offsetAndRotation(-7f, -5f, 0f, 0.24f, 0f, -0.22f));
            box(rightRing, "right_orb_0", PartPose.offset(0f, -2.25f, 0f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(rightRing, "right_orb_1", PartPose.offsetAndRotation(2.25f, -0f, 0f, 0f, 0f, 1.571f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(rightRing, "right_orb_2", PartPose.offsetAndRotation(0f, 2.25f, 0f, 0f, 0f, 3.142f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            box(rightRing, "right_orb_3", PartPose.offsetAndRotation(-2.25f, 0f, 0f, 0f, 0f, 4.712f),
                18, 19, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            PartDefinition rightArm = box(body, "right_arm", PartPose.offsetAndRotation(-6.5f, -1f, 0f, 0f, 0f, 0.25f),
                56, 0, -1f, -1f, -1f, 2f, 9f, 2f);
            PartDefinition rightHilt = box(rightArm, "right_hilt", PartPose.offset(0f, 7f, 0f),
                30, 23, -2f, -1f, -2f, 4f, 2f, 4f);
            PartDefinition rightBlade = box(rightHilt, "right_blade", PartPose.offsetAndRotation(0f, 0f, -1f, 0.4f, 0f, -0.1f),
                30, 29, -1f, 0f, -0.5f, 2f, 10f, 1f);
            box(rightBlade, "right_edge", PartPose.offset(-0.8f, 0f, -0.2f),
                60, 11, -0.5f, 0f, -0.5f, 1f, 8f, 1f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float drift = Mth.sin(age * 0.14f);
            float cut = attack();
            body.y = 4 + drift * 1.10f;
            hood.yRot = yaw * Mth.DEG_TO_RAD * 0.75f;
            hood.xRot = pitch * Mth.DEG_TO_RAD * 0.55f;
            halo.zRot = age * 0.055f % Mth.TWO_PI;
            leftRing.y = -5 + drift * 0.95f;
            rightRing.y = -5 - drift * 0.95f;
            leftRing.yRot = age * 0.12f % Mth.TWO_PI;
            rightRing.yRot = -leftRing.yRot;
            rearCloak.xRot += drift * 0.16f + amount * 0.35f;
            leftCloak.xRot += Mth.sin(age * 0.16f + 0.9f) * 0.15f + amount * 0.2f;
            rightCloak.xRot += Mth.sin(age * 0.16f - 0.9f) * 0.15f + amount * 0.2f;
            leftArm.xRot = -0.18f - cut * 1.40f + drift * 0.10f;
            rightArm.xRot = -0.18f - cut * 1.75f - drift * 0.10f;
            leftArm.yRot = cut * 0.73f;
            rightArm.yRot = -cut * 0.92f;
        }
    }

    private static final class ReefDrakeModel extends MonsterModel<CustomMonsters.ReefDrake> {
        private final ModelPart body = part("body");
        private final ModelPart neck = part("neck");
        private final ModelPart head = part("head");
        private final ModelPart jaw = part("jaw");
        private final ModelPart frontLeft = part("front_left");
        private final ModelPart frontRight = part("front_right");
        private final ModelPart rearLeft = part("rear_left");
        private final ModelPart rearRight = part("rear_right");
        private final ModelPart tail = part("tail");
        private final ModelPart tailTip = part("tail_tip");

        ReefDrakeModel(ModelPart root) {
            super(root, "left_eye", "right_eye");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition body = box(root, "body", PartPose.offset(0f, 14f, 0f),
                0, 0, -5f, -4f, -7f, 10f, 8f, 14f);
            PartDefinition neck = box(body, "neck", PartPose.offsetAndRotation(0f, -1f, -6f, 0.24f, 0f, 0f),
                0, 22, -3f, -3f, -4f, 6f, 6f, 6f);
            PartDefinition head = box(neck, "head", PartPose.offset(0f, -1f, -4f),
                0, 34, -3f, -3f, -5f, 6f, 5f, 6f);
            box(head, "snout", PartPose.offset(0f, 0f, -4f),
                0, 45, -2.5f, -1f, -4f, 5f, 2f, 4f);
            box(head, "jaw", PartPose.offset(0f, 1f, 0f),
                24, 34, -2.5f, 0f, -7f, 5f, 2f, 7f);
            box(head, "left_horn", PartPose.offsetAndRotation(2f, -2f, 0f, -0.45f, 0f, 0.34f),
                48, 20, -1f, -4f, -1f, 2f, 5f, 2f);
            box(head, "left_eye", PartPose.offset(3.1f, -1.2f, -3f),
                58, 12, -0.5f, -0.5f, -1f, 1f, 1f, 2f);
            box(head, "right_horn", PartPose.offsetAndRotation(-2f, -2f, 0f, -0.45f, 0f, -0.34f),
                48, 20, -1f, -4f, -1f, 2f, 5f, 2f);
            box(head, "right_eye", PartPose.offset(-3.1f, -1.2f, -3f),
                58, 12, -0.5f, -0.5f, -1f, 1f, 1f, 2f);
            box(body, "spine_0", PartPose.offsetAndRotation(0f, -4f, -4f, 0.38f, 0f, 0f),
                48, 12, -1f, -4f, -1f, 2f, 5f, 3f);
            box(body, "spine_1", PartPose.offsetAndRotation(0f, -4f, 0f, 0.38f, 0f, 0f),
                48, 12, -1f, -4f, -1f, 2f, 5f, 3f);
            box(body, "spine_2", PartPose.offsetAndRotation(0f, -4f, 4f, 0.38f, 0f, 0f),
                48, 12, -1f, -4f, -1f, 2f, 5f, 3f);
            PartDefinition frontLeft = box(body, "front_left", PartPose.offsetAndRotation(5f, 1f, -5f, 0f, 0f, -0.18f),
                48, 0, -2f, 0f, -2f, 4f, 8f, 4f);
            shell(frontLeft, "front_left_paw", PartPose.offset(0f, 7f, 0f),
                44, 43, -2f, 0f, -4f, 4f, 2f, 5f);
            PartDefinition frontRight = box(body, "front_right", PartPose.offsetAndRotation(-5f, 1f, -5f, 0f, 0f, 0.18f),
                48, 0, -2f, 0f, -2f, 4f, 8f, 4f);
            shell(frontRight, "front_right_paw", PartPose.offset(0f, 7f, 0f),
                44, 43, -2f, 0f, -4f, 4f, 2f, 5f);
            PartDefinition rearLeft = box(body, "rear_left", PartPose.offsetAndRotation(5f, 1f, 5f, 0f, 0f, -0.18f),
                48, 0, -2f, 0f, -2f, 4f, 8f, 4f);
            shell(rearLeft, "rear_left_paw", PartPose.offset(0f, 7f, 0f),
                44, 43, -2f, 0f, -4f, 4f, 2f, 5f);
            PartDefinition rearRight = box(body, "rear_right", PartPose.offsetAndRotation(-5f, 1f, 5f, 0f, 0f, 0.18f),
                48, 0, -2f, 0f, -2f, 4f, 8f, 4f);
            shell(rearRight, "rear_right_paw", PartPose.offset(0f, 7f, 0f),
                44, 43, -2f, 0f, -4f, 4f, 2f, 5f);
            PartDefinition tail = box(body, "tail", PartPose.offsetAndRotation(0f, 0f, 7f, 0.16f, 0f, 0f),
                24, 22, -2f, -2f, 0f, 4f, 4f, 8f);
            box(tail, "tail_tip", PartPose.offsetAndRotation(0f, 0f, 8f, -0.23f, 0f, 0f),
                24, 43, -1f, -1f, 0f, 2f, 2f, 8f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float stride = Mth.cos(walk * 0.78f) * amount * 0.95f;
            float bite = attack();
            body.y = 14 + Mth.abs(stride) * 0.48f;
            frontLeft.xRot = rearRight.xRot = stride;
            frontRight.xRot = rearLeft.xRot = -stride;
            neck.xRot += bite * 0.24f;
            head.yRot = yaw * Mth.DEG_TO_RAD * 0.55f;
            head.xRot = pitch * Mth.DEG_TO_RAD * 0.55f - bite * 0.16f;
            jaw.xRot = bite * 0.78f;
            tail.yRot = Mth.sin(age * 0.16f + walk * 0.35f) * (0.17f + 0.25f * amount);
            tailTip.yRot = Mth.sin(age * 0.16f + walk * 0.35f - 0.9f) * (0.24f + 0.30f * amount);
        }
    }

    private static final class AbyssSerpentModel extends MonsterModel<CustomMonsters.AbyssSerpent> {
        private final ModelPart swim = part("swim");
        private final ModelPart head = part("head");
        private final ModelPart jaw = part("jaw");
        private final ModelPart coil0 = part("coil_0");
        private final ModelPart coil1 = part("coil_1");
        private final ModelPart coil2 = part("coil_2");
        private final ModelPart coil3 = part("coil_3");
        private final ModelPart coil4 = part("coil_4");
        private final ModelPart upperFluke = part("upper_fluke");
        private final ModelPart lowerFluke = part("lower_fluke");

        AbyssSerpentModel(ModelPart root) {
            super(root, "left_eye", "right_eye");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition swim = root.addOrReplaceChild("swim", CubeListBuilder.create(), PartPose.offset(0f, 16f, 0f));
            PartDefinition head = box(swim, "head", PartPose.offset(0f, -1f, -6f),
                0, 0, -4f, -4f, -6f, 8f, 6f, 7f);
            box(head, "jaw", PartPose.offset(0f, 2f, 0f),
                0, 13, -3f, 0f, -7f, 6f, 2f, 8f);
            box(head, "snout", PartPose.offset(0f, -1f, -5f),
                36, 24, -3f, -1f, -4f, 6f, 2f, 4f);
            box(head, "left_horn", PartPose.offsetAndRotation(3f, -3f, 0f, -0.42f, 0f, 0.4f),
                56, 21, -1f, -5f, -1f, 2f, 6f, 2f);
            box(head, "left_eye", PartPose.offset(4.05f, -1f, -4f),
                58, 0, -0.5f, -1f, -1f, 1f, 2f, 2f);
            box(head, "left_fang", PartPose.offset(2.2f, 1f, -6f),
                58, 4, -0.5f, 0f, -0.5f, 1f, 2f, 1f);
            box(head, "right_horn", PartPose.offsetAndRotation(-3f, -3f, 0f, -0.42f, 0f, -0.4f),
                56, 21, -1f, -5f, -1f, 2f, 6f, 2f);
            box(head, "right_eye", PartPose.offset(-4.05f, -1f, -4f),
                58, 0, -0.5f, -1f, -1f, 1f, 2f, 2f);
            box(head, "right_fang", PartPose.offset(-2.2f, 1f, -6f),
                58, 4, -0.5f, 0f, -0.5f, 1f, 2f, 1f);
            PartDefinition coil0 = box(swim, "coil_0", PartPose.offset(0f, 0f, -6f),
                30, 0, -3.5f, -3f, -1f, 7f, 6f, 7f);
            box(coil0, "crest_0", PartPose.offsetAndRotation(0f, -3f, 0f, 0.3f, 0f, 0f),
                52, 13, -0.5f, -4f, 0f, 1f, 4f, 4f);
            PartDefinition coil1 = box(coil0, "coil_1", PartPose.offset(0f, 0f, 6f),
                30, 0, -3.5f, -3f, -1f, 7f, 6f, 7f);
            box(coil1, "crest_1", PartPose.offsetAndRotation(0f, -3f, 0f, 0.3f, 0f, 0f),
                52, 13, -0.5f, -4f, 0f, 1f, 4f, 4f);
            PartDefinition coil2 = box(coil1, "coil_2", PartPose.offset(0f, 0f, 6f),
                28, 13, -2.5f, -2f, -1f, 5f, 4f, 7f);
            box(coil2, "crest_2", PartPose.offsetAndRotation(0f, -2f, 0f, 0.3f, 0f, 0f),
                52, 13, -0.5f, -4f, 0f, 1f, 4f, 4f);
            PartDefinition coil3 = box(coil2, "coil_3", PartPose.offset(0f, 0f, 6f),
                28, 13, -2.5f, -2f, -1f, 5f, 4f, 7f);
            box(coil3, "crest_3", PartPose.offsetAndRotation(0f, -2f, 0f, 0.3f, 0f, 0f),
                52, 13, -0.5f, -4f, 0f, 1f, 4f, 4f);
            PartDefinition coil4 = box(coil3, "coil_4", PartPose.offset(0f, 0f, 6f),
                0, 23, -1.5f, -1.5f, -1f, 3f, 3f, 7f);
            box(coil4, "crest_4", PartPose.offsetAndRotation(0f, -1.5f, 0f, 0.3f, 0f, 0f),
                52, 13, -0.5f, -4f, 0f, 1f, 4f, 4f);
            PartDefinition upperFluke = box(coil4, "upper_fluke", PartPose.offsetAndRotation(0f, 0f, 5f, -0.69f, 0f, 0f),
                20, 24, -0.5f, -1f, 0f, 1f, 2f, 7f);
            box(upperFluke, "upper_tip", PartPose.offsetAndRotation(0f, 0f, 6f, 0.47f, 0f, 0f),
                36, 30, -0.5f, -1f, 0f, 1f, 2f, 4f);
            PartDefinition lowerFluke = box(coil4, "lower_fluke", PartPose.offsetAndRotation(0f, 0f, 5f, 0.69f, 0f, 0f),
                20, 24, -0.5f, -1f, 0f, 1f, 2f, 7f);
            box(lowerFluke, "lower_tip", PartPose.offsetAndRotation(0f, 0f, 6f, -0.47f, 0f, 0f),
                36, 30, -0.5f, -1f, 0f, 1f, 2f, 4f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float phase = age * 0.24f;
            float amplitude = 0.12f + 0.12f * amount;
            swim.y = 16 + Mth.sin(phase * 0.64f) * 0.6f;
            swim.xRot = Mth.clamp(pitch * Mth.DEG_TO_RAD, -0.7f, 0.7f);
            head.yRot = Mth.clamp(yaw * Mth.DEG_TO_RAD, -0.55f, 0.55f) + Mth.sin(phase) * 0.11f;
            jaw.xRot = attack() * 0.85f + 0.06f + 0.05f * Mth.sin(phase);
            coil0.yRot = Mth.sin(phase) * amplitude;
            coil1.yRot = Mth.sin(phase - 0.75f) * amplitude;
            coil2.yRot = Mth.sin(phase - 1.50f) * amplitude;
            coil3.yRot = Mth.sin(phase - 2.25f) * amplitude;
            coil4.yRot = Mth.sin(phase - 3.00f) * amplitude;
            upperFluke.yRot = lowerFluke.yRot = Mth.sin(phase - 3.70f) * 0.18f;
        }
    }

    private static final class TideTitanModel extends MonsterModel<CustomMonsters.TideTitan> {
        private final ModelPart body = part("body");
        private final ModelPart head = part("head");
        private final ModelPart leftArm = part("left_arm");
        private final ModelPart rightArm = part("right_arm");
        private final ModelPart skirt0 = part("skirt_0");
        private final ModelPart skirt1 = part("skirt_1");
        private final ModelPart skirt2 = part("skirt_2");

        TideTitanModel(ModelPart root) {
            super(root, "visor", "core");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition body = box(root, "body", PartPose.offset(0f, 5f, 0f),
                0, 0, -6f, -10f, -4f, 12f, 14f, 8f);
            PartDefinition head = box(body, "head", PartPose.offset(0f, -10f, 0f),
                0, 22, -4f, -7f, -3f, 8f, 7f, 6f);
            PartDefinition helm = box(head, "helm", PartPose.offset(0f, -5f, 0f),
                28, 22, -5f, -2f, -3f, 10f, 4f, 6f);
            box(helm, "crest", PartPose.offsetAndRotation(0f, -2f, -1f, 0.28f, 0f, 0f),
                32, 41, -2f, -4f, -2f, 4f, 5f, 4f);
            box(head, "visor", PartPose.offset(0f, -3f, -3f),
                40, 18, -3f, -1f, -1f, 6f, 2f, 1f);
            PartDefinition lantern = box(body, "lantern", PartPose.offset(0f, -3f, -4f),
                48, 41, -3f, -3f, -2f, 6f, 6f, 2f);
            box(lantern, "core", PartPose.offset(0f, 0f, -2f),
                18, 35, -2f, -2f, -1f, 4f, 4f, 1f);
            PartDefinition leftArm = box(body, "left_arm", PartPose.offsetAndRotation(8f, -6f, 0f, 0f, 0f, -0.12f),
                40, 0, -2.5f, -1f, -2.5f, 5f, 13f, 5f);
            PartDefinition leftAnchor = box(leftArm, "left_anchor", PartPose.offsetAndRotation(0f, -2f, 0f, 0f, 0f, 0.1f),
                28, 32, -4f, -1f, -3f, 8f, 3f, 6f);
            box(leftAnchor, "left_anchor_shank", PartPose.offset(0f, 1f, 0f),
                48, 49, -1f, 0f, -2f, 2f, 5f, 4f);
            box(leftAnchor, "left_fluke_0", PartPose.offsetAndRotation(-3f, 1f, 0f, 0f, 0f, -0.62f),
                0, 52, -0.5f, -1f, -2f, 1f, 4f, 4f);
            box(leftAnchor, "left_fluke_2", PartPose.offsetAndRotation(3f, 1f, 0f, 0f, 0f, 0.62f),
                0, 52, -0.5f, -1f, -2f, 1f, 4f, 4f);
            PartDefinition leftHook = box(leftArm, "left_hook", PartPose.offsetAndRotation(0f, 10f, 0f, -0.33f, 0f, 0f),
                18, 41, -1.5f, 0f, -2f, 3f, 7f, 4f);
            box(leftHook, "left_hook_tip", PartPose.offsetAndRotation(0f, 6f, 0f, -0.35f, 0f, 0f),
                32, 50, -1f, -1f, -4f, 2f, 2f, 5f);
            PartDefinition rightArm = box(body, "right_arm", PartPose.offsetAndRotation(-8f, -6f, 0f, 0f, 0f, 0.12f),
                40, 0, -2.5f, -1f, -2.5f, 5f, 13f, 5f);
            PartDefinition rightAnchor = box(rightArm, "right_anchor", PartPose.offsetAndRotation(0f, -2f, 0f, 0f, 0f, -0.1f),
                28, 32, -4f, -1f, -3f, 8f, 3f, 6f);
            box(rightAnchor, "right_anchor_shank", PartPose.offset(0f, 1f, 0f),
                48, 49, -1f, 0f, -2f, 2f, 5f, 4f);
            box(rightAnchor, "right_fluke_0", PartPose.offsetAndRotation(-3f, 1f, 0f, 0f, 0f, -0.62f),
                0, 52, -0.5f, -1f, -2f, 1f, 4f, 4f);
            box(rightAnchor, "right_fluke_2", PartPose.offsetAndRotation(3f, 1f, 0f, 0f, 0f, 0.62f),
                0, 52, -0.5f, -1f, -2f, 1f, 4f, 4f);
            PartDefinition rightHook = box(rightArm, "right_hook", PartPose.offsetAndRotation(0f, 10f, 0f, -0.33f, 0f, 0f),
                18, 41, -1.5f, 0f, -2f, 3f, 7f, 4f);
            box(rightHook, "right_hook_tip", PartPose.offsetAndRotation(0f, 6f, 0f, -0.35f, 0f, 0f),
                32, 50, -1f, -1f, -4f, 2f, 2f, 5f);
            box(body, "skirt_0", PartPose.offsetAndRotation(-4f, 4f, 0f, 0.26f, 0f, 0.18f),
                0, 35, -2f, 0f, -2f, 4f, 12f, 5f);
            box(body, "skirt_1", PartPose.offsetAndRotation(0f, 4f, 1.5f, 0.26f, 0f, 0f),
                0, 35, -2f, 0f, -2f, 4f, 12f, 5f);
            box(body, "skirt_2", PartPose.offsetAndRotation(4f, 4f, 0f, 0.26f, 0f, -0.18f),
                0, 35, -2f, 0f, -2f, 4f, 12f, 5f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float drift = Mth.sin(age * 0.13f);
            float hook = attack();
            body.y = 5 + drift * 1.0f;
            body.xRot = Mth.clamp(pitch * Mth.DEG_TO_RAD * 0.42f, -0.38f, 0.38f) + amount * 0.13f;
            head.yRot = yaw * Mth.DEG_TO_RAD * 0.70f;
            head.xRot = pitch * Mth.DEG_TO_RAD * 0.30f;
            leftArm.xRot = -0.19f + drift * 0.24f - hook * 1.44f;
            rightArm.xRot = -0.19f - drift * 0.24f - hook * 1.82f;
            leftArm.zRot -= hook * 0.32f;
            rightArm.zRot += hook * 0.32f;
            skirt0.xRot += amount * 0.30f + Mth.sin(age * 0.18f) * 0.19f;
            skirt1.xRot += amount * 0.30f + Mth.sin(age * 0.18f - 0.8f) * 0.23f;
            skirt2.xRot += amount * 0.30f + Mth.sin(age * 0.18f - 1.6f) * 0.19f;
        }
    }

    private static final class StormRayModel extends MonsterModel<CustomMonsters.StormRay> {
        private final ModelPart body = part("body");
        private final ModelPart leftWing = part("left_wing");
        private final ModelPart rightWing = part("right_wing");
        private final ModelPart leftWingtip = part("left_wingtip");
        private final ModelPart rightWingtip = part("right_wingtip");
        private final ModelPart tail0 = part("tail_0");
        private final ModelPart tail1 = part("tail_1");
        private final ModelPart tail2 = part("tail_2");

        StormRayModel(ModelPart root) {
            super(root, "crown", "left_eye", "right_eye");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition body = box(root, "body", PartPose.offset(0f, 18f, 0f),
                0, 0, -4f, -2f, -6f, 8f, 4f, 13f);
            box(body, "chest", PartPose.offset(0f, 2f, 0f),
                36, 17, -3f, 0f, -4f, 6f, 2f, 8f);
            box(body, "crown", PartPose.offset(0f, -2f, -3f),
                24, 29, -1f, -1f, -2f, 2f, 1f, 4f);
            box(body, "left_horn", PartPose.offsetAndRotation(3f, -1f, -5f, 0.3f, -0.24f, 0f),
                40, 34, -1f, -1f, -5f, 2f, 2f, 5f);
            box(body, "left_eye", PartPose.offset(3.4f, -2f, -5f),
                58, 0, -0.5f, -0.5f, -1f, 1f, 1f, 2f);
            PartDefinition leftWing = box(body, "left_wing", PartPose.offsetAndRotation(3f, 0f, -1f, 0f, -0.44f, 0f),
                0, 17, 0f, -1f, -4f, 8f, 2f, 10f);
            box(leftWing, "left_sweep", PartPose.offsetAndRotation(2f, 0f, 4f, 0f, -0.22f, 0f),
                0, 29, 0f, -0.5f, -2f, 6f, 1f, 6f);
            PartDefinition leftWingtip = box(leftWing, "left_wingtip", PartPose.offsetAndRotation(7f, 0f, 0f, 0f, -0.56f, 0f),
                36, 27, 0f, -0.5f, -2f, 7f, 1f, 6f);
            box(leftWingtip, "left_wing_edge", PartPose.offsetAndRotation(6f, 0f, 0f, 0f, -0.34f, 0f),
                0, 36, 0f, -0.5f, -1f, 3f, 1f, 3f);
            box(body, "right_horn", PartPose.offsetAndRotation(-3f, -1f, -5f, 0.3f, 0.24f, 0f),
                40, 34, -1f, -1f, -5f, 2f, 2f, 5f);
            box(body, "right_eye", PartPose.offset(-3.4f, -2f, -5f),
                58, 0, -0.5f, -0.5f, -1f, 1f, 1f, 2f);
            PartDefinition rightWing = box(body, "right_wing", PartPose.offsetAndRotation(-3f, 0f, -1f, 0f, 0.44f, 0f),
                0, 17, -8f, -1f, -4f, 8f, 2f, 10f);
            box(rightWing, "right_sweep", PartPose.offsetAndRotation(-2f, 0f, 4f, 0f, 0.22f, 0f),
                0, 29, -6f, -0.5f, -2f, 6f, 1f, 6f);
            PartDefinition rightWingtip = box(rightWing, "right_wingtip", PartPose.offsetAndRotation(-7f, 0f, 0f, 0f, 0.56f, 0f),
                36, 27, -7f, -0.5f, -2f, 7f, 1f, 6f);
            box(rightWingtip, "right_wing_edge", PartPose.offsetAndRotation(-6f, 0f, 0f, 0f, 0.34f, 0f),
                0, 36, -3f, -0.5f, -1f, 3f, 1f, 3f);
            PartDefinition tail0 = box(body, "tail_0", PartPose.offsetAndRotation(0f, 0f, 6f, 0.1f, 0f, 0f),
                24, 34, -1.5f, -1f, 0f, 3f, 2f, 5f);
            PartDefinition tail1 = box(tail0, "tail_1", PartPose.offsetAndRotation(0f, 0f, 5f, 0.1f, 0f, 0f),
                42, 0, -1f, -1f, 0f, 2f, 2f, 6f);
            box(tail1, "tail_2", PartPose.offsetAndRotation(0f, 0f, 6f, 0.1f, 0f, 0f),
                42, 8, -0.5f, -0.5f, 0f, 1f, 1f, 7f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float phase = age * 0.21f + walk * 0.12f;
            float wave = Mth.sin(phase);
            float surge = attack();
            body.y = 18 + wave * 0.75f;
            body.xRot = Mth.clamp(pitch * Mth.DEG_TO_RAD, -0.68f, 0.68f) - surge * 0.23f;
            body.zRot = Mth.clamp(yaw * Mth.DEG_TO_RAD * 0.23f, -0.25f, 0.25f);
            leftWing.zRot = wave * (0.33f + 0.15f * amount) - surge * 0.34f;
            rightWing.zRot = -leftWing.zRot;
            leftWingtip.zRot = Mth.sin(phase - 0.72f) * 0.47f + surge * 0.26f;
            rightWingtip.zRot = -leftWingtip.zRot;
            tail0.yRot = Mth.sin(phase - 0.7f) * 0.18f;
            tail1.yRot = Mth.sin(phase - 1.4f) * 0.25f;
            tail2.yRot = Mth.sin(phase - 2.1f) * 0.33f;
            tail2.xRot += surge * 0.58f;
        }
    }

    /** 1.3.0 Shadow Antagonist Model: Abyssal Tide Cultist (Zealot / Tide Priest / High Cultist). */
    private static final class AbyssalCultistModel extends MonsterModel<CustomMonsters.AbyssalCultist> {
        private final ModelPart body = part("body");
        private final ModelPart hood = part("hood");
        private final ModelPart halo = part("halo");
        private final ModelPart leftArm = part("left_arm");
        private final ModelPart rightArm = part("right_arm");
        private final ModelPart censer = part("censer");
        private final ModelPart rearSkirt = part("rear_skirt");
        private final ModelPart leftSkirt = part("left_skirt");
        private final ModelPart rightSkirt = part("right_skirt");

        AbyssalCultistModel(ModelPart root) {
            super(root, "left_eye", "right_eye", "chest_sigil", "crystal",
                "halo_0", "halo_1", "halo_2", "halo_3", "halo_4", "halo_5");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition body = box(root, "body", PartPose.offset(0f, 10f, 0f),
                0, 0, -4f, -10f, -3f, 8f, 12f, 6f);
            box(body, "chest_sigil", PartPose.offset(0f, -5.5f, -3.1f),
                34, 34, -2f, -2.5f, -0.5f, 4f, 5f, 1f);
            box(body, "mantle", PartPose.offset(0f, -8f, 0f),
                0, 18, -5f, -3f, -3f, 10f, 4f, 6f);
            PartDefinition hood = box(body, "hood", PartPose.offset(0f, -10f, 0f),
                28, 0, -4f, -8f, -3f, 8f, 8f, 6f);
            PartDefinition shadow = box(hood, "shadow", PartPose.offset(0f, -1f, -3f),
                46, 16, -3f, -6f, -0.8f, 6f, 6f, 1f);
            box(shadow, "left_eye", PartPose.offset(1.5f, -3.2f, -0.6f),
                48, 42, -1f, -0.5f, -0.5f, 2f, 1f, 1f);
            box(shadow, "right_eye", PartPose.offset(-1.5f, -3.2f, -0.6f),
                48, 42, -1f, -0.5f, -0.5f, 2f, 1f, 1f);
            PartDefinition halo = hood.addOrReplaceChild("halo", CubeListBuilder.create(), PartPose.offset(0f, -5f, 4.8f));
            for (int i = 0; i < 6; i++) {
                float ang = i * Mth.TWO_PI / 6f;
                box(halo, "halo_" + i, PartPose.offsetAndRotation(Mth.cos(ang) * 5.8f, Mth.sin(ang) * 5.8f, 0f,
                    0f, 0f, ang + Mth.HALF_PI), 48, 45, -2f, -0.5f, -0.5f, 4f, 1f, 1f);
            }
            box(body, "rear_skirt", PartPose.offsetAndRotation(0f, 2f, 2.2f, 0.14f, 0f, 0f),
                0, 28, -4f, 0f, -1f, 8f, 12f, 2f);
            box(body, "left_skirt", PartPose.offsetAndRotation(2.8f, 2f, 0.2f, 0.04f, 0f, -0.10f),
                20, 28, -2f, 0f, -1f, 4f, 11f, 2f);
            box(body, "right_skirt", PartPose.offsetAndRotation(-2.8f, 2f, 0.2f, 0.04f, 0f, 0.10f),
                20, 28, -2f, 0f, -1f, 4f, 11f, 2f);
            PartDefinition leftArm = box(body, "left_arm", PartPose.offsetAndRotation(5.5f, -7.5f, 0f, -0.25f, 0f, -0.12f),
                34, 18, -1.5f, -1f, -1.5f, 3f, 10f, 3f);
            box(leftArm, "censer", PartPose.offset(0f, 9f, -1f),
                46, 24, -2f, 0f, -2f, 4f, 5f, 4f);
            PartDefinition rightArm = box(body, "right_arm", PartPose.offsetAndRotation(-5.5f, -7.5f, 0f, -0.45f, 0f, 0.12f),
                34, 18, -1.5f, -1f, -1.5f, 3f, 10f, 3f);
            PartDefinition staff = box(rightArm, "staff", PartPose.offsetAndRotation(0f, 7.5f, -1.5f, 0.35f, 0f, 0f),
                56, 0, -1f, -12f, -1f, 2f, 18f, 2f);
            box(staff, "crystal", PartPose.offsetAndRotation(0f, -13.5f, 0f, 0.45f, 0.785f, 0f),
                48, 34, -2f, -2f, -2f, 4f, 4f, 4f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float sway = Mth.sin(age * 0.15f);
            float cast = attack();
            body.y = 10f + sway * 0.65f;
            hood.yRot = yaw * Mth.DEG_TO_RAD * 0.8f;
            hood.xRot = pitch * Mth.DEG_TO_RAD * 0.55f;
            halo.zRot = (age * 0.065f) % Mth.TWO_PI;
            rearSkirt.xRot += sway * 0.14f + amount * 0.36f;
            leftSkirt.xRot += Mth.sin(age * 0.16f + 0.8f) * 0.12f + amount * 0.25f;
            rightSkirt.xRot += Mth.sin(age * 0.16f - 0.8f) * 0.12f + amount * 0.25f;
            leftArm.xRot = -0.25f + sway * 0.14f - cast * 0.85f;
            censer.xRot = Mth.sin(age * 0.22f) * 0.28f;
            rightArm.xRot = -0.45f - sway * 0.12f - cast * 1.55f;
        }
    }

    /** 1.3.0 Grand Summoned Boss Model: Abyssal Leviathan Avatar (深渊潮主 · 渊海古神化身). */
    private static final class AbyssalLeviathanModel extends MonsterModel<CustomMonsters.AbyssalLeviathan> {
        private final ModelPart swim = part("swim");
        private final ModelPart head = part("head");
        private final ModelPart jaw = part("jaw");
        private final ModelPart leftWing = part("left_wing");
        private final ModelPart rightWing = part("right_wing");
        private final ModelPart mandible = part("split_mandible");
        private final ModelPart leftGill = part("gill_left");
        private final ModelPart rightGill = part("gill_right");
        private final ModelPart coil0 = part("coil_0");
        private final ModelPart coil1 = part("coil_1");
        private final ModelPart coil2 = part("coil_2");
        private final ModelPart coil3 = part("coil_3");
        private final ModelPart fluke = part("fluke");
        private final ModelPart tentacle0 = part("tentacle_0");
        private final ModelPart tentacle1 = part("tentacle_1");
        private final ModelPart tentacle2 = part("tentacle_2");
        private final ModelPart tentacle3 = part("tentacle_3");

        AbyssalLeviathanModel(ModelPart root) {
            super(root, "heart", "left_eye", "right_eye", "dorsal_0", "dorsal_1", "dorsal_2", "dorsal_3",
                "brow_eye", "gill_left", "gill_right");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition swim = root.addOrReplaceChild("swim", CubeListBuilder.create(), PartPose.offset(0f, 13f, 0f));
            PartDefinition torso = box(swim, "torso", PartPose.ZERO,
                0, 0, -6f, -5f, -6f, 12f, 10f, 12f);
            box(torso, "heart", PartPose.offset(0f, 0f, -6.2f),
                34, 52, -2f, -2.5f, -1f, 4f, 5f, 2f);
            box(torso, "dorsal_0", PartPose.offsetAndRotation(0f, -5f, -2f, 0.30f, 0f, 0f),
                56, 50, -0.5f, -5f, -1f, 1f, 5f, 3f);
            box(torso, "dorsal_1", PartPose.offsetAndRotation(0f, -5f, 3f, 0.35f, 0f, 0f),
                56, 50, -0.5f, -5f, -1f, 1f, 5f, 3f);
            PartDefinition head = box(torso, "head", PartPose.offset(0f, -2f, -7f),
                0, 22, -5f, -5f, -9f, 10f, 8f, 10f);
            box(head, "crown", PartPose.offsetAndRotation(0f, -5f, -4f, -0.25f, 0f, 0f),
                40, 22, -3f, -4f, -1f, 6f, 4f, 2f);
            box(head, "left_horn", PartPose.offsetAndRotation(4f, -4f, -2f, -0.48f, 0f, 0.42f),
                48, 0, -1.5f, -7f, -1.5f, 3f, 8f, 3f);
            box(head, "right_horn", PartPose.offsetAndRotation(-4f, -4f, -2f, -0.48f, 0f, -0.42f),
                48, 0, -1.5f, -7f, -1.5f, 3f, 8f, 3f);
            box(head, "left_eye", PartPose.offset(5.1f, -2f, -6.5f),
                48, 52, -1f, -1f, -1f, 2f, 2f, 2f);
            box(head, "right_eye", PartPose.offset(-5.1f, -2f, -6.5f),
                48, 52, -1f, -1f, -1f, 2f, 2f, 2f);
            var jaw = box(head, "jaw", PartPose.offset(-.6f, 2.5f, -1f),
                0, 40, -4f, 0f, -8f, 8f, 3f, 9f);
            var split = box(head, "split_mandible", PartPose.offsetAndRotation(4.8f, 1.7f, -3f, 0f, -.23f, .27f),
                15, 26, -.8f, 0f, -8f, 3f, 3f, 8f);
            box(head, "brow_eye", PartPose.offset(.8f, -4.6f, -9.4f),
                48, 52, -1.25f, -1f, -1f, 3f, 2f, 2f);
            for (int i=0;i<5;i++) {
                float x=-3.7f+i*1.8f;
                float len=i%2==0?3.4f:2.5f;
                box(head,"upper_tooth_"+i,PartPose.offsetAndRotation(x,1.4f,-8.8f,.26f,0f,x*.04f),
                    56,50,-.55f,0f,-.5f,1f,len,1f);
                box(jaw,"lower_tooth_"+i,PartPose.offsetAndRotation(x,-.3f,-7.4f,-.2f,0f,-x*.035f),
                    48,52,-.52f,-len,-.55f,1f,len,1f);
            }
            for (int i=0;i<3;i++) {
                box(split,"split_fang_"+i,PartPose.offsetAndRotation(1.8f,-.3f,-6.4f+i*2.5f,0f,0f,.16f),
                    56,50,-.6f,-3.7f,-.6f,1f,4f,1f);
            }
            box(torso,"gill_left",PartPose.offsetAndRotation(6.2f,1.9f,-4f,-.2f,.35f,-.39f),
                34,42,0f,0f,-1f,3f,6f,2f);
            box(torso,"gill_right",PartPose.offsetAndRotation(-6.1f,2.6f,-1f,-.3f,-.37f,.44f),
                34,42,-3f,0f,-1f,3f,7f,2f);
            for(int i=0;i<4;i++){
                float side=i%2==0?1f:-1f;
                box(torso,"broken_rib_"+i,PartPose.offsetAndRotation(5.4f*side,-1.2f,-4+i*2.6f,0f,.1f*side,-.52f*side),
                    48,11,-1.4f,-5f,-.8f,3f,7f,2f);
            }
            // Sweeping spectral pectoral wings
            box(torso, "left_wing", PartPose.offsetAndRotation(6f, 0f, -1f, 0f, -0.35f, 0f),
                34, 42, 0f, -1f, -3f, 8f, 2f, 6f);
            box(torso, "right_wing", PartPose.offsetAndRotation(-6f, 0f, -1f, 0f, 0.35f, 0f),
                34, 42, -8f, -1f, -3f, 8f, 2f, 6f);
            // 4 Abyssal tentacles under torso
            box(torso, "tentacle_0", PartPose.offsetAndRotation(-4f, 4.5f, -2f, 0.35f, 0f, 0.25f),
                24, 50, -1f, 0f, -1f, 2f, 10f, 2f);
            box(torso, "tentacle_1", PartPose.offsetAndRotation(4f, 4.5f, -2f, 0.35f, 0f, -0.25f),
                24, 50, -1f, 0f, -1f, 2f, 10f, 2f);
            box(torso, "tentacle_2", PartPose.offsetAndRotation(-3f, 4.5f, 3f, 0.55f, 0f, 0.18f),
                24, 50, -1f, 0f, -1f, 2f, 10f, 2f);
            box(torso, "tentacle_3", PartPose.offsetAndRotation(3f, 4.5f, 3f, 0.55f, 0f, -0.18f),
                24, 50, -1f, 0f, -1f, 2f, 10f, 2f);
            // Articulated 4-coil leviathan tail + fluke
            PartDefinition coil0 = box(torso, "coil_0", PartPose.offset(0f, 0f, 6f),
                36, 28, -3f, -3f, 0f, 6f, 6f, 6f);
            box(coil0, "dorsal_2", PartPose.offsetAndRotation(0f, -3f, 2f, 0.38f, 0f, 0f),
                56, 50, -0.5f, -5f, -1f, 1f, 5f, 3f);
            PartDefinition coil1 = box(coil0, "coil_1", PartPose.offset(0f, 0f, 5.5f),
                36, 28, -3f, -3f, 0f, 6f, 6f, 6f);
            PartDefinition coil2 = box(coil1, "coil_2", PartPose.offset(0f, 0f, 5.5f),
                0, 52, -2.5f, -2.5f, 0f, 5f, 5f, 6f);
            box(coil2, "dorsal_3", PartPose.offsetAndRotation(0f, -2.5f, 2f, 0.42f, 0f, 0f),
                56, 50, -0.5f, -4.5f, -1f, 1f, 5f, 3f);
            PartDefinition coil3 = box(coil2, "coil_3", PartPose.offset(0f, 0f, 5.5f),
                0, 52, -2.5f, -2.5f, 0f, 5f, 5f, 6f);
            box(coil3, "fluke", PartPose.offsetAndRotation(0f, 0f, 5.5f, 0f, 0f, 0f),
                48, 11, -1f, -1.5f, 0f, 2f, 3f, 5f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float phase = age * 0.20f;
            float roar = attack();
            swim.y = 4f + Mth.sin(phase * 0.7f) * 1.15f;
            swim.xRot = Mth.clamp(pitch * Mth.DEG_TO_RAD * 0.65f, -0.55f, 0.55f);
            head.yRot = Mth.clamp(yaw * Mth.DEG_TO_RAD * 0.6f, -0.55f, 0.55f) + Mth.sin(phase * 0.8f) * 0.09f;
            jaw.xRot = 0.28f + roar * 0.85f + Mth.sin(phase) * 0.12f;
            mandible.yRot -= roar*.46f+Mth.sin(phase*.81f)*.10f;
            mandible.zRot += roar*.38f;
            leftGill.zRot += Mth.sin(phase*1.6f)*.25f+roar*.28f;
            rightGill.zRot -= Mth.sin(phase*1.4f+1.1f)*.30f+roar*.22f;
            leftWing.zRot = Mth.sin(phase) * 0.34f - roar * 0.38f;
            rightWing.zRot = -leftWing.zRot;
            float amp = 0.16f + 0.14f * amount;
            coil0.yRot = Mth.sin(phase) * amp;
            coil1.yRot = Mth.sin(phase - 0.7f) * amp * 1.15f;
            coil2.yRot = Mth.sin(phase - 1.4f) * amp * 1.30f;
            coil3.yRot = Mth.sin(phase - 2.1f) * amp * 1.45f;
            fluke.yRot = Mth.sin(phase - 2.8f) * 0.28f;
            tentacle0.xRot = 0.35f + Mth.sin(phase * 1.3f) * 0.32f;
            tentacle1.xRot = 0.35f + Mth.sin(phase * 1.3f + 1.5f) * 0.32f;
            tentacle2.xRot = 0.55f + Mth.sin(phase * 1.3f + 3.0f) * 0.32f;
            tentacle3.xRot = 0.55f + Mth.sin(phase * 1.3f + 4.5f) * 0.32f;
        }
    }

    /** 2.8.0 Massive Giant Sea Kraken (沧海巨章): bulbous mantle, glowing abyssal eyes & 6 sweeping articulated tentacles. */
    private static final class KrakenMawModel extends MonsterModel<CustomMonsters.KrakenMaw> {
        private final ModelPart swim = part("swim");
        private final ModelPart mantle = part("mantle");
        private final ModelPart[] arms = new ModelPart[6];
        private final ModelPart[] tips = new ModelPart[6];

        KrakenMawModel(ModelPart root) {
            super(root, "left_eye", "right_eye", "gem");
            for (int i = 0; i < 6; i++) {
                arms[i] = part("arm_" + i);
                tips[i] = part("tip_" + i);
            }
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition swim = root.addOrReplaceChild("swim", CubeListBuilder.create(), PartPose.offset(0f, 12f, 0f));
            PartDefinition mantle = box(swim, "mantle", PartPose.offset(0f, -4f, 0f),
                0, 0, -7f, -12f, -7f, 14f, 14f, 14f);
            box(mantle, "hood", PartPose.offset(0f, -12f, 0f),
                0, 28, -5f, -5f, -5f, 10f, 5f, 10f);
            box(mantle, "fin_l", PartPose.offsetAndRotation(7f, -8f, 0f, 0f, 0f, -0.35f),
                40, 28, 0f, -2f, -4f, 5f, 4f, 8f);
            box(mantle, "fin_r", PartPose.offsetAndRotation(-7f, -8f, 0f, 0f, 0f, 0.35f),
                40, 28, -5f, -2f, -4f, 5f, 4f, 8f);
            box(mantle, "left_eye", PartPose.offset(4.5f, -1f, -7.2f),
                48, 0, -1.5f, -1.5f, -1f, 3f, 3f, 2f);
            box(mantle, "right_eye", PartPose.offset(-4.5f, -1f, -7.2f),
                48, 0, -1.5f, -1.5f, -1f, 3f, 3f, 2f);
            box(mantle, "gem", PartPose.offset(0f, -6f, -7.2f),
                48, 6, -1.5f, -2f, -1f, 3f, 4f, 2f);
            for (int i = 0; i < 6; i++) {
                float ang = (float) (i * Math.TAU / 6.0);
                float ox = Mth.sin(ang) * 5.2f;
                float oz = Mth.cos(ang) * 5.2f;
                PartDefinition arm = box(swim, "arm_" + i, PartPose.offsetAndRotation(ox, 1f, oz, 0.25f, ang, 0f),
                    0, 44, -1.5f, 0f, -1.5f, 3f, 10f, 3f);
                box(arm, "tip_" + i, PartPose.offsetAndRotation(0f, 9.5f, 0f, 0.32f, 0f, 0f),
                    14, 44, -1f, 0f, -1f, 2f, 9f, 2f);
            }
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float phase = age * 0.22f;
            float lash = attack();
            swim.y = 12f + Mth.sin(phase * 0.8f) * 1.4f;
            mantle.xRot = Mth.clamp(pitch * Mth.DEG_TO_RAD * 0.4f, -0.4f, 0.4f) + Mth.sin(phase * 0.7f) * 0.08f;
            mantle.yRot = Mth.clamp(yaw * Mth.DEG_TO_RAD * 0.5f, -0.5f, 0.5f);
            for (int i = 0; i < 6; i++) {
                float off = i * 1.05f;
                arms[i].xRot = 0.28f + Mth.sin(phase + off) * (0.28f + 0.14f * amount) - lash * 0.75f;
                tips[i].xRot = 0.35f + Mth.sin(phase + off - 0.9f) * 0.42f + lash * 0.55f;
            }
        }
    }

    /** 2.8.0 Colossal Armored Frost Whale (碎舰冰鲸): horned ramming prow, icy ridges, flippers & sweeping fluke tail. */
    private static final class FrostWhaleModel extends MonsterModel<CustomMonsters.FrostWhale> {
        private final ModelPart swim = part("swim");
        private final ModelPart jaw = part("jaw");
        private final ModelPart leftFin = part("left_fin");
        private final ModelPart rightFin = part("right_fin");
        private final ModelPart tail0 = part("tail_0");
        private final ModelPart tail1 = part("tail_1");
        private final ModelPart fluke = part("fluke");

        FrostWhaleModel(ModelPart root) {
            super(root, "left_eye", "right_eye", "ice_crest");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition swim = root.addOrReplaceChild("swim", CubeListBuilder.create(), PartPose.offset(0f, 14f, 0f));
            PartDefinition body = box(swim, "body", PartPose.ZERO,
                0, 0, -7f, -5.5f, -9f, 14f, 11f, 18f);
            box(body, "prow", PartPose.offset(0f, -1f, -9f),
                0, 29, -5.5f, -4f, -8f, 11f, 7f, 8f);
            box(body, "ram_horn", PartPose.offsetAndRotation(0f, -2.5f, -16f, 0.15f, 0f, 0f),
                38, 29, -2f, -1.5f, -6f, 4f, 3f, 7f);
            box(body, "ice_crest", PartPose.offset(0f, -6.5f, -3f),
                40, 40, -2f, -3f, -5f, 4f, 3f, 10f);
            box(body, "jaw", PartPose.offset(0f, 3f, -8f),
                0, 44, -4.5f, 0f, -8f, 9f, 3f, 8f);
            box(body, "left_eye", PartPose.offset(6.6f, -1.5f, -11f),
                48, 0, -1f, -1f, -1f, 2f, 2f, 2f);
            box(body, "right_eye", PartPose.offset(-6.6f, -1.5f, -11f),
                48, 0, -1f, -1f, -1f, 2f, 2f, 2f);
            box(body, "left_fin", PartPose.offsetAndRotation(7f, 2f, -3f, 0f, -0.30f, 0.25f),
                36, 53, 0f, -1f, -3f, 9f, 2f, 6f);
            box(body, "right_fin", PartPose.offsetAndRotation(-7f, 2f, -3f, 0f, 0.30f, -0.25f),
                36, 53, -9f, -1f, -3f, 9f, 2f, 6f);
            PartDefinition tail0 = box(body, "tail_0", PartPose.offset(0f, 0f, 9f),
                0, 55, -4.5f, -3.5f, 0f, 9f, 7f, 8f);
            PartDefinition tail1 = box(tail0, "tail_1", PartPose.offset(0f, 0f, 7.5f),
                0, 55, -3f, -2.5f, 0f, 6f, 5f, 7f);
            box(tail1, "fluke", PartPose.offset(0f, 0f, 6.5f),
                28, 19, -9f, -1f, 0f, 18f, 2f, 6f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float phase = age * 0.18f;
            float ram = attack();
            swim.y = 14f + Mth.sin(phase * 0.7f) * 0.9f;
            swim.xRot = Mth.clamp(pitch * Mth.DEG_TO_RAD * 0.55f, -0.45f, 0.45f);
            jaw.xRot = 0.08f + ram * 0.65f + Mth.sin(phase) * 0.05f;
            leftFin.zRot = 0.25f + Mth.sin(phase) * 0.28f;
            rightFin.zRot = -leftFin.zRot;
            float amp = 0.14f + 0.14f * amount;
            tail0.xRot = Mth.sin(phase) * amp;
            tail1.xRot = Mth.sin(phase - 0.8f) * amp * 1.25f;
            fluke.xRot = Mth.sin(phase - 1.5f) * (amp * 1.5f);
        }
    }

    /** 2.8.0 Three-Headed Deep-Sea Marine Hydra (溟海三首蛟): armored chest, 3 swaying serpent necks & finned tail. */
    private static final class AbyssalHydraModel extends MonsterModel<CustomMonsters.AbyssalHydra> {
        private final ModelPart swim = part("swim");
        private final ModelPart neckC = part("neck_c");
        private final ModelPart neckL = part("neck_l");
        private final ModelPart neckR = part("neck_r");
        private final ModelPart jawC = part("jaw_c");
        private final ModelPart tail0 = part("tail_0");
        private final ModelPart tail1 = part("tail_1");
        private final ModelPart fluke = part("fluke");

        AbyssalHydraModel(ModelPart root) {
            super(root, "eye_c", "eye_l", "eye_r", "core");
        }

        static LayerDefinition layerDefinition() {
            MeshDefinition mesh = new MeshDefinition();
            PartDefinition root = mesh.getRoot();
            PartDefinition swim = root.addOrReplaceChild("swim", CubeListBuilder.create(), PartPose.offset(0f, 13f, 0f));
            PartDefinition body = box(swim, "body", PartPose.ZERO,
                0, 0, -6.5f, -4.5f, -6f, 13f, 9f, 13f);
            box(body, "core", PartPose.offset(0f, 0f, -6.2f),
                52, 0, -2f, -2f, -1f, 4f, 4f, 2f);
            box(body, "fin_l", PartPose.offsetAndRotation(6.5f, 1f, 0f, 0f, -0.35f, 0.2f),
                38, 22, 0f, -1f, -3f, 7f, 2f, 6f);
            box(body, "fin_r", PartPose.offsetAndRotation(-6.5f, 1f, 0f, 0f, 0.35f, -0.2f),
                38, 22, -7f, -1f, -3f, 7f, 2f, 6f);
            // Center head & neck
            PartDefinition neckC = box(body, "neck_c", PartPose.offsetAndRotation(0f, -3f, -5.5f, -0.25f, 0f, 0f),
                0, 22, -2.5f, -9f, -2.5f, 5f, 10f, 5f);
            PartDefinition headC = box(neckC, "head_c", PartPose.offset(0f, -9f, -1f),
                20, 22, -3.5f, -3f, -7f, 7f, 5f, 8f);
            box(headC, "jaw_c", PartPose.offset(0f, 2f, -1f),
                20, 35, -3f, 0f, -6f, 6f, 2f, 6f);
            box(headC, "eye_c", PartPose.offset(0f, -1f, -7.2f),
                52, 8, -2.5f, -1f, -0.5f, 5f, 2f, 1f);
            // Left head & neck
            PartDefinition neckL = box(body, "neck_l", PartPose.offsetAndRotation(4.5f, -2f, -4.5f, -0.15f, -0.35f, 0.25f),
                0, 22, -2f, -8f, -2f, 4f, 9f, 4f);
            PartDefinition headL = box(neckL, "head_l", PartPose.offset(0f, -8f, -1f),
                20, 22, -3f, -2.5f, -6f, 6f, 4.5f, 7f);
            box(headL, "eye_l", PartPose.offset(0f, -0.8f, -6.2f),
                52, 8, -2f, -0.8f, -0.5f, 4f, 1.6f, 1f);
            // Right head & neck
            PartDefinition neckR = box(body, "neck_r", PartPose.offsetAndRotation(-4.5f, -2f, -4.5f, -0.15f, 0.35f, -0.25f),
                0, 22, -2f, -8f, -2f, 4f, 9f, 4f);
            PartDefinition headR = box(neckR, "head_r", PartPose.offset(0f, -8f, -1f),
                20, 22, -3f, -2.5f, -6f, 6f, 4.5f, 7f);
            box(headR, "eye_r", PartPose.offset(0f, -0.8f, -6.2f),
                52, 8, -2f, -0.8f, -0.5f, 4f, 1.6f, 1f);
            // Swimming tail
            PartDefinition tail0 = box(body, "tail_0", PartPose.offset(0f, 0f, 7f),
                0, 44, -3.5f, -3f, 0f, 7f, 6f, 8f);
            PartDefinition tail1 = box(tail0, "tail_1", PartPose.offset(0f, 0f, 7.5f),
                24, 44, -2.5f, -2f, 0f, 5f, 4f, 8f);
            box(tail1, "fluke", PartPose.offset(0f, 0f, 7.5f),
                44, 44, -1f, -3.5f, 0f, 2f, 7f, 7f);
            return LayerDefinition.create(mesh, 64, 64);
        }

        @Override
        void animate(float walk, float amount, float age, float yaw, float pitch) {
            float phase = age * 0.22f;
            float snap = attack();
            swim.y = 13f + Mth.sin(phase * 0.75f) * 1.1f;
            swim.xRot = Mth.clamp(pitch * Mth.DEG_TO_RAD * 0.5f, -0.45f, 0.45f);
            neckC.xRot = -0.25f + Mth.sin(phase) * 0.14f + snap * 0.45f;
            neckC.yRot = Mth.clamp(yaw * Mth.DEG_TO_RAD * 0.5f, -0.45f, 0.45f);
            jawC.xRot = 0.12f + snap * 0.85f;
            neckL.xRot = -0.15f + Mth.sin(phase + 1.8f) * 0.18f + snap * 0.35f;
            neckL.yRot = -0.35f + Mth.cos(phase * 0.9f) * 0.15f;
            neckR.xRot = -0.15f + Mth.sin(phase + 3.6f) * 0.18f + snap * 0.35f;
            neckR.yRot = 0.35f - Mth.cos(phase * 0.9f) * 0.15f;
            float amp = 0.16f + 0.14f * amount;
            tail0.yRot = Mth.sin(phase) * amp;
            tail1.yRot = Mth.sin(phase - 0.8f) * amp * 1.25f;
            fluke.yRot = Mth.sin(phase - 1.6f) * 0.32f;
        }
    }
}
