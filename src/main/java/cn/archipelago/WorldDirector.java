package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Nation;
import cn.archipelago.WorldChart.Site;

import static cn.archipelago.IslandLayout.HarborStyle.*;

/**
 * 2.11.13 Higher-Dimensional Unified Cross-Module Coordinator & State Fusion Layer.
 *
 * Centralizes three cross-cutting invariants across Realms, Sieges, Gunnery, Polity, Commonwealth,
 * Settlements, CivicLife, Folk, RealEstate, Colonies, Tournaments, Sparring, Navigation & Admiralty:
 *  1. Authoritative Territorial Sovereignty & Symmetric Hostility Resolution (handling NPC Nations,
 *     Player-Conquered Fiefs, Frontier Colonies, Astral Sanctum, and Unclaimed Islands uniformly).
 *  2. Atomic Sovereignty Transition Cascades & Conquered-Fief Governance (purging defeated physical
 *     guards, repainting harbor flags, diverting hostile moored ships, settling daily fief taxes,
 *     reinforcing garrisons, and repairing coastal batteries).
 *  3. Player Exclusive-Activity Arbitration & Allegiance-Transition Lifecycle Hooks.
 */
final class WorldDirector {
    private WorldDirector() {}

    static final int FIEF_REINFORCE_SILVER = 120;
    static final int FIEF_REINFORCE_FOOD = 12;
    static final int FIEF_REINFORCE_GUARDS = 6;
    static final int FIEF_BATTERY_REPAIR_SILVER = 180;

    enum ControlKind {
        SANCTUM,
        NPC_NATION,
        PLAYER_FIEF,
        PLAYER_COLONY,
        UNCLAIMED
    }

    record SiteControl(
        ControlKind kind,
        Nation nation,
        HarborStyle flag,
        UUID playerOwner,
        HarborStyle dressStyle,
        String displayName,
        boolean lawless
    ) {
        boolean isPlayerOwned() {
            return kind == ControlKind.PLAYER_FIEF || kind == ControlKind.PLAYER_COLONY;
        }
        boolean isNpcOwned() {
            return kind == ControlKind.NPC_NATION || kind == ControlKind.SANCTUM;
        }
    }

    enum SiegeMode {
        BLOCKED,
        DEFEND,
        ANNEX_FOR_NATION,
        ANNEX_FOR_PLAYER,
        PIRATE_PLUNDER,
        ANTI_PIRATE_PURGE
    }

    record SiegePlan(
        SiegeMode mode,
        HarborStyle bannerStyle,
        boolean independentConquest,
        String attackerLabel,
        String blockReason
    ) {}

    enum ActionKind {
        TRAVEL_OR_RESCUE,
        EMBARK_OR_HELM,
        SIEGE_OR_CONQUEST,
        ARENA,
        SPARRING,
        ALLEGIANCE_CHANGE,
        COLONY_OR_ESTATE
    }

    // ---- 1. Authoritative Sovereignty & Hostility Matrix ----

    static SiteControl controlOf(ServerLevel l, WorldChart chart, Site site) {
        if (l == null || chart == null || site == null) {
            return new SiteControl(ControlKind.UNCLAIMED, null, null, null, NEUTRAL, "无主海域", true);
        }
        if (Arcana.isSanctum(site)) {
            var astral = chart.nations.get(ASTRAL);
            return new SiteControl(ControlKind.SANCTUM, astral, ASTRAL, null, ASTRAL,
                astral != null ? astral.name() : "天驱隐修会", false);
        }
        if (site.frontier()) {
            var colony = Colonies.get(l).colony(site.key());
            if (colony.hasUUID("owner") && colony.getInt("level") > 0) {
                UUID ownerId = colony.getUUID("owner");
                HarborStyle st = HarborStyle.CODEC.byName(colony.getString("style"), NEUTRAL);
                if (st == WILD) st = NEUTRAL;
                String name = colony.getString("name");
                if (name.isEmpty()) name = Realms.get(l).factionName(l, ownerId);
                return new SiteControl(ControlKind.PLAYER_COLONY, null, null, ownerId, st, name, false);
            }
            return new SiteControl(ControlKind.UNCLAIMED, null, null, null, NEUTRAL, "无主无人岛", true);
        }
        var realms = Realms.get(l);
        UUID playerOwner = realms.sitePlayerOwner(site);
        if (playerOwner != null) {
            HarborStyle fallback = site.resource() ? Outpost.palette(site.kind()) : site.style();
            HarborStyle banner = playerBannerStyle(l, playerOwner, fallback);
            String realmName = realms.isIndependent(playerOwner) ? realms.independentName(playerOwner) : "自立领地";
            return new SiteControl(ControlKind.PLAYER_FIEF, null, null, playerOwner, banner, realmName, false);
        }
        var nation = realms.owner(chart, site);
        if (nation != null) {
            return new SiteControl(ControlKind.NPC_NATION, nation, nation.flag(), null,
                nation.flag(), nation.name(), nation.flag() == CORSAIR);
        }
        HarborStyle fallback = site.resource() ? Outpost.palette(site.kind()) : site.style();
        if (fallback == null || fallback == WILD) fallback = NEUTRAL;
        return new SiteControl(ControlKind.UNCLAIMED, null, null, null, fallback,
            site.resource() ? "无主资源岛" : "无主据点", true);
    }

