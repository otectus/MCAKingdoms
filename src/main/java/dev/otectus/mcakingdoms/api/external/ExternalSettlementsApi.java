package dev.otectus.mcakingdoms.api.external;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.Registration;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The one place that answers "which settlement is here?" across MCA: Kingdoms and the providers registered with it. MCA:
 * Kingdoms' own settlement wins wherever it has one; otherwise the available providers are asked in priority order (then
 * by id). Waystone names, the Village Ledger, arrival banners and map markers all go through here, so a provider added
 * once works for every one of them. Server thread only.
 */
public final class ExternalSettlementsApi {
    private static final List<ExternalSettlementProvider> PROVIDERS = new CopyOnWriteArrayList<>();
    private static final Comparator<ExternalSettlementProvider> ORDER = Comparator
            .comparingInt(ExternalSettlementProvider::priority).reversed()
            .thenComparing(provider -> provider.id().toString());

    private ExternalSettlementsApi() {
    }

    /**
     * Adds a provider for the life of the game (or until the returned registration is closed).
     *
     * @throws IllegalArgumentException if a provider with the same id is already registered
     */
    public static Registration register(ExternalSettlementProvider provider) {
        Objects.requireNonNull(provider, "provider");
        synchronized (PROVIDERS) {
            if (PROVIDERS.stream().anyMatch(p -> p.id().equals(provider.id())))
                throw new IllegalArgumentException("An external settlement provider " + provider.id() + " is already registered");
            PROVIDERS.add(provider);
        }
        return () -> PROVIDERS.remove(provider);
    }

    /** Every registered provider, available or not, in the order they are asked. */
    public static List<ExternalSettlementProvider> registered() {
        var out = new ArrayList<>(PROVIDERS);
        out.sort(ORDER);
        return List.copyOf(out);
    }

    /** The providers that can answer now, in the order they are asked. */
    public static List<ExternalSettlementProvider> providers() {
        return registered().stream().filter(ExternalSettlementProvider::available).toList();
    }

    /** The external settlement containing {@code pos}, ignoring MCA: Kingdoms' own settlements. */
    public static Optional<ExternalSettlement> at(ServerLevel level, BlockPos pos) {
        for (var provider : providers()) {
            var found = provider.at(level, pos);
            if (found.isPresent()) return found;
        }
        return Optional.empty();
    }

    /** Every external settlement known in {@code level}, provider by provider. */
    public static List<ExternalSettlement> all(ServerLevel level) {
        var out = new ArrayList<ExternalSettlement>();
        for (var provider : providers()) out.addAll(provider.all(level));
        return List.copyOf(out);
    }

    /** The external settlement with this stable id, searched in every loaded level. */
    public static Optional<ExternalSettlement> get(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels())
            for (var provider : providers())
                for (var settlement : provider.all(level))
                    if (settlement.id().equals(id)) return Optional.of(settlement);
        return Optional.empty();
    }

    /** The provider that reported {@code settlement}, if it is still registered and available. */
    public static Optional<ExternalSettlementProvider> provider(ExternalSettlement settlement) {
        return providers().stream().filter(p -> p.id().equals(settlement.provider())).findFirst();
    }

    /**
     * The settlement governing {@code pos}: MCA: Kingdoms' own (by its overlap rule) first, then the external one. Empty
     * outside every settlement, or before MCA: Kingdoms is ready on this server.
     */
    public static Optional<ResolvedSettlement> resolve(ServerLevel level, BlockPos pos) {
        try {
            var own = McaKingdomsApi.get(level.getServer()).getSettlementAt(level, pos);
            if (own.isPresent()) return own.map(ResolvedSettlement::of);
        } catch (IllegalStateException notReady) {
            return Optional.empty();
        }
        return at(level, pos).map(ResolvedSettlement::of);
    }
}
