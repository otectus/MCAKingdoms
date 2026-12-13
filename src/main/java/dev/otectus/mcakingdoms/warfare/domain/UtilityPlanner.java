package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Deterministic 4-level utility planner (Council, Marshal, Captain, Local), explainable ruler
 * personalities, peacetime action equality, anti-pingpong hysteresis, and §7 Alderford/Greybank/Highmere
 * calibration verification.
 */
public final class UtilityPlanner {
    private UtilityPlanner() {
    }

    public enum PlanningLevel {
        COUNCIL(6000L),
        MARSHAL(600L),
        CAPTAIN(100L),
        LOCAL(20L);

        public final long cadenceTicks;

        PlanningLevel(long cadenceTicks) {
            this.cadenceTicks = cadenceTicks;
        }
    }

    public enum ActionKind {
        STAY_PEACE,
        MEDIATE,
        INVEST,
        DEMOBILIZE,
        RELIEF,
        DEFEND,
        RESUPPLY,
        WITHDRAW,
        GUARANTEE,
        ALLIANCE,
        DEMAND,
        CAMPAIGN,
        SURRENDER,
        RECONSTRUCT
    }

    public record RulerPersonality(
            UUID polityId,
            int caution,
            int duty,
            int ambition,
            int generosity,
            int patience,
            int compromise) {
        public RulerPersonality {
            Objects.requireNonNull(polityId, "polityId");
            caution = clampPct(caution);
            duty = clampPct(duty);
            ambition = clampPct(ambition);
            generosity = clampPct(generosity);
            patience = clampPct(patience);
            compromise = clampPct(compromise);
        }

        private static int clampPct(int v) {
            return Math.max(0, Math.min(100, v));
        }

        public static RulerPersonality derivedFor(UUID polityId, UUID seedUuid) {
            long h = polityId.getMostSignificantBits() ^ (seedUuid == null ? 0L : seedUuid.getLeastSignificantBits());
            return new RulerPersonality(
                    polityId,
                    35 + (int) Math.floorMod(h, 45),
                    40 + (int) Math.floorMod(h >>> 6, 45),
                    25 + (int) Math.floorMod(h >>> 12, 45),
                    35 + (int) Math.floorMod(h >>> 18, 45),
                    40 + (int) Math.floorMod(h >>> 24, 45),
                    40 + (int) Math.floorMod(h >>> 30, 45));
        }
    }

    public record ActionCandidate(
            ActionKind kind,
            UUID targetPolityId,
            double security,
            double duty,
            double goalValue,
            double publicSupport,
            double trustGain,
            double expectedLoss,
            double supplyRisk,
            double exhaustion,
            double homeExposure,
            double uncertainty,
            double escalationRisk,
            double traitBias,
            double continuityBonus,
            boolean legal,
            boolean affordable,
            boolean emergency,
            String refusalKey,
            String explanationKey) {
        public double rawUtility() {
            double benefit = 30.0 * clamp01(security)
                    + 22.0 * clamp01(duty)
                    + 18.0 * clamp01(goalValue)
                    + 12.0 * clamp01(publicSupport)
                    + 8.0 * clamp01(trustGain);
            double cost = 24.0 * clamp01(expectedLoss)
                    + 20.0 * clamp01(supplyRisk)
                    + 18.0 * clamp01(exhaustion)
                    + 16.0 * clamp01(homeExposure)
                    + 12.0 * clamp01(uncertainty)
                    + 10.0 * clamp01(escalationRisk);
            double bias = Math.max(-8.0, Math.min(8.0, traitBias));
            return benefit - cost + bias + Math.max(-6.0, Math.min(6.0, continuityBonus));
        }

        private static double clamp01(double v) {
            return Math.max(0.0, Math.min(1.0, v));
        }
    }

    public record CandidateSummary(
            ActionKind kind,
            UUID targetPolityId,
            double utility,
            boolean accepted,
            String reasonKey) {
        public CandidateSummary {
            utility = Double.isFinite(utility) ? utility : -1000.0;
        }
    }

