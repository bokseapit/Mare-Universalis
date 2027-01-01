package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.util.FakePlayer;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.MarketMath.Sector;

/**
 * Unified Two-Layer Island Siege & Conquest System:
 * 1. Unobserved Strategic Numerical Sieges: multi-cycle occupation time cost, fort attrition, relief fleet clashes,
 *    and 8 deterministic sudden battlefield contingencies (storms, magazine hits, breaches, fire-ships, mutinies,
 *    camp sickness, shock landings, militia rallies).
 * 2. Player-Participated Live Tactical Sieges: 3-dimensional combat judgement (shore battery suppression & naval
 *    control + garrison attrition & sortie counterattack + core plaza occupation hold) with live BossBar HUD.
 */
final class Sieges extends SavedData {
    private static final String SAVE_NAME = "archipelago_sieges";
    private static final Factory<Sieges> FACTORY = new Factory<>(Sieges::new, (t, r) -> new Sieges(t));
    static final double OBSERVE_RADIUS = 260.0;
    static final double HARBOR_RADIUS = 225.0;
    private static final long BATTERY_REPAIR_TICKS = 12_000L;

    enum StepOutcome { ONGOING, CONQUERED, REPELLED, OBSERVED }

    private static final Map<ServerLevel, Map<String, ServerBossEvent>> BARS = new WeakHashMap<>();

    final CompoundTag root;

    Sieges() { this(new CompoundTag()); }
    Sieges(CompoundTag t) { root = t; }

