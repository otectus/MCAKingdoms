package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.development.DevelopmentSavedData;
import dev.otectus.mcakingdoms.interaction.ActionRegistry;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy;
import dev.otectus.mcakingdoms.politics.GovernmentService;
import dev.otectus.mcakingdoms.politics.PublicConcernService;
import dev.otectus.mcakingdoms.territory.HomelandLayout;
import dev.otectus.mcakingdoms.territory.TerritoryMode;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Knowledge-filtered, permission-filtered conversational Homelands & Known Settlements Atlas.
 *
 * <p>Gives players complete conversational parity with the Homelands Map and Village Ledger without
 * forcing a GUI handoff: shows regional homeland vs cultural kingdom, compass direction and block
 * distance, governing council, local shortages/public works, and lets players switch audience focus
 * to any known settlement mid-conversation.
 */
final class AudienceAtlas {
    private static final int PER_PAGE = 4;

    private AudienceAtlas() { }

    static String homelandSummary(MinecraftServer server, ServerPlayer viewer, SettlementView local) {
        KingdomsService api = McaKingdomsApi.get(server);
        if (!(api instanceof KingdomsServiceImpl impl)) {
            return "";
        }
        var diag = impl.getHomelandDiagnostic();
        if (diag.effectiveMode() == TerritoryMode.BIOME) {
            return "Territory uses biome-based culture here.";
        }
        Optional<HomelandLayout> layoutOpt = impl.layoutFor(viewer.serverLevel().dimension());
        if (layoutOpt.isEmpty()) {
            return "";
        }
        ResourceLocation homelandId = layoutOpt.get().at(viewer.blockPosition());
        if (homelandId == null) {
            return "";
        }
        String homelandName = kingdomLabel(api, homelandId);
        if (local != null && !homelandId.equals(local.kingdomId())) {
            String cultureName = kingdomLabel(api, local.kingdomId());
            return "Regional homeland: " + homelandName + " (this settlement keeps " + cultureName + " culture).";
        }
        return "Regional homeland: " + homelandName + ".";
    }

