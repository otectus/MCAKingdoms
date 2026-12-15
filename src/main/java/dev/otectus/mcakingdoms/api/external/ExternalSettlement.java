package dev.otectus.mcakingdoms.api.external;

import dev.otectus.mcakingdoms.api.SettlementBounds;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A settlement another mod keeps (a Millénaire village, a MineColonies colony), as MCA: Kingdoms reads it through an
 * {@link ExternalSettlementProvider}. It is a snapshot: the provider's own record stays authoritative, and MCA: Kingdoms
 * never writes it.
 *
 * @param provider     the provider that reported it, such as {@code mcakingdoms:millenaire}
 * @param providerKey  the provider's own identity for it, stable across restarts (a village UUID, {@code <dimension>/<id>})
 * @param id           a stable UUID derived from the provider and key; MCA: Kingdoms stores this one
 * @param displayName  the provider's own name, as written; never replaced by a generated name
 * @param dimension    the level it is in
 * @param center       its centre (a town hall, a colony's centre)
 * @param bounds       its horizontal extent as best the provider knows it; membership itself is the provider's answer
 * @param kingdom      the MCA: Kingdoms kingdom it is affiliated with, if any (cultural or declared, never governed)
 * @param affiliation  how {@code kingdom} was decided
 * @param kind         the provider's culture or type, such as {@code millenaire:norman}; empty when it has none
 * @param kindLabel    that culture or type as the provider names it for people ("Norman · Village agricole"), as written
 * @param leaders      names of its leaders as the provider records them (an owner, officers); possibly empty
 * @param autonomous   MCA: Kingdoms leaves its government, construction and recognition to the provider
 */
public record ExternalSettlement(ResourceLocation provider, String providerKey, java.util.UUID id, String displayName,
                                 ResourceKey<Level> dimension, BlockPos center, SettlementBounds bounds,
                                 Optional<ResourceLocation> kingdom, Affiliation affiliation, String kind, String kindLabel,
                                 List<String> leaders, boolean autonomous) {
    /** The most leader names kept per settlement. */
    public static final int MAX_LEADERS = 8;

    /** How an external settlement's kingdom affiliation was decided. */
    public enum Affiliation {
        /** No kingdom. */
        NONE,
        /** A datapack mapping of the provider's culture or type. */
        MAPPED,
        /** The biome rules MCA: Kingdoms uses for its own settlements, at the centre. */
        BIOME,
        /** Declared by the settlement's owner or an operator. */
        DECLARED,
        /** The kingdom of the owner's civic residence. */
        OWNER
    }

    public ExternalSettlement {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(providerKey, "providerKey");
        Objects.requireNonNull(id, "id");
        displayName = displayName == null ? "" : displayName.strip();
        Objects.requireNonNull(dimension, "dimension");
        center = Objects.requireNonNull(center, "center").immutable();
        Objects.requireNonNull(bounds, "bounds");
        kingdom = kingdom == null ? Optional.empty() : kingdom;
        affiliation = kingdom.isEmpty() ? Affiliation.NONE : Objects.requireNonNull(affiliation, "affiliation");
        kind = kind == null ? "" : kind;
        kindLabel = kindLabel == null ? "" : kindLabel.length() > 96 ? kindLabel.substring(0, 96) : kindLabel;
        leaders = leaders == null ? List.of() : List.copyOf(leaders.stream().filter(Objects::nonNull).limit(MAX_LEADERS).toList());
    }

    /** {@code <provider>/<providerKey>}: unique across providers, readable in logs and commands. */
    public String key() {
        return provider + "/" + providerKey;
    }

    /** Horizontal containment by {@link #bounds}; providers with a finer rule answer through {@link ExternalSettlementProvider#at}. */
    public boolean containsHorizontally(BlockPos pos) {
        return pos.getX() >= bounds.minX() && pos.getX() <= bounds.maxX() && pos.getZ() >= bounds.minZ() && pos.getZ() <= bounds.maxZ();
    }

    /** The same settlement with another affiliation. */
    public ExternalSettlement withKingdom(Optional<ResourceLocation> value, Affiliation source) {
        return new ExternalSettlement(provider, providerKey, id, displayName, dimension, center, bounds, value, source, kind, kindLabel, leaders, autonomous);
    }

    /** The stable UUID MCA: Kingdoms gives a provider's settlement: name-based, so the same key always yields the same id. */
    public static java.util.UUID stableId(ResourceLocation provider, String providerKey) {
        return java.util.UUID.nameUUIDFromBytes(("mcakingdoms:external:" + provider + "/" + providerKey).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
