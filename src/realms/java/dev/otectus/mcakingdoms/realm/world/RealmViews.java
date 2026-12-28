package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmRuntime;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Polity.*;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

import static dev.otectus.mcakingdoms.realm.world.RealmText.t;

/**
 * Read-only pages of the Living Realms records, filtered on the server for the viewer before anything is counted or
 * formatted (handoff 15.4, 17): public facts for everyone, realm records for its residents, officials and servants,
 * private reports for their audience only. Operators read the full diagnostic page through the command.
 */
public final class RealmViews {
    private RealmViews() {
    }

    static MutableComponent heading(Component text) {
        return text.copy().withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
    }

    public static Set<UUID> affiliations(MinecraftServer server, ServerPlayer viewer) {
        Set<UUID> out = new LinkedHashSet<>(RealmService.residenceRealms(viewer));
        out.addAll(RealmService.officeRealms(server, viewer.getUUID()));
        out.addAll(RealmService.serviceRealms(server, viewer.getUUID()));
        return out;
    }

    /** The realm of a settlement: who rules, its officials, how its people fare, what it needs. */
    public static List<Component> realm(MinecraftServer server, ServerPlayer viewer, Realm r) {
        RealmState s = RealmService.state(server);
        List<Component> out = new ArrayList<>();
        out.add(heading(t("realm.mcakingdoms.view.realm.title", "%s (%s)", r.name, RealmText.label(r.origin))));
        var ruler = RealmService.ruler(server, r);
        out.add(t("realm.mcakingdoms.view.realm.holder", "%s · %s", RealmText.label(Role.RULER),
                ruler.map(p -> holderName(server, p)).orElseGet(() -> t("realm.mcakingdoms.view.office.vacant", "Vacant"))));
        if (r.court.regent != null)
            out.add(t("realm.mcakingdoms.view.realm.holder", "%s · %s", RealmText.label(Role.REGENT), holderName(server, r.court.regent)));
        if (!r.court.officials.isEmpty()) {
            out.add(heading(t("realm.mcakingdoms.view.realm.offices", "Officials")));
            for (var entry : r.court.officials.entrySet())
                out.add(t("realm.mcakingdoms.view.realm.holder", "%s · %s", RealmText.label(entry.getKey()), holderName(server, entry.getValue())));
        }
        if (r.liege != null) out.add(t("realm.mcakingdoms.view.realm.liege", "Vassal of %s under a charter.", Optional.ofNullable(s.realms.get(r.liege)).map(x -> x.name).orElse("?")));
        List<UUID> vassals = Vassalage.vassals(s, r.id);
        if (!vassals.isEmpty()) out.add(t("realm.mcakingdoms.view.realm.vassals", "Vassals: %s.", vassals.stream().map(v -> Optional.ofNullable(s.realms.get(v)).map(x -> x.name).orElse("?")).toList()));
        out.add(t("realm.mcakingdoms.view.realm.standing", "Legitimacy %s of 100; war weariness %s of 100.", r.legitimacy, r.warWeariness));
        int people = 0, beds = 0;
        for (UUID settlement : r.settlements) { var l = s.life.get(settlement); if (l != null) { people += l.residents; beds += l.beds; } }
        out.add(heading(t("realm.mcakingdoms.view.realm.totals", "Realm totals")));
        Component places = r.settlements.size() == 1 ? t("realm.mcakingdoms.view.realm.one_settlement", "1 settlement")
                : t("realm.mcakingdoms.view.realm.many_settlements", "%s settlements", r.settlements.size());
        out.add(t("realm.mcakingdoms.view.realm.population", "%s · Residents: %s · Beds: %s", places, people, beds));
        boolean member = affiliations(server, viewer).contains(r.id);
        if (member) {
            Currency currency = s.currencyOf(r.id);
            var res = TreasuryResolver.inspect(s, r.id);
            if (res.usableForPayment()) {
                long money = currency.value(res.store().contents);
                long reserved = Stores.reservedMoney(res.store());
                out.add(t("realm.mcakingdoms.view.realm.treasury", "Treasury: %s %s held (%s reserved for commitments). Bills and promises are not counted.", money, RealmText.currencyUnit(currency), reserved));
            } else {
                out.add(t("realm.mcakingdoms.view.realm.treasury.unavailable", "Treasury: unavailable (%s).", TreasuryResolver.reasonComponent(res)).copy().withStyle(ChatFormatting.YELLOW));
            }
        }
        var mind = s.minds.get(r.id);
        if (mind != null && !mind.decisions.isEmpty()) {
            var d = mind.decisions.get(mind.decisions.size() - 1);
            out.add(t("realm.mcakingdoms.view.realm.last_decision", "Latest decision (%s): %s", RealmText.day(d.tick), RealmText.stored(d.reasonKey, d.args)));
        }
        return out;
    }

