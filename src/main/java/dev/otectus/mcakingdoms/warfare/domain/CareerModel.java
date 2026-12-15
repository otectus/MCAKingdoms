package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain representation of a player's non-royal military career progression,
 * anti-farm merit receipts, equipment custody, leave, memorial, and discharge (§4).
 */
public final class CareerModel {
    private CareerModel() {
    }

    public enum MilitaryRank {
        VOLUNTEER(0, 0),
        REGULAR(50, 1),
        OFFICER_CANDIDATE(150, 2),
        COMMISSIONED_CAPTAIN(350, 3),
        MARSHAL_RECOMMENDED(700, 4);

        public final int requiredMerit;
        public final int tierIndex;

        MilitaryRank(int requiredMerit, int tierIndex) {
            this.requiredMerit = requiredMerit;
            this.tierIndex = tierIndex;
        }

        public static MilitaryRank forMerit(int merit) {
            MilitaryRank best = VOLUNTEER;
            for (MilitaryRank r : values()) {
                if (merit >= r.requiredMerit) best = r;
            }
            return best;
        }
    }

    public enum CareerEntryKind {
        ENLISTMENT,
        DELIVERY,
        RESCUE,
        DEFENSE,
        ESCORT_WITHDRAWAL,
        SCOUTING,
        MEDIATION,
        DRILL,
        PROMOTION,
        COMMENDATION,
        MEMORIAL,
        HONORABLE_DISCHARGE,
        EMERGENCY_LEAVE,
        PENSION
    }

    public record ChronicleEntry(
            long sequence,
            long simTick,
            CareerEntryKind kind,
            UUID settlementId,
            String receiptKey,
            int meritAwarded,
            String noteKey) {
        public ChronicleEntry {
            if (sequence < 1 || simTick < 0 || meritAwarded < 0) {
                throw new IllegalArgumentException("Invalid chronicle numbers");
            }
            Objects.requireNonNull(kind, "kind");
            receiptKey = WarfareIds.boundedOrEmpty(receiptKey, 128, "receiptKey");
            noteKey = WarfareIds.boundedOrEmpty(noteKey, 128, "noteKey");
        }
    }

