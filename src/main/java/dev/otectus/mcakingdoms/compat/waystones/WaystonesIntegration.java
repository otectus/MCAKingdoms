package dev.otectus.mcakingdoms.compat.waystones;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.event.SettlementCreatedEvent;
import dev.otectus.mcakingdoms.api.event.SettlementKingdomChangedEvent;
import dev.otectus.mcakingdoms.api.event.SettlementMergedEvent;
import dev.otectus.mcakingdoms.api.event.SettlementRenamedEvent;
import dev.otectus.mcakingdoms.api.external.ExternalSettlement;
import dev.otectus.mcakingdoms.api.external.ResolvedSettlement;
import dev.otectus.mcakingdoms.external.ExternalRuntime;
import dev.otectus.mcakingdoms.external.ExternalSettlementListener;
import dev.otectus.mcakingdoms.external.Settlements;
import dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat;
import dev.otectus.mcakingdoms.compat.waystones.WaystonesNamingData.Entry;
import dev.otectus.mcakingdoms.compat.waystones.WaystonesNamingData.Stage;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.slf4j.Logger;

import java.util.*;

/**
 * Settlement names for waystones (WAY-01). When a normal waystone inside a recognized settlement first needs a name, it
 * gets the settlement's name: a generated stone at its first activation (through Waystones' own name event, after
 * Waystones resolved its duplicates), a newly placed unnamed stone during its placement, before the settings screen
 * opens. A stone outside every settlement, a stone that already has a name, a sharestone, warp plate or portstone keeps
 * Waystones' own behaviour. Names that collide get " (2)", " (3)" and so on, kept across restarts.
 *
 * <p>0.4.0 (requested as 0.3.2) adds, each behind {@code [compat.waystones]} in mcakingdoms-integrations-common.toml: a
 * name template and duplicate style, a buffer outside the border, other mods' settlements through
 * {@link dev.otectus.mcakingdoms.api.external.ExternalSettlementsApi}, a backfill of generated names this integration saw
 * Waystones give outside every settlement ({@code OBSERVED}) once a settlement is recognized there, a follow mode that
 * renames managed stones after a settlement rename, kingdom change or merge, discovery on activation and travel, the
 * Ledger's waystone lines and an optional travel rule ({@link WaystoneTravel}). Replacing a name that is already on a stone
 * (backfill, follow mode) needs positive provenance: the stone must carry exactly the name this integration recorded, and
 * players' edits must be observed (the tested jar), so a player's choice is never overwritten.
 *
 * <p>A player's own name always wins: the native edit is observed (only on the tested Waystones build) and the stone is
 * never touched again unless someone with Waystones' own edit rights explicitly asks for the settlement name. Stone id,
 * owner, global flag, activation and cooldowns are never changed by naming, nobody is given a destination, and no chunk
 * is loaded.
 *
 * <p>Tested with Waystones 21.1.48 and Balm 21.0.68; any other version reports itself unsupported and changes nothing.
 */
public final class WaystonesIntegration {
    private static final Logger LOG = LogUtils.getLogger();
    static final String TESTED_WAYSTONES = "21.1.48", TESTED_BALM = "21.0.68";
    /** Pending stones looked at again per pass, and the pass period in ticks. */
    static final int PENDING_BUDGET = 16, PENDING_PERIOD = 200;
    /** How close a stone must be for "Name this waystone after the settlement". */
    static final double NEAR = 8.0;
    /** The most registered waystones read in one pass; a larger registry is read up to here. */
    static final int REGISTRY_LIMIT = 65_536;

    public enum Readiness { ABSENT, READY, UNSUPPORTED, DISABLED }

    /** Whether the integration works here, the installed versions and the reason when it does not. */
    public record Status(Readiness readiness, String waystones, String balm, String reason) {
        public boolean ready() { return readiness == Readiness.READY; }
    }

    private static volatile WaystonesAccess access;
    private static volatile Status status = new Status(Readiness.ABSENT, "", "", "not checked yet");
    private static volatile boolean editObserved;

    private WaystonesIntegration() {
    }

    private static String version(String mod) {
        return ModList.get().getModContainerById(mod).map(c -> c.getModInfo().getVersion().toString()).orElse("");
    }

    static boolean versionAtLeast(String raw, int reqMajor, int reqMinor, int reqPatch) {
        if (raw == null || raw.isBlank()) return false;
        String[] parts = raw.trim().split("[^0-9]+");
        int[] nums = new int[3];
        int idx = 0;
        for (String p : parts) {
            if (p.isEmpty()) continue;
            try {
                nums[idx++] = Integer.parseInt(p);
            } catch (NumberFormatException ignored) {
                return false;
            }
            if (idx == 3) break;
        }
        if (idx == 0) return false;
        if (nums[0] != reqMajor) return nums[0] > reqMajor;
        if (nums[1] != reqMinor) return nums[1] > reqMinor;
        return nums[2] >= reqPatch;
    }

