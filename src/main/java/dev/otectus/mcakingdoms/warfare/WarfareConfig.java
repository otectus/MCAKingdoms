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
    public static final ForgeConfigSpec.IntValue NOTICE, CAMPAIGN_DURATION, MOBILIZATION_TICKS, UNIT_BUDGET, RECORD_RETENTION_DAYS;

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
        RECORD_RETENTION_DAYS = builder.comment("How long finished Recruits campaigns, accords and unreferenced receipts stay in detail before archiving (in game days).")
                .defineInRange("recordRetentionDays", 30, 1, 365);
        builder.pop();

        Presets.define(builder);
        NativeWarfare.define(builder);
        Companies.define(builder);
        Timing.define(builder);
        Outcomes.define(builder);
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
        public enum RealmArmyExecutor {
            AUTO,
            NATIVE,
            REALMS
        }

        public static ForgeConfigSpec.BooleanValue ENABLED;
        public static ForgeConfigSpec.BooleanValue AUTONOMOUS_NPC_WARS;
        public static ForgeConfigSpec.BooleanValue USE_CIVIC_BRIDGE_IF_AVAILABLE;
        public static ForgeConfigSpec.BooleanValue ALLOW_TEMPORARY_FIELDWORKS;
        public static ForgeConfigSpec.IntValue FOUNDING_PROTECTION_DAYS;
        public static ForgeConfigSpec.EnumValue<RealmArmyExecutor> REALM_ARMIES;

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
            ALLOW_TEMPORARY_FIELDWORKS = b.comment("Allow temporary reversible fieldworks during tactical sieges (strictly journaled and restored on termination).")
                    .define("allowTemporaryFieldworks", true);
            REALM_ARMIES = b.comment("Which system fights wars started by Living Realms: AUTO uses Native Warfare in fresh worlds and Realms in older worlds, NATIVE forces Native Warfare, REALMS keeps realm armies.")
                    .defineEnum("realmArmies", RealmArmyExecutor.AUTO);
            b.pop();
        }
    }

    /**
     * Resolves whether Living Realms settlements delegate field armies to Native Warfare companies
     * ({@code true}) or keep legacy Living Realms armies ({@code false}) under {@code native_warfare.realmArmies}.
     */
    public static boolean usesNativeRealmArmies(net.minecraft.server.MinecraftServer server) {
        if (!enabled() || !get(NativeWarfare.ENABLED, Boolean.TRUE)) {
            return false;
        }
        NativeWarfare.RealmArmyExecutor mode = get(NativeWarfare.REALM_ARMIES, NativeWarfare.RealmArmyExecutor.AUTO);
        if (mode == NativeWarfare.RealmArmyExecutor.NATIVE) return true;
        if (mode == NativeWarfare.RealmArmyExecutor.REALMS) return false;
        if (server != null && server.isSameThread()) {
            try {
                return dev.otectus.mcakingdoms.core.WorldRulesData.get(server).isNativeBaseline();
            } catch (RuntimeException ignored) {
                return true;
            }
        }
        return true;
    }

    public static final class Companies {
        public static ForgeConfigSpec.IntValue COMPANIES_PER_TOWN;
        public static ForgeConfigSpec.IntValue MAX_COMPANY_SIZE;
        public static ForgeConfigSpec.IntValue RAISE_COST_PER_SOLDIER;
        public static ForgeConfigSpec.IntValue NUTRITION_PER_SOLDIER_DAY;
        public static ForgeConfigSpec.IntValue RAISE_COOLDOWN_DAYS;

        private Companies() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("warfare_companies");
            COMPANIES_PER_TOWN = b.comment("Most companies one settlement can keep.").defineInRange("companiesPerTown", 2, 0, 8);
            MAX_COMPANY_SIZE = b.comment("Largest company that can be raised (existing larger companies remain).").defineInRange("maxCompanySize", 16, 4, 64);
            RAISE_COST_PER_SOLDIER = b.comment("Cost in service credits (or realm money when Living Realms pays) to equip each new soldier.").defineInRange("raiseCostPerSoldier", 2, 0, 100);
            NUTRITION_PER_SOLDIER_DAY = b.comment("Food each soldier uses per day on campaign (home duty uses half; 0 turns off hunger for soldiers).").defineInRange("nutritionPerSoldierDay", 6, 0, 20);
            RAISE_COOLDOWN_DAYS = b.comment("Game days to wait before the same settlement can raise another company (not applied after disbanding without fighting).").defineInRange("raiseCooldownDays", 3, 0, 30);
            b.pop();
        }
    }

    public static final class Timing {
        public static ForgeConfigSpec.IntValue DEMAND_WINDOW_TICKS;
        public static ForgeConfigSpec.IntValue NOTICE_TICKS;
        public static ForgeConfigSpec.IntValue WAR_DURATION_DAYS;
        public static ForgeConfigSpec.IntValue CEASEFIRE_TICKS;
        public static ForgeConfigSpec.IntValue TRUCE_DAYS;
        public static ForgeConfigSpec.IntValue WAR_COOLDOWN_DAYS;

        private Timing() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("warfare_timing");
            DEMAND_WINDOW_TICKS = b.comment("Ticks to answer a diplomatic demand before it can become a war (Frontier uses half).").defineInRange("demandWindowTicks", 24000, 1200, 168000);
            NOTICE_TICKS = b.comment("Warning ticks between declaring a Native Warfare war and the first attack.").defineInRange("noticeTicks", 12000, 1200, 168000);
            WAR_DURATION_DAYS = b.comment("Longest active period of a Native Warfare war in game days.").defineInRange("warDurationDays", 7, 1, 60);
            CEASEFIRE_TICKS = b.comment("Ticks for both sides to agree terms after fighting stops before default terms apply.").defineInRange("ceasefireTicks", 12000, 1200, 168000);
            TRUCE_DAYS = b.comment("Peace period in game days after a war concludes.").defineInRange("truceDays", 3, 1, 60);
            WAR_COOLDOWN_DAYS = b.comment("Minimum game days before the same NPC power can start another war (adjusted by preset).").defineInRange("warCooldownDays", 10, 0, 200);
            b.pop();
        }
    }

    public static final class Outcomes {
        public enum AnnexationRule {
            NEVER,
            TREATY,
            OCCUPATION
        }

        public static ForgeConfigSpec.IntValue OCCUPATION_DAYS;
        public static ForgeConfigSpec.EnumValue<AnnexationRule> ANNEXATION;

        private Outcomes() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("warfare_outcomes");
            OCCUPATION_DAYS = b.comment("Longest time in game days a captured settlement can be occupied (shared by Native Warfare and Living Realms).").defineInRange("occupationDays", 5, 1, 60);
            ANNEXATION = b.comment("How land can change hands: NEVER, by signed TREATY, or after completed OCCUPATION (capital and offline protections always win).").defineEnum("annexation", AnnexationRule.TREATY);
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
            CASUALTY_MODE = b.comment("Soldier casualty handling: REVERSIBLE_WOUNDS_FIRST favors retreat and convalescence.")
                    .defineEnum("casualtyMode", CasualtyMode.REVERSIBLE_WOUNDS_FIRST);
            b.pop();
        }
    }

    public static final class Limits {
        public static ForgeConfigSpec.IntValue ENROLLMENT_BATCH_SIZE;
        public static ForgeConfigSpec.IntValue AI_CADENCE_TICKS;
        public static ForgeConfigSpec.IntValue MAX_BATTLE_ENTITIES_PER_SIDE;
        public static ForgeConfigSpec.IntValue PROFESSIONAL_POOL_PER_TOWN;
        public static ForgeConfigSpec.IntValue CIVILIAN_FLOOR_RESERVE;
        public static ForgeConfigSpec.IntValue MAX_PACKET_RATE_PER_SEC;
        public static ForgeConfigSpec.IntValue MAX_CONCURRENT_NPC_WARS;

        private Limits() { }

        static void define(ForgeConfigSpec.Builder b) {
            b.push("warfare_limits");
            ENROLLMENT_BATCH_SIZE = b.comment("Maximum settlements inspected per bounded enrollment batch.").defineInRange("enrollmentBatchSize", 8, 1, 64);
            AI_CADENCE_TICKS = b.comment("Simulation ticks between utility-planner decisions per active polity.").defineInRange("aiCadenceTicks", 200, 20, 24000);
            MAX_BATTLE_ENTITIES_PER_SIDE = b.comment("Maximum materialized soldiers per side in one tactical battle (surplus waits in finite reserve).").defineInRange("maxBattleEntitiesPerSide", 24, 4, 64);
            PROFESSIONAL_POOL_PER_TOWN = b.comment("Cap on native standing-garrison professionals per settled town.").defineInRange("professionalPoolPerTown", 24, 0, 128);
            CIVILIAN_FLOOR_RESERVE = b.comment("Minimum adult residents retained for civilian life when levying or recruiting.").defineInRange("civilianFloorReserve", 4, 0, 64);
            MAX_PACKET_RATE_PER_SEC = b.comment("Maximum War Room / Field Command packets processed per player per second.").defineInRange("maxPacketRatePerSec", 10, 1, 60);
            MAX_CONCURRENT_NPC_WARS = b.comment("Most NPC-started Native Warfare wars running at once (0 stops new NPC-started wars).").defineInRange("maxConcurrentNpcWars", 3, 0, 32);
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
