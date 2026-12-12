package dev.real.hydrology.api;

import dev.real.hydrology.HydrologySimulation;
import dev.real.hydrology.WaterMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

public final class HydrologyApi {
    public static final int UNITS_PER_BUCKET = dev.real.hydrology.HydrologyApi.UNITS_PER_BUCKET;
    private static final ResourceLocation FALLBACK_ID = ResourceLocation.fromNamespaceAndPath("real_hydrology", "vanilla_climate");
    private static final TemperatureProvider FALLBACK = new TemperatureProvider() {
        @Override
        public double temperatureK(Level level, BlockPos pos) {
            if (level.dimension() == Level.NETHER) return 316.15;
            if (level.dimension() == Level.END) return 276.15;
            double daylight = Math.cos((level.getDayTime() % 24000L - 6000) * Math.PI / 12000);
            return 277.15 + 20 * level.getBiome(pos).value().getBaseTemperature()
                    + 5 * daylight - Math.max(0, pos.getY() - 80) * 0.07;
        }

        @Override
        public double surfaceTemperatureK(Level level, BlockPos pos) {
            var state = level.getBlockState(pos);
            if (state.is(Blocks.BLUE_ICE)) return 256.15;
            if (state.is(Blocks.PACKED_ICE)) return 263.15;
            if (state.is(Blocks.ICE) || state.is(Blocks.SNOW_BLOCK)) return 273.15;
            return temperatureK(level, pos);
        }
    };

    private record Entry(ResourceLocation id, int priority, TemperatureProvider provider) {}
    private static final Entry DEFAULT = new Entry(FALLBACK_ID, 0, FALLBACK);
    private static volatile List<Entry> providers = List.of(DEFAULT);

    private HydrologyApi() {}

    /** Register during setup. Writes to physical state must run on the server thread. */
    public static synchronized void registerTemperatureProvider(ResourceLocation id, int priority,
                                                               TemperatureProvider provider) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(provider);
        if (id.equals(FALLBACK_ID)) throw new IllegalArgumentException("The vanilla fallback ID is reserved");
        var entries = new ArrayList<>(providers);
        entries.removeIf(entry -> entry.id.equals(id));
        entries.add(new Entry(id, priority, provider));
        entries.sort(Comparator.comparingInt(Entry::priority).reversed().thenComparing(entry -> entry.id.toString()));
        providers = List.copyOf(entries);
    }

    public static int surfaceWaterUnits(Level level, BlockPos pos) {
        return dev.real.hydrology.HydrologyApi.surfaceWaterUnits(level, pos);
    }

    /** Returns the number of units added. A cell with insufficient capacity is unchanged. */
    public static int addSurfaceWater(ServerLevel level, BlockPos pos, int units) {
        return dev.real.hydrology.HydrologyApi.addSurfaceWater(level, pos, units) ? units : 0;
    }

    /** Returns the number of units taken. Insufficient water leaves the pool unchanged. */
    public static int takeSurfaceWater(ServerLevel level, BlockPos pos, int units) {
        return dev.real.hydrology.HydrologyApi.takeSurfaceWater(level, pos, units) ? units : 0;
    }

    public static int relativeHumidity(Level level, BlockPos pos) {
        return (int) Math.round(relativeHumidity01(level, pos) * 100);
    }

    public static double relativeHumidity01(Level level, BlockPos pos) {
        return HydrologySimulation.relativeHumidity01(level, pos);
    }

    public static double waterTemperatureK(Level level, BlockPos pos) {
        return HydrologySimulation.waterTemperatureK(level, pos);
    }

    /** Sets water temperature in kelvin. Returns false for an unloaded or dry cell. */
    public static boolean setWaterTemperatureK(ServerLevel level, BlockPos pos, double kelvin) {
        return HydrologySimulation.setWaterTemperatureK(level, pos, kelvin);
    }

    /** Total vapor density in g/m³, including the standalone ambient background. */
    public static double vaporDensity(Level level, BlockPos pos) {
        return HydrologySimulation.vaporDensity(level, pos);
    }

    /** Simulated vapor mass in a 1 m³ air cell, excluding the ambient estimate. */
    public static double trackedVaporGrams(Level level, BlockPos pos) {
        return HydrologySimulation.trackedVaporGrams(level, pos);
    }

    /** Whole units and the local fractional liquid remainder, in grams. */
    public static double surfaceWaterMassGrams(Level level, BlockPos pos) {
        return HydrologySimulation.surfaceWaterMassGrams(level, pos);
    }

    public static double liquidRemainderGrams(Level level, BlockPos pos) {
        return HydrologySimulation.liquidRemainderGrams(level, pos);
    }

    /** Stored water for the 16 × 16 chunk containing this position. */
    public static int groundwaterUnits(Level level, BlockPos pos) {
        return HydrologySimulation.groundwaterUnits(level, pos);
    }

    public static WaterMode mode(ServerLevel level) {
        return HydrologySimulation.mode(level);
    }

    public static void setMode(ServerLevel level, WaterMode mode) {
        HydrologySimulation.setMode(level, Objects.requireNonNull(mode));
    }

    public static ResourceLocation temperatureProviderId(Level level, BlockPos pos) {
        return temperature(level, pos, false).id();
    }

    public record TemperatureSample(ResourceLocation id, TemperatureProvider provider, double kelvin) {}

    public static TemperatureSample temperature(Level level, BlockPos pos, boolean surface) {
        for (Entry entry : providers) {
            if (!entry.provider.appliesTo(level)) continue;
            double result = surface ? entry.provider.surfaceTemperatureK(level, pos)
                    : entry.provider.temperatureK(level, pos);
            if (Double.isFinite(result) && result > 0) return new TemperatureSample(entry.id, entry.provider, result);
        }
        return new TemperatureSample(FALLBACK_ID, FALLBACK, 293.15);
    }
}
