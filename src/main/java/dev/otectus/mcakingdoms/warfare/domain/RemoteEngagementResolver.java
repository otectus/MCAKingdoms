package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Deterministic 100-tick strategic engagement resolver and canonical 7-step turn ordering engine (§8).
 */
public final class RemoteEngagementResolver {
    public static final long STEP_INTERVAL_TICKS = 100L;

    private RemoteEngagementResolver() {
    }

    public record SideStrength(double power, int fitCount, double readinessNorm, double cohesionNorm, double supplyNorm) { }

    public static SideStrength computeStrength(WarfareState state, EngagementModel.EngagementSide side) {
        int fitCount = 0;
        double readinessSum = 0.0;
        double cohesionSum = 0.0;
        for (UUID sid : side.rosterSoldierIds()) {
            ForceModel.SoldierRecord s = state.soldiers.get(sid);
            if (s == null || !s.fitForDuty()) continue;
            fitCount++;
            readinessSum += s.readiness() / 100.0;
            cohesionSum += s.cohesion() / 100.0;
        }
        if (fitCount == 0) {
            return new SideStrength(0.0, 0, 0.0, 0.0, 0.0);
        }
        double readinessNorm = Math.max(0.0, Math.min(1.0, readinessSum / fitCount));
        double cohesionNorm = Math.max(0.0, Math.min(1.0, cohesionSum / fitCount));

        long carriedNutrition = 0L;
        for (UUID cid : side.companyIds()) {
            ForceModel.Company c = state.companies.get(cid);
            if (c != null) carriedNutrition += c.carriesNutritionUnits();
        }
        double supplyNorm = Math.max(0.15, Math.min(1.0, (double) carriedNutrition / Math.max(1.0, fitCount * 6.0)));
        double factor = Math.max(0.8, Math.min(1.2, side.siteFactor()));
        double power = fitCount * readinessNorm * cohesionNorm * supplyNorm * factor;
        return new SideStrength(power, fitCount, readinessNorm, cohesionNorm, supplyNorm);
    }

    /**
     * Executes one bounded deterministic step for every strategic engagement whose clock interval is due.
     */
    public static List<EngagementModel.Engagement> stepDueEngagements(
            WarfareState state, boolean lethalProfessionals) {
        return stepDueEngagements(
                state,
                lethalProfessionals ? PeaceTerms.CasualtyRule.LETHAL : PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST,
                PeaceTerms.DEFAULT_CEASEFIRE_TICKS);
    }

    /**
     * Executes one bounded deterministic step for every strategic engagement whose clock interval is due,
     * applying the configured {@link PeaceTerms.CasualtyRule} and ceasefire window (SPEC-17.5, SPEC-17.6, SPEC-17.9).
     */
    public static List<EngagementModel.Engagement> stepDueEngagements(
            WarfareState state, PeaceTerms.CasualtyRule casualtyRule, long ceasefireTicks) {
        PeaceTerms.CasualtyRule rule = casualtyRule == null ? PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST : casualtyRule;
        long ceasefireWindow = Math.max(1200L, ceasefireTicks);
        long now = state.clock.simTick();
        List<EngagementModel.Engagement> updatedList = new ArrayList<>();

        for (UUID eid : new ArrayList<>(state.engagements.keySet())) {
            EngagementModel.Engagement eng = state.engagements.get(eid);
            if (eng == null || eng.concluded()
                    || eng.representation() != ForceModel.RepresentationState.STRATEGIC
                    || now < eng.nextStepTick()) {
                continue;
            }
            // Packing may have completed for the battle before an unloaded person returns.
            if (unresolved(state, eng.attackers()) || unresolved(state, eng.defenders())) continue;
            DiplomacyModel.War war = state.wars.get(eng.warId());
            if (war == null || war.phase() != DiplomacyModel.WarPhase.ACTIVE) {
                continue;
            }

            SideStrength att = computeStrength(state, eng.attackers());
            SideStrength def = computeStrength(state, eng.defenders());
            double ratio = (att.power() - def.power()) / Math.max(1.0, att.power() + def.power());

            SplittableRandom rng = new SplittableRandom(eng.seed() ^ (eng.step() * 0x9E3779B97F4A7C15L) ^ eng.randomCursor());
            long cursor = eng.randomCursor() + 4L;

            int woundsA = 0, woundsB = 0, withdrawsA = 0, withdrawsB = 0;
            if (att.fitCount() > 0 && def.fitCount() > 0) {
                if (ratio < 0.25 && (rng.nextDouble() < 0.30 || ratio < -0.10)) {
                    if (applySingleStepCasualtyOrWithdrawal(state, war, eng.attackers(), rule, rng)) {
                        woundsA++;
                    } else {
                        withdrawsA++;
                    }
                }
                if (ratio > -0.25 && (rng.nextDouble() < 0.30 || ratio > 0.10)) {
                    if (applySingleStepCasualtyOrWithdrawal(state, war, eng.defenders(), rule, rng)) {
                        woundsB++;
                    } else {
                        withdrawsB++;
                    }
                }
            }

            int objDelta = 0;
            if (Math.abs(ratio) >= 0.08) {
                objDelta = (int) Math.round(ratio * 20.0);
                if (objDelta == 0) objDelta = ratio > 0 ? 1 : -1;
            } else if (def.fitCount() == 0 && att.fitCount() > 0) {
                objDelta = 25;
            } else if (att.fitCount() == 0 && def.fitCount() > 0) {
                objDelta = -25;
            }

            int nextProgress = Math.max(-eng.objectiveTarget(),
                    Math.min(eng.objectiveTarget(), eng.objectiveProgress() + objDelta));

            SideStrength afterA = computeStrength(state, eng.attackers());
            SideStrength afterB = computeStrength(state, eng.defenders());
            boolean concluded = false;
            UUID winner = null;
            if (afterB.fitCount() == 0 || nextProgress >= eng.objectiveTarget()) {
                concluded = true;
                winner = eng.attackers().polityId();
            } else if (afterA.fitCount() == 0 || nextProgress <= -eng.objectiveTarget()) {
                concluded = true;
                winner = eng.defenders().polityId();
            }

            long nextStep = eng.step() + 1L;
            var trace = new EngagementModel.TraceEntry(
                    nextStep, now, cursor, att.power(), def.power(),
                    afterA.fitCount(), afterB.fitCount(), woundsA, woundsB,
                    withdrawsA, withdrawsB, objDelta,
                    concluded ? "concluded" : "step");
            EngagementModel.Engagement nextEng = eng.withSteppedOutcome(
                    cursor, nextStep, now + STEP_INTERVAL_TICKS, nextProgress, concluded, winner, trace);
            state.engagements.put(eid, nextEng);
            updatedList.add(nextEng);

            if (concluded && winner != null) {
                applyEngagementVictory(state, nextEng, winner, ceasefireWindow);
            }
        }
        return updatedList;
    }

