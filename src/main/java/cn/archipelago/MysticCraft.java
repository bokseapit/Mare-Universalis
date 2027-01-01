package cn.archipelago;

import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.registries.DeferredItem;

/**
 * 2.7.0 Exclusive Mystical Workbenches:
 * 1) Occult Altar (秘仪炼制台): ONLY awakened Mystics (or Creative) may craft occult combat consumables.
 * 2) Astral Forge (天驱星锻炉): ONLY Astral Order Artifice/Alchemist Path (炼金术士途径) Mystics (or Creative) may forge the 20 Relics.
 */
final class MysticCraft {
    record Ing(Item item, int count, String label) {}
    record AltarRecipe(DeferredItem<Item> out, int outCount, int spiritCost, String desc, List<Ing> ingredients) {}
    record ForgeRecipe(DeferredItem<Item> out, int silverCost, int spiritCost, String desc, List<Ing> ingredients) {}

    private static List<AltarRecipe> altarRecipes() {
        return List.of(
            new AltarRecipe(OccultItems.CALMING_ELIXIR, 2, 10, "清除失控与过载 · 稳定灵能", List.of(
                new Ing(OccultItems.ESSENCE_SHARD.get(), 2, "灵性微尘"),
                new Ing(OccultItems.ABYSSAL_SALT.get(), 1, "深海晶盐"),
                new Ing(Items.AMETHYST_SHARD, 1, "紫水晶碎片"))),
            new AltarRecipe(OccultItems.STAR_BOMB, 2, 14, "投掷星爆范围法伤并显形", List.of(
                new Ing(OccultItems.SOUL_EMBER.get(), 1, "噬魂余烬"),
                new Ing(OccultItems.ASTRAL_SAND.get(), 1, "星界砂砾"),
                new Ing(Items.GUNPOWDER, 2, "火药"))),
            new AltarRecipe(OccultItems.MIST_SCROLL, 2, 12, "释放致盲迷雾并短时隐身疾走", List.of(
                new Ing(OccultItems.MIST_RESIDUE.get(), 1, "幽雾残屑"),
                new Ing(OccultItems.PHANTOM_INCENSE.get(), 1, "幽冥灵香"),
                new Ing(Items.PAPER, 1, "纸"))),
            new AltarRecipe(OccultItems.MITHRIL_OIL, 2, 14, "涂抹兵刃大幅强化法术伤害与攻速", List.of(
                new Ing(OccultItems.MITHRIL_DUST.get(), 1, "秘银粉尘"),
                new Ing(OccultItems.ANCIENT_IRON_CORE.get(), 1, "古铁灵核"),
                new Ing(OccultItems.SUN_GOLD_DUST.get(), 1, "烈阳金砂"))),
            new AltarRecipe(OccultItems.TIDE_DRAUGHT, 2, 12, "瞬回生命并净化剧毒凋零烈火", List.of(
                new Ing(OccultItems.TIDAL_CORAL_CORE.get(), 1, "潮汐珊瑚髓"),
                new Ing(OccultItems.ABYSSAL_SALT.get(), 1, "深海晶盐"),
                new Ing(OccultItems.ESSENCE_SHARD.get(), 1, "灵性微尘"))),
            new AltarRecipe(OccultItems.AEGIS_TALISMAN, 2, 14, "瞬间生成抗性与高额吸收护盾", List.of(
                new Ing(OccultItems.EARTH_CRYSTAL.get(), 1, "地脉晶石"),
                new Ing(OccultItems.FROST_RUNE_STONE.get(), 1, "霜纹符石"),
                new Ing(Items.AMETHYST_SHARD, 1, "紫水晶碎片"))),
            new AltarRecipe(OccultItems.SPIRIT_NEEDLE, 2, 16, "瞬时补满灵能并缩减技能冷却", List.of(
                new Ing(OccultItems.VOID_QUARTZ.get(), 1, "虚空晶簇"),
                new Ing(OccultItems.THUNDER_AMBER.get(), 1, "雷纹琥珀"),
                new Ing(Items.AMETHYST_SHARD, 1, "紫水晶碎片")))
        );
    }

