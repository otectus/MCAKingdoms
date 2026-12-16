package dev.otectus.mcakingdoms.territory;

import dev.otectus.mcakingdoms.api.VillageFootprint;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.Objects;
import java.util.Optional;

/**
 * Stable assignment X/Z coordinate saved per settlement, independent of mutable display anchors or expanding bounds.
 */
public record PlacementPoint(Kind kind, int x, int z) {
    public enum Kind {
        STRUCTURE_START,
        ANCHOR
    }

    public PlacementPoint {
        Objects.requireNonNull(kind, "kind");
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("Kind", kind.name());
        tag.putInt("X", x);
        tag.putInt("Z", z);
        return tag;
    }

    public static PlacementPoint load(CompoundTag tag) {
        if (!tag.contains("Kind", Tag.TAG_STRING)
                || !tag.contains("X", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("Z", Tag.TAG_ANY_NUMERIC)) {
            throw new IllegalArgumentException("Malformed Placement tag");
        }
        Kind kind;
        try {
            kind = Kind.valueOf(tag.getString("Kind"));
        } catch (IllegalArgumentException invalid) {
            throw new IllegalArgumentException("Unknown Placement kind: " + tag.getString("Kind"), invalid);
        }
        return new PlacementPoint(kind, tag.getInt("X"), tag.getInt("Z"));
    }

    /** Computes the center block coordinate of {@code startChunk}, checking overflow before narrowing to {@code int}. */
    public static Optional<PlacementPoint> fromStartChunk(ChunkPos startChunk) {
        if (startChunk == null) return Optional.empty();
        long cx = 16L * startChunk.x + 8L;
        long cz = 16L * startChunk.z + 8L;
        if (cx < Integer.MIN_VALUE || cx > Integer.MAX_VALUE || cz < Integer.MIN_VALUE || cz > Integer.MAX_VALUE) {
            return Optional.empty();
        }
        return Optional.of(new PlacementPoint(Kind.STRUCTURE_START, (int) cx, (int) cz));
    }

    /**
     * Strictly decodes a built-in {@link VillageFootprint#key()} with a round-trip verification of dimension,
     * structure ID, and signed chunk coordinates. Rejects arbitrary strings or cross-dimension keys.
     */
    public static Optional<PlacementPoint> fromStructureKey(ResourceKey<Level> expectedDimension, String rawKey) {
        if (expectedDimension == null || rawKey == null || rawKey.isEmpty()) {
            return Optional.empty();
        }
        String[] parts = rawKey.split(":", -1);
        if (parts.length != 6) {
            return Optional.empty();
        }
        ResourceLocation dim = ResourceLocation.tryParse(parts[0] + ":" + parts[1]);
        ResourceLocation structure = ResourceLocation.tryParse(parts[2] + ":" + parts[3]);
        if (dim == null || structure == null || !dim.equals(expectedDimension.location())) {
            return Optional.empty();
        }
        int chunkX;
        int chunkZ;
        try {
            chunkX = Integer.parseInt(parts[4]);
            chunkZ = Integer.parseInt(parts[5]);
        } catch (NumberFormatException invalid) {
            return Optional.empty();
        }
        ChunkPos start = new ChunkPos(chunkX, chunkZ);
        if (!VillageFootprint.key(expectedDimension, structure, start).equals(rawKey)) {
            return Optional.empty();
        }
        return fromStartChunk(start);
    }
}
