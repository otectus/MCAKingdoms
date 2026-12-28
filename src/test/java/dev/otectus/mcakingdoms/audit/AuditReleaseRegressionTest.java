package dev.otectus.mcakingdoms.audit;

import dev.otectus.mcakingdoms.client.warfare.CampaignMapWidget;
import dev.otectus.mcakingdoms.command.AdminConfirmationStore;
import dev.otectus.mcakingdoms.conversation.AudienceSessionStore;
import dev.otectus.mcakingdoms.persistence.NbtJsonPayload;
import dev.otectus.mcakingdoms.presentation.NoticeThrottler;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Targeted release-readiness regression tests covering AUD-002, AUD-005, AUD-009, AUD-016,
 * AUD-023, AUD-024, and AUD-029 across both Full and Standalone editions.
 */
class AuditReleaseRegressionTest {

    @Test
    void nbtJsonPayloadRoundTripsLargeMultiBytePayloadsPast64KbAndReadsLegacyStringTags() throws Exception {
        // AUD-002: >140 KB multi-byte UTF-8 JSON must serialize through real NBT binary streams without UTFDataFormatException.
        StringBuilder sb = new StringBuilder(160_000);
        sb.append("{\"records\":[");
        for (int i = 0; i < 2_200; i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(i).append(",\"title\":\"Château d’Été — 皇室记录 #").append(i).append("\"}");
        }
        sb.append("]}");
        String largeJson = sb.toString();
        assertTrue(largeJson.length() > 90_000);

        CompoundTag saved = new CompoundTag();
        NbtJsonPayload.put(saved, "json", largeJson);
        assertFalse(saved.contains("json", Tag.TAG_STRING),
                "Oversized payload must use ByteArrayTag storage, never StringTag writeUTF");
        assertTrue(NbtJsonPayload.has(saved, "json"));

        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(saved, outBytes);
        CompoundTag loaded = NbtIo.readCompressed(
                new ByteArrayInputStream(outBytes.toByteArray()),
                NbtAccounter.unlimitedHeap());
        assertEquals(largeJson, NbtJsonPayload.read(loaded, "json", 500_000));

        // Legacy pre-0.7.0 StringTag saves must continue loading transparently.
        CompoundTag legacy = new CompoundTag();
        legacy.putString("json", "{\"schema\":1,\"legacy\":true}");
        assertEquals("{\"schema\":1,\"legacy\":true}", NbtJsonPayload.read(legacy, "json", 4_096));
    }

