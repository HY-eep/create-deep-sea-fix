package com.hyeep.createdeepseafix.mixin;

import com.hyeep.createdeepseafix.DshFloaterAccess;
import com.hyeep.createdeepseafix.DshFloaterState;
import com.hyeep.createdeepseafix.FloaterFixLogic;
import com.maxenonyme.createsubmarine.CreateSubmarine;
import com.maxenonyme.createsubmarine.submarine.block.entity.FloaterBlockEntity;
import com.maxenonyme.createsubmarine.submarine.config.HullStrengthConfig;
import com.maxenonyme.createsubmarine.submarine.config.SubmarineConfig;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Replaces the five hot paths that the 2.2.4 performance report identified:
 *
 * <ol>
 *   <li>per-tick 200-block water scans on every floater,</li>
 *   <li>a 5-tick, per-floater BFS cluster cache,</li>
 *   <li>double {@code getCluster()} work in {@code sable$physicsTick},</li>
 *   <li>per-block chunk lookups inside the water scan,</li>
 *   <li>per-force {@code Vector3d}/{@code Quaterniond} allocations.</li>
 * </ol>
 */
@Mixin(value = FloaterBlockEntity.class, remap = false)
public abstract class FloaterBlockEntityMixin implements DshFloaterAccess {
    @Unique
    private DshFloaterState dsh$floaterState;

    @Shadow
    private static void burst(Level level, BlockPos pos) {
        throw new AssertionError();
    }

    @Shadow
    private static void checkCrash(Level subLevel, BlockPos localPos, Level parentLevel, BlockPos parentPos, Vector3dc vel) {
        throw new AssertionError();
    }

    @Override
    public DshFloaterState dsh$state() {
        if (dsh$floaterState == null) {
            dsh$floaterState = new DshFloaterState();
        }
        return dsh$floaterState;
    }

    /**
     * @author HY-eep
     * @reason Replace per-floater scans and Sable lookups with cluster-shared caches.
     */
    @Overwrite
    public static void serverTick(Level level, BlockPos pos, FloaterBlockEntity be) {
        DshFloaterState state = FloaterFixLogic.state(be);
        FloaterBlockEntity master = FloaterFixLogic.getMaster(be);
        DshFloaterState masterState = FloaterFixLogic.state(master);
        FloaterFixLogic.refreshShared(master, level);

        SubLevelAccess ship = masterState.sharedSub;
        boolean sealed = ship != null && masterState.sharedSealed;

        boolean pressureDue = ++state.pressureCounter >= FloaterFixLogic.PRESSURE_CHECK_INTERVAL;
        if (pressureDue) {
            state.pressureCounter = 0;
        }

        if (ship == null) {
            return;
        }

        Vector3d worldPos = state.positionScratch;
        worldPos.set(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
        ship.logicalPose().transformPosition(worldPos);

        if (pressureDue && sealed) {
            BlockPos worldBlockPos = BlockPos.containing(worldPos.x, worldPos.y, worldPos.z);
            int threshold = FloaterFixLogic.PRESSURE_THRESHOLD;
            BlockState blockState = level.getBlockState(pos);
            Optional<HullStrengthConfig.HullProperty> property = HullStrengthConfig.getFor(blockState);
            if (property.isPresent()) {
                threshold = property.get().maxWaterDepth();
            }

            double surfaceY = FloaterFixLogic.getSurface(master, level);
            int waterAbove;
            if (surfaceY > -998.0) {
                // The cluster shares one surface sample; the integer count above a block
                // is simply the distance from that surface back to the block.
                waterAbove = (int)Math.ceil(surfaceY) - 1 - worldBlockPos.getY();
            } else {
                Level worldLevel = masterState.sharedParentLevel != null ? masterState.sharedParentLevel : level;
                waterAbove = FloaterFixLogic.countWaterAbove(worldLevel, worldBlockPos);
            }
            if (waterAbove > threshold) {
                burst(level, pos);
                return;
            }
        }

        Level parentLevel = masterState.sharedParentLevel;
        if (parentLevel == null) {
            return;
        }

        BlockPos parentPos = BlockPos.containing(worldPos.x, worldPos.y, worldPos.z);
        double localWaterSurfaceY = FloaterFixLogic.getSurface(master, level);
        double depth = localWaterSurfaceY - (worldPos.y - 0.5);
        boolean isUnderWater = depth > 0.0;

        if (!isUnderWater) {
            if (sealed) {
                checkCrash(level, pos, parentLevel, parentPos, masterState.sharedVel);
            }
            return;
        }

        if (sealed) {
            checkCrash(level, pos, parentLevel, parentPos, masterState.sharedVel);
        }

        double submergedRatio = Math.max(0.0, Math.min(1.0, depth));
        double distanceToSurface = localWaterSurfaceY - worldPos.y;
        double targetVelY = Math.max(-0.1, Math.min(1.0, distanceToSurface));
        double perceivedVelY = Math.max(-0.2, Math.min(0.2, masterState.sharedVelY));
        double errorY = targetVelY - perceivedVelY;
        double forceMult = SubmarineConfig.BALLAST_FORCE_MULTIPLIER.get();
        double liftPerFloater = SubmarineConfig.FLOATER_LIFT.get();
        double forceToApply = errorY * liftPerFloater * 0.12 * forceMult * submergedRatio;
        if (Double.isFinite(forceToApply)) {
            FloaterFixLogic.applyForce(state, ship, masterState.sharedHandle, forceToApply);
        }
    }

    /**
     * @author HY-eep
     * @reason The original scans through the Level overload, doing one chunk lookup per
     *         scanned block.  Resolve the chunk once, and let the shared cluster surface
     *         make this method rare instead of per-tick-per-floater.
     */
    @Overwrite
    private static int countWaterAbove(Level level, BlockPos pos) {
        return FloaterFixLogic.countWaterAbove(level, pos);
    }

    /**
     * @author HY-eep
     * @reason Share the cluster list between all members and extend its lifetime from
     *         5 ticks to 100 ticks, with an epoch invalidation on topology changes.
     */
    @Overwrite
    public List<FloaterBlockEntity> getCluster() {
        return FloaterFixLogic.getCluster((FloaterBlockEntity)(Object)this);
    }

    /**
     * @author HY-eep
     * @reason Return the cached master directly instead of re-running the BFS.
     */
    @Overwrite
    private FloaterBlockEntity getMaster() {
        return FloaterFixLogic.getMaster((FloaterBlockEntity)(Object)this);
    }

    /**
     * @author HY-eep
     * @reason Fetch the cluster once, let only the master aggregate, and drop the
     *         redundant {@code getMaster()} + {@code getCluster()} pair.
     */
    @Overwrite
    public void sable$physicsTick(ServerSubLevel sub, RigidBodyHandle handle, double timeStep) {
        FloaterFixLogic.physicsTick((FloaterBlockEntity)(Object)this, sub, timeStep);
    }
}
