package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.settlement.LoadedChunks;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.AftermathModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareIds;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/**
 * Reversible journal for temporary siege/camp fieldworks (§8, A12).
 * Respects config toggles, mob-griefing/player claim permissions, never touches unloaded terrain,
 * and preserves any block manually modified by a player during cleanup.
 */
public final class WorldEditJournal {
    private WorldEditJournal() {
    }

    public static Optional<AftermathModel.WorldEditRecord> placeTemporaryBlock(
            ServerLevel level,
            UUID siegeId,
            BlockPos pos,
            Block temporaryBlock,
            ServerPlayer actorOrNull) {
        if (!WarfareConfig.get(WarfareConfig.NativeWarfare.ALLOW_TEMPORARY_FIELDWORKS, Boolean.TRUE)) {
            return Optional.empty();
        }
        if (!LoadedChunks.ready(level, pos)) {
            return Optional.empty();
        }
        if (actorOrNull != null && !level.mayInteract(actorOrNull, pos)) {
            return Optional.empty();
        }
        if (actorOrNull == null && !level.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            return Optional.empty();
        }
        BlockState existing = level.getBlockState(pos);
        if (!existing.isAir() && !existing.canBeReplaced()) {
            return Optional.empty();
        }
        ResourceLocation priorKey = BuiltInRegistries.BLOCK.getKey(existing.getBlock());
        String priorSnbt = NbtUtils.writeBlockState(existing).toString();
        ResourceLocation placedKey = BuiltInRegistries.BLOCK.getKey(temporaryBlock);
        level.setBlock(pos, temporaryBlock.defaultBlockState(), 3);

        WarfareStateData data = WarfareStateData.get(level.getServer());
        if (!data.writable()) return Optional.empty();
        WarfareState next = data.snapshot();
        UUID editId = WarfareIds.deterministic("we:" + siegeId + ":" + level.dimension().location() + ":" + pos.asLong());
        AftermathModel.WorldEditRecord rec = new AftermathModel.WorldEditRecord(
                editId, siegeId, level.dimension().location().toString(),
                pos.getX(), pos.getY(), pos.getZ(),
                priorKey.toString(), placedKey.toString(),
                false, false, next.clock.simTick(), priorSnbt);
        next.worldEdits.put(editId, rec);
        next.revision = Math.addExact(next.revision, 1L);
        data.commit(level.getServer(), next);
        return Optional.of(rec);
    }

    /**
     * Cleans up temporary warfare blocks for a concluded/cancelled siege while preserving any
     * player-modified blocks untouched (A12). Returns count of records finalized.
     */
    public static int cleanupSiegeEdits(ServerLevel level, UUID siegeId) {
        WarfareStateData data = WarfareStateData.get(level.getServer());
        if (!data.writable()) return 0;
        String dimId = level.dimension().location().toString();
        WarfareState next = data.snapshot();
        int cleaned = 0;

        for (Map.Entry<UUID, AftermathModel.WorldEditRecord> entry : new ArrayList<>(next.worldEdits.entrySet())) {
            AftermathModel.WorldEditRecord rec = entry.getValue();
            if (rec.restored() || !siegeId.equals(rec.siegeId()) || !dimId.equals(rec.dimensionId())) {
                continue;
            }
            BlockPos pos = new BlockPos(rec.x(), rec.y(), rec.z());
            if (!LoadedChunks.ready(level, pos)) {
                continue; // Never load chunks offscreen; wait until chunk is ready
            }
            String currentId = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString();
            boolean preservedManualEdit = !currentId.equals(rec.placedBlockId());
            if (!preservedManualEdit) {
                BlockState restoreState = null;
                if (rec.priorStateSnbt() != null && !rec.priorStateSnbt().isBlank()) {
                    try {
                        restoreState = NbtUtils.readBlockState(
                                level.holderLookup(Registries.BLOCK),
                                TagParser.parseTag(rec.priorStateSnbt()));
                    } catch (Exception ignored) {
                        restoreState = null;
                    }
                }
                if (restoreState == null) {
                    ResourceLocation priorRl = ResourceLocation.tryParse(rec.priorBlockId());
                    Block restoreBlock = priorRl == null ? Blocks.AIR : BuiltInRegistries.BLOCK.get(priorRl);
                    restoreState = restoreBlock.defaultBlockState();
                }
                level.setBlock(pos, restoreState, 3);
            }
            entry.setValue(rec.markCleaned(preservedManualEdit));
            cleaned++;
        }

        if (cleaned > 0) {
            next.revision = Math.addExact(next.revision, 1L);
            data.commit(level.getServer(), next);
        }
        return cleaned;
    }
}
