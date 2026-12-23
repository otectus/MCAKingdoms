package dev.otectus.mcakingdoms.citizen;

import dev.otectus.mcakingdoms.api.CivicIdentitySource;
import dev.otectus.mcakingdoms.core.CivicIdentitySnapshot;
import dev.otectus.mcakingdoms.core.SettlementSnapshot;
import dev.otectus.mcakingdoms.persistence.LegacyRename;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

public final class CivicIdentityStore {
    private static final String KEY = "mcakingdoms:civic_identity";
    /** The same record as Ultima Kingdoms wrote it, before 0.1.1; moved to {@link #KEY} when first read. */
    static final String LEGACY_KEY = LegacyRename.LEGACY_NAMESPACE + ":civic_identity";
    private static final int MAX_RECOVERY_ENTRIES = 1_024;
    static final long RECOVERY_TTL_MILLIS = 300_000L;

    private record RecoveryEntry(CompoundTag identityTag, long capturedAtMillis) { }

    private static final Map<UUID, RecoveryEntry> RECOVERY_CACHE = new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, RecoveryEntry> eldest) {
            return size() > MAX_RECOVERY_ENTRIES;
        }
    };

    /**
     * Snapshots an entity's civic identity when it leaves a level so MCA infection-timer zombification or tombstone
     * resurrection (which replace the entity with the same UUID outside {@code LivingConversionEvent}) retains identity.
     */
    public static void rememberForRecovery(Entity entity) {
        if (entity == null) return;
        CompoundTag root = dev.otectus.mcakingdoms.compat.EntityFilters.peekPersistentData(entity);
        if (root == null) return;
        rememberForRecovery(entity.getUUID(), root, System.currentTimeMillis());
    }

    public static void rememberForRecovery(UUID entityId, CompoundTag sourceData, long nowMillis) {
        if (entityId == null || sourceData == null) return;
        LegacyRename.moveCompound(sourceData, LEGACY_KEY, KEY);
        if (!sourceData.contains(KEY, Tag.TAG_COMPOUND)) return;
        CompoundTag copy = sourceData.getCompound(KEY).copy();
        synchronized (RECOVERY_CACHE) {
            RECOVERY_CACHE.put(entityId, new RecoveryEntry(copy, nowMillis));
        }
    }

    /** Restores a recently snapshotted civic identity if the joining entity has the same UUID and lacks one. */
    public static boolean tryRecover(Entity entity) {
        if (entity == null) return false;
        CompoundTag existing = dev.otectus.mcakingdoms.compat.EntityFilters.peekPersistentData(entity);
        if (existing != null && (existing.contains(KEY, Tag.TAG_COMPOUND) || existing.contains(LEGACY_KEY, Tag.TAG_COMPOUND))) {
            return false;
        }
        RecoveryEntry entry;
        synchronized (RECOVERY_CACHE) {
            entry = RECOVERY_CACHE.get(entity.getUUID());
            if (entry == null) return false;
            RECOVERY_CACHE.remove(entity.getUUID());
        }
        long now = System.currentTimeMillis();
        if (now - entry.capturedAtMillis() > RECOVERY_TTL_MILLIS) return false;
        entity.getPersistentData().put(KEY, entry.identityTag().copy());
        return true;
    }

    public static boolean tryRecover(UUID entityId, CompoundTag targetData, long nowMillis) {
        if (entityId == null || targetData == null) return false;
        LegacyRename.moveCompound(targetData, LEGACY_KEY, KEY);
        if (targetData.contains(KEY, Tag.TAG_COMPOUND)) return false;
        RecoveryEntry entry;
        synchronized (RECOVERY_CACHE) {
            entry = RECOVERY_CACHE.remove(entityId);
        }
        if (entry == null || nowMillis - entry.capturedAtMillis() > RECOVERY_TTL_MILLIS) return false;
        targetData.put(KEY, entry.identityTag().copy());
        return true;
    }

    public static void clearRecoveryCache() {
        synchronized (RECOVERY_CACHE) {
            RECOVERY_CACHE.clear();
        }
    }

    public Optional<CivicIdentitySnapshot> read(Entity entity, Function<UUID, Optional<SettlementSnapshot>> settlements) {
        CompoundTag root = dev.otectus.mcakingdoms.compat.EntityFilters.peekPersistentData(entity);
        if (root == null) return Optional.empty();
        LegacyRename.moveCompound(root, LEGACY_KEY, KEY);
        if (!root.contains(KEY, Tag.TAG_COMPOUND)) return Optional.empty();
        CompoundTag tag = root.getCompound(KEY);
        Optional<UUID> origin = tag.hasUUID("OriginSettlement")
                ? Optional.of(tag.getUUID("OriginSettlement")) : Optional.empty();
        Optional<ResourceLocation> originKingdom = optionalId(tag.getString("OriginKingdom"));
        Optional<UUID> residence = tag.hasUUID("ResidenceSettlement")
                ? Optional.of(tag.getUUID("ResidenceSettlement")) : Optional.empty();
        Optional<ResourceLocation> residenceKingdom = residence
                .flatMap(settlements)
                .map(SettlementSnapshot::kingdomId);
        CivicIdentitySource source;
        try {
            source = CivicIdentitySource.valueOf(tag.getString("Source"));
        } catch (IllegalArgumentException ignored) {
            source = CivicIdentitySource.MIGRATION;
        }
        return Optional.of(new CivicIdentitySnapshot(origin, originKingdom, residence, residenceKingdom,
                source, tag.getLong("LastResidenceChange")));
    }

    public CivicIdentitySnapshot write(Entity entity, CivicIdentitySnapshot identity) {
        CompoundTag tag = new CompoundTag();
        identity.originSettlement().ifPresent(value -> tag.putUUID("OriginSettlement", value));
        identity.originKingdom().ifPresent(value -> tag.putString("OriginKingdom", value.toString()));
        identity.residenceSettlement().ifPresent(value -> tag.putUUID("ResidenceSettlement", value));
        tag.putString("Source", identity.source().name());
        tag.putLong("LastResidenceChange", identity.lastResidenceChange());
        entity.getPersistentData().put(KEY, tag);
        return identity;
    }

    public void copy(Entity source, Entity target) {
        carryOver(source.getPersistentData(), target.getPersistentData());
    }

    /**
     * Copies only this mod's identity compound from one entity's persistent data to another's, moving a pre-rename key
     * first. Nothing else in either compound is touched: other mods' keys stay theirs. Returns whether an identity was
     * copied. Used for living-entity conversion and for the player clone that respawning or leaving the End creates,
     * where Forge itself carries over only {@code PlayerPersisted}.
     */
    public static boolean carryOver(CompoundTag sourceData, CompoundTag targetData) {
        LegacyRename.moveCompound(sourceData, LEGACY_KEY, KEY);
        if (!sourceData.contains(KEY, Tag.TAG_COMPOUND)) return false;
        targetData.remove(LEGACY_KEY);
        targetData.put(KEY, sourceData.getCompound(KEY).copy());
        return true;
    }

    private static Optional<ResourceLocation> optionalId(String value) {
        if (value.isBlank()) return Optional.empty();
        return Optional.ofNullable(ResourceLocation.tryParse(value));
    }
}
