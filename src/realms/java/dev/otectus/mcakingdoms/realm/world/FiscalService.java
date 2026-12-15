package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmConfig;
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
            deliverNotices(server, s, fx);
            return;
        }
        int budget = RealmConfig.get(RealmConfig.FISCAL_PER_PASS, 16);
        List<Taxpayer> payers = new ArrayList<>(s.taxpayers.values());
        if (!payers.isEmpty()) {
            long cursor = s.cursors.getOrDefault("fiscal.taxpayer", 0L);
            for (int i = 0; i < Math.min(budget, payers.size()); i++) {
                Taxpayer t = payers.get((int) ((cursor + i) % payers.size()));
                var realm = s.realms.get(t.realm);
                if (realm == null || realm.status != Polity.Status.ACTIVE) continue;
                var issued = Fiscal.issueFixedDues(s, t, 4);
                if (!issued.assessments().isEmpty()) fx.changed();
                if (t.kind == TaxpayerKind.BUSINESS) {
                    var cut = Fiscal.cutBusinessPeriods(s, t, 4);
                    for (Assessment a : cut) Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.bill", a.id, Long.toString(a.principal), Long.toString(a.dueAt / RealmState.DAY + 1));
                    if (!cut.isEmpty()) fx.changed();
                }
                autopay(s, t, fx);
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

    /** Autopay: draws only from the taxpayer's registered purse, only up to its per-period cap, oldest debt first. */
    static void autopay(RealmState s, Taxpayer t, Effects fx) {
        if (t.purse == null || t.autopayCap <= 0) return;
        Economy.Store purse = s.stores.get(t.purse);
        Economy.Store treasury = RealmService.treasury(s, t.realm).orElse(null);
        if (purse == null || treasury == null || purse.closed || !t.player.equals(purse.owner)) return;
        long owed = Fiscal.outstanding(s, t);
        if (owed <= 0) return;
        Ordinance o = Fiscal.inForce(s, t.realm, s.clock).orElse(null);
        if (o == null) return;
        long period = Fiscal.periodIndex(t, o, s.clock);
        String key = "autopay|" + t.id + "|" + period;
        long used = s.cursors.getOrDefault(key, 0L);
        Currency currency = s.currencyOf(t.realm);
        long amount = Math.min(owed, Math.min(t.autopayCap - used, Stores.availableMoney(purse, currency)));
        if (amount <= 0) return;
        try {
            Stores.pay(purse, treasury, amount, currency, null);
        } catch (Stores.Refusal blocked) {
            return; // no exact change: the bill waits; nothing is rounded
        }
        UUID op = RealmState.stableId(key, Long.toString(used));
        var payment = Fiscal.pay(s, t, amount, PaymentSource.AUTOPAY, op, null);
        s.record(t.realm, Economy.LedgerKind.TAX, "purse:" + t.player, "treasury", List.of(), amount, currency.id, payment.id, "tax autopay");
        s.cursors.put(key, used + amount);
        Fiscal.notice(s, t.player, t.realm, "realm.mcakingdoms.notice.autopaid", payment.id, Long.toString(amount));
        afterPayment(s, t);
        fx.changed();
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
        for (UUID id : c.assessments) {
            Assessment a = s.assessments.get(id);
            if (a == null) continue;
            long fine = Fiscal.applyFines(s, a, s.clock);
            if (fine > 0) {
                Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.fine", a.id, Long.toString(fine), Long.toString(a.outstanding()));
                c.history.add(s.clock + " fine " + fine + " on " + a.id);
                fx.changed();
            }
        }
        Fiscal.checkInstallment(s, c);
        for (Appeal ap : c.appeals) {
            if (ap.status == AppealStatus.FILED && s.clock >= ap.decideAt) {
                var realm = s.realms.get(c.realm);
                int generosity = realm == null ? 50 : realm.traits.generosity;
                long adjusted = Fiscal.decide(s, c, ap, generosity, "magistrate");
                Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.appeal_" + ap.status.name().toLowerCase(Locale.ROOT), ap.id, Long.toString(adjusted));
                fx.changed();
            }
        }
        Stage reached = Fiscal.stage(s, c, s.clock);
        if (reached == Stage.RESOLVED) {
            resolve(s, c, "settled");
            fx.changed();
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
            if (c.stage.ordinal() >= Stage.ARREST_ELIGIBLE.ordinal()) {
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
            case DELINQUENT -> Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.delinquent", c.id, Long.toString(owed));
            case COLLECTION_AUTHORIZED -> Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.collection", c.id, Long.toString(owed));
            case SEIZURE -> {
                Warrant w = warrant(s, c, WarrantKind.SEIZURE, owed);
                Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.seizure_warrant", w.id, Long.toString(owed));
                seize(s, c, w);
            }
            case ARREST_ELIGIBLE -> {
                Warrant w = warrant(s, c, WarrantKind.ARREST, owed);
                CrimeEnforcement.adopt(s, w);
                Fiscal.notice(s, c.player, c.realm, "realm.mcakingdoms.notice.arrest_warrant", w.id, Long.toString(owed));
            }
            case OUTLAW -> {
                if (!JusticeService.outlaw(s, c.player, c.realm)) {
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
        if (realm.court.ruler != null && free(s, realm.court.ruler.id)) return Optional.of(realm.court.ruler.name);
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

    static void deliverNotices(MinecraftServer server, RealmState s, Effects fx) {
        for (Notice n : s.notices.values()) {
            if (n.delivered) continue;
            ServerPlayer player = server.getPlayerList().getPlayer(n.player);
            if (player == null) continue;
            n.delivered = true;
            n.deliveredAt = s.clock;
            n.channel = "chat";
            fx.changed();
            Component text = notice(s, n).copy().append(" ")
                    .append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                            Component.translatableWithFallback("interaction.mcakingdoms.chat.open", "[Open]"),
                            "taxes.status"));
            fx.later(srv -> { var p = srv.getPlayerList().getPlayer(n.player); if (p != null) dev.otectus.mcakingdoms.network.NetworkHandler.sendAmbientNotice(p, text); });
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

    /** On login: a short digest of everything served while the player was away (the deadlines did not wait). */
    public static List<Component> digest(MinecraftServer server, ServerPlayer player) {
        RealmState s = RealmService.state(server);
        List<Component> out = new ArrayList<>();
        int unread = 0;
        for (Notice n : s.notices.values()) if (player.getUUID().equals(n.player) && !n.delivered) unread++;
        if (unread > 0) out.add(Component.translatableWithFallback("realm.mcakingdoms.notice.digest",
                "While you were away, %s realm notices were served. Their deadlines ran on the simulation clock. Open Kingdom Hub › My taxes and obligations.", unread)
                .copy().withStyle(ChatFormatting.GOLD)
                .append(" ")
                .append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                        Component.translatableWithFallback("interaction.mcakingdoms.chat.open", "[Open]"),
                        "taxes.status")));
        return out;
    }

    // ---- registration -------------------------------------------------------------------------------------------------

    /**
     * Registers the player's residence with the realm of their recorded civic residence, prospectively: the first period
     * begins now (or, for residents recorded before 0.4.0, after the published migration grace), with a migration notice.
     */
    public static Taxpayer registerResident(MinecraftServer server, ServerPlayer player, boolean migrated) {
        var residence = RealmService.residence(player).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.fiscal.no_residence", "You have no recorded residence. Register your residence first."));
        var realm = RealmService.realmOf(server, residence.id()).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.unenrolled", "This settlement is not enrolled in a realm yet."));
        return RealmService.store(server).commit(server, "register-resident", s -> {
            for (Taxpayer other : s.taxpayers.values())
                if (player.getUUID().equals(other.player) && other.kind == TaxpayerKind.RESIDENT && other.closedAt < 0 && !other.realm.equals(realm.id)) Fiscal.close(s, other);
            long liableFrom = migrated ? s.clock + RealmConfig.get(RealmConfig.MIGRATION_GRACE_DAYS, 24) * RealmState.DAY : s.clock;
            Taxpayer t = Fiscal.register(s, realm.id, residence.id(), TaxpayerKind.RESIDENT, player.getUUID(), player.getGameProfile().getName(), null, "", liableFrom);
            t.migrated |= migrated;
            if (migrated) Fiscal.notice(s, player.getUUID(), realm.id, "realm.mcakingdoms.notice.migration", t.id, Long.toString(t.liableFrom / RealmState.DAY + 1));
            else Fiscal.notice(s, player.getUUID(), realm.id, "realm.mcakingdoms.notice.registered", t.id, Long.toString(t.liableFrom / RealmState.DAY + 1));
            return t;
        });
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

    /** Players already recorded as residents when 0.4.0 first saw them get one migration registration and notice. */
    public static void migrateOnLogin(MinecraftServer server, ServerPlayer player) {
        if (!RealmConfig.enabled() || !RealmConfig.get(RealmConfig.FISCAL, true)) return;
        RealmState s = RealmService.state(server);
        if (s.wasApplied("fiscal-migration|" + player.getUUID())) return;
        var residence = RealmService.residence(player);
        if (residence.isEmpty() || RealmService.realmOf(server, residence.get().id()).isEmpty()) return;
        boolean already = s.taxpayers.values().stream().anyMatch(t -> player.getUUID().equals(t.player) && t.kind == TaxpayerKind.RESIDENT);
        if (already) { RealmService.store(server).stage(st -> st.markApplied("fiscal-migration|" + player.getUUID())); return; }
        try {
            registerResident(server, player, true);
            RealmService.store(server).stage(st -> st.markApplied("fiscal-migration|" + player.getUUID()));
        } catch (RuntimeException refused) {
            // Not enrolled yet: tried again at the next login.
        }
    }

    /** Pays {@code amount} of a taxpayer's debt from money the player carries (confirmed at their next save). */
    public static UUID payFromInventory(ServerPlayer player, Taxpayer t, long amount, UUID chosen) {
        MinecraftServer server = player.getServer();
        RealmState s = RealmService.state(server);
        Economy.Store treasury = RealmService.treasury(s, t.realm).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.fiscal.no_treasury", "This realm has no treasury yet."));
        Currency currency = s.currencyOf(t.realm);
        List<Stack> carried = new ArrayList<>();
        for (Stack st : RealmItems.inventory(player.getInventory())) if (currency.isMoney(st)) carried.add(st);
        var exactPlan = currency.plan(carried, List.of(), amount).filter(p -> p.change().isEmpty());
        if (exactPlan.isPresent()) {
            return CustodyService.deposit(player, treasury.id, exactPlan.get().paid(), "TAX:" + t.id, chosen);
        }
        var hybrid = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planHybrid(player, currency, carried, amount)
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.fiscal.exact_coins", "Carry coins (or Numismatic purse balance) totaling %s (%s carried).",
                        amount, currency.value(carried)));
        return CustodyService.depositFromCarriedAndPurse(player, treasury.id, hybrid.inventoryCoins(), hybrid.purseCoins(),
                hybrid.purseBronzeDelta(), "TAX:" + t.id, chosen);
    }
}
