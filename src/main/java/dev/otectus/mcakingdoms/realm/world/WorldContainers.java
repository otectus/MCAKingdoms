package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Exact reads and moves of goods in real block containers (chests, barrels) for companion custody (Villager Workers
 * jobs). Only loaded containers are touched; every move reports what actually moved, so the records follow the world.
 */
public final class WorldContainers {
    private WorldContainers() {
    }

    public static Container at(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return null;
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof Container c ? c : null;
    }

    /** Everything in the containers that matches, merged by kind. */
    public static List<Stack> contents(ServerLevel level, List<BlockPos> positions, Predicate<Stack> filter) {
        List<Stack> out = new ArrayList<>();
        for (BlockPos pos : positions) {
            Container c = at(level, pos);
            if (c == null) continue;
            for (int i = 0; i < c.getContainerSize(); i++) {
                ItemStack st = c.getItem(i);
                if (st.isEmpty()) continue;
                Stack s = RealmItems.of(st);
                if (filter.test(s)) Stack.merge(out, List.of(s));
            }
        }
        return out;
    }

    /** Removes up to the wanted goods (exact kinds) from the containers, in order; returns what was removed. */
    public static List<Stack> take(ServerLevel level, List<BlockPos> positions, List<Stack> wanted) {
        List<Stack> left = Stack.copyAll(wanted);
        List<Stack> taken = new ArrayList<>();
        for (BlockPos pos : positions) {
            Container c = at(level, pos);
            if (c == null) continue;
            for (int i = 0; i < c.getContainerSize() && !left.isEmpty(); i++) {
                ItemStack st = c.getItem(i);
                if (st.isEmpty()) continue;
                Stack kind = RealmItems.of(st);
                for (Stack want : left) {
                    if (!want.sameKind(kind) || want.count <= 0) continue;
                    int n = (int) Math.min(want.count, st.getCount());
                    st.shrink(n);
                    c.setItem(i, st.isEmpty() ? ItemStack.EMPTY : st);
                    want.count -= n;
                    Stack.merge(taken, List.of(kind.withCount(n)));
                    break;
                }
                left.removeIf(x -> x.count <= 0);
            }
            c.setChanged();
        }
        return taken;
    }

    /** Inserts goods into the containers (matching stacks first, then empty slots); returns what did not fit. */
    public static List<Stack> insert(ServerLevel level, List<BlockPos> positions, List<Stack> goods) {
        List<Container> containers = new ArrayList<>();
        for (BlockPos pos : positions) { Container c = at(level, pos); if (c != null) containers.add(c); }
        List<Stack> left = new ArrayList<>();
        for (ItemStack add : RealmItems.stacks(goods)) {
            for (int pass = 0; pass < 2 && !add.isEmpty(); pass++) {
                for (Container c : containers) {
                    for (int i = 0; i < c.getContainerSize() && !add.isEmpty(); i++) {
                        ItemStack slot = c.getItem(i);
                        if (pass == 0 && !slot.isEmpty() && ItemStack.isSameItemSameTags(slot, add) && slot.getCount() < slot.getMaxStackSize()) {
                            int n = Math.min(add.getCount(), slot.getMaxStackSize() - slot.getCount());
                            slot.grow(n);
                            add.shrink(n);
                            c.setItem(i, slot);
                            c.setChanged();
                        } else if (pass == 1 && slot.isEmpty() && c.canPlaceItem(i, add)) {
                            c.setItem(i, add.copy());
                            add.setCount(0);
                            c.setChanged();
                        }
                    }
                    if (add.isEmpty()) break;
                }
            }
            if (!add.isEmpty()) Stack.merge(left, List.of(RealmItems.of(add)));
        }
        return left;
    }
}
