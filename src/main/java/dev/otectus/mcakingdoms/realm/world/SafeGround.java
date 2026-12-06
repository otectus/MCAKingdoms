package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.settlement.LoadedChunks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.Optional;

/**
 * Safe loaded-chunk ground finder across Overworld, Nether (below bedrock ceiling), End void, cave villages, and modded
 * dimensions. Never loads chunks and rejects fluids, fire, powder snow, leaves, and void edges.
 */
public final class SafeGround {
    private SafeGround() {
    }

    public static Optional<BlockPos> find(ServerLevel level, BlockPos target) {
        return find(level, target, 4);
    }

    public static Optional<BlockPos> find(ServerLevel level, BlockPos target, int searchRadius) {
        if (level == null || target == null) return Optional.empty();
        int maxRadius = Math.max(0, Math.min(8, searchRadius));
        for (int r = 0; r <= maxRadius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    BlockPos col = target.offset(dx, 0, dz);
                    if (!LoadedChunks.ready(level, col)) continue;
                    Optional<BlockPos> spot = findInColumn(level, col);
                    if (spot.isPresent()) return spot;
                }
            }
        }
        return Optional.empty();
    }

    public static Optional<BlockPos> findInColumn(ServerLevel level, BlockPos hint) {
        if (!LoadedChunks.ready(level, hint)) return Optional.empty();
        int minY = level.getMinBuildHeight() + 1;
        int maxY = Math.min(level.getMaxBuildHeight() - 2,
                level.dimensionType().hasCeiling() ? Math.min(level.getMaxBuildHeight() - 2, level.dimensionType().logicalHeight() - 3)
                        : level.getMaxBuildHeight() - 2);
        int hintY = Math.max(minY, Math.min(maxY, hint.getY()));

        // Cave / Nether / underground anchor: search locally around hintY first so underground settlers stay underground.
        if (level.dimensionType().hasCeiling() || !level.canSeeSky(hint)) {
            int maxSpan = level.dimensionType().hasCeiling() ? 32 : 16;
            for (int dy = 0; dy <= maxSpan; dy++) {
                if (hintY + dy <= maxY) {
                    BlockPos up = new BlockPos(hint.getX(), hintY + dy, hint.getZ());
                    if (isSafeStand(level, up)) return Optional.of(up);
                }
                if (dy > 0 && hintY - dy >= minY) {
                    BlockPos down = new BlockPos(hint.getX(), hintY - dy, hint.getZ());
                    if (isSafeStand(level, down)) return Optional.of(down);
                }
            }
            if (level.dimensionType().hasCeiling()) return Optional.empty();
        }

        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, hint.getX(), hint.getZ());
        if (surfaceY <= level.getMinBuildHeight() + 1) return Optional.empty();
        for (int dy = 0; dy <= 6; dy++) {
            int y = surfaceY - dy;
            if (y < minY || y > maxY) continue;
            BlockPos pos = new BlockPos(hint.getX(), y, hint.getZ());
            if (isSafeStand(level, pos)) return Optional.of(pos);
        }
        return Optional.empty();
    }

    public static boolean isSafeStand(ServerLevel level, BlockPos feet) {
        int y = feet.getY();
        if (y <= level.getMinBuildHeight() || y >= level.getMaxBuildHeight() - 1) return false;
        if (level.dimensionType().hasCeiling() && y >= level.dimensionType().logicalHeight() - 2) return false;
        if (!LoadedChunks.ready(level, feet)) return false;
        BlockState floor = level.getBlockState(feet.below());
        BlockState atFeet = level.getBlockState(feet);
        BlockState head = level.getBlockState(feet.above());
        if (!floor.isSolid() || !floor.getFluidState().isEmpty() || floor.is(BlockTags.LEAVES)) return false;
        if (floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CAMPFIRE) || floor.is(Blocks.SOUL_CAMPFIRE) || floor.is(Blocks.CACTUS)) return false;
        if (atFeet.blocksMotion() || !atFeet.getFluidState().isEmpty() || isHazard(atFeet)) return false;
        return !head.blocksMotion() && head.getFluidState().isEmpty() && !isHazard(head);
    }

    private static boolean isHazard(BlockState state) {
        return state.is(Blocks.POWDER_SNOW) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.CACTUS) || state.is(Blocks.SWEET_BERRY_BUSH);
    }
}
