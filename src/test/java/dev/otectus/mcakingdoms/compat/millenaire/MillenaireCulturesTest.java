package dev.otectus.mcakingdoms.compat.millenaire;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Millénaire culture-to-kingdom data pack format: parsing, refusal of a broken file without failing the rest, merge
 * order by priority, village types over cultures, the bundled defaults, and the reputation bridge's arithmetic.
 */
class MillenaireCulturesTest {
    static ResourceLocation id(String value) { return ResourceLocation.parse(value); }
    static JsonElement json(String text) { return JsonParser.parseString(text); }

    @Test void aFileParsesAndUnknownFieldsAreRefused() {
        var m = MillenaireCultures.parse(id("pack:a"), json("{\"schema\":1,\"priority\":3,\"cultures\":{\"millenaire:japanese\":\"mcakingdoms:shimaguni\"}}"));
        assertEquals(3, m.priority());
        assertEquals(id("mcakingdoms:shimaguni"), m.cultures().get(id("millenaire:japanese")));
        assertThrows(IllegalArgumentException.class, () -> MillenaireCultures.parse(id("pack:b"), json("{\"cultures\":{},\"colour\":1}")));
        assertThrows(IllegalArgumentException.class, () -> MillenaireCultures.parse(id("pack:c"), json("{\"schema\":2}")));
        assertThrows(IllegalArgumentException.class, () -> MillenaireCultures.parse(id("pack:d"), json("{\"cultures\":{\"Not An Id\":\"mcakingdoms:yew\"}}")));
        assertThrows(IllegalArgumentException.class, () -> MillenaireCultures.parse(id("pack:e"), json("[]")));
    }

    @Test void higherPriorityWinsABrokenFileIsSkippedAndTypesBeatCultures() {
        var files = new LinkedHashMap<ResourceLocation, JsonElement>();
        files.put(id("a:base"), json("{\"cultures\":{\"millenaire:norman\":\"mcakingdoms:serenum\",\"millenaire:mayan\":\"mcakingdoms:madera\"}}"));
        files.put(id("b:pack"), json("{\"priority\":10,\"cultures\":{\"millenaire:norman\":\"mcakingdoms:yew\"},\"village_types\":{\"millenaire:norman_fort\":\"mcakingdoms:lunari\"}}"));
        files.put(id("c:broken"), json("{\"cultures\":5}"));
        var merged = MillenaireCultures.merge(files);
        assertEquals(id("mcakingdoms:yew"), merged.cultures().get(id("millenaire:norman")));
        assertEquals(id("mcakingdoms:madera"), merged.cultures().get(id("millenaire:mayan")));
        assertEquals(1, merged.problems().size());
        assertTrue(merged.problems().get(0).startsWith("c:broken"));
        assertEquals(Optional.of(id("mcakingdoms:lunari")), merged.kingdom(id("millenaire:norman"), id("millenaire:norman_fort")));
        assertEquals(Optional.of(id("mcakingdoms:yew")), merged.kingdom(id("millenaire:norman"), id("millenaire:other")));
        assertEquals(Optional.empty(), merged.kingdom(id("millenaire:unknown"), null));
    }

    @Test void theBundledDefaultsMapEverySevenCulturesToBundledKingdoms() throws Exception {
        Path file = Path.of("src/main/resources/data/mcakingdoms/mcakingdoms_compat/millenaire_cultures/default.json");
        var merged = MillenaireCultures.merge(Map.of(id("mcakingdoms:default"), json(Files.readString(file))));
        assertTrue(merged.problems().isEmpty());
        assertEquals(Set.of("norman", "indian", "japanese", "mayan", "byzantines", "inuits", "seljuk"),
                merged.cultures().keySet().stream().map(ResourceLocation::getPath).collect(java.util.stream.Collectors.toSet()));
        assertEquals(id("mcakingdoms:shimaguni"), merged.cultures().get(id("millenaire:japanese")), "the handoff's example: Japanese → Shimaguni");
        for (var kingdom : merged.cultures().values())
            assertTrue(Files.exists(Path.of("src/main/resources/data/mcakingdoms/mcakingdoms/kingdoms/" + kingdom.getPath() + ".json")), kingdom + " is not bundled");
    }

    @Test void theBridgeScalesTowardZeroAndNeverPassesTheCap() {
        assertEquals(5, MillenaireReputationBridge.standing(100, 0.05, 0, 100));
        assertEquals(0, MillenaireReputationBridge.standing(19, 0.05, 0, 100), "a fraction waits for more reputation");
        assertEquals(-3, MillenaireReputationBridge.standing(-60, 0.05, 0, 100));
        assertEquals(5, MillenaireReputationBridge.standing(1000, 0.05, 95, 100), "the total stays within the cap");
        assertEquals(0, MillenaireReputationBridge.standing(1000, 0.05, 100, 100));
        assertEquals(-200, MillenaireReputationBridge.standing(-10000, 0.05, 0, 200));
        assertEquals(100, MillenaireReputationBridge.consumed(5, 0.05, 140, false), "only the reputation used up is consumed; the rest stays");
        assertEquals(140, MillenaireReputationBridge.consumed(5, 0.05, 140, true), "at the cap, everything is consumed so nothing builds up");
    }
}
