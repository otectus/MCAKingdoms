package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class WarfareStateDataTest {
    @Test
    void stateRoundTripsThroughNbtAndRedirectsSettlementMergesCleanly() {
        WarfareState original = new WarfareState();
        original.revision = 4L;
        original.clock.advance(72_500L);
        original.effectivePreset = "LIVING_WORLD";
        original.effectiveConfigSource = "preset:LIVING_WORLD";

        UUID sourceSettlement = UUID.randomUUID();
        UUID targetSettlement = UUID.randomUUID();
        UUID sourcePolityId = WarfareIds.polityForSettlement(sourceSettlement);
        UUID targetPolityId = WarfareIds.polityForSettlement(targetSettlement);

        PolityModel.Polity srcPolity = new PolityModel.Polity(
                sourcePolityId, "Alderford", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", sourceSettlement, Set.of(sourceSettlement),
                WarfareIds.councilLeaderId(sourceSettlement), "Alderford Council", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(),
                PolityModel.ControlMode.SOVEREIGN, PolityModel.ProtectionFlags.founding(1000L, 3), 1000L, 1L);
        PolityModel.Polity dstPolity = new PolityModel.Polity(
                targetPolityId, "Greybank", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", targetSettlement, Set.of(targetSettlement),
                WarfareIds.councilLeaderId(targetSettlement), "Greybank Council", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(),
                PolityModel.ControlMode.SOVEREIGN, PolityModel.ProtectionFlags.founding(1000L, 3), 1000L, 1L);

        original.polities.put(sourcePolityId, srcPolity);
        original.polities.put(targetPolityId, dstPolity);

        PolityModel.CensusSnapshot census = new PolityModel.CensusSnapshot(true, 12, 10, 4, 60L, 0L, "test", 1000L);
        original.settlements.put(sourceSettlement, new PolityModel.SettlementMilitaryProfile(
                sourceSettlement, "minecraft:overworld", 10, 64, 10, 48, sourcePolityId, null,
                "mcakingdoms:serenum", "", "", false, false, false, census,
                srcPolity.protection(), Set.of(targetPolityId), List.of(), 1000L, 1L));
        original.settlements.put(targetSettlement, new PolityModel.SettlementMilitaryProfile(
                targetSettlement, "minecraft:overworld", 200, 64, 200, 48, targetPolityId, null,
                "mcakingdoms:serenum", "", "", false, false, false, census,
                dstPolity.protection(), Set.of(sourcePolityId), List.of(), 1000L, 1L));

        UUID grantId = UUID.randomUUID();
        UUID captainId = UUID.randomUUID();
        original.grants.put(grantId, new AuthorityRules.AuthorityGrant(
                grantId, captainId, srcPolity.leaderId(), sourcePolityId, AuthorityRules.Role.CAPTAIN,
                AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.CAPTAIN),
                Set.of(sourceSettlement), Set.of(), 250L, 1000L, -1L, 1L, false, 0L, ""));
        original.appendHistory(sourcePolityId, sourceSettlement, "ENROLL", "warfare.mcakingdoms.history.polity_enrolled", List.of("Alderford"), true);
        original.validate();

        CompoundTag encoded = WarfareStateData.encode(original);
        WarfareStateData loadedData = WarfareStateData.load(encoded);
        assertTrue(loadedData.writable());
        WarfareState reloaded = loadedData.snapshot();
        assertEquals(72_500L, reloaded.clock.simTick());
        assertEquals(4L, reloaded.clock.dayNumber());
        assertEquals(2, reloaded.polities.size());
        assertEquals(List.of(sourceSettlement), reloaded.settlementsOfPolity(sourcePolityId));

        assertTrue(reloaded.redirectSettlement(sourceSettlement, targetSettlement));
        reloaded.validate();
        assertFalse(reloaded.settlements.containsKey(sourceSettlement));
        assertTrue(reloaded.settlements.containsKey(targetSettlement));
        assertTrue(reloaded.grants.get(grantId).scopedSettlements().contains(targetSettlement));
    }

    @Test
    void futureOrMalformedSchemaStaysReadOnlyAndPreservedUntouched() {
        CompoundTag future = new CompoundTag();
        future.putInt("Schema", 99);
        future.putString("Payload", "{\"futureField\":true}");
        future.putString("ExtraMarker", "keep-verbatim");

        WarfareStateData futureData = WarfareStateData.load(future);
        assertFalse(futureData.writable());
        assertFalse(futureData.isDirty());
        assertTrue(futureData.diagnostic().contains("read-only"));
        CompoundTag saved = futureData.save(new CompoundTag());
        assertEquals(99, saved.getInt("Schema"));
        assertEquals("{\"futureField\":true}", saved.getString("Payload"));
        assertEquals("keep-verbatim", saved.getString("ExtraMarker"));

        CompoundTag corrupt = new CompoundTag();
        corrupt.putInt("Schema", 1);
        corrupt.putString("Payload", "{broken");
        WarfareStateData corruptData = WarfareStateData.load(corrupt);
        assertFalse(corruptData.writable());
        assertEquals("{broken", corruptData.save(new CompoundTag()).getString("Payload"));
    }

    @Test
    void unloadedCensusNeverClaimsOffensiveEligibilityAndFoundingProtectionLastsThreeDays() {
        PolityModel.CensusSnapshot unverified = PolityModel.CensusSnapshot.unverified(500L, "unloaded");
        assertFalse(unverified.eligibleForOffensiveArmy());
        assertEquals(0, unverified.adults());

        PolityModel.ProtectionFlags prot = PolityModel.ProtectionFlags.founding(1000L, 3);
        assertTrue(prot.offensiveProtectedAt(1000L));
        assertTrue(prot.offensiveProtectedAt(72_999L));
        assertFalse(prot.offensiveProtectedAt(73_000L));
        assertTrue(prot.annexationProtectedAt(72_999L));
        assertFalse(prot.annexationProtectedAt(73_000L));
    }

    @Test
    void oversizedStateEncodesAsPayloadBytesAndSurvivesCompressedNbtRoundTrip() throws IOException {
        WarfareState large = new WarfareState();
        UUID polity = UUID.randomUUID();
        UUID seat = UUID.randomUUID();
        large.polities.put(polity, new PolityModel.Polity(
                polity, "Grand Federation", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", seat, Set.of(seat),
                WarfareIds.councilLeaderId(seat), "Council", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(),
                PolityModel.ControlMode.SOVEREIGN, PolityModel.ProtectionFlags.none(), 0L, 1L));
        for (int i = 0; i < 600; i++) {
            large.appendHistory(polity, seat, "TICK_" + i, "warfare.mcakingdoms.history.polity_enrolled",
                    List.of("Settlement-" + i + "-extended-name"), true);
        }
        large.validate();

        CompoundTag encoded = WarfareStateData.encode(large);
        assertTrue(encoded.contains("PayloadBytes", Tag.TAG_BYTE_ARRAY));
        assertFalse(encoded.contains("Payload"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(encoded, out);
        CompoundTag reread = NbtIo.readCompressed(new ByteArrayInputStream(out.toByteArray()), net.minecraft.nbt.NbtAccounter.unlimitedHeap());
        WarfareStateData reloaded = WarfareStateData.load(reread);
        assertTrue(reloaded.writable());
        assertEquals(600, reloaded.snapshot().history.size());
    }
}
