package dev.otectus.mcakingdoms.compat.external;

import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.api.SettlementBounds;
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
 * Verifies Warring Nations NeoForge 1.21.1 read-only territory correlation (UNCLAIMED, SINGLE_FULL,
 * SINGLE_PARTIAL, CONTESTED, dimension isolation, rename/dissolve, FAILED/STALE fail-closed) and
 * Valarian Conquest datapack faction mapping rules.
 */
class ExternalPoliticalAndValarianTest {
    @Test
    void bundledValarianMappingsCoverAllVerifiedStructuresWithoutForcedKingdoms() throws Exception {
        Path p = Path.of("src/main/resources/data/mcakingdoms/mcakingdoms_compat/valarian_factions/default.json");
        assertTrue(Files.isRegularFile(p), "Bundled default.json must exist");
        var merged = ValarianFactions.merge(Map.of(
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "default"),
                JsonParser.parseString(Files.readString(p))));
        assertTrue(merged.problems().isEmpty(), "Bundled Valarian mapping must have zero errors: " + merged.problems());
        assertEquals(21, merged.structures().size(), "All 21 verified Valarian Conquest 4.2.2 structures must be mapped");
        assertTrue(merged.structures().values().stream().allMatch(e -> e.culturalKingdom().isEmpty()),
                "Default Valarian mapping must not force cultural kingdoms onto Valarian structures");
    }

    @Test
    void warringNationsCorrelatesFullPartialContestedUnclaimedAndDimensionIsolation() {
        UUID nationA = UUID.randomUUID();
        UUID nationB = UUID.randomUUID();
        NationSummary a = new NationSummary("warringnations", nationA, "Ironmarch", "IRN", 0x3366AA,
                UUID.randomUUID(), 5, 4, true, "Kingdom", "Ironhold");
        NationSummary b = new NationSummary("warringnations", nationB, "Sunreach", "SUN", 0xDDAA22,
                UUID.randomUUID(), 3, 2, true, "Duchy", "Sunspire");
        ActiveWarSummary war = new ActiveWarSummary(UUID.randomUUID(), nationA, "Ironmarch", nationB, "Sunreach", "ACTIVE", 4, 2);

        // Settlement spanning 2x2 chunks: (0,0), (0,1), (1,0), (1,1) -> blocks [0..31, 0..31]
        SettlementBounds bounds = new SettlementBounds(0, 0, 31, 31);

        // 1. SINGLE_FULL (all 4 chunks owned by nationA)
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
        assertEquals(4, fullOv.claimedChunksByNation().get(nationA));
        assertEquals(1, fullOv.activeWars().size());
        assertEquals("WAR", fullOv.publicRelations().get(nationB));

        // 2. Dimension mismatch -> UNCLAIMED in Nether even with identical chunk coordinates!
        var netherOv = WarringNationsBridge.correlate(fullSnap, "minecraft:the_nether", bounds);
        assertEquals(OverlapKind.UNCLAIMED, netherOv.overlap());
        assertFalse(netherOv.hasOverlap());

        // 3. SINGLE_PARTIAL (only 2 of 4 chunks claimed by nationA)
        var partialSnap = new WarringNationsBridge.Snapshot(ProviderAvailability.READY, "4.0.0",
                Map.of(nationA, a), Map.of("minecraft:overworld", Map.of(
                        ChunkPos.asLong(0, 0), nationA,
                        ChunkPos.asLong(1, 0), nationA)),
                Map.of(), List.of(), 120L, 2L, "");
        var partialOv = WarringNationsBridge.correlate(partialSnap, "minecraft:overworld", bounds);
        assertEquals(OverlapKind.SINGLE_PARTIAL, partialOv.overlap());
        assertEquals(2, partialOv.claimedChunksByNation().get(nationA));

        // 4. CONTESTED (both nationA and nationB overlap chunks of the same settlement)
        var contestedSnap = new WarringNationsBridge.Snapshot(ProviderAvailability.READY, "4.0.0",
                Map.of(nationA, a, nationB, b), Map.of("minecraft:overworld", Map.of(
                        ChunkPos.asLong(0, 0), nationA,
                        ChunkPos.asLong(1, 1), nationB)),
                Map.of(), List.of(war), 140L, 3L, "");
        var contestedOv = WarringNationsBridge.correlate(contestedSnap, "minecraft:overworld", bounds);
        assertEquals(OverlapKind.CONTESTED, contestedOv.overlap());
        assertEquals(2, contestedOv.overlappingNations().size());

        // 5. Nation dissolution removes stale association cleanly
        var dissolvedSnap = new WarringNationsBridge.Snapshot(ProviderAvailability.READY, "4.0.0",
                Map.of(), Map.of("minecraft:overworld", Map.of(ChunkPos.asLong(0, 0), nationA)),
                Map.of(), List.of(), 160L, 4L, "");
        var dissolvedOv = WarringNationsBridge.correlate(dissolvedSnap, "minecraft:overworld", bounds);
        assertEquals(OverlapKind.UNCLAIMED, dissolvedOv.overlap());

        // 6. FAILED/STALE snapshot distinguishes UNAVAILABLE from UNCLAIMED
        var failedOv = WarringNationsBridge.correlate(
                WarringNationsBridge.Snapshot.unavailable(ProviderAvailability.FAILED, "4.0.0", "API timeout"),
                "minecraft:overworld", bounds);
        assertEquals(OverlapKind.UNAVAILABLE, failedOv.overlap());
        assertEquals(ProviderAvailability.FAILED, failedOv.status());

        // 7. AUD-013 regression: >81-chunk settlement (radius 128 -> [-128..128] -> 17x17 = 289 chunks)
        SettlementBounds largeBounds = new SettlementBounds(-128, -128, 128, 128);
        Map<Long, UUID> largeClaims = new HashMap<>();
        for (int cx = -8; cx <= 8; cx++) {
            for (int cz = -8; cz <= 8; cz++) {
                largeClaims.put(ChunkPos.asLong(cx, cz), nationA);
            }
        }
        var largeFullOv = WarringNationsBridge.correlate(new WarringNationsBridge.Snapshot(
                ProviderAvailability.READY, "4.0.0", Map.of(nationA, a),
                Map.of("minecraft:overworld", largeClaims), Map.of(), List.of(), 170L, 5L, ""),
                "minecraft:overworld", largeBounds);
        assertEquals(289, largeFullOv.totalSettlementChunks());
        assertEquals(289, largeFullOv.claimedChunksByNation().get(nationA));
        assertEquals(OverlapKind.SINGLE_FULL, largeFullOv.overlap());

        Map<Long, UUID> largePartial = new HashMap<>(largeClaims);
        largePartial.remove(ChunkPos.asLong(8, 8));
        var largePartialOv = WarringNationsBridge.correlate(new WarringNationsBridge.Snapshot(
                ProviderAvailability.READY, "4.0.0", Map.of(nationA, a),
                Map.of("minecraft:overworld", largePartial), Map.of(), List.of(), 180L, 6L, ""),
                "minecraft:overworld", largeBounds);
        assertEquals(289, largePartialOv.totalSettlementChunks());
        assertEquals(288, largePartialOv.claimedChunksByNation().get(nationA));
        assertEquals(OverlapKind.SINGLE_PARTIAL, largePartialOv.overlap());
    }

    @Test
    void warringNationsReflectionProbeVerifiesAuditedJarAndDegradesOnIncompatibleMajor() throws Exception {
        Path jar400 = Path.of("/home/otectus/Projects/Testing/Temporary/mcakingdoms-qa-deps/warring-nations-4.0.0-neoforge-1.21.1.jar");
        if (Files.isRegularFile(jar400)) {
            try (var ucl = new java.net.URLClassLoader(new java.net.URL[]{jar400.toUri().toURL()}, null)) {
                var info = WarringNationsBridge.probeClassLoader(ucl, "4.0.0");
                assertEquals(ProviderAvailability.READY, info.availability(), "4.0.0 public API must bind cleanly: " + info.diagnostic());
            }
        }
        Path jar50 = Path.of("/home/otectus/Projects/Testing/Temporary/mcakingdoms-qa-deps/warring-nations-5.0-neoforge-1.21.1.jar");
        if (Files.isRegularFile(jar50)) {
            try (var ucl = new java.net.URLClassLoader(new java.net.URL[]{jar50.toUri().toURL()}, null)) {
                var info = WarringNationsBridge.probeClassLoader(ucl, "5.0");
                assertEquals(ProviderAvailability.UNSUPPORTED, info.availability(), "Incompatible major without public API must degrade cleanly");
            }
        }
    }
}
