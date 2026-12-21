package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.interaction.ActionRegistry;
import dev.otectus.mcakingdoms.interaction.InteractionTasks;
import dev.otectus.mcakingdoms.interaction.TaskMeta;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies full Runecraft RPG GUI-to-dialogue parity invariants for MCA: Kingdoms:
 * zero mandatory GUI handoffs in {@link AudienceEngine}, 100% non-operator task coverage in
 * {@link AudienceTaskRunner}, session history/focus/deduplication safety, and atlas geometry.
 */
class ConversationalParityAuditTest {

    @BeforeAll
    static void initTasks() {
        InteractionTasks.init();
    }

    @Test
    void audienceEngineContainsZeroMandatoryGuiHandoffs() throws Exception {
        String src = Files.readString(
                Path.of("src/main/java/dev/otectus/mcakingdoms/conversation/AudienceEngine.java"),
                StandardCharsets.UTF_8);
        assertFalse(src.contains("addHandoffChoice("),
                "AudienceEngine must complete enabled tasks in dialogue via AudienceTaskRunner with zero mandatory GUI handoffs");
        assertFalse(src.contains("handoffPage("),
                "AudienceEngine must not emit mandatory specialist handoff pages");
    }

    @Test
    void allNonOperatorActionRegistryTasksAreRunnableInDialogue() {
        int playerTasks = 0;
        int operatorTasks = 0;
        List<String> invalid = new ArrayList<>();
        for (ActionRegistry.Task task : ActionRegistry.all()) {
            var pres = TaskMeta.presentation(task);
            if (task.operator() || pres.audience() == TaskMeta.Audience.OPERATOR) {
                operatorTasks++;
                continue;
            }
            playerTasks++;
            if (AudienceTaskRunner.taskTitle(task).isBlank()) {
                invalid.add(task.id() + ": blank title");
            }
            for (ActionRegistry.Field field : task.fields()) {
                if (field.kind() != ActionRegistry.Kind.CHOICE
                        && field.kind() != ActionRegistry.Kind.MULTI
                        && field.kind() != ActionRegistry.Kind.NUMBER
                        && field.kind() != ActionRegistry.Kind.TEXT) {
                    invalid.add(task.id() + "." + field.key() + ": unsupported kind " + field.kind());
                }
            }
        }
        assertTrue(playerTasks >= 200, "Expected full player-facing task catalog, got " + playerTasks);
        assertTrue(operatorTasks >= 50, "Expected operator tasks to remain separated, got " + operatorTasks);
        assertEquals(List.of(), invalid, "Every non-operator task must have a title and dialogue-supported field kinds");
    }

    @Test
    void sessionStorePreservesActiveParamsFocusAndRejectsDoubleCommits() {
        AudienceSessionStore store = new AudienceSessionStore();
        UUID viewer = UUID.randomUUID();
        UUID speaker = UUID.randomUUID();
        UUID sessId = UUID.randomUUID();

        AudienceSessionStore.Session s = store.openOrReset(viewer, speaker, sessId, "minecraft:overworld", 500L);
        s.activeParams = Map.of("goal", "trade", "page", "2");
        UUID settlementId = UUID.randomUUID();
        s.focusedSettlementId = settlementId;
        assertEquals("trade", s.activeParams.get("goal"));
        assertEquals(settlementId, s.focusedSettlementId);

        UUID op = UUID.randomUUID();
        assertTrue(s.markCommitted(op), "First commit of an operationId must succeed");
        assertFalse(s.markCommitted(op), "Duplicate submission of the same operationId must be rejected");

        // Bounding test: 150 distinct ops must remain bounded without throwing.
        for (int i = 0; i < 150; i++) {
            assertTrue(s.markCommitted(UUID.randomUUID()));
        }
        assertTrue(s.committedOperations.size() <= 128);
    }

    @Test
    void atlasCompassDirectionsAndDistancesAreAccurate() {
        BlockPos origin = new BlockPos(0, 64, 0);
        assertEquals("here", AudienceAtlas.compassDirection(origin, new BlockPos(2, 64, 1)));
        assertEquals("N", AudienceAtlas.compassDirection(origin, new BlockPos(0, 64, -100)));
        assertEquals("S", AudienceAtlas.compassDirection(origin, new BlockPos(0, 64, 100)));
        assertEquals("E", AudienceAtlas.compassDirection(origin, new BlockPos(100, 64, 0)));
        assertEquals("W", AudienceAtlas.compassDirection(origin, new BlockPos(-100, 64, 0)));
        assertEquals("NE", AudienceAtlas.compassDirection(origin, new BlockPos(100, 64, -100)));
        assertEquals("SW", AudienceAtlas.compassDirection(origin, new BlockPos(-100, 64, 100)));
        assertEquals(100.0, AudienceAtlas.horizontalDistance(origin, new BlockPos(60, 120, 80)), 0.001);
    }
}
