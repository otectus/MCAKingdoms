package dev.otectus.mcakingdoms.compat.maps;

import dev.otectus.mcakingdoms.network.MapPointsPacket.Point;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.*;
import java.util.function.UnaryOperator;

/**
 * Settlement markers in Antique Atlas 4, through the Surveyor map framework it draws from (verified against Surveyor
 * 1.2.4+1.20 and Antique Atlas 3.1.2+1.20, which run on Forge through Sinytra Connector). Each settlement a player
 * discovered becomes a Surveyor landmark owned by that player as Surveyor names them ({@code Surveyor.getUuid}: the
 * player's UUID, or Surveyor's fixed host id for the singleplayer owner) ({@code mcakingdoms:settlement/<id>}, with its position,
 * name and kingdom colour), which Surveyor saves and sends to that player only and Antique Atlas draws with the texture
 * {@code mcakingdoms:textures/atlas/marker/settlement.png}. A landmark of a settlement the player no longer sees is
 * removed. Reflection only: Surveyor's own member names survive Connector's remapping, and Minecraft types are the
 * runtime classes. Any missing member turns this bridge off with the reason; nothing else depends on it.
 */
public final class SurveyorLandmarks {
    static final String PREFIX = "settlement/";
    private static volatile String status = "Surveyor is not installed";
    private static Method summaryOf, landmarks, keySet, put, remove, removeAll, create, builderAdd, owner, landmarkId, surveyorId;
    private static Object posType, nameType, colorType;
    private static boolean bound;
    /** What was put for each player, so only changes are written. */
    private static final Map<UUID, Map<ResourceLocation, Point>> PUT = new HashMap<>();

    private SurveyorLandmarks() {
    }

    public static synchronized void setup() {
        if (bound || !ModList.get().isLoaded("surveyor")) return;
        try {
            Class<?> summary = Class.forName("folk.sisby.surveyor.WorldSummary");
            Class<?> world = Class.forName("folk.sisby.surveyor.landmark.WorldLandmarks");
            Class<?> landmark = Class.forName("folk.sisby.surveyor.landmark.Landmark");
            Class<?> types = Class.forName("folk.sisby.surveyor.landmark.component.LandmarkComponentTypes");
            Class<?> type = Class.forName("folk.sisby.surveyor.landmark.component.LandmarkComponentType");
            Class<?> builder = Class.forName("folk.sisby.surveyor.landmark.component.LandmarkComponentMap$Builder");
            summaryOf = summary.getMethod("of", Level.class);
            surveyorId = Class.forName("folk.sisby.surveyor.Surveyor").getMethod("getUuid", ServerPlayer.class);
            landmarks = summary.getMethod("landmarks");
            put = world.getMethod("put", landmark);
            remove = world.getMethod("remove", UUID.class, ResourceLocation.class);
            keySet = world.getMethod("contains", UUID.class, ResourceLocation.class);
            removeAll = world.getMethod("removeAll", java.util.function.Predicate.class);
            owner = landmark.getMethod("owner");
            landmarkId = landmark.getMethod("id");
            create = landmark.getMethod("create", UUID.class, ResourceLocation.class, UnaryOperator.class);
            builderAdd = builder.getMethod("add", type, Object.class);
            posType = types.getField("POS").get(null);
            nameType = types.getField("NAME").get(null);
            colorType = types.getField("COLOR").get(null);
            // Surveyor tracks landmarks only when a mod asks for them; MCA: Kingdoms produces them, so it asks (before worlds load).
            summary.getMethod("enableLandmarks").invoke(null);
            bound = true;
            status = "";
            com.mojang.logging.LogUtils.getLogger().info("[MCA: Kingdoms] Surveyor landmarks: discovered settlements are shown in Antique Atlas");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            status = "a Surveyor member is missing: " + failure;
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Surveyor settlement landmarks are off: {}", status);
        }
    }

