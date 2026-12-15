package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain representation of named soldiers, squads, companies, formations,
 * custody mode, and live vs strategic representations (§6, §8).
 */
public final class ForceModel {
    private ForceModel() {
    }

    public enum PersonnelSource {
        PROFESSIONAL_POOL,
        RESIDENT_LEASE
    }

    public enum SoldierStatus {
        APPLICANT,
        FIT,
        WOUNDED,
        RECOVERING,
        WITHDRAWN,
        CAPTURED,
        DISCHARGED,
        DEAD
    }

    public enum RepresentationState {
        STRATEGIC,
        PREPARING_LIVE,
        LIVE,
        RETURNING_TO_STRATEGIC,
        RECOVERY_REQUIRED
    }

    public enum Formation {
        LINE,
        COLUMN,
        LOOSE_SPACING,
        COMPACT_GUARD,
        RING,
        SKIRMISH,
        SHIELD_WALL,
        WEDGE
    }

    public enum SoldierOrder {
        DEFEND_AREA,
        ESCORT_CONVOY,
        HOLD_CROSSING,
        ASSAULT_OBJECTIVE,
        WITHDRAW
    }

    public enum EquipmentCustody {
        NONE,
        BOUND_SERVICE_STOCK,
        REAL_DONATED
    }

    public record SoldierRecord(
            UUID soldierId,
            String callSign,
            PersonnelSource source,
            UUID linkedResidentUuid,
            UUID homeSettlementId,
            UUID companyId,
            UUID currentEngagementId,
            String roleId,
            int tier,
            SoldierStatus status,
            RepresentationState representation,
            long representationEpoch,
            int readiness,
            int cohesion,
            int fatigue,
            int morale,
            double healthRatio,
            EquipmentCustody equipmentCustody,
            long experiencePoints,
            String injuryNote,
            long revision) {
        public SoldierRecord {
            Objects.requireNonNull(soldierId, "soldierId");
            callSign = WarfareIds.requireNonBlankBounded(callSign, 64, "callSign");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(homeSettlementId, "homeSettlementId");
            Objects.requireNonNull(companyId, "companyId");
            roleId = WarfareIds.requireNamespaced(roleId, "roleId");
            if (tier < 1 || tier > 3) throw new IllegalArgumentException("Invalid soldier tier: " + tier);
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(representation, "representation");
            if (representationEpoch < 0 || readiness < 0 || readiness > 100 || cohesion < 0 || cohesion > 100
                    || fatigue < 0 || fatigue > 100 || morale < 0 || morale > 100
                    || healthRatio < 0.0 || healthRatio > 1.0 || experiencePoints < 0 || revision < 0) {
                throw new IllegalArgumentException("Soldier stats out of valid bounds");
            }
            Objects.requireNonNull(equipmentCustody, "equipmentCustody");
            injuryNote = WarfareIds.boundedOrEmpty(injuryNote, 128, "injuryNote");
        }

        public boolean fitForDuty() {
            return status == SoldierStatus.FIT;
        }

        public SoldierRecord withStatusAndMetrics(
                SoldierStatus nextStatus, int nextReadiness, int nextCohesion, int nextFatigue, int nextMorale,
                double nextHealth, String nextInjury) {
            return new SoldierRecord(soldierId, callSign, source, linkedResidentUuid, homeSettlementId, companyId,
                    currentEngagementId, roleId, tier, nextStatus, representation, representationEpoch,
                    clamp100(nextReadiness), clamp100(nextCohesion), clamp100(nextFatigue), clamp100(nextMorale),
                    Math.max(0.0, Math.min(1.0, nextHealth)), equipmentCustody, experiencePoints,
                    nextInjury == null ? injuryNote : nextInjury, revision + 1L);
        }

        public SoldierRecord withRepresentation(
                UUID nextEngagementId, RepresentationState nextState, long nextEpoch) {
            return new SoldierRecord(soldierId, callSign, source, linkedResidentUuid, homeSettlementId, companyId,
                    nextEngagementId, roleId, tier, status, nextState, nextEpoch,
                    readiness, cohesion, fatigue, morale, healthRatio, equipmentCustody,
                    experiencePoints, injuryNote, revision + 1L);
        }

        private static int clamp100(int v) {
            return Math.max(0, Math.min(100, v));
        }
    }

    public record Squad(
            UUID id,
            UUID companyId,
            String name,
            UUID leaderSoldierId,
            List<UUID> soldierIds,
            Formation formation,
            long revision) {
        public Squad {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(companyId, "companyId");
            name = WarfareIds.requireNonBlankBounded(name, 64, "name");
            soldierIds = List.copyOf(Objects.requireNonNull(soldierIds));
            if (soldierIds.size() > 8) throw new IllegalArgumentException("Squad exceeds max size (8)");
            Objects.requireNonNull(formation, "formation");
            if (revision < 0) throw new IllegalArgumentException("Negative revision");
        }
    }

    public record Company(
            UUID id,
            UUID polityId,
            UUID homeSettlementId,
            String name,
            UUID commanderId,
            UUID deputySoldierId,
            Set<UUID> squadIds,
            Set<UUID> soldierIds,
            UUID assignedOperationId,
            UUID currentNodeId,
            SoldierOrder order,
            Formation formation,
            long carriesNutritionUnits,
            long revision) {
        public Company {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(homeSettlementId, "homeSettlementId");
            name = WarfareIds.requireNonBlankBounded(name, 80, "name");
            squadIds = Set.copyOf(squadIds == null ? Set.of() : squadIds);
            if (squadIds.size() > 4) throw new IllegalArgumentException("Company exceeds 4 squads");
            soldierIds = Set.copyOf(Objects.requireNonNull(soldierIds));
            if (soldierIds.size() > 64) throw new IllegalArgumentException("Company roster exceeds 64");
            Objects.requireNonNull(order, "order");
            Objects.requireNonNull(formation, "formation");
            if (carriesNutritionUnits < 0 || revision < 0) {
                throw new IllegalArgumentException("Negative supply/revision");
            }
        }

        public Company withSupplyAndOrder(long nextNutrition, SoldierOrder nextOrder, UUID nextNodeId) {
            return new Company(id, polityId, homeSettlementId, name, commanderId, deputySoldierId,
                    squadIds, soldierIds, assignedOperationId, nextNodeId == null ? currentNodeId : nextNodeId,
                    nextOrder == null ? order : nextOrder, formation, Math.max(0L, nextNutrition), revision + 1L);
        }
    }
}
