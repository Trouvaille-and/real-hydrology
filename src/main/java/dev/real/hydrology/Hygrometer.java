package dev.real.hydrology;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class Hygrometer extends Item {
    private static String format(double reading) {
        return String.format(Locale.ROOT, "%.2f", reading);
    }
    Hygrometer(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        if (!level.isClientSide()) {
            BlockPos pos = player.blockPosition();
            int percent = HydrologyApi.relativeHumidity(level, pos);
            if (player.isShiftKeyDown()) {
                BlockPos surface = pos.below();
                player.displayClientMessage(Component.translatable("real_hydrology.humidity.detail", percent,
                        format(HydrologySimulation.trackedVaporGrams(level, pos)),
                        format(HydrologySimulation.surfaceWaterMassGrams(level, surface)),
                        format(HydrologySimulation.waterTemperatureK(level, surface)),
                        HydrologySimulation.groundwaterUnits(level, pos)), true);
            } else {
                player.displayClientMessage(Component.translatable("real_hydrology.humidity", percent), true);
            }
        }
        return InteractionResultHolder.sidedSuccess(player.getItemInHand(hand), level.isClientSide());
    }
}
