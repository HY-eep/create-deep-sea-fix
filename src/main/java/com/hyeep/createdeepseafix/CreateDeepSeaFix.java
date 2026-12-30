package com.hyeep.createdeepseafix;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * A small, version-targeted performance fix for Create Deep Seas 2.2.4.
 *
 * <p>The mod intentionally has no blocks, items, commands or networking.  All of its
 * work happens in {@code FloaterBlockEntityMixin}, which replaces the expensive
 * per-floater water-column scans and BFS cluster lookups with cluster-shared,
 * TTL-cached equivalents.</p>
 */
@Mod(CreateDeepSeaFix.MOD_ID)
public final class CreateDeepSeaFix {
    public static final String MOD_ID = "create_deep_sea_fix";
    public static final String VERSION = "1.0.0";
    private static final Logger LOG = LogUtils.getLogger();

    public CreateDeepSeaFix(IEventBus modBus, ModContainer container) {
        LOG.info("[create-deep-sea-fix] loaded {}; floater cluster/water-scan optimizations active", VERSION);
    }
}
