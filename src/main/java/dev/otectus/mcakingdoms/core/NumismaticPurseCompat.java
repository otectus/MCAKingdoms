package dev.otectus.mcakingdoms.core;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.neoforged.fml.ModList;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.OptionalLong;

/**
 * Optional, purely reflective helper for Numismatic Overhaul's player purse in the core module
 * (zero hard dependency on {@code numismaticoverhaul}; 100% no-op when absent or for non-Numismatic currencies).
 *
 * <p>Supports all three known Numismatic Overhaul purse APIs:
 * <ul>
 *   <li>NeoForge 1.21.1 Reforged Again {@code 2.0.0} / {@code 2.0.1}:
 *       static {@code tallestred.numismaticoverhaul.cap.CurrencyHolder#getValue(Player)} and {@code modify(Player, long)} / {@code setValue(Player, long)}</li>
 *   <li>Forge 1.20.1 Reforged / Reforged Again {@code 2.0.2}:
 *       {@code tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher#getExampleHolderUnwrap(Entity)} with instance {@code getValue()} / {@code modify(long)}</li>
 *   <li>NeoForge 1.21.1 (NotSosig420) {@code 4.0.0}:
 *       {@code notsosig.numismaticoverhaul.cap.CurrencyHolderAttacher#getCurrencyHolder(Entity)} with instance {@code getValue()} / {@code modify(long, Player)}</li>
 * </ul>
 * Supports dynamic minor-unit scaling (e.g., {@code runecraft:silver_gold} where {@code silver_coin=1, gold_coin=100}
 * -> 100 bronze per minor unit) and checked integer arithmetic.
 */
public final class NumismaticPurseCompat {

    public static final String MOD_ID = "numismaticoverhaul";
    public static final long BRONZE_PER_BRONZE = 1L;
    public static final long BRONZE_PER_SILVER = 100L;
    public static final long BRONZE_PER_GOLD = 10_000L;

    private static final String TALLESTRED_ATTACHER = "tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher";
    private static final String TALLESTRED_HOLDER = "tallestred.numismaticoverhaul.cap.CurrencyHolder";
    private static final String NOTSOSIG_ATTACHER = "notsosig.numismaticoverhaul.cap.CurrencyHolderAttacher";
    private static final String NOTSOSIG_HOLDER = "notsosig.numismaticoverhaul.cap.CurrencyHolder";

    public interface Backend {
        boolean available();

        OptionalLong balanceBronze(Entity player);

        boolean modifyBronze(Entity player, long deltaBronze);
    }

    private sealed interface PurseAdapter permits StaticHolderAdapter, InstanceHolderAdapter {
        String name();

        long read(Entity player) throws ReflectiveOperationException;

        void write(Entity player, long deltaBronze, long expectedAfter) throws ReflectiveOperationException;
    }

    private static final class StaticHolderAdapter implements PurseAdapter {
        private final String adapterName;
        private final Method getValue;
        private final Method writeMethod;
        private final boolean writeTakesTarget;

        private StaticHolderAdapter(String adapterName, Method getValue, Method writeMethod, boolean writeTakesTarget) {
            this.adapterName = adapterName;
            this.getValue = getValue;
            this.writeMethod = writeMethod;
            this.writeTakesTarget = writeTakesTarget;
        }

        @Override public String name() { return adapterName; }

        @Override
        public long read(Entity player) throws ReflectiveOperationException {
            if (!(player instanceof Player)) throw new IllegalArgumentException("Target entity is not a player");
            return ((Number) getValue.invoke(null, player)).longValue();
        }

        @Override
        public void write(Entity player, long deltaBronze, long expectedAfter) throws ReflectiveOperationException {
            if (!(player instanceof Player)) throw new IllegalArgumentException("Target entity is not a player");
            writeMethod.invoke(null, player, writeTakesTarget ? expectedAfter : deltaBronze);
        }
    }

    private static final class InstanceHolderAdapter implements PurseAdapter {
        private final String adapterName;
        private final Method getHolder;
        private final Method getValue;
        private final Method modifyMethod;
        private final boolean modifyTakesPlayer;

        private InstanceHolderAdapter(String adapterName, Method getHolder, Method getValue, Method modifyMethod, boolean modifyTakesPlayer) {
            this.adapterName = adapterName;
            this.getHolder = getHolder;
            this.getValue = getValue;
            this.modifyMethod = modifyMethod;
            this.modifyTakesPlayer = modifyTakesPlayer;
        }

