package com.hyeep.floaterbench;

import com.mojang.logging.LogUtils;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.slf4j.Logger;

/**
 * Test-only harness (never shipped).  It builds a 10x10 floater raft in a
 * controlled water tank, assembles it into a Sable sub-level, and logs
 * instrumentation counters from {@link BenchCounters}.
 */
@Mod(FloaterBenchTestMod.MOD_ID)
public final class FloaterBenchTestMod {
    public static final String MOD_ID = "floater_bench_test";
    private static final Logger LOG = LogUtils.getLogger();

    public FloaterBenchTestMod(IEventBus modBus, ModContainer container) {
        LOG.info("[floater-bench] test harness constructed; enabled={}",
                Boolean.getBoolean("floaterbench"));
        if (FMLEnvironment.dist == Dist.CLIENT) {
            LOG.info("[floater-bench] client side present");
        }
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Pre.class, FloaterBenchHarness::onServerTickPre);
        NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, FloaterBenchHarness::onServerTickPost);
    }
}
