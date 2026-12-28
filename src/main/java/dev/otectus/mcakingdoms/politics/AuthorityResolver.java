package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalService;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge;
import dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop;
import dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.interaction.Names;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Single read-only server authority resolver for hubs, steward briefings, recommendations and companion adapters (A1).
 * Unifies canonical settlements, MCA Capitals sovereign records, active/dormant/interregnum legacy governments,
 * Townstead external local ownership, and optional Living Realms court/fiscal snapshots without referencing any
 * {@code realm.*} class directly.
 */
public final class AuthorityResolver {
    private AuthorityResolver() {
    }

    public enum ResolutionState {
        /** Owning settlement/political records could not be read on this server. */
        UNAVAILABLE,
        /** No canonical settlement matches the requested place. */
        UNLINKED,
        /** Settlement is linked and readable, but this viewer holds no active authority there. */
        NO_AUTHORITY,
        /** Settlement is linked and this viewer holds verified active authority in scope. */
        KNOWN
    }

    public enum ActingRole {
        NONE,
        OFFICIAL,
        LOCAL_STEWARD,
        REGENT,
        LEADER,
        SOVEREIGN
    }

    /** Read-only projection of a live governing MCA Capitals capital applicable to this settlement or kingdom. */
    public record CapitalsCrownInfo(
            UUID capitalId,
            UUID sovereignId,
            String sovereignName,
            boolean playerSovereign,
            boolean governsThisSettlement,
            boolean governsKingdom) {
        public CapitalsCrownInfo {
            sovereignName = sovereignName == null ? "" : sovereignName;
        }
    }

    public record OfficeSummary(
            String officeKey,
            String definitionId,
            UUID settlementScope,
            boolean realmWide,
            UUID holderId,
            String holderName,
            boolean holderIsPlayer,
            boolean activeHere) { }

    public record Snapshot(
            ResolutionState state,
            boolean settlementKnown,
            UUID canonicalSettlementId,
            String settlementName,
            ResourceLocation kingdomId,
            Politics.State governmentState,
            boolean governmentDormant,
            UUID politicalCapital,
            boolean externalLocalOwner,
            String externalOwnerName,
            OfficeSummary leaderOffice,
            List<OfficeSummary> viewerOffices,
            boolean viewerIsRegent,
            UUID regentId,
            String regentName,
            long regencyExpiresAt,
            ActingRole actingRole,
            boolean viewerHasLocalAuthority,
            boolean viewerHasRealmAuthority,
            boolean politicalAvailable,
            OptionalRealmsHook.RealmsAuthoritySnapshot realms) {

        public boolean hasSettlement() {
            return canonicalSettlementId != null && settlementKnown;
        }
    }

