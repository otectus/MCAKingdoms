package dev.otectus.mcakingdoms.realm;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import dev.otectus.mcakingdoms.realm.model.Stores;
import dev.otectus.mcakingdoms.realm.world.*;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.List;

/**
 * {@code /kingdoms realm ...}: operator diagnostics and administrative conveniences for Living Realms (handoff 19.3).
 * Reading is safe to repeat; nothing here regenerates items, deletes disputed people or erases debts. Ordinary players
 * use Kingdom Tasks; the commands that read a player's own records are open to them too.
 */
public final class RealmCommands {
    private RealmCommands() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        var root = Commands.literal("realm");
        root.then(Commands.literal("status").requires(s -> s.hasPermission(2)).executes(c -> lines(c.getSource(), RealmViews.status(c.getSource().getServer()))));
        root.then(Commands.literal("here").executes(c -> {
            var player = c.getSource().getPlayerOrException();
            var realm = RealmService.realmAt(player.serverLevel(), player.blockPosition());
            if (realm.isEmpty()) return lines(c.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.view.no_realm", "No realm governs this place.")));
            var settlement = RealmService.settlementAt(player.serverLevel(), player.blockPosition()).orElseThrow();
            var out = new java.util.ArrayList<>(RealmViews.realm(c.getSource().getServer(), player, realm.get()));
            out.addAll(RealmViews.settlement(c.getSource().getServer(), player, settlement.id()));
            return lines(c.getSource(), out);
        }));
        root.then(Commands.literal("taxes").executes(c -> lines(c.getSource(), RealmViews.taxes(c.getSource().getServer(), c.getSource().getPlayerOrException())))
                .then(Commands.argument("player", EntityArgument.player()).requires(s -> s.hasPermission(2))
                        .executes(c -> lines(c.getSource(), RealmViews.taxes(c.getSource().getServer(), EntityArgument.getPlayer(c, "player"))))));
        root.then(Commands.literal("news").executes(c -> lines(c.getSource(), RealmViews.news(c.getSource().getServer(), c.getSource().getPlayerOrException(), 12))));
        root.then(Commands.literal("budget").executes(c -> {
            var player = c.getSource().getPlayerOrException();
            var realm = RealmService.realmAt(player.serverLevel(), player.blockPosition());
            return realm.map(r -> lines(c.getSource(), RealmViews.budget(c.getSource().getServer(), r)))
                    .orElseGet(() -> lines(c.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.view.no_realm", "No realm governs this place."))));
        }));
        root.then(Commands.literal("enroll").requires(s -> s.hasPermission(2)).then(Commands.argument("count", IntegerArgumentType.integer(1, 64)).executes(c -> {
            int n = RealmService.enroll(c.getSource().getServer(), IntegerArgumentType.getInteger(c, "count"));
            return lines(c.getSource(), List.of(Component.translatableWithFallback("command.mcakingdoms.realm.enrolled",
                    "Enrolled %s settlement(s) this run; enrollment is resumable and never repeats.", n)));
        })));
        root.then(Commands.literal("surrender").executes(c -> {
            try {
                JusticeService.surrender(c.getSource().getPlayerOrException());
                return lines(c.getSource(), List.of(Component.translatableWithFallback("realm.mcakingdoms.arrest.surrendered", "You surrendered and are detained. Pay what you owe to be released, or wait for review.")));
            } catch (Stores.Refusal refused) {
                c.getSource().sendFailure(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args));
                return 0;
            }
        }));
        event.getDispatcher().register(Commands.literal("kingdoms").then(root)
                .then(Commands.literal("work")
                        .then(Commands.literal("mark")
                                .then(Commands.literal("quarry").executes(c -> openMarkWorksite(c.getSource(), "QUARRY")))
                                .then(Commands.literal("field").executes(c -> openMarkWorksite(c.getSource(), "FARM"))))));
    }

    private static int openMarkWorksite(CommandSourceStack source, String kind)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        var player = source.getPlayerOrException();
        var server = source.getServer();
        var settlement = RealmService.settlementAt(player.serverLevel(), player.blockPosition());
        var realm = RealmService.realmAt(player.serverLevel(), player.blockPosition());
        if (settlement.isEmpty() || realm.isEmpty()) {
            source.sendFailure(Component.translatableWithFallback("realm.mcakingdoms.worksite.outside",
                    "Stand inside a recognized settlement to mark a worksite."));
            return 0;
        }
        if (!ProductionService.canManageWorksites(server, realm.get(), settlement.get().id(), player.getUUID())) {
            source.sendFailure(Component.translatableWithFallback("realm.mcakingdoms.refusal.power",
                    "You do not hold an office of this realm that may do this (%s).", "worksite"));
            return 0;
        }
        dev.otectus.mcakingdoms.interaction.InteractionNetwork.openTask(
                player, "realm.mark_worksite", "", "{\"kind\":\"" + kind + "\"}");
        source.sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.work.mark_opened",
                "Opened Mark a worksite (%s).", kind), false);
        return 1;
    }

    static int lines(CommandSourceStack source, List<Component> lines) {
        for (Component line : lines) source.sendSuccess(() -> line.copy().withStyle(style -> style.getColor() == null ? style.withColor(ChatFormatting.WHITE) : style), false);
        return lines.size();
    }
}
