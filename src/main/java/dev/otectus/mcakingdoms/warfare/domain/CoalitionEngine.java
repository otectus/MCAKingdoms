package dev.otectus.mcakingdoms.warfare.domain;

import java.util.*;

/**
 * Pure diplomacy rules for voluntary leagues, defense pacts, guarantees, tributaries,
 * cycle/dual-side prevention, calls-for-aid, separate peace, all 8 WarGoals,
 * and standalone town-council petitions (§4, §5, A04, A13, A14).
 */
public final class CoalitionEngine {
    private CoalitionEngine() {
    }

    public enum PactKind {
        DEFENSIVE_LEAGUE,
        DEFENSE_PACT,
        GUARANTEE,
        TRIBUTARY
    }

    public record DiplomaticPact(
            UUID id,
            PactKind kind,
            UUID primaryPolityId,
            UUID partnerPolityId,
            Set<UUID> leagueMembers,
            long formedTick,
            long expiresTick,
            boolean active,
            long revision) {
        public DiplomaticPact {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(primaryPolityId, "primaryPolityId");
            Objects.requireNonNull(partnerPolityId, "partnerPolityId");
            if (primaryPolityId.equals(partnerPolityId)) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.same_polity");
            }
            leagueMembers = Set.copyOf(leagueMembers == null ? Set.of() : leagueMembers);
            if (formedTick < 0 || (expiresTick >= 0 && expiresTick < formedTick) || revision < 0) {
                throw new IllegalArgumentException("Invalid pact timestamps/revision");
            }
        }

        public boolean involves(UUID polityId) {
            return primaryPolityId.equals(polityId) || partnerPolityId.equals(polityId) || leagueMembers.contains(polityId);
        }

