package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Server-authoritative player career, 16+ service contracts, repeatable drills, equipment custody,
 * honorable discharge, and anti-farm verification (§4, §11).
 */
public final class CareerService {
    private CareerService() {
    }

    public static WarfareCommandService.CommandResult<CareerModel.ServiceCareer> enlist(
            ServerPlayer player, UUID requestId, UUID settlementId, Set<String> borrowedEquipment) {
        MinecraftServer server = player.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.activeNativeWarfare()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.native.disabled",
                    "Native warfare is disabled or set to Peaceful on this server.", "", "", data.current().revision);
        }
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", data.current().revision);
        }
        WarfareState current = data.current();
        UUID resolvedSettlement = McaKingdomsApi.get(server).resolveSettlementId(settlementId);
        PolityModel.SettlementMilitaryProfile profile = current.settlements.get(resolvedSettlement);
        if (profile == null) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.settlement.not_enrolled",
                    "Settlement is not yet enrolled in native warfare.", "", "", current.revision);
        }

        WarfareState next = data.snapshot();
        long simTick = next.clock.simTick();
        CareerModel.ServiceCareer career = next.careers.get(player.getUUID());
        if (career != null && career.activeDuty()) {
            return WarfareCommandService.CommandResult.success(career, current.revision);
        }
        CareerModel.ServiceCareer created = CareerModel.ServiceCareer.enlist(
                player.getUUID(), profile.sovereignPolityId(), resolvedSettlement, borrowedEquipment, simTick);
        next.careers.put(player.getUUID(), created);

        // Grant starter VOLUNTEER authority scope cleanly inside this settlement.
        UUID grantId = WarfareIds.deterministic("career:volunteer:" + player.getUUID() + ":" + profile.sovereignPolityId());
        next.grants.put(grantId, new AuthorityRules.AuthorityGrant(
                grantId, player.getUUID(), player.getUUID(), profile.sovereignPolityId(),
                AuthorityRules.Role.VOLUNTEER, AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.VOLUNTEER),
                Set.of(resolvedSettlement), Set.of(), 0L, simTick, -1L, next.revision + 1L, false, 0L, ""));

        next.revision = Math.addExact(next.revision, 1L);
        if (requestId != null) {
            next.recordReceipt(new WarfareState.MutationReceipt(
                    requestId, player.getUUID(), "ENLIST_CAREER", true,
                    player.getUUID().toString(), "", simTick, next.revision));
        }
        if (!data.commit(server, next)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save career enlistment.", "", "", current.revision);
        }
        return WarfareCommandService.CommandResult.success(created, next.revision);
    }

    public static WarfareCommandService.CommandResult<CareerModel.ServiceCareer> recordVerifiedCredit(
            MinecraftServer server, UUID playerId, CareerModel.CareerEntryKind kind,
            UUID settlementId, String receiptKey, int merit,
            boolean trivialOrSelfIncident, boolean friendlyLossTriggered) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", data.current().revision);
        }
        CareerModel.ServiceCareer existing = data.current().careers.get(playerId);
        if (existing == null) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.career.not_enlisted",
                    "Enlist in military service first.", "", "", data.current().revision);
        }
        WarfareState next = data.snapshot();
        CareerModel.ServiceCareer updated = existing.recordVerifiedService(
                kind, settlementId, receiptKey, merit, trivialOrSelfIncident, friendlyLossTriggered,
                next.clock.simTick());
        if (updated == existing) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.career.no_credit_awarded",
                    "Duplicate receipt or unverified incident does not earn career merit.", "", "", data.current().revision);
        }
        next.careers.put(playerId, updated);
        // Sync commissioned captain authority grant when reaching COMMISSIONED_CAPTAIN.
        if (updated.rank().tierIndex >= CareerModel.MilitaryRank.COMMISSIONED_CAPTAIN.tierIndex) {
            UUID capGrant = WarfareIds.deterministic("career:captain:" + playerId + ":" + updated.polityId());
            if (!next.grants.containsKey(capGrant)) {
                next.grants.put(capGrant, new AuthorityRules.AuthorityGrant(
                        capGrant, playerId, WarfareIds.deterministic("warfare:system"), updated.polityId(),
                        AuthorityRules.Role.CAPTAIN, AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.CAPTAIN),
                        Set.of(), Set.of(), 250L, next.clock.simTick(), -1L, next.revision + 1L, false, 0L, ""));
            }
        }
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save career merit.", "", "", data.current().revision);
        }
        return WarfareCommandService.CommandResult.success(updated, next.revision);
    }

    public static WarfareCommandService.CommandResult<CareerModel.ServiceCareer> returnBorrowedEquipment(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", data.current().revision);
        }
        CareerModel.ServiceCareer existing = data.current().careers.get(player.getUUID());
        if (existing == null) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.career.not_enlisted",
                    "No active service career found.", "", "", data.current().revision);
        }
        WarfareState next = data.snapshot();
        CareerModel.ServiceCareer returned = existing.returnBorrowedEquipment(next.clock.simTick());
        next.careers.put(player.getUUID(), returned);
        next.revision = Math.addExact(next.revision, 1L);
        data.commit(server, next);
        return WarfareCommandService.CommandResult.success(returned, next.revision);
    }

    public static WarfareCommandService.CommandResult<CareerModel.ServiceCareer> discharge(
            ServerPlayer player, boolean emergencyLeave) {
        MinecraftServer server = player.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", data.current().revision);
        }
        CareerModel.ServiceCareer existing = data.current().careers.get(player.getUUID());
        if (existing == null) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.career.not_enlisted",
                    "No active service career found.", "", "", data.current().revision);
        }
        WarfareState next = data.snapshot();
        CareerModel.ServiceCareer done;
        try {
            long severance = existing.rank().tierIndex * 10L;
            done = existing.discharge(next.clock.simTick(), severance, emergencyLeave);
        } catch (IllegalStateException gearOwed) {
            return WarfareCommandService.CommandResult.refuse(gearOwed.getMessage(),
                    "Return borrowed service equipment before honorable discharge.",
                    "warfare.mcakingdoms.next.return_equipment",
                    "Use the Return service equipment action at your home muster post.",
                    data.current().revision);
        }
        next.careers.put(player.getUUID(), done);
        // Revoke active career grants immediately upon discharge.
        for (Map.Entry<UUID, AuthorityRules.AuthorityGrant> e : next.grants.entrySet()) {
            if (e.getValue().actorId().equals(player.getUUID())
                    && e.getValue().polityId().equals(existing.polityId())
                    && !e.getValue().revoked()) {
                e.setValue(e.getValue().revoke(next.revision + 1L, "honorable_discharge"));
            }
        }
        next.revision = Math.addExact(next.revision, 1L);
        data.commit(server, next);
        return WarfareCommandService.CommandResult.success(done, next.revision);
    }

    public static WarfareCommandService.CommandResult<ServiceEngine.ServiceContract> acceptContract(
            ServerPlayer player, UUID requestId, ServiceEngine.ServiceKind kind,
            UUID settlementId, boolean paidEscrow) {
        MinecraftServer server = player.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        WarfareState current = data.current();
        if (!dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.activeNativeWarfare()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.native.disabled",
                    "Native warfare is disabled or set to Peaceful on this server.", "", "", current.revision);
        }
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", current.revision);
        }
        UUID resolvedSettlement = McaKingdomsApi.get(server).resolveSettlementId(settlementId);
        PolityModel.SettlementMilitaryProfile profile = current.settlements.get(resolvedSettlement);
        if (profile == null) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.settlement.not_enrolled",
                    "Settlement is not yet enrolled.", "", "", current.revision);
        }
        long pay = 0L;
        if (paidEscrow && kind.supportsEscrowPay) {
            var ledger = current.ledgers.get(resolvedSettlement);
            long availableEscrow = ledger == null ? 0L : ledger.treasuryEscrow();
            pay = Math.min(availableEscrow, 10L);
            if (pay <= 0L) {
                return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.service.no_escrow",
                        "No funded treasury escrow is reserved for a paid contract; volunteer instead.",
                        "", "", current.revision);
            }
        }
        WarfareState next = data.snapshot();
        long now = next.clock.simTick();
        if (pay > 0L && next.ledgers.containsKey(resolvedSettlement)) {
            var l = next.ledgers.get(resolvedSettlement);
            next.ledgers.put(resolvedSettlement, new LogisticsModel.QuartermasterLedger(
                    l.settlementId(), l.polityId(), l.serviceCredits(), l.maxServiceCredits(),
                    l.foodReserveUnits(), l.medicalStock(), l.buildingMaterials(),
                    l.treasuryEscrow() - pay, l.starterGrantReceipts(), l.lastIncomeDay(), l.revision() + 1L));
        }
        UUID cid = WarfareIds.deterministic("contract:" + requestId);
        long deadlineTicks = contractDeadlineTicks(kind);
        String releaseKey = pay > 0L
                ? "warfare.mcakingdoms.service.paid_escrow"
                : "warfare.mcakingdoms.service.volunteer";
        ServiceEngine.ServiceContract contract = new ServiceEngine.ServiceContract(
                cid, kind, profile.sovereignPolityId(), resolvedSettlement, player.getUUID(),
                pay > 0L, pay, Math.addExact(now, deadlineTicks), ServiceEngine.ContractStatus.ACTIVE,
                releaseKey, next.revision + 1L);
        next.serviceContracts.put(cid, contract);
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save service contract.", "", "", current.revision);
        }
        return WarfareCommandService.CommandResult.success(contract, next.revision);
    }

    /** Deadline by service kind (SPEC-17.7): 2 days scout/mediate, 3 days deliver/escort, 5 days relief/rebuild. */
    public static long contractDeadlineTicks(ServiceEngine.ServiceKind kind) {
        if (kind == null) return 3L * WarfareClock.TICKS_PER_DAY;
        return switch (kind) {
            case SCOUT, MEDIATE, INVESTIGATE, RELAY -> 2L * WarfareClock.TICKS_PER_DAY;
            case DELIVER, ESCORT, PATROL, MUSTER, RECOVER -> 3L * WarfareClock.TICKS_PER_DAY;
            case RELIEVE, REBUILD, REPAIR, EVACUATE, SHELTER, EXCHANGE, MEMORIALIZE -> 5L * WarfareClock.TICKS_PER_DAY;
        };
    }

    /** Completes an active contract from an observed event, paying escrow & awarding verified credit once via receipt (NW-08). */
    public static WarfareCommandService.CommandResult<ServiceEngine.ServiceContract> completeContract(
            MinecraftServer server, UUID contractId, UUID actorId, String eventReceiptId) {
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", data.current().revision);
        }
        ServiceEngine.ServiceContract existing = data.current().serviceContracts.get(contractId);
        if (existing == null || existing.status() != ServiceEngine.ContractStatus.ACTIVE) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.service.contract_not_active",
                    "Service contract is no longer active.", "", "", data.current().revision);
        }
        if (actorId != null && !actorId.equals(existing.contractorId())) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.authority.denied",
                    "Only the assigned contractor may complete this contract.", "", "", data.current().revision);
        }
        WarfareState next = data.snapshot();
        long now = next.clock.simTick();
        ServiceEngine.ServiceContract done = new ServiceEngine.ServiceContract(
                existing.id(), existing.kind(), existing.polityId(), existing.settlementId(), existing.contractorId(),
                existing.paidFromEscrow(), existing.escrowPayAmount(), existing.deadlineTick(),
                ServiceEngine.ContractStatus.COMPLETED, existing.releasePolicyKey(), existing.revision() + 1L);
        next.serviceContracts.put(contractId, done);
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save completed contract.", "", "", data.current().revision);
        }
        String receipt = (eventReceiptId == null || eventReceiptId.isBlank()) ? "contract:" + contractId : eventReceiptId;
        recordVerifiedCredit(server, existing.contractorId(), existing.kind().careerKind,
                existing.settlementId(), receipt, existing.kind().meritAward, false, false);
        return WarfareCommandService.CommandResult.success(done, data.current().revision);
    }

    /** Expires overdue contracts cleanly without applying standing penalties when server-caused (SPEC-17.7). */
    public static boolean expireDueContractsInState(WarfareState state) {
        long now = state.clock.simTick();
        boolean changed = false;
        for (UUID id : new ArrayList<>(state.serviceContracts.keySet())) {
            ServiceEngine.ServiceContract sc = state.serviceContracts.get(id);
            if (sc == null || sc.status() != ServiceEngine.ContractStatus.ACTIVE) continue;
            if (now >= sc.deadlineTick()) {
                // Refund unused escrow back to settlement ledger if any.
                if (sc.paidFromEscrow() && sc.escrowPayAmount() > 0L) {
                    var l = state.ledgers.get(sc.settlementId());
                    if (l != null) {
                        state.ledgers.put(sc.settlementId(), new LogisticsModel.QuartermasterLedger(
                                l.settlementId(), l.polityId(), l.serviceCredits(), l.maxServiceCredits(),
                                l.foodReserveUnits(), l.medicalStock(), l.buildingMaterials(),
                                Math.addExact(l.treasuryEscrow(), sc.escrowPayAmount()),
                                l.starterGrantReceipts(), l.lastIncomeDay(), l.revision() + 1L));
                    }
                }
                state.serviceContracts.put(id, new ServiceEngine.ServiceContract(
                        sc.id(), sc.kind(), sc.polityId(), sc.settlementId(), sc.contractorId(),
                        sc.paidFromEscrow(), sc.escrowPayAmount(), sc.deadlineTick(),
                        ServiceEngine.ContractStatus.EXPIRED, "warfare.mcakingdoms.service.expired_no_penalty",
                        sc.revision() + 1L));
                changed = true;
            }
        }
        return changed;
    }

    public static WarfareCommandService.CommandResult<Integer> runTrainingDrill(
            ServerPlayer player, UUID companyId, ServiceEngine.DrillKind drill) {
        MinecraftServer server = player.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!dev.otectus.mcakingdoms.warfare.FieldCommandNetwork.activeNativeWarfare()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.native.disabled",
                    "Native warfare is disabled or set to Peaceful on this server.", "", "", data.current().revision);
        }
        if (!data.writable()) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", data.current().revision);
        }
        WarfareState current = data.current();
        ForceModel.Company company = companyId == null ? null : current.companies.get(companyId);
        if (company == null) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.supply.unknown_company",
                    "No company exists with that ID.", "", "", current.revision);
        }
        // NW-08 / SPEC-17.7: drills require command of, or active duty in, that company (or operator).
        if (!canRunDrillInState(current, player.getUUID(), player.hasPermissions(2), company)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.career.drill_authority",
                    "You must command this company or serve on active duty in its polity to run training drills.",
                    "", "", current.revision);
        }
        WarfareState next = data.snapshot();
        int trained;
        try {
            trained = ServiceEngine.executeRepeatableDrill(next, companyId, drill);
        } catch (IllegalArgumentException missing) {
            return WarfareCommandService.CommandResult.refuse(missing.getMessage(),
                    "No company exists with that ID.", "", "", current.revision);
        }
        if (next.careers.containsKey(player.getUUID())) {
            var c = next.careers.get(player.getUUID());
            next.careers.put(player.getUUID(), c.recordVerifiedService(
                    CareerModel.CareerEntryKind.DRILL, c.homeSettlementId(),
                    "drill:" + drill.id + ":" + next.clock.dayNumber() + ":" + companyId,
                    15, false, false, next.clock.simTick()));
        }
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) {
            return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save training drill; no merit was awarded.", "", "", current.revision);
        }
        return WarfareCommandService.CommandResult.success(trained, next.revision);
    }

    /** Pure authority check for training drills (NW-08 / SPEC-17.7). */
    public static boolean canRunDrillInState(WarfareState state, UUID actorId, boolean operator, ForceModel.Company company) {
        if (operator) return true;
        if (state == null || actorId == null || company == null) return false;
        if (actorId.equals(company.commanderId())) return true;
        PolityModel.Polity polity = state.polities.get(company.polityId());
        if (polity != null && actorId.equals(polity.leaderId())) return true;
        if (AuthorityRules.evaluate(new AuthorityRules.AuthorityRequest(
                actorId, company.polityId(), company.homeSettlementId(), company.id(),
                AuthorityRules.Permission.SET_FRONT, 0L, true, false, false),
                state.grantsOfActor(actorId), true, false, false,
                state.clock.simTick(), state.revision, "").allowed()) {
            return true;
        }
        CareerModel.ServiceCareer career = state.careers.get(actorId);
        return career != null && career.activeDuty() && company.polityId().equals(career.polityId());
    }
}
