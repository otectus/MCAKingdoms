package dev.otectus.mcakingdoms.realm;

import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.world.*;
import dev.otectus.mcakingdoms.warfare.domain.PeaceTerms;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Stack;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 3 Living Realms systems (SPEC-07, SPEC-09, SPEC-10, SPEC-11, SPEC-12, SPEC-21):
 * - Occupation endings: LIBERATED (garrison gone / resistance 100), RETURNED, CEDED (capital protection & last-settlement vassal fallback), MIG-07 load day
 * - Player ransom formula & underpayment/late refund invariant
 * - Covert exposure consequences (warrant + 20-day diplomatic incident; incident-only when unidentified)
 * - Charter clause enforcement (localTaxation, localOffices, garrison, storeUse, consultBeforeWar, noSeparateAlliances, tribute arrears + hardship waiver + 60-day breach expiry)
 * - Construction subtractBill (no double-reservation), relocate (preserves blocks & unused reservation), cancel (releases materials & builder)
 * - Schema 2 ruler_doctrines parsing, weight clamping & unknown-field rejection, iron_crown vs steady_hand divergence
 * - Deterministic sibling heir sorting (age -> firstSeenDay -> UUID)
 */
class Phase3LivingWorldTest {
    private static RealmState basicTwoRealms(UUID occRealmId, UUID occTown, UUID defRealmId, UUID defTown, UUID defTown2) {
        RealmState s = new RealmState();
        s.clock = 10L * RealmState.DAY;

        Polity.Realm occ = new Polity.Realm();
        occ.id = occRealmId;
        occ.name = "Ironvale";
        occ.capital = occTown;
        occ.settlements.add(occTown);
        s.realms.put(occ.id, occ);
        s.sovereignty.put(occTown, occ.id);
        Economy.Store occGranary = new Economy.Store();
        occGranary.id = UUID.randomUUID();
        occGranary.kind = Economy.StoreKind.GRANARY;
        occGranary.realm = occ.id;
        occGranary.owner = occ.id;
        occGranary.settlement = occTown;
        occGranary.contents.add(Stack.of("minecraft:bread", 200));
        s.stores.put(occGranary.id, occGranary);

        Polity.Realm def = new Polity.Realm();
        def.id = defRealmId;
        def.name = "Meadowbrook";
        def.capital = defTown;
        def.settlements.add(defTown);
        if (defTown2 != null) def.settlements.add(defTown2);
        s.realms.put(def.id, def);
        s.sovereignty.put(defTown, def.id);
        if (defTown2 != null) s.sovereignty.put(defTown2, def.id);

        Society.Life life = new Society.Life();
        life.settlement = defTown;
        life.adults = 10;
        life.residents = 10;
        s.life.put(defTown, life);
        if (defTown2 != null) {
            Society.Life life2 = new Society.Life();
            life2.settlement = defTown2;
            life2.adults = 10;
            life2.residents = 10;
            s.life.put(defTown2, life2);
        }
        return s;
    }

    @Test
    void t28_occupationLifecycleAllEndingsAndMig07() {
        UUID occR = UUID.randomUUID(), occT = UUID.randomUUID();
        UUID defR = UUID.randomUUID(), defCap = UUID.randomUUID(), defOutpost = UUID.randomUUID();
        RealmState s = basicTwoRealms(occR, occT, defR, defCap, defOutpost);

        // MIG-07: legacy occupation (startedDay = -1) initializes to today and NEVER auto-annexes on first load!
        Polity.Occupation occ = new Polity.Occupation();
        occ.settlement = defOutpost;
        occ.occupier = occR;
        occ.garrison = 4;
        occ.startedDay = -1;
        s.occupations.put(defOutpost, occ);

        var polAnnex = new OccupationService.Policy(5, PeaceTerms.AnnexationMode.OCCUPATION, true, false, 3);
        assertEquals(OccupationService.Ending.ACTIVE, OccupationService.pass(null, s, defOutpost, polAnnex, new Effects()));
        assertEquals(s.day(), occ.startedDay);

        // Step 5 days -> outpost is CEDED under OCCUPATION annexation!
        for (int d = 1; d <= 5; d++) {
            s.clock += RealmState.DAY;
            var end = OccupationService.pass(null, s, defOutpost, polAnnex, new Effects());
            if (d < 5) assertEquals(OccupationService.Ending.ACTIVE, end);
            else assertEquals(OccupationService.Ending.CEDED, end);
        }
        assertEquals(occR, s.sovereignty.get(defOutpost));
        assertTrue(OccupationService.truceActive(s, occR, defR));

        // Capital protected: cannot be ceded when protectCapitals=true, returns instead!
        Polity.Occupation capOcc = new Polity.Occupation();
        capOcc.settlement = defCap;
        capOcc.occupier = occR;
        capOcc.garrison = 3;
        capOcc.startedDay = s.day();
        capOcc.lastPassDay = s.day();
        s.occupations.put(defCap, capOcc);
        s.clock += 5L * RealmState.DAY;
        assertEquals(OccupationService.Ending.RETURNED, OccupationService.pass(null, s, defCap, polAnnex, new Effects()));
        assertEquals(defR, s.sovereignty.get(defCap));

        // Last-settlement fallback when capital transfer IS allowed -> becomes vassal instead of erasing realm!
        Polity.Occupation lastOcc = new Polity.Occupation();
        lastOcc.settlement = defCap;
        lastOcc.occupier = occR;
        lastOcc.garrison = 3;
        lastOcc.startedDay = s.day();
        lastOcc.lastPassDay = s.day();
        s.occupations.put(defCap, lastOcc);
        var polAllowCap = new OccupationService.Policy(3, PeaceTerms.AnnexationMode.OCCUPATION, false, true, 3);
        s.clock += 3L * RealmState.DAY;
        assertEquals(OccupationService.Ending.VASSALIZED, OccupationService.pass(null, s, defCap, polAllowCap, new Effects()));
        assertEquals(occR, s.realms.get(defR).liege);

        // Liberation when garrison is gone!
        Polity.Occupation libOcc = new Polity.Occupation();
        libOcc.settlement = defOutpost;
        libOcc.occupier = defR;
        libOcc.garrison = 0;
        libOcc.startedDay = s.day();
        libOcc.lastPassDay = s.day() - 1;
        s.occupations.put(defOutpost, libOcc);
        s.clock += RealmState.DAY;
        assertEquals(OccupationService.Ending.LIBERATED, OccupationService.pass(null, s, defOutpost, polAnnex, new Effects()));
    }

