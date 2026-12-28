package dev.otectus.mcakingdoms.realm;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.perf.KingdomsTiming;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.world.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Living Realms runtime on the FORGE bus: the simulation clock (advanced only by real server ticks), the bounded
 * scheduler pass, and the world hooks (deaths, deprivation damage, chunk loads, saves, anchor breaks, logins). Each
 * subsystem runs inside one pass commit; a subsystem that throws rolls the pass back and is paused for a few minutes
 * (reported in Server health) so it cannot stall the others.
 */
public final class RealmRuntime {
    private RealmRuntime() {
    }

    /** Chunks loaded since the last journal step, by dimension id (0.4.1: the same X/Z in two dimensions are two chunks). */
    private static final Map<MinecraftServer, Map<String, Set<Long>>> LOADED_CHUNKS = new ConcurrentHashMap<>();
    /** The chunks the running pass took from {@link #LOADED_CHUNKS}; offered again if that pass is rolled back. */
    private static final Map<MinecraftServer, Map<String, Set<Long>>> JOURNAL_IN_FLIGHT = new ConcurrentHashMap<>();
    private static final Map<String, Long> PAUSED = new ConcurrentHashMap<>();
    private static final Map<String, String> FAILURES = new ConcurrentHashMap<>();
    private static volatile long lastPassNanos, worstPassNanos;
    private static volatile boolean started;

    public static Map<String, String> failures() { return Map.copyOf(FAILURES); }
    public static long lastPassMicros() { return lastPassNanos / 1_000; }
    public static long worstPassMicros() { return worstPassNanos / 1_000; }

    private static final Set<MinecraftServer> DORMANT = ConcurrentHashMap.newKeySet();

