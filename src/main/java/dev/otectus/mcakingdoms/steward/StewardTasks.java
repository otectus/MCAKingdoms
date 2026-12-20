package dev.otectus.mcakingdoms.steward;

import dev.otectus.mcakingdoms.interaction.ActionRegistry;
import dev.otectus.mcakingdoms.interaction.InteractionTasks;
import net.minecraft.network.chat.Component;

import java.util.*;

import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

/**
 * Kingdom Tasks adapters for the Steward briefing, non-binding deferral, and guidance preferences (S1).
 */
public final class StewardTasks {
    private StewardTasks() {
    }

    public static void init() {
        add(new Task("steward.briefing", "Government", "Hear the steward's report",
                "Reads your steward's or council clerk's briefing and links directly to the recommended review. Nothing is decided or spent until you act.",
                false, false, List.of(),
                c -> {
                    UUID sid = resolveTargetSettlement(c);
                    return sid + ":" + StewardSavedData.get(c.server()).revision();
                },
                c -> {
                    UUID sid = resolveTargetSettlement(c);
                    if (sid == null) {
                        return List.of(Component.translatableWithFallback("steward.mcakingdoms.briefing.no_scope",
                                "You have no active leadership or regency briefing to review here."));
                    }
                    var b = StewardService.assembleBriefing(c.server(), c.player, sid, true);
                    if (!b.active()) {
                        return List.of(b.greeting(), b.reason());
                    }
                    List<Component> lines = new ArrayList<>();
                    lines.add(b.greeting());
                    lines.add(b.reason());
                    if (!b.consequenceLine().getString().isBlank()) lines.add(b.consequenceLine());
                    lines.add(Component.translatableWithFallback("steward.mcakingdoms.briefing.recommended",
                            "Recommended next step: %s", b.recommendationLabel()));
                    for (int i = 0; i < b.otherBusiness().size(); i++) {
                        lines.add(Component.translatableWithFallback("steward.mcakingdoms.briefing.other_line",
                                "Other business (%s): %s", i + 1, b.otherBusiness().get(i).label()));
                    }
                    return Outcome.of(Outcome.State.READ, InteractionTasks.lines(lines), sid.toString())
                            .then(b.recommendationTask(), b.recommendationPrefill());
                }));

        add(new Task("steward.defer", "Government", "Leave the steward's briefing for now",
                "Sets the steward's current greeting aside without deciding, spending, or declaring anything. The same briefing stays available in your Journal.",
                false, false, List.of(),
                c -> "defer:" + StewardSavedData.get(c.server()).revision(),
                c -> {
                    UUID sid = resolveTargetSettlement(c);
                    String bodyKey = sid == null ? ""
                            : StewardService.bodyKey(dev.otectus.mcakingdoms.politics.AuthorityResolver.resolve(c.server(), c.player, sid));
                    boolean changed = StewardService.defer(c.server(), c.player, bodyKey, StewardService.DEFAULT_REMINDER_TICKS);
                    return changed
                            ? Component.translatableWithFallback("steward.mcakingdoms.defer.done",
                                    "Your steward steps back for now. Nothing changed; reopen the briefing anytime from Journal.")
                            : Component.translatableWithFallback("steward.mcakingdoms.defer.none",
                                    "No pending steward greeting needed deferral right now.");
                }));

        add(new Task("steward.preferences", "Government", "Steward guidance mode",
                "Choose whether stewards approach in person when nearby, deliver council letters silently to your Journal, or wait until you check Journal yourself.",
                false, true,
                List.of(pick("mode", "Guidance mode", c -> List.of(
                        Choice.of("IN_PERSON",
                                Component.translatableWithFallback("steward.mcakingdoms.mode.in_person", "Approach in person"),
                                Component.translatableWithFallback("steward.mcakingdoms.mode.in_person.detail", "Eligible adult NPC stewards walk over during safe daytime; falls back to letters when unreachable.")),
                        Choice.of("LETTERS_ONLY",
                                Component.translatableWithFallback("steward.mcakingdoms.mode.letters_only", "Letters only"),
                                Component.translatableWithFallback("steward.mcakingdoms.mode.letters_only.detail", "Deliver leadership briefings directly as council letters in your Journal.")),
                        Choice.of("QUIET",
                                Component.translatableWithFallback("steward.mcakingdoms.mode.quiet", "Quiet (manual Journal only)"),
                                Component.translatableWithFallback("steward.mcakingdoms.mode.quiet.detail", "No unsolicited approaches or prompts; manual access in Journal and Index stays open."))))),
                c -> c.text("mode") + ":" + StewardSavedData.get(c.server()).guidance(c.player.getUUID()),
                c -> {
                    StewardSavedData.GuidanceMode mode = StewardSavedData.GuidanceMode.valueOf(c.text("mode"));
                    StewardService.setGuidance(c.server(), c.player.getUUID(), mode);
                    return Outcome.applied(Component.translatableWithFallback("steward.mcakingdoms.mode.saved",
                            "Updated Steward guidance preference to %s.", c.choice("mode").shown()), mode.name());
                }));
    }

    private static UUID resolveTargetSettlement(ActionRegistry.Context c) {
        String raw = c.text("settlement");
        if (!raw.isBlank()) {
            try { return UUID.fromString(raw); } catch (IllegalArgumentException ignored) { }
        }
        return StewardService.defaultSettlementForViewer(c.server(), c.player).orElse(null);
    }
}
