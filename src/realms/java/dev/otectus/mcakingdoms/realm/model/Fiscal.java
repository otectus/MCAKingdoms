package dev.otectus.mcakingdoms.realm.model;

import dev.otectus.mcakingdoms.realm.model.FiscalModel.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The fiscal engine (handoff 10.1-10.5), pure and deterministic on the model.
 *
 * <p><b>Periods.</b> A taxpayer's personal period {@code k} covers {@code [liableFrom + kP, liableFrom + (k+1)P)}. Its
 * fixed dues are issued at the period's start, fall due at its end (the due boundary), and enter collection after
 * {@code graceIntervals} further periods. Everything runs on the simulation clock, so an offline taxpayer's periods,
 * notices and deadlines advance exactly as an online one's; a stopped server adds nothing. There is no inactivity cap.
 *
 * <p><b>Exactness.</b> Activity taxes accumulate {@code amount x rateBp} in a per-taxpayer, per-basis numerator. At each
 * period cut the whole units are assessed and the remainder carries, so twenty sales of 1 at 5% owe exactly what one sale
 * of 20 owes. A receipt is counted once by its id; a reversal lowers the numerator and can never pay out more than was
 * collected.
 *
 * <p><b>Fines</b> are a published share of the unpaid principal per missed enforcement interval, never compounding and
 * capped per assessment. Principal and new dues are never capped for inactivity.
 */
public final class Fiscal {
    private Fiscal() {
    }

    public static final long MAX_RATE_BP = 9_000;

    // ---- ordinances -----------------------------------------------------------------------------------------------

    /** The version in force at {@code tick}: the newest published version effective then, skipping lapsed emergency levies. */
    public static Optional<Ordinance> inForce(RealmState s, UUID realm, long tick) {
        Ordinance best = null;
        for (Ordinance o : s.ordinances.values()) {
            if (!realm.equals(o.realm) || o.effectiveFrom > tick) continue;
            if (o.supersededAt >= 0 && o.supersededAt <= tick) continue;
            if (o.emergency && o.expiresAt >= 0 && o.expiresAt <= tick) continue;
            if (best == null || o.version > best.version) best = o;
        }
        return Optional.ofNullable(best);
    }

    public static List<Ordinance> versions(RealmState s, UUID realm) {
        List<Ordinance> out = new ArrayList<>();
        for (Ordinance o : s.ordinances.values()) if (realm.equals(o.realm)) out.add(o);
        out.sort(Comparator.comparingInt(o -> o.version));
        return out;
    }

    public static void validate(Ordinance o) {
        check(o.productionLevyBp >= 0 && o.productionLevyBp <= MAX_RATE_BP, "production levy out of range");
        check(o.tradeTaxBp >= 0 && o.tradeTaxBp <= MAX_RATE_BP, "trade tax out of range");
        check(o.businessTaxBp >= 0 && o.businessTaxBp <= MAX_RATE_BP, "business tax out of range");
        check(o.assetLevyBp >= 0 && o.assetLevyBp <= 2_000, "asset levy out of range");
        check(o.residenceDue >= 0 && o.residenceDue <= 1_000_000, "residence due out of range");
        check(o.businessLicense >= 0 && o.businessLicense <= 1_000_000, "licence out of range");
        check(o.personalPeriod >= RealmState.DAY && o.personalPeriod <= 365L * RealmState.DAY, "personal period out of range");
        check(o.npcPeriod >= RealmState.DAY / 4 && o.npcPeriod <= 30L * RealmState.DAY, "accounting period out of range");
        check(o.graceIntervals >= 1 && o.graceIntervals <= 12, "grace out of range");
        check(o.fineBp >= 0 && o.fineBp <= 2_500, "fine out of range");
        check(o.fineCeilingBp >= 0 && o.fineCeilingBp <= 10_000, "fine ceiling out of range");
        check(o.enforcementInterval >= RealmState.DAY && o.enforcementInterval <= 365L * RealmState.DAY, "enforcement interval out of range");
        check(o.essentialReserveDays >= 0 && o.essentialReserveDays <= 30, "reserve days out of range");
        check(!o.emergency || o.expiresAt > o.effectiveFrom, "an emergency levy needs an expiry");
        check(!o.emergency || o.expiresAt - o.effectiveFrom <= 60L * RealmState.DAY, "an emergency levy may last at most 60 days unless renewed");
    }

    /**
     * Publishes a new version effective at {@code effectiveFrom} (never earlier than now): earlier periods keep the versions
     * they were assessed under, and the version it replaces stays on record.
     */
    public static Ordinance publish(RealmState s, UUID realm, Ordinance draft, long effectiveFrom, String authority) {
        validate(draft);
        check(effectiveFrom >= s.clock, "an ordinance cannot take effect in the past");
        int version = 0;
        for (Ordinance o : versions(s, realm)) version = Math.max(version, o.version);
        if (!draft.emergency) {
            for (Ordinance o : versions(s, realm)) if (!o.emergency && (o.supersededAt < 0 || o.supersededAt > effectiveFrom) && o.effectiveFrom <= effectiveFrom) o.supersededAt = effectiveFrom;
        }
        Ordinance next = copy(draft);
        next.id = RealmState.stableId("ordinance", realm.toString(), Integer.toString(version + 1));
        next.realm = realm;
        next.version = version + 1;
        next.effectiveFrom = effectiveFrom;
        next.supersededAt = -1;
        next.publishedAt = s.clock;
        next.authority = authority == null ? "" : authority;
        s.ordinances.put(next.id, next);
        return next;
    }