        @Override public String name() { return adapterName; }

        @Override
        public long read(Entity player) throws ReflectiveOperationException {
            Object holder = getHolder.invoke(null, player);
            if (holder == null) throw new IllegalStateException("Player entity has no Numismatic purse holder attached");
            return ((Number) getValue.invoke(holder)).longValue();
        }

        @Override
        public void write(Entity player, long deltaBronze, long expectedAfter) throws ReflectiveOperationException {
            Object holder = getHolder.invoke(null, player);
            if (holder == null) throw new IllegalStateException("Player entity has no Numismatic purse holder attached");
            if (modifyTakesPlayer) {
                if (!(player instanceof Player)) throw new IllegalArgumentException("Target entity is not a player");
                modifyMethod.invoke(holder, deltaBronze, player);
            } else {
                modifyMethod.invoke(holder, deltaBronze);
            }
        }
    }

    @Nullable
    private static volatile Backend testBackend;
    private static volatile boolean resolved;
    private static volatile boolean loaded;
    @Nullable
    private static volatile PurseAdapter resolvedAdapter;
    private static volatile boolean loggedFailure;

    private NumismaticPurseCompat() {
    }

    public static void setBackendForTest(@Nullable Backend backend) {
        testBackend = backend;
    }

    /** Probes adapter discovery against {@code loader} for deterministic unit tests; returns adapter name or {@code "none"}. */
    public static String probeAdapterName(ClassLoader loader) {
        PurseAdapter adapter = resolveAdapter(loader);
        return adapter == null ? "none" : adapter.name();
    }

    public static boolean isAvailable() {
        Backend seam = testBackend;
        if (seam != null) {
            return seam.available();
        }
        ensureResolved();
        return loaded && resolvedAdapter != null;
    }

    /** Raw Numismatic bronze value of one plain coin item id, or empty if not a Numismatic coin. */
    public static OptionalLong rawBronzeValue(@Nullable String itemId) {
        if (itemId == null) return OptionalLong.empty();
        return switch (itemId) {
            case "numismaticoverhaul:bronze_coin" -> OptionalLong.of(BRONZE_PER_BRONZE);
            case "numismaticoverhaul:silver_coin" -> OptionalLong.of(BRONZE_PER_SILVER);
            case "numismaticoverhaul:gold_coin" -> OptionalLong.of(BRONZE_PER_GOLD);
            default -> OptionalLong.empty();
        };
    }

    /** Raw Numismatic bronze value of one plain coin item, or empty if not a Numismatic coin. */
    public static OptionalLong rawBronzeValue(@Nullable Item item) {
        if (item == null) return OptionalLong.empty();
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        return key == null ? OptionalLong.empty() : rawBronzeValue(key.toString());
    }

    /**
     * Exact raw bronze units per 1 minor unit of {@code descriptor}, or empty if {@code descriptor}
     * does not consist consistently of Numismatic Overhaul coins (e.g. vanilla emeralds).
     */
    public static OptionalLong bronzePerMinorUnit(@Nullable CurrencyBridge.Descriptor descriptor) {
        if (descriptor == null || descriptor.denominations().isEmpty()) {
            return OptionalLong.empty();
        }
        long scale = -1L;
        for (CurrencyBridge.Denomination d : descriptor.denominations()) {
            OptionalLong raw = rawBronzeValue(d.itemId());
            if (raw.isEmpty() || d.value() <= 0L || raw.getAsLong() % d.value() != 0L) {
                return OptionalLong.empty();
            }
            long ratio = raw.getAsLong() / d.value();
            if (scale < 0L) {
                scale = ratio;
            } else if (scale != ratio) {
                return OptionalLong.empty();
            }
        }
        return scale > 0L ? OptionalLong.of(scale) : OptionalLong.empty();
    }

