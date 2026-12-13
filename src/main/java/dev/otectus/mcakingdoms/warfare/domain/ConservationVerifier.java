package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Global conservation and ownership invariant auditor across companies, engagements,
 * depots, convoys, and durable journals (§8).
 */
public final class ConservationVerifier {
    private ConservationVerifier() {
    }

    public record Report(boolean valid, List<String> violations, int totalSoldiers, int liveExpected, int totalConvoys) {
    }

    public static Report verify(WarfareState state) {
        List<String> violations = new ArrayList<>();
        Map<UUID, UUID> soldierToCompany = new HashMap<>();

        for (ForceModel.Company company : state.companies.values()) {
            for (UUID sid : company.soldierIds()) {
                ForceModel.SoldierRecord record = state.soldiers.get(sid);
                if (record == null) {
                    violations.add("Company " + company.id() + " references missing soldier " + sid);
                    continue;
                }
                if (!company.id().equals(record.companyId())) {
                    violations.add("Soldier " + sid + " companyId mismatch: " + record.companyId() + " vs " + company.id());
                }
                UUID prior = soldierToCompany.put(sid, company.id());
                if (prior != null) {
                    violations.add("Duplicate soldier " + sid + " across companies " + prior + " and " + company.id());
                }
            }
        }

        for (ForceModel.SoldierRecord record : state.soldiers.values()) {
            if (!state.companies.containsKey(record.companyId())) {
                violations.add("Soldier " + record.soldierId() + " references missing company " + record.companyId());
            } else if (!state.companies.get(record.companyId()).soldierIds().contains(record.soldierId())) {
                violations.add("Soldier " + record.soldierId() + " absent from its company's roster set");
            }
        }

        Set<UUID> engagedSoldiers = new HashSet<>();
        int liveExpected = 0;
        for (EngagementModel.Engagement eng : state.engagements.values()) {
            if (eng.concluded()) continue;
            for (UUID sid : eng.attackers().rosterSoldierIds()) {
                if (!engagedSoldiers.add(sid)) {
                    violations.add("Soldier " + sid + " duplicated across active engagements");
                }
            }
            for (UUID sid : eng.defenders().rosterSoldierIds()) {
                if (!engagedSoldiers.add(sid)) {
                    violations.add("Soldier " + sid + " duplicated across attacker/defender or engagements");
                }
            }
            if (eng.representation() == ForceModel.RepresentationState.LIVE) {
                liveExpected += eng.attackers().activeSoldierIds().size() + eng.defenders().activeSoldierIds().size();
            }
        }

        Set<UUID> seenConvoyRequests = new HashSet<>();
        for (LogisticsModel.Convoy convoy : state.convoys.values()) {
            if (!seenConvoyRequests.add(convoy.requestId())) {
                violations.add("Duplicate convoy requestId: " + convoy.requestId());
            }
            if (!state.depots.containsKey(convoy.sourceDepotId())) {
                violations.add("Convoy " + convoy.id() + " missing source depot " + convoy.sourceDepotId());
            }
            if (convoy.state() == LogisticsModel.ConvoyState.IN_TRANSIT && !convoy.deliveryReceipts().isEmpty()) {
                violations.add("In-transit convoy " + convoy.id() + " already carries delivery receipts");
            }
        }

        return new Report(violations.isEmpty(), List.copyOf(violations),
                state.soldiers.size(), liveExpected, state.convoys.size());
    }
}
