package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain representation of field selection handles, order previews,
 * and company/squad tactical orders (§9).
 */
public final class FieldOrderModel {
    private FieldOrderModel() {
    }

    public enum OrderKind {
        MOVE,
        FOLLOW,
        HOLD,
        FACE,
        REGROUP,
        GUARD_SITE,
        PATROL_ROUTE,
        WATCH_CROSSING,
        ESCORT,
        DELIVER,
        RECOVER,
        EVACUATE,
        OBSERVE_REPORT,
        CONTEST,
        DEFEND,
        RELIEVE,
        WITHDRAW,
        DISENGAGE,
        RETURN_STANDING
    }

    public enum OrderMode {
        REPLACE,
        APPEND,
        CANCEL,
        REPEAT_PATROL,
        RETURN_STANDING
    }

    public enum OrderStatus {
        PENDING,
        RECEIVED,
        EXECUTING,
        BLOCKED,
        COMPLETED,
        CANCELLED,
        SUPERSEDED
    }

    public record SelectionHandle(
            UUID handleId,
            UUID actorId,
            UUID polityId,
            Set<UUID> companyIds,
            Set<UUID> soldierIds,
            long issuedTick,
            long expiresTick,
            long revision) {
        public SelectionHandle {
            Objects.requireNonNull(handleId, "handleId");
            Objects.requireNonNull(actorId, "actorId");
            Objects.requireNonNull(polityId, "polityId");
            companyIds = Set.copyOf(Objects.requireNonNull(companyIds));
            soldierIds = Set.copyOf(Objects.requireNonNull(soldierIds));
            if (issuedTick < 0 || expiresTick < issuedTick || revision < 0) {
                throw new IllegalArgumentException("Invalid selection handle window");
            }
        }

        public boolean validAt(UUID actor, long simTick) {
            return actorId.equals(actor) && simTick <= expiresTick;
        }
    }

    public record OrderPreview(
            boolean valid,
            String reasonKey,
            int destX,
            int destY,
            int destZ,
            float facingYaw,
            ForceModel.Formation formation,
            int affectedCount,
            long etaTicks,
            boolean invalidGround,
            List<FormationEngine.FormationSlot> footprint) {
    }

    public record FieldOrder(
            UUID id,
            UUID companyId,
            UUID issuerId,
            OrderKind kind,
            OrderMode mode,
            OrderStatus status,
            ForceModel.Formation formation,
            int targetX,
            int targetY,
            int targetZ,
            float facingYaw,
            long issuedTick,
            long etaTick,
            long deliveryTick,
            String reasonKey,
            long revision) {
        public FieldOrder {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(companyId, "companyId");
            Objects.requireNonNull(issuerId, "issuerId");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(formation, "formation");
            if (issuedTick < 0 || etaTick < issuedTick || deliveryTick < issuedTick || revision < 0) {
                throw new IllegalArgumentException("Invalid field order timestamps");
            }
            reasonKey = WarfareIds.boundedOrEmpty(reasonKey, 128, "reasonKey");
        }

        public FieldOrder withStatus(OrderStatus nextStatus, String nextReasonKey) {
            return new FieldOrder(id, companyId, issuerId, kind, mode, nextStatus, formation,
                    targetX, targetY, targetZ, facingYaw, issuedTick, etaTick, deliveryTick,
                    nextReasonKey == null ? reasonKey : nextReasonKey, revision + 1L);
        }
    }

    public record ResidentLease(
            UUID residentEntityId,
            UUID settlementId,
            UUID polityId,
            UUID soldierId,
            String displayName,
            String professionKey,
            long leasedTick,
            boolean active) {
        public ResidentLease {
            Objects.requireNonNull(residentEntityId, "residentEntityId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(soldierId, "soldierId");
            displayName = WarfareIds.requireNonBlankBounded(displayName, 80, "displayName");
            professionKey = WarfareIds.boundedOrEmpty(professionKey, 128, "professionKey");
            if (leasedTick < 0) throw new IllegalArgumentException("Negative lease tick");
        }
    }
}
