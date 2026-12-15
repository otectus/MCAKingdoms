package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * One exact kind of item and how many of it, as the Living Realms model keeps custody of it: the registry id, the item's
 * NBT in its SNBT form (empty for none, so damage, enchantments and names are part of the identity), the count, and the
 * maximum stack size and durability observed when the item entered custody. Two stacks are the same kind only when id
 * and NBT are identical; a planning category such as "grain" never replaces this identity.
 *
 * <p>The model never needs Minecraft's registries: {@code ItemStack} is built only at the world boundary, so custody,
 * reservations and conservation are checked by plain code and unit tests.
 */
public final class Stack {
    public String item = "minecraft:air";
    public String nbt = "";
    public long count;
    /** Largest count one inventory slot holds for this item (observed on entry; 64 when never observed). */
    public int max = 64;
    /** Durability of a damageable item (0 for none); used by tool wear. */
    public int maxDamage;

    public Stack() {
    }

    public Stack(String item, String nbt, long count, int max, int maxDamage) {
        this.item = Objects.requireNonNull(item);
        this.nbt = nbt == null ? "" : nbt;
        this.count = count;
        this.max = Math.max(1, max);
        this.maxDamage = Math.max(0, maxDamage);
        if (count < 0) throw new IllegalArgumentException("negative stack");
    }

    public static Stack of(String item, long count) {
        return new Stack(item, "", count, 64, 0);
    }

    public Stack copy() {
        return new Stack(item, nbt, count, max, maxDamage);
    }

    public Stack withCount(long amount) {
        return new Stack(item, nbt, amount, max, maxDamage);
    }

    public boolean sameKind(Stack other) {
        return other != null && item.equals(other.item) && nbt.equals(other.nbt);
    }

    public String kindKey() {
        return nbt.isEmpty() ? item : item + nbt;
    }

    /** Inventory slots this many items occupy. */
    public long slots() {
        return count <= 0 ? 0 : (count + max - 1) / max;
    }

    @Override
    public String toString() {
        return count + "x" + kindKey();
    }

    // ---- multiset helpers --------------------------------------------------------------------------------------------

    /** Adds {@code add} into {@code into}, merging same kinds; counts are checked against overflow. */
    public static void merge(List<Stack> into, Collection<Stack> add) {
        for (Stack s : add) {
            if (s.count <= 0) continue;
            Stack found = null;
            for (Stack existing : into) if (existing.sameKind(s)) { found = existing; break; }
            if (found == null) into.add(s.copy());
            else {
                found.count = Math.addExact(found.count, s.count);
                found.max = Math.max(found.max, s.max);
                found.maxDamage = Math.max(found.maxDamage, s.maxDamage);
            }
        }
    }

    public static long count(Collection<Stack> stacks, Stack kind) {
        long n = 0;
        for (Stack s : stacks) if (s.sameKind(kind)) n = Math.addExact(n, s.count);
        return n;
    }

    public static long countItem(Collection<Stack> stacks, String item) {
        long n = 0;
        for (Stack s : stacks) if (s.item.equals(item)) n = Math.addExact(n, s.count);
        return n;
    }

    /** True when every stack of {@code wanted} is present in {@code in} at least that often. */
    public static boolean contains(Collection<Stack> in, Collection<Stack> wanted) {
        List<Stack> need = new ArrayList<>();
        merge(need, wanted);
        for (Stack s : need) if (count(in, s) < s.count) return false;
        return true;
    }

    /** Removes exactly {@code wanted} from {@code from}; throws (changing nothing) when anything is short. */
    public static void remove(List<Stack> from, Collection<Stack> wanted) {
        if (!contains(from, wanted)) throw new IllegalStateException("Stock is short of " + wanted);
        for (Stack want : wanted) {
            long left = want.count;
            for (var it = from.iterator(); it.hasNext() && left > 0; ) {
                Stack s = it.next();
                if (!s.sameKind(want)) continue;
                long take = Math.min(left, s.count);
                s.count -= take;
                left -= take;
                if (s.count == 0) it.remove();
            }
        }
    }

    public static long totalSlots(Collection<Stack> stacks) {
        long n = 0;
        for (Stack s : stacks) n = Math.addExact(n, s.slots());
        return n;
    }

    public static long totalCount(Collection<Stack> stacks) {
        long n = 0;
        for (Stack s : stacks) n = Math.addExact(n, s.count);
        return n;
    }

    public static List<Stack> copyAll(Collection<Stack> stacks) {
        List<Stack> out = new ArrayList<>();
        for (Stack s : stacks) out.add(s.copy());
        return out;
    }

    /** True when both lists hold the same multiset. */
    public static boolean sameMultiset(Collection<Stack> a, Collection<Stack> b) {
        return contains(a, b) && contains(b, a);
    }
}