    @Test
    void fieldOrderValidationAndReceiptSelectionCapsPreventSerializationCrashAndCapacityLockout() {
        // AUD-005: NaN/Infinite yaw and out-of-bounds target coordinates must fail fast at construction.
        assertThrows(IllegalArgumentException.class, () -> FieldOrderModel.normalizeYaw(Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> FieldOrderModel.normalizeYaw(Float.POSITIVE_INFINITY));
        assertFalse(FieldOrderModel.validTargetCoords(30_000_001, 64, 0));
        assertFalse(FieldOrderModel.validTargetCoords(0, -3000, 0));
        assertEquals(-90.0f, FieldOrderModel.normalizeYaw(270.0f), 0.001f);

        // Exceeding 4,096 mutation receipts and 256 selection handles must evict oldest entries rather than locking out orders.
        WarfareState state = new WarfareState();
        UUID actor = UUID.randomUUID();
        UUID polity = UUID.randomUUID();
        UUID company = UUID.randomUUID();
        for (int i = 0; i < WarfareState.RECEIPT_LIMIT + 32; i++) {
            state.recordReceipt(new WarfareState.MutationReceipt(
                    UUID.randomUUID(), actor, "field_order", true, "ord-" + i,
                    "warfare.mcakingdoms.order.submitted", i, i));
        }
        assertTrue(state.receipts.size() <= WarfareState.RECEIPT_LIMIT,
                "Receipts must stay bounded at RECEIPT_LIMIT so order #4097+ never locks out");

        for (int i = 0; i < WarfareState.SELECTION_HANDLE_LIMIT + 20; i++) {
            UUID hid = UUID.randomUUID();
            state.selectionHandles.put(hid, new FieldOrderModel.SelectionHandle(
                    hid, UUID.randomUUID(), polity, Set.of(company), Set.of(), i, i + 24_000L, i));
        }
        state.pruneSelectionHandles(100L);
        assertTrue(state.selectionHandles.size() <= WarfareState.SELECTION_HANDLE_LIMIT,
                "Selection handles must be pruned to SELECTION_HANDLE_LIMIT");
    }

    @Test
    void intelSnapshotRedactsUninvolvedForeignWarsAndUnobservedEnemyCoordinates() {
        // AUD-009: Non-operator viewer must not receive exact coordinates of unscouted enemy towns.
        WarfareState state = new WarfareState();
        UUID viewerPolity = UUID.randomUUID();
        UUID viewerSeat = UUID.randomUUID();
        UUID foreignA = UUID.randomUUID();
        UUID hiddenSettlement = UUID.randomUUID();
        UUID foreignB = UUID.randomUUID();
        UUID foreignBSeat = UUID.randomUUID();

        state.polities.put(viewerPolity, samplePolity(viewerPolity, "Alderford", "mcakingdoms:serenum", viewerSeat));
        state.polities.put(foreignA, samplePolity(foreignA, "FarNorth", "mcakingdoms:lunari", hiddenSettlement));
        state.polities.put(foreignB, samplePolity(foreignB, "DeepSouth", "mcakingdoms:yew", foreignBSeat));

        state.settlements.put(viewerSeat, sampleSettlement(viewerSeat, viewerPolity, "mcakingdoms:serenum", 100, 100));
        state.settlements.put(hiddenSettlement, sampleSettlement(hiddenSettlement, foreignA, "mcakingdoms:lunari", 12_345, -9_876));
        state.settlements.put(foreignBSeat, sampleSettlement(foreignBSeat, foreignB, "mcakingdoms:yew", -18_000, 14_000));

        // Even with a noisy rumor sighting, exact coordinates must remain coarsened for non-operators!
        UUID sightingId = UUID.randomUUID();
        state.intelSightings.put(sightingId, new IntelSnapshot.IntelSighting(
                sightingId, viewerPolity, foreignA, "minecraft:overworld",
                "warfare.mcakingdoms.intel.rumor", 12_300, -9_800, 128,
                state.clock.simTick(), state.clock.simTick() + 12_000L, 45, false, "rumor"));

        UUID foreignWarId = UUID.randomUUID();
        state.wars.put(foreignWarId, new DiplomacyModel.War(
                foreignWarId, UUID.randomUUID(), DiplomacyModel.WarGoal.TERRITORIAL_CLAIM,
                foreignA, foreignB, Set.of(), Set.of(),
                null, hiddenSettlement, Set.of(hiddenSettlement), false,
                DiplomacyModel.WarPhase.ACTIVE, 0L, 10L, 200_000L, 0L, 0L,
                DiplomacyModel.ScoreLedger.zero(), DiplomacyModel.ExhaustionState.initial(0L),
                "default_v1", "", 1L));

        var playerSnap = IntelSnapshot.forViewer(state, viewerPolity, false);
        var rumoredMarker = playerSnap.settlements().stream()
                .filter(m -> m.settlementId().equals(hiddenSettlement))
                .findFirst().orElseThrow();
        assertFalse(rumoredMarker.exactCoordinates(),
                "Rumored foreign settlement must never mark exactCoordinates=true for uninvolved player");
        assertNotEquals(12_345, rumoredMarker.x(),
                "Rumored foreign settlement X coordinate must be coarsened, never exact");
        assertTrue(playerSnap.settlements().stream().noneMatch(m -> m.settlementId().equals(foreignBSeat)),
                "Completely unobserved foreign settlement must not appear at all for non-operator");

        var opSnap = IntelSnapshot.forViewer(state, viewerPolity, true);
        assertTrue(opSnap.settlements().stream().anyMatch(m -> m.settlementId().equals(hiddenSettlement)
                        && m.exactCoordinates() && m.x() == 12_345),
                "Operator override should retain full diagnostic visibility");
        assertTrue(opSnap.settlements().stream().anyMatch(m -> m.settlementId().equals(foreignBSeat) && m.exactCoordinates()));
    }

    private static PolityModel.Polity samplePolity(UUID id, String name, String kingdomId, UUID seatId) {
        return new PolityModel.Polity(
                id, name, PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT,
                kingdomId, "", seatId, Set.of(seatId), UUID.randomUUID(), "Ruler",
                true, PolityModel.SuccessionRule.HEREDITARY, null,
                "mcakingdoms:balanced", "mcakingdoms:temperate",
                Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L);
    }

    private static PolityModel.SettlementMilitaryProfile sampleSettlement(
            UUID settlementId, UUID polityId, String kingdomId, int x, int z) {
        return new PolityModel.SettlementMilitaryProfile(
                settlementId, "minecraft:overworld", x, 70, z, 48,
                polityId, null, kingdomId, "", "",
                false, false, false,
                new PolityModel.CensusSnapshot(true, 12, 8, 4, 100L, 50L, "verified", 0L),
                PolityModel.ProtectionFlags.none(), Set.of(), List.of(), 0L, 1L);
    }

    @Test
    void audienceSessionStoreEnforcesTtlOnReadPerViewerCapAndServerHardCap() {
        // AUD-016: Expired sessions must return null on get(..., now), per-viewer cap is 4, and server cap is 512.
        AudienceSessionStore store = new AudienceSessionStore();
        UUID viewer = UUID.randomUUID();
        UUID speaker = UUID.randomUUID();
        List<UUID> opened = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            UUID sid = UUID.randomUUID();
            opened.add(sid);
            store.openOrReset(viewer, speaker, sid, "minecraft:overworld", 100L + i);
        }
        assertNull(store.get(viewer, opened.get(0), 200L), "Oldest viewer session beyond 4-session cap must be evicted");
        assertNotNull(store.get(viewer, opened.get(5), 200L), "Newest viewer session must remain active");
        assertNull(store.get(viewer, opened.get(5), 200L + AudienceSessionStore.SESSION_TTL_TICKS + 1L),
                "Session past TTL must fail closed on read even before periodic prune tick");

        for (int i = 0; i < 600; i++) {
            store.openOrReset(UUID.randomUUID(), speaker, UUID.randomUUID(), "minecraft:overworld", 500L + i);
        }
        int active = ((Number) store.diagnostics().get("activeSessions")).intValue();
        assertTrue(active <= 512, "Active sessions must never exceed hard server cap of 512, got " + active);
    }

