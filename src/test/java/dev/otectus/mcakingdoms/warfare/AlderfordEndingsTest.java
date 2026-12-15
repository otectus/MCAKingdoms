package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Proves all three §1 endings for the crossing at Alderford through standard domain rules:
 * (1) Negotiated settlement with zero battle;
 * (2) Unobserved autonomous NPC campaign + treaty + identity conservation;
 * (3) Player intervention (escort/relief) altering the same seeded campaign.
 */
class AlderfordEndingsTest {
    private static final long FIXED_SEED = 0x5A1DE4F04DL;

    @Test
    void endingOneNegotiatedSettlementReopensCrossingWithoutWar() {
        var b = AlderfordFixture.create(12, 12, 100_000L);
        WarfareState s = b.state();

        // While ford is closed, short crossing path is blocked and route uses the bypass road.
        var closedPath = RouteEngine.findShortestPath(
                s.routes, s.routeEdges.values(),
                WarfareIds.deterministic("alderford:node:alderford"),
                WarfareIds.deterministic("alderford:node:greybank"),
                true, 64);
        assertTrue(closedPath.found());
        assertFalse(closedPath.nodeIds().contains(b.crossingNodeId()));
        assertTrue(closedPath.totalCost() > 10.0);

        // Mediated toll cap settles demand cleanly without war or casualties.
        var settled = DiplomacyEngine.settleDemandPeacefully(s, b.demandId(), b.crossingNodeId(), true, 2);
        assertEquals(DiplomacyModel.DemandState.MEDIATED, settled.state());
        assertTrue(s.wars.isEmpty());
        assertTrue(s.routes.get(b.crossingNodeId()).accessOpen());
        assertEquals(2, s.routes.get(b.crossingNodeId()).tollCap());

        var reopenedPath = RouteEngine.findShortestPath(
                s.routes, s.routeEdges.values(),
                WarfareIds.deterministic("alderford:node:alderford"),
                WarfareIds.deterministic("alderford:node:greybank"),
                true, 64);
        assertTrue(reopenedPath.nodeIds().contains(b.crossingNodeId()));
        assertEquals(5.0, reopenedPath.totalCost(), 1e-6);
        assertTrue(ConservationVerifier.verify(s).valid());
    }

