package dev.otectus.mcakingdoms.compat.currency;

import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.world.CurrencyResolver;
import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.*;

class NumismaticPurseBridgeTest {
    private static Currency silverStandard() {
        return new Currency("customtradecurrency:silver_standard#0123456789abcdef", "customtradecurrency",
                "silver_standard", 1, "silver", List.of(
                        new Currency.Denomination("numismaticoverhaul:gold_coin", "", 100),
                        new Currency.Denomination("numismaticoverhaul:silver_coin", "", 1)));
    }

    @AfterEach
    void reset() {
        NumismaticPurseBridge.resetBackend();
    }

    @Test
    void bronzePerMinorUnitHandlesBronzeSilverGoldAndRejectsNonNumismatic() {
        assertEquals(OptionalLong.of(1L), NumismaticPurseBridge.bronzePerMinorUnit(CurrencyResolver.numismaticOverhaulCoins()));
        assertEquals(OptionalLong.of(100L), NumismaticPurseBridge.bronzePerMinorUnit(silverStandard()));
        assertEquals(OptionalLong.of(10_000L), NumismaticPurseBridge.bronzePerMinorUnit(
                new Currency("test:gold", "test", "gold", 1, "gold",
                        List.of(new Currency.Denomination("numismaticoverhaul:gold_coin", "", 1)))));
        assertEquals(OptionalLong.empty(), NumismaticPurseBridge.bronzePerMinorUnit(Currency.emeralds()));
    }

    @Test
    void planHybridAndSeizureConvertScaledSilverStandardWithoutOverdraft() {
        NumismaticPurseBridge.installForTests(new NumismaticPurseBridge.Backend() {
            @Override public boolean available() { return true; }
            @Override public OptionalLong balance(Entity player) { return OptionalLong.of(1_550L); } // 15 silver + 50 bronze
            @Override public boolean modify(Entity player, long bronzeDelta) { return false; }
        });

        Currency silver = silverStandard();
        // Carried: 3 silver. Purse: 1550 bronze -> 15 minor silver units (floor division).
        var carried = List.of(new Stack("numismaticoverhaul:silver_coin", "", 3, 64, 0));

        // Null player must never query purse even with a backend installed.
        assertTrue(NumismaticPurseBridge.planHybrid(null, silver, carried, 10).isEmpty());

        // Paying 10 silver takes all 3 carried silver + 7 silver (700 bronze) from purse.
        var plan = NumismaticPurseBridge.planHybridBalance(1_550L, silver, carried, 10).orElseThrow();
        assertEquals(3, silver.value(plan.inventoryCoins()));
        assertEquals(7, silver.value(plan.purseCoins()));
        assertEquals(700L, plan.purseBronzeDelta());
        assertEquals(10, silver.value(plan.allCoins()));

        // Partial seizure up to 25 silver takes all 3 carried + 15 purse (= 18 silver, 1500 bronze), leaving 50 bronze untouched.
        var seizure = NumismaticPurseBridge.planSeizureBalance(1_550L, silver, carried, 25).orElseThrow();
        assertEquals(3, silver.value(seizure.inventoryCoins()));
        assertEquals(15, silver.value(seizure.purseCoins()));
        assertEquals(1_500L, seizure.purseBronzeDelta());
        assertEquals(18, silver.value(seizure.allCoins()));

        // Paying 19 silver exceeds 3 carried + 15 purse (= 18 silver).
        assertTrue(NumismaticPurseBridge.planHybridBalance(1_550L, silver, carried, 19).isEmpty());

        // Non-Numismatic emerald currency never touches purse.
        assertTrue(NumismaticPurseBridge.planHybridBalance(1_550L, Currency.emeralds(), List.of(), 1).isEmpty());
        assertTrue(NumismaticPurseBridge.planSeizureBalance(1_550L, Currency.emeralds(), List.of(), 10).isEmpty());
    }
}
