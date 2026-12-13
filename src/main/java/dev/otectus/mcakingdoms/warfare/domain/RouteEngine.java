package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure graph shortest-path route solver operating on surveyed and inferred world-graph
 * nodes and edges without loading Minecraft chunks (§7).
 * Supports dimension isolation, inferred-route penalties, water embarkation/closed-port
 * recovery, versioned path caching, and single canonical opposing-edge collisions.
 */
public final class RouteEngine {
    public static final double INFERRED_COST_MULTIPLIER = 1.75D;

    private RouteEngine() {
    }

    public record RouteRequestOptions(
            boolean respectClosedCrossings,
            boolean allowWaterRoutes,
            boolean requireSurveyedApproach,
            boolean allowCrossDimension,
            int waterTransportCapacity,
            int requiredUnits,
            int maxVisited) {
        public static RouteRequestOptions overlandDefault() {
            return new RouteRequestOptions(true, false, false, false, 0, 1, 256);
        }

        public static RouteRequestOptions amphibious(int capacity, int units, boolean requireSurveyed) {
            return new RouteRequestOptions(true, true, requireSurveyed, false, capacity, Math.max(1, units), 512);
        }
    }

    public static final class RouteCache {
        private long graphVersion = -1L;
        private final Map<String, CampaignMapModel.RoutePath> entries = new LinkedHashMap<>(128, 0.75F, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CampaignMapModel.RoutePath> eldest) {
                return size() > 256;
            }
        };

        public CampaignMapModel.RoutePath getOrCompute(
                long currentGraphVersion,
                UUID requesterPolityId,
                UUID startNodeId,
                UUID goalNodeId,
                RouteRequestOptions options,
                java.util.function.Supplier<CampaignMapModel.RoutePath> supplier) {
            if (currentGraphVersion != graphVersion) {
                entries.clear();
                graphVersion = currentGraphVersion;
            }
            String key = requesterPolityId + "|" + startNodeId + "|" + goalNodeId + "|"
                    + options.respectClosedCrossings() + "|" + options.allowWaterRoutes() + "|"
                    + options.requireSurveyedApproach() + "|" + options.waterTransportCapacity() + "|"
                    + options.requiredUnits();
            return entries.computeIfAbsent(key, ignored -> supplier.get());
        }

