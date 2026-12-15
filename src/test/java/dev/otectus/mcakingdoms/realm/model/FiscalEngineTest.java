package dev.otectus.mcakingdoms.realm.model;

import dev.otectus.mcakingdoms.realm.model.FiscalModel.*;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Exact fiscal arithmetic, prospective periods, offline progression, fines, staging and payment allocation (handoff 10, 23.1). */
class FiscalEngineTest {
    static final long DAY = RealmState.DAY;

    static RealmState world(UUID realm) {
        RealmState s = new RealmState();
        Polity.Realm r = new Polity.Realm();
        r.id = realm;
        r.name = "Test";
        s.realms.put(realm, r);
        return s;
    }

    static Ordinance ordinance(Basis... bases) {
        Ordinance o = new Ordinance();
        o.liable = new LinkedHashSet<>(EnumSet.noneOf(Basis.class));
        o.liable.addAll(List.of(bases));
        o.residenceDue = 1;
        o.businessTaxBp = 500;
        o.personalPeriod = 24 * DAY;
        o.enforcementInterval = 24 * DAY;
        o.graceIntervals = 2;
        o.fineBp = 500;
        o.fineCeilingBp = 2_500;
        return o;
    }

    @Test
    void splitSalesOweTheSameAsOneSale() {
        UUID realm = UUID.randomUUID();
        RealmState split = world(realm), whole = world(realm);
        Fiscal.publish(split, realm, ordinance(Basis.BUSINESS_RECEIPTS), 0, "test");
        Fiscal.publish(whole, realm, ordinance(Basis.BUSINESS_RECEIPTS), 0, "test");
        UUID player = UUID.randomUUID(), shop = UUID.randomUUID();
        Taxpayer a = Fiscal.register(split, realm, null, TaxpayerKind.BUSINESS, player, "p", shop, "shop", 0);
        Taxpayer b = Fiscal.register(whole, realm, null, TaxpayerKind.BUSINESS, player, "p", shop, "shop", 0);
        for (int i = 0; i < 20; i++) assertTrue(Fiscal.businessReceipt(split, a, 1, UUID.randomUUID(), ""));
        assertTrue(Fiscal.businessReceipt(whole, b, 20, UUID.randomUUID(), ""));
        split.clock = whole.clock = 24 * DAY + 5;
        var x = Fiscal.cutBusinessPeriods(split, a, 8);
        var y = Fiscal.cutBusinessPeriods(whole, b, 8);
        assertEquals(1, x.size());
        assertEquals(1, y.size());
        assertEquals(1, x.get(0).principal);
        assertEquals(1, y.get(0).principal);
        assertTrue(Fiscal.cutBusinessPeriods(split, a, 8).isEmpty(), "a period is cut once");
    }