    /** Resolves a player's visual banner/uniform HarborStyle (never WILD) for flags, garrison uniforms & ship hulls. */
    static HarborStyle playerBannerStyle(ServerLevel l, UUID playerId, HarborStyle fallback) {
        HarborStyle safeFallback = (fallback != null && fallback != WILD) ? fallback : NEUTRAL;
        if (l == null || playerId == null) return safeFallback;
        var realms = Realms.get(l);
        var sworn = realms.faction(playerId);
        if (sworn != null && sworn != WILD) return sworn;
        var chart = WorldChart.of(l.getSeed());
        var colonies = Colonies.get(l);
        for (var f : chart.frontiers) {
            var c = colonies.colony(f.key());
            if (c.hasUUID("owner") && playerId.equals(c.getUUID("owner"))) {
                HarborStyle cs = HarborStyle.CODEC.byName(c.getString("style"), safeFallback);
                if (cs != WILD) return cs;
            }
        }
        var hero = Campaign.get(l).hero(playerId);
        if (Origin.chosen(hero)) {
            int ci = Math.clamp(hero.getInt("originCulture"), 0, Origin.CULTURES.size() - 1);
            HarborStyle os = Origin.CULTURES.get(ci).style();
            if (os != null && os != WILD) return os;
        }
        return safeFallback;
    }

    static boolean isSiteOwnedByPlayer(ServerLevel l, Site site, UUID playerId) {
        if (l == null || site == null || playerId == null) return false;
        if (site.frontier()) {
            var c = Colonies.get(l).colony(site.key());
            return c.hasUUID("owner") && playerId.equals(c.getUUID("owner"));
        }
        return playerId.equals(Realms.get(l).sitePlayerOwner(site));
    }

    /** Symmetric ship-vs-site hostility predicate governing coastal batteries, harbor alerts & naval AI. */
    static boolean isShipHostileToSite(ServerLevel l, WorldChart chart, Site site, Keel ship) {
        if (l == null || chart == null || site == null || ship == null) return false;
        if (ship.tag.getBoolean("wreck") || ship.tag.getBoolean("underConstruction") || ship.tag.getBoolean("exercise")) {
            return false;
        }
        SiteControl ctrl = controlOf(l, chart, site);
        var realms = Realms.get(l);
        var st = Sieges.get(l).siegeAt(site);
        if (ctrl.isNpcOwned()) {
            if (ship.pirate()) return ctrl.flag() != CORSAIR;
            if (ship.tag.hasUUID("owner")) {
                UUID shipOwner = ship.tag.getUUID("owner");
                if (realms.faction(shipOwner) == ctrl.flag()) return false;
                if (CorsairWay.isBlackFlagRaised(l, shipOwner) && ctrl.flag() != CORSAIR && ctrl.flag() != ASTRAL) return true;
                if (st != null && st.getCompound("attackers").contains(shipOwner.toString())) return true;
                return realms.playerHostileTo(l, shipOwner, ctrl.flag());
            }
            var sn = ship.nation();
            return sn != null && realms.hostileAtSea(ctrl.flag(), sn);
        }
        if (ctrl.isPlayerOwned()) {
            UUID lord = ctrl.playerOwner();
            if (ship.tag.hasUUID("owner")) {
                UUID shipOwner = ship.tag.getUUID("owner");
                if (lord.equals(shipOwner)) return false;
                if (st != null && st.getCompound("attackers").contains(shipOwner.toString())) return true;
                return RealEstate.isWantedAt(l, shipOwner, site);
            }
            if (ship.pirate() || ship.nation() == CORSAIR) return true;
            if (site.key().equals(ship.tag.getString("colonyRaidKey"))) return true;
            var sn = ship.nation();
            if (sn == null || sn == WILD) return false;
            if (st != null && !st.getBoolean("independentConquest")
                && sn.getSerializedName().equals(st.getString("attacker"))) {
                return true;
            }
            return realms.playerHostileTo(l, lord, sn);
        }
        return false;
    }

    /** True if Folk f is a local garrison guard, patrol, officer, lord, or sortie soldier defending site. */
    static boolean isLocalSiteDefender(Folk f, Site site) {
        return f != null && site != null && f.site != null && site.key().equals(f.site.key())
            && f.captain == null && !f.onDeck && f.job.armed() && f.job != Folk.Job.BANDIT
            && !Tournaments.isArenaFighter(f) && Contracts.sweepOwner(f) == null
            && !f.key.startsWith("landing:") && !f.key.startsWith("crime:")
            && !f.key.startsWith("piratebrawl:") && !f.key.startsWith(RealEstate.SHOP_STAFF_PREFIX)
            && !f.key.startsWith("colony:") && !f.key.startsWith("cgarrison:") && !f.key.startsWith("cpunitive:");
    }

