package dev.otectus.mcakingdoms.config;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.List;

public final class McaKingdomsConfig {
    /** How detectors decide that two candidates are the same village. */
    public enum VillageIdentity { STRUCTURE, SPATIAL }

    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.EnumValue<dev.otectus.mcakingdoms.territory.TerritoryMode> TERRITORY_MODE;
    public static final ForgeConfigSpec.IntValue TERRITORY_SPACING;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> TERRITORY_KINGDOMS;
    public static final ForgeConfigSpec.IntValue DEFAULT_SETTLEMENT_RADIUS;
    public static final ForgeConfigSpec.IntValue POI_SEARCH_RADIUS;
    public static final ForgeConfigSpec.IntValue POI_MINIMUM_COUNT;
    public static final ForgeConfigSpec.IntValue CHUNK_SCANS_PER_TICK;
    public static final ForgeConfigSpec.IntValue CANDIDATE_MERGE_DISTANCE;
    public static final ForgeConfigSpec.EnumValue<VillageIdentity> VILLAGE_IDENTITY;
    public static final ForgeConfigSpec.IntValue STRUCTURE_MERGE_MARGIN;
    public static final ForgeConfigSpec.BooleanValue AUTO_RECONCILE;
    public static final ForgeConfigSpec.BooleanValue RECONCILE_ON_STARTUP;
    public static final ForgeConfigSpec.IntValue RECONCILE_STARTUP_CHUNK_BUDGET;
    public static final ForgeConfigSpec.IntValue RECONCILE_CHUNK_READS_PER_TICK;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> VILLAGE_STRUCTURE_TAGS;
    public static final ForgeConfigSpec.IntValue POI_LINK_DISTANCE;
    public static final ForgeConfigSpec.BooleanValue POI_REQUIRE_HOME_OR_MEETING;
    public static final ForgeConfigSpec.BooleanValue POI_SURFACE_ONLY;
    public static final ForgeConfigSpec.DoubleValue CANDIDATE_OVERLAP_FRACTION;
    public static final ForgeConfigSpec.IntValue CIVIC_EVIDENCE_INTERVAL;
    public static final ForgeConfigSpec.BooleanValue OPEN_FOUNDING;
    public static final ForgeConfigSpec.BooleanValue PLAYER_REGISTRATION;
    public static final ForgeConfigSpec.BooleanValue POLITICAL_NOTICES;
    public static final ForgeConfigSpec.BooleanValue OFFICE_BADGES;
    public static final ForgeConfigSpec.IntValue RESIDENCE_MOVE_COOLDOWN;
    public static final ForgeConfigSpec.BooleanValue LEGACY_PROGRESS;
    public static final ForgeConfigSpec.EnumValue<CapitalsInterop> CAPITALS_INTEROP;
    public static final ForgeConfigSpec.BooleanValue PHYSICAL_HERALDRY;
    public static final ForgeConfigSpec.BooleanValue WAYSTONE_SETTLEMENT_NAMES;
    public static final ForgeConfigSpec.IntValue WAYSTONE_PENDING_TICKS;
    public static final ForgeConfigSpec.BooleanValue DYNASTY, DYNASTY_ANNOUNCEMENTS;
    public static final ForgeConfigSpec.EnumValue<dev.otectus.mcakingdoms.development.DevelopmentMode> DEVELOPMENT_MODE;
    public static final ForgeConfigSpec.BooleanValue DEVELOPMENT_CONSTRUCTION_PAUSED, DEVELOPMENT_ECONOMY_PAUSED;
    public static final ForgeConfigSpec.IntValue DEVELOPMENT_BLOCKS_PER_PASS, DEVELOPMENT_MAX_PROJECTS, DEVELOPMENT_PROJECTS_PER_SETTLEMENT,
            DEVELOPMENT_TRADE_CAP, DEVELOPMENT_HOME_RADIUS;
    public static final ForgeConfigSpec.ConfigValue<List<? extends String>> DEVELOPMENT_DIMENSIONS;
    public static final ForgeConfigSpec.IntValue DYNASTY_ACCEPTANCE, DYNASTY_MOURNING, DYNASTY_CLAIM_COOLDOWN;
    /** How MCA Capitals and MCA: Kingdoms share kingdoms (C2). */
    public enum CapitalsInterop { PER_KINGDOM, ALL_READ_ONLY }
    /** Who may vote in resident elections (SPEC-13 / PO-01). */
    public enum ElectorateScope { REGISTERED, ONLINE }
    /** How a kingdom without a lawful successor recovers a leader (SPEC-13 / PO-02). */
    public enum InterregnumRecovery { COUNCIL_THEN_ELECTION, OPERATOR_ONLY }
    /** How deeply conversational governance integrates with MCA: Conversations (0.6.0). */
    public enum ConversationAccess { OFF, READ_ONLY, FULL }
    public static final ForgeConfigSpec.EnumValue<ElectorateScope> ELECTORATE_SCOPE;
    public static final ForgeConfigSpec.IntValue ELECTORATE_ACTIVITY_DAYS;
    public static final ForgeConfigSpec.IntValue OFFER_EXPIRY_TICKS;
    public static final ForgeConfigSpec.IntValue AGREEMENT_PROPOSAL_TICKS;
    public static final ForgeConfigSpec.EnumValue<InterregnumRecovery> INTERREGNUM_RECOVERY;
    public static final ForgeConfigSpec.IntValue INTERREGNUM_GRACE_TICKS;
    public static final ForgeConfigSpec.ConfigValue<String> DYNASTY_DEFAULT_LAW;
    public static final ForgeConfigSpec.EnumValue<ConversationAccess> CONVERSATION_ACCESS;
    public static final ForgeConfigSpec.BooleanValue APPOINTMENT_OFFERS;
    public static final ForgeConfigSpec.BooleanValue NPC_CLERICAL_DUTIES;
    public static final ForgeConfigSpec.IntValue PUBLIC_CONCERN_INTERVAL;
    public static final ForgeConfigSpec.BooleanValue CIVILIAN_NPC_RESPONSES;
    public static final ForgeConfigSpec.IntValue STEWARD_REMINDER_TICKS;
    public static final ForgeConfigSpec.BooleanValue IMMERSION_VILLAGER_FEELINGS;
    public static final ForgeConfigSpec.DoubleValue IMMERSION_FEELINGS_STRENGTH;
    public static final ForgeConfigSpec.BooleanValue IMMERSION_MCA_HEARTS_FROM_GOVERNANCE;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.push("territory");
        TERRITORY_MODE = builder
                .comment("HOMELANDS: one continuous regional homeland per kingdom per dimension (the default). Restart to switch.",
                        "BIOME: legacy biome and structure-style classifier. Switching modes preserves saved settlements.")
                .defineEnum("mode", dev.otectus.mcakingdoms.territory.TerritoryMode.HOMELANDS);
        TERRITORY_SPACING = builder
                .comment("Scale in blocks between homeland sites when creating a new homeland layout (512 to 32768).",
                        "Try 1536 for compact campaigns, 3072 normally, 6144 for long expeditions.")
                .defineInRange("spacingBlocks", 3072,
                        dev.otectus.mcakingdoms.territory.HomelandProfile.MIN_SPACING,
                        dev.otectus.mcakingdoms.territory.HomelandProfile.MAX_SPACING);
        TERRITORY_KINGDOMS = builder
                .comment("Empty includes every defined kingdom (including the fallback) when creating a homeland layout.",
                        "Non-empty selects unique fully qualified IDs (for example \"mcakingdoms:yew\").")
                .defineListAllowEmpty(List.of("kingdoms"), List::of, value -> value instanceof String);
        builder.pop();
        builder.push("settlementDiscovery");
        DEFAULT_SETTLEMENT_RADIUS = builder
                .comment("Default horizontal territory radius for detected settlements.")
                .defineInRange("defaultSettlementRadius", 64, 16, 512);
        POI_SEARCH_RADIUS = builder
                .comment("Horizontal radius searched for village POIs when a loaded chunk is inspected.")
                .defineInRange("poiSearchRadius", 48, 16, 256);
        POI_MINIMUM_COUNT = builder
                .comment("Minimum village POIs needed to recognize a settlement.")
                .defineInRange("poiMinimumCount", 5, 1, 64);
        CHUNK_SCANS_PER_TICK = builder
                .comment("Maximum queued loaded chunks inspected per server tick.")
                .defineInRange("chunkScansPerTick", 2, 1, 64);
        CANDIDATE_MERGE_DISTANCE = builder
                .comment("Spatial fallback: anchor distance at which a candidate matches an existing settlement when no village record or shared",
                        "identity decides. With villageIdentity STRUCTURE, point-of-interest clusters outside generated villages use poiLinkDistance",
                        "instead.")
                .defineInRange("candidateMergeDistance", 32, 0, 256);
        VILLAGE_IDENTITY = builder
                .comment("STRUCTURE: every candidate inside a generated village's structure footprint is that village, and records found to",
                        "be pieces of one village are merged. SPATIAL: only the anchor-distance and overlap matching, without merging; for troubleshooting.")
                .defineEnum("villageIdentity", VillageIdentity.STRUCTURE);
        STRUCTURE_MERGE_MARGIN = builder
                .comment("Blocks beyond a generated village's structure box that still belong to that village.")
                .defineInRange("structureMergeMargin", 48, 0, 128);
        AUTO_RECONCILE = builder
                .comment("Merge settlement records that turn out to be pieces of one generated village.")
                .define("autoReconcile", true);
        RECONCILE_ON_STARTUP = builder
                .comment("Also reconcile every record once when the server starts, instead of only as its chunks are scanned.")
                .define("reconcileOnStartup", true);
        RECONCILE_STARTUP_CHUNK_BUDGET = builder
                .comment("Unloaded chunks the start-up reconciliation may read for structure references; the rest reconcile when their chunks load.")
                .defineInRange("reconcileStartupChunkBudget", 64, 0, 4096);
        RECONCILE_CHUNK_READS_PER_TICK = builder
                .comment("Chunk reads the start-up reconciliation spends per server tick.")
                .defineInRange("reconcileChunkReadsPerTick", 4, 1, 64);
        VILLAGE_STRUCTURE_TAGS = builder
                .comment("Structure tags or structure ids treated as generated villages. A leading # is optional.")
                .defineListAllowEmpty(List.of("villageStructureTags"), () -> List.of("minecraft:village"),
                        McaKingdomsConfig::validStructureSelector);
        POI_LINK_DISTANCE = builder
                .comment("Village POIs closer than this, horizontally, belong to one cluster.")
                .defineInRange("poiLinkDistance", 40, 8, 128);
        POI_REQUIRE_HOME_OR_MEETING = builder
                .comment("A POI cluster needs at least one bed or bell to count as a settlement.")
                .define("poiRequireHomeOrMeeting", true);
        POI_SURFACE_ONLY = builder
                .comment("Ignore POI clusters whose mean height is more than 24 blocks below the surface.")
                .define("poiSurfaceOnly", true);
        CANDIDATE_OVERLAP_FRACTION = builder
                .comment("Spatial fallback: share of the smaller area two bounds must overlap for a candidate to match an existing settlement when",
                        "no village record or shared identity decides. With villageIdentity STRUCTURE, point-of-interest clusters outside generated",
                        "villages use poiLinkDistance instead.")
                .defineInRange("candidateOverlapFraction", 0.5, 0.1, 1.0);
        builder.pop();
        builder.push("politics");
        OPEN_FOUNDING = builder.comment("Let a player whose civic residence is in the chosen capital found that kingdom's first government with themselves as leader; operators can always found.")
                .define("openFounding", true);
        POLITICAL_NOTICES = builder
                .comment("Send committed foundings, accessions, vacancies and memorials to players who turned political notices on",
                        "in their own Kingdoms settings (off by default on each client). Only public facts are announced, once.")
                .define("politicalNotices", true);
        OFFICE_BADGES = builder
                .comment("Show public office holders' roles above them to nearby players (each player can hide badges in their settings).")
                .define("officeBadges", true);
        ELECTORATE_SCOPE = builder
                .comment("Who may vote in resident elections: REGISTERED (every active registered resident, default) or ONLINE (only connected residents when voting opens).")
                .defineEnum("electorateScope", ElectorateScope.REGISTERED);
        ELECTORATE_ACTIVITY_DAYS = builder
                .comment("How recently a registered resident must have played (in real days) to be counted as an eligible voter when electorateScope is REGISTERED.")
                .defineInRange("electorateActivityDays", 14, 1, 365);
        OFFER_EXPIRY_TICKS = builder
                .comment("How long office offers, drafts and assignments wait for an answer (72000 = 3 game days).")
                .defineInRange("offerExpiryTicks", 72_000, 1_200, 2_400_000);
        AGREEMENT_PROPOSAL_TICKS = builder
                .comment("How long a proposed agreement between kingdoms stays open (720000 = 30 game days).")
                .defineInRange("agreementProposalTicks", 720_000, 24_000, 7_200_000);
        INTERREGNUM_RECOVERY = builder
                .comment("How a kingdom without a lawful successor finds a new leader: COUNCIL_THEN_ELECTION (survival recovery) or OPERATOR_ONLY.")
                .defineEnum("interregnumRecovery", InterregnumRecovery.COUNCIL_THEN_ELECTION);
        INTERREGNUM_GRACE_TICKS = builder
                .comment("How long the throne stays empty after mourning before automatic interregnum recovery begins (72000 = 3 game days).")
                .defineInRange("interregnumGraceTicks", 72_000, 0, 2_400_000);
        builder.pop();
        builder.push("civicIdentity");
        CIVIC_EVIDENCE_INTERVAL = builder
                .comment("Ticks between positive home-evidence checks for each loaded NPC.")
                .defineInRange("evidenceInterval", 200, 20, 24_000);
        PLAYER_REGISTRATION = builder
                .comment("Let players register or move their own civic residence from verified evidence: their bed-set respawn point",
                        "inside a recognized settlement, while they stand in it. It records a civic home only (no land, office or NPC home).")
                .define("playerRegistration", true);
        RESIDENCE_MOVE_COOLDOWN = builder
                .comment("Game ticks after any residence change before a player may move their residence again (24000 = one",
                        "Minecraft day of server ticks, not wall time). Operators can override it. 0 turns the wait off.")
                .defineInRange("residenceMoveCooldown", 24_000, 0, 2_400_000);
        builder.pop();
        builder.push("migration");
        LEGACY_PROGRESS = builder
                .comment("Opt-in, once per world: before players load, move advancement and statistic progress recorded under the",
                        "pre-rename namespace ultima_kingdoms: to mcakingdoms:. Each changed player file is kept as <file>.ultima-bak first.",
                        "Recipe-book entries are not rewritten; those recipes unlock again when their ingredients are held. Off by default.")
                .define("legacyProgress", false);
        builder.pop();
        builder.push("capitals");
        CAPITALS_INTEROP = builder
                .comment("With MCA Capitals installed: PER_KINGDOM lets Capitals govern the crown of each kingdom whose village is one of its",
                        "governing capitals (MCA: Kingdoms then refuses crown actions there and keeps its civic layer), while kingdoms without a",
                        "Capitals capital keep MCA: Kingdoms governments. ALL_READ_ONLY keeps every MCA: Kingdoms crown action read-only.",
                        "Capitals is only read, never written. Ignored when Capitals is not installed.")
                .defineEnum("interop", CapitalsInterop.PER_KINGDOM);
        builder.pop();
        builder.push("heraldry");
        PHYSICAL_HERALDRY = builder
                .comment("Physical heraldry: kingdom banners, shields and noticeboards bind to a kingdom when placed, and authorized officials",
                        "seal charters at a seal press. Off: new placements stand for no kingdom, no new charter is sealed and no colours change;",
                        "revoking a sealed record and recovering a charter still work, and existing records stay readable. The items exist",
                        "either way, so worlds keep loading.")
                .define("enabled", true);
        builder.pop();
        builder.push("dynasty");
        DYNASTY = builder
                .comment("Dynastic succession and the court. Newly founded governments start with the law configured in defaultLaw",
                        "(mcakingdoms:designated_then_lineage by default), while existing governments keep their saved law until",
                        "their leader or an operator adopts another. Off: no law is adopted, no succession case opens or advances",
                        "and no title is granted or accepted; existing records stay readable, and withdrawing a claim, resigning",
                        "a title and revoking a title still work.")
                .define("enabled", true);
        DYNASTY_ACCEPTANCE = builder
                .comment("Game ticks a player heir has to accept or decline the crown before the succession waits for review (72000 = three",
                        "Minecraft days).")
                .defineInRange("acceptanceTicks", 72_000, 1_200, 2_400_000);
        DYNASTY_MOURNING = builder
                .comment("Game ticks a kingdom mourns a ruler whose death was observed: its pages say so and its banners darken. Shown only;",
                        "no villager or player is changed. 0 turns mourning off.")
                .defineInRange("mourningTicks", 24_000, 0, 2_400_000);
        DYNASTY_CLAIM_COOLDOWN = builder
                .comment("Game ticks after a claim is decided before the same person may file the same kind of claim again (an appeal).",
                        "0 turns the wait off.")
                .defineInRange("claimCooldownTicks", 24_000, 0, 2_400_000);
        DYNASTY_ANNOUNCEMENTS = builder
                .comment("Herald announcements: tell a kingdom's connected officials when its succession law changes, a succession opens under it,",
                        "someone renounces or declines, and a succession waits for review. The death or abdication itself is already a",
                        "political notice; the request to an heir or a council is sent either way.")
                .define("announcements", true);
        DYNASTY_DEFAULT_LAW = builder
                .comment("Succession law given to newly founded governments (existing governments keep their saved law). Unknown IDs fall back to mcakingdoms:manual_only.")
                .define("defaultLaw", "mcakingdoms:designated_then_lineage");
        builder.pop();
        builder.push("development");
        DEVELOPMENT_MODE = builder
                .comment("Settlement development and economy. OFF (the default, also for upgraded worlds): nothing is planned, saved or built.",
                        "OBSERVE: settlement pages explain development from verified buildings and completed works; nothing is debited or built.",
                        "PROJECTS: officials post public works that players fund with real deliveries; finishing one is a recorded milestone,",
                        "and no block is placed. MANAGED_GROWTH: as PROJECTS, and a funded work with a small template is built on its surveyed",
                        "plot in settlements that opted in, a few blocks at a time, in loaded chunks only. FULL_ECONOMY: as MANAGED_GROWTH, plus",
                        "an abstract, clearly labelled goods ledger and capped abstract trade between settlements of kingdoms with an",
                        "agreement in force; no real item or currency is ever created by it. Lowering the mode pauses work and keeps every record;",
                        "stopping or cancelling a work, withdrawing consent, protecting a home, rolling back and claiming refunds work in every mode.")
                .defineEnum("mode", dev.otectus.mcakingdoms.development.DevelopmentMode.OFF);
        DEVELOPMENT_CONSTRUCTION_PAUSED = builder.comment("Pause all construction; funding and records continue.").define("constructionPaused", false);
        DEVELOPMENT_ECONOMY_PAUSED = builder.comment("Pause deliveries, abstract production and abstract trade; construction continues.").define("economyPaused", false);
        DEVELOPMENT_BLOCKS_PER_PASS = builder.comment("Most blocks construction places each second, across the whole server.").defineInRange("blocksPerPass", 4, 1, 32);
        DEVELOPMENT_MAX_PROJECTS = builder.comment("Most open works on the server at once.").defineInRange("maxProjects", 64, 1, 512);
        DEVELOPMENT_PROJECTS_PER_SETTLEMENT = builder.comment("Most open works in one settlement at once.").defineInRange("projectsPerSettlement", 4, 1, 16);
        DEVELOPMENT_TRADE_CAP = builder.comment("Most abstract units of one commodity two settlements trade per Minecraft day (FULL_ECONOMY). 0 turns trade off.")
                .defineInRange("tradeCap", 8, 0, 64);
        DEVELOPMENT_HOME_RADIUS = builder.comment("Blocks around a player's protected home (their bed) that no construction touches.").defineInRange("homeProtectionRadius", 8, 0, 32);
        DEVELOPMENT_DIMENSIONS = builder.comment("Dimensions where construction may happen. Other dimensions are never built in.")
                .defineListAllowEmpty(List.of("dimensions"), () -> List.of("minecraft:overworld"), value -> value instanceof String text && ResourceLocation.tryParse(text) != null);
        builder.pop();
        builder.push("waystones");
        WAYSTONE_SETTLEMENT_NAMES = builder
                .comment("With Waystones installed: a normal waystone inside a recognized settlement is named after it when it first needs a name",
                        "(a generated stone's first activation, or a newly placed unnamed stone). Existing names and every name a player chooses are kept.")
                .define("settlementNames", true);
        WAYSTONE_PENDING_TICKS = builder
                .comment("How long a new waystone waits for its settlement to be recognized before it keeps Waystones' own name, in ticks.")
                .defineInRange("pendingTicks", 6000, 200, 72000);
        builder.pop();
        builder.push("conversation");
        CONVERSATION_ACCESS = builder
                .comment("Server-authoritative conversational governance level (0.6.0).",
                        "FULL: players can ask, review and commit lawful governance, staffing, diplomacy, treasury, justice and defence decisions through MCA: Conversations.",
                        "READ_ONLY: villagers explain live world facts, roles and referrals without mutating state.",
                        "OFF: disables the 0.6.0 conversational audience bridge; Kingdom Hub and commands remain usable.")
                .defineEnum("access", ConversationAccess.FULL);
        APPOINTMENT_OFFERS = builder
                .comment("Allow creating new pending appointment offers and nominations (for players and third-party NPC nominations).",
                        "Turning this off still allows answering or withdrawing already pending offers.")
                .define("appointmentOffers", true);
        NPC_CLERICAL_DUTIES = builder
                .comment("Allow NPC officials (registrar, works reeve, commons speaker, herald) to perform bounded clerical maintenance.")
                .define("npcClericalDuties", true);
        PUBLIC_CONCERN_INTERVAL = builder
                .comment("Ticks between bounded public-concern evaluation passes per settlement (2400 = 2 minutes).")
                .defineInRange("publicConcernIntervalTicks", 2400, 200, 72_000);
        CIVILIAN_NPC_RESPONSES = builder
                .comment("Allow governments whose charter opted into the civilian NPC response policy to evaluate incoming recognition and eligible nonmilitary accords.")
                .define("civilianNpcResponses", true);
        STEWARD_REMINDER_TICKS = builder
                .comment("Shortest time in ticks between steward reminders about the same subject (12000 = half a game day).")
                .defineInRange("stewardReminderTicks", 12_000, 1_200, 168_000);
        builder.pop();
        builder.push("immersion");
        IMMERSION_VILLAGER_FEELINGS = builder
                .comment("Let villagers' MCA hearts and personalities have a small effect on petitions, NPC elections, court offers and dialogue (read-only; never affects permissions, taxes, punishment or inheritance).")
                .define("villagerFeelings", true);
        IMMERSION_FEELINGS_STRENGTH = builder
                .comment("Multiplier on villager feeling strength (0.0 disables the effect; final modifier is always bounded to ±20).")
                .defineInRange("feelingsStrength", 1.0, 0.0, 2.0);
        IMMERSION_MCA_HEARTS_FROM_GOVERNANCE = builder
                .comment("Opt-in: allow good governance (resolved petitions or rescued residents) to raise a villager's MCA hearts by at most +3 per day. Kingdoms never removes hearts.")
                .define("mcaHeartsFromGovernance", false);
        builder.pop();
        SPEC = builder.build();
    }

    private static volatile ConversationAccess conversationAccessOverride;

    /** Effective conversational governance level, honoring transient test overrides without rewriting NightConfig TOML. */
    public static ConversationAccess conversationAccess() {
        ConversationAccess override = conversationAccessOverride;
        if (override != null) return override;
        try {
            return SPEC.isLoaded() ? CONVERSATION_ACCESS.get() : ConversationAccess.FULL;
        } catch (IllegalStateException unloaded) {
            return ConversationAccess.FULL;
        }
    }

    public static void overrideConversationAccessForTests(ConversationAccess value) {
        conversationAccessOverride = value;
    }

    private static boolean validStructureSelector(Object value) {
        return value instanceof String text
                && ResourceLocation.tryParse(text.startsWith("#") ? text.substring(1) : text) != null;
    }

    private McaKingdomsConfig() {
    }
}
