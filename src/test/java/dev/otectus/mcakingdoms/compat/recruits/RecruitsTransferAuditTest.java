package dev.otectus.mcakingdoms.compat.recruits;

import net.minecraft.world.level.saveddata.SavedData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies MK-014 fixes on MC 1.21.1: named storage reflection, EntityStorage->SimpleRegionStorage->IOWorker chain, and null-safe cache flush. */
class RecruitsTransferAuditTest {

    static final class MultiMapStorageStub {
        @SuppressWarnings("unused")
        private final Map<String, Object> modAddedMetricsMap = Map.of("other", 1);
        private final Map<String, Object> cache = Map.of("expected", 42);
    }

    static final class WorkerStub {
        @SuppressWarnings("unused")
        private final Map<String, Object> extraFastutilMetrics = Map.of();
        private final Map<String, Object> pendingWrites = Map.of("chunk", "pending");
    }

    static final class RegionStorageStub {
        private final WorkerStub worker;
        RegionStorageStub(WorkerStub worker) { this.worker = worker; }
    }

    static final class EntityStorage121Stub {
        private final RegionStorageStub simpleRegionStorage;
        EntityStorage121Stub(RegionStorageStub region) { this.simpleRegionStorage = region; }
    }

    @Test
    void namedReflectionResolvesStorageFieldEvenWithExtraMapFields() {
        MultiMapStorageStub stub = new MultiMapStorageStub();
        Object found = RecruitsTransfer.resolveField(stub, MultiMapStorageStub.class, Map.class, true, "cache");
        assertSame(stub.cache, found);
    }

    @Test
    void resolveStorageWorkerTraverses121SimpleRegionStorageChain() {
        WorkerStub worker = new WorkerStub();
        EntityStorage121Stub storage = new EntityStorage121Stub(new RegionStorageStub(worker));
        Object found = RecruitsTransfer.resolveStorageWorker(storage, EntityStorage121Stub.class, RegionStorageStub.class, WorkerStub.class);
        assertSame(worker, found);
        Object pending = RecruitsTransfer.resolveField(found, WorkerStub.class, Map.class, true, "pendingWrites");
        assertSame(worker.pendingWrites, pending);
    }

    @Test
    void flushFilteredCacheSkipsNullSavedDataEntriesWithoutNpe(@TempDir Path tempDir) {
        Map<String, SavedData> cache = new LinkedHashMap<>();
        cache.put("recruitsGroups", null);
        cache.put("scoreboard", null);
        cache.put("unrelated", null);
        assertDoesNotThrow(() -> assertEquals(0, RecruitsTransfer.flushFilteredCache(cache, tempDir, null)));
    }
}
