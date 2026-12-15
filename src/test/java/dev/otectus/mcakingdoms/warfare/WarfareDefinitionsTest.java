package dev.otectus.mcakingdoms.warfare;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.data.ReloadReport;
import dev.otectus.mcakingdoms.testsupport.ExamplePack;
import dev.otectus.mcakingdoms.testsupport.MemoryResources;
import dev.otectus.mcakingdoms.warfare.data.WarfareDefinitions;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class WarfareDefinitionsTest {
    @BeforeEach
    void resetReloadState() {
        ReloadReport.reset();
        WarfareDefinitions.INSTANCE.clear();
    }

    private static Map<String, Map<ResourceLocation, JsonElement>> loadBundled() throws IOException {
        Path root = Path.of("src/main/resources/data/mcakingdoms/mcakingdoms_warfare");
        Map<String, Map<ResourceLocation, JsonElement>> out = new LinkedHashMap<>();
        for (String family : WarfareDefinitions.FAMILIES) {
            Path dir = root.resolve(family);
            Map<ResourceLocation, JsonElement> found = new TreeMap<>();
            if (Files.isDirectory(dir)) {
                try (var stream = Files.walk(dir)) {
                    for (Path file : stream.filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                        String rel = dir.relativize(file).toString().replace('\\', '/');
                        String name = rel.substring(0, rel.length() - 5);
                        found.put(ResourceLocation.tryParse("mcakingdoms:" + name),
                                JsonParser.parseString(Files.readString(file)));
                    }
                }
            }
            out.put(family, found);
        }
        return out;
    }

    @Test
    void bundledNativeWarfareDefinitionsMeetContentFloorWithoutProblems() throws IOException {
        List<String> problems = new ArrayList<>();
        WarfareDefinitions.Snapshot snapshot = WarfareDefinitions.parse(loadBundled(), Map.of(), problems);
        assertEquals(List.of(), problems);
        assertTrue(snapshot.unitRoles().size() >= 9, "Expected >=9 unit roles, got " + snapshot.unitRoles().size());
        assertTrue(snapshot.doctrines().size() >= 6, "Expected >=6 doctrines, got " + snapshot.doctrines().size());
        assertTrue(snapshot.aims().size() >= 8, "Expected >=8 aims covering all 8 goal families, got " + snapshot.aims().size());
        assertTrue(snapshot.civilizationProfiles().size() >= 7, "Expected >=7 profiles (6 kingdoms + default), got " + snapshot.civilizationProfiles().size());
        assertTrue(snapshot.extras().getOrDefault("formations", Map.of()).size() >= 5);
        assertTrue(snapshot.extras().getOrDefault("drills", Map.of()).size() >= 3);
        assertTrue(snapshot.extras().getOrDefault("site_functions", Map.of()).size() >= 9);
        assertTrue(snapshot.extras().getOrDefault("service_templates", Map.of()).size() >= 16);
        assertTrue(snapshot.extras().getOrDefault("siege_layouts", Map.of()).size() >= 3);
        assertFalse(snapshot.extras().getOrDefault("chronicle_templates", Map.of()).isEmpty());
        assertNotEquals("empty", snapshot.rulesetHash());
    }

    @Test
    void invalidSchemaOrRangeIsRejectedAndLegacyMilitaryDoctrinesMapAsFallback() throws IOException {
        Map<String, Map<ResourceLocation, JsonElement>> files = loadBundled();
        Map<ResourceLocation, JsonElement> mut = new LinkedHashMap<>(files.get("unit_roles"));
        mut.put(ResourceLocation.tryParse("badpack:broken_role"),
                JsonParser.parseString("{\"schema\":2,\"role\":\"broken\",\"tier\":1,\"food_per_day\":2.0,\"wage_per_day\":1,\"combat_power\":10}"));
        files.put("unit_roles", mut);

        List<String> problems = new ArrayList<>();
        Map<ResourceLocation, JsonElement> legacy = Map.of(
                Objects.requireNonNull(ResourceLocation.tryParse("legacypack:cautious")),
                JsonParser.parseString("{\"weights\":{\"risk_aversion\":90},\"spareCivilians\":true}"));

        WarfareDefinitions.Snapshot parsed = WarfareDefinitions.parse(files, legacy, problems);
        assertFalse(problems.isEmpty());
        assertTrue(problems.get(0).contains("unsupported schema 2"), problems.toString());
        assertTrue(parsed.doctrines().containsKey(ResourceLocation.tryParse("legacypack:cautious")));
        assertTrue(parsed.doctrines().get(ResourceLocation.tryParse("legacypack:cautious")).mappedFromLegacy());
    }

    @Test
    void examplePackLoadsAndInvalidMidWarReloadRetainsLastGoodSnapshotAndActiveStakesA18() {
        // 1. Valid example pack reload establishes active snapshot
        ReloadReport.Attempt validAttempt = WarfareDefinitions.INSTANCE.reloadSync(MemoryResources.withExamplePack());
        assertEquals(ReloadReport.State.ACCEPTED, validAttempt.state());
        WarfareDefinitions.Snapshot committed = WarfareDefinitions.active();
        assertTrue(committed.aims().containsKey(ResourceLocation.tryParse("example:ford_relief")));
        assertTrue(committed.doctrines().containsKey(ResourceLocation.tryParse("example:harbor_escort")));
        String priorHash = committed.rulesetHash();

        // 2. Establish an active war with frozen stakes & goal
        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState s = b.state();
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(s, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1200L, 168_000L, false);
        var activeWarBefore = s.wars.get(warId);
        assertNotNull(activeWarBefore);

        // 3. Invalid mid-war reload must fail cleanly, preserve last good snapshot, and keep active war stakes unchanged
        var invalidCases = ExamplePack.invalid("warfare");
        assertFalse(invalidCases.isEmpty());
        for (ExamplePack.Case invalid : invalidCases) {
            ReloadReport.Attempt rejected = WarfareDefinitions.INSTANCE.reloadSync(invalid.resources());
            assertEquals(ReloadReport.State.PARTIAL, rejected.state());
            assertEquals(priorHash, WarfareDefinitions.active().rulesetHash(),
                    "Failed reload must preserve last-good committed warfare ruleset");
            assertSame(committed, WarfareDefinitions.active());
            String diagnostic = ReloadReport.describe(Optional.of(rejected), null).stream()
                    .map(Component::getString)
                    .collect(Collectors.joining("\n"));
            for (String expected : invalid.expected()) {
                assertTrue(diagnostic.contains(expected),
                        invalid.name() + ": expected '" + expected + "' in:\n" + diagnostic);
            }
        }
        assertEquals(activeWarBefore, s.wars.get(warId), "Active war stakes/goal must remain frozen across failed reload");

        // 4. Policy precedence & mid-siege safety hold verification
        var ambiguous = WarfareConfig.Presets.resolveEffectivePolicy(
                false, true, false, WarfareConfig.Presets.WarfarePreset.FRONTIER, false, false, true);
        assertEquals(WarfareConfig.Presets.WarfarePreset.PEACEFUL, ambiguous.preset());
        assertFalse(ambiguous.nativeWarfareActive());
        assertTrue(ambiguous.diagnostics().contains("warfare.mcakingdoms.config.ambiguous_upgrade"));

        var vetoedPvp = WarfareConfig.Presets.resolveEffectivePolicy(
                false, false, true, WarfareConfig.Presets.WarfarePreset.FRONTIER, false, false, false);
        assertFalse(vetoedPvp.pvpAllowed());
    }
}
