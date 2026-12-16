package dev.otectus.mcakingdoms.compat.maps;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.external.ExternalSettlementData;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.network.MapPointsPacket;
import dev.otectus.mcakingdoms.network.MapPointsPacket.Point;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;

/**
 * The settlements each player may see on maps: those they discovered (every settlement for an operator, as in the
 * Ledger), of every source, nearest first. Every {@link #PERIOD} ticks per player the list is rebuilt and, when it
 * changed, sent to the client (JourneyMap markers, Xaero's waypoints on request) and given to the Surveyor landmark
 * bridge (Antique Atlas). {@code compat.enableMapMarkers} turns all of it off; turning it off clears the markers.
 */
public final class MapPoints {
    static final int PERIOD = 200;
    /** Colour of a settlement with no kingdom (the neutral emblem's parchment). */
    public static final int NEUTRAL = 0xC8B68A;
    private static final Map<UUID, Integer> SENT = new HashMap<>();

    private MapPoints() {
    }

    /** The points {@code player} may see now, nearest first in their dimension, at most {@link MapPointsPacket#LIMIT}. */
    public static List<Point> of(ServerPlayer player) {
        var server = player.getServer();
        var service = McaKingdomsApi.get(server);
        var out = new ArrayList<Point>();
        for (var s : SettlementKnowledge.get(server).all(player, service, Optional.empty(), 100_000)) {
            int color = service.getKingdom(s.kingdomId()).map(k -> k.uiColor()).orElse(NEUTRAL);
            out.add(new Point(s.id(), s.displayName(), s.dimension().location(), s.anchor(), s.kingdomId(), color, false));
        }
        var known = ExternalSettlementData.get(server).known(player.getUUID());
        boolean all = player.hasPermissions(2);
        if (!known.isEmpty() || all)
            for (var level : server.getAllLevels())
                for (var e : ExternalSettlementsApi.all(level)) {
                    if (!all && !known.contains(e.id())) continue;
                    int color = e.kingdom().flatMap(service::getKingdom).map(k -> k.uiColor()).orElse(NEUTRAL);
                    out.add(new Point(e.id(), e.displayName(), e.dimension().location(), e.center(), e.kingdom().orElse(SettlementSummary.NO_KINGDOM), color, true));
                }
        var here = player.level().dimension().location();
        var at = player.blockPosition();
        out.sort(Comparator.comparing((Point p) -> !p.dimension().equals(here)).thenComparingDouble(p -> p.pos().distSqr(at)).thenComparing(p -> p.id().toString()));
        return out.size() > MapPointsPacket.LIMIT ? List.copyOf(out.subList(0, MapPointsPacket.LIMIT)) : List.copyOf(out);
    }

    /** The point set without the order: a change of position alone (the player walking) is not a change. */
    static int fingerprint(List<Point> points) {
        var set = new HashSet<Point>(points);
        return set.hashCode();
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            tickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.MAP_POINTS, kdTimed);
        }
    }

    private static void tickTimed(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player) || player.tickCount % PERIOD != 37) return;
        refresh(player, false);
    }

    /** Rebuilds the player's points and sends them if they changed (or {@code force}). Never throws. */
    public static void refresh(ServerPlayer player, boolean force) {
        try {
            boolean on = Compat.on(Compat.MAP_MARKERS, true);
            List<Point> points = on ? of(player) : List.of();
            int print = fingerprint(points);
            Integer before = SENT.get(player.getUUID());
            if (!force && before != null && before == print) return;
            if (before == null && points.isEmpty() && !force) { SENT.put(player.getUUID(), print); return; }
            SENT.put(player.getUUID(), print);
            // Landmarks first: the singleplayer host's client resyncs Surveyor when this packet arrives (SurveyorHostRefresh).
            SurveyorLandmarks.update(player, points);
            NetworkHandler.sendMapPoints(player, new MapPointsPacket(points));
        } catch (IllegalStateException | LinkageError notReady) {
            // Discovery or the service is not ready; the next pass tries again.
        }
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        SENT.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        SENT.remove(event.getEntity().getUUID());
        SurveyorLandmarks.forget(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void settlementRenamed(dev.otectus.mcakingdoms.api.event.SettlementRenamedEvent event) {
        refreshOnlinePlayers(net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer());
    }

    @SubscribeEvent
    public static void settlementKingdomChanged(dev.otectus.mcakingdoms.api.event.SettlementKingdomChangedEvent event) {
        refreshOnlinePlayers(net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer());
    }

    public static void refreshOnlinePlayers(net.minecraft.server.MinecraftServer server) {
        if (server == null || !server.isSameThread()) return;
        SENT.clear();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            refresh(player, true);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        SENT.clear();
        SurveyorLandmarks.clear();
    }
}
