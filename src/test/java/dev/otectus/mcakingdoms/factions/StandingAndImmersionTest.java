package dev.otectus.mcakingdoms.factions;

import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.compat.mca.McaTemperament;
import dev.otectus.mcakingdoms.immersion.TemperamentDefinitions;
import dev.otectus.mcakingdoms.immersion.VillageFeelingService;
import dev.otectus.mcakingdoms.politics.GovernmentService;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 3 main-module systems (SPEC-13 PO-03, SPEC-14 FA-01/FA-02, SPEC-15 IM-01):
 * - StandingRules datapack parsing, invalid file rejection by name, daily limits, and receipt idempotency
 * - Petition standing bonus bounds [-20, +20]
 * - NPC agreement acceptance score formula and human reason keys (never exposing raw numbers)
 * - MCA personality normalization (7.7.6 & 7.8.5), unknown -> neutral fallback, and VillageFeeling formula bounds
 */
class StandingAndImmersionTest {
    @Test
    void t33_standingRulesIdempotencyDailyLimitAndValidation() {
        Consequences.clearSessionState();
        StandingRules.installForTests(StandingRules.DEFAULTS);
        UUID player = UUID.randomUUID();
        UUID receipt1 = UUID.randomUUID();

        // First application succeeds (+6 for realm_job_completed); replaying same receipt applies 0!
        assertEquals(6, Consequences.computeEffectiveDelta("mcakingdoms:realm_job_completed", player, "mcakingdoms:serenum", receipt1, 10L));
        assertEquals(0, Consequences.computeEffectiveDelta("mcakingdoms:realm_job_completed", player, "mcakingdoms:serenum", receipt1, 10L));

        // Daily limit of 18 allows 3 jobs (6+6+6=18), 4th job on same day yields 0; next day resets cleanly!
        assertEquals(6, Consequences.computeEffectiveDelta("mcakingdoms:realm_job_completed", player, "mcakingdoms:serenum", UUID.randomUUID(), 10L));
        assertEquals(6, Consequences.computeEffectiveDelta("mcakingdoms:realm_job_completed", player, "mcakingdoms:serenum", UUID.randomUUID(), 10L));
        assertEquals(0, Consequences.computeEffectiveDelta("mcakingdoms:realm_job_completed", player, "mcakingdoms:serenum", UUID.randomUUID(), 10L));
        assertEquals(6, Consequences.computeEffectiveDelta("mcakingdoms:realm_job_completed", player, "mcakingdoms:serenum", UUID.randomUUID(), 11L));

        // Petition standing bonus bounded to [-20, +20]
        assertEquals(20, Consequences.petitionStandingBonus(900));
        assertEquals(-20, Consequences.petitionStandingBonus(-800));
        assertEquals(4, Consequences.petitionStandingBonus(100));

        // Invalid standing rule file rejected by name
        List<String> problems = new ArrayList<>();
        StandingRules.parse(Map.of(
                ResourceLocation.tryParse("mcakingdoms:broken_rule"),
                JsonParser.parseString("{\"schema\":1,\"event\":\"mcakingdoms:test\",\"delta\":500}")), problems);
        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("broken_rule.json"));
    }

    @Test
    void t34_npcAgreementAcceptanceScoreAndReasons() {
        // Active war (-40) rejects even with neutral standing and names active_war reason
        var warEval = GovernmentService.evaluateNpcAgreementScore(
                0, false, 0, false, true, Set.of(Politics.Clause.HOSPITALITY), 0);
        assertFalse(warEval.accepted());
        assertEquals("politics.mcakingdoms.agreement.reason.active_war", warEval.strongestReasonKey());

        // Recent breach (-20) rejects neutral proposal and names recent_breach reason
        var breachEval = GovernmentService.evaluateNpcAgreementScore(
                0, false, 0, true, false, Set.of(Politics.Clause.HOSPITALITY), 0);
        assertFalse(breachEval.accepted());
        assertEquals("politics.mcakingdoms.agreement.reason.recent_breach", breachEval.strongestReasonKey());

        // High standing + shared enemy + civic aid accepts cleanly
        var acceptEval = GovernmentService.evaluateNpcAgreementScore(
                400, true, 2, false, false, Set.of(Politics.Clause.CIVIC_AID), 0);
        assertTrue(acceptEval.accepted());
        assertTrue(acceptEval.score() >= 50);

        // Intelligence exchange alone (-10) with neutral standing and 0 years clean -> score 40 -> refused!
        var intelEval = GovernmentService.evaluateNpcAgreementScore(
                0, false, 0, false, false, Set.of(Politics.Clause.INTELLIGENCE_EXCHANGE), 0);
        assertFalse(intelEval.accepted());
    }

    @Test
    void t35_temperamentsAndVillageFeelingsNeutralFallbacksAndBounds() {
        // Both MCA 7.7.6 (CONFIDENT, PEPPY) and 7.8.5 personalities map cleanly; unknown -> neutral
        assertEquals(Optional.of(ResourceLocation.tryParse("mca:confident")), McaTemperament.mapPersonalityName("CONFIDENT"));
        assertEquals(Optional.of(ResourceLocation.tryParse("mca:peppy")), McaTemperament.mapPersonalityName("PEPPY"));
        assertEquals(Optional.empty(), McaTemperament.mapPersonalityName(""));

        var greedy = TemperamentDefinitions.forPersonality("mca:greedy");
        assertEquals(10, greedy.ambition());
        assertEquals(-15, greedy.generosity());

        var unknown = TemperamentDefinitions.forPersonality("mca:nonexistent_custom_mood");
        assertEquals(TemperamentDefinitions.TraitShift.NEUTRAL, unknown);

        // Village feeling formula: clamp(avgHearts / 10, -10, +10) * strength, bounded [-20, +20]
        assertEquals(10, VillageFeelingService.computeFeeling(100.0, 1.0));
        assertEquals(20, VillageFeelingService.computeFeeling(250.0, 2.0));
        assertEquals(-10, VillageFeelingService.computeFeeling(-150.0, 1.0));
        assertEquals(0, VillageFeelingService.computeFeeling(100.0, 0.0));
    }
}