        public DiplomaticPact deactivate(long nextRevision) {
            return new DiplomaticPact(id, kind, primaryPolityId, partnerPolityId, leagueMembers,
                    formedTick, expiresTick, false, Math.max(revision + 1L, nextRevision));
        }
    }

    public record GoalProfile(
            DiplomacyModel.WarGoal goal,
            boolean allowsTerritorialChange,
            boolean allowsVassalization,
            boolean allowsAutonomy,
            int primaryScoreCap,
            long minimumDurationTicks,
            Set<DiplomacyModel.OfferClause> permittedClauses) {
    }

    public record CallForAidOutcome(
            List<UUID> joinedAllies,
            List<UUID> refusedAllies,
            List<UUID> neutralDualAllies) {
    }

    public record CouncilDecision(
            PolityModel.GovernancePetition petition,
            boolean approved,
            String reasonKey) {
    }

    private static final Map<DiplomacyModel.WarGoal, GoalProfile> GOAL_TABLE;

    static {
        Map<DiplomacyModel.WarGoal, GoalProfile> m = new EnumMap<>(DiplomacyModel.WarGoal.class);
        m.put(DiplomacyModel.WarGoal.DEFENSE_WITHDRAWAL, new GoalProfile(
                DiplomacyModel.WarGoal.DEFENSE_WITHDRAWAL, false, false, false, 40, 48_000L,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.TIMED_CEASEFIRE,
                        DiplomacyModel.OfferClause.SAFE_RETURN, DiplomacyModel.OfferClause.PRISONER_EXCHANGE,
                        DiplomacyModel.OfferClause.DEMILITARIZED_DISTRICT)));
        m.put(DiplomacyModel.WarGoal.CROSSING_ACCESS, new GoalProfile(
                DiplomacyModel.WarGoal.CROSSING_ACCESS, false, false, false, 45, 72_000L,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.TIMED_CEASEFIRE,
                        DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP, DiplomacyModel.OfferClause.SAFE_RETURN,
                        DiplomacyModel.OfferClause.PRISONER_EXCHANGE, DiplomacyModel.OfferClause.REPARATIONS)));
        m.put(DiplomacyModel.WarGoal.LIMITED_RAID_RESTITUTION, new GoalProfile(
                DiplomacyModel.WarGoal.LIMITED_RAID_RESTITUTION, false, false, false, 35, 48_000L,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.TIMED_CEASEFIRE,
                        DiplomacyModel.OfferClause.SAFE_RETURN, DiplomacyModel.OfferClause.PRISONER_EXCHANGE,
                        DiplomacyModel.OfferClause.REPARATIONS)));
        m.put(DiplomacyModel.WarGoal.LIBERATION, new GoalProfile(
                DiplomacyModel.WarGoal.LIBERATION, false, false, true, 50, 96_000L,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.TIMED_CEASEFIRE,
                        DiplomacyModel.OfferClause.SAFE_RETURN, DiplomacyModel.OfferClause.PRISONER_EXCHANGE,
                        DiplomacyModel.OfferClause.RECOGNITION, DiplomacyModel.OfferClause.CHARTER_REVISION)));
        m.put(DiplomacyModel.WarGoal.AUTONOMY_INDEPENDENCE, new GoalProfile(
                DiplomacyModel.WarGoal.AUTONOMY_INDEPENDENCE, false, false, true, 50, 96_000L,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.TIMED_CEASEFIRE,
                        DiplomacyModel.OfferClause.RECOGNITION, DiplomacyModel.OfferClause.CHARTER_REVISION,
                        DiplomacyModel.OfferClause.PRISONER_EXCHANGE)));
        m.put(DiplomacyModel.WarGoal.PROTECTION_VASSALAGE, new GoalProfile(
                DiplomacyModel.WarGoal.PROTECTION_VASSALAGE, false, true, false, 50, 120_000L,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.TIMED_CEASEFIRE,
                        DiplomacyModel.OfferClause.CHARTER_REVISION, DiplomacyModel.OfferClause.REPARATIONS,
                        DiplomacyModel.OfferClause.PRISONER_EXCHANGE)));
        m.put(DiplomacyModel.WarGoal.TERRITORIAL_CLAIM, new GoalProfile(
                DiplomacyModel.WarGoal.TERRITORIAL_CLAIM, true, false, false, 50, 168_000L,
                EnumSet.allOf(DiplomacyModel.OfferClause.class)));
        m.put(DiplomacyModel.WarGoal.SUCCESSION_CONFLICT, new GoalProfile(
                DiplomacyModel.WarGoal.SUCCESSION_CONFLICT, false, false, false, 50, 120_000L,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.TIMED_CEASEFIRE,
                        DiplomacyModel.OfferClause.CHARTER_REVISION, DiplomacyModel.OfferClause.RECOGNITION,
                        DiplomacyModel.OfferClause.PRISONER_EXCHANGE)));
        GOAL_TABLE = Collections.unmodifiableMap(m);
    }

    public static GoalProfile profileForGoal(DiplomacyModel.WarGoal goal) {
        return Objects.requireNonNull(GOAL_TABLE.get(goal), "Unsupported goal: " + goal);
    }

    /**
     * Forms a voluntary pact or tributary relationship while rejecting cycles and duplicates (A13).
     */
    public static DiplomaticPact formPact(
            WarfareState state,
            UUID pactId,
            PactKind kind,
            UUID primaryPolityId,
            UUID partnerPolityId,
            Set<UUID> leagueMembers,
            long durationTicks) {
        PolityModel.Polity primary = state.polities.get(primaryPolityId);
        PolityModel.Polity partner = state.polities.get(partnerPolityId);
        if (primary == null || partner == null) {
            throw new IllegalArgumentException("warfare.mcakingdoms.polity.unknown");
        }
        if (kind == PactKind.TRIBUTARY && wouldCreateOverlordCycle(state, partnerPolityId, primaryPolityId)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.alliance_or_vassal_cycle");
        }
        // Prevent conflicting duplicate active pact between identical pair and kind.
        for (DiplomaticPact existing : state.pacts.values()) {
            if (!existing.active() || existing.kind() != kind) continue;
            if ((existing.primaryPolityId().equals(primaryPolityId) && existing.partnerPolityId().equals(partnerPolityId))
                    || (existing.primaryPolityId().equals(partnerPolityId) && existing.partnerPolityId().equals(primaryPolityId))) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.duplicate_pact");
            }
        }
        // Cannot form a defensive alliance while actively at war with the partner.
        for (DiplomacyModel.War w : state.wars.values()) {
            if (w.phase() == DiplomacyModel.WarPhase.CLOSED) continue;
            if ((w.isAttackerSide(primaryPolityId) && w.isDefenderSide(partnerPolityId))
                    || (w.isDefenderSide(primaryPolityId) && w.isAttackerSide(partnerPolityId))) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.enemies_cannot_pact");
            }
        }

        long now = state.clock.simTick();
        long expires = durationTicks > 0L ? Math.addExact(now, durationTicks) : -1L;
        Set<UUID> members = new LinkedHashSet<>(leagueMembers == null ? Set.of() : leagueMembers);
        members.add(primaryPolityId);
        members.add(partnerPolityId);
        DiplomaticPact pact = new DiplomaticPact(pactId, kind, primaryPolityId, partnerPolityId,
                members, now, expires, true, state.revision + 1L);
        state.pacts.put(pactId, pact);

        // Mirror defense pact / overlord graph deterministically on polity records.
        if (kind == PactKind.TRIBUTARY) {
            List<UUID> tribs = new ArrayList<>(primary.tributaryIds());
            if (!tribs.contains(partnerPolityId)) tribs.add(partnerPolityId);
            state.polities.put(primary.id(), new PolityModel.Polity(
                    primary.id(), primary.displayName(), primary.origin(), primary.kingdomId(), primary.cultureId(),
                    primary.seatSettlementId(), primary.memberSettlementIds(), primary.leaderId(), primary.leaderName(),
                    primary.npcRuled(), primary.successionRule(), primary.regentId(), primary.doctrineId(),
                    primary.civilizationProfileId(), primary.defensePactIds(), primary.overlordPolityId(),
                    tribs, primary.controlMode(), primary.protection(), primary.foundedTick(), primary.revision() + 1L));
            state.polities.put(partner.id(), new PolityModel.Polity(
                    partner.id(), partner.displayName(), partner.origin(), partner.kingdomId(), partner.cultureId(),
                    partner.seatSettlementId(), partner.memberSettlementIds(), partner.leaderId(), partner.leaderName(),
                    partner.npcRuled(), partner.successionRule(), partner.regentId(), partner.doctrineId(),
                    partner.civilizationProfileId(), partner.defensePactIds(), primaryPolityId,
                    partner.tributaryIds(), PolityModel.ControlMode.TRIBUTARY, partner.protection(),
                    partner.foundedTick(), partner.revision() + 1L));
        } else {
            addDefenseLink(state, primary, partnerPolityId);
            addDefenseLink(state, partner, primaryPolityId);
        }
        return pact;
    }

    private static void addDefenseLink(WarfareState state, PolityModel.Polity polity, UUID allyId) {
        Set<UUID> nextLinks = new LinkedHashSet<>(polity.defensePactIds());
        nextLinks.add(allyId);
        state.polities.put(polity.id(), new PolityModel.Polity(
                polity.id(), polity.displayName(), polity.origin(), polity.kingdomId(), polity.cultureId(),
                polity.seatSettlementId(), polity.memberSettlementIds(), polity.leaderId(), polity.leaderName(),
                polity.npcRuled(), polity.successionRule(), polity.regentId(), polity.doctrineId(),
                polity.civilizationProfileId(), nextLinks, polity.overlordPolityId(),
                polity.tributaryIds(), polity.controlMode(), polity.protection(), polity.foundedTick(), polity.revision() + 1L));
    }

    public static boolean wouldCreateOverlordCycle(WarfareState state, UUID vassalId, UUID candidateOverlordId) {
        if (vassalId.equals(candidateOverlordId)) return true;
        Set<UUID> visited = new HashSet<>();
        UUID cursor = candidateOverlordId;
        while (cursor != null && visited.add(cursor)) {
            if (cursor.equals(vassalId)) return true;
            PolityModel.Polity p = state.polities.get(cursor);
            cursor = p == null ? null : p.overlordPolityId();
        }
        return false;
    }

    /**
     * Resolves mutual defense and guarantee calls cleanly without putting any polity on both sides (A13).
     * Allies that refuse suffer reliability/trust penalties and break the pact safely.
     */
    public static CallForAidOutcome resolveCallsForAid(
            WarfareState state,
            UUID warId,
            UUID callerPolityId,
            boolean callerIsDefenderSide,
            Set<UUID> candidateAllies,
            Map<UUID, Boolean> decisionAnswers) {
        DiplomacyModel.War war = state.wars.get(warId);
        if (war == null || war.phase() == DiplomacyModel.WarPhase.CLOSED) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.war_closed");
        }
        UUID enemyPrimary = callerIsDefenderSide ? war.primaryAttackerId() : war.primaryDefenderId();
        PolityModel.Polity enemy = state.polities.get(enemyPrimary);

        Set<UUID> nextAttAllies = new LinkedHashSet<>(war.attackerAllies());
        Set<UUID> nextDefAllies = new LinkedHashSet<>(war.defenderAllies());
        List<UUID> joined = new ArrayList<>();
        List<UUID> refused = new ArrayList<>();
        List<UUID> neutralDual = new ArrayList<>();
        long now = state.clock.simTick();

        for (UUID allyId : candidateAllies) {
            if (allyId.equals(war.primaryAttackerId()) || allyId.equals(war.primaryDefenderId())) continue;
            if (nextAttAllies.contains(allyId) || nextDefAllies.contains(allyId)) continue;
            PolityModel.Polity ally = state.polities.get(allyId);
            if (ally == null) continue;

            boolean alsoAlliedToEnemy = ally.defensePactIds().contains(enemyPrimary)
                    || (enemy != null && enemy.defensePactIds().contains(allyId))
                    || state.pacts.values().stream().anyMatch(p -> p.active() && p.involves(allyId) && p.involves(enemyPrimary));
            if (alsoAlliedToEnemy) {
                neutralDual.add(allyId);
                continue;
            }

            boolean accepts = decisionAnswers != null && decisionAnswers.getOrDefault(allyId, Boolean.TRUE);
            if (accepts) {
                if (callerIsDefenderSide) nextDefAllies.add(allyId);
                else nextAttAllies.add(allyId);
                joined.add(allyId);
            } else {
                refused.add(allyId);
                // Penalize reliability & break defense pact without crashing the campaign.
                String relKey = DiplomacyModel.RelationMetrics.keyOf(callerPolityId, allyId);
                DiplomacyModel.RelationMetrics rel = state.relations.getOrDefault(
                        relKey, DiplomacyModel.RelationMetrics.neutral(callerPolityId, allyId, now));
                state.relations.put(relKey, new DiplomacyModel.RelationMetrics(
                        relKey, rel.polityA(), rel.polityB(),
                        rel.trust() - 15, Math.min(100, rel.grievance() + 20), rel.perceivedThreat(),
                        Math.max(0, rel.treatyReliability() - 25), rel.economicInterdependence(), rel.recentConcessions(), now));
                for (Map.Entry<UUID, DiplomaticPact> pe : new ArrayList<>(state.pacts.entrySet())) {
                    DiplomaticPact pact = pe.getValue();
                    if (pact.active() && pact.involves(callerPolityId) && pact.involves(allyId)) {
                        pe.setValue(pact.deactivate(state.revision + 1L));
                    }
                }
                state.appendHistory(allyId, ally.seatSettlementId(), "ALLY_REFUSED",
                        "warfare.mcakingdoms.history.ally_refused", List.of(ally.displayName()), true);
            }
        }

        if (!joined.isEmpty()) {
            state.wars.put(warId, new DiplomacyModel.War(
                    war.id(), war.demandId(), war.frozenGoal(), war.primaryAttackerId(), war.primaryDefenderId(),
                    nextAttAllies, nextDefAllies, war.contestedNodeId(), war.contestedSettlementId(),
                    war.allowedConsequenceSettlements(), war.allowsTerritorialChange(), war.phase(),
                    war.declaredTick(), war.noticeUntilTick(), war.activeUntilTick(), war.ceasefireUntilTick(),
                    war.recoveryUntilTick(), war.score(), war.exhaustion(), war.rulesetHash(),
                    war.outcomeSummaryKey(), war.revision() + 1L));
        }
        return new CallForAidOutcome(List.copyOf(joined), List.copyOf(refused), List.copyOf(neutralDual));
    }

    /**
     * Allows a secondary belligerent to exit cleanly via separate peace without surrendering third-party assets (A13).
     */
    public static DiplomacyModel.War negotiateSeparatePeace(
            WarfareState state,
            UUID warId,
            UUID allyPolityId,
            Set<DiplomacyModel.OfferClause> clauses,
            long reparationsAmount) {
        DiplomacyModel.War war = state.wars.get(warId);
        if (war == null || war.phase() == DiplomacyModel.WarPhase.CLOSED) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.war_closed");
        }
        if (allyPolityId.equals(war.primaryAttackerId()) || allyPolityId.equals(war.primaryDefenderId())) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.primary_cannot_separate_peace");
        }
        if (!war.attackerAllies().contains(allyPolityId) && !war.defenderAllies().contains(allyPolityId)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.not_ally_in_war");
        }
        // Third-party territorial or crossing concessions are strictly forbidden in a separate peace.
        if (clauses.contains(DiplomacyModel.OfferClause.ELIGIBLE_CESSION)
                || clauses.contains(DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP)) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.cannot_cede_third_party");
        }

        Set<UUID> nextAtt = new LinkedHashSet<>(war.attackerAllies());
        Set<UUID> nextDef = new LinkedHashSet<>(war.defenderAllies());
        UUID counterPrimary = war.attackerAllies().contains(allyPolityId) ? war.primaryDefenderId() : war.primaryAttackerId();
        nextAtt.remove(allyPolityId);
        nextDef.remove(allyPolityId);

        DiplomacyModel.War updated = new DiplomacyModel.War(
                war.id(), war.demandId(), war.frozenGoal(), war.primaryAttackerId(), war.primaryDefenderId(),
                nextAtt, nextDef, war.contestedNodeId(), war.contestedSettlementId(),
                war.allowedConsequenceSettlements(), war.allowsTerritorialChange(), war.phase(),
                war.declaredTick(), war.noticeUntilTick(), war.activeUntilTick(), war.ceasefireUntilTick(),
                war.recoveryUntilTick(), war.score(), war.exhaustion(), war.rulesetHash(),
                war.outcomeSummaryKey(), war.revision() + 1L);
        state.wars.put(warId, updated);
        PolityModel.Polity ally = state.polities.get(allyPolityId);
        long now = state.clock.simTick();
        String relKey = DiplomacyModel.RelationMetrics.keyOf(allyPolityId, counterPrimary);
        DiplomacyModel.RelationMetrics base = state.relations.getOrDefault(
                relKey, DiplomacyModel.RelationMetrics.neutral(allyPolityId, counterPrimary, now));
        state.relations.put(relKey, new DiplomacyModel.RelationMetrics(
                relKey, base.polityA(), base.polityB(), base.trust() + 5, Math.max(0, base.grievance() - 10),
                base.perceivedThreat(), base.treatyReliability(), base.economicInterdependence(),
                Math.min(50, base.recentConcessions() + (reparationsAmount > 0 ? 5 : 2)), now));
        state.appendHistory(allyPolityId, ally != null ? ally.seatSettlementId() : null, "SEPARATE_PEACE",
                "warfare.mcakingdoms.history.separate_peace",
                List.of(ally != null ? ally.displayName() : allyPolityId.toString()), true);
        return updated;
    }

    /**
     * Validates a treaty proposal or material edit against GoalProfile rules, relief non-annexation,
     * and version-bumped re-approval (A14).
     */
    public static DiplomacyModel.TreatyOffer validateAndProposeOrEdit(
            WarfareState state,
            UUID offerId,
            UUID warId,
            UUID proposerId,
            UUID recipientId,
            Set<DiplomacyModel.OfferClause> clauses,
            String summary,
            int tollCap,
            long ceasefireTicks,
            long reparations,
            long availableTreasury,
            long expiryTicks) {
        DiplomacyModel.War war = state.wars.get(warId);
        if (war == null || war.phase() == DiplomacyModel.WarPhase.CLOSED) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.war_closed");
        }
        GoalProfile goalProfile = profileForGoal(war.frozenGoal());
        if (clauses.contains(DiplomacyModel.OfferClause.ELIGIBLE_CESSION)
                && (!goalProfile.allowsTerritorialChange() || !war.allowsTerritorialChange())) {
            throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.cession_not_allowed_by_goal");
        }
        for (DiplomacyModel.OfferClause c : clauses) {
            if (!goalProfile.permittedClauses().contains(c)) {
                throw new IllegalArgumentException("warfare.mcakingdoms.diplomacy.clause_disallowed_by_goal");
            }
        }
        long cappedReparations = Math.min(Math.max(0L, reparations), Math.max(0L, availableTreasury));
        long now = state.clock.simTick();
        DiplomacyModel.TreatyOffer existing = state.treaties.get(offerId);
        if (existing != null) {
            DiplomacyModel.TreatyOffer edited = existing.editTerms(
                    clauses, summary, tollCap, ceasefireTicks, cappedReparations, Math.addExact(now, Math.max(1200L, expiryTicks)));
            state.treaties.put(offerId, edited);
            return edited;
        }
        return DiplomacyEngine.proposeTreaty(
                state, offerId, warId, proposerId, recipientId, clauses, summary, tollCap,
                ceasefireTicks, cappedReparations, expiryTicks);
    }

    /** Handles a lost signatory leader cleanly by deferring to surviving council/regent or closing talks cleanly (A14). */
    public static DiplomacyModel.TreatyOffer handleLostSignatory(WarfareState state, UUID offerId, UUID missingPolityId) {
        DiplomacyModel.TreatyOffer offer = state.treaties.get(offerId);
        if (offer == null) return null;
        PolityModel.Polity polity = state.polities.get(missingPolityId);
        if (polity == null || polity.memberSettlementIds().isEmpty()) {
            // Polity ceased to exist cleanly -> reject dangling offer without soft-locking war.
            DiplomacyModel.TreatyOffer closed = new DiplomacyModel.TreatyOffer(
                    offer.id(), offer.warId(), offer.version(), offer.proposerPolityId(), offer.recipientPolityId(),
                    offer.clauses(), offer.summaryTerms(), offer.tollCap(), offer.ceasefireTicks(),
                    offer.reparationsAmount(), Set.of(), offer.requiredSignatoryPolities(),
                    false, true, offer.expiresTick());
            state.treaties.put(offerId, closed);
            return closed;
        }
        // Transfer signing capacity to council/regent successor while invalidating old signature so successor reapproves.
        UUID successor = polity.regentId() != null ? polity.regentId() : WarfareIds.councilLeaderId(polity.seatSettlementId());
        state.polities.put(polity.id(), polity.withLeader(successor, polity.displayName() + " Regency", true, polity.revision() + 1L));
        Set<UUID> remainingSigs = new LinkedHashSet<>(offer.signedByPolityIds());
        remainingSigs.remove(missingPolityId);
        DiplomacyModel.TreatyOffer reset = new DiplomacyModel.TreatyOffer(
                offer.id(), offer.warId(), offer.version() + 1, offer.proposerPolityId(), offer.recipientPolityId(),
                offer.clauses(), offer.summaryTerms(), offer.tollCap(), offer.ceasefireTicks(),
                offer.reparationsAmount(), remainingSigs, offer.requiredSignatoryPolities(),
                false, false, offer.expiresTick());
        state.treaties.put(offerId, reset);
        return reset;
    }

    /** Standalone town council petition & appeal lifecycle (works identically with Living Realms absent, A04). */
    public static CouncilDecision submitAndDeliberatePetition(
            WarfareState state,
            UUID petitionId,
            UUID settlementId,
            UUID petitionerId,
            String petitionerName,
            String kind,
            int requiredStanding,
            int petitionerStanding,
            boolean urgentEmergency) {
        PolityModel.SettlementMilitaryProfile profile = state.settlements.get(settlementId);
        if (profile == null) {
            throw new IllegalArgumentException("warfare.mcakingdoms.settlement.unknown");
        }
        PolityModel.Polity polity = state.polities.get(profile.sovereignPolityId());
        if (polity == null) {
            throw new IllegalArgumentException("warfare.mcakingdoms.polity.unknown");
        }
        long now = state.clock.simTick();
        long reviewTick = urgentEmergency ? now : Math.addExact(now, 100L);
        long expiryTick = Math.addExact(now, WarfareClock.TICKS_PER_DAY);

        boolean sameCultureDisputeWithinUnifiedGovernment = polity.memberSettlementIds().size() > 1
                && "relief_appeal".equals(kind);
        boolean meetsStanding = petitionerStanding >= requiredStanding
                || urgentEmergency
                || sameCultureDisputeWithinUnifiedGovernment;
        boolean approved = meetsStanding && !profile.excluded();
        String reason = approved ? "warfare.mcakingdoms.petition.approved"
                : "warfare.mcakingdoms.petition.insufficient_standing";

        PolityModel.GovernancePetition pet = new PolityModel.GovernancePetition(
                petitionId, settlementId, polity.id(), petitionerId, petitionerName,
                kind, requiredStanding, petitionerStanding, now, reviewTick, expiryTick,
                approved ? PolityModel.GovernancePetitionState.APPROVED : PolityModel.GovernancePetitionState.REJECTED,
                approved, polity.leaderId(), reason, state.revision + 1L);
        state.petitions.put(petitionId, pet);
        return new CouncilDecision(pet, approved, reason);
    }
}
