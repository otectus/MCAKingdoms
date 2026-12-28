package dev.otectus.mcakingdoms.compat.mca;

import dev.otectus.mcakingdoms.api.McaCommunityRef;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.integration.IntegrationConfig;
import dev.otectus.mcakingdoms.network.BlueprintRankPacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-owned MCA Blueprint rank & governance synchronization service (R1-R3).
 *
 * <p>Resolves the exact canonical settlement for MCA's server request, combines unmodified MCA earned rank with
 * verified Kingdoms office authority, updates live Blueprint viewers on invalidation without per-tick world scans,
 * and enforces per-field rule write authorization on both Forge whole-form and NeoForge per-field packets.
 */
public final class McaBlueprintRankService {
    private static final int MAX_VIEWERS = 512;
    /** Idle Blueprint session TTL (60s) as a server-side safety net if a client close packet is missed. */
    static final long VIEWER_TTL_TICKS = 1_200L;

    private record ViewerSession(
            ResourceLocation dimension,
            int villageId,
            UUID settlementId,
            String lastFingerprint,
            long regencyExpiresAt,
            long lastActivityTick) { }

    public record Evaluation(
            ResourceLocation dimension,
            int villageId,
            UUID settlementId,
            String settlementName,
            String kingdomNameKey,
            McaRankPolicy.Decision decision,
            AuthorityResolver.Snapshot authority,
            int reputation,
            boolean isVillage,
            Set<String> completedIds) {
        /**
         * Stable viewer-visible state fingerprint. Intentionally excludes global {@code decision.revision()} so
         * unrelated world/political revisions never broadcast unsolicited {@code GetVillageResponse} packets.
         */
        public String fingerprint() {
            return (settlementId == null ? "-" : settlementId.toString()) + "|"
                    + (settlementName == null ? "" : settlementName) + "|"
                    + (kingdomNameKey == null ? "" : kingdomNameKey) + "|"
                    + decision.earnedRank().ordinal() + "|"
                    + (decision.officeRank() == null ? -1 : decision.officeRank().ordinal()) + "|"
                    + decision.effectiveRank().ordinal() + "|"
                    + decision.officeSourceKey() + "|"
                    + decision.withheldForOutlaw() + "|"
                    + decision.withheldForSanction() + "|"
                    + decision.expiresAt() + "|"
                    + reputation + "|"
                    + isVillage;
        }
    }

    private static final Map<UUID, ViewerSession> ACTIVE_VIEWERS = new ConcurrentHashMap<>();

    private McaBlueprintRankService() {
    }

    /**
     * Canonical village resolution: checks exact external {@code mca} ref match including multi-ref merged
     * settlements, rejecting ambiguous/conflicting mappings and requesting reconciliation. Never matches by name,
     * nearest Kingdoms marker, or residence alone.
     */
    public static Optional<SettlementView> resolveCanonicalSettlement(
            MinecraftServer server, ResourceLocation dimension, int villageId) {
        if (server == null || dimension == null || villageId < 0) return Optional.empty();
        ServerLevel level = server.getLevel(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dimension));
        if (level == null || McaAccess.findVillage(level, villageId).isEmpty()) {
            return Optional.empty();
        }
        var api = McaKingdomsApi.get(server);
        String expectedRef = new McaCommunityRef(dimension, villageId).format();
        Optional<SettlementView> direct = api.getSettlementForMcaVillage(dimension, villageId);
        Optional<UUID> directCanonical = direct.map(v -> api.resolveSettlementId(v.id()));

        Optional<UUID> resolvedId;
        int claimCount;
        if (api instanceof KingdomsServiceImpl impl) {
            Set<UUID> indexedOwners = impl.canonicalSettlementsForExternalRef(McaAccess.EXTERNAL_REF, expectedRef);
            claimCount = indexedOwners.size();
            resolvedId = resolveUniqueIndexedMatch(directCanonical, indexedOwners);
        } else {
            claimCount = directCanonical.isPresent() ? 1 : 0;
            resolvedId = directCanonical;
        }

