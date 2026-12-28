package dev.otectus.mcakingdoms.warfare.domain;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure domain representation of polities, independent town councils, founding protections,
 * verified censuses, and standalone governance petitions.
 */
public final class PolityModel {
    private PolityModel() {
    }

    public enum PolityOrigin {
        RECOGNIZED_GOVERNMENT,
        INDEPENDENT_COUNCIL,
        VOLUNTARY_LEAGUE,
        EXTERNAL_CLAIM
    }

    public enum ControlMode {
        SOVEREIGN,
        PROTECTED,
        TRIBUTARY,
        OCCUPIED,
        SECEDED
    }

    public enum SuccessionRule {
        HEREDITARY,
        COUNCIL_ELECTION,
        SENIOR_CAPTAIN,
        REGENCY_HOLD
    }

    public enum GovernancePetitionState {
        OPEN,
        UNDER_REVIEW,
        APPROVED,
        REJECTED,
        APPEALED,
        EXPIRED
    }

    public record CensusSnapshot(
            boolean verified,
            int inhabitants,
            int adults,
            int reserveCapacity,
            long foodUnits,
            long treasuryReserve,
            String sourceTag,
            long capturedTick) {
        public CensusSnapshot {
            if (inhabitants < 0 || adults < 0 || adults > Math.max(inhabitants, adults)
                    || reserveCapacity < 0 || foodUnits < 0 || treasuryReserve < 0 || capturedTick < 0) {
                throw new IllegalArgumentException("Negative census metric");
            }
            if (!verified) {
                inhabitants = 0;
                adults = 0;
                reserveCapacity = 0;
            }
            sourceTag = WarfareIds.requireNonBlankBounded(sourceTag, 64, "sourceTag");
        }

        public static CensusSnapshot unverified(long simTick, String sourceTag) {
            return new CensusSnapshot(false, 0, 0, 0, 0L, 0L, sourceTag, Math.max(0L, simTick));
        }

        /** Unverified/unloaded towns and empty structures cannot raise offensive armies. */
        public boolean eligibleForOffensiveArmy() {
            return verified && adults >= 4 && reserveCapacity >= 1;
        }

        /** Fact equality ignoring {@code capturedTick}, so unchanged censuses never trigger disk rewrites (SPEC-03 / NW-03). */
        public boolean sameFacts(CensusSnapshot other) {
            if (other == null) return false;
            return verified == other.verified
                    && inhabitants == other.inhabitants
                    && adults == other.adults
                    && reserveCapacity == other.reserveCapacity
                    && foodUnits == other.foodUnits
                    && treasuryReserve == other.treasuryReserve
                    && Objects.equals(sourceTag, other.sourceTag);
        }
    }

    public record ProtectionFlags(
            boolean campaignImmuneUntilExpiry,
            boolean annexationImmuneUntilExpiry,
            long immuneUntilTick,
            boolean underGrace,
            String reasonKey) {
        public ProtectionFlags {
            if (immuneUntilTick < 0) throw new IllegalArgumentException("Negative immunity deadline");
            reasonKey = WarfareIds.boundedOrEmpty(reasonKey, 128, "reasonKey");
        }

        public static ProtectionFlags founding(long currentSimTick, int protectionDays) {
            long until = Math.addExact(Math.max(0L, currentSimTick),
                    Math.max(0L, protectionDays) * WarfareClock.TICKS_PER_DAY);
            return new ProtectionFlags(true, true, until, false,
                    "warfare.mcakingdoms.protection.founding");
        }

        public static ProtectionFlags none() {
            return new ProtectionFlags(false, false, 0L, false, "");
        }

        public boolean offensiveProtectedAt(long simTick) {
            return campaignImmuneUntilExpiry && simTick < immuneUntilTick;
        }

        public boolean annexationProtectedAt(long simTick) {
            return annexationImmuneUntilExpiry && simTick < immuneUntilTick;
        }
    }

