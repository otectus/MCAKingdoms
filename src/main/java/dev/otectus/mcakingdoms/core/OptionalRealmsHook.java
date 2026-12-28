package dev.otectus.mcakingdoms.core;

import dev.otectus.mcakingdoms.interaction.TaskMeta;
import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.event.AddReloadListenerEvent;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;

/**
 * Neutral boundary between core/warfare and the optional Living Realms civic implementation ({@code src/realms}).
 * When the civic module is physically absent from the jar, {@link #ABSENT} provides zero-dependency fallbacks
 * without referencing any {@code realm.*} type.
 */
public interface OptionalRealmsHook {
    OptionalRealmsHook ABSENT = new OptionalRealmsHook() {
        @Override public boolean isModulePresent() { return false; }
        @Override public boolean isCivicEnabled() { return false; }
    };

    OptionalRealmsHook INSTANCE = Loader.load();

    static OptionalRealmsHook get() {
        return INSTANCE;
    }

    /** Module readiness from Core's perspective without linking any {@code realm.*} type. */
    enum ModuleStatus { ABSENT, DISABLED, UNAVAILABLE, READY }

    /** Unpaid or treasury balance keyed cleanly by one currency; unlike currencies are never added together. */
    record CurrencyBalance(String currencyId, String unitName, long amount) { }

    /** Read-only server snapshot of a settlement's civic realm authority and scoped obligations for one viewer. */
    record RealmsAuthoritySnapshot(
            ModuleStatus status,
            UUID realmId,
            String realmName,
            String realmOrigin,
            int realmSettlementCount,
            UUID rulerId,
            String rulerName,
            boolean rulerIsPlayer,
            boolean viewerIsRuler,
            boolean viewerIsRegent,
            boolean viewerIsOfficial,
            Set<String> realmRoles,
            Set<String> localRoles,
            Set<String> localPowers,
            boolean hasActiveTreasury,
            UUID treasuryHostSettlement,
            int localOpenJobs,
            List<CurrencyBalance> unpaidByCurrency,
            boolean hasAnyUnpaidTax,
            boolean fiscalHoldActive,
            String localCurrencyId,
            long localUnpaidTax) {
        public static RealmsAuthoritySnapshot absent() {
            return new RealmsAuthoritySnapshot(ModuleStatus.ABSENT, null, "", "", 0, null, "", false,
                    false, false, false, Set.of(), Set.of(), Set.of(), false, null, 0,
                    List.of(), false, false, "", 0L);
        }
        public static RealmsAuthoritySnapshot disabled() {
            return new RealmsAuthoritySnapshot(ModuleStatus.DISABLED, null, "", "", 0, null, "", false,
                    false, false, false, Set.of(), Set.of(), Set.of(), false, null, 0,
                    List.of(), false, false, "", 0L);
        }
        public static RealmsAuthoritySnapshot unavailable() {
            return new RealmsAuthoritySnapshot(ModuleStatus.UNAVAILABLE, null, "", "", 0, null, "", false,
                    false, false, false, Set.of(), Set.of(), Set.of(), false, null, 0,
                    List.of(), false, false, "", 0L);
        }
    }

    default RealmsAuthoritySnapshot realmsAuthoritySnapshot(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        return RealmsAuthoritySnapshot.absent();
    }

    /** Compact snapshot of a player's Living Realms role, taxes, and open jobs for Hub suggestions. */
    record PlayerRealmContext(boolean present, boolean ruler, boolean official, int openJobs, long unpaidTax) { }

    default PlayerRealmContext playerRealmContext(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        return new PlayerRealmContext(false, false, false, 0, 0L);
    }

    /** Routes a new warfare petition to the settlement's Living Realm petition desk when active (NW-11 / SPEC-16). */
    default Optional<UUID> routeWarfarePetitionToRealm(MinecraftServer server, ServerPlayer petitioner, UUID settlementId, String kind) {
        return Optional.empty();
    }

