package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.interaction.Keyed;
import dev.otectus.mcakingdoms.warfare.domain.FieldOrderModel;
import dev.otectus.mcakingdoms.warfare.domain.ForceModel;
import dev.otectus.mcakingdoms.warfare.domain.IntelSnapshot;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import dev.otectus.mcakingdoms.warfare.service.FieldOrderService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import dev.otectus.mcakingdoms.warfare.sound.WarfareSounds;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.*;
import java.util.function.Consumer;

/**
 * Bounded, rate-limited protocol for native field commands, selection handles, and Field HUD updates.
 */
public final class FieldCommandNetwork {
    private static final int MAX_LIST = 16;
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

    public record OpenWheelPacket(UUID handleId, List<CompanySummary> companies, long simDay, long revision)
            implements CustomPacketPayload {
        public static final Type<OpenWheelPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_open_wheel"));
        public static final StreamCodec<FriendlyByteBuf, OpenWheelPacket> STREAM_CODEC =
                StreamCodec.ofMember(OpenWheelPacket::encode, OpenWheelPacket::decode);

        public OpenWheelPacket {
            Objects.requireNonNull(handleId, "handleId");
            companies = List.copyOf(companies == null ? List.of() : companies);
            if (companies.size() > MAX_LIST) throw new IllegalArgumentException("Too many companies");
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void encode(FriendlyByteBuf b) {
            b.writeUUID(handleId);
            b.writeVarInt(companies.size());
            for (var c : companies) {
                b.writeUUID(c.id());
                b.writeUtf(c.name(), 80);
                b.writeUtf(c.formation(), 32);
                b.writeUtf(c.order(), 32);
                b.writeVarInt(c.morale());
                b.writeVarLong(c.nutrition());
            }
            b.writeVarLong(simDay);
            b.writeVarLong(revision);
        }

        public static OpenWheelPacket decode(FriendlyByteBuf b) {
            UUID hid = b.readUUID();
            int n = b.readVarInt();
            if (n < 0 || n > MAX_LIST) throw new IllegalArgumentException("Oversized open packet");
            List<CompanySummary> list = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                list.add(new CompanySummary(b.readUUID(), b.readUtf(80), b.readUtf(32),
                        b.readUtf(32), b.readVarInt(), b.readVarLong()));
            }
            return new OpenWheelPacket(hid, list, b.readVarLong(), b.readVarLong());
        }
    }

    public record RequestSelectionPacket(List<UUID> companyIds) implements CustomPacketPayload {
        public static final Type<RequestSelectionPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_request_selection"));
        public static final StreamCodec<FriendlyByteBuf, RequestSelectionPacket> STREAM_CODEC =
                StreamCodec.ofMember(RequestSelectionPacket::encode, RequestSelectionPacket::decode);

        public RequestSelectionPacket {
            companyIds = List.copyOf(companyIds == null ? List.of() : companyIds);
            if (companyIds.size() > MAX_LIST) throw new IllegalArgumentException("Oversized company selection");
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void encode(FriendlyByteBuf b) {
            b.writeVarInt(companyIds.size());
            companyIds.forEach(b::writeUUID);
        }

        public static RequestSelectionPacket decode(FriendlyByteBuf b) {
            int n = b.readVarInt();
            if (n < 0 || n > MAX_LIST) throw new IllegalArgumentException("Oversized selection");
            List<UUID> ids = new ArrayList<>(n);
            for (int i = 0; i < n; i++) ids.add(b.readUUID());
            return new RequestSelectionPacket(ids);
        }
    }

