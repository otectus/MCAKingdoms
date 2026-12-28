package dev.otectus.mcakingdoms.warfare;

import com.google.gson.*;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

public final class CampaignSavedData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final String NAME = "mcakingdoms_campaigns";
    static final Gson JSON = new Gson();
    private CampaignState state = new CampaignState();
    private CompoundTag preserved;
    private String diagnostic = "";
    public static CampaignSavedData get(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Campaigns require server thread");
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(CampaignSavedData::new, (tag, registries) -> CampaignSavedData.load(tag)), NAME);
    }
    public static CampaignSavedData load(CompoundTag tag) {
        var result = new CampaignSavedData();
        try {
            if (!tag.contains("Schema", Tag.TAG_INT) || tag.getInt("Schema") != 1
                    || !dev.otectus.mcakingdoms.persistence.NbtJsonPayload.has(tag, "Payload"))
                throw new IllegalArgumentException("Unsupported campaign schema");
            String rawPayload = dev.otectus.mcakingdoms.persistence.NbtJsonPayload.read(tag, "Payload", 32_000_000);
            var json = JsonParser.parseString(rawPayload).getAsJsonObject();
            for (String field : new String[]{"revision", "campaigns", "accords", "decisions", "contracts", "receipts", "history"})
                if (!json.has(field)) throw new IllegalArgumentException("Missing campaign field");
            result.state = JSON.fromJson(json, CampaignState.class); result.state.validate();
        } catch (RuntimeException failure) {
            result.state = new CampaignState(); result.preserved = tag.copy();
            result.diagnostic = NAME + ".dat is read-only: " + failure.getMessage();
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", result.diagnostic, failure);
        }
        return result;
    }
    public boolean writable() { return preserved == null; }
    public boolean hasRecords() { return !state.campaigns.isEmpty() || !state.accords.isEmpty(); }
    public static dev.otectus.mcakingdoms.persistence.StoreStatus status(MinecraftServer server) { var data = get(server); return dev.otectus.mcakingdoms.persistence.StoreStatus.of(NAME, data.writable(), data.diagnostic); }
    /** Carries a merged settlement's campaigns, accords, decisions, contracts and notices over to the survivor. */
    public static void settlementMerged(MinecraftServer server, java.util.UUID source, java.util.UUID target) {
        var data = get(server);
        if (!data.writable()) return;
        var next = data.snapshot();
        if (!next.redirectSettlement(source, target)) return;
        next.revision = Math.addExact(next.revision, 1);
        if (!data.commit(server, next)) throw new IllegalStateException("Campaign records could not be saved");
    }
    public static java.util.List<dev.otectus.mcakingdoms.persistence.Capacity> capacity(MinecraftServer server) {
        var s = get(server).state; int cap = CampaignState.CAPACITY;
        return java.util.List.of(
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "campaigns", s.campaigns.size(), cap, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "control agreements", s.accords.size(), cap, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "settlement decisions", s.decisions.size(), cap, dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "request receipts", s.receipts.size(), cap * 4L, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "history", s.history.size(), cap, dev.otectus.mcakingdoms.persistence.Capacity.Relief.RETENTION));
    }
    CampaignState snapshot() {
        var copy = new CampaignState(); copy.revision = state.revision;
        copy.campaigns.putAll(state.campaigns); copy.accords.putAll(state.accords); copy.decisions.putAll(state.decisions);
        copy.contracts.putAll(state.contracts); copy.receipts.putAll(state.receipts); copy.history.addAll(state.history);
        return copy; // All values are validated immutable records.
    }
    public CampaignState currentSnapshot() { return snapshot(); }
    boolean commit(MinecraftServer server, CampaignState next) {
        if (!server.isSameThread()) throw new IllegalStateException("Campaigns require server thread");
        if (!writable()) return false; next.validate();
        try {
            AtomicSavedDataWriter.write(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile(), encode(next));
            state = next; setDirty(false); return true;
        } catch (java.io.IOException failure) {
            com.mojang.logging.LogUtils.getLogger().error("Campaign transaction was not saved", failure); return false;
        }
    }
    private static CompoundTag encode(CampaignState state) { var tag = new CompoundTag(); tag.putInt("Schema", 1); dev.otectus.mcakingdoms.persistence.NbtJsonPayload.put(tag, "Payload", JSON.toJson(state)); return tag; }
    @Override public boolean isDirty() { return writable() && super.isDirty(); }
    @Override public CompoundTag save(CompoundTag tag) { return writable() ? encode(state) : preserved.copy(); }
}
