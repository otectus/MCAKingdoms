package dev.otectus.mcakingdoms.compat.mca;

import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McaVillageNameSyncTest {
    @Test
    void decideSynchronizesBothDirectionsWhilePreservingLongSettlementNames() {
        var initial = McaVillageNameSync.decide("Serenum Haven", null, "Oakwood", false);
        assertEquals(McaVillageNameSync.Action.PULL_FROM_MCA, initial.action());
        assertEquals("Oakwood", initial.targetName());
        assertEquals("Oakwood", initial.nextWatermark());

        var aligned = McaVillageNameSync.decide("Serenum Haven", "Serenum Haven", "Serenum Haven", false);
        assertEquals(McaVillageNameSync.Action.NOOP, aligned.action());

        var legacyAligned = McaVillageNameSync.decide("Serenum Haven", null, "Serenum Haven", false);
        assertEquals(McaVillageNameSync.Action.UPDATE_WATERMARK_ONLY, legacyAligned.action());
        assertEquals("Serenum Haven", legacyAligned.nextWatermark());

        var blueprintRename = McaVillageNameSync.decide("Serenum Haven", "Serenum Haven", "Greenhaven", false);
        assertEquals(McaVillageNameSync.Action.PULL_FROM_MCA, blueprintRename.action());
        assertEquals("Greenhaven", blueprintRename.targetName());
        assertEquals("Greenhaven", blueprintRename.nextWatermark());

        var lockedOverride = McaVillageNameSync.decide("Serenum Haven", "Serenum Haven", "Greenhaven", true);
        assertEquals(McaVillageNameSync.Action.PUSH_TO_MCA, lockedOverride.action());
        assertEquals("Serenum Haven", lockedOverride.targetName());

        var kingdomsRename = McaVillageNameSync.decide("Highwatch", "Serenum Haven", "Serenum Haven", false);
        assertEquals(McaVillageNameSync.Action.PUSH_TO_MCA, kingdomsRename.action());
        assertEquals("Highwatch", kingdomsRename.targetName());

        String longName = "Saint Bartholomew Upon The Misty Water";
        String mcaBounded = McaVillageNameSync.toMcaVillageName(longName);
        assertEquals(32, mcaBounded.length());
        var longStable = McaVillageNameSync.decide(longName, mcaBounded, mcaBounded, false);
        assertEquals(McaVillageNameSync.Action.NOOP, longStable.action());

        var longBlueprintRename = McaVillageNameSync.decide(longName, mcaBounded, "Riverrun", false);
        assertEquals(McaVillageNameSync.Action.PULL_FROM_MCA, longBlueprintRename.action());
        assertEquals("Riverrun", longBlueprintRename.targetName());
    }

    @Test
    void renameUpdatesWarfarePolityState() {
        UUID settlementId = new UUID(11, 22);
        UUID polityId = new UUID(33, 44);
        UUID leaderId = new UUID(55, 66);

        WarfareState warfare = new WarfareState();
        warfare.polities.put(polityId, new PolityModel.Polity(
                polityId, "Oakwood", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", settlementId, Set.of(settlementId),
                leaderId, "Oakwood Council", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:balanced", "mcakingdoms:default",
                Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));

        assertTrue(WarfareCommandService.syncSettlementRename(warfare, settlementId, "Oakwood", "Highwatch"));
        PolityModel.Polity updatedPolity = warfare.polities.get(polityId);
        assertEquals("Highwatch", updatedPolity.displayName());
        assertEquals("Highwatch Council", updatedPolity.leaderName());

        assertTrue(WarfareCommandService.syncSettlementKingdom(warfare, settlementId, "mcakingdoms:yew"));
        assertEquals("mcakingdoms:yew", warfare.polities.get(polityId).kingdomId());
        assertNull(McaVillageNameSync.decide("", null, "Oakwood", false).nextWatermark());
    }
}