    private static Component holderName(MinecraftServer server, PersonRef holder) {
        if (!holder.player) for (var level : server.getAllLevels()) {
            if (level.getEntity(holder.id) instanceof net.minecraft.world.entity.npc.Villager villager) {
                Component name = villager.getCustomName();
                return name == null || name.getString().isBlank()
                        ? t("realm.mcakingdoms.view.office.unnamed", "Unnamed resident")
                        : name;
            }
        }
        return holder.name.isBlank() ? t("realm.mcakingdoms.view.office.unrecorded", "Name unrecorded") : Component.literal(holder.name);
    }

    /** A settlement's living state: needs, services, grievances, work and stock (members see stock detail). */
    public static List<Component> settlement(MinecraftServer server, ServerPlayer viewer, UUID settlement) {
        RealmState s = RealmService.state(server);
        List<Component> out = new ArrayList<>();
        var name = dev.otectus.mcakingdoms.interaction.Names.settlement(server, settlement);
        out.add(heading(t("realm.mcakingdoms.view.settlement.local", "Settlement · %s", name)));
        var life = s.life.get(settlement);
        if (life == null) { out.add(t("realm.mcakingdoms.view.settlement.unenrolled", "This settlement is not enrolled in a realm yet.")); return out; }
        out.add(t("realm.mcakingdoms.view.settlement.people", "%s residents (%s adults, %s children), %s beds.", life.residents, life.adults, life.children, life.beds));
        out.add(heading(t("realm.mcakingdoms.view.settlement.services", "Food and services")));
        double days = PopulationService.foodDays(s, settlement);
        Component food = days <= 0 ? t("realm.mcakingdoms.view.settlement.food.none", "Food reserves: empty")
                : days < 0.05 ? t("realm.mcakingdoms.view.settlement.food.low", "Food reserves: less than 0.1 days")
                : t("realm.mcakingdoms.view.settlement.food.days", "Food reserves: about %s days",
                        String.format(Locale.ROOT, "%.1f", Math.min(99, days)));
        out.add(food);
        out.add(t("realm.mcakingdoms.view.settlement.work_needs", "Hunger: %s / 100 · Thirst: %s / 100 · Work output: %s%%",
                life.hunger, life.thirst, life.productivityPercent));
        out.add(t("realm.mcakingdoms.view.settlement.wellbeing", "Services %s of 100; grievance %s of 100.", life.services, life.grievance));
        for (var g : life.grievances.values()) out.add(t("realm.mcakingdoms.view.settlement.grievance", "• Grievance: %s (%s).", RealmText.label(g.kind), g.weight));
        UUID realm = s.sovereignty.get(settlement);
        boolean member = realm != null && affiliations(server, viewer).contains(realm);
        for (var o : s.orders.values()) {
            if (!settlement.equals(o.settlement)) continue;
            Component state = o.status == Society.OrderStatus.WAITING ? t(o.waiting, o.waiting) : RealmText.label(o.status);
            Component line = t("realm.mcakingdoms.view.settlement.order", "• Work: %s — %s (%s cycles done).", net.minecraft.resources.ResourceLocation.tryParse(o.chain).getPath(), state, o.cyclesDone);
            if (o.status == Society.OrderStatus.WAITING && "realm.mcakingdoms.production.wait.no_safe_quarry".equals(o.waiting)) {
                line = line.copy().append(" ").append(dev.otectus.mcakingdoms.interaction.InteractionNetwork.openLink(
                        t("realm.mcakingdoms.view.settlement.mark_worksite_link", "[Mark a worksite]"), "realm.mark_worksite"));
            }
            out.add(line);
        }
        for (var p : s.projects.values()) {
            if (!settlement.equals(p.settlement) || p.status == Society.ProjectStatus.COMPLETE || p.status == Society.ProjectStatus.CANCELLED) continue;
            Component why = p.status == Society.ProjectStatus.BLOCKED ? t(p.reason, p.reason) : RealmText.label(p.status);
            out.add(t("realm.mcakingdoms.view.settlement.project", "• Building: %s — %s (stage %s).", net.minecraft.resources.ResourceLocation.tryParse(p.plan).getPath(), why, p.stage + 1));
        }
        if (member) {
            for (var store : RealmService.settlementStores(s, settlement)) {
                List<Stack> present = store.contents;
                out.add(t("realm.mcakingdoms.view.settlement.store", "• %s: %s present, %s reserved, %s awaiting confirmation (%s of %s slots).",
                        RealmText.label(store.kind), Stack.totalCount(present), Stack.totalCount(Stores.reserved(store)), Stack.totalCount(Stores.pendingDeposits(store)),
                        Stack.totalSlots(present), store.slots));
            }
            long inTransit = s.caravans.values().stream().filter(v -> settlement.equals(v.toSettlement) && (v.status == Society.CaravanStatus.TRAVELING || v.status == Society.CaravanStatus.WAITING))
                    .mapToLong(v -> Stack.totalCount(v.cargo)).sum();
            if (inTransit > 0) out.add(t("realm.mcakingdoms.view.settlement.in_transit", "• In transit to here: %s items.", inTransit));
        }
        return out;
    }