    /**
     * Binds Waystones and registers the two Balm listeners, once per game (common setup, when every mod is constructed).
     * The settings switch is read per event, so turning it off stops naming at once.
     */
    public static synchronized void setup() {
        String waystones = version("waystones"), balm = version("balm");
        if (waystones.isEmpty()) { status = new Status(Readiness.ABSENT, "", balm, "Waystones is not installed"); return; }
        if (!versionAtLeast(waystones, 21, 1, 48) || !versionAtLeast(balm, 21, 0, 68)) {
            status = new Status(Readiness.UNSUPPORTED, waystones, balm, "requires Waystones [21.1.48,) and Balm [21.0.68,)");
            LOG.warn("[MCA: Kingdoms] Waystones {} with Balm {} is below the supported [21.1.48,) / [21.0.68,) baseline; waystones keep their own names", waystones, balm);
            return;
        }
        var bound = WaystonesAccess.bind();
        if (bound.access().isEmpty()) {
            status = new Status(Readiness.UNSUPPORTED, waystones, balm, "a Waystones member is missing: " + bound.reason());
            LOG.warn("[MCA: Kingdoms] The Waystones integration is off: {}", bound.reason());
            return;
        }
        var bind = bound.access().get();
        bind.listen(bind.nameEvent, WaystonesIntegration::nameEvent);
        bind.listen(bind.activatedEvent, WaystonesIntegration::activated);
        bind.listen(bind.teleportPre, WaystoneTravel::pre);
        bind.listen(bind.teleportPost, WaystonesIntegration::travelled);
        ExternalRuntime.listen(new ExternalSettlementListener() {
            @Override public void appeared(MinecraftServer server, ExternalSettlement settlement) { externalAppeared(server, settlement); }
            @Override public void renamed(MinecraftServer server, ExternalSettlement settlement, String oldName) { resync(server, e -> settlement.id().equals(e.settlement()), "renamed"); }
            @Override public void affiliationChanged(MinecraftServer server, ExternalSettlement settlement, Optional<net.minecraft.resources.ResourceLocation> old) {
                if (Compat.template().contains("{kingdom}")) resync(server, e -> settlement.id().equals(e.settlement()), "kingdom");
            }
        });
        access = bind;
        String note = (waystones.equals(TESTED_WAYSTONES) && balm.equals(TESTED_BALM))
                ? ""
                : "tested with Waystones " + TESTED_WAYSTONES + " and Balm " + TESTED_BALM + "; player-edit observer stays off on untested builds so already-named stones are never renamed";
        status = new Status(Readiness.READY, waystones, balm, note);
        LOG.info("[MCA: Kingdoms] Waystones {} with Balm {}: new waystones in settlements take the settlement's name", waystones, balm);
    }

    /** The integration's state now, including the settings switch. */
    public static Status status() {
        var now = status;
        if (now.ready() && !compatOn()) return new Status(Readiness.DISABLED, now.waystones(), now.balm(), "turned off by compat.enableWaystonesCompat");
        if (now.ready() && !enabled()) return new Status(Readiness.DISABLED, now.waystones(), now.balm(), "turned off by waystones.settlementNames");
        return now;
    }

    /** Whether Waystones' own edits are observed, so a player's later rename is respected (the tested build only). */
    public static boolean editsObserved() {
        return editObserved || "applied".equals(System.getProperty("mcakingdoms.waystones.gate"));
    }

    /** Settlement names: the master switch and waystones.settlementNames. */
    static boolean enabled() {
        return compatOn() && (!McaKingdomsConfig.SPEC.isLoaded() || McaKingdomsConfig.WAYSTONE_SETTLEMENT_NAMES.get());
    }

    /** The whole integration: compat.enableWaystonesCompat. */
    static boolean compatOn() {
        return Compat.on(Compat.WAYSTONES, true);
    }

    static int buffer() {
        return Compat.get(Compat.BUFFER_BLOCKS, 0);
    }

    private static long pendingTicks() {
        return McaKingdomsConfig.SPEC.isLoaded() ? McaKingdomsConfig.WAYSTONE_PENDING_TICKS.get() : 6000;
    }

    private static Optional<MinecraftServer> server() {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        return server != null && server.isSameThread() ? Optional.of(server) : Optional.empty();
    }

    // ---- naming ----

    /** A proposed name: the settlement, its base name and the collision-safe assignment. */
    record Proposal(ResolvedSettlement settlement, String base, WaystoneNames.Assignment assignment) {
        /** The entry's source: empty for an MCA: Kingdoms settlement, else the external provider's id. */
        String source() { return settlement.isNative() ? "" : settlement.source().toString(); }
    }

    /** Why a stone keeps its name, or the name it would get now. */
    record Decision(Optional<Proposal> proposal, WaystoneNames.Reason reason) { }

    private static String dimension(Object stone) { return access.dimension(stone).location().toString(); }

    /** The settlement name {@code stone} would get now, or why it keeps its own. Reads only; loads no chunk. */
    static Decision decide(MinecraftServer server, Object stone) {
        return decide(server, stone, null);
    }

