package dev.real.hydrology;

import dev.real.hydrology.api.HydrologyApi;
import java.util.Iterator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

public final class HydrologySimulation {
    private static final int INTERVAL = 20;
    private static final int MAX_WORK = 128;
    private static final int MAX_GROUNDWATER = 4096;
    private static final long BUDGET_NS = 2_000_000L;
    private static final double MAX_SECONDS = 10;
    private static final double MIN_TRANSFER_GRAMS = 0.0001;
    private static final TagKey<Block> PERMEABLE = blockTag("permeable");
    private static final TagKey<Block> PERMEABLE_MEDIUM = blockTag("permeable_medium");
    private static final TagKey<Block> PERMEABLE_FAST = blockTag("permeable_fast");

    private static TagKey<Block> blockTag(String name) {
        return TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(RealHydrology.ID, name));
    }

    private HydrologySimulation() {}

    static void watch(ServerLevel level, BlockPos pos) {
        if (!level.isOutsideBuildHeight(pos)) WaterState.get(level).track(pos);
    }

    static void tick(ServerLevel level) {
        if (level.getGameTime() % INTERVAL != 0 || level.players().isEmpty()) return;
        WaterState state = WaterState.get(level);
        long deadline = System.nanoTime() + BUDGET_NS;
        runQueue(level, state, state.active, MAX_WORK / 2, deadline);
        runQueue(level, state, state.natural, MAX_WORK / 2, deadline);
        for (int scan = 0; scan < 32 && !state.discovery.isEmpty() && System.nanoTime() < deadline; scan++) {
            discover(level, state);
        }
    }

    private static void runQueue(ServerLevel level, WaterState state, java.util.LinkedHashSet<Long> queue,
                                 int limit, long deadline) {
        int work = Math.min(limit, queue.size());
        for (int i = 0; i < work && !queue.isEmpty() && System.nanoTime() < deadline; i++) {
            long key = queue.removeFirst();
            BlockPos pos = BlockPos.of(key);
            if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) continue;
            if (withinReach(level, pos) && !step(level, state, pos)) continue;
            if (queue == state.active) state.track(pos);
            else state.trackNatural(pos);
        }
    }

    private static boolean withinReach(ServerLevel level, BlockPos pos) {
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        for (var player : level.players()) {
            var center = player.chunkPosition();
            if (Math.abs(center.x - chunkX) <= 4 && Math.abs(center.z - chunkZ) <= 4) return true;
        }
        return false;
    }

    private static void discover(ServerLevel level, WaterState state) {
        Iterator<Long> iterator = state.discovery.iterator();
        long key = iterator.next();
        var chunkPos = new ChunkPos(key);
        var chunk = level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
        if (chunk == null) {
            iterator.remove();
            state.scanIndex = 0;
            return;
        }
        int x = state.scanIndex & 15;
        int z = state.scanIndex >> 4;
        int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        BlockPos pos = chunkPos.getBlockAt(x, y, z);
        if (SurfaceWater.units(level, pos) > 0) state.trackNatural(pos);
        if (++state.scanIndex == 256) {
            iterator.remove();
            state.scanIndex = 0;
        }
    }

    static void chunkLoad(ServerLevel level, ChunkPos pos) {
        var state = WaterState.get(level);
        state.loadChunk(pos);
        var keys = state.storedByChunk.get(pos.toLong());
        if (keys != null) keys.forEach(key -> state.track(BlockPos.of(key)));
    }

    static void chunkUnload(ServerLevel level, ChunkPos pos) {
        WaterState.get(level).unloadChunk(pos);
    }

    private static boolean step(ServerLevel level, WaterState state, BlockPos pos) {
        WaterState.Cell cell = state.cell(pos);
        boolean liquid = liquidPosition(level, pos) && surfaceWaterMassGrams(level, pos) > 0;
        if (!liquid && cell == null) return false;
        if (!liquid && cell != null && cell.residual == 0) {
            cell.temperature = 0;
            cell.seepage = 0;
            state.setDirty();
        }
        long time = level.getGameTime();
        double seconds = cell == null || cell.lastTick == Long.MIN_VALUE ? 1
                : Math.clamp((time - cell.lastTick) / 20.0, 0, MAX_SECONDS);
        if (liquid) {
            if (isAir(level, pos.above())) evaporate(level, state, pos, seconds);
            seep(level, state, pos, seconds);
        }
        cell = state.cell(pos);
        if (cell != null && cell.vapor > 0) updateVapor(level, state, pos);
        cell = state.cell(pos);
        if (cell != null) cell.lastTick = time;
        state.removeEmpty(pos);
        return liquidPosition(level, pos) && surfaceWaterMassGrams(level, pos) > 0
                || state.cell(pos) != null;
    }

    private static void evaporate(ServerLevel level, WaterState state, BlockPos pos, double seconds) {
        BlockPos air = pos.above();
        double liquid = surfaceWaterMassGrams(level, pos);
        double waterK = waterTemperatureK(level, pos);
        double airK = HydrologyApi.temperature(level, air, false).kelvin();
        double capacity = WaterCycle.saturation(airK);
        double density = vaporDensity(level, air, airK);
        double humidity = Math.clamp(density / capacity, 0, 1);
        double amount = WaterCycle.evaporation(liquid, waterK, humidity, capacity - density, seconds);
        double sensibleJPerGram = WaterCycle.HEAT_CAPACITY_J_PER_GRAM * Math.max(0, waterK - 273.15);
        double thermalLimit = liquid * sensibleJPerGram / (sensibleJPerGram + WaterCycle.LATENT_J_PER_GRAM);
        amount = Math.min(amount, thermalLimit);
        if (amount < MIN_TRANSFER_GRAMS || !state.canStore(pos) || !state.canStore(air)) return;
        setLiquidMass(level, state, pos, liquid - amount);
        state.mutate(air).vapor += amount;
        state.track(air);
        if (liquid > amount) {
            double cooling = amount * WaterCycle.LATENT_J_PER_GRAM
                    / ((liquid - amount) * WaterCycle.HEAT_CAPACITY_J_PER_GRAM);
            state.mutate(pos).temperature = Math.max(273.15, waterK - cooling);
        }
    }

    private static void updateVapor(ServerLevel level, WaterState state, BlockPos pos) {
        if (!isAir(level, pos)) return;
        WaterState.Cell air = state.cell(pos);
        double airK = HydrologyApi.temperature(level, pos, false).kelvin();
        double coldK = airK;
        BlockPos coldSurface = pos;
        var heat = HydrologyApi.temperature(level, pos, false);
        for (Direction direction : Direction.values()) {
            BlockPos near = pos.relative(direction);
            if (!level.hasChunkAt(near) || level.getBlockState(near).isAir()) continue;
            var surface = HydrologyApi.temperature(level, near, true);
            double candidate = surfaceWaterMassGrams(level, near) > 0
                    ? waterTemperatureK(level, near) : surface.kelvin();
            if (candidate < coldK) {
                coldK = candidate;
                coldSurface = near;
                heat = surface;
            }
        }
        BlockPos below = pos.below();
        boolean abovePool = liquidPosition(level, below) && surfaceWaterMassGrams(level, below) > 0;
        BlockPos destination = abovePool ? below : pos;
        double before = surfaceWaterMassGrams(level, destination);
        double amount = WaterCycle.condensation(air.vapor, ambientVaporDensity(level, pos, airK), airK, coldK,
                WaterBalance.CAPACITY * WaterCycle.GRAMS_PER_UNIT - before);
        if (amount >= MIN_TRANSFER_GRAMS && state.canStore(destination)) {
            double waterK = before > 0 ? waterTemperatureK(level, destination) : Math.max(273.15, coldK);
            setLiquidMass(level, state, destination, before + amount);
            air.vapor -= amount;
            double joules = amount * WaterCycle.LATENT_J_PER_GRAM;
            double liquidK = (before * waterK + amount * Math.max(273.15, coldK)) / (before + amount);
            if (coldSurface.equals(destination)) liquidK += joules / ((before + amount) * WaterCycle.HEAT_CAPACITY_J_PER_GRAM);
            else {
                heat.provider().acceptCondensationHeat(level, coldSurface, joules);
                state.recordHeatJoules(joules);
            }
            state.mutate(destination).temperature = liquidK;
            level.sendParticles(ParticleTypes.DRIPPING_WATER, pos.getX() + 0.5, pos.getY() + 0.8,
                    pos.getZ() + 0.5, 1, 0.15, 0, 0.15, 0);
        }

        // Conservative mixing, limited to loaded open neighbours. Small parcels stay in place.
        if (air.vapor < 0.2) return;
        Direction direction = Direction.values()[Math.floorMod(level.getGameTime() / INTERVAL + pos.asLong(), 6)];
        BlockPos adjacent = pos.relative(direction);
        if (!isAir(level, adjacent) || !state.canStore(adjacent) || !withinReach(level, adjacent)) return;
        double adjacentVapor = trackedVaporGrams(level, adjacent);
        double mixed = (air.vapor - adjacentVapor) * 0.125;
        if (mixed >= 0.02) {
            state.mutate(pos).vapor -= mixed;
            state.mutate(adjacent).vapor += mixed;
            state.track(adjacent);
        }
    }

    private static void seep(ServerLevel level, WaterState state, BlockPos pos, double seconds) {
        BlockPos below = pos.below();
        if (!level.hasChunkAt(below) || level.isOutsideBuildHeight(below)) return;
        var floor = level.getBlockState(below);
        double rate;
        if (floor.is(PERMEABLE_FAST)) rate = 1;
        else if (floor.is(PERMEABLE_MEDIUM)) rate = 0.5;
        else if (floor.is(PERMEABLE)) rate = 0.25;
        else return;
        long chunk = new ChunkPos(pos).toLong();
        int stored = state.groundwater.getOrDefault(chunk, 0);
        int available = SurfaceWater.units(level, pos);
        if (stored >= MAX_GROUNDWATER || available == 0 || !state.canStore(pos)) return;
        var cell = state.mutate(pos);
        cell.seepage += rate * seconds;
        int units = Math.min((int) cell.seepage, Math.min(available, MAX_GROUNDWATER - stored));
        if (units == 0) return;
        cell.seepage -= units;
        double mass = surfaceWaterMassGrams(level, pos);
        double kelvin = waterTemperatureK(level, pos);
        setLiquidMass(level, state, pos, mass - units * WaterCycle.GRAMS_PER_UNIT);
        state.groundwater.put(chunk, stored + units);
        state.recordGroundHeatJoules(units * (double) WaterCycle.GRAMS_PER_UNIT
                * WaterCycle.HEAT_CAPACITY_J_PER_GRAM * kelvin);
    }

    static void coastalRecharge(ServerLevel level, BlockPos pos) {
        var state = WaterState.get(level);
        double capacity = WaterBalance.CAPACITY * (double) WaterCycle.GRAMS_PER_UNIT;
        double mass = surfaceWaterMassGrams(level, pos);
        double recharge = mode(level).recharge * (double) WaterCycle.GRAMS_PER_UNIT;
        if (mass < capacity && state.canStore(pos)) {
            setLiquidMass(level, state, pos, Math.min(capacity, mass + recharge));
            state.removeEmpty(pos);
            if (SurfaceWater.units(level, pos) < WaterBalance.CAPACITY) {
                var fluid = level.getFluidState(pos).getType();
                level.scheduleTick(pos, fluid, fluid.getTickDelay(level));
            }
        }
    }

    static int capacity(ServerLevel level, BlockPos pos) {
        return (int) ((WaterBalance.CAPACITY * WaterCycle.GRAMS_PER_UNIT - surfaceWaterMassGrams(level, pos))
                / WaterCycle.GRAMS_PER_UNIT);
    }

    static void onWaterWrite(ServerLevel level, BlockPos pos, int units) {
        var state = WaterState.get(level);
        if (units > 0) state.track(pos);
        var cell = state.cell(pos);
        if (units == 0 && cell != null && cell.residual == 0) {
            cell.temperature = 0;
            cell.seepage = 0;
            state.setDirty();
            state.removeEmpty(pos);
        }
    }

    static void mixWater(ServerLevel level, BlockPos destination, int previousUnits, int added, double sourceK) {
        double mass = surfaceWaterMassGrams(level, destination);
        double moved = added * (double) WaterCycle.GRAMS_PER_UNIT;
        if (mass == 0 || added == 0) return;
        double destinationK = waterTemperatureK(level, destination);
        double mixed = (destinationK * (mass - moved) + sourceK * moved) / mass;
        if (previousUnits > 0 || Math.abs(destinationK - mixed) > 0.01) {
            setWaterTemperatureK(level, destination, mixed);
        }
    }

    private static void setLiquidMass(ServerLevel level, WaterState state, BlockPos pos, double mass) {
        int whole = (int) (mass / WaterCycle.GRAMS_PER_UNIT);
        int previous = SurfaceWater.units(level, pos);
        var cell = state.mutate(pos);
        cell.residual = mass - whole * (double) WaterCycle.GRAMS_PER_UNIT;
        if (whole != previous) SurfaceWater.write(level, pos, whole);
        state.track(pos);
    }

    private static boolean liquidPosition(Level level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos) && level.hasChunkAt(pos)
                && (level.getBlockState(pos).isAir() || level.getBlockState(pos).is(Blocks.WATER));
    }

    private static boolean isAir(Level level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos) && level.hasChunkAt(pos)
                && level.getWorldBorder().isWithinBounds(pos) && level.getBlockState(pos).isAir();
    }

    private static WaterState.Cell cell(Level level, BlockPos pos) {
        return level instanceof ServerLevel server && level.hasChunkAt(pos) ? WaterState.get(server).cell(pos) : null;
    }

    public static double surfaceWaterMassGrams(Level level, BlockPos pos) {
        WaterState.Cell cell = cell(level, pos);
        return SurfaceWater.units(level, pos) * (double) WaterCycle.GRAMS_PER_UNIT + (cell == null ? 0 : cell.residual);
    }

    public static double liquidRemainderGrams(Level level, BlockPos pos) {
        WaterState.Cell cell = cell(level, pos);
        return cell == null ? 0 : cell.residual;
    }

    public static double trackedVaporGrams(Level level, BlockPos pos) {
        WaterState.Cell cell = cell(level, pos);
        return cell == null ? 0 : cell.vapor;
    }

    public static int groundwaterUnits(Level level, BlockPos pos) {
        return level instanceof ServerLevel server ? WaterState.get(server).groundwater.getOrDefault(new ChunkPos(pos).toLong(), 0) : 0;
    }

    public static double waterTemperatureK(Level level, BlockPos pos) {
        WaterState.Cell cell = cell(level, pos);
        if (cell != null && cell.temperature > 0) return cell.temperature;
        return level.hasChunkAt(pos) ? Math.max(273.15, HydrologyApi.temperature(level, pos, false).kelvin()) : 293.15;
    }

    public static boolean setWaterTemperatureK(ServerLevel level, BlockPos pos, double kelvin) {
        WaterState state = WaterState.get(level);
        if (!Double.isFinite(kelvin) || kelvin <= 0 || !liquidPosition(level, pos)
                || surfaceWaterMassGrams(level, pos) <= 0 || !state.canStore(pos)) return false;
        state.mutate(pos).temperature = kelvin;
        state.track(pos);
        return true;
    }

    public static double vaporDensity(Level level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return 0;
        return vaporDensity(level, pos, HydrologyApi.temperature(level, pos, false).kelvin());
    }

    private static double vaporDensity(Level level, BlockPos pos, double airK) {
        return ambientVaporDensity(level, pos, airK) + trackedVaporGrams(level, pos);
    }

    private static double ambientVaporDensity(Level level, BlockPos pos, double airK) {
        return dev.real.hydrology.HydrologyApi.ambientHumidity01(level, pos) * WaterCycle.saturation(airK);
    }

    public static double relativeHumidity01(Level level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return 0;
        double airK = HydrologyApi.temperature(level, pos, false).kelvin();
        return Math.clamp(vaporDensity(level, pos, airK) / WaterCycle.saturation(airK), 0, 1);
    }

    public static WaterMode mode(ServerLevel level) {
        return WaterState.get(level.getServer().overworld()).mode;
    }

    public static void setMode(ServerLevel level, WaterMode mode) {
        var state = WaterState.get(level.getServer().overworld());
        if (state.readOnly) return;
        state.mode = mode;
        state.setDirty();
    }
}
