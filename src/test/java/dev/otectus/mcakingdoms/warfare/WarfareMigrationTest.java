package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.mobilization.MobilizationSavedData;
import dev.otectus.mcakingdoms.warfare.service.WarfareMigrationService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class WarfareMigrationTest {
    @Test
    void doubleMigrationIsStrictlyIdempotentConvertsDeadlinesAndPreservesFutureSchemas() throws Exception {
        WarfareState nativeState = new WarfareState();
        nativeState.clock.advance(10_000L);

        CampaignState legacyCamp = new CampaignState();
        UUID settlementId = UUID.randomUUID();
        UUID claimId = UUID.randomUUID();
        UUID campId = UUID.randomUUID();
        UUID accordId = UUID.randomUUID();
        long worldTime = 50_000L;
        legacyCamp.campaigns.put(campId, new CampaignState.Campaign(
                campId, settlementId, claimId, "att_fac", "def_fac", "mcakingdoms:serenum",
                UUID.randomUUID(), CampaignState.Goal.RELIEF_ACCESS,
                worldTime + 600L, worldTime + 72_600L, CampaignState.Phase.ACTIVE, 1L,
                CampaignState.Relation.ENEMY, "Open crossing"));
        legacyCamp.accords.put(accordId, new CampaignState.Accord(
                accordId, settlementId, "att_fac", "def_fac",
                "mcakingdoms:serenum", "mcakingdoms:nord",
                CampaignState.Relation.NEUTRAL, CampaignState.Relation.ENEMY, CampaignState.Relation.ENEMY,
                Map.of("att_fac", UUID.randomUUID(), "def_fac", UUID.randomUUID()),
                CampaignState.TreatyPhase.ACTIVE, CampaignState.Sovereignty.RECOGNIZED,
                "mcakingdoms:serenum", worldTime + 48_000L, 1L, claimId, "att_fac", "Crossing Accord"));

        ControlState legacyCtrl = new ControlState();
        legacyCtrl.bindings.put(settlementId, new ControlState.Binding(
                settlementId, claimId, 4, 8, "mcakingdoms:serenum", "def_fac",
                ControlState.Condition.CONTROLLED, 1L,
                List.of(new ControlState.Entry(1L, worldTime, "def_fac", ControlState.Condition.CONTROLLED))));

        // Preview leaves state unchanged.
        var preview = WarfareMigrationService.applyOnState(nativeState.snapshot(), legacyCamp, legacyCtrl, List.of(), worldTime, true, "preview");
        assertTrue(preview.dryRun());
        assertEquals(3, preview.newlyImported());

        // First import migrates cleanly using remaining deadline ticks (never truncating).
        var first = WarfareMigrationService.applyOnState(nativeState, legacyCamp, legacyCtrl, List.of(), worldTime, false, "test_upgrade");
        assertEquals(3, first.newlyImported());
        assertEquals(0, first.alreadyImported());
        assertEquals(1, nativeState.wars.size());
        var migratedWar = nativeState.wars.values().iterator().next();
        assertEquals(10_000L + 600L, migratedWar.noticeUntilTick());
        assertEquals(10_000L + 72_600L, migratedWar.activeUntilTick());
        assertEquals(1, nativeState.treaties.size());

        // Running migration a second time is strictly idempotent (zero new imports, zero duplicates).
        int receiptCountBefore = nativeState.receipts.size();
        var second = WarfareMigrationService.applyOnState(nativeState, legacyCamp, legacyCtrl, List.of(), worldTime, false, "test_upgrade_2");
        assertEquals(0, second.newlyImported());
        assertEquals(3, second.alreadyImported());
        assertEquals(1, nativeState.wars.size());
        assertEquals(1, nativeState.treaties.size());
        assertEquals(receiptCountBefore, nativeState.receipts.size());

        // Test real captured 0.4.2 fixtures when present in build/v050-evidence/fixtures/ (A16, A17).
        Path r3Control = Path.of("build/v050-evidence/fixtures/v042-r3/world/data/mcakingdoms_control.dat");
        if (Files.isRegularFile(r3Control)) {
            CompoundTag ctrlTag = NbtIo.readCompressed(r3Control, net.minecraft.nbt.NbtAccounter.unlimitedHeap());
            // v042-r3 fixture's final boot was r3-future (Schema=99) -> must remain strictly read-only!
            ControlSavedData r3Loaded = ControlSavedData.load(ctrlTag.getCompound("data"));
            assertFalse(r3Loaded.writable(), "r3-future fixture with Schema=99 must stay read-only");
        }
        Path milControl = Path.of("build/v050-evidence/fixtures/v042-military/world/data/mcakingdoms_control.dat");
        Path milCamp = Path.of("build/v050-evidence/fixtures/v042-military/world/data/mcakingdoms_campaigns.dat");
        if (Files.isRegularFile(milControl) && Files.isRegularFile(milCamp)) {
            ControlSavedData milCtrl = ControlSavedData.load(NbtIo.readCompressed(milControl, net.minecraft.nbt.NbtAccounter.unlimitedHeap()).getCompound("data"));
            CampaignSavedData milCampaign = CampaignSavedData.load(NbtIo.readCompressed(milCamp, net.minecraft.nbt.NbtAccounter.unlimitedHeap()).getCompound("data"));
            assertTrue(milCtrl.writable());
            assertTrue(milCampaign.writable());
            WarfareState fixtureTarget = new WarfareState();
            var f1 = WarfareMigrationService.applyOnState(
                    fixtureTarget, milCampaign.currentSnapshot(), milCtrl.currentSnapshot(), List.of(), 0L, false, "v042_mil_1");
            var f2 = WarfareMigrationService.applyOnState(
                    fixtureTarget, milCampaign.currentSnapshot(), milCtrl.currentSnapshot(), List.of(), 0L, false, "v042_mil_2");
            assertEquals(f1.newlyImported(), f2.alreadyImported());
            assertEquals(0, f2.newlyImported());
        }

        // Future schema preservation on legacy + native stores (A17).
        CompoundTag future = new CompoundTag();
        future.putInt("Schema", 77);
        future.putString("Payload", "{\"future\":true}");
        assertFalse(WarfareStateData.load(future).writable());
    }
}
