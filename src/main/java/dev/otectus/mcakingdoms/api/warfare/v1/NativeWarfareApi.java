package dev.otectus.mcakingdoms.api.warfare.v1;

import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * Public stable Native Warfare API v1 exposed inside {@code mcakingdoms-<version>-api.jar}.
 * All methods require the server thread and return bounded, immutable read-only snapshots.
 */
public final class NativeWarfareApi {
    public record PolitySummary(
            UUID id,
            String displayName,
            String kingdomId,
            int settlementCount,
            boolean npcRuled) {
    }

    public record WarSummary(
            UUID warId,
            String goalName,
            UUID attackerPolityId,
            UUID defenderPolityId,
            String phaseName,
            int netAttackerScore) {
    }

    public record CompanyStatus(
            UUID companyId,
            UUID polityId,
            String name,
            String orderName,
            String formationName,
            int memberCount,
            long nutritionUnits) {
    }

    public interface Provider {
        long revision();

        long simTick();

        List<PolitySummary> polities();

        Optional<PolitySummary> polityForSettlement(UUID settlementId);

        List<WarSummary> activeWars();

        List<CompanyStatus> companiesForPolity(UUID polityId);
    }

    private static final Map<MinecraftServer, Provider> PROVIDERS = new WeakHashMap<>();

    private NativeWarfareApi() {
    }

    public static Optional<Provider> get(MinecraftServer server) {
        if (server == null || !server.isSameThread()) {
            throw new IllegalStateException("NativeWarfareApi requires server thread");
        }
        return Optional.ofNullable(PROVIDERS.get(server));
    }

    public static void attach(MinecraftServer server, Provider provider) {
        if (server == null || !server.isSameThread()) {
            throw new IllegalStateException("NativeWarfareApi attach requires server thread");
        }
        PROVIDERS.putIfAbsent(server, Objects.requireNonNull(provider, "provider"));
    }

    public static void detach(MinecraftServer server) {
        if (server != null) {
            PROVIDERS.remove(server);
        }
    }
}
