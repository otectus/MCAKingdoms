package dev.otectus.mcakingdoms.territory;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Typed provenance recorded when a settlement's kingdom was chosen by regional homeland lookup or carried on merge.
 */
public record HomelandEvidence(
        int algorithm,
        long layoutRevision,
        ResourceLocation dimension,
        int x,
        int z,
        ResourceLocation kingdomId,
        boolean inherited
) {
    public HomelandEvidence {
        if (algorithm != HomelandProfile.ALGORITHM_V1) {
            throw new IllegalArgumentException("Unsupported homeland evidence algorithm: " + algorithm);
        }
        if (layoutRevision < 1) {
            throw new IllegalArgumentException("Homeland evidence layoutRevision must be positive: " + layoutRevision);
        }
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(kingdomId, "kingdomId");
    }

    public HomelandEvidence asInherited() {
        return inherited ? this : new HomelandEvidence(algorithm, layoutRevision, dimension, x, z, kingdomId, true);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Algorithm", algorithm);
        tag.putLong("LayoutRevision", layoutRevision);
        tag.putString("Dimension", dimension.toString());
        tag.putInt("X", x);
        tag.putInt("Z", z);
        tag.putString("KingdomId", kingdomId.toString());
        if (inherited) {
            tag.putBoolean("Inherited", true);
        }
        return tag;
    }

    public static HomelandEvidence load(CompoundTag tag) {
        if (!tag.contains("Algorithm", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("LayoutRevision", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("Dimension", Tag.TAG_STRING)
                || !tag.contains("X", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("Z", Tag.TAG_ANY_NUMERIC)
                || !tag.contains("KingdomId", Tag.TAG_STRING)) {
            throw new IllegalArgumentException("Malformed HomelandEvidence tag");
        }
        ResourceLocation dim = ResourceLocation.tryParse(tag.getString("Dimension"));
        ResourceLocation kingdom = ResourceLocation.tryParse(tag.getString("KingdomId"));
        if (dim == null || kingdom == null) {
            throw new IllegalArgumentException("Invalid resource location in HomelandEvidence");
        }
        return new HomelandEvidence(
                tag.getInt("Algorithm"),
                tag.getLong("LayoutRevision"),
                dim,
                tag.getInt("X"),
                tag.getInt("Z"),
                kingdom,
                tag.getBoolean("Inherited")
        );
    }
}
