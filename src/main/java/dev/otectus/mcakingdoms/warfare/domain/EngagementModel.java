package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain representation for a unified strategic/live engagement (§8).
 * One engagement record with strict representation states, epoch fencing, and finite reserves.
 */
public final class EngagementModel {
    private EngagementModel() {
    }

    public record EngagementSide(
            UUID polityId,
            Set<UUID> companyIds,
            Set<UUID> rosterSoldierIds,
            Set<UUID> activeSoldierIds,
            Set<UUID> reserveSoldierIds,
            int reinforcementBudgetRemaining,
            double siteFactor) {
        public EngagementSide {
            Objects.requireNonNull(polityId, "polityId");
            companyIds = Set.copyOf(Objects.requireNonNull(companyIds));
            rosterSoldierIds = Set.copyOf(Objects.requireNonNull(rosterSoldierIds));
            activeSoldierIds = Set.copyOf(activeSoldierIds == null ? Set.of() : activeSoldierIds);
            reserveSoldierIds = Set.copyOf(reserveSoldierIds == null ? Set.of() : reserveSoldierIds);
            if (reinforcementBudgetRemaining < 0 || siteFactor < 0.8 || siteFactor > 1.2) {
                throw new IllegalArgumentException("Invalid side budget/siteFactor");
            }
        }

        public EngagementSide withActiveAndReserve(Set<UUID> nextActive, Set<UUID> nextReserve, int nextBudget) {
            return new EngagementSide(polityId, companyIds, rosterSoldierIds, nextActive, nextReserve, nextBudget, siteFactor);
        }
    }

    public record TraceEntry(
            long step,
            long simTick,
            long randomCursor,
            double powerAttacker,
            double powerDefender,
            int fitAttacker,
            int fitDefender,
            int woundsAttacker,
            int woundsDefender,
            int withdrawalsAttacker,
            int withdrawalsDefender,
            int objectiveDelta,
            String note) {
        public TraceEntry {
            if (step < 0 || simTick < 0 || randomCursor < 0) throw new IllegalArgumentException("Negative trace step/tick");
            note = WarfareIds.boundedOrEmpty(note, 128, "note");
        }
    }

    public record Engagement(
            UUID id,
            UUID warId,
            UUID nodeId,
            String dimensionId,
            int centerX,
            int centerY,
            int centerZ,
            DiplomacyModel.WarGoal goal,
            ForceModel.RepresentationState representation,
            long representationEpoch,
            long seed,
            long randomCursor,
            long step,
            long nextStepTick,
            int objectiveProgress,
            int objectiveTarget,
            EngagementSide attackers,
            EngagementSide defenders,
            boolean frozenActiveEffects,
            Set<UUID> admittedByPlayerIds,
            boolean concluded,
            UUID winnerPolityId,
            List<TraceEntry> trace,
            long revision) {
        public Engagement {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(warId, "warId");
            Objects.requireNonNull(nodeId, "nodeId");
            dimensionId = WarfareIds.requireNamespaced(dimensionId, "dimensionId");
            Objects.requireNonNull(goal, "goal");
            Objects.requireNonNull(representation, "representation");
            if (representationEpoch < 0 || randomCursor < 0 || step < 0 || nextStepTick < 0
                    || objectiveTarget < 1 || revision < 0) {
                throw new IllegalArgumentException("Invalid engagement counters/bounds");
            }
            Objects.requireNonNull(attackers, "attackers");
            Objects.requireNonNull(defenders, "defenders");
            admittedByPlayerIds = Set.copyOf(admittedByPlayerIds == null ? Set.of() : admittedByPlayerIds);
            trace = List.copyOf(trace == null ? List.of() : trace);
        }

        public Engagement withRepresentation(ForceModel.RepresentationState nextState, long nextEpoch) {
            return new Engagement(id, warId, nodeId, dimensionId, centerX, centerY, centerZ, goal,
                    nextState, nextEpoch, seed, randomCursor, step, nextStepTick, objectiveProgress,
                    objectiveTarget, attackers, defenders, frozenActiveEffects, admittedByPlayerIds,
                    concluded, winnerPolityId, trace, revision + 1L);
        }

        public Engagement withSteppedOutcome(
                long nextCursor, long nextStep, long nextDueTick, int nextProgress,
                boolean nextConcluded, UUID nextWinner, TraceEntry entry) {
            List<TraceEntry> nextTrace = new ArrayList<>(trace);
            nextTrace.add(entry);
            while (nextTrace.size() > 128) nextTrace.remove(0);
            return new Engagement(id, warId, nodeId, dimensionId, centerX, centerY, centerZ, goal,
                    representation, representationEpoch, seed, nextCursor, nextStep, nextDueTick,
                    nextProgress, objectiveTarget, attackers, defenders, frozenActiveEffects,
                    admittedByPlayerIds, nextConcluded, nextWinner, nextTrace, revision + 1L);
        }

        public Engagement withSides(EngagementSide nextAttackers, EngagementSide nextDefenders) {
            return new Engagement(id, warId, nodeId, dimensionId, centerX, centerY, centerZ, goal,
                    representation, representationEpoch, seed, randomCursor, step, nextStepTick,
                    objectiveProgress, objectiveTarget, nextAttackers, nextDefenders, frozenActiveEffects,
                    admittedByPlayerIds, concluded, winnerPolityId, trace, revision + 1L);
        }
    }
}
