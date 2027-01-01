package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import cn.archipelago.Armada.ShipClass;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;

/**
 * Progressive faction shipbuilding on harbor slipways.
 * - Larger ships take substantially longer to construct (SMALL 30s, MEDIUM 50s, CRUISER 75s, FLAGSHIP 110s; Foundry -20%).
 * - Offscreen orders progress smoothly on a server timer and deliver to Polity when complete.
 * - When a player approaches the shipyard, the hull materializes on the slipway and builds bottom-up plank-by-plank
 *   with live HP proportional to progress — passing hostile warships or players can strike and sink it half-built!
 */
final class ShipConstruction extends SavedData {
    private static final String SAVE_NAME = "archipelago_ship_construction";
    private static final Factory<ShipConstruction> FACTORY = new Factory<>(ShipConstruction::new, (t, r) -> new ShipConstruction(t));
    private static final int MAX_ORDERS_PER_NATION = 3;

    final CompoundTag root;

    ShipConstruction() { this(new CompoundTag()); }
    ShipConstruction(CompoundTag t) { root = t; }

    static ShipConstruction get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        return root.copy();
    }

    private ListTag orders() {
        if (!root.contains("orders", Tag.TAG_LIST)) root.put("orders", new ListTag());
        return root.getList("orders", Tag.TAG_COMPOUND);
    }

    /** Realistic shipbuilding duration in ticks scaled by vessel tonnage (Foundry industrial lines -20%). */
    static int buildDurationTicks(HarborStyle nation, ShipClass shipClass) {
        int base = switch (shipClass) {
            case SMALL -> 600;     // 30s
            case MEDIUM -> 1000;   // 50s
            case CRUISER -> 1500;  // 75s
            case FLAGSHIP -> 2200; // 110s
        };
        return nation == HarborStyle.FOUNDRY ? (int) Math.round(base * 0.80) : base;
    }

    static int activeOrderCount(ServerLevel l, HarborStyle nation) {
        String nat = nation.getSerializedName();
        int count = 0;
        var list = get(l).orders();
        for (int i = 0; i < list.size(); i++) {
            if (nat.equals(list.getCompound(i).getString("nation"))) count++;
        }
        return count;
    }

    /** Queues a new timed warship build order at a faction's port shipyard. Returns order ID or -1 if queue full. */
    static int queueOrder(ServerLevel l, HarborStyle nation, Site port, String fleetId, ShipClass shipClass) {
        if (nation == null || nation == HarborStyle.WILD || port == null || port.resource() || port.frontier()) return -1;
        var data = get(l);
        var owner=Realms.get(l).owner(WorldChart.of(l.getSeed()),port);
        if(owner==null || owner.flag()!=nation || Commonwealth.extinct(l,nation))return -1;
        if (activeOrderCount(l, nation) >= MAX_ORDERS_PER_NATION) return -1;
        int designType = Armada.type(nation, shipClass);
        if (designType < 0) designType = Armada.type(nation, ShipClass.MEDIUM);
        if (designType < 0) return -1;

        int id = data.root.getInt("serial") + 1;
        data.root.putInt("serial", id);
        int duration = buildDurationTicks(nation, shipClass);

        var order = new CompoundTag();
        order.putInt("id", id);
        order.putString("nation", nation.getSerializedName());
        order.putString("siteKey", port.key());
        order.putString("portName", port.name());
        order.putString("fleetId", fleetId == null ? "" : fleetId);
        order.putInt("designType", designType);
        order.putInt("shipClass", shipClass.ordinal());
        order.putInt("totalTicks", duration);
        order.putInt("elapsedTicks", 0);
        order.putInt("shipId", 0);
        data.orders().add(order);
        data.setDirty();
        return id;
    }

    private static void retireHull(ServerLevel l,int shipId){
        if(shipId<=0)return;
        var campaign=Campaign.get(l);
        var hull=Keel.register(campaign).getCompound("s"+shipId);
        if(hull.getBoolean("underConstruction") && !hull.hasUUID("owner") && !hull.getBoolean("wreck")){
            hull.putBoolean("expressDone",true);
            campaign.setDirty();
        }
    }

    static void ownershipChanged(ServerLevel l,Site site,HarborStyle owner){
        var data=get(l);
        var list=data.orders();
        for(int i=list.size()-1;i>=0;i--){
            var order=list.getCompound(i);
            if(!site.key().equals(order.getString("siteKey")) || owner!=null && owner.getSerializedName().equals(order.getString("nation")))continue;
            retireHull(l,order.getInt("shipId"));
            list.remove(i);
            data.setDirty();
        }
    }

    static void tick(ServerLevel l) {
        if (WorldTime.now(l) % 10 != 0) return;
        step(l, 10, false);
    }

    /** Advances all active shipyard orders by deltaTicks. forceMaterialize=true lets GameTest test slipway builds cleanly. */
    static void step(ServerLevel l, int deltaTicks, boolean forceMaterialize) {
        var data = get(l);
        var list = data.orders();
        // 2.11.6 Sweep orphaned / sunk half-built hulls EVEN when orders() is empty so stalled ship ruins never linger permanently!
        if (forceMaterialize || WorldTime.now(l) % 40 == 0) {
            sweepOrphanedConstructions(l, list);
        }
        if (list.isEmpty()) return;
        var chart = WorldChart.of(l.getSeed());
        // Most orders are off-screen. Only index live hulls if there is a materialized order.
        var byId = new HashMap<Integer, Keel>();

        boolean dirty = false;
        Set<String> busySites = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            var o = list.getCompound(i);
            if (o.getInt("shipId") > 0) busySites.add(o.getString("siteKey"));
        }

        if(!busySites.isEmpty())for(var ship:Keel.all(l))byId.put(ship.id,ship);
        var realms=Realms.get(l);
        boolean canProject=!WorldTime.travelling(l);
        for (int i = list.size() - 1; i >= 0; i--) {
            var order = list.getCompound(i);
            int shipId = order.getInt("shipId");
            String siteKey = order.getString("siteKey");
            var port = findPort(chart, siteKey);
            if (port == null) {
                retireHull(l,shipId);
                list.remove(i);
                dirty = true;
                continue;
            }
            var nation = HarborStyle.CODEC.byName(order.getString("nation"), HarborStyle.NEUTRAL);
            // A captured shipyard cannot finish an enemy order. Retire its projection when loaded.
            var curOwner = realms.owner(chart, port);
            if (curOwner==null || curOwner.flag()!=nation || Commonwealth.extinct(l,nation)) {
                retireHull(l,shipId);
                list.remove(i);
                dirty = true;
                continue;
            }

            Keel liveShip = shipId > 0 ? byId.get(shipId) : null;
            if (shipId > 0 && liveShip == null) {
                // An unloaded plot is not a destroyed ship. Keep its work until the hull returns.
                var saved=Keel.register(Campaign.get(l)).getCompound("s"+shipId);
                if(saved.getBoolean("underConstruction") && !saved.getBoolean("wreck")){
                    if(saved.getInt("fire")<=0){
                        order.putInt("elapsedTicks",Math.min(order.getInt("totalTicks"),order.getInt("elapsedTicks")+deltaTicks));
                        dirty=true;
                    }
                    continue;
                }
                list.remove(i);
                dirty = true;
                continue;
            }
            if (liveShip != null && liveShip.tag.getBoolean("wreck")) {
                // Destroyed on the slipway before launch!
                onConstructionDestroyed(l, liveShip);
                if(i<list.size() && list.get(i)==order)list.remove(i);
                dirty = true;
                continue;
            }

            // Pause new block placement while on fire, and let shipyard crews gradually douse stray sparks so construction never freezes forever
            boolean burning = liveShip != null && liveShip.tag.getInt("fire") > 0;
            if (burning && WorldTime.now(l) % 40 == 0) {
                liveShip.tag.putInt("fire", Math.max(0, liveShip.tag.getInt("fire") - 1));
                Campaign.get(l).setDirty();
            }
            int elapsed = order.getInt("elapsedTicks") + (burning ? 0 : deltaTicks);
            int total = Math.max(100, order.getInt("totalTicks"));
            order.putInt("elapsedTicks", Math.min(total, elapsed));
            dirty = true;

            // Materialize physically in the port's yard if a player is nearby, slipway cooldown elapsed & slipway is free
            long yardCd = data.root.getCompound("slipwayCd").getLong(siteKey);
            if (canProject && liveShip == null && elapsed < total && !busySites.contains(siteKey)
                && (forceMaterialize || WorldTime.now(l) >= yardCd)) {
                var yard = port.yard();
                boolean playerNear = forceMaterialize || l.hasNearbyAlivePlayer(yard.x(), IslandLayout.SEA_LEVEL + 2, yard.z(), 165);
                if (playerNear) {
                    liveShip = materializeOnSlipway(l, port, order, nation);
                    if (liveShip != null) {
                        order.putInt("shipId", liveShip.id);
                        byId.put(liveShip.id, liveShip);
                        busySites.add(siteKey);
                    }
                }
            }

            if (liveShip != null) {
                advanceHullBlocks(l, liveShip, order);
            }

            if (elapsed >= total && (liveShip == null || liveShip.tag.getList("buildQueue", Tag.TAG_COMPOUND).isEmpty())) {
                completeOrder(l, port, order, liveShip, nation);
                list.remove(i);
                dirty = true;
            }
        }
        if (dirty) data.setDirty();
    }

    /**
     * 2.11.6 Cleans up any abandoned/orphaned or sunk half-built ship hulls that no longer correspond to an active
     * shipyard order (including legacy ruins already sitting in existing saves).
     */
    static int sweepOrphanedConstructions(ServerLevel l, ListTag activeOrders) {
        var activeShipIds = new HashSet<Integer>();
        var activeOrderIds = new HashSet<Integer>();
        for (int i = 0; i < activeOrders.size(); i++) {
            var o = activeOrders.getCompound(i);
            int sid = o.getInt("shipId");
            int oid = o.getInt("id");
            if (sid > 0) activeShipIds.add(sid);
            if (oid > 0) activeOrderIds.add(oid);
        }
        int cleaned = 0;
        var camp = Campaign.get(l);
        for (var ship : Keel.all(l)) {
            var t = ship.tag;
            if (t.hasUUID("owner") || !t.getBoolean("underConstruction")) continue;
            if (t.getBoolean("wreck")) {
                t.putBoolean("underConstruction", false);
                t.remove("buildQueue");
                if (t.getLong("sunk") <= 0L) t.putLong("sunk", Math.max(0L, l.getGameTime() - 221L));
                cleaned++;
                continue;
            }
            int oid = t.getInt("buildOrderId");
            if (!activeShipIds.contains(ship.id) && (oid <= 0 || !activeOrderIds.contains(oid))) {
                t.putBoolean("underConstruction", false);
                t.remove("buildQueue");
                t.putBoolean("expressDone", true);
                cleaned++;
            }
        }
        if (cleaned > 0) camp.setDirty();
        return cleaned;
    }

    private static Site findPort(WorldChart chart, String siteKey) {
        var site=chart.strategicByKey.get(siteKey);
        return site!=null && !site.resource()?site:null;
    }

    /** Spawns a live, vulnerable, half-built Sable Keel vessel on the port's slipway water zone. */
    static Keel materializeOnSlipway(ServerLevel l, Site port, CompoundTag order, HarborStyle nation) {
        int designType = order.getInt("designType");
        var design = new Slipway(designType, 0, 0, 0, 0, 0);
        if (design.plan == null || design.cells.isEmpty()) return null;

        var yard = port.yard();
        // Never materialize a second hull if any ship is already under construction near this slipway!
        for (var existing : Keel.all(l)) {
            if (!existing.tag.getBoolean("wreck") && existing.tag.getBoolean("underConstruction")
                && Math.hypot(existing.position().x - yard.x(), existing.position().z - yard.z()) < 90.0) {
                return null;
            }
        }
        BlockPos origin = null;
        for (int ring = 0; ring < 3 && origin == null; ring++) {
            for (int k = 0; k < 8; k++) {
                double ang = k * Math.PI / 4.0;
                int ox = yard.x() + (int) Math.round(Math.cos(ang) * ring * 10);
                int oz = yard.z() + (int) Math.round(Math.sin(ang) * ring * 10);
                var cand = new BlockPos(ox, 65, oz);
                if (!l.hasChunkAt(cand)) continue;
                if (design.issue(l, cand).isEmpty() && design.berthConflict(l, cand, false).isEmpty()
                    && !Navigation.ambientShipTooClose(l, cand, design)) {
                    origin = cand;
                    break;
                }
            }
        }
        if (origin == null) return null;

        // Locate helm and sort all hull blocks bottom-up (lowest Y first, centerline outward)
        BlockPos helmLocal = BlockPos.ZERO;
        for (var e : design.cells.entrySet()) {
            if (e.getValue().is(Rig.HELM.get())) { helmLocal = e.getKey(); break; }
        }
        var sorted = new ArrayList<>(design.cells.entrySet());
        sorted.sort(Comparator.<Map.Entry<BlockPos, BlockState>>comparingInt(e -> e.getKey().getY())
            .thenComparingInt(e -> Math.abs(e.getKey().getX()))
            .thenComparingInt(e -> Math.abs(e.getKey().getZ())));

        double progress = Math.clamp((double) order.getInt("elapsedTicks") / Math.max(1, order.getInt("totalTicks")), 0.14, 0.90);
        int initialCount = Math.max(16, (int) Math.round(sorted.size() * progress));

        // Always include keel foundation + helm + vertical spine under helm so Sable sublevel is valid immediately
        var initialLocal = new LinkedHashSet<BlockPos>();
        initialLocal.add(helmLocal);
        for (var e : sorted) {
            var pos = e.getKey();
            if (e.getValue().is(Rig.KEEL.get()) || (pos.getX() == helmLocal.getX() && pos.getZ() == helmLocal.getZ() && pos.getY() <= helmLocal.getY())) {
                initialLocal.add(pos);
            }
        }
        for (var e : sorted) {
            if (initialLocal.size() >= initialCount) break;
            initialLocal.add(e.getKey());
        }

        // Place initial skeleton blocks in world and assemble Sable sublevel
        var placedWorld = new ArrayList<BlockPos>(initialLocal.size());
        for (var rel : initialLocal) {
            var wp = origin.offset(rel);
            l.setBlock(wp, design.cells.get(rel), 2 | 16);
            placedWorld.add(wp);
        }
        BlockPos helmWorld = origin.offset(helmLocal);
        int pct = (int) Math.round(100.0 * initialLocal.size() / sorted.size());
        String label = "⚒ 在建 " + pct + "% · " + design.plan.nation() + design.name;
        int kind = nation == HarborStyle.CORSAIR ? 1 : 3;
        var ship = Keel.launch(l, null, helmWorld, placedWorld, kind, label, design.turn);
        if (ship == null) return null;

        // Restore any air pockets below sea level
        for (int x = -design.spanX; x <= design.spanX; x++) {
            for (int z = -design.spanZ; z <= design.spanZ; z++) {
                for (int y = IslandLayout.SEA_LEVEL + 1 - design.depth; y <= IslandLayout.SEA_LEVEL; y++) {
                    var q = origin.offset(x, y - origin.getY(), z);
                    if (l.getBlockState(q).isAir()) l.setBlock(q, Blocks.WATER.defaultBlockState(), 2 | 16);
                }
            }
        }

        // Queue remaining blocks relative to helm so they place cleanly into ship.center.offset(relToHelm)
        var queue = new ListTag();
        for (var e : sorted) {
            if (initialLocal.contains(e.getKey())) continue;
            var relToHelm = e.getKey().subtract(helmLocal);
            var bt = NbtUtils.writeBlockState(e.getValue());
            bt.putLong("rel", relToHelm.asLong());
            queue.add(bt);
        }

        var t = ship.tag;
        t.putBoolean("underConstruction", true);
        t.putInt("buildOrderId", order.getInt("id"));
        t.putString("buildPort", port.name());
        t.putInt("designType", designType);
        t.putString("nation", nation.getSerializedName());
        t.putBoolean("flagship", design.plan.flagship());
        t.putInt("rigClass", design.rigClass);
        t.putInt("length", design.length);
        t.putInt("width", design.width);
        t.putInt("max", design.cells.size());
        t.putInt("hp", Math.max(12, initialLocal.size()));
        t.putInt("buildTotal", design.cells.size());
        t.putInt("buildDone", initialLocal.size());
        t.putInt("buildPctBucket", pct / 10);
        t.put("buildQueue", queue);
        t.putBoolean("auto", false); // Unfinished ships cannot fire cannons until launched!
        Navigation.lockAnchor(ship);
        Campaign.get(l).setDirty();
        return ship;
    }

    /** Places the next bottom-up batch of hull/deck/mast blocks onto a live half-built ship. */
    private static void advanceHullBlocks(ServerLevel l, Keel ship, CompoundTag order) {
        var t = ship.tag;
        var queue = t.getList("buildQueue", Tag.TAG_COMPOUND);
        if (queue.isEmpty()) return;

        int totalTicks = Math.max(100, order.getInt("totalTicks"));
        int elapsed = order.getInt("elapsedTicks");
        int buildTotal = Math.max(1, t.getInt("buildTotal"));
        int buildDone = t.getInt("buildDone");
        int targetDone = elapsed >= totalTicks ? buildTotal : Math.min(buildTotal, (int) Math.round(buildTotal * (elapsed / (double) totalTicks)));
        int toPlace = elapsed >= totalTicks
            ? Math.min(queue.size(), 64)
            : Math.min(queue.size(), Math.min(56, Math.max(0, targetDone - buildDone)));
        if (toPlace <= 0) return;

        var blockLookup = l.holderLookup(Registries.BLOCK);
        int placed = 0;
        Vec3 lastEffectPos = null;
        for (int k = 0; k < toPlace; k++) {
            var entry = queue.getCompound(0);
            queue.remove(0);
            var rel = BlockPos.of(entry.getLong("rel"));
            var state = NbtUtils.readBlockState(blockLookup, entry);
            var plotPos = ship.center.offset(rel);
            if (!state.isAir()) {
                l.setBlock(plotPos, state, 2 | 16);
                placed++;
                if (k == 0 || k == toPlace - 1) lastEffectPos = ship.world(rel);
            }
        }
        buildDone += placed;
        t.putInt("buildDone", buildDone);
        // Scale live HP upward by newly added structure while preserving battle damage already taken!
        int maxHp = Math.max(1, t.getInt("max"));
        t.putInt("hp", Math.min(maxHp, Math.max(1, t.getInt("hp") + placed)));

        int pct = Math.min(99, (int) Math.round(100.0 * buildDone / buildTotal));
        if (pct / 10 != t.getInt("buildPctBucket")) {
            t.putInt("buildPctBucket", pct / 10);
            var plan = Armada.plan(t.getInt("designType"));
            String label = "⚒ 在建 " + pct + "% · " + (plan != null ? plan.nation() + plan.name() : "战舰") + " · " + ship.id;
            t.putString("name", label);
            ship.body.setName(label);
        }
        if (lastEffectPos != null) {
            l.sendParticles(ParticleTypes.CLOUD, lastEffectPos.x, lastEffectPos.y + 0.6, lastEffectPos.z, 5, 0.8, 0.5, 0.8, 0.03);
            l.sendParticles(ParticleTypes.CRIT, lastEffectPos.x, lastEffectPos.y + 0.8, lastEffectPos.z, 4, 0.7, 0.4, 0.7, 0.06);
            l.playSound(null, BlockPos.containing(lastEffectPos),
                placed > 20 ? SoundEvents.ANVIL_PLACE : SoundEvents.WOOD_PLACE, SoundSource.BLOCKS, 0.55f, 1.0f + l.random.nextFloat() * 0.2f);
        }
        Campaign.get(l).setDirty();
    }

    /** Finalizes a completed warship: credits Polity and launches the physical ship into active sea duty! */
    private static void completeOrder(ServerLevel l, Site port, CompoundTag order, Keel liveShip, HarborStyle nation) {
        var polity = Polity.get(l);
        String fleetId = order.getString("fleetId");
        Polity.Fleet assignedFleet = null;
        if (!fleetId.isEmpty()) {
            for (var f : polity.fleetsOf(nation)) {
                if (f.id.equals(fleetId)) { assignedFleet = f; break; }
            }
        }
        if (assignedFleet != null && assignedFleet.ships < assignedFleet.maxShips) {
            assignedFleet.ships++;
            if (assignedFleet.status == Polity.FleetStatus.REBUILDING && assignedFleet.ships >= 2 && assignedFleet.strength >= 65) {
                assignedFleet.status = Polity.FleetStatus.ACTIVE;
            }
        } else {
            assignedFleet = null;
            polity.ledger(nation).change(0, 0, 0, 1);
        }
        polity.setDirty();

        if (liveShip == null) return;
        int designType = order.getInt("designType");
        var design = new Slipway(designType, 0, 0, 0, 0, 0);
        var t = liveShip.tag;
        t.putBoolean("underConstruction", false);
        t.remove("buildQueue");
        t.remove("buildOrderId");
        t.remove("buildDone");
        t.remove("buildTotal");
        t.remove("buildPctBucket");

        // Re-index cannons, sails, deck tiles, berths, and masts from the completed blueprint
        BlockPos helmLocal = BlockPos.ZERO;
        for (var e : design.cells.entrySet()) {
            if (e.getValue().is(Rig.HELM.get())) { helmLocal = e.getKey(); break; }
        }
        var guns = new ArrayList<Long>();
        var deck = new ArrayList<Long>();
        int bunks = 0, ammo = 0, station = 0, anchor = 0;
        for (var e : design.cells.entrySet()) {
            var rel = e.getKey().subtract(helmLocal);
            var st = e.getValue();
            if (st.is(Rig.GUN.get())) guns.add(rel.asLong());
            if (st.is(Rig.BERTH.get())) { bunks++; t.putLong("sickbay", rel.asLong()); }
            if (st.is(Rig.LOCKER.get())) ammo++;
            if (st.is(Rig.PATCH.get())) { station++; t.putLong("workbench", rel.asLong()); }
            if (st.is(Rig.CAPSTAN.get())) anchor++;
            if (rel.getY() == -1 && st.isFaceSturdy(l, liveShip.center.offset(rel), Direction.UP)
                && !design.cells.containsKey(e.getKey().above()) && !design.cells.containsKey(e.getKey().above(2))) {
                deck.add(rel.above().asLong());
            }
        }
        t.putLongArray("guns", guns);
        t.putLongArray("deck", deck);
        t.putInt("bunks", bunks);
        t.putInt("locker", ammo);
        t.putInt("repair", station);
        t.putInt("anchor", anchor);
        t.putInt("sails", Math.max(t.getInt("sails"), design.sailArea()));
        int tonnageCap = design.length <= 12 ? 4 : Math.clamp(design.length * design.width / 21 + bunks * 4, 6, 60);
        t.putInt("cap", Math.min(tonnageCap, Math.max(4, deck.size())));
        t.putInt("ammo", 120);
        t.putInt("patches", 32);
        t.putBoolean("auto", true);

        var mastList = new ListTag();
        for (var m : design.masts) {
            var mt = new CompoundTag();
            mt.putFloat("x", m.x() - helmLocal.getX());
            mt.putFloat("y", m.y() - helmLocal.getY());
            mt.putFloat("z", m.z() - helmLocal.getZ());
            mt.putFloat("w", m.w());
            mt.putFloat("h", m.h());
            mt.putInt("shape", m.shape());
            mt.putInt("colA", m.colA());
            mt.putInt("colB", m.colB());
            mastList.add(mt);
        }
        t.put("masts", mastList);
        if (nation == HarborStyle.ASTRAL) {
            t.putBoolean("astralShip", true);
            t.putLong("astralShieldAt", l.getGameTime() + 500);
        }
        String shipName = (nation == HarborStyle.CORSAIR ? "黑湾 · " : design.plan.nation() + "水师 · ")
            + design.name + " · " + liveShip.id;
        t.putString("name", shipName);
        liveShip.body.setName(shipName);
        if (assignedFleet != null) {
            Projection.read(l).attach(t, assignedFleet.id);
            t.putString("fleetName", assignedFleet.name);
        }
        var pos = liveShip.position();
        l.playSound(null, BlockPos.containing(pos), SoundEvents.BELL_BLOCK, SoundSource.BLOCKS, 1.4f, 1.0f);
        l.playSound(null, BlockPos.containing(pos), SoundEvents.GENERIC_SPLASH, SoundSource.BLOCKS, 1.2f, 0.9f);
        l.sendParticles(ParticleTypes.SPLASH, pos.x, IslandLayout.SEA_LEVEL + 1.2, pos.z, 26, 3.0, 0.6, 3.0, 0.14);

        // Sail freshly launched warship straight out seaward via outbound gate & give slipway 15s cooldown before next keel!
        t.putLong("born", l.getGameTime());
        var berth = port.anchorage();
        t.putDouble("berthX", berth.x());
        t.putDouble("berthZ", berth.z());
        t.putInt("berthR", berth.radius());
        var outGate = HarborDispatch.outboundGate(port);
        Navigation.order(liveShip, "patrol", outGate.x, outGate.z, 0);
        Campaign.section(get(l).root, "slipwayCd").putLong(port.key(), WorldTime.now(l) + 300L);
        get(l).setDirty();
        Campaign.get(l).setDirty();
    }

    /** Called by Gunnery.damage when a half-built vessel is sunk on the slipway before completion! */
    static void onConstructionDestroyed(ServerLevel l, Keel ship) {
        var t = ship.tag;
        if (!t.getBoolean("underConstruction") || t.getBoolean("constructionLossReported")) return;
        t.putBoolean("constructionLossReported", true);
        // 2.11.6 Clear underConstruction & buildQueue on destruction so the sunk wreck despawns cleanly instead of lingering forever!
        t.putBoolean("underConstruction", false);
        t.remove("buildQueue");
        int orderId = t.getInt("buildOrderId");
        var data = get(l);
        var list = data.orders();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.getCompound(i).getInt("id") == orderId) {
                list.remove(i);
                data.setDirty();
                break;
            }
        }
        var nation = ship.nation();
        String portName = t.getString("buildPort");
        var plan = Armada.plan(t.getInt("designType"));
        String shipLabel = plan != null ? plan.name() : ship.name();
        String attacker = t.getString("attackerName");
        if (attacker.isEmpty()) attacker = "敌方舰队";
        if (nation != null && nation != HarborStyle.WILD) {
            CorpGuilds.onShock(l, nation, 0.18, 0.15, "船坞在建战舰遭先手击沉");
            int corp = Exchange.get(l).corpForNation(nation, true);
            Exchange.get(l).pushNews(l, "战报",
                attacker + "抢先突袭" + (portName.isEmpty() ? "" : portName) + "船坞，将尚未完工的「" + shipLabel + "」击沉于船台！",
                corp, -0.032, -1, 0, true);
        }
    }
}
