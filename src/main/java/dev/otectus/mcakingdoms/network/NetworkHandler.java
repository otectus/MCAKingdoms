package dev.otectus.mcakingdoms.network;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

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
     * 11 (0.5.4): MCA Blueprint office rank synchronization payload (BlueprintRankPacket).
     * 12 (0.6.2): C2S MCA Blueprint close eviction notification (BlueprintClosedPacket).
     * 13 (0.6.3): S2C synced server rules payload (EffectiveRulesPacket).
     */
    private static final String PROTOCOL = "13";
    /** The Ledger filter that lists other mods' settlements (Millénaire, MineColonies) the reader has discovered. */
    public static final ResourceLocation EXTERNAL_FILTER = new ResourceLocation("mcakingdoms", "external");
    private static final int PAGE_SIZE_WITH_SENTINEL = 21;
    private static final int MAX_OFFSET = 1_000_000;
    private static final int REQUEST_COOLDOWN_TICKS = 4;
    private static final AtomicLong CLIENT_REQUEST_IDS = new AtomicLong();
    private static final SimpleChannel CHANNEL = NetworkRegistry.ChannelBuilder
            .named(new ResourceLocation(McaKingdomsApi.MOD_ID, "main"))
            .networkProtocolVersion(() -> PROTOCOL)
            .clientAcceptedVersions(PROTOCOL::equals)
            .serverAcceptedVersions(PROTOCOL::equals)
            .simpleChannel();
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
    private static boolean initialized;

    private NetworkHandler() {
    }

    public static synchronized void init() {
        if (initialized) return;
        int id = 0;
        CHANNEL.messageBuilder(LedgerRequestPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(LedgerRequestPacket::encode)
                .decoder(LedgerRequestPacket::decode)
                .consumerMainThread((packet, context) -> handleLedgerRequest(packet, context.get().getSender()))
                .add();
        CHANNEL.messageBuilder(LedgerPagePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(LedgerPagePacket::encode)
                .decoder(LedgerPagePacket::decode)
                .consumerMainThread((packet, ignored) -> ledgerPageReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(OpenLedgerPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OpenLedgerPacket::encode)
                .decoder(OpenLedgerPacket::decode)
                .consumerMainThread((ignoredPacket, ignoredContext) -> openLedgerReceiver.run())
                .add();
        CHANNEL.messageBuilder(OverlayPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OverlayPacket::encode)
                .decoder(OverlayPacket::decode)
                .consumerMainThread((packet, ignored) -> overlayReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(GuideKingdomsPacket.Request.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(GuideKingdomsPacket.Request::encode)
                .decoder(GuideKingdomsPacket.Request::decode)
                .consumerMainThread((packet, context) -> handleGalleryRequest(packet, context.get().getSender()))
                .add();
        CHANNEL.messageBuilder(GuideKingdomsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(GuideKingdomsPacket::encode)
                .decoder(GuideKingdomsPacket::decode)
                .consumerMainThread((packet, ignored) -> galleryReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(GalleryStalePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(GalleryStalePacket::encode)
                .decoder(GalleryStalePacket::decode)
                .consumerMainThread((packet, ignored) -> galleryStaleReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(PoliticalNoticePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(PoliticalNoticePacket::encode)
                .decoder(PoliticalNoticePacket::decode)
                .consumerMainThread((packet, ignored) -> noticeReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(OfficeBadgePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(OfficeBadgePacket::encode)
                .decoder(OfficeBadgePacket::decode)
                .consumerMainThread((packet, ignored) -> badgeReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(MapPointsPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(MapPointsPacket::encode)
                .decoder(MapPointsPacket::decode)
                .consumerMainThread((packet, ignored) -> mapPointsReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(AmbientNoticePacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(AmbientNoticePacket::encode)
                .decoder(AmbientNoticePacket::decode)
                .consumerMainThread((packet, ignored) -> ambientNoticeReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(HomelandMapRequestPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(HomelandMapRequestPacket::encode)
                .decoder(HomelandMapRequestPacket::decode)
                .consumerMainThread((packet, context) ->
                        dev.otectus.mcakingdoms.territory.HomelandMapService.handleRequest(context.get().getSender(), packet))
                .add();
        CHANNEL.messageBuilder(HomelandMapPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(HomelandMapPacket::encode)
                .decoder(HomelandMapPacket::decode)
                .consumerMainThread((packet, ignored) -> homelandMapReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(BlueprintRankPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(BlueprintRankPacket::encode)
                .decoder(BlueprintRankPacket::decode)
                .consumerMainThread((packet, ignored) -> blueprintRankReceiver.accept(packet))
                .add();
        CHANNEL.messageBuilder(BlueprintClosedPacket.class, id++, NetworkDirection.PLAY_TO_SERVER)
                .encoder(BlueprintClosedPacket::encode)
                .decoder(BlueprintClosedPacket::decode)
                .consumerMainThread((packet, context) ->
                        dev.otectus.mcakingdoms.compat.mca.McaBlueprintRankService.onViewerClosed(context.get().getSender()))
                .add();
        CHANNEL.messageBuilder(EffectiveRulesPacket.class, id++, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(EffectiveRulesPacket::encode)
                .decoder(EffectiveRulesPacket::decode)
                .consumerMainThread((packet, ignored) -> effectiveRulesReceiver.accept(packet))
                .add();
        dev.otectus.mcakingdoms.politics.PoliticalNetwork.init();
        initialized = true;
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

    public static void setAmbientNoticeReceiver(Consumer<AmbientNoticePacket> receiver) {
        ambientNoticeReceiver = receiver;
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
        if (player != null && packet != null && initialized) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
        }
    }

    public static void sendBlueprintRank(ServerPlayer player, BlueprintRankPacket packet) {
        if (player != null && packet != null) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
        }
    }

    public static void sendBlueprintClosed() {
        CHANNEL.sendToServer(new BlueprintClosedPacket());
    }

    public static void sendHomelandMap(ServerPlayer player, HomelandMapPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static long requestHomelandMap(int zoomIndex, long clientKnownRevision) {
        long requestId = CLIENT_REQUEST_IDS.updateAndGet(previous -> previous == Long.MAX_VALUE ? 1 : previous + 1);
        CHANNEL.sendToServer(new HomelandMapRequestPacket(requestId, zoomIndex, clientKnownRevision));
        return requestId;
    }

    public static void sendAmbientNotice(ServerPlayer player, net.minecraft.network.chat.Component message) {
        if (player == null || message == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new AmbientNoticePacket(net.minecraft.network.chat.Component.Serializer.toJson(message)));
    }

    public record AmbientNoticePacket(String json) {
        static void encode(AmbientNoticePacket packet, net.minecraft.network.FriendlyByteBuf buf) {
            buf.writeUtf(packet.json() == null ? "" : packet.json(), 16384);
        }

        static AmbientNoticePacket decode(net.minecraft.network.FriendlyByteBuf buf) {
            return new AmbientNoticePacket(buf.readUtf(16384));
        }
    }

    public static void sendMapPoints(ServerPlayer player, MapPointsPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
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
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    public static void sendBadge(ServerPlayer player, OfficeBadgePacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    /** To every player tracking {@code entity} (and the entity itself when it is a player): the office badge sync of A02. */
    public static void sendBadgeToTrackers(net.minecraft.world.entity.Entity entity, OfficeBadgePacket packet) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> entity), packet);
    }

    /** Tells one player that their Book gallery changed; the client decides whether and when to ask again. */
    public static void galleryChanged(ServerPlayer player, GalleryStalePacket.Reason reason) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new GalleryStalePacket(reason));
    }

    public static long requestKingdomGallery() {
        long requestId = CLIENT_REQUEST_IDS.updateAndGet(previous -> previous == Long.MAX_VALUE ? 1 : previous + 1);
        CHANNEL.sendToServer(new GuideKingdomsPacket.Request(requestId));
        return requestId;
    }

    public static long requestLedgerPage(Optional<ResourceLocation> kingdomId, int offset,
                                         long expectedRegistryRevision, String query,
                                         dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.Sort sort) {
        long requestId = CLIENT_REQUEST_IDS.updateAndGet(previous -> previous == Long.MAX_VALUE ? 1 : previous + 1);
        CHANNEL.sendToServer(new LedgerRequestPacket(requestId, expectedRegistryRevision, kingdomId, offset, query, sort));
        return requestId;
    }

    public static void openLedger(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new OpenLedgerPacket());
    }

    public static void sendOverlay(ServerPlayer player, OverlayPacket packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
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
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), gallery(player, packet.requestId()));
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
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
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
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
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
