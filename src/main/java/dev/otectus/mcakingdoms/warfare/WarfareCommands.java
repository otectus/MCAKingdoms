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
                            || !RoleCatalog.profile(role, 1).id().equals(role)) throw dev.otectus.mcakingdoms.interaction.Keyed.refuse(
                                    "warfare.mcakingdoms.command.invalid_lease", "Invalid company, resident or role.");
                    var result = dev.otectus.mcakingdoms.warfare.service.ResidentServiceBridge.leaseResident(
                            server, v, company.homeSettlementId(), company.id(), role);
                    if (!result.ok()) throw result.reasonKey().isEmpty()
                            ? new IllegalArgumentException(result.fallbackMessage())
                            : dev.otectus.mcakingdoms.interaction.Keyed.refuse(result.reasonKey(), result.fallbackMessage());
                    return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.leased",
                            "Leased %s to %s", result.value().displayName(), company.name());
                }))))));
        root.then(Commands.literal("dismiss").requires(source -> source.hasPermission(2))
                .then(Commands.argument("resident", UuidArgument.uuid()).executes(c -> run(c, () -> {
                    if (!dev.otectus.mcakingdoms.warfare.service.ResidentServiceBridge.releaseResident(
                            c.getSource().getServer(), UuidArgument.getUuid(c, "resident")))
                        throw dev.otectus.mcakingdoms.interaction.Keyed.refuse(
                                "warfare.mcakingdoms.command.no_lease", "No active lease could be released.");
                    return dev.otectus.mcakingdoms.interaction.Keyed.text(
                            "warfare.mcakingdoms.command.released", "Resident released from service.");
                }))));
        root.then(Commands.literal("here").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            WarfareRuntime.get(player.getServer()).here(player).forEach(line -> player.sendSystemMessage(dev.otectus.mcakingdoms.interaction.Keyed.component(line)));
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.here_footer",
                    "Campaigns and accords use /kingdoms warfare. Temporary orders use /kingdoms mobilization; civilian work uses /kingdoms contract.");
        })));
        root.then(Commands.literal("room").executes(c -> run(c, () -> {
            var src = c.getSource();
            var server = src.getServer();
            if (src.getEntity() instanceof net.minecraft.server.level.ServerPlayer sp) {
                var here = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server)
                        .getSettlementAt(sp.serverLevel(), sp.blockPosition());
                String sid = here.map(s -> s.id().toString()).orElse("");
                String sName = here.map(s -> s.displayName()).orElse("");
                dev.otectus.mcakingdoms.interaction.InteractionNetwork.openTask(sp, "__war_room__", sName, sid);
                return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.room_opened",
                        "Opening the War Room%s.", sName.isBlank() ? "" : " for " + sName);
            }
            var state = WarfareStateData.get(server).current();
            long activeWars = state.wars.values().stream()
                    .filter(w -> w.phase() != DiplomacyModel.WarPhase.CLOSED).count();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.room_console",
                    "War Room summary: %s polities, %s active wars, %s companies.",
                    state.polities.size(), activeWars, state.companies.size());
        })));
        root.then(Commands.literal("repair").requires(s -> s.hasPermission(3))
                .then(Commands.argument("id", UuidArgument.uuid())
                        .executes(c -> run(c, () -> repairOperation(c.getSource().getServer(), UuidArgument.getUuid(c, "id"), false)))
                        .then(Commands.literal("confirm")
                                .executes(c -> run(c, () -> repairOperation(c.getSource().getServer(), UuidArgument.getUuid(c, "id"), true))))));
        root.then(Commands.literal("inspect").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("settlement","settlement").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            WarfareRuntime.get(player.getServer()).view(player, dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"settlement","settlement"))
                    .forEach(line -> player.sendSystemMessage(dev.otectus.mcakingdoms.interaction.Keyed.component(line)));
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.inspect_complete",
                    "Control history inspection complete.");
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
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.campaigns_footer",
                    "Political campaign and settlement decisions.");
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
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.polities",
                    "Native polities: %s, active wars: %s, revision: %s",
                    state.polities.size(),
                    state.wars.values().stream().filter(w -> w.phase() != DiplomacyModel.WarPhase.CLOSED).count(),
                    state.revision);
        })));
        root.then(Commands.literal("companies").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            var state = WarfareStateData.get(player.getServer()).current();
            long owned = state.companies.values().stream()
                    .filter(comp -> player.hasPermissions(2) || player.getUUID().equals(comp.commanderId())).count();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.companies",
                    "Authorized field companies: %s of %s", owned, state.companies.size());
        })));
        root.then(Commands.literal("career").executes(c -> run(c, () -> {
            var player = c.getSource().getPlayerOrException();
            var car = WarfareStateData.get(player.getServer()).current().careers.get(player.getUUID());
            return car == null
                    ? dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.career_none",
                            "Not currently enlisted in native service.")
                    : dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.career",
                            "Rank %s, merit %s, active=%s, borrowedGear=%s",
                            car.rank().name(), car.meritPoints(), car.activeDuty(), car.borrowedEquipmentOutstanding());
        })));
        root.then(Commands.literal("companions").executes(c -> run(c, () -> {
            var rows = CompanionHealthService.auditAll(c.getSource().getServer());
            long active = rows.stream().filter(r -> r.status() == CompanionHealthService.HealthStatus.ACTIVE).count();
            long refused = rows.stream().filter(r -> r.status() == CompanionHealthService.HealthStatus.REFUSED_UNSUPPORTED).count();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.companions",
                    "Companion bridges audited: %s (active=%s, refused=%s)", rows.size(), active, refused);
        })));

        // Audited operator inspection & repair commands (§12, M6)
        root.then(Commands.literal("trace").requires(s -> s.hasPermission(2))
                .then(Commands.argument("polity", UuidArgument.uuid()).executes(c -> run(c, () -> {
                    UUID pid = UuidArgument.getUuid(c, "polity");
                    var trace = WarfareStateData.get(c.getSource().getServer()).current().plannerTraces.get(pid);
                    return trace == null
                            ? dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.trace_none",
                                    "No planner trace recorded for %s", pid.toString())
                            : dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.trace",
                                    "Chosen=%s utility=%s lead=%s dayTick=%s",
                                    trace.chosenAction().name(), Math.round(trace.chosenUtility()),
                                    trace.consecutiveOffensiveLead(), trace.simTick());
                }))));
        root.then(Commands.literal("pause").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var data = WarfareStateData.get(c.getSource().getServer());
            if (!data.writable()) return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.store_readonly", "Store is read-only.");
            WarfareState next = data.snapshot();
            next.clock.setPaused(true);
            next.revision = Math.addExact(next.revision, 1L);
            data.commit(c.getSource().getServer(), next);
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.paused",
                    "Warfare simulation paused at tick %s.", next.clock.simTick());
        })));
        root.then(Commands.literal("resume").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var data = WarfareStateData.get(c.getSource().getServer());
            if (!data.writable()) return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.store_readonly", "Store is read-only.");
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
                    if (!data.writable()) return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.store_readonly", "Store is read-only.");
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
                    return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.migrate_preview",
                            "Migration preview: writable=%s, pendingNew=%s, alreadyImported=%s",
                            rep.writableTarget(), rep.newlyImported(), rep.alreadyImported());
                })))
                .then(Commands.literal("apply")
                        .then(Commands.argument("revision", LongArgumentType.longArg(0))
                                .then(Commands.argument("reason", StringArgumentType.greedyString()).executes(c -> run(c, () -> {
                                    long rev = LongArgumentType.getLong(c, "revision");
                                    String reason = StringArgumentType.getString(c, "reason");
                                    var rep = WarfareMigrationService.applyMigration(c.getSource().getServer(), rev, reason);
                                    return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.migrate_applied",
                                            "Migration applied: newlyImported=%s, alreadyImported=%s, rev=%s",
                                            rep.newlyImported(), rep.alreadyImported(), rep.resultingRevision());
                                }))))));
        root.then(Commands.literal("orphans").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var s = WarfareStateData.get(c.getSource().getServer()).current();
            long brokenSites = s.sites.values().stream().filter(site -> !site.physicalMarkerPresent()).count();
            long danglingOrders = s.fieldOrders.values().stream().filter(o -> !s.companies.containsKey(o.companyId())).count();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.orphans",
                    "Orphan audit: relocatedSites=%s, danglingOrders=%s", brokenSites, danglingOrders);
        })));
        root.then(Commands.literal("tickets").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var s = WarfareStateData.get(c.getSource().getServer()).current();
            long activeEdits = s.worldEdits.values().stream().filter(w -> !w.restored()).count();
            long activeJournals = s.journal.values().stream().filter(j -> j.stage() != WarfareState.JournalStage.FINALIZED).count();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.tickets",
                    "Ticket/journal audit: activeWorldEdits=%s, openJournals=%s", activeEdits, activeJournals);
        })));
        root.then(Commands.literal("validate").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var data = WarfareStateData.get(c.getSource().getServer());
            data.snapshot().validate();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.validated",
                    "Warfare store validated cleanly (writable=%s, rev=%s).", data.writable(), data.current().revision);
        })));
        root.then(Commands.literal("export-report").requires(s -> s.hasPermission(2)).executes(c -> run(c, () -> {
            var s = WarfareStateData.get(c.getSource().getServer()).current();
            return dev.otectus.mcakingdoms.interaction.Keyed.text("warfare.mcakingdoms.command.export_report",
                    "Report[rev=%s,tick=%s,polities=%s,wars=%s,sieges=%s,history=%s]",
                    s.revision, s.clock.simTick(), s.polities.size(), s.wars.size(), s.sieges.size(), s.history.size());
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
    private static String repairOperation(net.minecraft.server.MinecraftServer server, UUID operationId, boolean confirm) {
        var data = WarfareStateData.get(server);
        WarfareState cur = data.current();
        OperationModel.Operation op = cur.operations.get(operationId);
        if (op == null) {
            throw dev.otectus.mcakingdoms.interaction.Keyed.refuse(
                    "warfare.mcakingdoms.command.repair_missing",
                    "No warfare operation with id %s exists.", operationId.toString());
        }
        boolean ended = op.stage() == OperationModel.Stage.DONE || op.stage() == OperationModel.Stage.RECALLED;
        boolean warMissing = op.warId() == null || !cur.wars.containsKey(op.warId())
                || cur.wars.get(op.warId()).phase() == DiplomacyModel.WarPhase.CLOSED;
        boolean companiesMissing = op.companyIds().isEmpty()
                || op.companyIds().stream().noneMatch(cur.companies::containsKey);
        boolean invalid = !ended && (warMissing || companiesMissing);
        if (!invalid) {
            return dev.otectus.mcakingdoms.interaction.Keyed.text(
                    "warfare.mcakingdoms.command.repair_valid",
                    "Operation %s is valid (%s) and will not be altered.", operationId.toString(), op.stage().name());
        }
        if (!confirm) {
            return dev.otectus.mcakingdoms.interaction.Keyed.text(
                    "warfare.mcakingdoms.command.repair_dryrun",
                    "Dry run: operation %s is orphaned/invalid (%s). Run /kingdoms warfare repair %s confirm to close it.",
                    operationId.toString(), warMissing ? "war closed or missing" : "companies missing", operationId.toString());
        }
        if (!data.writable()) {
            throw dev.otectus.mcakingdoms.interaction.Keyed.refuse(
                    "warfare.mcakingdoms.command.store_readonly", "Store is read-only.");
        }
        WarfareState next = data.snapshot();
        OperationModel.Operation target = next.operations.get(operationId);
        if (target != null) {
            for (UUID cid : target.companyIds()) {
                ForceModel.Company co = next.companies.get(cid);
                if (co != null && operationId.equals(co.assignedOperationId())) {
                    next.companies.put(cid, new ForceModel.Company(
                            co.id(), co.polityId(), co.homeSettlementId(), co.name(),
                            co.commanderId(), co.deputySoldierId(), co.squadIds(), co.soldierIds(),
                            null, co.currentNodeId(), co.order(), co.formation(),
                            co.carriesNutritionUnits(), co.revision() + 1L));
                }
            }
            next.operations.put(operationId, target.withStage(OperationModel.Stage.DONE));
            next.revision = Math.addExact(next.revision, 1L);
            next.recordReceipt(new WarfareState.MutationReceipt(
                    UUID.randomUUID(), new UUID(0L, 0L), "op_repair_operation", true,
                    operationId.toString(), "operator_repair_confirm", next.clock.simTick(), next.revision));
            data.commit(server, next);
        }
        return dev.otectus.mcakingdoms.interaction.Keyed.text(
                "warfare.mcakingdoms.command.repair_done",
                "Closed invalid operation %s and released any dangling company assignment.", operationId.toString());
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
