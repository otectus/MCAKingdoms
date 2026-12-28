package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Trade between settlements and the caravans that carry it (handoff 7.4). A contract reserves the seller's exact goods and
 * the buyer's money before anything moves; the goods then travel in a caravan's custody for real time along a route,
 * and the buyer pays once, on delivery, for what actually arrived. Cargo is never in two places: not in the seller's
 * store, the caravan and the buyer's store at once, and a stolen crate is gone from the manifest. Routes through a
 * damaged crossing wait until it is repaired.
 */
public final class TradeService {
    private TradeService() {
    }

    /** Blocks per tick a laden caravan travels (about two blocks a second). */
    static final double SPEED = 0.1;

    public static long price(List<Stack> goods, Currency currency, int markupPercent) {
        long total = 0;
        for (Stack st : goods) total = Math.addExact(total, Valuation.value(st, st.count, currency));
        return Math.max(1, total * (100 + Math.max(0, Math.min(50, markupPercent))) / 100);
    }

    /**
     * Agrees a contract and reserves both sides now (NPC rulers have already decided; a player-ruled side accepts through
     * Kingdom Tasks before this is called). Refuses self-trade, duplicate open orders and unfunded or unstocked offers.
     */
    public static TradeContract agree(RealmState s, UUID sellerSettlement, UUID buyerSettlement, List<Stack> goods, long price) {
        UUID seller = s.sovereignty.get(sellerSettlement), buyer = s.sovereignty.get(buyerSettlement);
        if (seller == null || buyer == null) throw new Stores.Refusal("realm.mcakingdoms.trade.unenrolled", "Both settlements must belong to realms.");
        if (seller.equals(buyer) && sellerSettlement.equals(buyerSettlement)) throw new Stores.Refusal("realm.mcakingdoms.trade.self", "A settlement cannot trade with itself.");
        for (TradeContract c : s.contracts.values())
            if (c.sellerSettlement.equals(sellerSettlement) && c.buyerSettlement.equals(buyerSettlement) && open(c)
                    && c.goods.stream().anyMatch(g -> goods.stream().anyMatch(g::sameKind)))
                throw new Stores.Refusal("realm.mcakingdoms.trade.duplicate", "An order for these goods between these settlements is already open.");
        Economy.Store from = sourceStore(s, sellerSettlement, goods).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.trade.no_stock", "The seller does not hold these goods unreserved."));
        Economy.Store treasury = RealmService.treasury(s, buyer).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.fiscal.no_treasury", "This realm has no treasury yet."));
        Currency currency = s.currencyOf(buyer);
        TradeContract c = new TradeContract();
        c.id = UUID.randomUUID();
        c.seller = seller;
        c.buyer = buyer;
        c.sellerSettlement = sellerSettlement;
        c.buyerSettlement = buyerSettlement;
        c.goods = Stack.copyAll(goods);
        c.price = price;
        c.currency = currency.id;
        c.sellerStore = from.id;
        c.buyerStore = RealmService.settlementStore(s, buyerSettlement, isFood(goods) ? Economy.StoreKind.GRANARY : Economy.StoreKind.GENERAL)
                .map(x -> x.id).orElse(null);
        c.createdAt = s.clock;
        c.expires = s.clock + 4 * RealmState.DAY;
        c.sellerReservation = RealmState.stableId("trade-goods", c.id.toString());
        c.buyerReservation = RealmState.stableId("trade-money", c.id.toString());
        Stores.reserve(from, c.sellerReservation, "trade", c.id, goods, 0, currency, s.clock, c.expires);
        Stores.reserve(treasury, c.buyerReservation, "trade", c.id, List.of(), price, currency, s.clock, c.expires + 30 * RealmState.DAY);
        c.status = ContractStatus.ACCEPTED;
        s.contracts.put(c.id, c);
        s.news(buyer, "realm.mcakingdoms.news.trade_agreed", Conflict.Visibility.REALM, "trade|" + c.id, name(s, sellerSettlement), name(s, buyerSettlement), Stack.totalCount(goods));
        return c;
    }

