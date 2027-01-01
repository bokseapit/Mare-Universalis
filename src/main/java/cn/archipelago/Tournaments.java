package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.*;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import cn.archipelago.IslandLayout.HarborStyle;
import cn.archipelago.WorldChart.Site;

/**
 * Dual-mode City Arena system (2.9.0):
 *  1) Unrestricted 6-Fighter Random Brawl (always open, free, draws from numerical-world combat NPCs
 *     present in the city today, 6-way independent FFA, no gear/skill/relic restrictions, silver-only win prize,
 *     zero loss penalty).
 *  2) Scheduled Periodic City Tournament (Bannerlord-style fixed schedule every PERIOD_DAYS per port;
 *     off-days report exact countdown; on tournament days players may either Compete personally [no betting]
 *     or Spectate & Bet before each bout — watching live NPC arena battles or skipping via numerical-world
 *     strength + luck simulation).
 */
final class Tournaments extends SavedData {
    private static final String SAVE_NAME = "archipelago_tournaments";
    private static final Factory<Tournaments> FACTORY = new Factory<>(Tournaments::new, (t, r) -> new Tournaments(t));
    static final int PERIOD_DAYS = 4;
    static final int ENTRY_FEE = 50;
    static final int TOTAL_ROUNDS = 4;
    static final int BRAWL_FIGHTERS = 6;
    static final int MAX_STAKE_PER_BOUT = 1000;
    private static final int ARENA_RADIUS = 44;
    private static final int ROUND_PREPARATION_TICKS = 3 * 20;
    private static final long ROUND_TIMEOUT_TICKS = 20L * 115;
    private static final String HERALD_PREFIX = "tourney_npc:";
    private static final String FIGHTER_PREFIX = "tourney:";
    static final String ARENA_LOAN_TAG = "arch_arena_loan";

    private static ItemStack markArenaLoan(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return stack;
        net.minecraft.world.item.component.CustomData.update(DataComponents.CUSTOM_DATA, stack,
            tag -> tag.putBoolean(ARENA_LOAN_TAG, true));
        return stack;
    }

    static boolean isArenaLoan(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        var cd = stack.get(DataComponents.CUSTOM_DATA);
        if (cd != null && cd.copyTag().getBoolean(ARENA_LOAN_TAG)) return true;
        return stack.getHoverName().getString().contains("[比武配发]");
    }

    static void onItemToss(net.neoforged.neoforge.event.entity.item.ItemTossEvent e) {
        var stack = e.getEntity().getItem();
        if (!isArenaLoan(stack)) return;
        e.setCanceled(true);
        e.getEntity().discard();
        if (e.getPlayer() instanceof ServerPlayer sp && inActiveMatch(sp.serverLevel(), sp.getUUID())) {
            sp.getInventory().add(stack.copy());
            Campaign.msg(sp, "⚖ 比武配发器械禁止丢弃或带出擂台！");
        }
    }

    enum ArenaTheme {
        LAND_PIT("陆地沙地角斗场", "石砌沙坑围栏与四隅火盆，宏阔开敞的传统角斗场"),
        MARINE_RUINS("海洋遗迹水上擂台", "潮汐海晶石古遗迹与珊瑚水道环绕的阔大海上祭坛"),
        MOORED_HULK("固定比武趸船", "泊于港湾栈桥旁的大型常设武装比武舰甲板");

        final String label, desc;
        ArenaTheme(String label, String desc) { this.label = label; this.desc = desc; }
    }

    enum Rule {
        DUEL_1V1("1v1 兵器单挑", "单人决胜 · 每轮随机配发冷兵器（剑盾/长戟/战锤/细剑）", 0, 1, false, "rotating_melee"),
        TAG_2V2("2v2 搭档双打", "双人协同 · 配属 1 名 NPC 搭档对抗 2 名劲敌", 1, 2, false, "sword_shield"),
        SQUAD_3V3("3v3 战队团战", "小队混编 · 率领 2 名 NPC 队友迎战 3 人精锐战队", 2, 3, false, "rotating_melee"),
        FFA_4("4人混战大逃杀", "各自为战 · 场内 4 名选手彼此互殴，最后站立者晋级", 0, 3, true, "random"),
        GAUNTLET("车轮死斗", "连续迎敌 · 4 轮单挑，每轮开战前回满生命", 0, 1, false, "heavy"),
        MARKSMAN("远程对射赛", "弓铳对决 · 统一配发重型长弓/燧发手铳与弹药", 0, 1, false, "ranged_mix"),
        BOARDING_SKIRMISH("甲板接舷混战", "2v2 短兵 · 配发海军短弯刀与燧发手铳，贴身搏杀", 1, 2, false, "boarding"),
        MYSTIC_OPEN("秘仪开放赛", "2v2 非凡云集 · 搭档非凡者，全途径灵能与秘器激战", 1, 2, false, "fencing");

        final String label, desc, gearProfile;
        final int allies, foes;
        final boolean freeForAll;

        Rule(String label, String desc, int allies, int foes, boolean freeForAll, String gearProfile) {
            this.label = label;
            this.desc = desc;
            this.allies = allies;
            this.foes = foes;
            this.freeForAll = freeForAll;
            this.gearProfile = gearProfile;
        }
    }

    /** Numerical-world combatant present in a city on the current day. */
    record CityFighter(String name, HarborStyle style, Folk.Job job, int tier, int branch,
                       boolean mystic, int pathIdx, int mysticTier, int combatPower, String roleTag) {
        String shortSummary() {
            String mTag = mystic ? "·" + Arcana.PATHS[Math.clamp(pathIdx, 0, Arcana.PATHS.length - 1)].name() + mysticTier + "阶" : "";
            return name + "[" + roleTag + mTag + "]";
        }
    }

    private static final class ActiveMatch {
        final UUID playerId;
        final java.lang.ref.WeakReference<ServerPlayer> playerRef;
        final Site site;
        final long cycle;
        final boolean brawl;
        final Rule rule;
        final ArenaTheme theme;
        final BlockPos arenaCenter;
        final BlockPos returnPos;
        final int mainSlot;
        final ItemStack savedMain;
        final ItemStack savedOff;
        final List<ItemStack> grantedAmmo = new ArrayList<>();
        final Map<Item, Integer> preMatchAmmo = new HashMap<>();
        final List<String> foeKeys = new ArrayList<>();
        final List<String> allyKeys = new ArrayList<>();
        final List<String> defeatedNames = new ArrayList<>();
        int round = 1;
        long roundStartTick;
        RoundPreparation preparation;
        int playerScore;
        int brawlPrizeSilver;

        ActiveMatch(ServerPlayer player, Site site, long cycle, boolean brawl, Rule rule, ArenaTheme theme,
                    BlockPos arenaCenter, BlockPos returnPos, int mainSlot, ItemStack savedMain, ItemStack savedOff, long now) {
            this.playerId = player.getUUID();
            this.playerRef = new java.lang.ref.WeakReference<>(player);
            this.site = site;
            this.cycle = cycle;
            this.brawl = brawl;
            this.rule = rule;
            this.theme = theme;
            this.arenaCenter = arenaCenter;
            this.returnPos = returnPos;
            this.mainSlot = mainSlot;
            this.savedMain = savedMain;
            this.savedOff = savedOff;
            this.roundStartTick = now;
        }
    }

    static final class BetSide {
        final String label;
        final List<CityFighter> members;
        final int power;
        double odds;

        BetSide(String label, List<CityFighter> members) {
            this.label = label;
            this.members = List.copyOf(members);
            int sum = 0;
            for (var m : members) sum += m.combatPower();
            this.power = Math.max(25, sum);
        }

        String rosterLine() {
            var sb = new StringBuilder();
            for (int i = 0; i < members.size(); i++) {
                if (i > 0) sb.append("、");
                sb.append(members.get(i).shortSummary());
            }
            return sb.toString();
        }
    }

    private static final class BetBout {
        final int boutNumber; // 1..4
        final String stageLabel;
        final List<BetSide> sides;

        BetBout(int boutNumber, String stageLabel, List<BetSide> sides) {
            this.boutNumber = boutNumber;
            this.stageLabel = stageLabel;
            this.sides = sides;
            recomputeOdds();
        }

        void recomputeOdds() {
            double totalWeight = 0.0;
            double[] weights = new double[sides.size()];
            for (int i = 0; i < sides.size(); i++) {
                weights[i] = Math.pow(Math.max(20.0, sides.get(i).power), 1.35);
                totalWeight += weights[i];
            }
            for (int i = 0; i < sides.size(); i++) {
                double prob = weights[i] / Math.max(1.0, totalWeight);
                double raw = Math.clamp(0.95 / Math.max(0.12, prob), 1.25, 5.50);
                sides.get(i).odds = Math.round(raw * 10.0) / 10.0;
            }
        }
    }

    private static final class BetSession {
        final UUID playerId;
        final java.lang.ref.WeakReference<ServerPlayer> playerRef;
        final Site site;
        final long cycle;
        final Rule rule;
        final ArenaTheme theme;
        final BlockPos arenaCenter;
        final BlockPos returnPos;
        final List<CityFighter> pool;
        final List<BetSide> bracketPool = new ArrayList<>();
        final List<BetSide> winners = new ArrayList<>();
        final List<String> history = new ArrayList<>();
        int boutIndex = 0; // 0..3 -> 4 bouts
        BetBout currentBout;
        int pickedSide = -1;
        int stakeSilver = 0;
        boolean watching = false;
        long watchStartTick = 0L;
        RoundPreparation preparation;
        final Map<Integer, List<String>> liveSideKeys = new LinkedHashMap<>();
        int totalNetProfit = 0;

        BetSession(ServerPlayer player, Site site, long cycle, Rule rule, ArenaTheme theme,
                   BlockPos arenaCenter, BlockPos returnPos, List<CityFighter> pool) {
            this.playerId = player.getUUID();
            this.playerRef = new java.lang.ref.WeakReference<>(player);
            this.site = site;
            this.cycle = cycle;
            this.rule = rule;
            this.theme = theme;
            this.arenaCenter = arenaCenter;
            this.returnPos = returnPos;
            this.pool = pool;
        }
    }

    private static final class RoundPreparation {
        private final long startTick;
        private final List<Folk> fighters = new ArrayList<>();
        private int displayedSeconds;

        RoundPreparation(ServerLevel level, ServerPlayer player) {
            startTick = level.getGameTime() + ROUND_PREPARATION_TICKS;
            showCountdown(player, ROUND_PREPARATION_TICKS / 20);
        }

        boolean stage(ServerLevel level, Folk fighter) {
            fighter.setNoAi(true);
            if (!level.addFreshEntity(fighter)) return false;
            fighters.add(fighter);
            return true;
        }

        boolean update(ServerLevel level, ServerPlayer player, BlockPos center, String startMessage, boolean playerFights) {
            long remaining = startTick - level.getGameTime();
            if (remaining > 0) {
                int seconds = (int) ((remaining + 19) / 20);
                if (seconds != displayedSeconds) showCountdown(player, seconds);
                return false;
            }

            if (playerFights) restoreRoundHealth(player);
            for (var fighter : fighters) {
                if (!fighter.isAlive() || fighter.isRemoved()) continue;
                restoreRoundHealth(fighter);
                fighter.setNoAi(false);
            }
            player.displayClientMessage(Component.literal(startMessage), true);
            level.playSound(null, center, SoundEvents.RAID_HORN.value(), SoundSource.PLAYERS, 0.9f, 1.15f);
            return true;
        }

        private void showCountdown(ServerPlayer player, int seconds) {
            displayedSeconds = seconds;
            player.displayClientMessage(Component.literal("比武准备 · " + seconds + " 秒"), true);
        }
    }

    private static void restoreRoundHealth(LivingEntity fighter) {
        fighter.clearFire();
        fighter.removeEffect(net.minecraft.world.effect.MobEffects.POISON);
        fighter.removeEffect(net.minecraft.world.effect.MobEffects.WITHER);
        fighter.setHealth(fighter.getMaxHealth());
    }

    final CompoundTag root;
    private final Map<UUID, ActiveMatch> matches = new HashMap<>();
    private final Map<UUID, BetSession> betSessions = new HashMap<>();

    Tournaments() { this(new CompoundTag()); }
    Tournaments(CompoundTag t) { root = t; }

    static Tournaments get(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(FACTORY, SAVE_NAME);
    }

    @Override
    public CompoundTag save(CompoundTag out, HolderLookup.Provider p) {
        return root.copy();
    }

    static ArenaTheme arenaTheme(Site site) {
        if (site == null) return ArenaTheme.LAND_PIT;
        return switch (site.style()) {
            case LAGOON, ASTRAL, SAKURA -> ArenaTheme.MARINE_RUINS;
            case CORSAIR, NEUTRAL -> ArenaTheme.MOORED_HULK;
            default -> ArenaTheme.LAND_PIT;
        };
    }

    static boolean isHerald(Folk f) {
        return f != null && f.key.startsWith(HERALD_PREFIX);
    }

    static boolean isArenaFighter(Folk f) {
        return f != null && f.key.startsWith(FIGHTER_PREFIX);
    }

    static boolean inActiveMatch(ServerLevel l, UUID playerId) {
        return get(l).matches.containsKey(playerId);
    }

    static boolean inRandomBrawl(ServerLevel l, UUID playerId) {
        var m = get(l).matches.get(playerId);
        return m != null && m.brawl;
    }

    static boolean inBetSession(ServerLevel l, UUID playerId) {
        return get(l).betSessions.containsKey(playerId);
    }

    static boolean isWatchingBet(ServerLevel l, UUID playerId) {
        var s = get(l).betSessions.get(playerId);
        return s != null && s.watching;
    }

