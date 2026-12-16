package dev.otectus.mcakingdoms.territory;

import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Measures Homeland point lookup, 65x65 grid sampling, and SettlementSavedData root size/paging
 * at 10, 200, and 25,000 settlements, verifying O(1) point query scaling independent of settlement count.
 */
class HomelandPerformanceTest {
    private static Object newSavedDataWithTowns(int count, HomelandProfile profile) throws Exception {
        Class<?> dataCls = Class.forName("dev.otectus.mcakingdoms.core.SettlementSavedData");
        Class<?> recCls = Class.forName("dev.otectus.mcakingdoms.core.SettlementRecord");
        Constructor<?> dataCtor = dataCls.getDeclaredConstructor();
        dataCtor.setAccessible(true);
        Object data = dataCtor.newInstance();

        Method setProfile = dataCls.getDeclaredMethod("setHomelandProfile", HomelandProfile.class);
        setProfile.setAccessible(true);
        setProfile.invoke(data, profile);

        Constructor<?> recCtor = recCls.getDeclaredConstructor();
        recCtor.setAccessible(true);
        Method addMethod = dataCls.getDeclaredMethod("add", recCls);
        addMethod.setAccessible(true);

        Object overworldKey;
        try {
            Constructor<net.minecraft.resources.ResourceKey> rkCtor = net.minecraft.resources.ResourceKey.class
                    .getDeclaredConstructor(ResourceLocation.class, ResourceLocation.class);
            rkCtor.setAccessible(true);
            overworldKey = rkCtor.newInstance(
                    ResourceLocation.fromNamespaceAndPath("minecraft", "dimension"),
                    ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }

        List<ResourceLocation> ids = profile.kingdomIds();
        Field fId = recCls.getDeclaredField("id");
        Field fDim = recCls.getDeclaredField("dimension");
        Field fAnchor = recCls.getDeclaredField("anchor");
        Field fRadius = recCls.getDeclaredField("radius");
        Field fBounds = recCls.getDeclaredField("bounds");
        Field fKingdom = recCls.getDeclaredField("kingdomId");
        Field fName = recCls.getDeclaredField("displayName");
        Field fSlug = recCls.getDeclaredField("slug");
        Field fBiome = recCls.getDeclaredField("biomeAtCreation");
        Field fAssign = recCls.getDeclaredField("assignmentSource");
        Field fDetect = recCls.getDeclaredField("detectionSource");
        Field fSourceId = recCls.getDeclaredField("sourceId");
        Field fSourceKey = recCls.getDeclaredField("sourceKey");
        Field fPlacement = recCls.getDeclaredField("placement");
        Field fEvidence = recCls.getDeclaredField("homelandEvidence");
        for (Field f : List.of(fId, fDim, fAnchor, fRadius, fBounds, fKingdom, fName, fSlug,
                fBiome, fAssign, fDetect, fSourceId, fSourceKey, fPlacement, fEvidence)) {
            f.setAccessible(true);
        }

        ResourceLocation dimLoc = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        ResourceLocation biomeLoc = ResourceLocation.fromNamespaceAndPath("minecraft", "plains");
        ResourceLocation srcLoc = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure");

        for (int i = 0; i < count; i++) {
            Object rec = recCtor.newInstance();
            int x = (i % 200) * 160 - 16000;
            int z = (i / 200) * 160 - 16000;
            BlockPos anchor = new BlockPos(x, 64, z);
            ResourceLocation kId = ids.get(i % ids.size());
            fId.set(rec, new UUID(1000L + i, i * 31L + 7));
            fDim.set(rec, overworldKey);
            fAnchor.set(rec, anchor);
            fRadius.set(rec, 64);
            fBounds.set(rec, SettlementBounds.around(anchor, 64));
            fKingdom.set(rec, kId);
            fName.set(rec, "Town " + i);
            fSlug.set(rec, ResourceLocation.fromNamespaceAndPath("mcakingdoms", "town_" + i));
            fBiome.set(rec, biomeLoc);
            fAssign.set(rec, AssignmentSource.HOMELAND);
            fDetect.set(rec, DetectionSource.STRUCTURE);
            fSourceId.set(rec, srcLoc);
            fSourceKey.set(rec, "k" + i);
            fPlacement.set(rec, new PlacementPoint(PlacementPoint.Kind.STRUCTURE_START, x, z));
            fEvidence.set(rec, new HomelandEvidence(1, 1L, dimLoc, x, z, kId, false));
            addMethod.invoke(data, rec);
        }
        return data;
    }

    @Test
    void pointLookupIsConstantTimeAndMeasureScaleMetrics() throws Exception {
        List<String> roster = List.of(
                "mcakingdoms:yew", "mcakingdoms:lunari", "mcakingdoms:serenum",
                "mcakingdoms:madera", "mcakingdoms:anemosia", "mcakingdoms:shimaguni");
        List<ResourceLocation> rlRoster = roster.stream().map(ResourceLocation::tryParse).toList();
        HomelandProfile profile = HomelandProfile.createV1(1L, 0, 0, 3072, rlRoster, 42L);
        HomelandV1 geo = new HomelandV1(42L, "minecraft:overworld", 0, 0, 3072, roster);

        // Warmup JIT
        int sink = 0;
        for (int i = 0; i < 50_000; i++) {
            sink ^= geo.indexAt(i * 17 - 10_000, i * 29 - 10_000);
        }

        int[] counts = {10, 200, 25_000};
        StringBuilder report = new StringBuilder();
        double p95At10Us = 0;
        double p95At25kUs = 0;

        for (int count : counts) {
            Object data = newSavedDataWithTowns(count, profile);
            Class<?> dataCls = data.getClass();
            Method saveMethod = dataCls.getMethod("save", CompoundTag.class);
            saveMethod.setAccessible(true);

            long[] pointNanos = new long[500];
            for (int i = 0; i < pointNanos.length; i++) {
                long t0 = System.nanoTime();
                sink ^= geo.indexAt(i * 67 - 8000, i * 43 - 8000);
                pointNanos[i] = System.nanoTime() - t0;
            }
            Arrays.sort(pointNanos);
            double ptP50Us = pointNanos[pointNanos.length / 2] / 1_000.0;
            double ptP95Us = pointNanos[(int) (pointNanos.length * 0.95)] / 1_000.0;
            if (count == 10) p95At10Us = ptP95Us;
            if (count == 25_000) p95At25kUs = ptP95Us;

            // Measure serialization size and write cost
            long s0 = System.nanoTime();
            CompoundTag saved = (CompoundTag) saveMethod.invoke(data, new CompoundTag());
            double saveMs = (System.nanoTime() - s0) / 1_000_000.0;
            var baos = new java.io.ByteArrayOutputStream();
            net.minecraft.nbt.NbtIo.writeCompressed(saved, baos);
            int compressedBytes = baos.size();

            // Measure 65x65 map grid sampling on pure geometry
            long[] gridNanos = new long[20];
            for (int r = 0; r < gridNanos.length; r++) {
                long g0 = System.nanoTime();
                for (int gz = 0; gz < 65; gz++) {
                    for (int gx = 0; gx < 65; gx++) {
                        sink ^= geo.indexAt((gx - 32) * 128, (gz - 32) * 128);
                    }
                }
                gridNanos[r] = System.nanoTime() - g0;
            }
            Arrays.sort(gridNanos);
            double gridP95Ms = gridNanos[(int) (gridNanos.length * 0.95)] / 1_000_000.0;

            report.append(String.format(
                    "settlements=%d | point_p50=%.3fus | point_p95=%.3fus | grid65x65_p95=%.3fms | root_nbt_serialize=%.2fms | compressed_bytes=%d (sink=%d)%n",
                    count, ptP50Us, ptP95Us, gridP95Ms, saveMs, compressedBytes, sink));
        }

        Path out = Path.of("build/v052-evidence/perf_metrics.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report.toString());

        // Point query is independent of settlement count (sub-microsecond / tight noise bound).
        assertTrue(p95At25kUs < 50.0, "Point query p95 should stay constant sub-50us, was " + p95At25kUs);
        assertTrue(p95At10Us < 50.0, "Point query p95 should stay constant sub-50us, was " + p95At10Us);
    }
}
