package dev.otectus.mcakingdoms.client.maps;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The Xaero's share-format fields and the hue-first colour choice (verified against Xaero's Minimap 26.6.0's own share and parse code). */
class XaeroWaypointsTest {
    @Test void argumentsFollowXaerosShareFormat() {
        var args = XaeroWaypoints.arguments("Oak:field", new BlockPos(10, 64, -20), 6, "dim%0");
        assertArrayEquals(new String[]{"xaero_waypoint_add", "Oak^col^field", "O", "10", "64", "-20", "6", "false", "0", "Internal-overworld-waypoints"}, args);
        assertEquals("Internal-the_nether-waypoints", XaeroWaypoints.arguments("N", BlockPos.ZERO, 0, "dim%-1")[9]);
        assertEquals("Internal-the_end-waypoints", XaeroWaypoints.arguments("E", BlockPos.ZERO, 0, "dim%1")[9]);
        assertEquals("Internal-dim%aether$the_aether-waypoints", XaeroWaypoints.arguments("A", BlockPos.ZERO, 0, "dim%aether$the_aether")[9]);
        assertEquals("K", XaeroWaypoints.arguments("  ", BlockPos.ZERO, 0, "dim%0")[2]);
        assertEquals(10, XaeroWaypoints.arguments("x", BlockPos.ZERO, 0, "dim%0").length);
    }

    @Test void coloursPickTheNearestOfXaerosSixteen() {
        assertEquals(15, XaeroWaypoints.colour(0xFFFFFF));
        assertEquals(0, XaeroWaypoints.colour(0x000000));
        assertEquals(14, XaeroWaypoints.colour(0xE6C65C), "Serenum's gold is Xaero's yellow");
        assertEquals(12, XaeroWaypoints.colour(0xF04040));
        assertEquals(2, XaeroWaypoints.colour(0x315D3A), "Yew's green is Xaero's dark green, not grey");
        assertEquals(9, XaeroWaypoints.colour(0x9DB7D6), "Lunari's pale blue is Xaero's blue");
        assertEquals(7, XaeroWaypoints.colour(0x808080));
    }
}
