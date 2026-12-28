package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure 6-stage siege state machine across all 3 settlement layouts plus unmodified-town
 * fallback with zero flag-only capture and strict missing-defender guards (§8, A12).
 */
public final class SiegeModel {
    public static final int DEFAULT_SEAT_TICKS = 1200;

    private SiegeModel() {
    }

    public enum SiegeStage {
        SURVEY_ANNOUNCE,
        CAMP,
        CONTEST_ACCESS,
        OUTER_OBJECTIVE,
        CONTEST_SEAT,
        CONCLUDE_LIFT
    }

    public enum SiegeLayout {
        OPEN_VILLAGE,
        WALLED_TOWN,
        IRREGULAR_COASTAL,
        FALLBACK_UNMODIFIED
    }

    public record SiegeRecord(
            UUID siegeId,
            UUID warId,
            UUID settlementId,
            UUID attackerPolityId,
            UUID defenderPolityId,
            SiegeLayout layout,
            SiegeStage stage,
            int seatClockTicks,
            int requiredSeatTicks,
            int eligibleDefendersCount,
            boolean defenderDataVerified,
            boolean supplyRouteOpen,
            boolean accessBlocked,
            boolean markerIntact,
            int campX,
            int campY,
            int campZ,
            int seatX,
            int seatY,
            int seatZ,
            long startedTick,
            long timeoutTick,
            boolean concluded,
            boolean attackerCaptured,
            String conclusionReasonKey,
            long revision) {
        public SiegeRecord {
            Objects.requireNonNull(siegeId, "siegeId");
            Objects.requireNonNull(warId, "warId");
            Objects.requireNonNull(settlementId, "settlementId");
            Objects.requireNonNull(attackerPolityId, "attackerPolityId");
            Objects.requireNonNull(defenderPolityId, "defenderPolityId");
            if (attackerPolityId.equals(defenderPolityId)) {
                throw new IllegalArgumentException("Attacker and defender polities must differ");
            }
            Objects.requireNonNull(layout, "layout");
            Objects.requireNonNull(stage, "stage");
            if (seatClockTicks < 0 || requiredSeatTicks < 20 || eligibleDefendersCount < 0
                    || startedTick < 0 || timeoutTick <= startedTick || revision < 0) {
                throw new IllegalArgumentException("Invalid siege parameters");
            }
            conclusionReasonKey = WarfareIds.boundedOrEmpty(conclusionReasonKey, 128, "conclusionReasonKey");
        }

        public static SiegeRecord surveyAndAnnounce(
                UUID siegeId,
                UUID warId,
                UUID settlementId,
                UUID attackerPolityId,
                UUID defenderPolityId,
                SiegeLayout layout,
                int eligibleDefendersCount,
                boolean defenderDataVerified,
                int campX,
                int campY,
                int campZ,
                int seatX,
                int seatY,
                int seatZ,
                long startedTick,
                long durationTicks) {
            return surveyAndAnnounceWithSeatTicks(
                    siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    layout, DEFAULT_SEAT_TICKS, eligibleDefendersCount, defenderDataVerified,
                    campX, campY, campZ, seatX, seatY, seatZ, startedTick, durationTicks);
        }

        public static SiegeRecord surveyAndAnnounceWithSeatTicks(
                UUID siegeId,
                UUID warId,
                UUID settlementId,
                UUID attackerPolityId,
                UUID defenderPolityId,
                SiegeLayout layout,
                int requiredSeatTicks,
                int eligibleDefendersCount,
                boolean defenderDataVerified,
                int campX,
                int campY,
                int campZ,
                int seatX,
                int seatY,
                int seatZ,
                long startedTick,
                long durationTicks) {
            int clampedSeat = Math.max(20, requiredSeatTicks);
            return new SiegeRecord(
                    siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    layout, SiegeStage.SURVEY_ANNOUNCE, 0, clampedSeat,
                    eligibleDefendersCount, defenderDataVerified, true, false, true,
                    campX, campY, campZ, seatX, seatY, seatZ,
                    startedTick, Math.addExact(startedTick, Math.max(Math.max(2400L, clampedSeat + 400L), durationTicks)),
                    false, false, "", 1L);
        }

        /** Advances strictly step-by-step; rejects direct flag-only leaps or blocked access. */
        public SiegeRecord advanceStage(SiegeStage expectedNext) {
            if (concluded) return this;
            int ord = stage.ordinal();
            if (expectedNext.ordinal() != ord + 1 || expectedNext == SiegeStage.CONCLUDE_LIFT) {
                throw new IllegalArgumentException("warfare.mcakingdoms.siege.illegal_stage_jump");
            }
            if (expectedNext == SiegeStage.CONTEST_SEAT && accessBlocked) {
                throw new IllegalArgumentException("warfare.mcakingdoms.siege.access_blocked");
            }
            if (expectedNext == SiegeStage.CONTEST_SEAT && !defenderDataVerified) {
                throw new IllegalArgumentException("warfare.mcakingdoms.siege.missing_defender_data");
            }
            return new SiegeRecord(siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    layout, expectedNext, seatClockTicks, requiredSeatTicks, eligibleDefendersCount,
                    defenderDataVerified, supplyRouteOpen, accessBlocked, markerIntact,
                    campX, campY, campZ, seatX, seatY, seatZ, startedTick, timeoutTick,
                    false, false, "", revision + 1L);
        }

        public SiegeRecord tickContestSeat(int deltaTicks, boolean attackersHoldingSeat, boolean defendersContesting) {
            if (concluded || stage != SiegeStage.CONTEST_SEAT) return this;
            if (!defenderDataVerified || accessBlocked) return this;
            int nextClock = seatClockTicks;
            if (attackersHoldingSeat && !defendersContesting) {
                nextClock = Math.min(requiredSeatTicks, seatClockTicks + Math.max(1, deltaTicks));
            } else if (defendersContesting && !attackersHoldingSeat) {
                nextClock = Math.max(0, seatClockTicks - Math.max(1, deltaTicks));
            }
            return new SiegeRecord(siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    layout, stage, nextClock, requiredSeatTicks, eligibleDefendersCount,
                    defenderDataVerified, supplyRouteOpen, accessBlocked, markerIntact,
                    campX, campY, campZ, seatX, seatY, seatZ, startedTick, timeoutTick,
                    false, false, "", revision + 1L);
        }

        public SiegeRecord onMarkerDestroyed(boolean markerPresentNow) {
            return new SiegeRecord(siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    layout, stage, seatClockTicks, requiredSeatTicks, eligibleDefendersCount,
                    defenderDataVerified, supplyRouteOpen, accessBlocked, markerPresentNow,
                    campX, campY, campZ, seatX, seatY, seatZ, startedTick, timeoutTick,
                    concluded, attackerCaptured, conclusionReasonKey, revision + 1L);
        }

        public SiegeRecord withLayoutRevalidated(SiegeLayout updatedLayout, boolean blocked, boolean routeOpen) {
            return new SiegeRecord(siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    updatedLayout, stage, seatClockTicks, requiredSeatTicks, eligibleDefendersCount,
                    defenderDataVerified, routeOpen, blocked, markerIntact,
                    campX, campY, campZ, seatX, seatY, seatZ, startedTick, timeoutTick,
                    concluded, attackerCaptured, conclusionReasonKey, revision + 1L);
        }

        /** Concludes via capture ONLY after CONTEST_SEAT and full seatClockTicks with verified defender data (A12). */
        public SiegeRecord concludeByCapture() {
            if (concluded) return this;
            if (stage != SiegeStage.CONTEST_SEAT || seatClockTicks < requiredSeatTicks) {
                throw new IllegalArgumentException("warfare.mcakingdoms.siege.flag_only_capture_forbidden");
            }
            if (!defenderDataVerified) {
                throw new IllegalArgumentException("warfare.mcakingdoms.siege.missing_defender_data");
            }
            return new SiegeRecord(siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    layout, SiegeStage.CONCLUDE_LIFT, seatClockTicks, requiredSeatTicks, eligibleDefendersCount,
                    true, supplyRouteOpen, accessBlocked, markerIntact,
                    campX, campY, campZ, seatX, seatY, seatZ, startedTick, timeoutTick,
                    true, true, "warfare.mcakingdoms.siege.captured_after_contest", revision + 1L);
        }

        public SiegeRecord concludeLift(String reasonKey) {
            if (concluded) return this;
            return new SiegeRecord(siegeId, warId, settlementId, attackerPolityId, defenderPolityId,
                    layout, SiegeStage.CONCLUDE_LIFT, seatClockTicks, requiredSeatTicks, eligibleDefendersCount,
                    defenderDataVerified, supplyRouteOpen, accessBlocked, markerIntact,
                    campX, campY, campZ, seatX, seatY, seatZ, startedTick, timeoutTick,
                    true, false, reasonKey, revision + 1L);
        }
    }
}
