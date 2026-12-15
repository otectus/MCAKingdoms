package dev.otectus.mcakingdoms.compat.maps;

import dev.otectus.mcakingdoms.network.MapPointsPacket;
import dev.otectus.mcakingdoms.network.MapPointsPacket.Point;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Client map points (0.4.0): the wire format, its bound, and a change test that ignores order (the player walking). */
class MapPointsTest {
    static Point point(String name, int x, boolean external) {
        return new Point(UUID.nameUUIDFromBytes(name.getBytes()), name, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), new BlockPos(x, 64, 0),
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum"), 0xE6C65C, external);
    }

    @Test void pointsSurviveTheWireAndAreBounded() {
        var packet = new MapPointsPacket(List.of(point("Oakfield", 10, false), point("Sainte-Honorine les-pâtures", -400, true)));
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            packet.encode(buffer);
            assertEquals(packet, MapPointsPacket.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally {
            buffer.release();
        }
        var many = new ArrayList<Point>();
        for (int i = 0; i < MapPointsPacket.LIMIT + 50; i++) many.add(point("S" + i, i, false));
        assertEquals(MapPointsPacket.LIMIT, new MapPointsPacket(many).points().size());
        assertEquals(128, point("x".repeat(400), 0, false).name().length());
    }

    @Test void theChangeTestIgnoresOrderButNotContent() {
        var a = point("A", 1, false); var b = point("B", 2, false);
        assertEquals(MapPoints.fingerprint(List.of(a, b)), MapPoints.fingerprint(List.of(b, a)), "walking reorders the list; that is not a change");
        assertNotEquals(MapPoints.fingerprint(List.of(a, b)), MapPoints.fingerprint(List.of(a)));
        var renamed = new Point(a.id(), "A renamed", a.dimension(), a.pos(), a.kingdom(), a.color(), false);
        assertNotEquals(MapPoints.fingerprint(List.of(a)), MapPoints.fingerprint(List.of(renamed)));
    }

    @Test void landmarkIdsAreStablePerSettlement() {
        UUID id = UUID.fromString("00000000-0000-0000-0000-000000000042");
        assertEquals("mcakingdoms:settlement/00000000-0000-0000-0000-000000000042", SurveyorLandmarks.id(id).toString());
    }
}
