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

    /** Enrolls or updates a settlement profile durably; uses recognized civic governance if active, otherwise an independent council. */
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

        WarfareState next = data.snapshot();
        long simTick = next.clock.simTick();
        var policy = effectivePolicy();
        next.effectivePreset = policy.preset().name();
        next.effectiveConfigSource = policy.source();
        next.rulesetHash = WarfareDefinitions.active().rulesetHash();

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

        if (civic.isPresent()) {
            var cv = civic.get();
            polityId = cv.realmId();
            origin = PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT;
            polityName = cv.realmName().isBlank() ? settlement.displayName() : cv.realmName();
            leaderId = cv.rulerId() != null ? cv.rulerId() : WarfareIds.councilLeaderId(settlement.id());
            leaderName = cv.rulerName().isBlank() ? settlement.displayName() + " Council" : cv.rulerName();
            npcRuled = cv.npcRuled();
            if (cv.adults() > 0 && !census.verified()) {
                effectiveCensus = new PolityModel.CensusSnapshot(
                        true, cv.residents(), cv.adults(), Math.max(1, cv.adults() / 3),
                        cv.nutritionAvailable(), cv.treasuryValue(), "civic_bridge", simTick);
            }
        } else {
            polityId = WarfareIds.polityForSettlement(settlement.id());
            origin = PolityModel.PolityOrigin.INDEPENDENT_COUNCIL;
            polityName = settlement.displayName();
            leaderId = WarfareIds.councilLeaderId(settlement.id());
            leaderName = settlement.displayName() + " Council";
            npcRuled = true;
        }

        String normalizedExternal = WarfareIds.boundedOrEmpty(externalClaimId, 128, "externalClaimId");
        if (!normalizedExternal.isEmpty() && civic.isEmpty()) {
            origin = PolityModel.PolityOrigin.EXTERNAL_CLAIM;
        }

        String defaultDoctrine = "mcakingdoms:balanced";
        String profileDefId = "mcakingdoms:default";
        String kingdomStr = settlement.kingdomId().toString();
        int protDays = WarfareConfig.get(WarfareConfig.NativeWarfare.FOUNDING_PROTECTION_DAYS, 3);

        PolityModel.Polity existingPolity = next.polities.get(polityId);
        PolityModel.ProtectionFlags protection = existingPolity != null
                ? existingPolity.protection()
                : PolityModel.ProtectionFlags.founding(simTick, protDays);

        if (existingPolity == null) {
            PolityModel.Polity created = new PolityModel.Polity(
                    polityId, polityName, origin, kingdomStr, "", settlement.id(),
                    Set.of(settlement.id()), leaderId, leaderName, npcRuled,
                    PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                    defaultDoctrine, profileDefId, Set.of(), null, List.of(),
                    PolityModel.ControlMode.SOVEREIGN, protection, simTick, 1L);
            next.polities.put(polityId, created);
            if (!next.grants.values().stream().anyMatch(g -> g.polityId().equals(polityId) && g.actorId().equals(leaderId))) {
                UUID grantId = WarfareIds.deterministic("warfare:grant:founder:" + polityId + ":" + leaderId);
                next.grants.put(grantId, new AuthorityRules.AuthorityGrant(
                        grantId, leaderId, SYSTEM_ACTOR, polityId,
                        origin == PolityModel.PolityOrigin.RECOGNIZED_GOVERNMENT
                                ? AuthorityRules.Role.RULER
                                : AuthorityRules.Role.COUNCIL_MEMBER,
                        AuthorityRules.defaultPermissionsFor(AuthorityRules.Role.COUNCIL_MEMBER),
                        Set.of(), Set.of(), -1L, simTick, -1L, next.revision, false, 0L, ""));
            }
            next.appendHistory(polityId, settlement.id(), "ENROLL_POLITY",
                    "warfare.mcakingdoms.history.polity_enrolled",
                    List.of(polityName, origin.name()), true);
        } else {
            Set<UUID> members = new LinkedHashSet<>(existingPolity.memberSettlementIds());
            if (members.add(settlement.id())) {
                next.polities.put(polityId, existingPolity.withMembersAndSeat(
                        members, existingPolity.seatSettlementId(), existingPolity.revision() + 1L));
            }
        }

        PolityModel.SettlementMilitaryProfile oldProfile = next.settlements.get(settlement.id());
        PolityModel.ProtectionFlags sProt = oldProfile != null ? oldProfile.protection() : protection;
        Set<UUID> safeNeighbors = neighborPolities == null ? Set.of() : neighborPolities;
        if (safeNeighbors.size() > 64) {
            safeNeighbors = safeNeighbors.stream().limit(64).collect(java.util.stream.Collectors.toUnmodifiableSet());
        }
        boolean unchanged = oldProfile != null
                && oldProfile.sovereignPolityId().equals(polityId)
                && oldProfile.census().equals(effectiveCensus)
                && oldProfile.excluded() == excluded
                && oldProfile.pendingMerge() == pendingMerge
                && oldProfile.ruinOrPlaceholder() == ruinOrPlaceholder
                && oldProfile.knownNeighborPolities().equals(safeNeighbors)
                && oldProfile.externalClaimId().equals(normalizedExternal);
        if (unchanged) {
            return CommandResult.success(oldProfile, current.revision);
        }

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
        next.revision = Math.addExact(next.revision, 1L);
        if (requestId != null) {
            next.recordReceipt(new WarfareState.MutationReceipt(
                    requestId, SYSTEM_ACTOR, "ENROLL_SETTLEMENT", true,
                    settlement.id().toString(), "", simTick, next.revision));
        }
        if (!data.commit(server, next)) {
            return CommandResult.refuse("warfare.mcakingdoms.store.write_failed",
                    "Could not save settlement warfare enrollment.",
                    "warfare.mcakingdoms.next.check_disk",
                    "Verify world folder permissions and disk space.",
                    current.revision);
        }
        return CommandResult.success(updated, next.revision);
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
        UUID petitionId = WarfareIds.deterministic("warfare:petition:" + requestId);
        PolityModel.GovernancePetition petition = new PolityModel.GovernancePetition(
                petitionId, resolvedSettlement, profile.sovereignPolityId(),
                petitioner.getUUID(), petitioner.getGameProfile().getName(),
                kind, PETITION_REQUIRED_STANDING, verifiedStanding,
                simTick, Math.addExact(simTick, PETITION_REVIEW_TICKS),
                Math.addExact(simTick, PETITION_EXPIRY_TICKS),
                PolityModel.GovernancePetitionState.OPEN, false, null, "", current.revision + 1L);
        WarfareState next = data.snapshot();
        next.petitions.put(petitionId, petition);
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

    private void requireServerThread() {
        if (!server.isSameThread()) {
            throw new IllegalStateException("WarfareCommandService must run on the server thread");
        }
    }
}
