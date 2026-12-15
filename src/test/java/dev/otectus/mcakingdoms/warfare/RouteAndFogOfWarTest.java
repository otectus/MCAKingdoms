package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class RouteAndFogOfWarTest {
    @Test
    void crossDimensionBlockedInferredPenalizedAndWaterManifestDivertsSafelyOnClosedPort() {
        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState s = b.state();

        UUID pA = UUID.randomUUID();
        UUID pB = UUID.randomUUID();
        UUID netherNode = UUID.randomUUID();
        s.routes.put(pA, new CampaignMapModel.RouteNode(pA, "West Port", "minecraft:overworld",
                CampaignMapModel.NodeKind.PORT, b.alderfordSettlement(), b.alderfordPolity(), 0, 63, 40, true, 0, 80_000L));
        s.routes.put(pB, new CampaignMapModel.RouteNode(pB, "East Port", "minecraft:overworld",
                CampaignMapModel.NodeKind.PORT, b.greybankSettlement(), b.greybankPolity(), 240, 63, 40, true, 0, 80_000L));
        s.routes.put(netherNode, new CampaignMapModel.RouteNode(netherNode, "Far Gate", "minecraft:the_nether",
                CampaignMapModel.NodeKind.JUNCTION, null, b.greybankPolity(), 10, 64, 10, true, 0, 80_000L));

        UUID seaEdgeId = UUID.randomUUID();
        CampaignMapModel.RouteEdge seaEdge = new CampaignMapModel.RouteEdge(seaEdgeId, pA, pB, 10.0, true, true, 12, 80_000L);
        UUID dimEdgeId = UUID.randomUUID();
        CampaignMapModel.RouteEdge dimEdge = new CampaignMapModel.RouteEdge(dimEdgeId, pA, netherNode, 5.0, false, true, 12, 80_000L);
        s.routeEdges.put(seaEdgeId, seaEdge);
        s.routeEdges.put(dimEdgeId, dimEdge);
        s.edgeDetails.put(seaEdgeId, new CampaignMapModel.EdgeDetails(seaEdgeId, false, "ship_convoy", 0, 0, Set.of(), false));

        RouteEngine.RouteCache cache = new RouteEngine.RouteCache();
        // Cross-dimensional route must be unreachable by default!
        var dimPath = cache.getOrCompute(1L, b.alderfordPolity(), pA, netherNode,
                RouteEngine.RouteRequestOptions.amphibious(12, 4, false),
                () -> RouteEngine.findPathWithPolicy(s.routes, s.routeEdges.values(), s.edgeDetails,
                        b.alderfordPolity(), pA, netherNode, RouteEngine.RouteRequestOptions.amphibious(12, 4, false)));
        assertFalse(dimPath.found());

        // Inferred water edge incurs 1.75x penalty and is blocked when surveyed-only is required.
        var inferredPath = RouteEngine.findPathWithPolicy(s.routes, s.routeEdges.values(), s.edgeDetails,
                b.alderfordPolity(), pA, pB, RouteEngine.RouteRequestOptions.amphibious(12, 4, false));
        assertTrue(inferredPath.found());
        assertEquals(17.5, inferredPath.totalCost(), 0.01);

        var strictSurveyed = RouteEngine.findPathWithPolicy(s.routes, s.routeEdges.values(), s.edgeDetails,
                b.alderfordPolity(), pA, pB, RouteEngine.RouteRequestOptions.amphibious(12, 4, true));
        assertFalse(strictSurveyed.found());

        // Embarkation + destination closes mid-voyage -> diverts safely to home port conserving company!
        UUID manifestId = UUID.randomUUID();
        var m = RouteEngine.embarkWaterTransport(s, manifestId, b.alderfordCompanyId(), UUID.randomUUID(), pA, pB, 400L, 12);
        assertEquals(CampaignMapModel.ManifestState.AT_SEA, m.state());

        s.routes.put(pB, s.routes.get(pB).withAccessOpen(false, 0));
        s.clock.advance(600L);
        var done = RouteEngine.concludeOrDivertWaterManifest(s, manifestId);
        assertEquals(CampaignMapModel.ManifestState.DIVERTED_SAFE_PORT, done.state());
        assertEquals(pA, s.companies.get(b.alderfordCompanyId()).currentNodeId());
        assertEquals(4, s.companies.get(b.alderfordCompanyId()).soldierIds().size());
    }

    @Test
    void opposingEdgeCollisionEmitsSingleCanonicalEncounterAndFogOfWarHidesUndiscoveredCoords() {
        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState s = b.state();
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        s.clock.advance(1_200L);
        DiplomacyEngine.tickDiplomacy(s);

        UUID edgeId = UUID.randomUUID();
        CampaignMapModel.EdgeMovement mAtt = new CampaignMapModel.EdgeMovement(
                UUID.randomUUID(), b.alderfordPolity(), warId, b.alderfordCompanyId(),
                b.crossingNodeId(), b.greybankSettlement(), edgeId, 82_000L, 84_000L);
        CampaignMapModel.EdgeMovement mDef = new CampaignMapModel.EdgeMovement(
                UUID.randomUUID(), b.greybankPolity(), warId, b.greybankCompanyId(),
                b.greybankSettlement(), b.crossingNodeId(), edgeId, 82_500L, 84_500L);

        var col1 = RouteEngine.detectOpposingCrossings(List.of(mAtt, mDef), s.wars);
        var col2 = RouteEngine.detectOpposingCrossings(List.of(mDef, mAtt), s.wars);
        assertEquals(1, col1.size());
        assertEquals(col1.get(0).encounterId(), col2.get(0).encounterId());

        // Hidden fourth settlement with non-public coordinates is completely hidden from Alderford client & neutral observer (A20).
        UUID secretSettlement = UUID.randomUUID();
        UUID secretPolity = WarfareIds.polityForSettlement(secretSettlement);
        s.polities.put(secretPolity, new PolityModel.Polity(
                secretPolity, "Hidden Bastion", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:lunari", "", secretSettlement, Set.of(secretSettlement),
                WarfareIds.councilLeaderId(secretSettlement), "Secret Warden", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));
        s.settlements.put(secretSettlement, new PolityModel.SettlementMilitaryProfile(
                secretSettlement, "minecraft:overworld", 1337, 64, -9999, 32, secretPolity, null,
                "mcakingdoms:lunari", "", "", false, false, false,
                new PolityModel.CensusSnapshot(true, 10, 8, 2, 100L, 0L, "test", 80_000L),
                PolityModel.ProtectionFlags.none(), Set.of(), List.of(), 80_000L, 1L));
        s.validate();

        IntelSnapshot.ViewerMapSnapshot alderView = IntelSnapshot.forViewer(s, b.alderfordPolity(), false);
        assertTrue(alderView.settlements().stream().noneMatch(m -> secretSettlement.equals(m.settlementId())),
                "Undiscovered fortress coordinates must never appear in opposing or allied snapshots");
        IntelSnapshot.ViewerMapSnapshot neutralView = IntelSnapshot.forViewer(s, null, false);
        assertTrue(neutralView.settlements().isEmpty(),
                "Neutral un-allied observer without sightings must not see private settlement positions");
        IntelSnapshot.ViewerMapSnapshot opView = IntelSnapshot.forViewer(s, null, true);
        assertTrue(opView.settlements().stream().anyMatch(m -> secretSettlement.equals(m.settlementId())));
    }
}
