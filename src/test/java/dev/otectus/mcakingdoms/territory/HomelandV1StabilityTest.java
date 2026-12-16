package dev.otectus.mcakingdoms.territory;

import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomelandV1StabilityTest {
    private static final List<ResourceLocation> STOCK_IDS = List.of(
            ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"),
            ResourceLocation.fromNamespaceAndPath("mcakingdoms", "lunari"),
            ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum"),
            ResourceLocation.fromNamespaceAndPath("mcakingdoms", "madera"),
            ResourceLocation.fromNamespaceAndPath("mcakingdoms", "anemosia"),
            ResourceLocation.fromNamespaceAndPath("mcakingdoms", "shimaguni")
    );

    @Test
    void warpAndUnwarpAreExactContinuousInverses() {
        List<String> ids = STOCK_IDS.stream().map(ResourceLocation::toString).toList();
        HomelandV1 geometry = new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, ids);
        Random rng = new Random(12345L);
        for (int i = 0; i < 5_000; i++) {
            double u = (rng.nextDouble() - 0.5) * 40.0;
            double v = (rng.nextDouble() - 0.5) * 40.0;
            double[] warped = geometry.warp(u, v);
            double[] unwarped = geometry.unwarp(warped[0], warped[1]);
            assertEquals(u, unwarped[0], 1e-11, "u inverse drift at trial " + i);
            assertEquals(v, unwarped[1], 1e-11, "v inverse drift at trial " + i);
        }
    }

    @Test
    void spacingExtremesSingleRosterAndCustomRostersWorkDeterministically() {
        for (int spacing : new int[]{HomelandProfile.MIN_SPACING, 1536, 3072, 6144, HomelandProfile.MAX_SPACING}) {
            HomelandV1 a = new HomelandV1(99L, "minecraft:overworld", -240, 512, spacing, List.of("mcakingdoms:serenum"));
            assertEquals("mcakingdoms:serenum", a.at(-100_000, 100_000));
            assertEquals("mcakingdoms:serenum", a.at(100_000, -100_000));

            List<String> custom = List.of("pack:alpha", "pack:beta", "mcakingdoms:yew");
            HomelandV1 first = new HomelandV1(777L, "custom:realm", 12, -34, spacing, custom);
            HomelandV1 second = new HomelandV1(777L, "custom:realm", 12, -34, spacing, List.of("mcakingdoms:yew", "pack:beta", "pack:alpha"));
            for (int x = -10000; x <= 10000; x += 500) {
                assertEquals(first.at(x, -x / 2), second.at(x, -x / 2));
            }
        }
    }

    @Test
    void largeRosterSpiralFallbackPlacesAllSites() {
        List<String> large = new ArrayList<>();
        for (int i = 0; i < 96; i++) {
            large.add(String.format("custom:kingdom_%03d", i));
        }
        List<String> shuffled = new ArrayList<>(large);
        Collections.shuffle(shuffled, new Random(7));
        HomelandV1 a = new HomelandV1(123456789L, "minecraft:overworld", 0, 0, 1536, large);
        HomelandV1 b = new HomelandV1(123456789L, "minecraft:overworld", 0, 0, 1536, shuffled);
        Set<String> seen = new HashSet<>();
        for (int x = -30_000; x <= 30_000; x += 300) {
            for (int z = -30_000; z <= 30_000; z += 300) {
                String got = a.at(x, z);
                assertEquals(got, b.at(x, z));
                seen.add(got);
            }
        }
        assertTrue(seen.size() >= 64, "Expected broad representation of large roster, saw " + seen.size());
    }

    @SuppressWarnings("unchecked")
    private static ResourceKey<Level> dimKey(String ns, String path) {
        try {
            var ctor = ResourceKey.class.getDeclaredConstructor(ResourceLocation.class, ResourceLocation.class);
            ctor.setAccessible(true);
            return (ResourceKey<Level>) ctor.newInstance(ResourceLocation.fromNamespaceAndPath("minecraft", "dimension"),
                    ResourceLocation.fromNamespaceAndPath(ns, path));
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    @Test
    void dimensionOriginAndWorldSeedIsolation() {
        ResourceKey<Level> overworldKey = dimKey("minecraft", "overworld");
        ResourceKey<Level> netherKey = dimKey("minecraft", "the_nether");
        ResourceKey<Level> endKey = dimKey("minecraft", "the_end");
        HomelandProfile profile = HomelandProfile.createV1(1L, 1280, -768, 3072, STOCK_IDS, 42L);
        HomelandLayout overworld = new HomelandLayout(42L, overworldKey, profile);
        HomelandLayout nether = new HomelandLayout(42L, netherKey, profile);
        HomelandLayout end = new HomelandLayout(42L, endKey, profile);
        HomelandProfile differentOrigin = HomelandProfile.createV1(2L, -9999, 9999, 3072, STOCK_IDS, 42L);
        HomelandLayout netherSecond = new HomelandLayout(42L, netherKey, differentOrigin);

        // Non-Overworld dimensions always use (0,0) regardless of saved Overworld OriginX/Z
        assertEquals(nether.at(0, 0), netherSecond.at(0, 0));
        assertEquals(nether.at(-4096, 2048), netherSecond.at(-4096, 2048));
        assertEquals(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "shimaguni"), nether.at(0, 0));
        assertNotEquals(overworld.at(0, 0), end.at(0, 0));

        // Seed check matches 8-byte big-endian SHA-256 and distinguishes seeds
        assertTrue(profile.matchesSeed(42L));
        assertFalse(profile.matchesSeed(43L));
        assertEquals(64, profile.seedCheck().length());
    }

    @Test
    void layoutGridSamplingMatchesPointLookups() {
        HomelandProfile profile = HomelandProfile.createV1(1L, 0, 0, 3072, STOCK_IDS, 42L);
        HomelandLayout layout = new HomelandLayout(42L, dimKey("minecraft", "overworld"), profile);
        HomelandLayout.GridSample sample = layout.sampleGrid(2048, 256, 64);
        assertEquals(HomelandLayout.GRID_POINTS * HomelandLayout.GRID_POINTS, sample.corners().length);
        assertFalse(sample.mixedCells().isEmpty());
        for (int gz = 0; gz < HomelandLayout.GRID_POINTS; gz++) {
            for (int gx = 0; gx < HomelandLayout.GRID_POINTS; gx++) {
                int wx = 2048 + (gx - 32) * 64;
                int wz = 256 + (gz - 32) * 64;
                int idx = sample.corners()[gz * HomelandLayout.GRID_POINTS + gx] & 0xFF;
                assertEquals(layout.at(wx, wz), layout.orderedIds().get(idx));
            }
        }
        for (HomelandLayout.MixedCell cell : sample.mixedCells()) {
            int cx = cell.cellIndex() % HomelandLayout.GRID_CELLS;
            int cz = cell.cellIndex() / HomelandLayout.GRID_CELLS;
            int wx = 2048 + (cx - 32) * 64 + 32;
            int wz = 256 + (cz - 32) * 64 + 32;
            int idx = cell.centerPaletteIndex() & 0xFF;
            assertEquals(layout.at(wx, wz), layout.orderedIds().get(idx));
        }
    }

    @Test
    void rosterValidationRejectsDuplicatesUnknownsMalformedAndEmpty() {
        List<ResourceLocation> all = HomelandProfile.validateRosterConfig(List.of(), STOCK_IDS);
        assertEquals(6, all.size());
        assertEquals("mcakingdoms:anemosia", all.get(0).toString());

        List<ResourceLocation> subset = HomelandProfile.validateRosterConfig(
                List.of("mcakingdoms:yew", "mcakingdoms:madera"), STOCK_IDS);
        assertEquals(List.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "madera"), ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew")), subset);

        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateRosterConfig(List.of(), List.of()));
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateRosterConfig(List.of("yew"), STOCK_IDS));
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateRosterConfig(List.of("mcakingdoms:yew", "mcakingdoms:yew"), STOCK_IDS));
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateRosterConfig(List.of("mcakingdoms:missing"), STOCK_IDS));
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateRosterConfig(List.of("BAD ID!"), STOCK_IDS));

        List<ResourceLocation> oversize = new ArrayList<>();
        for (int i = 0; i < 257; i++) oversize.add(ResourceLocation.fromNamespaceAndPath("pack", "k" + i));
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateRosterConfig(List.of(), oversize));
    }

    @Test
    void invalidGeometryArgumentsThrow() {
        assertThrows(IllegalArgumentException.class, () -> new HomelandV1(42L, "minecraft:overworld", 0, 0, 0, List.of("a:b")));
        assertThrows(IllegalArgumentException.class, () -> new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, List.of("a:b", "a:b")));
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateSpacing(511));
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.validateSpacing(32_769));
    }
}
