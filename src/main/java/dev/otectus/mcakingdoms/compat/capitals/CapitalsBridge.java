package dev.otectus.mcakingdoms.compat.capitals;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.ModList;

import java.lang.reflect.Method;
import java.util.*;

/**
 * A read-only, capability-checked view of MCA Capitals (C1). Capitals publishes no API for other mods, so this reads
 * the public accessors of its capital records by name, after checking that every one it needs exists with the expected
 * type; anything else makes the bridge {@link Availability#UNSUPPORTED} with the reason, never an error. It never
 * writes: Capitals has no public operation to delegate to (docs/COMPATIBILITY.md), so every crown action of
 * a kingdom Capitals governs stays with Capitals. Nothing of Capitals is loaded unless the mod is installed.
 */
public final class CapitalsBridge {
    public static final String MOD_ID = "mcacapitals";
    /** The Capitals builds this bridge was tested against: 1.1.1 is the last for MCA 7.6.x; 1.3.5-1.3.7 target MCA 7.7.x. */
    public static final Set<String> TESTED_VERSIONS = Set.of("1.1.1", "1.3.5", "1.3.6", "1.3.7");
    /** The newest tested build, named in diagnostics. */
    public static final String TESTED_VERSION = "1.3.7";
    private static final String ROOT = "com.majesttyx.mcacapitals.";
    public static final int LIMIT = 256;
    private static final int KNOWN_PLAYER_CACHE_LIMIT = 4096;
    private static final long ERROR_LOG_INTERVAL_TICKS = 1200L;

    public enum Availability { ABSENT, AVAILABLE, UNSUPPORTED }

    /**
     * Distinct outcome of reading MCA Capitals records so absence, legitimately empty worlds, truncated overflows,
     * runtime read failures, and unsupported versions are never conflated.
     */
    public enum ReadStatus {
        /** Verified complete read with at least one capital record. */
        OK,
        /** Verified complete read with zero capital records. */
        EMPTY,
        /** Read succeeded but exceeded {@value #LIMIT} records; omitted records must never be treated as nonexistent. */
        TRUNCATED,
        /** Reflective/runtime read failed; last-known locks must remain fail-closed. */
        FAILED,
        /** Installed Capitals build failed capability probing. */
        UNSUPPORTED,
        /** MCA Capitals is not installed. */
        ABSENT;

        public boolean trustworthy() {
            return this == OK || this == EMPTY;
        }

        public boolean failedOrIncomplete() {
            return this == TRUNCATED || this == FAILED || this == UNSUPPORTED;
        }
    }

    /** Typed verified snapshot of Capitals' live state at a specific server tick. */
    public record Snapshot(ReadStatus status, List<CapitalView> capitals, int totalCount, long readAtTick, String diagnostic) {
        public Snapshot {
            status = status == null ? ReadStatus.FAILED : status;
            capitals = capitals == null ? List.of() : List.copyOf(capitals);
            totalCount = Math.max(totalCount, capitals.size());
            diagnostic = diagnostic == null ? "" : diagnostic;
        }

        public boolean trustworthy() { return status.trustworthy(); }
        public boolean truncated() { return status == ReadStatus.TRUNCATED; }
        public boolean failedOrIncomplete() { return status.failedOrIncomplete(); }
        public int omittedCount() { return Math.max(0, totalCount - capitals.size()); }
    }

    /** What the installed Capitals offers: its version, the readable facets, and why it is unsupported when it is. */
    public record Capabilities(Availability availability, String version, boolean tested, Set<String> facets, String diagnostic) {
        public Capabilities { facets = Set.copyOf(facets); }
        public boolean readable() { return availability == Availability.AVAILABLE; }
    }

