package dev.otectus.mcakingdoms.core.conflict;

import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.server.MinecraftServer;

import java.util.Objects;
import java.util.UUID;

/**
 * Shared server-authoritative protection check order for every war system (SPEC-06, Section 6.6).
 *
 * <p>Checks in exact order and stops at the first refusal:
 * master switches -> peace preset -> founding protection -> truce or charter ->
 * capital protection -> defender online -> target policy -> war goal.
 */
public final class ConflictRules {
    private ConflictRules() {
    }

    public enum WarIntent {
        DEFEND,
        RAID,
        VASSALIZE,
        OCCUPY,
        CONQUER,
        LIBERATE,
        CROSSING
    }

    public record PowerRef(UUID id, String kind, boolean playerLed) {
        public PowerRef {
            kind = kind == null ? "" : kind;
        }
    }

    public record Decision(
            boolean allowed,
            String reasonKey,
            String fallbackMessage,
            String nextStepKey,
            String nextStepFallback,
            java.util.List<String> reasonArgs) {
        public Decision {
            reasonKey = reasonKey == null ? "" : reasonKey;
            fallbackMessage = fallbackMessage == null ? "" : fallbackMessage;
            nextStepKey = nextStepKey == null ? "" : nextStepKey;
            nextStepFallback = nextStepFallback == null ? "" : nextStepFallback;
            reasonArgs = reasonArgs == null ? java.util.List.of() : java.util.List.copyOf(reasonArgs);
        }

        public Decision(
                boolean allowed,
                String reasonKey,
                String fallbackMessage,
                String nextStepKey,
                String nextStepFallback) {
            this(allowed, reasonKey, fallbackMessage, nextStepKey, nextStepFallback, java.util.List.of());
        }

        public static Decision allow() {
            return new Decision(true, "", "", "", "", java.util.List.of());
        }

        public static Decision deny(String reasonKey, String fallbackMessage, String nextStepKey, String nextStepFallback) {
            return new Decision(false, reasonKey, fallbackMessage, nextStepKey, nextStepFallback, java.util.List.of());
        }

        public static Decision denyWithArg(
                String reasonKey, String fallbackMessage, String arg, String nextStepKey, String nextStepFallback) {
            return new Decision(false, reasonKey, fallbackMessage, nextStepKey, nextStepFallback,
                    arg == null || arg.isBlank() ? java.util.List.of() : java.util.List.of(arg));
        }
    }

    /** Pure evaluation input so unit tests (T-12) verify the exact refusal precedence without a running server. */
    public record ProtectionInput(
            boolean masterEnabled,
            boolean militaryEnabled,
            boolean peacefulPreset,
            boolean foundingProtected,
            long foundingRemainingTicks,
            String truceOrCharterReasonKey,
            String truceOrCharterFallback,
            boolean isCapital,
            boolean protectCapitals,
            boolean allowCapitalTransfer,
            boolean defenderPlayerLed,
            boolean defenderOnline,
            boolean requireDefenderOnline,
            boolean allowOfflineLoss,
            boolean targetPolicyBlocked,
            String goalBlockedReasonKey,
            String goalBlockedFallback,
            WarIntent intent) {
    }

    /** Evaluates protection checks in exact Section 6.6 order, stopping at the first refusal. */
    public static Decision evaluate(ProtectionInput in) {
        Objects.requireNonNull(in, "input");
        WarIntent intent = in.intent() == null ? WarIntent.OCCUPY : in.intent();

        // 1. Master switches
        if (!in.masterEnabled() || !in.militaryEnabled()) {
            return Decision.deny(
                    "warfare.mcakingdoms.conflict.disabled",
                    "Warfare and military actions are disabled on this server.",
                    "warfare.mcakingdoms.conflict.next.rules",
                    "Check Server Rules to see active warfare settings.");
        }
        // 2. Peace preset
        if (in.peacefulPreset()) {
            return Decision.deny(
                    "warfare.mcakingdoms.conflict.peaceful",
                    "Offensive warfare is turned off under the Peaceful preset.",
                    "warfare.mcakingdoms.conflict.next.diplomacy",
                    "Use diplomacy, trade or aid instead.");
        }
        // Defense of own/allied towns is never blocked by offensive target protections.
        if (intent == WarIntent.DEFEND) {
            return Decision.allow();
        }
        // 3. Founding protection
        if (in.foundingProtected()) {
            return Decision.deny(
                    "warfare.mcakingdoms.protection.founding",
                    "That settlement is still under founding protection.",
                    "warfare.mcakingdoms.conflict.next.wait_protection",
                    "Wait until founding protection expires.");
        }
        // 4. Truce or charter / alliance
        if (in.truceOrCharterReasonKey() != null && !in.truceOrCharterReasonKey().isBlank()) {
            return Decision.deny(
                    in.truceOrCharterReasonKey(),
                    in.truceOrCharterFallback() == null || in.truceOrCharterFallback().isBlank()
                            ? "An active truce or charter forbids attacking this settlement."
                            : in.truceOrCharterFallback(),
                    "warfare.mcakingdoms.conflict.next.diplomacy",
                    "End or wait out the truce or charter first.");
        }
        // 5. Capital protection (applies to territorial capture/vassalage, never blocking crossing/raid/liberation)
        boolean territorialGoal = intent == WarIntent.OCCUPY || intent == WarIntent.CONQUER || intent == WarIntent.VASSALIZE;
        if (in.isCapital() && territorialGoal && (in.protectCapitals() || !in.allowCapitalTransfer())) {
            return Decision.deny(
                    "warfare.mcakingdoms.conflict.capital_protected",
                    "Capitals are protected from offensive capture on this server.",
                    "warfare.mcakingdoms.conflict.next.target_other",
                    "Choose a non-capital settlement or negotiate terms.");
        }
        // 6. Defender online
        if (in.defenderPlayerLed() && !in.defenderOnline() && (in.requireDefenderOnline() || !in.allowOfflineLoss())) {
            return Decision.deny(
                    "warfare.mcakingdoms.conflict.defender_offline",
                    "This player-led settlement is protected while its defenders are offline.",
                    "warfare.mcakingdoms.conflict.next.wait_online",
                    "Wait until an affiliated defending player is online.");
        }
        // 7. Target policy
        if (in.targetPolicyBlocked()) {
            return Decision.deny(
                    "warfare.mcakingdoms.conflict.target_protected",
                    "Server target protection rules forbid attacking this settlement.",
                    "warfare.mcakingdoms.conflict.next.rules",
                    "Check Server Rules for target policy settings.");
        }
        // 8. War's own goal
        if (in.goalBlockedReasonKey() != null && !in.goalBlockedReasonKey().isBlank()) {
            return Decision.deny(
                    in.goalBlockedReasonKey(),
                    in.goalBlockedFallback() == null || in.goalBlockedFallback().isBlank()
                            ? "The chosen war goal is not permitted against this target."
                            : in.goalBlockedFallback(),
                    "warfare.mcakingdoms.conflict.next.change_goal",
                    "Choose a permitted goal for this target.");
        }
        return Decision.allow();
    }

