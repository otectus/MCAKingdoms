package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.warfare.domain.*;

import java.util.*;

/**
 * Seeds town route nodes and inferred neighbor edges during enrollment and computes operation travel
 * duration without loading chunks (SPEC-17.3 / NW-01).
 */
public final class RouteSeeder {
    public static final double MAX_NEIGHBOR_DISTANCE = 2048.0D;
    public static final int MAX_NEAREST_NEIGHBORS = 3;
    public static final double CARAVAN_BLOCKS_PER_TICK = 0.1D;
    public static final long MIN_TRAVEL_TICKS = 400L;

    private RouteSeeder() {
    }

    /** Deterministic route node ID owned by one enrolled settlement. */
    public static UUID settlementNodeId(UUID settlementId) {
        return WarfareIds.deterministic("route_node:settlement:" + settlementId);
    }

    /**
     * Ensures {@code settlementId} has a {@code SETTLEMENT} route node and bidirectional unsurveyed
     * edges to its three nearest enrolled neighbors in the same dimension within 2,048 blocks.
     *
     * @return {@code true} if any route node or edge was added or updated.
     */
    public static boolean seedSettlementNode(WarfareState state, UUID settlementId) {
        if (state == null || settlementId == null) return false;
        PolityModel.SettlementMilitaryProfile profile = state.settlements.get(settlementId);
        if (profile == null) return false;
        boolean changed = false;

        UUID nodeId = settlementNodeId(settlementId);
        String label = "Town";
        PolityModel.Polity polity = state.polities.get(profile.sovereignPolityId());
        if (polity != null && !polity.displayName().isBlank()) {
            label = polity.displayName();
        }
        CampaignMapModel.RouteNode existing = state.routes.get(nodeId);
        if (existing == null
                || existing.x() != profile.anchorX()
                || existing.y() != profile.anchorY()
                || existing.z() != profile.anchorZ()
                || !Objects.equals(existing.controllerPolityId(), profile.sovereignPolityId())) {
            state.routes.put(nodeId, new CampaignMapModel.RouteNode(
                    nodeId, label, profile.dimensionId(), CampaignMapModel.NodeKind.SETTLEMENT,
                    settlementId, profile.sovereignPolityId(),
                    profile.anchorX(), profile.anchorY(), profile.anchorZ(),
                    true, 0, state.clock.simTick()));
            changed = true;
        }

        // Find up to 3 nearest enrolled same-dimension settlements within 2,048 blocks.
        record Neighbor(UUID nodeId, double dist) { }
        List<Neighbor> candidates = new ArrayList<>();
        for (PolityModel.SettlementMilitaryProfile other : state.settlements.values()) {
            if (other.settlementId().equals(settlementId)) continue;
            if (!other.dimensionId().equals(profile.dimensionId())) continue;
            double dx = other.anchorX() - (double) profile.anchorX();
            double dz = other.anchorZ() - (double) profile.anchorZ();
            double dist = Math.hypot(dx, dz);
            if (dist <= MAX_NEIGHBOR_DISTANCE) {
                UUID otherNodeId = settlementNodeId(other.settlementId());
                if (!state.routes.containsKey(otherNodeId)) {
                    String otherLabel = "Town";
                    PolityModel.Polity op = state.polities.get(other.sovereignPolityId());
                    if (op != null && !op.displayName().isBlank()) otherLabel = op.displayName();
                    state.routes.put(otherNodeId, new CampaignMapModel.RouteNode(
                            otherNodeId, otherLabel, other.dimensionId(), CampaignMapModel.NodeKind.SETTLEMENT,
                            other.settlementId(), other.sovereignPolityId(),
                            other.anchorX(), other.anchorY(), other.anchorZ(),
                            true, 0, state.clock.simTick()));
                    changed = true;
                }
                candidates.add(new Neighbor(otherNodeId, dist));
            }
        }
        candidates.sort(Comparator.comparingDouble(Neighbor::dist).thenComparing(Neighbor::nodeId));
        int count = Math.min(MAX_NEAREST_NEIGHBORS, candidates.size());
        for (int i = 0; i < count; i++) {
            Neighbor n = candidates.get(i);
            changed |= ensureEdge(state, nodeId, n.nodeId(), n.dist());
            changed |= ensureEdge(state, n.nodeId(), nodeId, n.dist());
        }
        return changed;
    }

    private static boolean ensureEdge(WarfareState state, UUID from, UUID to, double distanceBlocks) {
        UUID edgeId = WarfareIds.deterministic("route_edge:" + from + "->" + to);
        double baseCost = Math.max(16.0D, distanceBlocks);
        if (state.routeEdges.containsKey(edgeId)) {
            return false;
        }
        state.routeEdges.put(edgeId, new CampaignMapModel.RouteEdge(
                edgeId, from, to, baseCost, false, true, 64, state.clock.simTick()));
        state.edgeDetails.putIfAbsent(edgeId, new CampaignMapModel.EdgeDetails(
                edgeId, false, "foot_convoy", 0, 0, Set.of(), false));
        return true;
    }

    /**
     * Resolves route path and travel duration in ticks: {@code ceil(pathLength / 0.1)} ticks using
     * {@link RouteEngine}, or straight-line distance × 1.75 / 0.1 if no graph path exists (SPEC-17.3).
     */
    public static TravelPlan planTravel(WarfareState state, UUID polityId, UUID fromSettlementId, UUID toSettlementId) {
        UUID fromNode = settlementNodeId(fromSettlementId);
        UUID toNode = settlementNodeId(toSettlementId);
        if (!state.routes.containsKey(fromNode)) seedSettlementNode(state, fromSettlementId);
        if (!state.routes.containsKey(toNode)) seedSettlementNode(state, toSettlementId);

        CampaignMapModel.RoutePath route = RouteEngine.findPathWithPolicy(
                state.routes, state.routeEdges.values(), state.edgeDetails,
                polityId, fromNode, toNode, RouteEngine.RouteRequestOptions.overlandDefault());
        if (route.found() && !route.nodeIds().isEmpty()) {
            long ticks = Math.max(MIN_TRAVEL_TICKS, (long) Math.ceil(route.totalCost() / CARAVAN_BLOCKS_PER_TICK));
            return new TravelPlan(fromNode, toNode, route.nodeIds(), route.totalCost(), ticks);
        }

        // Fallback: straight distance × 1.75 (same dimension check).
        PolityModel.SettlementMilitaryProfile a = state.settlements.get(fromSettlementId);
        PolityModel.SettlementMilitaryProfile b = state.settlements.get(toSettlementId);
        if (a == null || b == null || !a.dimensionId().equals(b.dimensionId())) {
            return new TravelPlan(fromNode, toNode, List.of(), Double.POSITIVE_INFINITY, -1L);
        }
        double dist = Math.max(16.0D, Math.hypot(b.anchorX() - (double) a.anchorX(), b.anchorZ() - (double) a.anchorZ()));
        double effectiveLen = dist * RouteEngine.INFERRED_COST_MULTIPLIER;
        long ticks = Math.max(MIN_TRAVEL_TICKS, (long) Math.ceil(effectiveLen / CARAVAN_BLOCKS_PER_TICK));
        return new TravelPlan(fromNode, toNode, List.of(fromNode, toNode), effectiveLen, ticks);
    }

    public record TravelPlan(UUID fromNode, UUID toNode, List<UUID> path, double effectiveLength, long travelTicks) {
        public boolean reachable() {
            return travelTicks > 0L && !path.isEmpty();
        }
    }
}
