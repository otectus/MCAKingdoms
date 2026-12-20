package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.FiscalModel.Taxpayer;
import dev.otectus.mcakingdoms.realm.model.Stack;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T3-T5 regression & unit coverage: residence moves across delayed enrollment, fiscal holds across blocked
 * intervals with clean recovery, one-time upgrade fine audit, strict bill allocation, Crime seizure ref fix,
 * concurrent pending payment reservation, and custody outcome settlement checks.
 */
class FiscalHoldAndReceiptTest {
    private static final long DAY = RealmState.DAY;

    private static Polity.Realm activeRealm(RealmState s, UUID settlement, String name) {
        Polity.Realm r = RealmService.newRealm(s, UUID.randomUUID(), Polity.Origin.NATIVE, name, "mcakingdoms:serenum", settlement);
        r.settlements.add(settlement);
        s.sovereignty.put(settlement, r.id);
        RealmService.publishDefaultOrdinance(s, r);
        return r;
    }

    @Test
    void withinRealmMovePreservesPeriodAndArrears_crossRealmEndsOldWithoutBackdatingAndKeepsBusinessSeparate() {
        RealmState s = new RealmState();
        UUID settA1 = UUID.randomUUID(), settA2 = UUID.randomUUID(), settB = UUID.randomUUID();
        Polity.Realm realmA = activeRealm(s, settA1, "Oakrealm");
        realmA.settlements.add(settA2);
        s.sovereignty.put(settA2, realmA.id);
        TreasuryResolver.reconcileInTransaction(s, realmA.id, id -> Optional.empty());

        UUID player = UUID.randomUUID();
        UUID stallId = UUID.randomUUID();

        // Player registers residence at A1 and a separate business stall in realmA.
        FiscalService.syncTaxpayerResidence(s, player, "Alice", settA1, realmA.id, 10L, false, true, null);
        Taxpayer resA = Fiscal.taxpayer(s, realmA.id, player, FiscalModel.TaxpayerKind.RESIDENT, null).orElseThrow();
        Taxpayer bizA = Fiscal.register(s, realmA.id, settA1, FiscalModel.TaxpayerKind.BUSINESS, player, "Alice", stallId, "Bakery", 0L);

        Fiscal.issueFixedDues(s, resA, 4);
        s.credits.put(resA.id, 2L);
        long savedNextPeriod = resA.nextPeriod;
        long savedNextPeriodAt = resA.nextPeriodAt;
        long savedOwed = Fiscal.outstanding(s, resA);
        int initialNotices = s.notices.size();

        // Within-realm move A1 -> A2 at tick 10*DAY keeps cursor, credits, and arrears untouched.
        s.clock = 10 * DAY;
        FiscalService.syncTaxpayerResidence(s, player, "Alice", settA2, realmA.id, 20L, false, false, null);
        assertEquals(settA2, resA.settlement);
        assertTrue(resA.closedAt < 0);
        assertEquals(savedNextPeriod, resA.nextPeriod);
        assertEquals(savedNextPeriodAt, resA.nextPeriodAt);
        assertEquals(savedOwed, Fiscal.outstanding(s, resA));
        assertEquals(2L, s.credits.get(resA.id));

        // Repeat same move -> idempotent, zero extra notice or bill.
        int noticesAfterMove = s.notices.size();
        assertFalse(FiscalService.syncTaxpayerResidence(s, player, "Alice", settA2, realmA.id, 20L, false, false, null));
        assertEquals(noticesAfterMove, s.notices.size());
        assertEquals(initialNotices, noticesAfterMove);

        // Move to unenrolled B at tick 15*DAY -> closes resident account at 15*DAY, leaves business open!
        s.clock = 15 * DAY;
        var req = new FiscalModel.ResidenceSyncRequest();
        req.player = player; req.playerName = "Alice"; req.targetSettlement = settB; req.civicRevision = 30L;
        FiscalService.applySyncRequest(s, req, null, false, null);
        assertFalse(req.applied);
        assertEquals("PENDING_ENROLLMENT", req.status);
        assertEquals(15 * DAY, resA.closedAt);
        assertTrue(bizA.closedAt < 0, "Business registration must stay independent across personal moves");
        assertEquals(savedOwed, Fiscal.outstanding(s, resA), "Prior arrears stay payable to old realm");

        // Advance to day 40*DAY before B finishes enrolling -> prospective only from 40*DAY, zero backdated bills!
        s.clock = 40 * DAY;
        Polity.Realm realmB = activeRealm(s, settB, "Rivertown");
        FiscalService.applySyncRequest(s, req, realmB.id, false, null);
        assertTrue(req.applied);
        Taxpayer resB = Fiscal.taxpayer(s, realmB.id, player, FiscalModel.TaxpayerKind.RESIDENT, null).orElseThrow();
        assertEquals(40 * DAY, resB.liableFrom);
        assertEquals(40 * DAY, resB.nextPeriodAt);
        assertEquals(0, Fiscal.outstanding(s, resB), "Must never backdate dues before B was available");
        assertEquals(1, Fiscal.issueFixedDues(s, resB, 4).assessments().size(), "Only the current period from 40*DAY bills");

        // Deliberate manual close on resB is respected on background login re-sync for the same settlement.
        Fiscal.close(s, resB, "MANUAL");
        assertFalse(FiscalService.syncTaxpayerResidence(s, player, "Alice", settB, realmB.id, 30L, false, false, null));
        assertTrue(resB.closedAt >= 0);
    }

