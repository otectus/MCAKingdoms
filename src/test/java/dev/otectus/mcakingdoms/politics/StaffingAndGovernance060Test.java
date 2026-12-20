package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.politics.Politics.*;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.Target;
import dev.otectus.mcakingdoms.testsupport.MemoryResources;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit coverage for 0.6.0 staffing, offers, local offices, constitutional amendments, public concerns,
 * agreement drafts, limited assignments, deterministic NPC willingness, and PoliticalSavedData v1 -> v2 migration.
 */
class StaffingAndGovernance060Test {
    private static final UUID RULER = UUID.fromString("00000000-0000-0000-0000-00000000001a");
    private static final UUID MINISTER = UUID.fromString("00000000-0000-0000-0000-00000000001b");
    private static final UUID STRANGER = UUID.fromString("00000000-0000-0000-0000-00000000001c");
    private static final Definition OFFICE = new Definition(1, "office", "politics.mcakingdoms.office", List.of(),
            Set.of(Permission.APPOINT, Permission.DELEGATE), List.of(), Set.of(), 0, 2, true, "");
    private static final Definition CONSTITUTION = new Definition(1, "government", "politics.mcakingdoms.charter",
            List.of(GovernmentActionPolicy.LEADER, "mcakingdoms:chancellor", "mcakingdoms:envoy",
                    GovernmentActionPolicy.REGISTRAR, GovernmentActionPolicy.WORKS_REEVE, GovernmentActionPolicy.COMMONS_SPEAKER),
            Set.of(), List.of(), Set.of(), 0, 2, true, "");

    private static Government activeGov() {
        Map<String, Office> held = new LinkedHashMap<>();
        held.put(GovernmentActionPolicy.LEADER, new Office(GovernmentActionPolicy.LEADER, OFFICE, new Person(RULER, Kind.PLAYER), null, RULER, 0));
        held.put("mcakingdoms:chancellor", new Office("mcakingdoms:chancellor", OFFICE, new Person(MINISTER, Kind.PLAYER), null, RULER, 0));
        return new Government("mcakingdoms:serenum", UUID.randomUUID(), "mcakingdoms:serenum_charter",
                CONSTITUTION, State.ACTIVE, held, Map.of(), null, 1);
    }

    @Test
    void allSixBundledKingdomChartersIncludeNewLocalOffices() {
        var defs = PoliticalDefinitions.parse(MemoryResources.shipped());
        for (String officeId : List.of(
                GovernmentActionPolicy.REGISTRAR,
                GovernmentActionPolicy.WORKS_REEVE,
                GovernmentActionPolicy.COMMONS_SPEAKER)) {
            var def = defs.get(officeId);
            assertNotNull(def, "Missing office definition: " + officeId);
            assertEquals("office", def.kind());
            assertTrue(def.permissions().isEmpty(), officeId + " should carry no broad crown permissions");
            assertTrue(GovernmentActionPolicy.isLocalOnlyOffice(officeId));
        }
        for (String charterId : List.of(
                "mcakingdoms:serenum_charter",
                "mcakingdoms:lunari_charter",
                "mcakingdoms:yew_charter",
                "mcakingdoms:anemosia_charter",
                "mcakingdoms:shimaguni_charter",
                "mcakingdoms:madera_charter")) {
            var charter = defs.get(charterId);
            assertNotNull(charter, "Missing charter: " + charterId);
            assertTrue(charter.offices().contains(GovernmentActionPolicy.REGISTRAR), charterId + " missing registrar");
            assertTrue(charter.offices().contains(GovernmentActionPolicy.WORKS_REEVE), charterId + " missing works_reeve");
            assertTrue(charter.offices().contains(GovernmentActionPolicy.COMMONS_SPEAKER), charterId + " missing commons_speaker");
        }
    }