    /**
     * Proposes a trade contract to a player-led seller without reserving any goods or money yet (SPEC-05 / LR-22).
     * Valid for two days; stock and money are checked and reserved only when an authorized official accepts.
     */
    public static TradeContract propose(RealmState s, UUID sellerSettlement, UUID buyerSettlement, List<Stack> goods, long price) {
        return propose(null, s, sellerSettlement, buyerSettlement, goods, price);
    }

    public static TradeContract propose(MinecraftServer server, RealmState s, UUID sellerSettlement, UUID buyerSettlement, List<Stack> goods, long price) {
        UUID seller = s.sovereignty.get(sellerSettlement), buyer = s.sovereignty.get(buyerSettlement);
        if (seller == null || buyer == null) throw new Stores.Refusal("realm.mcakingdoms.trade.unenrolled", "Both settlements must belong to realms.");
        if (seller.equals(buyer) && sellerSettlement.equals(buyerSettlement)) throw new Stores.Refusal("realm.mcakingdoms.trade.self", "A settlement cannot trade with itself.");
        for (TradeContract c : s.contracts.values())
            if (c.sellerSettlement.equals(sellerSettlement) && c.buyerSettlement.equals(buyerSettlement) && open(c)
                    && c.goods.stream().anyMatch(g -> goods.stream().anyMatch(g::sameKind)))
                throw new Stores.Refusal("realm.mcakingdoms.trade.duplicate", "An order for these goods between these settlements is already open.");
        Currency currency = s.currencyOf(buyer);
        TradeContract c = new TradeContract();
        c.id = UUID.randomUUID();
        c.seller = seller;
        c.buyer = buyer;
        c.sellerSettlement = sellerSettlement;
        c.buyerSettlement = buyerSettlement;
        c.goods = Stack.copyAll(goods);
        c.price = price;
        c.currency = currency.id;
        c.sellerStore = sourceStore(s, sellerSettlement, goods).map(x -> x.id).orElse(null);
        c.buyerStore = RealmService.settlementStore(s, buyerSettlement, isFood(goods) ? Economy.StoreKind.GRANARY : Economy.StoreKind.GENERAL)
                .map(x -> x.id).orElse(null);
        c.createdAt = s.clock;
        c.expires = s.clock + 2 * RealmState.DAY;
        c.status = ContractStatus.PROPOSED;
        s.contracts.put(c.id, c);
        s.news(seller, "realm.mcakingdoms.news.trade_proposed", Conflict.Visibility.REALM, "trade-prop|" + c.id,
                name(s, buyerSettlement), Stack.totalCount(goods), Long.toString(price));
        Polity.Realm sellerRealm = s.realms.get(seller);
        if (sellerRealm != null) {
            Set<UUID> recipients = new LinkedHashSet<>();
            var effectiveRuler = server != null ? RealmService.ruler(server, sellerRealm).orElse(null) : sellerRealm.court.ruler;
            if (effectiveRuler != null && effectiveRuler.player) recipients.add(effectiveRuler.id);
            if (sellerRealm.court.regent != null && sellerRealm.court.regent.player) recipients.add(sellerRealm.court.regent.id);
            var steward = sellerRealm.court.officials.get(Polity.Role.STEWARD);
            if (steward != null && steward.player) recipients.add(steward.id);
            var treasurer = sellerRealm.court.officials.get(Polity.Role.TREASURER);
            if (treasurer != null && treasurer.player) recipients.add(treasurer.id);
            for (UUID pid : recipients) {
                Fiscal.noticeWithClass(s, pid, seller, "realm.mcakingdoms.notice.trade_offer", c.id, "LEGAL",
                        name(s, buyerSettlement), Long.toString(Stack.totalCount(goods)), Long.toString(price));
            }
        }
        return c;
    }

