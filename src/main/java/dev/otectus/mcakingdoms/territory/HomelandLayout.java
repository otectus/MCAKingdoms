package dev.otectus.mcakingdoms.territory;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable per-dimension homeland layout cached per server, profile revision, and dimension.
 * Thread-safe for read-only lookups and bounded grid sampling from worker threads.
 */
public final class HomelandLayout {
    public static final int GRID_POINTS = 65;
    public static final int GRID_CELLS = 64;
    private static final ResourceLocation OVERWORLD_ID = ResourceLocation.fromNamespaceAndPath("minecraft", "overworld");

    public record MixedCell(short cellIndex, byte centerPaletteIndex) {}

    public record GridSample(byte[] corners, List<MixedCell> mixedCells) {}

    private final HomelandV1 geometry;
    private final ResourceLocation[] idTable;
    private final List<ResourceLocation> orderedIds;
    private final ResourceKey<Level> dimension;
    private final long layoutRevision;

    public HomelandLayout(long worldSeed, ResourceKey<Level> dimension, HomelandProfile profile) {
        this.dimension = Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(profile, "profile");
        if (profile.algorithm() != HomelandProfile.ALGORITHM_V1) {
            throw new IllegalArgumentException("Unsupported homeland algorithm: " + profile.algorithm());
        }
        this.layoutRevision = profile.layoutRevision();
        boolean overworld = OVERWORLD_ID.equals(dimension.location());
        int ox = overworld ? profile.originX() : 0;
        int oz = overworld ? profile.originZ() : 0;
        List<String> rosterStrings = profile.kingdomIds().stream().map(ResourceLocation::toString).toList();
        this.geometry = new HomelandV1(worldSeed, dimension.location().toString(), ox, oz, profile.spacing(), rosterStrings);
        List<String> orderedStrings = geometry.orderedIds();
        this.idTable = new ResourceLocation[orderedStrings.size()];
        List<ResourceLocation> ids = new ArrayList<>(orderedStrings.size());
        for (int i = 0; i < orderedStrings.size(); i++) {
            ResourceLocation id = ResourceLocation.tryParse(orderedStrings.get(i));
            if (id == null) {
                throw new IllegalStateException("Invalid ordered kingdom id: " + orderedStrings.get(i));
            }
            this.idTable[i] = id;
            ids.add(id);
        }
        this.orderedIds = List.copyOf(ids);
    }

    public ResourceKey<Level> dimension() {
        return dimension;
    }

    public long layoutRevision() {
        return layoutRevision;
    }

    public int originX() {
        return geometry.originX();
    }

    public int originZ() {
        return geometry.originZ();
    }

    public int spacing() {
        return geometry.spacing();
    }

    public List<ResourceLocation> orderedIds() {
        return orderedIds;
    }

    public ResourceLocation at(int x, int z) {
        return idTable[geometry.indexAt(x, z)];
    }

    public ResourceLocation at(BlockPos pos) {
        return at(pos.getX(), pos.getZ());
    }

    public int indexAt(int x, int z) {
        return geometry.indexAt(x, z);
    }

    /**
     * Samples a 65 x 65 grid centered at {@code (centerX, centerZ)} with step {@code step},
     * plus exact center samples for every mixed 64 x 64 cell. Pure computation, thread-safe.
     */
    public GridSample sampleGrid(int centerX, int centerZ, int step) {
        if (step <= 0) throw new IllegalArgumentException("Sample step must be positive: " + step);
        byte[] corners = new byte[GRID_POINTS * GRID_POINTS];
        int half = GRID_CELLS / 2;
        for (int gz = 0; gz < GRID_POINTS; gz++) {
            int wz = clampCoord((long) centerZ + (long) (gz - half) * step);
            int rowBase = gz * GRID_POINTS;
            for (int gx = 0; gx < GRID_POINTS; gx++) {
                int wx = clampCoord((long) centerX + (long) (gx - half) * step);
                corners[rowBase + gx] = (byte) geometry.indexAt(wx, wz);
            }
        }
        List<MixedCell> mixed = new ArrayList<>();
        int halfStep = step / 2;
        for (int cz = 0; cz < GRID_CELLS; cz++) {
            int wz = clampCoord((long) centerZ + (long) (cz - half) * step + halfStep);
            int topRow = cz * GRID_POINTS;
            int botRow = (cz + 1) * GRID_POINTS;
            for (int cx = 0; cx < GRID_CELLS; cx++) {
                byte tl = corners[topRow + cx];
                byte tr = corners[topRow + cx + 1];
                byte bl = corners[botRow + cx];
                byte br = corners[botRow + cx + 1];
                if (tl == tr && tl == bl && tl == br) continue;
                int wx = clampCoord((long) centerX + (long) (cx - half) * step + halfStep);
                byte center = (byte) geometry.indexAt(wx, wz);
                mixed.add(new MixedCell((short) (cz * GRID_CELLS + cx), center));
            }
        }
        return new GridSample(corners, List.copyOf(mixed));
    }

    private static int clampCoord(long value) {
        if (value > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        if (value < Integer.MIN_VALUE) return Integer.MIN_VALUE;
        return (int) value;
    }
}