    /** A player's own fiscal position: registrations, bills, case stage, deadlines, autopay and how offline accrual works. */
    public static List<Component> taxes(MinecraftServer server, ServerPlayer viewer) {
        RealmState s = RealmService.state(server);
        List<Component> out = new ArrayList<>();
        out.add(heading(t("realm.mcakingdoms.view.taxes.title", "Your taxes and obligations")));
        boolean any = false;
        for (var tp : s.taxpayers.values()) {
            if (!viewer.getUUID().equals(tp.player)) continue;
            any = true;
            var realm = s.realms.get(tp.realm);
            var o = Fiscal.inForce(s, tp.realm, s.clock).orElse(null);
            Currency currency = s.currencyOf(tp.realm);
            long owed = Fiscal.outstanding(s, tp);
            String realmName = realm == null ? "?" : realm.name;
            String settName = tp.settlement == null ? "?" : dev.otectus.mcakingdoms.interaction.Names.settlement(server, tp.settlement);
            if (tp.closedAt >= 0 && tp.kind == FiscalModel.TaxpayerKind.RESIDENT && owed > 0) {
                out.add(t("realm.mcakingdoms.view.taxes.former_residence", "Former residence in %s (%s) — owed now %s %s (closed).",
                        realmName, settName, owed, RealmText.currencyUnit(currency)));
            } else {
                out.add(t("realm.mcakingdoms.view.taxes.registration", "%s in %s%s — owed now %s %s.", RealmText.label(tp.kind), realmName,
                        tp.closedAt >= 0 ? t("realm.mcakingdoms.view.taxes.closed_suffix", " (closed)") : Component.empty(), owed, RealmText.currencyUnit(currency)));
            }
            var hold = s.fiscalHolds.get(tp.id);
            if (hold != null && hold.active) {
                out.add(t("realm.mcakingdoms.view.taxes.hold", "  Payment hold active (%s): dues, late fees and enforcement are paused.",
                        t(hold.reasonKey, hold.reasonKey)).copy().withStyle(ChatFormatting.YELLOW));
            }
            if (o != null && tp.closedAt < 0) {
                long next = tp.nextPeriodAt >= 0 ? tp.nextPeriodAt : Fiscal.periodStart(tp, o, tp.nextPeriod);
                out.add(t("realm.mcakingdoms.view.taxes.terms", "  Ordinance v%s: dues %s per %s, business tax %s, grace %s periods, fine %s per missed interval (at most %s). Next bill on %s.",
                        o.version, tp.kind == FiscalModel.TaxpayerKind.RESIDENT ? o.residenceDue : o.businessLicense, RealmText.days(o.personalPeriod),
                        RealmText.percent(o.businessTaxBp), o.graceIntervals, RealmText.percent(o.fineBp), RealmText.percent(o.fineCeilingBp), RealmText.day(next)));
            }
            if (tp.purse != null) out.add(t("realm.mcakingdoms.view.taxes.autopay", "  Autopay from your strongbox: up to %s per period.", tp.autopayCap));
            long pendingTax = Fiscal.pendingTaxPayment(s, tp.id);
            if (pendingTax > 0) out.add(t("realm.mcakingdoms.view.taxes.pending_payment", "  Pending payment awaiting save: %s %s.", pendingTax, RealmText.currencyUnit(currency)));
            for (var a : s.assessments.values()) {
                if (!tp.id.equals(a.taxpayer) || a.outstanding() == 0) continue;
                out.add(t("realm.mcakingdoms.view.taxes.bill", "  • %s, period %s: %s due %s (principal %s, fines %s, paid %s)%s.", RealmText.label(a.basis), a.period + 1, a.outstanding(),
                        RealmText.day(a.dueAt), a.principal, a.fines, a.paid,
                        a.status == FiscalModel.AssessmentStatus.APPEALED ? t("realm.mcakingdoms.view.taxes.appealed", " — under appeal") : Component.empty()));
            }
            long credit = s.credits.getOrDefault(tp.id, 0L);
            if (credit > 0) out.add(t("realm.mcakingdoms.view.taxes.credit", "  Prepaid credit: %s.", credit));
        }
        for (var c : s.cases.values()) {
            if (!viewer.getUUID().equals(c.player) || c.stage == FiscalModel.Stage.RESOLVED) continue;
            out.add(t("realm.mcakingdoms.view.taxes.case", "Collection case: %s since %s. %s", RealmText.label(c.stage), RealmText.day(c.stageSince), stageHelp(c.stage)));
            if (c.installment != null) out.add(t("realm.mcakingdoms.view.taxes.installments", "  Installments: %s of %s paid, %s each, next by %s%s.",
                    c.installment.paidPeriods, c.installment.periods, c.installment.perPeriod, RealmText.day(c.installment.nextDueAt),
                    c.installment.defaulted ? t("realm.mcakingdoms.view.taxes.defaulted", " (defaulted)") : Component.empty()));
        }
        for (var o : s.outlaws.values()) if (viewer.getUUID().equals(o.player) && o.status == Justice.OutlawStatus.ACTIVE)
            out.add(t("realm.mcakingdoms.view.taxes.outlaw", "You are an outlaw in %s (scoped to that realm). Paying or settling your case clears it.", Optional.ofNullable(s.realms.get(o.realm)).map(r -> r.name).orElse("?")).copy().withStyle(ChatFormatting.RED));
        if (!any) out.add(t("realm.mcakingdoms.view.taxes.none", "You are not registered as a taxpayer anywhere. Registering a residence or a market stall in a realm makes you one."));
        out.add(t("realm.mcakingdoms.view.taxes.offline", "Dues, notices and deadlines run on the simulation clock while the server runs, whether you are online or not; nothing accrues while the server is stopped."));
        int unread = 0;
        for (var n : s.notices.values()) if (viewer.getUUID().equals(n.player)) { unread++; }
        if (unread > 0) {
            out.add(heading(t("realm.mcakingdoms.view.taxes.notices", "Notices")));
            s.notices.values().stream().filter(n -> viewer.getUUID().equals(n.player)).sorted(Comparator.comparingLong((FiscalModel.Notice n) -> n.tick).reversed()).limit(8)
                    .forEach(n -> out.add(RealmText.day(n.tick).copy().append(": ").append(FiscalService.notice(s, n))));
        }
        return out;
    }