    /** Exact team/FFA/Brawl/Watched-Bet hostility rules for arena fighters. */
    static boolean isArenaHostile(Folk a, LivingEntity b) {
        if (!isArenaFighter(a) || b == a || !b.isAlive() || b.isSpectator()) return false;
        String[] pa = a.key.split(":");
        if (pa.length < 5) return false;
        String sideA = pa[1]; // "foe" | "ally" | "ffa" | "brawl" | "bet"
        String pidA = pa[2];

        if (b instanceof ServerPlayer sp) {
            if (sideA.equals("bet") || sideA.equals("ally")) return false;
            return sp.getUUID().toString().equals(pidA);
        }
        if (b instanceof Folk fb && isArenaFighter(fb)) {
            String[] pb = fb.key.split(":");
            if (pb.length < 5 || !pidA.equals(pb[2])) return false;
            String sideB = pb[1];
            if (sideA.equals("brawl")) return sideB.equals("brawl");
            if (sideA.equals("ffa")) return sideB.equals("ffa");
            if (sideA.equals("ally")) return sideB.equals("foe");
            if (sideA.equals("foe")) return sideB.equals("ally");
            if (sideA.equals("bet") && sideB.equals("bet") && pa.length >= 6 && pb.length >= 6) {
                return pa[3].equals(pb[3]) && !pa[4].equals(pb[4]);
            }
        }
        return false;
    }

    static long currentCycle(ServerLevel l, Site site) {
        long day = Math.max(0L, Exchange.tradingDay(l));
        int offset = Math.floorMod(site.key().hashCode(), PERIOD_DAYS);
        return (day + offset) / PERIOD_DAYS;
    }

    /** 2.9.0 Bannerlord-style fixed schedule: returns 0 if today IS a formal tournament day, else 1..PERIOD_DAYS-1 days left. */
    static int daysUntilNextTournament(ServerLevel l, Site site) {
        if (site == null || site.resource()) return PERIOD_DAYS;
        long day = Math.max(0L, Exchange.tradingDay(l));
        int offset = Math.floorMod(site.key().hashCode(), PERIOD_DAYS);
        int mod = Math.floorMod((int) (day + offset), PERIOD_DAYS);
        return mod == 0 ? 0 : (PERIOD_DAYS - mod);
    }

    static boolean isTournamentDay(ServerLevel l, Site site) {
        return site != null && !site.resource() && daysUntilNextTournament(l, site) == 0;
    }

    static Rule ruleFor(long seed, Site site, long cycle) {
        int idx = Math.floorMod((int) SeaTerrain.mix(seed ^ cycle * 131L, site.x(), site.z()), Rule.values().length);
        return Rule.values()[idx];
    }

    /** Matches the enlarged physical arenas built by Waterfront.buildArena(HarborPlan). */
    static BlockPos arenaCenter(ServerLevel l, Site site) {
        ArenaTheme theme = arenaTheme(site);
        int[] spec = Waterfront.arenaLocalPos(site);
        int lx = spec[0], lz = spec[1];
        int ly = (!site.capital() && theme == ArenaTheme.LAND_PIT) ? IslandLayout.PLAZA_Y + 6 : IslandLayout.PLAZA_Y + 2;
        BlockPos raw = new BlockPos(site.x() + site.rotateX(lx, lz), ly, site.z() + site.rotateZ(lx, lz));
        if (l.hasChunkAt(raw)) {
            BlockPos safe = Settlements.nearby(l, raw, 6);
            if (safe != null) return safe;
        }
        int px = site.capital() ? CapitalMap.of(site.style()).coreX : 0;
        int pz = site.capital() ? CapitalMap.of(site.style()).coreZ + 2 : 3;
        BlockPos fallback = new BlockPos(site.x() + site.rotateX(px, pz), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(px, pz));
        BlockPos safeFb = Settlements.nearby(l, fallback, 5);
        return safeFb != null ? safeFb : fallback;
    }

    /** Safe elevated viewing perch overlooking the enlarged arena during live watched bets. */
    private static BlockPos spectatorPerch(ServerLevel l, Site site, BlockPos center) {
        ArenaTheme theme = arenaTheme(site);
        int dz = site.capital() ? (theme == ArenaTheme.LAND_PIT ? 18 : -16) : (theme == ArenaTheme.LAND_PIT ? 13 : -12);
        int dy = theme == ArenaTheme.MOORED_HULK ? 4 : 3;
        BlockPos raw = center.offset(0, dy, dz);
        BlockPos safe = Settlements.nearby(l, raw, 5);
        return safe != null ? safe : center.offset(0, 2, Math.clamp(dz, -12, 12));
    }

    /**
     * Collects today's real numerical-world combat-capable NPCs present at `site` (court officials & leaders,
     * stationed/docked faction mystics, wandering mystics, live armed city guards/pirates/sailors, plus
     * day-consistent motley local fighters to ensure rich 鱼龙混杂 variety).
     */
    static List<CityFighter> gatherCityCombatants(ServerLevel l, Site site, Random rng, int minNeeded) {
        var pool = new ArrayList<CityFighter>();
        var seenNames = new HashSet<String>();
        var polity = Polity.get(l);
        var chart = WorldChart.of(l.getSeed());
        var realms = Realms.get(l);
        var owner = realms.owner(chart, site);
        HarborStyle localStyle = owner != null ? owner.flag() : site.style();

        // 1. Polity rulers & cabinet officers physically stationed at court in this city today
        for (var o : polity.stationedAt(site)) {
            if (o.name == null || o.name.isEmpty() || !seenNames.add(o.name)) continue;
            int mTier = Math.max(1, o.mysticTier);
            int power = 72 + mTier * 22 + o.command * 2;
            pool.add(new CityFighter(o.name, o.nation, Folk.Job.OFFICER, 5, 0,
                true, Math.clamp(o.mysticPath, 0, Arcana.PATHS.length - 1), mTier, power, o.title));
        }

        // 2. Polity faction mystics stationed at this city or embarked on fleets anchored here
        for (var m : polity.mysticsAtSite(site)) {
            if (m.name == null || m.name.isEmpty() || !seenNames.add(m.name)) continue;
            int power = 56 + m.mysticTier * 20 + m.martial * 2 + m.rank.level * 5;
            pool.add(new CityFighter(m.name, m.nation, Folk.Job.GUARD, Math.clamp(3 + m.rank.level / 2, 3, 6),
                Math.floorMod(m.id.hashCode(), 3), true, Math.clamp(m.path, 0, Arcana.PATHS.length - 1),
                m.mysticTier, power, m.rank.label));
        }

        // 3. Wandering Mystics currently visiting this city today (not injured / not dead)
        for (var wm : WanderingMystics.atSite(l, site)) {
            String wid = wm.getString("id");
            if (WanderingMystics.isPermanentlyDead(l, wid) || WanderingMystics.isInjured(l, wid)) continue;
            String name = wm.getString("name");
            if (name.isEmpty() || !seenNames.add(name)) continue;
            HarborStyle st = HarborStyle.values()[Math.clamp(wm.getInt("style"), 0, HarborStyle.values().length - 1)];
            if (st == HarborStyle.WILD) st = HarborStyle.NEUTRAL;
            int mTier = Math.max(1, wm.getInt("mysticTier"));
            int martial = Math.max(1, wm.getInt("st_martial"));
            int power = 54 + mTier * 22 + martial * 2;
            pool.add(new CityFighter(name, st, Folk.Job.GUARD, 3 + mTier, Math.clamp(wm.getInt("branch"), 0, 2),
                true, Math.clamp(wm.getInt("path"), 0, Arcana.PATHS.length - 1), mTier, power, "游历非凡者"));
        }

        // 4. Live armed NPCs currently in the physical city (guards, patrol soldiers, pirates, dock armed hands)
        for (var f : Folk.ALL_LIVE) {
            if (f.level() != l || !f.isAddedToLevel() || !f.isAlive() || f.isRemoved()) continue;
            if (f.site == null || !site.key().equals(f.site.key())) continue;
            if (!f.job.armed() || f.captain != null || isArenaFighter(f) || isHerald(f)) continue;
            String name = f.person == null || f.person.isEmpty() ? Folk.identity(f.style, f.getUUID().getLeastSignificantBits()) : f.person;
            if (!seenNames.add(name)) continue;
            int power = 32 + f.tier * 9 + (f.mystic ? 24 + f.mysticTier * 15 : 0);
            String role = f.customTitle != null && !f.customTitle.isEmpty() ? f.customTitle : f.job.title;
            pool.add(new CityFighter(name, f.style == HarborStyle.WILD ? localStyle : f.style, f.job,
                Math.clamp(f.tier, 1, 6), Math.clamp(f.branch, 0, 2), f.mystic,
                Math.clamp(f.mysticPath, 0, Arcana.PATHS.length - 1), f.mysticTier, power, role));
        }

        // 5. Motley day-consistent local fighters (drifters, mercenaries, off-duty sailors, privateers, low-tier mystics)
        long day = Math.max(0L, Exchange.tradingDay(l));
        var localRng = new Random(SeaTerrain.mix(l.getSeed() ^ (day * 4099L + 31L), site.x(), site.z()));
        String[] motleyRoles = {"城防卫兵", "水师老兵", "港湾佣兵", "外乡浪人", "私掠水手", "船帮护院", "江湖拳师", "火枪好手"};
        int targetSize = Math.max(minNeeded, pool.size() + 5);
        for (int i = 0; pool.size() < targetSize && i < 36; i++) {
            HarborStyle st = localRng.nextInt(3) == 0 ? HarborStyle.values()[localRng.nextInt(10)] : localStyle;
            if (st == HarborStyle.WILD) st = HarborStyle.NEUTRAL;
            long id = localRng.nextLong() & Long.MAX_VALUE;
            String name = Folk.identity(st, id);
            if (!seenNames.add(name)) continue;
            int tier = 1 + localRng.nextInt(5);
            int branch = localRng.nextInt(3);
            boolean mystic = localRng.nextInt(5) == 0;
            int mTier = mystic ? (localRng.nextInt(4) == 0 ? 2 : 1) : 0;
            int pathIdx = Arcana.orthodoxPathFor(st, id);
            Folk.Job job = st == HarborStyle.CORSAIR ? Folk.Job.BANDIT : (tier >= 4 ? Folk.Job.OFFICER : Folk.Job.GUARD);
            int power = 28 + tier * 9 + (mystic ? 22 + mTier * 14 : 0);
            String role = mystic ? "散修非凡者" : motleyRoles[localRng.nextInt(motleyRoles.length)];
            pool.add(new CityFighter(name, st, job, tier, branch, mystic, pathIdx, mTier, power, role));
        }

        Collections.shuffle(pool, rng);
        return pool;
    }

    private CompoundTag siteBoard(Site site) {
        var boards = root.getCompound("boards");
        if (!root.contains("boards")) root.put("boards", boards);
        var b = boards.getCompound(site.key());
        if (!boards.contains(site.key())) boards.put(site.key(), b);
        return b;
    }

    CompoundTag ensureBoard(ServerLevel l, Site site) {
        var b = siteBoard(site);
        long cur = currentCycle(l, site);
        if (!b.contains("lastResolvedCycle")) {
            resolveBackgroundInternal(l, site, Math.max(0L, cur - 1), null, -1, 0);
        } else {
            long last = b.getLong("lastResolvedCycle");
            if (cur - 1 > last) {
                resolveBackgroundInternal(l, site, cur - 1, null, -1, 0);
            }
        }
        return b;
    }

    static CompoundTag resolveBackgroundNow(ServerLevel l, Site site, long cycle) {
        return get(l).resolveBackgroundInternal(l, site, cycle, null, -1, 0);
    }

    private record Contestant(String name, HarborStyle style, boolean mystic, int pathIdx, int mysticTier,
                              int tier, int score, boolean isPlayer, UUID playerId) {}

    private CompoundTag resolveBackgroundInternal(ServerLevel l, Site site, long cycle,
                                                  ServerPlayer joinedPlayer, int playerRankOverride, int playerScore) {
        Rule rule = ruleFor(l.getSeed(), site, cycle);
        var rng = new Random(SeaTerrain.mix(l.getSeed() ^ (cycle * 7919L + 17L), site.x(), site.z()));
        var realms = Realms.get(l);
        var chart = WorldChart.of(l.getSeed());
        var owner = realms.owner(chart, site);
        HarborStyle localStyle = owner != null ? owner.flag() : site.style();

        var cityPool = gatherCityCombatants(l, site, rng, 16);
        int npcCount = joinedPlayer != null ? 15 : 16;
        var field = new ArrayList<Contestant>(16);
        for (int i = 0; i < Math.min(npcCount, cityPool.size()); i++) {
            var cf = cityPool.get(i);
            int luck = rng.nextInt(48);
            int score = cf.combatPower() + (cf.style() == localStyle ? 4 : 0) + luck;
            field.add(new Contestant(cf.name(), cf.style(), cf.mystic(), cf.pathIdx(), cf.mysticTier(), cf.tier(), score, false, null));
        }

        field.sort(Comparator.comparingInt(Contestant::score).reversed());

        if (joinedPlayer != null && playerRankOverride >= 1 && playerRankOverride <= 10) {
            var sworn = realms.faction(joinedPlayer.getUUID());
            HarborStyle pStyle = sworn != null ? sworn : HarborStyle.NEUTRAL;
            int pPath = Arcana.activePath(l, joinedPlayer.getUUID());
            boolean pMystic = Arcana.tier(l, joinedPlayer.getUUID(), pPath) > 0;
            int idx = Math.clamp(playerRankOverride - 1, 0, Math.min(9, field.size()));
            int refScore = idx == 0
                ? (field.isEmpty() ? 160 : field.getFirst().score + 12)
                : Math.max(playerScore, field.get(Math.min(idx, field.size() - 1)).score + 1);
            field.add(idx, new Contestant(joinedPlayer.getScoreboardName(), pStyle, pMystic,
                pPath, pMystic ? Arcana.tier(l, joinedPlayer.getUUID(), pPath) : 0, 5, refScore, true, joinedPlayer.getUUID()));
        }

        var top10 = new ListTag();
        int limit = Math.min(10, field.size());
        for (int i = 0; i < limit; i++) {
            var c = field.get(i);
            int rank = i + 1;
            var row = new CompoundTag();
            row.putInt("rank", rank);
            row.putString("name", c.name);
            row.putInt("style", c.style.ordinal());
            row.putBoolean("mystic", c.mystic);
            row.putInt("path", c.pathIdx);
            row.putInt("mysticTier", c.mysticTier);
            row.putInt("tier", c.tier);
            row.putInt("score", c.score);
            row.putInt("prize", prizeSilver(rank));
            row.putBoolean("isPlayer", c.isPlayer);
            top10.add(row);
        }

        var board = siteBoard(site);
        board.putLong("lastResolvedCycle", cycle);
        board.putString("rule", rule.name());
        board.putString("ruleLabel", rule.label);
        board.put("top10", top10);
        board.putBoolean("mysticRecruited", false);
        setDirty();

        if (!top10.isEmpty()) {
            var champ = top10.getCompound(0);
            String tag = champ.getBoolean("mystic") ? "非凡者" : "武士";
            Exchange.get(l).pushNews(l, "比武",
                site.name() + "（" + arenaTheme(site).label + "）第" + (cycle + 1) + "届「" + rule.label + "」落幕，"
                    + tag + "「" + champ.getString("name") + "」折桂（积分 " + champ.getInt("score") + "）",
                -1, 0.0, -1, 0.0, false, joinedPlayer != null ? joinedPlayer.getUUID() : null);
        }
        return board;
    }

