package dev.otectus.mcakingdoms.presentation;

import dev.otectus.mcakingdoms.command.CommandArguments;
import dev.otectus.mcakingdoms.command.KingdomsCommands;
import dev.otectus.mcakingdoms.item.ModItems;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;

public final class Presentation {
    private Presentation() {
    }

    public static void init(IEventBus modBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, dev.otectus.mcakingdoms.civic.CivicConfig.SPEC,
                "mcakingdoms-civic-common.toml");
        CommandArguments.register(modBus);
        dev.otectus.mcakingdoms.heraldry.HeraldicBlocks.register(modBus);
        ModItems.register(modBus);
        NetworkHandler.init(modBus);
        dev.otectus.mcakingdoms.civic.CivicNetwork.init();
        NeoForge.EVENT_BUS.register(dev.otectus.mcakingdoms.civic.CivicCommands.class);
        NeoForge.EVENT_BUS.register(KingdomsCommands.class);
        NeoForge.EVENT_BUS.register(dev.otectus.mcakingdoms.command.KingdomsHelpCommands.class);
        NeoForge.EVENT_BUS.register(dev.otectus.mcakingdoms.command.MaintenanceCommands.class);
        NeoForge.EVENT_BUS.register(dev.otectus.mcakingdoms.command.ResidenceCommands.class);
        NeoForge.EVENT_BUS.register(ServerPresentationEvents.class);
    }
}
