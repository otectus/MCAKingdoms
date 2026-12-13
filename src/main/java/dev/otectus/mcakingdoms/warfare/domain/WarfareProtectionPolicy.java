package dev.otectus.mcakingdoms.warfare.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Pure §8 offline fairness, protected-interest classification, spectator/alt exclusion,
 * reconnect grace state tracking, and strict non-combatant targeting policy (A10, A11).
 */
public final class WarfareProtectionPolicy {
    private WarfareProtectionPolicy() {
    }

    public enum ProtectionClass {
        UNPROTECTED_NPC,
        PLAYER_GOVERNED_TOWN,
        PROTECTED_HOME,
        PRIVATE_ASSET,
        PERSONAL_LOAN,
        PROTECTED_FAMILY
    }

    public enum ParticipantKind {
        ACTIVE_COMBATANT,
        NON_COMBATANT_CIVILIAN,
        FAMILY_MEMBER,
        NEUTRAL_PLAYER,
        PET_COMPANION,
        BORROWED_ALLY,
        SURRENDERED_UNIT,
        SPECTATOR,
        ATTACKER_ALT
    }

    public enum GraceState {
        CONNECTED,
        RECONNECT_GRACE,
        SUSPENDED_PROTECTED,
        DISENGAGED_COOLDOWN
    }

    public record OfflineDecision(
            boolean irreversibleAllowed,
            boolean provisionalPressureAllowed,
            String reasonKey) {
    }

    public record DisconnectGraceTracker(
            UUID engagementId,
            UUID defenderPolityId,
            UUID primaryDefenderPlayerId,
            long disconnectedTick,
            long graceUntilTick,
            int disconnectCount,
            int preservedObjectiveProgress,
            GraceState state,
            long cooldownUntilTick,
            String reasonKey) {
        public DisconnectGraceTracker {
            Objects.requireNonNull(engagementId, "engagementId");
            Objects.requireNonNull(defenderPolityId, "defenderPolityId");
            Objects.requireNonNull(state, "state");
            if (disconnectedTick < 0 || graceUntilTick < 0 || disconnectCount < 0
                    || preservedObjectiveProgress < 0 || cooldownUntilTick < 0) {
                throw new IllegalArgumentException("Negative grace tracker counters");
            }
            reasonKey = WarfareIds.boundedOrEmpty(reasonKey, 128, "reasonKey");
        }

        public static DisconnectGraceTracker connected(UUID engagementId, UUID defenderPolityId, UUID playerId) {
            return new DisconnectGraceTracker(engagementId, defenderPolityId, playerId,
                    0L, 0L, 0, 0, GraceState.CONNECTED, 0L, "");
        }

        /** Preserves exact established progress across disconnects (never resets or double-refunds). */
        public DisconnectGraceTracker onDisconnect(long nowTick, long graceTicks, int currentProgress) {
            int keptProgress = Math.max(preservedObjectiveProgress, currentProgress);
            return new DisconnectGraceTracker(
                    engagementId, defenderPolityId, primaryDefenderPlayerId,
                    nowTick, Math.addExact(nowTick, Math.max(100L, graceTicks)),
                    disconnectCount + 1, keptProgress,
                    GraceState.RECONNECT_GRACE, cooldownUntilTick,
                    "warfare.mcakingdoms.protection.reconnect_grace");
        }

        public DisconnectGraceTracker onReconnect(long nowTick) {
            if (state == GraceState.DISENGAGED_COOLDOWN && nowTick < cooldownUntilTick) {
                return this;
            }
            return new DisconnectGraceTracker(
                    engagementId, defenderPolityId, primaryDefenderPlayerId,
                    0L, 0L, disconnectCount, preservedObjectiveProgress,
                    GraceState.CONNECTED, cooldownUntilTick, "");
        }

        /** Never converts disconnect expiry into surrender/consent; suspends protected stakes cleanly. */
        public DisconnectGraceTracker tickExpiry(long nowTick, long cooldownTicks, boolean permanentlyBlocked) {
            if (state == GraceState.RECONNECT_GRACE && nowTick >= graceUntilTick) {
                if (permanentlyBlocked || disconnectCount >= 3) {
                    return new DisconnectGraceTracker(
                            engagementId, defenderPolityId, primaryDefenderPlayerId,
                            disconnectedTick, graceUntilTick, disconnectCount, preservedObjectiveProgress,
                            GraceState.DISENGAGED_COOLDOWN, Math.addExact(nowTick, Math.max(1200L, cooldownTicks)),
                            "warfare.mcakingdoms.protection.disengaged_after_disconnect");
                }
                return new DisconnectGraceTracker(
                        engagementId, defenderPolityId, primaryDefenderPlayerId,
                        disconnectedTick, graceUntilTick, disconnectCount, preservedObjectiveProgress,
                        GraceState.SUSPENDED_PROTECTED, cooldownUntilTick,
                        "warfare.mcakingdoms.protection.suspended_offline");
            }
            return this;
        }
    }

    /**
     * Evaluates whether irreversible action or provisional pressure is permitted under §8 rules 3–4 (A11).
     */
    public static OfflineDecision evaluateOfflineAction(
            ProtectionClass protectionClass,
            boolean defaultProtectedMode,
            boolean eligibleDefenderOnlineAndNotified,
            boolean validResponseWindow,
            boolean witnessIsSpectator,
            boolean witnessIsAttackerAlt,
            boolean allowOfflineLossOverride) {
        if (protectionClass != ProtectionClass.UNPROTECTED_NPC) {
            if (witnessIsSpectator || witnessIsAttackerAlt) {
                return new OfflineDecision(false, true, "warfare.mcakingdoms.protection.spectator_or_alt_cannot_admit");
            }
            if ((defaultProtectedMode || !allowOfflineLossOverride)
                    && (!eligibleDefenderOnlineAndNotified || !validResponseWindow)) {
                return new OfflineDecision(false, true, "warfare.mcakingdoms.protection.defender_offline_hold");
            }
        }
        return new OfflineDecision(true, true, "");
    }

    /**
     * Strict non-combatant and protected-target filter (A10).
     */
    public static boolean isEligibleHostileTarget(
            ParticipantKind targetKind,
            boolean targetInsideProtectedClaim,
            boolean activeLawfulEngagement,
            boolean afterPeaceOrCeasefire) {
        if (!activeLawfulEngagement || afterPeaceOrCeasefire || targetInsideProtectedClaim) {
            return false;
        }
        return switch (targetKind) {
            case ACTIVE_COMBATANT -> true;
            case NON_COMBATANT_CIVILIAN, FAMILY_MEMBER, NEUTRAL_PLAYER,
                 PET_COMPANION, BORROWED_ALLY, SURRENDERED_UNIT,
                 SPECTATOR, ATTACKER_ALT -> false;
        };
    }
}
