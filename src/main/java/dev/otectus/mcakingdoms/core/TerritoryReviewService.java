package dev.otectus.mcakingdoms.core;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.settlement.VillageFootprints;
import dev.otectus.mcakingdoms.territory.HomelandLayout;
import dev.otectus.mcakingdoms.territory.HomelandProfile;
import dev.otectus.mcakingdoms.territory.HomelandV1;
import dev.otectus.mcakingdoms.territory.PlacementPoint;
import dev.otectus.mcakingdoms.territory.TerritoryMode;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Operator review and confirmation workflows for Connected Homelands:
 * read-only paged previews (16 per page over stable settlement order), layout change previews,
 * expiring single-use bound tokens, and serialized server-thread batch reclassification (at most 1 per 20 ticks).
 */
public final class TerritoryReviewService {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final int PAGE_SIZE = 16;
    public static final int DEFAULT_BATCH_INTERVAL_TICKS = 20;
    public static final long TOKEN_TTL_MILLIS = 10L * 60L * 1000L;
    private static final int MAX_TOKENS = 128;

    public enum TokenAction {
        LAYOUT_APPLY,
        BATCH_RECLASSIFY
    }

    public enum SkipReason {
        NONE,
        UNCHANGED,
        LOCKED,
        MANUAL_OR_ADDON,
        EXTERNAL_OWNERSHIP,
        UNCERTAIN_PROVENANCE,
        PENDING_IDENTITY_OP,
        OUTBOX_FULL,
        CUSTOM_RESOLVER_ACTIVE,
        MISSING_DEFINITION,
        DIMENSION_UNAVAILABLE,
        PREFLIGHT_VETO,
        HOMELAND_UNAVAILABLE
    }

    public record LayoutPreview(
            String token,
            long currentRevision,
            long nextRevision,
            int currentSpacing,
            int nextSpacing,
            int originX,
            int originZ,
            List<ResourceLocation> currentRoster,
            List<ResourceLocation> nextRoster,
            List<ResourceLocation> addedKingdoms,
            List<ResourceLocation> removedKingdoms,
            int disagreeingTowns,
            int totalTowns
    ) {
    }

    public record ReviewRow(
            UUID settlementId,
            String displayName,
            long settlementRevision,
            ResourceLocation oldKingdom,
            Optional<ResourceLocation> proposedKingdom,
            KingdomsServiceImpl.RecordPlacementSource placementSource,
            PlacementPoint placement,
            boolean eligible,
            SkipReason skipReason,
            Optional<String> detail
    ) {
    }

    public record ReviewSummary(
            int totalTowns,
            int eligibleCount,
            int unchangedCount,
            int skippedCount
    ) {
    }

    public record ReviewPage(
            String token,
            int page,
            int totalPages,
            long layoutRevision,
            ReviewSummary summary,
            List<ReviewRow> rows
    ) {
    }

    public record PlannedItem(
            UUID settlementId,
            long settlementRevision,
            ResourceLocation expectedOldKingdom,
            ResourceLocation expectedNewKingdom
    ) {
    }

    public record BatchStartReport(
            int queuedCount,
            int preSkippedCount,
            int page,
            int intervalTicks,
            List<UUID> queuedIds
    ) {
    }

    public record BatchStatus(
            boolean running,
            int page,
            int totalPlanned,
            List<UUID> applied,
            List<UUID> skipped,
            List<UUID> refused,
            List<UUID> untouched,
            Optional<String> stopReason
    ) {
    }

    private record ReviewToken(
            String id,
            String actorKey,
            Optional<UUID> playerUuid,
            String worldKey,
            TokenAction action,
            long layoutRevision,
            TerritoryMode effectiveMode,
            long definitionsRevision,
            Set<ResourceLocation> resolverIds,
            HomelandProfile proposedProfile,
            int page,
            List<PlannedItem> plannedItems,
            int preSkippedCount,
            long expiresAtMillis
    ) {
    }

    private record SummaryCacheKey(
            long dataRevision,
            long definitionsRevision,
            long layoutRevision,
            TerritoryMode mode,
            Set<ResourceLocation> resolverIds
    ) {
    }

