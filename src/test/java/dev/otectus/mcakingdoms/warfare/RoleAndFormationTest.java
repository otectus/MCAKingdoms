package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RoleAndFormationTest {
    @Test
    void allNineRolesAcrossThreeTiersHaveConsistentProgressionAndRequirements() {
        assertEquals(9, RoleCatalog.RoleFamily.values().length);
        assertEquals(27, RoleCatalog.allProfiles().size());

        var rangedT1 = RoleCatalog.profile("ranged_guard", 1);
        var rangedT3 = RoleCatalog.profile("ranged_guard", 3);
        assertTrue(rangedT1.ranged());
        assertEquals(24, rangedT1.defaultAmmo());
        assertTrue(rangedT3.defaultAmmo() > rangedT1.defaultAmmo());
        assertTrue(rangedT3.combatPower() > rangedT1.combatPower());

        var medic = RoleCatalog.profile("medic_bearer", 2);
        assertTrue(medic.defaultMedicalStock() > 0);
        assertFalse(medic.ranged());

        var mounted = RoleCatalog.profile("mounted_patrol", 1);
        assertTrue(mounted.mounted());

        var carrier = RoleCatalog.profile("quartermaster_carrier", 1);
        assertTrue(carrier.defaultCargoCapacity() >= 100);
    }

    @Test
    void allFiveFormationsComputeStableSlotsAndCompressThroughNarrowPasses() {
        for (ForceModel.Formation f : List.of(
                ForceModel.Formation.LINE,
                ForceModel.Formation.COLUMN,
                ForceModel.Formation.LOOSE_SPACING,
                ForceModel.Formation.COMPACT_GUARD,
                ForceModel.Formation.RING)) {
            var slots = FormationEngine.computeSlots(f, 8, 0.0, 1.5, false);
            assertEquals(8, slots.size(), "Missing slots for " + f);
            assertTrue(slots.get(0).leaderSlot());
        }

        // Narrow bridge/door compresses cleanly into single-file column with zero X offset at yaw 0.
        var compressed = FormationEngine.computeSlots(ForceModel.Formation.LINE, 5, 0.0, 1.5, true);
        assertEquals(5, compressed.size());
        for (int i = 0; i < compressed.size(); i++) {
            assertEquals(0.0, compressed.get(i).dx(), 1e-6);
            assertEquals(-i * 1.5, compressed.get(i).dz(), 1e-6);
        }
    }
}
