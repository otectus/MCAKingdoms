package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Stack;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The world boundary of custody: converting between real {@link ItemStack}s and the model's exact {@link Stack}s. The
 * NBT is kept whole (damage, enchantments, names), so a sword with a name is never confused with a plain one.
 */
public final class RealmItems {
    private RealmItems() {
    }

    private static RegistryOps<net.minecraft.nbt.Tag> nbtOps() {
        var server = ServerLifecycleHooks.getCurrentServer();
        HolderLookup.Provider registries = server != null ? server.registryAccess() : RegistryAccess.EMPTY;
        return RegistryOps.create(NbtOps.INSTANCE, registries);
    }

    public static Stack of(ItemStack stack) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String serialized = "";
        if (!stack.isComponentsPatchEmpty()) {
            serialized = DataComponentPatch.CODEC.encodeStart(nbtOps(), stack.getComponentsPatch())
                    .result()
                    .filter(t -> t instanceof CompoundTag c && !c.isEmpty())
                    .map(Object::toString)
                    .orElse("");
        }
        return new Stack(id == null ? "minecraft:air" : id.toString(), serialized, stack.getCount(),
                stack.getMaxStackSize(), stack.isDamageableItem() ? stack.getMaxDamage() : 0);
    }

    /** Creates a model stack with the registered item's real max stack size and durability when loaded. */
    public static Stack stackOf(String id, long count) {
        if (count <= 0) return Stack.of(id, count);
        try {
            var found = item(id);
            if (found.isPresent()) {
                ItemStack real = new ItemStack(found.get());
                return new Stack(id, "", count, real.getMaxStackSize(), real.isDamageableItem() ? real.getMaxDamage() : 0);
            }
        } catch (Throwable ignored) {
            // Registries may not be bootstrapped during pure unit tests.
        }
        return Stack.of(id, count);
    }

    public static Optional<Item> item(String id) {
        ResourceLocation key = ResourceLocation.tryParse(id);
        if (key == null) return Optional.empty();
        Item item = BuiltInRegistries.ITEM.getOptional(key).orElse(null);
        return item == null || item == Items.AIR ? Optional.empty() : Optional.of(item);
    }

    /** Real item stacks for a model stack, split at the item's own stack size; empty when the item no longer exists. */
    public static List<ItemStack> stacks(Stack stack) {
        List<ItemStack> out = new ArrayList<>();
        var item = item(stack.item);
        if (item.isEmpty() || stack.count <= 0) return out;
        DataComponentPatch patch = DataComponentPatch.EMPTY;
        if (!stack.nbt.isEmpty()) {
            try {
                CompoundTag parsed = TagParser.parseTag(stack.nbt);
                if (parsed.contains("Damage", net.minecraft.nbt.Tag.TAG_ANY_NUMERIC)) {
                    int legacyDamage = parsed.getInt("Damage");
                    parsed.remove("Damage");
                    if (!parsed.contains("minecraft:damage", net.minecraft.nbt.Tag.TAG_ANY_NUMERIC) && legacyDamage > 0) {
                        parsed.putInt("minecraft:damage", legacyDamage);
                    }
                }
                patch = DataComponentPatch.CODEC.parse(nbtOps(), parsed).result().orElse(DataComponentPatch.EMPTY);
            } catch (com.mojang.brigadier.exceptions.CommandSyntaxException damaged) { return out; }
        }
        long left = stack.count;
        int max = new ItemStack(item.get()).getMaxStackSize();
        while (left > 0) {
            int n = (int) Math.min(left, max);
            ItemStack real = new ItemStack(item.get(), n);
            if (!patch.isEmpty()) real.applyComponents(patch);
            out.add(real);
            left -= n;
        }
        return out;
    }

    public static List<ItemStack> stacks(List<Stack> stacks) {
        List<ItemStack> out = new ArrayList<>();
        for (Stack s : stacks) out.addAll(stacks(s));
        return out;
    }

    /** Whether every model stack can still become a real item (missing mods make an item unrepresentable). */
    public static boolean representable(List<Stack> stacks) {
        for (Stack s : stacks) if (item(s.item).isEmpty()) return false;
        return true;
    }

    /** Exact stacks present in a player's main inventory (hotbar and backpack, not armour or offhand). */
    public static List<Stack> inventory(Inventory inventory) {
        List<Stack> out = new ArrayList<>();
        for (int i = 0; i < inventory.items.size(); i++) {
            ItemStack s = inventory.items.get(i);
            if (!s.isEmpty()) Stack.merge(out, List.of(of(s)));
        }
        return out;
    }

    /** Removes exactly {@code wanted} from the main inventory, or nothing when anything is short. */
    public static boolean remove(Inventory inventory, List<Stack> wanted) {
        if (!Stack.contains(inventory(inventory), wanted)) return false;
        for (Stack want : wanted) {
            long left = want.count;
            for (int i = 0; i < inventory.items.size() && left > 0; i++) {
                ItemStack s = inventory.items.get(i);
                if (s.isEmpty() || !of(s).sameKind(want)) continue;
                int take = (int) Math.min(left, s.getCount());
                s.shrink(take);
                left -= take;
            }
        }
        inventory.setChanged();
        return true;
    }

    /** Free room for {@code stacks} in the main inventory (all or nothing). */
    public static boolean fits(Inventory inventory, List<Stack> stacks) {
        if (!representable(stacks)) return false;
        int free = 0;
        for (ItemStack s : inventory.items) if (s.isEmpty()) free++;
        return stacks(stacks).size() <= free;
    }

    /** Adds stacks to the main inventory; the caller checked {@link #fits}. */
    public static void add(Inventory inventory, List<Stack> stacks) {
        for (ItemStack real : stacks(stacks)) {
            if (!inventory.add(real) && !real.isEmpty()) throw new IllegalStateException("inventory changed between the check and the move");
        }
        inventory.setChanged();
    }

    public static String name(Stack stack) {
        return item(stack.item).map(i -> new ItemStack(i).getHoverName().getString()).orElse(stack.item);
    }

    public static net.minecraft.network.chat.Component describe(List<Stack> stacks) {
        if (stacks.isEmpty()) return net.minecraft.network.chat.Component.translatableWithFallback("realm.mcakingdoms.nothing", "nothing");
        var out = net.minecraft.network.chat.Component.empty();
        int shown = 0;
        for (Stack s : stacks) {
            if (shown > 0) out.append(", ");
            if (shown == 6) { out.append(net.minecraft.network.chat.Component.translatableWithFallback("realm.mcakingdoms.and_more", "and %s more", stacks.size() - 6)); break; }
            var item = item(s.item);
            out.append(s.count + " × ").append(item.isPresent() ? new ItemStack(item.get()).getHoverName() : net.minecraft.network.chat.Component.literal(s.item));
            shown++;
        }
        return out;
    }

    /** Nutrition one item provides (0 for non-food), used by the internal food need. */
    public static int nutrition(Stack stack) {
        return item(stack.item).map(i -> {
            var food = new ItemStack(i).get(DataComponents.FOOD);
            return food == null ? 0 : food.nutrition();
        }).orElse(0);
    }
}
