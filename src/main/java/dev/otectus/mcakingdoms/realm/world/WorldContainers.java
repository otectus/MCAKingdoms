package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.wrapper.InvWrapper;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Exact reads and moves of goods in real block containers (vanilla chests, double chests, barrels, and modded
 * {@code IItemHandler} blocks such as Sophisticated Storage) for companion custody (Villager Workers jobs and Recruits
 * funding). Skips Lootr per-player containers and Locks Reforged locked blocks. Only loaded containers are touched.
 */
public final class WorldContainers {
    private WorldContainers() {
    }

    private static boolean blockedContainer(ServerLevel level, BlockPos pos) {
        if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, pos)) return true;
        BlockState state = level.getBlockState(pos);
        if ("lootr".equals(BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace())) return true;
        return LocksSupport.locked(level, pos);
    }

    private static IItemHandler handlerAt(ServerLevel level, BlockPos pos) {
        if (blockedContainer(level, pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock chest) {
            Container combined = ChestBlock.getContainer(chest, state, level, pos, true);
            if (combined != null) return new InvWrapper(combined);
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be == null) return null;
        var cap = be.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve();
        if (cap.isPresent()) return cap.get();
        return be instanceof Container c ? new InvWrapper(c) : null;
    }

    public static Container at(ServerLevel level, BlockPos pos) {
        if (blockedContainer(level, pos)) return null;
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock chest) {
            Container combined = ChestBlock.getContainer(chest, state, level, pos, true);
            if (combined != null) return combined;
        }
        BlockEntity be = level.getBlockEntity(pos);
        if (be instanceof Container c) return c;
        IItemHandler handler = handlerAt(level, pos);
        return handler == null ? null : new HandlerContainer(be, handler);
    }

    private static void markDirty(ServerLevel level, BlockPos pos) {
        BlockEntity be = level.getBlockEntity(pos);
        if (be != null) be.setChanged();
    }

    /** Everything in the containers that matches, merged by kind. */
    public static List<Stack> contents(ServerLevel level, List<BlockPos> positions, Predicate<Stack> filter) {
        List<Stack> out = new ArrayList<>();
        for (BlockPos pos : positions) {
            IItemHandler h = handlerAt(level, pos);
            if (h == null) continue;
            for (int i = 0; i < h.getSlots(); i++) {
                ItemStack st = h.getStackInSlot(i);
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
            IItemHandler h = handlerAt(level, pos);
            if (h == null) continue;
            boolean changed = false;
            for (int i = 0; i < h.getSlots() && !left.isEmpty(); i++) {
                ItemStack st = h.getStackInSlot(i);
                if (st.isEmpty()) continue;
                Stack kind = RealmItems.of(st);
                for (Stack want : left) {
                    if (!want.sameKind(kind) || want.count <= 0) continue;
                    int req = (int) Math.min(Integer.MAX_VALUE, Math.min(want.count, st.getCount()));
                    ItemStack extracted = h.extractItem(i, req, false);
                    if (extracted.isEmpty()) continue;
                    int got = extracted.getCount();
                    want.count -= got;
                    Stack.merge(taken, List.of(kind.withCount(got)));
                    changed = true;
                    break;
                }
                left.removeIf(x -> x.count <= 0);
            }
            if (changed) markDirty(level, pos);
        }
        return taken;
    }

    /** Inserts goods into the containers (matching stacks first, then empty slots); returns what did not fit. */
    public static List<Stack> insert(ServerLevel level, List<BlockPos> positions, List<Stack> goods) {
        List<BlockPos> validPos = new ArrayList<>();
        List<IItemHandler> handlers = new ArrayList<>();
        for (BlockPos pos : positions) {
            IItemHandler h = handlerAt(level, pos);
            if (h != null) {
                validPos.add(pos);
                handlers.add(h);
            }
        }
        List<Stack> left = new ArrayList<>();
        for (ItemStack add : RealmItems.stacks(goods)) {
            ItemStack remaining = add.copy();
            for (int pass = 0; pass < 2 && !remaining.isEmpty(); pass++) {
                for (int hIdx = 0; hIdx < handlers.size() && !remaining.isEmpty(); hIdx++) {
                    IItemHandler h = handlers.get(hIdx);
                    boolean changed = false;
                    for (int i = 0; i < h.getSlots() && !remaining.isEmpty(); i++) {
                        ItemStack existing = h.getStackInSlot(i);
                        if (pass == 0 && existing.isEmpty()) continue;
                        if (pass == 0 && !ItemStack.isSameItemSameTags(existing, remaining)) continue;
                        ItemStack next = h.insertItem(i, remaining, false);
                        if (next.getCount() < remaining.getCount()) {
                            remaining = next;
                            changed = true;
                        }
                    }
                    if (changed) markDirty(level, validPos.get(hIdx));
                }
            }
            if (!remaining.isEmpty()) Stack.merge(left, List.of(RealmItems.of(remaining)));
        }
        return left;
    }

    private static final class LocksSupport {
        private static volatile boolean resolved;
        private static Method lockedMethod;

        static boolean locked(Level level, BlockPos pos) {
            if (!resolved) {
                synchronized (LocksSupport.class) {
                    if (!resolved) {
                        resolved = true;
                        if (ModList.get() != null && ModList.get().isLoaded("locks")) {
                            try {
                                lockedMethod = Class.forName("melonslise.locks.common.util.LocksUtil")
                                        .getMethod("locked", Level.class, BlockPos.class);
                            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
                                lockedMethod = null;
                            }
                        }
                    }
                }
            }
            if (lockedMethod == null) return false;
            try {
                return Boolean.TRUE.equals(lockedMethod.invoke(null, level, pos));
            } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
                return false;
            }
        }
    }

    private static final class HandlerContainer implements Container {
        private final BlockEntity be;
        private final IItemHandler handler;

        HandlerContainer(BlockEntity be, IItemHandler handler) {
            this.be = be;
            this.handler = handler;
        }

        @Override public int getContainerSize() { return handler.getSlots(); }
        @Override public boolean isEmpty() {
            for (int i = 0; i < handler.getSlots(); i++) if (!handler.getStackInSlot(i).isEmpty()) return false;
            return true;
        }
        @Override public ItemStack getItem(int slot) { return handler.getStackInSlot(slot); }
        @Override public ItemStack removeItem(int slot, int amount) { return handler.extractItem(slot, amount, false); }
        @Override public ItemStack removeItemNoUpdate(int slot) {
            ItemStack cur = handler.getStackInSlot(slot);
            return cur.isEmpty() ? ItemStack.EMPTY : handler.extractItem(slot, cur.getCount(), false);
        }
        @Override public void setItem(int slot, ItemStack stack) {
            ItemStack cur = handler.getStackInSlot(slot);
            if (!cur.isEmpty()) handler.extractItem(slot, cur.getCount(), false);
            if (!stack.isEmpty()) handler.insertItem(slot, stack, false);
        }
        @Override public void setChanged() { if (be != null) be.setChanged(); }
        @Override public boolean stillValid(Player player) { return true; }
        @Override public void clearContent() {
            for (int i = 0; i < handler.getSlots(); i++) removeItemNoUpdate(i);
        }
    }
}
