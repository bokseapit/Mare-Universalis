package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;

import static cn.archipelago.Campaign.*;
import static cn.archipelago.IslandLayout.HarborStyle.*;

/**
 * 2.12.0 Dedicated Pirate Career Path ("黑旗海盗之路").
 * Fundamentally distinct from lawful nations:
 *  - Driven by Infamy (恶名), Coalition Bounty (悬赏金), Black-Market Booty (黑市赃货), and Plunder Sharing (甲板分赃).
 *  - Dual-Flag toggle: Hoist the Jolly Roger (☠ 黑旗: +12% ship speed, +35% plunder/salvage, open hostility)
 *    vs False Merchant Colors (🏳 伪装商旗: infiltrate ports & fence loot, with high-bounty cover-blown risk).
 *  - Trial-by-combat ascension inside Black Bay: Duel any of the 5 Pirate Warlords to seize a Warlord seat,
 *    then duel the Pirate King to claim the Black Bay crown, rewrite the Pirate Code, and order Corsair fleets to raid ports.
 *  - Dynamic Royal Pirate Hunter squadrons pursue high-bounty captains on the open sea (dropping blueprints & rich loot when defeated).
 */
final class CorsairWay {
    private CorsairWay() {}

    static final String DUEL_PREFIX = "corsairduel:";
    static final int[] RANK_INFAMY = {0, 120, 320, 650, 1200};
    static final String[] RANK_TITLES = {
        "浪迹私掠手", "黑旗海盗船长", "恶名劫掠者", "黑湾海盗将军", "黑湾海盗王"
    };
    static final String[] CODE_EFFECTS = {
        "沉船/劫掠赃货 +20% · 甲板分赃双倍鼓舞 · 士气衰减减半",
        "伪装旗进自由港永不识破 · 自由港黑市销赃溢价 105%",
        "击沉/夺船恶名 +30% · 赃货 +25% · 群盗更积极劫掠商路",
        "黑旗舰炮装填加速 +12% · 黑湾消费额外折扣 · 崇尚强权"
    };
    static final long HUNTER_COOLDOWN_TICKS = 7200L; // 6 minutes
    static final long RAID_ORDER_COOLDOWN_TICKS = 24000L; // 1 day
    static final long FRENZY_DURATION_TICKS = 6000L; // 5 minutes

    static CompoundTag data(CompoundTag hero) {
        return Campaign.section(hero, "pirate");
    }

    static boolean isPirate(CompoundTag hero) {
        return hero != null && hero.getCompound("pirate").getBoolean("active");
    }

    static boolean isPirate(ServerLevel l, UUID uid) {
        return l != null && uid != null && isPirate(Campaign.get(l).hero(uid));
    }

    static boolean isBlackFlagRaised(ServerLevel l, UUID uid) {
        if (l == null || uid == null) return false;
        var pt = Campaign.get(l).hero(uid).getCompound("pirate");
        return pt.getBoolean("active") && pt.getBoolean("blackFlag");
    }

    static boolean hasCode(ServerLevel l, int codeIdx) {
        return l != null && Polity.get(l).pirateCodeIdx == codeIdx;
    }

    static int rank(CompoundTag hero) {
        return hero == null ? 0 : Math.clamp(hero.getCompound("pirate").getInt("rank"), 0, 4);
    }

    static String rankTitle(int r) {
        return RANK_TITLES[Math.clamp(r, 0, RANK_TITLES.length - 1)];
    }

    static int infamy(CompoundTag hero) {
        return hero == null ? 0 : Math.max(0, hero.getCompound("pirate").getInt("infamy"));
    }

    static int bounty(CompoundTag hero) {
        return hero == null ? 0 : Math.max(0, hero.getCompound("pirate").getInt("bounty"));
    }

    static int booty(CompoundTag hero) {
        return hero == null ? 0 : Math.max(0, hero.getCompound("pirate").getInt("booty"));
    }

    static boolean isFrenzyActive(ServerLevel l, UUID uid) {
        if (l == null || uid == null) return false;
        return l.getGameTime() < Campaign.get(l).hero(uid).getCompound("pirate").getLong("frenzyUntil");
    }

    /** Cannon reload multiplier for Black Flag raiders / Pirate Code #3 / Plunder Frenzy. */
    static double cannonReloadMult(ServerLevel l, UUID uid) {
        if (l == null || uid == null || !isPirate(l, uid)) return 1.0;
        double mult = 1.0;
        if (isBlackFlagRaised(l, uid) && hasCode(l, 3)) mult *= 0.88;
        if (isFrenzyActive(l, uid)) mult *= 0.92;
        return mult;
    }

    /** Plunder/salvage value multiplier for Pirate Path captains. */
    static double lootBonusMult(ServerLevel l, UUID uid) {
        if (l == null || uid == null || !isPirate(l, uid)) return 1.0;
        double mult = isBlackFlagRaised(l, uid) ? 1.35 : 1.15;
        if (hasCode(l, 0)) mult += 0.20;
        if (hasCode(l, 2)) mult += 0.15;
        return mult;
    }

    /** Enrolls a player into the Pirate Path (as a Solo Buccaneer or automatically upon joining CORSAIR). */
    static boolean enroll(ServerLevel l, ServerPlayer p, boolean raiseBlackFlag) {
        if (l == null || p == null) return false;
        if (!WorldDirector.ensureActionAllowed(p, WorldDirector.ActionKind.ALLEGIANCE_CHANGE)) return false;
        var realms = Realms.get(l);
        UUID uid = p.getUUID();
        var sworn = realms.faction(uid);
        if (sworn != null && sworn != CORSAIR) {
            msg(p, "☠ 你当前已宣誓效忠正规势力，请先脱离原势力再踏上黑旗海盗之路！");
            return false;
        }
        if (realms.isIndependent(uid)) {
            msg(p, "☠ 你已竖旗自立为主权领主，无法转为海盗生涯。");
            return false;
        }
        var camp = Campaign.get(l);
        var hero = camp.hero(uid);
        var pt = data(hero);
        boolean wasActive = pt.getBoolean("active");
        pt.putBoolean("active", true);
        if (!wasActive || raiseBlackFlag) pt.putBoolean("blackFlag", raiseBlackFlag);
        syncAutoRank(l, p, pt);
        camp.setDirty();
        if (!wasActive) {
            l.playSound(null, p.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 0.9f, 0.85f);
            msg(p, "☠ 你已踏上「黑旗海盗之路」！无视官僚法度，以恶名、悬赏、劫掠与黑湾决斗攀登七海之巅！"
                + (pt.getBoolean("blackFlag") ? "（当前已升起骷髅黑旗）" : "（当前挂商船伪装旗）"));
        }
        return true;
    }

    /** True if player is sworn to Black Bay (CORSAIR) or holds a Black Bay Warlord/Pirate King seat. */
    static boolean isBlackBayAllied(ServerLevel l, UUID uid) {
        if (l == null || uid == null) return false;
        if (Realms.get(l).faction(uid) == CORSAIR) return true;
        var hero = Campaign.get(l).hero(uid);
        return isPirate(hero) && rank(hero) >= 3;
    }

    /** Black Bay shop/recruitment discount for Pirate Warlords/Kings & Pirate Code #3 (弱肉强食约). */
    static double blackBayDiscountMult(ServerLevel l, UUID uid) {
        if (l == null || uid == null || !isPirate(l, uid)) return 1.0;
        var hero = Campaign.get(l).hero(uid);
        double mult = rank(hero) >= 3 ? 0.85 : 1.0;
        if (hasCode(l, 3)) mult *= 0.90;
        return mult;
    }

