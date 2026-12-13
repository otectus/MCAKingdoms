package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Custody operations on mediated stores, all on the model and all-or-nothing: a call that cannot complete changes
 * nothing and says why. Reserved stock is not available; unconfirmed deposits are not stock at all. Capacity is counted
 * in inventory slots using each item's own stack size.
 */
public final class Stores {
    private Stores() {
    }

    /** Why a custody operation could not happen. */
    public static final class Refusal extends RuntimeException {
        public final String key;
        public final Object[] args;

        public Refusal(String key, String english, Object... args) {
            super(english);
            this.key = key;
            this.args = args;
        }
    }

    public static List<Stack> reserved(Economy.Store store) {
        List<Stack> out = new ArrayList<>();
        for (var r : store.reservations.values()) Stack.merge(out, r.goods);
        return out;
    }

    /** Stock present and not reserved. */
    public static List<Stack> available(Economy.Store store) {
        List<Stack> out = Stack.copyAll(store.contents);
        List<Stack> reserved = reserved(store);
        for (Stack r : reserved) {
            long left = r.count;
            for (var it = out.iterator(); it.hasNext() && left > 0; ) {
                Stack s = it.next();
                if (!s.sameKind(r)) continue;
                long take = Math.min(left, s.count);
                s.count -= take;
                left -= take;
                if (s.count == 0) it.remove();
            }
        }
        return out;
    }

    public static long reservedMoney(Economy.Store store) {
        long total = 0;
        for (var r : store.reservations.values()) total = Math.addExact(total, r.money);
        return total;
    }

    /** Money held, minus money earmarked. */
    public static long availableMoney(Economy.Store store, Currency currency) {
        return Math.max(0, currency.value(available(store)) - reservedMoney(store));
    }

    public static long freeSlots(Economy.Store store) {
        return store.slots - Stack.totalSlots(store.contents);
    }

    /** Whether {@code goods} fit (slot arithmetic after merging into existing partial stacks and pending deposits). */
    public static boolean fits(Economy.Store store, List<Stack> goods) {
        List<Stack> after = Stack.copyAll(store.contents);
        for (var u : store.unconfirmed.values()) if (u.direction.equals("DEPOSIT")) Stack.merge(after, u.goods);
        Stack.merge(after, goods);
        return Stack.totalSlots(after) <= store.slots;
    }

    public static void put(Economy.Store store, List<Stack> goods) {
        if (store.closed) throw new Refusal("realm.mcakingdoms.store.closed", "This store is closed.");
        if (!fits(store, goods)) throw new Refusal("realm.mcakingdoms.store.full", "The store is full: it holds %s slots.", store.slots);
        Stack.merge(store.contents, goods);
    }

    /** Takes {@code goods} from unreserved stock. */
    public static void take(Economy.Store store, List<Stack> goods) {
        if (!Stack.contains(available(store), goods)) throw new Refusal("realm.mcakingdoms.store.short", "The store does not hold enough unreserved stock.");
        Stack.remove(store.contents, goods);
    }

    /** Takes goods covered by reservation {@code id} (and shrinks the reservation by what was taken). */
    public static void takeReserved(Economy.Store store, UUID id, List<Stack> goods) {
        var r = store.reservations.get(id);
        if (r == null) throw new Refusal("realm.mcakingdoms.store.reservation_missing", "The reservation for this work no longer exists.");
        if (!Stack.contains(r.goods, goods)) throw new Refusal("realm.mcakingdoms.store.reservation_short", "The reservation does not cover these goods.");
        if (!Stack.contains(store.contents, goods)) throw new Refusal("realm.mcakingdoms.store.missing", "Reserved stock is missing from the store; the reservation needs reconciliation.");
        Stack.remove(r.goods, goods);
        Stack.remove(store.contents, goods);
    }

    public static Economy.Reservation reserve(Economy.Store store, UUID id, String purpose, UUID operation, List<Stack> goods, long money, Currency currency, long now, long expires) {
        if (store.reservations.containsKey(id)) return store.reservations.get(id);
        if (!goods.isEmpty() && !Stack.contains(available(store), goods))
            throw new Refusal("realm.mcakingdoms.store.short", "The store does not hold enough unreserved stock.");
        if (money > 0 && availableMoney(store, currency) < money)
            throw new Refusal("realm.mcakingdoms.store.money_short", "The treasury holds %s available; %s is needed.", availableMoney(store, currency), money);
        Economy.Reservation r = new Economy.Reservation();
        r.id = id;
        r.purpose = purpose;
        r.operation = operation;
        r.goods = Stack.copyAll(goods);
        r.money = money;
        r.created = now;
        r.expires = expires;
        store.reservations.put(id, r);
        return r;
    }

    public static void release(Economy.Store store, UUID id) {
        store.reservations.remove(id);
    }

    /** Moves goods between two stores; refuses (changing nothing) when the source lacks them or the destination is full. */
    public static void move(Economy.Store from, Economy.Store to, List<Stack> goods) {
        if (!Stack.contains(available(from), goods)) throw new Refusal("realm.mcakingdoms.store.short", "The store does not hold enough unreserved stock.");
        if (!fits(to, goods)) throw new Refusal("realm.mcakingdoms.store.full", "The store is full: it holds %s slots.", to.slots);
        Stack.remove(from.contents, goods);
        Stack.merge(to.contents, goods);
    }

