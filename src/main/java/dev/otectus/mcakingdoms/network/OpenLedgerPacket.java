package dev.otectus.mcakingdoms.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record OpenLedgerPacket() implements CustomPacketPayload {
    public static final Type<OpenLedgerPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "open_ledger"));
    public static final StreamCodec<FriendlyByteBuf, OpenLedgerPacket> STREAM_CODEC =
            StreamCodec.ofMember(OpenLedgerPacket::encode, OpenLedgerPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static OpenLedgerPacket decode(FriendlyByteBuf ignored) {
        return new OpenLedgerPacket();
    }

    public void encode(FriendlyByteBuf ignored) {
    }
}
