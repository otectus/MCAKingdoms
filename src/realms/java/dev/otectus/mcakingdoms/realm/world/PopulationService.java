package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence;
import dev.otectus.mcakingdoms.compat.mca.McaPopulation;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;
import java.util.concurrent.ConcurrentHashMap;

/**
 * People and their needs (handoff 8). The person register follows MCA's canonical residents (read even while their
 * chunks are unloaded) and live sightings; it never keeps a second copy of anyone. Births are MCA's: a child appears in
 * the register when MCA records them. Food and water are consumed from real stores by the one needs owner (Kingdoms when
 * Townstead is absent; Townstead's own needs when present). Shortage brings hunger, lower work, grievance and emigration,
 * never death: {@link #protect} cancels deprivation damage to managed people and nothing else.
 */
public final class PopulationService {
    private PopulationService() {
    }

    /** One live sighting, buffered and applied in the next scheduler pass (no per-entity store writes). */
    record Sighting(UUID id, String name, boolean adult, String profession, UUID settlement, String dimension, long pos, long seenAt) { }

    private static final Map<MinecraftServer, Map<UUID, Sighting>> SIGHTINGS = new ConcurrentHashMap<>();

    public static void clear(MinecraftServer server) {
        SIGHTINGS.remove(server);
    }

    /** Called from the entity sampler: records an MCA villager (or vanilla villager) as last seen. */
    public static void observe(LivingEntity entity) {
        if (dev.otectus.mcakingdoms.compat.EntityFilters.isExcluded(entity)
                || !(entity.level() instanceof ServerLevel level) || !(entity instanceof Villager)) return;
        MinecraftServer server = level.getServer();
        var settlement = McaKingdomsApi.get(server).getResidence(entity).or(() -> McaKingdomsApi.get(server).getSettlementAt(level, entity.blockPosition()));
        String profession = BuiltInRegistries.VILLAGER_PROFESSION.getKey(((Villager) entity).getVillagerData().getProfession()).toString();
        SIGHTINGS.computeIfAbsent(server, s -> new ConcurrentHashMap<>()).put(entity.getUUID(), new Sighting(entity.getUUID(), entity.getName().getString(),
                !entity.isBaby(), profession, settlement.map(SettlementView::id).orElse(null), level.dimension().location().toString(), entity.blockPosition().asLong(),
                RealmService.state(server).clock));
    }

    /** Applies buffered sightings to the register (inside a scheduler commit). */
    static void applySightings(MinecraftServer server, RealmState s) {
        Map<UUID, Sighting> buffer = SIGHTINGS.get(server);
        if (buffer == null || buffer.isEmpty()) return;
        List<Sighting> batch = new ArrayList<>(buffer.values());
        buffer.clear();
        dev.otectus.mcakingdoms.perf.KingdomsTiming.count(dev.otectus.mcakingdoms.perf.KingdomsTiming.Counter.SIGHTINGS_APPLIED, batch.size());
        for (Sighting sight : batch) {
            Person p = s.people.get(sight.id());
            if (p == null) {
                if (s.people.size() >= RealmState.PEOPLE) continue;
                p = new Person();
                p.id = sight.id();
                p.bornAt = s.clock;
                p.firstSeenDay = s.day();
                s.people.put(p.id, p);
            }
            if (p.firstSeenDay < 0) p.firstSeenDay = s.day();
            p.known = true;
            p.name = sight.name();
            p.adult = sight.adult();
            p.profession = sight.profession();
            if (p.status == PersonStatus.DECEASED) {
                // Revived (e.g. MCA / MCACorpses Staff of Life) and seen alive again.
                p.status = PersonStatus.RESIDENT;
            }
            if (sight.settlement() != null && p.status == PersonStatus.RESIDENT) p.settlement = McaKingdomsApi.get(server).resolveSettlementId(sight.settlement());
            p.lastSeen = sight.seenAt();
            p.lastDimension = sight.dimension();
            p.lastPos = sight.pos();
        }
    }

