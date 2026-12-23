package dev.otectus.mcakingdoms.compat.currency;

import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.world.CurrencyResolver;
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

import static org.junit.jupiter.api.Assertions.*;

class NumismaticPurseBridgeTest {
    private static Currency silverStandard() {
        return new Currency("customtradecurrency:silver_standard#0123456789abcdef", "customtradecurrency",
                "silver_standard", 1, "silver", List.of(
                        new Currency.Denomination("numismaticoverhaul:gold_coin", "", 100),
                        new Currency.Denomination("numismaticoverhaul:silver_coin", "", 1)));
    }

    @AfterEach
    void reset() {
        NumismaticPurseBridge.resetBackend();
    }

    @Test
    void bronzePerMinorUnitHandlesBronzeSilverGoldAndRejectsNonNumismatic() {
        assertEquals(OptionalLong.of(1L), NumismaticPurseBridge.bronzePerMinorUnit(CurrencyResolver.numismaticOverhaulCoins()));
        assertEquals(OptionalLong.of(100L), NumismaticPurseBridge.bronzePerMinorUnit(silverStandard()));
        assertEquals(OptionalLong.of(10_000L), NumismaticPurseBridge.bronzePerMinorUnit(
                new Currency("test:gold", "test", "gold", 1, "gold",
                        List.of(new Currency.Denomination("numismaticoverhaul:gold_coin", "", 1)))));
        assertEquals(OptionalLong.empty(), NumismaticPurseBridge.bronzePerMinorUnit(Currency.emeralds()));
    }

    @Test
    void planHybridAndSeizureConvertScaledSilverStandardWithoutOverdraft() {
        NumismaticPurseBridge.installForTests(new NumismaticPurseBridge.Backend() {
            @Override public boolean available() { return true; }
            @Override public OptionalLong balance(Entity player) { return OptionalLong.of(1_550L); } // 15 silver + 50 bronze
            @Override public boolean modify(Entity player, long bronzeDelta) { return false; }
        });

        Currency silver = silverStandard();
        var carried = List.of(new Stack("numismaticoverhaul:silver_coin", "", 3, 64, 0));

        assertTrue(NumismaticPurseBridge.planHybrid(null, silver, carried, 10).isEmpty());

        var plan = NumismaticPurseBridge.planHybridBalance(1_550L, silver, carried, 10).orElseThrow();
        assertEquals(3, silver.value(plan.inventoryCoins()));
        assertEquals(7, silver.value(plan.purseCoins()));
        assertEquals(700L, plan.purseBronzeDelta());
        assertEquals(10, silver.value(plan.allCoins()));

        var seizure = NumismaticPurseBridge.planSeizureBalance(1_550L, silver, carried, 25).orElseThrow();
        assertEquals(3, silver.value(seizure.inventoryCoins()));
        assertEquals(15, silver.value(seizure.purseCoins()));
        assertEquals(1_500L, seizure.purseBronzeDelta());
        assertEquals(18, silver.value(seizure.allCoins()));

        assertTrue(NumismaticPurseBridge.planHybridBalance(1_550L, silver, carried, 19).isEmpty());
        assertTrue(NumismaticPurseBridge.planHybridBalance(1_550L, Currency.emeralds(), List.of(), 1).isEmpty());
        assertTrue(NumismaticPurseBridge.planSeizureBalance(1_550L, Currency.emeralds(), List.of(), 10).isEmpty());
    }

    @Test
    void regressionPlanSeizureAndReportedPurseBoundariesDoNotOverflow() {
        Currency silver = silverStandard();
        Currency bronze = CurrencyResolver.numismaticOverhaulCoins();

        var fromSilverPurse = NumismaticPurseBridge.planHybridBalance(991_719L, silver, List.of(), 1).orElseThrow();
        assertEquals(100L, fromSilverPurse.purseBronzeDelta());
        assertEquals(991_719L / 100L, 9_917L);
        assertTrue(NumismaticPurseBridge.planHybridBalance(19L, silver, List.of(), 1).isEmpty());

        var nearMaxCarried = List.of(new Stack("numismaticoverhaul:silver_coin", "", Long.MAX_VALUE - 10L, 64, 0));
        var silverOverflow = NumismaticPurseBridge.planSeizureBalance(991_719L, silver, nearMaxCarried, Long.MAX_VALUE);
        assertTrue(silverOverflow.isPresent(), "Seizure cap at Long.MAX_VALUE must saturate instead of wrapping negative");
        assertEquals(1_000L, silverOverflow.get().purseBronzeDelta());

        var oneSilver = List.of(new Stack("numismaticoverhaul:silver_coin", "", 1L, 64, 0));
        var bronzeOverflow = NumismaticPurseBridge.planSeizureBalance(Long.MAX_VALUE, bronze, oneSilver, Long.MAX_VALUE);
        assertTrue(bronzeOverflow.isPresent(), "Bronze seizure cap at Long.MAX_VALUE must saturate instead of wrapping negative");
        assertEquals(Long.MAX_VALUE - 100L, bronzeOverflow.get().purseBronzeDelta());
    }

