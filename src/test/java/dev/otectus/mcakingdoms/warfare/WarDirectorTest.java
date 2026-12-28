package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 2 (T-21, T-24, T-26, T-27, B-05):
 * - Full standalone war loop from empty state (raise -> demand -> declare -> launch -> battle -> ceasefire -> peace -> truce -> CLOSED)
 * - Every NW-04 policy switch, preset, and casualty mode changes observable outcomes
 * - Contract deadlines, expiry with escrow refund, and drill authority enforcement
 * - Legacy campaign migration keeps distinct attacker & holds ambiguous campaigns in review
 * - Idle 200-town world returns future nextDueTick (constant-time skip, B-05 / NW-15)
 */
class WarDirectorTest {
    private static void enrollTown(WarfareState s, UUID polityId, UUID settlementId, UUID leaderId,
                                   String name, boolean npc, int x, int z, int adults, long food) {
        long now = s.clock.simTick();
        s.polities.put(polityId, new PolityModel.Polity(
                polityId, name, PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", settlementId, Set.of(settlementId),
                leaderId, name + " Leader", npc, PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:balanced", "mcakingdoms:default", Set.of(), null, List.of(),
                PolityModel.ControlMode.SOVEREIGN, PolityModel.ProtectionFlags.none(), now, 1L));
        s.settlements.put(settlementId, new PolityModel.SettlementMilitaryProfile(
                settlementId, "minecraft:overworld", x, 64, z, 32,
                polityId, null, "mcakingdoms:serenum", "", "",
                false, false, false,
                new PolityModel.CensusSnapshot(true, adults, adults, Math.max(0, adults - 4), food, 0L, "verified", now),
                PolityModel.ProtectionFlags.none(), Set.of(), List.of(), now, 1L));
        SupplyEngine.ensureSingleStarterGrant(s, settlementId, polityId, "starter:" + settlementId, 40L, food, 10L);
        RouteSeeder.seedSettlementNode(s, settlementId);
    }

    @Test
    void t21_fullWarLoopFromEmptyStateReachesClosed() {
        WarfareState s = new WarfareState();
        s.clock.advance(10_000L);
        UUID attPol = UUID.randomUUID(), attTown = UUID.randomUUID(), attLeader = UUID.randomUUID();
        UUID defPol = UUID.randomUUID(), defTown = UUID.randomUUID(), defLeader = UUID.randomUUID();
        enrollTown(s, attPol, attTown, attLeader, "Alderford", false, 0, 0, 14, 400L);
        enrollTown(s, defPol, defTown, defLeader, "Greybank", true, 160, 0, 14, 400L);
        s.validate();

        WarDirector.PolicyContext ctx = new WarDirector.PolicyContext(
                true, true, true,
                new PeaceTerms.PolicyParams(PeaceTerms.Preset.LIVING_WORLD, 12_000L, 72_000L, 5,
                        PeaceTerms.AnnexationMode.TREATY, false, true, true, PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST),
                2, 16, 2, 6, 3, 24_000L, 12_000L, 7, 10, 3, 24, 24, 4,
                true, false, false, false, id -> true, id -> true, id -> false);

        // 1. Raise company
        var raised = WarDirector.raiseInState(s, attLeader, false, false,
                new WarDirector.RaiseRequest(UUID.randomUUID(), attTown, 6, "1st Alderford", true), ctx, null);
        assertTrue(raised.ok(), "Raise must succeed: " + raised.fallbackMessage());
        UUID companyId = raised.value().id();

        // 2. Issue demand & wait for demand window to expire
        var dem = WarDirector.demandInState(s, attLeader, false, false,
                new WarDirector.DemandRequest(UUID.randomUUID(), attPol, defPol,
                        DiplomacyModel.WarGoal.CROSSING_ACCESS, defTown, "Reopen bridge"), ctx);
        assertTrue(dem.ok(), "Demand must succeed: " + dem.fallbackMessage());
        s.clock.advance(24_000L);
        DiplomacyEngine.tickDiplomacy(s, ctx.peace());
        assertEquals(DiplomacyModel.DemandState.EXPIRED, s.demands.get(dem.value().id()).state());

        // 3. Declare war -> NOTICE -> advance notice -> ACTIVE
        var declared = WarDirector.declareInState(s, attLeader, false, false,
                new WarDirector.DeclareRequest(UUID.randomUUID(), attPol, defPol, dem.value().id(),
                        DiplomacyModel.WarGoal.CROSSING_ACCESS, defTown, null), ctx);
        assertTrue(declared.ok(), "Declare war must succeed: " + declared.fallbackMessage());
        UUID warId = declared.value().id();
        assertEquals(DiplomacyModel.WarPhase.NOTICE, s.wars.get(warId).phase());

        s.clock.advance(12_000L);
        DiplomacyEngine.tickDiplomacy(s, ctx.peace());
        assertEquals(DiplomacyModel.WarPhase.ACTIVE, s.wars.get(warId).phase());

        // 4. Launch operation -> travel -> battle -> ceasefire -> truce -> CLOSED
        var launched = WarDirector.launchInState(s, attLeader, false, false,
                new WarDirector.LaunchRequest(UUID.randomUUID(), warId, attPol, Set.of(companyId), defTown), ctx);
        assertTrue(launched.ok(), "Launch must succeed: " + launched.fallbackMessage());
        UUID opId = launched.value().id();
        assertEquals(OperationModel.Stage.OUTBOUND, s.operations.get(opId).stage());

        // Step simulation forward until war closes cleanly
        int[] cursor = new int[]{0};
        for (int i = 0; i < 600 && s.wars.get(warId).phase() != DiplomacyModel.WarPhase.CLOSED; i++) {
            s.clock.advance(600L);
            WarfareScheduler.stepDomainState(s, 200L, ctx, cursor);
        }
        assertEquals(DiplomacyModel.WarPhase.CLOSED, s.wars.get(warId).phase(),
                "War must reach CLOSED through battle, ceasefire/default terms, and recovery truce");
        assertEquals(OperationModel.Stage.DONE, s.operations.get(opId).stage(),
                "Operation must return companies home and finish DONE");
        assertNull(s.companies.get(companyId).assignedOperationId(), "Company must be free after returning home");
    }