    /** Urgent or active tax bill summary owned by the player for Hub/Journal prioritization. */
    record BillSummary(
            UUID assessmentId,
            UUID taxpayerId,
            UUID realmId,
            String realmName,
            String settlementName,
            String basisKey,
            long amountDue,
            String currencyId,
            String currencyUnit,
            long dueAtDay,
            boolean blockedByHold,
            boolean formerResidence) { }

    /** Active accepted or completed-unclaimed job owned by the player for Hub/Journal prioritization. */
    record ActiveJobSummary(
            UUID jobId,
            String titleKey,
            String titleFallback,
            String remainingText,
            String destinationName,
            long reward,
            String currencyUnit,
            long expiresAtDay,
            boolean readyToClaim) { }

    /** Read-only local Realms narrative, obligations, and job counts for {@code HubOverview}. */
    record LocalStory(
            boolean present,
            String localNewsKey,
            List<String> localNewsArgs,
            long localNewsDay,
            BillSummary urgentBill,
            int otherBillCount,
            ActiveJobSummary activeJob,
            int availableLocalJobs,
            int availableRemoteJobs,
            boolean hasOpenPetition) {
        public static LocalStory absent() {
            return new LocalStory(false, "", List.of(), 0L, null, 0, null, 0, 0, false);
        }
    }

    default LocalStory localStory(MinecraftServer server, ServerPlayer player, UUID localSettlementId) {
        return LocalStory.absent();
    }

    record StewardDecisionSummary(String reasonKey, List<String> args, long tick) { }
    record StewardPetitionSummary(UUID id, String kindWords, String playerName, long decideAtDay) { }
    record StewardJobSummary(UUID id, String titleKey, String titleFallback, String remainingText,
                             String destinationName, long reward, String currencyUnit, long expiresDay) { }

    /** Read-only Realms briefing data for {@code StewardService}; never triggers simulation planners or allocates reserves. */
    record StewardBriefingData(
            boolean present,
            UUID realmId,
            String realmName,
            String currencyUnit,
            long treasuryBalance,
            List<StewardDecisionSummary> recentDecisions,
            List<StewardPetitionSummary> openPetitions,
            List<StewardJobSummary> fundedOpenJobs,
            UUID npcStewardId,
            String npcStewardName,
            int activeUprisings,
            boolean playerStewardHeld) {
        public static StewardBriefingData absent() {
            return new StewardBriefingData(false, null, "", "", 0L, List.of(), List.of(), List.of(), null, "", 0, false);
        }
    }

    default StewardBriefingData stewardBriefingData(MinecraftServer server, UUID settlementId) {
        return StewardBriefingData.absent();
    }

    /** Snapshot of a recognized civic realm/settlement that native warfare can reuse via an adapter. */
    record CivicSettlementView(UUID realmId, String realmName, UUID rulerId, String rulerName, boolean npcRuled,
                                       int residents, int adults, long nutritionAvailable, long treasuryValue,
                                       String treasuryCurrencyId, List<UUID> eligibleResidentIds, boolean activeUprising) { }

    boolean isModulePresent();

    boolean isCivicEnabled();

    default void initMod(IEventBus modBus, ModContainer container) { }

    default void commonSetup() { }

    default void addReloadListeners(AddReloadListenerEvent event) { }

    default void commitPendingDefinitions() { }

    default void clearDefinitions() { }

    default void registerIdentityConsumers(BiConsumer<String, BiFunction<MinecraftServer, IdentityOperation, IdentityConsumers.Outcome>> registry) { }

    default Optional<StoreStatus> storeStatus(MinecraftServer server) { return Optional.empty(); }

    default List<Capacity> capacities(MinecraftServer server) { return List.of(); }

    default void initInteractionTasks() { }

    default Optional<TaskMeta.Availability> checkFeature(TaskMeta.Feature feature, MinecraftServer server) {
        return Optional.empty();
    }

    default void appendResidenceEffects(MinecraftServer server, UUID settlementId, List<Object> lines) { }

    default void onResidenceRegistered(MinecraftServer server, ServerPlayer player) { }

    default void onResidenceChanged(MinecraftServer server, ServerPlayer player, UUID settlementId, long changeRevision) {
        onResidenceRegistered(server, player);
    }