    public record ServiceCareer(
            UUID playerId,
            UUID polityId,
            UUID homeSettlementId,
            MilitaryRank rank,
            int meritPoints,
            int verifiedDeliveries,
            int verifiedRescues,
            int verifiedDefenses,
            boolean activeDuty,
            boolean borrowedEquipmentOutstanding,
            Set<String> borrowedItemTags,
            long enlistedTick,
            long lastCreditTick,
            Set<String> claimedReceipts,
            List<ChronicleEntry> chronicle,
            boolean marshalRecommended,
            long pensionAccrued,
            long revision) {
        public ServiceCareer {
            Objects.requireNonNull(playerId, "playerId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(homeSettlementId, "homeSettlementId");
            Objects.requireNonNull(rank, "rank");
            if (meritPoints < 0 || verifiedDeliveries < 0 || verifiedRescues < 0 || verifiedDefenses < 0
                    || enlistedTick < 0 || lastCreditTick < 0 || pensionAccrued < 0 || revision < 0) {
                throw new IllegalArgumentException("Negative career counters");
            }
            borrowedItemTags = Set.copyOf(borrowedItemTags == null ? Set.of() : borrowedItemTags);
            claimedReceipts = Set.copyOf(claimedReceipts == null ? Set.of() : claimedReceipts);
            chronicle = List.copyOf(chronicle == null ? List.of() : chronicle);
        }

        public static ServiceCareer enlist(
                UUID playerId, UUID polityId, UUID homeSettlementId, Set<String> borrowedTags, long simTick) {
            Set<String> borrowed = borrowedTags == null ? Set.of() : Set.copyOf(borrowedTags);
            var entry = new ChronicleEntry(1L, simTick, CareerEntryKind.ENLISTMENT, homeSettlementId,
                    "enlist:" + polityId + ":" + simTick, 0, "warfare.mcakingdoms.career.enlisted");
            return new ServiceCareer(
                    playerId, polityId, homeSettlementId, MilitaryRank.VOLUNTEER, 0, 0, 0, 0,
                    true, !borrowed.isEmpty(), borrowed, simTick, simTick,
                    Set.of(), List.of(entry), false, 0L, 1L);
        }

        /**
         * Awards verified service merit, rejecting duplicate receipt keys, friendly-loss incidents,
         * self-created disturbances, or trivial movement claims (§4).
         */
        public ServiceCareer recordVerifiedService(
                CareerEntryKind kind,
                UUID settlementId,
                String receiptKey,
                int points,
                boolean trivialMovementOrSelfIncident,
                boolean friendlyLossTriggered,
                long simTick) {
            if (!activeDuty || trivialMovementOrSelfIncident || friendlyLossTriggered || points <= 0
                    || receiptKey == null || receiptKey.isBlank() || claimedReceipts.contains(receiptKey)) {
                return this;
            }
            Set<String> receipts = new LinkedHashSet<>(claimedReceipts);
            receipts.add(receiptKey);
            while (receipts.size() > 512) {
                Iterator<String> it = receipts.iterator();
                it.next();
                it.remove();
            }
            int nextMerit = Math.addExact(meritPoints, points);
            MilitaryRank nextRank = MilitaryRank.forMerit(nextMerit);
            boolean recMarshal = marshalRecommended || nextRank == MilitaryRank.MARSHAL_RECOMMENDED;
            int del = verifiedDeliveries + (kind == CareerEntryKind.DELIVERY ? 1 : 0);
            int res = verifiedRescues + (kind == CareerEntryKind.RESCUE || kind == CareerEntryKind.ESCORT_WITHDRAWAL ? 1 : 0);
            int def = verifiedDefenses + (kind == CareerEntryKind.DEFENSE ? 1 : 0);

            List<ChronicleEntry> hist = new ArrayList<>(chronicle);
            long nextSeq = hist.isEmpty() ? 1L : hist.get(hist.size() - 1).sequence() + 1L;
            hist.add(new ChronicleEntry(nextSeq, simTick, kind, settlementId, receiptKey, points,
                    "warfare.mcakingdoms.career.service_recorded"));
            if (nextRank != rank) {
                hist.add(new ChronicleEntry(nextSeq + 1L, simTick, CareerEntryKind.PROMOTION, settlementId,
                        "promo:" + nextRank.name(), 0, "warfare.mcakingdoms.career.promoted"));
            }
            while (hist.size() > 128) hist.remove(0);

            return new ServiceCareer(playerId, polityId, homeSettlementId, nextRank, nextMerit, del, res, def,
                    activeDuty, borrowedEquipmentOutstanding, borrowedItemTags, enlistedTick, simTick,
                    receipts, hist, recMarshal, pensionAccrued, revision + 1L);
        }

        public ServiceCareer returnBorrowedEquipment(long simTick) {
            List<ChronicleEntry> hist = new ArrayList<>(chronicle);
            long nextSeq = hist.isEmpty() ? 1L : hist.get(hist.size() - 1).sequence() + 1L;
            hist.add(new ChronicleEntry(nextSeq, simTick, CareerEntryKind.COMMENDATION, homeSettlementId,
                    "gear_return:" + revision, 0, "warfare.mcakingdoms.career.equipment_returned"));
            return new ServiceCareer(playerId, polityId, homeSettlementId, rank, meritPoints,
                    verifiedDeliveries, verifiedRescues, verifiedDefenses, activeDuty,
                    false, Set.of(), enlistedTick, simTick, claimedReceipts, hist,
                    marshalRecommended, pensionAccrued, revision + 1L);
        }

        public ServiceCareer discharge(long simTick, long severancePension, boolean emergencyLeave) {
            if (borrowedEquipmentOutstanding && !emergencyLeave) {
                throw new IllegalStateException("warfare.mcakingdoms.career.return_equipment_first");
            }
            List<ChronicleEntry> hist = new ArrayList<>(chronicle);
            long nextSeq = hist.isEmpty() ? 1L : hist.get(hist.size() - 1).sequence() + 1L;
            hist.add(new ChronicleEntry(nextSeq, simTick,
                    emergencyLeave ? CareerEntryKind.EMERGENCY_LEAVE : CareerEntryKind.HONORABLE_DISCHARGE,
                    homeSettlementId, "discharge:" + simTick + ":" + revision, 0,
                    emergencyLeave ? "warfare.mcakingdoms.career.emergency_leave"
                            : "warfare.mcakingdoms.career.discharged"));
            return new ServiceCareer(playerId, polityId, homeSettlementId, rank, meritPoints,
                    verifiedDeliveries, verifiedRescues, verifiedDefenses, false,
                    borrowedEquipmentOutstanding, borrowedItemTags, enlistedTick, simTick,
                    claimedReceipts, hist, marshalRecommended,
                    Math.addExact(pensionAccrued, Math.max(0L, severancePension)), revision + 1L);
        }
    }
}
