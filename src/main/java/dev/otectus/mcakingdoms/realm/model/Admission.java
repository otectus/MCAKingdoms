package dev.otectus.mcakingdoms.realm.model;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The major-event gate's eligibility rule (handoff 13.2), pure so it is shared by every entry point and unit-tested:
 * an alive, connected, non-spectating player in the event's dimension, within the radius of its footprint, whose
 * residence, office or explicit service is verified by the server for a participating party (or a recorded participating
 * ally). Presence is never command authority, and a neutral bystander never qualifies.
 */
public final class Admission {
    private Admission() {
    }

    public static final int DEFAULT_RADIUS = 192;

    /** Everything the server verified about one online player. Nothing here comes from the client. */
    public record Candidate(UUID player, String name, boolean alive, boolean connected, boolean spectator, String dimension,
                            double x, double y, double z, Set<UUID> residenceRealms, Set<UUID> officeRealms, Set<UUID> serviceRealms) { }

    public record Footprint(String dimension, double x, double y, double z, int radius) { }

    public record Eligible(Candidate candidate, String affiliation, UUID party, int distance) { }

    /**
     * The first eligible candidate (closest first), or empty. {@code parties} are the participating realms;
     * {@code allies} are participating allies recorded for this event.
     */
    public static Optional<Eligible> eligible(Collection<Candidate> candidates, Footprint footprint, Set<UUID> parties, Set<UUID> allies) {
        Eligible best = null;
        for (Candidate c : candidates) {
            if (!c.alive() || !c.connected() || c.spectator() || !footprint.dimension().equals(c.dimension())) continue;
            double dx = c.x() - footprint.x(), dz = c.z() - footprint.z(), dy = c.y() - footprint.y();
            double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (distance > footprint.radius()) continue;
            Optional<Eligible> found = affiliation(c, parties, allies, (int) Math.round(distance));
            if (found.isPresent() && (best == null || found.get().distance() < best.distance())) best = found.get();
        }
        return Optional.ofNullable(best);
    }

    static Optional<Eligible> affiliation(Candidate c, Set<UUID> parties, Set<UUID> allies, int distance) {
        for (UUID party : parties) {
            if (c.officeRealms().contains(party)) return Optional.of(new Eligible(c, "OFFICE", party, distance));
            if (c.residenceRealms().contains(party)) return Optional.of(new Eligible(c, "RESIDENCE", party, distance));
            if (c.serviceRealms().contains(party)) return Optional.of(new Eligible(c, "SERVICE", party, distance));
        }
        for (UUID ally : allies) {
            if (c.officeRealms().contains(ally) || c.residenceRealms().contains(ally) || c.serviceRealms().contains(ally))
                return Optional.of(new Eligible(c, "ALLY", ally, distance));
        }
        return Optional.empty();
    }

    /** Classes of events that need admission; everything else (production, taxes, routine law, planning) does not. */
    public static boolean needsAdmission(Conflict.EventClass kind) {
        return kind != null;
    }
}