    /**
     * {@code used}: whether a name (as {@link WaystoneNames#key} compares it) is taken by another stone or reservation,
     * when a caller decides many stones from one index; null reads the registry for this stone alone.
     */
    private static Decision decide(MinecraftServer server, Object stone, java.util.function.Predicate<String> used) {
        var bind = access;
        if (bind == null) return new Decision(Optional.empty(), WaystoneNames.Reason.PROVIDER_UNSUPPORTED);
        if (!bind.normal(stone)) return new Decision(Optional.empty(), WaystoneNames.Reason.NOT_A_WAYSTONE);
        ServerLevel level = server.getLevel(bind.dimension(stone));
        if (level == null) return new Decision(Optional.empty(), WaystoneNames.Reason.OUTSIDE_SETTLEMENT);
        BlockPos at = bind.pos(stone);
        var settlement = Settlements.resolveNear(level, at, buffer());
        if (settlement.isEmpty()) return new Decision(Optional.empty(), WaystoneNames.Reason.OUTSIDE_SETTLEMENT);
        if (!settlement.get().isNative() && !Compat.on(Compat.EXTERNAL_NAMES, true))
            return new Decision(Optional.empty(), WaystoneNames.Reason.OTHER_SETTLEMENT_OFF);
        String template = Compat.template();
        String kingdom = template.contains("{kingdom}") ? kingdomName(server, settlement.get().kingdom()) : "";
        String biome = template.contains("{biome}") ? biomeName(level, at) : "";
        var base = WaystoneNames.base(WaystoneNames.render(template, settlement.get().displayName(), kingdom, biome));
        if (base.isEmpty()) return new Decision(Optional.empty(), WaystoneNames.Reason.UNUSABLE_NAME);
        Optional<String> direction = Compat.get(Compat.DUPLICATE_STYLE, dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.DuplicateStyle.NUMBER)
                == dev.otectus.mcakingdoms.integration.IntegrationConfig.Compat.DuplicateStyle.CARDINAL
                ? WaystoneNames.cardinal(settlement.get().center().getX(), settlement.get().center().getZ(), at.getX(), at.getZ()) : Optional.empty();
        if (used == null) {
            UUID self = bind.id(stone);
            var taken = new HashSet<String>();
            bind.all(server).limit(REGISTRY_LIMIT).forEach(other -> { if (!bind.id(other).equals(self)) taken.add(WaystoneNames.key(bind.name(other))); });
            for (var e : WaystonesNamingData.get(server).entries()) if (e.stage().reserves() && !e.stone().equals(self)) taken.add(WaystoneNames.key(e.name()));
            used = taken::contains;
        }
        var assignment = WaystoneNames.assign(base.get(), used, direction);
        if (assignment.isEmpty()) return new Decision(Optional.empty(), WaystoneNames.Reason.NO_FREE_NAME);
        return new Decision(Optional.of(new Proposal(settlement.get(), base.get(), assignment.get())), WaystoneNames.Reason.NAMED);
    }

    /** A kingdom's name as the server reads it (English on a dedicated server), or empty. */
    static String kingdomName(MinecraftServer server, Optional<net.minecraft.resources.ResourceLocation> kingdom) {
        if (kingdom.isEmpty()) return "";
        try {
            return McaKingdomsApi.get(server).getKingdom(kingdom.get())
                    .map(k -> dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(
                            net.minecraft.network.chat.Component.translatableWithFallback(k.translationKey(),
                                    dev.otectus.mcakingdoms.interaction.ActionRegistry.words(k.id().getPath())))).orElse("");
        } catch (IllegalStateException notReady) {
            return "";
        }
    }

    /** The biome's name at a position as the server reads it; loads nothing (an unloaded chunk answers from the generator). */
    static String biomeName(ServerLevel level, BlockPos pos) {
        return level.getBiome(pos).unwrapKey()
                .map(key -> dev.otectus.mcakingdoms.interaction.PlayerWords.resolveComponent(
                        net.minecraft.network.chat.Component.translatableWithFallback(
                                net.minecraft.Util.makeDescriptionId("biome", key.location()),
                                dev.otectus.mcakingdoms.interaction.ActionRegistry.words(key.location().getPath()))))
                .orElse("");
    }

    private static Entry fresh(Object stone, long now) {
        return new Entry(access.id(stone), dimension(stone), access.pos(stone).immutable(), null, "", "", 0, Stage.PENDING, now, now, "");
    }

    private static boolean detached(WaystonesNamingData data, UUID stone) {
        return data.entry(stone).map(e -> e.stage() == Stage.DETACHED || e.stage() == Stage.UNRESOLVED).orElse(false);
    }

    /**
     * Waystones asks for a generated stone's first name; Waystones already resolved its own duplicates, so the settlement
     * name is made collision-safe here. The record of the assignment is written before the name is handed back.
     */
    static void nameEvent(Object event) {
        var server = server();
        if (server.isEmpty() || access == null || !enabled()) return;
        try {
            Object stone = access.nameEventWaystone(event);
            var data = WaystonesNamingData.get(server.get());
            if (!data.writable() || detached(data, access.id(stone))) return;
            var decision = decide(server.get(), stone);
            long now = server.get().overworld().getGameTime();
            if (decision.proposal().isEmpty()) {
                // Outside every settlement: remember the name Waystones gives, so a settlement recognized here later may
                // replace exactly that name (and nothing a player chose).
                String generated = access.nameEventName(event);
                if (decision.reason() == WaystoneNames.Reason.OUTSIDE_SETTLEMENT && Compat.on(Compat.BACKFILL_ON_RECOGNITION, true)
                        && access.normal(stone) && generated != null && !generated.isBlank() && data.entry(access.id(stone)).isEmpty())
                    data.commit(server.get(), List.of(fresh(stone, now).observed(generated, now)));
                return;
            }
            var p = decision.proposal().get();
            var entry = data.entry(access.id(stone)).orElseGet(() -> fresh(stone, now))
                    .named(p.settlement().id(), p.source(), p.base(), p.assignment().name(), p.assignment().number(), Stage.ASSIGNED, now);
            if (!data.commit(server.get(), List.of(entry))) return;
            access.nameEventSetName(event, p.assignment().name());
        } catch (RuntimeException failure) {
            LOG.warn("[MCA: Kingdoms] A generated waystone keeps Waystones' own name: {}", failure.toString());
        }
    }

