package dev.otectus.mcakingdoms.api.realms;

import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Living Realms (0.4.0) for add-ons: read-only views of realms, major events and operations, and one authorized request
 * (a petition) with its typed result. Call only on the logical server thread. Every view is a snapshot; ids are stable
 * across restarts. This is a trusted server API: it returns records players may not know about, so filter what you show.
 * Mutations go through the owning services and the same authority checks as Kingdom Tasks; nothing here bypasses them.
 */
public interface LivingRealms {
    /** The contract version; additions keep it, incompatible changes raise it. */
    int VERSION = 1;

    default int version() {
        return VERSION;
    }

    List<RealmSnapshot> realms();

    Optional<RealmSnapshot> realm(UUID realm);

    Optional<RealmSnapshot> realmOfSettlement(UUID settlement);

    Optional<MajorEventView> event(UUID event);

    /** Major events waiting for an affiliated player to admit them. */
    List<MajorEventView> waitingEvents();

    /** Where an operation (a transfer, payment or request) stands; safe to call repeatedly, never repeats the operation. */
    OperationStatus operation(UUID operation);

    /** A player's petition to a realm's ruler; decided from the records, never from the text. */
    RequestResult petition(ServerPlayer player, UUID realm, String kind, String text);
}
