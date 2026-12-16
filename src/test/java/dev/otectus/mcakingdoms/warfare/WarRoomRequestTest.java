package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.warfare.domain.CoalitionEngine;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel;
import dev.otectus.mcakingdoms.warfare.domain.SiegeModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WarRoomRequestTest {
    @Test
    void keepsTheRequestAndOptionalSettlementIndependent() {
        // The old decoder mistook the first byte of the settlement UUID for a second presence flag.
        verifyRoundTrip(new UUID(1, 2), null);
        verifyRoundTrip(new UUID(3, 4), new UUID(0, 1234));
        verifyRoundTrip(new UUID(5, 6), new UUID(-1, 1234));
    }

    @Test
    void snapshotPacketRoundTripsInvisibleAndLongKingdomKey() {
        String longKey = "kingdom.mcakingdoms." + "k".repeat(120);
        var packet = new FieldCommandNetwork.WarRoomV2SnapshotPacket(
                new UUID(10, 20), false, "LIVING_WORLD", "preset:LIVING_WORLD",
                true, false, longKey, "Silverhold", false,
                2, 14, 250L, 640L, 1, 2, "CAPTAIN", 45, 1, 99L);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            FieldCommandNetwork.WarRoomV2SnapshotPacket.encode(packet, buf);
            var decoded = FieldCommandNetwork.WarRoomV2SnapshotPacket.decode(buf);
            assertEquals(packet, decoded);
            assertEquals(longKey, decoded.kingdomName());
            assertFalse(decoded.settlementVisible());
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }

    @Test
    void decodeMapRejectsNegativeAndOversizedCounts() {
        for (int badCount : new int[]{-1, 65}) {
            var buf = new FriendlyByteBuf(Unpooled.buffer());
            try {
                buf.writeBoolean(false);
                buf.writeVarLong(10L);
                buf.writeVarLong(1L);
                buf.writeVarInt(badCount);
                assertThrows(IllegalArgumentException.class, () -> FieldCommandNetwork.decodeMap(buf));
            } finally {
                buf.release();
            }
        }
    }

    @Test
    void summaryExcludesGlobalWarfareWhenPolityMissingAndUsesSiegesForUnderSiege() {
        WarfareState state = new WarfareState();
        UUID settlementA = new UUID(100, 1);
        UUID settlementB = new UUID(100, 2);
        UUID polityA = new UUID(200, 1);
        UUID polityB = new UUID(200, 2);
        UUID polityC = new UUID(200, 3);
        UUID warId = new UUID(300, 1);

        state.wars.put(warId, new DiplomacyModel.War(
                warId, null, DiplomacyModel.WarGoal.TERRITORIAL_CLAIM,
                polityA, polityB, Set.of(), Set.of(),
                settlementA, settlementA, Set.of(settlementA), false,
                DiplomacyModel.WarPhase.ACTIVE, 100L, 200L, 4000L, 0L, 0L,
                DiplomacyModel.ScoreLedger.zero(), DiplomacyModel.ExhaustionState.initial(0L),
                "default", "", 1L));
        UUID pactId = new UUID(400, 1);
        state.pacts.put(pactId, new CoalitionEngine.DiplomaticPact(
                pactId, CoalitionEngine.PactKind.DEFENSE_PACT,
                polityA, polityC, Set.of(polityA, polityC), 10L, 10000L, true, 1L));
        UUID siegeId = new UUID(500, 1);
        state.sieges.put(siegeId, SiegeModel.SiegeRecord.surveyAndAnnounce(
                siegeId, warId, settlementA, polityB, polityA,
                SiegeModel.SiegeLayout.OPEN_VILLAGE, 4, true,
                0, 64, 0, 16, 64, 16, 150L, 2400L));

        var unaligned = FieldCommandNetwork.summarizeSettlementWarfare(state, settlementB, null, true);
        assertEquals(0, unaligned.activeWars());
        assertEquals(0, unaligned.activePacts());
        assertFalse(unaligned.underSiege());

        var hidden = FieldCommandNetwork.summarizeSettlementWarfare(state, settlementA, polityA, false);
        assertEquals(0, hidden.activeWars());
        assertEquals(0, hidden.activePacts());
        assertFalse(hidden.underSiege());

        var besieged = FieldCommandNetwork.summarizeSettlementWarfare(state, settlementA, polityA, true);
        assertEquals(1, besieged.activeWars());
        assertEquals(1, besieged.activePacts());
        assertTrue(besieged.underSiege());

        var unbesiegedAllySettlement = FieldCommandNetwork.summarizeSettlementWarfare(state, settlementB, polityA, true);
        assertEquals(1, unbesiegedAllySettlement.activeWars());
        assertFalse(unbesiegedAllySettlement.underSiege());
    }

    private void verifyRoundTrip(UUID requestId, UUID settlement) {
        var request = new FieldCommandNetwork.RequestWarRoomV2Packet(requestId, settlement);
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            FieldCommandNetwork.RequestWarRoomV2Packet.encode(request, buf);
            assertEquals(request, FieldCommandNetwork.RequestWarRoomV2Packet.decode(buf));
            assertEquals(0, buf.readableBytes());
        } finally {
            buf.release();
        }
    }
}