    /**
     * Evaluates combat hostility when at least one participant is a local garrison defender of a Player-Conquered Fief.
     * Returns non-null Boolean to override legacy Nation-flag hostility (preventing conquered city guards from
     * inheriting their founder nation's uniform wars and attacking their own conquering player lord!).
     */
    static Boolean evaluatePlayerFiefHostility(ServerLevel l, Folk self, LivingEntity target) {
        if (l == null || self == null || target == null || !target.isAlive()) return null;
        var realms = Realms.get(l);
        if (self.site != null && isLocalSiteDefender(self, self.site)) {
            UUID lord = realms.sitePlayerOwner(self.site);
            if (lord != null) {
                return isHostileToPlayerFiefDefender(l, realms, self, self.site, lord, target);
            }
        }
        if (target instanceof Folk other && other.site != null && isLocalSiteDefender(other, other.site)) {
            UUID lord = realms.sitePlayerOwner(other.site);
            if (lord != null) {
                return isHostileToPlayerFiefDefender(l, realms, other, other.site, lord, self);
            }
        }
        return null;
    }

    private static boolean isHostileToPlayerFiefDefender(ServerLevel l, Realms realms, Folk defender,
                                                         Site site, UUID lord, LivingEntity target) {
        if (target instanceof Player p) {
            if (p.isCreative() || p.isSpectator() || lord.equals(p.getUUID())) return false;
            var st = Sieges.get(l).siegeAt(site);
            if (st != null && st.getCompound("attackers").contains(p.getUUID().toString())) return true;
            return RealEstate.regularGuard(defender, site)
                && RealEstate.isWantedAt(l, p.getUUID(), site)
                && site.equals(WorldChart.of(l.getSeed()).at(p.getBlockX(), p.getBlockZ()));
        }
        if (target instanceof Folk other) {
            if (other.job == Folk.Job.BANDIT || other.key.startsWith("landing:")) return true;
            if (isLocalSiteDefender(other, site)) return false;
            if (other.captain != null) {
                if (lord.equals(other.captain)) return false;
                var st = Sieges.get(l).siegeAt(site);
                return (st != null && st.getCompound("attackers").contains(other.captain.toString()))
                    || RealEstate.isWantedAt(l, other.captain, site);
            }
            if (!other.isCombatCapable()) return false;
            HarborStyle oa = other.allegiance(l);
            if (oa == CORSAIR) return true;
            var st = Sieges.get(l).siegeAt(site);
            if (st != null && !st.getBoolean("independentConquest")
                && oa != null && oa.getSerializedName().equals(st.getString("attacker"))) {
                return true;
            }
            return oa != null && realms.playerHostileTo(l, lord, oa);
        }
        if (Monsters.isMonster(target)) return true;
        return target instanceof Enemy && !(target instanceof Creeper);
    }

    /** True if an NPC nation is diplomatically eligible & hostile enough to assault or raid site. */
    static boolean isNationHostileToSite(ServerLevel l, WorldChart chart, HarborStyle nation, Site site) {
        if (l == null || chart == null || nation == null || nation == WILD || site == null || Arcana.isSanctum(site)) {
            return false;
        }
        SiteControl ctrl = controlOf(l, chart, site);
        var realms = Realms.get(l);
        return switch (ctrl.kind()) {
            case SANCTUM, PLAYER_COLONY -> false;
            case UNCLAIMED -> site.resource();
            case PLAYER_FIEF -> nation == CORSAIR || realms.playerAtWar(ctrl.playerOwner(), nation);
            case NPC_NATION -> ctrl.flag() != nation && (site.resource()
                ? realms.hostileAtSea(nation, ctrl.flag())
                : realms.atWar(nation, ctrl.flag()));
        };
    }

    // ---- 2. Unified Player Siege & Conquest Doctrine Arbiter ----

