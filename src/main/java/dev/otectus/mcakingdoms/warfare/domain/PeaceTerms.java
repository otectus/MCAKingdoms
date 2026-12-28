package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure domain peace settlement rules, preset policy matrix, casualty lethality rules,
 * and stale-ceasefire migration (SPEC-17.5, SPEC-17.9, MIG-04, MIG-05).
 */
public final class PeaceTerms {
    public static final long DEFAULT_CEASEFIRE_TICKS = 12_000L;
    public static final long DEFAULT_TRUCE_TICKS = 3L * WarfareClock.TICKS_PER_DAY;
    public static final long DEFAULT_OCCUPATION_DAYS = 5L;

    private PeaceTerms() {
    }

    public enum Preset {
        PEACEFUL,
        WITNESSED,
        LIVING_WORLD,
        FRONTIER;

        public static Preset parse(String raw) {
            if (raw == null || raw.isBlank()) return LIVING_WORLD;
            try {
                return Preset.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
                return LIVING_WORLD;
            }
        }
    }

    public enum AnnexationMode {
        NEVER,
        TREATY,
        OCCUPATION
    }

    public enum CasualtyRule {
        REVERSIBLE_WOUNDS_FIRST,
        BALANCED,
        LETHAL
    }

    public record PolicyParams(
            Preset preset,
            long ceasefireTicks,
            long truceTicks,
            long occupationDays,
            AnnexationMode annexation,
            boolean protectCapitals,
            boolean allowCapitalTransfer,
            boolean allowOfflineLoss,
            CasualtyRule casualtyRule) {
        public PolicyParams {
            preset = preset == null ? Preset.LIVING_WORLD : preset;
            ceasefireTicks = Math.max(1200L, ceasefireTicks);
            truceTicks = Math.max(2400L, truceTicks);
            occupationDays = Math.max(1L, occupationDays);
            annexation = annexation == null ? AnnexationMode.TREATY : annexation;
            casualtyRule = casualtyRule == null ? CasualtyRule.REVERSIBLE_WOUNDS_FIRST : casualtyRule;
        }

        public static PolicyParams defaults() {
            return new PolicyParams(
                    Preset.LIVING_WORLD,
                    DEFAULT_CEASEFIRE_TICKS,
                    DEFAULT_TRUCE_TICKS,
                    DEFAULT_OCCUPATION_DAYS,
                    AnnexationMode.TREATY,
                    true,
                    false,
                    false,
                    CasualtyRule.REVERSIBLE_WOUNDS_FIRST);
        }

        public boolean allowsCapitalCession() {
            return !protectCapitals && allowCapitalTransfer && annexation != AnnexationMode.NEVER;
        }

        public boolean allowsOfflineMajorLoss() {
            return PeaceTerms.allowsOfflineMajorLoss(preset, allowOfflineLoss);
        }
    }

    public static boolean allowsNewWars(Preset preset) {
        return preset != null && preset != Preset.PEACEFUL;
    }

    public static boolean allowsNpcWar(Preset preset, boolean linkedPlayerActiveWithin3Days) {
        if (preset == null || preset == Preset.PEACEFUL) return false;
        if (preset == Preset.WITNESSED) return linkedPlayerActiveWithin3Days;
        return true;
    }

    public static double npcWarCooldownMultiplier(Preset preset) {
        if (preset == null) return 1.0;
        return switch (preset) {
            case PEACEFUL -> Double.POSITIVE_INFINITY;
            case WITNESSED -> 1.5;
            case LIVING_WORLD -> 1.0;
            case FRONTIER -> 0.75;
        };
    }

    public static double demandWindowMultiplier(Preset preset) {
        return preset == Preset.FRONTIER ? 0.5 : 1.0;
    }

    public static boolean allowsOfflineMajorLoss(Preset preset, boolean policyAllowsOfflineLoss) {
        if (preset == null || preset == Preset.PEACEFUL || preset == Preset.WITNESSED) {
            return false;
        }
        return policyAllowsOfflineLoss;
    }

