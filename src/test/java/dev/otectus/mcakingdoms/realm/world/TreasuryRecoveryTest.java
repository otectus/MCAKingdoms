package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.PoliticalService;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.core.TestKeys;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.Fiscal;
import dev.otectus.mcakingdoms.realm.model.FiscalModel;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * T1 failing regression -> T2 verification: repros and guards the missing non-capital treasury bug when a culture
 * gains a legacy kingdom government between split settlement enrollments.
 */
class TreasuryRecoveryTest {
    private static final String KINGDOM_KEY = "mcakingdoms:serenum";

    private static SettlementView settlement(UUID id, String name, BlockPos anchor) {
        ResourceLocation kingdom = ResourceLocation.tryParse(KINGDOM_KEY);
        return (SettlementView) Proxy.newProxyInstance(
                SettlementView.class.getClassLoader(),
                new Class<?>[]{SettlementView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "id" -> id;
                    case "dimension" -> TestKeys.overworld();
                    case "anchor" -> anchor;
                    case "radius" -> 32;
                    case "kingdomId" -> kingdom;
                    case "displayName" -> name;
                    case "slug" -> ResourceLocation.tryParse("mcakingdoms:" + name.toLowerCase().replace(' ', '_'));
                    case "biomeAtCreation" -> ResourceLocation.tryParse("minecraft:plains");
                    case "styleId" -> Optional.empty();
                    case "nameLocked", "kingdomLocked" -> false;
                    case "createdGameTime", "lastObservedGameTime", "revision" -> 0L;
                    case "externalRefs" -> Map.of();
                    case "aliases", "assignmentTrace" -> List.of();
                    default -> throw new UnsupportedOperationException("Unstubbed SettlementView method: " + method.getName());
                });
    }

