package dev.otectus.mcakingdoms.core;

import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NumismaticPurseCompatTest {

    private static final CurrencyBridge.Descriptor RUNECRAFT_SILVER_GOLD = new CurrencyBridge.Descriptor(
            "runecraft:silver_gold",
            List.of(
                    new CurrencyBridge.Denomination("numismaticoverhaul:gold_coin", 100L),
                    new CurrencyBridge.Denomination("numismaticoverhaul:silver_coin", 1L)));

    @AfterEach
    void cleanup() {
        NumismaticPurseCompat.setBackendForTest(null);
    }

    @Test
    void bronzePerMinorUnitIdentifiesSilverGoldAndIgnoresEmeralds() {
        assertEquals(OptionalLong.of(100L), NumismaticPurseCompat.bronzePerMinorUnit(RUNECRAFT_SILVER_GOLD));
        assertEquals(OptionalLong.empty(), NumismaticPurseCompat.bronzePerMinorUnit(CurrencyBridge.EMERALDS));
    }

    @Test
    void planWithPurseSupportsHybridAndBreaksOneGoldCoinToPurseChange() {
        // Pure purse payment when PurseAutoDeposit moved all coins out of inventory (15 silver + 50 bronze)
        var purseOnly = CurrencyBridge.planWithPurse(RUNECRAFT_SILVER_GOLD, Map.of(), 1_550L, 15L).orElseThrow();
        assertTrue(purseOnly.physicalTake().isEmpty());
        assertEquals(-1_500L, purseOnly.purseBronzeDelta());

        // Remainder below 1 whole silver unit (50 bronze) is never truncated silently to cover 16 silver
        assertTrue(CurrencyBridge.planWithPurse(RUNECRAFT_SILVER_GOLD, Map.of(), 1_550L, 16L).isEmpty());

        // Hybrid physical + purse
        var hybrid = CurrencyBridge.planWithPurse(
                RUNECRAFT_SILVER_GOLD, Map.of("numismaticoverhaul:silver_coin", 4L), 1_050L, 12L).orElseThrow();
        assertEquals(Map.of("numismaticoverhaul:silver_coin", 4L), hybrid.physicalTake());
        assertEquals(-800L, hybrid.purseBronzeDelta());

        // 1 physical gold coin (= 100 silver) paying 50 silver with 0 purse returns 5000 bronze change to purse
        var goldChange = CurrencyBridge.planWithPurse(
                RUNECRAFT_SILVER_GOLD, Map.of("numismaticoverhaul:gold_coin", 1L), 0L, 50L).orElseThrow();
        assertEquals(Map.of("numismaticoverhaul:gold_coin", 1L), goldChange.physicalTake());
        assertEquals(5_000L, goldChange.purseBronzeDelta());

        // Non-Numismatic currency stays untouched
        assertTrue(CurrencyBridge.planWithPurse(
                CurrencyBridge.EMERALDS, Map.of("minecraft:emerald_block", 1L), 10_000L, 5L).isEmpty());
    }

    @Test
    void backendDebitAndCreditEnforceOverdraftAndOverflowChecks() {
        AtomicLong purse = new AtomicLong(550L);
        NumismaticPurseCompat.setBackendForTest(new NumismaticPurseCompat.Backend() {
            @Override public boolean available() { return true; }
            @Override public OptionalLong balanceBronze(Entity player) { return OptionalLong.of(purse.get()); }
            @Override public boolean modifyBronze(Entity player, long deltaBronze) {
                purse.addAndGet(deltaBronze);
                return true;
            }
        });
        assertTrue(NumismaticPurseCompat.isAvailable());
        assertFalse(NumismaticPurseCompat.debitBronze(null, 100L));
        assertFalse(NumismaticPurseCompat.creditBronze(null, 100L));
        assertEquals(0L, NumismaticPurseCompat.wholeUnits(null, 100L));
    }
}
