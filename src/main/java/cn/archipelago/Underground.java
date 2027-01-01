package cn.archipelago;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.util.RandomSource;
import java.util.List;
import cn.archipelago.WorldChart.Site;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import static net.minecraft.world.level.block.Blocks.*;

final class Underground {
    enum Kind { NONE, MINE, RUIN }
    enum Theme { MINE_SHAFT, SUNKEN_CATACOMB, SANDSTONE_TOMB, ASTRAL_VAULT }

    static final String SITE_TAG = "dungeonSite";
    private static final int FLOOR = 29;
    private static final int DEEP_FLOOR = 24;
    private static final int ABYSS_FLOOR = 17;
    private static final int HALL_X = 14, HALL_Z = -23;
    private static final int TURN_X = 6;
    private static final int RADIUS = 128;
    private static final int WARDEN = 5;
    private static final int HIGH_PRIEST = 18;
    static final int REFRESH_INTERVAL = 5 * 24000;
    static final String POCKET_TAG = "dungeonPocket";
    private static final int[] SPAWN_ORDER={11,14,12,13,4,8,2,6,0,5,9,15,1,10,3,7};
    private static final int[] VAULT_GUARDS={2,6,4,8,11,11,12,13};

    static Theme themeOf(Site site) {
        if (site == null || kindOf(site) == Kind.NONE) return Theme.SUNKEN_CATACOMB;
        return switch (site.style()) {
            case NORTHERN, FOUNDRY, WINDMILL -> Theme.MINE_SHAFT;
            case SAFFRON, SOUTHERN -> Theme.SANDSTONE_TOMB;
            case SAKURA, LAGOON -> Theme.SUNKEN_CATACOMB;
            default -> Theme.ASTRAL_VAULT;
        };
    }

    static Kind kindOf(Site site) {
        if (site == null || site.resource()) return Kind.NONE;
        if (!site.capital() && Math.floorMod(SeaTerrain.mix(0x51a9d3L, site.x(), site.z()), 10) >= 4)
            return Kind.NONE;
        return switch (site.style()) {
            case NORTHERN, FOUNDRY, WINDMILL -> Kind.MINE;
            case NEUTRAL, CORSAIR, ASTRAL -> site.capital() ? Kind.NONE : Kind.RUIN;
            default -> Kind.RUIN;
        };
    }

    private static int entranceX(Site site) { return site.capital() ? -42 : 0; }
    private static int entranceZ(Site site) { return site.capital() ? -182 : -52; }
    private static int surfaceFloor(Site site) { return site.capital() ? IslandLayout.PLAZA_Y : 74; }

    private static BlockPos world(Site site, int x, int y, int z) {
        int dx = entranceX(site) + x, dz = entranceZ(site) + z;
        return new BlockPos(site.x() + site.rotateX(dx, dz), y, site.z() + site.rotateZ(dx, dz));
    }

    static BlockPos entrance(Site site) {
        return world(site, 0, surfaceFloor(site) + 1, 0);
    }

    static BlockPos sanctum(Site site) {
        return world(site, HALL_X, FLOOR + 1, HALL_Z);
    }

    static List<BlockPos> spawnPoints(Site site) {
        if (kindOf(site) == Kind.NONE) return List.of();
        // 2.13.0 16 spread-out spawn points across 3 vertical tiers: Main Hall, West/East Wings, Deep Boss Arena & Abyssal Crypt Labyrinth!
        return List.of(
            world(site, 14, FLOOR + 1, -16),      // 0: Grand Hall South
            world(site, 14, FLOOR + 1, -24),      // 1: Grand Hall Center
            world(site, 5, FLOOR + 1, -23),       // 2: West Corridor
            world(site, -3, FLOOR + 1, -23),      // 3: West Pillared Chamber
            world(site, -11, FLOOR + 1, -23),     // 4: Far-West Vault
            world(site, -3, FLOOR + 1, -32),      // 5: West North-Loop Gallery
            world(site, 23, FLOOR + 1, -23),      // 6: East Corridor
            world(site, 32, FLOOR + 1, -23),      // 7: East Cistern / Foundry Hall
            world(site, 38, FLOOR + 1, -23),      // 8: Far-East Supply Vault
            world(site, 32, FLOOR + 1, -32),      // 9: East North-Loop Gallery
            world(site, 8, DEEP_FLOOR + 1, -41),  // 10: Deep Boss Arena West
            world(site, 14, DEEP_FLOOR + 1, -42), // 11: Deep Boss Altar (Warden / High Priest!)
            world(site, 5, ABYSS_FLOOR + 1, -23), // 12: Abyssal Crypt West Bay
            world(site, 23, ABYSS_FLOOR + 1, -23),// 13: Abyssal Crypt East Bay
            world(site, 14, ABYSS_FLOOR + 1, -24),// 14: Abyssal Labyrinth Center Sanctum
            world(site, 14, ABYSS_FLOOR + 1, -19) // 15: Abyssal South Antechamber
        );
    }

