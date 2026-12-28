package dev.otectus.mcakingdoms.warfare;

import com.google.gson.Gson;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

/** Independent sidecar; existing settlement/political/provider payloads are never rewritten. */
public final class ControlSavedData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final String NAME = "mcakingdoms_control";
    private static final Gson JSON = new Gson();
    private ControlState state = new ControlState();
    private CompoundTag preserved;
    private String diagnostic = "";
    public static ControlSavedData get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Control requires server thread");
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(ControlSavedData::new, (tag, registries) -> ControlSavedData.load(tag)), NAME);
    }
    public static ControlSavedData load(CompoundTag tag) {
        var data = new ControlSavedData();
        try {
            if (!tag.contains("Schema", Tag.TAG_INT) || tag.getInt("Schema") != 1
                    || !dev.otectus.mcakingdoms.persistence.NbtJsonPayload.has(tag, "Payload"))
                throw new IllegalArgumentException("Unsupported control data");
            var payload = com.google.gson.JsonParser.parseString(
                    dev.otectus.mcakingdoms.persistence.NbtJsonPayload.read(tag, "Payload", 16_000_000)).getAsJsonObject();
            if (!payload.has("revision") || !payload.has("mappings") || !payload.has("bindings") || !payload.has("retired"))
                throw new IllegalArgumentException("Incomplete control payload");
            data.state = JSON.fromJson(payload, ControlState.class);
            data.state.validate();
        } catch (RuntimeException failure) {
            data.state = new ControlState(); data.preserved = tag.copy();
            data.diagnostic = NAME + ".dat is read-only: " + failure.getMessage();
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic, failure);
        }
        return data;
    }
    public boolean writable() { return preserved == null; }
    public boolean hasActiveBindings() { return !state.bindings.isEmpty() || !state.retired.isEmpty(); }
    public static dev.otectus.mcakingdoms.persistence.StoreStatus status(MinecraftServer server) { var data = get(server); return dev.otectus.mcakingdoms.persistence.StoreStatus.of(NAME, data.writable(), data.diagnostic); }
    public static java.util.List<dev.otectus.mcakingdoms.persistence.Capacity> capacity(MinecraftServer server) {
        var s = get(server).state;
        return java.util.List.of(
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "mappings", s.mappings.size(), ControlState.LIMIT, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "bindings", s.bindings.size() + s.retired.size(), ControlState.LIMIT, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE));
    }
    /** Carries a merged settlement's binding history over to the survivor. */
    public static void settlementMerged(MinecraftServer server, java.util.UUID source, java.util.UUID target) {
        var data = get(server);
        if (!data.writable()) return;
        var next = data.snapshot();
        if (!next.redirectSettlement(source, target)) return;
        next.revision = Math.addExact(next.revision, 1);
        if (!data.commit(server, next)) throw new IllegalStateException("Control records could not be saved");
    }
    ControlState snapshot() {
        var copy = new ControlState(); copy.revision = state.revision;
        copy.mappings.putAll(state.mappings); copy.bindings.putAll(state.bindings); copy.retired.putAll(state.retired); return copy;
    }
    public ControlState currentSnapshot() { return snapshot(); }
    long revision() { return state.revision; }
    java.util.Optional<ControlState.Binding> binding(java.util.UUID id) { return java.util.Optional.ofNullable(state.bindings.get(id)); }
    java.util.Optional<ControlState.Mapping> mapping(String id) { return java.util.Optional.ofNullable(state.mappings.get(id)); }
    java.util.List<ControlState.Binding> bindings() { return java.util.List.copyOf(state.bindings.values()); }
    boolean commit(MinecraftServer server, ControlState next) {
        if (!server.isSameThread()) throw new IllegalStateException("Control requires server thread");
        if (!writable()) return false;
        next.validate();
        try {
            AtomicSavedDataWriter.write(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile(), encode(next));
            state = next; setDirty(false); return true;
        } catch (java.io.IOException failure) {
            com.mojang.logging.LogUtils.getLogger().error("Control observation was not saved", failure); return false;
        }
    }
    private static CompoundTag encode(ControlState value) {
        var tag = new CompoundTag(); tag.putInt("Schema", 1); dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag, "Payload", JSON.toJson(value)); return tag;
    }
    @Override public boolean isDirty() { return writable() && super.isDirty(); }
    @Override public CompoundTag save(CompoundTag tag) { return writable() ? encode(state) : preserved.copy(); }
}
