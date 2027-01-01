package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.registries.*;
import cn.archipelago.IslandLayout.HarborStyle;

/**
 * 2.7.0 Twenty Extraordinary Spirit-Powered Mystical Relics (法宝) with 4 Quality Tiers,
 * passive combat/utility auras, rich ArcanaVfx choreography, and Astral Forge provenance.
 */
final class Relics {
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(Archipelago.ID);

    static final String QUALITY_KEY = "relicQuality";
    static final String[] QUALITY_NAMES = {"凡品", "精良", "稀世", "圣遗"};
    static final String[] QUALITY_COLORS = {"§a", "§b", "§d", "§6"};
    static final double[] QUALITY_SCALE = {1.00, 1.28, 1.62, 2.05};
    static final double[] QUALITY_MELEE_SCALE = {1.00, 1.14, 1.28, 1.42};
    static final int[] QUALITY_DURABILITY = {220, 300, 400, 520};

    // Original 10 Relics (upgraded with Spirit cost, Quality scaling, passive aura & ArcanaVfx!)
    static final DeferredItem<Item> WIND_PEARL    = reg("relic_wind_pearl",    0, 420, 16, 0.0, false, "己舰顺风满帆 · 疾风力场击退近敌 · 迅捷II");
    static final DeferredItem<Item> SEA_COMPASS   = reg("relic_sea_compass",   1, 140, 12, 0.0, false, "480格探测暗礁/沉船/秘境 · 敌怪显形");
    static final DeferredItem<Item> STEAM_WATCH   = reg("relic_steam_watch",   2, 500, 22, 0.0, false, "火器满弹重置 · 缩减技能与其他法宝冷却14~28秒 · 急迫II");
    static final DeferredItem<Item> ABYSS_CONCH   = reg("relic_abyss_conch",   3, 460, 24, 0.0, false, "12格深海震荡波重创击退敌群 · 鼓舞友军");
    static final DeferredItem<Item> STAR_SHARD    = reg("relic_star_shard",    4, 420, 20, 0.0, false, "36格敌军显形易伤 · 天降星矢重创主目标");
    static final DeferredItem<Item> CORSAIR_CHARM = reg("relic_corsair_charm", 5, 420, 18, 0.0, false, "幽雾隐身 · 疾走III · 破隐伏击增伤");
    static final DeferredItem<Item> LION_HORN     = reg("relic_lion_horn",     6, 500, 26, 0.0, false, "18格全军力量II+抗性+护盾 · 战旗鼓舞");
    static final DeferredItem<Item> TIDE_BEAD     = reg("relic_tide_bead",     7, 340, 18, 0.0, false, "长效水肺+海豚之恩 · 高额回血 · 净化灼毒");
    static final DeferredItem<Item> FROST_FLUTE   = reg("relic_frost_flute",   8, 440, 24, 0.0, false, "11格极寒冰爆冻结迟缓III · 冰盾抗性II");
    static final DeferredItem<Item> MIRAGE_MIRROR = reg("relic_mirage_mirror", 9, 460, 22, 0.0, false, "净化全负面 · 回复II+护盾 · 10格致盲幻光");

    // 2.7.0 Ten New High-Impact Weapon & Artifact Relics (Total = 20 Relics!)
    static final DeferredItem<Item> THUNDER_HALBERD  = reg("relic_thunder_halberd",  10, 360, 30, 10.5, true,  "连锁天雷劈斩5敌 · 穿甲雷暴+麻痹虚弱");
    static final DeferredItem<Item> BLOODMOON_SABRE  = reg("relic_bloodmoon_sabre",  11, 340, 28, 10.0, true,  "猩红月牙斩波穿透敌阵 · 高额吸血化血盾");
    static final DeferredItem<Item> VOID_AEGIS       = reg("relic_void_aegis",       12, 420, 26,  6.5, false, "虚空星壁抗性III+厚盾 · 引力牵引反震击退");
    static final DeferredItem<Item> STARFALL_LANCE   = reg("relic_starfall_lance",   13, 380, 32, 11.0, true,  "18格贯日星束穿透 · 召唤天降星陨二段引爆");
    static final DeferredItem<Item> TIDAL_TRIDENT    = reg("relic_tidal_trident",    14, 380, 30, 10.5, true,  "12格深海漩涡聚敌重压 · 克制海怪与敌舰");
    static final DeferredItem<Item> CHRONOS_GLASS    = reg("relic_chronos_glass",    15, 560, 34,  0.0, false, "时间领域冻结近敌迟缓IV · 急行回血并缩减技能与法宝冷却");
    static final DeferredItem<Item> DRAGONFLAME_BLADE= reg("relic_dragonflame_blade",16, 360, 30, 11.5, true,  "扇形熔岩龙炎斩波 · 大范围引燃爆裂+抗火");
    static final DeferredItem<Item> PHANTOM_BOW      = reg("relic_phantom_bow",      17, 260, 26,  7.5, false, "3道自动追踪星灵箭 · 24格穿甲法术齐射");
    static final DeferredItem<Item> GRAVITY_HAMMER   = reg("relic_gravity_hammer",   18, 400, 32, 12.5, true,  "跃起镇岳重砸 · 重力星阵碎盾禁锢+高伤震荡");
    static final DeferredItem<Item> SOUL_LANTERN     = reg("relic_soul_lantern",     19, 440, 28,  0.0, false, "13格汲取敌魂 · 群体治愈并护盾反哺友军");

    private static DeferredItem<Item> reg(String id, int kind, int cdTicks, int spiritCost, double attackDamage, boolean weaponRelic, String tip) {
        return ITEMS.register(id, () -> new RelicItem(kind, cdTicks, spiritCost, attackDamage, weaponRelic, tip));
    }

    static void install(IEventBus bus) {
        ITEMS.register(bus);
        NeoForge.EVENT_BUS.addListener(Relics::tickHeldPassives);
        bus.addListener((net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent e) -> {
            if (e.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES || e.getTabKey() == CreativeModeTabs.COMBAT) {
                for (Item item : all()) e.accept(withQuality(item, 2));
            }
        });
    }

    static Item[] all() {
        return new Item[]{
            WIND_PEARL.get(), SEA_COMPASS.get(), STEAM_WATCH.get(), ABYSS_CONCH.get(), STAR_SHARD.get(),
            CORSAIR_CHARM.get(), LION_HORN.get(), TIDE_BEAD.get(), FROST_FLUTE.get(), MIRAGE_MIRROR.get(),
            THUNDER_HALBERD.get(), BLOODMOON_SABRE.get(), VOID_AEGIS.get(), STARFALL_LANCE.get(), TIDAL_TRIDENT.get(),
            CHRONOS_GLASS.get(), DRAGONFLAME_BLADE.get(), PHANTOM_BOW.get(), GRAVITY_HAMMER.get(), SOUL_LANTERN.get()
        };
    }

