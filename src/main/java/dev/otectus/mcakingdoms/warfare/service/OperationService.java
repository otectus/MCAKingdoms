package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.warfare.domain.*;

import java.util.*;
import java.util.function.Predicate;

/**
 * Pure-state execution of strategic Native Warfare operations, sieges, battles, occupations,
 * daily ration upkeep, and daily native quartermaster income (SPEC-17.3, 17.6, 17.7; Section 10.5).
 */
public final class OperationService {
    public static final int MAX_OPERATIONS_PER_PASS = 32;
    public static final int MAX_BATTLES_PER_PASS = 4;

    private OperationService() {
    }

    /**
     * Applies daily native quartermaster income (skipped for settlements paid by Living Realms)
     * and daily company ration consumption (campaign rate vs half at home; 0 disables hunger).
     */
    public static boolean stepDailyEconomy(
            WarfareState state,
            int nutritionPerSoldierDay,
            Predicate<UUID> realmsManagedSettlement) {
        long day = state.clock.dayNumber();
        if (day <= state.lastEconomyDay) return false;
        boolean changed = false;

        // 1. Daily income before consumption for non-Realms settlements (SPEC-17.3).
        for (PolityModel.SettlementMilitaryProfile prof : state.settlements.values()) {
            UUID sid = prof.settlementId();
            if (prof.excluded() || prof.pendingMerge() || prof.ruinOrPlaceholder()) continue;
            if (realmsManagedSettlement != null && realmsManagedSettlement.test(sid)) continue;
            int adults = prof.census().verified() ? Math.max(0, prof.census().adults()) : 0;
            if (adults <= 0) continue;

            LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(sid);
            if (ledger == null) {
                long starterFood = (long) adults * 2L * 10L;
                ledger = SupplyEngine.ensureSingleStarterGrant(
                        state, sid, prof.sovereignPolityId(), "starter:" + sid, 24L, starterFood, 10L);
                changed = true;
            }
            if (ledger.lastIncomeDay() < day) {
                long addCredits = Math.max(0L, adults / 2L);
                long dailyFood = (long) adults * 2L;
                long foodCap = dailyFood * 30L;
                long nextCredits = Math.min(ledger.maxServiceCredits(), Math.addExact(ledger.serviceCredits(), addCredits));
                long nextFood = Math.min(foodCap, Math.addExact(ledger.foodReserveUnits(), dailyFood));
                state.ledgers.put(sid, new LogisticsModel.QuartermasterLedger(
                        ledger.settlementId(), ledger.polityId(), nextCredits, ledger.maxServiceCredits(),
                        nextFood, ledger.medicalStock(), ledger.buildingMaterials(), ledger.treasuryEscrow(),
                        ledger.starterGrantReceipts(), day, ledger.revision() + 1L));
                changed = true;
            }
        }

        // 2. Daily company ration consumption (SPEC-17.4: 6/day on campaign, half at home, 0 disables).
        if (nutritionPerSoldierDay > 0) {
            int homeRate = Math.max(1, nutritionPerSoldierDay / 2);
            for (UUID cid : new ArrayList<>(state.companies.keySet())) {
                ForceModel.Company c = state.companies.get(cid);
                if (c == null || c.soldierIds().isEmpty()) continue;
                boolean onCampaign = c.assignedOperationId() != null;
                int rate = onCampaign ? nutritionPerSoldierDay : homeRate;
                SupplyEngine.consumeDailyRations(state, cid, rate);
                changed = true;
            }
        }

        // 3. Expire completed occupations (SPEC-17.7).
        long now = state.clock.simTick();
        for (UUID sid : new ArrayList<>(state.occupations.keySet())) {
            AftermathModel.OccupationRecord occ = state.occupations.get(sid);
            if (occ != null && occ.active() && now >= occ.expiresTick()) {
                // Lifting/annexation on expiry handled by WarDirector.stepOccupations with policy.
                changed = true;
            }
        }

        state.lastEconomyDay = day;
        return changed;
    }

