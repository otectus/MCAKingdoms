package dev.otectus.mcakingdoms.command;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.otectus.mcakingdoms.interaction.ServerFacts;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /kingdoms}, {@code /kingdoms help [topic]} and {@code /kingdoms health}. Help prints syntax only: clicking a line
 * suggests it in the chat box and never runs it. Existing command trees and their parsing are unchanged.
 */
public final class KingdomsHelpCommands {
    private record Topic(String summary, List<String> syntax, boolean operator) { }

    /** Topic name to its syntax lines. Names with spaces are quoted; a new name at the end is typed without quotes. */
    private static final Map<String, Topic> TOPICS = topics();

    private KingdomsHelpCommands() {
    }

    private static Map<String, Topic> topics() {
        Map<String, Topic> topics = new LinkedHashMap<>();
        topics.put("quoting", new Topic("Quote a settlement or record name that contains spaces. A new name at the end of create or rename takes the rest of the line and is not quoted.",
                List.of("/kingdoms village info \"Old Bellmeadow\"", "/kingdoms village rename \"Old Bellmeadow\" New Bellmeadow"), false));
        topics.put("village", new Topic("Read settlements; operators also register, rename, reassign, lock, discover, merge, reconcile and inspect them.",
                List.of("/kingdoms village here", "/kingdoms village info [\"settlement name\"]", "/kingdoms village create [radius] [new name]",
                        "/kingdoms village rename \"settlement name\" <new name>", "/kingdoms village setkingdom \"settlement name\" <kingdom id>",
                        "/kingdoms village reclassify \"settlement name\"", "/kingdoms village lock|unlock \"settlement name\"",
                        "/kingdoms village discover [radiusChunks]", "/kingdoms village merge \"record to retire\" \"record to keep\"",
                        "/kingdoms village reconcile [radiusChunks]", "/kingdoms village debug [\"settlement name\"]"), false));
        topics.put("territory", new Topic("Inspect connected homelands and, for operators, preview layout changes or paged settlement reviews.",
                List.of("/kingdoms territory here", "/kingdoms territory inspect <dimension> <x> <z>",
                        "/kingdoms territory layout preview", "/kingdoms territory layout apply <token>",
                        "/kingdoms territory review [page]", "/kingdoms territory apply <token>"), false));
        topics.put("kingdom", new Topic("List the kingdoms and read one of them.", List.of("/kingdoms kingdom list", "/kingdoms kingdom info <kingdom id>"), false));
        topics.put("citizen", new Topic("Inspect or correct a person's civic origin and residence (operators).",
                List.of("/kingdoms citizen info <entity>", "/kingdoms citizen setorigin <entity> \"settlement name\"", "/kingdoms citizen setresidence <entity> \"settlement name\""), true));
        topics.put("politics", new Topic("Read governments; act through offices and mandates. Kingdom Tasks offers every action with named choices and a review.",
                List.of("/kingdoms politics inspect \"kingdom\" [tab]", "/kingdoms politics bootstrap \"kingdom\" \"capital\" \"constitution\" [leader]",
                        "/kingdoms politics appoint \"kingdom\" \"office\" <person> [\"settlement\"]", "/kingdoms politics propose \"kingdom\" \"other kingdom\" \"agreement\" <terms>",
                        "/kingdoms politics sign \"kingdom\" \"agreement\"", "/kingdoms politics election_open \"kingdom\" <first> <second>"), false));
        topics.put("guild", new Topic("Guild membership, requirements and chapter services.",
                List.of("/kingdoms guild", "/kingdoms guild join <organization id>", "/kingdoms guild explain <organization id> <permission id>",
                        "/kingdoms guild introduction|commissions|hospitality|workshop <organization id>", "/kingdoms guild chapters"), false));
        topics.put("faction", new Topic("Kingdom standing maintenance (operators).", List.of("/kingdoms faction diagnostics", "/kingdoms faction get <player> <kingdom id>",
                "/kingdoms faction migration dry_run"), true));
        topics.put("open", new Topic("Open the Kingdom Hub or a specific task directly on your client.",
                List.of("/kingdoms open", "/kingdoms open <task id>"), false));
        topics.put("residence", new Topic("Inspect, register, or move your civic residence after sleeping in a settlement bed.",
                List.of("/kingdoms residence", "/kingdoms residence register", "/kingdoms residence move [now]"), false));
        topics.put("realm", new Topic("Inspect Living Realms overview, news, budget, taxes, or surrender to a warrant.",
                List.of("/kingdoms realm here", "/kingdoms realm news", "/kingdoms realm budget", "/kingdoms realm taxes", "/kingdoms realm surrender"), false));
        topics.put("warfare", new Topic("Standalone Native Warfare (0.5.1), field commands, supply, and optional Recruits 1.15.2 campaigns.",
                List.of("/kingdoms warfare here", "/kingdoms contract …", "/kingdoms mobilization …", "/kingdoms world …"), false));
        topics.put("dynasty", new Topic("Inspect succession court and dynastic records (operators).",
                List.of("/kingdoms dynasty …"), true));
        topics.put("development", new Topic("Inspect and configure optional settlement development work.",
                List.of("/kingdoms development …"), false));
        topics.put("economy", new Topic("Living Realms treasury, stores, and tax administration (operators).",
                List.of("/kingdoms economy …"), true));
        topics.put("maintenance", new Topic("Settlement identity maintenance and performance diagnostics (operators).",
                List.of("/kingdoms maintenance identity", "/kingdoms maintenance perf"), true));
        topics.put("definitions", new Topic("Inspect loaded datapack definitions and validation reports (operators).",
                List.of("/kingdoms definitions reload", "/kingdoms definitions report"), true));
        topics.put("capitals", new Topic("Review and reconcile MCA Capitals crown interop mappings (operators).",
                List.of("/kingdoms capitals report"), true));
        topics.put("compat", new Topic("Inspect companion mod integrations such as Townstead and Waystones (operators).",
                List.of("/kingdoms compat townstead", "/kingdoms integrations"), true));
        topics.put("waystones", new Topic("Inspect and configure settlement naming for Waystones.",
                List.of("/kingdoms waystones status"), false));
        topics.put("external", new Topic("Inspect settlements from Millénaire and MineColonies, or pledge a colony.",
                List.of("/kingdoms external here", "/kingdoms external pledge <kingdom id>"), false));
        topics.put("livingvillages", new Topic("Inspect or administer Recruits: Living Villages realms and treaties.",
                List.of("/kingdoms livingvillages …"), false));
        topics.put("integrations", new Topic("Show active companion mod bridges and server capabilities.",
                List.of("/kingdoms integrations"), true));
        topics.put("evolution", new Topic("World evolution, protection pacts, recruit transfers, world events and organization history.",
                List.of("/kingdoms evolution …", "/kingdoms protection …", "/kingdoms transfer …", "/kingdoms drama …"), false));
        topics.put("reload", new Topic("Reload data packs and report each definition domain as accepted or rejected (operators).", List.of("/kingdoms reload"), true));
        topics.put("health", new Topic("Server health: switches, providers, saved data, last reload, migration and reconciliation (operators).",
                List.of("/kingdoms health"), true));
        return Map.copyOf(topics);
    }