    default boolean admitLegacyRecruitsSiege(MinecraftServer server, UUID campaignId, UUID settlementId, String attackerTeam, String defenderTeam) {
        return true;
    }

    default void onStorePlaced(CustodyCompatBlocks.Kind kind, ServerPlayer player, ServerLevel level, BlockPos pos) { }

    default InteractionResult onStoreUse(CustodyCompatBlocks.Kind kind, ServerPlayer player, ServerLevel level, BlockPos pos) {
        return null;
    }

    default void onStoreRemoved(MinecraftServer server, ServerLevel level, BlockPos pos) { }

    default InteractionResult onCellUse(ServerPlayer player, ServerLevel level, BlockPos pos) {
        return null;
    }

    default void onCellRemoved(MinecraftServer server, ServerLevel level, BlockPos pos) { }

    default Optional<CivicSettlementView> civicSettlement(MinecraftServer server, UUID settlementId) {
        return Optional.empty();
    }

    default List<net.minecraft.network.chat.Component> companionHealth(MinecraftServer server) {
        return List.of();
    }

    default void syncCivicOutcomes(MinecraftServer server, UUID settlementId, String eventKey, boolean uprisingEscalated) { }

    default boolean isPlayerLocallySanctioned(MinecraftServer server, ServerPlayer player, UUID settlementId) {
        return false;
    }

    /** Pending court offer or open human-ruler petition surfaced in the existing Hub Journal and conversations (0.6.0). */
    record PendingRealmsDecision(String kind, UUID id, UUID realmId, String realmName, String roleOrKind,
                                 String titleFallback, String detailFallback, String taskId, Map<String, String> prefill,
                                 long expiresAt, boolean actionRequired) { }

    /** Read-only realms snapshot for one conversation turn (never exposes realm.* types to core). */
    record RealmsAudienceSnapshot(boolean present, UUID realmId, String realmName, String origin, boolean npcRuled,
                                  UUID rulerId, String rulerName, boolean rulerIsPlayer, boolean rulerIncapacitated,
                                  boolean viewerCanAppoint, boolean viewerCanGovern, boolean viewerCanFiscal,
                                  boolean viewerCanAppropriate, boolean viewerCanBuild, boolean viewerCanStoreManage,
                                  boolean viewerCanVassalage, boolean viewerCanMilitary, boolean viewerOutlaw,
                                  boolean speakerIsOfficial, String speakerRole, String speakerName,
                                  int viewerCompletedJobs, int viewerFavors, long treasuryAvailable, String currencyUnit,
                                  List<Map<String, Object>> courtSeats, List<Map<String, Object>> openOffers,
                                  List<Map<String, Object>> openPetitions, List<Map<String, Object>> openJobs,
                                  List<Map<String, Object>> favorsList, List<Map<String, Object>> unpaidBills,
                                  List<Map<String, Object>> activeWarrants, List<Map<String, Object>> knownRealms,
                                  List<Map<String, Object>> openCharters,
                                  boolean covertEnabled, boolean viewerHasRealmAffiliation,
                                  boolean viewerCanCovertPlan, String viewerCovertSponsorName,
                                  boolean speakerIsViewerCovertContact,
                                  List<Map<String, Object>> activeMissions,
                                  List<Map<String, Object>> intelReports,
                                  List<Map<String, Object>> counterIntelAlerts) {

        public RealmsAudienceSnapshot(boolean present, UUID realmId, String realmName, String origin, boolean npcRuled,
                                      UUID rulerId, String rulerName, boolean rulerIsPlayer, boolean rulerIncapacitated,
                                      boolean viewerCanAppoint, boolean viewerCanGovern, boolean viewerCanFiscal,
                                      boolean viewerCanAppropriate, boolean viewerCanBuild, boolean viewerCanStoreManage,
                                      boolean viewerCanVassalage, boolean viewerCanMilitary, boolean viewerOutlaw,
                                      boolean speakerIsOfficial, String speakerRole, String speakerName,
                                      int viewerCompletedJobs, int viewerFavors, long treasuryAvailable, String currencyUnit,
                                      List<Map<String, Object>> courtSeats, List<Map<String, Object>> openOffers,
                                      List<Map<String, Object>> openPetitions, List<Map<String, Object>> openJobs,
                                      List<Map<String, Object>> favorsList, List<Map<String, Object>> unpaidBills,
                                      List<Map<String, Object>> activeWarrants, List<Map<String, Object>> knownRealms,
                                      List<Map<String, Object>> openCharters) {
            this(present, realmId, realmName, origin, npcRuled, rulerId, rulerName, rulerIsPlayer, rulerIncapacitated,
                    viewerCanAppoint, viewerCanGovern, viewerCanFiscal, viewerCanAppropriate, viewerCanBuild,
                    viewerCanStoreManage, viewerCanVassalage, viewerCanMilitary, viewerOutlaw,
                    speakerIsOfficial, speakerRole, speakerName, viewerCompletedJobs, viewerFavors, treasuryAvailable,
                    currencyUnit, courtSeats, openOffers, openPetitions, openJobs, favorsList, unpaidBills,
                    activeWarrants, knownRealms, openCharters,
                    false, false, false, "", false, List.of(), List.of(), List.of());
        }

        public static RealmsAudienceSnapshot absent() {
            return new RealmsAudienceSnapshot(false, null, "", "", false, null, "", false, false,
                    false, false, false, false, false, false, false, false, false,
                    false, "resident", "", 0, 0, 0L, "",
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    false, false, false, "", false, List.of(), List.of(), List.of());
        }
    }

