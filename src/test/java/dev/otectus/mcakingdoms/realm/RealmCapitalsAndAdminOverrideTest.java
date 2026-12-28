package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.realm.model.Authority;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.world.RealmService;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Living Realms court synchronization with MCA Capitals, player ruler death protection,
 * Capitals interregnum non-fabrication, orphaned NPC replacement, and persistence of admin overrides.
 */
class RealmCapitalsAndAdminOverrideTest {
    private static RealmState newStateWithRealm(UUID realmId, UUID settlementId) {
        RealmState s = new RealmState();
        s.clock = 5_000L;
        Polity.Realm r = new Polity.Realm();
        r.id = realmId;
        r.name = "Oakvale";
        r.origin = Polity.Origin.NATIVE;
        r.capital = settlementId;
        r.settlements.add(settlementId);
        r.status = Polity.Status.ACTIVE;
        s.realms.put(realmId, r);
        s.sovereignty.put(settlementId, realmId);
        return s;
    }

    private static Society.Person addResident(RealmState s, UUID id, String name, UUID settlementId, Society.PersonStatus status) {
        Society.Person p = new Society.Person();
        p.id = id;
        p.name = name;
        p.settlement = settlementId;
        p.adult = true;
        p.status = status;
        s.people.put(id, p);
        return p;
    }

    @Test
    void capitalsSyncReplacesStaleNpcAndGrantsFullBuildPower() {
        UUID realmId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID ghostNpcId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID capId = UUID.randomUUID();

        RealmState s = newStateWithRealm(realmId, settId);
        Polity.Realm realm = s.realms.get(realmId);
        realm.court.ruler = new Polity.PersonRef(ghostNpcId, false, "Nonexistent NPC");
        realm.court.officials.put(Polity.Role.STEWARD, new Polity.PersonRef(playerId, true, "FounderPlayer"));

        boolean changed = RealmService.syncRealmCourtWithCapitals(s, realm, capId, playerId, true, "FounderPlayer");
        assertTrue(changed);
        assertEquals(capId, realm.capitalsCapitalId);
        assertTrue(realm.capitalsSyncedSovereign);
        assertNotNull(realm.court.ruler);
        assertEquals(playerId, realm.court.ruler.id);
        assertTrue(realm.court.ruler.player);
        assertEquals("FounderPlayer", realm.court.ruler.name);
        assertFalse(realm.court.officials.containsKey(Polity.Role.STEWARD), "Sovereign must not hold duplicate ordinary seat");

        Set<Polity.Power> powers = RealmService.powers(null, s.clock, realm, playerId, settId, id -> id, id -> false, true);
        assertTrue(powers.contains(Polity.Power.BUILD), "Capitals player sovereign must hold Power.BUILD for barracks/armory");
        assertTrue(powers.contains(Polity.Power.GOVERN));
        assertTrue(powers.contains(Polity.Power.APPOINT));
    }

    @Test
    void capitalsInterregnumDoesNotInventNpcDuringMaintainCourt() {
        UUID realmId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID capId = UUID.randomUUID();
        UUID residentId = UUID.randomUUID();

        RealmState s = newStateWithRealm(realmId, settId);
        Polity.Realm realm = s.realms.get(realmId);
        addResident(s, residentId, "VillagerOne", settId, Society.PersonStatus.RESIDENT);
        realm.court.ruler = new Polity.PersonRef(UUID.randomUUID(), false, "Old Sovereign");

        // Capitals enters interregnum (sovereign == null)
        assertTrue(RealmService.syncRealmCourtWithCapitals(s, realm, capId, null, false, ""));
        assertNull(realm.court.ruler);
        assertEquals(capId, realm.capitalsCapitalId);

        // Court upkeep must NOT pick a random villager ruler while Capitals manages the crown
        RealmService.maintainCourt(null, s, realm);
        assertNull(realm.court.ruler, "maintainCourt must not fabricate an NPC ruler during Capitals interregnum");
    }

    @Test
    void playerRulerSurvivesDeathRecordInMaintainCourt() {
        UUID realmId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID npcResidentId = UUID.randomUUID();

        RealmState s = newStateWithRealm(realmId, settId);
        Polity.Realm realm = s.realms.get(realmId);
        addResident(s, playerId, "PlayerKing", settId, Society.PersonStatus.DECEASED);
        addResident(s, npcResidentId, "LivingNpc", settId, Society.PersonStatus.RESIDENT);
        realm.court.ruler = new Polity.PersonRef(playerId, true, "PlayerKing");

        RealmService.maintainCourt(null, s, realm);
        assertNotNull(realm.court.ruler);
        assertEquals(playerId, realm.court.ruler.id, "Player ruler must never be deposed by death record");
        assertTrue(realm.court.ruler.player);
    }

