package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.Tags;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Per-dimension record of player-placed gatherable blocks near recognized settlements (SPEC-01 / LR-01).
 * O(1) add, remove and lookup by chunk. When a chunk reaches {@link #MAX_ENTRIES_PER_CHUNK},
 * the entire chunk is marked protected rather than growing unboundedly.
 */
public final class PlacedBlocks extends SavedData {
    public static final String NAME = "mcakingdoms_placed_blocks";
    public static final int MAX_ENTRIES_PER_CHUNK = 4_096;
    public static final int MAX_RESPAWN_HOMES = 4_096;
    public static final SavedData.Factory<PlacedBlocks> FACTORY =
            new SavedData.Factory<>(PlacedBlocks::new, (tag, registries) -> PlacedBlocks.load(tag));

    public record HomePos(String dimension, BlockPos pos) { }

    private final Long2ObjectOpenHashMap<LongOpenHashSet> byChunk = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet saturatedChunks = new LongOpenHashSet();
    private final Map<UUID, HomePos> respawnHomes = new LinkedHashMap<>();

    public PlacedBlocks() {
    }

    public static PlacedBlocks get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(FACTORY, NAME);
    }

    public static PlacedBlocks getExisting(ServerLevel level) {
        return level.getDataStorage().get(FACTORY, NAME);
    }

    public static PlacedBlocks load(CompoundTag tag) {
        PlacedBlocks data = new PlacedBlocks();
        if (tag.contains("Saturated", Tag.TAG_LONG_ARRAY)) {
            for (long chunkKey : tag.getLongArray("Saturated")) {
                data.saturatedChunks.add(chunkKey);
            }
        }
        if (tag.contains("Chunks", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Chunks", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                long chunkKey = entry.getLong("C");
                if (data.saturatedChunks.contains(chunkKey)) continue;
                long[] positions = entry.getLongArray("P");
                if (positions.length >= MAX_ENTRIES_PER_CHUNK) {
                    data.saturatedChunks.add(chunkKey);
                    continue;
                }
                if (positions.length > 0) {
                    LongOpenHashSet set = new LongOpenHashSet(positions);
                    data.byChunk.put(chunkKey, set);
                }
            }
        }
        if (tag.contains("RespawnHomes", Tag.TAG_LIST)) {
            ListTag homes = tag.getList("RespawnHomes", Tag.TAG_COMPOUND);
            for (int i = 0; i < Math.min(MAX_RESPAWN_HOMES, homes.size()); i++) {
                CompoundTag h = homes.getCompound(i);
                if (h.hasUUID("Player") && h.contains("Dim", Tag.TAG_STRING) && h.contains("Pos", Tag.TAG_LONG)) {
                    data.respawnHomes.put(h.getUUID("Player"),
                            new HomePos(h.getString("Dim"), BlockPos.of(h.getLong("Pos"))));
                }
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (!saturatedChunks.isEmpty()) {
            tag.put("Saturated", new LongArrayTag(saturatedChunks.toLongArray()));
        }
        ListTag list = new ListTag();
        var it = byChunk.long2ObjectEntrySet().fastIterator();
        while (it.hasNext()) {
            var entry = it.next();
            LongOpenHashSet set = entry.getValue();
            if (set == null || set.isEmpty()) continue;
            CompoundTag c = new CompoundTag();
            c.putLong("C", entry.getLongKey());
            c.put("P", new LongArrayTag(set.toLongArray()));
            list.add(c);
        }
        tag.put("Chunks", list);
        if (!respawnHomes.isEmpty()) {
            ListTag homes = new ListTag();
            for (Map.Entry<UUID, HomePos> e : respawnHomes.entrySet()) {
                CompoundTag h = new CompoundTag();
                h.putUUID("Player", e.getKey());
                h.putString("Dim", e.getValue().dimension());
                h.putLong("Pos", e.getValue().pos().asLong());
                homes.add(h);
            }
            tag.put("RespawnHomes", homes);
        }
        return tag;
    }

    public Map<UUID, HomePos> respawnHomes() {
        return Collections.unmodifiableMap(respawnHomes);
    }

    public static void syncPlayerHome(net.minecraft.server.level.ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        ServerLevel overworld = player.getServer().overworld();
        if (overworld == null) return;
        BlockPos bed = player.getRespawnPosition();
        if (bed == null) {
            PlacedBlocks existing = getExisting(overworld);
            if (existing != null && existing.respawnHomes.remove(player.getUUID()) != null) {
                existing.setDirty();
            }
            return;
        }
        PlacedBlocks pb = get(overworld);
        HomePos next = new HomePos(player.getRespawnDimension().location().toString(), bed.immutable());
        if (!next.equals(pb.respawnHomes.get(player.getUUID()))) {
            if (!pb.respawnHomes.containsKey(player.getUUID()) && pb.respawnHomes.size() >= MAX_RESPAWN_HOMES) {
                pb.respawnHomes.remove(pb.respawnHomes.keySet().iterator().next());
            }
            pb.respawnHomes.put(player.getUUID(), next);
            pb.setDirty();
        }
    }

    public boolean contains(BlockPos pos) {
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        if (saturatedChunks.contains(chunkKey)) return true;
        LongOpenHashSet set = byChunk.get(chunkKey);
        return set != null && set.contains(pos.asLong());
    }

    public void record(BlockPos pos) {
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        if (saturatedChunks.contains(chunkKey)) return;
        LongOpenHashSet set = byChunk.get(chunkKey);
        if (set == null) {
            set = new LongOpenHashSet();
            byChunk.put(chunkKey, set);
        }
        if (set.add(pos.asLong())) {
            if (set.size() >= MAX_ENTRIES_PER_CHUNK) {
                byChunk.remove(chunkKey);
                saturatedChunks.add(chunkKey);
            }
            setDirty();
        }
    }

    public void remove(BlockPos pos) {
        long chunkKey = ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4);
        if (saturatedChunks.contains(chunkKey)) return;
        LongOpenHashSet set = byChunk.get(chunkKey);
        if (set != null && set.remove(pos.asLong())) {
            if (set.isEmpty()) {
                byChunk.remove(chunkKey);
            }
            setDirty();
        }
    }

    public int chunkCount(ChunkPos chunkPos) {
        long chunkKey = chunkPos.toLong();
        if (saturatedChunks.contains(chunkKey)) return MAX_ENTRIES_PER_CHUNK;
        LongOpenHashSet set = byChunk.get(chunkKey);
        return set == null ? 0 : set.size();
    }

    public boolean isChunkSaturated(ChunkPos chunkPos) {
        return saturatedChunks.contains(chunkPos.toLong());
    }

    public int totalTrackedBlocks() {
        int sum = 0;
        for (LongOpenHashSet set : byChunk.values()) {
            if (set != null) sum += set.size();
        }
        return sum;
    }

    public int saturatedChunkCount() {
        return saturatedChunks.size();
    }

    /** Whether {@code state} is one of the gatherable block families tracked when placed by a player. */
    public static boolean isTrackableBlock(BlockState state) {
        if (state == null || state.isAir()) return false;
        if (HarvestGuard.isQuarryRock(state)) return true;
        if (state.is(Tags.Blocks.ORES)) return true;
        if (state.is(BlockTags.LOGS) || state.is(BlockTags.WART_BLOCKS)
                || state.is(Blocks.NETHER_WART_BLOCK) || state.is(Blocks.WARPED_WART_BLOCK)) return true;
        return state.getBlock() instanceof CropBlock || state.is(Blocks.FARMLAND);
    }

    /** Records a player-placed gatherable block if it sits within survey range of any recognized settlement. */
    public static void onPlayerPlaced(ServerLevel level, BlockPos pos, BlockState state) {
        if (!RealmConfig.get(RealmConfig.TRACK_PLACED_BLOCKS, true)) return;
        if (!isTrackableBlock(state)) return;
        if (!nearAnySettlement(level, pos)) return;
        get(level).record(pos);
    }

    /** Removes a broken block from the placement record if present. */
    public static void onBlockBroken(ServerLevel level, BlockPos pos) {
        PlacedBlocks existing = getExisting(level);
        if (existing != null) {
            existing.remove(pos);
        }
    }

    private static boolean nearAnySettlement(ServerLevel level, BlockPos pos) {
        try {
            var service = McaKingdomsApi.get(level.getServer());
            if (service.getSettlementAt(level, pos).isPresent()) return true;
            int surveyRadius = RealmConfig.get(RealmConfig.SURVEY_RADIUS, 48);
            int offset = 0;
            while (true) {
                var page = service.getSettlementPage(java.util.Optional.empty(), offset, 64);
                if (page.isEmpty()) break;
                for (SettlementView v : page) {
                    if (!level.dimension().equals(v.dimension())) continue;
                    int range = Math.max(surveyRadius, Math.min(128, v.radius() + 16));
                    int dx = pos.getX() - v.anchor().getX();
                    int dz = pos.getZ() - v.anchor().getZ();
                    if ((long) dx * dx + (long) dz * dz <= (long) range * range) {
                        return true;
                    }
                }
                if (page.size() < 64) break;
                offset += page.size();
            }
        } catch (RuntimeException ignored) {
            // Kingdoms service not yet attached during early worldgen.
        }
        return false;
    }
}
