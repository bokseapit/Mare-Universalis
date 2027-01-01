package cn.archipelago;

import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.WallSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;

import static cn.archipelago.CivicLife.BuildingType.*;
import static cn.archipelago.IslandLayout.PLAZA_Y;

final class CivicLife extends SavedData {
    enum BuildingType { RESIDENCE, TAVERN, WEAPON_SHOP, ARMOR_SHOP, GROCER, ASTRAL_SHOP, EXCHANGE_HALL, CORP_HQ, GUILD_HALL }

    /** The footprint center and entrance direction are site-local. The floor block uses world Y. */
    record BuildingSlot(BuildingType type, int localX, int localZ, Direction front, int floorY) {}

    private enum GuardDuty { STATIONARY, PATROL }
    private enum Crime {
        BRAWL("brawl", "街头斗殴", 15, 2, 1), MUG("mug", "当街抢劫", 35, 4, 1),
        PICK("pick", "扒手行窃", 25, 1, 0);

        final String key, title;
        final int silver, honor, reputation;

        Crime(String key, String title, int silver, int honor, int reputation) {
            this.key = key;
            this.title = title;
            this.silver = silver;
            this.honor = honor;
            this.reputation = reputation;
        }
    }

    private record Incident(Crime crime, List<Folk> suspects, Folk victim, long expires, BlockPos scene) {
        void clear(Folk except) {
            for (Folk suspect : suspects) if (suspect != except && suspect.isAlive()) suspect.discard();
        }
    }

    record Offer(ItemStack stack, int silver, int rations) {
        Offer(ItemStack stack, int silver) { this(stack, silver, 0); }
        Offer(Item item, int count, int silver) { this(new ItemStack(item, count), silver); }
    }

    private record Errand(Item item, int count, String recipient, String title, int silver) {}
    private record PortPlan(List<BuildingSlot> slots, List<BuildingSlot> homes, List<BlockPos> patrol,
                            List<BlockPos> posts, java.util.EnumMap<BuildingType, BuildingSlot> nearestShops) {}