    private static boolean activeOrExisting(MinecraftServer server) {
        return RealmConfig.enabled() || RealmStore.existsOnDisk(server);
    }

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        PAUSED.clear();
        FAILURES.clear();
        worstPassNanos = 0;
        if (!activeOrExisting(server)) {
            DORMANT.add(server);
            started = true;
            return;
        }
        DORMANT.remove(server);
        RealmStore store = RealmStore.get(server);
        dev.otectus.mcakingdoms.api.realms.KingdomsRealmsApi.attach(server, new RealmsApiImpl(server));
        lastNews = store.read().news.isEmpty() ? null : store.read().news.get(store.read().news.size() - 1).id;
        if (!store.writable()) { started = true; return; }
        try {
            store.commit(server, "start", s -> {
                if (s.epoch < 0) {
                    s.epoch = s.clock;
                    // A world younger than three days counts as new: its first realms may receive the finite founding provision.
                    s.cursors.put("newWorld", server.overworld().getGameTime() < 3 * RealmState.DAY ? 1L : 0L);
                }
                var currency = CurrencyResolver.resolve();
                s.currencies.putIfAbsent(currency.currency().id, currency.currency());
                s.cursors.put("currency.reason." + currency.currency().id, (long) currency.reason().hashCode());
                TravelService.startRun(s);
                WorldAccess.reconcileCompanions(s);
                return null;
            });
            EventGate.resume(server, store.read());
            dev.otectus.mcakingdoms.core.OptionalRealmsHook.get().onRealmsReattached(server);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("[MCA: Kingdoms] Living Realms could not start its records; the simulation waits", failure);
        }
        started = true;
    }

    /** Runs strictly after MCA Capitals' NORMAL-priority ServerStartedEvent loader so Capitals records are populated first. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void startedCapitalsSync(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (!started || DORMANT.contains(server)) return;
        try {
            dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).reconcileNow(true);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] Post-start Capitals/Living Realms reconciliation failed", failure);
        }
    }

    /** Before the final save, while the levels are loaded: queued pass writes finish and their world effects run (0.4.1). */
    @SubscribeEvent
    public static void stopping(net.minecraftforge.event.server.ServerStoppingEvent event) {
        if (!started || DORMANT.contains(event.getServer())) return;
        try {
            RealmStore store = RealmStore.get(event.getServer());
            if (store.writable()) store.settle(event.getServer(), true);
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("[MCA: Kingdoms] Living Realms could not finish its queued writes before stopping", failure);
        }
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        DORMANT.remove(event.getServer());
        PopulationService.clear(event.getServer());
        ProductionService.clearSurveys();
        dev.otectus.mcakingdoms.api.realms.KingdomsRealmsApi.detach(event.getServer());
        JusticeService.clear();
        EventGate.clear();
        WarService.clear(event.getServer());
        FiscalService.clearAmbient();
        TownsteadCooperation.clear();
        LOADED_CHUNKS.remove(event.getServer());
        JOURNAL_IN_FLIGHT.remove(event.getServer());
        started = false;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !started || DORMANT.contains(event.getServer())) return;
        long timed = KingdomsTiming.begin();
        try {
            tick(event.getServer());
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_TICK, timed);
        }
    }

    private static void tick(MinecraftServer server) {
        RealmStore store;
        try { store = RealmStore.get(server); } catch (RuntimeException notReady) { return; }
        if (!store.writable()) return;
        // 0.4.1: world effects of earlier passes run as soon as their pass is on disk (written in the background), and
        // records-only changes are written within a short while.
        store.runConfirmedEffects(server);
        store.writeIfDue(server);
        long clock = KingdomsTiming.begin();
        try {
            store.tickClock();
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_CLOCK, clock);
        }
        int interval = RealmConfig.get(RealmConfig.SCHEDULER_INTERVAL, 20);
        if (server.getTickCount() % interval != 3) return;
        if (server.getTickCount() % 100 == 3 && RealmConfig.enabled()) {
            long enroll = KingdomsTiming.begin();
            try { RealmService.enroll(server, RealmConfig.get(RealmConfig.ENROLLMENT_BATCH, 4)); }
            catch (RuntimeException failure) { fail("enrollment", failure); }
            finally { KingdomsTiming.end(KingdomsTiming.Section.REALM_ENROLL, enroll); }
        }
        long start = System.nanoTime();
        try {
            long timed = KingdomsTiming.begin();
            Effects fx;
            try {
                KingdomsTiming.count(KingdomsTiming.Counter.REALM_PASSES, 1);
                fx = store.schedulerPass(server, s -> pass(server, s));
                JOURNAL_IN_FLIGHT.remove(server);
            } catch (RuntimeException rolledBack) {
                // The journal edits of chunks this pass took are owed again: their chunks are still loaded or will load again.
                var taken = JOURNAL_IN_FLIGHT.remove(server);
                if (taken != null) taken.forEach((dimension, chunks) -> loadedChunks(server, dimension).addAll(chunks));
                throw rolledBack;
            } finally {
                KingdomsTiming.end(KingdomsTiming.Section.REALM_PASS, timed);
            }
            // The pass's world effects wait for its write (runConfirmedEffects); its polls do not.
            fx.runPolls(server);
            store.runConfirmedEffects(server);
        } catch (RuntimeException failure) {
            // The pass was rolled back; the failing subsystem was paused inside pass().
        }
        long news = KingdomsTiming.begin();
        try {
            publishNews(server, store.read());
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_NEWS, news);
        }
        lastPassNanos = System.nanoTime() - start;
        worstPassNanos = Math.max(worstPassNanos, lastPassNanos);
    }

    private static volatile UUID lastNews;

    /** Posts each newly committed public news entry once to add-on observers ({@code RealmNewsEvent}). */
    static void publishNews(MinecraftServer server, RealmState s) {
        if (s.news.isEmpty()) return;
        int from = 0;
        if (lastNews != null) {
            for (int i = s.news.size() - 1; i >= 0; i--) if (s.news.get(i).id.equals(lastNews)) { from = i + 1; break; }
        }
        for (int i = from; i < s.news.size(); i++) {
            var n = s.news.get(i);
            if (n.visibility == dev.otectus.mcakingdoms.realm.model.Conflict.Visibility.PUBLIC)
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new dev.otectus.mcakingdoms.api.realms.RealmNewsEvent(server, n.id, n.realm, n.key, n.args));
        }
        lastNews = s.news.get(s.news.size() - 1).id;
    }

    static void fail(String system, Throwable failure) {
        PAUSED.put(system, System.currentTimeMillis() + 5 * 60_000L);
        if (FAILURES.put(system, failure.toString()) == null)
            LogUtils.getLogger().error("[MCA: Kingdoms] Living Realms subsystem '{}' failed and is paused for five minutes; its records are unchanged", system, failure);
    }

    static boolean paused(String system) {
        Long until = PAUSED.get(system);
        if (until == null) return false;
        if (System.currentTimeMillis() >= until) { PAUSED.remove(system); return false; }
        return true;
    }

    interface Step { void run(); }

    /** The effects of the pass being run, for the opt-in timing's attribution of durable passes. */
    private static final ThreadLocal<Effects> PASS_EFFECTS = new ThreadLocal<>();

    static void step(String system, Step step) {
        if (paused(system)) return;
        long timed = KingdomsTiming.begin();
        Effects fx = PASS_EFFECTS.get();
        int before = fx == null ? 0 : fx.pending();
        try {
            step.run();
        } catch (RuntimeException failure) {
            fail(system, failure);
            throw failure;
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.step(system), timed);
            if (fx != null && fx.pending() > before && KingdomsTiming.enabled()) KingdomsTiming.note("effects from step " + system);
        }
    }

    /** One scheduler pass inside one commit. Systems that are switched off still allow settlement of what exists. */
    static Effects pass(MinecraftServer server, RealmState s) {
        Effects fx = new Effects();
        PASS_EFFECTS.set(fx);
        boolean on = RealmConfig.enabled();
        step("treasury_backfill", () -> TreasuryResolver.backfillPassInCommit(server, s, RealmConfig.get(RealmConfig.SETTLEMENTS_PER_PASS, 4), fx));
        step("people", () -> PopulationAccess.sightings(server, s));
        // An arrival queues entity creation into fx so nothing enters the world if the disk write fails.
        step("travel", () -> { if (TravelService.tick(server, s, fx)) fx.changed(); });
        step("journal", () -> journals(server, s, fx));
        if (on) step("settlements", () -> settlements(server, s, fx));
        if (on && RealmConfig.get(RealmConfig.PRODUCTION, true)) step("production", () -> ProductionAccess.run(server, s, fx));
        step("trade", () -> TradeAccess.pass(server, s, fx));
        step("diplomacy", () -> DiplomacyAccess.pass(server, s, fx));
        step("fiscal", () -> FiscalAccess.pass(server, s, fx));
        step("justice", () -> JusticeAccess.pass(server, s, fx));
        step("jobs", () -> JobAccess.pass(s, fx));
        if (on) step("construction", () -> ConstructionAccess.pass(server, s, fx));
        step("war", () -> WarAccess.pass(server, s, fx));
        step("missions", () -> CovertAccess.pass(server, s, fx));
        if (on) step("events", () -> EventAccess.pass(server, s, fx));
        if (on) step("rulers", () -> PlannerAccess.pass(server, s, fx));
        step("companions", () -> WorldAccess.companions(server, s, fx));
        return fx;
    }

    /** Settlement accounting: round-robin, a bounded number per pass, each at most once per simulation day. */
    static void settlements(MinecraftServer server, RealmState s, Effects fx) {
        List<UUID> ids = new ArrayList<>(s.life.keySet());
        if (ids.isEmpty()) return;
        int budget = RealmConfig.get(RealmConfig.SETTLEMENTS_PER_PASS, 4);
        long cursor = s.cursors.getOrDefault("settlements", 0L);
        var kingdoms = McaKingdomsApi.get(server);
        for (int i = 0; i < Math.min(budget, ids.size()); i++) {
            KingdomsTiming.count(KingdomsTiming.Counter.SETTLEMENTS_EXAMINED, 1);
            UUID id = ids.get((int) ((cursor + i) % ids.size()));
            var view = kingdoms.getSettlement(id).orElse(null);
            var life = s.life.get(id);
            if (view == null || life == null) continue;
            SettlementAccess.daily(server, s, view, life, fx);
        }
        s.cursors.put("settlements", (cursor + budget) % Math.max(1, ids.size()));
    }

    /**
     * Applies the world edits owed to chunks loaded since the last pass (0.4.1): the loaded chunks are kept per dimension and
     * the owed edits are visited once, instead of every edit for every loaded chunk in every dimension. An edit applies when
     * its own dimension's chunk loaded and is still loaded; edits of a chunk that unloaded again wait for its next load.
     */
    static void journals(MinecraftServer server, RealmState s, Effects fx) {
        Map<String, Set<Long>> loaded = LOADED_CHUNKS.get(server);
        if (loaded == null) return;
        if (s.worldEdits.isEmpty()) { loaded.clear(); return; }
        Map<String, it.unimi.dsi.fastutil.longs.LongSet> batch = new HashMap<>();
        Map<String, Set<Long>> taken = new HashMap<>();
        int chunks = 0;
        for (var entry : loaded.entrySet()) {
            Set<Long> pending = entry.getValue();
            if (pending.isEmpty()) continue;
            var id = net.minecraft.resources.ResourceLocation.tryParse(entry.getKey());
            ServerLevel level = id == null ? null : server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, id));
            List<Long> drained = new ArrayList<>();
            for (long chunk : pending) {
                int x = net.minecraft.world.level.ChunkPos.getX(chunk), z = net.minecraft.world.level.ChunkPos.getZ(chunk);
                // A chunk still loading stays pending for a later pass (never waited for); an unloaded one is dropped,
                // and its next load offers it again.
                if (level != null && !dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, x, z)
                        && dev.otectus.mcakingdoms.settlement.LoadedChunks.scheduled(level, x, z)) continue;
                drained.add(chunk);
            }
            pending.removeAll(drained);
            if (drained.isEmpty()) continue;
            batch.put(entry.getKey(), new it.unimi.dsi.fastutil.longs.LongOpenHashSet(drained));
            taken.put(entry.getKey(), new HashSet<>(drained));
            chunks += drained.size();
        }
        if (batch.isEmpty()) return;
        JOURNAL_IN_FLIGHT.put(server, taken);
        KingdomsTiming.count(KingdomsTiming.Counter.JOURNAL_CHUNKS, chunks);
        if (ProductionAccess.journal(server, s, batch, fx)) fx.changed();
    }

    private static Set<Long> loadedChunks(MinecraftServer server, String dimension) {
        return LOADED_CHUNKS.computeIfAbsent(server, k -> new ConcurrentHashMap<>()).computeIfAbsent(dimension, k -> ConcurrentHashMap.newKeySet());
    }

    // ---- world hooks --------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void chunkLoaded(ChunkEvent.Load event) {
        if (!(event.getLevel() instanceof ServerLevel level) || DORMANT.contains(level.getServer())) return;
        long timed = KingdomsTiming.begin();
        try {
            loadedChunks(level.getServer(), level.dimension().location().toString()).add(event.getChunk().getPos().toLong());
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.CHUNK_LOAD, timed);
        }
    }

    /** A completed dimension save confirms journeys packed from that dimension and arrivals targeting it. */
    @SubscribeEvent
    public static void saved(LevelEvent.Save event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !started || DORMANT.contains(level.getServer())) return;
        long timed = KingdomsTiming.begin();
        try {
            saved(level.getServer(), level.dimension().location().toString());
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_SAVE_HOOK, timed);
        }
    }

    private static void saved(MinecraftServer server, String dimension) {
        RealmStore store = RealmStore.get(server);
        if (!store.writable() || store.read().travel.isEmpty()) return;
        boolean pending = store.read().travel.values().stream().anyMatch(t -> {
            if (t.state.equals(TravelService.ARRIVING)) return dimension.equals(t.dimension);
            if (!t.state.equals(TravelService.PACKING)) return false;
            var person = store.read().people.get(t.person);
            String origin = person == null || person.lastDimension == null || person.lastDimension.isEmpty()
                    ? t.dimension : person.lastDimension;
            return dimension.equals(origin);
        });
        if (!pending) return;
        try { store.commitSoon(server, "travel-saved", s -> { TravelService.confirmAfterSave(s, dimension); return null; }); }
        catch (RuntimeException failure) { fail("travel", failure); }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hurt(LivingHurtEvent event) {
        if (event.getEntity().getServer() != null && DORMANT.contains(event.getEntity().getServer())) return;
        long timed = KingdomsTiming.begin();
        try {
            if (PopulationService.protect(event.getEntity(), event.getSource())) event.setCanceled(true);
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_HURT, timed);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void died(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level) || event.isCanceled() || !started || DORMANT.contains(level.getServer())) return;
        long timed = KingdomsTiming.begin();
        try {
            died(event, entity, level.getServer());
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.REALM_DEATH, timed);
        }
    }

    private static void died(LivingDeathEvent event, LivingEntity entity, MinecraftServer server) {
        RealmStore store = RealmStore.get(server);
        if (!store.writable()) return;
        RealmState state = store.read();
        UUID dead = entity.getUUID();
        boolean known = state.people.containsKey(dead) || state.armies.values().stream().anyMatch(a -> a.roster.contains(dead) || a.units.containsKey(dead))
                || state.missions.values().stream().anyMatch(m -> dead.equals(m.target.id) || m.operatives.contains(dead));
        if (!known) return;
        var killer = event.getSource().getEntity();
        UUID by = killer == null ? null : killer.getUUID();
        try {
            Effects fx = store.commit(server, "death", s -> {
                Effects effects = new Effects();
                var p = s.people.get(dead);
                if (p != null && !(entity instanceof ServerPlayer)) { p.status = Society.PersonStatus.DECEASED; p.lease = null; }
                WarService.death(s, dead);
                CovertService.killed(s, dead, by, effects);
                return effects;
            });
            fx.run(server);
        } catch (RuntimeException failure) {
            fail("deaths", failure);
        }
    }

    @SubscribeEvent
    public static void livingTick(LivingEvent.LivingTickEvent event) {
        LivingEntity entity = event.getEntity();
        if (!(entity instanceof Villager) || entity.level().isClientSide() || Math.floorMod(entity.tickCount + entity.getId(), 200) != 0) return;
        if (entity.getServer() != null && DORMANT.contains(entity.getServer())) return;
        long timed = KingdomsTiming.begin();
        try {
            KingdomsTiming.count(KingdomsTiming.Counter.POPULATION_SIGHTINGS, 1);
            PopulationService.observe(entity);
        } finally {
            KingdomsTiming.end(KingdomsTiming.Section.POPULATION_OBSERVE, timed);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void placed(BlockEvent.EntityPlaceEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level) || !started || DORMANT.contains(level.getServer())) return;
        if (!(event.getEntity() instanceof net.minecraft.world.entity.player.Player)) return;
        try {
            PlacedBlocks.onPlayerPlaced(level, event.getPos(), event.getPlacedBlock());
        } catch (RuntimeException failure) {
            fail("placed_blocks", failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void broken(BlockEvent.BreakEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level) || !started || DORMANT.contains(level.getServer())) return;
        var block = event.getState().getBlock();
        try {
            PlacedBlocks.onBlockBroken(level, event.getPos());
            if (block instanceof dev.otectus.mcakingdoms.core.CustodyCompatBlocks.StoreBlock) CustodyService.anchorBroken(level.getServer(), level, event.getPos());
            if (block instanceof dev.otectus.mcakingdoms.core.CustodyCompatBlocks.CellBlock) JusticeService.cellBroken(level.getServer(), level, event.getPos());
        } catch (RuntimeException failure) {
            fail("anchors", failure);
        }
    }

    @SubscribeEvent
    public static void settlementRenamed(dev.otectus.mcakingdoms.api.event.SettlementRenamedEvent event) {
        MinecraftServer server = net.minecraftforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread() || !started || DORMANT.contains(server)) return;
        RealmService.onSettlementRenamed(server, event.settlement().id(), event.oldName(), event.settlement().displayName());
    }

    @SubscribeEvent
    public static void politicalCommitted(dev.otectus.mcakingdoms.api.politics.PoliticalCommittedEvent event) {
        MinecraftServer server = event.server();
        if (server == null || !server.isSameThread() || !started || DORMANT.contains(server)) return;
        RealmService.reconcilePolitics(server, event.notice().kingdom());
    }

    @SubscribeEvent
    public static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !started || DORMANT.contains(player.getServer())) return;
        MinecraftServer server = player.getServer();
        try {
            PlacedBlocks.syncPlayerHome(player);
            FiscalService.migrateOnLogin(server, player);
            FiscalService.deliverLoginDigest(server, player);
        } catch (RuntimeException failure) {
            fail("login", failure);
        }
    }

    @SubscribeEvent
    public static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !started || DORMANT.contains(player.getServer())) return;
        try {
            PlacedBlocks.syncPlayerHome(player);
        } catch (RuntimeException failure) {
            fail("logout", failure);
        }
    }

    // ---- access to package-private service passes (keeps the services' surface small) ---------------------------------

    static final class PopulationAccess { static void sightings(MinecraftServer server, RealmState s) { WorldAccess.sightings(server, s); } }
    static final class ProductionAccess {
        static void run(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.production(server, s, fx); }
        static boolean journal(MinecraftServer server, RealmState s, Map<String, it.unimi.dsi.fastutil.longs.LongSet> chunks, Effects fx) { return ProductionService.applyJournal(server, s, chunks, fx); }
    }
    static final class TradeAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.trade(server, s, fx); } }
    static final class DiplomacyAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.diplomacy(server, s, fx); } }
    static final class FiscalAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.fiscal(server, s, fx); } }
    static final class JusticeAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.justice(server, s, fx); } }
    static final class JobAccess { static void pass(RealmState s, Effects fx) { WorldAccess.jobs(s, fx); } }
    static final class ConstructionAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.construction(server, s, fx); } }
    static final class WarAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.war(server, s, fx); } }
    static final class CovertAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.covert(server, s, fx); } }
    static final class EventAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.events(server, s, fx); } }
    static final class PlannerAccess { static void pass(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.planner(server, s, fx); } }
    static final class SettlementAccess {
        static void daily(MinecraftServer server, RealmState s, dev.otectus.mcakingdoms.api.SettlementView v, Society.Life life, Effects fx) { WorldAccess.daily(server, s, v, life, fx); }
    }
}
