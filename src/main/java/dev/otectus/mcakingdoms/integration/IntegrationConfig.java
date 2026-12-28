package dev.otectus.mcakingdoms.integration;

import com.google.gson.JsonObject;
import dev.otectus.mcakingdoms.api.gating.UnknownKingdomPolicy;
import net.minecraftforge.common.ForgeConfigSpec;

/** Common settings for the shared kingdom-gating integration layer. */
public final class IntegrationConfig {
    public static final String FILE_NAME = "mcakingdoms-integrations-common.toml";
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue KINGDOM_GATING_ENABLED;
    public static final ForgeConfigSpec.EnumValue<UnknownKingdomPolicy> DEFAULT_UNKNOWN_POLICY;

    /** Recruits: Living Villages integration. Every switch here shapes Kingdoms' side; the provider's own config stays its own. */
    public static final class LivingVillages {
        public enum PlayerTargetPolicy { PROVIDER_AND_KINGDOMS, PROVIDER_ONLY }
        public enum CapitalPolicy { ALLOW_UNLESS_PROTECTED, PROTECT_ALL }
        public static ForgeConfigSpec.BooleanValue ENABLED, AUTO_BIND, AUTO_REALMS, PRESERVE_NAMES, AUTO_ADOPT, AI_WARS,
                RESPECT_CAPITALS, AI_TREATIES, ARBITRATION, PERSISTENT_RESIDENTS, RECRUIT_PROTECTED, ADOPTED_CONSTRUCTION,
                PROTECT_BUILDINGS, COMPANION_CONTEXT, DEDUPLICATE, MCA_RESIDENTS, ALLOW_UNPROTECTED;
        public static ForgeConfigSpec.EnumValue<PlayerTargetPolicy> PLAYER_TARGETS;
        public static ForgeConfigSpec.EnumValue<CapitalPolicy> CAPITALS;
        public static ForgeConfigSpec.IntValue TRUCE_TICKS, BATCH, BATCH_INTERVAL, RECONCILE_INTERVAL, MATCH_DISTANCE;
        private LivingVillages() { }
    }


    /**
     * Optional integrations added in 0.4.0 (requested as 0.3.2): one master switch per mod plus its own settings. Every
     * switch shapes MCA: Kingdoms' side only; the other mod's own config stays its own. Read live unless noted.
     */
    public static final class Compat {
        public enum DuplicateStyle { NUMBER, CARDINAL }
        public enum TravelRule { OFF, WARN, SURCHARGE, BLOCK }
        public enum Banner { ALWAYS, FIRST_VISIT, NEVER }
        public static ForgeConfigSpec.BooleanValue WAYSTONES, MILLENAIRE, MINECOLONIES, VALARIAN, WARRING_NATIONS, MAP_MARKERS, QUEST_TRIGGERS, MODDED_VILLAGES;
        public static ForgeConfigSpec.ConfigValue<String> NAME_TEMPLATE;
        public static ForgeConfigSpec.EnumValue<DuplicateStyle> DUPLICATE_STYLE;
        public static ForgeConfigSpec.IntValue BUFFER_BLOCKS, SURCHARGE_LEVELS;
        public static ForgeConfigSpec.BooleanValue BACKFILL_ON_RECOGNITION, SYNC_ON_RENAME, DISCOVER_ON_USE, LEDGER_WAYSTONES, EXTERNAL_NAMES;
        public static ForgeConfigSpec.EnumValue<TravelRule> TRAVEL_RULE;
        public static ForgeConfigSpec.BooleanValue MILLENAIRE_SUPPRESS, MILLENAIRE_BIOME_FALLBACK, MILLENAIRE_REPUTATION, MILLENAIRE_MIRROR;
        public static ForgeConfigSpec.EnumValue<Banner> MILLENAIRE_BANNER, MINECOLONIES_BANNER;
        public static ForgeConfigSpec.DoubleValue MILLENAIRE_REPUTATION_SCALE, MILLENAIRE_MIRROR_SCALE;
        public static ForgeConfigSpec.IntValue MILLENAIRE_REPUTATION_CAP, MILLENAIRE_MIRROR_CAP;
        public static ForgeConfigSpec.BooleanValue MINECOLONIES_SUPPRESS, MINECOLONIES_OWNER_AFFILIATION, MINECOLONIES_DECLARED;
        public static ForgeConfigSpec.BooleanValue VALARIAN_SUPPRESS;
        private Compat() { }

