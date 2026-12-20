package dev.otectus.mcakingdoms.realm;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.FaultPoints;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import dev.otectus.mcakingdoms.perf.KingdomsTiming;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Stores;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * {@code mcakingdoms_realms.dat}: the one durable store of the Living Realms model. A change is applied by
 * {@link #commit}: the model is captured, the change runs, the result is validated and written atomically, and any
 * refusal, invalid result or failed write restores the captured model, so callers see all of a change or none of it.
 * A file from a newer schema, or one that cannot be read, is kept read-only and unchanged; the simulation then refuses
 * new work instead of starting an empty society over it.
 */
public final class RealmStore extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final String NAME = "mcakingdoms_realms";
    private RealmState state = new RealmState();
    /** The model as last written or loaded: the rollback point of the next commit (the live clock is kept on rollback). */
    private String lastJson;
    /** Whether in-memory mutations (commitSoon / model-only pass / stage) happened since {@link #lastJson} was encoded. */
    private boolean lastJsonStale;
    /**
     * 0.4.1: the model as last confirmed on disk (loaded, or written by a write that succeeded). A scheduler pass whose
     * queued write fails, with no newer write queued, returns the model here.
     */
    private String durableJson;
    /** Snapshots handed to the store writer and not yet confirmed, by generation. */
    private final java.util.TreeMap<Long, String> inFlight = new java.util.TreeMap<>();
    /** The highest generation of this file known to be on disk in this session. */
    private long confirmed;
    /** The last generation whose write failed (a write without a running server fails before {@code submit} returns). */
    private long failedGeneration = -1;
    /** The snapshot being submitted, for an outcome reported before {@code submit} returns. */
    private String submitting;
    /** World effects of scheduler passes, each waiting until its pass (or a later write) is on disk. */
    private final java.util.ArrayDeque<Deferred> deferred = new java.util.ArrayDeque<>();

    private record Deferred(long generation, dev.otectus.mcakingdoms.realm.world.Effects effects, long queuedNanos) {
    }
    private boolean readOnly;
    private CompoundTag preserved;
    private String diagnostic = "";

    public static boolean existsOnDisk(MinecraftServer server) {
        if (server == null) return false;
        return java.nio.file.Files.isRegularFile(server.getWorldPath(LevelResource.ROOT).resolve("data/" + NAME + ".dat"));
    }

    public static RealmStore get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(RealmStore::new, (tag, registries) -> RealmStore.load(tag)), NAME);
    }

    public static StoreStatus status(MinecraftServer server) {
        if (!RealmConfig.enabled() && !existsOnDisk(server)) {
            return StoreStatus.of(NAME, true, "dormant (startup.enabled=false)");
        }
        var store = get(server);
        return StoreStatus.of(NAME, store.writable(), store.diagnostic);
    }

    public static List<Capacity> capacity(MinecraftServer server) {
        if (!RealmConfig.enabled() && !existsOnDisk(server)) {
            return List.of();
        }
        var s = get(server).state;
        return List.of(new Capacity(NAME, "ledger", s.ledger.size(), RealmState.LEDGER, Capacity.Relief.RETENTION),
                new Capacity(NAME, "news", s.news.size(), RealmState.NEWS, Capacity.Relief.RETENTION),
                new Capacity(NAME, "notices", s.notices.size(), RealmState.NOTICES, Capacity.Relief.RETENTION),
                new Capacity(NAME, "receipts", s.receipts.size(), RealmState.RECEIPTS, Capacity.Relief.RETENTION),
                new Capacity(NAME, "applied_operations", s.applied.size(), RealmState.APPLIED, Capacity.Relief.KEPT_AS_EVIDENCE),
                new Capacity(NAME, "world_edits", s.worldEdits.size(), RealmState.EDITS, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "people", s.people.size(), RealmState.PEOPLE, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "knowledge", s.knowledge.size(), RealmState.KNOWLEDGE, Capacity.Relief.RETENTION),
                new Capacity(NAME, "breaches", s.breaches.size(), RealmState.BREACHES, Capacity.Relief.RETENTION),
                new Capacity(NAME, "petitions", s.petitions.size(), 2_000, Capacity.Relief.RETENTION),
                new Capacity(NAME, "court_offers", s.courtOffers.size(), 1_024, Capacity.Relief.RETENTION),
                new Capacity(NAME, "conversation_operations", s.conversationOps.size(), dev.otectus.mcakingdoms.realm.world.RealmConversations.MAX_OPERATIONS, Capacity.Relief.RETENTION));
    }

    public static RealmStore load(CompoundTag tag) {
        RealmStore store = new RealmStore();
        int schema = tag.getInt("Schema");
        if (schema > RealmState.SCHEMA) {
            store.refuse(tag, NAME + ".dat was written by a newer MCA: Kingdoms (schema " + schema + "); it is kept read-only and unchanged");
            return store;
        }
        try {
            List<String> parts = new ArrayList<>();
            for (Tag part : tag.getList("Parts", Tag.TAG_STRING)) parts.add(part.getAsString());
            RealmState state = parts.isEmpty() ? new RealmState() : RealmState.fromJson(RealmState.join(parts));
            if (state.schema >= 1 && state.schema < RealmState.SCHEMA) {
                // Schema 1 -> 2 additive migration (courtOffers, seatGenerations, dismissalHolds, petition expiry grace).
                state.migrateFromV1();
            }
            state.validate();
            store.state = state;
            store.lastJson = state.toJson();
            store.lastJsonStale = false;
            store.durableJson = store.lastJson;
        } catch (RuntimeException damaged) {
            store.refuse(tag, NAME + ".dat could not be read (" + damaged.getMessage() + "); it is kept read-only and unchanged");
        }
        return store;
    }

    private void refuse(CompoundTag tag, String why) {
        readOnly = true;
        preserved = tag.copy();
        diagnostic = why;
        state = new RealmState();
        LogUtils.getLogger().error("[MCA: Kingdoms] {}", why);
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        if (readOnly) return preserved.copy();
        tag.putInt("Schema", RealmState.SCHEMA);
        tag.putLong("Revision", state.revision);
        tag.putLong("Clock", state.clock);
        ListTag parts = new ListTag();
        String json = state.toJson();
        for (String part : RealmState.split(json)) parts.add(StringTag.valueOf(part));
        tag.put("Parts", parts);
        lastJson = json;
        lastJsonStale = false;
        writeDueAt = -1;
        return tag;
    }

    public boolean writable() {
        return !readOnly;
    }

    public String diagnostic() {
        return diagnostic;
    }

    /** The live model, for reads on the server thread. Never mutate it outside {@link #commit} or {@link #stage}. */
    public RealmState read() {
        return state;
    }

    /** Advances the simulation clock by one tick (saved with the next commit or autosave, together with every cursor). */
    public void tickClock() {
        if (readOnly) return;
        state.clock++;
        setDirty();
    }

    /**
     * Applies one change durably: either everything it did is on disk when this returns, or nothing changed and the
     * exception explains why ({@link Stores.Refusal} for a domain refusal, {@link IllegalStateException} for a write).
     */
    public <T> T commit(MinecraftServer server, String label, Function<RealmState, T> change) {
        return apply(server, label, change, result -> true, false);
    }

    /** Ticks within which a {@link #commitSoon} change is written, together with any others made meanwhile. */
    public static final int SOON_TICKS = 600;
    /** Server tick at which the records are written for {@link #commitSoon}; -1 when nothing is waiting. */
    private long writeDueAt = -1;

    /**
     * A change of the model alone (0.4.1), with nothing outside the model depending on it: it applies at once, and the
     * records are written in the background within {@link #SOON_TICKS} ticks, once for every such change made meanwhile
     * (or sooner, by a save or another write). Refusals roll back as {@link #commit} does; a failed write leaves the
     * records dirty, so the next save writes them. Used for enrolment, which creates records only.
     */
    public <T> T commitSoon(MinecraftServer server, String label, Function<RealmState, T> change) {
        T result = apply(server, label, change, r -> false, true);
        if (writeDueAt < 0) writeDueAt = (long) server.getTickCount() + SOON_TICKS;
        return result;
    }

    /** Writes the records in the background when a {@link #commitSoon} change is due and they are still unsaved (every tick). */
    public void writeIfDue(MinecraftServer server) {
        if (writeDueAt < 0 || server.getTickCount() < writeDueAt) return;
        writeDueAt = -1;
        if (readOnly || !isDirty()) return;
        long timed = KingdomsTiming.begin();
        try {
            CompoundTag encoded = save(new CompoundTag());
            setDirty(false);
            submitting = lastJson;
            long generation;
            try {
                generation = dev.otectus.mcakingdoms.persistence.StoreWriter.submit(file(server).toPath(), AtomicSavedDataWriter.root(encoded), this::written);
            } finally {
                submitting = null;
            }
            noteSubmitted(generation);
            if (generation > confirmed && generation != failedGeneration) inFlight.put(generation, lastJson);
            if (KingdomsTiming.enabled()) KingdomsTiming.write("soon (queued)", 0);
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_ENCODE, timed);
        }
    }

    /**
     * A scheduler pass: the change runs on the live model and is written at once only when effects outside the model
     * follow it ({@link dev.otectus.mcakingdoms.realm.world.Effects#durable}); a model-only pass leaves the store dirty
     * for the next autosave, which saves it together with the clock. Refusals and failed writes roll back as {@link #commit} does.
     * The write completes before this returns, so the caller may run the effects at once.
     */
    public dev.otectus.mcakingdoms.realm.world.Effects pass(MinecraftServer server, Function<RealmState, dev.otectus.mcakingdoms.realm.world.Effects> change) {
        return apply(server, "pass", change, dev.otectus.mcakingdoms.realm.world.Effects::durable, false);
    }

    /**
     * The scheduler's own pass (0.4.1). Like {@link #pass}, except that a pass with world effects is not written on the
     * server thread: its snapshot is encoded here and queued for the {@link dev.otectus.mcakingdoms.persistence.StoreWriter},
     * and its effects wait, in order, until that write (or a later one, which contains it) is on disk; then
     * {@link #runConfirmedEffects} carries them out. If the write fails and no later write is queued, the model returns to
     * the last state confirmed on disk and the waiting effects are dropped: as with a failed synchronous write, the passes
     * that were not saved did not happen. Refusals roll back at once, as {@link #pass} does. The returned effects' world
     * effects must not be run by the caller; only their {@linkplain dev.otectus.mcakingdoms.realm.world.Effects#runPolls polls}.
     */
    public dev.otectus.mcakingdoms.realm.world.Effects schedulerPass(MinecraftServer server, Function<RealmState, dev.otectus.mcakingdoms.realm.world.Effects> change) {
        var fx = apply(server, "pass", change, dev.otectus.mcakingdoms.realm.world.Effects::durable, true);
        if (fx.durable()) deferred.addLast(new Deferred(inFlight.isEmpty() ? confirmed : inFlight.lastKey(), fx, System.nanoTime()));
        return fx;
    }

    /** Carries out, in order, the effects of every scheduler pass that is now on disk (server thread, every tick). */
    public void runConfirmedEffects(MinecraftServer server) {
        while (!deferred.isEmpty() && deferred.peekFirst().generation() <= confirmed) {
            Deferred next = deferred.pollFirst();
            long waited = System.nanoTime() - next.queuedNanos();
            KingdomsTiming.count(KingdomsTiming.Counter.EFFECT_BATCHES, 1);
            KingdomsTiming.count(KingdomsTiming.Counter.EFFECT_WAIT_NANOS, waited);
            KingdomsTiming.max(KingdomsTiming.Counter.EFFECT_WAIT_MAX_NANOS, waited);
            long timed = KingdomsTiming.begin();
            try {
                next.effects().run(server);
            } finally {
                KingdomsTiming.end(KingdomsTiming.Section.REALM_EFFECTS, timed);
            }
        }
    }

    /** Waits for this store's queued writes and applies their outcomes; then runs the confirmed effects (server stop). */
    public void settle(MinecraftServer server, boolean runEffects) {
        if (!inFlight.isEmpty()) {
            dev.otectus.mcakingdoms.persistence.StoreWriter.flush(file(server).toPath());
            dev.otectus.mcakingdoms.persistence.StoreWriter.drainCompletions();
        }
        if (runEffects) runConfirmedEffects(server);
    }

    /** Effects of scheduler passes still waiting for their write, for Server health and tests. */
    public int waitingEffects() {
        return deferred.size();
    }

    /** How long the oldest waiting effects have waited, in milliseconds (0 when none wait). */
    public long oldestWaitMillis() {
        return deferred.isEmpty() ? 0 : (System.nanoTime() - deferred.peekFirst().queuedNanos()) / 1_000_000;
    }

    private static java.io.File file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile();
    }

    @Override
    protected void submitted(long generation) {
        if (generation > confirmed && generation != failedGeneration) inFlight.put(generation, lastJson);
        else if (generation == confirmed) durableJson = lastJson;
    }

    @Override
    protected void written(dev.otectus.mcakingdoms.persistence.StoreWriter.Result result) {
        long generation = result.generation();
        if (result.ok()) {
            markDurable(generation);
            if (generation > confirmed) {
                String json = inFlight.getOrDefault(generation, submitting);
                if (json != null) durableJson = json;
                confirmed = generation;
            }
            inFlight.headMap(generation, true).clear();
            return;
        }
        failedGeneration = generation;
        if (!inFlight.isEmpty() && inFlight.lastKey() > generation) {
            // A later write of the whole model is queued: it contains this one, and its outcome decides.
            inFlight.headMap(generation, true).clear();
            return;
        }
        inFlight.headMap(generation, true).clear();
        if (deferred.isEmpty() || deferred.peekFirst().generation() > generation) {
            // A periodic save or a queued model-only change: the records stay in memory and are written by the next save.
            setDirty();
            return;
        }
        long clock = state.clock;
        int dropped = deferred.size();
        deferred.clear();
        inFlight.clear();
        state = RealmState.fromJson(durableJson);
        state.clock = Math.max(state.clock, clock);
        lastJson = durableJson;
        lastJsonStale = false;
        setDirty();
        LogUtils.getLogger().error("[MCA: Kingdoms] The realm records could not be saved ({}); {} scheduler pass(es) since the last save were undone and their world effects were not carried out",
                result.failure().toString(), dropped);
    }

    private <T> T apply(MinecraftServer server, String label, Function<RealmState, T> change, java.util.function.Predicate<T> write, boolean queue) {
        if (readOnly) throw new Stores.Refusal("realm.mcakingdoms.store.read_only", "The realm records are read-only on this server: %s", diagnostic);
        // A synchronous change starts from settled records: queued writes are done and their outcomes applied first.
        if (!queue) settle(server, false);
        if (lastJson == null || lastJsonStale) {
            lastJson = state.toJson();
            lastJsonStale = false;
        }
        if (durableJson == null) durableJson = lastJson;
        // The rollback point of this change. Encoding below replaces lastJson with the new snapshot, so a write that fails
        // after encoding must restore this one (0.4.1: before, such a failure "restored" the snapshot that was not saved).
        String rollbackPoint = lastJson;
        long clock = state.clock;
        T result;
        try {
            result = change.apply(state);
            long timed = KingdomsTiming.begin();
            try {
                state.validate();
            } finally {
                KingdomsTiming.end(KingdomsTiming.Section.REALM_VALIDATE, timed);
            }
        } catch (RuntimeException refused) {
            rollback(clock);
            throw refused;
        }
        if (!write.test(result)) {
            KingdomsTiming.count(KingdomsTiming.Counter.REALM_PASSES_DIRTY_ONLY, 1);
            lastJsonStale = true;
            setDirty();
            return result;
        }
        KingdomsTiming.count("pass".equals(label) ? KingdomsTiming.Counter.REALM_PASSES_DURABLE : KingdomsTiming.Counter.REALM_COMMITS, 1);
        state.revision++;
        try {
            FaultPoints.reach("realms.commit." + label);
            java.io.File file = file(server);
            long timed = KingdomsTiming.begin();
            CompoundTag encoded;
            try {
                encoded = save(new CompoundTag());
            } finally {
                KingdomsTiming.end(KingdomsTiming.Section.REALM_ENCODE, timed);
            }
            timed = KingdomsTiming.begin();
            try {
                if (queue) {
                    submitting = lastJson;
                    long generation;
                    try {
                        generation = dev.otectus.mcakingdoms.persistence.StoreWriter.submit(file.toPath(), AtomicSavedDataWriter.root(encoded), this::written);
                    } finally {
                        submitting = null;
                    }
                    noteSubmitted(generation);
                    // Without a running server the write happened inline: a failure is this change's failure, as for commit.
                    if (generation == failedGeneration) throw new java.io.IOException("The realm records could not be written");
                    if (generation > confirmed) inFlight.put(generation, lastJson);
                } else {
                    AtomicSavedDataWriter.write(file, encoded);
                    durableJson = lastJson;
                    markDurable();
                }
            } finally {
                KingdomsTiming.end(KingdomsTiming.Section.REALM_WRITE, timed);
            }
            if (KingdomsTiming.enabled()) {
                KingdomsTiming.write(queue ? label + " (queued)" : label, 0);
                KingdomsTiming.count(KingdomsTiming.Counter.REALM_JSON_CHARS, lastJson == null ? 0 : lastJson.length());
            }
            setDirty(false);
        } catch (java.io.IOException | RuntimeException failure) {
            lastJson = rollbackPoint;
            lastJsonStale = false;
            rollback(clock);
            if (durableJson == null || !lastJson.equals(durableJson)) setDirty();
            LogUtils.getLogger().error("[MCA: Kingdoms] Realm change '{}' was not saved and has been undone: {}", label, failure.toString());
            throw new IllegalStateException("The realm records could not be saved; nothing changed.", failure);
        }
        return result;
    }

    private void rollback(long clock) {
        long timed = KingdomsTiming.begin();
        try {
            state = RealmState.fromJson(lastJson);
            state.clock = Math.max(state.clock, clock);
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_ROLLBACK, timed);
        }
    }

    /**
     * Applies a change that has no effect outside the model (planning notes, presentation cursors) and leaves it for the
     * next autosave. Refusals still roll back. Use {@link #commit} whenever anything outside the model depends on it.
     */
    public <T> T stage(Function<RealmState, T> change) {
        if (readOnly) throw new Stores.Refusal("realm.mcakingdoms.store.read_only", "The realm records are read-only on this server: %s", diagnostic);
        if (lastJson == null || lastJsonStale) {
            lastJson = state.toJson();
            lastJsonStale = false;
        }
        if (durableJson == null) durableJson = lastJson;
        long clock = state.clock;
        try {
            T result = change.apply(state);
            state.validate();
            lastJsonStale = true;
            setDirty();
            return result;
        } catch (RuntimeException refused) {
            rollback(clock);
            throw refused;
        }
    }

    /** For tests: replaces the model wholesale (never used in play). */
    public void replaceForTests(RealmState replacement) {
        state = replacement;
        lastJson = replacement.toJson();
        lastJsonStale = false;
        setDirty();
    }
}
