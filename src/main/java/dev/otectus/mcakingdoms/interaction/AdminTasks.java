package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.command.AdminGovernanceService;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

/**
 * Operator-only Kingdom Hub tasks exposing audited governance inspection, conflict diagnostics,
 * settlement repair, and override recovery in Full and Standalone editions (op level >= 2 enforced server-side).
 */
final class AdminTasks {
    private AdminTasks() {
    }

    private static Component t(String key, String fallback, Object... args) {
        return tr("interaction.mcakingdoms.admin." + key, fallback, args);
    }

    private static void requireOperator(Context c) {
        Keyed.require(c.player != null && c.player.hasPermissions(2),
                "command.mcakingdoms.admin.error.operator_required",
                "Operator permission (level 2) is required for administrative governance actions.");
    }

    private static SettlementView settlementHereOrRefuse(Context c) {
        return McaKingdomsApi.get(c.server())
                .getSettlementAt(c.player.serverLevel(), c.player.blockPosition())
                .orElseThrow(() -> Keyed.refuse("command.mcakingdoms.admin.error.no_settlement_here",
                        "No settlement is recorded at your current position; pass a settlement name or UUID."));
    }

    static void init() {
        add(new Task("admin.inspect_here", "Administration", "Inspect authority here (Admin)",
                "Diagnose exact settlement, cultural kingdom, effective crown provider (MCA Capitals / Politics / Living Realms), and BUILD authority where you stand. Changes nothing.",
                true, false, List.of(), c -> "", c -> {
            requireOperator(c);
            SettlementView sv = settlementHereOrRefuse(c);
            return AdminGovernanceService.inspectAuthority(c.server(), sv, c.player, "BUILD")
                    .stream().map(line -> (Object) line).toList();
        }));

        add(new Task("admin.conflicts", "Administration", "List governance conflicts (Admin)",
                "Scan MCA Capitals mappings, Politics governments, and Living Realms for conflicts, quarantines, or stale bindings. Changes nothing.",
                true, false, List.of(), c -> "", c -> {
            requireOperator(c);
            List<String> conflicts = AdminGovernanceService.collectConflicts(c.server());
            if (conflicts.isEmpty()) {
                return List.of(t("conflicts.none", "No governance or authority conflicts detected."));
            }
            var out = new ArrayList<Object>();
            out.add(t("conflicts.header", "Detected %s governance/authority conflict(s):", conflicts.size()));
            conflicts.forEach(s -> out.add(Component.literal("• " + s)));
            return out;
        }));

        add(new Task("admin.overrides", "Administration", "List governance overrides (Admin)",
                "Show active persisted administrative governance overrides across Capitals and Living Realms. Changes nothing.",
                true, false, List.of(), c -> "", c -> {
            requireOperator(c);
            List<String> overrides = AdminGovernanceService.collectOverrides(c.server());
            if (overrides.isEmpty()) {
                return List.of(t("overrides.none", "No administrative governance overrides are currently active."));
            }
            var out = new ArrayList<Object>();
            out.add(t("overrides.header", "Active administrative governance overrides (%s):", overrides.size()));
            overrides.forEach(s -> out.add(Component.literal("• " + s)));
            return out;
        }));

        add(new Task("admin.repair_settlement", "Administration", "Reconcile settlement governance here (Admin)",
                "Re-synchronize MCA Capitals, Politics, Living Realms, Blueprint, and Native Warfare records for the settlement you stand in. Audited and preserves residents, treasury, and active works.",
                true, true, List.of(),
                c -> AdminGovernanceService.authorityStateRevision(c.server()),
                c -> {
            requireOperator(c);
            SettlementView sv = settlementHereOrRefuse(c);
            var out = AdminGovernanceService.repairSettlement(c.server(), c.player.getUUID(), c.player.getGameProfile().getName(), sv);
            return out.ok() ? Outcome.applied(out.message(), sv.id().toString()) : Outcome.refused(out.message(), "");
        }));

        add(new Task("admin.override_clear", "Administration", "Clear settlement admin override here (Admin)",
                "Remove persisted FORCE_NATIVE / ruler-pin administrative overrides on the settlement you stand in and re-synchronize live authority.",
                true, true, List.of(),
                c -> AdminGovernanceService.authorityStateRevision(c.server()),
                c -> {
            requireOperator(c);
            SettlementView sv = settlementHereOrRefuse(c);
            var out = AdminGovernanceService.clearOverride(c.server(), c.player.getUUID(), c.player.getGameProfile().getName(), false, sv, "");
            return out.ok() ? Outcome.applied(out.message(), sv.id().toString()) : Outcome.refused(out.message(), "");
        }));

        add(new Task("admin.sovereign_transfer", "Administration", "Transfer native settlement sovereign (Admin)",
                "Administratively assign an online player as the pinned native ruler of the settlement you stand in. Audited; preserves residents, treasury, and projects. (Use /kingdoms admin sovereign transfer for offline player names or UUIDs.)",
                true, true, List.of(pick("player", "New sovereign", AdminTasks::adminPlayerChoices)),
                c -> c.text("player") + "|" + AdminGovernanceService.authorityStateRevision(c.server()),
                c -> {
            requireOperator(c);
            SettlementView sv = settlementHereOrRefuse(c);
            var resolved = AdminGovernanceService.resolvePlayerIdentity(c.server(), c.text("player"), c.player)
                    .orElseThrow(() -> Keyed.refuse("command.mcakingdoms.admin.error.player_unknown",
                            "No online player, cached offline player, or valid UUID matched: %s", c.text("player")));
            var before = AdminGovernanceService.captureBeforeRollback(c.server(), "sovereign.transfer", sv.displayName(),
                    sv, sv.kingdomId().toString(), c.player.getGameProfile().getName());
            var out = AdminGovernanceService.transferSovereign(c.server(), c.player.getUUID(),
                    c.player.getGameProfile().getName(), false, sv, "", resolved.id(), resolved.name());
            if (out.ok()) AdminGovernanceService.commitRollbackSnapshot(c.server(), before);
            return out.ok() ? Outcome.applied(out.message(), sv.id().toString()) : Outcome.refused(out.message(), "");
        }));
    }

    private static List<Choice> adminPlayerChoices(Context c) {
        var out = new ArrayList<Choice>();
        for (var p : c.server().getPlayerList().getPlayers()) {
            out.add(Choice.of(p.getUUID().toString(), Component.literal(p.getGameProfile().getName())));
        }
        return out;
    }
}
