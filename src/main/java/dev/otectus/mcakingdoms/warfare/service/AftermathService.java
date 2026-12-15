package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.warfare.domain.*;

import java.util.*;

/**
 * Executes aftermath mechanics with strict identity and asset conservation:
 * funded occupation preserving original settlement identity, shared civic+warfare uprising IDs,
 * captive custody (forbidding children and dual lockup), wound revival/receipt deduplication,
 * and post-war physical reconstruction (§5, §6, §8, A15).
 */
public final class AftermathService {
    private AftermathService() {
    }

    public static AftermathModel.OccupationRecord establishOccupation(
            WarfareState state,
            UUID settlementId,
            UUID occupierPolityId,
            int requiredGarrison,
            int fundedGarrison,
            long durationTicks) {
        PolityModel.SettlementMilitaryProfile prof = state.settlements.get(settlementId);
        if (prof == null) throw new IllegalArgumentException("warfare.mcakingdoms.settlement.unknown");
        long now = state.clock.simTick();
        // Keep original kingdom, culture, and recognized sovereign identity intact (never rewrite identity).
        AftermathModel.OccupationRecord occ = new AftermathModel.OccupationRecord(
                settlementId, occupierPolityId, prof.sovereignPolityId(),
                prof.recognizedKingdomId(), prof.cultureId(),
                requiredGarrison, fundedGarrison, now, Math.addExact(now, Math.max(2400L, durationTicks)),
                true, state.revision + 1L);
        state.occupations.put(settlementId, occ);
        state.settlements.put(settlementId, new PolityModel.SettlementMilitaryProfile(
                prof.settlementId(), prof.dimensionId(), prof.anchorX(), prof.anchorY(), prof.anchorZ(), prof.radius(),
                prof.sovereignPolityId(), occupierPolityId, prof.recognizedKingdomId(), prof.cultureId(),
                prof.externalClaimId(), prof.excluded(), prof.pendingMerge(), prof.ruinOrPlaceholder(),
                prof.census(), prof.protection(), prof.knownNeighborPolities(), prof.garrisonNotes(),
                prof.enrolledTick(), prof.revision() + 1L));
        return occ;
    }

    public static AftermathModel.OccupationRecord liftOccupation(WarfareState state, UUID settlementId) {
        AftermathModel.OccupationRecord occ = state.occupations.get(settlementId);
        if (occ == null) return null;
        AftermathModel.OccupationRecord lifted = occ.lift();
        state.occupations.put(settlementId, lifted);
        PolityModel.SettlementMilitaryProfile prof = state.settlements.get(settlementId);
        if (prof != null) {
            state.settlements.put(settlementId, new PolityModel.SettlementMilitaryProfile(
                    prof.settlementId(), prof.dimensionId(), prof.anchorX(), prof.anchorY(), prof.anchorZ(), prof.radius(),
                    occ.originalSovereignPolityId(), null, occ.originalKingdomId(), occ.originalCultureId(),
                    prof.externalClaimId(), prof.excluded(), prof.pendingMerge(), prof.ruinOrPlaceholder(),
                    prof.census(), prof.protection(), prof.knownNeighborPolities(), prof.garrisonNotes(),
                    prof.enrolledTick(), prof.revision() + 1L));
        }
        return lifted;
    }

    /** Creates or escalates a single unified uprising shared across civic and warfare (never duplicates). */
    public static AftermathModel.UprisingCase recordDissentOrUprising(
            WarfareState state,
            UUID settlementId,
            UUID polityId,
            long campaignEpoch,
            int dissentDelta,
            boolean petitionFiled,
            String sourceSystem) {
        UUID rebellionId = AftermathModel.UprisingCase.sharedRebellionId(polityId, settlementId, campaignEpoch);
        AftermathModel.UprisingCase existing = state.uprisings.get(rebellionId);
        int nextDissent = Math.max(0, Math.min(100, (existing == null ? 0 : existing.dissentLevel()) + dissentDelta));
        boolean escalated = (existing != null && existing.escalatedToUnrest()) || nextDissent >= 75;
        AftermathModel.UprisingCase updated = new AftermathModel.UprisingCase(
                rebellionId, settlementId, polityId, nextDissent,
                petitionFiled || (existing != null && existing.petitionFiled()),
                escalated, sourceSystem, false,
                existing == null ? state.clock.simTick() : existing.openedTick(),
                (existing == null ? 0L : existing.revision()) + 1L);
        state.uprisings.put(rebellionId, updated);
        return updated;
    }