    default List<Map<String, Object>> activeRealmsDebates(MinecraftServer server, UUID settlementId) {
        return List.of();
    }

    default Optional<Map<String, Object>> realmsAttentionSignal(MinecraftServer server, ServerPlayer viewer,
                                                                net.minecraft.world.entity.Entity speaker) {
        return Optional.empty();
    }

    default List<PendingRealmsDecision> pendingRealmsDecisions(MinecraftServer server, ServerPlayer player) {
        return List.of();
    }

    default RealmsAudienceSnapshot realmsAudienceSnapshot(MinecraftServer server, ServerPlayer viewer,
                                                          net.minecraft.world.entity.Entity speaker, UUID settlementId) {
        return RealmsAudienceSnapshot.absent();
    }

    default Map<String, Object> executeRealmsAudienceAction(MinecraftServer server, ServerPlayer viewer,
                                                            net.minecraft.world.entity.Entity speaker,
                                                            UUID operationId, String action, Map<String, String> params) {
        return Map.of("outcome", "REFUSED", "reasonKey", "realm.mcakingdoms.disabled",
                "message", "Living Realms is not active on this server.");
    }

    default int onRealmsReattached(MinecraftServer server) {
        return 0;
    }

    /** Syncs a Native Warfare territorial cession into Living Realms sovereignty when the module is active. */
    default void onWarfareSettlementCeded(MinecraftServer server, UUID settlementId, UUID winnerPolityId) { }

    /** Transfers treaty reparations between two Living Realms treasuries (best-effort up to available coins). */
    default long transferWarfareReparations(MinecraftServer server, UUID payerPolityId, UUID payeePolityId, long amount) {
        return 0L;
    }

    /** Current Living Realms field harvesting mode for Section 6.9 health warnings. */
    default String productionFieldMode() {
        return "VILLAGE";
    }

    /** Production safety and worksite health report for {@code /kingdoms health production} (Section 8.9). */
    default List<net.minecraft.network.chat.Component> productionHealth(MinecraftServer server) {
        return List.of(net.minecraft.network.chat.Component.translatableWithFallback(
                "facts.mcakingdoms.health.production_disabled",
                "Living Realms production is not installed or active on this server."));
    }

    /** Reconciles Living Realms courts and sovereign authority against live MCA Capitals records and cleans stale NPC rulers. */
    default int reconcileCapitals(MinecraftServer server) {
        return 0;
    }

