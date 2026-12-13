package dev.otectus.mcakingdoms.warfare;

import net.minecraftforge.common.ForgeConfigSpec;

import java.util.ArrayList;
import java.util.List;

/** Warfare features default on; provider capability, preset policy and actor authorization govern each operation. */
public final class WarfareConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue ENABLED;
    public static final ForgeConfigSpec.BooleanValue MILITARY, CONTRACTS, TARGET_POLICY, WORLD_CONTEXT, PROTECT_CAPITALS, REQUIRE_DEFENDER_ONLINE;
    public static final ForgeConfigSpec.IntValue INTERVAL, BUDGET;
    public static final ForgeConfigSpec.IntValue NOTICE, CAMPAIGN_DURATION, MOBILIZATION_TICKS, UNIT_BUDGET;

    static {
        var builder = new ForgeConfigSpec.Builder().push("political_warfare");
        ENABLED = builder.comment("Enable warfare features: territory, campaigns, accords, native companies, civilian recovery and world context.",
                        "Disabling preserves every record; the switches below turn off one feature each.")
                .define("enabled", true);
        MILITARY = builder.comment("Campaigns, settlement control agreements and temporary recruit deployments (Recruits 1.15.2 when used for legacy deployments).",
                        "Off refuses new military actions; existing records stay readable.")
                .define("militaryActions", true);
        CONTRACTS = builder.comment("Civilian recovery contracts offered by settlement contacts. Contracts that belong to an evolving-world opportunity or",
                        "protection obligation follow that system instead.")
                .define("civilianContracts", true);
        TARGET_POLICY = builder.comment("Limit what native soldiers, recruits and mapped armies may attack: not their own faction or allies, and villagers, players under",
                        "safe conduct and neutral companions only under local enforcement rules.")
                .define("targetProtection", true);
        WORLD_CONTEXT = builder.comment("World sites, institution routes, route travel and encounters.").define("worldContext", true);
        PROTECT_CAPITALS = builder.comment("Refuse campaigns and sovereignty transfers against a kingdom's capital seat unless an affirmative rule overrides it.").define("protectCapitals", true);
        REQUIRE_DEFENDER_ONLINE = builder.comment("Bound settlement sieges require the native defending leader online. Does not change unbound native claims.")
                .define("requireDefenderOnline", true);
        NOTICE = builder.comment("Game ticks between declaring a campaign and its start (default 1200 = 1 minute at 20 ticks per second). Requires restart/reload validation.")
                .defineInRange("campaignNoticeTicks", 1200, 20, 168000);
        CAMPAIGN_DURATION = builder.comment("Game ticks a campaign, and a proposed control agreement, stays open before it expires (default 168000 = 7 simulation days).")
                .defineInRange("campaignDurationTicks", 168000, 1200, 2400000);
        MOBILIZATION_TICKS = builder.comment("Game ticks a temporary recruit deployment lasts before the recruit's original orders are restored (default 6000 = 5 minutes).")
                .defineInRange("mobilizationTicks", 6000, 100, 24000);
        UNIT_BUDGET = builder.comment("Most temporary provider recruits one player may have deployed at the same time.").defineInRange("unitsPerCommander", 16, 1, 64);
        INTERVAL = builder.comment("Ticks between bounded native snapshot reconciliation batches.").defineInRange("reconcileInterval", 100, 20, 1200);
        BUDGET = builder.comment("Settlement control records and campaigns examined per reconciliation batch.").defineInRange("claimsPerBatch", 8, 1, 32);
        builder.pop();

        Presets.define(builder);
        NativeWarfare.define(builder);
        Policy.define(builder);
        Limits.define(builder);
        SPEC = builder.build();
    }

    private static volatile Boolean enabledOverride;

    /** Whether warfare is on: the {@code enabled} setting, or a packaged scenario's override (no config file is rewritten mid-run). */
    public static boolean enabled() {
        var forced = enabledOverride;
        if (forced != null) return forced;
        return get(ENABLED, Boolean.TRUE);
    }

    /** Test seam for packaged scenarios: forces {@link #enabled()} without {@code ConfigValue.set}, whose file write can race Forge's watcher; null restores the setting. */
    public static void overrideEnabledForTests(Boolean enabled) { enabledOverride = enabled; }

    public static <T> T get(ForgeConfigSpec.ConfigValue<T> value, T fallback) {
        if (value == null) return fallback;
        try {
            return value.get();
        } catch (IllegalStateException | NullPointerException unloaded) {
            return fallback;
        }
    }

    public static final class Presets {
        public enum WarfarePreset {
            PEACEFUL,
            WITNESSED,
            LIVING_WORLD,
            FRONTIER
        }

        public static ForgeConfigSpec.EnumValue<WarfarePreset> PRESET;

        private Presets() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("warfare_presets");
            PRESET = b.comment(
                    "Default ruleset preset (LIVING_WORLD for fresh worlds; WITNESSED keeps affiliated-player admission for upgraded active worlds):",
                    "  PEACEFUL     - No hostile campaign generation or activation; keeps history, safe return, relief and optional training.",
                    "  WITNESSED    - Preserves affiliated-player admission for major consequences (upgrade default when active world lacks stricter choice).",
                    "  LIVING_WORLD - Recommended fresh-world default: autonomous NPC wars, protected player interests, temporary fieldworks only.",
                    "  FRONTIER     - Higher activity, multiple fronts and broader objectives; PvP/capital transfer/offline loss/property damage still need their own affirmative settings.")
                    .defineEnum("preset", WarfarePreset.LIVING_WORLD);
            b.pop();
        }

        public record EffectivePolicy(
                WarfarePreset preset,
                boolean nativeWarfareActive,
                boolean npcWarsEnabled,
                boolean playerAdmissionRequiredForMajorConsequences,
                boolean expandedObjectives,
                boolean pvpAllowed,
                boolean capitalTransferAllowed,
                boolean offlineTerritorialLossAllowed,
                boolean propertyDamageAllowed,
                boolean civilianCaptureAllowed,
                boolean temporaryFieldworksAllowed,
                String source,
                List<String> diagnostics) { }

        /**
         * Resolves effective warfare behavior following §13 precedence:
         * 1. Server prohibitions & legal vetoes win
         * 2. Explicit world choices
         * 3. Preset defaults
         * 4. Data tuning
         */
        public static EffectivePolicy resolveEffectivePolicy(
                boolean serverPvpEnabled,
                boolean hasActiveLegacyWorld,
                boolean explicitWorldChosen,
                WarfarePreset configuredOrWorldPreset,
                boolean explicitWorldMilitaryDisable,
                boolean legacyArmiesOff,
                boolean ambiguousUpgrade) {
            List<String> diagnostics = new ArrayList<>();
            boolean masterEnabled = WarfareConfig.enabled() && get(NativeWarfare.ENABLED, Boolean.TRUE);
            WarfarePreset chosen = configuredOrWorldPreset == null ? WarfarePreset.LIVING_WORLD : configuredOrWorldPreset;
            WarfarePreset effective = chosen;
            String source;

            if (!masterEnabled || explicitWorldMilitaryDisable || ambiguousUpgrade) {
                effective = WarfarePreset.PEACEFUL;
                if (!masterEnabled) source = "server_veto:disabled";
                else if (ambiguousUpgrade) {
                    source = "upgrade_review:peaceful_hold";
                    diagnostics.add("warfare.mcakingdoms.config.ambiguous_upgrade");
                } else {
                    source = "world_choice:military_disabled";
                }
            } else if (explicitWorldChosen) {
                source = "world_choice:" + chosen.name();
            } else if (hasActiveLegacyWorld && chosen == WarfarePreset.LIVING_WORLD) {
                effective = WarfarePreset.WITNESSED;
                source = "upgrade_default:WITNESSED";
            } else {
                source = "preset:" + chosen.name();
            }

            if (legacyArmiesOff) {
                diagnostics.add("warfare.mcakingdoms.config.legacy_armies_blocked");
            }

            boolean npcWars = masterEnabled && effective != WarfarePreset.PEACEFUL
                    && get(NativeWarfare.AUTONOMOUS_NPC_WARS, Boolean.TRUE) && get(MILITARY, Boolean.TRUE);
            boolean witnessed = effective == WarfarePreset.WITNESSED || get(REQUIRE_DEFENDER_ONLINE, Boolean.TRUE);
            boolean expanded = effective == WarfarePreset.FRONTIER;

            boolean pvp = masterEnabled && serverPvpEnabled && get(Policy.ALLOW_PVP_WARFARE, Boolean.FALSE);
            if (!serverPvpEnabled && get(Policy.ALLOW_PVP_WARFARE, Boolean.FALSE)) {
                diagnostics.add("warfare.mcakingdoms.config.server_pvp_veto");
            }
            boolean capitalTransfer = masterEnabled && !get(PROTECT_CAPITALS, Boolean.TRUE)
                    && get(Policy.ALLOW_CAPITAL_TRANSFER, Boolean.FALSE);
            if (get(PROTECT_CAPITALS, Boolean.TRUE) && get(Policy.ALLOW_CAPITAL_TRANSFER, Boolean.FALSE)) {
                diagnostics.add("warfare.mcakingdoms.config.capital_veto");
            }
            boolean offlineLoss = masterEnabled && !witnessed && get(Policy.ALLOW_OFFLINE_TERRITORIAL_LOSS, Boolean.FALSE);
            boolean propDamage = masterEnabled && effective != WarfarePreset.PEACEFUL
                    && get(Policy.ALLOW_PROPERTY_DAMAGE, Boolean.FALSE);
            boolean civilianCapture = masterEnabled && effective != WarfarePreset.PEACEFUL
                    && get(Policy.ALLOW_CIVILIAN_CAPTURE, Boolean.FALSE);
            boolean tempFieldworks = masterEnabled && get(NativeWarfare.ALLOW_TEMPORARY_FIELDWORKS, Boolean.TRUE);

            return new EffectivePolicy(effective, masterEnabled && effective != WarfarePreset.PEACEFUL,
                    npcWars, witnessed, expanded, pvp, capitalTransfer, offlineLoss,
                    propDamage, civilianCapture, tempFieldworks, source, List.copyOf(diagnostics));
        }
    }

    public static final class NativeWarfare {
        public static ForgeConfigSpec.BooleanValue ENABLED;
        public static ForgeConfigSpec.BooleanValue AUTONOMOUS_NPC_WARS;
        public static ForgeConfigSpec.BooleanValue USE_CIVIC_BRIDGE_IF_AVAILABLE;
        public static ForgeConfigSpec.BooleanValue ALLOW_TEMPORARY_FIELDWORKS;
        public static ForgeConfigSpec.IntValue FOUNDING_PROTECTION_DAYS;
        public static ForgeConfigSpec.IntValue OFFLINE_GRACE_TICKS;

        private NativeWarfare() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("native_warfare");
            ENABLED = b.comment("Enable the standalone native warfare system (independent of Living Realms civic enablement). Reload-safe; disabling settles active queues cleanly.")
                    .define("enabled", true);
            AUTONOMOUS_NPC_WARS = b.comment("Allow autonomous NPC polities to pursue utility-planned campaigns and diplomacy when permitted by the active preset.")
                    .define("autonomousNpcWars", true);
            USE_CIVIC_BRIDGE_IF_AVAILABLE = b.comment("Reuse Living Realms civic sovereignty, residents and supplies when Living Realms is enabled.")
                    .define("useCivicBridgeIfAvailable", true);
            FOUNDING_PROTECTION_DAYS = b.comment("Default simulation days (24000 ticks/day) a newly enrolled settlement is shielded from offensive wars and annexation (still able to defend).")
                    .defineInRange("foundingProtectionDays", 3, 0, 30);
            OFFLINE_GRACE_TICKS = b.comment("Simulation ticks of defender offline grace before siege timeout/stalled withdrawal takes effect.")
                    .defineInRange("offlineGraceTicks", 24000, 0, 240000);
            ALLOW_TEMPORARY_FIELDWORKS = b.comment("Allow temporary reversible fieldworks during tactical sieges (strictly journaled and restored on termination).")
                    .define("allowTemporaryFieldworks", true);
            b.pop();
        }
    }

    public static final class Policy {
        public enum CasualtyMode {
            REVERSIBLE_WOUNDS_FIRST,
            BALANCED,
            LETHAL
        }

        public static ForgeConfigSpec.BooleanValue ALLOW_PVP_WARFARE;
        public static ForgeConfigSpec.BooleanValue ALLOW_CAPITAL_TRANSFER;
        public static ForgeConfigSpec.BooleanValue ALLOW_OFFLINE_TERRITORIAL_LOSS;
        public static ForgeConfigSpec.BooleanValue ALLOW_PROPERTY_DAMAGE;
        public static ForgeConfigSpec.BooleanValue ALLOW_CIVILIAN_CAPTURE;
        public static ForgeConfigSpec.BooleanValue PLAYER_PROTECTION_DEFAULT;
        public static ForgeConfigSpec.EnumValue<CasualtyMode> CASUALTY_MODE;

        private Policy() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("warfare_policy");
            ALLOW_PVP_WARFARE = b.comment("Allow voluntary enlisted player-versus-player warfare effects when server PvP is also enabled (false by default).")
                    .define("allowPvpWarfare", false);
            ALLOW_CAPITAL_TRANSFER = b.comment("Affirmative opt-in allowing capital transfer if protectCapitals is also false (never inferred from legacy defaults).")
                    .define("allowCapitalTransfer", false);
            ALLOW_OFFLINE_TERRITORIAL_LOSS = b.comment("Affirmative opt-in allowing offline territorial loss after grace expiry (never inferred on upgrade).")
                    .define("allowOfflineTerritorialLoss", false);
            ALLOW_PROPERTY_DAMAGE = b.comment("Affirmative opt-in allowing reversible structural effects inside siege footprints (false by default).")
                    .define("allowPropertyDamage", false);
            ALLOW_CIVILIAN_CAPTURE = b.comment("Affirmative opt-in allowing capture/detention of eligible non-combatants (identity preserved; false by default).")
                    .define("allowCivilianCapture", false);
            PLAYER_PROTECTION_DEFAULT = b.comment("Protect unaffiliated players, families, spectators and safe-conduct envoys from combat targeting.")
                    .define("playerProtectionDefault", true);
            CASUALTY_MODE = b.comment("Soldier casualty handling: REVERSIBLE_WOUNDS_FIRST favors retreat and convalescence.")
                    .defineEnum("casualtyMode", CasualtyMode.REVERSIBLE_WOUNDS_FIRST);
            b.pop();
        }
    }

    public static final class Limits {
        public static ForgeConfigSpec.IntValue ENROLLMENT_BATCH_SIZE;
        public static ForgeConfigSpec.IntValue AI_CADENCE_TICKS;
        public static ForgeConfigSpec.IntValue DIPLOMACY_DEMAND_TICKS;
        public static ForgeConfigSpec.IntValue MAX_ARMIES_PER_POLITY;
        public static ForgeConfigSpec.IntValue MAX_ACTIVE_BATTLES;
        public static ForgeConfigSpec.IntValue MAX_BATTLE_ENTITIES_PER_SIDE;
        public static ForgeConfigSpec.IntValue MAX_REINFORCEMENT_BUDGET;
        public static ForgeConfigSpec.IntValue MAX_CONVOYS_PER_POLITY;
        public static ForgeConfigSpec.IntValue PROFESSIONAL_POOL_PER_TOWN;
        public static ForgeConfigSpec.IntValue CIVILIAN_FLOOR_RESERVE;
        public static ForgeConfigSpec.IntValue ROUTE_WORK_PER_TICK;
        public static ForgeConfigSpec.IntValue WORLD_EDIT_BLOCKS_PER_TICK;
        public static ForgeConfigSpec.IntValue MAX_PACKET_RATE_PER_SEC;
        public static ForgeConfigSpec.IntValue MAX_HISTORY_ENTRIES;

        private Limits() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("warfare_limits");
            ENROLLMENT_BATCH_SIZE = b.comment("Maximum settlements inspected per bounded enrollment batch.").defineInRange("enrollmentBatchSize", 8, 1, 64);
            AI_CADENCE_TICKS = b.comment("Simulation ticks between utility-planner decisions per active polity.").defineInRange("aiCadenceTicks", 200, 20, 24000);
            DIPLOMACY_DEMAND_TICKS = b.comment("Default diplomatic ultimatum window before notice begins (default 48000 = 2 simulation days; never consumes active campaign duration).")
                    .defineInRange("diplomacyDemandTicks", 48000, 1200, 240000);
            MAX_ARMIES_PER_POLITY = b.comment("Maximum active field companies per polity.").defineInRange("maxArmiesPerPolity", 4, 1, 16);
            MAX_ACTIVE_BATTLES = b.comment("Maximum simultaneous tactical engagements server-wide.").defineInRange("maxActiveBattles", 4, 1, 16);
            MAX_BATTLE_ENTITIES_PER_SIDE = b.comment("Maximum materialized soldiers per side in one tactical battle (surplus waits in finite reserve).").defineInRange("maxBattleEntitiesPerSide", 24, 4, 64);
            MAX_REINFORCEMENT_BUDGET = b.comment("Finite reserve reinforcement ceiling per engagement.").defineInRange("maxReinforcementBudget", 36, 0, 128);
            MAX_CONVOYS_PER_POLITY = b.comment("Maximum simultaneous supply convoys per polity.").defineInRange("maxConvoysPerPolity", 6, 1, 32);
            PROFESSIONAL_POOL_PER_TOWN = b.comment("Cap on native standing-garrison professionals per settled town.").defineInRange("professionalPoolPerTown", 24, 0, 128);
            CIVILIAN_FLOOR_RESERVE = b.comment("Minimum adult residents retained for civilian life when levying or recruiting.").defineInRange("civilianFloorReserve", 4, 0, 64);
            ROUTE_WORK_PER_TICK = b.comment("Maximum graph edges expanded per tick during route planning.").defineInRange("routeWorkPerTick", 64, 8, 512);
            WORLD_EDIT_BLOCKS_PER_TICK = b.comment("Maximum reversible temporary fieldwork blocks applied/restored per tick.").defineInRange("worldEditBlocksPerTick", 32, 4, 256);
            MAX_PACKET_RATE_PER_SEC = b.comment("Maximum War Room / Field Command packets processed per player per second.").defineInRange("maxPacketRatePerSec", 10, 1, 60);
            MAX_HISTORY_ENTRIES = b.comment("Maximum public & strategic warfare history entries retained in store.").defineInRange("maxHistoryEntries", 2048, 128, 8192);
            b.pop();
        }

        public record TimingValidation(boolean valid, String reasonKey, long minimumRequiredActiveTicks) { }

        /**
         * Validates §13 timing invariants: demand precedes notice without consuming the active window,
         * and the active duration accommodates the objective's route, setup, and completion floor.
         */
        public static TimingValidation validateTiming(
                long demandTicks, long noticeTicks, long activeDurationTicks, long minRouteAndSetupTicks) {
            if (demandTicks < 0 || noticeTicks < 20 || minRouteAndSetupTicks < 0) {
                return new TimingValidation(false, "warfare.mcakingdoms.timing.invalid_bounds", Math.max(0L, minRouteAndSetupTicks));
            }
            if (activeDurationTicks < minRouteAndSetupTicks) {
                return new TimingValidation(false, "warfare.mcakingdoms.timing.active_window_too_short", minRouteAndSetupTicks);
            }
            return new TimingValidation(true, "", minRouteAndSetupTicks);
        }
    }

    private WarfareConfig() { }
}