    private static List<ForgeRecipe> forgeRecipes() {
        return List.of(
            f(Relics.WIND_PEARL, 260, 22, "顺风鼓帆+疾风击退", OccultItems.ABYSSAL_SALT.get(), "深海晶盐", OccultItems.ESSENCE_SHARD.get(), "灵性微尘", OccultItems.ABYSS_PEARL.get(), "深渊灵珠"),
            f(Relics.SEA_COMPASS, 240, 20, "480格探宝显形", OccultItems.ASTRAL_SAND.get(), "星界砂砾", OccultItems.PHANTOM_INCENSE.get(), "幽冥灵香", OccultItems.EARTH_CRYSTAL.get(), "地脉晶石"),
            f(Relics.STEAM_WATCH, 320, 24, "清空火器/非凡冷却", OccultItems.ETHER_STEAM_CORE.get(), "以太蒸汽核", OccultItems.ANCIENT_IRON_CORE.get(), "古铁灵核", OccultItems.STAR_MARROW.get(), "星辉髓晶"),
            f(Relics.ABYSS_CONCH, 320, 24, "12格深海震荡波", OccultItems.TIDAL_CORAL_CORE.get(), "潮汐珊瑚髓", OccultItems.ABYSSAL_SALT.get(), "深海晶盐", OccultItems.ABYSS_PEARL.get(), "深渊灵珠"),
            f(Relics.STAR_SHARD, 300, 22, "显形+天降星矢", OccultItems.ASTRAL_SAND.get(), "星界砂砾", OccultItems.VOID_QUARTZ.get(), "虚空晶簇", OccultItems.STAR_MARROW.get(), "星辉髓晶"),
            f(Relics.CORSAIR_CHARM, 280, 22, "幽雾隐身伏击", OccultItems.MIST_RESIDUE.get(), "幽雾残屑", OccultItems.SOUL_EMBER.get(), "噬魂余烬", OccultItems.PHANTOM_INCENSE.get(), "幽冥灵香"),
            f(Relics.LION_HORN, 340, 25, "全军力量抗性护盾", OccultItems.SUN_GOLD_DUST.get(), "烈阳金砂", OccultItems.DRAGON_MARROW.get(), "真龙骨髓", OccultItems.ANCIENT_IRON_CORE.get(), "古铁灵核"),
            f(Relics.TIDE_BEAD, 280, 20, "长效水肺+净毒回血", OccultItems.TIDAL_CORAL_CORE.get(), "潮汐珊瑚髓", OccultItems.ABYSS_PEARL.get(), "深渊灵珠", OccultItems.ABYSSAL_SALT.get(), "深海晶盐"),
            f(Relics.FROST_FLUTE, 320, 24, "极寒冰爆+冰盾", OccultItems.FROST_RUNE_STONE.get(), "霜纹符石", OccultItems.MIST_RESIDUE.get(), "幽雾残屑", OccultItems.ABYSS_PEARL.get(), "深渊灵珠"),
            f(Relics.MIRAGE_MIRROR, 320, 24, "全净化+幻光致盲", OccultItems.PHANTOM_INCENSE.get(), "幽冥灵香", OccultItems.ASTRAL_SAND.get(), "星界砂砾", OccultItems.VOID_QUARTZ.get(), "虚空晶簇"),
            f(Relics.THUNDER_HALBERD, 460, 30, "连锁天雷战戟", OccultItems.THUNDER_AMBER.get(), "雷纹琥珀", OccultItems.DRAGON_MARROW.get(), "真龙骨髓", OccultItems.ANCIENT_IRON_CORE.get(), "古铁灵核"),
            f(Relics.BLOODMOON_SABRE, 440, 28, "血月吸血斩刀", OccultItems.SOUL_EMBER.get(), "噬魂余烬", OccultItems.DRAGON_MARROW.get(), "真龙骨髓", OccultItems.MIST_RESIDUE.get(), "幽雾残屑"),
            f(Relics.VOID_AEGIS, 420, 28, "虚空反震星盾", OccultItems.VOID_QUARTZ.get(), "虚空晶簇", OccultItems.EARTH_CRYSTAL.get(), "地脉晶石", OccultItems.STAR_MARROW.get(), "星辉髓晶"),
            f(Relics.STARFALL_LANCE, 480, 32, "18格贯日星陨枪", OccultItems.STAR_MARROW.get(), "星辉髓晶", OccultItems.ASTRAL_SAND.get(), "星界砂砾", OccultItems.VOID_QUARTZ.get(), "虚空晶簇"),
            f(Relics.TIDAL_TRIDENT, 460, 30, "怒涛漩涡海王叉", OccultItems.TIDAL_CORAL_CORE.get(), "潮汐珊瑚髓", OccultItems.ABYSS_PEARL.get(), "深渊灵珠", OccultItems.DRAGON_MARROW.get(), "真龙骨髓"),
            f(Relics.CHRONOS_GLASS, 520, 34, "逆时凝滞沙漏", OccultItems.VOID_QUARTZ.get(), "虚空晶簇", OccultItems.STAR_MARROW.get(), "星辉髓晶", OccultItems.ASTRAL_SAND.get(), "星界砂砾"),
            f(Relics.DRAGONFLAME_BLADE, 480, 30, "焚天龙炎大剑", OccultItems.DRAGON_MARROW.get(), "真龙骨髓", OccultItems.SUN_GOLD_DUST.get(), "烈阳金砂", OccultItems.SOUL_EMBER.get(), "噬魂余烬"),
            f(Relics.PHANTOM_BOW, 440, 28, "三矢追踪星灵弓", OccultItems.ASTRAL_SAND.get(), "星界砂砾", OccultItems.PHANTOM_INCENSE.get(), "幽冥灵香", OccultItems.STAR_MARROW.get(), "星辉髓晶"),
            f(Relics.GRAVITY_HAMMER, 480, 32, "镇岳重压战锤", OccultItems.EARTH_CRYSTAL.get(), "地脉晶石", OccultItems.ETHER_STEAM_CORE.get(), "以太蒸汽核", OccultItems.DRAGON_MARROW.get(), "真龙骨髓"),
            f(Relics.SOUL_LANTERN, 440, 28, "引魂汲血群体星灯", OccultItems.SOUL_EMBER.get(), "噬魂余烬", OccultItems.VOID_QUARTZ.get(), "虚空晶簇", OccultItems.ABYSS_PEARL.get(), "深渊灵珠"),
            new ForgeRecipe(OccultItems.ASTRAL_REPAIR_CRYSTAL, 120, 24, "高稀有法宝修补晶（修补50%灵性耐久）", List.of(
                new Ing(OccultItems.MITHRIL_DUST.get(), 2, "秘银粉尘"),
                new Ing(OccultItems.VOID_QUARTZ.get(), 1, "虚空晶簇"),
                new Ing(OccultItems.STAR_MARROW.get(), 1, "星辉髓晶")))
        );
    }

