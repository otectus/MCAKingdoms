package dev.otectus.mcakingdoms.territory;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Immutable saved homeland profile persisted under {@code mcakingdoms_settlements.dat}.
 * Holds the frozen geography contract for a world without storing or exposing the raw world seed.
 */
public record HomelandProfile(
        int algorithm,
        long layoutRevision,
        int originX,
        int originZ,
        int spacing,
        List<ResourceLocation> kingdomIds,
        String seedCheck
) {
    public static final int ALGORITHM_V1 = 1;
    public static final int MIN_SPACING = 512;
    public static final int MAX_SPACING = 32_768;
    public static final int MAX_ROSTER_SIZE = 256;
    private static final Pattern SEED_CHECK_HEX = Pattern.compile("[0-9a-f]{64}");

    public HomelandProfile {
        if (algorithm != ALGORITHM_V1) {
            throw new IllegalArgumentException("Unsupported homeland algorithm version: " + algorithm);
        }
        if (layoutRevision < 1) {
            throw new IllegalArgumentException("Homeland layout revision must be positive: " + layoutRevision);
        }
        if (spacing < MIN_SPACING || spacing > MAX_SPACING) {
            throw new IllegalArgumentException("Homeland spacing must be between " + MIN_SPACING + " and " + MAX_SPACING + ": " + spacing);
        }
        Objects.requireNonNull(kingdomIds, "kingdomIds");
        if (kingdomIds.isEmpty() || kingdomIds.size() > MAX_ROSTER_SIZE) {
            throw new IllegalArgumentException("Homeland kingdom roster must contain 1 to " + MAX_ROSTER_SIZE + " entries");
        }
        Set<ResourceLocation> unique = new LinkedHashSet<>();
        String previous = null;
        for (ResourceLocation id : kingdomIds) {
            Objects.requireNonNull(id, "kingdomId");
            if (!unique.add(id)) {
                throw new IllegalArgumentException("Duplicate homeland kingdom id: " + id);
            }
            String text = id.toString();
            if (previous != null && previous.compareTo(text) > 0) {
                throw new IllegalArgumentException("Homeland kingdomIds must be sorted lexicographically");
            }
            previous = text;
        }
        kingdomIds = List.copyOf(kingdomIds);
        Objects.requireNonNull(seedCheck, "seedCheck");
        if (!SEED_CHECK_HEX.matcher(seedCheck).matches()) {
            throw new IllegalArgumentException("Malformed homeland seedCheck");
        }
    }

    public static HomelandProfile createV1(long layoutRevision, int originX, int originZ, int spacing,
                                           Collection<ResourceLocation> roster, long worldSeed) {
        List<ResourceLocation> sorted = roster.stream()
                .distinct()
                .sorted(Comparator.comparing(ResourceLocation::toString))
                .toList();
        return new HomelandProfile(ALGORITHM_V1, layoutRevision, originX, originZ, spacing,
                sorted, HomelandV1.seedCheckHex(worldSeed));
    }

    public boolean matchesSeed(long worldSeed) {
        return seedCheck.equals(HomelandV1.seedCheckHex(worldSeed));
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Algorithm", algorithm);
        tag.putLong("LayoutRevision", layoutRevision);
        tag.putInt("OriginX", originX);
        tag.putInt("OriginZ", originZ);
        tag.putInt("Spacing", spacing);
        ListTag list = new ListTag();
        kingdomIds.forEach(id -> list.add(StringTag.valueOf(id.toString())));
        tag.put("KingdomIds", list);
        tag.putString("SeedCheck", seedCheck);
        return tag;
    }

    public static HomelandProfile load(CompoundTag tag) {
        if (!tag.contains("Algorithm", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("LayoutRevision", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("OriginX", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("OriginZ", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("Spacing", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("SeedCheck", Tag.TAG_STRING)) {
            throw new IllegalArgumentException("Homelands profile is missing required fields");
        }
        if (!(tag.get("KingdomIds") instanceof ListTag list) || list.isEmpty() || list.getElementType() != Tag.TAG_STRING) {
            throw new IllegalArgumentException("Homelands KingdomIds must be a non-empty list of strings");
        }
        if (list.size() > MAX_ROSTER_SIZE) {
            throw new IllegalArgumentException("Homelands KingdomIds exceeds maximum roster size of " + MAX_ROSTER_SIZE);
        }
        List<ResourceLocation> ids = new ArrayList<>(list.size());
        for (int i = 0; i < list.size(); i++) {
            String raw = list.getString(i);
            ResourceLocation id = raw.contains(":") ? ResourceLocation.tryParse(raw) : null;
            if (id == null || !id.toString().equals(raw)) {
                throw new IllegalArgumentException("Malformed homeland kingdom id: " + raw);
            }
            ids.add(id);
        }
        return new HomelandProfile(
                tag.getInt("Algorithm"),
                tag.getLong("LayoutRevision"),
                tag.getInt("OriginX"),
                tag.getInt("OriginZ"),
                tag.getInt("Spacing"),
                ids,
                tag.getString("SeedCheck")
        );
    }

    /**
     * Validates a configured territory roster against currently defined kingdoms.
     * Empty configuration includes every defined kingdom; non-empty requires unique, fully qualified, known IDs.
     */
    public static List<ResourceLocation> validateRosterConfig(List<? extends String> configured,
                                                              Collection<ResourceLocation> definedKingdoms) {
        Objects.requireNonNull(configured, "configured");
        Objects.requireNonNull(definedKingdoms, "definedKingdoms");
        Set<ResourceLocation> defined = new LinkedHashSet<>(definedKingdoms);
        if (defined.isEmpty()) {
            throw new IllegalArgumentException("Zero kingdoms are defined; cannot build a homeland layout");
        }
        if (configured.isEmpty()) {
            if (defined.size() > MAX_ROSTER_SIZE) {
                throw new IllegalArgumentException("Defined kingdom count " + defined.size() + " exceeds maximum roster size " + MAX_ROSTER_SIZE);
            }
            return defined.stream().sorted(Comparator.comparing(ResourceLocation::toString)).toList();
        }
        if (configured.size() > MAX_ROSTER_SIZE) {
            throw new IllegalArgumentException("Configured territory.kingdoms exceeds maximum roster size of " + MAX_ROSTER_SIZE);
        }
        Set<ResourceLocation> selected = new LinkedHashSet<>();
        for (String entry : configured) {
            if (entry == null || entry.isBlank() || !entry.contains(":")) {
                throw new IllegalArgumentException("Malformed kingdom id in territory.kingdoms (expected namespace:path): " + entry);
            }
            String trimmed = entry.strip();
            ResourceLocation parsed = ResourceLocation.tryParse(trimmed);
            if (parsed == null || !parsed.toString().equals(trimmed)) {
                throw new IllegalArgumentException("Invalid kingdom id in territory.kingdoms: " + entry);
            }
            if (!defined.contains(parsed)) {
                throw new IllegalArgumentException("Unknown kingdom in territory.kingdoms: " + parsed);
            }
            if (!selected.add(parsed)) {
                throw new IllegalArgumentException("Duplicate kingdom in territory.kingdoms: " + parsed);
            }
        }
        return selected.stream().sorted(Comparator.comparing(ResourceLocation::toString)).toList();
    }

    public static int validateSpacing(int spacing) {
        if (spacing < MIN_SPACING || spacing > MAX_SPACING) {
            throw new IllegalArgumentException("territory.spacingBlocks must be between " + MIN_SPACING + " and " + MAX_SPACING + ": " + spacing);
        }
        return spacing;
    }
}
