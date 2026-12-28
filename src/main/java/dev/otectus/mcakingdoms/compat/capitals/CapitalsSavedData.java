package dev.otectus.mcakingdoms.compat.capitals;

import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import java.util.*;

/**
 * Which MCA Capitals capital governs which kingdom's crown (C3), with the evidence, administrative overrides, and the
 * decision behind each. Kept in {@code mcakingdoms_capitals.dat}; the mapping and overrides are ours, the capitals are
 * Capitals'. Schema 2 adds persisted administrative governance overrides while seamlessly reading Schema 1 files. A file
 * with a newer schema is kept read-only and unchanged.
 */
public final class CapitalsSavedData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final String NAME = "mcakingdoms_capitals";
    static final int SCHEMA = 2;
    static final int CAPACITY = 1024;
    static final int OVERRIDE_CAPACITY = 1024;

    /**
     * {@code MAPPED}: Capitals governs the kingdom's crown. {@code QUARANTINED}: the evidence is ambiguous or changed, so
     * the kingdom's crown actions wait for an operator. {@code RELEASED}: an operator ended the mapping on purpose.
     */
    public enum Status { MAPPED, QUARANTINED, RELEASED }

    /** Explicit administrative governance override persisted across restarts and automatic reconciliation. */
    public enum OverrideMode {
        /** Force native MCA: Kingdoms governance; automatic Capitals interop will not take over this scope. */
        FORCE_NATIVE,
        /** Force a specific MCA Capitals capital to govern this kingdom. */
        FORCE_CAPITALS
    }

    /** One mapping. {@code decidedBy} is the operator who decided it, or null when it followed the evidence automatically. */
    public record Binding(UUID capital, String kingdom, UUID settlement, String dimension, int villageId, Status status, String reason,
                          UUID decidedBy, long at) {
        public Binding {
            Objects.requireNonNull(capital);
            Objects.requireNonNull(kingdom);
            Objects.requireNonNull(status);
            dimension = dimension == null ? "" : dimension;
            reason = reason == null ? "" : reason;
        }

        public Binding with(Status next, String why, UUID by, long when) {
            return new Binding(capital, kingdom, settlement, dimension, villageId, next, why, by, when);
        }

        public Binding withSettlement(UUID nextSettlement, long when) {
            return new Binding(capital, kingdom, nextSettlement, dimension, villageId, status, reason, decidedBy, when);
        }
    }

    /** Persisted operator override for a kingdom or settlement governance authority. */
    public record GovernanceOverride(String scopeKey, OverrideMode mode, UUID pinnedCapital,
                                     UUID operatorId, String operatorName, long at, String reason) {
        public GovernanceOverride {
            Objects.requireNonNull(scopeKey);
            Objects.requireNonNull(mode);
            operatorName = operatorName == null ? "" : operatorName;
            reason = reason == null ? "" : reason;
        }
    }

    private final Map<UUID, Binding> bindings = new LinkedHashMap<>();
    private final Map<String, GovernanceOverride> kingdomOverrides = new LinkedHashMap<>();
    private final Map<UUID, GovernanceOverride> settlementOverrides = new LinkedHashMap<>();
    private long revision;
    private boolean readOnly;
    private CompoundTag preserved;
    private String diagnostic = "";

    public static CapitalsSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(CapitalsSavedData::new, (tag, registries) -> CapitalsSavedData.load(tag)), NAME);
    }

    public static StoreStatus status(MinecraftServer server) {
        var data = get(server);
        return StoreStatus.of(NAME, data.writable(), data.diagnostic);
    }

    public static List<dev.otectus.mcakingdoms.persistence.Capacity> capacity(MinecraftServer server) {
        var data = get(server);
        return List.of(
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "bindings", data.bindings.size(), CAPACITY,
                        dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE),
                new dev.otectus.mcakingdoms.persistence.Capacity(NAME, "overrides",
                        data.kingdomOverrides.size() + data.settlementOverrides.size(), OVERRIDE_CAPACITY,
                        dev.otectus.mcakingdoms.persistence.Capacity.Relief.OFFLINE_PROCEDURE));
    }

    static CapitalsSavedData load(CompoundTag tag) {
        var data = new CapitalsSavedData();
        if (tag.getInt("Schema") > SCHEMA) {
            data.readOnly = true;
            data.preserved = tag.copy();
            data.diagnostic = NAME + ".dat was written by a newer MCA: Kingdoms (schema " + tag.getInt("Schema") + "); it is kept read-only and unchanged";
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic);
            return data;
        }
        data.revision = tag.getLong("Revision");
        for (Tag entry : tag.getList("Bindings", Tag.TAG_COMPOUND)) {
            CompoundTag b = (CompoundTag) entry;
            try {
                var binding = new Binding(b.getUUID("Capital"), b.getString("Kingdom"), b.hasUUID("Settlement") ? b.getUUID("Settlement") : null,
                        b.getString("Dimension"), b.getInt("Village"), Status.valueOf(b.getString("Status")), b.getString("Reason"),
                        b.hasUUID("DecidedBy") ? b.getUUID("DecidedBy") : null, b.getLong("At"));
                data.bindings.put(binding.capital(), binding);
            } catch (IllegalArgumentException | NullPointerException damaged) {
                return failLoad(data, tag, damaged);
            }
        }
        for (Tag entry : tag.getList("KingdomOverrides", Tag.TAG_COMPOUND)) {
            CompoundTag o = (CompoundTag) entry;
            try {
                var ov = readOverride(o);
                if (!ov.scopeKey().isBlank()) data.kingdomOverrides.put(ov.scopeKey(), ov);
            } catch (IllegalArgumentException | NullPointerException damaged) {
                return failLoad(data, tag, damaged);
            }
        }
        for (Tag entry : tag.getList("SettlementOverrides", Tag.TAG_COMPOUND)) {
            CompoundTag o = (CompoundTag) entry;
            try {
                var ov = readOverride(o);
                UUID sid = UUID.fromString(ov.scopeKey());
                data.settlementOverrides.put(sid, ov);
            } catch (IllegalArgumentException | NullPointerException damaged) {
                return failLoad(data, tag, damaged);
            }
        }
        return data;
    }

    private static CapitalsSavedData failLoad(CapitalsSavedData data, CompoundTag tag, RuntimeException damaged) {
        data.readOnly = true;
        data.preserved = tag.copy();
        data.bindings.clear();
        data.kingdomOverrides.clear();
        data.settlementOverrides.clear();
        data.diagnostic = NAME + ".dat could not be read (" + damaged.getMessage() + "); it is kept read-only and unchanged";
        com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic, damaged);
        return data;
    }

    private static GovernanceOverride readOverride(CompoundTag o) {
        return new GovernanceOverride(
                o.getString("Scope"),
                OverrideMode.valueOf(o.getString("Mode")),
                o.hasUUID("PinnedCapital") ? o.getUUID("PinnedCapital") : null,
                o.hasUUID("OperatorId") ? o.getUUID("OperatorId") : null,
                o.getString("OperatorName"),
                o.getLong("At"),
                o.getString("Reason"));
    }

    private static CompoundTag writeOverride(GovernanceOverride ov) {
        CompoundTag t = new CompoundTag();
        t.putString("Scope", ov.scopeKey());
        t.putString("Mode", ov.mode().name());
        if (ov.pinnedCapital() != null) t.putUUID("PinnedCapital", ov.pinnedCapital());
        if (ov.operatorId() != null) t.putUUID("OperatorId", ov.operatorId());
        t.putString("OperatorName", ov.operatorName());
        t.putLong("At", ov.at());
        t.putString("Reason", ov.reason());
        return t;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        if (readOnly) return preserved.copy();
        tag.putInt("Schema", SCHEMA);
        tag.putLong("Revision", revision);
        ListTag list = new ListTag();
        for (Binding b : bindings.values()) {
            CompoundTag t = new CompoundTag();
            t.putUUID("Capital", b.capital());
            t.putString("Kingdom", b.kingdom());
            if (b.settlement() != null) t.putUUID("Settlement", b.settlement());
            t.putString("Dimension", b.dimension());
            t.putInt("Village", b.villageId());
            t.putString("Status", b.status().name());
            t.putString("Reason", b.reason());
            if (b.decidedBy() != null) t.putUUID("DecidedBy", b.decidedBy());
            t.putLong("At", b.at());
            list.add(t);
        }
        tag.put("Bindings", list);
        if (!kingdomOverrides.isEmpty()) {
            ListTag ko = new ListTag();
            for (GovernanceOverride ov : kingdomOverrides.values()) ko.add(writeOverride(ov));
            tag.put("KingdomOverrides", ko);
        }
        if (!settlementOverrides.isEmpty()) {
            ListTag so = new ListTag();
            for (GovernanceOverride ov : settlementOverrides.values()) so.add(writeOverride(ov));
            tag.put("SettlementOverrides", so);
        }
        return tag;
    }

    public boolean writable() { return !readOnly; }
    public long revision() { return revision; }
    public Map<UUID, Binding> bindings() { return Collections.unmodifiableMap(bindings); }
    public Optional<Binding> binding(UUID capital) { return Optional.ofNullable(bindings.get(capital)); }
    public Map<String, GovernanceOverride> kingdomOverrides() { return Collections.unmodifiableMap(kingdomOverrides); }
    public Map<UUID, GovernanceOverride> settlementOverrides() { return Collections.unmodifiableMap(settlementOverrides); }
    public Optional<GovernanceOverride> kingdomOverride(String kingdom) { return kingdom == null ? Optional.empty() : Optional.ofNullable(kingdomOverrides.get(kingdom)); }
    public Optional<GovernanceOverride> settlementOverride(UUID settlement) { return settlement == null ? Optional.empty() : Optional.ofNullable(settlementOverrides.get(settlement)); }

    /** Replaces the mappings and writes them before they take effect; false (nothing changed) when the write failed. */
    public boolean commit(MinecraftServer server, Map<UUID, Binding> next) {
        return commitAll(server, next, kingdomOverrides, settlementOverrides);
    }

    /** Atomically replaces bindings and governance overrides and writes them durably. */
    public boolean commitAll(MinecraftServer server, Map<UUID, Binding> nextBindings,
                             Map<String, GovernanceOverride> nextKingdomOverrides,
                             Map<UUID, GovernanceOverride> nextSettlementOverrides) {
        if (readOnly || nextBindings.size() > CAPACITY
                || nextKingdomOverrides.size() + nextSettlementOverrides.size() > OVERRIDE_CAPACITY) return false;
        var prevBindings = new LinkedHashMap<>(bindings);
        var prevKo = new LinkedHashMap<>(kingdomOverrides);
        var prevSo = new LinkedHashMap<>(settlementOverrides);
        var copyBindings = new LinkedHashMap<>(nextBindings);
        var copyKo = new LinkedHashMap<>(nextKingdomOverrides);
        var copySo = new LinkedHashMap<>(nextSettlementOverrides);
        long before = revision;
        bindings.clear();
        bindings.putAll(copyBindings);
        kingdomOverrides.clear();
        kingdomOverrides.putAll(copyKo);
        settlementOverrides.clear();
        settlementOverrides.putAll(copySo);
        revision++;
        try {
            AtomicSavedDataWriter.write(server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat").toFile(), save(new CompoundTag()));
            setDirty(false);
            return true;
        } catch (java.io.IOException failure) {
            bindings.clear(); bindings.putAll(prevBindings);
            kingdomOverrides.clear(); kingdomOverrides.putAll(prevKo);
            settlementOverrides.clear(); settlementOverrides.putAll(prevSo);
            revision = before;
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] Could not save the MCA Capitals mappings; they are unchanged", failure);
            return false;
        }
    }

    /** Carries settlement ids on bindings and settlement overrides across a settlement merge (AUD-01). */
    public static boolean settlementMerged(MinecraftServer server, UUID source, UUID target) {
        var data = get(server);
        if (!data.writable()) return false;
        boolean changed = false;
        long now = server.overworld().getGameTime();
        var nextBindings = new LinkedHashMap<>(data.bindings);
        for (var entry : data.bindings.entrySet()) {
            if (source.equals(entry.getValue().settlement())) {
                nextBindings.put(entry.getKey(), entry.getValue().withSettlement(target, now));
                changed = true;
            }
        }
        var nextSo = new LinkedHashMap<>(data.settlementOverrides);
        GovernanceOverride moved = nextSo.remove(source);
        if (moved != null) {
            nextSo.putIfAbsent(target, new GovernanceOverride(target.toString(), moved.mode(), moved.pinnedCapital(),
                    moved.operatorId(), moved.operatorName(), moved.at(), moved.reason()));
            changed = true;
        }
        if (!changed) return true;
        return data.commitAll(server, nextBindings, data.kingdomOverrides, nextSo);
    }
}
