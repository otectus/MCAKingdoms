package dev.otectus.mcakingdoms.territory;

import dev.otectus.mcakingdoms.network.HomelandMapPacket;
import dev.otectus.mcakingdoms.network.HomelandMapRequestPacket;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Packet bounds, unsigned >127 palette index safety, malformed decode rejection,
 * and zero-seed-leakage verification for HomelandMapRequestPacket and HomelandMapPacket.
 */
class HomelandMapPacketTest {
    @Test
    void requestPacketRoundTripAndBounds() {
        HomelandMapRequestPacket req = new HomelandMapRequestPacket(77L, HomelandMapRequestPacket.ZOOM_16384, 5L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        HomelandMapRequestPacket.encode(req, buf);
        HomelandMapRequestPacket decoded = HomelandMapRequestPacket.decode(buf);
        assertEquals(req, decoded);

        assertThrows(IllegalArgumentException.class, () -> new HomelandMapRequestPacket(1L, 3, 0L));
        assertThrows(IllegalArgumentException.class, () -> new HomelandMapRequestPacket(1L, -1, 0L));

        FriendlyByteBuf forged = new FriendlyByteBuf(Unpooled.buffer());
        forged.writeLong(1L);
        forged.writeVarInt(99);
        forged.writeVarLong(0L);
        assertThrows(IllegalArgumentException.class, () -> HomelandMapRequestPacket.decode(forged));
    }

    @Test
    void packetRoundTripWith200EntryUnsignedPaletteAndMarkers() {
        List<HomelandMapPacket.PaletteEntry> palette = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            palette.add(new HomelandMapPacket.PaletteEntry(
                    ResourceLocation.fromNamespaceAndPath("test", "k_" + i),
                    "kingdom.test.k_" + i,
                    0x101010 + i * 7,
                    i != 199));
        }
        int[] corners = new int[HomelandMapPacket.CORNER_COUNT];
        for (int i = 0; i < corners.length; i++) {
            // Exercise indices >= 128 specifically to guarantee unsigned byte round-tripping.
            corners[i] = (i % 72) + 128;
        }
        List<HomelandMapPacket.MixedCell> mixed = List.of(
                new HomelandMapPacket.MixedCell((short) 0, 199),
                new HomelandMapPacket.MixedCell((short) 4095, 140)
        );
        List<HomelandMapPacket.Marker> markers = List.of(
                new HomelandMapPacket.Marker(UUID.randomUUID(), "Oakford", 120, -240,
                        ResourceLocation.fromNamespaceAndPath("test", "k_190"), 0xABCDEF, true)
        );

        HomelandMapPacket pkt = new HomelandMapPacket(
                9L,
                HomelandMapPacket.Status.READY,
                TerritoryMode.HOMELANDS,
                3L,
                14L,
                0,
                HomelandMapRequestPacket.ZOOM_8192,
                8192,
                ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"),
                100,
                -200,
                199,
                Optional.of(ResourceLocation.fromNamespaceAndPath("test", "k_199")),
                false,
                "Oakford",
                Optional.of(ResourceLocation.fromNamespaceAndPath("test", "k_190")),
                "kingdom.test.k_190",
                true,
                List.of("{\"text\":\"Government: Council\"}"),
                List.of("{\"text\":\"Controller: Yew\"}"),
                palette,
                corners,
                mixed,
                markers
        );

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        HomelandMapPacket.encode(pkt, buf);
        int sizeBytes = buf.readableBytes();
        assertTrue(sizeBytes < HomelandMapPacket.MAX_PAYLOAD_BYTES);

        HomelandMapPacket decoded = HomelandMapPacket.decode(buf);
        assertEquals(pkt.requestId(), decoded.requestId());
        assertEquals(199, decoded.exactPlayerPaletteIndex());
        assertEquals(199, decoded.mixedCells().get(0).centerPaletteIndex());
        assertArrayEquals(corners, decoded.corners());
        assertEquals(markers, decoded.markers());
        assertEquals(pkt.governmentLines(), decoded.governmentLines());
        assertEquals(pkt.controllerLines(), decoded.controllerLines());
    }

    @Test
    void rejectsOversizedOrOutOfRangePayloads() {
        List<HomelandMapPacket.PaletteEntry> validPalette = List.of(
                new HomelandMapPacket.PaletteEntry(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"), "k", 0x315D3A, true)
        );
        int[] badCorners = new int[HomelandMapPacket.CORNER_COUNT];
        badCorners[10] = 1; // out of range for 1-entry palette
        assertThrows(IllegalArgumentException.class, () -> new HomelandMapPacket(
                1L, HomelandMapPacket.Status.READY, TerritoryMode.HOMELANDS, 1L, 1L, 0,
                0, 4096, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"),
                0, 0, 0, Optional.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew")), true,
                "", Optional.empty(), "", false, List.of(), List.of(),
                validPalette, badCorners, List.of(), List.of()));

        // Oversized decoded packet rejected before reading full body
        FriendlyByteBuf giant = new FriendlyByteBuf(Unpooled.buffer(HomelandMapPacket.MAX_PAYLOAD_BYTES + 1024));
        giant.writeZero(HomelandMapPacket.MAX_PAYLOAD_BYTES + 64);
        assertThrows(IllegalArgumentException.class, () -> HomelandMapPacket.decode(giant));
    }

    @Test
    void encodedPacketNeverContainsRawSeedOrSeedCheck() {
        long secretSeed = 987654321987L;
        HomelandProfile profile = HomelandProfile.createV1(1L, 0, 0, 3072,
                List.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"), ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum")),
                secretSeed);
        HomelandV1 geo = new HomelandV1(secretSeed, "minecraft:overworld", 0, 0, 3072,
                List.of("mcakingdoms:yew", "mcakingdoms:serenum"));
        int[] corners = new int[HomelandMapPacket.CORNER_COUNT];
        for (int z = 0; z < 65; z++) {
            for (int x = 0; x < 65; x++) {
                corners[z * 65 + x] = geo.indexAt((x - 32) * 128, (z - 32) * 128);
            }
        }
        List<HomelandMapPacket.PaletteEntry> palette = geo.orderedIds().stream()
                .map(id -> new HomelandMapPacket.PaletteEntry(ResourceLocation.tryParse(id), "k", 0x336699, true))
                .toList();
        HomelandMapPacket pkt = new HomelandMapPacket(
                1L, HomelandMapPacket.Status.READY, TerritoryMode.HOMELANDS, 1L, 1L, 0,
                1, 8192, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), 0, 0, 0,
                Optional.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew")), true,
                "", Optional.empty(), "", false, List.of(), List.of(),
                palette, corners, List.of(), List.of());

        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        HomelandMapPacket.encode(pkt, buf);
        byte[] raw = new byte[buf.readableBytes()];
        buf.readBytes(raw);
        String text = new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1);
        assertFalse(text.contains(Long.toString(secretSeed)));
        assertFalse(text.contains(profile.seedCheck()));
    }
}