    /** One capital as Capitals records it, reduced to the facts Kingdoms may show, synchronize, or map. */
    public record CapitalView(UUID id, ResourceLocation dimension, int villageId, String state, UUID sovereign, boolean playerSovereign,
                              UUID playerSovereignId, String playerSovereignName, UUID consort, UUID heir, List<UUID> succession,
                              Set<UUID> dukes, Set<UUID> lords, Set<UUID> knights, boolean mourning, boolean monarchyRejected,
                              UUID hand, UUID commander, UUID masterOfLaws, UUID herald, UUID grandMaester) {
        public CapitalView {
            Objects.requireNonNull(id);
            Objects.requireNonNull(dimension);
            state = state == null ? "" : state;
            playerSovereignName = playerSovereignName == null ? "" : playerSovereignName;
            succession = List.copyOf(succession.subList(0, Math.min(succession.size(), 16)));
            dukes = Set.copyOf(dukes);
            lords = Set.copyOf(lords);
            knights = Set.copyOf(knights);
        }

        /** Backward-compatible constructor for tests and callers without extended court fields. */
        public CapitalView(UUID id, ResourceLocation dimension, int villageId, String state, UUID sovereign, boolean playerSovereign,
                           UUID consort, UUID heir, List<UUID> succession, Set<UUID> dukes, Set<UUID> lords, Set<UUID> knights,
                           boolean mourning, boolean monarchyRejected) {
            this(id, dimension, villageId, state, sovereign, playerSovereign,
                    playerSovereign ? sovereign : null, "", consort, heir, succession, dukes, lords, knights,
                    mourning, monarchyRejected, null, null, null, null, null);
        }

        /** A capital that has a crown to govern: founded or active, and not one whose people refused the monarchy. */
        public boolean governing() {
            return !monarchyRejected && (state.equals("FOUNDED") || state.equals("ACTIVE"));
        }

        /** Canonical sovereign UUID, preferring {@code playerSovereignId} when Capitals marks a player sovereign or {@code sovereign} is unset. */
        public UUID effectiveSovereignId() {
            if (playerSovereign && playerSovereignId != null) return playerSovereignId;
            if (sovereign != null) return sovereign;
            return playerSovereignId;
        }

        /** True when the effective sovereign is a player (even if Capitals' {@code isPlayerSovereign} flag drifted). */
        public boolean effectivePlayerSovereign() {
            UUID eff = effectiveSovereignId();
            if (eff == null) return false;
            return playerSovereign || (playerSovereignId != null && playerSovereignId.equals(eff));
        }

        /** Server-aware player sovereign check matching Capitals' own {@code CapitalPlayerAuthorityResolver}. */
        public boolean effectivePlayerSovereign(MinecraftServer server) {
            if (effectivePlayerSovereign()) return true;
            UUID eff = effectiveSovereignId();
            return eff != null && isKnownPlayer(server, eff);
        }

        /** Best player-readable display name for this capital's sovereign without leaking raw UUIDs or force-loading chunks. */
        public String sovereignName(MinecraftServer server) {
            UUID eff = effectiveSovereignId();
            if (eff == null) return "";
            if (effectivePlayerSovereign(server)) {
                if (server != null) {
                    var online = server.getPlayerList().getPlayer(eff);
                    if (online != null) return online.getGameProfile().getName();
                }
                if (!playerSovereignName.isBlank()) return playerSovereignName;
                if (server != null && server.getProfileCache() != null) {
                    var cached = server.getProfileCache().get(eff);
                    if (cached.isPresent() && cached.get().getName() != null && !cached.get().getName().isBlank()) {
                        return cached.get().getName();
                    }
                }
                return server == null ? eff.toString().substring(0, 8)
                        : dev.otectus.mcakingdoms.interaction.Names.player(server, eff);
            }
            if (server != null) {
                for (var level : server.getAllLevels()) {
                    var entity = level.getEntity(eff);
                    if (entity != null) return entity.getName().getString();
                }
                var familyName = dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.name(server, eff);
                if (familyName.isPresent() && !familyName.get().isBlank()) return familyName.get();
                return "an absent villager";
            }
            return eff.toString().substring(0, 8);
        }

        /** Lightweight fingerprint for detecting sovereign/state changes across ticks without disk writes. */
        public String syncFingerprint() {
            return id + "|" + dimension + "|" + villageId + "|" + state + "|" + monarchyRejected + "|"
                    + effectiveSovereignId() + "|" + effectivePlayerSovereign() + "|" + playerSovereignName + "|"
                    + heir + "|" + mourning + "|" + hand + "|" + commander;
        }
    }

