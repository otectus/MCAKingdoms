package dev.otectus.mcakingdoms.compat.townstead;

import dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingView;
import dev.otectus.mcakingdoms.api.townstead.TownsteadCapability;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TownsteadBindingTest {

    @Test
    void failPolicyWaitsWhenCapabilityIsUnknownButFailsConfirmedDeletion() {
        assertEquals(dev.otectus.mcakingdoms.api.townstead.BuildingRecoveryStatus.WAITING,
                TownsteadServiceImpl.missingBuildingStatus(
                        dev.otectus.mcakingdoms.api.townstead.BuildingRecoveryPolicy.FAIL_WITH_REASON, false));
        assertEquals(dev.otectus.mcakingdoms.api.townstead.BuildingRecoveryStatus.FAILED,
                TownsteadServiceImpl.missingBuildingStatus(
                        dev.otectus.mcakingdoms.api.townstead.BuildingRecoveryPolicy.FAIL_WITH_REASON, true));
    }
    /**
     * Without Townstead only the capabilities that read MCA itself can bind: the loaded-village building
     * list, and the single-building query answered from it. Everything else says why it is missing.
     */
    @Test
    void absentTownsteadKeepsOnlyMcaBackedCapabilitiesAndCompleteDiagnostics() {
        TownsteadBinding binding = TownsteadBinding.resolve(false, true);
        java.util.Set<TownsteadCapability> mcaBacked =
                java.util.EnumSet.of(TownsteadCapability.READ_BUILDINGS, TownsteadCapability.READ_BUILDING);
        assertTrue(mcaBacked.containsAll(binding.capabilities()), binding.capabilities().toString());
        boolean buildings = binding.capabilities().contains(TownsteadCapability.READ_BUILDINGS);
        assertEquals(buildings, binding.capabilities().contains(TownsteadCapability.READ_BUILDING),
                "the single-building query is the MCA fallback exactly when MCA's building list is readable");
        assertEquals(buildings, binding.buildingFallback());
        for (TownsteadCapability capability : TownsteadCapability.values()) {
            if (binding.capabilities().contains(capability)) continue;
            String diagnostic = binding.diagnostics().get(capability);
            assertTrue(diagnostic.contains("not installed") || diagnostic.contains("MCA"), capability + ": " + diagnostic);
        }
    }

    @Test
    void installedPublicApiProbeEnablesPublishedReadCapabilities() {
        Assumptions.assumeTrue(classPresent("com.aetherianartificer.townstead.api.TownsteadAPI"));
        TownsteadBinding binding = TownsteadBinding.resolve(true, false);
        assertTrue(binding.capabilities().containsAll(List.of(
                TownsteadCapability.READ_VILLAGER,
                TownsteadCapability.READ_NEEDS,
                TownsteadCapability.READ_SCHEDULE,
                TownsteadCapability.READ_CALENDAR,
                TownsteadCapability.READ_BUILDING,
                TownsteadCapability.READ_ORIGIN,
                TownsteadCapability.READ_GENE)), binding.diagnostics().toString());
        assertTrue(binding.diagnostics().get(TownsteadCapability.READ_SPIRIT).contains("disabled"));
        assertTrue(binding.diagnostics().get(TownsteadCapability.DISPATCH_REACTION).contains("disabled"));
    }

    @Test
    void sameFamilyRecoveryIsDeterministic() {
        TownsteadBuildingView high = building(19, "townstead:kitchen_l3");
        TownsteadBuildingView other = building(2, "townstead:mine_l1");
        TownsteadBuildingView low = building(4, "townstead:kitchen_l1");

        assertEquals(4, TownsteadServiceImpl.sameFamilyCandidate(
                List.of(high, other, low), "townstead:kitchen").orElseThrow().buildingId());
        assertTrue(TownsteadServiceImpl.sameFamilyCandidate(
                List.of(high, low), "townstead:library").isEmpty());
    }

    private static TownsteadBuildingView building(int id, String type) {
        ResourceLocation dimension = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");
        UUID settlement = UUID.fromString("221a4d27-a055-4434-a5ea-c3bdc28bc088");
        String family = TownsteadBuildingView.familyOf(type);
        return new TownsteadBuildingView(dimension, settlement,
                TownsteadBuildingView.bindingId(dimension, settlement, 8, id),
                8, id, type, family, TownsteadBuildingView.levelOf(type), 12,
                10, 64, 10, 8, 63, 8, 12, 67, 12);
    }


    private static boolean classPresent(String name) {
        try {
            Class.forName(name, false, TownsteadBindingTest.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static final class StubBuilding785 {
        public long getFloorFootprintArea() { return 144L; }
        public int getBlockCount() { return 999; }
    }

    public static final class StubBuildingHuge {
        public long getFloorFootprintArea() { return (long) Integer.MAX_VALUE + 500L; }
    }

    public static final class StubBuildingBlockCount {
        public int getBlockCount() { return 312; }
        public int getSize() { return 50; }
    }

    public static final class StubBuildingLegacy {
        public int getSize() { return 64; }
    }

    public static final class StubBuildingNoSize {
    }

    @Test
    void buildingSizeProbesFloorFootprintAreaThenBlockCountThenLegacyGetSizeThenBbox() {
        var p0 = new net.minecraft.core.BlockPos(10, 64, 20);
        var p1 = new net.minecraft.core.BlockPos(19, 70, 24); // 10 x 5 = 50 XZ footprint

        assertEquals("getFloorFootprintArea", TownsteadBinding.resolveBuildingSizeMethod(StubBuilding785.class).getName());
        assertEquals(144, TownsteadBinding.extractBuildingSize(new StubBuilding785(), null, p0, p1));
        assertEquals(Integer.MAX_VALUE, TownsteadBinding.extractBuildingSize(new StubBuildingHuge(), null, p0, p1));

        assertEquals("getBlockCount", TownsteadBinding.resolveBuildingSizeMethod(StubBuildingBlockCount.class).getName());
        assertEquals(312, TownsteadBinding.extractBuildingSize(new StubBuildingBlockCount(), null, p0, p1));

        assertEquals("getSize", TownsteadBinding.resolveBuildingSizeMethod(StubBuildingLegacy.class).getName());
        assertEquals(64, TownsteadBinding.extractBuildingSize(new StubBuildingLegacy(), null, p0, p1));

        assertEquals(null, TownsteadBinding.resolveBuildingSizeMethod(StubBuildingNoSize.class));
        assertEquals(50, TownsteadBinding.extractBuildingSize(new StubBuildingNoSize(), null, p0, p1));
    }

    @Test
    void stagedUpstreamMca785BuildingExposesFloorFootprintAreaAndBlockCount() throws Exception {
        java.nio.file.Path jar = java.nio.file.Path.of(
                "/home/otectus/.gemini/antigravity-cli/brain/0d0dc4a2-ee77-4e7a-89b0-81db2567bfee/scratch/upstream-mca/jars/mca-neoforge-7.8.5+1.21.1.jar");
        Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(jar));
        try (var zip = new java.util.zip.ZipFile(jar.toFile())) {
            var entry = zip.getEntry("net/conczin/mca/server/world/data/Building.class");
            assertTrue(entry != null, "Expected net.conczin.mca.server.world.data.Building in MCA 7.8.5");
            java.util.Set<String> methods = new java.util.HashSet<>();
            try (var in = zip.getInputStream(entry)) {
                new org.objectweb.asm.ClassReader(in).accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.MethodVisitor visitMethod(int access, String name, String desc, String sig, String[] ex) {
                        methods.add(name + desc);
                        return null;
                    }
                }, org.objectweb.asm.ClassReader.SKIP_CODE | org.objectweb.asm.ClassReader.SKIP_DEBUG | org.objectweb.asm.ClassReader.SKIP_FRAMES);
            }
            assertTrue(methods.contains("getFloorFootprintArea()J"), "MCA 7.8.5 Building must expose getFloorFootprintArea()J");
            assertTrue(methods.contains("getBlockCount()I"), "MCA 7.8.5 Building must expose getBlockCount()I");
        }
    }
}