    /**
     * A stone was activated (placement activates it before its settings screen opens). A normal stone still without a
     * name, inside a settlement, gets the settlement's name now; one in a place that is about to be recognized waits.
     */
    static void activated(Object event) {
        var server = server();
        if (server.isEmpty() || access == null || !compatOn()) return;
        if (!enabled()) {
            if (access.activatedPlayer(event) instanceof ServerPlayer player) discoverAt(player, access.activatedWaystone(event));
            return;
        }
        try {
            if (!(access.activatedPlayer(event) instanceof ServerPlayer player)) return;
            Object stone = access.activatedWaystone(event);
            discoverAt(player, stone);
            if (!access.normal(stone) || access.hasName(stone)) return;
            var data = WaystonesNamingData.get(server.get());
            if (!data.writable() || detached(data, access.id(stone))) return;
            long now = server.get().overworld().getGameTime();
            var decision = decide(server.get(), stone);
            if (decision.proposal().isPresent()) {
                var p = decision.proposal().get();
                var entry = data.entry(access.id(stone)).orElseGet(() -> fresh(stone, now))
                        .named(p.settlement().id(), p.source(), p.base(), p.assignment().name(), p.assignment().number(), Stage.ASSIGNED, now);
                if (data.commit(server.get(), List.of(entry))) access.nameDuringActivation(server.get(), stone, p.assignment().name());
                return;
            }
            if (decision.reason() == WaystoneNames.Reason.OUTSIDE_SETTLEMENT && soon(server.get(), stone))
                data.commit(server.get(), List.of(fresh(stone, now).at(Stage.PENDING, now, "waiting for the settlement here to be recognized")));
        } catch (RuntimeException failure) {
            LOG.warn("[MCA: Kingdoms] A placed waystone keeps its own name: {}", failure.toString());
        }
    }

    /**
     * Whether the place around a stone may be recognized as a settlement soon: a scan is already queued there, or village
     * beds, bells or workstations stand nearby. Then a scan is asked for (loaded chunks only) and the stone waits.
     */
    private static boolean soon(MinecraftServer server, Object stone) {
        ServerLevel level = server.getLevel(access.dimension(stone));
        if (level == null || !(McaKingdomsApi.get(server) instanceof dev.otectus.mcakingdoms.core.KingdomsServiceImpl impl)) return false;
        BlockPos pos = access.pos(stone);
        if (impl.scanPending(level, pos)) return true;
        int radius = McaKingdomsConfig.POI_SEARCH_RADIUS.get();
        boolean pois = !dev.otectus.mcakingdoms.settlement.LoadedPois.inSquare(level, h -> h.is(net.minecraft.tags.PoiTypeTags.VILLAGE), pos, radius).isEmpty();
        if (pois) impl.pointOfInterestChanged(level, pos);
        return pois;
    }

    // ---- pending stones, verification and restart ----

    /** A settlement was recognized: stones waiting inside it are named now, if they are still unnamed and nobody edited them. */
    @SubscribeEvent
    public static void settlementCreated(SettlementCreatedEvent event) {
        var server = server();
        if (server.isEmpty() || access == null || !enabled()) return;
        var data = WaystonesNamingData.get(server.get());
        if (!data.writable()) return;
        var settlement = event.settlement();
        int buffer = buffer();
        String dimension = settlement.dimension().location().toString();
        var waiting = data.entries().stream().filter(e -> e.stage() == Stage.PENDING && e.dimension().equals(dimension)
                && Settlements.distance(settlement.bounds(), e.pos()) <= buffer).limit(PENDING_BUDGET).toList();
        for (var e : waiting) retry(server.get(), data, e);
        backfillObserved(server.get(), e -> e.dimension().equals(dimension) && Settlements.distance(settlement.bounds(), e.pos()) <= buffer);
    }

    /** Another mod's settlement was seen (also every one, once, after a start): waiting and observed stones in it are named. */
    static void externalAppeared(MinecraftServer server, ExternalSettlement settlement) {
        if (access == null || !enabled() || !Compat.on(Compat.EXTERNAL_NAMES, true)) return;
        var data = WaystonesNamingData.get(server);
        if (!data.writable()) return;
        int buffer = buffer();
        String dimension = settlement.dimension().location().toString();
        var waiting = data.entries().stream().filter(e -> e.stage() == Stage.PENDING && e.dimension().equals(dimension)
                && Settlements.distance(settlement.bounds(), e.pos()) <= buffer).limit(PENDING_BUDGET).toList();
        for (var e : waiting) retry(server, data, e);
        backfillObserved(server, e -> e.dimension().equals(dimension) && Settlements.distance(settlement.bounds(), e.pos()) <= buffer);
    }

    /**
     * Generated stones this integration saw take Waystones' own name outside every settlement, now inside one: each still
     * carrying exactly that name (and never edited, which the tested jar lets this integration see) gets the settlement's
     * name. Off when players' edits are not observed, because then a same-named rename could not be told apart.
     */
    static void backfillObserved(MinecraftServer server, java.util.function.Predicate<Entry> inside) {
        if (access == null || !enabled() || !Compat.on(Compat.BACKFILL_ON_RECOGNITION, true) || !editsObserved()) return;
        var data = WaystonesNamingData.get(server);
        if (!data.writable()) return;
        long now = server.overworld().getGameTime();
        var candidates = data.entries().stream().filter(e -> e.stage() == Stage.OBSERVED && inside.test(e)).limit(64).toList();
        for (var e : candidates) {
            try {
                var stone = access.stone(server, e.stone());
                if (stone.isEmpty()) { data.commit(server, List.of(e.at(Stage.EXPIRED, now, "the waystone is gone"))); continue; }
                if (!access.name(stone.get()).equals(e.name())) {
                    data.commit(server, List.of(e.at(Stage.DETACHED, now, "renamed since Waystones named it; that name is kept")));
                    continue;
                }
                var decision = decide(server, stone.get());
                if (decision.proposal().isEmpty()) continue;
                var p = decision.proposal().get();
                var entry = e.named(p.settlement().id(), p.source(), p.base(), p.assignment().name(), p.assignment().number(), Stage.ASSIGNED, now);
                if (data.commit(server, List.of(entry))) access.rename(server, stone.get(), p.assignment().name());
            } catch (RuntimeException failure) {
                LOG.warn("[MCA: Kingdoms] A generated waystone could not take its settlement's name: {}", failure.toString());
            }
        }
    }

