package dev.otectus.mcakingdoms.persistence;

import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.world.Effects;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 0.4.1 durable writes: a commit whose write fails after its snapshot was encoded leaves the records (in memory and on
 * disk) as they were before it; a scheduler pass's world effects wait until its write is on disk; a scheduler pass whose
 * queued write fails is undone with its effects. Failures are injected into the realm file's replacement only, and the
 * tests run in their own batch so no other test writes meanwhile.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class StoreWriteGameTests {
    private static final AtomicBoolean FAIL_REALM_WRITES = new AtomicBoolean();

    static void check(boolean condition, String message) {
        if (!condition) throw new GameTestAssertException(message);
    }

    private static void injectRealmFailures(boolean on) {
        FAIL_REALM_WRITES.set(on);
        AtomicSavedDataWriter.mover = on ? (from, to) -> {
            if (FAIL_REALM_WRITES.get() && to.getFileName().toString().startsWith(RealmStore.NAME)) throw new IOException("injected: realm write refused");
            AtomicSavedDataWriter.ATOMIC.move(from, to);
        } : AtomicSavedDataWriter.ATOMIC;
    }

    /** The realm records as they are on disk now. */
    private static RealmState onDisk(MinecraftServer server) {
        try {
            var root = NbtIo.readCompressed(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(RealmStore.NAME + ".dat"), net.minecraft.nbt.NbtAccounter.unlimitedHeap());
            List<String> parts = new ArrayList<>();
            for (Tag part : root.getCompound("data").getList("Parts", Tag.TAG_STRING)) parts.add(part.getAsString());
            return RealmState.fromJson(RealmState.join(parts));
        } catch (IOException unreadable) {
            throw new GameTestAssertException("the realm file is unreadable: " + unreadable);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "store_writer_commit")
    public static void aCommitWhoseWriteFailsAfterEncodingChangesNothing(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        RealmStore store = RealmStore.get(server);
        String kept = "kdtest.kept|" + UUID.randomUUID(), refused = "kdtest.refused|" + UUID.randomUUID();
        store.commit(server, "test-kept", s -> s.cursors.put(kept, 1L));
        store.settle(server, false);
        injectRealmFailures(true);
        boolean threw = false;
        try {
            store.commit(server, "test-refused", s -> s.cursors.put(refused, 2L));
        } catch (IllegalStateException expected) {
            threw = true;
        } finally {
            injectRealmFailures(false);
        }
        check(threw, "a commit whose write failed reported success");
        check(store.read().cursors.containsKey(kept), "the earlier committed change was lost by the rollback");
        check(!store.read().cursors.containsKey(refused), "the change whose write failed is still in the records");
        RealmState disk = onDisk(server);
        check(disk.cursors.containsKey(kept) && !disk.cursors.containsKey(refused), "the file on disk does not hold exactly the committed changes");
        helper.succeed();
    }

    /** 0.4.1: the perf command shares the maintenance node; maintenance stays operator-only (level 2), perf level 3. */
    @GameTest(template = "empty", timeoutTicks = 20, batch = "store_writer_commit")
    public static void maintenanceCommandsStayOperatorOnly(GameTestHelper helper) {
        var root = helper.getLevel().getServer().getCommands().getDispatcher().getRoot();
        var maintenance = root.getChild("kingdoms").getChild("maintenance");
        check(maintenance != null && maintenance.getChild("perf") != null && maintenance.getChild("capacity") != null, "maintenance, perf and capacity are registered");
        var level0 = helper.getLevel().getServer().createCommandSourceStack().withPermission(0);
        var level2 = helper.getLevel().getServer().createCommandSourceStack().withPermission(2);
        check(!maintenance.canUse(level0), "a non-operator can use /kingdoms maintenance");
        check(maintenance.canUse(level2) && !maintenance.getChild("perf").canUse(level2), "perf must need level 3, maintenance level 2");
        helper.succeed();
    }

    /** A save that flushes (save-all flush, backup mods) waits for queued store writes; the hook must be applied. */
    @GameTest(template = "empty", timeoutTicks = 100, batch = "store_writer_flush")
    public static void aSaveThatFlushesWaitsForQueuedStoreWrites(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        RealmStore store = RealmStore.get(server);
        String marker = "kdtest.flush|" + UUID.randomUUID();
        store.stage(s -> s.cursors.put(marker, 1L));
        long before = StoreWriter.flushSaves();
        server.saveEverything(true, true, true);
        check(StoreWriter.flushSaves() > before, "the flush-save hook (FlushSaveMixin) did not run");
        check(StoreWriter.pending() == 0, "store writes were still queued when the flushing save returned");
        check(onDisk(server).cursors.containsKey(marker), "the flushing save returned before the realm records were on disk");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "store_writer_pass")
    public static void aSchedulerPassRunsItsEffectsOnlyOnceItIsOnDisk(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        RealmStore store = RealmStore.get(server);
        store.settle(server, true);
        String marker = "kdtest.pass|" + UUID.randomUUID();
        AtomicBoolean ran = new AtomicBoolean();
        Effects fx = store.schedulerPass(server, s -> {
            s.cursors.put(marker, 1L);
            Effects effects = new Effects();
            effects.later(srv -> ran.set(onDisk(srv).cursors.containsKey(marker)));
            effects.later(srv -> check(true, ""));
            return effects;
        });
        check(fx.durable(), "the test pass must need a durable write");
        check(!ran.get() && store.waitingEffects() >= 1, "the pass's effects ran before its write was confirmed");
        helper.succeedWhen(() -> check(ran.get(), "the pass's effect did not run, or ran before the pass was on disk"));
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "store_writer_failure")
    public static void aSchedulerPassWhoseWriteFailsIsUndoneWithItsEffects(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        RealmStore store = RealmStore.get(server);
        store.settle(server, true);
        String marker = "kdtest.failed|" + UUID.randomUUID();
        AtomicBoolean ran = new AtomicBoolean();
        injectRealmFailures(true);
        helper.runAfterDelay(190, () -> injectRealmFailures(false));
        store.schedulerPass(server, s -> {
            s.cursors.put(marker, 1L);
            Effects effects = new Effects();
            effects.later(srv -> ran.set(true));
            return effects;
        });
        check(store.read().cursors.containsKey(marker), "the pass did not change the live records");
        helper.succeedWhen(() -> {
            check(store.waitingEffects() == 0, "effects still wait for a write that failed");
            check(!store.read().cursors.containsKey(marker), "the pass whose write failed was not undone");
            injectRealmFailures(false);
            check(!ran.get(), "an effect of a pass that was never saved was carried out");
            check(!onDisk(server).cursors.containsKey(marker), "the failed pass reached the disk");
        });
    }
}
