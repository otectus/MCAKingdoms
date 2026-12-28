package dev.otectus.mcakingdoms.territory;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.compat.maps.MapPoints;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.interaction.Names;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.network.HomelandMapPacket;
import dev.otectus.mcakingdoms.network.HomelandMapRequestPacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.warfare.CampaignService;
import dev.otectus.mcakingdoms.warfare.WarfareRuntime;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Coordinates player-centered Homelands map requests using immutable layout snapshots on a bounded worker pool,
 * strict per-player cooldowns, and knowledge-/permission-filtered context lines.
 * Never loads chunks, creates settlement discoveries, or invokes Minecraft/registry APIs off the server thread.
 */
public final class HomelandMapService {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final long COOLDOWN_MILLIS = 1_000L;
    public static final int MAX_GLOBAL_QUEUE = 16;

    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
            1, 2, 30L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(MAX_GLOBAL_QUEUE),
            runnable -> {
                Thread thread = new Thread(runnable, "MCAKingdoms-HomelandMap");
                thread.setDaemon(true);
                return thread;
            },
            new ThreadPoolExecutor.AbortPolicy()
    );

    private static final AtomicInteger IN_FLIGHT_GLOBAL = new AtomicInteger();
    private static final Map<UUID, PlayerLimit> PLAYER_LIMITS = new ConcurrentHashMap<>();

    private static final class PlayerLimit {
        long lastRequestMillis;
        long activeRequestId;
    }

    private record WorkSnapshot(
            UUID playerUuid,
            MinecraftServer server,
            long requestId,
            int zoomIndex,
            int spanBlocks,
            int stepBlocks,
            ResourceKey<Level> dimension,
            int playerX,
            int playerZ,
            long layoutRevision,
            long definitionsRevision,
            HomelandLayout layout,
            List<HomelandMapPacket.PaletteEntry> palette,
            int exactPlayerIndex,
            Optional<ResourceLocation> playerHomelandId,
            boolean playerHomelandDefined,
            String localSettlementName,
            Optional<ResourceLocation> localKingdomId,
            String localKingdomKey,
            boolean localDiffersFromHomeland,
            List<String> governmentLines,
            List<String> controllerLines,
            List<HomelandMapPacket.Marker> markers
    ) {
    }

    private HomelandMapService() {
    }

    public static void handleRequest(ServerPlayer player, HomelandMapRequestPacket request) {
        if (player == null || request == null) return;
        MinecraftServer server = player.getServer();
        if (server == null || server.isStopped()) return;

        int zoomIndex = request.zoomIndex();
        int spanBlocks = HomelandMapRequestPacket.spanForZoom(zoomIndex);
        int stepBlocks = HomelandMapRequestPacket.stepForZoom(zoomIndex);
        ResourceKey<Level> dimKey = player.level().dimension();
        ResourceLocation dimLoc = dimKey.location();
        int playerX = player.blockPosition().getX();
        int playerZ = player.blockPosition().getZ();

        KingdomsService rawService;
        try {
            rawService = McaKingdomsApi.get(server);
        } catch (IllegalStateException notReady) {
            NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                    request.requestId(), HomelandMapPacket.Status.UNAVAILABLE, TerritoryMode.HOMELANDS,
                    0L, 0L, 0, zoomIndex, dimLoc, playerX, playerZ, "", Optional.empty(), "", List.of(), List.of()));
            return;
        }
        if (!(rawService instanceof KingdomsServiceImpl impl)) {
            NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                    request.requestId(), HomelandMapPacket.Status.UNAVAILABLE, TerritoryMode.HOMELANDS,
                    0L, 0L, 0, zoomIndex, dimLoc, playerX, playerZ, "", Optional.empty(), "", List.of(), List.of()));
            return;
        }

        var diag = impl.getHomelandDiagnostic();
        long defsRevision = Math.max(0L, impl.revision());
        Optional<HomelandProfile> profileOpt = diag.profile();
        long layoutRevision = profileOpt.map(HomelandProfile::layoutRevision).orElse(0L);

        LocalContext localCtx = captureLocalContext(server, impl, player, Optional.empty(), Optional.empty());

        if (diag.effectiveMode() == TerritoryMode.BIOME) {
            NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                    request.requestId(), HomelandMapPacket.Status.BIOME_MODE, TerritoryMode.BIOME,
                    layoutRevision, defsRevision, 0, zoomIndex, dimLoc, playerX, playerZ,
                    localCtx.settlementName, localCtx.kingdomId, localCtx.kingdomKey,
                    localCtx.governmentLines, localCtx.controllerLines));
            return;
        }

        if (diag.state() == KingdomsServiceImpl.HomelandState.PENDING_INIT) {
            NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                    request.requestId(), HomelandMapPacket.Status.PENDING, diag.effectiveMode(),
                    layoutRevision, defsRevision, 0, zoomIndex, dimLoc, playerX, playerZ,
                    localCtx.settlementName, localCtx.kingdomId, localCtx.kingdomKey,
                    localCtx.governmentLines, localCtx.controllerLines));
            return;
        }

        Optional<HomelandLayout> layoutOpt = impl.layoutFor(dimKey);
        if (diag.state() != KingdomsServiceImpl.HomelandState.READY || layoutOpt.isEmpty()) {
            NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                    request.requestId(), HomelandMapPacket.Status.UNAVAILABLE, diag.effectiveMode(),
                    layoutRevision, defsRevision, 0, zoomIndex, dimLoc, playerX, playerZ,
                    localCtx.settlementName, localCtx.kingdomId, localCtx.kingdomKey,
                    localCtx.governmentLines, localCtx.controllerLines));
            return;
        }

        long now = System.currentTimeMillis();
        PlayerLimit limit = PLAYER_LIMITS.computeIfAbsent(player.getUUID(), ignored -> new PlayerLimit());
        synchronized (limit) {
            if (limit.activeRequestId != 0L) {
                NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                        request.requestId(), HomelandMapPacket.Status.COOLDOWN, diag.effectiveMode(),
                        layoutRevision, defsRevision, 250, zoomIndex, dimLoc, playerX, playerZ,
                        localCtx.settlementName, localCtx.kingdomId, localCtx.kingdomKey,
                        localCtx.governmentLines, localCtx.controllerLines));
                return;
            }
            long elapsed = now - limit.lastRequestMillis;
            if (limit.lastRequestMillis > 0 && elapsed < COOLDOWN_MILLIS) {
                int remaining = (int) Math.min(Integer.MAX_VALUE, COOLDOWN_MILLIS - elapsed);
                NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                        request.requestId(), HomelandMapPacket.Status.COOLDOWN, diag.effectiveMode(),
                        layoutRevision, defsRevision, remaining, zoomIndex, dimLoc, playerX, playerZ,
                        localCtx.settlementName, localCtx.kingdomId, localCtx.kingdomKey,
                        localCtx.governmentLines, localCtx.controllerLines));
                return;
            }
            if (IN_FLIGHT_GLOBAL.get() >= MAX_GLOBAL_QUEUE) {
                NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                        request.requestId(), HomelandMapPacket.Status.COOLDOWN, diag.effectiveMode(),
                        layoutRevision, defsRevision, 500, zoomIndex, dimLoc, playerX, playerZ,
                        localCtx.settlementName, localCtx.kingdomId, localCtx.kingdomKey,
                        localCtx.governmentLines, localCtx.controllerLines));
                return;
            }
            limit.lastRequestMillis = now;
            limit.activeRequestId = request.requestId();
            IN_FLIGHT_GLOBAL.incrementAndGet();
        }

        HomelandLayout layout = layoutOpt.get();
        WorkSnapshot snapshot = captureWorkSnapshot(server, impl, player, request.requestId(),
                zoomIndex, spanBlocks, stepBlocks, dimKey, playerX, playerZ, layoutRevision, defsRevision, layout);

        try {
            WORKER.execute(() -> runOffThread(snapshot));
        } catch (RuntimeException rejected) {
            releaseInFlight(player.getUUID(), request.requestId());
            NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                    request.requestId(), HomelandMapPacket.Status.COOLDOWN, diag.effectiveMode(),
                    layoutRevision, defsRevision, 500, zoomIndex, dimLoc, playerX, playerZ,
                    snapshot.localSettlementName(), snapshot.localKingdomId(), snapshot.localKingdomKey(),
                    snapshot.governmentLines(), snapshot.controllerLines()));
        }
    }

    /** Synchronous test helper exercising exact palette, local context, marker visibility, and grid building without Netty. */
    public static Optional<HomelandMapPacket> buildReadyPacketForTesting(ServerPlayer player, int zoomIndex) {
        if (player == null || player.getServer() == null) return Optional.empty();
        MinecraftServer server = player.getServer();
        if (!(McaKingdomsApi.get(server) instanceof KingdomsServiceImpl impl)) return Optional.empty();
        var diag = impl.getHomelandDiagnostic();
        ResourceKey<Level> dimKey = player.level().dimension();
        Optional<HomelandLayout> layoutOpt = impl.layoutFor(dimKey);
        if (diag.effectiveMode() != TerritoryMode.HOMELANDS
                || diag.state() != KingdomsServiceImpl.HomelandState.READY
                || diag.profile().isEmpty()
                || layoutOpt.isEmpty()) {
            return Optional.empty();
        }
        int spanBlocks = HomelandMapRequestPacket.spanForZoom(zoomIndex);
        int stepBlocks = HomelandMapRequestPacket.stepForZoom(zoomIndex);
        WorkSnapshot snapshot = captureWorkSnapshot(
                server, impl, player, 1L, zoomIndex, spanBlocks, stepBlocks,
                dimKey, player.blockPosition().getX(), player.blockPosition().getZ(),
                diag.profile().get().layoutRevision(), Math.max(0L, impl.revision()), layoutOpt.get());
        return Optional.of(buildPacket(snapshot));
    }

    private static WorkSnapshot captureWorkSnapshot(
            MinecraftServer server,
            KingdomsServiceImpl impl,
            ServerPlayer player,
            long requestId,
            int zoomIndex,
            int spanBlocks,
            int stepBlocks,
            ResourceKey<Level> dimKey,
            int playerX,
            int playerZ,
            long layoutRevision,
            long defsRevision,
            HomelandLayout layout
    ) {
        List<ResourceLocation> orderedIds = layout.orderedIds();
        List<HomelandMapPacket.PaletteEntry> palette = new ArrayList<>(orderedIds.size());
        for (ResourceLocation id : orderedIds) {
            Optional<KingdomView> kv = impl.getKingdom(id);
            boolean defined = kv.map(KingdomView::defined).orElse(false);
            int color = kv.map(KingdomView::uiColor).orElse(MapPoints.NEUTRAL);
            String translationKey = kv.map(KingdomView::translationKey).orElse("kingdom.mcakingdoms.missing");
            palette.add(new HomelandMapPacket.PaletteEntry(id, translationKey, color, defined));
        }

        int exactIdx = layout.indexAt(playerX, playerZ);
        ResourceLocation exactId = orderedIds.get(exactIdx);
        boolean exactDefined = palette.get(exactIdx).defined();

        LocalContext localCtx = captureLocalContext(server, impl, player, Optional.of(exactId), Optional.of(exactDefined));
        List<HomelandMapPacket.Marker> markers = captureAuthorizedMarkers(server, impl, player, dimKey,
                playerX, playerZ, spanBlocks, layout);

        return new WorkSnapshot(
                player.getUUID(), server, requestId, zoomIndex, spanBlocks, stepBlocks,
                dimKey, playerX, playerZ, layoutRevision, defsRevision, layout,
                palette, exactIdx, Optional.of(exactId), exactDefined,
                localCtx.settlementName, localCtx.kingdomId, localCtx.kingdomKey, localCtx.differs,
                localCtx.governmentLines, localCtx.controllerLines, markers
        );
    }

    private static HomelandMapPacket buildPacket(WorkSnapshot snapshot) {
        HomelandLayout.GridSample grid = snapshot.layout.sampleGrid(
                snapshot.playerX, snapshot.playerZ, snapshot.stepBlocks);
        int[] corners = new int[grid.corners().length];
        for (int i = 0; i < grid.corners().length; i++) {
            corners[i] = grid.corners()[i] & 0xFF;
        }
        List<HomelandMapPacket.MixedCell> mixed = new ArrayList<>(grid.mixedCells().size());
        for (HomelandLayout.MixedCell cell : grid.mixedCells()) {
            mixed.add(new HomelandMapPacket.MixedCell(cell.cellIndex(), cell.centerPaletteIndex() & 0xFF));
        }
        return new HomelandMapPacket(
                snapshot.requestId,
                HomelandMapPacket.Status.READY,
                TerritoryMode.HOMELANDS,
                snapshot.layoutRevision,
                snapshot.definitionsRevision,
                0,
                snapshot.zoomIndex,
                snapshot.spanBlocks,
                snapshot.dimension.location(),
                snapshot.playerX,
                snapshot.playerZ,
                snapshot.exactPlayerIndex,
                snapshot.playerHomelandId,
                snapshot.playerHomelandDefined,
                snapshot.localSettlementName,
                snapshot.localKingdomId,
                snapshot.localKingdomKey,
                snapshot.localDiffersFromHomeland,
                snapshot.governmentLines,
                snapshot.controllerLines,
                snapshot.palette,
                corners,
                mixed,
                snapshot.markers
        );
    }

    private static void runOffThread(WorkSnapshot snapshot) {
        try {
            HomelandMapPacket packet = buildPacket(snapshot);
            snapshot.server.execute(() -> deliverIfValid(snapshot, packet));
        } catch (RuntimeException failure) {
            LOGGER.warn("[MCA: Kingdoms] Homeland map worker failed for request {}: {}", snapshot.requestId, failure.toString());
            snapshot.server.execute(() -> {
                releaseInFlight(snapshot.playerUuid, snapshot.requestId);
                ServerPlayer online = snapshot.server.getPlayerList().getPlayer(snapshot.playerUuid);
                if (online != null) {
                    NetworkHandler.sendHomelandMap(online, HomelandMapPacket.statusOnly(
                            snapshot.requestId, HomelandMapPacket.Status.UNAVAILABLE, TerritoryMode.HOMELANDS,
                            snapshot.layoutRevision, snapshot.definitionsRevision, 0, snapshot.zoomIndex,
                            snapshot.dimension.location(), snapshot.playerX, snapshot.playerZ,
                            snapshot.localSettlementName, snapshot.localKingdomId, snapshot.localKingdomKey,
                            snapshot.governmentLines, snapshot.controllerLines));
                }
            });
        }
    }

    private static void deliverIfValid(WorkSnapshot snapshot, HomelandMapPacket packet) {
        try {
            if (snapshot.server.isStopped()) return;
            PlayerLimit limit = PLAYER_LIMITS.get(snapshot.playerUuid);
            if (limit == null) return;
            synchronized (limit) {
                if (limit.activeRequestId != snapshot.requestId) {
                    return;
                }
            }
            ServerPlayer player = snapshot.server.getPlayerList().getPlayer(snapshot.playerUuid);
            if (player == null || player.hasDisconnected() || !player.level().dimension().equals(snapshot.dimension)) {
                return;
            }
            if (!(McaKingdomsApi.get(snapshot.server) instanceof KingdomsServiceImpl impl)) {
                return;
            }
            var diag = impl.getHomelandDiagnostic();
            if (diag.effectiveMode() != TerritoryMode.HOMELANDS
                    || diag.state() != KingdomsServiceImpl.HomelandState.READY
                    || diag.profile().isEmpty()
                    || diag.profile().get().layoutRevision() != snapshot.layoutRevision
                    || impl.revision() != snapshot.definitionsRevision) {
                NetworkHandler.sendHomelandMap(player, HomelandMapPacket.statusOnly(
                        snapshot.requestId, HomelandMapPacket.Status.UNAVAILABLE, diag.effectiveMode(),
                        diag.profile().map(HomelandProfile::layoutRevision).orElse(0L),
                        impl.revision(), 0, snapshot.zoomIndex, snapshot.dimension.location(),
                        snapshot.playerX, snapshot.playerZ, "", Optional.empty(), "", List.of(), List.of()));
                return;
            }
            NetworkHandler.sendHomelandMap(player, packet);
        } finally {
            releaseInFlight(snapshot.playerUuid, snapshot.requestId);
        }
    }

    private static void releaseInFlight(UUID playerId, long requestId) {
        PlayerLimit limit = PLAYER_LIMITS.get(playerId);
        if (limit == null) {
            return;
        }
        synchronized (limit) {
            if (limit.activeRequestId == requestId) {
                limit.activeRequestId = 0L;
                IN_FLIGHT_GLOBAL.updateAndGet(v -> v > 0 ? v - 1 : 0);
            }
        }
    }

    public static void forgetPlayer(UUID playerId) {
        if (playerId == null) return;
        PlayerLimit removed = PLAYER_LIMITS.remove(playerId);
        if (removed != null) {
            synchronized (removed) {
                if (removed.activeRequestId != 0L) {
                    removed.activeRequestId = 0L;
                    IN_FLIGHT_GLOBAL.updateAndGet(v -> v > 0 ? v - 1 : 0);
                }
            }
        }
    }

    public static void invalidateServer(MinecraftServer server) {
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            PlayerLimit limit = PLAYER_LIMITS.get(player.getUUID());
            if (limit != null) {
                synchronized (limit) {
                    if (limit.activeRequestId != 0L) {
                        limit.activeRequestId = 0L;
                        IN_FLIGHT_GLOBAL.updateAndGet(v -> v > 0 ? v - 1 : 0);
                    }
                }
            }
        }
    }

    public static void clearServer(MinecraftServer server) {
        invalidateServer(server);
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            PLAYER_LIMITS.remove(player.getUUID());
        }
    }

    public static void clearAll() {
        PLAYER_LIMITS.clear();
        IN_FLIGHT_GLOBAL.set(0);
    }

    /**
     * Populates a Hub {@code "homeland"} JSON context block using the exact same regional lookup
     * and permission-checked government/controller lines as {@link HomelandMapPacket}. Never creates discoveries.
     */
    public static JsonObject hubContextJson(MinecraftServer server, ServerPlayer player, Optional<SettlementView> here) {
        JsonObject obj = new JsonObject();
        if (!(McaKingdomsApi.get(server) instanceof KingdomsServiceImpl impl)) {
            obj.addProperty("mode", TerritoryMode.HOMELANDS.name());
            obj.addProperty("state", "UNAVAILABLE");
            return obj;
        }
        var diag = impl.getHomelandDiagnostic();
        obj.addProperty("mode", diag.effectiveMode().name());
        obj.addProperty("state", diag.state().name());
        if (diag.effectiveMode() == TerritoryMode.HOMELANDS && diag.state() == KingdomsServiceImpl.HomelandState.READY) {
            var lookup = impl.lookupHomeland(player.level().dimension(),
                    player.blockPosition().getX(), player.blockPosition().getZ());
            lookup.kingdomId().ifPresent(hlId -> {
                obj.addProperty("homelandId", hlId.toString());
                String key = impl.getKingdom(hlId).map(KingdomView::translationKey).orElse("kingdom.mcakingdoms.missing");
                obj.addProperty("homelandKey", key);
                obj.addProperty("homelandDefined", lookup.defined());
                here.ifPresent(s -> obj.addProperty("differsFromHomeland", !s.kingdomId().equals(hlId)));
            });
        }
        here.ifPresent(s -> {
            LocalContext ctx = captureLocalContext(server, impl, player, Optional.empty(), Optional.empty());
            JsonArray gov = new JsonArray();
            ctx.governmentLines.forEach(gov::add);
            obj.add("governmentLines", gov);
            JsonArray ctrl = new JsonArray();
            ctx.controllerLines.forEach(ctrl::add);
            obj.add("controllerLines", ctrl);
            try {
                var ov = dev.otectus.mcakingdoms.api.external.ExternalPoliticalApi.overlapForSettlement(server, s);
                if (ov.status() == dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.ProviderAvailability.READY && ov.hasOverlap()) {
                    JsonObject ext = new JsonObject();
                    ext.addProperty("provider", ov.providerId());
                    ext.addProperty("overlap", ov.overlap().name());
                    ext.addProperty("totalChunks", ov.totalSettlementChunks());
                    JsonArray nations = new JsonArray();
                    for (var n : ov.overlappingNations()) {
                        JsonObject nj = new JsonObject();
                        nj.addProperty("id", n.nationId().toString());
                        nj.addProperty("name", n.displayLabel());
                        nj.addProperty("color", n.color());
                        nj.addProperty("atWar", n.atWar());
                        nj.addProperty("chunks", ov.claimedChunksByNation().getOrDefault(n.nationId(), 0));
                        nations.add(nj);
                    }
                    ext.add("nations", nations);
                    obj.add("externalPolitical", ext);
                }
            } catch (RuntimeException ignored) { }
        });
        return obj;
    }

    private record LocalContext(
            String settlementName,
            Optional<ResourceLocation> kingdomId,
            String kingdomKey,
            boolean differs,
            List<String> governmentLines,
            List<String> controllerLines
    ) {
    }

    private static LocalContext captureLocalContext(MinecraftServer server, KingdomsServiceImpl impl, ServerPlayer player,
                                                    Optional<ResourceLocation> exactHomelandId, Optional<Boolean> exactDefined) {
        Optional<SettlementView> rawHere = impl.getSettlementAt(player.serverLevel(), player.blockPosition());
        if (rawHere.isEmpty()) {
            return new LocalContext("", Optional.empty(), "", false, List.of(), List.of());
        }
        SettlementView s = rawHere.get();
        if (!SettlementKnowledge.get(server).visible(player, s.id())) {
            // Opening or refreshing UI/Hub must not reveal undiscovered settlements or create discoveries.
            return new LocalContext("", Optional.empty(), "", false, List.of(), List.of());
        }
        String kingdomKey = impl.getKingdom(s.kingdomId()).map(KingdomView::translationKey)
                .orElse("kingdom.mcakingdoms.missing");
        ResourceLocation resolvedHomeland = exactHomelandId.orElse(null);
        if (resolvedHomeland == null && impl.effectiveTerritoryMode() == TerritoryMode.HOMELANDS) {
            var lookup = impl.lookupHomeland(player.level().dimension(),
                    player.blockPosition().getX(), player.blockPosition().getZ());
            if (lookup.state() == KingdomsServiceImpl.HomelandState.READY && lookup.kingdomId().isPresent()) {
                resolvedHomeland = lookup.kingdomId().get();
            }
        }
        boolean differs = resolvedHomeland != null && !s.kingdomId().equals(resolvedHomeland);

        List<String> govLines = new ArrayList<>();
        List<String> ctrlLines = new ArrayList<>();
        try {
            var realmSettlement = OptionalRealmsHook.get().civicSettlement(server, s.id());
            var nativeOverview = WarfareCommandService.get(server).queryOverview(player, s.id());
            var control = CampaignService.get(server).control(player, s.id());

            if (realmSettlement.isPresent()) {
                govLines.add(Component.Serializer.toJson(Component.translatableWithFallback(
                        "screen.mcakingdoms.homelands.government.realm",
                        "Government: %s", realmSettlement.get().realmName()), RegistryAccess.EMPTY));
            } else if (nativeOverview.isPresent()) {
                var o = nativeOverview.get();
                govLines.add(Component.Serializer.toJson(Component.translatableWithFallback(
                        "screen.mcakingdoms.homelands.government.polity",
                        "Government: %s (%s)",
                        o.polityName(), Names.words(o.origin().name())), RegistryAccess.EMPTY));
            } else {
                var gov = KingdomsPoliticsApi.get(server).government(s.kingdomId().toString());
                if (gov.isPresent()) {
                    String title = gov.get().constitution().title();
                    if (title == null || title.isBlank()) title = Names.words(gov.get().profileId());
                    govLines.add(Component.Serializer.toJson(Component.translatableWithFallback(
                            "screen.mcakingdoms.homelands.government.kingdom",
                            "Government: %s", title), RegistryAccess.EMPTY));
                }
            }

            if (control.isPresent()) {
                var c = control.get();
                ctrlLines.add(Component.Serializer.toJson(Component.translatableWithFallback(
                        "screen.mcakingdoms.homelands.controller.held",
                        "Controller: %s%s",
                        c.nativeController(),
                        c.contested() ? Component.translatableWithFallback("warfare.mcakingdoms.room.contested", " — under siege")
                                : Component.empty()), RegistryAccess.EMPTY));
            } else if (nativeOverview.isPresent()) {
                var o = nativeOverview.get();
                boolean standingInside = player.hasPermissions(2) || impl.getSettlementAt(player.serverLevel(), player.blockPosition())
                        .filter(at -> at.id().equals(s.id())).isPresent();
                if (standingInside) {
                    if (o.controlMode() == PolityModel.ControlMode.OCCUPIED) {
                        ctrlLines.add(Component.Serializer.toJson(Component.translatableWithFallback(
                                "screen.mcakingdoms.homelands.controller.occupied",
                                "Controller: Occupied (%s)", o.polityName()), RegistryAccess.EMPTY));
                    } else if (WarfareRuntime.get(server).binding(s.id()).isPresent()) {
                        ctrlLines.add(Component.Serializer.toJson(Component.translatableWithFallback(
                                "screen.mcakingdoms.homelands.controller.polity",
                                "Controller: %s", o.polityName()), RegistryAccess.EMPTY));
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Unavailable optional warfare/politics providers must never block Homeland view.
        }

        return new LocalContext(s.displayName(), Optional.of(s.kingdomId()), kingdomKey, differs,
                List.copyOf(govLines), List.copyOf(ctrlLines));
    }

    private static List<HomelandMapPacket.Marker> captureAuthorizedMarkers(
            MinecraftServer server, KingdomsServiceImpl impl, ServerPlayer player,
            ResourceKey<Level> dimension, int centerX, int centerZ, int spanBlocks, HomelandLayout layout) {
        int half = spanBlocks / 2 + 256;
        int minX = centerX - half;
        int maxX = centerX + half;
        int minZ = centerZ - half;
        int maxZ = centerZ + half;

        List<SettlementView> visible = SettlementKnowledge.get(server).all(player, impl, Optional.empty(), 100_000);
        List<SettlementView> inWindow = visible.stream()
                .filter(s -> s.dimension().equals(dimension))
                .filter(s -> {
                    int ax = s.anchor().getX();
                    int az = s.anchor().getZ();
                    return ax >= minX && ax <= maxX && az >= minZ && az <= maxZ;
                })
                .sorted(Comparator.comparingDouble((SettlementView s) -> {
                    double dx = (double) s.anchor().getX() - centerX;
                    double dz = (double) s.anchor().getZ() - centerZ;
                    return dx * dx + dz * dz;
                }).thenComparing(SettlementView::id))
                .limit(HomelandMapPacket.MAX_MARKERS)
                .toList();

        List<HomelandMapPacket.Marker> out = new ArrayList<>(inWindow.size());
        for (SettlementView s : inWindow) {
            int color = impl.getKingdom(s.kingdomId()).map(KingdomView::uiColor).orElse(MapPoints.NEUTRAL);
            ResourceLocation regional = layout.at(s.anchor().getX(), s.anchor().getZ());
            boolean differs = !s.kingdomId().equals(regional);
            out.add(new HomelandMapPacket.Marker(
                    s.id(), s.displayName(), s.anchor().getX(), s.anchor().getZ(),
                    s.kingdomId(), color, differs));
        }
        return List.copyOf(out);
    }
}