    @Test
    void fractionsCarryInsteadOfRoundingDown() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.BUSINESS_RECEIPTS), 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.BUSINESS, UUID.randomUUID(), "p", UUID.randomUUID(), "shop", 0);
        long assessed = 0;
        for (int period = 0; period < 4; period++) {
            for (int i = 0; i < 5; i++) Fiscal.businessReceipt(s, t, 1, UUID.randomUUID(), ""); // 5 x 1 at 5% = 0.25 per period
            s.clock = (period + 1) * 24 * DAY + 1;
            for (var a : Fiscal.cutBusinessPeriods(s, t, 8)) assessed += a.principal;
        }
        assertEquals(1, assessed, "four quarter-units carry into exactly one whole unit");
    }

    @Test
    void duplicateReceiptsAreCountedOnce() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.BUSINESS_RECEIPTS), 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.BUSINESS, UUID.randomUUID(), "p", UUID.randomUUID(), "shop", 0);
        UUID sale = UUID.randomUUID();
        assertTrue(Fiscal.businessReceipt(s, t, 40, sale, ""));
        assertFalse(Fiscal.businessReceipt(s, t, 40, sale, ""), "a repeated sale id is not taxed again");
        s.clock = 24 * DAY;
        assertEquals(2, Fiscal.cutBusinessPeriods(s, t, 8).get(0).principal);
    }

    @Test
    void offlineResidenceDuesAccrueEveryPeriodWithoutDuplicates() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.RESIDENCE_DUE), 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, UUID.randomUUID(), "p", null, "", 0);
        s.clock = 5 * 24 * DAY + 10; // five full periods plus the sixth just begun, all while the player is away
        int issued = 0;
        for (int pass = 0; pass < 10; pass++) issued += Fiscal.issueFixedDues(s, t, 2).assessments().size();
        assertEquals(6, issued, "periods 0..5 have started; each is billed once, in bounded batches, with no inactivity cap");
        assertEquals(6, Fiscal.outstanding(s, t));
        assertEquals(0, Fiscal.issueFixedDues(s, t, 8).assessments().size());
    }

    @Test
    void stoppedServerAddsNoPeriods() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.RESIDENCE_DUE), 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, UUID.randomUUID(), "p", null, "", 0);
        s.clock = 24 * DAY - 1;
        assertEquals(1, Fiscal.issueFixedDues(s, t, 8).assessments().size());
        RealmState restored = RealmState.fromJson(s.toJson()); // the clock did not move while the server was stopped
        Taxpayer again = restored.taxpayers.get(t.id);
        assertEquals(0, Fiscal.issueFixedDues(restored, again, 8).assessments().size());
    }

    @Test
    void finesAreNonCompoundingAndCapped() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Ordinance o = ordinance(Basis.RESIDENCE_DUE);
        o.residenceDue = 100;
        Fiscal.publish(s, realm, o, 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, UUID.randomUUID(), "p", null, "", 0);
        var a = Fiscal.issueFixedDues(s, t, 1).assessments().get(0);
        assertEquals(24 * DAY, a.dueAt);
        assertEquals(72 * DAY, a.graceUntil);
        s.clock = 72 * DAY - 1;
        assertEquals(0, Fiscal.applyFines(s, a, s.clock));
        s.clock = 72 * DAY;
        assertEquals(5, Fiscal.applyFines(s, a, s.clock), "one 5% fine on the principal");
        assertEquals(0, Fiscal.applyFines(s, a, s.clock), "applied once per interval");
        s.clock = 72 * DAY + 24 * DAY * 20;
        Fiscal.applyFines(s, a, s.clock);
        assertEquals(25, a.fines, "fines stop at the 25% ceiling and never compound");
    }

    @Test
    void stagesAdvanceOneIntervalAtATime() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.RESIDENCE_DUE), 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, UUID.randomUUID(), "p", null, "", 0);
        Fiscal.issueFixedDues(s, t, 1);
        Case c = Fiscal.openCase(s, t);
        long grace = 72 * DAY, step = 24 * DAY;
        assertEquals(Stage.DUE, Fiscal.stage(s, c, 1));
        assertEquals(Stage.GRACE, Fiscal.stage(s, c, 24 * DAY));
        assertEquals(Stage.DELINQUENT, Fiscal.stage(s, c, grace));
        assertEquals(Stage.COLLECTION_AUTHORIZED, Fiscal.stage(s, c, grace + step));
        assertEquals(Stage.SEIZURE, Fiscal.stage(s, c, grace + 2 * step));
        assertEquals(Stage.ARREST_ELIGIBLE, Fiscal.stage(s, c, grace + 3 * step));
        assertEquals(Stage.OUTLAW, Fiscal.stage(s, c, grace + 4 * step));
    }

    @Test
    void paymentsGoOldestFirstAndOverpaymentBecomesCredit() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.RESIDENCE_DUE), 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, UUID.randomUUID(), "p", null, "", 0);
        s.clock = 2 * 24 * DAY;
        var bills = Fiscal.issueFixedDues(s, t, 8).assessments();
        assertEquals(3, bills.size());
        UUID op = UUID.randomUUID();
        var p = Fiscal.pay(s, t, 5, PaymentSource.INVENTORY, op, null);
        assertEquals(3, p.allocations.size());
        assertEquals(2, p.credit);
        assertSame(p, Fiscal.pay(s, t, 5, PaymentSource.INVENTORY, op, null), "the same operation is applied once");
        assertEquals(0, Fiscal.outstanding(s, t));
        s.clock = 3 * 24 * DAY;
        var next = Fiscal.issueFixedDues(s, t, 8).assessments();
        assertEquals(1, next.size());
        assertEquals(0, next.get(0).outstanding(), "prepaid credit pays the next bill");
    }

    @Test
    void closingAndReopeningNeitherShedsDebtNorRestartsGrace() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.RESIDENCE_DUE), 0, "test");
        UUID player = UUID.randomUUID();
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, player, "p", null, "", 0);
        Fiscal.issueFixedDues(s, t, 8);
        s.clock = 10 * DAY;
        Fiscal.close(s, t);
        s.clock = 60 * DAY;
        assertEquals(0, Fiscal.issueFixedDues(s, t, 8).assessments().size(), "no dues after closing");
        Taxpayer again = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, player, "p", null, "", s.clock);
        assertSame(t, again);
        assertEquals(1, Fiscal.outstanding(s, again), "the old bill survives");
        assertEquals(1, Fiscal.issueFixedDues(s, again, 8).assessments().size(), "the period in progress is billed in full");
    }

    @Test
    void ordinanceChangesAreProspective() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.RESIDENCE_DUE), 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, UUID.randomUUID(), "p", null, "", 0);
        var first = Fiscal.issueFixedDues(s, t, 1).assessments().get(0);
        Ordinance higher = ordinance(Basis.RESIDENCE_DUE);
        higher.residenceDue = 7;
        s.clock = 5;
        Fiscal.publish(s, realm, higher, 24 * DAY, "test");
        assertEquals(1, first.principal, "an issued bill is never repriced");
        s.clock = 24 * DAY;
        assertEquals(7, Fiscal.issueFixedDues(s, t, 1).assessments().get(0).principal);
        assertThrows(IllegalArgumentException.class, () -> Fiscal.publish(s, realm, higher, 0, "test"), "no retroactive ordinance");
    }

    @Test
    void appealOnClosedBusinessVoidsTheBillWithARecordedCost() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Ordinance o = ordinance(Basis.RESIDENCE_DUE);
        Fiscal.publish(s, realm, o, 0, "test");
        Taxpayer t = Fiscal.register(s, realm, null, TaxpayerKind.RESIDENT, UUID.randomUUID(), "p", null, "", 0);
        var bill = Fiscal.issueFixedDues(s, t, 1).assessments().get(0);
        Case c = Fiscal.openCase(s, t);
        var appeal = Fiscal.file(s, c, bill, "wrong", "");
        assertEquals(0, Fiscal.decide(s, c, appeal, 90, "court"));
        assertEquals(AppealStatus.DENIED, appeal.status);
        assertEquals(1, bill.outstanding());
    }

    @Test
    void productionLevyCarriesPerKind() {
        UUID realm = UUID.randomUUID();
        RealmState s = world(realm);
        Fiscal.publish(s, realm, ordinance(Basis.NPC_PRODUCTION), 0, "test");
        long total = 0;
        for (int day = 0; day < 10; day++) {
            var owed = Fiscal.productionLevy(s, realm, day, List.of(Stack.of("minecraft:wheat", 3)));
            total += Stack.countItem(owed, "minecraft:wheat");
        }
        assertEquals(3, total, "10% of 30 wheat over ten days, with no unit lost to rounding");
    }
}
