package dev.otectus.mcakingdoms.factions;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.data.DefinitionProblems;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;

import java.util.*;

/**
 * Data-driven standing consequence rules under {@code data/<namespace>/mcakingdoms_factions/standing_rules/*.json}
 * (SPEC-14 / FA-01).
 *
 * <p>One rule per file: {@code schema} (1), {@code event} (namespaced ID), {@code delta} (-100..100),
 * {@code recipient}, {@code kingdom}, {@code daily_limit} (0..1000; 0 = unlimited), {@code description}.
 * Invalid files are rejected by name and logged cleanly; missing files fall back to the built-in defaults.
 */
public final class StandingRules extends SimplePreparableReloadListener<StandingRules.Prepared> {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String ROOT = "mcakingdoms_factions/standing_rules";
    /** Built-in fallback rules guaranteeing current & SPEC-14 behavior even if a datapack omits a file. */
    public static final Map<String, Rule> DEFAULTS = buildDefaults();
    public static final StandingRules INSTANCE = new StandingRules();

    public record Rule(
            ResourceLocation id,
            String event,
            int delta,
            String recipient,
            String kingdom,
            int dailyLimit,
            String description) {
    }

    public record Prepared(Map<String, Rule> byEvent, List<String> problems) {
    }

    private static Map<String, Rule> buildDefaults() {
        Map<String, Rule> m = new LinkedHashMap<>();
        addDefault(m, "mcakingdoms:realm_job_completed", 6, "actor", "settlement", 18, "standing.mcakingdoms.job");
        addDefault(m, "mcakingdoms:tax_paid_on_time", 2, "actor", "settlement", 4, "standing.mcakingdoms.tax_paid");
        addDefault(m, "mcakingdoms:tax_default", -15, "actor", "settlement", 15, "standing.mcakingdoms.tax_default");
        addDefault(m, "mcakingdoms:public_work_completed", 10, "contributors", "settlement", 20, "standing.mcakingdoms.public_work");
        addDefault(m, "mcakingdoms:public_concern_resolved", 8, "actor", "settlement", 16, "standing.mcakingdoms.concern_resolved");
        addDefault(m, "mcakingdoms:town_defended", 20, "actor", "settlement", 40, "standing.mcakingdoms.town_defended");
        addDefault(m, "mcakingdoms:war_declared", Consequences.DECLARED_WAR, "actor", "target", 0, "standing.mcakingdoms.war_declared");
        addDefault(m, "mcakingdoms:peace_signed", Consequences.SIGNED_ACCORD, "actor", "target", 25, "standing.mcakingdoms.peace_signed");
        addDefault(m, "mcakingdoms:protection_met", Consequences.OBLIGATION_FULFILLED, "actor", "target", 0, "standing.mcakingdoms.protection_met");
        addDefault(m, "mcakingdoms:protection_refused", Consequences.OBLIGATION_REFUSED, "actor", "target", 0, "standing.mcakingdoms.protection_refused");
        addDefault(m, "mcakingdoms:civilian_harmed", -30, "actor", "settlement", 90, "standing.mcakingdoms.civilian_harmed");
        addDefault(m, "mcakingdoms:covert_exposed", -25, "actor", "target", 0, "standing.mcakingdoms.covert_exposed");
        return Map.copyOf(m);
    }

    private static void addDefault(Map<String, Rule> m, String event, int delta, String recipient, String kingdom, int limit, String desc) {
        String path = event.contains(":") ? event.substring(event.indexOf(':') + 1) : event;
        m.put(event, new Rule(ResourceLocation.tryParse("mcakingdoms:" + path), event, delta, recipient, kingdom, limit, desc));
    }

    private volatile Map<String, Rule> active = DEFAULTS;
    private volatile List<String> lastProblems = List.of();

    private StandingRules() {
    }

    public static Optional<Rule> rule(String eventId) {
        if (eventId == null || eventId.isBlank()) return Optional.empty();
        Rule r = INSTANCE.active.get(eventId);
        return Optional.ofNullable(r != null ? r : DEFAULTS.get(eventId));
    }

    public static Map<String, Rule> allActive() {
        return INSTANCE.active;
    }