    static boolean isRelic(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.getItem() instanceof RelicItem;
    }

    static boolean isWeaponRelic(ItemStack stack) {
        return stack != null && stack.getItem() instanceof RelicItem r && r.weaponRelic;
    }

    static int qualityOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return 0;
        var cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd == null) return 0;
        return Math.clamp(cd.copyTag().getInt(QUALITY_KEY), 0, 3);
    }

    static double qualityScale(ItemStack stack) {
        return QUALITY_SCALE[qualityOf(stack)];
    }

    static int maxDurabilityForQuality(int quality) {
        return QUALITY_DURABILITY[Math.clamp(quality, 0, 3)];
    }

    static double meleeDamageForQuality(double baseDamage, int quality) {
        if (baseDamage <= 0.0) return 0.0;
        return Math.round(baseDamage * QUALITY_MELEE_SCALE[Math.clamp(quality, 0, 3)] * 100.0) / 100.0;
    }

    static boolean isDepleted(ItemStack stack) {
        return isRelic(stack) && stack.isDamageableItem() && stack.getDamageValue() >= stack.getMaxDamage() - 1;
    }

    /** Consumes 1 point of Relic durability without ever permanently shattering the Relic (stops at 1 remaining durability). */
    static void wearRelic(ItemStack stack, Player user) {
        if (!isRelic(stack) || !stack.isDamageableItem()) return;
        if (user != null && user.isCreative()) return;
        int max = stack.getMaxDamage();
        if (stack.getDamageValue() < max - 1) {
            stack.setDamageValue(stack.getDamageValue() + 1);
        }
    }

    /** Repairs a damaged Relic by 50% of its max durability (returns true if any durability was restored). */
    static boolean repairRelicStack(ItemStack stack) {
        if (!isRelic(stack) || !stack.isDamageableItem() || !stack.isDamaged()) return false;
        int restore = Math.max(1, (int) Math.ceil(stack.getMaxDamage() * 0.50));
        stack.setDamageValue(Math.max(0, stack.getDamageValue() - restore));
        return true;
    }

    static ItemStack applyQualityStats(ItemStack stack, int quality) {
        if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof RelicItem r)) return stack;
        int q = Math.clamp(quality, 0, 3);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(QUALITY_KEY, q));
        int oldMax = Math.max(1, stack.getMaxDamage());
        int newMax = maxDurabilityForQuality(q);
        if (oldMax != newMax) {
            int wear = (int) Math.round((double) stack.getDamageValue() * newMax / oldMax);
            stack.set(DataComponents.MAX_DAMAGE, newMax);
            stack.setDamageValue(Math.min(newMax - 1, Math.max(0, wear)));
        }
        if (r.attackDamage > 0.0) {
            double scaledDmg = meleeDamageForQuality(r.attackDamage, q);
            double spd = RelicItem.attackSpeedFor(r.kind);
            var mods = ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE,
                    new AttributeModifier(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "relic_dmg_" + r.kind),
                        scaledDmg, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED,
                    new AttributeModifier(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "relic_spd_" + r.kind),
                        spd, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                .build();
            stack.set(DataComponents.ATTRIBUTE_MODIFIERS, mods);
        }
        return stack;
    }

    static ItemStack withQuality(Item item, int quality) {
        return applyQualityStats(new ItemStack(item), quality);
    }

    /** Keep each faction group's expected number of carriers while moving relics up the ranks. */
    static double carrierChance(boolean astral,int tier,int[] population){
        double budget=astral?.75:.16;
        int count=population[0]+population[1]+population[2];
        if(count==0){population=new int[]{4,4,2};count=10;}
        double[] offsets=astral?new double[]{-1.7,.1,1.7}:new double[]{-1.65,-.05,1.1};
        double low=-12,high=12;
        for(int i=0;i<30;i++){
            double middle=(low+high)*.5;
            double expected=0;
            for(int rank=0;rank<3;rank++)expected+=population[rank]*chanceFromLogOdds(middle+offsets[rank]);
            if(expected<budget*count)low=middle;else high=middle;
        }
        return chanceFromLogOdds((low+high)*.5+offsets[Math.clamp(tier,1,3)-1]);
    }

    private static double chanceFromLogOdds(double value){
        return 1/(1+Math.exp(-value));
    }

    static ItemStack randomRelic(RandomSource rng) {
        return randomRelic(rng, 0, 2);
    }

    static ItemStack randomRelic(RandomSource rng, int minQ, int maxQ) {
        var list = all();
        Item pick = list[rng.nextInt(list.length)];
        int lo = Math.clamp(minQ, 0, 3);
        int hi = Math.clamp(maxQ, lo, 3);
        int roll = lo;
        if (hi > lo) {
            int r = rng.nextInt(100);
            if (hi == 3 && r < 22) roll = 3;
            else if (hi >= 2 && r < 58) roll = Math.max(lo, 2);
            else if (hi >= 1 && r < 85) roll = Math.max(lo, 1);
            else roll = lo;
        }
        return withQuality(pick, roll);
    }

    static Item forFaction(HarborStyle style) {
        return switch (style) {
            case SOUTHERN -> LION_HORN.get();
            case NORTHERN -> GRAVITY_HAMMER.get();
            case SAKURA -> DRAGONFLAME_BLADE.get();
            case SAFFRON -> MIRAGE_MIRROR.get();
            case LAGOON -> TIDAL_TRIDENT.get();
            case FOUNDRY -> STEAM_WATCH.get();
            case WINDMILL -> WIND_PEARL.get();
            case NEUTRAL -> SEA_COMPASS.get();
            case CORSAIR -> BLOODMOON_SABRE.get();
            default -> STARFALL_LANCE.get();
        };
    }

    static final class RelicItem extends Item {
        final int kind;
        final int cooldown;
        final int spiritCost;
        final double attackDamage;
        final boolean weaponRelic;
        final String tip;

        RelicItem(int kind, int cooldown, int spiritCost, double attackDamage, boolean weaponRelic, String tip) {
            super(buildProps(kind, attackDamage));
            this.kind = kind;
            this.cooldown = cooldown;
            this.spiritCost = spiritCost;
            this.attackDamage = attackDamage;
            this.weaponRelic = weaponRelic;
            this.tip = tip;
        }

        private static double attackSpeedFor(int kind) {
            return switch (kind) {
                case 18 -> -2.75; // Gravity Hammer
                case 10, 13 -> -2.45; // Halberd / Lance
                case 11, 16 -> -2.10; // Sabre / Blade
                default -> -2.30;
            };
        }

        private static Item.Properties buildProps(int kind, double attackDamage) {
            var p = new Item.Properties().stacksTo(1).durability(QUALITY_DURABILITY[0]).rarity(kind >= 10 ? Rarity.EPIC : Rarity.RARE);
            if (attackDamage > 0.0) {
                var mods = ItemAttributeModifiers.builder()
                    .add(Attributes.ATTACK_DAMAGE,
                        new AttributeModifier(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "relic_dmg_" + kind),
                            attackDamage, AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                    .add(Attributes.ATTACK_SPEED,
                        new AttributeModifier(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "relic_spd_" + kind),
                            attackSpeedFor(kind), AttributeModifier.Operation.ADD_VALUE), EquipmentSlotGroup.MAINHAND)
                    .build();
                p.attributes(mods);
            }
            return p;
        }

        @Override
        public boolean isValidRepairItem(ItemStack toRepair, ItemStack repair) {
            return repair.is(OccultItems.ASTRAL_REPAIR_CRYSTAL.get());
        }

        @Override
        public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
            if (attackDamage > 0.0) {
                wearRelic(stack, attacker instanceof Player pl ? pl : null);
            }
            return true;
        }

        @Override
        public boolean isFoil(ItemStack stack) {
            return qualityOf(stack) >= 2 || kind >= 10;
        }

        @Override
        public Component getName(ItemStack stack) {
            int q = qualityOf(stack);
            return Component.literal(QUALITY_COLORS[q] + "[" + QUALITY_NAMES[q] + "] ")
                .append(super.getName(stack));
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext ctx, List<Component> lines, TooltipFlag flag) {
            int q = qualityOf(stack);
            int pct = (int) Math.round(QUALITY_SCALE[q] * 100);
            int meleePct = (int) Math.round((QUALITY_MELEE_SCALE[q] - 1.0) * 100);
            String meleeTag = attackDamage > 0.0 && meleePct > 0 ? (" · 近战+" + meleePct + "%") : "";
            lines.add(Component.literal("§b非凡法宝 " + QUALITY_COLORS[q] + "【" + QUALITY_NAMES[q] + " · " + pct + "%技能威力" + meleeTag + "】"
                + " §7· 耗灵 " + spiritCost + " · 冷却 " + (cooldown / 20) + "秒"));
            lines.add(Component.literal("§e" + tip));
            lines.add(Component.literal("§7持有被动：" + passiveSummary(kind)).withStyle(ChatFormatting.GRAY));
            if (isDepleted(stack)) {
                lines.add(Component.literal("§c⚠ 灵性枯竭：需携带「星髓缀灵晶」于铁砧或天驱执事处修补！"));
            } else {
                lines.add(Component.literal("§8仅天驱·炼金术士途径可锻造 · 需稀有「星髓缀灵晶」修补"));
            }
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (player.getCooldowns().isOnCooldown(this)) return InteractionResultHolder.pass(stack);
            if (!level.isClientSide && level instanceof ServerLevel l && player instanceof ServerPlayer sp) {
                if (!sp.isCreative() && isDepleted(stack)) {
                    Campaign.msg(sp, "✦ 法宝「" + stack.getHoverName().getString() + "」灵性枯竭！请携稀有「星髓缀灵晶」在铁砧或天驱执事处修补。");
                    return InteractionResultHolder.fail(stack);
                }
                if (!Arcana.consumeSpirit(l, sp, spiritCost)) {
                    return InteractionResultHolder.fail(stack);
                }
                int q = qualityOf(stack);
                if (activate(l, sp, kind, q)) {
                    wearRelic(stack, sp);
                    int baseCd = Math.max(40, (int) Math.round(cooldown * (1.0 - q * 0.08)));
                    int cd = Arcana.relicCooldown(l, sp.getUUID(), baseCd);
                    player.getCooldowns().addCooldown(this, cd);
                    recordRelicCooldown(l, sp, kind, l.getGameTime() + cd);
                }
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
    }

    /** 2.11.10 Persists active relic cooldown deadlines on hero NBT so cooldown-reducing relics/consumables update ItemCooldowns accurately. */
    static void recordRelicCooldown(ServerLevel l, ServerPlayer p, int kind, long untilTick) {
        var d = Campaign.get(l);
        var map = Campaign.section(d.hero(p.getUUID()), "relicCdUntil");
        map.putLong(Integer.toString(kind), untilTick);
        d.setDirty();
    }

    /**
     * 2.11.10 Reduces active ItemCooldowns on all Relics (except excludeKind) and syncs ClientboundCooldownPacket immediately.
     * Returns the number of active relics whose cooldown was reduced or cleared.
     */
    static int reduceOtherRelicCooldowns(ServerLevel l, ServerPlayer p, int excludeKind, long cutTicks) {
        if (l == null || p == null || cutTicks <= 0L) return 0;
        long now = l.getGameTime();
        var d = Campaign.get(l);
        var map = Campaign.section(d.hero(p.getUUID()), "relicCdUntil");
        var cds = p.getCooldowns();
        int reduced = 0;
        for (Item item : all()) {
            if (!(item instanceof RelicItem r) || r.kind == excludeKind) continue;
            if (!cds.isOnCooldown(r)) continue;
            String key = Integer.toString(r.kind);
            long storedUntil = map.getLong(key);
            long rem = storedUntil > now
                ? (storedUntil - now)
                : Math.max(1L, Math.round(cds.getCooldownPercent(r, 0f) * r.cooldown));
            long nextRem = Math.max(0L, rem - cutTicks);
            if (nextRem <= 0L) {
                cds.removeCooldown(r);
                map.remove(key);
            } else {
                cds.addCooldown(r, (int) nextRem);
                map.putLong(key, now + nextRem);
            }
            reduced++;
        }
        if (reduced > 0) d.setDirty();
        return reduced;
    }

    private static Vec3 safeDir(Vec3 from, Vec3 to, Vec3 fallback) {
        Vec3 delta = to.subtract(from);
        return delta.lengthSqr() < 1e-4 ? fallback : delta.normalize();
    }

    private static String passiveSummary(int kind) {
        return switch (kind) {
            case 0, 5 -> "常驻轻身迅捷";
            case 1, 4 -> "常驻星眸夜视";
            case 2, 15 -> "灵能恢复加速";
            case 3, 7, 14 -> "水下呼吸与潮汐庇护";
            case 6, 12, 18 -> "护体抗性强化";
            case 8, 9 -> "缓降与异常抗性";
            case 10, 11, 13, 16, 17 -> "持握增幅力量与锋锐";
            default -> "周期恢复生命与灵光护体";
        };
    }

    /** Periodic held-in-hand passive aura for Relics (every 2s) so Relics feel superior to mundane gear even between casts. */
    static void tickHeldPassives(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !p.isAlive() || p.isSpectator()) return;
        if (p.tickCount % 40 != 0) return;
        ItemStack main = p.getMainHandItem();
        ItemStack off = p.getOffhandItem();
        RelicItem r = main.getItem() instanceof RelicItem rm ? rm : (off.getItem() instanceof RelicItem ro ? ro : null);
        if (r == null) return;
        ItemStack held = main.getItem() instanceof RelicItem ? main : off;
        int q = qualityOf(held);
        int amp = q >= 3 ? 1 : 0;
        switch (r.kind) {
            case 0, 5 -> p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 70, amp, true, false));
            case 1, 4 -> p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 260, 0, true, false));
            case 2, 15 -> {
                var h = Arcana.hero(p.serverLevel(), p.getUUID());
                int cur = Arcana.spirit(h), max = Arcana.maxSpirit(h);
                if (cur < max) {
                    h.putInt("spiritCur", Math.min(max, cur + 2 + q));
                    Arcana.syncHud(p);
                }
            }
            case 3, 7, 14 -> {
                p.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 80, 0, true, false));
                if (p.isInWater()) p.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, 80, amp, true, false));
            }
            case 6, 12, 18 -> p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 70, amp, true, false));
            case 8, 9 -> p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 70, 0, true, false));
            case 10, 11, 13, 16, 17 -> p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 70, amp, true, false));
            default -> {
                if (p.getHealth() < p.getMaxHealth()) p.heal(0.6f + q * 0.4f);
            }
        }
    }

    static boolean activate(ServerLevel l, ServerPlayer p, int kind) {
        return activate(l, p, kind, 0);
    }

    static boolean activate(ServerLevel l, ServerPlayer p, int kind, int quality) {
        double sc = QUALITY_SCALE[Math.clamp(quality, 0, 3)];
        int durBonus = (int) Math.round(quality * 40);
        Vec3 pos = p.position();
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle().normalize();

        switch (kind) {
            case 0 -> { // 定风珠
                int biased = 0;
                long tailwindEnd = l.getGameTime() + (long) Math.round(400L * sc);
                for (var s : Keel.all(l)) {
                    if (s.own(p) && !s.tag.getBoolean("wreck") && s.position().distanceTo(pos) < 96) {
                        double targetBias = s.yaw() - Wind.angle(l.getGameTime());
                        s.tag.putDouble("windBias", Math.atan2(Math.sin(targetBias), Math.cos(targetBias)));
                        s.tag.putLong("arcanaTailwindUntil", Math.max(s.tag.getLong("arcanaTailwindUntil"), tailwindEnd));
                        biased++;
                    }
                }
                if (biased > 0) Campaign.get(l).setDirty();
                int pushed = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(8.5), ent -> isHostile(p, ent))) {
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (5.0 * sc), 0x79f2e6);
                    var push = safeDir(pos, e.position(), look).scale(1.15);
                    e.push(push.x, 0.35, push.z);
                    pushed++;
                }
                p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 160 + durBonus, 1));
                ArcanaVfx.shockRing(l, pos.add(0, 0.6, 0), 8.0, 0x79f2e6);
                ArcanaVfx.vortex(l, pos, 3.2, 2.2, 0xb8fff6, ParticleTypes.CLOUD);
                l.playSound(null, p.blockPosition(), SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 1.0f, 1.15f);
                Campaign.msg(p, "定风珠引动狂风：" + (biased > 0 ? biased + " 艘己舰满帆顺风，" : "") + "震退 " + pushed + " 名近敌！");
                return true;
            }
            case 1 -> { // 寻礁罗盘
                var chart = WorldChart.of(l.getSeed());
                var f = Reefs.nearest(l.getSeed(), chart, p.getBlockX(), p.getBlockZ(), 480, -1);
                int marked = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(32.0), ent -> isHostile(p, ent))) {
                    e.addEffect(new MobEffectInstance(MobEffects.GLOWING, 240 + durBonus, 0));
                    marked++;
                }
                ArcanaVfx.runeCircle(l, pos, 2.4, 8, 0x6ce5ff);
                l.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0f, 1.25f);
                if (f == null) {
                    Campaign.msg(p, "寻礁罗盘扫荡 480 格海域：暂无暗礁宝藏，显形周围 " + marked + " 名敌目标。");
                } else {
                    int dist = (int) Math.round(Math.hypot(f.x() - p.getBlockX(), f.z() - p.getBlockZ()));
                    Campaign.msg(p, "寻礁罗盘指向" + bearing(f.x() - p.getBlockX(), f.z() - p.getBlockZ())
                        + "约 " + dist + " 格【" + f.label() + "】（" + f.x() + ", " + f.z() + "），标记 " + marked + " 敌！");
                }
                return true;
            }
            case 2 -> { // 蒸汽怀表
                Firearms.resetCooldowns(p);
                Firearms.refillAllMags(p);
                long cut = (long) Math.round(280L * sc);
                Arcana.reduceAllCooldowns(l, p, cut);
                int relicsCut = reduceOtherRelicCooldowns(l, p, 2, cut);
                p.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, 180 + durBonus, 1));
                p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 140 + durBonus, 1));
                ArcanaVfx.runeCircle(l, pos, 2.0, 10, 0xffaa44);
                ArcanaVfx.shockRing(l, pos.add(0, 0.8, 0), 4.0, 0xffd27a);
                l.playSound(null, p.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 1.0f, 1.5f);
                Campaign.msg(p, "蒸汽怀表瞬时校准：火器满弹重置，非凡技能"
                    + (relicsCut > 0 ? "及 " + relicsCut + " 件法宝" : "与其他法宝") + "冷却缩减 " + (cut / 20) + " 秒！");
                return true;
            }
            case 3 -> { // 深渊号角
                int hits = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(12.0), ent -> isHostile(p, ent))) {
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (8.5 * sc), 0x3bc2ff);
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 140 + durBonus, 2));
                    e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 120 + durBonus, 0));
                    var push = safeDir(pos, e.position(), look).scale(1.1);
                    e.push(push.x, 0.35, push.z);
                    hits++;
                }
                for (var f : l.getEntitiesOfClass(Folk.class, p.getBoundingBox().inflate(14.0), fk -> p.getUUID().equals(fk.captain))) {
                    f.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 160 + durBonus, 0));
                }
                ArcanaVfx.shockRing(l, pos.add(0, 0.7, 0), 11.5, 0x3bc2ff);
                l.sendParticles(ParticleTypes.BUBBLE_POP, p.getX(), p.getY() + 1.0, p.getZ(), 36, 4.0, 1.0, 4.0, 0.12);
                l.playSound(null, p.blockPosition(), SoundEvents.ELDER_GUARDIAN_AMBIENT, SoundSource.PLAYERS, 1.0f, 1.15f);
                Campaign.msg(p, "深渊号角卷起海潮震荡，重创击退 " + hits + " 名敌军！");
                return true;
            }
            case 4 -> { // 星陨碎片
                int marked = 0;
                LivingEntity primary = null;
                double bestD = Double.POSITIVE_INFINITY;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(36.0), ent -> isHostile(p, ent))) {
                    e.addEffect(new MobEffectInstance(MobEffects.GLOWING, 360 + durBonus, 0));
                    e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 160 + durBonus, 0));
                    double d = e.distanceToSqr(p);
                    if (d < bestD && d < 24 * 24) { bestD = d; primary = e; }
                    marked++;
                }
                if (primary != null) {
                    Vec3 sky = primary.position().add(0, 14, 0);
                    ArcanaVfx.beam(l, sky, primary.getBoundingBox().getCenter(), 0xffe48f);
                    ArcanaVfx.shockRing(l, primary.position().add(0, 0.4, 0), 4.2, 0xd9a8ff);
                    ArcanaVfx.mysticHurt(l, p, primary, l.damageSources().indirectMagic(p, p), (float) (10.5 * sc), 0xffe48f);
                }
                p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 600 + durBonus, 0));
                l.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_CLUSTER_BREAK, SoundSource.PLAYERS, 1.0f, 1.35f);
                Campaign.msg(p, "星陨碎片贯照夜空：显形 " + marked + " 敌" + (primary != null ? "，星矢重创「" + primary.getName().getString() + "」！" : "！"));
                return true;
            }
            case 5 -> { // 私掠护符
                p.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 140 + durBonus, 0));
                p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 160 + durBonus, 2));
                p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 140 + durBonus, quality >= 2 ? 1 : 0));
                ArcanaVfx.vortex(l, pos, 2.6, 2.0, 0x9b6bff, ParticleTypes.LARGE_SMOKE);
                l.playSound(null, p.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 1.0f, 0.85f);
                Campaign.msg(p, "私掠护符化出幽影浓雾，隐身疾驰并强化伏击伤害！");
                return true;
            }
            case 6 -> { // 赤狮战角
                int strAmp = quality >= 2 ? 2 : 1;
                p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 200 + durBonus, strAmp));
                p.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 240 + durBonus, quality >= 2 ? 2 : 1));
                p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200 + durBonus, 0));
                int allies = 0;
                for (var f : l.getEntitiesOfClass(Folk.class, p.getBoundingBox().inflate(18.0), fk -> p.getUUID().equals(fk.captain))) {
                    f.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 200 + durBonus, 1));
                    f.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 200 + durBonus, 1));
                    f.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 200 + durBonus, 1));
                    allies++;
                }
                ArcanaVfx.shockRing(l, pos.add(0, 0.6, 0), 12.0, 0xffb347);
                ArcanaVfx.runeCircle(l, pos, 2.8, 8, 0xffd266);
                l.playSound(null, p.blockPosition(), SoundEvents.GOAT_HORN_SOUND_VARIANTS.get(0).value(), SoundSource.PLAYERS, 1.1f, 0.95f);
                Campaign.msg(p, "赤狮战角震彻战阵！鼓舞自身与 " + allies + " 名麾下将士全属性飙升！");
                return true;
            }
            case 7 -> { // 避水潮珠
                p.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 1200 + durBonus * 3, 0));
                p.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE, 520 + durBonus, 1));
                p.clearFire();
                p.removeEffect(MobEffects.POISON);
                p.heal((float) (6.0 * sc));
                ArcanaVfx.runeCircle(l, pos, 2.2, 8, 0x3de8ff);
                l.playSound(null, p.blockPosition(), SoundEvents.CONDUIT_ACTIVATE, SoundSource.PLAYERS, 1.0f, 1.25f);
                Campaign.msg(p, "避水潮珠水镜护体：畅游海底、净毒灭火并恢复生命！");
                return true;
            }
            case 8 -> { // 霜风骨笛
                int hits = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(11.0), ent -> isHostile(p, ent))) {
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().source(DamageTypes.FREEZE, p), (float) (8.5 * sc), 0x99ecff);
                    e.setTicksFrozen(Math.max(e.getTicksFrozen(), 220 + durBonus));
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 140 + durBonus, 2));
                    hits++;
                }
                p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 180 + durBonus, 1));
                ArcanaVfx.shockRing(l, pos.add(0, 0.5, 0), 10.5, 0x99ecff);
                l.sendParticles(ParticleTypes.SNOWFLAKE, p.getX(), p.getY() + 1.0, p.getZ(), 48, 3.8, 1.0, 3.8, 0.06);
                l.playSound(null, p.blockPosition(), SoundEvents.GLASS_BREAK, SoundSource.PLAYERS, 0.9f, 1.35f);
                Campaign.msg(p, "霜风骨笛极寒爆裂，冻伤冰封 " + hits + " 名敌军！");
                return true;
            }
            case 9 -> { // 海市蜃镜
                p.removeEffect(MobEffects.POISON);
                p.removeEffect(MobEffects.WITHER);
                p.removeEffect(MobEffects.WEAKNESS);
                p.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
                p.removeEffect(MobEffects.BLINDNESS);
                p.removeEffect(MobEffects.DARKNESS);
                p.addEffect(new MobEffectInstance(MobEffects.REGENERATION, 140 + durBonus, 1));
                p.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 180 + durBonus, quality >= 2 ? 2 : 1));
                p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 180 + durBonus, 0));
                int blinded = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(10.0), ent -> isHostile(p, ent))) {
                    e.addEffect(new MobEffectInstance(MobEffects.BLINDNESS, 110 + durBonus, 0));
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (5.0 * sc), 0xf2b5ff);
                    blinded++;
                }
                ArcanaVfx.runeCircle(l, pos, 2.5, 10, 0xf2b5ff);
                ArcanaVfx.shockRing(l, pos.add(0, 1.0, 0), 9.0, 0xffffff);
                l.playSound(null, p.blockPosition(), SoundEvents.ILLUSIONER_MIRROR_MOVE, SoundSource.PLAYERS, 1.0f, 1.1f);
                Campaign.msg(p, "海市蜃镜澄净万毒并立幻光护盾，致盲灼伤 " + blinded + " 名近敌！");
                return true;
            }
            case 10 -> { // 惊雷镇海戟 — Chain Lightning Cleave
                var foes = l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(14.0), ent -> isHostile(p, ent));
                foes.sort(Comparator.comparingDouble(e -> e.distanceToSqr(p)));
                int maxTargets = 4 + quality;
                int hit = 0;
                Vec3 prev = eye;
                for (var e : foes) {
                    if (hit >= maxTargets) break;
                    Vec3 c = e.getBoundingBox().getCenter();
                    ArcanaVfx.beam(l, prev, c, 0x7ae8ff);
                    ArcanaVfx.shockRing(l, e.position().add(0, 0.3, 0), 2.6, 0xc7f5ff);
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().source(DamageTypes.LIGHTNING_BOLT, p), (float) (11.0 * sc), 0x7ae8ff);
                    e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 120 + durBonus, 1));
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 80 + durBonus, 2));
                    prev = c;
                    hit++;
                }
                if (hit == 0) ArcanaVfx.beam(l, eye, eye.add(look.scale(12)), 0x7ae8ff);
                l.playSound(null, p.blockPosition(), SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.PLAYERS, 0.85f, 1.3f);
                Campaign.msg(p, "⚡ 惊雷镇海戟引动九霄连环天雷，穿甲劈斩 " + hit + " 名敌人！");
                return true;
            }
            case 11 -> { // 血月噬魂刀 — Crimson Crescent Slash + Life Siphon
                Vec3 end = eye.add(look.scale(11.0));
                ArcanaVfx.beam(l, eye, end, 0xff2b55);
                ArcanaVfx.shockRing(l, pos.add(look.scale(4.5)).add(0, 0.9, 0), 5.5, 0xd9143f);
                int hit = 0;
                float healed = 0f;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(11.5), ent -> isHostile(p, ent))) {
                    Vec3 rel = e.position().subtract(pos);
                    if (rel.lengthSqr() > 4.0 && rel.normalize().dot(look) < 0.20) continue;
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (11.5 * sc), 0xff2b55);
                    e.addEffect(new MobEffectInstance(MobEffects.WITHER, 100 + durBonus, 1));
                    healed += (float) (2.5 * sc);
                    hit++;
                }
                if (healed > 0f) {
                    p.heal(Math.min(14.0f, healed));
                    p.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 160 + durBonus, quality >= 2 ? 2 : 1));
                }
                l.playSound(null, p.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 1.1f, 0.72f);
                Campaign.msg(p, "🩸 血月噬魂刀斩出猩红月弧，重创 " + hit + " 敌并汲血回复！");
                return true;
            }
            case 12 -> { // 虚空星盾 — Invulnerable Reflective Barrier + Gravity Pull & Repulse
                p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 140 + durBonus, 2));
                p.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 200 + durBonus, 2 + (quality >= 3 ? 1 : 0)));
                int hit = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(9.5), ent -> isHostile(p, ent))) {
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (8.0 * sc), 0x9e6bff);
                    var push = safeDir(pos, e.position(), look).scale(1.45);
                    e.push(push.x, 0.45, push.z);
                    hit++;
                }
                ArcanaVfx.runeCircle(l, pos, 3.0, 12, 0x9e6bff);
                ArcanaVfx.shockRing(l, pos.add(0, 1.0, 0), 9.0, 0x6236ff);
                l.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.0f, 1.25f);
                Campaign.msg(p, "🛡 虚空星盾展开反震星壁，护盾充盈并震飞 " + hit + " 名敌军！");
                return true;
            }
            case 13 -> { // 星陨贯日枪 — Piercing Starlight Beam + Meteor Strike
                Vec3 end = eye.add(look.scale(18.0));
                ArcanaVfx.beam(l, eye, end, 0xfff08a);
                int hit = 0;
                Vec3 impact = end;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(19.0), ent -> isHostile(p, ent))) {
                    Vec3 rel = e.getBoundingBox().getCenter().subtract(eye);
                    double proj = rel.dot(look);
                    if (proj < 0 || proj > 18.5) continue;
                    double perpSq = rel.subtract(look.scale(proj)).lengthSqr();
                    if (perpSq <= 2.6 * 2.6) {
                        ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (13.0 * sc), 0xfff08a);
                        e.addEffect(new MobEffectInstance(MobEffects.GLOWING, 220 + durBonus, 0));
                        impact = e.position();
                        hit++;
                    }
                }
                ArcanaVfx.beam(l, impact.add(0, 16, 0), impact, 0xffb84d);
                ArcanaVfx.shockRing(l, impact.add(0, 0.4, 0), 5.5, 0xffe480);
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().move(impact.subtract(pos)).inflate(5.0), ent -> isHostile(p, ent))) {
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (6.5 * sc), 0xffb84d);
                }
                l.playSound(null, p.blockPosition(), SoundEvents.TRIDENT_THUNDER.value(), SoundSource.PLAYERS, 0.9f, 1.3f);
                Campaign.msg(p, "✦ 星陨贯日枪贯穿 18 格并引落星陨，轰击 " + hit + " 名敌军！");
                return true;
            }
            case 14 -> { // 怒涛海王叉 — Crushing Whirlpool & Tsunami Surge (damages sea monsters & hostile ships)
                Vec3 center = pos.add(look.scale(5.5));
                ArcanaVfx.vortex(l, center, 5.2, 3.2, 0x20a8ff, ParticleTypes.BUBBLE_POP);
                ArcanaVfx.shockRing(l, center.add(0, 0.5, 0), 11.0, 0x45d6ff);
                int hit = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(12.0), ent -> isHostile(p, ent))) {
                    boolean seaBonus = e.isInWater() || Monsters.isMonster(e);
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().source(DamageTypes.DROWN, p), (float) ((seaBonus ? 14.5 : 10.5) * sc), 0x20a8ff);
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 140 + durBonus, 2));
                    Vec3 pull = safeDir(e.position(), center, look).scale(0.85);
                    e.push(pull.x, 0.25, pull.z);
                    hit++;
                }
                int shipsHit = 0;
                var realms = Realms.get(l);
                var ownFac = realms.faction(p.getUUID());
                for (var s : Keel.all(l)) {
                    if (s.own(p) || s.tag.getBoolean("wreck") || s.position().distanceToSqr(pos) > 26.0 * 26.0) continue;
                    var sNation = s.nation();
                    boolean enemyShip = s.pirate() || s.tag.getBoolean("pirate")
                        || (sNation != null && (realms.playerHostileTo(l, p.getUUID(), sNation)
                            || realms.playerAtWar(p.getUUID(), sNation)
                            || (ownFac != null && realms.atWar(ownFac, sNation))));
                    if (!enemyShip) continue;
                    int dmg = (int) Math.round(16.0 * sc);
                    s.tag.putInt("hp", Math.max(1, s.tag.getInt("hp") - dmg));
                    s.tag.putInt("flood", Math.min(100, s.tag.getInt("flood") + 12 + quality * 4));
                    s.tag.putInt("leaks", Math.min(8, s.tag.getInt("leaks") + 1));
                    ArcanaVfx.vortex(l, s.position().add(0, 1.5, 0), 4.5, 3.0, 0x20a8ff, ParticleTypes.SPLASH);
                    shipsHit++;
                }
                if (shipsHit > 0) Campaign.get(l).setDirty();
                l.playSound(null, p.blockPosition(), SoundEvents.TRIDENT_RIPTIDE_3.value(), SoundSource.PLAYERS, 1.0f, 0.9f);
                Campaign.msg(p, "🌊 怒涛海王叉掀起深海漩涡，重压 " + hit + " 名敌人"
                    + (shipsHit > 0 ? "并撕裂灌水 " + shipsHit + " 艘敌舰！" : "！"));
                return true;
            }
            case 15 -> { // 逆时沙漏 — Time-Dilation Freeze + Speed + Cooldown Reset
                int frozen = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(12.5), ent -> isHostile(p, ent))) {
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120 + durBonus, 3));
                    e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 140 + durBonus, 1));
                    e.addEffect(new MobEffectInstance(MobEffects.DIG_SLOWDOWN, 140 + durBonus, 2));
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (6.0 * sc), 0xe8d080);
                    frozen++;
                }
                p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, 160 + durBonus, 2));
                p.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, 160 + durBonus, 2));
                p.heal((float) (4.5 * sc));
                long cut = (long) Math.round(320L * sc);
                Firearms.resetCooldowns(p);
                Arcana.reduceAllCooldowns(l, p, cut);
                int relicsCut = reduceOtherRelicCooldowns(l, p, 15, cut);
                ArcanaVfx.runeCircle(l, pos, 4.5, 12, 0xe8d080);
                ArcanaVfx.shockRing(l, pos.add(0, 0.5, 0), 12.0, 0xbef2ff);
                l.playSound(null, p.blockPosition(), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1.0f, 1.45f);
                Campaign.msg(p, "⏳ 逆时沙漏凝滞时间领域：迟滞 " + frozen + " 名敌人，自身回血提速，技能"
                    + (relicsCut > 0 ? "及 " + relicsCut + " 件法宝" : "与其他法宝") + "冷却缩减 " + (cut / 20) + " 秒！");
                return true;
            }
            case 16 -> { // 焚天龙炎剑 — Molten Flame-Wave Arc
                p.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 320 + durBonus, 0));
                p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 160 + durBonus, 1));
                Vec3 end = eye.add(look.scale(11.0));
                ArcanaVfx.beam(l, eye, end, 0xff5a1f);
                ArcanaVfx.shockRing(l, pos.add(look.scale(4.0)).add(0, 0.6, 0), 6.5, 0xff8c2b);
                int hit = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(11.5), ent -> isHostile(p, ent))) {
                    Vec3 rel = e.position().subtract(pos);
                    if (rel.lengthSqr() > 4.0 && rel.normalize().dot(look) < 0.15) continue;
                    e.igniteForSeconds(6 + quality * 2);
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().source(DamageTypes.ON_FIRE, p), (float) (12.0 * sc), 0xff5a1f);
                    l.sendParticles(ParticleTypes.FLAME, e.getX(), e.getY() + 0.9, e.getZ(), 14, 0.4, 0.5, 0.4, 0.06);
                    hit++;
                }
                l.playSound(null, p.blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 1.0f, 0.85f);
                Campaign.msg(p, "🔥 焚天龙炎剑斩出烈焰龙浪，灼烧引爆 " + hit + " 名敌人！");
                return true;
            }
            case 17 -> { // 幽影追星弓 — 3 Homing Astral Spirit Arrows
                var foes = l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(24.0), ent -> isHostile(p, ent));
                foes.sort(Comparator.comparingDouble(e -> e.distanceToSqr(p)));
                int arrows = 3 + (quality >= 3 ? 1 : 0);
                int hit = 0;
                for (int i = 0; i < arrows && !foes.isEmpty(); i++) {
                    var target = foes.get(i % foes.size());
                    if (!target.isAlive()) continue;
                    ArcanaVfx.beam(l, eye, target.getBoundingBox().getCenter(), 0xc494ff);
                    ArcanaVfx.mysticHurt(l, p, target, l.damageSources().indirectMagic(p, p), (float) (9.5 * sc), 0xc494ff);
                    target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 160 + durBonus, 0));
                    hit++;
                }
                if (hit == 0) ArcanaVfx.beam(l, eye, eye.add(look.scale(18.0)), 0xc494ff);
                l.playSound(null, p.blockPosition(), SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1.0f, 1.35f);
                Campaign.msg(p, "🏹 幽影追星弓连发 " + arrows + " 道追踪星矢，命中 " + hit + " 次穿甲法伤！");
                return true;
            }
            case 18 -> { // 镇岳重力锤 — Gravity Field Slam & Root
                p.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 120 + durBonus, 1));
                ArcanaVfx.shockRing(l, pos.add(0, 0.3, 0), 9.5, 0xf0c25b);
                ArcanaVfx.runeCircle(l, pos, 5.5, 10, 0xc792ff);
                int hit = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(9.5), ent -> isHostile(p, ent))) {
                    if (e instanceof Player vp && vp.isBlocking()) vp.disableShield();
                    float abs = e.getAbsorptionAmount();
                    if (abs > 0f) e.setAbsorptionAmount(Math.max(0f, abs - (float) (6.0 * sc)));
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (13.0 * sc), 0xf0c25b);
                    e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120 + durBonus, 3));
                    e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 140 + durBonus, 1));
                    e.push(0, 0.55, 0);
                    hit++;
                }
                l.playSound(null, p.blockPosition(), SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.95f, 0.65f);
                Campaign.msg(p, "🔨 镇岳重力锤撼动大地，碎盾禁锢并震伤 " + hit + " 名敌人！");
                return true;
            }
            default -> { // 19 引魂星灯 — Drain Enemies to Heal & Shield Player + Allies
                int drained = 0;
                for (var e : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(13.0), ent -> isHostile(p, ent))) {
                    ArcanaVfx.beam(l, e.getBoundingBox().getCenter(), eye, 0x5effb8);
                    ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p), (float) (8.0 * sc), 0x5effb8);
                    e.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 120 + durBonus, 0));
                    drained++;
                }
                float healAmt = (float) ((4.0 + Math.min(5, drained) * 1.8) * sc);
                p.heal(healAmt);
                p.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 200 + durBonus, quality >= 2 ? 2 : 1));
                int allies = 0;
                for (var f : l.getEntitiesOfClass(Folk.class, p.getBoundingBox().inflate(15.0), fk -> p.getUUID().equals(fk.captain))) {
                    f.heal(healAmt);
                    f.addEffect(new MobEffectInstance(MobEffects.ABSORPTION, 180 + durBonus, 1));
                    allies++;
                }
                ArcanaVfx.runeCircle(l, pos, 3.2, 8, 0x62ffd0);
                l.playSound(null, p.blockPosition(), SoundEvents.SOUL_ESCAPE.value(), SoundSource.PLAYERS, 1.1f, 1.2f);
                Campaign.msg(p, "🏮 引魂星灯汲取 " + drained + " 名敌魂，治愈并护盾反哺自身与 " + allies + " 名友军！");
                return true;
            }
        }
    }

    /**
     * 2.8.0 Allows Relic-bearing NPCs (deck defenders, Astral mystics, aquatic fighters) to unleash
     * ranged Relic counter-strikes against sea monsters or hostile targets with authentic ArcanaVfx!
     */
    static boolean npcUseRangedRelic(ServerLevel l, Folk user, LivingEntity target) {
        if (l == null || user == null || target == null || !target.isAlive() || user.equippedRelic.isEmpty()) return false;
        if (!(user.equippedRelic.getItem() instanceof RelicItem relic)) return false;
        double distSq = user.distanceToSqr(target);
        if (distSq > 38.0 * 38.0) return false;
        int q = qualityOf(user.equippedRelic);
        double sc = QUALITY_SCALE[q];
        Vec3 from = user.getEyePosition();
        Vec3 to = target.getBoundingBox().getCenter();
        user.swing(InteractionHand.MAIN_HAND, true);

        int color;
        float dmg;
        SoundEvent sound;
        switch (relic.kind) {
            case 10 -> { // 惊雷镇海戟 — 天雷远程劈斩
                color = 0x7ae8ff; dmg = (float) (8.5 * sc); sound = SoundEvents.LIGHTNING_BOLT_THUNDER;
                target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 80, 0));
            }
            case 13, 4 -> { // 星陨贯日枪 / 星陨碎片 — 星光贯射+天降星陨
                color = 0xfff08a; dmg = (float) (9.5 * sc); sound = SoundEvents.TRIDENT_THUNDER.value();
                ArcanaVfx.beam(l, to.add(0, 12, 0), to, 0xffb84d);
                target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 160, 0));
            }
            case 14, 3 -> { // 怒涛海王叉 / 深渊号角 — 深海漩涡重压
                color = 0x38d0ff; dmg = (float) (8.5 * sc); sound = SoundEvents.TRIDENT_RIPTIDE_3.value();
                ArcanaVfx.vortex(l, target.position(), 3.6, 2.5, color, ParticleTypes.BUBBLE_POP);
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 90, 1));
            }
            case 16 -> { // 焚天龙炎剑 — 龙炎火浪
                color = 0xff6a24; dmg = (float) (9.0 * sc); sound = SoundEvents.BLAZE_SHOOT;
                target.igniteForSeconds(4 + q);
            }
            case 17 -> { // 幽影追星弓 — 追踪星灵箭齐射
                color = 0xc494ff; dmg = (float) (8.0 * sc); sound = SoundEvents.ARROW_SHOOT;
                ArcanaVfx.beam(l, from.add(0, 0.3, 0), to.add(0, 0.2, 0), 0xe0c4ff);
            }
            case 11 -> { // 血月噬魂刀 — 血弧汲魂
                color = 0xff2b55; dmg = (float) (8.0 * sc); sound = SoundEvents.PLAYER_ATTACK_SWEEP;
                target.addEffect(new MobEffectInstance(MobEffects.WITHER, 80, 0));
                user.heal((float) (2.5 * sc));
            }
            case 8 -> { // 霜风骨笛 — 极寒冰矛
                color = 0x99ecff; dmg = (float) (7.5 * sc); sound = SoundEvents.GLASS_BREAK;
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 2));
            }
            case 19 -> { // 引魂星灯 — 汲魂星束
                color = 0x5effb8; dmg = (float) (7.5 * sc); sound = SoundEvents.SOUL_ESCAPE.value();
                user.heal((float) (3.0 * sc));
            }
            default -> { // General astral relic bolt
                color = 0xb896ff; dmg = (float) (7.0 * sc); sound = SoundEvents.AMETHYST_BLOCK_CHIME;
            }
        }
        ArcanaVfx.beam(l, from, to, color);
        ArcanaVfx.shockRing(l, to, 3.0, color);
        ArcanaVfx.mysticHurt(l, user, target, l.damageSources().indirectMagic(user, user), dmg, color);
        l.playSound(null, user.blockPosition(), sound, SoundSource.NEUTRAL, 0.9f, 1.15f);
        return true;
    }

    static boolean isHostile(ServerPlayer p, LivingEntity e) {
        if (p == null || e == null) return false;
        if (p.level() instanceof ServerLevel sl) return ArcanaSkills.isEnemy(sl, p, e);
        return false;
    }

    private static String bearing(int dx, int dz) {
        double deg = Math.toDegrees(Math.atan2(dx, -dz));
        int idx = Math.floorMod((int) Math.round(deg / 45.0), 8);
        return new String[]{"正北", "东北", "正东", "东南", "正南", "西南", "正西", "西北"}[idx];
    }
}