    public record Polity(
            UUID id,
            String displayName,
            PolityOrigin origin,
            String kingdomId,
            String cultureId,
            UUID seatSettlementId,
            Set<UUID> memberSettlementIds,
            UUID leaderId,
            String leaderName,
            boolean npcRuled,
            SuccessionRule successionRule,
            UUID regentId,
            String doctrineId,
            String civilizationProfileId,
            Set<UUID> defensePactIds,
            UUID overlordPolityId,
            List<UUID> tributaryIds,
            ControlMode controlMode,
            ProtectionFlags protection,
            long foundedTick,
            long revision) {
        public Polity {
            Objects.requireNonNull(id, "id");
            displayName = WarfareIds.requireNonBlankBounded(displayName, 120, "displayName");
            Objects.requireNonNull(origin, "origin");
            kingdomId = WarfareIds.requireNamespaced(kingdomId, "kingdomId");
            cultureId = WarfareIds.boundedOrEmpty(cultureId, 128, "cultureId");
            Objects.requireNonNull(seatSettlementId, "seatSettlementId");
            memberSettlementIds = Set.copyOf(Objects.requireNonNull(memberSettlementIds, "memberSettlementIds"));
            if (memberSettlementIds.isEmpty()) {
                throw new IllegalArgumentException("Polity must contain at least one member settlement");
            }
            Objects.requireNonNull(leaderId, "leaderId");
            leaderName = WarfareIds.requireNonBlankBounded(leaderName, 80, "leaderName");
            Objects.requireNonNull(successionRule, "successionRule");
            doctrineId = WarfareIds.requireNamespaced(doctrineId, "doctrineId");
            civilizationProfileId = WarfareIds.requireNamespaced(civilizationProfileId, "civilizationProfileId");
            defensePactIds = Set.copyOf(defensePactIds == null ? Set.of() : defensePactIds);
            tributaryIds = List.copyOf(tributaryIds == null ? List.of() : tributaryIds);
            Objects.requireNonNull(controlMode, "controlMode");
            Objects.requireNonNull(protection, "protection");
            if (foundedTick < 0 || revision < 0) throw new IllegalArgumentException("Negative tick/revision");
            if (id.equals(overlordPolityId)) throw new IllegalArgumentException("Polity cannot be its own overlord");
        }

        public Polity withMembersAndSeat(Set<UUID> members, UUID nextSeat, long nextRevision) {
            return new Polity(id, displayName, origin, kingdomId, cultureId, nextSeat, members, leaderId,
                    leaderName, npcRuled, successionRule, regentId, doctrineId, civilizationProfileId,
                    defensePactIds, overlordPolityId, tributaryIds, controlMode, protection, foundedTick, nextRevision);
        }

        public Polity withLeader(UUID nextLeaderId, String nextLeaderName, boolean nextNpcRuled, long nextRevision) {
            return new Polity(id, displayName, origin, kingdomId, cultureId, seatSettlementId, memberSettlementIds,
                    nextLeaderId, nextLeaderName, nextNpcRuled, successionRule, regentId, doctrineId,
                    civilizationProfileId, defensePactIds, overlordPolityId, tributaryIds, controlMode, protection,
                    foundedTick, nextRevision);
        }

        public Polity withIdentity(String nextDisplayName, String nextLeaderName, String nextKingdomId, long nextRevision) {
            return new Polity(id, nextDisplayName, origin, nextKingdomId, cultureId, seatSettlementId, memberSettlementIds,
                    leaderId, nextLeaderName, npcRuled, successionRule, regentId, doctrineId,
                    civilizationProfileId, defensePactIds, overlordPolityId, tributaryIds, controlMode, protection,
                    foundedTick, nextRevision);
        }

        public Polity withReconciledFacts(
                String nextDisplayName,
                PolityOrigin nextOrigin,
                String nextKingdomId,
                Set<UUID> nextMembers,
                UUID nextSeat,
                UUID nextLeaderId,
                String nextLeaderName,
                boolean nextNpcRuled,
                long nextRevision) {
            return new Polity(id, nextDisplayName, nextOrigin, nextKingdomId, cultureId, nextSeat, nextMembers,
                    nextLeaderId, nextLeaderName, nextNpcRuled, successionRule, regentId, doctrineId,
                    civilizationProfileId, defensePactIds, overlordPolityId, tributaryIds, controlMode, protection,
                    foundedTick, nextRevision);
        }
    }