    /**
     * Pays {@code amount} of {@code currency} from one store's money to another's, with exact change when needed. When
     * {@code reservation} is set, the payment consumes that much of the payer's money reservation. Returns the plan used.
     */
    public static Currency.Plan pay(Economy.Store from, Economy.Store to, long amount, Currency currency, UUID reservation) {
        if (amount <= 0) return new Currency.Plan(List.of(), List.of(), 0);
        long free = availableMoney(from, currency) + (reservation == null ? 0 : Optional.ofNullable(from.reservations.get(reservation)).map(r -> r.money).orElse(0L));
        if (free < amount) throw new Refusal("realm.mcakingdoms.store.money_short", "The treasury holds %s available; %s is needed.", free, amount);
        List<Stack> payerCoins = moneyStacks(from, currency);
        List<Stack> payeeCoins = moneyStacks(to, currency);
        var plan = currency.plan(payerCoins, payeeCoins, amount)
                .orElseThrow(() -> new Refusal("realm.mcakingdoms.store.no_change", "Neither side holds coins that make %s exactly; add smaller coins.", amount));
        List<Stack> afterTo = Stack.copyAll(to.contents);
        for (var u : to.unconfirmed.values()) if (u.direction.equals("DEPOSIT")) Stack.merge(afterTo, u.goods);
        Stack.merge(afterTo, plan.paid());
        Stack.remove(afterTo, plan.change());
        if (Stack.totalSlots(afterTo) > to.slots) throw new Refusal("realm.mcakingdoms.store.full", "The store is full: it holds %s slots.", to.slots);
        List<Stack> afterFrom = Stack.copyAll(from.contents);
        for (var u : from.unconfirmed.values()) if (u.direction.equals("DEPOSIT")) Stack.merge(afterFrom, u.goods);
        Stack.remove(afterFrom, plan.paid());
        Stack.merge(afterFrom, plan.change());
        if (Stack.totalSlots(afterFrom) > from.slots) throw new Refusal("realm.mcakingdoms.store.full", "The store is full: it holds %s slots.", from.slots);
        from.contents = afterFrom;
        to.contents = afterTo;
        if (reservation != null) {
            var r = from.reservations.get(reservation);
            if (r != null) {
                r.money = Math.max(0, r.money - amount);
                if (r.money == 0 && r.goods.isEmpty()) from.reservations.remove(reservation);
            }
        }
        return plan;
    }

    static List<Stack> moneyStacks(Economy.Store store, Currency currency) {
        List<Stack> out = new ArrayList<>();
        for (Stack s : store.contents) if (currency.isMoney(s)) out.add(s.copy());
        return out;
    }

    /** Records goods handed in from a player's inventory; they join the store only when confirmed. */
    public static void depositPending(Economy.Store store, UUID operation, UUID player, List<Stack> goods, long now, String purpose, UUID ref) {
        if (store.unconfirmed.containsKey(operation)) return;
        List<Stack> after = Stack.copyAll(store.contents);
        for (var u : store.unconfirmed.values()) if (u.direction.equals("DEPOSIT")) Stack.merge(after, u.goods);
        Stack.merge(after, goods);
        if (Stack.totalSlots(after) > store.slots) throw new Refusal("realm.mcakingdoms.store.full", "The store is full: it holds %s slots.", store.slots);
        Economy.Unconfirmed u = new Economy.Unconfirmed();
        u.operation = operation;
        u.player = player;
        u.goods = Stack.copyAll(goods);
        u.at = now;
        u.purpose = purpose == null ? "" : purpose;
        u.ref = ref;
        store.unconfirmed.put(operation, u);
    }

    /** Takes goods out of custody toward a player's inventory; they return if the player's save does not show them. */
    public static void withdrawPending(Economy.Store store, UUID operation, UUID player, List<Stack> goods, long now, String purpose, UUID ref) {
        if (store.unconfirmed.containsKey(operation)) return;
        take(store, goods);
        Economy.Unconfirmed u = new Economy.Unconfirmed();
        u.operation = operation;
        u.player = player;
        u.goods = Stack.copyAll(goods);
        u.at = now;
        u.direction = "WITHDRAWAL";
        u.purpose = purpose == null ? "" : purpose;
        u.ref = ref;
        store.unconfirmed.put(operation, u);
    }

    /**
     * Settles one pending operation from the player's saved evidence: {@code present} means the inventory change is in the
     * saved inventory. A confirmed deposit joins the stock (a full store keeps it pending); a withdrawal whose change was
     * lost returns to stock. Returns the settled record, or empty when there was nothing to settle.
     */
    public static Optional<Economy.Unconfirmed> settle(Economy.Store store, UUID operation, boolean present) {
        var u = store.unconfirmed.get(operation);
        if (u == null) return Optional.empty();
        if (u.direction.equals("DEPOSIT")) {
            if (present) {
                List<Stack> after = Stack.copyAll(store.contents);
                Stack.merge(after, u.goods);
                if (Stack.totalSlots(after) > store.slots) return Optional.empty();
                Stack.merge(store.contents, u.goods);
            }
        } else if (!present) {
            Stack.merge(store.contents, u.goods);
        }
        store.unconfirmed.remove(operation);
        return Optional.of(u);
    }

    public static List<Stack> pendingDeposits(Economy.Store store) {
        List<Stack> out = new ArrayList<>();
        for (var u : store.unconfirmed.values()) if (u.direction.equals("DEPOSIT")) Stack.merge(out, u.goods);
        return out;
    }
}
