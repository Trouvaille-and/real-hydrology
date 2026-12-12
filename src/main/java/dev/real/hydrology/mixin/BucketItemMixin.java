package dev.real.hydrology.mixin;

import dev.real.hydrology.WaterHooks;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BucketItem.class)
abstract class BucketItemMixin extends Item {
    private BucketItemMixin(Properties properties) {
        super(properties);
    }

    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void realHydrology$takeShallowWater(Level level, Player player, InteractionHand hand,
                                                CallbackInfoReturnable<InteractionResultHolder<ItemStack>> cir) {
        if (!player.getItemInHand(hand).is(Items.BUCKET)) return;
        var hit = getPlayerPOVHitResult(level, player, ClipContext.Fluid.ANY);
        var result = WaterHooks.takeShallowWater(level, player, hand, hit);
        if (result != null) cir.setReturnValue(result);
    }

    @Inject(method = "emptyContents(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;Lnet/minecraft/world/item/ItemStack;)Z",
            at = @At("HEAD"), cancellable = true)
    private void realHydrology$pourIntoWater(Player player, Level level, BlockPos pos,
                                                     BlockHitResult hit, ItemStack container,
                                                     CallbackInfoReturnable<Boolean> cir) {
        if (this == Items.WATER_BUCKET && WaterHooks.finiteMode(level) && !level.dimensionType().ultraWarm()
                && level.getBlockState(pos).is(Blocks.WATER)) {
            cir.setReturnValue(WaterHooks.pourIntoWater(level, pos, player,
                    container == null ? new ItemStack(Items.WATER_BUCKET) : container,
                    hit == null ? net.minecraft.core.Direction.UP : hit.getDirection()));
        }
    }
}
