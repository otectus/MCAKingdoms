package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

import java.util.*;

/**
 * Manages persisted payment holds when the server cannot lawfully accept payment for an obligation (0.5.4 T4).
 * Pauses new fixed liability, late fines, default clocks, seizure/arrest escalation and Crime enforcement while
 * blocked, without waiving valid principal or credits. Advances deadlines cleanly on recovery so recovery never
 * triggers a surprise catch-up burst or immediate enforcement.
 */
public final class FiscalHoldService {
    private FiscalHoldService() {
    }

    /** Server-side reason the realm cannot accept payment for {@code t}, or empty when payable. */
    public static Optional<String> blockReason(RealmState s, FiscalModel.Taxpayer t) {
        if (s == null || t == null) return Optional.empty();
        var tr = TreasuryResolver.inspect(s, t.realm);
        if (!tr.usableForPayment()) {
            return Optional.of(tr.reasonKey());
        }
        Currency currency = s.currencyOf(t.realm);
        if (!canReceiveUnitMoney(tr.store(), currency)) {
            return Optional.of("realm.mcakingdoms.fiscal.treasury_full");
        }
        if (t.player != null) {
            String taxPurpose = "TAX:" + t.id;
            for (var outcome : s.custodyOutcomes.values()) {
                if (t.player.equals(outcome.player) && "UNKNOWN".equals(outcome.state)
                        && (taxPurpose.equals(outcome.purpose) || outcome.purpose.startsWith("SEIZURE:" + t.id))) {
                    return Optional.of("realm.mcakingdoms.fiscal.custody_conflict");
                }
            }
        }
        return Optional.empty();
    }

