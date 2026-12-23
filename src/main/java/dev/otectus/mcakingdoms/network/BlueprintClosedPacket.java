package dev.otectus.mcakingdoms.network;

import net.minecraft.network.FriendlyByteBuf;

/** C2S notification sent when a player closes MCA's BlueprintScreen so the server evicts their viewer session immediately. */
public record BlueprintClosedPacket() {
    static void encode(BlueprintClosedPacket packet, FriendlyByteBuf buf) {
    }

    static BlueprintClosedPacket decode(FriendlyByteBuf buf) {
        return new BlueprintClosedPacket();
    }
}
