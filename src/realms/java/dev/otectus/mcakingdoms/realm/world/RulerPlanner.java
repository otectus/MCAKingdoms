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
        List<Realm> realms = new ArrayList<>(s.realms.values());
        if (realms.isEmpty()) return;
        long cursor = s.cursors.getOrDefault("planner", 0L);
        Realm realm = realms.get((int) (cursor % realms.size()));
        s.cursors.put("planner", cursor + 1);
        // Court upkeep and succession ALWAYS run even when rulers.planner=false (SPEC-09 / LR-08).
        RealmService.maintainCourt(server, s, realm);
        Mind mind = s.minds.computeIfAbsent(realm.id, id -> { Mind m = new Mind(); m.realm = id; m.seed = id.getLeastSignificantBits(); return m; });
        if (RealmConfig.get(RealmConfig.UPRISINGS, true)) {
            uprisings(server, s, realm, fx);
        } else {
            endOpenUprisingsWithoutWinner(s, realm, fx);
        }
        if (!RealmConfig.plannerEnabled()) return;
        if (realm.status != Status.ACTIVE || s.clock < mind.nextThought) return;
        mind.nextThought = s.clock + RealmConfig.get(RealmConfig.PLANNER_INTERVAL, 6000);
        if (!RealmService.npcRuled(server, realm)) return;
        var ruler = RealmService.ruler(server, realm).orElse(null);
        if (ruler != null && !FiscalService.free(s, ruler.id) && realm.court.regent == null) return; // a captive ruler without a regent decides nothing
        think(server, s, realm, mind, fx);
    }

    private static void endOpenUprisingsWithoutWinner(RealmState s, Realm realm, Effects fx) {
        for (Uprising u : s.uprisings.values()) {
            if (!realm.id.equals(u.realm) || "ENDED".equals(u.status)) continue;
            if (u.event != null) {
                MajorEvent e = s.events.get(u.event);
                if (e != null && e.status != EventStatus.RESOLVED && e.status != EventStatus.CANCELLED) {
                    EventGate.cancel(s, e, "realm.mcakingdoms.event.outcome.lapsed", fx);
                }
            }
            u.status = "ENDED";
            fx.changed();
        }
    }

    static boolean ready(RealmState s, Mind mind, String kind) {
        return s.clock >= mind.cooldowns.getOrDefault(kind, Long.MIN_VALUE);
    }

    /** Resolves the active ruler doctrine for {@code realm} (loaded datapack or built-in fallback, SPEC-09 / LR-16). */
    public static RealmDefinitions.Doctrine activeDoctrine(Realm realm) {
        String id = realm == null || realm.doctrine == null || realm.doctrine.isBlank() ? "mcakingdoms:steady_hand" : realm.doctrine;
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl != null) {
            var loaded = RealmDefinitions.active().rulerDoctrines().get(rl);
            if (loaded != null) return loaded;
        }
        if ("mcakingdoms:iron_crown".equals(id)) {
            return new RealmDefinitions.Doctrine(
                    ResourceLocation.tryParse("mcakingdoms:iron_crown"),
                    Map.of("relief", -10, "trade", 0, "war", 25, "build", 5),
                    true, false, false,
                    new RealmDefinitions.DoctrineThresholds(2.0, 65, 35, 60, 50, 4.0, 65, 1.75),
                    List.of("mca:greedy", "mca:crabby", "mca:confident"));
        }
        if ("mcakingdoms:steady_hand".equals(id)) {
            return new RealmDefinitions.Doctrine(
                    ResourceLocation.tryParse("mcakingdoms:steady_hand"),
                    Map.of("relief", 20, "trade", 15, "war", -30, "build", 10),
                    true, false, false,
                    new RealmDefinitions.DoctrineThresholds(2.5, 45, 50, 75, 65, 5.0, 50, 2.5),
                    List.of("mca:peaceful", "mca:friendly", "mca:relaxed", "mca:anxious"));
        }
        return new RealmDefinitions.Doctrine(
                ResourceLocation.tryParse("mcakingdoms:balanced"),
                Map.of("relief", 0, "trade", 0, "war", 0, "build", 0),
                true, false, false,
                RealmDefinitions.DoctrineThresholds.DEFAULT, List.of());
    }

    /** Chooses a ruler doctrine at succession from personality -> traits -> stable seed (SPEC-09). */
    public static String chooseDoctrine(RealmState s, Realm realm, String personalityId) {
        var doctrines = RealmDefinitions.active().rulerDoctrines();
        if (personalityId != null && !personalityId.isBlank()) {
            for (var doc : doctrines.values()) {
                if (doc.personalities().contains(personalityId)) {
                    return doc.id().toString();
                }
            }
            if (personalityId.endsWith("greedy") || personalityId.endsWith("crabby") || personalityId.endsWith("confident")) {
                return "mcakingdoms:iron_crown";
            }
            if (personalityId.endsWith("peaceful") || personalityId.endsWith("friendly") || personalityId.endsWith("relaxed")) {
                return "mcakingdoms:steady_hand";
            }
        }
        if (realm != null && realm.traits != null) {
            if (realm.traits.ambition + realm.traits.martial >= 120 && realm.traits.generosity <= 50) {
                return "mcakingdoms:iron_crown";
            }
            if (realm.traits.generosity >= 55 || realm.traits.caution >= 60) {
                return "mcakingdoms:steady_hand";
            }
        }
        if (!doctrines.isEmpty() && realm != null && realm.id != null) {
            List<ResourceLocation> sorted = new ArrayList<>(doctrines.keySet());
            sorted.sort(Comparator.comparing(ResourceLocation::toString));
            int idx = Math.floorMod(Long.hashCode(realm.id.getLeastSignificantBits()), sorted.size());
            return sorted.get(idx).toString();
        }
        return "mcakingdoms:steady_hand";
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
        RealmDefinitions.Doctrine doc = activeDoctrine(realm);
        RealmDefinitions.DoctrineThresholds th = doc.thresholds();

        // 1. Obligations first (always highest priority): an overlord's open protection duty.
        for (var o : s.obligations.values()) {
            if (o.kind != Diplomacy.ObligationKind.PROTECTION || !realm.id.equals(o.debtor) || o.status != Diplomacy.ObligationStatus.ASSESSED) continue;
            if (t.promiseKeeping >= 30 && ready(s, mind, "protect")) {
                var vassal = s.realms.get(o.creditor);
                if (vassal != null && vassal.capital != null && relief(server, s, realm, vassal.capital, "AID")) {
                    decided(s, realm, mind, "protect", day, o.id, true, realm.name, vassal.name);
                    fx.changed();
                    return;
                }
            }
        }
        // 2. Food (always second priority): import, or ask for help, before anything else.
        for (UUID settlement : realm.settlements) {
            double days = PopulationService.foodDays(s, settlement);
            if (days >= th.foodImportDays() || !ready(s, mind, "import_food")) continue;
            if (importFood(server, s, realm, settlement, fx)) {
                decided(s, realm, mind, "import_food", day, settlement, true, String.format(Locale.ROOT, "%.1f", days), name(server, settlement));
                fx.changed();
                return;
            }
            var job = JobService.offer(s, realm.id, settlement, JobKind.DELIVER, settlement, "shortage", List.of(Stack.of("minecraft:bread", 32)), 8,
                    "realm.mcakingdoms.job.title.grain", "realm.mcakingdoms.job.detail.grain", 4 * day);
            if (job.isEmpty()) {
                Currency cur = s.currencyOf(realm.id);
                long avail = RealmService.treasury(s, realm.id).map(tr -> Stores.availableMoney(tr, cur)).orElse(0L);
                long unit = JobService.templateFor(RealmDefinitions.active(), JobKind.DELIVER)
                        .map(RealmDefinitions.JobTemplate::rewardPerUnit).filter(v -> v > 0L).orElse(1L);
                long affordable = Math.min(32L, avail / unit);
                if (affordable >= 4L && affordable < 32L) {
                    job = JobService.offer(s, realm.id, settlement, JobKind.DELIVER, settlement, "shortage",
                            List.of(Stack.of("minecraft:bread", affordable)), Math.min(8L, avail),
                            "realm.mcakingdoms.job.title.grain", "realm.mcakingdoms.job.detail.grain", 4 * day);
                }
            }
            if (job.isPresent()) {
                decided(s, realm, mind, "food_job", day, job.get().id, true, name(server, settlement));
                fx.changed();
                return;
            }
        }
        // 3. Concessions to a brewing uprising (always third priority).
        for (Uprising u : s.uprisings.values()) {
            if (!realm.id.equals(u.realm) || !u.status.equals("ORGANIZING")) continue;
            if (t.generosity >= 40 && ready(s, mind, "concession")) {
                preset(s, realm, "mcakingdoms:relief", "concession");
                var life = s.life.get(u.settlement);
                if (life != null) { PopulationService.ease(life, GrievanceKind.TAX_BURDEN, 20); life.grievance = Math.max(0, life.grievance - 25); }
                u.status = "CONCEDED";
                u.concededAt = s.clock;
                decided(s, realm, mind, "concession", 4 * day, u.id, true, name(server, u.settlement));
                fx.changed();
                return;
            }
        }

        // 5-7 high-urgency maintenance: tax policy, captive ransom, war weariness demobilization.
        var capitalLife = realm.capital == null ? null : s.life.get(realm.capital);
        Currency currency = s.currencyOf(realm.id);
        long money = RealmService.treasury(s, realm.id).map(tr -> Stores.availableMoney(tr, currency)).orElse(0L);
        if (realm.warWeariness >= th.demobilizeWeariness() || (capitalLife != null && PopulationService.foodDays(s, realm.capital) < th.foodImportDays())) {
            for (var a : s.armies.values()) {
                if (!realm.id.equals(a.realm) || a.status == ArmyStatus.DISBANDED || a.status == ArmyStatus.DEMOBILIZING || !ready(s, mind, "demobilize")) continue;
                WarService.orderHome(s, a);
                decided(s, realm, mind, "demobilize", 2 * day, a.id, true, realm.warWeariness);
                fx.changed();
                return;
            }
        }
        // Ransom a captive official or ruler of this realm, or post a rescue contract.
        for (var k : s.custody.values()) {
            if (!realm.id.equals(k.homeRealm) || !RealmService.active(k) || k.officeHeld.isEmpty() || !ready(s, mind, "ransom|" + k.id)) continue;
            long ransom = JusticeService.ransomPrice(s, k);
            var holder = RealmService.treasury(s, k.holderRealm).orElse(null);
            var ours = RealmService.treasury(s, realm.id).orElse(null);
            if (holder != null && ours != null && Stores.availableMoney(ours, currency) >= ransom && t.generosity + t.familyTies > 80) {
                try {
                    Stores.pay(ours, holder, ransom, currency, null);
                    s.record(realm.id, Economy.LedgerKind.RANSOM, "treasury", "realm:" + k.holderRealm, List.of(), ransom, currency.id, k.id, "ransom paid");
                    k.status = Justice.CustodyStatus.RANSOMED;
                    k.endedAt = s.clock;
                    k.history.add(s.clock + " ransomed by " + realm.name);
                    if (k.cell != null) { var cell = s.cells.get(k.cell); if (cell != null) cell.occupant = null; JusticeService.queueExit(k.id); }
                    var p = s.people.get(k.person);
                    if (p != null) p.status = PersonStatus.RESIDENT;
                    CovertService.custodyLost(s, k, fx);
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

        // SPEC-09 / LR-16: order discretionary actions (4 build, 5 relief/tax, 8 vassalage, 9 war, 10 founding, 11 custom)
        // by base urgency plus the active ruler doctrine's weight!
        record WeightedAction(String tag, int score, int tieOrder) { }
        List<WeightedAction> planOrder = new ArrayList<>(List.of(
                new WeightedAction("build", 60 + doc.weight("build"), 1),
                new WeightedAction("tax", 58 + doc.weight("relief"), 2),
                new WeightedAction("war", 52 + doc.weight("war"), 3),
                new WeightedAction("vassalage", 50 + doc.weight("trade"), 4),
                new WeightedAction("found", 45 + doc.weight("build"), 5),
                new WeightedAction("custom", 40 + doc.weight("trade"), 6)
        ));
        planOrder.sort(Comparator.comparingInt(WeightedAction::score).reversed().thenComparingInt(WeightedAction::tieOrder));

        for (WeightedAction action : planOrder) {
            boolean acted = switch (action.tag()) {
                case "build" -> tryBuildAction(server, s, realm, mind, day, fx);
                case "tax" -> tryTaxPolicyAction(s, realm, mind, capitalLife, money, th, day, fx);
                case "vassalage" -> tryVassalageAction(server, s, realm, mind, t, day, fx);
                case "war" -> tryWarAction(server, s, realm, mind, t, th, day, fx);
                case "found" -> tryFoundAction(server, s, realm, mind, capitalLife, day, fx);
                case "custom" -> tryCustomAction(s, realm, mind, capitalLife, day, fx);
                default -> false;
            };
            if (acted) return;
        }
        mind.cooldowns.put("idle", s.clock);
    }

    private static boolean tryBuildAction(MinecraftServer server, RealmState s, Realm realm, Mind mind, long day, Effects fx) {
        for (UUID settlement : realm.settlements) {
            var life = s.life.get(settlement);
            if (life == null) continue;
            if (!PopulationService.hasWater(s, settlement) && ready(s, mind, "build_well") && build(s, realm, settlement, Society.FacilityFunction.WELL, "water")) {
                decided(s, realm, mind, "build_well", 6 * day, settlement, true, name(server, settlement));
                fx.changed();
                return true;
            }
            if (life.residents >= life.beds && life.residents > 0 && ready(s, mind, "build_housing") && build(s, realm, settlement, Society.FacilityFunction.HOUSING, "housing")) {
                decided(s, realm, mind, "build_housing", 6 * day, settlement, true, life.residents, life.beds, name(server, settlement));
                fx.changed();
                return true;
            }
            for (var f : s.facilities.values()) {
                if (!settlement.equals(f.settlement) || !f.damaged || !ready(s, mind, "repair")) continue;
                try {
                    ConstructionService.propose(s, realm.id, settlement, ResourceLocation.tryParse(f.plan), "repair", f.id);
                    decided(s, realm, mind, "repair", 3 * day, f.id, true, RealmText.words(f.function.name()), name(server, settlement));
                    fx.changed();
                    return true;
                } catch (Stores.Refusal busy) { /* already being repaired */ }
            }
            boolean granary = s.facilities.values().stream().anyMatch(f -> settlement.equals(f.settlement) && f.function == Society.FacilityFunction.GRANARY);
            if (!granary && life.residents >= 6 && ready(s, mind, "build_granary") && build(s, realm, settlement, Society.FacilityFunction.GRANARY, "storage")) {
                decided(s, realm, mind, "build_granary", 10 * day, settlement, true, name(server, settlement));
                fx.changed();
                return true;
            }
        }
        return false;
    }

    private static boolean tryTaxPolicyAction(
            RealmState s, Realm realm, Mind mind, Life capitalLife, long money,
            RealmDefinitions.DoctrineThresholds th, long day, Effects fx) {
        if (capitalLife == null || !ready(s, mind, "tax_policy")) return false;
        String current = Fiscal.inForce(s, realm.id, s.clock).map(o -> o.preset).orElse("");
        if (capitalLife.grievance >= th.reliefGrievance() && realm.legitimacy < th.reliefLegitimacy() && !current.equals("mcakingdoms:relief")) {
            preset(s, realm, "mcakingdoms:relief", "grievance");
            decided(s, realm, mind, "tax_relief", 8 * day, null, true, capitalLife.grievance);
            fx.changed();
            return true;
        }
        if (money < 4 && capitalLife.grievance < 30 && !current.equals("mcakingdoms:civic_works")) {
            preset(s, realm, "mcakingdoms:civic_works", "treasury");
            decided(s, realm, mind, "tax_civic_works", 8 * day, null, true, money);
            fx.changed();
            return true;
        }
        return false;
    }

    private static boolean tryVassalageAction(MinecraftServer server, RealmState s, Realm realm, Mind mind, Traits t, long day, Effects fx) {
        if (realm.liege != null || !ready(s, mind, "vassalage")) return false;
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
                return true;
            } catch (Stores.Refusal impossible) {
                mind.failures.merge("vassalage", 1, Integer::sum);
            }
        }
        return false;
    }

    private static boolean tryWarAction(
            MinecraftServer server, RealmState s, Realm realm, Mind mind, Traits t,
            RealmDefinitions.DoctrineThresholds th, long day, Effects fx) {
        if (dev.otectus.mcakingdoms.warfare.WarfareConfig.usesNativeRealmArmies(server)) return false;
        long warCooldown = (long) RealmConfig.get(RealmConfig.WAR_COOLDOWN_DAYS, 20) * day;
        if (t.ambition < th.warAmbition() || t.martial < th.warMartial() || realm.legitimacy < 50 || realm.warWeariness >= 30) return false;
        if (!ready(s, mind, "war") || realm.capital == null || PopulationService.foodDays(s, realm.capital) < th.warFoodDays()) return false;
        if (s.armies.values().stream().anyMatch(a -> realm.id.equals(a.realm) && a.status != ArmyStatus.DISBANDED)) return false;
        Realm target = weakNeighbour(server, s, realm, th.targetStrengthRatio());
        if (target == null || target.capital == null) return false;
        try {
            mind.plan = t.generosity >= 50 ? "vassalize:mcakingdoms:tributary" : "raid:" + target.id;
            mind.planSince = s.clock;
            ArmyMode armyMode = t.generosity >= 50 ? ArmyMode.VASSALIZE : ArmyMode.RAID;
            String armyGoal = t.generosity >= 50 ? "vassal:mcakingdoms:tributary" : "raid";
            var army = WarService.muster(server, s, realm.id, realm.capital, Math.max(3, population(s, realm) / 5), target.capital, armyMode, armyGoal, "mcakingdoms:restrained");
            decided(s, realm, mind, "war", warCooldown, army.id, true, target.name, armyMode == ArmyMode.VASSALIZE ? "vassalage" : "raid");
            fx.changed();
            return true;
        } catch (Stores.Refusal floor) {
            mind.failures.merge("war", 1, Integer::sum);
            mind.cooldowns.put("war", s.clock + Math.max(10L * day, warCooldown / 2L));
            return false;
        }
    }

    private static boolean tryFoundAction(MinecraftServer server, RealmState s, Realm realm, Mind mind, Life capitalLife, long day, Effects fx) {
        if (capitalLife == null || capitalLife.residents <= capitalLife.beds + 1 || PopulationService.foodDays(s, realm.capital) < 6 || !ready(s, mind, "found")) return false;
        if (server == null) return false;
        var view = McaKingdomsApi.get(server).getSettlement(realm.capital).orElse(null);
        if (view == null) return false;
        var random = new SplittableRandom(mind.seed ^ s.clock);
        double angle = random.nextDouble() * Math.PI * 2;
        int distance = 220 + random.nextInt(100);
        BlockPos site = view.anchor().offset((int) (Math.cos(angle) * distance), 0, (int) (Math.sin(angle) * distance));
        var expedition = ConstructionService.expedition(server, s, realm.id, realm.capital, site, realm.name, fx);
        mind.cooldowns.put("found", s.clock + 30 * day);
        if (expedition.isPresent()) {
            decided(s, realm, mind, "found", 30 * day, expedition.get().id, true, realm.name);
            return true;
        }
        return false;
    }

    private static boolean tryCustomAction(RealmState s, Realm realm, Mind mind, Life capitalLife, long day, Effects fx) {
        for (var custom : RealmDefinitions.active().customs().values()) {
            if (capitalLife == null || !ready(s, mind, "custom|" + custom.id()) || PopulationService.foodDays(s, realm.capital) < 6) continue;
            var store = RealmService.settlementStore(s, realm.capital, Economy.StoreKind.GRANARY).orElse(null);
            if (store == null || !Stack.contains(Stores.available(store), custom.consumes())) continue;
            Stores.take(store, custom.consumes());
            s.record(realm.id, Economy.LedgerKind.CONSUMPTION, "granary", "festival", custom.consumes(), 0, "", null, custom.id().toString());
            capitalLife.services = Math.min(100, capitalLife.services + custom.satisfaction());
            capitalLife.festivalUntilDay = (int) s.day() + 1;
            PopulationService.easeAll(capitalLife, 2);
            PopulationService.adjustLegitimacyOnce(s, realm.id, "festival:" + s.day(), 1);
            decided(s, realm, mind, "custom|" + custom.id(), custom.intervalDays() * day, null, false);
            s.news(realm.id, custom.newsKey().isEmpty() ? "realm.mcakingdoms.news.festival" : custom.newsKey(), Visibility.PUBLIC, "fest|" + realm.id + "|" + s.day(), realm.name);
            fx.changed();
            return true;
        }
        return false;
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
        return weakNeighbour(server, s, realm, 2.0);
    }

    /**
     * Selects a lawful weak neighbour respecting ConflictRules, stronger protectors, active truces,
     * and {@code rulers.targetPlayers} (SPEC-09 / LR-16).
     */
    static Realm weakNeighbour(MinecraftServer server, RealmState s, Realm realm, double strengthRatio) {
        Realm best = null;
        int mine = population(s, realm);
        RealmConfig.TargetPlayers targetPolicy = RealmConfig.get(RealmConfig.TARGET_PLAYERS, RealmConfig.TargetPlayers.PROVOKED);
        for (Realm other : s.realms.values()) {
            if (other.id.equals(realm.id) || other.status != Status.ACTIVE || realm.id.equals(other.liege) || other.id.equals(realm.liege)) continue;
            if (OccupationService.truceActive(s, realm.id, other.id)) continue;
            if (server != null && !near(server, realm, other, 900)) continue;
            if (population(s, other) * Math.max(1.0, strengthRatio) > mine) continue;
            // Exclude protected realms whose protector is active and stronger than attacker.
            if (other.liege != null) {
                Realm protector = s.realms.get(other.liege);
                if (protector != null && protector.status == Status.ACTIVE && population(s, protector) >= mine) continue;
            }
            // Enforce rulers.targetPlayers for player-led targets.
            boolean playerTarget = !RealmService.npcRuled(server, other);
            if (playerTarget) {
                if (targetPolicy == RealmConfig.TargetPlayers.NEVER) continue;
                if (targetPolicy == RealmConfig.TargetPlayers.PROVOKED && !wasProvokedBy(s, realm.id, other.id)) continue;
            }
            // Unified ConflictRules protection check (Peaceful, capital, online defender, offline loss).
            if (other.capital != null) {
                var decision = WarService.checkOffensiveProtection(server, s, realm.id, other.capital, ArmyMode.RAID);
                if (!decision.allowed()) continue;
            }
            if (best == null || population(s, other) < population(s, best)) best = other;
        }
        return best;
    }

    /** True if {@code otherId} provoked {@code realmId} via attack, broken charter, covert exposure, or unpaid demand in last 30 days. */
    public static boolean wasProvokedBy(RealmState s, UUID realmId, UUID otherId) {
        if (s == null || realmId == null || otherId == null) return false;
        long cutoff = s.clock - 30L * RealmState.DAY;
        if (s.cursors.getOrDefault("provocation|" + realmId + "|" + otherId, -1L) >= s.clock) return true;
        if (s.cursors.getOrDefault("covert_incident|" + realmId + "|" + otherId, -1L) >= s.clock) return true;
        for (var b : s.breaches) {
            if (b.at >= cutoff && otherId.equals(b.party)) {
                var ch = s.charters.get(b.charter);
                if (ch != null && (realmId.equals(ch.overlord) || realmId.equals(ch.vassal))) return true;
            }
        }
        for (var e : s.events.values()) {
            if (e.admittedAt >= cutoff && otherId.equals(e.sponsor) && e.parties.contains(realmId)) return true;
        }
        return false;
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
    }

    /** Buys food for a short settlement from the best-stocked friendly settlement, asking player sellers per config (SPEC-05 / LR-22). */
    static boolean importFood(MinecraftServer server, RealmState s, Realm realm, UUID buyer) {
        return importFood(server, s, realm, buyer, null);
    }

    static boolean importFood(MinecraftServer server, RealmState s, Realm realm, UUID buyer, Effects fx) {
        var life = s.life.get(buyer);
        int need = life == null ? 24 : Math.max(12, PopulationService.dailyNutrition(life) * 3);
        Currency currency = s.currencyOf(realm.id);
        int minReserveDays = RealmConfig.get(RealmConfig.ESSENTIAL_RESERVE_DAYS, 2) + 4;
        RealmConfig.NpcFoodPurchases playerPolicy = RealmConfig.get(RealmConfig.NPC_FOOD_PURCHASES, RealmConfig.NpcFoodPurchases.ASK);
        record ProposalCandidate(UUID seller, List<Stack> goods, long price) { }
        ProposalCandidate pendingProposal = null;

        for (var e : s.life.entrySet()) {
            UUID seller = e.getKey();
            if (seller.equals(buyer)) continue;
            UUID sellerRealmId = s.sovereignty.get(seller);
            if (sellerRealmId == null) continue;
            if (atWar(s, realm.id, sellerRealmId)) continue;
            Polity.Realm sellerRealm = s.realms.get(sellerRealmId);
            boolean playerSeller = sellerRealm != null && !RealmService.npcRuled(server, sellerRealm);
            if (playerSeller && playerPolicy == RealmConfig.NpcFoodPurchases.NEVER) continue;

            var sellerLife = e.getValue();
            int dailySellerNeed = Math.max(1, PopulationService.dailyNutrition(sellerLife));
            double sellerDays = PopulationService.foodDays(s, seller);
            if (sellerDays < Math.max(8, minReserveDays)) continue;
            // Cap what we ask for so the seller always retains at least essentialReserveDays + 4 days of food.
            long totalSellerNutrition = (long) Math.floor(sellerDays * dailySellerNeed);
            long spareNutrition = totalSellerNutrition - (long) minReserveDays * dailySellerNeed;
            if (spareNutrition < need / 2) continue;
            int targetNutrition = (int) Math.min(need, spareNutrition);

            var store = RealmService.settlementStore(s, seller, Economy.StoreKind.GRANARY).or(() -> RealmService.settlementStore(s, seller, Economy.StoreKind.GENERAL)).orElse(null);
            if (store == null) continue;
            List<Stack> goods = new ArrayList<>();
            int got = 0;
            for (Stack st : Stores.available(store)) {
                int each = RealmItems.nutrition(st);
                if (each <= 0 || PopulationService.isSeed(st)) continue;
                long n = Math.min(st.count, (targetNutrition - got + each - 1) / each);
                if (n <= 0) continue;
                goods.add(st.withCount(n));
                got += n * each;
                if (got >= targetNutrition) break;
            }
            if (got < need / 2) continue;
            long price = TradeService.price(goods, currency, 10);
            var treasury = RealmService.treasury(s, realm.id).orElse(null);
            if (treasury == null || Stores.availableMoney(treasury, currency) < price) return false;
            if (playerSeller && playerPolicy == RealmConfig.NpcFoodPurchases.ASK) {
                if (pendingProposal == null) pendingProposal = new ProposalCandidate(seller, goods, price);
                continue;
            }
            try {
                TradeService.agree(s, seller, buyer, goods, price);
                return true;
            } catch (Stores.Refusal r) {
                continue;
            }
        }
        // No immediate seller available: send a PROPOSED offer to the first eligible player-led seller (no reservation, not counted as arriving food).
        if (pendingProposal != null) {
            try {
                TradeService.propose(server, s, pendingProposal.seller(), buyer, pendingProposal.goods(), pendingProposal.price());
                if (fx != null) fx.changed();
            } catch (Stores.Refusal ignored) {
                // Duplicate open proposal or invalid store; planner may try another seller tomorrow.
            }
        }
        return false;
    }

    private static boolean atWar(RealmState s, UUID a, UUID b) {
        if (a == null || b == null || a.equals(b)) return false;
        for (Army army : s.armies.values()) {
            if (army.status == ArmyStatus.DISBANDED || army.target == null) continue;
            UUID targetRealm = s.sovereignty.get(army.target);
            if (a.equals(army.realm) && b.equals(targetRealm)) return true;
            if (b.equals(army.realm) && a.equals(targetRealm)) return true;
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
        // CONCEDED -> ENDED after 5 quiet days (SPEC-08).
        for (Uprising u : s.uprisings.values()) {
            if (!realm.id.equals(u.realm) || !"CONCEDED".equals(u.status)) continue;
            long concededAt = u.concededAt >= 0 ? u.concededAt : u.since;
            if (s.clock - concededAt >= 5L * RealmState.DAY) {
                u.status = "ENDED";
                fx.changed();
            }
        }
        for (UUID settlement : new ArrayList<>(realm.settlements)) {
            var life = s.life.get(settlement);
            if (life == null) continue;
            Uprising existing = s.uprisings.values().stream()
                    .filter(u -> settlement.equals(u.settlement) && !"ENDED".equals(u.status) && !"CONCEDED".equals(u.status))
                    .findFirst().orElse(null);
            if (existing == null) {
                long cooldownUntil = s.cursors.getOrDefault("uprising.cd." + settlement, 0L);
                if (s.clock < cooldownUntil) continue;
                if ((life.grievance >= 75 && realm.legitimacy < 35 && life.adults >= 4 && !settlement.equals(realm.capital))
                        || (life.grievance >= 85 && life.adults >= 6 && realm.legitimacy < 25)) {
                    Uprising u = new Uprising();
                    u.id = UUID.randomUUID();
                    u.realm = realm.id;
                    u.settlement = settlement;
                    u.since = s.clock;
                    GrievanceKind topKind = largestGrievance(life);
                    u.cause = topKind == null ? "GRIEVANCE" : topKind.name();
                    u.demand = demandForCause(topKind);
                    for (Person p : s.people.values()) {
                        if (!settlement.equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT || PopulationService.isOfficial(s, p.id)) continue;
                        if (u.leader == null) u.leader = p.id;
                        if (u.supporters.size() < Math.max(2, life.adults * life.grievance / 150)) u.supporters.add(p.id);
                    }
                    if (u.leader == null) continue;
                    s.uprisings.put(u.id, u);
                    s.news(realm.id, "realm.mcakingdoms.news.uprising_organizing", Visibility.PUBLIC, "upr|" + u.id, name(server, settlement), u.supporters.size());
                    fx.changed();
                }
                continue;
            }
            if ("ORGANIZING".equals(existing.status) && s.clock - existing.since > 3 * RealmState.DAY) {
                var view = McaKingdomsApi.get(server).getSettlement(settlement).orElse(null);
                if (view == null) continue;
                var e = EventGate.prepare(s, EventClass.UPRISING, null, List.of(realm.id), "uprising:" + view.displayName(), view.dimension().location().toString(),
                        view.anchor(), Math.max(48, view.radius()), List.of("secede", "detain_leaders"), "secede", existing.id, "uprising");
                existing.event = e.id;
                existing.status = "READY";
                fx.changed();
            } else if ("READY".equals(existing.status)) {
                MajorEvent e = existing.event == null ? null : s.events.get(existing.event);
                int soldiers = stationedFriendlySoldiers(s, realm.id, settlement);
                if (e == null || e.status == EventStatus.CANCELLED || s.clock - existing.since >= 14L * RealmState.DAY) {
                    // Remote resolution when event is missing, cancelled, or aged 14 days (SPEC-08 / LR-07 / MIG-06).
                    if (e != null && e.status == EventStatus.WAITING) {
                        EventGate.cancel(s, e, "realm.mcakingdoms.event.outcome.lapsed", fx);
                    }
                    resolveUprisingRemotely(server, s, realm, existing, life, soldiers, fx);
                    continue;
                }
                if (e.status != EventStatus.ADMITTED) continue;
                var random = new SplittableRandom(e.seed);
                int strength = existing.supporters.size() * (50 + random.nextInt(50));
                int defence = soldiers * (60 + random.nextInt(50)) + realm.legitimacy;
                if (strength > defence) secede(server, s, realm, existing, e, fx);
                else {
                    existing.status = "ENDED";
                    PopulationService.easeAll(life, 10);
                    s.cursors.put("uprising.cd." + settlement, s.clock + 5L * RealmState.DAY);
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

    static GrievanceKind largestGrievance(Life life) {
        if (life == null || life.grievances.isEmpty()) return null;
        GrievanceKind best = null;
        int bestWeight = -1;
        for (var entry : life.grievances.entrySet()) {
            int w = entry.getValue().weight;
            if (w > bestWeight) {
                bestWeight = w;
                best = entry.getKey();
            }
        }
        return best;
    }

    static String demandForCause(GrievanceKind kind) {
        if (kind == null) return "independence";
        return switch (kind) {
            case TAX_BURDEN -> "lower_taxes";
            case SHORTAGE, THIRST -> "food";
            case UNJUST_DETENTION, CORRUPTION -> "justice";
            case WAR_LOSSES, FAILED_PROTECTION -> "peace";
            default -> "independence";
        };
    }

    /** Counts soldiers across all friendly armies stationed at {@code settlement} (not only those based there; SPEC-08). */
    static int stationedFriendlySoldiers(RealmState s, UUID realmId, UUID settlement) {
        int total = 0;
        for (var a : s.armies.values()) {
            if (a.status == ArmyStatus.DISBANDED) continue;
            if (!WarService.isFriendlyOrChartered(s, realmId, a.realm)) continue;
            boolean stationedHere = settlement.equals(a.target)
                    || (a.target == null && settlement.equals(a.home))
                    || (a.status == ArmyStatus.MUSTERING && settlement.equals(a.home));
            if (stationedHere) {
                total += a.roster.size() + a.units.size();
            }
        }
        return total;
    }

    /**
     * Resolves an unattended/cancelled uprising from recorded strength with zero casualties (SPEC-08 / LR-07 / MIG-06).
     * A player ruler NEVER loses office remotely.
     */
    static void resolveUprisingRemotely(
            MinecraftServer server, RealmState s, Realm realm, Uprising u, Life life, int garrisonSoldiers, Effects fx) {
        double supStrength = u.supporters.size() * (1.0 + life.grievance / 200.0);
        double defStrength = garrisonSoldiers * (1.0 + realm.legitimacy / 200.0);
        boolean supportersWin = supStrength > defStrength && garrisonSoldiers == 0
                ? supStrength > (1.0 + realm.legitimacy / 100.0)
                : supStrength > defStrength;
        // If event was cancelled before 14 days as a MIG-06 lapse with defenders present, settle cleanly without casualties.
        if (supportersWin) {
            boolean isCapital = u.settlement.equals(realm.capital);
            if (!isCapital && server != null) {
                secedeDirect(server, s, realm, u, fx);
            } else if (RealmService.npcRuled(server, realm)) {
                realm.court.ruler = null;
                if (server != null) RealmService.maintainCourt(server, s, realm);
                PopulationService.easeAll(life, 15);
                s.news(realm.id, "realm.mcakingdoms.news.uprising_ruler_replaced", Visibility.PUBLIC, "upr-rep|" + u.id, realm.name);
            } else {
                // Player ruler never loses office remotely: lose 15 legitimacy and publish a relief ordinance.
                realm.legitimacy = Math.max(0, realm.legitimacy - 15);
                preset(s, realm, "mcakingdoms:relief", "concession");
                PopulationService.ease(life, GrievanceKind.TAX_BURDEN, 20);
                s.news(realm.id, "realm.mcakingdoms.news.uprising_conceded_remote", Visibility.PUBLIC, "upr-rem|" + u.id, realm.name);
            }
        } else {
            GrievanceKind top = largestGrievance(life);
            if (top != null) PopulationService.ease(life, top, 20);
            else PopulationService.easeAll(life, 20);
            s.news(realm.id, "realm.mcakingdoms.news.uprising_lapsed", Visibility.PUBLIC, "upr-lap|" + u.id,
                    server == null ? "?" : name(server, u.settlement));
        }
        u.status = "ENDED";
        s.cursors.put("uprising.cd." + u.settlement, s.clock + 5L * RealmState.DAY);
        fx.changed();
    }

    /** Non-capital secession triggered by remote uprising resolution (zero casualties). */
    private static void secedeDirect(MinecraftServer server, RealmState s, Realm from, Uprising u, Effects fx) {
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
        var life = s.life.get(u.settlement);
        if (life != null) { life.grievances.clear(); life.grievance = 10; }
        from.legitimacy = Math.max(0, from.legitimacy - 10);
        s.news(free.id, "realm.mcakingdoms.news.seceded", Visibility.PUBLIC, "seceded|" + u.id, name, from.name);
        fx.changed();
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
