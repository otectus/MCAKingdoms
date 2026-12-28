package dev.otectus.mcakingdoms.territory;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.McaKingdoms;
import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.KingdomResolution;
import dev.otectus.mcakingdoms.api.KingdomResolver;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.Registration;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Verifies HOMELANDS biome/style independence, BIOME golden preservation, and Millenaire legacy preview separation.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class HomelandsClassificationGameTests {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static KingdomsServiceImpl service(GameTestHelper h) {
        if (McaKingdomsApi.get(h.getLevel().getServer()) instanceof KingdomsServiceImpl impl) {
            impl.setEffectiveTerritoryModeForTesting(TerritoryMode.HOMELANDS);
            impl.initializeHomelands();
            return impl;
        }
        throw new GameTestAssertException("Expected KingdomsServiceImpl");
    }

    private static void check(boolean cond, String message) {
        if (!cond) throw new GameTestAssertException(message);
    }

    @GameTest(template = "empty", batch = "homelands_classification")
    public static void homelandWinnersIgnoreBiomeAndStyleHintsAndMatchLegacyComparison(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        HomelandLayout layout = impl.layoutFor(level.dimension())
                .orElseThrow(() -> new GameTestAssertException("Overworld HomelandLayout unavailable"));

        // Collect distinct homeland coordinates dynamically on any world seed (2D scan prevents rare 1D horizontal stripe hits).
        Map<ResourceLocation, BlockPos> sampleAnchors = new LinkedHashMap<>();
        int[] zRows = {16_000, 12_000, 8_000, 4_000, -4_000, -12_000};
        for (int z : zRows) {
            for (int x = -12_288; x <= 12_288 && sampleAnchors.size() < 4; x += 256) {
                BlockPos pos = new BlockPos(x, 64, z);
                sampleAnchors.putIfAbsent(layout.at(pos.getX(), pos.getZ()), pos);
            }
            if (sampleAnchors.size() >= 4) break;
        }
        check(sampleAnchors.size() >= 2, "Expected at least 2 distinct homeland regions across 24k scan");

        StringBuilder comparisonLog = new StringBuilder("Before/After comparison at identical coordinates (BIOME vs HOMELANDS):\n");
        for (Map.Entry<ResourceLocation, BlockPos> entry : sampleAnchors.entrySet()) {
            BlockPos pos = entry.getValue();
            SettlementCandidate plain = SettlementCandidate.structure(
                    level.dimension(), pos, 48,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"),
                    "gt_cls:" + pos.getX(), null);
            SettlementCandidate desertStyle = SettlementCandidate.structure(
                    level.dimension(), pos, 48,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"),
                    "gt_cls_desert:" + pos.getX(), ResourceLocation.fromNamespaceAndPath("minecraft", "village_desert"));
            SettlementCandidate taigaStyle = SettlementCandidate.structure(
                    level.dimension(), pos, 48,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"),
                    "gt_cls_taiga:" + pos.getX(), ResourceLocation.fromNamespaceAndPath("minecraft", "village_taiga"));

            KingdomResolution rPlain = impl.previewResolution(level, plain);
            KingdomResolution rDesert = impl.previewResolution(level, desertStyle);
            KingdomResolution rTaiga = impl.previewResolution(level, taigaStyle);

            check(rPlain.source() == AssignmentSource.HOMELAND, "Expected HOMELAND source, got " + rPlain.source());
            check(rPlain.decisiveBiome().isEmpty(), "Expected empty decisiveBiome for HOMELAND");
            check(rPlain.priority() == 0, "Expected priority 0 for HOMELAND, got " + rPlain.priority());
            check(Math.abs(rPlain.confidence() - 1.0) < 1e-9, "Expected confidence 1.0 for HOMELAND");
            check(rPlain.kingdomId().equals(entry.getKey()), "Expected " + entry.getKey() + ", got " + rPlain.kingdomId());
            check(rDesert.kingdomId().equals(rPlain.kingdomId()), "Style hint changed HOMELAND winner");
            check(rTaiga.kingdomId().equals(rPlain.kingdomId()), "Taiga hint changed HOMELAND winner");

            KingdomResolution legacy = impl.previewLegacyBiomeResolution(level, desertStyle);
            comparisonLog.append(String.format("  pos=(%d,%d) BIOME=(%s via %s) -> HOMELAND=(%s via %s)%n",
                    pos.getX(), pos.getZ(), legacy.kingdomId(), legacy.source(), rPlain.kingdomId(), rPlain.source()));
        }
        LOGGER.info("[MCA: Kingdoms] {}", comparisonLog);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_classification")
    public static void uniformBiomeWorldGridDiffersAndBiomeModeMatchesGoldenSnapshot(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();

        Set<ResourceLocation> homelandWinners = new LinkedHashSet<>();
        for (int x = -8192; x <= 8192; x += 1024) {
            SettlementCandidate cand = new SettlementCandidate(
                    level.dimension(), new BlockPos(x, 64, 4096), 48,
                    SettlementBounds.around(new BlockPos(x, 64, 4096), 48),
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_grid"), "grid:" + x,
                    DetectionSource.POI, Optional.empty(), Optional.empty(), Map.of(), Optional.empty());
            homelandWinners.add(impl.previewResolution(level, cand).kingdomId());
        }
        check(homelandWinners.size() >= 2,
                "Expected multiple regional kingdoms on uniform GameTest biome grid, got " + homelandWinners);

        // Toggle BIOME mode temporarily and verify exact parity with DefinitionSnapshot.resolve.
        impl.setEffectiveTerritoryModeForTesting(TerritoryMode.BIOME);
        try {
            BlockPos probe = new BlockPos(1024, 64, 4096);
            SettlementCandidate cand = SettlementCandidate.structure(
                    level.dimension(), probe, 48,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"),
                    "gt_biome_probe", ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"));
            KingdomResolution viaService = impl.previewResolution(level, cand);
            KingdomResolution golden = McaKingdoms.DEFINITIONS.snapshot().resolve(level, cand);
            check(viaService.source() != AssignmentSource.HOMELAND, "BIOME mode returned HOMELAND source");
            check(viaService.equals(golden), "BIOME mode diverged from DefinitionSnapshot.resolve: " + viaService + " vs " + golden);
        } finally {
            impl.setEffectiveTerritoryModeForTesting(TerritoryMode.HOMELANDS);
            impl.initializeHomelands();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_classification")
    public static void millenaireLegacyPreviewRetainsResolversWhileHomelandsIsActive(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        BlockPos pos = new BlockPos(2048, 64, 18_000);
        ResourceLocation overrideKingdom = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "lunari");
        ResourceLocation resolverId = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_legacy_resolver");

        SettlementCandidate targeted = SettlementCandidate.manual(
                level.dimension(), pos, 32,
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "millenaire"), "gt_millenaire_legacy", null);
        SettlementCandidate untargeted = SettlementCandidate.manual(
                level.dimension(), pos.offset(64, 0, 0), 32,
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "millenaire"), "gt_millenaire_other", null);

        try (Registration ignored = impl.registerKingdomResolver(resolverId, (lvl, cand) -> {
            if ("gt_millenaire_legacy".equals(cand.sourceKey())) {
                return Optional.of(new KingdomResolution(
                        overrideKingdom, AssignmentSource.ADDON, Optional.empty(), 99, 1.0,
                        java.util.List.of("test legacy resolver")));
            }
            return Optional.empty();
        })) {
            KingdomResolution withResolver = impl.previewLegacyBiomeResolution(level, targeted);
            check(withResolver.kingdomId().equals(overrideKingdom) && withResolver.source() == AssignmentSource.ADDON,
                    "Legacy preview dropped registered KingdomResolver: " + withResolver);

            KingdomResolution plainLegacy = impl.previewLegacyBiomeResolution(level, untargeted);
            check(plainLegacy.source() != AssignmentSource.HOMELAND,
                    "Millenaire legacy preview returned HOMELAND while biome preview was requested");
        }
        h.succeed();
    }
}
