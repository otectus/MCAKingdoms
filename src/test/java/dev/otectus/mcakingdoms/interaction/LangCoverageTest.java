package dev.otectus.mcakingdoms.interaction;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.api.progression.ProgressionResult;
import dev.otectus.mcakingdoms.warfare.contracts.CivilianContractKind;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every reason, result and label key the code names reaches the player as words, never as a raw key.
 *
 * <p>A dotted literal under one of the prefixes below or any {@code <prefix>.mcakingdoms.*} key must be an English
 * entry, a task id (its title is {@code task.mcakingdoms.<id>.title}), an interaction text suffix
 * ({@code interaction.mcakingdoms.<suffix>}), or a prefix the code completes; dynamically composed families and
 * {@code Stores.Refusal} format arguments are checked one by one.
 */
class LangCoverageTest {
    private static final Pattern LITERAL = Pattern.compile(
            "\"((?:organization|progression|condition|civic|warfare|politics|evolution|interaction|task|menu|screen|gui"
                    + "|command|notice|message|text|kingdom)\\.[a-z0-9_./]+|[a-z]+\\.mcakingdoms\\.[a-z0-9_./]+)\"");
    private static final Pattern STORES_REFUSAL = Pattern.compile(
            "new\\s+Stores\\.Refusal\\s*\\(\\s*\"([a-z]+\\.mcakingdoms\\.[a-z0-9_.]+)\"\\s*,");
    private static final Pattern ORG_HISTORY_ACTION = Pattern.compile(
            "appendHistory\\s*\\([^;]*?,\\s*\"([a-z0-9_]+)\"\\s*\\)");
    /** Keys Minecraft or companion mods translate. */
    private static final Set<String> EXTERNAL = Set.of(
            "gui.back", "gui.done", "gui.yes", "gui.no", "gui.mcaconversations.cinematic.cat.work");
    /** Prefixes that local helpers put before a short key, such as {@code e("organization.line", ...)} in the evolution tasks. */
    private static final List<String> HELPER_PREFIXES = List.of("interaction.mcakingdoms.", "interaction.mcakingdoms.evolution.",
            "interaction.mcakingdoms.warfare.", "interaction.mcakingdoms.settlement.", "interaction.mcakingdoms.territory.",
            "facts.mcakingdoms.", "politics.mcakingdoms.row.", "screen.mcakingdoms.ledger.", "screen.mcakingdoms.homelands.",
            "interaction.mcakingdoms.outcome.", "dynasty.mcakingdoms.", "development.mcakingdoms.", "waystones.mcakingdoms.", "external.mcakingdoms.", "subtitles.mcakingdoms.");

    private static JsonObject lang() throws IOException {
        return JsonParser.parseString(Files.readString(Path.of("src/main/resources/assets/mcakingdoms/lang/en_us.json")))
                .getAsJsonObject();
    }

    @Test
    void everyNamedKeyHasEnglishText() throws IOException {
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (String root : List.of("src/main/java", "src/realms/java")) {
            Path dir = Path.of(root);
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.walk(dir)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    Matcher matcher = LITERAL.matcher(Files.readString(file));
                    while (matcher.find()) {
                        String literal = matcher.group(1);
                        if (lang.has(literal) || EXTERNAL.contains(literal) || literal.endsWith(".") || literal.endsWith("_")
                                || lang.has("task.mcakingdoms." + literal + ".title")
                                || HELPER_PREFIXES.stream().anyMatch(prefix -> lang.has(prefix + literal))) continue;
                        missing.add(literal + " (" + file.getFileName() + ")");
                    }
                }
            }
        }
        assertTrue(missing.isEmpty(), "untranslated keys: " + missing);
    }

    @Test
    void composedKeyFamiliesAreComplete() throws IOException {
        JsonObject lang = lang();
        Set<String> missing = new TreeSet<>();
        for (ProgressionResult.Status status : ProgressionResult.Status.values()) {
            if (status == ProgressionResult.Status.AVAILABLE) continue; // never a refusal
            String key = "progression.provider_" + status.name().toLowerCase(Locale.ROOT);
            if (!lang.has(key)) missing.add(key);
        }
        for (CivilianContractKind kind : CivilianContractKind.values()) {
            String key = "warfare.contract_kind." + kind.id();
            if (!lang.has(key)) missing.add(key);
        }
        Path orgImpl = Path.of("src/main/java/dev/otectus/mcakingdoms/factions/organization/OrganizationServiceImpl.java");
        if (Files.isRegularFile(orgImpl)) {
            Matcher m = ORG_HISTORY_ACTION.matcher(Files.readString(orgImpl));
            while (m.find()) {
                String key = "civic.mcakingdoms.history." + m.group(1);
                if (!lang.has(key)) missing.add(key);
            }
        }
        assertTrue(missing.isEmpty(), "untranslated keys: " + missing);
    }

    @Test
    void storesRefusalsExistAndSupplyEnoughFormatArguments() throws IOException {
        JsonObject lang = lang();
        Set<String> problems = new TreeSet<>();
        Path realmsDir = Path.of("src/realms/java");
        try (Stream<Path> files = Files.walk(realmsDir)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String content = Files.readString(file);
                Matcher m = STORES_REFUSAL.matcher(content);
                while (m.find()) {
                    String key = m.group(1);
                    if (!lang.has(key)) {
                        problems.add(file.getFileName() + ": missing key " + key);
                        continue;
                    }
                    int requiredArgs = TranslationCoverageTest.arguments(lang.get(key).getAsString()).stream()
                            .mapToInt(Integer::intValue).max().orElse(0);
                    int passedArgs = countRefusalExtraArgs(content, m.start());
                    if (passedArgs < requiredArgs) {
                        problems.add(file.getFileName() + ": " + key + " requires " + requiredArgs
                                + " arg(s) but passed " + passedArgs);
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), "Stores.Refusal localization mismatches: " + problems);
    }

    private static int countRefusalExtraArgs(String source, int matchStart) {
        int paren = source.indexOf('(', matchStart);
        if (paren < 0) return 0;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        int topLevelCommas = 0;
        for (int i = paren; i < source.length(); i++) {
            char c = source.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') inString = false;
                continue;
            }
            if (c == '"') inString = true;
            else if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) break;
            } else if (c == ',' && depth == 1) {
                topLevelCommas++;
            }
        }
        return Math.max(0, topLevelCommas - 1);
    }
}
