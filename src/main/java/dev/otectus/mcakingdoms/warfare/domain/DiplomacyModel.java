package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain types for diplomatic relations, dated evidence incidents, demands,
 * frozen war aims, score ledgers, exhaustion tracking, and versioned treaties (§5).
 */
public final class DiplomacyModel {
    private DiplomacyModel() {
    }

    public enum IncidentSource {
        DENIED_ROUTE_RIGHTS,
        BROKEN_GUARANTEE,
        UNPAID_OBLIGATION,
        OCCUPIED_DISTRICT,
        COMPETING_CHARTER,
        ESCORT_ATTACKED,
        BOUNDARY_INCURSION
    }

    public enum DemandState {
        OPEN,
        COUNTERED,
        ACCEPTED,
        REJECTED,
        MEDIATED,
        EXPIRED
    }

    public enum WarPhase {
        NOTICE,
        ACTIVE,
        CEASEFIRE,
        SETTLEMENT_PENDING,
        RECOVERY_TRUCE,
        CLOSED
    }

    public enum WarGoal {
        DEFENSE_WITHDRAWAL,
        CROSSING_ACCESS,
        LIMITED_RAID_RESTITUTION,
        LIBERATION,
        AUTONOMY_INDEPENDENCE,
        PROTECTION_VASSALAGE,
        TERRITORIAL_CLAIM,
        SUCCESSION_CONFLICT
    }

    public enum OfferClause {
        WHITE_PEACE,
        TIMED_CEASEFIRE,
        REOPEN_CROSSING_TOLL_CAP,
        SAFE_RETURN,
        PRISONER_EXCHANGE,
        REPARATIONS,
        DEMILITARIZED_DISTRICT,
        CHARTER_REVISION,
        RECOGNITION,
        ELIGIBLE_CESSION
    }

    public record RelationMetrics(
            String pairKey,
            UUID polityA,
            UUID polityB,
            int trust,
            int grievance,
            int perceivedThreat,
            int treatyReliability,
            int economicInterdependence,
            int recentConcessions,
            long updatedTick) {
        public RelationMetrics {
            pairKey = WarfareIds.requireNonBlankBounded(pairKey, 96, "pairKey");
            Objects.requireNonNull(polityA, "polityA");
            Objects.requireNonNull(polityB, "polityB");
            if (polityA.equals(polityB)) throw new IllegalArgumentException("Polity pair must be distinct");
            trust = clampMetric(trust);
            grievance = Math.max(0, Math.min(100, grievance));
            perceivedThreat = Math.max(0, Math.min(100, perceivedThreat));
            treatyReliability = Math.max(0, Math.min(100, treatyReliability));
            economicInterdependence = Math.max(0, Math.min(100, economicInterdependence));
            recentConcessions = Math.max(-50, Math.min(50, recentConcessions));
            if (updatedTick < 0) throw new IllegalArgumentException("Negative tick");
        }

        public static String keyOf(UUID a, UUID b) {
            return a.compareTo(b) <= 0 ? a + "|" + b : b + "|" + a;
        }

        public static RelationMetrics neutral(UUID a, UUID b, long tick) {
            UUID first = a.compareTo(b) <= 0 ? a : b;
            UUID second = a.compareTo(b) <= 0 ? b : a;
            return new RelationMetrics(keyOf(first, second), first, second, 10, 0, 0, 75, 25, 0, tick);
        }

        private static int clampMetric(int v) {
            return Math.max(-100, Math.min(100, v));
        }
    }

    public record Incident(
            UUID id,
            UUID claimantPolityId,
            UUID targetPolityId,
            IncidentSource source,
            UUID evidenceId,
            String scopeKey,
            long discoveredTick,
            int confidence,
            long expiresTick,
            boolean consumed,
            UUID consumedByDemandId,
            long revision) {
        public Incident {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(claimantPolityId, "claimantPolityId");
            Objects.requireNonNull(targetPolityId, "targetPolityId");
            if (claimantPolityId.equals(targetPolityId)) throw new IllegalArgumentException("Incident requires two polities");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(evidenceId, "evidenceId");
            scopeKey = WarfareIds.requireNonBlankBounded(scopeKey, 128, "scopeKey");
            if (discoveredTick < 0 || expiresTick < discoveredTick || confidence < 0 || confidence > 100 || revision < 0) {
                throw new IllegalArgumentException("Invalid incident values");
            }
        }

        public boolean matchesEvidence(UUID claimant, UUID target, IncidentSource src, UUID evidence) {
            return claimantPolityId.equals(claimant) && targetPolityId.equals(target)
                    && source == src && evidenceId.equals(evidence);
        }

        public Incident consume(UUID demandId) {
            return new Incident(id, claimantPolityId, targetPolityId, source, evidenceId, scopeKey,
                    discoveredTick, confidence, expiresTick, true, Objects.requireNonNull(demandId), revision + 1L);
        }
    }

