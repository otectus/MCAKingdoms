package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.interaction.Keyed;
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
    private static final String PROTOCOL = "5";
    private static final int MAX_LIST = 16;
    private static SimpleChannel CHANNEL;
    private static boolean initialized;

    private static final Map<UUID, long[]> RATE_STATE = new HashMap<>();
    private static Consumer<HudSyncPacket> hudReceiver = ignored -> { };
    private static Consumer<OpenWheelPacket> openReceiver = ignored -> { };
    private static Consumer<IntelSnapshot.ViewerMapSnapshot> mapReceiver = ignored -> { };
    private static Consumer<WarRoomV2SnapshotPacket> v2Receiver = ignored -> { };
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
            if (!Float.isFinite(facingYaw)) {
                facingYaw = Float.NaN; // rejected cleanly on main thread by FieldOrderService
            }
        }
    }

    public record RequestMapPacket(boolean includeOpOverride, UUID preferredPolityId) {
    }

    public record RequestOpenWheelPacket() {
    }

    public record RequestWarRoomV2Packet(UUID requestId, UUID settlementId) {
        static void encode(RequestWarRoomV2Packet request, FriendlyByteBuf buffer) {
            buffer.writeUUID(request.requestId());
            buffer.writeBoolean(request.settlementId() != null);
            if (request.settlementId() != null) buffer.writeUUID(request.settlementId());
        }

        static RequestWarRoomV2Packet decode(FriendlyByteBuf buffer) {
            return new RequestWarRoomV2Packet(buffer.readUUID(), buffer.readBoolean() ? buffer.readUUID() : null);
        }
    }

    /** Server-computed War Room action entry with enabled state, disabled reason, and next step (Section 8.4 / UI-02). */
    public record WarRoomAction(
            String actionId,
            String labelKey,
            boolean enabled,
            String reasonKey,
            String nextActionKey,
            boolean urgent) {
        public WarRoomAction {
            actionId = clamp(actionId, 64);
            labelKey = clamp(labelKey, 96);
            reasonKey = clamp(reasonKey, 96);
            nextActionKey = clamp(nextActionKey, 64);
        }
    }

    public record WarRoomV2SnapshotPacket(
            UUID requestId,
            boolean settlementVisible,
            String effectivePreset,
            String presetSource,
            boolean nativeActive,
            boolean legacyRecruitsPresent,
            String kingdomName,
            String controllingPolity,
            boolean underSiege,
            int companyCount,
            int activeSoldiers,
            long serviceCredits,
            long foodReserve,
            int activeWars,
            int activePacts,
            String careerRank,
            int careerMerit,
            int borrowedGear,
            long revision,
            String statusKey,
            String statusOpponent,
            long statusRemainingTicks,
            List<WarRoomAction> actions) {
        public WarRoomV2SnapshotPacket(
                UUID requestId, boolean settlementVisible, String effectivePreset, String presetSource,
                boolean nativeActive, boolean legacyRecruitsPresent, String kingdomName, String controllingPolity,
                boolean underSiege, int companyCount, int activeSoldiers, long serviceCredits, long foodReserve,
                int activeWars, int activePacts, String careerRank, int careerMerit, int borrowedGear, long revision) {
            this(requestId, settlementVisible, effectivePreset, presetSource, nativeActive, legacyRecruitsPresent,
                    kingdomName, controllingPolity, underSiege, companyCount, activeSoldiers, serviceCredits, foodReserve,
                    activeWars, activePacts, careerRank, careerMerit, borrowedGear, revision,
                    underSiege ? "screen.mcakingdoms.war_room_v2.status.siege"
                            : activeWars > 0 ? "screen.mcakingdoms.war_room_v2.status.at_war"
                            : "screen.mcakingdoms.war_room_v2.status.calm",
                    "", 0L, List.of());
        }

        public WarRoomV2SnapshotPacket {
            Objects.requireNonNull(requestId, "requestId");
            effectivePreset = clamp(effectivePreset, 32);
            presetSource = clamp(presetSource, 48);
            kingdomName = clamp(kingdomName, 160);
            controllingPolity = clamp(controllingPolity, 80);
            careerRank = clamp(careerRank, 32);
            statusKey = clamp(statusKey, 96);
            statusOpponent = clamp(statusOpponent, 80);
            statusRemainingTicks = Math.max(0L, statusRemainingTicks);
            actions = List.copyOf(actions == null ? List.of() : actions.stream().limit(16).toList());
        }

        static void encode(WarRoomV2SnapshotPacket p, FriendlyByteBuf b) {
            b.writeUUID(p.requestId());
            b.writeBoolean(p.settlementVisible());
            b.writeUtf(p.effectivePreset(), 32);
            b.writeUtf(p.presetSource(), 48);
            b.writeBoolean(p.nativeActive());
            b.writeBoolean(p.legacyRecruitsPresent());
            b.writeUtf(p.kingdomName(), 160);
            b.writeUtf(p.controllingPolity(), 80);
            b.writeBoolean(p.underSiege());
            b.writeVarInt(p.companyCount());
            b.writeVarInt(p.activeSoldiers());
            b.writeVarLong(p.serviceCredits());
            b.writeVarLong(p.foodReserve());
            b.writeVarInt(p.activeWars());
            b.writeVarInt(p.activePacts());
            b.writeUtf(p.careerRank(), 32);
            b.writeVarInt(p.careerMerit());
            b.writeVarInt(p.borrowedGear());
            b.writeVarLong(p.revision());
            b.writeUtf(p.statusKey(), 96);
            b.writeUtf(p.statusOpponent(), 80);
            b.writeVarLong(p.statusRemainingTicks());
            b.writeVarInt(p.actions().size());
            for (WarRoomAction a : p.actions()) {
                b.writeUtf(a.actionId(), 64);
                b.writeUtf(a.labelKey(), 96);
                b.writeBoolean(a.enabled());
                b.writeUtf(a.reasonKey(), 96);
                b.writeUtf(a.nextActionKey(), 64);
                b.writeBoolean(a.urgent());
            }
        }

        static WarRoomV2SnapshotPacket decode(FriendlyByteBuf b) {
            UUID reqId = b.readUUID();
            boolean visible = b.readBoolean();
            String preset = b.readUtf(32);
            String source = b.readUtf(48);
            boolean nat = b.readBoolean();
            boolean leg = b.readBoolean();
            String kName = b.readUtf(160);
            String cPol = b.readUtf(80);
            boolean siege = b.readBoolean();
            int coCount = b.readVarInt();
            int sold = b.readVarInt();
            long credits = b.readVarLong();
            long food = b.readVarLong();
            int wars = b.readVarInt();
            int pacts = b.readVarInt();
            String rank = b.readUtf(32);
            int merit = b.readVarInt();
            int borrowed = b.readVarInt();
            long rev = b.readVarLong();
            String sKey = b.readUtf(96);
            String sOpp = b.readUtf(80);
            long sRem = b.readVarLong();
            int ac = b.readVarInt();
            if (ac < 0 || ac > 16) throw new IllegalArgumentException("Invalid war room action count: " + ac);
            List<WarRoomAction> actions = new ArrayList<>(ac);
            for (int i = 0; i < ac; i++) {
                actions.add(new WarRoomAction(
                        b.readUtf(64), b.readUtf(96), b.readBoolean(),
                        b.readUtf(96), b.readUtf(64), b.readBoolean()));
            }
            return new WarRoomV2SnapshotPacket(
                    reqId, visible, preset, source, nat, leg, kName, cPol, siege,
                    coCount, sold, credits, food, wars, pacts, rank, merit, borrowed, rev,
                    sKey, sOpp, sRem, actions);
        }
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
            statusLine = clamp(statusLine, 256);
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
                    b.writeUtf(p.statusLine(), 256);
                    b.writeVarLong(p.revision());
                })
                .decoder(b -> {
                    boolean hasSel = b.readBoolean();
                    UUID hid = b.readBoolean() ? b.readUUID() : null;
                    return new HudSyncPacket(hasSel, hid, b.readUtf(80), b.readUtf(48),
                            b.readUtf(32), b.readVarInt(), b.readVarLong(), b.readUtf(256), b.readVarLong());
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

        CHANNEL.messageBuilder(RequestOpenWheelPacket.class, 6, NetworkDirection.PLAY_TO_SERVER)
                .encoder((p, b) -> { })
                .decoder(b -> new RequestOpenWheelPacket())
                .consumerMainThread((pkt, ctx) -> {
                    ServerPlayer sp = ctx.get().getSender();
                    if (sp == null || !allowPacket(sp)) return;
                    sendOpenToPlayer(sp);
                })
                .add();

        CHANNEL.messageBuilder(RequestWarRoomV2Packet.class, 7, NetworkDirection.PLAY_TO_SERVER)
                .encoder(RequestWarRoomV2Packet::encode)
                .decoder(RequestWarRoomV2Packet::decode)
                .consumerMainThread((pkt, ctx) -> {
                    ServerPlayer sp = ctx.get().getSender();
                    if (sp == null || !allowPacket(sp)) return;
                    sendWarRoomV2Snapshot(sp, pkt);
                })
                .add();

        CHANNEL.messageBuilder(WarRoomV2SnapshotPacket.class, 8, NetworkDirection.PLAY_TO_CLIENT)
                .encoder(WarRoomV2SnapshotPacket::encode)
                .decoder(WarRoomV2SnapshotPacket::decode)
                .consumerMainThread((pkt, ctx) -> v2Receiver.accept(pkt))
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

    public static boolean activeNativeWarfare() {
        return WarfareConfig.enabled()
                && WarfareConfig.get(WarfareConfig.NativeWarfare.ENABLED, Boolean.TRUE)
                && WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD)
                != WarfareConfig.Presets.WarfarePreset.PEACEFUL;
    }

    public static void setV2Receiver(Consumer<WarRoomV2SnapshotPacket> receiver) {
        v2Receiver = receiver == null ? ignored -> { } : receiver;
    }

    public static void requestWarRoomV2(UUID requestId, UUID settlementId) {
        sendToServer(new RequestWarRoomV2Packet(requestId, settlementId));
    }

    public static void requestOpenWheel() {
        sendToServer(new RequestOpenWheelPacket());
    }

    public static void clearClientState() {
        latestMapSnapshot = null;
    }

    public static void clearServerState() {
        RATE_STATE.clear();
    }

    public static boolean sendOpenToPlayer(ServerPlayer sp) {
        if (!initialized || CHANNEL == null) return false;
        WarfareState state;
        try {
            state = WarfareStateData.get(sp.getServer()).current();
        } catch (IllegalStateException unavailable) {
            return false;
        }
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
                    company.order().name(), averageMorale(state, company), company.carriesNutritionUnits()));
            if (visible.size() >= MAX_LIST) break;
        }
        if (!activeNativeWarfare() && ownedOrCommanded.isEmpty()) {
            sp.sendSystemMessage(net.minecraft.network.chat.Component.translatableWithFallback(
                    "warfare.mcakingdoms.field_command.inactive",
                    "Field command is inactive on this world."), true);
            return false;
        }
        UUID handleId = new UUID(0L, 0L);
        if (!ownedOrCommanded.isEmpty()) {
            var selection = FieldOrderService.createSelection(sp, ownedOrCommanded);
            if (selection.ok()) {
                handleId = selection.value().handleId();
            }
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp),
                new OpenWheelPacket(handleId, visible, state.clock.dayNumber(), state.revision));
        return true;
    }

    private static int averageMorale(WarfareState state, ForceModel.Company company) {
        if (company == null || company.soldierIds().isEmpty()) return 80;
        int sum = 0;
        int count = 0;
        for (UUID sid : company.soldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr != null && sr.fitForDuty()) {
                sum += sr.morale();
                count++;
            }
        }
        return count == 0 ? 80 : Math.max(0, Math.min(100, Math.round((float) sum / count)));
    }

    private static void sendHudSnapshot(ServerPlayer sp, List<UUID> requestedCompanies) {
        try {
            var res = FieldOrderService.createSelection(sp, new LinkedHashSet<>(requestedCompanies));
            if (!res.ok()) {
                String msg = res.reasonKey().isEmpty() ? res.fallbackMessage() : Keyed.text(res.reasonKey(), res.fallbackMessage());
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp),
                        new HudSyncPacket(false, null, "", "", "", 0, 0L, msg, res.currentRevision()));
                return;
            }
            var handle = res.value();
            var state = WarfareStateData.get(sp.getServer()).current();
            UUID firstCid = handle.companyIds().iterator().next();
            var company = state.companies.get(firstCid);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                    true, handle.handleId(),
                    company == null ? "" : company.name(),
                    company == null ? "" : orderKey(company.order().name()),
                    company == null ? "" : formationKey(company.formation().name()),
                    averageMorale(state, company),
                    company == null ? 0L : company.carriesNutritionUnits(),
                    Keyed.text("warfare.mcakingdoms.hud.ready", "Ready (%s soldiers)", handle.soldierIds().size()),
                    res.currentRevision()));
        } catch (IllegalStateException unavailable) {
            // World/warfare state not active; ignore delayed client request.
        }
    }

    private static void handleOrder(ServerPlayer sp, SubmitOrderPacket pkt) {
        try {
            FieldOrderModel.OrderKind kind = FieldOrderModel.OrderKind.valueOf(pkt.kind().toUpperCase(Locale.ROOT));
            FieldOrderModel.OrderMode mode = FieldOrderModel.OrderMode.valueOf(pkt.mode().toUpperCase(Locale.ROOT));
            ForceModel.Formation formation = ForceModel.Formation.valueOf(pkt.formation().toUpperCase(Locale.ROOT));
            boolean cleanupOrder = mode == FieldOrderModel.OrderMode.CANCEL
                    || mode == FieldOrderModel.OrderMode.RETURN_STANDING
                    || kind == FieldOrderModel.OrderKind.WITHDRAW
                    || kind == FieldOrderModel.OrderKind.RETURN_STANDING;
            if (!activeNativeWarfare() && !cleanupOrder) {
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                        false, null, "", "", "", 0, 0L,
                        Keyed.text("warfare.mcakingdoms.field_command.inactive", "Field command is inactive on this world."),
                        WarfareStateData.get(sp.getServer()).current().revision));
                return;
            }
            BlockPos dest = new BlockPos(pkt.targetX(), pkt.targetY(), pkt.targetZ());
            var result = FieldOrderService.submitOrder(sp, pkt.requestId(), pkt.handleId(),
                    kind, mode, formation, dest, pkt.facingYaw());
            if (result.ok()) {
                var sound = switch (kind) {
                    case WITHDRAW -> WarfareSounds.HORN_RETREAT.get();
                    case MOVE -> WarfareSounds.MARCH_CADENCE.get();
                    default -> WarfareSounds.SIGNAL_CHIME.get();
                };
                sp.serverLevel().playSound(null, sp.blockPosition(), sound, SoundSource.PLAYERS, 0.85F, 1.0F);
                WarfareState state = WarfareStateData.get(sp.getServer()).current();
                var handle = state.selectionHandles.get(pkt.handleId());
                ForceModel.Company firstCompany = null;
                if (handle != null && !handle.companyIds().isEmpty()) {
                    firstCompany = state.companies.get(handle.companyIds().iterator().next());
                }
                String activeOrder = orderKey(firstCompany != null ? firstCompany.order().name() : kind.name());
                String activeFormation = formationKey(firstCompany != null ? firstCompany.formation().name() : formation.name());
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                        true, pkt.handleId(),
                        firstCompany == null ? "" : firstCompany.name(),
                        activeOrder, activeFormation,
                        averageMorale(state, firstCompany),
                        firstCompany == null ? 0L : firstCompany.carriesNutritionUnits(),
                        Keyed.text("warfare.mcakingdoms.hud.acknowledged", "Order acknowledged"),
                        result.currentRevision()));
            } else {
                String msg = result.reasonKey().isEmpty() ? result.fallbackMessage()
                        : Keyed.text(result.reasonKey(), result.fallbackMessage());
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                        false, null, "", "", "", 0, 0L, msg, result.currentRevision()));
            }
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            // NW-13 / Section 10.6: send one bounded keyed reply for malformed/stale field orders instead of silent drop.
            long rev = 0L;
            try { rev = WarfareStateData.get(sp.getServer()).current().revision; } catch (RuntimeException ignored) { }
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new HudSyncPacket(
                    false, null, "", "", "", 0, 0L,
                    Keyed.text("warfare.mcakingdoms.field_command.malformed_order",
                            "That field order was invalid or out of date. Open Field Command again."),
                    rev));
        }
    }

    public static String orderKey(String enumName) {
        if (enumName == null || enumName.isBlank()) return "";
        return "warfare.mcakingdoms.order." + enumName.toLowerCase(Locale.ROOT);
    }

    public static String formationKey(String enumName) {
        if (enumName == null || enumName.isBlank()) return "";
        return "warfare.mcakingdoms.formation." + enumName.toLowerCase(Locale.ROOT);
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

    /** Server-side strict fog-of-war filtered snapshot for both live network packets and GameTests (A20, SPEC-02 / NW-02). */
    public static IntelSnapshot.ViewerMapSnapshot buildViewerMapSnapshot(
            ServerPlayer viewer, UUID preferredPolityId, boolean requestOpOverride) {
        WarfareState state = WarfareStateData.get(viewer.getServer()).current();
        Set<UUID> owned = affiliations(state, viewer);
        UUID viewerPolity;
        if (preferredPolityId != null) {
            if (owned.contains(preferredPolityId)) {
                viewerPolity = preferredPolityId;
            } else {
                com.mojang.logging.LogUtils.getLogger().debug(
                        "[MCA: Kingdoms] Ignored unauthorized war map request for polity {} by {}",
                        preferredPolityId, viewer.getUUID());
                viewerPolity = resolvePlayerPolity(state, viewer.getUUID());
            }
        } else {
            viewerPolity = resolvePlayerPolity(state, viewer.getUUID());
        }
        boolean opAllowed = requestOpOverride && viewer.hasPermissions(2);
        return IntelSnapshot.forViewer(state, viewerPolity, opAllowed);
    }

    /** Polities where {@code player} is leader, holds an active grant, commands a company, or is on active duty (SPEC-02). */
    public static Set<UUID> affiliations(WarfareState state, ServerPlayer player) {
        if (state == null || player == null) return Set.of();
        return affiliations(state, player.getUUID());
    }

    public static Set<UUID> affiliations(WarfareState state, UUID playerId) {
        if (state == null || playerId == null) return Set.of();
        Set<UUID> out = new LinkedHashSet<>();
        long simTick = state.clock.simTick();
        for (var p : state.polities.values()) {
            if (playerId.equals(p.leaderId())) out.add(p.id());
        }
        for (var g : state.grantsOfActor(playerId)) {
            if (g.isActiveAt(simTick)) out.add(g.polityId());
        }
        for (var c : state.companies.values()) {
            if (playerId.equals(c.commanderId())) out.add(c.polityId());
        }
        for (var car : state.careers.values()) {
            if (playerId.equals(car.playerId()) && car.activeDuty()) out.add(car.polityId());
        }
        return out;
    }

    private static UUID resolvePlayerPolity(WarfareState state, UUID playerId) {
        for (var p : state.polities.values()) {
            if (playerId.equals(p.leaderId())) return p.id();
        }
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
        try {
            IntelSnapshot.ViewerMapSnapshot view = buildViewerMapSnapshot(sp, pkt.preferredPolityId(), pkt.includeOpOverride());
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), toPacket(view));
        } catch (IllegalStateException unavailable) {
            // Warfare state unavailable; skip snapshot cleanly.
        }
    }

    public record WarRoomWarfareSummary(
            int activeWars,
            int activePacts,
            boolean underSiege,
            String statusKey,
            String statusOpponent,
            long statusRemainingTicks) { }

    /**
     * Computes War Room status priority on the server (Section 8.4 / UI-01):
     * 1. UNDER_SIEGE -> 2. Active war -> 3. Ceasefire -> 4. Notice -> 5. Occupied -> 6. Truce -> 7. At peace.
     */
    public static WarRoomWarfareSummary summarizeSettlementWarfare(
            WarfareState state, UUID settlementId, UUID polityId, boolean settlementVisible) {
        if (state == null || !settlementVisible || settlementId == null || polityId == null) {
            return new WarRoomWarfareSummary(0, 0, false, "screen.mcakingdoms.war_room_v2.status.calm", "", 0L);
        }
        long now = state.clock.simTick();
        int activeWars = 0;
        dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.War activeWar = null;
        dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.War ceasefireWar = null;
        dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.War noticeWar = null;
        dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.War truceWar = null;
        for (var w : state.wars.values()) {
            if (!w.isAttackerSide(polityId) && !w.isDefenderSide(polityId)) continue;
            switch (w.phase()) {
                case ACTIVE -> {
                    activeWars++;
                    if (activeWar == null) activeWar = w;
                }
                case CEASEFIRE, SETTLEMENT_PENDING -> {
                    activeWars++;
                    if (ceasefireWar == null) ceasefireWar = w;
                }
                case NOTICE -> {
                    activeWars++;
                    if (noticeWar == null) noticeWar = w;
                }
                case RECOVERY_TRUCE -> {
                    if (w.recoveryUntilTick() > now && truceWar == null) truceWar = w;
                }
                default -> { }
            }
        }
        boolean underSiege = false;
        for (var siege : state.sieges.values()) {
            if (!siege.concluded() && settlementId.equals(siege.settlementId())) {
                underSiege = true;
                break;
            }
        }
        int activePacts = 0;
        var pol = state.polities.get(polityId);
        if (pol != null) activePacts = pol.defensePactIds().size() + pol.tributaryIds().size();
        else {
            for (var p : state.pacts.values()) {
                if (p.active() && p.involves(polityId)) activePacts++;
            }
        }

        String statusKey = "screen.mcakingdoms.war_room_v2.status.calm";
        String opponent = "";
        long remaining = 0L;
        var profile = state.settlements.get(settlementId);
        if (underSiege) {
            statusKey = "screen.mcakingdoms.war_room_v2.status.siege";
        } else if (activeWar != null) {
            statusKey = "screen.mcakingdoms.war_room_v2.status.at_war";
            opponent = opponentName(state, activeWar, polityId);
            remaining = Math.max(0L, activeWar.activeUntilTick() - now);
        } else if (ceasefireWar != null) {
            statusKey = "screen.mcakingdoms.war_room_v2.status.ceasefire";
            opponent = opponentName(state, ceasefireWar, polityId);
            remaining = Math.max(0L, ceasefireWar.ceasefireUntilTick() - now);
        } else if (noticeWar != null) {
            statusKey = "screen.mcakingdoms.war_room_v2.status.notice";
            opponent = opponentName(state, noticeWar, polityId);
            remaining = Math.max(0L, noticeWar.noticeUntilTick() - now);
        } else if (profile != null && profile.occupied()) {
            statusKey = "screen.mcakingdoms.war_room_v2.status.occupied";
            var occ = state.polities.get(profile.occupierPolityId());
            opponent = occ == null ? "" : occ.displayName();
        } else if (truceWar != null) {
            statusKey = "screen.mcakingdoms.war_room_v2.status.truce";
            opponent = opponentName(state, truceWar, polityId);
            remaining = Math.max(0L, truceWar.recoveryUntilTick() - now);
        }
        return new WarRoomWarfareSummary(activeWars, activePacts, underSiege, statusKey, opponent, remaining);
    }

    private static String opponentName(
            WarfareState state, dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.War war, UUID ownPolityId) {
        UUID oppId = war.isAttackerSide(ownPolityId) ? war.primaryDefenderId() : war.primaryAttackerId();
        var opp = oppId == null ? null : state.polities.get(oppId);
        return opp == null ? "" : opp.displayName();
    }

    private static void sendWarRoomV2Snapshot(ServerPlayer sp, RequestWarRoomV2Packet pkt) {
        if (!initialized || CHANNEL == null) return;
        boolean legacyRecruits = WarfareConfig.enabled()
                && WarfareConfig.get(WarfareConfig.MILITARY, Boolean.TRUE)
                && net.minecraftforge.fml.ModList.get().isLoaded("recruits");
        try {
            var server = sp.getServer();
            var cmdService = dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.get(server);
            var policy = cmdService.effectivePolicy();
            var api = McaKingdomsApi.get(server);
            var knowledge = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(server);
            Optional<dev.otectus.mcakingdoms.api.SettlementView> settlementOpt = pkt.settlementId() != null
                    ? api.getSettlement(pkt.settlementId()).filter(s -> knowledge.visible(sp, s.id()))
                    : api.getSettlementAt(sp.serverLevel(), sp.blockPosition());
            var state = WarfareStateData.get(server).current();
            String kingdomName = "";
            String polityName = "";
            UUID polityId = null;
            UUID resolvedSettlementId = null;
            long serviceCredits = 0L;
            long foodReserve = 0L;
            if (settlementOpt.isPresent()) {
                var s = settlementOpt.get();
                resolvedSettlementId = s.id();
                kingdomName = api.getKingdom(s.kingdomId()).map(k -> k.translationKey()).orElse("");
                var profile = state.settlements.get(s.id());
                if (profile != null) {
                    polityId = profile.sovereignPolityId();
                    var pol = state.polities.get(polityId);
                    if (pol != null) polityName = pol.displayName();
                }
            }
            boolean affiliated = sp.hasPermissions(2)
                    || (polityId != null && affiliations(state, sp).contains(polityId));
            if (resolvedSettlementId != null && affiliated) {
                var ledger = state.ledgers.get(resolvedSettlementId);
                if (ledger != null) {
                    serviceCredits = ledger.serviceCredits();
                    foodReserve = ledger.foodReserveUnits();
                }
            }
            int companyCount = 0;
            int activeSoldiers = 0;
            for (var co : state.companies.values()) {
                boolean owns = sp.getUUID().equals(co.commanderId())
                        || (affiliated && polityId != null && polityId.equals(co.polityId()));
                if (!owns) continue;
                companyCount++;
                for (UUID sid : co.soldierIds()) {
                    var sr = state.soldiers.get(sid);
                    if (sr != null && sr.status() == ForceModel.SoldierStatus.FIT) activeSoldiers++;
                }
            }
            WarRoomWarfareSummary summary = summarizeSettlementWarfare(state, resolvedSettlementId, polityId, settlementOpt.isPresent());
            var career = state.careers.get(sp.getUUID());
            String careerRank = career != null ? career.rank().name() : "NONE";
            int careerMerit = career != null ? career.meritPoints() : 0;
            int borrowed = career != null && career.borrowedEquipmentOutstanding() ? career.borrowedItemTags().size() : 0;
            List<WarRoomAction> computedActions = computeWarRoomActions(
                    state, sp.getUUID(), sp.hasPermissions(2), resolvedSettlementId, polityId,
                    settlementOpt.isPresent(), summary, policy.nativeWarfareActive(),
                    companyCount, foodReserve, career != null && career.activeDuty(), borrowed);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new WarRoomV2SnapshotPacket(
                    pkt.requestId(), settlementOpt.isPresent(),
                    policy.preset().name(),
                    policy.source(),
                    policy.nativeWarfareActive(),
                    legacyRecruits,
                    kingdomName,
                    polityName,
                    summary.underSiege(),
                    companyCount,
                    activeSoldiers,
                    serviceCredits,
                    foodReserve,
                    summary.activeWars(),
                    summary.activePacts(),
                    careerRank,
                    careerMerit,
                    borrowed,
                    state.revision,
                    summary.statusKey(),
                    summary.statusOpponent(),
                    summary.statusRemainingTicks(),
                    computedActions));
        } catch (IllegalStateException unavailable) {
            var preset = WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD);
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> sp), new WarRoomV2SnapshotPacket(
                    pkt.requestId(), false,
                    preset.name(), "unavailable", activeNativeWarfare(), legacyRecruits,
                    "", "", false, 0, 0, 0L, 0L, 0, 0, "NONE", 0, 0, 0L));
        }
    }

    /** Server-computed role-ordered War Room action list with enabled state, disabled reasons, and next actions (Section 8.4 / UI-02). */
    public static List<WarRoomAction> computeWarRoomActions(
            WarfareState state,
            UUID viewerId,
            boolean isOperator,
            UUID settlementId,
            UUID polityId,
            boolean settlementVisible,
            WarRoomWarfareSummary summary,
            boolean nativeActive,
            int companyCount,
            long foodReserve,
            boolean activeSoldier,
            int borrowedGear) {
        List<WarRoomAction> out = new ArrayList<>();
        boolean isRulerOrMarshal = isOperator;
        boolean isOfficer = false;
        if (state != null && viewerId != null) {
            var pol = polityId == null ? null : state.polities.get(polityId);
            if (pol != null && viewerId.equals(pol.leaderId())) isRulerOrMarshal = true;
            if (!isRulerOrMarshal && polityId != null) {
                for (var g : state.grantsOfActor(viewerId)) {
                    if (g.isActiveAt(state.clock.simTick()) && polityId.equals(g.polityId())) {
                        isRulerOrMarshal = true;
                        break;
                    }
                }
            }
            for (var co : state.companies.values()) {
                if (viewerId.equals(co.commanderId())) {
                    isOfficer = true;
                    break;
                }
            }
        }
        boolean hasWar = summary != null && summary.activeWars() > 0;
        boolean ceasefire = summary != null && "screen.mcakingdoms.war_room_v2.status.ceasefire".equals(summary.statusKey());

        if (isRulerOrMarshal) {
            if (hasWar) {
                out.add(new WarRoomAction("warfare.propose_peace",
                        "screen.mcakingdoms.war_room_v2.action.propose_peace",
                        nativeActive,
                        nativeActive ? "" : "screen.mcakingdoms.war_room_v2.reason.native_off",
                        "warfare.here",
                        ceasefire));
                boolean canLaunch = nativeActive && companyCount > 0 && foodReserve >= 24L;
                String launchReason = !nativeActive ? "screen.mcakingdoms.war_room_v2.reason.native_off"
                        : companyCount <= 0 ? "screen.mcakingdoms.war_room_v2.reason.need_company"
                        : foodReserve < 24L ? "screen.mcakingdoms.war_room_v2.reason.need_food" : "";
                String launchNext = companyCount <= 0 ? "warfare.raise_company" : "warfare.service_contract";
                out.add(new WarRoomAction("warfare.launch_operation",
                        "screen.mcakingdoms.war_room_v2.action.launch_operation",
                        canLaunch, launchReason, launchNext, false));
            }
            out.add(new WarRoomAction("warfare.raise_company",
                    "screen.mcakingdoms.war_room_v2.action.raise_company",
                    nativeActive && settlementVisible,
                    !nativeActive ? "screen.mcakingdoms.war_room_v2.reason.native_off"
                            : !settlementVisible ? "screen.mcakingdoms.war_room_v2.reason.no_settlement" : "",
                    "warfare.here", false));
            out.add(new WarRoomAction("warfare.issue_demand",
                    "screen.mcakingdoms.war_room_v2.action.issue_demand",
                    nativeActive && settlementVisible,
                    nativeActive ? "" : "screen.mcakingdoms.war_room_v2.reason.native_off",
                    "warfare.here", false));
            out.add(new WarRoomAction("warfare.declare_native_war",
                    "screen.mcakingdoms.war_room_v2.action.declare_war",
                    nativeActive && settlementVisible,
                    nativeActive ? "" : "screen.mcakingdoms.war_room_v2.reason.native_off",
                    "warfare.issue_demand", false));
        } else if (isOfficer) {
            out.add(new WarRoomAction("field.wheel",
                    "screen.mcakingdoms.war_room_v2.action.give_orders",
                    true, "", "", hasWar));
            out.add(new WarRoomAction("warfare.service_contract",
                    "screen.mcakingdoms.war_room_v2.action.resupply",
                    true, "", "", foodReserve < 24L));
            out.add(new WarRoomAction("warfare.recall_operation",
                    "screen.mcakingdoms.war_room_v2.action.recall_operation",
                    nativeActive, nativeActive ? "" : "screen.mcakingdoms.war_room_v2.reason.native_off", "", false));
        } else if (activeSoldier) {
            out.add(new WarRoomAction("warfare.drill",
                    "screen.mcakingdoms.war_room_v2.action.drill", true, "", "", false));
            out.add(new WarRoomAction("warfare.return_equipment",
                    "screen.mcakingdoms.war_room_v2.action.return_gear",
                    borrowedGear > 0,
                    borrowedGear > 0 ? "" : "screen.mcakingdoms.war_room_v2.reason.no_borrowed_gear",
                    "warfare.career", borrowedGear > 0));
            out.add(new WarRoomAction("warfare.discharge",
                    "screen.mcakingdoms.war_room_v2.action.discharge", true, "", "", false));
        } else if (settlementVisible) {
            out.add(new WarRoomAction("warfare.enlist",
                    "screen.mcakingdoms.war_room_v2.action.enlist",
                    nativeActive, nativeActive ? "" : "screen.mcakingdoms.war_room_v2.reason.native_off", "", false));
            out.add(new WarRoomAction("warfare.service_contract",
                    "screen.mcakingdoms.war_room_v2.action.contract", true, "", "", false));
            out.add(new WarRoomAction("warfare.here",
                    "screen.mcakingdoms.war_room_v2.action.inspect_here", true, "", "", false));
        } else {
            out.add(new WarRoomAction("warfare.here",
                    "screen.mcakingdoms.war_room_v2.action.inspect_here", true, "", "", false));
            out.add(new WarRoomAction("world.routes",
                    "screen.mcakingdoms.war_room_v2.action.routes", true, "", "", false));
        }
        return List.copyOf(out);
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

    static MapSnapshotPacket decodeMap(FriendlyByteBuf b) {
        boolean hasPol = b.readBoolean();
        UUID pid = hasPol ? b.readUUID() : null;
        long tick = b.readVarLong();
        long rev = b.readVarLong();
        int sc = readBoundedCount(b, 64, "settlement");
        List<IntelSnapshot.ViewerSettlementMarker> settlements = new ArrayList<>(sc);
        for (int i = 0; i < sc; i++) {
            settlements.add(new IntelSnapshot.ViewerSettlementMarker(
                    b.readUUID(), b.readUUID(), b.readUtf(80), b.readUtf(64),
                    b.readInt(), b.readInt(), b.readBoolean(), b.readBoolean(),
                    b.readBoolean(), b.readBoolean(), b.readUtf(24)));
        }
        int ec = readBoundedCount(b, 96, "edge");
        List<IntelSnapshot.ViewerRouteEdge> edges = new ArrayList<>(ec);
        for (int i = 0; i < ec; i++) {
            edges.add(new IntelSnapshot.ViewerRouteEdge(
                    b.readUUID(), b.readUUID(), b.readUUID(),
                    b.readInt(), b.readInt(), b.readInt(), b.readInt(),
                    b.readBoolean(), b.readBoolean(), b.readBoolean()));
        }
        int sigc = readBoundedCount(b, 48, "sighting");
        List<IntelSnapshot.ViewerSightingMarker> sightings = new ArrayList<>(sigc);
        for (int i = 0; i < sigc; i++) {
            sightings.add(new IntelSnapshot.ViewerSightingMarker(
                    b.readUUID(), b.readUUID(), b.readUtf(64), b.readUtf(80),
                    b.readInt(), b.readInt(), b.readVarInt(), b.readVarLong(), b.readVarInt(), b.readBoolean()));
        }
        int nc = readBoundedCount(b, 8, "notice");
        List<String> notices = new ArrayList<>(nc);
        for (int i = 0; i < nc; i++) notices.add(b.readUtf(96));
        return new MapSnapshotPacket(hasPol, pid, tick, rev, settlements, edges, sightings, notices);
    }

    private static int readBoundedCount(FriendlyByteBuf b, int max, String field) {
        int count = b.readVarInt();
        if (count < 0 || count > max) {
            throw new IllegalArgumentException("Invalid " + field + " count: " + count);
        }
        return count;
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
