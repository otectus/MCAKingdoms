package dev.otectus.mcakingdoms.factions;

import dev.otectus.mcakingdoms.api.factions.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Standing consequences of political and military acts (SPEC-14 / FA-01, FA-02).
 *
 * <p>Deltas are bounded against the recorded faction standing range of ±1000 ({@link FactionStandingRecord})
 * so that a player's standing with a kingdom reflects their deeds without swamping quest and deed reputation.
 * Each application is keyed by its originating event receipt ID, so replaying an event applies at most once
 * and daily limits bound repeatable gains or losses per player, kingdom, and event.
 */
public final class Consequences {
    /** Commander standing with the defending settlement's kingdom when a campaign is declared. */
    public static final int DECLARED_WAR = -40;
    /** Signer standing with the counterpart kingdom when an accord reaches full signature. */
    public static final int SIGNED_ACCORD = 25;
    /** Standing with the protector's kingdom when a voluntary protectorate obligation is fulfilled. */
    public static final int OBLIGATION_FULFILLED = 15;
    /** Standing with the protector's kingdom when a voluntary protectorate obligation is refused. */
    public static final int OBLIGATION_REFUSED = -15;

    private static final ResourceLocation SOURCE = ResourceLocation.tryParse("mcakingdoms:consequence");
    private static final long TICKS_PER_DAY = 24_000L;

    /** Tracks daily accumulated magnitude per (player|kingdom|event|day) and applied receipt IDs for pure enforcement. */
    private static final Map<String, Integer> DAILY_USED = new ConcurrentHashMap<>();
    private static final Set<UUID> APPLIED_RECEIPTS = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static volatile long lastPrunedDay = -1L;

    /** Applies a raw standing change; a failure is logged and never blocks the act that caused it. */
    public static void standing(MinecraftServer server, UUID player, String kingdom, int delta, UUID correlation, String description) {
        if (server == null || player == null || kingdom == null || kingdom.isBlank() || delta == 0 || correlation == null) return;
        try {
            var id = ResourceLocation.tryParse(kingdom);
            if (id == null) return;
            KingdomsFactionsApi.get(server).apply(new FactionStandingRequest(player, id, delta, SOURCE, FactionChangeCause.DIPLOMACY,
                    correlation, 0L, Optional.empty(), Optional.of(description == null ? "" : description), false));
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().warn("Standing consequence skipped for {}: {}", kingdom, failure.toString());
        }
    }

    /**
     * Dispatches a data-driven standing rule from {@link StandingRules} using {@code receiptId} as its idempotent receipt,
     * applying the rule's {@code daily_limit} (0 = unlimited). Returns the exact delta applied (0 if capped/replayed/unknown).
     */
    public static int dispatch(MinecraftServer server, String eventId, UUID player, String kingdom, UUID receiptId) {
        if (player == null || kingdom == null || kingdom.isBlank() || receiptId == null) return 0;
        long simDay = server == null ? 0L : server.overworld().getGameTime() / TICKS_PER_DAY;
        int effective = computeEffectiveDelta(eventId, player, kingdom, receiptId, simDay);
        if (effective == 0) return 0;
        String desc = StandingRules.rule(eventId).map(StandingRules.Rule::description).orElse(eventId);
        if (server != null) {
            standing(server, player, kingdom, effective, receiptId, desc);
        }
        return effective;
    }

    /**
     * Pure daily-limit + receipt-idempotency evaluator shared by live servers and unit tests (SPEC-14).
     * Replaying the same {@code receiptId} always returns 0; exceeding {@code daily_limit} clips cleanly to remaining room.
     */
    public static int computeEffectiveDelta(String eventId, UUID player, String kingdom, UUID receiptId, long simDay) {
        if (player == null || kingdom == null || kingdom.isBlank() || receiptId == null) return 0;
        var ruleOpt = StandingRules.rule(eventId);
        if (ruleOpt.isEmpty()) return 0;
        StandingRules.Rule rule = ruleOpt.get();
        if (rule.delta() == 0) return 0;
        if (!APPLIED_RECEIPTS.add(receiptId)) return 0;
        if (APPLIED_RECEIPTS.size() > 8192) APPLIED_RECEIPTS.clear();
        if (simDay != lastPrunedDay) {
            DAILY_USED.clear();
            lastPrunedDay = simDay;
        }
        int delta = rule.delta();
        if (rule.dailyLimit() > 0) {
            String key = player + "|" + kingdom + "|" + rule.event() + "|" + simDay;
            int used = DAILY_USED.getOrDefault(key, 0);
            int remaining = Math.max(0, rule.dailyLimit() - used);
            int mag = Math.min(Math.abs(delta), remaining);
            if (mag <= 0) return 0;
            DAILY_USED.put(key, used + mag);
            delta = delta < 0 ? -mag : mag;
        }
        return delta;
    }

    /** Resolves the target kingdom for a standing rule, honoring {@code rule.kingdom} ("settlement" vs "target") and falling back to the settlement's cultural kingdom when blank. */
    public static String resolveTargetKingdom(MinecraftServer server, String eventId, UUID settlementId, String fallbackKingdom) {
        String safeFallback = fallbackKingdom == null ? "" : fallbackKingdom.trim();
        String settlementKingdom = "";
        if (server != null && settlementId != null) {
            try {
                settlementKingdom = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server)
                        .getSettlement(settlementId)
                        .map(s -> s.kingdomId().toString())
                        .orElse("");
            } catch (RuntimeException ignored) { }
        }
        String mode = StandingRules.rule(eventId).map(StandingRules.Rule::kingdom).orElse("settlement");
        if ("settlement".equalsIgnoreCase(mode)) {
            return !settlementKingdom.isBlank() ? settlementKingdom : safeFallback;
        }
        return !safeFallback.isBlank() ? safeFallback : settlementKingdom;
    }

    /** Resolves the recipients of a standing rule, honoring {@code rule.recipient} ("contributors" vs "actor"). */
    public static List<UUID> resolveRecipients(String eventId, UUID actor, Collection<UUID> contributors) {
        String mode = StandingRules.rule(eventId).map(StandingRules.Rule::recipient).orElse("actor");
        if ("contributors".equalsIgnoreCase(mode) && contributors != null && !contributors.isEmpty()) {
            Set<UUID> distinct = new LinkedHashSet<>();
            for (UUID id : contributors) {
                if (id != null) distinct.add(id);
            }
            if (!distinct.isEmpty()) return List.copyOf(distinct);
        }
        return actor == null ? List.of() : List.of(actor);
    }

    /** Computes the petition standing contribution bounded to [-20, +20] (SPEC-14 / FA-01). */
    public static int petitionStandingBonus(int factionStanding) {
        return Math.max(-20, Math.min(20, factionStanding / 25));
    }

    /** Test/server-stop reset helper for daily tracking caches. */
    public static void clearSessionState() {
        DAILY_USED.clear();
        APPLIED_RECEIPTS.clear();
        lastPrunedDay = -1L;
    }

    private Consequences() {
    }
}
