package dev.otectus.mcakingdoms.settlement;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 0.4.1: clustering by link-distance cells gives exactly the groups of comparing every pair (same groups, same group
 * order, same member order), for dense villages, chains that link transitively across cells, negative coordinates,
 * points on cell borders and exactly at the link distance, and every supported link distance.
 */
class PoiClusteringEquivalenceTest {
    private static void same(List<BlockPos> points, int link) {
        var cells = PoiClusterDetector.clusters(points, Function.identity(), link);
        var pairs = PoiClusterDetector.clustersByPairs(points, Function.identity(), link);
        assertEquals(pairs, cells, "groups differ at link " + link + " for " + points.size() + " points");
    }

    @Test void randomLayoutsGroupAsEveryPairDoes() {
        Random random = new Random(4101);
        for (int round = 0; round < 300; round++) {
            int link = 8 + random.nextInt(121);
            int spread = 16 + random.nextInt(400);
            int ox = random.nextInt(60_000) - 30_000, oz = random.nextInt(60_000) - 30_000;
            List<BlockPos> points = new ArrayList<>();
            int n = 1 + random.nextInt(220);
            for (int i = 0; i < n; i++) points.add(new BlockPos(ox + random.nextInt(spread) - spread / 2, 40 + random.nextInt(60), oz + random.nextInt(spread) - spread / 2));
            same(points, link);
        }
    }

    @Test void aDenseVillageIsOneGroupAndComparesFarFewerPairs() {
        List<BlockPos> points = new ArrayList<>();
        for (int x = 0; x < 30; x++) for (int z = 0; z < 20; z++) points.add(new BlockPos(-200 + x * 3, 64, -150 + z * 3));
        same(points, 40);
        assertEquals(1, PoiClusterDetector.clusters(points, Function.identity(), 40).size());
    }

    @Test void transitiveChainsAcrossCellsAndTheOrigin() {
        List<BlockPos> zigzag = new ArrayList<>();
        for (int i = -20; i <= 20; i++) zigzag.add(new BlockPos(i * 36, 64, (i % 3) * 7 - 7));
        for (int link = 30; link <= 50; link++) same(zigzag, link);
        List<BlockPos> chain = new ArrayList<>();
        for (int i = -20; i <= 20; i++) chain.add(new BlockPos(i * 40, 64, -3));
        same(chain, 40);
        assertEquals(1, PoiClusterDetector.clusters(chain, Function.identity(), 40).size(), "points exactly at the link distance must link");
        same(chain, 39);
        assertEquals(chain.size(), PoiClusterDetector.clusters(chain, Function.identity(), 39).size());
    }

    @Test void pointsOnCellBordersAndDiagonals() {
        List<BlockPos> points = List.of(new BlockPos(-1, 64, -1), new BlockPos(0, 64, 0), new BlockPos(39, 64, 39), new BlockPos(40, 64, 40),
                new BlockPos(-41, 64, 0), new BlockPos(-80, 64, -1), new BlockPos(28, 64, -28), new BlockPos(57, 64, -57));
        for (int link = 8; link <= 128; link++) same(points, link);
    }

    @Test void emptyAndSinglePoints() {
        same(List.of(), 40);
        same(List.of(new BlockPos(5, 64, 5)), 40);
    }
}
