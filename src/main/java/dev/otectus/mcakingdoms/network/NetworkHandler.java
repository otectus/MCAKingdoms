package dev.otectus.mcakingdoms.network;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public final class NetworkHandler {
    /**
     * 6: ledger search, sort and position (LedgerRequestPacket/LedgerPagePacket) and the Book's kingdom gallery.
     * 7 (0.3.0): the gallery-stale notice (GalleryStalePacket), political notices and office badges.
     * 8 (0.4.0): settlement summaries carry other mods' settlements and waystone lines; the Ledger's external filter; the
     * discovered settlements for client-side maps (MapPointsPacket).
     * 9 (0.5.1): ambient notices (AmbientNoticePacket), direct task opens (InteractionNetwork), WarRoomV2 server sync.
     * 10 (0.5.2): Connected Homelands map request/response payloads (HomelandMapRequestPacket/HomelandMapPacket).
     * 12 (0.5.4): MCA Blueprint office rank synchronization payload (BlueprintRankPacket).
     * 13 (0.6.2): C2S MCA Blueprint close eviction notification (BlueprintClosedPacket).
     * 14 (0.6.3): S2C synced server rules payload (EffectiveRulesPacket).
     */
    private static final String PROTOCOL = "14";
    /** The Ledger filter that lists other mods' settlements (Millénaire, MineColonies) the reader has discovered. */
    public static final ResourceLocation EXTERNAL_FILTER = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "external");
    private static final int PAGE_SIZE_WITH_SENTINEL = 21;
    private static final int MAX_OFFSET = 1_000_000;
    private static final int REQUEST_COOLDOWN_TICKS = 4;
    private static final AtomicLong CLIENT_REQUEST_IDS = new AtomicLong();
    private static boolean initialized;
    private static final Map<UUID, Integer> LAST_LEDGER_REQUEST = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> LAST_RETRY_RESPONSE = new ConcurrentHashMap<>();
    private static final Map<UUID, Integer> LAST_GALLERY_REQUEST = new ConcurrentHashMap<>();

    private static volatile Consumer<LedgerPagePacket> ledgerPageReceiver = ignored -> { };
    private static volatile Consumer<OverlayPacket> overlayReceiver = ignored -> { };
    private static volatile Runnable openLedgerReceiver = () -> { };
    private static volatile Consumer<GuideKingdomsPacket> galleryReceiver = ignored -> { };
    private static volatile Consumer<GalleryStalePacket> galleryStaleReceiver = ignored -> { };
    private static volatile Consumer<PoliticalNoticePacket> noticeReceiver = ignored -> { };
    private static volatile Consumer<OfficeBadgePacket> badgeReceiver = ignored -> { };
    private static volatile Consumer<MapPointsPacket> mapPointsReceiver = ignored -> { };
    private static volatile Consumer<AmbientNoticePacket> ambientNoticeReceiver = ignored -> { };
    private static volatile Consumer<HomelandMapPacket> homelandMapReceiver = ignored -> { };
    private static volatile Consumer<BlueprintRankPacket> blueprintRankReceiver = ignored -> { };
    private static volatile Consumer<EffectiveRulesPacket> effectiveRulesReceiver = ignored -> { };

    private NetworkHandler() {
    }

    public static synchronized void init(IEventBus modBus) {
        if (initialized) return;
        initialized = true;
        modBus.addListener(NetworkHandler::registerPayloads);
        dev.otectus.mcakingdoms.politics.PoliticalNetwork.init();
    }

    public static void registerPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(PROTOCOL);
        registrar.playToServer(LedgerRequestPacket.TYPE, LedgerRequestPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) handleLedgerRequest(packet, player);
                }));
        registrar.playToClient(LedgerPagePacket.TYPE, LedgerPagePacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> ledgerPageReceiver.accept(packet)));
        registrar.playToClient(OpenLedgerPacket.TYPE, OpenLedgerPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> openLedgerReceiver.run()));
        registrar.playToClient(OverlayPacket.TYPE, OverlayPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> overlayReceiver.accept(packet)));
        registrar.playToServer(GuideKingdomsPacket.Request.TYPE, GuideKingdomsPacket.Request.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) handleGalleryRequest(packet, player);
                }));
        registrar.playToClient(GuideKingdomsPacket.TYPE, GuideKingdomsPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> galleryReceiver.accept(packet)));
        registrar.playToClient(GalleryStalePacket.TYPE, GalleryStalePacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> galleryStaleReceiver.accept(packet)));
        registrar.playToClient(PoliticalNoticePacket.TYPE, PoliticalNoticePacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> noticeReceiver.accept(packet)));
        registrar.playToClient(OfficeBadgePacket.TYPE, OfficeBadgePacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> badgeReceiver.accept(packet)));
        registrar.playToClient(MapPointsPacket.TYPE, MapPointsPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> mapPointsReceiver.accept(packet)));
        registrar.playToClient(AmbientNoticePacket.TYPE, AmbientNoticePacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> ambientNoticeReceiver.accept(packet)));
        registrar.playToServer(HomelandMapRequestPacket.TYPE, HomelandMapRequestPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        dev.otectus.mcakingdoms.territory.HomelandMapService.handleRequest(player, packet);
                    }
                }));
        registrar.playToClient(HomelandMapPacket.TYPE, HomelandMapPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> homelandMapReceiver.accept(packet)));
        registrar.playToClient(BlueprintRankPacket.TYPE, BlueprintRankPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> blueprintRankReceiver.accept(packet)));
        registrar.playToServer(BlueprintClosedPacket.TYPE, BlueprintClosedPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService.onViewerClosed(player);
                    }
                }));
        registrar.playToClient(EffectiveRulesPacket.TYPE, EffectiveRulesPacket.STREAM_CODEC, (packet, context) ->
                context.enqueueWork(() -> effectiveRulesReceiver.accept(packet)));
        dev.otectus.mcakingdoms.civic.CivicNetwork.register(registrar);
        dev.otectus.mcakingdoms.interaction.InteractionNetwork.register(registrar);
        dev.otectus.mcakingdoms.politics.PoliticalNetwork.register(registrar);
        dev.otectus.mcakingdoms.warfare.WarfareNetwork.register(registrar);
        dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.register(registrar);
        dev.otectus.mcakingdoms.compat.townstead.network.TownsteadCivicNetwork.register(registrar);
    }

    public static void setClientReceivers(Consumer<LedgerPagePacket> ledgerPages,
                                          Consumer<OverlayPacket> overlays,
                                          Runnable openLedger) {
        ledgerPageReceiver = ledgerPages;
        overlayReceiver = overlays;
        openLedgerReceiver = openLedger;
    }

    /** Client-side map markers (JourneyMap, Xaero's); set by the client bootstrap. */
    public static void setMapPointsReceiver(Consumer<MapPointsPacket> receiver) {
        mapPointsReceiver = receiver;
    }

    public static void sendMapPoints(ServerPlayer player, MapPointsPacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void setAmbientNoticeReceiver(Consumer<AmbientNoticePacket> receiver) {
        ambientNoticeReceiver = receiver == null ? ignored -> { } : receiver;
    }

    public static void setHomelandMapReceiver(Consumer<HomelandMapPacket> receiver) {
        homelandMapReceiver = receiver == null ? ignored -> { } : receiver;
    }

    public static void setBlueprintRankReceiver(Consumer<BlueprintRankPacket> receiver) {
        blueprintRankReceiver = receiver == null ? ignored -> { } : receiver;
    }

    public static void setEffectiveRulesReceiver(Consumer<EffectiveRulesPacket> receiver) {
        effectiveRulesReceiver = receiver == null ? ignored -> { } : receiver;
    }

    public static void sendEffectiveRules(ServerPlayer player, EffectiveRulesPacket packet) {
        if (player != null && packet != null) {
            PacketDistributor.sendToPlayer(player, packet);
        }
    }

    public static void sendBlueprintRank(ServerPlayer player, BlueprintRankPacket packet) {
        if (player != null && packet != null) {
            PacketDistributor.sendToPlayer(player, packet);
        }
    }

    public static void sendBlueprintClosed() {
        PacketDistributor.sendToServer(new BlueprintClosedPacket());
    }

    public static long requestHomelandMap(int zoomIndex, long clientKnownRevision) {
        long requestId = CLIENT_REQUEST_IDS.updateAndGet(previous -> previous == Long.MAX_VALUE ? 1 : previous + 1);
        PacketDistributor.sendToServer(new HomelandMapRequestPacket(requestId, zoomIndex, clientKnownRevision));
        return requestId;
    }

    public static void sendHomelandMap(ServerPlayer player, HomelandMapPacket packet) {
        if (player == null || packet == null) return;
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void sendAmbientNotice(ServerPlayer player, Component message) {
        if (player == null || message == null) return;
        PacketDistributor.sendToPlayer(player,
                new AmbientNoticePacket(Component.Serializer.toJson(message, RegistryAccess.EMPTY)));
    }

    public record AmbientNoticePacket(String json) implements CustomPacketPayload {
        public static final Type<AmbientNoticePacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "ambient_notice"));
        public static final StreamCodec<FriendlyByteBuf, AmbientNoticePacket> STREAM_CODEC =
                StreamCodec.ofMember(AmbientNoticePacket::encode, AmbientNoticePacket::decode);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        static void encode(AmbientNoticePacket packet, FriendlyByteBuf buf) {
            buf.writeUtf(packet.json() == null ? "" : packet.json(), 16384);
        }

        static AmbientNoticePacket decode(FriendlyByteBuf buf) {
            return new AmbientNoticePacket(buf.readUtf(16384));
        }
    }

    /** The Book's kingdom gallery receiver; set by the client bootstrap. */
    public static void setGalleryReceiver(Consumer<GuideKingdomsPacket> receiver) {
        galleryReceiver = receiver;
    }

    /** The Book's gallery-stale receiver; set by the client bootstrap. */
    public static void setGalleryStaleReceiver(Consumer<GalleryStalePacket> receiver) {
        galleryStaleReceiver = receiver;
    }

    public static void setPoliticalReceivers(Consumer<PoliticalNoticePacket> notices, Consumer<OfficeBadgePacket> badges) {
        noticeReceiver = notices;
        badgeReceiver = badges;
    }

    public static void sendNotice(ServerPlayer player, PoliticalNoticePacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void sendBadge(ServerPlayer player, OfficeBadgePacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    /** To every player tracking {@code entity} (and the entity itself when it is a player): the office badge sync of A02. */
    public static void sendBadgeToTrackers(net.minecraft.world.entity.Entity entity, OfficeBadgePacket packet) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(entity, packet);
    }

    /** Tells one player that their Book gallery changed; the client decides whether and when to ask again. */
    public static void galleryChanged(ServerPlayer player, GalleryStalePacket.Reason reason) {
        PacketDistributor.sendToPlayer(player, new GalleryStalePacket(reason));
    }

    public static long requestKingdomGallery() {
        long requestId = CLIENT_REQUEST_IDS.updateAndGet(previous -> previous == Long.MAX_VALUE ? 1 : previous + 1);
        PacketDistributor.sendToServer(new GuideKingdomsPacket.Request(requestId));
        return requestId;
    }

    public static long requestLedgerPage(Optional<ResourceLocation> kingdomId, int offset,
                                         long expectedRegistryRevision, String query,
                                         dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.Sort sort) {
        long requestId = CLIENT_REQUEST_IDS.updateAndGet(previous -> previous == Long.MAX_VALUE ? 1 : previous + 1);
        PacketDistributor.sendToServer(new LedgerRequestPacket(requestId, expectedRegistryRevision, kingdomId, offset, query, sort));
        return requestId;
    }

    public static void openLedger(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new OpenLedgerPacket());
    }

    public static void sendOverlay(ServerPlayer player, OverlayPacket packet) {
        PacketDistributor.sendToPlayer(player, packet);
    }

    public static void forgetPlayer(UUID playerId) {
        LAST_LEDGER_REQUEST.remove(playerId);
        LAST_RETRY_RESPONSE.remove(playerId);
        LAST_GALLERY_REQUEST.remove(playerId);
        dev.otectus.mcakingdoms.territory.HomelandMapService.forgetPlayer(playerId);
        dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService.forgetPlayer(playerId);
    }

    public static void clear() {
        LAST_LEDGER_REQUEST.clear();
        LAST_RETRY_RESPONSE.clear();
        LAST_GALLERY_REQUEST.clear();
        dev.otectus.mcakingdoms.territory.HomelandMapService.clearAll();
        dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService.clearAll();
    }

    /** Public kingdom definitions plus this viewer's own count of known settlements per kingdom. Read-only. */
    public static GuideKingdomsPacket gallery(ServerPlayer player, long requestId) {
        KingdomsService service = McaKingdomsApi.get(player.getServer());
        var knowledge = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(player.getServer());
        List<KingdomSummary> kingdoms = new java.util.ArrayList<>();
        List<Integer> known = new java.util.ArrayList<>();
        service.getKingdoms().stream().filter(dev.otectus.mcakingdoms.api.KingdomView::defined)
                .sorted(Comparator.comparing(view -> view.id().toString())).limit(64).forEach(view -> {
                    kingdoms.add(KingdomSummary.from(view));
                    known.add((int) Math.min(Integer.MAX_VALUE, knowledge.count(player, service, view.id())));
                });
        return new GuideKingdomsPacket(requestId, kingdoms, known);
    }

    private static void handleGalleryRequest(GuideKingdomsPacket.Request packet, ServerPlayer player) {
        if (player == null) return;
        int now = player.getServer().getTickCount();
        Integer previous = LAST_GALLERY_REQUEST.get(player.getUUID());
        if (previous != null && now >= previous && now - previous < 20) return;
        LAST_GALLERY_REQUEST.put(player.getUUID(), now);
        try {
            PacketDistributor.sendToPlayer(player, gallery(player, packet.requestId()));
        } catch (IllegalStateException unavailable) {
            // No live Kingdoms service yet: the Book shows that the gallery is unavailable after its timeout.
        }
    }

    private static void handleLedgerRequest(LedgerRequestPacket packet, ServerPlayer player) {
        if (player == null) return;
        int now = player.getServer().getTickCount();
        int offset = packet.offset();
        if (offset < 0 || offset > MAX_OFFSET || offset % 20 != 0) return;
        KingdomsService service;
        try {
            service = McaKingdomsApi.get(player.getServer());
        } catch (IllegalStateException ignored) {
            return;
        }
        Optional<ResourceLocation> kingdom = packet.kingdomId();
        boolean externalPage = kingdom.filter(EXTERNAL_FILTER::equals).isPresent();
        // A filter naming a kingdom the server no longer defines is answered for all kingdoms, and the screen says why.
        String notice = "";
        if (kingdom.isPresent() && !externalPage && service.getKingdom(kingdom.get()).isEmpty()) {
            kingdom = Optional.empty();
            notice = "kingdom_missing";
        }
        final Optional<ResourceLocation> filter = kingdom;

        var knowledge = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(player.getServer());
        var external = dev.otectus.mcakingdoms.external.ExternalSettlementData.get(player.getServer());
        long revision = service.revision() + knowledge.revision() + external.revision();

        Integer previous = LAST_LEDGER_REQUEST.get(player.getUUID());
        if (previous != null && now >= previous && now - previous < REQUEST_COOLDOWN_TICKS) {
            int retryAfter = REQUEST_COOLDOWN_TICKS - (now - previous);
            Integer lastRetry = LAST_RETRY_RESPONSE.get(player.getUUID());
            if (lastRetry == null || lastRetry != now) {
                LAST_RETRY_RESPONSE.put(player.getUUID(), now);
                PacketDistributor.sendToPlayer(player,
                        new LedgerPagePacket(packet.requestId(), revision, packet.kingdomId(), offset,
                                false, retryAfter, List.of(), List.of(), "", packet.query(), packet.sort(), 0, ""));
            }
            return;
        }
        LAST_LEDGER_REQUEST.put(player.getUUID(), now);

        dev.otectus.mcakingdoms.external.Settlements.resolve(player.serverLevel(), player.blockPosition())
                .ifPresent(s -> dev.otectus.mcakingdoms.external.Settlements.discover(player, s));
        revision = service.revision() + knowledge.revision() + external.revision();
        boolean revisionReset = packet.expectedRegistryRevision() != 0
                && packet.expectedRegistryRevision() != revision;
        int actualOffset = revisionReset ? 0 : offset;
        List<SettlementSummary> settlements;
        int total;
        if (externalPage) {
            var page = externalPage(player, external, packet.query(), packet.sort(), actualOffset);
            settlements = page.getKey();
            total = page.getValue();
        } else {
            var search = knowledge.search(player, service, filter, packet.query(), packet.sort(), actualOffset, PAGE_SIZE_WITH_SENTINEL);
            settlements = search.settlements().stream().map(SettlementSummary::from).toList();
            total = search.total();
        }
        // The waystones the reader has activated, on each settlement's page (Waystones installed and ledgerWaystones on).
        var stones = dev.otectus.mcakingdoms.compat.waystones.WaystonesIntegration.ledgerStones(player);
        if (!stones.isEmpty())
            settlements = settlements.stream().map(s -> s.withWaystones(stones.getOrDefault(s.id(), List.of()).stream()
                    .map(stone -> new SettlementSummary.WaystoneLine(stone.name(), stone.pos())).toList())).toList();
        List<KingdomSummary> kingdoms = service.getKingdoms().stream()
                .sorted(Comparator.comparing(view -> view.id().toString()))
                .limit(64)
                .map(KingdomSummary::from)
                .toList();
        PacketDistributor.sendToPlayer(player,
                new LedgerPagePacket(packet.requestId(), revision, packet.kingdomId(), actualOffset,
                        revisionReset, 0, settlements, kingdoms, knowledge.diagnostic(), packet.query(), packet.sort(), total, notice));
    }

    /**
     * The reader's discovered external settlements that their providers still report, filtered by name and ordered like the
     * native pages (by name, or nearest first in the reader's dimension); one page of 20 plus a sentinel, and the total.
     */
    private static Map.Entry<List<SettlementSummary>, Integer> externalPage(ServerPlayer player, dev.otectus.mcakingdoms.external.ExternalSettlementData data,
                                                                             String query, dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.Sort sort, int offset) {
        var known = data.known(player.getUUID());
        // Operators see every settlement, as on the native pages.
        boolean all = player.hasPermissions(2);
        if (known.isEmpty() && !all) return Map.entry(List.of(), 0);
        String words = query == null ? "" : query.strip().toLowerCase(java.util.Locale.ROOT);
        var found = new java.util.ArrayList<dev.otectus.mcakingdoms.api.external.ExternalSettlement>();
        for (var level : player.getServer().getAllLevels())
            for (var settlement : dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi.all(level))
                if ((all || known.contains(settlement.id())) && (words.isEmpty() || settlement.displayName().toLowerCase(java.util.Locale.ROOT).contains(words)
                        || settlement.kindLabel().toLowerCase(java.util.Locale.ROOT).contains(words)))
                    found.add(settlement);
        Comparator<dev.otectus.mcakingdoms.api.external.ExternalSettlement> byName = Comparator
                .comparing((dev.otectus.mcakingdoms.api.external.ExternalSettlement s) -> s.displayName().toLowerCase(java.util.Locale.ROOT))
                .thenComparing(dev.otectus.mcakingdoms.api.external.ExternalSettlement::key);
        if (sort == dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.Sort.DISTANCE) {
            var here = player.level().dimension();
            found.sort(Comparator.comparing((dev.otectus.mcakingdoms.api.external.ExternalSettlement s) -> !s.dimension().equals(here))
                    .thenComparingDouble(s -> s.dimension().equals(here) ? s.center().distSqr(player.blockPosition()) : 0).thenComparing(byName));
        } else found.sort(byName);
        var page = found.stream().skip(offset).limit(PAGE_SIZE_WITH_SENTINEL).map(s -> SettlementSummary.from(s, player)).toList();
        return Map.entry(page, found.size());
    }
}
