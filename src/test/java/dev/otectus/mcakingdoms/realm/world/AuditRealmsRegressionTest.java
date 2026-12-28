package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Targeted Living Realms release-readiness regression tests covering AUD-001, AUD-003, and AUD-004.
 */
class AuditRealmsRegressionTest {

    @Test
    void toolWearPreservesEnchantmentTagsAndAccumulatesExactDurabilityDamageUntilBreakage() {
        // AUD-001: Wearing an enchanted/named tool must accumulate damage using version-valid tag keys without stripping tags.
        Economy.Store store = new Economy.Store();
        store.id = UUID.randomUUID();
        store.kind = Economy.StoreKind.GENERAL;
        store.ownerKind = Economy.OwnerKind.REALM;
        store.slots = 18;

        Stack enchantedPick = new Stack("minecraft:iron_pickaxe", "{\"minecraft:custom_name\":'\"Mason Pick\"'}", 1L, 1, 250);
        Stores.put(store, List.of(enchantedPick));

        ProductionService.wear(store, enchantedPick, 15);
        assertEquals(1, store.contents.size());
        Stack worn1 = store.contents.get(0);
        assertEquals(15, Valuation.damage(worn1.nbt), "First wear pass must record 15 damage: " + worn1.nbt);
        assertTrue(worn1.nbt.contains("Mason Pick"), "Tool wear must preserve non-damage component/NBT entries: " + worn1.nbt);

        ProductionService.wear(store, worn1, 25);
        assertEquals(1, store.contents.size());
        Stack worn2 = store.contents.get(0);
        assertEquals(40, Valuation.damage(worn2.nbt), "Second wear pass must accumulate to 40 damage: " + worn2.nbt);
        assertTrue(worn2.nbt.contains("Mason Pick"), "Repeated wear must preserve non-damage component/NBT entries");

        ProductionService.wear(store, worn2, 220);
        assertTrue(store.contents.isEmpty(), "Tool worn at or past maxDamage must break and leave custody");
    }

    @Test
    void custodyGenerationMismatchRefundsDepositedGoodsToPlayerPurseInsteadOfAbsorbingIntoStore() {
        // AUD-003: When a store's generation changes before player-save reconciliation, deposited goods must refund to player custody.
        RealmState state = new RealmState();
        state.clock = 2_000L;
        Currency cur = Currency.emeralds();
        state.currencies.put(cur.id, cur);

        UUID realmId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        Polity.Realm realm = new Polity.Realm();
        realm.id = realmId;
        realm.name = "Stonebridge";
        realm.currency = cur.id;
        state.realms.put(realmId, realm);

        Economy.Store treasury = new Economy.Store();
        treasury.id = UUID.randomUUID();
        treasury.kind = Economy.StoreKind.TREASURY;
        treasury.ownerKind = Economy.OwnerKind.REALM;
        treasury.owner = realmId;
        treasury.realm = realmId;
        treasury.settlement = settlementId;
        treasury.slots = 27;
        treasury.generation = 4L; // moved/re-anchored since deposit started at generation 3!
        List<Stack> deposited = List.of(Stack.of("minecraft:emerald", 18));
        Stores.put(treasury, deposited);
        state.stores.put(treasury.id, treasury);

        Economy.Unconfirmed unconfirmed = new Economy.Unconfirmed();
        unconfirmed.operation = UUID.randomUUID();
        unconfirmed.player = playerId;
        unconfirmed.direction = "DEPOSIT";
        unconfirmed.purpose = "TAX:" + UUID.randomUUID();
        unconfirmed.expectedStoreGeneration = 3L;
        unconfirmed.goods.addAll(Stack.copyAll(deposited));

        Economy.CustodyOutcome outcome = new Economy.CustodyOutcome();
        outcome.operation = unconfirmed.operation;
        outcome.player = playerId;
        outcome.store = treasury.id;

        CustodyService.refundGenerationMismatch(state, treasury, unconfirmed, outcome);

        assertTrue(treasury.contents.isEmpty(), "Mismatched-generation treasury must not silently retain unapplied player deposit");
        long refundedToPlayer = state.stores.values().stream()
                .filter(st -> st.ownerKind == Economy.OwnerKind.PLAYER && playerId.equals(st.owner))
                .mapToLong(st -> cur.value(st.contents))
                .sum();
        assertEquals(18L, refundedToPlayer, "Player must receive exact 18-emerald refund in player purse custody");
        assertEquals("UNKNOWN", outcome.state);
    }

    @Test
    void planTreasuryAppropriationBreaksHighDenominationCoinsWithExactChange() {
        // AUD-004: Appropriating 20 bronze from a treasury holding 1 gold coin (10,000 bronze) must return 9,980 bronze in exact change!
        Currency numismatic = new Currency(
                "test:numismatic", "numismaticoverhaul", "default", 1, "bronze",
                List.of(
                        new Currency.Denomination("numismaticoverhaul:gold_coin", "", 10_000L),
                        new Currency.Denomination("numismaticoverhaul:silver_coin", "", 100L),
                        new Currency.Denomination("numismaticoverhaul:bronze_coin", "", 1L)));

        Economy.Store treasury = new Economy.Store();
        treasury.id = UUID.randomUUID();
        treasury.kind = Economy.StoreKind.TREASURY;
        treasury.slots = 27;
        Stores.put(treasury, List.of(new Stack("numismaticoverhaul:gold_coin", "", 1L, 64, 0)));

        Optional<Currency.Plan> planOpt = RealmForces.planTreasuryAppropriation(treasury, numismatic, 20L);
        assertTrue(planOpt.isPresent(), "Treasury with 1 gold coin (10,000) must satisfy a 20-unit appropriation");
        Currency.Plan plan = planOpt.get();

        Stack.remove(treasury.contents, plan.paid());
        if (!plan.change().isEmpty()) {
            Stack.merge(treasury.contents, plan.change());
        }
        assertEquals(9_980L, numismatic.value(treasury.contents),
                "Treasury must retain exact 9,980 change, never failing for 0 or destroying 9,980 value");
    }
}
