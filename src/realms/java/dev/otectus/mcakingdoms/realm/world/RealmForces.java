package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.core.conflict.RealmForceAdapter;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * Living Realms implementation of {@link RealmForceAdapter} executing the Section 10.2 4-step saga:
 * 1. Reserve residents, food and money under operation ID O and commit RealmStore.
 * 2. Warfare commits company carrying provider op O.
 * 3. Consume reservation O and mark COMPLETED.
 * 4. Startup & 1200-tick reconciler cleans up any interrupted cross-store step (up to 8 ops/pass).
 */
public final class RealmForces implements RealmForceAdapter {
    private static final long RESERVATION_TIMEOUT_TICKS = 1_200L;

    @Override
    public boolean managesSettlement(MinecraftServer server, UUID settlementId) {
        if (server == null || settlementId == null || !RealmConfig.enabled()) return false;
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return false;
        RealmState s = store.read();
        UUID realmId = s.sovereignty.get(settlementId);
        return realmId != null && s.realms.containsKey(realmId);
    }

    @Override
    public ForceQuote quote(MinecraftServer server, UUID settlementId, int soldiers, int foodDays, long costPerSoldier) {
        if (server == null || settlementId == null || !RealmConfig.enabled()) {
            return ForceQuote.unavailable(settlementId, "warfare.mcakingdoms.adapter.unavailable", "Living Realms is disabled.");
        }
        RealmStore store = RealmService.store(server);
        if (!store.writable()) {
            return ForceQuote.unavailable(settlementId, "warfare.mcakingdoms.store.read_only", "Living Realms state is read-only.");
        }
        RealmState s = store.read();
        UUID realmId = s.sovereignty.get(settlementId);
        if (realmId == null || !s.realms.containsKey(realmId)) {
            return ForceQuote.unavailable(settlementId, "warfare.mcakingdoms.settlement.not_realm", "Settlement is not governed by a Living Realm.");
        }
        int availSoldiers = WarService.availableToMuster(server, s, settlementId);
        int nutritionPerDay = dev.otectus.mcakingdoms.warfare.WarfareConfig.get(
                dev.otectus.mcakingdoms.warfare.WarfareConfig.Companies.NUTRITION_PER_SOLDIER_DAY, 6);
        long foodNeeded = Math.max(0L, (long) soldiers * Math.max(0, foodDays) * Math.max(0, nutritionPerDay));
        long moneyNeeded = Math.max(0L, (long) soldiers * Math.max(0L, costPerSoldier));

        if (availSoldiers < soldiers) {
            return new ForceQuote(false, settlementId, soldiers, availSoldiers, foodDays, foodNeeded, moneyNeeded,
                    "realm.mcakingdoms.army.floor", "Only " + availSoldiers + " adult(s) can be spared without breaching the civilian floor.");
        }
        long foodAvail = availableFoodNutrition(s, settlementId);
        if (foodAvail < foodNeeded) {
            return new ForceQuote(false, settlementId, soldiers, availSoldiers, foodDays, foodNeeded, moneyNeeded,
                    "realm.mcakingdoms.army.block.food", "Settlement stores hold " + foodAvail + " nutrition; " + foodNeeded + " is needed.");
        }
        Currency currency = s.currencyOf(realmId);
        Economy.Store treasury = RealmService.treasury(s, realmId).orElse(null);
        long moneyAvail = treasury == null ? 0L : Stores.availableMoney(treasury, currency);
        if (moneyNeeded > 0L && moneyAvail < moneyNeeded) {
            return new ForceQuote(false, settlementId, soldiers, availSoldiers, foodDays, foodNeeded, moneyNeeded,
                    "realm.mcakingdoms.store.money_short", "Realm treasury holds " + moneyAvail + "; " + moneyNeeded + " is needed.");
        }
        if (moneyNeeded > 0L && (treasury == null || planTreasuryAppropriation(treasury, currency, moneyNeeded).isEmpty())) {
            return new ForceQuote(false, settlementId, soldiers, availSoldiers, foodDays, foodNeeded, moneyNeeded,
                    "realm.mcakingdoms.store.no_change", "Treasury coins cannot form " + moneyNeeded + " with exact change.");
        }
        return new ForceQuote(true, settlementId, soldiers, availSoldiers, foodDays, foodNeeded, moneyNeeded, "", "");
    }

