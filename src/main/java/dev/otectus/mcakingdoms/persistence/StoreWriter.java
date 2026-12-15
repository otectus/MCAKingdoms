package dev.otectus.mcakingdoms.persistence;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * The one writer of MCA: Kingdoms store files (0.4.1). Compressing a store, forcing it to disk and replacing the file
 * ({@link AtomicSavedDataWriter#writeRoot}) run on a single background thread instead of the server thread; the data
 * written is a complete tag encoded on the server thread before it is queued, so it is a consistent snapshot.
 * <ul>
 *   <li>Writes of one file happen in the order they were queued. A queued write that has not started is replaced by a
 *   newer write of the same file (the newer snapshot contains everything the older one did); both callers learn the
 *   outcome of the write that happened. So the queue holds at most one waiting write per file.</li>
 *   <li>{@link #writeAndWait} queues behind any earlier write of the file and blocks until its own write is done,
 *   rethrowing its failure: callers that promise "on disk when this returns" keep that promise and never overtake an
 *   earlier queued write.</li>
 *   <li>{@link #submit} returns at once; its callback runs on the server thread ({@link #drainCompletions}, called
 *   every tick) with the outcome. Failures are also recorded for Server health by the atomic writer.</li>
 *   <li>{@link #flushAll} waits for every queued write (server stop).</li>
 * </ul>
 * Without a running server (unit tests, tools) and on the writer thread itself, writes happen inline.
 */
public final class StoreWriter {
    private StoreWriter() {
    }

    /** The outcome of one write: {@code failure} is null when the file is on disk. */
    public record Result(Path file, long generation, IOException failure) {
        public boolean ok() {
            return failure == null;
        }
    }

    private static final class Job {
        final Path file;
        CompoundTag root;
        long generation;
        final List<Consumer<Result>> callbacks = new ArrayList<>();
        final CompletableFuture<Result> done = new CompletableFuture<>();

        Job(Path file, CompoundTag root, long generation) {
            this.file = file;
            this.root = root;
            this.generation = generation;
        }
    }

    private static final Object LOCK = new Object();
    private static final ArrayDeque<Job> QUEUE = new ArrayDeque<>();
    private static final Map<Path, Job> WAITING = new HashMap<>();
    private static final Map<Path, Long> GENERATIONS = new HashMap<>();
    private static final ConcurrentLinkedQueue<Runnable> COMPLETIONS = new ConcurrentLinkedQueue<>();
    private static Thread worker;
    private static Job running;
    private static volatile boolean enabled;

    /** Starts background writing (server start); until then, and after {@link #stop}, every write is inline. */
    public static void start() {
        synchronized (LOCK) {
            enabled = true;
        }
    }

    /** Waits for every queued write, then writes inline again (server stopped). */
    public static void stop() {
        flushAll(TimeUnit.MINUTES.toMillis(5));
        synchronized (LOCK) {
            enabled = false;
            GENERATIONS.clear();
        }
        drainCompletions();
    }

    /**
     * Queues a write of {@code root} (a complete saved-data root) to {@code file}; {@code callback} runs on the server
     * thread once it is done. Returns the write's generation for this file (later writes have higher generations).
     */
    public static long submit(Path file, CompoundTag root, Consumer<Result> callback) {
        Path key = file.toAbsolutePath().normalize();
        Job job;
        synchronized (LOCK) {
            long generation = GENERATIONS.merge(key, 1L, Long::sum);
            if (!enabled || Thread.currentThread() == worker) {
                job = new Job(key, root, generation);
            } else {
                Job waiting = WAITING.get(key);
                if (waiting != null) {
                    waiting.root = root;
                    waiting.generation = generation;
                    if (callback != null) waiting.callbacks.add(callback);
                    return generation;
                }
                job = new Job(key, root, generation);
                if (callback != null) job.callbacks.add(callback);
                WAITING.put(key, job);
                QUEUE.addLast(job);
                ensureWorker();
                LOCK.notifyAll();
                return generation;
            }
        }
        Result result = write(job);
        if (callback != null) callback.accept(result);
        return job.generation;
    }

    /** Writes {@code root} to {@code file} behind any queued write of it and waits; throws the write's failure. */
    public static void writeAndWait(Path file, CompoundTag root) throws IOException {
        Path key = file.toAbsolutePath().normalize();
        CompletableFuture<Result> done;
        synchronized (LOCK) {
            if (!enabled || Thread.currentThread() == worker) {
                done = null;
            } else {
                long generation = GENERATIONS.merge(key, 1L, Long::sum);
                Job waiting = WAITING.get(key);
                if (waiting != null) {
                    waiting.root = root;
                    waiting.generation = generation;
                    done = waiting.done;
                } else {
                    Job job = new Job(key, root, generation);
                    WAITING.put(key, job);
                    QUEUE.addLast(job);
                    ensureWorker();
                    LOCK.notifyAll();
                    done = job.done;
                }
            }
        }
        if (done == null) {
            AtomicSavedDataWriter.writeRootNow(key.toFile(), root);
            return;
        }
        Result result;
        try {
            result = done.get();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while waiting for " + key.getFileName(), interrupted);
        } catch (ExecutionException failure) {
            throw new IOException(failure.getCause());
        }
        if (!result.ok()) throw result.failure();
    }

    /** Waits until no write of {@code file} is queued or running. */
    public static void flush(Path file) {
        Path key = file.toAbsolutePath().normalize();
        while (true) {
            CompletableFuture<Result> pending;
            synchronized (LOCK) {
                Job waiting = WAITING.get(key);
                pending = waiting != null ? waiting.done : running != null && running.file.equals(key) ? running.done : null;
            }
            if (pending == null) return;
            try {
                pending.get();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException ignored) {
                // The outcome reaches the callbacks; flushing only waits.
            }
        }
    }

    /** Waits up to {@code millis} for every queued write; logs what is still pending after that. */
    public static void flushAll(long millis) {
        long deadline = System.currentTimeMillis() + millis;
        while (true) {
            CompletableFuture<Result> pending;
            synchronized (LOCK) {
                pending = running != null ? running.done : QUEUE.isEmpty() ? null : QUEUE.peekFirst().done;
            }
            if (pending == null) return;
            long left = deadline - System.currentTimeMillis();
            try {
                pending.get(Math.max(1, left), TimeUnit.MILLISECONDS);
            } catch (TimeoutException late) {
                LogUtils.getLogger().error("[MCA: Kingdoms] Store writes still pending after {} ms; they continue in the background", millis);
                return;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException ignored) {
                // Recorded by the callbacks.
            }
        }
    }

    private static volatile long flushSaves;

    /**
     * A save that flushes has finished queuing its stores ({@code FlushSaveMixin}): wait until every queued store write is
     * on disk and apply the outcomes, so the files are complete when the save returns.
     */
    public static void flushSave() {
        flushAll(TimeUnit.MINUTES.toMillis(5));
        drainCompletions();
        if (flushSaves++ == 0) LogUtils.getLogger().info("[MCA: Kingdoms] Saves that flush wait for queued store writes");
    }

    /** Saves that flushed and waited for the store writer since start, for tests. */
    public static long flushSaves() {
        return flushSaves;
    }

    /** Writes queued or running, for diagnostics. */
    public static int pending() {
        synchronized (LOCK) {
            return QUEUE.size() + (running == null ? 0 : 1);
        }
    }

    /** Runs the callbacks of finished writes on the calling (server) thread, in the order the writes finished. */
    public static void drainCompletions() {
        Runnable next;
        while ((next = COMPLETIONS.poll()) != null) {
            try {
                next.run();
            } catch (RuntimeException failure) {
                LogUtils.getLogger().error("[MCA: Kingdoms] A store write callback failed", failure);
            }
        }
    }

    private static void ensureWorker() {
        if (worker != null && worker.isAlive()) return;
        worker = new Thread(StoreWriter::loop, "MCA: Kingdoms store writer");
        worker.setDaemon(true);
        worker.start();
    }

    private static void loop() {
        while (true) {
            Job job;
            synchronized (LOCK) {
                while (QUEUE.isEmpty()) {
                    try {
                        LOCK.wait();
                    } catch (InterruptedException interrupted) {
                        return;
                    }
                }
                job = QUEUE.pollFirst();
                WAITING.remove(job.file, job);
                running = job;
            }
            Result result = write(job);
            synchronized (LOCK) {
                for (Consumer<Result> callback : List.copyOf(job.callbacks)) {
                    COMPLETIONS.add(() -> callback.accept(result));
                }
                running = null;
                job.done.complete(result);
            }
        }
    }

    private static Result write(Job job) {
        long started = System.nanoTime();
        try {
            AtomicSavedDataWriter.writeRootNow(job.file.toFile(), job.root);
            if (Thread.currentThread() == worker) dev.otectus.mcakingdoms.perf.KingdomsTiming.background(System.nanoTime() - started, job.file.toFile().length());
            return new Result(job.file, job.generation, null);
        } catch (IOException failure) {
            return new Result(job.file, job.generation, failure);
        } catch (RuntimeException failure) {
            return new Result(job.file, job.generation, new IOException(failure));
        }
    }
}
