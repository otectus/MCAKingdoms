package dev.otectus.mcakingdoms.api.external;

import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.*;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.Objects;

/**
 * Standalone-safe read-only public API for querying optional external geopolitical context (such as Warring Nations
 * on NeoForge 1.21.1). Contains no companion-mod types; companion bridges attach internally at mod setup and detach
 * cleanly on server stop.
 */
public final class ExternalPoliticalApi {
    public interface Backend {
        ProviderInfo status(MinecraftServer server);
        List<NationSummary> nations(MinecraftServer server);
        List<ActiveWarSummary> activeWars(MinecraftServer server);
        TerritoryOverlap overlapForSettlement(MinecraftServer server, SettlementView settlement);
    }

    private static final Backend ABSENT = new Backend() {
        @Override
        public ProviderInfo status(MinecraftServer server) {
            return new ProviderInfo("warringnations", ProviderAvailability.ABSENT, "", "No external political bridge attached.");
        }

        @Override
        public List<NationSummary> nations(MinecraftServer server) {
            return List.of();
        }

        @Override
        public List<ActiveWarSummary> activeWars(MinecraftServer server) {
            return List.of();
        }

        @Override
        public TerritoryOverlap overlapForSettlement(MinecraftServer server, SettlementView settlement) {
            return TerritoryOverlap.unavailable("warringnations", ProviderAvailability.ABSENT, "No external political bridge attached.");
        }
    };

    private static volatile Backend backend = ABSENT;

    private ExternalPoliticalApi() {
    }

    /** Internal bootstrap hook for MCA: Kingdoms' own optional political bridge. */
    public static void setBackend(Backend implementation) {
        backend = implementation == null ? ABSENT : implementation;
    }

    public static ProviderInfo status(MinecraftServer server) {
        return backend.status(server);
    }

    public static List<NationSummary> nations(MinecraftServer server) {
        return backend.nations(server);
    }

    public static List<ActiveWarSummary> activeWars(MinecraftServer server) {
        return backend.activeWars(server);
    }

    public static TerritoryOverlap overlapForSettlement(MinecraftServer server, SettlementView settlement) {
        Objects.requireNonNull(settlement, "settlement");
        return backend.overlapForSettlement(server, settlement);
    }
}