    /** Authorized seller official accepts or declines a {@code PROPOSED} trade contract (SPEC-05 / LR-22). */
    public static TradeContract answer(MinecraftServer server, net.minecraft.server.level.ServerPlayer actor, UUID contractId, boolean accept) {
        RealmState snap = RealmService.state(server);
        TradeContract current = snap.contracts.get(contractId);
        if (current == null) throw new Stores.Refusal("realm.mcakingdoms.trade.not_found", "That trade offer no longer exists.");
        if (!canAnswerTrade(server, snap, current, actor.getUUID())) {
            throw new Stores.Refusal("realm.mcakingdoms.refusal.power", "You do not hold an office of this realm that may do this (%s).", "trade");
        }
        return RealmService.store(server).commit(server, "answer-trade", s -> answer(s, contractId, accept, actor.getGameProfile().getName()));
    }

    public static boolean canAnswerTrade(MinecraftServer server, RealmState s, TradeContract c, UUID actorId) {
        if (c == null || actorId == null) return false;
        Polity.Realm seller = s.realms.get(c.seller);
        if (seller == null) return false;
        if (RealmService.canAt(server, c.seller, c.sellerSettlement, actorId, Polity.Power.TRADE)
                || RealmService.canAt(server, c.seller, c.sellerSettlement, actorId, Polity.Power.STORE_MANAGE)
                || RealmService.canAt(server, c.seller, c.sellerSettlement, actorId, Polity.Power.APPROPRIATE)
                || RealmService.can(server, c.seller, actorId, Polity.Power.GOVERN)) {
            return true;
        }
        var roles = RealmService.playerRoles(server, seller, actorId, c.sellerSettlement);
        return roles.contains(Polity.Role.RULER) || roles.contains(Polity.Role.REGENT)
                || roles.contains(Polity.Role.STEWARD) || roles.contains(Polity.Role.TREASURER);
    }

    /** Pure state transition for accepting or declining a proposed trade contract. */
    public static TradeContract answer(RealmState s, UUID contractId, boolean accept, String actorName) {
        TradeContract c = s.contracts.get(contractId);
        if (c == null) throw new Stores.Refusal("realm.mcakingdoms.trade.not_found", "That trade offer no longer exists.");
        if (c.status != ContractStatus.PROPOSED) {
            throw new Stores.Refusal("realm.mcakingdoms.trade.not_proposed", "That trade offer has already been answered.");
        }
        if (s.clock >= c.expires) {
            c.status = ContractStatus.CANCELLED;
            c.reason = "realm.mcakingdoms.trade.expired";
            throw new Stores.Refusal("realm.mcakingdoms.trade.expired", "That trade offer has expired.");
        }
        if (!accept) {
            c.status = ContractStatus.CANCELLED;
            c.reason = "realm.mcakingdoms.trade.declined";
            s.news(c.buyer, "realm.mcakingdoms.news.trade_declined", Conflict.Visibility.REALM, "trade-dec|" + c.id,
                    name(s, c.sellerSettlement), name(s, c.buyerSettlement));
            return c;
        }
        Economy.Store from = sourceStore(s, c.sellerSettlement, c.goods)
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.trade.no_stock", "The seller does not hold these goods unreserved."));
        Economy.Store treasury = RealmService.treasury(s, c.buyer)
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.fiscal.no_treasury", "This realm has no treasury yet."));
        Currency currency = s.currencyOf(c.buyer);
        c.sellerStore = from.id;
        c.expires = s.clock + 4 * RealmState.DAY;
        c.sellerReservation = RealmState.stableId("trade-goods", c.id.toString());
        c.buyerReservation = RealmState.stableId("trade-money", c.id.toString());
        Stores.reserve(from, c.sellerReservation, "trade", c.id, c.goods, 0, currency, s.clock, c.expires);
        try {
            Stores.reserve(treasury, c.buyerReservation, "trade", c.id, List.of(), c.price, currency, s.clock, c.expires + 30 * RealmState.DAY);
        } catch (Stores.Refusal failure) {
            Stores.release(from, c.sellerReservation);
            throw failure;
        }
        c.status = ContractStatus.ACCEPTED;
        c.reason = "";
        s.news(c.buyer, "realm.mcakingdoms.news.trade_agreed", Conflict.Visibility.REALM, "trade|" + c.id,
                name(s, c.sellerSettlement), name(s, c.buyerSettlement), Stack.totalCount(c.goods));
        return c;
    }