    // ---- follow mode: settlement renames, kingdom changes and merges ----

    @SubscribeEvent
    public static void settlementRenamed(SettlementRenamedEvent event) {
        server().ifPresent(server -> {
            var id = event.settlement().id();
            resync(server, e -> e.source().isEmpty() && e.settlement() != null && McaKingdomsApi.get(server).resolveSettlementId(e.settlement()).equals(id), "renamed");
        });
    }

    @SubscribeEvent
    public static void settlementKingdomChanged(SettlementKingdomChangedEvent event) {
        if (!Compat.template().contains("{kingdom}")) return;
        server().ifPresent(server -> {
            var id = event.settlement().id();
            resync(server, e -> e.source().isEmpty() && e.settlement() != null && McaKingdomsApi.get(server).resolveSettlementId(e.settlement()).equals(id), "kingdom");
        });
    }

    @SubscribeEvent
    public static void settlementMerged(SettlementMergedEvent event) {
        server().ifPresent(server -> {
            var retired = event.source().id();
            resync(server, e -> e.source().isEmpty() && retired.equals(e.settlement()), "merged");
        });
    }

    /**
     * Renames managed stones whose settlement changed, when {@code syncWaystoneNameOnSettlementRename} is on and players'
     * edits are observed. A stone is renamed only while it still carries exactly the name this integration gave; one
     * carrying anything else was renamed by someone and is never touched again. At most 64 stones per change.
     */
    static void resync(MinecraftServer server, java.util.function.Predicate<Entry> which, String why) {
        if (access == null || !enabled() || !Compat.on(Compat.SYNC_ON_RENAME, true) || !editsObserved()) return;
        var data = WaystonesNamingData.get(server);
        if (!data.writable()) return;
        long now = server.overworld().getGameTime();
        var managed = data.entries().stream().filter(e -> e.stage().reserves() && which.test(e)).limit(64).toList();
        for (var e : managed) {
            try {
                var stone = access.stone(server, e.stone());
                if (stone.isEmpty()) continue;
                String current = access.name(stone.get());
                if (!current.equals(e.name())) {
                    data.commit(server, List.of(e.at(Stage.DETACHED, now, "renamed outside this integration; that name is kept")));
                    continue;
                }
                var decision = decide(server, stone.get());
                if (decision.proposal().isEmpty()) continue;
                var p = decision.proposal().get();
                if (p.assignment().name().equals(current)) {
                    if (!p.settlement().id().equals(e.settlement()))
                        data.commit(server, List.of(e.named(p.settlement().id(), p.source(), p.base(), current, p.assignment().number(), e.stage(), now)));
                    continue;
                }
                var entry = e.named(p.settlement().id(), p.source(), p.base(), p.assignment().name(), p.assignment().number(), Stage.ASSIGNED, now);
                if (data.commit(server, List.of(entry))) access.rename(server, stone.get(), p.assignment().name());
            } catch (RuntimeException failure) {
                LOG.warn("[MCA: Kingdoms] A waystone was not renamed after its settlement {}: {}", why, failure.toString());
            }
        }
    }

    // ---- discovery and the Ledger ----

    /** Travelling to a stone counts as finding its settlement. */
    static void travelled(Object event) {
        if (access == null || !compatOn()) return;
        try {
            if (access.postEntity(event) instanceof ServerPlayer player) discoverAt(player, access.postTarget(event));
        } catch (RuntimeException failure) {
            LOG.debug("[MCA: Kingdoms] Waystone travel discovery skipped: {}", failure.toString());
        }
    }

    /** Records the settlement around {@code stone} as discovered by {@code player}, when the setting allows it. */
    static void discoverAt(ServerPlayer player, Object stone) {
        if (stone == null || !Compat.on(Compat.DISCOVER_ON_USE, true)) return;
        try {
            ServerLevel level = player.getServer().getLevel(access.dimension(stone));
            if (level == null) return;
            Settlements.resolveNear(level, access.pos(stone), buffer()).ifPresent(s -> Settlements.discover(player, s));
        } catch (RuntimeException failure) {
            LOG.debug("[MCA: Kingdoms] Waystone discovery skipped: {}", failure.toString());
        }
    }

    /** A waystone shown on a Ledger page: its name and position. */
    public record LedgerStone(String name, BlockPos pos) { }