    public record SettlementMilitaryProfile(
            UUID settlementId,
            String dimensionId,
            int anchorX,
            int anchorY,
            int anchorZ,
            int radius,
            UUID sovereignPolityId,
            UUID occupierPolityId,
            String recognizedKingdomId,
            String cultureId,
            String externalClaimId,
            boolean excluded,
            boolean pendingMerge,
            boolean ruinOrPlaceholder,
            CensusSnapshot census,
            ProtectionFlags protection,
            Set<UUID> knownNeighborPolities,
            List<String> garrisonNotes,
            long enrolledTick,
            long revision) {
        public SettlementMilitaryProfile {
            Objects.requireNonNull(settlementId, "settlementId");
            dimensionId = WarfareIds.requireNamespaced(dimensionId, "dimensionId");
            if (radius < 1 || radius > 16384) throw new IllegalArgumentException("Invalid settlement radius: " + radius);
            Objects.requireNonNull(sovereignPolityId, "sovereignPolityId");
            if (sovereignPolityId.equals(occupierPolityId)) {
                throw new IllegalArgumentException("Sovereign polity cannot occupy its own settlement");
            }
            recognizedKingdomId = WarfareIds.requireNamespaced(recognizedKingdomId, "recognizedKingdomId");
            cultureId = WarfareIds.boundedOrEmpty(cultureId, 128, "cultureId");
            externalClaimId = WarfareIds.boundedOrEmpty(externalClaimId, 128, "externalClaimId");
            Objects.requireNonNull(census, "census");
            Objects.requireNonNull(protection, "protection");
            knownNeighborPolities = Set.copyOf(knownNeighborPolities == null ? Set.of() : knownNeighborPolities);
            if (knownNeighborPolities.size() > 64) {
                throw new IllegalArgumentException("Neighbor polity list exceeds bound (64)");
            }
            garrisonNotes = List.copyOf(garrisonNotes == null ? List.of() : garrisonNotes);
            if (garrisonNotes.size() > 32) {
                throw new IllegalArgumentException("Garrison notes exceed bound (32)");
            }
            if (enrolledTick < 0 || revision < 0) throw new IllegalArgumentException("Negative tick/revision");
        }

        public boolean occupied() {
            return occupierPolityId != null;
        }

        /** Defense and mutual aid remain permitted during founding protection unless excluded or ruin. */
        public boolean canDefendAndReceiveAid() {
            return !excluded && !ruinOrPlaceholder && !pendingMerge;
        }

        public boolean canLaunchOffense(long simTick) {
            return canDefendAndReceiveAid()
                    && !occupied()
                    && census.eligibleForOffensiveArmy()
                    && !protection.offensiveProtectedAt(simTick);
        }

        public SettlementMilitaryProfile redirect(UUID survivorSettlementId, UUID seatPolityId, long nextRevision) {
            return new SettlementMilitaryProfile(survivorSettlementId, dimensionId, anchorX, anchorY, anchorZ,
                    radius, seatPolityId, occupierPolityId, recognizedKingdomId, cultureId, externalClaimId,
                    excluded, false, ruinOrPlaceholder, census, protection, knownNeighborPolities, garrisonNotes,
                    enrolledTick, nextRevision);
        }
    }

    public record GovernancePetition(
            UUID id,
            UUID settlementId,
            UUID polityId,
            UUID petitionerId,
            String petitionerName,
            String kind,
            int requiredStanding,
            int petitionerStanding,
            long submittedTick,
            long reviewAfterTick,
            long expiresTick,
            GovernancePetitionState state,
            boolean councilApproved,
            UUID decidedById,
            String decisionReasonKey,
            long revision) {
        public GovernancePetition {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(petitionerId, "petitionerId");
            petitionerName = WarfareIds.requireNonBlankBounded(petitionerName, 80, "petitionerName");
            kind = WarfareIds.requireToken(kind, "kind");
            if (submittedTick < 0 || reviewAfterTick < submittedTick || expiresTick < reviewAfterTick || revision < 0) {
                throw new IllegalArgumentException("Invalid petition timing bounds");
            }
            Objects.requireNonNull(state, "state");
            decisionReasonKey = WarfareIds.boundedOrEmpty(decisionReasonKey, 128, "decisionReasonKey");
        }
    }
}
