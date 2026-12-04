package dev.otectus.mcakingdoms.realm;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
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

    private static final Map<MinecraftServer, Set<Long>> LOADED_CHUNKS = new ConcurrentHashMap<>();
    private static final Map<String, Long> PAUSED = new ConcurrentHashMap<>();
    private static final Map<String, String> FAILURES = new ConcurrentHashMap<>();
    private static volatile long lastPassNanos, worstPassNanos;
    private static volatile boolean started;

    public static Map<String, String> failures() { return Map.copyOf(FAILURES); }
    public static long lastPassMicros() { return lastPassNanos / 1_000; }
    public static long worstPassMicros() { return worstPassNanos / 1_000; }

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        PAUSED.clear();
        FAILURES.clear();
        worstPassNanos = 0;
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
        } catch (RuntimeException failure) {
            LogUtils.getLogger().error("[MCA: Kingdoms] Living Realms could not start its records; the simulation waits", failure);
        }
        started = true;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        PopulationService.clear(event.getServer());
        dev.otectus.mcakingdoms.api.realms.KingdomsRealmsApi.detach(event.getServer());
        JusticeService.clear();
        TownsteadCooperation.clear();
        LOADED_CHUNKS.remove(event.getServer());
        started = false;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !started) return;
        MinecraftServer server = event.getServer();
        RealmStore store;
        try { store = RealmStore.get(server); } catch (RuntimeException notReady) { return; }
        if (!store.writable()) return;
        store.tickClock();
        int interval = RealmConfig.get(RealmConfig.SCHEDULER_INTERVAL, 20);
        if (server.getTickCount() % interval != 3) return;
        if (server.getTickCount() % 100 == 3 && RealmConfig.enabled()) {
            try { RealmService.enroll(server, RealmConfig.get(RealmConfig.ENROLLMENT_BATCH, 4)); }
            catch (RuntimeException failure) { fail("enrollment", failure); }
        }
        long start = System.nanoTime();
        try {
            Effects fx = store.pass(server, s -> pass(server, s));
            fx.run(server);
        } catch (RuntimeException failure) {
            // The pass was rolled back; the failing subsystem was paused inside pass().
        }
        publishNews(server, store.read());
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

    static void step(String system, Step step) {
        if (paused(system)) return;
        try {
            step.run();
        } catch (RuntimeException failure) {
            fail(system, failure);
            throw failure;
        }
    }

    /** One scheduler pass inside one commit. Systems that are switched off still allow settlement of what exists. */
    static Effects pass(MinecraftServer server, RealmState s) {
        Effects fx = new Effects();
        boolean on = RealmConfig.enabled();
        step("people", () -> PopulationAccess.sightings(server, s));
        // An arrival adds the entity to the world inside the pass, so a pass that moved anyone is written at once.
        step("travel", () -> { if (TravelService.tick(server, s)) { fx.changed(); fx.later(srv -> { }); } });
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
            UUID id = ids.get((int) ((cursor + i) % ids.size()));
            var view = kingdoms.getSettlement(id).orElse(null);
            var life = s.life.get(id);
            if (view == null || life == null) continue;
            SettlementAccess.daily(server, s, view, life, fx);
        }
        s.cursors.put("settlements", (cursor + budget) % Math.max(1, ids.size()));
    }

    static void journals(MinecraftServer server, RealmState s, Effects fx) {
        Set<Long> loaded = LOADED_CHUNKS.get(server);
        if (loaded == null || loaded.isEmpty() || s.worldEdits.isEmpty()) { if (loaded != null) loaded.clear(); return; }
        List<Long> batch = new ArrayList<>(loaded);
        loaded.clear();
        for (ServerLevel level : server.getAllLevels())
            for (long chunk : batch) if (ProductionAccess.journal(level, s, chunk)) fx.changed();
    }

    // ---- world hooks --------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void chunkLoaded(ChunkEvent.Load event) {
        if (event.getLevel() instanceof ServerLevel level)
            LOADED_CHUNKS.computeIfAbsent(level.getServer(), k -> ConcurrentHashMap.newKeySet()).add(event.getChunk().getPos().toLong());
    }

    /** A completed Overworld save confirms journeys and arrivals recorded before it. */
    @SubscribeEvent
    public static void saved(LevelEvent.Save event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD || !started) return;
        MinecraftServer server = level.getServer();
        RealmStore store = RealmStore.get(server);
        if (!store.writable() || store.read().travel.isEmpty()) return;
        boolean pending = store.read().travel.values().stream().anyMatch(t -> t.state.equals(TravelService.PACKING) || t.state.equals(TravelService.ARRIVING));
        if (!pending) return;
        try { store.commit(server, "travel-saved", s -> { TravelService.confirmAfterSave(s); return null; }); }
        catch (RuntimeException failure) { fail("travel", failure); }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void hurt(LivingHurtEvent event) {
        if (PopulationService.protect(event.getEntity(), event.getSource())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void died(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (!(entity.level() instanceof ServerLevel level) || event.isCanceled() || !started) return;
        MinecraftServer server = level.getServer();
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
        PopulationService.observe(entity);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void broken(BlockEvent.BreakEvent event) {
        if (event.isCanceled() || !(event.getLevel() instanceof ServerLevel level) || !started) return;
        var block = event.getState().getBlock();
        try {
            if (block instanceof RealmBlocks.StoreBlock) CustodyService.anchorBroken(level.getServer(), level, event.getPos());
            if (block instanceof RealmBlocks.CellBlock) JusticeService.cellBroken(level.getServer(), level, event.getPos());
        } catch (RuntimeException failure) {
            fail("anchors", failure);
        }
    }

    @SubscribeEvent
    public static void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !started) return;
        MinecraftServer server = player.getServer();
        try {
            FiscalService.migrateOnLogin(server, player);
            FiscalService.digest(server, player).forEach(player::sendSystemMessage);
        } catch (RuntimeException failure) {
            fail("login", failure);
        }
    }

    // ---- access to package-private service passes (keeps the services' surface small) ---------------------------------

    static final class PopulationAccess { static void sightings(MinecraftServer server, RealmState s) { WorldAccess.sightings(server, s); } }
    static final class ProductionAccess {
        static void run(MinecraftServer server, RealmState s, Effects fx) { WorldAccess.production(server, s, fx); }
        static boolean journal(ServerLevel level, RealmState s, long chunk) { return ProductionService.applyJournal(level, s, chunk); }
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
