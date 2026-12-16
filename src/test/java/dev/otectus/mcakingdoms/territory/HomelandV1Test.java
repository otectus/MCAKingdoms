package dev.otectus.mcakingdoms.territory;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HomelandV1Test {
    private static final List<String> STOCK_ROSTER = List.of(
            "mcakingdoms:yew",
            "mcakingdoms:lunari",
            "mcakingdoms:serenum",
            "mcakingdoms:madera",
            "mcakingdoms:anemosia",
            "mcakingdoms:shimaguni"
    );

    @Test
    void referenceRouteAndBoundaryNeighborsMatchAppendixA() {
        HomelandV1 g = new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, STOCK_ROSTER);
        int yew = 0, anemosia = 0, madera = 0, serenum = 0;
        for (int x = -6144; x <= 6144; x++) {
            String got = g.at(x, 0);
            String want = x <= -1951 ? "mcakingdoms:yew"
                    : x <= 2363 ? "mcakingdoms:anemosia"
                    : x <= 5664 ? "mcakingdoms:madera"
                    : "mcakingdoms:serenum";
            assertEquals(want, got, "Mismatch at x=" + x);
            switch (got) {
                case "mcakingdoms:yew" -> yew++;
                case "mcakingdoms:anemosia" -> anemosia++;
                case "mcakingdoms:madera" -> madera++;
                case "mcakingdoms:serenum" -> serenum++;
                default -> throw new AssertionError("Unexpected kingdom " + got);
            }
        }
        assertEquals(4194, yew);
        assertEquals(4314, anemosia);
        assertEquals(3301, madera);
        assertEquals(480, serenum);

        // Pin both neighbors of every boundary at z=0
        assertEquals("mcakingdoms:yew", g.at(-6144, 0));
        assertEquals("mcakingdoms:yew", g.at(-1951, 0));
        assertEquals("mcakingdoms:anemosia", g.at(-1950, 0));
        assertEquals("mcakingdoms:anemosia", g.at(2350, 0));
        assertEquals("mcakingdoms:anemosia", g.at(2363, 0));
        assertEquals("mcakingdoms:madera", g.at(2364, 0));
        assertEquals("mcakingdoms:madera", g.at(5664, 0));
        assertEquals("mcakingdoms:serenum", g.at(5665, 0));
        assertEquals("mcakingdoms:serenum", g.at(6144, 0));

        // Pin Madera western border at z=256 and z=512
        assertEquals("mcakingdoms:anemosia", g.at(2270, 256));
        assertEquals("mcakingdoms:madera", g.at(2271, 256));
        assertEquals("mcakingdoms:anemosia", g.at(2218, 512));
        assertEquals("mcakingdoms:madera", g.at(2219, 512));
    }

    @Test
    void pinnedOriginsNetherAndWorldBorderCoordinates() {
        assertEquals("mcakingdoms:yew", new HomelandV1(0L, "minecraft:overworld", 0, 0, 3072, STOCK_ROSTER).at(0, 0));
        assertEquals("mcakingdoms:anemosia", new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, STOCK_ROSTER).at(0, 0));
        assertEquals("mcakingdoms:madera", new HomelandV1(-1L, "minecraft:overworld", 0, 0, 3072, STOCK_ROSTER).at(0, 0));

        HomelandV1 nether = new HomelandV1(42L, "minecraft:the_nether", 0, 0, 3072, STOCK_ROSTER);
        assertEquals("mcakingdoms:shimaguni", nether.at(0, 0));

        HomelandV1 overworld = new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, STOCK_ROSTER);
        assertEquals("mcakingdoms:yew", overworld.at(-29_999_984, 29_999_984));
        assertNotEquals(overworld.at(0, 0), nether.at(0, 0));
    }

    @Test
    void seed42CalibrationTranslationAndRosterReversalMatch() {
        List<String> reversed = new ArrayList<>(STOCK_ROSTER);
        Collections.reverse(reversed);
        HomelandV1 original = new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, STOCK_ROSTER);
        HomelandV1 shifted = new HomelandV1(42L, "minecraft:overworld", 137, -419, 3072, reversed);

        Set<String> inside3072 = new HashSet<>();
        for (int x = -8192; x <= 8192; x += 64) {
            for (int z = -8192; z <= 8192; z += 64) {
                String a = original.at(x, z);
                String b = shifted.at(x + 137, z - 419);
                assertEquals(a, b, "Translation or roster reversal changed (" + x + "," + z + ")");
                assertEquals(original.orderedIds().get(original.indexAt(x, z)), a);
                if (Math.abs(x) <= 3072 && Math.abs(z) <= 3072) {
                    inside3072.add(a);
                }
            }
        }
        assertEquals(new HashSet<>(STOCK_ROSTER), inside3072);
    }

    @Test
    void seeds0Through31HaveAllSixKingdomsWithin3072() {
        for (long seed = 0; seed < 32; seed++) {
            HomelandV1 g = new HomelandV1(seed, "minecraft:overworld", 0, 0, 3072, STOCK_ROSTER);
            Set<String> seen = new HashSet<>();
            for (int x = -3072; x <= 3072; x += 64) {
                for (int z = -3072; z <= 3072; z += 64) {
                    seen.add(g.at(x, z));
                }
            }
            assertEquals(6, seen.size(), "Seed " + seed + " missing kingdom in ±3072: " + seen);
        }
    }
}
