package com.hyeep.createdeepseafix;

import com.maxenonyme.createsubmarine.CreateSubmarine;
import com.maxenonyme.createsubmarine.submarine.block.entity.FloaterBlockEntity;
import com.maxenonyme.createsubmarine.submarine.compartment.CompartmentTracker;
import com.maxenonyme.createsubmarine.submarine.util.SablePhysicsHelper;
import com.maxenonyme.createsubmarine.submarine.util.SubLevelRegistry;
import dev.ryanhcode.sable.api.physics.force.QueuedForceGroup;
import dev.ryanhcode.sable.companion.SableCompanion;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.material.FluidState;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Pure server-side implementation of the optimized floater bookkeeping.
 *
 * <p>Behavior is kept in line with Create Deep Seas 2.2.4: the same 20-tick pressure
 * interval, the same 50-block default pressure threshold, the same 200-block water
 * column limit, the same lift formula and the same queued point-force aggregation.
 * The changes are purely about how often the expensive data is computed.</p>
 */
public final class FloaterFixLogic {
    public static final int PRESSURE_THRESHOLD = 50;
    public static final int PRESSURE_CHECK_INTERVAL = 20;
    public static final int MAX_WATER_SCAN = 200;

    /** Cluster membership is shared by every floater in the cluster and refreshed this often. */
    public static final int CLUSTER_REFRESH_TICKS = 100;

    /** A known water surface is reused for this many game ticks. */
    public static final int WATER_SURFACE_REFRESH_TICKS = 20;

    /** If no water was found, retry sooner so an entering ship starts floating quickly. */
    public static final int DRY_SURFACE_REFRESH_TICKS = 5;

    /**
     * Incremented whenever a floater block entity is loaded, placed or removed.  It is a
     * cheap global epoch: a cache from a previous topology is never reused, without
     * needing any per-block change listener in the rest of the mod.
     */
    private static volatile int clusterEpoch;

    private FloaterFixLogic() {
    }

    public static void invalidateClusters() {
        clusterEpoch++;
    }

    public static DshFloaterState state(FloaterBlockEntity be) {
        return ((DshFloaterAccess)(Object)be).dsh$state();
    }

    /**
     * Returns the shared connected cluster for {@code be}.  The BFS is performed once per
     * cluster per {@link #CLUSTER_REFRESH_TICKS}, and the resulting list is installed on
     * every member, so the next member asking does not repeat the traversal.
     */
    public static List<FloaterBlockEntity> getCluster(FloaterBlockEntity be) {
        Level level = be.getLevel();
        if (level == null) {
            return List.of(be);
        }

        DshFloaterState state = state(be);
        long tick = level.getGameTime();
        List<FloaterBlockEntity> known = state.cluster;
        if (known != null
                && state.clusterEpoch == clusterEpoch
                && tick - state.clusterCacheTick < CLUSTER_REFRESH_TICKS
                && state.master != null) {
            return known;
        }

        int epoch = clusterEpoch;
        Block floaterBlock = CreateSubmarine.FLOATER.get();
        List<FloaterBlockEntity> cluster = new ArrayList<>();
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        BlockPos origin = be.getBlockPos();
        queue.add(origin);
        visited.add(origin);

        while (!queue.isEmpty()) {
            BlockPos current = queue.poll();
            if (level.getBlockEntity(current) instanceof FloaterBlockEntity member) {
                cluster.add(member);
                for (Direction dir : Direction.values()) {
                    BlockPos next = current.relative(dir);
                    if (!visited.contains(next) && level.getBlockState(next).getBlock() == floaterBlock) {
                        visited.add(next);
                        queue.add(next);
                    }
                }
            }
        }

        FloaterBlockEntity master = be;
        FloaterBlockEntity probe = be;
        for (FloaterBlockEntity member : cluster) {
            BlockPos pos = member.getBlockPos();
            if (pos.compareTo(master.getBlockPos()) < 0) {
                master = member;
            }
            // The lowest block of the cluster is the best single probe: if it is above
            // the water, the whole rigid cluster is above the water.
            if (pos.getY() < probe.getBlockPos().getY()) {
                probe = member;
            }
        }

        List<FloaterBlockEntity> shared = List.copyOf(cluster);
        for (FloaterBlockEntity member : cluster) {
            DshFloaterState memberState = state(member);
            memberState.cluster = shared;
            memberState.clusterCacheTick = tick;
            memberState.clusterEpoch = epoch;
            memberState.master = master;
            memberState.probe = probe;
        }
        return shared;
    }

    public static FloaterBlockEntity getMaster(FloaterBlockEntity be) {
        getCluster(be);
        DshFloaterState state = state(be);
        return state.master != null ? state.master : be;
    }

    /**
     * Refreshes the Sable handle/velocity once per cluster per game tick.  Every floater
     * used to call {@code SablePhysicsHelper} itself, and the helper allocates a new
     * {@code RigidBodyHandle} and a new velocity vector on every call.
     */
    public static void refreshShared(FloaterBlockEntity master, Level level) {
        DshFloaterState state = state(master);
        long tick = level.getGameTime();
        if (state.sharedTick == tick) {
            return;
        }
        state.sharedTick = tick;

        SubLevelAccess sub = SableCompanion.INSTANCE.getContaining(level, master.getBlockPos());
        state.sharedSub = sub;
        Object handle = sub != null ? SablePhysicsHelper.getHandle(sub) : null;
        state.sharedHandle = handle;
        Vector3dc velocity = handle != null ? SablePhysicsHelper.getVelocity(handle) : null;
        state.sharedVel = velocity;
        state.sharedVelY = velocity != null ? velocity.y() : 0.0;
        state.sharedSealed = sub != null && CompartmentTracker.hasAnySealed(sub.getUniqueId());

        Level parent = null;
        if (sub != null) {
            parent = SubLevelRegistry.getLevel(sub.getUniqueId());
            if (parent == null && sub instanceof SubLevel subLevel) {
                parent = subLevel.getLevel();
            }
        }
        state.sharedParentLevel = parent;
    }

