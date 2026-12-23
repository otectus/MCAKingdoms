package dev.otectus.mcakingdoms.compat.currency;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.world.CurrencyResolver;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;

/**
 * Optional reflective bridge to supported Numismatic Overhaul purse APIs:
 * <ul>
 *   <li>Forge 1.20.1 Reforged / Reforged Again {@code 2.0.2}:
 *       {@code tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher#getExampleHolderUnwrap(Entity)} with instance
 *       {@code getValue()} / {@code modify(long)}</li>
 *   <li>NeoForge 1.21.1 Reforged Again {@code 2.0.0} / {@code 2.0.1}:
 *       static {@code tallestred.numismaticoverhaul.cap.CurrencyHolder#getValue(Player)} and {@code modify(Player, long)}</li>
 *   <li>NeoForge 1.21.1 (NotSosig420) {@code 4.0.0}:
 *       {@code notsosig.numismaticoverhaul.cap.CurrencyHolderAttacher#getCurrencyHolder(Entity)} with instance
 *       {@code getValue()} / {@code modify(long, Player)}</li>
 * </ul>
 * Supports dynamic scaling so both bronze-standard ({@code numismaticoverhaul:coins}) and silver-standard (e.g.
 * {@code silver_coin = 1, gold_coin = 100}) currencies convert cleanly with sub-unit bronze remainders preserved.
 */
