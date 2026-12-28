package dev.otectus.mcakingdoms.external;

import dev.otectus.mcakingdoms.persistence.Capacity;
import dev.otectus.mcakingdoms.persistence.StoreStatus;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * What MCA: Kingdoms keeps about other mods' settlements, in {@code mcakingdoms_external_settlements.dat}: which ones each
 * player has discovered and visited, kingdoms declared for them, and the Millénaire reputation bridge's ledger. Nothing
 * here holds another mod's type, so the file loads, unchanged, with every provider removed; entries for a settlement its
 * provider no longer reports are kept (they cost nothing and come back with the provider). A newer schema or a damaged
 * file is kept read-only and unchanged.
 */
public final class ExternalSettlementData extends dev.otectus.mcakingdoms.persistence.DurableSavedData {
    public static final String NAME = "mcakingdoms_external_settlements";
    static final int SCHEMA = 1, PLAYERS = 4_096, KNOWN_PER_PLAYER = 2_048, DECLARED = 4_096, BRIDGES = 16_384, VALARIAN_SITES = 2_048;
    static final byte KNOWN = 1, VISITED = 2;

    /** A kingdom declared for an external settlement, by whom and when (game time). */
    public record Declaration(ResourceLocation kingdom, UUID by, long at) { }

    /**
     * The reputation bridge for one player and one culture: the Millénaire reputation last read, the standing the bridge
     * gave in total, the reputation mirroring gave in total, and a sequence for idempotent standing requests.
     */
    public record Bridge(int lastSeen, int contributed, int mirrored, long sequence) { }

    /** Durable discovery record for a Valarian Conquest worldgen structure so unloaded sites survive restarts and reloads. */
    public record ValarianSite(
            String key,
            String dimension,
            ResourceLocation structureId,
            int centerX, int centerY, int centerZ,
            int minX, int minZ, int maxX, int maxZ) { }

    private final Map<UUID, Map<UUID, Byte>> knowledge = new LinkedHashMap<>();
    private final Map<UUID, Declaration> declared = new LinkedHashMap<>();
    private final Map<String, Bridge> bridges = new LinkedHashMap<>();
    /** The kingdom of an owner's civic residence, as last seen while the owner was online (MineColonies affiliation). */
    private final Map<UUID, ResourceLocation> observed = new LinkedHashMap<>();
    private final Map<String, ValarianSite> valarianSites = new LinkedHashMap<>();
    private boolean readOnly;
    private CompoundTag preserved;
    private String diagnostic = "";
    private long revision;

