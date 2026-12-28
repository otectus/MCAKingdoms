package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import dev.otectus.mcakingdoms.realm.world.PopulationService;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies Phase 1C (T-15): exact grievance raise/ease/cap rules, 40% tax cannot alone reach uprising threshold (75),
 * lowering levy eases tax burden, isolated war losses decay after two quiet days, and idempotent legitimacy deltas.
 */
class GrievanceRulesTest {
    @Test
    void fortyPercentTaxCapsAtSixtyAndLowTaxEasesIt() {
        RealmState s = new RealmState();
        UUID realmId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        Polity.Realm realm = new Polity.Realm();
        realm.id = realmId;
        realm.name = "Oakridge";
        realm.capital = settlementId;
        realm.settlements.add(settlementId);
        s.realms.put(realmId, realm);
        s.sovereignty.put(settlementId, realmId);

        Life life = new Life();
        life.settlement = settlementId;
        s.life.put(settlementId, life);

        FiscalModel.Ordinance highTax = new FiscalModel.Ordinance();
        highTax.productionLevyBp = 4000; // 40% -> +6/day
        highTax.tradeTaxBp = 500;
        highTax.businessTaxBp = 500;
        Fiscal.publish(s, realmId, highTax, 0L, "test");

        for (int day = 1; day <= 15; day++) {
            s.clock = day * RealmState.DAY;
            PopulationService.applyDailyGrievanceRules(s, settlementId, realmId, life);
        }
        assertEquals(60, life.grievances.get(GrievanceKind.TAX_BURDEN).weight,
                "40% levy must cap TAX_BURDEN at 60");
        assertTrue(life.grievance < 75, "Tax burden alone must never reach the uprising threshold of 75");

        // Lower levy back to 10% -> eases by 3 per day
        FiscalModel.Ordinance normalTax = new FiscalModel.Ordinance();
        normalTax.productionLevyBp = 1000;
        normalTax.tradeTaxBp = 500;
        normalTax.businessTaxBp = 500;
        Fiscal.publish(s, realmId, normalTax, s.clock, "test");

        s.clock += RealmState.DAY;
        PopulationService.applyDailyGrievanceRules(s, settlementId, realmId, life);
        assertEquals(57, life.grievances.get(GrievanceKind.TAX_BURDEN).weight,
                "10% levy must ease TAX_BURDEN by 3 per day");
    }

    @Test
    void warLossesDecayAfterTwoQuietDaysAndLegitimacyAppliesOncePerEvent() {
        RealmState s = new RealmState();
        UUID realmId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        Polity.Realm realm = new Polity.Realm();
        realm.id = realmId;
        realm.name = "Oakridge";
        realm.capital = settlementId;
        realm.legitimacy = 50;
        s.realms.put(realmId, realm);

        Life life = new Life();
        life.settlement = settlementId;
        s.life.put(settlementId, life);

        s.clock = RealmState.DAY;
        PopulationService.raise(s, life, GrievanceKind.WAR_LOSSES, 10, "battle");
        assertEquals(10, life.grievances.get(GrievanceKind.WAR_LOSSES).weight);

        // Day 2: only 1 quiet day -> no decay yet
        s.clock = 2 * RealmState.DAY;
        PopulationService.applyDailyGrievanceRules(s, settlementId, realmId, life);
        assertEquals(10, life.grievances.get(GrievanceKind.WAR_LOSSES).weight);

        // Days 3..7: >= 2 quiet days -> decays by 2/day back to zero
        for (int i = 0; i < 5; i++) {
            s.clock += RealmState.DAY;
            PopulationService.applyDailyGrievanceRules(s, settlementId, realmId, life);
        }
        assertNull(life.grievances.get(GrievanceKind.WAR_LOSSES),
                "Isolated war losses grievance must decay to zero after quiet days");

        // Idempotent legitimacy delta
        PopulationService.adjustLegitimacyOnce(s, realmId, "defend:e1", 3);
        PopulationService.adjustLegitimacyOnce(s, realmId, "defend:e1", 3);
        assertEquals(53, realm.legitimacy, "Legitimacy event receipt must apply exactly once");
    }
}
