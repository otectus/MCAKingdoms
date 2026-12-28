package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure aftermath & conservation models: reversible world-edit journal records, occupation
 * mandates preserving original cultural/sovereign identity, shared civic+warfare uprising IDs,
 * humane captive lifecycles (zero children / zero dual lockup), wound/revival reconciliation,
 * and reconstruction tasks (§5, §6, §8, A12, A15).
 */
public final class AftermathModel {
    private AftermathModel() {
    }

    public enum CaptiveStatus {
        HELD,
        EXCHANGED,
        RANSOMED,
        RESCUED,
        EXPIRED_RELEASED
    }

    public enum WoundStatus {
        LIGHT_WOUND,
        CONVALESCING,
        RECOVERED,
        DECEASED
    }

    public record WorldEditRecord(
            UUID editId,
            UUID siegeId,
            String dimensionId,
            int x,
            int y,
            int z,
            String priorBlockId,
            String placedBlockId,
            boolean restored,
            boolean preservedPlayerEdit,
            long placedTick,
            String priorStateSnbt) {
        public WorldEditRecord {
            Objects.requireNonNull(editId, "editId");
            Objects.requireNonNull(siegeId, "siegeId");
            dimensionId = WarfareIds.requireNamespaced(dimensionId, "dimensionId");
            priorBlockId = WarfareIds.requireNamespaced(priorBlockId, "priorBlockId");
            placedBlockId = WarfareIds.requireNamespaced(placedBlockId, "placedBlockId");
            if (placedTick < 0) throw new IllegalArgumentException("Negative placedTick");
            priorStateSnbt = WarfareIds.boundedOrEmpty(priorStateSnbt, 2048, "priorStateSnbt");
        }

        public WorldEditRecord(
                UUID editId,
                UUID siegeId,
                String dimensionId,
                int x,
                int y,
                int z,
                String priorBlockId,
                String placedBlockId,
                boolean restored,
                boolean preservedPlayerEdit,
                long placedTick) {
            this(editId, siegeId, dimensionId, x, y, z, priorBlockId, placedBlockId,
                    restored, preservedPlayerEdit, placedTick, "");
        }

        public WorldEditRecord markCleaned(boolean keptPlayerEdit) {
            return new WorldEditRecord(editId, siegeId, dimensionId, x, y, z, priorBlockId, placedBlockId,
                    true, keptPlayerEdit, placedTick, priorStateSnbt);
        }
    }

    /** Preserves original kingdom & culture identity during temporary occupation (A15). */
    public record OccupationRecord(
            UUID settlementId,
            UUID occupierPolityId,
            UUID originalSovereignPolityId,
            String originalKingdomId,
            String originalCultureId,
            int requiredGarrison,
            int fundedGarrison,
            long startedTick,
            long expiresTick,
            boolean active,
            long revision) {
        public OccupationRecord {
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(occupierPolityId, "occupierPolityId");
            Objects.requireNonNull(originalSovereignPolityId, "originalSovereignPolityId");
            if (occupierPolityId.equals(originalSovereignPolityId)) {
                throw new IllegalArgumentException("Polity cannot occupy itself");
            }
            originalKingdomId = WarfareIds.requireNamespaced(originalKingdomId, "originalKingdomId");
            originalCultureId = WarfareIds.boundedOrEmpty(originalCultureId, 128, "originalCultureId");
            if (requiredGarrison < 0 || fundedGarrison < 0 || startedTick < 0 || expiresTick < startedTick || revision < 0) {
                throw new IllegalArgumentException("Invalid occupation counters");
            }
        }

        public boolean mandateSustained() {
            return active && fundedGarrison >= requiredGarrison;
        }

        public OccupationRecord lift() {
            return new OccupationRecord(settlementId, occupierPolityId, originalSovereignPolityId,
                    originalKingdomId, originalCultureId, requiredGarrison, fundedGarrison,
                    startedTick, expiresTick, false, revision + 1L);
        }
    }

