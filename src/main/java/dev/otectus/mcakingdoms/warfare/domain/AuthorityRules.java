package dev.otectus.mcakingdoms.warfare.domain;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure capability and authority evaluator implementing role scopes, spending caps,
 * revocation, offline regent restrictions, and most-restrictive-authority precedence (§4).
 */
public final class AuthorityRules {
    private AuthorityRules() {
    }

    public enum Role {
        VISITOR,
        RESIDENT,
        VOLUNTEER,
        REGULAR,
        OFFICER_CANDIDATE,
        CAPTAIN,
        QUARTERMASTER,
        MARSHAL,
        ENVOY,
        REGENT,
        RULER,
        COUNCIL_MEMBER
    }

    public enum Permission {
        VIEW_PUBLIC_WARNINGS,
        SEEK_REFUGE,
        OFFER_SUPPLIES,
        CARRY_OFFERS,
        VOLUNTEER_SERVICE,
        MEDIATE,
        ACCEPT_CONTRACT,
        MANAGE_ASSIGNED_SQUAD,
        SET_FORMATION,
        ACCEPT_OBJECTIVE,
        WITHDRAW_COMPANY,
        RESERVE_SUPPLIES,
        POST_WORK,
        DISPATCH_CONVOY,
        REQUEST_EMERGENCY_FUNDS,
        ALLOCATE_COMPANIES,
        SET_FRONT,
        ORDER_RELIEF,
        ACCEPT_LOCAL_SURRENDER,
        PROPOSE_TERMS,
        EXERCISE_REGENT_MANDATE,
        DECLARE_WAR,
        LEVY_LIMITS,
        SET_BUDGET,
        RATIFY_PEACE,
        APPOINT_OFFICER,
        FORM_ALLIANCE,
        TRANSFER_SOVEREIGNTY
    }

    public enum CommandMode {
        DIRECT,
        DELEGATED,
        STANDING_ORDER
    }

    public enum DisconnectFallback {
        REGROUP_AND_DEFEND,
        HOLD_STATION,
        SAFE_WITHDRAW
    }

