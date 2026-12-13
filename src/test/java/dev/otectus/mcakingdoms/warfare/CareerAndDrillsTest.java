package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CareerAndDrillsTest {
    @Test
    void careerProgressionEnforcesAntiFarmReceiptsEquipmentReturnAndSeverance() {
        UUID playerId = UUID.randomUUID();
        UUID polityId = UUID.randomUUID();
        UUID townId = UUID.randomUUID();

        var career = CareerModel.ServiceCareer.enlist(playerId, polityId, townId, Set.of("standard_kit"), 1_000L);
        assertEquals(CareerModel.MilitaryRank.VOLUNTEER, career.rank());
        assertTrue(career.borrowedEquipmentOutstanding());

        // Trivial movement / self-created incident / friendly losses yield ZERO career merit.
        assertSame(career, career.recordVerifiedService(
                CareerModel.CareerEntryKind.DEFENSE, townId, "trivial:1", 25, true, false, 1_100L));
        assertSame(career, career.recordVerifiedService(
                CareerModel.CareerEntryKind.DEFENSE, townId, "ff:1", 25, false, true, 1_200L));

        // Verified delivery awards merit, duplicate receipt is ignored.
        career = career.recordVerifiedService(
                CareerModel.CareerEntryKind.DELIVERY, townId, "del:1", 60, false, false, 1_300L);
        assertEquals(CareerModel.MilitaryRank.REGULAR, career.rank());
        assertSame(career, career.recordVerifiedService(
                CareerModel.CareerEntryKind.DELIVERY, townId, "del:1", 60, false, false, 1_400L));

        // Promote to COMMISSIONED_CAPTAIN.
        career = career.recordVerifiedService(
                CareerModel.CareerEntryKind.RESCUE, townId, "res:1", 300, false, false, 2_000L);
        assertEquals(CareerModel.MilitaryRank.COMMISSIONED_CAPTAIN, career.rank());

        // Cannot honorably discharge while borrowed equipment is outstanding.
        final var beforeReturn = career;
        assertThrows(IllegalStateException.class, () -> beforeReturn.discharge(2_500L, 30L, false));

        // Return equipment then discharge honorably with pension.
        career = career.returnBorrowedEquipment(2_600L);
        assertFalse(career.borrowedEquipmentOutstanding());
        career = career.discharge(2_700L, 30L, false);
        assertFalse(career.activeDuty());
        assertEquals(30L, career.pensionAccrued());
    }

    @Test
    void allSixteenServiceTemplatesAndThreeRepeatableDrillsAreSupportedWithZeroCasualties() {
        assertEquals(16, ServiceEngine.ServiceKind.values().length);
        assertEquals(3, ServiceEngine.DrillKind.values().length);

        var bundle = AlderfordFixture.create(6, 6, 10_000L);
        WarfareState s = bundle.state();

        int trainedTotal = 0;
        for (ServiceEngine.DrillKind drill : ServiceEngine.DrillKind.values()) {
            trainedTotal += ServiceEngine.executeRepeatableDrill(s, bundle.alderfordCompanyId(), drill);
        }
        assertEquals(18, trainedTotal);
        for (UUID sid : bundle.attackerSoldierIds()) {
            var sr = s.soldiers.get(sid);
            assertEquals(ForceModel.SoldierStatus.FIT, sr.status(), "Drills must never kill or injure permanently");
            assertEquals(100, sr.readiness());
            assertTrue(sr.cohesion() >= 95);
        }
        assertTrue(ConservationVerifier.verify(s).valid());
    }
}