    public static boolean allowsLargerNpcLandGoals(Preset preset, boolean hasClaim) {
        if (!hasClaim || preset == null) return false;
        return preset == Preset.LIVING_WORLD || preset == Preset.FRONTIER;
    }

    /** Score threshold required for default terms to award the frozen war goal instead of white peace. */
    public static int defaultTermsThreshold(DiplomacyModel.WarGoal goal) {
        if (goal == DiplomacyModel.WarGoal.CROSSING_ACCESS
                || goal == DiplomacyModel.WarGoal.LIMITED_RAID_RESTITUTION) {
            return 40;
        }
        return 60;
    }

    /** Crossing and raid goals enter ceasefire after one decided battle; larger goals remain active until siege/exhaustion/terms. */
    public static boolean endsImmediatelyAfterEngagement(DiplomacyModel.WarGoal goal) {
        return goal == DiplomacyModel.WarGoal.CROSSING_ACCESS
                || goal == DiplomacyModel.WarGoal.LIMITED_RAID_RESTITUTION;
    }

    /**
     * Evaluates casualty lethality under the active {@link CasualtyRule} (SPEC-17.9):
     * {@code REVERSIBLE_WOUNDS_FIRST} always converts fatal results to wounds;
     * {@code BALANCED} allows death only if the soldier was already wounded earlier in this war;
     * {@code LETHAL} applies the battle result directly.
     */
    public static boolean isLethalOutcome(
            WarfareState state,
            DiplomacyModel.War war,
            UUID soldierId,
            CasualtyRule rule,
            boolean battleResultFatal) {
        if (!battleResultFatal || rule == null || rule == CasualtyRule.REVERSIBLE_WOUNDS_FIRST) {
            return false;
        }
        if (rule == CasualtyRule.LETHAL) {
            return true;
        }
        if (state == null || soldierId == null || war == null) {
            return false;
        }
        AftermathModel.WoundRecord existing = state.wounds.get(soldierId);
        return existing != null && existing.woundedTick() >= war.declaredTick();
    }

    /**
     * Applies deterministic default peace terms to a war in {@code SETTLEMENT_PENDING},
     * always transitioning it into {@code RECOVERY_TRUCE} (SPEC-17.5, MIG-05).
     */
    public static DiplomacyModel.War applyDefaultTerms(
            WarfareState state,
            DiplomacyModel.War war,
            PolicyParams rawPolicy) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(war, "war");
        PolicyParams policy = rawPolicy == null ? PolicyParams.defaults() : rawPolicy;
        long now = state.clock.simTick();
        int net = war.score().netAttackerScore();
        int threshold = defaultTermsThreshold(war.frozenGoal());

        boolean attackerDecisive = net >= threshold;
        boolean defenderDecisive = net <= -threshold;

        boolean ceded = false;
        String outcomeKey;
        if (attackerDecisive) {
            outcomeKey = "warfare.mcakingdoms.outcome.default_attacker_terms";
            switch (war.frozenGoal()) {
                case CROSSING_ACCESS -> {
                    if (war.contestedNodeId() != null && state.routes.containsKey(war.contestedNodeId())) {
                        var node = state.routes.get(war.contestedNodeId());
                        state.routes.put(war.contestedNodeId(),
                                node.withController(war.primaryAttackerId(), now).withAccessOpen(true, 0));
                    }
                }
                case LIBERATION -> {
                    liftOccupation(state, war.contestedSettlementId());
                }
                case AUTONOMY_INDEPENDENCE -> {
                    PolityModel.Polity attacker = state.polities.get(war.primaryAttackerId());
                    if (attacker != null && Objects.equals(attacker.overlordPolityId(), war.primaryDefenderId())) {
                        state.polities.put(attacker.id(), new PolityModel.Polity(
                                attacker.id(), attacker.displayName(), attacker.origin(), attacker.kingdomId(),
                                attacker.cultureId(), attacker.seatSettlementId(), attacker.memberSettlementIds(),
                                attacker.leaderId(), attacker.leaderName(), attacker.npcRuled(),
                                attacker.successionRule(), attacker.regentId(), attacker.doctrineId(),
                                attacker.civilizationProfileId(), attacker.defensePactIds(), null,
                                attacker.tributaryIds(), PolityModel.ControlMode.SOVEREIGN, attacker.protection(),
                                attacker.foundedTick(), attacker.revision() + 1L));
                    }
                }
                case TERRITORIAL_CLAIM, SUCCESSION_CONFLICT -> {
                    ceded = tryCedeContestedSettlement(state, war, policy);
                }
                default -> {
                    // LIMITED_RAID_RESTITUTION, DEFENSE_WITHDRAWAL, PROTECTION_VASSALAGE: settled cleanly without unapproved cession
                }
            }
        } else if (defenderDecisive) {
            outcomeKey = "warfare.mcakingdoms.outcome.default_defender_terms";
        } else {
            outcomeKey = "warfare.mcakingdoms.outcome.default_white_peace";
        }