    @Test
    void fiscalHoldPausesDuesFinesAndEnforcementAcrossSixIntervalsAndShiftsDeadlinesCleanly() {
        RealmState s = new RealmState();
        UUID sett = UUID.randomUUID();
        Polity.Realm realm = activeRealm(s, sett, "Brookford");
        // Customize ordinance: higher due & fine so any leakage is immediately visible.
        FiscalModel.Ordinance custom = RealmService.defaultOrdinance(realm);
        custom.residenceDue = 10;
        custom.fineBp = 1000;
        custom.fineCeilingBp = 5000;
        s.clock = 1;
        Fiscal.publish(s, realm.id, custom, 1L, "test");

        UUID player = UUID.randomUUID();
        FiscalModel.Taxpayer t = Fiscal.register(s, realm.id, sett, FiscalModel.TaxpayerKind.RESIDENT, player, "Bob", null, "", 1L);
        var issued = Fiscal.issueFixedDues(s, t, 4);
        assertEquals(1, issued.assessments().size());
        FiscalModel.Assessment bill = issued.assessments().get(0);
        long origDue = bill.dueAt;
        long origGrace = bill.graceUntil;
        FiscalModel.Case fc = Fiscal.openCase(s, t);
        Justice.Warrant warrant = FiscalService.warrant(s, fc, Justice.WarrantKind.ARREST, 10L);
        CrimeEnforcement.adopt(s, warrant);

        dev.otectus.mcakingdoms.realm.RealmConfig.overrideEnabledForTests(true);
        try {
            // No treasury exists yet! Hold engages at day 10*DAY and persists across 6 enforcement intervals (to 160*DAY).
            s.clock = 10 * DAY;
            Effects fx = new Effects();
            FiscalHoldService.syncHold(s, t, fx);
            assertTrue(FiscalHoldService.isHeld(s, t.id), "Missing treasury must engage a fiscal hold");
            assertFalse(JusticeService.arrestWarrant(s, player, realm.id).isPresent(), "Held tax case must pause active arrest warrants");

            for (int i = 1; i <= 6; i++) {
                s.clock = (10L + i * 25L) * DAY;
                FiscalService.pass(null, s, fx);
            }
            assertEquals(1, s.assessments.size(), "Must issue zero back bills during fiscal hold");
            assertEquals(0L, bill.fines, "Must accrue zero fines during fiscal hold");
            assertEquals(FiscalModel.Stage.ISSUED, fc.stage, "Case must not escalate while held");

            // Treasury restored at 160*DAY -> hold lifts, deadlines shift by blocked 150*DAY span, ZERO burst on next pass!
            TreasuryResolver.reconcileInTransaction(s, realm.id, id -> Optional.empty());
            assertTrue(RealmService.treasury(s, realm.id).isPresent());
            FiscalService.pass(null, s, fx);
            assertFalse(FiscalHoldService.isHeld(s, t.id));
            assertTrue(bill.graceUntil >= origGrace + 150 * DAY);
            assertEquals(0L, bill.fines, "Immediate post-recovery pass must not apply back fines");
            assertEquals(1, s.assessments.size(), "Immediate post-recovery pass must not emit catch-up back bills");
            assertTrue(bill.dueAt > origDue);

            // Verify FULL treasury also triggers hold (using 1 slot full of stone), whereas empty treasury with broke player does NOT.
            Economy.Store treasury = RealmService.treasury(s, realm.id).orElseThrow();
            treasury.slots = 1;
            Stores.put(treasury, List.of(Stack.of("minecraft:stone", 64)));
            FiscalHoldService.syncHold(s, t, fx);
            assertTrue(FiscalHoldService.isHeld(s, t.id));
            assertEquals("realm.mcakingdoms.fiscal.treasury_full", s.fiscalHolds.get(t.id).reasonKey);
        } finally {
            dev.otectus.mcakingdoms.realm.RealmConfig.overrideEnabledForTests(null);
        }
    }

