package com.hyeep.floaterbench.mixin;

import com.hyeep.floaterbench.BenchCounters;
import com.maxenonyme.createsubmarine.submarine.compartment.CompartmentTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Counts the two realFluidState overloads used by the floater water scan. */
@Mixin(value = CompartmentTracker.class, remap = false)
public abstract class CompartmentTrackerMixin {
    @Inject(
            method = "realFluidState(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;",
            at = @At("HEAD"),
            remap = false
    )
    private static void floaterBench$countLevel(Level level, BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
        BenchCounters.fluidLevelCalls++;
    }

    @Inject(
            method = "realFluidState(Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;",
            at = @At("HEAD"),
            remap = false
    )
    private static void floaterBench$countChunk(ChunkAccess chunk, BlockPos pos, CallbackInfoReturnable<FluidState> cir) {
        BenchCounters.fluidChunkCalls++;
    }
}