    static SiegePlan planPlayerSiege(ServerLevel l, ServerPlayer p, Site site, boolean explicit) {
        if (l == null || p == null || site == null || site.frontier()) {
            return new SiegePlan(SiegeMode.BLOCKED, NEUTRAL, false, "", "附近没有可攻占的城港或资源岛。");
        }
        if (explicit) {
            String block = blockingActivityReason(l, p, ActionKind.SIEGE_OR_CONQUEST);
            if (!block.isEmpty()) {
                return new SiegePlan(SiegeMode.BLOCKED, NEUTRAL, false, "", block);
            }
        }
        if (Arcana.isSanctum(site)) {
            return new SiegePlan(SiegeMode.BLOCKED, ASTRAL, false, "",
                "「" + site.name() + "」受天驱秘仪海阵庇护，无法发动攻城战。");
        }
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        SiteControl ctrl = controlOf(l, chart, site);
        UUID uid = p.getUUID();
        HarborStyle sworn = realms.faction(uid);
        var existing = Sieges.get(l).siegeAt(site);

        boolean ownFief = uid.equals(ctrl.playerOwner());
        boolean ownNationSite = sworn != null && ctrl.flag() == sworn;
        if (ownFief || ownNationSite) {
            if (existing != null) {
                return new SiegePlan(SiegeMode.DEFEND, ctrl.dressStyle(), ownFief, ctrl.displayName(), "");
            }
            return new SiegePlan(SiegeMode.BLOCKED, ctrl.dressStyle(), ownFief, ctrl.displayName(),
                "「" + site.name() + "」当前已归属己方阵营。");
        }

        // Allow peaceful/allied bystanders to take command of port defense against a third-party siege
        if (existing != null && !existing.getCompound("attackers").contains(uid.toString())
            && !(existing.hasUUID("leaderPlayer") && uid.equals(existing.getUUID("leaderPlayer")))) {
            boolean sameNpcAttacker = sworn != null && !existing.getBoolean("independentConquest")
                && sworn.getSerializedName().equals(existing.getString("attacker"));
            if (!sameNpcAttacker && ctrl.isNpcOwned() && !realms.playerAtWar(uid, ctrl.flag())) {
                return new SiegePlan(SiegeMode.DEFEND, ctrl.dressStyle(), false, ctrl.displayName(), "");
            }
        }

        SiegeMode mode;
        HarborStyle banner;
        boolean indep;
        String label;

        if (sworn == NEUTRAL || sworn == ASTRAL) {
            if (ctrl.flag() == CORSAIR) {
                mode = SiegeMode.ANTI_PIRATE_PURGE;
                banner = sworn;
                indep = false;
                label = chart.nations.get(sworn).name();
            } else {
                return new SiegePlan(SiegeMode.BLOCKED, sworn, false, "",
                    chart.nations.get(sworn).name() + "恪守中立不扩张信条，不吞并他国城池（可清剿海盗港口，或脱离势力自立后夺城）。");
            }
        } else if (sworn == CORSAIR) {
            banner = CORSAIR;
            indep = false;
            label = chart.nations.get(CORSAIR).name();
            mode = site.resource() ? SiegeMode.ANNEX_FOR_NATION : SiegeMode.PIRATE_PLUNDER;
        } else if (sworn != null && Polity.canConquerCities(sworn)) {
            mode = SiegeMode.ANNEX_FOR_NATION;
            banner = sworn;
            indep = false;
            label = chart.nations.get(sworn).name();
        } else if (sworn == null && !realms.isIndependent(uid) && CorsairWay.isBlackFlagRaised(l, uid)
            && !site.resource() && ctrl.flag() != CORSAIR) {
            mode = SiegeMode.PIRATE_PLUNDER;
            banner = CORSAIR;
            indep = false;
            label = p.getScoreboardName() + "黑旗队";
        } else {
            // Independent Lord OR Unaligned Free Captain -> personal conquest (auto-founds independent realm at victory!)
            mode = SiegeMode.ANNEX_FOR_PLAYER;
            banner = playerBannerStyle(l, uid, site.style() != WILD ? site.style() : NEUTRAL);
            indep = true;
            label = realms.isIndependent(uid) ? realms.independentName(uid) : (p.getScoreboardName() + "领");
        }

        if (existing != null) {
            boolean ownExisting = existing.getCompound("attackers").contains(uid.toString())
                || (existing.hasUUID("leaderPlayer") && uid.equals(existing.getUUID("leaderPlayer")));
            boolean alliedNpcExisting = !indep && !existing.getBoolean("independentConquest")
                && banner.getSerializedName().equals(existing.getString("attacker"))
                && existing.getBoolean("pirateRaid") == (mode == SiegeMode.PIRATE_PLUNDER);
            if (!ownExisting && !alliedNpcExisting) {
                return new SiegePlan(SiegeMode.BLOCKED, banner, indep, label,
                    "「" + site.name() + "」正处于另一方势力的攻城交战中。");
            }
        }
        return new SiegePlan(mode, banner, indep, label, "");
    }

    // ---- 3. Atomic Sovereignty Transition Cascades & Conquered-Fief Governance ----

    /** Ensures playerId has a registered independent realm name (auto-founding one if conquering as an unaligned captain). */
    static String ensureIndependentRealm(ServerLevel l, UUID playerId, String preferredName) {
        var realms = Realms.get(l);
        if (realms.isIndependent(playerId)) return realms.independentName(playerId);
        if (l.getPlayerByUUID(playerId) instanceof ServerPlayer sp) {
            String fallback = (preferredName == null || preferredName.isBlank())
                ? sp.getScoreboardName() + "领" : preferredName;
            realms.foundIndependentById(l, playerId, fallback, sp.getScoreboardName());
            return realms.independentName(playerId);
        }
        String fallback = (preferredName == null || preferredName.isBlank()) ? "自由自立领" : preferredName;
        return realms.foundIndependentById(l, playerId, fallback, "");
    }