    public record SubmitOrderPacket(
            UUID requestId, UUID handleId, String kind, String mode, String formation,
            int targetX, int targetY, int targetZ, float facingYaw) implements CustomPacketPayload {
        public static final Type<SubmitOrderPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_submit_order"));
        public static final StreamCodec<FriendlyByteBuf, SubmitOrderPacket> STREAM_CODEC =
                StreamCodec.ofMember(SubmitOrderPacket::encode, SubmitOrderPacket::decode);

        public SubmitOrderPacket {
            Objects.requireNonNull(requestId, "requestId");
            Objects.requireNonNull(handleId, "handleId");
            kind = clamp(kind, 32);
            mode = clamp(mode, 32);
            formation = clamp(formation, 32);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void encode(FriendlyByteBuf b) {
            b.writeUUID(requestId);
            b.writeUUID(handleId);
            b.writeUtf(kind, 32);
            b.writeUtf(mode, 32);
            b.writeUtf(formation, 32);
            b.writeInt(targetX);
            b.writeInt(targetY);
            b.writeInt(targetZ);
            b.writeFloat(facingYaw);
        }

        public static SubmitOrderPacket decode(FriendlyByteBuf b) {
            return new SubmitOrderPacket(
                    b.readUUID(), b.readUUID(), b.readUtf(32), b.readUtf(32), b.readUtf(32),
                    b.readInt(), b.readInt(), b.readInt(), b.readFloat());
        }
    }

    public record RequestMapPacket(boolean includeOpOverride, UUID preferredPolityId) implements CustomPacketPayload {
        public static final Type<RequestMapPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_request_map"));
        public static final StreamCodec<FriendlyByteBuf, RequestMapPacket> STREAM_CODEC =
                StreamCodec.ofMember(RequestMapPacket::encode, RequestMapPacket::decode);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void encode(FriendlyByteBuf b) {
            b.writeBoolean(includeOpOverride);
            b.writeBoolean(preferredPolityId != null);
            if (preferredPolityId != null) b.writeUUID(preferredPolityId);
        }

        public static RequestMapPacket decode(FriendlyByteBuf b) {
            return new RequestMapPacket(b.readBoolean(), b.readBoolean() ? b.readUUID() : null);
        }
    }

    public record RequestOpenWheelPacket() implements CustomPacketPayload {
        public static final Type<RequestOpenWheelPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_request_open_wheel"));
        public static final StreamCodec<FriendlyByteBuf, RequestOpenWheelPacket> STREAM_CODEC =
                StreamCodec.unit(new RequestOpenWheelPacket());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record RequestWarRoomV2Packet(UUID requestId, UUID settlementId) implements CustomPacketPayload {
        public static final Type<RequestWarRoomV2Packet> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_request_war_room_v2"));
        public static final StreamCodec<FriendlyByteBuf, RequestWarRoomV2Packet> STREAM_CODEC =
                StreamCodec.ofMember(RequestWarRoomV2Packet::encode, RequestWarRoomV2Packet::decode);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void encode(FriendlyByteBuf b) {
            b.writeUUID(requestId);
            b.writeBoolean(settlementId != null);
            if (settlementId != null) b.writeUUID(settlementId);
        }

        public static RequestWarRoomV2Packet decode(FriendlyByteBuf b) {
            return new RequestWarRoomV2Packet(b.readUUID(), b.readBoolean() ? b.readUUID() : null);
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
            long revision) implements CustomPacketPayload {
        public static final Type<WarRoomV2SnapshotPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_war_room_v2_snapshot"));
        public static final StreamCodec<FriendlyByteBuf, WarRoomV2SnapshotPacket> STREAM_CODEC =
                StreamCodec.ofMember(WarRoomV2SnapshotPacket::encode, WarRoomV2SnapshotPacket::decode);

        public WarRoomV2SnapshotPacket {
            Objects.requireNonNull(requestId, "requestId");
            effectivePreset = clamp(effectivePreset, 32);
            presetSource = clamp(presetSource, 48);
            kingdomName = clamp(kingdomName, 160);
            controllingPolity = clamp(controllingPolity, 80);
            careerRank = clamp(careerRank, 32);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void encode(FriendlyByteBuf b) {
            b.writeUUID(requestId);
            b.writeBoolean(settlementVisible);
            b.writeUtf(effectivePreset, 32);
            b.writeUtf(presetSource, 48);
            b.writeBoolean(nativeActive);
            b.writeBoolean(legacyRecruitsPresent);
            b.writeUtf(kingdomName, 160);
            b.writeUtf(controllingPolity, 80);
            b.writeBoolean(underSiege);
            b.writeVarInt(companyCount);
            b.writeVarInt(activeSoldiers);
            b.writeVarLong(serviceCredits);
            b.writeVarLong(foodReserve);
            b.writeVarInt(activeWars);
            b.writeVarInt(activePacts);
            b.writeUtf(careerRank, 32);
            b.writeVarInt(careerMerit);
            b.writeVarInt(borrowedGear);
            b.writeVarLong(revision);
        }

        public static WarRoomV2SnapshotPacket decode(FriendlyByteBuf b) {
            return new WarRoomV2SnapshotPacket(
                    b.readUUID(), b.readBoolean(),
                    b.readUtf(32), b.readUtf(48), b.readBoolean(), b.readBoolean(),
                    b.readUtf(160), b.readUtf(80), b.readBoolean(),
                    b.readVarInt(), b.readVarInt(), b.readVarLong(), b.readVarLong(),
                    b.readVarInt(), b.readVarInt(), b.readUtf(32),
                    b.readVarInt(), b.readVarInt(), b.readVarLong());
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
            List<String> notices) implements CustomPacketPayload {
        public static final Type<MapSnapshotPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_map_snapshot"));
        public static final StreamCodec<FriendlyByteBuf, MapSnapshotPacket> STREAM_CODEC =
                StreamCodec.ofMember(FieldCommandNetwork::encodeMap, FieldCommandNetwork::decodeMap);

        public MapSnapshotPacket {
            settlements = List.copyOf(settlements == null ? List.of() : settlements);
            edges = List.copyOf(edges == null ? List.of() : edges);
            sightings = List.copyOf(sightings == null ? List.of() : sightings);
            notices = List.copyOf(notices == null ? List.of() : notices);
            if (settlements.size() > 64 || edges.size() > 96 || sightings.size() > 48 || notices.size() > 8) {
                throw new IllegalArgumentException("Map snapshot exceeds page budget");
            }
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record HudSyncPacket(
            boolean hasSelection, UUID handleId, String companyName, String activeOrder,
            String formation, int morale, long nutrition, String statusLine, long revision)
            implements CustomPacketPayload {
        public static final Type<HudSyncPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_hud_sync"));
        public static final StreamCodec<FriendlyByteBuf, HudSyncPacket> STREAM_CODEC =
                StreamCodec.ofMember(HudSyncPacket::encode, HudSyncPacket::decode);

        public HudSyncPacket {
            companyName = clamp(companyName, 80);
            activeOrder = clamp(activeOrder, 48);
            formation = clamp(formation, 32);
            statusLine = clamp(statusLine, 256);
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }

        public void encode(FriendlyByteBuf b) {
            b.writeBoolean(hasSelection);
            b.writeBoolean(handleId != null);
            if (handleId != null) b.writeUUID(handleId);
            b.writeUtf(companyName, 80);
            b.writeUtf(activeOrder, 48);
            b.writeUtf(formation, 32);
            b.writeVarInt(morale);
            b.writeVarLong(nutrition);
            b.writeUtf(statusLine, 256);
            b.writeVarLong(revision);
        }

        public static HudSyncPacket decode(FriendlyByteBuf b) {
            boolean hasSel = b.readBoolean();
            UUID hid = b.readBoolean() ? b.readUUID() : null;
            return new HudSyncPacket(hasSel, hid, b.readUtf(80), b.readUtf(48),
                    b.readUtf(32), b.readVarInt(), b.readVarLong(), b.readUtf(256), b.readVarLong());
        }
    }

    private FieldCommandNetwork() {
    }

    public static synchronized void register(PayloadRegistrar registrar) {
        if (initialized) return;
        initialized = true;

        registrar.playToClient(OpenWheelPacket.TYPE, OpenWheelPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> openReceiver.accept(pkt)));

        registrar.playToServer(RequestSelectionPacket.TYPE, RequestSelectionPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> {
                    if (!(ctx.player() instanceof ServerPlayer sp) || !allowPacket(sp)) return;
                    sendHudSnapshot(sp, pkt.companyIds());
                }));

        registrar.playToServer(SubmitOrderPacket.TYPE, SubmitOrderPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> {
                    if (!(ctx.player() instanceof ServerPlayer sp) || !allowPacket(sp)) return;
                    handleOrder(sp, pkt);
                }));

        registrar.playToClient(HudSyncPacket.TYPE, HudSyncPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> hudReceiver.accept(pkt)));

        registrar.playToServer(RequestMapPacket.TYPE, RequestMapPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> {
                    if (!(ctx.player() instanceof ServerPlayer sp) || !allowPacket(sp)) return;
                    sendMapSnapshot(sp, pkt);
                }));

        registrar.playToClient(MapSnapshotPacket.TYPE, MapSnapshotPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> {
                    IntelSnapshot.ViewerMapSnapshot view = new IntelSnapshot.ViewerMapSnapshot(
                            pkt.viewerPolityId(), pkt.generatedTick(), pkt.revision(),
                            pkt.settlements(), pkt.edges(), pkt.sightings(), pkt.notices());
                    latestMapSnapshot = view;
                    mapReceiver.accept(view);
                }));

        registrar.playToServer(RequestOpenWheelPacket.TYPE, RequestOpenWheelPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> {
                    if (!(ctx.player() instanceof ServerPlayer sp) || !allowPacket(sp)) return;
                    sendOpenToPlayer(sp);
                }));

        registrar.playToServer(RequestWarRoomV2Packet.TYPE, RequestWarRoomV2Packet.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> {
                    if (!(ctx.player() instanceof ServerPlayer sp) || !allowPacket(sp)) return;
                    sendWarRoomV2Snapshot(sp, pkt);
                }));

