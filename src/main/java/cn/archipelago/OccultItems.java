package cn.archipelago;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import cn.archipelago.IslandLayout.HarborStyle;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

final class OccultItems {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Archipelago.ID);
    static final DeferredItem<Item> ESSENCE_SHARD = material("essence_shard", Rarity.UNCOMMON);
    static final DeferredItem<Item> ANCIENT_IRON_CORE = material("ancient_iron_core", Rarity.UNCOMMON);
    static final DeferredItem<Item> MIST_RESIDUE = material("mist_residue", Rarity.UNCOMMON);
    static final DeferredItem<Item> EARTH_CRYSTAL = material("earth_crystal", Rarity.UNCOMMON);
    static final DeferredItem<Item> ABYSS_PEARL = material("abyss_pearl", Rarity.RARE);
    static final DeferredItem<Item> STAR_MARROW = material("star_marrow", Rarity.RARE);
    // 2.1.0 Six additional occult materials (12 total) for deeper pathway alchemy & promotion recipes
    static final DeferredItem<Item> THUNDER_AMBER = material("thunder_amber", Rarity.UNCOMMON);
    static final DeferredItem<Item> DRAGON_MARROW = material("dragon_marrow", Rarity.RARE);
    static final DeferredItem<Item> ETHER_STEAM_CORE = material("ether_steam_core", Rarity.UNCOMMON);
    static final DeferredItem<Item> PHANTOM_INCENSE = material("phantom_incense", Rarity.UNCOMMON);
    static final DeferredItem<Item> SUN_GOLD_DUST = material("sun_gold_dust", Rarity.UNCOMMON);
    static final DeferredItem<Item> FROST_RUNE_STONE = material("frost_rune_stone", Rarity.UNCOMMON);
    // 2.7.0 Six more occult materials (18 total) wired into pathway promotions, occult altar consumables & astral relic forging
    static final DeferredItem<Item> ABYSSAL_SALT = material("abyssal_salt", Rarity.UNCOMMON);
    static final DeferredItem<Item> MITHRIL_DUST = material("mithril_dust", Rarity.UNCOMMON);
    static final DeferredItem<Item> SOUL_EMBER = material("soul_ember", Rarity.UNCOMMON);
    static final DeferredItem<Item> ASTRAL_SAND = material("astral_sand", Rarity.UNCOMMON);
    static final DeferredItem<Item> TIDAL_CORAL_CORE = material("tidal_coral_core", Rarity.RARE);
    static final DeferredItem<Item> VOID_QUARTZ = material("void_quartz", Rarity.RARE);
    // 2.15.16 Dedicated Faction Repair Occult Materials (Foundry mundane gear repair vs Astral rare Relic repair)
    static final DeferredItem<Item> FOUNDRY_TEMPER_INGOT = material("foundry_temper_ingot", Rarity.UNCOMMON);
    static final DeferredItem<Item> ASTRAL_REPAIR_CRYSTAL = material("astral_repair_crystal", Rarity.EPIC);
    static final DeferredItem<Item> PATHWAY_FORMULA = ITEMS.register("pathway_formula", () -> new PathwayFormulaItem());
    static final DeferredItem<Item> CALMING_ELIXIR = ITEMS.register("calming_elixir", () -> new Elixir());
    static final DeferredItem<Item> ASTRAL_CHART = ITEMS.register("astral_chart", () -> new Chart());

    static List<Item> allMaterials() {
        return List.of(ESSENCE_SHARD.get(), ANCIENT_IRON_CORE.get(), MIST_RESIDUE.get(), EARTH_CRYSTAL.get(),
            ABYSS_PEARL.get(), STAR_MARROW.get(), THUNDER_AMBER.get(), DRAGON_MARROW.get(),
            ETHER_STEAM_CORE.get(), PHANTOM_INCENSE.get(), SUN_GOLD_DUST.get(), FROST_RUNE_STONE.get(),
            ABYSSAL_SALT.get(), MITHRIL_DUST.get(), SOUL_EMBER.get(), ASTRAL_SAND.get(),
            TIDAL_CORAL_CORE.get(), VOID_QUARTZ.get());
    }

    static final HarborStyle[] MATERIAL_REGIONS = {
        HarborStyle.SOUTHERN, HarborStyle.NORTHERN, HarborStyle.SAKURA, HarborStyle.SAFFRON,
        HarborStyle.LAGOON, HarborStyle.FOUNDRY, HarborStyle.WINDMILL, HarborStyle.NEUTRAL,
        HarborStyle.CORSAIR, HarborStyle.ASTRAL
    };

    static boolean isOccultMaterial(Item item) {
        return item != null && allMaterials().contains(item);
    }

    static boolean isRepairMaterial(Item item) {
        return item == FOUNDRY_TEMPER_INGOT.get() || item == ASTRAL_REPAIR_CRYSTAL.get();
    }

    static boolean isOccultItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        return isOccultMaterial(item) || isRepairMaterial(item) || isCombatConsumable(stack)
            || item == CALMING_ELIXIR.get() || item == PATHWAY_FORMULA.get() || item == ASTRAL_CHART.get();
    }

    /**
     * 2.15.1 Maps each faction/culture pathway's signature promotion material to its guaranteed home region.
     * Materials without a single cultural home return null and receive 2-3 purely random regions per world seed.
     */
    static HarborStyle homeRegionForMaterial(Item material) {
        if (material == null) return null;
        if (material == SUN_GOLD_DUST.get()) return HarborStyle.SOUTHERN;
        if (material == FROST_RUNE_STONE.get()) return HarborStyle.NORTHERN;
        if (material == THUNDER_AMBER.get()) return HarborStyle.SAKURA;
        if (material == ASTRAL_SAND.get()) return HarborStyle.SAFFRON;
        if (material == TIDAL_CORAL_CORE.get()) return HarborStyle.LAGOON;
        if (material == ETHER_STEAM_CORE.get()) return HarborStyle.FOUNDRY;
        if (material == ABYSSAL_SALT.get()) return HarborStyle.WINDMILL;
        if (material == PHANTOM_INCENSE.get() || material == VOID_QUARTZ.get() || material == MITHRIL_DUST.get())
            return HarborStyle.ASTRAL;
        if (material == EARTH_CRYSTAL.get()) return HarborStyle.NEUTRAL;
        if (material == MIST_RESIDUE.get()) return HarborStyle.CORSAIR;
        return null;
    }

    /**
     * 2.15.1 Cultural-home + randomized regionality for occult materials:
     * Every faction pathway's signature promotion material ALWAYS spawns natively in that faction's region,
     * plus 1-2 additional random regions per world seed (total 2-3 native regions; 4 for common Essence Shard).
     * Every acquisition channel (field mobs, dungeon mobs, dungeon vaults, trial realms, shipwrecks) obeys this!
     */
    static List<HarborStyle> nativeRegions(long worldSeed, Item material) {
        var mats = allMaterials();
        int idx = mats.indexOf(material);
        if (idx < 0) return List.of();
        var rng = new Random(SeaTerrain.mix(worldSeed ^ 0x4F434355L, idx * 97 + 13, 2151));
        int totalCount = material == ESSENCE_SHARD.get() ? 4 : (2 + rng.nextInt(2)); // 2-3 native regions per specialty material
        var chosen = new ArrayList<HarborStyle>(totalCount);
        HarborStyle home = homeRegionForMaterial(material);
        if (home != null) chosen.add(home);
        var pool = new ArrayList<HarborStyle>();
        for (var reg : MATERIAL_REGIONS) if (reg != home) pool.add(reg);
        Collections.shuffle(pool, rng);
        for (int i = 0; chosen.size() < totalCount && i < pool.size(); i++) {
            chosen.add(pool.get(i));
        }
        return List.copyOf(chosen);
    }

    static boolean isNativeRegion(long worldSeed, Item material, HarborStyle region) {
        if (region == null || region == HarborStyle.WILD || !isOccultMaterial(material)) return true;
        return nativeRegions(worldSeed, material).contains(region);
    }

    /** Returns 0 in a native spawn region, or +45..+75 (%) scarcity markup outside the material's native regions. */
    static int regionalMarkupPct(long worldSeed, Item material, HarborStyle region) {
        if (region == null || region == HarborStyle.WILD || !isOccultMaterial(material)) return 0;
        if (isNativeRegion(worldSeed, material, region)) return 0;
        int idx = allMaterials().indexOf(material);
        long h = SeaTerrain.mix(worldSeed ^ 0x71A3C5L, idx * 53 + region.ordinal() * 19, 2151);
        return 45 + Math.floorMod(h, 31); // +45% .. +75% out-of-region price markup
    }

    static int regionalPrice(long worldSeed, Item material, HarborStyle region, int basePrice) {
        int pct = regionalMarkupPct(worldSeed, material, region);
        return pct <= 0 ? basePrice : (int) Math.round(basePrice * (1.0 + pct / 100.0));
    }

    static HarborStyle regionAt(ServerLevel l, BlockPos pos) {
        if (l == null || pos == null) return HarborStyle.NEUTRAL;
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(pos.getX(), pos.getZ());
        if (site != null && site.style() != HarborStyle.WILD) return site.style();
        var near = chart.nearestPort(pos.getX(), pos.getZ(), Double.POSITIVE_INFINITY);
        return near != null && near.style() != HarborStyle.WILD ? near.style() : HarborStyle.NEUTRAL;
    }

    static List<Item> regionalMaterialsFor(long worldSeed, HarborStyle region, boolean includeBossRare) {
        var out = new ArrayList<Item>();
        for (var m : allMaterials()) {
            if (m == ESSENCE_SHARD.get()) continue;
            if (!includeBossRare && (m == ABYSS_PEARL.get() || m == STAR_MARROW.get() || m == DRAGON_MARROW.get())) continue;
            if (isNativeRegion(worldSeed, m, region)) out.add(m);
        }
        if (out.isEmpty()) {
            int pIdx = Arcana.pathForStyle(region);
            out.add(pIdx >= 0 ? Arcana.PATHS[pIdx].material().get() : EARTH_CRYSTAL.get());
        }
        return out;
    }

    /** Picks a strictly native occult material of `region` (used by all field/dungeon/realm/salvage loot channels). */
    static Item pickRegionalMaterial(long worldSeed, HarborStyle region, RandomSource rng, boolean includeBossRare) {
        var pool = regionalMaterialsFor(worldSeed, region, includeBossRare);
        return pool.get(rng.nextInt(pool.size()));
    }

    static List<Item> nonNativeMaterialsFor(long worldSeed, HarborStyle region, boolean includeBossRare) {
        var out = new ArrayList<Item>();
        for (var m : allMaterials()) {
            if (m == ESSENCE_SHARD.get()) continue;
            if (!includeBossRare && (m == ABYSS_PEARL.get() || m == STAR_MARROW.get() || m == DRAGON_MARROW.get())) continue;
            if (!isNativeRegion(worldSeed, m, region)) out.add(m);
        }
        return out;
    }

    static ItemStack formulaStack(int path, int stage) {
        int p = Math.clamp(path, 0, Arcana.PATHS.length - 1);
        int s = Math.clamp(stage, 1, 3);
        var stack = new ItemStack(PATHWAY_FORMULA.get(), 1);
        var tag = new CompoundTag();
        tag.putInt("formulaPath", p);
        tag.putInt("formulaStage", s);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    static int formulaPath(ItemStack stack) {
        if (stack == null || !stack.is(PATHWAY_FORMULA.get())) return -1;
        var cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return 0;
        return Math.clamp(cd.copyTag().getInt("formulaPath"), 0, Arcana.PATHS.length - 1);
    }

    static int formulaStage(ItemStack stack) {
        if (stack == null || !stack.is(PATHWAY_FORMULA.get())) return 0;
        var cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return 1;
        return Math.clamp(cd.copyTag().getInt("formulaStage"), 1, 3);
    }
    private enum CombatKind { BOMB, MIST, OIL, DRAUGHT, AEGIS, NEEDLE }

    static final DeferredItem<Item> STAR_BOMB = combatItem("star_bomb", CombatKind.BOMB);
    static final DeferredItem<Item> MIST_SCROLL = combatItem("mist_scroll", CombatKind.MIST);
    static final DeferredItem<Item> MITHRIL_OIL = combatItem("mithril_oil", CombatKind.OIL);
    static final DeferredItem<Item> TIDE_DRAUGHT = combatItem("tide_draught", CombatKind.DRAUGHT);
    static final DeferredItem<Item> AEGIS_TALISMAN = combatItem("aegis_talisman", CombatKind.AEGIS);
    static final DeferredItem<Item> SPIRIT_NEEDLE = combatItem("spirit_needle", CombatKind.NEEDLE);
    private static final String OIL_UNTIL = "archipelago.mithril_oil_until";
    private static final String COMPANION_ITEM_UNTIL = "archipelago.companion_item_until";
    private static final String TEXT = "item.archipelago.";

    record Offer(String action, DeferredItem<Item> item, int silver) {}
    // 2.15.1 Astral HQ stocks EVERY item at a premium (+15s higher than branches — pricey but complete!).
    private static final List<Offer> BRANCH_OFFERS = List.of(
        new Offer("occult_star_bomb", STAR_BOMB, 65),
        new Offer("occult_mist_scroll", MIST_SCROLL, 55),
        new Offer("occult_mithril_oil", MITHRIL_OIL, 72),
        new Offer("occult_tide_draught", TIDE_DRAUGHT, 60),
        new Offer("occult_aegis_talisman", AEGIS_TALISMAN, 78),
        new Offer("occult_spirit_needle", SPIRIT_NEEDLE, 92)
    );

    private static final List<Offer> SANCTUM_OFFERS = List.of(
        new Offer("occult_essence", ESSENCE_SHARD, 42),
        new Offer("occult_star_bomb", STAR_BOMB, 82),
        new Offer("occult_mist_scroll", MIST_SCROLL, 70),
        new Offer("occult_mithril_oil", MITHRIL_OIL, 90),
        new Offer("occult_tide_draught", TIDE_DRAUGHT, 76),
        new Offer("occult_aegis_talisman", AEGIS_TALISMAN, 98),
        new Offer("occult_spirit_needle", SPIRIT_NEEDLE, 115)
    );

    static List<Offer> branchOffers() {
        return BRANCH_OFFERS;
    }

    private static DeferredItem<Item> combatItem(String id, CombatKind kind) {
        return ITEMS.register(id, () -> new CombatConsumable(kind));
    }

    private static DeferredItem<Item> material(String id, Rarity rarity) {
        return ITEMS.register(id, () -> new OccultItem(new Item.Properties().rarity(rarity)));
    }

    static void install(IEventBus bus) {
        ITEMS.register(bus);
        NeoForge.EVENT_BUS.addListener(OccultItems::oilParticles);
        bus.addListener((BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.INGREDIENTS) {
                for (var material : allMaterials()) e.accept(material);
                e.accept(FOUNDRY_TEMPER_INGOT.get());
                e.accept(ASTRAL_REPAIR_CRYSTAL.get());
            } else if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
                e.accept(CALMING_ELIXIR.get());
                e.accept(ASTRAL_CHART.get());
                for (int pi = 0; pi < Arcana.PATHS.length; pi++) {
                    if (Arcana.isOrthodoxPath(pi)) {
                        for (int st = 1; st <= 3; st++) e.accept(formulaStack(pi, st));
                    }
                }
            } else if (e.getTabKey() == CreativeModeTabs.COMBAT) {
                for (var offer : branchOffers()) e.accept(offer.item.get());
            }
        });
    }

    static void addShopRows(Bulletin view, Folk seller) {
        boolean dedicatedShop = AstralOrder.isSeller(seller);
        for (var offer : shopOffers(seller)) {
            if (dedicatedShop && offer.item == ESSENCE_SHARD) continue;
            view.add("天驱秘仪商店 · " + offer.item.get().getDescription().getString(),
                offer.silver + " 银币", "trade " + seller.getId() + " " + offer.action);
        }
    }

    static boolean buy(ServerPlayer p, Folk seller, String action, CompoundTag hero) {
        for (var offer : shopOffers(seller)) {
            if (!offer.action.equals(action)) continue;
            if (!Campaign.pay(p, hero, offer.silver)) return false;
            give(p, offer.item.get(), 1);
            return true;
        }
        return false;
    }

    private static List<Offer> shopOffers(Folk seller) {
        if (sanctumSeller(seller)) return SANCTUM_OFFERS;
        return AstralOrder.isSeller(seller) ? branchOffers() : List.of();
    }

    private static boolean sanctumSeller(Folk seller) {
        return Arcana.isSanctum(seller.site) && (seller.job == Folk.Job.TRADE || seller.job == Folk.Job.RULER);
    }

    enum MonsterLoot { COMMON, SEA_BEAST, CASTER, CONSTRUCT, SEA_KING, RUIN_WARDEN }

    static void monsterLoot(ServerPlayer p, MonsterLoot kind, RandomSource rng) {
        var l = p.serverLevel();
        long seed = l.getSeed();
        var region = regionAt(l, p.blockPosition());
        give(p, ESSENCE_SHARD.get(), kind == MonsterLoot.CONSTRUCT || kind == MonsterLoot.SEA_KING || kind == MonsterLoot.RUIN_WARDEN ? 2 : 1);
        give(p, net.minecraft.world.item.Items.AMETHYST_SHARD, 1 + rng.nextInt(2));
        // 2.15.1 ALL field, dungeon, sea & boss monster occult material drops strictly follow the region's native materials!
        switch (kind) {
            case SEA_BEAST -> {
                give(p, pickRegionalMaterial(seed, region, rng, false), 1);
                if (rng.nextInt(3) == 0) give(p, pickRegionalMaterial(seed, region, rng, true), 1);
            }
            case CASTER -> {
                if (rng.nextInt(3) != 0) give(p, pickRegionalMaterial(seed, region, rng, false), 1);
                if (rng.nextInt(3) == 0) give(p, pickRegionalMaterial(seed, region, rng, false), 1);
                if (rng.nextInt(12) == 0) give(p, ASTRAL_CHART.get(), 1);
            }
            case CONSTRUCT -> {
                give(p, pickRegionalMaterial(seed, region, rng, false), 1);
                if (rng.nextBoolean()) give(p, pickRegionalMaterial(seed, region, rng, false), 1);
                if (region == HarborStyle.FOUNDRY || rng.nextInt(4) == 0) give(p, FOUNDRY_TEMPER_INGOT.get(), 1);
            }
            case SEA_KING -> {
                give(p, pickRegionalMaterial(seed, region, rng, false), 2);
                give(p, pickRegionalMaterial(seed, region, rng, true), 1);
                if (isNativeRegion(seed, ABYSS_PEARL.get(), region) || rng.nextInt(3) == 0) {
                    give(p, isNativeRegion(seed, ABYSS_PEARL.get(), region) ? ABYSS_PEARL.get() : pickRegionalMaterial(seed, region, rng, true), 1);
                }
                if (rng.nextInt(3) == 0) give(p, ASTRAL_REPAIR_CRYSTAL.get(), 1);
            }
            case RUIN_WARDEN -> {
                give(p, pickRegionalMaterial(seed, region, rng, false), 2);
                give(p, pickRegionalMaterial(seed, region, rng, true), 1);
                if (rng.nextBoolean()) give(p, pickRegionalMaterial(seed, region, rng, true), 1);
                if (rng.nextInt(4) == 0) give(p, ASTRAL_REPAIR_CRYSTAL.get(), 1);
            }
            case COMMON -> {
                if (rng.nextInt(3) == 0) {
                    give(p, pickRegionalMaterial(seed, region, rng, false), 1);
                }
            }
        }
    }

    private static void give(ServerPlayer p, Item item, int count) {
        var stack = new ItemStack(item, count);
        if (!p.addItem(stack)) p.drop(stack, false);
    }

    private static class OccultItem extends Item {
        OccultItem(Properties props) {
            super(props);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable(getDescriptionId() + ".tooltip").withStyle(ChatFormatting.GRAY));
        }
    }


    static boolean isCombatConsumable(ItemStack stack) {
        return stack.getItem() instanceof CombatConsumable;
    }

    static boolean canUseByCompanion(ServerLevel level, Folk user, LivingEntity target, ItemStack stack) {
        if (user.level() != level || !user.isAlive() || stack.isEmpty() || target != null && target.level() != level
            || user.getPersistentData().getLong(COMPANION_ITEM_UNTIL) > level.getGameTime()) return false;
        if (stack.getItem() instanceof CombatConsumable item) return shouldUse(level, user, target, item.kind);
        int rank=user.effectiveMysticTier();
        return stack.is(CALMING_ELIXIR.get()) && rank>0 && (user.hasEffect(MobEffects.DARKNESS)
            || user.hasEffect(MobEffects.CONFUSION) || target!=null
            && MysticCombat.folkSpirit(MysticCombat.folkData(user),user.effectiveMysticPath(),rank)<=MysticCombat.spiritCapacity(user.effectiveMysticPath(),rank)-40);
    }

    static boolean useByCompanion(ServerLevel level, Folk user, LivingEntity target, ItemStack stack) {
        if (!canUseByCompanion(level,user,target,stack)) return false;
        if (stack.getItem() instanceof CombatConsumable item) {
            activate(level, user, target, item.kind);
        } else {
            int rank=user.effectiveMysticTier();
            var spirit=MysticCombat.folkData(user);
            spirit.putInt("spiritCur",Math.min(MysticCombat.spiritCapacity(user.effectiveMysticPath(),rank),MysticCombat.folkSpirit(spirit,user.effectiveMysticPath(),rank)+45));
            user.removeEffect(MobEffects.DARKNESS);
            user.removeEffect(MobEffects.CONFUSION);
            ArcanaVfx.runeCircle(level,user.position(),1.65,6,0xbafaff);
        }
        user.drill.used(user,stack);
        user.getPersistentData().putLong(COMPANION_ITEM_UNTIL, level.getGameTime() + 20);
        stack.shrink(1);
        return true;
    }

    private static boolean shouldUse(ServerLevel level, Folk user, LivingEntity target, CombatKind kind) {
        boolean fighting = target != null && user.hostile(target) && user.hasLineOfSight(target);
        double distance = fighting ? user.distanceToSqr(target) : Double.POSITIVE_INFINITY;
        return switch (kind) {
            case BOMB -> distance <= 14 * 14;
            case MIST -> distance <= 6 * 6 && !user.hasEffect(MobEffects.INVISIBILITY);
            case OIL -> distance <= 5 * 5 && user.getPersistentData().getLong(OIL_UNTIL) <= level.getGameTime();
            case DRAUGHT -> user.getMaxHealth() - user.getHealth() >= 8 || user.isOnFire()
                || user.hasEffect(MobEffects.POISON) || user.hasEffect(MobEffects.WITHER);
            case AEGIS -> distance <= 10 * 10 && user.getAbsorptionAmount() < 2
                && !user.hasEffect(MobEffects.DAMAGE_RESISTANCE);
            case NEEDLE -> {
                long now = level.getGameTime();
                var spirit = MysticCombat.folkData(user);
                int rank = user.effectiveMysticTier();
                yield user.hasEffect(MobEffects.DARKNESS) || user.hasEffect(MobEffects.CONFUSION)
                    || rank > 0 && fighting && (MysticCombat.folkSpirit(spirit,user.effectiveMysticPath(),rank) <= MysticCombat.spiritCapacity(user.effectiveMysticPath(),rank) - 45
                        || user.astralReady(now + 160) && !user.astralReady(now));
            }
        };
    }

    static boolean isEnemy(LivingEntity user, LivingEntity other) {
        if (user == other || !other.isAlive() || other.isSpectator()) return false;
        if (Sparring.busy(user)) return Sparring.isSparPair(user, other);
        if (Sparring.busy(other)) return false;
        if (user.isAlliedTo(other) || other.isAlliedTo(user)) return false;
        if (user instanceof Folk folk) return folk.hostile(other);
        if (other instanceof Folk folk) return folk.hostile(user);
        if (other instanceof Player opponent) {
            return user instanceof ServerPlayer player && !opponent.isCreative() && player.canHarmPlayer(opponent)
                && Realms.get(player.serverLevel()).playerAtWar(player.getUUID(),
                    Realms.get(player.serverLevel()).faction(opponent.getUUID()));
        }
        if (other instanceof OwnableEntity ownable && ownable.getOwner() == user) return false;
        return other instanceof Enemy || Monsters.isMonster(other);
    }

    private static List<LivingEntity> enemiesNear(ServerLevel level, LivingEntity user, Vec3 center, double radius) {
        return level.getEntitiesOfClass(LivingEntity.class, AABB.ofSize(center, radius * 2, radius * 2, radius * 2),
            other -> other.getBoundingBox().getCenter().distanceToSqr(center) <= radius * radius
                && isEnemy(user, other) && level.clip(new ClipContext(center, other.getBoundingBox().getCenter(),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, user)).getType() == HitResult.Type.MISS);
    }

    private static Vec3 bombImpact(ServerLevel level, LivingEntity user, LivingEntity target) {
        Vec3 start = user.getEyePosition();
        Vec3 end = target == null ? start.add(user.getLookAngle().scale(12)) : target.getBoundingBox().getCenter();
        var block = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, user));
        Vec3 limit = block.getLocation();
        if (target == null) {
            var hit = ProjectileUtil.getEntityHitResult(user, start, limit,
                new AABB(start, limit).inflate(1), entity -> entity instanceof LivingEntity living && isEnemy(user, living),
                start.distanceToSqr(limit));
            if (hit != null) return hit.getLocation();
        }
        return block.getType() == HitResult.Type.MISS ? limit
            : limit.subtract(end.subtract(start).normalize().scale(0.05));
    }

    private static void activate(ServerLevel level, LivingEntity user, LivingEntity target, CombatKind kind) {
        switch (kind) {
            case BOMB -> {
                var center = bombImpact(level, user, target);
                ArcanaVfx.beam(level, user.getEyePosition(), center, 0xffd58a);
                for (var enemy : enemiesNear(level, user, center, 4.5)) {
                    enemy.hurt(level.damageSources().indirectMagic(user, user), 7);
                    enemy.addEffect(new MobEffectInstance(MobEffects.GLOWING, 120), user);
                }
                ArcanaVfx.shockRing(level, center, 4.5, 0xffd58a);
                ArcanaVfx.castSound(level, BlockPos.containing(center), SoundEvents.GENERIC_EXPLODE.value(), 1.3f,
                    SoundEvents.AMETHYST_BLOCK_CHIME, 1.45f);
            }
            case MIST -> {
                user.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 100, 0, false, false));
                user.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 100, 0, false, false));
                for (var enemy : enemiesNear(level, user, user.getBoundingBox().getCenter(), 6)) {
                    enemy.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 80), user);
                }
                var mist = new AreaEffectCloud(level, user.getX(), user.getY(), user.getZ());
                mist.setOwner(user);
                mist.setWaitTime(0);
                mist.setDuration(120);
                mist.setRadius(6);
                mist.setRadiusPerTick(-0.025f);
                mist.setParticle(ParticleTypes.SMOKE);
                level.addFreshEntity(mist);
                ArcanaVfx.vortex(level, user.position(), 3.25, 1.75, 0xa7caf5, ParticleTypes.ENCHANT);
            }
            case OIL -> {
                user.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 360, 1));
                user.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, 360));
                user.getPersistentData().putLong(OIL_UNTIL, level.getGameTime() + 360);
                ArcanaVfx.runeCircle(level, user.position(), 1.3, 6, 0xbaf2ff);
            }
            case DRAUGHT -> {
                user.heal(8);
                user.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 120, 1));
                user.removeEffect(MobEffects.POISON);
                user.removeEffect(MobEffects.WITHER);
                user.clearFire();
                ArcanaVfx.runeCircle(level, user.position(), 1.4, 6, 0x4ad8cf);
            }
            case AEGIS -> {
                user.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 240, 1));
                user.setAbsorptionAmount(Math.max(user.getAbsorptionAmount(), 8));
                user.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 240));
                ArcanaVfx.runeCircle(level, user.position(), 2.0, 8, 0xffd18d);
            }
            case NEEDLE -> {
                long now = level.getGameTime();
                if (user instanceof ServerPlayer player) {
                    var campaign = Campaign.get(level);
                    var hero = campaign.hero(player.getUUID());
                    restoreSpirit(hero);
                    campaign.setDirty();
                    Arcana.reduceAllCooldowns(level, player, 160L);
                    Relics.reduceOtherRelicCooldowns(level, player, -1, 160L);
                } else if (user instanceof Folk folk) {
                    var data = MysticCombat.folkData(folk);
                    int rank = folk.effectiveMysticTier();
                    if (rank > 0) {
                        data.putInt("spiritCur", Math.min(MysticCombat.spiritCapacity(folk.effectiveMysticPath(),rank), MysticCombat.folkSpirit(data,folk.effectiveMysticPath(),rank) + 60));
                        reduceCooldown(data, "arcanaCd", now);
                        reduceCooldown(data, "arcanaCd2", now);
                        if (folk.rosterRef != null || folk.atSea != null) Campaign.get(level).setDirty();
                    }
                }
                user.removeEffect(MobEffects.DARKNESS);
                user.removeEffect(MobEffects.CONFUSION);
                ArcanaVfx.runeCircle(level, user.position(), 1.6, 6, 0xc6a1ff);
            }
        }
    }

    private static void restoreSpirit(CompoundTag spirit) {
        spirit.putInt("spiritCur", Math.min(Arcana.maxSpirit(spirit), Arcana.spirit(spirit) + 60));
        spirit.putInt("spiritOverload", 0);
        spirit.remove("spiritDisorderUntil");
    }

    private static void reduceCooldown(CompoundTag hero, String key, long now) {
        long until = hero.getLong(key);
        if (until > now) hero.putLong(key, Math.max(now, until - 160));
    }

    private static void oilParticles(LivingDamageEvent.Post event) {
        if (!Arsenal.directMelee(event.getSource()) || event.getOriginalDamage() <= event.getBlockedDamage()
            || !(event.getSource().getEntity() instanceof LivingEntity user) || !(user.level() instanceof ServerLevel level)
            || user.getPersistentData().getLong(OIL_UNTIL) <= level.getGameTime()) return;
        var hit = event.getEntity().getBoundingBox().getCenter();
        level.sendParticles(ParticleTypes.END_ROD, hit.x, hit.y, hit.z, 7, 0.21, 0.22, 0.21, 0.07);
    }

    private static final class CombatConsumable extends OccultItem {
        private final CombatKind kind;

        CombatConsumable(CombatKind kind) {
            super(new Properties().stacksTo(16).rarity(Rarity.UNCOMMON));
            this.kind = kind;
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            var stack = player.getItemInHand(hand);
            if (player.getCooldowns().isOnCooldown(this)) return InteractionResultHolder.fail(stack);
            if (level instanceof ServerLevel server && player instanceof ServerPlayer user) {
                activate(server, user, null, kind);
                user.getCooldowns().addCooldown(this, 20);
                if (!user.hasInfiniteMaterials()) stack.shrink(1);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
    }

    private static final class Elixir extends OccultItem {
        Elixir() {
            super(new Properties().stacksTo(16));
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            var stack = player.getItemInHand(hand);
            if (level instanceof ServerLevel l && player instanceof ServerPlayer p) {
                var campaign = Campaign.get(l);
                var hero = campaign.hero(p.getUUID());
                hero.putInt("spiritOverload", 0);
                hero.remove("spiritDisorderUntil");
                hero.putInt("spiritCur", Math.min(Arcana.maxSpirit(hero), Arcana.spirit(hero) + 45));
                campaign.setDirty();
                p.removeEffect(MobEffects.DARKNESS);
                p.removeEffect(MobEffects.CONFUSION);
                stack.shrink(1);
                ArcanaVfx.runeCircle(l, p.position(), 1.65, 6, 0xbafaff);
                ArcanaVfx.castSound(l, p.blockPosition(), SoundEvents.GENERIC_DRINK, 1.1f,
                    SoundEvents.AMETHYST_BLOCK_CHIME, 1.55f);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
    }

    private static final class Chart extends OccultItem {
        Chart() {
            super(new Properties().stacksTo(16).rarity(Rarity.RARE));
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            var stack = player.getItemInHand(hand);
            if (level instanceof ServerLevel l && player instanceof ServerPlayer p) {
                var site = WorldChart.of(l.getSeed()).capitals.stream()
                    .filter(s -> s.style() == IslandLayout.HarborStyle.ASTRAL).findFirst().orElseThrow();
                var campaign = Campaign.get(l);
                var hero = campaign.hero(p.getUUID());
                boolean known = hero.getBoolean("astralDiscovered");
                p.sendSystemMessage(Component.translatable(TEXT + "astral_chart." + (known ? "known" : "discover"),
                    site.x(), site.z()));
                if (!known) {
                    hero.putBoolean("astralDiscovered", true);
                    campaign.setDirty();
                    stack.shrink(1);
                    ArcanaVfx.runeCircle(l, p.position(), 2.7, 8, 0xc6a1ff);
                    ArcanaVfx.castSound(l, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, 1.2f,
                        SoundEvents.AMETHYST_BLOCK_CHIME, 1.4f);
                }
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
    }

    /** 2.1.0 Per-pathway, per-stage promotion formula scroll (Survival Mode pathway progression). */
    private static final class PathwayFormulaItem extends Item {
        PathwayFormulaItem() {
            super(new Properties().stacksTo(16).rarity(Rarity.RARE));
        }

        @Override
        public Component getName(ItemStack stack) {
            int p = formulaPath(stack);
            int s = formulaStage(stack);
            String stageName = s == 1 ? "一阶·启灵" : s == 2 ? "二阶·执仪" : "三阶·秘使";
            return Component.literal("秘方 · " + Arcana.PATHS[p].name() + "（" + stageName + "）");
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            var stack = player.getItemInHand(hand);
            if (level instanceof ServerLevel l && player instanceof ServerPlayer p) {
                int path = formulaPath(stack);
                int stage = formulaStage(stack);
                if (Arcana.knowsFormula(Arcana.hero(l, p.getUUID()), path, stage)) {
                    Campaign.msg(p, "你早已参悟「" + Arcana.PATHS[path].name() + "」第 " + stage + " 阶晋升秘方，无需重复研读。");
                    return InteractionResultHolder.sidedSuccess(stack, false);
                }
                Arcana.learnFormula(l, p, path, stage);
                MainQuest.onArcanaAction(l, p.getUUID(), false);
                if (!p.isCreative()) stack.shrink(1);
                ArcanaVfx.runeCircle(l, p.position(), 2.2, 6, 0xddb6ff);
                l.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.1f, 1.35f);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            int p = formulaPath(stack);
            int s = formulaStage(stack);
            lines.add(Component.literal("右键参悟「" + Arcana.PATHS[p].name() + "」第 " + s + " 阶晋升配方").withStyle(ChatFormatting.LIGHT_PURPLE));
            lines.add(Component.literal("生存模式下各途径每阶段均需掌握对应秘方方可晋升").withStyle(ChatFormatting.GRAY));
        }
    }
}