    private static final class ActiveBatch {
        final String actorKey;
        final Optional<UUID> playerUuid;
        final int page;
        final long layoutRevision;
        final long definitionsRevision;
        final Set<ResourceLocation> resolverIds;
        final List<PlannedItem> items;
        final int preSkippedCount;
        final List<UUID> applied = new ArrayList<>();
        final List<UUID> skipped = new ArrayList<>();
        final List<UUID> refused = new ArrayList<>();
        int index;
        long lastRunTick = Long.MIN_VALUE;
        Optional<String> stopReason = Optional.empty();

        ActiveBatch(String actorKey, Optional<UUID> playerUuid, int page, long layoutRevision,
                    long definitionsRevision, Set<ResourceLocation> resolverIds, List<PlannedItem> items,
                    int preSkippedCount) {
            this.actorKey = actorKey;
            this.playerUuid = playerUuid;
            this.page = page;
            this.layoutRevision = layoutRevision;
            this.definitionsRevision = definitionsRevision;
            this.resolverIds = Set.copyOf(resolverIds);
            this.items = List.copyOf(items);
            this.preSkippedCount = preSkippedCount;
        }

        List<UUID> untouched() {
            if (index >= items.size()) return List.of();
            return items.subList(index, items.size()).stream().map(PlannedItem::settlementId).toList();
        }
    }

    private final KingdomsServiceImpl service;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, ReviewToken> tokens = new LinkedHashMap<>();
    private SummaryCacheKey cachedSummaryKey;
    private ReviewSummary cachedSummary;
    private ActiveBatch activeBatch;
    private BatchStatus lastCompletedBatch;
    private int batchIntervalTicks = DEFAULT_BATCH_INTERVAL_TICKS;

    TerritoryReviewService(KingdomsServiceImpl service) {
        this.service = Objects.requireNonNull(service, "service");
    }

    public LayoutPreview previewLayout(CommandSourceStack source) {
        Objects.requireNonNull(source, "source");
        requireOperator(source);
        return previewLayoutInternal(actorKey(source), playerUuid(source), true);
    }

    public LayoutPreview previewLayoutReadOnly() {
        return previewLayoutInternal("readonly", Optional.empty(), false);
    }

    private LayoutPreview previewLayoutInternal(String actorKey, Optional<UUID> playerUuid, boolean issueToken) {
        if (service.effectiveTerritoryMode() != TerritoryMode.HOMELANDS) {
            throw new IllegalStateException("Layout preview requires territory.mode = HOMELANDS (currently BIOME).");
        }
        var snapshot = service.definitions().snapshot();
        Collection<ResourceLocation> defined = snapshot.kingdoms().stream().map(KingdomView::id).toList();
        if (defined.isEmpty()) {
            throw new IllegalStateException("Cannot preview a homeland layout while zero kingdoms are defined.");
        }
        int nextSpacing = HomelandProfile.validateSpacing(McaKingdomsConfig.TERRITORY_SPACING.get());
        List<ResourceLocation> nextRoster = HomelandProfile.validateRosterConfig(
                McaKingdomsConfig.TERRITORY_KINGDOMS.get(), defined);

        Optional<HomelandProfile> currentOpt = service.data().homelandProfile();
        long currentRev = currentOpt.map(HomelandProfile::layoutRevision).orElse(0L);
        long nextRev = currentRev + 1L;
        int currentSpacing = currentOpt.map(HomelandProfile::spacing).orElse(0);
        List<ResourceLocation> currentRoster = currentOpt.map(HomelandProfile::kingdomIds).orElse(List.of());
        BlockPos overworldSpawn = service.server().overworld().getSharedSpawnPos();
        int ox = currentOpt.map(HomelandProfile::originX).orElse(overworldSpawn.getX());
        int oz = currentOpt.map(HomelandProfile::originZ).orElse(overworldSpawn.getZ());

        long seed = service.server().overworld().getSeed();
        HomelandProfile proposed = HomelandProfile.createV1(nextRev, ox, oz, nextSpacing, nextRoster, seed);
        Map<ResourceKey<Level>, HomelandLayout> tempLayouts = new HashMap<>();
        int disagreeing = 0;
        Collection<SettlementRecord> records = service.data().records();
        for (SettlementRecord record : records) {
            HomelandLayout layout = tempLayouts.computeIfAbsent(record.dimension,
                    dim -> new HomelandLayout(seed, dim, proposed));
            KingdomsServiceImpl.ResolvedPlacement placement = service.resolveRecordPlacement(record);
            ResourceLocation winner = layout.at(placement.point().x(), placement.point().z());
            if (!record.kingdomId.equals(winner)) {
                disagreeing++;
            }
        }

        Set<ResourceLocation> currentSet = new LinkedHashSet<>(currentRoster);
        Set<ResourceLocation> nextSet = new LinkedHashSet<>(nextRoster);
        List<ResourceLocation> added = nextRoster.stream().filter(id -> !currentSet.contains(id)).toList();
        List<ResourceLocation> removed = currentRoster.stream().filter(id -> !nextSet.contains(id)).toList();

        String tokenId = "";
        if (issueToken) {
            tokenId = storeToken(new ReviewToken(
                    generateTokenId(),
                    actorKey,
                    playerUuid,
                    worldKey(),
                    TokenAction.LAYOUT_APPLY,
                    currentRev,
                    service.effectiveTerritoryMode(),
                    snapshot.revision(),
                    Set.copyOf(service.registeredResolverIds()),
                    proposed,
                    0,
                    List.of(),
                    0,
                    System.currentTimeMillis() + TOKEN_TTL_MILLIS
            ));
        }
        return new LayoutPreview(
                tokenId,
                currentRev,
                nextRev,
                currentSpacing,
                nextSpacing,
                ox,
                oz,
                currentRoster,
                nextRoster,
                added,
                removed,
                disagreeing,
                records.size()
        );
    }