    @Test
    void boundaryAmountsExactCostAndPurseOnlyPlanningRejectInvalidOrOverflowingInputs() {
        Currency bronze = CurrencyResolver.numismaticOverhaulCoins();
        Currency silver = silverStandard();

        // Exact cost guards
        assertEquals(OptionalLong.of(0L), NumismaticPurseBridge.exactBronzeCost(0L, bronze));
        assertEquals(OptionalLong.of(100L), NumismaticPurseBridge.exactBronzeCost(100L, bronze));
        assertEquals(OptionalLong.of(100L), NumismaticPurseBridge.exactBronzeCost(1L, silver));
        assertTrue(NumismaticPurseBridge.exactBronzeCost(-1L, bronze).isEmpty());
        assertTrue(NumismaticPurseBridge.exactBronzeCost(Long.MAX_VALUE, silver).isEmpty());
        assertTrue(NumismaticPurseBridge.exactBronzeCost(1L, Currency.emeralds()).isEmpty());

        // Reported purse (99 gold, 17 silver, 19 bronze = 991,719 bronze):
        assertTrue(NumismaticPurseBridge.planPurseOnlyBalance(991_719L, bronze, 0L).isEmpty());
        assertTrue(NumismaticPurseBridge.planPurseOnlyBalance(991_719L, bronze, -5L).isEmpty());
        assertTrue(NumismaticPurseBridge.planPurseOnlyBalance(991_719L, bronze, 991_720L).isEmpty());
        var exactBronze = NumismaticPurseBridge.planPurseOnlyBalance(991_719L, bronze, 991_719L).orElseThrow();
        assertEquals(991_719L, exactBronze.purseBronzeDelta());
        assertEquals(991_719L, bronze.value(exactBronze.purseCoins()));

        var oneSilver = NumismaticPurseBridge.planPurseOnlyBalance(991_719L, silver, 1L).orElseThrow();
        assertEquals(100L, oneSilver.purseBronzeDelta());
        var exactSilver = NumismaticPurseBridge.planPurseOnlyBalance(991_719L, silver, 9_917L).orElseThrow();
        assertEquals(991_700L, exactSilver.purseBronzeDelta()); // leaves 19 bronze remainder in purse
        assertTrue(NumismaticPurseBridge.planPurseOnlyBalance(991_719L, silver, 9_918L).isEmpty());
        assertTrue(NumismaticPurseBridge.planPurseOnlyBalance(19L, silver, 1L).isEmpty());

        // Denomination boundary: 99 -> 100 bronze
        var rem99 = NumismaticPurseBridge.planPurseOnlyBalance(99L, silver, 1L);
        assertTrue(rem99.isEmpty());
        var whole100 = NumismaticPurseBridge.planPurseOnlyBalance(100L, silver, 1L).orElseThrow();
        assertEquals(100L, whole100.purseBronzeDelta());

        // Seizure cannot pay partial unbreakable gold coin without change
        var goldOnly = List.of(new Stack("numismaticoverhaul:gold_coin", "", 1L, 64, 0));
        assertTrue(NumismaticPurseBridge.planSeizureBalance(0L, bronze, goldOnly, 50L).isEmpty());

        // Voluntary player payment with 1 gold coin (= 100 silver) for 50 silver breaks change into purse
        // while preserving runecraft:silver_gold store denominations (50 silver coins).
        var changePlan = NumismaticPurseBridge.planChangeToPurseBalance(0L, silver, goldOnly, 50L).orElseThrow();
        assertEquals(100L, silver.value(changePlan.removedFromInventory()));
        assertEquals(50L, silver.value(changePlan.storeCoins()));
        assertEquals(5_000L, changePlan.purseCreditBronze());

        // Spare smaller coins are untouched when 1 gold covers the payment alone.
        var goldAndTenSilver = List.of(
                new Stack("numismaticoverhaul:gold_coin", "", 1L, 64, 0),
                new Stack("numismaticoverhaul:silver_coin", "", 10L, 64, 0));
        var pruned = NumismaticPurseBridge.planChangeToPurseBalance(250L, silver, goldAndTenSilver, 50L).orElseThrow();
        assertEquals(1, pruned.removedFromInventory().size());
        assertEquals("numismaticoverhaul:gold_coin", pruned.removedFromInventory().get(0).item);
        assertEquals(5_000L, pruned.purseCreditBronze());
        assertEquals(50L, silver.value(pruned.storeCoins()));

        // Non-Numismatic currencies (emeralds) are unaffected.
        assertTrue(NumismaticPurseBridge.planChangeToPurseBalance(0L, Currency.emeralds(),
                List.of(new Stack("minecraft:emerald_block", "", 1L, 64, 0)), 4L).isEmpty());
    }

