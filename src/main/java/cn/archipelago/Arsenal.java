package cn.archipelago;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.item.Tier;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.ItemAbility;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.AnvilUpdateEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.CriticalHitEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import cn.archipelago.IslandLayout.HarborStyle;
import dev.ryanhcode.sable.Sable;

final class Arsenal {
    enum Quality {
        CRUDE(0, "粗制", ChatFormatting.GRAY, -0.10, -1, 0.85, 0.78),
        FINE(1, "精良", ChatFormatting.WHITE, 0.0, 0, 1.00, 1.00),
        EXQUISITE(2, "名匠", ChatFormatting.AQUA, 0.10, 1, 1.18, 1.28),
        MASTERWORK(3, "大师", ChatFormatting.LIGHT_PURPLE, 0.20, 2, 1.38, 1.65),
        LEGENDARY(4, "传奇", ChatFormatting.GOLD, 0.32, 3, 1.65, 2.20);

        final int id;
        final String label;
        final ChatFormatting color;
        final double dmgBonusPct;
        final int armorBonus;
        final double durabilityMult;
        final double priceMult;

        Quality(int id, String label, ChatFormatting color, double dmgBonusPct, int armorBonus,
                double durabilityMult, double priceMult) {
            this.id = id;
            this.label = label;
            this.color = color;
            this.dmgBonusPct = dmgBonusPct;
            this.armorBonus = armorBonus;
            this.durabilityMult = durabilityMult;
            this.priceMult = priceMult;
        }

        double toughnessBonus() {
            return switch (this) {
                case MASTERWORK -> 0.5;
                case LEGENDARY -> 1.0;
                default -> 0;
            };
        }
    }

    private enum Form { HALBERD, BATTLEAXE, SCIMITAR, RAPIER, WARHAMMER, CUTLASS }