    public HomelandProfile applyLayout(CommandSourceStack source, String tokenId) {
        Objects.requireNonNull(source, "source");
        requireOperator(source);
        ReviewToken token = consumeToken(source, tokenId, TokenAction.LAYOUT_APPLY);
        if (service.effectiveTerritoryMode() != TerritoryMode.HOMELANDS) {
            throw new IllegalStateException("Applying a homeland layout requires territory.mode = HOMELANDS.");
        }
        long currentRev = service.data().homelandProfile().map(HomelandProfile::layoutRevision).orElse(0L);
        if (currentRev != token.layoutRevision()) {
            throw new IllegalStateException("Stale layout token: profile revision changed since preview.");
        }
        var snapshot = service.definitions().snapshot();
        if (snapshot.revision() != token.definitionsRevision()) {
            throw new IllegalStateException("Stale layout token: kingdom definitions reloaded since preview.");
        }
        if (!Set.copyOf(service.registeredResolverIds()).equals(token.resolverIds())) {
            throw new IllegalStateException("Stale layout token: registered kingdom resolvers changed since preview.");
        }
        Collection<ResourceLocation> defined = snapshot.kingdoms().stream().map(KingdomView::id).toList();
        int liveSpacing = HomelandProfile.validateSpacing(McaKingdomsConfig.TERRITORY_SPACING.get());
        List<ResourceLocation> liveRoster = HomelandProfile.validateRosterConfig(
                McaKingdomsConfig.TERRITORY_KINGDOMS.get(), defined);
        if (liveSpacing != token.proposedProfile().spacing() || !liveRoster.equals(token.proposedProfile().kingdomIds())) {
            throw new IllegalStateException("Stale layout token: pending [territory] config changed since preview.");
        }
        if (activeBatch != null) {
            abortActiveBatch("Homeland layout profile was replaced.");
        }
        service.applyHomelandProfile(token.proposedProfile());
        invalidateAll();
        return token.proposedProfile();
    }

    public HomelandProfile applyLayoutFromTask(ServerPlayer player) {
        requirePlayerOperator(player);
        LayoutPreview preview = previewLayoutInternal(playerActorKey(player.getUUID()), Optional.of(player.getUUID()), true);
        return applyLayout(player.createCommandSourceStack(), preview.token());
    }

    public ReviewPage reviewPage(CommandSourceStack source, int page) {
        Objects.requireNonNull(source, "source");
        requireOperator(source);
        return reviewPageInternal(actorKey(source), playerUuid(source), page, true);
    }

