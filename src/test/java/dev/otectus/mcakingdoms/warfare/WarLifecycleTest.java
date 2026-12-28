package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 1A (T-08, T-09): polity leader/origin/grant reconciliation without changing polity ID,
 * ceasefire -> SETTLEMENT_PENDING -> default terms -> RECOVERY_TRUCE -> CLOSED lifecycle,
 * MIG-04 stale ceasefire grace extension, and BALANCED/REVERSIBLE/LETHAL casualty rules.
 */
class WarLifecycleTest {
    @Test
    void leaderAndPolicyRefreshKeepsPolityIdAndRotatesSystemGrants() {
        WarfareState s = new WarfareState();
        s.clock.advance(5_000L);
        UUID polityId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID oldLeader = UUID.randomUUID();
        UUID newLeader = UUID.randomUUID();

        assertTrue(WarfareCommandService.reconcilePolity(
                s, polityId, "Brookstead", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", settlementId, oldLeader, "Brookstead Council", true, 3));
        s.validate();
        assertEquals(polityId, s.polities.get(polityId).id());
        assertTrue(s.grantsOfActor(oldLeader).stream().anyMatch(g -> g.isActiveAt(s.clock.simTick())));

        // Unchanged call is a no-op
        assertFalse(WarfareCommandService.reconcilePolity(
                s, polityId, "Brookstead", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", settlementId, oldLeader, "Brookstead Council", true, 3));

        // Leadership changes to a player ruler -> polity ID preserved, old leader revoked, new RULER grant active
        assertTrue(WarfareCommandService.reconcilePolity(
                s, polityId, "Kingdom of Brookstead", PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT,
                "mcakingdoms:serenum", settlementId, newLeader, "PlayerOne", false, 3));
        s.validate();

        PolityModel.Polity updated = s.polities.get(polityId);
        assertEquals("Kingdom of Brookstead", updated.displayName());
        assertEquals(newLeader, updated.leaderId());
        assertFalse(updated.npcRuled());
        assertTrue(s.grantsOfActor(oldLeader).stream().noneMatch(g -> g.isActiveAt(s.clock.simTick())),
                "Removed leader must lose previous system authority grant");
        assertTrue(s.grantsOfActor(newLeader).stream()
                        .anyMatch(g -> g.isActiveAt(s.clock.simTick()) && g.role() == AuthorityRules.Role.RULER),
                "New ruler must hold active RULER grant");
    }

    @Test
    void everyWarStageReachesClosedIncludingMigratedStaleCeasefires() {
        var b = AlderfordFixture.create(12, 10, 50_000L);
        WarfareState s = b.state();
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(
                s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);

        // NOTICE -> ACTIVE
        s.clock.advance(1_200L);
        assertTrue(DiplomacyEngine.tickDiplomacy(s));
        assertEquals(DiplomacyModel.WarPhase.ACTIVE, s.wars.get(warId).phase());

        // Simulate legacy stale ceasefire (ceasefireUntilTick <= now; MIG-04)
        DiplomacyModel.War active = s.wars.get(warId);
        s.wars.put(warId, active.withPhaseAndClock(
                DiplomacyModel.WarPhase.CEASEFIRE, s.clock.simTick(), 0L,
                active.score().recordReceipt(true, "engagement", "e1", 15).recordReceipt(true, "primary", "o1", 25),
                active.exhaustion(), "legacy"));

        // MIG-04 gives one full ceasefire window so war does not settle immediately
        assertEquals(1, PeaceTerms.migrateStaleCeasefires(s, 12_000L));
        assertFalse(DiplomacyEngine.tickDiplomacy(s), "Migrated ceasefire must remain open during its new window");
        assertEquals(DiplomacyModel.WarPhase.CEASEFIRE, s.wars.get(warId).phase());

        // After ceasefire window passes -> SETTLEMENT_PENDING -> default terms -> RECOVERY_TRUCE
        s.clock.advance(12_000L);
        assertTrue(DiplomacyEngine.tickDiplomacy(s));
        assertEquals(DiplomacyModel.WarPhase.RECOVERY_TRUCE, s.wars.get(warId).phase());
        assertEquals("warfare.mcakingdoms.outcome.default_attacker_terms", s.wars.get(warId).outcomeSummaryKey());
        assertTrue(s.routes.get(b.crossingNodeId()).accessOpen(), "Decisive attacker victory on CROSSING_ACCESS reopens crossing");

        // After recovery truce passes -> CLOSED
        s.clock.advance(PeaceTerms.DEFAULT_TRUCE_TICKS);
        assertTrue(DiplomacyEngine.tickDiplomacy(s));
        assertEquals(DiplomacyModel.WarPhase.CLOSED, s.wars.get(warId).phase());
    }

    @Test
    void settlementPendingMigratesToRecoveryTruceOnNextTick() {
        var b = AlderfordFixture.create(10, 10, 40_000L);
        WarfareState s = b.state();
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(
                s, warId, b.demandId(), DiplomacyModel.WarGoal.LIMITED_RAID_RESTITUTION,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        DiplomacyModel.War w = s.wars.get(warId);
        s.wars.put(warId, w.withPhaseAndClock(
                DiplomacyModel.WarPhase.SETTLEMENT_PENDING, s.clock.simTick(), 0L,
                w.score(), w.exhaustion(), "pending"));

        assertTrue(DiplomacyEngine.tickDiplomacy(s));
        assertEquals(DiplomacyModel.WarPhase.RECOVERY_TRUCE, s.wars.get(warId).phase());
        assertEquals("warfare.mcakingdoms.outcome.default_white_peace", s.wars.get(warId).outcomeSummaryKey());
    }

    @Test
    void balancedCasualtyRuleRequiresPriorWoundInSameWar() {
        var b = AlderfordFixture.create(8, 8, 20_000L);
        WarfareState s = b.state();
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(
                s, warId, b.demandId(), DiplomacyModel.WarGoal.TERRITORIAL_CLAIM,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        DiplomacyModel.War war = s.wars.get(warId);
        UUID soldier = b.attackerSoldierIds().get(0);

        assertFalse(PeaceTerms.isLethalOutcome(s, war, soldier, PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST, true));
        assertTrue(PeaceTerms.isLethalOutcome(s, war, soldier, PeaceTerms.CasualtyRule.LETHAL, true));
        assertFalse(PeaceTerms.isLethalOutcome(s, war, soldier, PeaceTerms.CasualtyRule.BALANCED, true),
                "Unwounded soldier cannot die on first hit under BALANCED");

        s.wounds.put(soldier, new AftermathModel.WoundRecord(
                soldier, b.alderfordSettlement(), AftermathModel.WoundStatus.CONVALESCING,
                s.clock.simTick(), s.clock.simTick() + 24_000L, false, "w1", 1L));
        assertTrue(PeaceTerms.isLethalOutcome(s, war, soldier, PeaceTerms.CasualtyRule.BALANCED, true),
                "Soldier already wounded in the same war may die under BALANCED");
    }
}