    @Test
    void endingTwoUnobservedNpcCampaignResolvesDurablyAndEndingThreePlayerReliefChangesOutcome() {
        // Run A: unobserved seeded NPC campaign with 10 outnumbered Alderford escorts vs 14 Greybank guards.
        var npcBundle = AlderfordFixture.create(10, 14, 100_000L);
        WarfareState npcState = npcBundle.state();
        UUID warId = UUID.randomUUID();
        UUID engId = runCampaignWithOptionalRelief(npcBundle, warId, FIXED_SEED, false);

        var npcEng = npcState.engagements.get(engId);
        assertTrue(npcEng.concluded(), "Unobserved campaign must conclude deterministically without observer");
        assertEquals(npcBundle.greybankPolity(), npcEng.winnerPolityId(), "Unassisted outnumbered escorts lose crossing");
        assertFalse(npcState.routes.get(npcBundle.crossingNodeId()).accessOpen(), "Greybank keeps ford closed on victory");
        assertEquals("Greybank", npcState.polities.get(npcBundle.greybankPolity()).displayName());
        assertEquals("Alderford", npcState.polities.get(npcBundle.alderfordPolity()).displayName());
        assertNull(npcState.settlements.get(npcBundle.alderfordSettlement()).occupierPolityId(),
                "Disputed road never silently annexes kingdom");

        // Verify durable round-trip + ceasefire/treaty signature invalidation on edit.
        var reloaded = WarfareStateData.load(WarfareStateData.encode(npcState)).snapshot();
        UUID offerId = UUID.randomUUID();
        var offer = DiplomacyEngine.proposeTreaty(
                reloaded, offerId, warId, npcBundle.greybankPolity(), npcBundle.alderfordPolity(),
                Set.of(DiplomacyModel.OfferClause.SAFE_RETURN, DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP),
                "Ceasefire and toll accord", 4, 72_000L, 0L, 48_000L);
        assertTrue(offer.signedByPolityIds().contains(npcBundle.greybankPolity()));
        var edited = offer.editTerms(offer.clauses(), "Raised toll to 6", 6, 72_000L, 0L, offer.expiresTick() + 1000L);
        assertTrue(edited.signedByPolityIds().isEmpty(), "Material edit must invalidate existing signatures (§5)");
        edited = edited.sign(npcBundle.greybankPolity()).sign(npcBundle.alderfordPolity());
        reloaded.treaties.put(offerId, edited);
        var peaceWar = DiplomacyEngine.applySignedTreaty(reloaded, offerId);
        assertEquals(DiplomacyModel.WarPhase.RECOVERY_TRUCE, peaceWar.phase());
        assertTrue(ConservationVerifier.verify(reloaded).valid());

        // Run B: identical seed + rosters, EXCEPT player relief action reinforces Alderford escort with Highmere relief column.
        var playerBundle = AlderfordFixture.create(10, 14, 100_000L);
        WarfareState playerState = playerBundle.state();
        UUID reliefWarId = UUID.randomUUID();
        UUID reliefEngId = runCampaignWithOptionalRelief(playerBundle, reliefWarId, FIXED_SEED, true);

        var reliefEng = playerState.engagements.get(reliefEngId);
        assertTrue(reliefEng.concluded());
        assertEquals(playerBundle.alderfordPolity(), reliefEng.winnerPolityId(),
                "Player-escorted relief reverses the exact same seeded encounter");
        assertTrue(playerState.routes.get(playerBundle.crossingNodeId()).accessOpen(),
                "Reopened crossing follows victorious Alderford/Highmere relief");
        assertTrue(ConservationVerifier.verify(playerState).valid());
    }

    private static UUID runCampaignWithOptionalRelief(
            AlderfordFixture.Bundle b, UUID warId, long seed, boolean joinReliefColumn) {
        WarfareState s = b.state();
        DiplomacyEngine.declareWar(
                s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(),
                Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(),
                Set.of(), false, 1_200L, 168_000L, false);

        s.clock.advance(1_200L);
        DiplomacyEngine.tickDiplomacy(s);
        assertEquals(DiplomacyModel.WarPhase.ACTIVE, s.wars.get(warId).phase());

        Set<UUID> attCompanies = new LinkedHashSet<>();
        attCompanies.add(b.alderfordCompanyId());
        Set<UUID> attSoldiers = new LinkedHashSet<>(b.attackerSoldierIds());
        if (joinReliefColumn) {
            attCompanies.add(b.highmereReliefCompanyId());
            attSoldiers.addAll(s.companies.get(b.highmereReliefCompanyId()).soldierIds());
        }

        UUID engId = WarfareIds.engagementId(warId, s.clock.simTick());
        var engagement = new EngagementModel.Engagement(
                engId, warId, b.crossingNodeId(), "minecraft:overworld", 120, 64, 0,
                DiplomacyModel.WarGoal.CROSSING_ACCESS,
                ForceModel.RepresentationState.STRATEGIC, 0L, seed, 0L, 0L, s.clock.simTick(),
                0, 40,
                new EngagementModel.EngagementSide(b.alderfordPolity(), attCompanies, attSoldiers, Set.of(), Set.of(), 12, 1.0),
                new EngagementModel.EngagementSide(b.greybankPolity(), Set.of(b.greybankCompanyId()),
                        new LinkedHashSet<>(b.defenderSoldierIds()), Set.of(), Set.of(), 12, 1.05),
                true, Set.of(), false, null, List.of(), 1L);
        s.engagements.put(engId, engagement);

        for (int i = 0; i < 40 && !s.engagements.get(engId).concluded(); i++) {
            RemoteEngagementResolver.stepDueEngagements(s, false);
            s.clock.advance(RemoteEngagementResolver.STEP_INTERVAL_TICKS);
            DiplomacyEngine.tickDiplomacy(s);
        }
        return engId;
    }
}