    @Test
    void campaignMapClusterPopoverSelectsClickedMemberAndNoticeThrottlerSeparatesBannerFromChat() {
        // AUD-023: Clicking a cluster opens activeCluster popover; clicking row 1 inside popover selects that exact town.
        UUID viewerPolity = UUID.randomUUID();
        UUID townA = UUID.randomUUID();
        UUID townB = UUID.randomUUID();
        var mA = new IntelSnapshot.ViewerSettlementMarker(
                townA, viewerPolity, "Alpha", "minecraft:overworld", 100, 100, true, true, false, false, "confirmed");
        var mB = new IntelSnapshot.ViewerSettlementMarker(
                townB, UUID.randomUUID(), "Beta", "minecraft:overworld", 102, 102, true, false, true, false, "confirmed");
        var snap = new IntelSnapshot.ViewerMapSnapshot(
                viewerPolity, 100L, 1L, List.of(mA, mB), List.of(), List.of(), List.of());

        CampaignMapWidget widget = new CampaignMapWidget();
        widget.centerOn(100, 100);
        // Canvas [0, 0, 300, 200] -> center is (150, 89)
        assertTrue(widget.handleClick(snap, 0, 0, 300, 200, 150, 89));
        assertEquals(2, widget.activeCluster().size(), "Overlapping markers must open cluster popover");
        // Popover sits at popX = 300 - 160 - 6 = 134, popY = 6; row 1 (Beta) is at y = 6 + 4 + 11 = 21..31
        assertTrue(widget.handleClick(snap, 0, 0, 300, 200, 180, 24));
        assertEquals(Optional.of(townB), widget.selectedSettlement(), "Clicking 2nd popover row must select townB");
        assertTrue(widget.activeCluster().isEmpty(), "Selecting a popover row must close the popover");

        // AUD-024: Banner-only evaluation must NOT rate-cap an immediate chat-only notice, and bundled digests drain cleanly.
        NoticeThrottler throttler = new NoticeThrottler();
        var banner = throttler.evaluate(NoticeThrottler.Importance.NOTABLE, NoticeThrottler.Importance.ROUTINE,
                false, NoticeThrottler.Route.BANNER_ONLY, "townA:banner", "", 1_000L);
        assertTrue(banner.showNow());
        var chatRightAfterBanner = throttler.evaluate(NoticeThrottler.Importance.ROUTINE, NoticeThrottler.Importance.ROUTINE,
                false, NoticeThrottler.Route.CHAT_ONLY, "townA:work", "{\"text\":\"Bread baked\"}", 1_500L);
        assertTrue(chatRightAfterBanner.showNow(), "Banner-only notice must not block chat-only notice");

        var bundled = throttler.evaluate(NoticeThrottler.Importance.ROUTINE, NoticeThrottler.Importance.ROUTINE,
                false, NoticeThrottler.Route.CHAT_ONLY, "townA:work", "{\"text\":\"Bread baked\"}", 5_000L);
        assertFalse(bundled.showNow());
        assertTrue(bundled.bundled());
        var digests = throttler.drainReadyDigests(35_000L);
        assertEquals(1, digests.size(), "Expired routine bucket with extra notices must emit a digest");
        assertEquals(1, digests.get(0).extraCount());
    }