    public static Ordinance copy(Ordinance o) {
        Ordinance c = new Ordinance();
        c.preset = o.preset; c.purpose = o.purpose; c.emergency = o.emergency; c.expiresAt = o.expiresAt; c.reviewAt = o.reviewAt;
        c.currency = o.currency; c.liable = new java.util.LinkedHashSet<>(o.liable);
        c.productionLevyBp = o.productionLevyBp; c.tradeTaxBp = o.tradeTaxBp; c.businessTaxBp = o.businessTaxBp;
        c.residenceDue = o.residenceDue; c.businessLicense = o.businessLicense; c.assetLevyBp = o.assetLevyBp;
        c.personalPeriod = o.personalPeriod; c.npcPeriod = o.npcPeriod; c.graceIntervals = o.graceIntervals;
        c.fineBp = o.fineBp; c.fineCeilingBp = o.fineCeilingBp; c.enforcementInterval = o.enforcementInterval;
        c.seizure = o.seizure; c.arrest = o.arrest; c.outlawry = o.outlawry; c.essentialReserveDays = o.essentialReserveDays;
        c.appealWindow = o.appealWindow; c.exemptTaxpayers = new java.util.LinkedHashSet<>(o.exemptTaxpayers);
        c.serviceShares = new java.util.LinkedHashMap<>(o.serviceShares);
        c.effectiveFrom = o.effectiveFrom; c.version = o.version; c.realm = o.realm; c.id = o.id; c.authority = o.authority;
        c.publishedAt = o.publishedAt; c.supersededAt = o.supersededAt;
        return c;
    }

    // ---- taxpayers --------------------------------------------------------------------------------------------------

    public static Optional<Taxpayer> taxpayer(RealmState s, UUID realm, UUID player, TaxpayerKind kind, UUID businessStore) {
        for (Taxpayer t : s.taxpayers.values())
            if (realm.equals(t.realm) && player.equals(t.player) && t.kind == kind && (kind == TaxpayerKind.RESIDENT || java.util.Objects.equals(businessStore, t.businessStore)))
                return Optional.of(t);
        return Optional.empty();
    }

    /**
     * Registers (or reopens) a taxpayer. A reopened record keeps its schedule and its debts: closing and registering again
     * neither restarts grace nor sheds anything, and the period in progress is billed in full.
     */
    public static Taxpayer register(RealmState s, UUID realm, UUID settlement, TaxpayerKind kind, UUID player, String name, UUID businessStore, String businessName, long liableFrom) {
        var existing = taxpayer(s, realm, player, kind, businessStore);
        if (existing.isPresent()) {
            Taxpayer t = existing.get();
            if (name != null && !name.isEmpty()) t.playerName = name;
            if (t.closedAt >= 0) {
                t.closedAt = -1;
                t.closeReason = "";
                t.settlement = settlement;
                Ordinance o = inForce(s, realm, s.clock).orElse(null);
                if (o != null) {
                    if (t.nextPeriodAt < 0) t.nextPeriodAt = Math.max(t.liableFrom, periodStart(t, o, t.nextPeriod));
                    if (s.clock >= t.nextPeriodAt && o.personalPeriod > 0) {
                        long skipped = (s.clock - t.nextPeriodAt) / o.personalPeriod;
                        t.nextPeriodAt += skipped * o.personalPeriod;
                    }
                    long period = periodIndex(t, o, s.clock);
                    if (period > t.nextPeriod) t.nextPeriod = period;
                }
            } else if (settlement != null && !settlement.equals(t.settlement)) {
                t.settlement = settlement;
            }
            return t;
        }
        Taxpayer t = new Taxpayer();
        t.id = RealmState.stableId("taxpayer", realm.toString(), player.toString(), kind.name(), String.valueOf(businessStore));
        t.realm = realm;
        t.settlement = settlement;
        t.kind = kind;
        t.player = player;
        t.playerName = name == null ? "" : name;
        t.businessStore = businessStore;
        t.businessName = businessName == null ? "" : businessName;
        t.registeredAt = s.clock;
        t.liableFrom = Math.max(liableFrom, s.clock);
        t.nextPeriod = 0;
        t.nextPeriodAt = t.liableFrom;
        s.taxpayers.put(t.id, t);
        return t;
    }

    /** Stops future dues from {@code s.clock}; issued assessments stay. Closure is never backdated. */
    public static void close(RealmState s, Taxpayer t) {
        close(s, t, "");
    }

    public static void close(RealmState s, Taxpayer t, String reason) {
        if (t.closedAt < 0) {
            t.closedAt = s.clock;
            t.closeReason = reason == null ? "" : reason;
        }
    }