    /** Initializes conquered-fief economy & purges old regime physical entities after site ownership changes. */
    static void afterSiteSovereigntyChanged(ServerLevel l, Site site, SiteControl oldCtrl) {
        if (l == null || site == null) return;
        var chart = WorldChart.of(l.getSeed());
        SiteControl nextCtrl = controlOf(l, chart, site);
        var camp = Campaign.get(l);
        var town = camp.town(site, l);
        if (nextCtrl.kind() == ControlKind.PLAYER_FIEF) {
            town.putLong("fiefLastDay", Exchange.tradingDay(l));
            camp.setDirty();
        }
        purgeStaleRegimeNpcs(l, site);
        Settlements.syncFlags(l, site);
        Sparring.abortAtSite(l, site, "城池政权更迭，切磋已中止。");
        RealEstate.recordBattleHeat(l, site, 25);
        divertHostileMooredShips(l, chart, site);

        if (oldCtrl != null && oldCtrl.kind() == ControlKind.PLAYER_FIEF
            && !Objects.equals(oldCtrl.playerOwner(), nextCtrl.playerOwner())) {
            var oldLord = l.getServer().getPlayerList().getPlayer(oldCtrl.playerOwner());
            if (oldLord != null) {
                Campaign.msg(oldLord, "⚠ 战报：你管辖的直辖领地「" + site.name() + "」已被「"
                    + nextCtrl.displayName() + "」攻陷易主！");
            }
        }
    }

    /** Immediately clears defeated physical garrison NPCs & respawn locks so the new sovereign's guards project cleanly. */
    static void purgeStaleRegimeNpcs(ServerLevel l, Site site) {
        if (l == null || site == null) return;
        var camp = Campaign.get(l);
        var respawn = Campaign.section(camp.root, "respawn");
        String slotPrefix = "c:" + site.key() + ":";
        String patrolPrefix = "civic:patrol:" + site.key() + ":";
        String sortiePrefix = "sortie:" + site.key() + ":";
        for (String rk : new ArrayList<>(respawn.getAllKeys())) {
            if (rk.startsWith(slotPrefix) || rk.startsWith(patrolPrefix)) {
                respawn.remove(rk);
            }
        }
        camp.setDirty();

        var stationedIds = new HashSet<String>();
        for (var o : Polity.get(l).stationedAt(site)) stationedIds.add("off:" + o.id);

        for (var f : new ArrayList<>(Folk.ALL_LIVE)) {
            if (f == null || f.level() != l || !f.isAlive() || f.captain != null || f.onDeck) continue;
            boolean atSite = (f.site != null && site.key().equals(f.site.key()))
                || f.key.startsWith(slotPrefix) || f.key.startsWith(patrolPrefix) || f.key.startsWith(sortiePrefix);
            if (!atSite) continue;
            if (f.key.startsWith(patrolPrefix) || f.key.startsWith(sortiePrefix)) {
                f.discard();
            } else if (f.key.startsWith("off:")) {
                if (!stationedIds.contains(f.key)) f.discard();
            } else if (f.job.armed() && f.job != Folk.Job.BANDIT && !Tournaments.isArenaFighter(f)) {
                f.discard();
            } else {
                f.setTarget(null);
                f.setLastHurtByMob(null);
            }
        }
        CivicLife.get(l).invalidateSiteAlert(site);
    }

    /** Orders any now-hostile moored NPC ships inside a newly conquered harbor to weigh anchor and depart seaward. */
    private static void divertHostileMooredShips(ServerLevel l, WorldChart chart, Site site) {
        for (var ship : Keel.all(l)) {
            if (ship.tag.hasUUID("owner") || ship.tag.getBoolean("wreck") || ship.tag.getBoolean("underConstruction")) continue;
            if (Math.hypot(ship.position().x - site.x(), ship.position().z - site.z()) > 195.0) continue;
            if (!isShipHostileToSite(l, chart, site, ship)) continue;
            ship.tag.remove("patrolRestUntil");
            ship.tag.remove("patrolBrakeUntil");
            double outX = site.dockX() + site.rotateX(0, 175);
            double outZ = site.landing() + site.rotateZ(0, 175);
            Navigation.order(ship, "go", outX, outZ, 0);
            HarborDispatch.beginDeparture(ship, chart, site);
        }
    }

    // ---- 4. Conquered-Fief Daily Economy, Garrison Reinforcement & UI ----

    static List<Site> playerConqueredSites(ServerLevel l, UUID playerId) {
        if (l == null || playerId == null) return List.of();
        var realms = Realms.get(l);
        var chart = WorldChart.of(l.getSeed());
        var out = new ArrayList<Site>();
        for (var s : chart.strategic) {
            if (playerId.equals(realms.sitePlayerOwner(s))) out.add(s);
        }
        return out;
    }

    static int fiefBaseGarrison(Site site) {
        return site.capital() ? 32 : site.resource() ? 10 : 18;
    }

    static int fiefMaxGarrison(Site site) {
        return site.capital() ? 64 : site.resource() ? 24 : 36;
    }

    static int fiefDailyTax(ServerLevel l, Site site) {
        int base = site.capital() ? 275 : site.resource() ? 95 : 155;
        double prosp = site.resource() ? 1.0 : RealEstate.tradeProsperity(l, site);
        boolean underSiege = Sieges.get(l).siegeAt(site) != null;
        int raw = (int) Math.round(base * prosp * (underSiege ? 0.45 : 1.0));
        return Math.max(35, raw);
    }

