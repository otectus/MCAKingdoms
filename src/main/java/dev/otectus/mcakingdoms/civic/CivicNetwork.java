package dev.otectus.mcakingdoms.civic;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.bus.api.SubscribeEvent;
import java.util.*;
import java.util.function.Consumer;

/**
 * The Guilds screen's read channel. Requests cannot name another player and run on the authenticated server thread.
 *
 * <p>Protocol 4 is read-only and carries the structured {@link CivicViews.Guild}: joining, leaving and every service go
 * through Kingdom Tasks' reviewed workflow (the screen opens it with the guild chosen), so there is one consequential path.
 * The older mutation actions are refused.
 */
public final class CivicNetwork {
    private static final com.google.gson.Gson JSON = new com.google.gson.GsonBuilder().disableHtmlEscaping().create();
    /** Only {@code READ} is accepted; the rest stay so an older peer's message decodes and is refused. */
    public enum Action { READ, JOIN, LEAVE, INTRODUCE, COMMISSIONS, HOSPITALITY, WORKSHOP }
    public record Query(UUID request, int index, Action action, String organization) implements CustomPacketPayload {
        public static final Type<Query> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "civic_query"));
        public static final StreamCodec<FriendlyByteBuf, Query> STREAM_CODEC = StreamCodec.ofMember(Query::encode, Query::decode);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        public void encode(FriendlyByteBuf b) { b.writeUUID(request); b.writeVarInt(index); b.writeEnum(action); b.writeUtf(organization, 128); }
        public static Query decode(FriendlyByteBuf b) { return new Query(b.readUUID(), b.readVarInt(), b.readEnum(Action.class), b.readUtf(128)); }
    }
    public record Reply(UUID request, CivicViews.View view, String outcome) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "civic_reply"));
        public static final StreamCodec<FriendlyByteBuf, Reply> STREAM_CODEC = StreamCodec.ofMember(Reply::encode, Reply::decode);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        public void encode(FriendlyByteBuf b) {
            b.writeUUID(request); var v = view; b.writeUtf(v.organization(), 128); b.writeUtf(v.nameKey(), 256);
            b.writeVarInt(v.index()); b.writeVarInt(v.total()); b.writeBoolean(v.active());
            // H08: a line that would not fit its slot is sent clipped; a guild view over the budget is left out and the
            // client shows the lines, so an oversized view never fails to send.
            b.writeCollection(v.lines(), (out, s) -> {
                String json = net.minecraft.network.chat.Component.Serializer.toJson(s, net.minecraft.core.RegistryAccess.EMPTY);
                out.writeUtf(json.length() <= 2048 ? json : net.minecraft.network.chat.Component.Serializer.toJson(dev.otectus.mcakingdoms.network.PayloadBudget.clip(s, 500), net.minecraft.core.RegistryAccess.EMPTY), 2048);
            });
            b.writeUtf(dev.otectus.mcakingdoms.network.PayloadBudget.clip(outcome, 512), 512);
            String guild = v.guild() == null ? "" : JSON.toJson(v.guild()); b.writeUtf(dev.otectus.mcakingdoms.network.PayloadBudget.fits(guild) ? guild : "", 60000);
        }
        public static Reply decode(FriendlyByteBuf b) {
            UUID id = b.readUUID(); String org = b.readUtf(128), name = b.readUtf(256); int index = b.readVarInt(), total = b.readVarInt();
            boolean active = b.readBoolean(); int count = b.readVarInt(); if (count < 0 || count > 32) throw new IllegalArgumentException("Oversized guild view");
            List<net.minecraft.network.chat.Component> lines = new ArrayList<>();
            for (int i = 0; i < count; i++) lines.add(Objects.requireNonNull(net.minecraft.network.chat.Component.Serializer.fromJson(b.readUtf(2048), net.minecraft.core.RegistryAccess.EMPTY)));
            String outcome = b.readUtf(512); String guild = b.readUtf(60000);
            return new Reply(id, new CivicViews.View(org, name, index, total, active, lines, guild.isEmpty() ? null : JSON.fromJson(guild, CivicViews.Guild.class)), outcome);
        }
    }
    private static final Map<UUID, Integer> LAST = new HashMap<>();
    private static final Map<UUID, Integer> LAST_MUTATION = new HashMap<>();
    private static Consumer<Reply> receiver = ignored -> { };
    private CivicNetwork() { }
    public static void init() {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(CivicNetwork.class);
    }
    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Query.TYPE, Query.STREAM_CODEC, (q, ctx) -> ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player) || q.index() < 0 || q.index() > 4096) return;
            var throttle = q.action() == Action.READ ? LAST : LAST_MUTATION;
            int now = player.getServer().getTickCount(); var before = throttle.get(player.getUUID());
            if (before != null && now >= before && now - before < 4) return;
            throttle.put(player.getUUID(), now);
            try {
                var view = CivicViews.own(player, q.index());
                // Consequential actions are reviewed in Kingdom Tasks; this channel only reads.
                String outcome = q.action() == Action.READ ? "" : "civic.use_tasks";
                PacketDistributor.sendToPlayer(player, new Reply(q.request(), view, outcome));
            } catch (IllegalArgumentException | IllegalStateException ignored) { }
        }));
        registrar.playToClient(Reply.TYPE, Reply.STREAM_CODEC, (r, ctx) -> ctx.enqueueWork(() -> receiver.accept(r)));
    }
    public static void receiver(Consumer<Reply> value) { receiver = value; }
    public static void send(Query query) { PacketDistributor.sendToServer(query); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { LAST.remove(e.getEntity().getUUID()); LAST_MUTATION.remove(e.getEntity().getUUID()); }
    @SubscribeEvent public static void stop(ServerStoppedEvent e) { LAST.clear(); LAST_MUTATION.clear(); }
}