    private static boolean isFood(List<Stack> goods) {
        try {
            return goods.stream().anyMatch(g -> RealmItems.nutrition(g) > 0);
        } catch (Throwable registriesUnbootstrapped) {
            return false;
        }
    }

    static String name(RealmState s, UUID settlement) {
        for (var r : s.realms.values()) if (r.settlements.contains(settlement)) return r.name;
        return "?";
    }

    static boolean open(TradeContract c) {
        return c.status == ContractStatus.PROPOSED || c.status == ContractStatus.ACCEPTED || c.status == ContractStatus.IN_TRANSIT;
    }

    static Optional<Economy.Store> sourceStore(RealmState s, UUID settlement, List<Stack> goods) {
        for (Economy.Store st : RealmService.settlementStores(s, settlement))
            if (st.kind != Economy.StoreKind.TREASURY && Stack.contains(Stores.available(st), goods)) return Optional.of(st);
        return Optional.empty();
    }

    /** Loads an accepted contract's reserved goods into a caravan and sets it on its way. */
    static Caravan dispatch(MinecraftServer server, RealmState s, TradeContract c) {
        Economy.Store from = s.stores.get(c.sellerStore);
        Stores.takeReserved(from, c.sellerReservation, c.goods);
        Stores.release(from, c.sellerReservation);
        Caravan v = caravan(server, s, "TRADE", c.id, c.seller, c.buyer, c.sellerSettlement, c.buyerSettlement, c.buyerStore, c.goods);
        c.caravan = v.id;
        c.status = ContractStatus.IN_TRANSIT;
        s.record(c.seller, Economy.LedgerKind.TRANSFER, "store:" + from.id, "caravan:" + v.id, c.goods, 0, "", c.id, "loaded for delivery");
        return v;
    }

    /** Creates a caravan carrying {@code cargo} (already removed from its source custody). */
    public static Caravan caravan(MinecraftServer server, RealmState s, String purpose, UUID ref, UUID fromRealm, UUID toRealm, UUID from, UUID to, UUID toStore, List<Stack> cargo) {
        var kingdoms = McaKingdomsApi.get(server);
        var a = kingdoms.getSettlement(from).orElse(null);
        var b = kingdoms.getSettlement(to).orElse(null);
        Caravan v = new Caravan();
        v.id = UUID.randomUUID();
        v.purpose = purpose;
        v.ref = ref;
        v.fromRealm = fromRealm;
        v.toRealm = toRealm;
        v.fromSettlement = from;
        v.toSettlement = to;
        v.toStore = toStore;
        v.cargo = Stack.copyAll(cargo);
        v.departAt = s.clock;
        BlockPos pa = a == null ? BlockPos.ZERO : a.anchor(), pb = b == null ? BlockPos.ZERO : b.anchor();
        v.dimension = a == null ? "minecraft:overworld" : a.dimension().location().toString();
        v.fromPos = pa.asLong();
        v.toPos = pb.asLong();
        double distance = Math.sqrt(pa.distSqr(pb));
        v.arriveAt = s.clock + Math.max(1_200, (long) (distance / SPEED));
        v.route = route(s, from, to).id;
        v.status = CaravanStatus.TRAVELING;
        // A courier from the sending settlement is leased to the caravan when one is free (never a child, captive or soldier).
        for (Person p : s.people.values()) {
            if (from.equals(p.settlement) && p.adult && p.status == PersonStatus.RESIDENT && PopulationService.available(p)) {
                PopulationService.takeLease(s, p, v.id, "caravan");
                v.crew.add(p.id);
                break;
            }
        }
        s.caravans.put(v.id, v);
        return v;
    }

    static Route route(RealmState s, UUID from, UUID to) {
        for (Route r : s.routes.values()) if ((r.from.equals(from) && r.to.equals(to)) || (r.from.equals(to) && r.to.equals(from))) return r;
        Route r = new Route();
        r.id = RealmState.stableId("route", from.compareTo(to) < 0 ? from.toString() : to.toString(), from.compareTo(to) < 0 ? to.toString() : from.toString());
        r.from = from;
        r.to = to;
        s.routes.put(r.id, r);
        return r;
    }