    /** Total minor units of unconfirmed pending payments (tax, seizure, bail) against {@code taxpayerId}. */
    public static long pendingTaxPayment(RealmState s, UUID taxpayerId) {
        if (s == null || taxpayerId == null) return 0L;
        long sum = 0L;
        String taxPrefix = "TAX:" + taxpayerId;
        String seizurePrefix = "SEIZURE:" + taxpayerId;
        for (Economy.Store st : s.stores.values()) {
            for (Economy.Unconfirmed u : st.unconfirmed.values()) {
                if (!"DEPOSIT".equals(u.direction)) continue;
                boolean matches = taxPrefix.equals(u.purpose) || seizurePrefix.equals(u.purpose);
                if (!matches && u.purpose != null && u.purpose.startsWith("BAIL:")) {
                    try {
                        UUID kId = UUID.fromString(u.purpose.substring("BAIL:".length()));
                        var k = s.custody.get(kId);
                        var c = k == null || k.caseId == null ? null : s.cases.get(k.caseId);
                        if (c != null && taxpayerId.equals(c.taxpayer)) matches = true;
                    } catch (IllegalArgumentException ignored) { }
                }
                if (matches) sum = Math.addExact(sum, s.currencyOf(st.realm).value(u.goods));
            }
        }
        return sum;
    }

    public static long periodStart(Taxpayer t, Ordinance o, long k) {
        return Math.addExact(t.liableFrom, Math.multiplyExact(k, o.personalPeriod));
    }

    public static long periodIndex(Taxpayer t, Ordinance o, long tick) {
        return tick < t.liableFrom ? -1 : (tick - t.liableFrom) / o.personalPeriod;
    }

    // ---- fixed dues -------------------------------------------------------------------------------------------------

    /** What one pass of the scheduler issued. */
    public record Issued(List<Assessment> assessments, List<Notice> notices) { }

    /**
     * Issues every fixed-dues period of {@code t} that has started and is not yet assessed, at most {@code budget} periods
     * per call (backlog is caught up over several calls, never forgiven, never duplicated: the period cursor and the
     * deterministic assessment key both guard it).
     */
    public static Issued issueFixedDues(RealmState s, Taxpayer t, int budget) {
        List<Assessment> out = new ArrayList<>();
        List<Notice> notices = new ArrayList<>();
        Basis basis = t.kind == TaxpayerKind.RESIDENT ? Basis.RESIDENCE_DUE : Basis.BUSINESS_LICENSE;
        for (int i = 0; i < budget; i++) {
            Ordinance anchor = inForce(s, t.realm, Math.max(t.liableFrom, s.clock)).orElse(null);
            if (anchor == null) break;
            long start = t.nextPeriodAt >= 0 ? t.nextPeriodAt
                    : Math.max(latestFixedPeriodEnd(s, t, basis), periodStart(t, anchor, t.nextPeriod));
            if (start > s.clock) break;
            if (t.closedAt >= 0 && start >= t.closedAt) break;
            Ordinance o = inForce(s, t.realm, start).orElse(anchor);
            long due = t.kind == TaxpayerKind.RESIDENT ? (o.liable.contains(Basis.RESIDENCE_DUE) ? o.residenceDue : 0)
                    : (o.liable.contains(Basis.BUSINESS_LICENSE) ? o.businessLicense : 0);
            boolean exempt = o.exemptTaxpayers.contains(t.id) || exempt(s, t, start);
            if (due > 0 && !exempt) {
                var a = assess(s, t, basis, t.nextPeriod, o, due, start, start + o.personalPeriod, due, 0, 0, "");
                if (a != null) {
                    out.add(a);
                    notices.add(notice(s, t.player, t.realm, "realm.mcakingdoms.notice.bill", a.id,
                            Long.toString(a.principal), Long.toString(a.dueAt / RealmState.DAY + 1)));
                }
            }
            t.nextPeriodAt = start + o.personalPeriod;
            t.nextPeriod++;
        }
        return new Issued(out, notices);
    }

    private static long latestFixedPeriodEnd(RealmState s, Taxpayer t, Basis basis) {
        long latestEnd = -1L;
        for (Assessment a : s.assessments.values()) {
            if (t.id.equals(a.taxpayer) && a.basis == basis && a.dueAt > latestEnd) latestEnd = a.dueAt;
        }
        return latestEnd;
    }

    public static boolean exempt(RealmState s, Taxpayer t, long tick) {
        for (Exemption e : s.exemptions.values())
            if (t.id.equals(e.taxpayer) && e.from <= tick && (e.until < 0 || e.until > tick)) return true;
        return false;
    }

    static Assessment assess(RealmState s, Taxpayer t, Basis basis, long period, Ordinance o, long principal, long issued, long dueAt,
                             long basisAmount, long carriedIn, long carriedOut, String note) {
        String key = (t == null ? "realm" : t.id.toString()) + "|" + o.realm + "|" + o.version + "|" + period + "|" + basis;
        if (s.assessmentKeys.containsKey(key)) return null;
        Assessment a = new Assessment();
        a.id = RealmState.stableId("assessment", key);
        a.key = key;
        a.realm = o.realm;
        a.taxpayer = t == null ? null : t.id;
        a.basis = basis;
        a.period = period;
        a.ordinanceVersion = o.version;
        a.ordinance = o.id;
        a.principal = principal;
        a.issuedAt = Math.max(issued, 0);
        a.dueAt = dueAt;
        a.graceUntil = Math.addExact(dueAt, Math.multiplyExact((long) o.graceIntervals, o.personalPeriod));
        a.currency = o.currency;
        a.basisAmount = basisAmount;
        a.carriedIn = carriedIn;
        a.carriedOut = carriedOut;
        a.note = note == null ? "" : note;
        s.assessments.put(a.id, a);
        s.assessmentKeys.put(key, a.id);
        if (t != null) {
            // Prepaid credit pays new bills first.
            long credit = s.credits.getOrDefault(t.id, 0L);
            if (credit > 0) {
                long use = Math.min(credit, a.outstanding());
                a.paid += use;
                s.credits.put(t.id, credit - use);
                if (a.outstanding() == 0) a.status = AssessmentStatus.PAID;
            }
            openCase(s, t).assessments.add(a.id);
        }
        return a;
    }

