package net.instaslate.mixin;

import net.instaslate.TemporaryToolStack;
import net.instaslate.ToolBoosts;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.level.ItemLike;

@Mixin(ItemStack.class)
public abstract class ItemStackMixin implements TemporaryToolStack {
    @Unique
    private ToolBoosts.State instaslate$boost;

    @Override
    public ToolBoosts.State instaslate$getBoost() {
        return instaslate$boost;
    }

    @Override
    public void instaslate$setBoost(ToolBoosts.State state) {
        instaslate$boost = state;
    }

    @Inject(method = "copy", at = @At("RETURN"))
    private void instaslate$copyState(CallbackInfoReturnable<ItemStack> cir) {
        ToolBoosts.copyState((ItemStack) (Object) this, cir.getReturnValue());
    }

    @Inject(method = "transmuteCopyIgnoreEmpty", at = @At("HEAD"))
    private void instaslate$restoreBeforeTransmute(ItemLike item, int count, CallbackInfoReturnable<ItemStack> cir) {
        ToolBoosts.restore((ItemStack) (Object) this);
    }

    // Mojang's MAP_CODEC uses this getter for disk serialization, not network packets.
    @Inject(method = "lambda$static$2", at = @At("RETURN"), cancellable = true, remap = false)
    private static void instaslate$saveOriginalTool(ItemStack stack, CallbackInfoReturnable<DataComponentPatch> cir) {
        cir.setReturnValue(ToolBoosts.persistentPatch(stack, cir.getReturnValue()));
    }
}