    @Test
    void backendReadAndModifyStatusesDistinguishZeroUnavailableAndFailures() {
        Currency silver = silverStandard();

        NumismaticPurseBridge.Backend absent = new NumismaticPurseBridge.Backend() {
            @Override public boolean modLoaded() { return false; }
            @Override public boolean available() { return false; }
            @Override public OptionalLong balance(Entity player) { return OptionalLong.empty(); }
            @Override public boolean modify(Entity player, long bronzeDelta) { return false; }
        };
        NumismaticPurseBridge.Backend broken = new NumismaticPurseBridge.Backend() {
            @Override public boolean modLoaded() { return true; }
            @Override public boolean available() { return false; }
            @Override public OptionalLong balance(Entity player) { return OptionalLong.empty(); }
            @Override public boolean modify(Entity player, long bronzeDelta) { return false; }
        };
        NumismaticPurseBridge.Backend negative = new NumismaticPurseBridge.Backend() {
            @Override public boolean available() { return true; }
            @Override public OptionalLong balance(Entity player) { return OptionalLong.of(-50L); }
            @Override public boolean modify(Entity player, long bronzeDelta) { return false; }
        };

        assertEquals(NumismaticPurseBridge.ReadStatus.FAILED, absent.readBalance(null).status());
        assertFalse(absent.modLoaded());
        assertTrue(broken.modLoaded());
        assertFalse(broken.available());
        assertEquals(NumismaticPurseBridge.ReadStatus.OK, new NumismaticPurseBridge.BalanceRead(NumismaticPurseBridge.ReadStatus.OK, 0L, "").status());
        assertEquals(OptionalLong.of(0L), new NumismaticPurseBridge.BalanceRead(NumismaticPurseBridge.ReadStatus.OK, 0L, "").optionalBronze());
        assertTrue(negative.balance(null).isPresent());
        assertEquals(OptionalLong.empty(), NumismaticPurseBridge.balance(null));
        assertEquals("FAILED", NumismaticPurseBridge.balanceToken(null));

        var silverScale = NumismaticPurseBridge.bronzePerMinorUnit(silver).orElseThrow();
        assertEquals(100L, silverScale);
    }

    @Test
    void probeAdapterDetectsForgeNeoForgeStaticAndNotSosigApis() throws Exception {
        ClassLoader forgeLoader = compileInMemory(Map.of(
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
        var forgeDiag = NumismaticPurseBridge.probeAdapter(forgeLoader, "2.0.2");
        assertTrue(forgeDiag.bridgeAvailable(), forgeDiag.lastError());
        assertEquals("Forge CurrencyHolderAttacher", forgeDiag.adapterName());

        ClassLoader neoStaticLoader = compileInMemory(Map.of(
                "tallestred.numismaticoverhaul.cap.CurrencyHolder", """
                        package tallestred.numismaticoverhaul.cap;
                        import net.minecraft.world.entity.player.Player;
                        public class CurrencyHolder {
                            public static long getValue(Player player) { return 0L; }
                            public static void modify(Player player, long value) {}
                            public static void setValue(Player player, long value) {}
                        }
                        """));
        var neoStaticDiag = NumismaticPurseBridge.probeAdapter(neoStaticLoader, "2.0.1");
        assertTrue(neoStaticDiag.bridgeAvailable(), neoStaticDiag.lastError());
        assertEquals("NeoForge static CurrencyHolder", neoStaticDiag.adapterName());

        ClassLoader notSosigLoader = compileInMemory(Map.of(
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
        var notSosigDiag = NumismaticPurseBridge.probeAdapter(notSosigLoader, "4.0.0");
        assertTrue(notSosigDiag.bridgeAvailable(), notSosigDiag.lastError());
        assertEquals("NeoForge NotSosig CurrencyHolderAttacher", notSosigDiag.adapterName());

        ClassLoader legacyFabricLoader = compileInMemory(Map.of(
                "com.glisco.numismaticoverhaul.currency.CurrencyComponent", """
                        package com.glisco.numismaticoverhaul.currency;
                        public class CurrencyComponent {
                            public long getValue() { return 0L; }
                        }
                        """));
        var legacyDiag = NumismaticPurseBridge.probeAdapter(legacyFabricLoader, "0.2.1");
        assertFalse(legacyDiag.bridgeAvailable());
        assertEquals("none", legacyDiag.adapterName());
        assertFalse(legacyDiag.lastError().isBlank());
    }

    private static ClassLoader compileInMemory(Map<String, String> sources) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "JDK JavaCompiler required for adapter probe unit tests");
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
            boolean ok = compiler.getTask(null, fm, null, opts, null, units).call();
            assertTrue(ok, "Failed to compile synthetic Numismatic adapter stubs");
        }
        return new ClassLoader(NumismaticPurseBridgeTest.class.getClassLoader()) {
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
