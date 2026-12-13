package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.SiegeLayoutService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SiegeAndProtectionTest {
    @Test
    void sixStageSiegeForbidsFlagOnlyCaptureAndHandlesMissingDefenderDataReliefAndTimeout() {
        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState s = b.state();
        UUID siegeId = UUID.randomUUID();
        UUID warId = UUID.randomUUID();

        var siege = SiegeLayoutService.initiateSiege(
                s, siegeId, warId, b.greybankSettlement(), b.alderfordPolity(),
                SiegeModel.SiegeLayout.WALLED_TOWN, 48_000L);
        assertEquals(SiegeModel.SiegeStage.SURVEY_ANNOUNCE, siege.stage());

        // Flag-only jump must fail!
        var initialSiege = siege;
        assertThrows(IllegalArgumentException.class, initialSiege::concludeByCapture);
        assertThrows(IllegalArgumentException.class, () -> initialSiege.advanceStage(SiegeModel.SiegeStage.CONTEST_SEAT));

        // Broken marker does not halt valid siege or auto-win; blocked access stops progression cleanly.
        siege = siege.onMarkerDestroyed(false);
        assertFalse(siege.markerIntact());
        siege = siege.withLayoutRevalidated(SiegeModel.SiegeLayout.WALLED_TOWN, true, false);
        s.sieges.put(siegeId, siege);

        var sBlocked = SiegeLayoutService.stepSiege(s, siegeId, false, false, false, false, false, 100);
        assertEquals(SiegeModel.SiegeStage.CAMP, sBlocked.stage());

        // Reopen access & supply route, progress step-by-step through OUTER_OBJECTIVE -> CONTEST_SEAT -> capture after 1200 ticks.
        SiegeLayoutService.reopenSupplyAndAccess(s, siegeId, SiegeModel.SiegeLayout.WALLED_TOWN);
        SiegeLayoutService.stepSiege(s, siegeId, true, false, false, false, false, 100); // -> CONTEST_ACCESS
        SiegeLayoutService.stepSiege(s, siegeId, true, false, false, false, false, 100); // -> OUTER_OBJECTIVE
        var seat = SiegeLayoutService.stepSiege(s, siegeId, true, true, false, false, false, 100); // -> CONTEST_SEAT
        assertEquals(SiegeModel.SiegeStage.CONTEST_SEAT, seat.stage());

        var mid = SiegeLayoutService.stepSiege(s, siegeId, true, true, true, false, false, 600);
        assertFalse(mid.concluded());
        assertEquals(600, mid.seatClockTicks());

        var captured = SiegeLayoutService.stepSiege(s, siegeId, true, true, true, false, false, 600);
        assertTrue(captured.concluded());
        assertTrue(captured.attackerCaptured());

        // Missing defender data blocks CONTEST_SEAT capture completely.
        UUID unverifiedSettlement = UUID.randomUUID();
        UUID uPolity = WarfareIds.polityForSettlement(unverifiedSettlement);
        s.polities.put(uPolity, s.polities.get(b.highmerePolity()));
        s.settlements.put(unverifiedSettlement, new PolityModel.SettlementMilitaryProfile(
                unverifiedSettlement, "minecraft:overworld", 400, 64, 400, 32, uPolity, null,
                "mcakingdoms:nord", "", "", false, false, false,
                PolityModel.CensusSnapshot.unverified(80_000L, "unloaded"),
                PolityModel.ProtectionFlags.none(), java.util.Set.of(), java.util.List.of(), 80_000L, 1L));
        UUID uSiege = UUID.randomUUID();
        var missingDef = SiegeLayoutService.initiateSiege(
                s, uSiege, warId, unverifiedSettlement, b.alderfordPolity(),
                SiegeModel.SiegeLayout.FALLBACK_UNMODIFIED, 48_000L);
        assertFalse(missingDef.defenderDataVerified());
        SiegeLayoutService.stepSiege(s, uSiege, true, false, false, false, false, 100);
        SiegeLayoutService.stepSiege(s, uSiege, true, false, false, false, false, 100);
        SiegeLayoutService.stepSiege(s, uSiege, true, true, false, false, false, 100);
        var stalled = SiegeLayoutService.stepSiege(s, uSiege, true, true, true, false, false, 1200);
        assertEquals(SiegeModel.SiegeStage.OUTER_OBJECTIVE, stalled.stage());
        assertFalse(stalled.concluded());

        // Timeout & Relief cleanly lift without unapproved capture.
        s.clock.advance(50_000L);
        var timedOut = SiegeLayoutService.stepSiege(s, uSiege, true, true, true, false, false, 100);
        assertTrue(timedOut.concluded());
        assertFalse(timedOut.attackerCaptured());
        assertEquals("warfare.mcakingdoms.siege.lifted_by_timeout", timedOut.conclusionReasonKey());
    }

    @Test
    void offlineFairnessSpectatorExclusionDisconnectGraceAndNonCombatantShieldHold() {
        // Spectators & attacker alts cannot admit irreversible action even when "present"
        var specDecision = WarfareProtectionPolicy.evaluateOfflineAction(
                WarfareProtectionPolicy.ProtectionClass.PLAYER_GOVERNED_TOWN, true, true, true, true, false, false);
        assertFalse(specDecision.irreversibleAllowed());
        assertTrue(specDecision.provisionalPressureAllowed());

        var offlineDecision = WarfareProtectionPolicy.evaluateOfflineAction(
                WarfareProtectionPolicy.ProtectionClass.PLAYER_GOVERNED_TOWN, true, false, true, false, false, false);
        assertFalse(offlineDecision.irreversibleAllowed());
        assertEquals("warfare.mcakingdoms.protection.defender_offline_hold", offlineDecision.reasonKey());

        // Repeated disconnects preserve established progress & expire to disengagement without reset/surrender (A11)
        var tracker = WarfareProtectionPolicy.DisconnectGraceTracker.connected(
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        tracker = tracker.onDisconnect(10_000L, 600L, 45);
        assertEquals(45, tracker.preservedObjectiveProgress());
        tracker = tracker.tickExpiry(10_600L, 2_400L, false);
        assertEquals(WarfareProtectionPolicy.GraceState.SUSPENDED_PROTECTED, tracker.state());
        assertEquals(45, tracker.preservedObjectiveProgress());

        tracker = tracker.onReconnect(11_000L);
        tracker = tracker.onDisconnect(12_000L, 600L, 60);
        tracker = tracker.onDisconnect(13_000L, 600L, 50);
        tracker = tracker.tickExpiry(13_700L, 2_400L, false);
        assertEquals(WarfareProtectionPolicy.GraceState.DISENGAGED_COOLDOWN, tracker.state());
        assertEquals(60, tracker.preservedObjectiveProgress());

        // Strict A10 target shield
        assertTrue(WarfareProtectionPolicy.isEligibleHostileTarget(
                WarfareProtectionPolicy.ParticipantKind.ACTIVE_COMBATANT, false, true, false));
        assertFalse(WarfareProtectionPolicy.isEligibleHostileTarget(
                WarfareProtectionPolicy.ParticipantKind.PET_COMPANION, false, true, false));
        assertFalse(WarfareProtectionPolicy.isEligibleHostileTarget(
                WarfareProtectionPolicy.ParticipantKind.SURRENDERED_UNIT, false, true, false));
        assertFalse(WarfareProtectionPolicy.isEligibleHostileTarget(
                WarfareProtectionPolicy.ParticipantKind.FAMILY_MEMBER, false, true, false));
        assertFalse(WarfareProtectionPolicy.isEligibleHostileTarget(
                WarfareProtectionPolicy.ParticipantKind.ACTIVE_COMBATANT, true, true, false));
        assertFalse(WarfareProtectionPolicy.isEligibleHostileTarget(
                WarfareProtectionPolicy.ParticipantKind.ACTIVE_COMBATANT, false, true, true));
    }
}