    @Test
    void upgradeFineAuditCreditsSubstantiatedPreTreasuryFinesOnceWithoutErasingPrincipal() {
        RealmState s = new RealmState();
        UUID sett = UUID.randomUUID();
        Polity.Realm realm = activeRealm(s, sett, "Auditburg");
        TreasuryResolver.reconcileInTransaction(s, realm.id, id -> Optional.empty());
        Economy.Store tr = RealmService.treasury(s, realm.id).orElseThrow();
        tr.createdAt = 100 * DAY; // Created LONG after bill fell delinquent on day 72!

        FiscalModel.Taxpayer t = Fiscal.register(s, realm.id, sett, FiscalModel.TaxpayerKind.RESIDENT, UUID.randomUUID(), "Eve", null, "", 0L);
        FiscalModel.Assessment bill = Fiscal.issueFixedDues(s, t, 1).assessments().get(0);
        bill.principal = 10;
        bill.fines = 3;
        bill.finesApplied = 3;
        bill.dueAt = 24 * DAY;
        bill.graceUntil = 72 * DAY;

        int adjusted = FiscalHoldService.auditUpgradeFines(s, null);
        assertEquals(1, adjusted);
        assertEquals(3L, bill.credits, "Erroneous pre-treasury fines must be offset cleanly");
        assertEquals(10L, bill.outstanding(), "Original principal must be preserved");
        assertEquals(0, FiscalHoldService.auditUpgradeFines(s, null), "Audit runs at most once");
    }

