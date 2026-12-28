package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Date-stamped fog-of-war intelligence sightings and server-side viewer-filtered map projections (§7, A20).
 * Opposing clients, allied officers, neutral observers, and AI planners consume strictly filtered data:
 * undisclosed coordinates, concealed troop movements, and private stocks are never exposed.
 */
public final class IntelSnapshot {
    public static final int VIEWER_SETTLEMENT_LIMIT = 128;
    public static final int VIEWER_EDGE_LIMIT = 256;
    public static final int VIEWER_SIGHTING_LIMIT = 128;

    private IntelSnapshot() {
    }

    public record IntelSighting(
            UUID id,
            UUID observerPolityId,
            UUID subjectPolityId,
            String dimensionId,
            String labelKey,
            int approxX,
            int approxZ,
            int uncertaintyRadius,
            long observedTick,
            long expiresTick,
            int confidence,
            boolean confirmedFriendlyOrDirect,
            String sourceKind) {
        public IntelSighting {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(observerPolityId, "observerPolityId");
            Objects.requireNonNull(subjectPolityId, "subjectPolityId");
            dimensionId = WarfareIds.requireNamespaced(dimensionId, "dimensionId");
            labelKey = WarfareIds.requireNonBlankBounded(labelKey, 96, "labelKey");
            if (uncertaintyRadius < 0 || observedTick < 0 || expiresTick < observedTick
                    || confidence < 0 || confidence > 100) {
                throw new IllegalArgumentException("Invalid intel sighting metrics");
            }
            sourceKind = WarfareIds.requireToken(sourceKind, "sourceKind");
        }

        public boolean activeAt(long simTick) {
            return simTick <= expiresTick;
        }
    }

    public record ViewerSettlementMarker(
            UUID settlementId,
            UUID polityId,
            String name,
            String dimensionId,
            int x,
            int z,
            boolean exactCoordinates,
            boolean ownOrAllied,
            boolean atWarWithViewer,
            boolean occupied,
            String confidenceBadge) {
    }

    public record ViewerRouteEdge(
            UUID edgeId,
            UUID fromNodeId,
            UUID toNodeId,
            int fromX,
            int fromZ,
            int toX,
            int toZ,
            boolean waterRoute,
            boolean openAccess,
            boolean surveyed) {
    }

    public record ViewerSightingMarker(
            UUID sightingId,
            UUID subjectPolityId,
            String dimensionId,
            String labelKey,
            int approxX,
            int approxZ,
            int uncertaintyRadius,
            long ageTicks,
            int confidence,
            boolean confirmed) {
    }

    public record ViewerMapSnapshot(
            UUID viewerPolityId,
            long generatedTick,
            long stateRevision,
            List<ViewerSettlementMarker> settlements,
            List<ViewerRouteEdge> edges,
            List<ViewerSightingMarker> sightings,
            List<String> publicNotices) {
        public ViewerMapSnapshot {
            settlements = List.copyOf(settlements == null ? List.of() : settlements);
            edges = List.copyOf(edges == null ? List.of() : edges);
            sightings = List.copyOf(sightings == null ? List.of() : sightings);
            publicNotices = List.copyOf(publicNotices == null ? List.of() : publicNotices);
        }
    }

    /** Fast fog-of-war check for AI planners: true iff the polity (or its war/pact allies) holds an active sighting >= minConfidence. */
    public static boolean hasActiveThreatSighting(WarfareState state, UUID viewerPolityId, int minConfidence) {
        Objects.requireNonNull(state, "state");
        if (viewerPolityId == null || state.intelSightings.isEmpty()) return false;
        long now = state.clock.simTick();
        Set<UUID> shared = sharedIntelPolities(state, viewerPolityId);
        int inspected = 0;
        for (IntelSighting s : state.intelSightings.values()) {
            if (!s.activeAt(now) || !shared.contains(s.observerPolityId())) continue;
            if (s.confidence() >= minConfidence) return true;
            if (++inspected >= VIEWER_SIGHTING_LIMIT) break;
        }
        return false;
    }

