package dev.otectus.mcakingdoms.realm.model;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Currency, custody, vassal graph, tribute base, admission eligibility and persistence of the Living Realms model. */
class RealmModelTest {
    @Test
    void exactChangeWithNonDecimalDenominations() {
        Currency c = new Currency("test:coins", "config", "test", 1, "penny", List.of(
                new Currency.Denomination("test:crown", "", 60), new Currency.Denomination("test:shilling", "", 12), new Currency.Denomination("test:penny", "", 1)));
        var plan = c.plan(List.of(Stack.of("test:crown", 1)), List.of(Stack.of("test:shilling", 4), Stack.of("test:penny", 11)), 13).orElseThrow();
        assertEquals(60, c.value(plan.paid()));
        assertEquals(47, c.value(plan.change()));
        assertTrue(c.plan(List.of(Stack.of("test:crown", 1)), List.of(), 13).isEmpty(), "no change available: the payment is blocked, not rounded");
        var exact = c.plan(List.of(Stack.of("test:shilling", 2), Stack.of("test:penny", 3)), List.of(), 15).orElseThrow();
        assertEquals(15, c.value(exact.paid()));
        assertTrue(exact.change().isEmpty());
    }

    @Test
    void numismaticOverhaulCoinsPayAndGiveChange() {
        Currency c = dev.otectus.mcakingdoms.realm.world.CurrencyResolver.numismaticOverhaulCoins();
        c.validate();
        assertEquals(10_000 + 2 * 100 + 7, c.value(List.of(Stack.of("numismaticoverhaul:gold_coin", 1),
                Stack.of("numismaticoverhaul:silver_coin", 2), Stack.of("numismaticoverhaul:bronze_coin", 7))));
        var plan = c.plan(List.of(Stack.of("numismaticoverhaul:gold_coin", 1)),
                List.of(Stack.of("numismaticoverhaul:silver_coin", 99), Stack.of("numismaticoverhaul:bronze_coin", 100)), 250).orElseThrow();
        assertEquals(10_000, c.value(plan.paid()));
        assertEquals(9_750, c.value(plan.change()));
        assertFalse(c.isMoney(Stack.of("numismaticoverhaul:money_bag", 1)), "money bags hold value outside the coin items");
    }

    @Test
    void largeAmountsUseLargeCoins() {
        Currency c = Currency.emeralds();
        var plan = c.plan(List.of(Stack.of("minecraft:emerald_block", 500), Stack.of("minecraft:emerald", 8)), List.of(), 4_000).orElseThrow();
        assertEquals(4_000, c.value(plan.paid()));
    }

    @Test
    void reservedStockIsNotAvailableAndPendingDepositsAreNotStock() {
        var store = new Economy.Store();
        store.id = UUID.randomUUID();
        store.slots = 2;
        Stores.put(store, List.of(Stack.of("minecraft:wheat", 64)));
        Stores.reserve(store, UUID.randomUUID(), "bread", null, List.of(Stack.of("minecraft:wheat", 60)), 0, Currency.emeralds(), 0, 100);
        assertThrows(Stores.Refusal.class, () -> Stores.take(store, List.of(Stack.of("minecraft:wheat", 5))));
        Stores.take(store, List.of(Stack.of("minecraft:wheat", 4)));
        UUID op = UUID.randomUUID();
        Stores.depositPending(store, op, UUID.randomUUID(), List.of(Stack.of("minecraft:bread", 10)), 0, "", null);
        assertEquals(0, Stack.countItem(Stores.available(store), "minecraft:bread"));
        Stores.settle(store, op, true);
        assertEquals(10, Stack.countItem(store.contents, "minecraft:bread"));
        assertThrows(Stores.Refusal.class, () -> Stores.put(store, List.of(Stack.of("minecraft:stone", 64))), "capacity is enforced");
    }

    @Test
    void lostWithdrawalReturnsToStock() {
        var store = new Economy.Store();
        store.id = UUID.randomUUID();
        Stores.put(store, List.of(Stack.of("minecraft:iron_ingot", 10)));
        UUID op = UUID.randomUUID();
        Stores.withdrawPending(store, op, UUID.randomUUID(), List.of(Stack.of("minecraft:iron_ingot", 4)), 0, "", null);
        assertEquals(6, Stack.countItem(store.contents, "minecraft:iron_ingot"));
        Stores.settle(store, op, false);
        assertEquals(10, Stack.countItem(store.contents, "minecraft:iron_ingot"), "the player's save lacks the items, so custody returns");
        assertTrue(Stores.settle(store, op, false).isEmpty(), "settled once");
    }

    @Test
    void paymentBetweenStoresConservesMoney() {
        Currency c = Currency.emeralds();
        var a = new Economy.Store(); a.id = UUID.randomUUID();
        var b = new Economy.Store(); b.id = UUID.randomUUID();
        Stores.put(a, List.of(Stack.of("minecraft:emerald_block", 2)));
        Stores.put(b, List.of(Stack.of("minecraft:emerald", 8)));
        Stores.pay(a, b, 6, c, null);
        assertEquals(12, c.value(a.contents));
        assertEquals(14, c.value(b.contents));
    }

    static RealmState realms(int n) {
        RealmState s = new RealmState();
        for (int i = 0; i < n; i++) {
            var r = new Polity.Realm();
            r.id = new UUID(0, i + 1);
            s.realms.put(r.id, r);
        }
        return s;
    }

