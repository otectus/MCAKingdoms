package dev.otectus.kdbench;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.io.IOException;
import java.io.Writer;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Per-tick wall time of the whole server tick. A tick runs from the first ServerTickEvent START handler (HIGHEST) to the
 * last END handler (LOWEST), so the END-phase handlers that vanilla's own tally (tickTimes) misses are included; both are
 * recorded. When Kingdoms' opt-in timing is present and on, its outermost per-tick total is recorded beside them.
 * Rows are kept in memory and written when the window ends, so the measurement does no file I/O inside a tick.
 */
public final class Recorder {
    private Recorder() {
    }

    static final int FLAG_AUTOSAVE = 1, FLAG_SAVE_ALL = 2;

    private static volatile long started;
    private static volatile boolean inTick;
    private static volatile Thread serverThread;
    private static Thread watchdog;
    private static boolean recording;
    private static int size, capacity;
    private static long[] tick, work, vanilla, kingdoms, period;
    private static int[] flags;
    private static long previousStart;
    private static int pendingFlags;
    private static final MethodHandle KINGDOMS_TICK = kingdomsTick();

    private static MethodHandle kingdomsTick() {
        try {
            Class<?> timing = Class.forName("dev.otectus.mcakingdoms.perf.KingdomsTiming");
            return MethodHandles.publicLookup().findStatic(timing, "tickNanosSoFar", MethodType.methodType(long.class));
        } catch (ReflectiveOperationException | LinkageError absent) {
            return null;
        }
    }

    static boolean kingdomsTimingPresent() {
        return KINGDOMS_TICK != null;
    }

    static void begin(int ticks) {
        capacity = ticks;
        size = 0;
        tick = new long[ticks];
        work = new long[ticks];
        vanilla = new long[ticks];
        kingdoms = new long[ticks];
        period = new long[ticks];
        flags = new int[ticks];
        recording = true;
    }

    static boolean full() {
        return size >= capacity;
    }

    /** Marks the tick being run as containing a requested save. */
    static void flag(int flag) {
        pendingFlags |= flag;
    }

    static void end(Path csv) throws IOException {
        recording = false;
        Files.createDirectories(csv.getParent());
        try (Writer out = Files.newBufferedWriter(csv, StandardCharsets.UTF_8)) {
            out.write("tick,work_ns,vanilla_ns,kingdoms_ns,period_ns,flags\n");
            for (int i = 0; i < size; i++)
                out.write(tick[i] + "," + work[i] + "," + vanilla[i] + "," + kingdoms[i] + "," + period[i] + "," + flags[i] + "\n");
        }
    }

    /**
     * Records where the server thread is when a tick has run for more than 3 s (and again past 10 s), so a stall can be
     * told apart: Kingdoms code, vanilla work, or a pause of the whole process. One check per 250 ms on its own thread.
     */
    private static void watch() {
        if (watchdog != null) return;
        watchdog = new Thread(() -> {
            long reported = -1;
            int level = 0;
            while (true) {
                try { Thread.sleep(250); } catch (InterruptedException stop) { return; }
                Thread server = serverThread;
                if (!inTick || server == null) { level = 0; continue; }
                long tickStart = started;
                long running = (System.nanoTime() - tickStart) / 1_000_000;
                if (tickStart != reported) { reported = tickStart; level = 0; }
                if ((level == 0 && running > 3_000) || (level == 1 && running > 10_000)) {
                    level++;
                    StringBuilder stack = new StringBuilder();
                    StackTraceElement[] frames = server.getStackTrace();
                    for (int i = 0; i < Math.min(80, frames.length); i++) stack.append("\n\tat ").append(frames[i]);
                    long after = (System.nanoTime() - tickStart) / 1_000_000;
                    com.mojang.logging.LogUtils.getLogger().warn("kdbench: STALL tick running {} ms (stack taken at {} ms), server thread state {}:{}", running, after, server.getState(), stack);
                }
            }
        }, "kdbench stall watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void start(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START) return;
        long now = System.nanoTime();
        started = now;
        inTick = true;
        if (serverThread == null) { serverThread = Thread.currentThread(); watch(); }
        if (recording && size < capacity && previousStart != 0) period[size] = now - previousStart;
        previousStart = now;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void end(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        long now = System.nanoTime();
        inTick = false;
        MinecraftServer server = event.getServer();
        int f = pendingFlags;
        pendingFlags = 0;
        if (server.getTickCount() % 6000 == 0) f |= FLAG_AUTOSAVE;
        if (!recording || size >= capacity) return;
        tick[size] = server.getTickCount();
        work[size] = now - started;
        vanilla[size] = server.tickTimes[server.getTickCount() % 100];
        long k = -1;
        if (KINGDOMS_TICK != null) {
            try { k = (long) KINGDOMS_TICK.invokeExact(); } catch (Throwable ignored) { k = -1; }
        }
        kingdoms[size] = k;
        flags[size] = f;
        size++;
    }
}
