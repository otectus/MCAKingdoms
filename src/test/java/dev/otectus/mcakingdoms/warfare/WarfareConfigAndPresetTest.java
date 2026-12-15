package dev.otectus.mcakingdoms.warfare;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WarfareConfigAndPresetTest {
    @Test
    void presetPrecedenceAndUpgradeSafetyRulesAreEnforced() {
        // Fresh world default uses LIVING_WORLD with NPC wars enabled, protected player interests, and no implicit PvP/property damage.
        var fresh = WarfareConfig.Presets.resolveEffectivePolicy(
                true, false, false, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD, false, false, false);
        assertEquals(WarfareConfig.Presets.WarfarePreset.LIVING_WORLD, fresh.preset());
        assertTrue(fresh.nativeWarfareActive());
        assertTrue(fresh.npcWarsEnabled());
        assertFalse(fresh.pvpAllowed());
        assertFalse(fresh.capitalTransferAllowed());
        assertFalse(fresh.propertyDamageAllowed());
        assertFalse(fresh.civilianCaptureAllowed());
        assertTrue(fresh.temporaryFieldworksAllowed());

        // Upgraded active world defaults to WITNESSED when no explicit world choice overrides it.
        var upgraded = WarfareConfig.Presets.resolveEffectivePolicy(
                true, true, false, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD, false, false, false);
        assertEquals(WarfareConfig.Presets.WarfarePreset.WITNESSED, upgraded.preset());
        assertTrue(upgraded.playerAdmissionRequiredForMajorConsequences());
        assertEquals("upgrade_default:WITNESSED", upgraded.source());

        // Frontier opt-in expands objectives, never implicitly allows PvP or capital transfer.
        var frontier = WarfareConfig.Presets.resolveEffectivePolicy(
                true, false, true, WarfareConfig.Presets.WarfarePreset.FRONTIER, false, false, false);
        assertEquals(WarfareConfig.Presets.WarfarePreset.FRONTIER, frontier.preset());
        assertTrue(frontier.expandedObjectives());
        assertFalse(frontier.pvpAllowed());
        assertFalse(frontier.capitalTransferAllowed());

        // Ambiguous upgrade falls back safely to peaceful hold with diagnostic notice.
        var ambiguous = WarfareConfig.Presets.resolveEffectivePolicy(
                true, true, false, WarfareConfig.Presets.WarfarePreset.FRONTIER, false, true, true);
        assertEquals(WarfareConfig.Presets.WarfarePreset.PEACEFUL, ambiguous.preset());
        assertFalse(ambiguous.npcWarsEnabled());
        assertTrue(ambiguous.diagnostics().contains("warfare.mcakingdoms.config.ambiguous_upgrade"));
        assertTrue(ambiguous.diagnostics().contains("warfare.mcakingdoms.config.legacy_armies_blocked"));
    }

    @Test
    void timingValidationRejectsActiveWindowsShorterThanObjectiveMinimum() {
        var valid = WarfareConfig.Limits.validateTiming(48_000L, 1_200L, 168_000L, 48_000L);
        assertTrue(valid.valid());

        var tooShort = WarfareConfig.Limits.validateTiming(48_000L, 1_200L, 24_000L, 48_000L);
        assertFalse(tooShort.valid());
        assertEquals("warfare.mcakingdoms.timing.active_window_too_short", tooShort.reasonKey());
        assertEquals(48_000L, tooShort.minimumRequiredActiveTicks());
    }
}