    @Test
    void adminConfirmationStoreIsolatesConcurrentConsoleTokensAndEnforcesPerOperatorQuota() {
        // AUD-029: Two CONSOLE_OPERATOR tokens issued concurrently must both survive without overwriting each other,
        // and one operator flooding 20 previews must never evict another operator's pending confirmation token.
        AtomicLong clock = new AtomicLong(10_000L);
        AdminConfirmationStore store = new AdminConfirmationStore(clock::get, 60_000L);

        var c1 = store.issue(null, "dissolve", "kingdom:a", "rev1", "Console op 1");
        var c2 = store.issue(null, "dissolve", "kingdom:a", "rev1", "RCON op 2");
        assertNotEquals(c1.token(), c2.token(), "Concurrent console/RCON tokens must not collide");

        UUID otherOp = UUID.randomUUID();
        var opToken = store.issue(otherOp, "transfer", "sett:1", "rev1", "In-game op");
        UUID noisyOp = UUID.randomUUID();
        for (int i = 0; i < 24; i++) {
            store.issue(noisyOp, "repair", "batch:" + i, "rev1", "flood " + i);
        }
        assertTrue(store.consume(otherOp, "transfer", "sett:1", "rev1", opToken.token()).ok(),
                "Other operator's pending token must survive noisy operator flooding");
        assertTrue(store.consume(null, "dissolve", "kingdom:a", "rev1", c1.token()).ok());
        assertTrue(store.consume(null, "dissolve", "kingdom:a", "rev1", c2.token()).ok());
    }
}
