package dev.otectus.mcakingdoms.warfare.domain;

import java.util.Objects;

/**
 * Monotonic simulation clock anchored at {@link #TICKS_PER_DAY} = 24,000 ticks per day.
 * Never consumes wall-clock time, sleep acceleration, dimension multipliers, or client frames.
 */
public final class WarfareClock {
    public static final long TICKS_PER_DAY = 24_000L;

    private long simTick;
    private boolean paused;

    public WarfareClock() {
        this(0L, false);
    }

    public WarfareClock(long simTick, boolean paused) {
        if (simTick < 0L) {
            throw new IllegalArgumentException("Simulation tick cannot be negative: " + simTick);
        }
        this.simTick = simTick;
        this.paused = paused;
    }

    public long simTick() {
        return simTick;
    }

    public boolean paused() {
        return paused;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    /** Advances when not paused. Non-negative deltas only; wall-clock catch-up is forbidden. */
    public long advance(long deltaTicks) {
        if (deltaTicks < 0L) {
            throw new IllegalArgumentException("Clock delta cannot be negative: " + deltaTicks);
        }
        if (!paused && deltaTicks > 0L) {
            simTick = Math.addExact(simTick, deltaTicks);
        }
        return simTick;
    }

    /** Explicit operator/test-environment step that advances even while paused. */
    public long step(long deltaTicks) {
        if (deltaTicks < 0L) {
            throw new IllegalArgumentException("Step delta cannot be negative: " + deltaTicks);
        }
        if (deltaTicks > 0L) {
            simTick = Math.addExact(simTick, deltaTicks);
        }
        return simTick;
    }

    public long dayNumber() {
        return simTick / TICKS_PER_DAY + 1L;
    }

    public long tickOfDay() {
        return simTick % TICKS_PER_DAY;
    }

    public long remainingTicks(long deadlineTick) {
        return Math.max(0L, deadlineTick - simTick);
    }

    /**
     * Converts a legacy deadline (using the legacy clock's remaining ticks) onto the native warfare clock.
     */
    public static long convertLegacyDeadline(long legacyTargetTick, long legacyCurrentTick, long simNowTick) {
        long remaining = Math.max(0L, legacyTargetTick - legacyCurrentTick);
        return Math.addExact(simNowTick, remaining);
    }

    public WarfareClock copy() {
        return new WarfareClock(simTick, paused);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof WarfareClock that)) return false;
        return simTick == that.simTick && paused == that.paused;
    }

    @Override
    public int hashCode() {
        return Objects.hash(simTick, paused);
    }
}