    /** Server-thread convenience check combining live config, political capital status, and native warfare protections. */
    public static Decision offensive(
            MinecraftServer server,
            PowerRef attacker,
            UUID settlementId,
            WarIntent intent,
            String truceOrCharterReasonKey,
            String truceOrCharterFallback,
            boolean realmCapital,
            boolean defenderPlayerLed,
            boolean defenderOnline) {
        boolean master = WarfareConfig.enabled();
        boolean military = WarfareConfig.get(WarfareConfig.MILITARY, Boolean.TRUE);
        boolean peaceful = false;
        boolean offlineAllowed = false;
        boolean foundingProtected = false;
        long foundingRemaining = 0L;
        String effectiveTruceKey = truceOrCharterReasonKey;
        String effectiveTruceFallback = truceOrCharterFallback;
        boolean isCapital = realmCapital;

        if (server != null) {
            try {
                var policy = WarfareCommandService.get(server).effectivePolicy();
                peaceful = policy.preset() == WarfareConfig.Presets.WarfarePreset.PEACEFUL;
                offlineAllowed = policy.offlineTerritorialLossAllowed();
            } catch (RuntimeException ignored) {
                peaceful = WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD)
                        == WarfareConfig.Presets.WarfarePreset.PEACEFUL;
            }
            if (settlementId != null) {
                try {
                    if (KingdomsPoliticsApi.get(server).isCapital(settlementId)) {
                        isCapital = true;
                    }
                } catch (RuntimeException ignored) { }
                try {
                    WarfareState state = WarfareStateData.get(server).current();
                    long simTick = state.clock.simTick();
                    PolityModel.SettlementMilitaryProfile prof = state.settlements.get(settlementId);
                    if (prof != null) {
                        if (prof.protection().offensiveProtectedAt(simTick)) {
                            foundingProtected = true;
                            foundingRemaining = Math.max(0L, prof.protection().immuneUntilTick() - simTick);
                        }
                        PolityModel.Polity defPol = state.polities.get(prof.sovereignPolityId());
                        if (defPol != null && defPol.protection().offensiveProtectedAt(simTick)) {
                            foundingProtected = true;
                            foundingRemaining = Math.max(foundingRemaining, defPol.protection().immuneUntilTick() - simTick);
                        }
                        if ((effectiveTruceKey == null || effectiveTruceKey.isBlank()) && attacker != null && attacker.id() != null) {
                            for (DiplomacyModel.War w : state.wars.values()) {
                                if (w.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE && w.recoveryUntilTick() > simTick) {
                                    boolean involvesPair = (w.isAttackerSide(attacker.id()) && w.isDefenderSide(prof.sovereignPolityId()))
                                            || (w.isAttackerSide(prof.sovereignPolityId()) && w.isDefenderSide(attacker.id()));
                                    if (involvesPair) {
                                        effectiveTruceKey = "warfare.mcakingdoms.conflict.truce_active";
                                        effectiveTruceFallback = "An active peace truce is still in force between these powers.";
                                        break;
                                    }
                                }
                            }
                        }
                    }
                } catch (RuntimeException ignored) { }
            }
        } else {
            peaceful = WarfareConfig.get(WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD)
                    == WarfareConfig.Presets.WarfarePreset.PEACEFUL;
        }

        boolean protectCapitals = WarfareConfig.get(WarfareConfig.PROTECT_CAPITALS, Boolean.TRUE);
        boolean allowCapTransfer = WarfareConfig.get(WarfareConfig.Policy.ALLOW_CAPITAL_TRANSFER, Boolean.FALSE);
        boolean requireOnline = WarfareConfig.get(WarfareConfig.REQUIRE_DEFENDER_ONLINE, Boolean.TRUE);

        return evaluate(new ProtectionInput(
                master, military, peaceful,
                foundingProtected, foundingRemaining,
                effectiveTruceKey, effectiveTruceFallback,
                isCapital, protectCapitals, allowCapTransfer,
                defenderPlayerLed, defenderOnline, requireOnline, offlineAllowed,
                false, "", "", intent));
    }
}
