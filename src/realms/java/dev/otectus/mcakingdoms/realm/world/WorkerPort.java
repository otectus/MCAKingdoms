package dev.otectus.mcakingdoms.realm.world;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * What Living Realms needs from a worker provider (Villager Workers 2.1.0 today), in provider-neutral terms: no
 * provider class appears here. The implementation is loaded by reflection only when its mod is installed. Every method
 * runs on the server thread and reads or changes loaded entities only; an unloaded worker or area is simply absent.
 */
public interface WorkerPort {
    /** Area kinds a realm job can use: gatherers' areas, the two crafting areas, and storage. */
    enum AreaKind { FARM, GROVE, MINE, FISHERY, PASTURE, WORKSHOP, KITCHEN, STORAGE, OTHER }

    /** {@code works} is the area kind this worker type works ({@code OTHER} for builders, couriers, merchants ...). */
    record Worker(UUID id, UUID owner, String type, AreaKind works, UUID assignedArea, BlockPos pos, boolean alive) { }

    record Area(UUID id, UUID owner, String team, AreaKind kind, BlockPos origin, BlockPos min, BlockPos max) {
        public boolean contains(BlockPos pos) {
            return pos.getX() >= min.getX() && pos.getX() <= max.getX() && pos.getY() >= min.getY() && pos.getY() <= max.getY()
                    && pos.getZ() >= min.getZ() && pos.getZ() <= max.getZ();
        }
    }

    /** The provider's mod id and version, for Server health. */
    String provider();

    Optional<Worker> worker(ServerLevel level, UUID id);

    Optional<Area> area(ServerLevel level, UUID id);

    /** Areas whose box contains {@code pos} or whose origin is within {@code radius} blocks. */
    List<Area> areasNear(ServerLevel level, BlockPos pos, int radius);

    /** Workers whose position is within {@code radius} blocks. */
    List<Worker> workersNear(ServerLevel level, BlockPos pos, int radius);

    /** Assigns the worker to the area (the provider's own assignment); null clears it. */
    boolean assign(ServerLevel level, UUID worker, UUID area);

    /**
     * Adds a craft order for {@code output} to a workshop or kitchen, from the world's own recipe for it, keyed by
     * {@code sourceKey} so the same job never adds two; returns the provider's order id.
     */
    Optional<UUID> addCraftOrder(ServerLevel level, UUID area, ResourceLocation output, String sourceKey);

    boolean removeCraftOrder(ServerLevel level, UUID area, UUID order);

    /** The containers an area holds goods in (storage chests, workshop or kitchen containers), loaded only. */
    List<BlockPos> containers(ServerLevel level, UUID area);
}