    /** Topic name to its English summary, for coverage checks of the bundled translations. */
    static Map<String, String> topicSummaries() {
        Map<String, String> summaries = new LinkedHashMap<>();
        TOPICS.forEach((name, topic) -> summaries.put(name, topic.summary()));
        return summaries;
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("kingdoms")
                .executes(context -> overview(context.getSource()))
                .then(Commands.literal("help")
                        .executes(context -> overview(context.getSource()))
                        .then(Commands.argument("topic", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(TOPICS.keySet(), builder))
                                .executes(KingdomsHelpCommands::topic)))
                .then(Commands.literal("health").requires(source -> source.hasPermission(2))
                        .executes(context -> {
                            ServerFacts.asComponents(ServerFacts.forOperator(context.getSource().getServer()))
                                    .forEach(line -> context.getSource().sendSuccess(() -> line, false));
                            return 1;
                        })));
    }

    private static Component t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("command.mcakingdoms.help." + key, fallback, args);
    }

    private static int overview(CommandSourceStack source) {
        source.sendSuccess(() -> t("title", "MCA: Kingdoms commands. Press %s for Kingdom Hub or %s for Field Command; everything here has named choices and a review.",
                        Component.keybind("key.mcakingdoms.actions"), Component.keybind("key.mcakingdoms.field_command"))
                .copy().withStyle(ChatFormatting.GOLD), false);
        source.sendSuccess(() -> t("topics", "Topics: %s. Use /kingdoms help <topic>.", String.join(", ", TOPICS.keySet().stream().sorted().toList())), false);
        source.sendSuccess(() -> t("quoting", "Quote names with spaces: /kingdoms village info \"Old Bellmeadow\". A new name at the end is not quoted: /kingdoms village rename \"Old Bellmeadow\" New Bellmeadow"), false);
        return 1;
    }

    private static int topic(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "topic").toLowerCase(Locale.ROOT);
        Topic topic = TOPICS.get(name);
        if (topic == null) {
            context.getSource().sendFailure(t("unknown", "No help topic %s. Topics: %s.", name, String.join(", ", TOPICS.keySet().stream().sorted().toList())));
            return 0;
        }
        context.getSource().sendSuccess(() -> t("topic." + name, topic.summary()).copy().withStyle(ChatFormatting.GOLD), false);
        if (topic.operator() && !context.getSource().hasPermission(2))
            context.getSource().sendSuccess(() -> t("operator_only", "These commands need operator permission (level 2)."), false);
        for (String line : topic.syntax()) {
            // Clicking copies the line into the chat box to be completed; it never runs a command.
            context.getSource().sendSuccess(() -> Component.literal("  " + line).withStyle(Style.EMPTY
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, line.replaceAll(" [<\\[\"].*$", " ")))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, t("suggest", "Click to put this in the chat box; nothing runs until you send it.")))), false);
        }
        return 1;
    }
}
