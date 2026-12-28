package dev.otectus.mcakingdoms.realm.model;

import dev.otectus.mcakingdoms.realm.model.Diplomacy.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Vassal charter rules (handoff 12.2-12.4), pure on the model: the acyclic liege graph with one direct liege and a
 * bounded depth, clause bounds, tribute computation from collected receipts only, and the obligation lifecycle.
 */
public final class Vassalage {
    private Vassalage() {
    }

    /** The reason a proposed overlord/vassal pair is invalid, or empty when it may be chartered. */
    public static Optional<String> invalidLink(RealmState s, UUID overlord, UUID vassal, int maxDepth) {
        if (overlord == null || vassal == null) return Optional.of("realm.mcakingdoms.vassal.unknown_realm");
        if (overlord.equals(vassal)) return Optional.of("realm.mcakingdoms.vassal.self");
        var o = s.realms.get(overlord);
        var v = s.realms.get(vassal);
        if (o == null || v == null || o.status != Polity.Status.ACTIVE || v.status != Polity.Status.ACTIVE) return Optional.of("realm.mcakingdoms.vassal.unknown_realm");
        if (v.liege != null) return Optional.of("realm.mcakingdoms.vassal.has_liege");
        for (Charter c : s.charters.values())
            if (c.vassal.equals(vassal) && (c.state == CharterState.ACTIVE || c.state == CharterState.SUSPENDED || c.state == CharterState.DISPUTED))
                return Optional.of("realm.mcakingdoms.vassal.has_liege");
        // The overlord must not already be (transitively) subordinate to the vassal.
        UUID cursor = o.liege;
        int guard = 0;
        while (cursor != null && guard++ < 32) {
            if (cursor.equals(vassal)) return Optional.of("realm.mcakingdoms.vassal.cycle");
            var next = s.realms.get(cursor);
            cursor = next == null ? null : next.liege;
        }
        // Depth: overlord's depth + 1 + the depth below the vassal must stay within the bound.
        if (depthAbove(s, overlord) + 1 + depthBelow(s, vassal) > maxDepth) return Optional.of("realm.mcakingdoms.vassal.too_deep");
        return Optional.empty();
    }

    /** How many lieges stand above {@code realm}. */
    public static int depthAbove(RealmState s, UUID realm) {
        int depth = 0;
        var r = s.realms.get(realm);
        while (r != null && r.liege != null && depth < 32) {
            depth++;
            r = s.realms.get(r.liege);
        }
        return depth;
    }

    /** The longest chain of vassals below {@code realm}. */
    public static int depthBelow(RealmState s, UUID realm) {
        int best = 0;
        for (var r : s.realms.values()) if (realm.equals(r.liege)) best = Math.max(best, 1 + depthBelow(s, r.id));
        return best;
    }

    public static List<UUID> vassals(RealmState s, UUID overlord) {
        List<UUID> out = new ArrayList<>();
        for (var r : s.realms.values()) if (overlord.equals(r.liege)) out.add(r.id);
        return out;
    }

    public static void validate(Clauses c) {
        check(c.tributeFixed >= 0 && c.tributeFixed <= 100_000, "realm.mcakingdoms.vassal.clause.fixed");
        check(c.tributeShareBp >= 0 && c.tributeShareBp <= 5_000, "realm.mcakingdoms.vassal.clause.share");
        check(c.maxExtractionBp >= c.tributeShareBp && c.maxExtractionBp <= 6_000, "realm.mcakingdoms.vassal.clause.extraction");
        check(c.subsistenceDays >= 0 && c.subsistenceDays <= 14, "realm.mcakingdoms.vassal.clause.subsistence");
        check(c.aidSoldiers >= 0 && c.aidSoldiers <= 32, "realm.mcakingdoms.vassal.clause.aid");
        check(c.protectionResponseDays >= 1 && c.protectionResponseDays <= 14, "realm.mcakingdoms.vassal.clause.protection");
        check(c.termDays >= 8 && c.termDays <= 720, "realm.mcakingdoms.vassal.clause.term");
        check(c.reviewDays >= 4 && c.reviewDays <= c.termDays, "realm.mcakingdoms.vassal.clause.review");
        check(c.periodTicks >= RealmState.DAY && c.periodTicks <= 60L * RealmState.DAY, "realm.mcakingdoms.vassal.clause.period");
        check(c.supplies.size() <= 8, "realm.mcakingdoms.vassal.clause.supplies");
        for (Stack s : c.supplies) check(s.count > 0 && s.count <= 4096, "realm.mcakingdoms.vassal.clause.supplies");
    }

