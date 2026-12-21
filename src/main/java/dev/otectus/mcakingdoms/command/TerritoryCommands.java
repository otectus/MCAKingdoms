package dev.otectus.mcakingdoms.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.core.TerritoryReviewService;
import dev.otectus.mcakingdoms.territory.HomelandProfile;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.Optional;
import java.util.UUID;

/**
 * {@code /kingdoms territory ...} commands for regional Connected Homelands inspection,
 * layout updates, and paged settlement reviews.
 */
public final class TerritoryCommands {
    private TerritoryCommands() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("kingdoms")
                .then(Commands.literal("territory")
                        .then(Commands.literal("here").executes(TerritoryCommands::here))
                        .then(Commands.literal("inspect").requires(source -> source.hasPermission(2))
                                .then(Commands.argument("dimension", DimensionArgument.dimension())
                                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                                .then(Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes(TerritoryCommands::inspect)))))
                        .then(Commands.literal("layout").requires(source -> source.hasPermission(2))
                                .then(Commands.literal("preview").executes(TerritoryCommands::layoutPreview))
                                .then(Commands.literal("apply")
                                        .then(Commands.argument("token", StringArgumentType.word())
                                                .executes(TerritoryCommands::layoutApply))))
                        .then(Commands.literal("review").requires(source -> source.hasPermission(2))
                                .executes(ctx -> review(ctx, 1))
                                .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                        .executes(ctx -> review(ctx, IntegerArgumentType.getInteger(ctx, "page")))))
                        .then(Commands.literal("apply").requires(source -> source.hasPermission(2))
                                .then(Commands.argument("token", StringArgumentType.word())
                                        .executes(TerritoryCommands::applyBatch)))
                        .then(Commands.literal("batch").requires(source -> source.hasPermission(2))
                                .executes(TerritoryCommands::batchStatus))));
    }

    private static int here(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        KingdomsService service = McaKingdomsApi.get(source.getServer());
        if (!(service instanceof KingdomsServiceImpl impl)) {
            source.sendFailure(Component.translatable("command.mcakingdoms.error.operation",
                    Component.translatableWithFallback("command.mcakingdoms.territory.service_unavailable",
                            "Territory service is unavailable on this server")));
            return 0;
        }
        ServerLevel level = source.getLevel();
        BlockPos pos = BlockPos.containing(source.getPosition());
        KingdomsServiceImpl.HomelandLookup lookup = impl.lookupHomeland(level.dimension(), pos.getX(), pos.getZ());
        switch (lookup.state()) {
            case BIOME_MODE -> source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.here.biome_mode"), false);
            case READY -> {
                if (lookup.defined() && lookup.kingdomId().isPresent()) {
                    source.sendSuccess(() -> Component.translatable(
                            "command.mcakingdoms.territory.here.homeland",
                            kingdomLabel(service, lookup.kingdomId().get()),
                            lookup.kingdomId().get().toString(),
                            pos.getX(), pos.getZ()), false);
                } else {
                    source.sendSuccess(() -> Component.translatable(
                            "command.mcakingdoms.territory.here.missing_def",
                            lookup.kingdomId().map(ResourceLocation::toString).orElse("unknown"),
                            pos.getX(), pos.getZ()).withStyle(ChatFormatting.GOLD), false);
                }
            }
            default -> source.sendFailure(Component.translatable(
                    "command.mcakingdoms.territory.unavailable",
                    lookup.state().name(),
                    lookup.detail().<Object>map(Component::literal).orElseGet(() -> Component.translatableWithFallback(
                            "command.mcakingdoms.territory.no_detail", "No detail"))));
        }

        Optional<SettlementView> hereSettlement = service.getSettlementAt(level, pos);
        if (hereSettlement.isPresent()) {
            SettlementView settlement = hereSettlement.get();
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.here.settlement",
                    settlement.displayName(),
                    kingdomLabel(service, settlement.kingdomId()),
                    settlement.kingdomId().toString()), false);
        } else {
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.here.no_settlement"), false);
        }
        return 1;
    }

    private static int inspect(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        KingdomsServiceImpl impl = requireImpl(source);
        if (impl == null) return 0;

        ServerLevel targetLevel = DimensionArgument.getDimension(ctx, "dimension");
        int x = IntegerArgumentType.getInteger(ctx, "x");
        int z = IntegerArgumentType.getInteger(ctx, "z");
        var diag = impl.getHomelandDiagnostic();
        KingdomsServiceImpl.HomelandLookup lookup = impl.lookupHomeland(targetLevel.dimension(), x, z);

        source.sendSuccess(() -> Component.translatable(
                "command.mcakingdoms.territory.inspect.profile",
                diag.effectiveMode().name(),
                diag.state().name(),
                diag.profile().map(p -> Long.toString(p.layoutRevision())).orElse("none"),
                diag.profile().map(p -> Integer.toString(p.spacing())).orElse("-"),
                diag.profile().map(p -> p.originX() + ", " + p.originZ()).orElse("-")), false);

        if (lookup.state() == KingdomsServiceImpl.HomelandState.BIOME_MODE) {
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.here.biome_mode"), false);
            return 1;
        }
        if (lookup.state() != KingdomsServiceImpl.HomelandState.READY) {
            source.sendFailure(Component.translatable(
                    "command.mcakingdoms.territory.unavailable",
                    lookup.state().name(),
                    lookup.detail().<Object>map(Component::literal).orElseGet(() -> Component.translatableWithFallback(
                            "command.mcakingdoms.territory.detail_unavailable", "Unavailable"))));
            return 0;
        }
        if (lookup.defined() && lookup.kingdomId().isPresent()) {
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.inspect.result",
                    targetLevel.dimension().location().toString(), x, z,
                    kingdomLabel(impl, lookup.kingdomId().get()),
                    lookup.kingdomId().get().toString()), false);
        } else {
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.inspect.missing_def",
                    targetLevel.dimension().location().toString(), x, z,
                    lookup.kingdomId().map(ResourceLocation::toString).orElse("unknown")).withStyle(ChatFormatting.GOLD), false);
        }
        return 1;
    }

    private static int layoutPreview(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        KingdomsServiceImpl impl = requireImpl(source);
        if (impl == null) return 0;
        try {
            TerritoryReviewService.LayoutPreview preview = impl.territoryReview().previewLayout(source);
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.layout.preview.header",
                    preview.currentRevision(), preview.nextRevision(),
                    preview.originX(), preview.originZ(),
                    preview.currentSpacing(), preview.nextSpacing()), false);
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.layout.preview.roster",
                    preview.nextRoster().size(),
                    joinIds(preview.addedKingdoms()),
                    joinIds(preview.removedKingdoms())), false);
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.layout.preview.impact",
                    preview.disagreeingTowns(), preview.totalTowns()), false);
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.backup_warning").withStyle(ChatFormatting.YELLOW), false);
            String command = "/kingdoms territory layout apply " + preview.token();
            source.sendSuccess(() -> Component.translatable(
                            "command.mcakingdoms.territory.layout.preview.confirm",
                            preview.token())
                    .withStyle(Style.EMPTY
                            .withColor(ChatFormatting.GREEN)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command)))), false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            source.sendFailure(Component.translatable("command.mcakingdoms.error.operation", failure.getMessage()));
            return 0;
        }
    }

    private static int layoutApply(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        KingdomsServiceImpl impl = requireImpl(source);
        if (impl == null) return 0;
        String token = StringArgumentType.getString(ctx, "token");
        try {
            HomelandProfile applied = impl.territoryReview().applyLayout(source, token);
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.layout.applied",
                    applied.layoutRevision(),
                    applied.spacing(),
                    applied.originX(),
                    applied.originZ(),
                    applied.kingdomIds().size()), true);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            source.sendFailure(Component.translatable("command.mcakingdoms.error.operation", failure.getMessage()));
            return 0;
        }
    }

    private static int review(CommandContext<CommandSourceStack> ctx, int page) {
        CommandSourceStack source = ctx.getSource();
        KingdomsServiceImpl impl = requireImpl(source);
        if (impl == null) return 0;
        try {
            TerritoryReviewService.ReviewPage review = impl.territoryReview().reviewPage(source, page);
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.review.header",
                    review.page(), review.totalPages(),
                    review.layoutRevision(),
                    review.summary().totalTowns(),
                    review.summary().eligibleCount(),
                    review.summary().unchangedCount(),
                    review.summary().skippedCount()), false);
            source.sendSuccess(() -> Component.translatable(
                    "command.mcakingdoms.territory.backup_warning").withStyle(ChatFormatting.YELLOW), false);
            for (TerritoryReviewService.ReviewRow row : review.rows()) {
                String proposed = row.proposedKingdom().map(ResourceLocation::toString).orElse("unavailable");
                if (row.eligible()) {
                    source.sendSuccess(() -> Component.translatable(
                            "command.mcakingdoms.territory.review.row_eligible",
                            row.displayName(),
                            row.oldKingdom().toString(),
                            proposed,
                            row.placementSource().name(),
                            row.placement().x(),
                            row.placement().z()).withStyle(ChatFormatting.GREEN), false);
                } else {
                    String skipDetail = row.detail().map(d -> row.skipReason().name() + ": " + d)
                            .orElse(row.skipReason().name());
                    source.sendSuccess(() -> Component.translatable(
                            "command.mcakingdoms.territory.review.row_skipped",
                            row.displayName(),
                            row.oldKingdom().toString(),
                            proposed,
                            row.placementSource().name(),
                            skipDetail).withStyle(row.skipReason() == TerritoryReviewService.SkipReason.UNCHANGED
                            ? ChatFormatting.GRAY : ChatFormatting.GOLD), false);
                }
            }
            String command = "/kingdoms territory apply " + review.token();
            source.sendSuccess(() -> Component.translatable(
                            "command.mcakingdoms.territory.review.confirm",
                            review.token())
                    .withStyle(Style.EMPTY
                            .withColor(ChatFormatting.AQUA)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, command))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command)))), false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            source.sendFailure(Component.translatable("command.mcakingdoms.error.operation", failure.getMessage()));
            return 0;
        }
    }

    private static int applyBatch(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        KingdomsServiceImpl impl = requireImpl(source);
        if (impl == null) return 0;
        String token = StringArgumentType.getString(ctx, "token");
        try {
            TerritoryReviewService.BatchStartReport report = impl.territoryReview().applyBatch(source, token);
            if (report.queuedCount() == 0) {
                source.sendSuccess(() -> Component.translatable(
                        "command.mcakingdoms.territory.apply.empty",
                        report.page(), report.preSkippedCount()), false);
            } else {
                source.sendSuccess(() -> Component.translatable(
                        "command.mcakingdoms.territory.apply.queued",
                        report.queuedCount(), report.page(), report.intervalTicks(), report.preSkippedCount()), true);
            }
            return report.queuedCount();
        } catch (IllegalArgumentException | IllegalStateException failure) {
            source.sendFailure(Component.translatable("command.mcakingdoms.error.operation", failure.getMessage()));
            return 0;
        }
    }

    private static int batchStatus(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        KingdomsServiceImpl impl = requireImpl(source);
        if (impl == null) return 0;
        TerritoryReviewService.BatchStatus status = impl.territoryReview().batchStatus();
        source.sendSuccess(() -> Component.translatable(
                "command.mcakingdoms.territory.batch.status",
                Boolean.toString(status.running()),
                status.page(),
                status.applied().size(),
                status.skipped().size(),
                status.refused().size(),
                status.untouched().size(),
                status.stopReason().orElse("-")), false);
        return 1;
    }

    private static KingdomsServiceImpl requireImpl(CommandSourceStack source) {
        if (McaKingdomsApi.get(source.getServer()) instanceof KingdomsServiceImpl impl) {
            return impl;
        }
        source.sendFailure(Component.translatable("command.mcakingdoms.error.operation",
                Component.translatableWithFallback("command.mcakingdoms.territory.service_unavailable",
                        "Territory service is unavailable on this server")));
        return null;
    }

    private static Component kingdomLabel(KingdomsService service, ResourceLocation id) {
        return service.getKingdom(id)
                .<Component>map(view -> Component.translatableWithFallback(view.translationKey(), id.toString()))
                .orElseGet(() -> Component.literal(id.toString()));
    }

    private static String joinIds(java.util.List<ResourceLocation> ids) {
        if (ids.isEmpty()) return "none";
        return ids.stream().map(ResourceLocation::toString).reduce((a, b) -> a + ", " + b).orElse("none");
    }
}
