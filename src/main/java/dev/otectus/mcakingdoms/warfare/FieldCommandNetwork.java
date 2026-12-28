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
            if (!Float.isFinite(facingYaw)) {
                facingYaw = Float.NaN; // rejected cleanly on main thread by FieldOrderService
            }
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
            List<WarRoomAction> actions) implements CustomPacketPayload {
        public static final Type<WarRoomV2SnapshotPacket> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "field_war_room_v2_snapshot"));
        public static final StreamCodec<FriendlyByteBuf, WarRoomV2SnapshotPacket> STREAM_CODEC =
                StreamCodec.ofMember(WarRoomV2SnapshotPacket::encode, WarRoomV2SnapshotPacket::decode);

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
            b.writeUtf(statusKey, 96);
            b.writeUtf(statusOpponent, 80);
            b.writeVarLong(statusRemainingTicks);
            b.writeVarInt(actions.size());
            for (WarRoomAction a : actions) {
                b.writeUtf(a.actionId(), 64);
                b.writeUtf(a.labelKey(), 96);
                b.writeBoolean(a.enabled());
                b.writeUtf(a.reasonKey(), 96);
                b.writeUtf(a.nextActionKey(), 64);
                b.writeBoolean(a.urgent());
            }
        }

        public static WarRoomV2SnapshotPacket decode(FriendlyByteBuf b) {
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
                String activeOrder = orderKey(firstCompany != null ? firstCompany.order().name() : kind.name());
                String activeFormation = formationKey(firstCompany != null ? firstCompany.formation().name() : formation.name());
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
            long rev = 0L;
            try { rev = WarfareStateData.get(sp.getServer()).current().revision; } catch (RuntimeException ignored) { }
            PacketDistributor.sendToPlayer(sp, new HudSyncPacket(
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
        if (!initialized) return;
        try {
            IntelSnapshot.ViewerMapSnapshot view = buildViewerMapSnapshot(sp, pkt.preferredPolityId(), pkt.includeOpOverride());
            PacketDistributor.sendToPlayer(sp, toPacket(view));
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
                    state.revision,
                    summary.statusKey(),
                    summary.statusOpponent(),
                    summary.statusRemainingTicks(),
                    computedActions));
        } catch (IllegalStateException unavailable) {
            var preset = WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD);
            PacketDistributor.sendToPlayer(sp, new WarRoomV2SnapshotPacket(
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
