package dev.otectus.mcakingdoms.compat.external;

import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalApi;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.*;
import dev.otectus.mcakingdoms.compat.valarian.ValarianFactions;
import dev.otectus.mcakingdoms.compat.warringnations.WarringNationsBridge;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies bundled Valarian Conquest datapack faction mappings (zero proximity cultural assignments,
 * graceful malformed-file skipping) and Forge 1.20.1 Warring Nations unavailable-loader status reporting.
 */
class ExternalPoliticalAndValarianTest {
    @Test
    void bundledValarianMappingsCoverAllVerifiedStructuresWithoutForcedKingdoms() throws Exception {
        Path p = Path.of("src/main/resources/data/mcakingdoms/mcakingdoms_compat/valarian_factions/default.json");
        assertTrue(Files.isRegularFile(p), "Bundled default.json must exist");
        var merged = ValarianFactions.merge(Map.of(
                new ResourceLocation("mcakingdoms", "default"),
                JsonParser.parseString(Files.readString(p))));
        assertTrue(merged.problems().isEmpty(), "Bundled Valarian mapping must have zero errors: " + merged.problems());
        assertEquals(21, merged.structures().size(), "All 21 verified Valarian Conquest 4.2.2 structures must be mapped");
        assertTrue(merged.structures().values().stream().allMatch(e -> e.culturalKingdom().isEmpty()),
                "Default Valarian mapping must not force cultural kingdoms onto Valarian structures");
        var castle = merged.find(new ResourceLocation("valarian_conquest", "valarian_castle")).orElseThrow();
        assertEquals("Valarian Realm", castle.factionLabel());
        assertEquals("Castle", castle.siteKind());
    }

    @Test
    void malformedValarianMappingIsSkippedWithoutDroppingValidEntries() {
        var validJson = JsonParser.parseString("""
                {"schema":1,"priority":10,"structures":{"valarian_conquest:valarian_castle":{"faction":"valarian_conquest:valarian","label":"Custom Valarian","site_kind":"Keep","relation_hint":"friendly","kingdom":"mcakingdoms:serenum"}}}
                """);
        var badJson = JsonParser.parseString("""
                {"schema":99,"structures":{}}
                """);
        var merged = ValarianFactions.merge(Map.of(
                new ResourceLocation("pack", "valid"), validJson,
                new ResourceLocation("pack", "broken"), badJson));
        assertEquals(1, merged.problems().size());
        var entry = merged.find(new ResourceLocation("valarian_conquest", "valarian_castle")).orElseThrow();
        assertEquals("Custom Valarian", entry.factionLabel());
        assertEquals(new ResourceLocation("mcakingdoms", "serenum"), entry.culturalKingdom().orElseThrow());
    }

    @Test
    void forgeWarringNationsReportsUnavailableLoaderCleanly() {
        WarringNationsBridge.setup();
        var info = ExternalPoliticalApi.status(null);
        assertEquals(ProviderAvailability.UNAVAILABLE_LOADER, info.availability());
        assertFalse(info.ready());
        assertTrue(ExternalPoliticalApi.nations(null).isEmpty());
        assertTrue(ExternalPoliticalApi.activeWars(null).isEmpty());
    }

    @Test
    void warringNationsCorrelatesFullPartialContestedUnclaimedAndLargeFootprints() {
        UUID nationA = UUID.randomUUID();
        UUID nationB = UUID.randomUUID();
        NationSummary a = new NationSummary("warringnations", nationA, "Ironmarch", "IRN", 0x3366AA,
                UUID.randomUUID(), 5, 4, true, "Kingdom", "Ironhold");
        NationSummary b = new NationSummary("warringnations", nationB, "Sunreach", "SUN", 0xDDAA22,
                UUID.randomUUID(), 3, 2, true, "Duchy", "Sunspire");
        ActiveWarSummary war = new ActiveWarSummary(UUID.randomUUID(), nationA, "Ironmarch", nationB, "Sunreach", "ACTIVE", 4, 2);

        SettlementBounds bounds = new SettlementBounds(0, 0, 31, 31);
        Map<Long, UUID> fullClaims = Map.of(
                ChunkPos.asLong(0, 0), nationA,
                ChunkPos.asLong(0, 1), nationA,
                ChunkPos.asLong(1, 0), nationA,
                ChunkPos.asLong(1, 1), nationA);
        var fullSnap = new WarringNationsBridge.Snapshot(ProviderAvailability.READY, "4.0.0",
                Map.of(nationA, a, nationB, b), Map.of("minecraft:overworld", fullClaims),
                Map.of(nationA, Map.of(nationB, "WAR")), List.of(war), 100L, 1L, "");
        var fullOv = WarringNationsBridge.correlate(fullSnap, "minecraft:overworld", bounds);
        assertEquals(OverlapKind.SINGLE_FULL, fullOv.overlap());
        assertEquals(4, fullOv.totalSettlementChunks());

        // AUD-013 regression: >81-chunk settlement (radius 128 -> [-128..128] -> 17x17 = 289 chunks)
        // must evaluate every chunk in the settlement without truncating at 81 chunks!
        SettlementBounds largeBounds = new SettlementBounds(-128, -128, 128, 128);
        Map<Long, UUID> largeFullClaims = new HashMap<>();
        for (int cx = -8; cx <= 8; cx++) {
            for (int cz = -8; cz <= 8; cz++) {
                largeFullClaims.put(ChunkPos.asLong(cx, cz), nationA);
            }
        }
        var largeFullSnap = new WarringNationsBridge.Snapshot(ProviderAvailability.READY, "4.0.0",
                Map.of(nationA, a), Map.of("minecraft:overworld", largeFullClaims),
                Map.of(), List.of(), 110L, 2L, "");
        var largeFullOv = WarringNationsBridge.correlate(largeFullSnap, "minecraft:overworld", largeBounds);
        assertEquals(289, largeFullOv.totalSettlementChunks());
        assertEquals(289, largeFullOv.claimedChunksByNation().get(nationA));
        assertEquals(OverlapKind.SINGLE_FULL, largeFullOv.overlap());

        // If only the first 81 chunks are claimed and the eastern corner (8, 8) is unclaimed, it MUST be SINGLE_PARTIAL, never SINGLE_FULL!
        Map<Long, UUID> largePartialClaims = new HashMap<>(largeFullClaims);
        largePartialClaims.remove(ChunkPos.asLong(8, 8));
        var largePartialSnap = new WarringNationsBridge.Snapshot(ProviderAvailability.READY, "4.0.0",
                Map.of(nationA, a), Map.of("minecraft:overworld", largePartialClaims),
                Map.of(), List.of(), 120L, 3L, "");
        var largePartialOv = WarringNationsBridge.correlate(largePartialSnap, "minecraft:overworld", largeBounds);
        assertEquals(289, largePartialOv.totalSettlementChunks());
        assertEquals(288, largePartialOv.claimedChunksByNation().get(nationA));
        assertEquals(OverlapKind.SINGLE_PARTIAL, largePartialOv.overlap());
    }
}
