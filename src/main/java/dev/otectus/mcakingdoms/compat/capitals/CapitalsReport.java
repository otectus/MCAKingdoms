package dev.otectus.mcakingdoms.compat.capitals;

import dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.ReadStatus;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.Status;
import dev.otectus.mcakingdoms.interaction.ActionRegistry;
import dev.otectus.mcakingdoms.interaction.Names;
import dev.otectus.mcakingdoms.interaction.PlayerWords;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * The dry-run compatibility report (C3) for operators: verified provider snapshot status, each governing capital with
 * its exact UUID and live sovereign (player or NPC), the settlement and kingdom its village belongs to, lock and
 * quarantine reasons, rival impacts on acceptance, release eligibility for non-governing bindings, active admin
 * overrides, and upstream Capitals workflow guidance. Writes nothing.
 */
public final class CapitalsReport {
    private CapitalsReport() {
    }

    private static Component t(String key, String fallback, Object... args) {
        return ActionRegistry.tr("politics.mcakingdoms.capitals." + key, fallback, args);
    }

    public static List<Component> lines(MinecraftServer server) {
        var lines = new ArrayList<Component>();
        var bridge = CapitalsBridge.capabilities();
        var data = CapitalsSavedData.get(server);
        if (!bridge.readable()) {
            lines.add(bridge.availability() == CapitalsBridge.Availability.ABSENT
                    ? t("report.absent", "MCA Capitals is not installed; nothing to map.")
                    : t("report.unsupported", "MCA Capitals %s cannot be read (%s); every MCA: Kingdoms crown action stays read-only.", bridge.version(), bridge.diagnostic()));
            appendReleasableBindings(server, data, Set.of(), bridge.availability() == CapitalsBridge.Availability.ABSENT, lines);
            appendOverrides(server, data, lines);
            return lines;
        }
        var interop = CapitalsInterop.get(server);
        interop.refresh();
        var snap = interop.snapshot();
        if (snap.failedOrIncomplete()) {
            lines.add(t("report.degraded",
                    "MCA Capitals %s snapshot is %s (%s). Existing crown locks are kept fail-closed and automatic release is paused until a verified complete read succeeds.",
                    bridge.version(), snap.status().name(),
                    snap.diagnostic().isBlank() ? "provider read incomplete" : snap.diagnostic()));
            appendOverrides(server, data, lines);
            return lines;
        }
        var proposals = interop.proposals();
        lines.add(t("report.head", "MCA Capitals %s: %s governing capital(s) (verified snapshot, %s total record(s)). Nothing below has been changed; mappings follow this evidence at the next reconciliation.",
                bridge.version(), proposals.size(), snap.totalCount()));
        var politics = dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.get(server);
        Set<UUID> liveGoverningIds = new HashSet<>();
        Map<String, List<UUID>> rivalsByKingdom = new LinkedHashMap<>();
        for (var p : proposals) {
            liveGoverningIds.add(p.capital().id());
            p.settlement().ifPresent(s -> rivalsByKingdom.computeIfAbsent(s.kingdomId().toString(), k -> new ArrayList<>()).add(p.capital().id()));
        }
        for (var proposal : proposals) {
            var capital = proposal.capital();
            Component where = proposal.settlement().<Component>map(s -> t("report.where", "%s in %s", s.displayName(), Names.kingdomName(server, s.kingdomId().toString())))
                    .orElse(t("report.unrecognized", "a village MCA: Kingdoms has not recognized yet"));
            Component now = proposal.current().<Component>map(b -> ActionRegistry.enumLabel(b.status())).orElse(t("report.unmapped", "not mapped"));
            Component next = proposal.proposed() == null ? t("report.waiting", "waiting for the village to be recognized") : ActionRegistry.enumLabel(proposal.proposed());
            lines.add(t("report.capital", "Capital %s (MCA village %s, %s): %s. Mapping now: %s; evidence supports: %s — %s.",
                    capital.id().toString(), capital.villageId(), capital.dimension(), where, now, next, PlayerWords.component(proposal.reasonKey())));
            String sovName = capital.effectiveSovereignId() == null ? "" : capital.sovereignName(server);
            boolean playerSov = capital.effectivePlayerSovereign(server);
            Component sovLabel = capital.effectiveSovereignId() == null
                    ? t("report.sovereign_vacant", "vacant (interregnum)")
                    : t(playerSov ? "report.sovereign_player" : "report.sovereign_npc",
                    playerSov ? "%s (player)" : "%s (NPC)", sovName);
            lines.add(t("report.sovereign", "  Sovereign: %s · State: %s.", sovLabel, capital.state()));
            proposal.settlement().ifPresent(s -> politics.government(s.kingdomId().toString()).ifPresent(g ->
                    lines.add(t("report.conflict", "  %s already has an MCA: Kingdoms government; it is kept as history and its crown actions (founding, seat, leader, succession, house, elections, regency) stay in Capitals, while its civic offices and the live Capitals player sovereign's Kingdoms management (building, Living Realms, civic, and military) keep working.",
                            Names.kingdomName(server, g.kingdom())))));
            if (proposal.proposed() == Status.QUARANTINED) {
                List<UUID> rivals = proposal.settlement()
                        .map(s -> rivalsByKingdom.getOrDefault(s.kingdomId().toString(), List.of()).stream().filter(id -> !id.equals(capital.id())).toList())
                        .orElse(List.of());
                String rivalSummary = rivals.isEmpty() ? "none" : String.join(", ", rivals.stream().map(UUID::toString).toList());
                lines.add(t("report.quarantine_detail",
                        "  Locked (quarantined): run /kingdoms capitals accept %s to adopt this capital (quarantines rival(s): %s).",
                        capital.id().toString(), rivalSummary));
            }
        }
        if (proposals.isEmpty()) {
            lines.add(t("report.none", "No capital is governing now; every kingdom without an earlier mapping is governed by MCA: Kingdoms."));
        } else {
            lines.add(t("report.upstream_guide",
                    "  To change an external crown lawfully, use MCA Capitals' own in-game Royal Charter, succession, or abdication workflow; Kingdoms never mutates Capitals saves."));
        }
        appendReleasableBindings(server, data, liveGoverningIds, snap.status() == ReadStatus.ABSENT || snap.trustworthy(), lines);
        appendOverrides(server, data, lines);
        return lines;
    }

