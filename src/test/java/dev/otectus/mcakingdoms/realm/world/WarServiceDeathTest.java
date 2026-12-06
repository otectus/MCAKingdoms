package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Found by the 0.4.1 soak: a resident of a party realm dying during an admitted event without a sponsor (an uprising, a
 * native siege) threw, so the death commit was refused and the deaths subsystem paused. It now counts as a defender's death.
 */
class WarServiceDeathTest {
    @Test void aDeathDuringAnUnsponsoredEventIsCounted() {
        RealmState s = new RealmState();
        UUID realm = UUID.randomUUID(), settlement = UUID.randomUUID(), dead = UUID.randomUUID();
        s.sovereignty.put(settlement, realm);
        var person = new Society.Person();
        person.id = dead;
        person.settlement = settlement;
        s.people.put(dead, person);
        var event = new Conflict.MajorEvent();
        event.id = UUID.randomUUID();
        event.status = Conflict.EventStatus.ADMITTED;
        event.sponsor = null;
        event.parties.add(realm);
        s.events.put(event.id, event);
        assertDoesNotThrow(() -> WarService.death(s, dead));
        assertEquals(1, event.tallies.getOrDefault("defender_dead", 0));
    }
}
