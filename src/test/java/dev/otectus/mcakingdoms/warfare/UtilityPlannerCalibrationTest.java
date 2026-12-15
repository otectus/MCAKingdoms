package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class UtilityPlannerCalibrationTest {
    @Test
    void exactAlderfordGreybankHighmereCalibrationPassesAllThreeRuns() {
        UtilityPlanner.CalibrationResult result = UtilityPlanner.verifyAlderfordCalibration();
        assertTrue(result.alderfordValid(), "Alderford 6 fit, 2 home floor -> max 4 away, 6*6=36/day");
        assertTrue(result.greybankCanAffordWhenFunded(), "Greybank 6*6*4=144 fits inside 240");
        assertTrue(result.greybankRefusesWhenExhausted(), "Exhausted Greybank refuses offensive campaign");
        assertTrue(result.highmerePreventsDoubleCommit(), "Highmere cannot double-commit 2 away soldiers");
        assertTrue(result.civicOffYieldsIdenticalDecision(), "Pure native planner unaffected by civic absence");
        assertEquals("warfare.mcakingdoms.planner.greybank_exhausted_stores", result.greybankExhaustedReasonKey());
    }

    @Test
    void hysteresisRequiresMarginOfTwelveForTwoConsecutiveReviewsAndPeaceGetsEqualAttention() {
        var b = AlderfordFixture.create(4, 4, 90_000L);
        WarfareState s = b.state();
        UUID pid = b.alderfordPolity();

        var stayPeace = new UtilityPlanner.ActionCandidate(
                UtilityPlanner.ActionKind.STAY_PEACE, null,
                0.7, 0.7, 0.4, 0.7, 0.5,
                0.05, 0.05, 0.05, 0.05, 0.05, 0.0,
                0.0, 0.0, true, true, false, "", "warfare.mcakingdoms.planner.stay_peace");
        var invest = new UtilityPlanner.ActionCandidate(
                UtilityPlanner.ActionKind.INVEST, null,
                0.75, 0.80, 0.60, 0.80, 0.50,
                0.05, 0.05, 0.05, 0.05, 0.05, 0.0,
                0.0, 0.0, true, true, false, "", "warfare.mcakingdoms.planner.invest_readiness");
        var borderCampaign = new UtilityPlanner.ActionCandidate(
                UtilityPlanner.ActionKind.CAMPAIGN, b.greybankPolity(),
                0.95, 0.95, 0.95, 0.90, 0.40,
                0.05, 0.05, 0.05, 0.05, 0.05, 0.05,
                2.0, 0.0, true, true, false, "", "warfare.mcakingdoms.planner.press_campaign");

        // First review: even with >12 lead over best peaceful option, hysteresis waits for 2 consecutive reviews!
        var first = UtilityPlanner.evaluateCandidates(
                s, pid, UtilityPlanner.PlanningLevel.COUNCIL,
                List.of(stayPeace, invest, borderCampaign), false);
        assertEquals(UtilityPlanner.ActionKind.INVEST, first.chosenAction());
        assertEquals(1, first.consecutiveOffensiveLead());

        // Second consecutive review with >=12 lead unlocks CAMPAIGN cleanly.
        s.clock.advance(6_000L);
        var second = UtilityPlanner.evaluateCandidates(
                s, pid, UtilityPlanner.PlanningLevel.COUNCIL,
                List.of(stayPeace, invest, borderCampaign), false);
        assertEquals(UtilityPlanner.ActionKind.CAMPAIGN, second.chosenAction());
        assertEquals(2, second.consecutiveOffensiveLead());

        // Peaceful preset strictly blocks CAMPAIGN even if highest utility and persists cleanly through finite JSON.
        var peacefulRun = UtilityPlanner.evaluateCandidates(
                s, pid, UtilityPlanner.PlanningLevel.COUNCIL,
                List.of(stayPeace, invest, borderCampaign), true);
        assertEquals(UtilityPlanner.ActionKind.INVEST, peacefulRun.chosenAction());
        assertTrue(peacefulRun.rankedCandidates().stream().anyMatch(c -> !c.accepted() && Double.isFinite(c.utility())));
        var rt = WarfareStateData.load(WarfareStateData.encode(s));
        assertTrue(rt.writable());
        assertEquals(1, rt.snapshot().plannerTraces.size());
    }
}
