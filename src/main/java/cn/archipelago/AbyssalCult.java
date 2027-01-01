package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.BossEvent;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;

/**
 * 1.3.0 Shadow Antagonist Faction: 「渊潮教团」(Abyssal Tide Cult).
 * Operates 5 hidden oceanic ritual sanctums, advances a world-level summoning ritual
 * (generating eerie telegrams and shipping stock shocks), reacts to NPC faction expeditions,
 * and culminates in summoning the colossal multi-phase Boss 「深渊潮主 · 渊海古神化身」.
 */
final class AbyssalCult extends SavedData {
    static final int CULTIST_ZEALOT = 16;
    static final int CULTIST_PRIEST = 17;
    static final int CULTIST_HIGH_PRIEST = 18;
    static final int ABYSSAL_BOSS = 19;

    private static final String SAVE_NAME = "archipelago_cult";
    private static final Factory<AbyssalCult> FACTORY = new Factory<>(AbyssalCult::new, (t, r) -> new AbyssalCult(t));
    private static final String[] SANCTUM_NAMES = {
        "沉钟暗坛", "黑潮祭礁", "冥螺圣座", "断桅渊坛", "深渊主祭坛"
    };
    private static final Map<ServerLevel, ServerBossEvent> BOSS_BARS = new WeakHashMap<>();
    private static final Map<Long, List<Sanctum>> SANCTUM_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    record Sanctum(int id, String name, int x, int z, boolean grand) {}

    final CompoundTag root;
    private long bossMissingSince = -1L;

    AbyssalCult() { this(new CompoundTag()); }
    AbyssalCult(CompoundTag t) { root = t; }

