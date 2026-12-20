package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies unified read-only A1 authority resolution across legacy governments, dormant/interregnum states,
 * regencies, settlement-scoped offices, NPC vs player holders, Townstead release, and Living Realms states.
 */
class AuthorityResolverTest {
    private static final net.minecraft.resources.ResourceLocation KINGDOM_MADERA =
            net.minecraft.resources.ResourceLocation.tryParse("mcakingdoms:madera");

    private static SettlementView settlement(UUID id, String name, net.minecraft.resources.ResourceLocation kingdomId) {
        return (SettlementView) Proxy.newProxyInstance(
                SettlementView.class.getClassLoader(),
                new Class<?>[]{SettlementView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "id" -> id;
                    case "displayName" -> name;
                    case "kingdomId" -> kingdomId;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static Politics.Definition def(String id, Politics.Permission... perms) {
        return new Politics.Definition(1, "office", id, List.of(), Set.of(perms), List.of(), Set.of(), 720000L, 1, false, "");
    }

    @Test
    void activeLegacySovereignAndLocalStewardScopeAndTreasurySplit() {
        UUID seatA = UUID.randomUUID();
        UUID hostB = UUID.randomUUID();
        UUID kingId = UUID.randomUUID();
        UUID stewardId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();
        UUID realmId = UUID.randomUUID();

        var settlementA = settlement(seatA, "Brookford", KINGDOM_MADERA);
        var settlementB = settlement(hostB, "Alderford", KINGDOM_MADERA);

        Map<String, Politics.Office> offices = new LinkedHashMap<>();
        offices.put(GovernmentActionPolicy.LEADER, new Politics.Office(
                GovernmentActionPolicy.LEADER, def(GovernmentActionPolicy.LEADER, Politics.Permission.values()),
                new Politics.Person(kingId, Politics.Kind.PLAYER), null, kingId, 100L));
        offices.put("mcakingdoms:local_steward@" + seatA, new Politics.Office(
                "mcakingdoms:local_steward", def("mcakingdoms:local_steward", Politics.Permission.RECOGNIZE),
                new Politics.Person(stewardId, Politics.Kind.PLAYER), seatA, kingId, 120L));

        Politics.Government gov = new Politics.Government(
                KINGDOM_MADERA.toString(), seatA, "mcakingdoms:madera_charter",
                def("mcakingdoms:madera_charter"), Politics.State.ACTIVE, offices, Map.of(), null, 5L);

        // Political leader at A, while treasury is hosted independently at B; unlike currencies kept separate.
        var realmsSnap = new OptionalRealmsHook.RealmsAuthoritySnapshot(
                OptionalRealmsHook.ModuleStatus.READY, realmId, "Madera", "LEGACY_KINGDOM", 2,
                kingId, "King", true, true, false, true,
                Set.of("RULER"), Set.of("RULER"), Set.of("FISCAL_POLICY"), true, hostB,
                1,
                List.of(new OptionalRealmsHook.CurrencyBalance("mcakingdoms:emerald", "emerald", 12L),
                        new OptionalRealmsHook.CurrencyBalance("numismatic:bronze", "bronze", 40L)),
                true, false, "mcakingdoms:emerald", 12L);

        var kingAtA = AuthorityResolver.resolveFromData(settlementA, gov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, realmsSnap, kingId);
        assertEquals(AuthorityResolver.ResolutionState.KNOWN, kingAtA.state());
        assertEquals(AuthorityResolver.ActingRole.SOVEREIGN, kingAtA.actingRole());
        assertTrue(kingAtA.viewerHasRealmAuthority());
        assertTrue(kingAtA.viewerHasLocalAuthority());
        assertEquals(seatA, kingAtA.politicalCapital());
        assertEquals(hostB, kingAtA.realms().treasuryHostSettlement());
        assertEquals(2, kingAtA.realms().unpaidByCurrency().size());

        // Local steward appointed at A has local authority at A, NOT realm authority and NOT at B.
        var stewardRealmsAtA = new OptionalRealmsHook.RealmsAuthoritySnapshot(
                OptionalRealmsHook.ModuleStatus.READY, realmId, "Madera", "LEGACY_KINGDOM", 2,
                kingId, "King", true, false, false, true,
                Set.of(), Set.of("QUARTERMASTER"), Set.of("STORE_MANAGE"), true, hostB, 0, List.of(), false, false, "mcakingdoms:emerald", 0L);
        var stewardAtA = AuthorityResolver.resolveFromData(settlementA, gov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, stewardRealmsAtA, stewardId);
        assertEquals(AuthorityResolver.ResolutionState.KNOWN, stewardAtA.state());
        assertEquals(AuthorityResolver.ActingRole.LOCAL_STEWARD, stewardAtA.actingRole());
        assertTrue(stewardAtA.viewerHasLocalAuthority());
        assertFalse(stewardAtA.viewerHasRealmAuthority());

        var stewardRealmsAtB = new OptionalRealmsHook.RealmsAuthoritySnapshot(
                OptionalRealmsHook.ModuleStatus.READY, realmId, "Madera", "LEGACY_KINGDOM", 2,
                kingId, "King", true, false, false, false,
                Set.of(), Set.of(), Set.of(), true, hostB, 0, List.of(), false, false, "mcakingdoms:emerald", 0L);
        var stewardAtB = AuthorityResolver.resolveFromData(settlementB, gov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, stewardRealmsAtB, stewardId);
        assertEquals(AuthorityResolver.ResolutionState.NO_AUTHORITY, stewardAtB.state());
        assertEquals(AuthorityResolver.ActingRole.NONE, stewardAtB.actingRole());
        assertFalse(stewardAtB.viewerHasLocalAuthority());

        // Stranger gets NO_AUTHORITY while still seeing public leader identity.
        var strangerView = AuthorityResolver.resolveFromData(settlementA, gov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, stewardRealmsAtB, strangerId);
        assertEquals(AuthorityResolver.ResolutionState.NO_AUTHORITY, strangerView.state());
        assertNotNull(strangerView.leaderOffice());
        assertEquals(kingId, strangerView.leaderOffice().holderId());
    }

    @Test
    void dormantInterregnumRegencyNpcAndTownsteadRefusal() {
        UUID seatA = UUID.randomUUID();
        UUID kingId = UUID.randomUUID();
        UUID regentId = UUID.randomUUID();
        var settlementA = settlement(seatA, "Brookford", KINGDOM_MADERA);

        Map<String, Politics.Office> offices = new LinkedHashMap<>();
        offices.put(GovernmentActionPolicy.LEADER, new Politics.Office(
                GovernmentActionPolicy.LEADER, def(GovernmentActionPolicy.LEADER),
                new Politics.Person(kingId, Politics.Kind.PLAYER), null, kingId, 100L));

        Politics.Government dormant = new Politics.Government(
                KINGDOM_MADERA.toString(), seatA, "mcakingdoms:madera_charter",
                def("mcakingdoms:madera_charter"), Politics.State.DORMANT, offices, Map.of(), null, 5L);

        // Dormant preserves settlement link without granting leader authority, even with Living Realms ABSENT.
        var dormantView = AuthorityResolver.resolveFromData(settlementA, dormant, false, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, OptionalRealmsHook.RealmsAuthoritySnapshot.absent(), kingId);
        assertEquals(AuthorityResolver.ResolutionState.NO_AUTHORITY, dormantView.state());
        assertTrue(dormantView.hasSettlement());
        assertTrue(dormantView.governmentDormant());
        assertEquals(AuthorityResolver.ActingRole.NONE, dormantView.actingRole());
        assertNull(dormantView.leaderOffice());

        // Active leader STILL works when Living Realms is physically ABSENT or UNAVAILABLE.
        Politics.Government active = new Politics.Government(
                KINGDOM_MADERA.toString(), seatA, "mcakingdoms:madera_charter",
                def("mcakingdoms:madera_charter"), Politics.State.ACTIVE, offices, Map.of(), null, 6L);
        var noRealms = AuthorityResolver.resolveFromData(settlementA, active, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, OptionalRealmsHook.RealmsAuthoritySnapshot.absent(), kingId);
        assertEquals(AuthorityResolver.ResolutionState.KNOWN, noRealms.state());
        assertEquals(AuthorityResolver.ActingRole.SOVEREIGN, noRealms.actingRole());

        // Interregnum + active vs expired regency.
        Politics.Government interregnum = new Politics.Government(
                KINGDOM_MADERA.toString(), seatA, "mcakingdoms:madera_charter",
                def("mcakingdoms:madera_charter"), Politics.State.INTERREGNUM, Map.of(), Map.of(), null, 7L);
        PoliticalTransition.Regency regency = new PoliticalTransition.Regency(
                UUID.randomUUID(), KINGDOM_MADERA.toString(), new Politics.Person(regentId, Politics.Kind.PLAYER),
                Set.of(Politics.Permission.APPOINT), null, 100L, 500L, true, 7L);

        var activeRegent = AuthorityResolver.resolveFromData(settlementA, interregnum, true, regency, 499L, false, "",
                true, k -> true, id -> id, UUID::toString, OptionalRealmsHook.RealmsAuthoritySnapshot.absent(), regentId);
        assertEquals(AuthorityResolver.ActingRole.REGENT, activeRegent.actingRole());
        assertTrue(activeRegent.viewerIsRegent());

        var expiredRegent = AuthorityResolver.resolveFromData(settlementA, interregnum, true, regency, 500L, false, "",
                true, k -> true, id -> id, UUID::toString, OptionalRealmsHook.RealmsAuthoritySnapshot.absent(), regentId);
        assertEquals(AuthorityResolver.ActingRole.NONE, expiredRegent.actingRole());
        assertFalse(expiredRegent.viewerIsRegent());

        // NPC holder grants zero player authority even if UUID queried directly.
        Map<String, Politics.Office> npcOffices = Map.of(
                GovernmentActionPolicy.LEADER, new Politics.Office(
                        GovernmentActionPolicy.LEADER, def(GovernmentActionPolicy.LEADER),
                        new Politics.Person(kingId, Politics.Kind.NPC), null, kingId, 100L));
        Politics.Government npcGov = new Politics.Government(
                KINGDOM_MADERA.toString(), seatA, "mcakingdoms:madera_charter",
                def("mcakingdoms:madera_charter"), Politics.State.ACTIVE, npcOffices, Map.of(), null, 8L);
        var npcHolder = AuthorityResolver.resolveFromData(settlementA, npcGov, true, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, OptionalRealmsHook.RealmsAuthoritySnapshot.absent(), kingId);
        assertEquals(AuthorityResolver.ActingRole.NONE, npcHolder.actingRole());
        assertFalse(npcHolder.viewerHasLocalAuthority());
        assertFalse(npcHolder.viewerHasRealmAuthority());

        // Townstead release suppresses local steward authority cleanly.
        Map<String, Politics.Office> localOnly = Map.of(
                "mcakingdoms:local_steward@" + seatA, new Politics.Office(
                        "mcakingdoms:local_steward", def("mcakingdoms:local_steward", Politics.Permission.RECOGNIZE),
                        new Politics.Person(regentId, Politics.Kind.PLAYER), seatA, kingId, 120L));
        Politics.Government townGov = new Politics.Government(
                KINGDOM_MADERA.toString(), seatA, "mcakingdoms:madera_charter",
                def("mcakingdoms:madera_charter"), Politics.State.ACTIVE, localOnly, Map.of(), null, 9L);
        var released = AuthorityResolver.resolveFromData(settlementA, townGov, true, null, 200L, true, "Townstead",
                true, k -> true, id -> id, UUID::toString, OptionalRealmsHook.RealmsAuthoritySnapshot.absent(), regentId);
        assertEquals(AuthorityResolver.ResolutionState.NO_AUTHORITY, released.state());
        assertTrue(released.externalLocalOwner());
        assertFalse(released.viewerHasLocalAuthority());
    }

    @Test
    void twoTownsSharingCultureAndUnavailableStores() {
        UUID townA = UUID.randomUUID();
        UUID townB = UUID.randomUUID();
        UUID rulerA = UUID.randomUUID();

        var viewA = settlement(townA, "Oakvale", KINGDOM_MADERA);
        var viewB = settlement(townB, "Pineford", KINGDOM_MADERA);

        // Native single-town ruler at Oakvale is LEADER -> independent town head.
        var nativeRealmsA = new OptionalRealmsHook.RealmsAuthoritySnapshot(
                OptionalRealmsHook.ModuleStatus.READY, UUID.randomUUID(), "Oakvale", "NATIVE", 1,
                rulerA, "Alex", true, true, false, true,
                Set.of("RULER"), Set.of("RULER"), Set.of("FISCAL_POLICY"), true, townA, 0, List.of(), false, false, "mcakingdoms:emerald", 0L);
        var atA = AuthorityResolver.resolveFromData(viewA, null, false, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, nativeRealmsA, rulerA);
        assertEquals(AuthorityResolver.ActingRole.LEADER, atA.actingRole());

        // Same culture at Pineford, independent polity where rulerA holds no role.
        var nativeRealmsB = new OptionalRealmsHook.RealmsAuthoritySnapshot(
                OptionalRealmsHook.ModuleStatus.READY, UUID.randomUUID(), "Pineford", "NATIVE", 1,
                UUID.randomUUID(), "Beth", false, false, false, false,
                Set.of(), Set.of(), Set.of(), true, townB, 0, List.of(), false, false, "mcakingdoms:emerald", 0L);
        var atB = AuthorityResolver.resolveFromData(viewB, null, false, null, 200L, false, "",
                true, k -> true, id -> id, UUID::toString, nativeRealmsB, rulerA);
        assertEquals(AuthorityResolver.ResolutionState.NO_AUTHORITY, atB.state());
        assertEquals(AuthorityResolver.ActingRole.NONE, atB.actingRole());

        // Null settlement + unavailable politics & unavailable realms -> UNAVAILABLE.
        var unavail = AuthorityResolver.resolveFromData(null, null, false, null, 200L, false, "",
                false, k -> true, id -> id, UUID::toString, OptionalRealmsHook.RealmsAuthoritySnapshot.unavailable(), rulerA);
        assertEquals(AuthorityResolver.ResolutionState.UNAVAILABLE, unavail.state());
        assertEquals(OptionalRealmsHook.ModuleStatus.UNAVAILABLE, unavail.realms().status());
    }
}
