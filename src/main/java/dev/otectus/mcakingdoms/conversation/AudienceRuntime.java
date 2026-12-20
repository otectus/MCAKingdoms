package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.api.conversation.KingdomAudienceApi;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Per-server lifecycle binding for {@link AudienceEngine} and {@link KingdomAudienceApi} (0.6.0 §9.1, §9.4).
 *
 * <p>Attaches cleanly on server start, detaches on server stop (safe across integrated-server restarts), and
 * invalidates transient audiences on disconnect, death, dimension change, or datapack reload.
 */
public final class AudienceRuntime {
    private static final Map<MinecraftServer, AudienceEngine> ENGINES = new WeakHashMap<>();

    private AudienceRuntime() { }

    public static synchronized AudienceEngine start(MinecraftServer server) {
        AudienceEngine engine = new AudienceEngine(server);
        ENGINES.put(server, engine);
        KingdomAudienceApi.attach(server, engine);
        return engine;
    }

    public static synchronized void stop(MinecraftServer server) {
        AudienceEngine engine = ENGINES.remove(server);
        if (engine != null) engine.store().invalidateAll();
        KingdomAudienceApi.detach(server);
    }

    public static synchronized Optional<AudienceEngine> get(MinecraftServer server) {
        return Optional.ofNullable(ENGINES.get(server));
    }

    public static synchronized void onReload(MinecraftServer server) {
        AudienceEngine engine = ENGINES.get(server);
        if (engine != null) engine.store().invalidateAll();
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null) {
            get(player.getServer()).ifPresent(e -> e.store().invalidateForViewer(player.getUUID()));
        }
    }

    @SubscribeEvent
    public static void onPlayerDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null) {
            get(player.getServer()).ifPresent(e -> e.store().invalidateForViewer(player.getUUID()));
        }
    }

    @SubscribeEvent
    public static void onPlayerDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && player.getServer() != null) {
            get(player.getServer()).ifPresent(e -> e.store().invalidateForViewer(player.getUUID()));
        }
    }

    @SubscribeEvent
    public static void onDatapackSync(OnDatapackSyncEvent event) {
        if (event.getPlayer() != null && event.getPlayer().getServer() != null) {
            onReload(event.getPlayer().getServer());
        }
    }
}
