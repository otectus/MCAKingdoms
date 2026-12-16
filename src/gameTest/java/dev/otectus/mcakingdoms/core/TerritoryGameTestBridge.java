package dev.otectus.mcakingdoms.core;

import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.territory.HomelandEvidence;
import dev.otectus.mcakingdoms.territory.HomelandProfile;
import dev.otectus.mcakingdoms.territory.PlacementPoint;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;

/** GameTest package bridge into {@code dev.otectus.mcakingdoms.core} package-private persistence and service helpers. */
public final class TerritoryGameTestBridge {
    private TerritoryGameTestBridge() {
    }

    public static SettlementSavedData liveData(KingdomsServiceImpl service) {
        return service.data();
    }

    public static void applyProfile(KingdomsServiceImpl service, HomelandProfile profile) {
        service.applyHomelandProfile(profile);
    }

    public static Optional<PlacementPoint> placementOf(KingdomsServiceImpl service, UUID settlementId) {
        return service.data().get(settlementId).map(r -> r.placement);
    }

    public static Optional<HomelandEvidence> evidenceOf(KingdomsServiceImpl service, UUID settlementId) {
        return service.data().get(settlementId).map(r -> r.homelandEvidence);
    }

    public static CompoundTag saveRoot(SettlementSavedData data) {
        return data.save(new CompoundTag());
    }

    public static SettlementSavedData loadRoot(CompoundTag tag) {
        try {
            Method m = SettlementSavedData.class.getDeclaredMethod("load", CompoundTag.class);
            m.setAccessible(true);
            return (SettlementSavedData) m.invoke(null, tag);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public static boolean isRefused(SettlementSavedData data) {
        return data.refused();
    }

    public static int outboxSize(KingdomsServiceImpl service) {
        return service.pendingIdentityOperations().size();
    }

    public static CompoundTag makeLegacyRecordTag(
            ResourceKey<Level> dimension,
            BlockPos anchor,
            ResourceLocation kingdom,
            String name,
            String slug,
            AssignmentSource assignmentSource,
            DetectionSource detectionSource,
            boolean kingdomLocked
    ) {
        return makeLegacyRecord(dimension, anchor, kingdom, name, slug, assignmentSource, detectionSource, kingdomLocked).save();
    }

    public static UUID addLegacyRecord(
            KingdomsServiceImpl service,
            ResourceKey<Level> dimension,
            BlockPos anchor,
            ResourceLocation kingdom,
            String name,
            String slug,
            AssignmentSource assignmentSource,
            DetectionSource detectionSource,
            boolean kingdomLocked
    ) {
        SettlementRecord rec = makeLegacyRecord(dimension, anchor, kingdom, name, slug, assignmentSource, detectionSource, kingdomLocked);
        service.data().add(rec);
        return rec.id;
    }

    private static SettlementRecord makeLegacyRecord(
            ResourceKey<Level> dimension,
            BlockPos anchor,
            ResourceLocation kingdom,
            String name,
            String slug,
            AssignmentSource assignmentSource,
            DetectionSource detectionSource,
            boolean kingdomLocked
    ) {
        SettlementRecord r = new SettlementRecord();
        r.id = UUID.randomUUID();
        r.dimension = dimension;
        r.anchor = anchor.immutable();
        r.radius = 64;
        r.bounds = SettlementBounds.around(r.anchor, 64);
        r.kingdomId = kingdom;
        r.displayName = name;
        r.slug = ResourceLocation.fromNamespaceAndPath("mcakingdoms", slug);
        r.biomeAtCreation = ResourceLocation.fromNamespaceAndPath("minecraft", "plains");
        r.assignmentSource = assignmentSource;
        r.detectionSource = detectionSource;
        r.nameLocked = true;
        r.kingdomLocked = kingdomLocked;
        r.createdGameTime = 10L;
        r.lastObservedGameTime = 20L;
        r.sourceId = ResourceLocation.fromNamespaceAndPath("mcakingdoms", detectionSource == DetectionSource.MANUAL ? "manual" : "village_structure");
        r.sourceKey = "legacy:" + slug;
        r.revision = 1L;
        return r;
    }

    public static boolean isRedirectedTo(SettlementSavedData data, UUID oldId, UUID survivorId) {
        return data.resolveId(oldId).equals(survivorId);
    }

    public static dev.otectus.mcakingdoms.api.SettlementView mergeCarryingLocks(
            KingdomsServiceImpl service, UUID sourceId, UUID targetId) {
        return service.merge(sourceId, targetId, true);
    }

    public static int settlementCount(KingdomsServiceImpl service) {
        return service.data().records().size();
    }
}
