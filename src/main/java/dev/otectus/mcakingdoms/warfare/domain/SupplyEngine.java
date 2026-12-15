package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure logistical calculations, civilian labor floor enforcement, idempotent convoy transfers,
 * and readiness forecasting (§6).
 */
public final class SupplyEngine {
    public static final int DEFAULT_NUTRITION_PER_DAY = 6;

    private SupplyEngine() {
    }

    /** At least 60% of counted eligible adults rounded up remain in civilian life (§6). */
    public static int retainedCivilianFloor(int countedAdults) {
        if (countedAdults <= 0) return 0;
        return (int) Math.ceil(countedAdults * 0.60);
    }

    /** Additional eligible adults that may legally enter military service from this town (§6). */
    public static int maxAdditionalResidentLeases(int countedAdults, int alreadyServing, int protectedJobsCount) {
        int floor = retainedCivilianFloor(countedAdults);
        int capTotal = Math.max(0, countedAdults - floor - Math.max(0, protectedJobsCount));
        return Math.max(0, capTotal - Math.max(0, alreadyServing));
    }

    /** Computes forecast days strictly from guaranteed stock physically on hand — never unconfirmed transit convoys. */
    public static LogisticsModel.ReadinessPreview preview(
            WarfareState state, UUID companyId, int nutritionPerPersonPerDay) {
        ForceModel.Company company = state.companies.get(companyId);
        if (company == null) {
            return new LogisticsModel.ReadinessPreview(0, 0L, 0L, 0.0, 0L, 0L, false,
                    List.of("warfare.mcakingdoms.supply.unknown_company"));
        }
        int fit = 0;
        for (UUID sid : company.soldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr != null && sr.fitForDuty()) fit++;
        }
        long burnPerDay = Math.max(1L, (long) fit * Math.max(1, nutritionPerPersonPerDay));
        long onHand = company.carriesNutritionUnits();
        double days = fit == 0 ? 0.0 : (double) onHand / burnPerDay;

