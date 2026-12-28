package dev.otectus.mcakingdoms.realm;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import dev.otectus.mcakingdoms.config.ConfigEnumCanonicalizer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link RealmConfig#SPEC} enum values canonicalize cleanly to their constant names for
 * config editors (placed under {@code realm/} so {@code standaloneTest} excludes it).
 */
class RealmConfigEnumCanonicalizationTest {

    @Test
    void realmConfigEnumsCanonicalizeAndStayIdempotent() {
        CommentedConfig data = CommentedConfig.inMemory();
        RealmConfig.SPEC.correct(data);
        assertInstanceOf(RealmConfig.PoliticalStart.class, data.get("startup.politicalStart"));
        assertInstanceOf(RealmConfig.CurrencyProvider.class, data.get("economy.currencyProvider"));
        assertInstanceOf(RealmConfig.NpcFoodPurchases.class, data.get("economy.npcFoodPurchases"));
        assertInstanceOf(RealmConfig.QuarryMode.class, data.get("production.quarryMode"));
        assertInstanceOf(RealmConfig.FieldMode.class, data.get("production.fieldMode"));
        assertInstanceOf(RealmConfig.TargetPlayers.class, data.get("rulers.targetPlayers"));

        assertEquals(6, ConfigEnumCanonicalizer.canonicalizeEnumValues(RealmConfig.SPEC.getSpec(), data));
        assertEquals("INDEPENDENT", data.get("startup.politicalStart"));
        assertEquals("AUTO", data.get("economy.currencyProvider"));
        assertEquals("ASK", data.get("economy.npcFoodPurchases"));
        assertEquals("NATURAL", data.get("production.quarryMode"));
        assertEquals("VILLAGE", data.get("production.fieldMode"));
        assertEquals("PROVOKED", data.get("rulers.targetPlayers"));
        assertTrue(findEnumInstances(data, "").isEmpty());
        assertTrue(RealmConfig.SPEC.isCorrect(data));
        assertEquals(0, ConfigEnumCanonicalizer.canonicalizeEnumValues(RealmConfig.SPEC.getSpec(), data));

        data.set("startup.politicalStart", RealmConfig.PoliticalStart.LEGACY_KINGDOMS);
        data.set("economy.currencyProvider", "numismatic_overhaul");
        assertEquals(2, ConfigEnumCanonicalizer.canonicalizeEnumValues(RealmConfig.SPEC.getSpec(), data));
        assertEquals("LEGACY_KINGDOMS", data.get("startup.politicalStart"));
        assertEquals("NUMISMATIC_OVERHAUL", data.get("economy.currencyProvider"));
    }

    private static List<String> findEnumInstances(Config config, String prefix) {
        List<String> found = new ArrayList<>();
        for (Config.Entry entry : config.entrySet()) {
            String path = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            Object value = entry.getValue();
            if (value instanceof Config child) {
                found.addAll(findEnumInstances(child, path));
            } else if (value instanceof Enum<?>) {
                found.add(path);
            }
        }
        return found;
    }
}
