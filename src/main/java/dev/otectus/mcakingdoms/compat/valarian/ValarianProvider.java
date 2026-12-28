package dev.otectus.mcakingdoms.compat.valarian;

import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.external.CachedProvider;
import dev.otectus.mcakingdoms.external.ProviderStatus;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraftforge.fml.ModList;

import java.util.*;

/**
 * Optional read-only Valarian Conquest adapter (Forge 1.20.1).
 *
 * <p>Valarian Conquest ships worldgen strongholds, castles, outposts, and camps without a public political Java API.
 * This provider inspects loaded chunk structure starts only (zero chunk loading, zero mixins, zero entity/AI/NBT
 * edits) and surfaces curated faction/structure context from {@link ValarianFactions} in the Village Ledger,
 * Homelands context, and {@code /kingdoms external}. Structures are never assigned to a cultural kingdom by proximity
 * unless explicitly mapped in a datapack.
 */
public final class ValarianProvider extends CachedProvider {
    public static final String MOD_ID = "valarian_conquest";
    public static final ResourceLocation ID = new ResourceLocation("mcakingdoms", "valarian_conquest");
    public static final String TESTED_VERSION = "4.2.2";
    private static final int PLAYER_SCAN_CHUNK_RADIUS = 10;
    private static final int MAX_REMEMBERED_PER_DIM = 512;

    private static volatile ValarianProvider instance;
    private static volatile ProviderStatus status = ProviderStatus.absent(MOD_ID);

    private final Map<ResourceKey<Level>, Map<String, ExternalSettlement>> discovered = new HashMap<>();
    private final Set<ResourceLocation> warnedUndefinedKingdoms = new HashSet<>();

    private ValarianProvider() {
    }

    /** Called by ExternalRuntime only when {@code valarian_conquest} is installed. */
    public static ValarianProvider create() {
        String version = ModList.get().getModContainerById(MOD_ID)
                .map(c -> c.getModInfo().getVersion().toString()).orElse("");
        String note = version.equals(TESTED_VERSION)
                ? "structure/datapack read-only context (no upstream political API)"
                : "structure/datapack read-only context (tested with " + TESTED_VERSION + ")";
        status = new ProviderStatus(MOD_ID, ProviderStatus.Readiness.READY, version, note);
        instance = new ValarianProvider();
        com.mojang.logging.LogUtils.getLogger().info("[MCA: Kingdoms] Valarian Conquest {}: read-only stronghold/faction context active ({})", version, note);
        return instance;
    }

    public static Optional<ValarianProvider> instance() {
        return Optional.ofNullable(instance);
    }

    public static ProviderStatus status() {
        ProviderStatus now = status;
        if (now.ready() && !Compat.on(Compat.VALARIAN, true)) {
            return new ProviderStatus(now.mod(), ProviderStatus.Readiness.DISABLED, now.version(), "turned off by compat.enableValarianCompat");
        }
        return now;
    }

    @Override
    public ResourceLocation id() {
        return ID;
    }

    @Override
    public int priority() {
        return -10;
    }

    @Override
    public boolean available() {
        return status.ready() && Compat.on(Compat.VALARIAN, true);
    }