    public static Component stageHelp(FiscalModel.Stage stage) {
        return switch (stage) {
            case ISSUED, DUE -> t("realm.mcakingdoms.stage.help.due", "Pay before the due date, or appeal.");
            case GRACE -> t("realm.mcakingdoms.stage.help.grace", "Past due: pay, ask for installments or appeal before grace ends.");
            case DELINQUENT -> t("realm.mcakingdoms.stage.help.delinquent", "Fines now apply once per missed interval. Paying stops them.");
            case COLLECTION_AUTHORIZED -> t("realm.mcakingdoms.stage.help.collection", "Collection is authorized. Registered assets may be seized next interval.");
            case SEIZURE -> t("realm.mcakingdoms.stage.help.seizure", "A seizure warrant names your registered stores. Pay to have it revoked.");
            case ARREST_ELIGIBLE -> t("realm.mcakingdoms.stage.help.arrest", "An arrest warrant stands in that realm. Pay, appeal, or surrender in person.");
            case OUTLAW -> t("realm.mcakingdoms.stage.help.outlaw", "Outlawed in that realm. Paying, surrendering or a successful appeal clears it.");
            case RESOLVED -> t("realm.mcakingdoms.stage.help.resolved", "Resolved.");
        };
    }

    /** The public budget: what was collected and spent, by use. */
    public static List<Component> budget(MinecraftServer server, Realm r) {
        RealmState s = RealmService.state(server);
        List<Component> out = new ArrayList<>();
        out.add(heading(t("realm.mcakingdoms.view.budget.title", "Public budget of %s", r.name)));
        var o = Fiscal.inForce(s, r.id, s.clock).orElse(null);
        if (o != null) {
            out.add(t("realm.mcakingdoms.view.budget.ordinance", "Ordinance v%s (%s), effective %s: production levy %s, trade tax %s, business tax %s, residence dues %s.",
                    o.version, RealmText.budgetPreset(o.preset), RealmText.day(o.effectiveFrom), RealmText.percent(o.productionLevyBp), RealmText.percent(o.tradeTaxBp), RealmText.percent(o.businessTaxBp), o.residenceDue));
            o.serviceShares.forEach((use, share) -> out.add(t("realm.mcakingdoms.view.budget.share", "• %s: %s of collected money.", RealmText.budgetUse(use), RealmText.percent(share))));
        }
        long collected = Fiscal.collectedReceipts(s, r.id, Math.max(0, s.clock - 24 * RealmState.DAY), s.clock + 1);
        out.add(t("realm.mcakingdoms.view.budget.collected", "Collected in the last 24 days: %s (money only; goods are shown in the ledger).", collected));
        Map<Economy.LedgerKind, Long> spent = new EnumMap<>(Economy.LedgerKind.class);
        for (var e : s.ledger) if (r.id.equals(e.realm) && e.tick >= s.clock - 24 * RealmState.DAY && e.money > 0) spent.merge(e.kind, e.money, Long::sum);
        spent.forEach((k, v) -> out.add(t("realm.mcakingdoms.view.budget.line", "• %s: %s.", RealmText.label(k), v)));
        return out;
    }