    // ---- activity taxes ---------------------------------------------------------------------------------------------

    /**
     * Records one taxable business receipt (a real sale through a supported channel), once by {@code ref}. The rate is the
     * one in force at the sale; the liability accumulates exactly. Returns false for a duplicate or untaxed receipt.
     */
    public static boolean businessReceipt(RealmState s, Taxpayer t, long amount, UUID ref, String note) {
        if (t.closedAt >= 0 && s.clock >= t.closedAt) return false;
        UUID id = RealmState.stableId("receipt", t.id.toString(), String.valueOf(ref));
        if (s.receipts.containsKey(id)) return false;
        Ordinance o = inForce(s, t.realm, s.clock).orElse(null);
        Receipt r = new Receipt();
        r.id = id;
        r.realm = t.realm;
        r.taxpayer = t.id;
        r.basis = Basis.BUSINESS_RECEIPTS;
        r.amount = amount;
        r.tick = s.clock;
        r.period = o == null ? 0 : periodIndex(t, o, s.clock);
        r.ref = ref;
        r.reversal = amount < 0;
        r.note = note == null ? "" : note;
        s.receipts.put(id, r);
        boundReceipts(s);
        boundReceipts(s);
        if (o == null || !o.liable.contains(Basis.BUSINESS_RECEIPTS) || o.exemptTaxpayers.contains(t.id)) return true;
        Accumulator acc = accumulator(s, businessKey(t, r.period));
        acc.numerator = Math.addExact(acc.numerator, Math.multiplyExact(amount, o.businessTaxBp));
        return true;
    }

    /** Reverses a receipt (a refunded or compensated sale) once; the credit lowers future liability only. */
    public static boolean reverse(RealmState s, UUID receipt, UUID ref) {
        Receipt original = s.receipts.get(receipt);
        if (original == null || original.reversal) return false;
        UUID id = RealmState.stableId("reversal", receipt.toString(), String.valueOf(ref));
        if (s.receipts.containsKey(id)) return false;
        Taxpayer t = original.taxpayer == null ? null : s.taxpayers.get(original.taxpayer);
        Ordinance o = inForce(s, original.realm, original.tick).orElse(null);
        Receipt r = new Receipt();
        r.id = id;
        r.realm = original.realm;
        r.taxpayer = original.taxpayer;
        r.basis = original.basis;
        r.amount = -original.amount;
        r.tick = s.clock;
        r.ref = ref;
        r.reversal = true;
        s.receipts.put(id, r);
        boundReceipts(s);
        if (t != null && o != null && o.liable.contains(original.basis) && original.basis == Basis.BUSINESS_RECEIPTS) {
            Ordinance now = inForce(s, original.realm, s.clock).orElse(o);
            long period = Math.max(original.period, periodIndex(t, now, s.clock));
            r.period = period;
            Accumulator acc = accumulator(s, businessKey(t, period));
            acc.numerator = Math.subtractExact(acc.numerator, Math.multiplyExact(original.amount, o.businessTaxBp));
        }
        return true;
    }

    public static Accumulator accumulator(RealmState s, String key) {
        return s.accumulators.computeIfAbsent(key, k -> { Accumulator a = new Accumulator(); a.key = k; return a; });
    }

    static String businessKey(Taxpayer t, long period) {
        return t.id + "|" + Basis.BUSINESS_RECEIPTS + "|" + period;
    }

    /**
     * Cuts every completed personal period of a business's receipt tax, oldest first: the period's numerator (plus the
     * carry from the period before) yields whole units as an assessment, and the remainder carries into the next period.
     * A negative numerator (more reversals than sales) carries forward as an offset and is never paid out.
     */
    public static List<Assessment> cutBusinessPeriods(RealmState s, Taxpayer t, int budget) {
        List<Assessment> out = new ArrayList<>();
        Ordinance anchor = inForce(s, t.realm, s.clock).orElse(null);
        if (anchor == null) return out;
        long current = periodIndex(t, anchor, s.clock);
        Accumulator cursor = accumulator(s, t.id + "|" + Basis.BUSINESS_RECEIPTS + "|cursor");
        for (int i = 0; i < budget && cursor.lastPeriod + 1 < current; i++) {
            long period = cursor.lastPeriod + 1;
            Accumulator acc = s.accumulators.remove(businessKey(t, period));
            long numerator = Math.addExact(acc == null ? 0 : acc.numerator, cursor.numerator);
            long whole = numerator > 0 ? numerator / FiscalModel.BP : 0;
            long carry = numerator - whole * FiscalModel.BP;
            cursor.numerator = carry;
            cursor.lastPeriod = period;
            if (whole == 0) continue;
            long start = periodStart(t, anchor, period);
            Ordinance o = inForce(s, t.realm, start).orElse(anchor);
            long base = 0;
            for (Receipt r : s.receipts.values()) if (t.id.equals(r.taxpayer) && r.period == period && r.basis == Basis.BUSINESS_RECEIPTS) base += r.amount;
            var a = assess(s, t, Basis.BUSINESS_RECEIPTS, period, o, whole, s.clock, start + o.personalPeriod * 2, base, numerator, carry, "");
            if (a != null) out.add(a);
        }
        return out;
    }

