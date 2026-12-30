package com.hyeep.createdeepseafix.mixin;

import com.hyeep.createdeepseafix.FloaterFixLogic;
import com.maxenonyme.createsubmarine.submarine.block.entity.FloaterBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Invalidates the shared cluster caches when a floater enters or leaves a level.
 * The check is limited to {@code FloaterBlockEntity}, so chests, machines and other
 * block entities do not disturb the cache.
 */
@Mixin(BlockEntity.class)
public abstract class BlockEntityMixin {
    @Inject(method = "setLevel", at = @At("HEAD"))
    private void createDeepSeaFix$onSetLevel(Level level, CallbackInfo callbackInfo) {
        if ((Object)this instanceof FloaterBlockEntity) {
            FloaterFixLogic.invalidateClusters();
        }
    }

    @Inject(method = "setRemoved", at = @At("HEAD"))
    private void createDeepSeaFix$onSetRemoved(CallbackInfo callbackInfo) {
        if ((Object)this instanceof FloaterBlockEntity) {
            FloaterFixLogic.invalidateClusters();
        }
    }
}
