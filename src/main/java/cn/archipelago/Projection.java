package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

// Saved Sable plots retain their identity across chunk unloads.
final class Projection {
    final Set<String> voyages = new HashSet<>();
    final Map<String,Integer> counts = new HashMap<>();
    final Map<String,BitSet> slots = new HashMap<>();

    static Projection read(ServerLevel level) {
        return new Projection(Keel.register(Campaign.get(level)));
    }

    Projection(CompoundTag registry) {
        for (String key : registry.getAllKeys()) {
            var t = registry.getCompound(key);
            if (!t.hasUUID("uuid") || t.hasUUID("owner") || t.getBoolean("wreck") || t.getBoolean("expressDone")
                || t.getBoolean("exercise") || t.getBoolean("underConstruction")) continue;
            String voyage = t.getString("voyageId");
            if (!voyage.isEmpty()) voyages.add(voyage);
            String fleet = t.getString("fleetId");
            if (fleet.isEmpty()) continue;
            counts.merge(fleet,1,Integer::sum);
            int slot = t.getInt("fleetSlot");
            if (slot >= 0 && slot < 4096) slots.computeIfAbsent(fleet,k -> new BitSet()).set(slot);
        }
    }

    void attach(CompoundTag hull, String fleet) {
        if (fleet.isEmpty()) return;
        var used = slots.computeIfAbsent(fleet,k -> new BitSet());
        int slot = used.nextClearBit(0);
        used.set(slot);
        hull.putInt("fleetSlot",slot);
        hull.putString("fleetId",fleet);
    }

    static void detach(CompoundTag hull) {
        for (String key : List.of("fleetSlot","fleetId","fleetName","commanderName","voyageId","mission",
                "pirateClan","colonyRaidOwner","passengerId","guardStationed","soloPirate","routeStops","routeReady",
                HarborDispatch.TAG_PHASE,HarborDispatch.TAG_PORT,HarborDispatch.TAG_LAYER,
                HarborDispatch.TAG_DEADLOCK,HarborDispatch.TAG_HOLD_SINCE,HarborDispatch.TAG_DEPART_PORT,
                HarborDispatch.TAG_DEPART_LX,HarborDispatch.TAG_TRAFFIC_WAIT,HarborDispatch.TAG_LANE,
                HarborDispatch.TAG_HOLD_X,HarborDispatch.TAG_HOLD_Z,HarborDispatch.TAG_RETRY,HarborDispatch.TAG_HOLD_RECHECK))
            hull.remove(key);
    }
}