    @Test
    void liegeGraphIsAcyclicWithBoundedDepth() {
        RealmState s = realms(5);
        UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3), d = new UUID(0, 4), e = new UUID(0, 5);
        assertEquals("realm.mcakingdoms.vassal.self", Vassalage.invalidLink(s, a, a, 3).orElseThrow());
        s.realms.get(b).liege = a;
        s.realms.get(c).liege = b;
        assertEquals("realm.mcakingdoms.vassal.cycle", Vassalage.invalidLink(s, c, a, 3).orElseThrow());
        assertEquals("realm.mcakingdoms.vassal.has_liege", Vassalage.invalidLink(s, d, b, 3).orElseThrow());
        assertTrue(Vassalage.invalidLink(s, c, d, 3).isEmpty());
        s.realms.get(d).liege = c;
        assertEquals("realm.mcakingdoms.vassal.too_deep", Vassalage.invalidLink(s, d, e, 3).orElseThrow());
        s.validate();
    }

    @Test
    void tributeComesOnlyFromCollectedReceipts() {
        RealmState s = realms(2);
        UUID vassal = new UUID(0, 1);
        s.record(vassal, Economy.LedgerKind.TAX, "taxpayer", "treasury", List.of(), 40, "e", null, "tax");
        s.record(vassal, Economy.LedgerKind.TRANSFER, "treasury", "granary", List.of(), 40, "e", null, "move");
        s.record(vassal, Economy.LedgerKind.TRIBUTE, "subvassal", "treasury", List.of(), 10, "e", null, "tribute");
        s.record(vassal, Economy.LedgerKind.GIFT, "player", "treasury", List.of(), 100, "e", null, "gift");
        long base = Fiscal.collectedReceipts(s, vassal, 0, 1);
        assertEquals(40, base);
        var clauses = new Diplomacy.Clauses();
        clauses.tributeShareBp = 1_500;
        assertEquals(6, Vassalage.tribute(clauses, base), "15% of 40 collected is 6; transfers, gifts and incoming tribute add nothing");
    }

    @Test
    void admissionNeedsAnAffiliatedNearbyPlayer() {
        UUID attacker = UUID.randomUUID(), defender = UUID.randomUUID(), other = UUID.randomUUID();
        var foot = new Admission.Footprint("minecraft:overworld", 0, 64, 0, 192);
        var neutral = new Admission.Candidate(UUID.randomUUID(), "n", true, true, false, "minecraft:overworld", 10, 64, 10, Set.of(other), Set.of(), Set.of());
        var spectator = new Admission.Candidate(UUID.randomUUID(), "s", true, true, true, "minecraft:overworld", 10, 64, 10, Set.of(defender), Set.of(), Set.of());
        var far = new Admission.Candidate(UUID.randomUUID(), "f", true, true, false, "minecraft:overworld", 500, 64, 0, Set.of(defender), Set.of(), Set.of());
        var nether = new Admission.Candidate(UUID.randomUUID(), "w", true, true, false, "minecraft:the_nether", 0, 64, 0, Set.of(defender), Set.of(), Set.of());
        assertTrue(Admission.eligible(List.of(neutral, spectator, far, nether), foot, Set.of(attacker, defender), Set.of()).isEmpty());
        var resident = new Admission.Candidate(UUID.randomUUID(), "r", true, true, false, "minecraft:overworld", 100, 70, 100, Set.of(defender), Set.of(), Set.of());
        var found = Admission.eligible(List.of(neutral, resident), foot, Set.of(attacker, defender), Set.of()).orElseThrow();
        assertEquals("RESIDENCE", found.affiliation());
        assertEquals(defender, found.party());
        var ally = new Admission.Candidate(UUID.randomUUID(), "a", true, true, false, "minecraft:overworld", 0, 64, 0, Set.of(), Set.of(other), Set.of());
        assertEquals("ALLY", Admission.eligible(List.of(ally), foot, Set.of(attacker), Set.of(other)).orElseThrow().affiliation());
    }

    @Test
    void stateRoundTripsAndValidates() {
        RealmState s = realms(2);
        s.clock = 12345;
        var store = new Economy.Store();
        store.id = UUID.randomUUID();
        store.realm = new UUID(0, 1);
        store.contents.add(new Stack("minecraft:iron_sword", "{Damage:3}", 1, 1, 250));
        s.stores.put(store.id, store);
        s.realms.get(new UUID(0, 1)).court.officials.put(Polity.Role.STEWARD, new Polity.PersonRef(UUID.randomUUID(), false, "Ada"));
        String json = s.toJson();
        RealmState back = RealmState.fromJson(RealmState.join(RealmState.split(json)));
        back.validate();
        assertEquals(12345, back.clock);
        assertEquals("{Damage:3}", back.stores.get(store.id).contents.get(0).nbt);
        assertEquals("Ada", back.realms.get(new UUID(0, 1)).court.officials.get(Polity.Role.STEWARD).name);
        assertEquals(json, back.toJson());
    }

    @Test
    void custodyHasOneOwnerPerPerson() {
        RealmState s = realms(1);
        UUID person = UUID.randomUUID();
        for (int i = 0; i < 2; i++) {
            var c = new Justice.Custody();
            c.id = UUID.randomUUID();
            c.person = person;
            s.custody.put(c.id, c);
        }
        assertThrows(IllegalStateException.class, s::validate);
    }
}