    private static PoliticalService politicsWithGovernments(Map<String, Politics.Government> governments) {
        return new PoliticalService() {
            @Override
            public Politics.Result execute(net.minecraft.server.level.ServerPlayer actor, Politics.Request request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Politics.Page page(net.minecraft.server.level.ServerPlayer viewer, UUID requestId, String kingdom, String tab, int offset) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<Politics.Government> government(String kingdom) {
                return Optional.ofNullable(governments.get(kingdom));
            }

            @Override
            public long revision() {
                return 1L;
            }
        };
    }

    private static Politics.Government governmentAt(String kingdom, UUID capitalId) {
        var constitution = new Politics.Definition(
                1, "constitution", "Crown Charter", List.of("RULER"),
                Set.of(Politics.Permission.APPOINT, Politics.Permission.SEAT, Politics.Permission.RECOGNIZE),
                List.of(), Set.of(), 0L, 4, false, "");
        return new Politics.Government(
                kingdom, capitalId, "crown", constitution, Politics.State.ACTIVE,
                Map.of(), Map.of(), new Politics.Person(UUID.randomUUID(), Politics.Kind.PLAYER), 1L);
    }

    @Test
    void twoFriendSequence_secondTownReceivesActiveTreasuryAndSingleSeed() {
        RealmState s = new RealmState();
        Map<String, Politics.Government> govs = new HashMap<>();
        var politics = Optional.of(politicsWithGovernments(govs));

        UUID settlementA = UUID.fromString("00000000-0000-4000-8000-00000000000a");
        UUID settlementB = UUID.fromString("00000000-0000-4000-8000-00000000000b");
        UUID playerB = UUID.fromString("00000000-0000-4000-8000-0000000000b1");

        // 1. Friend 1 founds Town A before any government exists -> native realm + treasury at A.
        RealmService.enrollOne(null, s, settlement(settlementA, "Oakwood", new BlockPos(0, 64, 0)), politics, true);
        UUID realmAId = s.sovereignty.get(settlementA);
        assertNotNull(realmAId);
        assertTrue(RealmService.treasury(s, realmAId).isPresent(), "Town A should have a native treasury");

        // 2. Friend 1 founds a kingdom government anchored at A.
        govs.put(KINGDOM_KEY, governmentAt(KINGDOM_KEY, settlementA));

        // 3. Friend 2 founds Town B of the same culture -> enrolls under the legacy kingdom realm with capital=A.
        RealmService.enrollOne(null, s, settlement(settlementB, "Riverbend", new BlockPos(500, 64, 500)), politics, true);
        s.validate();
        s = s.copy();
        s.validate();

        UUID realmBId = s.sovereignty.get(settlementB);
        assertNotNull(realmBId);

        // 4. Town B's realm must have a live treasury, no stranded pending seed, and single-seeded funds.
        Optional<Economy.Store> treasuryB = RealmService.treasury(s, realmBId);
        assertTrue(treasuryB.isPresent(), "Town B's realm must have an active treasury so B residents can pay taxes");
        assertNull(s.cursors.get("seed-pending|" + realmBId), "Founding seed must not stay stranded in cursors");
        Currency currencyB = s.currencyOf(realmBId);
        assertEquals(16L, currencyB.value(treasuryB.get().contents), "Founding treasury seed should be applied once");

        // 5. Resident of B registering as taxpayer sees an available treasury.
        FiscalModel.Taxpayer taxpayerB = Fiscal.register(s, realmBId, settlementB, FiscalModel.TaxpayerKind.RESIDENT,
                playerB, "FriendTwo", null, "", s.clock);
        assertTrue(RealmService.treasury(s, taxpayerB.realm).isPresent(),
                "Taxpayer registered in Town B must resolve an active treasury");
    }

    @Test
    void governmentPresentBeforeBothEnrollments_sharedRealmAndSingleTreasury() {
        RealmState s = new RealmState();
        UUID settlementA = UUID.fromString("00000000-0000-4000-8000-00000000003a");
        UUID settlementB = UUID.fromString("00000000-0000-4000-8000-00000000003b");
        var politics = Optional.of(politicsWithGovernments(Map.of(KINGDOM_KEY, governmentAt(KINGDOM_KEY, settlementA))));

        RealmService.enrollOne(null, s, settlement(settlementA, "Capitalia", new BlockPos(0, 64, 0)), politics, true);
        RealmService.enrollOne(null, s, settlement(settlementB, "Eastbrook", new BlockPos(250, 64, 0)), politics, true);
        s.validate();
        s = s.copy();

        UUID realmAId = s.sovereignty.get(settlementA);
        UUID realmBId = s.sovereignty.get(settlementB);
        assertEquals(realmAId, realmBId, "Both towns should share the legacy kingdom realm");
        Optional<Economy.Store> treasury = RealmService.treasury(s, realmBId);
        assertTrue(treasury.isPresent(), "Control case must resolve shared treasury");
        assertEquals(16L, s.currencyOf(realmBId).value(treasury.get().contents));
    }

    @Test
    void reversedDiscoveryOrder_nonCapitalEnrolledBeforeCapitalStillGetsTreasury() {
        RealmState s = new RealmState();
        UUID settlementA = UUID.fromString("00000000-0000-4000-8000-00000000001a");
        UUID settlementB = UUID.fromString("00000000-0000-4000-8000-00000000001b");
        var politics = Optional.of(politicsWithGovernments(Map.of(KINGDOM_KEY, governmentAt(KINGDOM_KEY, settlementA))));

        // Batch 1: B discovered first while government already points capital -> A.
        RealmService.enrollOne(null, s, settlement(settlementB, "Westmarch", new BlockPos(400, 64, 0)), politics, true);
        UUID legacyRealmId = s.sovereignty.get(settlementB);
        assertNotNull(legacyRealmId);
        assertTrue(RealmService.treasury(s, legacyRealmId).isPresent(),
                "Legacy realm must get an active treasury even when non-capital B enrolls before capital A");
        assertNull(s.cursors.get("seed-pending|" + legacyRealmId));

        // Batch 2: Capital A later enrolls into the same legacy realm -> no second treasury seed.
        RealmService.enrollOne(null, s, settlement(settlementA, "Crownhold", new BlockPos(0, 64, 0)), politics, true);
        assertEquals(legacyRealmId, s.sovereignty.get(settlementA));
        List<Economy.Store> treasuries = s.stores.values().stream()
                .filter(st -> st.kind == Economy.StoreKind.TREASURY && legacyRealmId.equals(st.realm) && !st.closed)
                .toList();
        assertEquals(1, treasuries.size(), "Realm must converge to exactly one open treasury");
        assertEquals(16L, s.currencyOf(legacyRealmId).value(treasuries.get(0).contents),
                "Subsequent capital enrollment must not double-grant the founding treasury seed");
    }

    @Test
    void upgradeWorld_newWorldFalse_createsEmptyTreasuryWithoutFreeSeed() {
        RealmState s = new RealmState();
        Map<String, Politics.Government> govs = new HashMap<>();
        var politics = Optional.of(politicsWithGovernments(govs));

        UUID settlementA = UUID.fromString("00000000-0000-4000-8000-00000000002a");
        UUID settlementB = UUID.fromString("00000000-0000-4000-8000-00000000002b");

        RealmService.enrollOne(null, s, settlement(settlementA, "Oldtown", new BlockPos(0, 64, 0)), politics, false);
        govs.put(KINGDOM_KEY, governmentAt(KINGDOM_KEY, settlementA));
        RealmService.enrollOne(null, s, settlement(settlementB, "Newmill", new BlockPos(300, 64, 0)), politics, false);

        UUID realmBId = s.sovereignty.get(settlementB);
        Optional<Economy.Store> treasuryB = RealmService.treasury(s, realmBId);
        assertTrue(treasuryB.isPresent(), "Upgraded world non-capital town must still have a treasury");
        assertEquals(0L, s.currencyOf(realmBId).value(treasuryB.get().contents),
                "newWorld=false must create an empty treasury with zero founding seed");
        assertFalse(s.wasApplied("seed-treasury|" + realmBId));
    }

    @Test
    void emptyValidTreasuryIsReusedAcrossSeatChange_neverDuplicatesOrMovesMoney() {
        RealmState s = new RealmState();
        UUID settlementA = UUID.fromString("00000000-0000-4000-8000-00000000004a");
        UUID settlementB = UUID.fromString("00000000-0000-4000-8000-00000000004b");
        Polity.Realm realm = RealmService.newRealm(s, UUID.randomUUID(), Polity.Origin.NATIVE, "Silverton", KINGDOM_KEY, settlementA);
        realm.settlements.add(settlementA);
        realm.settlements.add(settlementB);
        s.sovereignty.put(settlementA, realm.id);
        s.sovereignty.put(settlementB, realm.id);

        Economy.Store existing = RealmService.storeFor(s, settlementA, realm.id, Economy.StoreKind.TREASURY,
                "minecraft:overworld", 0L, 54, realm.name);
        existing.generation = 7L;
        UUID originalId = existing.id;
        assertEquals(0L, s.currencyOf(realm.id).value(existing.contents), "Treasury starts empty");

        // Seat moves from A to B: existing valid empty treasury at A must be kept with exact UUID and generation.
        realm.capital = settlementB;
        var res = TreasuryResolver.reconcileInTransaction(s, realm.id, id -> Optional.empty());
        assertEquals(TreasuryResolver.Status.VALID, res.status());
        assertEquals(originalId, res.store().id);
        assertEquals(7L, res.store().generation);
        assertEquals(settlementA, res.store().settlement);
        assertEquals(1, s.stores.values().stream().filter(st -> st.kind == Economy.StoreKind.TREASURY && realm.id.equals(st.realm)).count());
    }

    @Test
    void duplicateContradictoryAndClosedWithHistoryAreQuarantinedWithDataPreserved() {
        RealmState s = new RealmState();
        UUID sett = UUID.fromString("00000000-0000-4000-8000-00000000005a");
        Polity.Realm rDup = RealmService.newRealm(s, UUID.randomUUID(), Polity.Origin.NATIVE, "DupTown", KINGDOM_KEY, sett);
        rDup.settlements.add(sett);
        s.sovereignty.put(sett, rDup.id);

        Currency c = s.currencyOf(rDup.id);
        Economy.Store t1 = new Economy.Store();
        t1.id = UUID.randomUUID(); t1.kind = Economy.StoreKind.TREASURY; t1.ownerKind = Economy.OwnerKind.REALM;
        t1.realm = rDup.id; t1.owner = rDup.id; t1.settlement = sett;
        t1.contents.addAll(c.breakdown(10));
        Economy.Store t2 = new Economy.Store();
        t2.id = UUID.randomUUID(); t2.kind = Economy.StoreKind.TREASURY; t2.ownerKind = Economy.OwnerKind.REALM;
        t2.realm = rDup.id; t2.owner = rDup.id; t2.settlement = sett;
        t2.contents.addAll(c.breakdown(5));
        s.stores.put(t1.id, t1);
        s.stores.put(t2.id, t2);

        var dupRes = TreasuryResolver.reconcileInTransaction(s, rDup.id, id -> Optional.empty());
        assertEquals(TreasuryResolver.Status.QUARANTINED, dupRes.status());
        assertTrue(RealmService.treasury(s, rDup.id).isEmpty());
        assertTrue(s.treasuryQuarantines.containsKey(rDup.id));
        assertEquals(10L, c.value(t1.contents), "Quarantine must never delete funds");
        assertEquals(5L, c.value(t2.contents), "Quarantine must never delete funds");

        // Contradictory owner UUID
        Polity.Realm rBadOwner = RealmService.newRealm(s, UUID.randomUUID(), Polity.Origin.NATIVE, "BadOwner", KINGDOM_KEY, null);
        Economy.Store badOwnerStore = new Economy.Store();
        badOwnerStore.id = UUID.randomUUID(); badOwnerStore.kind = Economy.StoreKind.TREASURY; badOwnerStore.ownerKind = Economy.OwnerKind.REALM;
        badOwnerStore.realm = rBadOwner.id; badOwnerStore.owner = UUID.randomUUID();
        badOwnerStore.contents.addAll(c.breakdown(9));
        s.stores.put(badOwnerStore.id, badOwnerStore);
        assertEquals(TreasuryResolver.Status.QUARANTINED, TreasuryResolver.inspect(s, rBadOwner.id).status());
        assertEquals(9L, c.value(badOwnerStore.contents));

        // Closed store with pending unconfirmed transfer
        Polity.Realm rClosedPending = RealmService.newRealm(s, UUID.randomUUID(), Polity.Origin.NATIVE, "ClosedPending", KINGDOM_KEY, sett);
        Economy.Store closedStore = new Economy.Store();
        closedStore.id = UUID.randomUUID(); closedStore.kind = Economy.StoreKind.TREASURY; closedStore.ownerKind = Economy.OwnerKind.REALM;
        closedStore.realm = rClosedPending.id; closedStore.owner = rClosedPending.id; closedStore.closed = true;
        Economy.Unconfirmed u = new Economy.Unconfirmed();
        u.operation = UUID.randomUUID(); u.player = UUID.randomUUID(); u.direction = "DEPOSIT";
        closedStore.unconfirmed.put(u.operation, u);
        s.stores.put(closedStore.id, closedStore);
        assertEquals(TreasuryResolver.Status.QUARANTINED, TreasuryResolver.inspect(s, rClosedPending.id).status());
    }

    @Test
    void storeForCollisionAndBackfillPassAreSafeIdempotentAndRespectInactiveAndConflictingSeeds() {
        RealmState s = new RealmState();
        UUID sharedSett = UUID.fromString("00000000-0000-4000-8000-00000000006a");
        Polity.Realm r1 = RealmService.newRealm(s, UUID.randomUUID(), Polity.Origin.NATIVE, "First", KINGDOM_KEY, sharedSett);
        Polity.Realm r2 = RealmService.newRealm(s, UUID.randomUUID(), Polity.Origin.NATIVE, "Second", KINGDOM_KEY, sharedSett);
        Economy.Store s1 = RealmService.storeFor(s, sharedSett, r1.id, Economy.StoreKind.TREASURY, "minecraft:overworld", 0L, 54, r1.name);
        Economy.Store s2 = RealmService.storeFor(s, sharedSett, r2.id, Economy.StoreKind.TREASURY, "minecraft:overworld", 0L, 54, r2.name);
        assertNotEquals(s1.id, s2.id, "storeFor must never collide across distinct realms on the same settlement");
        assertEquals(r1.id, s1.owner);
        assertEquals(r2.id, s2.owner);

        // Backfill test across repairable proven seed, repairable conflicting seed, no-host pending, and dissolved realm
        RealmState backfill = new RealmState();
        UUID sClean = UUID.fromString("00000000-0000-4000-8000-00000000007a");
        UUID sConflict = UUID.fromString("00000000-0000-4000-8000-00000000007b");
        Polity.Realm rClean = RealmService.newRealm(backfill, UUID.randomUUID(), Polity.Origin.LEGACY_KINGDOM, "Clean", KINGDOM_KEY, sClean);
        rClean.settlements.add(sClean);
        backfill.sovereignty.put(sClean, rClean.id);
        backfill.enrollment.put(sClean, new Polity.Enrollment());
        backfill.markApplied("seed-treasury|" + rClean.id);
        backfill.cursors.put("seed-pending|" + rClean.id, 16L);

        Polity.Realm rConflict = RealmService.newRealm(backfill, UUID.randomUUID(), Polity.Origin.NATIVE, "Conflict", KINGDOM_KEY, sConflict);
        rConflict.settlements.add(sConflict);
        backfill.sovereignty.put(sConflict, rConflict.id);
        backfill.markApplied("seed-treasury|" + rConflict.id);
        backfill.cursors.put("seed-pending|" + rConflict.id, 16L);
        backfill.record(rConflict.id, Economy.LedgerKind.SEED, "prior", "treasury", List.of(), 16L, "mcakingdoms:emerald", null, "prior seed");

        Polity.Realm rNoHost = RealmService.newRealm(backfill, UUID.randomUUID(), Polity.Origin.NATIVE, "NoHost", KINGDOM_KEY, UUID.randomUUID());
        Polity.Realm rDead = RealmService.newRealm(backfill, UUID.randomUUID(), Polity.Origin.NATIVE, "Dissolved", KINGDOM_KEY, UUID.randomUUID());
        rDead.status = Polity.Status.DISSOLVED;

        // Batched backfill (budget 2 per pass -> requires multiple passes)
        TreasuryResolver.backfillPassInCommit(null, backfill, 2, null);
        TreasuryResolver.backfillPassInCommit(null, backfill, 2, null);

        assertEquals(TreasuryResolver.Status.VALID, TreasuryResolver.inspect(backfill, rClean.id).status());
        assertEquals(16L, backfill.currencyOf(rClean.id).value(RealmService.treasury(backfill, rClean.id).orElseThrow().contents));
        assertTrue(backfill.wasApplied("seed-applied|" + rClean.id));

        assertEquals(TreasuryResolver.Status.VALID, TreasuryResolver.inspect(backfill, rConflict.id).status());
        assertEquals(0L, backfill.currencyOf(rConflict.id).value(RealmService.treasury(backfill, rConflict.id).orElseThrow().contents),
                "Conflicting seed history must not receive another free seed");
        assertEquals(16L, backfill.cursors.get("seed-quarantined|" + rConflict.id));

        assertEquals(TreasuryResolver.Status.PENDING_NO_HOST, TreasuryResolver.inspect(backfill, rNoHost.id).status());
        assertEquals(TreasuryResolver.Status.INACTIVE_REALM, TreasuryResolver.inspect(backfill, rDead.id).status());
        assertEquals(Polity.Status.DISSOLVED, rDead.status, "Backfill must never revive a dissolved realm");

        // Re-running after reload makes zero further changes or grants
        RealmState reloaded = backfill.copy();
        assertEquals(0, TreasuryResolver.backfillPassInCommit(null, reloaded, 10, null));
        assertEquals(16L, reloaded.currencyOf(rClean.id).value(RealmService.treasury(reloaded, rClean.id).orElseThrow().contents));
    }
}