    private static ForgeRecipe f(DeferredItem<Item> out, int silver, int spirit, String desc,
                                 Item m1, String n1, Item m2, String n2, Item core, String nc) {
        return new ForgeRecipe(out, silver, spirit, desc, List.of(
            new Ing(OccultItems.MITHRIL_DUST.get(), 2, "秘银粉尘"),
            new Ing(Items.AMETHYST_SHARD, 2, "紫水晶碎片"),
            new Ing(m1, 2, n1),
            new Ing(m2, 1, n2),
            new Ing(core, 1, nc)
        ));
    }

    static boolean canUseAltar(ServerLevel l, ServerPlayer p) {
        return p != null && (p.isCreative() || Arcana.activePath(l, p.getUUID()) >= 0);
    }

    static boolean canUseForge(ServerLevel l, ServerPlayer p) {
        return p != null && (p.isCreative() || Arcana.activePath(l, p.getUUID()) == Arcana.MITHRIL_ARTIFICE);
    }

    static void openAltar(ServerPlayer p) {
        var l = p.serverLevel();
        if (!canUseAltar(l, p)) {
            Campaign.msg(p, "✦ 唯有踏上非凡途径的非凡者方可催动「秘仪炼制台」炼制神秘学消耗品！（按 H 查看非凡途径）");
            return;
        }
        var h = Arcana.hero(l, p.getUUID());
        var recipes = altarRecipes();
        var v = new Bulletin("⚗ 秘仪炼制台 · 神秘学消耗品专属工作台",
            "灵能 " + Arcana.spirit(h) + "/" + Arcana.maxSpirit(h) + " · 仅非凡者可炼制（已移除凡人工作台合成）");
        for (int i = 0; i < recipes.size(); i++) {
            var r = recipes.get(i);
            boolean enough = p.isCreative() || hasAll(p, r.ingredients());
            v.addRow(r.out().get().getDescription().getString() + " ×" + r.outCount(),
                r.desc() + " · 配方：" + formatIngredients(p, r.ingredients()) + " · 耗灵 " + r.spiritCost(),
                "mcraft altar " + i, enough ? 0xff70e2cc : 0xff6e7b85, -1, enough ? "炼制" : "缺料", false);
        }
        v.open(p);
    }