    /** Applies war score, exhaustion, crossing access, and ceasefire updates when an engagement concludes (strategic or live). */
    public static void applyEngagementVictory(
            WarfareState state,
            EngagementModel.Engagement concludedEng,
            UUID winner,
            long ceasefireTicks) {
        if (state == null || concludedEng == null || winner == null) return;
        DiplomacyModel.War war = state.wars.get(concludedEng.warId());
        if (war == null || war.phase() != DiplomacyModel.WarPhase.ACTIVE) return;
        long now = state.clock.simTick();
        long ceasefireWindow = Math.max(1200L, ceasefireTicks);
        UUID eid = concludedEng.id();
        boolean attackerWon = winner.equals(war.primaryAttackerId());
        DiplomacyModel.ScoreLedger nextScore = war.score()
                .recordReceipt(attackerWon, "engagement", "eng:" + eid, 15)
                .recordReceipt(attackerWon, "primary", "obj:" + eid, 25);
        // Battle exhaustion: +10 to loser, +5 to winner (SPEC-17.6).
        DiplomacyModel.ExhaustionState ex = war.exhaustion();
        DiplomacyModel.ExhaustionState nextEx = new DiplomacyModel.ExhaustionState(
                ex.attackerExhaustion() + (attackerWon ? 5 : 10),
                ex.defenderExhaustion() + (attackerWon ? 10 : 5),
                ex.lastSampleDay());
        if (war.frozenGoal() == DiplomacyModel.WarGoal.CROSSING_ACCESS
                && state.routes.containsKey(concludedEng.nodeId())) {
            var node = state.routes.get(concludedEng.nodeId());
            if (attackerWon) {
                state.routes.put(concludedEng.nodeId(), node.withController(winner, now).withAccessOpen(true, 0));
            }
        }
        if (PeaceTerms.endsImmediatelyAfterEngagement(war.frozenGoal())) {
            state.wars.put(war.id(), war.withPhaseAndClock(
                    DiplomacyModel.WarPhase.CEASEFIRE,
                    Math.addExact(now, ceasefireWindow),
                    war.recoveryUntilTick(),
                    nextScore, nextEx, "warfare.mcakingdoms.outcome.engagement_decided"));
        } else {
            state.wars.put(war.id(), war.withPhaseAndClock(
                    DiplomacyModel.WarPhase.ACTIVE,
                    war.ceasefireUntilTick(),
                    war.recoveryUntilTick(),
                    nextScore, nextEx, null));
        }
    }

    private static boolean unresolved(WarfareState state, EngagementModel.EngagementSide side) {
        for (var id : side.rosterSoldierIds()) {
            var person = state.servicePeople.get(id);
            var record = state.soldiers.get(id);
            if (person != null && person.snapshot().isEmpty() && record != null && record.fitForDuty()) return true;
        }
        return false;
    }

