package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Diplomacy.*;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Vassal charters in the world (handoff 12). Tribute is computed each period from the vassal's collected receipts and
 * travels to the overlord as real money in a caravan; the overlord spends only what arrives. Late tribute opens notices
 * and negotiation, never instant annexation; material inability is recorded apart from refusal; a failed protection duty
 * is evidence for the vassal. Release, renegotiation and independence all work; a forced change of sovereignty goes
 * through the major-event gate.
 */
public final class DiplomacyService {
    private DiplomacyService() {
    }

    public static Charter propose(RealmState s, UUID overlord, UUID vassal, Clauses clauses, Origin origin, UUID event, String proposedBy, UUID proposer) {
        int depth = RealmConfig.get(RealmConfig.VASSAL_DEPTH, 3);
        Vassalage.invalidLink(s, overlord, vassal, depth).ifPresent(why -> { throw new Stores.Refusal(why, "This charter is not possible: %s", why); });
        Vassalage.validate(clauses);
        for (Charter c : s.charters.values())
            if (c.vassal.equals(vassal) && c.overlord.equals(overlord) && c.state == CharterState.PROPOSED)
                throw new Stores.Refusal("realm.mcakingdoms.vassal.pending", "A charter between these realms is already awaiting signatures.");
        Charter c = new Charter();
        c.id = UUID.randomUUID();
        c.overlord = overlord;
        c.vassal = vassal;
        c.origin = origin;
        c.event = event;
        c.clauses = new com.google.gson.Gson().fromJson(new com.google.gson.Gson().toJson(clauses), Clauses.class);
        c.proposedBy = proposedBy == null ? "" : proposedBy;
        c.proposer = proposer;
        c.proposedAt = s.clock;
        c.termsHash = Vassalage.termsHash(clauses, overlord, vassal);
        c.history.add(s.clock + " proposed by " + c.proposedBy);
        s.charters.put(c.id, c);
        s.news(vassal, "realm.mcakingdoms.news.charter_proposed", Conflict.Visibility.PUBLIC, "charter|" + c.id, name(s, overlord), name(s, vassal));
        return c;
    }

    static String name(RealmState s, UUID realm) {
        var r = s.realms.get(realm);
        return r == null ? "?" : r.name;
    }

    /**
     * Records one realm's signature on the frozen terms; when both have signed the charter takes effect. An imposed
     * charter takes effect from its admitted event's committed outcome, which already authorized it.
     */
    public static void sign(RealmState s, Charter c, UUID realm, String signer, String termsHash) {
        if (c.state != CharterState.PROPOSED) throw new Stores.Refusal("realm.mcakingdoms.vassal.not_open", "This charter is not awaiting signatures.");
        if (!c.termsHash.equals(termsHash)) throw new Stores.Refusal("realm.mcakingdoms.vassal.terms_changed", "The terms changed since you read them; read them again.");
        if (!realm.equals(c.overlord) && !realm.equals(c.vassal)) throw new Stores.Refusal("realm.mcakingdoms.vassal.not_party", "Your realm is not a party to this charter.");
        c.signatures.put(realm, signer);
        c.history.add(s.clock + " signed by " + signer);
        if (c.signatures.containsKey(c.overlord) && (c.signatures.containsKey(c.vassal) || c.origin == Origin.IMPOSED)) {
            Vassalage.invalidLink(s, c.overlord, c.vassal, RealmConfig.get(RealmConfig.VASSAL_DEPTH, 3)).ifPresent(why -> { throw new Stores.Refusal(why, "This charter is not possible: %s", why); });
            Vassalage.activate(s, c);
            s.news(c.vassal, "realm.mcakingdoms.news.charter_active", Conflict.Visibility.PUBLIC, "charter-active|" + c.id, name(s, c.vassal), name(s, c.overlord));
        }
    }

    public static void decline(RealmState s, Charter c, UUID realm, String who) {
        if (c.state != CharterState.PROPOSED) return;
        c.state = CharterState.DECLINED;
        c.history.add(s.clock + " declined by " + who);
    }

    /**
     * How an NPC ruler weighs a proposed charter as the vassal: protection is worth more to a threatened, poorer realm;
     * tribute costs more when food is short. Deterministic from the ruler's traits and the realm's records.
     */
    public static boolean vassalAccepts(RealmState s, Charter c, int threat) {
        var v = s.realms.get(c.vassal);
        if (v == null) return false;
        var t = v.traits;
        long burden = c.clauses.tributeShareBp / 100 + c.clauses.tributeFixed;
        int value = threat * 2 + (100 - t.ambition) / 2 + t.caution / 3 + (c.clauses.localTaxation && c.clauses.localOffices ? 15 : -20);
        int cost = (int) burden + (c.clauses.garrison ? 10 : 0) + (c.clauses.storeUse ? 10 : 0) + t.ambition / 3;
        return value > cost + 40;
    }

