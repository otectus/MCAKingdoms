package dev.otectus.mcakingdoms.realm;

import net.minecraftforge.common.ForgeConfigSpec;

import java.util.List;

/**
 * Living Realms settings ({@code mcakingdoms-realms-common.toml}), grouped as the handoff's section 19.2 asks. Every
 * number is a configurable starting default, not a measured balance. Turning a system down stops new dependent work but
 * never blocks reconciliation, payment, refunds, surrender, release, return of leased troops or cancellation.
 */
public final class RealmConfig {
    public static final ForgeConfigSpec SPEC;

    public enum PoliticalStart { INDEPENDENT, LEGACY_KINGDOMS }
    public enum CurrencyProvider { AUTO, EMERALDS, CUSTOM_TRADE_CURRENCY, CONFIGURED, NUMISMATIC_OVERHAUL }
    public enum QuarryMode { NATURAL, DESIGNATED, OFF }
    public enum FieldMode { VILLAGE, DESIGNATED, ALL, OFF }
    public enum NpcFoodPurchases { ASK, NEVER, ALLOW }
    public enum TargetPlayers { NEVER, PROVOKED, ALWAYS }

    // startup and enrollment
    public static final ForgeConfigSpec.BooleanValue ENABLED;
    public static final ForgeConfigSpec.EnumValue<PoliticalStart> POLITICAL_START;
    public static final ForgeConfigSpec.IntValue ENROLLMENT_BATCH;
    // economy and currency
    public static final ForgeConfigSpec.EnumValue<CurrencyProvider> CURRENCY;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> CONFIGURED_DENOMINATIONS;
    public static final ForgeConfigSpec.ConfigValue<String> CONFIGURED_CURRENCY_ID;
    public static final ForgeConfigSpec.IntValue NEW_WORLD_TREASURY_SEED;
    public static final ForgeConfigSpec.IntValue STORE_SLOTS;
    public static final ForgeConfigSpec.EnumValue<NpcFoodPurchases> NPC_FOOD_PURCHASES;
    // production
    public static final ForgeConfigSpec.BooleanValue PRODUCTION;
    public static final ForgeConfigSpec.IntValue PRODUCTION_BUDGET;
    public static final ForgeConfigSpec.IntValue SURVEY_RADIUS;
    public static final ForgeConfigSpec.EnumValue<QuarryMode> QUARRY_MODE;
    public static final ForgeConfigSpec.EnumValue<FieldMode> FIELD_MODE;
    public static final ForgeConfigSpec.IntValue BUILD_CLEARANCE;
    public static final ForgeConfigSpec.BooleanValue TRACK_PLACED_BLOCKS;
    // population
    public static final ForgeConfigSpec.BooleanValue NEEDS;
    public static final ForgeConfigSpec.BooleanValue DEPRIVATION_PROTECTION;
    public static final ForgeConfigSpec.IntValue IMMIGRANTS_PER_TEN_DAYS;
    public static final ForgeConfigSpec.IntValue ESSENTIAL_RESERVE_DAYS;
    public static final ForgeConfigSpec.IntValue CIVILIAN_FLOOR_PERCENT;
    public static final ForgeConfigSpec.IntValue GRIEVANCE_DECAY_PER_DAY;
    // fiscal policy
    public static final ForgeConfigSpec.BooleanValue FISCAL;
    public static final ForgeConfigSpec.IntValue PRODUCTION_LEVY_BP, TRADE_TAX_BP, BUSINESS_TAX_BP, FINE_BP, FINE_CEILING_BP;
    public static final ForgeConfigSpec.IntValue RESIDENCE_DUE, BUSINESS_LICENSE, PERSONAL_PERIOD_DAYS, GRACE_INTERVALS, MIGRATION_GRACE_DAYS;
    // law and custody
    public static final ForgeConfigSpec.BooleanValue SEIZURE, ARREST, OUTLAWRY, FORCEFUL_ARREST, CRIME_ENFORCEMENT, QUEST_CONTRACTS;
    public static final ForgeConfigSpec.BooleanValue PLAYER_RANSOM, COVERT_CONSEQUENCES;
    public static final ForgeConfigSpec.IntValue DETENTION_MAX_DAYS, ARREST_RANGE, CUSTODY_HISTORY_DAYS;
    // diplomacy
    public static final ForgeConfigSpec.IntValue VASSAL_DEPTH, TRIBUTE_ARREARS_LIMIT;
    // warfare
    public static final ForgeConfigSpec.BooleanValue ARMIES, CIVILIAN_CAPTURE, PROPERTY_DAMAGE;
    public static final ForgeConfigSpec.IntValue BATTLE_MINUTES, MAX_SOLDIERS;
    // missions
    public static final ForgeConfigSpec.BooleanValue MISSIONS;
    // event admission
    public static final ForgeConfigSpec.IntValue EVENT_RADIUS, EVENT_TICKET_MINUTES;
    // rulers
    public static final ForgeConfigSpec.BooleanValue PLANNER, UPRISINGS;
    public static final ForgeConfigSpec.EnumValue<TargetPlayers> TARGET_PLAYERS;
    public static final ForgeConfigSpec.IntValue PLANNER_INTERVAL, WAR_COOLDOWN_DAYS;
    // budgets
    public static final ForgeConfigSpec.IntValue SCHEDULER_INTERVAL, SETTLEMENTS_PER_PASS, FISCAL_PER_PASS;
    // presentation
    public static final ForgeConfigSpec.BooleanValue AMBIENT_NOTICES;
    public static final ForgeConfigSpec.IntValue NOTICE_SECONDS;

