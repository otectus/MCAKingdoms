package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.api.politics.Politics;

import java.util.*;

/**
 * Closed server-side duty policy for bundled charter offices (0.6.0 §4.1).
 *
 * <p>Keyed strictly by {@code (officeDefinition, canonicalScope, dutyAction)}. None of the new local offices or
 * clerical posts gain {@code APPOINT} or {@code REVIEW}; each duty performs only bounded, verifiable work within its
 * lawful jurisdiction.
 */
public final class OfficeDutyPolicy {
    public static final String HERALD = "mcakingdoms:herald";
    public static final String KEEPER = "mcakingdoms:keeper_of_records";
    public static final String REGISTRAR = GovernmentActionPolicy.REGISTRAR;
    public static final String WORKS_REEVE = GovernmentActionPolicy.WORKS_REEVE;
    public static final String COMMONS_SPEAKER = GovernmentActionPolicy.COMMONS_SPEAKER;

    public enum DutyAction {
        /** Registrar: attach verified registration guidance for a resident or inspect missing residence evidence. */
        REGISTRAR_GUIDE,
        /** Works Reeve: mark one active local public work as priority and post/clear its material request. */
        REEVE_PRIORITIZE_WORK,
        REEVE_CLEAR_PRIORITY,
        /** Speaker for the Commons: sponsor, prioritize, or return one verified local public concern. */
        SPEAKER_SPONSOR_CONCERN,
        SPEAKER_RETURN_CONCERN,
        /** Herald: select one pre-existing public decision for today's announcement or retire it. */
        HERALD_PUBLISH_NOTICE,
        HERALD_RETIRE_NOTICE,
        /** Keeper of Records: index an eligible public decision or link a correction/supersession from history. */
        KEEPER_INDEX_RECORD
    }

    private static final Map<DutyAction, String> REQUIRED_OFFICE = Map.of(
            DutyAction.REGISTRAR_GUIDE, REGISTRAR,
            DutyAction.REEVE_PRIORITIZE_WORK, WORKS_REEVE,
            DutyAction.REEVE_CLEAR_PRIORITY, WORKS_REEVE,
            DutyAction.SPEAKER_SPONSOR_CONCERN, COMMONS_SPEAKER,
            DutyAction.SPEAKER_RETURN_CONCERN, COMMONS_SPEAKER,
            DutyAction.HERALD_PUBLISH_NOTICE, HERALD,
            DutyAction.HERALD_RETIRE_NOTICE, HERALD,
            DutyAction.KEEPER_INDEX_RECORD, KEEPER
    );

    private OfficeDutyPolicy() { }

    public static String requiredOffice(DutyAction action) {
        return REQUIRED_OFFICE.get(Objects.requireNonNull(action));
    }

    public static boolean requiresLocalScope(DutyAction action) {
        String office = requiredOffice(action);
        return GovernmentActionPolicy.isLocalOnlyOffice(office);
    }

    /**
     * Checks whether {@code actor} currently holds the exact office (and canonical settlement scope when local) needed
     * to execute {@code dutyAction}.
     */
    public static boolean permitted(Politics.Government government, Politics.Person actor, DutyAction action,
                                    UUID canonicalScope, java.util.function.Function<UUID, UUID> canonicalResolver,
                                    java.util.function.Predicate<String> definitionAvailable) {
        if (government == null || actor == null || action == null || government.state() != Politics.State.ACTIVE) {
            return false;
        }
        String requiredDef = requiredOffice(action);
        if (requiredDef == null || !definitionAvailable.test(requiredDef)) return false;
        boolean local = requiresLocalScope(action);
        if (local && canonicalScope == null) return false;
        for (Politics.Office office : government.offices().values()) {
            if (!office.definitionId().equals(requiredDef)) continue;
            if (!office.holder().equals(actor)) continue;
            if (!local) return true;
            if (office.settlement() != null && canonicalScope.equals(canonicalResolver.apply(office.settlement()))) {
                return true;
            }
        }
        return false;
    }

    public static Optional<Politics.Office> findHolderOffice(Politics.Government government, String definitionId,
                                                             UUID canonicalScope, java.util.function.Function<UUID, UUID> canonicalResolver) {
        if (government == null || definitionId == null) return Optional.empty();
        for (Politics.Office office : government.offices().values()) {
            if (!office.definitionId().equals(definitionId)) continue;
            if (canonicalScope == null) {
                if (office.settlement() == null) return Optional.of(office);
            } else if (office.settlement() != null && canonicalScope.equals(canonicalResolver.apply(office.settlement()))) {
                return Optional.of(office);
            }
        }
        return Optional.empty();
    }
}
