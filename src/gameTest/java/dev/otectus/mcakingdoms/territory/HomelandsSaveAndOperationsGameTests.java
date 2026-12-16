package dev.otectus.mcakingdoms.territory;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.event.SettlementKingdomChangedEvent;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.core.TerritoryGameTestBridge;
import dev.otectus.mcakingdoms.core.TerritoryReviewService;
import dev.otectus.mcakingdoms.data.DefinitionSnapshot;
import dev.otectus.mcakingdoms.data.DefinitionTestBridge;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.network.HomelandMapPacket;
import dev.otectus.mcakingdoms.persistence.FaultPoints;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Verifies bootstrapped Schema 1->2 upgrade & malformed record refusal, FaultPoints atomic rollback,
 * missing-definition polygon reservation & reload recovery, operator review/token security/partial-page failure,
 * and knowledge-filtered Homelands map visibility without discovery leaks.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class HomelandsSaveAndOperationsGameTests {
    private static final Logger LOGGER = LogUtils.getLogger();

    private static KingdomsServiceImpl service(GameTestHelper h) {
        if (McaKingdomsApi.get(h.getLevel().getServer()) instanceof KingdomsServiceImpl impl) {
            impl.initializeHomelands();
            return impl;
        }
        throw new GameTestAssertException("Expected KingdomsServiceImpl");
    }

    private static FakePlayer player(ServerLevel level, String name, boolean operator) {
        return new FakePlayer(level, new GameProfile(UUID.randomUUID(), name)) {
            @Override
            public boolean hasPermissions(int perm) {
                return operator && perm <= 2;
            }
        };
    }

    private static void check(boolean cond, String message) {
        if (!cond) throw new GameTestAssertException(message);
    }

    @GameTest(template = "empty", batch = "homelands_save")
    public static void bootstrappedSchemaUpgradeAndMalformedRecordRefusal(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();

        ListTag list = new ListTag();
        list.add(TerritoryGameTestBridge.makeLegacyRecordTag(
                level.dimension(), new BlockPos(100, 64, 100),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"), "Oldford", "oldford",
                AssignmentSource.EXACT_BIOME, DetectionSource.STRUCTURE, false));
        list.add(TerritoryGameTestBridge.makeLegacyRecordTag(
                level.dimension(), new BlockPos(400, 64, 400),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum"), "Crownkeep", "crownkeep",
                AssignmentSource.MANUAL, DetectionSource.MANUAL, true));

        // Build clean Schema 1 CompoundTag directly
        CompoundTag v1 = new CompoundTag();
        v1.putInt("Schema", 1);
        v1.putLong("Revision", 9L);
        v1.putInt("Reconciled", 1);
        v1.put("Settlements", list);
        v1.put("Redirects", new ListTag());

        var loaded = TerritoryGameTestBridge.loadRoot(v1);
        check(!TerritoryGameTestBridge.isRefused(loaded), "Valid Schema 1 root was refused");
        CompoundTag resavedV1 = TerritoryGameTestBridge.saveRoot(loaded);
        check(resavedV1.getInt("Schema") == 1 && !resavedV1.contains("Homelands"), "Schema 1 mutated without profile");

        // Malformed Placement tag type on populated record -> refused fail-closed
        CompoundTag badPlacement = v1.copy();
        badPlacement.getList("Settlements", Tag.TAG_COMPOUND).getCompound(0).put("Placement", StringTag.valueOf("bad"));
        check(TerritoryGameTestBridge.isRefused(TerritoryGameTestBridge.loadRoot(badPlacement)),
                "Malformed Placement tag was not refused fail-closed");

        // Malformed HomelandEvidence tag type on populated record -> refused fail-closed
        CompoundTag badEvidence = v1.copy();
        badEvidence.getList("Settlements", Tag.TAG_COMPOUND).getCompound(0).put("HomelandEvidence", IntTag.valueOf(7));
        check(TerritoryGameTestBridge.isRefused(TerritoryGameTestBridge.loadRoot(badEvidence)),
                "Malformed HomelandEvidence tag was not refused fail-closed");

        // FaultPoints rollback test during profile write
        long revBefore = impl.revision();
        HomelandProfile beforeProfile = impl.getHomelandDiagnostic().profile().orElseThrow();
        FaultPoints.failForTests("settlements.root.write");
        try {
            boolean threw = false;
            try {
                HomelandProfile next = HomelandProfile.createV1(
                        beforeProfile.layoutRevision() + 1L,
                        beforeProfile.originX(),
                        beforeProfile.originZ(),
                        beforeProfile.spacing(),
                        beforeProfile.kingdomIds(),
                        level.getSeed());
                TerritoryGameTestBridge.applyProfile(impl, next);
            } catch (RuntimeException expected) {
                threw = true;
            }
            check(threw, "FaultPoints did not trigger failure during settlements.root.write");
            check(impl.getHomelandDiagnostic().profile().orElseThrow().layoutRevision() == beforeProfile.layoutRevision(),
                    "Profile revision leaked after failed write rollback");
            check(impl.revision() == revBefore, "Service revision mutated after rollback");
        } finally {
            FaultPoints.failForTests();
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_save")
    public static void missingFrozenDefinitionReservesPolygonAndRecoversOnReload(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        HomelandLayout layout = impl.layoutFor(level.dimension()).orElseThrow();

        ResourceLocation missingId = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "shimaguni");
        BlockPos shimaguniPos = null;
        BlockPos controlPos = null;
        ResourceLocation controlKingdom = null;
        for (int x = -16_384; x <= 16_384; x += 256) {
            for (int z = -16_384; z <= 16_384; z += 256) {
                ResourceLocation here = layout.at(x, z);
                if (here.equals(missingId) && shimaguniPos == null) {
                    shimaguniPos = new BlockPos(x, 64, z);
                } else if (!here.equals(missingId) && controlPos == null) {
                    controlPos = new BlockPos(x, 64, z);
                    controlKingdom = here;
                }
                if (shimaguniPos != null && controlPos != null) break;
            }
            if (shimaguniPos != null && controlPos != null) break;
        }
        check(shimaguniPos != null && controlPos != null, "Could not locate shimaguni and control polygons");

        DefinitionSnapshot original = DefinitionTestBridge.currentSnapshot();
        int settlementsBefore = TerritoryGameTestBridge.settlementCount(impl);
        try {
            DefinitionTestBridge.installSnapshotWithoutKingdom(missingId);
            impl.definitionsReloaded();

            KingdomView missingView = impl.getKingdom(missingId).orElseThrow();
            check(!missingView.defined(), "Expected MissingKingdomView when definition omitted");

            var shimaLookup = impl.lookupHomeland(level.dimension(), shimaguniPos.getX(), shimaguniPos.getZ());
            check(shimaLookup.kingdomId().equals(Optional.of(missingId)) && !shimaLookup.defined(),
                    "Missing polygon should remain reserved as missingId with defined=false: " + shimaLookup);

            var ctrlLookup = impl.lookupHomeland(level.dimension(), controlPos.getX(), controlPos.getZ());
            check(ctrlLookup.kingdomId().equals(Optional.of(controlKingdom)) && ctrlLookup.defined(),
                    "Other polygons should remain intact when one definition is missing");

            // Discovery around missing polygon defers safely without creating an invalid record.
            impl.discover(level, shimaguniPos, 0);
            check(TerritoryGameTestBridge.settlementCount(impl) == settlementsBefore,
                    "Discovery created a settlement inside a missing-definition polygon");
        } finally {
            DefinitionTestBridge.restoreSnapshot(original);
            impl.definitionsReloaded();
        }
        check(impl.getKingdom(missingId).map(KingdomView::defined).orElse(false),
                "Reload recovery did not restore missing kingdom definition");
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_save")
    public static void operatorReviewTokenSecurityAndPartialPageFailure(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        HomelandLayout layout = impl.layoutFor(level.dimension()).orElseThrow();
        TerritoryReviewService review = impl.territoryReview();

        BlockPos oldSpawn = level.getSharedSpawnPos();
        HomelandProfile beforeProfile = impl.getHomelandDiagnostic().profile().orElseThrow();
        FakePlayer op = player(level, "HomelandOp", true);
        FakePlayer otherOp = player(level, "HomelandOpTwo", true);
        FakePlayer nonOp = player(level, "HomelandCitizen", false);

        // Moving shared spawn later must never alter saved origin or previewLayout origin
        level.setDefaultSpawnPos(new BlockPos(5000, 64, -5000), 0.0F);
        Consumer<SettlementKingdomChangedEvent> listener = null;
        try {
            var preview = review.previewLayout(op.createCommandSourceStack().withPermission(2));
            check(preview.originX() == beforeProfile.originX() && preview.originZ() == beforeProfile.originZ(),
                    "previewLayout drifted to new world spawn instead of saved original origin");

            // Unauthorized player refused
            boolean denied = false;
            try {
                review.reviewPage(nonOp.createCommandSourceStack().withPermission(0), 1);
            } catch (IllegalArgumentException | IllegalStateException expected) {
                denied = true;
            }
            check(denied, "Non-operator was permitted to run territory reviewPage");

            // Seed isolated test records far out in the dimension
            BlockPos p1 = new BlockPos(92_000, 64, 92_000);
            BlockPos p2 = new BlockPos(93_500, 64, 92_000);
            BlockPos p3 = new BlockPos(94_500, 64, 92_000);
            BlockPos pLocked = new BlockPos(95_500, 64, 92_000);
            BlockPos pManual = new BlockPos(96_500, 64, 92_000);
            BlockPos pSame = new BlockPos(98_000, 64, 92_000);

            ResourceLocation target1 = layout.at(p1.getX(), p1.getZ());
            ResourceLocation wrong1 = target1.getPath().equals("yew")
                    ? ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum") : ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew");
            ResourceLocation target2 = layout.at(p2.getX(), p2.getZ());
            ResourceLocation wrong2 = target2.getPath().equals("yew")
                    ? ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum") : ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew");
            ResourceLocation target3 = layout.at(p3.getX(), p3.getZ());
            ResourceLocation wrong3 = target3.getPath().equals("yew")
                    ? ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum") : ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew");
            ResourceLocation targetLocked = layout.at(pLocked.getX(), pLocked.getZ());
            ResourceLocation wrongLocked = targetLocked.getPath().equals("yew")
                    ? ResourceLocation.fromNamespaceAndPath("mcakingdoms", "madera") : ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew");
            ResourceLocation targetManual = layout.at(pManual.getX(), pManual.getZ());
            ResourceLocation wrongManual = targetManual.getPath().equals("yew")
                    ? ResourceLocation.fromNamespaceAndPath("mcakingdoms", "lunari") : ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew");
            ResourceLocation targetSame = layout.at(pSame.getX(), pSame.getZ());

            UUID rec1Id = TerritoryGameTestBridge.addLegacyRecord(impl, level.dimension(), p1, wrong1, "AutoOne", "auto_one_gt",
                    AssignmentSource.EXACT_BIOME, DetectionSource.STRUCTURE, false);
            UUID rec2Id = TerritoryGameTestBridge.addLegacyRecord(impl, level.dimension(), p2, wrong2, "AutoTwo", "auto_two_gt",
                    AssignmentSource.EXACT_BIOME, DetectionSource.STRUCTURE, false);
            UUID rec3Id = TerritoryGameTestBridge.addLegacyRecord(impl, level.dimension(), p3, wrong3, "AutoThree", "auto_three_gt",
                    AssignmentSource.EXACT_BIOME, DetectionSource.STRUCTURE, false);
            UUID recLockedId = TerritoryGameTestBridge.addLegacyRecord(impl, level.dimension(), pLocked, wrongLocked, "LockedKeep", "locked_keep_gt",
                    AssignmentSource.EXACT_BIOME, DetectionSource.STRUCTURE, true);
            UUID recManualId = TerritoryGameTestBridge.addLegacyRecord(impl, level.dimension(), pManual, wrongManual, "ManualKeep", "manual_keep_gt",
                    AssignmentSource.MANUAL, DetectionSource.MANUAL, false);
            TerritoryGameTestBridge.addLegacyRecord(impl, level.dimension(), pSame, targetSame, "AlreadyMatched", "already_matched_gt",
                    AssignmentSource.EXACT_BIOME, DetectionSource.STRUCTURE, false);
            var targetById = java.util.Map.of(rec1Id, target1, rec2Id, target2, rec3Id, target3);
            var wrongById = java.util.Map.of(rec1Id, wrong1, rec2Id, wrong2, rec3Id, wrong3);
            var nameById = java.util.Map.of(rec1Id, "AutoOne", rec2Id, "AutoTwo", rec3Id, "AutoThree");

            // Offline/unlisted operator FakePlayer session expiry check: stops safely without mutating
            CommandSourceStack disconnectedOpSource = op.createCommandSourceStack().withPermission(2);
            TerritoryReviewService.ReviewPage offlinePage = review.reviewPage(disconnectedOpSource, 1);
            int offlineTargetPage = 1;
            for (int p = 1; p <= offlinePage.totalPages(); p++) {
                TerritoryReviewService.ReviewPage cand = p == 1 ? offlinePage : review.reviewPage(disconnectedOpSource, p);
                if (cand.rows().stream().map(TerritoryReviewService.ReviewRow::settlementId).filter(targetById::containsKey).count() >= 2) {
                    offlinePage = cand;
                    offlineTargetPage = p;
                    break;
                }
            }
            review.setBatchIntervalTicksForTesting(1);
            review.applyBatch(disconnectedOpSource, offlinePage.token());
            review.drainBatchForTesting();
            var offlineStop = review.batchStatus();
            check(!offlineStop.running() && offlineStop.applied().isEmpty()
                            && offlineStop.stopReason().map(r -> r.contains("Operator left")).orElse(false),
                    "Expected batch to stop when initiating player is offline: " + offlineStop);

            // Server-source operator session for review & partial failure test
            CommandSourceStack opSource = level.getServer().createCommandSourceStack().withPermission(2);
            TerritoryReviewService.ReviewPage page = review.reviewPage(opSource, offlineTargetPage);
            List<UUID> onPage = page.rows().stream()
                    .map(TerritoryReviewService.ReviewRow::settlementId)
                    .filter(targetById::containsKey)
                    .toList();
            check(onPage.size() >= 2, "Expected at least 2 seeded auto records on a single review page");
            UUID firstId = onPage.get(0);
            UUID secondId = onPage.get(1);
            int targetPage = offlineTargetPage;
            check(!page.token().isBlank() && page.rows().size() <= TerritoryReviewService.PAGE_SIZE, "Invalid review page bounds");

            // Read-only guarantee: kingdoms unchanged after review
            check(impl.getSettlement(firstId).orElseThrow().kingdomId().equals(wrongById.get(firstId)),
                    "Read-only review mutated first eligible town");

            // Token binding checks: wrong actor + invalid token refused
            boolean wrongActorRefused = false;
            try {
                review.applyBatch(otherOp.createCommandSourceStack().withPermission(2), page.token());
            } catch (IllegalArgumentException expected) {
                wrongActorRefused = true;
            }
            check(wrongActorRefused, "Token accepted from a different operator");

            // Partial page failure after 1st write on this page: fail before next settlement write, verify status & recovery
            AtomicInteger changedEvents = new AtomicInteger();
            java.util.Set<UUID> pageIds = new java.util.HashSet<>(onPage);
            listener = event -> {
                if (pageIds.contains(event.settlement().id())) {
                    int n = changedEvents.incrementAndGet();
                    if (n == 1) {
                        FaultPoints.failForTests("settlements.root.write");
                    }
                }
            };
            NeoForge.EVENT_BUS.addListener(listener);
            review.setBatchIntervalTicksForTesting(1);
            review.applyBatch(opSource, page.token());
            review.drainBatchForTesting();
            FaultPoints.failForTests();

            var midStatus = review.batchStatus();
            check(midStatus.applied().contains(firstId), "Expected first eligible town applied before injected failure");
            check(midStatus.stopReason().isPresent(), "Expected stopReason after partial write failure");
            check(impl.getSettlement(firstId).orElseThrow().kingdomId().equals(targetById.get(firstId)), "firstId did not update");
            check(impl.getSettlement(firstId).orElseThrow().displayName().equals(nameById.get(firstId)), "Reclassify overwrote settlement name");
            check(impl.getSettlement(secondId).orElseThrow().kingdomId().equals(wrongById.get(secondId)), "secondId mutated despite fault failure");

            // Replay old token must be refused
            boolean replayRefused = false;
            try {
                review.applyBatch(opSource, page.token());
            } catch (IllegalArgumentException expected) {
                replayRefused = true;
            }
            check(replayRefused, "Consumed batch token was accepted twice");

            // Fresh review sees firstId as UNCHANGED and secondId still eligible, then finishes cleanly
            TerritoryReviewService.ReviewPage nextPage = review.reviewPage(opSource, targetPage);
            var start = review.applyBatch(opSource, nextPage.token());
            review.drainBatchForTesting();
            var doneStatus = review.batchStatus();
            check(doneStatus.applied().contains(secondId), "Second reviewed batch did not apply secondId: " + doneStatus);
            check(impl.getSettlement(secondId).orElseThrow().kingdomId().equals(targetById.get(secondId)), "secondId failed to reclassify to homeland");
            check(impl.getSettlement(recLockedId).orElseThrow().kingdomId().equals(wrongLocked), "Locked town was mutated by batch");
            check(impl.getSettlement(recManualId).orElseThrow().kingdomId().equals(wrongManual), "Manual town was mutated by batch");
            check(changedEvents.get() >= 2, "Expected at least 2 SettlementKingdomChangedEvents, got " + changedEvents.get());

            LOGGER.info("[MCA: Kingdoms] Upgrade dry-run summary: eligible={}, unchanged={}, skipped={}; Refused non-op/replay; Partial stop='{}'; Completed batch queued={} applied={}",
                    page.summary().eligibleCount(), page.summary().unchangedCount(), page.summary().skippedCount(),
                    midStatus.stopReason().orElse(""), start.queuedCount(), doneStatus.applied().size());
        } finally {
            FaultPoints.failForTests();
            if (listener != null) NeoForge.EVENT_BUS.unregister(listener);
            level.setDefaultSpawnPos(oldSpawn, 0.0F);
        }
        h.succeed();
    }

    @GameTest(template = "empty", batch = "homelands_save")
    public static void mapVisibilityAndHubContextRespectKnowledgeWithoutLeaks(GameTestHelper h) {
        KingdomsServiceImpl impl = service(h);
        ServerLevel level = h.getLevel();
        var server = level.getServer();

        BlockPos pos = new BlockPos(110_000, 64, 110_000);
        SettlementView town = impl.registerCandidate(level, SettlementCandidate.manual(
                level.dimension(), pos, 48, ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gt_map"),
                "map_vis_" + UUID.randomUUID(), "Whisperwatch"));

        FakePlayer alice = player(level, "MapAlice", false);
        FakePlayer bob = player(level, "MapBob", false);
        alice.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        bob.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);

        SettlementKnowledge knowledge = SettlementKnowledge.get(server);
        knowledge.discover(alice.getUUID(), town.id());

        HomelandMapPacket alicePkt = HomelandMapService.buildReadyPacketForTesting(alice, 0)
                .orElseThrow(() -> new GameTestAssertException("Alice map packet unavailable"));
        HomelandMapPacket bobPkt = HomelandMapService.buildReadyPacketForTesting(bob, 0)
                .orElseThrow(() -> new GameTestAssertException("Bob map packet unavailable"));

        check(alicePkt.palette().equals(bobPkt.palette()), "Public geography palette differed between players");
        check(java.util.Arrays.equals(alicePkt.corners(), bobPkt.corners()), "Public geography corners differed between players");
        check(alicePkt.markers().stream().anyMatch(m -> m.settlementId().equals(town.id())), "Alice missed discovered settlement marker");
        check(bobPkt.markers().stream().noneMatch(m -> m.settlementId().equals(town.id())), "Bob saw undiscovered settlement marker");
        check(!knowledge.knows(bob.getUUID(), town.id()), "Building Homelands map leaked settlement discovery to Bob");

        check(alicePkt.localSettlementName().equals(town.displayName()), "Alice map packet omitted local settlement name");
        var ctx = HomelandMapService.hubContextJson(server, alice, Optional.of(town));
        check(ctx.has("homelandDefined") && ctx.has("homelandId")
                && ctx.has("governmentLines") && ctx.has("controllerLines"),
                "hubContextJson omitted homeland or local context fields: " + ctx);
        h.succeed();
    }
}
