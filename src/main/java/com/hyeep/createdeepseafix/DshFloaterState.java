package com.hyeep.createdeepseafix;

import com.maxenonyme.createsubmarine.submarine.block.entity.FloaterBlockEntity;
import dev.ryanhcode.sable.companion.SubLevelAccess;
import java.util.List;
import net.minecraft.world.level.Level;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * Mutable, per-{@code FloaterBlockEntity} state.  It contains the shared cluster cache,
 * the shared per-tick Sable snapshot and the reusable math objects that replace the
 * per-force {@code new Vector3d}/{@code new Quaterniond} allocations.
 *
 * <p>Server ticking is single-threaded, so plain fields and reusable vectors are safe.</p>
 */
public final class DshFloaterState {
    // Cluster graph cache.
    public List<FloaterBlockEntity> cluster;
    public long clusterCacheTick = -1L;
    public int clusterEpoch = -1;
    public FloaterBlockEntity master;
    public FloaterBlockEntity probe;

    // Per-floater pressure timer and pending force.
    public int pressureCounter;
    public Vector3d recordedForceVec;

    // Shared Sable snapshot, refreshed once per cluster per game tick on the master.
    public long sharedTick = -1L;
    public SubLevelAccess sharedSub;
    public Object sharedHandle;
    public Vector3dc sharedVel;
    public double sharedVelY;
    public boolean sharedSealed;
    public Level sharedParentLevel;

    // Cluster-level water surface, sampled at a representative probe floater.
    public double surfaceY = -999.0;
    public long surfaceUntil = -1L;
    public int surfaceEpoch = -1;
    public SubLevelAccess surfaceSub;

    // Reusable math objects (no per-tick allocation).
    public final Vector3d positionScratch = new Vector3d();
    public final Vector3d surfaceScratch = new Vector3d();
    public final Vector3d forceScratch = new Vector3d();
    public final Quaterniond orientationScratch = new Quaterniond();
}
