package dev.otectus.mcakingdoms.evolution;

import com.google.gson.*;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

public final class ProtectionSavedData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final String NAME = "mcakingdoms_protection";
    static final Gson JSON = new Gson();
    private ProtectionState state = new ProtectionState();
    private CompoundTag preserved;
    private String diagnostic = "";
    public static ProtectionSavedData get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Protection requires server thread");
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(ProtectionSavedData::new, (tag, registries) -> ProtectionSavedData.load(tag)), NAME);
    }
    public static ProtectionSavedData load(CompoundTag tag) {
        var data = new ProtectionSavedData();
        try {
            if (!tag.contains("Schema", Tag.TAG_INT) || tag.getInt("Schema") != 1
                    || !dev.otectus.mcakingdoms.persistence.NbtJsonPayload.has(tag, "Payload"))
                throw new IllegalArgumentException("Unsupported protection payload");
            var json = JsonParser.parseString(dev.otectus.mcakingdoms.persistence.NbtJsonPayload.read(tag, "Payload", 16_000_000)).getAsJsonObject();
            for (String field : new String[]{"revision", "clock", "pacts", "obligations", "receipts"})
                if (!json.has(field)) throw new IllegalArgumentException("Missing protection field");
            data.state = JSON.fromJson(json, ProtectionState.class); data.state.validate();
        } catch (RuntimeException failure) {
            data.state = new ProtectionState(); data.preserved = tag.copy();
            data.diagnostic = NAME + ".dat is read-only: " + failure.getMessage();
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic, failure);
        }
        return data;
    }
    public boolean writable() { return preserved == null; }
    public static dev.otectus.mcakingdoms.persistence.StoreStatus status(MinecraftServer server) { var data = get(server); return dev.otectus.mcakingdoms.persistence.StoreStatus.of(NAME, data.writable(), data.diagnostic); }
    /** Carries pacts and obligations that benefit a merged settlement over to the survivor. */
    public static void settlementMerged(MinecraftServer server, java.util.UUID source, java.util.UUID target) {
        var data = get(server);
        if (!data.writable()) return;
        var next = data.snapshot();
        if (!next.redirectSettlement(source, target)) return;
        next.revision = Math.addExact(next.revision, 1);
        if (!data.commit(server, next)) throw new IllegalStateException("Protectorate records could not be saved");
    }
    public static java.util.List<dev.otectus.mcakingdoms.persistence.Capacity> capacity(MinecraftServer server) {
        var s = get(server).state;
        return java.util.List.of(new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "protection pacts", s.pacts.size(), 1024, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "pact obligations", s.obligations.size(), 8192, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "used receipts", s.receipts.size(), 8192, dev.otectus.mcakingdoms.persistence.Capacity.Relief.KEPT_AS_EVIDENCE));
    }
    ProtectionState snapshot() { return JSON.fromJson(JSON.toJson(state), ProtectionState.class); }
    long revision() { return state.revision; }
    boolean commit(MinecraftServer server, ProtectionState next) {
        if (!server.isSameThread()) throw new IllegalStateException("Protection requires server thread");
        if (!writable()) return false; next.validate();
        try {
            AtomicSavedDataWriter.write(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile(), encode(next));
            state = next; setDirty(false); return true;
        } catch (java.io.IOException failure) { com.mojang.logging.LogUtils.getLogger().error("Protection transaction save failed", failure); return false; }
    }
    private static CompoundTag encode(ProtectionState state) { var tag = new CompoundTag(); tag.putInt("Schema", 1); dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag, "Payload", JSON.toJson(state)); return tag; }
    @Override public boolean isDirty() { return writable() && super.isDirty(); }
    @Override public CompoundTag save(CompoundTag tag) { return writable() ? encode(state) : preserved.copy(); }
}
