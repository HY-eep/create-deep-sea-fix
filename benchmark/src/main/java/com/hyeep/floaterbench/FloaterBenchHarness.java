package com.hyeep.floaterbench;

import com.maxenonyme.createsubmarine.submarine.block.entity.FloaterBlockEntity;
import com.mojang.logging.LogUtils;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.block.BlockEntitySubLevelActor;
import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.joml.Vector3d;
import org.slf4j.Logger;

/**
 * Deterministic benchmark.  A 16x16x19 stone tank is built at y=260..280; inside it a
 * 10x10x5 stone hull with a 10x10 layer of floaters is assembled into a Sable sub-level.
 * The test then measures 100 server ticks.
 */
public final class FloaterBenchHarness {
    private static final Logger LOG = LogUtils.getLogger();
    private static final boolean ENABLED = Boolean.getBoolean("floaterbench");
    private static final BlockPos SHIP_ORIGIN = new BlockPos(511, 275, 511);
    private static final int BENCH_TICKS = 100;

    private static int startupTicks;
    private static int phase = -1;
    private static int phaseTicks;
    private static ServerSubLevel ship;
    private static ServerPlayer player;
    private static int floaterCount;
    private static long benchStartNanos;
    private static long lastTickStartNanos;
    private static long benchTickNanos;
    private static int benchTicksDone;

    private FloaterBenchHarness() {
    }

    public static void onServerTickPre(ServerTickEvent.Pre event) {
        if (ENABLED) {
            lastTickStartNanos = System.nanoTime();
        }
    }

    public static void onServerTickPost(ServerTickEvent.Post event) {
        if (!ENABLED) {
            return;
        }
        if (phase == 4 && lastTickStartNanos != 0L) {
            benchTickNanos += System.nanoTime() - lastTickStartNanos;
        }

        MinecraftServer server = event.getServer();
        if (server == null || server.getPlayerList().getPlayers().isEmpty()) {
            return;
        }

        try {
            switch (phase) {
                case -1 -> waitForPlayer(server);
                case 0 -> phase0Prepare(server);
                case 1 -> phase1Build(server);
                case 2 -> phase2Assemble(server);
                case 3 -> phase3Settle(server);
                case 4 -> phase4Benchmark(server);
                default -> {
                }
            }
        } catch (Throwable throwable) {
            LOG.error("[floater-bench] harness failed in phase {}", phase, throwable);
            phase = 99;
        }
    }

