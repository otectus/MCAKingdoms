package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.FiscalModel.*;
import dev.otectus.mcakingdoms.realm.model.Justice.*;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Public finance in the world (handoff 10): the scheduler's fiscal work, payments, registration and graduated
 * enforcement. Taxes advance on the simulation clock whether the taxpayer is online or not. Ordinary assessment and
 * nonviolent collection need no witness; an armed seizure that turns into a battle would go through the event gate.
 */
public final class FiscalService {
    private FiscalService() {
    }

    // ---- scheduler ----------------------------------------------------------------------------------------------------

    /** One bounded pass over taxpayers and cases (inside the scheduler commit). */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        if (!RealmConfig.enabled() || !RealmConfig.get(RealmConfig.FISCAL, true)) {
            // Off: no new assessments or escalation; payments, appeals and release stay available elsewhere.
            FiscalHoldService.auditUpgradeFines(s, fx);
            deliverNotices(server, s, fx);
            return;
        }
        FiscalHoldService.auditUpgradeFines(s, fx);
        processResidenceSync(server, s, fx);
        int budget = RealmConfig.get(RealmConfig.FISCAL_PER_PASS, 16);
        List<Taxpayer> payers = new ArrayList<>(s.taxpayers.values());
        if (!payers.isEmpty()) {
            long cursor = s.cursors.getOrDefault("fiscal.taxpayer", 0L);
            for (int i = 0; i < Math.min(budget, payers.size()); i++) {
                Taxpayer t = payers.get((int) ((cursor + i) % payers.size()));
                var realm = s.realms.get(t.realm);
                if (realm == null || realm.status != Polity.Status.ACTIVE) continue;
                FiscalHoldService.syncHold(s, t, fx);
                if (FiscalHoldService.isHeld(s, t.id)) continue;
                var issued = Fiscal.issueFixedDues(s, t, 4);
                if (!issued.assessments().isEmpty()) fx.changed();
                if (t.kind == TaxpayerKind.BUSINESS) {
                    var cut = Fiscal.cutBusinessPeriods(s, t, 4);
                    for (Assessment a : cut) Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.bill", a.id, Long.toString(a.principal), Long.toString(a.dueAt / RealmState.DAY + 1));
                    if (!cut.isEmpty()) fx.changed();
                }
                autopay(server, s, t, fx);
            }
            s.cursors.put("fiscal.taxpayer", (cursor + budget) % Math.max(1, payers.size()));
        }
        List<Case> open = new ArrayList<>();
        for (Case c : s.cases.values()) if (c.stage != Stage.RESOLVED) open.add(c);
        if (!open.isEmpty()) {
            long cursor = s.cursors.getOrDefault("fiscal.case", 0L);
            for (int i = 0; i < Math.min(budget, open.size()); i++) {
                Case c = open.get((int) ((cursor + i) % open.size()));
                review(server, s, c, fx);
            }
            s.cursors.put("fiscal.case", (cursor + budget) % Math.max(1, open.size()));
        }
        deliverNotices(server, s, fx);
    }

    /** Whether this taxpayer currently has no open tax case at or beyond DELINQUENT (SPEC-14). */
    public static boolean isOnTime(RealmState s, Taxpayer t) {
        if (s == null || t == null) return false;
        for (Case c : s.cases.values()) {
            if (t.id.equals(c.taxpayer) && c.stage != Stage.RESOLVED && c.stage.ordinal() >= Stage.DELINQUENT.ordinal()) {
                return false;
            }
        }
        return true;
    }

    /** Autopay: draws only from the taxpayer's registered purse, only up to its per-period cap, oldest debt first. */
    public static void autopay(RealmState s, Taxpayer t, Effects fx) {
        autopay(null, s, t, fx);
    }

    /** Autopay with optional server for data-driven standing dispatches (SPEC-14). */
    public static void autopay(MinecraftServer server, RealmState s, Taxpayer t, Effects fx) {
        if (t.purse == null || t.autopayCap <= 0 || FiscalHoldService.isHeld(s, t.id)) return;
        Economy.Store purse = s.stores.get(t.purse);
        Economy.Store treasury = RealmService.treasury(s, t.realm).orElse(null);
        if (purse == null || treasury == null || purse.closed || !t.player.equals(purse.owner)) return;
        long owed = Math.max(0L, Fiscal.outstanding(s, t) - Fiscal.pendingTaxPayment(s, t.id));
        if (owed <= 0) return;
        Ordinance o = Fiscal.inForce(s, t.realm, s.clock).orElse(null);
        if (o == null) return;
        long period = Fiscal.periodIndex(t, o, s.clock);
        pruneAutopayCursors(s, t.id, period);
        String key = "autopay|" + t.id + "|" + period;
        long used = s.cursors.getOrDefault(key, 0L);
        Currency currency = s.currencyOf(t.realm);
        long amount = Math.min(owed, Math.min(t.autopayCap - used, Stores.availableMoney(purse, currency)));
        if (amount <= 0) return;
        try {
            Stores.pay(purse, treasury, amount, currency, null);
        } catch (Stores.Refusal blocked) {
            // SPEC-21 / LR-18: send one legal notice per period when autopay cannot find exact change.
            String failKey = "autopay_no_change|" + t.id + "|" + period;
            if (!s.cursors.containsKey(failKey)) {
                s.cursors.put(failKey, 1L);
                Polity.Realm realmRec = s.realms.get(t.realm);
                String realmName = (realmRec != null && realmRec.name != null && !realmRec.name.isBlank()) ? realmRec.name : "this realm";
                Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.autopay_no_change",
                        RealmState.stableId(failKey, "notice"), realmName);
                fx.changed();
            }
            return; // no exact change: the bill waits; nothing is rounded
        }
        boolean onTime = isOnTime(s, t);
        UUID op = RealmState.stableId(key, Long.toString(used));
        var payment = Fiscal.pay(s, t, amount, PaymentSource.AUTOPAY, op, null);
        s.record(t.realm, Economy.LedgerKind.TAX, "purse:" + t.player, "treasury", List.of(), amount, currency.id, payment.id, "tax autopay");
        s.cursors.put(key, used + amount);
        Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.autopaid", payment.id, Long.toString(amount));
        afterPayment(s, t);
        if (onTime && server != null && t.player != null) {
            dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                    server, "mcakingdoms:tax_paid_on_time", t.player, RealmService.kingdomIdOf(s, t.realm), payment.id);
        }
        fx.changed();
    }

    /** Removes {@code autopay|} and {@code autopay_no_change|} cursors two periods after their period ends (SPEC-21 / LR-18). */
    public static void pruneAutopayCursors(RealmState s, UUID taxpayerId, long currentPeriod) {
        if (s == null || taxpayerId == null) return;
        long keepMin = currentPeriod - 2L;
        String payPrefix = "autopay|" + taxpayerId + "|";
        String failPrefix = "autopay_no_change|" + taxpayerId + "|";
        s.cursors.keySet().removeIf(k -> {
            String suffix;
            if (k.startsWith(payPrefix)) suffix = k.substring(payPrefix.length());
            else if (k.startsWith(failPrefix)) suffix = k.substring(failPrefix.length());
            else return false;
            try {
                return Long.parseLong(suffix) < keepMin;
            } catch (NumberFormatException ignored) {
                return false;
            }
        });
    }

    /** After any payment: a case with nothing owed resolves, revoking warrants and restoring status. */
    public static void afterPayment(RealmState s, Taxpayer t) {
        for (Case c : s.cases.values()) {
            if (!t.id.equals(c.taxpayer) || c.stage == Stage.RESOLVED) continue;
            if (Fiscal.outstanding(s, c) == 0) resolve(s, c, "paid");
        }
    }

    static void resolve(RealmState s, Case c, String why) {
        c.stage = Stage.RESOLVED;
        c.resolution = why;
        c.resolvedAt = s.clock;
        c.history.add(s.clock + " resolved: " + why);
        for (UUID w : c.warrants) {
            Warrant warrant = s.warrants.get(w);
            if (warrant != null && (warrant.status == WarrantStatus.ACTIVE || warrant.status == WarrantStatus.EXECUTED)) CrimeEnforcement.resolved(s, warrant);
            if (warrant != null && warrant.status == WarrantStatus.ACTIVE) { warrant.status = WarrantStatus.REVOKED; warrant.reason = "debt resolved"; }
        }
        for (Outlaw o : s.outlaws.values())
            if (c.id.equals(o.caseId) && o.status == OutlawStatus.ACTIVE) { o.status = OutlawStatus.CLEARED; o.clearedAt = s.clock; }
        for (Custody k : s.custody.values())
            if (c.id.equals(k.caseId) && RealmService.active(k)) JusticeService.release(s, k, "realm.mcakingdoms.custody.release.paid");
        // Seized goods still in escrow and not credited go back to their owner's store.
        returnEscrow(s, c);
        Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.resolved", c.id);
    }

    /**
     * Moves one case forward to the stage its records have reached, once per stage, with the notices and legal steps of
     * each stage. A stage needing an official (collection, warrants, outlaw review) waits, with its reason, while the realm
     * has nobody able to act; deadlines are never restarted.
     */
    static void review(MinecraftServer server, RealmState s, Case c, Effects fx) {
        Taxpayer payer = c.taxpayer == null ? null : s.taxpayers.get(c.taxpayer);
        if (payer != null) FiscalHoldService.syncHold(s, payer, fx);
        for (Appeal ap : c.appeals) {
            if (ap.status == AppealStatus.FILED && s.clock >= ap.decideAt) {
                var realm = s.realms.get(c.realm);
                int generosity = realm == null ? 50 : realm.traits.generosity;
                long adjusted = Fiscal.decide(s, c, ap, generosity, "magistrate");
                if (ap.status == AppealStatus.UPHELD || ap.status == AppealStatus.ADJUSTED) {
                    boolean wasDetained = s.custody.values().stream()
                            .anyMatch(k -> c.id.equals(k.caseId) && (k.status == Justice.CustodyStatus.DETAINED || k.endedAt >= 0));
                    if (wasDetained && realm != null && realm.capital != null) {
                        var life = s.life.get(realm.capital);
                        if (life != null) PopulationService.raise(s, life, Society.GrievanceKind.UNJUST_DETENTION, 10, "appeal:" + ap.id);
                        PopulationService.adjustLegitimacyOnce(s, realm.id, "unjust_detention:" + ap.id, -3);
                    }
                }
                Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.appeal_" + ap.status.name().toLowerCase(Locale.ROOT), ap.id, Long.toString(adjusted));
                if (fx != null) fx.changed();
            }
        }
        if (Fiscal.outstanding(s, c) == 0 || Fiscal.stage(s, c, s.clock) == Stage.RESOLVED) {
            resolve(s, c, "settled");
            if (fx != null) fx.changed();
            return;
        }
        if (FiscalHoldService.isCaseHeld(s, c)) {
            if (c.history.isEmpty() || !c.history.get(c.history.size() - 1).endsWith("paused: fiscal hold")) {
                c.history.add(s.clock + " paused: fiscal hold");
                if (fx != null) fx.changed();
            }
            return;
        }
        for (UUID id : c.assessments) {
            Assessment a = s.assessments.get(id);
            if (a == null) continue;
            long fine = Fiscal.applyFines(s, a, s.clock);
            if (fine > 0) {
                Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.fine", a.id, Long.toString(fine), Long.toString(a.outstanding()));
                c.history.add(s.clock + " fine " + fine + " on " + a.id);
                if (fx != null) fx.changed();
            }
        }
        Fiscal.checkInstallment(s, c);
        Ordinance liveOrd = Fiscal.inForce(s, c.realm, s.clock).orElse(null);
        LawPolicy.Effective law = LawPolicy.effective(liveOrd);
        Stage reached = Fiscal.stage(s, c, s.clock, law.seizure(), law.arrest(), law.outlawry());
        if (reached == Stage.RESOLVED) {
            resolve(s, c, "settled");
            if (fx != null) fx.changed();
            return;
        }
        if (reached.ordinal() <= c.stage.ordinal() && c.stage != Stage.ISSUED) {
            // Lower stage (payment, installments, appeal) never re-runs past steps; warrants already issued stay valid until review.
            if (reached.ordinal() < c.stage.ordinal() && c.stage.ordinal() >= Stage.SEIZURE.ordinal() && reached.ordinal() < Stage.SEIZURE.ordinal()) {
                for (UUID w : c.warrants) { Warrant warrant = s.warrants.get(w); if (warrant != null && warrant.status == WarrantStatus.ACTIVE) { warrant.status = WarrantStatus.REVOKED; warrant.reason = "case cured"; } }
                if (reached.ordinal() < Stage.OUTLAW.ordinal()) {
                    for (Outlaw o : s.outlaws.values()) {
                        if (c.id.equals(o.caseId) && o.status == OutlawStatus.ACTIVE) { o.status = OutlawStatus.CLEARED; o.clearedAt = s.clock; }
                    }
                }
                c.stage = reached;
                c.stageSince = s.clock;
                c.history.add(s.clock + " cured to " + reached);
                fx.changed();
                return;
            }
            if (c.stage.ordinal() >= Stage.ARREST_ELIGIBLE.ordinal() && law.arrest()) {
                boolean renewArrest = false;
                for (UUID wId : c.warrants) {
                    Warrant w = s.warrants.get(wId);
                    if (w != null && w.kind == WarrantKind.ARREST && w.status == WarrantStatus.ACTIVE && s.clock >= w.expiresAt) {
                        w.status = WarrantStatus.EXPIRED;
                        w.reason = "expired";
                        renewArrest = true;
                        fx.changed();
                    }
                }
                if (renewArrest && c.warrants.stream().map(s.warrants::get).noneMatch(w -> w != null && w.kind == WarrantKind.ARREST && w.status == WarrantStatus.ACTIVE)) {
                    Warrant fresh = warrant(s, c, WarrantKind.ARREST, Fiscal.outstanding(s, c));
                    CrimeEnforcement.adopt(s, fresh);
                    Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.arrest_warrant", fresh.id, Long.toString(fresh.ceiling));
                    fx.changed();
                }
            }
            return;
        }
        // Escalate at most one stage per review, so offline deadlines produce one notice per stage and no instant chain.
        Stage next = Stage.values()[Math.min(reached.ordinal(), c.stage.ordinal() + 1)];
        if (next.ordinal() >= Stage.COLLECTION_AUTHORIZED.ordinal()) {
            Optional<String> collector = collector(server, s, c.realm);
            if (collector.isEmpty()) {
                if (!c.history.isEmpty() && c.history.get(c.history.size() - 1).endsWith("waiting: no collector")) return;
                c.history.add(s.clock + " waiting: no collector");
                fx.changed();
                return;
            }
        }
        c.stage = next;
        c.stageSince = s.clock;
        c.history.add(s.clock + " stage " + next);
        long owed = Fiscal.outstanding(s, c);
        switch (next) {
            case DUE -> { }
            case GRACE -> Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.grace", c.id, Long.toString(owed));
            case DELINQUENT -> {
                Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.delinquent", c.id, Long.toString(owed));
                if (server != null && c.player != null) {
                    dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                            server, "mcakingdoms:tax_default", c.player, RealmService.kingdomIdOf(s, c.realm),
                            RealmState.stableId("tax_default", c.id.toString()));
                }
            }
            case COLLECTION_AUTHORIZED -> Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.collection", c.id, Long.toString(owed));
            case SEIZURE -> {
                if (law.seizure()) {
                    Warrant w = warrant(s, c, WarrantKind.SEIZURE, owed);
                    Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.seizure_warrant", w.id, Long.toString(owed));
                    seize(s, c, w);
                }
            }
            case ARREST_ELIGIBLE -> {
                if (law.arrest()) {
                    Warrant w = warrant(s, c, WarrantKind.ARREST, owed);
                    CrimeEnforcement.adopt(s, w);
                    Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.arrest_warrant", w.id, Long.toString(owed));
                }
            }
            case OUTLAW -> {
                if (law.outlawry() && !JusticeService.outlaw(s, c.player, c.realm)) {
                    Outlaw o = new Outlaw();
                    o.id = UUID.randomUUID();
                    o.player = c.player;
                    o.realm = c.realm;
                    o.caseId = c.id;
                    o.since = s.clock;
                    o.reason = "realm.mcakingdoms.outlaw.reason.default";
                    o.decidedBy = collector(server, s, c.realm).orElse("magistrate");
                    s.outlaws.put(o.id, o);
                    Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.outlaw", o.id, Long.toString(owed));
                    s.news(c.realm, "realm.mcakingdoms.news.outlaw", Conflict.Visibility.REALM, "outlaw|" + o.id, RealmService.personNameFromState(s, c.player));
                }
            }
            default -> { }
        }
        fx.changed();
    }

    /** The official who may authorize collection now (a living, free holder of COLLECT/ENFORCE or the ruler), by name. */
    static Optional<String> collector(MinecraftServer server, RealmState s, UUID realmId) {
        var realm = s.realms.get(realmId);
        if (realm == null) return Optional.empty();
        if (realm.origin == Polity.Origin.LEGACY_KINGDOM) {
            return RealmService.ruler(server, realm).map(r -> r.name.isEmpty() ? "leader" : r.name);
        }
        for (Polity.Role role : List.of(Polity.Role.COLLECTOR, Polity.Role.MAGISTRATE, Polity.Role.STEWARD)) {
            var p = realm.court.officials.get(role);
            if (p != null && free(s, p.id)) return Optional.of(p.name);
        }
        var liveRuler = RealmService.ruler(server, realm).orElse(null);
        if (liveRuler != null && free(s, liveRuler.id)) return Optional.of(liveRuler.name);
        if (realm.court.regent != null && free(s, realm.court.regent.id)) return Optional.of(realm.court.regent.name);
        return Optional.empty();
    }

    static boolean free(RealmState s, UUID person) {
        var p = s.people.get(person);
        if (p != null && p.status == Society.PersonStatus.DECEASED) return false;
        return s.custody.values().stream().noneMatch(c -> c.person.equals(person) && RealmService.active(c));
    }

    static Warrant warrant(RealmState s, Case c, WarrantKind kind, long ceiling) {
        for (UUID id : c.warrants) {
            Warrant w = s.warrants.get(id);
            if (w != null && w.kind == kind && w.status == WarrantStatus.ACTIVE) return w;
        }
        Warrant w = new Warrant();
        w.id = UUID.randomUUID();
        w.realm = c.realm;
        w.caseId = c.id;
        w.subject = c.player;
        w.subjectName = RealmService.personNameFromState(s, c.player);
        w.kind = kind;
        w.ceiling = ceiling;
        w.issuedAt = s.clock;
        w.expiresAt = s.clock + 60 * RealmState.DAY;
        w.reviewAt = s.clock + 24 * RealmState.DAY;
        w.authority = "collector";
        Taxpayer t = s.taxpayers.get(c.taxpayer);
        if (t != null) {
            w.eligibleStores.addAll(t.assets);
            if (t.purse != null) w.eligibleStores.add(t.purse);
            if (t.businessStore != null) w.eligibleStores.add(t.businessStore);
        }
        s.warrants.put(w.id, w);
        c.warrants.add(w.id);
        return w;
    }

    /**
     * Executes a seizure warrant against the debtor's registered stores only (they are mediated custody, so this works
     * while the debtor is offline): money first, credited at face value; then goods into the realm's escrow at a frozen
     * appraisal, credited once at 80% of that value; anything over the ceiling stays with its owner. Indivisible items worth
     * far more than the remaining debt are skipped in favour of other assets.
     */
    static void seize(RealmState s, Case c, Warrant w) {
        Taxpayer t = s.taxpayers.get(c.taxpayer);
        Economy.Store treasury = RealmService.treasury(s, c.realm).orElse(null);
        if (t == null || treasury == null) { w.status = WarrantStatus.BLOCKED; w.reason = "no treasury or taxpayer"; return; }
        Currency currency = s.currencyOf(c.realm);
        long remaining = Math.min(w.ceiling, Fiscal.outstanding(s, c));
        for (UUID storeId : w.eligibleStores) {
            if (remaining <= 0) break;
            Economy.Store store = s.stores.get(storeId);
            if (store == null || store.closed || !c.player.equals(store.owner)) continue;
            long money = Math.min(remaining, Stores.availableMoney(store, currency));
            if (money > 0) {
                try {
                    Stores.pay(store, treasury, money, currency, null);
                    var payment = Fiscal.pay(s, t, money, PaymentSource.SEIZURE, RealmState.stableId("seize", w.id.toString(), storeId.toString(), "money"), null);
                    s.record(c.realm, Economy.LedgerKind.SEIZURE, "store:" + storeId, "treasury", List.of(), money, currency.id, payment.id, "seizure of money");
                    w.recovered += money;
                    remaining -= money;
                } catch (Stores.Refusal noChange) {
                    // try goods instead
                }
            }
        }
        if (remaining > 0) {
            Economy.Store escrow = escrow(s, c.realm, treasury);
            for (UUID storeId : w.eligibleStores) {
                if (remaining <= 0) break;
                Economy.Store store = s.stores.get(storeId);
                if (store == null || store.closed || !c.player.equals(store.owner)) continue;
                for (Stack st : Stores.available(store)) {
                    if (remaining <= 0) break;
                    if (currency.isMoney(st)) continue;
                    long unit = Valuation.value(st);
                    if (unit <= 0) continue;
                    long credit = unit * 8 / 10;
                    if (credit <= 0) continue;
                    if (st.maxDamage > 0 && unit > remaining * 2) continue; // indivisible and far above the debt: prefer other assets
                    long count = Math.min(st.count, (remaining + credit - 1) / credit);
                    Stack take = st.withCount(count);
                    if (!Stores.fits(escrow, List.of(take))) break;
                    Stores.move(store, escrow, List.of(take));
                    long credited = Math.min(remaining, credit * count);
                    var payment = Fiscal.pay(s, t, credited, PaymentSource.SEIZURE, RealmState.stableId("seize", w.id.toString(), storeId.toString(), take.kindKey()), null);
                    s.record(c.realm, Economy.LedgerKind.SEIZURE, "store:" + storeId, "escrow", List.of(take), credited, currency.id, payment.id,
                            "seized in kind at frozen appraisal " + unit + " each, credited at 80%");
                    w.recovered += credited;
                    remaining -= credited;
                }
            }
        }
        if (w.recovered > 0) Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.seized", w.id, Long.toString(w.recovered), Long.toString(Fiscal.outstanding(s, c)));
        else { w.reason = "no eligible registered assets"; Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.seizure_none", w.id); }
        if (Fiscal.outstanding(s, c) == 0) { w.status = WarrantStatus.EXECUTED; resolve(s, c, "seizure"); }
    }

    static Economy.Store escrow(RealmState s, UUID realm, Economy.Store treasury) {
        for (Economy.Store st : s.stores.values()) if (st.kind == Economy.StoreKind.ESCROW && realm.equals(st.realm) && !st.closed) return st;
        Economy.Store e = new Economy.Store();
        e.id = RealmState.stableId("escrow", realm.toString());
        e.kind = Economy.StoreKind.ESCROW;
        e.ownerKind = Economy.OwnerKind.REALM;
        e.owner = realm;
        e.realm = realm;
        e.settlement = treasury.settlement;
        e.dimension = treasury.dimension;
        e.pos = treasury.pos;
        e.slots = 108;
        e.name = "escrow";
        e.anchorPresent = false;
        s.stores.put(e.id, e);
        return e;
    }

    /** Goods seized but the case was then resolved by payment in money: in-kind credits stand (they were the agreed valuation). */
    static void returnEscrow(RealmState s, Case c) {
        // In-kind seizures are credited once at their frozen valuation, so the goods now belong to the realm; nothing to return.
    }

    // ---- notices ------------------------------------------------------------------------------------------------------

    private static final Map<UUID, Long> LAST_AMBIENT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Set<UUID> SEEN_AMBIENT = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public static void clearAmbient() {
        LAST_AMBIENT.clear();
        SEEN_AMBIENT.clear();
    }

    static boolean isLegalNotice(Notice n) {
        return n == null || n.noticeClass == null || n.noticeClass.isEmpty() || "LEGAL".equalsIgnoreCase(n.noticeClass);
    }

    static void deliverNotices(MinecraftServer server, RealmState s, Effects fx) {
        if (server == null) return;
        for (Notice n : s.notices.values()) {
            if (n.delivered) continue;
            ServerPlayer player = server.getPlayerList().getPlayer(n.player);
            if (player == null) continue;
            boolean legal = isLegalNotice(n);
            n.delivered = true;
            n.deliveredAt = s.clock;
            n.channel = legal ? "legal" : "chat";
            fx.changed();
            String openTask = (n.key != null && n.key.contains("trade_offer")) ? "realm.answer_trade" : "taxes.status";
            Component text = notice(s, n).copy().append(" ")
                    .append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                            Component.translatableWithFallback("interaction.mcakingdoms.chat.open", "[Open]"),
                            openTask));
            UUID playerId = n.player;
            if (legal) {
                // SPEC-04 / LR-02: legal notices bypass ambient filters and always arrive as a direct system message.
                fx.later(srv -> { var p = srv.getPlayerList().getPlayer(playerId); if (p != null) p.sendSystemMessage(text); });
            } else {
                fx.later(srv -> { var p = srv.getPlayerList().getPlayer(playerId); if (p != null) dev.otectus.mcakingdoms.network.NetworkHandler.sendAmbientNotice(p, text); });
            }
        }
        // Keep delivered Journal records for 30 simulated days (SPEC-04).
        long cutoff = s.clock - 30L * RealmState.DAY;
        if (cutoff > 0) {
            int pruned = 0;
            for (var it = s.notices.values().iterator(); it.hasNext() && pruned < 32; ) {
                Notice n = it.next();
                if (!n.delivered || n.deliveredAt < 0 || n.deliveredAt >= cutoff) continue;
                it.remove();
                pruned++;
                fx.changed();
            }
        }
        if (!RealmConfig.get(RealmConfig.AMBIENT_NOTICES, true) || s.news.isEmpty()) return;
        long cooldown = RealmConfig.get(RealmConfig.NOTICE_SECONDS, 30) * 20L;
        Conflict.News latest = null;
        for (int i = s.news.size() - 1; i >= 0 && i >= s.news.size() - 8; i--) {
            Conflict.News n = s.news.get(i);
            if (n.visibility == Conflict.Visibility.PUBLIC && s.clock - n.tick <= 200 && SEEN_AMBIENT.add(n.id)) {
                latest = n;
                break;
            }
        }
        if (latest == null) return;
        if (SEEN_AMBIENT.size() > 2048) SEEN_AMBIENT.clear();
        Conflict.News event = latest;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            long last = LAST_AMBIENT.getOrDefault(player.getUUID(), Long.MIN_VALUE / 2);
            if (s.clock - last < cooldown) continue;
            var standingIn = RealmService.realmAt(player.serverLevel(), player.blockPosition());
            boolean relevant = (event.realm != null && standingIn.isPresent() && standingIn.get().id.equals(event.realm))
                    || RealmService.residenceRealms(player).contains(event.realm);
            if (!relevant) continue;
            LAST_AMBIENT.put(player.getUUID(), s.clock);
            String realmLabel = event.realm == null || s.realms.get(event.realm) == null
                    ? (standingIn.isPresent() ? standingIn.get().name : "Settlement")
                    : s.realms.get(event.realm).name;
            String task = (event.key != null && (event.key.contains("job") || event.key.contains("short") || event.key.contains("food")))
                    ? "jobs.accept" : "realm.overview";
            Component msg = Component.translatableWithFallback("realm.mcakingdoms.notice.prefix", "[%s] ", realmLabel)
                    .copy().withStyle(ChatFormatting.GOLD)
                    .append(RealmText.day(event.tick).copy().append(": ")
                            .append(RealmText.stored(event.key, event.args)).withStyle(ChatFormatting.GRAY))
                    .append(" ")
                    .append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                            Component.translatableWithFallback("interaction.mcakingdoms.chat.open", "[Open]"),
                            task));
            fx.later(srv -> { var p = srv.getPlayerList().getPlayer(player.getUUID()); if (p != null) dev.otectus.mcakingdoms.network.NetworkHandler.sendAmbientNotice(p, msg); });
        }
    }

    public static Component notice(RealmState s, Notice n) {
        String realm = Optional.ofNullable(s.realms.get(n.realm)).map(r -> r.name).orElse("?");
        List<Object> args = new ArrayList<>();
        args.add(realm);
        args.addAll(n.args);
        return Component.translatableWithFallback("realm.mcakingdoms.notice.prefix", "[%s] ", realm).copy().withStyle(ChatFormatting.GOLD)
                .append(Component.translatableWithFallback(n.key, n.key, args.toArray()).copy().withStyle(ChatFormatting.WHITE));
    }

    /** On login: builds one readable summary of everything served while away (SPEC-04 / LR-02). */
    public static List<Component> digest(MinecraftServer server, ServerPlayer player) {
        RealmState s = RealmService.state(server);
        List<Notice> unread = unreadNoticesFor(s, player.getUUID());
        if (unread.isEmpty()) return List.of();
        return List.of(formatLoginDigest(s, player.getUUID(), unread));
    }

    /**
     * Sends one consolidated login digest directly (bypassing ambient filters) and marks the included
     * notices delivered only after sending, so the scheduler does not re-send each one individually (SPEC-04 / LR-02).
     */
    public static void deliverLoginDigest(MinecraftServer server, ServerPlayer player) {
        if (server == null || player == null) return;
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return;
        RealmState s = store.read();
        List<Notice> unread = unreadNoticesFor(s, player.getUUID());
        if (unread.isEmpty()) return;
        Component summary = formatLoginDigest(s, player.getUUID(), unread);
        List<UUID> included = unread.stream().map(n -> n.id).toList();
        player.sendSystemMessage(summary);
        store.commit(server, "login-digest", st -> {
            for (UUID id : included) {
                Notice n = st.notices.get(id);
                if (n != null && !n.delivered) {
                    n.delivered = true;
                    n.deliveredAt = st.clock;
                    n.channel = "digest";
                }
            }
            return null;
        });
    }

    private static List<Notice> unreadNoticesFor(RealmState s, UUID playerId) {
        List<Notice> out = new ArrayList<>();
        for (Notice n : s.notices.values()) {
            if (playerId.equals(n.player) && !n.delivered) out.add(n);
        }
        return out;
    }

    static Component formatLoginDigest(RealmState s, UUID playerId, List<Notice> unread) {
        int bills = 0;
        int warrants = 0;
        long nearestDue = Long.MAX_VALUE;
        long owedTotal = 0L;
        String unit = "";
        String realmName = "";
        Set<String> currencies = new LinkedHashSet<>();
        for (Notice n : unread) {
            if (realmName.isEmpty() && n.realm != null) {
                var r = s.realms.get(n.realm);
                if (r != null) realmName = r.name;
            }
            if (n.key != null && (n.key.contains("bill") || n.key.contains("fine") || n.key.contains("grace") || n.key.contains("delinquent"))) {
                bills++;
            }
            if (n.key != null && (n.key.contains("warrant") || n.key.contains("detained") || n.key.contains("outlaw"))) {
                warrants++;
            }
        }
        for (Taxpayer t : s.taxpayers.values()) {
            if (!playerId.equals(t.player)) continue;
            long owed = Fiscal.outstanding(s, t);
            if (owed <= 0) continue;
            Currency cur = s.currencyOf(t.realm);
            currencies.add(cur.id);
            if (unit.isEmpty()) unit = cur.unit;
            if (currencies.size() == 1) owedTotal = Math.addExact(owedTotal, owed);
            if (realmName.isEmpty()) {
                var r = s.realms.get(t.realm);
                if (r != null) realmName = r.name;
            }
        }
        for (Assessment a : s.assessments.values()) {
            Taxpayer t = s.taxpayers.get(a.taxpayer);
            if (t == null || !playerId.equals(t.player) || a.outstanding() <= 0 || a.status == AssessmentStatus.WAIVED) continue;
            if (a.dueAt >= s.clock && a.dueAt < nearestDue) nearestDue = a.dueAt;
        }
        Component link = dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                Component.translatableWithFallback("realm.mcakingdoms.notice.read_and_pay", "[Read and pay]"),
                "taxes.status");
        if (bills > 0 && owedTotal > 0 && currencies.size() == 1) {
            Component duePart = nearestDue < Long.MAX_VALUE
                    ? Component.translatableWithFallback("realm.mcakingdoms.notice.digest_due", " The next is due in %s.",
                            dev.otectus.mcakingdoms.interaction.Names.durationText(Math.max(0L, nearestDue - s.clock)))
                    : Component.empty();
            Component warrantPart = warrants > 0
                    ? Component.translatableWithFallback("realm.mcakingdoms.notice.digest_warrants", " %s warrant or detention notice(s).", warrants)
                    : Component.empty();
            return Component.translatableWithFallback("realm.mcakingdoms.notice.digest_bills",
                    "While you were away: %s tax notice(s) from %s, %s %s owed.",
                    bills, realmName.isEmpty() ? "?" : realmName, owedTotal, unit)
                    .copy().withStyle(ChatFormatting.GOLD)
                    .append(duePart.copy().withStyle(ChatFormatting.WHITE))
                    .append(warrantPart.copy().withStyle(ChatFormatting.RED))
                    .append(" ")
                    .append(link);
        }
        return Component.translatableWithFallback("realm.mcakingdoms.notice.digest",
                "While you were away, %s realm notices were served. Their deadlines ran on the simulation clock. Open Kingdom Hub › My taxes and obligations.", unread.size())
                .copy().withStyle(ChatFormatting.GOLD)
                .append(" ")
                .append(link);
    }

    // ---- registration -------------------------------------------------------------------------------------------------

    /**
     * Registers the player's residence with the realm of their recorded civic residence, prospectively: the first period
     * begins now (or, for residents recorded before 0.4.0, after the published migration grace), with a migration notice.
     */
    public static Taxpayer registerResident(MinecraftServer server, ServerPlayer player, boolean migrated) {
        var residence = RealmService.residence(player).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.fiscal.no_residence", "You have no recorded residence. Register your residence first."));
        var realm = RealmService.realmOf(server, residence.id()).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.unenrolled", "This settlement is not enrolled in a realm yet."));
        long civicRev = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).getCivicIdentity(player)
                .map(dev.otectus.mcakingdoms.api.CivicIdentityView::lastResidenceChange).orElse(0L);
        return RealmService.store(server).commit(server, "register-resident", s -> {
            syncTaxpayerResidence(s, player.getUUID(), player.getGameProfile().getName(),
                    residence.id(), realm.id, civicRev, migrated, true, null);
            return Fiscal.taxpayer(s, realm.id, player.getUUID(), TaxpayerKind.RESIDENT, null).orElseThrow();
        });
    }

    /** Enqueues (or updates) an idempotent residence sync request keyed by player + civic revision (0.5.4 T3). */
    public static void enqueueResidenceSync(MinecraftServer server, ServerPlayer player, UUID targetSettlement, long civicRevision) {
        if (server == null || player == null || !RealmConfig.enabled() || !RealmConfig.get(RealmConfig.FISCAL, true)) return;
        UUID canonical = targetSettlement == null ? null : dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).resolveSettlementId(targetSettlement);
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return;
        store.commit(server, "residence-sync", s -> {
            ResidenceSyncRequest prev = s.residenceSync.get(player.getUUID());
            if (prev != null && civicRevision < prev.civicRevision) {
                return null;
            }
            if (prev != null && civicRevision == prev.civicRevision && Objects.equals(prev.targetSettlement, canonical) && prev.applied) {
                return null;
            }
            ResidenceSyncRequest req = prev == null ? new ResidenceSyncRequest() : prev;
            req.player = player.getUUID();
            req.playerName = player.getGameProfile().getName();
            req.targetSettlement = canonical;
            req.civicRevision = civicRevision;
            req.requestedAt = s.clock;
            req.applied = false;
            req.status = "QUEUED";
            s.residenceSync.put(player.getUUID(), req);
            UUID targetRealm = canonical == null ? null : s.sovereignty.get(canonical);
            applySyncRequest(s, req, targetRealm, false, null);
            return null;
        });
    }

    /** Processes queued residence sync requests once settlements finish enrolling or merge. */
    public static int processResidenceSync(MinecraftServer server, RealmState s, Effects fx) {
        if (s == null || s.residenceSync.isEmpty()) return 0;
        var api = server == null ? null : dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server);
        int applied = 0;
        for (ResidenceSyncRequest req : s.residenceSync.values()) {
            if (req.applied) continue;
            UUID settlement = req.targetSettlement;
            if (settlement != null && api != null) {
                settlement = api.resolveSettlementId(settlement);
                req.targetSettlement = settlement;
            }
            UUID targetRealm = settlement == null ? null : s.sovereignty.get(settlement);
            if (applySyncRequest(s, req, targetRealm, false, fx)) {
                applied++;
                if (fx != null) fx.changed();
            }
        }
        return applied;
    }

    static boolean applySyncRequest(RealmState s, ResidenceSyncRequest req, UUID targetRealm, boolean explicitRegistration, Effects fx) {
        boolean changed = syncTaxpayerResidence(s, req.player, req.playerName, req.targetSettlement, targetRealm,
                req.civicRevision, req.migrated, explicitRegistration, fx);
        if (targetRealm != null) {
            req.applied = true;
            req.status = changed ? "APPLIED" : "NOOP";
            s.markApplied("fiscal-migration|" + req.player);
        } else {
            req.applied = false;
            req.status = "PENDING_ENROLLMENT";
        }
        return changed;
    }

    /** Pure model synchronization for a resident taxpayer move/registration (0.5.4 T3). */
    public static boolean syncTaxpayerResidence(RealmState s, UUID playerId, String playerName, UUID targetSettlement,
                                                UUID targetRealmId, long civicRevision, boolean migrated,
                                                boolean explicitRegistration, Effects fx) {
        if (s == null || playerId == null) return false;
        boolean changed = false;
        if (targetRealmId == null) {
            for (Taxpayer other : s.taxpayers.values()) {
                if (playerId.equals(other.player) && other.kind == TaxpayerKind.RESIDENT && other.closedAt < 0
                        && !Objects.equals(targetSettlement, other.settlement)) {
                    Fiscal.close(s, other, "CROSS_REALM_MOVE_PENDING");
                    Fiscal.notice(s, playerId, other.realm, "realm.mcakingdoms.notice.jurisdiction_changed",
                            other.id, "awaiting enrollment");
                    changed = true;
                }
            }
            return changed;
        }
        Taxpayer existing = Fiscal.taxpayer(s, targetRealmId, playerId, TaxpayerKind.RESIDENT, null).orElse(null);
        for (Taxpayer other : s.taxpayers.values()) {
            if (playerId.equals(other.player) && other.kind == TaxpayerKind.RESIDENT && other.closedAt < 0
                    && !targetRealmId.equals(other.realm)) {
                Fiscal.close(s, other, "CROSS_REALM_MOVE");
                Fiscal.notice(s, playerId, other.realm, "realm.mcakingdoms.notice.jurisdiction_changed",
                        other.id, RealmService.realmName(s, targetRealmId).getString());
                changed = true;
            }
        }
        if (existing != null && existing.closedAt >= 0 && "MANUAL".equals(existing.closeReason)
                && !explicitRegistration && Objects.equals(existing.settlement, targetSettlement)) {
            return changed;
        }
        if (existing != null && existing.closedAt < 0) {
            if (Objects.equals(existing.settlement, targetSettlement)) {
                if (playerName != null && !playerName.isEmpty()) existing.playerName = playerName;
                return changed;
            }
            Fiscal.register(s, targetRealmId, targetSettlement, TaxpayerKind.RESIDENT, playerId, playerName, null, "", s.clock);
            return true;
        }
        boolean reopened = existing != null && existing.closedAt >= 0;
        long liableFrom = (migrated && existing == null)
                ? s.clock + RealmConfig.get(RealmConfig.MIGRATION_GRACE_DAYS, 24) * RealmState.DAY
                : s.clock;
        Taxpayer t = Fiscal.register(s, targetRealmId, targetSettlement, TaxpayerKind.RESIDENT,
                playerId, playerName, null, "", liableFrom);
        t.migrated |= migrated;
        if (existing == null || reopened) {
            if (migrated && existing == null) {
                Fiscal.notice(s, playerId, targetRealmId, "realm.mcakingdoms.notice.migration",
                        t.id, Long.toString(t.liableFrom / RealmState.DAY + 1));
            } else {
                Fiscal.notice(s, playerId, targetRealmId, "realm.mcakingdoms.notice.registered",
                        t.id, Long.toString(Math.max(s.clock, t.nextPeriodAt >= 0 ? t.nextPeriodAt : t.liableFrom) / RealmState.DAY + 1));
            }
        }
        return true;
    }

    /** Registers a business at a registered stall: its receipts are taxed and its licence, if any, is due each period. */
    public static Taxpayer registerBusiness(MinecraftServer server, ServerPlayer player, UUID businessStore, String name) {
        RealmState state = RealmService.state(server);
        Economy.Store store = state.stores.get(businessStore);
        if (store == null || !player.getUUID().equals(store.owner) || store.kind != Economy.StoreKind.BUSINESS)
            throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_your_stall", "Register a market stall you own first.");
        if (store.realm == null) throw new Stores.Refusal("realm.mcakingdoms.store.unenrolled", "This settlement is not enrolled in a realm yet.");
        return RealmService.store(server).commit(server, "register-business", s -> {
            Taxpayer t = Fiscal.register(s, store.realm, store.settlement, TaxpayerKind.BUSINESS, player.getUUID(), player.getGameProfile().getName(), businessStore, name, s.clock);
            t.assets.add(businessStore);
            Fiscal.notice(s, player.getUUID(), store.realm, "realm.mcakingdoms.notice.business_registered", t.id, name);
            return t;
        });
    }

    /** Reconciles canonical residence with the player's tax account on login (never silently skips a missed move). */
    public static void migrateOnLogin(MinecraftServer server, ServerPlayer player) {
        if (!RealmConfig.enabled() || !RealmConfig.get(RealmConfig.FISCAL, true)) return;
        RealmState s = RealmService.state(server);
        var api = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server);
        var residence = RealmService.residence(player);
        if (residence.isEmpty()) return;
        long civicRev = api.getCivicIdentity(player).map(dev.otectus.mcakingdoms.api.CivicIdentityView::lastResidenceChange).orElse(0L);
        boolean migrated = !s.wasApplied("fiscal-migration|" + player.getUUID());
        boolean anyResident = s.taxpayers.values().stream().anyMatch(t -> player.getUUID().equals(t.player) && t.kind == TaxpayerKind.RESIDENT);
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return;
        try {
            store.commit(server, "login-residence-sync", st -> {
                ResidenceSyncRequest req = st.residenceSync.computeIfAbsent(player.getUUID(), id -> {
                    ResidenceSyncRequest r = new ResidenceSyncRequest();
                    r.player = id;
                    return r;
                });
                if (civicRev >= req.civicRevision) {
                    req.playerName = player.getGameProfile().getName();
                    req.targetSettlement = residence.get().id();
                    req.civicRevision = civicRev;
                    req.requestedAt = st.clock;
                    req.migrated = migrated && !anyResident;
                    req.applied = false;
                }
                UUID targetRealm = req.targetSettlement == null ? null : st.sovereignty.get(req.targetSettlement);
                applySyncRequest(st, req, targetRealm, false, null);
                return null;
            });
        } catch (RuntimeException refused) {
            // Will retry on enrollment / next login.
        }
    }

    public record PaymentQuote(
            boolean valid,
            boolean treasuryMissingRepairable,
            String blockKey,
            Component statusMessage,
            UUID taxpayerId,
            UUID realmId,
            String realmName,
            String currencyUnit,
            UUID treasuryId,
            long treasuryGeneration,
            boolean closedAccount,
            UUID chosenBill,
            long outstanding,
            long pendingPayment,
            long netPayable,
            long currentCredit,
            long requestedAmount,
            long allocatedToBills,
            long excessCredit,
            long carriedMoney,
            long purseMoney,
            boolean canPayExact,
            boolean hasPurseSupport) {
    }

    /** Pure, write-free server quote for `taxes.pay` review & revalidation (0.5.4 T5). */
    public static PaymentQuote quotePayment(ServerPlayer player, UUID taxpayerId, long requestedAmount, UUID chosenBill) {
        MinecraftServer server = player.getServer();
        RealmState s = RealmService.state(server);
        Taxpayer t = taxpayerId == null ? null : s.taxpayers.get(taxpayerId);
        if (t == null || !player.getUUID().equals(t.player)) {
            return new PaymentQuote(false, false, "realm.mcakingdoms.fiscal.not_yours",
                    Component.translatableWithFallback("realm.mcakingdoms.fiscal.not_yours", "That account is not yours."),
                    taxpayerId, null, "?", "", null, -1L, false, chosenBill, 0, 0, 0, 0, requestedAmount, 0, 0, 0, 0, false, false);
        }
        Polity.Realm realm = s.realms.get(t.realm);
        String realmName = realm == null ? "?" : realm.name;
        Currency currency = s.currencyOf(t.realm);
        long outstanding = Fiscal.outstanding(s, t);
        long pending = Fiscal.pendingTaxPayment(s, t.id);
        long netPayable = Math.max(0L, outstanding - pending);
        long credit = s.credits.getOrDefault(t.id, 0L);
        boolean closed = t.closedAt >= 0;

        long allocatable = netPayable;
        if (chosenBill != null) {
            Assessment a = s.assessments.get(chosenBill);
            if (a == null || !t.id.equals(a.taxpayer) || !t.realm.equals(a.realm)
                    || a.status == AssessmentStatus.WAIVED || a.outstanding() <= 0) {
                return new PaymentQuote(false, false, "realm.mcakingdoms.fiscal.invalid_bill",
                        Component.translatableWithFallback("realm.mcakingdoms.fiscal.invalid_bill", "The chosen bill is no longer open on this account."),
                        t.id, t.realm, realmName, currency.unit, null, -1L, closed, chosenBill,
                        outstanding, pending, netPayable, credit, requestedAmount, 0, 0, 0, 0, false, false);
            }
            allocatable = netPayable;
        }
        long amount = requestedAmount > 0 ? requestedAmount : netPayable;
        long allocated = Math.min(amount, allocatable);
        long excess = Math.max(0L, amount - allocatable);

        var tr = TreasuryResolver.inspect(s, t.realm);
        if (!tr.usableForPayment()) {
            boolean repairable = tr.status() == TreasuryResolver.Status.MISSING_REPAIRABLE;
            Component why = TreasuryResolver.reasonComponent(tr);
            return new PaymentQuote(false, repairable, tr.reasonKey(), why,
                    t.id, t.realm, realmName, currency.unit, null, -1L, closed, chosenBill,
                    outstanding, pending, netPayable, credit, amount, allocated, excess, 0, 0, false, false);
        }
        var hold = FiscalHoldService.blockReason(s, t);
        if (hold.isPresent()) {
            return new PaymentQuote(false, false, hold.get(),
                    Component.translatableWithFallback(hold.get(), "This realm cannot receive payment right now. Late fees and enforcement are paused."),
                    t.id, t.realm, realmName, currency.unit, tr.store().id, tr.store().generation, closed, chosenBill,
                    outstanding, pending, netPayable, credit, amount, allocated, excess, 0, 0, false, false);
        }

        List<Stack> carried = new ArrayList<>();
        for (Stack st : RealmItems.inventory(player.getInventory())) if (currency.isMoney(st)) carried.add(st);
        long carriedVal = currency.value(carried);
        boolean purseSupported = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.bronzePerMinorUnit(currency).isPresent();
        long purseVal = 0L;
        if (purseSupported) {
            var read = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readMinorBalance(player, currency);
            if (read.isOk()) purseVal = read.minorUnits();
        }
        boolean exact = amount > 0 && (currency.plan(carried, List.of(), amount).filter(p -> p.change().isEmpty()).isPresent()
                || dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planHybrid(player, currency, carried, amount).isPresent()
                || dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planChangeToPurse(player, currency, carried, amount).isPresent());
        if (closed && excess > 0) {
            return new PaymentQuote(false, false, "realm.mcakingdoms.fiscal.closed_overpay",
                    Component.translatableWithFallback("realm.mcakingdoms.fiscal.closed_overpay",
                            "This former account is closed; you can only pay what is still owed (%s %s), not prepay credit.", netPayable, currency.unit),
                    t.id, t.realm, realmName, currency.unit, tr.store().id, tr.store().generation, true, chosenBill,
                    outstanding, pending, netPayable, credit, amount, allocated, excess, carriedVal, purseVal, exact, purseSupported);
        }
        if (amount <= 0) {
            return new PaymentQuote(false, false, "realm.mcakingdoms.fiscal.nothing_due",
                    pending > 0
                            ? Component.translatableWithFallback("realm.mcakingdoms.fiscal.payment_pending",
                                    "Your payment is awaiting a save. We'll update this receipt when it clears.")
                            : Component.translatableWithFallback("realm.mcakingdoms.fiscal.nothing_due", "You owe nothing more here."),
                    t.id, t.realm, realmName, currency.unit, tr.store().id, tr.store().generation, closed, chosenBill,
                    outstanding, pending, netPayable, credit, amount, 0, 0, carriedVal, purseVal, false, purseSupported);
        }
        return new PaymentQuote(true, false, "",
                Component.translatableWithFallback("realm.mcakingdoms.fiscal.quote_ready", "Pay %s %s to %s.", amount, currency.unit, realmName),
                t.id, t.realm, realmName, currency.unit, tr.store().id, tr.store().generation, closed, chosenBill,
                outstanding, pending, netPayable, credit, amount, allocated, excess, carriedVal, purseVal, exact, purseSupported);
    }

    /** Pays {@code amount} of a taxpayer's debt from money the player carries (confirmed at their next save). */
    public static UUID payFromInventory(ServerPlayer player, Taxpayer t, long amount, UUID chosen) {
        return payFromInventory(player, t, amount, chosen, true);
    }

    public static UUID payFromInventory(ServerPlayer player, Taxpayer t, long amount, UUID chosen, boolean allowPrepayment) {
        MinecraftServer server = player.getServer();
        if (amount <= 0) throw new Stores.Refusal("realm.mcakingdoms.fiscal.positive_amount", "Enter a positive payment amount.");
        RealmState pre = RealmService.state(server);
        if (chosen != null) {
            Assessment picked = pre.assessments.get(chosen);
            if (picked == null || !t.id.equals(picked.taxpayer) || !t.realm.equals(picked.realm)
                    || picked.status == AssessmentStatus.WAIVED || picked.outstanding() <= 0) {
                throw new Stores.Refusal("realm.mcakingdoms.fiscal.invalid_bill", "That bill is not open on this account.");
            }
        }
        long netOwed = Math.max(0L, Fiscal.outstanding(pre, t) - Fiscal.pendingTaxPayment(pre, t.id));
        if (t.closedAt >= 0 && amount > netOwed) {
            throw new Stores.Refusal("realm.mcakingdoms.fiscal.closed_overpay",
                    "This account is closed; you may pay at most the remaining balance (%s %s).",
                    netOwed, RealmText.currencyUnit(pre.currencyOf(t.realm)));
        }
        if (!allowPrepayment && Fiscal.pendingTaxPayment(pre, t.id) > 0 && amount > netOwed) {
            throw new Stores.Refusal("realm.mcakingdoms.fiscal.payment_pending",
                    "A payment for this balance is already awaiting your save.");
        }
        var res = TreasuryResolver.resolveOrRepair(server, t.realm);
        if (!res.usableForPayment()) {
            Component why = TreasuryResolver.reasonComponent(res);
            throw new Stores.Refusal(res.reasonKey(), why.getString());
        }
        RealmState s = RealmService.state(server);
        var hold = FiscalHoldService.blockReason(s, t);
        if (hold.isPresent()) {
            throw new Stores.Refusal(hold.get(), "This realm cannot receive payments right now; late fees and enforcement are paused.");
        }
        Currency currency = s.currencyOf(t.realm);
        return CustodyService.depositExactOrPurse(player, res.store().id, currency, amount, "TAX:" + t.id, chosen);
    }
}