    @Override
    public Reservation reserve(MinecraftServer server, UUID operationId, ForceQuote quote) {
        if (server == null || operationId == null || quote == null || !quote.available()) {
            return Reservation.denied(operationId, quote == null ? null : quote.settlementId(),
                    quote == null ? "warfare.mcakingdoms.adapter.unavailable" : quote.reasonKey(),
                    quote == null ? "Invalid force quote." : quote.fallbackMessage());
        }
        RealmStore store = RealmService.store(server);
        if (!store.writable()) {
            return Reservation.denied(operationId, quote.settlementId(), "warfare.mcakingdoms.store.read_only", "Realm store is read-only.");
        }
        try {
            return store.commit(server, "provider-force-reserve:" + operationId, s -> {
                RealmState.ProviderOp existing = s.providerOps.get(operationId);
                if (existing != null && ("RESERVED".equals(existing.stage) || "CONSUMED".equals(existing.stage) || "COMPLETED".equals(existing.stage))) {
                    return new Reservation(true, operationId, existing.settlement, List.copyOf(existing.residents),
                            existing.nutritionReserved, existing.moneyReserved, "", "");
                }
                UUID realmId = s.sovereignty.get(quote.settlementId());
                if (realmId == null) {
                    return Reservation.denied(operationId, quote.settlementId(), "warfare.mcakingdoms.settlement.not_realm", "Realm missing.");
                }
                // Select eligible free adults
                List<UUID> chosen = new ArrayList<>();
                for (Person p : s.people.values()) {
                    if (chosen.size() >= quote.requestedSoldiers()) break;
                    if (!quote.settlementId().equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT) continue;
                    if (!PopulationService.available(p) || PopulationService.isOfficial(s, p.id)) continue;
                    chosen.add(p.id);
                }
                if (chosen.size() < quote.requestedSoldiers()) {
                    return Reservation.denied(operationId, quote.settlementId(), "realm.mcakingdoms.army.floor", "Not enough available adults.");
                }
                // Reserve food stacks from granary/general store
                Economy.Store foodStore = foodStore(s, quote.settlementId()).orElse(null);
                List<Stack> foodStacks = foodStore == null ? List.of() : pickFoodStacks(foodStore, quote.nutritionRequired());
                long reservedNutrition = nutritionOf(foodStacks);
                if (quote.nutritionRequired() > 0L && (foodStore == null || reservedNutrition < quote.nutritionRequired())) {
                    return Reservation.denied(operationId, quote.settlementId(), "realm.mcakingdoms.army.block.food", "Not enough stored food.");
                }
                Economy.Store treasury = RealmService.treasury(s, realmId).orElse(null);
                Currency currency = s.currencyOf(realmId);
                if (quote.moneyRequired() > 0L && (treasury == null || Stores.availableMoney(treasury, currency) < quote.moneyRequired())) {
                    return Reservation.denied(operationId, quote.settlementId(), "realm.mcakingdoms.store.money_short", "Not enough realm treasury funds.");
                }
                if (quote.moneyRequired() > 0L && planTreasuryAppropriation(treasury, currency, quote.moneyRequired()).isEmpty()) {
                    return Reservation.denied(operationId, quote.settlementId(), "realm.mcakingdoms.store.no_change", "Treasury coins cannot make exact change.");
                }
                UUID foodResId = UUID.nameUUIDFromBytes(("provider-food|" + operationId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                if (foodStore != null && !foodStacks.isEmpty()) {
                    Stores.reserve(foodStore, foodResId, "warfare_company:" + operationId, operationId, foodStacks, 0L, currency, s.clock, s.clock + RESERVATION_TIMEOUT_TICKS * 4L);
                }
                if (treasury != null && quote.moneyRequired() > 0L) {
                    Stores.reserve(treasury, operationId, "warfare_company_cost:" + operationId, operationId, List.of(), quote.moneyRequired(), currency, s.clock, s.clock + RESERVATION_TIMEOUT_TICKS * 4L);
                }
                for (UUID pid : chosen) {
                    Person p = s.people.get(pid);
                    if (p != null) {
                        PopulationService.takeLease(s, p, operationId, "native_company");
                    }
                }
                RealmState.ProviderOp op = new RealmState.ProviderOp();
                op.operationId = operationId;
                op.realm = realmId;
                op.settlement = quote.settlementId();
                op.residents.addAll(chosen);
                op.foodStoreId = foodStore == null ? null : foodStore.id;
                op.foodReservationId = foodStacks.isEmpty() ? null : foodResId;
                op.nutritionReserved = reservedNutrition;
                op.treasuryStoreId = treasury == null ? null : treasury.id;
                op.moneyReserved = quote.moneyRequired();
                op.stage = "RESERVED";
                op.createdAt = s.clock;
                op.updatedAt = s.clock;
                s.providerOps.put(operationId, op);
                return new Reservation(true, operationId, quote.settlementId(), List.copyOf(chosen), reservedNutrition, quote.moneyRequired(), "", "");
            });
        } catch (RuntimeException ex) {
            return Reservation.denied(operationId, quote.settlementId(), "warfare.mcakingdoms.adapter.reserve_failed", ex.getMessage());
        }
    }

    @Override
    public boolean commit(MinecraftServer server, UUID operationId) {
        if (server == null || operationId == null || !RealmConfig.enabled()) return false;
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return false;
        return store.commit(server, "provider-force-commit:" + operationId, s -> {
            RealmState.ProviderOp op = s.providerOps.get(operationId);
            if (op == null) return false;
            if ("CONSUMED".equals(op.stage) || "COMPLETED".equals(op.stage)) return true;
            if (!"RESERVED".equals(op.stage)) return false;

            if (op.foodStoreId != null && op.foodReservationId != null) {
                Economy.Store fs = s.stores.get(op.foodStoreId);
                if (fs != null) {
                    var res = fs.reservations.get(op.foodReservationId);
                    if (res != null && !res.goods.isEmpty()) {
                        Stores.takeReserved(fs, op.foodReservationId, Stack.copyAll(res.goods));
                    }
                    Stores.release(fs, op.foodReservationId);
                }
            }
            if (op.treasuryStoreId != null && op.moneyReserved > 0L) {
                Economy.Store tr = s.stores.get(op.treasuryStoreId);
                if (tr == null) return false;
                Currency cur = s.currencyOf(op.realm);
                Optional<Currency.Plan> planOpt = planTreasuryAppropriation(tr, cur, op.moneyReserved);
                if (planOpt.isEmpty()) return false;
                Currency.Plan plan = planOpt.get();
                Stores.release(tr, operationId);
                Stack.remove(tr.contents, plan.paid());
                if (!plan.change().isEmpty()) {
                    Stack.merge(tr.contents, plan.change());
                }
                s.record(op.realm, Economy.LedgerKind.APPROPRIATION, "treasury", "native_company:" + operationId,
                        List.of(), op.moneyReserved, cur.id, operationId, "native company raised");
            }
            for (UUID pid : op.residents) {
                Person p = s.people.get(pid);
                if (p != null) {
                    p.status = PersonStatus.SOLDIER;
                }
            }
            op.stage = "COMPLETED";
            op.updatedAt = s.clock;
            return true;
        });
    }

    @Override
    public void release(MinecraftServer server, UUID operationId, String reason) {
        if (server == null || operationId == null || !RealmConfig.enabled()) return;
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return;
        store.commit(server, "provider-force-release:" + operationId, s -> {
            RealmState.ProviderOp op = s.providerOps.get(operationId);
            if (op == null || "RELEASED".equals(op.stage)) return null;
            if (op.foodStoreId != null && op.foodReservationId != null) {
                Economy.Store fs = s.stores.get(op.foodStoreId);
                if (fs != null) Stores.release(fs, op.foodReservationId);
            }
            if (op.treasuryStoreId != null) {
                Economy.Store tr = s.stores.get(op.treasuryStoreId);
                if (tr != null) Stores.release(tr, operationId);
            }
            for (UUID pid : op.residents) {
                Person p = s.people.get(pid);
                if (p != null && operationId.equals(p.lease)) {
                    p.lease = null;
                    p.leaseKind = "";
                    if (p.status == PersonStatus.SOLDIER) p.status = PersonStatus.RESIDENT;
                }
            }
            op.stage = "RELEASED";
            op.note = reason == null ? "released" : reason;
            op.updatedAt = s.clock;
            return null;
        });
    }

    @Override
    public void returnDisbanded(MinecraftServer server, UUID operationId, UUID settlementId, long unusedNutrition, Collection<UUID> residentIds) {
        if (server == null || !RealmConfig.enabled()) return;
        RealmStore store = RealmService.store(server);
        if (!store.writable()) return;
        store.commit(server, "provider-force-disband:" + operationId, s -> {
            if (residentIds != null) {
                for (UUID pid : residentIds) {
                    Person p = s.people.get(pid);
                    if (p != null) {
                        if (operationId == null || operationId.equals(p.lease)) {
                            p.lease = null;
                            p.leaseKind = "";
                        }
                        if (p.status == PersonStatus.SOLDIER) p.status = PersonStatus.RESIDENT;
                    }
                }
            }
            if (unusedNutrition >= 5L && settlementId != null) {
                foodStore(s, settlementId).ifPresent(fs -> {
                    long breadCount = Math.min(64L * 8L, unusedNutrition / 5L);
                    if (breadCount > 0L) {
                        List<Stack> back = List.of(Stack.of("minecraft:bread", breadCount));
                        if (Stores.fits(fs, back)) Stores.put(fs, back);
                    }
                });
            }
            RealmState.ProviderOp op = operationId == null ? null : s.providerOps.get(operationId);
            if (op != null) {
                op.stage = "RELEASED";
                op.note = "disbanded";
                op.updatedAt = s.clock;
            }
            return null;
        });
    }

    @Override
    public int reconcile(MinecraftServer server, int maxOps) {
        if (server == null || !RealmConfig.enabled() || maxOps <= 0) return 0;
        RealmStore store = RealmService.store(server);
        WarfareStateData wfData = WarfareStateData.get(server);
        if (!store.writable() || !wfData.writable()) return 0;

        RealmState read = store.read();
        if (read.providerOps.isEmpty()) return 0;
        var wfState = wfData.current();
        Set<UUID> warfareOps = new HashSet<>(wfState.companyProviderOps.values());
        List<UUID> toCommit = new ArrayList<>();
        List<UUID> toRelease = new ArrayList<>();
        int count = 0;
        for (RealmState.ProviderOp op : read.providerOps.values()) {
            if (count >= maxOps) break;
            if ("COMPLETED".equals(op.stage) || "RELEASED".equals(op.stage)) continue;
            boolean inWarfare = warfareOps.contains(op.operationId);
            if ("RESERVED".equals(op.stage)) {
                if (inWarfare) {
                    toCommit.add(op.operationId);
                    count++;
                } else if (read.clock - op.createdAt >= RESERVATION_TIMEOUT_TICKS) {
                    toRelease.add(op.operationId);
                    count++;
                }
            } else if ("CONSUMED".equals(op.stage)) {
                if (inWarfare) {
                    toCommit.add(op.operationId);
                    count++;
                } else {
                    toRelease.add(op.operationId);
                    count++;
                }
            }
        }
        for (UUID id : toCommit) commit(server, id);
        for (UUID id : toRelease) release(server, id, "reconcile_timeout");
        return toCommit.size() + toRelease.size();
    }

    /**
     * Plans exact coin deduction for a public treasury appropriation, breaking higher-denomination treasury
     * coins (e.g. emerald_block, silver/gold coin) into exact change when representable and slot-compatible.
     */
    static Optional<Currency.Plan> planTreasuryAppropriation(Economy.Store tr, Currency cur, long amount) {
        if (amount <= 0L) return Optional.of(new Currency.Plan(List.of(), List.of(), 0L));
        if (tr == null || cur == null || cur.denominations.isEmpty()) return Optional.empty();
        List<Stack> coins = new ArrayList<>();
        for (Stack st : Stores.available(tr)) if (cur.isMoney(st)) coins.add(st.copy());
        if (cur.value(coins) < amount) return Optional.empty();
        Optional<Currency.Plan> direct = cur.plan(coins, List.of(), amount);
        if (direct.isPresent() && Stack.contains(tr.contents, direct.get().paid())
                && ProductionService.fitsAfter(tr, direct.get().paid(), direct.get().change())) {
            return direct;
        }
        long largest = cur.denominations.get(0).value;
        for (long over = amount + 1L; over <= Math.addExact(amount, largest); over++) {
            Optional<Currency.Plan> overPlan = cur.plan(coins, List.of(), over);
            if (overPlan.isEmpty() || !overPlan.get().change().isEmpty()) continue;
            long changeValue = over - amount;
            List<Stack> change = cur.breakdown(changeValue);
            if (cur.value(change) != changeValue) continue;
            List<Stack> paid = overPlan.get().paid();
            if (!Stack.contains(tr.contents, paid)) continue;
            if (!ProductionService.fitsAfter(tr, paid, change)) continue;
            return Optional.of(new Currency.Plan(paid, change, amount));
        }
        return Optional.empty();
    }

    private static Optional<Economy.Store> foodStore(RealmState s, UUID settlementId) {
        return RealmService.settlementStore(s, settlementId, Economy.StoreKind.GRANARY)
                .or(() -> RealmService.settlementStore(s, settlementId, Economy.StoreKind.GENERAL));
    }

    private static long availableFoodNutrition(RealmState s, UUID settlementId) {
        return foodStore(s, settlementId).map(fs -> nutritionOf(Stores.available(fs))).orElse(0L);
    }

    private static long nutritionOf(List<Stack> stacks) {
        long total = 0L;
        for (Stack st : stacks) {
            int val = RealmItems.nutrition(st);
            if (val > 0) total += st.count * (long) val;
        }
        return total;
    }

    private static List<Stack> pickFoodStacks(Economy.Store store, long neededNutrition) {
        if (neededNutrition <= 0L) return List.of();
        List<Stack> picked = new ArrayList<>();
        long acc = 0L;
        for (Stack st : Stores.available(store)) {
            int val = RealmItems.nutrition(st);
            if (val <= 0) continue;
            long wantItems = (long) Math.ceil((double) (neededNutrition - acc) / val);
            long take = Math.min(st.count, Math.max(1L, wantItems));
            picked.add(st.withCount(take));
            acc += take * (long) val;
            if (acc >= neededNutrition) break;
        }
        return picked;
    }
}
