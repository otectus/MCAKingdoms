package dev.otectus.mcakingdoms.advancement;

import com.google.gson.JsonParser;
import dev.otectus.mcakingdoms.advancement.KingdomsEventTrigger.Event;
import dev.otectus.mcakingdoms.advancement.KingdomsEventTrigger.Occurrence;
import net.minecraft.advancements.critereon.ContextAwarePredicate;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

/** The quest-pack advancement trigger: conditions parse, match only their event and facts, and the shipped advancements are valid. */
class KingdomsEventTriggerTest {
    /** The player predicate is not needed to match; null avoids initialising it, which needs a bootstrapped game. */
    static KingdomsEventTrigger.Instance parse(String json) {
        return KingdomsEventTrigger.Instance.parse(JsonParser.parseString(json).getAsJsonObject(), (ContextAwarePredicate) null);
    }

    static final ResourceLocation SERENUM = new ResourceLocation("mcakingdoms", "serenum");

    @Test void conditionsMatchOnlyTheirEventAndFacts() {
        var discovered = parse("{\"event\":\"settlement_discovered\",\"source\":\"mcakingdoms:millenaire\"}");
        assertTrue(discovered.matches(new Occurrence(Event.SETTLEMENT_DISCOVERED, Optional.empty(), Optional.of(new ResourceLocation("mcakingdoms", "millenaire")), OptionalInt.empty(), Optional.empty())));
        assertFalse(discovered.matches(new Occurrence(Event.SETTLEMENT_DISCOVERED, Optional.empty(), Optional.of(new ResourceLocation("mcakingdoms", "native")), OptionalInt.empty(), Optional.empty())));
        assertFalse(discovered.matches(Occurrence.of(Event.STANDING, SERENUM)));

        var standing = parse("{\"event\":\"standing\",\"kingdom\":\"mcakingdoms:serenum\",\"min_standing\":250}");
        assertTrue(standing.matches(new Occurrence(Event.STANDING, Optional.of(SERENUM), Optional.empty(), OptionalInt.of(300), Optional.empty())));
        assertFalse(standing.matches(new Occurrence(Event.STANDING, Optional.of(SERENUM), Optional.empty(), OptionalInt.of(249), Optional.empty())));
        assertFalse(standing.matches(new Occurrence(Event.STANDING, Optional.of(new ResourceLocation("mcakingdoms", "yew")), Optional.empty(), OptionalInt.of(900), Optional.empty())));
        assertFalse(standing.matches(Occurrence.of(Event.STANDING, SERENUM)), "a standing condition needs a standing");

        var office = parse("{\"event\":\"office_held\",\"office\":\"mcakingdoms:steward\"}");
        assertTrue(office.matches(new Occurrence(Event.OFFICE_HELD, Optional.of(SERENUM), Optional.empty(), OptionalInt.empty(), Optional.of("mcakingdoms:steward"))));
        assertFalse(office.matches(new Occurrence(Event.OFFICE_HELD, Optional.of(SERENUM), Optional.empty(), OptionalInt.empty(), Optional.of("mcakingdoms:herald"))));
    }

    @Test void unknownEventsAndBadIdsAreRefused() {
        assertThrows(com.google.gson.JsonSyntaxException.class, () -> parse("{\"event\":\"dragon_slain\"}"));
        assertThrows(com.google.gson.JsonSyntaxException.class, () -> parse("{\"event\":\"standing\",\"kingdom\":\"Not An Id\"}"));
    }

    @Test void everyShippedIntegrationAdvancementUsesAValidCondition() throws Exception {
        try (var files = Files.list(Path.of("src/main/resources/data/mcakingdoms/advancements/integration"))) {
            var list = files.toList();
            assertFalse(list.isEmpty());
            for (Path file : list) {
                var root = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
                assertFalse(root.has("display"), file + " must stay hidden (no toast, no tab)");
                var criterion = root.getAsJsonObject("criteria").getAsJsonObject("event");
                assertEquals("mcakingdoms:kingdoms_event", criterion.get("trigger").getAsString());
                assertDoesNotThrow(() -> KingdomsEventTrigger.Instance.parse(criterion.getAsJsonObject("conditions"), (ContextAwarePredicate) null), file.toString());
            }
        }
    }
}
