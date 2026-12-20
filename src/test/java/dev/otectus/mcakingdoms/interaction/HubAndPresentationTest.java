package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies U1-U3 protocol versioning, priority ordering, deduplication, and calm default story rendering
 * across visitor, returning observer, debtor, worker, and away-traveler scenarios.
 */
class HubAndPresentationTest {
    private static final ResourceLocation KINGDOM = ResourceLocation.tryParse("mcakingdoms:madera");

    private static SettlementView settlement(UUID id, String name) {
        return (SettlementView) Proxy.newProxyInstance(
                SettlementView.class.getClassLoader(),
                new Class<?>[]{SettlementView.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "id" -> id;
                    case "displayName" -> name;
                    case "kingdomId" -> KINGDOM;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    private static AuthorityResolver.Snapshot leaderAuthority(UUID seat, String leaderName) {
        return new AuthorityResolver.Snapshot(
                AuthorityResolver.ResolutionState.KNOWN, true, seat, "Brookford", KINGDOM,
                Politics.State.ACTIVE, false, seat, false, "",
                new AuthorityResolver.OfficeSummary("mcakingdoms:leader", "mcakingdoms:leader", null, true,
                        UUID.randomUUID(), leaderName, false, true),
                List.of(), false, null, "", 0L,
                AuthorityResolver.ActingRole.NONE, false, false, true,
                OptionalRealmsHook.RealmsAuthoritySnapshot.disabled());
    }

    @Test
    void protocolBumpedAndQuietVisitorDoesNotReceiveResidenceOrWarNudges() {
        assertEquals("6", InteractionNetwork.PROTOCOL);

        UUID seat = UUID.randomUUID();
        var brookford = settlement(seat, "Brookford");
        var notices = new HubOverview.Entry(TaskMeta.Urgency.STORY, 200L, "task", "settlement.here",
                Map.of(), Component.literal("Read the village notices"), Component.empty(), "settlement.here", false);
        var plan = HubOverview.buildPlan(brookford, Component.literal("Madera"), leaderAuthority(seat, "Elder Mara"),
                OptionalRealmsHook.LocalStory.absent(), "", Component.empty(), false, false, null, List.of(notices));

        assertEquals("Brookford", plan.heading().getString());
        assertTrue(plan.governanceLine().getString().contains("Elder Mara"));
        assertNotNull(plan.primary());
        assertEquals("settlement.here", plan.primary().target());
        assertFalse(plan.journal().stream().anyMatch(e -> e.target().startsWith("warfare.")));
        assertFalse(plan.journal().stream().anyMatch(e -> e.target().equals("citizen.register_residence")));
    }

    @Test
    void priorityOrderingAndDeduplicationSurfaceDueBillAndAcceptedDeliveryBeforeStory() {
        UUID seat = UUID.randomUUID();
        var brookford = settlement(seat, "Brookford");
        var billStory = new OptionalRealmsHook.LocalStory(true, "realm.mcakingdoms.news.job_done",
                List.of("Mara"), 5L,
                new OptionalRealmsHook.BillSummary(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                        "Madera", "Brookford", "residence", 4L, "mcakingdoms:emerald", "emeralds", 18L, false, false),
                1,
                new OptionalRealmsHook.ActiveJobSummary(UUID.randomUUID(), "job.miller", "Planks for the mill",
                        "6 planks", "Mill store in Brookford", 2L, "emeralds", 20L, false),
                0, 0, false);

        List<HubOverview.Entry> entries = List.of(
                new HubOverview.Entry(TaskMeta.Urgency.STORY, 200L, "task", "settlement.here", Map.of(),
                        Component.literal("Read notices"), Component.empty(), "settlement.here", false),
                new HubOverview.Entry(TaskMeta.Urgency.BILL, 18L, "task", "taxes.pay", Map.of(),
                        Component.literal("Review bill"), Component.literal("4 emeralds"), "bill:1", true),
                // Duplicate bill key with worse deadline must be deduplicated cleanly
                new HubOverview.Entry(TaskMeta.Urgency.BILL, 25L, "task", "taxes.pay", Map.of(),
                        Component.literal("Later bill"), Component.empty(), "bill:1", true),
                new HubOverview.Entry(TaskMeta.Urgency.COMMITMENT, 20L, "task", "jobs.deliver", Map.of(),
                        Component.literal("Review delivery"), Component.empty(), "job:1", true),
                new HubOverview.Entry(TaskMeta.Urgency.DECISION, 10L, "task", "politics.election_vote", Map.of(),
                        Component.literal("Vote in election"), Component.empty(), "vote:1", true));

        var plan = HubOverview.buildPlan(brookford, Component.literal("Madera"), leaderAuthority(seat, "Elder Mara"),
                billStory, "", Component.empty(), true, false, null, entries);

        // Expiring player decision wins primary, bill & job go to journal as counted pending matters (deduped)
        assertEquals("politics.election_vote", plan.primary().target());
        assertEquals(3, plan.journal().size());
        assertEquals(2, plan.pendingJournalCount());
        assertEquals("taxes.pay", plan.journal().get(0).target());
        assertEquals("jobs.deliver", plan.journal().get(1).target());
    }

    @Test
    void awayFromSettlementWithFormerResidenceBillShowsLetterHeading() {
        var bill = new OptionalRealmsHook.BillSummary(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Madera", "Brookford", "residence", 4L, "mcakingdoms:emerald", "emeralds", 18L, false, true);
        var story = new OptionalRealmsHook.LocalStory(true, "", List.of(), 0L, bill, 0, null, 0, 0, false);

        var plan = HubOverview.buildPlan(null, Component.empty(), null, story, "", Component.empty(),
                false, false, null, List.of(new HubOverview.Entry(TaskMeta.Urgency.BILL, 18L, "task", "taxes.pay",
                        Map.of(), Component.literal("Review bill"), Component.empty(), "bill:1", true)));

        assertTrue(plan.heading().getString().contains("Brookford"));
        assertTrue(plan.storyLine().getString().contains("Brookford"));
        assertEquals("taxes.pay", plan.primary().target());
    }
}
