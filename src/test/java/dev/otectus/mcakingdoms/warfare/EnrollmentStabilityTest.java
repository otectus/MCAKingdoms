package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 0 warfare invariants: NW-02 polity affiliation enforcement (T-03)
 * and NW-03 tick-independent census fact equality (T-04).
 */
class EnrollmentStabilityTest {

    @Test
    void censusSameFactsIgnoresCapturedTickAndDetectsRealChanges() {
        var a = new PolityModel.CensusSnapshot(true, 16, 12, 8, 72L, 40L, "civic_bridge", 100L);
        var b = new PolityModel.CensusSnapshot(true, 16, 12, 8, 72L, 40L, "civic_bridge", 48_100L);
        assertNotEquals(a, b, "Record equals includes capturedTick");
        assertTrue(a.sameFacts(b), "sameFacts must ignore capturedTick so unchanged visits do not rewrite state");

        var differentAdults = new PolityModel.CensusSnapshot(true, 16, 11, 7, 72L, 40L, "civic_bridge", 48_100L);
        assertFalse(a.sameFacts(differentAdults));

        var differentFood = new PolityModel.CensusSnapshot(true, 16, 12, 8, 70L, 40L, "civic_bridge", 48_100L);
        assertFalse(a.sameFacts(differentFood));

        var unverified = PolityModel.CensusSnapshot.unverified(48_100L, "unloaded_chunk");
        assertFalse(a.sameFacts(unverified));
    }

    @Test
    void mapAffiliationsOnlyIncludeLeaderGrantCommanderAndActiveDuty() {
        WarfareState state = new WarfareState();
        UUID polityA = UUID.randomUUID();
        UUID polityB = UUID.randomUUID();
        UUID seatA = UUID.randomUUID();
        UUID seatB = UUID.randomUUID();
        UUID leaderA = UUID.randomUUID();
        UUID officerBoth = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();

        state.polities.put(polityA, new PolityModel.Polity(
                polityA, "Alderford", PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT,
                "mcakingdoms:madera", "", seatA, Set.of(seatA), leaderA, "Leader A", false,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced", "mcakingdoms:default",
                Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));
        state.polities.put(polityB, new PolityModel.Polity(
                polityB, "Greybank", PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT,
                "mcakingdoms:serenum", "", seatB, Set.of(seatB), UUID.randomUUID(), "Leader B", false,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced", "mcakingdoms:default",
                Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));

        UUID grantA = UUID.randomUUID();
        state.grants.put(grantA, new AuthorityRules.AuthorityGrant(
                grantA, officerBoth, leaderA, polityA, AuthorityRules.Role.MARSHAL,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.MARSHAL),
                Set.of(), Set.of(), -1L, 0L, -1L, 1L, false, 0L, ""));
        UUID compB = UUID.randomUUID();
        state.companies.put(compB, new ForceModel.Company(
                compB, polityB, seatB, "1st Greybank", officerBoth, null, Set.of(), Set.of(),
                null, null, ForceModel.SoldierOrder.DEFEND_AREA, ForceModel.Formation.LINE, 0L, 1L));
        state.validate();

        assertEquals(Set.of(polityA), FieldCommandNetwork.affiliations(state, leaderA));
        assertEquals(Set.of(polityA, polityB), FieldCommandNetwork.affiliations(state, officerBoth));
        assertTrue(FieldCommandNetwork.affiliations(state, outsider).isEmpty(), "Outsider must have no polity affiliations");
    }
}
