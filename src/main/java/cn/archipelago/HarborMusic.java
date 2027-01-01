package cn.archipelago;

import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import cn.archipelago.IslandLayout.HarborStyle;

/**
 * Registers all 17 bespoke orchestral & cultural BGM SoundEvents for Mare Universalis (海权风云)
 * and resolves the authoritative per-player scene track on the server (delta-synced only on track change).
 */
final class HarborMusic {
    private static final DeferredRegister<SoundEvent> SOUNDS =
        DeferredRegister.create(Registries.SOUND_EVENT, Archipelago.ID);

    static final Map<String, DeferredHolder<SoundEvent, SoundEvent>> TRACKS = new LinkedHashMap<>();

    static final String TITLE_THEME     = reg("title_theme");
    static final String SEA_CALM        = reg("sea_calm");
    static final String SEA_STORM       = reg("sea_storm");
    static final String BATTLE_NAVAL    = reg("battle_naval");
    static final String BATTLE_SKIRMISH = reg("battle_skirmish");
    static final String BOSS_ABYSSAL    = reg("boss_abyssal");
    static final String PORT_SAKURA     = reg("port_sakura");
    static final String PORT_NEUTRAL    = reg("port_neutral");
    static final String PORT_CORSAIR    = reg("port_corsair");
    static final String PORT_FOUNDRY    = reg("port_foundry");
    static final String PORT_EUROPE     = reg("port_europe");
    static final String PORT_SAFFRON    = reg("port_saffron");
    static final String PORT_NORTHERN   = reg("port_northern");
    static final String PORT_LAGOON     = reg("port_lagoon");
    static final String PORT_ASTRAL     = reg("port_astral");
    static final String DUNGEON_RUINS   = reg("dungeon_ruins");
    static final String ARENA_TOURNEY   = reg("arena_tourney");

    private static final Map<UUID, String> LAST_SENT = new java.util.concurrent.ConcurrentHashMap<>();

    private HarborMusic() {}

    private static String reg(String key) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Archipelago.ID, "music." + key);
        TRACKS.put(key, SOUNDS.register("music." + key, () -> SoundEvent.createVariableRangeEvent(id)));
        return key;
    }

    static void install(IEventBus bus) {
        SOUNDS.register(bus);
    }

    static SoundEvent soundOf(String key) {
        var h = TRACKS.get(key);
        return h != null ? h.get() : null;
    }

    static void clearPlayer(UUID id) {
        if (id != null) LAST_SENT.remove(id);
    }

    /** Called every 20 ticks (1s) per player in Settlements.tick; sends tiny delta packet ONLY when track changes! */
    static void syncPlayer(ServerLevel l, ServerPlayer p, List<Keel> ships) {
        if (p == null || !p.isAlive() || p.isSpectator()) return;
        String track = resolveTrack(l, p, ships);
        String prev = LAST_SENT.get(p.getUUID());
        if (track.equals(prev)) return;
        LAST_SENT.put(p.getUUID(), track);
        var pkt = new Bulletin("", "");
        pkt.data().putBoolean("bgmSync", true);
        pkt.data().putString("bgmTrack", track);
        pkt.open(p);
    }

    static String resolveTrack(ServerLevel l, ServerPlayer p, List<Keel> ships) {
        long now = l.getGameTime();
        var chart = WorldChart.of(l.getSeed());
        var site = chart.at(p.getBlockX(), p.getBlockZ());

        // 1. Abyssal Tide Lord Boss nearby (highest priority)
        var cult = AbyssalCult.get(l);
        if (cult.isBossActive()) {
            Mob boss = cult.activeBoss(l);
            if (boss != null && boss.isAlive() && boss.distanceToSqr(p) <= 128.0 * 128.0) {
                return BOSS_ABYSSAL;
            }
        }

        // 2. Active Tournament Arena match nearby
        for (var f : Folk.ALL_LIVE) {
            if (f != null && f.level() == l && f.isAlive() && Tournaments.isArenaFighter(f)
                && f.distanceToSqr(p) <= 40.0 * 40.0) {
                return ARENA_TOURNEY;
            }
        }

        // 3. Boarding melee or active Naval Fleet Battle / Siege
        boolean boardingNear = false;
        boolean navalBattleNear = false;
        for (var s : ships) {
            if (s.tag.getBoolean("wreck")) continue;
            double d2 = s.position().distanceToSqr(p.position());
            if (s.tag.getInt("boarding") > 0 && d2 <= 95.0 * 95.0) {
                boardingNear = true;
                break;
            }
            if (now < s.tag.getLong("engagedUntil") && d2 <= 165.0 * 165.0) {
                navalBattleNear = true;
            }
        }
        if (boardingNear) return BATTLE_SKIRMISH;
        if (navalBattleNear || (site != null && Sieges.get(l).siegeAt(site) != null)) {
            return BATTLE_NAVAL;
        }

        // 4. Close-quarters land skirmish / sparring / recent hostile combat (within 8 seconds)
        if (Sparring.busy(p)) return BATTLE_SKIRMISH;
        int tSinceHit = Math.min(
            p.tickCount - p.getLastHurtByMobTimestamp(),
            p.tickCount - p.getLastHurtMobTimestamp());
        if (p.tickCount > 160 && tSinceHit >= 0 && tSinceHit <= 160) {
            var foe = p.getLastHurtByMob() != null ? p.getLastHurtByMob() : p.getLastHurtMob();
            if (foe != null && foe.isAlive() && foe.distanceToSqr(p) <= 48.0 * 48.0
                && (foe instanceof Folk || foe instanceof Enemy || Monsters.isMonster(foe))) {
                return BATTLE_SKIRMISH;
            }
        }

        // 5. Underground Dungeon / Mine / Ancient Ruin
        if (p.getY() < IslandLayout.SEA_LEVEL - 8 && site != null && !site.frontier()
            && Underground.kindOf(site) != Underground.Kind.NONE) {
            return DUNGEON_RUINS;
        }

        // 6. Settled Cultural Port Theme
        if (site != null && !site.frontier()) {
            HarborStyle style = site.style();
            if (site.resource()) {
                var ctrl = WorldDirector.controlOf(l, chart, site);
                if (ctrl.kind() != WorldDirector.ControlKind.UNCLAIMED) style = ctrl.dressStyle();
            }
            return portTrackFor(style);
        }

        // 7. Open Sea (Storm / Rain vs Sunny Calm)
        if (l.isRaining() || l.isThundering() || l.getLevelData().isRaining() || l.getLevelData().isThundering()) {
            return SEA_STORM;
        }
        return SEA_CALM;
    }

    static String portTrackFor(HarborStyle style) {
        if (style == null) return SEA_CALM;
        return switch (style) {
            case SAKURA -> PORT_SAKURA;
            case NEUTRAL -> PORT_NEUTRAL;
            case CORSAIR -> PORT_CORSAIR;
            case FOUNDRY -> PORT_FOUNDRY;
            case SOUTHERN, WINDMILL -> PORT_EUROPE;
            case SAFFRON -> PORT_SAFFRON;
            case NORTHERN -> PORT_NORTHERN;
            case LAGOON -> PORT_LAGOON;
            case ASTRAL -> PORT_ASTRAL;
            case WILD -> SEA_CALM;
        };
    }
}
