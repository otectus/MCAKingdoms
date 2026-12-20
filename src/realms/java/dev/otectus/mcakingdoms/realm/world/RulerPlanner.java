package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import dev.otectus.mcakingdoms.realm.model.Polity.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * NPC rulers govern on their own (handoff 11). Each considered decision weighs the realm's real needs (food runway,
 * housing, water, damaged services, treasury, grievances, threats, obligations) against the ruler's persistent traits,
 * picks one lawful, affordable action, and publishes the dominant reason in plain words. Cooldowns and a minimum plan
 * duration keep rulers from flip-flopping; a reload never rerolls a personality. A shortage is not a reason for war:
 * trade, relief, building and lower taxes come first. Player rulers decide through Kingdom Tasks instead.
 */
public final class RulerPlanner {
    private RulerPlanner() {
    }

    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        if (!RealmConfig.get(RealmConfig.PLANNER, true)) return;
        List<Realm> realms = new ArrayList<>(s.realms.values());
        if (realms.isEmpty()) return;
        long cursor = s.cursors.getOrDefault("planner", 0L);
        Realm realm = realms.get((int) (cursor % realms.size()));
        s.cursors.put("planner", cursor + 1);
        RealmService.maintainCourt(server, s, realm);
        Mind mind = s.minds.computeIfAbsent(realm.id, id -> { Mind m = new Mind(); m.realm = id; m.seed = id.getLeastSignificantBits(); return m; });
        uprisings(server, s, realm, fx);
        if (realm.status != Status.ACTIVE || s.clock < mind.nextThought) return;
        mind.nextThought = s.clock + RealmConfig.get(RealmConfig.PLANNER_INTERVAL, 6000);
        if (!RealmService.npcRuled(server, realm)) return;
        var ruler = realm.court.ruler;
        if (ruler != null && !FiscalService.free(s, ruler.id) && realm.court.regent == null) return; // a captive ruler without a regent decides nothing
        think(server, s, realm, mind, fx);
    }

    static boolean ready(RealmState s, Mind mind, String kind, long cooldown) {
        return s.clock >= mind.cooldowns.getOrDefault(kind, Long.MIN_VALUE);
    }

    static void decided(RealmState s, Realm realm, Mind mind, String kind, long cooldown, UUID ref, boolean publish, Object... args) {
        mind.cooldowns.put(kind, s.clock + cooldown);
        Decision d = new Decision();
        d.tick = s.clock;
        d.kind = kind;
        d.reasonKey = "realm.mcakingdoms.decision." + (kind.contains("|") ? kind.substring(0, kind.indexOf('|')) : kind);
        for (Object a : args) d.args.add(String.valueOf(a));
        d.ref = ref;
        mind.decisions.add(d);
        while (mind.decisions.size() > 32) mind.decisions.remove(0);
        if (publish) s.news(realm.id, d.reasonKey, Visibility.PUBLIC, "decision|" + realm.id + "|" + kind + "|" + s.day(), args);
    }

    static void think(MinecraftServer server, RealmState s, Realm realm, Mind mind, Effects fx) {
        Traits t = realm.traits;
        long day = RealmState.DAY;
        // 1. Obligations first: an overlord's open protection duty.
        for (var o : s.obligations.values()) {
            if (o.kind != Diplomacy.ObligationKind.PROTECTION || !realm.id.equals(o.debtor) || o.status != Diplomacy.ObligationStatus.ASSESSED) continue;
            if (t.promiseKeeping >= 30 && ready(s, mind, "protect", day)) {
                var vassal = s.realms.get(o.creditor);
                if (vassal != null && vassal.capital != null && relief(server, s, realm, vassal.capital, "AID")) {
                    decided(s, realm, mind, "protect", day, o.id, true, realm.name, vassal.name);
                    fx.changed();
                    return;
                }
            }
        }
        // 2. Food: import, or ask for help, before anything else.
        for (UUID settlement : realm.settlements) {
            double days = PopulationService.foodDays(s, settlement);
            if (days >= 2 || !ready(s, mind, "import_food", day)) continue;
            if (importFood(server, s, realm, settlement)) {
                decided(s, realm, mind, "import_food", day, settlement, true, String.format(Locale.ROOT, "%.1f", days), name(server, settlement));
                fx.changed();
                return;
            }
            var job = JobService.offer(s, realm.id, settlement, JobKind.DELIVER, settlement, "shortage", List.of(Stack.of("minecraft:bread", 32)), 8,
                    "realm.mcakingdoms.job.title.grain", "realm.mcakingdoms.job.detail.grain", 4 * day);
            if (job.isPresent()) {
                decided(s, realm, mind, "food_job", day, job.get().id, true, name(server, settlement));
                fx.changed();
                return;
            }
        }
        // 3. Concessions to a brewing uprising (generous rulers) — lower taxes, publish relief.
        for (Uprising u : s.uprisings.values()) {
            if (!realm.id.equals(u.realm) || !u.status.equals("ORGANIZING")) continue;
            if (t.generosity >= 40 && ready(s, mind, "concession", 4 * day)) {
                preset(s, realm, "mcakingdoms:relief", "concession");
                var life = s.life.get(u.settlement);
                if (life != null) { PopulationService.ease(life, GrievanceKind.TAX_BURDEN, 20); life.grievance = Math.max(0, life.grievance - 25); }
                u.status = "CONCEDED";
                decided(s, realm, mind, "concession", 4 * day, u.id, true, name(server, u.settlement));
                fx.changed();
                return;
            }
        }
        // 4. Essential services: water, housing, storage, repair.
        for (UUID settlement : realm.settlements) {
            var life = s.life.get(settlement);
            if (life == null) continue;
            if (!PopulationService.hasWater(s, settlement) && ready(s, mind, "build_well", 6 * day) && build(s, realm, settlement, Society.FacilityFunction.WELL, "water")) {
                decided(s, realm, mind, "build_well", 6 * day, settlement, true, name(server, settlement));
                fx.changed();
                return;
            }
            if (life.residents >= life.beds && life.residents > 0 && ready(s, mind, "build_housing", 6 * day) && build(s, realm, settlement, Society.FacilityFunction.HOUSING, "housing")) {
                decided(s, realm, mind, "build_housing", 6 * day, settlement, true, life.residents, life.beds, name(server, settlement));
                fx.changed();
                return;
            }
            for (var f : s.facilities.values()) {
                if (!settlement.equals(f.settlement) || !f.damaged || !ready(s, mind, "repair", 3 * day)) continue;
                try {
                    ConstructionService.propose(s, realm.id, settlement, ResourceLocation.tryParse(f.plan), "repair", f.id);
                    decided(s, realm, mind, "repair", 3 * day, f.id, true, RealmText.words(f.function.name()), name(server, settlement));
                    fx.changed();
                    return;
                } catch (Stores.Refusal busy) { /* already being repaired */ }
            }
            boolean granary = s.facilities.values().stream().anyMatch(f -> settlement.equals(f.settlement) && f.function == Society.FacilityFunction.GRANARY);
            if (!granary && life.residents >= 6 && ready(s, mind, "build_granary", 10 * day) && build(s, realm, settlement, Society.FacilityFunction.GRANARY, "storage")) {
                decided(s, realm, mind, "build_granary", 10 * day, settlement, true, name(server, settlement));
                fx.changed();
                return;
            }
        }
        // 5. Fiscal policy with hysteresis: relief under grievance, civic works when the treasury cannot fund services.
        var capitalLife = realm.capital == null ? null : s.life.get(realm.capital);
        Currency currency = s.currencyOf(realm.id);
        long money = RealmService.treasury(s, realm.id).map(tr -> Stores.availableMoney(tr, currency)).orElse(0L);
        if (capitalLife != null && ready(s, mind, "tax_policy", 8 * day)) {
            String current = Fiscal.inForce(s, realm.id, s.clock).map(o -> o.preset).orElse("");
            if (capitalLife.grievance >= 55 && realm.legitimacy < 45 && !current.equals("mcakingdoms:relief")) {
                preset(s, realm, "mcakingdoms:relief", "grievance");
                decided(s, realm, mind, "tax_relief", 8 * day, null, true, capitalLife.grievance);
                fx.changed();
                return;
            }
            if (money < 4 && capitalLife.grievance < 30 && !current.equals("mcakingdoms:civic_works")) {
                preset(s, realm, "mcakingdoms:civic_works", "treasury");
                decided(s, realm, mind, "tax_civic_works", 8 * day, null, true, money);
                fx.changed();
                return;
            }
        }
        // 6. Ransom a captive official or ruler of this realm, or post a rescue contract.
        for (var k : s.custody.values()) {
            if (!realm.id.equals(k.homeRealm) || !RealmService.active(k) || k.officeHeld.isEmpty() || !ready(s, mind, "ransom|" + k.id, 2 * day)) continue;
            long ransom = Math.max(4, k.ransom);
            var holder = RealmService.treasury(s, k.holderRealm).orElse(null);
            var ours = RealmService.treasury(s, realm.id).orElse(null);
            if (holder != null && ours != null && Stores.availableMoney(ours, currency) >= ransom && t.generosity + t.familyTies > 80) {
                try {
                    Stores.pay(ours, holder, ransom, currency, null);
                    s.record(realm.id, Economy.LedgerKind.RANSOM, "treasury", "realm:" + k.holderRealm, List.of(), ransom, currency.id, k.id, "ransom paid");
                    k.status = Justice.CustodyStatus.RANSOMED;
                    k.history.add(s.clock + " ransomed by " + realm.name);
                    if (k.cell != null) { var cell = s.cells.get(k.cell); if (cell != null) cell.occupant = null; JusticeService.queueExit(k.id); }
                    var p = s.people.get(k.person);
                    if (p != null) p.status = PersonStatus.RESIDENT;
                    decided(s, realm, mind, "ransom|" + k.id, 2 * day, k.id, true, k.name, ransom);
                    fx.changed();
                    return;
                } catch (Stores.Refusal noChange) { /* fall through to a contract */ }
            }
            if (JobService.offer(s, realm.id, realm.capital, JobKind.RESCUE, k.id, "custody", List.of(), 12, "realm.mcakingdoms.job.title.rescue",
                    "realm.mcakingdoms.job.detail.rescue", 10 * day).isPresent()) {
                mind.cooldowns.put("ransom|" + k.id, s.clock + 2 * day);
                decided(s, realm, mind, "rescue_contract", 0, k.id, true, k.name);
                fx.changed();
                return;
            }
        }
        // 7. War weariness: bring armies home.
        if (realm.warWeariness >= 60 || (capitalLife != null && PopulationService.foodDays(s, realm.capital) < 2)) {
            for (var a : s.armies.values()) {
                if (!realm.id.equals(a.realm) || a.status == ArmyStatus.DISBANDED || a.status == ArmyStatus.DEMOBILIZING || !ready(s, mind, "demobilize", 2 * day)) continue;
                WarService.orderHome(s, a);
                decided(s, realm, mind, "demobilize", 2 * day, a.id, true, realm.warWeariness);
                fx.changed();
                return;
            }
        }
        // 8. Vassalage: a small, threatened realm seeks protection; an ambitious large one offers it.
        if (realm.liege == null && ready(s, mind, "vassalage", 12 * day)) {
            Realm best = strongNeighbour(server, s, realm);
            int size = population(s, realm);
            if (best != null && size < population(s, best) / 2 && (t.caution >= 55 || realm.warWeariness >= 40)) {
                var template = template("mcakingdoms:protection_pact");
                try {
                    var charter = DiplomacyService.propose(s, best.id, realm.id, template, Diplomacy.Origin.NEGOTIATED, null, realm.name, null);
                    DiplomacyService.sign(s, charter, realm.id, ruler(realm), charter.termsHash);
                    if (RealmService.npcRuled(server, best) && DiplomacyService.overlordAccepts(s, charter)) DiplomacyService.sign(s, charter, best.id, ruler(best), charter.termsHash);
                    decided(s, realm, mind, "seek_protection", 12 * day, charter.id, true, realm.name, best.name);
                    fx.changed();
                    return;
                } catch (Stores.Refusal impossible) {
                    mind.failures.merge("vassalage", 1, Integer::sum);
                }
            }
        }
        // 9. Expansion by war: only an ambitious, martial, legitimate, well-fed, unwearied ruler, against a weaker realm.
        if (t.ambition >= 65 && t.martial >= 55 && realm.legitimacy >= 50 && realm.warWeariness < 30 && ready(s, mind, "war", 20 * day)
                && realm.capital != null && PopulationService.foodDays(s, realm.capital) >= 4 && s.armies.values().stream().noneMatch(a -> realm.id.equals(a.realm) && a.status != ArmyStatus.DISBANDED)) {
            Realm target = weakNeighbour(server, s, realm);
            if (target != null && target.capital != null) {
                try {
                    mind.plan = t.generosity >= 50 ? "vassalize:mcakingdoms:tributary" : "raid:" + target.id;
                    mind.planSince = s.clock;
                    var army = WarService.muster(server, s, realm.id, realm.capital, Math.max(3, population(s, realm) / 5), target.capital, "mcakingdoms:restrained");
                    decided(s, realm, mind, "war", 20 * day, army.id, true, target.name, mind.plan.startsWith("vassalize") ? "vassalage" : "raid");
                    fx.changed();
                    return;
                } catch (Stores.Refusal floor) {
                    mind.failures.merge("war", 1, Integer::sum);
                    mind.cooldowns.put("war", s.clock + 10 * day);
                }
            }
        }
        // 10. Founding: a crowded, fed realm sends an expedition.
        if (capitalLife != null && capitalLife.residents > capitalLife.beds + 1 && PopulationService.foodDays(s, realm.capital) >= 6 && ready(s, mind, "found", 30 * day)) {
            var view = McaKingdomsApi.get(server).getSettlement(realm.capital).orElse(null);
            if (view != null) {
                var random = new SplittableRandom(mind.seed ^ s.clock);
                double angle = random.nextDouble() * Math.PI * 2;
                int distance = 220 + random.nextInt(100);
                BlockPos site = view.anchor().offset((int) (Math.cos(angle) * distance), 0, (int) (Math.sin(angle) * distance));
                var expedition = ConstructionService.expedition(server, s, realm.id, realm.capital, site, realm.name, fx);
                mind.cooldowns.put("found", s.clock + 30 * day);
                if (expedition.isPresent()) { decided(s, realm, mind, "found", 30 * day, expedition.get().id, true, realm.name); return; }
            }
        }
        // 11. Custom: a festival when food is plentiful (spends real supplies; services rise).
        for (var custom : RealmDefinitions.active().customs().values()) {
            if (capitalLife == null || !ready(s, mind, "custom|" + custom.id(), custom.intervalDays() * day) || PopulationService.foodDays(s, realm.capital) < 6) continue;
            var store = RealmService.settlementStore(s, realm.capital, Economy.StoreKind.GRANARY).orElse(null);
            if (store == null || !Stack.contains(Stores.available(store), custom.consumes())) continue;
            Stores.take(store, custom.consumes());
            s.record(realm.id, Economy.LedgerKind.CONSUMPTION, "granary", "festival", custom.consumes(), 0, "", null, custom.id().toString());
            capitalLife.services = Math.min(100, capitalLife.services + custom.satisfaction());
            capitalLife.festivalUntilDay = (int) s.day() + 1;
            decided(s, realm, mind, "custom|" + custom.id(), custom.intervalDays() * day, null, false);
            s.news(realm.id, custom.newsKey().isEmpty() ? "realm.mcakingdoms.news.festival" : custom.newsKey(), Visibility.PUBLIC, "fest|" + realm.id + "|" + s.day(), realm.name);
            fx.changed();
            return;
        }
        mind.cooldowns.put("idle", s.clock);
    }

    static String ruler(Realm r) {
        return r.court.ruler == null ? r.name : r.court.ruler.name;
    }

    static String name(MinecraftServer server, UUID settlement) {
        return McaKingdomsApi.get(server).getSettlement(settlement).map(v -> v.displayName()).orElse("?");
    }

    static int population(RealmState s, Realm r) {
        int n = 0;
        for (UUID settlement : r.settlements) { var l = s.life.get(settlement); if (l != null) n += l.residents; }
        return n;
    }

    static Diplomacy.Clauses template(String id) {
        var t = RealmDefinitions.active().charters().get(ResourceLocation.tryParse(id));
        return t == null ? new Diplomacy.Clauses() : t.clauses();
    }

    static Realm strongNeighbour(MinecraftServer server, RealmState s, Realm realm) {
        Realm best = null;
        for (Realm other : s.realms.values()) {
            if (other.id.equals(realm.id) || other.status != Status.ACTIVE || other.liege != null || !near(server, realm, other, 1_200)) continue;
            if (best == null || population(s, other) > population(s, best)) best = other;
        }
        return best;
    }

    static Realm weakNeighbour(MinecraftServer server, RealmState s, Realm realm) {
        Realm best = null;
        int mine = population(s, realm);
        for (Realm other : s.realms.values()) {
            if (other.id.equals(realm.id) || other.status != Status.ACTIVE || realm.id.equals(other.liege) || other.id.equals(realm.liege)) continue;
            if (!near(server, realm, other, 900) || population(s, other) * 2 > mine) continue;
            if (best == null || population(s, other) < population(s, best)) best = other;
        }
        return best;
    }

    static boolean near(MinecraftServer server, Realm a, Realm b, int blocks) {
        var kingdoms = McaKingdomsApi.get(server);
        var x = a.capital == null ? null : kingdoms.getSettlement(a.capital).orElse(null);
        var y = b.capital == null ? null : kingdoms.getSettlement(b.capital).orElse(null);
        return x != null && y != null && x.dimension().equals(y.dimension()) && x.anchor().distSqr(y.anchor()) <= (double) blocks * blocks;
    }

    /** Builds the culture's (or the generic) plan for a function; false when none is loaded or one is already under way. */
    static boolean build(RealmState s, Realm realm, UUID settlement, Society.FacilityFunction function, String need) {
        var plans = RealmDefinitions.active().plans().values().stream().filter(p -> p.function() == function).toList();
        var chosen = plans.stream().filter(p -> p.cultures().contains(realm.culture)).findFirst().or(() -> plans.stream().filter(p -> p.cultures().contains("*")).findFirst());
        if (chosen.isEmpty()) return false;
        try {
            ConstructionService.propose(s, realm.id, settlement, chosen.get().id(), need, null);
            return true;
        } catch (Stores.Refusal duplicate) {
            return false;
        }
    }

    /** Publishes a fiscal preset as a new ordinance version effective at the next day boundary (never retroactive). */
    static void preset(RealmState s, Realm realm, String presetId, String why) {
        var preset = RealmDefinitions.active().presets().get(ResourceLocation.tryParse(presetId));
        FiscalModel.Ordinance terms = preset == null ? RealmService.defaultOrdinance(realm) : Fiscal.copy(preset.terms());
        terms.currency = realm.currency;
        terms.preset = presetId;
        terms.purpose = "realm.mcakingdoms.ordinance.purpose." + why;
        if (terms.emergency) terms.expiresAt = (s.day() + 1) * RealmState.DAY + 20 * RealmState.DAY;
        long effective = (s.day() + 1) * RealmState.DAY;
        Fiscal.publish(s, realm.id, terms, effective, "npc:" + ruler(realm));
        realm.doctrine = presetId;
    }

    /** Buys food for a short settlement from the best-stocked settlement of any realm that can spare it. */
    static boolean importFood(MinecraftServer server, RealmState s, Realm realm, UUID buyer) {
        var life = s.life.get(buyer);
        int need = life == null ? 24 : Math.max(12, PopulationService.dailyNutrition(life) * 3);
        Currency currency = s.currencyOf(realm.id);
        for (var e : s.life.entrySet()) {
            UUID seller = e.getKey();
            if (seller.equals(buyer) || PopulationService.foodDays(s, seller) < 8) continue;
            var store = RealmService.settlementStore(s, seller, Economy.StoreKind.GRANARY).or(() -> RealmService.settlementStore(s, seller, Economy.StoreKind.GENERAL)).orElse(null);
            if (store == null) continue;
            List<Stack> goods = new ArrayList<>();
            int got = 0;
            for (Stack st : Stores.available(store)) {
                int each = RealmItems.nutrition(st);
                if (each <= 0 || PopulationService.isSeed(st)) continue;
                long n = Math.min(st.count, (need - got + each - 1) / each);
                goods.add(st.withCount(n));
                got += n * each;
                if (got >= need) break;
            }
            if (got < need / 2) continue;
            long price = TradeService.price(goods, currency, 10);
            var treasury = RealmService.treasury(s, realm.id).orElse(null);
            if (treasury == null || Stores.availableMoney(treasury, currency) < price) return false;
            try {
                TradeService.agree(s, seller, buyer, goods, price);
                return true;
            } catch (Stores.Refusal r) {
                continue;
            }
        }
        return false;
    }

    /** Sends relief (food) from this realm's capital to another settlement in a caravan; true when it left. */
    static boolean relief(MinecraftServer server, RealmState s, Realm realm, UUID to, String purpose) {
        if (realm.capital == null) return false;
        var store = RealmService.settlementStore(s, realm.capital, Economy.StoreKind.GRANARY).orElse(null);
        if (store == null) return false;
        List<Stack> goods = new ArrayList<>();
        for (Stack st : Stores.available(store)) if (RealmItems.nutrition(st) > 0 && !PopulationService.isSeed(st)) { goods.add(st.withCount(Math.max(1, st.count / 4))); if (goods.size() >= 3) break; }
        if (goods.isEmpty()) return false;
        Stores.take(store, goods);
        UUID toRealm = s.sovereignty.get(to);
        UUID dest = RealmService.settlementStore(s, to, Economy.StoreKind.GRANARY).map(x -> x.id).orElse(null);
        TradeService.caravan(server, s, purpose, null, realm.id, toRealm, realm.capital, to, dest, goods);
        s.record(realm.id, Economy.LedgerKind.RELIEF, "granary", "relief to " + to, goods, 0, "", null, purpose.toLowerCase(Locale.ROOT));
        return true;
    }

    // ---- uprisings ------------------------------------------------------------------------------------------------------

    /**
     * Sustained grievance with low legitimacy organizes real supporters behind a leader. Concessions can dissolve it; if
     * not, it becomes a major event that waits for admission and then resolves against the realm's real soldiers.
     */
    static void uprisings(MinecraftServer server, RealmState s, Realm realm, Effects fx) {
        for (UUID settlement : realm.settlements) {
            var life = s.life.get(settlement);
            if (life == null) continue;
            Uprising existing = s.uprisings.values().stream().filter(u -> settlement.equals(u.settlement) && !u.status.equals("ENDED") && !u.status.equals("CONCEDED")).findFirst().orElse(null);
            if (existing == null) {
                if (life.grievance >= 75 && realm.legitimacy < 35 && life.adults >= 4 && !settlement.equals(realm.capital) || (life.grievance >= 85 && life.adults >= 6 && realm.legitimacy < 25)) {
                    Uprising u = new Uprising();
                    u.id = UUID.randomUUID();
                    u.realm = realm.id;
                    u.settlement = settlement;
                    u.since = s.clock;
                    u.cause = life.grievances.keySet().stream().findFirst().map(Enum::name).orElse("GRIEVANCE");
                    for (Person p : s.people.values()) {
                        if (!settlement.equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT || PopulationService.isOfficial(s, p.id)) continue;
                        if (u.leader == null) u.leader = p.id;
                        if (u.supporters.size() < Math.max(2, life.adults * life.grievance / 150)) u.supporters.add(p.id);
                    }
                    if (u.leader == null) continue;
                    u.demand = "independence";
                    s.uprisings.put(u.id, u);
                    s.news(realm.id, "realm.mcakingdoms.news.uprising_organizing", Visibility.PUBLIC, "upr|" + u.id, name(server, settlement), u.supporters.size());
                    fx.changed();
                }
                continue;
            }
            if (existing.status.equals("ORGANIZING") && s.clock - existing.since > 3 * RealmState.DAY) {
                var view = McaKingdomsApi.get(server).getSettlement(settlement).orElse(null);
                if (view == null) continue;
                var e = EventGate.prepare(s, EventClass.UPRISING, null, List.of(realm.id), "uprising:" + view.displayName(), view.dimension().location().toString(),
                        view.anchor(), Math.max(48, view.radius()), List.of("secede", "detain_leaders"), "secede", existing.id, "uprising");
                existing.event = e.id;
                existing.status = "READY";
                fx.changed();
            } else if (existing.status.equals("READY")) {
                MajorEvent e = s.events.get(existing.event);
                if (e == null || e.status != EventStatus.ADMITTED) continue;
                int soldiers = 0;
                for (var a : s.armies.values()) if (realm.id.equals(a.realm) && settlement.equals(a.home) && a.status != ArmyStatus.DISBANDED) soldiers += a.roster.size();
                var random = new SplittableRandom(e.seed);
                int strength = existing.supporters.size() * (50 + random.nextInt(50));
                int defence = soldiers * (60 + random.nextInt(50)) + realm.legitimacy;
                if (strength > defence) secede(server, s, realm, existing, e, fx);
                else {
                    existing.status = "ENDED";
                    var cell = JusticeService.freeCell(s, realm.id);
                    if (cell.isPresent() && existing.leader != null) {
                        var k = JusticeService.capture(s, existing.leader, RealmService.personNameFromState(s, existing.leader), realm.id, realm.id, settlement, Justice.Basis.CRIME, null, null, e.id);
                        k.status = Justice.CustodyStatus.DETAINED;
                        k.cell = cell.get().id;
                        cell.get().occupant = existing.leader;
                        k.releaseAt = s.clock + 6 * RealmState.DAY;
                    }
                    EventGate.resolve(s, e, "realm.mcakingdoms.event.outcome.uprising_failed", fx);
                }
            }
        }
    }

    /** A successful uprising: the settlement becomes an independent realm under its leader (frozen consequence, applied once). */
    static void secede(MinecraftServer server, RealmState s, Realm from, Uprising u, MajorEvent e, Effects fx) {
        if (!EventGate.allows(e, "secede")) return;
        var view = McaKingdomsApi.get(server).getSettlement(u.settlement).orElse(null);
        String name = view == null ? "Free town" : view.displayName();
        Realm free = RealmService.newRealm(s, RealmState.stableId("realm", "seceded", u.settlement.toString(), Long.toString(s.clock)), Origin.NATIVE, name, from.culture, u.settlement);
        free.court.ruler = new PersonRef(u.leader, false, RealmService.personNameFromState(s, u.leader));
        free.court.rulerSince = s.clock;
        from.settlements.remove(u.settlement);
        if (u.settlement.equals(from.capital)) from.capital = from.settlements.stream().findFirst().orElse(null);
        free.settlements.add(u.settlement);
        s.sovereignty.put(u.settlement, free.id);
        for (var st : s.stores.values()) if (u.settlement.equals(st.settlement) && st.ownerKind == Economy.OwnerKind.REALM && st.kind != Economy.StoreKind.TREASURY) { st.realm = free.id; st.owner = free.id; }
        for (var t : s.taxpayers.values()) if (u.settlement.equals(t.settlement) && from.id.equals(t.realm)) {
            Fiscal.close(s, t);
            Fiscal.notice(s, t.player, from.id, "realm.mcakingdoms.notice.jurisdiction_changed", t.id, name);
        }
        RealmService.publishDefaultOrdinance(s, free);
        // Close an empty legacy hall treasury hosted at the seceding settlement on `from` before re-homing `from`'s treasury;
        // preserve funded or active-transfer stores untouched so quarantine protects existing balances.
        for (var st : s.stores.values()) {
            if (u.settlement.equals(st.settlement) && st.kind == Economy.StoreKind.TREASURY
                    && from.id.equals(st.realm) && !st.closed
                    && st.contents.isEmpty() && st.reservations.isEmpty() && st.unconfirmed.isEmpty()) {
                st.closed = true;
            }
        }
        java.util.function.Function<UUID, Optional<dev.otectus.mcakingdoms.api.SettlementView>> lookup =
                id -> McaKingdomsApi.get(server).getSettlement(id);
        TreasuryResolver.reconcileInTransaction(s, free.id, lookup);
        TreasuryResolver.reconcileInTransaction(s, from.id, lookup);
        u.status = "ENDED";
        var life = s.life.get(u.settlement);
        if (life != null) { life.grievances.clear(); life.grievance = 10; }
        from.legitimacy = Math.max(0, from.legitimacy - 10);
        EventGate.resolve(s, e, "realm.mcakingdoms.event.outcome.seceded", fx);
        s.news(free.id, "realm.mcakingdoms.news.seceded", Visibility.PUBLIC, "seceded|" + u.id, name, from.name);
    }
}