    /** Result of an administrative Living Realms mutation (never exposes {@code realm.*} types to core). */
    record AdminRealmOutcome(boolean ok, String detail) {
        public static AdminRealmOutcome unavailable() {
            return new AdminRealmOutcome(false, "Living Realms is not installed or active on this server.");
        }
    }

    /** Read-only summary of one settlement's Living Realms governance state for {@code /kingdoms admin inspect}. */
    record AdminRealmInspection(
            boolean present,
            UUID realmId,
            String realmName,
            String origin,
            UUID capitalSettlement,
            int settlementCount,
            String legacyKingdom,
            UUID rulerId,
            String rulerName,
            boolean rulerIsPlayer,
            UUID capitalsCapitalId,
            boolean capitalsSynced,
            boolean rulerPinned,
            boolean ignoreCapitals,
            String overrideOperator,
            String overrideReason,
            Map<String, String> officials) {
        public static AdminRealmInspection absent() {
            return new AdminRealmInspection(false, null, "", "", null, 0, "", null, "", false, null, false,
                    false, false, "", "", Map.of());
        }
    }

    default AdminRealmInspection adminInspectSettlement(MinecraftServer server, UUID settlementId) {
        return AdminRealmInspection.absent();
    }

    default AdminRealmOutcome adminClaimSettlement(MinecraftServer server, UUID settlementId, String kingdomId,
                                                   UUID sovereignId, String sovereignName, boolean sovereignIsPlayer,
                                                   boolean pinOverride, UUID operatorId, String operatorName, String reason) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminReleaseSettlement(MinecraftServer server, UUID settlementId,
                                                     UUID operatorId, String operatorName, String reason) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminTransferSettlement(MinecraftServer server, UUID settlementId, String targetKingdomId,
                                                      UUID operatorId, String operatorName, String reason) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminSetRuler(MinecraftServer server, UUID settlementId, String kingdomId,
                                            UUID rulerId, String rulerName, boolean isPlayer, boolean pinOverride,
                                            UUID operatorId, String operatorName, String reason) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminRemoveRuler(MinecraftServer server, UUID settlementId, String kingdomId,
                                               boolean pinOverride, UUID operatorId, String operatorName, String reason) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminAssignRealmRole(MinecraftServer server, UUID settlementId, String roleName,
                                                   UUID personId, String personName, boolean isPlayer,
                                                   UUID operatorId, String operatorName) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminRemoveRealmRole(MinecraftServer server, UUID settlementId, String roleName,
                                                   UUID operatorId, String operatorName) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminSetOverride(MinecraftServer server, UUID settlementId, String kingdomId,
                                               boolean ignoreCapitals, boolean pinRuler,
                                               UUID operatorId, String operatorName, String reason) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminClearOverride(MinecraftServer server, UUID settlementId, String kingdomId) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminDissolveLegacyRealm(MinecraftServer server, String kingdomId,
                                                       UUID operatorId, String operatorName, String reason) {
        return AdminRealmOutcome.unavailable();
    }

    default AdminRealmOutcome adminSyncLegacyRealm(MinecraftServer server, String kingdomId) {
        return AdminRealmOutcome.unavailable();
    }

    default List<String> adminCollectConflicts(MinecraftServer server) {
        return List.of();
    }

    default List<String> adminListOverrides(MinecraftServer server) {
        return List.of();
    }

    default int adminRepairAll(MinecraftServer server) {
        return 0;
    }

    default long authorityRevision(MinecraftServer server) {
        return 0L;
    }

    final class Loader {
        private static final String BOOTSTRAP = "dev.otectus.mcakingdoms.realm.RealmsModuleBootstrap";

        private Loader() { }

        private static OptionalRealmsHook load() {
            try {
                Class<?> type = Class.forName(BOOTSTRAP);
                Object instance = type.getDeclaredConstructor().newInstance();
                return (OptionalRealmsHook) instance;
            } catch (ClassNotFoundException absent) {
                return ABSENT;
            } catch (ReflectiveOperationException | LinkageError broken) {
                throw new IllegalStateException("Living Realms module present on classpath but could not initialize", broken);
            }
        }
    }
}