    static boolean reservesSurface(Site site, int x, int z, int margin) {
        return kindOf(site) != Kind.NONE && Math.abs(x - entranceX(site)) <= 3 + margin
            && z >= entranceZ(site) - 5 - margin && z <= entranceZ(site) + 4 + margin;
    }

    static void build(HarborPlan p) {
        Site site = p.site;
        Theme theme = themeOf(site);
        boolean mine = kindOf(site) == Kind.MINE;
        Block stone = switch (theme) {
            case MINE_SHAFT -> DEEPSLATE_BRICKS;
            case SANDSTONE_TOMB -> CUT_SANDSTONE;
            case ASTRAL_VAULT -> POLISHED_BLACKSTONE_BRICKS;
            default -> STONE_BRICKS;
        };
        Block stairs = switch (theme) {
            case MINE_SHAFT -> DEEPSLATE_BRICK_STAIRS;
            case SANDSTONE_TOMB -> SANDSTONE_STAIRS;
            case ASTRAL_VAULT -> POLISHED_BLACKSTONE_BRICK_STAIRS;
            default -> STONE_BRICK_STAIRS;
        };
        int top = surfaceFloor(site);
        int first = (top - FLOOR + 1) / 2;
        int second = top - FLOOR - first;
        int turnY = top - first;
        int bottomZ = -first + second;
        p.at(entranceX(site), entranceZ(site), Direction.SOUTH);
        p.elevation = -IslandLayout.PLAZA_Y;

        // 2.13.0 3-tier multi-theme subterranean complex (~58x68 footprint down to ABYSS_FLOOR y=18!)
        for (boolean carve : new boolean[]{false, true}) {
            for (int i = 0; i < first; i++)
                stairSlice(p, 0, top - i, -1 - i, Direction.SOUTH, stone, stairs, carve);
            // Upper Turn Landing + Guard Antechamber
            room(p, -1, -first - 3, TURN_X + 1, -first - 1, turnY, 4, stone, carve);
            room(p, -8, -first - 5, -1, -first + 1, turnY, 4, stone, carve);
            for (int i = 0; i < second; i++)
                stairSlice(p, TURN_X, turnY - i, -first + i, Direction.NORTH, stone, stairs, carve);
            room(p, TURN_X - 1, bottomZ, HALL_X + 1, bottomZ + 2, FLOOR, 4, stone, carve);
            room(p, HALL_X - 1, -16, HALL_X + 1, bottomZ + 2, FLOOR, 4, stone, carve);

            // Grand Central Sanctum Hall (y = 29, 15x19x7)
            room(p, 7, -32, 21, -14, FLOOR, 7, stone, carve);

            // West Wing: Corridor -> Pillared Catacomb -> Far-West Vault + North Bypass Loop
            room(p, 1, -25, 7, -21, FLOOR, 5, stone, carve);
            room(p, -7, -29, 1, -17, FLOOR, 5, stone, carve);
            room(p, -14, -25, -7, -21, FLOOR, 5, stone, carve);
            room(p, -5, -36, -1, -29, FLOOR, 4, stone, carve);
            room(p, -5, -39, 5, -36, FLOOR, 4, stone, carve);

            // East Wing: Corridor -> Flooded Cistern / Foundry -> Far-East Vault + North Bypass Loop
            room(p, 21, -25, 27, -21, FLOOR, 5, stone, carve);
            room(p, 27, -29, 37, -17, FLOOR, 6, stone, carve);
            room(p, 37, -25, 40, -21, FLOOR, 5, stone, carve);
            room(p, 30, -36, 34, -29, FLOOR, 4, stone, carve);
            room(p, 23, -39, 34, -36, FLOOR, 4, stone, carve);

            room(p, 4, -47, 24, -37, DEEP_FLOOR, 8, stone, carve);
            for (int i = 0; i < FLOOR - DEEP_FLOOR; i++) {
                stairSlice(p, HALL_X, FLOOR - i, -33 - i, Direction.SOUTH, stone, stairs, carve);
            }
            for (int i = 0; i < FLOOR - DEEP_FLOOR; i++) {
                if (carve) {
                    p.fill(5 + i, FLOOR - i + 1, -39, 5 + i, FLOOR - i + 4, -37, AIR);
                    p.fill(23 - i, FLOOR - i + 1, -39, 23 - i, FLOOR - i + 4, -37, AIR);
                    for (int zz = -39; zz <= -37; zz++) {
                        p.step(5 + i, FLOOR - i, zz, stairs, Direction.WEST, false);
                        p.step(23 - i, FLOOR - i, zz, stairs, Direction.EAST, false);
                    }
                } else {
                    p.fill(4 + i, FLOOR - i - 1, -40, 6 + i, FLOOR - i + 5, -36, stone);
                    p.fill(22 - i, FLOOR - i - 1, -40, 24 - i, FLOOR - i + 5, -36, stone);
                }
            }

            // 2.13.0 Tier 3 Abyssal Descent (DEEP_FLOOR 24 -> ABYSS_FLOOR 17): Twin flanking stairs fold south beneath Grand Hall into 3-Bay Labyrinth Crypt!
            for (int i = 0; i < DEEP_FLOOR - ABYSS_FLOOR; i++) {
                stairSlice(p, 8, DEEP_FLOOR - i, -36 + i, Direction.NORTH, stone, stairs, carve);
                stairSlice(p, 20, DEEP_FLOOR - i, -36 + i, Direction.NORTH, stone, stairs, carve);
            }
            room(p, 1, -29, 27, -17, ABYSS_FLOOR, 5, stone, carve);
        }
        for (int i = 3; i < first; i += 5) hangingLantern(p, -1, top - i + 4, -1 - i, mine);
        for (int i = 3; i < second; i += 5) hangingLantern(p, TURN_X + 1, turnY - i + 4, -first + i, mine);
        wallLantern(p, 3, turnY + 2, -first - 3, stone, mine);
        wallLantern(p, -5, turnY + 2, -first - 4, stone, mine);
        p.set(-7, turnY + 1, -first - 2, mine ? CHISELED_TUFF : CHISELED_STONE_BRICKS);
        p.set(-7, turnY + 1, -first, mine ? BARREL : CHISELED_STONE_BRICKS);
        wallLantern(p, 10, FLOOR + 2, bottomZ, stone, mine);
        for (int z = -13; z <= bottomZ; z += 5)
            hangingLantern(p, HALL_X + 1, FLOOR + 4, z, mine);

        decorateHall(p, theme, mine);
        decorateWingsAndBoss(p, theme, mine);
        decorateAbyssCrypt(p, theme, mine);
        for (BlockPos point : spawnPoints(site)) {
            int dx = point.getX() - site.x(), dz = point.getZ() - site.z();
            int floorY = point.getY() - 1;
            p.set(site.localX(dx, dz) - entranceX(site), floorY,
                site.localZ(dx, dz) - entranceZ(site), spawnFloor(mine));
            int x=site.localX(dx,dz)-entranceX(site), z=site.localZ(dx,dz)-entranceZ(site);
            p.fill(x,floorY+1,z,x,floorY+3,z,AIR);
        }
        pavilion(p, top, stone, mine);
        p.elevation = 0;
        p.at(0, 0, Direction.SOUTH);
    }

