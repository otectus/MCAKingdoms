package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.persistence.PlayerEvidence;
import dev.otectus.mcakingdoms.realm.model.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Registered player businesses (handoff 7.4, 10.1): a market stall's stock and till are a mediated store owned by the
 * player. Any visitor may buy; the sale is the business's taxable receipt once the buyer's save confirms it, and the
 * visitor never becomes a taxpayer or pays a toll. Sales elsewhere are not observed and are not guessed.
 */
public final class MarketService {
    private MarketService() {
    }

    public static void setPrice(ServerPlayer owner, UUID storeId, String kindKey, long price) {
        MinecraftServer server = owner.getServer();
        if (price < 0 || price > 1_000_000) throw new Stores.Refusal("realm.mcakingdoms.market.price_range", "Prices are 0 to 1,000,000.");
        RealmService.store(server).commit(server, "price", s -> {
            Economy.Store store = s.stores.get(storeId);
            if (store == null || !owner.getUUID().equals(store.owner) || store.kind != Economy.StoreKind.BUSINESS)
                throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_your_stall", "Register a market stall you own first.");
            if (price == 0) store.prices.remove(kindKey); else store.prices.put(kindKey, price);
            return null;
        });
    }

    public record Offer(Stack stack, long price) { }

    public static List<Offer> offers(RealmState s, Economy.Store store) {
        List<Offer> out = new ArrayList<>();
        Currency currency = s.currencyOf(store.realm);
        for (Stack st : Stores.available(store)) {
            if (currency.isMoney(st)) continue;
            Long price = store.prices.get(st.kindKey());
            if (price != null && price > 0) out.add(new Offer(st, price));
        }
        return out;
    }

