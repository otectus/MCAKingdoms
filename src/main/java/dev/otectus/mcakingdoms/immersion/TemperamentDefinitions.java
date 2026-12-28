package dev.otectus.mcakingdoms.immersion;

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
 * Data-driven personality-to-ruler-trait modifiers under {@code data/<namespace>/mcakingdoms/temperaments/*.json}
 * (SPEC-15 / IM-01).
 *
 * <p>Maps MCA personality IDs to bounded trait deltas [-15, +15]. Unknown or missing personalities always yield
 * {@link TraitShift#NEUTRAL}. Applied once when a ruler takes office and persisted on the realm.
 */
public final class TemperamentDefinitions extends SimplePreparableReloadListener<TemperamentDefinitions.Prepared> {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final String ROOT = "mcakingdoms/temperaments";
    public static final Map<String, TraitShift> DEFAULTS = buildDefaults();
    public static final TemperamentDefinitions INSTANCE = new TemperamentDefinitions();

    public record TraitShift(int ambition, int martial, int generosity, int caution, int promiseKeeping) {
        public static final TraitShift NEUTRAL = new TraitShift(0, 0, 0, 0, 0);

        public TraitShift {
            ambition = clamp(ambition);
            martial = clamp(martial);
            generosity = clamp(generosity);
            caution = clamp(caution);
            promiseKeeping = clamp(promiseKeeping);
        }

        private static int clamp(int v) {
            return Math.max(-15, Math.min(15, v));
        }
    }

    public record Prepared(Map<String, TraitShift> shifts, List<String> problems) {
    }

    private static Map<String, TraitShift> buildDefaults() {
        Map<String, TraitShift> m = new LinkedHashMap<>();
        m.put("mca:greedy", new TraitShift(10, 0, -15, 0, -5));
        m.put("mca:crabby", new TraitShift(5, 5, -10, 0, 0));
        m.put("mca:friendly", new TraitShift(0, -5, 10, 0, 5));
        m.put("mca:extroverted", new TraitShift(0, -5, 10, 0, 5));
        m.put("mca:relaxed", new TraitShift(-10, -5, 5, 5, 0));
        m.put("mca:peaceful", new TraitShift(-10, -15, 5, 5, 10));
        m.put("mca:anxious", new TraitShift(-5, -10, 0, 15, 5));
        m.put("mca:sensitive", new TraitShift(-5, -10, 0, 15, 5));
        m.put("mca:confident", new TraitShift(10, 10, 0, -10, 0));
        m.put("mca:upbeat", new TraitShift(5, 0, 5, -5, 0));
        m.put("mca:peppy", new TraitShift(5, 0, 5, -5, 0));
        m.put("mca:playful", new TraitShift(5, 0, 5, -5, 0));
        m.put("mca:gloomy", new TraitShift(-5, 0, 0, 10, 0));
        m.put("mca:introverted", new TraitShift(-5, 0, 0, 10, 0));
        m.put("mca:odd", TraitShift.NEUTRAL);
        m.put("mca:flirty", TraitShift.NEUTRAL);
        return Map.copyOf(m);
    }

    private volatile Map<String, TraitShift> active = DEFAULTS;
    private volatile List<String> lastProblems = List.of();

    private TemperamentDefinitions() {
    }

    /** Returns the trait shift for a personality ID (unknown or null always returns {@link TraitShift#NEUTRAL}). */
    public static TraitShift forPersonality(ResourceLocation personalityId) {
        if (personalityId == null) return TraitShift.NEUTRAL;
        return forPersonality(personalityId.toString());
    }

    public static TraitShift forPersonality(String personalityId) {
        if (personalityId == null || personalityId.isBlank()) return TraitShift.NEUTRAL;
        String key = personalityId.toLowerCase(Locale.ROOT);
        if (!key.contains(":")) key = "mca:" + key;
        TraitShift found = INSTANCE.active.get(key);
        return found != null ? found : DEFAULTS.getOrDefault(key, TraitShift.NEUTRAL);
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
                    if (id == null) return;
                    try {
                        raw.put(id, DefinitionProblems.parse(path, entry.getValue()));
                    } catch (RuntimeException malformed) {
                        problems.add(path + ": " + DefinitionProblems.top(malformed));
                    }
                });
        return parse(raw, problems);
    }

    public static Prepared parse(Map<ResourceLocation, JsonElement> raw, List<String> problems) {
        Map<String, TraitShift> out = new LinkedHashMap<>(DEFAULTS);
        for (var entry : raw.entrySet()) {
            ResourceLocation id = entry.getKey();
            String file = "data/" + id.getNamespace() + "/" + ROOT + "/" + id.getPath() + ".json";
            try {
                if (!entry.getValue().isJsonObject()) throw new IllegalArgumentException("root must be a JSON object");
                JsonObject obj = entry.getValue().getAsJsonObject();
                int schema = obj.has("schema") ? obj.get("schema").getAsInt() : 1;
                if (schema != 1) throw new IllegalArgumentException("unsupported schema " + schema);
                int amb = readBounded(obj, "ambition");
                int mar = readBounded(obj, "martial");
                int gen = readBounded(obj, "generosity");
                int cau = readBounded(obj, "caution");
                int pro = readBounded(obj, "promise_keeping");
                TraitShift shift = new TraitShift(amb, mar, gen, cau, pro);
                if (obj.has("personalities") && obj.get("personalities").isJsonArray()) {
                    for (JsonElement e : obj.getAsJsonArray("personalities")) {
                        String pid = e.getAsString().toLowerCase(Locale.ROOT);
                        if (!pid.contains(":")) pid = "mca:" + pid;
                        out.put(pid, shift);
                    }
                } else if (obj.has("personality")) {
                    String pid = obj.get("personality").getAsString().toLowerCase(Locale.ROOT);
                    if (!pid.contains(":")) pid = "mca:" + pid;
                    out.put(pid, shift);
                } else {
                    out.put("mca:" + id.getPath().toLowerCase(Locale.ROOT), shift);
                }
            } catch (RuntimeException invalid) {
                problems.add(file + ": " + DefinitionProblems.top(invalid));
            }
        }
        return new Prepared(Map.copyOf(out), List.copyOf(problems));
    }

    private static int readBounded(JsonObject obj, String key) {
        if (!obj.has(key)) return 0;
        int v = obj.get(key).getAsInt();
        if (v < -15 || v > 15) throw new IllegalArgumentException(key + " must be -15..15 (found " + v + ")");
        return v;
    }

    @Override
    protected void apply(Prepared prepared, ResourceManager manager, ProfilerFiller profiler) {
        this.active = prepared.shifts();
        this.lastProblems = prepared.problems();
        if (!prepared.problems().isEmpty()) {
            dev.otectus.mcakingdoms.data.ReloadReport.rejected(
                    dev.otectus.mcakingdoms.data.ReloadReport.Domain.TEMPERAMENTS, prepared.problems());
        } else {
            dev.otectus.mcakingdoms.data.ReloadReport.accepted(
                    dev.otectus.mcakingdoms.data.ReloadReport.Domain.TEMPERAMENTS,
                    Map.of("temperaments", prepared.shifts().size()));
        }
    }

    public void clear() {
        this.active = DEFAULTS;
        this.lastProblems = List.of();
    }
}
