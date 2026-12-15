package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.network.LedgerPagePacket;
import dev.otectus.mcakingdoms.network.OverlayPacket;
import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import dev.otectus.mcakingdoms.presentation.PresentationConfig;
import dev.otectus.mcakingdoms.presentation.SettlementSummary;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

import java.util.UUID;

public final class ClientPresentationState {
    private static LedgerPagePacket ledgerPage;
    private static OverlayPacket currentOverlay = OverlayPacket.empty();
    private static ResourceLocation clientDimension;
    private static UUID lastSettlement;
    private static ResourceLocation lastKingdom;
    private static int overlayTicks;
    private static int overlayDuration;

    private ClientPresentationState() {
    }

    public static void receiveLedgerPage(LedgerPagePacket page) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen instanceof VillageLedgerScreen ledgerScreen) {
            if (ledgerScreen.receive(page)) ledgerPage = page;
        }
    }

    public static void receiveOverlay(OverlayPacket packet) {
        Minecraft minecraft = Minecraft.getInstance();
        ResourceLocation actualDimension = minecraft.level == null
                ? null : minecraft.level.dimension().location();
        if (packet.dimension().isPresent() && !packet.dimension().orElseThrow().equals(actualDimension)) {
            return;
        }
        if (!java.util.Objects.equals(clientDimension, actualDimension)) {
            clearTransientState();
            clientDimension = actualDimension;
        }
        if (packet.settlement().isEmpty()) {
            // Left the settlement: a banner still waiting behind a screen must not appear for a place no longer here.
            currentOverlay = OverlayPacket.empty();
            lastSettlement = null;
            overlayTicks = 0;
            return;
        }
        SettlementSummary settlement = packet.settlement().orElseThrow();
        KingdomSummary kingdom = packet.kingdom().orElseThrow();
        boolean changedSettlement = !settlement.id().equals(lastSettlement);
        boolean changedKingdom = !kingdom.id().equals(lastKingdom);
        currentOverlay = packet;
        lastSettlement = settlement.id();
        lastKingdom = kingdom.id();
        if (PresentationConfig.SHOW_SETTLEMENT_OVERLAY.get() && changedSettlement
                && (!PresentationConfig.FIRST_VISIT_ONLY.get() || packet.firstVisit())
                && (!PresentationConfig.KINGDOM_BORDERS_ONLY.get() || changedKingdom)) {
            overlayTicks = PresentationConfig.OVERLAY_DURATION_TICKS.get();
            overlayDuration = overlayTicks;
        } else if (changedSettlement) {
            // A different settlement that does not qualify for a banner must not inherit another one's remaining time.
            overlayTicks = 0;
        }
    }

    /** The banner can be seen only with no screen open and the HUD shown; its time runs only then. */
    static boolean overlayVisible(Minecraft minecraft) {
        return minecraft.screen == null && !minecraft.options.hideGui && !minecraft.isPaused();
    }

    public static void openLedger() {
        openLedger(null);
    }

    public static void openLedger(net.minecraft.client.gui.screens.Screen parent) {
        Minecraft.getInstance().setScreen(new VillageLedgerScreen(parent, ledgerPage));
    }

    public static void receiveAmbientNotice(dev.otectus.mcakingdoms.network.NetworkHandler.AmbientNoticePacket packet) {
        if (!PresentationConfig.REALMS_AMBIENT_NOTICES.get()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        minecraft.gui.getChat().addMessage(dev.otectus.mcakingdoms.interaction.InteractionNetwork.component(packet.json()));
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        InteractionClient.tickKeys();
        dev.otectus.mcakingdoms.client.warfare.FieldCommandClient.tickKeys();
        dev.otectus.mcakingdoms.client.guide.GuideKingdoms.tick();
        Minecraft minecraft = Minecraft.getInstance();
        ResourceLocation dimension = minecraft.level == null ? null : minecraft.level.dimension().location();
        if (clientDimension == null) {
            clientDimension = dimension;
        } else if (!java.util.Objects.equals(clientDimension, dimension)) {
            clearTransientState();
            PoliticalPresentation.dimensionChanged();
            clientDimension = dimension;
        } else if (overlayTicks > 0 && overlayVisible(minecraft)) {
            // Deferred while a screen or F1 hides the HUD, so the whole banner shows once the view is clear.
            overlayTicks--;
        }
    }

    @EventBusSubscriber(modid = "mcakingdoms", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
    public static final class Layers {
        private Layers() {
        }

        @SubscribeEvent
        public static void registerLayers(RegisterGuiLayersEvent event) {
            event.registerAboveAll(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "settlement_overlay"), (guiGraphics, deltaTracker) -> {
                if (overlayTicks <= 0 || currentOverlay.settlement().isEmpty()
                        || !PresentationConfig.SHOW_SETTLEMENT_OVERLAY.get()) return;
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft.options.hideGui || minecraft.screen != null) return;

                SettlementSummary settlement = currentOverlay.settlement().orElseThrow();
                KingdomSummary kingdom = currentOverlay.kingdom().orElseThrow();
                SettlementOverlayRenderer.render(guiGraphics, minecraft.font, settlement, kingdom,
                        guiGraphics.guiWidth(), guiGraphics.guiHeight(),
                        PresentationConfig.OVERLAY_Y.get(), overlayTicks, overlayDuration,
                        deltaTracker.getGameTimeDeltaPartialTick(false));
            });
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        PinnedTask.forgetServer();
        clearAll();
        // The next server has its own kingdoms; nothing from this one is shown there.
        dev.otectus.mcakingdoms.client.guide.GuideKingdoms.clear();
    }

    /** The server sent its recipes (joining, /reload): an open Book shows the new ones at the same reading position. */
    @SubscribeEvent
    public static void onRecipesUpdated(net.neoforged.neoforge.client.event.RecipesUpdatedEvent event) {
        if (Minecraft.getInstance().screen instanceof KingdomGuideScreen guide) guide.refreshArticle();
    }

    /** Tags decide which items an ingredient accepts, so a tag update is also a recipe change for the Book. */
    @SubscribeEvent
    public static void onTagsUpdated(net.neoforged.neoforge.event.TagsUpdatedEvent event) {
        if (event.getUpdateCause() == net.neoforged.neoforge.event.TagsUpdatedEvent.UpdateCause.CLIENT_PACKET_RECEIVED
                && Minecraft.getInstance().screen instanceof KingdomGuideScreen guide) guide.refreshArticle();
    }

    private static void clearTransientState() {
        currentOverlay = OverlayPacket.empty();
        lastSettlement = null;
        lastKingdom = null;
        overlayTicks = 0;
        ledgerPage = null;
        dev.otectus.mcakingdoms.client.warfare.FieldHudOverlay.clear();
        dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.clearClientState();
    }

    private static void clearAll() {
        clearTransientState();
        clientDimension = null;
    }
}
