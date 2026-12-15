package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.presentation.PresentationConfig;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

@Mod(value = McaKingdomsApi.MOD_ID, dist = Dist.CLIENT)
public final class McaKingdomsClient {
    public McaKingdomsClient(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, PresentationConfig.SPEC,
                "mcakingdoms-client.toml");
        ClientBootstrap.init(modBus, container);
    }
}
