package cn.archipelago;

import java.util.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;

/**
 * 2.15.28 Safe, idempotent old-save migration & live world refresh.
 * Upgrades pre-2.15.28 saves in place to match all current numerical & physical mechanics
 * (Pirate King/Warlords sea deployment, 108 Wandering Mystics with Pirate Bay concentration,
 * 30 trade voyages, Astral fleet cap, Exchange capital scaling, legacy NPC ship/entity refresh,
 * and player stat/set-bonus sync) while strictly preserving ALL player assets & progress.
 */
final class SaveMigration {
    static final int CURRENT_SCHEMA = 21530;

    private SaveMigration() {}

    static void checkAutoMigrate(ServerLevel l) {
        var camp = Campaign.get(l);
        if (camp.root.getInt("saveSchema") >= CURRENT_SCHEMA) return;
        // Brand-new worlds created directly on 2.15.28+ simply stamp the schema without touching anything.
        if (WorldTime.now(l) < 40L && !camp.root.contains("harborBank") && !camp.root.contains("ships")) {
            camp.root.putInt("saveSchema", CURRENT_SCHEMA);
            WanderingMystics.get(l).markRebalanced21528();
            camp.setDirty();
            return;
        }
        migrate(l, false);
    }

    static String migrate(ServerLevel l, boolean force) {
        var camp = Campaign.get(l);
        // 1. Polity: prune legacy excess Astral fleets, ensure 30 voyages, deploy Corsair Warlords to sea & disperse fleets
        int[] polRes = Polity.get(l).migrateTo21528(l);
        // 2. WanderingMystics: expand to 108 & rebalance un-interacted wanderers with Pirate Bay concentration & unruly weights
        int[] wmRes = WanderingMystics.get(l).migrateTo21528(l, force);
        // 3. Exchange: ensure market upgrade, joint bank, capital scaling (21518) & open/close session clock
        Exchange.get(l);
        // 4. Clean up unowned legacy NPC ships (strictly protecting player ships, passengers, boarding & construction!)
        int purgedShips = purgeLegacyNpcShips(l, camp);
        // 5. Refresh loaded non-player ambient/town/wanderer Folk so Settlements & WanderingMystics re-project fresh 2.15.28 loadouts
        int refreshedNpcs = refreshLoadedAmbientFolk(l);
        // 6. Sync online players' unified 4-core stats, armor set perks & HUD
        for (var p : l.players()) {
            if (!p.isAlive() || p.isSpectator()) continue;
            Arcana.applyAttributes(p, camp.hero(p.getUUID()));
            FactionGear.tickEntityArmorPerks(p);
            Arcana.syncHud(p);
        }
        camp.root.putInt("saveSchema", CURRENT_SCHEMA);
        camp.setDirty();

        String summary = "已将存档同步至 v2.15.30 最新机制：海盗将军出海部署 " + polRes[0]
            + " 位、天驱超编舰队清理 " + polRes[1]
            + " 支、数值商路 " + polRes[2]
            + " 条、游历非凡者 " + wmRes[0] + " 人（黑湾及海盗港 " + wmRes[1]
            + " 人）、旧无主NPC船清理 " + purgedShips
            + " 艘、城港NPC刷新 " + refreshedNpcs + " 名（玩家财产与进度 100% 保留）。";
        for (var p : l.players()) {
            if (!p.isSpectator()) Campaign.msg(p, "✦ " + summary);
        }
        return summary;
    }

    private static boolean hasPlayerNearShip(ServerLevel l, Keel s) {
        double rad = s.tag.getInt("length") * 0.65 + 12.0;
        double radSq = rad * rad;
        for (var sp : l.players()) {
            if (sp.isAlive() && !sp.isSpectator() && sp.position().distanceToSqr(s.position()) <= radSq) return true;
        }
        return false;
    }

    private static int purgeLegacyNpcShips(ServerLevel l, Campaign camp) {
        int removed = 0;
        var container = SubLevelContainer.getContainer(l);
        var reg = Keel.register(camp);
        var liveKeys = new HashSet<String>();
        for (var s : new ArrayList<>(Keel.all(l))) {
            liveKeys.add(s.key());
            var t = s.tag;
            if (t.hasUUID("owner") || t.hasUUID("passengerId")
                || t.getBoolean("underConstruction") || t.getInt("boarding") > 0
                || hasPlayerNearShip(l, s)) {
                continue;
            }
            if (container != null) {
                container.removeSubLevel(s.body, SubLevelRemovalReason.REMOVED);
            }
            reg.remove(s.key());
            removed++;
        }
        // Also prune dead/stale non-owner registry tags whose Sable sublevel no longer exists
        for (var key : new ArrayList<>(reg.getAllKeys())) {
            if (liveKeys.contains(key)) continue;
            var t = reg.getCompound(key);
            if (t.hasUUID("owner") || t.hasUUID("passengerId") || t.getBoolean("underConstruction")) continue;
            boolean aliveSub = container != null && t.hasUUID("uuid")
                && container.getSubLevel(t.getUUID("uuid")) instanceof ServerSubLevel b && !b.isRemoved();
            if (!aliveSub) {
                reg.remove(key);
                removed++;
            }
        }
        if (removed > 0) {
            Keel.invalidate(l);
            camp.setDirty();
        }
        return removed;
    }

    private static int refreshLoadedAmbientFolk(ServerLevel l) {
        int refreshed = 0;
        for (var f : new ArrayList<>(Folk.ALL_LIVE)) {
            if (f == null || f.level() != l || !f.isAddedToLevel() || f.isRemoved() || !f.isAlive()) continue;
            // Strictly preserve player troops, escorts, sweep allies, shop staff, colony staff, arena/duel/sparring fighters
            if (f.captain != null || f.escortOwner() != null || Contracts.sweepOwner(f) != null) continue;
            if (f.key.startsWith(RealEstate.SHOP_STAFF_PREFIX)
                || f.key.startsWith("colony:") || f.key.startsWith("cgarrison:")) continue;
            if (Tournaments.isArenaFighter(f) || Sparring.busy(f) || CorsairWay.isDuelFighter(f)) continue;
            f.discard();
            refreshed++;
        }
        return refreshed;
    }
}
