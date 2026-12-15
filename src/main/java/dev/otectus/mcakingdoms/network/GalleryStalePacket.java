package dev.otectus.mcakingdoms.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * Tells one client that its Book gallery is out of date (F11): the player learned of a settlement, or the server's
 * kingdom definitions were reloaded. It carries no data; the client asks again through the ordinary gallery request,
 * which the server answers from the viewer's own knowledge.
 */
public record GalleryStalePacket(Reason reason) implements CustomPacketPayload {
    public static final Type<GalleryStalePacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "gallery_stale"));
    public static final StreamCodec<FriendlyByteBuf, GalleryStalePacket> STREAM_CODEC =
            StreamCodec.ofMember(GalleryStalePacket::encode, GalleryStalePacket::decode);

    public enum Reason { KNOWLEDGE, DEFINITIONS }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static GalleryStalePacket decode(FriendlyByteBuf buffer) {
        int ordinal = buffer.readVarInt();
        if (ordinal < 0 || ordinal >= Reason.values().length) throw new IllegalArgumentException("Invalid gallery change reason " + ordinal);
        return new GalleryStalePacket(Reason.values()[ordinal]);
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeVarInt(reason.ordinal());
    }
}
