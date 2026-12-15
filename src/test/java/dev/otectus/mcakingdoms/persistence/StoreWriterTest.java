package dev.otectus.mcakingdoms.persistence;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.4.1: store files are written by one background writer. Writes of a file happen in order and never overtake one
 * another; a queued write is replaced by a newer one of the same file (both callers learn its outcome); a synchronous
 * write waits behind earlier queued writes and throws its own failure; failures reach the callbacks on the draining
 * (server) thread; flushing waits for everything.
 */
class StoreWriterTest {
    @TempDir Path folder;

    @BeforeEach void start() { net.minecraft.SharedConstants.tryDetectVersion(); AtomicSavedDataWriter.newSession(); StoreWriter.start(); }
    @AfterEach void stop() { AtomicSavedDataWriter.mover = AtomicSavedDataWriter.ATOMIC; StoreWriter.stop(); AtomicSavedDataWriter.newSession(); }

    private static CompoundTag root(int value) { CompoundTag tag = new CompoundTag(); tag.putInt("Value", value); return AtomicSavedDataWriter.root(tag); }
    private static int read(File file) throws IOException { return NbtIo.readCompressed(file.toPath(), net.minecraft.nbt.NbtAccounter.unlimitedHeap()).getCompound("data").getInt("Value"); }

    /** Holds the writer inside its next move until released, so tests can queue behind a running write. */
    private static CountDownLatch blockNextMove(CountDownLatch entered) {
        CountDownLatch release = new CountDownLatch(1);
        AtomicSavedDataWriter.mover = (from, to) -> {
            entered.countDown();
            try { release.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            AtomicSavedDataWriter.mover = AtomicSavedDataWriter.ATOMIC;
            AtomicSavedDataWriter.ATOMIC.move(from, to);
        };
        return release;
    }

    @Test void queuedWritesOfAFileHappenInOrderAndTheNewestWins() throws Exception {
        Path store = folder.resolve("mcakingdoms_order.dat");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = blockNextMove(entered);
        List<String> outcomes = Collections.synchronizedList(new ArrayList<>());
        long first = StoreWriter.submit(store, root(1), r -> outcomes.add("1:" + r.generation() + ":" + r.ok()));
        assertTrue(entered.await(10, TimeUnit.SECONDS), "the first write never started");
        long second = StoreWriter.submit(store, root(2), r -> outcomes.add("2:" + r.generation() + ":" + r.ok()));
        long third = StoreWriter.submit(store, root(3), r -> outcomes.add("3:" + r.generation() + ":" + r.ok()));
        assertTrue(first < second && second < third, "generations must increase");
        release.countDown();
        StoreWriter.flush(store);
        StoreWriter.drainCompletions();
        assertEquals(3, read(store.toFile()), "the newest queued snapshot must be the one on disk");
        assertEquals(List.of("1:" + first + ":true", "2:" + third + ":true", "3:" + third + ":true"), outcomes,
                "the replaced queued write must report the write that contains it");
    }

    @Test void aSynchronousWriteWaitsBehindAQueuedOneAndIsNeverOvertaken() throws Exception {
        Path store = folder.resolve("mcakingdoms_sync.dat");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = blockNextMove(entered);
        StoreWriter.submit(store, root(1), null);
        assertTrue(entered.await(10, TimeUnit.SECONDS));
        Thread releaser = new Thread(() -> { try { Thread.sleep(200); } catch (InterruptedException ignored) { } release.countDown(); });
        releaser.start();
        AtomicSavedDataWriter.writeRoot(store.toFile(), root(2));
        assertEquals(2, read(store.toFile()), "the synchronous write returned before it was on disk, or was overtaken");
        StoreWriter.flush(store);
        assertEquals(2, read(store.toFile()), "an older queued write replaced a newer synchronous one");
    }

    @Test void failuresReachTheCallbackOnTheDrainingThreadAndTheSynchronousCaller() throws Exception {
        Path store = folder.resolve("mcakingdoms_fail.dat");
        AtomicSavedDataWriter.writeRoot(store.toFile(), root(1));
        AtomicSavedDataWriter.mover = (from, to) -> { throw new IOException("disk full"); };
        List<StoreWriter.Result> outcomes = new ArrayList<>();
        StoreWriter.submit(store, root(2), outcomes::add);
        StoreWriter.flush(store);
        assertTrue(outcomes.isEmpty(), "a callback ran on the writer thread instead of the draining thread");
        StoreWriter.drainCompletions();
        assertEquals(1, outcomes.size());
        assertFalse(outcomes.get(0).ok());
        assertEquals(1, read(store.toFile()), "a failed write touched the previous file");
        assertThrows(IOException.class, () -> AtomicSavedDataWriter.writeRoot(store.toFile(), root(3)));
        assertEquals(1, read(store.toFile()));
        assertTrue(AtomicSavedDataWriter.failures().stream().anyMatch(f -> f.store().equals(store.getFileName().toString())), "the failure was not reported");
    }

    @Test void differentFilesAreIndependentAndFlushAllWaitsForEveryone() throws Exception {
        for (int i = 0; i < 20; i++) StoreWriter.submit(folder.resolve("mcakingdoms_" + i + ".dat"), root(i), null);
        StoreWriter.flushAll(10_000);
        assertEquals(0, StoreWriter.pending());
        for (int i = 0; i < 20; i++) assertEquals(i, read(folder.resolve("mcakingdoms_" + i + ".dat").toFile()));
    }

    @Test void withoutARunningServerWritesAreInline() throws Exception {
        StoreWriter.stop();
        Path store = folder.resolve("mcakingdoms_inline.dat");
        List<StoreWriter.Result> outcomes = new ArrayList<>();
        StoreWriter.submit(store, root(7), outcomes::add);
        assertEquals(1, outcomes.size(), "an inline write must report before submit returns");
        assertEquals(7, read(store.toFile()));
    }
}
