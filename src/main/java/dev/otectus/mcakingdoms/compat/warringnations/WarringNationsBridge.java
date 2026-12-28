package dev.otectus.mcakingdoms.compat.warringnations;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalApi;
import dev.otectus.mcakingdoms.api.external.ExternalPoliticalContext.*;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Optional, strictly read-only NeoForge 1.21.1 bridge to Warring Nations' documented public Java API
 * ({@code dev.tacyeet.warringnations.api.WnApi}, {@code WarringNationsAPI}, {@code NationView},
 * {@code ClaimView}, {@code ActiveWarView}, and {@code WnEvents}).
 *
 * <p>Zero hard dependency, zero bundled jars, zero internal class access, and zero mutations:
 * Warring Nations and FTB Teams/Chunks retain sole ownership of nations, claims, diplomacy, and wars.
 * Overlaps against MCA settlements are surfaced strictly as read-only association evidence
 * ({@link OverlapKind#UNCLAIMED}, {@link OverlapKind#SINGLE_FULL}, {@link OverlapKind#SINGLE_PARTIAL},
 * {@link OverlapKind#CONTESTED}, or {@link OverlapKind#UNAVAILABLE}) without annexing settlements,
 * altering cultural homelands, touching resident identity, or duplicating wars/claims/taxes.
 */
public final class WarringNationsBridge {
    public static final String MOD_ID = "warringnations";
    public static final String TESTED_VERSION = "4.0.0";
    private static final String API_ROOT = "dev.tacyeet.warringnations.api.";
    private static final int REFRESH_TICKS = 200;
    private static final int MAX_NATIONS = 512;
    private static final int MAX_CLAIMS_TOTAL = 32_768;
    private static final long MAX_DIRECT_FOOTPRINT_CHUNKS = 4_096L;
    private static final Logger LOGGER = LogUtils.getLogger();

    /** Immutable per-server cached snapshot of Warring Nations read-only state. */
    public record Snapshot(
            ProviderAvailability status,
            String version,
            Map<UUID, NationSummary> nationsById,
            Map<String, Map<Long, UUID>> chunkOwnerByDim,
            Map<UUID, Map<UUID, String>> relationsByNation,
            List<ActiveWarSummary> activeWars,
            long readAtTick,
            long eventGeneration,
            String diagnostic) {
        public Snapshot {
            status = status == null ? ProviderAvailability.FAILED : status;
            version = version == null ? "" : version;
            nationsById = nationsById == null ? Map.of() : Map.copyOf(nationsById);
            chunkOwnerByDim = chunkOwnerByDim == null ? Map.of() : chunkOwnerByDim;
            relationsByNation = relationsByNation == null ? Map.of() : relationsByNation;
            activeWars = activeWars == null ? List.of() : List.copyOf(activeWars);
            diagnostic = diagnostic == null ? "" : diagnostic;
        }

        public static Snapshot unavailable(ProviderAvailability status, String version, String diagnostic) {
            return new Snapshot(status, version, Map.of(), Map.of(), Map.of(), List.of(), 0L, 0L, diagnostic);
        }
    }

    private record Handles(
            String version,
            Method wnApiGet,
            Method allNations,
            Method claimsOf,
            Method relationsOf,
            Method activeWars,
            Method nationId,
            Method nationName,
            Method nationTag,
            Method nationColor,
            Method nationLeader,
            Method nationMembers,
            Method nationClaimCount,
            Method nationAtWar,
            Method nationTierName,
            Method nationCapitalName,
            Method claimDim,
            Method claimChunkX,
            Method claimChunkZ,
            Method warId,
            Method warAttacker,
            Method warAttackerName,
            Method warDefender,
            Method warDefenderName,
            Method warPhase,
            Method warAttackerScore,
            Method warDefenderScore) { }

    private static volatile boolean probed;
    private static volatile Handles handles;
    private static volatile ProviderInfo probeInfo = new ProviderInfo(MOD_ID, ProviderAvailability.ABSENT, "", "Warring Nations is not installed.");
    private static volatile boolean eventsSubscribed;
    private static final AtomicLong EVENT_GENERATION = new AtomicLong(1L);
    private static final Map<MinecraftServer, Snapshot> SERVER_CACHE = new WeakHashMap<>();

    /** Test seam for deterministic unit and GameTest verification without Warring Nations installed. */
    public static volatile Function<MinecraftServer, Snapshot> testSnapshotSource;

    private WarringNationsBridge() {
    }

    public static boolean installed() {
        return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
    }

    public static synchronized void setup() {
        ExternalPoliticalApi.setBackend(new ExternalPoliticalApi.Backend() {
            @Override public ProviderInfo status(MinecraftServer server) { return WarringNationsBridge.status(server); }
            @Override public List<NationSummary> nations(MinecraftServer server) { return WarringNationsBridge.nations(server); }
            @Override public List<ActiveWarSummary> activeWars(MinecraftServer server) { return WarringNationsBridge.activeWars(server); }
            @Override public TerritoryOverlap overlapForSettlement(MinecraftServer server, SettlementView settlement) {
                return WarringNationsBridge.overlapForSettlement(server, settlement);
            }
        });
        ensureProbed();
    }

    public static synchronized void clear(MinecraftServer server) {
        if (server != null) SERVER_CACHE.remove(server);
    }

    public static synchronized void invalidateAll() {
        EVENT_GENERATION.incrementAndGet();
        SERVER_CACHE.clear();
    }

    /** Resets probe state (for tests only). */
    public static synchronized void resetForTests() {
        testSnapshotSource = null;
        SERVER_CACHE.clear();
        probed = false;
        handles = null;
        probeInfo = new ProviderInfo(MOD_ID, ProviderAvailability.ABSENT, "", "Warring Nations is not installed.");
    }

    /** Verifies reflection descriptors against an explicit class loader (used by contract unit tests without ModList). */
    public static ProviderInfo probeClassLoader(ClassLoader cl, String version) {
        try {
            bindHandles(cl, version, false);
            String note = TESTED_VERSION.equals(version)
                    ? "read-only public API bound (event-invalidated cache)"
                    : "read-only public API bound (tested with " + TESTED_VERSION + ")";
            return new ProviderInfo(MOD_ID, ProviderAvailability.READY, version == null ? "" : version, note);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            String msg = "Public API probe failed: " + failure.getClass().getSimpleName()
                    + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
            return new ProviderInfo(MOD_ID, ProviderAvailability.UNSUPPORTED, version == null ? "" : version, msg);
        }
    }

    private static Handles bindHandles(ClassLoader cl, String version, boolean subscribe) throws ReflectiveOperationException {
        Class<?> wnApi = Class.forName(API_ROOT + "WnApi", false, cl);
        Class<?> api = Class.forName(API_ROOT + "WarringNationsAPI", false, cl);
        Class<?> nation = Class.forName(API_ROOT + "NationView", false, cl);
        Class<?> claim = Class.forName(API_ROOT + "ClaimView", false, cl);
        Class<?> war = Class.forName(API_ROOT + "ActiveWarView", false, cl);

        Handles bound = new Handles(
                version,
                wnApi.getMethod("get"),
                api.getMethod("allNations"),
                api.getMethod("claimsOf", UUID.class),
                api.getMethod("relationsOf", UUID.class),
                api.getMethod("activeWars"),
                nation.getMethod("id"),
                nation.getMethod("name"),
                nation.getMethod("tag"),
                nation.getMethod("color"),
                nation.getMethod("leader"),
                nation.getMethod("memberIds"),
                nation.getMethod("claimCount"),
                nation.getMethod("atWar"),
                nation.getMethod("tierName"),
                nation.getMethod("capitalName"),
                claim.getMethod("dimension"),
                claim.getMethod("chunkX"),
                claim.getMethod("chunkZ"),
                war.getMethod("warId"),
                war.getMethod("attacker"),
                war.getMethod("attackerName"),
                war.getMethod("defender"),
                war.getMethod("defenderName"),
                war.getMethod("phase"),
                war.getMethod("attackerScore"),
                war.getMethod("defenderScore"));
        if (subscribe) subscribeEvents(cl);
        return bound;
    }

    private static void ensureProbed() {
        if (probed) return;
        probed = true;
        if (!installed()) {
            probeInfo = new ProviderInfo(MOD_ID, ProviderAvailability.ABSENT, "", "Warring Nations is not installed.");
            return;
        }
        String version = ModList.get().getModContainerById(MOD_ID)
                .map(c -> c.getModInfo().getVersion().toString()).orElse("?");
        try {
            handles = bindHandles(WarringNationsBridge.class.getClassLoader(), version, true);
            String note = version.equals(TESTED_VERSION)
                    ? "read-only public API bound (event-invalidated cache)"
                    : "read-only public API bound (tested with " + TESTED_VERSION + ")";
            probeInfo = new ProviderInfo(MOD_ID, ProviderAvailability.READY, version, note);
            LOGGER.info("[MCA: Kingdoms] Warring Nations {} bound (read-only public API; zero mutations)", version);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            handles = null;
            String msg = "Public API probe failed: " + failure.getClass().getSimpleName()
                    + (failure.getMessage() == null ? "" : ": " + failure.getMessage());
            probeInfo = new ProviderInfo(MOD_ID, ProviderAvailability.UNSUPPORTED, version, msg);
            LOGGER.warn("[MCA: Kingdoms] Warring Nations {} could not be bound cleanly; bridge stays inactive: {}", version, msg);
        }
    }

    private static void subscribeEvents(ClassLoader cl) {
        if (eventsSubscribed) return;
        try {
            Class<?> wnEvents = Class.forName(API_ROOT + "WnEvents", false, cl);
            Method subscribe = wnEvents.getMethod("subscribe", Class.class, Consumer.class);
            Consumer<Object> bump = ignored -> EVENT_GENERATION.incrementAndGet();
            for (String eventName : List.of(
                    "ClaimChanged", "NationCreated", "NationDisbanded", "NationRenamed",
                    "RelationChanged", "DiplomaticActionEvent",
                    "WarStarted", "WarPhaseChanged", "WarScoreChanged", "WarResolved", "WarEnded",
                    "MemberJoined", "MemberLeft")) {
                try {
                    Class<?> evClass = Class.forName(API_ROOT + "WnEvents$" + eventName, false, cl);
                    subscribe.invoke(null, evClass, bump);
                } catch (ClassNotFoundException ignored) {
                    // Optional event subtype on other versions; polling fallback still bounds staleness.
                }
            }
            eventsSubscribed = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            // Bounded polling fallback handles invalidation if event registration is absent.
        }
    }

    public static ProviderInfo status(MinecraftServer server) {
        if (testSnapshotSource != null) {
            Snapshot s = snapshot(server);
            return new ProviderInfo(MOD_ID, s.status(), s.version(), s.diagnostic());
        }
        ensureProbed();
        if (!Compat.on(Compat.WARRING_NATIONS, true) && installed()) {
            return new ProviderInfo(MOD_ID, ProviderAvailability.DISABLED, probeInfo.version(), "turned off by compat.enableWarringNationsCompat");
        }
        if (server != null && probeInfo.ready()) {
            Snapshot s = snapshot(server);
            return new ProviderInfo(MOD_ID, s.status(), s.version(), s.diagnostic());
        }
        return probeInfo;
    }

    public static Snapshot snapshot(MinecraftServer server) {
        if (server != null && !server.isSameThread()) {
            synchronized (SERVER_CACHE) {
                Snapshot cached = SERVER_CACHE.get(server);
                return cached != null ? cached : Snapshot.unavailable(ProviderAvailability.STALE, probeInfo.version(), "awaiting server-thread snapshot");
            }
        }
        if (testSnapshotSource != null) {
            Snapshot injected = testSnapshotSource.apply(server);
            return injected == null ? Snapshot.unavailable(ProviderAvailability.FAILED, "", "test snapshot null") : injected;
        }
        ensureProbed();
        if (!installed()) {
            return Snapshot.unavailable(ProviderAvailability.ABSENT, "", "Warring Nations is not installed.");
        }
        if (!Compat.on(Compat.WARRING_NATIONS, true)) {
            return Snapshot.unavailable(ProviderAvailability.DISABLED, probeInfo.version(), "turned off by compat.enableWarringNationsCompat");
        }
        Handles h = handles;
        if (h == null) {
            return Snapshot.unavailable(probeInfo.availability(), probeInfo.version(), probeInfo.diagnostic());
        }
        long tick = server == null ? 0L : server.getTickCount();
        long gen = EVENT_GENERATION.get();
        synchronized (SERVER_CACHE) {
            Snapshot existing = server == null ? null : SERVER_CACHE.get(server);
            if (existing != null && existing.status() == ProviderAvailability.READY
                    && existing.eventGeneration() == gen
                    && tick >= existing.readAtTick()
                    && (tick - existing.readAtTick()) < REFRESH_TICKS) {
                return existing;
            }
            Snapshot fresh = readLive(h, tick, gen);
            if (server != null) {
                if (fresh.status() == ProviderAvailability.READY) {
                    SERVER_CACHE.put(server, fresh);
                } else {
                    // Fail closed: never promote stale cache into fresh authority/evidence; report STALE/FAILED explicitly.
                    SERVER_CACHE.put(server, fresh);
                }
            }
            return fresh;
        }
    }

    @SuppressWarnings("unchecked")
    private static Snapshot readLive(Handles h, long tick, long gen) {
        try {
            Object optRaw = h.wnApiGet().invoke(null);
            if (!(optRaw instanceof Optional<?> opt) || opt.isEmpty()) {
                return Snapshot.unavailable(ProviderAvailability.STALE, h.version(), "Warring Nations API instance not active yet (server starting or world unloaded).");
            }
            Object api = opt.get();
            Object nationsRaw = h.allNations().invoke(api);
            if (!(nationsRaw instanceof Collection<?> rawNations)) {
                return Snapshot.unavailable(ProviderAvailability.FAILED, h.version(), "WarringNationsAPI.allNations() returned non-collection.");
            }
            Map<UUID, NationSummary> nationsById = new LinkedHashMap<>();
            Map<String, Map<Long, UUID>> claimsByDim = new HashMap<>();
            Map<UUID, Map<UUID, String>> relByNation = new HashMap<>();
            int totalClaimsIndexed = 0;
            boolean overflow = false;

            for (Object nv : rawNations) {
                if (nv == null) continue;
                if (nationsById.size() >= MAX_NATIONS) {
                    overflow = true;
                    break;
                }
                UUID id = (UUID) h.nationId().invoke(nv);
                if (id == null) continue;
                String name = Objects.toString(h.nationName().invoke(nv), "");
                String tag = Objects.toString(h.nationTag().invoke(nv), "");
                int color = ((Number) h.nationColor().invoke(nv)).intValue();
                UUID leader = (UUID) h.nationLeader().invoke(nv);
                Collection<?> members = (Collection<?>) h.nationMembers().invoke(nv);
                int claimCount = ((Number) h.nationClaimCount().invoke(nv)).intValue();
                boolean atWar = Boolean.TRUE.equals(h.nationAtWar().invoke(nv));
                String tierName = Objects.toString(h.nationTierName().invoke(nv), "");
                String capitalName = Objects.toString(h.nationCapitalName().invoke(nv), "");

                nationsById.put(id, new NationSummary(MOD_ID, id, name, tag, color, leader,
                        members == null ? 0 : members.size(), claimCount, atWar, tierName, capitalName));

                Object claimsRaw = h.claimsOf().invoke(api, id);
                if (claimsRaw instanceof Collection<?> rawClaims) {
                    for (Object cv : rawClaims) {
                        if (cv == null) continue;
                        if (totalClaimsIndexed >= MAX_CLAIMS_TOTAL) {
                            overflow = true;
                            break;
                        }
                        String dim = Objects.toString(h.claimDim().invoke(cv), "");
                        int cx = ((Number) h.claimChunkX().invoke(cv)).intValue();
                        int cz = ((Number) h.claimChunkZ().invoke(cv)).intValue();
                        if (!dim.isBlank()) {
                            claimsByDim.computeIfAbsent(dim, ignored -> new HashMap<>())
                                    .put(ChunkPos.asLong(cx, cz), id);
                            totalClaimsIndexed++;
                        }
                    }
                }

                Object relRaw = h.relationsOf().invoke(api, id);
                if (relRaw instanceof Map<?, ?> rawRel && !rawRel.isEmpty()) {
                    Map<UUID, String> copied = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> re : rawRel.entrySet()) {
                        if (re.getKey() instanceof UUID otherId && re.getValue() != null) {
                            copied.put(otherId, re.getValue().toString());
                        }
                    }
                    relByNation.put(id, Map.copyOf(copied));
                }
            }

            List<ActiveWarSummary> wars = new ArrayList<>();
            Object warsRaw = h.activeWars().invoke(api);
            if (warsRaw instanceof Collection<?> rawWars) {
                for (Object wv : rawWars) {
                    if (wv == null) continue;
                    UUID warId = (UUID) h.warId().invoke(wv);
                    UUID att = (UUID) h.warAttacker().invoke(wv);
                    UUID def = (UUID) h.warDefender().invoke(wv);
                    if (warId == null || att == null || def == null) continue;
                    wars.add(new ActiveWarSummary(
                            warId, att, Objects.toString(h.warAttackerName().invoke(wv), ""),
                            def, Objects.toString(h.warDefenderName().invoke(wv), ""),
                            Objects.toString(h.warPhase().invoke(wv), ""),
                            ((Number) h.warAttackerScore().invoke(wv)).intValue(),
                            ((Number) h.warDefenderScore().invoke(wv)).intValue()));
                }
            }

            Map<String, Map<Long, UUID>> frozenDims = new HashMap<>();
            claimsByDim.forEach((k, v) -> frozenDims.put(k, Map.copyOf(v)));
            String diag = overflow ? "read-only snapshot bounded at limit (" + nationsById.size() + " nations, " + totalClaimsIndexed + " claims)" : "";
            return new Snapshot(ProviderAvailability.READY, h.version(), nationsById, Map.copyOf(frozenDims),
                    Map.copyOf(relByNation), wars, tick, gen, diag);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return Snapshot.unavailable(ProviderAvailability.FAILED, h.version(),
                    "Warring Nations read failed: " + failure.getClass().getSimpleName()
                            + (failure.getMessage() == null ? "" : ": " + failure.getMessage()));
        }
    }

    public static List<NationSummary> nations(MinecraftServer server) {
        Snapshot snap = snapshot(server);
        if (snap.status() != ProviderAvailability.READY) return List.of();
        return snap.nationsById().values().stream()
                .sorted(Comparator.comparing(NationSummary::name, String.CASE_INSENSITIVE_ORDER).thenComparing(NationSummary::nationId))
                .toList();
    }

    public static List<ActiveWarSummary> activeWars(MinecraftServer server) {
        Snapshot snap = snapshot(server);
        if (snap.status() != ProviderAvailability.READY) return List.of();
        return snap.activeWars();
    }

    /**
     * Correlates an MCA: Kingdoms settlement's chunk footprint against verified Warring Nations claim geography
     * without loading chunks or mutating either mod's state.
     */
    public static TerritoryOverlap overlapForSettlement(MinecraftServer server, SettlementView settlement) {
        if (settlement == null) {
            return TerritoryOverlap.unavailable(MOD_ID, ProviderAvailability.FAILED, "settlement missing");
        }
        Snapshot snap = snapshot(server);
        if (snap.status() != ProviderAvailability.READY) {
            return TerritoryOverlap.unavailable(MOD_ID, snap.status(), snap.diagnostic());
        }
        return correlate(snap, settlement.dimension().location().toString(), settlement.bounds());
    }

    /** Pure deterministic overlap correlation for both live server use and unit tests. */
    public static TerritoryOverlap correlate(Snapshot snap, String dimensionId, SettlementBounds bounds) {
        if (snap == null || snap.status() != ProviderAvailability.READY) {
            return TerritoryOverlap.unavailable(MOD_ID,
                    snap == null ? ProviderAvailability.FAILED : snap.status(),
                    snap == null ? "no snapshot" : snap.diagnostic());
        }
        int minCx = bounds.minX() >> 4;
        int maxCx = bounds.maxX() >> 4;
        int minCz = bounds.minZ() >> 4;
        int maxCz = bounds.maxZ() >> 4;
        long width = (long) maxCx - (long) minCx + 1L;
        long height = (long) maxCz - (long) minCz + 1L;
        if (width <= 0L || height <= 0L) {
            return new TerritoryOverlap(MOD_ID, ProviderAvailability.READY, OverlapKind.UNCLAIMED,
                    List.of(), Map.of(), 0, Map.of(), List.of(), snap.readAtTick(), snap.diagnostic());
        }
        long fullChunksLong = width > (Long.MAX_VALUE / height) ? Long.MAX_VALUE : width * height;
        int totalChunks = (int) Math.min(Integer.MAX_VALUE, fullChunksLong);
        Map<Long, UUID> dimClaims = snap.chunkOwnerByDim().getOrDefault(dimensionId, Map.of());

        Map<UUID, Integer> counts = new LinkedHashMap<>();
        if (!dimClaims.isEmpty()) {
            if (fullChunksLong <= MAX_DIRECT_FOOTPRINT_CHUNKS && fullChunksLong <= (long) dimClaims.size() * 4L) {
                for (int cx = minCx; cx <= maxCx; cx++) {
                    for (int cz = minCz; cz <= maxCz; cz++) {
                        UUID owner = dimClaims.get(ChunkPos.asLong(cx, cz));
                        if (owner != null && snap.nationsById().containsKey(owner)) {
                            counts.merge(owner, 1, Integer::sum);
                        }
                    }
                }
            } else {
                for (Map.Entry<Long, UUID> entry : dimClaims.entrySet()) {
                    UUID owner = entry.getValue();
                    if (owner == null || !snap.nationsById().containsKey(owner)) continue;
                    long packed = entry.getKey();
                    int cx = ChunkPos.getX(packed);
                    int cz = ChunkPos.getZ(packed);
                    if (cx >= minCx && cx <= maxCx && cz >= minCz && cz <= maxCz) {
                        counts.merge(owner, 1, Integer::sum);
                    }
                }
            }
        }
        if (counts.isEmpty()) {
            return new TerritoryOverlap(MOD_ID, ProviderAvailability.READY, OverlapKind.UNCLAIMED,
                    List.of(), Map.of(), totalChunks, Map.of(), List.of(), snap.readAtTick(), snap.diagnostic());
        }
        List<NationSummary> nations = counts.keySet().stream()
                .map(snap.nationsById()::get)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt((NationSummary n) -> counts.getOrDefault(n.nationId(), 0)).reversed()
                        .thenComparing(NationSummary::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
        Set<UUID> overlappingIds = counts.keySet();
        OverlapKind kind;
        if (nations.size() > 1) {
            kind = OverlapKind.CONTESTED;
        } else {
            int claimed = counts.getOrDefault(nations.get(0).nationId(), 0);
            kind = claimed >= totalChunks ? OverlapKind.SINGLE_FULL : OverlapKind.SINGLE_PARTIAL;
        }
        Map<UUID, String> relations = nations.size() == 1
                ? snap.relationsByNation().getOrDefault(nations.get(0).nationId(), Map.of())
                : Map.of();
        List<ActiveWarSummary> relevantWars = snap.activeWars().stream()
                .filter(w -> overlappingIds.contains(w.attackerId()) || overlappingIds.contains(w.defenderId()))
                .toList();
        return new TerritoryOverlap(MOD_ID, ProviderAvailability.READY, kind,
                nations, counts, totalChunks, relations, relevantWars, snap.readAtTick(), snap.diagnostic());
    }
}