    private static Set<UUID> sharedIntelPolities(WarfareState state, UUID viewerPolityId) {
        Set<UUID> sharedIntelPolities = new LinkedHashSet<>();
        if (viewerPolityId != null) {
            sharedIntelPolities.add(viewerPolityId);
            PolityModel.Polity viewerPolity = state.polities.get(viewerPolityId);
            if (viewerPolity != null) {
                sharedIntelPolities.addAll(viewerPolity.defensePactIds());
            }
            for (DiplomacyModel.War war : state.wars.values()) {
                if (war.phase() == DiplomacyModel.WarPhase.CLOSED) continue;
                if (war.isAttackerSide(viewerPolityId)) {
                    sharedIntelPolities.add(war.primaryAttackerId());
                    sharedIntelPolities.addAll(war.attackerAllies());
                } else if (war.isDefenderSide(viewerPolityId)) {
                    sharedIntelPolities.add(war.primaryDefenderId());
                    sharedIntelPolities.addAll(war.defenderAllies());
                }
            }
        }
        return sharedIntelPolities;
    }

    /**
     * Produces a strict viewer-filtered projection from authoritative server state.
     * Neutral observers, opposing clients, allied officers, and AI planners never receive hidden
     * coordinates, concealed companies, or undisclosed enemy inventories unless {@code operatorOverride} is true.
     */
    public static ViewerMapSnapshot forViewer(WarfareState state, UUID viewerPolityId, boolean operatorOverride) {
        Objects.requireNonNull(state, "state");
        long now = state.clock.simTick();
        Set<UUID> sharedIntelPolities = sharedIntelPolities(state, viewerPolityId);

        // Index active non-expired intel sightings visible to viewer/allies.
        Map<UUID, IntelSighting> bestSightingByPolity = new HashMap<>();
        List<ViewerSightingMarker> viewerSightings = new ArrayList<>();
        for (IntelSighting s : state.intelSightings.values()) {
            if (!s.activeAt(now)) continue;
            if (!operatorOverride && !sharedIntelPolities.contains(s.observerPolityId())) continue;
            long age = Math.max(0L, now - s.observedTick());
            int widenRadius = s.confirmedFriendlyOrDirect() ? s.uncertaintyRadius()
                    : (int) Math.min(256L, s.uncertaintyRadius() + age / 1200L * 8L);
            viewerSightings.add(new ViewerSightingMarker(
                    s.id(), s.subjectPolityId(), s.dimensionId(), s.labelKey(),
                    s.approxX(), s.approxZ(), widenRadius, age, s.confidence(), s.confirmedFriendlyOrDirect()));
            IntelSighting prior = bestSightingByPolity.get(s.subjectPolityId());
            if (prior == null || s.observedTick() > prior.observedTick()) {
                bestSightingByPolity.put(s.subjectPolityId(), s);
            }
            if (viewerSightings.size() >= VIEWER_SIGHTING_LIMIT) break;
        }

        Set<UUID> knownByDirectContact = new LinkedHashSet<>(sharedIntelPolities);
        for (PolityModel.SettlementMilitaryProfile prof : state.settlements.values()) {
            if (sharedIntelPolities.contains(prof.sovereignPolityId())) {
                knownByDirectContact.addAll(prof.knownNeighborPolities());
            }
        }
        Set<UUID> enemyPolities = new LinkedHashSet<>();
        if (viewerPolityId != null) {
            for (DiplomacyModel.War war : state.wars.values()) {
                if (war.phase() == DiplomacyModel.WarPhase.CLOSED) continue;
                if (war.isAttackerSide(viewerPolityId)) {
                    enemyPolities.add(war.primaryDefenderId());
                    enemyPolities.addAll(war.defenderAllies());
                } else if (war.isDefenderSide(viewerPolityId)) {
                    enemyPolities.add(war.primaryAttackerId());
                    enemyPolities.addAll(war.attackerAllies());
                }
            }
        }

        List<ViewerSettlementMarker> settlements = new ArrayList<>();
        Set<UUID> visibleSettlementIds = new HashSet<>();
        for (PolityModel.SettlementMilitaryProfile prof : state.settlements.values()) {
            if (prof.excluded() || prof.ruinOrPlaceholder()) continue;
            UUID pId = prof.sovereignPolityId();
            boolean ownOrAllied = operatorOverride || sharedIntelPolities.contains(pId);
            IntelSighting sighting = bestSightingByPolity.get(pId);
            boolean publicBorderOrKnown = ownOrAllied || knownByDirectContact.contains(pId) || sighting != null;
            if (!publicBorderOrKnown) continue;

            boolean exact = ownOrAllied || knownByDirectContact.contains(pId);
            int mx = exact ? prof.anchorX() : coarsenCoordinate(prof.anchorX(), Math.max(32, sighting.uncertaintyRadius()));
            int mz = exact ? prof.anchorZ() : coarsenCoordinate(prof.anchorZ(), Math.max(32, sighting.uncertaintyRadius()));
            PolityModel.Polity p = state.polities.get(pId);
            String displayName = p != null ? p.displayName() : prof.recognizedKingdomId();
            String badge = ownOrAllied ? "confirmed" : (sighting != null ? "reported" : "border");

            settlements.add(new ViewerSettlementMarker(
                    prof.settlementId(), pId, displayName, prof.dimensionId(),
                    mx, mz, exact, sharedIntelPolities.contains(pId),
                    enemyPolities.contains(pId), prof.occupied(), badge));
            visibleSettlementIds.add(prof.settlementId());
            if (settlements.size() >= VIEWER_SETTLEMENT_LIMIT) break;
        }

        List<ViewerRouteEdge> edges = new ArrayList<>();
        for (CampaignMapModel.RouteEdge edge : state.routeEdges.values()) {
            if (!edge.traversable()) continue;
            CampaignMapModel.RouteNode from = state.routes.get(edge.fromNodeId());
            CampaignMapModel.RouteNode to = state.routes.get(edge.toNodeId());
            if (from == null || to == null) continue;
            CampaignMapModel.EdgeDetails details = state.edgeDetails.get(edge.id());
            boolean surveyed = details == null || details.surveyed();
            boolean fromVisible = (from.settlementId() != null && visibleSettlementIds.contains(from.settlementId()))
                    || sharedIntelPolities.contains(from.controllerPolityId());
            boolean toVisible = (to.settlementId() != null && visibleSettlementIds.contains(to.settlementId()))
                    || sharedIntelPolities.contains(to.controllerPolityId());
            boolean visibleEndpoint = operatorOverride || (fromVisible && toVisible);
            if (!visibleEndpoint) continue;
            edges.add(new ViewerRouteEdge(
                    edge.id(), from.id(), to.id(), from.x(), from.z(), to.x(), to.z(),
                    edge.waterRoute(), from.accessOpen() && to.accessOpen(), surveyed));
            if (edges.size() >= VIEWER_EDGE_LIMIT) break;
        }

        List<String> publicNotices = state.history.stream()
                .filter(WarfareState.PublicHistoryEntry::isPublic)
                .skip(Math.max(0, state.history.size() - 8))
                .map(WarfareState.PublicHistoryEntry::translationKey)
                .toList();

        return new ViewerMapSnapshot(viewerPolityId, now, state.revision, settlements, edges, viewerSightings, publicNotices);
    }

    /** Coarsens undisclosed coordinates to deterministic bucket centers so exact coordinates never leak. */
    public static int coarsenCoordinate(int exactCoord, int bucketRadius) {
        int bucket = Math.max(32, bucketRadius);
        return Math.floorDiv(exactCoord, bucket) * bucket + bucket / 2;
    }
}
