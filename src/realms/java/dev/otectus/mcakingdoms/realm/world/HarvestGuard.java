package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.townstead.KingdomsTownsteadApi;
import dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingView;
import dev.otectus.mcakingdoms.api.townstead.TownsteadCapability;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.development.DevelopmentSavedData;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.model.Society.FacilityFunction;
import dev.otectus.mcakingdoms.realm.model.Society.SiteKind;
import dev.otectus.mcakingdoms.settlement.LoadedChunks;
import dev.otectus.mcakingdoms.settlement.VillageFootprints;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Protects player builds, homes, gardens and recognized buildings from automatic settlement harvesting (SPEC-01 / LR-01).
 * Called both when a survey adds candidate positions and again immediately before any world edit is applied.
 */
public final class HarvestGuard {
    private HarvestGuard() {
    }

    public static final TagKey<Block> CONSTRUCTED = TagKey.create(
            Registries.BLOCK, new ResourceLocation(McaKingdomsApi.MOD_ID, "constructed"));

    public static final int DEFAULT_NEIGHBORHOOD_SCAN_BUDGET = 64;

    public enum Verdict {
        ALLOWED,
        PLAYER_PLACED,
        NEAR_BUILD,
        IN_BUILDING,
        NEAR_HOME,
        NOT_NATURAL,
        NOT_DESIGNATED,
        OFF
    }

    /** Per-turn context carrying cached verdicts and a bounded neighborhood scan budget. */
    public static final class TurnContext {
        final Map<Long, Verdict> cache = new HashMap<>();
        int remainingScans;
        List<TownsteadBuildingView> buildings;
        boolean buildingsLoaded;
        boolean buildingsUnreadable;

        public TurnContext(int scanBudget) {
            this.remainingScans = Math.max(0, scanBudget);
        }

        public boolean hasScanBudget() {
            return remainingScans > 0;
        }
    }

    public static Verdict check(ServerLevel level, RealmState s, SettlementView v, SiteKind kind, BlockPos p) {
        return check(level, s, v, kind, p, null);
    }

    public static Verdict check(ServerLevel level, RealmState s, SettlementView v, SiteKind kind, BlockPos p, TurnContext ctx) {
        if (kind == null || kind.takesNoBlocks()) return Verdict.ALLOWED;
        if (!LoadedChunks.ready(level, p)) return Verdict.NOT_NATURAL;
        long key = p.asLong();
        if (ctx != null) {
            Verdict cached = ctx.cache.get(key);
            if (cached != null) return cached;
        }
        Verdict verdict = evaluate(level, s, v, kind, p, ctx);
        if (ctx != null) {
            ctx.cache.put(key, verdict);
        }
        return verdict;
    }

    private static Verdict evaluate(ServerLevel level, RealmState s, SettlementView v, SiteKind kind, BlockPos p, TurnContext ctx) {
        if (kind == SiteKind.QUARRY || kind == SiteKind.MINE) {
            if (RealmConfig.get(RealmConfig.QUARRY_MODE, RealmConfig.QuarryMode.NATURAL) == RealmConfig.QuarryMode.OFF) {
                return Verdict.OFF;
            }
        } else if (kind == SiteKind.FARM) {
            if (RealmConfig.get(RealmConfig.FIELD_MODE, RealmConfig.FieldMode.VILLAGE) == RealmConfig.FieldMode.OFF) {
                return Verdict.OFF;
            }
        }

        boolean isDesignated = v != null && designated(s, v.id(), level, kind, p);

        if (nearPlayerHome(level, p, homeProtectionRadius())) return Verdict.NEAR_HOME;

        if (!(kind == SiteKind.FARM && isDesignated)) {
            PlacedBlocks placed = level.getDataStorage().get(PlacedBlocks::load, PlacedBlocks.NAME);
            if (placed != null && placed.contains(p)) return Verdict.PLAYER_PLACED;
        }

        if (kind != SiteKind.FARM && insideKnownBuilding(level, s, v, p, 2, ctx)) return Verdict.IN_BUILDING;

        if (isDesignated) return Verdict.ALLOWED;

        if (kind == SiteKind.QUARRY || kind == SiteKind.MINE) {
            if (RealmConfig.get(RealmConfig.QUARRY_MODE, RealmConfig.QuarryMode.NATURAL) == RealmConfig.QuarryMode.DESIGNATED) {
                return Verdict.NOT_DESIGNATED;
            }
        } else if (kind == SiteKind.FARM) {
            RealmConfig.FieldMode mode = RealmConfig.get(RealmConfig.FIELD_MODE, RealmConfig.FieldMode.VILLAGE);
            if (mode == RealmConfig.FieldMode.DESIGNATED) return Verdict.NOT_DESIGNATED;
            if (mode == RealmConfig.FieldMode.ALL) return Verdict.ALLOWED;
            return villageField(level, s, v, p, ctx) ? Verdict.ALLOWED : Verdict.NOT_NATURAL;
        }

        int clearance = RealmConfig.get(RealmConfig.BUILD_CLEARANCE, 6);
        if (clearance > 0) {
            if (ctx != null) {
                if (ctx.remainingScans <= 0) return Verdict.NEAR_BUILD;
                ctx.remainingScans--;
            }
            if (constructedWithin(level, p, clearance)) return Verdict.NEAR_BUILD;
        }

        if (kind == SiteKind.QUARRY && !rockColumn(level, p, 4)) return Verdict.NOT_NATURAL;
        if (kind == SiteKind.GROVE && !ProductionService.isNatural(level, p)) return Verdict.NOT_NATURAL;
        return Verdict.ALLOWED;
    }

