package dev.real.hydrology;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;

final class WaterJar extends Item {
    private static final String VOLUME = "real_hydrology_units";

    WaterJar(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack jar = player.getItemInHand(hand);
        boolean pouring = player.isShiftKeyDown();
        var hit = getPlayerPOVHitResult(level, player, pouring ? ClipContext.Fluid.NONE : ClipContext.Fluid.ANY);
        if (hit.getType() != HitResult.Type.BLOCK) return InteractionResultHolder.pass(jar);
        if (level instanceof ServerLevel server) {
            int before = Math.clamp(jar.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                    .copyTag().getInt(VOLUME), 0, WaterBalance.CAPACITY);
            BlockPos target = pouring ? hit.getBlockPos().relative(hit.getDirection()) : hit.getBlockPos();
            int after = before;
            if (pouring && before > 0 && server.mayInteract(player, target)
                    && player.mayUseItemAt(target, hit.getDirection(), jar)) {
                int amount = Math.min(before, WaterBalance.CAPACITY - SurfaceWater.units(server, target));
                if (SurfaceWater.add(server, target, amount)) after -= amount;
            } else if (!pouring) {
                for (int amount = WaterBalance.CAPACITY - before; amount > 0; amount--) {
                    if (SurfaceWater.take(server, target, amount, cell -> server.getWorldBorder().isWithinBounds(cell)
                            && server.mayInteract(player, cell) && player.mayUseItemAt(cell, hit.getDirection(), jar))) {
                        after += amount;
                        break;
                    }
                }
            }
            if (after != before) {
                int units = after;
                CustomData.update(DataComponents.CUSTOM_DATA, jar, tag -> {
                    if (units == 0) tag.remove(VOLUME);
                    else tag.putInt(VOLUME, units);
                });
            }
            player.displayClientMessage(Component.translatable("real_hydrology.jar.volume", after,
                    WaterBalance.CAPACITY), true);
        }
        return InteractionResultHolder.sidedSuccess(jar, level.isClientSide());
    }
}
