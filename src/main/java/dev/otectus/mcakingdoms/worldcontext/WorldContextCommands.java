package dev.otectus.mcakingdoms.worldcontext;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.arguments.UuidArgument;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.worldcontext.WorldContextApi;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;

import java.util.Set;

/** Player-facing route guide/ledger and tightly scoped operator authorship. */
@EventBusSubscriber(modid=McaKingdomsApi.MOD_ID)
public final class WorldContextCommands {
    private WorldContextCommands(){ }
    @SubscribeEvent public static void register(RegisterCommandsEvent event){
        var node = event.getDispatcher().register(Commands.literal("kingdoms-world")
                .then(Commands.literal("sites").executes(c->sites(c.getSource(),0))
                        .then(Commands.argument("page",IntegerArgumentType.integer(0,1562)).executes(c->sites(c.getSource(),IntegerArgumentType.getInteger(c,"page")))))
                .then(Commands.literal("routes").executes(c->routes(c.getSource(),0))
                        .then(Commands.argument("page",IntegerArgumentType.integer(0,1562)).executes(c->routes(c.getSource(),IntegerArgumentType.getInteger(c,"page")))))
                .then(Commands.literal("encounters").executes(c->encounters(c.getSource(),0))
                        .then(Commands.argument("page",IntegerArgumentType.integer(0,1562)).executes(c->encounters(c.getSource(),IntegerArgumentType.getInteger(c,"page")))))
                .then(Commands.literal("route").then(Commands.literal("start").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("id","route")
                        .executes(c->{var player=c.getSource().getPlayerOrException();var result=api(player).beginRoute(player,dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"id","route"));
                            c.getSource().sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.route_result","Route: %s",result.reason()),false);return result.allowed()?1:0;}))))
                .then(Commands.literal("resource").then(Commands.literal("request").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("site","site")
                        .then(Commands.argument("commodity",ResourceLocationArgument.id()).executes(c->{var player=c.getSource().getPlayerOrException();
                            var result=api(player).requestNeutralResourceAccess(player,dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"site","site"),ResourceLocationArgument.getId(c,"commodity"));
                            c.getSource().sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.resource_result","Resource access: %s",result.reason()),false);return result.allowed()?1:0;})))))
                .then(Commands.literal("author").requires(s->s.hasPermission(2))
                        .then(Commands.literal("site").then(Commands.argument("role",StringArgumentType.word()).executes(c->{var player=c.getSource().getPlayerOrException();
                            var id=service(player).authorSite(player,StringArgumentType.getString(c,"role"));c.getSource().sendSuccess(()->id
                                    .map(v->Component.translatableWithFallback("command.mcakingdoms.world.site_authored","Authored site %s; a player must discover it in person.",v.toString()))
                                    .orElseGet(()->Component.translatableWithFallback("command.mcakingdoms.world.site_denied","Site was not saved.")),false);return id.isPresent()?1:0;})))
                        .then(Commands.literal("route").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("fromInstitution","institution").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("toInstitution","institution").executes(c->{
                            var player=c.getSource().getPlayerOrException();var id=service(player).authorRoute(player,dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"fromInstitution","institution"),dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"toInstitution","institution"));
                            c.getSource().sendSuccess(()->id
                                    .map(v->Component.translatableWithFallback("command.mcakingdoms.world.route_authored","Authored checkpoint route %s",v.toString()))
                                    .orElseGet(()->Component.translatableWithFallback("command.mcakingdoms.world.route_denied","Route denied: both operational institutions and nearby discovered sites are required.")),false);return id.isPresent()?1:0;}))))
                        .then(Commands.literal("resource").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("site","site").then(dev.otectus.mcakingdoms.interaction.NamedTargets.argument("returnSite","site")
                                .then(Commands.argument("commodity",ResourceLocationArgument.id()).then(Commands.argument("excluded",ResourceLocationArgument.id()).executes(c->{var player=c.getSource().getPlayerOrException();
                                    boolean ok=service(player).authorNeutralResource(player,dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"site","site"),dev.otectus.mcakingdoms.interaction.NamedTargets.uuid(c,"returnSite","site"),
                                            Set.of(ResourceLocationArgument.getId(c,"commodity")),Set.of(ResourceLocationArgument.getId(c,"excluded")));
                                    c.getSource().sendSuccess(()->ok
                                            ?Component.translatableWithFallback("command.mcakingdoms.world.neutral_saved","Neutral access saved with an independent return site.")
                                            :Component.translatableWithFallback("command.mcakingdoms.world.neutral_denied","Neutral access denied; both sites must be discovered and the resource site must be outside a settlement."),false);return ok?1:0;}))))))));
        event.getDispatcher().register(Commands.literal("kingdoms").then(Commands.literal("world").redirect(node))); // shared "/kingdoms world" root
    }
    private static int sites(net.minecraft.commands.CommandSourceStack source,int page)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        var player=source.getPlayerOrException();var values=api(player).sites(player,page*16,16);
        source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.sites_header","Known world sites (%s)",values.size()),false);
        values.forEach(v->source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.site_row","%s %s %s %s%s",
                v.id().toString(),v.role(),v.dimension().toString(),v.position().toShortString(),
                v.contested()?Component.translatableWithFallback("command.mcakingdoms.world.site_contested"," [contested]")
                        :v.controller().isBlank()?Component.empty()
                        :Component.translatableWithFallback("command.mcakingdoms.world.site_controller"," [controller %s]",v.controller())),false));return values.size();
    }
    private static int routes(net.minecraft.commands.CommandSourceStack source,int page)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        var player=source.getPlayerOrException();var values=api(player).routes(player,page*16,16);
        source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.routes_header","Known institution routes (%s)",values.size()),false);
        values.forEach(v->source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.route_row","%s checkpoint %s/%s %s",
                v.id().toString(),v.nextCheckpoint()+1,v.checkpoints().size(),v.status()),false));return values.size();
    }
    private static int encounters(net.minecraft.commands.CommandSourceStack source,int page)throws com.mojang.brigadier.exceptions.CommandSyntaxException{
        var player=source.getPlayerOrException();var values=api(player).encounters(player,page*16,16);
        source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.encounters_header","Proven encounter contributions (%s)",values.size()),false);
        values.forEach(v->source.sendSuccess(()->Component.translatableWithFallback("command.mcakingdoms.world.encounter_row","%s contribution %s repeat %s receipt %s",
                v.encounter().toString(),v.contribution(),v.repeat(),v.receipt().toString()),false));return values.size();
    }
    private static WorldContextApi.Provider api(net.minecraft.server.level.ServerPlayer player){return WorldContextApi.get(player.getServer()).orElseThrow(()->new IllegalStateException("World context unavailable"));}
    private static WorldContextService service(net.minecraft.server.level.ServerPlayer player){var provider=api(player);if(provider instanceof WorldContextService service)return service;throw new IllegalStateException("World context provider unavailable");}
}
