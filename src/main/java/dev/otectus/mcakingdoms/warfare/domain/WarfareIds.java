package dev.otectus.mcakingdoms.warfare.domain;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Deterministic UUID and bounded token/identifier validators shared by native warfare stores and engines.
 */
public final class WarfareIds {
    private static final Pattern NAMESPACED = Pattern.compile("^[a-z0-9_.-]+:[a-z0-9_./-]+$");
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_.:/-]{1,128}$");

    private WarfareIds() {
    }

    public static UUID polityForSettlement(UUID settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        return deterministic("warfare:polity:settlement:" + settlementId);
    }

    public static UUID polityForKingdom(String kingdomId) {
        String valid = requireNamespaced(kingdomId, "kingdomId");
        return deterministic("warfare:polity:kingdom:" + valid);
    }

    public static UUID councilLeaderId(UUID settlementId) {
        Objects.requireNonNull(settlementId, "settlementId");
        return deterministic("warfare:council_leader:" + settlementId);
    }

    public static UUID importReceiptId(String sourceStore, String sourceId, int schema, String operation) {
        String key = requireToken(sourceStore, "sourceStore") + "|"
                + requireNonBlankBounded(sourceId, 160, "sourceId") + "|"
                + schema + "|"
                + requireToken(operation, "operation");
        return deterministic("warfare:import:" + key);
    }

    public static UUID soldierId(UUID companyId, int ordinal) {
        Objects.requireNonNull(companyId, "companyId");
        if (ordinal < 0) throw new IllegalArgumentException("Negative soldier ordinal: " + ordinal);
        return deterministic("warfare:soldier:" + companyId + ":" + ordinal);
    }

    public static UUID engagementId(UUID operationId, long tick) {
        Objects.requireNonNull(operationId, "operationId");
        return deterministic("warfare:engagement:" + operationId + ":" + tick);
    }

    public static UUID deterministic(String seed) {
        return UUID.nameUUIDFromBytes(requireNonBlankBounded(seed, 512, "seed").getBytes(StandardCharsets.UTF_8));
    }

    public static String requireNonBlankBounded(String value, int maxLength, String field) {
        if (value == null) throw new IllegalArgumentException(field + " is null");
        String trimmed = value.trim();
        if (trimmed.isEmpty() || trimmed.length() > maxLength) {
            throw new IllegalArgumentException(field + " length invalid: " + value.length());
        }
        return trimmed;
    }

    public static String boundedOrEmpty(String value, int maxLength, String field) {
        if (value == null) return "";
        if (value.length() > maxLength) {
            throw new IllegalArgumentException(field + " length exceeds " + maxLength);
        }
        return value;
    }

    public static String requireNamespaced(String value, String field) {
        String bounded = requireNonBlankBounded(value, 128, field);
        if (!NAMESPACED.matcher(bounded).matches()) {
            throw new IllegalArgumentException(field + " must be namespaced: " + bounded);
        }
        return bounded;
    }

    public static String requireToken(String value, String field) {
        String bounded = requireNonBlankBounded(value, 128, field);
        if (!TOKEN.matcher(bounded).matches()) {
            throw new IllegalArgumentException(field + " contains illegal characters: " + bounded);
        }
        return bounded;
    }
}
