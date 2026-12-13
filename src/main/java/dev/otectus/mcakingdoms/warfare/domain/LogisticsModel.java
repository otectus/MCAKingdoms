package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain records for town quartermaster ledgers, supply depots,
 * finite manifests, and idempotent supply convoys (§6).
 */
public final class LogisticsModel {
    private LogisticsModel() {
    }

    public enum ConvoyState {
        RESERVED,
        IN_TRANSIT,
        DELIVERED,
        LOST,
        RETURNED
    }

    public record QuartermasterLedger(
            UUID settlementId,
            UUID polityId,
            long serviceCredits,
            long maxServiceCredits,
            long foodReserveUnits,
            long medicalStock,
            long buildingMaterials,
            long treasuryEscrow,
            Set<String> starterGrantReceipts,
            long lastIncomeDay,
            long revision) {
        public QuartermasterLedger {
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(polityId, "polityId");
            if (serviceCredits < 0 || maxServiceCredits < 0 || serviceCredits > maxServiceCredits
                    || foodReserveUnits < 0 || medicalStock < 0 || buildingMaterials < 0
                    || treasuryEscrow < 0 || lastIncomeDay < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid quartermaster ledger numbers");
            }
            starterGrantReceipts = Set.copyOf(starterGrantReceipts == null ? Set.of() : starterGrantReceipts);
        }
    }

    public record SupplyDepot(
            UUID id,
            UUID polityId,
            UUID settlementId,
            UUID nodeId,
            long storedNutritionUnits,
            long storedMedicalUnits,
            boolean intact,
            long revision) {
        public SupplyDepot {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(nodeId, "nodeId");
            if (storedNutritionUnits < 0 || storedMedicalUnits < 0 || revision < 0) {
                throw new IllegalArgumentException("Negative depot stock/revision");
            }
        }

        public SupplyDepot withdraw(long nutrition, long medical) {
            if (nutrition < 0 || medical < 0 || nutrition > storedNutritionUnits || medical > storedMedicalUnits) {
                throw new IllegalArgumentException("Insufficient depot inventory");
            }
            return new SupplyDepot(id, polityId, settlementId, nodeId,
                    storedNutritionUnits - nutrition, storedMedicalUnits - medical, intact, revision + 1L);
        }
    }

    public record Convoy(
            UUID id,
            UUID requestId,
            UUID polityId,
            UUID sourceDepotId,
            UUID targetCompanyId,
            UUID targetSettlementId,
            List<UUID> routeNodeIds,
            int currentSegmentIndex,
            long cargoNutritionUnits,
            long cargoMedicalUnits,
            int carrierCapacityUnits,
            Set<UUID> escortCompanyIds,
            long departTick,
            long etaTick,
            ConvoyState state,
            Set<String> deliveryReceipts,
            String outcomeNote,
            long revision) {
        public Convoy {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(sourceDepotId, "sourceDepotId");
            routeNodeIds = List.copyOf(routeNodeIds == null ? List.of() : routeNodeIds);
            escortCompanyIds = Set.copyOf(escortCompanyIds == null ? Set.of() : escortCompanyIds);
            Objects.requireNonNull(state, "state");
            deliveryReceipts = Set.copyOf(deliveryReceipts == null ? Set.of() : deliveryReceipts);
            outcomeNote = WarfareIds.boundedOrEmpty(outcomeNote, 128, "outcomeNote");
            if (cargoNutritionUnits < 0 || cargoMedicalUnits < 0 || carrierCapacityUnits < 1
                    || departTick < 0 || etaTick < departTick || currentSegmentIndex < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid convoy values");
            }
        }

        public Convoy withDelivered(String receiptKey) {
            Set<String> next = new LinkedHashSet<>(deliveryReceipts);
            next.add(receiptKey);
            return new Convoy(id, requestId, polityId, sourceDepotId, targetCompanyId, targetSettlementId,
                    routeNodeIds, Math.max(0, routeNodeIds.size() - 1), cargoNutritionUnits, cargoMedicalUnits,
                    carrierCapacityUnits, escortCompanyIds, departTick, etaTick, ConvoyState.DELIVERED,
                    next, "delivered", revision + 1L);
        }

        public Convoy withLost(String note) {
            return new Convoy(id, requestId, polityId, sourceDepotId, targetCompanyId, targetSettlementId,
                    routeNodeIds, currentSegmentIndex, cargoNutritionUnits, cargoMedicalUnits,
                    carrierCapacityUnits, escortCompanyIds, departTick, etaTick, ConvoyState.LOST,
                    deliveryReceipts, WarfareIds.boundedOrEmpty(note, 128, "note"), revision + 1L);
        }
    }

    public record ReadinessPreview(
            int fitStrength,
            long nutritionOnHand,
            long dailyConsumption,
            double guaranteedSupplyDays,
            long pendingInTransitNutrition,
            long shortfallDay,
            boolean routeConfident,
            List<String> blockers) {
    }
}