        if (resolvedId.isEmpty()) {
            // If conflicting mappings exist across settlements, flag diagnostic & request reconciliation.
            if (claimCount > 1) {
                McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.VILLAGE_LINKING,
                        McaBlueprintDiagnostics.Status.UNSUPPORTED,
                        "Ambiguous MCA ref " + expectedRef + " claimed by " + claimCount + " settlements");
                if (api instanceof KingdomsServiceImpl impl) {
                    impl.beginStartupReconciliation();
                }
            }
            return Optional.empty();
        }
        McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.VILLAGE_LINKING,
                McaBlueprintDiagnostics.Status.AVAILABLE, expectedRef);
        return api.getSettlement(resolvedId.get());
    }

    /** Pure O(1) indexed canonical match resolver enforcing uniqueness without scanning settlements. */
    static Optional<UUID> resolveUniqueIndexedMatch(Optional<UUID> directCanonical, Set<UUID> indexedOwners) {
        if (indexedOwners == null || indexedOwners.isEmpty()) {
            return directCanonical;
        }
        if (indexedOwners.size() > 1) {
            return Optional.empty();
        }
        UUID found = indexedOwners.iterator().next();
        if (directCanonical.isPresent() && !directCanonical.get().equals(found)) {
            return Optional.empty();
        }
        return Optional.of(found);
    }

    /** Pure testable canonical match resolver enforcing uniqueness across merged multi-ref settlements. */
    static Optional<UUID> resolveUniqueCanonicalMatch(
            Optional<UUID> directCanonical,
            Map<UUID, Set<String>> mcaRefsByCanonicalSettlement,
            String expectedRef) {
        if (expectedRef == null || expectedRef.isBlank()) return Optional.empty();
        Set<UUID> matches = new LinkedHashSet<>();
        if (mcaRefsByCanonicalSettlement != null) {
            for (var entry : mcaRefsByCanonicalSettlement.entrySet()) {
                if (entry.getValue() != null && entry.getValue().contains(expectedRef)) {
                    matches.add(entry.getKey());
                }
            }
        }
        if (matches.size() > 1) return Optional.empty();
        if (matches.size() == 1) {
            UUID found = matches.iterator().next();
            if (directCanonical.isPresent() && !directCanonical.get().equals(found)) {
                return Optional.empty();
            }
            return Optional.of(found);
        }
        return directCanonical;
    }

    public static Evaluation evaluateForVillage(
            MinecraftServer server, ServerPlayer player, ResourceLocation dimension, Object village) {
        int villageId = McaAccess.villageId(village);
        McaRankPolicy.McaRank earned = McaAccess.earnedRankOf(village, player).orElse(McaRankPolicy.McaRank.PEASANT);
        int rep = McaAccess.villageReputation(village, player);
        boolean isVillage = McaAccess.villageIsVillage(village);
        Set<String> completed = McaAccess.completedTaskIds(village, player);

        Optional<SettlementView> settlement = resolveCanonicalSettlement(server, dimension, villageId);
        long rev = computeRevision(server);
        if (settlement.isEmpty()) {
            AuthorityResolver.Snapshot unlinked = AuthorityResolver.resolve(server, player, null);
            McaRankPolicy.Decision nativeOnly = new McaRankPolicy.Decision(
                    earned, null, earned, "", "", false, false, 0L, rev);
            return new Evaluation(dimension, villageId, null, "", "", nativeOnly, unlinked, rep, isVillage, completed);
        }

        SettlementView view = settlement.get();
        AuthorityResolver.Snapshot authority = AuthorityResolver.resolve(server, player, view.id());
        boolean sanctioned = false;
        try {
            sanctioned = OptionalRealmsHook.get().isPlayerLocallySanctioned(server, player, view.id());
        } catch (RuntimeException ignored) { }

        Map<String, McaRankPolicy.McaRank> officeMap = McaRankPolicy.parseOfficeMap(IntegrationConfig.McaBlueprint.officeRanks());
        McaRankPolicy.Decision decision = McaRankPolicy.compute(
                earned,
                authority,
                officeMap,
                IntegrationConfig.McaBlueprint.enabled(),
                IntegrationConfig.McaBlueprint.allowNativeMayor(),
                sanctioned,
                rev);
        String kingdomKey = McaKingdomsApi.get(server).getKingdom(view.kingdomId())
                .map(k -> k.translationKey())
                .orElse("kingdom." + view.kingdomId().getNamespace() + "." + view.kingdomId().getPath());
        return new Evaluation(dimension, villageId, view.id(), view.displayName(), kingdomKey, decision, authority, rep, isVillage, completed);
    }

    private static long computeRevision(MinecraftServer server) {
        long rev = 1L;
        try { rev = McaKingdomsApi.get(server).revision(); } catch (RuntimeException ignored) { }
        try { rev = rev * 31L + KingdomsPoliticsApi.get(server).revision(); } catch (RuntimeException ignored) { }
        return rev;
    }

    public static boolean serverRankReadAvailable() {
        return McaAccess.rankReadAvailable();
    }

    public static boolean serverRuleAuthAvailable() {
        return McaAccess.ruleAuthAvailable();
    }

    /** Forge 7.7.5 {@code GetVillageRequest.receive} bridge. Returns {@code true} if handled. */
    public static boolean handleForgeGetVillage(ServerPlayer player) {
        if (player == null || !IntegrationConfig.McaBlueprint.enabled()) {
            if (!IntegrationConfig.McaBlueprint.enabled()) {
                McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_READ,
                        McaBlueprintDiagnostics.Status.DISABLED, "disabled in mcakingdoms-integrations-common.toml");
            }
            return false;
        }
        if (!McaAccess.rankReadAvailable()) return false;
        Optional<Object> nearest = McaAccess.nearestVillageForEntity(player);
        if (nearest.isEmpty()) {
            ACTIVE_VIEWERS.remove(player.getUUID());
            return McaAccess.sendGetVillageFailed(player);
        }
        Object village = nearest.get();
        McaAccess.reportGraveyardAndPopulation(player, village);
        Evaluation eval = evaluateForVillage(player.getServer(), player, player.serverLevel().dimension().location(), village);
        return sendSync(player, village, eval);
    }

    /**
     * Forge {@code SaveVillageMessage.receive} bridge with per-field authorization (R3):
     * supports both MCA 7.8.x-style per-field {@code applyTo} packets and Forge 7.7.x whole-form diff packets,
     * checking each changed field against {@link McaRankPolicy#mayEditField} and {@code effectiveRank}.
     */
    public static boolean handleForgeSaveVillage(Object msg, ServerPlayer player) {
        if (player == null || msg == null || !IntegrationConfig.McaBlueprint.enabled()) return false;
        if (!McaAccess.ruleAuthAvailable()) return false;
        if (!allowBlueprintSave(McaAccess.canUseBlueprint(player), () -> handleForgeGetVillage(player))) {
            return true;
        }

        // Per-field SaveVillageMessage path (if a future Forge MCA release adopts 7.8.x's per-field contract).
        Optional<McaAccess.PerFieldSave> perField = McaAccess.readPerFieldSave(msg);
        if (perField.isPresent()) {
            return handlePerFieldSave(msg, player, perField.get());
        }

        Optional<McaAccess.ForgeSaveValues> parsed = McaAccess.readForgeSave(msg);
        if (parsed.isEmpty()) return false;
        McaAccess.ForgeSaveValues incoming = parsed.get();

        Optional<Object> nearest = McaAccess.nearestVillageForEntity(player);
        if (nearest.isEmpty() || McaAccess.villageId(nearest.get()) != incoming.id()) {
            handleForgeGetVillage(player);
            return true;
        }
        Object village = nearest.get();
        Optional<McaAccess.ForgeSaveValues> curOpt = McaAccess.readVillageRules(village);
        if (curOpt.isEmpty()) return false;
        McaAccess.ForgeSaveValues current = curOpt.get();

        Evaluation eval = evaluateForVillage(player.getServer(), player, player.serverLevel().dimension().location(), village);
        touchViewerActivity(player, eval);
        boolean strict = IntegrationConfig.McaBlueprint.strictLocalOwnership();
        boolean anyRefused = false;
        ServerLevel level = player.serverLevel();

        if (differs(incoming.taxes(), current.taxes())) {
            if (Float.isFinite(incoming.taxes())
                    && McaRankPolicy.mayEditField(McaRankPolicy.RuleField.TAXES, eval.decision(), strict, eval.authority())) {
                if (!McaAccess.applyForgeRuleField(village, level, McaRankPolicy.RuleField.TAXES,
                        incoming.taxes(), eval.decision().effectiveRank())) {
                    anyRefused = true;
                }
            } else {
                anyRefused = true;
            }
        }
        if (differs(incoming.populationThreshold(), current.populationThreshold())) {
            if (Float.isFinite(incoming.populationThreshold())
                    && McaRankPolicy.mayEditField(McaRankPolicy.RuleField.POPULATION, eval.decision(), strict, eval.authority())) {
                if (!McaAccess.applyForgeRuleField(village, level, McaRankPolicy.RuleField.POPULATION,
                        incoming.populationThreshold(), eval.decision().effectiveRank())) {
                    anyRefused = true;
                }
            } else {
                anyRefused = true;
            }
        }
        if (differs(incoming.marriageThreshold(), current.marriageThreshold())) {
            if (Float.isFinite(incoming.marriageThreshold())
                    && McaRankPolicy.mayEditField(McaRankPolicy.RuleField.MARRIAGE, eval.decision(), strict, eval.authority())) {
                if (!McaAccess.applyForgeRuleField(village, level, McaRankPolicy.RuleField.MARRIAGE,
                        incoming.marriageThreshold(), eval.decision().effectiveRank())) {
                    anyRefused = true;
                }
            } else {
                anyRefused = true;
            }
        }

        if (anyRefused) {
            handleForgeGetVillage(player);
        }
        return true;
    }

    private static boolean handlePerFieldSave(Object msg, ServerPlayer player, McaAccess.PerFieldSave save) {
        Optional<Object> nearest = McaAccess.nearestVillageForEntity(player);
        if (nearest.isEmpty() || McaAccess.villageId(nearest.get()) != save.villageId()) {
            handleForgeGetVillage(player);
            return true;
        }
        Object village = nearest.get();
        Evaluation eval = evaluateForVillage(player.getServer(), player, player.serverLevel().dimension().location(), village);
        touchViewerActivity(player, eval);
        boolean strict = IntegrationConfig.McaBlueprint.strictLocalOwnership();
        boolean allowed = McaRankPolicy.mayEditField(save.field(), eval.decision(), strict, eval.authority());
        if (!allowed || !McaAccess.applyPerFieldSave(msg, village, player.serverLevel(), eval.decision().effectiveRank())) {
            handleForgeGetVillage(player);
        }
        return true;
    }

    /** Package-private gate for Blueprint save authorization (SPEC-22 / PA-03). */
    static boolean allowBlueprintSave(boolean canUseBlueprint, Runnable resync) {
        if (!canUseBlueprint) {
            if (resync != null) resync.run();
            return false;
        }
        return true;
    }

    private static void touchViewerActivity(ServerPlayer player, Evaluation eval) {
        if (player == null || player.getServer() == null) return;
        ViewerSession existing = ACTIVE_VIEWERS.get(player.getUUID());
        if (existing != null) {
            ACTIVE_VIEWERS.put(player.getUUID(), new ViewerSession(
                    eval.dimension(), eval.villageId(), eval.settlementId(), existing.lastFingerprint(),
                    eval.decision().expiresAt(), player.getServer().getTickCount()));
        }
    }

    private static boolean differs(float a, float b) {
        if (!Float.isFinite(a)) return true;
        return Math.abs(a - b) > 1e-5f;
    }

    private static boolean sendSync(ServerPlayer player, Object village, Evaluation eval) {
        boolean sentMca = McaAccess.sendGetVillageResponse(
                player, village, eval.decision().effectiveRank(), eval.reputation(), eval.isVillage(), eval.completedIds());
        if (!sentMca) return false;
        NetworkHandler.sendBlueprintRank(player, toPacket(eval));
        if (ACTIVE_VIEWERS.size() < MAX_VIEWERS || ACTIVE_VIEWERS.containsKey(player.getUUID())) {
            long tick = player.getServer() == null ? 0L : player.getServer().getTickCount();
            ACTIVE_VIEWERS.put(player.getUUID(), new ViewerSession(
                    eval.dimension(), eval.villageId(), eval.settlementId(), eval.fingerprint(), eval.decision().expiresAt(), tick));
        }
        return true;
    }

    private static BlueprintRankPacket toPacket(Evaluation eval) {
        McaRankPolicy.Decision d = eval.decision();
        return new BlueprintRankPacket(
                eval.dimension(),
                eval.villageId(),
                eval.settlementId(),
                eval.settlementName(),
                eval.kingdomNameKey(),
                d.earnedRank().ordinal(),
                d.officeRank() == null ? -1 : d.officeRank().ordinal(),
                d.effectiveRank().ordinal(),
                d.officeSourceKey(),
                d.withheldForOutlaw(),
                d.withheldForSanction(),
                d.expiresAt(),
                d.revision());
    }

    /** Bounded check for currently open Blueprint viewers only (never scans every village). */
    public static void tick(MinecraftServer server) {
        if (server == null || ACTIVE_VIEWERS.isEmpty() || server.getTickCount() % 20 != 0) return;
        refreshViewers(server, null);
    }

    public static void invalidateAll(MinecraftServer server) {
        if (server != null && !ACTIVE_VIEWERS.isEmpty()) refreshViewers(server, null);
    }

    public static void invalidateSettlement(MinecraftServer server, UUID settlementId) {
        if (server == null || ACTIVE_VIEWERS.isEmpty()) return;
        refreshViewers(server, settlementId);
    }

    public static void invalidatePlayer(ServerPlayer player) {
        if (player == null || !ACTIVE_VIEWERS.containsKey(player.getUUID())) return;
        refreshOne(player.getServer(), player.getUUID());
    }

    public static void onViewerClosed(ServerPlayer player) {
        if (player != null) ACTIVE_VIEWERS.remove(player.getUUID());
    }

    public static void forgetPlayer(UUID playerId) {
        if (playerId != null) ACTIVE_VIEWERS.remove(playerId);
    }

    public static void clearAll() {
        ACTIVE_VIEWERS.clear();
    }

    static boolean isSessionExpired(long lastActivityTick, long currentTick) {
        return currentTick >= lastActivityTick && (currentTick - lastActivityTick) > VIEWER_TTL_TICKS;
    }

    static int activeViewerCount() {
        return ACTIVE_VIEWERS.size();
    }

    private static void refreshViewers(MinecraftServer server, UUID settlementFilter) {
        for (UUID playerId : List.copyOf(ACTIVE_VIEWERS.keySet())) {
            ViewerSession session = ACTIVE_VIEWERS.get(playerId);
            if (session == null) continue;
            if (settlementFilter != null && session.settlementId() != null && !settlementFilter.equals(session.settlementId())) continue;
            refreshOne(server, playerId);
        }
    }

    private static void refreshOne(MinecraftServer server, UUID playerId) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player == null || player.hasDisconnected()) {
            ACTIVE_VIEWERS.remove(playerId);
            return;
        }
        ViewerSession prev = ACTIVE_VIEWERS.get(playerId);
        if (prev == null) return;
        if (isSessionExpired(prev.lastActivityTick(), server.getTickCount()) || !McaAccess.canUseBlueprint(player)) {
            ACTIVE_VIEWERS.remove(playerId);
            return;
        }
        ResourceLocation curDim = player.serverLevel().dimension().location();
        if (!curDim.equals(prev.dimension())) {
            ACTIVE_VIEWERS.remove(playerId);
            return;
        }
        if (!IntegrationConfig.McaBlueprint.enabled() || !McaAccess.rankReadAvailable()) {
            ACTIVE_VIEWERS.remove(playerId);
            return;
        }
        Optional<Object> villageOpt = McaAccess.findVillage(player.serverLevel(), prev.villageId());
        if (villageOpt.isEmpty()) {
            ACTIVE_VIEWERS.remove(playerId);
            return;
        }
        Evaluation next = evaluateForVillage(server, player, curDim, villageOpt.get());
        if (!next.fingerprint().equals(prev.lastFingerprint())) {
            sendSync(player, villageOpt.get(), next);
        }
    }
}