        long inTransit = 0L;
        for (LogisticsModel.Convoy convoy : state.convoys.values()) {
            if (companyId.equals(convoy.targetCompanyId()) && convoy.state() == LogisticsModel.ConvoyState.IN_TRANSIT) {
                inTransit += convoy.cargoNutritionUnits();
            }
        }
        List<String> blockers = new ArrayList<>();
        if (fit == 0) blockers.add("warfare.mcakingdoms.supply.no_fit_personnel");
        if (onHand < burnPerDay) blockers.add("warfare.mcakingdoms.supply.less_than_one_day");
        long simDay = state.clock.dayNumber();
        long shortfallDay = simDay + (long) Math.floor(days);
        return new LogisticsModel.ReadinessPreview(fit, onHand, burnPerDay, days, inTransit, shortfallDay, true, blockers);
    }

    /** Applies one simulation day's ration consumption against the company's carried stock. */
    public static ForceModel.Company consumeDailyRations(
            WarfareState state, UUID companyId, int nutritionPerPersonPerDay) {
        ForceModel.Company company = state.companies.get(companyId);
        if (company == null) throw new IllegalArgumentException("Unknown company: " + companyId);
        int fit = 0;
        for (UUID sid : company.soldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr != null && sr.fitForDuty()) fit++;
        }
        long needed = (long) fit * Math.max(1, nutritionPerPersonPerDay);
        long onHand = company.carriesNutritionUnits();
        long remaining = Math.max(0L, onHand - needed);
        ForceModel.Company updated = company.withSupplyAndOrder(remaining, company.order(), company.currentNodeId());
        state.companies.put(companyId, updated);

        if (onHand < needed && fit > 0) {
            for (UUID sid : company.soldierIds()) {
                ForceModel.SoldierRecord sr = state.soldiers.get(sid);
                if (sr != null && sr.fitForDuty()) {
                    state.soldiers.put(sid, sr.withStatusAndMetrics(
                            sr.status(),
                            sr.readiness() - 5,
                            sr.cohesion() - 4,
                            sr.fatigue() + 10,
                            sr.morale() - 8,
                            sr.healthRatio(),
                            "ration_shortfall"));
                }
            }
        }
        return updated;
    }

    /**
     * Dispatches food and medical supplies from a depot into an in-transit convoy.
     * Decrements depot stock immediately and is idempotent on {@code requestId}.
     */
    public static LogisticsModel.Convoy dispatchConvoy(
            WarfareState state,
            UUID convoyId,
            UUID requestId,
            UUID depotId,
            UUID targetCompanyId,
            UUID targetSettlementId,
            List<UUID> routeNodeIds,
            long cargoNutrition,
            long cargoMedical,
            int carrierCapacity,
            Set<UUID> escortCompanyIds,
            long travelTicks) {
        Objects.requireNonNull(requestId, "requestId");
        for (LogisticsModel.Convoy existing : state.convoys.values()) {
            if (requestId.equals(existing.requestId())) {
                return existing;
            }
        }
        LogisticsModel.SupplyDepot depot = state.depots.get(depotId);
        if (depot == null || !depot.intact()) {
            throw new IllegalArgumentException("warfare.mcakingdoms.supply.depot_unavailable");
        }
        if (cargoNutrition < 0 || cargoMedical < 0 || cargoNutrition > depot.storedNutritionUnits()
                || cargoMedical > depot.storedMedicalUnits()) {
            throw new IllegalArgumentException("warfare.mcakingdoms.supply.insufficient_depot_stock");
        }
        long now = state.clock.simTick();
        state.depots.put(depotId, depot.withdraw(cargoNutrition, cargoMedical));
        LogisticsModel.Convoy convoy = new LogisticsModel.Convoy(
                convoyId, requestId, depot.polityId(), depotId, targetCompanyId, targetSettlementId,
                routeNodeIds, 0, cargoNutrition, cargoMedical, Math.max(1, carrierCapacity),
                escortCompanyIds, now, Math.addExact(now, Math.max(1L, travelTicks)),
                LogisticsModel.ConvoyState.IN_TRANSIT, Set.of(), "", 1L);
        state.convoys.put(convoyId, convoy);
        return convoy;
    }

    /**
     * Delivers a convoy's manifest to its destination once, ignoring duplicate arrival signals or reloads.
     */
    public static boolean deliverConvoy(WarfareState state, UUID convoyId, String deliveryReceiptKey) {
        LogisticsModel.Convoy convoy = state.convoys.get(convoyId);
        if (convoy == null || convoy.state() != LogisticsModel.ConvoyState.IN_TRANSIT) {
            return false;
        }
        if (convoy.deliveryReceipts().contains(deliveryReceiptKey)) {
            return false;
        }
        if (convoy.targetCompanyId() != null) {
            ForceModel.Company company = state.companies.get(convoy.targetCompanyId());
            if (company == null) return false;
            state.companies.put(company.id(), company.withSupplyAndOrder(
                    Math.addExact(company.carriesNutritionUnits(), convoy.cargoNutritionUnits()),
                    company.order(), company.currentNodeId()));
        } else if (convoy.targetSettlementId() != null) {
            for (LogisticsModel.SupplyDepot depot : state.depots.values()) {
                if (convoy.targetSettlementId().equals(depot.settlementId()) && depot.intact()) {
                    state.depots.put(depot.id(), new LogisticsModel.SupplyDepot(
                            depot.id(), depot.polityId(), depot.settlementId(), depot.nodeId(),
                            Math.addExact(depot.storedNutritionUnits(), convoy.cargoNutritionUnits()),
                            Math.addExact(depot.storedMedicalUnits(), convoy.cargoMedicalUnits()),
                            true, depot.revision() + 1L));
                    break;
                }
            }
        }
        state.convoys.put(convoyId, convoy.withDelivered(deliveryReceiptKey));
        return true;
    }

    public static boolean loseConvoy(WarfareState state, UUID convoyId, String note) {
        LogisticsModel.Convoy convoy = state.convoys.get(convoyId);
        if (convoy == null || convoy.state() != LogisticsModel.ConvoyState.IN_TRANSIT) {
            return false;
        }
        state.convoys.put(convoyId, convoy.withLost(note));
        return true;
    }

    /** Single audited starter grant per settlement, never duplicated on remap/merge/reinstall (§6). */
    public static LogisticsModel.QuartermasterLedger ensureSingleStarterGrant(
            WarfareState state,
            UUID settlementId,
            UUID polityId,
            String allocationKey,
            long starterCredits,
            long starterFood,
            long starterMedical) {
        LogisticsModel.QuartermasterLedger existing = state.ledgers.get(settlementId);
        if (existing != null && existing.starterGrantReceipts().contains(allocationKey)) {
            return existing;
        }
        long credits = existing == null ? starterCredits : Math.min(Math.max(existing.maxServiceCredits(), starterCredits), existing.serviceCredits() + starterCredits);
        long maxCredits = existing == null ? Math.max(starterCredits * 4L, 500L) : Math.max(existing.maxServiceCredits(), starterCredits);
        long food = (existing == null ? 0L : existing.foodReserveUnits()) + starterFood;
        long med = (existing == null ? 0L : existing.medicalStock()) + starterMedical;
        Set<String> receipts = new LinkedHashSet<>(existing == null ? Set.of() : existing.starterGrantReceipts());
        receipts.add(allocationKey);
        LogisticsModel.QuartermasterLedger created = new LogisticsModel.QuartermasterLedger(
                settlementId, polityId, credits, maxCredits, food, med,
                existing == null ? 0L : existing.buildingMaterials(),
                existing == null ? 0L : existing.treasuryEscrow(),
                receipts, state.clock.dayNumber(), (existing == null ? 0L : existing.revision()) + 1L);
        state.ledgers.put(settlementId, created);
        return created;
    }
}
