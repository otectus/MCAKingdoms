package dev.otectus.mcakingdoms.factions;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.Registration;
import dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi;
import dev.otectus.mcakingdoms.compat.reputation.ReputationBridge;
import dev.otectus.mcakingdoms.factions.command.FactionCommands;
import dev.otectus.mcakingdoms.factions.config.FactionConfig;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.bus.api.SubscribeEvent;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;
import java.util.WeakHashMap;

public final class FactionsRuntime {
    /** Store health for server diagnostics. */
    public static dev.otectus.mcakingdoms.persistence.StoreStatus storeStatus(net.minecraft.server.MinecraftServer server) { return FactionSavedData.status(server); }
    /** Capacity readings for server diagnostics. */
    public static java.util.List<dev.otectus.mcakingdoms.persistence.Capacity> capacity(net.minecraft.server.MinecraftServer server) {
        return FactionSavedData.capacity(server, FactionConfig.MISSING_MAPPING_CAPACITY.get());
    }

    private static final AtomicBoolean GLOBAL_HOOKS=new AtomicBoolean();
    private static final Map<MinecraftServer,FactionServiceImpl> SERVICES=
            java.util.Collections.synchronizedMap(new WeakHashMap<>());
    private FactionsRuntime() {}

    public static void registerGlobalHooks(net.neoforged.fml.ModContainer container) {
        if(GLOBAL_HOOKS.compareAndSet(false,true)) {
            FactionConfig.register(container);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(FactionCommands.class);
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(FactionsRuntime.class);
        }
    }

    public static Registration attach(MinecraftServer server, KingdomsService kingdoms) {
        Objects.requireNonNull(server,"server");Objects.requireNonNull(kingdoms,"kingdoms");
        FactionServiceImpl service=new FactionServiceImpl(server,kingdoms);
        SERVICES.put(server,service);
        KingdomsFactionsApi.attach(server,service);
        Registration reputation=ReputationBridge.attach(server,kingdoms,service);
        return ()->{reputation.close();SERVICES.remove(server,service);KingdomsFactionsApi.detach(server,service);};
    }

    @SubscribeEvent
    public static void serverTick(ServerTickEvent.Post event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            serverTickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.FACTIONS, kdTimed);
        }
    }

    private static void serverTickTimed(ServerTickEvent.Post event) {
        long now = event.getServer().overworld().getGameTime();
        if (Math.floorMod(now, 1200L) != 0L) return;
        FactionServiceImpl service = SERVICES.get(event.getServer());
        if (service != null) service.pruneReceipts(now, FactionConfig.RECEIPT_RETENTION_TICKS.get());
    }
}
