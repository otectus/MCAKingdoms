package dev.otectus.mcakingdoms.external;

import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementProvider;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Lifecycle of the external settlement layer: the built-in providers are registered at common setup (each only when
 * its mod is installed; their classes are never loaded otherwise), and every {@link CachedProvider#REFRESH_TICKS} ticks
 * the snapshots are compared with the previous pass so listeners (waystone names, the Ledger) learn of new, renamed and
 * re-affiliated settlements without subscribing to each mod's own events.
 */
public final class ExternalRuntime {
    private static final List<ExternalSettlementListener> LISTENERS = new CopyOnWriteArrayList<>();
    private record Seen(String name, Optional<ResourceLocation> kingdom) { }
    private static final Map<UUID, Seen> SEEN = new HashMap<>();
    private static final List<String> BUILT_IN = new ArrayList<>();

    private ExternalRuntime() {
    }

    /** Registers the built-in providers whose mods are installed. Called once, at common setup. */
    public static synchronized void setup() {
        if (!BUILT_IN.isEmpty()) return;
        BUILT_IN.add("setup");
        register("millenaire", "dev.otectus.mcakingdoms.compat.millenaire.MillenaireProvider");
        register("minecolonies", "dev.otectus.mcakingdoms.compat.minecolonies.MinecoloniesProvider");
        register("valarian_conquest", "dev.otectus.mcakingdoms.compat.valarian.ValarianProvider");
        dev.otectus.mcakingdoms.compat.warringnations.WarringNationsBridge.setup();
    }

    private static void register(String mod, String type) {
        if (!net.minecraftforge.fml.ModList.get().isLoaded(mod)) return;
        try {
            var provider = (ExternalSettlementProvider) Class.forName(type).getMethod("create").invoke(null);
            ExternalSettlementsApi.register(provider);
            BUILT_IN.add(provider.id().toString());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] The {} settlement provider could not be set up: {}", mod, failure.toString());
        }
    }

    public static void listen(ExternalSettlementListener listener) {
        LISTENERS.add(Objects.requireNonNull(listener));
    }

    /** Forgets every snapshot, so the next read sees current affiliations and names (a reload, a setting change). */
    public static void invalidate() {
        for (var provider : ExternalSettlementsApi.registered()) if (provider instanceof CachedProvider cached) cached.invalidate();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            tickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.EXTERNAL, kdTimed);
        }
    }

    private static void tickTimed(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % CachedProvider.REFRESH_TICKS != 13) return;
        MinecraftServer server = event.getServer();
        var providers = ExternalSettlementsApi.providers();
        if (providers.isEmpty()) return;
        for (ServerLevel level : server.getAllLevels()) {
            for (var provider : providers) {
                List<ExternalSettlement> current;
                try {
                    current = provider.all(level);
                } catch (RuntimeException | LinkageError failure) {
                    continue;
                }
                for (var settlement : current) compare(server, settlement);
            }
        }
    }

    private static void compare(MinecraftServer server, ExternalSettlement settlement) {
        Seen before = SEEN.put(settlement.id(), new Seen(settlement.displayName(), settlement.kingdom()));
        for (var listener : LISTENERS) {
            try {
                if (before == null) listener.appeared(server, settlement);
                else {
                    if (!before.name().equals(settlement.displayName())) listener.renamed(server, settlement, before.name());
                    if (!before.kingdom().equals(settlement.kingdom())) listener.affiliationChanged(server, settlement, before.kingdom());
                }
            } catch (RuntimeException failure) {
                com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] An external settlement change was not handled: {}", failure.toString());
            }
        }
        if (SEEN.size() > 65_536) SEEN.clear();
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        SEEN.clear();
        invalidate();
        dev.otectus.mcakingdoms.compat.warringnations.WarringNationsBridge.clear(event.getServer());
    }

    /** The provider ids registered at setup, for Server health. */
    public static List<String> builtIn() {
        return BUILT_IN.stream().filter(s -> !s.equals("setup")).toList();
    }
}
