package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain templates for all 16 military/relief service contracts and 3 non-lethal training drills (§4, §11).
 */
public final class ServiceEngine {
    private ServiceEngine() {
    }

    public enum ServiceKind {
        PATROL("patrol", CareerModel.CareerEntryKind.DEFENSE, 12, true),
        ESCORT("escort", CareerModel.CareerEntryKind.DELIVERY, 18, true),
        MUSTER("muster", CareerModel.CareerEntryKind.DEFENSE, 10, true),
        SCOUT("scout", CareerModel.CareerEntryKind.SCOUTING, 16, true),
        DELIVER("deliver", CareerModel.CareerEntryKind.DELIVERY, 20, true),
        RELAY("relay", CareerModel.CareerEntryKind.SCOUTING, 12, true),
        REPAIR("repair", CareerModel.CareerEntryKind.DEFENSE, 15, true),
        INVESTIGATE("investigate", CareerModel.CareerEntryKind.SCOUTING, 15, false),
        MEDIATE("mediate", CareerModel.CareerEntryKind.MEDIATION, 25, false),
        EVACUATE("evacuate", CareerModel.CareerEntryKind.RESCUE, 24, false),
        SHELTER("shelter", CareerModel.CareerEntryKind.RESCUE, 16, false),
        RECOVER("recover", CareerModel.CareerEntryKind.ESCORT_WITHDRAWAL, 22, true),
        EXCHANGE("exchange", CareerModel.CareerEntryKind.MEDIATION, 20, false),
        RELIEVE("relieve", CareerModel.CareerEntryKind.RESCUE, 30, true),
        REBUILD("rebuild", CareerModel.CareerEntryKind.DELIVERY, 18, true),
        MEMORIALIZE("memorialize", CareerModel.CareerEntryKind.MEMORIAL, 12, false);

        public final String id;
        public final CareerModel.CareerEntryKind careerKind;
        public final int meritAward;
        public final boolean supportsEscrowPay;

        ServiceKind(String id, CareerModel.CareerEntryKind careerKind, int meritAward, boolean supportsEscrowPay) {
            this.id = id;
            this.careerKind = careerKind;
            this.meritAward = meritAward;
            this.supportsEscrowPay = supportsEscrowPay;
        }
    }

    public enum DrillKind {
        FORMATION_MANEUVER("formation_maneuver", 8, 6, 400L),
        SHIELD_WALL_SPARRING("shield_wall_sparring", 6, 10, 500L),
        CONVOY_ESCORT_DRILL("convoy_escort_drill", 10, 8, 600L);

        public final String id;
        public final int readinessGain;
        public final int cohesionGain;
        public final long durationTicks;

        DrillKind(String id, int readinessGain, int cohesionGain, long durationTicks) {
            this.id = id;
            this.readinessGain = readinessGain;
            this.cohesionGain = cohesionGain;
            this.durationTicks = durationTicks;
        }
    }

    public enum ContractStatus {
        OFFERED,
        ACTIVE,
        COMPLETED,
        CANCELLED,
        EXPIRED
    }

    public record ServiceContract(
            UUID id,
            ServiceKind kind,
            UUID polityId,
            UUID settlementId,
            UUID contractorId,
            boolean paidFromEscrow,
            long escrowPayAmount,
            long deadlineTick,
            ContractStatus status,
            String releasePolicyKey,
            long revision) {
        public ServiceContract {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(contractorId, "contractorId");
            if (escrowPayAmount < 0 || deadlineTick < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid contract numbers");
            }
            Objects.requireNonNull(status, "status");
            releasePolicyKey = WarfareIds.boundedOrEmpty(releasePolicyKey, 128, "releasePolicyKey");
        }
    }

    /** Executes one non-lethal repeatable drill for a company (readiness/cohesion up, zero permanent loss). */
    public static int executeRepeatableDrill(WarfareState state, UUID companyId, DrillKind drill) {
        ForceModel.Company company = state.companies.get(companyId);
        if (company == null) throw new IllegalArgumentException("warfare.mcakingdoms.supply.unknown_company");
        int trained = 0;
        for (UUID sid : company.soldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr == null || sr.status() == ForceModel.SoldierStatus.DEAD
                    || sr.status() == ForceModel.SoldierStatus.DISCHARGED
                    || sr.status() == ForceModel.SoldierStatus.CAPTURED) continue;
            ForceModel.SoldierRecord updated = new ForceModel.SoldierRecord(
                    sr.soldierId(), sr.callSign(), sr.source(), sr.linkedResidentUuid(),
                    sr.homeSettlementId(), sr.companyId(), sr.currentEngagementId(),
                    sr.roleId(), sr.tier(),
                    sr.status() == ForceModel.SoldierStatus.WOUNDED ? ForceModel.SoldierStatus.RECOVERING : ForceModel.SoldierStatus.FIT,
                    sr.representation(), sr.representationEpoch(),
                    Math.min(100, sr.readiness() + drill.readinessGain),
                    Math.min(100, sr.cohesion() + drill.cohesionGain),
                    Math.min(100, sr.fatigue() + 5),
                    Math.min(100, sr.morale() + 4),
                    Math.max(sr.healthRatio(), 0.9),
                    sr.equipmentCustody(),
                    sr.experiencePoints() + 10L,
                    "",
                    sr.revision() + 1L);
            state.soldiers.put(sid, updated);
            trained++;
        }
        return trained;
    }
}