    public ReviewPage reviewPageReadOnly(int page) {
        return reviewPageInternal("readonly", Optional.empty(), page, false);
    }

    private ReviewPage reviewPageInternal(String actorKey, Optional<UUID> playerUuid, int page, boolean issueToken) {
        if (page < 1) {
            throw new IllegalArgumentException("Review page must be 1 or greater: " + page);
        }
        if (service.effectiveTerritoryMode() != TerritoryMode.HOMELANDS) {
            throw new IllegalStateException("Territory review is only available in HOMELANDS mode.");
        }
        var diag = service.getHomelandDiagnostic();
        if (diag.state() != KingdomsServiceImpl.HomelandState.READY || diag.profile().isEmpty()) {
            throw new IllegalStateException(diag.detail().orElse("Homeland layout is not ready: " + diag.state()));
        }
        HomelandProfile profile = diag.profile().get();
        List<SettlementView> all = service.orderedSettlements().all(service.data());
        int totalTowns = all.size();
        int totalPages = Math.max(1, (totalTowns + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page > totalPages) {
            throw new IllegalArgumentException("Requested page " + page + " exceeds total pages (" + totalPages + ")");
        }
        long defRev = service.definitions().snapshot().revision();
        Set<ResourceLocation> resolverIds = Set.copyOf(service.registeredResolverIds());
        ReviewSummary summary = computeSummary(all, profile, defRev, resolverIds);

        int from = Math.min((page - 1) * PAGE_SIZE, totalTowns);
        int to = Math.min(from + PAGE_SIZE, totalTowns);
        List<ReviewRow> rows = new ArrayList<>(to - from);
        List<PlannedItem> planned = new ArrayList<>();
        int pageSkipped = 0;
        for (int i = from; i < to; i++) {
            SettlementView view = all.get(i);
            SettlementRecord record = service.data().get(view.id()).orElse(null);
            if (record == null) continue;
            ReviewRow row = evaluateRecord(record, profile, resolverIds);
            rows.add(row);
            if (row.eligible() && row.proposedKingdom().isPresent()) {
                planned.add(new PlannedItem(record.id, record.revision, record.kingdomId, row.proposedKingdom().get()));
            } else if (row.skipReason() != SkipReason.UNCHANGED) {
                pageSkipped++;
            }
        }

        String tokenId = "";
        if (issueToken) {
            tokenId = storeToken(new ReviewToken(
                    generateTokenId(),
                    actorKey,
                    playerUuid,
                    worldKey(),
                    TokenAction.BATCH_RECLASSIFY,
                    profile.layoutRevision(),
                    service.effectiveTerritoryMode(),
                    defRev,
                    resolverIds,
                    null,
                    page,
                    planned,
                    pageSkipped,
                    System.currentTimeMillis() + TOKEN_TTL_MILLIS
            ));
        }
        return new ReviewPage(tokenId, page, totalPages, profile.layoutRevision(), summary, List.copyOf(rows));
    }

    private ReviewSummary computeSummary(List<SettlementView> all, HomelandProfile profile,
                                         long defRev, Set<ResourceLocation> resolverIds) {
        SummaryCacheKey key = new SummaryCacheKey(
                service.data().revision(), defRev, profile.layoutRevision(), service.effectiveTerritoryMode(), resolverIds);
        if (key.equals(cachedSummaryKey) && cachedSummary != null) {
            return cachedSummary;
        }
        int eligible = 0;
        int unchanged = 0;
        int skipped = 0;
        for (SettlementView view : all) {
            SettlementRecord record = service.data().get(view.id()).orElse(null);
            if (record == null) continue;
            ReviewRow row = evaluateRecord(record, profile, resolverIds);
            if (row.eligible()) {
                eligible++;
            } else if (row.skipReason() == SkipReason.UNCHANGED) {
                unchanged++;
            } else {
                skipped++;
            }
        }
        cachedSummaryKey = key;
        cachedSummary = new ReviewSummary(all.size(), eligible, unchanged, skipped);
        return cachedSummary;
    }

    private ReviewRow evaluateRecord(SettlementRecord record, HomelandProfile profile, Set<ResourceLocation> resolverIds) {
        KingdomsServiceImpl.ResolvedPlacement resolved = service.resolveRecordPlacement(record);
        KingdomsServiceImpl.HomelandLookup lookup = service.lookupHomeland(
                record.dimension, resolved.point().x(), resolved.point().z());
        if (lookup.state() != KingdomsServiceImpl.HomelandState.READY || lookup.kingdomId().isEmpty()) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.empty(),
                    resolved.source(), resolved.point(), false, SkipReason.HOMELAND_UNAVAILABLE, lookup.detail());
        }
        ResourceLocation proposed = lookup.kingdomId().get();
        if (!lookup.defined()) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.MISSING_DEFINITION,
                    Optional.of("Definition missing for " + proposed));
        }
        if (record.kingdomId.equals(proposed)) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.UNCHANGED, Optional.empty());
        }
        if (!resolverIds.isEmpty()) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.CUSTOM_RESOLVER_ACTIVE,
                    Optional.of("Custom kingdom resolvers are registered; review individually"));
        }
        if (record.kingdomLocked) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.LOCKED, Optional.empty());
        }
        if (record.assignmentSource == AssignmentSource.MANUAL || record.assignmentSource == AssignmentSource.ADDON) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.MANUAL_OR_ADDON, Optional.empty());
        }
        if (record.detectionSource == DetectionSource.EXTERNAL
                || hasForeignExternalRefs(record)) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.EXTERNAL_OWNERSHIP, Optional.empty());
        }
        if ((record.detectionSource != DetectionSource.STRUCTURE && record.detectionSource != DetectionSource.POI)
                || !McaKingdomsApi.MOD_ID.equals(record.sourceId.getNamespace())
                || (record.homelandEvidence != null && record.homelandEvidence.inherited())) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.UNCERTAIN_PROVENANCE, Optional.empty());
        }
        if (hasPendingIdentityOp(record.id)) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.PENDING_IDENTITY_OP, Optional.empty());
        }
        if (service.data().pendingIdentity().size() >= SettlementSavedData.OUTBOX_LIMIT) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.OUTBOX_FULL, Optional.empty());
        }
        if (service.server().getLevel(record.dimension) == null) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.DIMENSION_UNAVAILABLE, Optional.empty());
        }
        Optional<String> veto = service.previewKingdomChange(record.id, proposed);
        if (veto.isPresent()) {
            return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                    resolved.source(), resolved.point(), false, SkipReason.PREFLIGHT_VETO, veto);
        }
        return new ReviewRow(record.id, record.displayName, record.revision, record.kingdomId, Optional.of(proposed),
                resolved.source(), resolved.point(), true, SkipReason.NONE, Optional.empty());
    }

    private static boolean hasForeignExternalRefs(SettlementRecord record) {
        for (String ns : record.externalRefs.keySet()) {
            if (!VillageFootprints.STRUCTURE_REF.equals(ns)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPendingIdentityOp(UUID settlementId) {
        for (IdentityOperation op : service.data().pendingIdentity()) {
            if (settlementId.equals(op.source()) || settlementId.equals(op.target())
                    || settlementId.equals(service.data().resolveId(op.source()))
                    || settlementId.equals(service.data().resolveId(op.target()))) {
                return true;
            }
        }
        return false;
    }

    public BatchStartReport applyBatch(CommandSourceStack source, String tokenId) {
        Objects.requireNonNull(source, "source");
        requireOperator(source);
        if (activeBatch != null) {
            throw new IllegalStateException("A territory reclassification batch is already running (page "
                    + activeBatch.page + ")");
        }
        ReviewToken token = consumeToken(source, tokenId, TokenAction.BATCH_RECLASSIFY);
        validateBatchEnvironment(token.layoutRevision(), token.definitionsRevision(), token.resolverIds());
        return beginBatch(token.actorKey(), token.playerUuid(), token.page(), token.layoutRevision(),
                token.definitionsRevision(), token.resolverIds(), token.plannedItems(), token.preSkippedCount());
    }

    public BatchStartReport startBatchFromTask(ServerPlayer player, int page) {
        requirePlayerOperator(player);
        if (activeBatch != null) {
            throw new IllegalStateException("A territory reclassification batch is already running (page "
                    + activeBatch.page + ")");
        }
        ReviewPage reviewed = reviewPageInternal(playerActorKey(player.getUUID()), Optional.of(player.getUUID()), page, true);
        return applyBatch(player.createCommandSourceStack(), reviewed.token());
    }

    private BatchStartReport beginBatch(String actorKey, Optional<UUID> playerUuid, int page, long layoutRevision,
                                        long definitionsRevision, Set<ResourceLocation> resolverIds,
                                        List<PlannedItem> planned, int preSkippedCount) {
        if (planned.isEmpty()) {
            BatchStatus done = new BatchStatus(false, page, 0, List.of(), List.of(), List.of(), List.of(), Optional.empty());
            lastCompletedBatch = done;
            return new BatchStartReport(0, preSkippedCount, page, batchIntervalTicks, List.of());
        }
        activeBatch = new ActiveBatch(actorKey, playerUuid, page, layoutRevision, definitionsRevision,
                resolverIds, planned, preSkippedCount);
        lastCompletedBatch = null;
        return new BatchStartReport(planned.size(), preSkippedCount, page, batchIntervalTicks,
                planned.stream().map(PlannedItem::settlementId).toList());
    }

    private void validateBatchEnvironment(long expectedLayoutRev, long expectedDefsRev, Set<ResourceLocation> expectedResolvers) {
        if (service.effectiveTerritoryMode() != TerritoryMode.HOMELANDS) {
            throw new IllegalStateException("Territory batch apply requires territory.mode = HOMELANDS.");
        }
        var diag = service.getHomelandDiagnostic();
        if (diag.state() != KingdomsServiceImpl.HomelandState.READY || diag.profile().isEmpty()) {
            throw new IllegalStateException("Homeland profile is not ready (" + diag.state() + ").");
        }
        if (diag.profile().get().layoutRevision() != expectedLayoutRev) {
            throw new IllegalStateException("Stale review: homeland layout revision changed since review.");
        }
        if (service.definitions().snapshot().revision() != expectedDefsRev) {
            throw new IllegalStateException("Stale review: kingdom definitions changed since review.");
        }
        if (!Set.copyOf(service.registeredResolverIds()).equals(expectedResolvers)) {
            throw new IllegalStateException("Stale review: registered kingdom resolvers changed since review.");
        }
    }

    public void tickBatch() {
        ActiveBatch batch = activeBatch;
        if (batch == null) return;
        MinecraftServer server = service.server();
        long tick = server.getTickCount();
        if (batch.lastRunTick != Long.MIN_VALUE && batchIntervalTicks > 0 && tick - batch.lastRunTick < batchIntervalTicks) {
            return;
        }
        if (batch.playerUuid.isPresent()) {
            ServerPlayer player = server.getPlayerList().getPlayer(batch.playerUuid.get());
            if (player == null || !player.hasPermissions(2)) {
                stopBatch(batch, "Operator left the server or lost permission.");
                return;
            }
        }
        if (service.effectiveTerritoryMode() != TerritoryMode.HOMELANDS) {
            stopBatch(batch, "Server switched away from HOMELANDS mode.");
            return;
        }
        var diag = service.getHomelandDiagnostic();
        if (diag.state() != KingdomsServiceImpl.HomelandState.READY
                || diag.profile().isEmpty()
                || diag.profile().get().layoutRevision() != batch.layoutRevision) {
            stopBatch(batch, "Homeland profile changed or became unavailable.");
            return;
        }
        if (service.definitions().snapshot().revision() != batch.definitionsRevision) {
            stopBatch(batch, "Kingdom definitions reloaded during batch.");
            return;
        }
        if (!Set.copyOf(service.registeredResolverIds()).equals(batch.resolverIds)) {
            stopBatch(batch, "Registered kingdom resolvers changed during batch.");
            return;
        }
        if (service.data().pendingIdentity().size() >= SettlementSavedData.OUTBOX_LIMIT) {
            stopBatch(batch, "Identity outbox reached capacity; batch paused/stopped.");
            return;
        }
        if (batch.index >= batch.items.size()) {
            finishBatch(batch);
            return;
        }

        batch.lastRunTick = tick;
        PlannedItem item = batch.items.get(batch.index++);
        UUID resolvedId = service.data().resolveId(item.settlementId());
        Optional<SettlementRecord> optRecord = service.data().get(resolvedId);
        if (optRecord.isEmpty() || !optRecord.get().id.equals(item.settlementId())) {
            batch.skipped.add(item.settlementId());
        } else {
            SettlementRecord record = optRecord.get();
            if (record.revision != item.settlementRevision() || !record.kingdomId.equals(item.expectedOldKingdom())) {
                batch.skipped.add(item.settlementId());
            } else {
                ReviewRow currentEval = evaluateRecord(record, diag.profile().get(), batch.resolverIds);
                if (!currentEval.eligible()
                        || currentEval.proposedKingdom().isEmpty()
                        || !currentEval.proposedKingdom().get().equals(item.expectedNewKingdom())) {
                    if (currentEval.skipReason() == SkipReason.PREFLIGHT_VETO
                            || currentEval.skipReason() == SkipReason.OUTBOX_FULL
                            || currentEval.skipReason() == SkipReason.MISSING_DEFINITION) {
                        batch.refused.add(item.settlementId());
                    } else {
                        batch.skipped.add(item.settlementId());
                    }
                } else {
                    try {
                        SettlementView updated = service.reclassify(record.id);
                        if (!updated.kingdomId().equals(item.expectedOldKingdom())) {
                            batch.applied.add(item.settlementId());
                        } else {
                            batch.skipped.add(item.settlementId());
                        }
                    } catch (IllegalStateException writeOrStateFailure) {
                        batch.refused.add(item.settlementId());
                        String msg = writeOrStateFailure.getMessage() == null ? "write failure" : writeOrStateFailure.getMessage();
                        if (msg.contains("could not be saved") || writeOrStateFailure instanceof KingdomsServiceImpl.HomelandUnavailableException) {
                            stopBatch(batch, "Stopping batch after save/state failure: " + msg);
                            return;
                        }
                    } catch (IllegalArgumentException refused) {
                        batch.refused.add(item.settlementId());
                    }
                }
            }
        }
        if (batch.index >= batch.items.size()) {
            finishBatch(batch);
        }
    }

    private void stopBatch(ActiveBatch batch, String reason) {
        batch.stopReason = Optional.of(reason);
        finishBatch(batch);
    }

    private void finishBatch(ActiveBatch batch) {
        BatchStatus status = new BatchStatus(
                false,
                batch.page,
                batch.items.size(),
                List.copyOf(batch.applied),
                List.copyOf(batch.skipped),
                List.copyOf(batch.refused),
                batch.untouched(),
                batch.stopReason
        );
        activeBatch = null;
        lastCompletedBatch = status;
        String summaryText = String.format(
                "Territory batch page %d %s: applied=%d (%s), skipped=%d (%s), refused=%d (%s), untouched=%d (%s)%s",
                status.page(),
                status.stopReason().isPresent() ? "stopped" : "completed",
                status.applied().size(), shortIds(status.applied()),
                status.skipped().size(), shortIds(status.skipped()),
                status.refused().size(), shortIds(status.refused()),
                status.untouched().size(), shortIds(status.untouched()),
                status.stopReason().map(r -> " [reason: " + r + "]").orElse("")
        );
        LOGGER.info("[MCA: Kingdoms] {}", summaryText);
        batch.playerUuid.ifPresent(uuid -> {
            ServerPlayer player = service.server().getPlayerList().getPlayer(uuid);
            if (player != null) {
                player.sendSystemMessage(Component.translatableWithFallback(
                        "command.mcakingdoms.territory.batch.finished",
                        "%s",
                        summaryText));
            }
        });
    }

    private static String shortIds(List<UUID> ids) {
        if (ids.isEmpty()) return "none";
        if (ids.size() <= 16) return ids.stream().map(UUID::toString).reduce((a, b) -> a + ", " + b).orElse("none");
        return ids.subList(0, 16).stream().map(UUID::toString).reduce((a, b) -> a + ", " + b).orElse("")
                + " (+" + (ids.size() - 16) + " more)";
    }

    public BatchStatus batchStatus() {
        if (activeBatch != null) {
            return new BatchStatus(
                    true,
                    activeBatch.page,
                    activeBatch.items.size(),
                    List.copyOf(activeBatch.applied),
                    List.copyOf(activeBatch.skipped),
                    List.copyOf(activeBatch.refused),
                    activeBatch.untouched(),
                    activeBatch.stopReason
            );
        }
        if (lastCompletedBatch != null) {
            return lastCompletedBatch;
        }
        return new BatchStatus(false, 0, 0, List.of(), List.of(), List.of(), List.of(), Optional.empty());
    }

    public void invalidateAll() {
        tokens.clear();
        cachedSummaryKey = null;
        cachedSummary = null;
    }

    public void shutdown() {
        if (activeBatch != null) {
            abortActiveBatch("Server shutting down.");
        }
        invalidateAll();
    }

    private void abortActiveBatch(String reason) {
        ActiveBatch running = activeBatch;
        if (running != null) {
            stopBatch(running, reason);
        }
    }

    public void setBatchIntervalTicksForTesting(int ticks) {
        if (ticks < 0) throw new IllegalArgumentException("ticks must be >= 0");
        this.batchIntervalTicks = ticks;
    }

    public void drainBatchForTesting() {
        int guard = 0;
        while (activeBatch != null && guard++ < 10_000) {
            if (activeBatch.lastRunTick != Long.MIN_VALUE && batchIntervalTicks > 0) {
                activeBatch.lastRunTick = service.server().getTickCount() - batchIntervalTicks;
            }
            tickBatch();
        }
    }

    private ReviewToken consumeToken(CommandSourceStack source, String tokenId, TokenAction expectedAction) {
        if (tokenId == null || tokenId.isBlank()) {
            throw new IllegalArgumentException("Missing confirmation token.");
        }
        long now = System.currentTimeMillis();
        evictExpired(now);
        ReviewToken token = tokens.get(tokenId);
        if (token == null) {
            throw new IllegalArgumentException("Invalid, expired, or already used confirmation token.");
        }
        if (token.expiresAtMillis() <= now) {
            tokens.remove(tokenId);
            throw new IllegalArgumentException("Confirmation token has expired; run preview/review again.");
        }
        if (token.action() != expectedAction) {
            throw new IllegalArgumentException("Confirmation token is for a different territory action.");
        }
        if (!token.actorKey().equals(actorKey(source))) {
            throw new IllegalArgumentException("Confirmation token belongs to another operator.");
        }
        if (!token.worldKey().equals(worldKey())) {
            throw new IllegalArgumentException("Confirmation token does not match this world.");
        }
        tokens.remove(tokenId);
        return token;
    }

    private String storeToken(ReviewToken token) {
        long now = System.currentTimeMillis();
        evictExpired(now);
        while (tokens.size() >= MAX_TOKENS) {
            String eldest = tokens.keySet().iterator().next();
            tokens.remove(eldest);
        }
        tokens.put(token.id(), token);
        return token.id();
    }

    private void evictExpired(long now) {
        tokens.values().removeIf(token -> token.expiresAtMillis() <= now);
    }

    private String generateTokenId() {
        byte[] bytes = new byte[12];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String worldKey() {
        return service.server().overworld().dimension().location()
                + ":" + HomelandV1.seedCheckHex(service.server().overworld().getSeed());
    }

    private static String actorKey(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer player) {
            return playerActorKey(player.getUUID());
        }
        return "console:" + source.getTextName();
    }

    private static String playerActorKey(UUID playerUuid) {
        return "player:" + playerUuid;
    }

    private static Optional<UUID> playerUuid(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? Optional.of(player.getUUID()) : Optional.empty();
    }

    private static void requireOperator(CommandSourceStack source) {
        if (!source.hasPermission(2)) {
            throw new IllegalStateException("Operator permission level 2 is required.");
        }
    }

    private static void requirePlayerOperator(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        if (!player.hasPermissions(2)) {
            throw new IllegalStateException("Operator permission level 2 is required.");
        }
    }
}
