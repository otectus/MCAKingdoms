package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.core.SafeGround;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Server-authoritative manager for short-lived selection handles, destination/formation
 * previews, field order submission/cancellation, and peace-time order clearing (§9).
 */
public final class FieldOrderService {
    private static final long SELECTION_TTL_TICKS = WarfareClock.TICKS_PER_DAY;

    private FieldOrderService() {
    }

    public static WarfareCommandService.CommandResult<FieldOrderModel.SelectionHandle> createSelection(
            ServerPlayer player, Set<UUID> companyIds) {
        MinecraftServer server = player.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        WarfareState current = data.current();
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", current.revision);
        }
        if (companyIds == null || companyIds.isEmpty()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.order.empty_selection",
                    "Select at least one authorized company.", "", "", current.revision);
        }

        UUID polityId = null;
        Set<UUID> approvedCompanies = new LinkedHashSet<>();
        Set<UUID> approvedSoldiers = new LinkedHashSet<>();
        long simTick = current.clock.simTick();
        for (UUID cid : companyIds) {
            ForceModel.Company company = current.companies.get(cid);
            if (company == null) continue;
            if (polityId == null) polityId = company.polityId();
            if (!polityId.equals(company.polityId())) continue;
            if (!player.hasPermissions(2) && !player.getUUID().equals(company.commanderId())) {
                var decision = AuthorityRules.evaluate(
                        new AuthorityRules.AuthorityRequest(player.getUUID(), company.polityId(),
                                company.homeSettlementId(), cid, AuthorityRules.Permission.MANAGE_ASSIGNED_SQUAD,
                                0L, true, false, false),
                        current.grantsOfActor(player.getUUID()), true, false, false,
                        simTick, current.revision, company.name());
                if (!decision.allowed()) {
                    return WarfareCommandService.CommandResult.refuse(decision.reasonKey(),
                            "You are not authorized to command " + company.name() + ".", "", "", current.revision);
                }
            }
            approvedCompanies.add(cid);
            for (UUID sid : company.soldierIds()) {
                var sr = current.soldiers.get(sid);
                if (sr != null && sr.fitForDuty()) approvedSoldiers.add(sid);
            }
        }
        if (approvedCompanies.isEmpty() || polityId == null) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.order.no_authorized_units",
                    "No selected units are eligible or authorized.", "", "", current.revision);
        }

        for (FieldOrderModel.SelectionHandle existing : current.selectionHandles.values()) {
            if (existing != null && existing.validAt(player.getUUID(), simTick)
                    && existing.expiresTick() - simTick >= SELECTION_TTL_TICKS / 2L
                    && existing.companyIds().equals(approvedCompanies)
                    && existing.soldierIds().equals(approvedSoldiers)) {
                return WarfareCommandService.CommandResult.success(existing, current.revision);
            }
        }

        UUID handleId = WarfareIds.deterministic("sel:" + player.getUUID() + ":" + simTick + ":" + approvedCompanies.hashCode());
        FieldOrderModel.SelectionHandle handle = new FieldOrderModel.SelectionHandle(
                handleId, player.getUUID(), polityId, approvedCompanies, approvedSoldiers,
                simTick, Math.addExact(simTick, SELECTION_TTL_TICKS), current.revision + 1L);

        WarfareState next = data.snapshot();
        next.pruneSelectionHandles(simTick);
        // Keep at most 4 handles per player so repeated selections never evict other commanders.
        List<Map.Entry<UUID, FieldOrderModel.SelectionHandle>> ownHandles = new ArrayList<>();
        for (Map.Entry<UUID, FieldOrderModel.SelectionHandle> e : next.selectionHandles.entrySet()) {
            if (player.getUUID().equals(e.getValue().actorId())) ownHandles.add(e);
        }
        if (ownHandles.size() >= 4) {
            ownHandles.sort(Comparator.comparingLong(e -> e.getValue().issuedTick()));
            for (int i = 0; i <= ownHandles.size() - 4; i++) {
                next.selectionHandles.remove(ownHandles.get(i).getKey());
            }
        }
        next.selectionHandles.put(handleId, handle);
        next.pruneSelectionHandles(simTick);
        next.revision = Math.addExact(next.revision, 1L);
        data.commitCoalesced(server, next);
        return WarfareCommandService.CommandResult.success(handle, next.revision);
    }

    public static FieldOrderModel.OrderPreview previewOrder(
            ServerPlayer player, UUID handleId, ServerLevel level, BlockPos targetPos,
            float facingYaw, ForceModel.Formation formation, boolean narrowPass) {
        if (!Float.isFinite(facingYaw) || !FieldOrderModel.validTargetCoords(targetPos.getX(), targetPos.getY(), targetPos.getZ())) {
            return new FieldOrderModel.OrderPreview(false, "warfare.mcakingdoms.order.invalid_ground",
                    0, 0, 0, 0.0f, formation, 0, 0L, true, List.of());
        }
        float normYaw = FieldOrderModel.normalizeYaw(facingYaw);
        WarfareState state = WarfareStateData.get(player.getServer()).current();
        FieldOrderModel.SelectionHandle handle = state.selectionHandles.get(handleId);
        if (handle == null || !handle.validAt(player.getUUID(), state.clock.simTick())) {
            return new FieldOrderModel.OrderPreview(false, "warfare.mcakingdoms.order.expired_selection",
                    targetPos.getX(), targetPos.getY(), targetPos.getZ(), normYaw, formation, 0, 0L, true, List.of());
        }
        Optional<BlockPos> safe = SafeGround.find(level, targetPos, 4);
        boolean invalidGround = level.isLoaded(targetPos) && safe.isEmpty();
        BlockPos dest = safe.orElse(targetPos);
        List<FormationEngine.FormationSlot> footprint = FormationEngine.computeSlots(
                formation, handle.soldierIds().size(), normYaw, 1.5, narrowPass);
        double dist = Math.sqrt(player.blockPosition().distSqr(dest));
        long eta = Math.max(20L, Math.round(dist * 4.0));
        return new FieldOrderModel.OrderPreview(!invalidGround, invalidGround ? "warfare.mcakingdoms.order.invalid_ground" : "",
                dest.getX(), dest.getY(), dest.getZ(), normYaw, FormationEngine.normalize(formation),
                handle.soldierIds().size(), eta, invalidGround, footprint);
    }

    public static WarfareCommandService.CommandResult<FieldOrderModel.FieldOrder> submitOrder(
            ServerPlayer player, UUID requestId, UUID handleId,
            FieldOrderModel.OrderKind kind, FieldOrderModel.OrderMode mode,
            ForceModel.Formation formation, BlockPos targetPos, float facingYaw) {
        MinecraftServer server = player.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        WarfareState current = data.current();
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", current.revision);
        }
        WarfareState next = data.snapshot();
        var result = submitOrderState(next, player.getUUID(), player.hasPermissions(2),
                requestId, handleId, kind, mode, formation,
                targetPos.getX(), targetPos.getY(), targetPos.getZ(), facingYaw);
        if (!result.ok()) {
            // Persist invalidation if a revoked handle was removed cleanly.
            if (!Objects.equals(next.selectionHandles.size(), current.selectionHandles.size())) {
                data.commit(server, next);
            }
            return result;
        }
        if (next.revision != current.revision && !data.commit(server, next)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save field order.", "", "", current.revision);
        }
        return result;
    }

    /**
     * Pure-state authoritative submission path enforcing idempotent requestIds, live authority
     * re-verification (revocation/succession), and simultaneous opposed-order precedence (§9, A09).
     */
    public static WarfareCommandService.CommandResult<FieldOrderModel.FieldOrder> submitOrderState(
            WarfareState next, UUID actorId, boolean operator, UUID requestId, UUID handleId,
            FieldOrderModel.OrderKind kind, FieldOrderModel.OrderMode mode,
            ForceModel.Formation formation, int targetX, int targetY, int targetZ, float facingYaw) {
        long now = next.clock.simTick();
        if (!Float.isFinite(facingYaw) || !FieldOrderModel.validTargetCoords(targetX, targetY, targetZ)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.order.invalid_ground",
                    "Target coordinates or facing angle are invalid.", "", "", next.revision);
        }
        facingYaw = FieldOrderModel.normalizeYaw(facingYaw);
        next.pruneSelectionHandles(now);
        WarfareState.MutationReceipt prior = next.receipts.get(requestId);
        if (prior != null && "field_order".equals(prior.operation()) && prior.success()) {
            UUID existingId = null;
            try {
                existingId = UUID.fromString(prior.resultId());
            } catch (IllegalArgumentException ignored) {
            }
            FieldOrderModel.FieldOrder existingOrder = existingId == null ? null : next.fieldOrders.get(existingId);
            if (existingOrder != null) {
                return WarfareCommandService.CommandResult.success(existingOrder, next.revision);
            }
        }

        FieldOrderModel.SelectionHandle handle = next.selectionHandles.get(handleId);
        if (handle == null || !handle.validAt(actorId, now)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.order.expired_selection",
                    "Your unit selection has expired; select the company again.", "", "", next.revision);
        }

        List<ForceModel.Company> targets = new ArrayList<>();
        for (UUID companyId : handle.companyIds()) {
            ForceModel.Company company = next.companies.get(companyId);
            if (company == null) {
                return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.order.no_authorized_units",
                        "No selected units are eligible or authorized.", "", "", next.revision);
            }
            if (!operator && !actorId.equals(company.commanderId())) {
                var decision = AuthorityRules.evaluate(
                        new AuthorityRules.AuthorityRequest(actorId, company.polityId(),
                                company.homeSettlementId(), companyId, AuthorityRules.Permission.MANAGE_ASSIGNED_SQUAD,
                                0L, true, false, false),
                        next.grantsOfActor(actorId), true, false, false,
                        now, next.revision, company.name());
                if (!decision.allowed()) {
                    next.selectionHandles.remove(handleId);
                    return WarfareCommandService.CommandResult.refuse(decision.reasonKey(),
                            "Command authority was revoked or reassigned for " + company.name() + ".",
                            decision.approverHint(), "", next.revision);
                }
            }
            int callerPrecedence = actorPrecedence(next, actorId, company, operator, now);
            for (FieldOrderModel.FieldOrder active : next.fieldOrders.values()) {
                if (companyId.equals(active.companyId())
                        && (active.status() == FieldOrderModel.OrderStatus.EXECUTING
                        || active.status() == FieldOrderModel.OrderStatus.RECEIVED
                        || active.status() == FieldOrderModel.OrderStatus.PENDING)) {
                    int existingPrecedence = actorPrecedence(next, active.issuerId(), company, false, now);
                    if (existingPrecedence > callerPrecedence
                            || (existingPrecedence == callerPrecedence
                            && !active.issuerId().equals(actorId)
                            && active.issuedTick() >= handle.issuedTick())) {
                        return WarfareCommandService.CommandResult.refuse(
                                "warfare.mcakingdoms.order.superseded_conflict",
                                "A higher or equal current command holds precedence on " + company.name() + ".",
                                "", "", next.revision);
                    }
                }
            }
            targets.add(company);
        }

        FieldOrderModel.FieldOrder lastOrder = null;
        for (ForceModel.Company company : targets) {
            UUID companyId = company.id();
            if (mode == FieldOrderModel.OrderMode.REPLACE || mode == FieldOrderModel.OrderMode.CANCEL
                    || mode == FieldOrderModel.OrderMode.RETURN_STANDING) {
                for (Map.Entry<UUID, FieldOrderModel.FieldOrder> entry : next.fieldOrders.entrySet()) {
                    FieldOrderModel.FieldOrder o = entry.getValue();
                    if (companyId.equals(o.companyId())
                            && (o.status() == FieldOrderModel.OrderStatus.EXECUTING
                            || o.status() == FieldOrderModel.OrderStatus.RECEIVED
                            || o.status() == FieldOrderModel.OrderStatus.PENDING)) {
                        entry.setValue(o.withStatus(
                                mode == FieldOrderModel.OrderMode.CANCEL
                                        ? FieldOrderModel.OrderStatus.CANCELLED
                                        : FieldOrderModel.OrderStatus.SUPERSEDED,
                                "superseded"));
                    }
                }
            }
            if (mode != FieldOrderModel.OrderMode.CANCEL) {
                UUID orderId = WarfareIds.deterministic("order:" + requestId + ":" + companyId);
                ForceModel.Formation norm = FormationEngine.normalize(formation);
                FieldOrderModel.FieldOrder order = new FieldOrderModel.FieldOrder(
                        orderId, companyId, actorId, kind, mode,
                        FieldOrderModel.OrderStatus.EXECUTING, norm,
                        targetX, targetY, targetZ, facingYaw,
                        now, Math.addExact(now, 100L), now, "", next.revision + 1L);
                next.fieldOrders.put(orderId, order);
                lastOrder = order;
                ForceModel.SoldierOrder mapped = switch (kind) {
                    case WITHDRAW, DISENGAGE -> ForceModel.SoldierOrder.WITHDRAW;
                    case ESCORT, DELIVER -> ForceModel.SoldierOrder.ESCORT_CONVOY;
                    case WATCH_CROSSING -> ForceModel.SoldierOrder.HOLD_CROSSING;
                    case CONTEST, RELIEVE -> ForceModel.SoldierOrder.ASSAULT_OBJECTIVE;
                    default -> ForceModel.SoldierOrder.DEFEND_AREA;
                };
                next.companies.put(companyId, new ForceModel.Company(
                        company.id(), company.polityId(), company.homeSettlementId(), company.name(),
                        company.commanderId(), company.deputySoldierId(), company.squadIds(), company.soldierIds(),
                        company.assignedOperationId(), company.currentNodeId(), mapped, norm,
                        company.carriesNutritionUnits(), company.revision() + 1L));
            }
        }
        next.pruneFieldOrders();
        next.revision = Math.addExact(next.revision, 1L);
        if (lastOrder != null) {
            next.recordReceipt(new WarfareState.MutationReceipt(
                    requestId, actorId, "field_order", true, lastOrder.id().toString(),
                    "warfare.mcakingdoms.order.submitted", now, next.revision));
        }
        return WarfareCommandService.CommandResult.success(lastOrder, next.revision);
    }

    private static int actorPrecedence(
            WarfareState state, UUID actorId, ForceModel.Company company, boolean operator, long tick) {
        if (operator) return 100;
        int best = company.commanderId() != null && company.commanderId().equals(actorId) ? 70 : 40;
        for (AuthorityRules.AuthorityGrant grant : state.grantsOfActor(actorId)) {
            if (!grant.polityId().equals(company.polityId()) || !grant.isActiveAt(tick)) continue;
            if (!grant.coversCompany(company.id()) || !grant.coversSettlement(company.homeSettlementId())) continue;
            int rank = switch (grant.role()) {
                case RULER, COUNCIL_MEMBER -> 90;
                case MARSHAL -> 85;
                case REGENT -> 80;
                case QUARTERMASTER, ENVOY -> 65;
                case CAPTAIN -> 60;
                default -> 45;
            };
            if (rank > best) best = rank;
        }
        return best;
    }

    /** Immediately clears all active field orders for a polity on peace/ceasefire (§9). */
    public static void cancelAllForPolity(WarfareState state, UUID polityId, String reasonKey) {
        for (Map.Entry<UUID, FieldOrderModel.FieldOrder> entry : state.fieldOrders.entrySet()) {
            FieldOrderModel.FieldOrder o = entry.getValue();
            ForceModel.Company c = state.companies.get(o.companyId());
            if (c != null && polityId.equals(c.polityId())
                    && (o.status() == FieldOrderModel.OrderStatus.EXECUTING
                    || o.status() == FieldOrderModel.OrderStatus.RECEIVED
                    || o.status() == FieldOrderModel.OrderStatus.PENDING)) {
                entry.setValue(o.withStatus(FieldOrderModel.OrderStatus.CANCELLED, reasonKey));
            }
        }
    }
}
