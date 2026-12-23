package dev.otectus.mcakingdoms.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S notification sent when a player closes MCA's BlueprintScreen so the server evicts their viewer session immediately. */
public record BlueprintClosedPacket() implements CustomPacketPayload {
    public static final Type<BlueprintClosedPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "blueprint_closed"));
    public static final StreamCodec<FriendlyByteBuf, BlueprintClosedPacket> STREAM_CODEC =
            StreamCodec.unit(new BlueprintClosedPacket());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
