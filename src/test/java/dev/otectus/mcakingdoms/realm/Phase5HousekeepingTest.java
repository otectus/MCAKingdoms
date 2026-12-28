package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.world.Effects;
import dev.otectus.mcakingdoms.realm.world.FiscalService;
import dev.otectus.mcakingdoms.realm.world.JobService;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 5A housekeeping (SPEC-21):
 * - LR-18: autopay cursors are pruned 2 periods after their period ends (&lt;=3 cursors after 100 periods),
 *   and an exact-change failure sends one legal notice per period with the realm name argument.
 * - LR-21: JobService.offer honors lowest-ID matching domain_quest_templates entry (title, detail, reward, deadline)
 *   and leaves existing jobs untouched.
 */
class Phase5HousekeepingTest {

    @Test
    void autopayCursorsPrunedAfterHundredPeriodsAndExactChangeFailureSendsOneNoticePerPeriod() {
        RealmState s = new RealmState();
        UUID realmId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        Polity.Realm r = new Polity.Realm();
        r.id = realmId;
        r.name = "Brookstead";
        r.capital = settlementId;
        r.treasuryHostSettlement = settlementId;
        r.settlements.add(settlementId);
        s.realms.put(realmId, r);
        s.sovereignty.put(settlementId, realmId);

        // 1. Cursor pruning across 100 periods
        UUID taxpayerId = UUID.randomUUID();
        for (long p = 0; p < 100; p++) {
            s.cursors.put("autopay|" + taxpayerId + "|" + p, 10L);
            s.cursors.put("autopay_no_change|" + taxpayerId + "|" + p, 1L);
            FiscalService.pruneAutopayCursors(s, taxpayerId, p);
        }
        long remaining = s.cursors.keySet().stream()
                .filter(k -> k.startsWith("autopay|" + taxpayerId + "|")).count();
        assertTrue(remaining <= 3, "Expected at most 3 autopay cursors after 100 periods, found " + remaining);
        assertTrue(s.cursors.containsKey("autopay|" + taxpayerId + "|99"));
        assertTrue(s.cursors.containsKey("autopay|" + taxpayerId + "|98"));
        assertTrue(s.cursors.containsKey("autopay|" + taxpayerId + "|97"));
        assertFalse(s.cursors.containsKey("autopay|" + taxpayerId + "|96"));
        long remainingNoChange = s.cursors.keySet().stream()
                .filter(k -> k.startsWith("autopay_no_change|" + taxpayerId + "|")).count();
        assertTrue(remainingNoChange <= 3, "Expected at most 3 autopay_no_change cursors after 100 periods, found " + remainingNoChange);

        // 2. Exact-change failure sends exactly ONE legal notice per period with realm name argument
        Currency cur = new Currency();
        cur.id = "custom:notes";
        cur.denominations = new ArrayList<>(List.of(
                new Currency.Denomination("minecraft:emerald_block", "", 9),
                new Currency.Denomination("minecraft:emerald", "", 1)
        ));
        s.currencies.put(cur.id, cur);
        r.currency = cur.id;

        Economy.Store treasury = new Economy.Store();
        treasury.id = UUID.randomUUID();
        treasury.ownerKind = Economy.OwnerKind.REALM;
        treasury.owner = realmId;
        treasury.realm = realmId;
        treasury.settlement = settlementId;
        treasury.kind = Economy.StoreKind.TREASURY;
        r.primaryTreasuryId = treasury.id;
        s.stores.put(treasury.id, treasury);

        UUID playerId = UUID.randomUUID();
        Economy.Store purse = new Economy.Store();
        purse.id = UUID.randomUUID();
        purse.ownerKind = Economy.OwnerKind.PLAYER;
        purse.owner = playerId;
        purse.kind = Economy.StoreKind.PURSE;
        // Hold only 1 emerald_block (worth 9) so paying an assessment of 5 cannot make exact change!
        Stores.put(purse, List.of(Stack.of("minecraft:emerald_block", 1)));
        s.stores.put(purse.id, purse);

        FiscalModel.Ordinance ord = new FiscalModel.Ordinance();
        ord.id = UUID.randomUUID();
        ord.realm = realmId;
        ord.version = 1;
        ord.effectiveFrom = 0L;
        s.ordinances.put(ord.id, ord);

        FiscalModel.Taxpayer tp = new FiscalModel.Taxpayer();
        tp.id = UUID.randomUUID();
        tp.player = playerId;
        tp.realm = realmId;
        tp.settlement = settlementId;
        tp.purse = purse.id;
        tp.autopayCap = 20L;
        tp.registeredAt = 0L;
        tp.liableFrom = 0L;
        s.taxpayers.put(tp.id, tp);

        FiscalModel.Assessment assessment = new FiscalModel.Assessment();
        assessment.id = UUID.randomUUID();
        assessment.realm = realmId;
        assessment.taxpayer = tp.id;
        assessment.principal = 5L;
        assessment.status = FiscalModel.AssessmentStatus.OPEN;
        s.assessments.put(assessment.id, assessment);

        Effects fx = new Effects();
        s.clock = 100L;
        FiscalService.autopay(s, tp, fx);
        FiscalService.autopay(s, tp, fx); // repeat in same period must not duplicate notice

        List<FiscalModel.Notice> noChangeNotices = s.notices.values().stream()
                .filter(n -> "realm.mcakingdoms.notice.autopay_no_change".equals(n.key))
                .toList();
        assertEquals(1, noChangeNotices.size(), "Exact-change failure should emit exactly one notice per period");
        assertEquals("LEGAL", noChangeNotices.get(0).noticeClass);
        assertEquals(List.of("Brookstead"), noChangeNotices.get(0).args);
    }

