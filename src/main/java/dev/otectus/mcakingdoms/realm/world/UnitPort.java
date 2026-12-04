package dev.otectus.mcakingdoms.realm.world;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Military units another mod executes (Recruits), in provider-neutral terms. The implementation is loaded by
 * reflection only when the provider is installed; loaded entities only, server thread only.
 */
public interface UnitPort {
    record Unit(UUID id, UUID owner, String type, BlockPos pos, boolean alive) { }

    String provider();

    /** The owner's own soldier units within {@code radius} blocks (workers and other non-combat units excluded). */
    List<Unit> ownedNear(ServerLevel level, UUID owner, BlockPos pos, int radius);

    Optional<Unit> unit(ServerLevel level, UUID id);
}