    static void settleConqueredFiefs(ServerLevel l) {
        var realms = Realms.get(l);
        var chart = WorldChart.of(l.getSeed());
        var camp = Campaign.get(l);
        long today = Exchange.tradingDay(l);
        boolean dirty = false;
        for (var site : chart.strategic) {
            UUID owner = realms.sitePlayerOwner(site);
            if (owner == null) continue;
            var town = camp.town(site, l);
            if (!town.contains("fiefLastDay")) {
                town.putLong("fiefLastDay", today);
                dirty = true;
                continue;
            }
            long last = town.getLong("fiefLastDay");
            if (today <= last) continue;
            long days = Math.min(14L, today - last);
            boolean siege = Sieges.get(l).siegeAt(site) != null;
            int daily = fiefDailyTax(l, site);
            for (long d = 0; d < days; d++) {
                long nextSilver = (long) town.getInt("fiefTreasury") + daily;
                town.putInt("fiefTreasury", (int) Math.min(Integer.MAX_VALUE, nextSilver));
                if (!siege) {
                    int baseCap = fiefBaseGarrison(site);
                    int curGuard = town.getInt("guard");
                    if (curGuard < baseCap) {
                        town.putInt("guard", Math.min(baseCap, curGuard + (site.capital() ? 3 : 2)));
                    }
                    if (site.resource()) {
                        town.putInt("fiefRations", Math.min(240, town.getInt("fiefRations") + 8));
                    }
                }
            }
            town.putLong("fiefLastDay", today);
            dirty = true;
        }
        if (dirty) camp.setDirty();
    }

    static boolean openFiefPanel(ServerPlayer p, String siteKey) {
        var l = p.serverLevel();
        var chart = WorldChart.of(l.getSeed());
        Site site = Sieges.siteByKey(chart, siteKey);
        if (site == null) {
            Campaign.msg(p, "未找到该城港或据点。");
            return false;
        }
        SiteControl ctrl = controlOf(l, chart, site);
        if (ctrl.kind() != ControlKind.PLAYER_FIEF || !p.getUUID().equals(ctrl.playerOwner())) {
            Campaign.msg(p, "该城池当前并非你的直辖占领领地。");
            return false;
        }
        settleConqueredFiefs(l);
        var town = Campaign.get(l).town(site, l);
        int guards = town.getInt("guard");
        int maxGuards = fiefMaxGarrison(site);
        int treasury = town.getInt("fiefTreasury");
        int rations = town.getInt("fiefRations");
        int intactBat = Sieges.intactBatteries(l, site);
        int totBat = Sieges.totalBatteries(site);
        var st = Sieges.get(l).siegeAt(site);

        String kindLabel = site.capital() ? "直辖主城" : site.resource() ? "直辖资源据点" : "直辖港镇";
        var view = new Bulletin("🏛 " + site.name() + " · " + kindLabel,
            ctrl.displayName() + " · 每日税赋 +" + fiefDailyTax(l, site) + " 银");
        view.add("城防与驻军", "驻军 " + guards + "/" + maxGuards
            + (totBat > 0 ? " · 岸防炮 " + intactBat + "/" + totBat : "")
            + (st != null ? " · ⚔ 正遭围攻(" + Math.round(st.getDouble("progress")) + "%)" : " · 城防稳固"), "");
        view.add("府库税赋", "待领税银 " + treasury + " 银"
            + (rations > 0 ? " · 据点军粮 " + rations + " 份" : ""), "");
        view.add("💰 领取府库税银" + (rations > 0 ? "与军粮" : ""),
            treasury > 0 || rations > 0 ? "全额转入随身银币与战团口粮" : "当前暂无待领税赋",
            "colony fief_collect " + site.key());
        if (guards < maxGuards) {
            view.add("🛡 增募城防驻军（+" + Math.min(FIEF_REINFORCE_GUARDS, maxGuards - guards) + " 人）",
                FIEF_REINFORCE_SILVER + " 银币 · " + FIEF_REINFORCE_FOOD + " 份口粮 · 强化抗攻城能力",
                "colony fief_reinforce " + site.key());
        }
        if (totBat > 0 && intactBat < totBat) {
            int broken = totBat - intactBat;
            view.add("🔧 加急抢修岸防炮台（" + broken + " 座）",
                (broken * FIEF_BATTERY_REPAIR_SILVER) + " 银币 · 非交战状态可立即恢复岸防火力",
                "colony fief_repairbat " + site.key());
        }
        if (!site.resource()) {
            view.add("🏠 本港房产与商铺总览", "领主在直辖城内免于通缉与私闯限制", "estate open");
        }
        view.add("返回自立领地总览", "", "colony open").open(p);
        return true;
    }