    @Override
    protected List<ExternalSettlement> read(ServerLevel level) {
        if (!available()) return List.of();
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        ValarianFactions.Merged mapping = ValarianFactions.INSTANCE.current();
        boolean suppress = Compat.on(Compat.VALARIAN_SUPPRESS, true);
        dev.otectus.mcakingdoms.external.ExternalSettlementData store =
                dev.otectus.mcakingdoms.external.ExternalSettlementData.get(level.getServer());
        Map<String, ExternalSettlement> byKey = discovered.computeIfAbsent(level.dimension(), ignored -> new LinkedHashMap<>());
        if (byKey.isEmpty()) {
            for (var saved : store.valarianSitesForDimension(level.dimension().location().toString())) {
                if (byKey.size() >= MAX_REMEMBERED_PER_DIM) break;
                byKey.put(saved.key(), toExternalSettlement(level, mapping, saved, suppress));
            }
        }

        Set<Long> scannedChunks = new HashSet<>();
        for (ServerPlayer player : level.players()) {
            ChunkPos center = player.chunkPosition();
            for (int dx = -PLAYER_SCAN_CHUNK_RADIUS; dx <= PLAYER_SCAN_CHUNK_RADIUS; dx++) {
                for (int dz = -PLAYER_SCAN_CHUNK_RADIUS; dz <= PLAYER_SCAN_CHUNK_RADIUS; dz++) {
                    int cx = center.x + dx;
                    int cz = center.z + dz;
                    if (!scannedChunks.add(ChunkPos.asLong(cx, cz))) continue;
                    LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) continue;
                    inspectLoadedChunk(level, registry, mapping, suppress, store, chunk, byKey);
                }
            }
        }
        // Also inspect already-loaded spawn neighborhood if no players are present yet (e.g. dedicated server checks).
        if (level.players().isEmpty()) {
            ChunkPos spawn = new ChunkPos(level.getSharedSpawnPos());
            for (int dx = -4; dx <= 4; dx++) {
                for (int dz = -4; dz <= 4; dz++) {
                    LevelChunk chunk = level.getChunkSource().getChunkNow(spawn.x + dx, spawn.z + dz);
                    if (chunk != null) inspectLoadedChunk(level, registry, mapping, suppress, store, chunk, byKey);
                }
            }
        }
        return List.copyOf(byKey.values());
    }

    private void inspectLoadedChunk(ServerLevel level, Registry<Structure> registry,
                                    ValarianFactions.Merged mapping, boolean suppress,
                                    dev.otectus.mcakingdoms.external.ExternalSettlementData store,
                                    LevelChunk chunk, Map<String, ExternalSettlement> out) {
        if (out.size() >= MAX_REMEMBERED_PER_DIM) return;
        String dimId = level.dimension().location().toString();
        for (Map.Entry<Structure, StructureStart> e : chunk.getAllStarts().entrySet()) {
            StructureStart start = e.getValue();
            if (start == null || !start.isValid()) continue;
            ResourceLocation structId = registry.getKey(e.getKey());
            if (structId == null || !MOD_ID.equals(structId.getNamespace())) continue;
            ChunkPos startPos = start.getChunkPos();
            String key = dimId + "/" + structId.getPath() + "@" + startPos.x + "," + startPos.z;
            if (out.containsKey(key) || out.size() >= MAX_REMEMBERED_PER_DIM) continue;
            BoundingBox box = start.getBoundingBox();
            BlockPos center = box.getCenter().immutable();
            var site = new dev.otectus.mcakingdoms.external.ExternalSettlementData.ValarianSite(
                    key, dimId, structId,
                    center.getX(), center.getY(), center.getZ(),
                    box.minX(), box.minZ(), box.maxX(), box.maxZ());
            store.recordValarianSite(site);
            out.put(key, toExternalSettlement(level, mapping, site, suppress));
        }
    }

    private ExternalSettlement toExternalSettlement(
            ServerLevel level,
            ValarianFactions.Merged mapping,
            dev.otectus.mcakingdoms.external.ExternalSettlementData.ValarianSite site,
            boolean suppress) {
        ResourceLocation structId = site.structureId();
        BlockPos center = new BlockPos(site.centerX(), site.centerY(), site.centerZ());
        SettlementBounds bounds = new SettlementBounds(site.minX(), site.minZ(), site.maxX(), site.maxZ());
        Optional<ValarianFactions.Entry> mapped = mapping.find(structId);
        String displayName = mapped.map(m -> m.factionLabel() + " " + m.siteKind())
                .orElse(humanize(structId.getPath()));
        String kind = mapped.map(ValarianFactions.Entry::factionId).orElse(structId.toString());
        String kindLabel = mapped.map(ValarianFactions.Entry::kindLabel).orElse(humanize(structId.getPath()));
        Optional<ResourceLocation> kingdom = mapped.flatMap(ValarianFactions.Entry::culturalKingdom)
                .filter(k -> isDefinedKingdom(level, k));
        ExternalSettlement.Affiliation affiliation = kingdom.isPresent()
                ? ExternalSettlement.Affiliation.MAPPED
                : ExternalSettlement.Affiliation.NONE;
        return new ExternalSettlement(
                ID, site.key(), ExternalSettlement.stableId(ID, site.key()), displayName,
                level.dimension(), center, bounds, kingdom, affiliation, kind, kindLabel, List.of(), suppress);
    }

    private boolean isDefinedKingdom(ServerLevel level, ResourceLocation kingdomId) {
        try {
            boolean defined = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(level.getServer())
                    .getKingdom(kingdomId)
                    .map(dev.otectus.mcakingdoms.api.KingdomView::defined)
                    .orElse(false);
            if (!defined && warnedUndefinedKingdoms.add(kingdomId)) {
                com.mojang.logging.LogUtils.getLogger().warn(
                        "[MCA: Kingdoms] Valarian faction mapping references undefined cultural kingdom '{}'; treating as unaffiliated",
                        kingdomId);
            }
            return defined;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static String humanize(String path) {
        String[] parts = path.replace('_', ' ').split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    @Override
    public void invalidate() {
        super.invalidate();
        discovered.clear();
        warnedUndefinedKingdoms.clear();
    }
}
