package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.politics.*;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import net.minecraft.core.RegistryAccess;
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
 * Read-only political ledger pages. Mutations travel only through the reviewed Kingdom Tasks protocol, so a
 * query carries no request at all (protocol 2; protocol 1 carried an ignored one the server still parsed).
 * Protocol 3 adds each row's translated title and detail, so the screen reads in the player's language. Protocol 4 adds
 * each row's labelled fields, the viewer's header (status, leader, capital, elections, regency and their own
 * responsibilities), the kingdom's heraldry and whether a government exists, for the sectioned Kingdom page.
 */
public final class PoliticalNetwork {
    private static final Map<UUID, Integer> LAST_REQUEST = new HashMap<>();
    private static Consumer<Reply> receiver = ignored -> { };
    public record Query(UUID id, String kingdom, String tab, int offset) implements CustomPacketPayload {
        public static final Type<Query> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "political_query"));
        public static final StreamCodec<FriendlyByteBuf, Query> STREAM_CODEC = StreamCodec.ofMember(Query::encode, Query::decode);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        public void encode(FriendlyByteBuf b) { b.writeUUID(id); b.writeUtf(kingdom, 128); b.writeUtf(tab, 32); b.writeVarInt(offset); }
        public static Query decode(FriendlyByteBuf b) { return new Query(b.readUUID(), b.readUtf(128), b.readUtf(32), b.readVarInt()); }
    }
    /**
     * {@code titles}/{@code details} are serialized components, one per page row, in row order; {@code fields} gives each
     * row's labelled facts as alternating serialized label and value. {@code header} is the viewer's summary of the kingdom.
     */
    public record Reply(Page page, Result result, List<String> titles, List<String> details, String kingdomName,
                        List<List<String>> fields, List<String> header, String heraldry, int color, boolean governed) implements CustomPacketPayload {
        public static final Type<Reply> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "political_reply"));
        public static final StreamCodec<FriendlyByteBuf, Reply> STREAM_CODEC = StreamCodec.ofMember(Reply::encode, Reply::decode);
        public Reply(Page page, Result result) { this(page, result, List.of(), List.of(), "", List.of(), List.of(), "", 0, false); }
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
        public void encode(FriendlyByteBuf b) { b.writeUtf(PoliticalPacking.bounded(this), LIMIT); }
        public static Reply decode(FriendlyByteBuf b) {
            Reply reply = PoliticalSavedData.JSON.fromJson(b.readUtf(60000), Reply.class);
            if (reply == null) throw new IllegalArgumentException("Invalid political reply");
            return reply;
        }
    }
    private PoliticalNetwork() { }
    public static void init() {
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(PoliticalNetwork.class);
    }
    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(Query.TYPE, Query.STREAM_CODEC, (q, ctx) -> ctx.enqueueWork(() -> {
            if (!(ctx.player() instanceof ServerPlayer player)) return;
            int now = player.getServer().getTickCount(); Integer before = LAST_REQUEST.get(player.getUUID());
            if (before != null && now >= before && now - before < 4) return;
            LAST_REQUEST.put(player.getUUID(), now);
            try {
                try { dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(player.getServer()).ensureFreshIfStale(); } catch (RuntimeException ignored) { }
                PoliticalService service = KingdomsPoliticsApi.get(player.getServer());
                Page page = service.page(player, q.id(), q.kingdom(), q.tab(), q.offset());
                List<String> titles = new ArrayList<>(), details = new ArrayList<>(), header = new ArrayList<>();
                List<List<String>> fields = new ArrayList<>();
                RegistryAccess registries = player.serverLevel().registryAccess();
                if (service instanceof GovernmentService government) {
                    for (var row : government.present(player, page)) {
                        titles.add(net.minecraft.network.chat.Component.Serializer.toJson(row.title(), registries));
                        details.add(net.minecraft.network.chat.Component.Serializer.toJson(row.detail(), registries));
                        var pairs = new ArrayList<String>();
                        for (var field : row.fields()) { pairs.add(net.minecraft.network.chat.Component.Serializer.toJson(field.label(), registries)); pairs.add(net.minecraft.network.chat.Component.Serializer.toJson(field.value(), registries)); }
                        fields.add(pairs);
                    }
                    government.header(player, q.kingdom()).forEach(line -> header.add(net.minecraft.network.chat.Component.Serializer.toJson(line, registries)));
                }
                var kingdom = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(player.getServer()).getKingdom(ResourceLocation.tryParse(q.kingdom()) == null ? ResourceLocation.fromNamespaceAndPath("minecraft", "missing") : ResourceLocation.parse(q.kingdom()));
                String name = kingdom.map(k -> net.minecraft.network.chat.Component.Serializer.toJson(net.minecraft.network.chat.Component.translatable(k.translationKey()), registries)).orElse("");
                PacketDistributor.sendToPlayer(player, new Reply(page, null, titles, details, name, fields, header,
                        kingdom.map(k -> k.heraldryIcon().toString()).orElse(""), kingdom.map(dev.otectus.mcakingdoms.api.KingdomView::uiColor).orElse(0),
                        service.government(q.kingdom()).isPresent()));
            } catch (IllegalArgumentException | IllegalStateException ignored) { }
        }));
        registrar.playToClient(Reply.TYPE, Reply.STREAM_CODEC, (r, ctx) -> ctx.enqueueWork(() -> receiver.accept(r)));
    }
    static final int LIMIT = 60000;
    public static void receiver(Consumer<Reply> value) { receiver = value; }
    public static void send(Query query) { PacketDistributor.sendToServer(query); }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { LAST_REQUEST.remove(event.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { LAST_REQUEST.clear(); }
}
