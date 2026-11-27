package com.dmzcapf;

import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Companion performance fix v1.1.0 for DMZCA (Dragon Mine Z + MCA Unified), DragonMineZ,
 * and DMZ Ultra on Forge 1.20.1.
 */
@Mod(DmzcaPerfFixMod.MOD_ID)
public final class DmzcaPerfFixMod {
    public static final String MOD_ID = "dmzcapf";
    public static final Logger LOGGER = LoggerFactory.getLogger("DMZCAPerfFix");

    public DmzcaPerfFixMod() {
        LOGGER.info(
            "[DMZCA Perf Fix v1.1.0] Active (transformedClasses={}, rewrittenReflectionCalls={}, optimizedHelpers={}, eliminatedEagerStatsAllocations={}, renderAndTickPatches={})",
            DmzcaPerfMixinPlugin.getTransformedClassCount(),
            DmzcaPerfMixinPlugin.getRewrittenCallCount(),
            DmzcaPerfMixinPlugin.getOptimizedHelperCount(),
            DmzcaPerfMixinPlugin.getEliminatedEagerStatsCount(),
            DmzcaPerfMixinPlugin.getRenderAndTickPatchCount()
        );
    }
}
