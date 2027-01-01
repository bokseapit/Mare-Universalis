package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.*;

/**
 * Hand-held black-powder & Foundry steam firearms.
 * Balanced via reload cooldown and ammo cost; Foundry faction members enjoy exclusive heavy models & 35% discount.
 */
final class Firearms {
    private static final ThreadLocal<ServerPlayer> FIRING = new ThreadLocal<>();
    static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Archipelago.ID);

    static boolean firing(ServerPlayer p) {
        return FIRING.get() == p;
    }

    static void resetCooldowns(ServerPlayer p) {
        for (var gun : List.of(FLINTLOCK, MUSKET, REVOLVER, MORTAR)) p.getCooldowns().removeCooldown(gun.get());
    }

    static boolean overdrive(LivingEntity actor) {
        return actor.getPersistentData().getLong("arch_overdrive")>actor.level().getGameTime();
    }

    static int drillCooldown(int ticks,int tier,boolean accelerated,boolean reload) {
        double trained=tier>=2?.72:tier==1?.80:1;
        double steam=accelerated?(reload?.84:.80):1;
        return Math.max(1,(int)Math.round(ticks*Math.max(.58,trained*steam)));
    }

    static double drillDamage(int tier,boolean accelerated) {
        return 1+tier*.05+(accelerated?.08:0);
    }

    static double drillSpread(int tier,boolean accelerated) {
        double trained=tier>=2?.68:tier==1?.78:1;
        return Math.max(.50,trained*(accelerated?.80:1));
    }

    static void refillHeldMag(ServerPlayer p) {
        for (var hand : InteractionHand.values()) {
            var st = p.getItemInHand(hand);
            if (st.getItem() instanceof GunItem gun && gun.magSize > 1) {
                CustomData.update(DataComponents.CUSTOM_DATA, st, tag -> tag.putInt(MAG_TAG, gun.magSize));
            }
        }
    }

    /** 2.11.10 Refills every multi-shot firearm magazine across hotbar/inventory & offhand (used by Steam Watch). */
    static void refillAllMags(ServerPlayer p) {
        if (p == null) return;
        refillHeldMag(p);
        var inv = p.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            var st = inv.getItem(i);
            if (st.getItem() instanceof GunItem gun && gun.magSize > 1) {
                CustomData.update(DataComponents.CUSTOM_DATA, st, tag -> tag.putInt(MAG_TAG, gun.magSize));
            }
        }
    }

    static final DeferredItem<Item> LEAD_SHOT = ITEMS.registerSimpleItem("lead_shot", new Item.Properties());
    static final DeferredItem<Item> STEAM_SLUG = ITEMS.registerSimpleItem("steam_slug", new Item.Properties());

    static final DeferredItem<GunItem> FLINTLOCK = ITEMS.register("flintlock_pistol",
        () -> new GunItem("燧发手铳", 9.0f, 38.0, 26, 1, 26, 1, 0.035, false, false, 240));
    static final DeferredItem<GunItem> MUSKET = ITEMS.register("naval_musket",
        () -> new GunItem("海军滑膛长枪", 13.0f, 64.0, 42, 1, 42, 1, 0.012, false, false, 320));
    static final DeferredItem<GunItem> REVOLVER = ITEMS.register("foundry_revolver",
        () -> new GunItem("莱茵三管转轮铳", 9.5f, 46.0, 11, 3, 62, 1, 0.022, true, false, 420));
    static final DeferredItem<GunItem> MORTAR = ITEMS.register("foundry_mortar",
        () -> new GunItem("莱茵蒸汽霰弹臼炮", 5.6f, 26.0, 48, 1, 48, 5, 0.115, true, true, 360));

    private static final String MAG_TAG = "arch_revolver_mag";

    static int magRemaining(ItemStack stack) {
        if (!(stack.getItem() instanceof GunItem gun) || gun.magSize <= 1) return 1;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return gun.magSize;
        var tag = data.copyTag();
        if (!tag.contains(MAG_TAG, Tag.TAG_INT)) return gun.magSize;
        int v = tag.getInt(MAG_TAG);
        return v <= 0 || v > gun.magSize ? gun.magSize : v;
    }

    static void install(IEventBus bus) {
        ITEMS.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.COMBAT) {
                ITEMS.getEntries().forEach(i -> e.accept(i.get()));
            }
        });
    }

    static final class GunItem extends Item {
        final String label;
        final float baseDamage;
        final double range, spread;
        final int cooldown, magSize, reloadCooldown, pellets;
        final boolean foundrySpecial, blast;

        GunItem(String label, float dmg, double range, int cd, int magSize, int reloadCd, int pellets, double spread,
                boolean foundrySpecial, boolean blast, int durability) {
            super(new Item.Properties().stacksTo(1).durability(durability));
            this.label = label;
            this.baseDamage = dmg;
            this.range = range;
            this.cooldown = cd;
            this.magSize = magSize;
            this.reloadCooldown = reloadCd;
            this.pellets = pellets;
            this.spread = spread;
            this.foundrySpecial = foundrySpecial;
            this.blast = blast;
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (level.isClientSide) return InteractionResultHolder.sidedSuccess(stack, true);
            var sl = (ServerLevel) level;
            var sp = (ServerPlayer) player;

            boolean foundryArmor = FactionGear.wears(sp, "foundry");
            boolean freeShot = sp.isCreative() || (foundryArmor && sl.random.nextInt(5) == 0);
            boolean usedSteam = false;
            if (!freeShot) {
                if (foundrySpecial && Campaign.take(sp, STEAM_SLUG.get(), 1)) usedSteam = true;
                else if (Campaign.take(sp, LEAD_SHOT.get(), 1)) usedSteam = false;
                else if (Campaign.take(sp, STEAM_SLUG.get(), 1)) usedSteam = true;
                else {
                    Campaign.msg(sp, "缺少弹药（需标准铅弹或赤铜穿甲蒸汽弹）。");
                    return InteractionResultHolder.fail(stack);
                }
            } else if (foundrySpecial) {
                usedSteam = true;
            }

            // Compute balanced damage with martial attribute, Foundry physique mastery & steam slug bonus
            int foundryTier = Arcana.passiveTier(sl, sp.getUUID(), 7);
            boolean overdrive = overdrive(sp);
            double martialMult = Arcana.martialDamage(Arcana.stat(Arcana.hero(sl,sp.getUUID()),"martial"));
            double foundryMult = drillDamage(foundryTier,overdrive);
            double slugMult = usedSteam ? 1.30 : 1.0;
            double qualityMult = 1.0 + Arsenal.qualityOf(stack).dmgBonusPct;
            float dmg = (float) (baseDamage * martialMult * foundryMult * slugMult * qualityMult);
            double effectiveSpread = spread * drillSpread(foundryTier,overdrive);

            Vec3 eye = sp.getEyePosition();
            Vec3 look = sp.getLookAngle();
            Vec3 muzzle = eye.add(look.scale(0.85));
            sl.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, muzzle.x, muzzle.y, muzzle.z, blast ? 10 : 5, 0.15, 0.12, 0.15, 0.03);
            sl.sendParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, blast ? 8 : (overdrive ? 7 : 4), 0.08, 0.08, 0.08, 0.06);
            sl.playSound(null, sp.blockPosition(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS,
                blast ? 1.5f : 1.0f, blast ? 0.85f : foundrySpecial ? 1.35f : 1.15f);

            int hits = 0;
            for (int i = 0; i < pellets; i++) {
                Vec3 dir = look.add(
                    sl.random.nextGaussian() * effectiveSpread,
                    sl.random.nextGaussian() * effectiveSpread,
                    sl.random.nextGaussian() * effectiveSpread
                ).normalize();
                Vec3 end = eye.add(dir.scale(range));
                var blockHit = sl.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, sp));
                Vec3 clipped = blockHit.getType() != HitResult.Type.MISS ? blockHit.getLocation() : end;
                Vec3 stop = clipped.distanceToSqr(eye) <= (range + 4) * (range + 4) ? clipped : end;

                LivingEntity hitEntity = null;
                double bestD = eye.distanceToSqr(stop);
                var box = new AABB(eye, stop).inflate(0.6);
                for (var ent : sl.getEntitiesOfClass(LivingEntity.class, box, e -> e != sp && e.isAlive() && !e.isSpectator())) {
                    var clip = ent.getBoundingBox().inflate(0.28).clip(eye, stop);
                    if (clip.isPresent()) {
                        double d = eye.distanceToSqr(clip.get());
                        if (d < bestD) { bestD = d; hitEntity = ent; stop = clip.get(); }
                    }
                }
                // Brief tracer particles (overdrive adds golden brass-ember sparks)
                for (int k = 1; k <= 4; k++) {
                    Vec3 p = eye.lerp(stop, k / 4.0);
                    sl.sendParticles(overdrive && k % 2 == 0 ? ParticleTypes.CRIT : ParticleTypes.SMOKE, p.x, p.y, p.z, 1, 0, 0, 0, 0);
                }
                if (hitEntity != null) {
                    hitEntity.invulnerableTime = 0; // Allow multi-pellet shotgun hits to register cleanly
                    var previous = FIRING.get();
                    FIRING.set(sp);
                    try {
                        hitEntity.hurt(sl.damageSources().playerAttack(sp), dmg);
                    } finally {
                        if (previous == null) FIRING.remove();
                        else FIRING.set(previous);
                    }
                    if (blast) {
                        hitEntity.push(dir.x * 0.55, 0.18, dir.z * 0.55);
                        if (hitEntity instanceof Player vp && vp.isBlocking()) vp.disableShield();
                    }
                    hits++;
                }
            }

            boolean reloadingCylinder = false;
            int baseCd = cooldown;
            if (magSize > 1) {
                int left = magRemaining(stack) - 1;
                if (left <= 0) {
                    reloadingCylinder = true;
                    baseCd = reloadCooldown;
                    CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(MAG_TAG, magSize));
                } else {
                    int rem = left;
                    CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(MAG_TAG, rem));
                    sp.displayClientMessage(Component.literal("§e[" + label + "] §f余弹 " + rem + "/" + magSize), true);
                }
            }
            int cd = drillCooldown(baseCd,foundryTier,overdrive,reloadingCylinder);
            if (foundryArmor) cd = Math.max(reloadingCylinder ? 40 : 6, (int) Math.round(cd * (reloadingCylinder ? 0.82 : 0.75)));
            if (reloadingCylinder) {
                sl.playSound(null, sp.blockPosition(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.85f, 1.25f);
                sp.displayClientMessage(Component.literal("§6[" + label + "] §f三发弹巢打空，重新装填中（"
                    + String.format(Locale.ROOT, "%.1f", cd / 20.0) + "秒）…"), true);
            }
            sp.getCooldowns().addCooldown(this, cd);
            if (!sp.isCreative()) stack.hurtAndBreak(1, sp, hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
            return InteractionResultHolder.consume(stack);
        }

        @Override
        public boolean isValidRepairItem(ItemStack toRepair, ItemStack repair) {
            return repair.is(OccultItems.FOUNDRY_TEMPER_INGOT.get()) || super.isValidRepairItem(toRepair, repair);
        }

        @Override
        public void appendHoverText(ItemStack st, TooltipContext ctx, List<Component> tip, TooltipFlag flag) {
            tip.add(Component.literal((foundrySpecial ? "莱茵工联特制火器" : "航海火器")
                + " · 伤害 " + baseDamage + (pellets > 1 ? "×" + pellets : "") + " · 射程 " + (int) range + "格").withStyle(ChatFormatting.GOLD));
            if (magSize > 1) {
                tip.add(Component.literal("弹巢 " + magRemaining(st) + "/" + magSize + " · 连发间隔 "
                    + String.format(Locale.ROOT, "%.2f", cooldown / 20.0) + "秒 · 空仓装填 "
                    + String.format(Locale.ROOT, "%.1f", reloadCooldown / 20.0) + "秒").withStyle(ChatFormatting.AQUA));
            } else {
                tip.add(Component.literal("装填 " + String.format(Locale.ROOT, "%.1f", cooldown / 20.0) + "秒 · 消耗铅弹/莱茵蒸汽弹(+30%伤害)").withStyle(ChatFormatting.GRAY));
            }
            Arsenal.appendQualityTooltip(st, tip);
        }
    }
}
