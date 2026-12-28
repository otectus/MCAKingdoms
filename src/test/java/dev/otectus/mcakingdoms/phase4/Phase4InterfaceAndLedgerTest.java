package dev.otectus.mcakingdoms.phase4;

import dev.otectus.mcakingdoms.api.conversation.KingdomAudienceApi;
import dev.otectus.mcakingdoms.client.warfare.CampaignMapWidget;
import dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen;
import dev.otectus.mcakingdoms.conversation.AudienceVoice;
import dev.otectus.mcakingdoms.core.conflict.ConflictLedger;
import dev.otectus.mcakingdoms.core.conflict.ConflictProvider;
import dev.otectus.mcakingdoms.interaction.ServerFacts;
import dev.otectus.mcakingdoms.presentation.NoticeThrottler;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import dev.otectus.mcakingdoms.warfare.domain.IntelSnapshot;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import net.minecraft.server.MinecraftServer;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 4 systems: ConflictLedger deduplication &amp; longest truce (CO-01), NoticeThrottler 30s bundling
 * and legal-notice bypass (UI-06), Section 6.9 configuration health warnings (CF-02), 5-tab War Room and server
 * role-ordered actions (UI-02), map clustering &amp; sighting age (UI-03), and Audience Contract 2 / personality voice (IM-02).
 */
class Phase4InterfaceAndLedgerTest {

    private static ConflictProvider stubProvider(String id, boolean active, long truceTicks, String cause) {
        UUID conflictId = UUID.randomUUID();
        return new ConflictProvider() {
            @Override public String providerId() { return id; }
            @Override public Optional<ActiveConflict> active(MinecraftServer server, String a, String b) {
                return active ? Optional.of(new ActiveConflict(id, conflictId, a, b, "OCCUPY", "ACTIVE")) : Optional.empty();
            }
            @Override public Optional<TruceWindow> truce(MinecraftServer server, String a, String b) {
                return truceTicks > 0 ? Optional.of(new TruceWindow(id, a, b, truceTicks)) : Optional.empty();
            }
            @Override public Optional<String> cause(MinecraftServer server, String a, String b) {
                return cause == null || cause.isBlank() ? Optional.empty() : Optional.of(cause);
            }
            @Override public boolean owns(MinecraftServer server, UUID cid) {
                return conflictId.equals(cid);
            }
        };
    }

    @Test
    void conflictLedgerBlocksDuplicatesAndPicksLongestTruceAcrossProviders() {
        var nativeProv = stubProvider("native_warfare", false, 12_000L, "");
        var realmProv = stubProvider("living_realms", true, 48_000L, "BORDER_RAID");
        var list = List.of(nativeProv, realmProv);

        var active = ConflictLedger.activeIn(list, null, "realmA", "realmB");
        assertTrue(active.isPresent());
        assertEquals("living_realms", active.get().providerId());

        var truce = ConflictLedger.longestTruceIn(list, null, "realmA", "realmB");
        assertTrue(truce.isPresent());
        assertEquals(48_000L, truce.get().remainingTicks());
        assertEquals("living_realms", truce.get().providerId());

        var cause = ConflictLedger.causeIn(list, null, "realmA", "realmB");
        assertEquals(Optional.of("BORDER_RAID"), cause);

        // Same power against itself never reports active conflict or truce.
        assertTrue(ConflictLedger.activeIn(list, null, "realmA", "realmA").isEmpty());
        assertTrue(ConflictLedger.longestTruceIn(list, null, "realmA", "realmA").isEmpty());
    }

    @Test
    void noticeThrottlerBundlesRoutineNoticesEnforcesRateCapAndNeverSuppressesLegalNotices() {
        NoticeThrottler throttler = new NoticeThrottler();

        // First routine notice shows immediately
        var first = throttler.evaluate(NoticeThrottler.Importance.ROUTINE, NoticeThrottler.Importance.ROUTINE,
                false, false, "town1:production", 1_000L);
        assertTrue(first.showNow());

        // Second routine notice in same town+topic within 30s is bundled
        var second = throttler.evaluate(NoticeThrottler.Importance.ROUTINE, NoticeThrottler.Importance.ROUTINE,
                false, false, "town1:production", 15_000L);
        assertFalse(second.showNow());
        assertTrue(second.bundled());
        assertEquals(2, second.bundledCount());

        // Urgent danger bypasses 10s rate cap
        var urgent = throttler.evaluate(NoticeThrottler.Importance.URGENT, NoticeThrottler.Importance.URGENT,
                false, true, "town1:siege", 16_000L);
        assertTrue(urgent.showNow());

        // Legal notices ALWAYS arrive even when minimumImportance is URGENT and inside rate cap!
        var legal = throttler.evaluate(NoticeThrottler.Importance.ROUTINE, NoticeThrottler.Importance.URGENT,
                true, false, "town1:tax", 16_500L);
        assertTrue(legal.showNow());
        assertFalse(legal.bundled());

        // Non-legal routine below minimumImportance is suppressed
        var filtered = throttler.evaluate(NoticeThrottler.Importance.ROUTINE, NoticeThrottler.Importance.NOTABLE,
                false, false, "town2:work", 50_000L);
        assertFalse(filtered.showNow());
        assertFalse(filtered.bundled());
    }

