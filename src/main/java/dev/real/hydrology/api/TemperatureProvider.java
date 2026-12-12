package dev.real.hydrology.api;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** Implement in an integration layer. Hydrology supplies its own standalone climate. */
@FunctionalInterface
public interface TemperatureProvider {
    double temperatureK(Level level, BlockPos pos);

    default boolean appliesTo(Level level) {
        return true;
    }

    default double surfaceTemperatureK(Level level, BlockPos pos) {
        return temperatureK(level, pos);
    }

    /** Receives positive energy from condensation at the receiving surface, in joules. */
    default void acceptCondensationHeat(ServerLevel level, BlockPos surface, double joules) {}
}
