package dev.real.hydrology;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

class WaterState extends SavedData {
    private static final int VERSION = 1;
    private static final String NAME = "real_hydrology";
    private static final Factory<WaterState> FACTORY = new Factory<>(WaterState::new, WaterState::load, null);
    final Map<Long, Cell> cells = new LinkedHashMap<>();
    final Map<Long, Integer> groundwater = new LinkedHashMap<>();
    final Map<Long, Set<Long>> storedByChunk = new LinkedHashMap<>();
    final LinkedHashSet<Long> discovery = new LinkedHashSet<>();
    final LinkedHashSet<Long> active = new LinkedHashSet<>();
    final LinkedHashSet<Long> natural = new LinkedHashSet<>();
    WaterMode mode = WaterMode.REAL;
    int scanIndex;
    double exportedHeatJoules;
    double groundwaterHeatJoules;
    boolean readOnly;
    boolean budgetWarning;

    static final class Cell {
        double residual;
        double vapor;
        double temperature;
        double seepage;
        long lastTick = Long.MIN_VALUE;

        boolean empty() {
            return residual == 0 && vapor == 0 && temperature == 0 && seepage == 0;
        }
    }

    static WaterState get(ServerLevel level) {
        var storage = level.getDataStorage();

        return storage.computeIfAbsent(FACTORY, NAME);
    }

    private static WaterState load(CompoundTag tag, HolderLookup.Provider registries) {
        if (tag.getInt("data_version") > VERSION) {
            LogUtils.getLogger().error("Unsupported REAL Hydrology data version {}", tag.getInt("data_version"));
            var unsupported = new WaterState() {
                @Override
                public CompoundTag save(CompoundTag unused, HolderLookup.Provider provider) {
                    return tag.copy();
                }
            };
            unsupported.readOnly = true;
            return unsupported;
        }
        var state = new WaterState();
        state.exportedHeatJoules = finitePositive(tag.getDouble("exported_heat_joules"));
        state.groundwaterHeatJoules = finitePositive(tag.getDouble("groundwater_heat_joules"));
        try {
            state.mode = WaterMode.valueOf(tag.getString("mode"));
        } catch (IllegalArgumentException ignored) {
            // Unversioned worlds use the default.
        }
        for (Tag stored : tag.getList("cells", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) stored;
            var cell = new Cell();
            cell.residual = finitePositive(entry.getDouble("liquid_remainder"));
            cell.vapor = finitePositive(entry.getDouble("vapor"));
            cell.temperature = finitePositive(entry.getDouble("temperature_k"));
            cell.seepage = finitePositive(entry.getDouble("seepage"));
            if (entry.contains("last_tick")) cell.lastTick = entry.getLong("last_tick");
            if (!cell.empty()) {
                long key = entry.getLong("pos");
                state.cells.put(key, cell);
                state.index(BlockPos.of(key));
            }
        }
        for (Tag stored : tag.getList("groundwater", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) stored;
            if (entry.getInt("units") > 0) state.groundwater.put(entry.getLong("chunk"), entry.getInt("units"));
        }
        return state;
    }

    private static double finitePositive(double value) {
        return Double.isFinite(value) && value > 0 ? value : 0;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putInt("data_version", VERSION);
        tag.putString("mode", mode.name());
        tag.putDouble("exported_heat_joules", exportedHeatJoules);
        tag.putDouble("groundwater_heat_joules", groundwaterHeatJoules);
        var cellTags = new ListTag();
        cells.forEach((key, cell) -> {
            if (cell.empty()) return;
            var entry = new CompoundTag();
            entry.putLong("pos", key);
            entry.putDouble("liquid_remainder", cell.residual);
            entry.putDouble("vapor", cell.vapor);
            entry.putDouble("temperature_k", cell.temperature);
            entry.putDouble("seepage", cell.seepage);
            entry.putLong("last_tick", cell.lastTick);
            cellTags.add(entry);
        });
        tag.put("cells", cellTags);
        var groundwaterTags = new ListTag();
        groundwater.forEach((key, units) -> {
            var entry = new CompoundTag();
            entry.putLong("chunk", key);
            entry.putInt("units", units);
            groundwaterTags.add(entry);
        });
        tag.put("groundwater", groundwaterTags);
        return tag;
    }

    Cell cell(BlockPos pos) {
        return cells.get(pos.asLong());
    }

    Cell mutate(BlockPos pos) {
        setDirty();
        return cells.computeIfAbsent(pos.asLong(), key -> {
            index(pos);
            return new Cell();
        });
    }

    private void index(BlockPos pos) {
        storedByChunk.computeIfAbsent(new ChunkPos(pos).toLong(), key -> new HashSet<>()).add(pos.asLong());
    }

    boolean canStore(BlockPos pos) {
        if (readOnly) return false;
        if (cells.containsKey(pos.asLong()) || cells.size() < 262_144) return true;
        warnBudget();
        return false;
    }

    void removeEmpty(BlockPos pos) {
        Cell cell = cell(pos);
        if (cell == null || !cell.empty()) return;
        cells.remove(pos.asLong());
        long chunk = new ChunkPos(pos).toLong();
        var keys = storedByChunk.get(chunk);
        keys.remove(pos.asLong());
        if (keys.isEmpty()) storedByChunk.remove(chunk);
        setDirty();
    }

    void recordHeatJoules(double joules) {
        exportedHeatJoules += joules;
        setDirty();
    }

    void recordGroundHeatJoules(double joules) {
        groundwaterHeatJoules += joules;
        setDirty();
    }

    void track(BlockPos pos) {
        if (readOnly) return;
        if (active.size() < 131_072) {
            natural.remove(pos.asLong());
            active.add(pos.asLong());
        } else {
            warnBudget();
        }
    }

    void trackNatural(BlockPos pos) {
        if (readOnly || active.contains(pos.asLong())) return;
        if (natural.size() < 65_536) natural.add(pos.asLong());
        else warnBudget();
    }

    private void warnBudget() {
        if (!budgetWarning) {
            budgetWarning = true;
            LogUtils.getLogger().warn("REAL Hydrology degraded: phase activity limit reached");
        }
    }

    void loadChunk(ChunkPos chunk) {
        long key = chunk.toLong();

        discovery.add(key);
    }

    void unloadChunk(ChunkPos chunk) {
        if (!discovery.isEmpty() && discovery.getFirst() == chunk.toLong()) scanIndex = 0;
        discovery.remove(chunk.toLong());
    }
}