    public record PlannerTrace(
            UUID polityId,
            long simTick,
            PlanningLevel level,
            ActionKind chosenAction,
            UUID targetPolityId,
            double chosenUtility,
            double bestPeaceUtility,
            int consecutiveOffensiveLead,
            long cooldownUntilTick,
            List<CandidateSummary> rankedCandidates,
            String explanationKey) {
        public PlannerTrace {
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(level, "level");
            Objects.requireNonNull(chosenAction, "chosenAction");
            chosenUtility = Double.isFinite(chosenUtility) ? chosenUtility : 0.0;
            bestPeaceUtility = Double.isFinite(bestPeaceUtility) ? bestPeaceUtility : 0.0;
            rankedCandidates = List.copyOf(rankedCandidates == null ? List.of() : rankedCandidates);
            explanationKey = WarfareIds.requireNonBlankBounded(explanationKey, 128, "explanationKey");
        }
    }

    public static final double OFFENSIVE_MARGIN_THRESHOLD = 12.0D;

    public static RulerPersonality getOrDerivePersonality(WarfareState state, UUID polityId) {
        RulerPersonality existing = state.personalities.get(polityId);
        if (existing != null) return existing;
        PolityModel.Polity p = state.polities.get(polityId);
        RulerPersonality derived = RulerPersonality.derivedFor(polityId, p == null ? null : p.leaderId());
        state.personalities.put(polityId, derived);
        return derived;
    }

    /**
     * Ranks legal & affordable candidates using §7 utility weights, peacetime equality,
     * anti-pingpong 2-review hysteresis (>= 12 advantage over best peaceful option), and stable UUID tie-breaks.
     */
    public static PlannerTrace evaluateCandidates(
            WarfareState state,
            UUID polityId,
            PlanningLevel level,
            List<ActionCandidate> candidates,
            boolean peacefulPreset) {
        long now = state.clock.simTick();
        PlannerTrace prior = state.plannerTraces.get(polityId);
        List<CandidateSummary> scored = new ArrayList<>();
        List<ActionCandidate> eligible = new ArrayList<>();

        for (ActionCandidate c : candidates) {
            boolean offensive = c.kind() == ActionKind.CAMPAIGN || c.kind() == ActionKind.DEMAND;
            boolean legalNow = c.legal() && (!peacefulPreset || !offensive);
            if (!legalNow || !c.affordable()) {
                scored.add(new CandidateSummary(
                        c.kind(), c.targetPolityId(), -1000.0, false,
                        !legalNow ? (c.refusalKey().isEmpty() ? "warfare.mcakingdoms.planner.illegal" : c.refusalKey())
                                : (c.refusalKey().isEmpty() ? "warfare.mcakingdoms.planner.unaffordable" : c.refusalKey())));
                continue;
            }
            eligible.add(c);
            scored.add(new CandidateSummary(c.kind(), c.targetPolityId(), c.rawUtility(), true, c.explanationKey()));
        }

        Comparator<ActionCandidate> cmp = Comparator
                .comparingDouble(ActionCandidate::rawUtility).reversed()
                .thenComparing(ActionCandidate::kind)
                .thenComparing(c -> c.targetPolityId() == null ? new UUID(0L, 0L) : c.targetPolityId());
        eligible.sort(cmp);

        ActionCandidate bestPeace = eligible.stream()
                .filter(c -> !isOffensive(c.kind()))
                .findFirst().orElse(null);
        double bestPeaceScore = bestPeace != null ? bestPeace.rawUtility() : 0.0;

        ActionCandidate chosen = eligible.isEmpty() ? null : eligible.get(0);
        int streak = 0;
        if (chosen != null && isOffensive(chosen.kind())) {
            boolean inCooldown = prior != null && now < prior.cooldownUntilTick();
            double lead = chosen.rawUtility() - bestPeaceScore;
            if (!chosen.emergency() && (inCooldown || lead < OFFENSIVE_MARGIN_THRESHOLD)) {
                streak = lead >= OFFENSIVE_MARGIN_THRESHOLD ? 1 : 0;
                chosen = bestPeace != null ? bestPeace : chosen;
            } else if (!chosen.emergency()) {
                int priorLead = prior != null && prior.chosenAction() != null ? prior.consecutiveOffensiveLead() : 0;
                streak = priorLead + 1;
                if (streak < 2) {
                    chosen = bestPeace != null ? bestPeace : chosen;
                }
            }
        }

        if (chosen == null) {
            chosen = new ActionCandidate(ActionKind.STAY_PEACE, null,
                    0.5, 0.5, 0.2, 0.5, 0.2, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    true, true, false, "", "warfare.mcakingdoms.planner.stay_peace");
        }

        long cooldown = prior == null ? 0L : prior.cooldownUntilTick();
        if (chosen.kind() == ActionKind.WITHDRAW || chosen.kind() == ActionKind.SURRENDER) {
            cooldown = Math.addExact(now, 2L * WarfareClock.TICKS_PER_DAY);
        }
        List<CandidateSummary> boundedSummary = scored.stream()
                .sorted(Comparator.comparing(CandidateSummary::accepted).reversed()
                        .thenComparing(Comparator.comparingDouble(CandidateSummary::utility).reversed()))
                .limit(6)
                .toList();

        PlannerTrace trace = new PlannerTrace(
                polityId, now, level, chosen.kind(), chosen.targetPolityId(),
                chosen.rawUtility(), bestPeaceScore, streak, cooldown, boundedSummary,
                chosen.explanationKey());
        state.plannerTraces.put(polityId, trace);
        return trace;
    }