    /**
     * Reads MCA's resident list for one settlement into the register: new residents join (a child with recorded parents
     * is a birth, observed once), residents MCA no longer lists and whose family record says deceased are marked deceased.
     * Nobody is removed because they are unloaded, travelling or missing from a snapshot.
     */
    static void census(MinecraftServer server, RealmState s, SettlementView v, Life life) {
        String ref = v.externalRefs().get(dev.otectus.mcakingdoms.compat.mca.McaCompat.EXTERNAL_REF);
        var id = McaPopulation.villageId(ref);
        ServerLevel level = server.getLevel(v.dimension());
        Optional<McaPopulation.Snapshot> snapshot = id.isPresent() && level != null ? McaPopulation.village(level, id.get()) : Optional.empty();
        if (snapshot.isPresent()) {
            life.beds = snapshot.get().beds();
            for (UUID resident : snapshot.get().residents()) {
                Person p = s.people.get(resident);
                if (p == null) {
                    if (s.people.size() >= RealmState.PEOPLE) break;
                    p = new Person();
                    p.id = resident;
                    p.settlement = v.id();
                    var family = McaFamilyEvidence.record(server, resident);
                    p.name = family.map(McaFamilyEvidence.FamilyRecord::name).orElse("");
                    boolean child = family.map(f -> !f.parents().isEmpty()).orElse(false) && life.lastPopulationSurvey >= 0;
                    p.bornAt = child ? s.clock : -1;
                    p.firstSeenDay = s.day();
                    if (child) {
                        p.adult = false;
                        s.news(s.sovereignty.get(v.id()), "realm.mcakingdoms.news.birth", Conflict.Visibility.PUBLIC, "birth|" + resident, p.name.isEmpty() ? "?" : p.name, v.displayName());
                    }
                    s.people.put(resident, p);
                } else if (p.status == PersonStatus.EMIGRATED || p.status == PersonStatus.MISSING
                        || (p.status == PersonStatus.DECEASED && !McaFamilyEvidence.record(server, resident).map(McaFamilyEvidence.FamilyRecord::deceased).orElse(false))) {
                    p.status = PersonStatus.RESIDENT;
                    p.settlement = v.id();
                }
            }
        }
        int adults = 0, children = 0;
        for (Person p : s.people.values()) {
            if (!v.id().equals(p.settlement) || p.status == PersonStatus.DECEASED || p.status == PersonStatus.EMIGRATED) continue;
            boolean townsteadDead = p.status == PersonStatus.RESIDENT && s.clock - p.lastSeen > RealmState.DAY
                    && TownsteadCooperation.alive(server, p.id).map(alive -> !alive).orElse(false);
            if (p.status == PersonStatus.RESIDENT && (townsteadDead || McaFamilyEvidence.record(server, p.id).map(McaFamilyEvidence.FamilyRecord::deceased).orElse(false))) {
                p.status = PersonStatus.DECEASED;
                p.lease = null;
                continue;
            }
            if (p.firstSeenDay < 0) p.firstSeenDay = s.day();
            // SPEC-21 / LR-20: unloaded children become adults in realm records after 96 game days (MCA age always wins when loaded).
            if (!p.adult && p.status == PersonStatus.RESIDENT && s.day() - p.firstSeenDay >= 96L
                    && (p.lastSeen <= 0L || s.clock - p.lastSeen >= RealmState.DAY)) {
                p.adult = true;
            }
            if (p.adult) adults++; else children++;
        }
        life.adults = adults;
        life.children = children;
        life.residents = snapshot.map(McaPopulation.Snapshot::population).filter(n -> n > 0).orElse(adults + children);
        if (life.beds == 0) life.beds = Math.max(life.residents, (int) s.facilities.values().stream()
                .filter(f -> v.id().equals(f.settlement) && f.function == FacilityFunction.HOUSING && !f.damaged).mapToInt(f -> f.capacity).sum());
        life.lastPopulationSurvey = s.clock;
    }

    /** Nutrition residents need per day, configured by {@code population_rules} (defaults: adults 6, children 3). */
    public static int dailyNutrition(Life life) {
        var rule = dev.otectus.mcakingdoms.realm.RealmDefinitions.active().populationRule();
        return life.adults * rule.adultNutrition() + life.children * rule.childNutrition();
    }

