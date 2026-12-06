package dev.otectus.mcakingdoms.persistence;

import dev.otectus.mcakingdoms.perf.KingdomsTiming;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class Update042PersistenceAndTimingTest {
    private static final class TestStore extends DurableSavedData {
        @Override
        public CompoundTag save(CompoundTag tag) {
            tag.putInt("v", 1);
            return tag;
        }
    }

    @Test
    void bucketCeilingNeverOverflowsSignBitAndIsMonotonic() {
        long prev = 0;
        for (int i = 0; i < 256; i++) {
            long ceiling = KingdomsTiming.bucketCeiling(i);
            assertTrue(ceiling >= prev && ceiling >= 0, "bucket " + i + " ceiling must stay non-negative monotonic: " + ceiling);
            prev = ceiling;
        }
        assertEquals(0L, KingdomsTiming.bucketCeiling(0));
        assertEquals(3L, KingdomsTiming.bucketCeiling(4));
        assertEquals(3L, KingdomsTiming.bucketCeiling(7));
        for (int i = 251; i <= 255; i++) {
            assertEquals(Long.MAX_VALUE, KingdomsTiming.bucketCeiling(i), "bucket " + i + " must saturate to Long.MAX_VALUE");
        }
    }

    @Test
    void staleBackgroundFailureDoesNotReDirtyNewerDurableGeneration() {
        TestStore store = new TestStore();
        store.noteSubmitted(1L);
        store.markDurable(2L);
        store.setDirty(false);

        store.afterBackgroundWrite("test.dat", new StoreWriter.Result(Path.of("test.dat"), 1L, new IOException("stale")));
        assertFalse(store.isDirty(), "stale failed generation 1 must not re-dirty durable generation 2");

        store.noteSubmitted(3L);
        store.afterBackgroundWrite("test.dat", new StoreWriter.Result(Path.of("test.dat"), 3L, new IOException("current")));
        assertTrue(store.isDirty(), "current latest failed generation 3 must re-dirty store for retry");
    }

    @Test
    void storeWriterCompletesFuturesAndCallbacksAcrossStartAndStop() throws Exception {
        Path dir = Files.createTempDirectory("mcakingdoms-sw-test");
        Path file = dir.resolve("dummy.dat");
        CompoundTag root = new CompoundTag();
        AtomicBoolean bgCallbackRan = new AtomicBoolean();
        AtomicBoolean inlineCallbackRan = new AtomicBoolean();
        try {
            StoreWriter.start();
            long gen = StoreWriter.submit(file, root, result -> bgCallbackRan.set(result.ok()));
            assertTrue(gen > 0);
            StoreWriter.flush(file);
            StoreWriter.stop();
            assertTrue(bgCallbackRan.get(), "background write callback must run when server stops");

            long inlineGen = StoreWriter.submit(file, root, result -> inlineCallbackRan.set(result.ok()));
            assertTrue(inlineGen > 0);
            assertTrue(inlineCallbackRan.get(), "post-stop inline fallback write must deliver callback");
        } finally {
            StoreWriter.stop();
            try (var files = Files.list(dir)) {
                files.forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                    }
                });
            }
            Files.deleteIfExists(dir);
        }
    }
}
