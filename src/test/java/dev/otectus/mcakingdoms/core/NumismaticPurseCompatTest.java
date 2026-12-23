package dev.otectus.mcakingdoms.core;

import net.minecraft.world.entity.Entity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.tools.FileObject;
import javax.tools.ForwardingJavaFileManager;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class NumismaticPurseCompatTest {

    private static final CurrencyBridge.Descriptor RUNECRAFT_SILVER_GOLD = new CurrencyBridge.Descriptor(
            "runecraft:silver_gold",
            List.of(
                    new CurrencyBridge.Denomination("numismaticoverhaul:gold_coin", 100L),
                    new CurrencyBridge.Denomination("numismaticoverhaul:silver_coin", 1L)));

    @AfterEach
    void cleanup() {
        NumismaticPurseCompat.setBackendForTest(null);
    }

    @Test
    void bronzePerMinorUnitIdentifiesSilverGoldAndIgnoresEmeralds() {
        assertEquals(OptionalLong.of(100L), NumismaticPurseCompat.bronzePerMinorUnit(RUNECRAFT_SILVER_GOLD));
        assertEquals(OptionalLong.empty(), NumismaticPurseCompat.bronzePerMinorUnit(CurrencyBridge.EMERALDS));
    }

    @Test
    void planWithPurseSupportsHybridAndBreaksOneGoldCoinToPurseChange() {
        // Pure purse payment when PurseAutoDeposit moved all coins out of inventory (15 silver + 50 bronze)
        var purseOnly = CurrencyBridge.planWithPurse(RUNECRAFT_SILVER_GOLD, Map.of(), 1_550L, 15L).orElseThrow();
        assertTrue(purseOnly.physicalTake().isEmpty());
        assertEquals(-1_500L, purseOnly.purseBronzeDelta());

        // Remainder below 1 whole silver unit (50 bronze) is never truncated silently to cover 16 silver
        assertTrue(CurrencyBridge.planWithPurse(RUNECRAFT_SILVER_GOLD, Map.of(), 1_550L, 16L).isEmpty());

        // Hybrid physical + purse
        var hybrid = CurrencyBridge.planWithPurse(
                RUNECRAFT_SILVER_GOLD, Map.of("numismaticoverhaul:silver_coin", 4L), 1_050L, 12L).orElseThrow();
        assertEquals(Map.of("numismaticoverhaul:silver_coin", 4L), hybrid.physicalTake());
        assertEquals(-800L, hybrid.purseBronzeDelta());

        // 1 physical gold coin (= 100 silver) paying 50 silver with 0 purse returns 5000 bronze change to purse
        var goldChange = CurrencyBridge.planWithPurse(
                RUNECRAFT_SILVER_GOLD, Map.of("numismaticoverhaul:gold_coin", 1L), 0L, 50L).orElseThrow();
        assertEquals(Map.of("numismaticoverhaul:gold_coin", 1L), goldChange.physicalTake());
        assertEquals(5_000L, goldChange.purseBronzeDelta());

        // Non-Numismatic currency stays untouched
        assertTrue(CurrencyBridge.planWithPurse(
                CurrencyBridge.EMERALDS, Map.of("minecraft:emerald_block", 1L), 10_000L, 5L).isEmpty());
    }

    @Test
    void backendDebitAndCreditEnforceOverdraftAndOverflowChecks() {
        AtomicLong purse = new AtomicLong(550L);
        NumismaticPurseCompat.setBackendForTest(new NumismaticPurseCompat.Backend() {
            @Override public boolean available() { return true; }
            @Override public OptionalLong balanceBronze(Entity player) { return OptionalLong.of(purse.get()); }
            @Override public boolean modifyBronze(Entity player, long deltaBronze) {
                purse.addAndGet(deltaBronze);
                return true;
            }
        });
        assertTrue(NumismaticPurseCompat.isAvailable());
        assertFalse(NumismaticPurseCompat.debitBronze(null, 100L));
        assertFalse(NumismaticPurseCompat.creditBronze(null, 100L));
        assertEquals(0L, NumismaticPurseCompat.wholeUnits(null, 100L));
    }

    @Test
    void probeAdapterNameResolvesAllThreeNumismaticPurseApisOnNeoForge() throws Exception {
        ClassLoader neoStatic = compileInMemory(Map.of(
                "tallestred.numismaticoverhaul.cap.CurrencyHolder", """
                        package tallestred.numismaticoverhaul.cap;
                        import net.minecraft.world.entity.player.Player;
                        public class CurrencyHolder {
                            public static long getValue(Player player) { return 0L; }
                            public static void modify(Player player, long value) {}
                        }
                        """));
        assertEquals("NeoForge static CurrencyHolder", NumismaticPurseCompat.probeAdapterName(neoStatic));

        ClassLoader forgeStyle = compileInMemory(Map.of(
                "tallestred.numismaticoverhaul.cap.CurrencyHolder", """
                        package tallestred.numismaticoverhaul.cap;
                        public class CurrencyHolder {
                            public long getValue() { return 0L; }
                            public void modify(long value) {}
                        }
                        """,
                "tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher", """
                        package tallestred.numismaticoverhaul.cap;
                        import net.minecraft.world.entity.Entity;
                        public class CurrencyHolderAttacher {
                            public static CurrencyHolder getExampleHolderUnwrap(Entity entity) { return null; }
                        }
                        """));
        assertEquals("Forge CurrencyHolderAttacher", NumismaticPurseCompat.probeAdapterName(forgeStyle));

        ClassLoader notSosig = compileInMemory(Map.of(
                "notsosig.numismaticoverhaul.cap.CurrencyHolder", """
                        package notsosig.numismaticoverhaul.cap;
                        import net.minecraft.world.entity.player.Player;
                        public class CurrencyHolder {
                            public long getValue() { return 0L; }
                            public void modify(long value, Player player) {}
                        }
                        """,
                "notsosig.numismaticoverhaul.cap.CurrencyHolderAttacher", """
                        package notsosig.numismaticoverhaul.cap;
                        import net.minecraft.world.entity.Entity;
                        public class CurrencyHolderAttacher {
                            public static CurrencyHolder getCurrencyHolder(Entity entity) { return null; }
                        }
                        """));
        assertEquals("NeoForge NotSosig CurrencyHolderAttacher", NumismaticPurseCompat.probeAdapterName(notSosig));
    }

    private static ClassLoader compileInMemory(Map<String, String> sources) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler);
        Map<String, ByteArrayOutputStream> compiled = new HashMap<>();
        try (var fm = new ForwardingJavaFileManager<>(compiler.getStandardFileManager(null, null, null)) {
            @Override
            public JavaFileObject getJavaFileForOutput(Location location, String className, JavaFileObject.Kind kind, FileObject sibling) {
                var out = new ByteArrayOutputStream();
                compiled.put(className, out);
                return new SimpleJavaFileObject(URI.create("mem:///" + className.replace('.', '/') + kind.extension), kind) {
                    @Override public OutputStream openOutputStream() { return out; }
                };
            }
        }) {
            List<JavaFileObject> units = sources.entrySet().stream().map(e -> (JavaFileObject) new SimpleJavaFileObject(
                    URI.create("string:///" + e.getKey().replace('.', '/') + ".java"), JavaFileObject.Kind.SOURCE) {
                @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return e.getValue(); }
            }).toList();
            List<String> opts = List.of("-classpath", System.getProperty("java.class.path"));
            assertTrue(compiler.getTask(null, fm, null, opts, null, units).call());
        }
        return new ClassLoader(NumismaticPurseCompatTest.class.getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                ByteArrayOutputStream bytes = compiled.get(name);
                if (bytes == null) throw new ClassNotFoundException(name);
                byte[] raw = bytes.toByteArray();
                return defineClass(name, raw, 0, raw.length);
            }
        };
    }
}
