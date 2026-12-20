package dev.otectus.mcakingdoms.compat.mca;

import dev.otectus.mcakingdoms.politics.AuthorityResolver;

import java.util.*;

/**
 * Pure policy engine for mapping verified MCA: Kingdoms offices and MCA earned ranks into effective MCA Blueprint
 * village ranks and per-field governance permissions (R1-R3).
 *
 * <p>Ranks follow MCA's exact enum order from OUTLAW (0) to MONARCH (5). Never grants permanent promotions, never
 * demotes a higher native/administrative rank, and immediately reflects revocation or regency expiry.
 */
public final class McaRankPolicy {
    private McaRankPolicy() {
    }

    /** Exact MCA 7.x Rank ordering; indices match {@code net.conczin.mca.resources.Rank.ordinal()}. */
    public enum McaRank {
        OUTLAW, PEASANT, MERCHANT, NOBLE, MAYOR, MONARCH;

        public boolean isAtLeast(McaRank required) {
            return required != null && this.ordinal() >= required.ordinal();
        }

        public McaRank promote() {
            int next = ordinal() + 1;
            McaRank[] all = values();
            return next < all.length ? all[next] : MONARCH;
        }

        public String mcaTranslationKey() {
            return "mca.rank." + name().toLowerCase(Locale.ROOT);
        }

        public String fallbackLabel() {
            String low = name().toLowerCase(Locale.ROOT);
            return Character.toUpperCase(low.charAt(0)) + low.substring(1);
        }

        public static Optional<McaRank> fromName(String raw) {
            if (raw == null || raw.isBlank()) return Optional.empty();
            try {
                return Optional.of(McaRank.valueOf(raw.strip().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                return Optional.empty();
            }
        }

        public static Optional<McaRank> fromOrdinal(int ordinal) {
            McaRank[] all = values();
            return ordinal >= 0 && ordinal < all.length ? Optional.of(all[ordinal]) : Optional.empty();
        }
    }

    /** MCA Blueprint Village rule settings and their native minimum rank gates. */
    public enum RuleField {
        TAXES(McaRank.MERCHANT),
        POPULATION(McaRank.NOBLE),
        MARRIAGE(McaRank.MAYOR);

        private final McaRank minimum;

        RuleField(McaRank minimum) {
            this.minimum = minimum;
        }

        public McaRank minimum() {
            return minimum;
        }
    }

    public record Decision(
            McaRank earnedRank,
            McaRank officeRank,
            McaRank effectiveRank,
            String officeSourceKey,
            String scopeLabel,
            boolean withheldForOutlaw,
            boolean withheldForSanction,
            long expiresAt,
            long revision) {
        public boolean recognizedByOffice() {
            return officeRank != null && effectiveRank == officeRank && officeRank.ordinal() > earnedRank.ordinal();
        }
    }

    public static Map<String, McaRank> parseOfficeMap(List<? extends String> entries) {
        Map<String, McaRank> map = new LinkedHashMap<>();
        if (entries == null) return map;
        for (String raw : entries) {
            if (raw == null) continue;
            int eq = raw.indexOf('=');
            if (eq <= 0 || eq >= raw.length() - 1) continue;
            String office = raw.substring(0, eq).strip();
            McaRank.fromName(raw.substring(eq + 1)).ifPresent(rank -> map.put(office, rank));
        }
        return Map.copyOf(map);
    }

    public static Decision compute(
            McaRank earned,
            AuthorityResolver.Snapshot authority,
            Map<String, McaRank> officeMap,
            boolean enabled,
            boolean allowNativeHigher,
            boolean locallySanctioned,
            long revision) {
        McaRank safeEarned = earned == null ? McaRank.PEASANT : earned;
        if (!enabled || authority == null || !authority.hasSettlement()
                || authority.state() == AuthorityResolver.ResolutionState.UNAVAILABLE
                || authority.state() == AuthorityResolver.ResolutionState.UNLINKED) {
            return new Decision(safeEarned, null, safeEarned, "", "", false, false, 0L, revision);
        }

        McaRank candidate = null;
        String sourceKey = "";
        long expiresAt = 0L;

        switch (authority.actingRole()) {
            case SOVEREIGN -> {
                candidate = officeMap.getOrDefault("mcakingdoms:leader", McaRank.MONARCH);
                sourceKey = "mcakingdoms:leader";
            }
            case LEADER -> {
                candidate = McaRank.MAYOR;
                sourceKey = "court:leader";
            }
            case REGENT -> {
                if (!authority.externalLocalOwner()) {
                    candidate = McaRank.MAYOR;
                    sourceKey = "politics:regent";
                    expiresAt = authority.regencyExpiresAt();
                }
            }
            case OFFICIAL, LOCAL_STEWARD -> {
                for (var office : authority.viewerOffices()) {
                    if (!office.activeHere() || !office.holderIsPlayer()) continue;
                    McaRank mapped = officeMap.getOrDefault(office.definitionId(), McaRank.NOBLE);
                    if (candidate == null || mapped.ordinal() > candidate.ordinal()) {
                        candidate = mapped;
                        sourceKey = office.definitionId();
                    }
                }
                if (candidate == null && authority.viewerHasLocalAuthority()) {
                    candidate = McaRank.NOBLE;
                    sourceKey = "court:official";
                }
            }
            default -> { }
        }

        if (candidate == null) {
            return new Decision(safeEarned, null, safeEarned, "", authority.settlementName(), false, false, 0L, revision);
        }
        if (safeEarned == McaRank.OUTLAW) {
            return new Decision(safeEarned, null, McaRank.OUTLAW, sourceKey, authority.settlementName(), true, false, 0L, revision);
        }
        if (locallySanctioned) {
            return new Decision(safeEarned, null, safeEarned, sourceKey, authority.settlementName(), false, true, 0L, revision);
        }

        McaRank effective = allowNativeHigher && safeEarned.ordinal() > candidate.ordinal()
                ? safeEarned : candidate;
        return new Decision(safeEarned, candidate, effective, sourceKey, authority.settlementName(), false, false, expiresAt, revision);
    }

    public static boolean mayEditField(
            RuleField field,
            Decision decision,
            boolean strictLocalOwnership,
            AuthorityResolver.Snapshot authority) {
        if (field == null || decision == null) return false;
        if (decision.effectiveRank() == McaRank.OUTLAW) return false;
        if (!decision.effectiveRank().isAtLeast(field.minimum())) return false;
        if (!strictLocalOwnership) return true;
        return authority != null && (authority.viewerHasLocalAuthority() || authority.viewerHasRealmAuthority());
    }
}
