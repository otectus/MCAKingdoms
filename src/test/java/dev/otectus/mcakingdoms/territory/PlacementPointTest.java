package dev.otectus.mcakingdoms.territory;

import dev.otectus.mcakingdoms.api.VillageFootprint;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlacementPointTest {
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
    void validPositiveAndNegativeStructureKeysDecodeWithRoundTrip() {
        ResourceKey<Level> overworld = dimKey("minecraft", "overworld");
        ResourceKey<Level> nether = dimKey("minecraft", "the_nether");

        String positiveKey = VillageFootprint.key(overworld, ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"), new ChunkPos(10, -4));
        Optional<PlacementPoint> positive = PlacementPoint.fromStructureKey(overworld, positiveKey);
        assertTrue(positive.isPresent());
        assertEquals(new PlacementPoint(PlacementPoint.Kind.STRUCTURE_START, 168, -56), positive.get());

        String negativeKey = VillageFootprint.key(nether, ResourceLocation.fromNamespaceAndPath("ctov", "small/village_oak"), new ChunkPos(-1, -1));
        Optional<PlacementPoint> negative = PlacementPoint.fromStructureKey(nether, negativeKey);
        assertTrue(negative.isPresent());
        assertEquals(new PlacementPoint(PlacementPoint.Kind.STRUCTURE_START, -8, -8), negative.get());
    }

    @Test
    void malformedCrossDimensionAndOverflowKeysAreRejected() {
        ResourceKey<Level> overworld = dimKey("minecraft", "overworld");
        ResourceKey<Level> nether = dimKey("minecraft", "the_nether");

        String overworldKey = VillageFootprint.key(overworld, ResourceLocation.fromNamespaceAndPath("minecraft", "village_taiga"), new ChunkPos(3, 5));
        assertTrue(PlacementPoint.fromStructureKey(nether, overworldKey).isEmpty());
        assertTrue(PlacementPoint.fromStructureKey(overworld, "").isEmpty());
        assertTrue(PlacementPoint.fromStructureKey(overworld, null).isEmpty());
        assertTrue(PlacementPoint.fromStructureKey(overworld, "minecraft:overworld:village:1:2").isEmpty());
        assertTrue(PlacementPoint.fromStructureKey(overworld, "minecraft:overworld:minecraft:village:1:2:extra").isEmpty());
        assertTrue(PlacementPoint.fromStructureKey(overworld, "minecraft:overworld:minecraft:village:abc:2").isEmpty());
        assertTrue(PlacementPoint.fromStructureKey(overworld, "minecraft:overworld:minecraft:village:+1:2").isEmpty());
        // Integer overflow check: 16 * 134_217_728 + 8 > Integer.MAX_VALUE
        assertTrue(PlacementPoint.fromStartChunk(new ChunkPos(134_217_728, 0)).isEmpty());
        assertTrue(PlacementPoint.fromStartChunk(new ChunkPos(-134_217_729, 0)).isEmpty());
    }

    @Test
    void placementPointAndHomelandEvidenceNbtRoundTrip() {
        PlacementPoint point = new PlacementPoint(PlacementPoint.Kind.STRUCTURE_START, -8, 168);
        assertEquals(point, PlacementPoint.load(point.save()));

        HomelandEvidence local = new HomelandEvidence(1, 3L, dimKey("minecraft", "overworld").location(), -8, 168,
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"), false);
        assertEquals(local, HomelandEvidence.load(local.save()));

        HomelandEvidence inherited = local.asInherited();
        assertTrue(inherited.inherited());
        assertEquals(inherited, HomelandEvidence.load(inherited.save()));
    }
}
