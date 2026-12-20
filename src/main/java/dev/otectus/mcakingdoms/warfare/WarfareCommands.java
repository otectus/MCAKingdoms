package dev.otectus.mcakingdoms.warfare;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.otectus.mcakingdoms.warfare.compat.CompanionHealthService;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.FieldOrderService;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import dev.otectus.mcakingdoms.warfare.service.WarfareMigrationService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;

public final class WarfareCommands {
    private WarfareCommands() { }
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("warfare");
        root.then(Commands.literal("lease").requires(source -> source.hasPermission(2))
                .then(Commands.argument("resident", net.minecraft.commands.arguments.EntityArgument.entity())
                .then(Commands.argument("company", UuidArgument.uuid())
                .then(Commands.argument("role", ResourceLocationArgument.id()).executes(c -> run(c, () -> {
                    var server = c.getSource().getServer();
                    var person = net.minecraft.commands.arguments.EntityArgument.getEntity(c, "resident");
                    var company = WarfareStateData.get(server).current().companies.get(UuidArgument.getUuid(c, "company"));
                    String role = ResourceLocationArgument.getId(c, "role").toString();
                    if (!WarfareConfig.enabled() || company == null || !(person instanceof net.minecraft.world.entity.npc.Villager v)
                            || !RoleCatalog.profile(role, 1).id().equals(role)) throw new IllegalArgumentException("Invalid company, resident or role.");
                    var result = dev.otectus.mcakingdoms.warfare.service.ResidentServiceBridge.leaseResident(
                            server, v, company.homeSettlementId(), company.id(), role);
                    if (!result.ok()) throw new IllegalArgumentException(result.fallbackMessage());
                    return "Leased " + result.value().displayName() + " to " + company.name();
                }))))));
        root.then(Commands.literal("dismiss").requires(source -> source.hasPermission(2))
                .then(Commands.argument("resident", UuidArgument.uuid()).executes(c -> run(c, () -> {
                    if (!dev.otectus.mcakingdoms.warfare.service.ResidentServiceBridge.releaseResident(
                            c.getSource().getServer(), UuidArgument.getUuid(c, "resident")))
                        throw new IllegalArgumentException("No active lease could be released.");
                    return "Resident released from service.";
                }))));
        root.then(Commands.literal("here").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            WarfareRuntime.get(player.getServer()).here(player).forEach(line -> player.sendSystemMessage(dev.otectus.mcakingdoms.interaction.Keyed.component(line)));
            return "Campaigns and accords use /kingdoms warfare. Temporary orders use /kingdoms mobilization; civilian work uses /kingdoms contract.";
        })));
        root.then(Commands.literal("inspect").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("settlement","settlement").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            WarfareRuntime.get(player.getServer()).view(player, dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"settlement","settlement"))
                    .forEach(line -> player.sendSystemMessage(dev.otectus.mcakingdoms.interaction.Keyed.component(line)));
            return "Control history inspection complete.";
        }))));
        root.then(Commands.literal("map_here").requires(s -> s.hasPermission(2))
                .then(Commands.argument("kingdom", ResourceLocationArgument.id()).executes(c -> run(c, () ->
                        WarfareRuntime.get(c.getSource().getServer()).mapHere(c.getSource().getPlayerOrException(), ResourceLocationArgument.getId(c, "kingdom"))))));
        root.then(Commands.literal("bind_here").requires(s -> s.hasPermission(2))
                .then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("settlement","settlement").executes(c -> run(c, () ->
                        WarfareRuntime.get(c.getSource().getServer()).bindHere(c.getSource().getPlayerOrException(), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"settlement","settlement"))))));
        root.then(Commands.literal("retire").requires(s -> s.hasPermission(2)).then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("settlement","settlement")
                .then(Commands.argument("revision", com.mojang.brigadier.arguments.LongArgumentType.longArg(0)).executes(c -> run(c, () ->
                        WarfareRuntime.get(c.getSource().getServer()).retire(c.getSource().getPlayerOrException(), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"settlement","settlement"),
                                com.mojang.brigadier.arguments.LongArgumentType.getLong(c, "revision")))))));
        root.then(Commands.literal("campaigns").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("settlement","settlement").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            CampaignService.get(player.getServer()).page(player, dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"settlement","settlement")).forEach(s -> player.sendSystemMessage(dev.otectus.mcakingdoms.interaction.Keyed.component(s)));
            return "Political campaign and settlement decisions.";
        }))));
        var declare = Commands.literal("declare");
        for (CampaignState.Goal goal : CampaignState.Goal.values())
            declare.then(Commands.literal(goal.name().toLowerCase(java.util.Locale.ROOT))
                    .then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("settlement","settlement").then(Commands.argument("revision", com.mojang.brigadier.arguments.LongArgumentType.longArg(0))
                            .then(Commands.argument("reason", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(c -> run(c, () ->
                                    CampaignService.get(c.getSource().getServer()).declare(c.getSource().getPlayerOrException(), java.util.UUID.randomUUID(),
                                            com.mojang.brigadier.arguments.LongArgumentType.getLong(c,"revision"), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"settlement","settlement"), goal,
                                            com.mojang.brigadier.arguments.StringArgumentType.getString(c,"reason"))))))));
        root.then(declare);
        root.then(Commands.literal("retry_campaign").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("campaign","campaign").executes(c -> run(c, () ->
                CampaignService.get(c.getSource().getServer()).applyDeclaration(c.getSource().getPlayerOrException(), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"campaign","campaign"))))));
        root.then(Commands.literal("withdraw").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("campaign","campaign").executes(c -> run(c, () ->
                CampaignService.get(c.getSource().getServer()).withdraw(c.getSource().getPlayerOrException(), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"campaign","campaign"))))));
        var accord = Commands.literal("accord");
        for (CampaignState.Sovereignty status : CampaignState.Sovereignty.values())
            accord.then(Commands.literal(status.name().toLowerCase(java.util.Locale.ROOT)).then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("settlement","settlement")
                    .then(Commands.argument("counterpart", com.mojang.brigadier.arguments.StringArgumentType.word())
                            .then(Commands.argument("kingdom", ResourceLocationArgument.id()).then(Commands.argument("revision", com.mojang.brigadier.arguments.LongArgumentType.longArg(0))
                                    .then(Commands.argument("terms", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(c -> run(c, () ->
                                            CampaignService.get(c.getSource().getServer()).propose(c.getSource().getPlayerOrException(), java.util.UUID.randomUUID(),
                                                    com.mojang.brigadier.arguments.LongArgumentType.getLong(c,"revision"), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"settlement","settlement"),
                                                    com.mojang.brigadier.arguments.StringArgumentType.getString(c,"counterpart"), CampaignState.Relation.NEUTRAL,
                                                    status, ResourceLocationArgument.getId(c,"kingdom").toString(), com.mojang.brigadier.arguments.StringArgumentType.getString(c,"terms"))))))))));
        accord.then(Commands.literal("sign").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("accord","accord")
                .then(Commands.argument("revision", com.mojang.brigadier.arguments.LongArgumentType.longArg(0)).executes(c -> run(c, () ->
                        CampaignService.get(c.getSource().getServer()).sign(c.getSource().getPlayerOrException(), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"accord","accord"),
                                com.mojang.brigadier.arguments.LongArgumentType.getLong(c,"revision")))))));
        accord.then(Commands.literal("apply").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("accord","accord").executes(c -> run(c, () ->
                CampaignService.get(c.getSource().getServer()).applyAccord(c.getSource().getPlayerOrException(), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"accord","accord"))))));
        accord.then(Commands.literal("reject").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("accord","accord")
                .then(Commands.argument("revision", com.mojang.brigadier.arguments.LongArgumentType.longArg(0)).executes(c -> run(c, () ->
                        CampaignService.get(c.getSource().getServer()).reject(c.getSource().getPlayerOrException(), dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"accord","accord"),
                                com.mojang.brigadier.arguments.LongArgumentType.getLong(c,"revision")))))));
        root.then(accord);

        // Native Warfare 0.5.0 player parity subcommands
        root.then(Commands.literal("polities").executes(c -> run(c, () -> {
            var state = WarfareStateData.get(c.getSource().getServer()).current();
            return "Native polities: " + state.polities.size() + ", active wars: "
                    + state.wars.values().stream().filter(w -> w.phase() != DiplomacyModel.WarPhase.CLOSED).count()
                    + ", revision: " + state.revision;
        })));
        root.then(Commands.literal("companies").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            var state = WarfareStateData.get(player.getServer()).current();
            long owned = state.companies.values().stream()
                    .filter(comp -> player.hasPermissions(2) || player.getUUID().equals(comp.commanderId())).count();
            return "Authorized field companies: " + owned + " of " + state.companies.size();
        })));
        root.then(Commands.literal("career").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            var car = WarfareStateData.get(player.getServer()).current().careers.get(player.getUUID());
            return car == null ? "Not currently enlisted in native service."
                    : "Rank " + car.rank().name() + ", merit " + car.meritPoints()
                    + ", active=" + car.activeDuty() + ", borrowedGear=" + car.borrowedEquipmentOutstanding();
        })));
        root.then(Commands.literal("companions").executes(c -> run(c, () -> {
            var rows = CompanionHealthService.auditAll(c.getSource().getServer());
            long active = rows.stream().filter(r -> r.status() == CompanionHealthService.HealthStatus.ACTIVE).count();
            long refused = rows.stream().filter(r -> r.status() == CompanionHealthService.HealthStatus.REFUSED_UNSUPPORTED).count();
            return "Companion bridges audited: " + rows.size() + " (active=" + active + ", refused=" + refused + ")";
        })));

        // Audited operator inspection & repair commands (§12, M6)
        root.then(Commands.literal("trace").requires(s -> s.hasPermission(2))
                .then(Commands.argument("polity", UuidArgument.uuid()).executes(c -> run(c, () -> {
                    UUID pid = UuidArgument.getUuid(c, "polity");
                    var trace = WarfareStateData.get(c.getSource().getServer()).current().plannerTraces.get(pid);
                    return trace == null ? "No planner trace recorded for " + pid
                            : "Chosen=" + trace.chosenAction().name() + " utility=" + Math.round(trace.chosenUtility())
                            + " lead=" + trace.consecutiveOffensiveLead() + " dayTick=" + trace.simTick();
                }))));
        root.then(Commands.literal("pause").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var data = WarfareStateData.get(c.getSource().getServer());
            if (!data.writable()) return "Store is read-only.";
            WarfareState next = data.snapshot();
            next.clock.setPaused(true);
            next.revision = Math.addExact(next.revision, 1L);
            data.commit(c.getSource().getServer(), next);
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.paused",
                    "Warfare simulation paused at tick %s.", next.clock.simTick());
        })));
        root.then(Commands.literal("resume").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var data = WarfareStateData.get(c.getSource().getServer());
            if (!data.writable()) return "Store is read-only.";
            WarfareState next = data.snapshot();
            next.clock.setPaused(false);
            next.revision = Math.addExact(next.revision, 1L);
            data.commit(c.getSource().getServer(), next);
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.resumed",
                    "Warfare simulation resumed at tick %s.", next.clock.simTick());
        })));
        root.then(Commands.literal("step").requires(s -> s.hasPermission(2))
                .then(Commands.argument("ticks", IntegerArgumentType.integer(1, 72000)).executes(c -> run(c, () -> {
                    int ticks = IntegerArgumentType.getInteger(c, "ticks");
                    var data = WarfareStateData.get(c.getSource().getServer());
                    if (!data.writable()) return "Store is read-only.";
                    WarfareState next = data.snapshot();
                    next.clock.step(ticks);
                    DiplomacyEngine.tickDiplomacy(next);
                    next.revision = Math.addExact(next.revision, 1L);
                    data.commit(c.getSource().getServer(), next);
                    return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.stepped",
                            "Stepped warfare simulation by %s ticks to simTick %s.", ticks, next.clock.simTick());
                }))));
        root.then(Commands.literal("migrate").requires(s -> s.hasPermission(2))
                .then(Commands.literal("preview").executes(c -> run(c, () -> {
                    var rep = WarfareMigrationService.previewMigration(c.getSource().getServer());
                    return "Migration preview: writable=" + rep.writableTarget()
                            + ", pendingNew=" + rep.newlyImported()
                            + ", alreadyImported=" + rep.alreadyImported();
                })))
                .then(Commands.literal("apply")
                        .then(Commands.argument("revision", LongArgumentType.longArg(0))
                                .then(Commands.argument("reason", StringArgumentType.greedyString()).executes(c -> run(c, () -> {
                                    long rev = LongArgumentType.getLong(c, "revision");
                                    String reason = StringArgumentType.getString(c, "reason");
                                    var rep = WarfareMigrationService.applyMigration(c.getSource().getServer(), rev, reason);
                                    return "Migration applied: newlyImported=" + rep.newlyImported()
                                            + ", alreadyImported=" + rep.alreadyImported()
                                            + ", rev=" + rep.resultingRevision();
                                }))))));
        root.then(Commands.literal("orphans").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var s = WarfareStateData.get(c.getSource().getServer()).current();
            long brokenSites = s.sites.values().stream().filter(site -> !site.physicalMarkerPresent()).count();
            long danglingOrders = s.fieldOrders.values().stream().filter(o -> !s.companies.containsKey(o.companyId())).count();
            return "Orphan audit: relocatedSites=" + brokenSites + ", danglingOrders=" + danglingOrders;
        })));
        root.then(Commands.literal("tickets").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var s = WarfareStateData.get(c.getSource().getServer()).current();
            long activeEdits = s.worldEdits.values().stream().filter(w -> !w.restored()).count();
            long activeJournals = s.journal.values().stream().filter(j -> j.stage() != WarfareState.JournalStage.FINALIZED).count();
            return "Ticket/journal audit: activeWorldEdits=" + activeEdits + ", openJournals=" + activeJournals;
        })));
        root.then(Commands.literal("validate").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var data = WarfareStateData.get(c.getSource().getServer());
            data.snapshot().validate();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.validated",
                    "Warfare store validated cleanly (writable=%s, rev=%s).", data.writable(), data.current().revision);
        })));
        root.then(Commands.literal("export-report").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var s = WarfareStateData.get(c.getSource().getServer()).current();
            return "Report[rev=" + s.revision + ",tick=" + s.clock.simTick()
                    + ",polities=" + s.polities.size() + ",wars=" + s.wars.size()
                    + ",sieges=" + s.sieges.size() + ",history=" + s.history.size() + "]";
        })));
        root.then(Commands.literal("return-stuck").requires(s -> s.hasPermission(2))
                .then(Commands.argument("revision", LongArgumentType.longArg(0))
                        .then(Commands.argument("reason", StringArgumentType.greedyString()).executes(c -> run(c, () -> {
                            long rev = LongArgumentType.getLong(c, "revision");
                            String reason = StringArgumentType.getString(c, "reason");
                            var srv = c.getSource().getServer();
                            var data = WarfareStateData.get(srv);
                            if (rev != data.current().revision) {
                                throw new IllegalArgumentException("warfare.mcakingdoms.command.revision_mismatch");
                            }
                            WarfareState next = data.snapshot();
                            int resetCount = 0;
                            for (var entry : next.convoys.entrySet()) {
                                if (entry.getValue().state() == LogisticsModel.ConvoyState.IN_TRANSIT
                                        && next.clock.simTick() > entry.getValue().etaTick() + 12000L) {
                                    SupplyEngine.deliverConvoy(next, entry.getKey(), "op_return_stuck:" + entry.getKey());
                                    resetCount++;
                                }
                            }
                            next.revision = Math.addExact(next.revision, 1L);
                            next.recordReceipt(new WarfareState.MutationReceipt(
                                    UUID.randomUUID(), new UUID(0L, 0L), "op_return_stuck", true,
                                    String.valueOf(resetCount), reason.isBlank() ? "repair" : reason,
                                    next.clock.simTick(), next.revision));
                            data.commit(srv, next);
                            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.stuck_returned",
                                    "Audited return-stuck resolved %s overdue entries at rev %s.", resetCount, next.revision);
                        })))));
        root.then(Commands.literal("reconcile").requires(s -> s.hasPermission(2))
                .then(Commands.argument("revision", LongArgumentType.longArg(0))
                        .then(Commands.argument("reason", StringArgumentType.greedyString()).executes(c -> run(c, () -> {
                            long rev = LongArgumentType.getLong(c, "revision");
                            String reason = StringArgumentType.getString(c, "reason");
                            var srv = c.getSource().getServer();
                            var data = WarfareStateData.get(srv);
                            if (rev != data.current().revision) {
                                throw new IllegalArgumentException("warfare.mcakingdoms.command.revision_mismatch");
                            }
                            WarfareState next = data.snapshot();
                            next.validate();
                            next.revision = Math.addExact(next.revision, 1L);
                            next.recordReceipt(new WarfareState.MutationReceipt(
                                    UUID.randomUUID(), new UUID(0L, 0L), "op_reconcile", true,
                                    "validated", reason.isBlank() ? "reconcile" : reason,
                                    next.clock.simTick(), next.revision));
                            data.commit(srv, next);
                            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.reconciled",
                                    "Audited reconcile committed cleanly at rev %s.", next.revision);
                        })))));

        event.getDispatcher().register(Commands.literal("kingdoms").then(root));
    }
    private interface Operation { String run() throws com.mojang.brigadier.exceptions.CommandSyntaxException; }
    private static int run(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> context, Operation operation)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        try {
            String result = operation.run(); context.getSource().sendSuccess(() -> dev.otectus.mcakingdoms.interaction.Keyed.component(result), false); return 1;
        } catch (IllegalArgumentException failure) {
            context.getSource().sendFailure(dev.otectus.mcakingdoms.interaction.Keyed.component(failure)); return 0;
        }
    }
}
