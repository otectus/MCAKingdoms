package dev.otectus.mcakingdoms.external;

import com.mojang.brigadier.context.CommandContext;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireCultures;
import dev.otectus.mcakingdoms.compat.millenaire.MillenaireProvider;
import dev.otectus.mcakingdoms.compat.minecolonies.MinecoloniesProvider;
import dev.otectus.mcakingdoms.compat.valarian.ValarianFactions;
import dev.otectus.mcakingdoms.compat.valarian.ValarianProvider;
import dev.otectus.mcakingdoms.compat.warringnations.WarringNationsBridge;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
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
                .then(Commands.literal("list").executes(ExternalCommands::list))
                .then(Commands.literal("nations").executes(ExternalCommands::nations))
                .then(Commands.literal("overlap").executes(ExternalCommands::overlapHere))));
    }

    private static void provider(CommandContext<CommandSourceStack> c, ProviderStatus status) {
        c.getSource().sendSuccess(() -> t("command.provider", "%s: %s %s %s", status.mod(), status.readiness().name().toLowerCase(Locale.ROOT),
                status.version().isEmpty() ? "-" : status.version(), status.reason()), false);
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        provider(c, MillenaireProvider.status());
        provider(c, MinecoloniesProvider.status());
        provider(c, ValarianProvider.status());
        var wn = WarringNationsBridge.status(c.getSource().getServer());
        c.getSource().sendSuccess(() -> t("command.provider", "%s: %s %s %s", wn.providerId(),
                wn.availability().name().toLowerCase(Locale.ROOT), wn.version().isEmpty() ? "-" : wn.version(), wn.diagnostic()), false);
        var valMap = ValarianFactions.INSTANCE.current();
        c.getSource().sendSuccess(() -> t("command.valarian_mapping", "Valarian structure mapping: %s structure(s), %s skipped file(s).",
                valMap.structures().size(), valMap.problems().size()), false);
        for (String problem : valMap.problems()) c.getSource().sendSuccess(() -> t("command.problem", "  skipped %s", problem), false);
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

    private static int nations(CommandContext<CommandSourceStack> c) {
        var server = c.getSource().getServer();
        var info = WarringNationsBridge.status(server);
        if (!info.ready()) {
            c.getSource().sendSuccess(() -> t("command.warringnations.unavailable",
                    "Warring Nations context (%s): %s", info.availability().name().toLowerCase(Locale.ROOT), info.diagnostic()), false);
            return 1;
        }
        var nations = WarringNationsBridge.nations(server);
        var wars = WarringNationsBridge.activeWars(server);
        c.getSource().sendSuccess(() -> t("command.warringnations.header",
                "Warring Nations %s (read-only): %s nation(s), %s active war(s).",
                info.version(), nations.size(), wars.size()), false);
        int shown = 0;
        for (var n : nations) {
            if (shown++ >= LIST_LIMIT) break;
            c.getSource().sendSuccess(() -> Component.literal("  • " + n.displayLabel()
                    + " (id=" + n.nationId() + ", members=" + n.memberCount()
                    + ", claims=" + n.claimCount() + (n.atWar() ? ", AT WAR" : "") + ")"), false);
        }
        for (var w : wars) {
            c.getSource().sendSuccess(() -> Component.literal("  [War] " + w.attackerName() + " vs " + w.defenderName()
                    + " (" + w.phase() + ", " + w.attackerScore() + "-" + w.defenderScore() + ")"), false);
        }
        return 1;
    }

    private static int overlapHere(CommandContext<CommandSourceStack> c) {
        var server = c.getSource().getServer();
        var sett = McaKingdomsApi.get(server).getSettlementAt(c.getSource().getLevel(), BlockPos.containing(c.getSource().getPosition()));
        if (sett.isEmpty()) {
            c.getSource().sendFailure(t("command.warringnations.no_settlement", "Stand inside a recognized settlement to inspect external claim overlap."));
            return 0;
        }
        var ov = WarringNationsBridge.overlapForSettlement(server, sett.get());
        if (ov.status() != ExternalPoliticalContext.ProviderAvailability.READY) {
            c.getSource().sendSuccess(() -> t("command.warringnations.unavailable",
                    "Warring Nations context (%s): %s", ov.status().name().toLowerCase(Locale.ROOT), ov.diagnostic()), false);
            return 1;
        }
        if (ov.overlap() == ExternalPoliticalContext.OverlapKind.UNCLAIMED) {
            c.getSource().sendSuccess(() -> t("command.warringnations.unclaimed",
                    "%s: unclaimed in Warring Nations (%s chunk(s) checked; read-only association evidence).",
                    sett.get().displayName(), ov.totalSettlementChunks()), false);
            return 1;
        }
        String summary = String.join(", ", ov.overlappingNations().stream()
                .map(n -> n.displayLabel() + " [" + ov.claimedChunksByNation().getOrDefault(n.nationId(), 0) + "/" + ov.totalSettlementChunks() + " chunks]")
                .toList());
        c.getSource().sendSuccess(() -> t("command.warringnations.overlap",
                "%s · Warring Nations overlap (%s, read-only): %s. Native settlement identity, culture, and governance are unchanged.",
                sett.get().displayName(), ov.overlap().name().toLowerCase(Locale.ROOT), summary), false);
        return 1;
    }
}
