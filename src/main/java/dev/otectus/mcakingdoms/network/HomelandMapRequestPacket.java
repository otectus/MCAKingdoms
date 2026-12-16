package dev.otectus.mcakingdoms.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S request for a player-centered Homelands map snapshot.
 * The client may supply only its request id, an allowlisted zoom index (0..2), and its last seen revision;
 * center coordinates and dimension are always selected authoritatively on the server.
 */
public record HomelandMapRequestPacket(long requestId, int zoomIndex, long clientKnownRevision) implements CustomPacketPayload {
    public static final Type<HomelandMapRequestPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "homeland_map_request"));
    public static final StreamCodec<FriendlyByteBuf, HomelandMapRequestPacket> STREAM_CODEC = StreamCodec.ofMember(HomelandMapRequestPacket::encode, HomelandMapRequestPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
    public static final int ZOOM_4096 = 0;
    public static final int ZOOM_8192 = 1;
    public static final int ZOOM_16384 = 2;
    public static final int MAX_ZOOM_INDEX = ZOOM_16384;

    public HomelandMapRequestPacket {
        if (zoomIndex < 0 || zoomIndex > MAX_ZOOM_INDEX) {
            throw new IllegalArgumentException("Disallowed homeland zoom index: " + zoomIndex);
        }
        if (clientKnownRevision < 0) {
            throw new IllegalArgumentException("Negative clientKnownRevision: " + clientKnownRevision);
        }
    }

    public static int spanForZoom(int zoomIndex) {
        return switch (zoomIndex) {
            case ZOOM_4096 -> 4096;
            case ZOOM_8192 -> 8192;
            case ZOOM_16384 -> 16384;
            default -> throw new IllegalArgumentException("Invalid zoomIndex: " + zoomIndex);
        };
    }

    public static int stepForZoom(int zoomIndex) {
        return switch (zoomIndex) {
            case ZOOM_4096 -> 64;
            case ZOOM_8192 -> 128;
            case ZOOM_16384 -> 256;
            default -> throw new IllegalArgumentException("Invalid zoomIndex: " + zoomIndex);
        };
    }

    public static void encode(HomelandMapRequestPacket packet, FriendlyByteBuf buf) {
        buf.writeLong(packet.requestId());
        buf.writeVarInt(packet.zoomIndex());
        buf.writeVarLong(packet.clientKnownRevision());
    }

    public static HomelandMapRequestPacket decode(FriendlyByteBuf buf) {
        long requestId = buf.readLong();
        int zoomIndex = buf.readVarInt();
        long knownRev = buf.readVarLong();
        return new HomelandMapRequestPacket(requestId, zoomIndex, knownRev);
    }
}