    static String buildAtlasList(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                 String categoryId, Map<String, String> params, List<Map<String, Object>> rows) {
        MinecraftServer server = ctx.server();
        KingdomsService api = McaKingdomsApi.get(server);
        SettlementKnowledge knowledge = SettlementKnowledge.get(server);
        String query = params.getOrDefault("input", params.getOrDefault("query", "")).trim().toLowerCase(Locale.ROOT);
        int page = parseInt(params.get("page"), 0);

        List<SettlementView> visible = new ArrayList<>();
        for (KingdomView kv : api.getKingdoms()) {
            for (SettlementView s : api.getSettlements(kv.id())) {
                if (!knowledge.visible(ctx.viewer(), s.id())) continue;
                if (!query.isEmpty()) {
                    String hay = (s.displayName() + " " + kingdomLabel(api, s.kingdomId()) + " "
                            + String.join(" ", s.aliases())).toLowerCase(Locale.ROOT);
                    if (!hay.contains(query)) continue;
                }
                visible.add(s);
            }
        }

        BlockPos playerPos = ctx.viewer().blockPosition();
        var playerDim = ctx.viewer().serverLevel().dimension();
        visible.sort(Comparator
                .comparingInt((SettlementView s) -> s.dimension().equals(playerDim) ? 0 : 1)
                .thenComparingDouble(s -> horizontalDistance(playerPos, s.anchor()))
                .thenComparing(SettlementView::displayName, String.CASE_INSENSITIVE_ORDER));

        if (visible.isEmpty()) {
            if (!query.isEmpty()) {
                Map<String, String> clearP = new LinkedHashMap<>();
                clearP.put("category", categoryId);
                clearP.put("subject", "atlas_list");
                rows.add(engine.addNavChoice(session, categoryId, "nav", clearP,
                        "Show all known settlements", "Clear search filter", false, false, false));
                return "No known settlements match \"" + query + "\".";
            }
            return "You haven't recorded any known settlements in this realm yet. " + homelandSummary(server, ctx.viewer(), ctx.contextSettlement());
        }

        int totalPages = Math.max(1, (visible.size() + PER_PAGE - 1) / PER_PAGE);
        int clampedPage = Math.max(0, Math.min(page, totalPages - 1));
        int start = clampedPage * PER_PAGE;
        int end = Math.min(visible.size(), start + PER_PAGE);

        // Detect duplicate names for clear disambiguation.
        Map<String, Integer> nameCounts = new HashMap<>();
        for (SettlementView s : visible) {
            nameCounts.merge(s.displayName().toLowerCase(Locale.ROOT), 1, Integer::sum);
        }

        UUID focusedId = session.focusedSettlementId != null
                ? api.resolveSettlementId(session.focusedSettlementId)
                : (ctx.contextSettlement() == null ? null : ctx.contextSettlement().id());

        for (int i = start; i < end; i++) {
            SettlementView s = visible.get(i);
            String kName = kingdomLabel(api, s.kingdomId());
            boolean dup = nameCounts.getOrDefault(s.displayName().toLowerCase(Locale.ROOT), 0) > 1;
            String bearing = s.dimension().equals(playerDim)
                    ? Math.round(horizontalDistance(playerPos, s.anchor())) + "m " + compassDirection(playerPos, s.anchor())
                    : ActionRegistry.words(s.dimension().location().getPath());
            String label = s.displayName() + (dup ? " (" + kName + ")" : "")
                    + (s.id().equals(focusedId) ? " [Current]" : "");
            String detail = kName + " · " + bearing;
            Map<String, String> p = new LinkedHashMap<>();
            p.put("category", categoryId);
            p.put("subject", "atlas_inspect");
            p.put("settlementId", s.id().toString());
            p.put("query", query);
            p.put("page", String.valueOf(clampedPage));
            rows.add(engine.addNavChoice(session, categoryId, "nav", p, label, detail, s.id().equals(focusedId), false, false));
        }

        if (clampedPage + 1 < totalPages) {
            Map<String, String> nextP = new LinkedHashMap<>();
            nextP.put("category", categoryId);
            nextP.put("subject", "atlas_list");
            nextP.put("query", query);
            nextP.put("page", String.valueOf(clampedPage + 1));
            rows.add(engine.addNavChoice(session, categoryId, "nav", nextP,
                    "More settlements (" + (clampedPage + 2) + "/" + totalPages + ")", "Next page of known settlements", false, false, false));
        } else if (clampedPage > 0) {
            Map<String, String> prevP = new LinkedHashMap<>();
            prevP.put("category", categoryId);
            prevP.put("subject", "atlas_list");
            prevP.put("query", query);
            prevP.put("page", String.valueOf(clampedPage - 1));
            rows.add(engine.addNavChoice(session, categoryId, "nav", prevP,
                    "Previous page (" + clampedPage + "/" + totalPages + ")", "Earlier known settlements", false, false, false));
        }

        Map<String, String> searchP = new LinkedHashMap<>();
        searchP.put("category", categoryId);
        searchP.put("subject", "atlas_list");
        rows.add(engine.addInputNavChoice(session, categoryId, "nav", searchP,
                query.isEmpty() ? "Search known settlements" : "Search again (filter: " + query + ")",
                "Type a settlement or kingdom name", "search", 64, "Enter settlement or kingdom..."));

        String hl = homelandSummary(server, ctx.viewer(), ctx.contextSettlement());
        return visible.size() + " known settlement(s)" + (query.isEmpty() ? "" : " matching \"" + query + "\"")
                + ". " + hl + " Pick one to inspect or switch focus.";
    }

