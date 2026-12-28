package dev.otectus.mcakingdoms.realm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.otectus.mcakingdoms.data.DefinitionProblems;
import dev.otectus.mcakingdoms.data.ReloadReport;
import dev.otectus.mcakingdoms.realm.model.Authority;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Diplomacy;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.FiscalModel;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Vassalage;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

import java.util.*;

/**
 * Living Realms datapack families (handoff 19.1), under {@code data/<namespace>/mcakingdoms_realms/}: production chains,
 * building plans, fiscal presets, realm seeds, official roles, commodity values, ruler and military doctrines, covert
 * mission definitions, domain job templates, vassal charter templates and local customs. The families validate as one
 * set: any invalid file rejects this reload and the definitions already active stay active. Accepted operations keep
 * the definition values they froze; a reload never reprices a bill, rerolls a mission or respawns seed resources.
 */
public final class RealmDefinitions extends SimplePreparableReloadListener<RealmDefinitions.Prepared> {
    public static final RealmDefinitions INSTANCE = new RealmDefinitions();
    static final List<String> FAMILIES = List.of("production_chains", "building_plans", "fiscal_presets", "realm_seeds", "official_roles",
            "commodity_values", "ruler_doctrines", "military_doctrines", "covert_missions", "domain_quest_templates", "vassal_charters", "local_customs",
            "evidence_types", "favor_types", "population_rules");
    static final int LIMIT = 256;
    /** The data root of these families: {@code data/<namespace>/mcakingdoms_realms/<family>/}. */
    public static final String ROOT = "mcakingdoms_realms";

    // ---- definition records ---------------------------------------------------------------------------------------------

    /** An item or an item tag, with a count. */
    public record Ingredient(String item, String tag, int count, int wear, boolean reserve) {
        public boolean matches(String itemId, java.util.function.Predicate<String> inTag) {
            return item != null ? item.equals(itemId) : inTag.test(tag);
        }
    }

    public record Chain(ResourceLocation id, String category, List<String> professions, Society.SiteKind site, int siteUnits, int workers,
                        long cycleTicks, List<Ingredient> inputs, List<Ingredient> tools, List<Ingredient> fuel, List<Ingredient> outputs,
                        Economy.StoreKind store, int priority) { }

    public record Placement(int x, int y, int z, String block) { }

    public record Stage(String name, List<Placement> blocks) { }

    public record Plan(ResourceLocation id, Society.FacilityFunction function, int capacity, List<String> cultures, int sizeX, int sizeY, int sizeZ,
                       List<Stage> stages, Set<String> functional, int builders, long stepTicks) {
        public List<Stack> bill() {
            List<Stack> out = new ArrayList<>();
            for (Stage stage : stages) for (Placement p : stage.blocks()) if (!p.block().equals("minecraft:air") && consumesItem(p.block())) Stack.merge(out, List.of(Stack.of(itemFor(p.block()), 1)));
            return out;
        }
    }

    public record Preset(ResourceLocation id, FiscalModel.Ordinance terms, String descriptionKey) { }

    public record Seed(ResourceLocation id, String name, String culture, List<String> settlements, String capital, long treasury, List<Stack> stock,
                       String preset, String rulerName) { }

    public record DoctrineThresholds(
            double foodImportDays,
            int reliefGrievance,
            int reliefLegitimacy,
            int warAmbition,
            int warMartial,
            double warFoodDays,
            int demobilizeWeariness,
            double targetStrengthRatio) {
        public static final DoctrineThresholds DEFAULT = new DoctrineThresholds(2.0, 55, 45, 65, 55, 4.0, 60, 2.0);
    }

    public record Doctrine(
            ResourceLocation id,
            Map<String, Integer> weights,
            boolean spareCivilians,
            boolean captureCivilians,
            boolean damageBuildings,
            DoctrineThresholds thresholds,
            List<String> personalities) {
        public Doctrine(ResourceLocation id, Map<String, Integer> weights, boolean spareCivilians, boolean captureCivilians, boolean damageBuildings) {
            this(id, weights, spareCivilians, captureCivilians, damageBuildings, DoctrineThresholds.DEFAULT, List.of());
        }

        public int weight(String key) {
            return weights.getOrDefault(key, 0);
        }
    }

