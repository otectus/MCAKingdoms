package dev.otectus.mcakingdoms.external;

import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.api.external.ResolvedSettlement;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Comparator;
import java.util.Optional;

/** Server-side helpers over {@link ExternalSettlementsApi} used by MCA: Kingdoms' own features. */
public final class Settlements {
    private Settlements() {
    }

    /** The settlement governing {@code pos}, native first. */
    public static Optional<ResolvedSettlement> resolve(ServerLevel level, BlockPos pos) {
        return ExternalSettlementsApi.resolve(level, pos);
    }

    /**
     * The settlement governing {@code pos}, or, when there is none, the settlement whose border is nearest within
     * {@code buffer} blocks (Chebyshev distance, measured to its bounds). The ring is sampled at the eight points
     * {@code buffer} blocks away, which is exact for rectangular bounds. Loads nothing.
     */
    public static Optional<ResolvedSettlement> resolveNear(ServerLevel level, BlockPos pos, int buffer) {
        var here = resolve(level, pos);
        if (here.isPresent() || buffer <= 0) return here;
        Optional<ResolvedSettlement> best = Optional.empty();
        long bestDistance = Long.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                var found = resolve(level, pos.offset(dx * buffer, 0, dz * buffer));
                if (found.isEmpty()) continue;
                long distance = distance(found.get().bounds(), pos);
                if (distance <= buffer && (distance < bestDistance || distance == bestDistance
                        && best.map(b -> found.get().key().compareTo(b.key()) < 0).orElse(true))) {
                    best = found;
                    bestDistance = distance;
                }
            }
        return best;
    }

    /** Chebyshev distance from {@code pos} to the nearest block of {@code bounds}, horizontally; 0 inside. */
    public static long distance(SettlementBounds bounds, BlockPos pos) {
        long dx = Math.max(0, Math.max((long) bounds.minX() - pos.getX(), (long) pos.getX() - bounds.maxX()));
        long dz = Math.max(0, Math.max((long) bounds.minZ() - pos.getZ(), (long) pos.getZ() - bounds.maxZ()));
        return Math.max(dx, dz);
    }

    /**
     * Records that {@code player} discovered {@code settlement}: MCA: Kingdoms' own knowledge for a native settlement, the
     * external store otherwise. True when it is new to them. Silent: the arrival banner and the Ledger show it as usual.
     */
    public static boolean discover(ServerPlayer player, ResolvedSettlement settlement) {
        var server = player.getServer();
        if (server == null) return false;
        try {
            boolean fresh = settlement.isNative() ? SettlementKnowledge.get(server).discover(player.getUUID(), settlement.id())
                    : ExternalSettlementData.get(server).discover(player.getUUID(), settlement.id());
            if (fresh) dev.otectus.mcakingdoms.advancement.QuestTriggers.discovered(player, settlement.kingdom(), settlement.source());
            return fresh;
        } catch (IllegalStateException notReady) {
            return false;
        }
    }

    /** Whether {@code pos} lies in another mod's settlement that MCA: Kingdoms must leave to that mod. */
    public static boolean autonomousAt(ServerLevel level, BlockPos pos) {
        return ExternalSettlementsApi.at(level, pos).map(ExternalSettlement::autonomous).orElse(false);
    }

    private static final java.util.concurrent.atomic.AtomicLong VETOED = new java.util.concurrent.atomic.AtomicLong();

    /** {@link #autonomousAt}, counted for Server health; never throws (a provider failure lets recognition go ahead). */
    public static boolean vetoed(ServerLevel level, BlockPos pos) {
        try {
            if (!autonomousAt(level, pos)) return false;
            VETOED.incrementAndGet();
            return true;
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
    }

    /** Automatic recognitions skipped inside other mods' settlements since the game started. */
    public static long vetoedCount() {
        return VETOED.get();
    }

    /** The external settlement whose centre is nearest {@code pos} in its level, for operator commands. */
    public static Optional<ExternalSettlement> nearestExternal(ServerLevel level, BlockPos pos) {
        return ExternalSettlementsApi.all(level).stream()
                .min(Comparator.comparingDouble((ExternalSettlement s) -> s.center().distSqr(pos)).thenComparing(ExternalSettlement::key));
    }
}
