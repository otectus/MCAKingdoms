package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Proves exact §6 supply math, transit reservation, forecast honesty, reload idempotency,
 * single-grant idempotency, and 60% civilian floor retention.
 */
class SupplyArithmeticTest {
    @Test
    void workedTwelvePersonSupplyAndConvoyReloadIdempotency() {
        var b = AlderfordFixture.create(12, 12, 24_000L);
        WarfareState s = b.state();

        // Start 12 personnel x 6 nutrition/day carrying 216 nutrition = 3 full days.
        s.companies.put(b.alderfordCompanyId(),
                s.companies.get(b.alderfordCompanyId()).withSupplyAndOrder(216L, null, null));

        var day0Preview = SupplyEngine.preview(s, b.alderfordCompanyId(), SupplyEngine.DEFAULT_NUTRITION_PER_DAY);
        assertEquals(12, day0Preview.fitStrength());
        assertEquals(216L, day0Preview.nutritionOnHand());
        assertEquals(72L, day0Preview.dailyConsumption());
        assertEquals(3.0, day0Preview.guaranteedSupplyDays(), 1e-6);

        // Day 1 consumption leaves 144.
        SupplyEngine.consumeDailyRations(s, b.alderfordCompanyId(), SupplyEngine.DEFAULT_NUTRITION_PER_DAY);
        assertEquals(144L, s.companies.get(b.alderfordCompanyId()).carriesNutritionUnits());

        // Dispatch 72 from depot: immediately decrements depot into transit WITHOUT extending guaranteed forecast!
        long depotBefore = s.depots.get(b.alderfordDepotId()).storedNutritionUnits();
        UUID convoyId = UUID.randomUUID();
        UUID reqId = UUID.randomUUID();
        SupplyEngine.dispatchConvoy(s, convoyId, reqId, b.alderfordDepotId(), b.alderfordCompanyId(), null,
                List.of(b.crossingNodeId()), 72L, 0L, 120, Set.of(), 24_000L);
        assertEquals(depotBefore - 72L, s.depots.get(b.alderfordDepotId()).storedNutritionUnits());
        assertEquals(LogisticsModel.ConvoyState.IN_TRANSIT, s.convoys.get(convoyId).state());

        var duringTransitPreview = SupplyEngine.preview(s, b.alderfordCompanyId(), SupplyEngine.DEFAULT_NUTRITION_PER_DAY);
        assertEquals(144L, duringTransitPreview.nutritionOnHand());
        assertEquals(2.0, duringTransitPreview.guaranteedSupplyDays(), 1e-6,
                "In-transit convoy must NOT extend guaranteed days forecast");
        assertEquals(72L, duringTransitPreview.pendingInTransitNutrition());

        // Save/reload right before delivery (Path A: successful delivery after Day 2 = 144, idempotent across repeat signals).
        WarfareState reloadedA = WarfareStateData.load(WarfareStateData.encode(s)).snapshot();
        SupplyEngine.consumeDailyRations(reloadedA, b.alderfordCompanyId(), SupplyEngine.DEFAULT_NUTRITION_PER_DAY);
        assertTrue(SupplyEngine.deliverConvoy(reloadedA, convoyId, "arrival_1"));
        assertFalse(SupplyEngine.deliverConvoy(reloadedA, convoyId, "arrival_1"),
                "Repeated arrival signal after reload must not double-deliver");
        assertFalse(SupplyEngine.deliverConvoy(reloadedA, convoyId, "arrival_duplicate"),
                "Already-delivered convoy cannot re-deliver under another signal");
        assertEquals(144L, reloadedA.companies.get(b.alderfordCompanyId()).carriesNutritionUnits());
        assertTrue(ConservationVerifier.verify(reloadedA).valid());

        // Path B: lost convoy after Day 2 leaves 72 cleanly and never credits either depot or army.
        WarfareState reloadedB = WarfareStateData.load(WarfareStateData.encode(s)).snapshot();
        SupplyEngine.consumeDailyRations(reloadedB, b.alderfordCompanyId(), SupplyEngine.DEFAULT_NUTRITION_PER_DAY);
        assertTrue(SupplyEngine.loseConvoy(reloadedB, convoyId, "intercepted_at_ford"));
        assertFalse(SupplyEngine.deliverConvoy(reloadedB, convoyId, "late_arrival"));
        assertEquals(72L, reloadedB.companies.get(b.alderfordCompanyId()).carriesNutritionUnits());
        assertEquals(depotBefore - 72L, reloadedB.depots.get(b.alderfordDepotId()).storedNutritionUnits());
    }

    @Test
    void civilianFloorAndSingleStarterGrantAreStrict() {
        // §6 exact example: 11 adults -> retain ceil(11*0.60) = 7 civilians -> 4 max total -> 2 left when 2 already serve.
        assertEquals(7, SupplyEngine.retainedCivilianFloor(11));
        assertEquals(2, SupplyEngine.maxAdditionalResidentLeases(11, 2, 0));
        assertEquals(1, SupplyEngine.maxAdditionalResidentLeases(11, 2, 1));
        assertEquals(0, SupplyEngine.maxAdditionalResidentLeases(4, 1, 0));

        // Single audited starter allocation is idempotent on replay/remap.
        var b = AlderfordFixture.create(6, 6, 1000L);
        long foodBefore = b.state().ledgers.get(b.alderfordSettlement()).foodReserveUnits();
        var replayed = SupplyEngine.ensureSingleStarterGrant(
                b.state(), b.alderfordSettlement(), b.alderfordPolity(),
                "starter:" + b.alderfordSettlement(), 999L, 999L, 999L);
        assertEquals(foodBefore, replayed.foodReserveUnits(), "Starter grant must never duplicate");
    }
}