    static String buildAtlasInspect(AudienceEngine engine, AudienceContext ctx, AudienceSessionStore.Session session,
                                    String categoryId, Map<String, String> params, List<Map<String, Object>> rows) {
        MinecraftServer server = ctx.server();
        KingdomsService api = McaKingdomsApi.get(server);
        UUID sid = parseUuid(params.get("settlementId"));
        if (sid == null) return "Select a settlement from the atlas to inspect it.";
        sid = api.resolveSettlementId(sid);
        if (!SettlementKnowledge.get(server).visible(ctx.viewer(), sid)) {
            return "You haven't discovered that settlement yet.";
        }
        SettlementView s = api.getSettlement(sid).orElse(null);
        if (s == null) return "That settlement record is no longer present.";

        String culture = kingdomLabel(api, s.kingdomId());
        StringBuilder sb = new StringBuilder();
        sb.append(s.displayName()).append(" (").append(culture).append(" culture). ");

        BlockPos playerPos = ctx.viewer().blockPosition();
        if (s.dimension().equals(ctx.viewer().serverLevel().dimension())) {
            long dist = Math.round(horizontalDistance(playerPos, s.anchor()));
            sb.append(dist).append(" blocks ").append(compassDirection(playerPos, s.anchor())).append(". ");
        } else {
            sb.append("Dimension: ").append(ActionRegistry.words(s.dimension().location().getPath())).append(". ");
        }

        if (api instanceof KingdomsServiceImpl impl) {
            impl.layoutFor(s.dimension()).ifPresent(layout -> {
                ResourceLocation hl = layout.at(s.anchor());
                if (hl != null) {
                    String hlName = kingdomLabel(api, hl);
                    if (!hl.equals(s.kingdomId())) {
                        sb.append("Lies inside ").append(hlName).append(" regional homeland. ");
                    } else {
                        sb.append("Part of ").append(hlName).append(" homeland. ");
                    }
                }
            });
        }

        GovernmentService gs = KingdomsPoliticsApi.get(server) instanceof GovernmentService g ? g : null;
        if (gs != null) {
            String kId = s.kingdomId().toString();
            var govOpt = gs.government(kId);
            var capOpt = dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.capabilities().readable()
                    && !dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.legacyAllReadOnly()
                    ? dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCapitalForSettlement(s.id())
                    .or(() -> govOpt.isPresent() ? dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCrownOf(kId) : Optional.empty())
                    : Optional.<dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView>empty();
            if (capOpt.isPresent()) {
                String sov = capOpt.get().effectiveSovereignId() == null ? "interregnum" : capOpt.get().sovereignName(server);
                sb.append("Sovereign (MCA Capitals): ").append(sov).append(". ");
            } else if (govOpt.isPresent()) {
                Politics.Office leader = govOpt.get().offices().get(GovernmentActionPolicy.LEADER);
                sb.append("Council: ").append(govOpt.get().offices().size()).append(" office(s)")
                        .append(leader == null ? " (interregnum). " : " (leader: " + engine.resolvePersonName(leader.holder()) + "). ");
            } else {
                sb.append("No charter council yet. ");
            }
        }

        var issues = PublicConcernService.discoverIssues(server, api, s.id());
        long openWorks = DevelopmentSavedData.get(server).records().projects().stream()
                .filter(p -> s.id().equals(api.resolveSettlementId(p.settlement())) && p.state().open()).count();
        if (!issues.isEmpty()) {
            sb.append(issues.size()).append(" active local issue(s). ");
        }
        if (openWorks > 0) {
            sb.append(openWorks).append(" open public work(s). ");
        }

        // Switch audience focus to this settlement so rulers can manage remote governed settlements directly in dialogue!
        rows.add(engine.addNavChoice(session, categoryId, "focus_settlement",
                Map.of("settlementId", s.id().toString(), "category", CAT_LOCAL_AFFAIRS_ID),
                "Switch conversation focus to " + s.displayName(),
                "Inspect briefings, works, concerns, and council for " + s.displayName(), true, false, false));

        // Direct in-dialogue inspections via TaskWorkflowService!
        rows.add(engine.addTaskStartChoice(session, categoryId, "settlement.inspect",
                Map.of("settlement", s.id().toString()),
                "Full settlement ledger record", "Read complete settlement & authority record", false));
        rows.add(engine.addTaskStartChoice(session, categoryId, "territory.settlement",
                Map.of("settlement", s.id().toString()),
                "Inspect territory & homeland status", "Detailed border and territory reading", false));
        if (engine.isTaskUsable("townstead.life")) {
            rows.add(engine.addTaskStartChoice(session, categoryId, "townstead.life",
                    Map.of("settlement", s.id().toString()),
                    "Village life & needs report", "Townstead mood, food, and village summary", false));
        }

        return sb.toString().trim();
    }

    private static final String CAT_LOCAL_AFFAIRS_ID = AudienceEngine.CAT_LOCAL_AFFAIRS;

    static String kingdomLabel(KingdomsService api, ResourceLocation kingdomId) {
        if (kingdomId == null) return "Independent";
        return api.getKingdom(kingdomId)
                .map(k -> ActionRegistry.words(k.id().getPath()))
                .orElseGet(() -> ActionRegistry.words(kingdomId.getPath()));
    }

    static double horizontalDistance(BlockPos from, BlockPos to) {
        double dx = (double) to.getX() - from.getX();
        double dz = (double) to.getZ() - from.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    static String compassDirection(BlockPos from, BlockPos to) {
        double dx = (double) to.getX() - from.getX();
        double dz = (double) to.getZ() - from.getZ();
        if (dx * dx + dz * dz < 16.0) return "here";
        // Minecraft coordinates: -Z is North, +Z is South, +X is East, -X is West.
        double angle = Math.toDegrees(Math.atan2(dx, -dz));
        if (angle < 0) angle += 360.0;
        String[] dirs = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        int idx = (int) Math.round(angle / 45.0) % 8;
        return dirs[idx];
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Integer.parseInt(raw.strip()); } catch (NumberFormatException ignored) { return fallback; }
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try { return UUID.fromString(raw.strip()); } catch (IllegalArgumentException ignored) { return null; }
    }
}
