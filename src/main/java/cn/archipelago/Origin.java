package cn.archipelago;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import cn.archipelago.IslandLayout.HarborStyle;

/**
 * Mount & Blade-style 2-step opening Character Creation (Culture + Past Background).
 * Grants starting core attribute bonuses, silver, rations, signature weapons/armor/firearms/occult materials,
 * initial faction standing, optional veteran troops, and launches the onboarding main quest.
 */
final class Origin {
    record Culture(String name, HarborStyle style, String summary,
                   int lead, int sea, int mar, int com, int silver, int food, int standing) {}

    record Background(String name, String summary,
                      int lead, int sea, int mar, int com, int silver, int food, int rep, int honor) {}

    static final List<Culture> CULTURES = List.of(
        new Culture("大宁世家", HarborStyle.SAKURA,
            "统御+1 · 大宁好感+18 · 银+100 · 大宁雁翎刀 & 朱漆山文甲",
            1, 0, 0, 0, 100, 12, 18),
        new Culture("莱万特航海商邦", HarborStyle.SOUTHERN,
            "航海+1 经略+1 · 莱万特好感+18 · 银+220 · 瓦伦弯刀",
            0, 1, 0, 1, 220, 12, 18),
        new Culture("诺斯峡湾铁卫", HarborStyle.NORTHERN,
            "体魄+2 · 诺斯好感+18 · 口粮+24 · 诺斯破冰战斧 & 冰钢盔",
            0, 0, 2, 0, 80, 24, 18),
        new Culture("莱茵蒸汽学徒", HarborStyle.FOUNDRY,
            "体魄+1 经略+1 · 莱茵好感+18 · 燧发手铳 & 铅弹×18",
            0, 0, 1, 1, 120, 10, 18),
        new Culture("自由港流浪水手", HarborStyle.NEUTRAL,
            "航海+2 · 自由港好感+18 · 海军短弯刀 & 口粮+18 & 灵性微尘×2",
            0, 2, 0, 0, 140, 18, 18),
        new Culture("天驱观星学徒", HarborStyle.ASTRAL,
            "天驱好感+25 · 观星者一阶晋升配方 · 灵性微尘×3",
            0, 0, 0, 1, 90, 10, 25)
    );

    static final List<Background> BACKGROUNDS = List.of(
        new Background("破产商船船长",
            "航海+1 经略+1 · 银+380 · 口粮+30 · 名望+2",
            0, 1, 0, 1, 380, 30, 2, 0),
        new Background("退伍舰队军官",
            "统御+2 体魄+1 · T2老兵×2 · 铁剑盾 · 名望+4",
            2, 0, 1, 0, 140, 20, 4, 5),
        new Background("黑市走私枭雄",
            "航海+1 经略+1 · 银+260 · 手铳+铅弹×12 · 道德-10",
            0, 1, 0, 1, 260, 16, 2, -10),
        new Background("秘仪遗迹学者",
            "经略+1 · 灵性秘材+星辉爆弹×3 · 掌握本文化一阶晋升配方",
            0, 0, 0, 1, 160, 12, 3, 4),
        new Background("边海赏金剑客",
            "体魄+2 · 精钢细剑+铁胸甲 · 银+150 · 名望+5",
            0, 0, 2, 0, 150, 14, 5, 10)
    );

    static boolean chosen(CompoundTag hero) {
        return hero.getBoolean("originChosen");
    }

    static String summary(CompoundTag hero) {
        if (!chosen(hero)) return "尚未选择出身";
        int c = Math.clamp(hero.getInt("originCulture"), 0, CULTURES.size() - 1);
        int b = Math.clamp(hero.getInt("originBg"), 0, BACKGROUNDS.size() - 1);
        return CULTURES.get(c).name() + " · " + BACKGROUNDS.get(b).name();
    }