    @Test
    void adminOverridePinsSurviveCapitalsSyncAndMaintainCourt() {
        UUID realmId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID pinnedPlayer = UUID.randomUUID();
        UUID capitalsPlayer = UUID.randomUUID();
        UUID residentId = UUID.randomUUID();
        UUID capId = UUID.randomUUID();

        RealmState s = newStateWithRealm(realmId, settId);
        Polity.Realm realm = s.realms.get(realmId);
        addResident(s, residentId, "ResidentNpc", settId, Society.PersonStatus.RESIDENT);
        realm.court.ruler = new Polity.PersonRef(pinnedPlayer, true, "AdminAssignedKing");
        realm.adminOverride = new Polity.AdminOverride(true, true, UUID.randomUUID(), "Operator", s.clock, "admin pin");

        // Automatic Capitals sync must NOT overwrite pinned sovereign
        RealmService.syncRealmCourtWithCapitals(s, realm, capId, capitalsPlayer, true, "CapitalsClaimant");
        assertEquals(pinnedPlayer, realm.court.ruler.id);
        assertNull(realm.capitalsCapitalId);
        assertFalse(realm.capitalsSyncedSovereign);

        // Admin-vacated crown with rulerPinned=true must stay vacant across maintainCourt
        realm.court.ruler = null;
        RealmService.maintainCourt(null, s, realm);
        assertNull(realm.court.ruler, "Pinned vacancy must not be auto-filled by maintainCourt");
    }

    @Test
    void orphanedOrDeceasedNativeNpcRulerIsReplacedByLivingResident() {
        UUID realmId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID otherSettId = UUID.randomUUID();
        UUID displacedNpcId = UUID.randomUUID();
        UUID livingNpcId = UUID.randomUUID();

        RealmState s = newStateWithRealm(realmId, settId);
        Polity.Realm realm = s.realms.get(realmId);
        // Ruler moved to a different settlement outside this realm
        addResident(s, displacedNpcId, "ForeignNpc", otherSettId, Society.PersonStatus.RESIDENT);
        addResident(s, livingNpcId, "LocalElder", settId, Society.PersonStatus.RESIDENT);
        realm.court.ruler = new Polity.PersonRef(displacedNpcId, false, "ForeignNpc");

        RealmService.maintainCourt(null, s, realm);
        assertNotNull(realm.court.ruler);
        assertEquals(livingNpcId, realm.court.ruler.id, "Non-resident NPC ruler should be replaced by local resident");
    }

    @Test
    void capitalsRemovalPreservesLegitimatePlayerRuler() {
        UUID realmId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID playerId = UUID.randomUUID();
        UUID capId = UUID.randomUUID();

        RealmState s = newStateWithRealm(realmId, settId);
        Polity.Realm realm = s.realms.get(realmId);
        RealmService.syncRealmCourtWithCapitals(s, realm, capId, playerId, true, "QueenAria");
        assertEquals(capId, realm.capitalsCapitalId);

        // Capitals uninstalled or capital stopped governing
        assertTrue(RealmService.syncRealmCourtWithCapitals(s, realm, null, null, false, ""));
        assertNull(realm.capitalsCapitalId);
        assertFalse(realm.capitalsSyncedSovereign);
        assertNotNull(realm.court.ruler);
        assertEquals(playerId, realm.court.ruler.id, "Player ruler must remain sovereign when Capitals is cleared");
        assertTrue(Authority.powersOf(Authority.courtRoles(realm, playerId)).contains(Polity.Power.BUILD));
    }

    @Test
    void unloadedLivingResidentNpcRulerIsPreservedWhileDeceasedIsReplaced() {
        UUID realmId = UUID.randomUUID();
        UUID settId = UUID.randomUUID();
        UUID unloadedRulerId = UUID.randomUUID();
        UUID otherResidentId = UUID.randomUUID();
        UUID deceasedNpcId = UUID.randomUUID();

        RealmState s = newStateWithRealm(realmId, settId);
        Polity.Realm realm = s.realms.get(realmId);
        addResident(s, unloadedRulerId, "ElderUnloaded", settId, Society.PersonStatus.RESIDENT);
        addResident(s, otherResidentId, "SecondResident", settId, Society.PersonStatus.RESIDENT);
        addResident(s, deceasedNpcId, "DeceasedNpc", settId, Society.PersonStatus.DECEASED);
        realm.court.ruler = new Polity.PersonRef(unloadedRulerId, false, "ElderUnloaded");

        // Unloaded living resident present in s.people must NOT be deposed when entity is unloaded (server == null)
        RealmService.maintainCourt(null, s, realm);
        assertNotNull(realm.court.ruler);
        assertEquals(unloadedRulerId, realm.court.ruler.id, "Living resident NPC ruler must survive unloaded chunk upkeep");

        // Provably deceased NPC resident IS replaced by a living local resident
        realm.court.ruler = new Polity.PersonRef(deceasedNpcId, false, "DeceasedNpc");
        RealmService.maintainCourt(null, s, realm);
        assertNotNull(realm.court.ruler);
        assertNotEquals(deceasedNpcId, realm.court.ruler.id, "Deceased NPC ruler must be replaced");
        assertTrue(realm.court.ruler.id.equals(unloadedRulerId) || realm.court.ruler.id.equals(otherResidentId));
    }
}
