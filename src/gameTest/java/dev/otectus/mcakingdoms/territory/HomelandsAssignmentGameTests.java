package dev.otectus.mcakingdoms.territory;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.McaKingdoms;
import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.Registration;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.VillageFootprint;
import dev.otectus.mcakingdoms.api.event.SettlementMutationPreflightEvent;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.core.TerritoryGameTestBridge;
import dev.otectus.mcakingdoms.document.DocumentService;
import dev.otectus.mcakingdoms.politics.GovernmentService;
import dev.otectus.mcakingdoms.warfare.WarfareControlTestBridge;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Verifies placement-point detector invariance, late attachment & bounds preservation, negative start chunks,
 * explicit/resolver overrides, merge lock inheritance & preflight veto, and gameplay homeland immutability.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class HomelandsAssignmentGameTests {
    private record Crossing(ChunkPos sideAChunk, BlockPos sideBPos, ResourceLocation sideAKingdom, ResourceLocation sideBKingdom,
                            VillageFootprint footprint) {
    }

    private static KingdomsServiceImpl service(GameTestHelper h) {
        if (McaKingdomsApi.get(h.getLevel().getServer()) instanceof KingdomsServiceImpl impl) {
            impl.initializeHomelands();
            return impl;
        }
        throw new GameTestAssertException("Expected KingdomsServiceImpl");
    }

    private static void check(boolean cond, String message) {
        if (!cond) throw new GameTestAssertException(message);
    }

    private static Crossing findCrossing(ServerLevel level, HomelandLayout layout, int startChunkZ, String tag) {
        for (int cz = startChunkZ; cz <= startChunkZ + 200; cz += 10) {
            for (int cx = -600; cx < 600; cx++) {
                int ax = 16 * cx + 8;
                int az = 16 * cz + 8;
                int bx = 16 * (cx + 1) + 8;
                ResourceLocation kA = layout.at(ax, az);
                ResourceLocation kB = layout.at(bx, az);
                if (!kA.equals(kB)) {
                    ChunkPos start = new ChunkPos(cx, cz);
                    BoundingBox box = new BoundingBox(16 * cx - 8, 56, 16 * cz - 8,
                            16 * (cx + 1) + 24, 80, 16 * cz + 24);
                    VillageFootprint fp = new VillageFootprint(
                            level.dimension(),
                            ResourceLocation.fromNamespaceAndPath("minecraft", "village_plains"),
                            start,
                            box);
                    return new Crossing(start, new BlockPos(bx, 64, az), kA, kB, fp);
                }
            }
        }
        throw new GameTestAssertException("No adjacent chunk crossing found near cz=" + startChunkZ + " (" + tag + ")");
    }

    private static Registration registerFootprints(KingdomsServiceImpl impl, String name, VillageFootprint... fps) {
        List<VillageFootprint> list = List.of(fps);
        return impl.registerVillageFootprintSource(
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_assign_" + name),
                (lvl, pos, margin) -> list.stream()
                        .filter(fp -> fp.dimension().equals(lvl.dimension())
                                && fp.box().inflatedBy(margin).isInside(pos))
                        .toList());
    }

    @GameTest(template = "empty", batch = "homelands_assignment")
    public static void boundarySettlementResolvesIdenticallyAcrossDetectorOrder(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        HomelandLayout layout = impl.layoutFor(level.dimension()).orElseThrow();

        Crossing cStruct = findCrossing(level, layout, -160, "struct_first");
        Crossing cPoi = findCrossing(level, layout, -80, "poi_first");
        Crossing cManual = findCrossing(level, layout, 10, "manual_first");

        try (Registration ignored = registerFootprints(impl, "order_all",
                cStruct.footprint(), cPoi.footprint(), cManual.footprint())) {

            // 1. Structure first
            SettlementCandidate structCand = SettlementCandidate.structure(
                    level.dimension(), cStruct.sideBPos(), 40,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"),
                    cStruct.footprint().key(), ResourceLocation.fromNamespaceAndPath("minecraft", "village_desert"));
            SettlementView s1 = impl.registerCandidate(level, structCand);
            SettlementCandidate poiInS1 = new SettlementCandidate(
                    level.dimension(), cStruct.sideBPos().offset(2, 0, 2), 32,
                    SettlementBounds.around(cStruct.sideBPos(), 32),
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "poi_cluster"), "s1_poi",
                    DetectionSource.POI, Optional.empty(), Optional.empty(), Map.of(), Optional.empty());
            SettlementView s1AfterPoi = impl.registerCandidate(level, poiInS1);
            check(s1AfterPoi.id().equals(s1.id()), "POI inside known structure created a second settlement");
            check(s1.kingdomId().equals(cStruct.sideAKingdom()),
                    "Structure-first boundary town did not classify by start-chunk side A: " + s1.kingdomId() + " vs " + cStruct.sideAKingdom());

            // 2. POI first (footprint known)
            SettlementCandidate poiFirstCand = new SettlementCandidate(
                    level.dimension(), cPoi.sideBPos(), 32,
                    SettlementBounds.around(cPoi.sideBPos(), 32),
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "poi_cluster"), "s2_poi_first",
                    DetectionSource.POI, Optional.empty(), Optional.empty(), Map.of(), Optional.empty());
            SettlementView s2 = impl.registerCandidate(level, poiFirstCand);
            SettlementCandidate structFollowsS2 = SettlementCandidate.structure(
                    level.dimension(), cPoi.sideBPos(), 40,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"),
                    cPoi.footprint().key(), null);
            SettlementView s2AfterStruct = impl.registerCandidate(level, structFollowsS2);
            check(s2AfterStruct.id().equals(s2.id()), "Structure after attached POI created a second settlement");
            check(s2.kingdomId().equals(cPoi.sideAKingdom()),
                    "POI-first inside known footprint did not take start-chunk kingdom " + cPoi.sideAKingdom());

            // 3. Manual first inside footprint
            SettlementView s3 = impl.registerCandidate(level, SettlementCandidate.manual(
                    level.dimension(), cManual.sideBPos(), 32,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "manual_test"), "s3_manual_first", "Manual Boundary " + UUID.randomUUID().toString().substring(0, 6)));
            SettlementView s3AfterStruct = impl.registerCandidate(level, SettlementCandidate.structure(
                    level.dimension(), cManual.sideBPos(), 40,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"),
                    cManual.footprint().key(), null));
            check(s3AfterStruct.id().equals(s3.id()), "Structure after manual-first inside footprint created a second settlement");
            check(s3.kingdomId().equals(cManual.sideAKingdom()),
                    "Manual-first inside known footprint did not take start-chunk kingdom " + cManual.sideAKingdom());

            for (SettlementView v : List.of(s1, s2, s3)) {
                PlacementPoint pt = TerritoryGameTestBridge.placementOf(impl, v.id())
                        .orElseThrow(() -> new GameTestAssertException("Missing persisted PlacementPoint on " + v.id()));
                check(pt.kind() == PlacementPoint.Kind.STRUCTURE_START, "Expected STRUCTURE_START placement, got " + pt.kind());
            }
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_assignment")
    public static void lateAttachmentAndBoundsExpansionPreserveAnonymousPoiAssignment(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        HomelandLayout layout = impl.layoutFor(level.dimension()).orElseThrow();
        Crossing c = findCrossing(level, layout, 90, "late_attach");

        // 1. Register anonymous POI on side B while NO VillageFootprint exists yet.
        SettlementCandidate anonPoi = new SettlementCandidate(
                level.dimension(), c.sideBPos(), 32,
                SettlementBounds.around(c.sideBPos(), 32),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "poi_cluster"), "late_anon_" + c.sideBPos().asLong(),
                DetectionSource.POI, Optional.empty(), Optional.empty(), Map.of(), Optional.empty());
        SettlementView initial = impl.registerCandidate(level, anonPoi);
        check(initial.kingdomId().equals(c.sideBKingdom()), "Anonymous POI should resolve to side B kingdom");
        PlacementPoint beforePlacement = TerritoryGameTestBridge.placementOf(impl, initial.id()).orElseThrow();
        check(beforePlacement.kind() == PlacementPoint.Kind.ANCHOR, "Anonymous POI should persist ANCHOR placement");

        // 2. Later register footprint (startChunk on side A) + observe structure & expand bounds.
        try (Registration ignored = registerFootprints(impl, "late_attach", c.footprint())) {
            SettlementView upgraded = impl.registerCandidate(level, new SettlementCandidate(
                    level.dimension(), c.sideBPos(), 96,
                    SettlementBounds.around(c.sideBPos(), 96),
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"), c.footprint().key(),
                    DetectionSource.STRUCTURE, Optional.empty(), Optional.empty(), Map.of(), Optional.empty()));
            check(upgraded.id().equals(initial.id()), "Late structure attachment failed to unify UUID");
            check(upgraded.kingdomId().equals(c.sideBKingdom()), "Late structure attachment rewrote anonymous settlement kingdom");
            check(upgraded.bounds().spanX() >= 192 || upgraded.radius() >= 96, "Bounds expansion did not apply");

            PlacementPoint afterPlacement = TerritoryGameTestBridge.placementOf(impl, initial.id()).orElseThrow();
            check(afterPlacement.equals(beforePlacement), "Original ANCHOR placement changed on late attachment: " + afterPlacement);

            KingdomsServiceImpl.DebugReport dbg = impl.debugReport(initial.id());
            check(!dbg.notes().isEmpty(), "Expected debugReport to note placement/late-attachment difference");
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_assignment")
    public static void negativeStartChunksOverridesMergeLockCarryOverAndPreflightVeto(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        HomelandLayout layout = impl.layoutFor(level.dimension()).orElseThrow();

        // Negative start chunk placement check
        ChunkPos negChunk = new ChunkPos(-17, -23);
        BlockPos negPos = new BlockPos(16 * negChunk.x + 12, 64, 16 * negChunk.z + 12);
        BoundingBox negBox = new BoundingBox(16 * negChunk.x, 50, 16 * negChunk.z,
                16 * negChunk.x + 32, 80, 16 * negChunk.z + 32);
        VillageFootprint negFp = new VillageFootprint(
                level.dimension(), ResourceLocation.fromNamespaceAndPath("minecraft", "village_taiga"), negChunk, negBox);
        try (Registration ignored = registerFootprints(impl, "neg_fp", negFp)) {
            SettlementView negView = impl.registerCandidate(level, SettlementCandidate.structure(
                    level.dimension(), negPos, 40,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"), negFp.key(), null));
            PlacementPoint negPt = TerritoryGameTestBridge.placementOf(impl, negView.id()).orElseThrow();
            check(negPt.x() == 16 * negChunk.x + 8 && negPt.z() == 16 * negChunk.z + 8,
                    "Negative start-chunk placement wrong: " + negPt);
            check(negPt.x() < 0 && negPt.z() < 0, "Expected negative placement coordinates");
        }

        // Explicit & Resolver overrides + Unique names
        BlockPos ovrPos = new BlockPos(72_000, 64, 72_000);
        ResourceLocation explicitK = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "anemosia");
        SettlementCandidate explicitCand = new SettlementCandidate(
                level.dimension(), ovrPos, 32, SettlementBounds.around(ovrPos, 32),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "addon_test"), "ovr_explicit_" + UUID.randomUUID(),
                DetectionSource.EXTERNAL, Optional.empty(), Optional.of(explicitK), Map.of(), Optional.of("Twinbridge"));
        SettlementView explicitView = impl.registerCandidate(level, explicitCand);
        check(explicitView.kingdomId().equals(explicitK), "Explicit kingdom did not override HOMELAND");

        SettlementView sameNameSecond = impl.registerCandidate(level, new SettlementCandidate(
                level.dimension(), ovrPos.offset(300, 0, 0), 32,
                SettlementBounds.around(ovrPos.offset(300, 0, 0), 32),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "addon_test"), "ovr_same_name_" + UUID.randomUUID(),
                DetectionSource.EXTERNAL, Optional.empty(), Optional.of(explicitK), Map.of(), Optional.empty()));
        check(!sameNameSecond.displayName().equals(explicitView.displayName())
                        && !sameNameSecond.slug().equals(explicitView.slug()),
                "Unique name generation failed to deduplicate");

        // Merge lock carry-over (survivor retains own placement while inheriting locked kingdom + HomelandEvidence) + redirect
        BlockPos survPos = new BlockPos(74_000, 64, 74_000);
        ResourceLocation localK = layout.at(survPos.getX(), survPos.getZ());
        Crossing mergeCross = findCrossing(level, layout, 200, "merge_loser");
        BlockPos loserPos = mergeCross.sideAKingdom().equals(localK)
                ? mergeCross.sideBPos()
                : new BlockPos(16 * mergeCross.sideAChunk().x + 8, 64, 16 * mergeCross.sideAChunk().z + 8);
        ResourceLocation lockedK = layout.at(loserPos.getX(), loserPos.getZ());
        check(!lockedK.equals(localK), "Expected loser homeland to differ from survivor homeland");

        SettlementView survivor = impl.registerCandidate(level, SettlementCandidate.manual(
                level.dimension(), survPos, 32, ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_merge"),
                "merge_surv_" + UUID.randomUUID(), null));
        SettlementView loser = impl.registerCandidate(level, new SettlementCandidate(
                level.dimension(), loserPos, 32, SettlementBounds.around(loserPos, 32),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_merge"), "merge_loser_" + UUID.randomUUID(),
                DetectionSource.POI, Optional.empty(), Optional.empty(), Map.of(), Optional.empty()));
        impl.setLocks(loser.id(), false, true);
        PlacementPoint survBefore = TerritoryGameTestBridge.placementOf(impl, survivor.id()).orElseThrow();

        SettlementView merged = TerritoryGameTestBridge.mergeCarryingLocks(impl, loser.id(), survivor.id());
        check(merged.kingdomId().equals(lockedK), "Survivor did not inherit locked kingdom from merged record");
        check(merged.kingdomLocked(), "Merged survivor did not carry over kingdom lock");
        check(TerritoryGameTestBridge.placementOf(impl, merged.id()).orElseThrow().equals(survBefore),
                "Merge changed survivor placement point");
        check(TerritoryGameTestBridge.evidenceOf(impl, merged.id()).map(HomelandEvidence::inherited).orElse(false),
                "Inherited lock evidence not flagged as inherited");
        check(impl.resolveSettlementId(loser.id()).equals(survivor.id()), "Retired id did not redirect to survivor");

        // Merge preflight veto leaves both intact
        Consumer<SettlementMutationPreflightEvent> veto = event -> {
            if (event.mergeTarget().isPresent()) event.reject("Test merge preflight veto");
        };
        NeoForge.EVENT_BUS.addListener(veto);
        try {
            SettlementView m1 = impl.registerCandidate(level, SettlementCandidate.manual(
                    level.dimension(), new BlockPos(76_500, 64, 74_000), 32,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_veto"), "veto_1_" + UUID.randomUUID(), null));
            SettlementView m2 = impl.registerCandidate(level, SettlementCandidate.manual(
                    level.dimension(), new BlockPos(77_500, 64, 74_000), 32,
                    ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_veto"), "veto_2_" + UUID.randomUUID(), null));
            boolean threw = false;
            try {
                impl.merge(m1.id(), m2.id());
            } catch (IllegalArgumentException expected) {
                threw = true;
            }
            check(threw, "Merge preflight veto was ignored");
            check(impl.resolveSettlementId(m1.id()).equals(m1.id()), "Vetoed merge created a redirect");
        } finally {
            NeoForge.EVENT_BUS.unregister(veto);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_assignment")
    public static void seatMoveOccupationAndHeraldryLeaveHomelandLookupFixed(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        var server = level.getServer();

        BlockPos pos = new BlockPos(79_000, 64, 79_000);
        KingdomsServiceImpl.HomelandLookup before = impl.lookupHomeland(level.dimension(), pos.getX(), pos.getZ());
        check(before.defined() && before.kingdomId().isPresent(), "Expected defined homeland at probe");

        SettlementView town = impl.registerCandidate(level, SettlementCandidate.manual(
                level.dimension(), pos, 48, ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_gp"),
                "gp_town_" + UUID.randomUUID(), null));

        String kStr = before.kingdomId().get().toString();
        FakePlayer op = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "GpTester")) {
            @Override
            public boolean hasPermissions(int perm) {
                return perm <= 2;
            }
        };
        op.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);

        // 1. Found / move government seat on town
        if (KingdomsPoliticsApi.get(server) instanceof GovernmentService politics) {
            Politics.Action act = politics.government(kStr).isEmpty() ? Politics.Action.BOOTSTRAP : Politics.Action.SEAT;
            String govDef = kStr + "_charter";
            if (McaKingdoms.POLITICS.available(govDef)) {
                politics.execute(op, new Politics.Request(
                        UUID.randomUUID(), politics.revision(), act, kStr,
                        govDef, town.id().toString(),
                        new Politics.Person(op.getUUID(), Politics.Kind.PLAYER),
                        "", "", "", 0, 0, 0));
            }
        }

        // 2. Record occupation state in ControlSavedData
        WarfareControlTestBridge.recordTestOccupation(server, town.id(), pos, kStr, "mcakingdoms:madera");

        // 3. Customize heraldry colors via DocumentService (when heraldry config enabled)
        if (dev.otectus.mcakingdoms.heraldry.HeraldryConfig.enabled()) {
            DocumentService.chooseColours(op, kStr, DyeColor.BLUE, DyeColor.YELLOW);
        }

        KingdomsServiceImpl.HomelandLookup after = impl.lookupHomeland(level.dimension(), pos.getX(), pos.getZ());
        check(after.kingdomId().equals(before.kingdomId()) && after.layoutRevision().equals(before.layoutRevision()),
                "Gameplay state mutated homeland lookup");
        h.succeed();
    }
}