    static boolean isDuelFighter(Folk f) {
        return f != null && f.key.startsWith(DUEL_PREFIX);
    }

    /**
     * Strict Black Bay Trial-by-Combat duel isolation:
     * Duel bosses & bodyguards ONLY fight their challenger and that challenger's warband;
     * Black Bay guards, citizens, and other bystanders NEVER interfere!
     */
    static boolean isDuelHostile(Folk self, net.minecraft.world.entity.LivingEntity target) {
        if (self == null || target == null || !target.isAlive()) return false;
        boolean selfDuel = isDuelFighter(self);
        boolean targetDuel = target instanceof Folk tf && isDuelFighter(tf);
        if (selfDuel && targetDuel) return false;
        if (selfDuel) {
            var mem = self.getPersistentData();
            if (!mem.hasUUID("corsairDuelOwner")) return false;
            UUID owner = mem.getUUID("corsairDuelOwner");
            if (target instanceof net.minecraft.world.entity.player.Player p) {
                return !p.isCreative() && !p.isSpectator() && owner.equals(p.getUUID());
            }
            if (target instanceof Folk tf) {
                return tf.captain != null && owner.equals(tf.captain);
            }
            return false;
        }
        if (targetDuel) {
            var mem = ((Folk) target).getPersistentData();
            if (!mem.hasUUID("corsairDuelOwner")) return false;
            UUID owner = mem.getUUID("corsairDuelOwner");
            return self.captain != null && owner.equals(self.captain);
        }
        return false;
    }

    /** Keeps Pirate Path synchronized whenever player joins/leaves a faction or founds an independent realm. */
    static void onAllegianceChanged(ServerLevel l, UUID uid, HarborStyle oldFaction, HarborStyle newFaction, boolean nowIndependent) {
        if (l == null || uid == null) return;
        var camp = Campaign.get(l);
        var hero = camp.hero(uid);
        var pt = data(hero);
        if (newFaction == CORSAIR && !nowIndependent) {
            pt.putBoolean("active", true);
            camp.setDirty();
            return;
        }
        if (oldFaction == CORSAIR && newFaction == null && !nowIndependent) {
            // Leaving Black Bay vacates any Black Bay Warlord/King seat cleanly while letting player stay a solo pirate
            vacateBlackBaySeats(l, uid, pt);
            camp.setDirty();
            return;
        }
        if (nowIndependent || (newFaction != null && newFaction != CORSAIR)) {
            vacateBlackBaySeats(l, uid, pt);
            if (pt.getBoolean("active") || pt.getBoolean("blackFlag")) {
                pt.putBoolean("active", false);
                pt.putBoolean("blackFlag", false);
                camp.setDirty();
                var sp = l.getServer().getPlayerList().getPlayer(uid);
                if (sp != null) msg(sp, "⚓ 你已转入正规政权体系，骷髅黑旗已收起。");
            }
        }
    }

    private static Polity.Office warlordOffice(int slot) {
        return switch (slot) {
            case 1 -> Polity.Office.WARLORD_1;
            case 2 -> Polity.Office.WARLORD_2;
            case 3 -> Polity.Office.WARLORD_3;
            case 4 -> Polity.Office.WARLORD_4;
            default -> Polity.Office.WARLORD_5;
        };
    }

    /** Releases any Black Bay Warlord/Pirate King Polity seat held by uid and restores NPC leadership cleanly. */
    static void vacateBlackBaySeats(ServerLevel l, UUID uid, CompoundTag pt) {
        if (l == null || uid == null || pt == null) return;
        int curRank = pt.getInt("rank");
        int slot = pt.getInt("warlordSlot");
        if (curRank < 3 && slot <= 0) return;
        var pol = Polity.get(l);
        long seed = l.getSeed() ^ l.getGameTime() ^ uid.getLeastSignificantBits();
        if (curRank >= 4) {
            var ruler = pol.ruler(CORSAIR);
            if (ruler != null) ruler.name = Folk.identity(CORSAIR, seed + 17L);
            pol.playerPirateCodeLocked = false;
            pol.setDirty();
        }
        if (slot >= 1 && slot <= 5) {
            var off = pol.officer(Polity.officerId(CORSAIR, warlordOffice(slot)));
            if (off != null) {
                off.name = Folk.identity(CORSAIR, seed + slot * 53L);
                pol.setDirty();
            }
        }
        pt.putInt("rank", Math.min(2, curRank));
        pt.putInt("warlordSlot", 0);
    }

