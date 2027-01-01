package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * Deterministic archipelago exploration hazards, sparse wide-range resource points & trial realms:
 * - Submerged Reef Shoals (kind=0): shallow rocky coral spires that ground deep-draft ships moving fast.
 * - Underwater Shipwrecks (kind=1): submerged timber wrecks with salvage treasure chests.
 * - Wild Island Treasure Ruins (kind=2): weathered stone shrines hidden on wild resource islands.
 * - Ocean Trial Realms (kind=5): sunken sea-shrine trial arenas in open water with diverse abyssal/sea monsters.
 * - Uninhabited Island Trial Realms (kind=6): ancient labyrinth trial ruins on frontier uninhabited islands.
 */
final class Reefs {
    static final int CELL = 384; // 2.3.0 Wider, sparser open-sea resource & trial point spacing!
    static final int KIND_OCEAN_TRIAL = 5;
    static final int KIND_FRONTIER_TRIAL = 6;

    record Feature(int x, int z, int kind, int radius) {
        String key() { return kind + ":" + x + ":" + z; }
        boolean isTrial() { return kind == KIND_OCEAN_TRIAL || kind == KIND_FRONTIER_TRIAL; }
        int trialStyle() {
            return Math.floorMod(SeaTerrain.mix(0x55aa33L, x, z), 3);
        }
        String label() {
            return switch (kind) {
                case 0 -> "暗礁浅滩";
                case 1 -> "海底沉船遗骸";
                case KIND_OCEAN_TRIAL -> switch (trialStyle()) {
                    case 1 -> "海洋试炼秘境 · 黑石沉渊堡";
                    case 2 -> "海洋试炼秘境 · 珊瑚星环坛";
                    default -> "海洋试炼秘境 · 海晶古神殿";
                };
                case KIND_FRONTIER_TRIAL -> switch (trialStyle()) {
                    case 1 -> "无人岛试炼秘境 · 沙海阶坛";
                    case 2 -> "无人岛试炼秘境 · 玄岩秘塔";
                    default -> "无人岛试炼秘境 · 苔石迷宫";
                };
                default -> "荒岛藏宝遗迹";
            };
        }
    }

    /** Deterministic sparse open-sea feature (reef, shipwreck, or ocean trial realm) per 384x384 cell. */
    static Feature seaFeature(long seed, WorldChart chart, int cx, int cz) {
        long h = SeaTerrain.mix(seed ^ 0x517cc1b727220a95L, cx, cz);
        int roll = Math.floorMod(h, 100);
        if (roll >= 46) return null; // 22% reefs, 12% shipwrecks, 12% Ocean Trial Realms, 54% open water
        int fx = cx * CELL + 64 + Math.floorMod(h >>> 8, CELL - 128);
        int fz = cz * CELL + 64 + Math.floorMod(h >>> 18, CELL - 128);
        // Never intrude into any island, town, capital, harbor approach, or shipyard clearance
        if (chart.at(fx, fz) != null) return null;
        if (chart.nearestPort(fx, fz, 280) != null) return null;
        if (chart.yardAt(fx, fz, 52) != null) return null;
        int kind = roll < 22 ? 0 : roll < 34 ? 1 : KIND_OCEAN_TRIAL;
        int radius = kind == 0 ? 10 + Math.floorMod(h >>> 28, 7) : kind == KIND_OCEAN_TRIAL ? 14 : 7;
        return new Feature(fx, fz, kind, radius);
    }

    /** 2.3.0 Deterministic Trial Realm placed on uninhabited frontier islands (clear of central colony build zone). */
    static Feature frontierTrial(long seed, WorldChart.Site site) {
        if (site == null || !site.frontier()) return null;
        long h = SeaTerrain.mix(seed ^ 0x7a2f4c19e31b5d09L, site.x(), site.z());
        // 5 of 6 frontier islands (or every island with roll < 84) host a rich Ancient Trial Ruin!
        if (Math.floorMod(h, 100) >= 84) return null;
        int signX = (h & 1) == 0 ? 1 : -1;
        int wx = site.x() + signX * 48;
        int wz = site.z() - 42;
        return new Feature(wx, wz, KIND_FRONTIER_TRIAL, 13);
    }

