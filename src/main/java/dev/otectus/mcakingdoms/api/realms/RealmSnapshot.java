package dev.otectus.mcakingdoms.api.realms;

import java.util.Set;
import java.util.UUID;

/**
 * One realm as recorded now. {@code origin}: {@code legacy_kingdom}, {@code native}, {@code seeded}, {@code founded} or
 * {@code living_villages}; {@code legacyKingdom} names the kingdom whose government is the authority of a legacy realm
 * (empty otherwise). {@code liege} is null for an independent realm.
 */
public record RealmSnapshot(UUID id, String name, String culture, String origin, String legacyKingdom, UUID capital, Set<UUID> settlements,
                            UUID liege, int legitimacy, int warWeariness, long revision) {
    public RealmSnapshot {
        settlements = Set.copyOf(settlements);
    }
}
