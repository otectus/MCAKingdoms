package dev.otectus.mcakingdoms.steward;

import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.development.DevelopmentMode;
import dev.otectus.mcakingdoms.development.DevelopmentSavedData;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import dev.otectus.mcakingdoms.steward.StewardSavedData.AssignmentKind;
import dev.otectus.mcakingdoms.steward.StewardSavedData.BriefingState;
import dev.otectus.mcakingdoms.steward.StewardSavedData.GuidanceMode;
import dev.otectus.mcakingdoms.steward.StewardSavedData.TermRecord;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class StewardBriefingTest {

    private static AuthorityResolver.Snapshot snapshot(
            UUID settlementId,
            String settlementName,
            AuthorityResolver.ActingRole role,
            boolean ruler,
            boolean regent) {
        var realmSnap = new OptionalRealmsHook.RealmsAuthoritySnapshot(
                OptionalRealmsHook.ModuleStatus.READY, UUID.randomUUID(), "Brookford Realm", "FOUNDED", 1,
                UUID.randomUUID(), "Iona", ruler, ruler, regent, false,
                ruler ? java.util.Set.of("RULER") : java.util.Set.of(),
                java.util.Set.of(), java.util.Set.of(), true, settlementId,
                1, List.of(), false, false, "emerald", 0L);
        return new AuthorityResolver.Snapshot(
                AuthorityResolver.ResolutionState.KNOWN, true, settlementId, settlementName,
                new ResourceLocation("mcakingdoms", "valen"), Politics.State.ACTIVE, false, settlementId,
                false, "", null, List.of(), regent, null, "", regent ? 5000L : 0L,
                role, role != AuthorityResolver.ActingRole.NONE,
                ruler || regent, true, realmSnap);
    }

    @Test
    void savedDataRoundTripsDedupesExpiresAndPreservesFutureSchema() {
        UUID leaderA = UUID.randomUUID();
        UUID leaderB = UUID.randomUUID();
        UUID regent = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        String kingdom = "mcakingdoms:valen";

        StewardSavedData data = new StewardSavedData();
        assertTrue(data.recordTransition(null, leaderA, kingdom, settlementId, 100L, AssignmentKind.LEADERSHIP, 1000L));
        // Duplicate term receipt in active state does not re-queue.
        assertFalse(data.recordTransition(null, leaderA, kingdom, settlementId, 100L, AssignmentKind.LEADERSHIP, 1100L));
        // Regency uses its own body key alongside leadership.
        assertTrue(data.recordTransition(null, regent, kingdom + "#regency", settlementId, 200L, AssignmentKind.REGENCY, 1200L));
        // New leader commits -> prior leader's active briefing expires immediately.
        assertEquals(1, data.expireBodyForOthers(null, kingdom, leaderB));
        assertEquals(BriefingState.EXPIRED, data.term(leaderA, kingdom).orElseThrow().state());
        assertEquals(BriefingState.QUEUED, data.term(regent, kingdom + "#regency").orElseThrow().state());
        assertTrue(data.recordTransition(null, leaderB, kingdom, settlementId, 300L, AssignmentKind.LEADERSHIP, 1300L));

        assertTrue(data.setGuidance(null, leaderB, GuidanceMode.LETTERS_ONLY));
        assertTrue(data.setGuidance(null, regent, GuidanceMode.QUIET));

        CompoundTag saved = data.save(new CompoundTag());
        StewardSavedData loaded = StewardSavedData.load(saved);
        assertTrue(loaded.writable());
        assertEquals(GuidanceMode.LETTERS_ONLY, loaded.guidance(leaderB));
        assertEquals(GuidanceMode.QUIET, loaded.guidance(regent));
        assertEquals(BriefingState.EXPIRED, loaded.term(leaderA, kingdom).orElseThrow().state());
        TermRecord activeTerm = loaded.term(leaderB, kingdom).orElseThrow();
        assertEquals(300L, activeTerm.termReceipt());

        // Second term for previously read/expired leader with a new receipt queues again.
        assertTrue(loaded.recordTransition(null, leaderA, kingdom, settlementId, 450L, AssignmentKind.LEADERSHIP, 2000L));
        assertEquals(BriefingState.QUEUED, loaded.term(leaderA, kingdom).orElseThrow().state());

        // Future schema stays read-only and preserves original NBT unmodified.
        CompoundTag future = saved.copy();
        future.putInt("Schema", StewardSavedData.SCHEMA + 3);
        future.putString("FutureMarker", "preserve-me");
        StewardSavedData readOnly = StewardSavedData.load(future);
        assertFalse(readOnly.writable());
        assertFalse(readOnly.setGuidance(null, leaderA, GuidanceMode.QUIET));
        assertEquals("preserve-me", readOnly.save(new CompoundTag()).getString("FutureMarker"));
    }

    @Test
    void assembleFromDataSelectsUrgentRecommendationAndRevokesOnNoAuthority() {
        UUID settlementId = UUID.randomUUID();
        var authLeader = snapshot(settlementId, "Brookford", AuthorityResolver.ActingRole.LEADER, true, false);
        var realmsWithJob = new OptionalRealmsHook.StewardBriefingData(
                true, authLeader.realms().realmId(), "Brookford Realm", "emeralds", 25L,
                List.of(new OptionalRealmsHook.StewardDecisionSummary("reason.mill", List.of(), 500L)),
                List.of(new OptionalRealmsHook.StewardPetitionSummary(UUID.randomUUID(), "Relief", "Alex", 18L)),
                List.of(new OptionalRealmsHook.StewardJobSummary(
                        UUID.randomUUID(), "job.mill", "Reopen the mill", "6 oak planks", "Mill Store at Brookford", 2L, "emeralds", 20L)),
                UUID.randomUUID(), "Steward Iona", 0, false);

        var jobBriefing = StewardService.assembleFromData(authLeader, realmsWithJob, null, false, false, "Steward Iona");
        assertTrue(jobBriefing.active());
        assertEquals("jobs.list", jobBriefing.recommendationTask());
        assertTrue(jobBriefing.greeting().getString().contains("Steward Iona"));
        assertTrue(jobBriefing.reason().getString().contains("6 oak planks"));
        assertTrue(jobBriefing.consequenceLine().getString().contains("Mill Store at Brookford"));
        assertTrue(jobBriefing.otherBusiness().size() <= 2);

        // Petition takes priority when no funded jobs are open.
        var realmsPetitionOnly = new OptionalRealmsHook.StewardBriefingData(
                true, authLeader.realms().realmId(), "Brookford Realm", "emeralds", 12L,
                List.of(),
                List.of(new OptionalRealmsHook.StewardPetitionSummary(UUID.randomUUID(), "Relief", "Alex", 18L)),
                List.of(), null, "", 0, true);
        var petitionBriefing = StewardService.assembleFromData(authLeader, realmsPetitionOnly, null, false, false, "");
        assertTrue(petitionBriefing.active());
        assertEquals("realm.overview", petitionBriefing.recommendationTask());
        assertTrue(petitionBriefing.greeting().getString().contains("Council briefing"));

        // Active development project when enabled via test seam.
        DevelopmentMode.overrideForTests(DevelopmentMode.PROJECTS);
        try {
            var project = new DevelopmentSavedData.Project(
                    UUID.randomUUID(), settlementId, "mcakingdoms:valen",
                    new ResourceLocation("mcakingdoms", "mill"),
                    DevelopmentSavedData.State.APPROVED, "", UUID.randomUUID(), UUID.randomUUID(),
                    false, "minecraft:overworld", null, List.of(), List.of(), List.of(), null,
                    1L, 1L, 1L, DevelopmentSavedData.WorkKind.MILESTONE, List.of(), null);
            var calmRealms = new OptionalRealmsHook.StewardBriefingData(
                    true, authLeader.realms().realmId(), "Brookford Realm", "emeralds", 12L,
                    List.of(), List.of(), List.of(), null, "", 0, false);
            var projectBriefing = StewardService.assembleFromData(authLeader, calmRealms, project, false, false, "Steward Iona");
            assertEquals("development.read", projectBriefing.recommendationTask());
            assertEquals(settlementId.toString(), projectBriefing.recommendationPrefill().get("settlement"));
        } finally {
            DevelopmentMode.overrideForTests(null);
        }

        // Loss of authority revokes private briefing completely.
        var visitor = snapshot(settlementId, "Brookford", AuthorityResolver.ActingRole.NONE, false, false);
        var revoked = StewardService.assembleFromData(visitor, realmsWithJob, null, false, false, "Steward Iona");
        assertFalse(revoked.active());
        assertEquals("", revoked.recommendationTask());
        assertTrue(revoked.otherBusiness().isEmpty());
    }
}