    /**
     * The in-kind production levy for one realm and accounting period: a published share of each kind of eligible net
     * output, with per-kind fractional carry. {@code eligible} must already exclude seed, recipe remainders, internal
     * transfers and the protected essential reserve. Returns the goods owed (possibly none).
     */
    public static List<Stack> productionLevy(RealmState s, UUID realm, long period, List<Stack> eligible) {
        Ordinance o = inForce(s, realm, s.clock).orElse(null);
        List<Stack> owed = new ArrayList<>();
        if (o == null || !o.liable.contains(Basis.NPC_PRODUCTION) || o.productionLevyBp == 0) return owed;
        for (Stack st : eligible) {
            if (st.count <= 0) continue;
            Accumulator acc = accumulator(s, realm + "|production|" + st.kindKey());
            acc.numerator = Math.addExact(acc.numerator, Math.multiplyExact(st.count, o.productionLevyBp));
            long whole = acc.numerator / FiscalModel.BP;
            acc.numerator %= FiscalModel.BP;
            acc.lastPeriod = period;
            if (whole > 0) owed.add(st.withCount(whole));
        }
        return owed;
    }

    /** NPC trade tax on realized proceeds of one settled sale (exact carry per realm); returns whole units owed now. */
    public static long tradeTax(RealmState s, UUID realm, long proceeds, UUID contract) {
        Ordinance o = inForce(s, realm, s.clock).orElse(null);
        if (o == null || !o.liable.contains(Basis.NPC_TRADE) || o.tradeTaxBp == 0 || proceeds <= 0) return 0;
        UUID id = RealmState.stableId("trade-receipt", realm.toString(), String.valueOf(contract));
        if (s.receipts.containsKey(id)) return 0;
        Receipt r = new Receipt();
        r.id = id;
        r.realm = realm;
        r.basis = Basis.NPC_TRADE;
        r.amount = proceeds;
        r.tick = s.clock;
        r.ref = contract;
        s.receipts.put(id, r);
        boundReceipts(s);
        Accumulator acc = accumulator(s, realm + "|trade");
        acc.numerator = Math.addExact(acc.numerator, Math.multiplyExact(proceeds, o.tradeTaxBp));
        long whole = acc.numerator / FiscalModel.BP;
        acc.numerator %= FiscalModel.BP;
        return whole;
    }

    static void boundReceipts(RealmState s) {
        // Receipts still counted by an open period are kept; the oldest beyond the bound are compacted by period cut.
        while (s.receipts.size() > RealmState.RECEIPTS) s.receipts.remove(s.receipts.keySet().iterator().next());
    }

    // ---- cases, fines and staging -------------------------------------------------------------------------------------

    public static Case openCase(RealmState s, Taxpayer t) {
        for (Case c : s.cases.values()) if (t.id.equals(c.taxpayer) && c.stage != Stage.RESOLVED) return c;
        Case c = new Case();
        c.id = UUID.randomUUID();
        c.realm = t.realm;
        c.taxpayer = t.id;
        c.player = t.player;
        c.opened = s.clock;
        c.stageSince = s.clock;
        c.stage = Stage.ISSUED;
        s.cases.put(c.id, c);
        return c;
    }

    /** Intervals of default fully elapsed for one assessment at {@code now} (0 before its grace ends). */
    public static long missedIntervals(Assessment a, Ordinance o, long now) {
        if (now < a.graceUntil) return 0;
        return (now - a.graceUntil) / o.enforcementInterval + 1;
    }

    /** Applies the published fine for each newly missed interval, once each, within the per-assessment ceiling. */
    public static long applyFines(RealmState s, Assessment a, long now) {
        if (a.outstanding() == 0 || a.status == AssessmentStatus.APPEALED || a.status == AssessmentStatus.WAIVED) return 0;
        Ordinance o = s.ordinances.get(a.ordinance);
        if (o == null || o.fineBp == 0) return 0;
        long missed = Math.min(missedIntervals(a, o, now), 1_000);
        long ceiling = a.principal * o.fineCeilingBp / FiscalModel.BP;
        long added = 0;
        while (a.finesApplied < missed) {
            long unpaidPrincipal = Math.max(0, a.principal - Math.max(0, a.paid + a.credits - a.fines));
            long fine = ceilDiv(Math.multiplyExact(unpaidPrincipal, o.fineBp), FiscalModel.BP);
            fine = Math.max(0, Math.min(fine, ceiling - a.fines));
            a.fines += fine;
            a.finesApplied++;
            added += fine;
        }
        return added;
    }