    public static ExternalSettlementData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new net.minecraft.world.level.saveddata.SavedData.Factory<>(ExternalSettlementData::new, (tag, registries) -> ExternalSettlementData.load(tag)), NAME);
    }

    public static StoreStatus status(MinecraftServer server) {
        var data = get(server);
        return StoreStatus.of(NAME, data.writable(), data.diagnostic);
    }

    public static List<Capacity> capacity(MinecraftServer server) {
        var data = get(server);
        return List.of(new Capacity(NAME, "players with discovered external settlements", data.knowledge.size(), PLAYERS, Capacity.Relief.RETENTION),
                new Capacity(NAME, "declared affiliations", data.declared.size(), DECLARED, Capacity.Relief.OFFLINE_PROCEDURE),
                new Capacity(NAME, "reputation bridge entries", data.bridges.size(), BRIDGES, Capacity.Relief.RETENTION));
    }

    public boolean writable() { return !readOnly; }
    public String diagnostic() { return diagnostic; }
    public long revision() { return revision; }

    public boolean knows(UUID player, UUID settlement) {
        var known = knowledge.get(player);
        return known != null && known.containsKey(settlement);
    }

    public Set<UUID> known(UUID player) {
        var known = knowledge.get(player);
        return known == null ? Set.of() : Collections.unmodifiableSet(known.keySet());
    }

    /** Records a discovery; true when it is new. Oldest discoveries go first beyond the per-player bound. */
    public boolean discover(UUID player, UUID settlement) {
        return mark(player, settlement, KNOWN);
    }

    /** Records a visit (and discovery); true when it is the first visit. */
    public boolean visit(UUID player, UUID settlement) {
        return mark(player, settlement, (byte) (KNOWN | VISITED));
    }

    private boolean mark(UUID player, UUID settlement, byte flags) {
        if (readOnly) return false;
        var known = knowledge.get(player);
        if (known == null) {
            if (knowledge.size() >= PLAYERS) knowledge.remove(knowledge.keySet().iterator().next());
            known = new LinkedHashMap<>();
            knowledge.put(player, known);
        }
        byte before = known.getOrDefault(settlement, (byte) 0);
        byte after = (byte) (before | flags);
        if (before == after) return false;
        if (before == 0 && known.size() >= KNOWN_PER_PLAYER) known.remove(known.keySet().iterator().next());
        known.put(settlement, after);
        changed();
        return (flags & VISITED) != 0 ? (before & VISITED) == 0 : before == 0;
    }

    public Optional<Declaration> declaration(UUID settlement) { return Optional.ofNullable(declared.get(settlement)); }

    /** Declares (or, with an empty kingdom, withdraws) an affiliation; false when read-only or full. */
    public boolean declare(UUID settlement, Optional<ResourceLocation> kingdom, UUID by, long now) {
        if (readOnly) return false;
        if (kingdom.isEmpty()) { if (declared.remove(settlement) != null) changed(); return true; }
        if (!declared.containsKey(settlement) && declared.size() >= DECLARED) return false;
        declared.put(settlement, new Declaration(kingdom.get(), by, now));
        changed();
        return true;
    }

    public Optional<ResourceLocation> observedKingdom(UUID settlement) { return Optional.ofNullable(observed.get(settlement)); }

    /** Records (or, with an empty kingdom, forgets) the owner-residence kingdom last seen for a settlement. */
    public void observe(UUID settlement, Optional<ResourceLocation> kingdom) {
        if (readOnly) return;
        if (kingdom.isEmpty()) { if (observed.remove(settlement) != null) changed(); return; }
        if (kingdom.get().equals(observed.get(settlement))) return;
        if (!observed.containsKey(settlement) && observed.size() >= DECLARED) observed.remove(observed.keySet().iterator().next());
        observed.put(settlement, kingdom.get());
        changed();
    }

    public static String bridgeKey(UUID player, ResourceLocation culture) { return player + "|" + culture; }
    public Optional<Bridge> bridge(UUID player, ResourceLocation culture) { return Optional.ofNullable(bridges.get(bridgeKey(player, culture))); }

    public boolean bridge(UUID player, ResourceLocation culture, Bridge value) {
        if (readOnly) return false;
        String key = bridgeKey(player, culture);
        if (!bridges.containsKey(key) && bridges.size() >= BRIDGES) bridges.remove(bridges.keySet().iterator().next());
        bridges.put(key, value);
        changed();
        return true;
    }

    public List<ValarianSite> valarianSitesForDimension(String dimensionId) {
        if (dimensionId == null || valarianSites.isEmpty()) return List.of();
        List<ValarianSite> out = new ArrayList<>();
        for (ValarianSite site : valarianSites.values()) {
            if (dimensionId.equals(site.dimension())) out.add(site);
        }
        return out;
    }

    public boolean recordValarianSite(ValarianSite site) {
        if (readOnly || site == null || site.key() == null || site.structureId() == null) return false;
        if (site.equals(valarianSites.get(site.key()))) return false;
        if (!valarianSites.containsKey(site.key()) && valarianSites.size() >= VALARIAN_SITES) {
            valarianSites.remove(valarianSites.keySet().iterator().next());
        }
        valarianSites.put(site.key(), site);
        changed();
        return true;
    }

    private void changed() { revision++; setDirty(); }

    public static ExternalSettlementData load(CompoundTag tag) {
        var data = new ExternalSettlementData();
        if (tag.getInt("Schema") > SCHEMA) {
            data.readOnly = true; data.preserved = tag.copy();
            data.diagnostic = NAME + ".dat was written by a newer version; it is kept read-only and unchanged";
            return data;
        }
        try {
            for (Tag item : tag.getList("Knowledge", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) item;
                var known = new LinkedHashMap<UUID, Byte>();
                for (Tag entry : t.getList("Settlements", Tag.TAG_COMPOUND)) {
                    CompoundTag e = (CompoundTag) entry;
                    known.put(e.getUUID("Id"), e.getByte("Flags"));
                }
                data.knowledge.put(t.getUUID("Player"), known);
            }
            for (Tag item : tag.getList("Declared", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) item;
                var kingdom = ResourceLocation.tryParse(t.getString("Kingdom"));
                if (kingdom == null) throw new IllegalArgumentException("bad kingdom " + t.getString("Kingdom"));
                data.declared.put(t.getUUID("Settlement"), new Declaration(kingdom, t.getUUID("By"), t.getLong("At")));
            }
            for (Tag item : tag.getList("Bridges", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) item;
                data.bridges.put(t.getString("Key"), new Bridge(t.getInt("LastSeen"), t.getInt("Contributed"), t.getInt("Mirrored"), t.getLong("Sequence")));
            }
            for (Tag item : tag.getList("Observed", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) item;
                var kingdom = ResourceLocation.tryParse(t.getString("Kingdom"));
                if (kingdom == null) throw new IllegalArgumentException("bad kingdom " + t.getString("Kingdom"));
                data.observed.put(t.getUUID("Settlement"), kingdom);
            }
            for (Tag item : tag.getList("ValarianSites", Tag.TAG_COMPOUND)) {
                CompoundTag t = (CompoundTag) item;
                ResourceLocation structId = ResourceLocation.tryParse(t.getString("Struct"));
                String key = t.getString("Key");
                String dim = t.getString("Dim");
                if (structId != null && !key.isBlank() && !dim.isBlank() && data.valarianSites.size() < VALARIAN_SITES) {
                    data.valarianSites.put(key, new ValarianSite(
                            key, dim, structId,
                            t.getInt("Cx"), t.getInt("Cy"), t.getInt("Cz"),
                            t.getInt("MinX"), t.getInt("MinZ"), t.getInt("MaxX"), t.getInt("MaxZ")));
                }
            }
            data.revision = tag.getLong("Revision");
        } catch (RuntimeException damaged) {
            data.readOnly = true; data.preserved = tag.copy();
            data.knowledge.clear(); data.declared.clear(); data.bridges.clear(); data.observed.clear(); data.valarianSites.clear();
            data.diagnostic = NAME + ".dat could not be read (" + damaged.getMessage() + "); it is kept read-only and unchanged";
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] {}", data.diagnostic);
        }
        return data;
    }

    @Override public boolean isDirty() { return writable() && super.isDirty(); }

    @Override public CompoundTag save(CompoundTag tag) {
        if (readOnly) return preserved.copy();
        tag.putInt("Schema", SCHEMA); tag.putLong("Revision", revision);
        ListTag players = new ListTag();
        knowledge.forEach((player, known) -> {
            CompoundTag t = new CompoundTag();
            t.putUUID("Player", player);
            ListTag list = new ListTag();
            known.forEach((id, flags) -> { CompoundTag e = new CompoundTag(); e.putUUID("Id", id); e.putByte("Flags", flags); list.add(e); });
            t.put("Settlements", list);
            players.add(t);
        });
        tag.put("Knowledge", players);
        ListTag declarations = new ListTag();
        declared.forEach((id, d) -> {
            CompoundTag t = new CompoundTag();
            t.putUUID("Settlement", id); t.putString("Kingdom", d.kingdom().toString()); t.putUUID("By", d.by()); t.putLong("At", d.at());
            declarations.add(t);
        });
        tag.put("Declared", declarations);
        ListTag bridgeList = new ListTag();
        bridges.forEach((key, b) -> {
            CompoundTag t = new CompoundTag();
            t.putString("Key", key); t.putInt("LastSeen", b.lastSeen()); t.putInt("Contributed", b.contributed());
            t.putInt("Mirrored", b.mirrored()); t.putLong("Sequence", b.sequence());
            bridgeList.add(t);
        });
        tag.put("Bridges", bridgeList);
        ListTag observedList = new ListTag();
        observed.forEach((id, kingdom) -> {
            CompoundTag t = new CompoundTag();
            t.putUUID("Settlement", id); t.putString("Kingdom", kingdom.toString());
            observedList.add(t);
        });
        tag.put("Observed", observedList);
        if (!valarianSites.isEmpty()) {
            ListTag siteList = new ListTag();
            valarianSites.values().forEach(site -> {
                CompoundTag t = new CompoundTag();
                t.putString("Key", site.key());
                t.putString("Dim", site.dimension());
                t.putString("Struct", site.structureId().toString());
                t.putInt("Cx", site.centerX());
                t.putInt("Cy", site.centerY());
                t.putInt("Cz", site.centerZ());
                t.putInt("MinX", site.minX());
                t.putInt("MinZ", site.minZ());
                t.putInt("MaxX", site.maxX());
                t.putInt("MaxZ", site.maxZ());
                siteList.add(t);
            });
            tag.put("ValarianSites", siteList);
        }
        return tag;
    }
}
