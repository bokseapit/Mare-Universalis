package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Onboarding Tutorial & Two-Act Weak Main Quest:
 * - Act I (Stages 0..5 -> 6): 《失落的星海图》 — Trade/Warband -> Ship/Officers -> Arcana/Wanderers ->
 *   Combat -> Real Estate/Colony -> Free launch of unique legendary clipper 「定海飞剪号」 (Type 46).
 * - Act II (Stages 6..8 -> 9): 《渊潮终末》 — Shadow Antagonist Faction 「渊潮教团」 (Abyssal Tide Cult)
 *   investigation, Sanctum purification, and Grand Summoned Boss 「深渊潮主 · 渊海古神化身」.
 */
final class MainQuest {
    static final int FINAL_CHAPTER = 5;
    static final int COMPLETED_STAGE = 6;   // Act I complete (Starcrest launched)
    static final int ACT2_COMPLETE = 9;     // Full Act I + Act II complete (Abyssal Boss slain)

    private record Chapter(String title, String story, String objective, String howTo, String rewardText) {}

    private static final List<Chapter> CHAPTERS = List.of(
        new Chapter(
            "序章 · 港市采买与招兵",
            "你在旧海箱底发现半张古船匠留下的「北辰号」残图，先在港市置办补给或招揽人手站稳脚跟。",
            "目标：在港市商贩/银行证交所完成 1 笔买卖，或招募 1 名士兵/随从（任选其一）",
            "操作导引：右键港口摊贩/商铺采购补给（如线、口粮、武器），按 M 或去联合银行做现货/股票交易，或在酒馆/募兵官处招人",
            "+160银 · 口粮+24 · 名望+2"
        ),
        new Chapter(
            "第一章 · 船坞领图",
            "船匠为你备好了一份入门船图，先去海上船坞熟悉船型、船员编制与造船用料。",
            "目标：取得任意 1 份舰船图纸（打开船坞界面即可免费领取入门图纸）",
            "操作导引：按 V 切至舰队页 → 点击「海上船坞造船」即可免费领入门图纸，无需立刻建造；也可在商贩处购置图纸",
            "+220银 · 名望+3 · 铁锭×4 & 原木×8"
        ),
        new Chapter(
            "第二章 · 素养与非凡初识",
            "残图背面浮现出秘仪星纹，唯有锤炼自身素养或接触非凡界，方能破译深海航路。",
            "目标：达成两项：①按 H 提升任意 1 项四维（或研读晋升配方/启灵）；②结交 1 名游历非凡者（或施放 1 次非凡技能）",
            "操作导引：击败地牢/野外怪物获经验后按 H 升四维（统御决定舰队上限）；在港口寻访游历非凡者交谈赠礼（生存启灵需先获一阶秘方）",
            "+240银 · 灵性微尘×3 · 潮汐愈合剂×2 · 名望+4"
        ),
        new Chapter(
            "第三章 · 地牢与海战试锋",
            "下半张海图散落在地下遗迹与海盗出没的航道中，迎战怪物或敌舰夺回线索！",
            "目标：击杀 2 只地牢/海陆怪物，或赢得 1 次海战（炮击沉舰 / 接舷肃清）",
            "操作导引：深入城邦地下矿洞/遗迹（地牢）或野外试炼讨伐怪物；或驾船出海炮击敌舰、靠帮后掌舵按 Y 搭板接舷，清空敌舰守军后打捞",
            "+320银 · 星辉爆弹×3 · 破甲秘银油×2 · 名望+5"
        ),
        new Chapter(
            "第四章 · 置业立身",
            "完整图纸已然拼齐！要启用老船匠的秘藏船坞，需在群岛拥有据点或足够声望。",
            "目标：三选一：在港市购置 1 处房产/商铺，或在边缘无人岛建城自立，或达成名望 ≥ 25",
            "操作导引：按 J 打开「地产与自立领地」买房开铺，或按 G 寻边缘无人岛购地建城；完成悬赏、比武或清剿地牢也可积攒名望",
            "+400银 · 深渊珍珠×1 · 名望+6 · ★解锁「北辰号」专属图纸！"
        ),
        new Chapter(
            "终章 · 快船下水（免费领取「北辰号」）",
            "老船坞已经准备就绪！双桅中型快船「北辰号」正等待她的舰长！",
            "目标：舰队编制未满时，前往开阔深水区或港口码头附近点击下方按钮免费下水",
            "特性：35×11 经典双层快船 · 双桅帆装 · 14 门舰炮 · 航速+22% · 转向+28% · 装填-12% · 耐久+30%（可在舰队面板改名）",
            "★ 独有中型快船「北辰号」免费下水 + 500银 + 名望+12！"
        ),
        // ---- Act II: Shadow Antagonist Faction 「渊潮教团」 ----
        new Chapter(
            "暗线第七章 · 外海邪坛",
            "「北辰号」的航海日志夹层记载着隐秘邪教「渊潮教团」正在外海暗礁建立密坛，企图唤起深海古怪。",
            "目标：前往任意 1 处外海「渊潮密坛」探查，或击杀任意 1 名渊潮教团成员",
            "操作导引：按 G 打开海图查看紫色菱形【渊潮密坛】坐标，或点上方「渊潮教团暗线」查看精确方位",
            "+350银 · 灵性微尘×4 · 名望+6"
        ),
        new Chapter(
            "暗线第八章 · 破坛斩祭",
            "教团祭坛不断向深海灌注仪式魔力，必须斩杀密坛大祭司以截断邪仪！",
            "目标：净化任意 1 处渊潮密坛（斩杀「渊潮大祭司」），或累计击杀 3 名渊潮教团成员",
            "操作导引：驶抵紫色密坛礁石，击溃黑袍教徒与大祭司即可净化密坛、压低仪式进度并获取深渊珍珠",
            "+480银 · 星辉爆弹×4 · 深渊珍珠×2 · 名望+10"
        ),
        new Chapter(
            "暗线终幕 · 镇压深渊潮主",
            "渊潮教团的终末禁仪已无法阻止——唯有直面并斩杀古神化身「深渊潮主」，方能彻底平息这场深海浩劫！",
            "目标：击杀终局召唤 Boss「深渊潮主 · 渊海古神化身」",
            "操作导引：可待仪式达 100%，或随时驶入开阔深水点击下方「⚔ 主动召唤深渊潮主」主动破封决战！",
            "🏆「镇渊海主」荣耀 + 600银 + 名望+15（另含斩杀赏银1200/名望+25/灵力上限+30）！"
        )
    );