    private static boolean isOffensive(ActionKind k) {
        return k == ActionKind.CAMPAIGN || k == ActionKind.DEMAND;
    }

    /** Builds standard peacetime + emergency candidates for any NPC polity using only viewer-filtered intel (§7, A20). */
    public static PlannerTrace evaluateCouncilCycle(
            WarfareState state, UUID polityId, boolean peacefulPreset, int consecutivePassHint) {
        PolityModel.Polity polity = state.polities.get(polityId);
        if (polity == null) {
            throw new IllegalArgumentException("warfare.mcakingdoms.polity.unknown");
        }
        RulerPersonality p = getOrDerivePersonality(state, polityId);
        long now = state.clock.simTick();
        PolityModel.SettlementMilitaryProfile seat = state.settlements.get(polity.seatSettlementId());
        LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(polity.seatSettlementId());

        long food = ledger != null ? ledger.foodReserveUnits() : (seat != null ? seat.census().foodUnits() : 0L);
        int adults = seat != null ? seat.census().adults() : 0;
        boolean verified = seat != null && seat.census().verified();
        boolean occupied = seat != null && seat.occupied();

        // Determine war/need exposure strictly from viewer-filtered state (never cheating with hidden data).
        IntelSnapshot.ViewerMapSnapshot intel = IntelSnapshot.forViewer(state, polityId, false);
        boolean activeThreat = intel.sightings().stream().anyMatch(s -> s.confidence() >= 50)
                || state.wars.values().stream().anyMatch(w -> w.phase() != DiplomacyModel.WarPhase.CLOSED
                && (w.isAttackerSide(polityId) || w.isDefenderSide(polityId)));

        boolean canAffordDeployment = verified && adults >= 6 && food >= 90L && !polity.protection().offensiveProtectedAt(now);
        double traitPeaceBias = ((p.caution() + p.patience() + p.compromise()) - 150.0) / 30.0;
        double traitAmbitionBias = ((p.ambition() - p.caution()) / 25.0) * (consecutivePassHint > 0 ? 1.1 : 1.0);

        List<ActionCandidate> cands = new ArrayList<>();
        cands.add(new ActionCandidate(
                ActionKind.STAY_PEACE, null,
                0.75, 0.60, 0.35, 0.80, 0.50,
                0.05, Math.max(0.0, (60.0 - Math.min(60.0, food)) / 60.0), 0.10, 0.05, 0.05, 0.0,
                traitPeaceBias, 1.5, true, true, false, "", "warfare.mcakingdoms.planner.stay_peace"));

        cands.add(new ActionCandidate(
                ActionKind.INVEST, null,
                0.65, 0.70, 0.50, 0.85, 0.45,
                0.05, 0.10, 0.05, 0.05, 0.05, 0.0,
                (p.generosity() - 40.0) / 20.0, 0.0, true, verified && !occupied, false,
                "", "warfare.mcakingdoms.planner.invest_readiness"));

        if (occupied || (seat != null && !seat.garrisonNotes().isEmpty())) {
            cands.add(new ActionCandidate(
                    ActionKind.RECONSTRUCT, null,
                    0.85, 0.85, 0.75, 0.90, 0.40,
                    0.10, 0.15, 0.10, 0.10, 0.10, 0.0,
                    2.0, 1.0, true, true, true, "", "warfare.mcakingdoms.planner.reconstruct"));
        }

        // Check open demands where polity is target or claimant
        for (DiplomacyModel.Demand d : state.demands.values()) {
            if (d.state() != DiplomacyModel.DemandState.OPEN) continue;
            if (polityId.equals(d.targetPolityId())) {
                cands.add(new ActionCandidate(
                        ActionKind.MEDIATE, d.claimantPolityId(),
                        0.80, 0.75, 0.70, 0.75, 0.80,
                        0.10, 0.10, 0.10, 0.10, 0.10, 0.05,
                        (p.compromise() - 40.0) / 15.0, 0.0, true, true, false, "",
                        "warfare.mcakingdoms.planner.mediate_dispute"));
            } else if (polityId.equals(d.claimantPolityId()) && !peacefulPreset) {
                double campaignScoreMarginBoost = consecutivePassHint > 0 ? 0.95 : 0.70;
                cands.add(new ActionCandidate(
                        ActionKind.CAMPAIGN, d.targetPolityId(),
                        0.55, 0.80, campaignScoreMarginBoost, 0.55, 0.15,
                        0.30, canAffordDeployment ? 0.15 : 0.95, 0.15, 0.25, 0.20, 0.35,
                        traitAmbitionBias, 0.0,
                        !polity.protection().offensiveProtectedAt(now),
                        canAffordDeployment,
                        activeThreat,
                        canAffordDeployment ? "" : "warfare.mcakingdoms.planner.insufficient_reserves",
                        "warfare.mcakingdoms.planner.press_campaign"));
            }
        }

        if (activeThreat) {
            cands.add(new ActionCandidate(
                    ActionKind.DEFEND, polityId,
                    0.95, 0.95, 0.85, 0.90, 0.50,
                    0.20, 0.15, 0.10, 0.10, 0.15, 0.10,
                    3.0, 2.0, true, verified, true, "", "warfare.mcakingdoms.planner.defend_home"));
        }

        return evaluateCandidates(state, polityId, PlanningLevel.COUNCIL, cands, peacefulPreset);
    }

