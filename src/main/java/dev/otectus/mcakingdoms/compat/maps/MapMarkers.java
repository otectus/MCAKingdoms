package dev.otectus.mcakingdoms.compat.maps;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.external.ExternalSettlementData;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import java.lang.reflect.*;
import java.util.*;

/**
 * Settlement markers on maps (Map Atlases shows them too), through Moonlight's dynamic server markers: whenever a map's
 * data goes to a player, Moonlight asks for markers, and MCA: Kingdoms answers with the settlements that player has
 * discovered (its own and other mods') inside that map, each named and flagged in its kingdom's colour. Nothing is saved
 * into the map, so a marker disappears with the setting, and MCA: Quests is not needed. Reflection only: without
 * Moonlight nothing here loads beyond this class, and a changed Moonlight member turns the markers off with its name.
 */
public final class MapMarkers {
    /** Game ticks a player's answer for one map is reused. */
    static final int CACHE_TICKS = 40;
    /** The most markers put on one map. */
    static final int LIMIT = 64;
    private static volatile String status = "Moonlight is not installed";
    private static Constructor<?> marker;
    private static Method typeOf, setPos, setName, setPersistent;
    private record Cached(long at, Set<Object> markers) { }
    private static final Map<String, Cached> CACHE = new HashMap<>();

    private MapMarkers() {
    }

    /** Registers the marker source with Moonlight, once, at common setup. */
    public static synchronized void setup() {
        if (!net.minecraftforge.fml.ModList.get().isLoaded("moonlight") || marker != null) return;
        try {
            Class<?> registry = Class.forName("net.mehvahdjukaar.moonlight.api.map.MapDataRegistry");
            Class<?> tri = Class.forName("net.mehvahdjukaar.moonlight.api.misc.TriFunction");
            Class<?> type = Class.forName("net.mehvahdjukaar.moonlight.api.map.type.MapDecorationType");
            Class<?> base = Class.forName("net.mehvahdjukaar.moonlight.api.map.markers.MapBlockMarker");
            Class<?> simple = Class.forName("net.mehvahdjukaar.moonlight.api.map.markers.SimpleMapBlockMarker");
            Method add = registry.getMethod("addDynamicServerMarkersEvent", tri);
            typeOf = registry.getMethod("getOptional", ResourceLocation.class);
            marker = simple.getConstructor(type);
            setPos = base.getMethod("setPos", BlockPos.class);
            setName = base.getMethod("setName", Component.class);
            setPersistent = base.getMethod("setPersistent", boolean.class);
            Object source = Proxy.newProxyInstance(MapMarkers.class.getClassLoader(), new Class<?>[]{tri}, (proxy, method, args) -> switch (method.getName()) {
                case "apply" -> markers((Player) args[0], (Integer) args[1], (MapItemSavedData) args[2]);
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                case "toString" -> "mcakingdoms settlement markers";
                default -> method.isDefault() ? InvocationHandler.invokeDefault(proxy, method, args) : null;
            });
            add.invoke(null, source);
            status = "";
            com.mojang.logging.LogUtils.getLogger().info("[MCA: Kingdoms] Moonlight map markers: discovered settlements are shown on maps");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            marker = null;
            status = "a Moonlight member is missing: " + failure;
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Settlement map markers are off: {}", status);
        }
    }

    /** Empty when markers work; otherwise why not. */
    public static String status() {
        if (!status.isEmpty()) return status;
        return Compat.on(Compat.MAP_MARKERS, true) ? "" : "turned off by compat.enableMapMarkers";
    }

    /** Moonlight's question: the markers for this player and map. Never throws (a failure gives no markers). */
    static Set<Object> markers(Player player, int mapId, MapItemSavedData data) {
        if (!(player instanceof ServerPlayer viewer) || data == null || !Compat.on(Compat.MAP_MARKERS, true)) return Set.of();
        try {
            long now = viewer.serverLevel().getGameTime();
            String key = viewer.getUUID() + "#" + mapId;
            var cached = CACHE.get(key);
            if (cached != null && now - cached.at() < CACHE_TICKS && now >= cached.at()) return cached.markers();
            var built = build(viewer, data);
            if (CACHE.size() > 4_096) CACHE.clear();
            CACHE.put(key, new Cached(now, built));
            return built;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return Set.of();
        }
    }

    private static Set<Object> build(ServerPlayer viewer, MapItemSavedData data) throws ReflectiveOperationException {
        var server = viewer.getServer();
        var level = server.getLevel(data.dimension);
        if (level == null) return Set.of();
        int half = 64 << data.scale;
        int minX = data.centerX - half, maxX = data.centerX + half, minZ = data.centerZ - half, maxZ = data.centerZ + half;
        var out = new LinkedHashSet<Object>();
        var service = McaKingdomsApi.get(server);
        var known = SettlementKnowledge.get(server).all(viewer, service, Optional.empty(), 4_096);
        for (var settlement : known) {
            if (out.size() >= LIMIT) break;
            var at = settlement.anchor();
            if (!settlement.dimension().equals(level.dimension()) || at.getX() < minX || at.getX() > maxX || at.getZ() < minZ || at.getZ() > maxZ) continue;
            add(out, settlement.kingdomId(), at, settlement.displayName());
        }
        var externals = ExternalSettlementData.get(server).known(viewer.getUUID());
        boolean all = viewer.hasPermissions(2); // operators see every settlement, as in the Ledger
        if (!externals.isEmpty() || all)
            for (var settlement : ExternalSettlementsApi.all(level)) {
                if (out.size() >= LIMIT) break;
                var at = settlement.center();
                if (!all && !externals.contains(settlement.id()) || at.getX() < minX || at.getX() > maxX || at.getZ() < minZ || at.getZ() > maxZ) continue;
                add(out, settlement.kingdom().orElse(null), at, settlement.displayName());
            }
        return Set.copyOf(out);
    }

    private static void add(Set<Object> out, ResourceLocation kingdom, BlockPos at, String name) throws ReflectiveOperationException {
        Optional<?> type = Optional.empty();
        if (kingdom != null && kingdom.getNamespace().equals("mcakingdoms"))
            type = (Optional<?>) typeOf.invoke(null, new ResourceLocation("mcakingdoms", "settlement_" + kingdom.getPath()));
        if (type.isEmpty()) type = (Optional<?>) typeOf.invoke(null, new ResourceLocation("mcakingdoms", "settlement"));
        if (type.isEmpty()) return;
        Object value = marker.newInstance(type.get());
        setPos.invoke(value, at.immutable());
        setName.invoke(value, Component.literal(name));
        setPersistent.invoke(value, false);
        out.add(value);
    }

    /** Forgets cached answers (a player left, the server stopped). */
    public static void clear() {
        CACHE.clear();
    }
}