    /**
     * Advances active strategic operations, sieges, and expired occupations within Section 10.5 bounds
     * (at most 32 operations and 4 new/stepped engagements per pass).
     */
    public static boolean stepOperations(
            WarfareState state,
            PeaceTerms.PolicyParams policy,
            int maxBattleEntitiesPerSide) {
        boolean changed = false;
        long now = state.clock.simTick();
        int stepTicks = state.lastOperationsTick < 0L || now <= state.lastOperationsTick
                ? 20
                : (int) Math.max(1L, Math.min(1_200L, now - state.lastOperationsTick));
        state.lastOperationsTick = now;

        changed |= stepConvalescence(state);
        if (state.operations.isEmpty() && state.occupations.isEmpty()) return changed;
        int opsProcessed = 0;
        int battlesStarted = 0;

        for (UUID opId : new ArrayList<>(state.operations.keySet())) {
            if (opsProcessed >= MAX_OPERATIONS_PER_PASS) break;
            OperationModel.Operation op = state.operations.get(opId);
            if (op == null || !op.isActive()) continue;
            opsProcessed++;

            DiplomacyModel.War war = state.wars.get(op.warId());
            boolean warEnded = war == null
                    || war.phase() == DiplomacyModel.WarPhase.CEASEFIRE
                    || war.phase() == DiplomacyModel.WarPhase.SETTLEMENT_PENDING
                    || war.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE
                    || war.phase() == DiplomacyModel.WarPhase.CLOSED;

            switch (op.stage()) {
                case OUTBOUND -> {
                    if (warEnded) {
                        long elapsed = Math.max(200L, now - op.departTick());
                        state.operations.put(opId, op.beginReturn(now, elapsed, true));
                        changed = true;
                        break;
                    }
                    if (now < op.arriveTick()) break;
                    // Move companies to target node upon arrival.
                    for (UUID cid : op.companyIds()) {
                        ForceModel.Company c = state.companies.get(cid);
                        if (c != null) {
                            state.companies.put(cid, c.withSupplyAndOrder(c.carriesNutritionUnits(),
                                    ForceModel.SoldierOrder.ASSAULT_OBJECTIVE, op.toNode()));
                        }
                    }
                    UUID targetSettlementId = resolveSettlementForNode(state, op.toNode(), war.contestedSettlementId());
                    List<ForceModel.Company> defenders = fitDefendingCompanies(state, war, op.polityId(), targetSettlementId, op.toNode());
                    boolean immediateEngagementGoal = war.frozenGoal() == DiplomacyModel.WarGoal.CROSSING_ACCESS
                            || war.frozenGoal() == DiplomacyModel.WarGoal.LIMITED_RAID_RESTITUTION;

                    if (immediateEngagementGoal || !defenders.isEmpty()) {
                        if (battlesStarted >= MAX_BATTLES_PER_PASS) break;
                        EngagementModel.Engagement eng = createEngagement(
                                state, op, war, targetSettlementId, defenders, maxBattleEntitiesPerSide);
                        state.operations.put(opId, op.withEngagement(eng.id()));
                        battlesStarted++;
                        changed = true;
                    } else if (targetSettlementId != null && state.settlements.containsKey(targetSettlementId)) {
                        // Undefended land objective -> establish siege to hold seat (never instant auto-win, SPEC-17.6).
                        UUID siegeId = WarfareIds.deterministic("siege:" + op.id() + ":" + now);
                        long siegeDur = Math.max(4_800L, Math.min(24_000L, war.activeUntilTick() - now));
                        SiegeModel.SiegeRecord siege = initiateSiegeFromCompanies(
                                state, siegeId, war.id(), targetSettlementId, op.polityId(),
                                SiegeModel.SiegeLayout.OPEN_VILLAGE, siegeDur, 0);
                        state.operations.put(opId, op.withSiege(siege.siegeId()));
                        changed = true;
                    } else {
                        long travel = Math.max(200L, op.arriveTick() - op.departTick());
                        state.operations.put(opId, op.beginReturn(now, travel, false));
                        changed = true;
                    }
                }
                case ENGAGED -> {
                    EngagementModel.Engagement eng = op.engagementId() == null ? null : state.engagements.get(op.engagementId());
                    if (eng == null || eng.concluded()) {
                        boolean attackerWon = eng != null && op.polityId().equals(eng.winnerPolityId());
                        UUID targetSettlementId = resolveSettlementForNode(state, op.toNode(), war == null ? null : war.contestedSettlementId());
                        if (op.siegeId() != null) {
                            SiegeModel.SiegeRecord existingSiege = state.sieges.get(op.siegeId());
                            if (attackerWon && !warEnded && existingSiege != null && !existingSiege.concluded()) {
                                state.operations.put(opId, op.withStage(OperationModel.Stage.BESIEGING));
                                changed = true;
                            } else {
                                if (existingSiege != null && !existingSiege.concluded()) {
                                    state.sieges.put(existingSiege.siegeId(), existingSiege.concludeLift(
                                            warEnded ? "warfare.mcakingdoms.siege.lifted_by_peace"
                                                    : "warfare.mcakingdoms.siege.lifted_by_relief"));
                                }
                                long travel = Math.max(200L, op.arriveTick() - op.departTick());
                                state.operations.put(opId, op.beginReturn(now, travel, false));
                                changed = true;
                            }
                        } else if (attackerWon && !warEnded && war != null
                                && !PeaceTerms.endsImmediatelyAfterEngagement(war.frozenGoal())
                                && targetSettlementId != null && state.settlements.containsKey(targetSettlementId)) {
                            UUID siegeId = WarfareIds.deterministic("siege:" + op.id() + ":" + now);
                            long siegeDur = Math.max(4_800L, Math.min(24_000L, Math.max(4_800L, war.activeUntilTick() - now)));
                            SiegeModel.SiegeRecord siege = initiateSiegeFromCompanies(
                                    state, siegeId, war.id(), targetSettlementId, op.polityId(),
                                    SiegeModel.SiegeLayout.OPEN_VILLAGE, siegeDur, 0);
                            state.operations.put(opId, op.withSiege(siege.siegeId()));
                            changed = true;
                        } else {
                            long travel = Math.max(200L, op.arriveTick() - op.departTick());
                            state.operations.put(opId, op.beginReturn(now, travel, false));
                            changed = true;
                        }
                    }
                }
                case BESIEGING -> {
                    SiegeModel.SiegeRecord siege = op.siegeId() == null ? null : state.sieges.get(op.siegeId());
                    if (warEnded || siege == null) {
                        if (siege != null && !siege.concluded()) {
                            state.sieges.put(siege.siegeId(), siege.concludeLift("warfare.mcakingdoms.siege.lifted_by_peace"));
                        }
                        long travel = Math.max(200L, op.arriveTick() - op.departTick());
                        state.operations.put(opId, op.beginReturn(now, travel, warEnded));
                        changed = true;
                        break;
                    }
                    if (!siege.concluded()) {
                        int fitAtt = countFitSoldiers(state, op.companyIds());
                        List<ForceModel.Company> defs = fitDefendingCompanies(state, war, op.polityId(), siege.settlementId(), op.toNode());
                        int fitDef = countFitSoldiers(state, defs.stream().map(ForceModel.Company::id).toList());
                        if (fitAtt <= 0) {
                            state.sieges.put(siege.siegeId(), siege.concludeLift("warfare.mcakingdoms.siege.lifted_no_attackers"));
                        } else if (fitDef > 0 && battlesStarted < MAX_BATTLES_PER_PASS) {
                            // Contesting defending companies trigger a field engagement (SPEC-17.6 #3).
                            EngagementModel.Engagement eng = createEngagement(
                                    state, op, war, siege.settlementId(), defs, maxBattleEntitiesPerSide);
                            state.operations.put(opId, op.withEngagement(eng.id()));
                            battlesStarted++;
                            changed = true;
                            break;
                        } else {
                            SiegeLayoutService.stepSiege(
                                    state, siege.siegeId(), true, true, fitAtt > 0, fitDef > 0, false, stepTicks);
                        }
                        changed = true;
                        siege = state.sieges.get(siege.siegeId());
                    }
                    if (siege != null && siege.concluded()) {
                        if (siege.attackerCaptured() && war != null && war.phase() == DiplomacyModel.WarPhase.ACTIVE) {
                            // Holding the seat adds 20 secondary points (SPEC-17.5) and establishes occupation (SPEC-17.7).
                            boolean attackerIsPrimary = war.isAttackerSide(op.polityId());
                            DiplomacyModel.ScoreLedger nextScore = war.score().recordReceipt(
                                    attackerIsPrimary, "secondary", "siege:" + siege.siegeId(), 20);
                            long occTicks = Math.max(1, policy.occupationDays()) * WarfareClock.TICKS_PER_DAY;
                            int fitAtt = Math.max(1, countFitSoldiers(state, op.companyIds()));
                            int garrison = Math.max(1, (int) Math.ceil(fitAtt / 3.0));
                            AftermathService.establishOccupation(
                                    state, siege.settlementId(), op.polityId(), garrison, garrison, occTicks);
                            long cfEnd = Math.addExact(now, Math.max(1_200L, policy.ceasefireTicks()));
                            state.wars.put(war.id(), war.withPhaseAndClock(
                                    DiplomacyModel.WarPhase.CEASEFIRE, cfEnd, 0L,
                                    nextScore, war.exhaustion(), "warfare.mcakingdoms.outcome.siege_captured"));
                        }
                        long travel = Math.max(200L, op.arriveTick() - op.departTick());
                        state.operations.put(opId, op.beginReturn(now, travel, false));
                        changed = true;
                    }
                }
                case RETURNING, RECALLED -> {
                    if (op.siegeId() != null) {
                        SiegeModel.SiegeRecord lingering = state.sieges.get(op.siegeId());
                        if (lingering != null && !lingering.concluded()) {
                            state.sieges.put(lingering.siegeId(), lingering.concludeLift("warfare.mcakingdoms.siege.lifted_by_recall"));
                            changed = true;
                        }
                    }
                    if (now >= op.arriveTick()) {
                        for (UUID cid : op.companyIds()) {
                            ForceModel.Company c = state.companies.get(cid);
                            if (c != null) {
                                UUID homeNode = RouteSeeder.settlementNodeId(c.homeSettlementId());
                                state.companies.put(cid, new ForceModel.Company(
                                        c.id(), c.polityId(), c.homeSettlementId(), c.name(),
                                        c.commanderId(), c.deputySoldierId(), c.squadIds(), c.soldierIds(),
                                        null, state.routes.containsKey(homeNode) ? homeNode : c.currentNodeId(),
                                        ForceModel.SoldierOrder.DEFEND_AREA, c.formation(),
                                        c.carriesNutritionUnits(), c.revision() + 1L));
                            }
                        }
                        state.operations.put(opId, op.withStage(OperationModel.Stage.DONE));
                        changed = true;
                    }
                }
                case DONE -> { }
            }
        }

        // Resolve expired occupations under policy.annexation (SPEC-17.7).
        changed |= stepOccupations(state, policy);
        return changed;
    }