public final class NumismaticPurseBridge {
    private static final String LOADER_NAME = "forge";
    private static final String TALLESTRED_ATTACHER = "tallestred.numismaticoverhaul.cap.CurrencyHolderAttacher";
    private static final String TALLESTRED_HOLDER = "tallestred.numismaticoverhaul.cap.CurrencyHolder";
    private static final String NOTSOSIG_ATTACHER = "notsosig.numismaticoverhaul.cap.CurrencyHolderAttacher";
    private static final String NOTSOSIG_HOLDER = "notsosig.numismaticoverhaul.cap.CurrencyHolder";
    private static final long LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);

    public enum ReadStatus { OK, NOT_INSTALLED, BRIDGE_UNAVAILABLE, FAILED }

    public enum ModifyStatus { OK, NOT_INSTALLED, BRIDGE_UNAVAILABLE, INSUFFICIENT_FUNDS, INVALID_DELTA, FAILED }

    public record BalanceRead(ReadStatus status, long bronze, String detail) {
        public BalanceRead {
            Objects.requireNonNull(status);
            detail = detail == null ? "" : detail;
        }

        public static BalanceRead ok(long bronze) {
            return new BalanceRead(ReadStatus.OK, bronze, "");
        }

        public static BalanceRead fail(ReadStatus status, String detail) {
            if (status == ReadStatus.OK) throw new IllegalArgumentException("fail status cannot be OK");
            return new BalanceRead(status, 0L, detail);
        }

        public boolean isOk() {
            return status == ReadStatus.OK;
        }

        public OptionalLong optionalBronze() {
            return isOk() ? OptionalLong.of(bronze) : OptionalLong.empty();
        }
    }

    public record ModifyResult(ModifyStatus status, long beforeBronze, long afterBronze, String detail) {
        public ModifyResult {
            Objects.requireNonNull(status);
            detail = detail == null ? "" : detail;
        }

        public static ModifyResult ok(long beforeBronze, long afterBronze) {
            return new ModifyResult(ModifyStatus.OK, beforeBronze, afterBronze, "");
        }

        public static ModifyResult fail(ModifyStatus status, long beforeBronze, long afterBronze, String detail) {
            if (status == ModifyStatus.OK) throw new IllegalArgumentException("fail status cannot be OK");
            return new ModifyResult(status, beforeBronze, afterBronze, detail);
        }

        public boolean isOk() {
            return status == ModifyStatus.OK;
        }
    }

    public record MinorBalance(ReadStatus status, long minorUnits, long bronzeBalance, long bronzeRemainder, long scale, String detail) {
        public MinorBalance {
            Objects.requireNonNull(status);
            detail = detail == null ? "" : detail;
        }

        public boolean isOk() {
            return status == ReadStatus.OK;
        }
    }

    public record Diagnostic(boolean modLoaded, String loader, String dependencyVersion, String adapterName,
                             boolean bridgeAvailable, String lastError) {
        public Diagnostic {
            loader = loader == null ? "" : loader;
            dependencyVersion = dependencyVersion == null ? "" : dependencyVersion;
            adapterName = adapterName == null ? "" : adapterName;
            lastError = lastError == null ? "" : lastError;
        }
    }

    public interface Backend {
        boolean available();
        OptionalLong balance(Entity player);
        boolean modify(Entity player, long bronzeDelta);

        default boolean modLoaded() {
            return true;
        }

        default BalanceRead readBalance(Entity player) {
            if (player == null) return BalanceRead.fail(ReadStatus.FAILED, "No player available");
            OptionalLong value = balance(player);
            if (value.isPresent()) {
                long raw = value.getAsLong();
                return raw < 0
                        ? BalanceRead.fail(ReadStatus.FAILED, "Purse reported negative balance: " + raw)
                        : BalanceRead.ok(raw);
            }
            if (!modLoaded()) return BalanceRead.fail(ReadStatus.NOT_INSTALLED, "Numismatic Overhaul is not installed");
            if (!available()) return BalanceRead.fail(ReadStatus.BRIDGE_UNAVAILABLE, "Numismatic Overhaul purse bridge is unavailable");
            return BalanceRead.fail(ReadStatus.FAILED, "Failed to read Numismatic Overhaul purse balance");
        }

        default ModifyResult modifyBalance(Entity player, long bronzeDelta) {
            if (player == null) return ModifyResult.fail(ModifyStatus.FAILED, 0L, 0L, "No player available");
            if (bronzeDelta == Long.MIN_VALUE) {
                return ModifyResult.fail(ModifyStatus.INVALID_DELTA, 0L, 0L, "Amount overflows supported range");
            }
            BalanceRead before = readBalance(player);
            if (!before.isOk()) {
                ModifyStatus status = switch (before.status()) {
                    case NOT_INSTALLED -> ModifyStatus.NOT_INSTALLED;
                    case BRIDGE_UNAVAILABLE -> ModifyStatus.BRIDGE_UNAVAILABLE;
                    case FAILED, OK -> ModifyStatus.FAILED;
                };
                return ModifyResult.fail(status, 0L, 0L, before.detail());
            }
            long current = before.bronze();
            if (bronzeDelta == 0) return ModifyResult.ok(current, current);
            if (bronzeDelta < 0 && current < -bronzeDelta) {
                return ModifyResult.fail(ModifyStatus.INSUFFICIENT_FUNDS, current, current, "Purse balance is below requested debit");
            }
            if (bronzeDelta > 0 && current > Long.MAX_VALUE - bronzeDelta) {
                return ModifyResult.fail(ModifyStatus.INVALID_DELTA, current, current, "Purse balance would overflow");
            }
            boolean ok = modify(player, bronzeDelta);
            if (!ok) {
                return ModifyResult.fail(ModifyStatus.FAILED, current, current, "Numismatic Overhaul purse update failed");
            }
            return ModifyResult.ok(current, current + bronzeDelta);
        }

        default Diagnostic diagnostic() {
            return new Diagnostic(modLoaded(), LOADER_NAME, modLoaded() ? "custom" : "", available() ? "custom" : "none", available(), "");
        }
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

    /**
     * Plan for voluntary player payments when carried coins include an indivisible higher denomination
     * (e.g. carrying {@code 1 gold_coin} worth 100 silver to pay 50 silver with an empty purse): removes
     * the smallest carried overpayment, credits exact bronze change to the player's Numismatic purse, and
     * deposits exact-value breakdown stacks into the store while preserving saved treasury denominations.
     */
    public record PurseChangePayment(List<Stack> removedFromInventory, List<Stack> storeCoins, long purseCreditBronze) {
        public PurseChangePayment {
            removedFromInventory = List.copyOf(removedFromInventory);
            storeCoins = List.copyOf(storeCoins);
            if (purseCreditBronze <= 0) throw new IllegalArgumentException("purse change credit must be positive");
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

    public static boolean isModLoaded() {
        return backend.modLoaded();
    }

    public static boolean available() {
        return backend.available();
    }

    public static Diagnostic diagnostic() {
        return backend.diagnostic();
    }

    public static String diagnosticSummary() {
        Diagnostic d = diagnostic();
        if (!d.modLoaded()) return "not installed";
        if (d.bridgeAvailable()) {
            return "coins and player purse via " + d.adapterName() + " (gold 10000, silver 100, bronze 1)";
        }
        return "coins available, purse bridge unavailable on " + d.loader()
                + (d.dependencyVersion().isEmpty() ? "" : " v" + d.dependencyVersion())
                + (d.lastError().isEmpty() ? "" : " (" + d.lastError() + ")");
    }

    public static BalanceRead readBalance(Entity player) {
        if (player == null) return BalanceRead.fail(ReadStatus.FAILED, "No player available");
        return backend.readBalance(player);
    }

    /** Current purse balance in raw Numismatic bronze units, if the mod and capability are present on {@code player}. */
    public static OptionalLong balance(Entity player) {
        return readBalance(player).optionalBronze();
    }

    /** Cache-invalidating token representing the player's current live purse balance and read state. */
    public static String balanceToken(Entity player) {
        BalanceRead read = readBalance(player);
        return read.isOk() ? "ok:" + read.bronze() : read.status().name();
    }

    public static ModifyResult modifyBalance(Entity player, long bronzeDelta) {
        if (player == null) return ModifyResult.fail(ModifyStatus.FAILED, 0L, 0L, "No player available");
        return backend.modifyBalance(player, bronzeDelta);
    }

    /** Restores {@code removedBronze} after a post-debit failure and checks that the balance returned cleanly. */
    public static ModifyResult restoreBalance(Entity player, long expectedBefore, long removedBronze) {
        if (removedBronze == 0) return ModifyResult.ok(expectedBefore, expectedBefore);
        if (removedBronze < 0) return ModifyResult.fail(ModifyStatus.INVALID_DELTA, 0L, 0L, "Restore amount must be non-negative");
        ModifyResult result = modifyBalance(player, removedBronze);
        if (result.isOk() && result.afterBronze() != expectedBefore) {
            return ModifyResult.fail(ModifyStatus.FAILED, result.beforeBronze(), result.afterBronze(),
                    "Purse restored to " + result.afterBronze() + " instead of " + expectedBefore);
        }
        return result;
    }

    /** Adds or subtracts raw Numismatic bronze units from {@code player}'s purse; refuses overdrafts. */
    public static boolean modify(Entity player, long bronzeDelta) {
        return modifyBalance(player, bronzeDelta).isOk();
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

    /** Overflow-safe bronze cost of {@code minorAmount} whole minor units of {@code currency}. */
    public static OptionalLong exactBronzeCost(long minorAmount, Currency currency) {
        if (minorAmount < 0) return OptionalLong.empty();
        OptionalLong scale = bronzePerMinorUnit(currency);
        if (scale.isEmpty()) return OptionalLong.empty();
        try {
            return OptionalLong.of(Math.multiplyExact(minorAmount, scale.getAsLong()));
        } catch (ArithmeticException overflow) {
            return OptionalLong.empty();
        }
    }

    /** Structured conversion of the player's purse balance into whole minor units + preserved bronze remainder. */
    public static MinorBalance readMinorBalance(Entity player, Currency currency) {
        OptionalLong scaleOpt = bronzePerMinorUnit(currency);
        if (scaleOpt.isEmpty()) {
            return new MinorBalance(ReadStatus.FAILED, 0L, 0L, 0L, 0L, "Currency does not use Numismatic Overhaul coins");
        }
        BalanceRead read = readBalance(player);
        long scale = scaleOpt.getAsLong();
        if (!read.isOk()) {
            return new MinorBalance(read.status(), 0L, 0L, 0L, scale, read.detail());
        }
        long bronze = read.bronze();
        return new MinorBalance(ReadStatus.OK, bronze / scale, bronze, bronze % scale, scale, "");
    }

    /** Purse balance converted to whole minor units of {@code currency} (rounded down), or 0 when unavailable. */
    public static long minorBalance(Entity player, Currency currency) {
        MinorBalance minor = readMinorBalance(player, currency);
        return minor.isOk() ? minor.minorUnits() : 0L;
    }

    /** Plans a strict purse-only transfer of {@code amount > 0} minor units of {@code currency}. */
    static Optional<HybridPayment> planPurseOnlyBalance(long purseBronzeBalance, Currency currency, long amount) {
        if (amount <= 0 || purseBronzeBalance < 0) return Optional.empty();
        return planHybridBalance(purseBronzeBalance, currency, List.of(), amount);
    }

    /**
     * Plans how to pay {@code amount} minor units of {@code currency} using carried {@code carried} stacks first and
     * {@code player}'s Numismatic purse for any shortfall. Returns empty if carried + purse still fall short, if the
     * purse currency does not match, or if the shortfall cannot be represented cleanly in denominations.
     */
    public static Optional<HybridPayment> planHybrid(Entity player, Currency currency, List<Stack> carried, long amount) {
        if (amount < 0) return Optional.empty();
        if (amount == 0) return Optional.of(new HybridPayment(List.of(), List.of(), 0L));
        BalanceRead read = readBalance(player);
        return !read.isOk() ? Optional.empty() : planHybridBalance(read.bronze(), currency, carried, amount);
    }

    static Optional<HybridPayment> planHybridBalance(long purseBronzeBalance, Currency currency, List<Stack> carried, long amount) {
        if (amount < 0 || purseBronzeBalance < 0) return Optional.empty();
        if (amount == 0) return Optional.of(new HybridPayment(List.of(), List.of(), 0L));
        OptionalLong scaleOpt = bronzePerMinorUnit(currency);
        if (scaleOpt.isEmpty()) return Optional.empty();

        long[] have = new long[currency.denominations.size()];
        for (Stack st : carried) {
            if (st.count <= 0) continue;
            for (int i = 0; i < currency.denominations.size(); i++) {
                if (currency.denominations.get(i).matches(st)) {
                    have[i] = saturatingAdd(have[i], st.count);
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

        try {
            List<Stack> purseCoins = currency.breakdown(remaining);
            if (currency.value(purseCoins) != remaining) return Optional.empty();
            long bronzeDelta = Math.multiplyExact(remaining, scale);
            return Optional.of(new HybridPayment(invPaid, purseCoins, bronzeDelta));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    /**
     * Plans a voluntary player payment that breaks a higher carried denomination (e.g. 1 gold = 100 silver
     * to pay 50 silver) by crediting exact surplus bronze into {@code player}'s Numismatic purse.
     * Never used for non-Numismatic currencies or forced seizures.
     */
    public static Optional<PurseChangePayment> planChangeToPurse(Entity player, Currency currency, List<Stack> carried, long amount) {
        if (amount <= 0 || !available()) return Optional.empty();
        BalanceRead read = readBalance(player);
        return !read.isOk() ? Optional.empty() : planChangeToPurseBalance(read.bronze(), currency, carried, amount);
    }

    static Optional<PurseChangePayment> planChangeToPurseBalance(long currentPurseBronze, Currency currency, List<Stack> carried, long amount) {
        if (amount <= 0 || currentPurseBronze < 0) return Optional.empty();
        OptionalLong scaleOpt = bronzePerMinorUnit(currency);
        if (scaleOpt.isEmpty()) return Optional.empty();
        long scale = scaleOpt.getAsLong();

        int n = currency.denominations.size();
        long[] have = new long[n];
        for (Stack st : carried) {
            if (st.count <= 0) continue;
            for (int i = 0; i < n; i++) {
                if (currency.denominations.get(i).matches(st)) {
                    have[i] = saturatingAdd(have[i], st.count);
                }
            }
        }
        long[] take = new long[n];
        long remaining = amount;
        for (int i = 0; i < n && remaining > 0; i++) {
            Currency.Denomination d = currency.denominations.get(i);
            long count = Math.min(have[i], remaining / d.value);
            if (count > 0) {
                take[i] = count;
                remaining -= count * d.value;
            }
        }
        if (remaining == 0) return Optional.empty(); // exact carried payment already exists

        int bump = -1;
        for (int i = n - 1; i >= 0; i--) {
            if (have[i] > take[i]) {
                bump = i;
                break;
            }
        }
        if (bump < 0) return Optional.empty();
        take[bump]++;

        try {
            long paid = 0L;
            for (int i = 0; i < n; i++) {
                if (take[i] > 0) {
                    paid = Math.addExact(paid, Math.multiplyExact(take[i], currency.denominations.get(i).value));
                }
            }
            for (int i = bump + 1; i < n; i++) {
                long dVal = currency.denominations.get(i).value;
                long excess = paid - amount;
                if (take[i] > 0 && excess >= dVal) {
                    long drop = Math.min(take[i], excess / dVal);
                    take[i] -= drop;
                    paid -= Math.multiplyExact(drop, dVal);
                }
            }
            long surplusMinor = paid - amount;
            if (surplusMinor <= 0) return Optional.empty();
            long changeBronze = Math.multiplyExact(surplusMinor, scale);
            if (currentPurseBronze > Long.MAX_VALUE - changeBronze) return Optional.empty();

            List<Stack> storeCoins = currency.breakdown(amount);
            if (currency.value(storeCoins) != amount) return Optional.empty();
            List<Stack> removed = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                if (take[i] > 0) removed.add(currency.denominations.get(i).stack(take[i]));
            }
            return Optional.of(new PurseChangePayment(removed, storeCoins, changeBronze));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    /** Plans a bounded partial or full seizure up to {@code maxOwed} using carried coins plus Numismatic purse. */
    public static Optional<HybridPayment> planSeizure(Entity player, Currency currency, List<Stack> carried, long maxOwed) {
        if (maxOwed <= 0) return Optional.empty();
        BalanceRead read = readBalance(player);
        return !read.isOk() ? Optional.empty() : planSeizureBalance(read.bronze(), currency, carried, maxOwed);
    }

    static Optional<HybridPayment> planSeizureBalance(long purseBronzeBalance, Currency currency, List<Stack> carried, long maxOwed) {
        if (maxOwed <= 0 || purseBronzeBalance < 0) return Optional.empty();
        OptionalLong scaleOpt = bronzePerMinorUnit(currency);
        if (scaleOpt.isEmpty()) return Optional.empty();
        long carriedVal = cappedCarriedValue(carried, currency, maxOwed);
        long purseMinor = purseBronzeBalance / scaleOpt.getAsLong();
        long total = carriedVal >= maxOwed - purseMinor ? maxOwed : carriedVal + purseMinor;
        if (total <= 0) return Optional.empty();
        return planHybridBalance(purseBronzeBalance, currency, carried, total);
    }

    private static long cappedCarriedValue(List<Stack> carried, Currency currency, long cap) {
        long total = 0L;
        for (Stack st : carried) {
            if (st.count <= 0) continue;
            var denom = currency.denomination(st);
            if (denom.isEmpty()) continue;
            long remaining = cap - total;
            if (remaining <= 0) return cap;
            long unit = denom.get().value;
            long maxCount = remaining / unit;
            if (st.count > maxCount) return cap;
            total += st.count * unit;
        }
        return total;
    }

    private static long saturatingAdd(long a, long b) {
        if (b <= 0) return a;
        return a > Long.MAX_VALUE - b ? Long.MAX_VALUE : a + b;
    }

    /** Probes adapter discovery against {@code loader} without replacing the runtime backend (for deterministic unit tests). */
    public static Diagnostic probeAdapter(ClassLoader loader, String dependencyVersion) {
        AdapterResolution res = resolveAdapter(loader);
        return new Diagnostic(true, LOADER_NAME, dependencyVersion == null ? "" : dependencyVersion,
                res.adapter == null ? "none" : res.adapter.name(), res.adapter != null, res.error);
    }

    private sealed interface PurseAdapter permits StaticHolderAdapter, InstanceHolderAdapter {
        String name();
        long read(Entity player) throws ReflectiveOperationException;
        void write(Entity player, long bronzeDelta, long expectedAfter) throws ReflectiveOperationException;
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
        public void write(Entity player, long bronzeDelta, long expectedAfter) throws ReflectiveOperationException {
            if (!(player instanceof Player)) throw new IllegalArgumentException("Target entity is not a player");
            writeMethod.invoke(null, player, writeTakesTarget ? expectedAfter : bronzeDelta);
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
            Object holder = requireHolder(player);
            return ((Number) getValue.invoke(holder)).longValue();
        }

        @Override
        public void write(Entity player, long bronzeDelta, long expectedAfter) throws ReflectiveOperationException {
            Object holder = requireHolder(player);
            if (modifyTakesPlayer) {
                if (!(player instanceof Player)) throw new IllegalArgumentException("Target entity is not a player");
                modifyMethod.invoke(holder, bronzeDelta, player);
            } else {
                modifyMethod.invoke(holder, bronzeDelta);
            }
        }

        private Object requireHolder(Entity player) throws ReflectiveOperationException {
            Object holder = getHolder.invoke(null, player);
            if (holder == null) throw new IllegalStateException("Player entity has no Numismatic purse holder attached");
            return holder;
        }
    }

    private record AdapterResolution(PurseAdapter adapter, String error) { }

    private static AdapterResolution resolveAdapter(ClassLoader loader) {
        List<String> failures = new ArrayList<>();

        // 1. NeoForge 2.0.0 / 2.0.1: static CurrencyHolder#getValue(Player) + modify(Player, long) / setValue(Player, long).
        try {
            Class<?> holder = Class.forName(TALLESTRED_HOLDER, false, loader);
            Method getValue = findStaticMethod(holder, "getValue", Player.class);
            Method modify = findStaticMethod(holder, "modify", Player.class, long.class);
            boolean usesSetValue = false;
            if (modify == null) {
                modify = findStaticMethod(holder, "setValue", Player.class, long.class);
                usesSetValue = modify != null;
            }
            if (getValue != null && modify != null) {
                return new AdapterResolution(new StaticHolderAdapter("NeoForge static CurrencyHolder", getValue, modify, usesSetValue), "");
            }
        } catch (ClassNotFoundException | LinkageError e) {
            failures.add(TALLESTRED_HOLDER + ": " + e.getClass().getSimpleName());
        }

        // 2. Forge 1.20.1 2.0.2: tallestred CurrencyHolderAttacher#getExampleHolderUnwrap(Entity) + instance modify(long).
        try {
            return new AdapterResolution(resolveInstanceAdapter(
                    "Forge CurrencyHolderAttacher", loader, TALLESTRED_ATTACHER, "getExampleHolderUnwrap",
                    TALLESTRED_HOLDER, false), "");
        } catch (ReflectiveOperationException | LinkageError e) {
            failures.add(TALLESTRED_ATTACHER + ": " + describeThrowable(e));
        }

        // 3. NeoForge NotSosig 4.0.0: notsosig CurrencyHolderAttacher#getCurrencyHolder(Entity) + instance modify(long, Player).
        try {
            return new AdapterResolution(resolveInstanceAdapter(
                    "NeoForge NotSosig CurrencyHolderAttacher", loader, NOTSOSIG_ATTACHER, "getCurrencyHolder",
                    NOTSOSIG_HOLDER, true), "");
        } catch (ReflectiveOperationException | LinkageError e) {
            failures.add(NOTSOSIG_ATTACHER + ": " + describeThrowable(e));
        }

        return new AdapterResolution(null, String.join("; ", failures));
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

    private static Method findStaticMethod(Class<?> type, String name, Class<?>... params) {
        try {
            Method m = type.getMethod(name, params);
            return Modifier.isStatic(m.getModifiers()) ? m : null;
        } catch (NoSuchMethodException | LinkageError absent) {
            return null;
        }
    }

    private static String describeThrowable(Throwable t) {
        Throwable root = (t instanceof InvocationTargetException ite && ite.getCause() != null) ? ite.getCause() : t;
        return root.getMessage() == null || root.getMessage().isBlank()
                ? root.getClass().getSimpleName()
                : root.getClass().getSimpleName() + ": " + root.getMessage();
    }

    private static final class ReflectiveBackend implements Backend {
        private volatile boolean resolved;
        private boolean installed;
        private String dependencyVersion = "";
        private PurseAdapter adapter;
        private volatile String lastError = "";
        private long lastLogNanos;
        private String lastLoggedMessage = "";

        private synchronized void init() {
            if (resolved) return;
            ModList modList = ModList.get();
            if (modList == null) return; // Defer until Forge ModList finishes initializing.
            resolved = true;
            installed = modList.isLoaded(CurrencyResolver.NUMISMATIC_OVERHAUL_MOD);
            if (!installed) return;
            dependencyVersion = modList.getModContainerById(CurrencyResolver.NUMISMATIC_OVERHAUL_MOD)
                    .map(c -> c.getModInfo().getVersion().toString())
                    .orElse("unknown");
            AdapterResolution res = resolveAdapter(NumismaticPurseBridge.class.getClassLoader());
            adapter = res.adapter();
            if (adapter == null) {
                lastError = res.error();
                LogUtils.getLogger().warn("[MCA: Kingdoms] Numismatic Overhaul purse bridge unavailable on {} (dependency version={}): {}",
                        LOADER_NAME, dependencyVersion, lastError);
            }
        }

        private synchronized void logFailure(String operation, Throwable cause) {
            String message = describeThrowable(cause);
            lastError = message;
            long now = System.nanoTime();
            if (now - lastLogNanos >= LOG_INTERVAL_NANOS || !message.equals(lastLoggedMessage)) {
                lastLogNanos = now;
                lastLoggedMessage = message;
                LogUtils.getLogger().warn("[MCA: Kingdoms] Numismatic Overhaul purse {} failed on {} (dependency version={}, adapter={}): {}",
                        operation, LOADER_NAME, dependencyVersion, adapter == null ? "none" : adapter.name(), message);
            }
        }

        @Override
        public boolean modLoaded() {
            init();
            return installed;
        }

        @Override
        public boolean available() {
            init();
            return installed && adapter != null;
        }

        @Override
        public Diagnostic diagnostic() {
            init();
            return new Diagnostic(installed, LOADER_NAME, dependencyVersion,
                    adapter == null ? "none" : adapter.name(), adapter != null, lastError);
        }

        @Override
        public OptionalLong balance(Entity player) {
            return readBalance(player).optionalBronze();
        }

        @Override
        public BalanceRead readBalance(Entity player) {
            if (player == null) return BalanceRead.fail(ReadStatus.FAILED, "No player available");
            init();
            if (!installed) return BalanceRead.fail(ReadStatus.NOT_INSTALLED, "Numismatic Overhaul is not installed");
            if (adapter == null) return BalanceRead.fail(ReadStatus.BRIDGE_UNAVAILABLE, lastError);
            try {
                long value = adapter.read(player);
                if (value < 0) {
                    String err = "Purse reported negative balance: " + value;
                    logFailure("read", new IllegalStateException(err));
                    return BalanceRead.fail(ReadStatus.FAILED, err);
                }
                return BalanceRead.ok(value);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                logFailure("read", failure);
                return BalanceRead.fail(ReadStatus.FAILED, describeThrowable(failure));
            }
        }

        @Override
        public boolean modify(Entity player, long bronzeDelta) {
            return modifyBalance(player, bronzeDelta).isOk();
        }

        @Override
        public ModifyResult modifyBalance(Entity player, long bronzeDelta) {
            if (player == null) return ModifyResult.fail(ModifyStatus.FAILED, 0L, 0L, "No player available");
            if (bronzeDelta == Long.MIN_VALUE) {
                return ModifyResult.fail(ModifyStatus.INVALID_DELTA, 0L, 0L, "Amount overflows supported range");
            }
            init();
            if (!installed) return ModifyResult.fail(ModifyStatus.NOT_INSTALLED, 0L, 0L, "Numismatic Overhaul is not installed");
            if (adapter == null) return ModifyResult.fail(ModifyStatus.BRIDGE_UNAVAILABLE, 0L, 0L, lastError);
            long before;
            try {
                before = adapter.read(player);
                if (before < 0) {
                    return ModifyResult.fail(ModifyStatus.FAILED, before, before, "Purse reported negative balance: " + before);
                }
            } catch (ReflectiveOperationException | LinkageError | RuntimeException readFailure) {
                logFailure("pre-modify read", readFailure);
                return ModifyResult.fail(ModifyStatus.FAILED, 0L, 0L, describeThrowable(readFailure));
            }
            if (bronzeDelta == 0) return ModifyResult.ok(before, before);
            if (bronzeDelta < 0 && before < -bronzeDelta) {
                return ModifyResult.fail(ModifyStatus.INSUFFICIENT_FUNDS, before, before, "Purse balance is below requested debit");
            }
            if (bronzeDelta > 0 && before > Long.MAX_VALUE - bronzeDelta) {
                return ModifyResult.fail(ModifyStatus.INVALID_DELTA, before, before, "Purse balance would overflow");
            }
            long expected = before + bronzeDelta;
            try {
                adapter.write(player, bronzeDelta, expected);
                long after = adapter.read(player);
                if (after == expected) return ModifyResult.ok(before, after);
                if (after != before) {
                    // Undo partial/clamped mutation cleanly if possible before reporting failure.
                    try {
                        adapter.write(player, before - after, before);
                    } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { }
                }
                String mismatch = "Purse balance after update was " + after + " instead of " + expected;
                logFailure("post-modify verify", new IllegalStateException(mismatch));
                return ModifyResult.fail(ModifyStatus.FAILED, before, after, mismatch);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException writeFailure) {
                long after = before;
                try {
                    after = adapter.read(player);
                    if (after != before) {
                        adapter.write(player, before - after, before);
                        after = adapter.read(player);
                    }
                } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) { }
                logFailure("write", writeFailure);
                return ModifyResult.fail(ModifyStatus.FAILED, before, after, describeThrowable(writeFailure));
            }
        }
    }
}
