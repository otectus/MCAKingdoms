package dev.otectus.mcakingdoms.api.realms;

import net.minecraft.server.MinecraftServer;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Where add-ons find the Living Realms service of a running server (attached once the server has started). */
public final class KingdomsRealmsApi {
    private static final Map<MinecraftServer, LivingRealms> SERVICES = new ConcurrentHashMap<>();

    private KingdomsRealmsApi() {
    }

    /** The service, or an {@link IllegalStateException} when Living Realms is not running on this server. */
    public static LivingRealms get(MinecraftServer server) {
        LivingRealms service = SERVICES.get(server);
        if (service == null) throw new IllegalStateException("MCA: Kingdoms Living Realms is not running on this server");
        return service;
    }

    public static void attach(MinecraftServer server, LivingRealms service) {
        SERVICES.put(server, service);
    }

    public static void detach(MinecraftServer server) {
        SERVICES.remove(server);
    }
}