    /**
     * The normal waystones {@code player} has activated, grouped by the settlement each belongs to (with the buffer). Empty
     * when the integration or {@code ledgerWaystones} is off. At most 256 stones are looked at and 8 kept per settlement.
     */
    public static Map<UUID, List<LedgerStone>> ledgerStones(ServerPlayer player) {
        if (access == null || !compatOn() || !Compat.on(Compat.LEDGER_WAYSTONES, true)) return Map.of();
        var out = new HashMap<UUID, List<LedgerStone>>();
        try {
            int looked = 0;
            for (Object stone : access.activated(player)) {
                if (looked++ >= 256) break;
                if (!access.normal(stone)) continue;
                ServerLevel level = player.getServer().getLevel(access.dimension(stone));
                if (level == null) continue;
                BlockPos pos = access.pos(stone);
                var settlement = Settlements.resolveNear(level, pos, buffer());
                if (settlement.isEmpty()) continue;
                var list = out.computeIfAbsent(settlement.get().id(), id -> new ArrayList<>());
                if (list.size() < 8) list.add(new LedgerStone(access.name(stone), pos.immutable()));
            }
        } catch (RuntimeException failure) {
            LOG.debug("[MCA: Kingdoms] Ledger waystones unavailable: {}", failure.toString());
        }
        out.values().forEach(list -> list.sort(Comparator.comparing(LedgerStone::name)));
        return out;
    }

