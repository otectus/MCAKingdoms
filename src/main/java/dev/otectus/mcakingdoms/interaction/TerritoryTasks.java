package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.core.TerritoryReviewService;
import dev.otectus.mcakingdoms.territory.HomelandProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

/**
 * Kingdom Tasks workflows for Connected Homelands: public local inspection and operator layout/review actions.
 */
public final class TerritoryTasks {
    private static final Constraint PAGE = Constraint.range(1, 10_000, "page", 1);

    private TerritoryTasks() {
    }

    private static Component t(String key, String fallback, Object... args) {
        return tr("interaction.mcakingdoms.territory." + key, fallback, args);
    }

    private static KingdomsServiceImpl impl(Context c) {
        KingdomsService service = McaKingdomsApi.get(c.server());
        if (service instanceof KingdomsServiceImpl impl) return impl;
        throw new IllegalStateException("Connected Homelands service is unavailable on this server.");
    }

    public static void init() {
        add(new Task("territory.here", "Settlements", "Check homeland here",
                "Shows the regional homeland at your position and the saved kingdom of any settlement you are standing inside. Read-only.",
                false, false, List.of(),
                c -> Long.toString(McaKingdomsApi.get(c.server()).revision()),
                TerritoryTasks::here));

        add(new Task("territory.settlement", "Settlements", "Inspect settlement homeland",
                "Shows a known settlement's saved kingdom, regional homeland, and border status without loading chunks. Read-only.",
                false, false,
                List.of(pick("settlement", "Settlement", TerritoryTasks::knownSettlementChoices)),
                c -> Long.toString(McaKingdomsApi.get(c.server()).revision()),
                TerritoryTasks::settlementTerritory));

        add(new Task("territory.inspect", "Administration", "Inspect homeland coordinates",
                "Resolves any dimension and X/Z coordinate using the saved homeland profile without loading chunks. Read-only.",
                true, false,
                List.of(
                        pick("dimension", "Dimension", TerritoryTasks::dimensionChoices),
                        number("x", "Block X", 0),
                        number("z", "Block Z", 0)
                ),
                c -> Long.toString(McaKingdomsApi.get(c.server()).revision()),
                TerritoryTasks::inspect));

        add(new Task("territory.layout_preview", "Administration", "Preview homeland layout",
                "Previews applying pending [territory] spacing and kingdom roster settings using the original captured origin. Read-only.",
                true, false, List.of(),
                c -> Long.toString(McaKingdomsApi.get(c.server()).revision()),
                TerritoryTasks::layoutPreview));

        add(new Task("territory.layout_apply", "Administration", "Apply pending homeland layout",
                "Replaces the saved homeland profile from pending [territory] settings while leaving existing settlements untouched.",
                true, true, List.of(),
                TerritoryTasks::layoutVersion,
                TerritoryTasks::layoutApply));
        effects("territory.layout_apply", TerritoryTasks::layoutEffects);

        add(new Task("territory.review", "Administration", "Review settlements against homelands",
                "Shows up to 16 saved settlements on the chosen page and whether each would change under the active homeland profile. Read-only.",
                true, false,
                List.of(number("page", "Review page", 1, PAGE)),
                c -> Long.toString(McaKingdomsApi.get(c.server()).revision()),
                TerritoryTasks::review));

        add(new Task("territory.apply_page", "Administration", "Apply reviewed page changes",
                "Applies eligible automatic homeland reclassifications on the reviewed page, one settlement per 20 server ticks.",
                true, true,
                List.of(number("page", "Review page", 1, PAGE)),
                TerritoryTasks::reviewVersion,
                TerritoryTasks::applyPage));
        effects("territory.apply_page", TerritoryTasks::reviewEffects);
    }

    private static List<Choice> dimensionChoices(Context c) {
        List<Choice> out = new ArrayList<>();
        for (ResourceKey<Level> key : c.server().levelKeys()) {
            out.add(Choice.of(key.location().toString(), CoreTasks.dimensionName(key.location())));
        }
        return out;
    }

