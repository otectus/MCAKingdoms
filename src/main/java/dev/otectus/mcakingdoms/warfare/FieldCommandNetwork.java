package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.warfare.domain.FieldOrderModel;
import dev.otectus.mcakingdoms.warfare.domain.ForceModel;
import dev.otectus.mcakingdoms.warfare.domain.IntelSnapshot;
import dev.otectus.mcakingdoms.warfare.domain.WarfareIds;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import dev.otectus.mcakingdoms.warfare.service.FieldOrderService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import dev.otectus.mcakingdoms.warfare.sound.WarfareSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.*;
import java.util.function.Consumer;

/**
 * Bounded, rate-limited protocol for native field commands, selection handles, and Field HUD updates.
 */
@Mod.EventBusSubscriber(modid = McaKingdomsApi.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class FieldCommandNetwork {
    private static final String PROTOCOL = "1";
    private static final int MAX_LIST = 16;
    private static SimpleChannel CHANNEL;
    private static boolean initialized;

    private static final Map<UUID, long[]> RATE_STATE = new HashMap<>();
    private static Consumer<HudSyncPacket> hudReceiver = ignored -> { };
    private static Consumer<OpenWheelPacket> openReceiver = ignored -> { };
    private static Consumer<IntelSnapshot.ViewerMapSnapshot> mapReceiver = ignored -> { };
    private static volatile IntelSnapshot.ViewerMapSnapshot latestMapSnapshot;

    public record CompanySummary(UUID id, String name, String formation, String order, int morale, long nutrition) {
        public CompanySummary {
            Objects.requireNonNull(id, "id");
            name = clamp(name, 80);
            formation = clamp(formation, 32);
            order = clamp(order, 32);
        }
    }

    public record OpenWheelPacket(UUID handleId, List<CompanySummary> companies, long simDay, long revision) {
        public OpenWheelPacket {
            Objects.requireNonNull(handleId, "handleId");
            companies = List.copyOf(companies == null ? List.of() : companies);
            if (companies.size() > MAX_LIST) throw new IllegalArgumentException("Too many companies");
        }
    }

    public record RequestSelectionPacket(List<UUID> companyIds) {
        public RequestSelectionPacket {
            companyIds = List.copyOf(companyIds == null ? List.of() : companyIds);
            if (companyIds.size() > MAX_LIST) throw new IllegalArgumentException("Oversized company selection");
        }
    }

    public record SubmitOrderPacket(
            UUID requestId, UUID handleId, String kind, String mode, String formation,
            int targetX, int targetY, int targetZ, float facingYaw) {
        public SubmitOrderPacket {
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(handleId, "handleId");
            kind = clamp(kind, 32);
            mode = clamp(mode, 32);
            formation = clamp(formation, 32);
        }
    }

    public record RequestMapPacket(boolean includeOpOverride, UUID preferredPolityId) {
    }

    public record MapSnapshotPacket(
            boolean hasPolity,
            UUID viewerPolityId,
            long generatedTick,
            long revision,
            List<IntelSnapshot.ViewerSettlementMarker> settlements,
            List<IntelSnapshot.ViewerRouteEdge> edges,
            List<IntelSnapshot.ViewerSightingMarker> sightings,
            List<String> notices) {
        public MapSnapshotPacket {
            settlements = List.copyOf(settlements == null ? List.of() : settlements);
            edges = List.copyOf(edges == null ? List.of() : edges);
            sightings = List.copyOf(sightings == null ? List.of() : sightings);
            notices = List.copyOf(notices == null ? List.of() : notices);
            if (settlements.size() > 64 || edges.size() > 96 || sightings.size() > 48 || notices.size() > 8) {
                throw new IllegalArgumentException("Map snapshot exceeds page budget");
            }
        }
    }

    public record HudSyncPacket(
            boolean hasSelection, UUID handleId, String companyName, String activeOrder,
            String formation, int morale, long nutrition, String statusLine, long revision) {
        public HudSyncPacket {
            companyName = clamp(companyName, 80);
            activeOrder = clamp(activeOrder, 48);
            formation = clamp(formation, 32);
            statusLine = clamp(statusLine, 160);
        }
    }

    private FieldCommandNetwork() {
    }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(FieldCommandNetwork::init);
    }

    public static synchronized void init() {
        if (initialized) return;
        CHANNEL = NetworkRegistry.ChannelBuilder
                .named(Objects.requireNonNull(ResourceLocation.tryParse("mcakingdoms:field_commands")))
                .networkProtocolVersion(() -> PROTOCOL)
                .clientAcceptedVersions(PROTOCOL::equals)
                .serverAcceptedVersions(PROTOCOL::equals)
                .simpleChannel();
        initialized = true;

        CHANNEL.messageBuilder(OpenWheelPacket.class, 0, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p, b) -> {
                    b.writeUUID(p.handleId());
                    b.writeVarInt(p.companies().size());
                    for (var c : p.companies()) {
                        b.writeUUID(c.id());
                        b.writeUtf(c.name(), 80);
                        b.writeUtf(c.formation(), 32);
                        b.writeUtf(c.order(), 32);
                        b.writeVarInt(c.morale());
                        b.writeVarLong(c.nutrition());
                    }
                    b.writeVarLong(p.simDay());
                    b.writeVarLong(p.revision());
                })
                .decoder(b -> {
                    UUID hid = b.readUUID();
                    int n = b.readVarInt();
                    if (n < 0 || n > MAX_LIST) throw new IllegalArgumentException("Oversized open packet");
                    List<CompanySummary> list = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) {
                        list.add(new CompanySummary(b.readUUID(), b.readUtf(80), b.readUtf(32),
                                b.readUtf(32), b.readVarInt(), b.readVarLong()));
                    }
                    return new OpenWheelPacket(hid, list, b.readVarLong(), b.readVarLong());
                })
                .consumerMainThread((pkt, ctx) -> openReceiver.accept(pkt))
                .add();

        CHANNEL.messageBuilder(RequestSelectionPacket.class, 1, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p, b) -> {
                    b.writeVarInt(p.companyIds().size());
                    p.companyIds().forEach(b::writeUUID);
                })
                .decoder(b -> {
                    int n = b.readVarInt();
                    if (n < 0 || n > MAX_LIST) throw new IllegalArgumentException("Oversized selection");
                    List<UUID> ids = new ArrayList<>(n);
                    for (int i = 0; i < n; i++) ids.add(b.readUUID());
                    return new RequestSelectionPacket(ids);
                })
                .consumerMainThread((pkt, ctx) -> {
                    ServerPlayer sp = ctx.get().getSender();
                    if (sp == null || !allowPacket(sp)) return;
                    sendHudSnapshot(sp, pkt.companyIds());
                })
                .add();

        CHANNEL.messageBuilder(SubmitOrderPacket.class, 2, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p, b) -> {
                    b.writeUUID(p.requestId());
                    b.writeUUID(p.handleId());
                    b.writeUtf(p.kind(), 32);
                    b.writeUtf(p.mode(), 32);
                    b.writeUtf(p.formation(), 32);
                    b.writeInt(p.targetX());
                    b.writeInt(p.targetY());
                    b.writeInt(p.targetZ());
                    b.writeFloat(p.facingYaw());
                })
                .decoder(b -> new SubmitOrderPacket(
                        b.readUUID(), b.readUUID(), b.readUtf(32), b.readUtf(32), b.readUtf(32),
                        b.readInt(), b.readInt(), b.readInt(), b.readFloat()))
                .consumerMainThread((pkt, ctx) -> {
                    ServerPlayer sp = ctx.get().getSender();
                    if (sp == null || !allowPacket(sp)) return;
                    handleOrder(sp, pkt);
                })
                .add();

        CHANNEL.messageBuilder(HudSyncPacket.class, 3, NetworkDirection.PLAY_TO_CLIENT)
                .encoder((p, b) -> {
                    b.writeBoolean(p.hasSelection());
                    b.writeBoolean(p.handleId() != null);
                    if (p.handleId() != null) b.writeUUID(p.handleId());
                    b.writeUtf(p.companyName(), 80);
                    b.writeUtf(p.activeOrder(), 48);
                    b.writeUtf(p.formation(), 32);
                    b.writeVarInt(p.morale());
                    b.writeVarLong(p.nutrition());
                    b.writeUtf(p.statusLine(), 160);
                    b.writeVarLong(p.revision());
                })
                .decoder(b -> {
                    boolean hasSel = b.readBoolean();
                    UUID hid = b.readBoolean() ? b.readUUID() : null;
                    return new HudSyncPacket(hasSel, hid, b.readUtf(80), b.readUtf(48),
                            b.readUtf(32), b.readVarInt(), b.readVarLong(), b.readUtf(160), b.readVarLong());
                })
                .consumerMainThread((pkt, ctx) -> hudReceiver.accept(pkt))
                .add();

        CHANNEL.messageBuilder(RequestMapPacket.class, 4, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p, b) -> {
                    b.writeBoolean(p.includeOpOverride());
                    b.writeBoolean(p.preferredPolityId() != null);
                    if (p.preferredPolityId() != null) b.writeUUID(p.preferredPolityId());
                })
                .decoder(b -> new RequestMapPacket(b.readBoolean(), b.readBoolean() ? b.readUUID() : null))
                .consumerMainThread((pkt, ctx) -> {
                    ServerPlayer sp = ctx.get().getSender();
                    if (sp == null || !allowPacket(sp)) return;
                    sendMapSnapshot(sp, pkt);
                })
                .add();

        CHANNEL.messageBuilder(MapSnapshotPacket.class, 5, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(FieldCommandNetwork::encodeMap)
                .decoder(FieldCommandNetwork::decodeMap)
                .consumerMainThread((pkt, ctx) -> {
                    IntelSnapshot.ViewerMapSnapshot view = new IntelSnapshot.ViewerMapSnapshot(
                            pkt.viewerPolityId(), pkt.generatedTick(), pkt.revision(),
                            pkt.settlements(), pkt.edges(), pkt.sightings(), pkt.notices());
                    latestMapSnapshot = view;
                    mapReceiver.accept(view);
                })
                .add();

        MinecraftForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> RATE_STATE.remove(e.getEntity().getUUID()));
    }

    private static boolean allowPacket(ServerPlayer sp) {
        long sec = System.currentTimeMillis() / 1000L;
        int limit = WarfareConfig.get(WarfareConfig.Limits.MAX_PACKET_RATE_PER_SEC, 10);
        long[] pair = RATE_STATE.computeIfAbsent(sp.getUUID(), ignored -> new long[]{sec, 0L});
        if (pair[0] != sec) {
            pair[0] = sec;
            pair[1] = 0L;
        }
        if (pair[1] >= limit) return false;
        pair[1]++;
        return true;
    }

    public static void sendOpenToPlayer(ServerPlayer sp) {
        if (!initialized || CHANNEL == null) return;
        var state = WarfareStateData.get(sp.getServer()).current();
        List<CompanySummary> visible = new ArrayList<>();
        Set<UUID> ownedOrCommanded = new LinkedHashSet<>();
        for (var company : state.companies.values()) {
            boolean allowed = sp.hasPermissions(2) || sp.getUUID().equals(company.commanderId());
            if (!allowed) {
                for (var g : state.grantsOfActor(sp.getUUID())) {
                    if (g.isActiveAt(state.clock.simTick()) && g.polityId().equals(company.polityId())
                            && g.coversCompany(company.id())) {
                        allowed = true;
                        break;
                    }
                }
            }
            if (!allowed) continue;
            ownedOrCommanded.add(company.id());
            visible.add(new CompanySummary(
                    company.id(), company.name(), company.formation().name(),
                    company.order().name(), 80, company.carriesNutritionUnits()));
            if (visible.size() >= MAX_LIST) break;
        }
        UUID handleId = ownedOrCommanded.isEmpty()
                ? new UUID(0L, 0L)
                : FieldOrderService.createSelection(sp, ownedOrCommanded).ok()
                ? FieldOrderService.createSelection(sp, ownedOrCommanded).value().handleId()
                : new UUID(0L, 0L);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp),
                new OpenWheelPacket(handleId, visible, state.clock.dayNumber(), state.revision));
    }

    private static void sendHudSnapshot(ServerPlayer sp, List<UUID> requestedCompanies) {
        var res = FieldOrderService.createSelection(sp, new LinkedHashSet<>(requestedCompanies));
        if (!res.ok()) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp),
                    new HudSyncPacket(false, null, "", "", "", 0, 0L, res.fallbackMessage(), res.currentRevision()));
            return;
        }
        var handle = res.value();
        var state = WarfareStateData.get(sp.getServer()).current();
        UUID firstCid = handle.companyIds().iterator().next();
        var company = state.companies.get(firstCid);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                true, handle.handleId(),
                company == null ? "" : company.name(),
                company == null ? "" : company.order().name(),
                company == null ? "" : company.formation().name(),
                80,
                company == null ? 0L : company.carriesNutritionUnits(),
                "Ready (" + handle.soldierIds().size() + " soldiers)",
                res.currentRevision()));
    }

    private static void handleOrder(ServerPlayer sp, SubmitOrderPacket pkt) {
        try {
            FieldOrderModel.OrderKind kind = FieldOrderModel.OrderKind.valueOf(pkt.kind().toUpperCase(Locale.ROOT));
            FieldOrderModel.OrderMode mode = FieldOrderModel.OrderMode.valueOf(pkt.mode().toUpperCase(Locale.ROOT));
            ForceModel.Formation formation = ForceModel.Formation.valueOf(pkt.formation().toUpperCase(Locale.ROOT));
            BlockPos dest = new BlockPos(pkt.targetX(), pkt.targetY(), pkt.targetZ());
            var result = FieldOrderService.submitOrder(sp, pkt.requestId(), pkt.handleId(),
                    kind, mode, formation, dest, pkt.facingYaw());
            if (result.ok()) {
                sp.serverLevel().playSound(null, sp.blockPosition(),
                        kind == FieldOrderModel.OrderKind.WITHDRAW ? WarfareSounds.HORN_RETREAT.get() : WarfareSounds.SIGNAL_CHIME.get(),
                        SoundSource.PLAYERS, 0.85F, 1.0F);
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                        true, pkt.handleId(), "", kind.name(), formation.name(), 80, 0L,
                        "Order acknowledged", result.currentRevision()));
            } else {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                        false, null, "", "", "", 0, 0L, result.fallbackMessage(), result.currentRevision()));
            }
        } catch (IllegalArgumentException invalidEnum) {
            // Silently refuse malformed client packet enums without side effects (§12).
        }
    }

    public static void setClientReceivers(Consumer<OpenWheelPacket> open, Consumer<HudSyncPacket> hud) {
        openReceiver = Objects.requireNonNull(open);
        hudReceiver = Objects.requireNonNull(hud);
    }

    public static void setMapReceiver(Consumer<IntelSnapshot.ViewerMapSnapshot> receiver) {
        mapReceiver = Objects.requireNonNull(receiver);
    }

    public static Optional<IntelSnapshot.ViewerMapSnapshot> latestMapSnapshot() {
        return Optional.ofNullable(latestMapSnapshot);
    }

    /** Server-side strict fog-of-war filtered snapshot for both live network packets and GameTests (A20). */
    public static IntelSnapshot.ViewerMapSnapshot buildViewerMapSnapshot(
            ServerPlayer viewer, UUID preferredPolityId, boolean requestOpOverride) {
        WarfareState state = WarfareStateData.get(viewer.getServer()).current();
        UUID viewerPolity = preferredPolityId != null ? preferredPolityId : resolvePlayerPolity(state, viewer.getUUID());
        boolean opAllowed = requestOpOverride && viewer.hasPermissions(2);
        return IntelSnapshot.forViewer(state, viewerPolity, opAllowed);
    }

    private static UUID resolvePlayerPolity(WarfareState state, UUID playerId) {
        for (var c : state.companies.values()) {
            if (playerId.equals(c.commanderId())) return c.polityId();
        }
        for (var g : state.grantsOfActor(playerId)) {
            if (g.isActiveAt(state.clock.simTick())) return g.polityId();
        }
        for (var car : state.careers.values()) {
            if (playerId.equals(car.playerId()) && car.activeDuty()) return car.polityId();
        }
        return null;
    }

    private static MapSnapshotPacket toPacket(IntelSnapshot.ViewerMapSnapshot view) {
        return new MapSnapshotPacket(
                view.viewerPolityId() != null,
                view.viewerPolityId(),
                view.generatedTick(),
                view.stateRevision(),
                view.settlements().stream().limit(64).toList(),
                view.edges().stream().limit(96).toList(),
                view.sightings().stream().limit(48).toList(),
                view.publicNotices().stream().limit(8).toList());
    }

    static int measureMapPacketBytes(IntelSnapshot.ViewerMapSnapshot view) {
        FriendlyByteBuf buf = new FriendlyByteBuf(io.netty.buffer.Unpooled.buffer());
        try {
            encodeMap(toPacket(view), buf);
            return buf.readableBytes();
        } finally {
            buf.release();
        }
    }

    private static void sendMapSnapshot(ServerPlayer sp, RequestMapPacket pkt) {
        if (!initialized || CHANNEL == null) return;
        IntelSnapshot.ViewerMapSnapshot view = buildViewerMapSnapshot(sp, pkt.preferredPolityId(), pkt.includeOpOverride());
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), toPacket(view));
    }

    private static void encodeMap(MapSnapshotPacket p, FriendlyByteBuf b) {
        b.writeBoolean(p.hasPolity() && p.viewerPolityId() != null);
        if (p.hasPolity() && p.viewerPolityId() != null) b.writeUUID(p.viewerPolityId());
        b.writeVarLong(p.generatedTick());
        b.writeVarLong(p.revision());
        b.writeVarInt(p.settlements().size());
        for (var s : p.settlements()) {
            b.writeUUID(s.settlementId());
            b.writeUUID(s.polityId());
            b.writeUtf(clamp(s.name(), 80), 80);
            b.writeUtf(clamp(s.dimensionId(), 64), 64);
            b.writeInt(s.x());
            b.writeInt(s.z());
            b.writeBoolean(s.exactCoordinates());
            b.writeBoolean(s.ownOrAllied());
            b.writeBoolean(s.atWarWithViewer());
            b.writeBoolean(s.occupied());
            b.writeUtf(clamp(s.confidenceBadge(), 24), 24);
        }
        b.writeVarInt(p.edges().size());
        for (var e : p.edges()) {
            b.writeUUID(e.edgeId());
            b.writeUUID(e.fromNodeId());
            b.writeUUID(e.toNodeId());
            b.writeInt(e.fromX());
            b.writeInt(e.fromZ());
            b.writeInt(e.toX());
            b.writeInt(e.toZ());
            b.writeBoolean(e.waterRoute());
            b.writeBoolean(e.openAccess());
            b.writeBoolean(e.surveyed());
        }
        b.writeVarInt(p.sightings().size());
        for (var sig : p.sightings()) {
            b.writeUUID(sig.sightingId());
            b.writeUUID(sig.subjectPolityId());
            b.writeUtf(clamp(sig.dimensionId(), 64), 64);
            b.writeUtf(clamp(sig.labelKey(), 80), 80);
            b.writeInt(sig.approxX());
            b.writeInt(sig.approxZ());
            b.writeVarInt(sig.uncertaintyRadius());
            b.writeVarLong(sig.ageTicks());
            b.writeVarInt(sig.confidence());
            b.writeBoolean(sig.confirmed());
        }
        b.writeVarInt(p.notices().size());
        for (String n : p.notices()) b.writeUtf(clamp(n, 96), 96);
    }

    private static MapSnapshotPacket decodeMap(FriendlyByteBuf b) {
        boolean hasPol = b.readBoolean();
        UUID pid = hasPol ? b.readUUID() : null;
        long tick = b.readVarLong();
        long rev = b.readVarLong();
        int sc = Math.min(64, b.readVarInt());
        List<IntelSnapshot.ViewerSettlementMarker> settlements = new ArrayList<>(sc);
        for (int i = 0; i < sc; i++) {
            settlements.add(new IntelSnapshot.ViewerSettlementMarker(
                    b.readUUID(), b.readUUID(), b.readUtf(80), b.readUtf(64),
                    b.readInt(), b.readInt(), b.readBoolean(), b.readBoolean(),
                    b.readBoolean(), b.readBoolean(), b.readUtf(24)));
        }
        int ec = Math.min(96, b.readVarInt());
        List<IntelSnapshot.ViewerRouteEdge> edges = new ArrayList<>(ec);
        for (int i = 0; i < ec; i++) {
            edges.add(new IntelSnapshot.ViewerRouteEdge(
                    b.readUUID(), b.readUUID(), b.readUUID(),
                    b.readInt(), b.readInt(), b.readInt(), b.readInt(),
                    b.readBoolean(), b.readBoolean(), b.readBoolean()));
        }
        int sigc = Math.min(48, b.readVarInt());
        List<IntelSnapshot.ViewerSightingMarker> sightings = new ArrayList<>(sigc);
        for (int i = 0; i < sigc; i++) {
            sightings.add(new IntelSnapshot.ViewerSightingMarker(
                    b.readUUID(), b.readUUID(), b.readUtf(64), b.readUtf(80),
                    b.readInt(), b.readInt(), b.readVarInt(), b.readVarLong(), b.readVarInt(), b.readBoolean()));
        }
        int nc = Math.min(8, b.readVarInt());
        List<String> notices = new ArrayList<>(nc);
        for (int i = 0; i < nc; i++) notices.add(b.readUtf(96));
        return new MapSnapshotPacket(hasPol, pid, tick, rev, settlements, edges, sightings, notices);
    }

    public static void sendToServer(Object packet) {
        if (initialized && CHANNEL != null) {
            CHANNEL.sendToServer(packet);
        }
    }

    private static String clamp(String v, int max) {
        if (v == null) return "";
        return v.length() <= max ? v : v.substring(0, max);
    }
}