    static AbyssalCult get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider lookup) {
        return root.copy();
    }

    int ritual() {
        return Math.clamp(root.getInt("ritual"), 0, 100);
    }

    void addRitual(int delta) {
        int updated = Math.clamp(ritual() + delta, 0, 100);
        root.putInt("ritual", updated);
        if (updated < 100) root.remove("bossPending");
        setDirty();
    }

    boolean isBossActive() {
        return root.getBoolean("bossActive");
    }

    int bossKills() {
        return root.getInt("bossKills");
    }

    boolean isPurified(int sanctumId, long now) {
        long until = root.getCompound("purifiedUntil").getLong("s" + sanctumId);
        return until > now;
    }

    int activeSanctumCount(long now) {
        int n = 0;
        for (int i = 0; i < SANCTUM_NAMES.length; i++) if (!isPurified(i, now)) n++;
        return n;
    }

    /** Generates 5 deterministic open-sea Sanctum coordinates safely away from capitals & ports (cached per seed!). */
    static List<Sanctum> sanctums(long seed) {
        if (SANCTUM_CACHE.size() > 16) SANCTUM_CACHE.clear();
        return SANCTUM_CACHE.computeIfAbsent(seed, s -> {
            var chart = WorldChart.of(s);
            var list = new ArrayList<Sanctum>(SANCTUM_NAMES.length);
            for (int i = 0; i < SANCTUM_NAMES.length; i++) {
                long h = SeaTerrain.mix(s ^ 0x51a9c7d3b4e2f107L, i * 173 + 19, 991);
                double ang = (i * (Math.PI * 2.0 / SANCTUM_NAMES.length)) + ((h & 255) / 255.0 - 0.5) * 0.45;
                double rad = (i == 4 ? 2650.0 : 1850.0 + ((h >>> 8) % 850));
                int x = (int) Math.round(Math.cos(ang) * rad);
                int z = (int) Math.round(Math.sin(ang) * rad);
                for (int tries = 0; tries < 16; tries++) {
                    if (chart.at(x, z) == null && Monsters.farFromCapitals(chart, x, z)) break;
                    x += (int) Math.round(Math.cos(ang) * 180);
                    z += (int) Math.round(Math.sin(ang) * 180);
                }
                list.add(new Sanctum(i, SANCTUM_NAMES[i], x, z, i == 4));
            }
            return List.copyOf(list);
        });
    }

    static Sanctum nearestActive(ServerLevel l, double x, double z) {
        var data = get(l);
        long now = l.getGameTime();
        Sanctum best = null;
        double bestD = Double.POSITIVE_INFINITY;
        for (var s : sanctums(l.getSeed())) {
            if (data.isPurified(s.id(), now)) continue;
            double d = Math.hypot(s.x() - x, s.z() - z);
            if (d < bestD) { bestD = d; best = s; }
        }
        if (best == null) {
            for (var s : sanctums(l.getSeed())) {
                double d = Math.hypot(s.x() - x, s.z() - z);
                if (d < bestD) { bestD = d; best = s; }
            }
        }
        return best;
    }

    static String compass(double fromX, double fromZ, int toX, int toZ) {
        double dx = toX - fromX, dz = toZ - fromZ;
        int dist = (int) Math.round(Math.hypot(dx, dz));
        String dir = (dz < -40 ? "北" : dz > 40 ? "南" : "") + (dx > 40 ? "东" : dx < -40 ? "西" : "");
        if (dir.isEmpty()) dir = "附近";
        return dir + "方约 " + dist + " 格（" + toX + ", " + toZ + "）";
    }

    static void tick(ServerLevel l) {
        long now = l.getGameTime();
        var data = get(l);

        // 1. Periodic global ritual creep (every 6000 ticks = 5 min)
        if (now > 0 && now % 6000 == 3000) {
            int active = data.activeSanctumCount(now);
            if (active > 0 && !data.isBossActive()) {
                int prev = data.ritual();
                int gain = Math.max(1, (active + 1) / 2);
                data.addRitual(gain);
                int cur = data.ritual();
                if (prev < 35 && cur >= 35) {
                    pushCultTelegram(l, "【暗潮异兆】多艘远洋渔船在夜雾中目击黑袍教徒吟唱，渊潮教团仪式进度已达 " + cur + "%！", -0.014);
                } else if (prev < 70 && cur >= 70) {
                    pushCultTelegram(l, "【渊潮警报】外海海水泛起幽青磷光，渊潮教团召唤仪式逼近临界（" + cur + "%），各方水师进入戒备！", -0.025);
                } else if (prev < 100 && cur >= 100) {
                    pushCultTelegram(l, "【深渊警报】渊潮教团完成禁断祭礼，深渊主祭坛附近海域即将出现「深渊潮主」！", -0.042);
                }
                if (cur == 100) data.root.putBoolean("bossPending", true);
            }
        }

        if (now % 5 == 0 && data.isBossActive() && data.root.hasUUID("bossUuid")
            && l.getEntity(data.root.getUUID("bossUuid")) instanceof Mob boss && boss.isAlive()) {
            AbyssalAssault.tick(l, boss, now);
        }
        // 2. Boss multi-phase AI, VFX & BossBar (every 20 ticks)
        if (now % 20 == 0) {
            tickBossAndSanctums(l, data, now);
        }
    }

    /** Called by Polity AI when Astral Order or Naval Powers raid a Cultist Sanctum. */
    static boolean npcDisruptRitual(ServerLevel l, IslandLayout.HarborStyle nation, String fleetName) {
        var data = get(l);
        if (data.ritual() < 20) return false;
        int cut = nation == IslandLayout.HarborStyle.ASTRAL ? 12 : 8;
        data.addRitual(-cut);
        String nName = WorldChart.of(l.getSeed()).nations.get(nation).name();
        Exchange.get(l).pushNews(l, "秘闻",
            "【清剿邪教】" + nName + "「" + fleetName + "」突袭渊潮教团外海密坛，遏制召唤仪式 -" + cut + "%（当前 " + data.ritual() + "%）。",
            Exchange.get(l).corpForNation(nation, false), 0.014, 6, -0.008, false);
        return true;
    }

    private static void pushCultTelegram(ServerLevel l, String text, double shock) {
        var ex = Exchange.get(l);
        var impacts = new ArrayList<Exchange.CorpImpact>();
        for (var c : ex.listedCorps()) {
            if (c.sector == MarketMath.Sector.SHIPPING || c.sector == MarketMath.Sector.TRADE) {
                impacts.add(new Exchange.CorpImpact(c.id, shock, -45, null));
            }
        }
        ex.pushNews(l, "秘闻", text, impacts, new int[]{6, 7}, -shock * 0.7, true);
    }

    private static void tickBossAndSanctums(ServerLevel l, AbyssalCult data, long now) {
        Mob boss = data.activeBoss(l);
        if (boss != null) {
            data.bossMissingSince = -1L;
            if ((data.root.getInt("bossX") >> 4) != (boss.getBlockX() >> 4)
                || (data.root.getInt("bossZ") >> 4) != (boss.getBlockZ() >> 4)) {
                data.rememberBossPosition(boss);
                data.setDirty();
            }
            tickBossPhases(l, data, boss, now);
            updateBossBar(l, boss);
        } else {
            clearBossBar(l);
            var lastPosition = new BlockPos(data.root.getInt("bossX"), IslandLayout.SEA_LEVEL, data.root.getInt("bossZ"));
            if (data.isBossActive() && data.root.contains("bossX") && l.isPositionEntityTicking(lastPosition)) {
                if (data.bossMissingSince < 0) data.bossMissingSince = now;
                // Give entity loading time to catch up when a player returns to the saved chunk.
                if (now - data.bossMissingSince >= 400L) {
                    data.clearActiveBoss();
                    if (data.ritual() == 100) data.root.putBoolean("bossPending", true);
                }
            } else {
                data.bossMissingSince = -1L;
            }
        }

        if (l.players().isEmpty()) return;
        var list = sanctums(l.getSeed());
        for (ServerPlayer p : l.players()) {
            if (p.isSpectator() || !p.isAlive() || p instanceof FakePlayer) continue;
            for (var s : list) {
                double dist = Math.hypot(p.getX() - s.x(), p.getZ() - s.z());
                if (dist > 98.0) continue;
                MainQuest.onCultDiscover(l, p.getUUID(), s);
                if (data.isPurified(s.id(), now)) continue;
                ensureAltarBuilt(l, data, s);
                if (!data.root.getBoolean("built_" + s.id())) continue;
                if (now % 100 == 0 && s.grand() && data.root.getBoolean("bossPending") && !data.isBossActive()) {
                    summonInOpenWater(l, s.x(), s.z());
                }
                if (now % 160 == 0) {
                    ensureSanctumGuards(l, s);
                }
            }
        }
    }

    private static void ensureAltarBuilt(ServerLevel l, AbyssalCult data, Sanctum s) {
        String key = "built_" + s.id();
        if (data.root.getBoolean(key)) return;
        BlockPos center = new BlockPos(s.x(), IslandLayout.SEA_LEVEL, s.z());
        if (!l.hasChunksAt(center.offset(-6, 0, -6), center.offset(6, 0, 6))) return;
        // Build compact atmospheric basalt & crying-obsidian Abyssal Altar reef platform (radius 6)
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -6; dz <= 6; dz++) {
                double r = Math.hypot(dx, dz);
                if (r > 6.2) continue;
                int topY = r <= 2.5 ? IslandLayout.SEA_LEVEL + 2 : r <= 4.6 ? IslandLayout.SEA_LEVEL + 1 : IslandLayout.SEA_LEVEL;
                for (int y = IslandLayout.SEA_LEVEL - 2; y <= topY; y++) {
                    var block = (r <= 2.4 && y == topY) ? Blocks.POLISHED_BLACKSTONE_BRICKS
                        : ((dx + dz) % 3 == 0 ? Blocks.DARK_PRISMARINE : Blocks.COBBLED_DEEPSLATE);
                    l.setBlock(new BlockPos(s.x() + dx, y, s.z() + dz), block.defaultBlockState(), 2);
                }
                for (int y = topY + 1; y <= topY + 6; y++) {
                    l.setBlock(new BlockPos(s.x() + dx, y, s.z() + dz), Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
        // 4 corner obsidian ritual obelisks + central sea-lantern/crying-obsidian altar
        for (int sx : new int[]{-3, 3}) {
            for (int sz : new int[]{-3, 3}) {
                for (int dy = 2; dy <= 5; dy++) {
                    l.setBlock(new BlockPos(s.x() + sx, IslandLayout.SEA_LEVEL + dy, s.z() + sz),
                        (dy == 5 ? Blocks.CRYING_OBSIDIAN : Blocks.OBSIDIAN).defaultBlockState(), 2);
                }
                l.setBlock(new BlockPos(s.x() + sx, IslandLayout.SEA_LEVEL + 6, s.z() + sz),
                    Blocks.SOUL_LANTERN.defaultBlockState(), 2);
            }
        }
        l.setBlock(new BlockPos(s.x(), IslandLayout.SEA_LEVEL + 3, s.z()), Blocks.CRYING_OBSIDIAN.defaultBlockState(), 2);
        l.setBlock(new BlockPos(s.x(), IslandLayout.SEA_LEVEL + 4, s.z()), Blocks.SEA_LANTERN.defaultBlockState(), 2);
        data.root.putBoolean(key, true);
        data.setDirty();
    }

    private static void ensureSanctumGuards(ServerLevel l, Sanctum s) {
        int priests = 0, zealots = 0;
        for (Mob m : Monsters.LIVE) {
            if (m.level()!=l || !m.isAddedToLevel() || !m.isAlive()) continue;
            var tags = m.getPersistentData();
            if (!tags.contains("cultSanctum") || tags.getInt("cultSanctum") != s.id()
                || Math.hypot(m.getX() - s.x(), m.getZ() - s.z()) > 42) continue;
            int k = Monsters.kindOf(m);
            if (k == CULTIST_HIGH_PRIEST) priests++;
            else if (k == CULTIST_ZEALOT || k == CULTIST_PRIEST) zealots++;
        }
        BlockPos base = new BlockPos(s.x(), IslandLayout.SEA_LEVEL + 3, s.z());
        if (priests == 0) {
            var hp = Monsters.spawn(l, CULTIST_HIGH_PRIEST, base.offset(0, 0, 2));
            if (hp != null) hp.getPersistentData().putInt("cultSanctum", s.id());
        }
        if (zealots < 2) {
            int[][] offs = {{3, 0}, {-3, 0}, {0, -3}};
            for (int i = 0; i < 2 - zealots; i++) {
                int[] o = offs[i % offs.length];
                var z = Monsters.spawn(l, i == 0 ? CULTIST_PRIEST : CULTIST_ZEALOT,
                    new BlockPos(s.x() + o[0], IslandLayout.SEA_LEVEL + 2, s.z() + o[1]));
                if (z != null) z.getPersistentData().putInt("cultSanctum", s.id());
            }
        }
        ArcanaVfx.runeCircle(l, new Vec3(s.x() + 0.5, IslandLayout.SEA_LEVEL + 4.2, s.z() + 0.5), 4.2, 6, 0xbb44ff);
    }

    /** Multi-phase Boss combat choreography: Phase 2 summons Cultist Tide Priests & Maelstrom; Phase 3 enrages. */
    private static void tickBossPhases(ServerLevel l, AbyssalCult data, Mob boss, long now) {
        float frac = boss.getHealth() / Math.max(1f, boss.getMaxHealth());
        int phase = frac > 0.65f ? 1 : frac > 0.30f ? 2 : 3;
        int prevPhase = boss.getPersistentData().getInt("bossPhase");
        if (phase > prevPhase) {
            boss.getPersistentData().putInt("bossPhase", phase);
            if (phase == 2) {
                ArcanaVfx.shockRing(l, boss.position().add(0, 2, 0), 16.0, 0x42f8e0, ParticleTypes.SOUL_FIRE_FLAME);
                l.playSound(null, boss.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 1.8f, 0.72f);
                notifyNearby(l, boss.position(), 110, "§5【深渊潮主 · 二阶段】§f潮主张开葬潮涡眼，海面祭印亮起。远离漩涡！");
                for (int s : new int[]{-5, 5}) {
                    var pos = new BlockPos(boss.getBlockX() + s, IslandLayout.SEA_LEVEL + 1, boss.getBlockZ() + 4);
                    var priest = Monsters.spawn(l, CULTIST_PRIEST, pos);
                    if (priest != null) priest.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING, 2400, 0));
                }
            } else if (phase == 3) {
                ArcanaVfx.runeCircle(l, boss.position().add(0, 2.5, 0), 14.0, 8, 0xff4868);
                l.playSound(null, boss.blockPosition(), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 2.0f, 0.68f);
                boss.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, 1200, 0));
                notifyNearby(l, boss.position(), 110, "§c【深渊潮主 · 终末狂潮】§f古神化身彻底暴走。避开红色祭印，黑雨即将落下！");
            }
        }
        // Ambient abyssal aura particles
        if (now % 40 == 0) {
            l.sendParticles(ParticleTypes.SOUL_FIRE_FLAME, boss.getX(), boss.getY() + 2.2, boss.getZ(),
                10, 2.2, 1.4, 2.2, 0.04);
            if (phase == 3) {
                l.sendParticles(ParticleTypes.CRIMSON_SPORE, boss.getX(), boss.getY() + 3.0, boss.getZ(),
                    14, 3.0, 1.8, 3.0, 0.02);
            }
        }
    }

    Mob activeBoss(ServerLevel l) {
        if (!isBossActive()) return null;
        if (root.hasUUID("bossUuid")) {
            Entity existing = l.getEntity(root.getUUID("bossUuid"));
            return existing instanceof Mob mob && mob.isAlive() ? mob : null;
        }
        // Old saves may have the active flag without the entity ID.
        for (Mob mob : Monsters.LIVE) {
            if (mob.level() != l || !mob.isAlive() || mob.isRemoved() || Monsters.kindOf(mob) != ABYSSAL_BOSS) continue;
            root.putUUID("bossUuid", mob.getUUID());
            rememberBossPosition(mob);
            setDirty();
            return mob;
        }
        return null;
    }

    private void rememberBossPosition(Mob boss) {
        root.putInt("bossX", boss.getBlockX());
        root.putInt("bossZ", boss.getBlockZ());
    }

    private void clearActiveBoss() {
        root.putBoolean("bossActive", false);
        root.remove("bossUuid");
        bossMissingSince = -1L;
        setDirty();
    }

    static void onBossLeaveLevel(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel l) || !(event.getEntity() instanceof Mob mob)
            || Monsters.kindOf(mob) != ABYSSAL_BOSS || mob.getRemovalReason() != Entity.RemovalReason.UNLOADED_TO_CHUNK) return;
        var data = get(l);
        if (!data.isBossActive() || !data.root.hasUUID("bossUuid") || !data.root.getUUID("bossUuid").equals(mob.getUUID())) return;
        data.rememberBossPosition(mob);
        data.setDirty();
    }

    private static boolean canSummon(ServerPlayer p) {
        return p.isCreative() || MainQuest.stage(Campaign.get(p.serverLevel()).hero(p.getUUID())) >= 8;
    }

    private static Mob summonBoss(ServerPlayer p) {
        if (!WorldDirector.ensureActionAllowed(p, WorldDirector.ActionKind.SIEGE_OR_CONQUEST)) return null;
        if (!canSummon(p)) {
            Campaign.msg(p, "主线推进到「渊潮终末」最后一章后，即可主动召唤深渊潮主。");
            return null;
        }
        var l = p.serverLevel();
        var data = get(l);
        if (data.isBossActive()) {
            var existing = data.activeBoss(l);
            Campaign.msg(p, "深渊潮主已经降临。上一次现身海域（" + data.root.getInt("bossX") + ", "
                + data.root.getInt("bossZ") + "），请前往迎战。");
            return existing;
        }
        var boss = summonInOpenWater(l, p.getBlockX(), p.getBlockZ());
        if (boss == null) Campaign.msg(p, "附近海域太浅或有礁石，请驶向开阔深海再召唤深渊潮主。");
        return boss;
    }

    private static Mob summonInOpenWater(ServerLevel l, int centerX, int centerZ) {
        for (int radius : new int[]{18, 26, 36, 48}) {
            for (int i = 0; i < 12; i++) {
                double angle = i * Math.PI / 6.0;
                int x = centerX + (int) Math.round(Math.cos(angle) * radius);
                int z = centerZ + (int) Math.round(Math.sin(angle) * radius);
                var water = new BlockPos(x, IslandLayout.SEA_LEVEL - 6, z);
                if (!l.hasChunkAt(water) || !Slipway.openWater(l.getBlockState(water))) continue;
                var mob = summonBossAt(l, water);
                if (mob != null) return mob;
            }
        }
        return null;
    }

    static Mob summonBossAt(ServerLevel l, BlockPos waterPos) {
        var data = get(l);
        if (data.isBossActive()) return null;
        var mob = Monsters.spawn(l, ABYSSAL_BOSS, waterPos);
        if (mob == null) return null;
        data.root.putBoolean("bossActive", true);
        data.root.putBoolean("bossPending", false);
        data.root.putUUID("bossUuid", mob.getUUID());
        data.rememberBossPosition(mob);
        data.root.remove("bossSpawnTick");
        data.setDirty();

        ArcanaVfx.shockRing(l, mob.position().add(0, 3, 0), 18.0, 0x42f8e0, ParticleTypes.SPLASH);
        ArcanaVfx.runeCircle(l, mob.position().add(0, 4, 0), 14.0, 8, 0xff4868);
        l.playSound(null, mob.blockPosition(), SoundEvents.WITHER_SPAWN, SoundSource.HOSTILE, 2.4f, 0.58f);
        notifyNearby(l, mob.position(), 180,
            "§5§l★【深渊降临】§r渊潮教团的终末禁仪撕裂海面！§b深渊潮主 · 渊海古神化身§f 已于（"
                + mob.getBlockX() + ", " + mob.getBlockZ() + "）苏醒！");
        pushCultTelegram(l, "【特大紧急】「深渊潮主 · 渊海古神化身」现身海域（" + mob.getBlockX() + ", " + mob.getBlockZ() + "），海运震荡！", -0.045);
        return mob;
    }

    /** Hooked from Monsters.onDeath when a player or player's troop slays any Cultist or the Abyssal Boss! */
    static void onEntityKilled(ServerLevel l, ServerPlayer p, Entity dead, int kind) {
        var data = get(l);
        var camp = Campaign.get(l);
        var h = camp.hero(p.getUUID());
        var tags = dead.getPersistentData();
        Sanctum sanctum = null;
        if (kind == CULTIST_HIGH_PRIEST && tags.contains("cultSanctum")) {
            int sid = tags.getInt("cultSanctum");
            sanctum = sanctums(l.getSeed()).stream().filter(s -> s.id() == sid
                && Math.hypot(dead.getX() - s.x(), dead.getZ() - s.z()) <= 48).findFirst().orElse(null);
        }
        if (kind == CULTIST_ZEALOT || kind == CULTIST_PRIEST
            || kind == CULTIST_HIGH_PRIEST && (sanctum == null || data.isPurified(sanctum.id(), l.getGameTime()))) {
            data.addRitual(-4);
            h.putInt("cultKills", h.getInt("cultKills") + 1);
            camp.setDirty();
            MainQuest.onCultProgress(l, p.getUUID());
            return;
        }
        if (kind == CULTIST_HIGH_PRIEST && sanctum != null) {
            Campaign.section(data.root, "purifiedUntil").putLong("s" + sanctum.id(), l.getGameTime() + 72_000L);
            data.addRitual(-25);
            data.setDirty();
            h.putInt("cultKills", h.getInt("cultKills") + 1);
            h.putInt("sanctumsPurified", h.getInt("sanctumsPurified") + 1);
            Campaign.inc(h, "silver", 220);
            Campaign.inc(h, "rep", 8);
            Campaign.addHonor(l, p.getUUID(), 10);
            var pearl = new ItemStack(OccultItems.ABYSS_PEARL.get(), 1);
            if (!p.addItem(pearl)) p.drop(pearl, false);
            camp.setDirty();
            ArcanaVfx.runeCircle(l, dead.position().add(0, 1, 0), 6.0, 8, 0x7ef5ff);
            l.playSound(null, dead.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 1.3f, 1.1f);
            Campaign.msg(p, "★ 成功净化渊潮密坛「" + sanctum.name()
                + "」！召唤仪式进度 -25%（当前 " + data.ritual() + "%），获赏 220银 · 名望+8 · 深渊珍珠×1！");
            pushCultTelegram(l, "【秘坛覆灭】船长「" + p.getScoreboardName() + "」捣毁渊潮教团密坛「"
                + sanctum.name() + "」，海域航线恢复安宁！", 0.020);
            MainQuest.onCultProgress(l, p.getUUID());
            return;
        }
        if (kind == ABYSSAL_BOSS && finishBossEncounter(l, dead)) {

            Campaign.inc(h, "silver", 1200);
            Campaign.inc(h, "rep", 25);
            Campaign.addHonor(l, p.getUUID(), 25);
            h.putBoolean("abyssalSlayer", true);
            h.putInt("bossSlays", h.getInt("bossSlays") + 1);
            int spiritGain = Math.clamp(60 - h.getInt("spiritBonus"), 0, 30);
            h.putInt("spiritBonus", h.getInt("spiritBonus") + spiritGain);
            h.putInt("spiritCur", Arcana.maxSpirit(h));
            var pearls = new ItemStack(OccultItems.ABYSS_PEARL.get(), 3);
            var bombs = new ItemStack(OccultItems.STAR_BOMB.get(), 5);
            if (!p.addItem(pearls)) p.drop(pearls, false);
            if (!p.addItem(bombs)) p.drop(bombs, false);
            camp.setDirty();

            ArcanaVfx.shockRing(l, dead.position().add(0, 2, 0), 20.0, 0xffe478, ParticleTypes.END_ROD);
            l.playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1.4f, 1.0f);
            Campaign.msg(p, "🏆【镇渊海主】你击败了「深渊潮主」！获赏 1200银 · 名望+25 · 道德+25 · 深渊珍珠×3"
                + (spiritGain > 0 ? " · 永久灵力上限+" + spiritGain : "") + "！");
            pushCultTelegram(l, "【举世欢腾】传奇船长「" + p.getScoreboardName()
                + "」率众击溃「深渊潮主」，粉碎渊潮教团末日阴谋！群岛航运全面回暖，股市大涨！", 0.048);
            MainQuest.onBossDefeated(l, p.getUUID());
        }
    }

    static boolean finishBossEncounter(ServerLevel l, Entity dead) {
        var data = get(l);
        if (!data.isBossActive() || !data.root.hasUUID("bossUuid")
            || !data.root.getUUID("bossUuid").equals(dead.getUUID())) return false;
        data.clearActiveBoss();
        data.root.remove("bossPending");
        data.root.putInt("ritual", 0);
        data.root.putInt("bossKills", data.bossKills() + 1);
        clearBossBar(l);
        return true;
    }

    private static void updateBossBar(ServerLevel l, Mob boss) {
        float frac = Mth.clamp(boss.getHealth() / Math.max(1f, boss.getMaxHealth()), 0f, 1f);
        String phaseText = frac > 0.65f ? "阶段一 · 渊海初现" : frac > 0.30f ? "阶段二 · 祭司呼潮" : "阶段三 · 终末狂潮";
        var title = Component.literal("★ 深渊潮主 · 渊海古神化身 [" + phaseText + " · "
            + Math.round(boss.getHealth()) + "/" + Math.round(boss.getMaxHealth()) + "]");
        var bar = BOSS_BARS.computeIfAbsent(l, k -> new ServerBossEvent(
            title, BossEvent.BossBarColor.PURPLE, BossEvent.BossBarOverlay.NOTCHED_10));
        bar.setName(title);
        bar.setProgress(frac);
        bar.setColor(frac <= 0.30f ? BossEvent.BossBarColor.RED : BossEvent.BossBarColor.PURPLE);
        var near = new HashSet<ServerPlayer>();
        for (ServerPlayer p : l.players()) {
            if (p instanceof FakePlayer || p.connection == null || !p.isAlive() || p.isSpectator()) continue;
            if (p.distanceToSqr(boss) <= 180 * 180) {
                near.add(p);
                if (!bar.getPlayers().contains(p)) bar.addPlayer(p);
            }
        }
        for (var old : new ArrayList<>(bar.getPlayers())) if (!near.contains(old)) bar.removePlayer(old);
    }

    private static void clearBossBar(ServerLevel l) {
        var bar = BOSS_BARS.remove(l);
        if (bar != null) bar.removeAllPlayers();
    }

    private static void notifyNearby(ServerLevel l, Vec3 pos, double r, String msg) {
        var c = Component.literal(msg);
        for (var p : l.players()) if (p.isAlive() && p.position().distanceToSqr(pos) <= r * r) p.sendSystemMessage(c);
    }

    static void open(ServerPlayer p) {
        var l = p.serverLevel();
        var data = get(l);
        var h = Campaign.get(l).hero(p.getUUID());
        long now = l.getGameTime();
        var v = new Bulletin("🦑 暗线势力 · 渊潮教团动向",
            "召唤仪式进度 " + data.ritual() + "% · 活跃密坛 " + data.activeSanctumCount(now) + "/5 · 已讨伐潮主 " + data.bossKills() + " 次");
        Campaign.attachHub(v, p, 4);
        v.addRow("仪式警戒值 · " + data.ritual() + "%",
            data.isBossActive() ? "深渊潮主已降临" : "满100%降临",
            "", data.ritual() >= 70 ? 0xffff5e6c : 0xffb276eb, data.ritual(), data.isBossActive() ? "降临中" : "暗潮", false);
        for (var s : sanctums(l.getSeed())) {
            boolean pure = data.isPurified(s.id(), now);
            v.addRow((s.grand() ? "★ " : "◈ ") + s.name(),
                compass(p.getX(), p.getZ(), s.x(), s.z()),
                "", pure ? 0xff7ae3a0 : 0xffd066ff, -1, pure ? "净化" : "活跃", true);
        }
        if (canSummon(p)) {
            v.addRow("⚔ 主动召唤「深渊潮主」", "开阔深水区开战",
                "cult summon", 0xffff6f7a, -1, "Boss", false);
        }
        v.addRow("📖 返回任务", "", "quest open", 0xffedc579, -1, "任务", true);
        v.addRow("🗺 打开海图 · G", "", "chart", 0xff6fd1c4, -1, "海图", true);
        v.open(p);
    }

    static int route(ServerPlayer p, String[] a) {
        String verb = a.length > 1 ? a[1] : "open";
        return switch (verb) {
            case "open", "locate" -> { open(p); yield 1; }
            case "summon" -> summonBoss(p) != null ? 1 : 0;
            default -> 0;
        };
    }
}