    /** Deterministic treasure ruin placed on wild hillside of a resource island. */
    static Feature islandTreasure(long seed, WorldChart.Site site) {
        if (site == null || !site.resource()) return null;
        long h = SeaTerrain.mix(seed ^ 0x9e3779b97f4a7c15L, site.x(), site.z());
        if (Math.floorMod(h, 100) >= 65) return null; // 65% of resource islands hold a hidden ruin
        for (int tries = 0; tries < 12; tries++) {
            long t = SeaTerrain.mix(h, tries, 71);
            int lx = -62 + Math.floorMod(t, 125);
            int lz = -62 + Math.floorMod(t >>> 12, 105);
            if (Math.hypot(lx, lz) < 34 || Math.hypot(lx, lz) > 74) continue;
            int wx = site.x() + site.rotateX(lx, lz);
            int wz = site.z() + site.rotateZ(lx, lz);
            if (Habitat.wild(site, wx, wz)) return new Feature(wx, wz, 2, 5);
        }
        return null;
    }

    /** Fast reef lookup for ship grounding checks. */
    static Feature reefAt(long seed, WorldChart chart, int x, int z) {
        int cx = Math.floorDiv(x, CELL), cz = Math.floorDiv(z, CELL);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                var f = seaFeature(seed, chart, cx + dx, cz + dz);
                if (f != null && f.kind == 0) {
                    int rx = x - f.x, rz = z - f.z;
                    if (rx * rx + rz * rz <= f.radius * f.radius) return f;
                }
            }
        }
        return null;
    }

    /** Locate all features near (x, z) within radius (for Sea Compass & 2D Sea Chart). */
    static List<Feature> nearby(long seed, WorldChart chart, int x, int z, int radius) {
        var out = new ArrayList<Feature>();
        int minCx = Math.floorDiv(x - radius, CELL), maxCx = Math.floorDiv(x + radius, CELL);
        int minCz = Math.floorDiv(z - radius, CELL), maxCz = Math.floorDiv(z + radius, CELL);
        double r2 = (double) radius * radius;
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var f = seaFeature(seed, chart, cx, cz);
                if (f != null && dist2(f.x, f.z, x, z) <= r2) out.add(f);
            }
        }
        for (var res : chart.resources) {
            if (dist2(res.x(), res.z(), x, z) <= (radius + 90.0) * (radius + 90.0)) {
                var f = islandTreasure(seed, res);
                if (f != null && dist2(f.x, f.z, x, z) <= r2) out.add(f);
            }
        }
        for (var fr : chart.frontiers) {
            if (dist2(fr.x(), fr.z(), x, z) <= (radius + 110.0) * (radius + 110.0)) {
                var f = frontierTrial(seed, fr);
                if (f != null && dist2(f.x, f.z, x, z) <= r2) out.add(f);
            }
        }
        out.sort(Comparator.comparingDouble(f -> dist2(f.x, f.z, x, z)));
        return out;
    }

    static Feature nearest(long seed, WorldChart chart, int x, int z, int radius, int filterKind) {
        for (var f : nearby(seed, chart, x, z, radius)) {
            if (filterKind < 0 || f.kind == filterKind) return f;
        }
        return null;
    }

    private static double dist2(int ax, int az, int bx, int bz) {
        double dx = ax - bx, dz = az - bz;
        return dx * dx + dz * dz;
    }

    /** Chunk-generation placement hook called inside Habitat.grow. */
    static void generate(ChunkAccess chunk, long seed) {
        var cp = chunk.getPos();
        int x0 = cp.getMinBlockX(), z0 = cp.getMinBlockZ();
        int x1 = x0 + 15, z1 = z0 + 15;
        var chart = WorldChart.of(seed);

        int minCx = Math.floorDiv(x0 - 20, CELL), maxCx = Math.floorDiv(x1 + 20, CELL);
        int minCz = Math.floorDiv(z0 - 20, CELL), maxCz = Math.floorDiv(z1 + 20, CELL);
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                var f = seaFeature(seed, chart, cx, cz);
                if (f == null) continue;
                if (f.x + f.radius < x0 || f.x - f.radius > x1 || f.z + f.radius < z0 || f.z - f.radius > z1) continue;
                if (f.kind == 0) buildReef(chunk, seed, f, x0, z0);
                else if (f.kind == KIND_OCEAN_TRIAL) buildOceanTrial(chunk, f, x0, z0);
                else buildShipwreck(chunk, f, x0, z0);
            }
        }

        // Check resource island ruin or uninhabited frontier island trial realm!
        var site = chart.at(x0 + 8, z0 + 8);
        if (site != null && site.resource()) {
            var ruin = islandTreasure(seed, site);
            if (ruin != null && ruin.x + 5 >= x0 && ruin.x - 5 <= x1 && ruin.z + 5 >= z0 && ruin.z - 5 <= z1) {
                buildRuin(chunk, ruin, x0, z0);
            }
        } else if (site != null && site.frontier()) {
            var trial = frontierTrial(seed, site);
            if (trial != null && trial.x + trial.radius >= x0 && trial.x - trial.radius <= x1
                && trial.z + trial.radius >= z0 && trial.z - trial.radius <= z1) {
                buildFrontierTrial(chunk, trial, x0, z0);
            }
        }
    }

    /** 2.13.0 Multi-theme 2-tier Ocean Trial Realm (3 distinct architectural styles + sunken underwater sub-chamber y=55..60!). */
    private static void buildOceanTrial(ChunkAccess chunk, Feature f, int x0, int z0) {
        int deckY = IslandLayout.SEA_LEVEL;
        int subY = 55;
        int style = f.trialStyle();
        var mainBlock = style == 1 ? Blocks.POLISHED_BLACKSTONE_BRICKS : style == 2 ? Blocks.PRISMARINE_BRICKS : Blocks.DARK_PRISMARINE;
        var trimBlock = style == 1 ? Blocks.CRYING_OBSIDIAN : style == 2 ? Blocks.BRAIN_CORAL_BLOCK : Blocks.PRISMARINE_BRICKS;
        var floorBlock = style == 1 ? Blocks.DEEPSLATE_BRICKS : style == 2 ? Blocks.PRISMARINE : Blocks.DEEPSLATE_TILES;
        var wallBlock = style == 1 ? Blocks.POLISHED_BLACKSTONE_BRICK_WALL : Blocks.PRISMARINE_WALL;
        var glowBlock = style == 1 ? Blocks.SHROOMLIGHT : Blocks.SEA_LANTERN;
        var spireTop = style == 1 ? Blocks.MAGMA_BLOCK : Blocks.AMETHYST_BLOCK;

        for (int dx = -14; dx <= 14; dx++) {
            for (int dz = -14; dz <= 14; dz++) {
                int wx = f.x + dx, wz = f.z + dz;
                if (wx < x0 || wx > x0 + 15 || wz < z0 || wz > z0 + 15) continue;
                int ax = Math.abs(dx), az = Math.abs(dz);
                if (ax + az > 20) continue;
                boolean rim = ax == 14 || az == 14 || ax + az == 20;
                boolean innerPool = style == 2
                    ? (ax >= 3 && az >= 3 && ax <= 10 && az <= 10)
                    : (ax >= 4 && ax <= 9 && az >= 4 && az <= 9);
                // Sunken underwater lower sanctum (y = 55..60) with water-filled perimeter & air-pocket central vault!
                if (ax <= 8 && az <= 8) {
                    chunk.setBlockState(new BlockPos(wx, subY, wz), mainBlock.defaultBlockState(), false);
                    boolean subWall = (ax == 8 || az == 8) && !(ax <= 1 || az <= 1);
                    for (int y = subY + 1; y <= deckY - 2; y++) {
                        if (subWall) {
                            chunk.setBlockState(new BlockPos(wx, y, wz), (y == subY + 3 ? glowBlock : mainBlock).defaultBlockState(), false);
                        } else if (ax <= 5 && az <= 5) {
                            chunk.setBlockState(new BlockPos(wx, y, wz), Blocks.WATER.defaultBlockState(), false);
                        }
                    }
                }
                if (rim || (ax <= 2 && az <= 2)) {
                    for (int y = subY; y <= deckY; y++) {
                        chunk.setBlockState(new BlockPos(wx, y, wz),
                            (y == deckY ? mainBlock : trimBlock).defaultBlockState(), false);
                    }
                } else {
                    chunk.setBlockState(new BlockPos(wx, deckY - 1, wz), mainBlock.defaultBlockState(), false);
                    chunk.setBlockState(new BlockPos(wx, deckY, wz),
                        (innerPool ? Blocks.WATER : ((ax + az) % 3 == 0 ? trimBlock : floorBlock)).defaultBlockState(), false);
                }
                // Style-specific upper battlements / cross-bridges / concentric rings
                if (rim && (ax + az) % 3 == 0 && !(ax <= 2 || az <= 2)) {
                    chunk.setBlockState(new BlockPos(wx, deckY + 1, wz), wallBlock.defaultBlockState(), false);
                    if (style == 1 && (ax + az) % 6 == 0) {
                        chunk.setBlockState(new BlockPos(wx, deckY + 2, wz), wallBlock.defaultBlockState(), false);
                    }
                }
                if (style == 1 && ((ax == 6 && az <= 6) || (az == 6 && ax <= 6)) && (ax > 2 && az > 2)) {
                    chunk.setBlockState(new BlockPos(wx, deckY + 1, wz), mainBlock.defaultBlockState(), false);
                }
                // Four tall corner obelisks / spires
                if (ax == 10 && az == 10) {
                    int h = style == 2 ? 8 : 6;
                    for (int y = deckY + 1; y <= deckY + h; y++) {
                        chunk.setBlockState(new BlockPos(wx, y, wz),
                            (y == deckY + h - 1 ? glowBlock : y == deckY + h ? spireTop : mainBlock).defaultBlockState(), false);
                    }
                }
            }
        }
        // Central elevated Trial Altar + Gilded Blackstone + Main Chest + Sunken Bonus Chest below!
        if (f.x >= x0 && f.x <= x0 + 15 && f.z >= z0 && f.z <= z0 + 15) {
            chunk.setBlockState(new BlockPos(f.x, deckY + 1, f.z), Blocks.GILDED_BLACKSTONE.defaultBlockState(), false);
            chunk.setBlockState(new BlockPos(f.x, deckY + 2, f.z), Blocks.CHEST.defaultBlockState(), false);
            chunk.setBlockState(new BlockPos(f.x, subY + 1, f.z), Blocks.GILDED_BLACKSTONE.defaultBlockState(), false);
            chunk.setBlockState(new BlockPos(f.x, subY + 2, f.z), Blocks.CHEST.defaultBlockState(), false);
        }
    }

    /** 2.13.0 Multi-theme 2-tier Uninhabited Frontier Island Trial Realm (3 styles + underground crypt vault!). */
    private static void buildFrontierTrial(ChunkAccess chunk, Feature f, int x0, int z0) {
        int baseY = IslandLayout.PLAZA_Y;
        int cryptY = baseY - 6;
        int style = f.trialStyle();
        var floorA = style == 1 ? Blocks.CUT_SANDSTONE : style == 2 ? Blocks.POLISHED_BLACKSTONE_BRICKS : Blocks.STONE_BRICKS;
        var floorB = style == 1 ? Blocks.RED_SANDSTONE : style == 2 ? Blocks.DEEPSLATE_BRICKS : Blocks.MOSSY_STONE_BRICKS;
        var mazeBlock = style == 1 ? Blocks.CHISELED_SANDSTONE : style == 2 ? Blocks.POLISHED_BLACKSTONE : Blocks.DEEPSLATE_BRICKS;
        var pillarBlock = style == 1 ? Blocks.CHISELED_RED_SANDSTONE : style == 2 ? Blocks.PURPUR_PILLAR : Blocks.CHISELED_STONE_BRICKS;
        var lampBlock = style == 1 ? Blocks.LANTERN : Blocks.SOUL_LANTERN;

        for (int dx = -14; dx <= 14; dx++) {
            for (int dz = -14; dz <= 14; dz++) {
                int wx = f.x + dx, wz = f.z + dz;
                if (wx < x0 || wx > x0 + 15 || wz < z0 || wz > z0 + 15) continue;
                int ax = Math.abs(dx), az = Math.abs(dz);
                if (ax + az > 21) continue;

                // Subterranean Crypt Chamber (y = baseY - 6 .. baseY - 1) beneath the central trial courtyard!
                if (ax <= 8 && az <= 8) {
                    chunk.setBlockState(new BlockPos(wx, cryptY, wz), floorA.defaultBlockState(), false);
                    boolean cWall = ax == 8 || az == 8;
                    for (int y = cryptY + 1; y <= baseY - 1; y++) {
                        if (cWall) {
                            chunk.setBlockState(new BlockPos(wx, y, wz), floorB.defaultBlockState(), false);
                        } else if (ax == 4 && az == 4) {
                            chunk.setBlockState(new BlockPos(wx, y, wz), (y == cryptY + 3 ? lampBlock : pillarBlock).defaultBlockState(), false);
                        } else {
                            chunk.setBlockState(new BlockPos(wx, y, wz), Blocks.AIR.defaultBlockState(), false);
                        }
                    }
                }
                // Descending access shaft on the South edge (dx = 0..1, dz = 6..10) into the underground crypt!
                boolean stairShaft = (dx == 0 || dx == 1) && dz >= 5 && dz <= 10;
                if (stairShaft) {
                    int stepY = baseY - (11 - dz);
                    for (int y = stepY + 1; y <= baseY + 4; y++) {
                        chunk.setBlockState(new BlockPos(wx, y, wz), Blocks.AIR.defaultBlockState(), false);
                    }
                    chunk.setBlockState(new BlockPos(wx, stepY, wz), floorB.defaultBlockState(), false);
                    continue;
                }

                chunk.setBlockState(new BlockPos(wx, baseY, wz),
                    ((ax + az) % 4 == 0 ? floorB : floorA).defaultBlockState(), false);
                for (int y = baseY + 1; y <= baseY + 9; y++) {
                    chunk.setBlockState(new BlockPos(wx, y, wz), Blocks.AIR.defaultBlockState(), false);
                }

                boolean outerWall = (ax == 14 || az == 14) && ax > 2 && az > 2;
                boolean midMaze = (ax == 9 && az >= 2 && az <= 11 && az != 6) || (az == 9 && ax >= 2 && ax <= 11 && ax != 6);
                boolean innerMaze = (ax == 5 && az >= 2 && az <= 7 && az != 4) || (az == 5 && ax >= 2 && ax <= 7 && ax != 4);
                if (outerWall) {
                    int wh = (style == 1 ? 2 : 3) + ((ax * 3 + az) & 1);
                    for (int y = baseY + 1; y <= baseY + wh; y++) {
                        chunk.setBlockState(new BlockPos(wx, y, wz), (y == baseY + wh ? floorB : floorA).defaultBlockState(), false);
                    }
                } else if (midMaze || innerMaze) {
                    int mh = style == 1 && innerMaze ? 4 : 3;
                    for (int y = baseY + 1; y <= baseY + mh; y++) {
                        chunk.setBlockState(new BlockPos(wx, y, wz), mazeBlock.defaultBlockState(), false);
                    }
                }
                if (ax == 11 && az == 11) {
                    int th = style == 2 ? 7 : 5;
                    for (int y = baseY + 1; y <= baseY + th; y++) {
                        chunk.setBlockState(new BlockPos(wx, y, wz),
                            (y == baseY + th ? lampBlock : y == baseY + th - 1 ? Blocks.AMETHYST_BLOCK : pillarBlock).defaultBlockState(), false);
                    }
                }
                if (ax <= 2 && az <= 2) {
                    chunk.setBlockState(new BlockPos(wx, baseY + 1, wz), Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState(), false);
                }
            }
        }
        if (f.x >= x0 && f.x <= x0 + 15 && f.z >= z0 && f.z <= z0 + 15) {
            chunk.setBlockState(new BlockPos(f.x, baseY + 1, f.z), Blocks.GILDED_BLACKSTONE.defaultBlockState(), false);
            chunk.setBlockState(new BlockPos(f.x, baseY + 2, f.z), Blocks.CHEST.defaultBlockState(), false);
            chunk.setBlockState(new BlockPos(f.x, cryptY + 1, f.z), Blocks.GILDED_BLACKSTONE.defaultBlockState(), false);
            chunk.setBlockState(new BlockPos(f.x, cryptY + 2, f.z), Blocks.CHEST.defaultBlockState(), false);
        }
    }

    private static void buildReef(ChunkAccess chunk, long seed, Feature f, int x0, int z0) {
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int wx = x0 + lx, wz = z0 + lz;
                double d = Math.hypot(wx - f.x, wz - f.z);
                if (d > f.radius) continue;
                long h = SeaTerrain.mix(seed ^ 4111, wx, wz);
                double falloff = 1.0 - d / f.radius;
                int topY = 55 + (int) Math.round(falloff * 7.5 + (Math.floorMod(h, 5) - 2) * 0.65);
                topY = Math.clamp(topY, 54, 63);
                int floorY = Math.max(40, chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, wx, wz));
                for (int y = floorY; y <= topY; y++) {
                    var pos = new BlockPos(wx, y, wz);
                    var b = (y == topY && topY >= 62 && Math.floorMod(h >>> 4, 6) == 0) ? Blocks.MOSSY_COBBLESTONE
                        : (y == topY && Math.floorMod(h >>> 6, 4) == 0) ? Blocks.BRAIN_CORAL_BLOCK
                        : (Math.floorMod(h >>> 8, 3) == 0) ? Blocks.PRISMARINE : Blocks.COBBLESTONE;
                    chunk.setBlockState(pos, b.defaultBlockState(), false);
                }
                if (d < 2.2 && Math.floorMod(h >>> 12, 3) == 0) {
                    chunk.setBlockState(new BlockPos(wx, Math.min(topY, 61), wz), Blocks.MAGMA_BLOCK.defaultBlockState(), false);
                }
            }
        }
    }

    private static void buildShipwreck(ChunkAccess chunk, Feature f, int x0, int z0) {
        int baseY = 48;
        for (int dx = -6; dx <= 6; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                int wx = f.x + dx, wz = f.z + dz;
                if (wx < x0 || wx > x0 + 15 || wz < z0 || wz > z0 + 15) continue;
                int absZ = Math.abs(dz);
                boolean hull = absZ == 3 && Math.abs(dx) <= 4 || Math.abs(dx) == 5 && absZ <= 2 || absZ <= 2 && Math.abs(dx) <= 5;
                if (!hull) continue;
                chunk.setBlockState(new BlockPos(wx, baseY, wz), Blocks.DARK_OAK_PLANKS.defaultBlockState(), false);
                if (absZ == 3 || Math.abs(dx) == 5) {
                    chunk.setBlockState(new BlockPos(wx, baseY + 1, wz), Blocks.SPRUCE_PLANKS.defaultBlockState(), false);
                    if (dx % 2 == 0) chunk.setBlockState(new BlockPos(wx, baseY + 2, wz), Blocks.DARK_OAK_LOG.defaultBlockState(), false);
                }
            }
        }
        // Center mast stub + sea lantern beacon + treasure chest on gilded pedestal
        if (f.x >= x0 && f.x <= x0 + 15 && f.z >= z0 && f.z <= z0 + 15) {
            for (int k = 1; k <= 5; k++) {
                chunk.setBlockState(new BlockPos(f.x, baseY + k, f.z), Blocks.DARK_OAK_LOG.defaultBlockState(), false);
            }
            chunk.setBlockState(new BlockPos(f.x, baseY + 6, f.z), Blocks.SEA_LANTERN.defaultBlockState(), false);
        }
        int cx = f.x + 2, cz = f.z;
        if (cx >= x0 && cx <= x0 + 15 && cz >= z0 && cz <= z0 + 15) {
            chunk.setBlockState(new BlockPos(cx, baseY, cz), Blocks.GILDED_BLACKSTONE.defaultBlockState(), false);
            chunk.setBlockState(new BlockPos(cx, baseY + 1, cz), Blocks.CHEST.defaultBlockState(), false);
        }
    }

    private static void buildRuin(ChunkAccess chunk, Feature f, int x0, int z0) {
        if (f.x < x0 || f.x > x0 + 15 || f.z < z0 || f.z > z0 + 15) return;
        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, f.x, f.z) + 1;
        if (y < 66 || y > 105) return;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                int wx = f.x + dx, wz = f.z + dz;
                if (wx < x0 || wx > x0 + 15 || wz < z0 || wz > z0 + 15) continue;
                chunk.setBlockState(new BlockPos(wx, y - 1, wz),
                    (Math.abs(dx) == 2 || Math.abs(dz) == 2) ? Blocks.MOSSY_STONE_BRICKS.defaultBlockState() : Blocks.STONE_BRICKS.defaultBlockState(), false);
                if (Math.abs(dx) == 2 && Math.abs(dz) == 2) {
                    chunk.setBlockState(new BlockPos(wx, y, wz), Blocks.STONE_BRICK_WALL.defaultBlockState(), false);
                    chunk.setBlockState(new BlockPos(wx, y + 1, wz), Blocks.STONE_BRICK_WALL.defaultBlockState(), false);
                    chunk.setBlockState(new BlockPos(wx, y + 2, wz), Blocks.LANTERN.defaultBlockState(), false);
                }
            }
        }
        chunk.setBlockState(new BlockPos(f.x, y - 1, f.z), Blocks.GILDED_BLACKSTONE.defaultBlockState(), false);
        chunk.setBlockState(new BlockPos(f.x, y, f.z), Blocks.CHEST.defaultBlockState(), false);
    }

    /** Called during Navigation.sail to apply grounding hazard on deep-draft ships speeding over reefs. */
    static void checkGrounding(ServerLevel l, Keel s, double speed) {
        long now = l.getGameTime();
        if ((now + s.id) % 20 != 0 || Math.abs(speed) < 0.45 || now - s.tag.getLong("lastReef") < 80) return;
        int draft = Math.max(2, s.tag.getInt("seaDepth"));
        if (draft <= 3) return; // Shallow-draft dinghies, skiffs, catamarans pass reefs safely!
        var q = s.position();
        var reef = reefAt(l.getSeed(), WorldChart.of(l.getSeed()), (int) Math.floor(q.x), (int) Math.floor(q.z));
        if (reef == null) return;

        ServerPlayer owner = s.tag.hasUUID("owner") ? l.getServer().getPlayerList().getPlayer(s.tag.getUUID("owner")) : null;
        if (owner != null) {
            int seamanship = Arcana.stat(Campaign.get(l).hero(owner.getUUID()), "seamanship");
            boolean hasCompass = owner.getInventory().countItem(Relics.SEA_COMPASS.get()) > 0;
            if ((seamanship >= 5 || hasCompass) && l.random.nextInt(100) < (hasCompass ? 65 : 40)) {
                s.tag.putLong("lastReef", now);
                Campaign.msg(owner, "瞭望预警：航线下方探测到暗礁浅滩，领航及时规避了触礁风险！");
                return;
            }
        }
        s.tag.putLong("lastReef", now);
        s.tag.putInt("flood", Math.min(20, s.tag.getInt("flood") + 1));
        s.tag.putInt("hp", Math.max(10, s.tag.getInt("hp") - 4));
        l.playSound(null, BlockPos.containing(q), SoundEvents.WOOD_BREAK, SoundSource.BLOCKS, 1.3f, 0.55f);
        if (owner != null) {
            Campaign.msg(owner, "触礁警报！深吃水舰船「" + s.name() + "」高速擦撞暗礁，船体轻微渗水（浅吃水船或收帆低速可安全通过）。");
        }
        Campaign.get(l).setDirty();
    }

    /** Player right-clicks a shipwreck or island ruin chest to claim archival treasure & broadcast telegraph. */
    static void interact(PlayerInteractEvent.RightClickBlock e) {
        if (!(e.getLevel() instanceof ServerLevel l) || !(e.getEntity() instanceof ServerPlayer p)) return;
        if (!(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        var pos = e.getPos();
        if (!l.getBlockState(pos).is(Blocks.CHEST) || !l.getBlockState(pos.below()).is(Blocks.GILDED_BLACKSTONE)) return;
        var chart = WorldChart.of(l.getSeed());
        var near = nearby(l.getSeed(), chart, pos.getX(), pos.getZ(), 16);
        Feature hit = null;
        for (var f : near) if (f.kind != 0) { hit = f; break; }
        if (hit == null) return;
        boolean subChamber = hit.isTrial() && (hit.kind == KIND_OCEAN_TRIAL
            ? pos.getY() < IslandLayout.SEA_LEVEL
            : pos.getY() <= l.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ()) - 4);
        if (claimTreasure(l, p, hit, subChamber)) {
            e.setCanceled(true);
        }
    }

    /** Claims a shipwreck/island treasure once per world, awarding silver, loot, possible Relic, and telegraph. */
    static boolean claimTreasure(ServerLevel l, ServerPlayer p, Feature f) {
        return claimTreasure(l, p, f, false);
    }

    static boolean claimTreasure(ServerLevel l, ServerPlayer p, Feature f, boolean subChamber) {
        if (f == null || f.kind == 0) return false;
        var d = Campaign.get(l);
        var claimed = Campaign.section(d.root, "treasures");
        String claimKey = subChamber ? (f.key() + ":sub") : f.key();
        if (claimed.getBoolean(claimKey)) return false;
        claimed.putBoolean(claimKey, true);

        var h = d.hero(p.getUUID());
        int silver = (subChamber ? 360 : f.isTrial() ? 420 : f.kind == 1 ? 220 : 180)
            + l.random.nextInt(f.isTrial() ? 240 : 140);
        int repGain = f.isTrial() ? (subChamber ? 6 : 8) : 4;
        Campaign.inc(h, "silver", silver);
        Campaign.inc(h, "rep", repGain);
        Campaign.addHonor(l, p.getUUID(), f.isTrial() ? 6 : 3);

        // Vanilla treasure items
        ItemStack gold = new ItemStack(Items.GOLD_INGOT, (f.isTrial() ? 8 : 4) + l.random.nextInt(5));
        ItemStack emeralds = new ItemStack(Items.EMERALD, (f.isTrial() ? 6 : 3) + l.random.nextInt(4));
        if (!p.addItem(gold)) p.drop(gold, false);
        if (!p.addItem(emeralds)) p.drop(emeralds, false);
        if (f.isTrial()) {
            ItemStack shard = new ItemStack(OccultItems.ESSENCE_SHARD.get(), (subChamber ? 4 : 3) + l.random.nextInt(3));
            if (!p.addItem(shard)) p.drop(shard, false);
        }
        // 2.15.1 Trial realms & ocean treasures drop strictly native regional occult materials!
        var region = OccultItems.regionAt(l, new BlockPos(f.x, IslandLayout.SEA_LEVEL, f.z));
        Item regMat = OccultItems.pickRegionalMaterial(l.getSeed(), region, l.random, subChamber || f.isTrial());
        ItemStack regStack = new ItemStack(regMat, (f.isTrial() ? 2 : 1) + l.random.nextInt(subChamber ? 3 : 2));
        if (!p.addItem(regStack)) p.drop(regStack, false);

        String relicNote = "";
        if (l.random.nextInt(100) < (subChamber ? 85 : f.isTrial() ? 80 : 55)) {
            ItemStack relic = Relics.randomRelic(l.random);
            if (!p.addItem(relic)) p.drop(relic, false);
            relicNote = "，并寻获非凡法宝「" + relic.getHoverName().getString() + "」";
        }

        String label = subChamber ? (f.label() + " · 深层密室") : f.label();
        d.setDirty();
        l.playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.9f, 1.05f);
        Campaign.msg(p, "发掘" + label + "！获得 " + silver + " 银币、金锭与绿宝石、名望 +" + repGain + relicNote + "！");
        Exchange.onTreasureClaimed(l, p, label, f.x, f.z, silver);
        return true;
    }
}