    private static void room(HarborPlan p, int x, int z, int endX, int endZ, int y,
                             int height, Block stone, boolean carve) {
        if (carve) p.fill(x, y + 1, z, endX, y + height, endZ, AIR);
        else p.fill(x - 1, y, z - 1, endX + 1, y + height + 1, endZ + 1, stone);
    }

    private static void stairSlice(HarborPlan p, int x, int y, int z, Direction up,
                                   Block stone, Block stairs, boolean carve) {
        if (carve) {
            p.fill(x - 1, y + 1, z, x + 1, y + 4, z, AIR);
            for (int i = x - 1; i <= x + 1; i++) p.step(i, y, z, stairs, up, false);
        } else p.fill(x - 2, y - 1, z, x + 2, y + 5, z, stone);
    }

    private static void wallLantern(HarborPlan p, int x, int y, int z, Block stone, boolean mine) {
        // Set the lantern on a corbel at the edge of the passage.
        p.set(x, y - 1, z, stone);
        p.set(x, y, z, mine ? LANTERN : SOUL_LANTERN);
    }

    private static void hangingLantern(HarborPlan p, int x, int y, int z, boolean mine) {
        p.set(x,y+1,z,mine ? STONE_BRICKS : DEEPSLATE_BRICKS);
        p.put(x, y, z, (mine ? LANTERN : SOUL_LANTERN).defaultBlockState()
            .setValue(LanternBlock.HANGING, true));
    }

    private static Block spawnFloor(boolean mine) {
        return mine ? POLISHED_ANDESITE : CHISELED_STONE_BRICKS;
    }

