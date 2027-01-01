package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import cn.archipelago.IslandLayout.HarborStyle;

/**
 * 2.1.0 Age of Sail specialty goods, maritime headgear, cultural drinks, and sailor keepsakes.
 * Sold at Corsair Black Bay and culturally themed islands, equippable/held by NPCs,
 * and giftable EXCLUSIVELY to Mystic NPCs to build personal affection.
 */
final class MaritimeItems {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Archipelago.ID);

    // 6 Cultural Drinks & Maritime Provisions
    static final DeferredItem<Item> RUM_BOTTLE = drink("rum_bottle", DrinkKind.RUM, Rarity.UNCOMMON);
    static final DeferredItem<Item> HARBOR_ALE = drink("harbor_ale", DrinkKind.ALE, Rarity.COMMON);
    static final DeferredItem<Item> LEVANT_WINE = drink("levant_wine", DrinkKind.WINE, Rarity.UNCOMMON);
    static final DeferredItem<Item> SAFFRON_TEA = drink("saffron_tea", DrinkKind.SAFFRON, Rarity.UNCOMMON);
    static final DeferredItem<Item> DANING_TEA = drink("daning_tea", DrinkKind.DANING, Rarity.UNCOMMON);
    static final DeferredItem<Item> LAGOON_BREW = drink("lagoon_coconut_brew", DrinkKind.LAGOON, Rarity.UNCOMMON);

    // 3 Wearable Age of Sail Hats & Headgear (visible on players & NPCs via head equipment slot)
    static final DeferredItem<Item> PIRATE_BANDANA = hat("pirate_bandana", Rarity.UNCOMMON);
    static final DeferredItem<Item> PIRATE_TRICORN = hat("pirate_tricorn", Rarity.RARE);
    static final DeferredItem<Item> ADMIRAL_BICORNE = hat("admiral_bicorne", Rarity.RARE);

    // 3 Maritime Keepsakes & Navigation Props (held by sailors/captains, usable by players)
    static final DeferredItem<Item> NAVIGATOR_SPYGLASS = keepsake("navigator_spyglass", KeepsakeKind.SPYGLASS, Rarity.UNCOMMON);
    static final DeferredItem<Item> MARITIME_COMPASS = keepsake("maritime_compass", KeepsakeKind.COMPASS, Rarity.RARE);
    static final DeferredItem<Item> SAILOR_PIPE = keepsake("pipe_tobacco", KeepsakeKind.PIPE, Rarity.UNCOMMON);

    private enum DrinkKind { RUM, ALE, WINE, SAFFRON, DANING, LAGOON }
    private enum KeepsakeKind { SPYGLASS, COMPASS, PIPE }

    record SpecialtyOffer(DeferredItem<Item> item, int silver) {}

    private static DeferredItem<Item> drink(String id, DrinkKind kind, Rarity rarity) {
        return ITEMS.register(id, () -> new MaritimeDrink(kind, new Item.Properties().stacksTo(16).rarity(rarity)));
    }

    private static DeferredItem<Item> hat(String id, Rarity rarity) {
        return ITEMS.register(id, () -> new MaritimeHat(new Item.Properties().stacksTo(1).rarity(rarity)));
    }

    private static DeferredItem<Item> keepsake(String id, KeepsakeKind kind, Rarity rarity) {
        return ITEMS.register(id, () -> new MaritimeKeepsake(kind, new Item.Properties().stacksTo(1).rarity(rarity)));
    }

    static void install(IEventBus bus) {
        ITEMS.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.FOOD_AND_DRINKS) {
                for (var d : List.of(RUM_BOTTLE, HARBOR_ALE, LEVANT_WINE, SAFFRON_TEA, DANING_TEA, LAGOON_BREW)) {
                    e.accept(d.get());
                }
            } else if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
                for (var g : List.of(PIRATE_BANDANA, PIRATE_TRICORN, ADMIRAL_BICORNE,
                    NAVIGATOR_SPYGLASS, MARITIME_COMPASS, SAILOR_PIPE)) {
                    e.accept(g.get());
                }
            }
        });
    }

    static boolean isMaritimeGift(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item it = stack.getItem();
        return it instanceof MaritimeDrink || it instanceof MaritimeHat || it instanceof MaritimeKeepsake;
    }

    /** Computes personal affection gained when gifting a maritime specialty to a Mystic of a given culture. */
    static int giftAffectionValue(ItemStack stack, HarborStyle targetStyle) {
        if (!isMaritimeGift(stack)) return 0;
        Item it = stack.getItem();
        int base = 14;
        boolean favorite = false;
        if (it == RUM_BOTTLE.get()) {
            base = 16;
            favorite = targetStyle == HarborStyle.CORSAIR;
        } else if (it == HARBOR_ALE.get()) {
            base = 13;
            favorite = targetStyle == HarborStyle.NORTHERN || targetStyle == HarborStyle.FOUNDRY || targetStyle == HarborStyle.WINDMILL;
        } else if (it == LEVANT_WINE.get()) {
            base = 16;
            favorite = targetStyle == HarborStyle.SOUTHERN || targetStyle == HarborStyle.NEUTRAL;
        } else if (it == SAFFRON_TEA.get()) {
            base = 16;
            favorite = targetStyle == HarborStyle.SAFFRON;
        } else if (it == DANING_TEA.get()) {
            base = 16;
            favorite = targetStyle == HarborStyle.SAKURA || targetStyle == HarborStyle.ASTRAL;
        } else if (it == LAGOON_BREW.get()) {
            base = 16;
            favorite = targetStyle == HarborStyle.LAGOON;
        } else if (it == PIRATE_BANDANA.get()) {
            base = 15;
            favorite = targetStyle == HarborStyle.CORSAIR;
        } else if (it == PIRATE_TRICORN.get()) {
            base = 18;
            favorite = targetStyle == HarborStyle.CORSAIR || targetStyle == HarborStyle.SOUTHERN;
        } else if (it == ADMIRAL_BICORNE.get()) {
            base = 18;
            favorite = targetStyle == HarborStyle.WINDMILL || targetStyle == HarborStyle.FOUNDRY
                || targetStyle == HarborStyle.SAKURA || targetStyle == HarborStyle.NORTHERN;
        } else if (it == NAVIGATOR_SPYGLASS.get()) {
            base = 17;
            favorite = targetStyle == HarborStyle.WINDMILL || targetStyle == HarborStyle.SOUTHERN || targetStyle == HarborStyle.NEUTRAL;
        } else if (it == MARITIME_COMPASS.get()) {
            base = 19;
            favorite = targetStyle == HarborStyle.ASTRAL || targetStyle == HarborStyle.WINDMILL || targetStyle == HarborStyle.LAGOON;
        } else if (it == SAILOR_PIPE.get()) {
            base = 15;
            favorite = targetStyle == HarborStyle.CORSAIR || targetStyle == HarborStyle.NORTHERN || targetStyle == HarborStyle.FOUNDRY;
        }
        return base + (favorite ? 8 : 0);
    }

    /** Returns cultural specialty goods stocked by ports/taverns/grocers of the given style. */
    static List<SpecialtyOffer> portSpecialties(HarborStyle style) {
        if (style == null) return List.of(new SpecialtyOffer(HARBOR_ALE, 18), new SpecialtyOffer(NAVIGATOR_SPYGLASS, 55));
        return switch (style) {
            case CORSAIR -> List.of(
                new SpecialtyOffer(RUM_BOTTLE, 24),
                new SpecialtyOffer(PIRATE_BANDANA, 42),
                new SpecialtyOffer(PIRATE_TRICORN, 88),
                new SpecialtyOffer(SAILOR_PIPE, 36)
            );
            case SOUTHERN -> List.of(
                new SpecialtyOffer(LEVANT_WINE, 26),
                new SpecialtyOffer(PIRATE_TRICORN, 92),
                new SpecialtyOffer(NAVIGATOR_SPYGLASS, 58)
            );
            case NORTHERN -> List.of(
                new SpecialtyOffer(HARBOR_ALE, 18),
                new SpecialtyOffer(SAILOR_PIPE, 38),
                new SpecialtyOffer(ADMIRAL_BICORNE, 95)
            );
            case SAKURA -> List.of(
                new SpecialtyOffer(DANING_TEA, 26),
                new SpecialtyOffer(MARITIME_COMPASS, 78),
                new SpecialtyOffer(ADMIRAL_BICORNE, 95)
            );
            case SAFFRON -> List.of(
                new SpecialtyOffer(SAFFRON_TEA, 26),
                new SpecialtyOffer(NAVIGATOR_SPYGLASS, 56),
                new SpecialtyOffer(MARITIME_COMPASS, 82)
            );
            case LAGOON -> List.of(
                new SpecialtyOffer(LAGOON_BREW, 24),
                new SpecialtyOffer(RUM_BOTTLE, 28),
                new SpecialtyOffer(MARITIME_COMPASS, 76)
            );
            case FOUNDRY -> List.of(
                new SpecialtyOffer(HARBOR_ALE, 20),
                new SpecialtyOffer(SAILOR_PIPE, 36),
                new SpecialtyOffer(ADMIRAL_BICORNE, 90)
            );
            case WINDMILL -> List.of(
                new SpecialtyOffer(HARBOR_ALE, 18),
                new SpecialtyOffer(NAVIGATOR_SPYGLASS, 52),
                new SpecialtyOffer(ADMIRAL_BICORNE, 88),
                new SpecialtyOffer(MARITIME_COMPASS, 72)
            );
            case ASTRAL -> List.of(
                new SpecialtyOffer(DANING_TEA, 28),
                new SpecialtyOffer(MARITIME_COMPASS, 70)
            );
            default -> List.of(
                new SpecialtyOffer(RUM_BOTTLE, 28),
                new SpecialtyOffer(HARBOR_ALE, 18),
                new SpecialtyOffer(LEVANT_WINE, 28),
                new SpecialtyOffer(NAVIGATOR_SPYGLASS, 55)
            );
        };
    }

    /** Picks an authentic held maritime prop for sailors/citizens/innkeepers in Folk.dress. */
    static ItemStack npcMaritimeProp(HarborStyle style, Folk.Job job, long seed) {
        int roll = Math.floorMod(Long.hashCode(seed * 29L + job.ordinal() * 13L), 100);
        if (job == Folk.Job.INN) {
            return new ItemStack(switch (style) {
                case CORSAIR -> RUM_BOTTLE.get();
                case SOUTHERN -> LEVANT_WINE.get();
                case SAFFRON -> SAFFRON_TEA.get();
                case SAKURA, ASTRAL -> DANING_TEA.get();
                case LAGOON -> LAGOON_BREW.get();
                default -> HARBOR_ALE.get();
            });
        }
        if (style == HarborStyle.CORSAIR && (job == Folk.Job.CITIZEN || job == Folk.Job.TRADE)) {
            if (roll < 38) return new ItemStack(RUM_BOTTLE.get());
            if (roll < 62) return new ItemStack(SAILOR_PIPE.get());
            if (roll < 78) return new ItemStack(NAVIGATOR_SPYGLASS.get());
        }
        if (job == Folk.Job.CITIZEN && roll < 22) {
            return new ItemStack(switch (style) {
                case SAKURA -> DANING_TEA.get();
                case SOUTHERN -> LEVANT_WINE.get();
                case SAFFRON -> SAFFRON_TEA.get();
                case LAGOON -> LAGOON_BREW.get();
                case WINDMILL, NEUTRAL -> NAVIGATOR_SPYGLASS.get();
                default -> HARBOR_ALE.get();
            });
        }
        return ItemStack.EMPTY;
    }

    /** Picks a wearable Age of Sail hat/bandana for Corsair/naval NPCs to distinguish Black Bay & seafarers! */
    static ItemStack npcMaritimeHat(HarborStyle style, Folk.Job job, int tier, long seed) {
        int roll = Math.floorMod(Long.hashCode(seed * 41L + tier * 17L), 100);
        if (style == HarborStyle.CORSAIR) {
            if (job == Folk.Job.RULER || job == Folk.Job.LORD || (job == Folk.Job.OFFICER && roll < 65)) {
                return new ItemStack(PIRATE_TRICORN.get());
            }
            if ((job == Folk.Job.GUARD || job == Folk.Job.BANDIT || job == Folk.Job.CITIZEN || job == Folk.Job.INN) && roll < 52) {
                return new ItemStack(roll < 34 ? PIRATE_BANDANA.get() : PIRATE_TRICORN.get());
            }
        } else if ((style == HarborStyle.WINDMILL || style == HarborStyle.SOUTHERN || style == HarborStyle.FOUNDRY)
            && (job == Folk.Job.OFFICER || job == Folk.Job.LORD) && roll < 38) {
            return new ItemStack(ADMIRAL_BICORNE.get());
        }
        return ItemStack.EMPTY;
    }

    private static final class MaritimeDrink extends Item {
        private final DrinkKind kind;
        MaritimeDrink(DrinkKind kind, Properties props) { super(props); this.kind = kind; }

        @Override public int getUseDuration(ItemStack stack, LivingEntity entity) { return 24; }
        @Override public UseAnim getUseAnimation(ItemStack stack) { return UseAnim.DRINK; }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            return ItemUtils.startUsingInstantly(level, player, hand);
        }

        @Override
        public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity entity) {
            if (entity instanceof ServerPlayer p) {
                var l = p.serverLevel();
                switch (kind) {
                    case RUM -> {
                        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 20 * 22, 0));
                        p.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 20 * 4, 0));
                        Campaign.addMorale(l, p.getUUID(), 4);
                        p.getFoodData().eat(3, 0.3f);
                    }
                    case ALE -> {
                        p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 20 * 20, 0));
                        Campaign.addMorale(l, p.getUUID(), 3);
                        p.getFoodData().eat(4, 0.4f);
                    }
                    case WINE -> {
                        p.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 20 * 12, 0));
                        Campaign.addMorale(l, p.getUUID(), 3);
                        p.getFoodData().eat(3, 0.35f);
                    }
                    case SAFFRON -> {
                        p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 20 * 25, 0));
                        p.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 20 * 20, 0));
                        p.getFoodData().eat(2, 0.3f);
                    }
                    case DANING -> {
                        var hero = Arcana.hero(l, p.getUUID());
                        hero.putInt("spiritCur", Math.min(Arcana.maxSpirit(hero), Arcana.spirit(hero) + 25));
                        Campaign.get(l).setDirty();
                        p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 20 * 30, 0));
                        p.getFoodData().eat(2, 0.3f);
                    }
                    case LAGOON -> {
                        p.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 20 * 35, 0));
                        p.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, 20 * 16, 0));
                        p.getFoodData().eat(3, 0.35f);
                    }
                }
                l.playSound(null, p.blockPosition(), SoundEvents.GENERIC_DRINK, SoundSource.PLAYERS, 0.9f, 1.0f);
                if (!p.isCreative()) stack.shrink(1);
            }
            return stack;
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable(getDescriptionId() + ".tooltip").withStyle(ChatFormatting.GRAY));
            lines.add(Component.literal("✦ 可赠予非凡者 NPC 提升私交好感").withStyle(ChatFormatting.GOLD));
        }
    }

    private static final class MaritimeHat extends Item implements Equipable {
        MaritimeHat(Properties props) { super(props); }

        @Override
        public EquipmentSlot getEquipmentSlot() { return EquipmentSlot.HEAD; }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            return swapWithEquipmentSlot(this, level, player, hand);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable(getDescriptionId() + ".tooltip").withStyle(ChatFormatting.GRAY));
            lines.add(Component.literal("✦ 右键佩戴于头部 · 可赠予非凡者 NPC 提升好感").withStyle(ChatFormatting.GOLD));
        }
    }

    private static final class MaritimeKeepsake extends Item {
        private final KeepsakeKind kind;
        MaritimeKeepsake(KeepsakeKind kind, Properties props) { super(props); this.kind = kind; }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            var stack = player.getItemInHand(hand);
            if (!(level instanceof ServerLevel l) || !(player instanceof ServerPlayer p)) {
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
            }
            p.getCooldowns().addCooldown(this, 30);
            switch (kind) {
                case COMPASS -> {
                    var chart = WorldChart.of(l.getSeed());
                    var near = chart.nearestPort(p.getX(), p.getZ(), Double.POSITIVE_INFINITY);
                    String windDir = Wind.COMPASS[Math.floorMod((int) Math.round(Wind.angle(l.getGameTime()) / (Math.PI / 4.0)), 8)];
                    if (near != null) {
                        int dist = (int) Math.round(Math.hypot(near.dockX() - p.getX(), near.landing() - p.getZ()));
                        Campaign.msg(p, "🧭 镀金六分罗盘：最近港口「" + near.name() + "」（距 " + dist + " 格，坐标 "
                            + near.dockX() + ", " + near.landing() + "）· 当前风向 " + windDir);
                    }
                    l.playSound(null, p.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.8f, 1.3f);
                }
                case SPYGLASS -> {
                    p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 20 * 15, 0));
                    var ships = Keel.all(l);
                    int nearby = 0;
                    for (var s : ships) {
                        if (!s.tag.getBoolean("wreck") && s.position().distanceToSqr(p.position()) <= 280 * 280) nearby++;
                    }
                    Campaign.msg(p, "🔭 黄铜单筒望远镜：海面视界增强，280 格海域内观测到 " + nearby + " 艘活动舰船。");
                    l.playSound(null, p.blockPosition(), SoundEvents.SPYGLASS_USE, SoundSource.PLAYERS, 0.9f, 1.0f);
                }
                case PIPE -> {
                    var hero = Arcana.hero(l, p.getUUID());
                    hero.putInt("spiritCur", Math.min(Arcana.maxSpirit(hero), Arcana.spirit(hero) + 12));
                    Campaign.addMorale(l, p.getUUID(), 2);
                    Campaign.get(l).setDirty();
                    l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, p.getX(), p.getEyeY(), p.getZ(), 8, 0.25, 0.15, 0.25, 0.02);
                    l.playSound(null, p.blockPosition(), SoundEvents.CAMPFIRE_CRACKLE, SoundSource.PLAYERS, 0.7f, 1.15f);
                    Campaign.msg(p, "🚬 轻吸一口水手烟斗：灵力 +12、战团士气 +2。");
                }
            }
            return InteractionResultHolder.sidedSuccess(stack, false);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable(getDescriptionId() + ".tooltip").withStyle(ChatFormatting.GRAY));
            lines.add(Component.literal("✦ 可赠予非凡者 NPC 提升私交好感").withStyle(ChatFormatting.GOLD));
        }
    }
}
