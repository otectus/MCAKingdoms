package dev.otectus.mcakingdoms.perf;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Opt-in server timing for MCA: Kingdoms' own coordination work (0.4.1). Off unless the server is started with
 * {@code -Dmcakingdoms.perf=true} or an operator runs {@code /kingdoms maintenance perf start}; while off every probe is
 * one volatile read and returns.
 *
 * <p>Each probe brackets one Kingdoms entry point (a Forge handler, a scheduler step, a store write). Only the outermost
 * bracket on the server thread adds to the per-tick total, so nested sections are reported inclusively without being
 * counted twice. A tick runs from one {@code ServerTickEvent} START to the next, so the END-phase handlers of a tick, the
 * autosave and save hooks are inside it. Calls from other threads are not timed. Counters record work done (chunks
 * scanned, records examined, bytes written) so that a growing backlog cannot pass for a faster tick.
 */
public final class KingdomsTiming {
    private KingdomsTiming() {
    }

    /** Timed entry points. Names are stable: the benchmark reads them from {@link #dump()}. */
    public enum Section {
        SERVER_TICK, DRAMA, DISCOVERY_STARTUP, DISCOVERY_RELEASE, DISCOVERY_SWEEP, DISCOVERY_SCAN, DISCOVERY_RECONCILE, IDENTITY_OUTBOX,
        CHUNK_LOAD, POI_EVENT, ENTITY_JOIN, LIVING_SAMPLE, POPULATION_OBSERVE,
        REALM_TICK, REALM_CLOCK, REALM_ENROLL, REALM_PASS, REALM_EFFECTS, REALM_NEWS,
        STEP_PEOPLE, STEP_TRAVEL, STEP_JOURNAL, STEP_SETTLEMENTS, STEP_PRODUCTION, STEP_TRADE, STEP_DIPLOMACY, STEP_FISCAL,
        STEP_JUSTICE, STEP_JOBS, STEP_CONSTRUCTION, STEP_WAR, STEP_MISSIONS, STEP_EVENTS, STEP_RULERS, STEP_COMPANIONS, STEP_OTHER,
        REALM_VALIDATE, REALM_ENCODE, REALM_WRITE, REALM_ROLLBACK, REALM_SAVE_HOOK, STORE_AUTOSAVE,
        STORE_ENCODE, STORE_WRITE, STORE_VERIFY, STORE_BACKUP, STORE_COMPRESS, STORE_FSYNC, STORE_MOVE, STORE_DIR_FSYNC,
        PRESENTATION, MAP_POINTS, WORLD_CONTEXT, QUEST_CONTRACTS, QUEST_BRIDGE, GOVERNMENT, WARFARE, MOBILIZATION,
        TOWNSTEAD_EVENTS, TOWNSTEAD_BUILDINGS, REPUTATION_OUTBOX, MILLENAIRE, WAYSTONES, LIVING_VILLAGES, EVOLUTION, FACTIONS,
        PLAYER_EVIDENCE, OFFICE_PRESENTATION, DYNASTY, DEVELOPMENT, EXTERNAL, SAVE_HOOKS, REALM_DEATH, REALM_HURT;

        /** The scheduler step of {@code RealmRuntime.pass} with this name. */
        public static Section step(String name) {
            return switch (name) {
                case "people" -> STEP_PEOPLE;
                case "travel" -> STEP_TRAVEL;
                case "journal" -> STEP_JOURNAL;
                case "settlements" -> STEP_SETTLEMENTS;
                case "production" -> STEP_PRODUCTION;
                case "trade" -> STEP_TRADE;
                case "diplomacy" -> STEP_DIPLOMACY;
                case "fiscal" -> STEP_FISCAL;
                case "justice" -> STEP_JUSTICE;
                case "jobs" -> STEP_JOBS;
                case "construction" -> STEP_CONSTRUCTION;
                case "war" -> STEP_WAR;
                case "missions" -> STEP_MISSIONS;
                case "events" -> STEP_EVENTS;
                case "rulers" -> STEP_RULERS;
                case "companions" -> STEP_COMPANIONS;
                default -> STEP_OTHER;
            };
        }
    }