    static Sieges get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        return root.copy();
    }

    CompoundTag activeMap() {
        return Campaign.section(root, "sieges");
    }

    private CompoundTag batteryMap() {
        return Campaign.section(root, "batteries");
    }

    CompoundTag siegeAt(Site site) {
        if (site == null) return null;
        var map = activeMap();
        return map.contains(site.key(), Tag.TAG_COMPOUND) ? map.getCompound(site.key()) : null;
    }

    static List<Site> allSites(WorldChart chart) {
        return chart.strategic;
    }

    static Site siteNear(WorldChart chart, double x, double z, double maxDist) {
        Site best = null;
        double bestD = maxDist;
        for (var s : allSites(chart)) {
            double d = Math.hypot(x - s.x(), z - s.z());
            if (d <= bestD) {
                bestD = d;
                best = s;
            }
        }
        return best;
    }

    static Site siteByKey(WorldChart chart, String key) {
        return key == null ? null : chart.strategicByKey.get(key);
    }

    // ---- Shore Battery Positions, Bombardment Destruction & Infantry Spiking ----

    static List<BlockPos> batteryPositions(Site site) {
        if (site == null) return List.of();
        if (site.resource()) {
            // 2.0.0 Resource Fortress Islands (kind == 1) also have 2 operational seaward headland cannons!
            if (site.kind() != 1) return List.of();
            var list = new ArrayList<BlockPos>(2);
            for (int side : HarborPlan.SIDES) {
                list.add(new BlockPos(
                    site.x() + site.rotateX(side * 16, 85),
                    IslandLayout.PLAZA_Y + 2,
                    site.z() + site.rotateZ(side * 16, 85)));
            }
            return list;
        }
        var list = new ArrayList<BlockPos>(site.capital() ? 4 : 2);
        for (int side : HarborPlan.SIDES) {
            list.add(new BlockPos(
                site.x() + site.rotateX(side * Waterfront.batteryX(site), Waterfront.batteryZ(site)),
                IslandLayout.PLAZA_Y + Waterfront.batteryY(site),
                site.z() + site.rotateZ(side * Waterfront.batteryX(site), Waterfront.batteryZ(site))));
            if (site.capital()) {
                list.add(new BlockPos(
                    site.x() + site.rotateX(side * OuterCity.BATTERY_X, OuterCity.BATTERY_Z),
                    IslandLayout.PLAZA_Y + OuterCity.BATTERY_Y,
                    site.z() + site.rotateZ(side * OuterCity.BATTERY_X, OuterCity.BATTERY_Z)));
            }
        }
        return list;
    }

    static int totalBatteries(Site site) {
        if (site == null) return 0;
        if (site.resource()) return site.kind() == 1 ? 2 : 0;
        return site.capital() ? 4 : 2;
    }

    static boolean isBatteryDisabled(ServerLevel l, Site site, BlockPos pos) {
        if (site == null) return false;
        var s = get(l);
        var bMap = s.batteryMap();
        if (!bMap.contains(site.key(), Tag.TAG_COMPOUND)) return false;
        var portBats = bMap.getCompound(site.key());
        String key = Long.toString(pos.asLong());
        if (!portBats.contains(key, Tag.TAG_COMPOUND)) return false;
        var entry = portBats.getCompound(key);
        long until = entry.getLong("until");
        if (until <= 0L) return false;
        if (WorldTime.now(l) >= until) {
            portBats.remove(key);
            s.setDirty();
            return false;
        }
        return true;
    }

    static int intactBatteries(ServerLevel l, Site site) {
        var positions = batteryPositions(site);
        if (positions.isEmpty()) return 0;
        int intact = 0;
        for (var pos : positions) {
            if (isBatteryDisabled(l, site, pos)) continue;
            if (l.hasChunkAt(pos) && !l.getBlockState(pos).is(Rig.GUN.get())) continue;
            intact++;
        }
        return intact;
    }

    private void disableBattery(ServerLevel l, Site site, BlockPos pos, long duration, String reason,
                                ServerPlayer actor, UUID actorId, HarborStyle attackerFlag) {
        var portBats = Campaign.section(batteryMap(), site.key());
        String key = Long.toString(pos.asLong());
        var entry = Campaign.section(portBats, key);
        entry.putInt("hits", 2);
        entry.putLong("until", WorldTime.now(l) + duration);
        setDirty();

        Vec3 c = Vec3.atCenterOf(pos);
        l.sendParticles(ParticleTypes.EXPLOSION_EMITTER, c.x, c.y + 0.4, c.z, 1, 0, 0, 0, 0);
        l.sendParticles(ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, c.x, c.y + 0.8, c.z, 18, 0.45, 0.65, 0.45, 0.03);
        l.sendParticles(ParticleTypes.FLAME, c.x, c.y + 0.4, c.z, 20, 0.5, 0.4, 0.5, 0.12);
        l.playSound(null, pos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.BLOCKS, 2.0f, 0.72f);

        if (actor != null) ensurePlayerSiege(l, site, actor, false);
        var st = siegeAt(site);
        if (st != null) {
            var atk = HarborStyle.CODEC.byName(st.getString("attacker"));
            if (attackerFlag == null || atk == attackerFlag || actorId != null) {
                double gain = site.capital() ? 11.5 : 15.0;
                st.putDouble("progress", pressureGain(st.getDouble("progress"),gain));
                st.putDouble("fort", Math.max(0.0, st.getDouble("fort") - (site.capital() ? 22.0 : 32.0)));
                st.putLong("lastCombatTick", WorldTime.now(l));
                st.putString("lastEvent", reason);
                if (actorId != null) recordContribution(st, actorId, 15, true);
                setDirty();
            }
        }
        int rem = intactBatteries(l, site);
        int tot = totalBatteries(site);
        notifyNearby(l, site, "§c[攻城战报] §f" + reason + "！「" + site.name() + "」剩余岸防炮 " + rem + "/" + tot + " 座。");
    }

    static void onShellHitTerrain(ServerLevel l, Vec3 hit, int shell, Keel origin) {
        if (origin == null) return;
        var chart = WorldChart.of(l.getSeed());
        var port = siteNear(chart, hit.x, hit.z, 240.0);
        if (port == null || (port.resource() && port.kind() != 1) || Arcana.isSanctum(port)) return;
        var positions = batteryPositions(port);
        BlockPos matched = null;
        for (var bp : positions) {
            if (Vec3.atCenterOf(bp).distanceToSqr(hit) <= 4.6 * 4.6) {
                matched = bp;
                break;
            }
        }
        if (matched == null || isBatteryDisabled(l, port, matched)) return;

        var realms = Realms.get(l);
        var ctrl = WorldDirector.controlOf(l, chart, port);
        var defFlag = ctrl.flag();
        UUID fiefLord = ctrl.playerOwner();
        UUID ownerId = origin.tag.hasUUID("owner") ? origin.tag.getUUID("owner") : null;
        ServerPlayer player = ownerId != null && l.getPlayerByUUID(ownerId) instanceof ServerPlayer sp ? sp : null;
        HarborStyle atkFlag;
        if (ownerId != null) {
            if (ownerId.equals(fiefLord)) return; // Never bombard own conquered port's coastal batteries!
            var sworn = realms.faction(ownerId);
            if (defFlag != null && defFlag == sworn) return;
            if (player != null) {
                var plan = WorldDirector.planPlayerSiege(l, player, port, false);
                if (plan.mode() == WorldDirector.SiegeMode.BLOCKED || plan.mode() == WorldDirector.SiegeMode.DEFEND) return;
                atkFlag = plan.bannerStyle();
            } else {
                atkFlag = playerBanner(realms, ownerId);
            }
            if (defFlag != null && !realms.playerAtWar(ownerId, defFlag)) {
                if (player != null) realms.recordPlayerHostility(l, player, defFlag, -30, port.name(), "炮击岸防炮台");
                else if (sworn == null || !realms.hostileAtSea(sworn, defFlag)) return;
            }
        } else {
            atkFlag = origin.pirate() ? CORSAIR : origin.nation();
            if (atkFlag == null || !WorldDirector.isShipHostileToSite(l, chart, port, origin)) return;
        }

        var data = get(l);
        var portBats = Campaign.section(data.batteryMap(), port.key());
        var entry = Campaign.section(portBats, Long.toString(matched.asLong()));
        int dmg = shell == 4 ? 2 : 1;
        int hits = entry.getInt("hits") + dmg;
        entry.putInt("hits", hits);
        data.setDirty();
        if (hits >= 2) {
            data.disableBattery(l, port, matched, BATTERY_REPAIR_TICKS,
                "舰炮摧毁岸防炮阵地", player, ownerId, atkFlag);
        } else if (player != null) {
            Campaign.msg(player, "炮弹重创「" + port.name() + "」岸防炮台（再命中 1 发或使用爆炸弹即可彻底摧毁）！");
        }
    }

    static boolean trySpikeBatteryAt(ServerPlayer p, BlockPos clicked) {
        var l = p.serverLevel();
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator) || p.isSpectator() || !p.isAlive()) return false;
        if (clicked.distSqr(p.blockPosition()) > 49) return false;
        var chart = WorldChart.of(l.getSeed());
        var port = siteNear(chart, clicked.getX(), clicked.getZ(), 240.0);
        if (port == null || (port.resource() && port.kind() != 1) || Arcana.isSanctum(port)) return false;
        BlockPos battery = null;
        for (var bp : batteryPositions(port)) {
            if (bp.equals(clicked) || bp.distSqr(clicked) <= 4) {
                battery = bp;
                break;
            }
        }
        if (battery == null) return false;
        var realms = Realms.get(l);
        var ctrl = WorldDirector.controlOf(l, chart, port);
        if (p.getUUID().equals(ctrl.playerOwner())) return false; // Sovereign lord never self-spikes own battery!
        var plan = WorldDirector.planPlayerSiege(l, p, port, false);
        if (plan.mode() == WorldDirector.SiegeMode.BLOCKED || plan.mode() == WorldDirector.SiegeMode.DEFEND) return false;
        var sworn = realms.faction(p.getUUID());
        var existing = get(l).siegeAt(port);
        boolean activeAttacker = existing != null && existing.getCompound("attackers").contains(p.getUUID().toString());
        boolean hostile = activeAttacker
            || ctrl.kind() == WorldDirector.ControlKind.UNCLAIMED
            || (ctrl.flag() != null && (realms.playerHostileTo(l, p.getUUID(), ctrl.flag())
                || (sworn != null && realms.hostileAtSea(sworn, ctrl.flag()))))
            || (ctrl.playerOwner() != null && !p.getUUID().equals(ctrl.playerOwner()) && RealEstate.isWantedAt(l, p.getUUID(), port));
        if (!hostile) return false;
        if (isBatteryDisabled(l, port, battery)) {
            Campaign.msg(p, "该处岸防炮已被钉死瘫痪。");
            return true;
        }
        if (!p.isCreative()) {
            final BlockPos checkPos = battery;
            var guards = l.getEntitiesOfClass(Folk.class, new AABB(checkPos).inflate(7.5, 4.0, 7.5),
                f -> f.isAlive() && f.captain == null && f.job.armed() && f.site != null && f.site.key().equals(port.key()));
            if (!guards.isEmpty()) {
                Campaign.msg(p, "炮位旁仍有 " + guards.size() + " 名守军护卫，请先肃清炮台守军再钉死火炮！");
                return true;
            }
        }
        get(l).disableBattery(l, port, battery, BATTERY_REPAIR_TICKS,
            p.getScoreboardName() + "率部突袭钉死岸防重炮", p, p.getUUID(), plan.bannerStyle());
        return true;
    }

    void restoreAllBatteriesNow(Site site) {
        if (site != null) clearDisabledBatteries(site, 0L, 0L);
    }

    private void clearDisabledBatteries(Site site, long rebuildDelay, long now) {
        var bMap = batteryMap();
        if (!bMap.contains(site.key(), Tag.TAG_COMPOUND)) return;
        if (rebuildDelay <= 0L) {
            bMap.remove(site.key());
        } else {
            var portBats = bMap.getCompound(site.key());
            for (String k : portBats.getAllKeys()) {
                var e = portBats.getCompound(k);
                e.putLong("until", Math.min(e.getLong("until"), now + rebuildDelay));
            }
        }
        setDirty();
    }

    // ---- Observer Check & Strategic Relief Helper ----

    static boolean hasLiveObserver(ServerLevel l, Site site) {
        for (var p : l.players()) {
            if (p instanceof FakePlayer || WorldTime.inTransit(p) || p.isSpectator() || !p.isAlive()) continue;
            if (Math.hypot(p.getX() - site.x(), p.getZ() - site.z()) <= OBSERVE_RADIUS) return true;
        }
        return false;
    }

    static Site besiegedSiteOf(ServerLevel l, HarborStyle defender) {
        if (defender == null || defender == WILD) return null;
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var map = get(l).activeMap();
        Site best = null;
        double highest = -1.0;
        for (String key : map.getAllKeys()) {
            var st = map.getCompound(key);
            var site = siteByKey(chart, key);
            if (site == null) continue;
            var owner = realms.owner(chart, site);
            if (owner == null || owner.flag() != defender) continue;
            double score = st.getDouble("progress") + (site.capital() ? 50.0 : site.resource() ? 0.0 : 25.0);
            if (score > highest) {
                highest = score;
                best = site;
            }
        }
        return best;
    }

    static boolean contestedByOther(ServerLevel l, Site site, HarborStyle nation) {
        var st = get(l).siegeAt(site);
        if (st == null) return false;
        var atk = HarborStyle.CODEC.byName(st.getString("attacker"));
        return atk != null && atk != nation;
    }

    // ---- Layer 1: Unobserved Faction-vs-Faction Numerical Siege & Sudden Contingencies ----

    private record Contingency(String text, double progressDelta, double fortDrop,
                               int hullLoss, int troopLoss, int strLoss, int supplyCost, int guardDelta) {}

    static StepOutcome stepStrategicAssault(ServerLevel l, Polity polity, Polity.Fleet f, Site site, long now) {
        if (Arcana.isSanctum(site) || !Polity.canControl(f.nation, site)) return StepOutcome.REPELLED;
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var campaign = Campaign.get(l);
        var exchange = Exchange.get(l);
        var data = get(l);

        var ctrl = WorldDirector.controlOf(l, chart, site);
        var defender = ctrl.flag();
        if (defender == f.nation) {
            // The current owner arriving must not cancel a third party's attack.
            return StepOutcome.CONQUERED;
        }

        if(f.ships<=0 || f.troops<=0)return StepOutcome.REPELLED;
        var map = data.activeMap();
        var st = map.contains(site.key(), Tag.TAG_COMPOUND) ? map.getCompound(site.key()) : null;
        if (st != null) {
            var priorAtk = HarborStyle.CODEC.byName(st.getString("attacker"));
            if (priorAtk != f.nation || st.getBoolean("independentConquest")
                || (st.hasUUID("leaderPlayer") && realms.isIndependent(st.getUUID("leaderPlayer"))))
                return StepOutcome.REPELLED;
            String primary=st.getString("fleetId");
            if(!primary.isEmpty() && !primary.equals(f.id)
                && LandingCraft.assigned(polity.fleetById(primary),site,f.nation))return StepOutcome.ONGOING;
        }
        if (st == null) {
            st = new CompoundTag();
            st.putString("site", site.key());
            st.putString("attacker", f.nation.getSerializedName());
            st.putString("defender", defender == null ? "" : defender.getSerializedName());
            st.putString("fleetId", f.id);
            st.putDouble("progress", 0.0);
            st.putDouble("fort", 100.0);
            st.putInt("cycles", 0);
            st.putLong("startedTick", now);
            st.putLong("lastCombatTick", now);
            map.put(site.key(), st);
            data.setDirty();
            Tournaments.abortForSiege(l, site);
        } else {
            st.putString("fleetId", f.id);
            st.putString("defender", defender == null ? "" : defender.getSerializedName());
        }

        // Seamless handoff to live tactical siege when a player is observing or participating!
        if (hasLiveObserver(l, site)) {

            st.putLong("lastCombatTick", now);
            data.setDirty();
            return StepOutcome.OBSERVED;
        }

        if(st.contains("strategicTick") && st.getLong("strategicTick")==now)return StepOutcome.ONGOING;
        st.putLong("strategicTick",now);
        int cycles = st.getInt("cycles") + 1;
        st.putInt("cycles", cycles);
        double progress = st.getDouble("progress");
        double fort = st.contains("fort") ? st.getDouble("fort") : 100.0;

        var town = campaign.town(site, l);
        int guards = town.getInt("guard");
        var commander = polity.officer(f.commanderId);
        int cmd = commander == null ? 50 : commander.command;
        var pers = commander == null ? Polity.Personality.DEFENSIVE : commander.personality;

        // Supporting friendly fleets & defending garrison/relief fleets within 280 blocks
        double offense = fleetPower(f, cmd);
        for (var ally : polity.fleets()) {
            if (ally != f && ally.nation == f.nation && ally.status != Polity.FleetStatus.REBUILDING && ally.ships > 0
                && Math.hypot(ally.x - site.dockX(), ally.z - site.landing()) <= 260) {
                var ac = polity.officer(ally.commanderId);
                offense += fleetPower(ally, ac == null ? 50 : ac.command) * 0.65;
            }
        }
        if (f.nation == SOUTHERN) offense *= 1.15;
        else if (f.nation == FOUNDRY && !site.resource()) offense *= 1.12;
        else if (f.nation == CORSAIR && site.resource()) offense *= 1.12;

        var defenders = new ArrayList<Polity.Fleet>();
        double reliefPow = 0.0;
        if (defender != null) {
            for (var df : polity.fleets()) {
                boolean friendlyRelief = df.nation == defender
                    || realms.relation(df.nation, defender) == Realms.Relation.ALLY;
                if (friendlyRelief && df.status != Polity.FleetStatus.REBUILDING && df.ships > 0
                    && Math.hypot(df.x - site.dockX(), df.z - site.landing()) <= 280) {
                    defenders.add(df);
                    var dc = polity.officer(df.commanderId);
                    reliefPow += fleetPower(df, dc == null ? 50 : dc.command) * (df.nation == defender ? 1.0 : 0.85);
                }
            }
        }

        int fortBuildings = town.getInt("wall") * 14 + town.getInt("tower") * 16 + town.getInt("barracks") * 10;
        double baseFort = (site.capital() ? 115.0 : site.resource() ? 22.0 : 58.0) + fortBuildings;
        double effFort = baseFort * (0.30 + 0.70 * fort / 100.0);
        double guardPow = ctrl.kind() == WorldDirector.ControlKind.UNCLAIMED
            ? 18.0 : Polity.garrisonPower(ctrl.dressStyle(), guards * 1.35);
        double defense = Math.max(15.0, effFort + guardPow*(1-.055*st.getInt("hunger")) + reliefPow);
        offense*=1-Commonwealth.wear(l,f.nation)*.002;

        var rng = new Random(SeaTerrain.mix(chart.seed ^ now, f.id.hashCode(), site.key().hashCode() + cycles * 31));
        int[] goods = Polity.islandGoodsFor(site);
        var impacts = new ArrayList<Exchange.CorpImpact>();

        // Overwhelming Blitz Overrun: massive full-strength flagship armada vs tiny unreinforced resource outpost
        if (site.resource() && cycles == 1 && f.ships>=3 && f.strength>=45 && polity.ledger(f.nation).supplies>=22 && defenders.isEmpty() && offense >= defense * 4.2 && f.troops >= 100) {
            polity.ledger(f.nation).change(75, -22, 0, 0);
            f.suffer(defender != null && rng.nextBoolean() ? 1 : 0, 8 + rng.nextInt(7), 10);
            if (defender != null) {
                int losses = Math.min(guards, 18);
                polity.ledger(defender).change(-110, -65, 0, 0);
                town.putInt("guard", Math.max(0, guards - losses));
                addNationalImpacts(exchange, impacts, defender, -0.065, -220, "monthWars");
            }
            finishStrategicConquest(l, chart, realms, campaign, exchange, polity, f, site, defender, town, impacts, goods, "");
            data.endSiege(l, site);
            return StepOutcome.CONQUERED;
        }

        // Multi-cycle occupation progression with time cost & sudden battlefield contingencies
        double baseStep = site.capital() ? 19.5 : site.resource() ? 45.0 : 29.0;
        double atkRoll = 0.86 + rng.nextDouble() * 0.28;
        double defRoll = 0.86 + rng.nextDouble() * 0.28;
        double ratio = (offense * atkRoll) / (defense * defRoll);

        double delta;
        if (ratio >= 0.75) {
            delta = baseStep * Mth.clamp(ratio, 0.45, 1.65)
                - (reliefPow > 0 ? 13.0 * Mth.clamp(reliefPow / Math.max(45.0, offense), 0.0, 1.5) : 0.0);
        } else {
            delta = -14.0 * (1.0 - ratio) - (reliefPow > 0 ? 9.0 : 4.0);
        }
        double fortDrop = Mth.clamp(11.0 + f.ships * 1.6 + (f.nation == FOUNDRY ? 9.0 : 0.0), 8.0, 30.0);

        Contingency event = rollContingency(l, polity, f, site, defender, town, cmd, pers, fort, cycles, now, rng);
        int hullLoss = ratio < 0.75 ? 1 : (defender != null && rng.nextInt(4) == 0 ? 1 : 0);
        int troopLoss = (ratio < 0.75 ? 10 : 5) + rng.nextInt(6);
        int strLoss = (ratio < 0.75 ? 15 : 8) + rng.nextInt(6);
        int supplyCost = 14 + f.ships * 2;
        int guardDelta = -Math.max(2, (int) Math.round((site.capital() ? 9 : site.resource() ? 4 : 6) * Mth.clamp(ratio, 0.4, 1.6)));

        String eventNote = "";
        if (event != null) {
            delta += event.progressDelta();
            fortDrop += event.fortDrop();
            hullLoss += event.hullLoss();
            troopLoss += event.troopLoss();
            strLoss += event.strLoss();
            supplyCost += event.supplyCost();
            guardDelta += event.guardDelta();
            eventNote = event.text();
            st.putString("lastEvent", eventNote);
        }

        // Supply starvation check for besiegers
        var atkLedger = polity.ledger(f.nation);
        if (atkLedger.supplies < supplyCost) {
            delta -= 18.0;
            strLoss += 12;
            eventNote = "攻城舰队军需断绝，士气大跌";
            st.putString("lastEvent", eventNote);
        }
        atkLedger.change(0, -Math.min(atkLedger.supplies, supplyCost), 0, 0);
        f.suffer(hullLoss, troopLoss, strLoss);

        if (defender != null) {
            int nextGuard = Math.clamp(guards + guardDelta, 0, site.capital() ? 140 : 90);
            if(nextGuard>guards)nextGuard=guards+Commonwealth.transfer(l,defender,nextGuard-guards);
            town.putInt("guard", nextGuard);
            polity.ledger(defender).change(0, -Math.min(30, 10 + cycles * 3), 0, 0);
            for (var df : defenders) {
                df.suffer(ratio > 1.15 && rng.nextInt(3) == 0 ? 1 : 0, 5 + rng.nextInt(6), 8 + rng.nextInt(8));
            }
        } else {
            town.putInt("guard", Math.max(0, guards + guardDelta));
        }
        campaign.setDirty();

        fort = Mth.clamp(fort - fortDrop, 0.0, 100.0);
        double prevProgress = st.getDouble("progress");
        progress = Mth.clamp(progress + delta, 0.0, 100.0);
        int stalled = Math.abs(progress - prevProgress) < 3.5 ? st.getInt("stalled") + 1 : 0;
        st.putInt("stalled", stalled);
        // 1.3.0 Siege Stalemate Breaker: prevent endless deadlocked sieges after 5 stalled cycles!
        if (stalled >= 5 && progress < 100.0) progress = 0.0;
        if(town.getInt("guard")>guardBreachLimit(site))progress=Math.min(79,progress);
        st.putDouble("fort", fort);
        st.putDouble("progress", progress);
        st.putLong("lastCombatTick", now);
        data.setDirty();

        String formation = polity.formationName(f);
        String suffix = eventNote.isEmpty() ? "" : "（突发：" + eventNote + "）";

        // 1. Victory after completing occupation progress
        if (progress >= 100.0 && !f.depleted() && f.troops>=10) {
            atkLedger.change(site.capital() ? 220 : site.resource() ? 75 : 130, 0, 0, 0);
            if (defender != null) {
                polity.ledger(defender).change(site.capital() ? -240 : -110, -55, 0, 0);
                addNationalImpacts(exchange, impacts, defender, site.capital() ? -0.10 : -0.065, -220, "monthWars");
            }
            finishStrategicConquest(l, chart, realms, campaign, exchange, polity, f, site, defender, town, impacts, goods, suffix);
            data.endSiege(l, site);
            return StepOutcome.CONQUERED;
        }

        // 2. Repelled / Siege Broken
        if (f.depleted() || f.troops < 10 || (progress <= 0.0 && cycles >= 2) || (atkLedger.supplies == 0 && progress < 72.0)) {
            if (defender != null) addNationalImpacts(exchange, impacts, defender, 0.022, 65, "monthWars");
            addNationalImpacts(exchange, impacts, f.nation, -0.038, -145, "monthWars");
            String defName = defender != null && chart.nations.get(defender) != null
                ? chart.nations.get(defender).name() : ctrl.displayName();
            String reason = !defenders.isEmpty() && ratio < 0.9
                ? "遭" + defName + "援军舰队内外夹击溃退"
                : "围攻 " + cycles + " 轮久攻不下、兵疲粮尽撤围";
            exchange.pushNews(l, "战报", "【解围】" + formation + "进攻" + site.name() + reason + suffix + "。",
                impacts, goods, 0.018, true);
            data.endSiege(l, site);
            return StepOutcome.REPELLED;
        }

        // 3. Ongoing multi-stage siege dispatch
        if (cycles == 1 || !eventNote.isEmpty() || !defenders.isEmpty()) {
            String stage = stageLabel(progress);
            String reliefTag = !defenders.isEmpty() ? "，守方舰队赶赴交战" : "";
            addNationalImpacts(exchange, impacts, f.nation, 0.008, 35, "monthWars");
            if (defender != null) addNationalImpacts(exchange, impacts, defender, -0.012, -45, "monthWars");
            exchange.pushNews(l, "战报", "【攻城】" + formation + "围攻" + site.name()
                + "〔" + stage + " " + Math.round(progress) + "%〕" + reliefTag + suffix + "。",
                impacts, goods, 0.02, cycles == 1);
        }
        return StepOutcome.ONGOING;
    }

    private static double fleetPower(Polity.Fleet f, int cmd) {
        return (f.ships * 14.0 + f.troops * 0.55 + cmd * 0.6) * (0.55 + 0.45 * f.strength / 100.0);
    }

    private static Contingency rollContingency(ServerLevel l, Polity polity, Polity.Fleet f, Site site,
                                               HarborStyle defender, CompoundTag town, int cmd,
                                               Polity.Personality pers, double fort, int cycles, long now, Random rng) {
        if (rng.nextDouble() > 0.68) return null;
        double wind = Wind.force(now);
        boolean stormBias = (wind >= 1.18 || l.isThundering()) && rng.nextInt(3) == 0;
        int pick = stormBias ? 0 : rng.nextInt(8);
        return switch (pick) {
            case 0 -> new Contingency("狂风巨浪掀翻抢滩登陆艇", -12.5, 0.0, 0, 5, 7, 6, 0);
            case 1 -> !site.resource() && fort >= 30
                ? new Contingency("岸防重炮命中攻城舰弹药舱", -11.5, 0.0, rng.nextInt(3) == 0 ? 1 : 0, 4, 10, 0, 0)
                : new Contingency("暗礁搁浅延误抢滩梯队", -9.5, 0.0, 0, 3, 6, 4, 0);
            case 2 -> {
                double bonus = f.nation == FOUNDRY || cmd >= 76 ? 23.0 : 17.5;
                yield new Contingency("重炮齐射引爆守军火药库，城防崩裂", bonus, 26.0, 0, 0, 0, 4, -6);
            }
            case 3 -> {
                if (defender == null) yield new Contingency("滩头流沙阻碍重炮推进", -8.0, 0.0, 0, 2, 4, 6, 0);
                if (cmd >= 76 && (pers == Polity.Personality.OPPORTUNISTIC || pers == Polity.Personality.DEFENSIVE)) {
                    yield new Contingency("统帅识破守军夜袭火船，反烧敌港栈桥", 15.0, 14.0, 0, 0, 0, 0, -4);
                }
                yield new Contingency("守军趁夜顺风施放火船焚烧围城船队", -11.5, 0.0, 0, 3, 10, 14, 0);
            }
            case 4 -> {
                boolean weakDef = defender != null && (polity.ledger(defender).stance == Polity.Stance.AUSTERITY
                    || town.getInt("grain") < 55 || cycles >= 4);
                if (weakDef) {
                    int desert = Math.max(3, town.getInt("guard") / 4);
                    yield new Contingency("城中粮饷匮乏，守军哗变开闸献门", 24.0, 22.0, 0, 0, 0, 0, -desert);
                }
                yield new Contingency("随军向导觅得隐秘登陆小径，奇袭侧翼", 14.5, 10.0, 0, 0, 0, 0, -3);
            }
            case 5 -> new Contingency("久雨湿热引发军中瘴疫，火药受潮", -10.0, 0.0, 0, 6, 6, 16, 0);
            case 6 -> {
                double shock = f.nation == SOUTHERN || pers == Polity.Personality.AGGRESSIVE ? 20.0 : 15.0;
                yield new Contingency("精锐敢死队冒死先登夺取码头石垒", shock, 14.0, 0, 5, 4, 4, -4);
            }
            default -> !site.resource() && town.getInt("pop") >= 120
                ? new Contingency("城中商民组建义勇民团修筑街垒协防", defender == NORTHERN ? -14.0 : -10.5, -8.0, 0, 2, 3, 0, 6)
                : new Contingency("守军依托险要地形设伏阻击登陆兵", -9.0, 0.0, 0, 4, 4, 0, 0);
        };
    }

    private static void finishStrategicConquest(ServerLevel l, WorldChart chart, Realms realms, Campaign campaign,
                                                Exchange exchange, Polity polity, Polity.Fleet f, Site site,
                                                HarborStyle defender, CompoundTag town,
                                                List<Exchange.CorpImpact> impacts, int[] goods, String suffix) {
        var n = f.nation;
        realms.transfer(site, chart.nations.get(n));
        if (defender != null) realms.adjustFactionStanding(n, defender, -25);
        int occupation = occupation(site,f.troops);
        f.troops = Math.max(0, f.troops - occupation);
        town.putInt("guard", occupation);

        Polity.onCityConquered(l, site, defender, n);
        addNationalImpacts(exchange, impacts, n, site.capital() ? 0.08 : 0.052, site.capital() ? 320 : 190, "monthWars");
        campaign.setDirty();
        if (!site.resource() && defender != null) exchange.checkNationDelisting(l, defender);
        for (int g : goods) {
            var gt = exchange.root.getList("goods", 10).getCompound(g);
            gt.putDouble("demand", gt.getDouble("demand") + 45.0);
        }
        get(l).clearDisabledBatteries(site, 2400L, WorldTime.now(l));
        exchange.pushNews(l, site.resource() ? "资源" : "政局",
            polity.formationName(f) + "夺取" + site.name() + "，现由" + chart.nations.get(n).name() + "管辖" + suffix + "。",
            impacts, goods, site.capital() ? 0.065 : 0.045, true);
    }

    private static void addNationalImpacts(Exchange exchange, List<Exchange.CorpImpact> impacts,
                                           HarborStyle n, double shock, double revenue, String counter) {
        if (n == null || n == WILD) return;
        var matching = exchange.listedCorps().stream().filter(c -> c.nation == n).toList();
        if (matching.isEmpty()) return;
        for (var corp : matching) {
            impacts.add(new Exchange.CorpImpact(corp.id, shock, revenue / matching.size(), counter));
        }
    }

    static void cleanupOrphaned(ServerLevel l, Polity polity) {
        var data = get(l);
        var map = data.activeMap();
        if (map.isEmpty()) return;
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        long now = WorldTime.now(l);
        var toEnd = new ArrayList<Site>();
        for (String key : new ArrayList<>(map.getAllKeys())) {
            var st = map.getCompound(key);
            var site = siteByKey(chart, key);
            if (site == null) {
                map.remove(key);
                data.setDirty();
                continue;
            }
            var atk = HarborStyle.CODEC.byName(st.getString("attacker"));
            var ctrl = WorldDirector.controlOf(l, chart, site);
            var def = ctrl.flag();
            boolean indep = st.getBoolean("independentConquest")
                || (st.hasUUID("leaderPlayer") && realms.isIndependent(st.getUUID("leaderPlayer")));
            if (atk == null || (atk == def && !indep)
                || (ctrl.playerOwner() != null && st.hasUUID("leaderPlayer") && ctrl.playerOwner().equals(st.getUUID("leaderPlayer")))) {
                toEnd.add(site);
                continue;
            }
            if (st.getBoolean("playerActive") && (st.hasUUID("leaderPlayer") || !st.getCompound("attackers").isEmpty())) {
                if(hasLiveObserver(l,site))continue;
                if(st.getString("fleetId").isEmpty()){
                    if(now-st.getLong("lastCombatTick")>2400L)toEnd.add(site);
                    continue;
                }
            }
            // Pure strategic siege: verify besieging fleet is still on ASSAULT targeting this site & still hostile
            if (!indep && !WorldDirector.isNationHostileToSite(l, chart, atk, site)) {
                toEnd.add(site);
                continue;
            }
            String fid = st.getString("fleetId");
            boolean activeFleet = polity.fleets().stream().anyMatch(fl ->
                (fl.id.equals(fid) || fl.nation == atk)
                    && fl.mission == Polity.Mission.ASSAULT
                    && key.equals(fl.targetSite)
                    && fl.status != Polity.FleetStatus.REBUILDING
                    && fl.ships > 0);
            if (!activeFleet && now - st.getLong("lastCombatTick") > 2400L) {
                toEnd.add(site);
            }
        }
        for (var site : toEnd) data.endSiege(l, site);
    }

    // ---- Layer 2: Player-Participated Live Tactical Siege & Judgement ----

    static HarborStyle playerBanner(Realms realms, UUID player) {
        var sworn = realms.faction(player);
        return sworn != null && sworn != ASTRAL ? sworn : NEUTRAL;
    }

    static boolean startOrInspectCommand(ServerPlayer p) {
        var l = p.serverLevel();
        var chart = WorldChart.of(l.getSeed());
        var site = siteNear(chart, p.getX(), p.getZ(), OBSERVE_RADIUS);
        if (site == null) {
            Campaign.msg(p, "附近 260 格内没有可攻占或协防的城港/资源岛。");
            return false;
        }
        var realms = Realms.get(l);
        var ctrl = WorldDirector.controlOf(l, chart, site);
        var data = get(l);
        var existing = data.siegeAt(site);
        var plan = WorldDirector.planPlayerSiege(l, p, site, true);

        if (plan.mode() == WorldDirector.SiegeMode.DEFEND && existing != null) {
            String atkName = resolveAttackerDisplayName(chart, existing);
            if (!existing.getCompound("defenders").contains(p.getUUID().toString())) {
                recordContribution(existing, p.getUUID(), 5, false);
                existing.putBoolean("playerActive", true);
                data.setDirty();
            }
            Campaign.msg(p, "🛡 守城战已接管！「" + site.name() + "」正遭" + atkName + "围攻（敌方进度 "
                + Math.round(existing.getDouble("progress")) + "%），击沉敌舰或肃清登陆敌军即可解围领赏！");
            return true;
        }
        if (plan.mode() == WorldDirector.SiegeMode.BLOCKED) {
            boolean ownFief = p.getUUID().equals(ctrl.playerOwner());
            boolean ownNation = realms.faction(p.getUUID()) != null && ctrl.flag() == realms.faction(p.getUUID());
            if (ownFief || ownNation) {
                Campaign.msg(p, "「" + site.name() + "」当前归属己方阵营，城防稳固（守军 "
                    + Campaign.get(l).town(site, l).getInt("guard") + " · 岸防炮 "
                    + intactBatteries(l, site) + "/" + totalBatteries(site) + "）"
                    + (ownFief ? "。可使用 /colony open 管理直辖城池税赋与驻军。" : "。"));
                return true;
            }
            Campaign.msg(p, plan.blockReason());
            return false;
        }

        var defFlag = ctrl.flag();
        if (defFlag != null && !realms.playerAtWar(p.getUUID(), defFlag)) {
            realms.recordPlayerHostility(l, p, defFlag, -30, site.name(), "竖立攻城战旗强攻「" + site.name() + "」");
        }
        var st = data.ensurePlayerSiege(l, site, p, true);
        if (st == null) return false;
        Campaign.msg(p, describeLiveRequirements(l, site, st));
        return true;
    }

    private static String resolveAttackerDisplayName(WorldChart chart, CompoundTag st) {
        if (st == null) return "攻方";
        String custom = st.getString("attackerName");
        if (!custom.isEmpty()) return custom;
        var atk = HarborStyle.CODEC.byName(st.getString("attacker"));
        var nat = atk == null ? null : chart.nations.get(atk);
        return nat != null ? nat.name() : "攻方部队";
    }

    CompoundTag ensurePlayerSiege(ServerLevel l, Site site, ServerPlayer p, boolean explicit) {
        if (site == null || site.frontier() || Arcana.isSanctum(site)) return null;
        var plan = WorldDirector.planPlayerSiege(l, p, site, explicit);
        if (plan.mode() == WorldDirector.SiegeMode.BLOCKED || plan.mode() == WorldDirector.SiegeMode.DEFEND) {
            return null;
        }
        var chart = WorldChart.of(l.getSeed());
        var ctrl = WorldDirector.controlOf(l, chart, site);
        var defFlag = ctrl.flag();
        var map = activeMap();
        var st = map.contains(site.key(), Tag.TAG_COMPOUND) ? map.getCompound(site.key()) : null;
        long now = WorldTime.now(l);
        boolean created = false;
        if (st == null) {
            st = new CompoundTag();
            st.putString("site", site.key());
            st.putString("attacker", plan.bannerStyle().getSerializedName());
            st.putString("attackerName", plan.attackerLabel());
            st.putBoolean("independentConquest", plan.independentConquest());
            st.putBoolean("pirateRaid", plan.mode() == WorldDirector.SiegeMode.PIRATE_PLUNDER);
            st.putBoolean("antiPiratePurge", plan.mode() == WorldDirector.SiegeMode.ANTI_PIRATE_PURGE);
            st.putString("defender", defFlag == null ? "" : defFlag.getSerializedName());
            st.putDouble("progress", explicit ? 8.0 : 5.0);
            st.putDouble("fort", 100.0);
            st.putInt("cycles", 0);
            st.putLong("startedTick", now);
            map.put(site.key(), st);
            created = true;
        } else if (st.getString("attackerName").isEmpty()) {
            st.putString("attackerName", plan.attackerLabel());
        }
        boolean newParticipant = !st.getCompound("attackers").contains(p.getUUID().toString());
        if (created || newParticipant || !explicit) {
            st.putBoolean("playerActive", true);
            if (!st.hasUUID("leaderPlayer")) st.putUUID("leaderPlayer", p.getUUID());
            if (created || !explicit) st.putLong("lastCombatTick", now);
            recordContribution(st, p.getUUID(), explicit ? 10 : 5, true);
            setDirty();
        }

        if (created) {
            Tournaments.abortForSiege(l, site);
            Sparring.abortAtSite(l, site, "攻城战爆发，切磋已中止。");
            l.playSound(null, p.blockPosition(), SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 1.8f, 0.95f);
            String actionWord = plan.mode() == WorldDirector.SiegeMode.PIRATE_PLUNDER ? "码头劫掠战"
                : plan.mode() == WorldDirector.SiegeMode.ANTI_PIRATE_PURGE ? "清剿海盗战" : "夺岛攻城战";
            notifyNearby(l, site, "§6[攻城号角] §f" + p.getScoreboardName() + "（" + plan.attackerLabel()
                + "）已对「" + site.name() + "」（" + ctrl.displayName() + "）发起" + actionWord + "！");
        }
        return st;
    }

    private static void recordContribution(CompoundTag st, UUID player, int points, boolean asAttacker) {
        var part = Campaign.section(st, asAttacker ? "attackers" : "defenders");
        String k = player.toString();
        part.putInt(k, part.getInt(k) + points);
    }

    static String describeLiveRequirements(ServerLevel l, Site site, CompoundTag st) {
        var town = Campaign.get(l).town(site, l);
        int guards = town.getInt("guard");
        int intactBat = intactBatteries(l, site);
        int totBat = totalBatteries(site);
        int defShips = countHarborShips(l, site, false, st);
        int guardReq = guardBreachLimit(site);
        int batReq = batteryBreachLimit(site);
        double pct = st.getDouble("progress");
        boolean breached = isBreached(site, guards, intactBat, defShips);
        if (breached) {
            return "⚔ 「" + site.name() + "」外防已破！当前掌控度 " + Math.round(pct)
                + "% —— 请率部驻守岛屿核心广场直至 100% 完成升旗占领！";
        }
        return "⚔ 「" + site.name() + "」攻城态势（掌控度 " + Math.round(pct) + "%）：守军 " + guards + "（需≤" + guardReq + "）"
            + (totBat > 0 ? " · 岸防炮 " + intactBat + "/" + totBat + "（需≤" + batReq + "，舰炮轰击或清兵后右键炮身拔除）" : "")
            + (defShips > 0 ? " · 港内敌舰 " + defShips + "（需全部击沉/驱离）" : "");
    }

    static BlockPos objective(Site site,boolean pirateRaid){
        BlockPos coreTarget;
        if (pirateRaid && !site.resource()) {
            int dockLz = site.capital() ? 24 : 18;
            coreTarget = new BlockPos(site.x() + site.rotateX(0, dockLz), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(0, dockLz));
        } else if (site.capital()) {
            var map = CapitalMap.of(site.style());
            coreTarget = new BlockPos(site.x() + site.rotateX(map.coreX, map.coreZ), IslandLayout.PLAZA_Y + 1,
                site.z() + site.rotateZ(map.coreX, map.coreZ));
        } else if (site.resource()) {
            coreTarget = new BlockPos(site.x() + site.rotateX(0, 32), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(0, 32));
        } else {
            coreTarget = new BlockPos(site.x(), IslandLayout.PLAZA_Y + 1, site.z());
        }
        return coreTarget;
    }

    static int occupation(Site site,int available){
        return Math.min(site.capital()?32:site.resource()?10:18,Math.max(0,available)/3);
    }

    static double holdGain(Site site,int attack,int defense,int ships){
        if(attack<=0 || defense>0)return 0;
        double base=site.capital()?1.15:site.resource()?2.75:1.7;
        return base*(1+0.20*Math.sqrt(Math.min(6,attack)-1)+0.06*Math.clamp(ships,0,3));
    }

    static boolean coreLoaded(ServerLevel level,BlockPos center,int radius){
        for(int x=(center.getX()-radius)>>4;x<=((center.getX()+radius)>>4);x++)
            for(int z=(center.getZ()-radius)>>4;z<=((center.getZ()+radius)>>4);z++)
                if(!level.hasChunk(x,z))return false;
        return true;
    }

    static boolean insideCore(net.minecraft.world.entity.Entity e,BlockPos core,int radius){
        double x=e.getX()-core.getX(), z=e.getZ()-core.getZ();
        return e.onGround() && !e.isPassenger() && !e.isInWater() && Math.abs(e.getY()-core.getY())<=9
            && x*x+z*z<=radius*radius;
    }

    static double pressureGain(double current,double amount){
        return Math.max(current,Math.min(79.0,current+amount));
    }

    static int guardBreachLimit(Site site) {
        return site.capital() ? 15 : site.resource() ? 3 : 8;
    }

    static int batteryBreachLimit(Site site) {
        return site.resource() ? 0 : 1;
    }

    static boolean isBreached(Site site, int guards, int intactBatteries, int defenderShips) {
        return guards <= guardBreachLimit(site)
            && intactBatteries <= batteryBreachLimit(site)
            && defenderShips == 0;
    }

    static void onGarrisonKilled(ServerLevel l, Site site, Folk.Job role, Entity cause) {
        if (site == null || !role.armed() || Arcana.isSanctum(site)) return;
        ServerPlayer attacker = cause instanceof ServerPlayer sp ? sp
            : (cause instanceof Folk soldier && soldier.captain != null
                && l.getPlayerByUUID(soldier.captain) instanceof ServerPlayer owner ? owner : null);
        var data = get(l);
        if (attacker != null) {
            var realms = Realms.get(l);
            var siteOwner = realms.owner(WorldChart.of(l.getSeed()), site);
            if (siteOwner == null || realms.playerHostileTo(l, attacker.getUUID(), siteOwner.flag())
                || (realms.faction(attacker.getUUID()) != null
                    && realms.hostileAtSea(realms.faction(attacker.getUUID()), siteOwner.flag()))) {
                data.ensurePlayerSiege(l, site, attacker, false);
            }
        }
        var st = data.siegeAt(site);
        if (st == null) return;

        double gain = switch (role) {
            case RULER -> 18.0;
            case LORD -> 15.0;
            case OFFICER -> 8.5;
            default -> site.capital() ? 2.8 : site.resource() ? 14.0 : 5.5;
        };
        st.putDouble("progress", pressureGain(st.getDouble("progress"),gain));
        st.putLong("lastCombatTick", WorldTime.now(l));
        if (role == Folk.Job.RULER || role == Folk.Job.LORD) {
            st.putString("lastEvent", "守城主将败退，守军动摇");
            notifyNearby(l, site, "§e[攻城战报] §f「" + site.name() + "」守城主将被击溃，城防士气瓦解！");
        }
        if (attacker != null && st.getCompound("attackers").contains(attacker.getUUID().toString())) recordContribution(st, attacker.getUUID(), role == Folk.Job.RULER || role == Folk.Job.LORD ? 25 : 8, true);
        data.setDirty();

    }

    static boolean combatHull(Keel ship){
        var t=ship.tag;
        return !t.getBoolean("underConstruction") && !t.getBoolean("exercise") && !t.getBoolean("expressDone")
            && (t.hasUUID("owner") || (t.getInt("kind")!=2 && t.getInt("kind")!=4));
    }

    static void onShipSunk(ServerLevel l, Keel ship) {
        if(!combatHull(ship) || ship.tag.getBoolean("siegeLoss"))return;
        ship.tag.putBoolean("siegeLoss",true);
        var chart = WorldChart.of(l.getSeed());
        var pos = ship.position();
        var site = siteNear(chart, pos.x, pos.z, HARBOR_RADIUS + 25.0);
        if (site == null || Arcana.isSanctum(site)) return;

        var realms = Realms.get(l);
        var ctrl = WorldDirector.controlOf(l, chart, site);
        var defFlag = ctrl.flag();
        UUID defPlayer = ctrl.playerOwner();
        var shipNation = ship.pirate() ? CORSAIR : ship.nation();
        UUID killerId = ship.tag.hasUUID("attacker") ? ship.tag.getUUID("attacker") : null;
        ServerPlayer killer = killerId != null && l.getPlayerByUUID(killerId) instanceof ServerPlayer sp ? sp : null;

        var data = get(l);
        boolean isDefenderShip = (defFlag != null && shipNation == defFlag && !ship.tag.hasUUID("owner"))
            || (defPlayer != null && ship.tag.hasUUID("owner") && defPlayer.equals(ship.tag.getUUID("owner")));
        // Case A: Defender ship sunk near port -> starts or advances siege!
        if (isDefenderShip) {
            if (killer != null && !killer.getUUID().equals(defPlayer)
                && (defFlag == null || realms.playerAtWar(killer.getUUID(), defFlag)
                    || (realms.faction(killer.getUUID()) != null && realms.hostileAtSea(realms.faction(killer.getUUID()), defFlag)))) {
                data.ensurePlayerSiege(l, site, killer, false);
            }
            var st = data.siegeAt(site);
            if (st != null) {
                st.putDouble("progress", pressureGain(st.getDouble("progress"),16.0));
                st.putLong("lastCombatTick", WorldTime.now(l));
                st.putString("lastEvent", "港内护卫军舰被击沉");
                if (killerId != null && st.getCompound("attackers").contains(killerId.toString())) recordContribution(st, killerId, 20, true);
                data.setDirty();
                notifyNearby(l, site, "§c[攻城战报] §f港内守舰「" + ship.name() + "」沉没，海防缺口扩大！");
            }
            return;
        }

        // Case B: Besieging attacker ship sunk -> pushes back siege & rewards defenders!
        var st = data.siegeAt(site);
        if (st == null) return;
        var atkFlag = HarborStyle.CODEC.byName(st.getString("attacker"));
        boolean indepAttack = st.getBoolean("independentConquest");
        boolean isAttackerShip = (!indepAttack && !ship.tag.hasUUID("owner") && shipNation != null && shipNation == atkFlag)
            || (ship.tag.hasUUID("owner") && st.getCompound("attackers").contains(ship.tag.getUUID("owner").toString()));
        if (isAttackerShip) {
            double next = Math.max(0.0, st.getDouble("progress") - 20.0);
            st.putDouble("progress", next);
            st.putLong("lastCombatTick", WorldTime.now(l));
            st.putString("lastEvent", "攻城舰只被击沉 (-20%)");
            if (killerId != null && !st.getCompound("attackers").contains(killerId.toString())) recordContribution(st, killerId, 25, false);
            data.setDirty();
            // Resolve withdrawal on the next complete theater tick. Surviving troops can still hold.
        }
    }

    private static int countHarborShips(ServerLevel l, Site site, boolean countAttackers, CompoundTag st) {
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var owner = realms.owner(chart, site);
        var defFlag = owner == null ? null : owner.flag();
        var playerOwner = realms.sitePlayerOwner(site);
        var atkFlag = st == null ? null : HarborStyle.CODEC.byName(st.getString("attacker"));
        boolean independentAttack = st != null && (st.getBoolean("independentConquest")
            || (st.hasUUID("leaderPlayer") && realms.isIndependent(st.getUUID("leaderPlayer"))));
        var atkPlayers = st == null ? new CompoundTag() : st.getCompound("attackers");
        int count = 0;
        for (var s : Keel.all(l)) {
            if (s.tag.getBoolean("wreck")) continue;
            if(!combatHull(s) || s.tag.getBoolean("landingCraft"))continue;
            if (Math.hypot(s.position().x - site.x(), s.position().z - site.z()) > HARBOR_RADIUS) continue;
            if (countAttackers) {
                if (s.tag.hasUUID("owner") && atkPlayers.contains(s.tag.getUUID("owner").toString())) count++;
                else if (!independentAttack && !s.tag.hasUUID("owner") && atkFlag != null
                    && (s.pirate() ? CORSAIR : s.nation()) == atkFlag) count++;
            } else {
                if(playerOwner!=null && s.tag.hasUUID("owner") && playerOwner.equals(s.tag.getUUID("owner")))count++;
                else if (!s.tag.hasUUID("owner") && defFlag != null && (s.pirate() ? CORSAIR : s.nation()) == defFlag) count++;
            }
        }
        return count;
    }

    static void tick(ServerLevel l) {
        long now = WorldTime.now(l);
        if (now % 20 == 0) {
            emitDisabledBatterySmoke(l);
            get(l).detectHarborAssaults(l, now);
            get(l).stepLiveSieges(l, now);
        }
    }

    /** 2.0.0 Starts a live Corsair dock-plunder raid (King/Warlord fleets only; plunders docks without annexing the city!). */
    void startPirateDockRaid(ServerLevel l, Site site, Polity.Fleet f, long now) {
        if (site == null || Arcana.isSanctum(site) || f == null || f.nation != CORSAIR) return;
        if (siegeAt(site) != null) return;
        var st = Campaign.section(activeMap(), site.key());
        st.putString("attacker", CORSAIR.getSerializedName());
        st.putString("fleetId", f.id);
        st.putBoolean("pirateRaid", true);
        st.putDouble("progress", 18.0);
        st.putDouble("fort", site.capital() ? 100.0 : site.resource() ? 35.0 : 65.0);
        st.putLong("started", now);
        st.putLong("lastCombatTick", now);
        st.putString("lastEvent", "海盗舰队突袭码头区进行劫掠与破坏");
        setDirty();
        Tournaments.abortForSiege(l, site);
        notifyNearby(l, site, "§c[海盗袭港] §f" + Polity.get(l).formationName(f) + "正逼近「" + site.name()
            + "」码头区企图登岸劫掠！");
    }

    /** True only for Pirate King / Warlord fleet ships (lone solo pirates ONLY raid at sea, never land on ports!). */
    static boolean isAuthorizedLandingShip(Keel ship) {
        if (ship == null || !combatHull(ship) || ship.tag.getBoolean("wreck") || ship.tag.getBoolean("landingCraft")) return false;
        if (ship.tag.hasUUID("owner")) return true;
        int k = ship.tag.getInt("kind");
        if (k == 2 || k == 4) return false;
        if (ship.pirate() || ship.nation() == CORSAIR) {
            return !ship.tag.getBoolean("soloPirate") && !ship.tag.getString("fleetId").isEmpty();
        }
        return k == 3;
    }

    /** 2.0.0 Auto-initiates live harbor/resource-island landing assault when enemy fleet wipes out defenders. */
    private void detectHarborAssaults(ServerLevel l, long now) {
        if (l.players().isEmpty()) return;
        var chart = WorldChart.of(l.getSeed());
        var ships = Keel.all(l);
        if (ships.isEmpty() || ships.stream().noneMatch(s->!s.tag.hasUUID("owner") && isAuthorizedLandingShip(s))) return;
        for (var site : allSites(chart)) {
            if (Arcana.isSanctum(site) || siegeAt(site) != null) continue;
            if (!hasLiveObserver(l, site) || !LandingCraft.theater(l,site)) continue;
            var ctrl = WorldDirector.controlOf(l, chart, site);
            if (ctrl.kind() == WorldDirector.ControlKind.UNCLAIMED) continue;
            var defFlag = ctrl.flag();
            UUID defPlayer = ctrl.playerOwner();
            int defShips = 0;
            HarborStyle attacker = null;
            String atkFleetId = "";
            for (var s : ships) {
                if (s.tag.getBoolean("wreck")) continue;
                if (!combatHull(s) || s.tag.getBoolean("landingCraft")) continue;
                if (Math.hypot(s.position().x - site.x(), s.position().z - site.z()) > HARBOR_RADIUS) continue;
                if (s.tag.hasUUID("owner")) {
                    if (defPlayer != null && defPlayer.equals(s.tag.getUUID("owner"))) defShips++;
                    continue;
                }
                var sn = s.pirate() ? CORSAIR : s.nation();
                if (defFlag != null && sn == defFlag) defShips++;
                else if (sn != null && WorldDirector.isNationHostileToSite(l, chart, sn, site) && isAuthorizedLandingShip(s)) {
                    // 2.0.0 Commerce (NEUTRAL) & Astral NEVER invade lawful cities; only purge Corsair docks!
                    if(sn!=CORSAIR && !LandingCraft.assigned(Polity.get(l).fleetById(s.tag.getString("fleetId")),site,sn))continue;
                    boolean allowed = Polity.canConquerCities(sn) || sn == CORSAIR || defFlag == CORSAIR;
                    if (allowed) {
                        attacker = sn;
                        atkFleetId = s.tag.getString("fleetId");
                    }
                }
            }
            if (defShips == 0 && attacker != null) {
                boolean pirateRaid = attacker == CORSAIR;
                boolean antiPirate = defFlag == CORSAIR && !Polity.canConquerCities(attacker);
                var st = Campaign.section(activeMap(), site.key());
                st.putString("attacker", attacker.getSerializedName());
                if (!atkFleetId.isEmpty()) st.putString("fleetId", atkFleetId);
                st.putBoolean("pirateRaid", pirateRaid);
                st.putBoolean("antiPiratePurge", antiPirate);
                st.putDouble("progress", 22.0);
                st.putDouble("fort", site.capital() ? 100.0 : site.resource() ? 35.0 : 65.0);
                st.putLong("started", now);
                st.putLong("lastCombatTick", now);
                st.putString("lastEvent", pirateRaid ? "海盗主力逼近码头区企图劫掠"
                    : antiPirate ? "联合舰队清剿海盗码头" : "敌舰突破防线，准备沿码头强行登陆");
                setDirty();
                Tournaments.abortForSiege(l, site);
                notifyNearby(l, site, "§c[登陆警报] §f「" + site.name() + "」护卫舰队失守，"
                    + (pirateRaid ? "海盗主力舰队正逼近码头区准备登岸劫掠！" : "敌军战舰正逼近码头准备登陆作战！"));
            }
        }
    }

    /** 2.0.0 Returns the besieged port or resource island an authorized attacking warship should stage off for dock landing. */
    static Site activeAttackTargetForShip(ServerLevel l, WorldChart chart, Keel ship) {
        if (!isAuthorizedLandingShip(ship) || ship.tag.hasUUID("owner")) return null;
        var data = get(l);
        var map = data.activeMap();
        if (map.isEmpty()) return null;
        HarborStyle sn = ship.pirate() ? CORSAIR : ship.nation();
        if (sn == null) return null;
        for (String key : map.getAllKeys()) {
            var st = map.getCompound(key);
            var site = siteByKey(chart, key);
            if (site == null || Arcana.isSanctum(site)) continue;
            if (!sn.getSerializedName().equals(st.getString("attacker"))) continue;
            if (Math.hypot(ship.position().x - site.x(), ship.position().z - site.z()) > HARBOR_RADIUS + 40) continue;
            // The naval screen can change rapidly, but all allied hulls share one sample per server tick.
            if(!st.contains("screenTick") || st.getLong("screenTick")!=l.getGameTime()){
                st.putLong("screenTick",l.getGameTime());
                st.putInt("screenShips",countHarborShips(l,site,false,st));
            }
            if(st.getInt("screenShips")==0)return site;
        }
        return null;
    }

    /** 2.0.0 Computes a verified open-sea staging coordinate off the main pier tip (ports AND resource islands). */
    static double[] landingApproachPoint(ServerLevel l, WorldChart chart, Site site, Keel ship) {
        int mainEnd = site.resource() ? 94 : site.capital() ? 62 : Waterfront.mainPierEnd(site.style());
        int shipLen = ship == null ? 24 : Math.max(18, ship.tag.getInt("length"));
        int depth = ship == null ? 3 : Math.max(2, ship.tag.getInt("seaDepth"));
        double clearR = Math.max(16.0, shipLen * 0.6 + 6.0);
        double standoff = mainEnd + 24.0 + shipLen * 0.5;
        // Reuse the sea-depth probe briefly. Navigation still checks traffic every tick.
        if(ship!=null && site.key().equals(ship.tag.getString("coverSite"))
            && ship.tag.getLong("coverUntil")>l.getGameTime())
            return new double[]{ship.tag.getDouble("coverX"),ship.tag.getDouble("coverZ")};
        int flank=ship!=null && (ship.id&1)==1?-1:1;
        for (int lat : new int[]{flank*46, -flank*46, flank*32, -flank*32, 0}) {
            double wx = site.x() + site.rotateX(lat, (int) Math.round(standoff));
            double wz = site.z() + site.rotateZ(lat, (int) Math.round(standoff));
            if (chart.yardAt(wx, wz, shipLen * 0.55) == null && Navigation.openSeaClear(l, chart, wx, wz, depth, clearR)) {
                if(ship!=null){
                    ship.tag.putString("coverSite",site.key());ship.tag.putLong("coverUntil",l.getGameTime()+40);
                    ship.tag.putDouble("coverX",wx);ship.tag.putDouble("coverZ",wz);
                }
                return new double[]{wx, wz};
            }
        }
        if (site.resource()) {
            return new double[]{site.dockX() + site.rotateX(0, 56), site.landing() + site.rotateZ(0, 56)};
        }
        return new double[]{site.anchorage().x(), site.anchorage().z()};
    }

    /** 2.0.0 Finds strictly dry, sturdy, walkable pier/dock landing tiles on ports AND resource islands. */
    static List<BlockPos> findSafePierSpawns(ServerLevel l, Site site, int count) {
        var found = new ArrayList<BlockPos>();
        var reserved = new HashSet<BlockPos>();
        int[][] candidates;
        if (site.resource()) {
            candidates = new int[][]{{0, 90}, {0, 86}, {-2, 84}, {2, 84}, {0, 82}, {-4, 79}, {4, 79}, {0, 76}};
        } else if (site.capital()) {
            candidates = new int[][]{{0, 56}, {0, 50}, {-2, 54}, {2, 54}, {0, 44}, {0, 36}, {-6, 32}, {6, 32}, {0, 28}, {-12, 28}};
        } else {
            int mainEnd = Waterfront.mainPierEnd(site.style());
            int side = switch (site.style()) {
                case SOUTHERN, CORSAIR, SAFFRON, NEUTRAL, WINDMILL -> -1;
                default -> 1;
            };
            candidates = new int[][]{{0, mainEnd - 3}, {0, mainEnd - 7}, {-1, mainEnd - 5}, {1, mainEnd - 5},
                {0, Math.max(26, mainEnd - 12)}, {side * 24, 42}, {-side * 24, 34}, {0, 24}, {-4, 23}, {4, 23}};
        }
        for (int[] c : candidates) {
            if (found.size() >= count) break;
            var raw = new BlockPos(site.x() + site.rotateX(c[0], c[1]), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(c[0], c[1]));
            if (!l.hasChunkAt(raw)) continue;
            var safe = Settlements.nearby(l, raw, 3, reserved);
            if (safe == null) continue;
            if (safe.getY() < IslandLayout.PLAZA_Y) continue;
            if (!l.getFluidState(safe).isEmpty() || !l.getFluidState(safe.below()).isEmpty()) continue;
            found.add(safe);
            reserved.add(safe);
        }
        return found;
    }

    static List<Folk> activeLandingTroops(ServerLevel l, Site site) {
        String prefix = "landing:" + site.key() + ":";
        var out = new ArrayList<Folk>();
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.isAlive() && f.level() == l && f.key.startsWith(prefix)) out.add(f);
        }
        return out;
    }

    /** 2.0.0 Rigorous pier-route amphibious disembarkation on BOTH main ports & resource islands once guard fleet is wiped out. */
    int tickAmphibiousLanding(ServerLevel l, Site site, CompoundTag st, HarborStyle atkFlag,
                              int defShips, int atkShips, long now) {
        if (Arcana.isSanctum(site) || atkFlag == null) return 0;
        var active = activeLandingTroops(l, site);
        guideLandingTroops(l, site, st, atkFlag, active, now);
        if(atkFlag!=CORSAIR){
            if(!st.getBoolean("playerActive") || !st.getString("fleetId").isEmpty())
                LandingCraft.update(l,site,st,atkFlag,active,now);
            return active.size();
        }
        if (defShips > 0 || atkShips <= 0) return active.size();

        boolean pirateRaid = st.getBoolean("pirateRaid") || atkFlag == CORSAIR;
        int maxAlive = site.capital() ? 12 : site.resource() ? 6 : 8;
        int maxWaves = pirateRaid ? 3 : (site.capital() ? 6 : site.resource() ? 3 : 4);
        int wavesDone = st.getInt("landingWaves");
        long nextWave = st.getLong("nextLandingTick");
        if (nextWave == 0L) {
            st.putLong("nextLandingTick", now + 40L);
            setDirty();
            return active.size();
        }
        if (now < nextWave || active.size() >= maxAlive || wavesDone >= maxWaves) return active.size();

        int waveSize = Math.min(site.capital() ? 5 : site.resource() ? 3 : 4, maxAlive - active.size());
        var source=Polity.get(l).fleetById(st.getString("fleetId"));
        if(source!=null){
            waveSize=Math.min(waveSize,source.troops-active.size());
            if(waveSize<=0)return active.size();
        }
        var spots = findSafePierSpawns(l, site, waveSize);
        if (spots.isEmpty()) {
            st.putLong("nextLandingTick", now + 80L);
            return active.size();
        }

        boolean hasLiveMystic = active.stream().anyMatch(f -> f.mystic);
        int waveNum = wavesDone + 1;
        int spawned = 0;
        int quayZ = site.resource() ? 80 : (site.capital() ? 30 : 22);
        for (int i = 0; i < spots.size(); i++) {
            BlockPos pos = spots.get(i);
            var f = new Folk(Folk.TYPE.get(), l);
            f.site = site;
            if(source!=null)f.getPersistentData().putString("assaultFleet",source.id);
            f.key = "landing:" + site.key() + ":" + waveNum + ":" + i + ":" + now;
            f.home = pos;
            long seed = SeaTerrain.mix(l.getSeed() ^ 0x4A1D, site.x() + waveNum * 31 + i * 17, (int) now);
            boolean makeMystic = !hasLiveMystic && i == spots.size() - 1;
            int branch = makeMystic ? (i % 2) : (i == spots.size() - 1 || (spots.size() >= 4 && i == spots.size() - 2) ? 2 : i % 2);
            int tier = makeMystic ? (site.capital() ? 5 : 4) : (site.capital() ? 4 : 3);
            if (makeMystic) {
                f.mystic = true;
                f.mysticPath = Arcana.orthodoxPathFor(atkFlag, seed);
                f.mysticTier = site.capital() ? 2 : 1;
                f.customTitle = pirateRaid ? "海盗掠港非凡先锋" : "登陆非凡先锋";
                hasLiveMystic = true;
            } else {
                f.customTitle = pirateRaid ? (branch == 2 ? "海盗劫掠火枪手" : "海盗码头掠夺兵")
                    : (branch == 2 ? "登陆火枪水兵" : "登陆突击队");
            }
            String name = Folk.identity(atkFlag, seed);
            f.dress(Folk.Job.GUARD, atkFlag, name, tier, branch, seed);
            if (makeMystic) {
                f.applyMysticPassives();
                f.setCustomName(Component.literal("⚔ " + f.customTitle + " · " + name).withStyle(net.minecraft.ChatFormatting.RED));
                f.setCustomNameVisible(true);
            }
            var mem = f.getPersistentData();
            mem.putInt("archipelago.landing.stage", 0);
            mem.putBoolean("archipelago.landing.pirateRaid", pirateRaid);
            mem.putString("archipelago.landing.role", (branch != 2 && i % 2 == 0) ? "battery" : (pirateRaid ? "dock_loot" : "plaza"));
            f.mode = "free";
            f.order = new BlockPos(site.x() + site.rotateX(0, quayZ), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(0, quayZ));
            f.setHealth(f.getMaxHealth());
            f.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, site.yaw() + 180f, 0);
            if (l.addFreshEntity(f)) {
                spawned++;
                active.add(f);
            }
        }
        if (spawned > 0) {
            st.putInt("landingWaves", waveNum);
            st.putLong("nextLandingTick", now + 260L);
            st.putLong("lastCombatTick", now);
            st.putString("lastEvent", (pirateRaid ? "海盗沿码头抢滩劫掠（第 " : "敌军沿码头登陆（第 ") + waveNum + " 波）");
            setDirty();
            BlockPos cue = spots.getFirst();
            l.sendParticles(ParticleTypes.SPLASH, cue.getX() + 0.5, cue.getY() + 0.4, cue.getZ() + 0.5, 16, 1.4, 0.5, 1.4, 0.12);
            l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE, cue.getX() + 0.5, cue.getY() + 0.8, cue.getZ() + 0.5, 8, 0.9, 0.4, 0.9, 0.02);
            l.playSound(null, cue, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 2.0f, 0.88f);
            notifyNearby(l, site, (pirateRaid ? "§c[码头劫掠] §f海盗主力突破海防，沿「" : "§c[码头登陆] §f护卫舰队覆灭！敌军沿「")
                + site.name() + "」码头强行登陆（第 " + waveNum + " 波，" + spawned + " 名突击兵）！");
        }
        return active.size();
    }

    private void guideLandingTroops(ServerLevel l, Site site, CompoundTag st, HarborStyle atkFlag,
                                    List<Folk> troops, long now) {
        if (troops.isEmpty()) return;
        boolean pirateRaid = st.getBoolean("pirateRaid") || atkFlag == CORSAIR;
        int quayZ = site.resource() ? 80 : (site.capital() ? 32 : 23);
        BlockPos quayTarget = new BlockPos(site.x() + site.rotateX(0, quayZ), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(0, quayZ));
        // Corsair dock raiders strictly stay in the waterfront/dock district (never pushing deep into city palace to annex!)
        BlockPos coreTarget=objective(site,pirateRaid);
        var intactBats = new ArrayList<BlockPos>();
        for (var bp : batteryPositions(site)) {
            if (!isBatteryDisabled(l, site, bp) && l.hasChunkAt(bp) && l.getBlockState(bp).is(Rig.GUN.get())) {
                intactBats.add(bp);
            }
        }
        for (var f : troops) {
            var mem = f.getPersistentData();
            int stage = mem.getInt("archipelago.landing.stage");
            String role = mem.getString("archipelago.landing.role");
            int fwdX = site.rotateX(0, 1), fwdZ = site.rotateZ(0, 1);
            double localZ = (f.getX() - site.x()) * fwdX + (f.getZ() - site.z()) * fwdZ;
            if (stage == 0 && localZ <= quayZ + 2.5) {
                stage = 1;
                mem.putInt("archipelago.landing.stage", 1);
            }
            BlockPos dest = quayTarget;
            if (stage >= 1 && role.equals("battery") && !intactBats.isEmpty()) {
                BlockPos nearestBat = intactBats.stream()
                    .min(Comparator.comparingDouble(bp -> bp.distSqr(f.blockPosition()))).orElse(intactBats.getFirst());
                dest = CivicLife.batteryCrewStation(l, site, nearestBat);
                if (f.blockPosition().distSqr(nearestBat) <= 20) {
                    var defNear = l.getEntitiesOfClass(Folk.class, new AABB(nearestBat).inflate(6.5, 4.0, 6.5),
                        e -> e.isAlive() && !e.onDeck && e.captain == null && e.job.armed()
                            && !e.key.startsWith("landing:") && e.style != atkFlag);
                    if (defNear.isEmpty()) {
                        disableBattery(l, site, nearestBat, BATTERY_REPAIR_TICKS,
                            pirateRaid ? "海盗突击队破坏码头岸防炮" : "登陆突击队突袭钉死岸防炮", null, null, atkFlag);
                        intactBats.remove(nearestBat);
                        mem.putInt("archipelago.landing.stage", 2);
                        dest = coreTarget;
                    }
                }
            } else if (stage >= 1) {
                mem.putInt("archipelago.landing.stage", 2);
                if (pirateRaid && !site.resource()) {
                    int flank = ((f.getId() & 1) == 0 ? -1 : 1) * 14;
                    dest = new BlockPos(site.x() + site.rotateX(flank, site.capital() ? 26 : 19),
                        IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(flank, site.capital() ? 26 : 19));
                } else {
                    dest = coreTarget;
                }
            }
            f.mode = "free";
            if(!LandingCraft.ready(l,dest))continue;
            if(!role.equals("battery") || stage==0){
                int spread=(Math.floorMod(f.getId(),5)-2)*(stage==0?1:2);
                int behind=f.branch==2?5:0;
                var slot=Settlements.nearby(l,dest.offset(site.rotateX(spread,behind),0,site.rotateZ(spread,behind)),2);
                if(slot!=null)dest=slot;
            }
            f.order = dest;
            if (f.getTarget() == null && f.blockPosition().distSqr(dest) > 9) {
                f.walk(dest, 1.24);
            }
        }
    }

    void stepLiveSieges(ServerLevel l, long now) {
        stepLiveSieges(l, now, List.of());
    }

    void stepLiveSieges(ServerLevel l, long now, Collection<? extends ServerPlayer> extraPlayers) {
        var data = this;
        var map = data.activeMap();
        if (map.isEmpty()) {
            clearAllBars(l);
            return;
        }

        var allPlayers = new ArrayList<ServerPlayer>(l.players());
        for (var ep : extraPlayers) if (!allPlayers.contains(ep)) allPlayers.add(ep);

        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var campaign = Campaign.get(l);
        var polity = Polity.get(l);

        for (String key : new ArrayList<>(map.getAllKeys())) {
            var st = map.getCompound(key);
            var site = siteByKey(chart, key);
            if (site == null || Arcana.isSanctum(site)) {
                map.remove(key);
                data.setDirty();
                continue;
            }
            var ctrl = WorldDirector.controlOf(l, chart, site);
            var defFlag = ctrl.flag();
            var atkFlag = HarborStyle.CODEC.byName(st.getString("attacker"));
            var playerOwner = ctrl.playerOwner();
            var leader = st.hasUUID("leaderPlayer") ? st.getUUID("leaderPlayer") : null;
            boolean independentAttack = st.getBoolean("independentConquest")
                || (leader != null && realms.isIndependent(leader));
            if (atkFlag == null || atkFlag == defFlag && !independentAttack
                || playerOwner != null && playerOwner.equals(leader)) {
                data.endSiege(l, site);
                continue;
            }

            if (!hasLiveObserver(l, site) && extraPlayers.stream().noneMatch(p->p.isAlive() && !p.isSpectator()
                && !WorldTime.inTransit(p) && p.level()==l && Math.hypot(p.getX()-site.x(),p.getZ()-site.z())<=OBSERVE_RADIUS)) {
                updateBossBar(l, site, st, 0, 0, 0, false);
                continue;
            }

            if(st.contains("liveTick") && st.getLong("liveTick")==now)continue;
            st.putLong("liveTick",now);
            var town = campaign.town(site, l);
            int guards = town.getInt("guard");
            int intactBat = intactBatteries(l, site);
            int defShips = countHarborShips(l, site, false, st);
            int atkShips = countHarborShips(l, site, true, st);
            boolean breached = isBreached(site, guards, intactBat, defShips);

            // A visible quay can receive troops, but unobserved defenders never count as defeated.
            BlockPos core=objective(site,(atkFlag==CORSAIR && !independentAttack && !site.resource()) || st.getBoolean("pirateRaid"));
            int coreRadius = site.capital()?24:site.resource()?15:19;
            if(!LandingCraft.theater(l,site) || !coreLoaded(l,core,coreRadius)){
                if(!independentAttack && atkFlag!=CORSAIR && LandingCraft.ready(l,LandingCraft.point(site,0,site.resource()?86:32)))
                    data.tickAmphibiousLanding(l,site,st,atkFlag,defShips,atkShips,now);
                updateBossBar(l,site,st,guards,intactBat,defShips,false);
                continue;
            }
            // Count landed attacking players & landed player troops holding the core zone
            int attackersOnShore=0, attackersInTheater=0, defendersOnShore=0;
            var atkMap=st.getCompound("attackers");
            var defMap=st.getCompound("defenders");
            var attackingPlayers=new HashSet<UUID>();
            var defendingPlayers=new HashSet<UUID>();
            for(var p:allPlayers){
                if(!p.isAlive() || p.isSpectator() || WorldTime.inTransit(p) || p.level()!=l
                    || !WorldDirector.blockingActivityReason(l,p,WorldDirector.ActionKind.SIEGE_OR_CONQUEST).isEmpty()
                    || Math.hypot(p.getX()-site.x(),p.getZ()-site.z())>OBSERVE_RADIUS+40)continue;
                UUID id=p.getUUID();
                boolean onPoint=!p.getAbilities().flying && insideCore(p,core,coreRadius);
                if(id.equals(playerOwner) || (defFlag!=null && realms.faction(id)==defFlag)
                    || defMap.contains(id.toString())){
                    defendingPlayers.add(id);
                    if(onPoint){defendersOnShore+=2;recordContribution(st,id,1,false);}
                }else if(atkMap.contains(id.toString()) || (!independentAttack && realms.faction(id)==atkFlag)){
                    attackingPlayers.add(id);
                    attackersInTheater++;
                    if(onPoint){attackersOnShore+=2;recordContribution(st,id,1,true);}
                }
            }
            for(var f:l.getEntitiesOfClass(Folk.class,new AABB(core).inflate(coreRadius,10,coreRadius))){
                if(!f.isAlive() || f.onDeck || !insideCore(f,core,coreRadius) || f.key.startsWith("landing:"))continue;
                if(f.captain!=null){
                    if(attackingPlayers.contains(f.captain))attackersOnShore++;
                    else if(defendingPlayers.contains(f.captain))defendersOnShore++;
                }else if(f.site!=null && site.key().equals(f.site.key()) && f.job.armed() && f.job!=Folk.Job.BANDIT
                    && (f.officerId.isEmpty() || f.style==defFlag) && !f.key.startsWith("crime:") && !Tournaments.isArenaFighter(f))defendersOnShore++;
            }

            // 1.9.9 Execute amphibious dock landing waves & guide landed squads once guard fleet is eliminated
            int landedTotal = independentAttack ? 0 : data.tickAmphibiousLanding(l, site, st, atkFlag, defShips, atkShips, now);
            if (landedTotal > 0) {
                attackersInTheater += landedTotal;
                for (var lf : activeLandingTroops(l, site)) {
                    if (lf.onGround() && !lf.isInWater() && lf.getPersistentData().getInt("archipelago.landing.stage")>0
                        && insideCore(lf,core,coreRadius)) {
                        attackersOnShore++;
                    }
                }
            }

            // Also check if a strategic besieging fleet is actively supporting at the island
            boolean hasStrategicBesieger = !independentAttack && polity.fleets().stream().anyMatch(fl ->
                fl.nation == atkFlag && fl.mission == Polity.Mission.ASSAULT && key.equals(fl.targetSite)
                    && fl.status != Polity.FleetStatus.REBUILDING && fl.ships > 0
                    && Math.hypot(fl.x - site.dockX(), fl.z - site.landing()) <= 160);
            if (hasStrategicBesieger) {
                attackersInTheater++;
                // Offshore fleet presence alone cannot take the flag.
            }

            double progress = st.getDouble("progress");

            // Trigger 50% Defender Sortie Counterattack once on Towns & Capitals!
            if ((landedTotal>0 || progress>=48) && guards>guardBreachLimit(site)
                && attackersInTheater>0 && now>=st.getLong("sortieAfter")){
                int deployed=0;
                for(var f:Folk.ALL_LIVE)if(f.level()==l && f.isAlive() && !f.onDeck && f.site!=null
                    && site.key().equals(f.site.key()) && f.job==Folk.Job.GUARD && !f.key.startsWith("landing:")
                    && f.distanceToSqr(site.dockX(),66,site.landing())<80*80)deployed++;
                int room=Math.min(guards,Math.max(2,(site.capital()?16:site.resource()?5:10)-st.getInt("hunger")))-deployed;
                int sent=room>0?spawnDefenderSortie(l,site,ctrl.dressStyle(),room):0;
                st.putLong("sortieAfter",now+(sent>0?240:60));
                if(sent>0)st.putBoolean("sortieSpawned",true);
                data.setDirty();
            }

            if (attackersInTheater == 0 && atkShips == 0) {
                // Attackers fled or died: defenders push back occupation meter
                progress = Math.max(0.0, progress - 3.5);
                st.putDouble("progress", progress);
                data.setDirty();
                if (progress <= 0.0) {
                    if (defendersOnShore > 0 || !defMap.isEmpty()) {
                        data.completeDefenseVictory(l, site, st);
                    } else {
                        notifyNearby(l, site, "§e[攻城结束] §f攻城部队撤离，「" + site.name() + "」守军重整城防。");
                        data.endSiege(l, site);
                    }
                    continue;
                }
            } else if (breached) {
                double gain=holdGain(site,attackersOnShore,defendersOnShore,atkShips);
                st.putBoolean("contested",attackersOnShore>0 && defendersOnShore>0);
                if(gain==0 && progress>80 && attackersOnShore==0){
                    progress=Math.max(80,progress-1.5);
                    st.putDouble("progress",progress);
                    data.setDirty();
                }
                if(gain>0){
                    progress=Math.min(100,Math.max(80,progress)+gain);
                    st.putDouble("progress", progress);
                    st.putLong("lastCombatTick", now);
                    data.setDirty();
                    if (progress >= 100.0) {
                        data.completeLiveConquest(l, site, st);
                        continue;
                    }
                }
            } else {
                // Pre-breach skirmishing & naval bombardment pressure (strictly gated at 79% until defenses break!)
                double pressure = atkShips * 0.55 + Math.min(1.2, attackersOnShore * 0.25)
                    - intactBat * 0.30 - defShips * 0.45 - (defendersOnShore > 0 ? 0.8 : 0.0);
                if (pressure > 0 && progress < 79.0) {
                    progress = Math.min(79.0, progress + Math.min(1.5, pressure));
                    st.putDouble("progress", progress);
                    data.setDirty();
                } else if (pressure < -0.4 && now - st.getLong("lastCombatTick") > 160L) {
                    progress = Math.max(0.0, progress + Math.max(-2.0, pressure));
                    st.putDouble("progress", progress);
                    data.setDirty();
                    if (progress <= 0.0 && defendersOnShore > 0 && landedTotal==0 && attackersOnShore==0) {
                        data.completeDefenseVictory(l, site, st);
                        continue;
                    }
                }
            }

            updateBossBar(l, site, st, guards, intactBat, defShips, breached);
        }
    }

    private static int spawnDefenderSortie(ServerLevel l, Site site, HarborStyle style,int room) {
        int count = Math.min(room,site.capital()?6:4);
        int tier = site.capital() ? 5 : 4;
        var center=LandingCraft.point(site,0,site.resource()?66:6);
        if (!LandingCraft.ready(l,center)) return 0;
        var reserved = new HashSet<BlockPos>();
        int spawned = 0;
        for (int i = 0; i < count; i++) {
            var pos = Settlements.nearby(l, center.offset((i - count / 2) * 3, 0, 4 + (i % 2) * 2), 6, reserved);
            if (pos == null) continue;
            reserved.add(pos);
            var f = new Folk(Folk.TYPE.get(), l);
            f.site = site;
            f.key = "sortie:" + site.key() + ":" + WorldTime.now(l) + ":" + i;
            f.home = pos;
            long seed = SeaTerrain.mix(l.getSeed(), site.x() + i * 19, (int) WorldTime.now(l));
            f.order=LandingCraft.point(site,(i-count/2)*2,(site.resource()?80:24)-(i%3==2?7:0));
            f.mode="guard";
            f.customTitle = site.capital() ? "禁军突击卫" : "城防敢死队";
            f.dress(Folk.Job.GUARD, style, Folk.identity(style, seed), tier, i % 3, seed);
            var hp = f.getAttribute(Attributes.MAX_HEALTH);
            hp.setBaseValue(Polity.garrisonPower(style, hp.getBaseValue() * 1.15));
            f.setHealth(f.getMaxHealth());
            f.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
            if(LandingCraft.ready(l,pos) && l.addFreshEntity(f))spawned++;
        }
        if (spawned > 0) {
            l.playSound(null, center, SoundEvents.RAID_HORN.value(), SoundSource.HOSTILE, 2.2f, 1.15f);
            notifyNearby(l, site, "§c[守军反扑] §f「" + site.name() + "」警钟长鸣，集结 " + spawned + " 名精锐守军发起反冲锋！");
        }
        return spawned;
    }

    boolean completePlayerConquest(ServerLevel l, ServerPlayer p, Site site) {
        var st = ensurePlayerSiege(l, site, p, true);
        if (st == null) return false;
        if(!p.isCreative()){
            Campaign.msg(p, describeLiveRequirements(l, site, st));
            return true;
        }
        st.putDouble("progress", 100.0);
        completeLiveConquest(l, site, st);
        return true;
    }

    private void completeLiveConquest(ServerLevel l, Site site, CompoundTag st) {
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var campaign = Campaign.get(l);
        var oldCtrl = WorldDirector.controlOf(l, chart, site);
        var oldFlag = oldCtrl.flag();

        UUID leaderId = st.hasUUID("leaderPlayer") ? st.getUUID("leaderPlayer") : null;
        boolean independent = st.getBoolean("independentConquest");
        var atkFlag = HarborStyle.CODEC.byName(st.getString("attacker"));
        if (leaderId != null) {
            var currentFaction = realms.faction(leaderId);
            boolean freeBlackFlag = st.getBoolean("pirateRaid") && atkFlag == CORSAIR
                && currentFaction == null && !realms.isIndependent(leaderId)
                && CorsairWay.isBlackFlagRaised(l, leaderId);
            if (independent ? currentFaction != null : currentFaction != atkFlag && !freeBlackFlag) {
                endSiege(l, site);
                return;
            }
        }

        var atkMap = st.getCompound("attackers");
        Set<UUID> rewarded = new LinkedHashSet<>();
        if (leaderId != null) rewarded.add(leaderId);
        for (String k : atkMap.getAllKeys()) {
            try { rewarded.add(UUID.fromString(k)); } catch (IllegalArgumentException ignored) {}
        }

        // 2.0.0 Corsair dock raids (NPC OR Corsair-sworn Player!) NEVER annex cities; they plunder the waterfront & withdraw!
        if (!independent && !site.resource() && (st.getBoolean("pirateRaid") || atkFlag == CORSAIR)) {
            Polity.onIslandRaid(l, site, site.capital() ? 22 : 12, site.capital() ? 750.0 : 420.0);
            int lootSilver = site.capital() ? 820 : 420;
            for (UUID uid : rewarded) {
                var h = campaign.hero(uid);
                Campaign.inc(h, "silver", lootSilver);
                Campaign.inc(h, "rep", site.capital() ? 14 : 8);
                Campaign.addHonor(l, uid, -6);
                realms.adjustPlayerStanding(l, uid, CORSAIR, 20);
                if (oldFlag != null) realms.adjustPlayerStanding(l, uid, oldFlag, -25);
                if (l.getPlayerByUUID(uid) instanceof ServerPlayer sp) {
                    l.playSound(null, sp.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 0.95f);
                    Campaign.msg(sp, "☠ 劫掠大捷！黑旗突击队洗劫「" + site.name() + "」码头区，分得赃银 "
                        + lootSilver + " 银币、海盗好感 +20（按海盗法典撤离，不吞并城池）！");
                }
                CorsairWay.onDockPlundered(l, uid, site, lootSilver);
            }
            campaign.setDirty();
            clearDisabledBatteries(site, 1600L, WorldTime.now(l));
            notifyNearby(l, site, "§c[劫掠撤离] §f海盗突击队洗劫「" + site.name() + "」码头区后满载而归，城池未易主。");
            endSiege(l, site);
            return;
        }
        // 2.0.0 Anti-pirate purges by non-conquering factions (Commerce/Astral, NPC OR Sworn Player!) smash Corsair docks without annexing Black Bay!
        if (!independent && (st.getBoolean("antiPiratePurge") || (oldFlag == CORSAIR && !Polity.canConquerCities(atkFlag)))) {
            var polity = Polity.get(l);
            polity.ledger(CORSAIR).change(-220, -60, -14, 0);
            if (atkFlag != null) polity.ledger(atkFlag).change(220, 40, 0, 0);
            int purgeBounty = site.capital() ? 650 : 320;
            for (UUID uid : rewarded) {
                var h = campaign.hero(uid);
                Campaign.inc(h, "silver", purgeBounty);
                Campaign.inc(h, "rep", site.capital() ? 15 : 9);
                Campaign.addHonor(l, uid, 10);
                if (atkFlag != null) realms.adjustPlayerStanding(l, uid, atkFlag, 22);
                if (l.getPlayerByUUID(uid) instanceof ServerPlayer sp) {
                    l.playSound(null, sp.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 1.05f);
                    Campaign.msg(sp, "⚔ 清剿凯旋！「" + site.name() + "」海盗码头据点已被捣毁，获赏银 "
                        + purgeBounty + " 银币、道德 +10！");
                }
            }
            campaign.setDirty();
            clearDisabledBatteries(site, 1600L, WorldTime.now(l));
            notifyNearby(l, site, "§a[清剿凯旋] §f「" + site.name() + "」海盗码头据点已被摧毁，清剿舰队凯旋撤离！");
            endSiege(l, site);
            return;
        }

        WorldChart.Nation winner = null;
        String winnerName;
        if (independent) {
            if (leaderId == null && !rewarded.isEmpty()) leaderId = rewarded.iterator().next();
            if (leaderId == null) { endSiege(l, site); return; }
            winnerName = WorldDirector.ensureIndependentRealm(l, leaderId, st.getString("attackerName"));
            realms.transferToPlayer(site, leaderId);
            if (!leaderId.equals(realms.sitePlayerOwner(site))) {
                endSiege(l, site);
                return;
            }
        } else {
            if (atkFlag == null || !Polity.canControl(atkFlag, site)
                || (!site.resource() && !Polity.canConquerCities(atkFlag))) {
                endSiege(l, site);
                return;
            }
            winner = chart.nations.get(atkFlag);
            if (winner == null || !realms.transfer(site, winner)) {
                endSiege(l, site);
                return;
            }
            winnerName = winner.name();
        }

        var town = campaign.town(site, l);
        int newGarrison = site.capital() ? 32 : site.resource() ? 10 : 18;
        town.putInt("guard", independent ? newGarrison : 0);

        // Deduct occupation garrison from strategic besieging fleet if one participated
        var polity = Polity.get(l);
        String fid = st.getString("fleetId");
        if (!independent && !fid.isEmpty()) {
            for (var fl : polity.fleets()) {
                if (fl.id.equals(fid) && fl.nation == atkFlag) {
                    int take = occupation(site,fl.troops);
                    town.putInt("guard",take);
                    fl.troops -= take;
                    polity.setDirty();
                    break;
                }
            }
        }

        if(!independent && fid.isEmpty())town.putInt("guard",Commonwealth.transfer(l,atkFlag,newGarrison));
        int baseSilver = site.capital() ? 750 : site.resource() ? 160 : 350;
        int baseRep = site.capital() ? 22 : site.resource() ? 6 : 10;
        int standingBonus = site.capital() ? 40 : site.resource() ? 14 : 25;

        for (UUID uid : rewarded) {
            var h = campaign.hero(uid);
            Campaign.inc(h, "silver", baseSilver);
            Campaign.inc(h, "rep", baseRep);
            h.putBoolean("permit:" + site.key(), true);
            boolean justified = oldFlag == null || oldFlag == CORSAIR || realms.playerAtWar(uid, oldFlag)
                || (realms.faction(uid) != null && realms.atWar(realms.faction(uid), oldFlag));
            Campaign.addHonor(l, uid, justified ? 6 : -5);
            var sworn = realms.faction(uid);
            if (sworn != null) realms.adjustPlayerStanding(l, uid, sworn, standingBonus);
            if (oldFlag != null && (independent || oldFlag != atkFlag)) realms.adjustPlayerStanding(l, uid, oldFlag, -25);

            if (l.getPlayerByUUID(uid) instanceof ServerPlayer sp) {
                l.playSound(null, sp.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 1.0f);
                Campaign.msg(sp, "攻城大捷！「" + site.name() + "」已升起「" + winnerName + "」旗帜！缴获战利品 "
                    + baseSilver + " 银币、名望 +" + baseRep
                    + (independent ? "，已纳入你的直辖领地（/colony open 可征税与扩编驻军）！" : "，并获授本岛建设许可！"));
            }
        }
        if (!independent && oldFlag != null && oldFlag != atkFlag) realms.adjustFactionStanding(atkFlag, oldFlag, -25);
        campaign.setDirty();

        clearDisabledBatteries(site, 2400L, WorldTime.now(l));
        if (independent) {
            Polity.onCityConquered(l,site,oldFlag,null);
            if (oldFlag != null) Exchange.get(l).checkNationDelisting(l, oldFlag);
            Colonies.telegraph(l, "战报", "「" + winnerName + "」攻克了 " + site.name() + "，确立直辖统治！", leaderId);
        } else Exchange.onCityConquered(l, site, oldFlag, winner, leaderId);
        endSiege(l, site);
    }

    private void completeDefenseVictory(ServerLevel l, Site site, CompoundTag st) {
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var campaign = Campaign.get(l);
        var ctrl = WorldDirector.controlOf(l, chart, site);
        var owner = ctrl.nation();
        var defFlag = ctrl.flag();
        var atkFlag = HarborStyle.CODEC.byName(st.getString("attacker"));

        // Force any besieging strategic fleet to retreat home
        var polity = Polity.get(l);
        String fid = st.getString("fleetId");
        for (var fl : polity.fleets()) {
            if ((fl.id.equals(fid) || (!st.getBoolean("independentConquest") && fl.nation == atkFlag))
                && site.key().equals(fl.targetSite)
                && fl.mission == Polity.Mission.ASSAULT) {
                fl.suffer(0, 0, 12); // Physical casualties were already booked at death or sinking.
                fl.mission = Polity.Mission.RESUPPLY;
                fl.targetSite = fl.homeSite;
                polity.setDirty();
            }
        }

        int bounty = site.capital() ? 380 : site.resource() ? 140 : 220;
        var defMap = st.getCompound("defenders");
        if (ctrl.playerOwner() != null) {
            defMap.putInt(ctrl.playerOwner().toString(), Math.max(1, defMap.getInt(ctrl.playerOwner().toString())));
        }
        for (String k : defMap.getAllKeys()) {
            UUID uid;
            try { uid = UUID.fromString(k); } catch (IllegalArgumentException e) { continue; }
            var h = campaign.hero(uid);
            Campaign.inc(h, "silver", bounty);
            Campaign.inc(h, "rep", 7);
            Campaign.addHonor(l, uid, 8);
            if (defFlag != null) realms.adjustPlayerStanding(l, uid, defFlag, 18);
            if (l.getPlayerByUUID(uid) instanceof ServerPlayer sp) {
                l.playSound(null, sp.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.0f, 1.1f);
                Campaign.msg(sp, "守城大捷！成功击退敌军、保卫「" + site.name() + "」，获犒赏 "
                    + bounty + " 银币、名望 +7" + (owner != null ? "、" + owner.name() + "好感 +18" : "") + "！");
            }
        }
        campaign.setDirty();
        clearDisabledBatteries(site, 1200L, WorldTime.now(l));

        var exchange = Exchange.get(l);
        var impacts = new ArrayList<Exchange.CorpImpact>();
        if (defFlag != null) addNationalImpacts(exchange, impacts, defFlag, 0.03, 95, "monthWars");
        if (!st.getBoolean("independentConquest") && atkFlag != null) addNationalImpacts(exchange, impacts, atkFlag, -0.038, -135, "monthWars");
        String atkName = resolveAttackerDisplayName(chart, st);
        exchange.pushNews(l, "捷报", "【解围】「" + site.name() + "」军民协同击溃" + atkName + "，港口航道恢复畅通！",
            impacts, Polity.islandGoodsFor(site), -0.015, true);
        endSiege(l, site);
    }

    void endSiege(ServerLevel l, Site site) {
        if (site == null) return;
        activeMap().remove(site.key());
        setDirty();
        for (var lf : activeLandingTroops(l, site)) {
            lf.discard();
        }
        String sortiePrefix = "sortie:" + site.key() + ":";
        for (var f : new ArrayList<>(Folk.ALL_LIVE)) {
            if (f != null && f.level() == l && f.isAlive() && f.key.startsWith(sortiePrefix)) {
                f.discard();
            }
        }
        var levelBars = BARS.get(l);
        if (levelBars != null) {
            var bar = levelBars.remove(site.key());
            if (bar != null) bar.removeAllPlayers();
        }
    }

    // ---- Live BossBar HUD & Disabled Battery Smoke ----

    static String stageLabel(double progress) {
        if (progress < 35.0) return "外港炮战";
        if (progress < 80.0) return "抢滩攻坚";
        return "占领升旗";
    }

    private static void updateBossBar(ServerLevel l, Site site, CompoundTag st,
                                      int guards, int intactBat, int defShips, boolean breached) {
        var levelBars = BARS.computeIfAbsent(l, k -> new HashMap<>());
        var nearbyReal = new ArrayList<ServerPlayer>();
        for (var p : l.players()) {
            if (p instanceof FakePlayer || p.connection == null || !p.isAlive() || p.isSpectator()) continue;
            if (Math.hypot(p.getX() - site.x(), p.getZ() - site.z()) <= OBSERVE_RADIUS + 20) nearbyReal.add(p);
        }
        if (nearbyReal.isEmpty()) {
            var old = levelBars.remove(site.key());
            if (old != null) old.removeAllPlayers();
            return;
        }

        var chart = WorldChart.of(l.getSeed());
        String atkName = resolveAttackerDisplayName(chart, st);
        double pct = st.getDouble("progress");
        int totBat = totalBatteries(site);
        String stage = breached ? (st.getBoolean("contested")?"核心争夺中 · 清除守军":"占领升旗 · 驻守核心") : stageLabel(pct);
        String stats = "守军 " + guards + (st.getInt("hunger")>0?" · 断粮":" · 粮 "+Campaign.get(l).town(site,l).getInt("grain"))
            + (totBat > 0 ? " · 岸炮 " + intactBat + "/" + totBat : "")
            + (defShips > 0 ? " · 敌舰 " + defShips : "");
        var title = Component.literal("⚔ 夺岛攻城：" + site.name() + " [" + atkName + " · " + stage + " "
            + Math.round(pct) + "%]  |  " + stats);

        var bar = levelBars.computeIfAbsent(site.key(), k -> new ServerBossEvent(
            title, BossEvent.BossBarColor.RED, BossEvent.BossBarOverlay.NOTCHED_10));
        bar.setName(title);
        bar.setProgress(Mth.clamp((float) (pct / 100.0), 0.0f, 1.0f));
        bar.setColor(breached ? BossEvent.BossBarColor.YELLOW : BossEvent.BossBarColor.RED);

        for (var existing : new ArrayList<>(bar.getPlayers())) {
            if (!nearbyReal.contains(existing)) bar.removePlayer(existing);
        }
        for (var p : nearbyReal) {
            if (!bar.getPlayers().contains(p)) bar.addPlayer(p);
        }
    }

    private static void clearAllBars(ServerLevel l) {
        var levelBars = BARS.remove(l);
        if (levelBars != null) levelBars.values().forEach(ServerBossEvent::removeAllPlayers);
    }

    private static void emitDisabledBatterySmoke(ServerLevel l) {
        if (l.players().isEmpty()) return;
        var data = get(l);
        var bMap = data.batteryMap();
        if (bMap.isEmpty()) return;
        long now = WorldTime.now(l);
        for (String siteKey : new ArrayList<>(bMap.getAllKeys())) {
            var portBats = bMap.getCompound(siteKey);
            for (String posKey : new ArrayList<>(portBats.getAllKeys())) {
                var entry = portBats.getCompound(posKey);
                if (now >= entry.getLong("until")) {
                    portBats.remove(posKey);
                    data.setDirty();
                    continue;
                }
                BlockPos pos = BlockPos.of(Long.parseLong(posKey));
                if (!l.hasChunkAt(pos) || !l.hasNearbyAlivePlayer(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 140)) continue;
                l.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    pos.getX() + 0.5, pos.getY() + 0.8, pos.getZ() + 0.5, 3, 0.25, 0.35, 0.25, 0.015);
            }
            if (portBats.isEmpty()) {
                bMap.remove(siteKey);
                data.setDirty();
            }
        }
    }

    private static void notifyNearby(ServerLevel l, Site site, String text) {
        if(text.contains("[攻城战报]") || text.contains("[守军反扑]")){
            Exchange.get(l).pushNews(l,"战报",net.minecraft.ChatFormatting.stripFormatting(text),-1,0,-1,0,false);
            return;
        }
        var comp = Component.literal(text);
        for (var p : l.players()) {
            if (p.isAlive() && Math.hypot(p.getX() - site.x(), p.getZ() - site.z()) <= OBSERVE_RADIUS + 40) {
                p.sendSystemMessage(comp);
            }
        }
    }
}
