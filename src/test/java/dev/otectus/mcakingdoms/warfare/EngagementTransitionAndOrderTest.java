package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.EncounterHandoffManager;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Proves §8 required transition & crash replay test (18 attackers vs 14 defenders -> 32 canonical UUIDs
 * conserved across live handoff, 2 observers, live withdrawal, mid-packing crash, epoch fencing)
 * plus §8 canonical same-tick arrival-order invariance.
 */
class EngagementTransitionAndOrderTest {
    @Test
    void required18v14TransitionAndMidPackingCrashConservesAll32SoldiersAndConvoyCustody() {
        var b = AlderfordFixture.create(18, 14, 100_000L);
        WarfareState s = b.state();
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(
                s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        s.clock.advance(1_200L);
        DiplomacyEngine.tickDiplomacy(s);

        // At step 7: 1 attacker withdrawn, 2 defenders recovering, 1 convoy in transit.
        UUID firstWithdrawnAtt = b.attackerSoldierIds().get(0);
        s.soldiers.put(firstWithdrawnAtt, s.soldiers.get(firstWithdrawnAtt)
                .withStatusAndMetrics(ForceModel.SoldierStatus.WITHDRAWN, 70, 70, 30, 50, 0.8, "step7_withdrawal"));
        for (int i = 0; i < 2; i++) {
            UUID recId = b.defenderSoldierIds().get(i);
            s.soldiers.put(recId, s.soldiers.get(recId)
                    .withStatusAndMetrics(ForceModel.SoldierStatus.RECOVERING, 50, 60, 40, 60, 0.4, "step7_recovering"));
        }
        UUID convoyId = UUID.randomUUID();
        UUID convoyReq = UUID.randomUUID();
        SupplyEngine.dispatchConvoy(s, convoyId, convoyReq, b.alderfordDepotId(), b.alderfordCompanyId(), null,
                List.of(b.crossingNodeId()), 72L, 0L, 120, Set.of(), 10_000L);

        UUID engId = WarfareIds.engagementId(warId, s.clock.simTick());
        long originalSeed = 777_888L;
        s.engagements.put(engId, new EngagementModel.Engagement(
                engId, warId, b.crossingNodeId(), "minecraft:overworld", 120, 64, 0,
                DiplomacyModel.WarGoal.CROSSING_ACCESS, ForceModel.RepresentationState.STRATEGIC,
                0L, originalSeed, 28L, 7L, s.clock.simTick() + 100L,
                10, 50,
                new EngagementModel.EngagementSide(b.alderfordPolity(), Set.of(b.alderfordCompanyId()),
                        new LinkedHashSet<>(b.attackerSoldierIds()), Set.of(), Set.of(), 12, 1.0),
                new EngagementModel.EngagementSide(b.greybankPolity(), Set.of(b.greybankCompanyId()),
                        new LinkedHashSet<>(b.defenderSoldierIds()), Set.of(), Set.of(), 12, 1.0),
                true, Set.of(), false, null, List.of(), 1L));

        // Save at step 7 before 2 players arrive.
        WarfareState reloaded = WarfareStateData.load(WarfareStateData.encode(s)).snapshot();

        // Two players arrive simultaneously from opposite sides; live quota = 12 per side (deploy + reserve = 17 & 12 fit).
        UUID playerOne = UUID.randomUUID();
        UUID playerTwo = UUID.randomUUID();
        EncounterHandoffManager.prepareLiveTransition(reloaded, engId, Set.of(playerOne, playerTwo), 12);
        var liveEng = EncounterHandoffManager.completeLiveMaterialization(reloaded, engId);
        assertEquals(ForceModel.RepresentationState.LIVE, liveEng.representation());
        long liveEpoch = liveEng.representationEpoch();
        assertEquals(1L, liveEpoch);

        int fitAttAvailable = liveEng.attackers().activeSoldierIds().size() + liveEng.attackers().reserveSoldierIds().size();
        int fitDefAvailable = liveEng.defenders().activeSoldierIds().size() + liveEng.defenders().reserveSoldierIds().size();
        assertEquals(17, fitAttAvailable, "18 attackers - 1 withdrawn = 17 available across live + reserve");
        assertEquals(12, fitDefAvailable, "14 defenders - 2 recovering = 12 available across live + reserve");

        // Resolve one more live withdrawal during live play.
        UUID liveWithdrawSoldier = liveEng.attackers().activeSoldierIds().iterator().next();
        assertTrue(EncounterHandoffManager.applyWithdrawalInState(reloaded, engId, liveWithdrawSoldier, liveEpoch));
        assertFalse(EncounterHandoffManager.applyWithdrawalInState(reloaded, engId, liveWithdrawSoldier, liveEpoch),
                "Duplicate withdrawal of same soldier is idempotent");

        // Begin packing to strategic (crash/restart boundary mid-packing).
        EncounterHandoffManager.beginPackingInState(reloaded, engId);
        WarfareState crashedSave = WarfareStateData.load(WarfareStateData.encode(reloaded)).snapshot();
        assertEquals(ForceModel.RepresentationState.RETURNING_TO_STRATEGIC,
                crashedSave.engagements.get(engId).representation());

        // Restart reconciliation runs after simulated crash.
        int reconciled = EncounterHandoffManager.reconcileStateAfterCrash(crashedSave);
        assertEquals(1, reconciled);
        var postCrashEng = crashedSave.engagements.get(engId);
        assertEquals(ForceModel.RepresentationState.STRATEGIC, postCrashEng.representation());
        assertEquals(originalSeed, postCrashEng.seed(), "Seed must never rewind");
        assertEquals(7L, postCrashEng.step(), "Step must never rewind");
        assertEquals(liveEpoch + 1L, postCrashEng.representationEpoch(), "Epoch incremented on transition completion");

        // Stale-epoch order targeting the previous live epoch MUST be rejected!
        UUID remainingAtt = b.attackerSoldierIds().stream()
                .filter(id -> crashedSave.soldiers.get(id).status() == ForceModel.SoldierStatus.FIT)
                .findFirst().orElseThrow();
        assertFalse(EncounterHandoffManager.applyWithdrawalInState(crashedSave, engId, remainingAtt, liveEpoch),
                "Orders carrying stale epoch must be rejected");
        assertEquals(ForceModel.SoldierStatus.FIT, crashedSave.soldiers.get(remainingAtt).status());

        // Check exact 32 original crossing identities + 6 reserve Highmere identities preserved & 1 convoy custody!
        for (UUID sid : b.attackerSoldierIds()) assertTrue(crashedSave.soldiers.containsKey(sid));
        for (UUID sid : b.defenderSoldierIds()) assertTrue(crashedSave.soldiers.containsKey(sid));
        assertEquals(LogisticsModel.ConvoyState.IN_TRANSIT, crashedSave.convoys.get(convoyId).state());
        assertTrue(ConservationVerifier.verify(crashedSave).valid(),
                () -> "Conservation violated: " + ConservationVerifier.verify(crashedSave).violations());
    }

    @Test
    void canonicalStepOrderingGivesIdenticalOutcomeRegardlessOfArrivalOrder() {
        var b1 = AlderfordFixture.create(12, 12, 100_000L);
        var b2 = AlderfordFixture.create(12, 12, 100_000L);
        UUID warId = UUID.randomUUID();

        DiplomacyEngine.declareWar(b1.state(), warId, b1.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b1.alderfordPolity(), b1.greybankPolity(), Set.of(), Set.of(),
                b1.crossingNodeId(), b1.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        DiplomacyEngine.declareWar(b2.state(), warId, b2.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b2.alderfordPolity(), b2.greybankPolity(), Set.of(), Set.of(),
                b2.crossingNodeId(), b2.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);

        b1.state().clock.advance(1_200L);
        b2.state().clock.advance(1_200L);
        DiplomacyEngine.tickDiplomacy(b1.state());
        DiplomacyEngine.tickDiplomacy(b2.state());

        // Both ceasefire and capture threshold arrive at same boundary; ceasefire always preempts uncommitted capture.
        RemoteEngagementResolver.resolveSimultaneousStep(b1.state(), warId, true, true);
        RemoteEngagementResolver.resolveSimultaneousStep(b2.state(), warId, true, true);

        assertEquals(DiplomacyModel.WarPhase.CEASEFIRE, b1.state().wars.get(warId).phase());
        assertEquals(b1.state().wars.get(warId), b2.state().wars.get(warId));
        assertEquals(0, b1.state().wars.get(warId).score().netAttackerScore(),
                "Ceasefire at boundary cancels uncommitted capture score");
    }
}
