package dev.otectus.mcakingdoms.warfare.service;

import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalService;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.api.warfare.v1.NativeWarfareApi;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.data.WarfareDefinitions;
import dev.otectus.mcakingdoms.warfare.domain.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/**
 * Single server-scoped authority and command entry point for native warfare mutations and
 * visibility-filtered state projections (§3–§4).
 */
public final class WarfareCommandService {
    private static final Map<MinecraftServer, WarfareCommandService> INSTANCES = new WeakHashMap<>();
    private static final UUID SYSTEM_ACTOR = WarfareIds.deterministic("warfare:system");
    private static final long PETITION_REVIEW_TICKS = WarfareClock.TICKS_PER_DAY;
    private static final long PETITION_EXPIRY_TICKS = 7L * WarfareClock.TICKS_PER_DAY;
    private static final int PETITION_REQUIRED_STANDING = 25;

    private final MinecraftServer server;

    public record CommandResult<T>(
            boolean ok,
            T value,
            String reasonKey,
            String fallbackMessage,
            String nextStepKey,
            String nextStepFallback,
            long currentRevision) {
        public static <T> CommandResult<T> success(T value, long currentRevision) {
            return new CommandResult<>(true, value, "", "", "", "", currentRevision);
        }

        public static <T> CommandResult<T> refuse(
                String reasonKey, String fallbackMessage,
                String nextStepKey, String nextStepFallback,
                long currentRevision) {
            return new CommandResult<>(false, null, reasonKey, fallbackMessage,
                    nextStepKey == null ? "" : nextStepKey,
                    nextStepFallback == null ? "" : nextStepFallback,
                    currentRevision);
        }
    }

    public record PolityOverview(
            UUID settlementId,
            UUID polityId,
            String polityName,
            PolityModel.PolityOrigin origin,
            PolityModel.ControlMode controlMode,
            String leaderName,
            boolean npcRuled,
            boolean verifiedCensus,
            int adults,
            boolean foundingProtected,
            long protectionRemainingTicks,
            long simTick,
            long simDay,
            String effectivePreset,
            String effectiveSource,
            long revision) { }

    public record HealthReport(
            boolean writable,
            String diagnostic,
            String effectivePreset,
            String effectiveSource,
            List<String> configDiagnostics,
            String rulesetHash,
            long simTick,
            long simDay,
            boolean clockPaused,
            int polities,
            int settlements,
            int activeGrants,
            int openPetitions,
            long revision) { }

    private WarfareCommandService(MinecraftServer server) {
        this.server = Objects.requireNonNull(server, "server");
        NativeWarfareApi.attach(server, new NativeWarfareApi.Provider() {
            @Override public long revision() { return store().current().revision; }
            @Override public long simTick() { return store().current().clock.simTick(); }
            @Override public List<NativeWarfareApi.PolitySummary> polities() {
                return store().current().polities.values().stream()
                        .map(p -> new NativeWarfareApi.PolitySummary(p.id(), p.displayName(), p.kingdomId(),
                                p.memberSettlementIds().size(), p.npcRuled()))
                        .toList();
            }
            @Override public Optional<NativeWarfareApi.PolitySummary> polityForSettlement(UUID settlementId) {
                var prof = store().current().settlements.get(settlementId);
                if (prof == null) return Optional.empty();
                var p = store().current().polities.get(prof.sovereignPolityId());
                if (p == null) return Optional.empty();
                return Optional.of(new NativeWarfareApi.PolitySummary(p.id(), p.displayName(), p.kingdomId(),
                        p.memberSettlementIds().size(), p.npcRuled()));
            }
            @Override public List<NativeWarfareApi.WarSummary> activeWars() {
                return store().current().wars.values().stream()
                        .filter(w -> w.phase() != DiplomacyModel.WarPhase.CLOSED)
                        .map(w -> new NativeWarfareApi.WarSummary(w.id(), w.frozenGoal().name(),
                                w.primaryAttackerId(), w.primaryDefenderId(), w.phase().name(), w.score().netAttackerScore()))
                        .toList();
            }
            @Override public List<NativeWarfareApi.CompanyStatus> companiesForPolity(UUID polityId) {
                return store().current().companies.values().stream()
                        .filter(c -> polityId != null && polityId.equals(c.polityId()))
                        .map(c -> new NativeWarfareApi.CompanyStatus(c.id(), c.polityId(), c.name(),
                                c.order().name(), c.formation().name(), c.soldierIds().size(), c.carriesNutritionUnits()))
                        .toList();
            }
        });
    }