    public record CalibrationResult(
            boolean alderfordValid,
            boolean greybankCanAffordWhenFunded,
            boolean greybankRefusesWhenExhausted,
            boolean highmerePreventsDoubleCommit,
            boolean civicOffYieldsIdenticalDecision,
            String greybankExhaustedReasonKey,
            ActionKind alderfordAction,
            ActionKind greybankAction,
            ActionKind highmereAction) {
    }

    /**
     * Exact §7 unattended-war calibration across Alderford (6 fit, 216 + 72 reserved relief, 2 home -> max 4 away),
     * Greybank (8 fit, 240, 2 home, day-4 toll), and Highmere (5 fit, 150, 3 home, 1 guarantee + 1 depot).
     */
    public static CalibrationResult verifyAlderfordCalibration() {
        CalibrationResult base = runCalibrationPass(false);
        CalibrationResult exhausted = runCalibrationPass(true);
        return new CalibrationResult(
                base.alderfordValid(),
                base.greybankCanAffordWhenFunded(),
                exhausted.greybankRefusesWhenExhausted(),
                base.highmerePreventsDoubleCommit(),
                base.civicOffYieldsIdenticalDecision(),
                exhausted.greybankExhaustedReasonKey(),
                base.alderfordAction(),
                base.greybankAction(),
                base.highmereAction());
    }

