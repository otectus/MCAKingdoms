package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.AftermathService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AftermathConservationTest {
    @Test
    void occupationPreservesIdentitySharedUprisingAndForbidsChildOrDualCustody() {
        var b = AlderfordFixture.create(4, 4, 80_000L);
        WarfareState s = b.state();

        // 1. Occupation preserves original kingdom/culture/sovereign, requires funded garrison, lifts cleanly.
        var occ = AftermathService.establishOccupation(
                s, b.greybankSettlement(), b.alderfordPolity(), 4, 4, 24_000L);
        assertTrue(occ.mandateSustained());
        assertEquals("mcakingdoms:serenum", occ.originalKingdomId());
        assertEquals(b.greybankPolity(), s.settlements.get(b.greybankSettlement()).sovereignPolityId());
        assertEquals(b.alderfordPolity(), s.settlements.get(b.greybankSettlement()).occupierPolityId());

        var lifted = AftermathService.liftOccupation(s, b.greybankSettlement());
        assertNotNull(lifted);
        assertFalse(lifted.active());
        assertNull(s.settlements.get(b.greybankSettlement()).occupierPolityId());
        assertEquals(b.greybankPolity(), s.settlements.get(b.greybankSettlement()).sovereignPolityId());

        // 2. Shared single uprising ID prevents dual civic + warfare rebellion IDs.
        var u1 = AftermathService.recordDissentOrUprising(s, b.greybankSettlement(), b.greybankPolity(), 1L, 40, true, "warfare");
        var u2 = AftermathService.recordDissentOrUprising(s, b.greybankSettlement(), b.greybankPolity(), 1L, 40, false, "civic");
        assertEquals(u1.rebellionId(), u2.rebellionId());
        assertEquals(80, u2.dissentLevel());
        assertTrue(u2.escalatedToUnrest());
        assertEquals(1, s.uprisings.size());

        // 3. Captives strictly reject children and dual criminal/military custody.
        assertThrows(IllegalArgumentException.class, () -> AftermathService.takeCaptive(
                s, UUID.randomUUID(), UUID.randomUUID(), b.alderfordPolity(), b.greybankPolity(),
                true, false, 4_800L, 50L));
        assertThrows(IllegalArgumentException.class, () -> AftermathService.takeCaptive(
                s, UUID.randomUUID(), UUID.randomUUID(), b.alderfordPolity(), b.greybankPolity(),
                false, true, 4_800L, 50L));
        var captive = AftermathService.takeCaptive(
                s, UUID.randomUUID(), UUID.randomUUID(), b.alderfordPolity(), b.greybankPolity(),
                false, false, 4_800L, 50L);
        assertEquals(AftermathModel.CaptiveStatus.HELD, captive.status());
        s.captives.put(captive.captiveId(), captive.transition(AftermathModel.CaptiveStatus.EXCHANGED));

        // 4. Wound / revival / reward receipt deduplicates by uniqueReceiptKey (A15) and round-trips through NBT!
        UUID sid = b.attackerSoldierIds().get(0);
        var w1 = AftermathService.recordWoundOrRevivalOnce(
                s, sid, b.alderfordSettlement(), AftermathModel.WoundStatus.CONVALESCING, "wound:battle1:" + sid, 600L);
        var w2 = AftermathService.recordWoundOrRevivalOnce(
                s, sid, b.alderfordSettlement(), AftermathModel.WoundStatus.DECEASED, "wound:battle1:" + sid, 600L);
        assertEquals(w1.revision(), w2.revision(), "Duplicate receipt must not double-apply wound/death/reward");
        assertEquals(ForceModel.SoldierStatus.WOUNDED, s.soldiers.get(sid).status());

        // 5. Reconstruction repairs track exact delivered materials cleanly.
        UUID taskId = UUID.randomUUID();
        var t = AftermathService.deliverReconstructionMaterials(s, taskId, b.greybankSettlement(), UUID.randomUUID(), "gatehouse", 20, 12);
        assertFalse(t.completed());
        t = AftermathService.deliverReconstructionMaterials(s, taskId, b.greybankSettlement(), UUID.randomUUID(), "gatehouse", 20, 15);
        assertTrue(t.completed());
        assertEquals(20, t.materialsDelivered());

        var roundTrip = WarfareStateData.load(WarfareStateData.encode(s)).snapshot();
        assertEquals(1, roundTrip.occupations.size());
        assertEquals(1, roundTrip.uprisings.size());
        assertEquals(1, roundTrip.captives.size());
        assertEquals(1, roundTrip.wounds.size());
        assertEquals(1, roundTrip.reconstructions.size());
    }
}
