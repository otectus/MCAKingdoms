package dev.otectus.mcakingdoms.immersion;

import dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence;
import dev.otectus.mcakingdoms.compat.mca.McaTemperament;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Daily village-feeling sampler, kinship recusal check, and opt-in governance heart rewards (SPEC-15 / IM-01).
 *
 * <p>Village feeling ({@code clamp(avgHearts / 10, -10, +10) * immersion.feelingsStrength}, capped to ±20)
 * is used ONLY as a small term in petitions, NPC resident elections, court offers, and dialogue — NEVER for
 * permissions, taxes, punishment, or inheritance.
 */
public final class VillageFeelingService {
    private static final int MAX_SAMPLED_ADULTS = 16;
    private static final Map<String, CachedFeeling> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, Integer> DAILY_HEART_REWARDS = new ConcurrentHashMap<>();
    private static volatile long lastHeartDay = -1L;

    private record CachedFeeling(long day, int feeling) { }

    private VillageFeelingService() {
    }

    public static boolean enabled() {
        try {
            return McaKingdomsConfig.SPEC.isLoaded()
                    ? McaKingdomsConfig.IMMERSION_VILLAGER_FEELINGS.get()
                    : true;
        } catch (IllegalStateException unloaded) {
            return true;
        }
    }

    public static double strength() {
        try {
            return McaKingdomsConfig.SPEC.isLoaded()
                    ? McaKingdomsConfig.IMMERSION_FEELINGS_STRENGTH.get()
                    : 1.0D;
        } catch (IllegalStateException unloaded) {
            return 1.0D;
        }
    }

    public static boolean governanceHeartsEnabled() {
        try {
            return McaKingdomsConfig.SPEC.isLoaded()
                    && McaKingdomsConfig.IMMERSION_MCA_HEARTS_FROM_GOVERNANCE.get();
        } catch (IllegalStateException unloaded) {
            return false;
        }
    }

    /** Exact SPEC-15 formula: {@code clamp(averageHearts / 10, -10, +10) * strength}, bounded to [-20, +20]. */
    public static int computeFeeling(double averageHearts, double feelingsStrength) {
        if (feelingsStrength <= 0.0D) return 0;
        double base = Math.max(-10.0D, Math.min(10.0D, averageHearts / 10.0D));
        double scaled = base * Math.max(0.0D, Math.min(2.0D, feelingsStrength));
        return Math.max(-20, Math.min(20, (int) Math.round(scaled)));
    }

    /**
     * Samples up to 16 loaded adult villagers in {@code settlementId} for {@code player} once per game day,
     * reading hearts strictly read-only via {@link McaTemperament#hearts(Entity, UUID)}.
     */
    public static int sampleLoadedSettlement(
            ServerLevel level, UUID settlementId, BlockPos anchor, int radius, ServerPlayer player) {
        if (!enabled() || level == null || settlementId == null || anchor == null || player == null) return 0;
        long day = level.getGameTime() / 24_000L;
        String key = settlementId + "|" + player.getUUID();
        CachedFeeling cached = CACHE.get(key);
        if (cached != null && cached.day() == day) return cached.feeling();

        int r = Math.max(24, Math.min(96, radius));
        AABB box = new AABB(anchor).inflate(r, 24, r);
        List<Entity> candidates = level.getEntities(player, box,
                e -> e instanceof LivingEntity le && le.isAlive() && !le.isBaby());
        int sampled = 0;
        long totalHearts = 0L;
        for (Entity e : candidates) {
            if (sampled >= MAX_SAMPLED_ADULTS) break;
            OptionalInt h = McaTemperament.hearts(e, player.getUUID());
            if (h.isPresent()) {
                totalHearts += h.getAsInt();
                sampled++;
            }
        }
        int feeling = sampled == 0 ? 0 : computeFeeling((double) totalHearts / sampled, strength());
        if (CACHE.size() > 4096) CACHE.clear();
        CACHE.put(key, new CachedFeeling(day, feeling));
        return feeling;
    }

    /** Returns the cached daily village feeling term (0 if disabled, unsampled, or neutral). */
    public static int feelingTerm(MinecraftServer server, UUID settlementId, UUID playerId) {
        if (!enabled() || settlementId == null || playerId == null) return 0;
        String key = settlementId + "|" + playerId;
        CachedFeeling cached = CACHE.get(key);
        if (cached == null) return 0;
        if (server != null) {
            long today = server.overworld().getGameTime() / 24_000L;
            if (today - cached.day() > 2L) return 0;
        }
        return cached.feeling();
    }

    /**
     * SPEC-15 Kinship recusal: an official recuses themselves from judging a spouse, parent, child, or sibling.
     * Read-only query over {@link McaFamilyEvidence}.
     */
    public static boolean shouldRecuseJudge(MinecraftServer server, UUID judgeId, UUID subjectId) {
        if (server == null || judgeId == null || subjectId == null) return false;
        if (judgeId.equals(subjectId)) return true;
        var judgeFam = McaFamilyEvidence.record(server, judgeId).orElse(null);
        var subjFam = McaFamilyEvidence.record(server, subjectId).orElse(null);
        if (judgeFam != null) {
            if (subjectId.equals(judgeFam.partner())) return true;
            if (judgeFam.parents().contains(subjectId) || judgeFam.children().contains(subjectId)) return true;
            if (subjFam != null && !judgeFam.parents().isEmpty() && !subjFam.parents().isEmpty()) {
                for (UUID p : judgeFam.parents()) {
                    if (subjFam.parents().contains(p)) return true; // sibling
                }
            }
        }
        if (subjFam != null) {
            if (judgeId.equals(subjFam.partner())) return true;
            if (subjFam.parents().contains(judgeId) || subjFam.children().contains(judgeId)) return true;
        }
        return false;
    }

    /**
     * Opt-in positive governance heart reward (at most +3 hearts/day per villager when {@code immersion.mcaHeartsFromGovernance=true}).
     * Never removes hearts.
     */
    public static int rewardGovernanceHearts(Entity villager, UUID playerId, int requestedDelta, long simDay) {
        if (!governanceHeartsEnabled() || villager == null || playerId == null || requestedDelta <= 0) return 0;
        if (simDay != lastHeartDay) {
            DAILY_HEART_REWARDS.clear();
            lastHeartDay = simDay;
        }
        String key = villager.getUUID() + "|" + playerId + "|" + simDay;
        int given = DAILY_HEART_REWARDS.getOrDefault(key, 0);
        int room = Math.max(0, 3 - given);
        int give = Math.min(room, requestedDelta);
        if (give <= 0) return 0;
        if (McaTemperament.addPositiveGovernanceHearts(villager, playerId, give)) {
            DAILY_HEART_REWARDS.put(key, given + give);
            return give;
        }
        return 0;
    }

    public static void clearSessionState() {
        CACHE.clear();
        DAILY_HEART_REWARDS.clear();
        lastHeartDay = -1L;
    }
}
