package cn.archipelago;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** Strategic clock. Vanilla entity ticks and scheduled block updates stay on gameTime. */
final class WorldTime {
    private WorldTime() {}
    static final String OFFSET = "voyageElapsed";

    static long now(ServerLevel level) {
        return level.getGameTime() + Campaign.get(level).root.getLong(OFFSET);
    }

    static boolean travelling(ServerLevel l) {
        return Campaign.get(l).traveller != null;
    }

    static boolean inTransit(ServerPlayer p) {
        return p == Campaign.get(p.serverLevel()).traveller;
    }

    // The same boundaries run during normal play and accelerated passages.
    static void tick(ServerLevel l) {
        long time = now(l);
        if (time % 10 != 0) return;
        var data = Campaign.get(l);
        if (data.lastWorldStep == time) return;
        data.lastWorldStep = time;
        if (time % 24000 == 0 || !data.root.contains("harborBank")) HarborBank.settle(l);
        if (time % 6000 == 0) Realms.tick(l);
        if (time % 1200 == 0) Polity.tick(l);
        Exchange.tick(l);
        ShipConstruction.tick(l);
        Colonies.advanceWorks(l);
        if (time % 20 == 0) {
            TownRepair.tick(l);
            data.update(l);
        }
    }

    private static void daily(ServerLevel l, Campaign data, ServerPlayer passenger) {
        RealEstate.get(l).settleDaily(l);
        Colonies.settleEconomy(l);
        data.upkeep(l,data.hero(passenger.getUUID()),passenger.getUUID());
        for (var p : l.players()) if (p != passenger && !p.isSpectator())
            data.upkeep(l,data.hero(p.getUUID()),p.getUUID());
    }

    static void advance(ServerPlayer passenger, long duration) {
        if (duration <= 0) return;
        var l = passenger.serverLevel();
        var data = Campaign.get(l);
        long start = now(l), dayStart = l.getDayTime(), offset = data.root.getLong(OFFSET);
        var chart = WorldChart.of(l.getSeed());
        var sites = Polity.strategicSites(chart);
        // Seed lazy records at departure, before the first day or market boundary.
        for (var site : sites) data.town(site,l);
        daily(l,data,passenger);
        Exchange.get(l).isMarketOpen(l);
        Polity.get(l).ensureTradeVoyages(l);
        data.traveller = passenger;
        try {
            long elapsed = 0;
            while (elapsed < duration) {
                long step = Math.min(duration-elapsed,10-Math.floorMod(start+elapsed,10));
                long previousDay = Exchange.tradingDay(l);
                elapsed += step;
                data.root.putLong(OFFSET,offset+elapsed);
                l.setDayTime(dayStart+elapsed);
                if (previousDay != Exchange.tradingDay(l)) daily(l,data,passenger);
                if ((start+elapsed)%24000 == 0) for (var site : sites) data.town(site,l);
                tick(l);
            }
            Exchange.get(l).isMarketOpen(l);
            for (var site : sites) data.town(site,l);
        } finally {
            data.traveller = null;
            data.setDirty();
            Exchange.get(l).finishPassage(l);
        }
    }
}
