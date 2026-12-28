package dev.otectus.mcakingdoms.compat.townstead.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

public record TownsteadCivicRequestPacket(long requestId, ResourceLocation dimension, int villageId) {
    public TownsteadCivicRequestPacket {
        if (requestId < 1 || villageId < 0) throw new IllegalArgumentException("Invalid civic header request");
        Objects.requireNonNull(dimension, "dimension");
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeVarLong(requestId);
        buffer.writeResourceLocation(dimension);
        buffer.writeVarInt(villageId);
    }

    public static TownsteadCivicRequestPacket decode(FriendlyByteBuf buffer) {
        long reqId = buffer.readVarLong();
        ResourceLocation dim = ResourceLocation.tryParse(buffer.readUtf(128));
        if (dim == null) throw new IllegalArgumentException("Invalid civic dimension ResourceLocation");
        return new TownsteadCivicRequestPacket(reqId, dim, buffer.readVarInt());
    }
}