    /** News the viewer may read, newest first, after visibility filtering. */
    public static List<Component> news(MinecraftServer server, ServerPlayer viewer, int limit) {
        RealmState s = RealmService.state(server);
        Set<UUID> mine = affiliations(server, viewer);
        List<Component> out = new ArrayList<>();
        for (int i = s.news.size() - 1; i >= 0 && out.size() < limit; i--) {
            var n = s.news.get(i);
            boolean visible = switch (n.visibility) {
                case PUBLIC -> true;
                case REALM -> n.realm != null && mine.contains(n.realm);
                case PRIVATE -> n.audience.contains(viewer.getUUID());
            };
            if (visible) out.add(RealmText.day(n.tick).copy().append(": ").append(RealmText.stored(n.key, n.args)));
        }
        if (out.isEmpty()) out.add(t("realm.mcakingdoms.view.news.none", "No news you can read yet."));
        return out;
    }

    /** Operator diagnostics: store health, clock, queues, paused subsystems, provider choices. */
    public static List<Component> status(MinecraftServer server) {
        RealmStore store = RealmStore.get(server);
        RealmState s = store.read();
        List<Component> out = new ArrayList<>();
        out.add(heading(t("realm.mcakingdoms.view.status.title", "Living Realms")));
        Component storeState = store.writable()
                ? t("realm.mcakingdoms.view.status.writable", "writable")
                : t("realm.mcakingdoms.view.status.readonly", "READ-ONLY: %s", store.diagnostic());
        out.add(t("realm.mcakingdoms.view.status.store", "Store: %s; revision %s; clock %s (day %s); epoch %s",
                storeState, s.revision, s.clock, s.day() + 1, s.epoch));
        out.add(t("realm.mcakingdoms.view.status.counts", "Realms %s, enrolled settlements %s, people %s, stores %s",
                s.realms.size(), s.enrollment.size(), s.people.size(), s.stores.size()));
        long waitingOrders = s.orders.values().stream().filter(o -> o.status == Society.OrderStatus.WAITING).count();
        out.add(t("realm.mcakingdoms.view.status.work", "Work orders %s (%s waiting), projects %s, caravans %s, contracts %s, jobs %s",
                s.orders.size(), waitingOrders, s.projects.size(), s.caravans.size(), s.contracts.size(), s.jobs.size()));
        long pending = s.stores.values().stream().mapToLong(x -> x.unconfirmed.size()).sum();
        out.add(t("realm.mcakingdoms.view.status.transfers", "Unconfirmed player transfers %s, world edits owed %s, travellers %s",
                pending, s.worldEdits.size(), s.travel.size()));
        long waiting = s.events.values().stream().filter(e -> e.status == Conflict.EventStatus.WAITING).count();
        long admitted = s.events.values().stream().filter(e -> e.status == Conflict.EventStatus.ADMITTED).count();
        out.add(t("realm.mcakingdoms.view.status.events", "Major events: %s waiting for an affiliated player, %s admitted and running", waiting, admitted));
        out.add(t("realm.mcakingdoms.view.status.fiscal", "Taxpayers %s, open cases %s, warrants %s, custody %s, charters %s, missions %s",
                s.taxpayers.size(), s.cases.values().stream().filter(c -> c.stage != FiscalModel.Stage.RESOLVED).count(),
                s.warrants.size(), s.custody.size(), s.charters.size(), s.missions.size()));
        out.add(t("realm.mcakingdoms.view.status.currency", "Currency: %s; scheduler pass %s µs (worst %s µs)",
                RealmText.currencyReason(CurrencyResolver.resolve().reason()), RealmRuntime.lastPassMicros(), RealmRuntime.worstPassMicros()));
        // 0.4.1: store files are written in the background; a pass's world effects wait for its write.
        Component oldest = store.waitingEffects() > 0
                ? t("realm.mcakingdoms.view.status.writes_oldest", " (oldest %s ms)", store.oldestWaitMillis())
                : Component.empty();
        out.add(t("realm.mcakingdoms.view.status.writes", "Store writes queued %s; scheduler effects waiting for their write %s%s",
                dev.otectus.mcakingdoms.persistence.StoreWriter.pending(), store.waitingEffects(), oldest));
        out.addAll(dev.otectus.mcakingdoms.compat.companions.CompanionContracts.health(server));
        var report = TreasuryResolver.diagnoseAll(s);
        out.add(t("realm.mcakingdoms.view.status.treasuries", "Treasuries (dry-run): %s valid, %s repairable, %s awaiting host, %s quarantined, %s inactive; %s held cases, %s pending seeds",
                report.validRealms(), report.repairableRealms(), report.pendingNoHostRealms(),
                report.quarantinedRealms(), report.inactiveRealms(), report.heldCases(), report.pendingSeeds()));
        for (var attn : report.attention()) {
            Component storesPart = attn.candidates().isEmpty() ? Component.empty()
                    : t("realm.mcakingdoms.view.status.treasury_stores", " stores=%s", String.valueOf(attn.candidates()));
            String detailsPart = attn.details().isEmpty() ? "" : " — " + String.join("; ", attn.details());
            out.add(t("realm.mcakingdoms.view.status.treasury_attention", "  • Realm %s [%s] %s%s%s",
                    attn.realmId().toString(), attn.status().name(), attn.reasonKey(), storesPart, detailsPart)
                    .withStyle(attn.status() == TreasuryResolver.Status.QUARANTINED ? ChatFormatting.YELLOW : ChatFormatting.GRAY));
        }
        RealmRuntime.failures().forEach((k, v) -> out.add(t("realm.mcakingdoms.view.status.paused", "Paused subsystem %s: %s", k, v).withStyle(ChatFormatting.RED)));
        return out;
    }
}