    /**
     * One day of needs for one settlement, consumed from its real food stores. Returns the effects for presentation.
     * Shortage raises hunger and grievance and lowers productivity; it never harms anyone.
     */
    static void accountNeeds(MinecraftServer server, RealmState s, SettlementView v, Life life) {
        boolean townstead = net.minecraftforge.fml.ModList.get().isLoaded("townstead");
        boolean internal = RealmConfig.get(RealmConfig.NEEDS, true) && !townstead;
        life.needsOwner = townstead ? "townstead" : internal ? "internal" : "disabled";
        UUID realm = s.sovereignty.get(v.id());
        if (townstead) TownsteadCooperation.readNeeds(server, s, v, life);
        if (internal) {
            int need = dailyNutrition(life);
            int got = consumeFood(s, v.id(), realm, need);
            int shortPercent = need == 0 ? 0 : (int) ((long) (need - got) * 100 / need);
            if (shortPercent > 0) {
                life.hunger = Math.min(100, life.hunger + Math.max(10, shortPercent / 2));
                life.daysShort++;
                grievance(s, life, GrievanceKind.SHORTAGE, Math.min(40, 5 + shortPercent / 3), "short:" + shortPercent);
                s.news(realm, "realm.mcakingdoms.news.food_short", Conflict.Visibility.REALM, "food|" + v.id() + "|" + s.day(), v.displayName(), shortPercent);
            } else {
                life.hunger = Math.max(0, life.hunger - 25);
                life.daysShort = 0;
                ease(life, GrievanceKind.SHORTAGE, 5);
            }
            boolean water = hasWater(s, v.id());
            if (!water) {
                int buckets = consumeWater(s, v.id(), realm, Math.max(1, life.residents / 6));
                water = buckets > 0;
            }
            if (water) { life.thirst = Math.max(0, life.thirst - 30); ease(life, GrievanceKind.THIRST, 5); }
            else { life.thirst = Math.min(100, life.thirst + 20); grievance(s, life, GrievanceKind.THIRST, 15, "no water"); }
        }
        int housingGap = Math.max(0, life.residents - life.beds);
        if (housingGap > 0) grievance(s, life, GrievanceKind.HOUSING, Math.min(30, housingGap * 5), "beds:" + housingGap);
        else ease(life, GrievanceKind.HOUSING, 5);
        applyDailyGrievanceRules(s, v.id(), realm, life);
        life.productivityPercent = Math.max(25, 100 - life.hunger / 2 - life.thirst / 3 - Math.max(0, life.grievance - 50) / 2);
        recomputeGrievance(life);
        if (realm != null) {
            var r = s.realms.get(realm);
            if (r != null) r.legitimacy = Math.max(0, Math.min(100, r.legitimacy + (life.grievance > 60 ? -1 : life.grievance < 20 ? 1 : 0)));
        }
    }

    /**
     * Daily grievance rules (SPEC-08 / LR-09 / MIG-11):
     * TAX_BURDEN scales above 10% (1000 bp) and eases by 3/day at or below 10%;
     * past event grievances decay by {@code population.grievanceDecayPerDay} after two quiet days.
     */
    public static void applyDailyGrievanceRules(RealmState s, UUID settlementId, UUID realmId, Life life) {
        if (s == null || life == null) return;
        // TAX_BURDEN from active ordinance
        if (realmId != null) {
            var ordOpt = Fiscal.inForce(s, realmId, s.clock);
            if (ordOpt.isPresent()) {
                var ord = ordOpt.get();
                long highestBp = Math.max(ord.productionLevyBp, Math.max(ord.tradeTaxBp, ord.businessTaxBp));
                if (highestBp > 1000L) {
                    int delta = (int) ((highestBp - 1000L) / 500L);
                    if (delta > 0) {
                        raise(s, life, GrievanceKind.TAX_BURDEN, delta, highestBp + "bp");
                    }
                } else {
                    ease(life, GrievanceKind.TAX_BURDEN, 3);
                }
            }
        }
        // Decay past grievances after two quiet days without a new cause (MIG-11)
        int decay = RealmConfig.get(RealmConfig.GRIEVANCE_DECAY_PER_DAY, 2);
        if (decay > 0) {
            boolean occupied = settlementId != null && s.occupations.containsKey(settlementId);
            for (GrievanceKind kind : List.of(
                    GrievanceKind.OCCUPATION,
                    GrievanceKind.WAR_LOSSES,
                    GrievanceKind.FAILED_PROTECTION,
                    GrievanceKind.IGNORED_PETITION,
                    GrievanceKind.UNJUST_DETENTION,
                    GrievanceKind.CORRUPTION,
                    GrievanceKind.BROKEN_PROMISE)) {
                if (kind == GrievanceKind.OCCUPATION && occupied) continue;
                Grievance g = life.grievances.get(kind);
                if (g == null) continue;
                long quietFor = s.clock - Math.max(g.since, g.updated);
                if (quietFor >= 2L * RealmState.DAY) {
                    ease(life, kind, decay);
                }
            }
        }
        recomputeGrievance(life);
    }

