package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredItem;
import net.minecraft.world.entity.ai.attributes.*;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import cn.archipelago.IslandLayout.HarborStyle;

final class Arcana {
    static final int MAX_STAT = 10;
    private static final ResourceLocation VIT_MOD = ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "arcana_vitality");
    private static final ResourceLocation MAR_TOUGH_MOD = ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "arcana_martial_toughness");
    private static final ResourceLocation MAR_SPEED_MOD = ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "arcana_martial_speed");
    private static final ResourceLocation MAR_KB_MOD = ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "arcana_martial_kb");
    private static final ResourceLocation SEA_SWIM_MOD = ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "arcana_sea_swim");
    private static final ResourceLocation SEA_OXY_MOD = ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "arcana_sea_oxygen");

    static final String[] STAT_KEYS = {"leadership", "seamanship", "martial", "commerce"};
    static final String[] STAT_NAMES = {"统御", "航海", "体魄", "经略"};
    static final String[] STAT_DESCS = {
        "联战减伤与友军鼓舞+1%/级 · 掌舵/兵限/舰队",
        "游速+6%与闭气/级 · 3级水肺6级海豚 · 操帆装填",
        "生命+2(+1心)/级 · 韧性+0.3/级 · 抗击退+2%/级 · 伤害+2.5%/级 · 移速+1.5%/级",
        "治疗回复+3%/级 · 售卖+2%/级 · 船务维修与医护"
    };

    static final int STAR_DIVINATION = 9;
    static final int MITHRIL_ARTIFICE = 11;
    /** 10 genuine orthodox mystical paths (7 major nations + 3 Astral Order branches). Pirates & Free Port have NO native path. */
    static final int[] ORTHODOX_PATHS = {0, 1, 3, 4, 5, 7, 8, 9, 10, 11};
    static final String[] RANKS = {"凡人", "初阶 · 见习", "中阶 · 执事", "高阶 · 司仪"};

    record Skill(String name, int spiritCost, int cooldown, double range, String detail) {}
    record SeaSkill(String name, int minRank, int spiritCost, int cooldown, double range, int color, String detail) {}
    record Path(HarborStyle style, String name, String passive, DeferredItem<Item> material,
                int color, Skill primary, Skill secondary) {}

    static final SeaSkill[] SEA_SKILLS = {
        new SeaSkill("顺风鼓帆", 1, 35, 26, 75, 0x79f2e6, "己舰12秒提速"),
        new SeaSkill("净火排漏", 1, 40, 30, 75, 0x52c8ff, "扑灭甲板烈火 · 排空进水（修船请用舰队物资抢修）"),
        new SeaSkill("旋涡滞舰", 2, 50, 34, 85, 0x3b7bff, "85格敌舰减速损帆"),
        new SeaSkill("海天雷暴", 3, 60, 40, 95, 0xc8a2ff, "95格落雷轰击敌舰/海怪")
    };

    static final Path[] PATHS = {
        new Path(HarborStyle.SOUTHERN, "圣骑士途径", "格挡与命中回血 · 生命+2/+4/+6 · 誓盾4/6/8点", OccultItems.SUN_GOLD_DUST, 0xffbb45,
            new Skill("战旗誓歌", 40, 24, 12, "初阶回血增益 · 中阶护盾清控 · 高阶强袭全净"),
            new Skill("赤盾圣壁", 55, 32, 7, "中阶护盾灼退 · 高阶抗性圣炎虚弱")),
        new Path(HarborStyle.NORTHERN, "维京战士途径", "免冻 · 近战减伤7%/10%/14% · 低血狂战反攻", OccultItems.FROST_RUNE_STONE, 0x8ce2ff,
            new Skill("寒铁战甲", 45, 22, 8, "抗性与护盾 · 缓敌 · 高阶冻棘"),
            new Skill("维京战吼", 55, 28, 9, "全队强袭护盾 · 碎甲24%/34%")),
        new Path(HarborStyle.NEUTRAL, "商港旧录", "旧档兼容", OccultItems.EARTH_CRYSTAL, 0xffdc70,
            new Skill("盾风旧印", 40, 26, 13, "护盾与风推"),
            new Skill("商律反印", 50, 30, 10, "反制与迟滞")),
        new Path(HarborStyle.SAKURA, "修真者途径", "生命+2~6·抗怪伤8~16%·金血克邪", OccultItems.THUNDER_AMBER, 0xffd94a,
            new Skill("金光咒", 36, 19, 9, "维持提速10/12/14%·减伤灼棘"),
            new Skill("五雷正法", 55, 28, 11, "中阶落雷麻痹 · 高阶八雷灼击三震")),
        new Path(HarborStyle.SAFFRON, "沙漠风暴途径", "受击疾步 · 火伤减20%/30%/40% · 盲灼追伤", OccultItems.ASTRAL_SAND, 0xf0a878,
            new Skill("流沙潜行", 35, 19, 6, "隐匿盲敌 · 沙幕减伤 · 高阶炽沙灼击"),
            new Skill("热风沙暴", 50, 26, 8, "中阶致盲点燃 · 高阶沙障护盾与强灼缓敌")),
        new Path(HarborStyle.LAGOON, "潮汐祭祀途径", "水肺 · 泳速 · 每5秒回复1.5/2/2.5生命", OccultItems.TIDAL_CORAL_CORE, 0x40dcf4,
            new Skill("净潮疗愈", 40, 24, 11, "初阶疗愈清毒 · 中阶再生清衰 · 高阶全净护盾抗性 · 再按 X 结束"),
            new Skill("回流旋涡", 55, 26, 10, "中阶漩涡牵引吸血 · 高阶重缚潮压与群疗")),
        new Path(HarborStyle.CORSAIR, "黑湾旧录", "旧档兼容", OccultItems.MIST_RESIDUE, 0xc88dff,
            new Skill("黑雾旧印", 40, 22, 8, "盲沙与凋零"),
            new Skill("劫雾旧印", 55, 32, 10, "牵引与吸血")),
        new Path(HarborStyle.FOUNDRY, "蒸汽机械途径", "生命/韧性/抗火 · 爆炸伤减6%/12%/18% · 火器速装", OccultItems.ETHER_STEAM_CORE, 0xff8033,
            new Skill("蒸汽速装", 40, 21, 10, "护盾 · 火器过载射速增伤 · 中阶协同装填"),
            new Skill("钢躯战阵", 50, 26, 12, "全队抗性护盾与稳阵 · 蒸汽破盾")),
        new Path(HarborStyle.WINDMILL, "领航者途径", "摔伤减28%/45%/60% · 移速 · 疾跑减投射 · 己舰顺风", OccultItems.ABYSSAL_SALT, 0xc8f6ca,
            new Skill("顺风御帆", 35, 19, 9, "顺风推敌 · 疾风护盾提攻速 · 高阶掀空"),
            new Skill("乘风登舷", 50, 25, 8, "中阶腾跃风斩 · 高阶风暴护盾强袭虚弱")),
        new Path(HarborStyle.ASTRAL, "观星者途径", "夜视 · 暴击增幅8%/16%/24% · 投射伤减5%/10%/15%", OccultItems.PHANTOM_INCENSE, 0xffbfff,
            new Skill("星标贯射", 50, 22, 15, "初阶双星束 · 中阶三星碎甲 · 高阶五星重破甲"),
            new Skill("海象预演", 55, 27, 28, "中阶减伤24%显形 · 高阶减伤34%强削弱探宝")),
        new Path(HarborStyle.ASTRAL, "海洋掌控者途径", "水肺 · 水镜3/5/7点 · 入水时水镜恢复更快", OccultItems.VOID_QUARTZ, 0x80dbff,
            new Skill("水镜护壁", 40, 24, 12, "初阶减伤缓敌补盾 · 中阶冰冷反震 · 高阶重减伤折射反伤 · 再按 X 结束"),
            new Skill("重潮禁阵", 55, 29, 10, "中阶两波禁锢 · 高阶三波重潮虚弱")),
        new Path(HarborStyle.ASTRAL, "炼金术士途径", "冷却-16%/-22%/-28% · 回灵 · 攻速 · 星锻法宝", OccultItems.MITHRIL_DUST, 0xbab0ff,
            new Skill("利刃附魔", 40, 20, 0, "秘银护盾 · 魔刃攻速 · 中高阶破甲回灵"),
            new Skill("秘银刻阵", 60, 28, 9, "重置法宝并减主技冷却 · 护盾与灵斩虚弱"))
    };

    static double pathwayHealth(int path,int tier){
        if(tier<=0)return 0;
        return switch(path){
            case 0, 3 -> tier*2;
            case 7 -> 2+tier*2;
            default -> 0;
        };
    }

    static double pathwaySpeed(int path,int tier){
        if(tier<=0)return 0;
        return switch(path){
            case 3 -> .01+.02*tier;
            case 8 -> .03+.04*tier;
            default -> 0;
        };
    }

    static double industrialToughness(int tier){return 1.0+tier;}
    static double industrialStability(int tier){return .05+.10*tier;}
    static double alchemistSpeed(int tier){return .06*tier;}

    static float goldenGuard(int tier){return switch(tier){case 1->.92f;case 2->.88f;case 3->.84f;default->1f;};}
    static float sandFireGuard(int tier){return switch(tier){case 1->.80f;case 2->.70f;case 3->.60f;default->1f;};}
    static float windFallGuard(int tier){return switch(tier){case 1->.72f;case 2->.55f;case 3->.40f;default->1f;};}

    static boolean isOrthodox(int idx) {
        return idx >= 0 && idx < PATHS.length && idx != 2 && idx != 6;
    }

    static boolean isOrthodoxPath(int idx) {
        return isOrthodox(idx);
    }

    static String formulaStageName(int stage) {
        return stage <= 1 ? "一阶·启灵" : stage == 2 ? "二阶·执仪" : "三阶·秘使";
    }

    static boolean knowsFormula(CompoundTag h, int path, int stage) {
        if (!valid(path) || stage < 1 || stage > 3) return false;
        return h.getBoolean("formula_" + path + "_" + stage);
    }

    static boolean learnFormula(ServerLevel l, ServerPlayer p, int path, int stage) {
        if (!valid(path) || stage < 1 || stage > 3) return false;
        var h = hero(l, p.getUUID());
        boolean wasKnown = knowsFormula(h, path, stage);
        h.putBoolean("formula_" + path + "_" + stage, true);
        Campaign.get(l).setDirty();
        if (!wasKnown) {
            Campaign.msg(p, "✦ 已参悟「" + PATHS[path].name + "」" + formulaStageName(stage) + "晋升配方！按 H 备齐灵材即可晋升。");
        }
        return !wasKnown;
    }

    private static Item stage3SecondMaterial(int idx) {
        return switch (idx) {
            case 0, 1, 3, 7 -> OccultItems.DRAGON_MARROW.get();
            case 4, 9 -> OccultItems.SOUL_EMBER.get();
            case 10, 11 -> OccultItems.VOID_QUARTZ.get();
            default -> OccultItems.STAR_MARROW.get();
        };
    }

    static int randomOrthodoxPath(Random rng) {
        return ORTHODOX_PATHS[rng.nextInt(ORTHODOX_PATHS.length)];
    }

    /** Returns a faction's native orthodox path, or a deterministic random orthodox path for Corsair/Neutral (which have no native path). */
    static int orthodoxPathFor(HarborStyle style, long seed) {
        if (style == null || style == HarborStyle.WILD || style == HarborStyle.CORSAIR || style == HarborStyle.NEUTRAL) {
            return ORTHODOX_PATHS[Math.floorMod(SeaTerrain.mix(seed, 53, 19), ORTHODOX_PATHS.length)];
        }
        if (style == HarborStyle.ASTRAL) {
            return STAR_DIVINATION + Math.floorMod(SeaTerrain.mix(seed, 37, 11), 3);
        }
        int p = pathForStyle(style);
        return isOrthodox(p) ? p : ORTHODOX_PATHS[0];
    }

    static int pathForStyle(HarborStyle style) {
        if (style == null) return -1;
        return switch (style) {
            case SOUTHERN -> 0;
            case NORTHERN -> 1;
            case NEUTRAL -> 2;
            case SAKURA -> 3;
            case SAFFRON -> 4;
            case LAGOON -> 5;
            case CORSAIR -> 6;
            case FOUNDRY -> 7;
            case WINDMILL -> 8;
            case ASTRAL -> STAR_DIVINATION;
            case WILD -> -1;
        };
    }

    static int stat(CompoundTag h, String key) {
        if (key.equals("vitality")) {
            return Math.clamp(Math.max(h.getInt("st_martial"), h.getInt("st_vitality")), 0, MAX_STAT);
        }
        if (key.equals("martial")) {
            return Math.clamp(Math.max(h.getInt("st_martial"), h.getInt("st_vitality")), 0, MAX_STAT);
        }
        if (key.equals("spirit")) {
            return Math.clamp(Math.max(h.getInt("st_spirit"), highestRank(h) * 3), 0, MAX_STAT);
        }
        return Math.clamp(h.getInt("st_" + key), 0, MAX_STAT);
    }

    static int leadership(CompoundTag h) {
        return stat(h, "leadership");
    }

    /** Player active fleet ship cap (1..5), scaled by unified Command/Leadership stat. */
    static int fleetCap(CompoundTag h) {
        return Math.clamp(1 + leadership(h) / 2, 1, 5);
    }

    static int highestRank(CompoundTag h) {
        int best = 0;
        for (int i = 0; i < PATHS.length; i++) best = Math.max(best, storedTier(h, i));
        return best;
    }

    static int unlockedPathCount(CompoundTag h) {
        int c = 0;
        for (int i = 0; i < PATHS.length; i++) if (storedTier(h, i) > 0) c++;
        return c;
    }

    static int xpCost(int currentLevel) {
        return 2 + currentLevel;
    }

    static int maxSpirit(CompoundTag h) {
        int rank = highestRank(h);
        int capacity = MysticCombat.spiritCapacity(chosenPath(h), rank);
        return capacity + Math.max(0, unlockedPathCount(h) - 1) * 6
            + Math.max(0, h.getInt("st_spirit")) * 4 + Math.max(0, h.getInt("spiritBonus"));
    }

    static int spirit(CompoundTag h) {
        if (!h.contains("spiritCur")) h.putInt("spiritCur", maxSpirit(h));
        return Math.clamp(h.getInt("spiritCur"), 0, maxSpirit(h));
    }

    static void applyAttributes(ServerPlayer p,CompoundTag h){
        applyMartialVitality(p,stat(h,"martial"));
        applySeamanshipAttributes(p,stat(h,"seamanship"));
    }

    static float martialDamage(int martial){
        return 1+.025f*Math.clamp(martial,0,MAX_STAT);
    }

    static double martialHealthBonus(int martial){
        return Math.clamp(martial,0,MAX_STAT)*2.0;
    }

    static float commerceHealMult(int commerce){
        return 1f+Math.clamp(commerce,0,MAX_STAT)*0.03f;
    }

    static float leadershipDefenseMult(int leadership){
        return 1f-Math.clamp(leadership,0,MAX_STAT)*0.01f;
    }

    static float leadershipInspireMult(int leadership){
        return 1f+Math.clamp(leadership,0,MAX_STAT)*0.01f;
    }

    static void applyMartialVitality(net.minecraft.world.entity.LivingEntity actor,int martial){
        int clamped=Math.clamp(martial,0,MAX_STAT);
        double health=martialHealthBonus(clamped);
        double toughness=clamped*0.3;
        double kbRes=clamped*0.02;
        if(actor instanceof ServerPlayer player){
            syncPermanentAdd(player,Attributes.MAX_HEALTH,VIT_MOD,health);
            syncPermanentAdd(player,Attributes.ARMOR_TOUGHNESS,MAR_TOUGH_MOD,toughness);
            syncPermanentAdd(player,Attributes.KNOCKBACK_RESISTANCE,MAR_KB_MOD,kbRes);
        }else{
            ArcanaSkills.addModifier(actor,Attributes.MAX_HEALTH,VIT_MOD,health);
            ArcanaSkills.addModifier(actor,Attributes.ARMOR_TOUGHNESS,MAR_TOUGH_MOD,toughness);
            ArcanaSkills.addModifier(actor,Attributes.KNOCKBACK_RESISTANCE,MAR_KB_MOD,kbRes);
        }
        ArcanaSkills.modifier(actor, Attributes.MOVEMENT_SPEED, MAR_SPEED_MOD, clamped * .015);
        if(actor.getHealth()>actor.getMaxHealth())actor.setHealth(actor.getMaxHealth());
    }

    static void applySeamanshipAttributes(net.minecraft.world.entity.LivingEntity actor,int seamanship){
        int clamped=Math.clamp(seamanship,0,MAX_STAT);
        double swimEff=clamped*0.06;
        double oxyBonus=clamped*0.5;
        if(actor instanceof ServerPlayer player){
            syncPermanentAdd(player,Attributes.WATER_MOVEMENT_EFFICIENCY,SEA_SWIM_MOD,swimEff);
            syncPermanentAdd(player,Attributes.OXYGEN_BONUS,SEA_OXY_MOD,oxyBonus);
        }else{
            ArcanaSkills.addModifier(actor,Attributes.WATER_MOVEMENT_EFFICIENCY,SEA_SWIM_MOD,swimEff);
            ArcanaSkills.addModifier(actor,Attributes.OXYGEN_BONUS,SEA_OXY_MOD,oxyBonus);
        }
    }

    private static void syncPermanentAdd(ServerPlayer player,net.minecraft.core.Holder<Attribute> attrKey,ResourceLocation modId,double value){
        var attribute=player.getAttribute(attrKey);
        if(attribute==null)return;
        var old=attribute.getModifier(modId);
        if(old==null && value==0 || old!=null && Math.abs(old.amount()-value)<1e-6)return;
        attribute.removeModifier(modId);
        if(value!=0)attribute.addPermanentModifier(new AttributeModifier(modId,value,AttributeModifier.Operation.ADD_VALUE));
    }

    static void applyFolkStats(Folk folk,CompoundTag unit){
        folk.statLead=unitStat(unit,"leadership");
        folk.statSea=unitStat(unit,"seamanship");
        folk.statMar=unitStat(unit,"martial");
        folk.statCom=unitStat(unit,"commerce");
        applyMartialVitality(folk,folk.statMar);
        applySeamanshipAttributes(folk,folk.statSea);
    }

    static void syncLiveCompanion(ServerLevel l,CompoundTag unit){
        String key="u:"+unit.getLong("id");
        for(var folk:Folk.ALL_LIVE){
            if(folk.level()==l && folk.isAlive() && !folk.isRemoved() && key.equals(folk.key)){
                float beforeMax=folk.getMaxHealth();
                applyFolkStats(folk,unit);
                folk.mysticTier=Math.clamp(unit.getInt("mysticTier"),1,3);
                folk.applyMysticPassives();
                float gain=folk.getMaxHealth()-beforeMax;
                if(gain>0)folk.heal(gain);
                folk.syncAura();
                break;
            }
        }
    }

    static void applySeamanship(net.minecraft.world.entity.LivingEntity actor,int seamanship){
        if(!actor.isInWater() || seamanship<3)return;
        ArcanaSkills.effect(actor,MobEffects.WATER_BREATHING,60,0);
        if(seamanship>=6)ArcanaSkills.effect(actor,MobEffects.DOLPHINS_GRACE,60,0);
    }

    static boolean upgradeStat(ServerLevel l, ServerPlayer p, String key) {
        if (key.equals("vitality")) key = "martial";
        int idx = Arrays.asList(STAT_KEYS).indexOf(key);
        if (idx < 0) return false;
        var d = Campaign.get(l);
        var h = d.hero(p.getUUID());
        int cur = stat(h, key);
        if (cur >= MAX_STAT) {
            Campaign.msg(p, STAT_NAMES[idx] + "已达满级（" + MAX_STAT + "）。");
            return false;
        }
        int cost = xpCost(cur);
        if (!p.isCreative() && p.experienceLevel < cost) {
            Campaign.msg(p, "经验等级不足：提升「" + STAT_NAMES[idx] + "」至 " + (cur + 1) + " 级需 " + cost + " 级经验（当前 " + p.experienceLevel + " 级）。");
            return false;
        }
        if (!p.isCreative()) p.giveExperienceLevels(-cost);
        h.putInt("st_" + key, cur + 1);
        d.setDirty();
        applyAttributes(p, h);
        if(key.equals("martial"))p.heal(1.5f);
        l.playSound(null, p.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.7f, 1.15f);
        Campaign.msg(p, "素养突破：「" + STAT_NAMES[idx] + "」提升至 " + (cur + 1) + " 级！"
            + (key.equals("leadership") ? "（当前舰队上限 " + fleetCap(h) + "/5 艘）" : ""));
        MainQuest.onArcanaAction(l, p.getUUID(), false);
        return true;
    }

    /** 2.13.0 Rolls tier-scaled randomized 4-core stats (leadership, seamanship, martial, commerce) with 10-culture tendencies. */
    static int[] rollNpcStats(Random rng, HarborStyle style, int rankTier, int mysticTier, Folk.Job job) {
        int effTier = Math.clamp(rankTier, 1, 6);
        int minBase = Math.clamp(effTier / 2 + (mysticTier > 0 ? 1 : 0), 1, 7);
        int span = 3 + (effTier >= 4 ? 1 : 0);
        int lead = minBase + rng.nextInt(span);
        int sea = minBase + rng.nextInt(span);
        int mar = minBase + rng.nextInt(span);
        int com = minBase + rng.nextInt(span);
        if (mysticTier > 0) {
            int mb = mysticTier;
            lead += mb; sea += mb; mar += mb; com += mb;
        }
        if (job != null) {
            switch (job) {
                case RULER -> { lead += 2; mar += 1; com += 1; }
                case LORD -> { lead += 2; com += 1; }
                case OFFICER -> { lead += 1; mar += 1; }
                case TRADE, INN -> com += 2;
                case FISH -> sea += 2;
                case GUARD, TROOP, BANDIT -> mar += 1;
                default -> {}
            }
        }
        if (style != null) {
            switch (style) {
                case SOUTHERN -> { lead += 2; mar += 1; }
                case NORTHERN -> { mar += 2; sea += 1; }
                case SAKURA -> { mar += 2; lead += 1; }
                case SAFFRON -> { com += 2; sea += 1; }
                case LAGOON -> { sea += 2; mar += 1; }
                case FOUNDRY -> { mar += 2; com += 1; }
                case WINDMILL -> { sea += 2; com += 1; }
                case NEUTRAL -> { com += 2; lead += 1; }
                case CORSAIR -> { sea += 2; mar += 1 + rng.nextInt(2); }
                case ASTRAL -> { lead += 2; sea += 1; }
                default -> {}
            }
        }
        return new int[]{
            Math.clamp(lead, 1, MAX_STAT),
            Math.clamp(sea, 1, MAX_STAT),
            Math.clamp(mar, 1, MAX_STAT),
            Math.clamp(com, 1, MAX_STAT)
        };
    }

    /** Initializes unified 4 core attributes on any Mystic or officer unit NBT. */
    static void initUnitStats(CompoundTag unit, Random rng, HarborStyle style, boolean mystic) {
        if (unit.contains("st_leadership")) return;
        int rankTier = Math.max(1, unit.getInt("tier"));
        int mTier = mystic ? Math.max(1, unit.getInt("mysticTier")) : 0;
        int[] rolled = rollNpcStats(rng, style, Math.max(rankTier, mystic ? 3 + mTier : rankTier), mTier, Folk.Job.TROOP);
        unit.putInt("st_leadership", rolled[0]);
        unit.putInt("st_seamanship", rolled[1]);
        unit.putInt("st_martial", rolled[2]);
        unit.putInt("st_commerce", rolled[3]);
    }

    static int unitStat(CompoundTag unit, String key) {
        if (!unit.contains("st_" + key)) {
            int fallback = unit.getBoolean("mystic") ? 3 + unit.getInt("mysticTier") : Math.max(1, unit.getInt("tier"));
            return Math.clamp(fallback, 1, MAX_STAT);
        }
        return Math.clamp(unit.getInt("st_" + key), 1, MAX_STAT);
    }

    static int companionPromoteXp(int curMysticTier) {
        return curMysticTier <= 1 ? 120 : 280;
    }

    static int companionPromoteSilver(int curMysticTier, int affection) {
        int base = curMysticTier <= 1 ? 180 : 420;
        return affection >= 40 ? (int) Math.round(base * 0.78) : base;
    }

    static int companionSpiritualExperience(CompoundTag unit) {
        return Math.max(0,unit.getInt("arcanaXp"));
    }

    static String companionPromotionCost(ServerLevel level, ServerPlayer player, CompoundTag unit) {
        int path=Math.clamp(unit.getInt("path"),0,PATHS.length-1);
        int tier=Math.clamp(unit.getInt("mysticTier"),1,2);
        String formula=knowsFormula(hero(level,player.getUUID()),path,tier+1)?"已掌握配方":"未掌握"+formulaStageName(tier+1)+"配方";
        return formula+" · 灵性 "+companionSpiritualExperience(unit)+"/"+companionPromoteXp(tier)+" · "
            + materialText(promotionMaterials(path,tier,0))+" · "+companionPromoteSilver(tier,unit.getInt("affection"))+"银";
    }

    static boolean promoteMysticCompanion(ServerLevel l, ServerPlayer p, CompoundTag h, CompoundTag unit) {
        if (!unit.getBoolean("mystic")) {
            Campaign.msg(p, "仅非凡随从可晋升非凡位阶（老兵需先启灵）。");
            return false;
        }
        int cur = Math.clamp(unit.getInt("mysticTier"), 1, 3);
        if (cur >= 3) {
            Campaign.msg(p, unit.getString("name") + " 已达高阶 · 秘使巅峰！");
            return false;
        }
        int needXp = companionPromoteXp(cur);
        int xp = companionSpiritualExperience(unit);
        int pathIdx = Math.clamp(unit.getInt("path"), 0, PATHS.length - 1);
        if(unit.getInt("hp")<=0){
            Campaign.msg(p, "随从正在休养，归队后可进行晋阶仪式。");
            return false;
        }
        if (!p.isCreative()) {
            if(!knowsFormula(h,pathIdx,cur+1)){
                Campaign.msg(p,"尚未掌握「"+PATHS[pathIdx].name+"」"+formulaStageName(cur+1)+"的配方。");
                return false;
            }
            if(xp<needXp){
                Campaign.msg(p,unit.getString("name")+" 灵性历练不足（"+xp+"/"+needXp+"，随队参战可积累）。");
                return false;
            }
            var materials=promotionMaterials(pathIdx,cur,0);
            if(!hasMaterials(p,materials)){
                Campaign.msg(p,"随从晋阶所需灵材 · "+materialText(materials));
                return false;
            }
            if(!Campaign.pay(p,h,companionPromoteSilver(cur,unit.getInt("affection"))))return false;
            consumeMaterials(p,materials);
        }
        unit.putInt("mysticTier", cur + 1);
        unit.putInt("tier", Math.min(6, Math.max(unit.getInt("tier") + 1, cur == 1 ? 5 : 6)));
        unit.putInt("arcanaXp", Math.max(0, xp - needXp));
        // Promoting rank boosts all 4 core attributes by +1!
        for (String k : STAT_KEYS) unit.putInt("st_" + k, Math.min(MAX_STAT, unitStat(unit, k) + 1));
        unit.putInt("affection", Math.clamp(unit.getInt("affection") + 8, -100, 100));
        syncLiveCompanion(l, unit);
        Campaign.get(l).setDirty();
        l.playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.9f, 1.2f);
        Campaign.msg(p, "★ 非凡随从「" + unit.getString("name") + "」晋升至 " + RANKS[cur + 1] + "！四维素养全项 +1！");
        return true;
    }

    static boolean trainMysticStat(ServerLevel l, ServerPlayer p, CompoundTag h, CompoundTag unit, String key) {
        int idx = Arrays.asList(STAT_KEYS).indexOf(key);
        if (idx < 0 || !unit.getBoolean("mystic")) return false;
        int cur = unitStat(unit, key);
        if (cur >= MAX_STAT) {
            Campaign.msg(p, unit.getString("name") + " 的「" + STAT_NAMES[idx] + "」已满级。");
            return false;
        }
        int cost = 90 + cur * 35;
        if (!Campaign.pay(p, h, cost)) return false;
        unit.putInt("st_" + key, cur + 1);
        unit.putInt("affection", Math.clamp(unit.getInt("affection") + 3, -100, 100));
        syncLiveCompanion(l, unit);
        Campaign.get(l).setDirty();
        Campaign.msg(p, "已特训「" + unit.getString("name") + "」：" + STAT_NAMES[idx] + " → " + (cur + 1) + "/10！");
        return true;
    }

    private static int storedTier(CompoundTag hero, int idx) {
        return valid(idx) ? Math.max(Math.clamp(hero.getInt("arcanaTier_" + idx), 0, 3),
            (hero.getInt("arcanaMask") & 1 << idx) == 0 ? 0 : 1) : 0;
    }

    private static boolean valid(int idx) {
        return idx >= 0 && idx < PATHS.length;
    }

    private static void setTier(CompoundTag h, int idx, int tier) {
        h.putInt("arcanaTier_" + idx, tier);
        h.putInt("arcanaMask", h.getInt("arcanaMask") | (1 << idx));
    }

    static int tier(ServerLevel l, UUID uid, int idx) {
        return storedTier(hero(l, uid), idx);
    }

    static CompoundTag hero(ServerLevel l, UUID uid) {
        var campaign = Campaign.get(l);
        var hero = campaign.hero(uid);
        if (!hero.getBoolean("arcanaPathsV2")) {
            migratePaths(hero, Realms.get(l).faction(uid));
            campaign.setDirty();
        }
        return hero;
    }

    private static void migratePaths(CompoundTag h, HarborStyle sworn) {
        // Preserve the powers those bits exposed in the old UI and the identifiable national grant.
        int[] oldDisplayOrder = {0, 1, 3, 4, 5, 7, 8, 2, 6, 9};
        int legacyMask = h.getInt("arcanaMask");
        int selection = h.contains("arcanaPath") ? h.getInt("arcanaPath") : -1;
        if (legacyMask != 0) h.putInt("arcanaLegacyMask", legacyMask);
        h.putInt("arcanaMask", 0);
        for (int i = 0; i < oldDisplayOrder.length; i++) {
            int path = oldDisplayOrder[i];
            if ((legacyMask & 1 << i) != 0) setTier(h, path, Math.max(1, storedTier(h, path)));
        }
        if (selection >= 0 && selection < oldDisplayOrder.length) {
            h.putInt("arcanaPath", oldDisplayOrder[selection]);
        }
        int national = pathForStyle(sworn);
        if (national >= 0 && (legacyMask & 1 << sworn.ordinal()) != 0) {
            setTier(h, national, Math.max(1, storedTier(h, national)));
        }
        h.putBoolean("arcanaPathsV2", true);
    }

    static int chosenPath(CompoundTag h) {
        if (h.contains("arcanaPath")) {
            int sel = h.getInt("arcanaPath");
            if (valid(sel) && storedTier(h, sel) > 0) return sel;
        }
        for (int i = 0; i < PATHS.length; i++) {
            if (storedTier(h, i) > 0) return i;
        }
        return -1;
    }

    static int activePath(ServerLevel l, UUID uid) {
        return chosenPath(hero(l, uid));
    }

    static int passiveTier(ServerLevel l, UUID uid, int path) {
        return activePath(l, uid) == path ? tier(l, uid, path) : 0;
    }

    static boolean unlocked(ServerLevel l, UUID uid, int pathIdx) {
        return tier(l, uid, pathIdx) > 0;
    }

    /** Compatibility entry point used by national enlistment and existing integrations. */
    static void unlock(ServerLevel l, UUID uid, int harborStyleOrdinal) {
        var styles = HarborStyle.values();
        if (harborStyleOrdinal >= 0 && harborStyleOrdinal < styles.length) {
            int idx = pathForStyle(styles[harborStyleOrdinal]);
            if (idx >= 0) grant(l, uid, idx);
        }
    }

    private static void grant(ServerLevel l, UUID uid, int idx) {
        if (!valid(idx)) return;
        var h = hero(l, uid);
        int locked = chosenPath(h);
        if (locked >= 0 && locked != idx) return; // 1.9.7 Player pathway is unique once awakened
        h.putBoolean("formula_"+idx+"_1",true);
        Campaign.get(l).setDirty();
    }

    static void learnFromAstralContract(ServerLevel l, ServerPlayer p, int idx) {
        if (idx < STAR_DIVINATION || !valid(idx)) return;
        var h = hero(l, p.getUUID());
        int locked = chosenPath(h);
        if (locked >= 0) {
            if (locked != idx) {
                Campaign.msg(p, "非凡途径唯一，已将天驱授业折为灵性微尘 ×2。");
                var dust = new net.minecraft.world.item.ItemStack(OccultItems.ESSENCE_SHARD.get(), 2);
                if (!p.addItem(dust)) p.drop(dust, false);
            }
            return;
        }
        grant(l, p.getUUID(), idx);
        syncHud(p);
        Campaign.msg(p, "天驱授业 · " + PATHS[idx].name + " · 已学会配方，按 H 启灵");
    }

    static void onEnlist(ServerLevel l, ServerPlayer p, HarborStyle style) {
        int locked = chosenPath(hero(l, p.getUUID()));
        if (locked >= 0) return; // Keep player's existing unique pathway untouched
        if (style == HarborStyle.CORSAIR || style == HarborStyle.NEUTRAL) {
            Campaign.msg(p, (style == HarborStyle.CORSAIR ? "黑湾海盗" : "自由港") + "无专属途径，可按 H 任选一条正统途径启灵。");
            return;
        }
        if (style != HarborStyle.ASTRAL) {
            unlock(l, p.getUUID(), style.ordinal());
            Campaign.msg(p,"已学会本国启灵配方，按 H 查看所需材料与经验。");
            syncHud(p);
            return;
        }
        for(int i=STAR_DIVINATION;i<PATHS.length;i++) grant(l,p.getUUID(),i);
        Campaign.msg(p, "按 H 从天驱三条途径中选一条免材料启灵，消耗 8 级经验（唯一不可更改）。");
    }

    private static boolean freeAstralChoice(ServerLevel l, UUID uid, CompoundTag h, int idx) {
        return idx >= STAR_DIVINATION && chosenPath(h) < 0 && !h.getBoolean("arcanaAstralChoice")
            && Realms.get(l).faction(uid) == HarborStyle.ASTRAL;
    }

    private static boolean canStudyAstral(ServerLevel l, ServerPlayer p) {
        var site = WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ());
        return Realms.get(l).faction(p.getUUID()) == HarborStyle.ASTRAL || isSanctum(site);
    }

    static boolean isSanctum(WorldChart.Site site) {
        return site != null && site.capital() && site.style() == HarborStyle.ASTRAL;
    }

    private static String itemName(Item item) {
        if (item == OccultItems.ANCIENT_IRON_CORE.get()) return "古铁灵核";
        if (item == OccultItems.MIST_RESIDUE.get()) return "幽雾残屑";
        if (item == OccultItems.EARTH_CRYSTAL.get()) return "地脉晶石";
        if (item == OccultItems.THUNDER_AMBER.get()) return "雷纹琥珀";
        if (item == OccultItems.DRAGON_MARROW.get()) return "真龙骨髓";
        if (item == OccultItems.ETHER_STEAM_CORE.get()) return "以太蒸汽核";
        if (item == OccultItems.PHANTOM_INCENSE.get()) return "幽冥灵香";
        if (item == OccultItems.SUN_GOLD_DUST.get()) return "烈阳金砂";
        if (item == OccultItems.FROST_RUNE_STONE.get()) return "霜纹符石";
        if (item == OccultItems.STAR_MARROW.get()) return "星辉髓晶";
        if (item == OccultItems.ABYSS_PEARL.get()) return "深渊灵珠";
        if (item == OccultItems.ABYSSAL_SALT.get()) return "深海晶盐";
        if (item == OccultItems.MITHRIL_DUST.get()) return "秘银粉尘";
        if (item == OccultItems.SOUL_EMBER.get()) return "噬魂余烬";
        if (item == OccultItems.ASTRAL_SAND.get()) return "星界砂砾";
        if (item == OccultItems.TIDAL_CORAL_CORE.get()) return "潮汐珊瑚髓";
        if (item == OccultItems.VOID_QUARTZ.get()) return "虚空晶簇";
        return item.getDescription().getString();
    }

    /** Consumes Spirit for Relics or Mystic craftsmanship; Creative mode skips cost. */
    static boolean consumeSpirit(ServerLevel l, ServerPlayer p, int cost) {
        if (p == null || cost <= 0) return true;
        if (p.isCreative()) return true;
        var h = hero(l, p.getUUID());
        int cur = spirit(h);
        if (cur < cost) {
            Campaign.msg(p, "✦ 灵能不足：驱动此法宝需 " + cost + " 点灵能（当前 " + cur + "/" + maxSpirit(h) + "）。");
            return false;
        }
        h.putInt("spiritCur", cur - cost);
        Campaign.get(l).setDirty();
        syncHud(p);
        return true;
    }

    static final int STAGE2_PRIMARY_MATS = 5;
    static final int STAGE2_ESSENCE_MATS = 4;
    static final int STAGE3_ABYSS_PEARLS = 2;
    static final int STAGE3_SECOND_MATS = 3;
    static final int STAGE3_PRIMARY_MATS = 6;

    static int essenceCost(ServerLevel l, UUID uid, int idx) {
        return Realms.get(l).faction(uid) == PATHS[idx].style ? 3 : 4;
    }

    static void rewardAstralQuest(ServerLevel l,ServerPlayer p,int idx){
        var h=hero(l,p.getUUID());
        int locked=chosenPath(h);
        if(locked<0){
            learnFromAstralContract(l,p,idx);
            return;
        }
        int tier=storedTier(h,locked);
        if(tier<3){
            Campaign.section(h,"astralStudyDiscount").putBoolean(Integer.toString(locked),true);
            Campaign.get(l).setDirty();
            Campaign.msg(p,PATHS[locked].name+" · 下次晋升银币减半");
        }else{
            var dust=new net.minecraft.world.item.ItemStack(OccultItems.ESSENCE_SHARD.get(),2);
            if(!p.addItem(dust))p.drop(dust,false);
            Campaign.msg(p,"天驱密令嘉奖 · 灵性微尘 ×2");
        }
    }

    private static int advanceSilver(CompoundTag hero,int idx,int tier){
        int base=tier==1?180:tier==2?420:0;
        return hero.getCompound("astralStudyDiscount").getBoolean(Integer.toString(idx))?base/2:base;
    }

    private static Map<Item,Integer> promotionMaterials(int path,int current,int essence){
        var materials=new LinkedHashMap<Item,Integer>();
        Item primary=PATHS[path].material.get();
        switch(current){
            case 0 -> materials.put(OccultItems.ESSENCE_SHARD.get(),essence);
            case 1 -> {
                materials.put(primary,STAGE2_PRIMARY_MATS);
                materials.merge(OccultItems.ESSENCE_SHARD.get(),STAGE2_ESSENCE_MATS,Integer::sum);
            }
            case 2 -> {
                materials.put(OccultItems.ABYSS_PEARL.get(),STAGE3_ABYSS_PEARLS);
                materials.merge(stage3SecondMaterial(path),STAGE3_SECOND_MATS,Integer::sum);
                materials.merge(primary,STAGE3_PRIMARY_MATS,Integer::sum);
            }
            default -> throw new IllegalArgumentException("Invalid promotion tier "+current);
        }
        return materials;
    }

    private static boolean hasMaterials(ServerPlayer player,Map<Item,Integer> materials){
        return materials.entrySet().stream().allMatch(entry -> player.getInventory().countItem(entry.getKey())>=entry.getValue());
    }

    private static void consumeMaterials(ServerPlayer player,Map<Item,Integer> materials){
        materials.forEach((item,count)->Campaign.take(player,item,count));
    }

    private static String materialText(Map<Item,Integer> materials){
        return materials.entrySet().stream().map(entry->entry.getValue()+" "+itemName(entry.getKey()))
            .collect(java.util.stream.Collectors.joining(" + "));
    }

    static String nextCost(ServerLevel l, ServerPlayer p, int idx, int current) {
        var h = hero(l, p.getUUID());
        int nextStage = current + 1;
        if (current < 3 && p.isCreative()) return "创造模式 · 直选晋升";
        if (current < 3 && !knowsFormula(h, idx, nextStage)) {
            return "🔒 未知" + formulaStageName(nextStage) + "配方（购秘方或击杀非凡者获取）";
        }
        int silver = advanceSilver(h, idx, current);
        return switch (current) {
            case 0 -> freeAstralChoice(l, p.getUUID(), h, idx) ? "入籍首选免材料 · 8 级经验"
                : essenceCost(l, p.getUUID(), idx) + " 灵性微尘 · 8 级经验";
            case 1,2 -> materialText(promotionMaterials(idx,current,0))+" · "+(current==1?16:25)+" 级经验 · "+silver+" 银币";
            default -> "仪式催化 · 消耗 1 灵性微尘或幽雾残屑，伤害、治疗与范围 +35%";
        };
    }

    static boolean advance(ServerLevel l, ServerPlayer p, int idx) {
        if (!valid(idx)) return false;
        UUID uid = p.getUUID();
        var h = hero(l, uid);
        int locked = chosenPath(h);
        if (locked >= 0 && locked != idx) {
            Campaign.msg(p, "非凡途径唯一：你已踏上「" + PATHS[locked].name + "」，无法再启灵其他途径。");
            return false;
        }
        int current = storedTier(h, idx);
        if (current == 3) return false;
        int nextStage = current + 1;

        // 2.1.0 Creative Mode can freely select & advance any pathway; Survival Mode MUST know that exact stage's formula!
        if (!p.isCreative()) {
            if (!knowsFormula(h, idx, nextStage)) {
                Campaign.msg(p, "尚未掌握「" + PATHS[idx].name + "」" + formulaStageName(nextStage)
                    + "晋升配方！（可在天驱商店、游历非凡者处购买秘方，或击败对应途径非凡者爆出）");
                return false;
            }
            boolean freeChoice = current == 0 && freeAstralChoice(l, uid, h, idx);
            int xp = current == 0 ? 8 : current == 1 ? 16 : 25;
            if(p.experienceLevel<xp){
                Campaign.msg(p,"晋升需要 "+xp+" 级经验。");
                return false;
            }
            if (!freeChoice) {
                int silver = advanceSilver(h, idx, current);
                var materials=promotionMaterials(idx,current,current==0?essenceCost(l,uid,idx):0);
                if (!hasMaterials(p,materials)) {
                    Campaign.msg(p, "所需材料与费用 · " + nextCost(l, p, idx, current));
                    return false;
                }
                if (!Campaign.pay(p,h,silver)) return false;
                consumeMaterials(p,materials);
            } else {
                h.putBoolean("arcanaAstralChoice", true);
            }
            p.giveExperienceLevels(-xp);
        } else {
            h.putBoolean("formula_" + idx + "_" + nextStage, true);
        }
        if (current > 0) h.getCompound("astralStudyDiscount").remove(Integer.toString(idx));
        setTier(h, idx, nextStage);
        h.putInt("arcanaPath", idx);
        if (current == 0) h.putInt("spiritCur", maxSpirit(h));
        Campaign.get(l).setDirty();
        syncHud(p);
        Campaign.msg(p, PATHS[idx].name + " · " + RANKS[nextStage]);
        return true;
    }

    static boolean selectOrLearnPath(ServerLevel l, ServerPlayer p, int idx) {
        if (!valid(idx)) return false;
        var h = hero(l, p.getUUID());
        int locked = chosenPath(h);
        if (locked >= 0 && locked != idx) {
            Campaign.msg(p, "非凡途径唯一：你已绑定「" + PATHS[locked].name + "」。");
            return false;
        }
        if (!unlocked(l, p.getUUID(), idx)) return advance(l, p, idx);
        h.putInt("arcanaPath", idx);
        Campaign.get(l).setDirty();
        syncHud(p);
        return true;
    }

    static boolean cast(ServerLevel l, ServerPlayer p) {
        return cast(l, p, 1);
    }

    static boolean cast(ServerLevel l, ServerPlayer p, int slot) {
        if (slot != 1 && slot != 2) return false;
        var d = Campaign.get(l);
        var h = hero(l, p.getUUID());
        int idx = activePath(l, p.getUUID());
        int tier = storedTier(h, idx);
        if (tier < slot) {
            return false;
        }
        Path path = PATHS[idx];
        if (slot == 1 && MysticCombat.sustained(idx)) {
            if (MysticCombat.maintained(p)) {
                MysticCombat.endChannel(p);
            } else {
                if (!MysticCombat.start(l, p, h, idx, tier, spirit(h))) return false;
                MainQuest.onArcanaAction(l, p.getUUID(), true);
            }
            d.setDirty();
            syncHud(p);
            return true;
        }
        Skill skill = slot == 1 ? path.primary : path.secondary;
        String cooldownKey = slot == 1 ? "arcanaCd" : "arcanaCd2";
        long now = l.getGameTime();
        long cooldown = h.getLong(cooldownKey);
        int spirit = spirit(h);
        if (!p.isCreative() && now < cooldown) {
            return false;
        }
        if (!p.isCreative() && spirit < skill.spiritCost) {
            return false;
        }
        int ticks = reducedCooldown(l, p.getUUID(), MITHRIL_ARTIFICE, skill.cooldown * 20);
        if (!p.isCreative()) {
            h.putInt("spiritCur", spirit - skill.spiritCost);
            h.putLong(cooldownKey, now + ticks);
        }

        boolean ritual = tier == 3 && (Campaign.take(p, OccultItems.ESSENCE_SHARD.get(), 1)
            || Campaign.take(p, OccultItems.MIST_RESIDUE.get(), 1));
        int overload = Math.min(100, Math.clamp(h.getInt("spiritOverload"), 0, 100) + 32);
        h.putInt("spiritOverload", overload);
        ArcanaSkills.cast(l, p, idx, tier, slot, skill.range, ritual, path.color);
        if (overload >= 85) {
            h.putLong("spiritDisorderUntil", now + 100);
            p.addEffect(new MobEffectInstance(MobEffects.DARKNESS, 100, 0, true, false));
        }
        d.setDirty();
        MainQuest.onArcanaAction(l, p.getUUID(), true);
        syncHud(p);
        return true;
    }

    static int reducedCooldown(ServerLevel l, UUID uid, int path, int ticks) {
        return MysticCombat.cooldown(ticks, passiveTier(l, uid, path));
    }

    /** 2.11.10 Unified cooldown reduction across pathway skills (X / Shift+X) and all ocean skills, with immediate HUD sync. */
    static void reduceAllCooldowns(ServerLevel l, ServerPlayer p, long cutTicks) {
        if (l == null || p == null || cutTicks <= 0L) return;
        var d = Campaign.get(l);
        var h = hero(l, p.getUUID());
        long now = l.getGameTime();
        for (String key : new String[]{"arcanaCd", "arcanaCd2"}) {
            long until = h.getLong(key);
            if (until > now) h.putLong(key, Math.max(now, until - cutTicks));
        }
        for (int i = 0; i < SEA_SKILLS.length; i++) {
            String key = "seaCd_" + i;
            long until = h.getLong(key);
            if (until > now) h.putLong(key, Math.max(now, until - cutTicks));
        }
        d.setDirty();
        syncHud(p);
    }

    static void writeHud(CompoundTag out, ServerLevel l, ServerPlayer p) {
        var h = hero(l, p.getUUID());
        int path = activePath(l, p.getUUID());
        int rank = path >= 0 ? storedTier(h, path) : 0;
        out.putInt("spCur", spirit(h));
        out.putInt("spMax", maxSpirit(h));
        out.putInt("spOvl", Math.clamp(h.getInt("spiritOverload"), 0, 100));
        out.putInt("spPath", path);
        out.putInt("spRank", rank);
        out.putBoolean("spMantle", MysticCombat.maintained(p));
        out.putInt("spReserveMax", MysticCombat.capacity(path, rank));
        out.putFloat("spReserve", MysticCombat.reserve(h, path, rank));
        out.putLong("spCd1", h.getLong("arcanaCd"));
        out.putLong("spCd2", h.getLong("arcanaCd2"));
        out.putLong("spNow", l.getGameTime());
    }

    static void syncHud(ServerPlayer p) {
        if (p == null || p.connection == null) return;
        var b = new Bulletin("", "");
        b.data().putBoolean("spiritSync", true);
        writeHud(b.data(), p.serverLevel(), p);
        b.open(p);
    }

    static boolean castSea(ServerLevel l, ServerPlayer p, int idx) {
        if (idx < 0 || idx >= SEA_SKILLS.length) return false;
        var d = Campaign.get(l);
        var h = hero(l, p.getUUID());
        int rank = highestRank(h);
        var skill = SEA_SKILLS[idx];
        if (!p.isCreative() && rank < skill.minRank) {
            return false;
        }
        long now = l.getGameTime();
        String cdKey = "seaCd_" + idx;
        long cdUntil = h.getLong(cdKey);
        int sp = spirit(h);
        if (!p.isCreative() && now < cdUntil) {
            return false;
        }
        if (!p.isCreative() && sp < skill.spiritCost) {
            return false;
        }
        if (!ArcanaSkills.castSea(l, p, idx, Math.max(1, rank))) return false;
        int ticks = reducedCooldown(l, p.getUUID(), MITHRIL_ARTIFICE, skill.cooldown * 20);
        if (!p.isCreative()) {
            h.putInt("spiritCur", sp - skill.spiritCost);
            h.putLong(cdKey, now + ticks);
        }
        d.setDirty();
        MainQuest.onArcanaAction(l, p.getUUID(), true);
        syncHud(p);
        return true;
    }

    static void open(ServerPlayer p) {
        var l = p.serverLevel();
        var h = hero(l, p.getUUID());
        int selected = activePath(l, p.getUUID());
        int rank = selected >= 0 ? storedTier(h, selected) : 0;
        int topRank = highestRank(h);
        var view = new Bulletin("非凡与核心素养 · H", "经验 " + p.experienceLevel + " 级 · 灵力 "
            + spirit(h) + "/" + maxSpirit(h) + "（" + RANKS[topRank] + "） · 舰队 " + fleetCap(h) + "/5 艘");
        Campaign.attachHub(view, p, 3);
        if (rank > 0) {
            Path path = PATHS[selected];
            view.addRow(path.name + " · " + RANKS[rank], path.passive, "", 0xfff5ca7b, rank * 33, "唯一途径", false);
            int cap = MysticCombat.capacity(selected, rank);
            if (cap > 0) {
                view.addRow(MysticCombat.reserveName(selected), "停止受伤 3 秒后回补", "", 0xfff5ca7b,
                    Math.round(100 * MysticCombat.reserve(h, selected, rank) / cap),
                    (int) Math.ceil(MysticCombat.reserve(h, selected, rank)) + "/" + cap, false);
            }
            String cost = MysticCombat.sustained(selected)
                ? MysticCombat.openingCost(rank) + "灵 · 每秒" + MysticCombat.upkeep(rank) + "灵" : path.primary.spiritCost + "灵";
            view.addRow(path.primary.name + " · X", path.primary.detail, "cast", 0xffc69cff, -1,
                MysticCombat.maintained(p) ? "维持中" : cost, true);
            view.addRow(path.secondary.name + " · Shift+X", path.secondary.detail, rank >= 2 ? "cast2" : "",
                rank >= 2 ? 0xffc69cff : 0xff5a7a85, -1, rank >= 2 ? (path.secondary.spiritCost + "灵") : "需中阶", true);
            if (rank == 3) view.addRow("✦ 仪式催化 · " + path.name, nextCost(l, p, selected, rank), "", 0xfff5ca7b, 100, "满阶", false);
            else view.addRow("⬆ 晋升 · " + path.name, nextCost(l, p, selected, rank), "arcana advance " + selected,
                0xfff5ca7b, rank * 33, RANKS[rank] + "→" + RANKS[rank + 1], false);
        }
        // Marine / Ocean Arcana Skills in compact 2x2 grid
        for (int i = 0; i < SEA_SKILLS.length; i++) {
            var s = SEA_SKILLS[i];
            boolean ok = topRank >= s.minRank || p.isCreative();
            view.addRow("🌊 " + s.name, s.detail, ok ? "arcana sea " + i : "",
                ok ? 0xff70e2cc : 0xff5a7a85, -1, ok ? (s.spiritCost + "灵") : RANKS[s.minRank], true);
        }
        // Unified 4 Core Attributes with lv/10 progress bars
        for (int i = 0; i < STAT_KEYS.length; i++) {
            int lv = stat(h, STAT_KEYS[i]);
            view.addRow(STAT_NAMES[i] + " " + lv + "/" + MAX_STAT,
                STAT_DESCS[i], lv < MAX_STAT ? "arcana up " + STAT_KEYS[i] : "",
                lv >= MAX_STAT ? 0xff5ce09b : 0xfff5ca7b, lv * 10, lv < MAX_STAT ? (p.isCreative() ? "免费" : "耗"+xpCost(lv)+"级") : "满级", false);
        }
        // 1.9.7 / 2.1.0 Show orthodox pathways before awakening (Creative: direct pick; Survival: shows known vs unknown Stage 1 formulas)
        if (selected < 0) {
            view.addRow("选择你的唯一非凡途径", p.isCreative() ? "创造模式可直接启灵与晋升" : "生存模式需掌握一阶配方（购秘方或击杀非凡者掉落）",
                "", 0xfff5ca7b, -1, "唯一", false);
            for (int i = 0; i < PATHS.length; i++) {
                if (!isOrthodox(i)) continue;
                var path = PATHS[i];
                boolean ready = p.isCreative() || knowsFormula(h, i, 1);
                view.addRow((ready ? "启灵 · " : "🔒 未知配方 · ") + path.name,
                    ready ? (path.passive + " · " + path.primary.name + "/" + path.secondary.name)
                        : "需在天驱商店/游历非凡者处购买「" + path.name + "」一阶秘方，或击败该途径非凡者掉落",
                    ready ? ("arcana advance " + i) : "",
                    ready ? 0xffc69cff : 0xff5a7a85, -1, ready ? nextCost(l, p, i, 0) : "未知", false);
            }
        }
        view.open(p);
    }

    private static void addSkill(Bulletin view, Skill skill, String key, String cmd) {
        view.add(skill.name + " · " + key + (cmd.isEmpty() ? " · 需执仪" : ""),
            skill.detail + " · " + skill.spiritCost + " 灵力 · " + skill.cooldown + " 秒冷却", cmd);
    }

    static int route(ServerPlayer p, String[] a) {
        var l = p.serverLevel();
        if (a.length >= 3) {
            switch (a[1]) {
                case "up" -> upgradeStat(l, p, a[2]);
                case "path" -> selectOrLearnPath(l, p, Integer.parseInt(a[2]));
                case "advance" -> advance(l, p, Integer.parseInt(a[2]));
                case "sea" -> {
                    castSea(l, p, Integer.parseInt(a[2]));
                    return 1;
                }
            }
        }
        open(p);
        return 1;
    }

    static void tickPlayer(PlayerTickEvent.Post e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        var l = p.serverLevel();
        if (!p.isAlive() || p.isSpectator() || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) {
            MysticCombat.endChannel(p);
            return;
        }
        var h = hero(l, p.getUUID());
        int active = chosenPath(h);
        int tier = storedTier(h, active);
        long now = l.getGameTime();
        if (active == 1 && p.getTicksFrozen() > 0) p.setTicksFrozen(0);
        if (p.tickCount % 10 == 0) ArcanaSkills.applyAttributePassives(p, h, active, tier, now);
        boolean maintaining = MysticCombat.hasChannel(p);
        boolean changed = maintaining && MysticCombat.tickMantle(l, p, h, active, tier, spirit(h));
        if (p.tickCount % 20 != 0) {
            if (changed) {
                Campaign.get(l).setDirty();
                syncHud(p);
            }
            return;
        }
        int maximum = maxSpirit(h);
        int cur = spirit(h);
        int overload = Math.clamp(h.getInt("spiritOverload"), 0, 100);
        boolean recovered = MysticCombat.recoverReserve(l, p, h, active, tier);
        boolean dirty = changed || recovered || overload > 0;
        if (overload > 0) h.putInt("spiritOverload", Math.max(0, overload - 2));
        if (!maintaining && cur < maximum) {
            int regen = MysticCombat.spiritRegen(stat(h, "spirit"), active, tier);
            regen += FactionGear.astralSpiritBonus(p, regen);
            if (now < h.getLong("spiritDisorderUntil")) {
                int half = regen / 2;
                regen = half + (regen % 2 != 0 && p.tickCount % 40 == 0 ? 1 : 0);
            }
            h.putInt("spiritCur", Math.min(maximum, cur + regen));
            dirty = true;
        }
        if (dirty) {
            Campaign.get(l).setDirty();
            syncHud(p);
        }
        if (p.tickCount % 100 == 0) applyAttributes(p, h);
        applySeamanship(p,stat(h,"seamanship"));
        if (tier > 0) ArcanaSkills.passiveTick(p, active, tier);
    }

    /** Shared Leadership command check: returns highest leadership among self + nearby allies within range (Player & NPC parity!). */
    private static int nearbyCommandLeadership(ServerLevel l, net.minecraft.world.entity.LivingEntity actor, double range, boolean requireAlly) {
        int ownLead = actor instanceof ServerPlayer p ? stat(hero(l, p.getUUID()), "leadership")
            : actor instanceof Folk f ? f.statLead : 0;
        int best = requireAlly ? 0 : ownLead;
        boolean foundAlly = false;
        var box = actor.getBoundingBox().inflate(range);
        if (actor instanceof ServerPlayer p) {
            for (var ent : l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box,
                e -> e != p && e.isAlive() && !e.isSpectator() && ArcanaSkills.allied(l, p, e))) {
                foundAlly = true;
                int lead = ent instanceof ServerPlayer sp ? stat(hero(l, sp.getUUID()), "leadership")
                    : ent instanceof Folk f ? f.statLead : 0;
                if (lead > best) best = lead;
            }
            if (foundAlly && ownLead > best) best = ownLead;
        } else if (actor instanceof Folk f) {
            for (var ent : l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, box,
                e -> e != f && e.isAlive() && !e.isSpectator() && f.astralAlly(e))) {
                foundAlly = true;
                int lead = ent instanceof ServerPlayer sp ? stat(hero(l, sp.getUUID()), "leadership")
                    : ent instanceof Folk other ? other.statLead : 0;
                if (lead > best) best = lead;
            }
            if (foundAlly && ownLead > best) best = ownLead;
        }
        return requireAlly ? (foundAlly ? ownLead : 0) : best;
    }

    static void onHeal(net.neoforged.neoforge.event.entity.living.LivingHealEvent e) {
        if (e.getAmount() <= 0 || !(e.getEntity().level() instanceof ServerLevel l)
            || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        int com = e.getEntity() instanceof ServerPlayer p ? stat(hero(l, p.getUUID()), "commerce")
            : e.getEntity() instanceof Folk f ? f.statCom : 0;
        if (com > 0) e.setAmount(e.getAmount() * commerceHealMult(com));
    }

    static void onDamage(LivingDamageEvent.Pre e) {
        if (!(e.getEntity().level() instanceof ServerLevel l)
            || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var attacker=e.getSource().getEntity();
        if(attacker instanceof ServerPlayer p && e.getSource().is(DamageTypes.PLAYER_ATTACK) && !Firearms.firing(p)){
            e.setNewDamage(e.getNewDamage()*martialDamage(stat(hero(l,p.getUUID()),"martial")));
        }else if(attacker instanceof Folk folk && e.getSource().is(DamageTypes.MOB_ATTACK)){
            e.setNewDamage(e.getNewDamage()*martialDamage(folk.statMar));
        }
        // Unified Leadership Inspiration (+1%/lv attack when fighting under/with command) for BOTH Player & NPC!
        if(attacker instanceof net.minecraft.world.entity.LivingEntity livingAttacker
            && (attacker instanceof ServerPlayer || attacker instanceof Folk)
            && !e.getSource().is(DamageTypes.INDIRECT_MAGIC)){
            int cmdLead=nearbyCommandLeadership(l,livingAttacker,12.0,false);
            if(cmdLead>0)e.setNewDamage(e.getNewDamage()*leadershipInspireMult(cmdLead));
        }
        // Unified Leadership Command Poise (+1%/lv DR when fighting alongside allies) for BOTH Player & NPC!
        var defender=e.getEntity();
        if((defender instanceof ServerPlayer || defender instanceof Folk) && e.getNewDamage()>0){
            int defLead=nearbyCommandLeadership(l,defender,14.0,true);
            if(defLead>0)e.setNewDamage(e.getNewDamage()*leadershipDefenseMult(defLead));
        }
        ArcanaSkills.onDamage(e, l);
        MysticCombat.protect(e, l);
    }

    static double commerceBonus(ServerLevel l, UUID uid) {
        int tier = passiveTier(l, uid, 2);
        int com = stat(hero(l, uid), "commerce");
        double gear = FactionGear.neutralTradeBonus(l.getPlayerByUUID(uid));
        return com * 0.02 + (tier == 0 ? 0 : tier == 1 ? 0.025 : 0.04) + gear;
    }

    static int relicCooldown(ServerLevel l, UUID uid, int ticks) {
        return reducedCooldown(l, uid, MITHRIL_ARTIFICE, ticks);
    }
}