    public static String termsHash(Clauses c, UUID overlord, UUID vassal) {
        String text = overlord + "|" + vassal + "|" + c.tributeFixed + "|" + c.tributeShareBp + "|" + c.maxExtractionBp + "|" + c.subsistenceDays
                + "|" + c.aidSoldiers + "|" + c.protectionResponseDays + "|" + c.localTaxation + c.localOffices + c.localLaw + c.localSuccession
                + "|" + c.transit + c.garrison + c.storeUse + "|" + c.noSeparateAlliances + c.consultBeforeWar + "|" + c.termDays + "|" + c.reviewDays
                + "|" + c.periodTicks + "|" + c.supplies;
        return Integer.toHexString(text.hashCode()) + Long.toHexString(RealmState.stableId(text).getMostSignificantBits());
    }

    /**
     * Tribute owed for one period: the fixed amount plus the share of collected receipts, bounded by the maximum
     * extraction of those receipts (the fixed part is never raised by it). Receipts are the vassal's own collected taxes;
     * tribute it received from its own vassals is excluded by construction (only TAX/FINE ledger entries count).
     */
    public static long tribute(Clauses c, long collected) {
        long share = Math.multiplyExact(collected, c.tributeShareBp) / FiscalModel.BP;
        long cap = Math.multiplyExact(collected, c.maxExtractionBp) / FiscalModel.BP;
        return Math.addExact(c.tributeFixed, Math.min(share, Math.max(0, cap)));
    }

    /** Activates a signed charter: links the liege, sets its term and first period. */
    public static void activate(RealmState s, Charter c) {
        c.state = CharterState.ACTIVE;
        c.effectiveAt = s.clock;
        c.expiresAt = s.clock + (long) c.clauses.termDays * RealmState.DAY;
        c.nextReviewAt = s.clock + (long) c.clauses.reviewDays * RealmState.DAY;
        c.nextPeriodAt = s.clock + c.clauses.periodTicks;
        var v = s.realms.get(c.vassal);
        v.liege = c.overlord;
        v.liegeCharter = c.id;
        c.history.add(s.clock + " active");
    }

    /** Ends a charter (release, independence, expiry, dissolution); the vassal keeps everything that was its own. */
    public static void end(RealmState s, Charter c, CharterState state, String reason) {
        c.state = state;
        c.endReason = reason == null ? "" : reason;
        var v = s.realms.get(c.vassal);
        if (v != null && c.id.equals(v.liegeCharter)) {
            v.liege = null;
            v.liegeCharter = null;
        }
        for (Obligation o : s.obligations.values())
            if (c.id.equals(o.charter) && (o.status == ObligationStatus.ASSESSED || o.status == ObligationStatus.LATE))
                o.status = ObligationStatus.WAIVED;
        c.history.add(s.clock + " " + state + " " + c.endReason);
    }

    public static Breach breach(RealmState s, Charter c, UUID party, String kind, String evidence, UUID ref) {
        Breach b = new Breach();
        b.id = UUID.randomUUID();
        b.charter = c.id;
        b.party = party;
        b.kind = kind;
        b.evidence = evidence;
        b.at = s.clock;
        b.ref = ref;
        s.breaches.add(b);
        while (s.breaches.size() > RealmState.BREACHES) s.breaches.remove(0);
        c.breaches++;
        c.lastBreachAt = s.clock;
        c.history.add(s.clock + " breach " + kind + " by " + party);
        // SPEC-08: proven charter breach raises BROKEN_PROMISE (+10) and lowers breaching realm's legitimacy (-5 once).
        var breaching = party == null ? null : s.realms.get(party);
        if (breaching != null) {
            if (breaching.capital != null) {
                var life = s.life.get(breaching.capital);
                if (life != null) {
                    Society.Grievance g = life.grievances.computeIfAbsent(Society.GrievanceKind.BROKEN_PROMISE, k -> {
                        Society.Grievance n = new Society.Grievance();
                        n.kind = k;
                        n.since = s.clock;
                        return n;
                    });
                    g.weight = Math.min(60, Math.max(0, g.weight) + 10);
                    g.updated = s.clock;
                    g.detail = kind == null ? "" : kind;
                    int sum = 0;
                    for (var gr : life.grievances.values()) sum = Math.min(100, sum + Math.max(0, gr.weight));
                    life.grievance = sum;
                }
            }
            String cursor = "legit|" + breaching.id + "|breach:" + b.id;
            if (!s.cursors.containsKey(cursor)) {
                breaching.legitimacy = Math.max(0, breaching.legitimacy - 5);
                s.cursors.put(cursor, s.clock);
            }
        }
        return b;
    }

    static void check(boolean condition, String key) {
        if (!condition) throw new Stores.Refusal(key, "A charter clause is outside its allowed range.");
    }
}
