package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Stores;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class Update042RealmTest {
    @Test
    void petitionCapacityEvictsClosedBeforeRefusingOpenPetitions() {
        RealmState s = new RealmState();
        UUID closedId = UUID.randomUUID();
        var closed = new Conflict.Petition();
        closed.id = closedId;
        closed.status = Conflict.PetitionStatus.REFUSED;
        s.petitions.put(closedId, closed);
        for (int i = 1; i < 2_000; i++) {
            var open = new Conflict.Petition();
            open.id = UUID.randomUUID();
            open.status = Conflict.PetitionStatus.OPEN;
            s.petitions.put(open.id, open);
        }

        // First call evicts the closed petition cleanly rather than an open one.
        RealmPetitions.enforcePetitionCapacity(s, UUID.randomUUID());
        assertFalse(s.petitions.containsKey(closedId));
        assertEquals(1_999, s.petitions.size());

        // Refill with one more OPEN petition (all 2,000 now OPEN) -> next petition is refused instead of evicting an OPEN petition.
        var lastOpen = new Conflict.Petition();
        lastOpen.id = UUID.randomUUID();
        lastOpen.status = Conflict.PetitionStatus.OPEN;
        s.petitions.put(lastOpen.id, lastOpen);
        assertEquals(2_000, s.petitions.size());
        assertThrows(Stores.Refusal.class, () -> RealmPetitions.enforcePetitionCapacity(s, UUID.randomUUID()));
    }
}
