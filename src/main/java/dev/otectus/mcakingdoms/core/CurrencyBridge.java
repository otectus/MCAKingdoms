package dev.otectus.mcakingdoms.core;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.fml.ModList;

import java.util.*;

/**
 * Neutral denomination and exact-change cash helper for standalone warfare contracts, ransoms, and escrows.
 * Defaults to documented vanilla emerald denominations ({@code minecraft:emerald=1}, {@code minecraft:emerald_block=9})
 * with optional reflective recognition of Custom Trade Currency or Numismatic Overhaul when installed.
 */
public final class CurrencyBridge {
    private CurrencyBridge() {
    }

    public record Denomination(String itemId, long value) {
        public Denomination {
            if (itemId == null || itemId.isBlank() || value <= 0) throw new IllegalArgumentException("invalid denomination");
        }
    }

    public record Descriptor(String id, List<Denomination> denominations) {
        public Descriptor {
            List<Denomination> sorted = new ArrayList<>(denominations);
            sorted.sort(Comparator.comparingLong(Denomination::value).reversed().thenComparing(Denomination::itemId));
            denominations = List.copyOf(sorted);
        }

        public Optional<Denomination> unit(String itemId) {
            for (Denomination d : denominations) if (d.itemId().equals(itemId)) return Optional.of(d);
            return Optional.empty();
        }

