package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.politics.PoliticalService;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy;
import dev.otectus.mcakingdoms.realm.model.Authority;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies A1 settlement-scope, holder-kind, definition, dormancy and regency rules in {@link RealmService}
 * and {@link Authority}.
 */
class RealmAuthorityScopeTest {
    private static Politics.Definition def(String id) {
        return new Politics.Definition(1, "office", id, List.of(), Set.of(Politics.Permission.RECOGNIZE), List.of(), Set.of(), 720000L, 1, false, "");
    }

    private static PoliticalService service(
            Politics.Government gov,
            PoliticalTransition.Regency reg,
            Set<String> availableDefs) {
        return new PoliticalService() {
            @Override public Politics.Result execute(ServerPlayer actor, Politics.Request request) {
                throw new UnsupportedOperationException();
            }
            @Override public Politics.Page page(ServerPlayer viewer, UUID requestId, String kingdom, String tab, int offset) {
                throw new UnsupportedOperationException();
            }
            @Override public Optional<Politics.Government> government(String kingdom) {
                return gov != null && gov.kingdom().equals(kingdom) ? Optional.of(gov) : Optional.empty();
            }
            @Override public Optional<PoliticalTransition.Regency> regency(String kingdom) {
                return reg != null && reg.kingdom().equals(kingdom) ? Optional.of(reg) : Optional.empty();
            }
            @Override public boolean isProfileAvailable(String definitionId) {
                return availableDefs.contains(definitionId);
            }
            @Override public long revision() { return 1L; }
        };
    }

    @Test
    void localStewardIsQuartermasterAndNeverAuthorizesRealmPolicyOrOtherTown() {
        assertEquals(Polity.Role.QUARTERMASTER, Authority.legacyRole("mcakingdoms:local_steward"));
        assertEquals(Polity.Role.STEWARD, Authority.legacyRole("mcakingdoms:chancellor"));
        assertFalse(Authority.powers(Polity.Role.QUARTERMASTER).contains(Polity.Power.FISCAL_POLICY));
        assertFalse(Authority.powers(Polity.Role.QUARTERMASTER).contains(Polity.Power.APPROPRIATE));

        UUID seatA = UUID.randomUUID();
        UUID townB = UUID.randomUUID();
        UUID stewardPlayer = UUID.randomUUID();
        UUID chancellorPlayer = UUID.randomUUID();

        Polity.Realm realm = new Polity.Realm();
        realm.id = UUID.randomUUID();
        realm.origin = Polity.Origin.LEGACY_KINGDOM;
        realm.status = Polity.Status.ACTIVE;
        realm.legacyKingdom = "mcakingdoms:madera";
        realm.capital = seatA;
        realm.settlements.addAll(List.of(seatA, townB));

        Map<String, Politics.Office> offices = new LinkedHashMap<>();
        offices.put("mcakingdoms:local_steward@" + seatA, new Politics.Office(
                "mcakingdoms:local_steward", def("mcakingdoms:local_steward"),
                new Politics.Person(stewardPlayer, Politics.Kind.PLAYER), seatA, stewardPlayer, 10L));
        offices.put("mcakingdoms:chancellor", new Politics.Office(
                "mcakingdoms:chancellor", def("mcakingdoms:chancellor"),
                new Politics.Person(chancellorPlayer, Politics.Kind.PLAYER), null, chancellorPlayer, 10L));

        Politics.Government gov = new Politics.Government(
                "mcakingdoms:madera", seatA, "mcakingdoms:madera_charter", def("mcakingdoms:madera_charter"),
                Politics.State.ACTIVE, offices, Map.of(), null, 1L);
        PoliticalService pol = service(gov, null, Set.of("mcakingdoms:madera_charter", "mcakingdoms:local_steward", "mcakingdoms:chancellor"));

        // Local steward: empty at realm-wide scope & empty at town B; only QUARTERMASTER / STORE_MANAGE at A.
        assertTrue(RealmService.powers(pol, 100L, realm, stewardPlayer, null, id -> id, id -> false, true).isEmpty());
        assertTrue(RealmService.powers(pol, 100L, realm, stewardPlayer, townB, id -> id, id -> false, true).isEmpty());
        var powersAtA = RealmService.powers(pol, 100L, realm, stewardPlayer, seatA, id -> id, id -> false, true);
        assertTrue(powersAtA.contains(Polity.Power.STORE_MANAGE));
        assertFalse(powersAtA.contains(Polity.Power.FISCAL_POLICY));
        assertFalse(powersAtA.contains(Polity.Power.VASSALAGE));

        // Even if custom datapack mapped a settlement-scoped office to RULER/STEWARD, local scope strips policy powers.
        Map<String, Politics.Office> customScopedLeader = Map.of("mcakingdoms:chancellor@" + seatA,
                new Politics.Office("mcakingdoms:chancellor", def("mcakingdoms:chancellor"),
                        new Politics.Person(stewardPlayer, Politics.Kind.PLAYER), seatA, stewardPlayer, 10L));
        Politics.Government customGov = new Politics.Government(
                "mcakingdoms:madera", seatA, "mcakingdoms:madera_charter", def("mcakingdoms:madera_charter"),
                Politics.State.ACTIVE, customScopedLeader, Map.of(), null, 2L);
        PoliticalService customPol = service(customGov, null, Set.of("mcakingdoms:madera_charter", "mcakingdoms:chancellor"));
        var capped = RealmService.powers(customPol, 100L, realm, stewardPlayer, seatA, id -> id, id -> false, true);
        assertTrue(capped.contains(Polity.Power.STORE_MANAGE));
        assertFalse(capped.contains(Polity.Power.FISCAL_POLICY));
        assertFalse(capped.contains(Polity.Power.APPROPRIATE));

        // Kingdom-wide chancellor retains realm-wide FISCAL_POLICY.
        assertTrue(RealmService.powers(pol, 100L, realm, chancellorPlayer, null, id -> id, id -> false, true)
                .contains(Polity.Power.FISCAL_POLICY));

        // Townstead external refusal suppresses settlement-scoped powers at seatA.
        assertTrue(RealmService.powers(pol, 100L, realm, stewardPlayer, seatA, id -> id, seatA::equals, true).isEmpty());
    }