    /** Work counted while timing is on. */
    public enum Counter {
        CHUNKS_OFFERED, DISCOVERY_SCANS, DISCOVERY_SKIPPED_UNLOADED, DELAYED_EXAMINED, DELAYED_RELEASED,
        POI_COLUMNS, POI_COLUMNS_UNLOADED, POI_RECORDS, CLUSTER_PAIRS, CLUSTERS, FOOTPRINT_QUERIES, CANDIDATES,
        LIVING_SAMPLES, PROVIDER_PROBES, RESIDENCE_WRITES, POPULATION_SIGHTINGS, SIGHTINGS_APPLIED,
        JOURNAL_CHUNKS, JOURNAL_EDITS_EXAMINED, JOURNAL_EDITS_APPLIED,
        REALM_PASSES, REALM_PASSES_DURABLE, REALM_PASSES_DIRTY_ONLY, REALM_COMMITS, REALM_WRITES, REALM_BYTES, REALM_JSON_CHARS,
        SETTLEMENTS_EXAMINED, PRESENTATION_POLLS, PRESENTATION_PACKETS, MAP_REFRESHES, MAP_SETTLEMENTS_READ,
        STORE_AUTOSAVES, EFFECT_BATCHES, EFFECT_WAIT_NANOS, EFFECT_WAIT_MAX_NANOS
    }

    private static final int SECTIONS = Section.values().length;
    private static final int COUNTERS = Counter.values().length;
    /** Exact per-tick totals kept for percentiles: one hour at 20 TPS. */
    private static final int RING = 72_000;
    private static final int BUCKETS = 256;

    private static volatile boolean enabled = Boolean.getBoolean("mcakingdoms.perf");
    private static volatile Thread owner;
    private static int depth;
    private static long tickTotal;
    private static final long[] calls = new long[SECTIONS], nanos = new long[SECTIONS], maxCall = new long[SECTIONS];
    private static final long[] tickNanos = new long[SECTIONS], worstTick = new long[SECTIONS], activeTicks = new long[SECTIONS];
    private static final long[][] histogram = new long[SECTIONS][BUCKETS];
    private static final long[] counters = new long[COUNTERS];
    private static final Map<String, long[]> writes = new LinkedHashMap<>();
    private static final long[] ring = new long[RING];
    private static long ticks;
    private static volatile long windowStartedNanos = System.nanoTime();

    public static boolean enabled() {
        return enabled;
    }

    /** A new server run on the calling (server) thread; figures from an earlier run are discarded. */
    public static synchronized void serverStarting() {
        owner = Thread.currentThread();
        reset();
    }

    public static synchronized void start() {
        reset();
        enabled = true;
    }

    public static synchronized void stop() {
        enabled = false;
    }

    public static synchronized void reset() {
        depth = 0;
        tickTotal = 0;
        Arrays.fill(calls, 0);
        Arrays.fill(nanos, 0);
        Arrays.fill(maxCall, 0);
        Arrays.fill(tickNanos, 0);
        Arrays.fill(worstTick, 0);
        Arrays.fill(activeTicks, 0);
        for (long[] row : histogram) Arrays.fill(row, 0);
        Arrays.fill(counters, 0);
        synchronized (writes) {
            writes.clear();
        }
        synchronized (BACKGROUND) {
            backgroundWrites = backgroundNanos = backgroundMax = backgroundBytes = 0;
        }
        ticks = 0;
        windowStartedNanos = System.nanoTime();
    }

    /** Opens a timed section; returns 0 (nothing to close) when timing is off or the caller is not the server thread. */
    public static long begin() {
        if (!enabled || Thread.currentThread() != owner) return 0L;
        depth++;
        return System.nanoTime();
    }

    /** Closes a section opened by {@link #begin}; does nothing for 0. */
    public static void end(Section section, long started) {
        if (started == 0L || !enabled || Thread.currentThread() != owner || started < windowStartedNanos) return;
        long elapsed = Math.max(0L, System.nanoTime() - started);
        int i = section.ordinal();
        calls[i]++;
        nanos[i] += elapsed;
        tickNanos[i] += elapsed;
        if (elapsed > maxCall[i]) maxCall[i] = elapsed;
        if (--depth <= 0) {
            depth = 0;
            tickTotal += elapsed;
        }
    }

