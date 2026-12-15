package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.perf.KingdomsTiming;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Coordinates the native warfare simulation loop under {@link KingdomsTiming.Section#WARFARE}
 * following the canonical 7-step same-tick ordering (§8).
 */
public final class WarfareScheduler {
    private static long lastCheckedTick = -1L;
    private static int councilCursor = 0;

    private WarfareScheduler() {
    }

    public static void clearServerState() {
        lastCheckedTick = -1L;
        councilCursor = 0;
    }

    public static void tick(MinecraftServer server) {
        if (!server.isSameThread() || !WarfareConfig.enabled()) {
            return;
        }
        if (!WarfareConfig.get(WarfareConfig.NativeWarfare.ENABLED, Boolean.TRUE)) {
            return;
        }
        long timed = KingdomsTiming.begin();
        try {
            WarfareStateData data = WarfareStateData.get(server);
            long simTick = data.advanceClock(1L);
            if (!data.writable()) {
                return;
            }

            // Bounded enrollment batches every 40 ticks.
            if (server.getTickCount() % 40 == 0) {
                PolityEnrollmentService.get(server).processBatch();
            }

            // Canonical strategic resolution & convoy delivery pass every 100 ticks (or when clock advances past step boundaries).
            if (simTick != lastCheckedTick && server.getTickCount() % 20 == 0) {
                lastCheckedTick = simTick;
                runCanonicalStep(server, data);
                EncounterHandoffManager.tickProximityHandoffs(server);
            }
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.WARFARE, timed);
        }
    }

    /** Executes canonical steps 1-7 against one state snapshot and commits only if mutated. */
    private static void runCanonicalStep(MinecraftServer server, WarfareStateData data) {
        WarfareState current = data.current();
        if (current.wars.isEmpty() && current.convoys.isEmpty() && current.engagements.isEmpty()
                && current.demands.isEmpty() && current.journal.isEmpty()
                && current.waterManifests.isEmpty() && current.polities.isEmpty()) {
            return;
        }
        WarfareState next = data.snapshot();
        boolean durableChanged = false;
        boolean traceChanged = false;

        // Step 1: Reconcile interrupted handoff journals on server thread if any remain unresolved.
        if (EncounterHandoffManager.reconcileStateAfterCrash(next) > 0) {
            durableChanged = true;
        }

        // Step 2-5: Execute canonical bounded domain simulation pass.
        java.util.Map<UUID, DiplomacyModel.WarPhase> prevPhases = new java.util.HashMap<>();
        next.wars.forEach((id, w) -> prevPhases.put(id, w.phase()));
        long cadence = Math.max(100L, WarfareConfig.get(WarfareConfig.Limits.AI_CADENCE_TICKS, 200));
        boolean lethalProfessionals = WarfareConfig.get(WarfareConfig.Policy.CASUALTY_MODE,
                WarfareConfig.Policy.CasualtyMode.REVERSIBLE_WOUNDS_FIRST) == WarfareConfig.Policy.CasualtyMode.LETHAL;
        int[] cursorRef = new int[]{councilCursor};
        StepResult step = stepDomainState(next, cadence, lethalProfessionals, cursorRef);
        councilCursor = cursorRef[0];
        durableChanged |= step.durableChanged();
        traceChanged |= step.traceChanged();

        // Step 6: Persist durable outcomes atomically; coalesce routine trace updates cleanly.
        if (durableChanged) {
            next.revision = Math.addExact(next.revision, 1L);
            if (data.commit(server, next)) {
                playCeasefireBells(server, next, prevPhases);
            }
        } else if (traceChanged) {
            data.commitCoalesced(server, next);
        }
    }

    private static void playCeasefireBells(
            MinecraftServer server, WarfareState state, java.util.Map<UUID, DiplomacyModel.WarPhase> prevPhases) {
        for (var entry : state.wars.entrySet()) {
            DiplomacyModel.War war = entry.getValue();
            if ((war.phase() == DiplomacyModel.WarPhase.CEASEFIRE || war.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE)
                    && prevPhases.get(entry.getKey()) != war.phase()
                    && war.contestedSettlementId() != null) {
                var profile = state.settlements.get(war.contestedSettlementId());
                if (profile == null) continue;
                var rl = net.minecraft.resources.ResourceLocation.tryParse(profile.dimensionId());
                if (rl == null) continue;
                var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, rl);
                var level = server.getLevel(key);
                var pos = new net.minecraft.core.BlockPos(profile.anchorX(), profile.anchorY(), profile.anchorZ());
                if (level != null && dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, pos)) {
                    level.playSound(null, pos, dev.otectus.mcakingdoms.warfare.sound.WarfareSounds.CEASEFIRE_BELL.get(),
                            net.minecraft.sounds.SoundSource.NEUTRAL, 1.0F, 1.0F);
                }
            }
        }
    }

    public record StepResult(boolean durableChanged, boolean traceChanged, int plannerDecisions) { }

    /**
     * Pure-domain canonical simulation pass (water manifests, fair-cursor planner <=8/tick, diplomacy ticks,
     * convoy deliveries, and strategic engagement steps). Shared directly by server scheduling and §13 profiling.
     */
    public static StepResult stepDomainState(
            WarfareState next, long aiCadenceTicks, boolean lethalProfessionals, int[] cursorHolder) {
        boolean durableChanged = false;
        boolean traceChanged = false;
        int plannerDecisions = 0;

        // Step 2: Advance water manifests safely (or divert on closed ports).
        long nowTick = next.clock.simTick();
        for (UUID mid : new ArrayList<>(next.waterManifests.keySet())) {
            CampaignMapModel.WaterManifest m = next.waterManifests.get(mid);
            if (m != null && (m.state() == CampaignMapModel.ManifestState.AT_SEA || m.state() == CampaignMapModel.ManifestState.EMBARKING)
                    && nowTick >= m.arrivalTick()) {
                RouteEngine.concludeOrDivertWaterManifest(next, mid);
                durableChanged = true;
            }
        }

        // Step 2b: Staggered fair-cursor strategic planner passes bounded to §13 cap (<= 8 per tick).
        if (!next.polities.isEmpty() && (nowTick % 100L == 0L)) {
            int maxDecisions = 8;
            long cadence = Math.max(100L, aiCadenceTicks);
            boolean peacefulPreset = "PEACEFUL".equalsIgnoreCase(next.effectivePreset);
            List<UUID> polityIds = new ArrayList<>(next.polities.keySet());
            int inspected = 0;
            int cursor = cursorHolder == null || cursorHolder.length == 0 ? 0 : cursorHolder[0];
            while (inspected < polityIds.size() && plannerDecisions < maxDecisions) {
                int idx = Math.floorMod(cursor, polityIds.size());
                cursor = (idx + 1) % polityIds.size();
                UUID pid = polityIds.get(idx);
                inspected++;
                PolityModel.Polity pol = next.polities.get(pid);
                if (pol == null || !pol.npcRuled()) continue;
                var prevTrace = next.plannerTraces.get(pid);
                if (prevTrace != null && nowTick - prevTrace.simTick() < cadence) {
                    continue;
                }
                UtilityPlanner.evaluateCouncilCycle(next, pid, peacefulPreset, prevTrace == null ? 0 : prevTrace.consecutiveOffensiveLead());
                plannerDecisions++;
                traceChanged = true;
            }
            if (cursorHolder != null && cursorHolder.length > 0) {
                cursorHolder[0] = cursor;
            }
        }

        // Step 3: Advance diplomacy expiries, exhaustions, and due convoy deliveries once.
        int beforeWars = next.wars.hashCode();
        int beforeDemands = next.demands.hashCode();
        DiplomacyEngine.tickDiplomacy(next);
        if (next.wars.hashCode() != beforeWars || next.demands.hashCode() != beforeDemands) {
            durableChanged = true;
        }

        long now = next.clock.simTick();
        for (UUID cid : new ArrayList<>(next.convoys.keySet())) {
            LogisticsModel.Convoy convoy = next.convoys.get(cid);
            if (convoy != null && convoy.state() == LogisticsModel.ConvoyState.IN_TRANSIT && now >= convoy.etaTick()) {
                if (SupplyEngine.deliverConvoy(next, cid, "sched_arrival:" + cid + ":" + convoy.etaTick())) {
                    durableChanged = true;
                }
            }
        }

        // Step 4 & 5: Remote resolution of due strategic engagements.
        List<EngagementModel.Engagement> stepped = RemoteEngagementResolver.stepDueEngagements(next, lethalProfessionals);
        if (!stepped.isEmpty()) {
            durableChanged = true;
        }
        return new StepResult(durableChanged, traceChanged, plannerDecisions);
    }
}