    static boolean handleFiefAction(ServerPlayer p, String action, String siteKey) {
        var l = p.serverLevel();
        if (!ensureActionAllowed(p, ActionKind.COLONY_OR_ESTATE)) return false;
        var chart = WorldChart.of(l.getSeed());
        Site site = Sieges.siteByKey(chart, siteKey);
        if (site == null || !p.getUUID().equals(Realms.get(l).sitePlayerOwner(site))) {
            Campaign.msg(p, "你并非该城池的直辖领主。");
            return false;
        }
        settleConqueredFiefs(l);
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        var town = camp.town(site, l);
        switch (action) {
            case "fief_view" -> {
                return openFiefPanel(p, siteKey);
            }
            case "fief_collect" -> {
                int silver = town.getInt("fiefTreasury");
                int rations = town.getInt("fiefRations");
                if (silver <= 0 && rations <= 0) {
                    Campaign.msg(p, "府库当前没有可领取的税银或军粮。");
                    return false;
                }
                if (silver > 0) {
                    int takeSilver = Math.min(silver, Integer.MAX_VALUE - hero.getInt("silver"));
                    Campaign.inc(hero, "silver", takeSilver);
                    town.putInt("fiefTreasury", silver - takeSilver);
                }
                if (rations > 0) {
                    Campaign.inc(hero, "food", rations);
                    town.putInt("fiefRations", 0);
                }
                camp.setDirty();
                Campaign.msg(p, "已领取「" + site.name() + "」税银 " + silver + " 银"
                    + (rations > 0 ? "、军粮 +" + rations : "") + "。");
                openFiefPanel(p, siteKey);
                return true;
            }
            case "fief_reinforce" -> {
                if (Sieges.get(l).siegeAt(site) != null) {
                    Campaign.msg(p, "「" + site.name() + "」正处于攻城交战中，无法临时征募驻军！");
                    return false;
                }
                int cur = town.getInt("guard");
                int max = fiefMaxGarrison(site);
                if (cur >= max) {
                    Campaign.msg(p, "「" + site.name() + "」城防驻军已达上限（" + max + " 人）。");
                    return false;
                }
                if (!p.isCreative()) {
                    if (hero.getInt("food") < FIEF_REINFORCE_FOOD) {
                        Campaign.msg(p, "战团口粮不足（需要 " + FIEF_REINFORCE_FOOD + " 份口粮）。");
                        return false;
                    }
                    if (!Campaign.pay(p, hero, FIEF_REINFORCE_SILVER)) return false;
                    Campaign.inc(hero, "food", -FIEF_REINFORCE_FOOD);
                }
                int next = Math.min(max, cur + FIEF_REINFORCE_GUARDS);
                town.putInt("guard", next);
                camp.setDirty();
                Campaign.msg(p, "🛡 「" + site.name() + "」已增编驻军至 " + next + "/" + max + " 人！");
                openFiefPanel(p, siteKey);
                return true;
            }
            case "fief_repairbat" -> {
                if (Sieges.get(l).siegeAt(site) != null) {
                    Campaign.msg(p, "「" + site.name() + "」正遭围攻，炮火下无法抢修岸防炮台！");
                    return false;
                }
                int tot = Sieges.totalBatteries(site);
                int intact = Sieges.intactBatteries(l, site);
                int broken = Math.max(0, tot - intact);
                if (broken == 0) {
                    Campaign.msg(p, "本港岸防炮台全部完好。");
                    return false;
                }
                int cost = broken * FIEF_BATTERY_REPAIR_SILVER;
                if (!Campaign.pay(p, hero, cost)) return false;
                Sieges.get(l).restoreAllBatteriesNow(site);
                for (var bp : Sieges.batteryPositions(site)) {
                    if (l.hasChunkAt(bp) && !l.getBlockState(bp).is(Rig.GUN.get())) {
                        l.setBlock(bp, Rig.GUN.get().defaultBlockState(), 3);
                    }
                }
                camp.setDirty();
                l.playSound(null, p.blockPosition(), SoundEvents.ANVIL_USE, SoundSource.BLOCKS, 0.9f, 1.05f);
                Campaign.msg(p, "🔧 已耗资 " + cost + " 银将「" + site.name() + "」全部岸防重炮修复归位！");
                openFiefPanel(p, siteKey);
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    // ---- 5. Unified Player Exclusive-Activity Arbiter & Lifecycle Hooks ----

    static boolean isRidingMerchantPassenger(ServerLevel l, UUID playerId) {
        if (l == null || playerId == null) return false;
        for (var s : Keel.all(l)) {
            if (!s.tag.getBoolean("wreck") && s.tag.hasUUID("passengerId")
                && playerId.equals(s.tag.getUUID("passengerId"))) {
                return true;
            }
        }
        return false;
    }

    static void clearMerchantPassenger(ServerLevel l, UUID playerId) {
        if (l == null || playerId == null) return;
        var campaign = Campaign.get(l);
        var ships = Keel.register(campaign);
        boolean changed = false;
        for (String key : ships.getAllKeys()) {
            var ship = ships.getCompound(key);
            if (ship.hasUUID("passengerId") && playerId.equals(ship.getUUID("passengerId"))) {
                ship.remove("passengerId");
                changed = true;
            }
        }
        if (changed) campaign.setDirty();
    }

    static String blockingActivityReason(ServerLevel l, ServerPlayer p, ActionKind kind) {
        if (l == null || p == null) return "状态无效。";
        if (!p.isAlive() || p.isSpectator()) return "当前状态无法执行该操作。";
        UUID uid = p.getUUID();
        if (RealEstate.isJailed(l, uid)) {
            return "⚖ 服刑期间无法执行此操作，请先按 J 保释或等待刑满释放。";
        }
        if (Tournaments.inActiveMatch(l, uid)) {
            if (kind != ActionKind.ARENA) {
                return "🏆 你正在竞技场比武对决中，请先完赛或退赛。";
            }
        }
        if (Tournaments.isWatchingBet(l, uid)) {
            if (kind != ActionKind.ARENA) {
                return "🎲 你正在竞技场看台观战赌斗，请先结算或离开看台。";
            }
        }
        if (Sparring.busy(p)) {
            if (kind != ActionKind.SPARRING) {
                return "⚔ 你正在与人切磋武艺，请先结束切磋。";
            }
        }
        if (WorldTime.inTransit(p) || (isRidingMerchantPassenger(l, uid)
            && (kind == ActionKind.ARENA || kind == ActionKind.SPARRING || kind == ActionKind.SIEGE_OR_CONQUEST))) {
            return "⛵ 你正在搭乘商船航行途中，请待靠岸或下船后再执行此操作。";
        }
        return "";
    }

    static boolean ensureActionAllowed(ServerPlayer p, ActionKind kind) {
        String reason = blockingActivityReason(p.serverLevel(), p, kind);
        if (!reason.isEmpty()) {
            Campaign.msg(p, reason);
            return false;
        }
        return true;
    }

    /** Cascades player allegiance changes (joinFaction / leaveFaction / foundIndependent / nation extinction) cleanly across modules. */
    static void onPlayerAllegianceChanged(ServerLevel l, UUID playerId, HarborStyle oldFaction,
                                          HarborStyle newFaction, boolean nowIndependent) {
        if (l == null || playerId == null) return;
        CorsairWay.onAllegianceChanged(l, playerId, oldFaction, newFaction, nowIndependent);
        var sieges = Sieges.get(l);
        var map = sieges.activeMap();
        var chart = WorldChart.of(l.getSeed());
        boolean dirty = false;
        for (String key : new ArrayList<>(map.getAllKeys())) {
            var st = map.getCompound(key);
            Site site = Sieges.siteByKey(chart, key);
            if (site == null) continue;
            var atkMap = st.getCompound("attackers");
            boolean wasLeader = st.hasUUID("leaderPlayer") && playerId.equals(st.getUUID("leaderPlayer"));
            boolean wasAttacker = atkMap.contains(playerId.toString());
            if (!wasLeader && !wasAttacker) continue;

            boolean indepSiege = st.getBoolean("independentConquest");
            HarborStyle atkFlag = HarborStyle.CODEC.byName(st.getString("attacker"));
            boolean compatible = (nowIndependent || newFaction == null)
                ? indepSiege
                : (!indepSiege && atkFlag == newFaction);
            if (compatible) continue;

            atkMap.remove(playerId.toString());
            if (wasLeader) st.remove("leaderPlayer");
            dirty = true;
            if (atkMap.isEmpty() && st.getString("fleetId").isEmpty()) {
                sieges.endSiege(l, site);
            }
        }
        if (dirty) sieges.setDirty();
    }

    /** Cascades player arrest cleanly across merchant voyages and solo player-only sieges. */
    static void onPlayerArrested(ServerLevel l, ServerPlayer p, Site site) {
        if (l == null || p == null) return;
        UUID uid = p.getUUID();
        clearMerchantPassenger(l, uid);
        var sieges = Sieges.get(l);
        var map = sieges.activeMap();
        var chart = WorldChart.of(l.getSeed());
        for (String key : new ArrayList<>(map.getAllKeys())) {
            var st = map.getCompound(key);
            var atkMap = st.getCompound("attackers");
            boolean wasLeader = st.hasUUID("leaderPlayer") && uid.equals(st.getUUID("leaderPlayer"));
            if (!wasLeader && !atkMap.contains(uid.toString())) continue;
            atkMap.remove(uid.toString());
            if (wasLeader) st.remove("leaderPlayer");
            sieges.setDirty();
            Site s = Sieges.siteByKey(chart, key);
            if (s != null && atkMap.isEmpty() && st.getString("fleetId").isEmpty()) {
                sieges.endSiege(l, s);
            }
        }
    }

    /** Periodic world-level invariant & fief-economy reconciliation tick (invoked from Settlements.tick). */
    static void tick(ServerLevel l) {
        long tick = l.getGameTime();
        if (tick % 100 == 0) {
            settleConqueredFiefs(l);
        }
        if (tick % 40 == 0) {
            for (var p : l.players()) {
                if (p.isSpectator() || !p.isAlive()) continue;
                if (RealEstate.isJailed(l, p.getUUID()) && isRidingMerchantPassenger(l, p.getUUID())) {
                    clearMerchantPassenger(l, p.getUUID());
                }
            }
        }
    }
}