    public static AftermathModel.CaptiveRecord takeCaptive(
            WarfareState state,
            UUID captiveId,
            UUID subjectId,
            UUID holderPolityId,
            UUID originPolityId,
            boolean isChild,
            boolean civicCriminalCustodyActive,
            long expiryTicks,
            long ransomAmount) {
        long now = state.clock.simTick();
        AftermathModel.CaptiveRecord rec = new AftermathModel.CaptiveRecord(
                captiveId, subjectId, holderPolityId, originPolityId,
                isChild, civicCriminalCustodyActive,
                AftermathModel.CaptiveStatus.HELD, now, Math.addExact(now, Math.max(1200L, expiryTicks)),
                ransomAmount, state.revision + 1L);
        state.captives.put(captiveId, rec);
        return rec;
    }

    /** Applies wound/revival/death once per unique receipt key (prevents cloning and double-drops/awards, A15). */
    public static AftermathModel.WoundRecord recordWoundOrRevivalOnce(
            WarfareState state,
            UUID soldierId,
            UUID settlementId,
            AftermathModel.WoundStatus status,
            String uniqueReceiptKey,
            long convalesceTicks) {
        for (AftermathModel.WoundRecord existing : state.wounds.values()) {
            if (uniqueReceiptKey.equals(existing.uniqueReceiptKey())) {
                return existing;
            }
        }
        long now = state.clock.simTick();
        boolean revived = status == AftermathModel.WoundStatus.CONVALESCING || status == AftermathModel.WoundStatus.RECOVERED;
        AftermathModel.WoundRecord record = new AftermathModel.WoundRecord(
                soldierId, settlementId, status, now, Math.addExact(now, Math.max(200L, convalesceTicks)),
                revived, uniqueReceiptKey, state.revision + 1L);
        state.wounds.put(soldierId, record);

        ForceModel.SoldierRecord sr = state.soldiers.get(soldierId);
        if (sr != null) {
            ForceModel.SoldierStatus sStatus = switch (status) {
                case LIGHT_WOUND, CONVALESCING -> ForceModel.SoldierStatus.WOUNDED;
                case RECOVERED -> ForceModel.SoldierStatus.FIT;
                case DECEASED -> ForceModel.SoldierStatus.DEAD;
            };
            state.soldiers.put(soldierId, sr.withStatusAndMetrics(
                    sStatus, sr.readiness(), sr.cohesion(), sr.fatigue(), sr.morale(),
                    status == AftermathModel.WoundStatus.DECEASED ? 0.0 : Math.max(0.25, sr.healthRatio()),
                    "aftermath:" + status.name().toLowerCase(Locale.ROOT)));
        }
        return record;
    }

    public static AftermathModel.ReconstructionTask deliverReconstructionMaterials(
            WarfareState state, UUID taskId, UUID settlementId, UUID warId,
            String structureTag, int requiredUnits, int deliveredUnits) {
        AftermathModel.ReconstructionTask task = state.reconstructions.getOrDefault(
                taskId,
                new AftermathModel.ReconstructionTask(taskId, settlementId, warId, structureTag,
                        requiredUnits, 0, false, state.clock.simTick(), 1L));
        AftermathModel.ReconstructionTask updated = task.contributeMaterials(deliveredUnits);
        state.reconstructions.put(taskId, updated);
        return updated;
    }
}