    public record Demand(
            UUID id,
            UUID claimantPolityId,
            UUID targetPolityId,
            List<UUID> incidentIds,
            String objectiveKey,
            String requestedRemedy,
            UUID guarantorPolityId,
            long issuedTick,
            long deadlineTick,
            DemandState state,
            long revision) {
        public Demand {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(claimantPolityId, "claimantPolityId");
            Objects.requireNonNull(targetPolityId, "targetPolityId");
            if (claimantPolityId.equals(targetPolityId)) throw new IllegalArgumentException("Self-demand forbidden");
            incidentIds = List.copyOf(Objects.requireNonNull(incidentIds));
            if (incidentIds.isEmpty()) throw new IllegalArgumentException("Demand requires evidence incidents");
            objectiveKey = WarfareIds.requireToken(objectiveKey, "objectiveKey");
            requestedRemedy = WarfareIds.requireToken(requestedRemedy, "requestedRemedy");
            if (issuedTick < 0 || deadlineTick <= issuedTick || revision < 0) throw new IllegalArgumentException("Invalid demand window");
            Objects.requireNonNull(state, "state");
        }

        public Demand withState(DemandState nextState) {
            return new Demand(id, claimantPolityId, targetPolityId, incidentIds, objectiveKey,
                    requestedRemedy, guarantorPolityId, issuedTick, deadlineTick, nextState, revision + 1L);
        }
    }

    /**
     * Exact §5 war score ledger:
     * net advantage = clamp(-100, 100, primary + secondary + relief + engagements - breaches)
     * capped at +/-50 primary, +/-20 secondary, +/-15 relief, +/-15 field engagements.
     */
    public record ScoreLedger(
            int attackerPrimary,
            int attackerSecondary,
            int attackerRelief,
            int attackerEngagements,
            int attackerBreaches,
            int defenderPrimary,
            int defenderSecondary,
            int defenderRelief,
            int defenderEngagements,
            int defenderBreaches,
            Set<String> claimedObjectiveReceipts) {
        public ScoreLedger {
            claimedObjectiveReceipts = Set.copyOf(claimedObjectiveReceipts == null ? Set.of() : claimedObjectiveReceipts);
        }

        public static ScoreLedger zero() {
            return new ScoreLedger(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, Set.of());
        }

        public int netPrimary() {
            return clamp(attackerPrimary - defenderPrimary, 50);
        }

        public int netSecondary() {
            return clamp(attackerSecondary - defenderSecondary, 20);
        }

        public int netRelief() {
            return clamp(attackerRelief - defenderRelief, 15);
        }

        public int netEngagements() {
            return clamp(attackerEngagements - defenderEngagements, 15);
        }

        public int netAttackerScore() {
            int raw = netPrimary() + netSecondary() + netRelief() + netEngagements()
                    - Math.max(0, attackerBreaches) + Math.max(0, defenderBreaches);
            return Math.max(-100, Math.min(100, raw));
        }

        public ScoreLedger recordReceipt(boolean attackerSide, String bucket, String receiptKey, int points) {
            if (points <= 0 || claimedObjectiveReceipts.contains(receiptKey)) return this;
            Set<String> nextReceipts = new LinkedHashSet<>(claimedObjectiveReceipts);
            nextReceipts.add(receiptKey);
            int ap = attackerPrimary, as = attackerSecondary, ar = attackerRelief, ae = attackerEngagements, ab = attackerBreaches;
            int dp = defenderPrimary, ds = defenderSecondary, dr = defenderRelief, de = defenderEngagements, db = defenderBreaches;
            switch (bucket) {
                case "primary" -> { if (attackerSide) ap += points; else dp += points; }
                case "secondary" -> { if (attackerSide) as += points; else ds += points; }
                case "relief" -> { if (attackerSide) ar += points; else dr += points; }
                case "engagement" -> { if (attackerSide) ae += points; else de += points; }
                case "breach" -> { if (attackerSide) ab += points; else db += points; }
                default -> throw new IllegalArgumentException("Unknown score bucket: " + bucket);
            }
            return new ScoreLedger(ap, as, ar, ae, ab, dp, ds, dr, de, db, nextReceipts);
        }

        public ScoreLedger adjustReversible(boolean attackerSide, String bucket, int delta) {
            int ap = attackerPrimary, as = attackerSecondary, ar = attackerRelief, ae = attackerEngagements;
            int dp = defenderPrimary, ds = defenderSecondary, dr = defenderRelief, de = defenderEngagements;
            switch (bucket) {
                case "primary" -> { if (attackerSide) ap = Math.max(0, ap + delta); else dp = Math.max(0, dp + delta); }
                case "secondary" -> { if (attackerSide) as = Math.max(0, as + delta); else ds = Math.max(0, ds + delta); }
                case "relief" -> { if (attackerSide) ar = Math.max(0, ar + delta); else dr = Math.max(0, dr + delta); }
                case "engagement" -> { if (attackerSide) ae = Math.max(0, ae + delta); else de = Math.max(0, de + delta); }
                default -> throw new IllegalArgumentException("Unknown score bucket: " + bucket);
            }
            return new ScoreLedger(ap, as, ar, ae, attackerBreaches, dp, ds, dr, de, defenderBreaches, claimedObjectiveReceipts);
        }

        private static int clamp(int value, int limit) {
            return Math.max(-limit, Math.min(limit, value));
        }
    }