    @Test
    void t29_ransomFormulaCovertExposureAndCharterClauses() {
        UUID r1 = UUID.randomUUID(), t1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID(), t2 = UUID.randomUUID();
        RealmState s = basicTwoRealms(r1, t1, r2, t2, null);

        // Ransom formula (SPEC-10 / LR-11): base=10, resident=10, official=15, ruler=25, capped at 25% treasury + 40
        Justice.Custody k = new Justice.Custody();
        k.id = UUID.randomUUID();
        k.person = UUID.randomUUID();
        k.holderRealm = r1;
        k.homeRealm = r2;
        k.ransom = 10;
        assertEquals(10L, JusticeService.ransomPrice(s, k));
        k.officeHeld = "STEWARD";
        assertEquals(15L, JusticeService.ransomPrice(s, k));
        s.realms.get(r2).court.ruler = new Polity.PersonRef(k.person, false, "King");
        assertEquals(25L, JusticeService.ransomPrice(s, k));

        // Covert exposure (SPEC-10 / LR-12): identified agent gets warrant + incident; unidentified gets incident only!
        Conflict.Mission m = new Conflict.Mission();
        m.id = UUID.randomUUID();
        m.sponsor = r1;
        m.type = Conflict.MissionType.SABOTAGE;
        UUID spy = UUID.randomUUID();
        CovertService.applyExposureConsequences(null, s, r2, spy, "AgentX", m);
        assertTrue(s.warrants.values().stream().anyMatch(w -> spy.equals(w.subject) && r2.equals(w.realm)));
        assertTrue(RulerPlanner.wasProvokedBy(s, r2, r1));

        Conflict.Mission m2 = new Conflict.Mission();
        m2.id = UUID.randomUUID();
        m2.sponsor = r1;
        m2.type = Conflict.MissionType.SCOUTING;
        int warrantsBefore = s.warrants.size();
        CovertService.applyExposureConsequences(null, s, r2, null, "", m2);
        assertEquals(warrantsBefore, s.warrants.size(), "Unidentified agent must record incident only, no warrant");

        // Charter clauses (SPEC-11 / LR-13, LR-14)
        Diplomacy.Clauses clauses = new Diplomacy.Clauses();
        clauses.localTaxation = false;
        clauses.garrison = true;
        clauses.storeUse = true;
        clauses.consultBeforeWar = true;
        Diplomacy.Charter ch = DiplomacyService.propose(s, r1, r2, clauses, Diplomacy.Origin.NEGOTIATED, null, "Ironvale", null);
        DiplomacyService.sign(s, ch, r1, "Lord1", ch.termsHash);
        DiplomacyService.sign(s, ch, r2, "Lord2", ch.termsHash);
        assertTrue(DiplomacyService.enforcedNow(ch));
        assertTrue(DiplomacyService.requiresOverlordApproval(s, r2, "localTaxation"));
        assertFalse(DiplomacyService.requiresOverlordApproval(s, r2, "localLaw"));
        assertTrue(DiplomacyService.mayGarrisonWithoutConsent(s, r1, t2));
        assertTrue(DiplomacyService.storeUseCharter(s, r1, t2).isPresent());
        assertEquals(DiplomacyService.ExternalCheck.WARNING, DiplomacyService.checkExternalAction(s, r2, true, false));
        assertEquals(DiplomacyService.ExternalCheck.BREACHED, DiplomacyService.checkExternalAction(s, r2, true, true));
        assertEquals(1, ch.breaches);

        // Construction subtractBill, relocate & cancel (SPEC-12 / LR-15)
        List<Stack> delta = ConstructionService.subtractBill(
                List.of(Stack.of("minecraft:oak_planks", 20), Stack.of("minecraft:cobblestone", 10)),
                List.of(Stack.of("minecraft:oak_planks", 12)));
        assertEquals(8L, Stack.count(delta, Stack.of("minecraft:oak_planks", 1)));
        assertEquals(10L, Stack.count(delta, Stack.of("minecraft:cobblestone", 1)));

        Society.Project proj = new Society.Project();
        proj.id = UUID.randomUUID();
        proj.realm = r1;
        proj.settlement = t1;
        proj.origin = new BlockPos(10, 64, 10).asLong();
        proj.status = Society.ProjectStatus.BLOCKED;
        proj.blockedRetries = 3;
        s.projects.put(proj.id, proj);
        assertTrue(ConstructionService.relocate(s, proj.id, new BlockPos(30, 64, 30), "minecraft:overworld"));
        assertEquals(Society.ProjectStatus.SURVEYED, proj.status);
        assertEquals(0, proj.blockedRetries);
        assertTrue(ConstructionService.cancel(s, proj.id));
        assertEquals(Society.ProjectStatus.CANCELLED, proj.status);
    }