    private static List<Choice> knownSettlementChoices(Context c) {
        var api = McaKingdomsApi.get(c.server());
        var know = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server());
        List<Choice> out = new ArrayList<>();
        int offset = 0;
        while (true) {
            var page = api.getSettlementPage(Optional.empty(), offset, 64);
            if (page.isEmpty()) break;
            for (var s : page) {
                if (know.visible(c.player, s.id())) {
                    out.add(Choice.of(s.id().toString(), Component.literal(s.displayName())));
                }
            }
            if (page.size() < 64) break;
            offset += page.size();
        }
        return out;
    }

    private static List<Object> settlementTerritory(Context c) {
        var impl = impl(c);
        UUID sid;
        try {
            sid = UUID.fromString(c.text("settlement").strip());
        } catch (IllegalArgumentException bad) {
            throw Keyed.refuse("interaction.mcakingdoms.settlement_unavailable", "That settlement is not available.");
        }
        var know = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server());
        var s = impl.getSettlement(impl.resolveSettlementId(sid))
                .filter(v -> know.visible(c.player, v.id()))
                .orElseThrow(() -> Keyed.refuse("interaction.mcakingdoms.settlement_unavailable", "That settlement is not available."));
        List<Object> lines = new ArrayList<>();
        lines.add(t("here.settlement", "Current settlement: %s · saved kingdom %s.",
                s.displayName(), CoreTasks.kingdomName(c, s.kingdomId())));
        var lookup = impl.lookupHomeland(s.dimension(), s.anchor().getX(), s.anchor().getZ());
        switch (lookup.state()) {
            case BIOME_MODE -> lines.add(t("biome_mode",
                    "This server uses Biome & style rules; only individual settlement affiliations exist."));
            case READY -> {
                if (lookup.defined() && lookup.kingdomId().isPresent()) {
                    lines.add(t("here.homeland", "Homeland here: %s (%s) at (%s, %s).",
                            CoreTasks.kingdomName(c, lookup.kingdomId().get()),
                            lookup.kingdomId().get().toString(), s.anchor().getX(), s.anchor().getZ()));
                } else {
                    lines.add(t("here.missing_def", "Homeland here: Definition missing (%s) at (%s, %s).",
                            lookup.kingdomId().map(ResourceLocation::toString).orElse("unknown"),
                            s.anchor().getX(), s.anchor().getZ()));
                }
            }
            default -> lines.add(t("unavailable", "Homeland geography is currently unavailable: %s (%s).",
                    lookup.state().name(), lookup.detail().orElse("-")));
        }
        var ext = dev.otectus.mcakingdoms.api.external.ExternalPoliticalApi.overlapForSettlement(c.server(), s);
        if (ext.hasOverlap() && !ext.overlappingNations().isEmpty()) {
            String summary = String.join(", ", ext.overlappingNations().stream()
                    .map(n -> n.displayLabel() + " (" + ext.claimedChunksByNation().getOrDefault(n.nationId(), 0)
                            + "/" + ext.totalSettlementChunks() + " chunks)")
                    .toList());
            lines.add(Component.translatableWithFallback("interaction.mcakingdoms.territory.external_political",
                    "Claimed territory: %s", summary));
        }
        return lines;
    }

    private static List<Object> here(Context c) {
        var impl = impl(c);
        ServerLevel level = c.player.serverLevel();
        BlockPos pos = c.player.blockPosition();
        var lookup = impl.lookupHomeland(level.dimension(), pos.getX(), pos.getZ());
        List<Object> lines = new ArrayList<>();
        switch (lookup.state()) {
            case BIOME_MODE -> lines.add(t("biome_mode",
                    "This server uses Biome & style rules; only individual settlement affiliations exist."));
            case READY -> {
                if (lookup.defined() && lookup.kingdomId().isPresent()) {
                    lines.add(t("here.homeland", "Homeland here: %s (%s) at (%s, %s).",
                            CoreTasks.kingdomName(c, lookup.kingdomId().get()),
                            lookup.kingdomId().get().toString(), pos.getX(), pos.getZ()));
                } else {
                    lines.add(t("here.missing_def", "Homeland here: Definition missing (%s) at (%s, %s).",
                            lookup.kingdomId().map(ResourceLocation::toString).orElse("unknown"),
                            pos.getX(), pos.getZ()));
                }
            }
            default -> lines.add(t("unavailable", "Homeland geography is currently unavailable: %s (%s).",
                    lookup.state().name(), lookup.detail().orElse("-")));
        }
        impl.getSettlementAt(level, pos).ifPresentOrElse(
                s -> lines.add(t("here.settlement", "Current settlement: %s · saved kingdom %s.",
                        s.displayName(), CoreTasks.kingdomName(c, s.kingdomId()))),
                () -> lines.add(t("here.no_settlement", "You are not inside a recognized settlement.")));
        return lines;
    }

    private static List<Object> inspect(Context c) {
        var impl = impl(c);
        ResourceLocation dimLoc = c.id("dimension");
        ResourceKey<Level> dimKey = ResourceKey.create(Registries.DIMENSION, dimLoc);
        if (c.server().getLevel(dimKey) == null) {
            throw Keyed.refuse("interaction.mcakingdoms.territory.unknown_dimension",
                    "Dimension is not loaded on this server: %s.", dimLoc);
        }
        int x = c.integer("x");
        int z = c.integer("z");
        var diag = impl.getHomelandDiagnostic();
        var lookup = impl.lookupHomeland(dimKey, x, z);
        List<Object> lines = new ArrayList<>();
        lines.add(t("inspect.profile", "Mode: %s (%s) · revision %s · origin (%s, %s) · spacing %s.",
                diag.effectiveMode().name(), diag.state().name(),
                diag.profile().map(p -> Long.toString(p.layoutRevision())).orElse("none"),
                diag.profile().map(p -> Integer.toString(p.originX())).orElse("-"),
                diag.profile().map(p -> Integer.toString(p.originZ())).orElse("-"),
                diag.profile().map(p -> Integer.toString(p.spacing())).orElse("-")));
        if (lookup.state() == KingdomsServiceImpl.HomelandState.BIOME_MODE) {
            lines.add(t("biome_mode", "This server uses Biome & style rules; only individual settlement affiliations exist."));
        } else if (lookup.state() != KingdomsServiceImpl.HomelandState.READY) {
            lines.add(t("unavailable", "Homeland geography is currently unavailable: %s (%s).",
                    lookup.state().name(), lookup.detail().orElse("-")));
        } else if (lookup.defined() && lookup.kingdomId().isPresent()) {
            lines.add(t("inspect.result", "At %s (%s, %s): %s (%s).",
                    CoreTasks.dimensionName(dimLoc), x, z,
                    CoreTasks.kingdomName(c, lookup.kingdomId().get()), lookup.kingdomId().get().toString()));
        } else {
            lines.add(t("inspect.missing_def", "At %s (%s, %s): Definition missing (%s).",
                    CoreTasks.dimensionName(dimLoc), x, z,
                    lookup.kingdomId().map(ResourceLocation::toString).orElse("unknown")));
        }
        return lines;
    }

    private static List<Object> layoutPreview(Context c) {
        TerritoryReviewService.LayoutPreview p = impl(c).territoryReview().previewLayoutReadOnly();
        return List.of(
                t("layout.header", "Layout revision %s → %s · original origin (%s, %s) · spacing %s → %s blocks.",
                        p.currentRevision(), p.nextRevision(), p.originX(), p.originZ(), p.currentSpacing(), p.nextSpacing()),
                t("layout.roster", "Pending roster (%s): added [%s], removed [%s].",
                        p.nextRoster().size(), joinIds(p.addedKingdoms()), joinIds(p.removedKingdoms())),
                t("layout.impact", "%s of %s saved settlement(s) would differ from the proposed borders. Existing settlements keep their saved kingdoms.",
                        p.disagreeingTowns(), p.totalTowns()),
                t("backup_warning", "Back up your whole world before applying layout or batch changes.")
        );
    }

    private static List<Object> layoutEffects(Context c) {
        return layoutPreview(c);
    }

    private static Object layoutApply(Context c) {
        HomelandProfile applied = impl(c).territoryReview().applyLayoutFromTask(c.player);
        return t("layout.applied", "Applied homeland layout revision %s (spacing %s, origin %s, %s, %s kingdom(s)). Existing settlements kept their saved identities.",
                applied.layoutRevision(), applied.spacing(), applied.originX(), applied.originZ(), applied.kingdomIds().size());
    }

    private static List<Object> review(Context c) {
        int page = c.integer("page", PAGE);
        TerritoryReviewService.ReviewPage review = impl(c).territoryReview().reviewPageReadOnly(page);
        List<Object> lines = new ArrayList<>();
        lines.add(t("review.header", "Page %s of %s (layout rev %s): %s total, %s eligible, %s unchanged, %s skipped.",
                review.page(), review.totalPages(), review.layoutRevision(),
                review.summary().totalTowns(), review.summary().eligibleCount(),
                review.summary().unchangedCount(), review.summary().skippedCount()));
        for (TerritoryReviewService.ReviewRow row : review.rows()) {
            String proposed = row.proposedKingdom().map(ResourceLocation::toString).orElse("unavailable");
            if (row.eligible()) {
                lines.add(t("review.eligible", "Eligible · %s: %s → %s (%s at %s, %s).",
                        row.displayName(), row.oldKingdom().toString(), proposed,
                        row.placementSource().name(), row.placement().x(), row.placement().z()));
            } else {
                String reason = row.detail().map(d -> row.skipReason().name() + ": " + d)
                        .orElse(row.skipReason().name());
                lines.add(t("review.skipped", "Skipped · %s: %s → %s (%s · %s).",
                        row.displayName(), row.oldKingdom().toString(), proposed,
                        row.placementSource().name(), reason));
            }
        }
        return lines;
    }

    private static List<Object> reviewEffects(Context c) {
        List<Object> lines = new ArrayList<>(review(c));
        lines.add(t("backup_warning", "Back up your whole world before applying layout or batch changes."));
        return lines;
    }

    private static Object applyPage(Context c) {
        int page = c.integer("page", PAGE);
        TerritoryReviewService.BatchStartReport report = impl(c).territoryReview().startBatchFromTask(c.player, page);
        String op = "page-" + report.page() + "-" + report.queuedCount();
        if (report.queuedCount() == 0) {
            return Outcome.applied(t("apply.empty", "No eligible settlements on page %s (%s skipped).",
                    report.page(), report.preSkippedCount()), op);
        }
        return Outcome.pending(t("apply.queued", "Queued %s settlement(s) on page %s (at most 1 per %s ticks; %s skipped). Results arrive in chat.",
                report.queuedCount(), report.page(), report.intervalTicks(), report.preSkippedCount()), op);
    }

    private static String layoutVersion(Context c) {
        var diag = impl(c).getHomelandDiagnostic();
        return Review.of(
                "territoryMode", diag.effectiveMode().name(),
                "layout", diag.profile().map(p -> Long.toString(p.layoutRevision())).orElse("0"),
                "kingdom", Long.toString(McaKingdomsApi.get(c.server()).revision()),
                "state", diag.pendingSpacing() + ":" + String.join(",", diag.pendingKingdoms())
        );
    }

    private static String reviewVersion(Context c) {
        var diag = impl(c).getHomelandDiagnostic();
        return Review.of(
                "page", c.text("page"),
                "territoryMode", diag.effectiveMode().name(),
                "layout", diag.profile().map(p -> Long.toString(p.layoutRevision())).orElse("0"),
                "kingdom", Long.toString(McaKingdomsApi.get(c.server()).revision())
        );
    }

    private static String joinIds(List<ResourceLocation> ids) {
        if (ids.isEmpty()) return "none";
        return ids.stream().map(ResourceLocation::toString).reduce((a, b) -> a + ", " + b).orElse("none");
    }
}