    static boolean toggleFlag(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!isPirate(hero)) {
            msg(p, "你尚未踏上海盗之路。");
            return false;
        }
        if (RealEstate.isJailed(l, p.getUUID())) {
            msg(p, "⚖ 服刑期间无法切换舰旗。");
            return false;
        }
        for (var s : Keel.all(l)) {
            if (s.own(p) && !s.tag.getBoolean("wreck") && s.tag.getInt("boarding") > 0) {
                msg(p, "⚔ 正在接舷白刃交锋中，无法更换旗号！");
                return false;
            }
        }
        var pt = data(hero);
        boolean next = !pt.getBoolean("blackFlag");
        pt.putBoolean("blackFlag", next);
        camp.setDirty();
        l.playSound(null, p.blockPosition(), next ? SoundEvents.RAID_HORN.value() : SoundEvents.WOOL_PLACE,
            SoundSource.PLAYERS, 0.9f, next ? 0.8f : 1.1f);
        if (next) {
            msg(p, "☠ 已升起骷髅黑旗！己方舰船航速 +12%、劫掠/打捞收益 +35%；非黑湾/天驱势力将立即视你为敌！");
        } else {
            msg(p, "🏳 已降下黑旗改挂商船伪装旗！可潜入未正式交战的港口补给销赃（高悬赏靠近卫兵有识破风险）。");
        }
        return true;
    }

    private static void syncAutoRank(ServerLevel l, ServerPlayer p, CompoundTag pt) {
        int cur = pt.getInt("rank");
        int inf = pt.getInt("infamy");
        int next = cur;
        if (cur < 1 && inf >= RANK_INFAMY[1]) next = 1;
        if (cur < 2 && inf >= RANK_INFAMY[2]) next = 2;
        if (next > cur) {
            pt.putInt("rank", next);
            if (p != null) {
                l.playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 0.9f);
                msg(p, "☠ 恶名远扬！你在黑旗海盗之路晋升为【" + rankTitle(next) + "】！");
            }
        }
    }

    private static void grantPirateProgress(ServerLevel l, UUID uid, int infamyGain, int bountyGain, int bootyGain, String counterKey) {
        if (l == null || uid == null) return;
        var camp = Campaign.get(l);
        var hero = camp.hero(uid);
        if (!isPirate(hero)) return;
        var pt = data(hero);
        double infMult = hasCode(l, 2) ? 1.30 : 1.0;
        double bootyMult = lootBonusMult(l, uid);
        int finalInf = Math.max(1, (int) Math.round(infamyGain * infMult));
        int finalBounty = Math.max(0, bountyGain);
        int finalBooty = Math.max(0, (int) Math.round(bootyGain * bootyMult));

        pt.putInt("infamy", Math.min(99999, pt.getInt("infamy") + finalInf));
        pt.putInt("bounty", Math.min(25000, pt.getInt("bounty") + finalBounty));
        pt.putInt("booty", Math.min(100000, pt.getInt("booty") + finalBooty));
        pt.putInt("unsharedLoot", Math.min(50000, pt.getInt("unsharedLoot") + finalBooty));
        if (counterKey != null && !counterKey.isEmpty()) {
            pt.putInt(counterKey, pt.getInt(counterKey) + 1);
        }
        var sp = l.getServer().getPlayerList().getPlayer(uid);
        syncAutoRank(l, sp, pt);
        camp.setDirty();
    }

    // ---- Gameplay Event Hooks ----

    static void onShipSunk(ServerLevel l, UUID attackerId, Keel sunkShip) {
        if (l == null || attackerId == null || sunkShip == null || !isPirate(l, attackerId)) return;
        if (sunkShip.tag.getBoolean("exercise") || sunkShip.tag.getBoolean("underConstruction")) return;
        boolean hunter = sunkShip.tag.hasUUID("pirateHunterOwner") && attackerId.equals(sunkShip.tag.getUUID("pirateHunterOwner"));
        boolean fellowPirate = !hunter && (sunkShip.pirate() || sunkShip.nation() == CORSAIR);
        boolean merchant = sunkShip.tag.getInt("kind") == 2;
        int tier = Salvage.shipTier(sunkShip);
        int inf = hunter ? 95 : fellowPirate ? 18 : (merchant ? 28 + tier * 14 : 34 + tier * 18);
        int bty = hunter ? 220 : fellowPirate ? 0 : (merchant ? 110 + tier * 55 : 140 + tier * 70);
        int loot = hunter ? 260 : fellowPirate ? 45 : (merchant ? 130 + tier * 75 : 95 + tier * 55);
        grantPirateProgress(l, attackerId, inf, bty, loot, "prizes");

        var sp = l.getServer().getPlayerList().getPlayer(attackerId);
        if (sp != null) {
            if (hunter) {
                msg(sp, "☠ 反杀皇家海盗猎人战舰「" + sunkShip.name() + "」！恶名 +" + inf
                    + "、黑市赃货 +" + loot + "银、悬赏 +" + bty + "银！");
                var nation = sunkShip.nation();
                if (nation != null && nation != WILD) {
                    int bpType = Armada.type(nation, tier >= 3 ? Armada.ShipClass.CRUISER : Armada.ShipClass.MEDIUM);
                    if (bpType >= 0 && ShipBlueprints.unlock(l, sp.getUUID(), bpType)) {
                        msg(sp, "📜 反杀皇家海盗猎人缴获绝密图纸：「" + ShipBlueprints.shipTitle(bpType) + "」！");
                    }
                }
            } else if (fellowPirate) {
                msg(sp, "☠ 海盗火并胜出：击沉「" + sunkShip.name() + "」，恶名 +" + inf + "、黑市赃货 +" + loot + "银（不增列国悬赏）。");
            } else {
                msg(sp, "☠ 海盗劫掠战果：击沉「" + sunkShip.name() + "」，恶名 +" + inf
                    + "、黑市赃货 +" + loot + "银（悬赏 +" + bty + "银）。");
            }
        }
    }

    static void onCrateLooted(ServerLevel l, ServerPlayer p, boolean merchant, int baseSilver) {
        if (l == null || p == null || !isPirate(l, p.getUUID())) return;
        int bonusBooty = Math.max(25, (int) Math.round(baseSilver * (merchant ? 0.45 : 0.30)));
        int inf = merchant ? 14 : 10;
        grantPirateProgress(l, p.getUUID(), inf, merchant ? 35 : 20, bonusBooty, "");
        msg(p, "☠ 海盗打捞加成：额外藏匿黑市赃货 +" + bonusBooty + "银、恶名 +" + inf + "！");
    }

    static void onDockPlundered(ServerLevel l, UUID uid, Site site, int baseLoot) {
        if (l == null || uid == null || site == null || !isPirate(l, uid)) return;
        int inf = site.capital() ? 130 : 75;
        int bty = site.capital() ? 420 : 240;
        int extraBooty = Math.max(120, (int) Math.round(baseLoot * 0.55));
        grantPirateProgress(l, uid, inf, bty, extraBooty, "plunders");
        var sp = l.getServer().getPlayerList().getPlayer(uid);
        if (sp != null) {
            msg(sp, "☠ 码头洗劫留名！恶名 +" + inf + "、黑市赃货 +" + extraBooty + "银、联合悬赏 +" + bty + "银！");
        }
    }

    static void onStealthTheft(ServerLevel l, ServerPlayer p, Site site, boolean highValueBlock) {
        if (l == null || p == null || !isPirate(l, p.getUUID())) return;
        int inf = highValueBlock ? 16 : 10;
        int loot = highValueBlock ? 65 : 42;
        grantPirateProgress(l, p.getUUID(), inf, highValueBlock ? 30 : 15, loot, "thefts");
        msg(p, "☠ 暗中顺手牵羊得手！黑市赃货 +" + loot + "银、恶名 +" + inf + "！");
    }

    // ---- Black-Market Economy: Fence Booty, Share Plunder, Bribe Bounty ----

    private static boolean canFenceHere(ServerLevel l, ServerPlayer p) {
        if (p.isCreative()) return true;
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(p.getBlockX(), p.getBlockZ());
        if (site == null) return false;
        var ctrl = WorldDirector.controlOf(l, chart, site);
        return ctrl.flag() == CORSAIR || ctrl.flag() == NEUTRAL || site.style() == CORSAIR || site.style() == NEUTRAL;
    }

    static boolean fenceBooty(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!isPirate(hero)) { msg(p, "你尚未踏上海盗之路。"); return false; }
        var pt = data(hero);
        int stash = pt.getInt("booty");
        if (stash <= 0) { msg(p, "你当前没有待销的黑市赃货。"); return false; }
        if (!canFenceHere(l, p)) {
            msg(p, "☠ 需前往「黑湾主城」或「自由港地下黑市」方可安全销赃！");
            return false;
        }
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(p.getBlockX(), p.getBlockZ());
        var ctrl = site == null ? null : WorldDirector.controlOf(l, chart, site);
        boolean atCorsair = ctrl != null && (ctrl.flag() == CORSAIR || site.style() == CORSAIR);
        double rate;
        if (atCorsair) {
            rate = rank(hero) >= 3 ? 1.15 : 1.00;
        } else {
            rate = hasCode(l, 1) ? 1.05 : 0.85;
        }
        int payout = Math.max(1, (int) Math.round(stash * rate));
        pt.putInt("booty", 0);
        Campaign.inc(hero, "silver", payout);
        camp.setDirty();
        l.playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 1.0f, 1.15f);
        msg(p, "💰 黑市销赃成交！以 " + (int) Math.round(rate * 100) + "% 汇率脱手全部赃货，实得银币 +" + payout + "！");
        return true;
    }

    static boolean sharePlunder(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!isPirate(hero)) { msg(p, "你尚未踏上海盗之路。"); return false; }
        var pt = data(hero);
        int unshared = pt.getInt("unsharedLoot");
        int cost = Math.max(60, Math.min(480, unshared / 4));
        if (!Campaign.pay(p, hero, cost)) return false;
        boolean equalShare = hasCode(l, 0);
        int moraleGain = equalShare ? 32 : 22;
        int loyaltyGain = equalShare ? 16 : 10;
        pt.putInt("unsharedLoot", 0);
        pt.putLong("frenzyUntil", l.getGameTime() + FRENZY_DURATION_TICKS);
        Campaign.addMorale(l, p.getUUID(), moraleGain);
        var list = Campaign.roster(hero);
        for (int i = 0; i < list.size(); i++) {
            var u = list.getCompound(i);
            u.putInt("loyalty", Math.min(100, u.getInt("loyalty") + loyaltyGain));
        }
        camp.setDirty();
        l.playSound(null, p.blockPosition(), SoundEvents.VILLAGER_CELEBRATE, SoundSource.PLAYERS, 1.0f, 1.05f);
        msg(p, "🍖 甲板豪气分赃（花费 " + cost + " 银）！全军士气 +" + moraleGain + "、全员忠诚 +" + loyaltyGain
            + "，并获得 5 分钟「☠ 劫掠狂热」炮战加速！");
        return true;
    }

    static boolean bribeBounty(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!isPirate(hero)) { msg(p, "你尚未踏上海盗之路。"); return false; }
        var pt = data(hero);
        int cur = pt.getInt("bounty");
        if (cur <= 0) { msg(p, "你当前没有联合悬赏金需要清洗。"); return false; }
        if (!canFenceHere(l, p)) {
            msg(p, "☠ 需在「黑湾」或「自由港」暗中联系密探方可清洗悬赏！");
            return false;
        }
        int cut = Math.min(cur, Math.max(300, cur / 2));
        int cost = Math.max(120, (int) Math.round(cut * 0.65));
        if (!Campaign.pay(p, hero, cost)) return false;
        pt.putInt("bounty", Math.max(0, cur - cut));
        camp.setDirty();
        l.playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 0.9f);
        msg(p, "🗝 已买通地下密探烧毁部分海捕文书（花费 " + cost + " 银），联合悬赏 -" + cut + " → 剩余 " + pt.getInt("bounty") + " 银！");
        return true;
    }

    static boolean retire(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!isPirate(hero)) { msg(p, "你当前并非海盗生涯。"); return false; }
        var pt = data(hero);
        int curBounty = pt.getInt("bounty");
        int washCost = p.isCreative() ? 0 : (int) Math.round(curBounty * 0.55);
        if (washCost > 0 && !Campaign.pay(p, hero, washCost)) {
            msg(p, "☠ 金盆洗手需先花 " + washCost + " 银币买断剩余悬赏文书！");
            return false;
        }
        vacateBlackBaySeats(l, p.getUUID(), pt);
        pt.putBoolean("active", false);
        pt.putBoolean("blackFlag", false);
        pt.putInt("bounty", 0);
        pt.putInt("infamy", pt.getInt("infamy") / 2);
        pt.putInt("unsharedLoot", 0);
        camp.setDirty();
        var realms = Realms.get(l);
        if (realms.faction(p.getUUID()) == CORSAIR) realms.leaveFaction(l, p);
        msg(p, "🕊 你已收起骷髅黑旗、金盆洗手，重回自由航行之路（已退让黑湾席位，恶名折半留存）。");
        return true;
    }

    // ---- Black Bay Trial-by-Combat: Warlord Seat & Pirate King Crown ----

    static boolean startDuel(ServerPlayer p, boolean kingDuel, int warlordIdx) {
        var l = p.serverLevel();
        if (!WorldDirector.ensureActionAllowed(p, WorldDirector.ActionKind.SPARRING)) return false;
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!isPirate(hero)) { msg(p, "☠ 需先踏上黑旗海盗之路方可发起黑湾夺位决斗！"); return false; }
        var pt = data(hero);
        int curRank = rank(hero);
        int curInf = infamy(hero);

        if (kingDuel) {
            if (curRank >= 4) { msg(p, "👑 你已是黑湾海盗王！"); return false; }
            if (!p.isCreative() && (curRank < 3 || curInf < RANK_INFAMY[4])) {
                msg(p, "👑 挑战现役海盗王需先成为「黑湾海盗将军」且恶名 ≥ " + RANK_INFAMY[4] + "（当前 " + curInf + "）！");
                return false;
            }
        } else {
            if (warlordIdx < 1 || warlordIdx > 5) return false;
            if (curRank >= 3) { msg(p, "⚔ 你已坐拥海盗将军席位，下一步可直接积累恶名挑战海盗王！"); return false; }
            if (!p.isCreative() && curInf < RANK_INFAMY[3]) {
                msg(p, "⚔ 挑战海盗将军夺位需恶名 ≥ " + RANK_INFAMY[3] + "（当前 " + curInf + "）！");
                return false;
            }
        }

        var chart = WorldChart.of(l.getSeed());
        Site blackBay = chart.capitals.stream().filter(s -> s.style() == CORSAIR).findFirst().orElse(null);
        Site here = chart.at(p.getBlockX(), p.getBlockZ());
        if (!p.isCreative() && (blackBay == null || here == null || !here.key().equals(blackBay.key()))) {
            msg(p, "☠ 黑湾夺位决斗必须在「黑湾主城」内当众发起！");
            return false;
        }
        String prefix = DUEL_PREFIX + p.getUUID() + ":";
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.level() == l && f.isAlive() && f.key.startsWith(prefix)) {
                msg(p, "⚔ 你已有一场正在进行的黑湾夺位决斗，请先击败场上的对手！");
                return false;
            }
        }

        var pol = Polity.get(l);
        Polity.Office office = kingDuel ? Polity.Office.RULER : switch (warlordIdx) {
            case 1 -> Polity.Office.WARLORD_1;
            case 2 -> Polity.Office.WARLORD_2;
            case 3 -> Polity.Office.WARLORD_3;
            case 4 -> Polity.Office.WARLORD_4;
            default -> Polity.Office.WARLORD_5;
        };
        var off = pol.officer(Polity.officerId(CORSAIR, office));
        String bossName = off != null ? off.name : (kingDuel ? "铁锚老王" : "黑旗将军");
        String bossTitle = kingDuel ? "黑湾海盗王" : (off != null ? off.title : ("海盗将军#" + warlordIdx));
        int path = off != null && Arcana.isOrthodox(off.mysticPath) ? off.mysticPath : Arcana.orthodoxPathFor(CORSAIR, warlordIdx * 97L + 13L);

        BlockPos spawn = Settlements.nearby(l, p.blockPosition().offset(6, 0, 0), 6);
        if (spawn == null) spawn = p.blockPosition().offset(4, 0, 0);

        var boss = new Folk(Folk.TYPE.get(), l);
        boss.site = here != null ? here : blackBay;
        boss.key = prefix + "boss";
        boss.home = spawn;
        boss.customTitle = bossTitle;
        boss.mystic = true;
        boss.mysticPath = path;
        boss.mysticTier = kingDuel ? 3 : 2;
        boss.dress(Folk.Job.BANDIT, CORSAIR, bossName, kingDuel ? 6 : 5, 0, l.getSeed() ^ (warlordIdx * 313L));
        boss.applyMysticPassives();
        boss.syncAura();
        boss.getPersistentData().putUUID("corsairDuelOwner", p.getUUID());
        boss.getPersistentData().putString("corsairDuelName", p.getScoreboardName());
        boss.getPersistentData().putBoolean("corsairDuelKing", kingDuel);
        boss.getPersistentData().putInt("corsairDuelSlot", warlordIdx);
        boss.getPersistentData().putLong("corsairDuelUntil", l.getGameTime() + 6000L);
        boss.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
        boss.setTarget(p);
        l.addFreshEntity(boss);

        // Summon 2 loyal Corsair bodyguards for spectacle
        for (int g = 0; g < 2; g++) {
            BlockPos gp = Settlements.nearby(l, spawn.offset(g == 0 ? -2 : 2, 0, 2), 4);
            if (gp == null) gp = spawn;
            var guard = new Folk(Folk.TYPE.get(), l);
            guard.site = boss.site;
            guard.key = prefix + "g" + g;
            guard.home = gp;
            guard.customTitle = kingDuel ? "海盗王亲卫" : "将军亲卫";
            guard.dress(Folk.Job.BANDIT, CORSAIR, Folk.identity(CORSAIR, l.getGameTime() + g * 41L), kingDuel ? 4 : 3, g, l.getGameTime() + g);
            guard.getPersistentData().putUUID("corsairDuelOwner", p.getUUID());
            guard.getPersistentData().putLong("corsairDuelUntil", l.getGameTime() + 6000L);
            guard.moveTo(gp.getX() + 0.5, gp.getY(), gp.getZ() + 0.5, 0, 0);
            guard.setTarget(p);
            l.addFreshEntity(guard);
        }

        ArcanaVfx.runeCircle(l, Vec3.atBottomCenterOf(spawn), 3.0, 8, 0xff4444);
        l.playSound(null, p.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 0.8f, 1.15f);
        msg(p, "⚔ 黑湾夺位决斗开打！「" + bossTitle + " · " + bossName + "」率亲卫迎战，击败首领即可夺其席位！");
        return true;
    }

    /** Handles defeat of a Corsair Warlord/King duel boss -> ascends player & updates Polity leadership! */
    static boolean onDuelEntityKilled(ServerLevel l, Folk f, Entity cause) {
        if (l == null || f == null || !f.key.startsWith(DUEL_PREFIX)) return false;
        var mem = f.getPersistentData();
        if (!f.key.endsWith(":boss") || !mem.hasUUID("corsairDuelOwner")) return true;
        UUID uid = mem.getUUID("corsairDuelOwner");
        boolean kingDuel = mem.getBoolean("corsairDuelKing");
        int slot = Math.clamp(mem.getInt("corsairDuelSlot"), 1, 5);

        // Dismiss remaining bodyguards from this duel cleanly
        String prefix = DUEL_PREFIX + uid + ":";
        for (var other : Folk.ALL_LIVE) {
            if (other != null && other != f && other.level() == l && other.key.startsWith(prefix)) other.discard();
        }

        var camp = Campaign.get(l);
        var hero = camp.hero(uid);
        var pt = data(hero);
        var sp = l.getServer().getPlayerList().getPlayer(uid);
        if (sp != null && (!sp.isAlive() || sp.serverLevel() != l)) return true;
        String savedName = mem.getString("corsairDuelName");
        String pName = sp != null ? sp.getScoreboardName() : (!savedName.isEmpty() ? savedName : "黑旗船长");
        var pol = Polity.get(l);

        if (kingDuel) {
            pt.putInt("rank", 4);
            pt.putInt("infamy", pt.getInt("infamy") + 250);
            Campaign.inc(hero, "silver", 1200);
            Campaign.inc(hero, "rep", 25);
            var ruler = pol.ruler(CORSAIR);
            if (ruler != null) {
                ruler.name = pName;
                pol.setDirty();
            }
            if (Realms.get(l).faction(uid) == null && sp != null) Realms.get(l).joinFaction(l, sp, CORSAIR);
            Colonies.telegraph(l, "黑湾易主", "惊天巨变！「" + pName + "」在黑湾决斗斩落前任海盗王，正式加冕为新任【黑湾海盗王】，执掌《黑湾海盗法典》与群盗舰队总攻令！", uid);
            if (sp != null) {
                l.playSound(null, sp.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.2f, 0.85f);
                msg(sp, "👑 你已击败旧王，正式加冕为【黑湾海盗王】！赏银 +1200，现可在海盗面板亲自改写《黑湾海盗法典》并号令黑湾主力舰队突袭敌港！");
            }
        } else {
            pt.putInt("rank", Math.max(3, pt.getInt("rank")));
            pt.putInt("warlordSlot", slot);
            pt.putInt("infamy", pt.getInt("infamy") + 140);
            Campaign.inc(hero, "silver", 600);
            Campaign.inc(hero, "rep", 12);
            var off = pol.officer(Polity.officerId(CORSAIR, warlordOffice(slot)));
            if (off != null) {
                off.name = pName;
                pol.setDirty();
            }
            Colonies.telegraph(l, "黑湾风云", "「" + pName + "」在黑湾血斗夺位，正式跻身黑湾五大【海盗将军】之列！", uid);
            if (sp != null) {
                l.playSound(null, sp.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.1f, 0.95f);
                msg(sp, "⚔ 夺位成功！你已成为【黑湾海盗将军】，赏银 +600，解锁黑湾销赃 115% 溢价、黑湾 85 折军需与挑战海盗王资格！");
            }
        }
        camp.setDirty();
        return true;
    }

    // ---- Pirate King Code Decrees & Pirate King Fleet Raid Orders ----

    static boolean setPirateCode(ServerPlayer p, int codeIdx) {
        var l = p.serverLevel();
        var hero = Campaign.get(l).hero(p.getUUID());
        if (!p.isCreative() && rank(hero) < 4) {
            msg(p, "👑 唯有「黑湾海盗王」有权改写并颁布《黑湾海盗法典》！");
            return false;
        }
        if (codeIdx < 0 || codeIdx >= Polity.PIRATE_CODES.length) return false;
        var pol = Polity.get(l);
        pol.pirateCodeIdx = codeIdx;
        pol.playerPirateCodeLocked = true;
        pol.setDirty();
        String codeName = Polity.PIRATE_CODES[codeIdx];
        Colonies.telegraph(l, "海盗法典", "海盗王「" + p.getScoreboardName() + "」颁布新版黑湾法典：" + codeName + "——" + CODE_EFFECTS[codeIdx], p.getUUID());
        l.playSound(null, p.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 1.0f, 0.9f);
        msg(p, "📜 已颁布法典 " + codeName + "（" + CODE_EFFECTS[codeIdx] + "），在位期间永久生效！");
        return true;
    }

    /** Strictly Pirate King (rank >= 4) supreme authority: dispatches an active Black Bay fleet to raid a chosen port! */
    static boolean orderFleetRaid(ServerPlayer p, String siteKey) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!p.isCreative() && rank(hero) < 4) {
            msg(p, "👑 唯有「黑湾海盗王」有权号令黑湾主力舰队突袭指定敌港！");
            return false;
        }
        var pt = data(hero);
        long now = l.getGameTime();
        if (!p.isCreative() && pt.contains("lastRaidOrderTick") && now - pt.getLong("lastRaidOrderTick") < RAID_ORDER_COOLDOWN_TICKS) {
            long remSec = (RAID_ORDER_COOLDOWN_TICKS - (now - pt.getLong("lastRaidOrderTick"))) / 20L;
            msg(p, "☠ 群盗舰队尚在整补集结中，还需等待 " + remSec + " 秒方可再次下达总攻令。");
            return false;
        }
        var chart = WorldChart.of(l.getSeed());
        Site target = Sieges.siteByKey(chart, siteKey);
        if (target == null || target.frontier() || Arcana.isSanctum(target) || target.style() == CORSAIR) {
            msg(p, "该目标不可被指派为黑湾劫掠目标。");
            return false;
        }
        var pol = Polity.get(l);
        var corsairs = pol.fleetsOf(CORSAIR);
        Polity.Fleet chosen = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (var fl : corsairs) {
            if (fl.status != Polity.FleetStatus.ACTIVE || fl.ships <= 0) continue;
            double d = Math.hypot(fl.x - target.x(), fl.z - target.z());
            if (d < bestDist) { bestDist = d; chosen = fl; }
        }
        if (chosen == null) {
            msg(p, "黑湾当前暂无可出动的活跃主力舰队。");
            return false;
        }
        chosen.mission = Polity.Mission.PIRATE_RAID;
        chosen.targetSite = target.key();
        chosen.targetX = target.x();
        chosen.targetZ = target.z();
        chosen.playerOrderUntil = WorldTime.now(l) + 36_000L;
        pol.setDirty();
        pt.putLong("lastRaidOrderTick", now);
        camp.setDirty();
        Colonies.telegraph(l, "黑旗突袭", "黑湾海盗王「" + p.getScoreboardName()
            + "」传下黑旗总攻令，黑湾「" + chosen.name + "」已转向奔袭「" + target.name() + "」码头区！", p.getUUID());
        msg(p, "👑 已号令黑湾「" + chosen.name + "」（" + chosen.ships + " 艘）奔赴「" + target.name() + "」展开码头劫掠！");
        return true;
    }

    // ---- World Tick: Disguise Recognition Risk, Royal Pirate Hunters, Duel Maintenance ----

    static void tick(ServerLevel l, Map<String, Folk> live, Set<String> active) {
        long now = l.getGameTime();
        var chart = WorldChart.of(l.getSeed());

        // 1. Maintain active Black Bay duel fighters cleanly (expire after 5 min or if player leaves/dies)
        for (var f : live.values()) {
            if (!f.key.startsWith(DUEL_PREFIX)) continue;
            var mem = f.getPersistentData();
            long until = mem.getLong("corsairDuelUntil");
            UUID ownerId = mem.hasUUID("corsairDuelOwner") ? mem.getUUID("corsairDuelOwner") : null;
            var sp = ownerId == null ? null : l.getServer().getPlayerList().getPlayer(ownerId);
            if (sp != null && sp.isAlive() && sp.serverLevel() == l && now < until && f.distanceToSqr(sp) <= 96 * 96) {
                active.add(f.key);
            } else if (f.key.endsWith(":boss") && sp != null && sp.isAlive() && sp.serverLevel() == l && !mem.getBoolean("abortNotified")) {
                mem.putBoolean("abortNotified", true);
                msg(sp, "☠ 黑湾夺位决斗因离场或超时而中止，对手已收兵退场。");
            }
        }

        if (now % 100 != 0) return;

        // 1b. Clean up expired/abandoned Royal Pirate Hunter warships so they never leak permanently in the world
        if (now % 200 == 0) {
            for (var s : Keel.all(l)) {
                if (s.tag.getBoolean("wreck") || !s.tag.hasUUID("pirateHunterOwner")) continue;
                long exp = s.tag.getLong("hunterExpires");
                UUID targetId = s.tag.getUUID("pirateHunterOwner");
                var owner = l.getServer().getPlayerList().getPlayer(targetId);
                boolean farFromOwner = owner == null || owner.serverLevel() != l || owner.position().distanceToSqr(s.position()) > 260.0 * 260.0;
                boolean anyoneNear = l.hasNearbyAlivePlayer(s.position().x, s.position().y, s.position().z, 140.0);
                if ((exp > 0L && now >= exp && !anyoneNear) || (farFromOwner && !anyoneNear)) {
                    s.tag.putBoolean("wreck", true);
                    s.tag.putLong("sunk", now - 2000L);
                    Campaign.get(l).setDirty();
                }
            }
        }

        var camp = Campaign.get(l);
        for (var p : l.players()) {
            if (!p.isAlive() || p.isCreative() || p.isSpectator()) continue;
            var hero = camp.hero(p.getUUID());
            if (!isPirate(hero)) continue;
            var pt = data(hero);
            int curBounty = pt.getInt("bounty");
            boolean blackFlag = pt.getBoolean("blackFlag");

            // 1c. Crew grumble reminder if captain hoards massive unshared loot without sharing plunder
            if (pt.getInt("unsharedLoot") >= 1200 && (!pt.contains("lastGrumbleTick") || now - pt.getLong("lastGrumbleTick") >= 6000L)) {
                pt.putLong("lastGrumbleTick", now);
                Campaign.addMorale(l, p.getUUID(), -3);
                camp.setDirty();
                msg(p, "☠ 船员嘀咕你长期独吞赃货（待分赃额 " + pt.getInt("unsharedLoot") + " 银），士气略降！请在海盗面板执行「甲板分赃」。");
            }

            // 2. Disguised-flag cover-blown risk in lawful ports when carrying a hefty bounty!
            if (!blackFlag && curBounty >= 400 && !RealEstate.isJailed(l, p.getUUID())) {
                Site site = chart.at(p.getBlockX(), p.getBlockZ());
                if (site != null && !site.frontier() && !Arcana.isSanctum(site)) {
                    var ctrl = WorldDirector.controlOf(l, chart, site);
                    boolean freePortExempt = ctrl.flag() == NEUTRAL && hasCode(l, 1);
                    if (ctrl.isNpcOwned() && ctrl.flag() != CORSAIR && ctrl.flag() != ASTRAL
                        && !freePortExempt && !RealEstate.isWantedAt(l, p.getUUID(), site)
                        && (!pt.contains("lastCoverCheckTick") || now - pt.getLong("lastCoverCheckTick") >= 200L)) {
                        pt.putLong("lastCoverCheckTick", now);
                        boolean guardClose = false;
                        for (var f : live.values()) {
                            if (RealEstate.regularGuard(f, site) && f.distanceToSqr(p) <= 14.0 * 14.0 && f.hasLineOfSight(p)) {
                                guardClose = true;
                                break;
                            }
                        }
                        if (guardClose) {
                            int detectPct = Math.clamp(8 + (curBounty - 400) / 80, 8, 42);
                            if (l.random.nextInt(100) < detectPct) {
                                RealEstate.declareCrime(l, p, site, -1, "高额海盗悬赏伪装被识破", false);
                                msg(p, "🚨 港口卫兵核对通缉画影识破了你的商船伪装！速速突围或前往自由港清洗悬赏！");
                            }
                        }
                    }
                }
            }

            // 3. Royal Pirate Hunter warship spawns in open sea when bounty >= 600
            if (now % 200 == 0 && curBounty >= 600
                && (!pt.contains("lastHunterTick") || now - pt.getLong("lastHunterTick") >= HUNTER_COOLDOWN_TICKS)) {
                maybeSpawnPirateHunter(l, p, chart, pt, curBounty, now);
            }
        }
    }

    private static void maybeSpawnPirateHunter(ServerLevel l, ServerPlayer p, WorldChart chart,
                                               CompoundTag pt, int curBounty, long now) {
        if (chart.at(p.getBlockX(), p.getBlockZ()) != null) return;
        if (chart.nearestPort(p.getX(), p.getZ(), 220.0) != null) return; // Strictly open sea, never jammed into harbors!
        Keel playerShip = null;
        for (var s : Keel.all(l)) {
            if (s.own(p) && !s.tag.getBoolean("wreck") && s.position().distanceToSqr(p.position()) <= 90 * 90) {
                playerShip = s;
                break;
            }
        }
        if (playerShip == null) return;
        int chance = Math.clamp(12 + (curBounty - 600) / 140, 12, 40);
        if (l.random.nextInt(100) >= chance) return;

        // Avoid crowding if a hunter is already chasing this player nearby
        for (var s : Keel.all(l)) {
            if (!s.tag.getBoolean("wreck") && s.tag.hasUUID("pirateHunterOwner")
                && p.getUUID().equals(s.tag.getUUID("pirateHunterOwner"))) return;
        }

        // Pick a surviving (non-extinct!) mainstream lawful nation to dispatch the hunter
        var aliveHunters = new ArrayList<HarborStyle>();
        for (var n : new HarborStyle[]{SOUTHERN, NORTHERN, SAKURA, SAFFRON, FOUNDRY, WINDMILL, LAGOON}) {
            if (!Commonwealth.extinct(l, n)) aliveHunters.add(n);
        }
        if (aliveHunters.isEmpty()) return;
        HarborStyle hunterNation = aliveHunters.get(l.random.nextInt(aliveHunters.size()));
        var shipClass = curBounty >= 2400 ? Armada.ShipClass.CRUISER : Armada.ShipClass.MEDIUM;
        int type = Armada.type(hunterNation, shipClass);
        if (type < 0 || Armada.plan(type) == null) return;
        var plan = new Slipway(type, 0, 0, 0, 0, 0);

        double ang = l.random.nextDouble() * Math.TAU;
        BlockPos origin = BlockPos.containing(p.getX() + Math.cos(ang) * 95.0, IslandLayout.SEA_LEVEL + 2, p.getZ() + Math.sin(ang) * 95.0);
        if (!l.hasChunkAt(origin) || !plan.issue(l, origin).isEmpty()) return;

        var hunter = plan.build(l, null, origin, 3, true);
        if (hunter == null) return;
        hunter.tag.putString("nation", hunterNation.getSerializedName());
        hunter.tag.putString("name", "皇家海盗猎人 · " + chart.nations.get(hunterNation).name());
        hunter.tag.putUUID("pirateHunterOwner", p.getUUID());
        hunter.tag.putLong("hunterExpires", now + 9600L);
        hunter.tag.putBoolean("auto", true);
        Navigation.order(hunter, "attack", playerShip.position().x, playerShip.position().z, playerShip.id);
        pt.putLong("lastHunterTick", now);
        Campaign.get(l).setDirty();
        msg(p, "🚨 联合海捕警报！「" + chart.nations.get(hunterNation).name()
            + "」派出皇家海盗猎人战舰追剿你的 " + curBounty + " 银悬赏（反杀可缴获军舰图纸与高额赃货）！");
    }

    // ---- UI & Command Routing ----

    static void open(ServerPlayer p) {
        var l = p.serverLevel();
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        var pt = data(hero);
        var realms = Realms.get(l);
        var pol = Polity.get(l);
        boolean active = isPirate(hero);
        int r = rank(hero);
        int inf = infamy(hero);
        int bty = bounty(hero);
        int stash = booty(hero);
        boolean blackFlag = pt.getBoolean("blackFlag");

        var v = new Bulletin("☠ 黑旗海盗之路 · " + (active ? rankTitle(r) : "未入黑旗"),
            active
                ? ("旗号:" + (blackFlag ? "☠骷髅黑旗" : "🏳伪装商旗") + " · 恶名 " + inf + " · 悬赏 " + bty + "银 · 待销赃货 " + stash + "银")
                : "与七国官僚体系截然不同：不看道德与封爵，凭恶名、黑旗劫掠、地下销赃与黑湾血斗称王！");

        if (!active) {
            v.addRow("☠ 宣誓踏上「黑旗海盗之路」（独行黑旗起家）",
                "立即升起黑旗：航速+12%、劫掠/打捞收益+35%，无需道德与门槛（须自由中立身）",
                "corsair start", 0xffff6f6f, -1, "启航", false);
            v.addRow("📖 玩法区别：为何海盗之路截然不同？",
                "①双旗自由切换(黑旗劫掠/商旗潜入) ②黑市销赃+甲板分赃 ③皇家悬赏猎人追剿 ④黑湾血斗夺将军/海盗王席位并改写《海盗法典》",
                "", 0xfff5ca7b, -1, "特色", false);
            v.addRow("返回航海手账 · U", "", "party", 0xff8ea6b5, -1, "返回", false);
            v.open(p);
            return;
        }

        int nextGoal = r < 4 ? RANK_INFAMY[r + 1] : RANK_INFAMY[4];
        int progPct = r >= 4 ? 100 : Math.clamp(inf * 100 / Math.max(1, nextGoal), 0, 100);
        v.addRow("☠ 当前位阶：" + rankTitle(r) + "（恶名 " + inf + (r < 4 ? "/" + nextGoal : " · 登峰造极") + "）",
            "劫船 " + pt.getInt("prizes") + " 次 · 洗劫码头 " + pt.getInt("plunders") + " 次 · 潜行行窃 " + pt.getInt("thefts") + " 次 · 当前法典：" + pol.pirateCode(),
            "", 0xffff6f6f, progPct, "Lv." + (r + 1), false);

        v.addRow(blackFlag ? "🏳 改挂商船伪装旗（走私/潜入模式）" : "☠ 升起骷髅黑旗（全面劫掠模式）",
            blackFlag ? "降旗潜入未交战港口补给/盗窃/销赃（高悬赏近卫兵有识破风险）"
                : "升旗航速 +12%、打捞/劫掠收益 +35%，各国舰船与岸炮将立即开火",
            "corsair flag", blackFlag ? 0xff70e2cc : 0xffff6f6f, -1, blackFlag ? "伪装" : "升黑旗", true);

        v.addRow("💰 黑市销赃（待销 " + stash + " 银）",
            "须在黑湾（100%/将军115%）或自由港（85%/休战令105%）一键折现",
            "corsair fence", 0xfff5ca7b, -1, stash + "银", true);

        int unshared = pt.getInt("unsharedLoot");
        int shareCost = Math.max(60, Math.min(480, unshared / 4));
        v.addRow("🍖 甲板分赃犒赏（" + shareCost + " 银）",
            "士气+22、忠诚+10、获5分钟炮战劫掠狂热（待分赃额 " + unshared + " 银）",
            "corsair share", 0xff5ce09b, -1, isFrenzyActive(l, p.getUUID()) ? "狂热中" : "分赃", true);

        int bribeCut = Math.min(bty, Math.max(300, bty / 2));
        int bribeCost = Math.max(120, (int) Math.round(bribeCut * 0.65));
        v.addRow("🗝 清洗联合悬赏（悬赏 " + bty + " 银）",
            bty > 0 ? ("在黑湾/自由港花 " + bribeCost + " 银买通密探消除 " + bribeCut + " 银悬赏") : "当前无联合悬赏金",
            bty > 0 ? "corsair bribe" : "", 0xffc69cff, -1, bty + "银", true);

        if (realms.faction(p.getUUID()) != CORSAIR) {
            v.addRow("🏴 正式加盟黑湾海盗议会",
                "恶名 ≥ 60 免条件入伙黑湾，享黑湾港船坞补给并可角逐海盗将军席位",
                "corsair joinbb", 0xffff9e5e, -1, "加盟", false);
        }

        // Trial-by-combat Warlord / Pirate King duels
        if (r < 3) {
            v.addRow("⚔ 挑战黑湾海盗将军夺位（需恶名 ≥ " + RANK_INFAMY[3] + "）",
                "任选黑湾五大海盗将军之一在主城血斗，胜出即夺其席位（享黑湾 115% 销赃与 85 折军需）！",
                "corsair warlords", 0xffffbd63, -1, inf >= RANK_INFAMY[3] ? "挑选对手" : "恶名不足", false);
        } else if (r == 3) {
            v.addRow("👑 挑战现役黑湾海盗王（需恶名 ≥ " + RANK_INFAMY[4] + "）",
                "在黑湾主城决斗旧王，胜出加冕海盗王，执掌《黑湾海盗法典》与群盗舰队总攻令！",
                "corsair duel_king", 0xfff5ca7b, -1, inf >= RANK_INFAMY[4] ? "决战" : "恶名不足", false);
        }

        if (r >= 4) {
            v.addRow("🏴‍☠️ 号令黑湾主力舰队突袭敌港（海盗王专属）",
                "指派一支活跃的黑湾主力舰队奔赴指定敌对港口展开码头劫掠",
                "corsair raidlist", 0xffff6f6f, -1, "总攻令", false);
            for (int i = 0; i < Polity.PIRATE_CODES.length; i++) {
                boolean curCode = pol.pirateCodeIdx == i;
                v.addRow((curCode ? "★ 现行法典 · " : "📜 颁布法典 · ") + Polity.PIRATE_CODES[i],
                    CODE_EFFECTS[i], curCode ? "" : ("corsair code " + i),
                    curCode ? 0xfff5ca7b : 0xff72b7e8, -1, curCode ? "生效中" : "颁布", false);
            }
        }

        v.addRow("🕊 金盆洗手（退出海盗之路）",
            bty > 0 ? ("买断剩余悬赏（约 " + (int) Math.round(bty * 0.55) + " 银）并收起黑旗") : "免费收起黑旗，回归自由航行",
            "corsair retire", 0xff8ea6b5, -1, "退出", false);
        v.addRow("返回航海手账 · U", "", "party", 0xff8ea6b5, -1, "返回", false);
        v.open(p);
    }

    private static void openWarlordTargets(ServerPlayer p) {
        var l = p.serverLevel();
        var pol = Polity.get(l);
        var v = new Bulletin("⚔ 选择要挑战的黑湾海盗将军", "须身处黑湾主城且恶名 ≥ " + RANK_INFAMY[3] + " · 胜出即取代其席位");
        for (int i = 1; i <= 5; i++) {
            var off = pol.officer(Polity.officerId(CORSAIR, warlordOffice(i)));
            String title = off != null ? off.title : ("海盗将军#" + i);
            String name = off != null ? off.name : "黑旗强豪";
            v.addRow("⚔ 挑战 · " + title + " " + name,
                "二阶非凡首领 + 2 名亲卫（独立决斗，黑湾其余守军不介入）",
                "corsair duel_warlord " + i, 0xffffbd63, -1, "席位#" + i, false);
        }
        v.addRow("返回黑旗海盗之路", "", "corsair open", 0xff8ea6b5, -1, "返回", false);
        v.open(p);
    }

    private static void openRaidTargets(ServerPlayer p) {
        var l = p.serverLevel();
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var v = new Bulletin("🏴‍☠️ 号令黑湾舰队 · 选择突袭港口", "指派最近一支活跃的黑湾海盗将军舰队奔袭该港码头区");
        for (var port : chart.ports()) {
            if (Arcana.isSanctum(port) || port.style() == CORSAIR) continue;
            var owner = realms.owner(chart, port);
            if (owner != null && owner.flag() == CORSAIR) continue;
            String ownerName = owner != null ? owner.name() : "直辖/无主港";
            v.addRow("☠ 突袭 · " + port.name(),
                "当前归属：" + ownerName + (port.capital() ? "（主城 · 战利品极丰）" : "（附属港）"),
                "corsair raid " + port.key(), port.capital() ? 0xffff6f6f : 0xffffbd63, -1, "派兵", false);
        }
        v.addRow("返回黑旗海盗之路", "", "corsair open", 0xff8ea6b5, -1, "返回", false);
        v.open(p);
    }

    static int route(ServerPlayer p, String[] a) {
        String verb = a.length > 1 ? a[1] : "open";
        var l = p.serverLevel();
        switch (verb) {
            case "open" -> { open(p); return 1; }
            case "start" -> {
                if (enroll(l, p, true)) { open(p); return 1; }
                return 0;
            }
            case "flag" -> {
                if (toggleFlag(p)) { open(p); return 1; }
                return 0;
            }
            case "fence" -> {
                if (fenceBooty(p)) { open(p); return 1; }
                return 0;
            }
            case "share" -> {
                if (sharePlunder(p)) { open(p); return 1; }
                return 0;
            }
            case "bribe" -> {
                if (bribeBounty(p)) { open(p); return 1; }
                return 0;
            }
            case "joinbb" -> {
                var hero = Campaign.get(l).hero(p.getUUID());
                if (!p.isCreative() && (!isPirate(hero) || infamy(hero) < 60)) {
                    msg(p, "☠ 需先踏上海盗之路且恶名 ≥ 60 方可免条件加盟黑湾！");
                    return 0;
                }
                // Temporarily ensure Realms.joinFaction accepts proven pirates cleanly
                var realms = Realms.get(l);
                if (realms.faction(p.getUUID()) == CORSAIR) { msg(p, "你已是黑湾一员。"); return 0; }
                if (!p.isCreative() && hero.getInt("honor") > -10 && hero.getInt("rep") < Reputation.nationRequirement(HarborStyle.CORSAIR)) {
                    Campaign.addHonor(l, p.getUUID(), -10 - hero.getInt("honor"));
                }
                if (realms.joinFaction(l, p, CORSAIR)) { open(p); return 1; }
                return 0;
            }
            case "warlords" -> { openWarlordTargets(p); return 1; }
            case "duel_warlord" -> {
                int slot = 1;
                if (a.length > 2) {
                    try { slot = Integer.parseInt(a[2]); } catch (NumberFormatException ignored) {}
                }
                return startDuel(p, false, slot) ? 1 : 0;
            }
            case "duel_king" -> {
                return startDuel(p, true, 0) ? 1 : 0;
            }
            case "code" -> {
                if (a.length < 3) return 0;
                int idx;
                try { idx = Integer.parseInt(a[2]); } catch (NumberFormatException ex) { return 0; }
                if (setPirateCode(p, idx)) { open(p); return 1; }
                return 0;
            }
            case "raidlist" -> { openRaidTargets(p); return 1; }
            case "raid" -> {
                if (a.length < 3) return 0;
                if (orderFleetRaid(p, a[2])) { open(p); return 1; }
                return 0;
            }
            case "retire" -> {
                if (retire(p)) { open(p); return 1; }
                return 0;
            }
            default -> { return 0; }
        }
    }
}