    @Test
    void section69ConfigWarningsCoverAllSixCombinationsAndStaySilentOnSafeDefaults() {
        var clean = ServerFacts.configWarnings(
                false, true, "VILLAGE", "AUTO", true, "TREATY_ONLY", false, 8, 8, true);
        assertTrue(clean.isEmpty(), "Safe defaults should produce zero warnings: " + clean);

        var allSix = ServerFacts.configWarnings(
                true, true, "ALL", "NATIVE", false, "OCCUPATION", false, 12, 8, false);
        assertEquals(6, allSix.size(), "Expected all 6 Section 6.9 warnings, got: " + allSix);
    }

    @Test
    void warRoomHasFiveUnifiedTabsAndServerComputesRoleActions() {
        var tabs = WarRoomV2Screen.visibleTabs();
        assertEquals(5, tabs.length);
        assertEquals("situation", tabs[0].id);
        assertEquals("map", tabs[1].id);
        assertEquals("forces", tabs[2].id);
        assertEquals("diplomacy", tabs[3].id);
        assertEquals("history", tabs[4].id);

        WarfareState s = new WarfareState();
        UUID ruler = UUID.randomUUID();
        UUID settlement = UUID.randomUUID();
        UUID polity = UUID.randomUUID();
        s.polities.put(polity, new PolityModel.Polity(
                polity, "Greybank", PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT,
                "mcakingdoms:serenum", "mcakingdoms:serenum", settlement, Set.of(settlement),
                ruler, "Ruler", false, PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:steady_hand", "mcakingdoms:balanced", Set.of(), null, List.of(),
                PolityModel.ControlMode.SOVEREIGN, PolityModel.ProtectionFlags.none(), 0L, 1L));
        var summary = new FieldCommandNetwork.WarRoomWarfareSummary(
                1, 0, false, "screen.mcakingdoms.war_room_v2.status.at_war", "Alderford", 24_000L);

        // Ruler with 0 companies sees Propose Peace enabled, Launch Operation disabled with need_company reason!
        var rulerActions = FieldCommandNetwork.computeWarRoomActions(
                s, ruler, false, settlement, polity, true, summary, true, 0, 100L, false, 0);
        assertTrue(rulerActions.stream().anyMatch(a -> a.actionId().equals("warfare.propose_peace") && a.enabled()));
        var launch = rulerActions.stream().filter(a -> a.actionId().equals("warfare.launch_operation")).findFirst().orElseThrow();
        assertFalse(launch.enabled());
        assertEquals("screen.mcakingdoms.war_room_v2.reason.need_company", launch.reasonKey());

        // Visitor sees public inspection / routes
        var visitorActions = FieldCommandNetwork.computeWarRoomActions(
                s, UUID.randomUUID(), false, null, null, false, summary, true, 0, 0L, false, 0);
        assertTrue(visitorActions.stream().anyMatch(a -> a.actionId().equals("world.routes")));
    }

    @Test
    void campaignMapClustersOverlappingMarkersAndFormatsSightingAge() {
        UUID p = UUID.randomUUID();
        var m1 = new IntelSnapshot.ViewerSettlementMarker(UUID.randomUUID(), p, "Oakford", "minecraft:overworld",
                100, 100, true, true, false, false, "confirmed");
        var m2 = new IntelSnapshot.ViewerSettlementMarker(UUID.randomUUID(), p, "Brookstead", "minecraft:overworld",
                102, 101, true, true, false, false, "confirmed");
        var m3 = new IntelSnapshot.ViewerSettlementMarker(UUID.randomUUID(), p, "Farwatch", "minecraft:overworld",
                350, 350, true, false, true, false, "reported");

        var clusters = CampaignMapWidget.clusterMarkers(
                List.of(m1, m2, m3), 200.0, 200.0, 0.35, 150, 100, 0, 0, 300, 220);
        assertEquals(2, clusters.size());
        assertTrue(clusters.stream().anyMatch(c -> c.members().size() == 2));

        String nowAge = CampaignMapWidget.formatSightingAge(200L);
        assertTrue(nowAge.contains("just now"), "Expected 'just now', got: " + nowAge);
        String minAge = CampaignMapWidget.formatSightingAge(48_000L);
        assertTrue(minAge.contains("40") && minAge.contains("ago"), "Expected 40 minutes ago, got: " + minAge);
    }

    @Test
    void audienceContractTwoAndTemperamentVoiceSelectionWorkCleanly() {
        assertEquals(1, KingdomAudienceApi.contractVersion());
        assertEquals(List.of(1, 2), KingdomAudienceApi.supportedContractVersions());

        UUID anySpeaker = UUID.randomUUID();
        assertEquals(AudienceVoice.Register.NEIGHBORLY, AudienceVoice.registerFor(anySpeaker, false, "warm"));
        assertEquals(AudienceVoice.Register.OFFICIAL, AudienceVoice.registerFor(anySpeaker, false, "noble"));
        assertEquals(AudienceVoice.Register.PRACTICAL, AudienceVoice.registerFor(anySpeaker, false, "pragmatic"));

        var comp = AudienceVoice.localAffairsOpeningComponent(AudienceVoice.Register.OFFICIAL, "Brookstead", "");
        assertTrue(comp.getContents().toString().contains("audience.mcakingdoms.local.calm.official"));
    }
}