    private static final Quality[] QUALITIES = Quality.values();
    private static final HarborStyle[] STYLES = Arrays.stream(HarborStyle.values())
        .filter(style -> FactionGear.TRAITS.containsKey(style.getSerializedName()))
        .toArray(HarborStyle[]::new);
    private static final ArmorItem.Type[] ARMOR_SLOTS = {
        ArmorItem.Type.HELMET, ArmorItem.Type.CHESTPLATE, ArmorItem.Type.LEGGINGS, ArmorItem.Type.BOOTS
    };
    private static final String QUALITY_TAG = "arch_quality";
    private static final String QUALITY_MODIFIER_PREFIX = "quality/";
    private static final String SHIELD_BREAK_UNTIL = "archipelago.shield_break_until";
    private static final String FRACTURE_UNTIL = "archipelago.armor_fracture_until";
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Archipelago.ID);
    static final DeferredItem<Blade> IRON_HALBERD = blade("iron_halberd", 2, Form.HALBERD, 4, -2.65f, 0.85);
    static final DeferredItem<Blade> STEEL_HALBERD = blade("steel_halberd", 3, Form.HALBERD, 5, -2.75f, 1.15);
    static final DeferredItem<Blade> IRON_BATTLEAXE = blade("iron_battleaxe", 2, Form.BATTLEAXE, 6, -3.15f, 0.45);
    static final DeferredItem<Blade> STEEL_BATTLEAXE = blade("steel_battleaxe", 3, Form.BATTLEAXE, 7, -3.05f, 0.65);
    static final DeferredItem<Blade> IRON_SCIMITAR = blade("iron_scimitar", 2, Form.SCIMITAR, 3, -2.05f, 0);
    static final DeferredItem<Blade> STEEL_SCIMITAR = blade("steel_scimitar", 3, Form.SCIMITAR, 3, -1.95f, 0);
    static final DeferredItem<Blade> IRON_RAPIER = blade("iron_rapier", 2, Form.RAPIER, 2, -1.65f, 0);
    static final DeferredItem<Blade> STEEL_RAPIER = blade("steel_rapier", 3, Form.RAPIER, 2, -1.55f, 0);
    static final DeferredItem<Blade> IRON_WARHAMMER = blade("iron_warhammer", 2, Form.WARHAMMER, 6, -3.25f, 0);
    static final DeferredItem<Blade> STEEL_WARHAMMER = blade("steel_warhammer", 3, Form.WARHAMMER, 8, -3.30f, 0);
    static final DeferredItem<Blade> NAVAL_CUTLASS = blade("naval_cutlass", 2, Form.CUTLASS, 3, -1.90f, 0);
    static final DeferredItem<HeavyLongbow> HEAVY_LONGBOW = ITEMS.register("heavy_longbow", HeavyLongbow::new);
    private static final List<DeferredItem<? extends Item>> TIER_2 = List.of(
        IRON_HALBERD, IRON_BATTLEAXE, IRON_SCIMITAR, IRON_RAPIER, IRON_WARHAMMER, NAVAL_CUTLASS);
    private static final List<DeferredItem<? extends Item>> TIER_3 = List.of(
        STEEL_HALBERD, STEEL_BATTLEAXE, STEEL_SCIMITAR, STEEL_RAPIER, STEEL_WARHAMMER, HEAVY_LONGBOW);

    private Arsenal() {}

    static void install(IEventBus bus) {
        ITEMS.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent event) -> {
            if (event.getTabKey() == CreativeModeTabs.COMBAT) {
                for (var item : ITEMS.getEntries()) event.accept(item.get());
            }
        });
        NeoForge.EVENT_BUS.addListener(Arsenal::onCriticalHit);
        NeoForge.EVENT_BUS.addListener(Arsenal::onShieldBlock);
        NeoForge.EVENT_BUS.addListener(Arsenal::onIncomingDamage);
        NeoForge.EVENT_BUS.addListener(Arsenal::onDamage);
        NeoForge.EVENT_BUS.addListener(Arsenal::onStartBlocking);
        NeoForge.EVENT_BUS.addListener(Arsenal::tickCombatGear);
        NeoForge.EVENT_BUS.addListener(Arsenal::onAnvilUpdate);
    }

    static boolean isMundaneModGear(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.isDamageableItem()) return false;
        Item item = stack.getItem();
        return item instanceof Blade || item instanceof HeavyLongbow
            || item instanceof FactionGear.CulturalSword || item instanceof FactionGear.CulturalArmor
            || item instanceof Firearms.GunItem;
    }

    /** Repairs a damaged mod mundane weapon/firearm/armor by 50% of its max durability. */
    static boolean repairMundaneStack(ItemStack stack) {
        if (!isMundaneModGear(stack) || !stack.isDamaged()) return false;
        int restore = Math.max(1, (int) Math.ceil(stack.getMaxDamage() * 0.50));
        stack.setDamageValue(Math.max(0, stack.getDamageValue() - restore));
        return true;
    }

    /**
     * 2.15.16 Anvil repair integration:
     * - Foundry Temper Ingot (莱茵秘钢修补锭) repairs mod mundane weapons, firearms, bows & armor (50% max durability per ingot).
     * - Astral Repair Crystal (星髓缀灵晶) repairs mystical Relics (50% max durability per crystal).
     */
    private static void onAnvilUpdate(AnvilUpdateEvent event) {
        ItemStack left = event.getLeft();
        ItemStack right = event.getRight();
        if (left.isEmpty() || right.isEmpty() || !left.isDamaged()) return;
        boolean mundane = isMundaneModGear(left) && right.is(OccultItems.FOUNDRY_TEMPER_INGOT.get());
        boolean relic = Relics.isRelic(left) && right.is(OccultItems.ASTRAL_REPAIR_CRYSTAL.get());
        if (!mundane && !relic) {
            // Prevent cross-using wrong repair materials on Relics
            if (Relics.isRelic(left) && right.is(OccultItems.FOUNDRY_TEMPER_INGOT.get())) event.setCanceled(true);
            return;
        }
        int max = Math.max(1, left.getMaxDamage());
        int dmg = left.getDamageValue();
        int step = Math.max(1, (int) Math.ceil(max * 0.50));
        int needed = Math.min(right.getCount(), Math.max(1, (dmg + step - 1) / step));
        ItemStack out = left.copy();
        out.setDamageValue(Math.max(0, dmg - step * needed));
        String rename = event.getName();
        if (rename != null && !rename.isBlank() && !rename.equals(left.getHoverName().getString())) {
            out.set(DataComponents.CUSTOM_NAME, Component.literal(rename));
        }
        event.setOutput(out);
        event.setMaterialCost(needed);
        event.setCost(relic ? needed * 2 : needed);
    }

    static ItemStack applyQuality(ItemStack stack, Quality q) {
        Objects.requireNonNull(q);
        if (stack.isEmpty() || stack.getMaxDamage() <= 0) return stack;
        Item item = stack.getItem();
        boolean weapon = item instanceof Blade || item instanceof FactionGear.CulturalSword;
        boolean gun = item instanceof Firearms.GunItem;
        if (!weapon && !gun && !(item instanceof ArmorItem) && !(item instanceof HeavyLongbow)) return stack;

        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(QUALITY_TAG, q.id));
        var current = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        if (current.modifiers().isEmpty()) {
            current = item.getDefaultAttributeModifiers().withTooltip(current.showInTooltip());
        }
        var entries = new ArrayList<>(current.modifiers());
        entries.removeIf(entry -> {
            var id = entry.modifier().id();
            return id.getNamespace().equals(Archipelago.ID) && id.getPath().startsWith(QUALITY_MODIFIER_PREFIX);
        });
        var modifiers = new ItemAttributeModifiers(List.copyOf(entries), current.showInTooltip());
        if (weapon && q.dmgBonusPct != 0) {
            modifiers = modifiers.withModifierAdded(Attributes.ATTACK_DAMAGE,
                modifier(QUALITY_MODIFIER_PREFIX + "damage", q.dmgBonusPct, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL),
                EquipmentSlotGroup.MAINHAND);
        } else if (item instanceof ArmorItem armor) {
            var slot = EquipmentSlotGroup.bySlot(armor.getEquipmentSlot());
            var name = armor.getType().getName();
            if (q.armorBonus != 0) modifiers = armorModifier(modifiers, Attributes.ARMOR, name, q.armorBonus, slot);
            if (q.toughnessBonus() != 0) {
                modifiers = armorModifier(modifiers, Attributes.ARMOR_TOUGHNESS, name, q.toughnessBonus(), slot);
            }
        }
        if (!modifiers.equals(current)) stack.set(DataComponents.ATTRIBUTE_MODIFIERS, modifiers);

        int oldMax = stack.getMaxDamage();
        int baseMax = stack.getPrototype().getOrDefault(DataComponents.MAX_DAMAGE, oldMax);
        int newMax = Math.max(1, (int) Math.round(baseMax * q.durabilityMult));
        if (oldMax != newMax) {
            int wear = (int) Math.round((double) stack.getDamageValue() * newMax / oldMax);
            stack.set(DataComponents.MAX_DAMAGE, newMax);
            stack.setDamageValue(Math.min(newMax - 1, wear));
        }
        return stack;
    }

    private static ItemAttributeModifiers armorModifier(ItemAttributeModifiers mods, Holder<Attribute> attribute,
                                                        String slotName, double amount, EquipmentSlotGroup slot) {
        return mods.withModifierAdded(attribute,
            modifier(QUALITY_MODIFIER_PREFIX + slotName, amount, AttributeModifier.Operation.ADD_VALUE), slot);
    }

    private static AttributeModifier modifier(String id, double amount, AttributeModifier.Operation operation) {
        return new AttributeModifier(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, id), amount, operation);
    }

    static Quality qualityOf(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return Quality.FINE;
        var tag = data.copyTag();
        if (!tag.contains(QUALITY_TAG, Tag.TAG_INT)) return Quality.FINE;
        int id = tag.getInt(QUALITY_TAG);
        return id >= 0 && id < QUALITIES.length ? QUALITIES[id] : Quality.FINE;
    }

    static Quality rollQuality(RandomSource rng, int minTier, int maxTier) {
        int min = Math.clamp(minTier, 0, QUALITIES.length - 1);
        int max = Math.clamp(maxTier, 0, QUALITIES.length - 1);
        if (min > max) throw new IllegalArgumentException("Reversed quality range: " + minTier + ".." + maxTier);
        return QUALITIES[min + rng.nextInt(max - min + 1)];
    }

    static ItemStack randomWeapon(RandomSource rng, int tier, Quality q) {
        int rank = Math.clamp(tier, 1, 4);
        var weapons = switch (rank) {
            case 2 -> TIER_2;
            case 3 -> TIER_3;
            default -> List.<DeferredItem<? extends Item>>of();
        };
        int choice = rng.nextInt(weapons.size() + STYLES.length);
        Item item = choice < weapons.size() ? weapons.get(choice).get()
            : Campaign.weapon(STYLES[choice - weapons.size()], rank);
        return applyQuality(new ItemStack(item), q);
    }

    static ItemStack randomArmor(RandomSource rng, HarborStyle style, int tier, Quality q) {
        HarborStyle culture = style == HarborStyle.WILD ? HarborStyle.NEUTRAL : style;
        String prefix = FactionGear.prefix(culture.getSerializedName(), Math.clamp(tier, 1, 4));
        String slot = ARMOR_SLOTS[rng.nextInt(ARMOR_SLOTS.length)].getName();
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, prefix + "_" + slot));
        return applyQuality(new ItemStack(item), q);
    }

    static void appendQualityTooltip(ItemStack stack, List<Component> tip) {
        Quality q = qualityOf(stack);
        boolean armor = stack.getItem() instanceof ArmorItem;
        Component label = Component.translatableWithFallback("quality.archipelago." + q.name().toLowerCase(Locale.ROOT), q.label);
        tip.add(Component.translatable("quality.archipelago.tier", label).withStyle(q.color));
        Component combat = armor
            ? Component.translatable("quality.archipelago.armor", signed(q.armorBonus), signed(q.toughnessBonus()))
            : Component.translatable(stack.getItem() instanceof HeavyLongbow
                ? "quality.archipelago.arrow" : "quality.archipelago.damage", signed(Math.round(q.dmgBonusPct * 100)));
        tip.add(Component.translatable("quality.archipelago.affixes", combat,
            signed(Math.round((q.durabilityMult - 1) * 100))).withStyle(ChatFormatting.GRAY));
    }

    private static String signed(double amount) {
        return (amount >= 0 ? "+" : "") + ItemAttributeModifiers.ATTRIBUTE_MODIFIER_FORMAT.format(amount);
    }

    static boolean isCombatConsumable(ItemStack stack) {
        return OccultItems.isCombatConsumable(stack);
    }

    static ItemStack arenaWeapon(String rule, RandomSource rng) {
        Item item = switch (rule) {
            case "sword_shield" -> Items.IRON_SWORD;
            case "polearm" -> IRON_HALBERD.get();
            case "heavy" -> IRON_WARHAMMER.get();
            case "fencing" -> IRON_RAPIER.get();
            case "archery" -> HEAVY_LONGBOW.get();
            case "firearm" -> Firearms.FLINTLOCK.get();
            default -> TIER_2.get(rng.nextInt(TIER_2.size())).get();
        };
        return applyQuality(new ItemStack(item), Quality.FINE);
    }

    private static DeferredItem<Blade> blade(String id, int rank, Form form, int damage, float speed, double reach) {
        Tier tier = rank == 2 ? Tiers.IRON : Tiers.DIAMOND;
        var attributes = SwordItem.createAttributes(tier, damage, speed);
        if (reach != 0) {
            attributes = attributes.withModifierAdded(Attributes.ENTITY_INTERACTION_RANGE,
                modifier("halberd_reach", reach, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        }
        if (form == Form.SCIMITAR) {
            attributes = attributes.withModifierAdded(Attributes.SWEEPING_DAMAGE_RATIO,
                modifier("scimitar_sweep", 0.25, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        } else if (form == Form.HALBERD || form == Form.BATTLEAXE) {
            attributes = attributes.withModifierAdded(Attributes.SWEEPING_DAMAGE_RATIO,
                modifier("heavy_cleave_sweep", 0.35, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND);
        }
        var properties = new Item.Properties().durability(rank == 2 ? 390 : 960).attributes(attributes);
        return ITEMS.register(id, () -> new Blade(tier, properties, form, rank == 3));
    }

    private static boolean charged(LivingEntity attacker) {
        return !(attacker instanceof Player player) || player.getAttackStrengthScale(0.5f) >= 0.9f;
    }

    static boolean directMelee(DamageSource source) {
        return source.getEntity() == source.getDirectEntity()
            && (source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK));
    }

    private static void onCriticalHit(CriticalHitEvent event) {
        var player = event.getEntity();
        if (player.level() instanceof ServerLevel && player.getMainHandItem().is(STEEL_SCIMITAR.get())
            && event.isCriticalHit()) {
            event.setDamageMultiplier(event.getDamageMultiplier() * 1.15f);
        }
    }

    private static void onShieldBlock(LivingShieldBlockEvent event) {
        if (!event.getBlocked() || !directMelee(event.getDamageSource())
            || !(event.getDamageSource().getEntity() instanceof LivingEntity attacker)
            || !(event.getEntity().level() instanceof ServerLevel) || !charged(attacker)
            || !(attacker.getMainHandItem().getItem() instanceof Blade blade) || !blade.breaksShield()) return;
        if (blade.form == Form.HALBERD) event.setBlockedDamage(event.getOriginalBlockedDamage() * 0.55f);
        event.setShieldDamage(event.shieldDamage() * 1.65f);
        if (!(event.getEntity() instanceof Player)) {
            // Non-player shield users do not have the player's vanilla shield cooldown.
            event.getEntity().getPersistentData().putLong(SHIELD_BREAK_UNTIL, event.getEntity().level().getGameTime() + 100);
        }
    }

    private static void onIncomingDamage(LivingIncomingDamageEvent event) {
        var target = event.getEntity();
        if (!(target.level() instanceof ServerLevel level)) return;
        long fracture = target.getPersistentData().getLong(FRACTURE_UNTIL);
        double remainingReduction = fracture > level.getGameTime() ? 0.75 : 1;
        if (directMelee(event.getSource()) && event.getSource().getEntity() instanceof LivingEntity attacker
            && attacker.getMainHandItem().is(STEEL_RAPIER.get())) {
            remainingReduction *= 0.70;
        }
        if (remainingReduction < 1) {
            float scale = (float) remainingReduction;
            event.addReductionModifier(DamageContainer.Reduction.ARMOR, (container, reduction) -> reduction * scale);
        }
    }

    private static void onDamage(LivingDamageEvent.Post event) {
        var target = event.getEntity();
        if (!(target.level() instanceof ServerLevel level) || !directMelee(event.getSource())
            || !(event.getSource().getEntity() instanceof LivingEntity attacker) || !charged(attacker)
            || !(attacker.getMainHandItem().getItem() instanceof Blade blade) || event.getOriginalDamage() <= 0
            || event.getBlockedDamage() >= event.getOriginalDamage()) return;
        var offset = attacker.position().subtract(target.position());
        switch (blade.form) {
            case HALBERD -> {
                playHeavyCleaveVfx(level, attacker, target, attacker.getMainHandItem());
                cleaveNearby(level, attacker, target, blade.steel ? 3.8 : 3.4, event.getOriginalDamage() * 0.42f);
                if (blade.steel && event.getBlockedDamage() > 0) target.knockback(0.75, offset.x, offset.z);
            }
            case BATTLEAXE -> {
                playHeavyCleaveVfx(level, attacker, target, attacker.getMainHandItem());
                cleaveNearby(level, attacker, target, blade.steel ? 3.6 : 3.25, event.getOriginalDamage() * 0.48f);
                if (blade.steel && target.isAlive() && attacker.getRandom().nextFloat() < 0.35f) {
                    target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 80), attacker);
                    target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80), attacker);
                    target.getPersistentData().putLong(FRACTURE_UNTIL, level.getGameTime() + 80);
                }
            }
            case SCIMITAR -> {
                if (blade.steel && (hasVanillaCriticalMotion(attacker) || attacker.getRandom().nextFloat() < 0.24f)) {
                    target.igniteForSeconds(2);
                    ArcanaVfx.slashArc(level, attacker.position(), attacker.getLookAngle(), 2.3, 0xffa66a);
                }
            }
            case WARHAMMER -> {
                target.knockback(blade.steel ? 0.90 : 0.68, offset.x, offset.z);
                ArcanaVfx.shockRing(level, target.position(), blade.steel ? 3.0 : 1.65, 0xc3d4e3);
                if (blade.steel) {
                    target.getPersistentData().putLong(FRACTURE_UNTIL, level.getGameTime() + 100);
                    for (var other : level.getEntitiesOfClass(LivingEntity.class, target.getBoundingBox().inflate(3),
                        foe -> foe != target && OccultItems.isEnemy(attacker, foe))) {
                        if (other.distanceToSqr(target) > 9 || !attacker.hasLineOfSight(other)) continue;
                        var radial = target.position().subtract(other.position());
                        other.knockback(0.32, radial.x, radial.z);
                    }
                }
            }
            default -> {}
        }
    }

    static boolean isHeavyPolearmOrAxe(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        if (item instanceof Blade b) return b.form == Form.HALBERD || b.form == Form.BATTLEAXE;
        if (item instanceof FactionGear.CulturalSword cs) {
            return (cs.trait.id().equals("northern") && cs.rank >= 2)
                || (cs.trait.id().equals("lagoon") && cs.rank >= 4)
                || (cs.trait.id().equals("foundry") && cs.rank >= 2);
        }
        return item == Relics.THUNDER_HALBERD.get();
    }

    static void playHeavyCleaveVfx(ServerLevel level, LivingEntity attacker, LivingEntity target, ItemStack weapon) {
        if (level == null || attacker == null || !isHeavyPolearmOrAxe(weapon)) return;
        double radius = 3.15;
        int mainRgb = 0xc8d8e6;
        int edgeRgb = 0xffffff;
        if (weapon.getItem() instanceof Blade b) {
            radius = b.form == Form.HALBERD ? (b.steel ? 3.65 : 3.30) : (b.steel ? 3.40 : 3.05);
            mainRgb = b.steel ? 0x9fd8ff : 0xd8dee6;
            edgeRgb = b.steel ? 0xffffff : 0xfff0cc;
        } else if (weapon.getItem() instanceof FactionGear.CulturalSword cs) {
            radius = 3.10 + cs.rank * 0.18;
            if (cs.trait.id().equals("northern")) { mainRgb = 0x7fd8ff; edgeRgb = 0xe8fbff; }
            else if (cs.trait.id().equals("lagoon")) { mainRgb = 0x45d6ff; edgeRgb = 0xd8ffff; }
            else { mainRgb = 0xffa64d; edgeRgb = 0xfff0b8; }
        } else if (weapon.is(Relics.THUNDER_HALBERD.get())) {
            radius = 3.85;
            mainRgb = 0x7ae8ff;
            edgeRgb = 0xfff6b8;
        }
        var look = target != null
            ? target.position().subtract(attacker.position()).multiply(1, 0, 1).normalize()
            : attacker.getLookAngle();
        if (look.lengthSqr() < 1.0e-5) look = attacker.getLookAngle();
        ArcanaVfx.heavyCleaveArc(level, attacker.position(), look, radius, mainRgb, edgeRgb);
        level.playSound(null, attacker.blockPosition(), net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP,
            net.minecraft.sounds.SoundSource.PLAYERS, 1.15f, 0.72f);
    }

    private static void cleaveNearby(ServerLevel level, LivingEntity attacker, LivingEntity primary, double range, float splashDmg) {
        if (splashDmg < 1.0f || Sparring.busy(attacker)) return;
        var look = attacker.getLookAngle().multiply(1, 0, 1).normalize();
        if (look.lengthSqr() < 1.0e-5) return;
        int hit = 0;
        for (var other : level.getEntitiesOfClass(LivingEntity.class, attacker.getBoundingBox().inflate(range),
            foe -> foe != primary && foe != attacker && foe.isAlive() && !Sparring.busy(foe)
                && OccultItems.isEnemy(attacker, foe))) {
            if (hit >= 3 || other.distanceToSqr(attacker) > range * range) continue;
            var dir = other.position().subtract(attacker.position()).multiply(1, 0, 1);
            if (dir.lengthSqr() > 0.04 && dir.normalize().dot(look) < 0.22) continue;
            var src = attacker instanceof Player p ? level.damageSources().playerAttack(p) : level.damageSources().mobAttack(attacker);
            if (other.hurt(src, Math.min(8.5f, splashDmg))) {
                var push = attacker.position().subtract(other.position());
                if (push.horizontalDistanceSqr() > 0.01) other.knockback(0.35, push.x, push.z);
                level.sendParticles(ParticleTypes.SWEEP_ATTACK, other.getX(), other.getY() + 1.0, other.getZ(), 1, 0.1, 0.1, 0.1, 0);
                hit++;
            }
        }
    }

    private static boolean hasVanillaCriticalMotion(LivingEntity attacker) {
        return attacker instanceof Player player && player.fallDistance > 0 && !player.onGround()
            && !player.onClimbable() && !player.isInWater() && !player.hasEffect(MobEffects.BLINDNESS)
            && !player.isPassenger() && !player.isSprinting();
    }

    private static void onStartBlocking(LivingEntityUseItemEvent.Start event) {
        var user = event.getEntity();
        if (user.level() instanceof ServerLevel && event.getItem().canPerformAction(ItemAbilities.SHIELD_BLOCK)
            && user.getPersistentData().getLong(SHIELD_BREAK_UNTIL) > user.level().getGameTime()) {
            event.setCanceled(true);
        }
    }

    private static void tickCombatGear(EntityTickEvent.Post event) {
        if (!(event.getEntity() instanceof LivingEntity user) || !(user.level() instanceof ServerLevel level)) return;
        if (user.isBlocking() && user.getPersistentData().getLong(SHIELD_BREAK_UNTIL) > level.getGameTime()) {
            user.stopUsingItem();
        }
        if ((user.tickCount + user.getId()) % 10 != 0 || !user.getMainHandItem().is(NAVAL_CUTLASS.get())) return;
        if (user.isInWater() || user.getVehicle() instanceof Boat || Sable.HELPER.getTrackingOrVehicleSubLevel(user) != null
            || user instanceof Folk folk && folk.deckShip != null) {
            user.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 24, 0, true, false));
            if (user.isInWater()) user.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, 24, 0, true, false));
        }
    }

    static final class Blade extends SwordItem {
        private final Form form;
        private final boolean steel;

        Blade(Tier tier, Properties properties, Form form, boolean steel) {
            super(tier, properties);
            this.form = form;
            this.steel = steel;
        }

        private boolean breaksShield() {
            return form == Form.BATTLEAXE || form == Form.HALBERD && steel;
        }

        @Override
        public boolean canDisableShield(ItemStack stack, ItemStack shield, LivingEntity blocker, LivingEntity attacker) {
            return breaksShield() && charged(attacker);
        }

        @Override
        public boolean canPerformAction(ItemStack stack, ItemAbility ability) {
            if (ability == ItemAbilities.SWORD_SWEEP) {
                return form == Form.SCIMITAR || form == Form.CUTLASS || form == Form.HALBERD || form == Form.BATTLEAXE;
            }
            return super.canPerformAction(stack, ability);
        }

        @Override
        public boolean isValidRepairItem(ItemStack toRepair, ItemStack repair) {
            return repair.is(OccultItems.FOUNDRY_TEMPER_INGOT.get()) || super.isValidRepairItem(toRepair, repair);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable(getDescriptionId() + ".tooltip").withStyle(ChatFormatting.GRAY));
            appendQualityTooltip(stack, lines);
        }
    }

    static final class HeavyLongbow extends BowItem {
        HeavyLongbow() {
            super(new Properties().durability(650));
        }

        @Override
        public boolean isValidRepairItem(ItemStack toRepair, ItemStack repair) {
            return repair.is(OccultItems.FOUNDRY_TEMPER_INGOT.get()) || super.isValidRepairItem(toRepair, repair);
        }

        @Override
        public AbstractArrow customArrow(AbstractArrow arrow, ItemStack ammo, ItemStack bow) {
            arrow.setBaseDamage((arrow.getBaseDamage() + 0.45) * (1 + qualityOf(bow).dmgBonusPct));
            return arrow;
        }

        @Override
        protected void shootProjectile(LivingEntity shooter, Projectile projectile, int index, float velocity,
                                       float inaccuracy, float angle, LivingEntity target) {
            super.shootProjectile(shooter, projectile, index, velocity * (3.4f / 3f), inaccuracy, angle, target);
            if (velocity >= 3 && shooter.level() instanceof ServerLevel level) {
                var front = shooter.getEyePosition().add(shooter.getLookAngle().scale(1.25));
                level.sendParticles(ParticleTypes.CLOUD, front.x, front.y, front.z, 8, 0.18, 0.18, 0.18, 0.045);
            }
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable(getDescriptionId() + ".tooltip").withStyle(ChatFormatting.GRAY));
            appendQualityTooltip(stack, lines);
        }
    }
}