        public void invalidate() {
            entries.clear();
            graphVersion = -1L;
        }
    }

    public static CampaignMapModel.RoutePath findShortestPath(
            Map<UUID, CampaignMapModel.RouteNode> nodes,
            Collection<CampaignMapModel.RouteEdge> edges,
            UUID startNodeId,
            UUID goalNodeId,
            boolean respectClosedCrossings,
            int maxVisited) {
        return findPathWithPolicy(
                nodes, edges, Map.of(), null, startNodeId, goalNodeId,
                new RouteRequestOptions(respectClosedCrossings, true, false, false, Integer.MAX_VALUE, 1, maxVisited));
    }

    public static CampaignMapModel.RoutePath findPathWithPolicy(
            Map<UUID, CampaignMapModel.RouteNode> nodes,
            Collection<CampaignMapModel.RouteEdge> edges,
            Map<UUID, CampaignMapModel.EdgeDetails> detailsMap,
            UUID requesterPolityId,
            UUID startNodeId,
            UUID goalNodeId,
            RouteRequestOptions options) {
        if (startNodeId == null || goalNodeId == null || !nodes.containsKey(startNodeId) || !nodes.containsKey(goalNodeId)) {
            return CampaignMapModel.RoutePath.UNREACHABLE;
        }
        CampaignMapModel.RouteNode startNode = nodes.get(startNodeId);
        CampaignMapModel.RouteNode goalNode = nodes.get(goalNodeId);
        // Never compare naked coordinates or graph links across different dimensions unless explicitly permitted.
        if (!options.allowCrossDimension() && !startNode.dimensionId().equals(goalNode.dimensionId())) {
            return CampaignMapModel.RoutePath.UNREACHABLE;
        }
        if (startNodeId.equals(goalNodeId)) {
            return new CampaignMapModel.RoutePath(true, List.of(startNodeId), 0.0, Integer.MAX_VALUE);
        }

        Map<UUID, List<CampaignMapModel.RouteEdge>> adjacency = new HashMap<>();
        for (CampaignMapModel.RouteEdge edge : edges) {
            if (!edge.traversable()) continue;
            CampaignMapModel.RouteNode from = nodes.get(edge.fromNodeId());
            CampaignMapModel.RouteNode to = nodes.get(edge.toNodeId());
            if (from == null || to == null) continue;
            if (!options.allowCrossDimension() && !from.dimensionId().equals(to.dimensionId())) continue;
            if (edge.waterRoute()) {
                if (!options.allowWaterRoutes() || options.waterTransportCapacity() < options.requiredUnits()) continue;
                if (edge.capacityUnits() < options.requiredUnits()) continue;
                if ((from.kind() != CampaignMapModel.NodeKind.PORT && from.kind() != CampaignMapModel.NodeKind.CROSSING)
                        || (to.kind() != CampaignMapModel.NodeKind.PORT && to.kind() != CampaignMapModel.NodeKind.CROSSING)) {
                    continue;
                }
            }
            CampaignMapModel.EdgeDetails details = detailsMap == null ? null : detailsMap.get(edge.id());
            if (details != null) {
                if (details.closed()) continue;
                if (!details.permitsPolity(requesterPolityId)) continue;
                if (options.requireSurveyedApproach() && !details.surveyed()) continue;
            }
            adjacency.computeIfAbsent(edge.fromNodeId(), ignored -> new ArrayList<>()).add(edge);
        }

        record State(UUID nodeId, double cost) { }
        PriorityQueue<State> pq = new PriorityQueue<>(Comparator.comparingDouble(State::cost).thenComparing(State::nodeId));
        Map<UUID, Double> dist = new HashMap<>();
        Map<UUID, UUID> prev = new HashMap<>();
        Map<UUID, Integer> minCap = new HashMap<>();
        Set<UUID> visited = new HashSet<>();

        dist.put(startNodeId, 0.0);
        minCap.put(startNodeId, Integer.MAX_VALUE);
        pq.add(new State(startNodeId, 0.0));

        int budget = Math.max(16, options.maxVisited());
        while (!pq.isEmpty() && visited.size() < budget) {
            State cur = pq.poll();
            if (!visited.add(cur.nodeId())) continue;
            if (cur.nodeId().equals(goalNodeId)) {
                List<UUID> path = new ArrayList<>();
                UUID step = goalNodeId;
                while (step != null) {
                    path.add(step);
                    step = prev.get(step);
                }
                Collections.reverse(path);
                return new CampaignMapModel.RoutePath(true, List.copyOf(path), cur.cost(), minCap.getOrDefault(goalNodeId, 0));
            }
            for (CampaignMapModel.RouteEdge edge : adjacency.getOrDefault(cur.nodeId(), List.of())) {
                CampaignMapModel.RouteNode target = nodes.get(edge.toNodeId());
                if (target == null) continue;
                if (options.respectClosedCrossings() && !edge.toNodeId().equals(goalNodeId)
                        && (target.kind() == CampaignMapModel.NodeKind.CROSSING || target.kind() == CampaignMapModel.NodeKind.PORT)
                        && !target.accessOpen()) {
                    continue;
                }
                double stepCost = edge.travelCost();
                CampaignMapModel.EdgeDetails details = detailsMap == null ? null : detailsMap.get(edge.id());
                if (details != null) {
                    if (!details.surveyed()) {
                        stepCost *= INFERRED_COST_MULTIPLIER;
                    }
                    stepCost *= 1.0 + (details.hazardLevel() / 100.0) * 0.5 + (details.weatherPenaltyPct() / 100.0);
                }
                double nextCost = cur.cost() + stepCost;
                if (nextCost < dist.getOrDefault(edge.toNodeId(), Double.POSITIVE_INFINITY)) {
                    dist.put(edge.toNodeId(), nextCost);
                    prev.put(edge.toNodeId(), cur.nodeId());
                    minCap.put(edge.toNodeId(), Math.min(minCap.get(cur.nodeId()), edge.capacityUnits()));
                    pq.add(new State(edge.toNodeId(), nextCost));
                }
            }
        }
        return CampaignMapModel.RoutePath.UNREACHABLE;
    }

    /** Embarks a company across a verified water link using a recoverable manifest (§7). */
    public static CampaignMapModel.WaterManifest embarkWaterTransport(
            WarfareState state,
            UUID manifestId,
            UUID companyId,
            UUID warId,
            UUID fromPortId,
            UUID toPortId,
            long voyageTicks,
            int vesselCapacity) {
        CampaignMapModel.RouteNode fromPort = state.routes.get(fromPortId);
        CampaignMapModel.RouteNode toPort = state.routes.get(toPortId);
        if (fromPort == null || toPort == null
                || fromPort.kind() != CampaignMapModel.NodeKind.PORT
                || toPort.kind() != CampaignMapModel.NodeKind.PORT) {
            throw new IllegalArgumentException("warfare.mcakingdoms.route.invalid_port");
        }
        if (!fromPort.dimensionId().equals(toPort.dimensionId())) {
            throw new IllegalArgumentException("warfare.mcakingdoms.route.cross_dimension_forbidden");
        }
        ForceModel.Company company = state.companies.get(companyId);
        if (company == null || company.soldierIds().isEmpty()) {
            throw new IllegalArgumentException("warfare.mcakingdoms.route.empty_company");
        }
        if (company.soldierIds().size() > vesselCapacity || vesselCapacity < 1) {
            throw new IllegalArgumentException("warfare.mcakingdoms.route.insufficient_water_capacity");
        }
        if (!fromPort.accessOpen() || !toPort.accessOpen()) {
            throw new IllegalArgumentException("warfare.mcakingdoms.route.port_closed");
        }
        long now = state.clock.simTick();
        long embarkInterval = 120L;
        CampaignMapModel.WaterManifest manifest = new CampaignMapModel.WaterManifest(
                manifestId, companyId, warId, fromPortId, toPortId,
                now, Math.addExact(now, embarkInterval + Math.max(200L, voyageTicks)),
                0L, vesselCapacity, List.copyOf(company.soldierIds()), company.carriesNutritionUnits(),
                CampaignMapModel.ManifestState.AT_SEA, fromPortId);
        state.waterManifests.put(manifestId, manifest);
        return manifest;
    }

    /** Completes disembarkation or diverts cleanly to the safe return port if destination closed mid-voyage (§7). */
    public static CampaignMapModel.WaterManifest concludeOrDivertWaterManifest(WarfareState state, UUID manifestId) {
        CampaignMapModel.WaterManifest m = state.waterManifests.get(manifestId);
        if (m == null || (m.state() != CampaignMapModel.ManifestState.AT_SEA
                && m.state() != CampaignMapModel.ManifestState.EMBARKING)) {
            return m;
        }
        long now = state.clock.simTick();
        if (now < m.arrivalTick()) return m;
        CampaignMapModel.RouteNode dest = state.routes.get(m.toPortId());
        boolean destSafe = dest != null && dest.accessOpen();
        CampaignMapModel.ManifestState nextState = destSafe
                ? CampaignMapModel.ManifestState.UNLOADED
                : CampaignMapModel.ManifestState.DIVERTED_SAFE_PORT;
        UUID landingNode = destSafe ? m.toPortId() : m.safeReturnNodeId();

        CampaignMapModel.WaterManifest done = m.withState(nextState, now);
        state.waterManifests.put(manifestId, done);
        ForceModel.Company company = state.companies.get(m.companyId());
        if (company != null) {
            state.companies.put(company.id(), new ForceModel.Company(
                    company.id(), company.polityId(), company.homeSettlementId(), company.name(),
                    company.commanderId(), company.deputySoldierId(), company.squadIds(), company.soldierIds(),
                    company.assignedOperationId(), landingNode, company.order(), company.formation(),
                    company.carriesNutritionUnits(), company.revision() + 1L));
        }
        return done;
    }

    /**
     * Detects opposing movements on the same corridor within overlapping time intervals and emits
     * exactly one canonical collision encounter regardless of which side inspects the graph first (§7).
     */
    public static List<CampaignMapModel.EdgeCollision> detectOpposingCrossings(
            Collection<CampaignMapModel.EdgeMovement> movements,
            Map<UUID, DiplomacyModel.War> wars) {
        List<CampaignMapModel.EdgeMovement> ordered = new ArrayList<>(movements);
        ordered.sort(Comparator.comparing(CampaignMapModel.EdgeMovement::operationId)
                .thenComparing(CampaignMapModel.EdgeMovement::companyId));

        Map<String, CampaignMapModel.EdgeCollision> canonical = new TreeMap<>();
        for (int i = 0; i < ordered.size(); i++) {
            CampaignMapModel.EdgeMovement a = ordered.get(i);
            for (int j = i + 1; j < ordered.size(); j++) {
                CampaignMapModel.EdgeMovement b = ordered.get(j);
                if (!a.warId().equals(b.warId())) continue;
                DiplomacyModel.War war = wars.get(a.warId());
                if (war == null || war.phase() != DiplomacyModel.WarPhase.ACTIVE) continue;
                boolean opposing = (war.isAttackerSide(a.polityId()) && war.isDefenderSide(b.polityId()))
                        || (war.isDefenderSide(a.polityId()) && war.isAttackerSide(b.polityId()));
                if (!opposing) continue;

                boolean sameCorridor = a.edgeId().equals(b.edgeId())
                        || (a.fromNodeId().equals(b.toNodeId()) && a.toNodeId().equals(b.fromNodeId()));
                if (!sameCorridor) continue;

                long overlapStart = Math.max(a.departTick(), b.departTick());
                long overlapEnd = Math.min(a.arriveTick(), b.arriveTick());
                if (overlapStart > overlapEnd) continue;

                UUID minNode = a.fromNodeId().compareTo(a.toNodeId()) <= 0 ? a.fromNodeId() : a.toNodeId();
                UUID maxNode = minNode.equals(a.fromNodeId()) ? a.toNodeId() : a.fromNodeId();
                CampaignMapModel.EdgeMovement attMove = war.isAttackerSide(a.polityId()) ? a : b;
                CampaignMapModel.EdgeMovement defMove = attMove == a ? b : a;
                String dedupeKey = a.warId() + "|" + minNode + "|" + maxNode + "|"
                        + attMove.operationId() + "|" + defMove.operationId();
                UUID encounterId = WarfareIds.deterministic("edge_collision:" + dedupeKey);
                canonical.putIfAbsent(dedupeKey, new CampaignMapModel.EdgeCollision(
                        encounterId, a.warId(), a.edgeId(), minNode, maxNode,
                        attMove.operationId(), defMove.operationId(),
                        attMove.companyId(), defMove.companyId(), overlapStart));
            }
        }
        return List.copyOf(canonical.values());
    }
}