    /** The caravan's current position (straight route, minus time spent waiting). */
    public static BlockPos position(RealmState s, Caravan v) {
        BlockPos a = BlockPos.of(v.fromPos), b = BlockPos.of(v.toPos);
        long now = v.pausedAt >= 0 ? v.pausedAt : s.clock;
        long span = Math.max(1, v.arriveAt - v.departAt);
        double t = Math.max(0, Math.min(1, (now - v.departAt - v.pausedTotal) / (double) span));
        return new BlockPos((int) (a.getX() + (b.getX() - a.getX()) * t), (int) (a.getY() + (b.getY() - a.getY()) * t), (int) (a.getZ() + (b.getZ() - a.getZ()) * t));
    }

    /** Moves every caravan one step: waiting at damaged crossings, arriving, delivering and settling payment once. */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        for (TradeContract c : new ArrayList<>(s.contracts.values())) {
            if (c.status == ContractStatus.PROPOSED && s.clock >= c.expires) {
                c.status = ContractStatus.CANCELLED;
                c.reason = "realm.mcakingdoms.trade.expired";
                fx.changed();
            } else if (c.status == ContractStatus.ACCEPTED && c.caravan == null) {
                try { dispatch(server, s, c); fx.changed(); }
                catch (Stores.Refusal r) { c.reason = r.key; if (s.clock > c.expires) cancel(s, c, "realm.mcakingdoms.trade.expired"); fx.changed(); }
            }
        }
        for (Caravan v : new ArrayList<>(s.caravans.values())) {
            switch (v.status) {
                case TRAVELING -> {
                    Route r = v.route == null ? null : s.routes.get(v.route);
                    boolean blocked = r != null && blockedRoute(s, r);
                    if (blocked) { v.status = CaravanStatus.WAITING; v.pausedAt = s.clock; v.reason = "realm.mcakingdoms.caravan.wait.crossing"; fx.changed(); }
                    else if (s.clock >= v.arriveAt + v.pausedTotal) { v.status = CaravanStatus.ARRIVED; fx.changed(); }
                }
                case WAITING -> {
                    Route r = v.route == null ? null : s.routes.get(v.route);
                    if (r == null || !blockedRoute(s, r)) {
                        v.pausedTotal += s.clock - v.pausedAt;
                        v.pausedAt = -1;
                        v.status = CaravanStatus.TRAVELING;
                        v.reason = "";
                        fx.changed();
                    }
                }
                case ARRIVED -> { if (deliver(server, s, v)) fx.changed(); }
                default -> { }
            }
        }
        s.caravans.values().removeIf(v -> (v.status == CaravanStatus.DELIVERED || v.status == CaravanStatus.LOST) && s.clock - v.arriveAt > 7 * RealmState.DAY);
    }

    static boolean blockedRoute(RealmState s, Route r) {
        for (UUID crossing : r.crossings) {
            Facility f = s.facilities.get(crossing);
            if (f != null && f.damaged) return true;
        }
        return !r.open;
    }

    /** Unloads into the destination store (waiting while it is full), then settles the contract for what arrived. */
    static boolean deliver(MinecraftServer server, RealmState s, Caravan v) {
        Economy.Store to = v.toStore == null ? null : s.stores.get(v.toStore);
        if (to == null) to = RealmService.settlementStore(s, v.toSettlement, Economy.StoreKind.GENERAL).orElse(null);
        if (to == null || !Stores.fits(to, v.cargo)) { v.reason = "realm.mcakingdoms.caravan.wait.full"; return false; }
        Stores.put(to, v.cargo);
        List<Stack> delivered = Stack.copyAll(v.cargo);
        v.cargo.clear();
        v.status = CaravanStatus.DELIVERED;
        for (UUID crew : v.crew) { Person p = s.people.get(crew); if (p != null && v.id.equals(p.lease)) { p.lease = null; p.leaseKind = ""; } }
        s.record(v.toRealm, Economy.LedgerKind.TRANSFER, "caravan:" + v.id, "store:" + to.id, delivered, 0, "", v.ref, v.purpose.toLowerCase(Locale.ROOT) + " delivered");
        switch (v.purpose) {
            case "TRADE" -> settle(s, s.contracts.get(v.ref), delivered);
            case "TRIBUTE", "SUPPLY" -> DiplomacyService.deliveryArrived(s, v, delivered);
            case "RELIEF", "AID" -> s.news(v.toRealm, "realm.mcakingdoms.news.relief_arrived", Conflict.Visibility.PUBLIC, "relief|" + v.id, name(s, v.toSettlement));
            case "EXPEDITION" -> ConstructionService.expeditionArrived(server, s, v);
            default -> { }
        }
        return true;
    }

    /** Pays the seller once for what was delivered; the buyer bears losses after departure (published contract term). */
    static void settle(RealmState s, TradeContract c, List<Stack> delivered) {
        if (c == null || c.status == ContractStatus.SETTLED) return;
        Currency currency = s.currency(c.currency);
        long full = 0, arrived = 0;
        for (Stack g : c.goods) full += Math.max(1, Valuation.value(g, g.count, currency));
        for (Stack g : delivered) arrived += Math.max(1, Valuation.value(g, g.count, currency));
        long pay = c.loss.equals("buyer_bears_after_departure") ? c.price : full == 0 ? 0 : c.price * Math.min(arrived, full) / full;
        Economy.Store buyerTreasury = RealmService.treasury(s, c.buyer).orElse(null);
        Economy.Store sellerTreasury = RealmService.treasury(s, c.seller).orElse(null);
        if (buyerTreasury == null || sellerTreasury == null) { c.status = ContractStatus.DISPUTED; c.reason = "realm.mcakingdoms.trade.no_treasury"; return; }
        try {
            Stores.pay(buyerTreasury, sellerTreasury, pay, currency, c.buyerReservation);
        } catch (Stores.Refusal r) {
            c.status = ContractStatus.DISPUTED;
            c.reason = r.key;
            return;
        }
        Stores.release(buyerTreasury, c.buyerReservation);
        c.status = ContractStatus.SETTLED;
        s.record(c.buyer, Economy.LedgerKind.TRADE, "treasury", "realm:" + c.seller, delivered, pay, currency.id, c.id, "purchase");
        s.record(c.seller, Economy.LedgerKind.TRADE, "realm:" + c.buyer, "treasury", List.of(), pay, currency.id, c.id, "sale");
        long tax = Fiscal.tradeTax(s, c.seller, pay, c.id);
        if (tax > 0) s.record(c.seller, Economy.LedgerKind.TAX, "trade proceeds", "treasury", List.of(), tax, currency.id, c.id, "trade tax (internal earmark of collected proceeds)");
    }

    static void cancel(RealmState s, TradeContract c, String why) {
        Economy.Store from = s.stores.get(c.sellerStore);
        if (from != null) Stores.release(from, c.sellerReservation);
        RealmService.treasury(s, c.buyer).ifPresent(t -> Stores.release(t, c.buyerReservation));
        c.status = ContractStatus.CANCELLED;
        c.reason = why;
    }

    /**
     * Takes what an interceptor can carry from a caravan's manifest (cargo theft): the surviving stacks leave the caravan,
     * so the shipment can never both arrive intact and be stolen. Returns what was taken.
     */
    public static List<Stack> steal(RealmState s, Caravan v, long slots) {
        List<Stack> taken = new ArrayList<>();
        long left = slots;
        for (Stack st : new ArrayList<>(v.cargo)) {
            if (left <= 0) break;
            long can = Math.min(st.count, left * st.max);
            if (can <= 0) continue;
            Stack take = st.withCount(can);
            Stack.remove(v.cargo, List.of(take));
            Stack.merge(taken, List.of(take));
            left -= take.slots();
        }
        Stack.merge(v.stolen, taken);
        if (v.cargo.isEmpty()) v.status = CaravanStatus.LOST;
        return taken;
    }
}
