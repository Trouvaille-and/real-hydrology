package dev.real.hydrology;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

public final class SurfaceWater {
    private static final Direction[] OUTLETS = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final Direction[] CONNECTED = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST, Direction.UP, Direction.DOWN
    };

    private SurfaceWater() {}

    public static int units(LevelReader level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos) || !level.hasChunkAt(pos)) return 0;
        return units(level.getBlockState(pos));
    }

    static int units(BlockState state) {
        if (!state.is(Blocks.WATER)) return 0;
        int fluidLevel = state.getValue(LiquidBlock.LEVEL);
        // Vanilla falling columns left in older worlds carry no independent source volume.
        return fluidLevel < 8 ? WaterBalance.CAPACITY - fluidLevel : 0;
    }

    static Vec3 flow(BlockGetter level, BlockPos pos) {
        int here = flowUnits(level, pos);
        if (here <= 0) return Vec3.ZERO;
        int down = flowUnits(level, pos.below());
        if (down >= 0 && WaterBalance.transfer(here, down, true) > 0) return new Vec3(0, -1, 0);

        int x = 0;
        int z = 0;
        for (Direction side : OUTLETS) {
            BlockPos neighbor = pos.relative(side);
            int there = flowUnits(level, neighbor);
            if (there < 0) continue;
            int amount = WaterBalance.transfer(here, there, false);
            int underNeighbor = flowUnits(level, neighbor.below());
            if (underNeighbor < 0 || underNeighbor == WaterBalance.CAPACITY) {
                amount -= WaterBalance.transfer(there, here, false);
            }
            x += side.getStepX() * amount;
            z += side.getStepZ() * amount;
        }
        return x == 0 && z == 0 ? Vec3.ZERO : new Vec3(x, 0, z).normalize();
    }

    private static int flowUnits(BlockGetter level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos) || level instanceof Level world && !world.hasChunkAt(pos)) return -1;
        BlockState state = level.getBlockState(pos);
        return state.isAir() || state.is(Blocks.WATER) ? units(state) : -1;
    }

    static void step(ServerLevel level, BlockPos pos) {
        if (coastalSurface(level, pos) && units(level, pos) < WaterBalance.CAPACITY) {
            HydrologySimulation.coastalRecharge(level, pos);
        }
        int remaining = units(level, pos);
        if (remaining == 0) {
            write(level, pos, 0);
            return;
        }
        int falling = move(level, pos, pos.below(), remaining, true);
        remaining -= falling;
        if (remaining > 0 && falling == 0) {
            int first = Math.floorMod(pos.asLong() + level.getGameTime(), OUTLETS.length);
            for (int i = 0; i < OUTLETS.length; i++) {
                BlockPos side = pos.relative(OUTLETS[(first + i) % OUTLETS.length]);
                if (remaining >= WaterBalance.CAPACITY / 2 && canReceive(level, side)
                        && coastalSurface(level, side)) {
                    if (units(level, side) < WaterBalance.CAPACITY) HydrologySimulation.coastalRecharge(level, side);
                } else {
                    remaining -= move(level, pos, side, remaining, false);
                }
            }
        }
        if (remaining != units(level, pos)) write(level, pos, remaining);
    }

    private static boolean coastalSurface(ServerLevel level, BlockPos pos) {
        if (pos.getY() != level.getSeaLevel() - 1 || !level.hasChunkAt(pos)
                || units(level, pos.below()) < 6 || units(level, pos.below(2)) < 6
                || level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ()) > pos.getY() + 1) {
            return false;
        }
        var biome = level.getBiome(pos);
        return biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER);
    }

    static boolean pourBucket(Level level, BlockPos target, Predicate<BlockPos> accessible) {
        Map<BlockPos, Integer> plan = new LinkedHashMap<>();
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
        ArrayDeque<BlockPos> overflow = new ArrayDeque<>();
        frontier.add(target);
        visited.add(target);
        int remaining = WaterBalance.CAPACITY;
        while (!frontier.isEmpty() && remaining > 0) {
            BlockPos pos = frontier.remove();
            if (!canReceive(level, pos) || !accessible.test(pos)) continue;
            int amount = units(level, pos);
            int added = Math.min(remaining, level instanceof ServerLevel server ? HydrologySimulation.capacity(server, pos) : WaterBalance.CAPACITY - amount);
            if (added > 0) plan.put(pos, amount + added);
            remaining -= added;
            if (amount == 0) continue;
            for (Direction direction : CONNECTED) {
                BlockPos next = pos.relative(direction);
                if (next.distManhattan(target) <= 2 && units(level, next) > 0 && visited.add(next)) {
                    frontier.add(next);
                }
            }
            // If the connected surface is full, the rest can raise its water level.
            BlockPos above = pos.above();
            if (above.distManhattan(target) <= 2) overflow.add(above);
        }
        while (!overflow.isEmpty() && remaining > 0) {
            BlockPos pos = overflow.remove();
            if (!visited.add(pos) || !canReceive(level, pos) || !accessible.test(pos)) continue;
            int amount = units(level, pos);
            int added = Math.min(remaining, level instanceof ServerLevel server ? HydrologySimulation.capacity(server, pos) : WaterBalance.CAPACITY - amount);
            if (added > 0) plan.put(pos, amount + added);
            remaining -= added;
        }
        if (remaining != 0) return false;
        if (level instanceof ServerLevel server) plan.forEach((pos, amount) -> write(server, pos, amount));
        return true;
    }

    private static int move(ServerLevel level, BlockPos source, BlockPos destination, int remaining, boolean down) {
        if (!canReceive(level, destination)) return 0;
        int amount = units(level, destination);
        int moved = Math.min(HydrologySimulation.capacity(level, destination), WaterBalance.transfer(remaining, amount, down));
        if (moved > 0) {
            double sourceK = HydrologySimulation.waterTemperatureK(level, source);
            write(level, destination, amount + moved);
            HydrologySimulation.mixWater(level, destination, amount, moved, sourceK);
        }
        return moved;
    }

    static boolean add(ServerLevel level, BlockPos pos, int count) {
        if (count < 1 || count > WaterBalance.CAPACITY || !canReceive(level, pos)) return false;
        int old = units(level, pos);
        if (count > HydrologySimulation.capacity(level, pos)) return false;
        write(level, pos, old + count);
        return true;
    }

    static boolean take(ServerLevel level, BlockPos origin, int count, Predicate<BlockPos> accessible) {
        if (count < 1 || count > WaterBalance.CAPACITY) return false;
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
        Map<BlockPos, Integer> left = new LinkedHashMap<>();
        frontier.add(origin);
        visited.add(origin);
        int needed = count;
        while (!frontier.isEmpty() && needed > 0) {
            BlockPos pos = frontier.remove();
            int amount = units(level, pos);
            if (amount == 0 || !accessible.test(pos)) continue;
            int taken = Math.min(amount, needed);
            left.put(pos, amount - taken);
            needed -= taken;
            for (Direction direction : CONNECTED) {
                BlockPos next = pos.relative(direction);
                if (visited.add(next)) frontier.add(next);
            }
        }
        if (needed != 0) return false;
        left.forEach((pos, amount) -> write(level, pos, amount));
        return true;
    }

    private static boolean canReceive(Level level, BlockPos pos) {
        if (level.isOutsideBuildHeight(pos) || !level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        BlockState state = level.getBlockState(pos);
        return state.isAir() || state.is(Blocks.WATER);
    }

    static void write(ServerLevel level, BlockPos pos, int units) {
        BlockState next = units == 0 ? Blocks.AIR.defaultBlockState()
                : Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, WaterBalance.CAPACITY - units);
        level.setBlock(pos, next, Block.UPDATE_ALL);
        HydrologySimulation.onWaterWrite(level, pos, units);
        if (units != 0) schedule(level, pos);
        for (Direction direction : CONNECTED) schedule(level, pos.relative(direction));
    }

    private static void schedule(ServerLevel level, BlockPos pos) {
        if (units(level, pos) <= 0) return;
        var fluid = level.getFluidState(pos).getType();
        level.scheduleTick(pos, fluid, fluid.getTickDelay(level));
    }
}