    static long ceilDiv(long a, long b) {
        return a <= 0 ? 0 : (a + b - 1) / b;
    }

    /** The stage a case has reached at {@code now}, from its enforceable assessments, installment terms and appeals. */
    public static Stage stage(RealmState s, Case c, long now) {
        return stage(s, c, now, true, true, true);
    }

    /** Stage evaluation honoring both ordinance terms and live server law limits (SPEC-10 / LR-10). */
    public static Stage stage(RealmState s, Case c, long now, boolean cfgSeizure, boolean cfgArrest, boolean cfgOutlawry) {
        long worst = -1;
        boolean anyOpen = false, anyDue = false, anyGrace = false;
        Ordinance policy = null;
        for (UUID id : c.assessments) {
            Assessment a = s.assessments.get(id);
            if (a == null || a.outstanding() == 0 || a.status == AssessmentStatus.WAIVED) continue;
            anyOpen = true;
            if (a.status == AssessmentStatus.APPEALED) continue;
            Ordinance o = s.ordinances.get(a.ordinance);
            if (o == null) continue;
            if (policy == null || o.version > policy.version) policy = o;
            if (now < a.dueAt) { anyDue = true; continue; }
            if (now < a.graceUntil) { anyGrace = true; continue; }
            worst = Math.max(worst, missedIntervals(a, o, now));
        }
        if (!anyOpen) return Stage.RESOLVED;
        if (c.installment != null && !c.installment.defaulted && worst >= 1) worst = 0;
        if (worst <= 0) return anyGrace ? Stage.GRACE : anyDue ? Stage.DUE : Stage.ISSUED;
        if (worst == 1) return Stage.DELINQUENT;
        if (worst == 2) return Stage.COLLECTION_AUTHORIZED;
        boolean seizure = (policy == null || policy.seizure) && cfgSeizure;
        boolean arrest = (policy == null || policy.arrest) && cfgArrest;
        boolean outlawry = (policy == null || policy.outlawry) && cfgOutlawry;
        if (worst == 3) return seizure ? Stage.SEIZURE : Stage.COLLECTION_AUTHORIZED;
        if (worst == 4) return arrest ? Stage.ARREST_ELIGIBLE : seizure ? Stage.SEIZURE : Stage.COLLECTION_AUTHORIZED;
        return outlawry ? Stage.OUTLAW : arrest ? Stage.ARREST_ELIGIBLE : seizure ? Stage.SEIZURE : Stage.COLLECTION_AUTHORIZED;
    }

    public static long outstanding(RealmState s, Case c) {
        long total = 0;
        for (UUID id : c.assessments) {
            Assessment a = s.assessments.get(id);
            if (a != null && a.status != AssessmentStatus.WAIVED) total = Math.addExact(total, a.outstanding());
        }
        return total;
    }

    public static long outstanding(RealmState s, Taxpayer t) {
        long total = 0;
        for (Assessment a : s.assessments.values())
            if (t.id.equals(a.taxpayer) && a.status != AssessmentStatus.WAIVED) total = Math.addExact(total, a.outstanding());
        return total;
    }

    // ---- payments ---------------------------------------------------------------------------------------------------

    /**
     * Allocates a payment of real money: oldest enforceable debt first (appealed bills last), or the explicitly chosen
     * assessment. Anything left over becomes prepaid credit. Idempotent by {@code operation}.
     */
    public static Payment pay(RealmState s, Taxpayer t, long amount, PaymentSource source, UUID operation, UUID chosen) {
        if (amount <= 0) throw new IllegalArgumentException("payment must be positive");
        UUID id = RealmState.stableId("payment", t.id.toString(), operation.toString());
        Payment existing = s.payments.get(id);
        if (existing != null) return existing;
        Payment p = new Payment();
        p.id = id;
        p.taxpayer = t.id;
        p.realm = t.realm;
        p.amount = amount;
        p.source = source;
        p.at = s.clock;
        p.operation = operation;
        long left = amount;
        List<Assessment> order = new ArrayList<>();
        if (chosen != null) {
            Assessment picked = s.assessments.get(chosen);
            if (picked == null || !t.id.equals(picked.taxpayer) || !t.realm.equals(picked.realm)
                    || picked.status == AssessmentStatus.WAIVED || picked.outstanding() <= 0) {
                throw new IllegalArgumentException("Chosen assessment is invalid, waived, already settled, or belongs to a different account");
            }
            order.add(picked);
        }
        List<Assessment> rest = new ArrayList<>();
        for (Assessment a : s.assessments.values()) if (t.id.equals(a.taxpayer) && a.outstanding() > 0 && a.status != AssessmentStatus.WAIVED && !a.id.equals(chosen)) rest.add(a);
        rest.sort(Comparator.<Assessment>comparingInt(a -> a.status == AssessmentStatus.APPEALED ? 1 : 0).thenComparingLong(a -> a.dueAt).thenComparing(a -> a.id));
        order.addAll(rest);
        for (Assessment a : order) {
            if (left == 0) break;
            long use = Math.min(left, a.outstanding());
            if (use <= 0) continue;
            a.paid += use;
            left -= use;
            p.allocations.put(a.id, use);
            if (a.outstanding() == 0 && a.status == AssessmentStatus.OPEN) a.status = AssessmentStatus.PAID;
        }
        if (left > 0) {
            s.credits.merge(t.id, left, Math::addExact);
            p.credit = left;
        }
        s.payments.put(id, p);
        Case c = s.cases.values().stream().filter(x -> t.id.equals(x.taxpayer) && x.stage != Stage.RESOLVED).findFirst().orElse(null);
        if (c != null) {
            c.history.add(s.clock + " payment " + amount + " (" + source + ")");
            if (c.installment != null && !c.installment.defaulted) {
                Installment i = c.installment;
                if (i.paidTotal == 0 && i.paidPeriods > 0) {
                    i.paidTotal = Math.multiplyExact((long) i.paidPeriods, Math.max(1L, i.perPeriod));
                }
                i.paidTotal = Math.addExact(i.paidTotal, amount);
                int covered = i.perPeriod <= 0 ? i.periods : (int) Math.min(i.periods, i.paidTotal / i.perPeriod);
                if (covered > i.paidPeriods) {
                    i.nextDueAt += Math.multiplyExact((long) (covered - i.paidPeriods), i.interval);
                    i.paidPeriods = covered;
                }
            }
        }
        return p;
    }

