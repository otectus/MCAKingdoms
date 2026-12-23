package dev.otectus.mcakingdoms.core;

import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.Item;
import net.minecraftforge.fml.ModList;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.OptionalLong;

/**
 * Optional, purely reflective helper for Numismatic Overhaul's player purse in the core module
 * (zero hard dependency on {@code numismaticoverhaul}; 100% no-op when absent or for non-Numismatic currencies).
 *
 * <p>Supports Forge 1.20.1 Reforged / Reforged Again ({@code tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher})
 * with dynamic minor-unit scaling (e.g., {@code runecraft:silver_gold} where {@code silver_coin=1, gold_coin=100}
 * -> 100 bronze per minor unit) and checked integer arithmetic.
 */
public final class NumismaticPurseCompat {

    public static final String MOD_ID = "numismaticoverhaul";
    public static final long BRONZE_PER_BRONZE = 1L;
    public static final long BRONZE_PER_SILVER = 100L;
    public static final long BRONZE_PER_GOLD = 10_000L;

    public interface Backend {
        boolean available();

        OptionalLong balanceBronze(Entity player);

        boolean modifyBronze(Entity player, long deltaBronze);
    }

    @Nullable
    private static volatile Backend testBackend;
    private static volatile boolean resolved;
    private static volatile boolean loaded;
    @Nullable
    private static volatile Method getHolderMethod;
    @Nullable
    private static volatile Method getValueMethod;
    @Nullable
    private static volatile Method modifyMethod;
    private static volatile boolean loggedFailure;

    private NumismaticPurseCompat() {
    }

    public static void setBackendForTest(@Nullable Backend backend) {
        testBackend = backend;
    }

    public static boolean isAvailable() {
        Backend seam = testBackend;
        if (seam != null) {
            return seam.available();
        }
        ensureResolved();
        return loaded && getHolderMethod != null && getValueMethod != null && modifyMethod != null;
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
        try {
            Object holder = getHolderMethod.invoke(null, player);
            if (holder == null) return OptionalLong.empty();
            long value = ((Number) getValueMethod.invoke(holder)).longValue();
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
        try {
            Object holder = getHolderMethod.invoke(null, player);
            if (holder == null) return false;
            modifyMethod.invoke(holder, deltaBronze);
            long after = ((Number) getValueMethod.invoke(holder)).longValue();
            if (after == expected) return true;
            if (after != before) {
                try {
                    modifyMethod.invoke(holder, before - after);
                } catch (Throwable ignored) {
                }
            }
            return false;
        } catch (Throwable t) {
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
            try {
                ClassLoader loader = NumismaticPurseCompat.class.getClassLoader();
                Class<?> attacher = Class.forName("tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher", false, loader);
                Class<?> holder = Class.forName("tallestred.numismaticoverhaul.cap.CurrencyHolder", false, loader);
                Method getHolder = attacher.getMethod("getExampleHolderUnwrap", Entity.class);
                if (!Modifier.isStatic(getHolder.getModifiers())) {
                    return;
                }
                getHolderMethod = getHolder;
                getValueMethod = holder.getMethod("getValue");
                modifyMethod = holder.getMethod("modify", long.class);
            } catch (Throwable t) {
                getHolderMethod = null;
                getValueMethod = null;
                modifyMethod = null;
                logOnce("Numismatic Overhaul detected but core purse reflection failed", t);
            }
        }
    }

    private static void logOnce(String msg, Throwable t) {
        if (!loggedFailure) {
            loggedFailure = true;
            LogUtils.getLogger().warn("[MCA: Kingdoms] {}: {}", msg, t.toString());
        }
    }
}
