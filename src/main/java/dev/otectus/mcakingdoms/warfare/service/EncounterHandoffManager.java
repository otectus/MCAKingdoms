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
import net.minecraft.world.phys.AABB;

import java.util.*;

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
        EngagementModel.Engagement eng = state.engagements.get(engagementId);
        if (eng == null || eng.concluded() || eng.representation() != ForceModel.RepresentationState.STRATEGIC) {
            throw new IllegalArgumentException("warfare.mcakingdoms.handoff.not_strategic");
        }
        long now = state.clock.simTick();
        long nextEpoch = eng.representationEpoch() + 1L;
        int cap = Math.max(1, maxPerSide);

        var nextAtt = partitionLiveSide(state, eng.attackers(), cap);
        var nextDef = partitionLiveSide(state, eng.defenders(), cap);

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
            WarfareState state, EngagementModel.EngagementSide side, int cap) {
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
            if (i < cap) active.add(fit.get(i));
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
        if (sr == null || sr.status() == ForceModel.SoldierStatus.WITHDRAWN
                || sr.status() == ForceModel.SoldierStatus.DEAD) {
            return false;
        }
        state.soldiers.put(soldierId, sr.withStatusAndMetrics(
                        ForceModel.SoldierStatus.WITHDRAWN, sr.readiness(), sr.cohesion(), sr.fatigue(),
                        sr.morale(), sr.healthRatio(), "live_withdrawal")
                .withRepresentation(null, ForceModel.RepresentationState.STRATEGIC, orderEpoch));

        var nextAtt = removeSoldierFromActive(eng.attackers(), soldierId);
        var nextDef = removeSoldierFromActive(eng.defenders(), soldierId);
        state.engagements.put(engagementId, eng.withSides(nextAtt, nextDef));
        return true;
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

    /** Server-thread live materialization spawning actual {@link SoldierEntity} instances. */
    public static List<SoldierEntity> materializeForLive(
            MinecraftServer server,
            UUID engagementId,
            ServerLevel level,
            Set<UUID> observingPlayerIds,
            int maxPerSide) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return List.of();

        WarfareState prepState = data.snapshot();
        EngagementModel.Engagement prepared = prepareLiveTransition(prepState, engagementId, observingPlayerIds, maxPerSide);
        if (!data.commit(server, prepState)) {
            return List.of();
        }

        List<SoldierEntity> spawned = new ArrayList<>();
        BlockPos center = new BlockPos(prepared.centerX(), prepared.centerY(), prepared.centerZ());
        spawnSideEntities(prepState, prepared, prepared.attackers(), center.offset(-8, 0, 0), level, spawned);
        spawnSideEntities(prepState, prepared, prepared.defenders(), center.offset(8, 0, 0), level, spawned);

        WarfareState liveState = data.snapshot();
        completeLiveMaterialization(liveState, engagementId);
        data.commit(server, liveState);
        return List.copyOf(spawned);
    }

    private static void spawnSideEntities(
            WarfareState state,
            EngagementModel.Engagement eng,
            EngagementModel.EngagementSide side,
            BlockPos baseAnchor,
            ServerLevel level,
            List<SoldierEntity> spawned) {
        int i = 0;
        for (UUID sid : side.activeSoldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr == null || !sr.fitForDuty()) continue;
            SoldierEntity entity = WarfareEntities.SOLDIER.get().create(level);
            if (entity == null) continue;
            int dx = (i % 4) * 2 - 3;
            int dz = (i / 4) * 2 - 2;
            BlockPos hint = baseAnchor.offset(dx, 0, dz);
            BlockPos spot = SafeGround.find(level, hint, 4).orElse(hint);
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
        return data.commit(server, next);
    }

    public static boolean recordLiveCasualty(MinecraftServer server, UUID engagementId, UUID soldierId, long orderEpoch) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return false;
        WarfareState next = data.snapshot();
        EngagementModel.Engagement eng = next.engagements.get(engagementId);
        if (eng == null || eng.representationEpoch() != orderEpoch) return false;
        ForceModel.SoldierRecord sr = next.soldiers.get(soldierId);
        if (sr == null || sr.status() == ForceModel.SoldierStatus.DEAD || sr.status() == ForceModel.SoldierStatus.RECOVERING) {
            return false;
        }
        var casualtyMode = WarfareConfig.get(WarfareConfig.Policy.CASUALTY_MODE,
                WarfareConfig.Policy.CasualtyMode.REVERSIBLE_WOUNDS_FIRST);
        ForceModel.SoldierStatus nextStatus =
                casualtyMode == WarfareConfig.Policy.CasualtyMode.LETHAL
                        && sr.source() == ForceModel.PersonnelSource.PROFESSIONAL_POOL
                        ? ForceModel.SoldierStatus.DEAD
                        : ForceModel.SoldierStatus.RECOVERING;
        next.soldiers.put(soldierId, sr.withStatusAndMetrics(
                        nextStatus, sr.readiness() - 25, sr.cohesion() - 15, sr.fatigue() + 25,
                        sr.morale() - 15, nextStatus == ForceModel.SoldierStatus.DEAD ? 0.0 : 0.35, "live_casualty")
                .withRepresentation(null, ForceModel.RepresentationState.STRATEGIC, orderEpoch));
        next.engagements.put(engagementId, eng.withSides(
                removeSoldierFromActive(eng.attackers(), soldierId),
                removeSoldierFromActive(eng.defenders(), soldierId)));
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
        for (Entity e : level.getAllEntities()) {
            if (e instanceof SoldierEntity soldier && soldier.soldierId().isPresent()) {
                var sr = current.soldiers.get(soldier.soldierId().get());
                if (sr == null || sr.representationEpoch() != soldier.representationEpoch()
                        || (sr.representation() != ForceModel.RepresentationState.LIVE
                        && sr.representation() != ForceModel.RepresentationState.PREPARING_LIVE)) {
                    soldier.discard();
                }
            }
        }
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
                    if (player.isSpectator()) continue;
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
                boolean anyNearby = false;
                for (ServerPlayer player : level.players()) {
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
}
