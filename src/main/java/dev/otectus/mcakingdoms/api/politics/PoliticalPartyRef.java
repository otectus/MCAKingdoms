package dev.otectus.mcakingdoms.api.politics;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Identifies one party to a political agreement or truce.
 * <ul>
 *   <li>{@link Kingdom}: a civic kingdom government identified by namespaced kingdom ID ({@code kingdom:<id>}).</li>
 *   <li>{@link Realm}: a Recruits: Living Villages faction identified by its provider UUID ({@code realm:<uuid>}).
 *       This is a separate party even when it shares a culture with a civic kingdom or with Living Realms.</li>
 *   <li>{@link Polity}: a Living Realms autonomous realm ({@code Polity.Realm}) identified by its realm UUID
 *       ({@code polity:<uuid>}); never interchangeable with {@link Realm} or {@link Kingdom}.</li>
 * </ul>
 */
public sealed interface PoliticalPartyRef permits PoliticalPartyRef.Kingdom, PoliticalPartyRef.Realm, PoliticalPartyRef.Polity {
    /** {@code kingdom:<id>} or {@code realm:<uuid>}, the stable form stored in records and sent to clients. */
    String format();

    record Kingdom(String kingdomId) implements PoliticalPartyRef {
        public Kingdom {
            Objects.requireNonNull(kingdomId, "kingdomId");
            if (kingdomId.isBlank() || kingdomId.length() > 128) throw new IllegalArgumentException("Invalid kingdom party");
        }

        @Override
        public String format() {
            return "kingdom:" + kingdomId;
        }
    }

    /** A sovereign Recruits: Living Villages faction by UUID ({@code realm:<uuid>}); distinct from Living Realms {@link Polity}. */
    record Realm(UUID realmId) implements PoliticalPartyRef {
        public Realm {
            Objects.requireNonNull(realmId, "realmId");
        }

        @Override
        public String format() {
            return "realm:" + realmId;
        }
    }

    /**
     * A Living Realms polity (0.4.0) by its stable realm id. It is never the same party as a {@link Realm} (a Living
     * Villages faction) or a {@link Kingdom} government, even where one represents the other through a recorded origin.
     */
    record Polity(UUID polityId) implements PoliticalPartyRef {
        public Polity {
            Objects.requireNonNull(polityId, "polityId");
        }

        @Override
        public String format() {
            return "polity:" + polityId;
        }
    }

    /** The party a {@link #format()} string names, or empty for anything else. */
    static Optional<PoliticalPartyRef> parse(String value) {
        if (value == null) return Optional.empty();
        try {
            if (value.startsWith("realm:")) return Optional.of(new Realm(UUID.fromString(value.substring(6))));
            if (value.startsWith("kingdom:")) return Optional.of(new Kingdom(value.substring(8)));
            if (value.startsWith("polity:")) return Optional.of(new Polity(UUID.fromString(value.substring(7))));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
        return Optional.empty();
    }
}