    @Test
    void jobOfferUsesLowestIdMatchingTemplateAndPreservesExistingJobs() {
        RealmState s = new RealmState();
        UUID realmId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        Polity.Realm r = new Polity.Realm();
        r.id = realmId;
        r.name = "Oakford";
        r.capital = settlementId;
        r.treasuryHostSettlement = settlementId;
        r.settlements.add(settlementId);
        s.realms.put(realmId, r);
        s.sovereignty.put(settlementId, realmId);

        Economy.Store treasury = new Economy.Store();
        treasury.id = UUID.randomUUID();
        treasury.ownerKind = Economy.OwnerKind.REALM;
        treasury.owner = realmId;
        treasury.realm = realmId;
        treasury.settlement = settlementId;
        treasury.kind = Economy.StoreKind.TREASURY;
        treasury.slots = 64;
        r.primaryTreasuryId = treasury.id;
        Currency cur = s.currencyOf(realmId);
        Stores.put(treasury, List.of(Stack.of(cur.denominations.get(0).item, 200)));
        s.stores.put(treasury.id, treasury);

        ResourceLocation lowId = ResourceLocation.tryParse("custom:a_grain");
        ResourceLocation highId = ResourceLocation.tryParse("custom:z_grain");
        var lowTpl = new RealmDefinitions.JobTemplate(lowId, Society.JobKind.DELIVER,
                "custom.title.low", "custom.detail.low", 5L, 96_000L);
        var highTpl = new RealmDefinitions.JobTemplate(highId, Society.JobKind.DELIVER,
                "custom.title.high", "custom.detail.high", 99L, 48_000L);
        var defs = new RealmDefinitions.Snapshot(
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(highId, highTpl, lowId, lowTpl), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

        UUID ref = UUID.randomUUID();
        var offered = JobService.offer(s, defs, realmId, settlementId, Society.JobKind.DELIVER,
                ref, "shortage", List.of(Stack.of("minecraft:bread", 10)), 8L,
                "default.title", "default.detail", 72_000L);
        assertTrue(offered.isPresent());
        Society.Job j = offered.get();
        assertEquals("custom.title.low", j.title);
        assertEquals("custom.detail.low", j.detail);
        assertEquals(50L, j.reward, "10 items * 5 rewardPerUnit from lowest-ID template");
        assertEquals(96_000L, j.expires - j.createdAt);

        // Fallback when no template matches
        var fallback = JobService.offer(s, RealmDefinitions.Snapshot.EMPTY, realmId, settlementId,
                Society.JobKind.RESCUE, UUID.randomUUID(), "custody", List.of(), 12L,
                "fallback.title", "fallback.detail", 48_000L);
        assertTrue(fallback.isPresent());
        assertEquals("fallback.title", fallback.get().title);
        assertEquals(12L, fallback.get().reward);
        assertEquals(48_000L, fallback.get().expires - fallback.get().createdAt);

        // Existing job retains saved terms even if definitions change later
        assertEquals(50L, s.jobs.get(j.id).reward);
    }
}