    @Test
    void leaderOfficeProtectedAgainstReplaceTransferAndResign() {
        Government g = activeGov();
        var rulerFacts = new GovernmentActionPolicy.Facts(RULER, false, true, Sovereignty.NATIVE, g, true,
                null, false, p -> p == Permission.APPOINT, false, false, false);
        for (Action a : List.of(Action.REPLACE_OFFICE, Action.TRANSFER_OFFICE)) {
            assertEquals(Optional.of("politics.mcakingdoms.refusal.leader_no_swap"),
                    GovernmentActionPolicy.denial(rulerFacts, a, Target.office(GovernmentActionPolicy.LEADER)),
                    "Leader must be protected from " + a);
        }
        assertEquals(Optional.of("politics.mcakingdoms.refusal.resign_use_abdicate"),
                GovernmentActionPolicy.denial(rulerFacts, Action.RESIGN_OFFICE, Target.office(GovernmentActionPolicy.LEADER)));
        assertEquals(Optional.empty(), GovernmentActionPolicy.denial(rulerFacts, Action.REPLACE_OFFICE, Target.office("mcakingdoms:chancellor")));
        var ministerFacts = new GovernmentActionPolicy.Facts(MINISTER, false, true, Sovereignty.NATIVE, g, true,
                null, false, p -> false, false, false, false);
        assertEquals(Optional.empty(), GovernmentActionPolicy.denial(ministerFacts, Action.RESIGN_OFFICE, Target.office("mcakingdoms:chancellor")));
        assertEquals(Optional.of("politics.mcakingdoms.refusal.requires.appoint"),
                GovernmentActionPolicy.denial(ministerFacts, Action.REPLACE_OFFICE, Target.office("mcakingdoms:chancellor")));
    }

    @Test
    void amendmentsRespectCrownSovereigntyAndLeaderAuthority() {
        Government g = activeGov();
        var capitals = new Sovereignty(Sovereignty.Mode.CAPITALS, "politics.mcakingdoms.sovereignty.capitals_managed");
        assertTrue(Sovereignty.crown(Action.AMEND_OFFICES, null));
        assertTrue(Sovereignty.crown(Action.ADOPT_NPC_RESPONSE_POLICY, null));
        var underCapitals = new GovernmentActionPolicy.Facts(RULER, true, true, capitals, g, true,
                null, false, p -> true, false, false, false);
        assertEquals(Optional.of("politics.mcakingdoms.refusal.capitals_managed"),
                GovernmentActionPolicy.denial(underCapitals, Action.AMEND_OFFICES, Target.ANY));
        assertEquals(Optional.of("politics.mcakingdoms.refusal.capitals_managed"),
                GovernmentActionPolicy.denial(underCapitals, Action.ADOPT_NPC_RESPONSE_POLICY, Target.ANY));
        var nonLeader = new GovernmentActionPolicy.Facts(STRANGER, false, true, Sovereignty.NATIVE, g, true,
                null, false, p -> p == Permission.APPOINT, false, false, false);
        assertEquals(Optional.of("politics.mcakingdoms.refusal.amend_leader_only"),
                GovernmentActionPolicy.denial(nonLeader, Action.AMEND_OFFICES, Target.ANY));
        var rulerNative = new GovernmentActionPolicy.Facts(RULER, false, true, Sovereignty.NATIVE, g, true,
                null, false, p -> true, false, false, false);
        assertEquals(Optional.empty(), GovernmentActionPolicy.denial(rulerNative, Action.AMEND_OFFICES, Target.ANY));
    }

    @Test
    void npcWillingnessIsDeterministicAndNeverGatedOnFriendshipOrRomance() {
        var ready = NpcWillingnessPolicy.evaluatePure(true, true, false, false, false, 0, 2, true);
        assertEquals(NpcWillingness.WILLING, ready.verdict());
        assertEquals("politics.mcakingdoms.willingness.ready", ready.reasonKey());

        assertEquals("politics.mcakingdoms.willingness.away",
                NpcWillingnessPolicy.evaluatePure(false, true, false, false, false, 0, 2, true).reasonKey());
        assertEquals("politics.mcakingdoms.willingness.not_adult",
                NpcWillingnessPolicy.evaluatePure(true, false, false, false, false, 0, 2, true).reasonKey());
        assertEquals("politics.mcakingdoms.willingness.detained",
                NpcWillingnessPolicy.evaluatePure(true, true, true, false, false, 0, 2, true).reasonKey());
        assertEquals("politics.mcakingdoms.willingness.military_duty",
                NpcWillingnessPolicy.evaluatePure(true, true, false, true, false, 0, 2, true).reasonKey());
        assertEquals("politics.mcakingdoms.willingness.busy",
                NpcWillingnessPolicy.evaluatePure(true, true, false, false, true, 0, 2, true).reasonKey());
        assertEquals("politics.mcakingdoms.willingness.at_cap",
                NpcWillingnessPolicy.evaluatePure(true, true, false, false, false, 2, 2, true).reasonKey());
        assertEquals("politics.mcakingdoms.willingness.wrong_settlement",
                NpcWillingnessPolicy.evaluatePure(true, true, false, false, false, 0, 2, false).reasonKey());
    }

