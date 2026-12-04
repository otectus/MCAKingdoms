package dev.otectus.mcakingdoms.realm;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.FaultPoints;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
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
    private boolean readOnly;
    private CompoundTag preserved;
    private String diagnostic = "";

    public static RealmStore get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(RealmStore::load, RealmStore::new, NAME);
    }

    public static StoreStatus status(MinecraftServer server) {
        var store = get(server);
        return StoreStatus.of(NAME, store.writable(), store.diagnostic);
    }

    public static List<Capacity> capacity(MinecraftServer server) {
        var s = get(server).state;
        return List.of(new Capacity(NAME, "ledger", s.ledger.size(), RealmState.LEDGER, Capacity.Relief.RETENTION),
                new Capacity(NAME, "news", s.news.size(), RealmState.NEWS, Capacity.Relief.RETENTION),
                new Capacity(NAME, "notices", s.notices.size(), RealmState.NOTICES, Capacity.Relief.RETENTION),
                new Capacity(NAME, "receipts", s.receipts.size(), RealmState.RECEIPTS, Capacity.Relief.RETENTION),
                new Capacity(NAME, "applied_operations", s.applied.size(), RealmState.APPLIED, Capacity.Relief.KEPT_AS_EVIDENCE),
                new Capacity(NAME, "world_edits", s.worldEdits.size(), RealmState.EDITS, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "people", s.people.size(), RealmState.PEOPLE, Capacity.Relief.OFFLINE_PROCEDURE));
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
            state.validate();
            store.state = state;
            store.lastJson = state.toJson();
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
        return apply(server, label, change, result -> true);
    }

    /**
     * A scheduler pass: the change runs on the live model and is written at once only when effects outside the model
     * follow it ({@link dev.otectus.mcakingdoms.realm.world.Effects#durable}); a model-only pass leaves the store dirty
     * for the next autosave, which saves it together with the clock. Refusals and failed writes roll back as {@link #commit} does.
     */
    public dev.otectus.mcakingdoms.realm.world.Effects pass(MinecraftServer server, Function<RealmState, dev.otectus.mcakingdoms.realm.world.Effects> change) {
        return apply(server, "pass", change, dev.otectus.mcakingdoms.realm.world.Effects::durable);
    }

    private <T> T apply(MinecraftServer server, String label, Function<RealmState, T> change, java.util.function.Predicate<T> write) {
        if (readOnly) throw new Stores.Refusal("realm.mcakingdoms.store.read_only", "The realm records are read-only on this server: %s", diagnostic);
        if (lastJson == null) lastJson = state.toJson();
        long clock = state.clock;
        T result;
        try {
            result = change.apply(state);
            state.validate();
        } catch (RuntimeException refused) {
            rollback(clock);
            throw refused;
        }
        if (!write.test(result)) {
            setDirty();
            return result;
        }
        state.revision++;
        try {
            FaultPoints.reach("realms.commit." + label);
            AtomicSavedDataWriter.write(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile(), save(new CompoundTag()));
            setDirty(false);
        } catch (java.io.IOException | RuntimeException failure) {
            rollback(clock);
            LogUtils.getLogger().error("[MCA: Kingdoms] Realm change '{}' was not saved and has been undone: {}", label, failure.toString());
            throw new IllegalStateException("The realm records could not be saved; nothing changed.", failure);
        }
        return result;
    }

    private void rollback(long clock) {
        state = RealmState.fromJson(lastJson);
        state.clock = Math.max(state.clock, clock);
    }

    /**
     * Applies a change that has no effect outside the model (planning notes, presentation cursors) and leaves it for the
     * next autosave. Refusals still roll back. Use {@link #commit} whenever anything outside the model depends on it.
     */
    public <T> T stage(Function<RealmState, T> change) {
        if (readOnly) throw new Stores.Refusal("realm.mcakingdoms.store.read_only", "The realm records are read-only on this server: %s", diagnostic);
        long clock = state.clock;
        try {
            T result = change.apply(state);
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
        setDirty();
    }
}
