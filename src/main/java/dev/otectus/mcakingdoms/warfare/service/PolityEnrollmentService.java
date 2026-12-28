package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.phys.AABB;

import java.util.*;

/**
 * Bounded-batch settlement enrollment into native polities and independent councils (§4).
 * Uses recognized governments when present, honors external/excluded flags, never loads chunks
 * to census towns, and never treats unloaded towns as empty.
 */
public final class PolityEnrollmentService {
    private static final Map<MinecraftServer, PolityEnrollmentService> INSTANCES = new WeakHashMap<>();
    private static final int PRIORITY_QUEUE_LIMIT = 256;
    private static final double NEIGHBOR_RANGE_SQ = 2048.0 * 2048.0;

    private final MinecraftServer server;
    private final Deque<UUID> priorityQueue = new ArrayDeque<>();
    private int scanOffset = 0;

    private PolityEnrollmentService(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    public static PolityEnrollmentService get(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("PolityEnrollmentService requires server thread");
        }
        return INSTANCES.computeIfAbsent(server, PolityEnrollmentService::new);
    }

    public static void clear(MinecraftServer server) {
        INSTANCES.remove(server);
    }

    public void enqueue(UUID settlementId) {
        if (settlementId == null || priorityQueue.size() >= PRIORITY_QUEUE_LIMIT || priorityQueue.contains(settlementId)) {
            return;
        }
        priorityQueue.addLast(settlementId);
    }

    /** Immediately enrolls or refreshes one settlement on the server thread when needed interactively. */
    public boolean ensureEnrolled(UUID settlementId) {
        if (!server.isSameThread() || settlementId == null || !WarfareConfig.enabled()) {
            return false;
        }
        if (!WarfareConfig.get(WarfareConfig.NativeWarfare.ENABLED, Boolean.TRUE)) {
            return false;
        }
        WarfareCommandService commands = WarfareCommandService.get(server);
        if (!commands.store().writable()) {
            return false;
        }
        try {
            KingdomsService kingdoms = McaKingdomsApi.get(server);
            var view = kingdoms.getSettlement(settlementId);
            if (view.isEmpty()) return false;
            enrollSingle(commands, kingdoms, view.get());
            priorityQueue.remove(settlementId);
            return true;
        } catch (IllegalStateException notReady) {
            return false;
        }
    }

    /** Runs at most one configured batch per call, updating priority discoveries then rolling page scans. */
    public int processBatch() {
        if (!server.isSameThread() || !WarfareConfig.enabled()) {
            return 0;
        }
        if (!WarfareConfig.get(WarfareConfig.NativeWarfare.ENABLED, Boolean.TRUE)) {
            return 0;
        }
        WarfareCommandService commands = WarfareCommandService.get(server);
        if (!commands.store().writable()) {
            return 0;
        }
        KingdomsService kingdoms;
        try {
            kingdoms = McaKingdomsApi.get(server);
        } catch (IllegalStateException notReady) {
            return 0;
        }

        int budget = WarfareConfig.get(WarfareConfig.Limits.ENROLLMENT_BATCH_SIZE, 8);
        int processed = 0;

        while (processed < budget && !priorityQueue.isEmpty()) {
            UUID id = priorityQueue.pollFirst();
            if (id != null) {
                kingdoms.getSettlement(id).ifPresent(view -> enrollSingle(commands, kingdoms, view));
                processed++;
            }
        }

        if (processed < budget) {
            int limit = Math.max(1, Math.min(64, budget - processed));
            List<SettlementView> page = kingdoms.getSettlementPage(Optional.empty(), scanOffset, limit);
            if (page.isEmpty()) {
                scanOffset = 0;
            } else {
                for (SettlementView view : page) {
                    enrollSingle(commands, kingdoms, view);
                    processed++;
                }
                scanOffset = page.size() < limit ? 0 : scanOffset + page.size();
            }
        }
        return processed;
    }