    static int prizeSilver(int rank) {
        return switch (rank) {
            case 1 -> 450;
            case 2 -> 280;
            case 3 -> 190;
            case 4, 5, 6 -> 110;
            case 7, 8, 9, 10 -> 65;
            default -> 0;
        };
    }

    private static Arsenal.Quality prizeWeaponQuality(int rank, RandomSource rng) {
        return switch (rank) {
            case 1 -> rng.nextInt(3) == 0 ? Arsenal.Quality.LEGENDARY : Arsenal.Quality.MASTERWORK;
            case 2 -> rng.nextInt(2) == 0 ? Arsenal.Quality.MASTERWORK : Arsenal.Quality.EXQUISITE;
            case 3 -> Arsenal.Quality.EXQUISITE;
            case 4, 5, 6 -> rng.nextInt(2) == 0 ? Arsenal.Quality.EXQUISITE : Arsenal.Quality.FINE;
            default -> Arsenal.Quality.FINE;
        };
    }

    private static int prizeWeaponTier(int rank) {
        return rank <= 3 ? 3 : 2;
    }

    static void populateDockMaster(ServerLevel l, ServerPlayer u, Site site,
                                   Map<String, Folk> live, Set<String> active, Campaign data) {
        if (site == null || site.resource() || site.frontier()) return;
        String key = HERALD_PREFIX + site.key();
        int lx = -6, lz = 18;
        var anchor = new BlockPos(site.x() + site.rotateX(lx, lz), IslandLayout.PLAZA_Y + 1, site.z() + site.rotateZ(lx, lz));
        if (anchor.distSqr(u.blockPosition()) > 104 * 104 || active.contains(key)) return;
        if (live.containsKey(key)) {
            active.add(key);
            return;
        }
        if (l.getGameTime() % 40 != 0 || data.cooling(key, l.getGameTime())) return;
        var pos = Settlements.nearby(l, anchor, 5);
        if (pos == null) return;
        long id = SeaTerrain.mix(l.getSeed() ^ 9187L, site.x(), site.z());
        var f = new Folk(Folk.TYPE.get(), l);
        f.site = site;
        f.key = key;
        f.home = pos;
        f.customTitle = "竞技场司仪";
        f.dress(Folk.Job.OFFICER, site.style(), Folk.identity(site.style(), id), 4, 0, id);
        f.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 90 * site.turn(), 0);
        if (l.addFreshEntity(f)) {
            live.put(key, f);
            active.add(key);
        }
    }

    private static String findOtherOpenPortHint(ServerLevel l, Site exclude) {
        var chart = WorldChart.of(l.getSeed());
        for (var s : chart.capitals) {
            if (!s.key().equals(exclude.key()) && isTournamentDay(l, s)) return s.name();
        }
        for (var s : chart.towns) {
            if (!s.key().equals(exclude.key()) && isTournamentDay(l, s)) return s.name();
        }
        return "";
    }

    static void openBoard(ServerPlayer p, Site site) {
        if (site == null || site.resource()) {
            Campaign.msg(p, "仅城邦港口设有比武竞技场。");
            return;
        }
        var l = p.serverLevel();
        var data = get(l);
        var activeBet = data.betSessions.get(p.getUUID());
        if (activeBet != null) {
            openBetPanel(p, activeBet);
            return;
        }
        var board = data.ensureBoard(l, site);
        long cur = currentCycle(l, site);
        Rule curRule = ruleFor(l.getSeed(), site, cur);
        ArenaTheme theme = arenaTheme(site);
        var active = data.matches.get(p.getUUID());
        boolean openToday = isTournamentDay(l, site);
        int waitDays = daysUntilNextTournament(l, site);

        String joinKey = "playerJoinedCycle_" + p.getUUID();
        String betDoneKey = "playerBetCycle_" + p.getUUID();
        boolean joinedThisCycle = board.contains(joinKey) && board.getLong(joinKey) == cur;
        boolean betDoneThisCycle = board.contains(betDoneKey) && board.getLong(betDoneKey) == cur;

        String headerSub = openToday
            ? "擂台「" + theme.label + "」 · ★今日正式开赛：第 " + (cur + 1) + " 届「" + curRule.label + "」"
            : "擂台「" + theme.label + "」 · 下次正式比武在 " + waitDays + " 天后";
        var view = new Bulletin("🏆 竞技场 · " + site.name(), headerSub);

        if (active != null) {
            if (active.brawl) {
                view.addRow("⚔ 六人随机乱战激战中",
                    "剩余对手 " + countAlive(l, active.foeKeys) + " 人 · 无任何装备/法宝限制 · 输了无惩罚",
                    "", 0xffff9e5e, -1, "乱战中", false);
                view.addRow("退出随机乱战", "立即离场（无任何惩罚）", "tourney forfeit", 0xff72b7e8, -1, "离场", false);
            } else {
                view.addRow("⚔ 正式比武第 " + active.round + "/" + TOTAL_ROUNDS + " 轮 · " + active.rule.label,
                    "对手尚在「" + active.theme.label + "」中（亲自参赛期间不可下注）", "", 0xfff5ca7b, -1, "参赛中", false);
                view.addRow("弃权退赛", "立即结束本次比武并归还自备武器", "tourney forfeit", 0xffff6f7a, -1, "弃权", false);
            }
        } else {
            // === Mode 1: Unrestricted 6-Fighter Random Brawl (always available) ===
            view.addRow("⚔ 模式一 · 六人随机乱战（随时开放 · 免费）",
                "本城今日可战 NPC 鱼龙混杂共 6 人各自为战 · 不限武器/法宝/技能 · 活到最后赢银币，败无惩罚",
                "tourney brawl " + site.key(), 0xffff9e5e, -1, "立即开打", false);

            // === Mode 2: Scheduled Formal Tournament (Compete OR Bet/Spectate) ===
            if (!openToday) {
                String other = findOtherOpenPortHint(l, site);
                String hint = "下次本港正式比武在 " + waitDays + " 天后（赛制预告：" + curRule.label + "）"
                    + (other.isEmpty() ? "" : " · 今日「" + other + "」正召开比武大会");
                view.addRow("⏳ 模式二 · 正式比武大会（" + waitDays + " 天后开赛）", hint, "", 0xff7c98a8, -1, waitDays + "天后", false);
            } else if (joinedThisCycle) {
                view.addRow("✔ 本届正式比武已参赛完结",
                    "下届将于 " + PERIOD_DAYS + " 天后开赛（亲自参赛本届不可再下注）", "", 0xff7ae3a0, 100, "已完赛", false);
            } else if (betDoneThisCycle) {
                view.addRow("✔ 本届正式比武赌斗已结束",
                    "下届正式比武将于 " + PERIOD_DAYS + " 天后开赛，期间可随时打六人乱战", "", 0xff7ae3a0, 100, "已结算", false);
            } else {
                view.addRow("★ 模式二 · 亲自参加正式比武（" + ENTRY_FEE + "银）",
                    curRule.label + " · " + curRule.desc + " · 前十奖金+品质武器（亲自上场不可下注）",
                    "tourney join " + site.key(), 0xfff5ca7b, -1, "亲自参赛", false);
                view.addRow("🎲 模式二 · 观战赌斗（不上场 · 赛前下注）",
                    "观看本港 4 场正式淘汰赛 · 每场赛前自由押注 · 可现场看真打或直接数值跳过",
                    "tourney bet_open " + site.key(), 0xffd066ff, -1, "观战赌斗", false);
            }
        }

        long resolvedCycle = board.getLong("lastResolvedCycle");
        String resolvedRule = board.getString("ruleLabel");
        view.addRow("─── 码头光荣榜（第 " + (resolvedCycle + 1) + " 届 · " + resolvedRule + "） ───",
            "正式比武前十名公示 · 亲自参赛夺前三可招揽榜上非凡者", "", 0xff5a7a85, -1, "", false);

        var top10 = board.getList("top10", Tag.TAG_COMPOUND);
        boolean canRecruit = board.getInt("playerBestRank_" + p.getUUID()) >= 1
            && board.getInt("playerBestRank_" + p.getUUID()) <= 3
            && !board.getBoolean("mysticRecruited");
        int recruitSlot = -1;
        for (int i = 0; i < top10.size(); i++) {
            var row = top10.getCompound(i);
            int rank = row.getInt("rank");
            boolean isMystic = row.getBoolean("mystic");
            boolean isP = row.getBoolean("isPlayer");
            HarborStyle st = HarborStyle.values()[Math.clamp(row.getInt("style"), 0, HarborStyle.values().length - 1)];
            String tag = isMystic ? "【非凡·" + Arcana.PATHS[Math.clamp(row.getInt("path"), 0, Arcana.PATHS.length - 1)].name() + "】" : "【武士】";
            String medal = rank == 1 ? "🥇 " : rank == 2 ? "🥈 " : rank == 3 ? "🥉 " : "第" + rank + "名 ";
            String title = medal + (isP ? "★" : "") + row.getString("name") + " " + tag;
            var nat = WorldChart.of(l.getSeed()).nations.get(st);
            String nationLabel = nat != null ? nat.name() : st.name();
            String sub = "积分 " + row.getInt("score") + " · 奖金 " + row.getInt("prize") + "银 · " + nationLabel;
            view.add(title, sub, "");
            if (canRecruit && isMystic && !isP && recruitSlot < 0) recruitSlot = i;
        }
        if (recruitSlot >= 0) {
            var m = top10.getCompound(recruitSlot);
            view.add("★ 招揽十强非凡者 · " + m.getString("name"),
                "460银 · 声望≥"+Reputation.mysticRequirement(m.getInt("mysticTier"),0)+" · 需要一个非凡随从名额",
                "tourney recruit " + site.key() + " " + recruitSlot);
        }
        view.open(p);
    }

    private static int countAlive(ServerLevel l, List<String> keys) {
        int n = 0;
        for (var f : Folk.ALL_LIVE) {
            if (f.level() == l && f.isAddedToLevel() && f.isAlive() && !f.isRemoved() && keys.contains(f.key)) n++;
        }
        return n;
    }

    private static String arenaEntryBlockReason(ServerLevel l, ServerPlayer p, Site site) {
        if (RealEstate.isJailed(l, p.getUUID())) return "服刑期间严禁进入竞技场！";
        if (RealEstate.isWantedAt(l, p.getUUID(), site)) return "你正在被本城通缉缉拿，无法躲入竞技场！";
        if (Sieges.get(l).siegeAt(site) != null) return "本港正处于攻城战火之中，竞技场暂时关闭！";
        if (p.isPassenger()) return "请先离开船只或坐骑后再进入竞技场。";
        return null;
    }

    static boolean isPortArenaOccupied(ServerLevel l, Site site, UUID excludePlayer) {
        if (l == null || site == null) return false;
        var data = get(l);
        String key = site.key();
        for (var e : data.matches.entrySet()) {
            if (!e.getKey().equals(excludePlayer) && key.equals(e.getValue().site.key())) return true;
        }
        for (var e : data.betSessions.entrySet()) {
            if (!e.getKey().equals(excludePlayer) && e.getValue().watching && key.equals(e.getValue().site.key())) return true;
        }
        return false;
    }

    static void abortForSiege(ServerLevel l, Site site) {
        if (l == null || site == null) return;
        var data = get(l);
        for (var uid : new ArrayList<>(data.matches.keySet())) {
            var m = data.matches.get(uid);
            if (m == null || !site.key().equals(m.site.key())) continue;
            var sp = resolveActivePlayer(l, uid, m.playerRef);
            data.finishMatch(l, sp, m, false, "攻城战火紧急中止");
        }
        for (var uid : new ArrayList<>(data.betSessions.keySet())) {
            var s = data.betSessions.get(uid);
            if (s == null || !site.key().equals(s.site.key())) continue;
            if (s.stakeSilver > 0) {
                var camp = Campaign.get(l);
                Campaign.inc(camp.hero(uid), "silver", s.stakeSilver);
                camp.setDirty();
                data.clearEscrowStake(uid);
            }
            discardBetFighters(l, s);
            data.betSessions.remove(uid);
            var sp = resolveActivePlayer(l, uid, s.playerRef);
            if (sp != null) Campaign.msg(sp, "⚔ 「" + site.name() + "」爆发攻城战，竞技场赌斗紧急中止，未结算押注已退还！");
        }
    }

    static void abortForArrest(ServerLevel l, ServerPlayer p) {
        if (l == null || p == null) return;
        var data = get(l);
        var m = data.matches.get(p.getUUID());
        if (m != null) data.finishMatch(l, p, m, false, "遭缉捕入狱退赛");
        var s = data.betSessions.get(p.getUUID());
        if (s != null) {
            if (s.watching) {
                int win = simulateBetBoutNumerically(l, s);
                data.settleBetBout(l, p, s, win, false);
            } else if (s.stakeSilver > 0) {
                var camp = Campaign.get(l);
                Campaign.inc(camp.hero(p.getUUID()), "silver", s.stakeSilver);
                camp.setDirty();
                data.clearEscrowStake(p.getUUID());
            }
            discardBetFighters(l, s);
            data.betSessions.remove(p.getUUID());
        }
    }

    // ==================== MODE 1: UNRESTRICTED 6-FIGHTER RANDOM BRAWL ====================

    static boolean joinRandomBrawl(ServerPlayer p, Site site) {
        if (Sparring.busy(p)) { Campaign.msg(p, "请先结束切磋。"); return false; }
        var l = p.serverLevel();
        if (site == null || site.resource()) {
            Campaign.msg(p, "当前位置不在城邦港口内，无法参加竞技场乱战。");
            return false;
        }
        String blocked = arenaEntryBlockReason(l, p, site);
        if (blocked != null) { Campaign.msg(p, blocked); return false; }
        var data = get(l);
        if (data.matches.containsKey(p.getUUID())) {
            Campaign.msg(p, "你正在进行一场竞技，请先结束当前场次。");
            return false;
        }
        if (data.betSessions.containsKey(p.getUUID())) {
            Campaign.msg(p, "你正在观战赌斗中，请先离开观战席再参加乱战。");
            return false;
        }
        if (isPortArenaOccupied(l, site, p.getUUID())) {
            Campaign.msg(p, "本港擂台当前正由其他玩家占用，请稍候片刻再登台。");
            return false;
        }

        ArenaTheme theme = arenaTheme(site);
        BlockPos center = arenaCenter(l, site);
        BlockPos returnPos = p.blockPosition();
        var match = new ActiveMatch(p, site, currentCycle(l, site), true, Rule.FFA_4, theme,
            center, returnPos, p.getInventory().selected, ItemStack.EMPTY, ItemStack.EMPTY, l.getGameTime());

        var rng = new Random(l.getGameTime() ^ p.getUUID().getLeastSignificantBits() ^ site.x() * 31L);
        var pool = gatherCityCombatants(l, site, rng, 12);
        int npcCount = BRAWL_FIGHTERS - 1; // 5 NPCs + player = 6 fighters

        match.preparation = new RoundPreparation(l, p);
        // Place the player on the circle with their original gear.
        restoreRoundHealth(p);
        BlockPos pStart = safeRingPos(l, center, 11.0, 0.0);
        p.teleportTo(pStart.getX() + 0.5, pStart.getY(), pStart.getZ() + 0.5);

        int powerSum = 0;
        var namesSb = new StringBuilder();
        for (int i = 0; i < npcCount; i++) {
            CityFighter cf = pool.get(i % pool.size());
            powerSum += cf.combatPower();
            if (i > 0) namesSb.append("、");
            namesSb.append(cf.shortSummary());
            double angle = (i + 1) * (Math.PI * 2.0 / BRAWL_FIGHTERS);
            BlockPos spawn = safeRingPos(l, center, 11.0, angle);
            String key = FIGHTER_PREFIX + "brawl:" + p.getUUID() + ":1:" + i;
            Folk npc = createBrawlNpc(l, match, cf, key, spawn);
            if (match.preparation.stage(l, npc)) match.foeKeys.add(key);
        }
        match.brawlPrizeSilver = Math.clamp(120 + powerSum / 6, 150, 380);
        data.matches.put(p.getUUID(), match);

        Campaign.msg(p, "⚔ 六人随机乱战即将开打！「" + site.name() + " · " + theme.label + "」各自为战，一切装备/法宝/技能皆不限制！"
            + "活到最后赏 " + match.brawlPrizeSilver + " 银，败无惩罚！");
        Campaign.msg(p, "本场五名同城乱战对手：" + namesSb);
        return true;
    }

    private static BlockPos safeRingPos(ServerLevel l, BlockPos center, double radius, double angle) {
        int dx = (int) Math.round(Math.cos(angle) * radius);
        int dz = (int) Math.round(Math.sin(angle) * radius);
        BlockPos raw = center.offset(dx, 0, dz);
        BlockPos safe = Settlements.nearby(l, raw, 4);
        if (safe != null) return safe;
        BlockPos mid = Settlements.nearby(l, center.offset(dx / 2, 0, dz / 2), 4);
        return mid != null ? mid : center;
    }

    private static Folk createBrawlNpc(ServerLevel l, ActiveMatch match, CityFighter cf, String key, BlockPos spawn) {
        long id = l.random.nextLong() & Long.MAX_VALUE;
        var npc = new Folk(Folk.TYPE.get(), l);
        npc.key = key;
        npc.site = match.site;
        npc.home = match.arenaCenter;
        npc.order = match.arenaCenter;
        npc.customTitle = "乱战选手 · " + cf.roleTag();
        npc.dress(cf.job(), cf.style(), cf.name(), cf.tier(), cf.branch(), id);

        // Unrestricted motley weapons: melee, bows, firearms, plus Mystic skills & occasional Relics!
        String[] profiles = {"sword_shield", "polearm", "heavy", "fencing", "boarding", "archery", "firearm"};
        String prof = cf.branch() == 2
            ? (l.random.nextBoolean() ? "firearm" : "archery")
            : profiles[l.random.nextInt(5)];
        ItemStack main = prof.equals("boarding")
            ? Arsenal.applyQuality(new ItemStack(Arsenal.NAVAL_CUTLASS.get()), Arsenal.Quality.FINE)
            : Arsenal.arenaWeapon(prof, l.random);
        npc.setItemSlot(EquipmentSlot.MAINHAND, main);
        npc.setItemSlot(EquipmentSlot.OFFHAND, prof.equals("sword_shield") ? new ItemStack(Items.SHIELD) : ItemStack.EMPTY);

        if (cf.mystic()) {
            npc.mystic = true;
            npc.mysticPath = cf.pathIdx();
            npc.mysticTier = Math.max(1, cf.mysticTier());
            npc.applyMysticPassives();
            if (l.random.nextInt(100) < 40) {
                var allRelics = Relics.all();
                if (allRelics.length > 0) {
                    int q = cf.mysticTier() >= 2 ? 2 : 1;
                    npc.equippedRelic = Relics.withQuality(allRelics[l.random.nextInt(allRelics.length)], q);
                }
            }
        }
        String prefix = cf.mystic() ? "§d[乱战·非凡] " : "§c[乱战] ";
        npc.setCustomName(Component.literal(prefix + cf.name()));
        npc.setCustomNameVisible(true);

        double hp = Math.clamp(16.0 + cf.tier() * 3.0 + (cf.mystic() ? 5.0 + cf.mysticTier() * 3.0 : 0.0), 16.0, 42.0);
        npc.getAttribute(Attributes.MAX_HEALTH).setBaseValue(hp);
        npc.setHealth((float) hp);
        npc.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
        return npc;
    }

    // ==================== MODE 2A: SCHEDULED FORMAL TOURNAMENT (PLAYER COMPETES) ====================

    static boolean joinTournament(ServerPlayer p, Site site) {
        if (Sparring.busy(p)) { Campaign.msg(p, "请先结束切磋。"); return false; }
        var l = p.serverLevel();
        if (site == null || site.resource()) {
            Campaign.msg(p, "当前位置不在城邦港口内，无法报名比武。");
            return false;
        }
        String blocked = arenaEntryBlockReason(l, p, site);
        if (blocked != null) { Campaign.msg(p, blocked); return false; }
        if (!isTournamentDay(l, site)) {
            int wait = daysUntilNextTournament(l, site);
            Campaign.msg(p, "今日「" + site.name() + "」未召开正式比武大会，下次可参加在 " + wait + " 天后！（休赛期可随时打六人随机乱战）");
            return false;
        }
        var data = get(l);
        if (data.matches.containsKey(p.getUUID())) {
            Campaign.msg(p, "你正在进行一场比武，请先完成当前场次或弃权。");
            return false;
        }
        if (data.betSessions.containsKey(p.getUUID())) {
            Campaign.msg(p, "你已进入本届观战赌斗席，不可同时下场参赛。");
            return false;
        }
        if (isPortArenaOccupied(l, site, p.getUUID())) {
            Campaign.msg(p, "本港擂台当前正由其他玩家占用，请稍候片刻再报名上场。");
            return false;
        }
        long cur = currentCycle(l, site);
        var board = data.ensureBoard(l, site);
        String joinKey = "playerJoinedCycle_" + p.getUUID();
        if (board.contains(joinKey) && board.getLong(joinKey) == cur) {
            Campaign.msg(p, "本届正式比武你已参赛，请待下届开赛或前往其他今日开赛城邦。");
            return false;
        }
        String betDoneKey = "playerBetCycle_" + p.getUUID();
        if (board.contains(betDoneKey) && board.getLong(betDoneKey) == cur) {
            Campaign.msg(p, "你已参与本届观战赌斗，下届正式比武再报名上场吧。");
            return false;
        }
        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        if (!Campaign.pay(p, hero, ENTRY_FEE)) return false;

        Rule rule = ruleFor(l.getSeed(), site, cur);
        ArenaTheme theme = arenaTheme(site);
        BlockPos center = arenaCenter(l, site);
        BlockPos returnPos = p.blockPosition();
        int slot = p.getInventory().selected;
        ItemStack savedMain = p.getMainHandItem().copy();
        ItemStack savedOff = p.getOffhandItem().copy();

        var match = new ActiveMatch(p, site, cur, false, rule, theme, center, returnPos, slot, savedMain, savedOff, l.getGameTime());
        data.saveEscrowGear(l, p.getUUID(), slot, savedMain, savedOff);
        issueArenaGear(p, match, l.random);
        BlockPos pStart = Settlements.nearby(l, center.offset(0, 0, 11), 4);
        if (pStart == null) pStart = center.offset(0, 0, 8);
        p.teleportTo(pStart.getX() + 0.5, pStart.getY(), pStart.getZ() + 0.5);

        data.matches.put(p.getUUID(), match);
        spawnRoundContestants(l, p, match);
        Campaign.msg(p, "⚔ 正式比武「" + site.name() + " · " + theme.label + " · " + rule.label + "」第 1/" + TOTAL_ROUNDS
            + " 轮准备（盔甲自备，已配发赛制武器" + (rule.allies > 0 ? "，并配属 " + rule.allies + " 名搭档" : "") + "，亲自上场不可下注）！");
        return true;
    }

    // ==================== MODE 2B: SCHEDULED TOURNAMENT BETTING & SPECTATING ====================

    static boolean openBetting(ServerPlayer p, Site site) {
        var l = p.serverLevel();
        if (site == null || site.resource()) {
            Campaign.msg(p, "仅城邦港口举办正式比武赌斗。");
            return false;
        }
        String blocked = arenaEntryBlockReason(l, p, site);
        if (blocked != null) { Campaign.msg(p, blocked); return false; }
        var data = get(l);
        var existing = data.betSessions.get(p.getUUID());
        if (existing != null) {
            openBetPanel(p, existing);
            return true;
        }
        if (data.matches.containsKey(p.getUUID())) {
            Campaign.msg(p, "玩家亲自上场期间不可参与赌斗下注！");
            return false;
        }
        if (!isTournamentDay(l, site)) {
            int wait = daysUntilNextTournament(l, site);
            Campaign.msg(p, "今日「" + site.name() + "」未召开正式比武大会，下次可观战赌斗在 " + wait + " 天后！");
            return false;
        }
        long cur = currentCycle(l, site);
        var board = data.ensureBoard(l, site);
        if (board.contains("playerJoinedCycle_" + p.getUUID()) && board.getLong("playerJoinedCycle_" + p.getUUID()) == cur) {
            Campaign.msg(p, "本届正式比武你已亲自参赛，无法再对本届赛事下注！");
            return false;
        }
        if (board.contains("playerBetCycle_" + p.getUUID()) && board.getLong("playerBetCycle_" + p.getUUID()) == cur) {
            Campaign.msg(p, "本届比武赌斗已全部完赛结算，请待下届开赛或前往其他开赛城邦！");
            return false;
        }

        Rule rule = ruleFor(l.getSeed(), site, cur);
        ArenaTheme theme = arenaTheme(site);
        BlockPos center = arenaCenter(l, site);
        var rng = new Random(SeaTerrain.mix(l.getSeed() ^ (cur * 9973L + p.getUUID().getLeastSignificantBits()), site.x(), site.z()));
        int teamSize = rule.freeForAll ? 1 : Math.max(1, rule.foes);
        int teamsNeeded = rule.freeForAll ? 10 : 8;
        var pool = gatherCityCombatants(l, site, rng, teamSize * teamsNeeded + 4);

        var session = new BetSession(p, site, cur, rule, theme, center, p.blockPosition(), pool);
        int cursor = 0;
        String[] labels = {"赤焰", "沧澜", "玄铁", "金帆", "碧潮", "星曜", "黑旗", "青岚", "霜刃", "烈风"};
        for (int t = 0; t < teamsNeeded; t++) {
            var members = new ArrayList<CityFighter>(teamSize);
            for (int m = 0; m < teamSize; m++) {
                members.add(pool.get(cursor % pool.size()));
                cursor++;
            }
            String lbl = teamSize == 1 ? members.getFirst().name() : (labels[t % labels.length] + "队");
            session.bracketPool.add(new BetSide(lbl, members));
        }
        buildNextBetBout(session);
        data.betSessions.put(p.getUUID(), session);
        openBetPanel(p, session);
        return true;
    }

    private static void buildNextBetBout(BetSession s) {
        s.pickedSide = -1;
        s.stakeSilver = 0;
        s.watching = false;
        s.liveSideKeys.clear();
        s.preparation = null;
        int idx = s.boutIndex; // 0..3
        String[] stages = {"第一场 · 预赛", "第二场 · 复赛", "第三场 · 半决赛", "第四场 · 冠军决赛"};
        var sides = new ArrayList<BetSide>();
        if (s.rule.freeForAll) {
            // 4-way FFA betting: first 3 bouts pick fresh 4 contenders; final pits the 3 bout winners + top wildcard!
            if (idx < 3) {
                for (int k = 0; k < 4; k++) {
                    var base = s.bracketPool.get((idx * 3 + k) % s.bracketPool.size());
                    sides.add(new BetSide((k + 1) + "号 · " + base.label, base.members));
                }
            } else {
                for (int k = 0; k < Math.min(3, s.winners.size()); k++) {
                    var w = s.winners.get(k);
                    sides.add(new BetSide((k + 1) + "号晋级 · " + w.members.getFirst().name(), w.members));
                }
                var wild = s.bracketPool.get(s.bracketPool.size() - 1);
                sides.add(new BetSide("4号黑马 · " + wild.members.getFirst().name(), wild.members));
            }
        } else {
            // Classic 2-side Bannerlord bracket: Bout 1 (0v1), Bout 2 (2v3), Bout 3 Semi (W0 v 4), Bout 4 Final (W1 v W2)
            BetSide red, blue;
            if (idx == 0) {
                red = s.bracketPool.get(0);
                blue = s.bracketPool.get(1);
            } else if (idx == 1) {
                red = s.bracketPool.get(2);
                blue = s.bracketPool.get(3);
            } else if (idx == 2) {
                red = !s.winners.isEmpty() ? s.winners.get(0) : s.bracketPool.get(4);
                blue = s.bracketPool.get(4);
            } else {
                red = s.winners.size() >= 2 ? s.winners.get(1) : s.bracketPool.get(5);
                blue = s.winners.size() >= 3 ? s.winners.get(2) : s.bracketPool.get(6);
            }
            sides.add(new BetSide("红方 · " + stripSidePrefix(red.label), red.members));
            sides.add(new BetSide("蓝方 · " + stripSidePrefix(blue.label), blue.members));
        }
        s.currentBout = new BetBout(idx + 1, stages[Math.clamp(idx, 0, stages.length - 1)], sides);
    }

    private static String stripSidePrefix(String lbl) {
        int dot = lbl.indexOf(" · ");
        return dot >= 0 ? lbl.substring(dot + 3) : lbl;
    }

    static void openBetPanel(ServerPlayer p, BetSession s) {
        var l = p.serverLevel();
        var hero = Campaign.get(l).hero(p.getUUID());
        int silver = hero.getInt("silver");
        var bout = s.currentBout;
        var v = new Bulletin("🎲 正式比武赌斗 · " + s.site.name(),
            bout.stageLabel + " · " + s.rule.label + " · 银币 " + silver + "（累计盈亏 " + (s.totalNetProfit >= 0 ? "+" : "") + s.totalNetProfit + "银）");

        if (s.watching) {
            v.addRow("👁 本场正在擂台激战中",
                s.pickedSide >= 0
                    ? "已押「" + bout.sides.get(s.pickedSide).label + "」 " + s.stakeSilver + "银（赔率 " + bout.sides.get(s.pickedSide).odds + "x）"
                    : "纯观战（未下注） · 观战席已开启安全保护",
                "", 0xfff5ca7b, -1, "激战中", false);
            v.addRow("⏩ 立即跳过本场（数值结算）",
                "按当前残血局势、双方实力与运气立即决出胜负并结算赔付",
                "tourney bet_skip", 0xff70e2cc, -1, "跳过结算", false);
            v.addRow("🚪 结算本场并离开看台", "按当前局势结算本场后离场", "tourney bet_leave", 0xffff6f7a, -1, "离开", false);
            v.open(p);
            return;
        }

        if (s.pickedSide >= 0 && s.stakeSilver > 0) {
            var ps = bout.sides.get(s.pickedSide);
            int estWin = (int) Math.round(s.stakeSilver * ps.odds);
            v.addRow("💰 当前已下注：" + ps.label + "（" + s.stakeSilver + "银）",
                "赔率 " + ps.odds + "x · 若胜返还 " + estWin + "银（可继续加注或换押自动退旧注）",
                "", 0xff7ae3a0, -1, ps.odds + "x", false);
        } else {
            v.addRow("📋 赛前自由下注（也可不下注直接观战/跳过）",
                "单场最高押注 " + MAX_STAKE_PER_BOUT + "银 · 下注后可现场观战真打或直接数值跳过",
                "", 0xff72b7e8, -1, "未下注", false);
        }

        for (int i = 0; i < bout.sides.size(); i++) {
            var side = bout.sides.get(i);
            int color = i == 0 ? 0xffff6f7a : i == 1 ? 0xff72b7e8 : i == 2 ? 0xfff5ca7b : 0xffd066ff;
            v.addRow(side.label + "  [战力 " + side.power + " · 赔率 " + side.odds + "x]",
                side.rosterLine(), "", color, -1, side.odds + "x", false);
            v.addRow("押「" + side.label + "」50银", "胜返 " + Math.round(50 * side.odds) + "银",
                "tourney bet_stake " + i + " 50", color, -1, "+50银", true);
            v.addRow("押「" + side.label + "」150银", "胜返 " + Math.round(150 * side.odds) + "银",
                "tourney bet_stake " + i + " 150", color, -1, "+150银", true);
            v.addRow("押「" + side.label + "」300银", "胜返 " + Math.round(300 * side.odds) + "银",
                "tourney bet_stake " + i + " 300", color, -1, "+300银", false);
        }

        v.addRow("👁 现场观战本场对决",
            "传送至擂台观战席，观看场上选手真实交手表现（期间可随时跳过）",
            "tourney bet_watch", 0xfff5ca7b, -1, "现场看打", false);
        v.addRow("⏩ 直接跳过本场（数值计算结果）",
            "由数值世界按双方实力与运气随机计算胜负并即刻赔付",
            "tourney bet_skip", 0xff70e2cc, -1, "直接跳过", false);
        v.addRow("🚪 离开赌斗看台",
            s.stakeSilver > 0 ? "退还本场未开赛押注（" + s.stakeSilver + "银）并离场" : "结束观战赌斗",
            "tourney bet_leave", 0xff8ea2ad, -1, "离开", false);
        for (var h : s.history) {
            v.addRow("赛果记录", h, "", 0xff5a7a85, -1, "", false);
        }
        v.open(p);
    }

    static boolean placeBetStake(ServerPlayer p, int sideIdx, int amount) {
        var l = p.serverLevel();
        var data = get(l);
        if (data.matches.containsKey(p.getUUID())) {
            Campaign.msg(p, "亲自上场比武时不能下注！");
            return false;
        }
        var s = data.betSessions.get(p.getUUID());
        if (s == null || s.currentBout == null) {
            Campaign.msg(p, "当前未处于观战赌斗状态。");
            return false;
        }
        if (s.watching) {
            Campaign.msg(p, "本场对决已经开打，无法再修改押注！");
            return false;
        }
        if (sideIdx < 0 || sideIdx >= s.currentBout.sides.size() || amount <= 0) return false;

        var camp = Campaign.get(l);
        var hero = camp.hero(p.getUUID());
        // Switching sides before bout starts refunds old stake cleanly
        if (s.pickedSide >= 0 && s.pickedSide != sideIdx && s.stakeSilver > 0) {
            Campaign.inc(hero, "silver", s.stakeSilver);
            s.stakeSilver = 0;
            data.clearEscrowStake(p.getUUID());
        }
        int allowed = Math.min(amount, MAX_STAKE_PER_BOUT - s.stakeSilver);
        if (allowed <= 0) {
            Campaign.msg(p, "单场最高押注为 " + MAX_STAKE_PER_BOUT + " 银。");
            openBetPanel(p, s);
            return false;
        }
        if (!Campaign.pay(p, hero, allowed)) {
            openBetPanel(p, s);
            return false;
        }
        s.pickedSide = sideIdx;
        s.stakeSilver += allowed;
        data.saveEscrowStake(p.getUUID(), s.stakeSilver);
        var side = s.currentBout.sides.get(sideIdx);
        Campaign.msg(p, "🎲 已押注「" + side.label + "」共计 " + s.stakeSilver + " 银（赔率 " + side.odds + "x，胜则返还 "
            + Math.round(s.stakeSilver * side.odds) + " 银）！");
        openBetPanel(p, s);
        return true;
    }

    static boolean startWatchBetBout(ServerPlayer p) {
        var l = p.serverLevel();
        var data = get(l);
        var s = data.betSessions.get(p.getUUID());
        if (s == null || s.currentBout == null) return false;
        if (s.watching) {
            Campaign.msg(p, "本场对决已在擂台进行中！");
            return true;
        }
        if (isPortArenaOccupied(l, s.site, p.getUUID())) {
            Campaign.msg(p, "本港擂台当前正由其他玩家实打占用，可稍候再观战或直接选择数值跳过本场！");
            return false;
        }
        discardBetFighters(l, s);
        s.watching = true;
        s.preparation = new RoundPreparation(l, p);

        BlockPos perch = spectatorPerch(l, s.site, s.arenaCenter);
        p.teleportTo(perch.getX() + 0.5, perch.getY(), perch.getZ() + 0.5);

        String wKey = roundWeaponKey(s.rule, s.boutIndex + 1, l.random);
        int nSides = s.currentBout.sides.size();
        for (int si = 0; si < nSides; si++) {
            var side = s.currentBout.sides.get(si);
            var keys = new ArrayList<String>();
            double baseAngle = nSides == 2 ? (si == 0 ? -Math.PI / 2.0 : Math.PI / 2.0) : (si * Math.PI * 2.0 / nSides);
            for (int mi = 0; mi < side.members.size(); mi++) {
                var cf = side.members.get(mi);
                double spread = (mi - (side.members.size() - 1) / 2.0) * 0.28;
                BlockPos spawn = safeRingPos(l, s.arenaCenter, 10.5, baseAngle + spread);
                String key = FIGHTER_PREFIX + "bet:" + s.playerId + ":" + s.boutIndex + ":" + si + ":" + mi;
                Folk npc = createBetNpc(l, s, cf, key, spawn, wKey, si, mi);
                if (s.preparation.stage(l, npc)) keys.add(key);
            }
            s.liveSideKeys.put(si, keys);
        }
        Campaign.msg(p, "👁 【" + s.currentBout.stageLabel + "】即将开打！正在擂台现场观战（随时按 U 可打开赌斗面板或一键跳过本场结算）！");
        return true;
    }

    private static Folk createBetNpc(ServerLevel l, BetSession s, CityFighter cf, String key,
                                     BlockPos spawn, String wKey, int sideIdx, int slot) {
        long id = l.random.nextLong() & Long.MAX_VALUE;
        var npc = new Folk(Folk.TYPE.get(), l);
        npc.key = key;
        npc.site = s.site;
        npc.home = s.arenaCenter;
        npc.order = s.arenaCenter;
        npc.customTitle = cf.roleTag();
        boolean ranged = wKey.equals("archery") || wKey.equals("firearm") || (s.rule == Rule.SQUAD_3V3 && slot == 2);
        int branch = ranged ? 2 : (wKey.equals("sword_shield") ? 0 : 1);
        npc.dress(cf.job(), cf.style(), cf.name(), cf.tier(), branch, id);

        ItemStack main = wKey.equals("boarding")
            ? Arsenal.applyQuality(new ItemStack(Arsenal.NAVAL_CUTLASS.get()), Arsenal.Quality.FINE)
            : Arsenal.arenaWeapon(ranged ? (slot % 2 == 0 ? "archery" : "firearm") : wKey, l.random);
        npc.setItemSlot(EquipmentSlot.MAINHAND, main);
        npc.setItemSlot(EquipmentSlot.OFFHAND, wKey.equals("sword_shield") ? new ItemStack(Items.SHIELD) : ItemStack.EMPTY);

        if (cf.mystic()) {
            npc.mystic = true;
            npc.mysticPath = cf.pathIdx();
            npc.mysticTier = Math.max(1, cf.mysticTier());
            npc.applyMysticPassives();
        }
        String colorCode = sideIdx == 0 ? "§c" : sideIdx == 1 ? "§b" : sideIdx == 2 ? "§e" : "§d";
        String sideTag = s.currentBout.sides.size() == 2 ? (sideIdx == 0 ? "[红方] " : "[蓝方] ") : ("[" + (sideIdx + 1) + "号] ");
        npc.setCustomName(Component.literal(colorCode + sideTag + cf.name()));
        npc.setCustomNameVisible(true);

        double hp = Math.clamp(16.0 + cf.combatPower() * 0.14, 18.0, 44.0);
        npc.getAttribute(Attributes.MAX_HEALTH).setBaseValue(hp);
        npc.setHealth((float) hp);
        npc.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
        return npc;
    }

    /** Numerical-world resolution (strength + luck) when player skips a bout pre-watch or mid-watch. */
    static boolean skipBetBout(ServerPlayer p) {
        var l = p.serverLevel();
        var data = get(l);
        var s = data.betSessions.get(p.getUUID());
        if (s == null || s.currentBout == null) return false;
        int winSide = simulateBetBoutNumerically(l, s);
        data.settleBetBout(l, p, s, winSide, false);
        return true;
    }

    private static int simulateBetBoutNumerically(ServerLevel l, BetSession s) {
        var rng = new Random(l.getGameTime() ^ s.playerId.getMostSignificantBits() ^ (s.boutIndex * 131L + 7L));
        int bestSide = 0;
        double bestScore = -1.0;
        for (int i = 0; i < s.currentBout.sides.size(); i++) {
            var side = s.currentBout.sides.get(i);
            double effectivePower = side.power;
            // If skipped mid-watch, incorporate live HP remaining ratio of each side!
            if (s.watching && s.liveSideKeys.containsKey(i)) {
                double hpFrac = liveSideHpFraction(l, s.liveSideKeys.get(i));
                effectivePower *= (0.35 + 0.90 * hpFrac);
            }
            double luckFactor = 0.72 + rng.nextDouble() * 0.56; // real numerical-world strength + luck swing
            double score = effectivePower * luckFactor;
            if (score > bestScore) {
                bestScore = score;
                bestSide = i;
            }
        }
        return bestSide;
    }

    private static double liveSideHpFraction(ServerLevel l, List<String> keys) {
        if (keys == null || keys.isEmpty()) return 0.0;
        double cur = 0.0, max = 0.0;
        for (var f : Folk.ALL_LIVE) {
            if (f.level() == l && f.isAddedToLevel() && !f.isRemoved() && keys.contains(f.key)) {
                max += Math.max(1.0, f.getMaxHealth());
                if (f.isAlive()) cur += Math.max(0.0, f.getHealth());
            }
        }
        return max <= 0.0 ? 0.0 : Math.clamp(cur / max, 0.0, 1.0);
    }

    private void settleBetBout(ServerLevel l, ServerPlayer p, BetSession s, int winSideIdx, boolean liveWatched) {
        discardBetFighters(l, s);
        s.watching = false;
        clearEscrowStake(s.playerId);
        var bout = s.currentBout;
        var winner = bout.sides.get(Math.clamp(winSideIdx, 0, bout.sides.size() - 1));
        s.winners.add(winner);

        String modeTag = liveWatched ? "现场实打" : "数值推演";
        String payoutNote;
        if (s.pickedSide >= 0 && s.stakeSilver > 0) {
            if (s.pickedSide == winSideIdx) {
                int payout = (int) Math.round(s.stakeSilver * winner.odds);
                int profit = payout - s.stakeSilver;
                var camp = Campaign.get(l);
                Campaign.inc(camp.hero(s.playerId), "silver", payout);
                camp.setDirty();
                s.totalNetProfit += profit;
                payoutNote = "押中！返还 " + payout + " 银（净赚 +" + profit + " 银）";
                if (p != null) {
                    l.playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.95f, 1.2f);
                }
            } else {
                s.totalNetProfit -= s.stakeSilver;
                payoutNote = "押空，损失本金 " + s.stakeSilver + " 银";
            }
        } else {
            payoutNote = "本场未下注";
        }

        String summary = bout.stageLabel + "（" + modeTag + "）：「" + winner.label + "」胜出 · " + payoutNote;
        s.history.add(summary);
        if (p != null) Campaign.msg(p, "🎲 " + summary);

        s.boutIndex++;
        if (s.boutIndex >= TOTAL_ROUNDS) {
            betSessions.remove(s.playerId);
            var board = resolveBackgroundInternal(l, s.site, s.cycle, null, -1, 0);
            board.putLong("playerBetCycle_" + s.playerId, s.cycle);
            setDirty();
            if (p != null) {
                Campaign.msg(p, "🏆 「" + s.site.name() + "」本届正式比武赌斗全部落幕！冠军：「" + winner.label
                    + "」，你本届赌斗累计净盈亏：" + (s.totalNetProfit >= 0 ? "+" : "") + s.totalNetProfit + " 银！");
            }
            return;
        }
        buildNextBetBout(s);
        if (p != null) openBetPanel(p, s);
    }

    private void lockBetCycleIfProgressed(ServerLevel l, BetSession s) {
        if (s != null && s.boutIndex > 0) {
            var board = ensureBoard(l, s.site);
            board.putLong("playerBetCycle_" + s.playerId, s.cycle);
            setDirty();
        }
    }

    static boolean leaveBetSession(ServerPlayer p) {
        var l = p.serverLevel();
        var data = get(l);
        var s = data.betSessions.get(p.getUUID());
        if (s == null) return false;
        if (s.watching) {
            // Settle active bout before leaving so nobody can cancel a losing live bet!
            int winSide = simulateBetBoutNumerically(l, s);
            data.settleBetBout(l, p, s, winSide, false);
        } else if (s.stakeSilver > 0) {
            var camp = Campaign.get(l);
            Campaign.inc(camp.hero(p.getUUID()), "silver", s.stakeSilver);
            camp.setDirty();
            Campaign.msg(p, "已退还本场未开赛押注 " + s.stakeSilver + " 银。");
            s.stakeSilver = 0;
            data.clearEscrowStake(p.getUUID());
        }
        // Prevent infinite Bout 1-3 bracket farming: once >= 1 bout has settled, this tournament cycle is consumed!
        data.lockBetCycleIfProgressed(l, s);
        discardBetFighters(l, s);
        data.betSessions.remove(p.getUUID());
        Campaign.msg(p, "已离开观战赌斗席（本次累计盈亏 " + (s.totalNetProfit >= 0 ? "+" : "") + s.totalNetProfit + " 银）。");
        return true;
    }

    private static void discardBetFighters(ServerLevel l, BetSession s) {
        if (s.liveSideKeys.isEmpty()) return;
        var all = new HashSet<String>();
        for (var list : s.liveSideKeys.values()) all.addAll(list);
        for (var f : Folk.ALL_LIVE) {
            if (f.level() == l && f.isAddedToLevel() && !f.isRemoved() && all.contains(f.key)) {
                f.discard();
            }
        }
        s.liveSideKeys.clear();
        s.preparation = null;
    }

    // ==================== GEAR & CONTESTANT SPAWNING (FORMAL TOURNAMENT) ====================

    private static String roundWeaponKey(Rule rule, int round, RandomSource rng) {
        return switch (rule.gearProfile) {
            case "rotating_melee" -> new String[]{"sword_shield", "polearm", "heavy", "fencing"}[Math.floorMod(round - 1, 4)];
            case "ranged_mix" -> round % 2 == 1 ? "archery" : "firearm";
            case "boarding" -> "boarding";
            default -> rule.gearProfile;
        };
    }

    private static void issueArenaGear(ServerPlayer p, ActiveMatch match, RandomSource rng) {
        String key = roundWeaponKey(match.rule, match.round, rng);
        ItemStack weapon = key.equals("boarding")
            ? Arsenal.applyQuality(new ItemStack(Arsenal.NAVAL_CUTLASS.get()), Arsenal.Quality.FINE)
            : Arsenal.arenaWeapon(key, rng);
        weapon.set(DataComponents.CUSTOM_NAME, Component.literal("§e[比武配发] §f" + weapon.getHoverName().getString()));
        markArenaLoan(weapon);
        p.getInventory().setItem(match.mainSlot, weapon);

        if (key.equals("sword_shield")) {
            ItemStack shield = markArenaLoan(new ItemStack(Items.SHIELD));
            shield.set(DataComponents.CUSTOM_NAME, Component.literal("§e[比武配发] §f铁盾"));
            p.setItemSlot(EquipmentSlot.OFFHAND, shield);
        } else if (key.equals("boarding")) {
            ItemStack pistol = markArenaLoan(new ItemStack(Firearms.FLINTLOCK.get()));
            pistol.set(DataComponents.CUSTOM_NAME, Component.literal("§e[比武配发] §f比武燧发铳"));
            p.setItemSlot(EquipmentSlot.OFFHAND, pistol);
            grantLoanAmmo(p, match, Firearms.LEAD_SHOT.get(), 12);
        } else {
            p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        }
        if (key.equals("archery")) {
            grantLoanAmmo(p, match, Items.ARROW, 24);
        } else if (key.equals("firearm")) {
            grantLoanAmmo(p, match, Firearms.LEAD_SHOT.get(), 16);
        }
    }

    private static void grantLoanAmmo(ServerPlayer p, ActiveMatch match, Item ammoItem, int count) {
        match.preMatchAmmo.putIfAbsent(ammoItem, p.getInventory().countItem(ammoItem));
        ItemStack stack = new ItemStack(ammoItem, count);
        match.grantedAmmo.add(stack.copy());
        p.addItem(stack);
    }

    private static void clearIssuedGear(ServerPlayer p, ActiveMatch match) {
        if (p == null) return;
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            var st = p.getInventory().getItem(i);
            if (isArenaLoan(st)) {
                p.getInventory().setItem(i, ItemStack.EMPTY);
            }
        }
        if (isArenaLoan(p.getOffhandItem())) {
            p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        }
        // Only reclaim surplus above player's pre-match ammo count so we NEVER delete the player's own arrows/lead shot!
        for (var ammo : match.grantedAmmo) {
            Item item = ammo.getItem();
            int preCount = match.preMatchAmmo.getOrDefault(item, 0);
            int curCount = p.getInventory().countItem(item);
            int reclaim = Math.min(ammo.getCount(), Math.max(0, curCount - preCount));
            if (reclaim > 0) Campaign.take(p, item, reclaim);
        }
        match.grantedAmmo.clear();
        match.preMatchAmmo.clear();
        // Also purge any dropped arena-loan item entities near the arena
        var box = new net.minecraft.world.phys.AABB(match.arenaCenter).inflate(48.0);
        for (var ent : p.serverLevel().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, box)) {
            if (isArenaLoan(ent.getItem())) ent.discard();
        }
    }

    private static void restorePlayerGear(ServerPlayer p, ActiveMatch match) {
        if (p == null || match.brawl) return;
        clearIssuedGear(p, match);
        if (!match.savedMain.isEmpty()) {
            if (p.getInventory().getItem(match.mainSlot).isEmpty()) {
                p.getInventory().setItem(match.mainSlot, match.savedMain.copy());
            } else if (!p.addItem(match.savedMain.copy())) {
                p.drop(match.savedMain.copy(), false);
            }
        }
        if (!match.savedOff.isEmpty()) {
            if (p.getOffhandItem().isEmpty()) {
                p.setItemSlot(EquipmentSlot.OFFHAND, match.savedOff.copy());
            } else if (!p.addItem(match.savedOff.copy())) {
                p.drop(match.savedOff.copy(), false);
            }
        }
    }

    private static void spawnRoundContestants(ServerLevel l, ServerPlayer p, ActiveMatch match) {
        for (var f : Folk.ALL_LIVE) {
            if (f.level() == l && f.isAddedToLevel() && !f.isRemoved()
                && (match.allyKeys.contains(f.key) || match.foeKeys.contains(f.key))) {
                f.discard();
            }
        }
        match.foeKeys.clear();
        match.allyKeys.clear();
        match.preparation = new RoundPreparation(l, p);
        restoreRoundHealth(p);

        String wKey = roundWeaponKey(match.rule, match.round, l.random);
        int tier = Math.min(6, 1 + match.round);
        boolean mysticHeavy = match.rule == Rule.MYSTIC_OPEN || match.round >= 3 || (match.round == 2 && l.random.nextBoolean());
        var cityPool = gatherCityCombatants(l, match.site, new Random(l.getGameTime() ^ match.round * 97L), 10);
        int cursor = 0;

        for (int a = 0; a < match.rule.allies; a++) {
            String key = FIGHTER_PREFIX + "ally:" + match.playerId + ":" + match.round + ":" + a;
            BlockPos spawn = Settlements.nearby(l, match.arenaCenter.offset((a == 0 ? -6 : 6), 0, 10), 4);
            if (spawn == null) spawn = match.arenaCenter.offset(0, 0, 8);
            boolean isMystic = match.rule == Rule.MYSTIC_OPEN || (a == 0 && match.round >= 3);
            CityFighter cf = cityPool.get((cursor++) % cityPool.size());
            Folk ally = createArenaNpc(l, match, cf, key, spawn, tier, wKey, isMystic, true, a);
            if (match.preparation.stage(l, ally)) match.allyKeys.add(key);
        }

        String sideTag = match.rule.freeForAll ? "ffa" : "foe";
        for (int i = 0; i < match.rule.foes; i++) {
            String key = FIGHTER_PREFIX + sideTag + ":" + match.playerId + ":" + match.round + ":" + i;
            int dx = match.rule.foes == 1 ? 0 : (i - (match.rule.foes - 1) / 2) * 7;
            int dz = match.rule.freeForAll && i == 2 ? 0 : -11;
            BlockPos spawn = Settlements.nearby(l, match.arenaCenter.offset(dx, 0, dz), 4);
            if (spawn == null) spawn = match.arenaCenter.offset(0, 0, -8);
            boolean isMystic = mysticHeavy && (i == 0 || match.rule == Rule.MYSTIC_OPEN);
            CityFighter cf = cityPool.get((cursor++) % cityPool.size());
            Folk foe = createArenaNpc(l, match, cf, key, spawn, tier, wKey, isMystic, false, i);
            if (match.preparation.stage(l, foe)) match.foeKeys.add(key);
        }
    }

    private static Folk createArenaNpc(ServerLevel l, ActiveMatch match, CityFighter cf, String key, BlockPos spawn,
                                       int tier, String wKey, boolean isMystic, boolean ally, int slot) {
        HarborStyle st = cf.style() == HarborStyle.WILD ? HarborStyle.NEUTRAL : cf.style();
        long id = l.random.nextLong() & Long.MAX_VALUE;

        var npc = new Folk(Folk.TYPE.get(), l);
        npc.key = key;
        npc.site = match.site;
        npc.home = match.arenaCenter;
        npc.order = match.arenaCenter;
        npc.customTitle = ally ? "比武搭档" : (isMystic || cf.mystic() ? "比武非凡选手" : "比武选手");
        boolean ranged = wKey.equals("archery") || wKey.equals("firearm") || (match.rule == Rule.SQUAD_3V3 && slot == 2);
        int branch = ranged ? 2 : (wKey.equals("sword_shield") ? 0 : 1);
        npc.dress(Folk.Job.GUARD, st, cf.name(), Math.max(tier, cf.tier()), branch, id);

        ItemStack main = wKey.equals("boarding")
            ? Arsenal.applyQuality(new ItemStack(Arsenal.NAVAL_CUTLASS.get()), Arsenal.Quality.FINE)
            : Arsenal.arenaWeapon(ranged ? (slot % 2 == 0 ? "archery" : "firearm") : wKey, l.random);
        npc.setItemSlot(EquipmentSlot.MAINHAND, main);
        npc.setItemSlot(EquipmentSlot.OFFHAND, wKey.equals("sword_shield") ? new ItemStack(Items.SHIELD) : ItemStack.EMPTY);

        boolean actualMystic = isMystic || cf.mystic();
        if (actualMystic) {
            npc.mystic = true;
            npc.mysticPath = cf.mystic() ? cf.pathIdx() : Arcana.orthodoxPathFor(st, id);
            npc.mysticTier = Math.max(cf.mysticTier(), match.round >= 4 ? 2 : 1);
            npc.applyMysticPassives();
        }
        String prefix = ally ? "§a[搭档] " : (match.rule.freeForAll ? "§c[混战] " : (actualMystic ? "§d★非凡对手 · " : "§e[对手] "));
        String suffix = actualMystic ? " (" + Arcana.PATHS[npc.mysticPath].name() + ")" : "";
        npc.setCustomName(Component.literal(prefix + cf.name() + suffix));
        npc.setCustomNameVisible(true);

        double hp = 15.0 + match.round * 4.5 + (actualMystic ? 3.5 : 0.0) + (match.rule.foes >= 3 ? -2.0 : 0.0);
        npc.getAttribute(Attributes.MAX_HEALTH).setBaseValue(Math.max(14.0, hp));
        npc.setHealth((float) Math.max(14.0, hp));
        npc.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5, 0, 0);
        return npc;
    }

    // ==================== TICK LOOP ====================

    private static ServerPlayer resolveActivePlayer(ServerLevel l, UUID uid, java.lang.ref.WeakReference<ServerPlayer> ref) {
        var p = l.getPlayerByUUID(uid);
        if (p instanceof ServerPlayer sp) return sp;
        var cached = ref == null ? null : ref.get();
        if (cached instanceof net.neoforged.neoforge.common.util.FakePlayer && cached.isAlive() && !cached.isRemoved()) {
            return cached;
        }
        return null;
    }

    static void tickPreparations(ServerLevel l) {
        var data = get(l);
        for (var match : data.matches.values()) {
            if (match.preparation == null) continue;
            var player = resolveActivePlayer(l, match.playerId, match.playerRef);
            if (player == null || !player.isAlive()
                || player.blockPosition().distSqr(match.arenaCenter) > ARENA_RADIUS * ARENA_RADIUS) continue;
            String startMessage = match.brawl ? "乱战开始！" : "第 " + match.round + "/" + TOTAL_ROUNDS + " 轮开始！";
            if (match.preparation.update(l, player, match.arenaCenter, startMessage, true)) {
                match.preparation = null;
                match.roundStartTick = l.getGameTime();
            }
        }
        for (var session : data.betSessions.values()) {
            if (!session.watching || session.preparation == null) continue;
            var player = resolveActivePlayer(l, session.playerId, session.playerRef);
            int watchLimit = ARENA_RADIUS + 14;
            if (player == null || !player.isAlive()
                || player.blockPosition().distSqr(session.arenaCenter) > watchLimit * watchLimit) continue;
            if (session.preparation.update(l, player, session.arenaCenter, "比武开始！", false)) {
                session.preparation = null;
                session.watchStartTick = l.getGameTime();
            }
        }
    }

    static void tick(ServerLevel l, Map<String, Folk> live, Set<String> active) {
        var data = get(l);
        long now = l.getGameTime();
        if (now % 200 == 0) {
            var chart = WorldChart.of(l.getSeed());
            for (var p : l.players()) {
                var site = chart.at(p.getBlockX(), p.getBlockZ());
                if (site != null && !site.resource()) {
                    data.ensureBoard(l, site);
                }
            }
        }
        // 1. Tick active player fights (Random Brawl & Formal Tournament)
        if (!data.matches.isEmpty()) {
            for (var uid : new ArrayList<>(data.matches.keySet())) {
                var match = data.matches.get(uid);
                var sp = resolveActivePlayer(l, uid, match.playerRef);
                if (sp == null || !sp.isAlive() || sp.isRemoved()) {
                    data.finishMatch(l, null, match, false, "离线退赛");
                    continue;
                }
                if (sp.blockPosition().distSqr(match.arenaCenter) > ARENA_RADIUS * ARENA_RADIUS) {
                    data.finishMatch(l, sp, match, false, "离开擂台范围");
                    continue;
                }
                if (match.preparation != null) {
                    active.addAll(match.foeKeys);
                    active.addAll(match.allyKeys);
                    continue;
                }
                if (now - match.roundStartTick > ROUND_TIMEOUT_TICKS) {
                    data.finishMatch(l, sp, match, false, "超时判负");
                    continue;
                }
                var aliveFoeList = new ArrayList<Folk>();
                for (var fk : match.foeKeys) {
                    var f = live.get(fk);
                    if (f != null && f.isAlive()) {
                        active.add(fk);
                        aliveFoeList.add(f);
                    }
                }
                boolean ffa = match.brawl || match.rule.freeForAll;
                for (var f : aliveFoeList) {
                    if (ffa) {
                        if (f.getTarget() == null || !f.getTarget().isAlive() || now % 35 == 0) {
                            LivingEntity best = sp;
                            double bestD = f.distanceToSqr(sp);
                            for (var other : aliveFoeList) {
                                if (other == f) continue;
                                double d = f.distanceToSqr(other);
                                if (d < bestD) { bestD = d; best = other; }
                            }
                            f.setTarget(best);
                        }
                    } else if (f.getTarget() == null || !f.getTarget().isAlive()) {
                        f.setTarget(sp);
                    }
                }
                Folk firstAliveFoe = aliveFoeList.isEmpty() ? null : aliveFoeList.getFirst();
                for (var ak : match.allyKeys) {
                    var ally = live.get(ak);
                    if (ally != null && ally.isAlive()) {
                        active.add(ak);
                        if ((ally.getTarget() == null || !ally.getTarget().isAlive()) && firstAliveFoe != null) {
                            ally.setTarget(firstAliveFoe);
                        }
                    }
                }
                if (aliveFoeList.isEmpty()) {
                    if (match.brawl) {
                        data.finishMatch(l, sp, match, true, "乱战称雄");
                    } else {
                        match.playerScore += 35 + match.round * 15;
                        if (match.round >= TOTAL_ROUNDS) {
                            data.finishMatch(l, sp, match, true, "夺得桂冠！");
                        } else {
                            match.round++;
                            if (match.rule.gearProfile.equals("rotating_melee") || match.rule.gearProfile.equals("ranged_mix")) {
                                clearIssuedGear(sp, match);
                                issueArenaGear(sp, match, l.random);
                            }
                            spawnRoundContestants(l, sp, match);
                            l.sendParticles(ParticleTypes.HAPPY_VILLAGER, sp.getX(), sp.getY() + 1.2, sp.getZ(), 12, 0.5, 0.5, 0.5, 0.05);
                            l.playSound(null, sp.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.9f, 1.2f);
                            Campaign.msg(sp, "胜出！晋级第 " + match.round + "/" + TOTAL_ROUNDS + " 轮。");
                        }
                    }
                }
            }
        }

        // 2. Tick live watched betting bouts
        if (!data.betSessions.isEmpty()) {
            for (var uid : new ArrayList<>(data.betSessions.keySet())) {
                var s = data.betSessions.get(uid);
                var sp = resolveActivePlayer(l, uid, s.playerRef);
                if (sp == null || !sp.isAlive() || sp.isRemoved()) {
                    if (s.watching) {
                        int win = simulateBetBoutNumerically(l, s);
                        data.settleBetBout(l, null, s, win, false);
                    }
                    discardBetFighters(l, s);
                    data.betSessions.remove(uid);
                    continue;
                }
                if (!s.watching) continue;
                int watchLimit = ARENA_RADIUS + 14;
                if (sp.blockPosition().distSqr(s.arenaCenter) > watchLimit * watchLimit) {
                    int win = simulateBetBoutNumerically(l, s);
                    Campaign.msg(sp, "你离开了观战看台范围，本场对决已自动按数值结算。");
                    data.settleBetBout(l, sp, s, win, false);
                    continue;
                }
                if (s.preparation != null) {
                    s.liveSideKeys.values().forEach(active::addAll);
                    continue;
                }
                if (now - s.watchStartTick > ROUND_TIMEOUT_TICKS) {
                    int win = simulateBetBoutNumerically(l, s);
                    data.settleBetBout(l, sp, s, win, false);
                    continue;
                }
                var aliveBySide = new LinkedHashMap<Integer, List<Folk>>();
                for (var e : s.liveSideKeys.entrySet()) {
                    var list = new ArrayList<Folk>();
                    for (var k : e.getValue()) {
                        var f = live.get(k);
                        if (f != null && f.isAlive()) {
                            active.add(k);
                            list.add(f);
                        }
                    }
                    if (!list.isEmpty()) aliveBySide.put(e.getKey(), list);
                }
                if (aliveBySide.size() <= 1) {
                    int winSide = aliveBySide.isEmpty() ? simulateBetBoutNumerically(l, s) : aliveBySide.keySet().iterator().next();
                    data.settleBetBout(l, sp, s, winSide, true);
                    continue;
                }
                // Keep watched NPC fighters briskly engaged with nearest opposing side
                for (var e : aliveBySide.entrySet()) {
                    int mySide = e.getKey();
                    for (var f : e.getValue()) {
                        if (f.getTarget() == null || !f.getTarget().isAlive() || now % 30 == 0) {
                            Folk best = null;
                            double bestD = Double.POSITIVE_INFINITY;
                            for (var oe : aliveBySide.entrySet()) {
                                if (oe.getKey() == mySide) continue;
                                for (var enemy : oe.getValue()) {
                                    double d = f.distanceToSqr(enemy);
                                    if (d < bestD) { bestD = d; best = enemy; }
                                }
                            }
                            if (best != null) f.setTarget(best);
                        }
                    }
                }
            }
        }
    }

    // ==================== P0 ESCROW PERSISTENCE & PLAYER/SERVER LIFECYCLE SAFETY ====================

    private CompoundTag escrowGearMap() { return Campaign.section(root, "escrowGear"); }
    private CompoundTag escrowStakeMap() { return Campaign.section(root, "escrowStake"); }

    private void saveEscrowGear(ServerLevel l, UUID uid, int slot, ItemStack main, ItemStack off) {
        var entry = new CompoundTag();
        entry.putInt("slot", slot);
        if (!main.isEmpty()) entry.put("main", main.saveOptional(l.registryAccess()));
        if (!off.isEmpty()) entry.put("off", off.saveOptional(l.registryAccess()));
        escrowGearMap().put(uid.toString(), entry);
        setDirty();
    }

    private void clearEscrowGear(UUID uid) {
        if (escrowGearMap().contains(uid.toString())) {
            escrowGearMap().remove(uid.toString());
            setDirty();
        }
    }

    private void saveEscrowStake(UUID uid, int amount) {
        if (amount <= 0) { clearEscrowStake(uid); return; }
        escrowStakeMap().putInt(uid.toString(), amount);
        setDirty();
    }

    private void clearEscrowStake(UUID uid) {
        if (escrowStakeMap().contains(uid.toString())) {
            escrowStakeMap().remove(uid.toString());
            setDirty();
        }
    }

    /** Restores any confiscated formal-tournament weapons or unsettled bet stakes saved across logout/crash/restart! */
    static boolean recoverEscrowFor(ServerPlayer p) {
        if (p == null) return false;
        var overworld = p.server.overworld();
        if (!(overworld.getChunkSource().getGenerator() instanceof IslandGenerator)) return false;
        var data = get(overworld);
        if (data.matches.containsKey(p.getUUID()) || data.betSessions.containsKey(p.getUUID())) return false;
        String uidKey = p.getUUID().toString();
        boolean recovered = false;

        var gMap = data.escrowGearMap();
        if (gMap.contains(uidKey, Tag.TAG_COMPOUND)) {
            var entry = gMap.getCompound(uidKey);
            // Strip any leftover temporary [比武配发] / arch_arena_loan items first
            for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
                var st = p.getInventory().getItem(i);
                if (isArenaLoan(st)) {
                    p.getInventory().setItem(i, ItemStack.EMPTY);
                }
            }
            if (isArenaLoan(p.getOffhandItem())) {
                p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            }
            int slot = Math.clamp(entry.getInt("slot"), 0, 8);
            if (entry.contains("main", Tag.TAG_COMPOUND)) {
                ItemStack main = ItemStack.parseOptional(overworld.registryAccess(), entry.getCompound("main"));
                if (!main.isEmpty()) {
                    if (p.getInventory().getItem(slot).isEmpty()) p.getInventory().setItem(slot, main);
                    else if (!p.addItem(main)) p.drop(main, false);
                }
            }
            if (entry.contains("off", Tag.TAG_COMPOUND)) {
                ItemStack off = ItemStack.parseOptional(overworld.registryAccess(), entry.getCompound("off"));
                if (!off.isEmpty()) {
                    if (p.getOffhandItem().isEmpty()) p.setItemSlot(EquipmentSlot.OFFHAND, off);
                    else if (!p.addItem(off)) p.drop(off, false);
                }
            }
            gMap.remove(uidKey);
            data.setDirty();
            Campaign.msg(p, "⚖ 检测到上次比武异常中断，已自动清除临时配发武器并归还你的自备武器！");
            recovered = true;
        }

        var sMap = data.escrowStakeMap();
        int stake = sMap.getInt(uidKey);
        if (stake > 0) {
            var camp = Campaign.get(overworld);
            Campaign.inc(camp.hero(p.getUUID()), "silver", stake);
            camp.setDirty();
            sMap.remove(uidKey);
            data.setDirty();
            Campaign.msg(p, "⚖ 已退还上次赌斗异常中断的未结算押注 " + stake + " 银！");
            recovered = true;
        }
        return recovered;
    }

    static void onPlayerLogin(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) recoverEscrowFor(p);
    }

    static void onPlayerLogout(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        cleanupPlayerSession(p, "离线退赛");
    }

    static void onPlayerChangedDimension(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        cleanupPlayerSession(p, "跨维度离开擂台");
    }

    static void onServerStopping(net.neoforged.neoforge.event.server.ServerStoppingEvent e) {
        var overworld = e.getServer().overworld();
        if (!(overworld.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var data = get(overworld);
        for (var uid : new ArrayList<>(data.matches.keySet())) {
            var m = data.matches.get(uid);
            var sp = resolveActivePlayer(overworld, uid, m.playerRef);
            data.finishMatch(overworld, sp, m, false, "服务器关闭中止");
        }
        for (var uid : new ArrayList<>(data.betSessions.keySet())) {
            var s = data.betSessions.get(uid);
            if (!s.watching && s.stakeSilver > 0) {
                var camp = Campaign.get(overworld);
                Campaign.inc(camp.hero(uid), "silver", s.stakeSilver);
                camp.setDirty();
                data.clearEscrowStake(uid);
            } else if (s.watching) {
                int win = simulateBetBoutNumerically(overworld, s);
                data.settleBetBout(overworld, resolveActivePlayer(overworld, uid, s.playerRef), s, win, false);
            }
            discardBetFighters(overworld, s);
            data.betSessions.remove(uid);
        }
    }

    private static void cleanupPlayerSession(ServerPlayer p, String reason) {
        var overworld = p.server.overworld();
        if (!(overworld.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var data = get(overworld);
        var m = data.matches.get(p.getUUID());
        if (m != null) data.finishMatch(overworld, p, m, false, reason);
        var s = data.betSessions.get(p.getUUID());
        if (s != null) {
            if (s.watching) {
                int win = simulateBetBoutNumerically(overworld, s);
                data.settleBetBout(overworld, p, s, win, false);
            } else if (s.stakeSilver > 0) {
                var camp = Campaign.get(overworld);
                Campaign.inc(camp.hero(p.getUUID()), "silver", s.stakeSilver);
                camp.setDirty();
                data.clearEscrowStake(p.getUUID());
            }
            data.lockBetCycleIfProgressed(overworld, s);
            discardBetFighters(overworld, s);
            data.betSessions.remove(p.getUUID());
        }
    }

    private static boolean preparing(Tournaments data, Entity entity) {
        if (entity instanceof Folk fighter) return isArenaFighter(fighter) && fighter.isNoAi();
        if (entity instanceof ServerPlayer player) {
            var match = data.matches.get(player.getUUID());
            return match != null && match.preparation != null;
        }
        return false;
    }

    static void onPreparationDamage(LivingIncomingDamageEvent event) {
        if (!(event.getEntity().level() instanceof ServerLevel level)
            || !(level.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var data = get(level);
        if (preparing(data, event.getSource().getEntity()) || (preparing(data, event.getEntity())
            && !event.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY))) {
            event.setCanceled(true);
        }
    }

    static void onDamage(LivingDamageEvent.Pre e) {
        if (!(e.getEntity().level() instanceof ServerLevel l)) return;
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var data = get(l);
        // Protect live watched-bet fighters from player interference (no rigging bets!)
        if (e.getEntity() instanceof Folk victim && victim.key.startsWith(FIGHTER_PREFIX + "bet:")) {
            var attacker = e.getSource().getEntity();
            ServerPlayer meddler = attacker instanceof ServerPlayer sp ? sp
                : (attacker instanceof Folk af && af.captain != null ? l.getServer().getPlayerList().getPlayer(af.captain) : null);
            if (meddler != null) {
                e.setNewDamage(0f);
                Campaign.msg(meddler, "观战赌斗期间严禁干扰场上选手！");
                return;
            }
        }
        if (!(e.getEntity() instanceof ServerPlayer sp)) return;
        // Protect spectating player from any stray AoE/DOT damage ONLY while near the arena spectator perch
        var bet = data.betSessions.get(sp.getUUID());
        int watchLimit = ARENA_RADIUS + 14;
        if (bet != null && bet.watching && sp.blockPosition().distSqr(bet.arenaCenter) <= watchLimit * watchLimit
            && !e.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            e.setNewDamage(0f);
            sp.clearFire();
            return;
        }
        var match = data.matches.get(sp.getUUID());
        if (match == null) return;
        if (sp.getHealth() - e.getNewDamage() <= 1.0f) {
            e.setNewDamage(0f);
            sp.setHealth(sp.getMaxHealth());
            sp.clearFire();
            sp.removeEffect(net.minecraft.world.effect.MobEffects.POISON);
            sp.removeEffect(net.minecraft.world.effect.MobEffects.WITHER);
            sp.fallDistance = 0f;
            data.finishMatch(l, sp, match, false, "力竭倒地");
        }
    }

    static boolean onFighterKilled(ServerLevel l, Folk f) {
        if (!isArenaFighter(f)) return false;
        String[] parts = f.key.split(":");
        if (parts.length >= 3) {
            try {
                UUID uid = UUID.fromString(parts[2]);
                var match = get(l).matches.get(uid);
                if (match != null && !parts[1].equals("ally")) {
                    match.defeatedNames.add(f.person);
                }
            } catch (IllegalArgumentException ignored) {}
        }
        return true;
    }

    private void finishMatch(ServerLevel l, ServerPlayer sp, ActiveMatch match, boolean champion, String reason) {
        matches.remove(match.playerId);
        for (var f : Folk.ALL_LIVE) {
            if (f.level() == l && f.isAddedToLevel() && !f.isRemoved()
                && (match.foeKeys.contains(f.key) || match.allyKeys.contains(f.key))) {
                f.discard();
            }
        }

        // Mode 1: Random Brawl settlement -> win gives silver ONLY, loss has ZERO penalty!
        if (match.brawl) {
            if (sp != null) {
                sp.setHealth(sp.getMaxHealth());
                if (champion) {
                    var camp = Campaign.get(l);
                    var h = camp.hero(sp.getUUID());
                    Campaign.inc(h, "silver", match.brawlPrizeSilver);
                    camp.setDirty();
                    l.playSound(null, sp.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.9f, 1.15f);
                    Campaign.msg(sp, "🏆 六人随机乱战你活到了最后！获赏 +" + match.brawlPrizeSilver + " 银！");
                } else {
                    Campaign.msg(sp, "⚔ 六人随机乱战结束（" + reason + "），无任何惩罚，随时可再来一场！");
                }
            }
            return;
        }

        // Mode 2A: Formal Tournament settlement
        if (sp != null) {
            restorePlayerGear(sp, match);
            clearEscrowGear(match.playerId);
        }

        // Prevent abnormal Round-1 exits (ring-escape, logout, arrest, shutdown) from awarding free Top-10 weapons/prizes
        boolean earlyAbandon = !champion && match.round == 1 && match.playerScore == 0
            && (reason.contains("离开") || reason.contains("离线") || reason.contains("入狱") || reason.contains("关闭"));
        if (earlyAbandon) {
            var board = resolveBackgroundInternal(l, match.site, match.cycle, null, -1, 0);
            board.putLong("playerJoinedCycle_" + match.playerId, match.cycle);
            setDirty();
            if (sp != null) {
                sp.setHealth(sp.getMaxHealth());
                Campaign.msg(sp, "⚖ 本届比武首轮未胜即退赛（" + reason + "），自备武器已归还，无名次奖金与兵器奖励。");
            }
            return;
        }

        int rank;
        if (champion) rank = 1;
        else rank = switch (match.round) {
            case 4 -> 2;
            case 3 -> 3 + l.random.nextInt(2);
            case 2 -> 5 + l.random.nextInt(3);
            default -> 8 + l.random.nextInt(3);
        };

        var board = resolveBackgroundInternal(l, match.site, match.cycle, sp, rank, match.playerScore);
        board.putLong("playerJoinedCycle_" + match.playerId, match.cycle);
        int prevBest = board.getInt("playerBestRank_" + match.playerId);
        if (prevBest <= 0 || rank < prevBest) board.putInt("playerBestRank_" + match.playerId, rank);
        setDirty();

        if (sp != null) {
            sp.setHealth(sp.getMaxHealth());
            int silver = prizeSilver(rank);
            int rep = rank == 1 ? 9 : rank == 2 ? 6 : rank == 3 ? 4 : rank <= 6 ? 2 : 1;
            var camp = Campaign.get(l);
            var h = camp.hero(sp.getUUID());
            Campaign.inc(h, "silver", silver);
            Campaign.inc(h, "rep", rep);
            if (rank <= 3) Campaign.addHonor(l, sp.getUUID(), rank == 1 ? 5 : 2);
            Campaign.addMorale(l, sp.getUUID(), rank == 1 ? 10 : 4);
            camp.setDirty();

            var q = prizeWeaponQuality(rank, l.random);
            ItemStack prizeWeapon = Arsenal.randomWeapon(l.random, prizeWeaponTier(rank), q);
            String prizeName = prizeWeapon.getHoverName().getString();
            if (!sp.addItem(prizeWeapon)) sp.drop(prizeWeapon, false);

            l.playSound(null, sp.blockPosition(),
                rank == 1 ? SoundEvents.UI_TOAST_CHALLENGE_COMPLETE : SoundEvents.PLAYER_LEVELUP,
                SoundSource.PLAYERS, 0.9f, 1.05f);
            Campaign.msg(sp, "🏆 「" + match.site.name() + " · " + match.theme.label + "」正式比武结束（" + reason + "）！获得第 " + rank + " 名："
                + "+" + silver + "银、+" + rep + "声望，并获赠「" + q.label + " · " + prizeName + "」！");
            if (rank <= 3) {
                Campaign.msg(sp, "★ 你荣登前三甲！前往码头司仪处可招揽本届十强中的非凡者加入战团！");
            }
        }
    }

    static int route(ServerPlayer p, String[] a) {
        if (a.length < 2) return 0;
        var l = p.serverLevel();
        var chart = WorldChart.of(l.getSeed());
        var data = get(l);
        switch (a[1]) {
            case "open" -> {
                Site site = a.length >= 3 ? findSite(chart, a[2]) : chart.at(p.getBlockX(), p.getBlockZ());
                openBoard(p, site);
                return 1;
            }
            case "brawl" -> {
                Site site = a.length >= 3 ? findSite(chart, a[2]) : chart.at(p.getBlockX(), p.getBlockZ());
                return joinRandomBrawl(p, site) ? 1 : 0;
            }
            case "join" -> {
                Site site = a.length >= 3 ? findSite(chart, a[2]) : chart.at(p.getBlockX(), p.getBlockZ());
                return joinTournament(p, site) ? 1 : 0;
            }
            case "bet_open" -> {
                Site site = a.length >= 3 ? findSite(chart, a[2]) : chart.at(p.getBlockX(), p.getBlockZ());
                return openBetting(p, site) ? 1 : 0;
            }
            case "bet_stake" -> {
                if (a.length < 4) return 0;
                try {
                    return placeBetStake(p, Integer.parseInt(a[2]), Integer.parseInt(a[3])) ? 1 : 0;
                } catch (NumberFormatException ex) { return 0; }
            }
            case "bet_watch" -> {
                return startWatchBetBout(p) ? 1 : 0;
            }
            case "bet_skip" -> {
                return skipBetBout(p) ? 1 : 0;
            }
            case "bet_leave" -> {
                return leaveBetSession(p) ? 1 : 0;
            }
            case "forfeit" -> {
                var match = data.matches.get(p.getUUID());
                if (match == null) {
                    Campaign.msg(p, "当前没有进行中的比武。");
                    return 0;
                }
                data.finishMatch(l, p, match, false, "主动弃权");
                return 1;
            }
            case "recruit" -> {
                if (a.length < 4) return 0;
                Site site = findSite(chart, a[2]);
                if (site == null) return 0;
                int slot = Integer.parseInt(a[3]);
                var board = data.ensureBoard(l, site);
                if (board.getBoolean("mysticRecruited")) {
                    Campaign.msg(p, "本届十强非凡者已被招揽。");
                    return 0;
                }
                int best = board.getInt("playerBestRank_" + p.getUUID());
                if (best <= 0 || best > 3) {
                    Campaign.msg(p, "需在本港正式比武夺得前三名方可招揽十强非凡者。");
                    return 0;
                }
                var top10 = board.getList("top10", Tag.TAG_COMPOUND);
                if (slot < 0 || slot >= top10.size()) return 0;
                var row = top10.getCompound(slot);
                if (!row.getBoolean("mystic") || row.getBoolean("isPlayer")) return 0;
                var camp = Campaign.get(l);
                var h = camp.hero(p.getUUID());
                if (Campaign.mysticCount(h) >= Campaign.mysticCap(h)) {
                    Campaign.msg(p, "非凡者上限已满（" + Campaign.mysticCount(h) + "/" + Campaign.mysticCap(h) + "），提升声望可扩容。");
                    return 0;
                }
                int reputation=Reputation.mysticRequirement(row.getInt("mysticTier"),0);
                if(!p.isCreative() && h.getInt("rep")<reputation){
                    Campaign.msg(p,"招揽这名十强非凡者需要 "+reputation+" 点声望。");
                    return 0;
                }
                if (!Campaign.pay(p, h, 460)) return 0;
                HarborStyle st = HarborStyle.values()[Math.clamp(row.getInt("style"), 0, HarborStyle.values().length - 1)];
                if (Campaign.recruitTournamentMystic(l, p, st, row.getString("name"),
                        row.getInt("path"), Math.max(1, row.getInt("mysticTier")), site.name() + "比武十强")) {
                    board.putBoolean("mysticRecruited", true);
                    data.setDirty();
                    Campaign.msg(p, "★ 比武十强非凡者「" + row.getString("name") + "」已宣誓加入你的战团！");
                    openBoard(p, site);
                    return 1;
                }
                return 0;
            }
            default -> { return 0; }
        }
    }

    private static Site findSite(WorldChart chart, String key) {
        for (var s : chart.capitals) if (s.key().equals(key)) return s;
        for (var s : chart.towns) if (s.key().equals(key)) return s;
        return null;
    }
}
