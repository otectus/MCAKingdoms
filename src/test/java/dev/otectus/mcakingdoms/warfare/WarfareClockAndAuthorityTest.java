package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WarfareClockAndAuthorityTest {
    @Test
    void monotonicClockAdvancesStepsAndConvertsLegacyDeadlinesByRemainingTime() {
        WarfareClock clock = new WarfareClock(12_000L, false);
        assertEquals(1L, clock.dayNumber());
        assertEquals(12_000L, clock.tickOfDay());

        assertEquals(36_000L, clock.advance(24_000L));
        assertEquals(2L, clock.dayNumber());
        assertThrows(IllegalArgumentException.class, () -> clock.advance(-1L));

        clock.setPaused(true);
        assertEquals(36_000L, clock.advance(1000L), "paused clock must not advance on tick");
        assertEquals(37_000L, clock.step(1000L), "explicit test step advances even when paused");

        long converted = WarfareClock.convertLegacyDeadline(50_000L, 45_000L, clock.simTick());
        assertEquals(42_000L, converted, "legacy deadline preserves remaining 5000 ticks on warfare clock");
        assertEquals(5_000L, clock.remainingTicks(converted));

        long past = WarfareClock.convertLegacyDeadline(10_000L, 12_000L, clock.simTick());
        assertEquals(clock.simTick(), past);
    }

    @Test
    void authorityRulesEnforceScopesPrecedenceSpendingCapsAndRevocation() {
        UUID polity = WarfareIds.polityForKingdom("mcakingdoms:serenum");
        UUID settlementA = UUID.randomUUID();
        UUID settlementB = UUID.randomUUID();
        UUID company1 = UUID.randomUUID();
        UUID issuer = UUID.randomUUID();
        UUID captainId = UUID.randomUUID();
        UUID regentId = UUID.randomUUID();

        // Non-sovereign roles cannot construct grants with DECLARE_WAR or TRANSFER_SOVEREIGNTY.
        assertThrows(IllegalArgumentException.class, () -> new AuthorityRules.AuthorityGrant(
                UUID.randomUUID(), captainId, issuer, polity, AuthorityRules.Role.CAPTAIN,
                Set.of(AuthorityRules.Permission.DECLARE_WAR),
                Set.of(settlementA), Set.of(), 100L, 0L, 10_000L, 1L, false, 0L, ""));

        AuthorityRules.AuthorityGrant captainGrant = new AuthorityRules.AuthorityGrant(
                UUID.randomUUID(), captainId, issuer, polity, AuthorityRules.Role.CAPTAIN,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.CAPTAIN),
                Set.of(settlementA), Set.of(company1), 100L, 100L, 2000L, 1L, false, 0L, "");

        var okReq = new AuthorityRules.AuthorityRequest(
                captainId, polity, settlementA, company1, AuthorityRules.Permission.SET_FORMATION,
                0L, true, false, false);
        assertTrue(AuthorityRules.evaluate(okReq, List.of(captainGrant), true, false, false, 500L, 5L, "Council").allowed());

        // Scoped out of settlement B
        var wrongSettlement = new AuthorityRules.AuthorityRequest(
                captainId, polity, settlementB, company1, AuthorityRules.Permission.SET_FORMATION,
                0L, true, false, false);
        var dec = AuthorityRules.evaluate(wrongSettlement, List.of(captainGrant), true, false, false, 500L, 5L, "Council");
        assertFalse(dec.allowed());
        assertEquals("warfare.mcakingdoms.authority.insufficient_scope", dec.reasonKey());
        assertEquals(5L, dec.currentRevision());
        assertEquals("Council", dec.approverHint());

        // Provider veto and legal refusal override even valid grants
        assertFalse(AuthorityRules.evaluate(okReq, List.of(captainGrant), true, true, false, 500L, 5L, "Council").allowed());
        assertFalse(AuthorityRules.evaluate(okReq, List.of(captainGrant), false, false, false, 500L, 5L, "Council").allowed());
        assertFalse(AuthorityRules.evaluate(okReq, List.of(captainGrant), true, false, false, 500L, 5L, "Council").reasonKey().contains("veto"));

        // Offline regent restrictions block spending or offensive declarations
        AuthorityRules.AuthorityGrant regentGrant = new AuthorityRules.AuthorityGrant(
                UUID.randomUUID(), regentId, issuer, polity, AuthorityRules.Role.REGENT,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.REGENT),
                Set.of(), Set.of(), 1000L, 0L, -1L, 2L, false, 0L, "");
        var offlineSpend = new AuthorityRules.AuthorityRequest(
                regentId, polity, settlementA, null, AuthorityRules.Permission.SET_BUDGET,
                50L, false, false, true);
        assertFalse(AuthorityRules.evaluate(offlineSpend, List.of(regentGrant), true, false, false, 500L, 5L, "Ruler").allowed());

        // Revocation and expiration immediately invalidate stale grants
        AuthorityRules.AuthorityGrant revoked = captainGrant.revoke(6L, "dismissed");
        var revokedDec = AuthorityRules.evaluate(okReq, List.of(revoked), true, false, false, 500L, 6L, "Council");
        assertFalse(revokedDec.allowed());
        assertEquals("warfare.mcakingdoms.authority.grant_revoked_or_expired", revokedDec.reasonKey());
        assertFalse(AuthorityRules.evaluate(okReq, List.of(captainGrant), true, false, false, 2500L, 6L, "Council").allowed());
    }
}