    /** Legacy halved grievance adder kept for existing callers. */
    public static void grievance(RealmState s, Life life, GrievanceKind kind, int weight, String detail) {
        Grievance g = life.grievances.computeIfAbsent(kind, k -> { Grievance n = new Grievance(); n.kind = k; n.since = s.clock; return n; });
        g.weight = Math.min(60, Math.max(g.weight, 0) + Math.max(1, weight / 2));
        g.updated = s.clock;
        g.detail = detail == null ? "" : detail;
        recomputeGrievance(life);
    }

    /** Adds exact net grievance points on the 0..60 per-kind scale (SPEC-08 / LR-09). */
    public static void raise(RealmState s, Life life, GrievanceKind kind, int points, String detail) {
        if (s == null || life == null || kind == null || points <= 0) return;
        Grievance g = life.grievances.computeIfAbsent(kind, k -> { Grievance n = new Grievance(); n.kind = k; n.since = s.clock; return n; });
        g.weight = Math.min(60, Math.max(g.weight, 0) + points);
        g.updated = s.clock;
        g.detail = detail == null ? "" : detail;
        recomputeGrievance(life);
    }

    public static void ease(Life life, GrievanceKind kind, int amount) {
        if (life == null || kind == null || amount <= 0) return;
        Grievance g = life.grievances.get(kind);
        if (g == null) return;
        g.weight -= amount;
        if (g.weight <= 0) life.grievances.remove(kind);
        recomputeGrievance(life);
    }

    /** Eases every active grievance kind by {@code amount} (e.g. festivals ease all by 2). */
    public static void easeAll(Life life, int amount) {
        if (life == null || amount <= 0) return;
        for (GrievanceKind kind : new ArrayList<>(life.grievances.keySet())) {
            Grievance g = life.grievances.get(kind);
            if (g == null) continue;
            g.weight -= amount;
            if (g.weight <= 0) life.grievances.remove(kind);
        }
        recomputeGrievance(life);
    }

    public static void recomputeGrievance(Life life) {
        if (life == null) return;
        int sum = 0;
        for (Grievance g : life.grievances.values()) {
            sum = Math.min(100, sum + Math.max(0, g.weight));
        }
        life.grievance = sum;
    }

    /** Applies a one-time legitimacy adjustment keyed by {@code receiptKey} (SPEC-08). */
    public static void adjustLegitimacyOnce(RealmState s, UUID realmId, String receiptKey, int delta) {
        if (s == null || realmId == null || receiptKey == null || receiptKey.isBlank() || delta == 0) return;
        String cursor = "legit|" + realmId + "|" + receiptKey;
        if (s.cursors.containsKey(cursor)) return;
        var realm = s.realms.get(realmId);
        if (realm == null) return;
        realm.legitimacy = Math.max(0, Math.min(100, realm.legitimacy + delta));
        s.cursors.put(cursor, s.clock);
    }

    /** Records an official corruption event (+8 CORRUPTION grievance; SPEC-08). */
    public static void recordCorruption(RealmState s, UUID settlementId, String detail) {
        if (s == null || settlementId == null) return;
        Life life = s.life.get(settlementId);
        if (life != null) raise(s, life, GrievanceKind.CORRUPTION, 8, detail);
    }

    static boolean hasWater(RealmState s, UUID settlement) {
        for (Facility f : s.facilities.values()) if (settlement.equals(f.settlement) && f.function == FacilityFunction.WELL && !f.damaged) return true;
        for (Site site : s.sites.values()) if (settlement.equals(site.settlement) && site.kind == SiteKind.WELL && site.capacity > 0) return true;
        return false;
    }

    /** Eats from the settlement's granary, then its general store, lowest-nutrition stacks first; returns nutrition eaten. */
    static int consumeFood(RealmState s, UUID settlement, UUID realm, int need) {
        int eaten = 0;
        List<Stack> used = new ArrayList<>();
        for (Economy.StoreKind kind : List.of(Economy.StoreKind.GRANARY, Economy.StoreKind.GENERAL)) {
            var store = RealmService.settlementStore(s, settlement, kind).orElse(null);
            if (store == null) continue;
            List<Stack> food = new ArrayList<>();
            for (Stack st : Stores.available(store)) if (RealmItems.nutrition(st) > 0 && !isSeed(st)) food.add(st);
            food.sort(Comparator.comparingInt(RealmItems::nutrition));
            for (Stack st : food) {
                if (eaten >= need) break;
                int each = RealmItems.nutrition(st);
                long count = Math.min(st.count, (need - eaten + each - 1) / each);
                if (count <= 0) continue;
                Stack take = st.withCount(count);
                Stores.take(store, List.of(take));
                Stack.merge(used, List.of(take));
                eaten += (int) (count * each);
            }
        }
        if (!used.isEmpty()) s.record(realm, Economy.LedgerKind.CONSUMPTION, "settlement stores", "residents' meals", used, 0, "", settlement, "daily food");
        return Math.min(eaten, need);
    }

