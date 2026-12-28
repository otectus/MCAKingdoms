package dev.otectus.mcakingdoms.compat.warringnations;

import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalApi;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;

import java.util.*;

/**
 * Forge 1.20.1 status stub for Warring Nations.
 *
 * <p>Warring Nations targets NeoForge 1.21.1 (with FTB Teams/Chunks); no Forge 1.20.1 release exists.
 * Exposes the exact same API contract reporting {@link ProviderAvailability#UNAVAILABLE_LOADER} cleanly.
 */
public final class WarringNationsBridge {
    public static final String MOD_ID = "warringnations";
    public static final String TESTED_VERSION = "4.0.0 (NeoForge 1.21.1 only)";
    private static final String MSG = "Warring Nations bridge is only available on NeoForge 1.21.1; unavailable on Forge 1.20.1.";

    private WarringNationsBridge() {
    }

    public static void setup() {
        ExternalPoliticalApi.setBackend(new ExternalPoliticalApi.Backend() {
            @Override public ProviderInfo status(MinecraftServer server) { return WarringNationsBridge.status(server); }
            @Override public List<NationSummary> nations(MinecraftServer server) { return List.of(); }
            @Override public List<ActiveWarSummary> activeWars(MinecraftServer server) { return List.of(); }
            @Override public TerritoryOverlap overlapForSettlement(MinecraftServer server, SettlementView settlement) {
                return TerritoryOverlap.unavailable(MOD_ID, ProviderAvailability.UNAVAILABLE_LOADER, MSG);
            }
        });
    }

    public static void clear(MinecraftServer server) {
        // Stateless on Forge 1.20.1.
    }

    public static ProviderInfo status(MinecraftServer server) {
        return new ProviderInfo(MOD_ID, ProviderAvailability.UNAVAILABLE_LOADER, "", MSG);
    }

    public static List<NationSummary> nations(MinecraftServer server) {
        return List.of();
    }

    public static List<ActiveWarSummary> activeWars(MinecraftServer server) {
        return List.of();
    }

    public static TerritoryOverlap overlapForSettlement(MinecraftServer server, SettlementView settlement) {
        return TerritoryOverlap.unavailable(MOD_ID, ProviderAvailability.UNAVAILABLE_LOADER, MSG);
    }

    private static final long MAX_DIRECT_FOOTPRINT_CHUNKS = 4_096L;

    /** Immutable snapshot shared with cross-loader correlation unit tests. */
    public record Snapshot(
            ProviderAvailability status,
            String version,
            Map<UUID, NationSummary> nationsById,
            Map<String, Map<Long, UUID>> chunkOwnerByDim,
            Map<UUID, Map<UUID, String>> relationsByNation,
            List<ActiveWarSummary> activeWars,
            long readAtTick,
            long eventGeneration,
            String diagnostic) {
        public Snapshot {
            status = status == null ? ProviderAvailability.FAILED : status;
            version = version == null ? "" : version;
            nationsById = nationsById == null ? Map.of() : Map.copyOf(nationsById);
            chunkOwnerByDim = chunkOwnerByDim == null ? Map.of() : chunkOwnerByDim;
            relationsByNation = relationsByNation == null ? Map.of() : relationsByNation;
            activeWars = activeWars == null ? List.of() : List.copyOf(activeWars);
            diagnostic = diagnostic == null ? "" : diagnostic;
        }

        public static Snapshot unavailable(ProviderAvailability status, String version, String diagnostic) {
            return new Snapshot(status, version, Map.of(), Map.of(), Map.of(), List.of(), 0L, 0L, diagnostic);
        }
    }