    /** Single deterministic rebellion ID shared across civic and warfare (prevents dual uprisings). */
    public record UprisingCase(
            UUID rebellionId,
            UUID settlementId,
            UUID polityId,
            int dissentLevel,
            boolean petitionFiled,
            boolean escalatedToUnrest,
            String sourceSystem,
            boolean resolved,
            long openedTick,
            long revision) {
        public UprisingCase {
            Objects.requireNonNull(rebellionId, "rebellionId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(polityId, "polityId");
            if (dissentLevel < 0 || dissentLevel > 100 || openedTick < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid uprising case metrics");
            }
            sourceSystem = WarfareIds.requireToken(sourceSystem, "sourceSystem");
        }

        public static UUID sharedRebellionId(UUID polityId, UUID settlementId, long campaignEpoch) {
            return WarfareIds.deterministic("uprising:" + polityId + ":" + settlementId + ":" + campaignEpoch);
        }
    }

    /** Humane military captive lifecycle; forbids children and dual civic/criminal detention. */
    public record CaptiveRecord(
            UUID captiveId,
            UUID subjectId,
            UUID holderPolityId,
            UUID originPolityId,
            boolean isChild,
            boolean civicCriminalCustodyActive,
            CaptiveStatus status,
            long capturedTick,
            long humaneExpiryTick,
            long ransomAmount,
            long revision) {
        public CaptiveRecord {
            Objects.requireNonNull(captiveId, "captiveId");
            Objects.requireNonNull(subjectId, "subjectId");
            Objects.requireNonNull(holderPolityId, "holderPolityId");
            Objects.requireNonNull(originPolityId, "originPolityId");
            if (isChild) {
                throw new IllegalArgumentException("warfare.mcakingdoms.captive.child_forbidden");
            }
            if (civicCriminalCustodyActive) {
                throw new IllegalArgumentException("warfare.mcakingdoms.captive.dual_lockup_forbidden");
            }
            Objects.requireNonNull(status, "status");
            if (capturedTick < 0 || humaneExpiryTick < capturedTick || ransomAmount < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid captive counters");
            }
        }

        public CaptiveRecord transition(CaptiveStatus nextStatus) {
            return new CaptiveRecord(captiveId, subjectId, holderPolityId, originPolityId,
                    false, false, nextStatus, capturedTick, humaneExpiryTick, ransomAmount, revision + 1L);
        }
    }

    public record WoundRecord(
            UUID soldierId,
            UUID settlementId,
            WoundStatus status,
            long woundedTick,
            long recoverAtTick,
            boolean revivalApplied,
            String uniqueReceiptKey,
            long revision) {
        public WoundRecord {
            Objects.requireNonNull(soldierId, "soldierId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(status, "status");
            if (woundedTick < 0 || recoverAtTick < woundedTick || revision < 0) {
                throw new IllegalArgumentException("Invalid wound timeline");
            }
            uniqueReceiptKey = WarfareIds.requireNonBlankBounded(uniqueReceiptKey, 128, "uniqueReceiptKey");
        }

        public WoundRecord recover() {
            return new WoundRecord(soldierId, settlementId, WoundStatus.RECOVERED,
                    woundedTick, recoverAtTick, revivalApplied, uniqueReceiptKey, revision + 1L);
        }
    }

    public record ReconstructionTask(
            UUID taskId,
            UUID settlementId,
            UUID warId,
            String structureTag,
            int materialsRequired,
            int materialsDelivered,
            boolean completed,
            long createdTick,
            long revision) {
        public ReconstructionTask {
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(warId, "warId");
            structureTag = WarfareIds.requireToken(structureTag, "structureTag");
            if (materialsRequired < 1 || materialsDelivered < 0 || createdTick < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid reconstruction counters");
            }
        }

        public ReconstructionTask contributeMaterials(int units) {
            if (completed || units <= 0) return this;
            int total = Math.min(materialsRequired, materialsDelivered + units);
            boolean done = total >= materialsRequired;
            return new ReconstructionTask(taskId, settlementId, warId, structureTag,
                    materialsRequired, total, done, createdTick, revision + 1L);
        }
    }
}