    /** Seed stock is never eaten (the seed reserve protects next season's harvest). */
    static boolean isSeed(Stack stack) {
        return stack.item.endsWith("_seeds") || stack.item.equals("minecraft:wheat_seeds");
    }

    static int consumeWater(RealmState s, UUID settlement, UUID realm, int buckets) {
        var store = RealmService.settlementStore(s, settlement, Economy.StoreKind.GENERAL).orElse(null);
        if (store == null) return 0;
        long have = Stack.countItem(Stores.available(store), "minecraft:water_bucket");
        long use = Math.min(have, buckets);
        if (use <= 0) return 0;
        Stores.take(store, List.of(RealmItems.stackOf("minecraft:water_bucket", use)));
        // The bucket is a recipe remainder: it stays in custody.
        try { Stores.put(store, List.of(RealmItems.stackOf("minecraft:bucket", use))); } catch (Stores.Refusal full) { /* a full store loses no water; buckets remain counted below */ }
        s.record(realm, Economy.LedgerKind.CONSUMPTION, "settlement stores", "residents' water", List.of(RealmItems.stackOf("minecraft:water_bucket", use)), 0, "", settlement, "water; buckets returned");
        return (int) use;
    }

    /** Days the settlement's food would last at current consumption (for planning and reserve protection). */
    public static double foodDays(RealmState s, UUID settlement) {
        Life life = s.life.get(settlement);
        int need = life == null ? 0 : dailyNutrition(life);
        long nutrition = 0;
        for (Economy.StoreKind kind : List.of(Economy.StoreKind.GRANARY, Economy.StoreKind.GENERAL)) {
            var store = RealmService.settlementStore(s, settlement, kind).orElse(null);
            if (store == null) continue;
            for (Stack st : Stores.available(store)) if (!isSeed(st)) nutrition += (long) RealmItems.nutrition(st) * st.count;
        }
        return need == 0 ? 99 : (double) nutrition / need;
    }

    // ---- deprivation guard -------------------------------------------------------------------------------------------

    /**
     * True when {@code source} is deprivation damage (starvation, or a provider's thirst/dehydration damage) to a person
     * this simulation manages; the caller cancels it. Combat and every other damage are never touched.
     */
    public static boolean protect(LivingEntity entity, DamageSource source) {
        if (!RealmConfig.get(RealmConfig.DEPRIVATION_PROTECTION, true) || entity.level().isClientSide()) return false;
        boolean deprivation = source.is(DamageTypes.STARVE);
        if (!deprivation) {
            String id = source.typeHolder().unwrapKey().map(k -> k.location().getPath()).orElse("");
            deprivation = id.contains("thirst") || id.contains("dehydrat") || id.contains("starv");
        }
        if (!deprivation || !(entity.level() instanceof ServerLevel level)) return false;
        if (entity instanceof net.minecraft.world.entity.player.Player) return false;
        RealmState s = RealmService.state(level.getServer());
        Person p = s.people.get(entity.getUUID());
        if (p != null && p.status != PersonStatus.DECEASED) return true;
        for (var army : s.armies.values()) if (army.roster.contains(entity.getUUID())) return true;
        return s.custody.values().stream().anyMatch(c -> c.person.equals(entity.getUUID()) && RealmService.active(c));
    }

    // ---- migration ---------------------------------------------------------------------------------------------------

