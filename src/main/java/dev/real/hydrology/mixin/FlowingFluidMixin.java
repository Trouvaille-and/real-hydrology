package dev.real.hydrology.mixin;

import dev.real.hydrology.WaterHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(FlowingFluid.class)
abstract class FlowingFluidMixin {
    @Inject(method = "getFlow", at = @At("HEAD"), cancellable = true)
    private void realHydrology$flow(BlockGetter level, BlockPos pos, FluidState state, CallbackInfoReturnable<Vec3> cir) {
        Vec3 flow = WaterHooks.flow(level, pos, state);
        if (flow != null) cir.setReturnValue(flow);
    }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void realHydrology$tick(Level level, BlockPos pos, FluidState state, CallbackInfo ci) {
        if (level instanceof ServerLevel server && WaterHooks.tickWater(server, pos, state)) ci.cancel();
    }
}