    public record AuthorityGrant(
            UUID grantId,
            UUID actorId,
            UUID issuerId,
            UUID polityId,
            Role role,
            Set<Permission> permissions,
            Set<UUID> scopedSettlements,
            Set<UUID> scopedCompanies,
            long spendingCap,
            long effectiveTick,
            long expiresTick,
            long issuedAtRevision,
            boolean revoked,
            long revokedAtRevision,
            String revokeReasonKey) {
        public AuthorityGrant {
            Objects.requireNonNull(grantId, "grantId");
            Objects.requireNonNull(actorId, "actorId");
            Objects.requireNonNull(issuerId, "issuerId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(role, "role");
            permissions = Set.copyOf(Objects.requireNonNull(permissions, "permissions"));
            scopedSettlements = Set.copyOf(scopedSettlements == null ? Set.of() : scopedSettlements);
            scopedCompanies = Set.copyOf(scopedCompanies == null ? Set.of() : scopedCompanies);
            if (effectiveTick < 0 || (expiresTick >= 0 && expiresTick < effectiveTick)
                    || issuedAtRevision < 0 || revokedAtRevision < 0) {
                throw new IllegalArgumentException("Invalid grant timestamps/revisions");
            }
            revokeReasonKey = WarfareIds.boundedOrEmpty(revokeReasonKey, 128, "revokeReasonKey");
            if (isSovereignPrivilegePresent(permissions) && role != Role.RULER && role != Role.COUNCIL_MEMBER) {
                throw new IllegalArgumentException("Role " + role + " cannot hold sovereign-only permissions");
            }
        }

        public boolean isActiveAt(long simTick) {
            return !revoked && simTick >= effectiveTick && (expiresTick < 0L || simTick < expiresTick);
        }

        public boolean coversSettlement(UUID settlementId) {
            return settlementId == null || scopedSettlements.isEmpty() || scopedSettlements.contains(settlementId);
        }

        public boolean coversCompany(UUID companyId) {
            return companyId == null || scopedCompanies.isEmpty() || scopedCompanies.contains(companyId);
        }

        public boolean coversSpend(long amount) {
            return amount <= 0L || spendingCap < 0L || amount <= spendingCap;
        }

        public AuthorityGrant revoke(long revision, String reasonKey) {
            return new AuthorityGrant(grantId, actorId, issuerId, polityId, role, permissions, scopedSettlements,
                    scopedCompanies, spendingCap, effectiveTick, expiresTick, issuedAtRevision, true, revision, reasonKey);
        }
    }

    public record AuthorityRequest(
            UUID actorId,
            UUID polityId,
            UUID settlementId,
            UUID companyId,
            Permission permission,
            long requestedSpend,
            boolean actorOnline,
            boolean duringSuccessionOrCapture,
            boolean offlineRegentAction) {
        public AuthorityRequest {
            Objects.requireNonNull(actorId, "actorId");
            Objects.requireNonNull(polityId, "polityId");
            Objects.requireNonNull(permission, "permission");
            if (requestedSpend < 0L) throw new IllegalArgumentException("requestedSpend cannot be negative");
        }
    }

    public record AuthorityDecision(
            boolean allowed,
            String reasonKey,
            String approverHint,
            long currentRevision) {
        public static AuthorityDecision allow(long revision) {
            return new AuthorityDecision(true, "", "", revision);
        }

        public static AuthorityDecision deny(String reasonKey, String approverHint, long revision) {
            return new AuthorityDecision(false, reasonKey, approverHint == null ? "" : approverHint, revision);
        }
    }

    public static Set<Permission> defaultPermissionsFor(Role role) {
        EnumSet<Permission> p = EnumSet.of(Permission.VIEW_PUBLIC_WARNINGS, Permission.SEEK_REFUGE);
        switch (role) {
            case VISITOR, RESIDENT -> {
                p.add(Permission.OFFER_SUPPLIES);
                p.add(Permission.CARRY_OFFERS);
                p.add(Permission.VOLUNTEER_SERVICE);
                p.add(Permission.MEDIATE);
            }
            case VOLUNTEER, REGULAR, OFFICER_CANDIDATE -> {
                p.addAll(defaultPermissionsFor(Role.RESIDENT));
                p.add(Permission.ACCEPT_CONTRACT);
            }
            case CAPTAIN -> {
                p.addAll(defaultPermissionsFor(Role.REGULAR));
                p.add(Permission.MANAGE_ASSIGNED_SQUAD);
                p.add(Permission.SET_FORMATION);
                p.add(Permission.ACCEPT_OBJECTIVE);
                p.add(Permission.WITHDRAW_COMPANY);
            }
            case QUARTERMASTER -> {
                p.addAll(defaultPermissionsFor(Role.REGULAR));
                p.add(Permission.RESERVE_SUPPLIES);
                p.add(Permission.POST_WORK);
                p.add(Permission.DISPATCH_CONVOY);
                p.add(Permission.REQUEST_EMERGENCY_FUNDS);
            }
            case MARSHAL -> {
                p.addAll(defaultPermissionsFor(Role.CAPTAIN));
                p.add(Permission.ALLOCATE_COMPANIES);
                p.add(Permission.SET_FRONT);
                p.add(Permission.ORDER_RELIEF);
                p.add(Permission.ACCEPT_LOCAL_SURRENDER);
            }
            case ENVOY -> {
                p.addAll(defaultPermissionsFor(Role.RESIDENT));
                p.add(Permission.PROPOSE_TERMS);
            }
            case REGENT -> {
                p.addAll(defaultPermissionsFor(Role.MARSHAL));
                p.add(Permission.PROPOSE_TERMS);
                p.add(Permission.EXERCISE_REGENT_MANDATE);
                p.add(Permission.LEVY_LIMITS);
                p.add(Permission.SET_BUDGET);
                p.add(Permission.APPOINT_OFFICER);
            }
            case RULER, COUNCIL_MEMBER -> {
                p.addAll(EnumSet.allOf(Permission.class));
            }
        }
        return Set.copyOf(p);
    }

    private static boolean isSovereignPrivilegePresent(Set<Permission> permissions) {
        return permissions.contains(Permission.DECLARE_WAR)
                || permissions.contains(Permission.RATIFY_PEACE)
                || permissions.contains(Permission.FORM_ALLIANCE)
                || permissions.contains(Permission.TRANSFER_SOVEREIGNTY);
    }

    /**
     * Evaluates an order or state change under the most restrictive controlling authority rule.
     */
    public static AuthorityDecision evaluate(
            AuthorityRequest request,
            List<AuthorityGrant> actorGrants,
            boolean legalGovernmentAllows,
            boolean providerVetoed,
            boolean capitalProtected,
            long simTick,
            long currentRevision,
            String approverHint) {
        if (providerVetoed) {
            return AuthorityDecision.deny("warfare.mcakingdoms.authority.provider_veto", approverHint, currentRevision);
        }
        if (capitalProtected && (request.permission() == Permission.TRANSFER_SOVEREIGNTY
                || request.permission() == Permission.DECLARE_WAR)) {
            return AuthorityDecision.deny("warfare.mcakingdoms.authority.capital_protected", approverHint, currentRevision);
        }
        if (!legalGovernmentAllows) {
            return AuthorityDecision.deny("warfare.mcakingdoms.authority.government_refused", approverHint, currentRevision);
        }
        if (request.duringSuccessionOrCapture()) {
            return AuthorityDecision.deny("warfare.mcakingdoms.authority.suspended_succession", approverHint, currentRevision);
        }
        if (request.offlineRegentAction() && (request.permission() == Permission.DECLARE_WAR
                || request.permission() == Permission.TRANSFER_SOVEREIGNTY
                || request.requestedSpend() > 0L)) {
            return AuthorityDecision.deny("warfare.mcakingdoms.authority.regent_offline_limit", approverHint, currentRevision);
        }

        boolean foundActorGrant = false;
        boolean expiredOrRevoked = false;
        for (AuthorityGrant grant : actorGrants) {
            if (!grant.actorId().equals(request.actorId()) || !grant.polityId().equals(request.polityId())) {
                continue;
            }
            foundActorGrant = true;
            if (!grant.isActiveAt(simTick)) {
                expiredOrRevoked = true;
                continue;
            }
            if (!grant.permissions().contains(request.permission())) continue;
            if (!grant.coversSettlement(request.settlementId())) continue;
            if (!grant.coversCompany(request.companyId())) continue;
            if (!grant.coversSpend(request.requestedSpend())) {
                return AuthorityDecision.deny("warfare.mcakingdoms.authority.over_budget", approverHint, currentRevision);
            }
            return AuthorityDecision.allow(currentRevision);
        }
        if (expiredOrRevoked) {
            return AuthorityDecision.deny("warfare.mcakingdoms.authority.grant_revoked_or_expired", approverHint, currentRevision);
        }
        return AuthorityDecision.deny(
                foundActorGrant ? "warfare.mcakingdoms.authority.insufficient_scope"
                        : "warfare.mcakingdoms.authority.no_grant",
                approverHint,
                currentRevision);
    }
}
