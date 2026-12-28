package dev.otectus.mcakingdoms.evolution.drama;

import com.google.gson.*;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

/** Independent save domain so unsupported drama data stays preserved read-only. */
public final class DramaSavedData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final String NAME = "mcakingdoms_evolution_drama";
    static final Gson JSON = new Gson();
    private DramaState state = new DramaState();
    private CompoundTag preserved;
    private String diagnostic = "";
    public static DramaSavedData get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Drama requires server thread");
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(DramaSavedData::new, (tag, registries) -> DramaSavedData.load(tag)), NAME);
    }
    public static DramaSavedData load(CompoundTag tag) {
        var data = new DramaSavedData();
        try {
            if (!tag.contains("Schema", Tag.TAG_INT) || tag.getInt("Schema") != 1
                    || !dev.otectus.mcakingdoms.persistence.NbtJsonPayload.has(tag, "Payload"))
                throw new IllegalArgumentException("Unsupported drama payload");
            var json = JsonParser.parseString(dev.otectus.mcakingdoms.persistence.NbtJsonPayload.read(tag, "Payload", 8_000_000)).getAsJsonObject();
            for (String field : new String[]{"revision", "cursor", "dramas", "receipts"}) if (!json.has(field)) throw new IllegalArgumentException("Missing drama field");
            data.state = JSON.fromJson(json, DramaState.class); data.state.validate();
        } catch (RuntimeException failure) {
            data.state = new DramaState(); data.preserved = tag.copy();
            data.diagnostic = NAME + ".dat is read-only: " + failure.getMessage();
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic, failure);
        }
        return data;
    }
    public boolean writable() { return preserved == null; }
    public static dev.otectus.mcakingdoms.persistence.StoreStatus status(MinecraftServer server) { var data = get(server); return dev.otectus.mcakingdoms.persistence.StoreStatus.of(NAME, data.writable(), data.diagnostic); }
    /** Carries dramas set in a merged settlement over to the survivor. */
    public static void settlementMerged(MinecraftServer server, java.util.UUID source, java.util.UUID target) {
        var data = get(server);
        if (!data.writable()) return;
        var next = data.snapshot();
        if (!next.redirectSettlement(source, target)) return;
        next.revision = Math.addExact(next.revision, 1);
        if (!data.commit(server, next)) throw new IllegalStateException("Drama records could not be saved");
    }
    public static java.util.List<dev.otectus.mcakingdoms.persistence.Capacity> capacity(MinecraftServer server) {
        var s = get(server).state;
        return java.util.List.of(new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "world events", s.dramas.size(), DramaState.CAPACITY, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "request receipts", s.receipts.size(), DramaState.CAPACITY * 4L, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE));
    }
    DramaState snapshot() { return JSON.fromJson(JSON.toJson(state), DramaState.class); }
    long revision() { return state.revision; }
    boolean commit(MinecraftServer server, DramaState next) {
        if (!server.isSameThread()) throw new IllegalStateException("Drama requires server thread");
        if (!writable()) return false; next.validate();
        try {
            AtomicSavedDataWriter.write(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile(), encode(next));
            state = next; setDirty(false); return true;
        } catch (java.io.IOException failure) { com.mojang.logging.LogUtils.getLogger().error("Drama transaction refused: save failed", failure); return false; }
    }
    static CompoundTag encode(DramaState state) { var tag = new CompoundTag(); tag.putInt("Schema", 1); dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag, "Payload", JSON.toJson(state)); return tag; }
    @Override public boolean isDirty() { return writable() && super.isDirty(); }
    @Override public CompoundTag save(CompoundTag tag) { return writable() ? encode(state) : preserved.copy(); }
}
