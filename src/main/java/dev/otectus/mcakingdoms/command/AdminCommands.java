package dev.otectus.mcakingdoms.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.otectus.mcakingdoms.api.KingdomView;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;

/**
 * Operator-only {@code /kingdoms admin ...} command suite for creative worldbuilding, multiplayer
 * server administration, governance overrides, and MCA Capitals / Living Realms conflict repair.
 * Works for both in-game operators (permission level >= 2) and the dedicated server console.
 */
public final class AdminCommands {
    private static final List<String> REALM_ROLES = List.of(
            "STEWARD", "TREASURER", "CLERK", "COLLECTOR", "QUARTERMASTER",
            "MARSHAL", "ENVOY", "SPYMASTER", "MAGISTRATE", "MASTER_BUILDER", "WARDEN", "REGENT");

    private AdminCommands() {
    }

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_SETTLEMENTS = (ctx, builder) -> {
        KingdomsService api = McaKingdomsApi.get(ctx.getSource().getServer());
        List<String> names = new ArrayList<>();
        for (SettlementView v : api.getSettlementPage(Optional.empty(), 0, 64)) {
            names.add(v.slug().toString());
            if (!v.displayName().isBlank()) {
                names.add(v.displayName().contains(" ") ? "\"" + v.displayName() + "\"" : v.displayName());
            }
        }
        return SharedSuggestionProvider.suggest(names, builder);
    };

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_KINGDOMS = (ctx, builder) -> {
        KingdomsService api = McaKingdomsApi.get(ctx.getSource().getServer());
        return SharedSuggestionProvider.suggest(
                api.getKingdoms().stream().filter(KingdomView::defined).map(k -> k.id().toString()), builder);
    };

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_PROFILES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(AdminGovernanceService.politics(ctx.getSource().getServer())
                    .map(gs -> gs.availableGovernmentProfiles()).orElse(List.of()), builder);

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_OFFICES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(AdminGovernanceService.politics(ctx.getSource().getServer())
                    .map(gs -> gs.availableOfficeDefinitions()).orElse(List.of()), builder);

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_REALM_ROLES = (ctx, builder) ->
            SharedSuggestionProvider.suggest(REALM_ROLES, builder);

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_CAPITALS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(CapitalsInterop.get(ctx.getSource().getServer()).capitals().stream()
                    .filter(CapitalsBridge.CapitalView::governing)
                    .map(c -> c.id().toString()), builder);

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_PLAYERS = (ctx, builder) -> {
        List<String> names = new ArrayList<>();
        names.add("@s");
        for (ServerPlayer p : ctx.getSource().getServer().getPlayerList().getPlayers()) {
            names.add(p.getGameProfile().getName());
        }
        return SharedSuggestionProvider.suggest(names, builder);
    };

