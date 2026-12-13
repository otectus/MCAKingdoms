package dev.otectus.mcakingdoms.compat.currency;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.world.CurrencyResolver;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Optional bridge to Numismatic Overhaul Reforged / Reforged Again's per-player purse capability
 * ({@code tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher#getExampleHolderUnwrap(Entity)}), using dynamic
 * scaling so both bronze-standard ({@code numismaticoverhaul:coins}) and silver-standard (e.g. Runecraft RPG's
 * {@code silver_coin = 1, gold_coin = 100}) currencies convert cleanly without hardcoding a 1:1 ratio.
 */
public final class NumismaticPurseBridge {
    private static final String ATTACHER_CLASS = "tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher";
    private static final String HOLDER_CLASS = "tallestred.numismaticoverhaul.cap.CurrencyHolder";

    public interface Backend {
        boolean available();
        OptionalLong balance(Entity player);
        boolean modify(Entity player, long bronzeDelta);
    }

    public record HybridPayment(List<Stack> inventoryCoins, List<Stack> purseCoins, long purseBronzeDelta) {
        public HybridPayment {
            inventoryCoins = List.copyOf(inventoryCoins);
            purseCoins = List.copyOf(purseCoins);
            if (purseBronzeDelta < 0) throw new IllegalArgumentException("negative purse delta");
        }

        public List<Stack> allCoins() {
            List<Stack> merged = new ArrayList<>();
            Stack.merge(merged, inventoryCoins);
            Stack.merge(merged, purseCoins);
            return merged;
        }

        public boolean usesPurse() {
            return purseBronzeDelta > 0;
        }
    }

    private static volatile Backend backend = new ReflectiveBackend();

    private NumismaticPurseBridge() {
    }

    public static void installForTests(Backend custom) {
        backend = Objects.requireNonNull(custom);
    }

    public static void resetBackend() {
        backend = new ReflectiveBackend();
    }

    public static boolean available() {
        return backend.available();
    }

    /** Current purse balance in raw Numismatic bronze units, if the mod and capability are present on {@code player}. */
    public static OptionalLong balance(Entity player) {
        return player == null ? OptionalLong.empty() : backend.balance(player);
    }

    /** Adds or subtracts raw Numismatic bronze units from {@code player}'s purse; refuses overdrafts. */
    public static boolean modify(Entity player, long bronzeDelta) {
        if (player == null) return false;
        if (bronzeDelta == 0) return available();
        return backend.modify(player, bronzeDelta);
    }

    /**
     * How many raw Numismatic bronze units equal 1 minor unit of {@code currency}, or empty when {@code currency} does not
     * consist consistently of Numismatic coins (for example {@code mcakingdoms:emerald}).
     */
    public static OptionalLong bronzePerMinorUnit(Currency currency) {
        if (currency == null || currency.denominations.isEmpty()) return OptionalLong.empty();
        long scale = -1L;
        for (Currency.Denomination d : currency.denominations) {
            if (d.nbt != null && !d.nbt.isEmpty()) return OptionalLong.empty();
            long rawBronze = rawBronzeValue(d.item);
            if (rawBronze <= 0 || d.value <= 0 || rawBronze % d.value != 0) return OptionalLong.empty();
            long ratio = rawBronze / d.value;
            if (scale < 0) scale = ratio;
            else if (scale != ratio) return OptionalLong.empty();
        }
        return scale > 0 ? OptionalLong.of(scale) : OptionalLong.empty();
    }

    private static long rawBronzeValue(String itemId) {
        return switch (itemId) {
            case "numismaticoverhaul:bronze_coin" -> 1L;
            case "numismaticoverhaul:silver_coin" -> 100L;
            case "numismaticoverhaul:gold_coin" -> 10_000L;
            default -> -1L;
        };
    }

    /** Purse balance converted to whole minor units of {@code currency} (rounded down), or 0 when unavailable. */
    public static long minorBalance(Entity player, Currency currency) {
        OptionalLong scale = bronzePerMinorUnit(currency);
        if (scale.isEmpty()) return 0L;
        OptionalLong bronze = balance(player);
        return bronze.isEmpty() || bronze.getAsLong() <= 0 ? 0L : bronze.getAsLong() / scale.getAsLong();
    }

    /**
     * Plans how to pay {@code amount} minor units of {@code currency} using carried {@code carried} stacks first and
     * {@code player}'s Numismatic purse for any shortfall. Returns empty if carried + purse still fall short, if the
     * purse currency does not match, or if the shortfall cannot be represented cleanly in denominations.
     */
    public static Optional<HybridPayment> planHybrid(Entity player, Currency currency, List<Stack> carried, long amount) {
        if (amount < 0) return Optional.empty();
        if (amount == 0) return Optional.of(new HybridPayment(List.of(), List.of(), 0L));
        OptionalLong bronzeOpt = balance(player);
        return bronzeOpt.isEmpty() ? Optional.empty() : planHybridBalance(bronzeOpt.getAsLong(), currency, carried, amount);
    }

    static Optional<HybridPayment> planHybridBalance(long purseBronzeBalance, Currency currency, List<Stack> carried, long amount) {
        if (amount < 0 || purseBronzeBalance < 0) return Optional.empty();
        if (amount == 0) return Optional.of(new HybridPayment(List.of(), List.of(), 0L));
        OptionalLong scaleOpt = bronzePerMinorUnit(currency);
        if (scaleOpt.isEmpty()) return Optional.empty();

        long[] have = new long[currency.denominations.size()];
        for (Stack st : carried) {
            for (int i = 0; i < currency.denominations.size(); i++) {
                if (currency.denominations.get(i).matches(st)) {
                    have[i] = Math.addExact(have[i], st.count);
                }
            }
        }
        List<Stack> invPaid = new ArrayList<>();
        long remaining = amount;
        for (int i = 0; i < currency.denominations.size() && remaining > 0; i++) {
            Currency.Denomination d = currency.denominations.get(i);
            long take = Math.min(have[i], remaining / d.value);
            if (take > 0) {
                invPaid.add(d.stack(take));
                remaining -= take * d.value;
            }
        }
        long scale = scaleOpt.getAsLong();
        long purseMinorAvail = purseBronzeBalance / scale;
        if (remaining > purseMinorAvail) return Optional.empty();
        if (remaining == 0) return Optional.of(new HybridPayment(invPaid, List.of(), 0L));

        List<Stack> purseCoins = currency.breakdown(remaining);
        if (currency.value(purseCoins) != remaining) return Optional.empty();
        long bronzeDelta = Math.multiplyExact(remaining, scale);
        return Optional.of(new HybridPayment(invPaid, purseCoins, bronzeDelta));
    }

    /** Plans a bounded partial or full seizure up to {@code maxOwed} using carried coins plus Numismatic purse. */
    public static Optional<HybridPayment> planSeizure(Entity player, Currency currency, List<Stack> carried, long maxOwed) {
        if (maxOwed <= 0) return Optional.empty();
        OptionalLong bronzeOpt = balance(player);
        return bronzeOpt.isEmpty() ? Optional.empty() : planSeizureBalance(bronzeOpt.getAsLong(), currency, carried, maxOwed);
    }

    static Optional<HybridPayment> planSeizureBalance(long purseBronzeBalance, Currency currency, List<Stack> carried, long maxOwed) {
        if (maxOwed <= 0 || purseBronzeBalance < 0) return Optional.empty();
        OptionalLong scaleOpt = bronzePerMinorUnit(currency);
        if (scaleOpt.isEmpty()) return Optional.empty();
        long carriedVal = Math.min(maxOwed, currency.value(carried));
        long purseMinor = purseBronzeBalance / scaleOpt.getAsLong();
        long total = Math.min(maxOwed, carriedVal + purseMinor);
        if (total <= 0) return Optional.empty();
        return planHybridBalance(purseBronzeBalance, currency, carried, total);
    }

    private static final class ReflectiveBackend implements Backend {
        private volatile boolean resolved;
        private boolean ok;
        private Method getUnwrap;
        private Method getValue;
        private Method modifyMethod;

        private synchronized void init() {
            if (resolved) return;
            resolved = true;
            if (ModList.get() == null || !ModList.get().isLoaded(CurrencyResolver.NUMISMATIC_OVERHAUL_MOD)) return;
            try {
                Class<?> attacher = Class.forName(ATTACHER_CLASS);
                Class<?> holder = Class.forName(HOLDER_CLASS);
                getUnwrap = attacher.getMethod("getExampleHolderUnwrap", Entity.class);
                getValue = holder.getMethod("getValue");
                modifyMethod = holder.getMethod("modify", long.class);
                ok = true;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
                LogUtils.getLogger().warn("[MCA: Kingdoms] Numismatic Overhaul purse bridge unavailable: {}", unavailable.toString());
                ok = false;
            }
        }

        @Override
        public boolean available() {
            init();
            return ok;
        }

        @Override
        public OptionalLong balance(Entity player) {
            if (!available() || player == null) return OptionalLong.empty();
            try {
                Object holder = getUnwrap.invoke(null, player);
                if (holder == null) return OptionalLong.empty();
                long value = ((Number) getValue.invoke(holder)).longValue();
                return OptionalLong.of(Math.max(0L, value));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                return OptionalLong.empty();
            }
        }

        @Override
        public boolean modify(Entity player, long bronzeDelta) {
            if (!available() || player == null) return false;
            try {
                Object holder = getUnwrap.invoke(null, player);
                if (holder == null) return false;
                long current = ((Number) getValue.invoke(holder)).longValue();
                if (bronzeDelta < 0 && current < -bronzeDelta) return false;
                modifyMethod.invoke(holder, bronzeDelta);
                return true;
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                return false;
            }
        }
    }
}