    @Test
    void enforcesDormantStateMissingDefinitionRegencyExpiryAndNpcKind() {
        UUID seatA = UUID.randomUUID();
        UUID playerActor = UUID.randomUUID();
        UUID npcId = UUID.randomUUID();
        UUID regentId = UUID.randomUUID();

        Polity.Realm realm = new Polity.Realm();
        realm.id = UUID.randomUUID();
        realm.origin = Polity.Origin.LEGACY_KINGDOM;
        realm.status = Polity.Status.ACTIVE;
        realm.legacyKingdom = "mcakingdoms:serenum";
        realm.capital = seatA;
        realm.settlements.add(seatA);

        Map<String, Politics.Office> offices = new LinkedHashMap<>();
        offices.put(GovernmentActionPolicy.LEADER, new Politics.Office(
                GovernmentActionPolicy.LEADER, def(GovernmentActionPolicy.LEADER),
                new Politics.Person(playerActor, Politics.Kind.PLAYER), null, playerActor, 10L));
        offices.put("mcakingdoms:chancellor", new Politics.Office(
                "mcakingdoms:chancellor", def("mcakingdoms:chancellor"),
                new Politics.Person(npcId, Politics.Kind.NPC), null, playerActor, 10L));

        Politics.Government dormant = new Politics.Government(
                "mcakingdoms:serenum", seatA, "mcakingdoms:serenum_charter", def("mcakingdoms:serenum_charter"),
                Politics.State.DORMANT, offices, Map.of(), null, 1L);
        PoliticalService dormantPol = service(dormant, null, Set.of("mcakingdoms:serenum_charter", GovernmentActionPolicy.LEADER));
        assertTrue(RealmService.roles(dormantPol, 100L, realm, playerActor, seatA, id -> id, id -> false, true).isEmpty());

        Politics.Government active = new Politics.Government(
                "mcakingdoms:serenum", seatA, "mcakingdoms:serenum_charter", def("mcakingdoms:serenum_charter"),
                Politics.State.ACTIVE, offices, Map.of(), null, 2L);
        // Unavailable profile disables authority cleanly.
        PoliticalService unloadedProfile = service(active, null, Set.of(GovernmentActionPolicy.LEADER));
        assertTrue(RealmService.roles(unloadedProfile, 100L, realm, playerActor, null, id -> id, id -> false, true).isEmpty());

        // NPC officeholder rejected for player authorization (requirePlayerKind = true), kept when querying NPC roles (false).
        PoliticalService loaded = service(active, null, Set.of("mcakingdoms:serenum_charter", GovernmentActionPolicy.LEADER, "mcakingdoms:chancellor"));
        assertTrue(RealmService.roles(loaded, 100L, realm, npcId, null, id -> id, id -> false, true).isEmpty());
        assertTrue(RealmService.roles(loaded, 100L, realm, npcId, null, id -> id, id -> false, false).contains(Polity.Role.STEWARD));

        // Active vs expired regency in INTERREGNUM.
        Politics.Government interregnum = new Politics.Government(
                "mcakingdoms:serenum", seatA, "mcakingdoms:serenum_charter", def("mcakingdoms:serenum_charter"),
                Politics.State.INTERREGNUM, Map.of(), Map.of(), null, 3L);
        PoliticalTransition.Regency regency = new PoliticalTransition.Regency(
                UUID.randomUUID(), "mcakingdoms:serenum", new Politics.Person(regentId, Politics.Kind.PLAYER),
                Set.of(Politics.Permission.APPOINT), null, 50L, 400L, true, 3L);
        PoliticalService regPol = service(interregnum, regency, Set.of("mcakingdoms:serenum_charter"));
        assertTrue(RealmService.roles(regPol, 399L, realm, regentId, null, id -> id, id -> false, true).contains(Polity.Role.REGENT));
        assertTrue(RealmService.roles(regPol, 400L, realm, regentId, null, id -> id, id -> false, true).isEmpty());
    }
}
