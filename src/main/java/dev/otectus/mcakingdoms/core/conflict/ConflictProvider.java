package dev.otectus.mcakingdoms.core.conflict;

import net.minecraft.server.MinecraftServer;

import java.util.Optional;
import java.util.UUID;

/**
 * Narrow read-only SPI implemented by every conflict system (Native Warfare, Recruits campaigns,
 * Living Realms, Living Villages) so {@link ConflictLedger} can prevent duplicate wars and enforce
 * the longest active truce across providers (SPEC-16 / CO-01).
 */
public interface ConflictProvider {
    String providerId();

    record ActiveConflict(String providerId, UUID conflictId, String powerA, String powerB, String cause, String status) { }

    record TruceWindow(String providerId, String powerA, String powerB, long remainingTicks) { }

    Optional<ActiveConflict> active(MinecraftServer server, String powerA, String powerB);

    Optional<TruceWindow> truce(MinecraftServer server, String powerA, String powerB);

    Optional<String> cause(MinecraftServer server, String powerA, String powerB);

    boolean owns(MinecraftServer server, UUID conflictId);
}
