package dev.otectus.mcakingdoms.presentation;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.network.OverlayPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class ServerPresentationEvents {
    private static final Map<UUID, OverlayPacket> LAST_SENT = new HashMap<>();

    private ServerPresentationEvents() {
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            onPlayerTickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.PRESENTATION, kdTimed);
        }
    }

    private static void onPlayerTickTimed(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)
                || player.tickCount % 10 != 0) {
            return;
        }
        poll(player).ifPresent(packet -> NetworkHandler.sendOverlay(player, packet));
        // At most one gallery-stale notice per player every ten ticks, however many settlements they just learned of.
        try {
            if (SettlementKnowledge.get(player.getServer()).consumeChanged(player.getUUID()))
                NetworkHandler.galleryChanged(player, dev.otectus.mcakingdoms.network.GalleryStalePacket.Reason.KNOWLEDGE);
        } catch (IllegalStateException unavailable) {
            // Discovery is not loaded on this thread or server yet; the next poll tells the client.
        }
    }

    /** Reloaded kingdom definitions change every player's gallery. */
    @SubscribeEvent
    public static void onDefinitionsReloaded(dev.otectus.mcakingdoms.api.event.KingdomDefinitionsReloadedEvent event) {
        var server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            NetworkHandler.galleryChanged(player, dev.otectus.mcakingdoms.network.GalleryStalePacket.Reason.DEFINITIONS);
    }

    /** The overlay change this player has not been sent yet, if any. */
    static Optional<OverlayPacket> poll(ServerPlayer player) {
        KingdomsService service;
        try {
            service = McaKingdomsApi.get(player.getServer());
        } catch (IllegalStateException ignored) {
            return Optional.empty();
        }
        SettlementKnowledge knowledge = SettlementKnowledge.get(player.getServer());
        Optional<SettlementView> current = service.getSettlementAt(player.serverLevel(), player.blockPosition());
        current.ifPresent(settlement -> {
            if (knowledge.discover(player.getUUID(), settlement.id())) {
                dev.otectus.mcakingdoms.advancement.QuestTriggers.discovered(player, Optional.of(settlement.kingdomId()), dev.otectus.mcakingdoms.api.external.ResolvedSettlement.NATIVE);
                sendDiscoveryCue(player, settlement.displayName());
            }
        });
        // Outside every MCA: Kingdoms settlement, another mod's settlement (Millénaire, MineColonies) is shown the same way,
        // as its provider's banner setting allows.
        final Optional<dev.otectus.mcakingdoms.api.external.ExternalSettlement> external = current.isEmpty() ? externalAt(player) : Optional.empty();
        var externalData = external.isPresent() ? dev.otectus.mcakingdoms.external.ExternalSettlementData.get(player.getServer()) : null;
        external.ifPresent(settlement -> {
            if (externalData.discover(player.getUUID(), settlement.id())) {
                dev.otectus.mcakingdoms.advancement.QuestTriggers.discovered(player, settlement.kingdom(), settlement.provider());
                sendDiscoveryCue(player, settlement.displayName());
            }
        });
        var banner = external.map(ServerPresentationEvents::banner).orElse(dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.Banner.ALWAYS);
        OverlayPacket packet = current.flatMap(settlement -> service.getKingdom(settlement.kingdomId())
                        .map(kingdom -> new OverlayPacket(Optional.of(player.level().dimension().location()),
                                Optional.of(SettlementSummary.from(settlement)),
                                Optional.of(KingdomSummary.from(kingdom)))))
                .or(() -> external.filter(settlement -> banner != dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.Banner.NEVER)
                        .map(settlement -> new OverlayPacket(Optional.of(player.level().dimension().location()),
                                Optional.of(SettlementSummary.from(settlement, player, false)), Optional.of(kingdomOf(service, settlement)))))
                .orElseGet(() -> OverlayPacket.clear(player.level().dimension().location()));
        OverlayPacket previous = LAST_SENT.get(player.getUUID());
        if (packet.equals(previous) || previous == null && packet.settlement().isEmpty()) return Optional.empty();
        LAST_SENT.put(player.getUUID(), packet);
        // The visit is recorded whatever the player's client shows, so each client option sees the same first entry.
        boolean firstVisit = packet.settlement()
                .map(settlement -> settlement.isExternal() ? externalData.visit(player.getUUID(), settlement.id())
                        : knowledge.recordVisit(player.getUUID(), settlement.id())).orElse(false);
        if (packet.settlement().map(SettlementSummary::isExternal).orElse(false) && !firstVisit
                && banner == dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.Banner.FIRST_VISIT)
            return Optional.of(OverlayPacket.clear(player.level().dimension().location()));
        return Optional.of(firstVisit ? packet.asFirstVisit() : packet);
    }

    private static void sendDiscoveryCue(ServerPlayer player, String settlementName) {
        if (player == null || player.getServer() == null) return;
        var cue = net.minecraft.network.chat.Component.translatableWithFallback(
                "notice.mcakingdoms.discovered_hub",
                "Discovered %s. Press %s to open Kingdom Hub.",
                settlementName,
                net.minecraft.network.chat.Component.keybind("key.mcakingdoms.actions"))
                .withStyle(style -> style.withClickEvent(new net.minecraft.network.chat.ClickEvent(
                        net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND, "/kingdoms open settlement.here")));
        player.sendSystemMessage(cue);
    }

    private static Optional<dev.otectus.mcakingdoms.api.external.ExternalSettlement> externalAt(ServerPlayer player) {
        try {
            return dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi.at(player.serverLevel(), player.blockPosition());
        } catch (RuntimeException | LinkageError unavailable) {
            return Optional.empty();
        }
    }

    private static dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.Banner banner(dev.otectus.mcakingdoms.api.external.ExternalSettlement settlement) {
        var fallback = dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.Banner.ALWAYS;
        return switch (settlement.provider().getPath()) {
            case "millenaire" -> dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.get(dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.MILLENAIRE_BANNER, fallback);
            case "minecolonies" -> dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.get(dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.MINECOLONIES_BANNER, fallback);
            default -> fallback;
        };
    }

    /**
     * The kingdom line under an external settlement's name: its affiliated kingdom, or, unaffiliated, the provider's own
     * word for it ("Millénaire village") with the neutral emblem.
     */
    public static KingdomSummary kingdomOf(KingdomsService service, dev.otectus.mcakingdoms.api.external.ExternalSettlement settlement) {
        return settlement.kingdom().flatMap(service::getKingdom).map(KingdomSummary::from)
                .orElseGet(() -> new KingdomSummary(SettlementSummary.NO_KINGDOM, "external.mcakingdoms.provider." + settlement.provider().getPath(),
                        new net.minecraft.resources.ResourceLocation("mcakingdoms", "external"), 0xC8B68A));
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        LAST_SENT.remove(event.getEntity().getUUID());
        NetworkHandler.forgetPlayer(event.getEntity().getUUID());
        dev.otectus.mcakingdoms.compat.townstead.network.TownsteadCivicNetwork.forgetPlayer(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        LAST_SENT.remove(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        LAST_SENT.clear();
        NetworkHandler.clear();
        dev.otectus.mcakingdoms.compat.townstead.network.TownsteadCivicNetwork.clearServerState();
        dev.otectus.mcakingdoms.compat.maps.MapMarkers.clear();
    }
}
