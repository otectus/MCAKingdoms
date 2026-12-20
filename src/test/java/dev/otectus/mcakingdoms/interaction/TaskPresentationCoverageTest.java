package dev.otectus.mcakingdoms.interaction;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies U3.1: every registered task in Core + optional Realms has complete {@link TaskMeta.Presentation}
 * metadata, a non-blank discovery path, a valid existing Book of Kingdoms topic, and proper operator privacy.
 */
class TaskPresentationCoverageTest {
    private static Set<String> GUIDE_TOPICS;

    @BeforeAll
    static void init() throws IOException {
        InteractionTasks.init();
        GUIDE_TOPICS = new HashSet<>();
        for (Path base : new Path[]{
                Path.of("src/main/resources/assets/mcakingdoms/guide/en_us"),
                Path.of("src/realms/resources/assets/mcakingdoms/guide/en_us")}) {
            if (!Files.isDirectory(base)) continue;
            try (var files = Files.walk(base)) {
                for (Path p : files.filter(f -> f.toString().endsWith(".json")).toList()) {
                    var el = JsonParser.parseString(Files.readString(p));
                    var arr = el.isJsonArray() ? el.getAsJsonArray()
                            : el.getAsJsonObject().has("topics") ? el.getAsJsonObject().getAsJsonArray("topics")
                            : el.getAsJsonObject().getAsJsonArray("entries");
                    for (var item : arr) {
                        GUIDE_TOPICS.add(item.getAsJsonObject().get("id").getAsString());
                    }
                }
            }
        }
    }

    @Test
    void everyRegisteredTaskHasValidPresentationAndTopic() {
        var all = ActionRegistry.all();
        assertTrue(all.size() >= 100, "Expected complete task registry, got " + all.size());
        for (var task : all) {
            TaskMeta.Presentation pres = TaskMeta.presentation(task);
            assertNotNull(pres, task.id());
            assertNotNull(pres.context(), task.id());
            assertNotNull(pres.audience(), task.id());
            assertNotNull(pres.scope(), task.id());
            assertEquals(TaskMeta.intent(task), pres.intent(), task.id());
            assertFalse(pres.discovery().isBlank(), "Missing discovery route on " + task.id());
            assertFalse(pres.topic().isBlank(), "Missing topic on " + task.id());
            assertTrue(GUIDE_TOPICS.contains(pres.topic()),
                    "Unknown guide topic '" + pres.topic() + "' on task " + task.id());

            // Visitor never sees operator tasks
            if (task.operator() || pres.audience() == TaskMeta.Audience.OPERATOR) {
                assertEquals(TaskMeta.Visibility.PRIVATE,
                        TaskMeta.visibility(task, null, null, TaskMeta.ViewerContext.VISITOR),
                        "Operator task visible to visitor: " + task.id());
            }
        }
    }
}