    @Test
    void officeDutyPolicyEnforcesClosedOfficeToActionMapping() {
        assertEquals(GovernmentActionPolicy.REGISTRAR, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.REGISTRAR_GUIDE));
        assertEquals(GovernmentActionPolicy.WORKS_REEVE, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.REEVE_PRIORITIZE_WORK));
        assertEquals(GovernmentActionPolicy.WORKS_REEVE, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.REEVE_CLEAR_PRIORITY));
        assertEquals(GovernmentActionPolicy.COMMONS_SPEAKER, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.SPEAKER_SPONSOR_CONCERN));
        assertEquals(GovernmentActionPolicy.COMMONS_SPEAKER, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.SPEAKER_RETURN_CONCERN));
        assertEquals(OfficeDutyPolicy.HERALD, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.HERALD_PUBLISH_NOTICE));
        assertEquals(OfficeDutyPolicy.HERALD, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.HERALD_RETIRE_NOTICE));
        assertEquals(OfficeDutyPolicy.KEEPER, OfficeDutyPolicy.requiredOffice(OfficeDutyPolicy.DutyAction.KEEPER_INDEX_RECORD));
        assertTrue(OfficeDutyPolicy.requiresLocalScope(OfficeDutyPolicy.DutyAction.REEVE_PRIORITIZE_WORK));
        assertFalse(OfficeDutyPolicy.requiresLocalScope(OfficeDutyPolicy.DutyAction.HERALD_PUBLISH_NOTICE));
    }

    @Test
    void dismissedPublicConcernRequiresMaterialChangeToReopen() {
        PublicConcern dismissed = new PublicConcern(UUID.randomUUID(), "mcakingdoms:serenum", "mcakingdoms:serenum", UUID.randomUUID(),
                "development_project", "proj-1", "politics.mcakingdoms.concern.project_shortage", List.of("Oakford"),
                ConcernState.DISMISSED, RULER, null, "", "", "not now", "hash-v1", 100L, 200L, 1L);
        assertFalse(PublicConcernService.canReopen(dismissed, "hash-v1"));
        assertTrue(PublicConcernService.canReopen(dismissed, "hash-v2"));
        PublicConcern open = new PublicConcern(UUID.randomUUID(), "mcakingdoms:serenum", "mcakingdoms:serenum", UUID.randomUUID(),
                "development_project", "proj-1", "politics.mcakingdoms.concern.project_shortage", List.of("Oakford"),
                ConcernState.RAISED, RULER, null, "", "", "", "hash-v1", 100L, 100L, 1L);
        assertFalse(PublicConcernService.canReopen(open, "hash-v2"));
    }

    @Test
    void politicalSavedDataMigratesV1ToV2WithoutRetroactiveFloodAndRoundTripsV2Records() {
        PoliticalSavedData v2 = new PoliticalSavedData();
        var tx = v2.transaction();
        Government g = activeGov();
        tx.governments.put(g.kingdom(), g);
        tx.revision = 5;
        v2.commit(tx);
        CompoundTag v1Tag = v2.save(new CompoundTag());
        v1Tag.putInt("Schema", 1);
        var json = com.google.gson.JsonParser.parseString(v1Tag.getString("Records")).getAsJsonObject();
        for (String v2Field : List.of("seatGenerations", "officeOffers", "agreementSignatories", "npcAgreementResponse",
                "publicConcerns", "agreementDrafts", "limitedAssignments", "localWorkPriorities", "heraldNotices", "keeperIndexes")) {
            json.remove(v2Field);
        }
        v1Tag.putString("Records", json.toString());

        PoliticalSavedData migrated = PoliticalSavedData.load(v1Tag);
        assertTrue(migrated.writable(), migrated.diagnostic());
        assertEquals(1L, migrated.records().seatGenerations.get(g.kingdom() + "|" + GovernmentActionPolicy.LEADER));
        assertEquals(1L, migrated.records().seatGenerations.get(g.kingdom() + "|mcakingdoms:chancellor"));
        assertTrue(migrated.records().officeOffers.isEmpty());
        assertTrue(migrated.records().publicConcerns.isEmpty());
        assertTrue(migrated.records().agreementDrafts.isEmpty());
        assertTrue(migrated.records().limitedAssignments.isEmpty());
        assertTrue(migrated.records().npcAgreementResponse.isEmpty());

        var tx2 = migrated.transaction();
        UUID offerId = UUID.randomUUID();
        UUID settlementId = g.capital();
        tx2.officeOffers.put(offerId, new OfficeOffer(offerId, OfferKind.REPLACEMENT, g.kingdom(),
                "mcakingdoms:chancellor", "mcakingdoms:chancellor", null, "",
                new Person(MINISTER, Kind.PLAYER), null, 1L, 0L, RULER, new Person(STRANGER, Kind.PLAYER),
                "terms-fp", "auth-fp", List.of(), 100L, 144100L, OfferStatus.PENDING, 6L, "step in"));
        UUID agId = UUID.randomUUID();
        tx2.agreementSignatories.put(agId, Map.of(g.kingdom(), new Person(RULER, Kind.PLAYER)));
        tx2.npcAgreementResponse.put(g.kingdom(), true);
        UUID concernId = UUID.randomUUID();
        tx2.publicConcerns.put(concernId, new PublicConcern(concernId, g.kingdom(), g.kingdom(), settlementId,
                "development_project", "p1", "politics.mcakingdoms.concern.project_shortage", List.of("Oakford"),
                ConcernState.SPONSORED, RULER, MINISTER, "", "", "needs timber", "h1", 50L, 60L, 6L));
        UUID draftId = UUID.randomUUID();
        tx2.agreementDrafts.put(draftId, new AgreementDraft(draftId, RULER, g.kingdom(), "mcakingdoms:lunari",
                "mcakingdoms:hospitality", "hash123", null, "Open road", 0L, true, DraftState.SENT, "", 70L, 144070L, 6L));
        UUID assignId = UUID.randomUUID();
        tx2.limitedAssignments.put(assignId, new LimitedAssignment(assignId, g.kingdom(), g.kingdom(), settlementId,
                "mcakingdoms:leader", RULER, new Person(STRANGER, Kind.PLAYER), "introduction",
                "ref-1", MINISTER.toString(), "politics.mcakingdoms.assignment.introduction",
                90L, 72090L, AssignmentStatus.ACTIVE, 6L));
        tx2.localWorkPriorities.put(settlementId.toString(), "p1");
        tx2.heraldNotices.put(g.kingdom(), "rec-1");
        tx2.keeperIndexes.put("rec-1", "indexed");
        tx2.revision = 6L;
        migrated.commit(tx2);

        CompoundTag savedV2 = migrated.save(new CompoundTag());
        assertEquals(PoliticalSavedData.SCHEMA, savedV2.getInt("Schema"));
        PoliticalSavedData reloaded = PoliticalSavedData.load(savedV2);
        assertTrue(reloaded.writable(), reloaded.diagnostic());
        assertEquals(tx2.officeOffers, reloaded.records().officeOffers);
        assertEquals(tx2.agreementSignatories, reloaded.records().agreementSignatories);
        assertEquals(Boolean.TRUE, reloaded.records().npcAgreementResponse.get(g.kingdom()));
        assertEquals(tx2.publicConcerns, reloaded.records().publicConcerns);
        assertEquals(tx2.agreementDrafts, reloaded.records().agreementDrafts);
        assertEquals(tx2.limitedAssignments, reloaded.records().limitedAssignments);
        assertEquals("p1", reloaded.records().localWorkPriorities.get(settlementId.toString()));
        assertEquals("rec-1", reloaded.records().heraldNotices.get(g.kingdom()));
        assertEquals("indexed", reloaded.records().keeperIndexes.get("rec-1"));
    }
}
