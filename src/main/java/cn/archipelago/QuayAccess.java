package cn.archipelago;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.state.BlockState;

final class QuayAccess {
    private static final int WATER_Y = IslandLayout.SEA_LEVEL - IslandLayout.PLAZA_Y;

    private record Cell(BlockPos position, BlockState before, BlockState generated, boolean rung) {}
    private record Ladder(BlockPos top, Direction outward, List<Cell> cells) {
        boolean usedExistingSupport(HarborPlan plan) {
            return cells.stream().filter(cell -> !cell.rung()).allMatch(cell ->
                solid(cell.before() == null ? plan.terrainAtQuay(cell.position()) : cell.before()));
        }
    }
    private record Change(BlockPos position, BlockState before, BlockState after) {}
    private record Repair(BlockPos top, boolean shaft, List<Change> changes) {}

    private final List<Ladder> ladders = new ArrayList<>();
    private final List<Repair> repairs = new ArrayList<>();

    void ladder(HarborPlan plan, int x, int z, Direction outward, int bottom, Block backing) {
        int rx = x + outward.getStepX();
        int rz = z + outward.getStepZ();
        List<Cell> cells = new ArrayList<>(6);
        for (int y = WATER_Y; y <= 0; y++) {
            BlockPos support = plan.planPoint(x,y,z);
            var old = plan.atQuay(support);
            plan.set(x,y,z,backing);
            cells.add(new Cell(support,old,plan.atQuay(support),false));
            if (y < bottom) continue;
            var rung = plan.planPoint(rx,y,rz);
            var previous = plan.atQuay(rung);
            plan.put(rx,y,rz,Blocks.LADDER.defaultBlockState()
                .setValue(LadderBlock.FACING,outward).setValue(LadderBlock.WATERLOGGED,y == WATER_Y));
            cells.add(new Cell(rung,previous,plan.atQuay(rung),true));
        }
        var top = plan.planPoint(rx,0,rz);
        ladders.add(new Ladder(top,plan.atQuay(top).getValue(LadderBlock.FACING),cells));
    }

    void finish(HarborPlan plan) {
        if (ladders.isEmpty()) return;
        // Existing piles and walls make better attachment points than separate columns.
        ladders.sort(Comparator.<Ladder,Boolean>comparing(ladder -> !ladder.usedExistingSupport(plan)));
        List<Ladder> kept = new ArrayList<>();
        for (Ladder ladder : ladders) {
            if (plan.atQuay(ladder.top()) != ladder.cells().getLast().generated()) continue;
            var sea = ladder.top().atY(WATER_Y);
            var direction = ladder.outward();
            boolean usable = effective(plan,ladder.top().above()).isAir()
                && effective(plan,ladder.top().relative(direction.getOpposite()).above()).isAir()
                && wet(effective(plan,sea)) && wet(effective(plan,sea.relative(direction)))
                && wet(effective(plan,sea.relative(direction,2)))
                && !solid(effective(plan,ladder.top().relative(direction,2)));
            if (!usable) continue;
            boolean duplicate = kept.stream().anyMatch(other ->
                other.outward() != direction.getOpposite()
                && other.top().distSqr(ladder.top()) < (other.outward() == direction ? 15 * 15 : 9 * 9));
            if (!duplicate) kept.add(ladder);
        }

        // Classify against the finished layout before removing any supports or rungs.
        var used = new HashSet<BlockPos>();
        for (var ladder : kept) for (var cell : ladder.cells()) used.add(cell.position());
        for (var ladder : ladders) {
            if (kept.contains(ladder)) continue;
            boolean shaft = enclosed(plan,ladder.top());
            var changes = new ArrayList<Change>();
            for (var cell : ladder.cells()) {
                var pos = cell.position();
                if (used.contains(pos) || plan.atQuay(pos) != cell.generated()) continue;
                if (shaft && cell.rung()) continue;
                if (cell.before() == cell.generated()) continue;
                changes.add(new Change(pos,cell.generated(),cell.before()));
            }
            if (shaft && !used.contains(ladder.top())) {
                var surface = ladder.cells().stream().filter(cell -> !cell.rung() && cell.position().getY() == 0)
                    .map(Cell::before).filter(QuayAccess::solid).findFirst().orElse(plan.road.defaultBlockState());
                for (int y = WATER_Y; y <= 0; y++) {
                    var pos = ladder.top().atY(y);
                    changes.add(new Change(pos,effective(plan,pos),y == 0 ? surface : plan.base.defaultBlockState()));
                }
            }
            if (changes.isEmpty()) continue;
            used.addAll(changes.stream().map(Change::position).toList());
            repairs.add(new Repair(ladder.top(),shaft,List.copyOf(changes)));
        }
        for (var repair : repairs) for (var change : repair.changes())
            plan.replaceQuayBlock(change.position(),change.after());
        ladders.clear();
    }