    /**
     * Buys {@code count} of one priced kind: the buyer's coins go to the till and the goods (and any exact change) to the
     * buyer, all under markers in the buyer's saved data, so a crash before their save undoes both sides together.
     */
    public static UUID buy(ServerPlayer buyer, UUID storeId, String kindKey, long count) {
        MinecraftServer server = buyer.getServer();
        RealmState state = RealmService.state(server);
        Economy.Store store = state.stores.get(storeId);
        if (store == null || store.closed || store.kind != Economy.StoreKind.BUSINESS) throw new Stores.Refusal("realm.mcakingdoms.market.closed", "This stall is closed.");
        if (buyer.getUUID().equals(store.owner)) throw new Stores.Refusal("realm.mcakingdoms.market.own", "You cannot buy from your own stall (no self-trade).");
        Long unit = store.prices.get(kindKey);
        if (unit == null || count <= 0 || count > 4096) throw new Stores.Refusal("realm.mcakingdoms.market.not_for_sale", "That is not for sale here.");
        Stack goods = Stores.available(store).stream().filter(st -> st.kindKey().equals(kindKey)).findFirst()
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.market.sold_out", "The stall has none left.")).withCount(count);
        if (Stack.count(Stores.available(store), goods) < count) throw new Stores.Refusal("realm.mcakingdoms.market.sold_out", "The stall has none left.");
        long total = Math.multiplyExact(unit, count);
        Currency currency = state.currencyOf(store.realm);
        List<Stack> carried = new ArrayList<>();
        for (Stack st : RealmItems.inventory(buyer.getInventory())) if (currency.isMoney(st)) carried.add(st);
        var plan = currency.plan(carried, Stores.available(store).stream().filter(currency::isMoney).toList(), total).orElse(null);
        List<Stack> invPaid;
        List<Stack> allPaid;
        List<Stack> change;
        long purseBronzeDelta;
        long purseCreditBronze = 0L;
        if (plan != null) {
            invPaid = plan.paid();
            allPaid = plan.paid();
            change = plan.change();
            purseBronzeDelta = 0L;
        } else {
            if (dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.bronzePerMinorUnit(currency).isPresent()) {
                var read = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readBalance(buyer);
                if (read.status() == dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ReadStatus.BRIDGE_UNAVAILABLE
                        || read.status() == dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ReadStatus.FAILED) {
                    throw CustodyService.purseReadRefusal(read.status());
                }
            }
            var hybridOpt = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planHybrid(buyer, currency, carried, total);
            if (hybridOpt.isPresent()) {
                var hybrid = hybridOpt.get();
                invPaid = hybrid.inventoryCoins();
                allPaid = hybrid.allCoins();
                change = List.of();
                purseBronzeDelta = hybrid.purseBronzeDelta();
            } else {
                var changeToPurse = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planChangeToPurse(buyer, currency, carried, total)
                        .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.market.cannot_pay", "You cannot pay %s exactly, and the till cannot give change.", total));
                invPaid = changeToPurse.removedFromInventory();
                allPaid = changeToPurse.storeCoins();
                change = List.of();
                purseBronzeDelta = 0L;
                purseCreditBronze = changeToPurse.purseCreditBronze();
            }
        }
        List<Stack> toBuyer = new ArrayList<>(List.of(goods));
        Stack.merge(toBuyer, change);
        if (!Stack.contains(Stores.available(store), toBuyer))
            throw new Stores.Refusal("realm.mcakingdoms.market.cannot_pay", "You cannot pay %s exactly, and the till cannot give change.", total);
        if (!RealmItems.representable(toBuyer)) throw new Stores.Refusal("realm.mcakingdoms.custody.unrepresentable", "Some of these items belong to a mod that is no longer installed; they stay in custody.");
        if (!RealmItems.fits(buyer.getInventory(), toBuyer)) throw new Stores.Refusal("realm.mcakingdoms.custody.no_room", "Make room in your inventory first.");
        if (!PlayerEvidence.room(buyer, 2)) throw new Stores.Refusal("realm.mcakingdoms.custody.too_many_pending", "You have too many transfers waiting for your next save; wait a moment.");
        if (!invPaid.isEmpty() && !Stack.contains(RealmItems.inventory(buyer.getInventory()), invPaid))
            throw new Stores.Refusal("realm.mcakingdoms.custody.not_carried", "You are not carrying those items.");
        if (purseBronzeDelta > 0) {
            var preRead = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readBalance(buyer);
            if (!preRead.isOk()) throw CustodyService.purseReadRefusal(preRead.status());
            if (preRead.bronze() < purseBronzeDelta) {
                throw new Stores.Refusal("realm.mcakingdoms.purse.insufficient_generic", "Your Numismatic purse does not hold enough coins.");
            }
        }
        UUID sale = UUID.randomUUID(), out = RealmState.stableId("sale-goods", sale.toString());
        RealmService.store(server).commit(server, "sale", s -> {
            Economy.Store st = s.stores.get(storeId);
            Stores.withdrawPending(st, out, buyer.getUUID(), toBuyer, s.clock, "SALE_GOODS:" + sale, sale);
            // The till receives the coins on confirmation; the change left it with the goods above.
            Stores.depositPending(st, sale, buyer.getUUID(), allPaid, s.clock, "SALE:" + total, sale);
            var u = st.unconfirmed.get(sale);
            if (u != null) {
                u.expectedStoreGeneration = st.generation;
                u.expectedAmount = total;
            }
            Economy.CustodyOutcome co = new Economy.CustodyOutcome();
            co.operation = sale;
            co.player = buyer.getUUID();
            co.store = storeId;
            co.storeGeneration = st.generation;
            co.direction = "DEPOSIT";
            co.purpose = "SALE:" + total;
            co.ref = sale;
            co.expectedAmount = total;
            co.currencyId = currency.id;
            co.state = "PENDING";
            co.detail = "awaiting player save confirmation";
            co.updatedAt = s.clock;
            s.recordOutcome(co);
            return null;
        });
        if (!invPaid.isEmpty() && !RealmItems.remove(buyer.getInventory(), invPaid)) {
            undoSaleCommit(server, storeId, sale, out);
            throw new Stores.Refusal("realm.mcakingdoms.custody.not_carried", "You are not carrying those items.");
        }
        dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ModifyResult debit = null;
        if (purseBronzeDelta > 0) {
            debit = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.modifyBalance(buyer, -purseBronzeDelta);
            if (!debit.isOk()) {
                if (!invPaid.isEmpty()) RealmItems.add(buyer.getInventory(), invPaid);
                undoSaleCommit(server, storeId, sale, out);
                throw CustodyService.purseDebitRefusal(debit);
            }
        } else if (purseCreditBronze > 0) {
            debit = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.modifyBalance(buyer, purseCreditBronze);
            if (!debit.isOk()) {
                if (!invPaid.isEmpty()) RealmItems.add(buyer.getInventory(), invPaid);
                undoSaleCommit(server, storeId, sale, out);
                throw CustodyService.purseDebitRefusal(debit);
            }
        }
        boolean addedToBuyer = false;
        try {
            RealmItems.add(buyer.getInventory(), toBuyer);
            addedToBuyer = true;
            CompoundTag detail = new CompoundTag();
            detail.putString("Kind", "realm_sale");
            PlayerEvidence.mark(buyer, sale, detail);
            PlayerEvidence.mark(buyer, out, detail);
            return sale;
        } catch (RuntimeException failure) {
            if (addedToBuyer) {
                RealmItems.remove(buyer.getInventory(), toBuyer);
            }
            var restore = (purseBronzeDelta > 0 && debit != null)
                    ? dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.restoreBalance(buyer, debit.beforeBronze(), purseBronzeDelta)
                    : (purseCreditBronze > 0 && debit != null)
                            ? dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.modifyBalance(buyer, -purseCreditBronze)
                            : dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ModifyResult.ok(0L, 0L);
            if (!invPaid.isEmpty()) RealmItems.add(buyer.getInventory(), invPaid);
            undoSaleCommit(server, storeId, sale, out);
            if (!restore.isOk()) {
                throw CustodyService.purseRecoveryRefusal(sale, purseBronzeDelta > 0 ? purseBronzeDelta : -purseCreditBronze, restore, failure);
            }
            throw failure;
        }
    }

    private static void undoSaleCommit(MinecraftServer server, UUID storeId, UUID sale, UUID out) {
        RealmService.store(server).commit(server, "sale-undo", s -> {
            Economy.Store st = s.stores.get(storeId);
            if (st != null) { Stores.settle(st, out, false); st.unconfirmed.remove(sale); }
            var co = s.custodyOutcomes.get(sale);
            if (co != null) {
                co.state = "REVERSED";
                co.detail = "rolled back before save";
                co.updatedAt = s.clock;
            }
            return null;
        });
    }

    /** A confirmed sale: the business's taxable receipt (once, by sale id) and its ledger line. Inside the settling commit. */
    static void saleConfirmed(MinecraftServer server, RealmState s, Economy.Store store, Economy.Unconfirmed u) {
        long total = Long.parseLong(u.purpose.substring("SALE:".length()));
        s.record(store.realm, Economy.LedgerKind.SALE, "player:" + u.player, "business:" + store.id, u.goods, total, s.currencyOf(store.realm).id, u.operation, "stall sale");
        for (var t : s.taxpayers.values()) {
            if (t.kind == FiscalModel.TaxpayerKind.BUSINESS && store.id.equals(t.businessStore)) {
                Fiscal.businessReceipt(s, t, total, u.operation, "stall sale");
                break;
            }
        }
    }
}