        /** A switch's value, or {@code fallback} before the config is loaded (unit tests, early setup). */
        public static boolean on(ForgeConfigSpec.BooleanValue value, boolean fallback) {
            return SPEC.isLoaded() && value != null ? value.get() : fallback;
        }

        public static <T extends Enum<T>> T get(ForgeConfigSpec.EnumValue<T> value, T fallback) {
            return SPEC.isLoaded() && value != null ? value.get() : fallback;
        }

        public static int get(ForgeConfigSpec.IntValue value, int fallback) {
            return SPEC.isLoaded() && value != null ? value.get() : fallback;
        }

        public static double get(ForgeConfigSpec.DoubleValue value, double fallback) {
            return SPEC.isLoaded() && value != null ? value.get() : fallback;
        }

        public static String template() {
            return SPEC.isLoaded() && NAME_TEMPLATE != null ? NAME_TEMPLATE.get() : "{settlement}";
        }
    }

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.push("kingdomGating");
        KINGDOM_GATING_ENABLED = builder
                .comment("Enable server-owned kingdom gates for optional addon content.")
                .define("enabled", true);
        DEFAULT_UNKNOWN_POLICY = builder
                .comment("What a kingdom gate answers when the kingdom cannot be determined, for MCA: Kingdoms datapack gates and MCA Quests",
                        "conditions that omit when_unknown. A predicate that states when_unknown keeps it. Gates parsed by an addon through",
                        "KingdomGateApi keep that API's documented DENY default. Read when gates are parsed: a change applies at the next data pack reload.")
                .defineEnum("unknownKingdomPolicy", UnknownKingdomPolicy.DENY);
        builder.pop();
        builder.comment("Recruits: Living Villages integration. Active only with Recruits 1.15.2 and the audited Living Villages 1.1.0 jar;",
                "any other tuple keeps saved bridge records read-only and makes no new bindings. Changing a switch never erases",
                "bindings, wars, treaties or residents: turning one off stops new operations of that kind.").push("livingVillages");
        LivingVillages.ENABLED = builder.comment("Use the integration when the supported tuple is installed.").define("enabled", true);
        LivingVillages.AUTO_BIND = builder.comment("Give every unambiguous Living Villages village one MCA: Kingdoms settlement, importing existing worlds",
                "in bounded batches. Ambiguous matches are kept for an operator to decide.").define("autoBindNativeVillages", true);
        LivingVillages.AUTO_REALMS = builder.comment("Keep a realm record for every native faction, including a player faction whose Ledger is not placed yet",
                "(a realm only: no settlement is made for it).").define("autoCreateRealmRecords", true);
        LivingVillages.PRESERVE_NAMES = builder.comment("An existing settlement bound to a Living Villages village keeps its name; the Living Villages name is kept",
                "on the binding. Off: an unlocked settlement takes the Living Villages name when no other settlement holds it, and keeps",
                "its own as an alias. A locked name is always kept.").define("preserveExistingNames", true);
        LivingVillages.AUTO_ADOPT = builder.comment("Place eligible generated villages under Living Villages management on their own, at most one per",
                "reconciliation interval, by the same preview the operator task shows (no blockers, not a capital seat). Off: only through",
                "the \"Enable Living Villages management here\" task.").define("adoptOrdinaryVillagesAutomatically", false);
        LivingVillages.AI_WARS = builder.comment("Let verified AI realms fight each other where Living Villages' own rules and MCA: Kingdoms' warfare switches allow.")
                .define("allowAiVsAiWars", true);
        LivingVillages.PLAYER_TARGETS = builder.comment("PROVIDER_AND_KINGDOMS: Living Villages' own exclusions plus MCA: Kingdoms' offline-defender protection",
                "for player-led targets (political_warfare.requireDefenderOnline). PROVIDER_ONLY: Living Villages' exclusions alone.")
                .defineEnum("playerTargetPolicy", LivingVillages.PlayerTargetPolicy.PROVIDER_AND_KINGDOMS);
        LivingVillages.CAPITALS = builder.comment("ALLOW_UNLESS_PROTECTED: an ordinary AI capital can be attacked; PROTECT_ALL: no realm capital can be.")
                .defineEnum("aiRealmCapitalPolicy", LivingVillages.CapitalPolicy.ALLOW_UNLESS_PROTECTED);
        LivingVillages.RESPECT_CAPITALS = builder.comment("Honour political_warfare.protectCapitals for a kingdom's capital seat that is also a Living Villages village.")
                .define("respectExistingCapitalProtection", true);
        LivingVillages.AI_TREATIES = builder.comment("Let AI realms accept or refuse proposed agreements on their own, by the recorded policy. Off: only ratifying",
                "officials of a kingdom associated with an AI realm for diplomacy can sign for it.").define("aiTreatyDecisions", true);
        LivingVillages.ARBITRATION = builder.comment("Keep one effective military relation between realms bound by an agreement: Living Villages' periodic opinions",
                "cannot silently overturn a peace or alliance in force.").define("nativeRelationArbitration", true);
        LivingVillages.TRUCE_TICKS = builder.comment("Game ticks after a peace or ceasefire before the same realms may fight again (24000 = one Minecraft day).")
                .defineInRange("minimumTruceTicks", 24000, 0, 2_400_000);
        LivingVillages.PERSISTENT_RESIDENTS = builder.comment("Keep the residents of integrated villages as the same persistent people: Living Villages may not discard",
                "or respawn them when players leave, at promotion, at cleanup or to balance its counts.").define("persistentResidents", true);
        LivingVillages.MCA_RESIDENTS = builder.comment("With MCA Reborn installed, new residents of integrated villages are created through MCA's own villager factory",
                "(either sex, MCA genetics and names) instead of vanilla villagers.").define("mcaResidents", true);
        LivingVillages.RECRUIT_PROTECTED = builder.comment("Allow Living Villages to turn a protected resident (married, with family, holding an office or named by a",
                "player) into a soldier or worker automatically. Off keeps them in their role.").define("automaticRecruitmentOfProtectedResidents", false);
        LivingVillages.ADOPTED_CONSTRUCTION = builder.comment("Let Living Villages construct, flatten, dig or restock livestock inside a village placed under its management",
                "deliberately. Off keeps every existing building, field and animal as it is.").define("constructionInAdoptedVillages", false);
        LivingVillages.PROTECT_BUILDINGS = builder.comment("Living Villages may not found a natural village, or choose a spot for a new building, on another settlement's",
                "ground, a player's protected home (development) or where a block entity of someone else's already stands (a bed, chest,",
                "barrel, furnace, lectern or sign); it tries another spot. Its existing buildings, upgrades and roads are its own.")
                .define("protectExternalBuildings", true);
        LivingVillages.COMPANION_CONTEXT = builder.comment("Give installed MCA companions (Quests, Conversations, Crime) the verified village, realm and war context, and",
                "grant the kingdom standing a supply delivery earns (which MCA: Reputation mirrors where it synchronizes).").define("companionContext", true);
        LivingVillages.DEDUPLICATE = builder.comment("Living Villages announces its wars, sieges, battles and conquests in chat itself; on, MCA: Kingdoms does not",
                "repeat them and announces only agreements, breaches, cessions, capital changes, defeats and adoptions. Off: it announces",
                "those too. Either way each announcement reaches a player once, after the save that made it durable.").define("deduplicateNotifications", true);
        LivingVillages.BATCH = builder.comment("Changed village records reconciled per batch.").defineInRange("changedRecordsPerBatch", 8, 1, 64);
        LivingVillages.BATCH_INTERVAL = builder.comment("Ticks between change batches.").defineInRange("batchIntervalTicks", 20, 1, 1200);
        LivingVillages.RECONCILE_INTERVAL = builder.comment("Ticks between bounded checks of known bindings for missed changes.")
                .defineInRange("reconciliationIntervalTicks", 200, 20, 24000);
        LivingVillages.MATCH_DISTANCE = builder.comment("How far (blocks) from a village centre an existing settlement's anchor may be and still be taken for the same place,",
                "when the settlement's bounds do not already contain the centre.").defineInRange("matchDistance", 48, 0, 256);
        LivingVillages.ALLOW_UNPROTECTED = builder.comment("Operator acknowledgement: start a world that has integrated residents even though the resident protection",
                "hooks are not active (an unaudited Living Villages build). Living Villages may then discard those residents.")
                .define("allowUnprotectedResidents", false);
        builder.pop();
        builder.comment("Optional integrations with other mods. Each master switch turns one integration off completely; nothing",
                "of the other mod's own data is ever changed by turning one on or off.").push("compat");
        Compat.WAYSTONES = builder.comment("Waystones: settlement names, Ledger lines, discovery on use and the optional travel rule.",
                "waystones.settlementNames in mcakingdoms-common.toml still turns naming alone off.").define("enableWaystonesCompat", true);
        Compat.MILLENAIRE = builder.comment("Millénaire: its villages count as settlements for names, the Ledger, banners and maps.").define("enableMillenaireCompat", true);
        Compat.MINECOLONIES = builder.comment("MineColonies: its colonies count as settlements for names, the Ledger, banners and maps.").define("enableMinecoloniesCompat", true);
        Compat.VALARIAN = builder.comment("Valarian Conquest: read-only stronghold/outpost presentation from loaded structures and datapack faction mappings.",
                "Never alters Valarian entities, AI, faction allegiance, claims, or assigns cultural kingdoms by proximity.").define("enableValarianCompat", true);
        Compat.WARRING_NATIONS = builder.comment("Warring Nations (NeoForge 1.21.1 only; unavailable on Forge 1.20.1): strictly read-only nation, claim-overlap,",
                "and public diplomacy context via Warring Nations' public API. Never writes nations, claims, FTB teams, wars, or treasuries.").define("enableWarringNationsCompat", true);
        Compat.MAP_MARKERS = builder.comment("Markers for the settlements each player discovered: Moonlight map markers (maps and Map Atlases), JourneyMap",
                "markers (sent to the player's client) and Surveyor landmarks (Antique Atlas 4). Off clears the client-side markers.").define("enableMapMarkers", true);
        Compat.QUEST_TRIGGERS = builder.comment("The mcakingdoms:kingdoms_event advancement trigger, which quest mods such as FTB Quests read through advancements.").define("enableQuestTriggers", true);
        Compat.MODDED_VILLAGES = builder.comment("Also treat structures in the #mcakingdoms:settlement_structures tag as generated villages (modded village packs).",
                "settlementDiscovery.villageStructureTags still applies.").define("enableModdedVillageTag", true);
        builder.push("waystones");
        Compat.NAME_TEMPLATE = builder.comment("The name a waystone gets: {settlement} (the settlement's name), {kingdom} (its kingdom, in English as",
                "the server reads it) and {biome} (the biome at the stone) may be used. Anything else is kept as written.")
                .define("nameTemplate", "{settlement}", value -> value instanceof String text && text.contains("{settlement}") && text.length() <= 96);
        Compat.DUPLICATE_STYLE = builder.comment("When another waystone already has the name: NUMBER adds \" (2)\", \" (3)\"; CARDINAL adds the stone's direction",
                "from the settlement's centre (North, South East...) and falls back to a number.").defineEnum("duplicateStyle", Compat.DuplicateStyle.NUMBER);
        Compat.BUFFER_BLOCKS = builder.comment("A waystone up to this many blocks outside a settlement's border still counts as that settlement's. 0: inside only.")
                .defineInRange("bufferBlocks", 0, 0, 64);
        Compat.BACKFILL_ON_RECOGNITION = builder.comment("When a settlement is recognized after a generated waystone in it already took Waystones' own random name,",
                "give it the settlement's name. Only a name this integration saw Waystones generate is replaced, never a player's.").define("backfillOnRecognition", true);
        Compat.SYNC_ON_RENAME = builder.comment("When a settlement is renamed (or its kingdom changes and the template uses {kingdom}), rename the waystones",
                "that carry the name this integration gave. Stones a player renamed are never touched.").define("syncWaystoneNameOnSettlementRename", true);
        Compat.EXTERNAL_NAMES = builder.comment("Also name waystones inside other mods' settlements (Millénaire villages, MineColonies colonies).").define("externalSettlementNames", true);
        Compat.DISCOVER_ON_USE = builder.comment("Activating or travelling to a waystone in a settlement records that settlement as discovered for the player.").define("discoverSettlementOnUse", true);
        Compat.LEDGER_WAYSTONES = builder.comment("Show a settlement's waystones (name and position) on its Ledger page, only those the reader has activated.").define("ledgerWaystones", true);
        Compat.TRAVEL_RULE = builder.comment("Travel by waystone into a settlement that is occupied or contested (under siege, or with an active campaign against it):",
                "OFF does nothing, WARN tells the traveller, SURCHARGE adds surchargeLevels experience levels to the cost, BLOCK stops the",
                "journey (the traveller stays where they are). Creative players and operators are never affected; safe conduct and a",
                "hospitality agreement between the two kingdoms waive it.").defineEnum("travelRule", Compat.TravelRule.OFF);
        Compat.SURCHARGE_LEVELS = builder.comment("Extra experience levels for travelRule = SURCHARGE.").defineInRange("surchargeLevels", 3, 0, 30);
        builder.pop();
        builder.push("millenaire");
        Compat.MILLENAIRE_SUPPRESS = builder.comment("Never recognize an MCA: Kingdoms settlement automatically inside a Millénaire village, so Kingdoms' government,",
                "construction and petitions stay out of Millénaire's buildings, chests, quests and villagers.").define("suppressNativeRecognition", true);
        Compat.MILLENAIRE_BANNER = builder.comment("Kingdoms' arrival banner in a Millénaire village: ALWAYS, FIRST_VISIT or NEVER (Millénaire reports discoveries in chat).")
                .defineEnum("arrivalBanner", Compat.Banner.ALWAYS);
        Compat.MILLENAIRE_BIOME_FALLBACK = builder.comment("A culture with no mapping (data/<ns>/mcakingdoms_compat/millenaire_cultures) takes the kingdom",
                "MCA: Kingdoms' biome rules give the village centre. Off: no affiliation.").define("biomeFallback", true);
        Compat.MILLENAIRE_REPUTATION = builder.comment("Let Millénaire culture reputation gained after this is turned on raise or lower standing with the culture's kingdom.")
                .define("reputationBridge", false);
        Compat.MILLENAIRE_REPUTATION_SCALE = builder.comment("Standing points per Millénaire reputation point (Millénaire culture reputation runs from -640 to 4096).")
                .defineInRange("reputationScale", 0.05, 0.0, 1.0);
        Compat.MILLENAIRE_REPUTATION_CAP = builder.comment("The most standing (either way) the bridge may give one player with one kingdom per culture.")
                .defineInRange("reputationCap", 100, 0, 1000);
        Compat.MILLENAIRE_MIRROR = builder.comment("Mirror standing a player gains or loses with a kingdom into Millénaire reputation with the cultures mapped to it.",
                "Changes the bridge itself made are never mirrored back.").define("mirrorStanding", false);
        Compat.MILLENAIRE_MIRROR_SCALE = builder.comment("Millénaire reputation points per standing point mirrored.").defineInRange("mirrorScale", 2.0, 0.0, 64.0);
        Compat.MILLENAIRE_MIRROR_CAP = builder.comment("The most Millénaire reputation (either way) mirroring may give one player with one culture.")
                .defineInRange("mirrorCap", 1024, 0, 4096);
        builder.pop();
        builder.push("minecolonies");
        Compat.MINECOLONIES_SUPPRESS = builder.comment("Never recognize an MCA: Kingdoms settlement automatically inside a colony's claim.").define("suppressNativeRecognition", true);
        Compat.MINECOLONIES_BANNER = builder.comment("Kingdoms' arrival banner in a colony: ALWAYS, FIRST_VISIT or NEVER.").defineEnum("arrivalBanner", Compat.Banner.ALWAYS);
        Compat.MINECOLONIES_OWNER_AFFILIATION = builder.comment("A colony with no declared kingdom is affiliated with the kingdom of its owner's civic residence.")
                .define("affiliateByOwnerResidence", true);
        Compat.MINECOLONIES_DECLARED = builder.comment("Let a colony's owner (or an operator) pledge it to a kingdom with the Kingdom Task.").define("allowDeclaredAffiliation", true);
        builder.pop();
        builder.push("valarian");
        Compat.VALARIAN_SUPPRESS = builder.comment("Never recognize an MCA: Kingdoms settlement automatically inside a Valarian Conquest stronghold, castle, outpost or village.")
                .define("suppressNativeRecognition", true);
        builder.pop();
        builder.pop();
        builder.push("mcaBlueprint");
        McaBlueprint.ENABLED = builder.comment("Synchronize verified MCA: Kingdoms offices with MCA Blueprint village ranks and rules.")
                .define("enabled", true);
        McaBlueprint.STRICT_LOCAL_OWNERSHIP = builder.comment("Require verified MCA: Kingdoms office authority in this settlement to edit MCA Blueprint village rules.")
                .define("strictLocalOwnership", false);
        McaBlueprint.ALLOW_NATIVE_MAYOR = builder.comment("Preserve higher native earned MCA ranks and existing MCA overrides above office floors.")
                .define("allowNativeMayor", true);
        McaBlueprint.OFFICE_RANKS = builder.comment("Office definition to minimum MCA rank mappings (e.g. mcakingdoms:leader=MONARCH).")
                .defineListAllowEmpty("officeRanks", java.util.List.of(
                        "mcakingdoms:leader=MONARCH",
                        "mcakingdoms:chancellor=NOBLE",
                        "mcakingdoms:local_steward=NOBLE"), entry -> entry instanceof String s && s.contains("="));
        builder.pop();
        SPEC = builder.build();
    }

    /** MCA Blueprint rank & rule synchronization settings (R1-R3). */
    public static final class McaBlueprint {
        public static ForgeConfigSpec.BooleanValue ENABLED, STRICT_LOCAL_OWNERSHIP, ALLOW_NATIVE_MAYOR;
        public static ForgeConfigSpec.ConfigValue<java.util.List<? extends String>> OFFICE_RANKS;
        private McaBlueprint() { }

        public static boolean enabled() {
            return SPEC.isLoaded() && ENABLED != null ? ENABLED.get() : true;
        }

        public static boolean strictLocalOwnership() {
            return SPEC.isLoaded() && STRICT_LOCAL_OWNERSHIP != null && STRICT_LOCAL_OWNERSHIP.get();
        }

        public static boolean allowNativeMayor() {
            return SPEC.isLoaded() && ALLOW_NATIVE_MAYOR != null ? ALLOW_NATIVE_MAYOR.get() : true;
        }

        public static java.util.List<String> officeRanks() {
            if (!SPEC.isLoaded() || OFFICE_RANKS == null) {
                return java.util.List.of("mcakingdoms:leader=MONARCH", "mcakingdoms:chancellor=NOBLE", "mcakingdoms:local_steward=NOBLE");
            }
            return OFFICE_RANKS.get().stream().map(Object::toString).toList();
        }
    }

    /** The configured answer for predicates without {@code when_unknown}; DENY before the config has loaded (unit tests, early start). */
    public static UnknownKingdomPolicy unknownKingdomPolicy() {
        return SPEC.isLoaded() ? DEFAULT_UNKNOWN_POLICY.get() : UnknownKingdomPolicy.DENY;
    }

    /** {@code predicate} with the configured {@code when_unknown} filled in when its author omitted it; the argument is not modified. */
    public static JsonObject withUnknownPolicy(JsonObject predicate) {
        if (predicate.has("when_unknown")) return predicate;
        JsonObject completed = predicate.deepCopy();
        completed.addProperty("when_unknown", unknownKingdomPolicy().serializedName());
        return completed;
    }

    private IntegrationConfig() {
    }
}