    public record MissionDef(ResourceLocation id, Conflict.MissionType type, List<Stack> equipment, int difficulty, int detection, long prepareTicks,
                             long deadlineTicks, Conflict.EventClass eventClass) { }

    public record JobTemplate(ResourceLocation id, Society.JobKind kind, String titleKey, String detailKey, long rewardPerUnit, long deadlineTicks) { }

    public record CharterTemplate(ResourceLocation id, Diplomacy.Clauses clauses, String descriptionKey) { }

    public record Custom(ResourceLocation id, String kind, int intervalDays, List<Stack> consumes, int satisfaction, String newsKey) { }

    public record PopulationRule(int adultNutrition, int childNutrition, int immigrantsPerTenDays) {
        public static final PopulationRule DEFAULT = new PopulationRule(6, 3, 2);
    }

    public record Snapshot(Map<ResourceLocation, Chain> chains, Map<ResourceLocation, Plan> plans, Map<ResourceLocation, Preset> presets,
                           Map<ResourceLocation, Seed> seeds, Map<String, Long> values, Map<ResourceLocation, Doctrine> rulerDoctrines,
                           Map<ResourceLocation, Doctrine> militaryDoctrines, Map<ResourceLocation, MissionDef> missions,
                           Map<ResourceLocation, JobTemplate> jobs, Map<ResourceLocation, CharterTemplate> charters, Map<ResourceLocation, Custom> customs,
                           Map<Polity.Role, Authority.RoleTerms> roles, Map<String, Integer> counts, Map<ResourceLocation, PopulationRule> populationRules) {
        public Snapshot(Map<ResourceLocation, Chain> chains, Map<ResourceLocation, Plan> plans, Map<ResourceLocation, Preset> presets,
                        Map<ResourceLocation, Seed> seeds, Map<String, Long> values, Map<ResourceLocation, Doctrine> rulerDoctrines,
                        Map<ResourceLocation, Doctrine> militaryDoctrines, Map<ResourceLocation, MissionDef> missions,
                        Map<ResourceLocation, JobTemplate> jobs, Map<ResourceLocation, CharterTemplate> charters, Map<ResourceLocation, Custom> customs,
                        Map<Polity.Role, Authority.RoleTerms> roles, Map<String, Integer> counts) {
            this(chains, plans, presets, seeds, values, rulerDoctrines, militaryDoctrines, missions, jobs, charters, customs, roles, counts, Map.of());
        }

        public PopulationRule populationRule() {
            return populationRules.isEmpty() ? PopulationRule.DEFAULT : populationRules.values().iterator().next();
        }

        public static final Snapshot EMPTY = new Snapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    record Prepared(Map<String, Map<ResourceLocation, JsonElement>> files, List<String> problems) { }

    private volatile Snapshot active = Snapshot.EMPTY;
    private volatile Snapshot pending;

    private RealmDefinitions() {
    }

    public static Snapshot active() {
        return INSTANCE.active;
    }

    @Override
    protected Prepared prepare(ResourceManager manager, ProfilerFiller profiler) {
        List<String> problems = new ArrayList<>();
        Map<String, Map<ResourceLocation, JsonElement>> files = new LinkedHashMap<>();
        for (String family : FAMILIES) {
            String directory = ROOT + "/" + family;
            Map<ResourceLocation, JsonElement> found = new TreeMap<>();
            manager.listResources(directory, path -> path.getPath().endsWith(".json")).entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
                ResourceLocation path = entry.getKey();
                String file = path.getPath().substring(directory.length() + 1, path.getPath().length() - 5);
                try { found.put(ResourceLocation.fromNamespaceAndPath(path.getNamespace(), file), DefinitionProblems.parse(path, entry.getValue())); }
                catch (RuntimeException malformed) { problems.add(DefinitionProblems.top(malformed)); }
            });
            if (found.size() > LIMIT) problems.add(found.size() + " " + family + " definitions were found; at most " + LIMIT + " are supported");
            files.put(family, found);
        }
        return new Prepared(files, problems);
    }

    @Override
    protected void apply(Prepared prepared, ResourceManager manager, ProfilerFiller profiler) {
        List<String> problems = new ArrayList<>(prepared.problems());
        Snapshot next = parse(prepared.files(), problems);
        if (problems.isEmpty()) {
            pending = next;
            ReloadReport.accepted(ReloadReport.Domain.REALMS, next.counts());
        } else {
            pending = null;
            ReloadReport.rejected(ReloadReport.Domain.REALMS, problems);
        }
    }

    /** Installs what the last reload accepted (called when every domain of the reload prepared). */
    public void commitPending() {
        Snapshot next = pending;
        if (next == null) return;
        active = next;
        Authority.install(next.roles());
        dev.otectus.mcakingdoms.realm.world.Valuation.install(next.values());
        pending = null;
    }

    public void clear() {
        pending = null;
        active = Snapshot.EMPTY;
        Authority.install(Map.of());
        dev.otectus.mcakingdoms.realm.world.Valuation.install(Map.of());
    }

    /** Parses and validates every family; problems name the file and the field. Public for the example-pack tests. */
    public static Snapshot parse(Map<String, Map<ResourceLocation, JsonElement>> files, List<String> problems) {
        Map<ResourceLocation, Chain> chains = new LinkedHashMap<>();
        Map<ResourceLocation, Plan> plans = new LinkedHashMap<>();
        Map<ResourceLocation, Preset> presets = new LinkedHashMap<>();
        Map<ResourceLocation, Seed> seeds = new LinkedHashMap<>();
        Map<String, Long> values = new LinkedHashMap<>();
        Map<ResourceLocation, Doctrine> rulers = new LinkedHashMap<>(), military = new LinkedHashMap<>();
        Map<ResourceLocation, MissionDef> missions = new LinkedHashMap<>();
        Map<ResourceLocation, JobTemplate> jobs = new LinkedHashMap<>();
        Map<ResourceLocation, CharterTemplate> charters = new LinkedHashMap<>();
        Map<ResourceLocation, Custom> customs = new LinkedHashMap<>();
        Map<Polity.Role, Authority.RoleTerms> roles = new EnumMap<>(Polity.Role.class);
        Map<ResourceLocation, PopulationRule> populationRules = new LinkedHashMap<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (var family : files.entrySet()) {
            for (var entry : family.getValue().entrySet()) {
                ResourceLocation id = entry.getKey();
                String file = "data/" + id.getNamespace() + "/" + ROOT + "/" + family.getKey() + "/" + id.getPath() + ".json";
                try {
                    if (!entry.getValue().isJsonObject()) throw new IllegalArgumentException("root must be a JSON object " + DefinitionProblems.found(entry.getValue()));
                    JsonObject json = entry.getValue().getAsJsonObject();
                    int schema = json.has("schema") ? json.get("schema").getAsInt() : 1;
                    boolean validSchema = schema == 1 || (schema == 2 && "ruler_doctrines".equals(family.getKey()));
                    if (!validSchema) throw new IllegalArgumentException("unsupported schema " + schema);
                    switch (family.getKey()) {
                        case "production_chains" -> chains.put(id, chain(id, json));
                        case "building_plans" -> plans.put(id, plan(id, json));
                        case "fiscal_presets" -> presets.put(id, preset(id, json));
                        case "realm_seeds" -> seeds.put(id, seed(id, json));
                        case "official_roles" -> { var r = role(json); roles.put(r.getKey(), r.getValue()); }
                        case "commodity_values" -> { for (var v : json.getAsJsonObject("values").entrySet()) { long h = Math.round(v.getValue().getAsDouble() * 100); range(h, 0, 10_000_000, "values." + v.getKey()); values.put(v.getKey(), h); } }
                        case "ruler_doctrines" -> rulers.put(id, doctrine(id, json, true));
                        case "military_doctrines" -> military.put(id, doctrine(id, json, false));
                        case "covert_missions" -> missions.put(id, mission(id, json));
                        case "domain_quest_templates" -> jobs.put(id, job(id, json));
                        case "vassal_charters" -> charters.put(id, charter(id, json));
                        case "local_customs" -> customs.put(id, custom(id, json));
                        case "population_rules" -> populationRules.put(id, new PopulationRule(
                                integer(json, "adult_nutrition", 6, 0, 100),
                                integer(json, "child_nutrition", 3, 0, 100),
                                integer(json, "immigrants_per_ten_days", 2, 0, 64)));
                        default -> { } // evidence_types, favor_types: documented descriptive families, validated for shape only
                    }
                } catch (RuntimeException invalid) {
                    problems.add(file + ": " + DefinitionProblems.top(invalid));
                }
            }
            counts.put(family.getKey(), family.getValue().size());
        }
        // Cross-references.
        for (Seed seed : seeds.values()) {
            if (!seed.preset().isEmpty() && !presets.containsKey(ResourceLocation.tryParse(seed.preset())))
                problems.add("realm seed " + seed.id() + " names unknown fiscal preset " + seed.preset());
        }
        Map<String, ResourceLocation> claimed = new HashMap<>();
        for (Seed seed : seeds.values()) for (String s : seed.settlements()) {
            ResourceLocation previous = claimed.put(s.toLowerCase(Locale.ROOT), seed.id());
            if (previous != null) problems.add("realm seeds " + previous + " and " + seed.id() + " both select settlement '" + s + "'");
        }
        return new Snapshot(Map.copyOf(chains), Map.copyOf(plans), Map.copyOf(presets), Map.copyOf(seeds), Map.copyOf(values), Map.copyOf(rulers),
                Map.copyOf(military), Map.copyOf(missions), Map.copyOf(jobs), Map.copyOf(charters), Map.copyOf(customs), Map.copyOf(roles), Map.copyOf(counts), Map.copyOf(populationRules));
    }

    // ---- parsers ------------------------------------------------------------------------------------------------------

    static void range(long value, long min, long max, String field) {
        if (value < min || value > max) throw new IllegalArgumentException(field + " must be " + min + ".." + max + " (found " + value + ")");
    }

    static String str(JsonObject json, String key, String fallback) {
        return json.has(key) ? json.get(key).getAsString() : fallback;
    }

    static int integer(JsonObject json, String key, int fallback, int min, int max) {
        int v = json.has(key) ? json.get(key).getAsInt() : fallback;
        range(v, min, max, key);
        return v;
    }

    static long lng(JsonObject json, String key, long fallback, long min, long max) {
        long v = json.has(key) ? json.get(key).getAsLong() : fallback;
        range(v, min, max, key);
        return v;
    }

    static ResourceLocation rl(String value, String field) {
        ResourceLocation id = ResourceLocation.tryParse(value);
        if (id == null) throw new IllegalArgumentException(field + " is not a valid id: " + value);
        return id;
    }

    static List<Ingredient> ingredients(JsonObject json, String key, boolean tools) {
        List<Ingredient> out = new ArrayList<>();
        if (!json.has(key)) return out;
        for (JsonElement e : json.getAsJsonArray(key)) {
            JsonObject o = e.getAsJsonObject();
            String item = o.has("item") ? rl(o.get("item").getAsString(), key + ".item").toString() : null;
            String tag = o.has("tag") ? rl(o.get("tag").getAsString(), key + ".tag").toString() : null;
            if ((item == null) == (tag == null)) throw new IllegalArgumentException(key + " entries need exactly one of item or tag");
            int count = integer(o, "count", 1, 1, 4096);
            int wear = tools ? integer(o, "wear", 1, 1, 4096) : 0;
            out.add(new Ingredient(item, tag, count, wear, o.has("reserve") && o.get("reserve").getAsBoolean()));
        }
        if (out.size() > 16) throw new IllegalArgumentException(key + " lists more than 16 entries");
        return out;
    }

    static Chain chain(ResourceLocation id, JsonObject json) {
        String category = str(json, "category", "goods");
        List<String> professions = new ArrayList<>();
        if (json.has("professions")) for (JsonElement e : json.getAsJsonArray("professions")) professions.add(e.getAsString());
        Society.SiteKind site = json.has("site") ? Society.SiteKind.valueOf(json.get("site").getAsString().toUpperCase(Locale.ROOT)) : null;
        int units = integer(json, "site_units", site == null ? 0 : 1, 0, 256);
        int workers = integer(json, "workers", 1, 1, 16);
        long cycle = lng(json, "cycle_ticks", 12_000, 1_200, 240_000);
        var inputs = ingredients(json, "inputs", false);
        var tools = ingredients(json, "tools", true);
        var fuel = ingredients(json, "fuel", false);
        var outputs = ingredients(json, "outputs", false);
        if (outputs.isEmpty()) throw new IllegalArgumentException("a production chain needs at least one output");
        for (Ingredient o : outputs) if (o.item() == null) throw new IllegalArgumentException("outputs must name exact items, not tags");
        if (site == null && inputs.isEmpty()) throw new IllegalArgumentException("a chain with no resource site needs inputs: nothing is produced from nothing");
        Economy.StoreKind store = Economy.StoreKind.valueOf(str(json, "store", "GENERAL").toUpperCase(Locale.ROOT));
        return new Chain(id, category, List.copyOf(professions), site, units, workers, cycle, inputs, tools, fuel, outputs, store, integer(json, "priority", 50, 0, 100));
    }

    /** The upper half of a door and the head of a bed come from the same item as their other half. */
    public static boolean consumesItem(String block) {
        return !block.contains("half=upper") && !block.contains("part=head");
    }

    public static String itemFor(String block) {
        int bracket = block.indexOf('[');
        String id = bracket < 0 ? block : block.substring(0, bracket);
        if (id.equals("minecraft:wall_torch")) return "minecraft:torch";
        if (id.endsWith("_wall_torch")) return id.substring(0, id.length() - "_wall_torch".length()) + "_torch";
        return switch (id) {
            case "minecraft:farmland" -> "minecraft:dirt";
            case "minecraft:water" -> "minecraft:water_bucket";
            case "minecraft:wheat" -> "minecraft:wheat_seeds";
            default -> id;
        };
    }

    static Plan plan(ResourceLocation id, JsonObject json) {
        Society.FacilityFunction function = Society.FacilityFunction.valueOf(str(json, "function", "HOUSING").toUpperCase(Locale.ROOT));
        int capacity = integer(json, "capacity", 1, 0, 256);
        List<String> cultures = new ArrayList<>();
        if (json.has("cultures")) for (JsonElement e : json.getAsJsonArray("cultures")) cultures.add(e.getAsString());
        if (cultures.isEmpty()) cultures.add("*");
        JsonObject palette = json.getAsJsonObject("palette");
        if (palette == null) throw new IllegalArgumentException("palette is required");
        Map<Character, String> keys = new HashMap<>();
        for (var e : palette.entrySet()) {
            if (e.getKey().length() != 1) throw new IllegalArgumentException("palette keys are single characters");
            String block = e.getValue().getAsString();
            rl(block.contains("[") ? block.substring(0, block.indexOf('[')) : block, "palette." + e.getKey());
            keys.put(e.getKey().charAt(0), block);
        }
        JsonArray layers = json.getAsJsonArray("layers");
        if (layers == null || layers.isEmpty()) throw new IllegalArgumentException("layers are required");
        int sizeY = layers.size(), sizeZ = 0, sizeX = 0;
        List<List<Placement>> byLayer = new ArrayList<>();
        for (int y = 0; y < layers.size(); y++) {
            JsonArray rows = layers.get(y).getAsJsonArray();
            sizeZ = Math.max(sizeZ, rows.size());
            List<Placement> layer = new ArrayList<>();
            for (int z = 0; z < rows.size(); z++) {
                String row = rows.get(z).getAsString();
                sizeX = Math.max(sizeX, row.length());
                for (int x = 0; x < row.length(); x++) {
                    char c = row.charAt(x);
                    if (c == ' ') continue;
                    if (c == '.') { layer.add(new Placement(x, y, z, "minecraft:air")); continue; }
                    String block = keys.get(c);
                    if (block == null) throw new IllegalArgumentException("layer " + y + " row " + z + " uses unknown palette key '" + c + "'");
                    layer.add(new Placement(x, y, z, block));
                }
            }
            byLayer.add(layer);
        }
        range(sizeX, 1, 24, "width");
        range(sizeZ, 1, 24, "depth");
        range(sizeY, 1, 16, "height");
        List<Stage> stages = new ArrayList<>();
        JsonArray stageJson = json.getAsJsonArray("stages");
        if (stageJson == null) {
            stages.add(new Stage("all", byLayer.stream().flatMap(List::stream).toList()));
        } else {
            Set<Integer> used = new HashSet<>();
            for (JsonElement e : stageJson) {
                JsonObject st = e.getAsJsonObject();
                List<Placement> blocks = new ArrayList<>();
                for (JsonElement l : st.getAsJsonArray("layers")) {
                    int layer = l.getAsInt();
                    range(layer, 0, sizeY - 1, "stages.layers");
                    if (!used.add(layer)) throw new IllegalArgumentException("layer " + layer + " is placed by two stages");
                    blocks.addAll(byLayer.get(layer));
                }
                stages.add(new Stage(str(st, "name", "stage"), blocks));
            }
            if (used.size() != sizeY) throw new IllegalArgumentException("every layer must belong to exactly one stage");
        }
        Set<String> functional = new LinkedHashSet<>();
        if (json.has("functional")) for (JsonElement e : json.getAsJsonArray("functional")) functional.add(e.getAsString());
        for (String f : functional) {
            boolean present = stages.stream().flatMap(s -> s.blocks().stream()).anyMatch(p -> p.block().startsWith(f));
            if (!present) throw new IllegalArgumentException("functional block " + f + " is never placed, so the building could never be validated");
        }
        int total = stages.stream().mapToInt(s -> s.blocks().size()).sum();
        range(total, 1, 2_048, "block count");
        for (var stage : stages) for (var p : stage.blocks()) {
            String b = p.block();
            if (b.contains("command_block") || b.contains("structure_block") || b.contains("spawner") || b.contains("jigsaw"))
                throw new IllegalArgumentException("unsafe block " + b + " in a building plan");
        }
        return new Plan(id, function, capacity, List.copyOf(cultures), sizeX, sizeY, sizeZ, List.copyOf(stages), Set.copyOf(functional),
                integer(json, "builders", 1, 1, 8), lng(json, "step_ticks", 40, 5, 2_400));
    }

    static Preset preset(ResourceLocation id, JsonObject json) {
        FiscalModel.Ordinance o = new FiscalModel.Ordinance();
        o.preset = id.toString();
        o.purpose = str(json, "purpose", "");
        o.productionLevyBp = lng(json, "production_levy_bp", 1000, 0, 9000);
        o.tradeTaxBp = lng(json, "trade_tax_bp", 500, 0, 9000);
        o.businessTaxBp = lng(json, "business_tax_bp", 500, 0, 9000);
        o.residenceDue = lng(json, "residence_due", 1, 0, 100_000);
        o.businessLicense = lng(json, "business_license", 0, 0, 100_000);
        o.fineBp = lng(json, "fine_bp", 500, 0, 2500);
        o.fineCeilingBp = lng(json, "fine_ceiling_bp", 2500, 0, 10_000);
        o.graceIntervals = integer(json, "grace_intervals", 2, 1, 12);
        o.essentialReserveDays = integer(json, "essential_reserve_days", 2, 0, 30);
        o.emergency = json.has("emergency") && json.get("emergency").getAsBoolean();
        o.liable.addAll(List.of(FiscalModel.Basis.NPC_PRODUCTION, FiscalModel.Basis.NPC_TRADE, FiscalModel.Basis.RESIDENCE_DUE,
                FiscalModel.Basis.BUSINESS_RECEIPTS, FiscalModel.Basis.BUSINESS_LICENSE));
        if (json.has("services")) for (var e : json.getAsJsonObject("services").entrySet()) {
            Economy.Appropriation.valueOf(e.getKey().toUpperCase(Locale.ROOT));
            long share = e.getValue().getAsLong();
            range(share, 0, 10_000, "services." + e.getKey());
            o.serviceShares.put(e.getKey().toUpperCase(Locale.ROOT), share);
        }
        long total = o.serviceShares.values().stream().mapToLong(Long::longValue).sum();
        if (total > 10_000) throw new IllegalArgumentException("service shares add up to more than 100%");
        return new Preset(id, o, str(json, "description", ""));
    }

    static List<Stack> stacks(JsonObject json, String key) {
        List<Stack> out = new ArrayList<>();
        if (!json.has(key)) return out;
        for (JsonElement e : json.getAsJsonArray(key)) {
            JsonObject o = e.getAsJsonObject();
            String item = rl(o.get("item").getAsString(), key + ".item").toString();
            out.add(dev.otectus.mcakingdoms.realm.world.RealmItems.stackOf(item, lng(o, "count", 1, 1, 100_000)));
        }
        return out;
    }

    static Seed seed(ResourceLocation id, JsonObject json) {
        List<String> settlements = new ArrayList<>();
        for (JsonElement e : json.getAsJsonArray("settlements")) settlements.add(e.getAsString());
        if (settlements.isEmpty()) throw new IllegalArgumentException("a realm seed selects at least one settlement by name");
        String capital = str(json, "capital", settlements.get(0));
        if (!settlements.contains(capital)) throw new IllegalArgumentException("capital must be one of the selected settlements");
        return new Seed(id, str(json, "name", id.getPath()), str(json, "culture", ""), List.copyOf(settlements), capital,
                lng(json, "treasury", 0, 0, 100_000), stacks(json, "stock"), str(json, "preset", ""), str(json, "ruler", ""));
    }

    static Map.Entry<Polity.Role, Authority.RoleTerms> role(JsonObject json) {
        Polity.Role role = Polity.Role.valueOf(json.get("role").getAsString().toUpperCase(Locale.ROOT));
        Set<Polity.Power> powers = EnumSet.noneOf(Polity.Power.class);
        for (JsonElement e : json.getAsJsonArray("powers")) powers.add(Polity.Power.valueOf(e.getAsString().toUpperCase(Locale.ROOT)));
        if (role != Polity.Role.RULER && powers.contains(Polity.Power.VASSALAGE) && powers.contains(Polity.Power.PARDON))
            throw new IllegalArgumentException("only the ruler may hold both vassalage and pardon");
        List<String> legacy = new ArrayList<>();
        if (json.has("legacy_offices")) for (JsonElement e : json.getAsJsonArray("legacy_offices")) legacy.add(e.getAsString());
        return Map.entry(role, new Authority.RoleTerms(powers, lng(json, "daily_limit", 0, -1, 1_000_000), List.copyOf(legacy)));
    }

    private static final Set<String> RULER_DOCTRINE_FIELDS = Set.of(
            "schema", "weights", "thresholds", "personalities", "spare_civilians", "capture_civilians", "damage_buildings");
    private static final Set<String> DOCTRINE_THRESHOLD_FIELDS = Set.of(
            "food_import_days", "relief_grievance", "relief_legitimacy",
            "war_ambition", "war_martial", "war_food_days", "demobilize_weariness", "target_strength_ratio");

    static Doctrine doctrine(ResourceLocation id, JsonObject json, boolean ruler) {
        if (ruler) {
            for (String key : json.keySet()) {
                if (!RULER_DOCTRINE_FIELDS.contains(key)) {
                    throw new IllegalArgumentException("unknown ruler_doctrines field '" + key + "'");
                }
            }
        }
        Map<String, Integer> weights = new LinkedHashMap<>();
        if (json.has("weights")) for (var e : json.getAsJsonObject("weights").entrySet()) {
            int w = e.getValue().getAsInt();
            range(w, -100, 100, "weights." + e.getKey());
            weights.put(e.getKey(), ruler ? Math.max(-40, Math.min(40, w)) : w);
        }
        DoctrineThresholds thresholds = DoctrineThresholds.DEFAULT;
        if (json.has("thresholds")) {
            JsonObject t = json.getAsJsonObject("thresholds");
            for (String key : t.keySet()) {
                if (!DOCTRINE_THRESHOLD_FIELDS.contains(key)) {
                    throw new IllegalArgumentException("unknown thresholds field '" + key + "'");
                }
            }
            double foodImport = t.has("food_import_days") ? t.get("food_import_days").getAsDouble() : 2.0;
            int reliefGriev = integer(t, "relief_grievance", 55, 0, 100);
            int reliefLegit = integer(t, "relief_legitimacy", 45, 0, 100);
            int warAmb = integer(t, "war_ambition", 65, 0, 100);
            int warMar = integer(t, "war_martial", 55, 0, 100);
            double warFood = t.has("war_food_days") ? t.get("war_food_days").getAsDouble() : 4.0;
            int demobWear = integer(t, "demobilize_weariness", 60, 0, 100);
            double ratio = t.has("target_strength_ratio") ? t.get("target_strength_ratio").getAsDouble() : 2.0;
            if (foodImport < 0.0 || foodImport > 30.0) throw new IllegalArgumentException("thresholds.food_import_days must be 0..30");
            if (warFood < 0.0 || warFood > 30.0) throw new IllegalArgumentException("thresholds.war_food_days must be 0..30");
            if (ratio < 0.5 || ratio > 10.0) throw new IllegalArgumentException("thresholds.target_strength_ratio must be 0.5..10.0");
            thresholds = new DoctrineThresholds(foodImport, reliefGriev, reliefLegit, warAmb, warMar, warFood, demobWear, ratio);
        }
        List<String> personalities = new ArrayList<>();
        if (json.has("personalities")) {
            for (JsonElement e : json.getAsJsonArray("personalities")) {
                personalities.add(e.getAsString());
            }
        }
        return new Doctrine(id, Map.copyOf(weights), !json.has("spare_civilians") || json.get("spare_civilians").getAsBoolean(),
                json.has("capture_civilians") && json.get("capture_civilians").getAsBoolean(),
                json.has("damage_buildings") && json.get("damage_buildings").getAsBoolean(),
                thresholds, List.copyOf(personalities));
    }

    static MissionDef mission(ResourceLocation id, JsonObject json) {
        Conflict.MissionType type = Conflict.MissionType.valueOf(json.get("type").getAsString().toUpperCase(Locale.ROOT));
        Conflict.EventClass eventClass = switch (type) {
            case RESCUE -> Conflict.EventClass.ARMED_RESCUE;
            case SABOTAGE -> Conflict.EventClass.SABOTAGE;
            case CARGO_THEFT -> Conflict.EventClass.CARGO_SEIZURE;
            case KIDNAPPING -> Conflict.EventClass.KIDNAPPING;
            case ASSASSINATION -> Conflict.EventClass.ASSASSINATION;
            case SCOUTING -> null;
        };
        return new MissionDef(id, type, stacks(json, "equipment"), integer(json, "difficulty", 50, 0, 100), integer(json, "detection", 30, 0, 100),
                lng(json, "prepare_ticks", 2_400, 0, 240_000), lng(json, "deadline_ticks", 72_000, 2_400, 2_400_000), eventClass);
    }

    static JobTemplate job(ResourceLocation id, JsonObject json) {
        return new JobTemplate(id, Society.JobKind.valueOf(json.get("kind").getAsString().toUpperCase(Locale.ROOT)), str(json, "title", ""), str(json, "detail", ""),
                lng(json, "reward_per_unit", 1, 0, 10_000), lng(json, "deadline_ticks", 72_000, 2_400, 2_400_000));
    }

    static CharterTemplate charter(ResourceLocation id, JsonObject json) {
        Diplomacy.Clauses c = new Diplomacy.Clauses();
        c.tributeFixed = lng(json, "tribute_fixed", 0, 0, 100_000);
        c.tributeShareBp = lng(json, "tribute_share_bp", 1_000, 0, 5_000);
        c.maxExtractionBp = lng(json, "max_extraction_bp", Math.max(3_000, c.tributeShareBp), 0, 6_000);
        c.subsistenceDays = integer(json, "subsistence_days", 2, 0, 14);
        c.aidSoldiers = integer(json, "aid_soldiers", 4, 0, 32);
        c.protectionResponseDays = integer(json, "protection_response_days", 3, 1, 14);
        c.reliefPerIncident = lng(json, "relief_per_incident", 0, 0, 100_000);
        c.localTaxation = !json.has("local_taxation") || json.get("local_taxation").getAsBoolean();
        c.localOffices = !json.has("local_offices") || json.get("local_offices").getAsBoolean();
        c.localLaw = !json.has("local_law") || json.get("local_law").getAsBoolean();
        c.localSuccession = !json.has("local_succession") || json.get("local_succession").getAsBoolean();
        c.transit = !json.has("transit") || json.get("transit").getAsBoolean();
        c.garrison = json.has("garrison") && json.get("garrison").getAsBoolean();
        c.storeUse = json.has("store_use") && json.get("store_use").getAsBoolean();
        c.noSeparateAlliances = !json.has("no_separate_alliances") || json.get("no_separate_alliances").getAsBoolean();
        c.consultBeforeWar = !json.has("consult_before_war") || json.get("consult_before_war").getAsBoolean();
        c.termDays = integer(json, "term_days", 96, 8, 720);
        c.reviewDays = integer(json, "review_days", 24, 4, 720);
        c.supplies = stacks(json, "supplies");
        try { Vassalage.validate(c); } catch (RuntimeException invalid) { throw new IllegalArgumentException("clauses out of range: " + invalid.getMessage()); }
        return new CharterTemplate(id, c, str(json, "description", ""));
    }

    static Custom custom(ResourceLocation id, JsonObject json) {
        return new Custom(id, str(json, "kind", "festival"), integer(json, "interval_days", 12, 1, 365), stacks(json, "consumes"),
                integer(json, "satisfaction", 10, 0, 50), str(json, "news", ""));
    }
}
