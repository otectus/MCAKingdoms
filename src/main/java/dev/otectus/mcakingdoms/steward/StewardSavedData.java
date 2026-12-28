package dev.otectus.mcakingdoms.steward;

import dev.otectus.mcakingdoms.persistence.AtomicSavedDataWriter;
import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.DurableSavedData;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.util.*;

/**
 * Persistent term introductions and player guidance preferences for the Steward feature (S1).
 * Keyed by server save, player UUID, governing body key, and accession receipt.
 */
public final class StewardSavedData extends DurableSavedData {
    public static final String NAME = "mcakingdoms_steward";
    static final int SCHEMA = 1;
    static final int CAPACITY = 2048;

    public enum AssignmentKind { LEADERSHIP, REGENCY, CATCHUP }
    public enum BriefingState { QUEUED, INVITED, DEFERRED, READ, EXPIRED }
    public enum GuidanceMode { IN_PERSON, LETTERS_ONLY, QUIET }

    public record TermRecord(
            String key,
            UUID playerId,
            String bodyKey,
            UUID settlementId,
            long termReceipt,
            AssignmentKind kind,
            BriefingState state,
            long createdAt,
            long reminderAt,
            UUID messengerId,
            boolean deliveredViaLetter,
            boolean outcomeReported) {
        public TermRecord withState(BriefingState nextState, long nextReminder, UUID nextMessenger, boolean nextLetter) {
            return new TermRecord(key, playerId, bodyKey, settlementId, termReceipt, kind, nextState,
                    createdAt, nextReminder, nextMessenger, nextLetter, outcomeReported);
        }

        public TermRecord withOutcomeReported() {
            return new TermRecord(key, playerId, bodyKey, settlementId, termReceipt, kind, state,
                    createdAt, reminderAt, messengerId, deliveredViaLetter, true);
        }
    }

    private final Map<String, TermRecord> terms = new LinkedHashMap<>();
    private final Map<UUID, GuidanceMode> preferences = new LinkedHashMap<>();
    private long revision;
    private boolean readOnly;
    private CompoundTag preserved;
    private String diagnostic = "";

