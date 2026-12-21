package dev.otectus.mcakingdoms.civic;

import dev.otectus.mcakingdoms.api.factions.organization.OrganizationApi;
import dev.otectus.mcakingdoms.compat.recruits.RecruitsObservation;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;

public final class CivicCommands {
    private CivicCommands() { }
    @SubscribeEvent public static void register(RegisterCommandsEvent event) {
        registerServices(event);
        event.getDispatcher().register(Commands.literal("kingdoms")
            .then(Commands.literal("guild")
                .executes(c -> {
                    var player=c.getSource().getPlayerOrException(); var service=OrganizationApi.get(player.getServer());
                    var own=service.ownSnapshot(player);
                    c.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.civic.guilds_summary",
                            "Guilds: %s. Citizenship and military allegiance remain separate.", service.definitions().size()),false);
                    for(var definition:service.definitions()) {
                        var membership=own.memberships().stream().filter(m -> m.organizationId().equals(definition.id())).findFirst();
                        c.getSource().sendSuccess(() -> membership
                                .map(m -> Component.translatableWithFallback("command.mcakingdoms.civic.membership",
                                        "%s: %s, standing %s, deeds %s",
                                        definition.id().toString(), dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(m.status()), m.standing(), m.deedCount()))
                                .orElseGet(() -> Component.translatableWithFallback("command.mcakingdoms.civic.unaffiliated",
                                        "%s: unaffiliated", definition.id().toString())),false);
                    }
                    return 1;
                })
                .then(Commands.literal("join").then(Commands.argument("organization",ResourceLocationArgument.id())
                    .suggests((c,b) -> SharedSuggestionProvider.suggestResource(OrganizationApi.get(c.getSource().getServer()).definitions().stream().map(d -> d.id()),b))
                    .executes(c -> {
                        var result=OrganizationApi.get(c.getSource().getServer()).join(c.getSource().getPlayerOrException(),ResourceLocationArgument.getId(c,"organization"));
                        c.getSource().sendSuccess(() -> CivicText.reason(result.reason()),false); return result.applied()?1:0;
                    })))
                .then(Commands.literal("leave").then(Commands.argument("organization",ResourceLocationArgument.id()).executes(c -> {
                    var result=OrganizationApi.get(c.getSource().getServer()).leave(c.getSource().getPlayerOrException(),ResourceLocationArgument.getId(c,"organization"));
                    c.getSource().sendSuccess(() -> CivicText.reason(result.reason()),false); return result.applied()?1:0;
                })))
                .then(Commands.literal("explain").then(Commands.argument("organization",ResourceLocationArgument.id())
                    .then(Commands.argument("permission",ResourceLocationArgument.id()).executes(c -> {
                        var result=OrganizationApi.get(c.getSource().getServer()).explainOwn(c.getSource().getPlayerOrException(),ResourceLocationArgument.getId(c,"organization"),ResourceLocationArgument.getId(c,"permission"));
                        var explanation=Component.translatableWithFallback("command.mcakingdoms.civic.explain_prefix", "%s: ",
                                dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(result.decision()));
                        result.reasons().forEach(reason -> explanation.append(CivicText.reason(reason)).append(" "));
                        c.getSource().sendSuccess(() -> explanation,false); return 1;
                    })))))
            .then(Commands.literal("military").then(Commands.literal("here").executes(c -> {
                var view=RecruitsObservation.here(c.getSource().getPlayerOrException());
                c.getSource().sendSuccess(() -> view.claimId().isEmpty()
                        ? Component.translatableWithFallback("command.mcakingdoms.civic.recruits_here", "Recruits: %s %s", view.status().name(), view.version())
                        : Component.translatableWithFallback("command.mcakingdoms.civic.recruits_here_claim", "Recruits: %s %s | owner %s | siege %s",
                                view.status().name(), view.version(), view.ownerId(), view.underSiege()),false); return 1;
            })))
            .then(Commands.literal("integrations").requires(s -> s.hasPermission(2)).executes(c -> {
                for(String id:dev.otectus.mcakingdoms.interaction.StandingTasks.INTEGRATIONS) {
                    var mod=ModList.get().getModContainerById(id);
                    c.getSource().sendSuccess(() -> mod
                            .map(m -> Component.translatableWithFallback("command.mcakingdoms.civic.mod_installed", "%s: installed %s", id, m.getModInfo().getVersion().toString()))
                            .orElseGet(() -> Component.translatableWithFallback("command.mcakingdoms.civic.mod_absent", "%s: absent", id)),false);
                }
                for(var row:dev.otectus.mcakingdoms.integration.ProviderMatrix.rows(c.getSource().getServer()))c.getSource().sendSuccess(() -> Component.translatableWithFallback(
                        "command.mcakingdoms.civic.provider_row", "%s: tested %s; capabilities [%s]; effects [%s]; owner: %s%s",
                        row.mod(), row.tested(), row.capabilities(), row.effects(), row.owner(),
                        row.diagnostic().isEmpty() ? "" : "; " + row.diagnostic()),false);
                c.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.civic.network_diag", "Civic network: %s",
                        CivicRuntime.get(c.getSource().getServer()).diagnostic()),false);
                var knowledge=dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.getSource().getServer());
                c.getSource().sendSuccess(() -> knowledge.writable()
                        ? Component.translatableWithFallback("command.mcakingdoms.civic.discovery_available", "Discovery storage: available")
                        : Component.literal(knowledge.diagnostic()),false);
                c.getSource().sendSuccess(() -> Component.translatableWithFallback("interaction.mcakingdoms.integrations.recruits","Recruits: the military bridge is gated to exactly Recruits 1.15.2; any other version runs with the integration off."),false);
                c.getSource().sendSuccess(() -> Component.translatableWithFallback("interaction.mcakingdoms.integrations.note","Installed is not the same as usable. Guild quest credit needs MCA Quests' completion receipts. Run /kingdoms health for the capabilities that bound."),false); return 1;
            })));
    }
    private static int result(net.minecraft.commands.CommandSourceStack source,CivicService.Result result) {
        source.sendSuccess(()->CivicText.reason(result.reason()),false);
        result.settlement().flatMap(dev.otectus.mcakingdoms.api.McaKingdomsApi.get(source.getServer())::getSettlement)
                .ifPresent(s->source.sendSuccess(()->Component.translatable("civic.introduction_destination",s.displayName(),s.anchor().toShortString()),false));
        return result.success()?1:0;
    }
    private static void registerServices(RegisterCommandsEvent event) {
        var guild=Commands.literal("guild");
        guild.then(Commands.literal("qualify").then(Commands.argument("kind",com.mojang.brigadier.arguments.StringArgumentType.word())
                .suggests((c,b)->net.minecraft.commands.SharedSuggestionProvider.suggest(new String[]{"skill_level","deity","race","lore_collected"},b))
                .then(Commands.argument("subject",com.mojang.brigadier.arguments.StringArgumentType.string())
                .then(Commands.argument("minimum",com.mojang.brigadier.arguments.IntegerArgumentType.integer(0,1000000)).executes(c->{
                    var p=c.getSource().getPlayerOrException();
                    try {
                        var kind=dev.otectus.mcakingdoms.api.progression.ProgressionPredicate.Kind.valueOf(com.mojang.brigadier.arguments.StringArgumentType.getString(c,"kind").toUpperCase(java.util.Locale.ROOT));
                        var q=new dev.otectus.mcakingdoms.api.progression.ProgressionPredicate(kind,com.mojang.brigadier.arguments.StringArgumentType.getString(c,"subject"),com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c,"minimum"));
                        var answer=dev.otectus.mcakingdoms.api.progression.ProgressionApi.evaluate(p,q);
                        c.getSource().sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.civic.qualify_result", "%s: %s (%s)",
                                answer.status().name(),
                                answer.matches()
                                        ? Component.translatableWithFallback("command.mcakingdoms.civic.qualified", "qualified")
                                        : Component.translatableWithFallback("command.mcakingdoms.civic.not_qualified", "not qualified"),
                                CivicText.reason(answer.reason())),false);
                        return answer.matches()?1:0;
                    } catch(IllegalArgumentException failure) { c.getSource().sendFailure(Component.translatableWithFallback("command.mcakingdoms.guild.qualify_invalid", "Unknown qualification kind or invalid predicate."));return 0; }
                })))));

        for(String action:new String[]{"introduction","commissions","hospitality","workshop"}) guild.then(Commands.literal(action)
                .then(Commands.argument("organization",ResourceLocationArgument.id()).executes(c->{
                    var p=c.getSource().getPlayerOrException();var service=CivicRuntime.get(p.getServer());
                    var npc=service.nearbyContact(p,ResourceLocationArgument.getId(c,"organization"));
                    return result(c.getSource(),npc.isEmpty()?CivicService.Result.deny("civic.contact_unavailable"):
                            action.equals("introduction")?service.introduction(p,npc.get()):action.equals("hospitality")?service.hospitality(p,npc.get()):action.equals("workshop")?service.workshop(p,npc.get()):service.commissions(p,npc.get()));
                })));
        guild.then(Commands.literal("chapters").executes(c->{
            var p=c.getSource().getPlayerOrException();
            for(var chapter:CivicRuntime.get(p.getServer()).knownChapters(p,0))c.getSource().sendSuccess(()->Component.translatableWithFallback(
                    "command.mcakingdoms.civic.chapter_row", "%s | %s | %s | %s | contacts %s",
                    chapter.id().toString(), chapter.organization().toString(), chapter.settlementName(),
                    dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(chapter.status()), chapter.contacts()),false);
            return 1;
        }));
        guild.then(Commands.literal("institutions").executes(c->{
            var p=c.getSource().getPlayerOrException();
            for(var institution:dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi.get(p.getServer()).knownInstitutions(p,0,32))
                c.getSource().sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.civic.institution_row", "%s | %s | %s",
                        institution.id().toString(), institution.type().toString(),
                        dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(institution.status())),false);
            return 1;
        }));
        guild.then(Commands.literal("charter").then(Commands.argument("organization",ResourceLocationArgument.id())
                .then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("institution","institution").executes(c->{
                    var p=c.getSource().getPlayerOrException();return result(c.getSource(),CivicRuntime.get(p.getServer()).charter(p,
                            ResourceLocationArgument.getId(c,"organization"),dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"institution","institution")));
                }))));
        guild.then(Commands.literal("appoint").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("chapter","chapter")
                .then(Commands.argument("npc",net.minecraft.commands.arguments.EntityArgument.entity()).executes(c->{
                    var p=c.getSource().getPlayerOrException();return result(c.getSource(),CivicRuntime.get(p.getServer()).appoint(p,
                            dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"chapter","chapter"),net.minecraft.commands.arguments.EntityArgument.getEntity(c,"npc")));
                }))));
        guild.then(Commands.literal("dismiss").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("npc","contact").executes(c->{
            var p=c.getSource().getPlayerOrException();return result(c.getSource(),CivicRuntime.get(p.getServer()).dismiss(p,
                    dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"npc","contact")));
        })));
        event.getDispatcher().register(Commands.literal("kingdoms").then(guild));
    }

}
