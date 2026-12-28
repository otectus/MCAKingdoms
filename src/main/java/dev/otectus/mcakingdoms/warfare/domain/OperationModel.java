package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain representation of a strategic Native Warfare military operation (SPEC-17.2).
 * Tracks companies marching from home to objective, engaging or besieging, and returning home.
 */
public final class OperationModel {
    private OperationModel() {
    }

    public enum Stage {
        OUTBOUND,
        ENGAGED,
        BESIEGING,
        RETURNING,
        DONE,
        RECALLED
    }

    public record Operation(
            UUID id,
            UUID warId,
            UUID polityId,
            Set<UUID> companyIds,
            UUID fromNode,
            UUID toNode,
            List<UUID> path,
            long departTick,
            long arriveTick,
            Stage stage,
            UUID engagementId,
            UUID siegeId,
            long revision) {
        public Operation {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(warId, "warId");
            Objects.requireNonNull(polityId, "polityId");
            companyIds = Set.copyOf(companyIds == null ? Set.of() : companyIds);
            Objects.requireNonNull(fromNode, "fromNode");
            Objects.requireNonNull(toNode, "toNode");
            path = List.copyOf(path == null ? List.of() : path);
            if (departTick < 0L || arriveTick < departTick || revision < 0L) {
                throw new IllegalArgumentException("Invalid operation timestamps or revision");
            }
            Objects.requireNonNull(stage, "stage");
        }

        public boolean isActive() {
            return stage != Stage.DONE;
        }

        public Operation withStage(Stage nextStage) {
            return new Operation(id, warId, polityId, companyIds, fromNode, toNode, path,
                    departTick, arriveTick, nextStage, engagementId, siegeId, revision + 1L);
        }

        public Operation withEngagement(UUID nextEngagementId) {
            return new Operation(id, warId, polityId, companyIds, fromNode, toNode, path,
                    departTick, arriveTick, Stage.ENGAGED, nextEngagementId, siegeId, revision + 1L);
        }

        public Operation withSiege(UUID nextSiegeId) {
            return new Operation(id, warId, polityId, companyIds, fromNode, toNode, path,
                    departTick, arriveTick, Stage.BESIEGING, engagementId, nextSiegeId, revision + 1L);
        }

        public Operation beginReturn(long nowTick, long returnTravelTicks, boolean recalled) {
            List<UUID> reversed = new ArrayList<>(path);
            Collections.reverse(reversed);
            long travel = Math.max(200L, returnTravelTicks);
            return new Operation(id, warId, polityId, companyIds, toNode, fromNode, reversed,
                    nowTick, Math.addExact(nowTick, travel),
                    recalled ? Stage.RECALLED : Stage.RETURNING,
                    engagementId, siegeId, revision + 1L);
        }
    }
}
