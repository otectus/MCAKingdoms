package dev.otectus.mcakingdoms.external;

import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import net.minecraft.server.MinecraftServer;

/**
 * Changes {@link ExternalRuntime} notices when it compares two snapshots of a provider (every
 * {@link CachedProvider#REFRESH_TICKS} ticks). The first snapshot after a start reports every settlement as appeared, so a
 * listener must be idempotent.
 */
public interface ExternalSettlementListener {
    default void appeared(MinecraftServer server, ExternalSettlement settlement) { }

    default void renamed(MinecraftServer server, ExternalSettlement settlement, String oldName) { }

    default void affiliationChanged(MinecraftServer server, ExternalSettlement settlement, java.util.Optional<net.minecraft.resources.ResourceLocation> old) { }
}
