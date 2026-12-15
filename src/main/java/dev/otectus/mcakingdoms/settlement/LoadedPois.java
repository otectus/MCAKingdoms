package dev.otectus.mcakingdoms.settlement;

import dev.otectus.mcakingdoms.perf.KingdomsTiming;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Points of interest in <em>loaded</em> chunks only (0.4.1). {@code PoiManager.getInSquare} visits every chunk column in
 * its square, and for a column whose records are not in memory it reads them from the region file and data-fixes them on
 * the calling (server) thread, then keeps them in memory for the rest of the session; filtering by loaded chunks after
 * the call cannot undo that. This visits the same columns in the same order (z outer, x inner, sections upwards) but
 * skips every chunk that is not a full chunk in memory ({@link LoadedChunks#ready}), so it returns the records of loaded
 * chunks that getInSquare followed by a loaded-chunk filter returned, without any disk read and without waiting for a
 * chunk that is still loading (such a chunk is scanned again once it has loaded).
 */
public final class LoadedPois {
    private LoadedPois() {
    }

    /** Records whose type matches, in loaded chunks, within {@code radius} blocks of {@code center} on X and Z (a square). */
    public static List<PoiRecord> inSquare(ServerLevel level, Predicate<Holder<PoiType>> type, BlockPos center, int radius) {
        PoiManager manager = level.getPoiManager();
        int reach = Math.floorDiv(radius, 16) + 1;
        int cx = center.getX() >> 4, cz = center.getZ() >> 4;
        List<PoiRecord> out = new ArrayList<>();
        long visited = 0, skipped = 0;
        for (int z = cz - reach; z <= cz + reach; z++) {
            for (int x = cx - reach; x <= cx + reach; x++) {
                if (!LoadedChunks.ready(level, x, z)) {
                    skipped++;
                    continue;
                }
                visited++;
                manager.getInChunk(type, new ChunkPos(x, z), PoiManager.Occupancy.ANY).forEach(record -> {
                    BlockPos pos = record.getPos();
                    if (Math.abs(pos.getX() - center.getX()) <= radius && Math.abs(pos.getZ() - center.getZ()) <= radius) out.add(record);
                });
            }
        }
        KingdomsTiming.count(KingdomsTiming.Counter.POI_COLUMNS, visited);
        KingdomsTiming.count(KingdomsTiming.Counter.POI_COLUMNS_UNLOADED, skipped);
        return out;
    }
}