    /** Kingdoms time in the current tick so far (read by the benchmark at the end of a tick). */
    public static long tickNanosSoFar() {
        return tickTotal;
    }

    public static void count(Counter counter, long amount) {
        if (!enabled || Thread.currentThread() != owner) return;
        counters[counter.ordinal()] += amount;
    }

    /** Keeps the largest value seen for a counter. */
    public static void max(Counter counter, long value) {
        if (!enabled || Thread.currentThread() != owner) return;
        counters[counter.ordinal()] = Math.max(counters[counter.ordinal()], value);
    }

    private static final Object BACKGROUND = new Object();
    private static long backgroundWrites, backgroundNanos, backgroundMax, backgroundBytes;

    /** One store write done by the background writer (any thread). */
    public static void background(long nanos, long bytes) {
        if (!enabled) return;
        synchronized (BACKGROUND) {
            backgroundWrites++;
            backgroundNanos += nanos;
            backgroundMax = Math.max(backgroundMax, nanos);
            backgroundBytes += bytes;
        }
    }

    /** A named occurrence (for example which scheduler step queued world effects), reported with the writes. */
    public static void note(String key) {
        if (!enabled || Thread.currentThread() != owner) return;
        synchronized (writes) {
            writes.computeIfAbsent(key, k -> new long[2])[0]++;
        }
    }

    /** One durable store write, by reason. */
    public static void write(String reason, long bytes) {
        if (!enabled || Thread.currentThread() != owner) return;
        synchronized (writes) {
            long[] row = writes.computeIfAbsent(reason, k -> new long[2]);
            row[0]++;
            row[1] += bytes;
        }
        counters[Counter.REALM_WRITES.ordinal()]++;
        counters[Counter.REALM_BYTES.ordinal()] += bytes;
    }

    /** Ends the previous tick (called first in each server tick). */
    public static void tickBoundary() {
        if (!enabled || Thread.currentThread() != owner) return;
        ring[(int) (ticks % RING)] = tickTotal;
        ticks++;
        tickTotal = 0;
        for (int i = 0; i < SECTIONS; i++) {
            long spent = tickNanos[i];
            if (spent == 0) continue;
            activeTicks[i]++;
            if (spent > worstTick[i]) worstTick[i] = spent;
            histogram[i][bucket(spent)]++;
            tickNanos[i] = 0;
        }
    }

    static int bucket(long value) {
        if (value <= 0) return 0;
        int msb = 63 - Long.numberOfLeadingZeros(value);
        if (msb < 2) return (int) value;
        int index = msb * 4 + (int) ((value >> (msb - 2)) & 3);
        return Math.min(BUCKETS - 1, index);
    }

    /** The upper bound of a bucket's values. */
    public static long bucketCeiling(int index) {
        if (index < 4) return index;
        if (index < 8) return 3;
        if (index >= 251) return Long.MAX_VALUE;
        int msb = index / 4, sub = index % 4;
        return ((4L + sub + 1) << (msb - 2)) - 1;
    }

    /** Percentile over {@code ticks} ticks of a per-tick histogram; ticks without the section count as zero. */
    static long percentile(long[] buckets, long totalTicks, double quantile) {
        long target = (long) Math.ceil(quantile * totalTicks);
        long zeroTicks = totalTicks;
        for (long b : buckets) zeroTicks -= b;
        if (target <= zeroTicks) return 0;
        long seen = zeroTicks;
        for (int i = 0; i < buckets.length; i++) {
            seen += buckets[i];
            if (seen >= target) return bucketCeiling(i);
        }
        return bucketCeiling(buckets.length - 1);
    }

    /** Exact percentile of the outermost per-tick total over the recorded ticks (at most the last hour). */
    static long totalPercentile(double quantile) {
        int n = (int) Math.min(ticks, RING);
        if (n == 0) return 0;
        long[] copy = Arrays.copyOf(ring, n);
        Arrays.sort(copy);
        int index = Math.max(0, (int) Math.ceil(quantile * n) - 1);
        return copy[Math.min(n - 1, index)];
    }

