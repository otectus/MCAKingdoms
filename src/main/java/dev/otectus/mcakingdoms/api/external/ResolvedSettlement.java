package dev.otectus.mcakingdoms.api.external;

import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementView;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The settlement governing a place, whichever mod keeps it: an MCA: Kingdoms settlement ({@link #nativeView}) or another
 * mod's ({@link #external}). Exactly one of the two is present.
 *
 * @param id          the MCA: Kingdoms settlement id, or the external settlement's stable id
 * @param key         {@code mcakingdoms:native/<id>} or {@link ExternalSettlement#key()}
 * @param source      {@link #NATIVE} or the external provider's id
 * @param displayName the settlement's name as written
 * @param kingdom     its kingdom (always present for a native settlement; an affiliation for an external one)
 * @param center      the native anchor, or the external centre
 */
public record ResolvedSettlement(UUID id, String key, ResourceLocation source, String displayName, Optional<ResourceLocation> kingdom,
                                 ResourceKey<Level> dimension, BlockPos center, SettlementBounds bounds,
                                 Optional<SettlementView> nativeView, Optional<ExternalSettlement> external) {
    /** The source of MCA: Kingdoms' own settlements. */
    public static final ResourceLocation NATIVE = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "native");

    public ResolvedSettlement {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(source, "source");
        nativeView = nativeView == null ? Optional.empty() : nativeView;
        external = external == null ? Optional.empty() : external;
        if (nativeView.isPresent() == external.isPresent()) throw new IllegalArgumentException("A resolved settlement is either native or external");
    }

    public static ResolvedSettlement of(SettlementView view) {
        return new ResolvedSettlement(view.id(), NATIVE + "/" + view.id(), NATIVE, view.displayName(), Optional.of(view.kingdomId()),
                view.dimension(), view.anchor(), view.bounds(), Optional.of(view), Optional.empty());
    }

    public static ResolvedSettlement of(ExternalSettlement settlement) {
        return new ResolvedSettlement(settlement.id(), settlement.key(), settlement.provider(), settlement.displayName(), settlement.kingdom(),
                settlement.dimension(), settlement.center(), settlement.bounds(), Optional.empty(), Optional.of(settlement));
    }

    public boolean isNative() {
        return nativeView.isPresent();
    }
}
