package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge;
import dev.otectus.mcakingdoms.interaction.ActionRegistry;
import dev.otectus.mcakingdoms.interaction.InteractionNetwork;
import dev.otectus.mcakingdoms.interaction.TaskMeta;
import dev.otectus.mcakingdoms.persistence.PlayerEvidence;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

import static dev.otectus.mcakingdoms.realm.world.RealmGameTests.*;

/**
 * Full acceptance GameTests for Numismatic Overhaul purse deposits, denomination ladders, routing, failures,
 * rollbacks, stale reviews, replay protection, rapid succession, and saved currency compatibility.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class NumismaticPurseGameTests {
    private static final long REPORTED_BRONZE = 991_719L; // 99 gold, 17 silver, 19 bronze

    private static Currency silverStandard() {
        return new Currency("customtradecurrency:silver_standard#0123456789abcdef", "customtradecurrency",
                "silver_standard", 1, "silver", List.of(
                        new Currency.Denomination("numismaticoverhaul:gold_coin", "", 100),
                        new Currency.Denomination("numismaticoverhaul:silver_coin", "", 1)));
    }

    private static final class MockPurse implements NumismaticPurseBridge.Backend {
        boolean installed = true;
        boolean bridgeAvailable = true;
        boolean failRead;
        boolean failDebit;
        boolean failCredit;
        final Map<UUID, Long> balances = new HashMap<>();

        void set(Entity player, long amount) {
            balances.put(player.getUUID(), amount);
        }

        long get(Entity player) {
            return balances.getOrDefault(player.getUUID(), 0L);
        }

        @Override public boolean modLoaded() { return installed; }
        @Override public boolean available() { return installed && bridgeAvailable; }

        @Override
        public OptionalLong balance(Entity player) {
            if (!installed || !bridgeAvailable || failRead || player == null) return OptionalLong.empty();
            return OptionalLong.of(get(player));
        }

        @Override
        public boolean modify(Entity player, long bronzeDelta) {
            if (!installed || !bridgeAvailable || player == null) return false;
            if (bronzeDelta < 0 && failDebit) return false;
            if (bronzeDelta > 0 && failCredit) return false;
            long current = get(player);
            if (bronzeDelta < 0 && current < -bronzeDelta) return false;
            set(player, current + bronzeDelta);
            return true;
        }
    }

    private static Polity.Realm enrollIndependent(MinecraftServer server, dev.otectus.mcakingdoms.api.SettlementView v) {
        var store = RealmStore.get(server);
        if (!store.read().enrollment.containsKey(v.id())) {
            store.commit(server, "test-enroll-independent", s -> {
                RealmService.enrollOne(server, s, v, Optional.empty(), false);
                return null;
            });
        }
        return RealmService.realmOf(server, v.id()).orElseThrow(() -> new GameTestAssertException("not enrolled"));
    }

    private static void setRealmCurrency(MinecraftServer server, UUID realmId, Currency currency) {
        RealmStore.get(server).commit(server, "test-currency", s -> {
            s.currencies.put(currency.id, currency);
            s.realms.get(realmId).currency = currency.id;
            return null;
        });
    }

    private static String expectRefusalKey(Runnable action, String expectedKey) {
        try {
            action.run();
        } catch (Stores.Refusal refused) {
            check(expectedKey.equals(refused.key), "Expected refusal key " + expectedKey + " but got " + refused.key + " (" + refused.getMessage() + ")");
            return refused.getMessage();
        }
        throw new GameTestAssertException("Expected refusal " + expectedKey + " but action succeeded");
    }

    private static InteractionNetwork.Reply openAndReviewFundPurse(ServerPlayer player, UUID targetStore, String amount) {
        InteractionNetwork.init();
        String prefill = "{\"store\":\"" + targetStore + "\"}";
        var r = InteractionNetwork.handle(player, new InteractionNetwork.Request(
                UUID.randomUUID(), InteractionNetwork.NONE, InteractionNetwork.NONE, "TASK", "economy.fund_purse", "", 0, prefill));
        while ("choice".equals(r.mode())) {
            String key = r.options().get(0).key();
            r = InteractionNetwork.handle(player, new InteractionNetwork.Request(
                    UUID.randomUUID(), r.session(), r.state(), "PICK", key, "", 0));
        }
        if ("text".equals(r.mode())) {
            r = InteractionNetwork.handle(player, new InteractionNetwork.Request(
                    UUID.randomUUID(), r.session(), r.state(), "NEXT", amount, "", 0));
        }
        check("review".equals(r.mode()), "Expected review page, got " + r.mode() + " (" + r.detailText() + ")");
        return r;
    }

    private static InteractionNetwork.Reply applySession(ServerPlayer player, InteractionNetwork.Reply review) {
        return InteractionNetwork.handle(player, new InteractionNetwork.Request(
                UUID.randomUUID(), review.session(), review.state(), "APPLY", "", "", 0));
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "numismatic_purse")
    public static void reportedPurseBronzeAndSilverLaddersDepositExactUnits(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "purse-ladders");
        var realm = enrollIndependent(server, v);
        var bronze = CurrencyResolver.numismaticOverhaulCoins();
        setRealmCurrency(server, realm.id, bronze);

        var purse = new MockPurse();
        NumismaticPurseBridge.installForTests(purse);
        var donor = player(helper, "PurseLadderDonor");
        donor.moveTo(v.anchor().getX(), v.anchor().getY(), v.anchor().getZ());
        online(helper, true, donor);
        try {
            check(TaskMeta.check(TaskMeta.Feature.NUMISMATIC_OVERHAUL, server).available(), "Numismatic feature should be available");
            purse.set(donor, REPORTED_BRONZE);
            check(donor.getInventory().isEmpty(), "Donor inventory must start empty");

            // 1. Bronze ladder: 991,719 available, deposit 100 bronze into settlement treasury
            var minorBronze = NumismaticPurseBridge.readMinorBalance(donor, bronze);
            check(minorBronze.isOk() && minorBronze.minorUnits() == 991_719L && minorBronze.bronzeRemainder() == 0L, "Expected 991,719 bronze units");

            var treasury = store(server, v.id(), Economy.StoreKind.TREASURY);
            var review = openAndReviewFundPurse(donor, treasury.id, "100");
            check(!"blocked".equals(review.statusOrEmpty()), "Valid bronze deposit review should not be blocked: " + review.detailText());
            var result = applySession(donor, review);
            check("waiting".equals(result.statusOrEmpty()), "Expected pending status, got " + result.statusOrEmpty() + ": " + result.detailText());
            check(purse.get(donor) == 991_619L, "Expected purse 991,619 after debit, got " + purse.get(donor));
            check(bronze.value(store(server, v.id(), Economy.StoreKind.TREASURY).contents) == 0L, "Treasury must stay empty until save");

            CustodyService.settle(donor, true);
            var afterBronzeTreasury = store(server, v.id(), Economy.StoreKind.TREASURY);
            check(bronze.value(afterBronzeTreasury.contents) == 100L, "Treasury should gain 100 bronze after save");

            // 2. Silver ladder: reset purse to 991,719 -> 9,917 whole silver + 19 bronze remainder
            Currency silver = silverStandard();
            setRealmCurrency(server, realm.id, silver);
            purse.set(donor, REPORTED_BRONZE);
            var minorSilver = NumismaticPurseBridge.readMinorBalance(donor, silver);
            check(minorSilver.isOk() && minorSilver.minorUnits() == 9_917L && minorSilver.bronzeRemainder() == 19L,
                    "Expected 9,917 whole silver + 19 bronze remainder");

            long silverBefore = silver.value(store(server, v.id(), Economy.StoreKind.TREASURY).contents);
            CustodyService.depositFromPurse(donor, treasury.id, 1L);
            check(purse.get(donor) == 991_619L, "Depositing 1 silver must debit 100 bronze -> 991,619");
            CustodyService.settle(donor, true);
            long silverAfter = silver.value(store(server, v.id(), Economy.StoreKind.TREASURY).contents);
            check(silverAfter - silverBefore == 1L, "Treasury should gain 1 silver unit, gained " + (silverAfter - silverBefore));

            // Below 1 silver (19 bronze) stays unspendable and rejected cleanly without mutation
            purse.set(donor, 19L);
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasury.id, 1L), "realm.mcakingdoms.purse.insufficient_remainder");
            check(purse.get(donor) == 19L, "19 bronze remainder must stay untouched");
        } finally {
            online(helper, false, donor);
            CustodyService.resetTestHooks();
            NumismaticPurseBridge.resetBackend();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "numismatic_purse")
    public static void boundaryAmountsAndAuthorizationPreventUnintendedMutations(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "purse-bounds-a");
        var realm = enrollIndependent(server, v);
        var api = McaKingdomsApi.get(server);
        BlockPos far = v.anchor().offset(0, 0, 240);
        var v2 = api.setKingdom(api.registerCandidate(helper.getLevel(), SettlementCandidate.structure(helper.getLevel().dimension(), far, 8,
                new ResourceLocation("mcakingdoms:realm_test"), "purse-bounds-b" + far, null)).id(), new ResourceLocation("mcakingdoms:madera"));
        var realmB = enrollIndependent(server, v2);
        var treasuryA = store(server, v.id(), Economy.StoreKind.TREASURY);
        var treasuryB = store(server, v2.id(), Economy.StoreKind.TREASURY);

        var bronze = CurrencyResolver.numismaticOverhaulCoins();
        setRealmCurrency(server, realm.id, bronze);
        setRealmCurrency(server, realmB.id, bronze);

        var purse = new MockPurse();
        NumismaticPurseBridge.installForTests(purse);
        var donor = player(helper, "PurseBoundsDonor");
        var other = player(helper, "PurseBoundsOther");
        donor.moveTo(v.anchor().getX(), v.anchor().getY(), v.anchor().getZ());
        other.moveTo(v.anchor().getX(), v.anchor().getY(), v.anchor().getZ());
        var otherStrongbox = CustodyService.registerPlayerStore(other, helper.getLevel(), helper.absolutePos(new BlockPos(2, 2, 2)), Economy.StoreKind.PURSE, "OtherBox");
        online(helper, true, donor, other);
        try {
            purse.set(donor, REPORTED_BRONZE);
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasuryA.id, 0L), "realm.mcakingdoms.purse.invalid_amount");
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasuryA.id, -5L), "realm.mcakingdoms.purse.invalid_amount");
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasuryA.id, REPORTED_BRONZE + 1L), "realm.mcakingdoms.purse.insufficient");
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasuryA.id, Long.MAX_VALUE), "realm.mcakingdoms.purse.insufficient");
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, otherStrongbox.id, 1L), "realm.mcakingdoms.block.not_owner");
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasuryB.id, 1L), "realm.mcakingdoms.purse.wrong_settlement");
            check(purse.get(donor) == REPORTED_BRONZE, "Rejected boundary/authorization checks must leave purse intact");

            // Exact full-balance deposit (991,719 bronze -> 0 left)
            CustodyService.depositFromPurse(donor, treasuryA.id, REPORTED_BRONZE);
            check(purse.get(donor) == 0L, "Exact balance deposit should empty purse");
            CustodyService.settle(donor, true);
            check(bronze.value(store(server, v.id(), Economy.StoreKind.TREASURY).contents) == REPORTED_BRONZE, "Treasury A should receive exact balance");
            check(bronze.value(store(server, v2.id(), Economy.StoreKind.TREASURY).contents) == 0L, "Treasury B must remain untouched");

            // Exact 0 balance
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasuryA.id, 1L), "realm.mcakingdoms.purse.insufficient");

            // Closed store check
            RealmStore.get(server).commit(server, "test-close-box", s -> { s.stores.get(otherStrongbox.id).closed = true; return null; });
            purse.set(other, 50L);
            expectRefusalKey(() -> CustodyService.depositFromPurse(other, otherStrongbox.id, 10L), "realm.mcakingdoms.store.closed");
            check(purse.get(other) == 50L, "Closed store refusal must not debit purse");
        } finally {
            online(helper, false, donor, other);
            CustodyService.resetTestHooks();
            NumismaticPurseBridge.resetBackend();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "numismatic_purse")
    public static void strongboxMarketTaxBailAndSeizureHonorPurseRulesAndRollbacks(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "purse-paths");
        var realm = enrollIndependent(server, v);
        var bronze = CurrencyResolver.numismaticOverhaulCoins();
        setRealmCurrency(server, realm.id, bronze);

        var purse = new MockPurse();
        NumismaticPurseBridge.installForTests(purse);
        var owner = player(helper, "PursePathOwner");
        var buyer = player(helper, "PursePathBuyer");
        owner.moveTo(v.anchor().getX(), v.anchor().getY(), v.anchor().getZ());
        buyer.moveTo(v.anchor().getX(), v.anchor().getY(), v.anchor().getZ());
        var strongbox = CustodyService.registerPlayerStore(owner, helper.getLevel(), helper.absolutePos(new BlockPos(2, 2, 2)), Economy.StoreKind.PURSE, "OwnBox");
        var stall = CustodyService.registerPlayerStore(owner, helper.getLevel(), helper.absolutePos(new BlockPos(3, 2, 2)), Economy.StoreKind.BUSINESS, "Stall");
        put(server, stall.id, List.of(Stack.of("minecraft:bread", 4)));
        MarketService.setPrice(owner, stall.id, "minecraft:bread", 250L);

        online(helper, true, owner, buyer);
        try {
            // 1. Strongbox deposit + post-debit failure clean rollback
            purse.set(owner, 5_000L);
            CustodyService.postDebitHookForTests = () -> { throw new IllegalStateException("simulated credit failure"); };
            try {
                CustodyService.depositFromPurse(owner, strongbox.id, 300L);
                throw new GameTestAssertException("Expected simulated post-debit failure");
            } catch (IllegalStateException expected) {
                check("simulated credit failure".equals(expected.getMessage()), expected.getMessage());
            } finally {
                CustodyService.resetTestHooks();
            }
            check(purse.get(owner) == 5_000L, "Post-debit failure must roll purse back to 5,000");
            check(RealmService.state(server).stores.get(strongbox.id).unconfirmed.isEmpty(), "Pending store entry must be undone on post-debit failure");

            // 2. Recovery failure must log and throw recovery_failed cleanly
            CustodyService.postDebitHookForTests = () -> { throw new IllegalStateException("simulated credit failure"); };
            purse.failCredit = true;
            expectRefusalKey(() -> CustodyService.depositFromPurse(owner, strongbox.id, 300L), "realm.mcakingdoms.purse.recovery_failed");
            CustodyService.resetTestHooks();
            purse.failCredit = false;
            check(purse.get(owner) == 4_700L, "Purse reflected failed restore; recovery refusal surfaced");

            // Normal strongbox deposit succeeds
            purse.set(owner, 5_000L);
            CustodyService.depositFromPurse(owner, strongbox.id, 300L);
            CustodyService.settle(owner, true);
            check(purse.get(owner) == 4_700L && bronze.value(RealmService.state(server).stores.get(strongbox.id).contents) == 300L, "Strongbox should hold 300 bronze");

            // 3. Market purchase paid from buyer purse
            purse.set(buyer, 1_000L);
            MarketService.buy(buyer, stall.id, "minecraft:bread", 2L); // 500 bronze
            check(purse.get(buyer) == 500L && buyer.getInventory().countItem(Items.BREAD) == 2, "Buyer should spend 500 bronze and receive 2 bread");
            CustodyService.settle(buyer, true);
            check(bronze.value(RealmService.state(server).stores.get(stall.id).contents) == 500L, "Stall till should receive 500 bronze after buyer save");

            // 4. Tax, bail, and custody seizure through purse
            var treasury = store(server, v.id(), Economy.StoreKind.TREASURY);
            long beforeTreas = bronze.value(treasury.contents);
            UUID taxId = RealmStore.get(server).commit(server, "test-purse-tax-seize", s -> {
                var o = Fiscal.inForce(s, realm.id, s.clock).orElseThrow();
                var tp = Fiscal.register(s, realm.id, v.id(), FiscalModel.TaxpayerKind.RESIDENT, buyer.getUUID(), "Buyer", null, "", s.clock);
                var ass = new FiscalModel.Assessment();
                ass.id = UUID.randomUUID(); ass.realm = realm.id; ass.taxpayer = tp.id; ass.basis = FiscalModel.Basis.RESIDENCE_DUE;
                ass.ordinance = o.id; ass.ordinanceVersion = o.version; ass.principal = 300; ass.currency = bronze.id;
                s.assessments.put(ass.id, ass);
                var c = Fiscal.openCase(s, tp);
                c.assessments.add(ass.id);
                var k = new Justice.Custody();
                k.id = UUID.randomUUID(); k.person = buyer.getUUID(); k.player = true; k.name = "Buyer";
                k.holderRealm = realm.id; k.homeRealm = realm.id; k.homeSettlement = v.id(); k.caseId = c.id; k.releaseAmount = 300;
                s.custody.put(k.id, k);
                var w = new Justice.Warrant();
                w.id = UUID.randomUUID(); w.realm = realm.id; w.caseId = c.id; w.subject = buyer.getUUID(); w.kind = Justice.WarrantKind.SEIZURE;
                w.ceiling = 300; w.issuedAt = s.clock; w.expiresAt = s.clock + 10_000;
                s.warrants.put(w.id, w);
                return tp.id;
            });
            FiscalService.payFromInventory(buyer, RealmService.state(server).taxpayers.get(taxId), 100L, null);
            check(purse.get(buyer) == 400L, "Tax payment should take 100 from purse");
            CustodyService.settle(buyer, true); // Confirm 100 tax paid -> 200 remains owed
            var warrant = RealmService.state(server).warrants.values().stream().filter(w -> buyer.getUUID().equals(w.subject)).findFirst().orElseThrow();
            CrimeEnforcement.seize(server, buyer.getUUID(), warrant.id);
            check(purse.get(buyer) == 200L, "Seizure should deduct remaining 200 owed balance from purse, got " + purse.get(buyer));
            CustodyService.settle(buyer, true);
            long gainedTreas = bronze.value(store(server, v.id(), Economy.StoreKind.TREASURY).contents) - beforeTreas;
            check(gainedTreas == 300L, "Treasury should receive 100 tax + 200 seizure = 300 bronze, got " + gainedTreas);
        } finally {
            online(helper, false, owner, buyer);
            CustodyService.resetTestHooks();
            NumismaticPurseBridge.resetBackend();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "numismatic_purse")
    public static void staleReviewReplayRapidDepositsAndCompatibilityHold(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "purse-replay");
        var realm = enrollIndependent(server, v);
        var emeraldCurrency = Currency.emeralds();
        var treasury = store(server, v.id(), Economy.StoreKind.TREASURY);

        var purse = new MockPurse();
        NumismaticPurseBridge.installForTests(purse);
        var donor = player(helper, "PurseReplayDonor");
        donor.moveTo(v.anchor().getX(), v.anchor().getY(), v.anchor().getZ());
        online(helper, true, donor);
        try {
            // 1. Pre-existing Emerald realm preserves Emerald currency and refuses purse deposits cleanly
            purse.set(donor, REPORTED_BRONZE);
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasury.id, 10L), "realm.mcakingdoms.purse.unsupported");
            check(purse.get(donor) == REPORTED_BRONZE, "Unsupported currency must leave purse unchanged");

            // 2. Switch realm to Numismatic bronze ladder, verify stale review and duplicate APPLY replay safety
            var bronze = CurrencyResolver.numismaticOverhaulCoins();
            setRealmCurrency(server, realm.id, bronze);

            var staleReview = openAndReviewFundPurse(donor, treasury.id, "100");
            purse.set(donor, 991_700L); // Balance changes while review is open
            var staleReply = applySession(donor, staleReview);
            check("review".equals(staleReply.mode()), "Balance change during open review must keep form in review mode, got " + staleReply.mode());
            check(purse.get(donor) == 991_700L, "Stale APPLY must not debit purse");

            // Valid apply followed by duplicate APPLY replay on the same session
            var okReview = openAndReviewFundPurse(donor, treasury.id, "100");
            var firstApply = applySession(donor, okReview);
            check("waiting".equals(firstApply.statusOrEmpty()), "First apply should return waiting");
            check(purse.get(donor) == 991_600L, "First apply should debit 100");
            var replayApply = applySession(donor, okReview);
            check(purse.get(donor) == 991_600L, "Duplicate replay of executed session must not debit twice; status=" + replayApply.statusOrEmpty());

            // Rapid second distinct valid deposit
            var secondReview = openAndReviewFundPurse(donor, treasury.id, "50");
            var secondApply = applySession(donor, secondReview);
            check("waiting".equals(secondApply.statusOrEmpty()), "Second distinct deposit should succeed");
            check(purse.get(donor) == 991_550L, "Second apply should debit another 50");

            CustodyService.settle(donor, true);
            CustodyService.settle(donor, true); // Idempotent settle replay
            check(bronze.value(store(server, v.id(), Economy.StoreKind.TREASURY).contents) == 150L, "Treasury must gain exact 150 once");

            // 3. Unavailable/missing integration diagnostics
            purse.failRead = true;
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasury.id, 10L), "realm.mcakingdoms.purse.read_failed");
            purse.failRead = false;
            purse.failDebit = true;
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasury.id, 10L), "realm.mcakingdoms.purse.debit_failed");
            purse.failDebit = false;
            purse.bridgeAvailable = false;
            check(TaskMeta.check(TaskMeta.Feature.NUMISMATIC_OVERHAUL, server).state() == TaskMeta.State.PROVIDER_UNSUPPORTED,
                    "Broken bridge must report PROVIDER_UNSUPPORTED");
            expectRefusalKey(() -> CustodyService.depositFromPurse(donor, treasury.id, 10L), "realm.mcakingdoms.purse.unavailable");
            purse.installed = false;
            check(TaskMeta.check(TaskMeta.Feature.NUMISMATIC_OVERHAUL, server).state() == TaskMeta.State.PROVIDER_MISSING,
                    "Absent Numismatic must report PROVIDER_MISSING");

            // Emerald currency sanity
            check(emeraldCurrency.id.equals("mcakingdoms:emerald"), "Pre-existing Emerald currency unchanged");
        } finally {
            online(helper, false, donor);
            CustodyService.resetTestHooks();
            NumismaticPurseBridge.resetBackend();
        }
        helper.succeed();
    }
}