        public long valueOf(List<ItemStack> stacks) {
            long total = 0;
            for (ItemStack stack : stacks) {
                if (stack.isEmpty()) continue;
                String id = String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem()));
                var d = unit(id).orElse(null);
                if (d != null) total = Math.addExact(total, Math.multiplyExact(d.value(), stack.getCount()));
            }
            return total;
        }
    }

    public static final Descriptor EMERALDS = new Descriptor("mcakingdoms:emeralds",
            List.of(new Denomination("minecraft:emerald_block", 9L), new Denomination("minecraft:emerald", 1L)));

    public static Descriptor defaultStandalone() {
        return EMERALDS;
    }

    public static Descriptor fromConfigured(List<? extends String> entries, String id) {
        List<Denomination> parsed = new ArrayList<>();
        if (entries != null) {
            for (String entry : entries) {
                if (entry == null) continue;
                int eq = entry.indexOf('=');
                if (eq <= 0 || eq >= entry.length() - 1) continue;
                String item = entry.substring(0, eq).strip();
                ResourceLocation rl = ResourceLocation.tryParse(item);
                if (rl == null || !BuiltInRegistries.ITEM.containsKey(rl)) continue;
                try {
                    long val = Long.parseLong(entry.substring(eq + 1).strip());
                    if (val > 0) parsed.add(new Denomination(rl.toString(), val));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return parsed.isEmpty() ? EMERALDS : new Descriptor(id == null || id.isBlank() ? "mcakingdoms:configured" : id, parsed);
    }

    /** Exact change plan from available counts (itemId -> count). Empty if exact change cannot be formed. */
    public static Optional<Map<String, Long>> planExact(Descriptor descriptor, Map<String, Long> available, long amount) {
        if (amount < 0) return Optional.empty();
        if (amount == 0) return Optional.of(Map.of());
        Map<String, Long> take = new LinkedHashMap<>();
        long remaining = amount;
        for (Denomination d : descriptor.denominations()) {
            long have = available.getOrDefault(d.itemId(), 0L);
            if (have <= 0 || d.value() > remaining) continue;
            long count = Math.min(have, remaining / d.value());
            if (count > 0) {
                take.put(d.itemId(), count);
                remaining -= count * d.value();
            }
        }
        return remaining == 0 ? Optional.of(Collections.unmodifiableMap(take)) : Optional.empty();
    }

    /** Exact payout stacks (largest denominations first) or empty if no unit divides remaining amount. */
    public static Optional<List<ItemStack>> makeStacks(Descriptor descriptor, long amount) {
        if (amount < 0) return Optional.empty();
        if (amount == 0) return Optional.of(List.of());
        List<ItemStack> out = new ArrayList<>();
        long remaining = amount;
        for (Denomination d : descriptor.denominations()) {
            if (d.value() > remaining) continue;
            ResourceLocation rl = ResourceLocation.tryParse(d.itemId());
            if (rl == null) continue;
            Item item = BuiltInRegistries.ITEM.getOptional(rl).orElse(Items.AIR);
            if (item == Items.AIR) continue;
            long count = remaining / d.value();
            remaining -= count * d.value();
            int maxStack = Math.max(1, item.getDefaultMaxStackSize());
            while (count > 0) {
                int chunk = (int) Math.min(maxStack, count);
                out.add(new ItemStack(item, chunk));
                count -= chunk;
            }
        }
        return remaining == 0 ? Optional.of(List.copyOf(out)) : Optional.empty();
    }

    public static long countPlayerCash(ServerPlayer player, Descriptor descriptor) {
        if (player == null || descriptor == null) return 0L;
        long total = 0L;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (st.isEmpty()) continue;
            String id = String.valueOf(BuiltInRegistries.ITEM.getKey(st.getItem()));
            var d = descriptor.unit(id).orElse(null);
            if (d != null) {
                long stackVal = Math.multiplyExact(d.value(), (long) st.getCount());
                total = (Long.MAX_VALUE - total < stackVal) ? Long.MAX_VALUE : total + stackVal;
            }
        }
        OptionalLong unitBronze = NumismaticPurseCompat.bronzePerMinorUnit(descriptor);
        if (unitBronze.isPresent() && NumismaticPurseCompat.isAvailable()) {
            long purseUnits = NumismaticPurseCompat.wholeUnits(player, unitBronze.getAsLong());
            total = (Long.MAX_VALUE - total < purseUnits) ? Long.MAX_VALUE : total + purseUnits;
        }
        return total;
    }

    /**
     * Plans a hybrid payment using physical coins up to {@code amount} plus Numismatic purse shortfall,
     * or smallest physical overpayment with exact change returned to the Numismatic purse.
     */
    record PursePaymentPlan(Map<String, Long> physicalTake, long purseBronzeDelta) {
    }

    static Optional<PursePaymentPlan> planWithPurse(Descriptor descriptor, Map<String, Long> available,
                                                    long purseBronze, long amount) {
        if (descriptor == null || amount < 0L || purseBronze < 0L) return Optional.empty();
        if (amount == 0L) return Optional.of(new PursePaymentPlan(Map.of(), 0L));
        OptionalLong unitBronzeOpt = NumismaticPurseCompat.bronzePerMinorUnit(descriptor);
        if (unitBronzeOpt.isEmpty()) return Optional.empty();
        long unitBronze = unitBronzeOpt.getAsLong();

        // 1. Take largest physical coins up to amount and cover any shortfall from purse.
        Map<String, Long> take = new LinkedHashMap<>();
        long remaining = amount;
        for (Denomination d : descriptor.denominations()) {
            long have = available.getOrDefault(d.itemId(), 0L);
            if (have <= 0L || d.value() > remaining) continue;
            long count = Math.min(have, remaining / d.value());
            if (count > 0L) {
                take.put(d.itemId(), count);
                remaining -= Math.multiplyExact(count, d.value());
            }
        }
        long purseUnits = purseBronze / unitBronze;
        if (remaining <= purseUnits) {
            try {
                long debitBronze = remaining == 0L ? 0L : Math.multiplyExact(remaining, unitBronze);
                return Optional.of(new PursePaymentPlan(Collections.unmodifiableMap(take), -debitBronze));
            } catch (ArithmeticException overflow) {
                return Optional.empty();
            }
        }

        // 2. Eliminate exact-change lockout (e.g. carrying 1 gold = 100 silver to pay 50 silver):
        //    overpay with the smallest available higher denomination and return exact change to purse.
        List<Denomination> denoms = descriptor.denominations();
        long[] counts = new long[denoms.size()];
        for (int i = 0; i < denoms.size(); i++) {
            counts[i] = take.getOrDefault(denoms.get(i).itemId(), 0L);
        }
        int bumpIndex = -1;
        for (int i = denoms.size() - 1; i >= 0; i--) {
            long have = available.getOrDefault(denoms.get(i).itemId(), 0L);
            if (have > counts[i]) {
                bumpIndex = i;
                break;
            }
        }
        if (bumpIndex < 0) return Optional.empty();
        counts[bumpIndex]++;
        long paid = 0L;
        try {
            for (int i = 0; i < denoms.size(); i++) {
                if (counts[i] > 0L) {
                    paid = Math.addExact(paid, Math.multiplyExact(counts[i], denoms.get(i).value()));
                }
            }
            // Drop any smaller coins no longer needed now that the higher denomination covers them.
            for (int i = bumpIndex + 1; i < denoms.size(); i++) {
                long dVal = denoms.get(i).value();
                long excess = paid - amount;
                if (counts[i] > 0L && excess >= dVal) {
                    long drop = Math.min(counts[i], excess / dVal);
                    counts[i] -= drop;
                    paid -= Math.multiplyExact(drop, dVal);
                }
            }
            long changeUnits = paid - amount;
            if (changeUnits <= 0L) return Optional.empty();
            long changeBronze = Math.multiplyExact(changeUnits, unitBronze);
            if (purseBronze > Long.MAX_VALUE - changeBronze) return Optional.empty();
            Map<String, Long> overTake = new LinkedHashMap<>();
            for (int i = 0; i < denoms.size(); i++) {
                if (counts[i] > 0L) overTake.put(denoms.get(i).itemId(), counts[i]);
            }
            return Optional.of(new PursePaymentPlan(Collections.unmodifiableMap(overTake), changeBronze));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    public static boolean takePlayerCash(ServerPlayer player, Descriptor descriptor, long amount) {
        if (player == null || descriptor == null || amount < 0) return false;
        if (amount == 0) return true;
        Map<String, Long> available = new LinkedHashMap<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (st.isEmpty()) continue;
            String id = String.valueOf(BuiltInRegistries.ITEM.getKey(st.getItem()));
            if (descriptor.unit(id).isPresent()) available.merge(id, (long) st.getCount(), Long::sum);
        }
        var plan = planExact(descriptor, available, amount).orElse(null);
        if (plan != null) {
            return removePhysicalCoins(player, plan);
        }
        if (NumismaticPurseCompat.bronzePerMinorUnit(descriptor).isEmpty() || !NumismaticPurseCompat.isAvailable()) {
            return false;
        }
        OptionalLong purseBronze = NumismaticPurseCompat.balanceBronze(player);
        if (purseBronze.isEmpty()) return false;
        PursePaymentPlan pursePlan = planWithPurse(descriptor, available, purseBronze.getAsLong(), amount).orElse(null);
        if (pursePlan == null) return false;

        long delta = pursePlan.purseBronzeDelta();
        if (delta < 0L) {
            long debit = -delta;
            if (!NumismaticPurseCompat.debitBronze(player, debit)) {
                return false;
            }
            if (!pursePlan.physicalTake().isEmpty() && !removePhysicalCoins(player, pursePlan.physicalTake())) {
                NumismaticPurseCompat.creditBronze(player, debit);
                return false;
            }
            return true;
        } else if (delta > 0L) {
            List<ItemStack> removedBackup = snapshotRemovedPhysical(player, pursePlan.physicalTake());
            if (!removePhysicalCoins(player, pursePlan.physicalTake())) {
                return false;
            }
            if (!NumismaticPurseCompat.creditBronze(player, delta)) {
                restorePhysicalBackup(player, removedBackup);
                return false;
            }
            return true;
        }
        return removePhysicalCoins(player, pursePlan.physicalTake());
    }

    private static boolean removePhysicalCoins(ServerPlayer player, Map<String, Long> plan) {
        if (plan.isEmpty()) return true;
        // Verify full availability before mutating any slot.
        Map<String, Long> check = new LinkedHashMap<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack st = player.getInventory().getItem(i);
            if (st.isEmpty()) continue;
            String id = String.valueOf(BuiltInRegistries.ITEM.getKey(st.getItem()));
            if (plan.containsKey(id)) check.merge(id, (long) st.getCount(), Long::sum);
        }
        for (var entry : plan.entrySet()) {
            if (check.getOrDefault(entry.getKey(), 0L) < entry.getValue()) return false;
        }
        for (var entry : plan.entrySet()) {
            long rem = entry.getValue();
            for (int i = 0; i < player.getInventory().getContainerSize() && rem > 0; i++) {
                ItemStack st = player.getInventory().getItem(i);
                if (st.isEmpty()) continue;
                if (!entry.getKey().equals(String.valueOf(BuiltInRegistries.ITEM.getKey(st.getItem())))) continue;
                int take = (int) Math.min(rem, st.getCount());
                st.shrink(take);
                if (st.isEmpty()) player.getInventory().setItem(i, ItemStack.EMPTY);
                rem -= take;
            }
        }
        player.getInventory().setChanged();
        return true;
    }

    private static List<ItemStack> snapshotRemovedPhysical(ServerPlayer player, Map<String, Long> plan) {
        List<ItemStack> out = new ArrayList<>();
        for (var entry : plan.entrySet()) {
            ResourceLocation rl = ResourceLocation.tryParse(entry.getKey());
            if (rl == null) continue;
            Item item = BuiltInRegistries.ITEM.getOptional(rl).orElse(Items.AIR);
            if (item == Items.AIR) continue;
            long rem = entry.getValue();
            int max = Math.max(1, item.getDefaultMaxStackSize());
            while (rem > 0L) {
                int chunk = (int) Math.min(max, rem);
                out.add(new ItemStack(item, chunk));
                rem -= chunk;
            }
        }
        return out;
    }

    private static void restorePhysicalBackup(ServerPlayer player, List<ItemStack> stacks) {
        for (ItemStack st : stacks) {
            ItemStack copy = st.copy();
            if (!player.getInventory().add(copy) && !copy.isEmpty()) {
                player.drop(copy, false);
            }
        }
        player.getInventory().setChanged();
    }

    public static boolean givePlayerCash(ServerPlayer player, Descriptor descriptor, long amount) {
        if (player == null || amount < 0) return false;
        var stacks = makeStacks(descriptor, amount).orElse(null);
        if (stacks == null) return false;
        for (ItemStack st : stacks) {
            ItemStack copy = st.copy();
            if (!player.getInventory().add(copy) && !copy.isEmpty()) {
                player.drop(copy, false);
            }
        }
        player.getInventory().setChanged();
        return true;
    }

    public static boolean hasNumismaticOverhaul() {
        return ModList.get() != null && ModList.get().isLoaded("numismaticoverhaul");
    }
}
