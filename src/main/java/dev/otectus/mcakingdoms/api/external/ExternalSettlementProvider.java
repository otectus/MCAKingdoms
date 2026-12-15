package dev.otectus.mcakingdoms.api.external;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Reports the settlements another mod keeps, so MCA: Kingdoms' features that ask "which settlement is here?" (waystone
 * names, the Village Ledger, arrival banners, map markers) work for them too. Register one with
 * {@link ExternalSettlementsApi#register}. Every method is called on the server thread, must load no chunk, and must be
 * cheap: {@link #at} is asked for each online player several times a second, so providers keep a bounded snapshot.
 *
 * <p>A provider is read-only: MCA: Kingdoms never asks it to change anything, and treats its answer as a snapshot.
 */
public interface ExternalSettlementProvider {
    /** A stable id, such as {@code mcakingdoms:millenaire}; also the {@link ExternalSettlement#provider()} of its settlements. */
    ResourceLocation id();

    /** Asked first when settlements of several providers overlap: higher first. */
    default int priority() {
        return 0;
    }

    /** Whether the provider can answer now (its mod is installed, bound and turned on). An unavailable provider is skipped. */
    boolean available();

    /** The settlement of this provider containing {@code pos}, by the provider's own membership rule. */
    Optional<ExternalSettlement> at(ServerLevel level, BlockPos pos);

    /** Every settlement of this provider in {@code level} the provider currently knows, bounded and in a stable order. */
    List<ExternalSettlement> all(ServerLevel level);

    /** The player's standing with that settlement on the provider's own scale, when the provider has one. */
    default OptionalInt reputation(ServerPlayer player, ExternalSettlement settlement) {
        return OptionalInt.empty();
    }

    /**
     * A short label for that standing in the provider's own words: a translation key the client resolves (the provider's
     * mod is installed on clients too), or literal text, which is shown as written.
     */
    default Optional<String> reputationLabel(ServerPlayer player, ExternalSettlement settlement) {
        return Optional.empty();
    }
}
