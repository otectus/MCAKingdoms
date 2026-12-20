package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.realm.model.*;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit coverage for Living Realms 0.6.0 model invariants: 11 ordinary court roles (incl. Treasurer & Clerk),
 * Court seat generations / dismissal holds / per-seat daily spend, CourtOffer persistence, and Schema 1 -> 2 migration.
 */
class RealmStaffingAndPetitions060Test {

    @Test
    void ordinaryRolesCoverAllElevenNonLeaderPostsIncludingTreasurerAndClerk() {
        assertEquals(11, Polity.Role.ORDINARY.size());
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.STEWARD));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.TREASURER));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.CLERK));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.COLLECTOR));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.QUARTERMASTER));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.MARSHAL));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.ENVOY));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.SPYMASTER));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.MAGISTRATE));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.MASTER_BUILDER));
        assertTrue(Polity.Role.ORDINARY.contains(Polity.Role.WARDEN));
        assertFalse(Polity.Role.RULER.isOrdinary());
        assertFalse(Polity.Role.REGENT.isOrdinary());
    }

    @Test
    void schemaOneMigratesCleanlyToSchemaTwoWithSeatGenerationsAndPetitionGrace() {
        RealmState legacy = new RealmState();
        legacy.schema = 1;
        legacy.clock = 50_000L;
        Polity.Realm r = new Polity.Realm();
        r.id = new UUID(0, 1);
        r.name = "Aethelgard";
        r.court.officials.put(Polity.Role.TREASURER, new Polity.PersonRef(UUID.randomUUID(), false, "Bram"));
        r.court.officials.put(Polity.Role.CLERK, new Polity.PersonRef(UUID.randomUUID(), false, "Nora"));
        legacy.realms.put(r.id, r);

        Conflict.Petition openPet = new Conflict.Petition();
        openPet.id = UUID.randomUUID();
        openPet.realm = r.id;
        openPet.player = UUID.randomUUID();
        openPet.kind = Conflict.PetitionKind.LOWER_TAX;
        openPet.status = Conflict.PetitionStatus.OPEN;
        openPet.filedAt = 10_000L;
        openPet.expiresAt = 0L; // legacy v1 save had no expiry
        legacy.petitions.put(openPet.id, openPet);

        Conflict.Petition closedPet = new Conflict.Petition();
        closedPet.id = UUID.randomUUID();
        closedPet.realm = r.id;
        closedPet.player = UUID.randomUUID();
        closedPet.kind = Conflict.PetitionKind.PROTECTION;
        closedPet.status = Conflict.PetitionStatus.GRANTED;
        closedPet.expiresAt = 0L;
        legacy.petitions.put(closedPet.id, closedPet);

        CompoundTag tag = new CompoundTag();
        tag.putInt("Schema", 1);
        tag.putLong("Revision", 1L);
        tag.putLong("Clock", legacy.clock);
        var parts = new net.minecraft.nbt.ListTag();
        for (String p : RealmState.split(legacy.toJson())) parts.add(net.minecraft.nbt.StringTag.valueOf(p));
        tag.put("Parts", parts);

        RealmStore loaded = RealmStore.load(tag);
        assertTrue(loaded.writable(), loaded.diagnostic());
        RealmState migrated = loaded.read();
        assertEquals(RealmState.SCHEMA, migrated.schema);
        Polity.Court court = migrated.realms.get(r.id).court;
        assertEquals(1L, court.seatGenerations.get(Polity.Role.TREASURER));
        assertEquals(1L, court.seatGenerations.get(Polity.Role.CLERK));
        assertEquals(legacy.clock + 7L * RealmState.DAY, migrated.petitions.get(openPet.id).expiresAt);
        assertEquals(0L, migrated.petitions.get(closedPet.id).expiresAt);
        assertNotNull(migrated.courtOffers);
    }

    @Test
    void futureRealmSchemaRemainsReadOnlyAndPreservesPayload() {
        CompoundTag future = new CompoundTag();
        future.putInt("Schema", 99);
        future.putString("FutureField", "keep-me");
        RealmStore loaded = RealmStore.load(future);
        assertFalse(loaded.writable());
        assertEquals(future, loaded.save(new CompoundTag()));
    }

    @Test
    void courtOfferAndPerSeatSpendRoundTripLosslessly() {
        RealmState state = new RealmState();
        state.clock = 48_000L;
        Polity.Realm r = new Polity.Realm();
        r.id = UUID.randomUUID();
        r.name = "Oakhaven";
        UUID incumbentId = UUID.randomUUID();
        UUID candidateId = UUID.randomUUID();
        r.court.officials.put(Polity.Role.STEWARD, new Polity.PersonRef(incumbentId, false, "Mina"));
        r.court.seatGenerations.put(Polity.Role.STEWARD, 3L);
        r.court.dismissalHolds.put(Polity.Role.CLERK, 48_000L + 3 * RealmState.DAY);
        r.court.seatDailySpent.put(Polity.Role.TREASURER, 250L);
        r.court.seatSpentDay = 2L;
        state.realms.put(r.id, r);

        Polity.CourtOffer offer = new Polity.CourtOffer();
        offer.id = UUID.randomUUID();
        offer.realm = r.id;
        offer.role = Polity.Role.STEWARD;
        offer.kind = "REPLACEMENT";
        offer.candidate = new Polity.PersonRef(candidateId, true, "Alex");
        offer.expectedIncumbent = new Polity.PersonRef(incumbentId, false, "Mina");
        offer.issuer = UUID.randomUUID();
        offer.seatGeneration = 3L;
        offer.createdAt = 48_000L;
        offer.expiresAt = 48_000L + 6 * RealmState.DAY;
        offer.note = "Take over steward duties";
        state.courtOffers.put(offer.id, offer);

        String json = state.toJson();
        RealmState reloaded = RealmState.fromJson(json);
        reloaded.validate();
        assertEquals(json, reloaded.toJson());
        assertEquals(3L, reloaded.realms.get(r.id).court.seatGenerations.get(Polity.Role.STEWARD));
        assertEquals(250L, reloaded.realms.get(r.id).court.seatDailySpent.get(Polity.Role.TREASURER));
        assertEquals("Alex", reloaded.courtOffers.get(offer.id).candidate.name);
        assertEquals("REPLACEMENT", reloaded.courtOffers.get(offer.id).kind);
    }
}
