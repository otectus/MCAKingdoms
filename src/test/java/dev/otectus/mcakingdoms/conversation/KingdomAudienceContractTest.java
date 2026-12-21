package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.api.conversation.KingdomAudienceApi;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the {@link KingdomAudienceApi} v1 reflection contract, session store bounds & isolation,
 * and deterministic voice variety without requiring a full MinecraftServer.
 */
class KingdomAudienceContractTest {

    @Test
    void contractVersionIsOneAndReflectionMethodsUseOnlyApiSafeTypes() {
        assertEquals(1, KingdomAudienceApi.contractVersion());
        Set<String> expected = Set.of("contractVersion", "capabilities", "open", "choose", "check", "close",
                "activeDebates", "warfareStatus", "attentionSignal");
        Map<String, Method> found = new HashMap<>();
        for (Method m : KingdomAudienceApi.class.getDeclaredMethods()) {
            if (Modifier.isPublic(m.getModifiers()) && Modifier.isStatic(m.getModifiers())) {
                found.put(m.getName(), m);
                // Ensure no internal dev.otectus.mcakingdoms non-api classes leak into public static signatures.
                for (Class<?> pt : m.getParameterTypes()) {
                    assertFalse(pt.getName().startsWith("dev.otectus.mcakingdoms.")
                            && !pt.getName().startsWith("dev.otectus.mcakingdoms.api."),
                            "Internal parameter leaked in " + m.getName() + ": " + pt.getName());
                }
                Class<?> rt = m.getReturnType();
                assertFalse(rt.getName().startsWith("dev.otectus.mcakingdoms.")
                        && !rt.getName().startsWith("dev.otectus.mcakingdoms.api."),
                        "Internal return type leaked in " + m.getName() + ": " + rt.getName());
            }
        }
        assertTrue(found.keySet().containsAll(expected), "Missing API methods: " + expected + " vs " + found.keySet());
    }

    @Test
    void sessionStoreEnforcesViewerIsolationAndAggregateOnlyDiagnostics() {
        AudienceSessionStore store = new AudienceSessionStore();
        UUID viewerA = UUID.randomUUID();
        UUID viewerB = UUID.randomUUID();
        UUID speaker = UUID.randomUUID();
        UUID sessA = UUID.randomUUID();
        UUID sessB = UUID.randomUUID();

        var sA = store.openOrReset(viewerA, speaker, sessA, "minecraft:overworld", 100L);
        store.openOrReset(viewerB, speaker, sessB, "minecraft:overworld", 100L);
        assertEquals(1L, sA.pageRevision);

        UUID opId = UUID.randomUUID();
        store.recordCheck(new AudienceSessionStore.CheckHandle(opId, viewerA, "politics", "politics.appoint", "rec-1", "Appointed"));
        assertTrue(store.findCheck(viewerA, opId).isPresent());
        assertTrue(store.findCheck(viewerB, opId).isEmpty(), "Viewer B must never read Viewer A's check handle");

        store.recordCommit();
        store.recordStale();
        store.recordRefusal();
        Map<String, Object> diag = store.diagnostics();
        assertEquals(2, diag.get("activeSessions"));
        assertEquals(1L, diag.get("totalCommits"));
        assertEquals(1L, diag.get("staleRejections"));
        assertEquals(1L, diag.get("refusals"));
        assertFalse(diag.toString().contains(viewerA.toString()), "Diagnostics must not expose player UUIDs");

        store.invalidateForViewer(viewerA);
        assertNull(store.get(viewerA, sessA));
        assertNotNull(store.get(viewerB, sessB));
        store.invalidateAll();
        assertNull(store.get(viewerB, sessB));
    }

    @Test
    void audienceVoiceProvidesThreeDistinctDeterministicVoicesPerSlot() {
        Set<AudienceVoice.Register> registers = new HashSet<>();
        Set<String> local = new HashSet<>();
        Set<String> politics = new HashSet<>();
        Set<String> offers = new HashSet<>();
        Set<String> handovers = new HashSet<>();
        Set<String> committed = new HashSet<>();
        Set<String> espionage = new HashSet<>();
        for (int i = 0; i < 12; i++) {
            UUID id = new UUID(0, i);
            var reg = AudienceVoice.registerFor(id, false);
            assertEquals(reg, AudienceVoice.registerFor(id, false), "Voice register must be deterministic per speaker");
            registers.add(reg);
            local.add(AudienceVoice.localAffairsOpening(reg, "Oakford", ""));
            politics.add(AudienceVoice.politicsOpening(reg, "Serenum", true, false, ""));
            offers.add(AudienceVoice.offerAcceptanceInPrinciple(reg, "Registrar", "Oakford", ""));
            handovers.add(AudienceVoice.replacementHandoverLine(reg, "Registrar", "Mina", "Oakford", ""));
            committed.add(AudienceVoice.committedSuccess(reg, "Recorded."));
            espionage.add(AudienceVoice.espionageOpening(reg, false, false, 2));
        }
        assertEquals(3, registers.size());
        assertEquals(3, local.size());
        assertEquals(3, politics.size());
        assertEquals(3, offers.size());
        assertEquals(3, handovers.size());
        assertEquals(3, committed.size());
        assertEquals(3, espionage.size());
    }

    @Test
    void ambientSpiAndAttentionEntrypointsFailClosedWhenNullOrDetached() {
        assertEquals(List.of(), KingdomAudienceApi.activeDebates(null, ""));
        assertEquals(Map.of(), KingdomAudienceApi.warfareStatus(null, ""));
        assertEquals(Map.of(), KingdomAudienceApi.attentionSignal(null, null));
    }
}
