package dev.otectus.mcakingdoms.factions.organization;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.otectus.mcakingdoms.api.factions.organization.OrganizationApi;
import dev.otectus.mcakingdoms.api.factions.organization.OrganizationLifecycleResult;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.UuidArgument;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/** Authenticated user surface for durable organization lifecycle transactions. */
public final class OrganizationLifecycleCommands {
    private OrganizationLifecycleCommands() { }

    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        var lifecycle=Commands.literal("lifecycle");
        lifecycle.then(Commands.literal("status").then(Commands.argument("organization",ResourceLocationArgument.id()).executes(c->{
            var service=OrganizationApi.get(c.getSource().getServer());var id=ResourceLocationArgument.getId(c,"organization");
            var resolved=service.resolve(id);var view=service.lifecycle(id);
            c.getSource().sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.guild.lifecycle.status", "%s -> %s%s",
                    id.toString(),
                    resolved.<Object>map(Object::toString).orElseGet(() -> Component.translatableWithFallback("command.mcakingdoms.guild.lifecycle.unavailable", "unavailable")),
                    view.<Object>map(value -> Component.translatableWithFallback("command.mcakingdoms.guild.lifecycle.view", " | %s | %s | revision %s",
                            dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(value.state()), value.displayName(), value.revision())).orElse("")),false);return resolved.isPresent()?1:0;
        })));
        lifecycle.then(Commands.literal("found").then(Commands.argument("organization",ResourceLocationArgument.id())
                .then(Commands.argument("template",ResourceLocationArgument.id()).then(Commands.argument("kingdom",StringArgumentType.word())
                .then(Commands.argument("revision",LongArgumentType.longArg(0)).then(Commands.argument("name",StringArgumentType.greedyString()).executes(c->{
                    var player=c.getSource().getPlayerOrException();return show(c.getSource(),OrganizationApi.get(player.getServer()).found(player,
                            ResourceLocationArgument.getId(c,"organization"),ResourceLocationArgument.getId(c,"template"),
                            StringArgumentType.getString(c,"kingdom"),StringArgumentType.getString(c,"name"),LongArgumentType.getLong(c,"revision")));
                })))))));
        lifecycle.then(Commands.literal("merge").then(Commands.literal("propose").then(Commands.argument("source",ResourceLocationArgument.id())
                .then(Commands.argument("target",ResourceLocationArgument.id()).then(Commands.argument("revision",LongArgumentType.longArg(0)).executes(c->{
                    var player=c.getSource().getPlayerOrException();return show(c.getSource(),OrganizationApi.get(player.getServer()).proposeMerge(player,
                            ResourceLocationArgument.getId(c,"source"),ResourceLocationArgument.getId(c,"target"),LongArgumentType.getLong(c,"revision")));
                })))))
                .then(mergeAction("consent"))
                .then(mergeAction("opt_out"))
                .then(mergeAction("finalize"))
                .then(Commands.literal("novate").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("merge","merge").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("obligation","merge_obligation")
                        .then(Commands.argument("revision",LongArgumentType.longArg(0)).executes(c->{
                            var player=c.getSource().getPlayerOrException();return show(c.getSource(),OrganizationApi.get(player.getServer()).novateMergeObligation(player,
                                    dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"merge","merge"),dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"obligation","merge_obligation"),LongArgumentType.getLong(c,"revision")));
                        }))))));
        lifecycle.then(Commands.literal("dissolve").then(Commands.argument("organization",ResourceLocationArgument.id())
                .then(Commands.argument("revision",LongArgumentType.longArg(0)).executes(c->{
                    var player=c.getSource().getPlayerOrException();return show(c.getSource(),OrganizationApi.get(player.getServer()).dissolve(player,
                            ResourceLocationArgument.getId(c,"organization"),LongArgumentType.getLong(c,"revision")));
                }))));
        event.getDispatcher().register(Commands.literal("kingdoms").then(Commands.literal("guild").then(lifecycle)));
    }

    private static com.mojang.brigadier.builder.LiteralArgumentBuilder<net.minecraft.commands.CommandSourceStack> mergeAction(String action) {
        return Commands.literal(action).then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("merge","merge").then(Commands.argument("revision",LongArgumentType.longArg(0)).executes(c->{
            var player=c.getSource().getPlayerOrException();var service=OrganizationApi.get(player.getServer());var id=dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"merge","merge");long revision=LongArgumentType.getLong(c,"revision");
            return show(c.getSource(),switch(action){case "consent"->service.consentMerge(player,id,revision);case "opt_out"->service.optOutMerge(player,id,revision);default->service.finalizeMerge(player,id,revision);});
        })));
    }

    private static int show(net.minecraft.commands.CommandSourceStack source, OrganizationLifecycleResult result) {
        source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.guild.lifecycle.result", "%s: %s | revision %s",
                dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(result.status()),
                dev.otectus.mcakingdoms.civic.CivicText.reason(result.reason()), result.revision()),false);
        result.merge().ifPresent(value->source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.guild.lifecycle.merge",
                "Merge %s %s -> %s | %s | opt-outs %s",
                value.id().toString(), value.source().toString(), value.target().toString(),
                dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(value.state()), value.memberOptOuts().size()),false));
        result.obligations().forEach(value->source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.guild.lifecycle.blocking",
                "Blocking commission %s | player %s | quest %s",
                value.id().toString(), value.player().toString(), value.quest().toString()),false));
        return result.status()==OrganizationLifecycleResult.Status.APPLIED||result.status()==OrganizationLifecycleResult.Status.PENDING_CONSENT?1:0;
    }
}