    private void enrollSingle(WarfareCommandService commands, KingdomsService kingdoms, SettlementView view) {
        long simTick = commands.store().current().clock.simTick();
        boolean excluded = view.externalRefs().containsKey("excluded");
        boolean pendingMerge = false;
        boolean ruinOrPlaceholder = false;
        String externalClaim = view.externalRefs().getOrDefault("recruits_claim",
                view.externalRefs().getOrDefault("living_villages", ""));

        PolityModel.CensusSnapshot census = captureLoadedCensus(view, simTick);
        Set<UUID> neighbors = computeRegionalNeighbors(commands, view);

        commands.enrollOrUpdateSettlement(
                null, view, census, externalClaim, excluded, pendingMerge, ruinOrPlaceholder, neighbors);
    }

    /** Captures resident/adult counts strictly from already-loaded chunks; unloaded settlements stay unverified. */
    private PolityModel.CensusSnapshot captureLoadedCensus(SettlementView view, long simTick) {
        if (WarfareConfig.get(WarfareConfig.NativeWarfare.USE_CIVIC_BRIDGE_IF_AVAILABLE, true)
                && OptionalRealmsHook.get().isCivicEnabled()) {
            var civic = OptionalRealmsHook.get().civicSettlement(server, view.id());
            if (civic.isPresent()) {
                var c = civic.get();
                return new PolityModel.CensusSnapshot(
                        true, c.residents(), c.adults(), Math.max(1, c.adults() / 3),
                        c.nutritionAvailable(), c.treasuryValue(), "civic_bridge", simTick);
            }
        }

        ServerLevel level = server.getLevel(view.dimension());
        int chunkX = view.anchor().getX() >> 4;
        int chunkZ = view.anchor().getZ() >> 4;
        if (level == null || !level.hasChunk(chunkX, chunkZ)) {
            return PolityModel.CensusSnapshot.unverified(simTick, "unloaded_chunk");
        }

        double r = Math.min(128.0, Math.max(24.0, view.radius()));
        AABB area = new AABB(view.anchor()).inflate(r, 48.0, r);
        int adults = 0;
        int children = 0;
        for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, area)) {
            if (entity.isRemoved() || !entity.isAlive() || dev.otectus.mcakingdoms.compat.EntityFilters.isExcluded(entity)) continue;
            if (entity instanceof AbstractVillager villager) {
                if (villager.isBaby()) children++;
                else adults++;
                continue;
            }
            ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
            if (key != null && "mca".equals(key.getNamespace())
                    && ("male_villager".equals(key.getPath()) || "female_villager".equals(key.getPath()))) {
                if (entity.isBaby()) children++;
                else adults++;
            }
        }
        int total = adults + children;
        int poolCap = Math.max(0, WarfareConfig.get(WarfareConfig.Limits.PROFESSIONAL_POOL_PER_TOWN, 24));
        int reserveCap = Math.min(poolCap, Math.max(0, adults - WarfareConfig.get(WarfareConfig.Limits.CIVILIAN_FLOOR_RESERVE, 4)));
        // NW-09 / SPEC-03: loaded entity scan cannot verify granary food stock — never invent adults * 6.
        return new PolityModel.CensusSnapshot(
                true, total, adults, reserveCap, 0L, 0L, "loaded_scan_food_unknown", simTick);
    }

    /** Server-only bounded regional discovery of other enrolled settlements; never auto-reveals to clients. */
    private static Set<UUID> computeRegionalNeighbors(WarfareCommandService commands, SettlementView view) {
        var existing = commands.store().current().settlements;
        if (existing.isEmpty()) return Set.of();
        String dim = view.dimension().location().toString();
        Set<UUID> neighbors = new LinkedHashSet<>();
        for (var other : existing.values()) {
            if (other.settlementId().equals(view.id())) continue;
            if (!other.dimensionId().equals(dim)) continue;
            double dx = other.anchorX() - (double) view.anchor().getX();
            double dz = other.anchorZ() - (double) view.anchor().getZ();
            if (dx * dx + dz * dz <= NEIGHBOR_RANGE_SQ) {
                neighbors.add(other.sovereignPolityId());
                if (neighbors.size() >= 16) break;
            }
        }
        return Set.copyOf(neighbors);
    }
}