    public record ExhaustionState(
            int attackerExhaustion,
            int defenderExhaustion,
            long lastSampleDay) {
        public static final int TALKS_THRESHOLD = 60;
        public static final int WITHDRAWAL_PREFERENCE_THRESHOLD = 80;
        public static final int MANDATORY_CEASEFIRE_THRESHOLD = 100;

        public ExhaustionState {
            attackerExhaustion = Math.max(0, Math.min(100, attackerExhaustion));
            defenderExhaustion = Math.max(0, Math.min(100, defenderExhaustion));
            if (lastSampleDay < 0) throw new IllegalArgumentException("Negative sample day");
        }

        public static ExhaustionState initial(long simDay) {
            return new ExhaustionState(0, 0, Math.max(0L, simDay));
        }

        public boolean mandatoryCeasefireReached() {
            return attackerExhaustion >= MANDATORY_CEASEFIRE_THRESHOLD
                    || defenderExhaustion >= MANDATORY_CEASEFIRE_THRESHOLD;
        }
    }

    public record TreatyOffer(
            UUID id,
            UUID warId,
            int version,
            UUID proposerPolityId,
            UUID recipientPolityId,
            Set<OfferClause> clauses,
            String summaryTerms,
            int tollCap,
            long ceasefireTicks,
            long reparationsAmount,
            Set<UUID> signedByPolityIds,
            Set<UUID> requiredSignatoryPolities,
            boolean active,
            boolean rejected,
            long expiresTick) {
        public TreatyOffer {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(warId, "warId");
            if (version < 1 || tollCap < 0 || ceasefireTicks < 0 || reparationsAmount < 0 || expiresTick < 0) {
                throw new IllegalArgumentException("Invalid treaty offer numbers");
            }
            Objects.requireNonNull(proposerPolityId, "proposerPolityId");
            Objects.requireNonNull(recipientPolityId, "recipientPolityId");
            clauses = Set.copyOf(Objects.requireNonNull(clauses));
            summaryTerms = WarfareIds.requireNonBlankBounded(summaryTerms, 256, "summaryTerms");
            signedByPolityIds = Set.copyOf(signedByPolityIds == null ? Set.of() : signedByPolityIds);
            requiredSignatoryPolities = Set.copyOf(requiredSignatoryPolities == null ? Set.of() : requiredSignatoryPolities);
        }

        public TreatyOffer sign(UUID polityId) {
            if (!requiredSignatoryPolities.contains(polityId)) {
                throw new IllegalArgumentException("Polity is not a required signatory: " + polityId);
            }
            Set<UUID> nextSigned = new LinkedHashSet<>(signedByPolityIds);
            nextSigned.add(polityId);
            return new TreatyOffer(id, warId, version, proposerPolityId, recipientPolityId, clauses, summaryTerms,
                    tollCap, ceasefireTicks, reparationsAmount, nextSigned, requiredSignatoryPolities,
                    active, false, expiresTick);
        }

        /** Every material edit bumps version and invalidates prior signatures (§5). */
        public TreatyOffer editTerms(Set<OfferClause> nextClauses, String nextSummary, int nextTollCap, long nextCeasefireTicks, long nextReparations, long nextExpiresTick) {
            return new TreatyOffer(id, warId, version + 1, proposerPolityId, recipientPolityId, nextClauses,
                    nextSummary, nextTollCap, nextCeasefireTicks, nextReparations, Set.of(), requiredSignatoryPolities,
                    false, false, nextExpiresTick);
        }

        public boolean fullySigned() {
            return !rejected && !requiredSignatoryPolities.isEmpty() && signedByPolityIds.containsAll(requiredSignatoryPolities);
        }

        public TreatyOffer activate() {
            if (!fullySigned()) throw new IllegalStateException("Cannot activate unsigned treaty");
            return new TreatyOffer(id, warId, version, proposerPolityId, recipientPolityId, clauses, summaryTerms,
                    tollCap, ceasefireTicks, reparationsAmount, signedByPolityIds, requiredSignatoryPolities,
                    true, false, expiresTick);
        }
    }

