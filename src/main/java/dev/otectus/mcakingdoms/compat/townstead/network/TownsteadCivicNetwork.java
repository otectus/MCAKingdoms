package dev.otectus.mcakingdoms.compat.townstead.network;

import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaCommunityRef;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi;
import dev.otectus.mcakingdoms.api.factions.KingdomsFactionsService;
import dev.otectus.mcakingdoms.compat.townstead.TownsteadIntegrationConfig;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Dedicated bounded request channel for the optional Blueprint civic header. */
public final class TownsteadCivicNetwork {
    private static final AtomicLong REQUEST_IDS = new AtomicLong();
    private static final Map<UUID, Integer> LAST_REQUEST = new ConcurrentHashMap<>();
    private static volatile Consumer<TownsteadCivicHeaderPacket> receiver = ignored -> { };

    private TownsteadCivicNetwork() {
    }

    public static void init() {
    }

    public static void register(PayloadRegistrar registrar) {
        registrar.playToServer(TownsteadCivicRequestPacket.TYPE, TownsteadCivicRequestPacket.STREAM_CODEC,
                (packet, ctx) -> ctx.enqueueWork(() -> {
                    if (ctx.player() instanceof ServerPlayer player) handle(packet, player);
                }));
        registrar.playToClient(TownsteadCivicHeaderPacket.TYPE, TownsteadCivicHeaderPacket.STREAM_CODEC,
                (packet, ctx) -> ctx.enqueueWork(() -> receiver.accept(packet)));
    }

    public static void setClientReceiver(Consumer<TownsteadCivicHeaderPacket> clientReceiver) {
        receiver = clientReceiver == null ? ignored -> { } : clientReceiver;
    }

    public static long request(ResourceLocation dimension, int villageId) {
        long id = REQUEST_IDS.updateAndGet(previous -> previous == Long.MAX_VALUE ? 1 : previous + 1);
        PacketDistributor.sendToServer(new TownsteadCivicRequestPacket(id, dimension, villageId));
        return id;
    }

    public static void forgetPlayer(UUID playerId) {
        LAST_REQUEST.remove(playerId);
    }

    public static void clearServerState() {
        LAST_REQUEST.clear();
    }

    private static void handle(TownsteadCivicRequestPacket packet, ServerPlayer player) {
        if (player == null || !TownsteadIntegrationConfig.ENABLE_BLUEPRINT_HEADER.get()
                || !player.level().dimension().location().equals(packet.dimension())) return;
        int now = player.getServer().getTickCount();
        Integer previous = LAST_REQUEST.get(player.getUUID());
        if (previous != null && now >= previous && now - previous < 10) return;
        LAST_REQUEST.put(player.getUUID(), now);
        KingdomsService kingdoms;
        try {
            kingdoms = McaKingdomsApi.get(player.getServer());
        } catch (IllegalStateException unavailable) {
            return;
        }
        Optional<SettlementView> settlement = kingdoms.getSettlementForMcaVillage(packet.dimension(), packet.villageId())
                .or(() -> dev.otectus.mcakingdoms.compat.mca.McaCompat.findOrLinkVillageSettlement(
                        player.serverLevel(), kingdoms, packet.villageId()));
        Optional<TownsteadCivicHeaderPacket.Header> header = settlement
                .filter(value -> authorized(player, value))
                .map(value -> {
                    dev.otectus.mcakingdoms.compat.mca.McaCompat.reconcileVillageName(player.serverLevel(), kingdoms, value.id());
                    return kingdoms.getSettlement(value.id()).orElse(value);
                })
                .map(value -> kingdoms.getKingdom(value.kingdomId())
                        .filter(KingdomView::defined)
                        .map(kingdom -> header(player, value, kingdom))
                        .orElseGet(() -> fallbackHeader(player, value)));
        PacketDistributor.sendToPlayer(player,
                new TownsteadCivicHeaderPacket(packet.requestId(), packet.dimension(), packet.villageId(), header));
    }

    private static boolean authorized(ServerPlayer player, SettlementView settlement) {
        if (!settlement.dimension().equals(player.level().dimension())) return false;
        long range = TownsteadIntegrationConfig.BLUEPRINT_REQUEST_RANGE.get();
        return player.blockPosition().distSqr(settlement.anchor()) <= range * range;
    }

    private static TownsteadCivicHeaderPacket.Header header(ServerPlayer player, SettlementView settlement,
                                                             KingdomView kingdom) {
        String standing = "neutral";
        try {
            KingdomsFactionsService factions = KingdomsFactionsApi.get(player.getServer());
            standing = factions.getStanding(player.getUUID(), kingdom.id())
                    .map(value -> value.tierId()).orElse("neutral");
            Optional<McaCommunityRef> community = Optional.ofNullable(
                            settlement.externalRefs().get(McaCommunityRef.EXTERNAL_REF_NAMESPACE))
                    .flatMap(McaCommunityRef::parse);
            if (community.isPresent()) {
                var local = factions.getLocalStanding(player.getUUID(), community.get());
                if (local.isPresent()) standing = standing + " / local " + local.getAsInt();
            }
        } catch (RuntimeException ignored) {
            // Faction and local standing are optional presentation inputs.
        }
        String authority = "";
        try {
            authority = dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority.get(player.getServer())
                    .map(a -> a.resolve(settlement.id(), dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority.Domain.LOCAL_GOVERNMENT))
                    .map(TownsteadCivicNetwork::authorityKey).orElse("");
        } catch (RuntimeException ignored) {
            // The owner line is optional presentation; the header still shows the settlement and kingdom.
        }
        return new TownsteadCivicHeaderPacket.Header(settlement.displayName(), kingdom.id(),
                kingdom.translationKey(), kingdom.heraldryIcon(), kingdom.uiColor(), standing, authority, settlement.id());
    }

    private static TownsteadCivicHeaderPacket.Header fallbackHeader(ServerPlayer player, SettlementView settlement) {
        String authority = "";
        try {
            authority = dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority.get(player.getServer())
                    .map(a -> a.resolve(settlement.id(), dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority.Domain.LOCAL_GOVERNMENT))
                    .map(TownsteadCivicNetwork::authorityKey).orElse("");
        } catch (RuntimeException ignored) {
        }
        net.minecraft.resources.ResourceLocation kId = settlement.kingdomId();
        String translationKey = "kingdom." + kId.getNamespace() + "." + kId.getPath();
        net.minecraft.resources.ResourceLocation fallbackEmblem =
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("mcakingdoms", "textures/gui/heraldry/external.png");
        return new TownsteadCivicHeaderPacket.Header(settlement.displayName(), kId,
                translationKey, fallbackEmblem, 0xC8B68A, "neutral", authority, settlement.id());
    }

    static String authorityKey(dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority.Resolution local) {
        String base = dev.otectus.mcakingdoms.compat.townstead.TownsteadText.PREFIX + "header.local_";
        return switch (local.state()) {
            case CONFLICT -> base + "conflict";
            case EXTERNAL_UNAVAILABLE, RECOVERY_REQUIRED -> base + "waiting";
            default -> switch (local.owner()) {
                case MCA_KINGDOMS -> base + "kingdoms";
                case TOWNSTEAD -> base + "townstead";
                case MCA_CAPITALS -> base + "capitals";
                default -> base + "none";
            };
        };
    }
}
