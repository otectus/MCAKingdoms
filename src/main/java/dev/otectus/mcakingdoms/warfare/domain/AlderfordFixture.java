package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Reusable seeded Alderford river-crossing fixture for unit tests, GameTests,
 * and unattended calibration simulations (§1, §6, §7, §8).
 */
public final class AlderfordFixture {
    private AlderfordFixture() {
    }

    public record Bundle(
            WarfareState state,
            UUID alderfordSettlement,
            UUID greybankSettlement,
            UUID highmereSettlement,
            UUID alderfordPolity,
            UUID greybankPolity,
            UUID highmerePolity,
            UUID crossingNodeId,
            UUID bypassNodeId,
            UUID alderfordDepotId,
            UUID alderfordCompanyId,
            UUID greybankCompanyId,
            UUID highmereReliefCompanyId,
            UUID incidentId,
            UUID demandId,
            List<UUID> attackerSoldierIds,
            List<UUID> defenderSoldierIds) {
    }

    public static Bundle create(int attackerCount, int defenderCount, long initialTick) {
        WarfareState state = new WarfareState();
        state.clock = new WarfareClock(initialTick, false);
        state.effectivePreset = "LIVING_WORLD";
        state.effectiveConfigSource = "preset:LIVING_WORLD";
        state.rulesetHash = "alderford_v1";

        UUID sAlder = WarfareIds.deterministic("alderford:settlement:alderford");
        UUID sGrey = WarfareIds.deterministic("alderford:settlement:greybank");
        UUID sHigh = WarfareIds.deterministic("alderford:settlement:highmere");

        UUID pAlder = WarfareIds.polityForSettlement(sAlder);
        UUID pGrey = WarfareIds.polityForSettlement(sGrey);
        UUID pHigh = WarfareIds.polityForSettlement(sHigh);

        PolityModel.ProtectionFlags expiredProt = PolityModel.ProtectionFlags.none();
        PolityModel.CensusSnapshot censusAlder = new PolityModel.CensusSnapshot(true, 28, 22, 8, 500L, 120L, "fixture", initialTick);
        PolityModel.CensusSnapshot censusGrey = new PolityModel.CensusSnapshot(true, 26, 20, 7, 450L, 100L, "fixture", initialTick);
        PolityModel.CensusSnapshot censusHigh = new PolityModel.CensusSnapshot(true, 34, 26, 10, 650L, 200L, "fixture", initialTick);

        state.polities.put(pAlder, new PolityModel.Polity(
                pAlder, "Alderford", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", sAlder, Set.of(sAlder),
                WarfareIds.councilLeaderId(sAlder), "Warden Elira", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:balanced", "mcakingdoms:default",
                Set.of(pHigh), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                expiredProt, 0L, 1L));
        state.polities.put(pGrey, new PolityModel.Polity(
                pGrey, "Greybank", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", sGrey, Set.of(sGrey),
                WarfareIds.councilLeaderId(sGrey), "Reeve Bram", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:balanced", "mcakingdoms:default",
                Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                expiredProt, 0L, 1L));
        state.polities.put(pHigh, new PolityModel.Polity(
                pHigh, "Highmere", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:nord", "", sHigh, Set.of(sHigh),
                WarfareIds.councilLeaderId(sHigh), "Consul Hale", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:cautious_relief", "mcakingdoms:default",
                Set.of(pAlder), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                expiredProt, 0L, 1L));

        state.settlements.put(sAlder, new PolityModel.SettlementMilitaryProfile(
                sAlder, "minecraft:overworld", 0, 64, 0, 48, pAlder, null, "mcakingdoms:serenum", "", "",
                false, false, false, censusAlder, expiredProt, Set.of(pGrey, pHigh), List.of(), 0L, 1L));
        state.settlements.put(sGrey, new PolityModel.SettlementMilitaryProfile(
                sGrey, "minecraft:overworld", 240, 64, 0, 48, pGrey, null, "mcakingdoms:serenum", "", "",
                false, false, false, censusGrey, expiredProt, Set.of(pAlder, pHigh), List.of(), 0L, 1L));
        state.settlements.put(sHigh, new PolityModel.SettlementMilitaryProfile(
                sHigh, "minecraft:overworld", 120, 64, 180, 48, pHigh, null, "mcakingdoms:nord", "", "",
                false, false, false, censusHigh, expiredProt, Set.of(pAlder, pGrey), List.of(), 0L, 1L));

        UUID nAlder = WarfareIds.deterministic("alderford:node:alderford");
        UUID nFord = WarfareIds.deterministic("alderford:node:ford");
        UUID nGrey = WarfareIds.deterministic("alderford:node:greybank");
        UUID nBypass = WarfareIds.deterministic("alderford:node:bypass");
        UUID nHigh = WarfareIds.deterministic("alderford:node:highmere");

        state.routes.put(nAlder, new CampaignMapModel.RouteNode(nAlder, "Alderford Town", "minecraft:overworld",
                CampaignMapModel.NodeKind.SETTLEMENT, sAlder, pAlder, 0, 64, 0, true, 0, initialTick));
        state.routes.put(nFord, new CampaignMapModel.RouteNode(nFord, "Alderford Crossing", "minecraft:overworld",
                CampaignMapModel.NodeKind.CROSSING, null, pGrey, 120, 64, 0, false, 0, initialTick));
        state.routes.put(nGrey, new CampaignMapModel.RouteNode(nGrey, "Greybank Town", "minecraft:overworld",
                CampaignMapModel.NodeKind.SETTLEMENT, sGrey, pGrey, 240, 64, 0, true, 0, initialTick));
        state.routes.put(nBypass, new CampaignMapModel.RouteNode(nBypass, "High Bend Detour", "minecraft:overworld",
                CampaignMapModel.NodeKind.WATCHPOST, null, pHigh, 120, 64, 110, true, 0, initialTick));
        state.routes.put(nHigh, new CampaignMapModel.RouteNode(nHigh, "Highmere", "minecraft:overworld",
                CampaignMapModel.NodeKind.SETTLEMENT, sHigh, pHigh, 120, 64, 180, true, 0, initialTick));

        addBiEdge(state, nAlder, nFord, 2.5);
        addBiEdge(state, nFord, nGrey, 2.5);
        addBiEdge(state, nAlder, nBypass, 9.0);
        addBiEdge(state, nBypass, nHigh, 6.0);
        addBiEdge(state, nHigh, nGrey, 8.0);

        UUID depotAlder = WarfareIds.deterministic("alderford:depot:granary");
        state.depots.put(depotAlder, new LogisticsModel.SupplyDepot(
                depotAlder, pAlder, sAlder, nAlder, 500L, 40L, true, 1L));
        SupplyEngine.ensureSingleStarterGrant(state, sAlder, pAlder, "starter:" + sAlder, 150L, 500L, 40L);

        UUID compA = WarfareIds.deterministic("alderford:company:alderford_1");
        UUID compB = WarfareIds.deterministic("alderford:company:greybank_watch");
        UUID compRelief = WarfareIds.deterministic("alderford:company:highmere_relief");

        List<UUID> attIds = new ArrayList<>();
        for (int i = 0; i < attackerCount; i++) {
            UUID sid = WarfareIds.soldierId(compA, i);
            attIds.add(sid);
            state.soldiers.put(sid, new ForceModel.SoldierRecord(
                    sid, "Alder-" + (i + 1), ForceModel.PersonnelSource.PROFESSIONAL_POOL,
                    null, sAlder, compA, null, "mcakingdoms:levy_infantry", 1,
                    ForceModel.SoldierStatus.FIT, ForceModel.RepresentationState.STRATEGIC,
                    0L, 85, 82, 10, 80, 1.0,
                    ForceModel.EquipmentCustody.BOUND_SERVICE_STOCK, 0L, "", 1L));
        }

        List<UUID> defIds = new ArrayList<>();
        for (int i = 0; i < defenderCount; i++) {
            UUID sid = WarfareIds.soldierId(compB, i);
            defIds.add(sid);
            state.soldiers.put(sid, new ForceModel.SoldierRecord(
                    sid, "Grey-" + (i + 1), ForceModel.PersonnelSource.PROFESSIONAL_POOL,
                    null, sGrey, compB, null, "mcakingdoms:militia_spearman", 1,
                    ForceModel.SoldierStatus.FIT, ForceModel.RepresentationState.STRATEGIC,
                    0L, 84, 80, 10, 78, 1.0,
                    ForceModel.EquipmentCustody.BOUND_SERVICE_STOCK, 0L, "", 1L));
        }

        Set<UUID> reliefIds = new LinkedHashSet<>();
        for (int i = 0; i < 6; i++) {
            UUID sid = WarfareIds.soldierId(compRelief, i);
            reliefIds.add(sid);
            state.soldiers.put(sid, new ForceModel.SoldierRecord(
                    sid, "Highmere-" + (i + 1), ForceModel.PersonnelSource.PROFESSIONAL_POOL,
                    null, sHigh, compRelief, null, "mcakingdoms:militia_spearman", 2,
                    ForceModel.SoldierStatus.FIT, ForceModel.RepresentationState.STRATEGIC,
                    0L, 92, 90, 5, 88, 1.0,
                    ForceModel.EquipmentCustody.BOUND_SERVICE_STOCK, 20L, "", 1L));
        }

        state.companies.put(compA, new ForceModel.Company(
                compA, pAlder, sAlder, "Alderford Escort", null, attIds.isEmpty() ? null : attIds.get(0),
                Set.of(), new LinkedHashSet<>(attIds), null, nFord,
                ForceModel.SoldierOrder.HOLD_CROSSING, ForceModel.Formation.LINE,
                Math.max(1, attackerCount) * 18L, 1L));
        state.companies.put(compB, new ForceModel.Company(
                compB, pGrey, sGrey, "Greybank Bridge Guard", null, defIds.isEmpty() ? null : defIds.get(0),
                Set.of(), new LinkedHashSet<>(defIds), null, nFord,
                ForceModel.SoldierOrder.DEFEND_AREA, ForceModel.Formation.SHIELD_WALL,
                Math.max(1, defenderCount) * 18L, 1L));
        state.companies.put(compRelief, new ForceModel.Company(
                compRelief, pHigh, sHigh, "Highmere Relief Column", null, null,
                Set.of(), reliefIds, null, nHigh,
                ForceModel.SoldierOrder.ESCORT_CONVOY, ForceModel.Formation.COLUMN,
                6 * 18L, 1L));

        UUID evidenceId = WarfareIds.deterministic("alderford:evidence:toll_closure");
        UUID incidentId = WarfareIds.deterministic("alderford:incident:crossing");
        UUID demandId = WarfareIds.deterministic("alderford:demand:crossing");
        DiplomacyEngine.recordIncident(state, incidentId, pAlder, pGrey,
                DiplomacyModel.IncidentSource.DENIED_ROUTE_RIGHTS, evidenceId,
                "alderford_crossing", 95, 168_000L);
        DiplomacyEngine.issueDemand(state, demandId, pAlder, pGrey, List.of(incidentId),
                "reopen_crossing", "cap_toll_at_2", pHigh, 48_000L);

        state.revision = 1L;
        state.validate();
        return new Bundle(state, sAlder, sGrey, sHigh, pAlder, pGrey, pHigh,
                nFord, nBypass, depotAlder, compA, compB, compRelief,
                incidentId, demandId, List.copyOf(attIds), List.copyOf(defIds));
    }

    private static void addBiEdge(WarfareState state, UUID a, UUID b, double cost) {
        UUID e1 = WarfareIds.deterministic("edge:" + a + "->" + b);
        UUID e2 = WarfareIds.deterministic("edge:" + b + "->" + a);
        state.routeEdges.put(e1, new CampaignMapModel.RouteEdge(e1, a, b, cost, false, true, 32, 0L));
        state.routeEdges.put(e2, new CampaignMapModel.RouteEdge(e2, b, a, cost, false, true, 32, 0L));
    }
}