    /** Pure deterministic overlap correlation shared across loaders for contract parity verification. */
    public static TerritoryOverlap correlate(Snapshot snap, String dimensionId, SettlementBounds bounds) {
        if (snap == null || snap.status() != ProviderAvailability.READY) {
            return TerritoryOverlap.unavailable(MOD_ID,
                    snap == null ? ProviderAvailability.FAILED : snap.status(),
                    snap == null ? "no snapshot" : snap.diagnostic());
        }
        int minCx = bounds.minX() >> 4;
        int maxCx = bounds.maxX() >> 4;
        int minCz = bounds.minZ() >> 4;
        int maxCz = bounds.maxZ() >> 4;
        long width = (long) maxCx - (long) minCx + 1L;
        long height = (long) maxCz - (long) minCz + 1L;
        if (width <= 0L || height <= 0L) {
            return new TerritoryOverlap(MOD_ID, ProviderAvailability.READY, OverlapKind.UNCLAIMED,
                    List.of(), Map.of(), 0, Map.of(), List.of(), snap.readAtTick(), snap.diagnostic());
        }
        long fullChunksLong = width > (Long.MAX_VALUE / height) ? Long.MAX_VALUE : width * height;
        int totalChunks = (int) Math.min(Integer.MAX_VALUE, fullChunksLong);
        Map<Long, UUID> dimClaims = snap.chunkOwnerByDim().getOrDefault(dimensionId, Map.of());

        Map<UUID, Integer> counts = new LinkedHashMap<>();
        if (!dimClaims.isEmpty()) {
            if (fullChunksLong <= MAX_DIRECT_FOOTPRINT_CHUNKS && fullChunksLong <= (long) dimClaims.size() * 4L) {
                for (int cx = minCx; cx <= maxCx; cx++) {
                    for (int cz = minCz; cz <= maxCz; cz++) {
                        UUID owner = dimClaims.get(ChunkPos.asLong(cx, cz));
                        if (owner != null && snap.nationsById().containsKey(owner)) {
                            counts.merge(owner, 1, Integer::sum);
                        }
                    }
                }
            } else {
                for (Map.Entry<Long, UUID> entry : dimClaims.entrySet()) {
                    UUID owner = entry.getValue();
                    if (owner == null || !snap.nationsById().containsKey(owner)) continue;
                    long packed = entry.getKey();
                    int cx = ChunkPos.getX(packed);
                    int cz = ChunkPos.getZ(packed);
                    if (cx >= minCx && cx <= maxCx && cz >= minCz && cz <= maxCz) {
                        counts.merge(owner, 1, Integer::sum);
                    }
                }
            }
        }
        if (counts.isEmpty()) {
            return new TerritoryOverlap(MOD_ID, ProviderAvailability.READY, OverlapKind.UNCLAIMED,
                    List.of(), Map.of(), totalChunks, Map.of(), List.of(), snap.readAtTick(), snap.diagnostic());
        }
        List<NationSummary> nations = counts.keySet().stream()
                .map(snap.nationsById()::get)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt((NationSummary n) -> counts.getOrDefault(n.nationId(), 0)).reversed()
                        .thenComparing(NationSummary::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        Set<UUID> overlappingIds = counts.keySet();
        OverlapKind kind;
        if (nations.size() > 1) {
            kind = OverlapKind.CONTESTED;
        } else {
            int claimed = counts.getOrDefault(nations.get(0).nationId(), 0);
            kind = claimed >= totalChunks ? OverlapKind.SINGLE_FULL : OverlapKind.SINGLE_PARTIAL;
        }
        Map<UUID, String> relations = nations.size() == 1
                ? snap.relationsByNation().getOrDefault(nations.get(0).nationId(), Map.of())
                : Map.of();
        List<ActiveWarSummary> relevantWars = snap.activeWars().stream()
                .filter(w -> overlappingIds.contains(w.attackerId()) || overlappingIds.contains(w.defenderId()))
                .toList();
        return new TerritoryOverlap(MOD_ID, ProviderAvailability.READY, kind,
                nations, counts, totalChunks, relations, relevantWars, snap.readAtTick(), snap.diagnostic());
    }
}
