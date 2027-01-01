package cn.archipelago;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.SmoothSwimmingLookControl;
import net.minecraft.world.entity.ai.control.SmoothSwimmingMoveControl;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.ai.goal.RandomSwimmingGoal;
import net.minecraft.world.entity.ai.goal.target.HurtByTargetGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.ai.navigation.WaterBoundPathNavigation;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class CustomMonsters {
    private static final DeferredRegister<EntityType<?>> TYPES =
        DeferredRegister.create(Registries.ENTITY_TYPE, Archipelago.ID);

    public static final Supplier<EntityType<StoneColossus>> STONE_COLOSSUS =
        register("stone_colossus", StoneColossus::new, 1.15f, 2.35f);
    public static final Supplier<EntityType<MistWraith>> MIST_WRAITH =
        register("mist_wraith", MistWraith::new, 0.85f, 2.15f);
    public static final Supplier<EntityType<ReefDrake>> REEF_DRAKE =
        register("reef_drake", ReefDrake::new, 1.35f, 1.15f);
    public static final Supplier<EntityType<AbyssSerpent>> ABYSS_SERPENT =
        register("abyss_serpent", AbyssSerpent::new, 1.45f, 1.05f);
    public static final Supplier<EntityType<TideTitan>> TIDE_TITAN =
        register("tide_titan", TideTitan::new, 1.25f, 2.25f);
    public static final Supplier<EntityType<StormRay>> STORM_RAY =
        register("storm_ray", StormRay::new, 1.90f, 0.75f);
    public static final Supplier<EntityType<AbyssalCultist>> ABYSSAL_CULTIST =
        register("abyssal_cultist", AbyssalCultist::new, 0.78f, 2.08f);
    public static final Supplier<EntityType<AbyssalLeviathan>> ABYSSAL_LEVIATHAN =
        register("abyssal_leviathan", AbyssalLeviathan::new, 2.45f, 2.25f);
    // 2.8.0 Three new massive ship-hunting ocean monsters (non-insect marine beasts)
    public static final Supplier<EntityType<KrakenMaw>> KRAKEN_MAW =
        register("kraken_maw", KrakenMaw::new, 2.55f, 2.20f);
    public static final Supplier<EntityType<FrostWhale>> FROST_WHALE =
        register("frost_whale", FrostWhale::new, 2.80f, 2.05f);
    public static final Supplier<EntityType<AbyssalHydra>> ABYSSAL_HYDRA =
        register("abyssal_hydra", AbyssalHydra::new, 2.50f, 2.15f);

    private CustomMonsters() {}

    private static <T extends ArchipelagoMonster> Supplier<EntityType<T>> register(
        String id, EntityType.EntityFactory<T> factory, float width, float height
    ) {
        return TYPES.register(id, () -> EntityType.Builder.of(factory, MobCategory.MONSTER)
            .sized(width, height).clientTrackingRange(10).updateInterval(2).build(Archipelago.ID + ":" + id));
    }

    public static void install(IEventBus bus) {
        TYPES.register(bus);
        bus.addListener(CustomMonsters::registerAttributes);
    }

    private static void registerAttributes(EntityAttributeCreationEvent event) {
        attributes(event, STONE_COLOSSUS, 94, 13, 13, 0.27, 0.72);
        attributes(event, MIST_WRAITH, 82, 12, 7, 0.34, 0.24);
        attributes(event, REEF_DRAKE, 102, 14, 10, 0.35, 0.42);
        attributes(event, ABYSS_SERPENT, 180, 16, 13, 0.37, 0.52);
        attributes(event, TIDE_TITAN, 242, 18, 16, 0.30, 0.88);
        attributes(event, STORM_RAY, 188, 17, 11, 0.38, 0.38);
        attributes(event, ABYSSAL_CULTIST, 118, 14, 10, 0.34, 0.40);
        attributes(event, ABYSSAL_LEVIATHAN, 1024, 26, 20, 0.35, 1.0);
        attributes(event, KRAKEN_MAW, 318, 19, 15, 0.38, 0.88);
        attributes(event, FROST_WHALE, 380, 21, 18, 0.37, 0.94);
        attributes(event, ABYSSAL_HYDRA, 358, 20, 16, 0.39, 0.88);
    }

    private static void attributes(EntityAttributeCreationEvent event,
                                   Supplier<? extends EntityType<? extends ArchipelagoMonster>> type,
                                   double health, double attack, double armor, double speed, double resistance) {
        event.put(type.get(), Monster.createMonsterAttributes()
            .add(Attributes.MAX_HEALTH, health).add(Attributes.ATTACK_DAMAGE, attack)
            .add(Attributes.ARMOR, armor).add(Attributes.MOVEMENT_SPEED, speed)
            .add(Attributes.KNOCKBACK_RESISTANCE, resistance).add(Attributes.FOLLOW_RANGE, 48)
            .add(Attributes.SCALE, 1).build());
    }

    public abstract static class ArchipelagoMonster extends Monster {
        private static final EntityDataAccessor<Integer> VARIANT =
            SynchedEntityData.defineId(ArchipelagoMonster.class, EntityDataSerializers.INT);

        protected ArchipelagoMonster(EntityType<? extends ArchipelagoMonster> type, Level level) {
            super(type, level);
        }

        @Override
        protected void defineSynchedData(SynchedEntityData.Builder builder) {
            super.defineSynchedData(builder);
            builder.define(VARIANT, 0);
        }

        public final void setVariant(int variant) {
            entityData.set(VARIANT, variant);
        }

        public final int variant() {
            return entityData.get(VARIANT);
        }

        @Override
        public void addAdditionalSaveData(CompoundTag data) {
            super.addAdditionalSaveData(data);
            data.putInt("Variant", variant());
        }

        @Override
        public void readAdditionalSaveData(CompoundTag data) {
            super.readAdditionalSaveData(data);
            setVariant(data.getInt("Variant"));
        }

        @Override
        public final boolean removeWhenFarAway(double distance) {
            return false;
        }

        @Override
        protected void registerGoals() {
            goalSelector.addGoal(0, new FloatGoal(this));
            goalSelector.addGoal(2, new TacticalCombatGoal(this, 1.28));
            goalSelector.addGoal(5, new RandomStrollGoal(this, 0.92));
            goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 12));
            goalSelector.addGoal(7, new RandomLookAroundGoal(this));
            targetSelector.addGoal(1, new HurtByTargetGoal(this).setAlertOthers());
            targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(
                this, Folk.class, 6, true, false,
                target -> Monsters.isValidTarget(this, target, false)));
            targetSelector.addGoal(3, new NearestAttackableTargetGoal<>(
                this, Player.class, 6, true, false,
                target -> Monsters.isValidTarget(this, target, false)));
        }

        @Override
        public void aiStep() {
            super.aiStep();
            if (!level().isClientSide && level() instanceof net.minecraft.server.level.ServerLevel sl
                && !(this instanceof SeaMonster) && (tickCount + getId()) % 6 == 0) {
                Monsters.stepLandTactics(sl, this);
            }
        }
    }

    /**
     * Conflict-free melee & battle-caster goal:
     * - Pure melee & agile cultist zealots pursue briskly with zero pathing interruption.
     * - Ranged casters (Mist Wraith, Tide Priest, High Priest) strafe smoothly via MoveControl inside their
     *   casting band while verifying solid ground so they never stall or step off coastal reefs!
     */
    private static final class TacticalCombatGoal extends MeleeAttackGoal {
        private final ArchipelagoMonster actor;
        private int strafeDir;
        private int strafeFlipTick;

        TacticalCombatGoal(ArchipelagoMonster actor, double speed) {
            super(actor, speed, true);
            this.actor = actor;
            this.strafeDir = (actor.getId() & 1) == 0 ? 1 : -1;
        }

        private boolean isCaster() {
            int k = Monsters.kindOf(actor);
            return k == 1 || k == 17 || k == 18;
        }

        @Override
        public void tick() {
            var target = actor.getTarget();
            if (target == null || !target.isAlive() || !isCaster()) {
                super.tick();
                return;
            }
            double distSq = actor.distanceToSqr(target);
            boolean los = actor.getSensing().hasLineOfSight(target);
            actor.getLookControl().setLookAt(target, 42.0f, 35.0f);
            if (los && distSq >= 18.0 && distSq <= 115.0) {
                actor.getNavigation().stop();
                if (actor.tickCount >= strafeFlipTick) {
                    strafeDir = -strafeDir;
                    strafeFlipTick = actor.tickCount + 45 + actor.getRandom().nextInt(35);
                }
                Vec3 diff = target.position().subtract(actor.position()).multiply(1, 0, 1);
                double len = diff.length();
                if (len > 0.2) {
                    Vec3 f = diff.scale(1.0 / len);
                    Vec3 lat = new Vec3(-f.z * strafeDir, 0, f.x * strafeDir);
                    double fwd = 0.0;
                    if (distSq < 32.0) {
                        BlockPos backPos = BlockPos.containing(actor.position().subtract(f.scale(1.8)));
                        if (BattleDrill.ground(actor.level(), backPos)) fwd = -0.65;
                    } else if (distSq > 84.0) {
                        fwd = 0.65;
                    }
                    double side = 1.0;
                    BlockPos sidePos = BlockPos.containing(actor.position().add(lat.scale(1.6)));
                    if (!BattleDrill.ground(actor.level(), sidePos)) {
                        strafeDir = -strafeDir;
                        lat = lat.scale(-1.0);
                        BlockPos altPos = BlockPos.containing(actor.position().add(lat.scale(1.6)));
                        if (!BattleDrill.ground(actor.level(), altPos)) side = 0.0;
                    }
                    Vec3 step = f.scale(fwd).add(lat.scale(side));
                    if (step.lengthSqr() > 0.01) {
                        Vec3 dest = actor.position().add(step.normalize().scale(1.6));
                        actor.getMoveControl().setWantedPosition(dest.x, actor.getY(), dest.z, 1.22);
                    }
                }
                return;
            }
            super.tick();
        }
    }

    public static final class StoneColossus extends ArchipelagoMonster {
        StoneColossus(EntityType<StoneColossus> type, Level level) {
            super(type, level);
        }

        @Override
        protected void playStepSound(BlockPos pos, BlockState state) {
            playSound(SoundEvents.IRON_GOLEM_STEP, 0.85f, 0.72f);
        }

        @Override
        protected SoundEvent getHurtSound(DamageSource source) {
            return SoundEvents.IRON_GOLEM_HURT;
        }

        @Override
        protected SoundEvent getDeathSound() {
            return SoundEvents.IRON_GOLEM_DEATH;
        }
    }

    public static final class MistWraith extends ArchipelagoMonster {
        MistWraith(EntityType<MistWraith> type, Level level) {
            super(type, level);
        }

        @Override
        public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
            return false;
        }

        @Override
        protected void playStepSound(BlockPos pos, BlockState state) {}
    }

    public static final class ReefDrake extends ArchipelagoMonster {
        ReefDrake(EntityType<ReefDrake> type, Level level) {
            super(type, level);
        }
    }

    private abstract static class SeaMonster extends ArchipelagoMonster {
        SeaMonster(EntityType<? extends SeaMonster> type, Level level, float swimSpeed) {
            super(type, level);
            moveControl = new SmoothSwimmingMoveControl(this, 65, 12, swimSpeed, 0.12f, false);
            lookControl = new SmoothSwimmingLookControl(this, 20);
        }

        @Override
        protected void registerGoals() {
            goalSelector.addGoal(2, new MeleeAttackGoal(this, 1.32, true));
            goalSelector.addGoal(5, new RandomSwimmingGoal(this, 0.92, 16));
            goalSelector.addGoal(7, new RandomLookAroundGoal(this));
            targetSelector.addGoal(1, new HurtByTargetGoal(this).setAlertOthers());
            targetSelector.addGoal(2, new NearestAttackableTargetGoal<>(
                this, Folk.class, 8, true, false,
                target -> Monsters.isValidTarget(this, target, true)));
            targetSelector.addGoal(3, new NearestAttackableTargetGoal<>(
                this, Player.class, 8, true, false,
                target -> Monsters.isValidTarget(this, target, true)));
        }

        @Override
        public void aiStep() {
            super.aiStep();
            if (!level().isClientSide && level() instanceof net.minecraft.server.level.ServerLevel sl
                && (tickCount + getId()) % 4 == 0) {
                Monsters.stepSeaOrbit(sl, this);
            }
        }

        @Override
        public void setTarget(net.minecraft.world.entity.LivingEntity target) {
            if (target != null && level() instanceof net.minecraft.server.level.ServerLevel sl
                && Monsters.isRetreatingFromIsland(sl, this)) {
                super.setTarget(null);
                return;
            }
            super.setTarget(target);
        }

        @Override
        protected PathNavigation createNavigation(Level level) {
            return new WaterBoundPathNavigation(this, level);
        }

        @Override
        public final boolean canDrownInFluidType(FluidType fluid) {
            return fluid != NeoForgeMod.WATER_TYPE.value() && super.canDrownInFluidType(fluid);
        }

        @Override
        public final boolean isPushedByFluid() {
            return false;
        }

        @Override
        public void travel(Vec3 input) {
            if (isEffectiveAi() && isInWater()) {
                moveRelative(getSpeed(), input);
                move(MoverType.SELF, getDeltaMovement());
                setDeltaMovement(getDeltaMovement().scale(0.86));
            } else {
                super.travel(input);
            }
        }
    }

    public static final class AbyssSerpent extends SeaMonster {
        AbyssSerpent(EntityType<AbyssSerpent> type, Level level) {
            super(type, level, 0.80f);
        }
    }

    public static final class TideTitan extends SeaMonster {
        TideTitan(EntityType<TideTitan> type, Level level) {
            super(type, level, 0.62f);
        }
    }

    public static final class StormRay extends SeaMonster {
        StormRay(EntityType<StormRay> type, Level level) {
            super(type, level, 0.90f);
        }
    }

    public static final class KrakenMaw extends SeaMonster {
        KrakenMaw(EntityType<KrakenMaw> type, Level level) {
            super(type, level, 0.84f);
        }
    }

    public static final class FrostWhale extends SeaMonster {
        FrostWhale(EntityType<FrostWhale> type, Level level) {
            super(type, level, 0.82f);
        }
    }

    public static final class AbyssalHydra extends SeaMonster {
        AbyssalHydra(EntityType<AbyssalHydra> type, Level level) {
            super(type, level, 0.88f);
        }
    }

    public static final class AbyssalCultist extends ArchipelagoMonster {
        AbyssalCultist(EntityType<AbyssalCultist> type, Level level) {
            super(type, level);
        }

        @Override
        public boolean causeFallDamage(float distance, float multiplier, DamageSource source) {
            return false;
        }

        @Override
        protected SoundEvent getHurtSound(DamageSource source) {
            return SoundEvents.EVOKER_HURT;
        }

        @Override
        protected SoundEvent getDeathSound() {
            return SoundEvents.EVOKER_DEATH;
        }
    }

    public static final class AbyssalLeviathan extends SeaMonster {
        AbyssalLeviathan(EntityType<AbyssalLeviathan> type, Level level) {
            super(type, level, 0.95f);
        }

        @Override
        protected SoundEvent getHurtSound(DamageSource source) {
            return SoundEvents.ELDER_GUARDIAN_HURT;
        }

        @Override
        protected SoundEvent getDeathSound() {
            return SoundEvents.ELDER_GUARDIAN_DEATH;
        }

        @Override
        public boolean fireImmune() {
            return true;
        }
    }
}