    static int stage(CompoundTag hero) {
        return Math.clamp(hero.getInt("mq_stage"), 0, ACT2_COMPLETE);
    }

    /** True once Act I (Starcrest Wavebreaker) is finished — keeps all Act I checks compatible. */
    static boolean completed(CompoundTag hero) {
        return stage(hero) >= COMPLETED_STAGE;
    }

    static boolean act2Completed(CompoundTag hero) {
        return stage(hero) >= ACT2_COMPLETE;
    }

    static String currentTitle(CompoundTag hero) {
        int s = stage(hero);
        return s >= ACT2_COMPLETE ? "已通关全部主线（传奇镇渊海主）" : CHAPTERS.get(s).title();
    }

    // ---- Automatic Gameplay Progress Hooks ----

    static void onTrade(ServerLevel l, UUID uid) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        if (!h.getBoolean("mq_traded")) {
            h.putBoolean("mq_traded", true);
            camp.setDirty();
            notifyIfReady(l, uid, h);
        }
    }

    static void onHire(ServerLevel l, UUID uid) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        if (!h.getBoolean("mq_hired")) {
            h.putBoolean("mq_hired", true);
            camp.setDirty();
            notifyIfReady(l, uid, h);
        }
    }

    static void onArcanaAction(ServerLevel l, UUID uid, boolean casted) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        h.putBoolean("mq_arcana_prog", true);
        if (casted) h.putBoolean("mq_cast", true);
        camp.setDirty();
        notifyIfReady(l, uid, h);
    }

    static void onMysticInteract(ServerLevel l, UUID uid) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        if (!h.getBoolean("mq_mystic_step")) {
            h.putBoolean("mq_mystic_step", true);
            camp.setDirty();
            notifyIfReady(l, uid, h);
        }
    }

    static void onMonsterKill(ServerLevel l, UUID uid) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        h.putInt("mq_kills", h.getInt("mq_kills") + 1);
        camp.setDirty();
        notifyIfReady(l, uid, h);
    }

    static void onNavalVictory(ServerLevel l, UUID uid) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        if (!h.getBoolean("mq_naval_win")) {
            h.putBoolean("mq_naval_win", true);
            camp.setDirty();
            notifyIfReady(l, uid, h);
        }
    }

    static void onCultDiscover(ServerLevel l, UUID uid, AbyssalCult.Sanctum s) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        if (!h.getBoolean("mq_cult_seen")) {
            h.putBoolean("mq_cult_seen", true);
            camp.setDirty();
            var p = l.getServer().getPlayerList().getPlayer(uid);
            if (p != null) {
                Campaign.msg(p, "🦑 你发现了渊潮教团的隐秘祭坛【" + s.name() + "】！黑袍教徒正在此举行深渊召唤仪式！");
            }
            notifyIfReady(l, uid, h);
        }
    }

    static void onCultProgress(ServerLevel l, UUID uid) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        h.putBoolean("mq_cult_seen", true);
        camp.setDirty();
        notifyIfReady(l, uid, h);
    }

    static void onBossDefeated(ServerLevel l, UUID uid) {
        var camp = Campaign.get(l);
        var h = camp.hero(uid);
        h.putBoolean("mq_boss_slain", true);
        camp.setDirty();
        notifyIfReady(l, uid, h);
    }

    static void visitShipyard(ServerPlayer p) {
        var l = p.serverLevel();
        var d = Campaign.get(l);
        var h = d.hero(p.getUUID());
        if (ShipBlueprints.unlockedTypes(h).length == 0) {
            ShipBlueprints.giveStarter(h);
            d.setDirty();
            Campaign.msg(p, "已取得第一份舰船图纸，可随时在船坞查看。");
        }
        notifyIfReady(l, p.getUUID(), h);
    }

    private static void notifyIfReady(ServerLevel l, UUID uid, CompoundTag h) {
        int s = stage(h);
        if (s == FINAL_CHAPTER || s >= ACT2_COMPLETE) return;
        if (h.getInt("mq_notified") > s) return;
        if (isChapterReady(l, uid, h, s)) {
            h.putInt("mq_notified", s + 1);
            Campaign.get(l).setDirty();
            var p = l.getServer().getPlayerList().getPlayer(uid);
            if (p != null) {
                Campaign.msg(p, "✨ 主线章节【" + CHAPTERS.get(s).title() + "】已达成目标！按 U 打开主线面板领取阶段奖励！");
            }
        }
    }

    static boolean isChapterReady(ServerLevel l, UUID uid, CompoundTag h, int st) {
        return switch (st) {
            case 0 -> h.getBoolean("mq_traded") || h.getBoolean("mq_hired") || Campaign.roster(h).size() >= 3;
            case 1 -> ShipBlueprints.unlockedTypes(h).length > 0;
            case 2 -> {
                int statSum = 0;
                for (String k : Arcana.STAT_KEYS) statSum += Arcana.stat(h, k);
                boolean grew = statSum > h.getInt("mq_baseStatSum") || Arcana.highestRank(h) >= 1 || h.getBoolean("mq_arcana_prog");
                boolean met = h.getBoolean("mq_mystic_step") || h.getBoolean("mq_cast") || Campaign.mysticCount(h) >= 1;
                yield grew && met;
            }
            case 3 -> h.getInt("mq_kills") >= 2 || h.getBoolean("mq_naval_win");
            case 4 -> RealEstate.get(l).ownedPropertyCount(uid) >= 1
                || Realms.get(l).isIndependent(uid)
                || h.getInt("rep") >= 25;
            case 5 -> ShipBlueprints.hasStarcrest(h);
            case 6 -> h.getBoolean("mq_cult_seen") || h.getInt("cultKills") >= 1;
            case 7 -> h.getInt("sanctumsPurified") >= 1 || h.getInt("cultKills") >= 3;
            case 8 -> h.getBoolean("mq_boss_slain") || h.getInt("bossSlays") >= 1;
            default -> false;
        };
    }

    static String chapterProgressText(ServerLevel l, UUID uid, CompoundTag h, int st) {
        return switch (st) {
            case 0 -> {
                boolean traded = h.getBoolean("mq_traded");
                boolean hired = h.getBoolean("mq_hired") || Campaign.roster(h).size() >= 3;
                yield "采买/交易：" + (traded ? "✓" : "○") + " · 招募队员：" + (hired ? "✓" : "○") + "（二选一）";
            }
            case 1 -> {
                int bps = ShipBlueprints.unlockedTypes(h).length;
                yield "已掌握舰船图纸：" + bps + " 份（需 ≥ 1 份）";
            }
            case 2 -> {
                int statSum = 0;
                for (String k : Arcana.STAT_KEYS) statSum += Arcana.stat(h, k);
                boolean grew = statSum > h.getInt("mq_baseStatSum") || Arcana.highestRank(h) >= 1 || h.getBoolean("mq_arcana_prog");
                boolean met = h.getBoolean("mq_mystic_step") || h.getBoolean("mq_cast") || Campaign.mysticCount(h) >= 1;
                yield "①素养/配方/启灵：" + (grew ? "✓" : "○") + " · ②结交游历非凡者/施法：" + (met ? "✓" : "○") + "（两项均需达成）";
            }
            case 3 -> {
                int kills = h.getInt("mq_kills");
                boolean naval = h.getBoolean("mq_naval_win");
                yield "怪物击杀：" + Math.min(2, kills) + "/2 · 海战/接舷胜绩：" + (naval ? "✓" : "○") + "（二选一）";
            }
            case 4 -> {
                int props = RealEstate.get(l).ownedPropertyCount(uid);
                boolean indep = Realms.get(l).isIndependent(uid);
                int rep = h.getInt("rep");
                yield "房产/商铺：" + props + " 处 · 自立领地：" + (indep ? "✓" : "○") + " · 名望：" + rep + "/25（三选一）";
            }
            case 5 -> {
                int owned = Admiralty.ownedShipCount(l, uid), cap = Arcana.fleetCap(h);
                yield "专属蓝图已解锁 · 当前舰队 " + owned + "/" + cap + " 艘" + (owned >= cap ? "（请先按 H 升统御扩容）" : "（可立即下水）");
            }
            case 6 -> "探查外海密坛：" + (h.getBoolean("mq_cult_seen") ? "✓" : "○") + " · 击杀教徒：" + Math.min(1, h.getInt("cultKills")) + "/1";
            case 7 -> "净化密坛：" + Math.min(1, h.getInt("sanctumsPurified")) + "/1 · 击杀教团：" + Math.min(3, h.getInt("cultKills")) + "/3";
            case 8 -> "仪式进度：" + AbyssalCult.get(l).ritual() + "% · 斩杀深渊潮主：" + (h.getBoolean("mq_boss_slain") || h.getInt("bossSlays") >= 1 ? "✓" : "○");
            default -> "已全部达成";
        };
    }

    static int chapterProgressPct(ServerLevel l, UUID uid, CompoundTag h, int st) {
        if (isChapterReady(l, uid, h, st)) return 100;
        return switch (st) {
            case 2 -> {
                int statSum = 0;
                for (String k : Arcana.STAT_KEYS) statSum += Arcana.stat(h, k);
                boolean grew = statSum > h.getInt("mq_baseStatSum") || Arcana.highestRank(h) >= 1 || h.getBoolean("mq_arcana_prog");
                boolean met = h.getBoolean("mq_mystic_step") || h.getBoolean("mq_cast") || Campaign.mysticCount(h) >= 1;
                yield (grew ? 50 : 0) + (met ? 50 : 0);
            }
            case 3 -> Math.clamp(h.getInt("mq_kills") * 50, 0, 100);
            case 4 -> Math.clamp(h.getInt("rep") * 100 / 25, 0, 99);
            case 7 -> Math.clamp(h.getInt("cultKills") * 33, 0, 99);
            case 8 -> Math.clamp(AbyssalCult.get(l).ritual(), 0, 99);
            default -> 0;
        };
    }

    private static void give(ServerPlayer p, ItemStack stack) {
        if (!p.addItem(stack)) p.drop(stack, false);
    }

    static boolean claimStage(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var h = camp.hero(p.getUUID());
        int s = stage(h);
        if (s == FINAL_CHAPTER) return launchFinalRewardShip(p);
        if (s >= ACT2_COMPLETE) {
            Campaign.msg(p, "主线两幕《失落的星海图》与《渊潮终末》已全部通关！随时可在渊潮面板再战深渊潮主。");
            return false;
        }
        if (!isChapterReady(l, p.getUUID(), h, s) && !p.isCreative()) {
            Campaign.msg(p, "尚未达成当前章节目标：" + CHAPTERS.get(s).objective());
            return false;
        }
        switch (s) {
            case 0 -> {
                Campaign.inc(h, "silver", 160);
                Campaign.inc(h, "food", 24);
                Campaign.inc(h, "rep", 2);
            }
            case 1 -> {
                Campaign.inc(h, "silver", 220);
                Campaign.inc(h, "rep", 3);

                give(p, new ItemStack(Items.IRON_INGOT, 4));
                give(p, new ItemStack(Items.OAK_LOG, 8));
            }
            case 2 -> {
                Campaign.inc(h, "silver", 240);
                Campaign.inc(h, "rep", 4);
                give(p, new ItemStack(OccultItems.ESSENCE_SHARD.get(), 3));
                give(p, new ItemStack(OccultItems.TIDE_DRAUGHT.get(), 2));
            }
            case 3 -> {
                Campaign.inc(h, "silver", 320);
                Campaign.inc(h, "rep", 5);
                give(p, new ItemStack(OccultItems.STAR_BOMB.get(), 3));
                give(p, new ItemStack(OccultItems.MITHRIL_OIL.get(), 2));
            }
            case 4 -> {
                Campaign.inc(h, "silver", 400);
                Campaign.inc(h, "rep", 6);
                give(p, new ItemStack(OccultItems.ABYSS_PEARL.get(), 1));
                ShipBlueprints.unlockStarcrest(h);
            }
            case 6 -> {
                Campaign.inc(h, "silver", 350);
                Campaign.inc(h, "rep", 6);
                give(p, new ItemStack(OccultItems.ESSENCE_SHARD.get(), 4));
            }
            case 7 -> {
                Campaign.inc(h, "silver", 480);
                Campaign.inc(h, "rep", 10);
                give(p, new ItemStack(OccultItems.STAR_BOMB.get(), 4));
                give(p, new ItemStack(OccultItems.ABYSS_PEARL.get(), 2));
            }
            case 8 -> {
                Campaign.inc(h, "silver", 600);
                Campaign.inc(h, "rep", 15);
            }
        }
        h.putInt("mq_stage", s + 1);
        camp.setDirty();
        l.playSound(null, p.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.9f, 1.15f);
        Campaign.msg(p, "★ 完成【" + CHAPTERS.get(s).title() + "】！已领取奖励：" + CHAPTERS.get(s).rewardText());
        if (s + 1 == FINAL_CHAPTER) {
            Campaign.msg(p, "⚓ 专属图纸【北辰号】已解锁！前往开阔水域或港口码头附近点击领取即可免费下水！");
        } else if (s + 1 < ACT2_COMPLETE) {
            Campaign.msg(p, "📖 下一章【" + CHAPTERS.get(s + 1).title() + "】：" + CHAPTERS.get(s + 1).objective());
            notifyIfReady(l, p.getUUID(), h);
        }
        open(p);
        return true;
    }

    /** Finds safe open water near the player (or nearest port yard) and launches the unique reward clipper! */
    static boolean launchFinalRewardShip(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var h = camp.hero(p.getUUID());
        if (stage(h) < FINAL_CHAPTER && !p.isCreative()) {
            Campaign.msg(p, "请先完成前五章主线解锁【北辰号】。");
            return false;
        }
        ShipBlueprints.unlockStarcrest(h);
        if (h.getBoolean("starcrestRewardLaunched")) {
            if (stage(h) < COMPLETED_STAGE) h.putInt("mq_stage", COMPLETED_STAGE);
            camp.setDirty();
            Campaign.msg(p, "你已领取过免费的【北辰号】（已永久解锁专属图纸，可随时在海上船坞重造）。");
            return true;
        }
        if (!p.isCreative() && Admiralty.ownedShipCount(l, p.getUUID()) >= Arcana.fleetCap(h)) {
            Campaign.msg(p, "舰队编制已满（" + Admiralty.ownedShipCount(l, p.getUUID()) + "/" + Arcana.fleetCap(h)
                + "），请先在 K 面板提升统御扩容舰队（最高 5 艘）后再领取【北辰号】！");
            return false;
        }

        var candidates = new ArrayList<BlockPos>();
        BlockPos base = new BlockPos(p.getBlockX(), 65, p.getBlockZ());
        candidates.add(base);
        for (int r : new int[]{12, 22, 34, 48, 64}) {
            for (int a = 0; a < 8; a++) {
                double ang = a * Math.PI / 4.0;
                candidates.add(new BlockPos(base.getX() + (int) Math.round(Math.cos(ang) * r), 65,
                    base.getZ() + (int) Math.round(Math.sin(ang) * r)));
            }
        }
        var nearPort = WorldChart.of(l.getSeed()).portNear(p.getBlockX(), p.getBlockZ());
        if (nearPort != null) {
            var yard = nearPort.yard();
            candidates.add(new BlockPos(yard.x(), 65, yard.z()));
        }

        Keel launched = null;
        for (var pos : candidates) {
            if (!l.hasChunkAt(pos)) continue;
            if (!Slipway.openWater(l.getBlockState(pos.below(2)))) continue;
            launched = Slipway.launchStarcrest(p, pos, 0);
            if (launched != null) break;
        }
        if (launched == null) {
            Campaign.msg(p, "周围暂未找到足够宽阔的深水区（需约 32×12 格开阔海面）。请走到港外深水边再点击免费下水，专属蓝图已永久保留！");
            return false;
        }
        Campaign.inc(h, "silver", 500);
        Campaign.inc(h, "rep", 12);
        h.putInt("mq_stage", COMPLETED_STAGE);
        camp.setDirty();
        l.playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 1.0f);
        Campaign.msg(p, "🏆 第一幕《失落的星海图》通关！独有中型快船【北辰号】已顺利下水！（+500银 · 名望+12）");
        Campaign.msg(p, "🦑 暗线第二幕《渊潮终末》已开启：旧日志揭露了外海邪教「渊潮教团」的古神召唤阴谋，按 G 查看紫色密坛坐标！");
        return true;
    }

    private static String compassHint(ServerPlayer p, int stage) {
        var l = p.serverLevel();
        var chart = WorldChart.of(l.getSeed());
        if (stage >= COMPLETED_STAGE) {
            var s = AbyssalCult.nearestActive(l, p.getX(), p.getZ());
            return "最近渊潮密坛【" + s.name() + "】：" + AbyssalCult.compass(p.getX(), p.getZ(), s.x(), s.z());
        }
        if (stage == 4) {
            var front = chart.frontiers.stream()
                .min(Comparator.comparingDouble(f -> Math.hypot(f.x() - p.getX(), f.z() - p.getZ()))).orElse(null);
            if (front != null) {
                return "最近边缘无人岛【" + front.name() + "】：" + AbyssalCult.compass(p.getX(), p.getZ(), front.x(), front.z());
            }
        }
        var port = chart.nearestPort(p.getX(), p.getZ(), Double.POSITIVE_INFINITY);
        return port == null ? "" : "最近港口【" + port.name() + "】：" + AbyssalCult.compass(p.getX(), p.getZ(), port.x(), port.z());
    }

    static int activeSideQuestCount(ServerLevel l, ServerPlayer p, CompoundTag h) {
        return Contracts.active(h).size() + AstralOrder.activeQuestCount(h) + CivicLife.activeErrandCount(l, p);
    }

    static void open(ServerPlayer p) {
        var l = p.serverLevel();
        var h = Campaign.get(l).hero(p.getUUID());
        int s = stage(h);
        var cult = AbyssalCult.get(l);
        var contracts = Contracts.active(h);
        int sideCount = activeSideQuestCount(l, p, h);
        var v = new Bulletin("📖 任务总览与航海导引",
            "主线 " + Math.min(s, ACT2_COMPLETE) + "/" + ACT2_COMPLETE
                + " · 活跃支线/委托 " + sideCount + " 项 · 渊潮仪式 " + cult.ritual() + "%");
        Campaign.attachHub(v, p, 4);

        // Top 2-column sub-navigation cards inside the unified Quest tab
        v.addRow("📜 港口委托悬赏", "已接 " + contracts.size() + "/" + Contracts.MAX_ACTIVE + " · 接新单/结算",
            "contracts", 0xfff5ca7b, -1, contracts.size() + "/" + Contracts.MAX_ACTIVE, true);
        v.addRow("🦑 渊潮教团暗线", "5 座密坛方位 · 仪式 " + cult.ritual() + "%",
            "cult open", 0xffb276eb, -1, cult.ritual() + "%", true);
        v.addRow("📘 玩法指南", "起步、航海、地牢、贸易、战团和领地",
            "quest guide", 0xff72b7e8, -1, "手册", true);
        v.addRow("🗺 战略海图罗盘 · G", "查看港口/密坛/荒岛方位",
            "chart", 0xff6fd1c4, -1, "海图", true);

        if (!Origin.chosen(h)) {
            v.addRow("★ 选择开局文化与出身", "", "origin open", 0xffedc579, -1, "必选", false);
        }
        String hint = compassHint(p, s);
        if (!hint.isEmpty()) {
            v.addRow("🧭 " + hint, "", "chart", 0xff6fd1c4, -1, "海图", false);
        }
        if (s < FINAL_CHAPTER) {
            var ch = CHAPTERS.get(s);
            boolean ready = isChapterReady(l, p.getUUID(), h, s);
            int pct = chapterProgressPct(l, p.getUUID(), h, s);
            String progText = chapterProgressText(l, p.getUUID(), h, s);
            v.addRow("主线 · " + ch.title(), ch.objective(), "", 0xffedc579, pct, (s + 1) + "/9", false);
            v.addRow("📋 进度：" + progText, ch.howTo(), s == 1 ? "nav yard" : "", ready ? 0xff7ae3a0 : 0xff72b7e8, -1, ready ? "已达成" : "导引", false);
            if (ready || p.isCreative()) {
                v.addRow("★ 领取奖励（" + ch.rewardText() + "）", "", "quest claim", 0xff7ae3a0, 100, "领取", false);
            } else {
                v.addRow("阶段奖励：" + ch.rewardText(), "", "", 0xff6f8f9e, -1, "进行中", false);
            }
        } else if (s == FINAL_CHAPTER) {
            var ch = CHAPTERS.get(FINAL_CHAPTER);
            v.addRow("★ " + ch.title(), ch.objective(), "", 0xffedc579, 100, "领快船", false);
            v.addRow("📋 状态：" + chapterProgressText(l, p.getUUID(), h, FINAL_CHAPTER), ch.howTo(), "", 0xff72b7e8, -1, "6/9", false);
            v.addRow("⚓ 免费下水「北辰号」", "35×11 双桅快船 · 14炮 · 航速+22% · 耐久+30%",
                "quest launch", 0xff7ae3a0, 100, "下水", false);
        } else if (s < ACT2_COMPLETE) {
            var ch = CHAPTERS.get(s);
            boolean ready = isChapterReady(l, p.getUUID(), h, s);
            int pct = chapterProgressPct(l, p.getUUID(), h, s);
            v.addRow("暗线 · " + ch.title(), ch.objective(), "", 0xffd066ff, pct, (s + 1) + "/9", false);
            v.addRow("📋 进度：" + chapterProgressText(l, p.getUUID(), h, s), ch.howTo(), "cult open", ready ? 0xff7ae3a0 : 0xffb276eb, -1, ready ? "已达成" : "追踪", false);
            if (ready || p.isCreative()) {
                v.addRow("★ 领取奖励（" + ch.rewardText() + "）", "", "quest claim", 0xff7ae3a0, 100, "领取", false);
            }
            if (s == 8) {
                v.addRow("⚔ 主动召唤「深渊潮主」", "开阔深水区点击开战",
                    "cult summon", 0xffff6f7a, -1, "Boss", false);
            }
        } else {
            v.addRow("🏆 主线已全通", "可随时再战深渊潮主", "cult open", 0xffedc579, 100, "通关", false);
        }

        // Inline section 2: Active Port Contracts + quick access to local port board
        for (int i = 0; i < contracts.size(); i++) {
            var c = contracts.getCompound(i);
            int prog = c.getInt("prog"), need = Math.max(1, c.getInt("need"));
            boolean done = prog >= need;
            int pct = Math.clamp(prog * 100 / need, 0, 100);
            v.addRow("📜 委托 · " + c.getString("title"),
                (done ? "已达成 · 点击领赏" : (prog + "/" + need)) + " · 赏" + c.getInt("silver") + "银",
                done ? ("contracts claim " + c.getLong("id")) : "contracts",
                done ? 0xff5ce09b : 0xfff5ca7b, pct, done ? "领赏" : (prog + "/" + need), false);
        }
        var curSite = WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ());
        if (curSite != null && !curSite.resource() && !curSite.frontier() && contracts.size() < Contracts.MAX_ACTIVE) {
            v.addRow("➕ 查看本港悬赏 · " + curSite.name(), "", "contracts", 0xff70e2cc, -1, "接单", false);
        }

        // Inline section 3 & 4: Active Astral Order directives & Active Citizen daily errands
        AstralOrder.appendActiveQuests(v, p, h);
        CivicLife.appendActiveErrands(v, p);

        if (sideCount == 0) {
            v.addRow("暂无活跃委托", "港口公告牌 / 天驱分店 / 市民处接取",
                "contracts", 0xff5a7a85, -1, "", false);
        }
        v.open(p);
    }

    static int route(ServerPlayer p, String[] a) {
        String verb = a.length > 1 ? a[1] : "open";
        return switch (verb) {
            case "open" -> { open(p); yield 1; }
            case "book" -> StarterGuide.give(p, true) ? 1 : 0;
            case "guide" -> GameplayTips.open(p, a.length > 2 ? a[2] : "") ? 1 : 0;
            case "claim" -> claimStage(p) ? 1 : 0;
            case "launch" -> launchFinalRewardShip(p) ? 1 : 0;
            default -> 0;
        };
    }
}