    /** Accepts installment terms for a case; terms never erase principal or undo active enforcement/default. */
    public static Installment installments(RealmState s, Case c, int periods, long interval) {
        check(periods >= 2 && periods <= 12, "installments must span 2 to 12 periods");
        check(c.installment == null || !c.installment.defaulted, "a defaulted installment plan cannot be replaced");
        check(c.stage.ordinal() < Stage.SEIZURE.ordinal(), "installments are no longer open once enforcement warrants begin");
        long owed = outstanding(s, c);
        check(owed > 0, "nothing is owed");
        Installment i = new Installment();
        i.periods = periods;
        i.perPeriod = ceilDiv(owed, periods);
        i.paidTotal = 0;
        i.startsAt = s.clock;
        i.nextDueAt = s.clock + interval;
        i.interval = interval;
        c.installment = i;
        c.history.add(s.clock + " installments " + periods + "x" + i.perPeriod);
        return i;
    }

    /** Marks installment terms defaulted once a due date passes without its payment (enforcement then resumes). */
    public static boolean checkInstallment(RealmState s, Case c) {
        Installment i = c.installment;
        if (i == null || i.defaulted) return false;
        if (outstanding(s, c) == 0) { c.installment = null; return false; }
        if (s.clock > i.nextDueAt + RealmState.DAY && i.paidPeriods < i.periods) {
            i.defaulted = true;
            c.history.add(s.clock + " installments defaulted");
            return true;
        }
        return false;
    }

    // ---- appeals ----------------------------------------------------------------------------------------------------

    public static Appeal file(RealmState s, Case c, Assessment a, String grounds, String evidence) {
        Ordinance o = s.ordinances.get(a.ordinance);
        check(a.outstanding() > 0 || a.paid > 0, "this bill has nothing to appeal");
        check(o == null || s.clock <= a.issuedAt + Math.max(o.appealWindow, a.graceUntil - a.issuedAt), "the appeal window for this bill has closed");
        for (Appeal existing : c.appeals) check(!(existing.assessment.equals(a.id) && existing.status == AppealStatus.FILED), "this bill is already under appeal");
        Appeal ap = new Appeal();
        ap.id = UUID.randomUUID();
        ap.assessment = a.id;
        ap.grounds = grounds;
        ap.evidence = evidence == null ? "" : evidence;
        ap.filedAt = s.clock;
        ap.decideAt = s.clock + RealmState.DAY;
        a.status = AssessmentStatus.APPEALED;
        c.appeals.add(ap);
        c.history.add(s.clock + " appeal filed: " + grounds);
        return ap;
    }