    /**
     * After several days of serious hunger, one free adult of the settlement emigrates to a settlement of any realm with
     * food and free beds, walking there as a real person: the entity must be loaded so it can be handed to travel custody.
     * Returns the travel record to start (the caller packs the entity after its commit).
     */
    static Optional<Travel> planEmigration(MinecraftServer server, RealmState s, SettlementView from, Life life) {
        if (life.hunger < 70 || life.daysShort < 3) return Optional.empty();
        SettlementView best = null;
        double bestDays = 3;
        for (var e : s.life.entrySet()) {
            if (e.getKey().equals(from.id())) continue;
            Life other = e.getValue();
            if (other.beds <= other.residents) continue;
            double days = foodDays(s, e.getKey());
            if (days < bestDays) continue;
            var view = McaKingdomsApi.get(server).getSettlement(e.getKey()).orElse(null);
            if (view == null || !view.dimension().equals(from.dimension())) continue;
            best = view;
            bestDays = days;
        }
        if (best == null) return Optional.empty();
        ServerLevel level = server.getLevel(from.dimension());
        if (level == null) return Optional.empty();
        for (Person p : s.people.values()) {
            if (!from.id().equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT || !available(p)) continue;
            if (isOfficial(s, p.id)) continue;
            var entity = level.getEntity(p.id);
            if (!(entity instanceof Mob)) continue;
            Travel t = new Travel();
            t.person = p.id;
            t.operation = UUID.randomUUID();
            t.dimension = best.dimension().location().toString();
            t.destination = best.anchor().asLong();
            double distance = Math.sqrt(entity.blockPosition().distSqr(best.anchor()));
            t.arriveAt = s.clock + Math.max(1200, (long) (distance / 0.08));
            t.reason = "emigration:" + best.id();
            return Optional.of(t);
        }
        return Optional.empty();
    }

    /**
     * Whether a person can take a new lease: free, or only on ordinary production work (which yields to building,
     * service, travel and muster; one active lease at a time is kept by {@link #takeLease}).
     */
    public static boolean available(Person p) {
        return p.lease == null || "work".equals(p.leaseKind);
    }

    /** Gives a person one new lease, ending any production-work lease they held. */
    public static void takeLease(RealmState s, Person p, UUID lease, String kind) {
        if (p.lease != null && "work".equals(p.leaseKind)) {
            var order = s.orders.get(p.lease);
            if (order != null) order.workers.remove(p.id);
        }
        p.lease = lease;
        p.leaseKind = kind;
        p.leaseSince = s.clock;
    }

    static boolean isOfficial(RealmState s, UUID person) {
        for (var r : s.realms.values()) {
            if (r.court.ruler != null && person.equals(r.court.ruler.id)) return true;
            for (var o : r.court.officials.values()) if (o != null && person.equals(o.id)) return true;
        }
        return false;
    }

    /**
     * Limited generated immigration: when a settlement has free beds, food for several days and remaining budget, one
     * immigrant arrives at its anchor (loaded chunks only), with provenance recorded. A devastated town is never refilled.
     */
    static boolean immigrationDue(RealmState s, Life life, UUID settlement) {
        int budget = Math.min(RealmConfig.get(RealmConfig.IMMIGRANTS_PER_TEN_DAYS, 2),
                dev.otectus.mcakingdoms.realm.RealmDefinitions.active().populationRule().immigrantsPerTenDays());
        if (budget <= 0) return false;
        if (s.clock >= life.immigrationBudgetResetAt) { life.immigrationBudget = budget; life.immigrationBudgetResetAt = s.clock + 10 * RealmState.DAY; }
        if (life.immigrationBudget <= 0 || life.beds <= life.residents || life.residents < 3) return false;
        if (life.grievance >= 50 || life.hunger > 0) return false;
        return foodDays(s, settlement) >= 4;
    }

    /** Spawns one generated immigrant (an MCA villager when MCA is installed) at a loaded settlement anchor. */
    static Optional<UUID> spawnImmigrant(ServerLevel level, BlockPos anchor) {
        if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, anchor)) return Optional.empty();
        var types = List.of("mca:male_villager", "mca:female_villager");
        var random = level.getRandom();
        net.minecraft.world.entity.EntityType<?> type = null;
        String pick = types.get(random.nextInt(types.size()));
        var key = net.minecraft.resources.ResourceLocation.tryParse(pick);
        if (key != null && net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.containsKey(key)) type = net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getValue(key);
        if (type == null) type = net.minecraft.world.entity.EntityType.VILLAGER;
        Optional<BlockPos> safe = SafeGround.find(level, anchor.offset(random.nextInt(7) - 3, 0, random.nextInt(7) - 3), 4);
        if (safe.isEmpty()) return Optional.empty();
        BlockPos at = safe.get();
        var entity = type.create(level);
        if (!(entity instanceof Mob mob)) return Optional.empty();
        mob.moveTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, random.nextFloat() * 360F, 0);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(at), net.minecraft.world.entity.MobSpawnType.EVENT, null, null);
        mob.addTag("mcakingdoms:immigrant");
        return level.addFreshEntity(mob) ? Optional.of(mob.getUUID()) : Optional.empty();
    }
}
