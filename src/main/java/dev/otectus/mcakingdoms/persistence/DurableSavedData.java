package dev.otectus.mcakingdoms.persistence;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.saveddata.SavedData;

import java.io.File;

/**
 * A store whose autosave uses {@link AtomicSavedDataWriter} instead of vanilla's direct overwrite (H06). Vanilla writes
 * the file in place and forgets a failed write; here the previous file stays whole until the new one is complete, and
 * a store whose write failed stays dirty so the next save retries it. Stores that commit changes durably as they make
 * them use the same writer; this covers their periodic saves.
 */
public abstract class DurableSavedData extends SavedData {
    private long latestSubmittedGeneration;
    private long lastDurableGeneration;

    /**
     * The periodic save (0.4.1): the store is encoded here, on the server thread, as one consistent snapshot, and handed to
     * the {@link StoreWriter}, which compresses it and replaces the file atomically in the background, in order with every
     * other write of this file. The store is clean from now on; if the write fails it becomes dirty again (on the server
     * thread) so the next save retries it, and Server health reports the failure as before. The server's stop waits for
     * every queued write.
     */
    public abstract CompoundTag save(CompoundTag tag);

    @Override
    public final CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        return save(tag);
    }

    @Override
    public void save(File file, net.minecraft.core.HolderLookup.Provider registries) {
        save(file);
    }

    public void save(File file) {
        if (!isDirty()) return;
        long timed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.count(dev.otectus.mcakingdoms.perf.KingdomsTiming.Counter.STORE_AUTOSAVES, 1);
            long encode = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
            CompoundTag root;
            try {
                root = AtomicSavedDataWriter.root(save(new CompoundTag()));
            } finally {
                dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.STORE_ENCODE, encode);
            }
            setDirty(false);
            long generation = StoreWriter.submit(file.toPath(), root, result -> {
                afterBackgroundWrite(file.getName(), result);
                written(result);
            });
            noteSubmitted(generation);
            submitted(generation);
            if (dev.otectus.mcakingdoms.perf.KingdomsTiming.enabled()) dev.otectus.mcakingdoms.perf.KingdomsTiming.write("autosave " + file.getName(), 0);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.STORE_AUTOSAVE, timed);
        }
    }

    void afterBackgroundWrite(String fileName, StoreWriter.Result result) {
        latestSubmittedGeneration = Math.max(latestSubmittedGeneration, result.generation());
        if (result.ok()) {
            lastDurableGeneration = Math.max(lastDurableGeneration, result.generation());
            return;
        }
        if (result.generation() >= latestSubmittedGeneration && result.generation() > lastDurableGeneration) {
            setDirty(true);
            LogUtils.getLogger().error("[MCA: Kingdoms] Could not save {}; the previous file is unchanged and the save is retried", fileName, result.failure());
        }
    }

    /** Records a direct {@link StoreWriter#submit} generation so stale autosave failures cannot re-dirty superseded snapshots. */
    protected final void noteSubmitted(long generation) {
        latestSubmittedGeneration = Math.max(latestSubmittedGeneration, generation);
    }

    /** Records a confirmed durable write generation. */
    protected final void markDurable(long generation) {
        lastDurableGeneration = Math.max(lastDurableGeneration, generation);
    }

    /** Records that the latest snapshot is now durable on disk. */
    protected final void markDurable() {
        lastDurableGeneration = Math.max(lastDurableGeneration, latestSubmittedGeneration);
    }

    /** The periodic save's snapshot was queued as {@code generation} of this file (for stores that track their writes). */
    protected void submitted(long generation) {
    }

    /** The outcome of a periodic save's write, on the server thread (after the store was marked dirty again on failure). */
    protected void written(StoreWriter.Result result) {
    }
}
