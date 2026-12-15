package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CoalitionAndGoalsTest {
    @Test
    void allEightWarGoalsAndAllianceCycleAndSeparatePeaceInvariantsHold() {
        assertEquals(8, DiplomacyModel.WarGoal.values().length);
        for (DiplomacyModel.WarGoal g : DiplomacyModel.WarGoal.values()) {
            assertNotNull(CoalitionEngine.profileForGoal(g));
        }

        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState s = b.state();
        UUID fourthSettlement = UUID.randomUUID();
        UUID fourthPolity = WarfareIds.polityForSettlement(fourthSettlement);
        s.polities.put(fourthPolity, new PolityModel.Polity(
                fourthPolity, "Westmarch", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:lunari", "", fourthSettlement, Set.of(fourthSettlement),
                WarfareIds.councilLeaderId(fourthSettlement), "Baron Vane", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));

        // 1. Tributary cycle guard (A -> B, then B -> A rejected cleanly).
        CoalitionEngine.formPact(s, UUID.randomUUID(), CoalitionEngine.PactKind.TRIBUTARY,
                b.alderfordPolity(), fourthPolity, Set.of(), -1L);
        assertThrows(IllegalArgumentException.class, () ->
                CoalitionEngine.formPact(s, UUID.randomUUID(), CoalitionEngine.PactKind.TRIBUTARY,
                        fourthPolity, b.alderfordPolity(), Set.of(), -1L));

        // 2. Call-for-aid handles dual-allied neutrality & refused allies without placing anyone on both sides.
        CoalitionEngine.formPact(s, UUID.randomUUID(), CoalitionEngine.PactKind.DEFENSE_PACT,
                b.greybankPolity(), fourthPolity, Set.of(), -1L);
        UUID fifthSettlement = UUID.randomUUID();
        UUID fifthPolity = WarfareIds.polityForSettlement(fifthSettlement);
        s.polities.put(fifthPolity, new PolityModel.Polity(
                fifthPolity, "Stonebridge", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:madera", "", fifthSettlement, Set.of(fifthSettlement),
                WarfareIds.councilLeaderId(fifthSettlement), "Mayor Tor", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));
        CoalitionEngine.formPact(s, UUID.randomUUID(), CoalitionEngine.PactKind.DEFENSE_PACT,
                b.greybankPolity(), fifthPolity, Set.of(), -1L);

        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(b.highmerePolity()), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);

        // Dual ally (bound to both Alderford via tributary & Greybank via defense pact) stays neutral; fifth joins defender.
        UUID sixthSettlement = UUID.randomUUID();
        UUID sixthPolity = WarfareIds.polityForSettlement(sixthSettlement);
        s.polities.put(sixthPolity, new PolityModel.Polity(
                sixthPolity, "Oakhill", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:yew", "", sixthSettlement, Set.of(sixthSettlement),
                WarfareIds.councilLeaderId(sixthSettlement), "Elder Lin", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));
        var outcome = CoalitionEngine.resolveCallsForAid(
                s, warId, b.greybankPolity(), true,
                Set.of(fourthPolity, fifthPolity, sixthPolity),
                Map.of(fifthPolity, true, sixthPolity, false));
        assertTrue(outcome.joinedAllies().contains(fifthPolity));
        assertTrue(outcome.refusedAllies().contains(sixthPolity));

        // 3. Separate peace removes Fifth without allowing territorial or third-party crossing concession!
        assertThrows(IllegalArgumentException.class, () ->
                CoalitionEngine.negotiateSeparatePeace(s, warId, fifthPolity,
                        Set.of(DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP), 0L));
        var afterSep = CoalitionEngine.negotiateSeparatePeace(
                s, warId, fifthPolity, Set.of(DiplomacyModel.OfferClause.WHITE_PEACE), 0L);
        assertFalse(afterSep.defenderAllies().contains(fifthPolity));
        assertEquals(b.greybankPolity(), afterSep.primaryDefenderId());

        // 4. Relief goal cannot annex territory; edited treaty clears prior signatures; lost signatory transfers cleanly.
        UUID offerId = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () ->
                CoalitionEngine.validateAndProposeOrEdit(s, offerId, warId, b.alderfordPolity(), b.greybankPolity(),
                        Set.of(DiplomacyModel.OfferClause.ELIGIBLE_CESSION), "Annex", 0, 0L, 0L, 500L, 2400L));
        var proposed = CoalitionEngine.validateAndProposeOrEdit(
                s, offerId, warId, b.alderfordPolity(), b.greybankPolity(),
                Set.of(DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP), "Toll cap 2", 2, 72_000L, 50L, 200L, 4800L);
        assertTrue(proposed.signedByPolityIds().contains(b.alderfordPolity()));

        var edited = CoalitionEngine.validateAndProposeOrEdit(
                s, offerId, warId, b.alderfordPolity(), b.greybankPolity(),
                Set.of(DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP, DiplomacyModel.OfferClause.REPARATIONS),
                "Toll cap 3", 3, 72_000L, 500L, 80L, 4800L);
        assertEquals(2, edited.version());
        assertEquals(80L, edited.reparationsAmount(), "Insufficient treasury capped safely without negative debt");
        assertTrue(edited.signedByPolityIds().isEmpty(), "Edit requires full re-approval");

        var regencyReset = CoalitionEngine.handleLostSignatory(s, offerId, b.greybankPolity());
        assertNotNull(regencyReset);
        assertFalse(regencyReset.rejected());
        assertEquals(3, regencyReset.version());
    }

    @Test
    void sameCultureSeparateCouncilsAndMixedCultureUnifiedGovernmentA04() {
        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState s = b.state();

        // Both Alderford & Greybank share culture "mcakingdoms:serenum" yet keep separate councils.
        assertNotEquals(b.alderfordPolity(), b.greybankPolity());
        assertEquals(s.polities.get(b.alderfordPolity()).kingdomId(), s.polities.get(b.greybankPolity()).kingdomId());

        // Add mixed-culture second settlement under Highmere's single unified government.
        UUID southOutpost = UUID.randomUUID();
        var high = s.polities.get(b.highmerePolity());
        Set<UUID> mergedMembers = new LinkedHashSet<>(high.memberSettlementIds());
        mergedMembers.add(southOutpost);
        s.polities.put(high.id(), high.withMembersAndSeat(mergedMembers, high.seatSettlementId(), high.revision() + 1));
        s.settlements.put(southOutpost, new PolityModel.SettlementMilitaryProfile(
                southOutpost, "minecraft:overworld", 180, 64, 180, 32, high.id(), null,
                "mcakingdoms:lunari", "mcakingdoms:lunari", "", false, false, false,
                new PolityModel.CensusSnapshot(true, 16, 12, 4, 120L, 50L, "test", 80_000L),
                PolityModel.ProtectionFlags.none(), Set.of(b.alderfordPolity()), List.of(), 80_000L, 1L));
        s.validate();

        // Petition inside mixed-culture unified government resolves cleanly without cultural hostility.
        var petRes = CoalitionEngine.submitAndDeliberatePetition(
                s, UUID.randomUUID(), southOutpost, UUID.randomUUID(), "Mayor Kira",
                "relief_appeal", 50, 20, false);
        assertTrue(petRes.approved());
        assertEquals(high.id(), petRes.petition().polityId());
    }
}