    /** Creates a siege record seeded purely from actual company strength (never civilian reserve, SPEC-17.6 #8). */
    public static SiegeModel.SiegeRecord initiateSiegeFromCompanies(
            WarfareState state,
            UUID siegeId,
            UUID warId,
            UUID settlementId,
            UUID attackerPolityId,
            SiegeModel.SiegeLayout layout,
            long durationTicks,
            int actualDefenderSoldiers) {
        PolityModel.SettlementMilitaryProfile profile = state.settlements.get(settlementId);
        if (profile == null) {
            throw new IllegalArgumentException("warfare.mcakingdoms.settlement.unknown");
        }
        int campX = profile.anchorX() + Math.max(16, profile.radius() / 2);
        int campZ = profile.anchorZ();
        int seatTicks = (int) Math.max(SiegeModel.DEFAULT_SEAT_TICKS, Math.min(12_000L, durationTicks / 2L));
        SiegeModel.SiegeRecord siege = SiegeModel.SiegeRecord.surveyAndAnnounceWithSeatTicks(
                siegeId, warId, settlementId, attackerPolityId, profile.sovereignPolityId(),
                layout, seatTicks, Math.max(0, actualDefenderSoldiers), true,
                campX, profile.anchorY(), campZ,
                profile.anchorX(), profile.anchorY(), profile.anchorZ(),
                state.clock.simTick(), durationTicks);
        state.sieges.put(siegeId, siege);
        return siege;
    }

