package dev.otectus.mcakingdoms.network;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The settlements a player may see on client-side maps (JourneyMap, Xaero's): those they discovered, of every source,
 * nearest first, at most {@link #LIMIT}. The whole list replaces the previous one; an empty list clears the markers. Sent
 * only when it changes (0.4.0).
 */
public record MapPointsPacket(List<Point> points) implements CustomPacketPayload {
    public static final Type<MapPointsPacket> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "map_points"));
    public static final StreamCodec<FriendlyByteBuf, MapPointsPacket> STREAM_CODEC =
            StreamCodec.ofMember(MapPointsPacket::encode, MapPointsPacket::decode);
    public static final int LIMIT = 1_024;

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    /** One settlement: its id, name as written, dimension, anchor, kingdom (or {@code mcakingdoms:none}) and its colour. */
    public record Point(UUID id, String name, ResourceLocation dimension, BlockPos pos, ResourceLocation kingdom, int color, boolean external) {
        public Point {
            Objects.requireNonNull(id); Objects.requireNonNull(dimension); Objects.requireNonNull(kingdom);
            name = name == null ? "" : name.length() > 128 ? name.substring(0, 128) : name;
            pos = Objects.requireNonNull(pos).immutable();
        }
    }

    public MapPointsPacket {
        points = List.copyOf(points.stream().limit(LIMIT).toList());
    }

    public static MapPointsPacket decode(FriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        if (count < 0 || count > LIMIT) throw new IllegalArgumentException("Invalid map point count " + count);
        var points = new ArrayList<Point>(count);
        for (int i = 0; i < count; i++)
            points.add(new Point(buffer.readUUID(), buffer.readUtf(128), buffer.readResourceLocation(), buffer.readBlockPos(),
                    buffer.readResourceLocation(), buffer.readInt(), buffer.readBoolean()));
        return new MapPointsPacket(points);
    }

    public void encode(FriendlyByteBuf buffer) {
        buffer.writeVarInt(points.size());
        for (var p : points) {
            buffer.writeUUID(p.id()); buffer.writeUtf(p.name(), 128); buffer.writeResourceLocation(p.dimension()); buffer.writeBlockPos(p.pos());
            buffer.writeResourceLocation(p.kingdom()); buffer.writeInt(p.color()); buffer.writeBoolean(p.external());
        }
    }
}
