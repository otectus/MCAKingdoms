package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.core.conflict.ConflictRules;
import dev.otectus.mcakingdoms.core.conflict.RealmForceAdapter;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import java.util.function.Predicate;

/**
 * Unified server & pure-state director for Native Warfare (SPEC-17.1, 17.4–17.9).
 * Both player commands and NPC councils flow through the exact same validation and domain engines.
 */
public final class WarDirector {
    public static final int MIN_COMPANY_SIZE = 4;
    public static final long CLAIM_DEMAND_CREDIT_COST = 20L;

    private WarDirector() {
    }

    public record RaiseRequest(UUID requestId, UUID settlementId, int size, String name, boolean playerCommands) { }

    public record DemandRequest(
            UUID requestId,
            UUID claimantPolityId,
            UUID targetPolityId,
            DiplomacyModel.WarGoal goal,
            UUID targetSettlementId,
            String reason) { }

    public record DeclareRequest(
            UUID requestId,
            UUID attackerPolityId,
            UUID defenderPolityId,
            UUID demandId,
            DiplomacyModel.WarGoal goal,
            UUID contestedSettlementId,
            UUID contestedNodeId) { }

    public record LaunchRequest(
            UUID requestId,
            UUID warId,
            UUID polityId,
            Set<UUID> companyIds,
            UUID targetSettlementId) { }

    public record TermsRequest(
            UUID requestId,
            UUID warId,
            UUID proposerPolityId,
            Set<DiplomacyModel.OfferClause> clauses,
            String summary,
            int tollCap,
            long reparations) { }

    /** Pure-Java policy bundle mirroring Section 6.4 & 17.9 so unit tests and live servers share one code path. */
    public record PolicyContext(
            boolean enabled,
            boolean militaryActions,
            boolean autonomousNpcWars,
            PeaceTerms.PolicyParams peace,
            int companiesPerTown,
            int maxCompanySize,
            int raiseCostPerSoldier,
            int nutritionPerSoldierDay,
            int raiseCooldownDays,
            long demandWindowTicks,
            long noticeTicks,
            int warDurationDays,
            int warCooldownDays,
            int maxConcurrentNpcWars,
            int maxBattleEntitiesPerSide,
            int professionalPoolPerTown,
            int civilianFloorReserve,
            boolean pvpAllowed,
            boolean propertyDamageAllowed,
            boolean civilianCaptureAllowed,
            boolean requireDefenderOnline,
            Predicate<UUID> defenderOnlineCheck,
            Predicate<UUID> witnessedLinkActiveCheck,
            Predicate<UUID> realmsManagedSettlement,
            java.util.function.BiFunction<UUID, UUID, String> externalConflictVeto,
            boolean realmsUsesLegacyArmies,
            Set<UUID> pendingRealmNpcRaiseSettlements) {

        public PolicyContext {
            externalConflictVeto = externalConflictVeto == null ? (a, b) -> "" : externalConflictVeto;
            pendingRealmNpcRaiseSettlements = pendingRealmNpcRaiseSettlements == null ? new LinkedHashSet<>() : pendingRealmNpcRaiseSettlements;
        }

        public PolicyContext(
                boolean enabled,
                boolean militaryActions,
                boolean autonomousNpcWars,
                PeaceTerms.PolicyParams peace,
                int companiesPerTown,
                int maxCompanySize,
                int raiseCostPerSoldier,
                int nutritionPerSoldierDay,
                int raiseCooldownDays,
                long demandWindowTicks,
                long noticeTicks,
                int warDurationDays,
                int warCooldownDays,
                int maxConcurrentNpcWars,
                int maxBattleEntitiesPerSide,
                int professionalPoolPerTown,
                int civilianFloorReserve,
                boolean pvpAllowed,
                boolean propertyDamageAllowed,
                boolean civilianCaptureAllowed,
                boolean requireDefenderOnline,
                Predicate<UUID> defenderOnlineCheck,
                Predicate<UUID> witnessedLinkActiveCheck,
                Predicate<UUID> realmsManagedSettlement) {
            this(enabled, militaryActions, autonomousNpcWars, peace,
                    companiesPerTown, maxCompanySize, raiseCostPerSoldier, nutritionPerSoldierDay,
                    raiseCooldownDays, demandWindowTicks, noticeTicks, warDurationDays, warCooldownDays,
                    maxConcurrentNpcWars, maxBattleEntitiesPerSide, professionalPoolPerTown,
                    civilianFloorReserve, pvpAllowed, propertyDamageAllowed, civilianCaptureAllowed,
                    requireDefenderOnline, defenderOnlineCheck, witnessedLinkActiveCheck,
                    realmsManagedSettlement, (a, b) -> "", false, new LinkedHashSet<>());
        }

        public static PolicyContext defaults() {
            return new PolicyContext(
                    true, true, true, PeaceTerms.PolicyParams.defaults(),
                    2, 16, 2, 6, 3, 24_000L, 12_000L, 7, 10, 3, 24, 24, 4,
                    false, false, false, true,
                    id -> true, id -> true, id -> false, (a, b) -> "", false, new LinkedHashSet<>());
        }

        public static PolicyContext fromServer(MinecraftServer server) {
            WarfareCommandService svc = WarfareCommandService.get(server);
            WarfareConfig.Presets.EffectivePolicy eff = svc.effectivePolicy();
            PeaceTerms.PolicyParams peace = svc.peacePolicyParams();
            RealmForceAdapter adapter = RealmForceAdapter.Holder.get();
            boolean legacyRealmArmies = dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().isCivicEnabled()
                    && !WarfareConfig.usesNativeRealmArmies(server);
            return new PolicyContext(
                    WarfareConfig.enabled() && WarfareConfig.get(WarfareConfig.NativeWarfare.ENABLED, Boolean.TRUE),
                    WarfareConfig.get(WarfareConfig.MILITARY, Boolean.TRUE),
                    eff.npcWarsEnabled(),
                    peace,
                    WarfareConfig.get(WarfareConfig.Companies.COMPANIES_PER_TOWN, 2),
                    WarfareConfig.get(WarfareConfig.Companies.MAX_COMPANY_SIZE, 16),
                    WarfareConfig.get(WarfareConfig.Companies.RAISE_COST_PER_SOLDIER, 2),
                    WarfareConfig.get(WarfareConfig.Companies.NUTRITION_PER_SOLDIER_DAY, 6),
                    WarfareConfig.get(WarfareConfig.Companies.RAISE_COOLDOWN_DAYS, 3),
                    WarfareConfig.get(WarfareConfig.Timing.DEMAND_WINDOW_TICKS, 24_000),
                    WarfareConfig.get(WarfareConfig.Timing.NOTICE_TICKS, 12_000),
                    WarfareConfig.get(WarfareConfig.Timing.WAR_DURATION_DAYS, 7),
                    WarfareConfig.get(WarfareConfig.Timing.WAR_COOLDOWN_DAYS, 10),
                    WarfareConfig.get(WarfareConfig.Limits.MAX_CONCURRENT_NPC_WARS, 3),
                    WarfareConfig.get(WarfareConfig.Limits.MAX_BATTLE_ENTITIES_PER_SIDE, 24),
                    WarfareConfig.get(WarfareConfig.Limits.PROFESSIONAL_POOL_PER_TOWN, 24),
                    WarfareConfig.get(WarfareConfig.Limits.CIVILIAN_FLOOR_RESERVE, 4),
                    eff.pvpAllowed(),
                    eff.propertyDamageAllowed(),
                    eff.civilianCaptureAllowed(),
                    WarfareConfig.get(WarfareConfig.REQUIRE_DEFENDER_ONLINE, Boolean.TRUE),
                    polityId -> isPolityDefenderOnline(server, polityId),
                    polityId -> hasRecentLinkedPlayer(server, polityId),
                    sid -> adapter.managesSettlement(server, sid),
                    (polityA, polityB) -> {
                        if (polityA == null || polityB == null) return "";
                        if (dev.otectus.mcakingdoms.core.conflict.ConflictLedger.active(server, polityA.toString(), polityB.toString()).isPresent()) {
                            return "warfare.mcakingdoms.diplomacy.duplicate_war";
                        }
                        if (dev.otectus.mcakingdoms.core.conflict.ConflictLedger.truce(server, polityA.toString(), polityB.toString()).isPresent()) {
                            return "warfare.mcakingdoms.conflict.truce_active";
                        }
                        return "";
                    },
                    legacyRealmArmies,
                    new LinkedHashSet<>());
        }

        public long effectiveDemandWindowTicks() {
            return peace.preset() == PeaceTerms.Preset.FRONTIER
                    ? Math.max(1_200L, demandWindowTicks / 2L)
                    : Math.max(1_200L, demandWindowTicks);
        }

        public long effectiveNpcWarCooldownTicks() {
            long base = Math.max(0L, (long) warCooldownDays * WarfareClock.TICKS_PER_DAY);
            return switch (peace.preset()) {
                case WITNESSED -> (base * 3L) / 2L;
                case FRONTIER -> (base * 3L) / 4L;
                default -> base;
            };
        }
    }