    private static final SuggestionProvider<CommandSourceStack> SUGGEST_ACTIONS = (ctx, builder) ->
            SharedSuggestionProvider.suggest(List.of("BUILD", "GOVERN", "STORE_MANAGE", "APPOINT", "DECLARE_WAR"), builder);

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> dispatcher = event.getDispatcher();
        dispatcher.register(Commands.literal("kingdoms")
                .then(Commands.literal("admin").requires(source -> source.hasPermission(2))
                        // ---- authority inspect ----
                        .then(Commands.literal("authority")
                                .then(Commands.literal("inspect")
                                        .executes(ctx -> inspectAuthorityHere(ctx.getSource(), "BUILD"))
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .executes(ctx -> inspectAuthority(ctx.getSource(),
                                                        SettlementSelectorArgument.getSettlement(ctx, "settlement"), "BUILD"))
                                                .then(Commands.argument("action", StringArgumentType.word())
                                                        .suggests(SUGGEST_ACTIONS)
                                                        .executes(ctx -> inspectAuthority(ctx.getSource(),
                                                                SettlementSelectorArgument.getSettlement(ctx, "settlement"),
                                                                StringArgumentType.getString(ctx, "action")))))))
                        // ---- inspect ----
                        .then(Commands.literal("inspect")
                                .then(Commands.literal("settlement")
                                        .executes(ctx -> inspectSettlementHere(ctx.getSource()))
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .executes(ctx -> inspectSettlement(ctx.getSource(),
                                                        SettlementSelectorArgument.getSettlement(ctx, "settlement")))))
                                .then(Commands.literal("kingdom")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .executes(ctx -> inspectKingdom(ctx.getSource(),
                                                        ResourceLocationArgument.getId(ctx, "kingdom").toString())))))
                        // ---- conflicts & overrides ----
                        .then(Commands.literal("conflicts").executes(ctx -> showConflicts(ctx.getSource())))
                        .then(Commands.literal("overrides").executes(ctx -> showOverrides(ctx.getSource())))
                        // ---- batch multi-settlement reviewed scope ----
                        .then(Commands.literal("batch")
                                .then(Commands.literal("transfer")
                                        .then(Commands.argument("targetKingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .then(Commands.argument("settlements", StringArgumentType.string())
                                                        .executes(ctx -> batchTransfer(ctx, null))
                                                        .then(Commands.literal("confirm")
                                                                .then(Commands.argument("token", StringArgumentType.word())
                                                                        .executes(ctx -> batchTransfer(ctx, StringArgumentType.getString(ctx, "token")))))))))
                        // ---- safe rollback of last reversible native admin change ----
                        .then(Commands.literal("rollback")
                                .executes(ctx -> rollback(ctx.getSource(), null))
                                .then(Commands.literal("confirm")
                                        .then(Commands.argument("token", StringArgumentType.word())
                                                .executes(ctx -> rollback(ctx.getSource(), StringArgumentType.getString(ctx, "token"))))))
                        // ---- settlement ----
                        .then(Commands.literal("settlement")
                                .then(Commands.literal("claim")
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .executes(ctx -> claimSettlement(ctx, null, false))
                                                        .then(Commands.literal("pin")
                                                                .executes(ctx -> claimSettlement(ctx, null, true)))
                                                        .then(Commands.argument("player", StringArgumentType.word())
                                                                .suggests(SUGGEST_PLAYERS)
                                                                .executes(ctx -> claimSettlement(ctx, StringArgumentType.getString(ctx, "player"), true))))))
                                .then(Commands.literal("release")
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .executes(ctx -> releaseSettlement(ctx, null))
                                                .then(Commands.literal("confirm")
                                                        .then(Commands.argument("token", StringArgumentType.word())
                                                                .executes(ctx -> releaseSettlement(ctx, StringArgumentType.getString(ctx, "token")))))))
                                .then(Commands.literal("transfer")
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .then(Commands.argument("targetKingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .executes(ctx -> transferSettlement(ctx, null))
                                                        .then(Commands.literal("confirm")
                                                                .then(Commands.argument("token", StringArgumentType.word())
                                                                        .executes(ctx -> transferSettlement(ctx, StringArgumentType.getString(ctx, "token")))))))))
                        // ---- government ----
                        .then(Commands.literal("government")
                                .then(Commands.literal("establish")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .then(Commands.argument("capital", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .executes(ctx -> establishGov(ctx, "", null))
                                                        .then(Commands.argument("profile", ResourceLocationArgument.id())
                                                                .suggests(SUGGEST_PROFILES)
                                                                .executes(ctx -> establishGov(ctx, ResourceLocationArgument.getId(ctx, "profile").toString(), null))
                                                                .then(Commands.argument("leader", EntityArgument.player())
                                                                        .executes(ctx -> establishGov(ctx,
                                                                                ResourceLocationArgument.getId(ctx, "profile").toString(),
                                                                                EntityArgument.getPlayer(ctx, "leader"))))))))
                                .then(Commands.literal("replace")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .then(Commands.argument("capital", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .then(Commands.argument("profile", ResourceLocationArgument.id())
                                                                .suggests(SUGGEST_PROFILES)
                                                                .executes(ctx -> replaceGov(ctx, null, null))
                                                                .then(Commands.literal("confirm")
                                                                        .then(Commands.argument("token", StringArgumentType.word())
                                                                                .executes(ctx -> replaceGov(ctx, null, StringArgumentType.getString(ctx, "token")))))
                                                                .then(Commands.literal("leader")
                                                                        .then(Commands.argument("leader", EntityArgument.player())
                                                                                .executes(ctx -> replaceGov(ctx, EntityArgument.getPlayer(ctx, "leader"), null))
                                                                                .then(Commands.literal("confirm")
                                                                                        .then(Commands.argument("token", StringArgumentType.word())
                                                                                                .executes(ctx -> replaceGov(ctx,
                                                                                                        EntityArgument.getPlayer(ctx, "leader"),
                                                                                                        StringArgumentType.getString(ctx, "token")))))))))))
                                .then(Commands.literal("dissolve")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .executes(ctx -> dissolveGov(ctx, null))
                                                .then(Commands.literal("confirm")
                                                        .then(Commands.argument("token", StringArgumentType.word())
                                                                .executes(ctx -> dissolveGov(ctx, StringArgumentType.getString(ctx, "token"))))))))
                        // ---- sovereign (supports online names, @s, cached offline names, and raw player UUIDs) ----
                        .then(Commands.literal("sovereign")
                                .then(Commands.literal("set-player")
                                        .then(Commands.literal("settlement")
                                                .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .then(Commands.argument("player", StringArgumentType.word())
                                                                .suggests(SUGGEST_PLAYERS)
                                                                .executes(ctx -> setSovereignPlayer(ctx, false, true)))))
                                        .then(Commands.literal("kingdom")
                                                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .then(Commands.argument("player", StringArgumentType.word())
                                                                .suggests(SUGGEST_PLAYERS)
                                                                .executes(ctx -> setSovereignPlayer(ctx, true, false))
                                                                .then(Commands.literal("pin")
                                                                        .executes(ctx -> setSovereignPlayer(ctx, true, true)))))))
                                .then(Commands.literal("set-npc")
                                        .then(Commands.literal("settlement")
                                                .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .then(Commands.argument("entity", EntityArgument.entity())
                                                                .executes(ctx -> setSovereignNpc(ctx, false, true)))))
                                        .then(Commands.literal("kingdom")
                                                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .then(Commands.argument("entity", EntityArgument.entity())
                                                                .executes(ctx -> setSovereignNpc(ctx, true, false))
                                                                .then(Commands.literal("pin")
                                                                        .executes(ctx -> setSovereignNpc(ctx, true, true)))))))
                                .then(Commands.literal("remove")
                                        .then(Commands.literal("settlement")
                                                .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .executes(ctx -> removeSovereign(ctx, false, null))
                                                        .then(Commands.literal("confirm")
                                                                .then(Commands.argument("token", StringArgumentType.word())
                                                                        .executes(ctx -> removeSovereign(ctx, false, StringArgumentType.getString(ctx, "token")))))))
                                        .then(Commands.literal("kingdom")
                                                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .executes(ctx -> removeSovereign(ctx, true, null))
                                                        .then(Commands.literal("confirm")
                                                                .then(Commands.argument("token", StringArgumentType.word())
                                                                        .executes(ctx -> removeSovereign(ctx, true, StringArgumentType.getString(ctx, "token"))))))))
                                .then(Commands.literal("transfer")
                                        .then(Commands.literal("settlement")
                                                .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .then(Commands.argument("player", StringArgumentType.word())
                                                                .suggests(SUGGEST_PLAYERS)
                                                                .executes(ctx -> transferSovereign(ctx, false, null))
                                                                .then(Commands.literal("confirm")
                                                                        .then(Commands.argument("token", StringArgumentType.word())
                                                                                .executes(ctx -> transferSovereign(ctx, false, StringArgumentType.getString(ctx, "token"))))))))
                                        .then(Commands.literal("kingdom")
                                                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .then(Commands.argument("player", StringArgumentType.word())
                                                                .suggests(SUGGEST_PLAYERS)
                                                                .executes(ctx -> transferSovereign(ctx, true, null))
                                                                .then(Commands.literal("confirm")
                                                                        .then(Commands.argument("token", StringArgumentType.word())
                                                                                .executes(ctx -> transferSovereign(ctx, true, StringArgumentType.getString(ctx, "token"))))))))))
                        // ---- office ----
                        .then(Commands.literal("office")
                                .then(Commands.literal("list")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .executes(ctx -> listOffices(ctx.getSource(), ResourceLocationArgument.getId(ctx, "kingdom").toString()))))
                                .then(Commands.literal("assign")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .then(Commands.argument("office", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_OFFICES)
                                                        .then(Commands.argument("entity", EntityArgument.entity())
                                                                .executes(ctx -> assignOffice(ctx, null))
                                                                .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                                        .executes(ctx -> assignOffice(ctx, SettlementSelectorArgument.getSettlement(ctx, "settlement"))))))))
                                .then(Commands.literal("remove")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .then(Commands.argument("office", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_OFFICES)
                                                        .executes(ctx -> removeOffice(ctx, null))
                                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                                .suggests(SUGGEST_SETTLEMENTS)
                                                                .executes(ctx -> removeOffice(ctx, SettlementSelectorArgument.getSettlement(ctx, "settlement")))))))
                                .then(Commands.literal("realm-assign")
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .then(Commands.argument("role", StringArgumentType.word())
                                                        .suggests(SUGGEST_REALM_ROLES)
                                                        .then(Commands.argument("entity", EntityArgument.entity())
                                                                .executes(AdminCommands::assignRealmRole)))))
                                .then(Commands.literal("realm-remove")
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .then(Commands.argument("role", StringArgumentType.word())
                                                        .suggests(SUGGEST_REALM_ROLES)
                                                        .executes(AdminCommands::removeRealmRole)))))
                        // ---- override ----
                        .then(Commands.literal("override")
                                .then(Commands.literal("force-native")
                                        .then(Commands.literal("settlement")
                                                .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .executes(ctx -> forceNative(ctx, false, null))
                                                        .then(Commands.literal("confirm")
                                                                .then(Commands.argument("token", StringArgumentType.word())
                                                                        .executes(ctx -> forceNative(ctx, false, StringArgumentType.getString(ctx, "token")))))))
                                        .then(Commands.literal("kingdom")
                                                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .executes(ctx -> forceNative(ctx, true, null))
                                                        .then(Commands.literal("confirm")
                                                                .then(Commands.argument("token", StringArgumentType.word())
                                                                        .executes(ctx -> forceNative(ctx, true, StringArgumentType.getString(ctx, "token"))))))))
                                .then(Commands.literal("force-capitals")
                                        .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                .suggests(SUGGEST_KINGDOMS)
                                                .then(Commands.argument("capital", StringArgumentType.word())
                                                        .suggests(SUGGEST_CAPITALS)
                                                        .executes(AdminCommands::forceCapitals))))
                                .then(Commands.literal("clear")
                                        .then(Commands.literal("settlement")
                                                .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                        .suggests(SUGGEST_SETTLEMENTS)
                                                        .executes(ctx -> clearOverride(ctx, false))))
                                        .then(Commands.literal("kingdom")
                                                .then(Commands.argument("kingdom", ResourceLocationArgument.id())
                                                        .suggests(SUGGEST_KINGDOMS)
                                                        .executes(ctx -> clearOverride(ctx, true))))))
                        // ---- repair ----
                        .then(Commands.literal("repair")
                                .then(Commands.literal("preview").executes(ctx -> repairPreview(ctx.getSource())))
                                .then(Commands.literal("apply")
                                        .executes(ctx -> repairApply(ctx.getSource(), null))
                                        .then(Commands.argument("token", StringArgumentType.word())
                                                .executes(ctx -> repairApply(ctx.getSource(), StringArgumentType.getString(ctx, "token")))))
                                .then(Commands.literal("settlement")
                                        .then(Commands.argument("settlement", SettlementSelectorArgument.settlement())
                                                .suggests(SUGGEST_SETTLEMENTS)
                                                .executes(ctx -> repairSettlement(ctx.getSource(),
                                                        SettlementSelectorArgument.getSettlement(ctx, "settlement"))))))));
    }

    // ---- helpers ----------------------------------------------------------------------------------------------------

    private static Component t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(key, fallback, args);
    }

    private static UUID operatorId(CommandSourceStack source) {
        return source.getEntity() == null ? AdminConfirmationStore.CONSOLE_OPERATOR : source.getEntity().getUUID();
    }

    private static String operatorName(CommandSourceStack source) {
        return source.getTextName();
    }

    private static Optional<SettlementView> resolveSettlement(CommandSourceStack source, String query) {
        try {
            var found = McaKingdomsApi.get(source.getServer()).findSettlement(query);
            if (found.isEmpty()) {
                source.sendFailure(t("command.mcakingdoms.admin.error.settlement_unknown", "Settlement not found: %s", query));
            }
            return found;
        } catch (IllegalArgumentException ambiguous) {
            source.sendFailure(t("command.mcakingdoms.admin.error.generic", "Admin operation failed: %s", ambiguous.getMessage()));
            return Optional.empty();
        }
    }

    private static String quoteArg(String raw) {
        return raw.contains(" ") ? "\"" + raw + "\"" : raw;
    }

    private static int sendOutcome(CommandSourceStack source, AdminGovernanceService.Outcome outcome) {
        if (outcome.ok()) {
            source.sendSuccess(() -> outcome.message(), true);
            return 1;
        }
        source.sendFailure(outcome.message());
        return 0;
    }

    private static boolean verifyOrPrompt(CommandSourceStack source, String action, String targetFingerprint,
                                          String token, String summary, String confirmCommandPrefix) {
        var store = AdminConfirmationStore.get(source.getServer());
        UUID opId = operatorId(source);
        String stateRev = AdminGovernanceService.authorityStateRevision(source.getServer());
        if (token == null) {
            var pending = store.issue(opId, action, targetFingerprint, stateRev, summary);
            String fullCommand = confirmCommandPrefix + " " + pending.token();
            source.sendSuccess(() -> t("command.mcakingdoms.admin.confirm.prompt", "%s", summary)
                    .copy().withStyle(ChatFormatting.YELLOW), false);
            source.sendSuccess(() -> t("command.mcakingdoms.admin.confirm.preserves",
                    "Scope guard: preserves residents, treasury, ongoing construction/jobs, guilds, family, standing, agreements, claims, and military records (rev %s).",
                    stateRev).copy().withStyle(ChatFormatting.GRAY), false);
            source.sendSuccess(() -> t("command.mcakingdoms.admin.confirm.action",
                    "Confirm within 60 seconds by running: %s", fullCommand)
                    .copy().withStyle(Style.EMPTY
                            .withColor(ChatFormatting.GREEN)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, fullCommand))
                            .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                    t("command.mcakingdoms.admin.confirm.hover", "Click to insert confirmation command into chat")))), false);
            return false;
        }
        var check = store.consume(opId, action, targetFingerprint, stateRev, token);
        if (!check.ok()) {
            source.sendFailure(t(check.reasonKey(), check.fallbackMessage()));
            return false;
        }
        return true;
    }

    private static Optional<AdminGovernanceService.ResolvedPlayer> resolvePlayerTarget(CommandSourceStack source, String selector) {
        ServerPlayer caller = source.getEntity() instanceof ServerPlayer sp ? sp : null;
        var resolved = AdminGovernanceService.resolvePlayerIdentity(source.getServer(), selector, caller);
        if (resolved.isEmpty()) {
            source.sendFailure(t("command.mcakingdoms.admin.error.player_unknown",
                    "No online player, cached offline player, or valid UUID matched: %s", selector));
        }
        return resolved;
    }

    private static int inspectAuthorityHere(CommandSourceStack source, String actionName) {
        if (source.getEntity() == null) {
            source.sendFailure(t("command.mcakingdoms.admin.error.console_requires_settlement",
                    "Console inspection requires an explicit settlement name or UUID."));
            return 0;
        }
        var found = McaKingdomsApi.get(source.getServer())
                .getSettlementAt(source.getLevel(), BlockPos.containing(source.getPosition()));
        if (found.isEmpty()) {
            source.sendFailure(t("command.mcakingdoms.admin.error.no_settlement_here",
                    "No settlement is recorded at your current position; pass a settlement name or UUID."));
            return 0;
        }
        ServerPlayer viewer = source.getEntity() instanceof ServerPlayer sp ? sp : null;
        AdminGovernanceService.inspectAuthority(source.getServer(), found.get(), viewer, actionName)
                .forEach(line -> source.sendSuccess(() -> line, false));
        return 1;
    }

    private static int inspectAuthority(CommandSourceStack source, String query, String actionName) {
        var found = resolveSettlement(source, query);
        if (found.isEmpty()) return 0;
        ServerPlayer viewer = source.getEntity() instanceof ServerPlayer sp ? sp : null;
        AdminGovernanceService.inspectAuthority(source.getServer(), found.get(), viewer, actionName)
                .forEach(line -> source.sendSuccess(() -> line, false));
        return 1;
    }

    private static int batchTransfer(CommandContext<CommandSourceStack> ctx, String token) {
        CommandSourceStack source = ctx.getSource();
        ResourceLocation targetKingdom = ResourceLocationArgument.getId(ctx, "targetKingdom");
        var api = McaKingdomsApi.get(source.getServer());
        if (api.getKingdom(targetKingdom).filter(dev.otectus.mcakingdoms.api.KingdomView::defined).isEmpty()) {
            source.sendFailure(t("command.mcakingdoms.admin.error.kingdom_unknown",
                    "Defined kingdom not found: %s", targetKingdom.toString()));
            return 0;
        }
        String csv = StringArgumentType.getString(ctx, "settlements");
        List<SettlementView> targets = new ArrayList<>();
        Set<UUID> seen = new LinkedHashSet<>();
        for (String raw : csv.split(",")) {
            String q = raw.strip();
            if (q.isEmpty()) continue;
            var found = resolveSettlement(source, q);
            if (found.isEmpty()) return 0;
            UUID canonicalId = api.resolveSettlementId(found.get().id());
            var canonicalView = api.getSettlement(canonicalId).orElse(found.get());
            if (seen.add(canonicalView.id())) targets.add(canonicalView);
        }
        if (targets.isEmpty()) {
            source.sendFailure(t("command.mcakingdoms.admin.batch.empty",
                    "Specify at least one settlement slug or UUID (comma-separated) for batch transfer."));
            return 0;
        }
        String idsFp = String.join(",", targets.stream().map(s -> s.id().toString()).sorted().toList());
        String fp = "batch.transfer|" + targetKingdom + "|" + idsFp;
        String escapedCsv = csv.replace("\\", "\\\\").replace("\"", "\\\"");
        String cmd = "/kingdoms admin batch transfer " + targetKingdom + " \"" + escapedCsv + "\" confirm";
        if (token == null) {
            AdminGovernanceService.previewBatchTransfer(source.getServer(), targets, targetKingdom)
                    .forEach(line -> source.sendSuccess(() -> line, false));
        }
        if (!verifyOrPrompt(source, "batch.transfer", fp, token,
                "Transfer " + targets.size() + " explicitly selected settlement(s) to " + targetKingdom + "?", cmd)) {
            return token == null ? 1 : 0;
        }
        return sendOutcome(source, AdminGovernanceService.applyBatchTransfer(
                source.getServer(), operatorId(source), operatorName(source), targets, targetKingdom));
    }

    private static int rollback(CommandSourceStack source, String token) {
        var latest = AdminGovernanceService.latestRollback(source.getServer());
        if (latest.isEmpty()) {
            source.sendFailure(t("command.mcakingdoms.admin.rollback.none",
                    "No reversible native administrative change is recorded in this session."));
            return 0;
        }
        var rec = latest.get();
        String fp = "rollback|" + rec.action() + "|" + rec.targetLabel() + "|" + rec.postMutationStateRevision();
        String cmd = "/kingdoms admin rollback confirm";
        if (!verifyOrPrompt(source, "rollback", fp, token,
                "Roll back last native admin action: " + rec.action() + " on " + rec.targetLabel()
                        + " (performed by " + rec.operatorName() + ")?", cmd)) {
            return token == null ? 1 : 0;
        }
        return sendOutcome(source, AdminGovernanceService.applyLatestRollback(
                source.getServer(), operatorId(source), operatorName(source)));
    }

    // ---- handlers ---------------------------------------------------------------------------------------------------

    private static int inspectSettlementHere(CommandSourceStack source) {
        if (source.getEntity() == null) {
            source.sendFailure(t("command.mcakingdoms.admin.error.console_requires_settlement",
                    "Console inspection requires an explicit settlement name or UUID."));
            return 0;
        }
        var found = McaKingdomsApi.get(source.getServer())
                .getSettlementAt(source.getLevel(), BlockPos.containing(source.getPosition()));
        if (found.isEmpty()) {
            source.sendFailure(t("command.mcakingdoms.admin.error.no_settlement_here",
                    "No settlement is recorded at your current position; pass a settlement name or UUID."));
            return 0;
        }
        AdminGovernanceService.inspectSettlement(source.getServer(), found.get())
                .forEach(line -> source.sendSuccess(() -> line, false));
        return 1;
    }

    private static int inspectSettlement(CommandSourceStack source, String query) {
        var found = resolveSettlement(source, query);
        if (found.isEmpty()) return 0;
        AdminGovernanceService.inspectSettlement(source.getServer(), found.get())
                .forEach(line -> source.sendSuccess(() -> line, false));
        return 1;
    }

    private static int inspectKingdom(CommandSourceStack source, String kingdom) {
        AdminGovernanceService.inspectKingdom(source.getServer(), kingdom)
                .forEach(line -> source.sendSuccess(() -> line, false));
        return 1;
    }

    private static int showConflicts(CommandSourceStack source) {
        List<String> conflicts = AdminGovernanceService.collectConflicts(source.getServer());
        if (conflicts.isEmpty()) {
            source.sendSuccess(() -> t("command.mcakingdoms.admin.conflicts.none",
                    "No governance or authority conflicts detected across Capitals, Politics, and Living Realms.")
                    .copy().withStyle(ChatFormatting.GREEN), false);
            return 1;
        }
        source.sendSuccess(() -> t("command.mcakingdoms.admin.conflicts.header",
                "Detected %s governance/authority conflict(s):", conflicts.size()).copy().withStyle(ChatFormatting.GOLD), false);
        for (String c : conflicts) {
            source.sendSuccess(() -> Component.literal("  • " + c).withStyle(ChatFormatting.YELLOW), false);
        }
        return conflicts.size();
    }

    private static int showOverrides(CommandSourceStack source) {
        List<String> overrides = AdminGovernanceService.collectOverrides(source.getServer());
        if (overrides.isEmpty()) {
            source.sendSuccess(() -> t("command.mcakingdoms.admin.overrides.none",
                    "No administrative governance overrides are currently active."), false);
            return 1;
        }
        source.sendSuccess(() -> t("command.mcakingdoms.admin.overrides.header",
                "Active administrative governance overrides (%s):", overrides.size()).copy().withStyle(ChatFormatting.GOLD), false);
        for (String ov : overrides) {
            source.sendSuccess(() -> Component.literal("  • " + ov).withStyle(ChatFormatting.YELLOW), false);
        }
        return overrides.size();
    }

    private static int claimSettlement(CommandContext<CommandSourceStack> ctx, String playerSelector, boolean pin) {
        CommandSourceStack source = ctx.getSource();
        String query = SettlementSelectorArgument.getSettlement(ctx, "settlement");
        ResourceLocation kingdom = ResourceLocationArgument.getId(ctx, "kingdom");
        var found = resolveSettlement(source, query);
        if (found.isEmpty()) return 0;
        Politics.Person person = null;
        String name = "";
        if (playerSelector != null) {
            var resolved = resolvePlayerTarget(source, playerSelector);
            if (resolved.isEmpty()) return 0;
            person = new Politics.Person(resolved.get().id(), Politics.Kind.PLAYER);
            name = resolved.get().name();
        }
        var before = AdminGovernanceService.captureBeforeRollback(source.getServer(), "settlement.claim",
                found.get().displayName(), found.get(), found.get().kingdomId().toString(), operatorName(source));
        var outcome = AdminGovernanceService.claimSettlement(
                source.getServer(), operatorId(source), operatorName(source), found.get(), kingdom, person, name, pin);
        if (outcome.ok()) AdminGovernanceService.commitRollbackSnapshot(source.getServer(), before);
        return sendOutcome(source, outcome);
    }

    private static int releaseSettlement(CommandContext<CommandSourceStack> ctx, String token) {
        CommandSourceStack source = ctx.getSource();
        String query = SettlementSelectorArgument.getSettlement(ctx, "settlement");
        var found = resolveSettlement(source, query);
        if (found.isEmpty()) return 0;
        SettlementView sv = found.get();
        String fp = "release|" + sv.id();
        String cmd = "/kingdoms admin settlement release " + quoteArg(sv.slug().toString()) + " confirm";
        if (!verifyOrPrompt(source, "settlement.release", fp, token,
                "Release settlement " + sv.displayName() + " from sovereign governance (vacates crown, suspends local charters/offices, pins override)?", cmd)) {
            return token == null ? 1 : 0;
        }
        return sendOutcome(source, AdminGovernanceService.releaseSettlement(
                source.getServer(), operatorId(source), operatorName(source), sv));
    }

    private static int transferSettlement(CommandContext<CommandSourceStack> ctx, String token) {
        CommandSourceStack source = ctx.getSource();
        String query = SettlementSelectorArgument.getSettlement(ctx, "settlement");
        ResourceLocation targetKingdom = ResourceLocationArgument.getId(ctx, "targetKingdom");
        var found = resolveSettlement(source, query);
        if (found.isEmpty()) return 0;
        SettlementView sv = found.get();
        String fp = "transfer|" + sv.id() + "|" + targetKingdom;
        String cmd = "/kingdoms admin settlement transfer " + quoteArg(sv.slug().toString()) + " " + targetKingdom + " confirm";
        if (!verifyOrPrompt(source, "settlement.transfer", fp, token,
                "Forcibly transfer settlement " + sv.displayName() + " from " + sv.kingdomId() + " to " + targetKingdom + " (clears local offices/charters and re-seats capital if needed)?", cmd)) {
            return token == null ? 1 : 0;
        }
        return sendOutcome(source, AdminGovernanceService.transferSettlement(
                source.getServer(), operatorId(source), operatorName(source), sv, targetKingdom));
    }

    private static int establishGov(CommandContext<CommandSourceStack> ctx, String profile, ServerPlayer leader) {
        CommandSourceStack source = ctx.getSource();
        String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
        String capQuery = SettlementSelectorArgument.getSettlement(ctx, "capital");
        var found = resolveSettlement(source, capQuery);
        if (found.isEmpty()) return 0;
        Politics.Person person = leader == null ? null : new Politics.Person(leader.getUUID(), Politics.Kind.PLAYER);
        String leaderName = leader == null ? "" : leader.getGameProfile().getName();
        return sendOutcome(source, AdminGovernanceService.establishOrReplaceGovernment(
                source.getServer(), operatorId(source), operatorName(source), kingdom, found.get(), profile, person, leaderName, false));
    }

    private static int replaceGov(CommandContext<CommandSourceStack> ctx, ServerPlayer leader, String token) {
        CommandSourceStack source = ctx.getSource();
        String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
        String capQuery = SettlementSelectorArgument.getSettlement(ctx, "capital");
        String profile = ResourceLocationArgument.getId(ctx, "profile").toString();
        var found = resolveSettlement(source, capQuery);
        if (found.isEmpty()) return 0;
        SettlementView sv = found.get();
        String fp = "gov.replace|" + kingdom + "|" + sv.id() + "|" + profile + "|" + (leader == null ? "" : leader.getUUID());
        String cmd = "/kingdoms admin government replace " + kingdom + " " + quoteArg(sv.slug().toString()) + " " + profile
                + (leader == null ? "" : " leader " + leader.getGameProfile().getName()) + " confirm";
        if (!verifyOrPrompt(source, "government.replace", fp, token,
                "Replace government of " + kingdom + " at " + sv.displayName() + " with profile " + profile
                        + (leader == null ? "" : " and leader " + leader.getGameProfile().getName()) + "?", cmd)) {
            return token == null ? 1 : 0;
        }
        Politics.Person person = leader == null ? null : new Politics.Person(leader.getUUID(), Politics.Kind.PLAYER);
        String leaderName = leader == null ? "" : leader.getGameProfile().getName();
        return sendOutcome(source, AdminGovernanceService.establishOrReplaceGovernment(
                source.getServer(), operatorId(source), operatorName(source), kingdom, sv, profile, person, leaderName, true));
    }

    private static int dissolveGov(CommandContext<CommandSourceStack> ctx, String token) {
        CommandSourceStack source = ctx.getSource();
        String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
        String fp = "gov.dissolve|" + kingdom;
        String cmd = "/kingdoms admin government dissolve " + kingdom + " confirm";
        if (!verifyOrPrompt(source, "government.dissolve", fp, token,
                "Dissolve government of " + kingdom + " (removes transition rules, elections, regencies, and restores independent settlement realms)?", cmd)) {
            return token == null ? 1 : 0;
        }
        return sendOutcome(source, AdminGovernanceService.dissolveGovernment(
                source.getServer(), operatorId(source), operatorName(source), kingdom));
    }

    private static int setSovereignPlayer(CommandContext<CommandSourceStack> ctx, boolean kingdomScope, boolean pin) {
        CommandSourceStack source = ctx.getSource();
        String selector = StringArgumentType.getString(ctx, "player");
        var resolved = resolvePlayerTarget(source, selector);
        if (resolved.isEmpty()) return 0;
        Politics.Person person = new Politics.Person(resolved.get().id(), Politics.Kind.PLAYER);
        String playerName = resolved.get().name();
        if (kingdomScope) {
            String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
            var before = AdminGovernanceService.captureBeforeRollback(source.getServer(), "sovereign.set",
                    kingdom, null, kingdom, operatorName(source));
            var outcome = AdminGovernanceService.setSovereign(
                    source.getServer(), operatorId(source), operatorName(source), true, null, kingdom, person, playerName, pin);
            if (outcome.ok()) AdminGovernanceService.commitRollbackSnapshot(source.getServer(), before);
            return sendOutcome(source, outcome);
        }
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        var before = AdminGovernanceService.captureBeforeRollback(source.getServer(), "sovereign.set",
                found.get().displayName(), found.get(), found.get().kingdomId().toString(), operatorName(source));
        var outcome = AdminGovernanceService.setSovereign(
                source.getServer(), operatorId(source), operatorName(source), false, found.get(), "", person, playerName, true);
        if (outcome.ok()) AdminGovernanceService.commitRollbackSnapshot(source.getServer(), before);
        return sendOutcome(source, outcome);
    }

    private static int setSovereignNpc(CommandContext<CommandSourceStack> ctx, boolean kingdomScope, boolean pin) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        Entity entity = EntityArgument.getEntity(ctx, "entity");
        Politics.Kind kind = entity instanceof Player ? Politics.Kind.PLAYER : Politics.Kind.NPC;
        Politics.Person person = new Politics.Person(entity.getUUID(), kind);
        String name = entity.getName().getString();
        if (kingdomScope) {
            String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
            return sendOutcome(source, AdminGovernanceService.setSovereign(
                    source.getServer(), operatorId(source), operatorName(source), true, null, kingdom, person, name, pin));
        }
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        return sendOutcome(source, AdminGovernanceService.setSovereign(
                source.getServer(), operatorId(source), operatorName(source), false, found.get(), "", person, name, true));
    }

    private static int removeSovereign(CommandContext<CommandSourceStack> ctx, boolean kingdomScope, String token) {
        CommandSourceStack source = ctx.getSource();
        if (kingdomScope) {
            String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
            String fp = "sov.remove.k|" + kingdom;
            String cmd = "/kingdoms admin sovereign remove kingdom " + kingdom + " confirm";
            if (!verifyOrPrompt(source, "sovereign.remove", fp, token,
                    "Remove sovereign of kingdom " + kingdom + " (places government in interregnum and pins override)?", cmd)) {
                return token == null ? 1 : 0;
            }
            return sendOutcome(source, AdminGovernanceService.removeSovereign(
                    source.getServer(), operatorId(source), operatorName(source), true, null, kingdom));
        }
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        SettlementView sv = found.get();
        String fp = "sov.remove.s|" + sv.id();
        String cmd = "/kingdoms admin sovereign remove settlement " + quoteArg(sv.slug().toString()) + " confirm";
        if (!verifyOrPrompt(source, "sovereign.remove", fp, token,
                "Remove sovereign of settlement " + sv.displayName() + " (vacates ruler and pins override)?", cmd)) {
            return token == null ? 1 : 0;
        }
        return sendOutcome(source, AdminGovernanceService.removeSovereign(
                source.getServer(), operatorId(source), operatorName(source), false, sv, ""));
    }

    private static int transferSovereign(CommandContext<CommandSourceStack> ctx, boolean kingdomScope, String token) {
        CommandSourceStack source = ctx.getSource();
        String selector = StringArgumentType.getString(ctx, "player");
        var resolved = resolvePlayerTarget(source, selector);
        if (resolved.isEmpty()) return 0;
        UUID targetUuid = resolved.get().id();
        String playerName = resolved.get().name();
        String offlineNote = resolved.get().online() ? "" : " (offline/UUID)";
        if (kingdomScope) {
            String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
            String fp = "sov.transfer.k|" + kingdom + "|" + targetUuid;
            String cmd = "/kingdoms admin sovereign transfer kingdom " + kingdom + " " + selector + " confirm";
            if (!verifyOrPrompt(source, "sovereign.transfer", fp, token,
                    "Transfer sovereignty of kingdom " + kingdom + " to " + playerName + offlineNote + " (pins override)?", cmd)) {
                return token == null ? 1 : 0;
            }
            var before = AdminGovernanceService.captureBeforeRollback(source.getServer(), "sovereign.transfer",
                    kingdom, null, kingdom, operatorName(source));
            var outcome = AdminGovernanceService.transferSovereign(
                    source.getServer(), operatorId(source), operatorName(source), true, null, kingdom, targetUuid, playerName);
            if (outcome.ok()) AdminGovernanceService.commitRollbackSnapshot(source.getServer(), before);
            return sendOutcome(source, outcome);
        }
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        SettlementView sv = found.get();
        String fp = "sov.transfer.s|" + sv.id() + "|" + targetUuid;
        String cmd = "/kingdoms admin sovereign transfer settlement " + quoteArg(sv.slug().toString()) + " " + selector + " confirm";
        if (!verifyOrPrompt(source, "sovereign.transfer", fp, token,
                "Transfer sovereignty of settlement " + sv.displayName() + " to " + playerName + offlineNote + " (pins override)?", cmd)) {
            return token == null ? 1 : 0;
        }
        var before = AdminGovernanceService.captureBeforeRollback(source.getServer(), "sovereign.transfer",
                sv.displayName(), sv, sv.kingdomId().toString(), operatorName(source));
        var outcome = AdminGovernanceService.transferSovereign(
                source.getServer(), operatorId(source), operatorName(source), false, sv, "", targetUuid, playerName);
        if (outcome.ok()) AdminGovernanceService.commitRollbackSnapshot(source.getServer(), before);
        return sendOutcome(source, outcome);
    }

    private static int listOffices(CommandSourceStack source, String kingdom) {
        AdminGovernanceService.listOffices(source.getServer(), kingdom)
                .forEach(line -> source.sendSuccess(() -> line, false));
        return 1;
    }

    private static int assignOffice(CommandContext<CommandSourceStack> ctx, String settlementQuery) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
        String office = ResourceLocationArgument.getId(ctx, "office").toString();
        Entity entity = EntityArgument.getEntity(ctx, "entity");
        SettlementView scope = null;
        if (settlementQuery != null) {
            var found = resolveSettlement(source, settlementQuery);
            if (found.isEmpty()) return 0;
            scope = found.get();
        }
        Politics.Person holder = new Politics.Person(entity.getUUID(), entity instanceof Player ? Politics.Kind.PLAYER : Politics.Kind.NPC);
        return sendOutcome(source, AdminGovernanceService.assignOffice(
                source.getServer(), operatorId(source), operatorName(source), kingdom, office, scope, holder, entity.getName().getString()));
    }

    private static int removeOffice(CommandContext<CommandSourceStack> ctx, String settlementQuery) {
        CommandSourceStack source = ctx.getSource();
        String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
        String office = ResourceLocationArgument.getId(ctx, "office").toString();
        SettlementView scope = null;
        if (settlementQuery != null) {
            var found = resolveSettlement(source, settlementQuery);
            if (found.isEmpty()) return 0;
            scope = found.get();
        }
        return sendOutcome(source, AdminGovernanceService.removeOffice(
                source.getServer(), operatorId(source), operatorName(source), kingdom, office, scope));
    }

    private static int assignRealmRole(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        CommandSourceStack source = ctx.getSource();
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        String role = StringArgumentType.getString(ctx, "role");
        Entity entity = EntityArgument.getEntity(ctx, "entity");
        return sendOutcome(source, AdminGovernanceService.assignRealmRole(
                source.getServer(), operatorId(source), operatorName(source), found.get(), role,
                entity.getUUID(), entity.getName().getString(), entity instanceof Player));
    }

    private static int removeRealmRole(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        String role = StringArgumentType.getString(ctx, "role");
        return sendOutcome(source, AdminGovernanceService.removeRealmRole(
                source.getServer(), operatorId(source), operatorName(source), found.get(), role));
    }

    private static int forceNative(CommandContext<CommandSourceStack> ctx, boolean kingdomScope, String token) {
        CommandSourceStack source = ctx.getSource();
        if (kingdomScope) {
            String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
            String fp = "override.native.k|" + kingdom;
            String cmd = "/kingdoms admin override force-native kingdom " + kingdom + " confirm";
            if (!verifyOrPrompt(source, "override.force_native", fp, token,
                    "Override MCA Capitals governance for kingdom " + kingdom + " and force native MCA: Kingdoms sovereignty?", cmd)) {
                return token == null ? 1 : 0;
            }
            return sendOutcome(source, AdminGovernanceService.forceNative(
                    source.getServer(), operatorId(source), operatorName(source), true, null, kingdom, "operator force-native"));
        }
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        SettlementView sv = found.get();
        String fp = "override.native.s|" + sv.id();
        String cmd = "/kingdoms admin override force-native settlement " + quoteArg(sv.slug().toString()) + " confirm";
        if (!verifyOrPrompt(source, "override.force_native", fp, token,
                "Override MCA Capitals governance for settlement " + sv.displayName() + " and force native MCA: Kingdoms sovereignty?", cmd)) {
            return token == null ? 1 : 0;
        }
        return sendOutcome(source, AdminGovernanceService.forceNative(
                source.getServer(), operatorId(source), operatorName(source), false, sv, "", "operator force-native"));
    }

    private static int forceCapitals(CommandContext<CommandSourceStack> ctx) {
        CommandSourceStack source = ctx.getSource();
        String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
        String rawCap = StringArgumentType.getString(ctx, "capital");
        UUID capitalId;
        try {
            capitalId = UUID.fromString(rawCap);
        } catch (IllegalArgumentException bad) {
            source.sendFailure(t("command.mcakingdoms.admin.error.invalid_uuid", "Invalid UUID: %s", rawCap));
            return 0;
        }
        return sendOutcome(source, AdminGovernanceService.forceCapitals(
                source.getServer(), operatorId(source), operatorName(source), kingdom, capitalId));
    }

    private static int clearOverride(CommandContext<CommandSourceStack> ctx, boolean kingdomScope) {
        CommandSourceStack source = ctx.getSource();
        if (kingdomScope) {
            String kingdom = ResourceLocationArgument.getId(ctx, "kingdom").toString();
            return sendOutcome(source, AdminGovernanceService.clearOverride(
                    source.getServer(), operatorId(source), operatorName(source), true, null, kingdom));
        }
        var found = resolveSettlement(source, SettlementSelectorArgument.getSettlement(ctx, "settlement"));
        if (found.isEmpty()) return 0;
        return sendOutcome(source, AdminGovernanceService.clearOverride(
                source.getServer(), operatorId(source), operatorName(source), false, found.get(), ""));
    }

    private static String repairFingerprint(List<String> conflicts) {
        return "repair|" + dev.otectus.mcakingdoms.politics.GovernmentService.hash(String.join("\n", conflicts));
    }

    private static int repairPreview(CommandSourceStack source) {
        MinecraftServer server = source.getServer();
        List<String> conflicts = AdminGovernanceService.collectConflicts(server);
        if (conflicts.isEmpty()) {
            source.sendSuccess(() -> t("command.mcakingdoms.admin.repair.preview.clean",
                    "Authority repair preview: no conflicts or stale bindings need repair.")
                    .copy().withStyle(ChatFormatting.GREEN), false);
            return 1;
        }
        source.sendSuccess(() -> t("command.mcakingdoms.admin.repair.preview.header",
                "Authority repair preview: %s issue(s) found. Confirm to reconcile Capitals, Politics, Living Realms, Blueprint, and Warfare.",
                conflicts.size()).copy().withStyle(ChatFormatting.GOLD), false);
        for (String c : conflicts) {
            source.sendSuccess(() -> Component.literal("  • " + c).withStyle(ChatFormatting.YELLOW), false);
        }
        verifyOrPrompt(source, "repair.apply", repairFingerprint(conflicts), null,
                "Apply full authority reconciliation and release stale non-governing Capitals bindings?",
                "/kingdoms admin repair apply");
        return conflicts.size();
    }

    private static int repairApply(CommandSourceStack source, String token) {
        List<String> conflicts = AdminGovernanceService.collectConflicts(source.getServer());
        if (conflicts.isEmpty() && token == null) {
            source.sendSuccess(() -> t("command.mcakingdoms.admin.repair.preview.clean",
                    "Authority repair preview: no conflicts or stale bindings need repair.")
                    .copy().withStyle(ChatFormatting.GREEN), false);
            return 1;
        }
        if (!verifyOrPrompt(source, "repair.apply", repairFingerprint(conflicts), token,
                "Apply full authority reconciliation and release stale non-governing Capitals bindings?",
                "/kingdoms admin repair apply")) {
            return token == null ? 1 : 0;
        }
        int count = AdminGovernanceService.repairAll(source.getServer(), operatorId(source), operatorName(source));
        source.sendSuccess(() -> t("command.mcakingdoms.admin.repair.applied",
                "Authority repair completed: %s change(s) applied across Capitals, Politics, Living Realms, Blueprint, and Warfare.",
                count), true);
        return 1;
    }

    private static int repairSettlement(CommandSourceStack source, String query) {
        var found = resolveSettlement(source, query);
        if (found.isEmpty()) return 0;
        return sendOutcome(source, AdminGovernanceService.repairSettlement(
                source.getServer(), operatorId(source), operatorName(source), found.get()));
    }
}
