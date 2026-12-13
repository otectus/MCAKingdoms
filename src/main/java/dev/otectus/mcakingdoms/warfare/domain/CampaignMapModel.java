package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure world-graph nodes and edges built without permanently loading chunks (§7).
 */
public final class CampaignMapModel {
    private CampaignMapModel() {
    }

    public enum NodeKind {
        SETTLEMENT,
        CROSSING,
        DEPOT,
        WATCHPOST,
        REFUGE,
        PORT,
        INSTITUTION,
        JUNCTION
    }

    public enum ManifestState {
        EMBARKING,
        AT_SEA,
        UNLOADED,
        DIVERTED_SAFE_PORT
    }

    public record RouteNode(
            UUID id,
            String name,
            String dimensionId,
            NodeKind kind,
            UUID settlementId,
            UUID controllerPolityId,
            int x,
            int y,
            int z,
            boolean accessOpen,
            int tollCap,
            long surveyTick) {
        public RouteNode {
            Objects.requireNonNull(id, "id");
            name = WarfareIds.requireNonBlankBounded(name, 80, "name");
            dimensionId = WarfareIds.requireNamespaced(dimensionId, "dimensionId");
            Objects.requireNonNull(kind, "kind");
            if (tollCap < 0 || surveyTick < 0) throw new IllegalArgumentException("Negative toll/surveyTick");
        }

        public RouteNode withAccessOpen(boolean open, int cap) {
            return new RouteNode(id, name, dimensionId, kind, settlementId, controllerPolityId,
                    x, y, z, open, Math.max(0, cap), surveyTick);
        }

        public RouteNode withController(UUID nextControllerPolityId, long nextSurveyTick) {
            return new RouteNode(id, name, dimensionId, kind, settlementId, nextControllerPolityId,
                    x, y, z, accessOpen, tollCap, Math.max(surveyTick, nextSurveyTick));
        }
    }

    public record RouteEdge(
            UUID id,
            UUID fromNodeId,
            UUID toNodeId,
            double travelCost,
            boolean waterRoute,
            boolean traversable,
            int capacityUnits,
            long surveyTick) {
        public RouteEdge {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(fromNodeId, "fromNodeId");
            Objects.requireNonNull(toNodeId, "toNodeId");
            if (fromNodeId.equals(toNodeId)) throw new IllegalArgumentException("Self edge forbidden");
            if (travelCost <= 0.0 || capacityUnits < 1 || surveyTick < 0) {
                throw new IllegalArgumentException("Invalid route edge parameters");
            }
        }
    }

    public record RoutePath(boolean found, List<UUID> nodeIds, double totalCost, int bottleNeckCapacity) {
        public static final RoutePath UNREACHABLE = new RoutePath(false, List.of(), Double.POSITIVE_INFINITY, 0);
    }

    public record EdgeDetails(
            UUID edgeId,
            boolean surveyed,
            String movementClass,
            int hazardLevel,
            int weatherPenaltyPct,
            Set<UUID> transitAllowedPolities,
            boolean closed) {
        public EdgeDetails {
            Objects.requireNonNull(edgeId, "edgeId");
            movementClass = WarfareIds.requireToken(movementClass, "movementClass");
            if (hazardLevel < 0 || hazardLevel > 100 || weatherPenaltyPct < 0 || weatherPenaltyPct > 300) {
                throw new IllegalArgumentException("Invalid edge hazard/weather values");
            }
            transitAllowedPolities = Set.copyOf(transitAllowedPolities == null ? Set.of() : transitAllowedPolities);
        }

        public static EdgeDetails surveyedOpen(UUID edgeId) {
            return new EdgeDetails(edgeId, true, "foot_convoy", 0, 0, Set.of(), false);
        }

        public boolean permitsPolity(UUID polityId) {
            return transitAllowedPolities.isEmpty() || (polityId != null && transitAllowedPolities.contains(polityId));
        }
    }

    public record WaterManifest(
            UUID manifestId,
            UUID companyId,
            UUID warId,
            UUID fromPortId,
            UUID toPortId,
            long embarkTick,
            long arrivalTick,
            long disembarkTick,
            int capacityUnits,
            List<UUID> soldierIds,
            long nutritionUnits,
            ManifestState state,
            UUID safeReturnNodeId) {
        public WaterManifest {
            Objects.requireNonNull(manifestId, "manifestId");
            Objects.requireNonNull(companyId, "companyId");
            Objects.requireNonNull(fromPortId, "fromPortId");
            Objects.requireNonNull(toPortId, "toPortId");
            if (embarkTick < 0 || arrivalTick < embarkTick || disembarkTick < 0
                    || capacityUnits < 1 || nutritionUnits < 0) {
                throw new IllegalArgumentException("Invalid water manifest bounds");
            }
            soldierIds = List.copyOf(Objects.requireNonNull(soldierIds, "soldierIds"));
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(safeReturnNodeId, "safeReturnNodeId");
        }

        public WaterManifest withState(ManifestState nextState, long actualDisembarkTick) {
            return new WaterManifest(manifestId, companyId, warId, fromPortId, toPortId, embarkTick, arrivalTick,
                    Math.max(disembarkTick, actualDisembarkTick), capacityUnits, soldierIds, nutritionUnits,
                    nextState, safeReturnNodeId);
        }
    }

    public record EdgeMovement(
            UUID operationId,
            UUID polityId,
            UUID warId,
            UUID companyId,
            UUID fromNodeId,
            UUID toNodeId,
            UUID edgeId,
            long departTick,
            long arriveTick) {
        public EdgeMovement {
            Objects.requireNonNull(operationId, "operationId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(warId, "warId");
            Objects.requireNonNull(companyId, "companyId");
            Objects.requireNonNull(fromNodeId, "fromNodeId");
            Objects.requireNonNull(toNodeId, "toNodeId");
            Objects.requireNonNull(edgeId, "edgeId");
            if (departTick < 0 || arriveTick < departTick) {
                throw new IllegalArgumentException("Invalid movement interval");
            }
        }
    }

    public record EdgeCollision(
            UUID encounterId,
            UUID warId,
            UUID edgeId,
            UUID nodeA,
            UUID nodeB,
            UUID attackerOpId,
            UUID defenderOpId,
            UUID attackerCompanyId,
            UUID defenderCompanyId,
            long collisionTick) {
    }
}
