package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.persistence.PlayerEvidence;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Economy.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Moving real items between players and mediated stores (handoff 6, 7.1). Every move follows the 0.3.1 evidence
 * protocol: the intent is committed to the realm store first, then in the same tick the inventory changes and a marker
 * goes into the player's own saved data; the move counts once the player's save proves it, and a login settles it from
 * the copy Minecraft loaded. Unconfirmed deposits never fund anything; a withdrawal whose save never happened returns
 * its goods to custody. Nothing reads or edits an offline player's inventory.
 */
public final class CustodyService {
    private CustodyService() {
    }

    /** What happens when a deposit is confirmed (a donation, a stocking, a tax payment, a sale, a job delivery). */
    public enum Purpose { STOCK, DONATION, TAX, PURSE, BUSINESS_STOCK, SALE, JOB, RANSOM, BAIL }

    public static void register() {
        PlayerEvidence.onSaved(player -> settle(player, true));
        PlayerEvidence.onLoaded(player -> settle(player, false));
    }

    /** Settles every pending operation of {@code player}: on save from their markers; on login from the copy loaded. */
    static void settle(ServerPlayer player, boolean saved) {
        MinecraftServer server = player.getServer();
        if (server == null) return;
        RealmState s = RealmService.state(server);
        var markers = PlayerEvidence.markers(player);
        List<UUID> ours = new ArrayList<>();
        for (Store store : s.stores.values())
            for (var u : store.unconfirmed.values()) if (player.getUUID().equals(u.player)) ours.add(u.operation);
        if (ours.isEmpty()) return;
        List<UUID> settled = new ArrayList<>();
        try {
            RealmService.store(server).commit(server, "settle", st -> {
                for (Store store : st.stores.values()) {
                    for (var u : new ArrayList<>(store.unconfirmed.values())) {
                        if (!player.getUUID().equals(u.player)) continue;
                        boolean present = markers.containsKey(u.operation);
                        // On a save, only operations whose marker is in this save are settled; others wait.
                        if (saved && !present) continue;
                        Stores.settle(store, u.operation, present).ifPresent(done -> {
                            if (present) applyPurpose(server, st, store, done);
                            else rollbackPurpose(st, store, done);
                            settled.add(done.operation);
                        });
                    }
                }
                return null;
            });
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] Pending realm transfers of {} were not settled; they are retried", player.getGameProfile().getName(), failure);
            return;
        }
        for (UUID op : settled) PlayerEvidence.clear(player, op);
        JusticeService.flushExits(server, RealmService.state(server));
    }

    /** Undoes model side-effects of an unconfirmed withdrawal whose inventory delivery never reached disk. */
    private static void rollbackPurpose(RealmState s, Store store, Economy.Unconfirmed u) {
        if ("DEPOSIT".equals(u.direction) || u.purpose == null) return;
        if (u.purpose.startsWith("REWARD:") && u.ref != null) {
            Society.Job job = s.jobs.get(u.ref);
            if (job != null) {
                long value = s.currencyOf(store.realm).value(u.goods);
                job.rewardPaid = Math.max(0, job.rewardPaid - value);
            }
        }
    }

    /** The effect of a confirmed deposit, by purpose (inside the settling commit). */
    static void applyPurpose(MinecraftServer server, RealmState s, Store store, Economy.Unconfirmed u) {
        String purpose = u.purpose;
        if (!u.direction.equals("DEPOSIT")) return;
        Currency currency = s.currencyOf(store.realm);
        long value = currency.value(u.goods);
        if (purpose.startsWith("TAX:")) {
            UUID taxpayer = UUID.fromString(purpose.substring(4));
            var t = s.taxpayers.get(taxpayer);
            if (t != null && value > 0) {
                var payment = Fiscal.pay(s, t, value, FiscalModel.PaymentSource.INVENTORY, u.operation, u.ref);
                s.record(t.realm, LedgerKind.TAX, "player:" + u.player, "treasury", u.goods, value, currency.id, payment.id, "tax payment");
                FiscalService.afterPayment(s, t);
            }
        } else if (purpose.startsWith("SALE:")) {
            MarketService.saleConfirmed(server, s, store, u);
        } else if (purpose.startsWith("JOB:")) {
            JobService.deliveryConfirmed(server, s, store, u);
        } else if (purpose.startsWith("SEIZURE:")) {
            CrimeEnforcement.seizureConfirmed(s, store, u);
        } else if (purpose.startsWith("RANSOM:") || purpose.startsWith("BAIL:")) {
            JusticeService.releasePaymentConfirmed(server, s, store, u);
        } else if (purpose.equals("DONATION")) {
            s.record(store.realm, LedgerKind.GIFT, "player:" + u.player, store.kind.name().toLowerCase(Locale.ROOT), u.goods, value, currency.id, u.operation, "donation (grants no favour or office)");
        } else {
            s.record(store.realm, LedgerKind.DEPOSIT, "player:" + u.player, store.kind.name().toLowerCase(Locale.ROOT), u.goods, value, currency.id, u.operation, purpose);
        }
    }

    // ---- player moves -------------------------------------------------------------------------------------------------

    /**
     * Hands exact stacks from the player's inventory to a store for {@code purpose}. The store records them as unconfirmed;
     * the inventory changes in the same tick with its marker. Returns the operation id.
     */
    public static UUID deposit(ServerPlayer player, UUID storeId, List<Stack> goods, String purpose, UUID ref) {
        return depositFromCarriedAndPurse(player, storeId, goods, List.of(), 0L, purpose, ref);
    }

    /**
     * Deposits carried {@code invCoins} plus optional Numismatic Overhaul purse {@code purseCoins} ({@code purseBronzeDelta}
     * raw bronze units) into {@code storeId}, rolling back cleanly on any failure and binding confirmation to player save.
     */
    public static UUID depositFromCarriedAndPurse(ServerPlayer player, UUID storeId, List<Stack> invCoins, List<Stack> purseCoins,
                                                  long purseBronzeDelta, String purpose, UUID ref) {
        MinecraftServer server = player.getServer();
        List<Stack> allGoods = new ArrayList<>();
        Stack.merge(allGoods, invCoins);
        Stack.merge(allGoods, purseCoins);
        if (allGoods.isEmpty() || Stack.totalCount(allGoods) <= 0) throw new Stores.Refusal("realm.mcakingdoms.custody.nothing", "Nothing to hand over.");
        if (!PlayerEvidence.room(player)) throw new Stores.Refusal("realm.mcakingdoms.custody.too_many_pending", "You have too many transfers waiting for your next save; wait a moment.");
        if (!invCoins.isEmpty() && !Stack.contains(RealmItems.inventory(player.getInventory()), invCoins))
            throw new Stores.Refusal("realm.mcakingdoms.custody.not_carried", "You are not carrying those items.");
        if (purseBronzeDelta > 0 && dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.balance(player).orElse(0L) < purseBronzeDelta)
            throw new Stores.Refusal("realm.mcakingdoms.purse.insufficient", "Your Numismatic purse does not hold enough coins.");
        UUID op = UUID.randomUUID();
        RealmService.store(server).commit(server, "deposit", st -> {
            Store store = st.stores.get(storeId);
            if (store == null || store.closed) throw new Stores.Refusal("realm.mcakingdoms.store.closed", "This store is closed.");
            Stores.depositPending(store, op, player.getUUID(), allGoods, st.clock, purpose, ref);
            return null;
        });
        // Same tick: inventory and purse capability changes and marker save together with the player.
        if (!invCoins.isEmpty() && !RealmItems.remove(player.getInventory(), invCoins)) {
            RealmService.store(server).commit(server, "deposit-undo", st -> { var store = st.stores.get(storeId); if (store != null) store.unconfirmed.remove(op); return null; });
            throw new Stores.Refusal("realm.mcakingdoms.custody.not_carried", "You are not carrying those items.");
        }
        if (purseBronzeDelta > 0 && !dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.modify(player, -purseBronzeDelta)) {
            if (!invCoins.isEmpty()) RealmItems.add(player.getInventory(), invCoins);
            RealmService.store(server).commit(server, "deposit-undo", st -> { var store = st.stores.get(storeId); if (store != null) store.unconfirmed.remove(op); return null; });
            throw new Stores.Refusal("realm.mcakingdoms.purse.insufficient", "Your Numismatic purse does not hold enough coins.");
        }
        CompoundTag detail = new CompoundTag();
        detail.putString("Kind", "realm_deposit");
        detail.putUUID("Store", storeId);
        PlayerEvidence.mark(player, op, detail);
        return op;
    }

    /** Takes exact stacks out of a store into the player's inventory (the store must allow it; the caller checked authority). */
    public static UUID withdraw(ServerPlayer player, UUID storeId, List<Stack> goods, String purpose, UUID ref) {
        MinecraftServer server = player.getServer();
        if (!PlayerEvidence.room(player)) throw new Stores.Refusal("realm.mcakingdoms.custody.too_many_pending", "You have too many transfers waiting for your next save; wait a moment.");
        if (!RealmItems.representable(goods)) throw new Stores.Refusal("realm.mcakingdoms.custody.unrepresentable", "Some of these items belong to a mod that is no longer installed; they stay in custody.");
        if (!RealmItems.fits(player.getInventory(), goods)) throw new Stores.Refusal("realm.mcakingdoms.custody.no_room", "Make room in your inventory first.");
        UUID op = UUID.randomUUID();
        RealmService.store(server).commit(server, "withdraw", st -> {
            Store store = st.stores.get(storeId);
            if (store == null) throw new Stores.Refusal("realm.mcakingdoms.store.closed", "This store is closed.");
            Stores.withdrawPending(store, op, player.getUUID(), goods, st.clock, purpose, ref);
            st.record(store.realm, LedgerKind.WITHDRAWAL, store.kind.name().toLowerCase(Locale.ROOT), "player:" + player.getUUID(), goods, st.currencyOf(store.realm).value(goods), "", op, purpose);
            return null;
        });
        try {
            RealmItems.add(player.getInventory(), goods);
        } catch (RuntimeException failure) {
            RealmService.store(server).commit(server, "withdraw-undo", st -> {
                Store store = st.stores.get(storeId);
                if (store != null) Stores.settle(store, op, false);
                return null;
            });
            throw failure;
        }
        CompoundTag detail = new CompoundTag();
        detail.putString("Kind", "realm_withdrawal");
        detail.putUUID("Store", storeId);
        PlayerEvidence.mark(player, op, detail);
        return op;
    }

    /** Whether an operation is still waiting for its save (for "check this action"). */
    public static Optional<String> pending(MinecraftServer server, UUID operation) {
        for (Store store : RealmService.state(server).stores.values()) {
            var u = store.unconfirmed.get(operation);
            if (u != null) return Optional.of(u.direction);
        }
        return Optional.empty();
    }

    // ---- store blocks -------------------------------------------------------------------------------------------------

    public static Optional<Store> storeAt(MinecraftServer server, ServerLevel level, BlockPos pos) {
        String dim = level.dimension().location().toString();
        long p = pos.asLong();
        for (Store s : RealmService.state(server).stores.values()) if (s.anchorPresent && !s.closed && s.pos == p && s.dimension.equals(dim)) return Optional.of(s);
        return Optional.empty();
    }

    /** Registers a placed storehouse as a public store of the settlement's realm (the placer must hold store authority). */
    public static Store designateRealmStore(ServerPlayer player, ServerLevel level, BlockPos pos, StoreKind kind) {
        MinecraftServer server = player.getServer();
        var settlement = RealmService.settlementAt(level, pos).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.outside", "A public store must stand inside a recognized settlement."));
        var realm = RealmService.realmOf(server, settlement.id()).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.unenrolled", "This settlement is not enrolled in a realm yet."));
        RealmService.require(server, realm.id, player, Polity.Power.STORE_MANAGE);
        return RealmService.store(server).commit(server, "designate", st -> {
            String dim = level.dimension().location().toString();
            for (Store s : st.stores.values()) if (s.anchorPresent && !s.closed && s.pos == pos.asLong() && s.dimension.equals(dim)) return s;
            Store s = new Store();
            s.id = UUID.randomUUID();
            s.kind = kind;
            s.ownerKind = OwnerKind.REALM;
            s.owner = realm.id;
            s.realm = realm.id;
            s.settlement = settlement.id();
            s.dimension = dim;
            s.pos = pos.asLong();
            s.slots = RealmConfig.get(RealmConfig.STORE_SLOTS, 54);
            s.name = settlement.displayName();
            s.createdAt = st.clock;
            st.stores.put(s.id, s);
            st.news(realm.id, "realm.mcakingdoms.news.store_designated", Conflict.Visibility.REALM, "store|" + s.id, kind.name().toLowerCase(Locale.ROOT), settlement.displayName());
            return s;
        });
    }

    /** Registers a placed strongbox or stall as the player's own purse or business store. */
    public static Store registerPlayerStore(ServerPlayer player, ServerLevel level, BlockPos pos, StoreKind kind, String name) {
        MinecraftServer server = player.getServer();
        var settlement = RealmService.settlementAt(level, pos);
        UUID realm = settlement.flatMap(v -> RealmService.realmOf(server, v.id())).map(r -> r.id).orElse(null);
        return RealmService.store(server).commit(server, "player-store", st -> {
            String dim = level.dimension().location().toString();
            for (Store s : st.stores.values()) if (s.anchorPresent && !s.closed && s.pos == pos.asLong() && s.dimension.equals(dim)) return s;
            Store s = new Store();
            s.id = UUID.randomUUID();
            s.kind = kind;
            s.ownerKind = OwnerKind.PLAYER;
            s.owner = player.getUUID();
            s.realm = realm;
            s.settlement = settlement.map(v -> v.id()).orElse(null);
            s.dimension = dim;
            s.pos = pos.asLong();
            s.slots = kind == StoreKind.PURSE ? 27 : RealmConfig.get(RealmConfig.STORE_SLOTS, 54);
            s.name = name == null || name.isBlank() ? player.getGameProfile().getName() : name;
            s.createdAt = st.clock;
            st.stores.put(s.id, s);
            return s;
        });
    }

    /**
     * The anchor of a store was broken: the store closes and its contents stay in accountable custody (moved to the
     * settlement's hall store when they fit, otherwise kept in the closed store until withdrawn). The block drops only
     * itself, so nothing exists twice. A new block placed later starts a new store (custody is never inherited).
     */
    public static void anchorBroken(MinecraftServer server, ServerLevel level, BlockPos pos) {
        var store = storeAt(server, level, pos);
        if (store.isEmpty()) return;
        UUID id = store.get().id;
        RealmService.store(server).commit(server, "anchor-broken", st -> {
            Store s = st.stores.get(id);
            s.anchorPresent = false;
            s.generation++;
            if (s.ownerKind == OwnerKind.REALM && s.settlement != null) {
                var hall = RealmService.settlementStore(st, s.settlement, StoreKind.GENERAL).filter(h -> !h.id.equals(s.id));
                List<Stack> free = Stores.available(s);
                if (hall.isPresent() && !free.isEmpty() && Stores.fits(hall.get(), free)) {
                    Stores.move(s, hall.get(), free);
                    st.record(s.realm, LedgerKind.TRANSFER, "storehouse (broken)", "settlement hall", free, 0, "", s.id, "store anchor removed");
                }
            }
            if (s.contents.isEmpty() && s.reservations.isEmpty() && s.unconfirmed.isEmpty()) s.closed = true;
            return null;
        });
    }

    /** One-line summary of a store for a player who used its block. */
    public static Component describe(MinecraftServer server, Store store) {
        RealmState s = RealmService.state(server);
        Currency currency = s.currencyOf(store.realm);
        long used = Stack.totalSlots(store.contents);
        return Component.translatableWithFallback("realm.mcakingdoms.store.summary", "%s (%s): %s of %s slots used; money %s; reserved for work %s; awaiting confirmation %s.",
                store.name, Component.translatableWithFallback("realm.mcakingdoms.store.kind." + store.kind.name().toLowerCase(Locale.ROOT), RealmText.words(store.kind.name())),
                used, store.slots, currency.value(store.contents), Stack.totalCount(Stores.reserved(store)), Stack.totalCount(Stores.pendingDeposits(store)));
    }
}