    private static void decorateHall(HarborPlan p, Theme theme, boolean mine) {
        int y = FLOOR;
        Block column = switch (theme) {
            case MINE_SHAFT -> STRIPPED_SPRUCE_LOG;
            case SANDSTONE_TOMB -> CHISELED_RED_SANDSTONE;
            case ASTRAL_VAULT -> PURPUR_PILLAR;
            default -> MOSSY_STONE_BRICKS;
        };
        Block cap = switch (theme) {
            case SANDSTONE_TOMB -> RED_SANDSTONE;
            case ASTRAL_VAULT -> AMETHYST_BLOCK;
            default -> CHISELED_STONE_BRICKS;
        };
        for (int z : new int[]{-16, -20, -26, -29}) {
            for (int x : new int[]{10, 18}) {
                p.fill(x, y + 1, z, x, y + 7, z, column);
                if (!mine) {
                    p.set(x, y + 1, z, cap);
                    p.set(x, y + 7, z, cap);
                }
            }
            p.fill(10, y + 7, z, 18, y + 7, z, column);
            hangingLantern(p, 14, y + 6, z, mine);
        }
        for (int x : new int[]{4, 24}) {
            p.set(x, y + 1, -25, CHEST);
            p.set(x, y + 1, -21, mine ? BARREL : (theme == Theme.SANDSTONE_TOMB ? GILDED_BLACKSTONE : LAPIS_BLOCK));
            p.set(x, y + 2, -21, mine ? LANTERN : SOUL_LANTERN);
        }
        if (mine) {
            Block[] ores = {IRON_ORE, COAL_ORE, COPPER_ORE, GOLD_ORE, DEEPSLATE_REDSTONE_ORE};
            for (int i = 0; i < ores.length; i++) {
                p.fill(3 + i, y + 1, -26, 3 + i, y + 2, -26, ores[i]);
                p.fill(21 + i, y + 1, -20, 21 + i, y + 2, -20, ores[i]);
            }
            for (int z = -13; z >= -30; z--) p.put(13, y + 1, z,
                RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH));
            p.set(16, y + 1, -29, SMITHING_TABLE);
            p.set(17, y + 1, -29, BARREL);
        } else {
            p.set(11, y + 1, -29, cap);
            p.set(11, y + 2, -29, theme == Theme.SANDSTONE_TOMB ? LANTERN : SOUL_LANTERN);
            p.set(17, y + 1, -29, cap);
            p.set(17, y + 2, -29, theme == Theme.SANDSTONE_TOMB ? LANTERN : SOUL_LANTERN);
        }
    }

    /** 2.13.0 Furnishes West Catacombs, East Flooded Cistern/Foundry, Loop Galleries & Deep Boss Sanctum per Theme. */
    private static void decorateWingsAndBoss(HarborPlan p, Theme theme, boolean mine) {
        int y = FLOOR;
        Block col = switch (theme) {
            case MINE_SHAFT -> STRIPPED_SPRUCE_LOG;
            case SANDSTONE_TOMB -> RED_SANDSTONE;
            case ASTRAL_VAULT -> POLISHED_BLACKSTONE_BRICKS;
            default -> MOSSY_STONE_BRICKS;
        };
        // West Pillared Chamber & Vault
        for (int x : new int[]{-5, -1}) for (int z : new int[]{-27, -19}) {
            p.fill(x, y + 1, z, x, y + 5, z, col);
        }
        hangingLantern(p, -3, y + 5, -23, mine);
        hangingLantern(p, -11, y + 5, -23, mine);
        p.set(-13, y + 1, -23, GILDED_BLACKSTONE);
        p.set(-13, y + 2, -23, CHEST);
        p.set(-13, y + 1, -21, mine ? BARREL : (theme == Theme.ASTRAL_VAULT ? AMETHYST_BLOCK : LAPIS_BLOCK));
        p.set(-13, y + 2, -21, mine ? LANTERN : SOUL_LANTERN);
        hangingLantern(p, -3, y + 4, -33, mine);

        // East Cistern / Foundry / Fire Trench Hall with central stone bridge
        Block trench = switch (theme) {
            case MINE_SHAFT, SANDSTONE_TOMB -> MAGMA_BLOCK;
            case ASTRAL_VAULT -> CRYING_OBSIDIAN;
            default -> WATER;
        };
        for (int z : new int[]{-28, -18}) {
            p.fill(28, y, z, 30, y, z, trench);
            p.fill(34, y, z, 36, y, z, trench);
        }
        for (int x : new int[]{29, 35}) for (int z : new int[]{-26, -20}) {
            p.fill(x, y + 1, z, x, y + 6, z, col);
            p.set(x, y + 2, z, (theme == Theme.SUNKEN_CATACOMB || theme == Theme.ASTRAL_VAULT) ? SEA_LANTERN : LANTERN);
        }
        hangingLantern(p, 32, y + 6, -23, mine);
        p.set(39, y + 1, -23, CHEST);
        p.set(39, y + 1, -24, mine ? BLAST_FURNACE : AMETHYST_BLOCK);
        p.set(39, y + 2, -24, mine ? LANTERN : SOUL_LANTERN);
        hangingLantern(p, 32, y + 4, -33, mine);

        // Deep North Boss Sanctum (y = DEEP_FLOOR = 24)
        int dy = DEEP_FLOOR;
        Block bossPillar = switch (theme) {
            case MINE_SHAFT -> DEEPSLATE_BRICKS;
            case SANDSTONE_TOMB -> CHISELED_RED_SANDSTONE;
            case ASTRAL_VAULT -> PURPUR_PILLAR;
            default -> DARK_PRISMARINE;
        };
        for (int x : new int[]{7, 11, 17, 21}) for (int z : new int[]{-45, -39}) {
            p.fill(x, dy + 1, z, x, dy + 8, z, bossPillar);
            p.set(x, dy + 4, z, mine || theme == Theme.SANDSTONE_TOMB ? LANTERN : SEA_LANTERN);
        }
        p.fill(12, dy + 1, -46, 16, dy + 1, -45, GILDED_BLACKSTONE);
        p.fill(14, dy + 2, -46, 14, dy + 4, -46, bossPillar);
        p.set(14, dy + 5, -46, (mine || theme == Theme.SANDSTONE_TOMB) ? GOLD_BLOCK : AMETHYST_BLOCK);
        p.set(12, dy + 2, -46, CHEST);
        p.set(16, dy + 2, -46, CHEST);
        p.set(13, dy + 2, -45, mine ? LANTERN : SOUL_LANTERN);
        p.set(15, dy + 2, -45, mine ? LANTERN : SOUL_LANTERN);
        hangingLantern(p, 14, dy + 7, -42, mine);
    }

    /** 2.13.0 Tier 3 Abyssal Crypt Labyrinth (y = ABYSS_FLOOR = 17, stacked beneath Grand Hall) with partitioned rooms & twin deep vaults! */
    private static void decorateAbyssCrypt(HarborPlan p, Theme theme, boolean mine) {
        int y = ABYSS_FLOOR;
        Block wall = switch (theme) {
            case MINE_SHAFT -> DEEPSLATE_TILES;
            case SANDSTONE_TOMB -> RED_SANDSTONE;
            case ASTRAL_VAULT -> POLISHED_BLACKSTONE_BRICKS;
            default -> DARK_PRISMARINE;
        };
        Block glow = (theme == Theme.SUNKEN_CATACOMB || theme == Theme.ASTRAL_VAULT) ? SEA_LANTERN : LANTERN;
        // Partition walls creating a 3-bay labyrinth with doorways (z = -24..-22 open passages)
        for (int x : new int[]{9, 19}) {
            p.fill(x, y + 1, -29, x, y + 5, -17, wall);
            p.fill(x, y + 1, -24, x, y + 3, -22, AIR); // Central archway doorway
            p.set(x, y + 4, -23, glow);
        }
        // Central rune dais & cover pillars
        p.fill(12, y, -25, 16, y, -21, theme == Theme.ASTRAL_VAULT ? CRYING_OBSIDIAN : GILDED_BLACKSTONE);
        for (int x : new int[]{11, 17}) for (int z : new int[]{-26, -20}) {
            p.fill(x, y + 1, z, x, y + 5, z, wall);
            p.set(x, y + 3, z, glow);
        }
        hangingLantern(p, 14, y + 4, -23, mine);
        hangingLantern(p, 5, y + 4, -23, mine);
        hangingLantern(p, 23, y + 4, -23, mine);

        // Twin Abyssal Secret Vaults (West & East ends of Tier 3!)
        p.set(2, y + 1, -23, GILDED_BLACKSTONE);
        p.set(2, y + 2, -23, CHEST);
        p.set(2, y + 1, -25, theme == Theme.ASTRAL_VAULT ? AMETHYST_BLOCK : GOLD_BLOCK);
        p.set(2, y + 2, -25, SOUL_LANTERN);

        p.set(26, y + 1, -23, GILDED_BLACKSTONE);
        p.set(26, y + 2, -23, CHEST);
        p.set(26, y + 1, -25, theme == Theme.ASTRAL_VAULT ? AMETHYST_BLOCK : GOLD_BLOCK);
        p.set(26, y + 2, -25, SOUL_LANTERN);
    }

    private static void pavilion(HarborPlan p, int y, Block stone, boolean mine) {
        p.fill(-2, y, 0, 2, y, 2, stone);
        p.fill(-1, y + 1, 0, 1, y + 4, 3, AIR);
        p.fill(-2, y + 1, -2, -2, y + 4, 2, mine ? STRIPPED_SPRUCE_LOG : MOSSY_STONE_BRICKS);
        p.fill(2, y + 1, -2, 2, y + 4, 2, mine ? STRIPPED_SPRUCE_LOG : MOSSY_STONE_BRICKS);
        p.fill(-2, y + 5, -2, 2, y + 5, 2, mine ? SPRUCE_PLANKS : CHISELED_STONE_BRICKS);
        for (int x : new int[]{-1, 1}) hangingLantern(p, x, y + 4, 2, mine);
        p.fill(-2, y + 6, 2, -2, y + 8, 2, SPRUCE_FENCE);
        p.fill(-1, y + 7, 2, 1, y + 8, 2, mine ? ORANGE_WOOL : PURPLE_WOOL);
        if (!p.site.capital()) {
            for (int x = -1; x <= 1; x++) {
                p.set(x, y - 1, 2, stone);
                p.set(x, y - 2, 3, stone);
                p.step(x, y - 1, 3, STONE_BRICK_STAIRS, Direction.NORTH, false);
            }
        }
    }

    static List<BlockPos> vaults(Site site){
        return List.of(world(site,4,30,-25),world(site,24,30,-25),world(site,-13,31,-23),
            world(site,39,30,-23),world(site,12,26,-46),world(site,16,26,-46),
            world(site,2,ABYSS_FLOOR+2,-23),world(site,26,ABYSS_FLOOR+2,-23));
    }
    static boolean vault(Site site,BlockPos pos){
        return pos.getY()<=31 && kindOf(site)!=Kind.NONE && vaults(site).contains(pos);
    }
    static BlockPos upperChest(Site site){
        int top=surfaceFloor(site), first=(top-FLOOR+1)/2;
        return world(site,-7,top-first+1,-first-2);
    }

    static void tick(ServerLevel level) {
        if(level.players().isEmpty())return;
        long now=WorldTime.now(level);
        for(Site site:WorldChart.of(level.getSeed()).ports()){
            if(kindOf(site)==Kind.NONE || !nearPlayer(level,entrance(site)) && !nearPlayer(level,sanctum(site)))continue;
            var hall=sanctum(site);
            var upper=upperChest(site);
            // Only remove untouched, generated treasure. Never destroy a converted storage chest.
            if(level.hasChunkAt(upper) && level.getBlockEntity(upper) instanceof ChestBlockEntity old
                    && BuiltInLootTables.BURIED_TREASURE.equals(old.getLootTable())){
                old.setLootTable(null);
                level.setBlock(upper,CHISELED_STONE_BRICKS.defaultBlockState(),3);
            }
            repairOldStair(level,site);
            refresh(level,site,now);
        }
    }

    private static void repairOldStair(ServerLevel l,Site site){
        var campaign=Campaign.get(l);
        var repaired=Campaign.section(campaign.root,"dungeonStairsV2");
        if(repaired.getBoolean(site.key()))return;
        for(int x=HALL_X-1;x<=HALL_X+1;x++){
            if(!l.hasChunkAt(world(site,x,DEEP_FLOOR+1,-37)) || !l.hasChunkAt(world(site,x,DEEP_FLOOR+2,-36)))return;
        }
        for(int x=HALL_X-1;x<=HALL_X+1;x++){
            var step=world(site,x,DEEP_FLOOR+1,-37);
            if(!l.isEmptyBlock(step))continue;
            var above=world(site,x,DEEP_FLOOR+2,-36);
            var stair=l.getBlockState(above);
            if(stair.getBlock() instanceof net.minecraft.world.level.block.StairBlock
                    && l.getBlockState(step.below()).isFaceSturdy(l,step.below(),Direction.UP)
                    && l.isEmptyBlock(step.above()))l.setBlock(step,stair,3);
        }
        repaired.putBoolean(site.key(),true);
        campaign.setDirty();
    }

    static boolean refresh(ServerLevel l,Site site,long now){
        if(kindOf(site)==Kind.NONE || l.getDifficulty()==Difficulty.PEACEFUL)return false;
        var campaign=Campaign.get(l);
        var clocks=Campaign.section(campaign.root,"dungeonCycles");
        var cycles=Campaign.section(campaign.root,"dungeonPockets");
        var cycle=cycles.getCompound(site.key());
        boolean fresh=now>=clocks.getLong(site.key());
        if(!fresh && !cycles.contains(site.key()))return false; // Old saves retain their remaining cooldown.
        int spawned=fresh?0:cycle.getInt("spawned"), filled=fresh?0:cycle.getInt("filled");
        if(spawned==0xffff && filled==0xff)return false;
        var points=spawnPoints(site);
        var area=new AABB(sanctum(site)).inflate(54,28,54);
        var guards=l.getEntitiesOfClass(Mob.class,area,m->m.isAlive()
            && site.key().equals(m.getPersistentData().getString(SITE_TAG)));
        Mob[] nearby=new Mob[points.size()];
        for(var guard:guards){
            var data=guard.getPersistentData();
            int index=data.contains(POCKET_TAG)?data.getInt(POCKET_TAG):oldPocket(guard,points,nearby);
            if(index<0 || index>=points.size() || nearby[index]!=null)continue;
            nearby[index]=guard;
            data.putInt(POCKET_TAG,index);
        }
        boolean mine=kindOf(site)==Kind.MINE;
        int[] kinds=mine?new int[]{0,2,4,10,12}:new int[]{0,1,3,11,16,17};
        int oldSpawned=spawned, oldFilled=filled;
        int population=guards.size();
        for(int index:SPAWN_ORDER){
            int bit=1<<index;
            if((spawned&bit)!=0)continue;
            var point=points.get(index);
            if(!l.hasChunkAt(point) || !l.getBlockState(point.below()).is(spawnFloor(mine)))continue;
            if(nearby[index]!=null){
                spawned|=bit;
                continue;
            }
            if(population>=points.size())continue;
            boolean boss=index==11;
            if(boss && guards.stream().anyMatch(mob->Monsters.isBoss(Monsters.kindOf(mob))))continue;
            int kind=boss?(mine || l.random.nextBoolean()?WARDEN:HIGH_PRIEST):kinds[l.random.nextInt(kinds.length)];
            var mob=spawnAtPocket(l,site,point,kind);
            if(mob==null && boss && kind!=HIGH_PRIEST)mob=spawnAtPocket(l,site,point,HIGH_PRIEST);
            if(mob==null && !boss && kind!=1)mob=spawnAtPocket(l,site,point,1);
            if(mob==null)continue;
            mob.getPersistentData().putInt(POCKET_TAG,index);
            nearby[index]=mob;
            spawned|=bit;
            population++;
        }

        var chests=vaults(site);
        for(int i=0;i<chests.size();i++){
            int bit=1<<i;
            if((filled&bit)!=0)continue;
            var pos=chests.get(i);
            var guard=nearby[VAULT_GUARDS[i]];
            if(guard==null || Math.abs(guard.getY()-pos.getY())>3 || !l.hasChunkAt(pos))continue;
            if(!(l.getBlockEntity(pos) instanceof ChestBlockEntity chest))continue;
            if(BuiltInLootTables.BURIED_TREASURE.equals(chest.getLootTable()))chest.setLootTable(null);
            if(chest.getLootTable()!=null)continue;
            if(!pos.closerToCenterThan(guard.position(),9))continue;
            fillChest(chest,site,i,l.random);
            filled|=bit;
        }

        if(spawned==oldSpawned && filled==oldFilled)return false;
        if(fresh)clocks.putLong(site.key(),now+REFRESH_INTERVAL);
        cycle.putInt("spawned",spawned);
        cycle.putInt("filled",filled);
        cycles.put(site.key(),cycle);
        campaign.setDirty();
        return true;
    }

    private static int oldPocket(Mob guard,List<BlockPos> points,Mob[] occupied){
        if(Monsters.isBoss(Monsters.kindOf(guard)))return 11;
        int closest=-1;
        double best=12*12;
        for(int i=0;i<points.size();i++){
            if(i==11 || occupied[i]!=null || Math.abs(points.get(i).getY()-guard.getY())>2)continue;
            double distance=Vec3.atBottomCenterOf(points.get(i)).distanceToSqr(guard.position());
            if(distance<best){closest=i;best=distance;}
        }
        return closest;
    }

    private static Mob spawnAtPocket(ServerLevel l,Site site,BlockPos point,int kind){
        if(Settlements.safe(l,point)){
            var mob=Monsters.spawnDungeon(l,kind,point,site);
            if(mob!=null)return mob;
        }
        // A narrow chest alcove may accommodate one species at the next tile.
        for(var side:Direction.Plane.HORIZONTAL){
            var adjacent=point.relative(side);
            if(!Settlements.safe(l,adjacent))continue;
            var mob=Monsters.spawnDungeon(l,kind,adjacent,site);
            if(mob!=null)return mob;
        }
        return null;
    }

    static int[] affinity(Site site){
        // Indices follow OccultItems.allMaterials(). Each culture has a signature reagent pair.
        return affinity(site.style());
    }
    static int[] affinity(IslandLayout.HarborStyle style){
        return switch(style){
            case NORTHERN -> new int[]{11,1};
            case FOUNDRY -> new int[]{8,1};
            case WINDMILL -> new int[]{6,3};
            case SAFFRON -> new int[]{9,10};
            case SAKURA -> new int[]{7,9};
            case SOUTHERN -> new int[]{10,0};
            case LAGOON -> new int[]{4,6};
            case ASTRAL -> new int[]{5,0};
            case CORSAIR -> new int[]{2,4};
            default -> new int[]{3,2};
        };
    }

    static void fillChest(ChestBlockEntity chest,Site site,int room,RandomSource rng){
        // 2.15.1 Dungeon vault chests strictly follow the world's regional occult material assignment!
        long worldSeed=chest.getLevel() instanceof ServerLevel sl?sl.getSeed():0L;
        var region=site.style();
        var nativePool=OccultItems.regionalMaterialsFor(worldSeed,region,room>=4);
        boolean deep=room>=4;
        boolean mine=kindOf(site)==Kind.MINE;
        int pPath=Arcana.pathForStyle(region);
        var signature=pPath>=0?Arcana.PATHS[pPath].material().get():nativePool.get(0);
        var secondary=nativePool.get(Math.floorMod(room+Math.floorMod(site.x()+site.z(),nativePool.size()),nativePool.size()));
        var tertiary=nativePool.get(rng.nextInt(nativePool.size()));
        var loot=new java.util.ArrayList<ItemStack>(5);
        loot.add(new ItemStack(signature,1+rng.nextInt(deep?3:2)));
        loot.add(new ItemStack(secondary,1+rng.nextInt(2)));
        loot.add(new ItemStack(deep?tertiary:OccultItems.ESSENCE_SHARD.get(),deep?1+rng.nextInt(2):2+rng.nextInt(2)));
        int roll=rng.nextInt(100);
        int tier=deep?4:room>=2?3:2;
        var quality=deep?(rng.nextInt(5)==0?Arsenal.Quality.MASTERWORK:Arsenal.Quality.EXQUISITE):Arsenal.Quality.FINE;
        ItemStack prize;
        int relicChance=room>=6?28:deep?20:room>=2?6:2;
        if(roll<relicChance)prize=dungeonRelic(site,room,rng);
        else if(roll<relicChance+(deep?18:11))prize=OccultItems.formulaStack(Arcana.ORTHODOX_PATHS[rng.nextInt(Arcana.ORTHODOX_PATHS.length)],deep?2:1);
        else if(roll<55 && !deep)prize=new ItemStack(tertiary,2);
        else if(room==2 || room!=3 && rng.nextBoolean())prize=Arsenal.randomArmor(rng,site.style(),tier,quality);
        else prize=Arsenal.randomWeapon(rng,tier,quality);
        loot.add(prize);
        var metal=deep && rng.nextInt(6)==0 ? net.minecraft.world.item.Items.NETHERITE_SCRAP
            : mine?net.minecraft.world.item.Items.IRON_INGOT:net.minecraft.world.item.Items.GOLD_INGOT;
        loot.add(new ItemStack(metal));
        // Dungeon vaults reset completely. Roll the entire batch before clearing the old inventory.
        var slots=new java.util.ArrayList<Integer>();
        for(int i=0;i<chest.getContainerSize();i++)slots.add(i);
        chest.clearContent();
        for(var stack:loot)chest.setItem(slots.remove(rng.nextInt(slots.size())).intValue(),stack);
        chest.setChanged();
    }

    private static ItemStack dungeonRelic(Site site,int room,RandomSource rng){
        int roll=rng.nextInt(100);
        int quality=room>=6?(roll<10?3:roll<55?2:1)
            :room>=4?(roll<24?2:1):room>=2 && roll<25?1:0;
        var choices=Relics.all();
        return Relics.withQuality(rng.nextBoolean()?Relics.forFaction(site.style()):choices[rng.nextInt(choices.length)],quality);
    }

    private static boolean nearPlayer(ServerLevel level, BlockPos point) {
        Vec3 center = Vec3.atBottomCenterOf(point);
        return level.players().stream().anyMatch(player -> player.isAlive() && !player.isSpectator()
            && player.distanceToSqr(center) <= RADIUS * RADIUS);
    }
}
