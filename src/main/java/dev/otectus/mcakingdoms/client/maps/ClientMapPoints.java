package dev.otectus.mcakingdoms.client.maps;

import dev.otectus.mcakingdoms.network.MapPointsPacket;
import dev.otectus.mcakingdoms.network.MapPointsPacket.Point;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * The settlements this player may see on client-side maps, as the server last sent them (0.4.0). Map backends
 * (JourneyMap markers) listen and redraw; the Ledger's "Add as map waypoint" reads colours from here. Cleared when the
 * player leaves the server, so nothing carries over to another world.
 */
public final class ClientMapPoints {
    private static volatile List<Point> points = List.of();
    private static final List<Consumer<List<Point>>> LISTENERS = new CopyOnWriteArrayList<>();

    private ClientMapPoints() {
    }

    public static void receive(MapPointsPacket packet) {
        points = packet.points();
        notifyListeners();
    }

    public static List<Point> points() {
        return points;
    }

    public static Optional<Point> point(UUID settlement) {
        for (var p : points) if (p.id().equals(settlement)) return Optional.of(p);
        return Optional.empty();
    }

    /** The Antique Atlas host resync (singleplayer/LAN host only), when Surveyor is installed. */
    public static void installHostRefresh() {
        SurveyorHostRefresh.install();
    }

    /** Adds a listener and gives it the current points at once. */
    public static void listen(Consumer<List<Point>> listener) {
        LISTENERS.add(listener);
        listener.accept(points);
    }

    private static void notifyListeners() {
        for (var listener : LISTENERS) {
            try {
                listener.accept(points);
            } catch (RuntimeException | LinkageError failure) {
                com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] A map backend could not draw settlements: {}", failure.toString());
            }
        }
    }

    @SubscribeEvent
    public static void loggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
        points = List.of();
        notifyListeners();
    }
}
