package dev.otectus.mcakingdoms.api.realms;

import java.util.Set;
import java.util.UUID;

/**
 * A major event and its admission state. {@code status}: {@code waiting}, {@code admitted}, {@code resolved} or
 * {@code cancelled}; {@code admittedBy} is the admitting player (null until admitted); {@code outcome} is a translation key.
 */
public record MajorEventView(UUID id, String kind, String status, Set<UUID> parties, String dimension, long x, long y, long z,
                             UUID admittedBy, String outcome) {
    public MajorEventView {
        parties = Set.copyOf(parties);
    }
}