    static {
        var b = new ForgeConfigSpec.Builder();
        b.comment("Living Realms: autonomous rulers, a physical economy, taxation, law, vassalage, warfare and covert operations.").push("startup");
        ENABLED = b.comment("Run the Living Realms simulation. Off stops new dependent work; payments, release, refunds and cancellation stay available.")
                .define("enabled", true);
        POLITICAL_START = b.comment("How settlements without an existing kingdom government are enrolled: INDEPENDENT (each its own realm, the default)",
                "or LEGACY_KINGDOMS (all settlements of a culture share one realm). Existing governments always keep their settlements.")
                .defineEnum("politicalStart", PoliticalStart.INDEPENDENT);
        ENROLLMENT_BATCH = b.comment("Settlements enrolled per scheduler pass (resumable; nothing is enrolled twice).").defineInRange("enrollmentBatch", 4, 1, 64);
        b.pop().push("economy");
        CURRENCY = b.comment("Money: AUTO (Custom Trade Currency when it publishes a supported descriptor, otherwise Numismatic Overhaul's coins",
                "when it is installed, otherwise CONFIGURED when denominations are set, otherwise emeralds), EMERALDS, CUSTOM_TRADE_CURRENCY,",
                "NUMISMATIC_OVERHAUL or CONFIGURED. A realm keeps the currency it was founded with; a change applies to new realms and is",
                "shown in Server health.").defineEnum("currencyProvider", CurrencyProvider.AUTO);
        CONFIGURED_DENOMINATIONS = b.comment("Denominations for CONFIGURED money, as \"item_id=value\" (value in minor units).")
                .defineListAllowEmpty("configuredDenominations", List.of(), o -> o instanceof String s && s.contains("="));
        CONFIGURED_CURRENCY_ID = b.comment("Stable id of the CONFIGURED currency; change it whenever the denominations change meaning.")
                .define("configuredCurrencyId", "mcakingdoms:configured");
        NEW_WORLD_TREASURY_SEED = b.comment("Finite money a NEW realm in a NEW world receives once in its treasury (0: none). Existing worlds receive nothing.")
                .defineInRange("newWorldTreasurySeed", 16, 0, 10_000);
        STORE_SLOTS = b.comment("Inventory slots of one storehouse.").defineInRange("storeSlots", 54, 9, 270);
        NPC_FOOD_PURCHASES = b.comment("Whether hungry NPC realms may buy food from player-led settlements: ASK (propose a 2-day offer), NEVER, or ALLOW (automatic sale keeping a safe reserve).")
                .defineEnum("npcFoodPurchases", NpcFoodPurchases.ASK);
        b.pop().push("production");
        PRODUCTION = b.comment("Run settlement production chains (real workers, inputs, tools and surveyed sites).").define("enabled", true);
        PRODUCTION_BUDGET = b.comment("Production cycles executed per scheduler pass across all settlements.").defineInRange("cyclesPerPass", 12, 1, 256);
        SURVEY_RADIUS = b.comment("Most blocks from a settlement's anchor a resource survey may look (loaded chunks only).").defineInRange("surveyRadius", 48, 16, 128);
        QUARRY_MODE = b.comment("Where villagers may dig stone and ore: NATURAL (natural outcrops away from builds), DESIGNATED (only marked worksites), or OFF.")
                .defineEnum("quarryMode", QuarryMode.NATURAL);
        FIELD_MODE = b.comment("Which crops villagers may harvest: VILLAGE (generated village or realm/MCA/Townstead fields), DESIGNATED (only marked worksites), ALL (includes player fields), or OFF.")
                .defineEnum("fieldMode", FieldMode.VILLAGE);
        BUILD_CLEARANCE = b.comment("Distance in blocks kept between gathering work and anything that looks built (0 turns off this check only).")
                .defineInRange("buildClearance", 6, 0, 16);
        TRACK_PLACED_BLOCKS = b.comment("Remember stone, ore, logs and crops placed by players near settlements so villagers leave them alone.")
                .define("trackPlacedBlocks", true);
        b.pop().push("population");
        NEEDS = b.comment("Kingdoms' internal food and water needs, used when Townstead is absent (Townstead keeps them when present).").define("needs", true);
        DEPRIVATION_PROTECTION = b.comment("Managed people never die of starvation or thirst caused by deprivation, whatever a provider's settings say.")
                .define("deprivationProtection", true);
        IMMIGRANTS_PER_TEN_DAYS = b.comment("Generated immigrants a settlement may receive per ten days, only with free beds and food.").defineInRange("immigrantsPerTenDays", 2, 0, 16);
        ESSENTIAL_RESERVE_DAYS = b.comment("Days of food every plan keeps in reserve.").defineInRange("essentialReserveDays", 2, 0, 30);
        CIVILIAN_FLOOR_PERCENT = b.comment("Share of adults mobilization must leave in civilian work.").defineInRange("civilianFloorPercent", 60, 20, 95);
        GRIEVANCE_DECAY_PER_DAY = b.comment("How quickly old complaints fade per simulated day once their cause has stopped (0 disables automatic decay).").defineInRange("grievanceDecayPerDay", 2, 0, 20);
        b.pop().push("fiscal");
        FISCAL = b.comment("Taxation, assessments and collection. Off stops new assessments; payments, appeals and release continue.").define("enabled", true);
        PRODUCTION_LEVY_BP = b.comment("Default NPC production levy, basis points of eligible surplus (1000 = 10%).").defineInRange("productionLevyBp", 1000, 0, 9000);
        TRADE_TAX_BP = b.comment("Default NPC trade tax on realized proceeds, basis points.").defineInRange("tradeTaxBp", 500, 0, 9000);
        BUSINESS_TAX_BP = b.comment("Default registered-business receipts tax, basis points (500 = 5%), with exact fractional carry.").defineInRange("businessTaxBp", 500, 0, 9000);
        RESIDENCE_DUE = b.comment("Default registered-resident dues per personal period, in minor units of the realm's currency.").defineInRange("residenceDue", 1, 0, 100000);
        BUSINESS_LICENSE = b.comment("Default fixed business licence per personal period.").defineInRange("businessLicense", 0, 0, 100000);
        PERSONAL_PERIOD_DAYS = b.comment("Simulation days per personal tax period.").defineInRange("personalPeriodDays", 24, 1, 365);
        GRACE_INTERVALS = b.comment("Personal periods of grace after a bill's due boundary.").defineInRange("graceIntervals", 2, 1, 12);
        FINE_BP = b.comment("Fine per missed enforcement interval, basis points of unpaid principal (non-compounding).").defineInRange("fineBp", 500, 0, 2500);
        FINE_CEILING_BP = b.comment("Most fines one bill can carry, basis points of its principal.").defineInRange("fineCeilingBp", 2500, 0, 10000);
        MIGRATION_GRACE_DAYS = b.comment("Upgraded worlds: days between the migration notice and the first period of existing residents.").defineInRange("migrationGraceDays", 24, 1, 365);
        b.pop().push("law");
        SEIZURE = b.comment("Allow warrants against registered taxable assets (limits every realm immediately, even if its ordinance allows more).").define("seizure", true);
        ARREST = b.comment("Allow arrest warrants for persistent default (limits every realm immediately; release and bail continue when off).").define("arrest", true);
        OUTLAWRY = b.comment("Allow a recorded local outlaw decision after persistent default or evasion (limits every realm immediately).").define("outlawry", true);
        FORCEFUL_ARREST = b.comment("Guards attack a resisting outlaw. Off: resistance escalates the case instead.").define("forcefulArrest", false);
        DETENTION_MAX_DAYS = b.comment("Longest detention for debt before review releases the detainee.").defineInRange("detentionMaxDays", 3, 1, 60);
        CRIME_ENFORCEMENT = b.comment("With MCA: Crime 0.8.2+ (fiscal-enforcement contract 1), Crime's guards execute arrest warrants for unpaid taxes; Kingdoms follows their receipts. Off: Kingdoms enforces its own warrants.").define("crimeEnforcement", true);
        QUEST_CONTRACTS = b.comment("With MCA: Quests 1.9.1+ (external-contract contract 1), realm jobs with goods to deliver go into the player's quest journal and are handed over through MCA: Quests. Off: Kingdom Tasks only.").define("questContracts", true);
        ARREST_RANGE = b.comment("Blocks within which a guard can call on a warrant subject to surrender.").defineInRange("arrestRange", 16, 4, 64);
        CUSTODY_HISTORY_DAYS = b.comment("How long finished detention records are kept before pruning (open cases and stored belongings are never removed).")
                .defineInRange("custodyHistoryDays", 30, 1, 365);
        PLAYER_RANSOM = b.comment("Let players pay to free eligible captives (existing payments still finish if turned off).").define("playerRansom", true);
        COVERT_CONSEQUENCES = b.comment("Give exposed covert agents warrants, lost standing and possible diplomatic trouble.").define("covertConsequences", true);
        b.pop().push("diplomacy");
        VASSAL_DEPTH = b.comment("Longest liege chain (no cycles, no automatic transitive rights).").defineInRange("vassalDepth", 3, 1, 6);
        TRIBUTE_ARREARS_LIMIT = b.comment("Missed tribute payments (excluding verified food hardship) before the overlord may demand a settlement.")
                .defineInRange("tributeArrearsLimit", 3, 1, 12);
        b.pop().push("warfare");
        ARMIES = b.comment("Realm armies of real residents equipped from real armouries.").define("armies", true);
        CIVILIAN_CAPTURE = b.comment("Admitted conflicts may capture civilians (identity preserved; false by default).").define("civilianCapture", false);
        PROPERTY_DAMAGE = b.comment("Admitted conflicts may damage eligible buildings within their frozen footprint (journaled; false by default).").define("propertyDamage", false);
        BATTLE_MINUTES = b.comment("Longest an admitted battle runs before it ends in retreat or stalemate.").defineInRange("battleMinutes", 10, 2, 60);
        MAX_SOLDIERS = b.comment("Most soldiers one realm army may field.").defineInRange("maxSoldiers", 12, 1, 64);
        b.pop().push("missions");
        MISSIONS = b.comment("Covert operations: rescue, sabotage, cargo theft, kidnapping and assassination.").define("enabled", true);
        b.pop().push("events");
        EVENT_RADIUS = b.comment("Blocks within which an affiliated player admits a major event.").defineInRange("admissionRadius", 192, 32, 512);
        EVENT_TICKET_MINUTES = b.comment("Longest an admitted event keeps its area loaded after the admitting player leaves.").defineInRange("ticketMinutes", 12, 1, 60);
        b.pop().push("rulers");
        PLANNER = b.comment("NPC rulers govern on their own (controls NPC decisions only; court upkeep and succession always run).").define("planner", true);
        UPRISINGS = b.comment("Allow badly treated settlements to rise up (independent of rulers.planner; turning off ends open uprisings without a winner).").define("uprisings", true);
        PLANNER_INTERVAL = b.comment("Simulation ticks between a ruler's considered decisions.").defineInRange("thinkInterval", 6000, 1200, 48000);
        TARGET_PLAYERS = b.comment("When NPC rulers may start wars against player-led realms: NEVER, PROVOKED (recorded attack, breach or unpaid demand in last 30 days), or ALWAYS.")
                .defineEnum("targetPlayers", TargetPlayers.PROVOKED);
        WAR_COOLDOWN_DAYS = b.comment("Shortest time in game days between wars started by the same NPC ruler (realm armies).")
                .defineInRange("warCooldownDays", 20, 1, 200);
        b.pop().push("budgets");
        SCHEDULER_INTERVAL = b.comment("Ticks between scheduler passes.").defineInRange("schedulerInterval", 20, 5, 200);
        SETTLEMENTS_PER_PASS = b.comment("Settlements accounted per pass (round robin; none is starved).").defineInRange("settlementsPerPass", 4, 1, 64);
        FISCAL_PER_PASS = b.comment("Taxpayers and cases examined per pass.").defineInRange("fiscalPerPass", 16, 1, 256);
        b.pop().push("presentation");
        AMBIENT_NOTICES = b.comment("Short notices about nearby public events (throttled; never hides legal notices such as tax bills or warrants).").define("ambientNotices", true);
        NOTICE_SECONDS = b.comment("Minimum seconds between ambient notices to one player.").defineInRange("noticeSeconds", 30, 5, 600);
        b.pop();
        SPEC = b.build();
    }

    private static volatile Boolean enabledOverride;
    private static volatile Boolean plannerOverride;

    public static boolean enabled() {
        Boolean forced = enabledOverride;
        if (forced != null) return forced;
        try { return ENABLED.get(); } catch (IllegalStateException unloaded) { return false; }
    }

    /** Test seam: forces {@link #enabled()} without rewriting the config file (Forge's watcher races a set()). */
    public static void overrideEnabledForTests(Boolean value) {
        enabledOverride = value;
    }

    public static boolean plannerEnabled() {
        Boolean forced = plannerOverride;
        if (forced != null) return forced;
        return get(PLANNER, true);
    }

    /** Test seam: forces {@link #plannerEnabled()} without rewriting the config file. */
    public static void overridePlannerForTests(Boolean value) {
        plannerOverride = value;
    }

    /** A config read that falls back to the built-in default before the config is loaded (unit tests). */
    public static <T> T get(ForgeConfigSpec.ConfigValue<T> value, T fallback) {
        try { return value.get(); } catch (IllegalStateException | NullPointerException unloaded) { return fallback; }
    }

    private RealmConfig() {
    }
}