    public static WarfareCommandService get(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("WarfareCommandService requires server thread");
        }
        return INSTANCES.computeIfAbsent(server, WarfareCommandService::new);
    }

    public static void clear(MinecraftServer server) {
        INSTANCES.remove(server);
        NativeWarfareApi.detach(server);
    }

    public WarfareStateData store() {
        return WarfareStateData.get(server);
    }

    public WarfareClock clockSnapshot() {
        return store().current().clock.copy();
    }

    public WarfareConfig.Presets.EffectivePolicy effectivePolicy() {
        WarfareConfig.Presets.WarfarePreset configured = WarfareConfig.get(
                WarfareConfig.Presets.PRESET, WarfareConfig.Presets.WarfarePreset.LIVING_WORLD);
        return WarfareConfig.Presets.resolveEffectivePolicy(
                server.isPvpAllowed(),
                hasActiveLegacyCampaigns(),
                false,
                configured,
                false,
                false,
                false);
    }

    private boolean hasActiveLegacyCampaigns() {
        try {
            var data = dev.otectus.mcakingdoms.warfare.CampaignSavedData.get(server);
            var control = dev.otectus.mcakingdoms.warfare.ControlSavedData.get(server);
            return (data != null && data.writable() && data.hasRecords())
                    || (control != null && control.writable() && control.hasActiveBindings());
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /** Refreshes effective preset, config source and ruleset hash in one place (start, config reload, datapack reload; SPEC-03). */
    public boolean refreshPolicy() {
        requireServerThread();
        WarfareStateData data = store();
        if (!data.writable()) return false;
        WarfareState current = data.current();
        var policy = effectivePolicy();
        String preset = policy.preset().name();
        String source = policy.source();
        String ruleset = WarfareDefinitions.active().rulesetHash();
        if (Objects.equals(current.effectivePreset, preset)
                && Objects.equals(current.effectiveConfigSource, source)
                && Objects.equals(current.rulesetHash, ruleset)) {
            return false;
        }
        WarfareState next = data.snapshot();
        next.effectivePreset = preset;
        next.effectiveConfigSource = source;
        next.rulesetHash = ruleset;
        next.revision = Math.addExact(next.revision, 1L);
        data.commitCoalesced(server, next);
        dev.otectus.mcakingdoms.config.EffectiveRulesService.broadcastAll(server);
        return true;
    }

    /** Builds pure-domain {@link PeaceTerms.PolicyParams} from the current server configuration. */
    public PeaceTerms.PolicyParams peacePolicyParams() {
        var eff = effectivePolicy();
        WarfareConfig.Policy.CasualtyMode mode = WarfareConfig.get(
                WarfareConfig.Policy.CASUALTY_MODE, WarfareConfig.Policy.CasualtyMode.REVERSIBLE_WOUNDS_FIRST);
        PeaceTerms.CasualtyRule rule = switch (mode) {
            case LETHAL -> PeaceTerms.CasualtyRule.LETHAL;
            case BALANCED -> PeaceTerms.CasualtyRule.BALANCED;
            case REVERSIBLE_WOUNDS_FIRST -> PeaceTerms.CasualtyRule.REVERSIBLE_WOUNDS_FIRST;
        };
        WarfareConfig.Outcomes.AnnexationRule annex = WarfareConfig.get(
                WarfareConfig.Outcomes.ANNEXATION, WarfareConfig.Outcomes.AnnexationRule.TREATY);
        PeaceTerms.AnnexationMode annexMode = switch (annex) {
            case NEVER -> PeaceTerms.AnnexationMode.NEVER;
            case OCCUPATION -> PeaceTerms.AnnexationMode.OCCUPATION;
            case TREATY -> PeaceTerms.AnnexationMode.TREATY;
        };
        long ceasefireTicks = Math.max(1_200L, WarfareConfig.get(WarfareConfig.Timing.CEASEFIRE_TICKS, 12_000));
        long truceTicks = Math.max(1L, WarfareConfig.get(WarfareConfig.Timing.TRUCE_DAYS, 3)) * WarfareClock.TICKS_PER_DAY;
        int occDays = Math.max(1, WarfareConfig.get(WarfareConfig.Outcomes.OCCUPATION_DAYS, 5));
        return new PeaceTerms.PolicyParams(
                PeaceTerms.Preset.parse(eff.preset().name()),
                ceasefireTicks,
                truceTicks,
                occDays,
                annexMode,
                WarfareConfig.get(WarfareConfig.PROTECT_CAPITALS, Boolean.TRUE),
                WarfareConfig.get(WarfareConfig.Policy.ALLOW_CAPITAL_TRANSFER, Boolean.FALSE),
                eff.offlineTerritorialLossAllowed(),
                rule);
    }

    /** Runs one-time warfare startup migrations (MIG-04 stale ceasefires) & cross-store provider saga reconciliation. */
    public void runStartupMigrations() {
        requireServerThread();
        dev.otectus.mcakingdoms.core.conflict.RealmForceAdapter.Holder.get().reconcile(server, 8);
        WarfareStateData data = store();
        if (!data.writable()) return;
        var worldRules = dev.otectus.mcakingdoms.core.WorldRulesData.get(server);
        if (!worldRules.hasMigration("MIG-04")) {
            WarfareState current = data.current();
            boolean hasStale = current.wars.values().stream()
                    .anyMatch(w -> w.phase() == DiplomacyModel.WarPhase.CEASEFIRE
                            && w.ceasefireUntilTick() <= current.clock.simTick());
            if (hasStale) {
                WarfareState next = data.snapshot();
                int updated = PeaceTerms.migrateStaleCeasefires(next, peacePolicyParams().ceasefireTicks());
                if (updated > 0) {
                    next.revision = Math.addExact(next.revision, 1L);
                    if (data.commit(server, next)) {
                        worldRules.markMigration("MIG-04");
                    }
                } else {
                    worldRules.markMigration("MIG-04");
                }
            } else {
                worldRules.markMigration("MIG-04");
            }
        }
    }

    /**
     * Pure polity reconciliation helper (SPEC-03 / NW-05 / MIG-03): updates name, leader, NPC/player control,
     * origin, kingdom and members without changing polity ID, wars, or history. Revokes old leader's system grant
     * and ensures the new leader holds an active RULER or COUNCIL_MEMBER grant.
     *
     * @return {@code true} if the polity or its system authority grants changed.
     */
    public static boolean reconcilePolity(
            WarfareState state,
            UUID polityId,
            String polityName,
            PolityModel.PolityOrigin origin,
            String kingdomStr,
            UUID settlementId,
            UUID leaderId,
            String leaderName,
            boolean npcRuled,
            int protDays) {
        long simTick = state.clock.simTick();
        String defaultDoctrine = "mcakingdoms:balanced";
        String profileDefId = "mcakingdoms:default";
        PolityModel.Polity existing = state.polities.get(polityId);
        AuthorityRules.Role desiredRole = (origin == PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT || !npcRuled)
                ? AuthorityRules.Role.RULER
                : AuthorityRules.Role.COUNCIL_MEMBER;
        Set<AuthorityRules.Permission> desiredPerms = AuthorityRules.defaultPermissionsFor(desiredRole);

        if (existing == null) {
            PolityModel.ProtectionFlags protection = PolityModel.ProtectionFlags.founding(simTick, protDays);
            PolityModel.Polity created = new PolityModel.Polity(
                    polityId, polityName, origin, kingdomStr, "", settlementId,
                    Set.of(settlementId), leaderId, leaderName, npcRuled,
                    PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                    defaultDoctrine, profileDefId, Set.of(), null, List.of(),
                    PolityModel.ControlMode.SOVEREIGN, protection, simTick, 1L);
            state.polities.put(polityId, created);
            ensureSystemLeaderGrant(state, polityId, leaderId, desiredRole, desiredPerms, simTick);
            state.appendHistory(polityId, settlementId, "ENROLL_POLITY",
                    "warfare.mcakingdoms.history.polity_enrolled",
                    List.of(polityName, origin.name()), true);
            return true;
        }

        Set<UUID> members = new LinkedHashSet<>(existing.memberSettlementIds());
        boolean memberAdded = members.add(settlementId);
        boolean leaderChanged = !existing.leaderId().equals(leaderId);
        boolean factsChanged = memberAdded
                || leaderChanged
                || !existing.displayName().equals(polityName)
                || existing.origin() != origin
                || !existing.kingdomId().equals(kingdomStr)
                || !existing.leaderName().equals(leaderName)
                || existing.npcRuled() != npcRuled;

        boolean grantsChanged = false;
        if (leaderChanged || existing.origin() != origin || existing.npcRuled() != npcRuled) {
            grantsChanged |= revokeStaleSystemLeaderGrants(state, polityId, leaderId, desiredRole);
            grantsChanged |= ensureSystemLeaderGrant(state, polityId, leaderId, desiredRole, desiredPerms, simTick);
        }

        if (!factsChanged && !grantsChanged) {
            return false;
        }
        if (factsChanged) {
            state.polities.put(polityId, existing.withReconciledFacts(
                    polityName, origin, kingdomStr, members, existing.seatSettlementId(),
                    leaderId, leaderName, npcRuled, existing.revision() + 1L));
            if (leaderChanged) {
                state.appendHistory(polityId, settlementId, "POLITY_LEADER_UPDATED",
                        "warfare.mcakingdoms.history.leader_updated",
                        List.of(polityName, leaderName), true);
            }
        }
        return true;
    }

    private static boolean revokeStaleSystemLeaderGrants(
            WarfareState state, UUID polityId, UUID activeLeaderId, AuthorityRules.Role desiredRole) {
        boolean changed = false;
        for (Map.Entry<UUID, AuthorityRules.AuthorityGrant> entry : new ArrayList<>(state.grants.entrySet())) {
            AuthorityRules.AuthorityGrant g = entry.getValue();
            if (!g.revoked() && g.polityId().equals(polityId) && SYSTEM_ACTOR.equals(g.issuerId())) {
                if (!g.actorId().equals(activeLeaderId) || g.role() != desiredRole) {
                    state.grants.put(entry.getKey(), g.revoke(state.revision + 1L, "warfare.mcakingdoms.authority.leader_changed"));
                    changed = true;
                }
            }
        }
        return changed;
    }

    private static boolean ensureSystemLeaderGrant(
            WarfareState state,
            UUID polityId,
            UUID leaderId,
            AuthorityRules.Role role,
            Set<AuthorityRules.Permission> perms,
            long simTick) {
        boolean hasActive = state.grants.values().stream().anyMatch(g ->
                g.polityId().equals(polityId)
                        && g.actorId().equals(leaderId)
                        && SYSTEM_ACTOR.equals(g.issuerId())
                        && g.role() == role
                        && g.isActiveAt(simTick));
        if (hasActive) return false;
        UUID grantId = WarfareIds.deterministic("warfare:grant:leader:" + polityId + ":" + leaderId + ":" + role.name());
        state.grants.put(grantId, new AuthorityRules.AuthorityGrant(
                grantId, leaderId, SYSTEM_ACTOR, polityId, role, perms,
                Set.of(), Set.of(), -1L, simTick, -1L, state.revision + 1L, false, 0L, ""));
        return true;
    }

    /** Enrolls or updates a settlement profile durably; uses recognized civic governance if active, otherwise player government or an independent council. */
    public CommandResult<PolityModel.SettlementMilitaryProfile> enrollOrUpdateSettlement(
            UUID requestId,
            SettlementView settlement,
            PolityModel.CensusSnapshot census,
            String externalClaimId,
            boolean excluded,
            boolean pendingMerge,
            boolean ruinOrPlaceholder,
            Set<UUID> neighborPolities) {
        requireServerThread();
        WarfareStateData data = store();
        if (!data.writable()) {
            return CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only: " + data.diagnostic(),
                    "warfare.mcakingdoms.next.repair_store",
                    "Ask an operator to inspect the warfare save health report.",
                    data.current().revision);
        }
        WarfareState current = data.current();
        if (requestId != null && current.receipts.containsKey(requestId)) {
            var existingProfile = current.settlements.get(settlement.id());
            if (existingProfile != null) {
                return CommandResult.success(existingProfile, current.revision);
            }
        }

        long simTick = current.clock.simTick();
        Optional<OptionalRealmsHook.CivicSettlementView> civic =
                WarfareConfig.get(WarfareConfig.NativeWarfare.USE_CIVIC_BRIDGE_IF_AVAILABLE, true)
                        && OptionalRealmsHook.get().isCivicEnabled()
                        ? OptionalRealmsHook.get().civicSettlement(server, settlement.id())
                        : Optional.empty();

        UUID polityId;
        PolityModel.PolityOrigin origin;
        String polityName;
        String leaderName;
        UUID leaderId;
        boolean npcRuled;
        PolityModel.CensusSnapshot effectiveCensus = census;
        String kingdomStr = settlement.kingdomId().toString();
        PolityModel.SettlementMilitaryProfile currentProfile = current.settlements.get(settlement.id());

        if (civic.isPresent()) {
            var cv = civic.get();
            polityId = cv.realmId();
            origin = PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT;
            polityName = cv.realmName().isBlank() ? settlement.displayName() : cv.realmName();
            leaderId = cv.rulerId() != null ? cv.rulerId() : WarfareIds.councilLeaderId(settlement.id());
            leaderName = cv.rulerName().isBlank() ? settlement.displayName() + " Council" : cv.rulerName();
            npcRuled = cv.npcRuled();
            if (cv.adults() > 0 && !census.verified()) {
                int floor = Math.max(0, WarfareConfig.get(WarfareConfig.Limits.CIVILIAN_FLOOR_RESERVE, 4));
                int poolCap = Math.max(0, WarfareConfig.get(WarfareConfig.Limits.PROFESSIONAL_POOL_PER_TOWN, 24));
                int reserve = Math.min(poolCap, Math.max(0, cv.adults() - floor));
                effectiveCensus = new PolityModel.CensusSnapshot(
                        true, cv.residents(), cv.adults(), reserve,
                        cv.nutritionAvailable(), cv.treasuryValue(), "civic_bridge", simTick);
            }
        } else {
            // Keep existing polity ID if already enrolled so wars and history remain attached (MIG-03).
            polityId = currentProfile != null ? currentProfile.sovereignPolityId() : WarfareIds.polityForSettlement(settlement.id());
            origin = PolityModel.PolityOrigin.INDEPENDENT_COUNCIL;
            polityName = settlement.displayName();
            leaderId = WarfareIds.councilLeaderId(settlement.id());
            leaderName = settlement.displayName() + " Council";
            npcRuled = true;

            // Leader source without Living Realms: resolve direct MCA Capitals crown first; only fall back to kingdom-wide Capitals crown when a shared kingdom government exists (never absorb independent settlements by culture alone).
            boolean resolvedFromCapitals = false;
            try {
                if (dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.capabilities().readable()
                        && !dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.legacyAllReadOnly()) {
                    var interop = dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server);
                    boolean hasSharedGov = false;
                    try {
                        hasSharedGov = KingdomsPoliticsApi.get(server).government(kingdomStr).isPresent();
                    } catch (RuntimeException ignored) { }
                    boolean finalHasSharedGov = hasSharedGov;
                    var capOpt = interop.activeCapitalForSettlement(settlement.id())
                            .or(() -> finalHasSharedGov ? interop.activeCrownOf(kingdomStr) : Optional.empty());
                    if (capOpt.isPresent()) {
                        var cap = capOpt.get();
                        UUID sovId = cap.effectiveSovereignId();
                        if (sovId != null) {
                            origin = PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT;
                            leaderId = sovId;
                            npcRuled = !cap.effectivePlayerSovereign(server);
                            leaderName = cap.sovereignName(server);
                            resolvedFromCapitals = true;
                        }
                    }
                }
            } catch (RuntimeException ignored) { }

            if (!resolvedFromCapitals) {
                try {
                    PoliticalService politics = KingdomsPoliticsApi.get(server);
                    Optional<Politics.Government> govOpt = politics.government(kingdomStr);
                    if (govOpt.isPresent()) {
                        Politics.Government gov = govOpt.get();
                        if (gov.state() == Politics.State.ACTIVE || politics.isRegencyActive(kingdomStr)) {
                            origin = PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT;
                            var regency = politics.regency(kingdomStr).filter(r -> r.active()).orElse(null);
                            if (regency != null && regency.regent() != null) {
                                leaderId = regency.regent().id();
                                npcRuled = regency.regent().kind() != Politics.Kind.PLAYER;
                                leaderName = resolveActorName(leaderId, settlement.displayName() + " Regent");
                            } else {
                                Politics.Office leaderOffice = gov.offices().get(dev.otectus.mcakingdoms.politics.GovernmentActionPolicy.LEADER);
                                if (leaderOffice != null && leaderOffice.holder() != null) {
                                    leaderId = leaderOffice.holder().id();
                                    npcRuled = leaderOffice.holder().kind() != Politics.Kind.PLAYER;
                                    leaderName = resolveActorName(leaderId, settlement.displayName() + " Ruler");
                                }
                            }
                        }
                    }
                } catch (RuntimeException ignored) { }
            }
        }

        String normalizedExternal = WarfareIds.boundedOrEmpty(externalClaimId, 128, "externalClaimId");
        if (!normalizedExternal.isEmpty() && origin == PolityModel.PolityOrigin.INDEPENDENT_COUNCIL) {
            origin = PolityModel.PolityOrigin.EXTERNAL_CLAIM;
        }

        Set<UUID> safeNeighbors = neighborPolities == null ? Set.of() : neighborPolities;
        if (safeNeighbors.size() > 64) {
            safeNeighbors = safeNeighbors.stream().limit(64).collect(java.util.stream.Collectors.toUnmodifiableSet());
        }

        // Fast-path unchanged check BEFORE snapshotting the entire WarfareState (SPEC-03 / NW-03 / NW-05).
        PolityModel.Polity currentPolity = current.polities.get(polityId);
        AuthorityRules.Role desiredRole = (origin == PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT || !npcRuled)
                ? AuthorityRules.Role.RULER
                : AuthorityRules.Role.COUNCIL_MEMBER;
        UUID finalLeaderId = leaderId;
        boolean leaderGrantPresent = currentPolity != null && current.grantsOfActor(finalLeaderId).stream()
                .anyMatch(g -> g.polityId().equals(polityId)
                        && SYSTEM_ACTOR.equals(g.issuerId())
                        && g.role() == desiredRole
                        && g.isActiveAt(simTick));
        boolean polityMatches = currentPolity != null
                && currentPolity.memberSettlementIds().contains(settlement.id())
                && currentPolity.displayName().equals(polityName)
                && currentPolity.origin() == origin
                && currentPolity.kingdomId().equals(kingdomStr)
                && currentPolity.leaderId().equals(leaderId)
                && currentPolity.leaderName().equals(leaderName)
                && currentPolity.npcRuled() == npcRuled
                && leaderGrantPresent;
        boolean profileUnchanged = currentProfile != null
                && currentProfile.sovereignPolityId().equals(polityId)
                && currentProfile.census().sameFacts(effectiveCensus)
                && currentProfile.excluded() == excluded
                && currentProfile.pendingMerge() == pendingMerge
                && currentProfile.ruinOrPlaceholder() == ruinOrPlaceholder
                && currentProfile.knownNeighborPolities().equals(safeNeighbors)
                && currentProfile.externalClaimId().equals(normalizedExternal);
        if (polityMatches && profileUnchanged && requestId == null) {
            return CommandResult.success(currentProfile, current.revision);
        }

        WarfareState next = data.snapshot();
        if (next.effectivePreset == null || next.effectivePreset.isEmpty()) {
            var policy = effectivePolicy();
            next.effectivePreset = policy.preset().name();
            next.effectiveConfigSource = policy.source();
        }
        if (next.rulesetHash == null || next.rulesetHash.isEmpty()) {
            next.rulesetHash = WarfareDefinitions.active().rulesetHash();
        }

        int protDays = WarfareConfig.get(WarfareConfig.NativeWarfare.FOUNDING_PROTECTION_DAYS, 3);
        boolean polityChanged = reconcilePolity(
                next, polityId, polityName, origin, kingdomStr, settlement.id(),
                leaderId, leaderName, npcRuled, protDays);

        PolityModel.Polity reconciledPolity = next.polities.get(polityId);
        PolityModel.SettlementMilitaryProfile oldProfile = next.settlements.get(settlement.id());
        PolityModel.ProtectionFlags sProt = oldProfile != null ? oldProfile.protection() : reconciledPolity.protection();
        boolean unchanged = !polityChanged
                && oldProfile != null
                && oldProfile.sovereignPolityId().equals(polityId)
                && oldProfile.census().sameFacts(effectiveCensus)
                && oldProfile.excluded() == excluded
                && oldProfile.pendingMerge() == pendingMerge
                && oldProfile.ruinOrPlaceholder() == ruinOrPlaceholder
                && oldProfile.knownNeighborPolities().equals(safeNeighbors)
                && oldProfile.externalClaimId().equals(normalizedExternal);
        if (unchanged && requestId == null) {
            return CommandResult.success(oldProfile, current.revision);
        }

        UUID previousPolityId = oldProfile != null ? oldProfile.sovereignPolityId() : null;
        PolityModel.SettlementMilitaryProfile updated = new PolityModel.SettlementMilitaryProfile(
                settlement.id(),
                settlement.dimension().location().toString(),
                settlement.anchor().getX(),
                settlement.anchor().getY(),
                settlement.anchor().getZ(),
                settlement.radius(),
                polityId,
                oldProfile != null ? oldProfile.occupierPolityId() : null,
                kingdomStr,
                "",
                normalizedExternal,
                excluded,
                pendingMerge,
                ruinOrPlaceholder,
                effectiveCensus,
                sProt,
                safeNeighbors,
                oldProfile != null ? oldProfile.garrisonNotes() : List.of(),
                oldProfile != null ? oldProfile.enrolledTick() : simTick,
                (oldProfile != null ? oldProfile.revision() : 0L) + 1L);
        next.settlements.put(settlement.id(), updated);
        if (previousPolityId != null && !previousPolityId.equals(polityId)) {
            migrateOrphanedPolityMembership(next, settlement.id(), previousPolityId, polityId);
        }
        // SPEC-17.3: seed route node + 3 nearest neighbors, and grant starter credits/food if not Living Realms-paid.
        RouteSeeder.seedSettlementNode(next, settlement.id());
        if (!excluded && !pendingMerge && !ruinOrPlaceholder
                && !dev.otectus.mcakingdoms.core.conflict.RealmForceAdapter.Holder.get().managesSettlement(server, settlement.id())) {
            int adults = effectiveCensus.verified() ? Math.max(0, effectiveCensus.adults()) : 0;
            if (adults > 0 && !next.ledgers.containsKey(settlement.id())) {
                SupplyEngine.ensureSingleStarterGrant(
                        next, settlement.id(), polityId, "starter:" + settlement.id(),
                        24L, (long) adults * 2L * 10L, 10L);
            }
        }
        next.revision = Math.addExact(next.revision, 1L);
        if (requestId != null) {
            next.recordReceipt(new WarfareState.MutationReceipt(
                    requestId, SYSTEM_ACTOR, "ENROLL_SETTLEMENT", true,
                    settlement.id().toString(), "", simTick, next.revision));
            if (!data.commit(server, next)) {
                return CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                        "Could not save settlement warfare enrollment.",
                        "warfare.mcakingdoms.next.check_disk",
                        "Verify world folder permissions and disk space.",
                        current.revision);
            }
        } else {
            data.commitCoalesced(server, next);
        }
        return CommandResult.success(updated, next.revision);
    }

    /**
     * Cleans up or rebinds an existing polity when a settlement's sovereign polity ID transitions
     * (e.g. initial standalone enrollment followed 60 ticks later by Living Realms enrollment, or
     * standalone-to-Realms reattachment), preventing ghost NPC polities from continuing to act on
     * re-enrolled seats and preserving raised companies, grants, and leases.
     */
    private static void migrateOrphanedPolityMembership(
            WarfareState next, UUID settlementId, UUID oldPolityId, UUID newPolityId) {
        PolityModel.Polity oldPol = next.polities.get(oldPolityId);
        if (oldPol == null) return;

        for (Map.Entry<UUID, ForceModel.Company> e : new ArrayList<>(next.companies.entrySet())) {
            ForceModel.Company c = e.getValue();
            if (settlementId.equals(c.homeSettlementId()) && oldPolityId.equals(c.polityId())) {
                next.companies.put(e.getKey(), new ForceModel.Company(
                        c.id(), newPolityId, c.homeSettlementId(), c.name(), c.commanderId(), c.deputySoldierId(),
                        c.squadIds(), c.soldierIds(), c.assignedOperationId(), c.currentNodeId(),
                        c.order(), c.formation(), c.carriesNutritionUnits(), c.revision() + 1L));
            }
        }
        for (Map.Entry<UUID, FieldOrderModel.ResidentLease> e : new ArrayList<>(next.residentLeases.entrySet())) {
            FieldOrderModel.ResidentLease rl = e.getValue();
            if (settlementId.equals(rl.settlementId()) && oldPolityId.equals(rl.polityId())) {
                next.residentLeases.put(e.getKey(), new FieldOrderModel.ResidentLease(
                        rl.residentEntityId(), rl.settlementId(), newPolityId, rl.soldierId(),
                        rl.displayName(), rl.professionKey(), rl.leasedTick(), rl.active()));
            }
        }
        LogisticsModel.QuartermasterLedger ledger = next.ledgers.get(settlementId);
        if (ledger != null && oldPolityId.equals(ledger.polityId())) {
            next.ledgers.put(settlementId, new LogisticsModel.QuartermasterLedger(
                    ledger.settlementId(), newPolityId, ledger.serviceCredits(), ledger.maxServiceCredits(),
                    ledger.foodReserveUnits(), ledger.medicalStock(), ledger.buildingMaterials(),
                    ledger.treasuryEscrow(), ledger.starterGrantReceipts(), ledger.lastIncomeDay(), ledger.revision() + 1L));
        }

        if (oldPol.memberSettlementIds().size() > 1 && oldPol.memberSettlementIds().contains(settlementId)) {
            Set<UUID> remaining = new LinkedHashSet<>(oldPol.memberSettlementIds());
            remaining.remove(settlementId);
            UUID nextSeat = settlementId.equals(oldPol.seatSettlementId()) ? remaining.iterator().next() : oldPol.seatSettlementId();
            next.polities.put(oldPolityId, oldPol.withMembersAndSeat(remaining, nextSeat, oldPol.revision() + 1L));
            return;
        }

        // Single-settlement polity replaced by newPolityId: migrate non-system grants, petitions & operations.
        for (Map.Entry<UUID, AuthorityRules.AuthorityGrant> e : new ArrayList<>(next.grants.entrySet())) {
            AuthorityRules.AuthorityGrant g = e.getValue();
            if (!oldPolityId.equals(g.polityId())) continue;
            if (SYSTEM_ACTOR.equals(g.issuerId())) {
                next.grants.remove(e.getKey());
            } else {
                next.grants.put(e.getKey(), new AuthorityRules.AuthorityGrant(
                        g.grantId(), g.actorId(), g.issuerId(), newPolityId, g.role(), g.permissions(),
                        g.scopedSettlements(), g.scopedCompanies(), g.spendingCap(), g.effectiveTick(),
                        g.expiresTick(), g.issuedAtRevision() + 1L, g.revoked(), g.revokedAtRevision(), g.revokeReasonKey()));
            }
        }
        for (Map.Entry<UUID, PolityModel.GovernancePetition> e : new ArrayList<>(next.petitions.entrySet())) {
            PolityModel.GovernancePetition p = e.getValue();
            if (oldPolityId.equals(p.polityId())) {
                next.petitions.put(e.getKey(), new PolityModel.GovernancePetition(
                        p.id(), p.settlementId(), newPolityId, p.petitionerId(), p.petitionerName(),
                        p.kind(), p.requiredStanding(), p.petitionerStanding(), p.submittedTick(),
                        p.reviewAfterTick(), p.expiresTick(), p.state(), p.councilApproved(),
                        p.decidedById(), p.decisionReasonKey(), p.revision() + 1L));
            }
        }
        for (Map.Entry<UUID, OperationModel.Operation> e : new ArrayList<>(next.operations.entrySet())) {
            OperationModel.Operation op = e.getValue();
            if (oldPolityId.equals(op.polityId())) {
                next.operations.put(e.getKey(), new OperationModel.Operation(
                        op.id(), op.warId(), newPolityId, op.companyIds(), op.fromNode(), op.toNode(),
                        op.path(), op.departTick(), op.arriveTick(), op.stage(),
                        op.engagementId(), op.siegeId(), op.revision() + 1L));
            }
        }

        boolean stillReferenced = next.settlements.values().stream()
                .anyMatch(s -> oldPolityId.equals(s.sovereignPolityId()) || oldPolityId.equals(s.occupierPolityId()))
                || next.wars.values().stream().anyMatch(w -> w.isAttackerSide(oldPolityId) || w.isDefenderSide(oldPolityId))
                || next.demands.values().stream().anyMatch(d -> oldPolityId.equals(d.claimantPolityId()) || oldPolityId.equals(d.targetPolityId()))
                || next.treaties.values().stream().anyMatch(t -> oldPolityId.equals(t.proposerPolityId()) || oldPolityId.equals(t.recipientPolityId()))
                || next.pacts.values().stream().anyMatch(p -> p.involves(oldPolityId))
                || next.incidents.values().stream().anyMatch(i -> oldPolityId.equals(i.claimantPolityId()) || oldPolityId.equals(i.targetPolityId()))
                || next.sieges.values().stream().anyMatch(s -> oldPolityId.equals(s.attackerPolityId()) || oldPolityId.equals(s.defenderPolityId()))
                || next.occupations.values().stream().anyMatch(o -> oldPolityId.equals(o.occupierPolityId()) || oldPolityId.equals(o.originalSovereignPolityId()))
                || next.engagements.values().stream().anyMatch(en -> oldPolityId.equals(en.attackers().polityId()) || oldPolityId.equals(en.defenders().polityId()));
        if (!stillReferenced) {
            next.polities.remove(oldPolityId);
            next.plannerTraces.remove(oldPolityId);
            next.personalities.remove(oldPolityId);
        }
    }

    /** Visibility-filtered overview snapshot for the requested settlement. */
    public Optional<PolityOverview> queryOverview(ServerPlayer viewer, UUID requestedSettlementId) {
        requireServerThread();
        KingdomsService kingdoms = McaKingdomsApi.get(server);
        UUID resolvedId = kingdoms.resolveSettlementId(requestedSettlementId);
        if (!SettlementKnowledge.get(server).visible(viewer, resolvedId)) {
            return Optional.empty();
        }
        WarfareState state = store().current();
        PolityModel.SettlementMilitaryProfile profile = state.settlements.get(resolvedId);
        if (profile == null) {
            return Optional.empty();
        }
        PolityModel.Polity polity = state.polities.get(profile.sovereignPolityId());
        if (polity == null) {
            return Optional.empty();
        }
        long simTick = state.clock.simTick();
        return Optional.of(new PolityOverview(
                resolvedId,
                polity.id(),
                polity.displayName(),
                polity.origin(),
                profile.occupied() ? PolityModel.ControlMode.OCCUPIED : polity.controlMode(),
                polity.leaderName(),
                polity.npcRuled(),
                profile.census().verified(),
                profile.census().adults(),
                profile.protection().offensiveProtectedAt(simTick),
                profile.protection().offensiveProtectedAt(simTick)
                        ? state.clock.remainingTicks(profile.protection().immuneUntilTick())
                        : 0L,
                simTick,
                state.clock.dayNumber(),
                state.effectivePreset,
                state.effectiveConfigSource,
                state.revision));
    }

    /** Grants a scoped warfare role/permissions after verifying expected revision, idempotency, and issuer authority. */
    public CommandResult<AuthorityRules.AuthorityGrant> grantAuthority(
            ServerPlayer issuer,
            UUID requestId,
            long expectedRevision,
            UUID polityId,
            UUID targetActorId,
            AuthorityRules.Role role,
            Set<AuthorityRules.Permission> permissions,
            Set<UUID> scopedSettlements,
            Set<UUID> scopedCompanies,
            long spendingCap,
            long durationTicks) {
        requireServerThread();
        WarfareStateData data = store();
        WarfareState current = data.current();
        if (!data.writable()) {
            return CommandResult.refuse("warfare.mcakingdoms.store.read_only",
                    "Warfare state is read-only.", "", "", current.revision);
        }
        if (current.receipts.containsKey(requestId)) {
            var r = current.receipts.get(requestId);
            if (!r.actorId().equals(issuer.getUUID())) {
                return CommandResult.refuse("warfare.mcakingdoms.cmd.receipt_owner_mismatch",
                        "That request ID belongs to another actor.", "", "", current.revision);
            }
            var existingGrant = current.grants.get(UUID.fromString(r.resultId()));
            return existingGrant != null
                    ? CommandResult.success(existingGrant, current.revision)
                    : CommandResult.refuse(r.messageKey(), "Request failed earlier.", "", "", current.revision);
        }
        if (expectedRevision != current.revision) {
            return CommandResult.refuse("warfare.mcakingdoms.cmd.stale_revision",
                    "Warfare state changed before this grant ran.",
                    "warfare.mcakingdoms.next.refresh",
                    "Inspect the settlement again for current revision " + current.revision + ".",
                    current.revision);
        }
        PolityModel.Polity polity = current.polities.get(polityId);
        if (polity == null) {
            return CommandResult.refuse("warfare.mcakingdoms.polity.unknown",
                    "No such polity exists.", "", "", current.revision);
        }

        boolean op = issuer.hasPermissions(2);
        boolean legalAllows = op || isPoliticsAuthorized(issuer, polity.kingdomId(), Politics.Permission.APPOINT);
        if (!op) {
            var req = new AuthorityRules.AuthorityRequest(
                    issuer.getUUID(), polityId, null, null,
                    AuthorityRules.Permission.APPOINT_OFFICER, 0L, true, false, false);
            var decision = AuthorityRules.evaluate(req, current.grantsOfActor(issuer.getUUID()),
                    legalAllows, false, false, current.clock.simTick(), current.revision, polity.leaderName());
            if (!decision.allowed()) {
                return CommandResult.refuse(decision.reasonKey(),
                        "You lack authority to appoint officers for " + polity.displayName() + ".",
                        "warfare.mcakingdoms.next.ask_approver",
                        "Requires operator or " + polity.leaderName() + ".",
                        current.revision);
            }
        }

        long simTick = current.clock.simTick();
        long expires = durationTicks < 0L ? -1L : Math.addExact(simTick, durationTicks);
        UUID grantId = WarfareIds.deterministic("warfare:grant:" + requestId);
        Set<AuthorityRules.Permission> effectivePerms = permissions == null || permissions.isEmpty()
                ? AuthorityRules.defaultPermissionsFor(role) : permissions;

        AuthorityRules.AuthorityGrant grant;
        try {
            grant = new AuthorityRules.AuthorityGrant(
                    grantId, targetActorId, issuer.getUUID(), polityId, role, effectivePerms,
                    scopedSettlements, scopedCompanies, spendingCap, simTick, expires,
                    current.revision + 1L, false, 0L, "");
        } catch (IllegalArgumentException invalid) {
            return CommandResult.refuse("warfare.mcakingdoms.authority.invalid_grant",
                    invalid.getMessage(), "", "", current.revision);
        }

        WarfareState next = data.snapshot();
        next.grants.put(grantId, grant);
        next.revision = Math.addExact(next.revision, 1L);
        next.recordReceipt(new WarfareState.MutationReceipt(
                requestId, issuer.getUUID(), "GRANT_AUTHORITY", true,
                grantId.toString(), "", simTick, next.revision));
        if (!data.commit(server, next)) {
            return CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save authority grant.", "", "", current.revision);
        }
        return CommandResult.success(grant, next.revision);
    }

    public CommandResult<AuthorityRules.AuthorityGrant> revokeAuthority(
            ServerPlayer issuer, UUID requestId, long expectedRevision, UUID grantId, String reasonKey) {
        requireServerThread();
        WarfareStateData data = store();
        WarfareState current = data.current();
        if (!data.writable()) {
            return CommandResult.refuse("warfare.mcakingdoms.store.read_only", "Warfare state is read-only.", "", "", current.revision);
        }
        if (expectedRevision != current.revision) {
            return CommandResult.refuse("warfare.mcakingdoms.cmd.stale_revision", "Stale revision.", "", "", current.revision);
        }
        AuthorityRules.AuthorityGrant target = current.grants.get(grantId);
        if (target == null) {
            return CommandResult.refuse("warfare.mcakingdoms.authority.unknown_grant", "Grant does not exist.", "", "", current.revision);
        }
        PolityModel.Polity polity = current.polities.get(target.polityId());
        if (!issuer.hasPermissions(2) && !issuer.getUUID().equals(target.actorId())) {
            boolean legal = polity != null && isPoliticsAuthorized(issuer, polity.kingdomId(), Politics.Permission.APPOINT);
            var dec = AuthorityRules.evaluate(
                    new AuthorityRules.AuthorityRequest(issuer.getUUID(), target.polityId(), null, null,
                            AuthorityRules.Permission.APPOINT_OFFICER, 0L, true, false, false),
                    current.grantsOfActor(issuer.getUUID()), legal, false, false,
                    current.clock.simTick(), current.revision, polity == null ? "" : polity.leaderName());
            if (!dec.allowed()) {
                return CommandResult.refuse(dec.reasonKey(), "Not authorized to revoke this grant.", "", "", current.revision);
            }
        }
        WarfareState next = data.snapshot();
        long nextRev = Math.addExact(next.revision, 1L);
        AuthorityRules.AuthorityGrant revoked = target.revoke(nextRev, reasonKey);
        next.grants.put(grantId, revoked);
        next.revision = nextRev;
        if (requestId != null) {
            next.recordReceipt(new WarfareState.MutationReceipt(
                    requestId, issuer.getUUID(), "REVOKE_AUTHORITY", true,
                    grantId.toString(), "", current.clock.simTick(), nextRev));
        }
        if (!data.commit(server, next)) {
            return CommandResult.refuse("warfare.mcakingdoms.store.write_failed", "Could not save revocation.", "", "", current.revision);
        }
        return CommandResult.success(revoked, nextRev);
    }

    /** Submits a standalone town governance petition using server-verified standing for non-operators. */
    public CommandResult<PolityModel.GovernancePetition> submitPetition(
            ServerPlayer petitioner,
            UUID requestId,
            long expectedRevision,
            UUID settlementId,
            String kind) {
        return submitPetition(petitioner, requestId, expectedRevision, settlementId, kind, 0);
    }

    /** Submits a standalone town governance petition requiring standing threshold, review interval, and council consent. */
    public CommandResult<PolityModel.GovernancePetition> submitPetition(
            ServerPlayer petitioner,
            UUID requestId,
            long expectedRevision,
            UUID settlementId,
            String kind,
            int petitionerStanding) {
        requireServerThread();
        WarfareStateData data = store();
        WarfareState current = data.current();
        if (!data.writable()) {
            return CommandResult.refuse("warfare.mcakingdoms.store.read_only", "Warfare state is read-only.", "", "", current.revision);
        }
        if (requestId != null && current.receipts.containsKey(requestId)) {
            var r = current.receipts.get(requestId);
            if (!r.actorId().equals(petitioner.getUUID())) {
                return CommandResult.refuse("warfare.mcakingdoms.cmd.receipt_owner_mismatch",
                        "That request ID belongs to another actor.", "", "", current.revision);
            }
            var existing = current.petitions.get(UUID.fromString(r.resultId()));
            return existing != null
                    ? CommandResult.success(existing, current.revision)
                    : CommandResult.refuse(r.messageKey(), "Request failed earlier.", "", "", current.revision);
        }
        if (expectedRevision != current.revision) {
            return CommandResult.refuse("warfare.mcakingdoms.cmd.stale_revision", "Stale revision.", "", "", current.revision);
        }
        UUID resolvedSettlement = McaKingdomsApi.get(server).resolveSettlementId(settlementId);
        PolityModel.SettlementMilitaryProfile profile = current.settlements.get(resolvedSettlement);
        if (profile == null) {
            return CommandResult.refuse("warfare.mcakingdoms.settlement.not_enrolled",
                    "Settlement is not yet enrolled in native warfare.", "", "", current.revision);
        }
        // 0.6.0 §6.3: non-operators always use server-verified kingdom standing; caller-supplied standing is never trusted.
        int verifiedStanding = petitionerStanding;
        if (!petitioner.hasPermissions(2)) {
            var settlementOpt = McaKingdomsApi.get(server).getSettlement(resolvedSettlement);
            verifiedStanding = settlementOpt
                    .flatMap(s -> dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi.get(server)
                            .getStanding(petitioner.getUUID(), s.kingdomId()))
                    .map(dev.otectus.mcakingdoms.api.factions.FactionStandingSnapshot::score)
                    .orElse(0);
        }
        if (verifiedStanding < PETITION_REQUIRED_STANDING) {
            return CommandResult.refuse("warfare.mcakingdoms.petition.insufficient_standing",
                    "Standing " + verifiedStanding + " is below council threshold (" + PETITION_REQUIRED_STANDING + ").",
                    "warfare.mcakingdoms.next.build_standing",
                    "Complete civic service, defense, or relief deliveries for this town first.",
                    current.revision);
        }
        long simTick = current.clock.simTick();
        // NW-11 / SPEC-16: route new warfare petitions to Living Realms petition service when present.
        Optional<UUID> routedRealmPetition = OptionalRealmsHook.get()
                .routeWarfarePetitionToRealm(server, petitioner, resolvedSettlement, kind);
        UUID petitionId = routedRealmPetition.orElseGet(() -> WarfareIds.deterministic("warfare:petition:" + requestId));
        PolityModel.GovernancePetition petition = new PolityModel.GovernancePetition(
                petitionId, resolvedSettlement, profile.sovereignPolityId(),
                petitioner.getUUID(), petitioner.getGameProfile().getName(),
                kind, PETITION_REQUIRED_STANDING, verifiedStanding,
                simTick, Math.addExact(simTick, PETITION_REVIEW_TICKS),
                Math.addExact(simTick, PETITION_EXPIRY_TICKS),
                PolityModel.GovernancePetitionState.OPEN, false, null,
                routedRealmPetition.isPresent() ? "realm_routed" : "", current.revision + 1L);
        WarfareState next = data.snapshot();
        if (routedRealmPetition.isEmpty()) {
            next.petitions.put(petitionId, petition);
        }
        next.revision = Math.addExact(next.revision, 1L);
        next.recordReceipt(new WarfareState.MutationReceipt(
                requestId, petitioner.getUUID(), "SUBMIT_PETITION", true,
                petitionId.toString(), "", simTick, next.revision));
        if (!data.commit(server, next)) {
            return CommandResult.refuse("warfare.mcakingdoms.store.write_failed", "Could not save petition.", "", "", current.revision);
        }
        return CommandResult.success(petition, next.revision);
    }

    public CommandResult<PolityModel.GovernancePetition> decidePetition(
            ServerPlayer actor,
            UUID requestId,
            long expectedRevision,
            UUID petitionId,
            boolean approve,
            String reasonKey) {
        requireServerThread();
        WarfareStateData data = store();
        WarfareState current = data.current();
        if (!data.writable()) {
            return CommandResult.refuse("warfare.mcakingdoms.store.read_only", "Warfare state is read-only.", "", "", current.revision);
        }
        if (requestId != null && current.receipts.containsKey(requestId)) {
            var r = current.receipts.get(requestId);
            if (!r.actorId().equals(actor.getUUID())) {
                return CommandResult.refuse("warfare.mcakingdoms.cmd.receipt_owner_mismatch",
                        "That request ID belongs to another actor.", "", "", current.revision);
            }
            var existing = current.petitions.get(UUID.fromString(r.resultId()));
            return existing != null
                    ? CommandResult.success(existing, current.revision)
                    : CommandResult.refuse(r.messageKey(), "Request failed earlier.", "", "", current.revision);
        }
        if (expectedRevision != current.revision) {
            return CommandResult.refuse("warfare.mcakingdoms.cmd.stale_revision", "Stale revision.", "", "", current.revision);
        }
        PolityModel.GovernancePetition pet = current.petitions.get(petitionId);
        if (pet == null) {
            return CommandResult.refuse("warfare.mcakingdoms.petition.unknown", "Petition does not exist.", "", "", current.revision);
        }
        if (pet.state() != PolityModel.GovernancePetitionState.OPEN) {
            return CommandResult.refuse("warfare.mcakingdoms.petition.already_decided",
                    "This petition has already been decided.", "", "", current.revision);
        }
        // 0.6.0 §6.3: enforce council/polity authority on non-operator actors and disallow self-decision.
        if (!actor.hasPermissions(2)) {
            if (actor.getUUID().equals(pet.petitionerId())) {
                return CommandResult.refuse("warfare.mcakingdoms.petition.self_decide",
                        "You may not decide your own governance petition.", "", "", current.revision);
            }
            PolityModel.Polity polity = current.polities.get(pet.polityId());
            boolean legal = polity != null && (isPoliticsAuthorized(actor, polity.kingdomId(), Politics.Permission.REVIEW)
                    || isPoliticsAuthorized(actor, polity.kingdomId(), Politics.Permission.APPOINT));
            var dec = AuthorityRules.evaluate(
                    new AuthorityRules.AuthorityRequest(actor.getUUID(), pet.polityId(), pet.settlementId(), null,
                            AuthorityRules.Permission.APPOINT_OFFICER, 0L, true, false, false),
                    current.grantsOfActor(actor.getUUID()), legal, false, false,
                    current.clock.simTick(), current.revision, polity == null ? "" : polity.leaderName());
            if (!dec.allowed()) {
                return CommandResult.refuse(dec.reasonKey(),
                        "You lack council authority to decide this petition.", "", "", current.revision);
            }
        }
        long simTick = current.clock.simTick();
        if (!actor.hasPermissions(2) && simTick < pet.reviewAfterTick()) {
            return CommandResult.refuse("warfare.mcakingdoms.petition.review_interval_active",
                    "Council review interval has not elapsed yet.", "", "", current.revision);
        }
        PolityModel.GovernancePetitionState nextState = approve
                ? PolityModel.GovernancePetitionState.APPROVED
                : PolityModel.GovernancePetitionState.REJECTED;
        WarfareState next = data.snapshot();
        long nextRev = Math.addExact(next.revision, 1L);
        PolityModel.GovernancePetition decided = new PolityModel.GovernancePetition(
                pet.id(), pet.settlementId(), pet.polityId(), pet.petitionerId(), pet.petitionerName(),
                pet.kind(), pet.requiredStanding(), pet.petitionerStanding(), pet.submittedTick(),
                pet.reviewAfterTick(), pet.expiresTick(), nextState, approve, actor.getUUID(),
                WarfareIds.boundedOrEmpty(reasonKey, 128, "reasonKey"), nextRev);
        next.petitions.put(petitionId, decided);
        if (approve) {
            UUID grantId = WarfareIds.deterministic("warfare:grant:petition:" + petitionId);
            next.grants.put(grantId, new AuthorityRules.AuthorityGrant(
                    grantId, pet.petitionerId(), actor.getUUID(), pet.polityId(),
                    AuthorityRules.Role.CAPTAIN, AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.CAPTAIN),
                    Set.of(pet.settlementId()), Set.of(), 500L, simTick,
                    Math.addExact(simTick, 14L * WarfareClock.TICKS_PER_DAY), nextRev, false, 0L, ""));
        }
        next.revision = nextRev;
        next.recordReceipt(new WarfareState.MutationReceipt(
                requestId, actor.getUUID(), "DECIDE_PETITION", true,
                petitionId.toString(), "", simTick, nextRev));
        if (!data.commit(server, next)) {
            return CommandResult.refuse("warfare.mcakingdoms.store.write_failed", "Could not save petition decision.", "", "", current.revision);
        }
        return CommandResult.success(decided, nextRev);
    }

    public CommandResult<WarfareClock> setClockPaused(ServerPlayer operator, boolean paused) {
        requireServerThread();
        if (!operator.hasPermissions(2)) {
            return CommandResult.refuse("warfare.mcakingdoms.authority.operator_only",
                    "Operator permission is required to pause the warfare clock.", "", "", store().current().revision);
        }
        WarfareState next = store().snapshot();
        next.clock.setPaused(paused);
        next.revision = Math.addExact(next.revision, 1L);
        store().commit(server, next);
        return CommandResult.success(next.clock.copy(), next.revision);
    }

    public CommandResult<WarfareClock> stepClock(ServerPlayer operator, long ticks) {
        requireServerThread();
        if (!operator.hasPermissions(2)) {
            return CommandResult.refuse("warfare.mcakingdoms.authority.operator_only",
                    "Operator permission is required to step the warfare clock.", "", "", store().current().revision);
        }
        WarfareState next = store().snapshot();
        next.clock.step(ticks);
        next.revision = Math.addExact(next.revision, 1L);
        store().commit(server, next);
        return CommandResult.success(next.clock.copy(), next.revision);
    }

    public void onSettlementRenamed(UUID settlementId, String oldName, String newName) {
        requireServerThread();
        if (settlementId == null || newName == null || newName.isBlank()) return;
        WarfareStateData data = store();
        if (!data.writable() || data.current().polities.isEmpty()) return;
        boolean relevant = false;
        for (var p : data.current().polities.values()) {
            if (matchesSettlementPolity(p, settlementId)) {
                relevant = true;
                break;
            }
        }
        if (!relevant) return;
        WarfareState next = data.snapshot();
        if (syncSettlementRename(next, settlementId, oldName, newName)) {
            next.revision = Math.addExact(next.revision, 1L);
            data.commitCoalesced(server, next);
        }
    }

    public void onSettlementKingdomChanged(UUID settlementId, String newKingdomId) {
        requireServerThread();
        if (settlementId == null || newKingdomId == null || newKingdomId.isBlank()) return;
        WarfareStateData data = store();
        if (!data.writable() || data.current().polities.isEmpty()) return;
        boolean relevant = false;
        for (var p : data.current().polities.values()) {
            if (matchesSettlementPolity(p, settlementId)) {
                relevant = true;
                break;
            }
        }
        if (!relevant) return;
        WarfareState next = data.snapshot();
        if (syncSettlementKingdom(next, settlementId, newKingdomId)) {
            next.revision = Math.addExact(next.revision, 1L);
            data.commitCoalesced(server, next);
        }
    }

    private static boolean matchesSettlementPolity(PolityModel.Polity p, UUID settlementId) {
        return settlementId.equals(p.seatSettlementId())
                || (p.memberSettlementIds().size() == 1 && p.memberSettlementIds().contains(settlementId));
    }

    public static boolean syncSettlementRename(WarfareState state, UUID settlementId, String oldName, String newName) {
        if (state == null || settlementId == null || newName == null || newName.isBlank()) return false;
        String cleanNew = WarfareIds.requireNonBlankBounded(newName, 120, "displayName");
        String oldCouncil = oldName == null || oldName.isBlank() ? "" : boundedCouncilName(oldName);
        String newCouncil = boundedCouncilName(cleanNew);
        boolean changed = false;
        for (var p : List.copyOf(state.polities.values())) {
            if (!matchesSettlementPolity(p, settlementId)) continue;
            boolean renameDisplay = (oldName != null && !oldName.isBlank() && p.displayName().equals(oldName))
                    || p.origin() == PolityModel.PolityOrigin.INDEPENDENT_COUNCIL
                    || p.origin() == PolityModel.PolityOrigin.EXTERNAL_CLAIM;
            String nextDisplay = renameDisplay ? cleanNew : p.displayName();
            boolean renameLeader = !oldCouncil.isEmpty() && p.leaderName().equals(oldCouncil);
            String nextLeader = renameLeader ? newCouncil : p.leaderName();
            if (!nextDisplay.equals(p.displayName()) || !nextLeader.equals(p.leaderName())) {
                state.polities.put(p.id(), p.withIdentity(nextDisplay, nextLeader, p.kingdomId(), p.revision() + 1L));
                changed = true;
            }
        }
        return changed;
    }

    public static boolean syncSettlementKingdom(WarfareState state, UUID settlementId, String newKingdomId) {
        if (state == null || settlementId == null || newKingdomId == null || newKingdomId.isBlank()) return false;
        String boundedKingdom = WarfareIds.requireNamespaced(newKingdomId, "kingdomId");
        boolean changed = false;
        for (var p : List.copyOf(state.polities.values())) {
            if (!matchesSettlementPolity(p, settlementId)) continue;
            if (!boundedKingdom.equals(p.kingdomId())) {
                state.polities.put(p.id(), p.withIdentity(p.displayName(), p.leaderName(), boundedKingdom, p.revision() + 1L));
                changed = true;
            }
        }
        return changed;
    }

    static String boundedCouncilName(String settlementName) {
        String clean = settlementName == null ? "" : settlementName.strip();
        String prefix = clean.length() > 72 ? clean.substring(0, 72).strip() : clean;
        return prefix.isEmpty() ? "Council" : prefix + " Council";
    }

    public HealthReport healthReport() {
        requireServerThread();
        WarfareStateData data = store();
        WarfareState s = data.current();
        var policy = effectivePolicy();
        int activeGrants = 0;
        for (var g : s.grants.values()) {
            if (g.isActiveAt(s.clock.simTick())) activeGrants++;
        }
        int openPetitions = 0;
        for (var p : s.petitions.values()) {
            if (p.state() == PolityModel.GovernancePetitionState.OPEN
                    || p.state() == PolityModel.GovernancePetitionState.UNDER_REVIEW) {
                openPetitions++;
            }
        }
        return new HealthReport(
                data.writable(),
                data.diagnostic(),
                policy.preset().name(),
                policy.source(),
                policy.diagnostics(),
                WarfareDefinitions.active().rulesetHash(),
                s.clock.simTick(),
                s.clock.dayNumber(),
                s.clock.paused(),
                s.polities.size(),
                s.settlements.size(),
                activeGrants,
                openPetitions,
                s.revision);
    }

    private boolean isPoliticsAuthorized(ServerPlayer actor, String kingdomId, Politics.Permission permission) {
        try {
            PoliticalService politics = KingdomsPoliticsApi.get(server);
            return politics.authorized(actor, kingdomId, permission);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private String resolveActorName(UUID actorId, String fallback) {
        if (actorId != null && server != null) {
            ServerPlayer online = server.getPlayerList().getPlayer(actorId);
            if (online != null) {
                return boundName(online.getGameProfile().getName(), fallback);
            }
            var cache = server.getProfileCache();
            if (cache != null) {
                var cached = cache.get(actorId).map(com.mojang.authlib.GameProfile::getName).orElse(null);
                if (cached != null && !cached.isBlank()) {
                    return boundName(cached, fallback);
                }
            }
        }
        return boundName(fallback, "Council");
    }

    private static String boundName(String candidate, String fallback) {
        String raw = (candidate == null || candidate.isBlank()) ? fallback : candidate.strip();
        if (raw == null || raw.isBlank()) raw = "Council";
        return raw.length() > 80 ? raw.substring(0, 80).strip() : raw;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) {
            throw new IllegalStateException("WarfareCommandService must run on the server thread");
        }
    }
}
