package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.townstead.TownsteadCapability;
import dev.otectus.mcakingdoms.api.townstead.TownsteadNeedLevelView;
import dev.otectus.mcakingdoms.api.townstead.TownsteadVillageLifeView;
import dev.otectus.mcakingdoms.compat.townstead.TownsteadBackend;
import dev.otectus.mcakingdoms.compat.townstead.TownsteadRealmBridge;
import dev.otectus.mcakingdoms.realm.model.Companions;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Living Realms and Townstead (docs/Living-Realms-Companion-Contracts.md, Townstead), through Townstead's public api.v1
 * only. One owner for each concern, never two engines for one villager:
 *
 * <ul>
 *   <li><b>Needs:</b> Townstead owns each villager's hunger, thirst and energy. Kingdoms consumes nothing for them and
 *   reads the share of residents in crisis into the settlement's welfare, so grievance and productivity follow Townstead.</li>
 *   <li><b>Relief:</b> a realm's relief or granary store feeds villagers Townstead reports in hunger crisis. Each serving is
 *   one keyed transaction (settlement, day, villager): the food leaves the store in a durable commit, Townstead is asked
 *   once to add the hunger it restores, and the result is committed; a refusal refunds the food, and a serving found
 *   pending at start (the server stopped between the two commits, so Townstead's change was never saved either) is
 *   refunded too. A villager is never fed twice for one key.</li>
 *   <li><b>Execution leases:</b> while a villager serves a Kingdoms lease other than ordinary production (an army, a
 *   caravan, a mission, a building crew), Townstead's schedule is set aside (every hour idle) so its scheduler does not
 *   pull them away; the schedule they had is kept in the records and restored when the lease ends and they are loaded.</li>
 *   <li><b>Production:</b> a chain whose output an active Townstead work order of the same settlement already produces
 *   waits ({@code townstead_owns}): one producer per good and place.</li>
 *   <li><b>Unloaded residents:</b> Townstead's last record of a resident Kingdoms has not seen for a day decides whether
 *   they died while unloaded.</li>
 * </ul>
 */
public final class TownsteadCooperation {
    private TownsteadCooperation() {
    }

    static final int RELIEF_PER_SETTLEMENT_DAY = 8;
    /** Townstead turns one point of food nutrition into this many hunger points on its 0..100 scale. */
    static final double FOOD_SCALE = 3.5;
    static final String HUNGER = "hunger";

    public static boolean installed() {
        return ModList.get() != null && ModList.get().isLoaded("townstead");
    }

    // ---- needs (daily accounting) --------------------------------------------------------------------------------------

    /** Reads Townstead's village needs into the settlement's welfare (crisis share 0..100); false when Townstead had no reading. */
    static boolean readNeeds(MinecraftServer server, RealmState s, SettlementView v, Society.Life life) {
        Optional<TownsteadVillageLifeView> view = TownsteadRealmBridge.life(server, v.id());
        if (view.isEmpty() || view.get().coverage() == TownsteadVillageLifeView.Coverage.NONE) return false;
        life.hunger = crisisPercent(view.get(), HUNGER);
        life.thirst = crisisPercent(view.get(), "thirst");
        if (life.hunger > 0) PopulationService.grievance(s, life, Society.GrievanceKind.SHORTAGE, Math.min(40, 5 + life.hunger / 3), "townstead:" + life.hunger);
        else PopulationService.ease(life, Society.GrievanceKind.SHORTAGE, 5);
        if (life.thirst > 0) PopulationService.grievance(s, life, Society.GrievanceKind.THIRST, Math.min(30, 5 + life.thirst / 3), "townstead:" + life.thirst);
        else PopulationService.ease(life, Society.GrievanceKind.THIRST, 5);
        return true;
    }

    static int crisisPercent(TownsteadVillageLifeView view, String need) {
        var stat = view.need(need).or(() -> view.need("townstead:" + need)).orElse(null);
        if (stat == null || stat.simulation() != TownsteadVillageLifeView.NeedSummary.Simulation.SIMULATED || stat.sampled() <= 0) return 0;
        return (int) Math.min(100, (long) stat.inCrisis() * 100 / stat.sampled());
    }

    // ---- pass ------------------------------------------------------------------------------------------------------------

    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        if (!installed()) return;
        if (server.getTickCount() % 100 < 20) holds(server, s, fx);
        relief(server, s, fx);
    }

    /** At start: servings left pending were never applied in Townstead (its change was not saved either); refund them. */
    public static void reconcileAtStart(RealmState s) {
        for (Companions.ReliefServe r : s.relief.values()) {
            if (r.state != Companions.ServeState.PENDING) continue;
            refund(s, r, "pending at start");
        }
        prune(s);
    }

    static void refund(RealmState s, Companions.ReliefServe r, String why) {
        Economy.Store store = s.stores.get(r.store);
        r.state = Companions.ServeState.REFUNDED;
        r.detail = why;
        if (store != null && Stores.fits(store, r.goods)) {
            Stores.put(store, r.goods);
            s.record(r.realm, Economy.LedgerKind.REFUND, "relief to " + r.person, store.kind.name().toLowerCase(java.util.Locale.ROOT), r.goods, 0, "", r.settlement, "Townstead relief refunded: " + why);
        }
        count(s, "townstead.relief.refunded");
    }

    static void prune(RealmState s) {
        s.relief.values().removeIf(r -> r.state != Companions.ServeState.PENDING && s.clock - r.at > 7 * RealmState.DAY);
    }

    static void count(RealmState s, String key) {
        s.companionCounters.merge(key, 1L, Long::sum);
    }

    static Entity loaded(MinecraftServer server, Society.Person p) {
        ServerLevel level = TravelService.level(server, p.lastDimension == null || p.lastDimension.isEmpty() ? "minecraft:overworld" : p.lastDimension);
        if (level == null) return null;
        Entity e = level.getEntity(p.id);
        return e != null && e.isAlive() ? e : null;
    }

    /** Leased people get their Townstead schedule set aside; a finished lease restores it (once they are loaded). */
    static void holds(MinecraftServer server, RealmState s, Effects fx) {
        if (!TownsteadRealmBridge.can(server, TownsteadCapability.WRITE_SCHEDULE)) return;
        for (Society.Person p : s.people.values()) {
            boolean leased = p.lease != null && !"work".equals(p.leaseKind) && p.status != Society.PersonStatus.DECEASED;
            Companions.ScheduleHold hold = s.scheduleHolds.get(p.id);
            if (leased && hold == null) {
                Entity e = loaded(server, p);
                if (e == null) continue;
                var before = TownsteadRealmBridge.schedule(server, e).orElse(null);
                if (before == null) continue;
                hold = new Companions.ScheduleHold();
                hold.person = p.id;
                hold.lease = p.lease;
                hold.leaseKind = p.leaseKind;
                hold.templateId = before.templateId();
                hold.custom = before.custom();
                hold.shifts = new ArrayList<>(before.shifts());
                hold.weekly = new ArrayList<>(before.weekly());
                hold.since = s.clock;
                s.scheduleHolds.put(p.id, hold);
                count(s, "townstead.schedule.held");
                UUID id = p.id;
                Society.Person person = p;
                fx.later(srv -> {
                    Entity now = loaded(srv, person);
                    if (now != null && now.getUUID().equals(id)) TownsteadRealmBridge.applySchedule(srv, now, TownsteadBackend.ScheduleState.idle(), TownsteadRealmBridge.LEASE);
                });
            } else if (leased) {
                hold.lease = p.lease;
                hold.leaseKind = p.leaseKind;
            } else if (hold != null) {
                hold.state = "RESTORING";
                Entity e = loaded(server, p);
                if (e == null) continue;
                var saved = new TownsteadBackend.ScheduleState(hold.templateId, hold.custom, hold.shifts, hold.weekly);
                UUID id = p.id;
                Society.Person person = p;
                fx.later(srv -> {
                    Entity now = loaded(srv, person);
                    if (now == null || !TownsteadRealmBridge.applySchedule(srv, now, saved, TownsteadRealmBridge.LEASE)) return;
                    try {
                        RealmService.store(srv).commit(srv, "schedule-restored", st -> {
                            st.scheduleHolds.remove(id);
                            count(st, "townstead.schedule.restored");
                            return null;
                        });
                    } catch (RuntimeException failure) {
                        LogUtils.getLogger().warn("[MCA: Kingdoms] A restored Townstead schedule could not be recorded ({}); it is restored again next pass", failure.toString());
                    }
                });
            }
        }
    }

    /** Feeds villagers in hunger crisis from realm relief or granary stores, at most a few per settlement per day. */
    static void relief(MinecraftServer server, RealmState s, Effects fx) {
        if (!TownsteadRealmBridge.can(server, TownsteadCapability.WRITE_NEEDS)) return;
        long day = s.day();
        for (Society.Life life : s.life.values()) {
            if (!"townstead".equals(life.needsOwner) || life.hunger <= 0) continue;
            UUID realm = s.sovereignty.get(life.settlement);
            if (realm == null) continue;
            String cursor = "townstead.relief|" + life.settlement;
            if (s.cursors.getOrDefault(cursor, -1L) == day) continue;
            List<Economy.Store> stores = new ArrayList<>();
            RealmService.settlementStore(s, life.settlement, Economy.StoreKind.RELIEF).ifPresent(stores::add);
            RealmService.settlementStore(s, life.settlement, Economy.StoreKind.GRANARY).ifPresent(stores::add);
            if (stores.isEmpty()) continue;
            int served = 0;
            boolean anyLoaded = false;
            for (Society.Person p : s.people.values()) {
                if (served >= RELIEF_PER_SETTLEMENT_DAY) break;
                if (!life.settlement.equals(p.settlement) || p.status != Society.PersonStatus.RESIDENT) continue;
                Entity e = loaded(server, p);
                if (e == null) continue;
                anyLoaded = true;
                String key = life.settlement + "|" + day + "|" + p.id;
                if (s.relief.containsKey(key)) continue;
                TownsteadNeedLevelView hunger = TownsteadRealmBridge.needs(server, e).flatMap(n -> n.level(TownsteadNeedLevelView.HUNGER)).orElse(null);
                if (hunger == null || !hunger.enabled() || !hunger.crisis()) continue;
                int want = Math.max(1, hunger.neutral() - hunger.value());
                double perPoint = FOOD_SCALE * Math.max(1, hunger.max()) / 100.0;
                Economy.Store from = null;
                Stack food = null;
                for (Economy.Store st : stores) {
                    food = Stores.available(st).stream().filter(x -> RealmItems.nutrition(x) > 0 && !PopulationService.isSeed(x))
                            .max(Comparator.comparingInt(RealmItems::nutrition)).orElse(null);
                    if (food != null) { from = st; break; }
                }
                if (food == null) break;
                int each = (int) Math.max(1, Math.round(RealmItems.nutrition(food) * perPoint));
                long count = Math.min(food.count, Math.min(8, (want + each - 1) / each));
                Stack take = food.withCount(count);
                Stores.take(from, List.of(take));
                Companions.ReliefServe r = new Companions.ReliefServe();
                r.key = key;
                r.settlement = life.settlement;
                r.realm = realm;
                r.person = p.id;
                r.store = from.id;
                r.goods = new ArrayList<>(List.of(take));
                r.restore = (int) Math.min(Integer.MAX_VALUE, count * each);
                r.at = s.clock;
                s.relief.put(key, r);
                s.record(realm, Economy.LedgerKind.RELIEF, from.kind.name().toLowerCase(java.util.Locale.ROOT), "relief to " + p.name, r.goods, 0, "", life.settlement, "Townstead relief " + key);
                served++;
                Society.Person person = p;
                fx.later(srv -> apply(srv, key, person));
            }
            if (served > 0 || anyLoaded) s.cursors.put(cursor, day);
            if (served > 0) s.news(realm, "realm.mcakingdoms.news.relief_served", Conflict.Visibility.REALM, "relief|" + life.settlement + "|" + day, served);
        }
        prune(s);
    }

    /** Asks Townstead to add the serving's hunger, then commits the result (refund on any refusal). */
    static void apply(MinecraftServer server, String key, Society.Person person) {
        var store = RealmService.store(server);
        Companions.ReliefServe pending = store.read().relief.get(key);
        if (pending == null || pending.state != Companions.ServeState.PENDING) return;
        Entity e = loaded(server, person);
        TownsteadBackend.NeedWrite write = e == null ? new TownsteadBackend.NeedWrite("NOT_LOADED", 0, 0, 0)
                : TownsteadRealmBridge.adjustNeed(server, e, HUNGER, pending.restore, TownsteadRealmBridge.RELIEF);
        try {
            store.commit(server, "relief-result", s -> {
                Companions.ReliefServe r = s.relief.get(key);
                if (r == null || r.state != Companions.ServeState.PENDING) return null;
                if (write.applied()) {
                    r.state = Companions.ServeState.APPLIED;
                    r.detail = write.before() + "->" + write.after();
                    count(s, "townstead.relief.applied");
                } else refund(s, r, write.status());
                return null;
            });
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] Townstead relief {} could not record its result ({}); reconciliation decides at the next start", key, failure.toString());
        }
    }

    // ---- production and residents -----------------------------------------------------------------------------------------

    /** Whether an active Townstead order of the settlement already produces one of the chain's outputs. */
    static boolean townsteadProduces(MinecraftServer server, RealmState s, UUID settlement, List<String> outputs) {
        if (!installed() || outputs.isEmpty()) return false;
        var cached = PRODUCED.get(settlement);
        if (cached == null || s.clock - cached.at() > 1_200 || s.clock < cached.at()) {
            cached = new Produced(s.clock, TownsteadRealmBridge.producedItems(server, settlement));
            PRODUCED.put(settlement, cached);
        }
        Set<String> produced = cached.items();
        for (String out : outputs) if (produced.contains(out)) return true;
        return false;
    }

    record Produced(long at, Set<String> items) { }

    /** Active Townstead order outputs per settlement, refreshed at most once a minute of simulation. */
    private static final java.util.Map<UUID, Produced> PRODUCED = new java.util.concurrent.ConcurrentHashMap<>();

    public static void clear() {
        PRODUCED.clear();
    }

    /** Townstead's record of a resident unseen for a day: false when Townstead recorded their death. */
    static Optional<Boolean> alive(MinecraftServer server, UUID person) {
        if (!installed()) return Optional.empty();
        return TownsteadRealmBridge.alive(server, person);
    }
}
