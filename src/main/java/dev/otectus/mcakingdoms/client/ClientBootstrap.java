package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.client.townstead.TownsteadBlueprintHeader;
import net.minecraftforge.common.MinecraftForge;

public final class ClientBootstrap {
    private ClientBootstrap() {
    }

    public static void init() {
        BookGuideClient.init();
        InteractionClient.init();
        NetworkHandler.setClientReceivers(ClientPresentationState::receiveLedgerPage,
                ClientPresentationState::receiveOverlay, ClientPresentationState::openLedger);
        NetworkHandler.setAmbientNoticeReceiver(ClientPresentationState::receiveAmbientNotice);
        NetworkHandler.setHomelandMapReceiver(HomelandsMapScreen::receivePacket);
        NetworkHandler.setGalleryReceiver(dev.otectus.mcakingdoms.client.guide.GuideKingdoms::receive);
        NetworkHandler.setGalleryStaleReceiver(ignored -> dev.otectus.mcakingdoms.client.guide.GuideKingdoms.invalidate());
        NetworkHandler.setMapPointsReceiver(dev.otectus.mcakingdoms.client.maps.ClientMapPoints::receive);
        MinecraftForge.EVENT_BUS.register(dev.otectus.mcakingdoms.client.maps.ClientMapPoints.class);
        dev.otectus.mcakingdoms.client.maps.ClientMapPoints.installHostRefresh();
        TownsteadBlueprintHeader.init();
        dev.otectus.mcakingdoms.client.mca.McaBlueprintRankClient.init();
        ClientRules.init();
        dev.otectus.mcakingdoms.civic.CivicNetwork.receiver(GuildScreen::receive);
        dev.otectus.mcakingdoms.politics.PoliticalNetwork.receiver(dev.otectus.mcakingdoms.client.politics.KingdomScreen::receive);
        dev.otectus.mcakingdoms.warfare.WarfareNetwork.receiver(snapshot -> {
            if (!WarRoomScreen.receive(snapshot)) {
                dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen.onLegacySnapshot(snapshot);
            }
        });
        dev.otectus.mcakingdoms.client.warfare.FieldCommandClient.init();
        MinecraftForge.EVENT_BUS.register(ClientPresentationState.class);
        NetworkHandler.setPoliticalReceivers(PoliticalPresentation::notice, PoliticalPresentation::badge);
        MinecraftForge.EVENT_BUS.register(PoliticalPresentation.class);
        ClientExtensions.register();
    }
}