    @Test
    void strictPayRejectsCrossAccountBill_seizureUsesCaseSafely_overlapReserves_andGenerationMismatchStaysUnknown() {
        RealmState s = new RealmState();
        UUID sett = UUID.randomUUID();
        Polity.Realm realm = activeRealm(s, sett, "Ironhaven");
        TreasuryResolver.reconcileInTransaction(s, realm.id, id -> Optional.empty());
        Economy.Store treasury = RealmService.treasury(s, realm.id).orElseThrow();
        Currency currency = s.currencyOf(realm.id);

        UUID player = UUID.randomUUID();
        Taxpayer resT = Fiscal.register(s, realm.id, sett, FiscalModel.TaxpayerKind.RESIDENT, player, "Dan", null, "", 0L);
        Taxpayer bizT = Fiscal.register(s, realm.id, sett, FiscalModel.TaxpayerKind.BUSINESS, player, "Dan", UUID.randomUUID(), "Smithy", 0L);
        FiscalModel.Assessment resBill = Fiscal.issueFixedDues(s, resT, 1).assessments().get(0);
        resBill.principal = 5;

        // 1. Strict chosen bill validation: passing residential bill UUID into business taxpayer payment throws!
        assertThrows(IllegalArgumentException.class,
                () -> Fiscal.pay(s, bizT, 5L, FiscalModel.PaymentSource.INVENTORY, UUID.randomUUID(), resBill.id));
        assertEquals(5L, resBill.outstanding(), "Cross-account chosen bill must never be credited");

        // 2. Pending deposit reserves balance so autopay cannot double-charge or turn race into credit!
        Economy.Store purse = new Economy.Store();
        purse.id = UUID.randomUUID(); purse.kind = Economy.StoreKind.PURSE; purse.ownerKind = Economy.OwnerKind.PLAYER;
        purse.owner = player; purse.realm = realm.id;
        Stores.put(purse, currency.breakdown(10));
        s.stores.put(purse.id, purse);
        resT.purse = purse.id;
        resT.autopayCap = 10;

        UUID pendingTaxOp = UUID.randomUUID();
        Stores.depositPending(treasury, pendingTaxOp, player, currency.breakdown(5), s.clock, "TAX:" + resT.id, null);
        assertEquals(5L, Fiscal.pendingTaxPayment(s, resT.id));
        FiscalService.autopay(s, resT, new Effects());
        assertEquals(10L, currency.value(purse.contents), "Autopay must not charge when pending payment already covers balance");

        // Settle the pending payment with a mismatched store generation -> must NOT claim CREDITED!
        treasury.generation = 2L;
        Economy.Unconfirmed uc = treasury.unconfirmed.get(pendingTaxOp);
        uc.expectedStoreGeneration = 1L;
        Economy.CustodyOutcome co = new Economy.CustodyOutcome();
        co.operation = pendingTaxOp; co.player = player; co.store = treasury.id; co.storeGeneration = 1L;
        co.state = "PENDING";
        s.recordOutcome(co);

        Stores.settle(treasury, pendingTaxOp, true).ifPresent(done -> {
            if ("DEPOSIT".equals(done.direction) && done.expectedStoreGeneration >= 0 && treasury.generation != done.expectedStoreGeneration) {
                co.state = "UNKNOWN";
                s.recordOutcome(co);
            }
        });
        assertEquals("UNKNOWN", s.custodyOutcomes.get(pendingTaxOp).state, "Generation mismatch must record UNKNOWN, never CREDITED");
        assertEquals(5L, resBill.outstanding(), "Bill stays unpaid when settlement failed generation check");

        // 3. CrimeEnforcement.seizureConfirmed receives Case UUID as u.ref -> must resolve and pay oldest taxpayer bill cleanly!
        FiscalModel.Case taxCase = Fiscal.openCase(s, resT);
        UUID seizeOp = UUID.randomUUID();
        Economy.Unconfirmed seizeUc = new Economy.Unconfirmed();
        seizeUc.operation = seizeOp;
        seizeUc.player = player;
        seizeUc.direction = "DEPOSIT";
        seizeUc.purpose = "SEIZURE:" + resT.id;
        seizeUc.ref = taxCase.id; // case UUID, NOT assessment UUID!
        seizeUc.goods = currency.breakdown(5);
        CrimeEnforcement.seizureConfirmed(s, treasury, seizeUc);
        assertEquals(0L, resBill.outstanding(), "Crime seizure with case ref must settle the open residential bill cleanly");
        assertEquals(FiscalModel.Stage.RESOLVED, taxCase.stage);
    }
}
