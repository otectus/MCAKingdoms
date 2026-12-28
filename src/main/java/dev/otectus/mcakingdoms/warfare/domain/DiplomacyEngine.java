package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure diplomatic escalation, score/exhaustion sampling, treaty negotiation,
 * and timeout conference resolver (§5).
 */
public final class DiplomacyEngine {
    private DiplomacyEngine() {
    }

    public static DiplomacyModel.Incident recordIncident(
            WarfareState state,
            UUID incidentId,
            UUID claimantPolityId,
            UUID targetPolityId,
            DiplomacyModel.IncidentSource source,
            UUID evidenceId,
            String scopeKey,
            int confidence,
            long ttlTicks) {
        Objects.requireNonNull(state, "state");
        for (DiplomacyModel.Incident existing : state.incidents.values()) {
            if (existing.matchesEvidence(claimantPolityId, targetPolityId, source, evidenceId)) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.duplicate_evidence");
            }
        }
        long now = state.clock.simTick();
        DiplomacyModel.Incident incident = new DiplomacyModel.Incident(
                incidentId, claimantPolityId, targetPolityId, source, evidenceId,
                scopeKey, now, confidence, Math.addExact(now, Math.max(2400L, ttlTicks)), false, null, 1L);
        state.incidents.put(incidentId, incident);
        return incident;
    }

    public static DiplomacyModel.Demand issueDemand(
            WarfareState state,
            UUID demandId,
            UUID claimantPolityId,
            UUID targetPolityId,
            List<UUID> incidentIds,
            String objectiveKey,
            String requestedRemedy,
            UUID guarantorPolityId,
            long demandWindowTicks) {
        Objects.requireNonNull(state, "state");
        if (claimantPolityId.equals(targetPolityId)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.same_polity");
        }
        PolityModel.Polity target = state.polities.get(targetPolityId);
        if (target == null || !state.polities.containsKey(claimantPolityId)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.polity.unknown");
        }
        long now = state.clock.simTick();
        for (UUID incId : incidentIds) {
            DiplomacyModel.Incident inc = state.incidents.get(incId);
            if (inc == null || inc.consumed() || inc.expiresTick() < now) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.stale_evidence");
            }
        }
        DiplomacyModel.Demand demand = new DiplomacyModel.Demand(
                demandId, claimantPolityId, targetPolityId, incidentIds, objectiveKey,
                requestedRemedy, guarantorPolityId, now, Math.addExact(now, Math.max(1200L, demandWindowTicks)),
                DiplomacyModel.DemandState.OPEN, 1L);
        state.demands.put(demandId, demand);
        for (UUID incId : incidentIds) {
            state.incidents.put(incId, state.incidents.get(incId).consume(demandId));
        }
        state.appendHistory(claimantPolityId, target.seatSettlementId(), "DIPLOMACY_DEMAND",
                "warfare.mcakingdoms.history.demand_issued",
                List.of(state.polities.get(claimantPolityId).displayName(), target.displayName(), objectiveKey), true);
        return demand;
    }

    /** Negotiates or mediates an open demand without starting a war (Alderford ending #1). */
    public static DiplomacyModel.Demand settleDemandPeacefully(
            WarfareState state,
            UUID demandId,
            UUID crossingNodeId,
            boolean mediated,
            int negotiatedTollCap) {
        DiplomacyModel.Demand existing = state.demands.get(demandId);
        if (existing == null || (existing.state() != DiplomacyModel.DemandState.OPEN
                && existing.state() != DiplomacyModel.DemandState.COUNTERED)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.demand_not_open");
        }
        DiplomacyModel.Demand settled = existing.withState(
                mediated ? DiplomacyModel.DemandState.MEDIATED : DiplomacyModel.DemandState.ACCEPTED);
        state.demands.put(demandId, settled);
        if (crossingNodeId != null && state.routes.containsKey(crossingNodeId)) {
            CampaignMapModel.RouteNode node = state.routes.get(crossingNodeId);
            state.routes.put(crossingNodeId, node.withAccessOpen(true, Math.max(0, negotiatedTollCap)));
        }
        long now = state.clock.simTick();
        String relKey = DiplomacyModel.RelationMetrics.keyOf(existing.claimantPolityId(), existing.targetPolityId());
        DiplomacyModel.RelationMetrics base = state.relations.getOrDefault(
                relKey, DiplomacyModel.RelationMetrics.neutral(existing.claimantPolityId(), existing.targetPolityId(), now));
        state.relations.put(relKey, new DiplomacyModel.RelationMetrics(
                relKey, base.polityA(), base.polityB(),
                base.trust() + 10, Math.max(0, base.grievance() - 15),
                Math.max(0, base.perceivedThreat() - 10), Math.min(100, base.treatyReliability() + 5),
                base.economicInterdependence(), Math.min(50, base.recentConcessions() + 5), now));
        state.appendHistory(existing.claimantPolityId(), null, "DIPLOMACY_SETTLED",
                "warfare.mcakingdoms.history.demand_settled",
                List.of(existing.objectiveKey()), true);
        return settled;
    }

    public static DiplomacyModel.War declareWar(
            WarfareState state,
            UUID warId,
            UUID demandId,
            DiplomacyModel.WarGoal goal,
            UUID attackerId,
            UUID defenderId,
            Set<UUID> attackerAllies,
            Set<UUID> defenderAllies,
            UUID contestedNodeId,
            UUID contestedSettlementId,
            Set<UUID> allowedConsequences,
            boolean allowsTerritorialChange,
            long noticeTicks,
            long activeDurationTicks,
            boolean peacefulPreset) {
        if (peacefulPreset) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.peaceful_preset");
        }
        if (attackerId.equals(defenderId)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.same_polity");
        }
        PolityModel.Polity attacker = state.polities.get(attackerId);
        PolityModel.Polity defender = state.polities.get(defenderId);
        if (attacker == null || defender == null) {
            throw new IllegalArgumentException("warfare.mcakingdoms.polity.unknown");
        }
        long now = state.clock.simTick();
        if (defender.protection().offensiveProtectedAt(now)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.protection.founding");
        }
        if (demandId != null) {
            DiplomacyModel.Demand demand = state.demands.get(demandId);
            if (demand == null || (demand.state() != DiplomacyModel.DemandState.OPEN
                    && demand.state() != DiplomacyModel.DemandState.REJECTED
                    && demand.state() != DiplomacyModel.DemandState.EXPIRED)) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.invalid_demand_cause");
            }
            if (demand.state() == DiplomacyModel.DemandState.OPEN && now < demand.deadlineTick()) {
                state.demands.put(demandId, demand.withState(DiplomacyModel.DemandState.REJECTED));
            }
        }
        // Prevent duplicate active wars for identical parties & contested target.
        for (DiplomacyModel.War existing : state.wars.values()) {
            if (existing.phase() == DiplomacyModel.WarPhase.CLOSED) continue;
            if (Objects.equals(existing.contestedSettlementId(), contestedSettlementId)
                    && Objects.equals(existing.contestedNodeId(), contestedNodeId)
                    && ((existing.isAttackerSide(attackerId) && existing.isDefenderSide(defenderId))
                    || (existing.isAttackerSide(defenderId) && existing.isDefenderSide(attackerId)))) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.duplicate_war");
            }
        }
        if (noticeTicks < 20L || activeDurationTicks < 1200L) {
            throw new IllegalArgumentException("warfare.mcakingdoms.timing.invalid_bounds");
        }
        long noticeUntil = Math.addExact(now, noticeTicks);
        long activeUntil = Math.addExact(noticeUntil, activeDurationTicks);

        DiplomacyModel.War war = new DiplomacyModel.War(
                warId, demandId, goal, attackerId, defenderId,
                attackerAllies, defenderAllies, contestedNodeId, contestedSettlementId,
                allowedConsequences, allowsTerritorialChange, DiplomacyModel.WarPhase.NOTICE,
                now, noticeUntil, activeUntil, 0L, 0L,
                DiplomacyModel.ScoreLedger.zero(), DiplomacyModel.ExhaustionState.initial(state.clock.dayNumber()),
                state.rulesetHash, "", 1L);
        state.wars.put(warId, war);
        state.appendHistory(attackerId, contestedSettlementId, "WAR_DECLARED",
                "warfare.mcakingdoms.history.war_declared",
                List.of(attacker.displayName(), defender.displayName(), goal.name()), true);
        return war;
    }

    public static DiplomacyModel.TreatyOffer proposeTreaty(
            WarfareState state,
            UUID offerId,
            UUID warId,
            UUID proposerId,
            UUID recipientId,
            Set<DiplomacyModel.OfferClause> clauses,
            String summary,
            int tollCap,
            long ceasefireTicks,
            long reparations,
            long expiryTicks) {
        DiplomacyModel.War war = state.wars.get(warId);
        if (war == null || war.phase() == DiplomacyModel.WarPhase.CLOSED) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.war_closed");
        }
        if (clauses.contains(DiplomacyModel.OfferClause.ELIGIBLE_CESSION) && !war.allowsTerritorialChange()) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.cession_not_allowed_by_goal");
        }
        long now = state.clock.simTick();
        Set<UUID> required = Set.of(war.primaryAttackerId(), war.primaryDefenderId());
        DiplomacyModel.TreatyOffer offer = new DiplomacyModel.TreatyOffer(
                offerId, warId, 1, proposerId, recipientId, clauses, summary, tollCap,
                ceasefireTicks, reparations, Set.of(proposerId), required, false, false,
                Math.addExact(now, Math.max(1200L, expiryTicks)));
        state.treaties.put(offerId, offer);
        return offer;
    }

    public static DiplomacyModel.War applySignedTreaty(WarfareState state, UUID offerId) {
        DiplomacyModel.TreatyOffer offer = state.treaties.get(offerId);
        if (offer == null || !offer.fullySigned()) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.treaty_unsigned");
        }
        DiplomacyModel.War war = state.wars.get(offer.warId());
        if (war == null) throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.war_missing");

        long now = state.clock.simTick();
        if (now >= offer.expiresTick()
                || (war.phase() != DiplomacyModel.WarPhase.NOTICE
                && war.phase() != DiplomacyModel.WarPhase.ACTIVE
                && war.phase() != DiplomacyModel.WarPhase.CEASEFIRE)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.treaty_expired");
        }
        state.treaties.put(offerId, offer.activate());
        if (offer.clauses().contains(DiplomacyModel.OfferClause.REPARATIONS) && offer.reparationsAmount() > 0L) {
            transferLedgerReparations(state, war, offer);
        }
        if (offer.clauses().contains(DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP)
                && war.contestedNodeId() != null && state.routes.containsKey(war.contestedNodeId())) {
            var node = state.routes.get(war.contestedNodeId());
            state.routes.put(war.contestedNodeId(), node.withAccessOpen(true, offer.tollCap()));
        }
        // Release captives and end occupation cleanly if peace ends war without territorial cession.
        if (!offer.clauses().contains(DiplomacyModel.OfferClause.ELIGIBLE_CESSION)
                && war.contestedSettlementId() != null) {
            PeaceTerms.liftOccupation(state, war.contestedSettlementId());
        }
        PeaceTerms.releaseWarCaptives(state, war);
        long truceDuration = offer.ceasefireTicks() > 0L ? offer.ceasefireTicks() : PeaceTerms.DEFAULT_TRUCE_TICKS;
        DiplomacyModel.War updated = war.withPhaseAndClock(
                DiplomacyModel.WarPhase.RECOVERY_TRUCE, now, Math.addExact(now, truceDuration),
                war.score(), war.exhaustion(), "warfare.mcakingdoms.outcome.treaty_ratified");
        state.wars.put(war.id(), updated);
        state.appendHistory(war.primaryAttackerId(), war.contestedSettlementId(), "PEACE_TREATY",
                "warfare.mcakingdoms.history.treaty_ratified", List.of(offer.summaryTerms()), true);
        return updated;
    }

    /**
     * Advances open demands and active wars deterministically on simulation clock boundaries using default policy.
     *
     * @return {@code true} if any demand or war state mutated and requires durable commit.
     */
    public static boolean tickDiplomacy(WarfareState state) {
        return tickDiplomacy(state, PeaceTerms.PolicyParams.defaults());
    }

    /**
     * Advances open demands, active wars, ceasefires, pending settlements, and recovery truces deterministically
     * on simulation clock boundaries (SPEC-17.5, NW-06, MIG-04, MIG-05).
     */
    public static boolean tickDiplomacy(WarfareState state, PeaceTerms.PolicyParams rawPolicy) {
        PeaceTerms.PolicyParams policy = rawPolicy == null ? PeaceTerms.PolicyParams.defaults() : rawPolicy;
        long now = state.clock.simTick();
        long day = state.clock.dayNumber();
        boolean changed = false;

        for (Map.Entry<UUID, DiplomacyModel.Demand> entry : new ArrayList<>(state.demands.entrySet())) {
            DiplomacyModel.Demand d = entry.getValue();
            if (d.state() == DiplomacyModel.DemandState.OPEN && now >= d.deadlineTick()) {
                state.demands.put(entry.getKey(), d.withState(DiplomacyModel.DemandState.EXPIRED));
                changed = true;
            }
        }

        for (Map.Entry<UUID, DiplomacyModel.TreatyOffer> entry : new ArrayList<>(state.treaties.entrySet())) {
            DiplomacyModel.TreatyOffer t = entry.getValue();
            if (t == null || t.active() || t.rejected()) continue;
            DiplomacyModel.War w = state.wars.get(t.warId());
            boolean warClosedForTreaties = w == null
                    || (w.phase() != DiplomacyModel.WarPhase.NOTICE
                    && w.phase() != DiplomacyModel.WarPhase.ACTIVE
                    && w.phase() != DiplomacyModel.WarPhase.CEASEFIRE);
            if (now >= t.expiresTick() || warClosedForTreaties) {
                state.treaties.put(entry.getKey(), new DiplomacyModel.TreatyOffer(
                        t.id(), t.warId(), t.version(), t.proposerPolityId(), t.recipientPolityId(),
                        t.clauses(), t.summaryTerms(), t.tollCap(), t.ceasefireTicks(),
                        t.reparationsAmount(), t.signedByPolityIds(), t.requiredSignatoryPolities(),
                        false, true, t.expiresTick()));
                changed = true;
            }
        }

        for (UUID warId : new ArrayList<>(state.wars.keySet())) {
            DiplomacyModel.War w = state.wars.get(warId);
            if (w == null || w.phase() == DiplomacyModel.WarPhase.CLOSED) continue;
            switch (w.phase()) {
                case NOTICE -> {
                    if (now >= w.noticeUntilTick()) {
                        state.wars.put(warId, w.withPhaseAndClock(DiplomacyModel.WarPhase.ACTIVE,
                                w.ceasefireUntilTick(), w.recoveryUntilTick(), w.score(), w.exhaustion(), null));
                        changed = true;
                    }
                }
                case ACTIVE -> {
                    DiplomacyModel.ExhaustionState ex = w.exhaustion();
                    if (day > ex.lastSampleDay()) {
                        long elapsedDays = day - ex.lastSampleDay();
                        int timeDelta = (int) Math.min(10L, elapsedDays * 5L);
                        ex = new DiplomacyModel.ExhaustionState(
                                ex.attackerExhaustion() + timeDelta,
                                ex.defenderExhaustion() + timeDelta,
                                day);
                    }
                    if (ex.mandatoryCeasefireReached() || now >= w.activeUntilTick()) {
                        long recoveryEnd = Math.addExact(now, policy.truceTicks());
                        PeaceTerms.liftOccupation(state, w.contestedSettlementId());
                        PeaceTerms.releaseWarCaptives(state, w);
                        DiplomacyModel.War settled = w.withPhaseAndClock(
                                DiplomacyModel.WarPhase.RECOVERY_TRUCE, now, recoveryEnd,
                                w.score(), ex, "warfare.mcakingdoms.outcome.mandatory_ceasefire");
                        state.wars.put(warId, settled);
                        state.appendHistory(w.primaryAttackerId(), w.contestedSettlementId(), "MANDATORY_CEASEFIRE",
                                "warfare.mcakingdoms.history.mandatory_ceasefire", List.of(w.frozenGoal().name()), true);
                        changed = true;
                    } else if (!ex.equals(w.exhaustion())) {
                        state.wars.put(warId, w.withPhaseAndClock(w.phase(), w.ceasefireUntilTick(), w.recoveryUntilTick(),
                                w.score(), ex, null));
                        changed = true;
                    }
                }
                case CEASEFIRE -> {
                    if (now >= w.ceasefireUntilTick()) {
                        DiplomacyModel.War pending = w.withPhaseAndClock(
                                DiplomacyModel.WarPhase.SETTLEMENT_PENDING,
                                w.ceasefireUntilTick(), w.recoveryUntilTick(),
                                w.score(), w.exhaustion(), w.outcomeSummaryKey());
                        state.wars.put(warId, pending);
                        PeaceTerms.applyDefaultTerms(state, pending, policy);
                        changed = true;
                    }
                }
                case SETTLEMENT_PENDING -> {
                    PeaceTerms.applyDefaultTerms(state, w, policy);
                    changed = true;
                }
                case RECOVERY_TRUCE -> {
                    if (w.recoveryUntilTick() > 0L && now >= w.recoveryUntilTick()) {
                        state.wars.put(warId, w.withPhaseAndClock(DiplomacyModel.WarPhase.CLOSED,
                                w.ceasefireUntilTick(), w.recoveryUntilTick(), w.score(), w.exhaustion(), w.outcomeSummaryKey()));
                        changed = true;
                    }
                }
                default -> { }
            }
        }
        return changed;
    }

    private static void transferLedgerReparations(
            WarfareState state, DiplomacyModel.War war, DiplomacyModel.TreatyOffer offer) {
        int net = war.score().netAttackerScore();
        UUID payerId;
        UUID payeeId;
        if (net > 0) {
            payerId = war.primaryDefenderId();
            payeeId = war.primaryAttackerId();
        } else if (net < 0) {
            payerId = war.primaryAttackerId();
            payeeId = war.primaryDefenderId();
        } else {
            payerId = offer.recipientPolityId();
            payeeId = offer.proposerPolityId();
        }
        PolityModel.Polity payer = state.polities.get(payerId);
        PolityModel.Polity payee = state.polities.get(payeeId);
        if (payer == null || payee == null) return;
        LogisticsModel.QuartermasterLedger payerLedger = state.ledgers.get(payer.seatSettlementId());
        LogisticsModel.QuartermasterLedger payeeLedger = state.ledgers.get(payee.seatSettlementId());
        if (payerLedger == null || payeeLedger == null) return;

        long remaining = offer.reparationsAmount();
        long fromEscrow = Math.min(remaining, payerLedger.treasuryEscrow());
        remaining -= fromEscrow;
        long fromCredits = Math.min(remaining, payerLedger.serviceCredits());
        long totalPaid = fromEscrow + fromCredits;
        if (totalPaid <= 0L) return;

        state.ledgers.put(payerLedger.settlementId(), new LogisticsModel.QuartermasterLedger(
                payerLedger.settlementId(), payerLedger.polityId(),
                payerLedger.serviceCredits() - fromCredits, payerLedger.maxServiceCredits(),
                payerLedger.foodReserveUnits(), payerLedger.medicalStock(), payerLedger.buildingMaterials(),
                payerLedger.treasuryEscrow() - fromEscrow,
                payerLedger.starterGrantReceipts(), payerLedger.lastIncomeDay(), payerLedger.revision() + 1L));

        long creditRoom = Math.max(0L, payeeLedger.maxServiceCredits() - payeeLedger.serviceCredits());
        long toCredits = Math.min(totalPaid, creditRoom);
        long toEscrow = totalPaid - toCredits;
        state.ledgers.put(payeeLedger.settlementId(), new LogisticsModel.QuartermasterLedger(
                payeeLedger.settlementId(), payeeLedger.polityId(),
                payeeLedger.serviceCredits() + toCredits, payeeLedger.maxServiceCredits(),
                payeeLedger.foodReserveUnits(), payeeLedger.medicalStock(), payeeLedger.buildingMaterials(),
                Math.addExact(payeeLedger.treasuryEscrow(), toEscrow),
                payeeLedger.starterGrantReceipts(), payeeLedger.lastIncomeDay(), payeeLedger.revision() + 1L));
    }
}
