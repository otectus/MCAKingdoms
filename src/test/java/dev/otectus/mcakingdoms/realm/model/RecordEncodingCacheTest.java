package dev.otectus.mcakingdoms.realm.model;

import com.google.gson.GsonBuilder;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.4.1: the realm file is byte-for-byte what plain Gson writes, whether history records are encoded fresh or from the
 * cache: after records are added, trimmed at their bound, applied, and after a rollback replaces every instance.
 */
class RecordEncodingCacheTest {
    private static String plain(RealmState s) {
        return new GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues().create().toJson(s);
    }

    private static void edit(RealmState s, int i) {
        var e = new Society.WorldEdit();
        e.id = UUID.nameUUIDFromBytes(("edit" + i).getBytes());
        e.site = UUID.nameUUIDFromBytes(("site" + i % 7).getBytes());
        e.dimension = i % 3 == 0 ? "minecraft:the_nether" : "minecraft:overworld";
        e.pos = (long) i * 31 - 500;
        e.expected = "minecraft:wheat";
        e.replacement = i % 2 == 0 ? "replant" : "minecraft:air";
        e.at = i;
        s.worldEdits.put(e.id, e);
    }

    @Test void cachedEncodingEqualsPlainGsonThroughChanges() {
        RealmState s = new RealmState();
        UUID realm = UUID.randomUUID();
        for (int i = 0; i < 500; i++) {
            s.clock = i;
            s.record(realm, Economy.LedgerKind.values()[i % Economy.LedgerKind.values().length], "store:\"quoted\" <" + i + ">", "caravan:ü" + i,
                    List.of(Stack.of("minecraft:bread", 1 + i % 9), new Stack("minecraft:iron_hoe", "{Damage:" + i + "}", 1, 1, 250)), i * 3L, "mcakingdoms:emerald", UUID.randomUUID(), "note \\ & = " + i);
            edit(s, i);
        }
        assertEquals(plain(s), s.toJson(), "first encoding differs from Gson");
        assertEquals(plain(s), s.toJson(), "encoding from the cache differs from Gson");
        // History moves on: new entries, the oldest trimmed, edits applied, other fields changed.
        for (int i = 500; i < 700; i++) { s.record(realm, Economy.LedgerKind.TAX, "a", "b", List.of(), i, "", null, ""); edit(s, i); }
        while (s.ledger.size() > 400) s.ledger.remove(0);
        s.worldEdits.values().removeIf(e -> e.at % 5 == 0);
        s.cursors.put("x", 9L);
        s.clock = 12345;
        assertEquals(plain(s), s.toJson(), "encoding after changes differs from Gson");
        // A rollback replaces every record with new instances: none may reuse a stale encoding.
        RealmState restored = RealmState.fromJson(s.toJson());
        assertEquals(plain(restored), restored.toJson());
        assertEquals(s.toJson(), restored.toJson(), "a round trip changed the model");
    }

    @Test void aMatureRealmFileRoundTripsUnchanged() throws Exception {
        Path sample = Path.of(System.getProperty("mcakingdoms.realmSample", "/nonexistent"));
        if (!Files.isRegularFile(sample)) return; // optional: a JSON extracted from a benchmark fixture
        RealmState s = RealmState.fromJson(Files.readString(sample));
        assertEquals(plain(s), s.toJson());
        assertEquals(plain(s), s.toJson());
    }
}
