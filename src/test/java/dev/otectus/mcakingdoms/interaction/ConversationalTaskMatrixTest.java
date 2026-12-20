package dev.otectus.mcakingdoms.interaction;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies §6.3: every non-operator task registered in {@link ActionRegistry} after initialization
 * is accounted for in {@code docs/CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md} with an explicit
 * classification ({@code Speak}, {@code Explain}, {@code Handoff}, or {@code Excluded}).
 */
class ConversationalTaskMatrixTest {

    private static final Set<String> VALID_MODES = Set.of("Speak", "Explain", "Handoff", "Excluded");

    @BeforeAll
    static void init() {
        InteractionTasks.init();
    }

    @Test
    void everyNonOperatorTaskIsClassifiedInCoverageMatrix() throws IOException {
        Path matrixPath = Path.of("docs/CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md");
        assertTrue(Files.isRegularFile(matrixPath), "Missing docs/CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md");
        Map<String, String> documented = new LinkedHashMap<>();
        for (String line : Files.readAllLines(matrixPath)) {
            if (!line.startsWith("| `")) continue;
            String[] cols = line.split("\\|");
            if (cols.length < 5) continue;
            String id = cols[1].trim().replace("`", "");
            String mode = cols[3].trim();
            if (!id.isBlank()) documented.put(id, mode);
        }

        List<String> missing = new ArrayList<>();
        List<String> badMode = new ArrayList<>();
        int nonOpCount = 0;
        for (var task : ActionRegistry.all()) {
            var pres = TaskMeta.presentation(task);
            if (task.operator() || pres.audience() == TaskMeta.Audience.OPERATOR) {
                continue;
            }
            nonOpCount++;
            String mode = documented.get(task.id());
            if (mode == null) {
                missing.add(task.id());
            } else if (!VALID_MODES.contains(mode)) {
                badMode.add(task.id() + " -> " + mode);
            }
        }
        assertTrue(nonOpCount >= 100, "Expected full non-operator task registry, got " + nonOpCount);
        assertEquals(List.of(), missing, "Non-operator ActionRegistry tasks missing from docs/CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md");
        assertEquals(List.of(), badMode, "Invalid mode values in docs/CONVERSATIONAL_GOVERNANCE_TASK_MATRIX.md");
    }
}
