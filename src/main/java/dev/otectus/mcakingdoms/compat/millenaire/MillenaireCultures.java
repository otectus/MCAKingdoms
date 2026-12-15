package dev.otectus.mcakingdoms.compat.millenaire;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.*;

/**
 * Which MCA: Kingdoms kingdom each Millénaire culture (or village type) is culturally affiliated with, from data packs:
 * {@code data/<namespace>/mcakingdoms_compat/millenaire_cultures/<name>.json}. Files merge per culture by priority
 * (higher wins, then the later file id); a village type mapping beats its culture's. A broken file is skipped with its
 * reason; the others still apply. Has no Millénaire type, so it loads (and validates) without Millénaire.
 *
 * <pre>{"schema": 1, "priority": 0,
 *  "cultures": {"millenaire:japanese": "mcakingdoms:shimaguni"},
 *  "village_types": {"millenaire:japanese_fort": "mcakingdoms:shimaguni"}}</pre>
 */
public final class MillenaireCultures extends SimpleJsonResourceReloadListener {
    public static final String FOLDER = "mcakingdoms_compat/millenaire_cultures";
    // Before INSTANCE: static fields initialise in order, and the constructor hands GSON to the superclass.
    private static final Gson GSON = new GsonBuilder().create();
    public static final MillenaireCultures INSTANCE = new MillenaireCultures();

    /** One file's mapping. */
    public record Mapping(ResourceLocation file, int priority, Map<ResourceLocation, ResourceLocation> cultures,
                          Map<ResourceLocation, ResourceLocation> villageTypes) { }

    /** The merged result: winning kingdom per culture and per village type, and a problem line per skipped file. */
    public record Merged(Map<ResourceLocation, ResourceLocation> cultures, Map<ResourceLocation, ResourceLocation> villageTypes,
                         List<String> problems) {
        public static final Merged EMPTY = new Merged(Map.of(), Map.of(), List.of());

        /** The kingdom for a village of {@code type} and {@code culture}, if one is mapped. */
        public Optional<ResourceLocation> kingdom(ResourceLocation culture, ResourceLocation type) {
            if (type != null && villageTypes.containsKey(type)) return Optional.of(villageTypes.get(type));
            return Optional.ofNullable(culture == null ? null : cultures.get(culture));
        }
    }

    private volatile Merged current = Merged.EMPTY;

    private MillenaireCultures() {
        super(GSON, FOLDER);
    }

    public Merged current() {
        return current;
    }

    /** Parses one file; throws {@link IllegalArgumentException} with a reason for a file that must be skipped. */
    public static Mapping parse(ResourceLocation file, JsonElement json) {
        if (json == null || !json.isJsonObject()) throw new IllegalArgumentException("must be a JSON object");
        JsonObject root = json.getAsJsonObject();
        int schema = root.has("schema") ? root.get("schema").getAsInt() : 1;
        if (schema != 1) throw new IllegalArgumentException("schema " + schema + " is not supported (1 is)");
        for (String key : root.keySet())
            if (!Set.of("schema", "priority", "cultures", "village_types").contains(key)) throw new IllegalArgumentException("unknown field " + key);
        int priority = root.has("priority") ? root.get("priority").getAsInt() : 0;
        return new Mapping(file, priority, table(root, "cultures"), table(root, "village_types"));
    }

    private static Map<ResourceLocation, ResourceLocation> table(JsonObject root, String field) {
        if (!root.has(field)) return Map.of();
        if (!root.get(field).isJsonObject()) throw new IllegalArgumentException(field + " must be an object");
        var out = new LinkedHashMap<ResourceLocation, ResourceLocation>();
        for (var entry : root.getAsJsonObject(field).entrySet()) {
            ResourceLocation from = ResourceLocation.tryParse(entry.getKey());
            if (from == null) throw new IllegalArgumentException(field + ": " + entry.getKey() + " is not an id");
            if (!entry.getValue().isJsonPrimitive()) throw new IllegalArgumentException(field + "." + entry.getKey() + " must name a kingdom");
            ResourceLocation to = ResourceLocation.tryParse(entry.getValue().getAsString());
            if (to == null) throw new IllegalArgumentException(field + "." + entry.getKey() + ": " + entry.getValue().getAsString() + " is not a kingdom id");
            out.put(from, to);
        }
        return out;
    }

    /** Merges parsed files: higher priority wins per culture or type, then the later file id. */
    public static Merged merge(Map<ResourceLocation, JsonElement> files) {
        var problems = new ArrayList<String>();
        var mappings = new ArrayList<Mapping>();
        for (var entry : new TreeMap<>(files).entrySet()) {
            try {
                mappings.add(parse(entry.getKey(), entry.getValue()));
            } catch (RuntimeException invalid) {
                problems.add(entry.getKey() + ": " + invalid.getMessage());
            }
        }
        mappings.sort(Comparator.comparingInt(Mapping::priority).thenComparing(m -> m.file().toString()));
        var cultures = new LinkedHashMap<ResourceLocation, ResourceLocation>();
        var types = new LinkedHashMap<ResourceLocation, ResourceLocation>();
        for (var mapping : mappings) {
            cultures.putAll(mapping.cultures());
            types.putAll(mapping.villageTypes());
        }
        return new Merged(Map.copyOf(cultures), Map.copyOf(types), List.copyOf(problems));
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        current = merge(files);
        for (String problem : current.problems())
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Millénaire culture mapping skipped: {}", problem);
        dev.otectus.mcakingdoms.external.ExternalRuntime.invalidate();
    }
}