    private static void command(MinecraftServer server, ServerLevel level, String command) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withSuppressedOutput(),
                command
        );
    }

    private static void waitForPlayer(MinecraftServer server) {
        startupTicks++;
        if (startupTicks < 80) {
            return;
        }
        player = server.getPlayerList().getPlayers().get(0);
        phase = 0;
        phaseTicks = 0;
        LOG.info("[floater-bench] setup starting; player={}", player.getName().getString());
    }

    private static void phase0Prepare(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (phaseTicks == 0) {
            command(server, level, "gamemode creative @a");
            command(server, level, "forceload add 500 500 540 540");
            command(server, level, "time set day");
            command(server, level, "weather clear");
            command(server, level, "tp Hy0214 512 300 512 180 37");
        }
        phaseTicks++;
        if (phaseTicks < 40) {
            return;
        }
        phase = 1;
        phaseTicks = 0;
        LOG.info("[floater-bench] phase0 complete (chunk force-loaded, player moved)");
    }

    private static void phase1Build(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (phaseTicks == 0) {
            // 16x16 internal water tank, floor at y=260, walls to y=280, water y=261..279.
            command(server, level, "fill 503 260 503 520 260 520 minecraft:stone");
            command(server, level, "fill 503 261 503 520 280 503 minecraft:stone");
            command(server, level, "fill 503 261 520 520 280 520 minecraft:stone");
            command(server, level, "fill 503 261 504 503 280 519 minecraft:stone");
            command(server, level, "fill 520 261 504 520 280 519 minecraft:stone");
            command(server, level, "fill 504 261 504 519 279 519 minecraft:water");

            // 10x10x5 stone hull + 10x10 layer of floaters.
            command(server, level, "fill 507 270 507 516 274 516 minecraft:stone");
            command(server, level, "fill 507 275 507 516 275 516 create_submarine:floater");
            LOG.info("[floater-bench] built tank and 100-floater raft at {}", SHIP_ORIGIN);
        }
        phaseTicks++;
        if (phaseTicks < 30) {
            return;
        }
        phase = 2;
        phaseTicks = 0;
    }

    private static void phase2Assemble(MinecraftServer server) {
        ServerLevel level = server.overworld();
        if (phaseTicks == 0) {
            SubLevelAssemblyHelper.GatherResult gather = SubLevelAssemblyHelper.gatherConnectedBlocks(
                    SHIP_ORIGIN, level, 5000,
                    (fromPos, fromState, toPos, toState, direction) ->
                            !toState.isAir() && toState.getFluidState().isEmpty()
            );
            LOG.info("[floater-bench] gather state={} blocks={} box={}",
                    gather.assemblyState(),
                    gather.blocks() == null ? -1 : gather.blocks().size(),
                    gather.boundingBox());
            if (gather.blocks() == null) {
                phase = 99;
                return;
            }
            ship = SubLevelAssemblyHelper.assembleBlocks(level, SHIP_ORIGIN, gather.blocks(), gather.boundingBox());
            if (ship == null) {
                LOG.error("[floater-bench] assembleBlocks returned null");
                phase = 99;
                return;
            }
            floaterCount = countFloaters(ship);
            LOG.info("[floater-bench] assembled sub-level {} with {} floaters, mass={}",
                    ship.getUniqueId(), floaterCount, ship.getMassTracker().getMass());
        }
        phaseTicks++;
        if (phaseTicks < 30) {
            return;
        }
        phase = 3;
        phaseTicks = 0;
    }

    private static void phase3Settle(MinecraftServer server) {
        if (phaseTicks == 0) {
            logShip("settled");
        }
        phaseTicks++;
        if (phaseTicks < 20) {
            return;
        }
        BenchCounters.reset();
        benchStartNanos = System.nanoTime();
        benchTickNanos = 0;
        benchTicksDone = 0;
        phase = 4;
        phaseTicks = 0;
        LOG.info("[floater-bench] benchmark started: 100 ticks; floaters={} ship={}",
                floaterCount, ship.getUniqueId());
    }

    private static void phase4Benchmark(MinecraftServer server) {
        phaseTicks++;
        benchTicksDone++;

        if (phaseTicks % 20 == 0) {
            LOG.info("[floater-bench] t={} fluidLevel={} fluidChunk={} handle={} velObj={} velSub={} wake={} impulse={}",
                    phaseTicks, BenchCounters.fluidLevelCalls, BenchCounters.fluidChunkCalls,
                    BenchCounters.handleCalls, BenchCounters.velocityObjectCalls,
                    BenchCounters.velocitySubCalls, BenchCounters.wakeUpCalls, BenchCounters.impulseCalls);
        }

        if (phaseTicks < BENCH_TICKS) {
            return;
        }

        long elapsedNanos = System.nanoTime() - benchStartNanos;
        double mspt = benchTickNanos / (double) benchTicksDone / 1_000_000.0;
        LOG.info("[floater-bench] RESULT ticks={} fluidLevel={} fluidChunk={} handle={} velObj={} velSub={} wake={} impulse={} avgTickMs={}",
                benchTicksDone, BenchCounters.fluidLevelCalls, BenchCounters.fluidChunkCalls,
                BenchCounters.handleCalls, BenchCounters.velocityObjectCalls,
                BenchCounters.velocitySubCalls, BenchCounters.wakeUpCalls, BenchCounters.impulseCalls,
                String.format("%.4f", mspt));
        logShip("after-" + BENCH_TICKS + "ticks");
        phase = 5;
        phaseTicks = 0;
    }

    private static int countFloaters(ServerSubLevel subLevel) {
        int count = 0;
        for (BlockEntitySubLevelActor actor : subLevel.getPlot().getBlockEntityActors()) {
            if (actor instanceof FloaterBlockEntity) {
                count++;
            }
        }
        return count;
    }

    private static void logShip(String tag) {
        if (ship == null) {
            return;
        }
        Vector3d position = new Vector3d(ship.logicalPose().position());
        Vector3d velocity = new Vector3d();
        RigidBodyHandle handle = RigidBodyHandle.of(ship);
        if (handle != null) {
            handle.getLinearVelocity(velocity);
        }
        LOG.info("[floater-bench] {} position=({}, {}, {}) velocity=({}, {}, {}) mass={} floaters={}",
                tag, position.x, position.y, position.z,
                velocity.x, velocity.y, velocity.z,
                ship.getMassTracker().getMass(), floaterCount);
    }
}
