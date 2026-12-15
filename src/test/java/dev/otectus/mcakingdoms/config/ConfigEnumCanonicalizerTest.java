package dev.otectus.mcakingdoms.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.Config;
import dev.otectus.mcakingdoms.factions.config.FactionConfig;
import dev.otectus.mcakingdoms.integration.IntegrationConfig;
import dev.otectus.mcakingdoms.politics.PoliticalProviderVersions;
import dev.otectus.mcakingdoms.presentation.PresentationConfig;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import net.minecraftforge.common.ForgeConfigSpec;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies config enum normalization across core specs, {@link FactionConfig#RECEIPT_RETENTION_TICKS}
 * range type compatibility for Jupiter, and {@link PoliticalProviderVersions#TOWNSTEAD} inclusion
 * of {@code 0.8.1+1.20.1}.
 */
class ConfigEnumCanonicalizerTest {

    @Test
    void everyCoreConfigSpecCanonicalizesAllEnumsToConstantNames() {
        for (ForgeConfigSpec spec : List.of(
                McaKingdomsConfig.SPEC,
                IntegrationConfig.SPEC,
                WarfareConfig.SPEC,
                FactionConfig.SPEC,
                PresentationConfig.SPEC)) {
            CommentedConfig data = CommentedConfig.inMemory();
            spec.correct(data);
            assertTrue(ConfigEnumCanonicalizer.canonicalizeEnumValues(spec.getSpec(), data) > 0,
                    "expected at least one enum entry to canonicalize in " + spec);
            assertTrue(findEnumInstances(data, "").isEmpty());
            assertTrue(spec.isCorrect(data));
            assertEquals(0, ConfigEnumCanonicalizer.canonicalizeEnumValues(spec.getSpec(), data));
        }
    }

    @Test
    void enumInstancesAndCaseVariantsRewriteWhileOtherKeysStayUntouched() {
        CommentedConfig data = CommentedConfig.inMemory();
        PresentationConfig.SPEC.correct(data);
        ConfigEnumCanonicalizer.canonicalizeEnumValues(PresentationConfig.SPEC.getSpec(), data);

        data.set("tasks.openTo", "all_tasks");
        data.set("politics.notices", PresentationConfig.Notices.BANNER);
        data.set("entryOverlay.y", 72);

        assertEquals(2, ConfigEnumCanonicalizer.canonicalizeEnumValues(PresentationConfig.SPEC.getSpec(), data));
        assertEquals("ALL_TASKS", data.get("tasks.openTo"));
        assertEquals("BANNER", data.get("politics.notices"));
        assertEquals(72, (int) data.get("entryOverlay.y"));
    }

    @Test
    void receiptRetentionTicksUsesIntValueAndRetainsDefault() {
        assertInstanceOf(ForgeConfigSpec.IntValue.class, FactionConfig.RECEIPT_RETENTION_TICKS);
        CommentedConfig data = CommentedConfig.inMemory();
        FactionConfig.SPEC.correct(data);
        assertInstanceOf(Integer.class, data.get("reputationSync.receiptRetentionTicks"));
        assertEquals(12_096_000, (int) data.get("reputationSync.receiptRetentionTicks"));
    }

    @Test
    void townsteadValidatedVersionsInclude081() {
        List<String> versions = Arrays.asList(PoliticalProviderVersions.TOWNSTEAD.split(","));
        assertTrue(versions.contains("0.8.1+1.20.1"),
                "expected 0.8.1+1.20.1 in validated Townstead list: " + versions);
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