    public static OptionalLong balanceBronze(@Nullable Entity player) {
        if (player == null) return OptionalLong.empty();
        Backend seam = testBackend;
        if (seam != null) {
            if (!seam.available()) return OptionalLong.empty();
            OptionalLong raw = seam.balanceBronze(player);
            return raw.isPresent() && raw.getAsLong() >= 0L ? raw : OptionalLong.empty();
        }
        if (!isAvailable()) return OptionalLong.empty();
        PurseAdapter adapter = resolvedAdapter;
        if (adapter == null) return OptionalLong.empty();
        try {
            long value = adapter.read(player);
            return value >= 0L ? OptionalLong.of(value) : OptionalLong.empty();
        } catch (Throwable t) {
            logOnce("Failed reading Numismatic Overhaul purse balance", t);
            return OptionalLong.empty();
        }
    }

    /** Whole minor units available in {@code player}'s purse (never rounds up). */
    public static long wholeUnits(@Nullable Entity player, long unitBronze) {
        if (unitBronze <= 0L) return 0L;
        OptionalLong bronze = balanceBronze(player);
        return bronze.isPresent() ? bronze.getAsLong() / unitBronze : 0L;
    }

    /** Whole plain coin units of {@code item} available in {@code player}'s purse. */
    public static int availableCoinUnits(@Nullable Entity player, @Nullable Item item) {
        OptionalLong unit = rawBronzeValue(item);
        if (unit.isEmpty()) return 0;
        long units = wholeUnits(player, unit.getAsLong());
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, units));
    }

    /** Atomically debits {@code bronze} from {@code player}'s purse with overdraft and post-write verification. */
    public static boolean debitBronze(@Nullable Entity player, long bronze) {
        if (player == null || bronze < 0L) return false;
        if (bronze == 0L) return true;
        return applyCheckedDelta(player, -bronze);
    }

    /** Atomically credits {@code bronze} to {@code player}'s purse with overflow and post-write verification. */
    public static boolean creditBronze(@Nullable Entity player, long bronze) {
        if (player == null || bronze < 0L) return false;
        if (bronze == 0L) return true;
        return applyCheckedDelta(player, bronze);
    }

    /** Debits {@code units} whole coins of {@code item} from {@code player}'s purse (checked arithmetic). */
    public static int debitCoinUnits(@Nullable Entity player, @Nullable Item item, int units) {
        if (player == null || item == null || units <= 0) return 0;
        OptionalLong unit = rawBronzeValue(item);
        if (unit.isEmpty()) return 0;
        int affordable = Math.min(units, availableCoinUnits(player, item));
        if (affordable <= 0) return 0;
        long bronze;
        try {
            bronze = Math.multiplyExact((long) affordable, unit.getAsLong());
        } catch (ArithmeticException overflow) {
            return 0;
        }
        return debitBronze(player, bronze) ? affordable : 0;
    }

    /** Credits {@code units} whole coins of {@code item} back to {@code player}'s purse (checked arithmetic). */
    public static boolean creditCoinUnits(@Nullable Entity player, @Nullable Item item, int units) {
        if (player == null || item == null || units < 0) return false;
        if (units == 0) return true;
        OptionalLong unit = rawBronzeValue(item);
        if (unit.isEmpty()) return false;
        long bronze;
        try {
            bronze = Math.multiplyExact((long) units, unit.getAsLong());
        } catch (ArithmeticException overflow) {
            return false;
        }
        return creditBronze(player, bronze);
    }

    private static boolean applyCheckedDelta(Entity player, long deltaBronze) {
        if (deltaBronze == Long.MIN_VALUE) return false;
        OptionalLong beforeOpt = balanceBronze(player);
        if (beforeOpt.isEmpty()) return false;
        long before = beforeOpt.getAsLong();
        if (deltaBronze < 0L && before < -deltaBronze) return false;
        if (deltaBronze > 0L && before > Long.MAX_VALUE - deltaBronze) return false;
        long expected = before + deltaBronze;

        Backend seam = testBackend;
        if (seam != null) {
            if (!seam.modifyBronze(player, deltaBronze)) return false;
            OptionalLong after = seam.balanceBronze(player);
            if (after.isPresent() && after.getAsLong() == expected) return true;
            if (after.isPresent() && after.getAsLong() != before) {
                seam.modifyBronze(player, before - after.getAsLong());
            }
            return false;
        }
        if (!isAvailable()) return false;
        PurseAdapter adapter = resolvedAdapter;
        if (adapter == null) return false;
        try {
            adapter.write(player, deltaBronze, expected);
            long after = adapter.read(player);
            if (after == expected) return true;
            if (after != before) {
                try {
                    adapter.write(player, before - after, before);
                } catch (Throwable ignored) {
                }
            }
            return false;
        } catch (Throwable t) {
            try {
                long after = adapter.read(player);
                if (after != before) {
                    adapter.write(player, before - after, before);
                }
            } catch (Throwable ignored) {
            }
            logOnce("Failed updating Numismatic Overhaul purse balance", t);
            return false;
        }
    }

    private static void ensureResolved() {
        if (resolved) return;
        synchronized (NumismaticPurseCompat.class) {
            if (resolved) return;
            ModList mods = ModList.get();
            if (mods == null) return;
            resolved = true;
            loaded = mods.isLoaded(MOD_ID);
            if (!loaded) return;
            resolvedAdapter = resolveAdapter(NumismaticPurseCompat.class.getClassLoader());
            if (resolvedAdapter == null) {
                logOnce("Numismatic Overhaul detected but no supported core purse adapter resolved",
                        new IllegalStateException("No compatible Numismatic Overhaul purse API found"));
            }
        }
    }

    @Nullable
    private static PurseAdapter resolveAdapter(ClassLoader loader) {
        // 1. NeoForge 1.21.1 Reforged Again 2.0.0 / 2.0.1: static CurrencyHolder#getValue(Player) + modify/setValue(Player, long).
        try {
            Class<?> holder = Class.forName(TALLESTRED_HOLDER, false, loader);
            Method getValue = findStaticMethod(holder, "getValue", Player.class);
            Method write = findStaticMethod(holder, "modify", Player.class, long.class);
            boolean usesSetValue = false;
            if (write == null) {
                write = findStaticMethod(holder, "setValue", Player.class, long.class);
                usesSetValue = write != null;
            }
            if (getValue != null && write != null) {
                return new StaticHolderAdapter("NeoForge static CurrencyHolder", getValue, write, usesSetValue);
            }
        } catch (ClassNotFoundException | LinkageError ignored) {
        }

        // 2. Forge Reforged / Reforged Again: CurrencyHolderAttacher#getExampleHolderUnwrap(Entity) + instance modify(long).
        try {
            return resolveInstanceAdapter("Forge CurrencyHolderAttacher", loader,
                    TALLESTRED_ATTACHER, "getExampleHolderUnwrap", TALLESTRED_HOLDER, false);
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }

        // 3. NeoForge NotSosig 4.0.0: notsosig CurrencyHolderAttacher#getCurrencyHolder(Entity) + instance modify(long, Player).
        try {
            return resolveInstanceAdapter("NeoForge NotSosig CurrencyHolderAttacher", loader,
                    NOTSOSIG_ATTACHER, "getCurrencyHolder", NOTSOSIG_HOLDER, true);
        } catch (ReflectiveOperationException | LinkageError ignored) {
        }
        return null;
    }

    private static InstanceHolderAdapter resolveInstanceAdapter(
            String adapterName, ClassLoader loader, String attacherName, String unwrapMethod,
            String holderName, boolean modifyTakesPlayer) throws ReflectiveOperationException {
        Class<?> attacher = Class.forName(attacherName, false, loader);
        Class<?> holder = Class.forName(holderName, false, loader);
        Method getHolder = attacher.getMethod(unwrapMethod, Entity.class);
        if (!Modifier.isStatic(getHolder.getModifiers())) {
            throw new NoSuchMethodException(attacherName + "." + unwrapMethod + "(Entity) is not static");
        }
        Method getValue = holder.getMethod("getValue");
        Method modify = modifyTakesPlayer
                ? holder.getMethod("modify", long.class, Player.class)
                : holder.getMethod("modify", long.class);
        return new InstanceHolderAdapter(adapterName, getHolder, getValue, modify, modifyTakesPlayer);
    }

    @Nullable
    private static Method findStaticMethod(Class<?> type, String name, Class<?>... params) {
        try {
            Method m = type.getMethod(name, params);
            return Modifier.isStatic(m.getModifiers()) ? m : null;
        } catch (NoSuchMethodException | LinkageError absent) {
            return null;
        }
    }

    private static void logOnce(String msg, Throwable t) {
        if (!loggedFailure) {
            loggedFailure = true;
            LogUtils.getLogger().warn("[MCA: Kingdoms] {}: {}", msg, t.toString());
        }
    }
}
