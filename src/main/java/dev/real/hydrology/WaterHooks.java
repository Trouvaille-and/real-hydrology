package dev.real.hydrology;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

public final class WaterHooks {
    private WaterHooks() {}

    /** Client rendering and entity drift use the same transfer thresholds as the simulation. */
    public static Vec3 flow(BlockGetter level, BlockPos pos, FluidState state) {
        if ((!state.is(Fluids.WATER) && !state.is(Fluids.FLOWING_WATER))
                || !level.getBlockState(pos).is(Blocks.WATER)) return null;
        return SurfaceWater.flow(level, pos);
    }

    public static boolean finiteMode(Level level) {
        return !(level instanceof ServerLevel server) || HydrologySimulation.mode(server) != WaterMode.LENIENT;
    }

    public static boolean pourIntoWater(Level level, BlockPos pos, Player player, ItemStack stack,
                                        net.minecraft.core.Direction face) {
        if (level instanceof ServerLevel server && HydrologySimulation.mode(server) == WaterMode.LENIENT) return false;
        if (!SurfaceWater.pourBucket(level, pos, cell -> player == null || level.mayInteract(player, cell)
                && player.mayUseItemAt(cell, face, stack))) return false;
        level.playSound(player, pos, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS);
        level.gameEvent(player, net.minecraft.world.level.gameevent.GameEvent.FLUID_PLACE, pos);
        return true;
    }

    public static boolean tickWater(ServerLevel level, BlockPos pos, FluidState state) {
        if (!state.is(Fluids.WATER) && !state.is(Fluids.FLOWING_WATER)) return false;
        if (level.getBlockState(pos).is(Blocks.WATER)) {
            HydrologySimulation.watch(level, pos);
            if (HydrologySimulation.mode(level) == WaterMode.LENIENT) return false;
            SurfaceWater.step(level, pos);
        }
        // Water inside a waterlogged block stays in that block until collected.
        return true;
    }

    public static InteractionResultHolder<ItemStack> takeShallowWater(Level level, Player player,
                                                                      InteractionHand hand, BlockHitResult hit) {
        if (hit.getType() != HitResult.Type.BLOCK) return null;
        if (level instanceof ServerLevel server && HydrologySimulation.mode(server) == WaterMode.LENIENT) return null;
        BlockPos pos = hit.getBlockPos();
        int units = SurfaceWater.units(level, pos);
        if (units == 0 || units >= WaterBalance.CAPACITY) return null;
        ItemStack held = player.getItemInHand(hand);
        if (!(level instanceof ServerLevel server)) return InteractionResultHolder.success(held);
        boolean taken = SurfaceWater.take(server, pos, WaterBalance.CAPACITY, cell ->
                server.getWorldBorder().isWithinBounds(cell) && server.mayInteract(player, cell)
                        && player.mayUseItemAt(cell, hit.getDirection(), held));
        if (!taken) {
            player.displayClientMessage(Component.translatable("real_hydrology.bucket.insufficient"), true);
            return InteractionResultHolder.fail(held);
        }
        server.playSound(null, pos, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS);
        return InteractionResultHolder.consume(ItemUtils.createFilledResult(held, player, new ItemStack(Items.WATER_BUCKET)));
    }
}
