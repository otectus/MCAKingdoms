package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.core.SafeGround;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.entity.SoldierEntity;
import dev.otectus.mcakingdoms.warfare.entity.WarfareEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import dev.otectus.mcakingdoms.warfare.entity.Uniform;
import net.minecraft.world.phys.AABB;

import java.util.*;
import java.util.function.Predicate;

/**
 * Coordinates canonical transitions between strategic remote simulation and materialized
 * live {@link SoldierEntity} encounters using durable journal entries and epoch fencing (§8).
 */
public final class EncounterHandoffManager {
    public static final double ENTER_RADIUS = 128.0;
    public static final double EXIT_RADIUS = 192.0;
    public static final long PACK_DWELL_TICKS = 200L;

    private EncounterHandoffManager() {
    }

    /** Pure-state step 1: freeze strategic resolution into PREPARING_LIVE with bounded live quotas and bumped epoch. */
    public static EngagementModel.Engagement prepareLiveTransition(
            WarfareState state,
            UUID engagementId,
            Set<UUID> observingPlayerIds,
            int maxPerSide) {
        return prepareLiveTransition(state, engagementId, observingPlayerIds, maxPerSide, sr -> true);
    }

    private static EngagementModel.Engagement prepareLiveTransition(WarfareState state, UUID engagementId,
            Set<UUID> observingPlayerIds, int maxPerSide, Predicate<ForceModel.SoldierRecord> available) {
        EngagementModel.Engagement eng = state.engagements.get(engagementId);
        if (eng == null || eng.concluded() || eng.representation() != ForceModel.RepresentationState.STRATEGIC) {
            throw new IllegalArgumentException("warfare.mcakingdoms.handoff.not_strategic");
        }
        long now = state.clock.simTick();
        long nextEpoch = eng.representationEpoch() + 1L;
        int cap = Math.max(1, maxPerSide);

        var nextAtt = partitionLiveSide(state, eng.attackers(), cap, available);
        var nextDef = partitionLiveSide(state, eng.defenders(), cap, available);

        for (UUID sid : nextAtt.activeSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null) state.soldiers.put(sid, sr.withRepresentation(engagementId, ForceModel.RepresentationState.PREPARING_LIVE, nextEpoch));
        }
        for (UUID sid : nextDef.activeSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null) state.soldiers.put(sid, sr.withRepresentation(engagementId, ForceModel.RepresentationState.PREPARING_LIVE, nextEpoch));
        }

        UUID opId = WarfareIds.deterministic("handoff:prepare:" + engagementId + ":" + nextEpoch);
        state.journal.put(opId, new WarfareState.CrossStoreJournalEntry(
                opId, opId, WarfareState.JournalStage.RESERVED,
                "strategic", "live", engagementId, "ep_" + nextEpoch, now, now,
                "prepare_live_quotas"));

        Set<UUID> observers = new LinkedHashSet<>(eng.admittedByPlayerIds());
        if (observingPlayerIds != null) observers.addAll(observingPlayerIds);

        EngagementModel.Engagement preparing = new EngagementModel.Engagement(
                eng.id(), eng.warId(), eng.nodeId(), eng.dimensionId(),
                eng.centerX(), eng.centerY(), eng.centerZ(), eng.goal(),
                ForceModel.RepresentationState.PREPARING_LIVE, nextEpoch,
                eng.seed(), eng.randomCursor(), eng.step(), eng.nextStepTick(),
                eng.objectiveProgress(), eng.objectiveTarget(),
                nextAtt, nextDef, eng.frozenActiveEffects(), observers,
                false, eng.winnerPolityId(), eng.trace(), eng.revision() + 1L);
        state.engagements.put(engagementId, preparing);
        return preparing;
    }

    private static EngagementModel.EngagementSide partitionLiveSide(
            WarfareState state, EngagementModel.EngagementSide side, int cap, Predicate<ForceModel.SoldierRecord> available) {
        List<UUID> fit = new ArrayList<>();
        for (UUID sid : side.rosterSoldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr != null && sr.fitForDuty()) {
                fit.add(sid);
            }
        }
        fit.sort(Comparator.naturalOrder());
        Set<UUID> active = new LinkedHashSet<>();
        Set<UUID> reserve = new LinkedHashSet<>();
        for (int i = 0; i < fit.size(); i++) {
            if (active.size() < cap && available.test(state.soldiers.get(fit.get(i)))) active.add(fit.get(i));
            else reserve.add(fit.get(i));
        }
        return side.withActiveAndReserve(active, reserve, side.reinforcementBudgetRemaining());
    }

    /** Pure-state step 2: transitions PREPARING_LIVE -> LIVE after entity materialization succeeds. */
    public static EngagementModel.Engagement completeLiveMaterialization(WarfareState state, UUID engagementId) {
        EngagementModel.Engagement eng = state.engagements.get(engagementId);
        if (eng == null || eng.representation() != ForceModel.RepresentationState.PREPARING_LIVE) {
            throw new IllegalArgumentException("warfare.mcakingdoms.handoff.not_preparing");
        }
        long epoch = eng.representationEpoch();
        for (UUID sid : eng.attackers().activeSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null) state.soldiers.put(sid, sr.withRepresentation(engagementId, ForceModel.RepresentationState.LIVE, epoch));
        }
        for (UUID sid : eng.defenders().activeSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null) state.soldiers.put(sid, sr.withRepresentation(engagementId, ForceModel.RepresentationState.LIVE, epoch));
        }
        UUID opId = WarfareIds.deterministic("handoff:prepare:" + engagementId + ":" + epoch);
        if (state.journal.containsKey(opId)) {
            var j = state.journal.get(opId);
            state.journal.put(opId, new WarfareState.CrossStoreJournalEntry(
                    j.operationId(), j.requestId(), WarfareState.JournalStage.APPLIED,
                    j.sourceStore(), j.destinationStore(), j.subjectId(), j.checksum(),
                    j.createdTick(), state.clock.simTick(), "live_materialized"));
        }
        EngagementModel.Engagement live = eng.withRepresentation(ForceModel.RepresentationState.LIVE, epoch);
        state.engagements.put(engagementId, live);
        return live;
    }

    /** Pure-state live withdrawal enforcing current epoch and idempotency. */
    public static boolean applyWithdrawalInState(WarfareState state, UUID engagementId, UUID soldierId, long orderEpoch) {
        EngagementModel.Engagement eng = state.engagements.get(engagementId);
        if (eng == null || eng.representationEpoch() != orderEpoch) {
            return false;
        }
        ForceModel.SoldierRecord sr = state.soldiers.get(soldierId);
        if (sr == null || !sr.fitForDuty() || !engagementId.equals(sr.currentEngagementId())
                || sr.representationEpoch() != orderEpoch || sr.representation() != ForceModel.RepresentationState.LIVE) {
            return false;
        }
        state.soldiers.put(soldierId, sr.withStatusAndMetrics(
                        ForceModel.SoldierStatus.WITHDRAWN, sr.readiness(), sr.cohesion(), sr.fatigue(),
                        sr.morale(), sr.healthRatio(), "live_withdrawal")
                .withRepresentation(null, ForceModel.RepresentationState.STRATEGIC, orderEpoch));

        var nextAtt = removeSoldierFromActive(eng.attackers(), soldierId);
        var nextDef = removeSoldierFromActive(eng.defenders(), soldierId);
        state.engagements.put(engagementId, eng.withSides(nextAtt, nextDef));
        concludeLiveIfSideEliminatedInState(state, engagementId, PeaceTerms.DEFAULT_CEASEFIRE_TICKS);
        return true;
    }

    /** Concludes a live engagement immediately in state when either side has zero remaining fit combatants. */
    public static boolean concludeLiveIfSideEliminatedInState(
            WarfareState state, UUID engagementId, long ceasefireTicks) {
        EngagementModel.Engagement eng = state.engagements.get(engagementId);
        if (eng == null || eng.concluded()) return false;
        RemoteEngagementResolver.SideStrength att = RemoteEngagementResolver.computeStrength(state, eng.attackers());
        RemoteEngagementResolver.SideStrength def = RemoteEngagementResolver.computeStrength(state, eng.defenders());
        if (att.fitCount() > 0 && def.fitCount() > 0) return false;
        UUID winner = def.fitCount() == 0 ? eng.attackers().polityId() : eng.defenders().polityId();
        long nextEpoch = eng.representationEpoch() + 1L;
        for (UUID sid : eng.attackers().rosterSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null && engagementId.equals(sr.currentEngagementId())) {
                state.soldiers.put(sid, sr.withRepresentation(null, ForceModel.RepresentationState.STRATEGIC, nextEpoch));
            }
        }
        for (UUID sid : eng.defenders().rosterSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null && engagementId.equals(sr.currentEngagementId())) {
                state.soldiers.put(sid, sr.withRepresentation(null, ForceModel.RepresentationState.STRATEGIC, nextEpoch));
            }
        }
        var clearedAtt = eng.attackers().withActiveAndReserve(Set.of(), Set.of(), eng.attackers().reinforcementBudgetRemaining());
        var clearedDef = eng.defenders().withActiveAndReserve(Set.of(), Set.of(), eng.defenders().reinforcementBudgetRemaining());
        int objProgress = def.fitCount() == 0 ? eng.objectiveTarget() : -eng.objectiveTarget();
        long now = state.clock.simTick();
        long nextStep = eng.step() + 1L;
        var trace = new EngagementModel.TraceEntry(
                nextStep, now, eng.randomCursor(), att.power(), def.power(),
                att.fitCount(), def.fitCount(), 0, 0, 0, 0, 0, "live_concluded");
        EngagementModel.Engagement concluded = eng.withSides(clearedAtt, clearedDef)
                .withRepresentation(ForceModel.RepresentationState.STRATEGIC, nextEpoch)
                .withSteppedOutcome(eng.randomCursor(), nextStep, now, objProgress, true, winner, trace);
        state.engagements.put(engagementId, concluded);
        RemoteEngagementResolver.applyEngagementVictory(state, concluded, winner, ceasefireTicks);
        return true;
    }

    public static EngagementModel.EngagementSide removeSoldierFromEngagementSide(
            EngagementModel.EngagementSide side, UUID soldierId) {
        return removeSoldierFromActive(side, soldierId);
    }

    private static EngagementModel.EngagementSide removeSoldierFromActive(EngagementModel.EngagementSide side, UUID soldierId) {
        if (!side.activeSoldierIds().contains(soldierId) && !side.reserveSoldierIds().contains(soldierId)) {
            return side;
        }
        Set<UUID> active = new LinkedHashSet<>(side.activeSoldierIds());
        Set<UUID> reserve = new LinkedHashSet<>(side.reserveSoldierIds());
        active.remove(soldierId);
        reserve.remove(soldierId);
        return side.withActiveAndReserve(active, reserve, side.reinforcementBudgetRemaining());
    }

    /** Pure-state crash-boundary step: marks LIVE -> RETURNING_TO_STRATEGIC with SOURCE_COMMITTED journal. */
    public static EngagementModel.Engagement beginPackingInState(WarfareState state, UUID engagementId) {
        EngagementModel.Engagement eng = state.engagements.get(engagementId);
        if (eng == null || eng.representation() != ForceModel.RepresentationState.LIVE) {
            throw new IllegalArgumentException("warfare.mcakingdoms.handoff.not_live");
        }
        long now = state.clock.simTick();
        long epoch = eng.representationEpoch();
        UUID packId = WarfareIds.deterministic("handoff:pack:" + engagementId + ":" + epoch);
        state.journal.put(packId, new WarfareState.CrossStoreJournalEntry(
                packId, packId, WarfareState.JournalStage.SOURCE_COMMITTED,
                "live", "strategic", engagementId, "ep_" + epoch, now, now,
                "packing_started"));
        for (UUID sid : eng.attackers().activeSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null) state.soldiers.put(sid, sr.withRepresentation(engagementId, ForceModel.RepresentationState.RETURNING_TO_STRATEGIC, epoch));
        }
        for (UUID sid : eng.defenders().activeSoldierIds()) {
            var sr = state.soldiers.get(sid);
            if (sr != null) state.soldiers.put(sid, sr.withRepresentation(engagementId, ForceModel.RepresentationState.RETURNING_TO_STRATEGIC, epoch));
        }
        EngagementModel.Engagement packing = eng.withRepresentation(ForceModel.RepresentationState.RETURNING_TO_STRATEGIC, epoch);
        state.engagements.put(engagementId, packing);
        return packing;
    }

    /** Reconciles interrupted PREPARING_LIVE or RETURNING_TO_STRATEGIC transitions without rewinding seed/step. */
    public static int reconcileStateAfterCrash(WarfareState state) {
        int reconciled = 0;
        long now = state.clock.simTick();
        for (UUID eid : new ArrayList<>(state.engagements.keySet())) {
            EngagementModel.Engagement eng = state.engagements.get(eid);
            if (eng == null) continue;
            if (eng.representation() == ForceModel.RepresentationState.PREPARING_LIVE
                    || eng.representation() == ForceModel.RepresentationState.RETURNING_TO_STRATEGIC) {
                long nextEpoch = eng.representationEpoch() + 1L;
                for (UUID sid : eng.attackers().rosterSoldierIds()) {
                    var sr = state.soldiers.get(sid);
                    if (sr != null) state.soldiers.put(sid, sr.withRepresentation(eid, ForceModel.RepresentationState.STRATEGIC, nextEpoch));
                }
                for (UUID sid : eng.defenders().rosterSoldierIds()) {
                    var sr = state.soldiers.get(sid);
                    if (sr != null) state.soldiers.put(sid, sr.withRepresentation(eid, ForceModel.RepresentationState.STRATEGIC, nextEpoch));
                }
                var clearedAtt = eng.attackers().withActiveAndReserve(Set.of(), Set.of(), eng.attackers().reinforcementBudgetRemaining());
                var clearedDef = eng.defenders().withActiveAndReserve(Set.of(), Set.of(), eng.defenders().reinforcementBudgetRemaining());
                state.engagements.put(eid, eng.withSides(clearedAtt, clearedDef)
                        .withRepresentation(ForceModel.RepresentationState.STRATEGIC, nextEpoch));
                reconciled++;
            }
        }
        for (UUID jid : new ArrayList<>(state.journal.keySet())) {
            var j = state.journal.get(jid);
            if (j != null && (j.stage() == WarfareState.JournalStage.RESERVED || j.stage() == WarfareState.JournalStage.SOURCE_COMMITTED)) {
                state.journal.put(jid, new WarfareState.CrossStoreJournalEntry(
                        j.operationId(), j.requestId(), WarfareState.JournalStage.FINALIZED,
                        j.sourceStore(), j.destinationStore(), j.subjectId(), j.checksum(),
                        j.createdTick(), Math.max(j.createdTick(), now), "reconciled_after_restart"));
            }
        }
        return reconciled;
    }

    /** Deploy only resolvable people. Missing residents stay on the reserve list. */
    public static List<Mob> materializeForLive(
            MinecraftServer server,
            UUID engagementId,
            ServerLevel level,
            Set<UUID> observingPlayerIds,
            int maxPerSide) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return List.of();

        WarfareState prepState = data.snapshot();
        EngagementModel.Engagement prepared = prepareLiveTransition(prepState, engagementId, observingPlayerIds,
                maxPerSide, sr -> sr.representation() == ForceModel.RepresentationState.STRATEGIC && VillagerDuty.available(level, prepState, sr));
        for (var side : List.of(prepared.attackers(), prepared.defenders())) {
            if (side.activeSoldierIds().isEmpty() && !side.reserveSoldierIds().isEmpty()) return List.of();
        }
        // Publish world ownership before adding an entity. Never infer absence from a missing loaded entity.
        var reservation = prepState.snapshot();
        if (VillagerDuty.installed()) {
            for (var side : List.of(prepared.attackers(), prepared.defenders())) {
                for (UUID id : side.activeSoldierIds()) {
                    var sr = prepState.soldiers.get(id);
                    if (sr.source() == ForceModel.PersonnelSource.PROFESSIONAL_POOL)
                        reservation.servicePeople.put(id, new WarfareState.ServicePerson(VillagerDuty.generatedId(sr), "", prepared.representationEpoch()));
                }
            }
        }
        if (!data.commit(server, reservation)) {
            return List.of();
        }

        List<Mob> spawned = new ArrayList<>();
        BlockPos center = new BlockPos(prepared.centerX(), prepared.centerY(), prepared.centerZ());
        spawnSideEntities(prepState, prepared, prepared.attackers(), center.offset(-8, 0, 0), level, spawned);
        spawnSideEntities(prepState, prepared, prepared.defenders(), center.offset(8, 0, 0), level, spawned);

        WarfareState liveState = data.snapshot();
        if (spawned.size() != prepared.attackers().activeSoldierIds().size() + prepared.defenders().activeSoldierIds().size()) {
            // Restore only reservations for bodies that were never admitted.
            var admitted = new HashSet<UUID>();
            for (var body : spawned) admitted.add(body.getUUID());
            for (var side : List.of(prepared.attackers(), prepared.defenders())) {
                for (var id : side.activeSoldierIds()) {
                    var owner = liveState.servicePeople.get(id);
                    if (owner == null || admitted.contains(owner.uuid())) continue;
                    var prior = prepState.servicePeople.get(id);
                    if (prior == null) liveState.servicePeople.remove(id);
                    else liveState.servicePeople.put(id, prior);
                }
            }
            reconcileStateAfterCrash(liveState);
            data.commit(server, liveState);
            return List.of();
        }
        completeLiveMaterialization(liveState, engagementId);
        if (!data.commit(server, liveState)) {
            reconcileAfterRestart(server, level);
            return List.of();
        }
        return List.copyOf(spawned);
    }

    private static void spawnSideEntities(
            WarfareState state,
            EngagementModel.Engagement eng,
            EngagementModel.EngagementSide side,
            BlockPos baseAnchor,
            ServerLevel level,
            List<Mob> spawned) {
        int i = 0;
        for (UUID sid : side.activeSoldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr == null || !sr.fitForDuty()) continue;
            int dx = (i % 4) * 2 - 3;
            int dz = (i / 4) * 2 - 2;
            BlockPos hint = baseAnchor.offset(dx, 0, dz);
            BlockPos spot = SafeGround.find(level, hint, 4).orElse(null);
            if (spot == null) continue;
            if (VillagerDuty.installed() || sr.source() == ForceModel.PersonnelSource.RESIDENT_LEASE) {
                var villager = VillagerDuty.deploy(level, state, sr, side.polityId(), spot, i++);
                if (villager != null) spawned.add(villager);
                continue;
            }
            SoldierEntity entity = WarfareEntities.SOLDIER.get().create(level);
            if (entity == null) continue;
            entity.setUUID(VillagerDuty.generatedId(sr));
            entity.uniform(Uniform.describe(level.getServer(), state.polities.get(side.polityId()).kingdomId(), sr.roleId(), sr.tier()));
            entity.moveTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0.0F, 0.0F);
            entity.bindIdentity(
                    sr.soldierId(), sr.companyId(), eng.id(), side.polityId(),
                    eng.representationEpoch(), sr.roleId(), sr.tier(),
                    sr.equipmentCustody() == ForceModel.EquipmentCustody.BOUND_SERVICE_STOCK);
            entity.setFormationSlotIndex(i);
            entity.setHealth((float) Math.max(2.0, entity.getMaxHealth() * sr.healthRatio()));
            if (level.addFreshEntity(entity)) {
                spawned.add(entity);
            }
            i++;
        }
    }

    public static boolean recordLiveWithdrawal(MinecraftServer server, UUID engagementId, UUID soldierId, long orderEpoch) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return false;
        WarfareState next = data.snapshot();
        if (!applyWithdrawalInState(next, engagementId, soldierId, orderEpoch)) {
            return false;
        }
        next.revision = Math.addExact(next.revision, 1L);
        return data.commit(server, next);
    }

    public static boolean recordLiveCasualty(MinecraftServer server, UUID engagementId, UUID soldierId, long orderEpoch) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return false;
        WarfareState next = data.snapshot();
        EngagementModel.Engagement eng = next.engagements.get(engagementId);
        if (eng == null || eng.representationEpoch() != orderEpoch) return false;
        ForceModel.SoldierRecord sr = next.soldiers.get(soldierId);
        if (sr == null || !sr.fitForDuty() || !engagementId.equals(sr.currentEngagementId())
                || sr.representationEpoch() != orderEpoch || sr.representation() != ForceModel.RepresentationState.LIVE) {
            return false;
        }
        var casualtyMode = WarfareConfig.get(WarfareConfig.Policy.CASUALTY_MODE,
                WarfareConfig.Policy.CasualtyMode.REVERSIBLE_WOUNDS_FIRST);
        PeaceTerms.CasualtyRule rule = switch (casualtyMode) {
            case LETHAL -> PeaceTerms.CasualtyRule.LETHAL;
            case BALANCED -> PeaceTerms.CasualtyRule.BALANCED;
            case REVERSIBLE_WOUNDS_FIRST -> PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST;
        };
        DiplomacyModel.War war = next.wars.get(eng.warId());
        boolean lethal = sr.source() == ForceModel.PersonnelSource.PROFESSIONAL_POOL
                && PeaceTerms.isLethalOutcome(next, war, soldierId, rule, true);
        ForceModel.SoldierStatus nextStatus = lethal ? ForceModel.SoldierStatus.DEAD : ForceModel.SoldierStatus.RECOVERING;
        if (!lethal) {
            long nowTick = next.clock.simTick();
            next.wounds.put(soldierId, new AftermathModel.WoundRecord(
                    soldierId, sr.homeSettlementId(), AftermathModel.WoundStatus.CONVALESCING,
                    nowTick, nowTick + WarfareClock.TICKS_PER_DAY, false,
                    "live_wound:" + engagementId + ":" + soldierId + ":" + orderEpoch, 1L));
        }
        next.soldiers.put(soldierId, sr.withStatusAndMetrics(
                        nextStatus, sr.readiness() - 25, sr.cohesion() - 15, sr.fatigue() + 25,
                        sr.morale() - 15, nextStatus == ForceModel.SoldierStatus.DEAD ? 0.0 : 0.35, "live_casualty")
                .withRepresentation(null, ForceModel.RepresentationState.STRATEGIC, orderEpoch));
        next.engagements.put(engagementId, eng.withSides(
                removeSoldierFromActive(eng.attackers(), soldierId),
                removeSoldierFromActive(eng.defenders(), soldierId)));
        long ceasefireTicks = Math.max(1200L, WarfareConfig.get(WarfareConfig.Timing.CEASEFIRE_TICKS, 12000));
        concludeLiveIfSideEliminatedInState(next, engagementId, ceasefireTicks);
        next.revision = Math.addExact(next.revision, 1L);
        return data.commit(server, next);
    }

    public static void beginPackingToStrategic(MinecraftServer server, UUID engagementId) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return;
        WarfareState next = data.snapshot();
        beginPackingInState(next, engagementId);
        data.commit(server, next);
    }

    public static void reconcileAfterRestart(MinecraftServer server, ServerLevel level) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return;
        WarfareState next = data.snapshot();
        int changed = reconcileStateAfterCrash(next);
        if (changed > 0) {
            data.commit(server, next);
        }
        WarfareState current = data.current();
        // A stand-down can remove a generated entity. Keep iteration independent of the live index.
        List<net.minecraft.world.entity.npc.Villager> returns = new ArrayList<>();
        for (Entity e : level.getAllEntities()) {
            if (e instanceof net.minecraft.world.entity.npc.Villager villager
                    && VillagerDuty.isOnDuty(villager)) returns.add(villager);
            if (e instanceof SoldierEntity soldier && soldier.soldierId().isPresent()) {
                var sr = current.soldiers.get(soldier.soldierId().get());
                if (sr == null || sr.representationEpoch() != soldier.representationEpoch()
                        || (sr.representation() != ForceModel.RepresentationState.LIVE
                        && sr.representation() != ForceModel.RepresentationState.PREPARING_LIVE)) {
                    soldier.discard();
                }
            }
        }
        for (var villager : returns) VillagerDuty.reconcileReturn(level, villager, data);
    }

    /** Automatic player-proximity trigger checking enter/exit radii around strategic/live engagements. */
    public static void tickProximityHandoffs(MinecraftServer server) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return;
        WarfareState current = data.current();
        if (current.engagements.isEmpty()) return;

        int maxPerSide = WarfareConfig.get(WarfareConfig.Limits.MAX_BATTLE_ENTITIES_PER_SIDE, 24);
        for (EngagementModel.Engagement eng : new ArrayList<>(current.engagements.values())) {
            if (eng.concluded()) continue;
            ServerLevel level = null;
            for (ServerLevel candidate : server.getAllLevels()) {
                if (candidate.dimension().location().toString().equals(eng.dimensionId())) {
                    level = candidate;
                    break;
                }
            }
            if (level == null || !level.isLoaded(new BlockPos(eng.centerX(), eng.centerY(), eng.centerZ()))) continue;

            if (eng.representation() == ForceModel.RepresentationState.STRATEGIC) {
                Set<UUID> observers = new LinkedHashSet<>();
                for (ServerPlayer player : level.players()) {
                    if (!isEligibleLiveObserver(player)) continue;
                    double dx = player.getX() - eng.centerX();
                    double dz = player.getZ() - eng.centerZ();
                    if (dx * dx + dz * dz <= ENTER_RADIUS * ENTER_RADIUS) {
                        observers.add(player.getUUID());
                    }
                }
                if (!observers.isEmpty()) {
                    materializeForLive(server, eng.id(), level, observers, maxPerSide);
                }
            } else if (eng.representation() == ForceModel.RepresentationState.LIVE) {
                if (eng.attackers().activeSoldierIds().isEmpty() || eng.defenders().activeSoldierIds().isEmpty()) {
                    WarfareState next = data.snapshot();
                    long ceasefireTicks = Math.max(1200L, WarfareConfig.get(WarfareConfig.Timing.CEASEFIRE_TICKS, 12000));
                    if (concludeLiveIfSideEliminatedInState(next, eng.id(), ceasefireTicks)) {
                        next.revision = Math.addExact(next.revision, 1L);
                        data.commit(server, next);
                        reconcileAfterRestart(server, level);
                        continue;
                    }
                    // Active wave depleted while reserves exist: pack & reconcile so reserve wave can deploy or resolve strategically.
                    beginPackingToStrategic(server, eng.id());
                    reconcileAfterRestart(server, level);
                    continue;
                }
                boolean anyNearby = false;
                for (ServerPlayer player : level.players()) {
                    if (!isEligibleLiveObserver(player)) continue;
                    double dx = player.getX() - eng.centerX();
                    double dz = player.getZ() - eng.centerZ();
                    if (dx * dx + dz * dz <= EXIT_RADIUS * EXIT_RADIUS) {
                        anyNearby = true;
                        break;
                    }
                }
                if (!anyNearby) {
                    beginPackingToStrategic(server, eng.id());
                    reconcileAfterRestart(server, level);
                }
            }
        }
    }

    /** Spectators, dead players, and disconnecting players never trigger or prolong live battles (NW-12 / SPEC-17.6). */
    public static boolean isEligibleLiveObserver(ServerPlayer player) {
        return player != null && !player.isSpectator() && player.isAlive() && !player.hasDisconnected();
    }
}
