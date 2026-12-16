package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.client.guide.GuideLibrary;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Client-only registrations whose lambdas name client classes. Kept out of {@link ClientBootstrap} so dedicated-server
 * classloading never resolves client screen types.
 */
final class ClientExtensions {
    private ClientExtensions() {
    }

    static void register(IEventBus modBus, ModContainer container) {
        // A resource pack or language change can replace Book topics; they are read again on next use.
        modBus.addListener((RegisterClientReloadListenersEvent event) ->
                event.registerReloadListener((ResourceManagerReloadListener) manager -> { GuideLibrary.invalidate(); HeraldryRenderer.invalidate(); }));
        // Mods › MCA: Kingdoms › Config opens the same settings screen as Kingdom Tasks › Settings.
        container.registerExtensionPoint(IConfigScreenFactory.class,
                (modContainer, parent) -> new KingdomsSettingsScreen(parent));
    }
}