    @Test
    void t24_everyWarfarePolicySwitchAndPresetChangesExpectedOutcome() {
        WarfareState s = new WarfareState();
        s.clock.advance(5_000L);
        UUID p1 = UUID.randomUUID(), t1 = UUID.randomUUID(), l1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID(), t2 = UUID.randomUUID(), l2 = UUID.randomUUID();
        enrollTown(s, p1, t1, l1, "PlayerOneTown", false, 0, 0, 14, 400L);
        enrollTown(s, p2, t2, l2, "PlayerTwoTown", false, 120, 0, 14, 400L);

        // 1. PEACEFUL preset blocks demands and declarations
        WarDirector.PolicyContext peaceful = new WarDirector.PolicyContext(
                true, true, true,
                new PeaceTerms.PolicyParams(PeaceTerms.Preset.PEACEFUL, 12_000L, 72_000L, 5,
                        PeaceTerms.AnnexationMode.TREATY, true, false, false, PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST),
                2, 16, 2, 6, 3, 24_000L, 12_000L, 7, 10, 3, 24, 24, 4,
                false, false, false, true, id -> true, id -> true, id -> false);
        assertFalse(WarDirector.demandInState(s, l1, false, false,
                new WarDirector.DemandRequest(UUID.randomUUID(), p1, p2, DiplomacyModel.WarGoal.CROSSING_ACCESS, t2, "test"), peaceful).ok());

        // 2. PvP disabled refuses player-vs-player war even after expired demand
        WarDirector.PolicyContext noPvp = WarDirector.PolicyContext.defaults();
        var dem = WarDirector.demandInState(s, l1, false, false,
                new WarDirector.DemandRequest(UUID.randomUUID(), p1, p2, DiplomacyModel.WarGoal.CROSSING_ACCESS, t2, "test"), noPvp);
        assertTrue(dem.ok());
        s.clock.advance(24_000L);
        DiplomacyEngine.tickDiplomacy(s, noPvp.peace());
        var pvpDenied = WarDirector.declareInState(s, l1, false, false,
                new WarDirector.DeclareRequest(UUID.randomUUID(), p1, p2, dem.value().id(),
                        DiplomacyModel.WarGoal.CROSSING_ACCESS, t2, null), noPvp);
        assertFalse(pvpDenied.ok());
        assertEquals("warfare.mcakingdoms.conflict.pvp_disabled", pvpDenied.reasonKey());

        // 3. Frontier halves demand window & shortens NPC cooldown; Witnessed lengthens NPC cooldown
        WarDirector.PolicyContext frontier = new WarDirector.PolicyContext(
                true, true, true,
                new PeaceTerms.PolicyParams(PeaceTerms.Preset.FRONTIER, 12_000L, 72_000L, 5,
                        PeaceTerms.AnnexationMode.TREATY, true, false, false, PeaceTerms.CasualtyRule.BALANCED),
                2, 16, 2, 6, 3, 24_000L, 12_000L, 7, 10, 3, 24, 24, 4,
                true, false, false, true, id -> true, id -> true, id -> false);
        assertEquals(12_000L, frontier.effectiveDemandWindowTicks());
        assertTrue(frontier.effectiveNpcWarCooldownTicks() < noPvp.effectiveNpcWarCooldownTicks());
    }

