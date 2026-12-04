package dev.otectus.mcakingdoms.external;

import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.*;

/**
 * A provider that reads the other mod's registry at most once every {@link #REFRESH_TICKS} game ticks per level and
 * answers from that snapshot, so {@link #at} (asked for every online player several times a second) costs a short scan.
 * A read that fails keeps the previous snapshot and is logged once per failure kind.
 */
public abstract class CachedProvider implements ExternalSettlementProvider {
    /** Game ticks between two reads of the other mod's registry in one level. */
    public static final int REFRESH_TICKS = 100;
    /** The most settlements one provider reports per level. */
    public static final int LIMIT = 1_024;

    private record Snapshot(long readAt, List<ExternalSettlement> settlements) { }

    private final Map<ResourceKey<Level>, Snapshot> cache = new HashMap<>();
    private final Set<String> reported = new HashSet<>();

    /** Reads the other mod's settlements in {@code level}; called at most once per refresh period. Must load no chunk. */
    protected abstract List<ExternalSettlement> read(ServerLevel level) throws Exception;

    /** Whether {@code pos} belongs to {@code settlement}; by default its horizontal bounds. */
    protected boolean contains(ServerLevel level, ExternalSettlement settlement, BlockPos pos) {
        return settlement.containsHorizontally(pos);
    }

    @Override
    public final List<ExternalSettlement> all(ServerLevel level) {
        if (!available()) return List.of();
        long now = level.getGameTime();
        Snapshot snapshot = cache.get(level.dimension());
        if (snapshot == null || now - snapshot.readAt() >= REFRESH_TICKS || now < snapshot.readAt()) {
            List<ExternalSettlement> read;
            try {
                read = read(level).stream().limit(LIMIT).sorted(Comparator.comparing(ExternalSettlement::providerKey)).toList();
            } catch (Exception | LinkageError failure) {
                if (reported.add(failure.getClass().getName()))
                    com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] {} could not be read in {}; its previous settlements are kept: {}",
                            id(), level.dimension().location(), failure.toString());
                read = snapshot == null ? List.of() : snapshot.settlements();
            }
            snapshot = new Snapshot(now, read);
            cache.put(level.dimension(), snapshot);
        }
        return snapshot.settlements();
    }

    @Override
    public final Optional<ExternalSettlement> at(ServerLevel level, BlockPos pos) {
        for (var settlement : all(level)) {
            if (!settlement.dimension().equals(level.dimension())) continue;
            try {
                if (contains(level, settlement, pos)) return Optional.of(settlement);
            } catch (RuntimeException | LinkageError failure) {
                if (reported.add("contains:" + failure.getClass().getName()))
                    com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] {} membership check failed; its bounds are used: {}", id(), failure.toString());
                if (settlement.containsHorizontally(pos)) return Optional.of(settlement);
            }
        }
        return Optional.empty();
    }

    /** Forgets every snapshot (server stop, a datapack reload that changes affiliations, a setting change). */
    public void invalidate() {
        cache.clear();
    }
}