    /** Empty when the bridge works; otherwise why not. */
    public static String status() {
        return status;
    }

    public static ResourceLocation id(UUID settlement) {
        return ResourceLocation.fromNamespaceAndPath("mcakingdoms", PREFIX + settlement);
    }

    /** Puts the player's landmarks that are new or changed and removes those no longer visible. Never throws. */
    public static void update(ServerPlayer player, List<Point> points) {
        if (!bound) return;
        var server = player.getServer();
        var now = new HashMap<ResourceLocation, Point>();
        for (var p : points) now.put(id(p.id()), p);
        try {
            UUID owner = owner(player);
            if (!PUT.containsKey(player.getUUID())) sweep(player, owner, now.keySet());
            var before = PUT.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
            for (var e : now.entrySet()) {
                if (e.getValue().equals(before.get(e.getKey()))) continue;
                ServerLevel level = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, e.getValue().dimension()));
                if (level == null) continue;
                Object world = landmarks.invoke(summaryOf.invoke(null, level));
                if (world == null) continue;
                Point p = e.getValue();
                UnaryOperator<Object> fill = b -> {
                    try {
                        builderAdd.invoke(b, posType, (BlockPos) p.pos());
                        builderAdd.invoke(b, nameType, (Component) Component.literal(p.name()));
                        builderAdd.invoke(b, colorType, (Integer) (p.color() & 0xFFFFFF));
                        return b;
                    } catch (ReflectiveOperationException failure) {
                        throw new IllegalStateException(failure);
                    }
                };
                put.invoke(world, create.invoke(null, owner, e.getKey(), fill));
                before.put(e.getKey(), p);
            }
            for (var gone : new ArrayList<>(before.keySet())) {
                if (now.containsKey(gone)) continue;
                Point p = before.remove(gone);
                ServerLevel level = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, p.dimension()));
                if (level == null) continue;
                Object world = landmarks.invoke(summaryOf.invoke(null, level));
                if (world != null && Boolean.TRUE.equals(keySet.invoke(world, owner, gone))) remove.invoke(world, owner, gone);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Settlement landmarks were not updated for {}: {}", player.getGameProfile().getName(), failure.toString());
            PUT.remove(player.getUUID());
        }
    }

    /**
     * First update of a player this session: removes, in every level, this player's settlement landmarks that Surveyor saved
     * earlier but the player no longer sees (a settlement merged away while the server was down).
     */
    private static void sweep(ServerPlayer player, UUID me, Set<ResourceLocation> keep) throws ReflectiveOperationException {
        java.util.function.Predicate<Object> stale = landmark -> {
            try {
                ResourceLocation id = (ResourceLocation) landmarkId.invoke(landmark);
                return me.equals(owner.invoke(landmark)) && id.getNamespace().equals("mcakingdoms") && id.getPath().startsWith(PREFIX) && !keep.contains(id);
            } catch (ReflectiveOperationException failure) {
                return false;
            }
        };
        for (ServerLevel level : player.getServer().getAllLevels()) {
            Object world = landmarks.invoke(summaryOf.invoke(null, level));
            if (world != null) removeAll.invoke(world, stale);
        }
    }

    /** The id Surveyor files this player's landmarks under. */
    public static UUID owner(ServerPlayer player) throws ReflectiveOperationException {
        return (UUID) surveyorId.invoke(null, player);
    }

    /** Test seam and status: what was last put for a player. */
    public static Set<ResourceLocation> put(UUID player) {
        return Set.copyOf(PUT.getOrDefault(player, Map.of()).keySet());
    }

    /** Forgets what was put for one player (logout); Surveyor keeps its own saved landmarks. */
    public static void forget(UUID player) {
        PUT.remove(player);
    }

    /** Forgets what was put (server stop); Surveyor keeps its own saved landmarks, which are rewritten as needed. */
    public static void clear() {
        PUT.clear();
    }
}