    public static Snapshot resolve(MinecraftServer server, ServerPlayer viewer, UUID settlementId) {
        if (server == null || !server.isSameThread()) {
            return unavailable(settlementId);
        }
        OptionalRealmsHook.RealmsAuthoritySnapshot realms;
        try {
            realms = OptionalRealmsHook.get().realmsAuthoritySnapshot(server, viewer, settlementId);
        } catch (RuntimeException failure) {
            realms = OptionalRealmsHook.RealmsAuthoritySnapshot.unavailable();
        }
        if (settlementId == null) {
            return new Snapshot(ResolutionState.UNLINKED, false, null, "", null, null, false, null,
                    false, "", null, List.of(), false, null, "", 0L, ActingRole.NONE, false, false, true, realms);
        }

        var api = McaKingdomsApi.get(server);
        UUID canonical = api.resolveSettlementId(settlementId);
        Optional<SettlementView> settlementOpt = api.getSettlement(canonical);
        if (settlementOpt.isEmpty()) {
            return new Snapshot(ResolutionState.UNLINKED, false, null, "", null, null, false, null,
                    false, "", null, List.of(), false, null, "", 0L, ActingRole.NONE, false, false, true, realms);
        }

        SettlementView settlement = settlementOpt.get();
        String kingdom = settlement.kingdomId().toString();
        Politics.Government gov = null;
        PoliticalTransition.Regency regency = null;
        boolean profileAvailable = false;
        boolean politicalAvailable = true;
        Predicate<String> officeDefAvailable = def -> true;
        try {
            PoliticalService pol = KingdomsPoliticsApi.get(server);
            gov = pol.government(kingdom).orElse(null);
            profileAvailable = gov != null && gov.state() != Politics.State.DORMANT && pol.isProfileAvailable(gov.profileId());
            regency = pol.regency(kingdom).orElse(null);
            officeDefAvailable = pol::isProfileAvailable;
        } catch (RuntimeException unavailable) {
            politicalAvailable = false;
        }

        boolean externalRefused = false;
        String externalOwner = "";
        try {
            if (TownsteadAuthority.localRefusal(server, settlement.id()).isPresent()) {
                externalRefused = true;
                externalOwner = "Townstead";
            }
        } catch (RuntimeException ignored) { }

        CapitalsCrownInfo capitalsCrown = null;
        final boolean sharedRealm = gov != null || "LEGACY_KINGDOM".equals(realms.realmOrigin());
        try {
            if (!CapitalsInterop.legacyAllReadOnly()) {
                CapitalsInterop interop = CapitalsInterop.get(server);
                if (!CapitalsBridge.capabilities().readable()) {
                    if (interop.hasUnreleasedCapitalsLockForSettlement(settlement.id(), sharedRealm)) {
                        // Fail closed when MCA Capitals was uninstalled while a MAPPED/FORCE_CAPITALS binding remains unreleased.
                        capitalsCrown = new CapitalsCrownInfo(null, null, "", false, true, sharedRealm);
                    }
                } else {
                    boolean quarantined = interop.isSettlementQuarantined(settlement.id());
                    boolean degraded = interop.isReadDegraded();
                    if (quarantined || degraded) {
                        boolean lockedHere = quarantined || (sharedRealm && !interop.isForcedNativeForKingdom(kingdom))
                                || (!interop.isForcedNativeForSettlement(settlement.id())
                                && dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.get(server).bindings().values().stream()
                                .anyMatch(b -> b.status() != dev.otectus.mcakingdoms.compat.capitals.CapitalsSavedData.Status.RELEASED
                                        && settlement.id().equals(b.settlement())));
                        if (lockedHere) {
                            // Fail closed on contested/degraded external crown: suppress legacy crown grant while keeping civic offices intact.
                            capitalsCrown = new CapitalsCrownInfo(null, null, "", false, true, sharedRealm);
                        }
                    } else {
                        Optional<CapitalsBridge.CapitalView> directCap = interop.activeCapitalForSettlement(settlement.id());
                        Optional<CapitalsBridge.CapitalView> kingdomCap = interop.activeCrownOf(kingdom);
                        CapitalsBridge.CapitalView chosen = directCap.or(() -> sharedRealm ? kingdomCap : Optional.empty()).orElse(null);
                        if (chosen != null) {
                            boolean governsThis = directCap.isPresent() && directCap.get().id().equals(chosen.id());
                            boolean governsKingdom = kingdomCap.isPresent() && kingdomCap.get().id().equals(chosen.id());
                            capitalsCrown = new CapitalsCrownInfo(
                                    chosen.id(),
                                    chosen.effectiveSovereignId(),
                                    chosen.sovereignName(server),
                                    chosen.effectivePlayerSovereign(server),
                                    governsThis,
                                    governsKingdom);
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) { }

        long gameTime = 0L;
        try {
            if (server.overworld() != null) gameTime = server.overworld().getGameTime();
        } catch (RuntimeException ignored) { }

        UUID viewerId = viewer == null ? null : viewer.getUUID();
        Function<UUID, String> personNames = id -> id == null ? "" : Names.person(server, id);
        return resolveFromData(settlement, gov, profileAvailable, regency, gameTime, externalRefused, externalOwner,
                politicalAvailable, officeDefAvailable, api::resolveSettlementId, personNames, realms, viewerId, capitalsCrown);
    }

    /** Backward-compatible pure resolver overload without MCA Capitals context. */
    public static Snapshot resolveFromData(
            SettlementView settlement,
            Politics.Government government,
            boolean profileAvailable,
            PoliticalTransition.Regency regency,
            long gameTime,
            boolean externalLocalRefusal,
            String externalOwnerName,
            boolean politicalAvailable,
            Predicate<String> officeDefinitionAvailable,
            Function<UUID, UUID> canonicalResolver,
            Function<UUID, String> personNames,
            OptionalRealmsHook.RealmsAuthoritySnapshot realms,
            UUID viewerId) {
        return resolveFromData(settlement, government, profileAvailable, regency, gameTime, externalLocalRefusal,
                externalOwnerName, politicalAvailable, officeDefinitionAvailable, canonicalResolver, personNames,
                realms, viewerId, null);
    }

    /**
     * Pure read-only resolver for both live server state and standalone unit tests.
     * Never infers civic authority from culture, homeland, faction standing, guild titles, military command, or operator rank.
     */
    public static Snapshot resolveFromData(
            SettlementView settlement,
            Politics.Government government,
            boolean profileAvailable,
            PoliticalTransition.Regency regency,
            long gameTime,
            boolean externalLocalRefusal,
            String externalOwnerName,
            boolean politicalAvailable,
            Predicate<String> officeDefinitionAvailable,
            Function<UUID, UUID> canonicalResolver,
            Function<UUID, String> personNames,
            OptionalRealmsHook.RealmsAuthoritySnapshot realms,
            UUID viewerId,
            CapitalsCrownInfo capitalsCrown) {

        OptionalRealmsHook.RealmsAuthoritySnapshot safeRealms = realms == null
                ? OptionalRealmsHook.RealmsAuthoritySnapshot.absent()
                : realms;

        if (settlement == null) {
            ResolutionState state = !politicalAvailable && safeRealms.status() == OptionalRealmsHook.ModuleStatus.UNAVAILABLE
                    ? ResolutionState.UNAVAILABLE : ResolutionState.UNLINKED;
            return new Snapshot(state, false, null, "", null, null, false, null,
                    false, "", null, List.of(), false, null, "", 0L, ActingRole.NONE, false, false, politicalAvailable, safeRealms);
        }

        UUID canonical = canonicalResolver.apply(settlement.id());
        Politics.State rawState = government == null ? null : government.state();
        boolean dormant = government != null && (rawState == Politics.State.DORMANT || !profileAvailable);
        Politics.State effectiveState = dormant ? Politics.State.DORMANT : rawState;
        UUID politicalCapital = government != null && government.capital() != null
                ? canonicalResolver.apply(government.capital()) : null;

        OfficeSummary leaderSummary = null;
        List<OfficeSummary> viewerOffices = new ArrayList<>();
        boolean viewerHasLocalLegacy = false;
        boolean viewerHasRealmLegacy = false;
        boolean viewerIsLegacySovereign = false;
        boolean viewerIsLegacyOfficial = false;
        boolean viewerIsLegacyLocalSteward = false;

        boolean capitalsActive = capitalsCrown != null && (capitalsCrown.governsThisSettlement() || capitalsCrown.governsKingdom());
        boolean viewerIsCapitalsSovereign = capitalsActive
                && capitalsCrown.playerSovereign()
                && viewerId != null
                && viewerId.equals(capitalsCrown.sovereignId());

        if (capitalsActive && capitalsCrown.sovereignId() != null) {
            String capName = !capitalsCrown.sovereignName().isBlank()
                    ? capitalsCrown.sovereignName()
                    : personNames.apply(capitalsCrown.sovereignId());
            leaderSummary = new OfficeSummary(
                    "capitals:sovereign",
                    GovernmentActionPolicy.LEADER,
                    capitalsCrown.governsKingdom() ? null : canonical,
                    capitalsCrown.governsKingdom(),
                    capitalsCrown.sovereignId(),
                    capName,
                    capitalsCrown.playerSovereign(),
                    true);
        }

        if (government != null && !dormant) {
            Politics.Office leader = government.offices().get(GovernmentActionPolicy.LEADER);
            if (leaderSummary == null && !capitalsActive && effectiveState == Politics.State.ACTIVE
                    && leader != null && leader.holder() != null && leader.settlement() == null
                    && officeDefinitionAvailable.test(leader.definitionId())) {
                boolean isPlayer = leader.holder().kind() == Politics.Kind.PLAYER;
                String holderName = personNames.apply(leader.holder().id());
                leaderSummary = new OfficeSummary(GovernmentActionPolicy.LEADER, leader.definitionId(),
                        null, true, leader.holder().id(), holderName, isPlayer, true);
            }

            if (viewerId != null) {
                for (var entry : government.offices().entrySet()) {
                    Politics.Office office = entry.getValue();
                    if (office == null || office.holder() == null) continue;
                    if (!viewerId.equals(office.holder().id()) || office.holder().kind() != Politics.Kind.PLAYER) continue;
                    if (!officeDefinitionAvailable.test(office.definitionId())) continue;
                    // When Capitals actively governs the crown, a stale legacy leader who is not the Capitals sovereign does not claim crown authority.
                    if (capitalsActive && GovernmentActionPolicy.LEADER.equals(office.definitionId())
                            && (capitalsCrown.sovereignId() == null || !viewerId.equals(capitalsCrown.sovereignId()))) {
                        continue;
                    }

                    boolean realmWide = office.settlement() == null;
                    UUID scope = realmWide ? null : canonicalResolver.apply(office.settlement());
                    boolean activeHere = realmWide
                            || (canonical != null && canonical.equals(scope) && !externalLocalRefusal);
                    String holderName = personNames.apply(office.holder().id());
                    viewerOffices.add(new OfficeSummary(entry.getKey(), office.definitionId(), scope, realmWide,
                            office.holder().id(), holderName, true, activeHere));

                    if (realmWide) {
                        viewerHasRealmLegacy = true;
                        if (GovernmentActionPolicy.LEADER.equals(office.definitionId()) && effectiveState == Politics.State.ACTIVE) {
                            viewerIsLegacySovereign = true;
                        } else {
                            viewerIsLegacyOfficial = true;
                        }
                        if (!externalLocalRefusal) {
                            viewerHasLocalLegacy = true;
                        }
                    } else if (activeHere) {
                        viewerHasLocalLegacy = true;
                        viewerIsLegacyLocalSteward = true;
                    }
                }
            }
        }

        if (viewerIsCapitalsSovereign) {
            if (capitalsCrown.governsKingdom()) viewerHasRealmLegacy = true;
            if (!externalLocalRefusal) viewerHasLocalLegacy = true;
        }

        boolean activeRegency = government != null && !dormant && regency != null
                && regency.active() && gameTime < regency.expiresAt() && regency.regent() != null;
        UUID regentId = activeRegency ? regency.regent().id() : null;
        String regentName = activeRegency ? personNames.apply(regentId) : "";
        long regencyExpiresAt = activeRegency ? regency.expiresAt() : 0L;
        boolean viewerIsRegent = activeRegency && viewerId != null
                && viewerId.equals(regency.regent().id())
                && regency.regent().kind() == Politics.Kind.PLAYER;
        if (viewerIsRegent) {
            viewerHasRealmLegacy = true;
            if (!externalLocalRefusal) viewerHasLocalLegacy = true;
        }

        // Also account for native Living Realms authority when present & not suppressed by a dormant legacy government.
        boolean realmsReady = safeRealms.status() == OptionalRealmsHook.ModuleStatus.READY;
        boolean realmsNativeOrigin = realmsReady && !"LEGACY_KINGDOM".equals(safeRealms.realmOrigin()) && !safeRealms.realmOrigin().isEmpty();
        boolean viewerIsNativeRuler = realmsNativeOrigin && safeRealms.viewerIsRuler() && !externalLocalRefusal;
        boolean viewerIsNativeRegent = realmsNativeOrigin && safeRealms.viewerIsRegent() && !externalLocalRefusal;
        boolean viewerIsNativeOfficial = realmsNativeOrigin && safeRealms.viewerIsOfficial() && !externalLocalRefusal;

        if (leaderSummary == null && !capitalsActive && realmsNativeOrigin && safeRealms.rulerId() != null) {
            leaderSummary = new OfficeSummary("court:ruler", "court:ruler",
                    safeRealms.realmSettlementCount() <= 1 ? canonical : null,
                    safeRealms.realmSettlementCount() > 1,
                    safeRealms.rulerId(), safeRealms.rulerName(), safeRealms.rulerIsPlayer(), true);
        }

        boolean viewerHasRealmAuthority = viewerHasRealmLegacy || (viewerIsNativeRuler && safeRealms.realmSettlementCount() > 1);
        boolean viewerHasLocalAuthority = viewerHasLocalLegacy || viewerIsNativeRuler || viewerIsNativeRegent || viewerIsNativeOfficial;

        ActingRole actingRole;
        if (viewerIsCapitalsSovereign) {
            actingRole = (capitalsCrown.governsKingdom() || safeRealms.realmSettlementCount() > 1)
                    ? ActingRole.SOVEREIGN : ActingRole.SOVEREIGN;
        } else if (viewerIsLegacySovereign || (viewerIsNativeRuler && safeRealms.realmSettlementCount() > 1)) {
            actingRole = ActingRole.SOVEREIGN;
        } else if (viewerIsNativeRuler) {
            actingRole = ActingRole.LEADER;
        } else if (viewerIsRegent || viewerIsNativeRegent) {
            actingRole = ActingRole.REGENT;
        } else if (viewerIsLegacyOfficial || viewerIsNativeOfficial) {
            actingRole = ActingRole.OFFICIAL;
        } else if (viewerIsLegacyLocalSteward) {
            actingRole = ActingRole.LOCAL_STEWARD;
        } else {
            actingRole = ActingRole.NONE;
        }

        ResolutionState state;
        if (!politicalAvailable && safeRealms.status() == OptionalRealmsHook.ModuleStatus.UNAVAILABLE && !capitalsActive) {
            state = ResolutionState.UNAVAILABLE;
        } else if (viewerHasLocalAuthority || viewerHasRealmAuthority) {
            state = ResolutionState.KNOWN;
        } else {
            state = ResolutionState.NO_AUTHORITY;
        }

        return new Snapshot(
                state,
                true,
                canonical,
                settlement.displayName(),
                settlement.kingdomId(),
                effectiveState,
                dormant,
                politicalCapital,
                externalLocalRefusal,
                externalOwnerName == null ? "" : externalOwnerName,
                leaderSummary,
                List.copyOf(viewerOffices),
                viewerIsRegent || viewerIsNativeRegent,
                regentId,
                regentName,
                regencyExpiresAt,
                actingRole,
                viewerHasLocalAuthority,
                viewerHasRealmAuthority,
                politicalAvailable,
                safeRealms);
    }

    private static Snapshot unavailable(UUID settlementId) {
        return new Snapshot(ResolutionState.UNAVAILABLE, false, settlementId, "", null, null, false, null,
                false, "", null, List.of(), false, null, "", 0L, ActingRole.NONE, false, false, false,
                OptionalRealmsHook.RealmsAuthoritySnapshot.unavailable());
    }
}