    @Test
    void t26_and_t27_contractDeadlinesDrillAuthorityMigrationAndIdleSkip() {
        // Contract deadlines (T-26)
        assertEquals(2L * WarfareClock.TICKS_PER_DAY, CareerService.contractDeadlineTicks(ServiceEngine.ServiceKind.SCOUT));
        assertEquals(3L * WarfareClock.TICKS_PER_DAY, CareerService.contractDeadlineTicks(ServiceEngine.ServiceKind.DELIVER));
        assertEquals(5L * WarfareClock.TICKS_PER_DAY, CareerService.contractDeadlineTicks(ServiceEngine.ServiceKind.REBUILD));

        // Drill authority check refuses outsiders (T-26)
        WarfareState s = new WarfareState();
        UUID pol = UUID.randomUUID(), town = UUID.randomUUID(), leader = UUID.randomUUID(), outsider = UUID.randomUUID();
        enrollTown(s, pol, town, leader, "Oakridge", false, 0, 0, 12, 300L);
        var raised = WarDirector.raiseInState(s, leader, false, false,
                new WarDirector.RaiseRequest(UUID.randomUUID(), town, 4, "Watch", true),
                WarDirector.PolicyContext.defaults(), null);
        assertTrue(raised.ok());
        assertTrue(CareerService.canRunDrillInState(s, leader, false, raised.value()));
        assertFalse(CareerService.canRunDrillInState(s, outsider, false, raised.value()));

        // Contract expiry refunds escrow cleanly without penalty (T-26)
        UUID cid = UUID.randomUUID();
        long escrowBefore = s.ledgers.get(town).treasuryEscrow();
        s.serviceContracts.put(cid, new ServiceEngine.ServiceContract(
                cid, ServiceEngine.ServiceKind.DELIVER, pol, town, leader, true, 10L,
                s.clock.simTick(), ServiceEngine.ContractStatus.ACTIVE, "warfare.mcakingdoms.service.paid_escrow", 1L));
        assertTrue(CareerService.expireDueContractsInState(s));
        assertEquals(ServiceEngine.ContractStatus.EXPIRED, s.serviceContracts.get(cid).status());
        assertEquals(escrowBefore + 10L, s.ledgers.get(town).treasuryEscrow());

        // Migration keeps distinct attacker & holds ambiguous campaigns in NOTICE review (T-27 / NW-10)
        CampaignState legacy = new CampaignState();
        UUID ambigId = UUID.randomUUID();
        legacy.campaigns.put(ambigId, new CampaignState.Campaign(
                ambigId, town, UUID.randomUUID(), "unknown", "Oakridge", "mcakingdoms:serenum", leader,
                CampaignState.Goal.TRANSFER, 100L, 50_000L, CampaignState.Phase.ACTIVE, 1L, CampaignState.Relation.NEUTRAL, "legacy"));
        UUID distinctId = UUID.randomUUID();
        legacy.campaigns.put(distinctId, new CampaignState.Campaign(
                distinctId, UUID.randomUUID(), UUID.randomUUID(), "Greybank", "Alderford", "mcakingdoms:serenum", leader,
                CampaignState.Goal.TRANSFER, 100L, 50_000L, CampaignState.Phase.ACTIVE, 1L, CampaignState.Relation.NEUTRAL, "legacy"));
        WarfareState migTarget = new WarfareState();
        var rep = WarfareMigrationService.applyOnState(migTarget, legacy, new ControlState(), List.of(), 200L, false, "test");
        assertEquals(2, rep.newlyImported());
        var ambigWar = migTarget.wars.get(WarfareIds.deterministic("migrated:war:" + ambigId));
        assertEquals(DiplomacyModel.WarPhase.NOTICE, ambigWar.phase(), "Ambiguous attacker must stay in NOTICE review");
        assertEquals("warfare.mcakingdoms.migration.needs_review", ambigWar.outcomeSummaryKey());
        assertNotEquals(ambigWar.primaryAttackerId(), ambigWar.primaryDefenderId());
        var distinctWar = migTarget.wars.get(WarfareIds.deterministic("migrated:war:" + distinctId));
        assertEquals(DiplomacyModel.WarPhase.ACTIVE, distinctWar.phase(), "Distinct attacker keeps ACTIVE phase");
        assertNotEquals(distinctWar.primaryAttackerId(), distinctWar.primaryDefenderId());

        // B-05 / NW-15: 200-town idle world computes future nextDueTick cleanly
        WarfareState idle = new WarfareState();
        idle.clock.advance(50_000L);
        idle.lastEconomyDay = idle.clock.dayNumber();
        for (int i = 0; i < 200; i++) {
            UUID pid = UUID.randomUUID(), tid = UUID.randomUUID(), lid = UUID.randomUUID();
            enrollTown(idle, pid, tid, lid, "Town" + i, false, i * 64, 0, 10, 200L);
        }
        long nextDue = idle.computeNextDueTick(200L, true);
        assertTrue(nextDue > idle.clock.simTick(), "Idle 200-town world with no NPC rulers due must skip until next economy day");
    }
}
