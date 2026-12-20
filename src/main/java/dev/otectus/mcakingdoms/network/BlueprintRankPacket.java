package dev.otectus.mcakingdoms.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/**
 * Authoritative MCA Blueprint rank sync payload: carries earned MCA rank, office recognition floor, effective rank,
 * verified source office/kingdom metadata, local withholding flags, expiry and settlement revision (R2).
 */
public record BlueprintRankPacket(
        ResourceLocation dimension,
        int villageId,
        UUID settlementId,
        String settlementName,
        String kingdomNameKey,
        int earnedOrdinal,
        int officeOrdinal,
        int effectiveOrdinal,
        String officeSourceKey,
        boolean withheldOutlaw,
        boolean withheldSanction,
        long expiresAt,
        long revision) implements CustomPacketPayload {

    public static final Type<BlueprintRankPacket> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "blueprint_rank"));
    public static final StreamCodec<FriendlyByteBuf, BlueprintRankPacket> STREAM_CODEC =
            StreamCodec.ofMember(BlueprintRankPacket::encode, BlueprintRankPacket::decode);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void encode(BlueprintRankPacket packet, FriendlyByteBuf buf) {
        buf.writeResourceLocation(packet.dimension());
        buf.writeVarInt(packet.villageId());
        buf.writeBoolean(packet.settlementId() != null);
        if (packet.settlementId() != null) buf.writeUUID(packet.settlementId());
        buf.writeUtf(packet.settlementName() == null ? "" : packet.settlementName(), 128);
        buf.writeUtf(packet.kingdomNameKey() == null ? "" : packet.kingdomNameKey(), 128);
        buf.writeVarInt(packet.earnedOrdinal());
        buf.writeVarInt(packet.officeOrdinal());
        buf.writeVarInt(packet.effectiveOrdinal());
        buf.writeUtf(packet.officeSourceKey() == null ? "" : packet.officeSourceKey(), 128);
        buf.writeBoolean(packet.withheldOutlaw());
        buf.writeBoolean(packet.withheldSanction());
        buf.writeVarLong(packet.expiresAt());
        buf.writeVarLong(packet.revision());
    }

    public static BlueprintRankPacket decode(FriendlyByteBuf buf) {
        ResourceLocation dim = buf.readResourceLocation();
        int villageId = buf.readVarInt();
        UUID settlementId = buf.readBoolean() ? buf.readUUID() : null;
        String settlementName = buf.readUtf(128);
        String kingdomNameKey = buf.readUtf(128);
        int earned = buf.readVarInt();
        int office = buf.readVarInt();
        int effective = buf.readVarInt();
        String officeSourceKey = buf.readUtf(128);
        boolean withheldOutlaw = buf.readBoolean();
        boolean withheldSanction = buf.readBoolean();
        long expiresAt = buf.readVarLong();
        long revision = buf.readVarLong();
        return new BlueprintRankPacket(dim, villageId, settlementId, settlementName, kingdomNameKey,
                earned, office, effective, officeSourceKey, withheldOutlaw, withheldSanction, expiresAt, revision);
    }
}
