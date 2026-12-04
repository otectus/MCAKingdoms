package dev.otectus.mcakingdoms.external;

import com.mojang.brigadier.context.CommandContext;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireCultures;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireProvider;
import dev.otectus.mcakingdoms.compat.minecolonies.MinecoloniesProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.Locale;

/**
 * {@code /kingdoms external status|list}, for operators: each settlement provider's state, the Millénaire culture mapping
 * and its skipped files, and every external settlement the providers report (key, name, kingdom and how it was decided).
 * Read-only.
 */
public final class ExternalCommands {
    static final int LIST_LIMIT = 64;

    private ExternalCommands() {
    }

    private static Component t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("external.mcakingdoms." + key, fallback, args);
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("kingdoms").then(Commands.literal("external").requires(source -> source.hasPermission(2))
                .then(Commands.literal("status").executes(ExternalCommands::status))
                .then(Commands.literal("list").executes(ExternalCommands::list))));
    }

    private static void provider(CommandContext<CommandSourceStack> c, ProviderStatus status) {
        c.getSource().sendSuccess(() -> t("command.provider", "%s: %s %s %s", status.mod(), status.readiness().name().toLowerCase(Locale.ROOT),
                status.version().isEmpty() ? "-" : status.version(), status.reason()), false);
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        provider(c, MillenaireProvider.status());
        provider(c, MinecoloniesProvider.status());
        var mapping = MillenaireCultures.INSTANCE.current();
        c.getSource().sendSuccess(() -> t("command.mapping", "Millénaire culture mapping: %s cultures, %s village types.", mapping.cultures().size(), mapping.villageTypes().size()), false);
        for (String problem : mapping.problems()) c.getSource().sendSuccess(() -> t("command.problem", "  skipped %s", problem), false);
        var data = ExternalSettlementData.get(c.getSource().getServer());
        if (!data.writable()) c.getSource().sendSuccess(() -> t("command.read_only", "Store: %s", data.diagnostic()), false);
        c.getSource().sendSuccess(() -> t("command.vetoed", "Automatic recognitions left to other mods since start: %s.", Settlements.vetoedCount()), false);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        int shown = 0, total = 0;
        for (var level : c.getSource().getServer().getAllLevels())
            for (ExternalSettlement s : ExternalSettlementsApi.all(level)) {
                total++;
                if (shown++ >= LIST_LIMIT) continue;
                c.getSource().sendSuccess(() -> t("command.entry", "%s · %s · %s %s · %s", s.key(), s.displayName(),
                        s.kingdom().map(Object::toString).orElse("-"), s.affiliation().name().toLowerCase(Locale.ROOT), s.center().toShortString()), false);
            }
        int count = total;
        c.getSource().sendSuccess(() -> t("command.total", "%s external settlement(s); at most %s are listed.", count, LIST_LIMIT), false);
        return 1;
    }
}