        registrar.playToClient(WarRoomV2SnapshotPacket.TYPE, WarRoomV2SnapshotPacket.STREAM_CODEC,
                (pkt, ctx) -> ctx.enqueueWork(() -> v2Receiver.accept(pkt)));

        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> RATE_STATE.remove(e.getEntity().getUUID()));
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
        if (!initialized) return false;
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
        PacketDistributor.sendToPlayer(sp,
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
                PacketDistributor.sendToPlayer(sp,
                        new HudSyncPacket(false, null, "", "", "", 0, 0L, msg, res.currentRevision()));
                return;
            }
            var handle = res.value();
            var state = WarfareStateData.get(sp.getServer()).current();
            UUID firstCid = handle.companyIds().iterator().next();
            var company = state.companies.get(firstCid);
            PacketDistributor.sendToPlayer(sp, new HudSyncPacket(
                    true, handle.handleId(),
                    company == null ? "" : company.name(),
                    company == null ? "" : company.order().name(),
                    company == null ? "" : company.formation().name(),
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
                PacketDistributor.sendToPlayer(sp, new HudSyncPacket(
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
                String activeOrder = firstCompany != null ? firstCompany.order().name() : kind.name();
                String activeFormation = firstCompany != null ? firstCompany.formation().name() : formation.name();
                PacketDistributor.sendToPlayer(sp, new HudSyncPacket(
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
                PacketDistributor.sendToPlayer(sp, new HudSyncPacket(
                        false, null, "", "", "", 0, 0L, msg, result.currentRevision()));
            }
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            // Silently refuse malformed or unready client packet state without crashing server tick (§12).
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
        if (!initialized) return;
        try {
            IntelSnapshot.ViewerMapSnapshot view = buildViewerMapSnapshot(sp, pkt.preferredPolityId(), pkt.includeOpOverride());
            PacketDistributor.sendToPlayer(sp, toPacket(view));
        } catch (IllegalStateException unavailable) {
            // Warfare state unavailable; skip snapshot cleanly.
        }
    }

    record WarRoomWarfareSummary(int activeWars, int activePacts, boolean underSiege) { }

    static WarRoomWarfareSummary summarizeSettlementWarfare(
            WarfareState state, UUID settlementId, UUID polityId, boolean settlementVisible) {
        if (state == null || !settlementVisible || settlementId == null || polityId == null) {
            return new WarRoomWarfareSummary(0, 0, false);
        }
        int activeWars = 0;
        for (var w : state.wars.values()) {
            if (w.phase() == dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.WarPhase.CLOSED
                    || w.phase() == dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.WarPhase.RECOVERY_TRUCE) continue;
            if (w.isAttackerSide(polityId) || w.isDefenderSide(polityId)) {
                activeWars++;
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
        return new WarRoomWarfareSummary(activeWars, activePacts, underSiege);
    }

    private static void sendWarRoomV2Snapshot(ServerPlayer sp, RequestWarRoomV2Packet pkt) {
        if (!initialized) return;
        boolean legacyRecruits = WarfareConfig.enabled()
                && WarfareConfig.get(WarfareConfig.MILITARY, Boolean.TRUE)
                && net.neoforged.fml.ModList.get().isLoaded("recruits");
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
                var ledger = state.ledgers.get(s.id());
                if (ledger != null) {
                    serviceCredits = ledger.serviceCredits();
                    foodReserve = ledger.foodReserveUnits();
                }
            }
            int companyCount = 0;
            int activeSoldiers = 0;
            for (var co : state.companies.values()) {
                boolean owns = sp.getUUID().equals(co.commanderId()) || (polityId != null && polityId.equals(co.polityId()));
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
            PacketDistributor.sendToPlayer(sp, new WarRoomV2SnapshotPacket(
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
                    state.revision));
        } catch (IllegalStateException unavailable) {
            var preset = WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD);
            PacketDistributor.sendToPlayer(sp, new WarRoomV2SnapshotPacket(
                    pkt.requestId(), false,
                    preset.name(), "unavailable", activeNativeWarfare(), legacyRecruits,
                    "", "", false, 0, 0, 0L, 0L, 0, 0, "NONE", 0, 0, 0L));
        }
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

    public static void sendToServer(CustomPacketPayload packet) {
        if (initialized && packet != null) {
            PacketDistributor.sendToServer(packet);
        }
    }

    private static String clamp(String v, int max) {
        if (v == null) return "";
        return v.length() <= max ? v : v.substring(0, max);
    }
}
