package dev.otectus.mcakingdoms.realm;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.realm.model.Society;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** The shipped and example Living Realms definitions load through the real parser; invalid ones fail with a precise reason. */
class RealmDefinitionsTest {
    static Map<String, Map<ResourceLocation, JsonElement>> read(Path... dataRoots) throws IOException {
        Map<String, Map<ResourceLocation, JsonElement>> files = new LinkedHashMap<>();
        for (String family : RealmDefinitions.FAMILIES) files.put(family, new TreeMap<>());
        for (Path data : dataRoots) {
            if (!Files.isDirectory(data)) continue;
            try (Stream<Path> namespaces = Files.list(data)) {
                for (Path ns : namespaces.toList()) {
                    Path root = ns.resolve(RealmDefinitions.ROOT);
                    for (String family : RealmDefinitions.FAMILIES) {
                        Path dir = root.resolve(family);
                        if (!Files.isDirectory(dir)) continue;
                        try (Stream<Path> json = Files.list(dir)) {
                            for (Path f : json.filter(p -> p.toString().endsWith(".json")).toList()) {
                                String name = f.getFileName().toString().replace(".json", "");
                                files.get(family).put(ResourceLocation.fromNamespaceAndPath(ns.getFileName().toString(), name), JsonParser.parseString(Files.readString(f)));
                            }
                        }
                    }
                }
            }
        }
        return files;
    }

    @Test
    void shippedDefinitionsLoadAndArePlayable() throws IOException {
        List<String> problems = new ArrayList<>();
        var snapshot = RealmDefinitions.parse(read(Path.of("src/realms/resources/data")), problems);
        assertTrue(problems.isEmpty(), problems.toString());
        assertTrue(snapshot.chains().size() >= 18, "every required chain family ships");
        Set<String> categories = new HashSet<>();
        snapshot.chains().values().forEach(c -> categories.add(c.category()));
        assertTrue(categories.containsAll(Set.of("food", "water", "timber", "stone", "metal", "tools", "equipment")), categories.toString());
        Set<Society.FacilityFunction> functions = EnumSet.noneOf(Society.FacilityFunction.class);
        snapshot.plans().values().forEach(p -> functions.add(p.function()));
        assertTrue(functions.containsAll(EnumSet.of(Society.FacilityFunction.HOUSING, Society.FacilityFunction.GRANARY, Society.FacilityFunction.WELL,
                Society.FacilityFunction.ARMORY, Society.FacilityFunction.DETENTION, Society.FacilityFunction.BARRACKS, Society.FacilityFunction.DEFENSE,
                Society.FacilityFunction.ADMINISTRATION, Society.FacilityFunction.CROSSING, Society.FacilityFunction.ROAD)), functions.toString());
        assertTrue(snapshot.plans().values().stream().anyMatch(p -> p.cultures().contains("*") && p.function() == Society.FacilityFunction.HOUSING), "a generic housing fallback");
        assertEquals(Set.of("relief", "balanced", "civic_works", "mobilization"), snapshot.presets().keySet().stream().map(ResourceLocation::getPath).collect(java.util.stream.Collectors.toSet()));
        assertEquals(5, snapshot.missions().size(), "all five covert operation families");
        for (var plan : snapshot.plans().values()) {
            var bill = plan.bill();
            assertFalse(bill.isEmpty(), plan.id() + " has a bill of materials");
            bill.forEach(st -> assertFalse(st.item.contains("[") , plan.id() + " bills items, not block states"));
        }
        var cottage = snapshot.plans().get(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "cottage"));
        long beds = cottage.bill().stream().filter(st -> st.item.equals("minecraft:red_bed")).mapToLong(st -> st.count).sum();
        assertEquals(2, beds, "a two-part bed is charged once");
    }

    @Test
    void examplePackLoadsAlongsideTheShippedContent() throws IOException {
        List<String> problems = new ArrayList<>();
        var snapshot = RealmDefinitions.parse(read(Path.of("src/realms/resources/data"), Path.of("examples/datapack/mcakingdoms-example/data")), problems);
        assertTrue(problems.isEmpty(), problems.toString());
        var seed = snapshot.seeds().get(ResourceLocation.fromNamespaceAndPath("example", "harbor_league"));
        assertNotNull(seed);
        assertEquals(24, seed.treasury());
        assertEquals("Saltmere", seed.capital());
        assertTrue(snapshot.roles().containsKey(dev.otectus.mcakingdoms.realm.model.Polity.Role.QUARTERMASTER));
        assertEquals(60L, snapshot.values().get("minecraft:lead"));
    }

    @Test
    void overlappingSeedSelectorsAreRefused() throws IOException {
        List<String> problems = new ArrayList<>();
        RealmDefinitions.parse(read(Path.of("examples/datapack/mcakingdoms-example/data"), Path.of("examples/datapack/invalid/realm_seed_overlap/data")), problems);
        var cases = dev.otectus.mcakingdoms.testsupport.ExamplePack.invalid("realms");
        assertEquals(1, cases.size());
        String expected = cases.get(0).expected().get(0);
        assertTrue(problems.stream().anyMatch(p -> p.contains(expected)), problems.toString());
    }

    @Test
    void unsafeOrEmptyContentIsRefused() {
        List<String> problems = new ArrayList<>();
        var plan = JsonParser.parseString("{\"schema\":1,\"function\":\"HOUSING\",\"palette\":{\"X\":\"minecraft:command_block\"},\"layers\":[[\"X\"]],\"functional\":[]}");
        var chain = JsonParser.parseString("{\"schema\":1,\"outputs\":[{\"item\":\"minecraft:diamond\",\"count\":1}]}");
        Map<String, Map<ResourceLocation, JsonElement>> files = new LinkedHashMap<>();
        for (String family : RealmDefinitions.FAMILIES) files.put(family, new TreeMap<>());
        files.get("building_plans").put(ResourceLocation.fromNamespaceAndPath("test", "bad"), plan);
        files.get("production_chains").put(ResourceLocation.fromNamespaceAndPath("test", "mint"), chain);
        RealmDefinitions.parse(files, problems);
        assertTrue(problems.stream().anyMatch(p -> p.contains("unsafe block")), problems.toString());
        assertTrue(problems.stream().anyMatch(p -> p.contains("nothing is produced from nothing")), problems.toString());
    }
}