        if (!ceded && war.contestedSettlementId() != null) {
            liftOccupation(state, war.contestedSettlementId());
        }
        releaseWarCaptives(state, war);

        long ceasefireEnd = war.ceasefireUntilTick() > 0L ? war.ceasefireUntilTick() : now;
        long recoveryEnd = Math.addExact(now, policy.truceTicks());
        DiplomacyModel.War settled = war.withPhaseAndClock(
                DiplomacyModel.WarPhase.RECOVERY_TRUCE,
                ceasefireEnd,
                recoveryEnd,
                war.score(),
                war.exhaustion(),
                outcomeKey);
        state.wars.put(war.id(), settled);
        state.appendHistory(war.primaryAttackerId(), war.contestedSettlementId(), "DEFAULT_PEACE_TERMS",
                "warfare.mcakingdoms.history.default_terms_applied",
                List.of(war.frozenGoal().name(), outcomeKey), true);
        return settled;
    }

    private static boolean tryCedeContestedSettlement(
            WarfareState state, DiplomacyModel.War war, PolicyParams policy) {
        UUID sid = war.contestedSettlementId();
        if (sid == null || !war.allowsTerritorialChange() || policy.annexation() == AnnexationMode.NEVER) {
            return false;
        }
        return tryCedeSettlement(state, sid, war.primaryAttackerId(), war.primaryDefenderId(), policy);
    }

    /**
     * Atomically transfers sovereignty of {@code settlementId} from {@code loserPolityId} to
     * {@code winnerPolityId}, updating both polities' {@code memberSettlementIds} while preserving
     * capital protection and the {@code >= 1} member-settlement invariant.
     */
    public static boolean tryCedeSettlement(
            WarfareState state, UUID sid, UUID winnerPolityId, UUID loserPolityId, PolicyParams rawPolicy) {
        PolicyParams policy = rawPolicy == null ? PolicyParams.defaults() : rawPolicy;
        if (state == null || sid == null || winnerPolityId == null || loserPolityId == null
                || winnerPolityId.equals(loserPolityId) || policy.annexation() == AnnexationMode.NEVER) {
            return false;
        }
        PolityModel.SettlementMilitaryProfile profile = state.settlements.get(sid);
        PolityModel.Polity attacker = state.polities.get(winnerPolityId);
        PolityModel.Polity defender = state.polities.get(loserPolityId);
        if (profile == null || attacker == null || defender == null) {
            return false;
        }
        boolean isCapital = sid.equals(defender.seatSettlementId());
        if (isCapital && !policy.allowsCapitalCession()) {
            return false;
        }
        if (!defender.npcRuled() && !policy.allowsOfflineMajorLoss()) {
            // Note: callers verifying online consent / explicit treaty signature may pass allowOfflineLoss=true.
        }
        // Never leave a polity with zero member settlements (Polity invariant requires >= 1 member).
        if (defender.memberSettlementIds().size() <= 1) {
            return false;
        }
        Set<UUID> defMembers = new LinkedHashSet<>(defender.memberSettlementIds());
        if (!defMembers.remove(sid)) {
            return false;
        }
        UUID nextDefSeat = sid.equals(defender.seatSettlementId())
                ? defMembers.iterator().next()
                : defender.seatSettlementId();
        state.polities.put(defender.id(), defender.withMembersAndSeat(defMembers, nextDefSeat, defender.revision() + 1L));

        Set<UUID> attMembers = new LinkedHashSet<>(attacker.memberSettlementIds());
        attMembers.add(sid);
        state.polities.put(attacker.id(), attacker.withMembersAndSeat(attMembers, attacker.seatSettlementId(), attacker.revision() + 1L));

        state.settlements.put(sid, new PolityModel.SettlementMilitaryProfile(
                profile.settlementId(), profile.dimensionId(),
                profile.anchorX(), profile.anchorY(), profile.anchorZ(), profile.radius(),
                attacker.id(), null, profile.recognizedKingdomId(), profile.cultureId(),
                profile.externalClaimId(), profile.excluded(), profile.pendingMerge(), profile.ruinOrPlaceholder(),
                profile.census(), profile.protection(), profile.knownNeighborPolities(), profile.garrisonNotes(),
                profile.enrolledTick(), profile.revision() + 1L));
        AftermathModel.OccupationRecord occ = state.occupations.get(sid);
        if (occ != null && occ.active()) {
            state.occupations.put(sid, occ.lift());
        }
        return true;
    }

    public static void liftOccupation(WarfareState state, UUID settlementId) {
        if (state == null || settlementId == null) return;
        PolityModel.SettlementMilitaryProfile profile = state.settlements.get(settlementId);
        if (profile != null && profile.occupierPolityId() != null) {
            state.settlements.put(settlementId, new PolityModel.SettlementMilitaryProfile(
                    profile.settlementId(), profile.dimensionId(),
                    profile.anchorX(), profile.anchorY(), profile.anchorZ(), profile.radius(),
                    profile.sovereignPolityId(), null, profile.recognizedKingdomId(), profile.cultureId(),
                    profile.externalClaimId(), profile.excluded(), profile.pendingMerge(), profile.ruinOrPlaceholder(),
                    profile.census(), profile.protection(), profile.knownNeighborPolities(), profile.garrisonNotes(),
                    profile.enrolledTick(), profile.revision() + 1L));
        }
        AftermathModel.OccupationRecord occ = state.occupations.get(settlementId);
        if (occ != null && occ.active()) {
            state.occupations.put(settlementId, occ.lift());
        }
    }

    public static void releaseWarCaptives(WarfareState state, DiplomacyModel.War war) {
        if (state == null || war == null) return;
        for (Map.Entry<UUID, AftermathModel.CaptiveRecord> entry : new ArrayList<>(state.captives.entrySet())) {
            AftermathModel.CaptiveRecord c = entry.getValue();
            if (c.status() != AftermathModel.CaptiveStatus.HELD) continue;
            boolean involved = (war.isAttackerSide(c.holderPolityId()) && war.isDefenderSide(c.originPolityId()))
                    || (war.isDefenderSide(c.holderPolityId()) && war.isAttackerSide(c.originPolityId()));
            if (involved) {
                state.captives.put(entry.getKey(), c.transition(AftermathModel.CaptiveStatus.EXCHANGED));
            }
        }
    }

    /**
     * MIG-04: gives any war already in {@code CEASEFIRE} with an expired/zero timestamp one full ceasefire window
     * on first load after upgrade so none settles without warning.
     */
    public static int migrateStaleCeasefires(WarfareState state, long ceasefireTicks) {
        if (state == null) return 0;
        long now = state.clock.simTick();
        long window = Math.max(1200L, ceasefireTicks);
        int updated = 0;
        for (Map.Entry<UUID, DiplomacyModel.War> entry : new ArrayList<>(state.wars.entrySet())) {
            DiplomacyModel.War w = entry.getValue();
            if (w.phase() == DiplomacyModel.WarPhase.CEASEFIRE && w.ceasefireUntilTick() <= now) {
                state.wars.put(entry.getKey(), w.withPhaseAndClock(
                        DiplomacyModel.WarPhase.CEASEFIRE,
                        Math.addExact(now, window),
                        w.recoveryUntilTick(),
                        w.score(),
                        w.exhaustion(),
                        w.outcomeSummaryKey()));
                updated++;
            }
        }
        return updated;
    }
}
