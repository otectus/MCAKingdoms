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
    private static long cachedRevision = -1L;
    private static long cachedNextDueTick = Long.MIN_VALUE;

    private WarfareScheduler() {
    }

    public static void clearServerState() {
        lastCheckedTick = -1L;
        councilCursor = 0;
        cachedRevision = -1L;
        cachedNextDueTick = Long.MIN_VALUE;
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

            // Cross-store provider force saga reconciliation every 1,200 ticks (Section 10.2).
            if (server.getTickCount() % 1200 == 419) {
                dev.otectus.mcakingdoms.core.conflict.RealmForceAdapter.Holder.get().reconcile(server, 8);
            }

            // Canonical strategic resolution & convoy delivery pass every 20 ticks (constant-time idle skip, NW-15).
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
                && current.operations.isEmpty() && current.sieges.isEmpty()
                && current.waterManifests.isEmpty() && current.polities.isEmpty()) {
            return;
        }
        long now = current.clock.simTick();
        long cadence = Math.max(100L, WarfareConfig.get(WarfareConfig.Limits.AI_CADENCE_TICKS, 200));
        WarDirector.PolicyContext ctx = WarDirector.PolicyContext.fromServer(server);
        // Constant-time idle skip: if revision unchanged and nothing is due yet, skip snapshotting entirely (NW-15 / B-05).
        if (cachedRevision == current.revision && now < cachedNextDueTick) {
            return;
        }
        long nextDue = current.computeNextDueTick(cadence, ctx.autonomousNpcWars() && ctx.peace().preset() != PeaceTerms.Preset.PEACEFUL);
        if (now < nextDue) {
            cachedRevision = current.revision;
            cachedNextDueTick = nextDue;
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
        java.util.Map<UUID, UUID> prevSovereigns = new java.util.HashMap<>();
        next.settlements.forEach((id, p) -> prevSovereigns.put(id, p.sovereignPolityId()));
        java.util.Set<UUID> prevConcludedEngagements = new java.util.HashSet<>();
        next.engagements.forEach((id, e) -> { if (e.concluded()) prevConcludedEngagements.add(id); });
        int[] cursorRef = new int[]{councilCursor};
        StepResult step = stepDomainState(next, cadence, ctx, cursorRef);
        councilCursor = cursorRef[0];
        durableChanged |= step.durableChanged();
        traceChanged |= step.traceChanged();

        // Step 6: Persist durable outcomes atomically; coalesce routine trace updates cleanly.
        if (durableChanged) {
            next.revision = Math.addExact(next.revision, 1L);
            if (data.commit(server, next)) {
                playCeasefireBells(server, next, prevPhases);
                dispatchDefenseStanding(server, next, prevConcludedEngagements);
                syncCededSettlements(server, next, prevSovereigns);
            }
        } else if (traceChanged) {
            data.commitCoalesced(server, next);
        }
        WarDirector.executePendingRealmNpcRaises(server, ctx);
        syncSiegeFieldworks(server, data.current());
        WarfareState latest = data.current();
        cachedRevision = latest.revision;
        cachedNextDueTick = latest.computeNextDueTick(cadence, ctx.autonomousNpcWars() && ctx.peace().preset() != PeaceTerms.Preset.PEACEFUL);
    }

    private static void dispatchDefenseStanding(
            MinecraftServer server, WarfareState state, java.util.Set<UUID> prevConcluded) {
        for (var entry : state.engagements.entrySet()) {
            EngagementModel.Engagement eng = entry.getValue();
            if (!eng.concluded() || prevConcluded.contains(eng.id())) continue;
            UUID defenderPolId = eng.defenders().polityId();
            if (defenderPolId == null || !defenderPolId.equals(eng.winnerPolityId())) continue;
            PolityModel.Polity defPol = state.polities.get(defenderPolId);
            if (defPol == null || defPol.kingdomId() == null || defPol.kingdomId().isBlank()) continue;
            java.util.Set<UUID> rewarded = new java.util.LinkedHashSet<>();
            for (UUID compId : eng.defenders().companyIds()) {
                ForceModel.Company comp = state.companies.get(compId);
                if (comp != null && comp.commanderId() != null) rewarded.add(comp.commanderId());
            }
            for (UUID playerId : rewarded) {
                UUID receipt = UUID.nameUUIDFromBytes(("town_defended|" + eng.id() + "|" + playerId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                        server, "mcakingdoms:town_defended", playerId, defPol.kingdomId(), receipt);
            }
        }
    }

    private static void syncCededSettlements(
            MinecraftServer server, WarfareState state, java.util.Map<UUID, UUID> prevSovereigns) {
        for (var entry : state.settlements.entrySet()) {
            UUID sid = entry.getKey();
            UUID nowSov = entry.getValue().sovereignPolityId();
            UUID oldSov = prevSovereigns.get(sid);
            if (oldSov != null && !oldSov.equals(nowSov)) {
                dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().onWarfareSettlementCeded(server, sid, nowSov);
            }
        }
    }

    private static void syncSiegeFieldworks(MinecraftServer server, WarfareState state) {
        if (state.sieges.isEmpty() && state.worldEdits.isEmpty()) return;
        for (SiegeModel.SiegeRecord siege : new ArrayList<>(state.sieges.values())) {
            PolityModel.SettlementMilitaryProfile prof = state.settlements.get(siege.settlementId());
            if (prof == null) continue;
            var rl = net.minecraft.resources.ResourceLocation.tryParse(prof.dimensionId());
            if (rl == null) continue;
            var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, rl);
            var level = server.getLevel(key);
            if (level == null) continue;
            boolean hasActiveEdit = false;
            for (AftermathModel.WorldEditRecord rec : state.worldEdits.values()) {
                if (siege.siegeId().equals(rec.siegeId()) && !rec.restored()) {
                    hasActiveEdit = true;
                    break;
                }
            }
            if (!siege.concluded() && siege.stage().ordinal() >= SiegeModel.SiegeStage.CAMP.ordinal()) {
                if (!hasActiveEdit) {
                    var campPos = new net.minecraft.core.BlockPos(siege.campX(), siege.campY(), siege.campZ());
                    if (dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, campPos)) {
                        var spot = dev.otectus.mcakingdoms.core.SafeGround.find(level, campPos, 4).orElse(campPos);
                        WorldEditJournal.placeTemporaryBlock(
                                level, siege.siegeId(), spot,
                                dev.otectus.mcakingdoms.warfare.block.WarfareBlocks.FIELD_CAMP.get(), null);
                    }
                }
            } else if (siege.concluded() && hasActiveEdit) {
                WorldEditJournal.cleanupSiegeEdits(level, siege.siegeId());
            }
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
        PeaceTerms.PolicyParams defaults = PeaceTerms.PolicyParams.defaults();
        PeaceTerms.PolicyParams policy = new PeaceTerms.PolicyParams(
                PeaceTerms.Preset.parse(next.effectivePreset),
                defaults.ceasefireTicks(), defaults.truceTicks(), defaults.occupationDays(),
                defaults.annexation(), defaults.protectCapitals(), defaults.allowCapitalTransfer(),
                defaults.allowOfflineLoss(),
                lethalProfessionals ? PeaceTerms.CasualtyRule.LETHAL : PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST);
        return stepDomainState(next, aiCadenceTicks, policy, cursorHolder);
    }

    public static StepResult stepDomainState(
            WarfareState next, long aiCadenceTicks, PeaceTerms.PolicyParams policy, int[] cursorHolder) {
        PeaceTerms.PolicyParams p = policy == null ? PeaceTerms.PolicyParams.defaults() : policy;
        WarDirector.PolicyContext base = WarDirector.PolicyContext.defaults();
        WarDirector.PolicyContext ctx = new WarDirector.PolicyContext(
                base.enabled(), base.militaryActions(), p.preset() != PeaceTerms.Preset.PEACEFUL, p,
                base.companiesPerTown(), base.maxCompanySize(), base.raiseCostPerSoldier(),
                base.nutritionPerSoldierDay(), base.raiseCooldownDays(), base.demandWindowTicks(),
                base.noticeTicks(), base.warDurationDays(), base.warCooldownDays(),
                base.maxConcurrentNpcWars(), base.maxBattleEntitiesPerSide(),
                base.professionalPoolPerTown(), base.civilianFloorReserve(),
                base.pvpAllowed(), base.propertyDamageAllowed(), base.civilianCaptureAllowed(),
                base.requireDefenderOnline(), base.defenderOnlineCheck(), base.witnessedLinkActiveCheck(),
                base.realmsManagedSettlement());
        return stepDomainState(next, aiCadenceTicks, ctx, cursorHolder);
    }

    public static StepResult stepDomainState(
            WarfareState next, long aiCadenceTicks, WarDirector.PolicyContext ctx, int[] cursorHolder) {
        WarDirector.PolicyContext context = ctx == null ? WarDirector.PolicyContext.defaults() : ctx;
        PeaceTerms.PolicyParams effective = context.peace();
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

        // Step 2b: Staggered fair-cursor strategic planner passes bounded to §13 cap (<= 8 per tick) + WarDirector NPC execution (NW-07).
        if (!next.polities.isEmpty() && (nowTick % 100L == 0L)) {
            int maxDecisions = 8;
            long cadence = Math.max(100L, aiCadenceTicks);
            boolean peacefulPreset = "PEACEFUL".equalsIgnoreCase(next.effectivePreset)
                    || effective.preset() == PeaceTerms.Preset.PEACEFUL
                    || !context.autonomousNpcWars();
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
                PolityModel.SettlementMilitaryProfile seatProf = next.settlements.get(pol.seatSettlementId());
                if (seatProf == null || !pid.equals(seatProf.sovereignPolityId())) continue;
                var prevTrace = next.plannerTraces.get(pid);
                if (prevTrace != null && nowTick - prevTrace.simTick() < cadence) {
                    continue;
                }
                UtilityPlanner.PlannerTrace trace = UtilityPlanner.evaluateCouncilCycle(
                        next, pid, peacefulPreset, prevTrace == null ? 0 : prevTrace.consecutiveOffensiveLead());
                plannerDecisions++;
                traceChanged = true;
                if (WarDirector.executeNpcCouncilDecision(next, pid, trace, context)) {
                    durableChanged = true;
                }
            }
            if (cursorHolder != null && cursorHolder.length > 0) {
                cursorHolder[0] = cursor;
            }
        }

        // Step 2c: Advance daily economy, operations, sieges, occupations & contract expiries via WarDirector.
        if (WarDirector.step(next, context)) {
            durableChanged = true;
        }

        // Step 3: Advance diplomacy expiries, exhaustions, ceasefires, pending settlements, and due convoy deliveries once.
        if (DiplomacyEngine.tickDiplomacy(next, effective)) {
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
        List<EngagementModel.Engagement> stepped = RemoteEngagementResolver.stepDueEngagements(
                next, effective.casualtyRule(), effective.ceasefireTicks());
        if (!stepped.isEmpty()) {
            durableChanged = true;
        }
        return new StepResult(durableChanged, traceChanged, plannerDecisions);
    }
}
