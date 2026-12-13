package dev.otectus.mcakingdoms.warfare.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.otectus.mcakingdoms.data.DefinitionProblems;
import dev.otectus.mcakingdoms.data.ReloadReport;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * Loads native warfare datapack families under {@code data/<namespace>/mcakingdoms_warfare/<family>/}
 * and optionally maps legacy {@code mcakingdoms_realms/military_doctrines} packs when not overridden.
 */
public final class WarfareDefinitions extends SimplePreparableReloadListener<WarfareDefinitions.Prepared> {
    public static final WarfareDefinitions INSTANCE = new WarfareDefinitions();
    public static final String ROOT = "mcakingdoms_warfare";
    public static final String LEGACY_DOCTRINES_DIR = "mcakingdoms_realms/military_doctrines";
    public static final int LIMIT = 256;

    public static final List<String> FAMILIES = List.of(
            "unit_roles",
            "formations",
            "doctrines",
            "civilization_profiles",
            "aims",
            "service_templates",
            "drills",
            "site_functions",
            "siege_layouts",
            "supply_rules",
            "diplomacy_rules",
            "chronicle_templates",
            "scenarios");

    public record UnitRoleDef(ResourceLocation id, String roleKey, int tier, double foodPerDay, long wagePerDay,
                              int combatPower, String armorClass, boolean ranged, boolean mounted) { }

    public record DoctrineDef(ResourceLocation id, Map<String, Integer> weights, boolean spareCivilians,
                              boolean captureCivilians, boolean damageBuildings, boolean mappedFromLegacy) { }

    public record CivilizationProfileDef(ResourceLocation id, String successionDefault, List<String> preferredRoles,
                                         String defaultDoctrine) { }

    public record AimDef(ResourceLocation id, String goalFamily, int consequenceTier, long minDurationTicks,
                         boolean allowsTerritorialChange) { }

    public record SupplyRuleDef(ResourceLocation id, double foodPerSoldierPerDay, double horseFoodMultiplier,
                                int carrierCapacityUnits, long starvationGraceTicks) {
        public static final SupplyRuleDef DEFAULT = new SupplyRuleDef(
                Objects.requireNonNull(ResourceLocation.tryParse("mcakingdoms:default")),
                2.0, 2.0, 120, 24000L);
    }

    public record DiplomacyRuleDef(ResourceLocation id, long demandTicks, long graceTicks, int baseExhaustionThreshold,
                                   int maxSimultaneousWars) {
        public static final DiplomacyRuleDef DEFAULT = new DiplomacyRuleDef(
                Objects.requireNonNull(ResourceLocation.tryParse("mcakingdoms:default")),
                48000L, 72000L, 100, 3);
    }

    public record GenericDef(ResourceLocation id, String family, JsonObject raw) { }

    public record Snapshot(
            Map<ResourceLocation, UnitRoleDef> unitRoles,
            Map<ResourceLocation, DoctrineDef> doctrines,
            Map<ResourceLocation, CivilizationProfileDef> civilizationProfiles,
            Map<ResourceLocation, AimDef> aims,
            Map<ResourceLocation, SupplyRuleDef> supplyRules,
            Map<ResourceLocation, DiplomacyRuleDef> diplomacyRules,
            Map<String, Map<ResourceLocation, GenericDef>> extras,
            Map<String, Integer> counts,
            String rulesetHash) {
        public static final Snapshot EMPTY = new Snapshot(
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), Map.of(), "empty");

        public SupplyRuleDef supplyRule() {
            return supplyRules.isEmpty() ? SupplyRuleDef.DEFAULT : supplyRules.values().iterator().next();
        }

