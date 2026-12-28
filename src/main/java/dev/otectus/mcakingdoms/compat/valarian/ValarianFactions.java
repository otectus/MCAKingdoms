package dev.otectus.mcakingdoms.compat.valarian;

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
 * Curated datapack mapping for Valarian Conquest worldgen structures:
 * {@code data/<namespace>/mcakingdoms_compat/valarian_factions/<name>.json}.
 *
 * <p>Provides faction labels, optional relation hints, and optional explicit cultural-kingdom associations for
 * Valarian Conquest strongholds, castles, outposts, and camps without assigning structures to a kingdom by proximity
 * or mutating any Valarian entities, AI, or claims. Contains zero Valarian class references.
 */
public final class ValarianFactions extends SimpleJsonResourceReloadListener {
    public static final String FOLDER = "mcakingdoms_compat/valarian_factions";
    private static final Gson GSON = new GsonBuilder().create();
    public static final ValarianFactions INSTANCE = new ValarianFactions();

    public record Entry(
            ResourceLocation structureId,
            String factionId,
            String factionLabel,
            String siteKind,
            String relationHint,
            Optional<ResourceLocation> culturalKingdom) {
        public Entry {
            Objects.requireNonNull(structureId, "structureId");
            factionId = factionId == null ? "" : factionId.strip();
            factionLabel = factionLabel == null ? "" : factionLabel.strip();
            siteKind = siteKind == null ? "" : siteKind.strip();
            relationHint = relationHint == null ? "neutral" : relationHint.strip().toLowerCase(Locale.ROOT);
            culturalKingdom = culturalKingdom == null ? Optional.empty() : culturalKingdom;
        }

        public String kindLabel() {
            if (factionLabel.isEmpty()) return siteKind;
            if (siteKind.isEmpty()) return factionLabel;
            return factionLabel + " · " + siteKind + (relationHint.isEmpty() ? "" : " (" + relationHint + ")");
        }
    }

    public record Mapping(ResourceLocation file, int priority, Map<ResourceLocation, Entry> structures) { }

    public record Merged(Map<ResourceLocation, Entry> structures, List<String> problems) {
        public static final Merged EMPTY = new Merged(Map.of(), List.of());

        public Optional<Entry> find(ResourceLocation structureId) {
            return Optional.ofNullable(structureId == null ? null : structures.get(structureId));
        }
    }

    private volatile Merged current = Merged.EMPTY;

    private ValarianFactions() {
        super(GSON, FOLDER);
    }

    public Merged current() {
        return current;
    }

    public static Mapping parse(ResourceLocation file, JsonElement json) {
        if (json == null || !json.isJsonObject()) throw new IllegalArgumentException("must be a JSON object");
        JsonObject root = json.getAsJsonObject();
        int schema = root.has("schema") ? root.get("schema").getAsInt() : 1;
        if (schema != 1) throw new IllegalArgumentException("schema " + schema + " is not supported (1 is)");
        for (String key : root.keySet()) {
            if (!Set.of("schema", "priority", "structures").contains(key)) {
                throw new IllegalArgumentException("unknown field " + key);
            }
        }
        int priority = root.has("priority") ? root.get("priority").getAsInt() : 0;
        if (!root.has("structures")) return new Mapping(file, priority, Map.of());
        if (!root.get("structures").isJsonObject()) throw new IllegalArgumentException("structures must be an object");
        Map<ResourceLocation, Entry> out = new LinkedHashMap<>();
        for (var e : root.getAsJsonObject("structures").entrySet()) {
            ResourceLocation structId = ResourceLocation.tryParse(e.getKey());
            if (structId == null) throw new IllegalArgumentException("structures: invalid id " + e.getKey());
            if (!e.getValue().isJsonObject()) throw new IllegalArgumentException("structures." + e.getKey() + " must be an object");
            JsonObject obj = e.getValue().getAsJsonObject();
            String factionId = obj.has("faction") ? obj.get("faction").getAsString() : "";
            String label = obj.has("label") ? obj.get("label").getAsString() : "";
            String siteKind = obj.has("site_kind") ? obj.get("site_kind").getAsString() : "";
            String hint = obj.has("relation_hint") ? obj.get("relation_hint").getAsString() : "neutral";
            Optional<ResourceLocation> kingdom = Optional.empty();
            if (obj.has("kingdom") && !obj.get("kingdom").isJsonNull()) {
                String rawK = obj.get("kingdom").getAsString();
                if (!rawK.isBlank()) {
                    ResourceLocation parsed = ResourceLocation.tryParse(rawK);
                    if (parsed == null) throw new IllegalArgumentException("structures." + e.getKey() + ".kingdom invalid: " + rawK);
                    kingdom = Optional.of(parsed);
                }
            }
            out.put(structId, new Entry(structId, factionId, label, siteKind, hint, kingdom));
        }
        return new Mapping(file, priority, out);
    }

    public static Merged merge(Map<ResourceLocation, JsonElement> files) {
        List<String> problems = new ArrayList<>();
        List<Mapping> parsed = new ArrayList<>();
        for (var entry : new TreeMap<>(files).entrySet()) {
            try {
                parsed.add(parse(entry.getKey(), entry.getValue()));
            } catch (RuntimeException invalid) {
                problems.add(entry.getKey() + ": " + invalid.getMessage());
            }
        }
        parsed.sort(Comparator.comparingInt(Mapping::priority).thenComparing(m -> m.file().toString()));
        Map<ResourceLocation, Entry> merged = new LinkedHashMap<>();
        for (Mapping m : parsed) merged.putAll(m.structures());
        return new Merged(Map.copyOf(merged), List.copyOf(problems));
    }

    @Override
    protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager, ProfilerFiller profiler) {
        current = merge(files);
        for (String problem : current.problems()) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] Valarian faction mapping skipped: {}", problem);
        }
        dev.otectus.mcakingdoms.external.ExternalRuntime.invalidate();
    }
}