    private static BlockState effective(HarborPlan plan, BlockPos pos) {
        var state = plan.atQuay(pos);
        return state == null ? plan.terrainAtQuay(pos) : state;
    }

    private static boolean solid(BlockState state) {
        return state != null && state.isSolidRender(EmptyBlockGetter.INSTANCE,BlockPos.ZERO);
    }

    private static boolean wet(BlockState state) {
        return state.getFluidState().is(FluidTags.WATER);
    }

    private static boolean enclosed(HarborPlan plan, BlockPos top) {
        if (top.getY() != 0 || !effective(plan,top).is(Blocks.LADDER)
            || !effective(plan,top.above()).isAir() || !wet(effective(plan,top.atY(WATER_Y)))) return false;
        for (var side : Direction.Plane.HORIZONTAL) if (!solid(effective(plan,top.relative(side)))) return false;
        for (int y = WATER_Y; y <= 0; y++) {
            var state = effective(plan,top.atY(y));
            if (!state.is(Blocks.LADDER) && !state.is(Blocks.WATER) && !state.isAir()) return false;
        }
        return true;
    }

    private static BlockPos world(WorldChart.Site site, BlockPos local) {
        return new BlockPos(site.x()+site.rotateX(local.getX(),local.getZ()),local.getY()+IslandLayout.PLAZA_Y,
            site.z()+site.rotateZ(local.getX(),local.getZ()));
    }

    private static BlockState worldState(WorldChart.Site site, BlockState state) {
        return state.rotate(switch(site.turn()){
            case 1 -> net.minecraft.world.level.block.Rotation.CLOCKWISE_90;
            case 2 -> net.minecraft.world.level.block.Rotation.CLOCKWISE_180;
            case 3 -> net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90;
            default -> net.minecraft.world.level.block.Rotation.NONE;
        });
    }

    static void restoreNearby(ServerLevel level, WorldChart.Site site, BlockPos player) {
        if (site.frontier() || Math.abs(player.getY() - IslandLayout.PLAZA_Y) > 35) return;
        var data = Campaign.get(level);
        var completed = Campaign.section(Campaign.section(data.root,"quayAccess21522"),site.key());
        var plan = HarborPiece.plan(site,level.getSeed());
        int budget = 8;
        for (var repair : plan.quayAccess.repairs) {
            var top = world(site,repair.top());
            if (top.distSqr(player) > 64 * 64) continue;
            String key = Long.toString(top.asLong());
            if (completed.getBoolean(key) || !ready(level,site,repair,top)) continue;
            if (matchesOld(level,site,repair,top)) {
                for (var change : repair.changes()) {
                    var after = change.after() == null ? plan.terrainAtQuay(change.position()) : change.after();
                    level.setBlock(world(site,change.position()),worldState(site,after),Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                }
            }
            completed.putBoolean(key,true);
            data.setDirty();
            if (--budget == 0) break;
        }
    }

    private static boolean ready(ServerLevel level, WorldChart.Site site, Repair repair, BlockPos top) {
        for (var change : repair.changes()) if (!level.hasChunkAt(world(site,change.position()))) return false;
        if (repair.shaft()) {
            for (var side : Direction.Plane.HORIZONTAL)
                if (!level.hasChunkAt(top.relative(side))) return false;
        }
        return true;
    }

    private static boolean matchesOld(ServerLevel level, WorldChart.Site site, Repair repair, BlockPos top) {
        if (!level.getBlockState(top).is(Blocks.LADDER)) return false;
        for (var change : repair.changes()) {
            var pos = world(site,change.position());
            if (level.getBlockState(pos) != worldState(site,change.before()) || TownRepair.tracksEdit(level,site,pos))
                return false;
        }
        if (repair.shaft()) {
            if (!level.getBlockState(top.above()).isAir()) return false;
            for (var side : Direction.Plane.HORIZONTAL)
                if (!solid(level.getBlockState(top.relative(side)))) return false;
        }
        return true;
    }
}