    static void openForge(ServerPlayer p) {
        var l = p.serverLevel();
        if (!canUseForge(l, p)) {
            Campaign.msg(p, "✦ 唯有天驱隐修会「炼金术士途径」非凡者方可驾驭「天驱星锻炉」锻造非凡法宝！");
            return;
        }
        var h = Arcana.hero(l, p.getUUID());
        int rank = p.isCreative() ? 3 : Math.max(1, Arcana.tier(l, p.getUUID(), Arcana.MITHRIL_ARTIFICE));
        String qHint = rank >= 3 ? "高阶星锻：保底精良，高概率出稀世/圣遗！"
            : rank == 2 ? "中阶星锻：大概率精良/稀世" : "初阶星锻：凡品/精良（晋升炼金术士可大幅提高品质）";
        var recipes = forgeRecipes();
        var v = new Bulletin("⚒ 天驱星锻炉 · 炼金术士法宝专属锻台",
            "银币 " + h.getInt("silver") + " · 灵能 " + Arcana.spirit(h) + "/" + Arcana.maxSpirit(h) + " · " + qHint);
        for (int i = 0; i < recipes.size(); i++) {
            var r = recipes.get(i);
            boolean enough = p.isCreative() || (hasAll(p, r.ingredients()) && h.getInt("silver") >= r.silverCost());
            v.addRow("✦ 锻造 · " + r.out().get().getDescription().getString(),
                r.desc() + " · " + r.silverCost() + "银 · " + formatIngredients(p, r.ingredients()),
                "mcraft forge " + i, enough ? 0xfff5ca7b : 0xff6e7b85, -1, enough ? "星锻" : "缺料", false);
        }
        v.open(p);
    }

    static boolean craftAltar(ServerLevel l, ServerPlayer p, int idx) {
        if (!canUseAltar(l, p)) {
            Campaign.msg(p, "✦ 仅非凡者可使用秘仪炼制台。");
            return false;
        }
        var recipes = altarRecipes();
        if (idx < 0 || idx >= recipes.size()) return false;
        var r = recipes.get(idx);
        if (!p.isCreative()) {
            if (!hasAll(p, r.ingredients())) {
                Campaign.msg(p, "秘仪材料不足：" + formatIngredients(p, r.ingredients()));
                return false;
            }
            if (!Arcana.consumeSpirit(l, p, r.spiritCost())) return false;
            for (var ing : r.ingredients()) Campaign.take(p, ing.item(), ing.count());
        }
        ItemStack out = new ItemStack(r.out().get(), r.outCount());
        if (!p.getInventory().add(out)) p.drop(out, false);
        ArcanaVfx.runeCircle(l, p.position(), 1.8, 8, 0xb88dff);
        l.playSound(null, p.blockPosition(), SoundEvents.BREWING_STAND_BREW, SoundSource.BLOCKS, 1.0f, 1.2f);
        Campaign.msg(p, "⚗ 秘仪炼成：「" + out.getHoverName().getString() + "」×" + r.outCount() + "！");
        return true;
    }

