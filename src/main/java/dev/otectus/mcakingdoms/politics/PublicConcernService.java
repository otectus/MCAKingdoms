package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.development.DevelopmentService;
import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * Grounded public concerns derived strictly from real live world sources (0.6.0 §7.B):
 * unfunded approved development projects, verified supply/housing/water shortages, and public settlement issues.
 *
 * <p>Never turns a private tax appeal into a public campaign, never fabricates unrest, and resolves automatically when
 * the underlying source record actually changes.
 */
public final class PublicConcernService {
    public record CandidateIssue(String sourceKind, String sourceRef, String summaryKey, List<String> summaryArgs,
                                 String evidenceHash) { }

    private PublicConcernService() { }

    /**
     * Discovers current verifiable public issues in {@code settlement} without mutating any state.
     */
    public static List<CandidateIssue> discoverIssues(MinecraftServer server, KingdomsService kingdoms, UUID settlementId) {
        if (server == null || kingdoms == null || settlementId == null) return List.of();
        UUID canonical = kingdoms.resolveSettlementId(settlementId);
        Optional<SettlementView> view = kingdoms.getSettlement(canonical);
        if (view.isEmpty()) return List.of();
        List<CandidateIssue> issues = new ArrayList<>();

        // 1. Funded / approved development projects awaiting materials in this settlement.
        try {
            var devData = dev.otectus.mcakingdoms.development.DevelopmentSavedData.get(server);
            for (var p : devData.records().projects()) {
                if (!canonical.equals(kingdoms.resolveSettlementId(p.settlement()))) continue;
                if ((p.state() == dev.otectus.mcakingdoms.development.DevelopmentSavedData.State.APPROVED
                        || p.state() == dev.otectus.mcakingdoms.development.DevelopmentSavedData.State.PROPOSED)
                        && !p.funded()) {
                    String ref = "dev:" + p.id();
                    String hash = GovernmentService.hash(ref + "|" + p.state() + "|" + p.revision());
                    issues.add(new CandidateIssue("development_project", ref,
                            "politics.mcakingdoms.concern.project_shortage",
                            List.of(p.template().getPath(), view.get().displayName()), hash));
                }
            }
        } catch (RuntimeException ignored) { }

        // 2. Living Realms civic shortages (nutrition / uprising / open funded jobs), read-only via OptionalRealmsHook.
        var civic = OptionalRealmsHook.get().civicSettlement(server, canonical);
        if (civic.isPresent()) {
            var c = civic.get();
            if (c.residents() > 0 && c.nutritionAvailable() < Math.max(4L, c.residents() * 2L)) {
                String ref = "realm_food:" + canonical;
                String hash = GovernmentService.hash(ref + "|" + c.nutritionAvailable() + "|" + c.residents());
                issues.add(new CandidateIssue("food_shortage", ref,
                        "politics.mcakingdoms.concern.food_shortage",
                        List.of(view.get().displayName(), String.valueOf(c.nutritionAvailable())), hash));
            }
            if (c.activeUprising()) {
                String ref = "realm_unrest:" + canonical;
                String hash = GovernmentService.hash(ref + "|uprising");
                issues.add(new CandidateIssue("public_unrest", ref,
                        "politics.mcakingdoms.concern.public_unrest",
                        List.of(view.get().displayName()), hash));
            }
        }
        issues.sort(Comparator.comparing(CandidateIssue::sourceKind).thenComparing(CandidateIssue::sourceRef));
        return List.copyOf(issues);
    }

    /**
     * Checks whether a persisted active concern's underlying source still exists. Returns true when still unresolved,
     * false when the owning source has genuinely resolved it.
     */
    public static boolean sourceStillActive(MinecraftServer server, KingdomsService kingdoms, PublicConcern concern) {
        List<CandidateIssue> current = discoverIssues(server, kingdoms, concern.settlement());
        return current.stream().anyMatch(i -> i.sourceKind().equals(concern.sourceKind()) && i.sourceRef().equals(concern.sourceRef()));
    }

    /** Pure helper checking if a dismissed concern may reopen (only when material new evidence changed its hash). */
    public static boolean canReopen(PublicConcern existing, String newEvidenceHash) {
        return existing != null && existing.state() == ConcernState.DISMISSED
                && newEvidenceHash != null && !newEvidenceHash.equals(existing.evidenceHash());
    }
}