    private static final String DIMENSION = "getVillageDimensionId";
    private static final List<String> REQUIRED_ACCESSORS = List.of("getCapitalId", "getVillageId", "getState", "getSovereign",
            "isPlayerSovereign", "getConsort", "getHeir", "getRoyalSuccessionOrder", "getDukes", "getLords", "getKnights", "isMourningActive", "isMonarchyRejected");
    private static final Map<String, Class<?>> OPTIONAL_ACCESSORS = Map.ofEntries(
            Map.entry(DIMENSION, String.class),
            Map.entry("getPlayerSovereignId", UUID.class),
            Map.entry("getPlayerSovereignName", String.class),
            Map.entry("getHand", UUID.class),
            Map.entry("getCommander", UUID.class),
            Map.entry("getMasterOfLaws", UUID.class),
            Map.entry("getHerald", UUID.class),
            Map.entry("getGrandMaester", UUID.class)
    );
    private static volatile Capabilities probed;
    /** Test seam: a fixed list of capitals instead of reading Capitals (GameTests run without it). */
    public static volatile java.util.function.Function<MinecraftServer, List<CapitalView>> testSource;
    /** Test seam: a full typed snapshot (for simulating FAILED, TRUNCATED, UNSUPPORTED, or overflow states). */
    public static volatile java.util.function.Function<MinecraftServer, Snapshot> testSnapshotSource;
    private static volatile Method snapshotMethod;
    private static volatile Map<String, Method> accessors = Map.of();

    /** Per-server bounded cache of playerdata existence checks to eliminate hot-path disk I/O across worlds. */
    private static final Map<MinecraftServer, Map<UUID, Boolean>> KNOWN_PLAYER_CACHE = new WeakHashMap<>();
    private static final Map<MinecraftServer, Long> LAST_ERROR_LOG_TICK = new WeakHashMap<>();

    private CapitalsBridge() {
    }

    public static boolean installed() {
        return ModList.get() != null && ModList.get().isLoaded(MOD_ID);
    }

    /** Clears server-scoped caches on server stop so different worlds never share authority cache state. */
    public static synchronized void clear(MinecraftServer server) {
        if (server == null) return;
        KNOWN_PLAYER_CACHE.remove(server);
        LAST_ERROR_LOG_TICK.remove(server);
    }

    /** Records a player as known on this server (called on player login so offline-cache misses update immediately). */
    public static synchronized void markKnownPlayer(MinecraftServer server, UUID playerId) {
        if (server == null || playerId == null) return;
        Map<UUID, Boolean> cache = KNOWN_PLAYER_CACHE.computeIfAbsent(server, s -> new LinkedHashMap<>());
        if (cache.size() >= KNOWN_PLAYER_CACHE_LIMIT) cache.clear();
        cache.put(playerId, Boolean.TRUE);
    }

    /** The probe result, computed once per run: Capitals cannot be added or removed without a restart. */
    public static Capabilities capabilities() {
        Capabilities known = probed;
        if (known != null) return known;
        synchronized (CapitalsBridge.class) {
            if (probed == null) probed = probe();
            return probed;
        }
    }

