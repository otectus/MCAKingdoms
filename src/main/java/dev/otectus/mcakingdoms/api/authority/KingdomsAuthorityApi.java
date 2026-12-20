package dev.otectus.mcakingdoms.api.authority;

import net.minecraft.server.MinecraftServer;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Stable public entrypoint for server-scoped settlement authority and Kingdoms block-access queries.
 * Included in {@code mcakingdoms-api.jar} and available in both Full and Standalone builds.
 */
public final class KingdomsAuthorityApi {
    private static final Map<MinecraftServer, KingdomsAuthorityService> SERVICES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private KingdomsAuthorityApi() {
    }

    /** Returns the attached service for {@code server}, or empty when Kingdoms has not started. */
    public static Optional<KingdomsAuthorityService> find(@Nullable MinecraftServer server) {
        if (server == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(SERVICES.get(server));
    }

    /** Returns the attached service for {@code server}, throwing if Kingdoms is not ready. */
    public static KingdomsAuthorityService get(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        KingdomsAuthorityService service = SERVICES.get(server);
        if (service == null) {
            throw new IllegalStateException("MCA: Kingdoms authority service is not ready for this server");
        }
        return service;
    }

    public static void attach(MinecraftServer server, KingdomsAuthorityService service) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(service, "service");
        SERVICES.put(server, service);
    }

    public static void detach(@Nullable MinecraftServer server) {
        if (server != null) {
            SERVICES.remove(server);
        }
    }
}
