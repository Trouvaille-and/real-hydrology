package dev.real.hydrology;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Integration entry points for the future Core mod. Call writes on the server thread. */
public final class HydrologyApi {
    public static final int UNITS_PER_BUCKET = WaterBalance.CAPACITY;

    private HydrologyApi() {}

    /** Excludes waterlogged blocks. Unloaded positions report zero. */
    public static int surfaceWaterUnits(Level level, BlockPos pos) {
        return SurfaceWater.units(level, pos);
    }

    /** Adds the full amount to a loaded, compatible cell, or returns false. */
    public static boolean addSurfaceWater(ServerLevel level, BlockPos pos, int units) {
        return SurfaceWater.add(level, pos, units);
    }

    /** Takes the full amount from nearby contiguous cells, or leaves them untouched. */
    public static boolean takeSurfaceWater(ServerLevel level, BlockPos pos, int units) {
        return SurfaceWater.take(level, pos, units, cell -> level.getWorldBorder().isWithinBounds(cell));
    }

    /** Relative humidity in percent. */
    public static int relativeHumidity(Level level, BlockPos pos) {
        return (int) Math.round(relativeHumidity01(level, pos) * 100);
    }

    public static double relativeHumidity01(Level level, BlockPos pos) {
        return HydrologySimulation.relativeHumidity01(level, pos);
    }

    static double ambientHumidity01(Level level, BlockPos pos) {
        var biome = level.getBiome(pos).value();
        boolean rain = level.isRainingAt(pos);
        double temperature = biome.getBaseTemperature();
        double base = biome.hasPrecipitation() ? 60 - 17 * temperature : 25 - 6 * temperature;
        double nearby = 0;
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                BlockPos sample = pos.offset(x, -1, z);
                if (level.hasChunkAt(sample)) nearby += HydrologySimulation.surfaceWaterMassGrams(level, sample) / WaterCycle.GRAMS_PER_UNIT;
            }
        }
        return Math.clamp(base + (rain ? 28 : 0) + Math.min(20, nearby * 0.5), 5, 100) / 100;
    }
}
