package dev.otectus.mcakingdoms.settlement;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Whether a chunk can be read <em>now</em> without waiting (0.4.1). {@code Level.hasChunk} and {@code Level.isLoaded} are
 * true as soon as a chunk is scheduled to become a full chunk; reading a block, a height or the chunk itself then parks
 * the server thread until loading or generation finishes, which took seconds while players explored new terrain. These
 * checks use {@code ServerChunkCache.getChunkNow}, which only answers with a chunk that is already there. Work that finds a
 * chunk scheduled but not ready waits for a later pass ({@link #scheduled}).
 */
public final class LoadedChunks {
    private LoadedChunks() {
    }

    /** The chunk is a full chunk in memory: reading it does not wait. */
    public static boolean ready(ServerLevel level, int chunkX, int chunkZ) {
        return level.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
    }

    public static boolean ready(ServerLevel level, BlockPos pos) {
        return !level.isOutsideBuildHeight(pos) && ready(level, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /** The chunk is loading or loaded: it will be ready soon, so work on it should be kept rather than dropped. */
    public static boolean scheduled(ServerLevel level, int chunkX, int chunkZ) {
        return level.hasChunk(chunkX, chunkZ);
    }
}
