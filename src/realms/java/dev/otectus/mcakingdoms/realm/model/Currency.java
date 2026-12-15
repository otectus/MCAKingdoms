package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A frozen description of physical money (handoff 7.2): which provider and profile it comes from, its semantic revision,
 * and the exact items that are its denominations with their values in minor units. Amounts are checked {@code long}s of
 * minor units. A balance is always the value of coins actually held; a bill, a promise or a reservation never adds to it.
 *
 * <p>Payment uses exact stacks: {@link #plan} finds which coins the payer hands over and, when the payer cannot make the
 * amount exactly, which coins the payee hands back as change. When neither works, payment is blocked with a reason rather
 * than rounded in either party's favour. Non-decimal denominations are supported.
 */
public final class Currency {
    public String id = "mcakingdoms:emerald";
    public String provider = "minecraft";
    public String profile = "default";
    public int revision = 1;
    /** Denominations, largest value first. */
    public List<Denomination> denominations = new ArrayList<>();
    public String unit = "emerald";

    public static final class Denomination {
        public String item;
        public String nbt = "";
        public long value;

        public Denomination() {
        }

        public Denomination(String item, String nbt, long value) {
            this.item = Objects.requireNonNull(item);
            this.nbt = nbt == null ? "" : nbt;
            this.value = value;
            if (value <= 0) throw new IllegalArgumentException("denomination value must be positive");
        }

        public boolean matches(Stack stack) {
            return stack.item.equals(item) && stack.nbt.equals(nbt);
        }

        public Stack stack(long count) {
            return new Stack(item, nbt, count, 64, 0);
        }
    }

    public Currency() {
    }

    public Currency(String id, String provider, String profile, int revision, String unit, List<Denomination> denominations) {
        this.id = id;
        this.provider = provider;
        this.profile = profile;
        this.revision = revision;
        this.unit = unit;
        this.denominations = new ArrayList<>(denominations);
        this.denominations.sort(Comparator.comparingLong((Denomination d) -> d.value).reversed());
        validate();
    }

    /** Emeralds and blocks of emerald (nine each): the fallback when no other provider is configured or supported. */
    public static Currency emeralds() {
        return new Currency("mcakingdoms:emerald", "minecraft", "default", 1, "emerald",
                List.of(new Denomination("minecraft:emerald_block", "", 9), new Denomination("minecraft:emerald", "", 1)));
    }

    public void validate() {
        if (denominations.isEmpty()) throw new IllegalArgumentException("a currency needs at least one denomination");
        for (int i = 0; i < denominations.size(); i++)
            for (int j = i + 1; j < denominations.size(); j++)
                if (denominations.get(i).item.equals(denominations.get(j).item) && denominations.get(i).nbt.equals(denominations.get(j).nbt))
                    throw new IllegalArgumentException("duplicate denomination " + denominations.get(i).item);
    }

    /** A stable fingerprint of what this money means; a changed fingerprint is a different currency. */
    public String fingerprint() {
        StringBuilder out = new StringBuilder(id).append('|').append(provider).append('|').append(profile).append('|').append(revision);
        for (Denomination d : denominations) out.append('|').append(d.item).append(d.nbt).append('=').append(d.value);
        return out.toString();
    }

    public Optional<Denomination> denomination(Stack stack) {
        for (Denomination d : denominations) if (d.matches(stack)) return Optional.of(d);
        return Optional.empty();
    }

    public boolean isMoney(Stack stack) {
        return denomination(stack).isPresent();
    }

    /** Value of the money among {@code stacks}; anything that is not this currency counts nothing. */
    public long value(List<Stack> stacks) {
        long total = 0;
        for (Stack s : stacks) {
            var d = denomination(s);
            if (d.isPresent()) total = Math.addExact(total, Math.multiplyExact(s.count, d.get().value));
        }
        return total;
    }

    long[] counts(List<Stack> stacks) {
        long[] out = new long[denominations.size()];
        for (Stack s : stacks)
            for (int i = 0; i < denominations.size(); i++)
                if (denominations.get(i).matches(s)) out[i] = Math.addExact(out[i], s.count);
        return out;
    }

    /** The coins a payer hands over and the change it receives back. */
    public record Plan(List<Stack> paid, List<Stack> change, long amount) {
        public long overpaid(Currency currency) {
            return currency.value(paid) - amount;
        }
    }

    /**
     * How {@code amount} moves from {@code payer}'s money to {@code payee}: exact coins when the payer can make the amount,
     * otherwise the smallest payable overpayment and exact change from the payee (who may use the coins just received).
     * Empty when neither is possible: the caller reports the payment as blocked, never rounds it.
     */
    public Optional<Plan> plan(List<Stack> payer, List<Stack> payee, long amount) {
        if (amount < 0) throw new IllegalArgumentException("negative amount");
        if (amount == 0) return Optional.of(new Plan(List.of(), List.of(), 0));
        long[] have = counts(payer);
        long[] exact = make(have, amount);
        if (exact != null) return Optional.of(new Plan(stacks(exact), List.of(), amount));
        long smallest = denominations.get(denominations.size() - 1).value;
        long largest = denominations.get(0).value;
        // Overpay by the least amount the payer can actually hand over, then ask for exact change.
        for (long over = amount + 1; over <= amount + largest; over += Math.max(1, gcd())) {
            long[] paid = make(have, over);
            if (paid == null) continue;
            long[] payeeCoins = counts(payee);
            for (int i = 0; i < paid.length; i++) payeeCoins[i] = Math.addExact(payeeCoins[i], paid[i]);
            long[] change = make(payeeCoins, over - amount);
            if (change != null) return Optional.of(new Plan(stacks(paid), stacks(change), amount));
        }
        return Optional.empty();
    }

    private long gcd() {
        long g = 0;
        for (Denomination d : denominations) g = gcd(g, d.value);
        return g == 0 ? 1 : g;
    }

    private static long gcd(long a, long b) {
        while (b != 0) { long t = a % b; a = b; b = t; }
        return a;
    }

    /**
     * Coin counts (by denomination index) adding exactly to {@code amount} using at most {@code have}, or null. Large
     * amounts are reduced greedily with the largest coins first, keeping a margin the exact search then settles.
     */
    long[] make(long[] have, long amount) {
        int n = denominations.size();
        long[] use = new long[n];
        long remaining = amount;
        long largest = denominations.get(0).value;
        long margin = Math.max(largest * 4, 4096);
        long total = 0;
        for (int i = 0; i < n; i++) total = Math.addExact(total, Math.multiplyExact(have[i], denominations.get(i).value));
        if (total < amount) return null;
        long[] left = have.clone();
        for (int i = 0; i < n && remaining > margin; i++) {
            long value = denominations.get(i).value;
            long take = Math.min(left[i], (remaining - margin) / value);
            use[i] += take;
            left[i] -= take;
            remaining -= take * value;
        }
        if (remaining > 2_000_000) return null; // the remaining search would be unbounded; a caller pays in parts
        long[] rest = bounded(left, (int) remaining);
        if (rest == null) return null;
        for (int i = 0; i < n; i++) use[i] += rest[i];
        return use;
    }

    /** Exact bounded coin change by dynamic programming over amounts up to {@code target}. */
    private long[] bounded(long[] have, int target) {
        int n = denominations.size();
        // Bounded-count reachability: one pass per denomination, counting that coin's uses along each new path.
        boolean[] reach = new boolean[target + 1];
        reach[0] = true;
        int[] prev = new int[target + 1];
        int[] prevCoin = new int[target + 1];
        java.util.Arrays.fill(prev, -2);
        prev[0] = -1;
        for (int i = 0; i < n; i++) {
            int value = (int) Math.min(Integer.MAX_VALUE, denominations.get(i).value);
            long limit = have[i];
            if (limit <= 0 || value > target) continue;
            int[] count = new int[target + 1];
            for (int a = value; a <= target; a++) {
                if (!reach[a] && reach[a - value] && count[a - value] < limit) {
                    reach[a] = true;
                    count[a] = count[a - value] + 1;
                    prev[a] = a - value;
                    prevCoin[a] = i;
                }
            }
        }
        if (!reach[target]) return null;
        long[] out = new long[n];
        int a = target;
        while (a > 0) {
            out[prevCoin[a]]++;
            a = prev[a];
        }
        for (int i = 0; i < n; i++) if (out[i] > have[i]) return null;
        return out;
    }

    List<Stack> stacks(long[] counts) {
        List<Stack> out = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) if (counts[i] > 0) out.add(denominations.get(i).stack(counts[i]));
        return out;
    }

    /** The fewest coins worth exactly {@code amount}, for minting-free display ("12 = 1 block + 3 emeralds"). */
    public List<Stack> breakdown(long amount) {
        List<Stack> out = new ArrayList<>();
        long left = amount;
        for (Denomination d : denominations) {
            long n = left / d.value;
            if (n > 0) { out.add(d.stack(n)); left -= n * d.value; }
        }
        return out;
    }
}
