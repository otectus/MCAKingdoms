package dev.otectus.mcakingdoms.realm.world;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Optional;

/** Delegates to the neutral {@link dev.otectus.mcakingdoms.core.SafeGround}. */
public final class SafeGround {
    private SafeGround() {
    }

    public static Optional<BlockPos> find(ServerLevel level, BlockPos target) {
        return dev.otectus.mcakingdoms.core.SafeGround.find(level, target);
    }

    public static Optional<BlockPos> find(ServerLevel level, BlockPos target, int searchRadius) {
        return dev.otectus.mcakingdoms.core.SafeGround.find(level, target, searchRadius);
    }

    public static Optional<BlockPos> findInColumn(ServerLevel level, BlockPos hint) {
        return dev.otectus.mcakingdoms.core.SafeGround.findInColumn(level, hint);
    }

    public static boolean isSafeStand(ServerLevel level, BlockPos feet) {
        return dev.otectus.mcakingdoms.core.SafeGround.isSafeStand(level, feet);
    }
}