    /** Auto-opens the Mount & Blade origin selector once for real players entering the Archipelago world. */
    static void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        HarborMusic.clearPlayer(p.getUUID());
        var l = p.serverLevel();
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var hero = Campaign.get(l).hero(p.getUUID());
        if (!chosen(hero)) {
            openCultureStep(p);
        } else {
            StarterGuide.give(p, false);
            Arcana.applyAttributes(p, hero);
            FactionGear.tickEntityArmorPerks(p);
        }
    }

    /** Re-opens mandatory origin selector on respawn if a player died before finishing selection. */
    static void onPlayerRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        var l = p.serverLevel();
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (!chosen(Campaign.get(l).hero(p.getUUID()))) openCultureStep(p);
    }

    static void openCultureStep(ServerPlayer p) {
        var hero = Campaign.get(p.serverLevel()).hero(p.getUUID());
        if (chosen(hero)) {
            MainQuest.open(p);
            return;
        }
        var v = new Bulletin("⚓ 第一步：选择出身文化（1/2）", "必选 · 决定初始装备与势力好感");
        v.data().putBoolean("mandatory", true);
        for (int i = 0; i < CULTURES.size(); i++) {
            var c = CULTURES.get(i);
            v.add("★ " + c.name(), c.summary(), "origin culture " + i);
        }
        v.open(p);
    }

    static void openBackgroundStep(ServerPlayer p, int cultureIdx) {
        int ci = Math.clamp(cultureIdx, 0, CULTURES.size() - 1);
        var c = CULTURES.get(ci);
        var v = new Bulletin("⚓ 第二步：选择过往背景 · " + c.name() + "（2/2）", "必选 · 决定资金、物资与属性");
        v.data().putBoolean("mandatory", true);
        for (int i = 0; i < BACKGROUNDS.size(); i++) {
            var bg = BACKGROUNDS.get(i);
            v.add("✦ " + bg.name(), bg.summary(), "origin finish " + ci + " " + i);
        }
        v.add("← 返回重选出身文化", "", "origin open");
        v.open(p);
    }

    private static void addStat(CompoundTag hero, String key, int delta) {
        if (delta <= 0) return;
        int cur = hero.getInt("st_" + key);
        hero.putInt("st_" + key, Math.min(Arcana.MAX_STAT, cur + delta));
    }

    private static void give(ServerPlayer p, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (!p.addItem(stack)) p.drop(stack, false);
    }

    private static Item modItem(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, id));
    }

    static boolean apply(ServerPlayer p, int cultureIdx, int bgIdx) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (chosen(hero)) {
            Campaign.msg(p, "你已完成开局出身选择：" + summary(hero) + "。");
            return false;
        }
        int ci = Math.clamp(cultureIdx, 0, CULTURES.size() - 1);
        int bi = Math.clamp(bgIdx, 0, BACKGROUNDS.size() - 1);
        var c = CULTURES.get(ci);
        var bg = BACKGROUNDS.get(bi);

        hero.putBoolean("originChosen", true);
        StarterGuide.give(p, false);
        hero.putInt("originCulture", ci);
        hero.putInt("originBg", bi);

        // 1. Core 4 Attributes
        addStat(hero, "leadership", c.lead() + bg.lead());
        addStat(hero, "seamanship", c.sea() + bg.sea());
        addStat(hero, "martial", c.mar() + bg.mar());
        addStat(hero, "commerce", c.com() + bg.com());
        Arcana.applyAttributes(p, hero);

        // 2. Starting Silver, Rations, Rep, Honor & Faction Standing
        Campaign.inc(hero, "silver", c.silver() + bg.silver());
        Campaign.inc(hero, "food", c.food() + bg.food());
        Campaign.inc(hero, "rep", bg.rep());
        if (bg.honor() != 0) Campaign.addHonor(l, p.getUUID(), bg.honor());
        var realms = Realms.get(l);
        realms.adjustPlayerStanding(l, p.getUUID(), c.style(), c.standing());
        if (bi == 2) realms.adjustPlayerStanding(l, p.getUUID(), HarborStyle.CORSAIR, 20);

        // 3. Culture Signature Kit
        switch (ci) {
            case 0 -> { // 大宁世家
                give(p, new ItemStack(modItem("sakura_weapon")));
                give(p, new ItemStack(modItem("sakura_chestplate")));
            }
            case 1 -> { // 莱万特航海商邦
                give(p, new ItemStack(modItem("southern_weapon")));
                give(p, new ItemStack(Items.BREAD, 8));
            }
            case 2 -> { // 诺斯峡湾铁卫
                give(p, new ItemStack(modItem("northern_weapon")));
                give(p, new ItemStack(modItem("northern_helmet")));
            }
            case 3 -> { // 莱茵蒸汽学徒
                give(p, new ItemStack(Firearms.FLINTLOCK.get()));
                give(p, new ItemStack(Firearms.LEAD_SHOT.get(), 18));
            }
            case 4 -> { // 自由港流浪水手
                give(p, new ItemStack(Arsenal.NAVAL_CUTLASS.get()));
                give(p, new ItemStack(OccultItems.ESSENCE_SHARD.get(), 2));
            }
            case 5 -> { // 天驱观星学徒（2.1.0：掌握观星者一阶晋升配方，不再开局直接觉醒）
                Arcana.learnFormula(l, p, Arcana.STAR_DIVINATION, 1);
                give(p, new ItemStack(OccultItems.ESSENCE_SHARD.get(), 3));
                give(p, new ItemStack(OccultItems.PHANTOM_INCENSE.get(), 1));
                give(p, new ItemStack(OccultItems.TIDE_DRAUGHT.get(), 2));
            }
        }

        // 4. Background Signature Kit / Veteran Troops / Early Awakening
        switch (bi) {
            case 0 -> { // 破产商船船长
                give(p, new ItemStack(Items.SPYGLASS));
                give(p, new ItemStack(Items.OAK_LOG, 6));
            }
            case 1 -> { // 退伍舰队军官
                give(p, new ItemStack(Items.IRON_SWORD));
                give(p, new ItemStack(Items.SHIELD));
                for (int k = 0; k < 2; k++) {
                    long uid = l.random.nextLong() & Long.MAX_VALUE;
                    var u = Troops.create(c.style(), 2, -1, uid);
                    u.putString("origin", "昔日旧部");
                    u.putInt("loyalty", 92);
                    Campaign.roster(hero).add(u);
                }
            }
            case 2 -> { // 黑市走私枭雄
                give(p, new ItemStack(Firearms.FLINTLOCK.get()));
                give(p, new ItemStack(Firearms.LEAD_SHOT.get(), 12));
            }
            case 3 -> { // 秘仪遗迹学者（2.1.0：掌握本文化一阶晋升配方与多类秘材，不再开局直接觉醒）
                give(p, new ItemStack(OccultItems.ESSENCE_SHARD.get(), 3));
                give(p, new ItemStack(OccultItems.ANCIENT_IRON_CORE.get(), 1));
                give(p, new ItemStack(OccultItems.MIST_RESIDUE.get(), 1));
                give(p, new ItemStack(OccultItems.EARTH_CRYSTAL.get(), 1));
                give(p, new ItemStack(OccultItems.STAR_BOMB.get(), 3));
                int natPath = Arcana.pathForStyle(c.style());
                int formulaPath = Arcana.isOrthodox(natPath) ? natPath : Arcana.STAR_DIVINATION;
                Arcana.learnFormula(l, p, formulaPath, 1);
            }
            case 4 -> { // 边海赏金剑客
                give(p, new ItemStack(Arsenal.STEEL_RAPIER.get()));
                give(p, new ItemStack(Items.IRON_CHESTPLATE));
            }
        }

        // Record baseline core stat sum so MainQuest Ch.2 can detect player leveling any core stat
        int statSum = 0;
        for (String k : Arcana.STAT_KEYS) statSum += Arcana.stat(hero, k);
        hero.putInt("mq_baseStatSum", statSum);
        hero.putInt("mq_stage", 0);
        camp.setDirty();

        l.playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.85f, 1.1f);
        Campaign.msg(p, "⚓ 起航身份已定：【" + c.name() + " · " + bg.name() + "】！初始资金、物资、装备与属性加成已发放！");
        Campaign.msg(p, "📖 已开启新手导引与主线《失落古海图》——完成 6 章即可获赠独有中型快船【北辰号】！");
        MainQuest.open(p);
        return true;
    }

    static int route(ServerPlayer p, String[] a) {
        String verb = a.length > 1 ? a[1] : "open";
        switch (verb) {
            case "open" -> { openCultureStep(p); return 1; }
            case "culture" -> {
                if (a.length < 3) return 0;
                openBackgroundStep(p, Integer.parseInt(a[2]));
                return 1;
            }
            case "finish" -> {
                if (a.length < 4) return 0;
                return apply(p, Integer.parseInt(a[2]), Integer.parseInt(a[3])) ? 1 : 0;
            }
            default -> { return 0; }
        }
    }
}
