package dev.otectus.mcakingdoms.factions.command;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.otectus.mcakingdoms.api.factions.FactionChangeCause;
import dev.otectus.mcakingdoms.api.factions.FactionMigrationReport;
import dev.otectus.mcakingdoms.api.factions.FactionStandingRequest;
import dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi;
import dev.otectus.mcakingdoms.api.McaCommunityRef;
import dev.otectus.mcakingdoms.factions.config.FactionConfig;
import dev.otectus.mcakingdoms.factions.FactionServiceImpl;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.bus.api.SubscribeEvent;

import java.util.Optional;
import java.util.UUID;

public final class FactionCommands {
    private static final ResourceLocation ADMIN_SOURCE=ResourceLocation.fromNamespaceAndPath("mcakingdoms", "faction_command");
    private FactionCommands() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var faction = Commands.literal("faction").requires(source -> source.hasPermission(2));
        faction.then(Commands.literal("diagnostics").executes(context -> {
            var service = KingdomsFactionsApi.get(context.getSource().getServer());
            context.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.faction.diagnostics",
                    "Faction revision=%s syncMode=%s%s", service.revision(), FactionConfig.SYNC_MODE.get().name(),
                    service instanceof FactionServiceImpl implementation ? " " + implementation.diagnosticSummary() : ""), false);
            return 1;
        }));
        faction.then(Commands.literal("migration")
                .then(Commands.literal("dry_run").executes(context -> migration(context.getSource(), false)))
                .then(Commands.literal("import").executes(context -> migration(context.getSource(), true))));
        faction.then(Commands.literal("get").then(Commands.argument("player", EntityArgument.player())
                .then(Commands.argument("kingdom", ResourceLocationArgument.id()).executes(context -> {
                    var player = EntityArgument.getPlayer(context, "player");
                    var kingdom = ResourceLocationArgument.getId(context, "kingdom");
                    var standing = KingdomsFactionsApi.get(context.getSource().getServer())
                            .getStanding(player.getUUID(), kingdom);
                    context.getSource().sendSuccess(() -> standing
                            .map(value -> Component.translatableWithFallback("command.mcakingdoms.faction.standing",
                                    "%s score=%s tier=%s revision=%s",
                                    kingdom.toString(), value.score(), value.tierId(), value.revision()))
                            .orElseGet(() -> Component.translatableWithFallback("command.mcakingdoms.faction.standing_none",
                                    "%s score=0 tier=neutral (no record)", kingdom.toString())), false);
                    return 1;
                }))));
        faction.then(Commands.literal("add").then(Commands.argument("player", EntityArgument.player())
                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                        .then(Commands.argument("delta", IntegerArgumentType.integer(-2000, 2000))
                                .executes(context -> {
                                    var player = EntityArgument.getPlayer(context, "player");
                                    var kingdom = ResourceLocationArgument.getId(context, "kingdom");
                                    int delta = IntegerArgumentType.getInteger(context, "delta");
                                    var result = KingdomsFactionsApi.get(context.getSource().getServer()).apply(
                                            new FactionStandingRequest(player.getUUID(), kingdom, delta,
                                                    ADMIN_SOURCE, FactionChangeCause.ADMIN, UUID.randomUUID(),
                                                    0L, Optional.empty(), Optional.of("Manual faction command"), false));
                                    context.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.faction.add",
                                            "Faction %s applied=%s score=%s status=%s",
                                            kingdom.toString(), result.appliedDelta(), result.standing().score(), result.status().name()), true);
                                    return result.applied() ? 1 : 0;
                                })))));
        var localDelta = Commands.argument("delta", IntegerArgumentType.integer(-100, 100))
                .executes(context -> {
                    var player = EntityArgument.getPlayer(context, "player");
                    var dimension = ResourceLocationArgument.getId(context, "dimension");
                    int village = IntegerArgumentType.getInteger(context, "village");
                    int delta = IntegerArgumentType.getInteger(context, "delta");
                    var result = KingdomsFactionsApi.get(context.getSource().getServer()).deliverLocalEffect(
                            player.getUUID(), new McaCommunityRef(dimension, village), delta,
                            UUID.randomUUID(), 0L, "Explicit faction command effect");
                    context.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.faction.local_effect",
                            "Local standing effect %s for %s#%s", result.name(), dimension.toString(), village), true);
                    return result == dev.otectus.mcakingdoms.api.factions.LocalStandingEffectResult.APPLIED ? 1 : 0;
                });
        var village = Commands.argument("village", IntegerArgumentType.integer(0)).then(localDelta);
        var dimension = Commands.argument("dimension", ResourceLocationArgument.id()).then(village);
        var player = Commands.argument("player", EntityArgument.player()).then(dimension);
        faction.then(Commands.literal("local_effect").then(player));
        var pendingKingdom = Commands.argument("kingdom", ResourceLocationArgument.id()).executes(context -> {
            var service = KingdomsFactionsApi.get(context.getSource().getServer());
            if (!(service instanceof FactionServiceImpl implementation)) return 0;
            UUID eventId = dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(context,"event","standing_event");
            ResourceLocation kingdom = ResourceLocationArgument.getId(context, "kingdom");
            var result = implementation.resolvePending(eventId, kingdom);
            if (result.isEmpty()) {
                context.getSource().sendFailure(Component.translatableWithFallback("command.mcakingdoms.faction.pending_missing",
                        "No resolvable UNMAPPED event %s", eventId.toString()));
                return 0;
            }
            context.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.faction.pending_resolved",
                    "Resolved %s to %s status=%s applied=%s",
                    eventId.toString(), kingdom.toString(), result.get().status().name(), result.get().appliedDelta()), true);
            return 1;
        });
        faction.then(Commands.literal("pending_map")
                .then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("event","standing_event").then(pendingKingdom)));
        event.getDispatcher().register(Commands.literal("kingdoms").then(faction));
    }

    private static int migration(net.minecraft.commands.CommandSourceStack source, boolean apply) {
        var service = KingdomsFactionsApi.get(source.getServer());
        FactionMigrationReport before = service.previewLegacyMigration();
        FactionMigrationReport report = apply && before.importable()
                ? service.importLegacyMigration() : before;
        source.sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.faction.migration_summary",
                "Faction migration sourceAvailable=%s alreadyImported=%s inputs=%s groups=%s unmapped=%s importable=%s",
                report.sourceAvailable(), report.alreadyImported(), report.inputCount(),
                report.entries().size(), report.unmapped().size(), before.importable()), false);
        for (FactionMigrationReport.Entry entry : report.entries()) {
            source.sendSuccess(() -> entry.conflict()
                    ? Component.translatableWithFallback("command.mcakingdoms.faction.migration_entry_conflict",
                            "  player=%s kingdom=%s scores=%s baseline=%s CONFLICT existing=%s",
                            entry.playerId().toString(), entry.kingdomId().toString(), entry.localScores().toString(),
                            entry.baseline(), entry.existingScore())
                    : Component.translatableWithFallback("command.mcakingdoms.faction.migration_entry",
                            "  player=%s kingdom=%s scores=%s baseline=%s",
                            entry.playerId().toString(), entry.kingdomId().toString(), entry.localScores().toString(),
                            entry.baseline()), false);
        }
        for (FactionMigrationReport.Unmapped entry : report.unmapped()) {
            source.sendFailure(Component.translatableWithFallback("command.mcakingdoms.faction.migration_unmapped",
                    "  UNMAPPED player=%s community=%s score=%s reason=%s",
                    entry.playerId().toString(), entry.community().toString(), entry.localScore(), entry.reason()));
        }
        if (apply && !before.importable()) {
            source.sendFailure(Component.translatableWithFallback("command.mcakingdoms.faction.migrate_refused", "Faction migration refused; resolve unavailable source, mappings, conflicts, or existing marker"));
            return 0;
        }
        if (apply) source.sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.faction.migrate_applied", "Faction baselines imported without synthetic incidents"), true);
        return report.unmapped().isEmpty() ? 1 : 0;
    }
}