    private static void appendReleasableBindings(MinecraftServer server, CapitalsSavedData data,
                                                 Set<UUID> liveGoverningIds, boolean releaseAllowed, List<Component> lines) {
        for (var b : data.bindings().values()) {
            if (b.status() == Status.RELEASED || liveGoverningIds.contains(b.capital())) continue;
            if (releaseAllowed) {
                lines.add(t("report.releasable",
                        "  Non-governing binding %s (%s, %s): crown remains locked until /kingdoms capitals release %s returns crown control to MCA: Kingdoms.",
                        b.capital().toString(), Names.kingdomName(server, b.kingdom()), ActionRegistry.enumLabel(b.status()), b.capital().toString()));
            } else {
                lines.add(t("report.locked_unverified",
                        "  Binding %s (%s, %s): kept locked while MCA Capitals cannot be verified.",
                        b.capital().toString(), Names.kingdomName(server, b.kingdom()), ActionRegistry.enumLabel(b.status())));
            }
        }
    }

    private static void appendOverrides(MinecraftServer server, CapitalsSavedData data, List<Component> lines) {
        if (data.kingdomOverrides().isEmpty() && data.settlementOverrides().isEmpty()) return;
        for (var ov : data.kingdomOverrides().values()) {
            lines.add(t("report.override_kingdom", "  Admin override (%s): %s -> %s (by %s).",
                    ov.mode().name(), Names.kingdomName(server, ov.scopeKey()),
                    ov.pinnedCapital() == null ? "native" : ov.pinnedCapital().toString(),
                    ov.operatorName().isBlank() ? "operator" : ov.operatorName()));
        }
        for (var entry : data.settlementOverrides().entrySet()) {
            var ov = entry.getValue();
            lines.add(t("report.override_settlement", "  Admin override (%s): settlement %s -> native (by %s).",
                    ov.mode().name(), Names.settlement(server, entry.getKey()),
                    ov.operatorName().isBlank() ? "operator" : ov.operatorName()));
        }
    }
}