    public static List<String> lastProblems() {
        return INSTANCE.lastProblems;
    }

    @Override
    protected Prepared prepare(ResourceManager manager, ProfilerFiller profiler) {
        Map<ResourceLocation, JsonElement> raw = new TreeMap<>();
        List<String> problems = new ArrayList<>();
        manager.listResources(ROOT, p -> p.getPath().endsWith(".json")).entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    ResourceLocation path = entry.getKey();
                    String file = path.getPath().substring(ROOT.length() + 1, path.getPath().length() - 5);
                    ResourceLocation id = ResourceLocation.tryParse(path.getNamespace() + ":" + file);
                    if (id == null) {
                        problems.add(path + ": invalid standing rule id");
                        return;
                    }
                    try {
                        raw.put(id, DefinitionProblems.parse(path, entry.getValue()));
                    } catch (RuntimeException malformed) {
                        problems.add(path + ": " + DefinitionProblems.top(malformed));
                    }
                });
        return parse(raw, problems);
    }

    /** Pure parser usable by reload listener and unit tests (SPEC-14). */
    public static Prepared parse(Map<ResourceLocation, JsonElement> raw, List<String> problems) {
        Map<String, Rule> parsed = new LinkedHashMap<>(DEFAULTS);
        for (var entry : raw.entrySet()) {
            ResourceLocation id = entry.getKey();
            String file = "data/" + id.getNamespace() + "/" + ROOT + "/" + id.getPath() + ".json";
            try {
                if (!entry.getValue().isJsonObject()) {
                    throw new IllegalArgumentException("root must be a JSON object");
                }
                JsonObject obj = entry.getValue().getAsJsonObject();
                int schema = obj.has("schema") ? obj.get("schema").getAsInt() : 1;
                if (schema != 1) throw new IllegalArgumentException("unsupported schema " + schema);
                if (!obj.has("event")) throw new IllegalArgumentException("missing required field 'event'");
                String event = obj.get("event").getAsString();
                if (ResourceLocation.tryParse(event) == null) throw new IllegalArgumentException("invalid event id: " + event);
                if (!obj.has("delta")) throw new IllegalArgumentException("missing required field 'delta'");
                int delta = obj.get("delta").getAsInt();
                if (delta < -100 || delta > 100) throw new IllegalArgumentException("delta must be -100..100 (found " + delta + ")");
                int limit = obj.has("daily_limit") ? obj.get("daily_limit").getAsInt() : 0;
                if (limit < 0 || limit > 1000) throw new IllegalArgumentException("daily_limit must be 0..1000 (found " + limit + ")");
                String recipient = obj.has("recipient") ? obj.get("recipient").getAsString() : "actor";
                String kingdom = obj.has("kingdom") ? obj.get("kingdom").getAsString() : "settlement";
                String desc = obj.has("description") ? obj.get("description").getAsString() : "standing.mcakingdoms." + id.getPath();
                parsed.put(event, new Rule(id, event, delta, recipient, kingdom, limit, desc));
            } catch (RuntimeException invalid) {
                problems.add(file + ": " + DefinitionProblems.top(invalid));
            }
        }
        return new Prepared(Map.copyOf(parsed), List.copyOf(problems));
    }

    @Override
    protected void apply(Prepared prepared, ResourceManager manager, ProfilerFiller profiler) {
        this.active = prepared.byEvent();
        this.lastProblems = prepared.problems();
        if (!prepared.problems().isEmpty()) {
            dev.otectus.mcakingdoms.data.ReloadReport.rejected(
                    dev.otectus.mcakingdoms.data.ReloadReport.Domain.STANDING, prepared.problems());
        } else {
            dev.otectus.mcakingdoms.data.ReloadReport.accepted(
                    dev.otectus.mcakingdoms.data.ReloadReport.Domain.STANDING,
                    Map.of("standing_rules", prepared.byEvent().size()));
        }
    }

    /** Test seam to install parsed rules without a ResourceManager. */
    public static void installForTests(Map<String, Rule> rules) {
        INSTANCE.active = rules == null || rules.isEmpty() ? DEFAULTS : Map.copyOf(rules);
    }

    public void clear() {
        this.active = DEFAULTS;
        this.lastProblems = List.of();
    }
}