    /** Restores convalesced wounded soldiers and home-returned withdrawn soldiers back to FIT duty. */
    public static boolean stepConvalescence(WarfareState state) {
        if (state.wounds.isEmpty() && state.soldiers.isEmpty()) return false;
        long now = state.clock.simTick();
        boolean changed = false;

        for (UUID sid : new ArrayList<>(state.wounds.keySet())) {
            AftermathModel.WoundRecord w = state.wounds.get(sid);
            if (w == null) continue;
            ForceModel.SoldierRecord sr = state.soldiers.get(sid);
            if (sr == null || sr.status() == ForceModel.SoldierStatus.DEAD || sr.status() == ForceModel.SoldierStatus.DISCHARGED) {
                state.wounds.remove(sid);
                changed = true;
                continue;
            }
            if (now >= w.recoverAtTick()) {
                state.wounds.remove(sid);
                if (sr.status() == ForceModel.SoldierStatus.RECOVERING) {
                    state.soldiers.put(sid, sr.withStatusAndMetrics(
                            ForceModel.SoldierStatus.FIT,
                            Math.max(60, sr.readiness()),
                            Math.max(50, sr.cohesion()),
                            Math.max(0, sr.fatigue() - 25),
                            Math.max(60, sr.morale()),
                            1.0D, "convalesced"));
                }
                changed = true;
            }
        }

        for (Map.Entry<UUID, ForceModel.SoldierRecord> e : new ArrayList<>(state.soldiers.entrySet())) {
            ForceModel.SoldierRecord sr = e.getValue();
            if (sr == null) continue;
            if (sr.status() == ForceModel.SoldierStatus.RECOVERING && !state.wounds.containsKey(sr.soldierId())) {
                state.soldiers.put(e.getKey(), sr.withStatusAndMetrics(
                        ForceModel.SoldierStatus.FIT,
                        Math.max(60, sr.readiness()), Math.max(50, sr.cohesion()),
                        0, Math.max(60, sr.morale()), 1.0D, "convalesced"));
                changed = true;
            } else if (sr.status() == ForceModel.SoldierStatus.WITHDRAWN && sr.currentEngagementId() == null) {
                ForceModel.Company comp = state.companies.get(sr.companyId());
                if (comp == null || comp.assignedOperationId() == null) {
                    state.soldiers.put(e.getKey(), sr.withStatusAndMetrics(
                            ForceModel.SoldierStatus.FIT,
                            Math.max(60, sr.readiness()), Math.max(50, sr.cohesion()),
                            Math.max(0, sr.fatigue() - 10), Math.max(60, sr.morale()),
                            Math.max(0.8D, sr.healthRatio()), "regrouped"));
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean stepOccupations(WarfareState state, PeaceTerms.PolicyParams policy) {
        if (state.occupations.isEmpty()) return false;
        boolean changed = false;
        long now = state.clock.simTick();
        for (UUID sid : new ArrayList<>(state.occupations.keySet())) {
            AftermathModel.OccupationRecord occ = state.occupations.get(sid);
            if (occ == null || !occ.active() || now < occ.expiresTick()) continue;

            boolean canAnnex = policy.annexation() == PeaceTerms.AnnexationMode.OCCUPATION;
            PolityModel.Polity defender = state.polities.get(occ.originalSovereignPolityId());
            if (canAnnex && defender != null && sid.equals(defender.seatSettlementId())
                    && (policy.protectCapitals() || !policy.allowCapitalTransfer())) {
                canAnnex = false;
            }
            if (canAnnex && defender != null && !defender.npcRuled() && !policy.allowOfflineLoss()) {
                canAnnex = false;
            }
            if (canAnnex && state.polities.containsKey(occ.occupierPolityId())
                    && PeaceTerms.tryCedeSettlement(state, sid, occ.occupierPolityId(), occ.originalSovereignPolityId(), policy)) {
                state.appendHistory(occ.occupierPolityId(), sid, "OCCUPATION_ANNEXED",
                        "warfare.mcakingdoms.history.occupation_ceded", List.of(), true);
            } else {
                AftermathService.liftOccupation(state, sid);
                state.appendHistory(occ.originalSovereignPolityId(), sid, "OCCUPATION_LIFTED",
                        "warfare.mcakingdoms.history.occupation_returned", List.of(), true);
            }
            changed = true;
        }
        return changed;
    }

    private static EngagementModel.Engagement createEngagement(
            WarfareState state,
            OperationModel.Operation op,
            DiplomacyModel.War war,
            UUID targetSettlementId,
            List<ForceModel.Company> defenders,
            int maxPerSide) {
        long now = state.clock.simTick();
        UUID engId = WarfareIds.deterministic("engagement:" + op.id() + ":" + now);
        UUID defenderPolityId = war.isAttackerSide(op.polityId()) ? war.primaryDefenderId() : war.primaryAttackerId();
        CampaignMapModel.RouteNode node = state.routes.get(op.toNode());
        PolityModel.SettlementMilitaryProfile targetProf = targetSettlementId == null ? null : state.settlements.get(targetSettlementId);
        String dim = node != null ? node.dimensionId() : (targetProf != null ? targetProf.dimensionId() : "minecraft:overworld");
        int cx = node != null ? node.x() : (targetProf != null ? targetProf.anchorX() : 0);
        int cy = node != null ? node.y() : (targetProf != null ? targetProf.anchorY() : 64);
        int cz = node != null ? node.z() : (targetProf != null ? targetProf.anchorZ() : 0);

        int cap = Math.max(4, maxPerSide);
        EngagementModel.EngagementSide attSide = buildSide(state, op.polityId(), op.companyIds(), cap, 1.0D);
        double defFactor = defenderSiteFactor(state, targetSettlementId);
        Set<UUID> defCompIds = new LinkedHashSet<>();
        for (ForceModel.Company c : defenders) defCompIds.add(c.id());
        EngagementModel.EngagementSide defSide = buildSide(state, defenderPolityId, defCompIds, cap, defFactor);

        long seed = engId.getMostSignificantBits() ^ engId.getLeastSignificantBits();
        EngagementModel.Engagement eng = new EngagementModel.Engagement(
                engId, war.id(), op.toNode(), dim, cx, cy, cz, war.frozenGoal(),
                ForceModel.RepresentationState.STRATEGIC, 1L, seed, 0L, 0L, now,
                0, 100, attSide, defSide, false, Set.of(), false, null, List.of(), 1L);
        state.engagements.put(engId, eng);
        return eng;
    }

    private static EngagementModel.EngagementSide buildSide(
            WarfareState state, UUID polityId, Collection<UUID> companyIds, int cap, double siteFactor) {
        Set<UUID> roster = new LinkedHashSet<>();
        List<UUID> fit = new ArrayList<>();
        for (UUID cid : companyIds) {
            ForceModel.Company c = state.companies.get(cid);
            if (c == null) continue;
            for (UUID sid : c.soldierIds()) {
                roster.add(sid);
                ForceModel.SoldierRecord sr = state.soldiers.get(sid);
                if (sr != null && sr.fitForDuty()) fit.add(sid);
            }
        }
        fit.sort(Comparator.naturalOrder());
        Set<UUID> active = new LinkedHashSet<>();
        Set<UUID> reserve = new LinkedHashSet<>();
        for (int i = 0; i < fit.size(); i++) {
            if (active.size() < cap) active.add(fit.get(i));
            else reserve.add(fit.get(i));
        }
        return new EngagementModel.EngagementSide(
                polityId, Set.copyOf(companyIds), roster, active, reserve, Math.min(4, reserve.size()), siteFactor);
    }

    /** Attacker site factor is 1.0; defender is 1.0 open, 1.05 irregular/coastal, 1.10 walled (SPEC-17.6 #4). */
    public static double defenderSiteFactor(WarfareState state, UUID targetSettlementId) {
        if (state == null || targetSettlementId == null) return 1.0D;
        for (SiegeModel.SiegeRecord sr : state.sieges.values()) {
            if (targetSettlementId.equals(sr.settlementId()) && !sr.concluded()) {
                return switch (sr.layout()) {
                    case WALLED_TOWN -> 1.10D;
                    case IRREGULAR_COASTAL -> 1.05D;
                    default -> 1.0D;
                };
            }
        }
        for (MilitarySiteModel.MilitarySite site : state.sites.values()) {
            if (targetSettlementId.equals(site.settlementId()) && site.physicalMarkerPresent()
                    && (site.function() == MilitarySiteModel.SiteFunction.BARRACKS
                    || site.function() == MilitarySiteModel.SiteFunction.WATCH_POST)) {
                return 1.05D;
            }
        }
        return 1.0D;
    }

    private static List<ForceModel.Company> fitDefendingCompanies(
            WarfareState state, DiplomacyModel.War war, UUID attackingPolityId, UUID targetSettlementId, UUID targetNodeId) {
        List<ForceModel.Company> result = new ArrayList<>();
        if (war == null) return result;
        boolean attackerIsPrimarySide = war.isAttackerSide(attackingPolityId);
        for (ForceModel.Company c : state.companies.values()) {
            boolean onDefenderSide = attackerIsPrimarySide ? war.isDefenderSide(c.polityId()) : war.isAttackerSide(c.polityId());
            if (!onDefenderSide) continue;
            boolean present = (targetSettlementId != null && targetSettlementId.equals(c.homeSettlementId()) && c.assignedOperationId() == null)
                    || (targetNodeId != null && targetNodeId.equals(c.currentNodeId()));
            if (!present) continue;
            if (countFitSoldiers(state, List.of(c.id())) > 0) {
                result.add(c);
            }
        }
        return result;
    }

    private static int countFitSoldiers(WarfareState state, Collection<UUID> companyIds) {
        int fit = 0;
        for (UUID cid : companyIds) {
            ForceModel.Company c = state.companies.get(cid);
            if (c == null) continue;
            for (UUID sid : c.soldierIds()) {
                ForceModel.SoldierRecord sr = state.soldiers.get(sid);
                if (sr != null && sr.fitForDuty()) fit++;
            }
        }
        return fit;
    }

    private static UUID resolveSettlementForNode(WarfareState state, UUID nodeId, UUID fallbackSettlementId) {
        CampaignMapModel.RouteNode node = state.routes.get(nodeId);
        if (node != null && node.settlementId() != null) return node.settlementId();
        return fallbackSettlementId;
    }
}