    /** Synchronizes persisted hold state for {@code t}, recovering deadlines atomically when block ends. */
    public static void syncHold(RealmState s, FiscalModel.Taxpayer t, Effects fx) {
        if (s == null || t == null) return;
        Optional<String> reason = blockReason(s, t);
        FiscalModel.FiscalHold hold = s.fiscalHolds.get(t.id);
        if (reason.isPresent()) {
            if (hold == null) {
                hold = new FiscalModel.FiscalHold();
                hold.taxpayer = t.id;
                hold.realm = t.realm;
                hold.startedAt = s.clock;
                hold.lastBlockedAt = s.clock;
                hold.active = true;
                hold.reasonKey = reason.get();
                s.fiscalHolds.put(t.id, hold);
                if (Fiscal.outstanding(s, t) > 0) {
                    Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.hold_started", t.id, reason.get());
                    hold.notifiedHold = true;
                }
                if (fx != null) fx.changed();
            } else if (!hold.active) {
                hold.active = true;
                hold.startedAt = s.clock;
                hold.lastBlockedAt = s.clock;
                hold.reasonKey = reason.get();
                hold.notifiedLifted = false;
                if (!hold.notifiedHold && Fiscal.outstanding(s, t) > 0) {
                    Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.hold_started", t.id, reason.get());
                    hold.notifiedHold = true;
                }
                if (fx != null) fx.changed();
            } else {
                long delta = Math.max(0L, s.clock - hold.lastBlockedAt);
                if (delta > 0) {
                    hold.totalBlockedTicks = Math.addExact(hold.totalBlockedTicks, delta);
                    hold.lastBlockedAt = s.clock;
                }
                hold.reasonKey = reason.get();
                if (!hold.notifiedHold && Fiscal.outstanding(s, t) > 0) {
                    Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.hold_started", t.id, reason.get());
                    hold.notifiedHold = true;
                    if (fx != null) fx.changed();
                }
            }
            return;
        }

        if (hold != null && hold.active) {
            long tail = Math.max(0L, s.clock - hold.lastBlockedAt);
            hold.totalBlockedTicks = Math.addExact(hold.totalBlockedTicks, tail);
            long shift = Math.max(0L, s.clock - hold.startedAt);
            shiftDeadlinesForward(s, t, shift);
            hold.active = false;
            hold.recoveryBoundary = s.clock;
            hold.lastBlockedAt = s.clock;
            hold.notifiedHold = false;
            if (!hold.notifiedLifted) {
                Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.hold_lifted", t.id,
                        Long.toString(Fiscal.outstanding(s, t)));
                hold.notifiedLifted = true;
            }
            if (fx != null) fx.changed();
        }
    }

    public static boolean isHeld(RealmState s, UUID taxpayerId) {
        if (s == null || taxpayerId == null) return false;
        FiscalModel.FiscalHold h = s.fiscalHolds.get(taxpayerId);
        return h != null && h.active;
    }

    public static boolean isCaseHeld(RealmState s, FiscalModel.Case c) {
        return c != null && isHeld(s, c.taxpayer);
    }

    /**
     * One-time upgrade audit (0.5.4 T4): adjusts substantiated erroneous fines accrued while the realm had no valid
     * treasury or was quarantined, without erasing principal or unrelated debt.
     */
    public static int auditUpgradeFines(RealmState s, Effects fx) {
        if (s == null || !s.markApplied("audit-054-fines")) return 0;
        int adjusted = 0;
        Set<UUID> affectedTaxpayers = new LinkedHashSet<>();
        for (var a : s.assessments.values()) {
            if (a.fines <= 0 || a.status == FiscalModel.AssessmentStatus.WAIVED || a.outstanding() <= 0) continue;
            var res = TreasuryResolver.inspect(s, a.realm);
            boolean treasuryWasMissing = !res.usableForPayment()
                    || s.treasuryQuarantines.containsKey(a.realm)
                    || (res.store() != null && res.store().createdAt > a.graceUntil);
            if (!treasuryWasMissing) continue;
            long waive = Math.min(a.fines, a.outstanding());
            if (waive <= 0) continue;
            a.credits += waive;
            if (a.outstanding() == 0 && a.status == FiscalModel.AssessmentStatus.OPEN) {
                a.status = FiscalModel.AssessmentStatus.CORRECTED;
            }
            s.corrections.add(s.clock + " upgrade-fine-audit assessment=" + a.id + " realm=" + a.realm + " credited=" + waive);
            while (s.corrections.size() > RealmState.CORRECTIONS) s.corrections.remove(0);
            if (a.taxpayer != null) affectedTaxpayers.add(a.taxpayer);
            adjusted++;
        }
        for (UUID tid : affectedTaxpayers) {
            FiscalModel.Taxpayer t = s.taxpayers.get(tid);
            if (t == null) continue;
            Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.fine_adjusted", t.id, Long.toString(Fiscal.outstanding(s, t)));
            FiscalService.afterPayment(s, t);
        }
        if (adjusted > 0 && fx != null) fx.changed();
        return adjusted;
    }

    private static void shiftDeadlinesForward(RealmState s, FiscalModel.Taxpayer t, long shift) {
        if (shift <= 0) return;
        FiscalModel.Ordinance o = Fiscal.inForce(s, t.realm, s.clock).orElse(null);
        if (t.nextPeriodAt >= 0) {
            t.nextPeriodAt = Math.addExact(t.nextPeriodAt, shift);
        } else if (o != null) {
            t.nextPeriodAt = Math.addExact(Fiscal.periodStart(t, o, t.nextPeriod), shift);
        }
        for (var a : s.assessments.values()) {
            if (!t.id.equals(a.taxpayer) || a.outstanding() <= 0 || a.status == FiscalModel.AssessmentStatus.WAIVED) continue;
            a.dueAt = Math.addExact(a.dueAt, shift);
            a.graceUntil = Math.addExact(a.graceUntil, shift);
        }
        for (var c : s.cases.values()) {
            if (!t.id.equals(c.taxpayer) || c.stage == FiscalModel.Stage.RESOLVED) continue;
            c.stageSince = Math.addExact(c.stageSince, shift);
            if (c.installment != null && !c.installment.defaulted) {
                c.installment.nextDueAt = Math.addExact(c.installment.nextDueAt, shift);
            }
            for (UUID wId : c.warrants) {
                var w = s.warrants.get(wId);
                if (w != null && (w.status == Justice.WarrantStatus.ACTIVE || w.status == Justice.WarrantStatus.BLOCKED)) {
                    w.expiresAt = Math.addExact(w.expiresAt, shift);
                    w.reviewAt = Math.addExact(w.reviewAt, shift);
                }
            }
        }
    }

    static boolean canReceiveUnitMoney(Economy.Store store, Currency currency) {
        if (store == null || store.closed || store.slots <= 0) return false;
        if (currency == null || currency.denominations.isEmpty()) return Stack.totalSlots(store.contents) < store.slots;
        for (Currency.Denomination d : currency.denominations) {
            if (Stores.fits(store, List.of(Stack.of(d.item, 1)))) return true;
        }
        return false;
    }
}
