package dev.otectus.mcakingdoms.warfare.service;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.DurableSavedData;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import dev.otectus.mcakingdoms.warfare.domain.WarfareState;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * Unified, versioned durable SavedData store for native warfare ({@code mcakingdoms_warfare_state.dat}).
 * Preserves unsupported or corrupt payloads untouched and read-only rather than overwriting them.
 */
public final class WarfareStateData extends DurableSavedData {
    public static final String NAME = "mcakingdoms_warfare_state";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson JSON = new Gson();
    private static final String[] REQUIRED_FIELDS = {
            "schema", "revision", "clock", "polities", "settlements", "grants", "petitions", "receipts", "journal", "history"
    };

    private WarfareState state = new WarfareState();
    private CompoundTag preserved;
    private String diagnostic = "";

    public WarfareStateData() {
        this.state.validate();
    }

    public static WarfareStateData get(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("Warfare state requires server thread");
        }
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(WarfareStateData::new, (tag, registries) -> WarfareStateData.load(tag)),
                NAME);
    }

    public static WarfareStateData load(CompoundTag tag) {
        WarfareStateData data = new WarfareStateData();
        try {
            if (!tag.contains("Schema", Tag.TAG_INT) || tag.getInt("Schema") != WarfareState.SCHEMA) {
                throw new IllegalArgumentException("Unsupported native warfare schema");
            }
            String raw;
            if (tag.contains("PayloadBytes", Tag.TAG_BYTE_ARRAY)) {
                raw = new String(tag.getByteArray("PayloadBytes"), StandardCharsets.UTF_8);
            } else if (tag.contains("Payload", Tag.TAG_STRING)) {
                raw = tag.getString("Payload");
            } else {
                throw new IllegalArgumentException("Unsupported native warfare schema");
            }
            if (raw.length() > 32_000_000) {
                throw new IllegalArgumentException("Oversized native warfare payload");
            }
            JsonObject json = JsonParser.parseString(raw).getAsJsonObject();
            for (String field : REQUIRED_FIELDS) {
                if (!json.has(field)) {
                    throw new IllegalArgumentException("Missing native warfare field: " + field);
                }
            }
            WarfareState loaded = JSON.fromJson(json, WarfareState.class);
            if (loaded == null) {
                throw new IllegalArgumentException("Null native warfare state");
            }
            loaded.validate();
            data.state = loaded;
        } catch (RuntimeException failure) {
            data.state = new WarfareState();
            data.state.validate();
            data.preserved = tag.copy();
            data.diagnostic = NAME + ".dat is read-only: " + failure.getMessage();
            LOGGER.error("[MCA: Kingdoms] {}", data.diagnostic, failure);
        }
        return data;
    }

    public boolean writable() {
        return preserved == null;
    }

    public String diagnostic() {
        return diagnostic;
    }

    public static StoreStatus status(MinecraftServer server) {
        WarfareStateData data = get(server);
        return StoreStatus.of(NAME, data.writable(), data.diagnostic);
    }

    public static List<Capacity> capacity(MinecraftServer server) {
        WarfareState s = get(server).state;
        return List.of(
                new Capacity(NAME, "polities", s.polities.size(), WarfareState.POLITY_LIMIT, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "settlements", s.settlements.size(), WarfareState.SETTLEMENT_LIMIT, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "authority grants", s.grants.size(), WarfareState.GRANT_LIMIT, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "petitions", s.petitions.size(), WarfareState.PETITION_LIMIT, Capacity.Relief.RETENTION),
                new Capacity(NAME, "request receipts", s.receipts.size(), WarfareState.RECEIPT_LIMIT, Capacity.Relief.KEPT_AS_EVIDENCE),
                new Capacity(NAME, "cross-store journal", s.journal.size(), WarfareState.JOURNAL_LIMIT, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "history", s.history.size(), WarfareState.HISTORY_LIMIT, Capacity.Relief.RETENTION));
    }

    public static void settlementMerged(MinecraftServer server, UUID source, UUID target) {
        WarfareStateData data = get(server);
        if (!data.writable()) return;
        WarfareState next = data.snapshot();
        if (!next.redirectSettlement(source, target)) return;
        next.revision = Math.addExact(next.revision, 1L);
        if (!data.commit(server, next)) {
            throw new IllegalStateException("Native warfare state could not be saved after settlement merge");
        }
    }

    public WarfareState snapshot() {
        return state.snapshot();
    }

    /** Direct read-only access on the server thread; callers must never mutate returned collections directly. */
    public WarfareState current() {
        return state;
    }

    public long advanceClock(long deltaTicks) {
        if (!writable()) return state.clock.simTick();
        long before = state.clock.simTick();
        long after = state.clock.advance(deltaTicks);
        if (after != before) {
            setDirty(true);
        }
        return after;
    }

    public boolean commit(MinecraftServer server, WarfareState next) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("Warfare state commits require server thread");
        }
        if (!writable()) return false;
        next.validate();
        try {
            CompoundTag encoded = encode(next);
            if (encoded.contains("PayloadBytes") && encoded.getByteArray("PayloadBytes").length > 32_000_000) {
                LOGGER.error("Warfare payload exceeds the read limit. Keeping previous durable state.");
                return false;
            }
            AtomicSavedDataWriter.write(
                    server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile(), encoded);
            state = next;
            setDirty(false);
            markDurable();
            return true;
        } catch (IOException failure) {
            LOGGER.error("[MCA: Kingdoms] Native warfare commit failed", failure);
            return false;
        }
    }

    /** Coalesces routine non-durable state (e.g. planner traces) into dirty SavedData without immediate sync disk I/O (§13). */
    public void commitCoalesced(MinecraftServer server, WarfareState next) {
        if (!server.isSameThread() || !writable()) return;
        next.validate();
        state = next;
        setDirty(true);
    }

    public static CompoundTag encode(WarfareState value) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("Schema", WarfareState.SCHEMA);
        String raw = JSON.toJson(value);
        byte[] utf8 = raw.getBytes(StandardCharsets.UTF_8);
        if (utf8.length <= 32_768) {
            tag.putString("Payload", raw);
        } else {
            tag.putByteArray("PayloadBytes", utf8);
        }
        return tag;
    }

    @Override
    public boolean isDirty() {
        return writable() && super.isDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        return writable() ? encode(state) : preserved.copy();
    }
}