    /** Whether an NPC overlord accepts a realm's request to become its vassal (it gains tribute, owes protection). */
    public static boolean overlordAccepts(RealmState s, Charter c) {
        var o = s.realms.get(c.overlord);
        if (o == null) return false;
        long tribute = c.clauses.tributeShareBp / 100 + c.clauses.tributeFixed;
        return o.traits.ambition / 2 + (int) tribute + o.traits.generosity / 4 > 40;
    }

    // ---- periods ------------------------------------------------------------------------------------------------------

    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        for (Charter c : new ArrayList<>(s.charters.values())) {
            if (c.state == CharterState.PROPOSED && s.clock - c.proposedAt > 7 * RealmState.DAY) { c.state = CharterState.EXPIRED; c.history.add(s.clock + " lapsed unsigned"); fx.changed(); continue; }
            if (c.state != CharterState.ACTIVE && c.state != CharterState.DISPUTED) continue;
            var vassal = s.realms.get(c.vassal);
            var overlord = s.realms.get(c.overlord);
            if (vassal == null || overlord == null || vassal.status != Polity.Status.ACTIVE || overlord.status != Polity.Status.ACTIVE) {
                Vassalage.end(s, c, CharterState.EXPIRED, "a party no longer exists; obligations are suspended, never cloned");
                fx.changed();
                continue;
            }
            if (s.clock >= c.expiresAt) {
                Vassalage.end(s, c, CharterState.EXPIRED, "term ended");
                s.news(c.vassal, "realm.mcakingdoms.news.charter_expired", Conflict.Visibility.PUBLIC, "charter-exp|" + c.id, name(s, c.vassal), name(s, c.overlord));
                fx.changed();
                continue;
            }
            if (s.clock >= c.nextPeriodAt) {
                period(server, s, c);
                c.period++;
                c.nextPeriodAt += c.clauses.periodTicks;
                fx.changed();
            }
            protectionDuties(s, c, fx);
            if (c.breaches >= c.clauses.breachesBeforeDispute && c.state == CharterState.ACTIVE) {
                c.state = CharterState.DISPUTED;
                c.history.add(s.clock + " disputed after " + c.breaches + " breaches");
                s.news(c.vassal, "realm.mcakingdoms.news.charter_disputed", Conflict.Visibility.PUBLIC, "charter-disp|" + c.id + "|" + c.breaches, name(s, c.vassal), name(s, c.overlord));
                fx.changed();
            }
        }
        // Late obligations: one notice step, then breach evidence (never annexation).
        for (Obligation o : s.obligations.values()) {
            if ((o.status == ObligationStatus.ASSESSED || o.status == ObligationStatus.RESERVED) && s.clock > o.dueAt) {
                o.status = ObligationStatus.LATE;
                Charter c = s.charters.get(o.charter);
                if (c != null) Vassalage.breach(s, c, o.debtor, "late_" + o.kind.name().toLowerCase(Locale.ROOT), "period " + o.period + " owed " + o.amountDue, o.id);
                fx.changed();
            }
        }
    }

    /** One tribute period: assess from collected receipts, protect subsistence, then reserve and ship real money. */
    static void period(MinecraftServer server, RealmState s, Charter c) {
        long from = c.nextPeriodAt - c.clauses.periodTicks, to = c.nextPeriodAt;
        long base = Fiscal.collectedReceipts(s, c.vassal, from, to);
        long due = Vassalage.tribute(c.clauses, base);
        Obligation o = new Obligation();
        o.id = RealmState.stableId("obligation", c.id.toString(), Long.toString(c.period), "tribute");
        if (s.obligations.containsKey(o.id)) return;
        o.charter = c.id;
        o.kind = ObligationKind.TRIBUTE;
        o.debtor = c.vassal;
        o.creditor = c.overlord;
        o.period = c.period;
        o.base = base;
        o.amountDue = due;
        o.goodsDue = Stack.copyAll(c.clauses.supplies);
        o.dueAt = s.clock + 2 * RealmState.DAY;
        s.obligations.put(o.id, o);
        var vassal = s.realms.get(c.vassal);
        if (due == 0 && o.goodsDue.isEmpty()) { o.status = ObligationStatus.FULFILLED; o.settledAt = s.clock; o.note = "nothing collected, nothing owed"; return; }
        double food = vassal.capital == null ? 99 : PopulationService.foodDays(s, vassal.capital);
        if (food < c.clauses.subsistenceDays) {
            o.status = ObligationStatus.WAIVED;
            o.note = "subsistence guarantee: food for " + String.format(Locale.ROOT, "%.1f", food) + " days";
            s.news(c.vassal, "realm.mcakingdoms.news.tribute_subsistence", Conflict.Visibility.PUBLIC, "trib-sub|" + o.id, name(s, c.vassal));
            return;
        }
        Economy.Store treasury = RealmService.treasury(s, c.vassal).orElse(null);
        Currency currency = s.currencyOf(c.vassal);
        // An NPC ruler who keeps few promises and faces a severe grievance may refuse; this is recorded as refusal, not inability.
        boolean npc = vassal.court.ruler != null && !vassal.court.ruler.player || vassal.origin == Polity.Origin.LEGACY_KINGDOM;
        var life = vassal.capital == null ? null : s.life.get(vassal.capital);
        if (npc && vassal.traits.promiseKeeping < 35 && life != null && life.grievance > 60) {
            o.status = ObligationStatus.REFUSED;
            o.note = "the ruler withheld tribute";
            Vassalage.breach(s, c, c.vassal, "refused_tribute", o.note, o.id);
            return;
        }
        if (treasury == null || Stores.availableMoney(treasury, currency) < due) {
            o.status = ObligationStatus.INABILITY;
            o.note = "treasury holds " + (treasury == null ? 0 : Stores.availableMoney(treasury, currency)) + " of " + due;
            s.news(c.vassal, "realm.mcakingdoms.news.tribute_inability", Conflict.Visibility.REALM, "trib-in|" + o.id, name(s, c.vassal), due);
            return;
        }
        List<Stack> coins = currency.plan(Stores.available(treasury).stream().filter(currency::isMoney).toList(), List.of(), due)
                .filter(p -> p.change().isEmpty()).map(Currency.Plan::paid).orElse(null);
        if (coins == null) { o.status = ObligationStatus.INABILITY; o.note = "no exact coins"; return; }
        List<Stack> cargo = new ArrayList<>(coins);
        if (!o.goodsDue.isEmpty()) {
            var source = TradeService.sourceStore(s, vassal.capital, o.goodsDue);
            if (source.isPresent()) { Stores.take(source.get(), o.goodsDue); Stack.merge(cargo, o.goodsDue); }
            else o.note = "supplies short";
        }
        Stores.take(treasury, coins);
        var overlord = s.realms.get(c.overlord);
        UUID toStore = RealmService.treasury(s, c.overlord).map(x -> x.id).orElse(null);
        var caravan = TradeService.caravan(server, s, "TRIBUTE", o.id, c.vassal, c.overlord, vassal.capital, overlord.capital, toStore, cargo);
        o.caravan = caravan.id;
        o.status = ObligationStatus.SHIPPED;
        o.amountDelivered = 0;
        s.record(c.vassal, Economy.LedgerKind.TRIBUTE, "treasury", "caravan:" + caravan.id, cargo, due, currency.id, o.id, "tribute shipped (base " + base + ")");
    }

    /** A tribute or supply caravan arrived: the overlord receives exactly what survived the journey. */
    static void deliveryArrived(RealmState s, Society.Caravan v, List<Stack> delivered) {
        Obligation o = s.obligations.get(v.ref);
        if (o == null) return;
        Currency currency = s.currencyOf(o.debtor);
        long money = currency.value(delivered);
        o.amountDelivered += money;
        Stack.merge(o.goodsDelivered, delivered.stream().filter(st -> !currency.isMoney(st)).toList());
        o.status = o.amountDelivered >= o.amountDue ? ObligationStatus.RECEIVED : ObligationStatus.LATE;
        o.settledAt = s.clock;
        s.record(o.creditor, Economy.LedgerKind.TRIBUTE, "realm:" + o.debtor, "treasury", delivered, money, currency.id, o.id, "tribute received (not part of collected receipts)");
        if (o.status == ObligationStatus.LATE) o.note = "partial delivery: " + money + " of " + o.amountDue;
    }

    /**
     * Protection: when the vassal is attacked (an admitted event against it), the overlord owes a response within the
     * clause's days: an army sent toward the vassal or relief delivered. Failure is a recorded breach by the overlord and a
     * grievance in the vassal that supports renegotiation or independence.
     */
    static void protectionDuties(RealmState s, Charter c, Effects fx) {
        for (var e : s.events.values()) {
            if (e.status != Conflict.EventStatus.ADMITTED && e.status != Conflict.EventStatus.RESOLVED) continue;
            if (!e.parties.contains(c.vassal) || c.vassal.equals(e.sponsor) || e.admittedAt < c.effectiveAt) continue;
            if (e.kind != Conflict.EventClass.SIEGE && e.kind != Conflict.EventClass.BATTLE && e.kind != Conflict.EventClass.RAID) continue;
            UUID id = RealmState.stableId("obligation", c.id.toString(), e.id.toString(), "protection");
            if (s.obligations.containsKey(id)) continue;
            Obligation o = new Obligation();
            o.id = id;
            o.charter = c.id;
            o.kind = ObligationKind.PROTECTION;
            o.debtor = c.overlord;
            o.creditor = c.vassal;
            o.event = e.id;
            o.dueAt = e.admittedAt + (long) c.clauses.protectionResponseDays * RealmState.DAY;
            o.status = ObligationStatus.ASSESSED;
            s.obligations.put(o.id, o);
            s.news(c.overlord, "realm.mcakingdoms.news.protection_called", Conflict.Visibility.PUBLIC, "prot|" + o.id, name(s, c.vassal), name(s, c.overlord));
            fx.changed();
        }
        for (Obligation o : s.obligations.values()) {
            if (!c.id.equals(o.charter) || o.kind != ObligationKind.PROTECTION || o.status != ObligationStatus.ASSESSED) continue;
            boolean answered = s.armies.values().stream().anyMatch(a -> c.overlord.equals(a.realm) && a.target != null && s.realms.get(c.vassal).settlements.contains(a.target)
                    && a.createdAt >= (o.dueAt - (long) c.clauses.protectionResponseDays * RealmState.DAY))
                    || s.caravans.values().stream().anyMatch(v -> ("RELIEF".equals(v.purpose) || "AID".equals(v.purpose)) && c.overlord.equals(v.fromRealm) && c.vassal.equals(v.toRealm)
                    && v.departAt >= (o.dueAt - (long) c.clauses.protectionResponseDays * RealmState.DAY));
            if (answered) { o.status = ObligationStatus.FULFILLED; o.settledAt = s.clock; fx.changed(); }
            else if (s.clock > o.dueAt) {
                o.status = ObligationStatus.FAILED;
                Vassalage.breach(s, c, c.overlord, "failed_protection", "no aid within " + c.clauses.protectionResponseDays + " days", o.event);
                var vassal = s.realms.get(c.vassal);
                if (vassal != null && vassal.capital != null) {
                    var life = s.life.get(vassal.capital);
                    if (life != null) PopulationService.grievance(s, life, Society.GrievanceKind.FAILED_PROTECTION, 30, name(s, c.overlord));
                }
                s.news(c.vassal, "realm.mcakingdoms.news.protection_failed", Conflict.Visibility.PUBLIC, "protfail|" + o.id, name(s, c.overlord), name(s, c.vassal));
                fx.changed();
            }
        }
    }

    /** The overlord releases its vassal (always lawful). */
    public static void release(RealmState s, Charter c, String by) {
        if (c.state != CharterState.ACTIVE && c.state != CharterState.DISPUTED && c.state != CharterState.SUSPENDED) throw new Stores.Refusal("realm.mcakingdoms.vassal.not_active", "This charter is not in effect.");
        Vassalage.end(s, c, CharterState.RELEASED, "released by " + by);
        s.news(c.vassal, "realm.mcakingdoms.news.vassal_released", Conflict.Visibility.PUBLIC, "rel|" + c.id, name(s, c.vassal), name(s, c.overlord));
    }

    /**
     * The vassal claims independence. With recorded breaches by the overlord (failed protection, or an unanswered
     * dispute) the charter ends peacefully as broken; without that evidence the claim needs a war of independence, which
     * the caller prepares as a sovereign-transition event for the gate.
     */
    public static boolean claimIndependence(RealmState s, Charter c, String by) {
        if (c.state != CharterState.ACTIVE && c.state != CharterState.DISPUTED) throw new Stores.Refusal("realm.mcakingdoms.vassal.not_active", "This charter is not in effect.");
        boolean evidence = s.breaches.stream().anyMatch(b -> b.charter.equals(c.id) && b.party.equals(c.overlord));
        if (!evidence) return false;
        Vassalage.end(s, c, CharterState.BROKEN, "independence on the overlord's breach, claimed by " + by);
        s.news(c.vassal, "realm.mcakingdoms.news.independence", Conflict.Visibility.PUBLIC, "indep|" + c.id, name(s, c.vassal), name(s, c.overlord));
        return true;
    }

    public static Optional<Charter> charterOf(RealmState s, UUID vassal) {
        for (Charter c : s.charters.values())
            if (c.vassal.equals(vassal) && (c.state == CharterState.ACTIVE || c.state == CharterState.DISPUTED || c.state == CharterState.SUSPENDED)) return Optional.of(c);
        return Optional.empty();
    }
}