    /** Every few seconds: pending stones whose time ran out keep their own name; a few others are looked at again. */
    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            tickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.WAYSTONES, kdTimed);
        }
    }

    private static void tickTimed(ServerTickEvent.Post event) {
        if (access == null || event.getServer().getTickCount() % PENDING_PERIOD != 7) return;
        MinecraftServer server = event.getServer();
        var data = WaystonesNamingData.get(server);
        if (!data.writable() || data.count(Stage.PENDING) == 0) return;
        long now = server.overworld().getGameTime();
        var expired = new ArrayList<Entry>();
        int retried = 0;
        for (var e : List.copyOf(data.entries())) {
            if (e.stage() != Stage.PENDING) continue;
            if (now - e.createdAt() > pendingTicks()) expired.add(e.at(Stage.EXPIRED, now, "no settlement was recognized here in time; Waystones' own name is kept"));
            else if (enabled() && retried++ < PENDING_BUDGET) retry(server, data, e);
        }
        if (!expired.isEmpty()) data.commit(server, expired);
    }

    /** Names a waiting stone if it is still eligible: it exists, it is still unnamed and nobody edited it. Never overwrites a name. */
    private static void retry(MinecraftServer server, WaystonesNamingData data, Entry e) {
        try {
            var stone = access.stone(server, e.stone());
            long now = server.overworld().getGameTime();
            if (stone.isEmpty()) { data.commit(server, List.of(e.at(Stage.EXPIRED, now, "the waystone is gone"))); return; }
            if (access.hasName(stone.get())) { data.commit(server, List.of(e.at(Stage.DETACHED, now, "it was named meanwhile; that name is kept"))); return; }
            var decision = decide(server, stone.get());
            if (decision.proposal().isEmpty()) return;
            var p = decision.proposal().get();
            var entry = e.named(p.settlement().id(), p.source(), p.base(), p.assignment().name(), p.assignment().number(), Stage.ASSIGNED, now);
            if (data.commit(server, List.of(entry))) access.rename(server, stone.get(), p.assignment().name());
        } catch (RuntimeException failure) {
            LOG.warn("[MCA: Kingdoms] A waiting waystone could not be named: {}", failure.toString());
        }
    }

    /**
     * A world save wrote Waystones' records (they are saved with the Overworld's data, before this event): assignments
     * whose stone carries the given name are confirmed. A stone that now carries another name was renamed by something
     * this integration did not see, and is never touched again. A named stone Waystones no longer has (broken, not
     * silk-touched) frees its name for the next stone.
     */
    @SubscribeEvent
    public static void saved(LevelEvent.Save event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            savedTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.SAVE_HOOKS, kdTimed);
        }
    }

    private static void savedTimed(LevelEvent.Save event) {
        if (access == null || !(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD) return;
        MinecraftServer server = level.getServer();
        var data = WaystonesNamingData.get(server);
        if (!data.writable() || data.count(Stage.ASSIGNED) + data.count(Stage.MANAGED) == 0) return;
        long now = server.overworld().getGameTime();
        var changes = new ArrayList<Entry>();
        for (var e : data.entries()) {
            if (!e.stage().reserves()) continue;
            try {
                var stone = access.stone(server, e.stone());
                if (stone.isEmpty()) { changes.add(e.at(Stage.EXPIRED, now, "the waystone is gone; its name is free again")); continue; }
                if (e.stage() != Stage.ASSIGNED) continue;
                String current = access.name(stone.get());
                if (current.equals(e.name())) changes.add(e.at(Stage.MANAGED, now, ""));
                else if (access.hasName(stone.get())) changes.add(e.at(Stage.DETACHED, now, "renamed outside this integration; that name is kept"));
            } catch (RuntimeException unreadable) {
                // Checked again at the next save.
            }
        }
        if (!changes.isEmpty()) data.commit(server, changes);
    }

    /**
     * After a restart, assignments the previous run made but no save confirmed are settled from the stones as Waystones
     * loaded them: the given name means it was saved (managed); no name means it was not, so it is given again if the
     * stone is still eligible; any other name cannot be attributed, so it is left as it is and reported.
     */
    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        if (access == null) return;
        MinecraftServer server = event.getServer();
        var data = WaystonesNamingData.get(server);
        if (!data.writable() || data.count(Stage.ASSIGNED) == 0) return;
        long now = server.overworld().getGameTime();
        var changes = new ArrayList<Entry>();
        var again = new ArrayList<Entry>();
        for (var e : data.entries()) {
            if (e.stage() != Stage.ASSIGNED) continue;
            try {
                var stone = access.stone(server, e.stone());
                if (stone.isEmpty()) { changes.add(e.at(Stage.EXPIRED, now, "the waystone was not in Waystones' records after the restart; its name is free again")); continue; }
                String current = access.name(stone.get());
                if (current.equals(e.name())) changes.add(e.at(Stage.MANAGED, now, ""));
                else if (!access.hasName(stone.get())) again.add(e);
                else changes.add(e.at(Stage.UNRESOLVED, now, "its name after a restart was not the one recorded; it is left as it is"));
            } catch (RuntimeException unreadable) {
                changes.add(e.at(Stage.UNRESOLVED, now, "it could not be read after a restart"));
            }
        }
        if (!changes.isEmpty()) data.commit(server, changes);
        for (var e : again) {
            var stone = access.stone(server, e.stone());
            if (stone.isPresent() && enabled()) {
                try { access.rename(server, stone.get(), e.name()); }
                catch (RuntimeException failure) { data.commit(server, List.of(e.at(Stage.UNRESOLVED, now, "it could not be named again: " + failure.getMessage()))); }
            }
        }
    }

    // ---- player edits (observed on the tested Waystones build only) ----

    /** Called by the edit observer after Waystones accepted a player's edit of a stone: that stone is the player's to name. */
    public static void manualEdit(ServerPlayer player, Object message) {
        editObserved = true;
        if (access == null) return;
        try {
            UUID stoneId = (UUID) uidField(message).get(message);
            MinecraftServer server = player.getServer();
            if (server == null || stoneId == null) return;
            var data = WaystonesNamingData.get(server);
            if (!data.writable()) return;
            var stone = access.stone(server, stoneId);
            if (stone.isEmpty() || !access.normal(stone.get())) return;
            long now = server.overworld().getGameTime();
            var entry = data.entry(stoneId).orElseGet(() -> fresh(stone.get(), now));
            if (entry.stage() == Stage.DETACHED) return;
            data.commit(server, List.of(entry.at(Stage.DETACHED, now, "named by " + player.getGameProfile().getName())));
        } catch (ReflectiveOperationException | RuntimeException failure) {
            LOG.warn("[MCA: Kingdoms] A waystone edit could not be recorded; that stone's name is still never changed automatically once it has one: {}", failure.toString());
        }
    }

    private static volatile java.lang.reflect.Field uid;

    private static java.lang.reflect.Field uidField(Object message) throws NoSuchFieldException {
        var field = uid;
        if (field == null || field.getDeclaringClass() != message.getClass()) {
            field = message.getClass().getDeclaredField("waystoneUid");
            field.setAccessible(true);
            uid = field;
        }
        return field;
    }

    // ---- explicit requests ----

    /** What an explicit request or a backfill did with one stone. */
    public record Result(UUID stone, String name, WaystoneNames.Reason reason) { }

    /** The normal waystone nearest {@code player} within {@link #NEAR} blocks, in their dimension. */
    static Optional<Object> nearest(ServerPlayer player) {
        if (access == null) return Optional.empty();
        var dim = player.serverLevel().dimension();
        return access.all(player.getServer()).filter(s -> access.dimension(s).equals(dim) && access.normal(s))
                .filter(s -> access.pos(s).distToCenterSqr(player.position()) <= NEAR * NEAR)
                .min(Comparator.comparingDouble(s -> access.pos(s).distToCenterSqr(player.position())));
    }

    /** The reason the nearest stone has the name it has, for players. */
    public static Optional<Result> explainNearest(ServerPlayer player) {
        var stone = nearest(player);
        if (stone.isEmpty()) return Optional.empty();
        UUID id = access.id(stone.get());
        String current = access.name(stone.get());
        var data = WaystonesNamingData.get(player.getServer());
        var entry = data.entry(id);
        if (entry.map(e -> e.stage() == Stage.DETACHED || e.stage() == Stage.UNRESOLVED).orElse(false))
            return Optional.of(new Result(id, current, WaystoneNames.Reason.PLAYER_NAME_KEPT));
        if (entry.map(e -> e.stage() == Stage.PENDING).orElse(false)) return Optional.of(new Result(id, current, WaystoneNames.Reason.WAITING_FOR_DISCOVERY));
        if (entry.map(e -> e.stage().reserves() && e.name().equals(current)).orElse(false)) return Optional.of(new Result(id, current, WaystoneNames.Reason.NAMED));
        var decision = decide(player.getServer(), stone.get());
        if (decision.reason() == WaystoneNames.Reason.NAMED && access.hasName(stone.get())) return Optional.of(new Result(id, current, WaystoneNames.Reason.PLAYER_NAME_KEPT));
        return Optional.of(new Result(id, current, decision.reason()));
    }

    /**
     * "Name this waystone after the settlement": the nearest stone, which the player may edit under Waystones' own rules,
     * takes the settlement's collision-safe name, replacing its current name because they asked. Its id, owner, global
     * flag and activations are unchanged.
     */
    public static Result useSettlementName(ServerPlayer player) {
        var server = player.getServer();
        dev.otectus.mcakingdoms.interaction.Keyed.require(status().ready(), "waystones.mcakingdoms.refusal.unavailable", "Settlement names for waystones are not available on this server.");
        var stone = nearest(player).orElseThrow(() -> dev.otectus.mcakingdoms.interaction.Keyed.refuse("waystones.mcakingdoms.refusal.none_near",
                "Stand within %s blocks of a waystone.", (int) NEAR));
        dev.otectus.mcakingdoms.interaction.Keyed.require(access.mayEdit(player, stone), "waystones.mcakingdoms.refusal.not_yours",
                "Waystones does not let you rename that waystone (it is someone else's, or global).");
        var data = WaystonesNamingData.get(server);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.writable(), "waystones.mcakingdoms.refusal.read_only", "The waystone naming records are kept read-only on this server.");
        var decision = decide(server, stone);
        var p = decision.proposal().orElseThrow(() -> dev.otectus.mcakingdoms.interaction.Keyed.refuse("waystones.mcakingdoms.refusal." + decision.reason().name().toLowerCase(Locale.ROOT),
                reasonText(decision.reason())));
        long now = server.overworld().getGameTime();
        var entry = data.entry(access.id(stone)).orElseGet(() -> fresh(stone, now))
                .named(p.settlement().id(), p.source(), p.base(), p.assignment().name(), p.assignment().number(), Stage.ASSIGNED, now);
        dev.otectus.mcakingdoms.interaction.Keyed.require(data.commit(server, List.of(entry)), "waystones.mcakingdoms.refusal.save_failed",
                "The waystone naming records could not be saved, so nothing changed.");
        access.rename(server, stone, p.assignment().name());
        return new Result(access.id(stone), p.assignment().name(), WaystoneNames.Reason.NAMED);
    }

    /** English for a reason; the bundled translations replace it. */
    public static String reasonText(WaystoneNames.Reason reason) {
        return switch (reason) {
            case NAMED -> "It carries its settlement's name.";
            case OUTSIDE_SETTLEMENT -> "It is not inside a recognized settlement, so it keeps Waystones' own name.";
            case WAITING_FOR_DISCOVERY -> "It waits a short while for the settlement around it to be recognized.";
            case PLAYER_NAME_KEPT -> "It has a name a player chose or kept; that name is never changed automatically.";
            case NOT_A_WAYSTONE -> "Sharestones, warp plates and portstones keep their own names.";
            case UNUSABLE_NAME -> "The settlement's name cannot be used for a waystone.";
            case NO_FREE_NAME -> "Every numbered form of the settlement's name is already used by another waystone.";
            case PROVIDER_UNSUPPORTED -> "The installed Waystones is not the version this integration is tested with.";
            case RECORDS_READ_ONLY -> "The waystone naming records are kept read-only on this server.";
            case PENDING_FULL -> "Too many new waystones are waiting for their settlement; this one keeps Waystones' own name.";
            case UNRESOLVED -> "Its name after a restart could not be attributed, so it is left as it is.";
            case OTHER_SETTLEMENT_OFF -> "It stands in another mod's settlement, and names from other mods' settlements are turned off.";
        };
    }

    /**
     * {@code /kingdoms waystones backfill}: every registered normal stone that is still unnamed and inside a settlement is
     * eligible; named stones are never eligible (an unknown historical name is a player's until shown otherwise). A dry
     * run counts reasons only; applying names at most {@code limit} stones, so a large world is done in steps.
     */
    public static Map<WaystoneNames.Reason, Integer> backfill(MinecraftServer server, boolean apply, int limit) {
        var counts = new EnumMap<WaystoneNames.Reason, Integer>(WaystoneNames.Reason.class);
        if (access == null) { counts.put(WaystoneNames.Reason.PROVIDER_UNSUPPORTED, 1); return counts; }
        var data = WaystonesNamingData.get(server);
        if (!data.writable()) { counts.put(WaystoneNames.Reason.RECORDS_READ_ONLY, 1); return counts; }
        int applied = 0;
        var stones = access.all(server).limit(REGISTRY_LIMIT).toList();
        // One index of every name in use for the whole pass (VAL-01: no full registry read per stone), counted so that a
        // stone's own name and reservation can be left out of its own check; each proposal joins it, as apply would.
        var used = new HashMap<String, Integer>();
        for (Object s : stones) used.merge(WaystoneNames.key(access.name(s)), 1, Integer::sum);
        for (var e : data.entries()) if (e.stage().reserves()) used.merge(WaystoneNames.key(e.name()), 1, Integer::sum);
        for (Object stone : stones) {
            WaystoneNames.Reason reason;
            if (!access.normal(stone)) reason = WaystoneNames.Reason.NOT_A_WAYSTONE;
            else if (access.hasName(stone) || detached(data, access.id(stone))) reason = WaystoneNames.Reason.PLAYER_NAME_KEPT;
            else {
                var own = new HashMap<String, Integer>();
                own.merge(WaystoneNames.key(access.name(stone)), 1, Integer::sum);
                data.entry(access.id(stone)).filter(e -> e.stage().reserves()).ifPresent(e -> own.merge(WaystoneNames.key(e.name()), 1, Integer::sum));
                var decision = decide(server, stone, key -> used.getOrDefault(key, 0) - own.getOrDefault(key, 0) > 0);
                reason = decision.reason();
                if (decision.proposal().isPresent()) {
                    var p = decision.proposal().get();
                    used.merge(WaystoneNames.key(p.assignment().name()), 1, Integer::sum);
                    if (apply && applied < limit) {
                        long now = server.overworld().getGameTime();
                        var entry = data.entry(access.id(stone)).orElseGet(() -> fresh(stone, now))
                                .named(p.settlement().id(), p.source(), p.base(), p.assignment().name(), p.assignment().number(), Stage.ASSIGNED, now);
                        if (data.commit(server, List.of(entry))) { access.rename(server, stone, p.assignment().name()); applied++; }
                    }
                }
            }
            counts.merge(reason, 1, Integer::sum);
        }
        return counts;
    }

    /** The binding, for the travel rule; null when Waystones is absent or unsupported. */
    static WaystonesAccess accessOrNull() {
        return access;
    }

    /** Test seam: whether the binding is in place. */
    public static boolean bound() {
        return access != null;
    }
}
