package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.core.conflict.ConflictRules;
import dev.otectus.mcakingdoms.warfare.CampaignState.*;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 1E (T-18) campaign retention pruning and Phase 1B (T-12) shared ConflictRules refusal precedence.
 */
class CampaignRetentionTest {
    @Test
    void fourThousandNinetySixCompletedOldCampaignsPruneWithoutTouchingActiveOnes() {
        CampaignState state = new CampaignState();
        UUID settlement = UUID.randomUUID();
        UUID claim = UUID.randomUUID();
        UUID commander = UUID.randomUUID();

        // Fill state to full CAPACITY with 4,095 old resolved campaigns + 1 active campaign.
        for (int i = 0; i < CampaignState.CAPACITY - 1; i++) {
            UUID id = UUID.randomUUID();
            state.campaigns.put(id, new Campaign(
                    id, settlement, claim, "att", "def", "mcakingdoms:serenum", commander,
                    Goal.TRANSFER, 100L, 1_000L + i, Phase.RESOLVED, 1L, Relation.NEUTRAL, "done"));
            state.receipts.put(id, new Receipt(commander, "fp-" + i, "ok"));
        }
        UUID activeId = UUID.randomUUID();
        state.campaigns.put(activeId, new Campaign(
                activeId, settlement, claim, "att", "def", "mcakingdoms:serenum", commander,
                Goal.TRANSFER, 100L, 999_999_999L, Phase.ACTIVE, 1L, Relation.NEUTRAL, "ongoing"));
        state.receipts.put(activeId, new Receipt(commander, "fp-active", "ok"));
        state.validate();

        long now = 2_000_000L;
        long retention = 30L * 24_000L;
        int pruned = state.pruneOldRecords(now, retention, 32);
        assertEquals(32, pruned, "Should prune bounded batch of 32 finished campaigns");
        assertEquals(CampaignState.CAPACITY - 32, state.campaigns.size());
        assertTrue(state.campaigns.containsKey(activeId), "Active campaign must never be pruned");
        assertTrue(state.receipts.containsKey(activeId), "Active campaign receipt must be preserved");
        assertEquals(32, state.history.size(), "Each pruned campaign must leave a compact archive notice");
        state.validate();
    }

    @Test
    void conflictRulesEnforceExactSection66PrecedenceAndAllowDefense() {
        // Defense is allowed even on a founding-protected capital with offline defender
        var defense = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                true, true, false, true, 5000L, "truce", "truce",
                true, true, false, true, false, true, false, true, "goal", "goal",
                ConflictRules.WarIntent.DEFEND));
        assertTrue(defense.allowed(), "DEFEND must bypass offensive target protections");

        // Order check: master -> peaceful -> founding -> truce -> capital -> offline -> target -> goal
        var master = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                false, true, true, true, 100L, "truce", "truce",
                true, true, false, true, false, true, false, true, "goal", "goal",
                ConflictRules.WarIntent.OCCUPY));
        assertEquals("warfare.mcakingdoms.conflict.disabled", master.reasonKey());

        var peaceful = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                true, true, true, true, 100L, "truce", "truce",
                true, true, false, true, false, true, false, true, "goal", "goal",
                ConflictRules.WarIntent.OCCUPY));
        assertEquals("warfare.mcakingdoms.conflict.peaceful", peaceful.reasonKey());

        var founding = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                true, true, false, true, 100L, "truce", "truce",
                true, true, false, true, false, true, false, true, "goal", "goal",
                ConflictRules.WarIntent.OCCUPY));
        assertEquals("warfare.mcakingdoms.protection.founding", founding.reasonKey());

        var truce = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                true, true, false, false, 0L, "warfare.mcakingdoms.conflict.truce_active", "truce",
                true, true, false, true, false, true, false, true, "goal", "goal",
                ConflictRules.WarIntent.OCCUPY));
        assertEquals("warfare.mcakingdoms.conflict.truce_active", truce.reasonKey());

        var capital = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                true, true, false, false, 0L, "", "",
                true, true, false, true, false, true, false, true, "goal", "goal",
                ConflictRules.WarIntent.OCCUPY));
        assertEquals("warfare.mcakingdoms.conflict.capital_protected", capital.reasonKey());

        var offline = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                true, true, false, false, 0L, "", "",
                false, true, false, true, false, true, false, true, "goal", "goal",
                ConflictRules.WarIntent.OCCUPY));
        assertEquals("warfare.mcakingdoms.conflict.defender_offline", offline.reasonKey());
    }
}
