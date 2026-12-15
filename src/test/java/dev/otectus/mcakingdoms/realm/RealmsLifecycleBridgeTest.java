package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.realm.world.RealmsWarfareBridge;
import dev.otectus.mcakingdoms.warfare.domain.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RealmsLifecycleBridgeTest {
    @Test
    void civicAttachDetachNativeCampaignAndReattachPreservesStateWithoutRollback() {
        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState attached = b.state();
        long initialAlderFood = attached.ledgers.get(b.alderfordSettlement()).foodReserveUnits();

        // Simulate full Living Realms detach -> native campaign -> Living Realms reattach (A16).
        WarfareState reattached = RealmsWarfareBridge.simulateDetachAndReattachLifecycle(
                attached, b.alderfordSettlement(), b.greybankPolity(), 2_400L);

        assertTrue(reattached.legacyCivicRetired);
        assertTrue(reattached.civicMigrationRevision >= 1L);
        assertEquals(1, reattached.wars.size());
        assertEquals(DiplomacyModel.WarPhase.ACTIVE, reattached.wars.values().iterator().next().phase());
        assertEquals(initialAlderFood, reattached.ledgers.get(b.alderfordSettlement()).foodReserveUnits());
    }
}