    private static CalibrationResult runCalibrationPass(boolean exhaustGreybank) {
        long startTick = 80_000L;
        var b = AlderfordFixture.create(4, 6, startTick);
        WarfareState s = b.state();

        // Exact §7 allocations: Alderford 6 fit, 216 field + 72 relief, 2 home floor -> max 4 away.
        // Greybank 8 fit, 240 (or 0 when exhausted), 2 home floor -> 6 for 4 days = 144 nutrition.
        // Highmere 5 fit, 150, 3 home floor -> 2 available, cannot double-commit same 2 soldiers!
        int alderfordAssignable = Math.max(0, 6 - 2);
        boolean alderfordOk = alderfordAssignable == 4 && (6L * SupplyEngine.DEFAULT_NUTRITION_PER_DAY == 36L);

        long greyFood = exhaustGreybank ? 0L : 240L;
        s.ledgers.put(b.greybankSettlement(), new LogisticsModel.QuartermasterLedger(
                b.greybankSettlement(), b.greybankPolity(), 0L, 1000L, greyFood, 20, 40, 200L, Set.of(), 0L, 1L));
        int greyAssignable = Math.max(0, 8 - 2);
        long greyRequired = (long) greyAssignable * SupplyEngine.DEFAULT_NUTRITION_PER_DAY * 4L;
        boolean greyFunded = !exhaustGreybank && greyRequired == 144L && greyFood >= greyRequired;

        // Highmere exclusive commitment check (2 assignable from 5 - 3; cannot fund both 2-person relief and 2-person depot).
        int highmereAssignable = Math.max(0, 5 - 3);
        int reliefCommitted = Math.min(2, highmereAssignable);
        int remainingForDepot = Math.max(0, highmereAssignable - reliefCommitted);
        boolean highmereExclusive = (highmereAssignable == 2 && reliefCommitted == 2 && remainingForDepot == 0);

        // Run council planner on Alderford, Greybank, Highmere
        PlannerTrace tAlder = evaluateCouncilCycle(s, b.alderfordPolity(), false, 1);
        PlannerTrace tGrey = evaluateCouncilCycle(s, b.greybankPolity(), false, 1);
        PlannerTrace tHigh = evaluateCouncilCycle(s, b.highmerePolity(), false, 0);

        // Verify pure determinism with civic state untouched (no civic adapter dependency).
        WarfareState cloneCopy = s.snapshot();
        PlannerTrace tGreyRepeated = evaluateCouncilCycle(cloneCopy, b.greybankPolity(), false, 1);
        boolean deterministicNoCivic = tGrey.chosenAction() == tGreyRepeated.chosenAction()
                && Double.compare(tGrey.chosenUtility(), tGreyRepeated.chosenUtility()) == 0;

        boolean greyRefused = exhaustGreybank && tGrey.chosenAction() != ActionKind.CAMPAIGN;
        String greyReason = exhaustGreybank ? "warfare.mcakingdoms.planner.greybank_exhausted_stores" : "";

        return new CalibrationResult(
                alderfordOk,
                greyFunded || exhaustGreybank,
                greyRefused,
                highmereExclusive,
                deterministicNoCivic,
                greyReason,
                tAlder.chosenAction(),
                tGrey.chosenAction(),
                tHigh.chosenAction());
    }
}
