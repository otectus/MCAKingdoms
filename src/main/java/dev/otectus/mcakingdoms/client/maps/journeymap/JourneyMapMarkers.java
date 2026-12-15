package dev.otectus.mcakingdoms.client.maps.journeymap;

import dev.otectus.mcakingdoms.client.maps.ClientMapPoints;
import dev.otectus.mcakingdoms.network.MapPointsPacket.Point;
import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.display.DisplayType;
import journeymap.api.v2.client.display.MarkerOverlay;
import journeymap.api.v2.client.model.MapImage;
import journeymap.api.v2.common.waypoint.WaypointFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;

import java.util.List;

/**
 * Settlement markers on JourneyMap's full map and minimap: one non-persistent marker per settlement the player
 * discovered (a banner in its kingdom's colour, labelled with its name), redrawn when the server sends a new list. They
 * are overlays, never waypoints, so nothing is written into the player's JourneyMap data and JourneyMap's own setting for
 * this mod's markers hides them. {@link #addWaypoint} makes a real JourneyMap waypoint only when the player asks.
 */
public final class JourneyMapMarkers {
    static final String MOD = "mcakingdoms";
    static final ResourceLocation PIN = ResourceLocation.fromNamespaceAndPath(MOD, "textures/gui/map/settlement_pin.png");
    private static volatile IClientAPI api;
    private static volatile int shown;

    private JourneyMapMarkers() {
    }

    static void attach(IClientAPI client) {
        api = client;
        ClientMapPoints.listen(JourneyMapMarkers::draw);
        com.mojang.logging.LogUtils.getLogger().info("[MCA: Kingdoms] JourneyMap: discovered settlements are shown as markers");
    }

    public static boolean attached() {
        return api != null;
    }

    static void draw(List<Point> points) {
        var client = api;
        if (client == null) return;
        client.removeAll(MOD, DisplayType.Marker);
        shown = 0;
        if (!client.playerAccepts(MOD, DisplayType.Marker)) return;
        for (var p : points) {
            try {
                var icon = new MapImage(PIN, 16, 16).setColor(p.color() & 0xFFFFFF).centerAnchors().setDisplayWidth(16).setDisplayHeight(16);
                var marker = new MarkerOverlay(MOD, p.pos(), icon);
                marker.setDimension(ResourceKey.create(Registries.DIMENSION, p.dimension()));
                marker.setLabel(p.name());
                marker.setTitle(p.name());
                marker.setOverlayGroupName("MCA: Kingdoms");
                client.show(marker);
                shown++;
            } catch (Exception failure) {
                com.mojang.logging.LogUtils.getLogger().debug("[MCA: Kingdoms] JourneyMap marker skipped: {}", failure.toString());
            }
        }
    }

    /** Markers drawn at the last redraw (Server health on the client, acceptance runs). */
    public static int shown() {
        return shown;
    }

    /** Names of the waypoints MCA: Kingdoms added to JourneyMap for this player. */
    public static java.util.List<String> waypointNames() {
        var client = api;
        if (client == null) return java.util.List.of();
        return client.getWaypoints(MOD).stream().map(w -> w.getName()).toList();
    }

    /** A JourneyMap waypoint the player keeps, at the settlement; false when JourneyMap is not ready. */
    public static boolean addWaypoint(String name, BlockPos pos, ResourceLocation dimension, int color) {
        var client = api;
        if (client == null) return false;
        var waypoint = WaypointFactory.createWaypoint(MOD, pos, name, ResourceKey.create(Registries.DIMENSION, dimension), true);
        waypoint.setColor(color & 0xFFFFFF);
        client.addWaypoint(MOD, waypoint);
        return true;
    }
}