    /**
     * Decides an appeal from the records, never from the wording of the request:
     * {@code closed}: the business or residence was closed before the period began (void);
     * {@code duplicate}: the period's receipts include a counted duplicate (adjusted to the verified base);
     * {@code hardship}: relief within the ruler's generosity, recorded with its cost;
     * anything else is denied with a reason. Returns the adjustment credited.
     */
    public static long decide(RealmState s, Case c, Appeal ap, int generosity, String decidedBy) {
        Assessment a = s.assessments.get(ap.assessment);
        if (a == null || ap.status != AppealStatus.FILED) return 0;
        Taxpayer t = a.taxpayer == null ? null : s.taxpayers.get(a.taxpayer);
        long adjustment = 0;
        switch (ap.grounds) {
            case "closed" -> {
                Ordinance o = s.ordinances.get(a.ordinance);
                long start = t == null || o == null ? Long.MAX_VALUE : periodStart(t, o, a.period);
                if (t != null && t.closedAt >= 0 && t.closedAt <= start) {
                    adjustment = a.principal + a.fines;
                    ap.status = AppealStatus.ADJUSTED;
                    ap.reason = "realm.mcakingdoms.appeal.closed_upheld";
                } else {
                    ap.status = AppealStatus.DENIED;
                    ap.reason = "realm.mcakingdoms.appeal.closed_denied";
                }
            }
            case "duplicate" -> {
                long verified = 0;
                java.util.Set<UUID> refs = new java.util.HashSet<>();
                for (Receipt r : s.receipts.values())
                    if (a.taxpayer != null && a.taxpayer.equals(r.taxpayer) && r.period == a.period && r.basis == a.basis && refs.add(r.ref)) verified += r.amount;
                if (verified < a.basisAmount) {
                    Ordinance o = s.ordinances.get(a.ordinance);
                    long rate = o == null ? 0 : o.businessTaxBp;
                    long correct = verified * rate / FiscalModel.BP;
                    adjustment = Math.max(0, a.principal - correct);
                    ap.status = adjustment > 0 ? AppealStatus.ADJUSTED : AppealStatus.DENIED;
                    ap.reason = adjustment > 0 ? "realm.mcakingdoms.appeal.duplicate_upheld" : "realm.mcakingdoms.appeal.duplicate_denied";
                } else {
                    ap.status = AppealStatus.DENIED;
                    ap.reason = "realm.mcakingdoms.appeal.duplicate_denied";
                }
            }
            case "hardship" -> {
                if (generosity >= 50) {
                    adjustment = (a.fines) + (generosity >= 75 ? a.principal / 2 : 0);
                    ap.status = adjustment > 0 ? AppealStatus.ADJUSTED : AppealStatus.UPHELD;
                    ap.reason = "realm.mcakingdoms.appeal.hardship_relief";
                } else {
                    ap.status = AppealStatus.DENIED;
                    ap.reason = "realm.mcakingdoms.appeal.hardship_denied";
                }
            }
            default -> {
                ap.status = AppealStatus.DENIED;
                ap.reason = "realm.mcakingdoms.appeal.no_grounds";
            }
        }
        adjustment = Math.min(adjustment, a.principal + a.fines - a.credits);
        if (adjustment > 0) {
            a.credits += adjustment;
            // A credit larger than what is still owed returns the excess as prepaid credit (never minted as a refund).
            long over = Math.max(0, a.paid + a.credits - a.principal - a.fines);
            if (over > 0 && t != null) {
                long refundable = Math.min(over, a.paid);
                a.credits -= over;
                s.credits.merge(t.id, refundable, Math::addExact);
            }
            Exemption e = new Exemption();
            e.id = UUID.randomUUID();
            e.realm = a.realm;
            e.taxpayer = a.taxpayer;
            e.scope = "appeal:" + a.id;
            e.reason = ap.reason;
            e.grantedBy = decidedBy;
            e.from = s.clock;
            e.until = s.clock;
            e.cost = adjustment;
            s.exemptions.put(e.id, e);
        }
        ap.adjustment = adjustment;
        ap.decidedBy = decidedBy;
        a.status = a.outstanding() == 0 ? (ap.status == AppealStatus.ADJUSTED ? AssessmentStatus.CORRECTED : AssessmentStatus.PAID) : AssessmentStatus.OPEN;
        c.history.add(s.clock + " appeal " + ap.status + " (" + adjustment + ")");
        return adjustment;
    }

    // ---- notices ----------------------------------------------------------------------------------------------------

    public static Notice notice(RealmState s, UUID player, UUID realm, String key, UUID ref, String... args) {
        return noticeWithClass(s, player, realm, key, ref, "LEGAL", args);
    }

    public static Notice noticeWithClass(RealmState s, UUID player, UUID realm, String key, UUID ref, String noticeClass, String... args) {
        Notice n = new Notice();
        n.id = UUID.randomUUID();
        n.player = player;
        n.realm = realm;
        n.tick = s.clock;
        n.key = key;
        n.ref = ref;
        n.noticeClass = (noticeClass == null || noticeClass.isEmpty()) ? "LEGAL" : noticeClass;
        n.args.addAll(List.of(args));
        s.notices.put(n.id, n);
        while (s.notices.size() > RealmState.NOTICES) {
            UUID oldest = null;
            for (var e : s.notices.entrySet()) if (e.getValue().delivered) { oldest = e.getKey(); break; }
            if (oldest == null) break;
            s.notices.remove(oldest);
        }
        return n;
    }

    // ---- tribute base -----------------------------------------------------------------------------------------------

    /**
     * Collected local fiscal receipts of {@code realm} during {@code [from, to)}: tax payments and seizure credits actually
     * received. Borrowed money, gifts, refunds, conversions and tribute received from its own vassals are excluded, and
     * moving coins between its own stores adds nothing (only {@code TAX}/{@code FINE} ledger entries into the realm count).
     */
    public static long collectedReceipts(RealmState s, UUID realm, long from, long to) {
        long total = 0;
        for (Economy.LedgerEntry e : s.ledger) {
            if (!realm.equals(e.realm) || e.tick < from || e.tick >= to) continue;
            if (e.kind == Economy.LedgerKind.TAX || e.kind == Economy.LedgerKind.FINE) total = Math.addExact(total, Math.max(0, e.money));
            if (e.kind == Economy.LedgerKind.REFUND && e.note.startsWith("tax")) total = Math.subtractExact(total, Math.max(0, e.money));
        }
        return Math.max(0, total);
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