    static boolean craftForge(ServerLevel l, ServerPlayer p, int idx) {
        if (!canUseForge(l, p)) {
            Campaign.msg(p, "✦ 仅天驱「炼金术士途径」非凡者可在天驱星锻炉锻造法宝。");
            return false;
        }
        var recipes = forgeRecipes();
        if (idx < 0 || idx >= recipes.size()) return false;
        var r = recipes.get(idx);
        var camp = Campaign.get(l);
        var h = camp.hero(p.getUUID());
        if (!p.isCreative()) {
            if (!hasAll(p, r.ingredients())) {
                Campaign.msg(p, "锻造灵材不足：" + formatIngredients(p, r.ingredients()));
                return false;
            }
            if (h.getInt("silver") < r.silverCost()) {
                Campaign.msg(p, "银币不足：星锻需 " + r.silverCost() + " 银。");
                return false;
            }
            if (!Arcana.consumeSpirit(l, p, r.spiritCost())) return false;
            Campaign.pay(p, h, r.silverCost());
            for (var ing : r.ingredients()) Campaign.take(p, ing.item(), ing.count());
            camp.setDirty();
        }
        ItemStack crafted;
        if (r.out().get() instanceof Relics.RelicItem) {
            int rank = p.isCreative() ? 3 : Math.max(1, Arcana.tier(l, p.getUUID(), Arcana.MITHRIL_ARTIFICE));
            int roll = l.random.nextInt(100);
            int quality = switch (rank) {
                case 3 -> roll < 22 ? 3 : roll < 70 ? 2 : 1;
                case 2 -> roll < 25 ? 2 : roll < 80 ? 1 : 0;
                default -> roll < 35 ? 1 : 0;
            };
            crafted = Relics.withQuality(r.out().get(), quality);
        } else {
            crafted = new ItemStack(r.out().get(), 1);
        }
        if (!p.getInventory().add(crafted)) p.drop(crafted, false);
        ArcanaVfx.shockRing(l, p.position().add(0, 0.8, 0), 4.5, 0xffd27a);
        ArcanaVfx.runeCircle(l, p.position(), 2.2, 10, 0xbab0ff);
        l.playSound(null, p.blockPosition(), SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 1.0f, 1.15f);
        l.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1.0f, 1.35f);
        Campaign.msg(p, "⚒ 星锻礼成！你亲手炼出 " + crafted.getHoverName().getString() + "！");
        return true;
    }

    private static boolean hasAll(ServerPlayer p, List<Ing> list) {
        for (var ing : list) {
            if (p.getInventory().countItem(ing.item()) < ing.count()) return false;
        }
        return true;
    }

    private static String formatIngredients(ServerPlayer p, List<Ing> list) {
        var sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            var ing = list.get(i);
            if (i > 0) sb.append(" + ");
            int own = p.getInventory().countItem(ing.item());
            sb.append(ing.label()).append(own).append("/").append(ing.count());
        }
        return sb.toString();
    }

    static boolean hasNearbyBench(ServerLevel l, ServerPlayer p, net.minecraft.world.level.block.Block bench, int radius) {
        var center = p.blockPosition();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    var pos = center.offset(dx, dy, dz);
                    if (l.hasChunkAt(pos) && l.getBlockState(pos).is(bench)) return true;
                }
            }
        }
        return false;
    }

    static int route(ServerPlayer p, String[] a) {
        if (a.length < 3) return 0;
        var l = p.serverLevel();
        if (RealEstate.isJailed(l, p.getUUID())) {
            Campaign.msg(p, "⚖ 服刑期间无法催动秘仪炼制或星锻。");
            return 0;
        }
        int idx;
        try {
            idx = Integer.parseInt(a[2]);
        } catch (NumberFormatException ex) {
            return 0;
        }
        if (a[1].equals("altar")) {
            if (!p.isCreative() && !hasNearbyBench(l, p, Rig.OCCULT_ALTAR.get(), 8)) {
                Campaign.msg(p, "✦ 请靠近「秘仪炼制台」后再进行神秘学炼制！");
                return 0;
            }
            boolean ok = craftAltar(l, p, idx);
            openAltar(p);
            return ok ? 1 : 0;
        }
        if (a[1].equals("forge")) {
            if (!p.isCreative() && !hasNearbyBench(l, p, Rig.ASTRAL_FORGE.get(), 8)) {
                Campaign.msg(p, "✦ 请靠近「天驱星锻炉」后再锻造非凡法宝！");
                return 0;
            }
            boolean ok = craftForge(l, p, idx);
            openForge(p);
            return ok ? 1 : 0;
        }
        return 0;
    }
}