    /**
     * Returns the cluster's cached water surface.  It is sampled once per cluster per
     * TTL from the lowest floater, not once per floater per tick.
     */
    public static double getSurface(FloaterBlockEntity master, Level level) {
        DshFloaterState state = state(master);
        SubLevelAccess sub = state.sharedSub;
        Level parent = state.sharedParentLevel;
        if (sub == null || parent == null) {
            return -999.0;
        }

        long tick = level.getGameTime();
        if (state.surfaceSub == sub
                && state.surfaceEpoch == clusterEpoch
                && tick < state.surfaceUntil) {
            return state.surfaceY;
        }

        FloaterBlockEntity probe = state.probe != null ? state.probe : master;
        BlockPos probePos = probe.getBlockPos();
        Vector3d worldProbe = state.surfaceScratch;
        worldProbe.set(probePos.getX() + 0.5, probePos.getY() + 0.5, probePos.getZ() + 0.5);
        sub.logicalPose().transformPosition(worldProbe);
        BlockPos parentPos = BlockPos.containing(worldProbe.x, worldProbe.y, worldProbe.z);

        double surface = computeSurfaceAt(parent, parentPos);
        state.surfaceY = surface;
        state.surfaceUntil = tick + (surface > -998.0 ? WATER_SURFACE_REFRESH_TICKS : DRY_SURFACE_REFRESH_TICKS);
        state.surfaceEpoch = clusterEpoch;
        state.surfaceSub = sub;
        return surface;
    }

    private static double computeSurfaceAt(Level parent, BlockPos parentPos) {
        FluidState fluid = CompartmentTracker.realFluidState(parent, parentPos);
        if (fluid.is(FluidTags.WATER)) {
            float height = fluid.getHeight(parent, parentPos);
            return parentPos.getY() + height + countWaterAbove(parent, parentPos);
        }

        BlockPos below = parentPos.below();
        FluidState belowFluid = CompartmentTracker.realFluidState(parent, below);
        if (belowFluid.is(FluidTags.WATER)) {
            float height = belowFluid.getHeight(parent, below);
            return below.getY() + height + countWaterAbove(parent, below);
        }
        return -999.0;
    }

    /**
     * Same result as the original method, but the chunk is resolved once instead of once
     * per scanned block.  The original called the {@code (Level, BlockPos)} overload in
     * its inner loop, which performs a chunk lookup for every one of the 200 positions.
     */
    public static int countWaterAbove(Level level, BlockPos pos) {
        int x = pos.getX();
        int z = pos.getZ();
        ChunkAccess chunk = level.getChunk(x >> 4, z >> 4, ChunkStatus.FULL, false);
        if (chunk == null) {
            return 0;
        }

        int depth = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int limit = pos.getY() + MAX_WATER_SCAN + 1;
        for (int y = pos.getY() + 1; y < limit; y++) {
            cursor.set(x, y, z);
            if (!CompartmentTracker.realFluidState(chunk, cursor).is(FluidTags.WATER)) {
                break;
            }
            depth++;
        }
        return depth;
    }

    /**
     * Aggregates the pending per-floater forces once per cluster.  Only the cached
     * master does the work; all other floaters read the shared list without another BFS.
     */
    public static void physicsTick(FloaterBlockEntity self, ServerSubLevel sub, double timeStep) {
        DshFloaterState selfState = state(self);
        List<FloaterBlockEntity> cluster = getCluster(self);
        if (selfState.master != null && selfState.master != self) {
            return;
        }

        if (sub.isTrackingIndividualQueuedForces()) {
            QueuedForceGroup forceGroup = sub.getOrCreateQueuedForceGroup(CreateSubmarine.FLOATER_FORCE_GROUP.get());
            Vector3d totalForce = new Vector3d();
            Vector3d centerPos = new Vector3d();
            int count = 0;

            for (FloaterBlockEntity member : cluster) {
                DshFloaterState memberState = state(member);
                if (memberState.recordedForceVec != null) {
                    totalForce.add(memberState.recordedForceVec);
                    BlockPos pos = member.getBlockPos();
                    centerPos.add(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
                    memberState.recordedForceVec = null;
                    count++;
                }
            }

            if (count > 0) {
                centerPos.div(count);
                Vector3d recordVec = totalForce.mul(20.0 * timeStep);
                forceGroup.recordPointForce(centerPos, recordVec);
            }
        } else {
            for (FloaterBlockEntity member : cluster) {
                state(member).recordedForceVec = null;
            }
        }
    }

    /**
     * Applies the buoyancy force using the cluster's cached handle and reusable scratch
     * vectors.  The original method called {@code getHandle} again, allocated a fresh
     * {@code Vector3d} and {@code Quaterniond}, and fetched the velocity a second time.
     */
    public static void applyForce(DshFloaterState state, SubLevelAccess sub, Object handle, double forceY) {
        if (handle == null) {
            return;
        }
        double velocityY = state.sharedVelY;
        double finalForce = Math.abs(velocityY) < 0.01 && forceY < 0.0 ? forceY * 0.1 : forceY;
        Vector3d forceVec = state.forceScratch.set(0.0, finalForce, 0.0);
        sub.logicalPose().orientation().conjugate(state.orientationScratch);
        state.orientationScratch.transform(forceVec);
        SablePhysicsHelper.wakeUp(handle);
        SablePhysicsHelper.applyLinearImpulse(handle, forceVec);
        state.recordedForceVec = forceVec;
    }
}
