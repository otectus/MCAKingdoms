package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.settlement.LoadedChunks;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.domain.SiegeModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareIds;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/**
 * Surveys settlement geometry without loading chunks, selects one of the 3 siege layouts
 * (or unmodified fallback without bells/gates), revalidates mid-siege layout changes,
 * and drives the 6-stage siege progression and clean relief/timeout cleanup (§8, A12).
 */
public final class SiegeLayoutService {
    private SiegeLayoutService() {
    }

    /** Classifies loaded settlement geometry without requiring bells or artificial markers (A12). */
    public static SiegeModel.SiegeLayout surveyLayout(ServerLevel level, BlockPos anchor, int radius) {
        if (level == null || !LoadedChunks.ready(level, anchor)) {
            return SiegeModel.SiegeLayout.FALLBACK_UNMODIFIED;
        }
        int wallSamples = 0;
        int waterSamples = 0;
        int checked = 0;
        int step = Math.max(4, radius / 4);
        for (int dx = -radius; dx <= radius; dx += step) {
            for (int dz = -radius; dz <= radius; dz += step) {
                BlockPos sample = anchor.offset(dx, 0, dz);
                if (!LoadedChunks.ready(level, sample)) continue;
                checked++;
                BlockState at = level.getBlockState(sample);
                BlockState below = level.getBlockState(sample.below());
                if (at.is(BlockTags.WALLS) || at.is(BlockTags.FENCES) || at.is(Blocks.IRON_BARS)
                        || level.getBlockState(sample.above()).blocksMotion()) {
                    wallSamples++;
                }
                if (!at.getFluidState().isEmpty() || !below.getFluidState().isEmpty()) {
                    waterSamples++;
                }
            }
        }
        if (checked == 0) return SiegeModel.SiegeLayout.FALLBACK_UNMODIFIED;
        if (waterSamples >= 2) return SiegeModel.SiegeLayout.IRREGULAR_COASTAL;
        if (wallSamples >= 3) return SiegeModel.SiegeLayout.WALLED_TOWN;
        return SiegeModel.SiegeLayout.OPEN_VILLAGE;
    }

    public static SiegeModel.SiegeRecord initiateSiege(
            WarfareState state,
            UUID siegeId,
            UUID warId,
            UUID settlementId,
            UUID attackerPolityId,
            SiegeModel.SiegeLayout layout,
            long durationTicks) {
        PolityModel.SettlementMilitaryProfile profile = state.settlements.get(settlementId);
        if (profile == null) {
            throw new IllegalArgumentException("warfare.mcakingdoms.settlement.unknown");
        }
        boolean defenderVerified = profile.census().verified();
        // SPEC-17.6 #8: count actual fit soldiers in defending companies at this town, never civilian reserveCapacity.
        int defenders = 0;
        UUID settlementNode = RouteSeeder.settlementNodeId(settlementId);
        for (var company : state.companies.values()) {
            if (!profile.sovereignPolityId().equals(company.polityId())) continue;
            boolean present = (settlementId.equals(company.homeSettlementId()) && company.assignedOperationId() == null)
                    || settlementNode.equals(company.currentNodeId());
            if (!present) continue;
            for (UUID sid : company.soldierIds()) {
                var sr = state.soldiers.get(sid);
                if (sr != null && sr.fitForDuty()) defenders++;
            }
        }
        int campX = profile.anchorX() + Math.max(16, profile.radius() / 2);
        int campZ = profile.anchorZ();
        SiegeModel.SiegeRecord siege = SiegeModel.SiegeRecord.surveyAndAnnounce(
                siegeId, warId, settlementId, attackerPolityId, profile.sovereignPolityId(),
                layout, defenders, defenderVerified,
                campX, profile.anchorY(), campZ,
                profile.anchorX(), profile.anchorY(), profile.anchorZ(),
                state.clock.simTick(), durationTicks);
        state.sieges.put(siegeId, siege);
        return siege;
    }

    public static SiegeModel.SiegeRecord stepSiege(
            WarfareState state,
            UUID siegeId,
            boolean accessClear,
            boolean outerObjectiveCleared,
            boolean attackersHoldingSeat,
            boolean defendersContesting,
            boolean reliefWon,
            int tickStep) {
        SiegeModel.SiegeRecord s = state.sieges.get(siegeId);
        if (s == null || s.concluded()) return s;
        long now = state.clock.simTick();

        if (reliefWon) {
            SiegeModel.SiegeRecord lifted = s.concludeLift("warfare.mcakingdoms.siege.lifted_by_relief");
            state.sieges.put(siegeId, lifted);
            return lifted;
        }
        if (now >= s.timeoutTick()) {
            SiegeModel.SiegeRecord timedOut = s.concludeLift("warfare.mcakingdoms.siege.lifted_by_timeout");
            state.sieges.put(siegeId, timedOut);
            return timedOut;
        }

        s = switch (s.stage()) {
            case SURVEY_ANNOUNCE -> s.advanceStage(SiegeModel.SiegeStage.CAMP);
            case CAMP -> s.advanceStage(SiegeModel.SiegeStage.CONTEST_ACCESS);
            case CONTEST_ACCESS -> accessClear ? s.advanceStage(SiegeModel.SiegeStage.OUTER_OBJECTIVE) : s;
            case OUTER_OBJECTIVE -> (outerObjectiveCleared && s.defenderDataVerified() && !s.accessBlocked())
                    ? s.advanceStage(SiegeModel.SiegeStage.CONTEST_SEAT)
                    : s;
            case CONTEST_SEAT -> {
                SiegeModel.SiegeRecord ticked = s.tickContestSeat(tickStep, attackersHoldingSeat, defendersContesting);
                yield ticked.seatClockTicks() >= ticked.requiredSeatTicks() ? ticked.concludeByCapture() : ticked;
            }
            case CONCLUDE_LIFT -> s;
        };
        state.sieges.put(siegeId, s);
        return s;
    }

    /** Reopens a blocked siege route and reflects actual supply gain on garrison/attacker checks. */
    public static SiegeModel.SiegeRecord reopenSupplyAndAccess(WarfareState state, UUID siegeId, SiegeModel.SiegeLayout nextLayout) {
        SiegeModel.SiegeRecord s = state.sieges.get(siegeId);
        if (s == null) throw new IllegalArgumentException("Unknown siege: " + siegeId);
        SiegeModel.SiegeRecord updated = s.withLayoutRevalidated(nextLayout, false, true);
        state.sieges.put(siegeId, updated);
        return updated;
    }
}