    private static Capabilities probe() {
        if (!installed()) return new Capabilities(Availability.ABSENT, "", false, Set.of(), "");
        String version = ModList.get().getModContainerById(MOD_ID).map(c -> c.getModInfo().getVersion().toString()).orElse("?");
        try {
            Class<?> manager = Class.forName(ROOT + "capital.CapitalManager", false, CapitalsBridge.class.getClassLoader());
            Class<?> record = Class.forName(ROOT + "capital.CapitalRecord", false, CapitalsBridge.class.getClassLoader());
            Method all = manager.getMethod("getAllCapitalsSnapshot");
            if (!Map.class.isAssignableFrom(all.getReturnType()) || !java.lang.reflect.Modifier.isStatic(all.getModifiers()))
                return unsupported(version, "CapitalManager.getAllCapitalsSnapshot() is not a static map");
            Map<String, Method> found = new LinkedHashMap<>();
            for (String name : REQUIRED_ACCESSORS) {
                Method method = record.getMethod(name);
                Class<?> type = method.getReturnType();
                boolean expected = switch (name) {
                    case "getCapitalId", "getSovereign", "getConsort", "getHeir" -> type == UUID.class;
                    case "getVillageId" -> type == Integer.class || type == int.class;
                    case "getState" -> type.isEnum();
                    case "getRoyalSuccessionOrder" -> List.class.isAssignableFrom(type);
                    case "getDukes", "getLords", "getKnights" -> Set.class.isAssignableFrom(type);
                    default -> type == boolean.class;
                };
                if (!expected) return unsupported(version, "CapitalRecord." + name + " returns " + type.getSimpleName());
                found.put(name, method);
            }
            for (var opt : OPTIONAL_ACCESSORS.entrySet()) {
                try {
                    Method m = record.getMethod(opt.getKey());
                    if (m.getReturnType() == opt.getValue()) {
                        found.put(opt.getKey(), m);
                    }
                } catch (NoSuchMethodException olderBuild) {
                    // Older Capitals builds (e.g. 1.1.1) may omit newer optional fields cleanly.
                }
            }
            boolean dimensions = found.containsKey(DIMENSION);
            snapshotMethod = all;
            accessors = Map.copyOf(found);
            boolean tested = TESTED_VERSIONS.contains(version);
            String note = (tested ? "" : "read accessors match; this version was not tested (tested: " + String.join(", ", new TreeSet<>(TESTED_VERSIONS)) + ")")
                    + (dimensions ? "" : (tested ? "" : "; ") + "this build records no village dimension, so its capitals are read as overworld villages");
            Set<String> facets = new LinkedHashSet<>(Set.of("read.capitals", "read.court", "read.succession"));
            if (found.containsKey("getPlayerSovereignId")) facets.add("read.player_sovereign");
            if (found.containsKey("getHand") || found.containsKey("getCommander")) facets.add("read.council");
            return new Capabilities(Availability.AVAILABLE, version, tested, facets, note);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return unsupported(version, failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage()));
        }
    }

    private static Capabilities unsupported(String version, String reason) {
        com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] MCA Capitals {} cannot be read ({}); every crown action is kept read-only", version, reason);
        return new Capabilities(Availability.UNSUPPORTED, version, false, Set.of(), reason);
    }

    /**
     * True when {@code id} belongs to a player known to this server (online, profile cache, or persisted playerdata).
     * Persisted playerdata checks are cached per server so permission hot paths never perform repeated disk I/O.
     */
    public static boolean isKnownPlayer(MinecraftServer server, UUID id) {
        if (server == null || id == null) return false;
        if (server.getPlayerList() != null && server.getPlayerList().getPlayer(id) != null) return true;
        if (server.getProfileCache() != null && server.getProfileCache().get(id).isPresent()) return true;
        synchronized (CapitalsBridge.class) {
            Map<UUID, Boolean> cache = KNOWN_PLAYER_CACHE.computeIfAbsent(server, s -> new LinkedHashMap<>());
            Boolean cached = cache.get(id);
            if (cached != null) return cached;
            boolean exists = false;
            try {
                java.nio.file.Path playerData = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR)
                        .resolve(id + ".dat");
                exists = java.nio.file.Files.isRegularFile(playerData);
            } catch (RuntimeException ignored) { }
            if (cache.size() >= KNOWN_PLAYER_CACHE_LIMIT) cache.clear();
            cache.put(id, exists);
            return exists;
        }
    }

    /**
     * Typed verified read of MCA Capitals records on the server thread.
     * Sorts deterministically by capital UUID before bounding to {@value #LIMIT}, and marks overflow as
     * {@link ReadStatus#TRUNCATED} rather than silently dropping records or treating absence as proof of removal.
     */
    public static Snapshot snapshot(MinecraftServer server) {
        if (server != null && !server.isSameThread()) throw new IllegalStateException("Capitals reads require the server thread");
        long tick = server == null ? 0L : server.getTickCount();
        var caps = capabilities();
        if (caps.availability() == Availability.ABSENT) {
            return new Snapshot(ReadStatus.ABSENT, List.of(), 0, tick, "");
        }
        if (caps.availability() == Availability.UNSUPPORTED) {
            return new Snapshot(ReadStatus.UNSUPPORTED, List.of(), 0, tick, caps.diagnostic());
        }
        if (testSnapshotSource != null) {
            Snapshot injected = testSnapshotSource.apply(server);
            if (injected == null) {
                return new Snapshot(ReadStatus.FAILED, List.of(), 0, tick, "test snapshot returned null");
            }
            return normalizeSnapshot(server, injected, tick);
        }
        if (testSource != null) {
            List<CapitalView> raw = testSource.apply(server);
            if (raw == null) {
                return new Snapshot(ReadStatus.FAILED, List.of(), 0, tick, "test source returned null");
            }
            return buildBoundedSnapshot(server, raw, tick);
        }
        if (server == null) {
            return new Snapshot(ReadStatus.FAILED, List.of(), 0, tick, "server unavailable");
        }
        if (snapshotMethod == null) {
            return new Snapshot(ReadStatus.UNSUPPORTED, List.of(), 0, tick, "snapshot accessor unavailable");
        }
        try {
            Object rawResult = snapshotMethod.invoke(null);
            if (!(rawResult instanceof Map<?, ?> all)) {
                return failedSnapshot(server, tick, "CapitalManager.getAllCapitalsSnapshot() returned non-map: "
                        + (rawResult == null ? "null" : rawResult.getClass().getSimpleName()), null);
            }
            if (all.isEmpty()) {
                return new Snapshot(ReadStatus.EMPTY, List.of(), 0, tick, "");
            }
            var parsed = new ArrayList<CapitalView>(all.size());
            for (Object record : all.values()) {
                if (record == null) continue;
                var view = view(server, record);
                if (view != null) parsed.add(view);
            }
            return buildBoundedSnapshot(server, parsed, tick);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return failedSnapshot(server, tick,
                    failure.getClass().getSimpleName() + (failure.getMessage() == null ? "" : ": " + failure.getMessage()),
                    failure);
        }
    }

    private static Snapshot normalizeSnapshot(MinecraftServer server, Snapshot in, long tick) {
        if (in.status() == ReadStatus.FAILED || in.status() == ReadStatus.UNSUPPORTED || in.status() == ReadStatus.ABSENT) {
            return new Snapshot(in.status(), List.of(), in.totalCount(), tick, in.diagnostic());
        }
        var normalized = new ArrayList<CapitalView>(in.capitals().size());
        for (CapitalView c : in.capitals()) {
            if (c != null) normalized.add(normalizePlayerFlag(server, c));
        }
        normalized.sort(Comparator.comparing(CapitalView::id));
        int total = Math.max(in.totalCount(), normalized.size());
        boolean truncated = in.status() == ReadStatus.TRUNCATED || total > LIMIT || normalized.size() > LIMIT;
        List<CapitalView> bounded = normalized.size() > LIMIT ? normalized.subList(0, LIMIT) : normalized;
        ReadStatus st = truncated ? ReadStatus.TRUNCATED : (bounded.isEmpty() ? ReadStatus.EMPTY : ReadStatus.OK);
        String diag = !in.diagnostic().isBlank() ? in.diagnostic()
                : (truncated ? "Capitals reported " + total + " records (limit " + LIMIT + "); " + (total - bounded.size()) + " omitted" : "");
        return new Snapshot(st, bounded, total, tick, diag);
    }

    private static Snapshot buildBoundedSnapshot(MinecraftServer server, List<CapitalView> raw, long tick) {
        var normalized = new ArrayList<CapitalView>(raw.size());
        for (CapitalView c : raw) {
            if (c != null) normalized.add(normalizePlayerFlag(server, c));
        }
        normalized.sort(Comparator.comparing(CapitalView::id));
        int total = normalized.size();
        if (total == 0) {
            return new Snapshot(ReadStatus.EMPTY, List.of(), 0, tick, "");
        }
        if (total > LIMIT) {
            List<CapitalView> bounded = List.copyOf(normalized.subList(0, LIMIT));
            String diag = "Capitals reported " + total + " records (limit " + LIMIT + "); " + (total - LIMIT)
                    + " omitted — automatic release and destructive reconciliation are paused.";
            logRateLimited(server, tick, diag, null);
            return new Snapshot(ReadStatus.TRUNCATED, bounded, total, tick, diag);
        }
        return new Snapshot(ReadStatus.OK, normalized, total, tick, "");
    }

    private static Snapshot failedSnapshot(MinecraftServer server, long tick, String reason, Throwable cause) {
        logRateLimited(server, tick, "Reading MCA Capitals failed (" + reason + "); existing crown locks are held safe.", cause);
        return new Snapshot(ReadStatus.FAILED, List.of(), 0, tick, reason);
    }

    private static void logRateLimited(MinecraftServer server, long tick, String message, Throwable cause) {
        boolean shouldLog;
        synchronized (CapitalsBridge.class) {
            Long last = LAST_ERROR_LOG_TICK.get(server);
            shouldLog = last == null || tick - last >= ERROR_LOG_INTERVAL_TICKS || tick < last;
            if (shouldLog) LAST_ERROR_LOG_TICK.put(server, tick);
        }
        if (!shouldLog) return;
        if (cause != null) {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] {}", message, cause);
        } else {
            com.mojang.logging.LogUtils.getLogger().warn("[MCA: Kingdoms] {}", message);
        }
    }

    /**
     * Every capital Capitals records, at most {@value #LIMIT}, in id order; empty when Capitals is absent or unreadable.
     * Prefer {@link #snapshot(MinecraftServer)} wherever failure/truncation must be distinguished from empty.
     */
    public static List<CapitalView> capitals(MinecraftServer server) {
        return snapshot(server).capitals();
    }

    /**
     * Normalizes a {@link CapitalView} against server player knowledge so a record whose {@code sovereign} or
     * {@code playerSovereignId} is a known player is never misclassified as an NPC when {@code isPlayerSovereign} drifted
     * (matching Capitals' own {@code CapitalPlayerAuthorityResolver}).
     */
    static CapitalView normalizePlayerFlag(MinecraftServer server, CapitalView view) {
        if (view == null) return null;
        UUID eff = view.effectiveSovereignId();
        if (eff == null) return view;
        boolean inferredPlayer = view.effectivePlayerSovereign(server);
        if (!inferredPlayer || (view.playerSovereign() && eff.equals(view.playerSovereignId()))) {
            return view;
        }
        String resolvedName = view.playerSovereignName();
        if (resolvedName.isBlank() && server != null) {
            var online = server.getPlayerList().getPlayer(eff);
            if (online != null) resolvedName = online.getGameProfile().getName();
            else if (server.getProfileCache() != null) {
                resolvedName = server.getProfileCache().get(eff).map(p -> p.getName() == null ? "" : p.getName()).orElse("");
            }
        }
        return new CapitalView(
                view.id(), view.dimension(), view.villageId(), view.state(),
                view.sovereign() != null ? view.sovereign() : eff,
                true, eff, resolvedName,
                view.consort(), view.heir(), view.succession(),
                view.dukes(), view.lords(), view.knights(),
                view.mourning(), view.monarchyRejected(),
                view.hand(), view.commander(), view.masterOfLaws(), view.herald(), view.grandMaester());
    }

    @SuppressWarnings("unchecked")
    private static CapitalView view(MinecraftServer server, Object record) throws ReflectiveOperationException {
        UUID id = (UUID) get(record, "getCapitalId");
        Object village = get(record, "getVillageId");
        String rawDim = accessors.containsKey(DIMENSION) ? optString(record, DIMENSION).strip() : "";
        ResourceLocation dimension = rawDim.isBlank()
                ? new ResourceLocation("minecraft", "overworld")
                : ResourceLocation.tryParse(rawDim);
        if (dimension == null) {
            dimension = new ResourceLocation("minecraft", "overworld");
        }
        if (id == null || village == null) return null;
        boolean playerSovereign = (boolean) get(record, "isPlayerSovereign");
        UUID sovereign = (UUID) get(record, "getSovereign");
        UUID playerSovereignId = optUuid(record, "getPlayerSovereignId");
        if (playerSovereign && playerSovereignId == null) playerSovereignId = sovereign;
        String playerSovereignName = optString(record, "getPlayerSovereignName");
        CapitalView base = new CapitalView(
                id,
                dimension,
                ((Number) village).intValue(),
                String.valueOf(get(record, "getState")),
                sovereign,
                playerSovereign,
                playerSovereignId,
                playerSovereignName,
                (UUID) get(record, "getConsort"),
                (UUID) get(record, "getHeir"),
                uuids((Collection<Object>) get(record, "getRoyalSuccessionOrder")).stream().toList(),
                uuids((Collection<Object>) get(record, "getDukes")),
                uuids((Collection<Object>) get(record, "getLords")),
                uuids((Collection<Object>) get(record, "getKnights")),
                (boolean) get(record, "isMourningActive"),
                (boolean) get(record, "isMonarchyRejected"),
                optUuid(record, "getHand"),
                optUuid(record, "getCommander"),
                optUuid(record, "getMasterOfLaws"),
                optUuid(record, "getHerald"),
                optUuid(record, "getGrandMaester")
        );
        return normalizePlayerFlag(server, base);
    }

    private static Object get(Object record, String name) throws ReflectiveOperationException {
        return accessors.get(name).invoke(record);
    }

    private static UUID optUuid(Object record, String name) throws ReflectiveOperationException {
        Method m = accessors.get(name);
        return m == null ? null : (UUID) m.invoke(record);
    }

    private static String optString(Object record, String name) throws ReflectiveOperationException {
        Method m = accessors.get(name);
        if (m == null) return "";
        Object val = m.invoke(record);
        return val == null ? "" : String.valueOf(val);
    }

    private static LinkedHashSet<UUID> uuids(Collection<Object> values) {
        var out = new LinkedHashSet<UUID>();
        if (values != null) for (Object value : values) if (value instanceof UUID id && out.size() < 64) out.add(id);
        return out;
    }

    /** Test hook: forget the probe so a test can install a fake answer. */
    public static void reset(Capabilities value) {
        probed = value;
    }
}
