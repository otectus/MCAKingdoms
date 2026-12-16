package dev.otectus.mcakingdoms.core;

import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class SettlementRecordWatermarkTest {
    @Test
    void lastSyncedMcaNameRoundTripsSafelyWhenPresentOrAbsent() {
        SettlementRecord record = new SettlementRecord();
        record.id = new UUID(1, 2);
        record.dimension = TestKeys.overworld();
        record.anchor = new BlockPos(10, 64, 20);
        record.radius = 48;
        record.bounds = new SettlementBounds(-38, -28, 58, 68);
        record.kingdomId = new ResourceLocation("mcakingdoms", "serenum");
        record.displayName = "Serenum Haven";
        record.slug = new ResourceLocation("mcakingdoms", "serenum-haven");
        record.biomeAtCreation = new ResourceLocation("minecraft", "plains");
        record.assignmentSource = AssignmentSource.FALLBACK;
        record.detectionSource = DetectionSource.EXTERNAL;
        record.sourceId = new ResourceLocation("mcakingdoms", "mca");
        record.sourceKey = "minecraft:overworld#1";

        CompoundTag legacyTag = record.save();
        assertFalse(legacyTag.contains("LastSyncedMcaName"));
        SettlementRecord loadedLegacy = SettlementRecord.load(legacyTag, id -> TestKeys.overworld());
        assertNull(loadedLegacy.lastSyncedMcaName);

        record.lastSyncedMcaName = "Serenum Haven";
        record.lastSyncedMcaNames.put("minecraft:overworld#1", "Oakwood");
        record.lastSyncedMcaNames.put("minecraft:overworld#2", "Riverrun");
        CompoundTag syncedTag = record.save();
        assertEquals("Serenum Haven", syncedTag.getString("LastSyncedMcaName"));
        SettlementRecord loadedSynced = SettlementRecord.load(syncedTag, id -> TestKeys.overworld());
        assertEquals(record.lastSyncedMcaNames, loadedSynced.lastSyncedMcaNames);
        assertEquals("Serenum Haven", loadedSynced.lastSyncedMcaName);
    }
}
