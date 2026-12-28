package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;

import java.util.UUID;

/** The scheduler's entry points into the world services (one pass, one commit; see {@code RealmRuntime}). */
public final class WorldAccess {
    private WorldAccess() {
    }

    public static void sightings(MinecraftServer server, RealmState s) { PopulationService.applySightings(server, s); }
    public static void production(MinecraftServer server, RealmState s, Effects fx) { ProductionService.run(server, s, RealmConfig.get(RealmConfig.PRODUCTION_BUDGET, 12), fx); }
    public static void trade(MinecraftServer server, RealmState s, Effects fx) { TradeService.pass(server, s, fx); }
    public static void diplomacy(MinecraftServer server, RealmState s, Effects fx) { DiplomacyService.pass(server, s, fx); }
    public static void fiscal(MinecraftServer server, RealmState s, Effects fx) { FiscalService.pass(server, s, fx); }
    public static void justice(MinecraftServer server, RealmState s, Effects fx) { JusticeService.pass(server, s, fx); }
    public static void jobs(RealmState s, Effects fx) { JobService.pass(s, fx); }
    public static void construction(MinecraftServer server, RealmState s, Effects fx) { ConstructionService.pass(server, s, fx); ConstructionService.foundings(server, s, fx); }
    public static void war(MinecraftServer server, RealmState s, Effects fx) { WarService.pass(server, s, fx); }
    public static void covert(MinecraftServer server, RealmState s, Effects fx) { CovertService.pass(server, s, fx); }
    public static void events(MinecraftServer server, RealmState s, Effects fx) { EventGate.pass(server, s, fx); }
    public static void planner(MinecraftServer server, RealmState s, Effects fx) { RulerPlanner.pass(server, s, fx); }
    public static void companions(MinecraftServer server, RealmState s, Effects fx) { TownsteadCooperation.pass(server, s, fx); WorkerJobs.pass(server, s, fx); CrimeEnforcement.pass(server, s, fx); }
    public static void reconcileCompanions(RealmState s) { TownsteadCooperation.reconcileAtStart(s); WorkerJobs.reconcileAtStart(s); }

    /**
     * A settlement's turn: surveys while loaded, standing work orders, and once per simulation day its census, needs,
     * emigration and limited immigration.
     */
    public static void daily(MinecraftServer server, RealmState s, SettlementView v, Society.Life life, Effects fx) {
        UUID realm = s.sovereignty.get(v.id());
        ProductionService.surveys(server, s, v);
        ProductionService.standingOrders(s, v.id(), realm);
        if (s.clock < life.nextAccounting) return;
        life.nextAccounting = s.clock + RealmState.DAY;
        life.lastAccounting = s.clock;
        PopulationService.census(server, s, v, life);
        PopulationService.accountNeeds(server, s, v, life);
        OccupationService.pass(server, s, v.id(), fx);
        fx.changed();
        var emigration = PopulationService.planEmigration(server, s, v, life);
        if (emigration.isPresent()) {
            var t = emigration.get();
            ServerLevel level = server.getLevel(v.dimension());
            if (level != null && level.getEntity(t.person) instanceof Mob mob) {
                TravelService.journal(s, t, mob);
                life.emigrated++;
                s.news(realm, "realm.mcakingdoms.news.emigrated", dev.otectus.mcakingdoms.realm.model.Conflict.Visibility.PUBLIC, "emig|" + t.person,
                        RealmService.personNameFromState(s, t.person), v.displayName());
                fx.later(srv -> TravelService.leave(mob));
            }
        }
        if (PopulationService.immigrationDue(s, life, v.id())) {
            ServerLevel level = server.getLevel(v.dimension());
            if (level != null && dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, v.anchor())) {
                UUID settlement = v.id();
                fx.later(srv -> PopulationService.spawnImmigrant(level, v.anchor()).ifPresent(id -> RealmService.store(srv).stage(st -> {
                    var lf = st.life.get(settlement);
                    if (lf != null) {
                        lf.immigrationBudget = Math.max(0, lf.immigrationBudget - 1);
                        lf.immigrated++;
                    }
                    var p = new Society.Person();
                    p.id = id;
                    p.settlement = settlement;
                    p.generated = true;
                    p.bornAt = st.clock;
                    p.known = true;
                    st.people.putIfAbsent(id, p);
                    st.news(st.sovereignty.get(settlement), "realm.mcakingdoms.news.immigrant", dev.otectus.mcakingdoms.realm.model.Conflict.Visibility.PUBLIC, "imm|" + id, v.displayName());
                    return null;
                })));
            }
        }
    }
}