    /** Returns true if soldier was wounded/killed, false if soldier withdrew orderly. */
    private static boolean applySingleStepCasualtyOrWithdrawal(
            WarfareState state,
            DiplomacyModel.War war,
            EngagementModel.EngagementSide side,
            PeaceTerms.CasualtyRule casualtyRule,
            SplittableRandom rng) {
        List<ForceModel.SoldierRecord> fit = new ArrayList<>();
        for (UUID sid : side.rosterSoldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr != null && sr.fitForDuty()) fit.add(sr);
        }
        if (fit.isEmpty()) return false;
        fit.sort(Comparator.comparing(ForceModel.SoldierRecord::soldierId));
        ForceModel.SoldierRecord target = fit.get(rng.nextInt(fit.size()));

        boolean battleFatal = target.source() == ForceModel.PersonnelSource.PROFESSIONAL_POOL
                && target.morale() < 35 && rng.nextDouble() < 0.25;
        boolean canDie = PeaceTerms.isLethalOutcome(state, war, target.soldierId(), casualtyRule, battleFatal);
        ForceModel.SoldierStatus nextStatus;
        if (canDie) {
            nextStatus = ForceModel.SoldierStatus.DEAD;
        } else if (target.morale() < 45 || rng.nextBoolean()) {
            nextStatus = ForceModel.SoldierStatus.WITHDRAWN;
        } else {
            nextStatus = ForceModel.SoldierStatus.RECOVERING;
        }
        state.soldiers.put(target.soldierId(), target.withStatusAndMetrics(
                nextStatus,
                target.readiness() - 15,
                target.cohesion() - 10,
                target.fatigue() + 20,
                target.morale() - 12,
                nextStatus == ForceModel.SoldierStatus.DEAD ? 0.0 : 0.45,
                nextStatus.name().toLowerCase(Locale.ROOT)));
        if (nextStatus == ForceModel.SoldierStatus.RECOVERING && target.homeSettlementId() != null) {
            long now = state.clock.simTick();
            AftermathModel.WoundRecord existing = state.wounds.get(target.soldierId());
            long rev = existing == null ? 1L : existing.revision() + 1L;
            state.wounds.put(target.soldierId(), new AftermathModel.WoundRecord(
                    target.soldierId(), target.homeSettlementId(),
                    AftermathModel.WoundStatus.CONVALESCING,
                    now, Math.addExact(now, WarfareClock.TICKS_PER_DAY),
                    false, "wound:" + target.soldierId() + ":" + now, rev));
        }
        return nextStatus != ForceModel.SoldierStatus.WITHDRAWN;
    }

    /**
     * Canonical 7-step same-tick conflict resolution (§8): resolves ceasefire + threshold collisions
     * identically regardless of network packet arrival order.
     */
    public static void resolveSimultaneousStep(
            WarfareState state,
            UUID warId,
            boolean ceasefireSubmittedAtBoundary,
            boolean captureThresholdReachedAtBoundary) {
        resolveSimultaneousStep(state, warId, ceasefireSubmittedAtBoundary,
                captureThresholdReachedAtBoundary, PeaceTerms.DEFAULT_CEASEFIRE_TICKS);
    }

    public static void resolveSimultaneousStep(
            WarfareState state,
            UUID warId,
            boolean ceasefireSubmittedAtBoundary,
            boolean captureThresholdReachedAtBoundary,
            long ceasefireTicks) {
        DiplomacyModel.War war = state.wars.get(warId);
        if (war == null || war.phase() != DiplomacyModel.WarPhase.ACTIVE) return;
        long now = state.clock.simTick();
        // Step 2 (revocations/ceasefires/lawful peace) runs BEFORE Step 5 (uncommitted objective captures)!
        if (ceasefireSubmittedAtBoundary) {
            state.wars.put(warId, war.withPhaseAndClock(
                    DiplomacyModel.WarPhase.CEASEFIRE,
                    Math.addExact(now, Math.max(1200L, ceasefireTicks)),
                    war.recoveryUntilTick(),
                    war.score(), war.exhaustion(), "warfare.mcakingdoms.outcome.ceasefire_preempts_capture"));
            return;
        }
        if (captureThresholdReachedAtBoundary) {
            DiplomacyModel.ScoreLedger nextScore = war.score().recordReceipt(true, "primary", "capture:" + warId + ":" + now, 50);
            state.wars.put(warId, war.withPhaseAndClock(
                    DiplomacyModel.WarPhase.SETTLEMENT_PENDING, now, war.recoveryUntilTick(),
                    nextScore, war.exhaustion(), "warfare.mcakingdoms.outcome.objective_captured"));
        }
    }
}