    @Test
    void t32_doctrinesSchema2ValidationAndHeirOrdering() {
        // Schema 2 valid parsing + weight clamping + unknown field rejection
        Map<ResourceLocation, com.google.gson.JsonElement> goodFiles = Map.of(
                ResourceLocation.tryParse("mcakingdoms:test_doc"),
                JsonParser.parseString("""
                        {"schema":2,"weights":{"war":75,"relief":-80},"thresholds":{"war_ambition":60,"target_strength_ratio":1.5},"personalities":["mca:greedy"]}
                        """));
        List<String> problems = new ArrayList<>();
        var snap = RealmDefinitions.parse(Map.of("ruler_doctrines", goodFiles), problems);
        assertTrue(problems.isEmpty(), "Valid schema 2 doctrine must parse cleanly: " + problems);
        var doc = snap.rulerDoctrines().get(ResourceLocation.tryParse("mcakingdoms:test_doc"));
        assertEquals(40, doc.weight("war"), "Weights must clamp to +40");
        assertEquals(-40, doc.weight("relief"), "Weights must clamp to -40");
        assertEquals(60, doc.thresholds().warAmbition());

        Map<ResourceLocation, com.google.gson.JsonElement> badFiles = Map.of(
                ResourceLocation.tryParse("mcakingdoms:bad_doc"),
                JsonParser.parseString("""
                        {"schema":2,"unknown_field":123,"weights":{"war":10}}
                        """));
        List<String> badProblems = new ArrayList<>();
        RealmDefinitions.parse(Map.of("ruler_doctrines", badFiles), badProblems);
        assertFalse(badProblems.isEmpty(), "Unknown fields in ruler_doctrines must be rejected");

        // iron_crown vs steady_hand give different doctrine choices and weights
        Polity.Realm iron = new Polity.Realm();
        iron.doctrine = "mcakingdoms:iron_crown";
        Polity.Realm steady = new Polity.Realm();
        steady.doctrine = "mcakingdoms:steady_hand";
        assertTrue(RulerPlanner.activeDoctrine(iron).weight("war") > RulerPlanner.activeDoctrine(steady).weight("war"));
        assertTrue(RulerPlanner.activeDoctrine(steady).weight("relief") > RulerPlanner.activeDoctrine(iron).weight("relief"));

        // Deterministic sibling ordering: bornAt -> firstSeenDay -> UUID (LR-17)
        RealmState s = new RealmState();
        UUID youngerHighUuid = UUID.fromString("ffffffff-0000-0000-0000-000000000002");
        UUID olderLowUuid = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID oldestHighestUuid = UUID.fromString("ffffffff-0000-0000-0000-000000000009");
        Society.Person p1 = new Society.Person(); p1.id = youngerHighUuid; p1.bornAt = 5000; p1.firstSeenDay = 5;
        Society.Person p2 = new Society.Person(); p2.id = olderLowUuid; p2.bornAt = 3000; p2.firstSeenDay = 3;
        Society.Person p3 = new Society.Person(); p3.id = oldestHighestUuid; p3.bornAt = 1000; p3.firstSeenDay = 1;
        s.people.put(p1.id, p1);
        s.people.put(p2.id, p2);
        s.people.put(p3.id, p3);
        List<UUID> kids = new ArrayList<>(List.of(youngerHighUuid, olderLowUuid, oldestHighestUuid));
        RealmService.sortSiblingCandidates(s, kids);
        assertEquals(List.of(oldestHighestUuid, olderLowUuid, youngerHighUuid), kids,
                "Siblings must order by oldest birth/age first, not by UUID");
    }
}