    /** Ensures live MCA Capitals sovereignty & polity enrollment are current before player warfare authorization checks. */
    private static void ensurePolityAuthorityFresh(MinecraftServer server, UUID settlementId, UUID polityId) {
        if (server == null || !server.isSameThread()) return;
        try {
            dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).ensureFreshIfStale();
        } catch (RuntimeException ignored) { }
        try {
            var enrollment = PolityEnrollmentService.get(server);
            if (settlementId != null) {
                enrollment.ensureEnrolled(settlementId);
            }
            if (polityId != null) {
                var pol = WarfareStateData.get(server).current().polities.get(polityId);
                if (pol != null) {
                    for (UUID sid : pol.memberSettlementIds()) {
                        if (sid != null && !sid.equals(settlementId)) enrollment.ensureEnrolled(sid);
                    }
                }
            }
        } catch (RuntimeException ignored) { }
    }

    // ---- Server entry points (check thread, store, revision, commit & cross-store saga) ----

    public static WarfareCommandService.CommandResult<ForceModel.Company> raise(ServerPlayer actor, RaiseRequest r) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        if (r != null) ensurePolityAuthorityFresh(server, r.settlementId(), null);
        PolicyContext ctx = PolicyContext.fromServer(server);
        RealmForceAdapter adapter = RealmForceAdapter.Holder.get();
        boolean useRealms = r != null && adapter.managesSettlement(server, r.settlementId());
        if (useRealms && ctx.realmsUsesLegacyArmies()) {
            return WarfareCommandService.CommandResult.refuse(
                    "warfare.mcakingdoms.company.use_realm_armies",
                    "This world is configured to use Living Realms armies (native_warfare.realmArmies = REALMS); use Muster an army instead.",
                    "", "", data.current().revision);
        }
        UUID opId = r.requestId() != null ? r.requestId() : UUID.randomUUID();
        RealmForceAdapter.Reservation reservation = null;
        if (useRealms) {
            var quote = adapter.quote(server, r.settlementId(), r.size(), 3, ctx.raiseCostPerSoldier());
            if (!quote.available()) {
                return WarfareCommandService.CommandResult.refuse(quote.reasonKey(), quote.fallbackMessage(),
                        "", "", data.current().revision);
            }
            reservation = adapter.reserve(server, opId, quote);
            if (!reservation.ok()) {
                return WarfareCommandService.CommandResult.refuse(reservation.reasonKey(), reservation.fallbackMessage(),
                        "", "", data.current().revision);
            }
        }
        WarfareState next = data.snapshot();
        var res = raiseInState(next, actor.getUUID(), actor.hasPermissions(2), false, r, ctx, reservation);
        if (!res.ok()) {
            if (reservation != null) adapter.release(server, opId, "warfare_refused");
            return res;
        }
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) {
            if (reservation != null) adapter.release(server, opId, "warfare_commit_failed");
            return writeFailed(data);
        }
        if (reservation != null) {
            adapter.commit(server, opId);
        }
        return WarfareCommandService.CommandResult.success(res.value(), next.revision);
    }

    public static WarfareCommandService.CommandResult<ForceModel.Company> disband(ServerPlayer actor, UUID companyId) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        ForceModel.Company preCheck = data.current().companies.get(companyId);
        if (preCheck != null) ensurePolityAuthorityFresh(server, preCheck.homeSettlementId(), preCheck.polityId());
        WarfareState next = data.snapshot();
        UUID providerOp = next.companyProviderOps.get(companyId);
        ForceModel.Company before = next.companies.get(companyId);
        List<UUID> linkedResidents = new ArrayList<>();
        if (before != null) {
            for (UUID sid : before.soldierIds()) {
                var sr = next.soldiers.get(sid);
                if (sr != null && sr.linkedResidentUuid() != null) linkedResidents.add(sr.linkedResidentUuid());
            }
        }
        var res = disbandInState(next, actor.getUUID(), actor.hasPermissions(2), false, companyId);
        if (!res.ok()) return res;
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) return writeFailed(data);
        if (providerOp != null && before != null) {
            RealmForceAdapter.Holder.get().returnDisbanded(
                    server, providerOp, before.homeSettlementId(), before.carriesNutritionUnits(), linkedResidents);
        }
        return WarfareCommandService.CommandResult.success(res.value(), next.revision);
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.Demand> demand(ServerPlayer actor, DemandRequest r) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        if (r != null) ensurePolityAuthorityFresh(server, r.targetSettlementId(), r.claimantPolityId());
        WarfareState next = data.snapshot();
        var res = demandInState(next, actor.getUUID(), actor.hasPermissions(2), false, r, PolicyContext.fromServer(server));
        if (!res.ok()) return res;
        next.revision = Math.addExact(next.revision, 1L);
        return data.commit(server, next) ? WarfareCommandService.CommandResult.success(res.value(), next.revision) : writeFailed(data);
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.War> declare(ServerPlayer actor, DeclareRequest r) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        if (r != null) ensurePolityAuthorityFresh(server, r.contestedSettlementId(), r.attackerPolityId());
        WarfareState next = data.snapshot();
        // SPEC-16 / CO-01: check ConflictLedger across all providers using canonical polity UUIDs!
        if (r != null && r.attackerPolityId() != null && r.defenderPolityId() != null) {
            String pA = r.attackerPolityId().toString();
            String pB = r.defenderPolityId().toString();
            var existing = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.active(server, pA, pB);
            if (existing.isPresent()) {
                return refuse("warfare.mcakingdoms.diplomacy.duplicate_war",
                        "An active conflict already exists between these powers (" + existing.get().providerId() + ").",
                        next.revision);
            }
            var truce = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.truce(server, pA, pB);
            if (truce.isPresent()) {
                return refuse("warfare.mcakingdoms.conflict.truce_active",
                        "An active truce still governs these powers (" + truce.get().providerId() + ").",
                        next.revision);
            }
        }
        var res = declareInState(next, actor.getUUID(), actor.hasPermissions(2), false, r, PolicyContext.fromServer(server));
        if (!res.ok()) return res;
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) return writeFailed(data);
        PolityModel.Polity targetPol = next.polities.get(res.value().primaryDefenderId());
        if (targetPol != null && targetPol.kingdomId() != null && !targetPol.kingdomId().isBlank()) {
            dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                    server, "mcakingdoms:war_declared", actor.getUUID(), targetPol.kingdomId(), res.value().id());
        }
        return WarfareCommandService.CommandResult.success(res.value(), next.revision);
    }

    public static WarfareCommandService.CommandResult<OperationModel.Operation> launch(ServerPlayer actor, LaunchRequest r) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        if (r != null) ensurePolityAuthorityFresh(server, r.targetSettlementId(), r.polityId());
        WarfareState next = data.snapshot();
        var res = launchInState(next, actor.getUUID(), actor.hasPermissions(2), false, r, PolicyContext.fromServer(server));
        if (!res.ok()) return res;
        next.revision = Math.addExact(next.revision, 1L);
        return data.commit(server, next) ? WarfareCommandService.CommandResult.success(res.value(), next.revision) : writeFailed(data);
    }

    public static WarfareCommandService.CommandResult<OperationModel.Operation> recall(ServerPlayer actor, UUID operationId) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        OperationModel.Operation preOp = data.current().operations.get(operationId);
        if (preOp != null) ensurePolityAuthorityFresh(server, null, preOp.polityId());
        WarfareState next = data.snapshot();
        var res = recallInState(next, actor.getUUID(), actor.hasPermissions(2), false, operationId);
        if (!res.ok()) return res;
        next.revision = Math.addExact(next.revision, 1L);
        return data.commit(server, next) ? WarfareCommandService.CommandResult.success(res.value(), next.revision) : writeFailed(data);
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.TreatyOffer> propose(ServerPlayer actor, TermsRequest r) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        if (r != null) ensurePolityAuthorityFresh(server, null, r.proposerPolityId());
        WarfareState next = data.snapshot();
        var res = proposeInState(next, actor.getUUID(), actor.hasPermissions(2), false, r, PolicyContext.fromServer(server));
        if (!res.ok()) return res;
        next.revision = Math.addExact(next.revision, 1L);
        return data.commit(server, next) ? WarfareCommandService.CommandResult.success(res.value(), next.revision) : writeFailed(data);
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.War> answer(ServerPlayer actor, UUID offerId, boolean accept) {
        MinecraftServer server = actor.getServer();
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return readOnly(data);
        DiplomacyModel.TreatyOffer preOffer = data.current().treaties.get(offerId);
        if (preOffer != null) ensurePolityAuthorityFresh(server, null, preOffer.recipientPolityId());
        WarfareState next = data.snapshot();
        UUID beforeContestedSov = null;
        UUID contestedSid = null;
        if (preOffer != null) {
            DiplomacyModel.War preWar = next.wars.get(preOffer.warId());
            if (preWar != null && preWar.contestedSettlementId() != null) {
                contestedSid = preWar.contestedSettlementId();
                PolityModel.SettlementMilitaryProfile preProf = next.settlements.get(contestedSid);
                if (preProf != null) beforeContestedSov = preProf.sovereignPolityId();
            }
        }
        var res = answerInState(next, actor.getUUID(), actor.hasPermissions(2), false, offerId, accept, PolicyContext.fromServer(server));
        if (!res.ok()) return res;
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) return writeFailed(data);
        if (accept && res.value() != null) {
            DiplomacyModel.TreatyOffer signed = next.treaties.get(offerId);
            if (contestedSid != null) {
                PolityModel.SettlementMilitaryProfile afterProf = next.settlements.get(contestedSid);
                if (afterProf != null && !Objects.equals(beforeContestedSov, afterProf.sovereignPolityId())) {
                    dev.otectus.mcakingdoms.core.OptionalRealmsHook.get()
                            .onWarfareSettlementCeded(server, contestedSid, afterProf.sovereignPolityId());
                }
            }
            if (signed != null && signed.clauses().contains(DiplomacyModel.OfferClause.REPARATIONS) && signed.reparationsAmount() > 0L) {
                int net = res.value().score().netAttackerScore();
                UUID payerId = net > 0 ? res.value().primaryDefenderId()
                        : (net < 0 ? res.value().primaryAttackerId() : signed.recipientPolityId());
                UUID payeeId = payerId.equals(res.value().primaryAttackerId())
                        ? res.value().primaryDefenderId() : res.value().primaryAttackerId();
                dev.otectus.mcakingdoms.core.OptionalRealmsHook.get()
                        .transferWarfareReparations(server, payerId, payeeId, signed.reparationsAmount());
            }
            UUID counterpartId = signed == null ? null : signed.proposerPolityId();
            PolityModel.Polity counterpart = counterpartId == null ? null : next.polities.get(counterpartId);
            if (counterpart != null && counterpart.kingdomId() != null && !counterpart.kingdomId().isBlank()) {
                dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                        server, "mcakingdoms:peace_signed", actor.getUUID(), counterpart.kingdomId(), offerId);
            }
        }
        return WarfareCommandService.CommandResult.success(res.value(), next.revision);
    }

    // ---- Pure-state command methods (shared by server, NPC councils, and unit tests) ----

    public static WarfareCommandService.CommandResult<ForceModel.Company> raiseInState(
            WarfareState state,
            UUID actorId,
            boolean operator,
            boolean npcCouncil,
            RaiseRequest r,
            PolicyContext ctx,
            RealmForceAdapter.Reservation realmReservation) {
        if (!ctx.enabled() || !ctx.militaryActions()) {
            return refuse("warfare.mcakingdoms.native.disabled", "Native warfare is disabled on this server.", state.revision);
        }
        if (r == null || r.settlementId() == null) {
            return refuse("warfare.mcakingdoms.settlement.unknown", "Select a recognized settlement.", state.revision);
        }
        PolityModel.SettlementMilitaryProfile prof = state.settlements.get(r.settlementId());
        if (prof == null) {
            return refuse("warfare.mcakingdoms.settlement.not_enrolled", "This settlement is not enrolled in warfare yet.", state.revision);
        }
        if (prof.excluded() || prof.pendingMerge() || prof.ruinOrPlaceholder() || prof.occupierPolityId() != null) {
            return refuse("warfare.mcakingdoms.company.town_ineligible", "Occupied, merging or excluded towns cannot raise a company.", state.revision);
        }
        if (!prof.census().verified()) {
            return refuse("warfare.mcakingdoms.company.unverified_census", "This town needs a verified population census before raising a company.", state.revision);
        }
        UUID polityId = prof.sovereignPolityId();
        PolityModel.Polity polity = state.polities.get(polityId);
        if (polity == null) {
            return refuse("warfare.mcakingdoms.polity.unknown", "Polity missing.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, polityId, AuthorityRules.Permission.ALLOCATE_COMPANIES, r.settlementId())) {
            return refuse("warfare.mcakingdoms.authority.denied", "You need company muster authority for this settlement.", state.revision);
        }
        if (r.size() < MIN_COMPANY_SIZE || r.size() > ctx.maxCompanySize()) {
            return refuse("warfare.mcakingdoms.company.invalid_size",
                    "Company size must be between " + MIN_COMPANY_SIZE + " and " + ctx.maxCompanySize() + ".", state.revision);
        }
        long existingTownCompanies = state.companies.values().stream()
                .filter(c -> r.settlementId().equals(c.homeSettlementId())).count();
        if (existingTownCompanies >= ctx.companiesPerTown()) {
            return refuse("warfare.mcakingdoms.company.town_limit",
                    "This settlement already maintains its maximum of " + ctx.companiesPerTown() + " companies.", state.revision);
        }
        long now = state.clock.simTick();
        long cd = state.raiseCooldownUntil.getOrDefault(r.settlementId(), 0L);
        if (now < cd) {
            return refuse("warfare.mcakingdoms.company.raise_cooldown", "This town must recover before raising another company.", state.revision);
        }
        int currentTownSoldiers = 0;
        for (ForceModel.SoldierRecord sr : state.soldiers.values()) {
            if (r.settlementId().equals(sr.homeSettlementId())
                    && sr.status() != ForceModel.SoldierStatus.DEAD
                    && sr.status() != ForceModel.SoldierStatus.DISCHARGED) {
                currentTownSoldiers++;
            }
        }
        int poolPlaces = Math.max(0, Math.min(ctx.professionalPoolPerTown(),
                Math.max(0, prof.census().adults() - ctx.civilianFloorReserve())) - currentTownSoldiers);
        if (r.size() > poolPlaces) {
            return refuse("warfare.mcakingdoms.company.pool_exhausted",
                    "Only " + poolPlaces + " soldier place(s) remain above the civilian floor.", state.revision);
        }

        if (ctx.realmsUsesLegacyArmies() && ctx.realmsManagedSettlement().test(r.settlementId())) {
            return refuse("warfare.mcakingdoms.company.use_realm_armies",
                    "This world uses Living Realms armies rather than Native Warfare companies.", state.revision);
        }
        long creditsNeeded = (long) r.size() * Math.max(0L, ctx.raiseCostPerSoldier());
        long foodNeeded = (long) r.size() * 3L * Math.max(0L, ctx.nutritionPerSoldierDay());
        long carriedFood = foodNeeded;
        if (realmReservation == null) {
            if (ctx.realmsManagedSettlement().test(r.settlementId())) {
                return refuse("warfare.mcakingdoms.company.realm_reservation_required",
                        "Living Realms settlements must reserve real residents, food, and treasury funds.", state.revision);
            }
            LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(r.settlementId());
            if (ledger == null) {
                // Ensure starter grant once if eligible town hasn't received it yet.
                long starterFood = (long) Math.max(1, prof.census().adults()) * 2L * 10L;
                ledger = SupplyEngine.ensureSingleStarterGrant(
                        state, r.settlementId(), polityId, "starter:" + r.settlementId(), 24L, starterFood, 10L);
            }
            if (ledger.serviceCredits() < creditsNeeded) {
                return refuse("warfare.mcakingdoms.company.insufficient_credits",
                        "Need " + creditsNeeded + " service credits (available: " + ledger.serviceCredits() + ").", state.revision);
            }
            if (ledger.foodReserveUnits() < foodNeeded) {
                return refuse("warfare.mcakingdoms.company.insufficient_food",
                        "Need " + foodNeeded + " food units for 3 days of rations (available: " + ledger.foodReserveUnits() + ").", state.revision);
            }
            state.ledgers.put(r.settlementId(), new LogisticsModel.QuartermasterLedger(
                    ledger.settlementId(), ledger.polityId(),
                    ledger.serviceCredits() - creditsNeeded, ledger.maxServiceCredits(),
                    ledger.foodReserveUnits() - foodNeeded, ledger.medicalStock(),
                    ledger.buildingMaterials(), ledger.treasuryEscrow(),
                    ledger.starterGrantReceipts(), ledger.lastIncomeDay(), ledger.revision() + 1L));
        } else {
            carriedFood = realmReservation.reservedNutrition();
        }

        RouteSeeder.seedSettlementNode(state, r.settlementId());
        UUID homeNode = RouteSeeder.settlementNodeId(r.settlementId());
        UUID reqId = r.requestId() != null ? r.requestId() : UUID.randomUUID();
        UUID companyId = WarfareIds.deterministic("company:" + r.settlementId() + ":" + reqId);
        String companyName = (r.name() == null || r.name().isBlank())
                ? polity.displayName() + " Company #" + (existingTownCompanies + 1)
                : r.name().trim();
        if (companyName.length() > 80) companyName = companyName.substring(0, 80);

        Set<UUID> soldierIds = new LinkedHashSet<>();
        UUID deputyId = null;
        List<UUID> residentIds = realmReservation == null ? List.of() : realmReservation.residentIds();
        for (int i = 0; i < r.size(); i++) {
            UUID sid = WarfareIds.deterministic("soldier:" + companyId + ":" + i);
            UUID linkedRes = i < residentIds.size() ? residentIds.get(i) : null;
            if (deputyId == null) deputyId = sid;
            ForceModel.SoldierRecord sr = new ForceModel.SoldierRecord(
                    sid, "Guard-" + (i + 1),
                    linkedRes != null ? ForceModel.PersonnelSource.RESIDENT_LEASE : ForceModel.PersonnelSource.PROFESSIONAL_POOL,
                    linkedRes, r.settlementId(), companyId, null,
                    "mcakingdoms:local_watch", 1, ForceModel.SoldierStatus.FIT,
                    ForceModel.RepresentationState.STRATEGIC, 0L,
                    60, 50, 0, 70, 1.0D,
                    ForceModel.EquipmentCustody.BOUND_SERVICE_STOCK, 0L, "", 1L);
            state.soldiers.put(sid, sr);
            soldierIds.add(sid);
            if (linkedRes != null) {
                state.residentLeases.put(linkedRes, new FieldOrderModel.ResidentLease(
                        linkedRes, r.settlementId(), polityId, sid,
                        "Guard-" + (i + 1), "mcakingdoms:guard", now, true));
            }
        }

        UUID commander = r.playerCommands() && !npcCouncil ? actorId : deputyId;
        ForceModel.Company company = new ForceModel.Company(
                companyId, polityId, r.settlementId(), companyName, commander, deputyId,
                Set.of(), soldierIds, null, homeNode,
                ForceModel.SoldierOrder.DEFEND_AREA, ForceModel.Formation.LINE, carriedFood, 1L);
        state.companies.put(companyId, company);
        if (realmReservation != null) {
            state.companyProviderOps.put(companyId, realmReservation.operationId());
        }
        if (ctx.raiseCooldownDays() > 0) {
            state.raiseCooldownUntil.put(r.settlementId(), Math.addExact(now, (long) ctx.raiseCooldownDays() * WarfareClock.TICKS_PER_DAY));
        }
        state.recordReceipt(new WarfareState.MutationReceipt(
                reqId, actorId, "RAISE_COMPANY", true, companyId.toString(),
                "warfare.mcakingdoms.company.raised", now, state.revision + 1L));
        state.appendHistory(polityId, r.settlementId(), "COMPANY_RAISED",
                "warfare.mcakingdoms.history.company_raised",
                List.of(companyName, String.valueOf(r.size())), true);
        return WarfareCommandService.CommandResult.success(company, state.revision + 1L);
    }

    public static WarfareCommandService.CommandResult<ForceModel.Company> disbandInState(
            WarfareState state, UUID actorId, boolean operator, boolean npcCouncil, UUID companyId) {
        ForceModel.Company company = companyId == null ? null : state.companies.get(companyId);
        if (company == null) {
            return refuse("warfare.mcakingdoms.supply.unknown_company", "Company not found.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, company.polityId(), AuthorityRules.Permission.ALLOCATE_COMPANIES, company.homeSettlementId())) {
            return refuse("warfare.mcakingdoms.authority.denied", "You lack authority to disband this company.", state.revision);
        }
        if (company.assignedOperationId() != null) {
            OperationModel.Operation op = state.operations.get(company.assignedOperationId());
            if (op != null && (op.stage() == OperationModel.Stage.ENGAGED || op.stage() == OperationModel.Stage.BESIEGING)) {
                return refuse("warfare.mcakingdoms.company.engaged_cannot_disband",
                        "An engaged or besieging company cannot disband until battle ends.", state.revision);
            }
        }
        boolean fought = false;
        for (UUID sid : company.soldierIds()) {
            ForceModel.SoldierRecord sr = state.soldiers.remove(sid);
            if (sr != null) {
                if (sr.experiencePoints() > 0L) fought = true;
                if (sr.linkedResidentUuid() != null) state.residentLeases.remove(sr.linkedResidentUuid());
            }
            state.residentLeases.remove(sid);
        }
        // Return unspent food to non-Realms ledger (never returning raise credit cost, Section 7.6).
        if (!state.companyProviderOps.containsKey(companyId) && company.carriesNutritionUnits() > 0L) {
            LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(company.homeSettlementId());
            if (ledger != null) {
                state.ledgers.put(ledger.settlementId(), new LogisticsModel.QuartermasterLedger(
                        ledger.settlementId(), ledger.polityId(), ledger.serviceCredits(), ledger.maxServiceCredits(),
                        Math.addExact(ledger.foodReserveUnits(), company.carriesNutritionUnits()),
                        ledger.medicalStock(), ledger.buildingMaterials(), ledger.treasuryEscrow(),
                        ledger.starterGrantReceipts(), ledger.lastIncomeDay(), ledger.revision() + 1L));
            }
        }
        if (!fought) {
            state.raiseCooldownUntil.remove(company.homeSettlementId());
        }
        state.companies.remove(companyId);
        state.companyProviderOps.remove(companyId);
        return WarfareCommandService.CommandResult.success(company, state.revision + 1L);
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.Demand> demandInState(
            WarfareState state, UUID actorId, boolean operator, boolean npcCouncil, DemandRequest r, PolicyContext ctx) {
        if (!ctx.enabled() || !ctx.militaryActions() || ctx.peace().preset() == PeaceTerms.Preset.PEACEFUL) {
            return refuse("warfare.mcakingdoms.conflict.peaceful", "New demands are disabled under Peaceful warfare settings.", state.revision);
        }
        if (r == null || r.claimantPolityId() == null || r.targetPolityId() == null) {
            return refuse("warfare.mcakingdoms.polity.unknown", "Choose both polities.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, r.claimantPolityId(), AuthorityRules.Permission.PROPOSE_TERMS, null)) {
            return refuse("warfare.mcakingdoms.authority.denied", "You need diplomatic demand authority for this polity.", state.revision);
        }
        PolityModel.Polity claimant = state.polities.get(r.claimantPolityId());
        PolityModel.Polity target = state.polities.get(r.targetPolityId());
        if (claimant == null || target == null) {
            return refuse("warfare.mcakingdoms.polity.unknown", "Unknown polity.", state.revision);
        }
        long now = state.clock.simTick();
        // Find open unconsumed incident evidence between claimant and target.
        List<UUID> evidence = new ArrayList<>();
        for (DiplomacyModel.Incident inc : state.incidents.values()) {
            if (!inc.consumed() && inc.expiresTick() >= now
                    && r.claimantPolityId().equals(inc.claimantPolityId())
                    && r.targetPolityId().equals(inc.targetPolityId())) {
                evidence.add(inc.id());
                break;
            }
        }
        DiplomacyModel.WarGoal goal = r.goal() == null ? DiplomacyModel.WarGoal.CROSSING_ACCESS : r.goal();
        if (evidence.isEmpty()) {
            if (goal == DiplomacyModel.WarGoal.TERRITORIAL_CLAIM) {
                // TERRITORIAL_CLAIM without an incident costs 20 credits (SPEC-17.5).
                LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(claimant.seatSettlementId());
                if (ledger == null || ledger.serviceCredits() < CLAIM_DEMAND_CREDIT_COST) {
                    return refuse("warfare.mcakingdoms.diplomacy.claim_cost",
                            "A territorial claim demand requires 20 service credits without an existing grievance incident.", state.revision);
                }
                state.ledgers.put(ledger.settlementId(), new LogisticsModel.QuartermasterLedger(
                        ledger.settlementId(), ledger.polityId(),
                        ledger.serviceCredits() - CLAIM_DEMAND_CREDIT_COST, ledger.maxServiceCredits(),
                        ledger.foodReserveUnits(), ledger.medicalStock(), ledger.buildingMaterials(),
                        ledger.treasuryEscrow(), ledger.starterGrantReceipts(), ledger.lastIncomeDay(), ledger.revision() + 1L));
            }
            UUID incId = WarfareIds.deterministic("claim_incident:" + r.claimantPolityId() + ":" + r.targetPolityId() + ":" + now);
            DiplomacyEngine.recordIncident(state, incId, r.claimantPolityId(), r.targetPolityId(),
                    goal == DiplomacyModel.WarGoal.CROSSING_ACCESS ? DiplomacyModel.IncidentSource.DENIED_ROUTE_RIGHTS : DiplomacyModel.IncidentSource.BROKEN_GUARANTEE,
                    r.targetSettlementId() != null ? r.targetSettlementId() : target.seatSettlementId(),
                    goal.name(), 80, ctx.effectiveDemandWindowTicks() * 2L);
            evidence.add(incId);
        }
        UUID demandId = WarfareIds.deterministic("demand:" + (r.requestId() != null ? r.requestId() : UUID.randomUUID()));
        String remedy = sanitizeToken(r.reason(), goal.name());
        DiplomacyModel.Demand created = DiplomacyEngine.issueDemand(
                state, demandId, r.claimantPolityId(), r.targetPolityId(),
                evidence, goal.name(), remedy, null, ctx.effectiveDemandWindowTicks());
        return WarfareCommandService.CommandResult.success(created, state.revision + 1L);
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.War> declareInState(
            WarfareState state, UUID actorId, boolean operator, boolean npcCouncil, DeclareRequest r, PolicyContext ctx) {
        if (!ctx.enabled() || !ctx.militaryActions()) {
            return refuse("warfare.mcakingdoms.conflict.disabled", "Warfare is disabled on this server.", state.revision);
        }
        if (ctx.peace().preset() == PeaceTerms.Preset.PEACEFUL) {
            return refuse("warfare.mcakingdoms.conflict.peaceful", "New wars are disabled under Peaceful settings.", state.revision);
        }
        if (r == null || r.attackerPolityId() == null || r.defenderPolityId() == null) {
            return refuse("warfare.mcakingdoms.polity.unknown", "Missing attacker or defender polity.", state.revision);
        }
        PolityModel.Polity attacker = state.polities.get(r.attackerPolityId());
        PolityModel.Polity defender = state.polities.get(r.defenderPolityId());
        if (attacker == null || defender == null) {
            return refuse("warfare.mcakingdoms.polity.unknown", "Polity not found.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, r.attackerPolityId(), AuthorityRules.Permission.DECLARE_WAR, null)) {
            return refuse("warfare.mcakingdoms.authority.denied", "You need war declaration authority.", state.revision);
        }
        // PvP switch enforcement (NW-04).
        if (!attacker.npcRuled() && !defender.npcRuled() && !ctx.pvpAllowed()) {
            return refuse("warfare.mcakingdoms.conflict.pvp_disabled",
                    "Player-versus-player warfare is disabled by server settings (warfare_policy.allowPvpWarfare).", state.revision);
        }
        DiplomacyModel.WarGoal goal = r.goal() == null ? DiplomacyModel.WarGoal.CROSSING_ACCESS : r.goal();
        UUID targetSettlement = r.contestedSettlementId() != null ? r.contestedSettlementId() : defender.seatSettlementId();
        boolean isCapital = targetSettlement != null && targetSettlement.equals(defender.seatSettlementId());
        boolean defenderOnline = defender.npcRuled() || ctx.defenderOnlineCheck().test(defender.id());

        // Enforce unified Section 6.6 protection order through ConflictRules!
        long now = state.clock.simTick();
        boolean foundingProtected = defender.protection().offensiveProtectedAt(now);
        String truceKey = activeTruceOrWarReason(state, attacker.id(), defender.id());
        if (truceKey.isEmpty()) {
            truceKey = ctx.externalConflictVeto().apply(attacker.id(), defender.id());
        }
        ConflictRules.WarIntent intent = switch (goal) {
            case LIMITED_RAID_RESTITUTION -> ConflictRules.WarIntent.RAID;
            case PROTECTION_VASSALAGE -> ConflictRules.WarIntent.VASSALIZE;
            case CROSSING_ACCESS -> ConflictRules.WarIntent.CROSSING;
            case DEFENSE_WITHDRAWAL -> ConflictRules.WarIntent.DEFEND;
            case LIBERATION, AUTONOMY_INDEPENDENCE -> ConflictRules.WarIntent.LIBERATE;
            default -> ConflictRules.WarIntent.OCCUPY;
        };
        ConflictRules.Decision protection = ConflictRules.evaluate(new ConflictRules.ProtectionInput(
                ctx.enabled(), ctx.militaryActions(), ctx.peace().preset() == PeaceTerms.Preset.PEACEFUL,
                foundingProtected, Math.max(0L, defender.protection().immuneUntilTick() - now),
                truceKey, truceKey.isEmpty() ? "" : "An active war or truce already governs these polities.",
                isCapital, ctx.peace().protectCapitals(), ctx.peace().allowCapitalTransfer(),
                !defender.npcRuled(), defenderOnline, ctx.requireDefenderOnline(),
                ctx.peace().allowOfflineLoss(), false, "", "", intent));
        if (!protection.allowed()) {
            return refuse(protection.reasonKey(), protection.fallbackMessage(), state.revision);
        }

        // Demand required unless defending, liberation, or autonomy (SPEC-17.5).
        boolean exemptFromDemand = goal == DiplomacyModel.WarGoal.DEFENSE_WITHDRAWAL
                || goal == DiplomacyModel.WarGoal.LIBERATION
                || goal == DiplomacyModel.WarGoal.AUTONOMY_INDEPENDENCE;
        if (!exemptFromDemand && r.demandId() == null) {
            return refuse("warfare.mcakingdoms.diplomacy.demand_required",
                    "Issue a diplomatic demand before declaring an offensive war.", state.revision);
        }
        if (r.demandId() != null) {
            DiplomacyModel.Demand d = state.demands.get(r.demandId());
            if (d == null || (d.state() != DiplomacyModel.DemandState.REJECTED
                    && d.state() != DiplomacyModel.DemandState.EXPIRED
                    && !(d.state() == DiplomacyModel.DemandState.OPEN && now >= d.deadlineTick()))) {
                return refuse("warfare.mcakingdoms.diplomacy.demand_window_open",
                        "Wait for the demand to be rejected or expire before declaring war.", state.revision);
            }
        }
        boolean allowsTerritorial = goal == DiplomacyModel.WarGoal.TERRITORIAL_CLAIM
                && ctx.peace().annexation() != PeaceTerms.AnnexationMode.NEVER;
        UUID targetNode = r.contestedNodeId() != null ? r.contestedNodeId() : RouteSeeder.settlementNodeId(targetSettlement);
        long activeTicks = Math.max(1L, ctx.warDurationDays()) * WarfareClock.TICKS_PER_DAY;
        UUID warId = WarfareIds.deterministic("war:" + (r.requestId() != null ? r.requestId() : UUID.randomUUID()));
        DiplomacyModel.War war;
        try {
            war = DiplomacyEngine.declareWar(
                    state, warId, r.demandId(), goal, attacker.id(), defender.id(),
                    Set.of(), Set.of(), targetNode, targetSettlement,
                    allowsTerritorial ? Set.of(targetSettlement) : Set.of(),
                    allowsTerritorial, Math.max(1_200L, ctx.noticeTicks()), activeTicks, false);
        } catch (IllegalArgumentException ex) {
            return refuse(ex.getMessage(), "Could not declare war: " + ex.getMessage(), state.revision);
        }
        long cd = ctx.effectiveNpcWarCooldownTicks();
        if (cd > 0L) {
            state.warCooldownUntil.put(attacker.id(), Math.addExact(now, cd));
        }
        return WarfareCommandService.CommandResult.success(war, state.revision + 1L);
    }

    public static WarfareCommandService.CommandResult<OperationModel.Operation> launchInState(
            WarfareState state, UUID actorId, boolean operator, boolean npcCouncil, LaunchRequest r, PolicyContext ctx) {
        if (!ctx.enabled() || !ctx.militaryActions()) {
            return refuse("warfare.mcakingdoms.native.disabled", "Native warfare is disabled.", state.revision);
        }
        if (r == null || r.warId() == null || r.polityId() == null || r.companyIds() == null || r.companyIds().isEmpty()) {
            return refuse("warfare.mcakingdoms.operation.invalid", "Select an active war and at least one ready company.", state.revision);
        }
        DiplomacyModel.War war = state.wars.get(r.warId());
        if (war == null || war.phase() != DiplomacyModel.WarPhase.ACTIVE) {
            return refuse("warfare.mcakingdoms.operation.war_not_active",
                    "Operations can only launch while a war is in its ACTIVE phase.", state.revision);
        }
        if (!war.isAttackerSide(r.polityId()) && !war.isDefenderSide(r.polityId())) {
            return refuse("warfare.mcakingdoms.operation.not_belligerent", "Your polity is not part of this war.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, r.polityId(), AuthorityRules.Permission.SET_FRONT, null)) {
            return refuse("warfare.mcakingdoms.authority.denied", "You need command authority to launch operations.", state.revision);
        }
        UUID fromSettlement = null;
        int totalFit = 0;
        for (UUID cid : r.companyIds()) {
            ForceModel.Company c = state.companies.get(cid);
            if (c == null || !r.polityId().equals(c.polityId())) {
                return refuse("warfare.mcakingdoms.supply.unknown_company", "Selected company does not belong to your polity.", state.revision);
            }
            if (c.assignedOperationId() != null) {
                return refuse("warfare.mcakingdoms.operation.company_busy", "Company " + c.name() + " is already on an operation.", state.revision);
            }
            if (fromSettlement == null) fromSettlement = c.homeSettlementId();
            for (UUID sid : c.soldierIds()) {
                var sr = state.soldiers.get(sid);
                if (sr != null && sr.fitForDuty()) totalFit++;
            }
        }
        if (totalFit <= 0 || fromSettlement == null) {
            return refuse("warfare.mcakingdoms.supply.no_fit_personnel", "Selected companies have no fit soldiers.", state.revision);
        }
        UUID targetSettlement = r.targetSettlementId() != null ? r.targetSettlementId() : war.contestedSettlementId();
        if (targetSettlement == null) {
            UUID enemyPolity = war.isAttackerSide(r.polityId()) ? war.primaryDefenderId() : war.primaryAttackerId();
            PolityModel.Polity ep = state.polities.get(enemyPolity);
            targetSettlement = ep == null ? null : ep.seatSettlementId();
        }
        if (targetSettlement == null || !state.settlements.containsKey(targetSettlement)) {
            return refuse("warfare.mcakingdoms.settlement.unknown", "No target settlement found for this operation.", state.revision);
        }
        RouteSeeder.TravelPlan plan = RouteSeeder.planTravel(state, r.polityId(), fromSettlement, targetSettlement);
        if (!plan.reachable()) {
            return refuse("warfare.mcakingdoms.route.unreachable", "Target settlement is not reachable in this dimension.", state.revision);
        }

        // Check food for travel + 2 extra days (SPEC-17.6 #1).
        if (ctx.nutritionPerSoldierDay() > 0) {
            long travelDays = Math.max(1L, (long) Math.ceil((double) plan.travelTicks() / WarfareClock.TICKS_PER_DAY));
            long requiredFood = (travelDays + 2L) * totalFit * ctx.nutritionPerSoldierDay();
            long carried = 0L;
            for (UUID cid : r.companyIds()) carried += state.companies.get(cid).carriesNutritionUnits();
            if (carried < requiredFood) {
                long shortfall = requiredFood - carried;
                LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(fromSettlement);
                if (ledger != null && ledger.foodReserveUnits() >= shortfall) {
                    state.ledgers.put(fromSettlement, new LogisticsModel.QuartermasterLedger(
                            ledger.settlementId(), ledger.polityId(), ledger.serviceCredits(), ledger.maxServiceCredits(),
                            ledger.foodReserveUnits() - shortfall, ledger.medicalStock(), ledger.buildingMaterials(),
                            ledger.treasuryEscrow(), ledger.starterGrantReceipts(), ledger.lastIncomeDay(), ledger.revision() + 1L));
                    UUID firstCid = r.companyIds().iterator().next();
                    ForceModel.Company fc = state.companies.get(firstCid);
                    state.companies.put(firstCid, fc.withSupplyAndOrder(fc.carriesNutritionUnits() + shortfall, fc.order(), fc.currentNodeId()));
                } else {
                    return refuse("warfare.mcakingdoms.operation.insufficient_food",
                            "Bring " + shortfall + " more food for travel and two days in the field.", state.revision);
                }
            }
        }

        long now = state.clock.simTick();
        UUID opId = WarfareIds.deterministic("operation:" + (r.requestId() != null ? r.requestId() : UUID.randomUUID()));
        OperationModel.Operation op = new OperationModel.Operation(
                opId, war.id(), r.polityId(), r.companyIds(),
                plan.fromNode(), plan.toNode(), plan.path(),
                now, Math.addExact(now, plan.travelTicks()),
                OperationModel.Stage.OUTBOUND, null, null, 1L);
        state.operations.put(opId, op);
        for (UUID cid : r.companyIds()) {
            ForceModel.Company c = state.companies.get(cid);
            state.companies.put(cid, new ForceModel.Company(
                    c.id(), c.polityId(), c.homeSettlementId(), c.name(),
                    c.commanderId(), c.deputySoldierId(), c.squadIds(), c.soldierIds(),
                    opId, plan.fromNode(), ForceModel.SoldierOrder.ASSAULT_OBJECTIVE, c.formation(),
                    c.carriesNutritionUnits(), c.revision() + 1L));
        }
        return WarfareCommandService.CommandResult.success(op, state.revision + 1L);
    }

    public static WarfareCommandService.CommandResult<OperationModel.Operation> recallInState(
            WarfareState state, UUID actorId, boolean operator, boolean npcCouncil, UUID operationId) {
        OperationModel.Operation op = operationId == null ? null : state.operations.get(operationId);
        if (op == null || !op.isActive()) {
            return refuse("warfare.mcakingdoms.operation.not_active", "Operation is not active.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, op.polityId(), AuthorityRules.Permission.SET_FRONT, null)) {
            return refuse("warfare.mcakingdoms.authority.denied", "You lack authority to recall this operation.", state.revision);
        }
        if (op.stage() == OperationModel.Stage.ENGAGED) {
            return refuse("warfare.mcakingdoms.operation.engaged_cannot_recall", "Wait for the current engagement to conclude before recalling.", state.revision);
        }
        if (op.siegeId() != null) {
            SiegeModel.SiegeRecord sr = state.sieges.get(op.siegeId());
            if (sr != null && !sr.concluded()) {
                state.sieges.put(sr.siegeId(), sr.concludeLift("warfare.mcakingdoms.siege.recalled"));
            }
        }
        long now = state.clock.simTick();
        long travelBack = Math.max(200L, Math.min(op.arriveTick() - op.departTick(), Math.max(200L, now - op.departTick())));
        OperationModel.Operation recalled = op.beginReturn(now, travelBack, true);
        state.operations.put(operationId, recalled);
        return WarfareCommandService.CommandResult.success(recalled, state.revision + 1L);
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.TreatyOffer> proposeInState(
            WarfareState state, UUID actorId, boolean operator, boolean npcCouncil, TermsRequest r, PolicyContext ctx) {
        if (r == null || r.warId() == null || r.proposerPolityId() == null) {
            return refuse("warfare.mcakingdoms.diplomacy.war_closed", "Select an active war.", state.revision);
        }
        DiplomacyModel.War war = state.wars.get(r.warId());
        if (war == null || war.phase() == DiplomacyModel.WarPhase.CLOSED || war.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE) {
            return refuse("warfare.mcakingdoms.diplomacy.war_closed", "This war has already ended.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, r.proposerPolityId(), AuthorityRules.Permission.RATIFY_PEACE, null)) {
            return refuse("warfare.mcakingdoms.authority.denied", "You need treaty authority.", state.revision);
        }
        Set<DiplomacyModel.OfferClause> clauses = (r.clauses() == null || r.clauses().isEmpty())
                ? Set.of(DiplomacyModel.OfferClause.WHITE_PEACE) : r.clauses();
        if (clauses.contains(DiplomacyModel.OfferClause.ELIGIBLE_CESSION)) {
            if (ctx.peace().annexation() == PeaceTerms.AnnexationMode.NEVER) {
                return refuse("warfare.mcakingdoms.diplomacy.annexation_disabled", "Annexation is disabled by server rules.", state.revision);
            }
            PolityModel.Polity def = state.polities.get(war.primaryDefenderId());
            boolean isCapital = def != null && Objects.equals(war.contestedSettlementId(), def.seatSettlementId());
            if (isCapital && (ctx.peace().protectCapitals() || !ctx.peace().allowCapitalTransfer())) {
                return refuse("warfare.mcakingdoms.conflict.capital_protected", "Capital transfer is prohibited by server settings.", state.revision);
            }
        }
        UUID recipient = r.proposerPolityId().equals(war.primaryAttackerId()) ? war.primaryDefenderId() : war.primaryAttackerId();
        UUID offerId = WarfareIds.deterministic("treaty:" + (r.requestId() != null ? r.requestId() : UUID.randomUUID()));
        try {
            DiplomacyModel.TreatyOffer offer = DiplomacyEngine.proposeTreaty(
                    state, offerId, war.id(), r.proposerPolityId(), recipient,
                    clauses, r.summary() == null || r.summary().isBlank() ? "Peace terms" : r.summary(),
                    Math.max(0, r.tollCap()), ctx.peace().truceTicks(), Math.max(0L, r.reparations()),
                    ctx.peace().ceasefireTicks());
            return WarfareCommandService.CommandResult.success(offer, state.revision + 1L);
        } catch (IllegalArgumentException ex) {
            return refuse(ex.getMessage(), ex.getMessage(), state.revision);
        }
    }

    public static WarfareCommandService.CommandResult<DiplomacyModel.War> answerInState(
            WarfareState state, UUID actorId, boolean operator, boolean npcCouncil, UUID offerId, boolean accept, PolicyContext ctx) {
        DiplomacyModel.TreatyOffer offer = offerId == null ? null : state.treaties.get(offerId);
        if (offer == null || offer.active() || offer.rejected()) {
            return refuse("warfare.mcakingdoms.diplomacy.treaty_unavailable", "Treaty offer is no longer open.", state.revision);
        }
        long now = state.clock.simTick();
        DiplomacyModel.War openWar = state.wars.get(offer.warId());
        if (openWar == null
                || (openWar.phase() != DiplomacyModel.WarPhase.NOTICE
                && openWar.phase() != DiplomacyModel.WarPhase.ACTIVE
                && openWar.phase() != DiplomacyModel.WarPhase.CEASEFIRE)) {
            return refuse("warfare.mcakingdoms.diplomacy.war_closed", "This war is no longer open for treaty ratification.", state.revision);
        }
        if (accept && now >= offer.expiresTick()) {
            state.treaties.put(offerId, new DiplomacyModel.TreatyOffer(
                    offer.id(), offer.warId(), offer.version(), offer.proposerPolityId(), offer.recipientPolityId(),
                    offer.clauses(), offer.summaryTerms(), offer.tollCap(), offer.ceasefireTicks(),
                    offer.reparationsAmount(), offer.signedByPolityIds(), offer.requiredSignatoryPolities(),
                    false, true, offer.expiresTick()));
            return refuse("warfare.mcakingdoms.diplomacy.treaty_expired", "This treaty offer has expired.", state.revision);
        }
        if (!npcCouncil && !hasAuthority(state, actorId, operator, offer.recipientPolityId(), AuthorityRules.Permission.RATIFY_PEACE, null)) {
            return refuse("warfare.mcakingdoms.authority.denied", "You need treaty authority for the receiving polity.", state.revision);
        }
        if (!accept) {
            state.treaties.put(offerId, new DiplomacyModel.TreatyOffer(
                    offer.id(), offer.warId(), offer.version(), offer.proposerPolityId(), offer.recipientPolityId(),
                    offer.clauses(), offer.summaryTerms(), offer.tollCap(), offer.ceasefireTicks(),
                    offer.reparationsAmount(), offer.signedByPolityIds(), offer.requiredSignatoryPolities(),
                    false, true, offer.expiresTick()));
            return WarfareCommandService.CommandResult.success(openWar, state.revision + 1L);
        }
        DiplomacyModel.TreatyOffer signed = offer.sign(offer.recipientPolityId());
        state.treaties.put(offerId, signed);
        DiplomacyModel.War ended = DiplomacyEngine.applySignedTreaty(state, offerId);
        // Apply territorial cession cleanly through PeaceTerms.tryCedeSettlement so memberSettlementIds stay consistent.
        if (signed.clauses().contains(DiplomacyModel.OfferClause.ELIGIBLE_CESSION)
                && ended.contestedSettlementId() != null
                && state.settlements.containsKey(ended.contestedSettlementId())) {
            PolityModel.SettlementMilitaryProfile prof = state.settlements.get(ended.contestedSettlementId());
            UUID loserId = prof.sovereignPolityId();
            UUID winnerId = loserId.equals(ended.primaryDefenderId()) ? ended.primaryAttackerId() : ended.primaryDefenderId();
            PeaceTerms.PolicyParams treatyPolicy = new PeaceTerms.PolicyParams(
                    ctx.peace().preset(), ctx.peace().ceasefireTicks(), ctx.peace().truceTicks(),
                    ctx.peace().occupationDays(),
                    ctx.peace().annexation() == PeaceTerms.AnnexationMode.NEVER ? PeaceTerms.AnnexationMode.NEVER : PeaceTerms.AnnexationMode.TREATY,
                    ctx.peace().protectCapitals(), ctx.peace().allowCapitalTransfer(), true, ctx.peace().casualtyRule());
            PeaceTerms.tryCedeSettlement(state, ended.contestedSettlementId(), winnerId, loserId, treatyPolicy);
        }
        // Recall any active operations for this war cleanly and lift their sieges (SPEC-17.7).
        for (UUID opId : new ArrayList<>(state.operations.keySet())) {
            OperationModel.Operation op = state.operations.get(opId);
            if (op != null && op.isActive() && ended.id().equals(op.warId())
                    && op.stage() != OperationModel.Stage.RETURNING && op.stage() != OperationModel.Stage.RECALLED) {
                if (op.siegeId() != null) {
                    SiegeModel.SiegeRecord sr = state.sieges.get(op.siegeId());
                    if (sr != null && !sr.concluded()) {
                        state.sieges.put(sr.siegeId(), sr.concludeLift("warfare.mcakingdoms.siege.lifted_by_peace"));
                    }
                }
                state.operations.put(opId, op.beginReturn(now, 400L, true));
            }
        }
        return WarfareCommandService.CommandResult.success(ended, state.revision + 1L);
    }

    // ---- Package 2C: NPC Council Execution wired to WarDirector (SPEC-17.8 / NW-07) ----

    /**
     * Executes one NPC polity's {@link UtilityPlanner.PlannerTrace} decision through {@link WarDirector}'s
     * exact rules, enforcing 3-cycle lead, verified food >= 8 days, >= 8 adults, maxConcurrentNpcWars,
     * Witnessed 3-day linked-player rule, and never touching player-owned resources.
     */
    public static boolean executeNpcCouncilDecision(
            WarfareState state,
            UUID polityId,
            UtilityPlanner.PlannerTrace trace,
            PolicyContext ctx) {
        if (state == null || polityId == null || trace == null) return false;
        PolityModel.Polity polity = state.polities.get(polityId);
        if (polity == null || !polity.npcRuled()) return false;
        long now = state.clock.simTick();

        // Also answer pending treaty offers addressed to this NPC polity!
        if (!state.treaties.isEmpty()) {
            UUID acceptOfferId = null;
            for (DiplomacyModel.TreatyOffer offer : state.treaties.values()) {
                if (!offer.active() && !offer.rejected() && polityId.equals(offer.recipientPolityId())) {
                    DiplomacyModel.War war = state.wars.get(offer.warId());
                    if (war != null) {
                        int myExh = war.isAttackerSide(polityId)
                                ? war.exhaustion().attackerExhaustion()
                                : war.exhaustion().defenderExhaustion();
                        if (war.phase() == DiplomacyModel.WarPhase.CEASEFIRE
                                || myExh >= 50
                                || offer.clauses().contains(DiplomacyModel.OfferClause.WHITE_PEACE)) {
                            acceptOfferId = offer.id();
                            break;
                        }
                    }
                }
            }
            if (acceptOfferId != null && answerInState(state, polity.leaderId(), false, true, acceptOfferId, true, ctx).ok()) {
                return true;
            }
        }

        // If this NPC polity is already in an ACTIVE war with an idle company, launch an operation or raise one!
        if (!state.wars.isEmpty()) {
            DiplomacyModel.War activeWar = null;
            ForceModel.Company idleCompany = null;
            for (DiplomacyModel.War war : state.wars.values()) {
                if (war.phase() != DiplomacyModel.WarPhase.ACTIVE) continue;
                if (!war.primaryAttackerId().equals(polityId) && !war.primaryDefenderId().equals(polityId)) continue;
                boolean hasActiveOp = false;
                for (OperationModel.Operation op : state.operations.values()) {
                    if (op.isActive() && war.id().equals(op.warId()) && polityId.equals(op.polityId())) {
                        hasActiveOp = true;
                        break;
                    }
                }
                if (!hasActiveOp) {
                    activeWar = war;
                    for (ForceModel.Company c : state.companies.values()) {
                        if (polityId.equals(c.polityId()) && c.assignedOperationId() == null) {
                            idleCompany = c;
                            break;
                        }
                    }
                    break;
                }
            }
            if (activeWar != null) {
                if (idleCompany != null) {
                    var launched = launchInState(state, polity.leaderId(), false, true,
                            new LaunchRequest(UUID.randomUUID(), activeWar.id(), polityId, Set.of(idleCompany.id()), activeWar.contestedSettlementId()), ctx);
                    if (launched.ok()) return true;
                } else if (tryRaiseForNpc(state, polity, ctx)) {
                    return true;
                }
            }
        }

        return switch (trace.chosenAction()) {
            case STAY_PEACE -> false;
            case INVEST -> {
                for (ForceModel.Company c : state.companies.values()) {
                    if (!polityId.equals(c.polityId())) continue;
                    boolean bumped = false;
                    for (UUID sid : c.soldierIds()) {
                        ForceModel.SoldierRecord sr = state.soldiers.get(sid);
                        if (sr != null && sr.fitForDuty() && sr.readiness() < 95) {
                            state.soldiers.put(sid, sr.withStatusAndMetrics(
                                    sr.status(), sr.readiness() + 5, sr.cohesion(), sr.fatigue(), sr.morale(), sr.healthRatio(), null));
                            bumped = true;
                        }
                    }
                    if (bumped) yield true;
                }
                yield false;
            }
            case DEMOBILIZE -> {
                int count = 0;
                ForceModel.Company leastReady = null;
                for (ForceModel.Company c : state.companies.values()) {
                    if (!polityId.equals(c.polityId()) || c.assignedOperationId() != null) continue;
                    count++;
                    if (leastReady == null || c.carriesNutritionUnits() < leastReady.carriesNutritionUnits()) {
                        leastReady = c;
                    }
                }
                yield count > 1 && leastReady != null
                        && disbandInState(state, polity.leaderId(), false, true, leastReady.id()).ok();
            }
            case WITHDRAW, SURRENDER -> {
                UUID recallOpId = null;
                for (OperationModel.Operation op : state.operations.values()) {
                    if (op.isActive() && polityId.equals(op.polityId()) && op.stage() == OperationModel.Stage.OUTBOUND) {
                        recallOpId = op.id();
                        break;
                    }
                }
                if (recallOpId != null && recallInState(state, polity.leaderId(), false, true, recallOpId).ok()) {
                    yield true;
                }
                UUID peaceWarId = null;
                for (DiplomacyModel.War war : state.wars.values()) {
                    if ((war.phase() == DiplomacyModel.WarPhase.ACTIVE || war.phase() == DiplomacyModel.WarPhase.CEASEFIRE)
                            && (war.primaryAttackerId().equals(polityId) || war.primaryDefenderId().equals(polityId))) {
                        boolean alreadyOffered = false;
                        for (DiplomacyModel.TreatyOffer t : state.treaties.values()) {
                            if (war.id().equals(t.warId()) && !t.active() && !t.rejected() && polityId.equals(t.proposerPolityId())) {
                                alreadyOffered = true;
                                break;
                            }
                        }
                        if (!alreadyOffered) {
                            peaceWarId = war.id();
                            break;
                        }
                    }
                }
                if (peaceWarId != null) {
                    var offer = proposeInState(state, polity.leaderId(), false, true,
                            new TermsRequest(UUID.randomUUID(), peaceWarId, polityId,
                                    Set.of(DiplomacyModel.OfferClause.WHITE_PEACE, DiplomacyModel.OfferClause.SAFE_RETURN),
                                    "Council peace proposal", 0, 0L), ctx);
                    if (offer.ok()) yield true;
                }
                yield false;
            }
            case MEDIATE -> {
                UUID mediateDemandId = null;
                for (DiplomacyModel.Demand d : state.demands.values()) {
                    if (d.state() == DiplomacyModel.DemandState.OPEN
                            && !polityId.equals(d.claimantPolityId()) && !polityId.equals(d.targetPolityId())) {
                        mediateDemandId = d.id();
                        break;
                    }
                }
                if (mediateDemandId != null) {
                    DiplomacyEngine.settleDemandPeacefully(state, mediateDemandId, null, true, 0);
                    yield true;
                }
                yield false;
            }
            case GUARANTEE, ALLIANCE -> {
                UUID partner = trace.targetPolityId();
                if (partner != null && state.polities.containsKey(partner) && !partner.equals(polityId)) {
                    try {
                        CoalitionEngine.formPact(state, WarfareIds.deterministic("npc_pact:" + polityId + ":" + partner + ":" + now),
                                trace.chosenAction() == UtilityPlanner.ActionKind.GUARANTEE
                                        ? CoalitionEngine.PactKind.GUARANTEE : CoalitionEngine.PactKind.DEFENSE_PACT,
                                polityId, partner, Set.of(polityId, partner), 30L * WarfareClock.TICKS_PER_DAY);
                        yield true;
                    } catch (IllegalArgumentException ignored) { }
                }
                yield false;
            }
            case RECONSTRUCT -> {
                AftermathModel.ReconstructionTask targetTask = null;
                for (AftermathModel.ReconstructionTask t : state.reconstructions.values()) {
                    if (!t.completed() && polity.memberSettlementIds().contains(t.settlementId())) {
                        targetTask = t;
                        break;
                    }
                }
                if (targetTask != null) {
                    AftermathService.deliverReconstructionMaterials(
                            state, targetTask.taskId(), targetTask.settlementId(), targetTask.warId(),
                            targetTask.structureTag(), targetTask.materialsRequired(), 10);
                    yield true;
                }
                yield false;
            }
            case RELIEF, RESUPPLY -> {
                ForceModel.Company resupplyCompany = null;
                LogisticsModel.QuartermasterLedger resupplyLedger = null;
                for (ForceModel.Company c : state.companies.values()) {
                    if (!polityId.equals(c.polityId()) || c.carriesNutritionUnits() >= 72L) continue;
                    LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(c.homeSettlementId());
                    if (ledger != null && ledger.foodReserveUnits() >= 24L) {
                        resupplyCompany = c;
                        resupplyLedger = ledger;
                        break;
                    }
                }
                if (resupplyCompany != null && resupplyLedger != null) {
                    long send = Math.min(48L, resupplyLedger.foodReserveUnits());
                    state.ledgers.put(resupplyLedger.settlementId(), new LogisticsModel.QuartermasterLedger(
                            resupplyLedger.settlementId(), resupplyLedger.polityId(), resupplyLedger.serviceCredits(), resupplyLedger.maxServiceCredits(),
                            resupplyLedger.foodReserveUnits() - send, resupplyLedger.medicalStock(), resupplyLedger.buildingMaterials(),
                            resupplyLedger.treasuryEscrow(), resupplyLedger.starterGrantReceipts(), resupplyLedger.lastIncomeDay(), resupplyLedger.revision() + 1L));
                    state.companies.put(resupplyCompany.id(), resupplyCompany.withSupplyAndOrder(
                            resupplyCompany.carriesNutritionUnits() + send, resupplyCompany.order(), resupplyCompany.currentNodeId()));
                    yield true;
                }
                yield false;
            }
            case DEFEND -> {
                // Recall outbound company or ensure home garrison company exists.
                UUID recallOpId = null;
                for (OperationModel.Operation op : state.operations.values()) {
                    if (op.isActive() && polityId.equals(op.polityId()) && op.stage() == OperationModel.Stage.OUTBOUND) {
                        recallOpId = op.id();
                        break;
                    }
                }
                if (recallOpId != null && recallInState(state, polity.leaderId(), false, true, recallOpId).ok()) {
                    yield true;
                }
                yield tryRaiseForNpc(state, polity, ctx);
            }
            case DEMAND, CAMPAIGN -> executeNpcOffensiveStep(state, polity, trace, ctx);
        };
    }

    private static boolean executeNpcOffensiveStep(
            WarfareState state,
            PolityModel.Polity polity,
            UtilityPlanner.PlannerTrace trace,
            PolicyContext ctx) {
        if (!ctx.autonomousNpcWars() || ctx.peace().preset() == PeaceTerms.Preset.PEACEFUL) return false;
        // Require 3 consecutive favorable councils (SPEC-17.8).
        if (trace.consecutiveOffensiveLead() < 3) return false;
        UUID targetId = trace.targetPolityId();
        if (targetId == null || !state.polities.containsKey(targetId) || targetId.equals(polity.id())) return false;
        // Witnessed preset: NPC wars only when a player linked to either power was active in the last 3 real days (SPEC-17.9).
        if (ctx.peace().preset() == PeaceTerms.Preset.WITNESSED
                && !ctx.witnessedLinkActiveCheck().test(polity.id())
                && !ctx.witnessedLinkActiveCheck().test(targetId)) {
            return false;
        }
        long now = state.clock.simTick();
        // Expired war cooldown
        if (now < state.warCooldownUntil.getOrDefault(polity.id(), 0L)) return false;
        // No active offensive war already
        boolean alreadyOffensive = state.wars.values().stream()
                .anyMatch(w -> w.phase() != DiplomacyModel.WarPhase.CLOSED && polity.id().equals(w.primaryAttackerId()));
        if (alreadyOffensive) return false;
        // Under maxConcurrentNpcWars
        long npcWars = state.wars.values().stream()
                .filter(w -> w.phase() != DiplomacyModel.WarPhase.CLOSED)
                .filter(w -> {
                    PolityModel.Polity att = state.polities.get(w.primaryAttackerId());
                    return att != null && att.npcRuled();
                }).count();
        if (npcWars >= ctx.maxConcurrentNpcWars()) return false;
        // Verified census >= 8 adults and verified food >= 8 days (never attack with unknown food, NW-09!).
        PolityModel.SettlementMilitaryProfile seat = state.settlements.get(polity.seatSettlementId());
        if (seat == null || !seat.census().verified() || seat.census().adults() < 8) return false;
        long verifiedFood = verifiedAvailableFood(state, seat);
        long eightDaysFood = (long) Math.max(4, Math.min(8, seat.census().adults() - ctx.civilianFloorReserve()))
                * 8L * Math.max(1, ctx.nutritionPerSoldierDay());
        if (verifiedFood < eightDaysFood) return false;

        // One step per council turn: raise if needed -> demand -> declare -> launch (SPEC-17.8).
        boolean hasCompany = state.companies.values().stream().anyMatch(c -> polity.id().equals(c.polityId()));
        if (!hasCompany) {
            return tryRaiseForNpc(state, polity, ctx);
        }
        DiplomacyModel.Demand existingDemand = state.demands.values().stream()
                .filter(d -> polity.id().equals(d.claimantPolityId()) && targetId.equals(d.targetPolityId()))
                .filter(d -> d.state() == DiplomacyModel.DemandState.OPEN
                        || d.state() == DiplomacyModel.DemandState.REJECTED
                        || d.state() == DiplomacyModel.DemandState.EXPIRED)
                .findFirst().orElse(null);
        DiplomacyModel.WarGoal goal = chooseNpcGoal(ctx.peace().preset());
        PolityModel.Polity target = state.polities.get(targetId);
        if (existingDemand == null) {
            return demandInState(state, polity.leaderId(), false, true,
                    new DemandRequest(UUID.randomUUID(), polity.id(), targetId, goal,
                            target.seatSettlementId(), "Council demand"), ctx).ok();
        }
        if (existingDemand.state() == DiplomacyModel.DemandState.REJECTED
                || existingDemand.state() == DiplomacyModel.DemandState.EXPIRED
                || now >= existingDemand.deadlineTick()) {
            return declareInState(state, polity.leaderId(), false, true,
                    new DeclareRequest(UUID.randomUUID(), polity.id(), targetId, existingDemand.id(),
                            goal, target.seatSettlementId(), null), ctx).ok();
        }
        return false;
    }

    private static boolean tryRaiseForNpc(WarfareState state, PolityModel.Polity polity, PolicyContext ctx) {
        PolityModel.SettlementMilitaryProfile seat = state.settlements.get(polity.seatSettlementId());
        if (seat == null || !seat.census().verified() || !polity.id().equals(seat.sovereignPolityId())) return false;
        if (ctx.realmsManagedSettlement().test(polity.seatSettlementId())) {
            if (!ctx.realmsUsesLegacyArmies()) {
                ctx.pendingRealmNpcRaiseSettlements().add(polity.seatSettlementId());
            }
            return false;
        }
        int spare = Math.max(0, seat.census().adults() - ctx.civilianFloorReserve());
        int want = Math.min(ctx.maxCompanySize(), Math.min(8, spare));
        if (want < MIN_COMPANY_SIZE) return false;
        return raiseInState(state, polity.leaderId(), false, true,
                new RaiseRequest(UUID.randomUUID(), polity.seatSettlementId(), want, polity.displayName() + " Guard", false),
                ctx, null).ok();
    }

    /** Executes queued NPC company raises on Living Realms settlements through the full 4-step RealmForceAdapter saga. */
    public static int executePendingRealmNpcRaises(MinecraftServer server, PolicyContext ctx) {
        if (server == null || ctx == null || ctx.realmsUsesLegacyArmies() || ctx.pendingRealmNpcRaiseSettlements().isEmpty()) {
            return 0;
        }
        WarfareStateData data = WarfareStateData.get(server);
        if (!data.writable()) return 0;
        RealmForceAdapter adapter = RealmForceAdapter.Holder.get();
        int raisedCount = 0;
        for (UUID sid : new ArrayList<>(ctx.pendingRealmNpcRaiseSettlements())) {
            if (!adapter.managesSettlement(server, sid)) continue;
            WarfareState cur = data.current();
            PolityModel.SettlementMilitaryProfile seat = cur.settlements.get(sid);
            if (seat == null || !seat.census().verified()) continue;
            PolityModel.Polity polity = cur.polities.get(seat.sovereignPolityId());
            if (polity == null || !polity.npcRuled()) continue;
            int spare = Math.max(0, seat.census().adults() - ctx.civilianFloorReserve());
            int want = Math.min(ctx.maxCompanySize(), Math.min(8, spare));
            if (want < MIN_COMPANY_SIZE) continue;

            var quote = adapter.quote(server, sid, want, 3, ctx.raiseCostPerSoldier());
            if (!quote.available()) continue;
            UUID opId = UUID.randomUUID();
            var reservation = adapter.reserve(server, opId, quote);
            if (!reservation.ok()) continue;

            WarfareState next = data.snapshot();
            var res = raiseInState(next, polity.leaderId(), false, true,
                    new RaiseRequest(opId, sid, want, polity.displayName() + " Guard", false), ctx, reservation);
            if (!res.ok()) {
                adapter.release(server, opId, "npc_warfare_refused");
                continue;
            }
            next.revision = Math.addExact(next.revision, 1L);
            if (!data.commit(server, next)) {
                adapter.release(server, opId, "npc_warfare_commit_failed");
                continue;
            }
            adapter.commit(server, opId);
            raisedCount++;
        }
        ctx.pendingRealmNpcRaiseSettlements().clear();
        return raisedCount;
    }

    private static DiplomacyModel.WarGoal chooseNpcGoal(PeaceTerms.Preset preset) {
        return switch (preset) {
            case FRONTIER -> DiplomacyModel.WarGoal.TERRITORIAL_CLAIM;
            case WITNESSED -> DiplomacyModel.WarGoal.CROSSING_ACCESS;
            default -> DiplomacyModel.WarGoal.LIMITED_RAID_RESTITUTION;
        };
    }

    /** Returns verified food available (ledger + verified civic stock; never trusts loaded_scan_food_unknown). */
    public static long verifiedAvailableFood(WarfareState state, PolityModel.SettlementMilitaryProfile seat) {
        if (seat == null) return 0L;
        LogisticsModel.QuartermasterLedger ledger = state.ledgers.get(seat.settlementId());
        long ledgerFood = ledger == null ? 0L : ledger.foodReserveUnits();
        long censusFood = "loaded_scan_food_unknown".equals(seat.census().sourceTag()) ? 0L : seat.census().foodUnits();
        return Math.max(ledgerFood, censusFood);
    }

    /** Combined domain simulation step invoked by {@link WarfareScheduler} and unit tests. */
    public static boolean step(WarfareState state, PolicyContext ctx) {
        boolean changed = false;
        changed |= OperationService.stepDailyEconomy(state, ctx.nutritionPerSoldierDay(), ctx.realmsManagedSettlement());
        changed |= OperationService.stepOperations(state, ctx.peace(), ctx.maxBattleEntitiesPerSide());
        changed |= CareerService.expireDueContractsInState(state);
        return changed;
    }

    // ---- Internal helpers ----

    private static boolean hasAuthority(
            WarfareState state, UUID actorId, boolean operator, UUID polityId,
            AuthorityRules.Permission perm, UUID settlementId) {
        if (operator) return true;
        if (actorId == null || polityId == null) return false;
        PolityModel.Polity polity = state.polities.get(polityId);
        if (polity != null && actorId.equals(polity.leaderId())) return true;
        return AuthorityRules.evaluate(new AuthorityRules.AuthorityRequest(
                actorId, polityId, settlementId, null, perm, 0L, true, false, false),
                state.grantsOfActor(actorId), true, false, false,
                state.clock.simTick(), state.revision, "").allowed();
    }

    private static String activeTruceOrWarReason(WarfareState state, UUID polityA, UUID polityB) {
        long now = state.clock.simTick();
        for (DiplomacyModel.War w : state.wars.values()) {
            boolean samePair = (w.isAttackerSide(polityA) && w.isDefenderSide(polityB))
                    || (w.isAttackerSide(polityB) && w.isDefenderSide(polityA));
            if (!samePair) continue;
            if (w.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE && now < w.recoveryUntilTick()) {
                return "warfare.mcakingdoms.conflict.truce_active";
            }
            if (w.phase() != DiplomacyModel.WarPhase.CLOSED) {
                return "warfare.mcakingdoms.diplomacy.duplicate_war";
            }
        }
        return "";
    }

    private static boolean isPolityDefenderOnline(MinecraftServer server, UUID polityId) {
        if (server == null || polityId == null) return true;
        WarfareState state = WarfareStateData.get(server).current();
        PolityModel.Polity polity = state.polities.get(polityId);
        if (polity == null || polity.npcRuled()) return true;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isSpectator() || sp.hasDisconnected()) continue;
            if (sp.getUUID().equals(polity.leaderId())) return true;
            if (state.grantsOfActor(sp.getUUID()).stream()
                    .anyMatch(g -> polityId.equals(g.polityId()) && g.isActiveAt(state.clock.simTick()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasRecentLinkedPlayer(MinecraftServer server, UUID polityId) {
        if (server == null || polityId == null) return true;
        WarfareState state = WarfareStateData.get(server).current();
        PolityModel.Polity polity = state.polities.get(polityId);
        if (polity == null) return false;
        long cutoff = System.currentTimeMillis() - 3L * 86_400_000L;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isSpectator() || sp.hasDisconnected()) continue;
            if (sp.getUUID().equals(polity.leaderId())) return true;
            var career = state.careers.get(sp.getUUID());
            if (career != null && polityId.equals(career.polityId())) return true;
        }
        return dev.otectus.mcakingdoms.politics.ElectorateService.hasRecentResidentInSettlements(
                server, polity.memberSettlementIds(), cutoff);
    }

    private static String sanitizeToken(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), 64));
        for (int i = 0; i < raw.length() && sb.length() < 64; i++) {
            char ch = raw.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')
                    || ch == '_' || ch == '-' || ch == '.' || ch == ':') {
                sb.append(ch);
            } else if (Character.isWhitespace(ch) && sb.length() > 0 && sb.charAt(sb.length() - 1) != '_') {
                sb.append('_');
            }
        }
        String out = sb.toString();
        while (out.endsWith("_")) out = out.substring(0, out.length() - 1);
        return out.isBlank() ? fallback : out;
    }

    private static <T> WarfareCommandService.CommandResult<T> refuse(String key, String msg, long rev) {
        return WarfareCommandService.CommandResult.refuse(key, msg, "", "", rev);
    }

    private static <T> WarfareCommandService.CommandResult<T> readOnly(WarfareStateData data) {
        return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                "Warfare state is read-only.", "", "", data.current().revision);
    }

    private static <T> WarfareCommandService.CommandResult<T> writeFailed(WarfareStateData data) {
        return WarfareCommandService.CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                "Could not save warfare state.", "", "", data.current().revision);
    }
}