    /** True for natural raw stone outcrops (excluding player-crafted cobbled deepslate). */
    public static boolean isQuarryRock(BlockState st) {
        return st.is(Blocks.STONE) || st.is(Blocks.ANDESITE) || st.is(Blocks.DIORITE) || st.is(Blocks.GRANITE)
                || st.is(Blocks.DEEPSLATE) || st.is(Blocks.TUFF)
                || st.is(Blocks.BLACKSTONE) || st.is(Blocks.BASALT) || st.is(Blocks.SMOOTH_BASALT)
                || st.is(Blocks.END_STONE) || st.is(Blocks.NETHERRACK)
                || st.is(BlockTags.BASE_STONE_OVERWORLD) || st.is(BlockTags.BASE_STONE_NETHER);
    }

    /** The block and the {@code depth - 1} blocks beneath it must all be natural quarry rock. */
    public static boolean rockColumn(ServerLevel level, BlockPos p, int depth) {
        for (int i = 0; i < depth; i++) {
            BlockPos below = p.below(i);
            if (level.isOutsideBuildHeight(below) || !LoadedChunks.ready(level, below)) return false;
            if (!isQuarryRock(level.getBlockState(below))) return false;
        }
        return true;
    }

    /** True if any block in {@link #CONSTRUCTED} or any block entity lies within a cube of radius {@code radius}. */
    public static boolean constructedWithin(ServerLevel level, BlockPos center, int radius) {
        if (radius <= 0) return false;
        int minY = Math.max(level.getMinBuildHeight(), center.getY() - radius);
        int maxY = Math.min(level.getMaxBuildHeight() - 1, center.getY() + radius);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = center.getX() - radius; x <= center.getX() + radius; x++) {
            for (int z = center.getZ() - radius; z <= center.getZ() + radius; z++) {
                if (!LoadedChunks.ready(level, x >> 4, z >> 4)) continue;
                for (int y = minY; y <= maxY; y++) {
                    cursor.set(x, y, z);
                    BlockState state = level.getBlockState(cursor);
                    if (state.isAir()) continue;
                    if (state.hasBlockEntity() || state.is(CONSTRUCTED)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    public static boolean designated(RealmState s, UUID settlementId, ServerLevel level, SiteKind kind, BlockPos p) {
        if (s == null || settlementId == null || s.workAreas.isEmpty()) return false;
        String dim = level.dimension().location().toString();
        for (Society.WorkArea area : s.workAreas.values()) {
            if (!settlementId.equals(area.settlement)) continue;
            if (!dim.equals(area.dimension)) continue;
            boolean kindMatches = area.kind == kind
                    || (area.kind == SiteKind.QUARRY && kind == SiteKind.MINE);
            if (!kindMatches) continue;
            BlockPos center = BlockPos.of(area.center);
            int dx = p.getX() - center.getX();
            int dz = p.getZ() - center.getZ();
            int dy = Math.abs(p.getY() - center.getY());
            if ((long) dx * dx + (long) dz * dz <= (long) area.radius * area.radius && dy <= Math.max(8, area.radius)) {
                return true;
            }
        }
        return false;
    }

    public static int homeProtectionRadius() {
        return McaKingdomsConfig.SPEC.isLoaded() ? McaKingdomsConfig.DEVELOPMENT_HOME_RADIUS.get() : 8;
    }

    /** True if {@code p} lies within {@code radius} of any recorded protected home or online player bed. */
    public static boolean nearPlayerHome(ServerLevel level, BlockPos p, int radius) {
        return nearPlayerHome(level, p, radius, null);
    }

    /** True if {@code p} lies within {@code radius} of a player home (optionally excluding {@code ignorePlayer}). */
    public static boolean nearPlayerHome(ServerLevel level, BlockPos p, int radius, UUID ignorePlayer) {
        if (radius <= 0 || level == null) return false;
        MinecraftServer server = level.getServer();
        String dim = level.dimension().location().toString();
        // 1. DevelopmentSavedData recorded homes (read-only lookup; never creates development.dat if absent).
        DevelopmentSavedData dev = server.overworld().getDataStorage().get(DevelopmentSavedData::load, DevelopmentSavedData.NAME);
        if (dev != null) {
            for (DevelopmentSavedData.Home home : dev.records().homes()) {
                if (ignorePlayer != null && ignorePlayer.equals(home.player())) continue;
                int eff = Math.max(radius, home.radius());
                if (dim.equals(home.dimension()) && home.pos().closerThan(p, eff + 0.5)) {
                    return true;
                }
            }
        }
        // 2. Online players' current respawn beds in this dimension (persisting non-null beds for offline protection).
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            BlockPos bed = player.getRespawnPosition();
            if (bed != null) {
                PlacedBlocks.syncPlayerHome(player);
            }
            if (ignorePlayer != null && ignorePlayer.equals(player.getUUID())) continue;
            if (bed != null && level.dimension().equals(player.getRespawnDimension())
                    && bed.closerThan(p, radius + 0.5)) {
                return true;
            }
        }
        // 3. Offline players' persisted respawn beds in Overworld PlacedBlocks.
        PlacedBlocks overworldPlaced = server.overworld().getDataStorage().get(PlacedBlocks::load, PlacedBlocks.NAME);
        if (overworldPlaced != null && !overworldPlaced.respawnHomes().isEmpty()) {
            for (Map.Entry<UUID, PlacedBlocks.HomePos> e : overworldPlaced.respawnHomes().entrySet()) {
                if (ignorePlayer != null && ignorePlayer.equals(e.getKey())) continue;
                if (server.getPlayerList().getPlayer(e.getKey()) != null) continue; // online player checked live above
                PlacedBlocks.HomePos home = e.getValue();
                if (dim.equals(home.dimension()) && home.pos().closerThan(p, radius + 0.5)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** True if {@code p} lies inside an MCA/Townstead building, realm facility/project, or development project (+ margin). */
    public static boolean insideKnownBuilding(ServerLevel level, RealmState s, SettlementView v, BlockPos p, int margin, TurnContext ctx) {
        String dim = level.dimension().location().toString();
        // 1. MCA / Townstead buildings via Townstead API (includes MCA fallback when Townstead is absent).
        List<TownsteadBuildingView> buildings = resolveBuildings(level, v, ctx);
        if (ctx != null && ctx.buildingsUnreadable) return true; // Fail closed if building bounds are unreadable.
        for (TownsteadBuildingView b : buildings) {
            if (p.getX() >= b.minX() - margin && p.getX() <= b.maxX() + margin
                    && p.getY() >= b.minY() - margin && p.getY() <= b.maxY() + margin
                    && p.getZ() >= b.minZ() - margin && p.getZ() <= b.maxZ() + margin) {
                return true;
            }
        }
        // 2. Realm facilities and active construction projects.
        if (s != null) {
            for (Society.Facility f : s.facilities.values()) {
                if (!dim.equals(f.dimension)) continue;
                BlockPos fp = BlockPos.of(f.pos);
                int r = 4 + margin;
                if (Math.abs(p.getX() - fp.getX()) <= r && Math.abs(p.getZ() - fp.getZ()) <= r
                        && Math.abs(p.getY() - fp.getY()) <= 5 + margin) {
                    return true;
                }
            }
            for (Society.Project proj : s.projects.values()) {
                if (proj.status == Society.ProjectStatus.CANCELLED || !dim.equals(proj.dimension)) continue;
                BlockPos op = BlockPos.of(proj.origin);
                int r = 6 + margin;
                if (Math.abs(p.getX() - op.getX()) <= r && Math.abs(p.getZ() - op.getZ()) <= r
                        && Math.abs(p.getY() - op.getY()) <= 6 + margin) {
                    return true;
                }
            }
        }
        // 3. Development projects (read-only lookup).
        DevelopmentSavedData dev = level.getServer().overworld().getDataStorage().get(DevelopmentSavedData::load, DevelopmentSavedData.NAME);
        if (dev != null) {
            for (DevelopmentSavedData.Project proj : dev.records().projects()) {
                if (!dim.equals(proj.dimension())) continue;
                for (DevelopmentSavedData.Placement pl : proj.journal()) {
                    BlockPos bp = pl.pos();
                    if (Math.abs(p.getX() - bp.getX()) <= margin
                            && Math.abs(p.getY() - bp.getY()) <= margin
                            && Math.abs(p.getZ() - bp.getZ()) <= margin) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * True if {@code p} is inside a generated village structure piece, an MCA/Townstead farm building,
     * or a realm farm facility (SPEC-01).
     */
    public static boolean villageField(ServerLevel level, RealmState s, SettlementView v, BlockPos p, TurnContext ctx) {
        String dim = level.dimension().location().toString();
        // 1. Realm FARM facility.
        if (s != null) {
            for (Society.Facility f : s.facilities.values()) {
                if (f.function != FacilityFunction.FARM || !dim.equals(f.dimension)) continue;
                BlockPos fp = BlockPos.of(f.pos);
                if (Math.abs(p.getX() - fp.getX()) <= 8 && Math.abs(p.getZ() - fp.getZ()) <= 8
                        && Math.abs(p.getY() - fp.getY()) <= 4) {
                    return true;
                }
            }
        }
        // 2. MCA or Townstead farm building.
        for (TownsteadBuildingView b : resolveBuildings(level, v, ctx)) {
            if (isFarmBuilding(b) && b.contains(p)) {
                return true;
            }
        }
        // 3. Generated village structure piece (reads only already-loaded chunks).
        return insideVillageStructurePiece(level, p);
    }

    private static boolean isFarmBuilding(TownsteadBuildingView b) {
        String family = b.family().toLowerCase(Locale.ROOT);
        String type = b.type().toLowerCase(Locale.ROOT);
        return family.contains("farm") || type.contains("farm")
                || family.contains("field") || type.contains("field")
                || family.contains("greenhouse") || type.contains("greenhouse")
                || family.contains("orchard") || type.contains("orchard")
                || family.contains("garden") || type.contains("garden");
    }

    private static boolean insideVillageStructurePiece(ServerLevel level, BlockPos p) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
        if (chunk == null) return false;
        Registry<Structure> registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
        for (Map.Entry<Structure, LongSet> entry : chunk.getAllReferences().entrySet()) {
            if (entry.getValue().isEmpty() || !VillageFootprints.village(registry, entry.getKey())) continue;
            for (long startPacked : entry.getValue()) {
                ChunkPos startChunk = new ChunkPos(startPacked);
                ChunkAccess startAccess = level.getChunkSource().getChunkNow(startChunk.x, startChunk.z);
                if (startAccess == null) {
                    startAccess = level.getChunkSource().getChunk(startChunk.x, startChunk.z, ChunkStatus.STRUCTURE_STARTS, false);
                }
                if (startAccess == null) continue;
                StructureStart start = startAccess.getStartForStructure(entry.getKey());
                if (start == null || !start.isValid() || !start.getBoundingBox().isInside(p)) continue;
                for (StructurePiece piece : start.getPieces()) {
                    if (piece.getBoundingBox().isInside(p)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static List<TownsteadBuildingView> resolveBuildings(ServerLevel level, SettlementView v, TurnContext ctx) {
        if (v == null) return List.of();
        if (ctx != null && ctx.buildingsLoaded) return ctx.buildings;
        List<TownsteadBuildingView> out = List.of();
        boolean unreadable = false;
        try {
            var townstead = KingdomsTownsteadApi.get(level.getServer());
            if (townstead.capabilities().contains(TownsteadCapability.READ_BUILDING)) {
                out = new ArrayList<>(townstead.buildings(level, v.id()).stream().limit(256).toList());
            }
        } catch (RuntimeException | LinkageError unavailable) {
            unreadable = true;
        }
        if (ctx != null) {
            ctx.buildingsLoaded = true;
            ctx.buildings = out;
            ctx.buildingsUnreadable = unreadable;
        }
        return out;
    }
}
