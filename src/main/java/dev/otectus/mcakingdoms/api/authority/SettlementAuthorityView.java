package dev.otectus.mcakingdoms.api.authority;

import javax.annotation.Nullable;
import java.util.UUID;

/**
 * Immutable read-only snapshot of a player's effective authority in an MCA: Kingdoms settlement.
 * Works identically in both Full (Living Realms) and Standalone builds.
 */
public record SettlementAuthorityView(
        boolean settlementFound,
        @Nullable UUID canonicalSettlementId,
        String settlementName,
        String actingRole,
        boolean hasLocalAuthority,
        boolean hasRealmAuthority,
        boolean canManageStores,
        boolean canBuildOrSurvey,
        boolean canRegisterBuildings,
        boolean canManageMilitarySites,
        boolean externalLocalOwner) {

    public static final SettlementAuthorityView NONE = new SettlementAuthorityView(
            false, null, "", "NONE", false, false, false, false, false, false, false);
}