        public DiplomacyRuleDef diplomacyRule() {
            return diplomacyRules.isEmpty() ? DiplomacyRuleDef.DEFAULT : diplomacyRules.values().iterator().next();
        }
    }

    public record Prepared(
            Map<String, Map<ResourceLocation, JsonElement>> files,
            Map<ResourceLocation, JsonElement> legacyDoctrines,
            List<String> problems) { }

    private volatile Snapshot active = Snapshot.EMPTY;
    private volatile Snapshot pending;

    private WarfareDefinitions() { }

    public static Snapshot active() {
        return INSTANCE.active;
    }

    @Override
    protected Prepared prepare(ResourceManager manager, ProfilerFiller profiler) {
        List<String> problems = new ArrayList<>();
        Map<String, Map<ResourceLocation, JsonElement>> files = new LinkedHashMap<>();
        for (String family : FAMILIES) {
            String dir = ROOT + "/" + family;
            Map<ResourceLocation, JsonElement> found = new TreeMap<>();
            manager.listResources(dir, path -> path.getPath().endsWith(".json")).entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(entry -> {
                        ResourceLocation path = entry.getKey();
                        String file = path.getPath().substring(dir.length() + 1, path.getPath().length() - 5);
                        ResourceLocation id = ResourceLocation.tryParse(path.getNamespace() + ":" + file);
                        if (id == null) {
                            problems.add(path + ": invalid resource path");
                            return;
                        }
                        try {
                            found.put(id, DefinitionProblems.parse(path, entry.getValue()));
                        } catch (RuntimeException malformed) {
                            problems.add(DefinitionProblems.top(malformed));
                        }
                    });
            if (found.size() > LIMIT) {
                problems.add(found.size() + " " + family + " definitions found; at most " + LIMIT + " are supported");
            }
            files.put(family, found);
        }
        Map<ResourceLocation, JsonElement> legacyDoctrines = new TreeMap<>();
        manager.listResources(LEGACY_DOCTRINES_DIR, path -> path.getPath().endsWith(".json")).entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    ResourceLocation path = entry.getKey();
                    String file = path.getPath().substring(LEGACY_DOCTRINES_DIR.length() + 1, path.getPath().length() - 5);
                    ResourceLocation id = ResourceLocation.tryParse(path.getNamespace() + ":" + file);
                    if (id == null) return;
                    try {
                        legacyDoctrines.put(id, DefinitionProblems.parse(path, entry.getValue()));
                    } catch (RuntimeException ignored) {
                        // Legacy realms loader reports its own malformed files in ReloadReport.Domain.REALMS.
                    }
                });
        return new Prepared(files, legacyDoctrines, problems);
    }

    @Override
    protected void apply(Prepared prepared, ResourceManager manager, ProfilerFiller profiler) {
        List<String> problems = new ArrayList<>(prepared.problems());
        Snapshot next = parse(prepared.files(), prepared.legacyDoctrines(), problems);
        if (problems.isEmpty()) {
            pending = next;
            ReloadReport.accepted(ReloadReport.Domain.WARFARE, next.counts());
        } else {
            pending = null;
            ReloadReport.rejected(ReloadReport.Domain.WARFARE, problems);
        }
    }

    public void commitPending() {
        Snapshot next = pending;
        if (next == null) return;
        active = next;
        pending = null;
    }

    public void clear() {
        active = Snapshot.EMPTY;
        pending = null;
    }

    /** Synchronously reloads warfare definitions from {@code manager} and commits if valid (used by tests/tools). */
    public ReloadReport.Attempt reloadSync(ResourceManager manager) {
        ReloadReport.Attempt attempt = ReloadReport.begin();
        Prepared prepared = prepare(manager, null);
        apply(prepared, manager, null);
        commitPending();
        ReloadReport.committed();
        return attempt;
    }

    public static Snapshot parse(Map<String, Map<ResourceLocation, JsonElement>> files,
                                 Map<ResourceLocation, JsonElement> legacyDoctrines,
                                 List<String> problems) {
        Map<ResourceLocation, UnitRoleDef> unitRoles = new LinkedHashMap<>();
        Map<ResourceLocation, DoctrineDef> doctrines = new LinkedHashMap<>();
        Map<ResourceLocation, CivilizationProfileDef> profiles = new LinkedHashMap<>();
        Map<ResourceLocation, AimDef> aims = new LinkedHashMap<>();
        Map<ResourceLocation, SupplyRuleDef> supplyRules = new LinkedHashMap<>();
        Map<ResourceLocation, DiplomacyRuleDef> diplomacyRules = new LinkedHashMap<>();
        Map<String, Map<ResourceLocation, GenericDef>> extras = new LinkedHashMap<>();
        StringBuilder hashInput = new StringBuilder();

        for (String family : FAMILIES) {
            Map<ResourceLocation, JsonElement> entries = files.getOrDefault(family, Map.of());
            for (var entry : entries.entrySet()) {
                ResourceLocation id = entry.getKey();
                JsonElement el = entry.getValue();
                String location = "data/" + id.getNamespace() + "/" + ROOT + "/" + family + "/" + id.getPath() + ".json";
                try {
                    if (!el.isJsonObject()) {
                        throw new IllegalArgumentException("root must be a JSON object " + DefinitionProblems.found(el));
                    }
                    JsonObject obj = el.getAsJsonObject();
                    int schema = intField(obj, "schema", 1, Integer.MAX_VALUE);
                    if (schema != 1) throw new IllegalArgumentException("unsupported schema " + schema);
                    hashInput.append(family).append(':').append(id).append('=').append(obj).append(';');
                    switch (family) {
                        case "unit_roles" -> {
                            String roleKey = stringField(obj, "role", 64);
                            int tier = intField(obj, "tier", 1, 3);
                            double food = doubleField(obj, "food_per_day", 0.0, 100.0);
                            long wage = longField(obj, "wage_per_day", 0L, 100_000L);
                            int power = intField(obj, "combat_power", 1, 1000);
                            String armor = obj.has("armor_class") ? stringField(obj, "armor_class", 32) : "medium";
                            boolean ranged = obj.has("ranged") && obj.get("ranged").getAsBoolean();
                            boolean mounted = obj.has("mounted") && obj.get("mounted").getAsBoolean();
                            unitRoles.put(id, new UnitRoleDef(id, roleKey, tier, food, wage, power, armor, ranged, mounted));
                        }
                        case "doctrines" -> {
                            Map<String, Integer> weights = intMapField(obj, "weights");
                            boolean spare = !obj.has("spare_civilians") || obj.get("spare_civilians").getAsBoolean();
                            boolean capture = obj.has("capture_civilians") && obj.get("capture_civilians").getAsBoolean();
                            boolean damage = obj.has("damage_buildings") && obj.get("damage_buildings").getAsBoolean();
                            doctrines.put(id, new DoctrineDef(id, weights, spare, capture, damage, false));
                        }
                        case "civilization_profiles" -> {
                            String succession = stringField(obj, "succession_default", 64);
                            List<String> preferred = stringListField(obj, "preferred_roles", 16);
                            String doctrine = obj.has("default_doctrine") ? stringField(obj, "default_doctrine", 128) : "mcakingdoms:balanced";
                            profiles.put(id, new CivilizationProfileDef(id, succession, preferred, doctrine));
                        }
                        case "aims" -> {
                            String goalFamily = stringField(obj, "goal_family", 64);
                            int tier = intField(obj, "consequence_tier", 0, 5);
                            long minDur = longField(obj, "min_duration_ticks", 1200L, 2_400_000L);
                            boolean terr = obj.has("allows_territorial_change") && obj.get("allows_territorial_change").getAsBoolean();
                            aims.put(id, new AimDef(id, goalFamily, tier, minDur, terr));
                        }
                        case "supply_rules" -> {
                            double food = doubleField(obj, "food_per_soldier_per_day", 0.5, 50.0);
                            double horse = obj.has("horse_food_multiplier") ? doubleField(obj, "horse_food_multiplier", 0.5, 20.0) : 2.0;
                            int cap = intField(obj, "carrier_capacity_units", 1, 10_000);
                            long grace = longField(obj, "starvation_grace_ticks", 0L, 240_000L);
                            supplyRules.put(id, new SupplyRuleDef(id, food, horse, cap, grace));
                        }
                        case "diplomacy_rules" -> {
                            long demand = longField(obj, "demand_ticks", 1200L, 240_000L);
                            long grace = longField(obj, "grace_ticks", 0L, 240_000L);
                            int ex = intField(obj, "base_exhaustion_threshold", 10, 1000);
                            int maxWars = intField(obj, "max_simultaneous_wars", 1, 32);
                            diplomacyRules.put(id, new DiplomacyRuleDef(id, demand, grace, ex, maxWars));
                        }
                        default -> extras.computeIfAbsent(family, ignored -> new LinkedHashMap<>())
                                .put(id, new GenericDef(id, family, obj.deepCopy()));
                    }
                } catch (RuntimeException invalid) {
                    problems.add(location + ": " + DefinitionProblems.top(invalid));
                }
            }
        }

        if (legacyDoctrines != null) {
            legacyDoctrines.forEach((id, el) -> {
                if (doctrines.containsKey(id) || !el.isJsonObject()) return;
                try {
                    JsonObject obj = el.getAsJsonObject();
                    Map<String, Integer> weights = obj.has("weights") ? intMapField(obj, "weights") : Map.of();
                    boolean spare = !obj.has("spareCivilians") || obj.get("spareCivilians").getAsBoolean();
                    boolean capture = obj.has("captureCivilians") && obj.get("captureCivilians").getAsBoolean();
                    boolean damage = obj.has("damageBuildings") && obj.get("damageBuildings").getAsBoolean();
                    doctrines.put(id, new DoctrineDef(id, weights, spare, capture, damage, true));
                    hashInput.append("legacy_doctrine:").append(id).append(';');
                } catch (RuntimeException ignored) {
                }
            });
        }

        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = unitRoles.size() + doctrines.size() + profiles.size() + aims.size() + supplyRules.size() + diplomacyRules.size();
        for (var ex : extras.values()) total += ex.size();
        counts.put("warfare_definitions", total);
        if (!unitRoles.isEmpty()) counts.put("unit_roles", unitRoles.size());
        if (!doctrines.isEmpty()) counts.put("warfare_doctrines", doctrines.size());
        if (!aims.isEmpty()) counts.put("warfare_aims", aims.size());

        Map<String, Map<ResourceLocation, GenericDef>> immutableExtras = new LinkedHashMap<>();
        extras.forEach((k, v) -> immutableExtras.put(k, Map.copyOf(v)));
        String hash = hashInput.isEmpty() ? "empty" : sha256Short(hashInput.toString());
        return new Snapshot(
                Map.copyOf(unitRoles),
                Map.copyOf(doctrines),
                Map.copyOf(profiles),
                Map.copyOf(aims),
                Map.copyOf(supplyRules),
                Map.copyOf(diplomacyRules),
                Map.copyOf(immutableExtras),
                Map.copyOf(counts),
                hash);
    }

    private static String sha256Short(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8 && i < digest.length; i++) {
                hex.append(String.format(Locale.ROOT, "%02x", digest[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException unreachable) {
            return Integer.toHexString(text.hashCode());
        }
    }

    private static int intField(JsonObject obj, String field, int min, int max) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(field + " must be an integer " + DefinitionProblems.found(el));
        }
        int v = el.getAsInt();
        if (v < min || v > max) {
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max + " (found " + v + ")");
        }
        return v;
    }

    private static long longField(JsonObject obj, String field, long min, long max) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(field + " must be a number " + DefinitionProblems.found(el));
        }
        long v = el.getAsLong();
        if (v < min || v > max) {
            throw new IllegalArgumentException(field + " must be between " + min + " and " + max + " (found " + v + ")");
        }
        return v;
    }

    private static double doubleField(JsonObject obj, String field, double min, double max) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(field + " must be a number " + DefinitionProblems.found(el));
        }
        double v = el.getAsDouble();
        if (Double.isNaN(v) || Double.isInfinite(v) || v < min || v > max) {
            throw new IllegalArgumentException(field + " out of range [" + min + ", " + max + "]");
        }
        return v;
    }

    private static String stringField(JsonObject obj, String field, int maxLen) {
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(field + " must be a string " + DefinitionProblems.found(el));
        }
        String value = el.getAsString().trim();
        if (value.isEmpty() || value.length() > maxLen) {
            throw new IllegalArgumentException(field + " length invalid");
        }
        return value;
    }

    private static List<String> stringListField(JsonObject obj, String field, int maxSize) {
        JsonElement el = obj.get(field);
        if (el == null) return List.of();
        if (!el.isJsonArray()) {
            throw new IllegalArgumentException(field + " must be an array " + DefinitionProblems.found(el));
        }
        List<String> out = new ArrayList<>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(field + " entry must be a string");
            }
            out.add(item.getAsString().trim());
        }
        if (out.size() > maxSize) throw new IllegalArgumentException(field + " exceeds max entries " + maxSize);
        return List.copyOf(out);
    }

    private static Map<String, Integer> intMapField(JsonObject obj, String field) {
        JsonElement el = obj.get(field);
        if (el == null) return Map.of();
        if (!el.isJsonObject()) {
            throw new IllegalArgumentException(field + " must be a JSON object " + DefinitionProblems.found(el));
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var e : el.getAsJsonObject().entrySet()) {
            if (!e.getValue().isJsonPrimitive() || !e.getValue().getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException(field + "." + e.getKey() + " must be an integer");
            }
            out.put(e.getKey(), e.getValue().getAsInt());
        }
        return Map.copyOf(out);
    }
}
