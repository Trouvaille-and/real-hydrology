package dev.real.hydrology;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.Locale;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

final class HydrologyEvents {
    private HydrologyEvents() {}

    static void register() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(HydrologyEvents::onChunkLoad);
        bus.addListener(HydrologyEvents::onChunkUnload);
        bus.addListener(HydrologyEvents::onTick);
        bus.addListener(HydrologyEvents::onCommands);
    }

    private static void onChunkLoad(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            HydrologySimulation.chunkLoad(level, chunk.getPos());
        }
    }

    private static void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            HydrologySimulation.chunkUnload(level, event.getChunk().getPos());
        }
    }

    private static void onTick(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) HydrologySimulation.tick(level);
    }

    private static void onCommands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("real").then(Commands.literal("hydrology")
                .then(Commands.literal("debug")
                        .executes(context -> debug(context.getSource(), BlockPos.containing(context.getSource().getPosition())))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(context -> debug(context.getSource(), BlockPosArgument.getLoadedBlockPos(context, "pos")))))
                .then(Commands.literal("mode")
                        .executes(context -> {
                            var mode = HydrologySimulation.mode(context.getSource().getLevel());
                            context.getSource().sendSuccess(() -> Component.literal(mode.name()), false);
                            return 1;
                        })
                        .then(Commands.argument("mode", StringArgumentType.word())
                                .requires(source -> source.hasPermission(2))
                                .suggests((context, builder) -> {
                                    for (WaterMode mode : WaterMode.values()) builder.suggest(mode.name());
                                    return builder.buildFuture();
                                })
                                .executes(context -> {
                                    try {
                                        var mode = WaterMode.valueOf(StringArgumentType.getString(context, "mode").toUpperCase(Locale.ROOT));
                                        var level = context.getSource().getLevel();
                                        if (WaterState.get(level.getServer().overworld()).readOnly) {
                                            context.getSource().sendFailure(Component.literal("Unsupported hydrology save version."));
                                            return 0;
                                        }
                                        HydrologySimulation.setMode(level, mode);
                                        context.getSource().sendSuccess(() -> Component.literal(mode.name()), true);
                                        return 1;
                                    } catch (IllegalArgumentException ignored) {
                                        context.getSource().sendFailure(Component.literal("Expected REAL, BALANCED or LENIENT."));
                                        return 0;
                                    }
                                })))
                .then(Commands.literal("temperature")
                        .requires(source -> source.hasPermission(2))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .then(Commands.argument("kelvin", DoubleArgumentType.doubleArg(1, 10_000))
                                        .executes(context -> {
                                            var pos = BlockPosArgument.getLoadedBlockPos(context, "pos");
                                            double kelvin = DoubleArgumentType.getDouble(context, "kelvin");
                                            if (!HydrologySimulation.setWaterTemperatureK(context.getSource().getLevel(), pos, kelvin)) {
                                                context.getSource().sendFailure(Component.literal("No water at that position or simulation unavailable."));
                                                return 0;
                                            }
                                            return debug(context.getSource(), pos);
                                        }))))));
    }

    private static int debug(net.minecraft.commands.CommandSourceStack source, BlockPos pos) {
        ServerLevel level = source.getLevel();
        double mass = HydrologySimulation.surfaceWaterMassGrams(level, pos);
        int units = SurfaceWater.units(level, pos);
        double vapor = HydrologySimulation.trackedVaporGrams(level, pos);
        int groundwater = HydrologySimulation.groundwaterUnits(level, pos);
        double humidity = HydrologySimulation.relativeHumidity01(level, pos);
        double kelvin = HydrologySimulation.waterTemperatureK(level, pos);
        var provider = dev.real.hydrology.api.HydrologyApi.temperatureProviderId(level, pos);
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "%s  %d unit  %.3f g liquid (%.3f g remainder)  %.3f g tracked vapor  %.1f%% RH  %d unit groundwater  %.2f K  %s  %s",
                pos.toShortString(), units, mass, mass - units * (double) WaterCycle.GRAMS_PER_UNIT,
                vapor, humidity * 100, groundwater, kelvin, provider, HydrologySimulation.mode(level))), false);
        return 1;
    }
}