    public static StewardSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(StewardSavedData::new, (tag, registries) -> StewardSavedData.load(tag)), NAME);
    }

    public static StoreStatus status(MinecraftServer server) {
        var data = get(server);
        return StoreStatus.of(NAME, data.writable(), data.diagnostic);
    }

    public static List<Capacity> capacity(MinecraftServer server) {
        var data = get(server);
        return List.of(
                new Capacity(NAME, "terms", data.terms.size(), CAPACITY, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "preferences", data.preferences.size(), CAPACITY, Capacity.Relief.OFFLINE_PROCEDURE));
    }

    public static String recordKey(UUID playerId, String bodyKey) {
        return playerId + "|" + (bodyKey == null ? "" : bodyKey);
    }

    static StewardSavedData load(CompoundTag tag) {
        var data = new StewardSavedData();
        if (tag.getInt("Schema") > SCHEMA) {
            data.readOnly = true;
            data.preserved = tag.copy();
            data.diagnostic = NAME + ".dat was written by a newer MCA: Kingdoms (schema " + tag.getInt("Schema") + "); it is kept read-only and unchanged";
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic);
            return data;
        }
        data.revision = tag.getLong("Revision");
        for (Tag entry : tag.getList("Terms", Tag.TAG_COMPOUND)) {
            CompoundTag t = (CompoundTag) entry;
            try {
                UUID pid = t.getUUID("Player");
                String body = t.getString("Body");
                String key = recordKey(pid, body);
                UUID sid = t.hasUUID("Settlement") ? t.getUUID("Settlement") : null;
                long receipt = t.getLong("Receipt");
                AssignmentKind kind = AssignmentKind.valueOf(t.getString("Kind"));
                BriefingState st = BriefingState.valueOf(t.getString("State"));
                long created = t.getLong("CreatedAt");
                long reminder = t.getLong("ReminderAt");
                UUID messenger = t.hasUUID("Messenger") ? t.getUUID("Messenger") : null;
                boolean letter = t.getBoolean("Letter");
                boolean reported = t.getBoolean("OutcomeReported");
                data.terms.put(key, new TermRecord(key, pid, body, sid, receipt, kind, st, created, reminder, messenger, letter, reported));
            } catch (IllegalArgumentException | NullPointerException damaged) {
                data.readOnly = true;
                data.preserved = tag.copy();
                data.terms.clear();
                data.diagnostic = NAME + ".dat could not be read (" + damaged.getMessage() + "); it is kept read-only and unchanged";
                com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic, damaged);
                return data;
            }
        }
        for (Tag entry : tag.getList("Preferences", Tag.TAG_COMPOUND)) {
            CompoundTag p = (CompoundTag) entry;
            try {
                UUID pid = p.getUUID("Player");
                GuidanceMode mode = GuidanceMode.valueOf(p.getString("Mode"));
                data.preferences.put(pid, mode);
            } catch (IllegalArgumentException | NullPointerException ignored) { }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        if (readOnly) return preserved.copy();
        tag.putInt("Schema", SCHEMA);
        tag.putLong("Revision", revision);
        ListTag list = new ListTag();
        for (TermRecord tr : terms.values()) {
            CompoundTag t = new CompoundTag();
            t.putUUID("Player", tr.playerId());
            t.putString("Body", tr.bodyKey());
            if (tr.settlementId() != null) t.putUUID("Settlement", tr.settlementId());
            t.putLong("Receipt", tr.termReceipt());
            t.putString("Kind", tr.kind().name());
            t.putString("State", tr.state().name());
            t.putLong("CreatedAt", tr.createdAt());
            t.putLong("ReminderAt", tr.reminderAt());
            if (tr.messengerId() != null) t.putUUID("Messenger", tr.messengerId());
            t.putBoolean("Letter", tr.deliveredViaLetter());
            t.putBoolean("OutcomeReported", tr.outcomeReported());
            list.add(t);
        }
        tag.put("Terms", list);
        ListTag prefs = new ListTag();
        for (var e : preferences.entrySet()) {
            CompoundTag p = new CompoundTag();
            p.putUUID("Player", e.getKey());
            p.putString("Mode", e.getValue().name());
            prefs.add(p);
        }
        tag.put("Preferences", prefs);
        return tag;
    }

    public boolean writable() { return !readOnly; }
    public long revision() { return revision; }

    /**
     * O(online players in level) fast-path check for {@link StewardApproachManager#tick}: returns {@code true}
     * only if at least one non-spectator player in {@code level} prefers {@link GuidanceMode#IN_PERSON} and has a
     * non-letter {@link BriefingState#QUEUED} or due {@link BriefingState#DEFERRED} term.
     */
    public boolean hasAnyDueInPersonBriefing(net.minecraft.server.level.ServerLevel level, long now) {
        if (readOnly || level == null || terms.isEmpty()) return false;
        var players = level.players();
        if (players.isEmpty()) return false;
        for (var player : players) {
            if (player.isSpectator() || player.isDeadOrDying()) continue;
            UUID playerId = player.getUUID();
            if (guidance(playerId) != GuidanceMode.IN_PERSON) continue;
            for (TermRecord tr : terms.values()) {
                if (!playerId.equals(tr.playerId()) || tr.deliveredViaLetter()) continue;
                if (tr.state() == BriefingState.QUEUED
                        || (tr.state() == BriefingState.DEFERRED && tr.reminderAt() > 0L && now >= tr.reminderAt())) {
                    return true;
                }
            }
        }
        return false;
    }

    public GuidanceMode guidance(UUID playerId) {
        return playerId == null ? GuidanceMode.IN_PERSON : preferences.getOrDefault(playerId, GuidanceMode.IN_PERSON);
    }

    public Optional<TermRecord> term(UUID playerId, String bodyKey) {
        return playerId == null || bodyKey == null ? Optional.empty() : Optional.ofNullable(terms.get(recordKey(playerId, bodyKey)));
    }

    public List<TermRecord> termsForPlayer(UUID playerId) {
        if (playerId == null) return List.of();
        List<TermRecord> out = new ArrayList<>();
        for (TermRecord tr : terms.values()) {
            if (playerId.equals(tr.playerId())) out.add(tr);
        }
        return List.copyOf(out);
    }

    public boolean recordTransition(MinecraftServer server, UUID playerId, String bodyKey, UUID settlementId, long receipt, AssignmentKind kind, long now) {
        if (readOnly || playerId == null || bodyKey == null || bodyKey.isBlank()) return false;
        String key = recordKey(playerId, bodyKey);
        TermRecord existing = terms.get(key);
        if (existing != null && existing.termReceipt() == receipt && existing.kind() == kind && existing.state() != BriefingState.EXPIRED) {
            return false;
        }
        Map<String, TermRecord> snapshot = new LinkedHashMap<>(terms);
        if (existing == null && terms.size() >= CAPACITY) {
            purgeOldTerminal();
            if (terms.size() >= CAPACITY) return false;
        }
        TermRecord created = new TermRecord(key, playerId, bodyKey, settlementId, receipt, kind,
                BriefingState.QUEUED, now, 0L, null, false, false);
        terms.put(key, created);
        if (!flush(server)) {
            terms.clear();
            terms.putAll(snapshot);
            return false;
        }
        return true;
    }

    public boolean updateTerm(MinecraftServer server, TermRecord next) {
        if (readOnly || next == null) return false;
        TermRecord previous = terms.put(next.key(), next);
        if (!flush(server)) {
            if (previous == null) terms.remove(next.key());
            else terms.put(next.key(), previous);
            return false;
        }
        return true;
    }

    public boolean setGuidance(MinecraftServer server, UUID playerId, GuidanceMode mode) {
        if (readOnly || playerId == null || mode == null) return false;
        if (preferences.get(playerId) == mode) return true;
        if (!preferences.containsKey(playerId) && preferences.size() >= CAPACITY) return false;
        GuidanceMode previous = preferences.put(playerId, mode);
        if (!flush(server)) {
            if (previous == null) preferences.remove(playerId);
            else preferences.put(playerId, previous);
            return false;
        }
        return true;
    }

    public int expireBodyForOthers(MinecraftServer server, String bodyKey, UUID activeHolderId) {
        if (readOnly || bodyKey == null) return 0;
        Map<String, TermRecord> snapshot = new LinkedHashMap<>(terms);
        int changed = 0;
        for (var entry : List.copyOf(terms.entrySet())) {
            TermRecord tr = entry.getValue();
            if (bodyKey.equals(tr.bodyKey()) && !tr.playerId().equals(activeHolderId) && tr.state() != BriefingState.EXPIRED && tr.state() != BriefingState.READ) {
                terms.put(entry.getKey(), tr.withState(BriefingState.EXPIRED, 0L, tr.messengerId(), tr.deliveredViaLetter()));
                changed++;
            }
        }
        if (changed > 0 && server != null && !flush(server)) {
            terms.clear();
            terms.putAll(snapshot);
            return 0;
        }
        return changed;
    }

    private void purgeOldTerminal() {
        for (var it = terms.entrySet().iterator(); it.hasNext() && terms.size() >= CAPACITY; ) {
            var st = it.next().getValue().state();
            if (st == BriefingState.EXPIRED || st == BriefingState.READ) it.remove();
        }
    }

    private boolean flush(MinecraftServer server) {
        revision++;
        setDirty(true);
        if (server == null) return true;
        java.nio.file.Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");
        if (!java.nio.file.Files.isDirectory(dataDir)) {
            return true;
        }
        try {
            AtomicSavedDataWriter.write(dataDir.resolve(NAME + ".dat").toFile(), save(new CompoundTag()));
            setDirty(false);
            return true;
        } catch (IOException failure) {
            revision--;
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] Failed to save {}.dat; keeping previous steward state", NAME, failure);
            return false;
        }
    }
}
