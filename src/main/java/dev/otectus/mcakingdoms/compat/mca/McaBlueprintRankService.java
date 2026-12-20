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
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-owned MCA Blueprint rank & governance synchronization service for NeoForge (MCA 7.8.4) (R1-R3).
 */
public final class McaBlueprintRankService {
    private static final int MAX_VIEWERS = 512;

    private record ViewerSession(
            ResourceLocation dimension,
            int villageId,
            UUID settlementId,
            String lastFingerprint,
            long regencyExpiresAt) { }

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
        public String fingerprint() {
            return (settlementId == null ? "-" : settlementId.toString()) + "|"
                    + decision.earnedRank().ordinal() + "|"
                    + (decision.officeRank() == null ? -1 : decision.officeRank().ordinal()) + "|"
                    + decision.effectiveRank().ordinal() + "|"
                    + decision.officeSourceKey() + "|"
                    + decision.withheldForOutlaw() + "|"
                    + decision.withheldForSanction() + "|"
                    + decision.expiresAt() + "|"
                    + decision.revision();
        }
    }

    private static final Map<UUID, ViewerSession> ACTIVE_VIEWERS = new ConcurrentHashMap<>();

    private McaBlueprintRankService() {
    }

    public static Optional<SettlementView> resolveCanonicalSettlement(
            MinecraftServer server, ResourceLocation dimension, int villageId) {
        if (server == null || dimension == null || villageId < 0) return Optional.empty();
        ServerLevel level = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, dimension));
        if (level == null || McaAccess.findVillage(level, villageId).isEmpty()) {
            return Optional.empty();
        }
        var api = McaKingdomsApi.get(server);
        String expectedRef = new McaCommunityRef(dimension, villageId).format();
        Optional<SettlementView> direct = api.getSettlementForMcaVillage(dimension, villageId);
        Optional<UUID> directCanonical = direct.map(v -> api.resolveSettlementId(v.id()));

        Map<UUID, Set<String>> refsByCanonical = new LinkedHashMap<>();
        int offset = 0;
        while (offset < 4096) {
            List<SettlementView> page = api.getSettlementPage(Optional.empty(), offset, 64);
            if (page.isEmpty()) break;
            for (SettlementView v : page) {
                UUID canId = api.resolveSettlementId(v.id());
                Set<String> mcaRefs = api.getSettlementExternalRefs(canId).getOrDefault(McaAccess.EXTERNAL_REF, Set.of());
                if (!mcaRefs.isEmpty()) {
                    refsByCanonical.computeIfAbsent(canId, ignored -> new LinkedHashSet<>()).addAll(mcaRefs);
                }
            }
            if (page.size() < 64) break;
            offset += 64;
        }

        Optional<UUID> resolvedId = resolveUniqueCanonicalMatch(directCanonical, refsByCanonical, expectedRef);
        if (resolvedId.isEmpty()) {
            long claimCount = refsByCanonical.values().stream().filter(s -> s.contains(expectedRef)).count();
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

    /** NeoForge 7.8.4 {@code GetVillageRequest.sendResponse} bridge. Returns {@code true} if handled. */
    public static boolean handleNeoForgeGetVillage(ServerPlayer player) {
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

    /** NeoForge 7.8.4 {@code SaveVillageMessage.handleServer} bridge enforcing per-field rank & strict ownership checks. */
    public static boolean handleNeoForgeSaveVillage(Object msg, ServerPlayer player) {
        if (player == null || msg == null || !IntegrationConfig.McaBlueprint.enabled()) return false;
        if (!McaAccess.ruleAuthAvailable()) return false;
        if (!McaAccess.canUseBlueprint(player)) return true;

        Optional<McaAccess.NeoSaveTarget> target = McaAccess.readNeoForgeSave(msg);
        if (target.isEmpty()) return false;
        McaAccess.NeoSaveTarget incoming = target.get();

        Optional<Object> nearest = McaAccess.nearestVillageForEntity(player);
        if (nearest.isEmpty() || McaAccess.villageId(nearest.get()) != incoming.id()) {
            handleNeoForgeGetVillage(player);
            return true;
        }
        Object village = nearest.get();
        Evaluation eval = evaluateForVillage(player.getServer(), player, player.serverLevel().dimension().location(), village);
        boolean strict = IntegrationConfig.McaBlueprint.strictLocalOwnership();
        if (!McaRankPolicy.mayEditField(incoming.field(), eval.decision(), strict, eval.authority())) {
            handleNeoForgeGetVillage(player);
            return true;
        }
        return McaAccess.applyNeoForgeSave(msg, village, eval.decision().effectiveRank());
    }

    private static boolean sendSync(ServerPlayer player, Object village, Evaluation eval) {
        boolean sentMca = McaAccess.sendGetVillageResponse(
                player, village, eval.decision().effectiveRank(), eval.reputation(), eval.isVillage(), eval.completedIds());
        if (!sentMca) return false;
        NetworkHandler.sendBlueprintRank(player, toPacket(eval));
        if (ACTIVE_VIEWERS.size() < MAX_VIEWERS || ACTIVE_VIEWERS.containsKey(player.getUUID())) {
            ACTIVE_VIEWERS.put(player.getUUID(), new ViewerSession(
                    eval.dimension(), eval.villageId(), eval.settlementId(), eval.fingerprint(), eval.decision().expiresAt()));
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

    public static void forgetPlayer(UUID playerId) {
        if (playerId != null) ACTIVE_VIEWERS.remove(playerId);
    }

    public static void clearAll() {
        ACTIVE_VIEWERS.clear();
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
