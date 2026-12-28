package dev.otectus.mcakingdoms.api.external;

import java.util.*;

/**
 * Immutable read-only external geopolitical context (such as Warring Nations + FTB Teams/Chunks on NeoForge 1.21.1).
 *
 * <p>All territory overlaps returned here represent <strong>association evidence only</strong>—never automatic annexation,
 * crown transfer, claim ownership, or replacement of MCA: Kingdoms' cultural homelands, resident identity, or native
 * governance. External providers remain the sole writers of their own nations, claims, diplomacy, and wars.
 */
public final class ExternalPoliticalContext {
    private ExternalPoliticalContext() {
    }

    public enum ProviderAvailability {
        /** The companion mod is not installed. */
        ABSENT,
        /** The companion mod is installed, but its bridge is turned off in configuration. */
        DISABLED,
        /** The companion mod is not supported on this Minecraft/loader target (e.g. Forge 1.20.1). */
        UNAVAILABLE_LOADER,
        /** Installed build does not expose the expected public API surface. */
        UNSUPPORTED,
        /** Provider read succeeded previously, but the latest refresh failed or exceeded staleness bounds. */
        STALE,
        /** Provider API threw an exception or returned invalid data; fails closed without inventing overlaps. */
        FAILED,
        /** Verified live read from the provider's public API. */
        READY
    }

    public enum OverlapKind {
        /** Verified live snapshot shows zero claimed chunks overlapping this settlement's bounds. */
        UNCLAIMED,
        /** Exactly one external nation claims every chunk overlapping this settlement's bounds. */
        SINGLE_FULL,
        /** Exactly one external nation claims some (not all) chunks overlapping this settlement's bounds. */
        SINGLE_PARTIAL,
        /** Two or more external nations claim chunks overlapping this settlement's bounds; requires explicit review. */
        CONTESTED,
        /** Provider is absent, disabled, unsupported, stale, or failed; absence of evidence is distinct from UNCLAIMED. */
        UNAVAILABLE
    }

    public record ProviderInfo(String providerId, ProviderAvailability availability, String version, String diagnostic) {
        public ProviderInfo {
            providerId = providerId == null ? "" : providerId;
            availability = availability == null ? ProviderAvailability.ABSENT : availability;
            version = version == null ? "" : version;
            diagnostic = diagnostic == null ? "" : diagnostic;
        }

        public boolean ready() {
            return availability == ProviderAvailability.READY;
        }
    }

    public record NationSummary(
            String providerId,
            UUID nationId,
            String name,
            String tag,
            int color,
            UUID leaderId,
            int memberCount,
            int claimCount,
            boolean atWar,
            String tierName,
            String capitalName) {
        public NationSummary {
            providerId = providerId == null ? "" : providerId;
            Objects.requireNonNull(nationId, "nationId");
            name = name == null ? "" : name.strip();
            tag = tag == null ? "" : tag.strip();
            memberCount = Math.max(0, memberCount);
            claimCount = Math.max(0, claimCount);
            tierName = tierName == null ? "" : tierName.strip();
            capitalName = capitalName == null ? "" : capitalName.strip();
        }

        public String displayLabel() {
            return tag.isEmpty() ? name : "[" + tag + "] " + name;
        }
    }

    public record ActiveWarSummary(
            UUID warId,
            UUID attackerId,
            String attackerName,
            UUID defenderId,
            String defenderName,
            String phase,
            int attackerScore,
            int defenderScore) {
        public ActiveWarSummary {
            Objects.requireNonNull(warId, "warId");
            Objects.requireNonNull(attackerId, "attackerId");
            Objects.requireNonNull(defenderId, "defenderId");
            attackerName = attackerName == null ? "" : attackerName;
            defenderName = defenderName == null ? "" : defenderName;
            phase = phase == null ? "" : phase;
        }
    }

    public record TerritoryOverlap(
            String providerId,
            ProviderAvailability status,
            OverlapKind overlap,
            List<NationSummary> overlappingNations,
            Map<UUID, Integer> claimedChunksByNation,
            int totalSettlementChunks,
            Map<UUID, String> publicRelations,
            List<ActiveWarSummary> activeWars,
            long snapshotTick,
            String diagnostic) {
        public TerritoryOverlap {
            providerId = providerId == null ? "" : providerId;
            status = status == null ? ProviderAvailability.ABSENT : status;
            overlap = overlap == null ? OverlapKind.UNAVAILABLE : overlap;
            overlappingNations = overlappingNations == null ? List.of() : List.copyOf(overlappingNations);
            claimedChunksByNation = claimedChunksByNation == null ? Map.of() : Map.copyOf(claimedChunksByNation);
            totalSettlementChunks = Math.max(0, totalSettlementChunks);
            publicRelations = publicRelations == null ? Map.of() : Map.copyOf(publicRelations);
            activeWars = activeWars == null ? List.of() : List.copyOf(activeWars);
            diagnostic = diagnostic == null ? "" : diagnostic;
        }

        public static TerritoryOverlap unavailable(String providerId, ProviderAvailability status, String diagnostic) {
            return new TerritoryOverlap(providerId, status, OverlapKind.UNAVAILABLE, List.of(), Map.of(), 0,
                    Map.of(), List.of(), 0L, diagnostic);
        }

        public boolean hasOverlap() {
            return overlap == OverlapKind.SINGLE_FULL || overlap == OverlapKind.SINGLE_PARTIAL || overlap == OverlapKind.CONTESTED;
        }
    }
}
