package dev.otectus.mcakingdoms.compat.recruits;

import net.minecraft.world.level.saveddata.SavedData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies MK-014 fixes: named storage reflection under multi-Map mods and null-safe SavedData cache flushing. */
class RecruitsTransferAuditTest {

    static final class MultiMapStorageStub {
        @SuppressWarnings("unused")
        private final Map<String, Object> modAddedMetricsMap = Map.of("other", 1);
        private final Map<String, Object> cache = Map.of("expected", 42);
    }

    @Test
    void namedReflectionResolvesStorageFieldEvenWithExtraMapFields() {
        MultiMapStorageStub stub = new MultiMapStorageStub();
        Object found = RecruitsTransfer.resolveField(stub, MultiMapStorageStub.class, Map.class, true, "cache", "f_78144_");
        assertSame(stub.cache, found);
    }

    @Test
    void flushFilteredCacheSkipsNullSavedDataEntriesWithoutNpe(@TempDir Path tempDir) {
        Map<String, SavedData> cache = new LinkedHashMap<>();
        cache.put("recruitsGroups", null);
        cache.put("scoreboard", null);
        cache.put("unrelated", null);
        assertDoesNotThrow(() -> assertEquals(0, RecruitsTransfer.flushFilteredCache(cache, tempDir)));
    }
}