    private static final String MANAGED = "archipelago.civic.managed";
    private static final String PATROL_STEP = "archipelago.civic.patrol";
    private static final String PATROL_POS = "archipelago.civic.patrolPos";
    private static final String POST_OK = "archipelago.civic.postOk";
    private static final String SHOP_OK = "archipelago.civic.shopOk";
    private static final String RES_STOP = "archipelago.civic.resStop";
    private static final String RES_POS = "archipelago.civic.resPos";
    private static final String CRIME_TARGET = "archipelago.civic.target";
    static final String TACTIC = "archipelago.civic.tactic";
    private static final java.util.concurrent.ConcurrentHashMap<String, PortPlan> PLAN_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int PLAYER_RANGE = 104;
    private static final int TALK_RANGE = 8;
    private static final int CRIME_RADIUS = 48;
    private static final int CRIME_DURATION = 20 * 90;
    private static final int MAX_INCIDENTS = 8;
    private static final Factory<CivicLife> FACTORY = new Factory<>(CivicLife::new, (tag, registries) -> new CivicLife(tag));
    private static final List<BuildingType> SHOPS = List.of(WEAPON_SHOP, ARMOR_SHOP, GROCER);
    private static final List<EquipmentSlot> ARMOR_SLOTS = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
        EquipmentSlot.LEGS, EquipmentSlot.FEET);

    private final CompoundTag records;
    private final Map<String, Incident> incidents = new HashMap<>();
    private final Set<String> signedPorts = new java.util.HashSet<>();
    private final Map<String, BlockPos> standCache = new HashMap<>();
    private record WarAlertCache(long tick, int popCount, boolean alert, List<LivingEntity> candidates) {}
    private final Map<String, WarAlertCache> alertCache = new HashMap<>();

    private CivicLife() { this(new CompoundTag()); }
    private CivicLife(CompoundTag tag) { records = tag; }

    static CivicLife get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, "archipelago_civic");
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        return records.copy();
    }

    static List<BuildingSlot> buildingCatalog(Site site, long seed) {
        if (site == null || site.resource() || site.frontier()) return List.of();
        return portPlan(site, seed).slots();
    }

    private static PortPlan portPlan(Site site, long seed) {
        if (PLAN_CACHE.size() > 512) PLAN_CACHE.clear();
        return PLAN_CACHE.computeIfAbsent(seed + ":" + site.key(), unused -> computePortPlan(site, seed));
    }

    private static PortPlan computePortPlan(Site site, long seed) {
        var slots = computeBuildingCatalog(site, seed);
        var homes = homes(site, slots);
        var nearest = new java.util.EnumMap<BuildingType, BuildingSlot>(BuildingType.class);
        for (BuildingType t : BuildingType.values()) {
            if (t == RESIDENCE) continue;
            var best = nearestShop(site, slots, t);
            if (best != null) nearest.put(t, best);
        }
        return new PortPlan(slots, homes, patrolRoute(site, slots), guardPosts(site, slots), nearest);
    }

    private static List<BuildingSlot> computeBuildingCatalog(Site site, long seed) {
        if (site.resource()) return List.of();
        var random = new Random(SeaTerrain.mix(seed, site.x(), site.z()));
        var slots = new ArrayList<BuildingSlot>();
        if (!site.capital()) {
            for (int side : HarborPlan.SIDES) {
                int offset = random.nextInt(2);
                slots.add(new BuildingSlot(RESIDENCE, side * 15, -31 - offset, Direction.SOUTH, PLAZA_Y + 4));
                slots.add(new BuildingSlot(side < 0 ? WEAPON_SHOP : ARMOR_SHOP, side * 10, -12, Direction.SOUTH, PLAZA_Y));
                BuildingType outerType = site.style() == HarborStyle.CORSAIR
                    ? (side < 0 ? TAVERN : TAVERN)
                    : (side < 0 ? GROCER : TAVERN);
                slots.add(new BuildingSlot(outerType, side * 25, -11 - offset, Direction.SOUTH, PLAZA_Y));
                int hallX = site.style() == HarborStyle.NORTHERN ? 22 : 21;
                slots.add(new BuildingSlot(EXCHANGE_HALL, side * hallX, 6, Direction.SOUTH, PLAZA_Y));
            }
            return List.copyOf(slots);
        }

        var map = CapitalMap.of(site.style());
        var houses = new ArrayList<CapitalMap.Lot>();
        var built = new ArrayList<CapitalMap.Lot>();
        int homes = 0;
        for (var lot : map.lots) {
            if (!lot.hall()) {
                int n = ++homes;
                // Apply the capital's original skip quota before assigning functions.
                if ((n * 3 + 5) / 11 != ((n - 1) * 3 + 5) / 11) continue;
                houses.add(lot);
            }
            built.add(lot);
        }
        houses.sort(Comparator.comparingInt(lot -> distanceSquared(lot.x(), lot.z() - 12)));
        var commercial = new ArrayList<>(houses.subList(0, Math.min(site.style() == HarborStyle.CORSAIR ? 13 : 11, houses.size())));
        Collections.shuffle(commercial, random);
        var uses = new ArrayList<>(SHOPS);
        uses.add(TAVERN);
        if (site.style() == HarborStyle.CORSAIR) {
            // 2.15.0 Pirate haven boasts 4 bustling grand taverns open all night!
            uses.add(TAVERN);
            uses.add(TAVERN);
            uses.add(TAVERN);
        } else {
            uses.add(ASTRAL_SHOP);
        }
        uses.add(GUILD_HALL);
        uses.add(SHOPS.get(random.nextInt(SHOPS.size())));
        for (var lot : built) {
            int index = commercial.indexOf(lot);
            BuildingType use = lot.hall() ? EXCHANGE_HALL : index >= 0 && index < uses.size() ? uses.get(index) : RESIDENCE;
            slots.add(new BuildingSlot(use, lot.x(), lot.z(), lot.front(), PLAZA_Y));
        }
        // 1.9.5 Two monumental Corporate Headquarters built on cleared outer-city avenue blocks!
        slots.add(new BuildingSlot(CORP_HQ, -76, -115, Direction.SOUTH, PLAZA_Y));
        slots.add(new BuildingSlot(CORP_HQ, 76, -115, Direction.SOUTH, PLAZA_Y));
        return List.copyOf(slots);
    }

    private static int distanceSquared(int x, int z) { return x * x + z * z; }

    private static BlockPos world(Site site, int x, int y, int z) {
        return new BlockPos(site.x() + site.rotateX(x, z), y, site.z() + site.rotateZ(x, z));
    }

    private static BlockPos at(Site site, BuildingSlot slot, int along, int across) {
        Direction front = slot.front();
        Direction right = front.getCounterClockWise();
        return world(site, slot.localX() + front.getStepX() * along + right.getStepX() * across, slot.floorY() + 1,
            slot.localZ() + front.getStepZ() * along + right.getStepZ() * across);
    }

    private static BlockPos entrance(Site site, BuildingSlot slot) {
        return at(site, slot, 6, 0);
    }

    static BlockPos slotEntrance(Site site, BuildingSlot slot) {
        return entrance(site, slot);
    }

    static BlockPos slotCenter(Site site, BuildingSlot slot) {
        return world(site, slot.localX(), slot.floorY() + 1, slot.localZ());
    }

    static BlockPos slotSignPos(Site site, BuildingSlot slot) {
        boolean hall = slot.type() == EXCHANGE_HALL;
        boolean corpHq = slot.type() == CORP_HQ;
        int along = corpHq ? 10 : hall ? (site.capital() ? 5 : 6) : 6;
        int dy = corpHq ? 6 : hall ? 5 : 4;
        Direction front = slot.front();
        return world(site, slot.localX() + front.getStepX() * along, slot.floorY() + dy,
            slot.localZ() + front.getStepZ() * along);
    }

    static void setSlotSign(ServerLevel l, Site site, BuildingSlot slot, String l1, String l2, String l3, DyeColor color) {
        if (l == null || site == null || slot == null) return;
        BlockPos pos = slotSignPos(site, slot);
        if (!l.hasChunkAt(pos)) return;
        Direction worldFront = rotateDir(slot.front(), site.turn());
        if (!(l.getBlockState(pos).getBlock() instanceof WallSignBlock)) {
            if (l.isEmptyBlock(pos)) {
                l.setBlock(pos, Blocks.SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, worldFront), 2);
            } else {
                BlockPos alt = pos.relative(worldFront);
                if (l.hasChunkAt(alt) && l.isEmptyBlock(alt)) {
                    l.setBlock(alt, Blocks.SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, worldFront), 2);
                    pos = alt;
                }
            }
        }
        writeGlowingSign(l, pos, l1, l2, l3, color);
    }

    static void restoreDefaultSlotSign(ServerLevel l, Site site, BuildingSlot slot) {
        if (slot == null) return;
        switch (slot.type()) {
            case WEAPON_SHOP -> setSlotSign(l, site, slot, "⚔ 武器坊", "制式兵刃 · 火器", "入内与掌柜交易", DyeColor.RED);
            case ARMOR_SHOP -> setSlotSign(l, site, slot, "🛡 盔甲铺", "各国甲胄 · 战靴", "入内与掌柜交易", DyeColor.CYAN);
            case GROCER -> setSlotSign(l, site, slot, "🌾 粮草行", "行军口粮 · 补给", "入内与掌柜交易", DyeColor.LIME);
            case TAVERN -> {
                if (site.style() == HarborStyle.CORSAIR) {
                    setSlotSign(l, site, slot, "☠ 黑湾大酒馆", "彻夜营业 · 朗姆豪饮", "招兵买马 · 江湖情报", DyeColor.RED);
                } else {
                    setSlotSign(l, site, slot, "🍺 港口酒馆", "招募士兵 · 非凡者", "打听群岛情报", DyeColor.ORANGE);
                }
            }
            case RESIDENCE -> setSlotSign(l, site, slot, "🏠 空置民宅", "港口私宅 · 待售", "按 J 可购置", DyeColor.WHITE);
            default -> {}
        }
    }

    static BlockPos insideSlot(ServerLevel l, Site site, BuildingSlot slot) {
        return inside(l, site, slot);
    }

    private static BlockPos inside(ServerLevel l, Site site, BuildingSlot slot) {
        if (slot == null) return null;
        var pos = at(site, slot, 2, 0);
        return Settlements.safe(l, pos) ? pos : null;
    }

    /** 1.5.0 Populates clear glowing Chinese signboards over every functional harbor building & arena gate. */
    private void ensureBuildingSigns(ServerLevel l, Site site, List<BuildingSlot> slots) {
        if (!signedPorts.add(site.key())) return;
        var corpNames = CorpGuilds.corpNamesFor(site.style());
        int corpIdx = 0;
        for (BuildingSlot slot : slots) {
            if (slot.type() == RESIDENCE) continue;
            boolean hall = slot.type() == EXCHANGE_HALL;
            boolean corpHq = slot.type() == CORP_HQ;
            int along = corpHq ? 10 : hall ? (site.capital() ? 5 : 6) : 6;
            int dy = corpHq ? 6 : hall ? 5 : 4;
            Direction front = slot.front();
            Direction right = front.getCounterClockWise();
            BlockPos pos = world(site,
                slot.localX() + front.getStepX() * along + right.getStepX() * 0,
                slot.floorY() + dy,
                slot.localZ() + front.getStepZ() * along + right.getStepZ() * 0);
            if (!l.hasChunkAt(pos)) continue;
            // 2.11.8 Stock Exchange merged into Bank: never place "交易所大厅" signboard on warehouses/halls,
            // and clear any legacy warehouse rooftop exchange sign from older saves.
            if (hall) {
                if (l.getBlockState(pos).getBlock() instanceof WallSignBlock
                    && l.getBlockEntity(pos) instanceof SignBlockEntity oldSign) {
                    String line0 = oldSign.getFrontText().getMessage(0, false).getString();
                    if (line0.contains("交易所") || line0.contains("证券")) {
                        l.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
                continue;
            }
            Direction worldFront = rotateDir(front, site.turn());
            if (!(l.getBlockState(pos).getBlock() instanceof WallSignBlock) && l.isEmptyBlock(pos)) {
                l.setBlock(pos, Blocks.SPRUCE_WALL_SIGN.defaultBlockState().setValue(WallSignBlock.FACING, worldFront), 2);
            }
            String title, sub, hint;
            DyeColor color;
            switch (slot.type()) {
                case WEAPON_SHOP -> { title = "⚔ 武器坊"; sub = "制式兵刃 · 火器"; hint = "入内与掌柜交易"; color = DyeColor.RED; }
                case ARMOR_SHOP -> { title = "🛡 盔甲铺"; sub = "各国甲胄 · 战靴"; hint = "入内与掌柜交易"; color = DyeColor.CYAN; }
                case GROCER -> { title = "🌾 粮草行"; sub = "行军口粮 · 补给"; hint = "入内与掌柜交易"; color = DyeColor.LIME; }
                case TAVERN -> { title = "🍺 港口酒馆"; sub = "招募士兵 · 非凡者"; hint = "打听群岛情报"; color = DyeColor.ORANGE; }
                case ASTRAL_SHOP -> { title = "✦ 天驱秘仪行"; sub = "非凡灵材 · 法宝"; hint = "秘仪行专营"; color = DyeColor.PURPLE; }
                case CORP_HQ -> {
                    String cname = corpIdx < corpNames.size() ? corpNames.get(corpIdx) : "上市企业总部";
                    corpIdx++;
                    title = "🏛 企业总部"; sub = cname; hint = "军资船材 · 公共建筑"; color = DyeColor.YELLOW;
                }
                case GUILD_HALL -> {
                    title = "⚑ 商帮堂口"; sub = CorpGuilds.guildName(site.style()); hint = "本地势力 · 公共建筑"; color = DyeColor.MAGENTA;
                }
                default -> { continue; }
            }
            writeGlowingSign(l, pos, title, sub, hint, color);
        }
        // Also label the Tournament Arena Gate clearly!
        var theme = Tournaments.arenaTheme(site);
        boolean cap = site.capital();
        int[] arenaSpec = Waterfront.arenaLocalPos(site);
        BlockPos gatePos;
        if (theme == Tournaments.ArenaTheme.LAND_PIT) {
            int cz = arenaSpec[1], r = arenaSpec[2], y = cap ? 4 : 8;
            gatePos = world(site, arenaSpec[0], PLAZA_Y + y, cz + r);
        } else {
            boolean ruins = theme == Tournaments.ArenaTheme.MARINE_RUINS;
            gatePos = world(site, arenaSpec[0], PLAZA_Y + (ruins ? 4 : 5), arenaSpec[1] - arenaSpec[2] - 1);
        }
        if (l.hasChunkAt(gatePos)) {
            writeGlowingSign(l, gatePos, "🏆 比武竞技场", theme.label, "乱战/比武 · 码头司仪", DyeColor.YELLOW);
        }
        RealEstate.refreshPortSigns(l, site, slots);
    }

    private static Direction rotateDir(Direction dir, int turns) {
        Direction out = dir;
        for (int i = 0; i < Math.floorMod(turns, 4); i++) out = out.getClockWise();
        return out;
    }

    private static void writeGlowingSign(ServerLevel l, BlockPos pos, String l1, String l2, String l3, DyeColor color) {
        if (!(l.getBlockEntity(pos) instanceof SignBlockEntity sign)) return;
        SignText text = new SignText()
            .setColor(color)
            .setHasGlowingText(true)
            .setMessage(0, Component.literal("━━━━━"))
            .setMessage(1, Component.literal(l1))
            .setMessage(2, Component.literal(l2))
            .setMessage(3, Component.literal(l3));
        sign.setText(text, true);
        sign.setText(text, false);
        sign.setChanged();
        l.sendBlockUpdated(pos, sign.getBlockState(), sign.getBlockState(), 3);
    }

    static void tick(ServerLevel l, Map<String, Folk> live, Set<String> active) {
        var chart = WorldChart.of(l.getSeed());
        Map<Site, List<ServerPlayer>> ports = new LinkedHashMap<>();
        for (ServerPlayer player : l.players()) {
            if (player.isSpectator() || !player.isAlive()) continue;
            Site site = chart.at(player.getBlockX(), player.getBlockZ());
            if (site != null && !site.resource() && !site.frontier()) ports.computeIfAbsent(site, unused -> new ArrayList<>()).add(player);
        }
        var state = get(l);
        state.updateIncidents(l, ports, live, active);
        for (var port : ports.entrySet()) {
            Site site = port.getKey();
            List<ServerPlayer> players = port.getValue();
            List<BuildingSlot> slots = buildingCatalog(site, l.getSeed());
            state.ensureBuildingSigns(l, site, slots);
            staff(l, site, slots, players, live, active);
            projectCityPatrols(l, site, players, live, active);
            CorpGuilds.populateCity(l, site, slots, players, live, active);
            manageGuardsAndCitizens(l, site, live);
            if (site.style() == HarborStyle.CORSAIR) {
                tickPirateNightGangClash(l, site, players, live, active);
                if (!state.incidents.containsKey(site.key())) {
                    long now = l.getGameTime();
                    var schedule = Campaign.section(Campaign.section(state.records, "piratePorts"), site.key());
                    boolean isNight = night(l);
                    if (!schedule.contains("next")) {
                        schedule.putLong("next", now + (isNight ? 400 + l.random.nextInt(400) : 1200 + l.random.nextInt(1200)));
                        state.setDirty();
                    } else if (now >= schedule.getLong("next")) {
                        for (ServerPlayer player : players) {
                            if (triggerPirateEventNow(l, site, player, live, active)) break;
                        }
                        if (!state.incidents.containsKey(site.key())) {
                            schedule.putLong("next", now + 200);
                            state.setDirty();
                        }
                    }
                }
            }
        }
    }

    private static void staff(ServerLevel l, Site site, List<BuildingSlot> slots, List<ServerPlayer> players,
                              Map<String, Folk> live, Set<String> active) {
        var plan = portPlan(site, l.getSeed());
        for (BuildingType type : SHOPS) {
            BuildingSlot shop = plan.nearestShops().get(type);
            if (shop == null) continue;
            String role = switch (type) {
                case WEAPON_SHOP -> "wpn";
                case ARMOR_SHOP -> "arm";
                case GROCER -> "gro";
                default -> throw new IllegalArgumentException("Unknown shop " + type);
            };
            String key = "civic:" + role + ":" + site.key();
            keepStaff(l, site, key, inside(l, site, shop), players, live, active, Folk.Job.TRADE, shopTitle(role), 0);
        }
        var homes = plan.homes();
        boolean nightOpen = isAlwaysOpenNightPort(site);
        int count = Math.min(site.capital() ? (nightOpen ? 5 : 4) : 2, homes.size());
        boolean isNight = night(l);
        boolean closeStalls = isNight && !nightOpen;
        for (int i = 0; i < count; i++) {
            String key = "civic:stall:" + site.key() + ":" + i;
            Folk old = live.get(key);
            if (old != null && old.isAlive()) {
                if (players.stream().anyMatch(player -> player.distanceToSqr(old) <= PLAYER_RANGE * PLAYER_RANGE)) {
                    active.add(key);
                    continue;
                }
            }
            var home = inside(l, site, homes.get(i));
            var stand = closeStalls ? null : marketStand(l, site, i);
            BlockPos spawn = closeStalls ? home : (stand != null ? stand : home);
            keepStaff(l, site, key, spawn, players, live, active, Folk.Job.TRADE, nightOpen ? "黑湾夜市摊贩" : "街头摊贩", i);
        }
        // 2.15.0 Pirate Island Grand Taverns: every grand tavern has its own innkeeper + lively all-night tavern patrons!
        if (nightOpen) {
            int tIdx = 0;
            for (var sl : slots) {
                if (sl.type() != TAVERN) continue;
                int idx = tIdx++;
                BlockPos barPos = inside(l, site, sl);
                if (idx > 0 && barPos != null) {
                    keepStaff(l, site, "civic:tavern:" + site.key() + ":" + idx, barPos, players, live, active,
                        Folk.Job.INN, "黑湾大酒馆老板", 20 + idx);
                }
                BlockPos porch = Settlements.nearby(l, entrance(site, sl), 4);
                if (porch != null && idx < 4) {
                    keepStaff(l, site, "civic:reveler:" + site.key() + ":" + idx, porch, players, live, active,
                        Folk.Job.CITIZEN, isNight ? "夜饮海盗水手" : "黑湾酒客", 40 + idx);
                }
            }
        }
    }

    // ==================== 2.10.0 NUMERICAL-WORLD CITY GUARD PATROLS (DISTANCE-PROJECTED) ====================

    private static final double PATROL_SPEED = 0.085; // blocks/tick along numerical circuit
    private static final double PATROL_PROJECT_RANGE = 76.0;
    private static final double PATROL_KEEP_RANGE = 104.0;
    static final String PATROL_PREFIX = "patrol:";

    record NumericalPatrol(int index, BlockPos position, BlockPos nextWaypoint) {}

    private static List<List<BlockPos>> patrolCircuits(Site site) {
        int[][][] raw = site.capital()
            ? new int[][][]{
                {{0, -68}, {-34, -24}, {0, 4}, {34, -24}},                          // 0: Palace & Inner Plaza
                {{-28, 22}, {0, 22}, {28, 22}, {18, 4}, {-18, 4}},                  // 1: Docks & Bazaar
                {{-76, -100}, {-76, -118}, {-51, -140}, {0, -140}, {-51, -100}},    // 2: West Outer City & Corp HQ
                {{76, -100}, {76, -118}, {51, -140}, {101, -60}, {101, 20}}         // 3: East Outer City & Residences
            }
            : new int[][][]{
                {{-24, 15}, {0, 18}, {24, 15}, {0, 4}},                             // 0: Quay & Front Street
                {{-24, -22}, {0, -23}, {24, -22}, {28, -4}, {-28, -4}}              // 1: Upper Terrace & Residences
            };
        var out = new ArrayList<List<BlockPos>>(raw.length);
        for (int[][] circuit : raw) {
            var pts = new ArrayList<BlockPos>(circuit.length);
            for (int[] c : circuit) {
                int y = !site.capital() && c[1] <= -20 ? PLAZA_Y + 5 : PLAZA_Y + 1;
                pts.add(world(site, c[0], y, c[1]));
            }
            out.add(pts);
        }
        return out;
    }

    /** Computes deterministic numerical-world positions of all fixed guard patrol routes for a city at `worldTime`. */
    static List<NumericalPatrol> numericalPatrols(Site site, long worldTime) {
        if (site == null || site.resource() || site.frontier()) return List.of();
        var circuits = patrolCircuits(site);
        var result = new ArrayList<NumericalPatrol>(circuits.size());
        for (int idx = 0; idx < circuits.size(); idx++) {
            var pts = circuits.get(idx);
            int n = pts.size();
            double totalLen = 0.0;
            double[] segLen = new double[n];
            for (int i = 0; i < n; i++) {
                BlockPos a = pts.get(i), b = pts.get((i + 1) % n);
                segLen[i] = Math.max(1.0, Math.hypot(b.getX() - a.getX(), b.getZ() - a.getZ()));
                totalLen += segLen[i];
            }
            double phase = (idx * 43.0 + Math.floorMod(site.key().hashCode(), 37)) % totalLen;
            double dist = (worldTime * PATROL_SPEED + phase) % totalLen;
            if (dist < 0) dist += totalLen;
            double acc = 0.0;
            BlockPos pos = pts.get(0);
            BlockPos nextWp = pts.get(1 % n);
            for (int i = 0; i < n; i++) {
                if (dist <= acc + segLen[i] || i == n - 1) {
                    double t = Math.clamp((dist - acc) / segLen[i], 0.0, 1.0);
                    BlockPos a = pts.get(i), b = pts.get((i + 1) % n);
                    int wx = (int) Math.round(a.getX() + (b.getX() - a.getX()) * t);
                    int wy = (int) Math.round(a.getY() + (b.getY() - a.getY()) * t);
                    int wz = (int) Math.round(a.getZ() + (b.getZ() - a.getZ()) * t);
                    pos = new BlockPos(wx, wy, wz);
                    nextWp = b;
                    break;
                }
                acc += segLen[i];
            }
            result.add(new NumericalPatrol(idx, pos, nextWp));
        }
        return result;
    }

    /** Projects numerical-world city patrols into physical Guard NPCs strictly by player observation distance. */
    static void projectCityPatrols(ServerLevel l, Site site, List<ServerPlayer> players,
                                   Map<String, Folk> live, Set<String> active) {
        projectCityPatrols(l, site, players, live, active, l.getGameTime() % 20 == 0);
    }

    static void projectCityPatrols(ServerLevel l, Site site, List<ServerPlayer> players,
                                   Map<String, Folk> live, Set<String> active, boolean maySpawn) {
        if (site == null || site.resource() || site.frontier() || players.isEmpty()) return;
        var chart = WorldChart.of(l.getSeed());
        var ctrl = WorldDirector.controlOf(l, chart, site);
        // Pirate Haven is lawless (no city police patrols); wiped-out garrisons project no phantom patrols!
        if (ctrl.lawless()) return;
        HarborStyle ownerFlag = ctrl.dressStyle();
        if (Campaign.get(l).town(site, l).getInt("guard") <= 0) return;

        long worldTime = WorldTime.now(l);
        var patrols = numericalPatrols(site, worldTime);
        boolean warAlert = cachedPortWarAlert(l, site);
        for (var np : patrols) {
            String key = PATROL_PREFIX + site.key() + ":" + np.index();
            Folk existing = live.get(key);
            if (existing != null && existing.isAlive()) {
                if (existing.style != ownerFlag) {
                    existing.discard();
                    live.remove(key);
                } else {
                    boolean keep = RealEstate.pursuing(l, existing) || existing.getTarget() != null
                        || players.stream().anyMatch(p -> p.distanceToSqr(existing) <= PATROL_KEEP_RANGE * PATROL_KEEP_RANGE);
                    if (keep) {
                        active.add(key);
                        if (!warAlert && !Sparring.busy(existing) && !RealEstate.pursuing(l, existing) && existing.getTarget() == null) {
                            BlockPos dest = Settlements.nearby(l, np.nextWaypoint(), 4);
                            if (dest != null && !Sparring.nearRing(l, dest, 12.0) && dest.distSqr(existing.blockPosition()) > 9) {
                                existing.mode = "peace";
                                existing.order = dest;
                                existing.walk(dest, 0.96);
                            }
                        }
                    }
                    continue;
                }
            }
            if (!maySpawn) continue;
            boolean inProjectRange = players.stream().anyMatch(
                p -> np.position().distSqr(p.blockPosition()) <= PATROL_PROJECT_RANGE * PATROL_PROJECT_RANGE);
            if (!inProjectRange) continue;
            if (Campaign.get(l).cooling(key, l.getGameTime())) continue;
            if (!l.hasChunkAt(np.position())) continue;
            BlockPos safe = Settlements.nearby(l, np.position(), 5);
            if (safe == null || !l.getFluidState(safe).isEmpty()) continue;

            var guard = new Folk(Folk.TYPE.get(), l);
            guard.site = site;
            guard.key = key;
            guard.home = safe;
            guard.index = 90 + np.index();
            guard.customTitle = ctrl.kind() == WorldDirector.ControlKind.PLAYER_FIEF ? "直辖巡逻卫兵" : "城防巡逻卫兵";
            long id = SeaTerrain.mix(l.getSeed() ^ 0x5A3CL, site.x() + np.index() * 37, site.z() - np.index() * 29);
            guard.dress(Folk.Job.GUARD, ownerFlag, Folk.identity(ownerFlag, id), site.capital() ? 3 : 2, np.index() % 2, id);
            guard.moveTo(safe.getX() + 0.5, safe.getY(), safe.getZ() + 0.5, site.yaw(), 0);
            if (l.addFreshEntity(guard)) {
                live.put(key, guard);
                active.add(key);
            }
        }
    }

    private static BuildingSlot nearestShop(Site site, List<BuildingSlot> slots, BuildingType type) {
        return slots.stream().filter(slot -> slot.type() == type)
            .min(Comparator.comparingDouble(slot -> entrance(site, slot).distSqr(world(site, 0, PLAZA_Y + 1, 18))))
            .orElse(null);
    }

    private static List<BuildingSlot> homes(Site site, List<BuildingSlot> slots) {
        return slots.stream().filter(slot -> slot.type() == RESIDENCE)
            .sorted(Comparator.comparingDouble(slot -> entrance(site, slot).distSqr(world(site, 0, PLAZA_Y + 1, 18))))
            .toList();
    }

    private static void keepStaff(ServerLevel l, Site site, String key, BlockPos pos, List<ServerPlayer> players,
                                  Map<String, Folk> live, Set<String> active, Folk.Job job, String title, int index) {
        var old = live.get(key);
        if (old != null && old.isAlive()) {
            if (players.stream().anyMatch(player -> player.distanceToSqr(old) <= PLAYER_RANGE * PLAYER_RANGE)
                || pos != null && observed(players, pos)) active.add(key);
            return;
        }
        if (pos == null || !observed(players, pos) || l.getGameTime() % 40 != 0
            || Campaign.get(l).cooling(key, l.getGameTime())) return;
        if (spawn(l, site, key, pos, live, job, title, index) != null) active.add(key);
    }

    private static boolean observed(List<ServerPlayer> players, BlockPos pos) {
        return players.stream().anyMatch(player -> pos.distSqr(player.blockPosition()) <= PLAYER_RANGE * PLAYER_RANGE);
    }

    private static Folk spawn(ServerLevel l, Site site, String key, BlockPos pos, Map<String, Folk> live,
                              Folk.Job job, String title, int index) {
        var folk = new Folk(Folk.TYPE.get(), l);
        folk.site = site;
        folk.key = key;
        folk.home = pos;
        folk.index = index;
        folk.customTitle = title;
        long id = SeaTerrain.mix(l.getSeed() + key.hashCode(), site.x(), site.z());
        folk.dress(job, site.style(), Folk.identity(site.style(), id), 2, 1, id);
        folk.moveTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5, site.yaw(), 0);
        if (!l.addFreshEntity(folk)) return null;
        live.put(key, folk);
        return folk;
    }

    private static long timeOfDay(ServerLevel l) { return Math.floorMod(l.getDayTime(), 24000L); }
    private static boolean night(ServerLevel l) { return timeOfDay(l) >= 12200; }
    /** 2.15.0 Pirate Haven (CORSAIR) never shuts down at night — taverns, stalls & revelers stay bustling 24/7! */
    static boolean isAlwaysOpenNightPort(Site site) { return site != null && site.style() == HarborStyle.CORSAIR; }

    private static BlockPos marketStand(ServerLevel l, Site site, int index) {
        String ck = site.key() + ":" + index;
        var state = get(l);
        BlockPos cached = state.standCache.get(ck);
        if (cached != null && Settlements.safe(l, cached)) return cached;
        int x = (index % 2 == 0 ? -1 : 1) * (7 + 5 * (index / 2));
        BlockPos found = Settlements.nearby(l, world(site, x, PLAZA_Y + 1, 19), 4);
        if (found != null) state.standCache.put(ck, found);
        return found;
    }

    static void onSiteOwnershipChanged(ServerLevel l, Site site) {
        if (l == null || site == null) return;
        String patrolPrefix = PATROL_PREFIX + site.key() + ":";
        for (var f : new ArrayList<>(Folk.ALL_LIVE)) {
            if (f != null && f.level() == l && f.isAlive() && f.key.startsWith(patrolPrefix)) {
                f.discard();
            }
        }
        get(l).alertCache.remove(site.key());
    }

    void invalidateSiteAlert(Site site) {
        if (site != null) alertCache.remove(site.key());
    }

    private static boolean local(Folk folk, Site site) {
        return site != null && folk.isAlive() && folk.site != null && folk.site.key().equals(site.key())
            && folk.captain == null && !folk.onDeck
            && !folk.key.startsWith("landing:") && !folk.key.startsWith("sortie:")
            && !folk.key.startsWith("jailguard:") && !folk.key.startsWith("piratebrawl:") && !folk.key.startsWith("pirategang:")
            && !folk.key.startsWith(RealEstate.SHOP_STAFF_PREFIX) && !folk.key.startsWith("nearfish:")
            && !folk.key.startsWith("colony:") && !folk.key.startsWith("cgarrison:") && !folk.key.startsWith("cpunitive:")
            && !Tournaments.isHerald(folk) && !Tournaments.isArenaFighter(folk)
            && !WanderingMystics.isWanderer(folk);
    }

    private static boolean citizen(Folk f) {
        return f.job == Folk.Job.CITIZEN && f.site != null && f.key.startsWith("c:" + f.site.key() + ":");
    }

    /** 1.9.9 True for ranged/firearm/control/support Mystic pathways; false for frontline melee/tank pathways (0,1,3). */
    static boolean isRangedOrSupportMystic(Folk f) {
        int path = f.effectiveMysticPath();
        if (path == 0 || path == 1 || path == 3) return false;
        if (path >= 0) return true;
        return f.branch == 2;
    }

    /** 2.4.1 In-memory port threat collector (replaces 1,600-chunk 640x68x640 getEntitiesOfClass scans!). */
    private static List<LivingEntity> collectPortCandidates(ServerLevel l, Site site, int rad) {
        var out = new ArrayList<LivingEntity>();
        double sx = site.x(), sz = site.z();
        double minY = PLAZA_Y - 24, maxY = PLAZA_Y + 44;
        for (var p : l.players()) {
            if (p.isAlive() && !p.isSpectator()
                && Math.abs(p.getX() - sx) <= rad && Math.abs(p.getZ() - sz) <= rad
                && p.getY() >= minY && p.getY() <= maxY) out.add(p);
        }
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.level() == l && f.isAlive() && !f.isRemoved()
                && Math.abs(f.getX() - sx) <= rad && Math.abs(f.getZ() - sz) <= rad
                && f.getY() >= minY && f.getY() <= maxY) out.add(f);
        }
        for (var m : Monsters.LIVE) {
            if (m != null && m.level() == l && m.isAlive() && !m.isRemoved()
                && Math.abs(m.getX() - sx) <= rad && Math.abs(m.getZ() - sz) <= rad
                && m.getY() >= minY && m.getY() <= maxY) out.add(m);
        }
        return out;
    }

    private static WarAlertCache scanPort(ServerLevel l, Site site) {
        long now = l.getGameTime();
        int popCount = Folk.ALL_LIVE.size() + Monsters.LIVE.size();
        var state = get(l);
        var cached = state.alertCache.get(site.key());
        if (cached != null && cached.tick() == now && cached.popCount() == popCount) return cached;
        boolean siege = Sieges.get(l).siegeAt(site) != null;
        boolean hostileShipNear = Gunnery.hasHostileShipInRange(l, site);
        int rad = site.radius() + (siege || hostileShipNear ? 56 : 24);
        var candidates = collectPortCandidates(l, site, rad);
        boolean alert = siege || hostileShipNear || hasLandingHostiles(l, site, candidates);
        var res = new WarAlertCache(now, popCount, alert, candidates);
        state.alertCache.put(site.key(), res);
        return res;
    }

    static boolean cachedPortWarAlert(ServerLevel l, Site site) {
        if (site == null || site.resource()) return false;
        var cached = get(l).alertCache.get(site.key());
        if (cached != null && l.getGameTime() - cached.tick() <= 20) return cached.alert();
        return Sieges.get(l).siegeAt(site) != null;
    }

    static boolean isPortWarAlert(ServerLevel l, Site site) {
        if (site == null || site.resource()) return false;
        return scanPort(l, site).alert();
    }

    static BlockPos batteryCrewStation(ServerLevel l, Site site, BlockPos battery) {
        BlockPos behind = battery.offset(site.rotateX(0, -1), 0, site.rotateZ(0, -1));
        if (Settlements.safe(l, behind)) return behind;
        BlockPos behind2 = battery.offset(site.rotateX(0, -2), 0, site.rotateZ(0, -2));
        if (Settlements.safe(l, behind2)) return behind2;
        BlockPos near = Settlements.nearby(l, behind, 2);
        return near != null ? near : behind;
    }

    private static List<BlockPos> dockDefenseSlots(ServerLevel l, Site site) {
        int[][] raw = site.capital()
            ? new int[][]{{0, 32}, {-6, 30}, {6, 30}, {-14, 28}, {14, 28}, {0, 24}, {-22, 26}, {22, 26}}
            : new int[][]{{0, 25}, {-4, 23}, {4, 23}, {-9, 22}, {9, 22}, {-16, 22}, {16, 22}, {0, 20}};
        var out = new ArrayList<BlockPos>();
        for (int[] r : raw) {
            BlockPos p = Settlements.nearby(l, world(site, r[0], PLAZA_Y + 1, r[1]), 3);
            if (p != null) out.add(p);
        }
        if (out.isEmpty()) out.add(world(site, 0, PLAZA_Y + 1, 22));
        return out;
    }

    private static List<BlockPos> rangedDefenseSlots(ServerLevel l, Site site) {
        int[][] raw = site.capital()
            ? new int[][]{{-12, 24}, {12, 24}, {-5, 22}, {5, 22}, {-24, 24}, {24, 24}}
            : new int[][]{{-11, 20}, {11, 20}, {-5, 19}, {5, 19}, {-18, 21}, {18, 21}};
        var out = new ArrayList<BlockPos>();
        for (int[] r : raw) {
            BlockPos p = Settlements.nearby(l, world(site, r[0], PLAZA_Y + 1, r[1]), 3);
            if (p != null) out.add(p);
        }
        if (out.isEmpty()) out.add(world(site, 0, PLAZA_Y + 1, 18));
        return out;
    }

    static void manageGuardsAndCitizens(ServerLevel l, Site site, Map<String, Folk> live) {
        if (site.resource()) return;
        var plan = portPlan(site, l.getSeed());
        var homes = plan.homes();
        var patrol = plan.patrol();
        var posts = plan.posts();
        var scan = scanPort(l, site);
        boolean warAlert = scan.alert();
        var candidates = scan.candidates();
        long bucket = (l.getGameTime() / 10) & 3L;

        // 1.9.9 Pre-compute structured combat stations when port is under attack or hostiles enter range
        List<BlockPos> batteryStations = List.of();
        List<BlockPos> dockSlots = List.of();
        List<BlockPos> rangedSlots = List.of();
        List<Folk> meleeGuards = new ArrayList<>();
        if (warAlert) {
            var bats = new ArrayList<BlockPos>();
            for (var bp : Sieges.batteryPositions(site)) {
                if (!Sieges.isBatteryDisabled(l, site, bp) && l.hasChunkAt(bp) && l.getBlockState(bp).is(Rig.GUN.get())) {
                    bats.add(batteryCrewStation(l, site, bp));
                }
            }
            batteryStations = bats;
            dockSlots = dockDefenseSlots(l, site);
            rangedSlots = rangedDefenseSlots(l, site);
            for (Folk f : live.values()) {
                if (local(f, site) && f.job == Folk.Job.GUARD && f.branch != 2 && !f.mystic) {
                    meleeGuards.add(f);
                }
            }
            meleeGuards.sort(Comparator.comparingInt((Folk f) -> f.index).thenComparingInt(Entity::getId));
        }
        int batteryCrewQuota = batteryStations.isEmpty() ? 0
            : Math.min(batteryStations.size() * (site.capital() ? 1 : 1), Math.max(1, (meleeGuards.size() + 1) / 2));

        int rangedIdx = 0, mysticFrontIdx = 0, mysticBackIdx = 0;
        for (Folk f : live.values()) {
            if (!local(f, site) || Sparring.busy(f)) continue;
            boolean firstAssign = !f.getTags().contains(MANAGED);
            boolean leaderOrGuard = f.job == Folk.Job.GUARD || f.job == Folk.Job.OFFICER
                || f.job == Folk.Job.LORD || f.job == Folk.Job.RULER;
            if (!firstAssign && !warAlert && f.getTarget() == null && ((f.getId() & 3) != bucket)) continue;

            if (RealEstate.pursuing(l,f)) {
                f.held = false;
                f.mode = "free";
                f.order = f.getTarget().blockPosition();
                continue;
            }
            if (leaderOrGuard) {
                // Peaceful numerical-world patrol guards are driven by projectCityPatrols unless responding to war/crime/threats
                if (f.key.startsWith(PATROL_PREFIX) && !warAlert) {
                    LivingEntity threat = threatFrom(candidates, f, f.blockPosition(), 26);
                    if (threat != null) {
                        f.mode = "free";
                        f.setTarget(threat);
                        f.order = threat.blockPosition();
                        f.walk(f.order, 1.25);
                    }
                    continue;
                }
                // Do not replace a live melee order with a patrol waypoint mid-strike.
                LivingEntity close=f.getTarget();
                if(close!=null && f.distanceToSqr(close)<14 && f.hostile(close)
                    && f.getSensing().hasLineOfSight(close) && !(close instanceof Folk marine && marine.onDeck)){
                    f.mode="free";f.held=false;f.order=close.blockPosition();
                    continue;
                }
                if (warAlert) {
                    boolean isMysticLeader = !f.officerId.isEmpty() || f.job == Folk.Job.LORD || f.job == Folk.Job.RULER || f.mystic;
                    if (isMysticLeader) {
                        boolean backline = isRangedOrSupportMystic(f);
                        BlockPos station = backline
                            ? rangedSlots.get(Math.floorMod(mysticBackIdx++, rangedSlots.size()))
                            : dockSlots.get(Math.floorMod(mysticFrontIdx++, dockSlots.size()));
                        guideCombatDefender(l, f, backline ? "mystic_back" : "mystic_front", station, candidates);
                    } else if (f.branch == 2) {
                        BlockPos station = rangedSlots.get(Math.floorMod(rangedIdx++, rangedSlots.size()));
                        guideCombatDefender(l, f, "ranged", station, candidates);
                    } else {
                        int mIdx = meleeGuards.indexOf(f);
                        if (mIdx >= 0 && mIdx < batteryCrewQuota) {
                            BlockPos station = batteryStations.get(Math.floorMod(mIdx, batteryStations.size()));
                            guideCombatDefender(l, f, "battery", station, candidates);
                        } else {
                            int dIdx = Math.max(0, mIdx - batteryCrewQuota);
                            BlockPos station = dockSlots.get(Math.floorMod(dIdx, dockSlots.size()));
                            guideCombatDefender(l, f, "dock", station, candidates);
                        }
                    }
                } else {
                    f.held = false;
                    f.getPersistentData().remove(TACTIC);
                    guideGuard(l, f, posts, patrol, false, false, candidates);
                }
            } else if (citizen(f) || f.key.startsWith("civic:stall:") || f.key.startsWith("civic:reveler:")) {
                guideResident(l, f, homes, patrol);
            } else if (f.key.startsWith("civic:") || AstralOrder.isSeller(f) || f.job == Folk.Job.INN && f.key.startsWith("c:")) {
                var mem = f.getPersistentData();
                if (!mem.getBoolean(SHOP_OK)) {
                    BuildingType type = AstralOrder.isSeller(f) ? ASTRAL_SHOP : f.job == Folk.Job.INN ? TAVERN : null;
                    if (type != null) {
                        var slot = plan.nearestShops().get(type);
                        if (slot == null) continue;
                        var shop = inside(l, site, slot);
                        if (shop != null) f.home = shop;
                    }
                    mem.putBoolean(SHOP_OK, true);
                }
                f.addTag(MANAGED);
                if (f.home != null && f.blockPosition().distSqr(f.home) > 4) {
                    f.walk(f.home, .9);
                }
            }
        }
    }

    /** 1.9.9 Role-based port combat deployment: battery crew, dock blockers, ranged marksmen & pathway-guided Mystics. */
    static void guideCombatDefender(ServerLevel l, Folk f, String tactic, BlockPos station, List<LivingEntity> candidates) {
        f.addTag(MANAGED);
        f.getPersistentData().putString(TACTIC, tactic);
        switch (tactic) {
            case "battery" -> {
                // Man the coastal cannon behind its breech; only engage melee threats pressing the battery itself
                LivingEntity nearThreat = threatFrom(candidates, f, station, 10);
                f.held = nearThreat == null;
                f.order = station;
                if (nearThreat != null) {
                    f.mode = "follow";
                    f.setTarget(nearThreat);
                } else {
                    f.mode = "guard";
                    f.setTarget(null);
                    if (f.blockPosition().distSqr(station) > 2.5) f.walk(station, 1.26);
                    else {
                        f.getNavigation().stop();
                        if (f.site != null) {
                            float seaYaw = f.site.yaw();
                            f.setYRot(seaYaw);
                            f.setYHeadRot(seaYaw);
                        }
                    }
                }
            }
            case "dock" -> {
                // Hold the piers & quay throat; charge landed invaders before they breach the city!
                f.held = false;
                LivingEntity threat = threatFrom(candidates, f, station, 60);
                if (threat != null && !(threat instanceof Folk ef && ef.onDeck)) {
                    f.mode = "free";
                    f.order = threat.blockPosition();
                    f.setTarget(threat);
                    if (f.distanceToSqr(threat) > 9.0) f.walk(f.order, 1.28);
                } else {
                    f.mode = "follow";
                    f.order = station;
                    f.setTarget(null);
                    if (f.blockPosition().distSqr(station) > 4.0) f.walk(station, 1.20);
                }
            }
            case "ranged" -> {
                // Reposition to clear waterfront firing lanes and shoot muskets/bows at landed foes or hostile ships!
                f.held = false;
                LivingEntity threat = threatFrom(candidates, f, f.blockPosition(), 38);
                if (threat == null) threat = threatFrom(candidates, f, station, 44);
                f.order = station;
                f.mode = "follow";
                if (threat != null) {
                    f.setTarget(threat);
                    double dSq = f.distanceToSqr(threat);
                    if (dSq > 34.0 * 34.0) f.walk(station, 1.18);
                } else {
                    f.setTarget(null);
                    if (f.blockPosition().distSqr(station) > 4.0) f.walk(station, 1.16);
                }
            }
            case "mystic_front" -> {
                // Frontline Mystics (Paladin / Viking / Cultivator) lead the beachhead defense & shield nearby guards
                f.held = false;
                LivingEntity threat = threatFrom(candidates, f, f.blockPosition(), 145);
                if (threat != null && !(threat instanceof Folk ef && ef.onDeck)) {
                    f.mode = "free";
                    f.order = threat.blockPosition();
                    f.setTarget(threat);
                    if (f.distanceToSqr(threat) > 12.0) f.walk(f.order, 1.32);
                } else {
                    f.mode = "follow";
                    f.order = station;
                    f.setTarget(threat);
                    if (f.blockPosition().distSqr(station) > 4.0) f.walk(station, 1.24);
                }
            }
            default -> { // "mystic_back": ranged/control/support Mystics hold mid-range vantage & cast pathway skills
                f.held = false;
                LivingEntity threat = threatFrom(candidates, f, f.blockPosition(), 68);
                f.order = station;
                f.mode = "follow";
                if (threat != null) {
                    f.setTarget(threat);
                    double dSq = f.distanceToSqr(threat);
                    if (dSq > 22.0 * 22.0 && !(threat instanceof Folk ef && ef.onDeck)) {
                        f.walk(station, 1.20);
                    }
                } else {
                    f.setTarget(null);
                    if (f.blockPosition().distSqr(station) > 4.0) f.walk(station, 1.18);
                }
            }
        }
    }

    private static void guideResident(ServerLevel l, Folk f, List<BuildingSlot> homes, List<BlockPos> route) {
        if (homes.isEmpty()) return;
        boolean stall = f.key.startsWith("civic:stall:");
        boolean nightOpen = isAlwaysOpenNightPort(f.site);
        int i = Math.floorMod(f.index, homes.size());
        f.addTag(MANAGED);
        var mem = f.getPersistentData();
        if (night(l) && !nightOpen) {
            BlockPos home = inside(l, f.site, homes.get(i));
            if (home != null && f.blockPosition().distSqr(home) > 4) f.walk(home, .91);
        } else if (stall) {
            BlockPos stand = mem.contains(RES_POS) ? BlockPos.of(mem.getLong(RES_POS)) : null;
            if (stand == null || !Settlements.safe(l, stand)) {
                stand = marketStand(l, f.site, f.index);
                if (stand != null) mem.putLong(RES_POS, stand.asLong());
            }
            if (stand != null && f.blockPosition().distSqr(stand) > 4) f.walk(stand, .88);
        } else {
            // 2.15.0 Pirate Island residents & revelers roam more briskly & frequently across all grand taverns + docks day & night!
            long period = nightOpen ? 200L : 480L;
            double speed = nightOpen ? (night(l) ? 1.06 : 1.00) : .83;
            int stop = Math.floorMod(l.getGameTime() / period + f.index, route.size());
            BlockPos dest = (mem.contains(RES_STOP) && mem.getInt(RES_STOP) == stop && mem.contains(RES_POS))
                ? BlockPos.of(mem.getLong(RES_POS)) : null;
            if (dest == null) {
                dest = Settlements.nearby(l, route.get(stop), 4);
                if (dest != null) {
                    mem.putInt(RES_STOP, stop);
                    mem.putLong(RES_POS, dest.asLong());
                }
            }
            if (dest != null) f.walk(dest, speed);
        }
    }

    private static List<BlockPos> patrolRoute(Site site, List<BuildingSlot> slots) {
        var route = new ArrayList<BlockPos>();
        if (site.capital()) {
            var map = CapitalMap.of(site.style());
            route.add(world(site, map.coreX, PLAZA_Y + 1, map.coreZ + 7));
        } else {
            route.add(world(site, 0, PLAZA_Y + 1, -3));
        }
        if (site.style() == HarborStyle.CORSAIR) {
            // Link ALL Corsair grand taverns into the active street route so pirate crowds circulate between every tavern!
            for (var sl : slots) {
                if (sl.type() == TAVERN) route.add(entrance(site, sl));
            }
        }
        for (BuildingType use : List.of(TAVERN, WEAPON_SHOP, ARMOR_SHOP, GROCER, EXCHANGE_HALL)) {
            var shop = nearestShop(site, slots, use);
            if (shop != null) route.add(entrance(site, shop));
        }
        route.add(world(site, 0, PLAZA_Y + 1, 26));
        return route;
    }

    private static List<BlockPos> guardPosts(Site site, List<BuildingSlot> slots) {
        var posts = new ArrayList<BlockPos>();
        if (site.capital()) {
            var map = CapitalMap.of(site.style());
            posts.add(world(site, 0, PLAZA_Y + 1, -194));
            posts.add(world(site, map.palaceX, PLAZA_Y + 1, -59));
            for (var feature : map.features) if (feature.kind().equals("gate")) {
                posts.add(world(site, feature.x() + 2, PLAZA_Y + 1, feature.z()));
            }
        } else {
            posts.add(world(site, 3, PLAZA_Y + 1, 23));
            posts.add(world(site, 0, PLAZA_Y + 1, 11));
        }
        for (var battery : Sieges.batteryPositions(site)) posts.add(battery.above());
        for (BuildingType use : List.of(WEAPON_SHOP, ARMOR_SHOP, GROCER, EXCHANGE_HALL)) {
            var slot = nearestShop(site, slots, use);
            if (slot != null) posts.add(at(site, slot, 7, 1));
        }
        return posts;
    }

    private static boolean hasLandingHostiles(ServerLevel l, Site site, List<LivingEntity> candidates) {
        var realms = Realms.get(l);
        var ctrl = WorldDirector.controlOf(l, WorldChart.of(l.getSeed()), site);
        if (ctrl.kind() == WorldDirector.ControlKind.PLAYER_FIEF) {
            UUID lord = ctrl.playerOwner();
            var st = Sieges.get(l).siegeAt(site);
            for (LivingEntity e : candidates) {
                if (!e.isAlive() || e.isSpectator()) continue;
                if (Monsters.isMonster(e)) return true;
                if (e instanceof ServerPlayer sp) {
                    if (!sp.isCreative() && !lord.equals(sp.getUUID())
                        && (RealEstate.isWantedAt(l, sp.getUUID(), site)
                            || (st != null && st.getCompound("attackers").contains(sp.getUUID().toString())))) {
                        return true;
                    }
                } else if (e instanceof Folk other) {
                    if (other.job == Folk.Job.BANDIT || other.key.startsWith("landing:")) return true;
                    if (WorldDirector.isLocalSiteDefender(other, site)) continue;
                    if (other.captain != null) {
                        if (!lord.equals(other.captain)
                            && (RealEstate.isWantedAt(l, other.captain, site)
                                || (st != null && st.getCompound("attackers").contains(other.captain.toString())))) {
                            return true;
                        }
                    } else if (other.job.armed() && realms.playerHostileTo(l, lord, other.style)) {
                        return true;
                    }
                }
            }
            return false;
        }
        HarborStyle portFlag = ctrl.flag() != null ? ctrl.flag() : site.style();
        for (LivingEntity e : candidates) {
            if (!e.isAlive() || e.isSpectator()) continue;
            if (Monsters.isMonster(e)) return true;
            if (e instanceof ServerPlayer sp) {
                if (!sp.isCreative() && realms.playerAtWar(sp.getUUID(), portFlag)) return true;
            } else if (e instanceof Folk other) {
                if (other.job == Folk.Job.BANDIT && portFlag != HarborStyle.CORSAIR) return true;
                if (other.captain != null && realms.playerAtWar(other.captain, portFlag)) return true;
                if (other.job.armed() && other.style != portFlag && realms.hostileAtSea(portFlag, other.style)) return true;
            }
        }
        return false;
    }

    private static void guideGuard(ServerLevel l, Folk f, List<BlockPos> posts, List<BlockPos> route,
                                   boolean siege, boolean warAlert, List<LivingEntity> candidates) {
        boolean leaderOrOfficer = !f.officerId.isEmpty() || f.job == Folk.Job.LORD || f.job == Folk.Job.RULER;
        int dutyIndex = f.key.startsWith("c:") ? f.index : f.key.hashCode();
        GuardDuty duty = leaderOrOfficer || Math.floorMod(dutyIndex, 3) != 1 ? GuardDuty.STATIONARY : GuardDuty.PATROL;
        f.addTag(MANAGED);
        var memory = f.getPersistentData();
        // 1.9.5 During port wars or enemy landings, Mystic Rulers, Lords & Cabinet Officers sortie actively!
        if (leaderOrOfficer && warAlert) {
            LivingEntity threat = threatFrom(candidates, f, f.blockPosition(), 145);
            if (threat != null) {
                f.mode = "free";
                f.order = threat.blockPosition();
                f.setTarget(threat);
                f.walk(f.order, 1.32);
                return;
            }
        }
        if (duty == GuardDuty.STATIONARY) {
            BlockPos post;
            if (leaderOrOfficer) {
                post = f.home;
            } else if (memory.getBoolean(POST_OK) && Settlements.safe(l, f.home)) {
                post = f.home;
            } else {
                BlockPos raw = posts.get(Math.floorMod(f.index, posts.size()));
                post = Settlements.nearby(l, raw, 4);
                if (post == null) post = f.home;
                f.home = post;
                memory.putBoolean(POST_OK, true);
            }
            LivingEntity threat = threatFrom(candidates, f, post, warAlert ? 36 : 16);
            f.mode = threat == null ? "peace" : "follow";
            f.order = threat == null ? null : post;
            f.setTarget(threat);
            if (threat == null && post != null && post.distSqr(f.blockPosition()) > 9) f.walk(post, 1.02);
            else if (threat == null) f.getNavigation().stop();
            return;
        }

        LivingEntity threat = threatFrom(candidates, f, f.blockPosition(), warAlert ? 64 : 28);
        if (threat != null) {
            f.mode = "free";
            f.setTarget(threat);
            if(!f.drill.ready(f,threat))return;
            f.order=f.branch==1 && f.distanceToSqr(threat)<100?BattleDrill.flank(f,threat,false):threat.blockPosition();
            f.walk(f.order,1.3);
            return;
        }
        f.setTarget(null);
        f.mode = "peace";
        if (!memory.contains(PATROL_STEP)) {
            int nearest = 0;
            for (int i = 1; i < route.size(); i++) {
                if (route.get(i).distSqr(f.home) < route.get(nearest).distSqr(f.home)) nearest = i;
            }
            memory.putInt(PATROL_STEP, nearest);
            memory.remove(PATROL_POS);
        }
        int step = memory.getInt(PATROL_STEP);
        BlockPos destination = memory.contains(PATROL_POS) ? BlockPos.of(memory.getLong(PATROL_POS)) : null;
        if (destination == null) {
            destination = Settlements.nearby(l, route.get(step), 4);
            if (destination != null) memory.putLong(PATROL_POS, destination.asLong());
        }
        if (destination == null || destination.distSqr(f.blockPosition()) <= 4 || f.stalled > 5) {
            step = (step + 1) % route.size();
            memory.putInt(PATROL_STEP, step);
            destination = Settlements.nearby(l, route.get(step), 4);
            if (destination != null) memory.putLong(PATROL_POS, destination.asLong());
            else memory.remove(PATROL_POS);
        }
        f.order = destination;
        f.walk(destination, warAlert ? 1.18 : .94);
    }

    private static LivingEntity threatFrom(List<LivingEntity> candidates, Folk guard, BlockPos center, int range) {
        int rangeSq = range * range;
        int maxDy = range >= 48 ? 24 : Math.min(14, range);
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity entity : candidates) {
            if (entity == guard || !entity.isAlive() || entity.isSpectator()) continue;
            if (Math.abs(entity.getBlockY() - center.getY()) > maxDy) continue;
            if (center.distSqr(entity.blockPosition()) > rangeSq) continue;
            if (!guard.hostile(entity) && !Monsters.isMonster(entity)) continue;
            double d = guard.distanceToSqr(entity);
            if(entity==guard.getTarget())d*=.70;
            if (d < bestDist) {
                bestDist = d;
                best = entity;
            }
        }
        return best;
    }

    static boolean isCivicManaged(Folk f) {
        return f.getTags().contains(MANAGED) || f.key.startsWith("crime:");
    }

    private static String shopRole(Folk f) {
        if (f.site == null || f.job != Folk.Job.TRADE) return "";
        String site = f.site.key();
        for (String role : List.of("wpn", "arm", "gro")) {
            if (f.key.equals("civic:" + role + ":" + site)) return role;
        }
        return f.key.startsWith("civic:stall:" + site + ":") ? "stall" : "";
    }

    private static String shopTitle(String role) {
        return switch (role) {
            case "wpn" -> "武器商";
            case "arm" -> "盔甲商";
            case "gro" -> "粮草杂货商";
            case "stall" -> "街头摊贩";
            default -> throw new IllegalArgumentException("Unknown shop " + role);
        };
    }

    private static boolean canTalk(ServerPlayer p, Folk f) {
        return p.isAlive() && !p.isSpectator() && f.level() == p.serverLevel() && f.isAlive() && f.site != null
            && p.distanceToSqr(f) <= TALK_RANGE * TALK_RANGE;
    }

    private static Item occultMaterial(RandomSource random) {
        return switch (random.nextInt(9)) {
            case 0 -> OccultItems.ESSENCE_SHARD.get();
            case 1 -> OccultItems.MIST_RESIDUE.get();
            case 2 -> OccultItems.ANCIENT_IRON_CORE.get();
            case 3 -> OccultItems.EARTH_CRYSTAL.get();
            case 4 -> OccultItems.THUNDER_AMBER.get();
            case 5 -> OccultItems.ETHER_STEAM_CORE.get();
            case 6 -> OccultItems.PHANTOM_INCENSE.get();
            case 7 -> OccultItems.SUN_GOLD_DUST.get();
            default -> OccultItems.FROST_RUNE_STONE.get();
        };
    }

    private static final List<Offer> VANILLA_STALL_POOL = List.of(
        new Offer(Items.WHITE_WOOL, 6, 10),
        new Offer(Items.IRON_INGOT, 4, 18),
        new Offer(Items.COPPER_INGOT, 6, 12),
        new Offer(Items.GOLD_INGOT, 2, 22),
        new Offer(Items.FLINT, 8, 8),
        new Offer(Items.GUNPOWDER, 6, 16),
        new Offer(Items.FEATHER, 8, 8),
        new Offer(Items.PAPER, 12, 9),
        new Offer(Items.SUGAR_CANE, 8, 8),
        new Offer(Items.OAK_LOG, 12, 10),
        new Offer(Items.SPRUCE_LOG, 12, 10),
        new Offer(Items.GLASS, 12, 10),
        new Offer(Items.CLAY_BALL, 16, 10),
        new Offer(Items.BONE, 8, 10),
        new Offer(Items.INK_SAC, 6, 10),
        new Offer(Items.GLOW_INK_SAC, 3, 14),
        new Offer(Items.LANTERN, 4, 14),
        new Offer(Items.BUCKET, 1, 14),
        new Offer(Items.SHEARS, 1, 12),
        new Offer(Items.COMPASS, 1, 20),
        new Offer(Items.CLOCK, 1, 22),
        new Offer(Items.BOOK, 4, 16),
        new Offer(Items.GLASS_BOTTLE, 8, 8),
        new Offer(Items.SLIME_BALL, 4, 18),
        new Offer(Items.HONEYCOMB, 4, 12),
        new Offer(Items.REDSTONE, 12, 14),
        new Offer(Items.LAPIS_LAZULI, 8, 14),
        new Offer(Items.AMETHYST_SHARD, 4, 20),
        new Offer(Items.GLOWSTONE_DUST, 6, 16),
        new Offer(Items.ENDER_PEARL, 2, 34),
        new Offer(Items.NAME_TAG, 1, 26),
        new Offer(Items.SADDLE, 1, 36),
        new Offer(Items.FISHING_ROD, 1, 14),
        new Offer(Items.PRISMARINE_SHARD, 6, 16)
    );

    private static final List<Offer> VANILLA_GROCER_POOL = List.of(
        new Offer(Items.WHEAT, 12, 9),
        new Offer(Items.SUGAR, 8, 8),
        new Offer(Items.EGG, 8, 8),
        new Offer(Items.MILK_BUCKET, 1, 16),
        new Offer(Items.PUMPKIN_PIE, 3, 13),
        new Offer(Items.CAKE, 1, 18),
        new Offer(Items.MELON_SLICE, 12, 9),
        new Offer(Items.DRIED_KELP, 16, 8),
        new Offer(Items.CHARCOAL, 12, 9),
        new Offer(Items.PAPER, 12, 9),
        new Offer(Items.OAK_PLANKS, 16, 8),
        new Offer(Items.BARREL, 2, 12),
        new Offer(Items.CAMPFIRE, 2, 12),
        new Offer(Items.HAY_BLOCK, 4, 12),
        new Offer(Items.COCOA_BEANS, 8, 10),
        new Offer(Items.GLOW_BERRIES, 6, 10),
        new Offer(Items.COOKED_MUTTON, 4, 13),
        new Offer(Items.MUSHROOM_STEW, 2, 12)
    );

    private static final List<Offer> VANILLA_WEAPON_POOL = List.of(
        new Offer(Items.FLINT, 12, 11),
        new Offer(Items.GUNPOWDER, 8, 20),
        new Offer(Items.IRON_INGOT, 6, 24),
        new Offer(Items.SPECTRAL_ARROW, 12, 18),
        new Offer(Items.FIRE_CHARGE, 4, 22),
        new Offer(Items.GRINDSTONE, 1, 20),
        new Offer(Items.STRING, 12, 11)
    );

    private static final List<Offer> VANILLA_ARMOR_POOL = List.of(
        new Offer(Items.LEATHER, 8, 16),
        new Offer(Items.IRON_INGOT, 6, 24),
        new Offer(Items.STRING, 12, 11),
        new Offer(Items.WHITE_WOOL, 8, 12),
        new Offer(Items.GOLD_INGOT, 3, 30),
        new Offer(Items.AMETHYST_SHARD, 4, 20),
        new Offer(Items.TURTLE_SCUTE, 2, 34)
    );

    private static void addRandomVanilla(List<Offer> out, List<Offer> pool, int count, RandomSource random) {
        var copy = new ArrayList<>(pool);
        int picks = Math.min(count, copy.size());
        for (int i = 0; i < picks; i++) {
            int idx = random.nextInt(copy.size());
            out.add(copy.remove(idx));
        }
    }

    static List<Offer> offers(ServerLevel l, Folk seller, String role, long day) {
        var site = seller.site;
        var random = RandomSource.create(SeaTerrain.mix(l.getSeed() + day, site.x(), site.z()) ^ seller.key.hashCode());
        return switch (role) {
            case "wpn" -> {
                var goods = new ArrayList<Offer>();
                int blades = 2 + random.nextInt(2);
                for (int i = 0; i < blades; i++) {
                    int tier = 1 + random.nextInt(4);
                    var quality = Arsenal.rollQuality(random, 0, 4);
                    goods.add(new Offer(Arsenal.randomWeapon(random, tier, quality), gearPrice(55, tier, quality)));
                }
                int tier = 2 + random.nextInt(3);
                var quality = Arsenal.rollQuality(random, 2, 4);
                var forged = FactionGear.forgeEnchanted(l, site.style(), tier, "weapon");
                goods.add(new Offer(Arsenal.applyQuality(forged, quality), gearPrice(85, tier, quality)));
                boolean pistol = random.nextBoolean();
                var gunQuality = Arsenal.rollQuality(random, 1, 3);
                var gunStack = Arsenal.applyQuality(new ItemStack(pistol ? Firearms.FLINTLOCK.get() : Firearms.MUSKET.get()), gunQuality);
                goods.add(new Offer(gunStack, (int) Math.round((pistol ? 140 : 230) * gunQuality.priceMult)));
                if (site.style() == HarborStyle.FOUNDRY) {
                    goods.add(new Offer(OccultItems.FOUNDRY_TEMPER_INGOT.get(), 1, 68));
                }
                goods.add(new Offer(Firearms.LEAD_SHOT.get(), 24, 22));
                goods.add(new Offer(Items.SHIELD, 1, 28));
                goods.add(new Offer(random.nextBoolean() ? Items.BOW : Items.CROSSBOW, 1, 28));
                goods.add(new Offer(Items.ARROW, 24, 14));
                addRandomVanilla(goods, VANILLA_WEAPON_POOL, 2, random);
                yield goods;
            }
            case "arm" -> {
                var goods = new ArrayList<Offer>();
                int shift = random.nextInt(ARMOR_SLOTS.size());
                for (int i = 0; i < ARMOR_SLOTS.size(); i++) {
                    int tier = 1 + (i + shift) % ARMOR_SLOTS.size();
                    var quality = Arsenal.rollQuality(random, 0, 4);
                    var piece = armorForSlot(random, site.style(), tier, quality, ARMOR_SLOTS.get(i));
                    goods.add(new Offer(piece, gearPrice(44, tier, quality)));
                }
                int extras = 1 + random.nextInt(2);
                for (int i = 0; i < extras; i++) {
                    int tier = 1 + random.nextInt(4);
                    var quality = Arsenal.rollQuality(random, 0, 4);
                    goods.add(new Offer(Arsenal.randomArmor(random, site.style(), tier, quality), gearPrice(44, tier, quality)));
                }
                if (site.style() == HarborStyle.FOUNDRY) {
                    goods.add(new Offer(OccultItems.FOUNDRY_TEMPER_INGOT.get(), 1, 68));
                }
                addRandomVanilla(goods, VANILLA_ARMOR_POOL, 2, random);
                yield goods;
            }
            case "gro" -> {
                var goods = new ArrayList<Offer>(List.of(
                    new Offer(ItemStack.EMPTY, 22, 24),
                    new Offer(Items.STRING, 12, 11),
                    new Offer(Items.BREAD, 6, 9),
                    new Offer(Items.COOKED_BEEF, 4, 14),
                    new Offer(Items.COOKED_SALMON, 4, 13),
                    new Offer(Items.COOKED_PORKCHOP, 4, 14),
                    new Offer(Items.BAKED_POTATO, 8, 9),
                    new Offer(Items.APPLE, 6, 8),
                    new Offer(Items.SWEET_BERRIES, 8, 8),
                    new Offer(Items.HONEY_BOTTLE, 2, 15),
                    new Offer(Items.GOLDEN_CARROT, 4, 24)
                ));
                addRandomVanilla(goods, VANILLA_GROCER_POOL, 5, random);
                for (var sp : MaritimeItems.portSpecialties(site.style())) {
                    goods.add(new Offer(sp.item().get(), 1, sp.silver()));
                }
                yield goods;
            }
            case "stall" -> {
                // 2.15.0 Ordinary street stalls sell ONLY mundane/maritime goods — NEVER occult materials!
                var goods = new ArrayList<Offer>(List.of(
                    new Offer(Items.STRING, 8, 8),
                    new Offer(Items.TORCH, 16, 6),
                    new Offer(Items.ARROW, 16, 10),
                    new Offer(Items.LEATHER, 4, 10),
                    new Offer(Items.COAL, 8, 8),
                    new Offer(Items.LEAD, 1, 10),
                    new Offer(Items.SPYGLASS, 1, 24),
                    new Offer(Items.BREAD, 4, 6),
                    new Offer(Items.LANTERN, 2, 12),
                    new Offer(Items.COMPASS, 1, 20)
                ));
                addRandomVanilla(goods, VANILLA_STALL_POOL, 7, random);
                for (var sp : MaritimeItems.portSpecialties(site.style())) {
                    goods.add(new Offer(sp.item().get(), 1, sp.silver()));
                }
                yield goods;
            }
            default -> List.of();
        };
    }

    private static ItemStack armorForSlot(RandomSource random, HarborStyle style, int tier, Arsenal.Quality quality,
                                          EquipmentSlot slot) {
        for (int attempt = 0; attempt < 16; attempt++) {
            var piece = Arsenal.randomArmor(random, style, tier, quality);
            if (piece.getItem() instanceof ArmorItem armor && armor.getEquipmentSlot() == slot) return piece;
        }
        String id = FactionGear.prefix(style.getSerializedName(), tier) + "_" + slot.getName();
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID, id));
        return Arsenal.applyQuality(new ItemStack(item), quality);
    }

    private static int gearPrice(int base, int tier, Arsenal.Quality quality) {
        return (int)Math.round(base * tier * quality.priceMult);
    }

    /**
     * 2.15.0 Mundane ordinary-item buyback price (~40%-50% of retail) for port shops (wpn/arm/gro/stall/trade/smith/inn).
     * Strictly rejects occult materials/consumables, Relics, arena loan gear & quest compasses!
     */
    static int ordinarySellPrice(ItemStack stack, String role) {
        if (stack == null || stack.isEmpty() || stack.getCount() <= 0) return 0;
        if (OccultItems.isOccultItem(stack) || Relics.isRelic(stack) || Tournaments.isArenaLoan(stack)) return 0;
        var cd = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        if (cd != null && (cd.copyTag().getBoolean(RealEstate.ESTATE_COMPASS_TAG) || cd.copyTag().contains("arch_quest_compass"))) return 0;
        Item item = stack.getItem();
        int count = stack.getCount();
        boolean buysFood = role.equals("gro") || role.equals("stall") || role.equals("trade") || role.equals("inn");
        boolean buysMetalOrWeapon = role.equals("wpn") || role.equals("stall") || role.equals("trade") || role.equals("smith");
        boolean buysArmorOrTextiles = role.equals("arm") || role.equals("stall") || role.equals("trade") || role.equals("smith");
        boolean buysGeneral = role.equals("stall") || role.equals("trade") || role.equals("gro");

        // Weapons & Firearms (40% of retail)
        if (buysMetalOrWeapon) {
            if (item == Firearms.FLINTLOCK.get()) return 42 * count;
            if (item == Firearms.MUSKET.get()) return 72 * count;
            if (item == Firearms.REVOLVER.get()) return 155 * count;
            if (item == Firearms.MORTAR.get()) return 195 * count;
            if (item == Firearms.LEAD_SHOT.get()) return Math.max(0, count / 3);
            if (item == Firearms.STEAM_SLUG.get()) return Math.max(0, count);
            if (item instanceof SwordItem || item instanceof AxeItem || item instanceof BowItem
                || item instanceof CrossbowItem || item instanceof ShieldItem || item instanceof TridentItem) {
                var id = BuiltInRegistries.ITEM.getKey(item);
                int base = id != null && id.getNamespace().equals(Archipelago.ID) ? 32 : 11;
                if (item == Items.DIAMOND_SWORD || item == Items.DIAMOND_AXE) base = 28;
                else if (item == Items.NETHERITE_SWORD || item == Items.NETHERITE_AXE) base = 46;
                else if (item == Items.TRIDENT) base = 40;
                return Math.max(4, base) * count;
            }
        }
        // Armor pieces (40% of retail)
        if (buysArmorOrTextiles && item instanceof ArmorItem) {
            var id = BuiltInRegistries.ITEM.getKey(item);
            int base = id != null && id.getNamespace().equals(Archipelago.ID) ? 28 : 10;
            if (item == Items.DIAMOND_HELMET || item == Items.DIAMOND_CHESTPLATE || item == Items.DIAMOND_LEGGINGS || item == Items.DIAMOND_BOOTS) base = 26;
            else if (item == Items.NETHERITE_HELMET || item == Items.NETHERITE_CHESTPLATE || item == Items.NETHERITE_LEGGINGS || item == Items.NETHERITE_BOOTS) base = 44;
            return Math.max(4, base) * count;
        }
        // Maritime cultural specialties (45% of retail)
        if (buysFood || buysGeneral) {
            var key = BuiltInRegistries.ITEM.getKey(item);
            if (key != null && key.getNamespace().equals(Archipelago.ID)
                && (key.getPath().contains("rum") || key.getPath().contains("ale") || key.getPath().contains("wine")
                    || key.getPath().contains("bandana") || key.getPath().contains("tricorn") || key.getPath().contains("hat")
                    || key.getPath().contains("spyglass") || key.getPath().contains("tea") || key.getPath().contains("spice")
                    || key.getPath().contains("sake") || key.getPath().contains("silk"))) {
                return 12 * count;
            }
        }
        // Minerals / Ingots / Combat supplies
        if (buysMetalOrWeapon || buysArmorOrTextiles || buysGeneral) {
            if (item == Items.DIAMOND) return 18 * count;
            if (item == Items.EMERALD) return 12 * count;
            if (item == Items.GOLD_INGOT) return 5 * count;
            if (item == Items.RAW_GOLD) return 4 * count;
            if (item == Items.IRON_INGOT) return 4 * count;
            if (item == Items.RAW_IRON) return 3 * count;
            if (item == Items.COPPER_INGOT || item == Items.RAW_COPPER) return Math.max(0, count);
            if (item == Items.AMETHYST_SHARD) return 2 * count;
            if (item == Items.ENDER_PEARL) return 7 * count;
            if (item == Items.GUNPOWDER) return count;
            if (item == Items.COAL || item == Items.CHARCOAL) return count / 3;
            if (item == Items.LAPIS_LAZULI || item == Items.REDSTONE || item == Items.GLOWSTONE_DUST) return count / 2;
            if (item == Items.FLINT || item == Items.ARROW || item == Items.STRING) return count / 4;
            if (item == Items.LEATHER || item == Items.FEATHER || item == Items.WHITE_WOOL) return count / 2;
            if (item == Items.TURTLE_SCUTE || item == Items.NAUTILUS_SHELL) return 8 * count;
            if (item == Items.SLIME_BALL || item == Items.HONEYCOMB) return 2 * count;
            if (item == Items.SADDLE || item == Items.NAME_TAG) return 10 * count;
        }
        // Food, crops, fish & timber
        if (buysFood || buysGeneral) {
            if (item == Items.GOLDEN_CARROT || item == Items.GOLDEN_APPLE) return 3 * count;
            if (item == Items.COOKED_BEEF || item == Items.COOKED_PORKCHOP || item == Items.COOKED_MUTTON
                || item == Items.COOKED_SALMON || item == Items.COOKED_COD) return count;
            if (item == Items.HONEY_BOTTLE || item == Items.PUMPKIN_PIE) return 2 * count;
            if (item == Items.CAKE) return 7 * count;
            if (item == Items.BREAD || item == Items.BAKED_POTATO || item == Items.APPLE || item == Items.CARROT
                || item == Items.WHEAT || item == Items.SWEET_BERRIES || item == Items.SUGAR_CANE
                || item == Items.DRIED_KELP || item == Items.PAPER || item == Items.INK_SAC) return count / 3;
            if (item == Items.GLOW_INK_SAC || item == Items.PRISMARINE_CRYSTALS || item == Items.PRISMARINE_SHARD) return count;
            if (item == Items.OAK_LOG || item == Items.SPRUCE_LOG || item == Items.DARK_OAK_LOG
                || item == Items.BIRCH_LOG || item == Items.JUNGLE_LOG || item == Items.ACACIA_LOG) return count / 2;
        }
        return 0;
    }

    /** Appends up to 8 dynamic player-inventory buyback rows for ordinary items at a shop. */
    static void appendOrdinarySellRows(Bulletin view, ServerPlayer p, String role, String cmdPrefix) {
        int shown = 0;
        for (int slot = 0; slot < p.getInventory().items.size() && shown < 8; slot++) {
            ItemStack st = p.getInventory().items.get(slot);
            int price = ordinarySellPrice(st, role);
            if (price <= 0) continue;
            view.add("💰 出售普通物品 · " + st.getHoverName().getString() + " ×" + st.getCount(),
                "+" + price + " 银币（商铺收购价）", cmdPrefix + slot);
            shown++;
        }
    }

    static boolean sellOrdinarySlot(ServerPlayer p, String role, int slot) {
        if (slot < 0 || slot >= p.getInventory().items.size()) return false;
        ItemStack st = p.getInventory().items.get(slot);
        int price = ordinarySellPrice(st, role);
        if (price <= 0) return false;
        String name = st.getHoverName().getString() + " ×" + st.getCount();
        p.getInventory().items.set(slot, ItemStack.EMPTY);
        p.inventoryMenu.sendAllDataToRemote();
        var l = p.serverLevel();
        var data = Campaign.get(l);
        Campaign.inc(data.hero(p.getUUID()), "silver", price);
        data.setDirty();
        MainQuest.onTrade(l, p.getUUID());
        Campaign.msg(p, "💰 已向商铺出售 " + name + "，获得 " + price + " 银币。");
        return true;
    }

    private static void openShop(ServerPlayer p, Folk seller, String role) {
        var l = p.serverLevel();
        long day = Exchange.tradingDay(l);
        int silver = Campaign.get(l).hero(p.getUUID()).getInt("silver");
        boolean nightOpen = isAlwaysOpenNightPort(seller.site);
        var view = new Bulletin(shopTitle(role) + " · " + seller.site.name(),
            "银币 " + silver + " · 交易日 " + (day + 1) + (nightOpen ? " · 彻夜营业" : ""));
        HarborTalk.show(view,p,seller);
        boolean open = !role.equals("stall") || nightOpen || timeOfDay(l) <= 11800;
        if (open) {
            var goods = offers(l, seller, role, day);
            for (int i = 0; i < goods.size(); i++) {
                Offer offer = goods.get(i);
                String label = offer.rations > 0 ? "战团军粮 ×" + offer.rations
                    : offer.stack.getHoverName().getString() + " ×" + offer.stack.getCount();
                view.add(label, offer.silver + " 银币", "civic buy " + seller.getId() + " " + day + " " + i);
            }
            if (role.equals("wpn") || role.equals("stall")) {
                for (int bpType : ShipBlueprints.blackMarketOffers(l, seller.site)) {
                    boolean owned = ShipBlueprints.unlocked(p, bpType);
                    int price = ShipBlueprints.blackMarketPrice(bpType);
                    view.add("★ 稀缺舰船图纸 · " + ShipBlueprints.shipTitle(bpType),
                        owned ? "已掌握该图纸" : price + " 银币 · 黑市/商行偶得，无需入籍",
                        owned ? "" : "bp market " + seller.site.key() + " " + bpType);
                }
            }
            appendOrdinarySellRows(view, p, role, "civic sell " + seller.getId() + " ");
        } else {
            view.add("今日收摊", "摊位于次日清晨开张", "");
        }
        get(l).addDelivery(p, seller, view, day);
        view.open(p);
    }

    private static boolean eligible(Folk f) {
        return citizen(f) && Math.floorMod(f.index, 2) == 1 && !f.site.resource();
    }

    private static Errand errand(ServerPlayer p, Site site, long day) {
        long seed = p.serverLevel().getSeed() ^ p.getUUID().getMostSignificantBits() ^ p.getUUID().getLeastSignificantBits();
        var random = new Random(SeaTerrain.mix(seed + day, site.x(), site.z()));
        int silver = 30 + random.nextInt(36);
        int pick = random.nextInt(8);
        if (pick < 4 && site != null) {
            BuildingType need = switch (pick) {
                case 0 -> BuildingType.WEAPON_SHOP;
                case 1 -> BuildingType.ARMOR_SHOP;
                case 2 -> BuildingType.TAVERN;
                default -> BuildingType.GROCER;
            };
            boolean hasShop = false;
            for (var sl : buildingCatalog(site, p.serverLevel().getSeed())) {
                if (sl.type() == need) { hasShop = true; break; }
            }
            if (!hasShop) pick = 4 + (pick % 4); // Filter out nonexistent local shop errands!
        }
        return switch (pick) {
            case 0 -> new Errand(null, 0, "wpn", "送口信给武器商", silver);
            case 1 -> new Errand(null, 0, "arm", "送包裹给盔甲商", silver);
            case 2 -> new Errand(null, 0, "inn", "送口信给酒馆掌柜", silver);
            case 3 -> new Errand(null, 0, "gro", "送包裹给粮草杂货商", silver);
            case 4 -> new Errand(Items.BREAD, 4, "", "交付 4 个面包", silver);
            case 5 -> new Errand(Items.IRON_INGOT, 2, "", "交付 2 个铁锭", silver);
            case 6 -> new Errand(Items.COOKED_SALMON, 3, "", "交付 3 条熟鲑鱼", silver);
            default -> new Errand(Items.OAK_LOG, 6, "", "交付 6 个橡木原木", silver);
        };
    }

    private String errandKey(ServerPlayer p, Site site) { return p.getUUID() + ":" + site.key(); }

    private CompoundTag errandRecord(ServerPlayer p, Site site) {
        return records.getCompound("errands").getCompound(errandKey(p, site));
    }

    private static boolean taken(CompoundTag record, long day) {
        return record.contains("day") && record.getLong("day") == day;
    }

    private static boolean completed(CompoundTag record, long day) {
        return record.contains("completed") && record.getLong("completed") >= day;
    }

    private static boolean recipient(Folk f, Errand order) {
        if (order.item != null) return false;
        if (order.recipient.equals("inn")) return f.job == Folk.Job.INN && f.key.startsWith("c:" + f.site.key() + ":");
        return shopRole(f).equals(order.recipient);
    }

    private boolean addDelivery(ServerPlayer p, Folk f, Bulletin view, long day) {
        var record = errandRecord(p, f.site);
        if (!taken(record, day) || completed(record, day)) return false;
        if (!recipient(f, errand(p, f.site, day))) return false;
        view.add("交付市民的口信或包裹", "结算今日港口委托", "civic errand deliver " + f.getId() + " " + day);
        return true;
    }

    static int activeErrandCount(ServerLevel l, ServerPlayer p) {
        long day = Exchange.tradingDay(l);
        var state = get(l);
        var all = state.records.getCompound("errands");
        String prefix = p.getUUID() + ":";
        int count = 0;
        for (String key : all.getAllKeys()) {
            if (!key.startsWith(prefix)) continue;
            var rec = all.getCompound(key);
            if (taken(rec, day) && !completed(rec, day)) count++;
        }
        return count;
    }

    static void appendActiveErrands(Bulletin view, ServerPlayer p) {
        var l = p.serverLevel();
        long day = Exchange.tradingDay(l);
        var state = get(l);
        var chart = WorldChart.of(l.getSeed());
        for (Site port : chart.ports()) {
            var rec = state.errandRecord(p, port);
            if (!taken(rec, day) || completed(rec, day)) continue;
            var order = errand(p, port, day);
            String targetHint = switch (order.recipient) {
                case "wpn" -> "前往「" + port.name() + "」武器商处交接";
                case "arm" -> "前往「" + port.name() + "」盔甲商处交接";
                case "inn" -> "前往「" + port.name() + "」港口酒馆掌柜处交接";
                case "gro" -> "前往「" + port.name() + "」粮草杂货商处交接";
                default -> "备齐物资回「" + port.name() + "」找原发布市民交货";
            };
            view.addRow("🏘 市民日常委托 · " + port.name() + "（" + order.title + "）",
                targetHint + " · 赏银 " + order.silver + " · 声望 +1 · 好感 +1",
                "", 0xff70e2cc, 50, "今日委托", false);
        }
    }

    /** 2.13.3 Profession-matched goods sold by ordinary citizen NPCs: each individual NPC randomly stocks 4–8 items per day! */
    static List<Offer> citizenJobOffers(ServerLevel l, Folk f, long day) {
        if (l == null || f == null || f.job == null) return List.of();
        List<Offer> pool = switch (f.job) {
            case FARM -> List.of(
                new Offer(Items.WHEAT, 8, 8),
                new Offer(Items.BREAD, 6, 10),
                new Offer(Items.BAKED_POTATO, 8, 9),
                new Offer(Items.CARROT, 8, 8),
                new Offer(Items.APPLE, 6, 8),
                new Offer(Items.SWEET_BERRIES, 8, 8),
                new Offer(Items.SUGAR_CANE, 8, 9),
                new Offer(Items.HONEY_BOTTLE, 2, 14),
                new Offer(Items.HAY_BLOCK, 2, 12),
                new Offer(Items.COOKED_BEEF, 4, 14)
            );
            case FISH -> List.of(
                new Offer(Items.COOKED_COD, 6, 12),
                new Offer(Items.COOKED_SALMON, 6, 14),
                new Offer(Items.DRIED_KELP, 12, 8),
                new Offer(Items.STRING, 10, 10),
                new Offer(Items.FISHING_ROD, 1, 16),
                new Offer(Items.INK_SAC, 4, 12),
                new Offer(Items.GLOW_INK_SAC, 2, 18),
                new Offer(Items.PUFFERFISH, 2, 14),
                new Offer(Items.PRISMARINE_CRYSTALS, 4, 20),
                new Offer(Items.NAUTILUS_SHELL, 1, 48)
            );
            case MINE -> List.of(
                new Offer(Items.COAL, 12, 10),
                new Offer(Items.RAW_COPPER, 8, 12),
                new Offer(Items.IRON_INGOT, 2, 19),
                new Offer(Items.RAW_GOLD, 2, 26),
                new Offer(Items.LAPIS_LAZULI, 6, 16),
                new Offer(Items.REDSTONE, 8, 14),
                new Offer(Items.TORCH, 16, 6),
                new Offer(Items.FLINT, 8, 8),
                new Offer(Items.IRON_PICKAXE, 1, 28),
                new Offer(Items.AMETHYST_SHARD, 3, 22)
            );
            case WOOD -> List.of(
                new Offer(Items.OAK_LOG, 12, 14),
                new Offer(Items.SPRUCE_LOG, 12, 14),
                new Offer(Items.DARK_OAK_LOG, 12, 16),
                new Offer(Items.CHARCOAL, 10, 10),
                new Offer(Items.STICK, 16, 5),
                new Offer(Items.LADDER, 8, 10),
                new Offer(Items.BARREL, 2, 12),
                new Offer(Items.IRON_AXE, 1, 28),
                new Offer(Items.OAK_BOAT, 1, 18),
                new Offer(Items.WHITE_WOOL, 4, 14)
            );
            case SMITH -> List.of(
                new Offer(Items.IRON_INGOT, 4, 36),
                new Offer(Items.COAL, 12, 10),
                new Offer(Items.SHIELD, 1, 24),
                new Offer(Items.CHAIN, 6, 16),
                new Offer(Items.IRON_NUGGET, 18, 18),
                new Offer(Items.FLINT_AND_STEEL, 1, 12),
                new Offer(Items.IRON_CHESTPLATE, 1, 48),
                new Offer(Items.ARROW, 16, 10),
                new Offer(Items.IRON_SWORD, 1, 30),
                new Offer(Items.GRINDSTONE, 1, 18)
            );
            case CITIZEN -> List.of(
                new Offer(Items.PAPER, 8, 8),
                new Offer(Items.BOOK, 2, 14),
                new Offer(Items.GLASS_BOTTLE, 6, 8),
                new Offer(Items.LANTERN, 2, 12),
                new Offer(Items.STRING, 8, 8),
                new Offer(Items.LEATHER, 4, 10),
                new Offer(Items.CANDLE, 4, 9),
                new Offer(Items.COMPASS, 1, 22),
                new Offer(Items.SPYGLASS, 1, 24),
                new Offer(Items.BREAD, 4, 7),
                new Offer(Items.COOKIE, 8, 8),
                new Offer(Items.WHITE_WOOL, 4, 14)
            );
            default -> List.of();
        };
        if (pool.isEmpty()) return List.of();
        long seed = SeaTerrain.mix(l.getSeed() ^ day * 97L, f.key.hashCode() * 31 + f.job.ordinal() * 17, f.index * 37 + 19);
        var rng = new Random(seed);
        int count = Math.min(pool.size(), 4 + rng.nextInt(5)); // 4–8 random items per NPC
        var idxs = new ArrayList<Integer>(pool.size());
        for (int i = 0; i < pool.size(); i++) idxs.add(i);
        Collections.shuffle(idxs, rng);
        var picked = new ArrayList<Offer>(count);
        boolean addSpec = f.job == Folk.Job.CITIZEN && f.site != null && rng.nextInt(3) == 0;
        int baseCount = addSpec ? Math.max(4, count - 1) : count;
        for (int i = 0; i < baseCount; i++) picked.add(pool.get(idxs.get(i)));
        if (addSpec && picked.size() < 8) {
            var specs = MaritimeItems.portSpecialties(f.site.style());
            if (!specs.isEmpty()) {
                var sp = specs.get(rng.nextInt(specs.size()));
                picked.add(new Offer(sp.item().get(), 1, sp.silver()));
            }
        }
        return picked;
    }

    private void openErrand(ServerPlayer p, Folk giver) {
        var l = p.serverLevel();
        long day = Exchange.tradingDay(l);
        var record = errandRecord(p, giver.site);
        var order = errand(p, giver.site, day);
        var view = new Bulletin("市民委托与市集小物 · " + giver.site.name(), giver.person + " · 银币 " + Campaign.get(l).hero(p.getUUID()).getInt("silver"));
        HarborTalk.show(view,p,giver);
        String reward = order.silver + " 银币 · 1 声望 · 1 港口势力好感";
        String key = giver.getId() + " " + day;
        if (completed(record, day)) view.add("今日委托已完成", "下个交易日可领取新委托", "");
        else if (!taken(record, day)) view.add(order.title, reward, "civic errand accept " + key);
        else if (order.item != null && record.getString("giver").equals(giver.key)) {
            view.add(order.title, reward, "civic errand deliver " + key);
        } else view.add(order.title, order.item == null ? "请到指定商铺交接" : "请回找委托发布人交货", "");
        var goods = citizenJobOffers(l, giver, day);
        for (int i = 0; i < goods.size(); i++) {
            Offer o = goods.get(i);
            view.add("🛍 市民随身杂货 · " + o.stack.getHoverName().getString() + " ×" + o.stack.getCount(),
                o.silver + " 银币", "civic jobbuy " + giver.getId() + " " + day + " " + i);
        }
        view.add("📖 打开航海手账「任务」总览", "随时在航海手账「任务」标签页追踪全部已接委托", "quest open");
        view.open(p);
    }

    static boolean handleTalk(ServerPlayer p, Folk f) {
        if (!canTalk(p, f)) return false;
        var state = get(p.serverLevel());
        if (f.key.startsWith("crime:pick:")) {
            state.resolve(p.serverLevel(), f, p, true);
            return true;
        }
        String role = shopRole(f);
        if (!role.isEmpty()) {
            openShop(p, f, role);
            return true;
        }
        if (eligible(f)) {
            state.openErrand(p, f);
            return true;
        }
        if (f.job == Folk.Job.INN) {
            // Complete a delivery on greeting the innkeeper, then allow the existing inn interface.
            state.finishErrand(p, f, Exchange.tradingDay(p.serverLevel()), false);
        }
        return false;
    }

    static int route(ServerPlayer p, String[] args) {
        if (args.length < 4 || !args[0].equals("civic")) return 0;
        var l = p.serverLevel();
        try {
            if (args[1].equals("sell") && args.length == 4) {
                if (!(l.getEntity(Integer.parseInt(args[2])) instanceof Folk seller) || !canTalk(p, seller)) return 0;
                String role = shopRole(seller);
                if (role.isEmpty() || (role.equals("stall") && !isAlwaysOpenNightPort(seller.site) && timeOfDay(l) > 11800)) return 0;
                int invSlot = Integer.parseInt(args[3]);
                if (!sellOrdinarySlot(p, role, invSlot)) return 0;
                openShop(p, seller, role);
                return 1;
            }
            if (args.length != 5) return 0;
            if (args[1].equals("buy")) {
                if (!(l.getEntity(Integer.parseInt(args[2])) instanceof Folk seller) || !canTalk(p, seller)) return 0;
                String role = shopRole(seller);
                long day = Long.parseLong(args[3]);
                if (role.isEmpty() || day != Exchange.tradingDay(l)
                    || (role.equals("stall") && !isAlwaysOpenNightPort(seller.site) && timeOfDay(l) > 11800)) return 0;
                var goods = offers(l, seller, role, day);
                int index = Integer.parseInt(args[4]);
                if (index < 0 || index >= goods.size()) return 0;
                var offer = goods.get(index);
                var data = Campaign.get(l);
                var hero = data.hero(p.getUUID());
                if (!Campaign.pay(p, hero, offer.silver)) return 0;
                if (offer.rations > 0) Campaign.inc(hero, "food", offer.rations);
                else {
                    var copy = offer.stack.copy();
                    if (!p.addItem(copy)) p.drop(copy, false);
                }
                data.setDirty();
                MainQuest.onTrade(l, p.getUUID());
                Campaign.msg(p, offer.rations > 0 ? "战团口粮 +" + offer.rations : "已购入 " + offer.stack.getHoverName().getString());
                openShop(p, seller, role);
                return 1;
            }
            if (args[1].equals("jobbuy")) {
                if (!(l.getEntity(Integer.parseInt(args[2])) instanceof Folk seller) || !canTalk(p, seller)) return 0;
                long day = Long.parseLong(args[3]);
                if (day != Exchange.tradingDay(l)) return 0;
                var goods = citizenJobOffers(l, seller, day);
                int index = Integer.parseInt(args[4]);
                if (index < 0 || index >= goods.size()) return 0;
                var offer = goods.get(index);
                var data = Campaign.get(l);
                var hero = data.hero(p.getUUID());
                if (!Campaign.pay(p, hero, offer.silver)) return 0;
                if (offer.rations > 0) Campaign.inc(hero, "food", offer.rations);
                else {
                    var copy = offer.stack.copy();
                    if (!p.addItem(copy)) p.drop(copy, false);
                }
                data.setDirty();
                MainQuest.onTrade(l, p.getUUID());
                Campaign.msg(p, "已向 " + seller.person + " 购入 " + offer.stack.getHoverName().getString() + " ×" + offer.stack.getCount() + "。");
                get(l).openErrand(p, seller);
                return 1;
            }
            if (!args[1].equals("errand") || !(l.getEntity(Integer.parseInt(args[3])) instanceof Folk f) || !canTalk(p, f)) return 0;
            long day = Long.parseLong(args[4]);
            if (day != Exchange.tradingDay(l)) return 0;
            var state = get(l);
            if (args[2].equals("accept") && eligible(f)) {
                if (Contracts.totalActiveQuests(l, p) >= Contracts.MAX_ACTIVE) {
                    Campaign.msg(p, "📜 每次最多只能同时领取 " + Contracts.MAX_ACTIVE + " 项委托任务！请先完成或放弃当前任务。");
                    return 0;
                }
                var record = state.errandRecord(p, f.site);
                if (taken(record, day) || completed(record, day)) return 0;
                var order = errand(p, f.site, day);
                record.putLong("day", day);
                record.putString("giver", f.key);
                Campaign.section(state.records, "errands").put(state.errandKey(p, f.site), record);
                state.setDirty();
                if (order.item == null && f.site != null) {
                    BuildingType targetType = switch (order.recipient) {
                        case "wpn" -> BuildingType.WEAPON_SHOP;
                        case "arm" -> BuildingType.ARMOR_SHOP;
                        case "inn" -> BuildingType.TAVERN;
                        case "gro" -> BuildingType.GROCER;
                        default -> null;
                    };
                    if (targetType != null) {
                        for (var sl : buildingCatalog(f.site, l.getSeed())) {
                            if (sl.type() == targetType) {
                                int tx = f.site.x() + f.site.rotateX(sl.localX(), sl.localZ());
                                int tz = f.site.z() + f.site.rotateZ(sl.localX(), sl.localZ());
                                Contracts.giveQuestCompass(l, p, 8000L + day, order.title, tx, sl.floorY() + 1, tz);
                                break;
                            }
                        }
                    }
                }
                state.openErrand(p, f);
                return 1;
            }
            if (args[2].equals("deliver") && state.finishErrand(p, f, day, true)) return 1;
        } catch (NumberFormatException ignored) {
            return 0;
        }
        return 0;
    }

    private boolean finishErrand(ServerPlayer p, Folk f, long day, boolean reportMissing) {
        var order = errand(p, f.site, day);
        var record = errandRecord(p, f.site);
        if (!taken(record, day) || completed(record, day)) return false;
        if (order.item == null) {
            if (!recipient(f, order)) return false;
        } else {
            if (!eligible(f) || !record.getString("giver").equals(f.key)) return false;
            if (!Campaign.take(p, order.item, order.count)) {
                if (reportMissing) Campaign.msg(p, "请先备齐委托物资。");
                return false;
            }
        }
        record.putLong("completed", day);
        setDirty();
        var l = p.serverLevel();
        var data = Campaign.get(l);
        var hero = data.hero(p.getUUID());
        Campaign.inc(hero, "silver", order.silver);
        Campaign.inc(hero, "rep", 1);
        var realms = Realms.get(l);
        var owner = realms.owner(WorldChart.of(l.getSeed()), f.site);
        realms.adjustPlayerStanding(l, p.getUUID(), owner == null ? f.site.style() : owner.flag(), 1);
        data.setDirty();
        Contracts.clearQuestCompasses(p);
        Campaign.msg(p, "市民委托完成，获得 " + order.silver + " 银币、1 声望和 1 港口势力好感。");
        return true;
    }

    /** 2.4.0 Entering jail fails any active citizen daily errand. */
    static int failActiveOnJail(ServerLevel l, ServerPlayer p) {
        long day = Exchange.tradingDay(l);
        var state = get(l);
        var all = state.records.getCompound("errands");
        String prefix = p.getUUID() + ":";
        int failed = 0;
        for (String key : all.getAllKeys()) {
            if (!key.startsWith(prefix)) continue;
            var rec = all.getCompound(key);
            if (taken(rec, day) && !completed(rec, day)) {
                rec.remove("day");
                failed++;
            }
        }
        if (failed > 0) state.setDirty();
        return failed;
    }

    static boolean triggerPirateEventNow(ServerLevel l, Site site, ServerPlayer player, Map<String, Folk> live,
                                         Set<String> active) {
        if (site.resource() || site.style() != HarborStyle.CORSAIR || player.serverLevel() != l
            || player.isSpectator() || !player.isAlive()
            || !site.equals(WorldChart.of(l.getSeed()).at(player.getBlockX(), player.getBlockZ()))) return false;
        var state = get(l);
        if (state.incidents.containsKey(site.key()) || state.incidents.size() >= MAX_INCIDENTS) return false;
        var schedule = Campaign.section(Campaign.section(state.records, "piratePorts"), site.key());
        long serial = schedule.getLong("serial");
        Crime crime = Crime.values()[Math.floorMod(serial, Crime.values().length)];
        var market = marketStand(l, site, 0);
        BlockPos scene;
        Folk victim = null;
        if (crime == Crime.MUG) {
            victim = live.values().stream().filter(f -> local(f, site) && (citizen(f) || f.job == Folk.Job.TRADE)
                    && f.distanceToSqr(player) <= CRIME_RADIUS * CRIME_RADIUS)
                .min(Comparator.<Folk>comparingDouble(player::distanceToSqr).thenComparing(f -> f.key)).orElse(null);
            if (victim == null) return false;
            // Start on the street outside the target's building or near their current route.
            var target = victim.blockPosition();
            scene = null;
            double closest = 18 * 18;
            for (var stop : patrolRoute(site, buildingCatalog(site, l.getSeed()))) {
                var point = Settlements.nearby(l, stop, 3, Set.of(target));
                if (point != null && point.distSqr(target) < closest) {
                    closest = point.distSqr(target);
                    scene = point;
                }
            }
            if (scene == null) scene = Settlements.nearby(l, target.offset(4, 0, 0), 3, Set.of(target));
        } else if (crime == Crime.PICK) {
            scene = market;
        } else {
            scene = Settlements.nearby(l, world(site, 0, PLAZA_Y + 1, 17), 5);
        }
        if (scene == null || scene.distSqr(player.blockPosition()) > CRIME_RADIUS * CRIME_RADIUS) return false;

        String key = "crime:" + crime.key + ":" + site.key() + ":" + serial;
        var suspects = new ArrayList<Folk>(2);
        var first = spawn(l, site, key + ":0", scene, live, Folk.Job.BANDIT, crime.title, 0);
        if (first == null) return false;
        suspects.add(first);
        if (crime == Crime.BRAWL) {
            BlockPos secondPos = Settlements.nearby(l, scene.offset(3, 0, 0), 3, Set.of(scene));
            var second = secondPos == null ? null : spawn(l, site, key + ":1", secondPos, live, Folk.Job.BANDIT, crime.title, 1);
            if (second == null) {
                first.discard();
                live.remove(first.key);
                return false;
            }
            suspects.add(second);
            first.getPersistentData().putUUID(CRIME_TARGET, second.getUUID());
            second.getPersistentData().putUUID(CRIME_TARGET, first.getUUID());
            first.setTarget(second);
            second.setTarget(first);
        } else if (crime == Crime.MUG) {
            first.getPersistentData().putUUID(CRIME_TARGET, victim.getUUID());
            first.setTarget(victim);
        } else {
            first.setGlowingTag(true);
            first.mode = "peace";
        }
        for (Folk suspect : suspects) {
            suspect.addTag(MANAGED);
            active.add(suspect.key);
        }
        long now = l.getGameTime();
        state.incidents.put(site.key(), new Incident(crime, List.copyOf(suspects), victim, now + CRIME_DURATION, scene));
        schedule.putLong("serial", serial + 1);
        long nextDelay = night(l)
            ? (900 + Math.floorMod(SeaTerrain.mix(l.getSeed() + serial, site.x(), site.z()), 700))
            : (3600 + Math.floorMod(SeaTerrain.mix(l.getSeed() + serial, site.x(), site.z()), 2400));
        schedule.putLong("next", now + nextDelay);
        state.setDirty();
        announce(l, scene, switch (crime) {
            case BRAWL -> "围观者：打起来了！有人能拦住他们吗？";
            case MUG -> "港民：救命！有人当街抢劫！";
            case PICK -> "摊主：看住钱袋！那个发光的家伙正在行窃！";
        });
        l.sendParticles(ParticleTypes.ANGRY_VILLAGER, scene.getX() + .5, scene.getY() + 1.5, scene.getZ() + .5,
            8, 1, .35, 1, .04);
        return true;
    }

    private void updateIncidents(ServerLevel l, Map<Site, List<ServerPlayer>> ports, Map<String, Folk> live, Set<String> active) {
        var iterator = incidents.values().iterator();
        while (iterator.hasNext()) {
            Incident incident = iterator.next();
            Site site = incident.suspects.getFirst().site;
            if (l.getGameTime() >= incident.expires || !ports.containsKey(site)
                || incident.suspects.stream().anyMatch(suspect -> !suspect.isAlive() || live.get(suspect.key) != suspect)
                || incident.victim != null && !incident.victim.isAlive()) {
                incident.clear(null);
                iterator.remove();
                continue;
            }
            for (Folk suspect : incident.suspects) active.add(suspect.key);
            if (incident.crime == Crime.PICK) movePickpocket(l, live, incident);
        }
    }

    private static void movePickpocket(ServerLevel l, Map<String, Folk> live, Incident incident) {
        Folk thief = incident.suspects.getFirst();
        long phase = l.getGameTime() % 200;
        if (phase >= 100) {
            int lane = Math.floorMod(l.getGameTime() / 200, 4);
            thief.walk(marketStand(l, thief.site, lane), 1.15);
            return;
        }
        var mark = live.values().stream().filter(f -> f != thief && local(f, thief.site) && !f.key.startsWith("crime:")
                && (citizen(f) || f.job == Folk.Job.TRADE) && incident.scene.distSqr(f.blockPosition()) <= 20 * 20)
            .min(Comparator.<Folk>comparingDouble(thief::distanceToSqr).thenComparing(f -> f.key)).orElse(null);
        if (mark == null) {
            thief.walk(incident.scene, .93);
        } else if (thief.distanceToSqr(mark) > 4) {
            thief.walk(mark.blockPosition(), 1.08);
        } else if (l.getGameTime() % 40 == 0) {
            l.sendParticles(ParticleTypes.POOF, mark.getX(), mark.getY() + 1, mark.getZ(), 4, .2, .2, .2, .02);
            thief.walk(marketStand(l, thief.site, 1), 1.2);
        }
    }

    /** 2.15.27 Strict isolation for Pirate Bay gang skirmishes: rivals fight each other, NEVER slaughter bystanders/shopkeepers or unprovoked passersby! */
    static boolean isGangHostile(Folk a, LivingEntity b) {
        if (a == null || b == null || a == b || !b.isAlive() || b.isSpectator()) return false;
        boolean aGang = a.key.startsWith("pirategang:");
        boolean bGang = b instanceof Folk bf && bf.key.startsWith("pirategang:");
        if (aGang && bGang) {
            Folk bf = (Folk) b;
            long serA = a.getPersistentData().getLong("pirateGangSerial");
            long serB = bf.getPersistentData().getLong("pirateGangSerial");
            String sA = a.getPersistentData().getString("pirateGangSide");
            String sB = bf.getPersistentData().getString("pirateGangSide");
            return serA == serB && !sA.isEmpty() && !sB.isEmpty() && !sA.equals(sB);
        }
        Folk gang = aGang ? a : (bGang ? (Folk) b : null);
        LivingEntity other = aGang ? b : a;
        if (gang == null) return false;
        long now = gang.level().getGameTime();
        var pd = gang.getPersistentData();
        if (other instanceof net.minecraft.world.entity.player.Player p) {
            if (p.isCreative() || p.isSpectator()) return false;
            return pd.hasUUID("lawlessFoe") && p.getUUID().equals(pd.getUUID("lawlessFoe"))
                && now < pd.getLong("lawlessFoeUntil");
        }
        if (other instanceof Folk of) {
            UUID owner = of.captain != null ? of.captain : of.escortOwner();
            if (owner != null && pd.hasUUID("lawlessFoe") && owner.equals(pd.getUUID("lawlessFoe"))
                && now < pd.getLong("lawlessFoeUntil")) {
                return true;
            }
            return gang.getLastHurtByMob() == of || of.getLastHurtByMob() == gang;
        }
        return false;
    }

    /** 2.15.26-2.15.27 Nighttime chaotic pirate gang skirmishes (strictly capped at 1 clash per port; winners disperse cleanly!). */
    static boolean tickPirateNightGangClash(ServerLevel l, Site site, List<ServerPlayer> players,
                                            Map<String, Folk> live, Set<String> active) {
        if (site == null || site.style() != HarborStyle.CORSAIR || players.isEmpty()) return false;
        long now = l.getGameTime();
        String prefix = "pirategang:" + site.key() + ":";
        int aliveA = 0, aliveB = 0;
        var members = new ArrayList<Folk>();
        for (var f : live.values()) {
            if (!f.key.startsWith(prefix) || !f.isAlive()) continue;
            long exp = f.getPersistentData().getLong("gangExpires");
            boolean near = players.stream().anyMatch(p -> p.distanceToSqr(f) <= 92.0 * 92.0);
            if (near && now < exp && (night(l) || f.getTarget() != null)) {
                members.add(f);
                if ("A".equals(f.getPersistentData().getString("pirateGangSide"))) aliveA++;
                else aliveB++;
            }
        }
        // If one side wiped out the other and no one is fighting a player, shorten expiry so victors disperse in 5s instead of lingering!
        boolean oneSided = (aliveA == 0) != (aliveB == 0);
        for (var f : members) {
            var pd = f.getPersistentData();
            if (oneSided && !(f.getTarget() instanceof ServerPlayer)) {
                long capExp = now + 100L;
                if (pd.getLong("gangExpires") > capExp) pd.putLong("gangExpires", capExp);
            }
            active.add(f.key);
        }
        // Never spawn a second gang clash while ANY members of a previous clash are still active!
        if (aliveA + aliveB > 0) return false;
        if (!night(l)) return false;
        // 2.15.30 Pace down Pirate Bay chaos: don't stack gang clash on top of an active mystic street brawl!
        var state = get(l);
        var gangSched = Campaign.section(Campaign.section(state.records, "pirateGangs"), site.key());
        for (var f : live.values()) {
            if (WanderingMystics.isWanderer(f) && f.isAlive() && f.site != null && site.key().equals(f.site.key())
                && now < f.getPersistentData().getLong("brawlUntil")) {
                if (gangSched.getLong("next") < now + 400L) {
                    gangSched.putLong("next", now + 400L);
                    state.setDirty();
                }
                return false;
            }
        }
        long nextAt = gangSched.getLong("next");
        if (nextAt == 0L) {
            gangSched.putLong("next", now + 600L + l.random.nextInt(600));
            state.setDirty();
            return false;
        }
        if (now < nextAt) return false;
        return spawnPirateNightGangClash(l, site, players, live, active);
    }

    static boolean spawnPirateNightGangClash(ServerLevel l, Site site, List<ServerPlayer> players,
                                             Map<String, Folk> live, Set<String> active) {
        long now = l.getGameTime();
        var state = get(l);
        var gangSched = Campaign.section(Campaign.section(state.records, "pirateGangs"), site.key());
        long serial = gangSched.getLong("serial") + 1;
        BlockPos anchor = Settlements.nearby(l, world(site, l.random.nextBoolean() ? -14 : 14, PLAZA_Y + 1, 14), 6);
        if (anchor == null) anchor = Settlements.nearby(l, world(site, 0, PLAZA_Y + 1, 17), 6);
        if (anchor == null) return false;
        final BlockPos spot = anchor;
        if (Sparring.nearRing(l, spot, 14.0) || players.stream().noneMatch(p -> spot.distSqr(p.blockPosition()) <= 84.0 * 84.0)) {
            gangSched.putLong("next", now + 200L);
            state.setDirty();
            return false;
        }
        String[] gangA = {"黑帆帮", "血锚帮", "碎骨帮"};
        String[] gangB = {"红鲨帮", "断桅帮", "毒雾帮"};
        String nameA = gangA[Math.floorMod(serial, gangA.length)];
        String nameB = gangB[Math.floorMod(serial * 3 + 1, gangB.length)];
        int perSide = site.capital() ? (2 + l.random.nextInt(2)) : 2; // 2v2 or 3v3
        var sideA = new ArrayList<Folk>();
        var sideB = new ArrayList<Folk>();
        long expires = now + 1100L;
        for (int sIdx = 0; sIdx < 2; sIdx++) {
            String sideCode = sIdx == 0 ? "A" : "B";
            String gangName = sIdx == 0 ? nameA : nameB;
            for (int i = 0; i < perSide; i++) {
                BlockPos off = anchor.offset((sIdx == 0 ? -4 : 4) + (i % 2) * 2, 0, (i / 2) * 2 - 1);
                BlockPos pos = Settlements.nearby(l, off, 4);
                if (pos == null) continue;
                String key = "pirategang:" + site.key() + ":" + serial + ":" + sideCode + ":" + i;
                var f = new Folk(Folk.TYPE.get(), l);
                f.site = site;
                f.key = key;
                f.home = pos;
                f.mode = "free";
                boolean leaderMystic = i == 0 && l.random.nextInt(100) < 40;
                f.customTitle = gangName + (leaderMystic ? "非凡头目" : "夜战海盗");
                long id = SeaTerrain.mix(l.getSeed() ^ (serial * 997L), sIdx * 31 + i, site.x());
                if (leaderMystic) {
                    f.mystic = true;
                    f.mysticPath = Arcana.randomOrthodoxPath(new Random(id));
                    f.mysticTier = l.random.nextInt(3) == 0 ? 2 : 1;
                }
                f.dress(Folk.Job.BANDIT, HarborStyle.CORSAIR, Folk.identity(HarborStyle.CORSAIR, id),
                    leaderMystic ? 4 : 3, i % 3, id);
                if (leaderMystic) f.applyMysticPassives();
                f.getPersistentData().putString("pirateGangSide", sideCode);
                f.getPersistentData().putLong("pirateGangSerial", serial);
                f.getPersistentData().putLong("gangExpires", expires);
                f.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, sIdx == 0 ? -90 : 90, 0);
                if (l.addFreshEntity(f)) {
                    live.put(key, f);
                    active.add(key);
                    if (sIdx == 0) sideA.add(f); else sideB.add(f);
                }
            }
        }
        if (sideA.isEmpty() || sideB.isEmpty()) {
            sideA.forEach(Entity::discard);
            sideB.forEach(Entity::discard);
            return false;
        }
        for (int i = 0; i < sideA.size(); i++) sideA.get(i).setTarget(sideB.get(i % sideB.size()));
        for (int i = 0; i < sideB.size(); i++) sideB.get(i).setTarget(sideA.get(i % sideA.size()));
        gangSched.putLong("serial", serial);
        gangSched.putLong("next", now + 2600L + l.random.nextInt(1400));
        state.setDirty();
        announce(l, anchor, "☠ [黑湾夜乱] 「" + nameA + "」与「" + nameB + "」在夜色街口狭路相逢，双方拔刀火并起来！");
        return true;
    }

    private static void announce(ServerLevel l, BlockPos scene, String message) {
        for (ServerPlayer player : l.players()) if (!player.isSpectator() && player.isAlive()
            && scene.distSqr(player.blockPosition()) <= CRIME_RADIUS * CRIME_RADIUS) Campaign.msg(player, message);
    }

    static boolean isCrimeHostile(Folk a, LivingEntity b) {
        if (b == a || !b.isAlive() || b.isSpectator()) return false;
        if (a.key.startsWith("crime:")) {
            var data = a.getPersistentData();
            if (data.hasUUID(CRIME_TARGET) && data.getUUID(CRIME_TARGET).equals(b.getUUID())) return true;
            return !a.key.startsWith("crime:pick:") && b == a.getLastHurtByMob();
        }
        if (b instanceof Folk criminal && criminal.key.startsWith("crime:")) {
            var data = criminal.getPersistentData();
            return (a.job == Folk.Job.GUARD || a.job == Folk.Job.OFFICER) && local(a, criminal.site)
                || data.hasUUID(CRIME_TARGET) && data.getUUID(CRIME_TARGET).equals(a.getUUID());
        }
        return false;
    }

    static void onNpcKilled(ServerLevel l, Folk victim, Entity killer) {
        if (!victim.key.startsWith("crime:")) return;
        ServerPlayer player = killer instanceof ServerPlayer p ? p
            : killer instanceof Folk f && f.captain != null ? l.getServer().getPlayerList().getPlayer(f.captain) : null;
        get(l).resolve(l, victim, player, false);
    }

    private void resolve(ServerLevel l, Folk suspect, ServerPlayer player, boolean arrest) {
        if (suspect.site == null) return;
        var incident = incidents.get(suspect.site.key());
        if (incident == null || !incident.suspects.contains(suspect) || arrest && incident.crime != Crime.PICK) return;
        // Both death hooks can see the same entity. Removing its incident claims the payout once.
        incidents.remove(suspect.site.key());
        incident.clear(suspect);
        if (arrest) suspect.discard();
        if (player == null) return;

        Crime crime = incident.crime;
        var data = Campaign.get(l);
        var hero = data.hero(player.getUUID());
        Campaign.inc(hero, "silver", crime.silver);
        Campaign.inc(hero, "rep", crime.reputation);
        Campaign.addHonor(l, player.getUUID(), crime.honor);
        data.setDirty();
        String message = switch (crime) {
            case BRAWL -> "斗殴已制止。";
            case MUG -> incident.victim != null && incident.victim.isAlive()
                ? incident.victim.person + "：多谢解围！" : "劫匪已被制止。";
            case PICK -> "赃物已追回。";
        };
        if (crime == Crime.PICK) {
            var supplies = switch (l.random.nextInt(4)) {
                case 0 -> new ItemStack(Items.BREAD, 4);
                case 1 -> new ItemStack(Items.ARROW, 8);
                case 2 -> new ItemStack(Items.COOKED_SALMON, 3);
                default -> new ItemStack(Items.TORCH, 8);
            };
            player.getInventory().placeItemBackInInventory(supplies);
            message += " 追回补给 " + supplies.getHoverName().getString() + " ×" + supplies.getCount() + "。";
        }
        Campaign.msg(player, message + " 获得 " + crime.silver + " 银币、" + crime.honor + " 荣誉"
            + (crime.reputation > 0 ? "和 " + crime.reputation + " 声望。" : "。"));
    }
}