    /** The figures since the last reset, as JSON (one object; nanoseconds unless named otherwise). */
    public static synchronized String dump() {
        StringBuilder out = new StringBuilder(8192);
        int n = (int) Math.min(ticks, RING);
        long sum = 0, max = 0;
        for (int i = 0; i < n; i++) { sum += ring[i]; max = Math.max(max, ring[i]); }
        out.append("{\"enabled\":").append(enabled).append(",\"ticks\":").append(ticks)
                .append(",\"wallMillis\":").append((System.nanoTime() - windowStartedNanos) / 1_000_000)
                .append(",\"total\":{\"mean\":").append(n == 0 ? 0 : sum / n).append(",\"p50\":").append(totalPercentile(0.50))
                .append(",\"p95\":").append(totalPercentile(0.95)).append(",\"p99\":").append(totalPercentile(0.99))
                .append(",\"max\":").append(max).append("},\"sections\":{");
        boolean first = true;
        for (Section section : Section.values()) {
            int i = section.ordinal();
            if (calls[i] == 0) continue;
            if (!first) out.append(',');
            first = false;
            out.append('"').append(section.name().toLowerCase(Locale.ROOT)).append("\":{\"calls\":").append(calls[i])
                    .append(",\"nanos\":").append(nanos[i]).append(",\"maxCall\":").append(maxCall[i])
                    .append(",\"activeTicks\":").append(activeTicks[i]).append(",\"worstTick\":").append(worstTick[i])
                    .append(",\"p50\":").append(percentile(histogram[i], ticks, 0.50))
                    .append(",\"p95\":").append(percentile(histogram[i], ticks, 0.95))
                    .append(",\"p99\":").append(percentile(histogram[i], ticks, 0.99)).append('}');
        }
        out.append("},\"counters\":{");
        first = true;
        for (Counter counter : Counter.values()) {
            if (!first) out.append(',');
            first = false;
            out.append('"').append(counter.name().toLowerCase(Locale.ROOT)).append("\":").append(counters[counter.ordinal()]);
        }
        out.append("},\"writes\":{");
        first = true;
        synchronized (writes) {
            for (var entry : writes.entrySet()) {
                if (!first) out.append(',');
                first = false;
                out.append('"').append(entry.getKey().replace("\"", "'")).append("\":{\"count\":").append(entry.getValue()[0])
                        .append(",\"bytes\":").append(entry.getValue()[1]).append('}');
            }
        }
        out.append("},\"background\":{");
        synchronized (BACKGROUND) {
            out.append("\"writes\":").append(backgroundWrites).append(",\"nanos\":").append(backgroundNanos)
                    .append(",\"maxNanos\":").append(backgroundMax).append(",\"bytes\":").append(backgroundBytes);
        }
        return out.append("}}").toString();
    }

    /** A few readable lines for the operator command. */
    public static synchronized java.util.List<String> summary() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        int n = (int) Math.min(ticks, RING);
        long sum = 0, max = 0;
        for (int i = 0; i < n; i++) { sum += ring[i]; max = Math.max(max, ring[i]); }
        lines.add(String.format(Locale.ROOT, "Timing %s over %d ticks: Kingdoms per tick mean %.3f ms, p50 %.3f, p95 %.3f, p99 %.3f, worst %.3f ms",
                enabled ? "on" : "off", ticks, n == 0 ? 0 : sum / (double) n / 1e6, totalPercentile(0.5) / 1e6, totalPercentile(0.95) / 1e6,
                totalPercentile(0.99) / 1e6, max / 1e6));
        Integer[] order = new Integer[SECTIONS];
        for (int i = 0; i < SECTIONS; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Long.compare(nanos[b], nanos[a]));
        for (int k = 0; k < Math.min(12, SECTIONS); k++) {
            int i = order[k];
            if (calls[i] == 0) break;
            lines.add(String.format(Locale.ROOT, "  %s: %.3f ms/tick mean, worst tick %.3f ms, %d calls",
                    Section.values()[i].name().toLowerCase(Locale.ROOT), ticks == 0 ? 0 : nanos[i] / (double) ticks / 1e6, worstTick[i] / 1e6, calls[i]));
        }
        return lines;
    }
}