    public record War(
            UUID id,
            UUID demandId,
            WarGoal frozenGoal,
            UUID primaryAttackerId,
            UUID primaryDefenderId,
            Set<UUID> attackerAllies,
            Set<UUID> defenderAllies,
            UUID contestedNodeId,
            UUID contestedSettlementId,
            Set<UUID> allowedConsequenceSettlements,
            boolean allowsTerritorialChange,
            WarPhase phase,
            long declaredTick,
            long noticeUntilTick,
            long activeUntilTick,
            long ceasefireUntilTick,
            long recoveryUntilTick,
            ScoreLedger score,
            ExhaustionState exhaustion,
            String rulesetHash,
            String outcomeSummaryKey,
            long revision) {
        public War {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(frozenGoal, "frozenGoal");
            Objects.requireNonNull(primaryAttackerId, "primaryAttackerId");
            Objects.requireNonNull(primaryDefenderId, "primaryDefenderId");
            if (primaryAttackerId.equals(primaryDefenderId)) {
                throw new IllegalArgumentException("Attacker and defender must be distinct polities");
            }
            attackerAllies = Set.copyOf(attackerAllies == null ? Set.of() : attackerAllies);
            defenderAllies = Set.copyOf(defenderAllies == null ? Set.of() : defenderAllies);
            if (!Collections.disjoint(attackerAllies, defenderAllies)
                    || attackerAllies.contains(primaryDefenderId)
                    || defenderAllies.contains(primaryAttackerId)) {
                throw new IllegalArgumentException("A party cannot oppose itself through an alliance");
            }
            allowedConsequenceSettlements = Set.copyOf(allowedConsequenceSettlements == null ? Set.of() : allowedConsequenceSettlements);
            Objects.requireNonNull(phase, "phase");
            if (declaredTick < 0 || noticeUntilTick < declaredTick || activeUntilTick <= noticeUntilTick
                    || ceasefireUntilTick < 0 || recoveryUntilTick < 0 || revision < 0) {
                throw new IllegalArgumentException("Invalid war timeline bounds");
            }
            Objects.requireNonNull(score, "score");
            Objects.requireNonNull(exhaustion, "exhaustion");
            rulesetHash = WarfareIds.requireToken(rulesetHash, "rulesetHash");
            outcomeSummaryKey = WarfareIds.boundedOrEmpty(outcomeSummaryKey, 128, "outcomeSummaryKey");
        }

        public boolean isAttackerSide(UUID polityId) {
            return primaryAttackerId.equals(polityId) || attackerAllies.contains(polityId);
        }

        public boolean isDefenderSide(UUID polityId) {
            return primaryDefenderId.equals(polityId) || defenderAllies.contains(polityId);
        }

        public War withPhaseAndClock(WarPhase nextPhase, long nextCeasefireUntil, long nextRecoveryUntil,
                                      ScoreLedger nextScore, ExhaustionState nextExhaustion, String outcomeKey) {
            return new War(id, demandId, frozenGoal, primaryAttackerId, primaryDefenderId, attackerAllies,
                    defenderAllies, contestedNodeId, contestedSettlementId, allowedConsequenceSettlements,
                    allowsTerritorialChange, nextPhase, declaredTick, noticeUntilTick, activeUntilTick,
                    nextCeasefireUntil, nextRecoveryUntil, nextScore, nextExhaustion, rulesetHash,
                    outcomeKey == null ? outcomeSummaryKey : outcomeKey, revision + 1L);
        }
    }
}
