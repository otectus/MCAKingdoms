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
    /** Package-private hook for testing rollback and recovery after a purse debit succeeds. */
    static volatile Runnable postDebitHookForTests;

    private CustodyService() {
    }

    static void resetTestHooks() {
        postDebitHookForTests = null;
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
                            Economy.CustodyOutcome outcome = st.custodyOutcomes.get(done.operation);
                            if (outcome == null) {
                                outcome = new Economy.CustodyOutcome();
                                outcome.operation = done.operation;
                                outcome.player = done.player;
                                outcome.store = store.id;
                                outcome.storeGeneration = store.generation;
                                outcome.direction = done.direction;
                                outcome.purpose = done.purpose;
                                outcome.ref = done.ref;
                                outcome.expectedAmount = done.expectedAmount > 0 ? done.expectedAmount : st.currencyOf(store.realm).value(done.goods);
                                outcome.currencyId = st.currencyOf(store.realm).id;
                            }
                            if (present) {
                                if ("DEPOSIT".equals(done.direction) && done.expectedStoreGeneration >= 0 && store.generation != done.expectedStoreGeneration) {
                                    refundGenerationMismatch(st, store, done, outcome);
                                } else {
                                    boolean appliedOk = true;
                                    if (st.markApplied("custody|" + done.operation)) {
                                        appliedOk = applyPurposeChecked(server, st, store, done, outcome);
                                    }
                                    if (appliedOk) {
                                        outcome.state = "CREDITED";
                                        outcome.detail = "confirmed on save";
                                    }
                                    outcome.updatedAt = st.clock;
                                    st.recordOutcome(outcome);
                                }
                            } else {
                                rollbackPurpose(st, store, done);
                                outcome.state = "REVERSED";
                                outcome.detail = saved ? "returned to source" : "missing save marker; restored";
                                outcome.updatedAt = st.clock;
                                st.recordOutcome(outcome);
                            }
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

    /** Returns a confirmed deposit's goods to player-owned purse custody when the target store changed generation mid-flight. */
    static void refundGenerationMismatch(RealmState st, Store store, Economy.Unconfirmed done, Economy.CustodyOutcome outcome) {
        Currency currency = st.currencyOf(store.realm);
        long val = currency.value(done.goods);
        if (!done.goods.isEmpty() && Stack.contains(store.contents, done.goods)) {
            Stack.remove(store.contents, done.goods);
            if (done.player != null) {
                Store target = null;
                for (Store candidate : st.stores.values()) {
                    if (candidate.ownerKind == OwnerKind.PLAYER && done.player.equals(candidate.owner)
                            && candidate.kind == StoreKind.PURSE && !candidate.closed && Stores.fits(candidate, done.goods)) {
                        target = candidate;
                        break;
                    }
                }
                if (target == null) {
                    UUID refundStoreId = RealmState.stableId("custody_refund", done.player.toString(), String.valueOf(done.operation));
                    target = st.stores.computeIfAbsent(refundStoreId, id -> {
                        Store rs = new Store();
                        rs.id = id;
                        rs.kind = StoreKind.PURSE;
                        rs.ownerKind = OwnerKind.PLAYER;
                        rs.owner = done.player;
                        rs.realm = store.realm;
                        rs.settlement = store.settlement;
                        rs.name = "Custody Refund";
                        rs.slots = Math.max(54, (int) Stack.totalSlots(done.goods));
                        rs.anchorPresent = false;
                        rs.createdAt = st.clock;
                        return rs;
                    });
                    if (!Stores.fits(target, done.goods)) {
                        target.slots = (int) Math.max(target.slots, Stack.totalSlots(target.contents) + Stack.totalSlots(done.goods));
                    }
                }
                Stack.merge(target.contents, done.goods);
                st.record(store.realm, LedgerKind.REFUND, store.kind.name().toLowerCase(Locale.ROOT),
                        "player:" + done.player, done.goods, val, currency.id, done.operation,
                        "refunded: store generation changed");
            }
        }
        if (outcome != null) {
            outcome.state = "UNKNOWN";
            outcome.detail = "store generation changed (" + done.expectedStoreGeneration + " -> " + store.generation + "); refunded to player purse";
            outcome.updatedAt = st.clock;
            st.recordOutcome(outcome);
        }
        st.corrections.add(st.clock + " custody-generation-mismatch op=" + done.operation + " store=" + store.id + " purpose=" + done.purpose);
        while (st.corrections.size() > RealmState.CORRECTIONS) st.corrections.remove(0);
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

    /** The effect of a confirmed deposit, checking allocation invariants inside the settling commit. */
    static boolean applyPurposeChecked(MinecraftServer server, RealmState s, Store store, Economy.Unconfirmed u, Economy.CustodyOutcome outcome) {
        String purpose = u.purpose;
        if (!u.direction.equals("DEPOSIT")) return true;
        Currency currency = s.currencyOf(store.realm);
        long value = currency.value(u.goods);
        if (purpose.startsWith("TAX:")) {
            try {
                UUID taxpayer = UUID.fromString(purpose.substring(4));
                var t = s.taxpayers.get(taxpayer);
                if (t == null || value <= 0) {
                    recordMismatch(s, outcome, u, "missing taxpayer or zero value at settlement");
                    return false;
                }
                boolean onTime = FiscalService.isOnTime(s, t);
                var payment = Fiscal.pay(s, t, value, FiscalModel.PaymentSource.INVENTORY, u.operation, u.ref);
                s.record(t.realm, LedgerKind.TAX, "player:" + u.player, "treasury", u.goods, value, currency.id, payment.id, "tax payment");
                FiscalService.afterPayment(s, t);
                if (onTime && server != null && t.player != null) {
                    dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                            server, "mcakingdoms:tax_paid_on_time", t.player, RealmService.kingdomIdOf(s, t.realm), payment.id);
                }
                return true;
            } catch (RuntimeException failure) {
                recordMismatch(s, outcome, u, failure.getMessage());
                return false;
            }
        }
        if (purpose.startsWith("RANSOM:") || purpose.startsWith("BAIL:")) {
            boolean settled = JusticeService.releasePaymentConfirmed(server, s, store, u);
            if (!settled && outcome != null) {
                outcome.state = "REVERSED";
                outcome.detail = "payment refunded to player purse";
            }
            return settled;
        }
        applyPurpose(server, s, store, u);
        return true;
    }

    private static void recordMismatch(RealmState s, Economy.CustodyOutcome outcome, Economy.Unconfirmed u, String why) {
        if (outcome != null) {
            outcome.state = "UNKNOWN";
            outcome.detail = why == null ? "settlement allocation mismatch" : why;
        }
        s.corrections.add(s.clock + " custody-settlement-mismatch op=" + u.operation + " purpose=" + u.purpose + " reason=" + why);
        while (s.corrections.size() > RealmState.CORRECTIONS) s.corrections.remove(0);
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
                boolean onTime = FiscalService.isOnTime(s, t);
                var payment = Fiscal.pay(s, t, value, FiscalModel.PaymentSource.INVENTORY, u.operation, u.ref);
                s.record(t.realm, LedgerKind.TAX, "player:" + u.player, "treasury", u.goods, value, currency.id, payment.id, "tax payment");
                FiscalService.afterPayment(s, t);
                if (onTime && server != null && t.player != null) {
                    dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                            server, "mcakingdoms:tax_paid_on_time", t.player, RealmService.kingdomIdOf(s, t.realm), payment.id);
                }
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

    /** Translates a purse read status into a specific player refusal. */
    public static Stores.Refusal purseReadRefusal(dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ReadStatus status) {
        return switch (status) {
            case NOT_INSTALLED, BRIDGE_UNAVAILABLE -> new Stores.Refusal("realm.mcakingdoms.purse.unavailable",
                    "Your Numismatic Overhaul purse could not be accessed right now.");
            case FAILED, OK -> new Stores.Refusal("realm.mcakingdoms.purse.read_failed",
                    "Your Numismatic Overhaul purse balance could not be read.");
        };
    }

    /** Translates a purse debit failure into a specific player refusal. */
    public static Stores.Refusal purseDebitRefusal(dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ModifyResult result) {
        return switch (result.status()) {
            case INSUFFICIENT_FUNDS -> new Stores.Refusal("realm.mcakingdoms.purse.insufficient_generic",
                    "Your Numismatic purse does not hold enough coins.");
            case NOT_INSTALLED, BRIDGE_UNAVAILABLE -> new Stores.Refusal("realm.mcakingdoms.purse.unavailable",
                    "Your Numismatic Overhaul purse could not be accessed right now.");
            case INVALID_DELTA -> new Stores.Refusal("realm.mcakingdoms.purse.invalid_amount",
                    "Enter a positive whole amount to deposit.");
            case FAILED, OK -> new Stores.Refusal("realm.mcakingdoms.purse.debit_failed",
                    "Could not deduct coins from your Numismatic Overhaul purse.");
        };
    }

    /** Logs and surfaces an unrecovered post-debit rollback failure without claiming success. */
    public static Stores.Refusal purseRecoveryRefusal(
            UUID op, long bronzeDelta, dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ModifyResult restore, Throwable original) {
        com.mojang.logging.LogUtils.getLogger().error(
                "[MCA: Kingdoms] Failed to recover Numismatic purse after post-debit error (op={}, bronzeDelta={}, restoreStatus={}, before={}, after={}, restoreDetail={})",
                op, bronzeDelta, restore.status(), restore.beforeBronze(), restore.afterBronze(), restore.detail(), original);
        return new Stores.Refusal("realm.mcakingdoms.purse.recovery_failed",
                "Deposit failed and automatic recovery could not return %s bronze units to your purse. Ask an operator to review operation %s.",
                bronzeDelta, String.valueOf(op));
    }

    /** Deposits {@code minorAmount} whole minor units of the store's realm currency solely from the player's Numismatic purse. */
    public static UUID depositFromPurse(ServerPlayer player, UUID storeId, long minorAmount) {
        if (minorAmount <= 0) {
            throw new Stores.Refusal("realm.mcakingdoms.purse.invalid_amount", "Enter a positive whole amount to deposit.");
        }
        MinecraftServer server = player.getServer();
        RealmState s = RealmService.state(server);
        Store store = s.stores.get(storeId);
        if (store == null || store.closed) {
            throw new Stores.Refusal("realm.mcakingdoms.store.closed", "This store is closed.");
        }
        boolean ownStore = store.ownerKind == OwnerKind.PLAYER && player.getUUID().equals(store.owner);
        boolean localTreasury = store.kind == StoreKind.TREASURY && store.settlement != null
                && RealmService.settlementAt(player.serverLevel(), player.blockPosition())
                        .map(v -> v.id().equals(store.settlement)).orElse(false);
        if (!ownStore && !localTreasury) {
            if (store.kind == StoreKind.TREASURY) {
                throw new Stores.Refusal("realm.mcakingdoms.purse.wrong_settlement",
                        "Stand inside this settlement to deposit into its treasury.");
            }
            throw new Stores.Refusal("realm.mcakingdoms.block.not_owner", "Only its owner can put items in here.");
        }
        Currency currency = s.currencyOf(store.realm);
        dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.bronzePerMinorUnit(currency)
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.purse.unsupported",
                        "This realm's currency does not use Numismatic Overhaul coins."));
        var avail = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readMinorBalance(player, currency);
        if (!avail.isOk()) throw purseReadRefusal(avail.status());
        if (minorAmount > avail.minorUnits()) {
            if (avail.minorUnits() == 0 && avail.bronzeRemainder() > 0) {
                throw new Stores.Refusal("realm.mcakingdoms.purse.insufficient_remainder",
                        "Your Numismatic purse holds 0 whole units in this realm's currency (%s bronze below %s bronze per unit).",
                        avail.bronzeRemainder(), avail.scale());
            }
            throw new Stores.Refusal("realm.mcakingdoms.purse.insufficient",
                    "Your Numismatic purse only holds %s in this realm's currency.", avail.minorUnits());
        }
        long bronzeCost = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.exactBronzeCost(minorAmount, currency)
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.purse.invalid_amount",
                        "Enter a positive whole amount to deposit."));
        List<Stack> coins = currency.breakdown(minorAmount);
        if (currency.value(coins) != minorAmount) {
            throw new Stores.Refusal("realm.mcakingdoms.purse.unsupported",
                    "This realm's currency does not use Numismatic Overhaul coins.");
        }
        String purpose = store.kind == StoreKind.TREASURY && !player.getUUID().equals(store.owner) ? "DONATION" : "DEPOSIT";
        return depositFromCarriedAndPurse(player, store.id, List.of(), coins, bronzeCost, purpose, null);
    }

    /** Pays {@code amount} from carried coins first, then Numismatic purse, logging clear diagnostics if the purse fails. */
    public static UUID depositExactOrPurse(ServerPlayer player, UUID storeId, Currency currency, long amount, String purpose, UUID ref) {
        List<Stack> carried = new ArrayList<>();
        for (Stack st : RealmItems.inventory(player.getInventory())) if (currency.isMoney(st)) carried.add(st);
        var exactPlan = currency.plan(carried, List.of(), amount).filter(p -> p.change().isEmpty());
        if (exactPlan.isPresent()) {
            return deposit(player, storeId, exactPlan.get().paid(), purpose, ref);
        }
        if (dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.bronzePerMinorUnit(currency).isPresent()) {
            var read = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readBalance(player);
            if (read.status() == dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ReadStatus.BRIDGE_UNAVAILABLE
                    || read.status() == dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ReadStatus.FAILED) {
                throw purseReadRefusal(read.status());
            }
        }
        var hybridOpt = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planHybrid(player, currency, carried, amount);
        if (hybridOpt.isPresent()) {
            var hybrid = hybridOpt.get();
            return depositFromCarriedAndPurse(player, storeId, hybrid.inventoryCoins(), hybrid.purseCoins(),
                    hybrid.purseBronzeDelta(), purpose, ref);
        }
        var changeToPurse = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planChangeToPurse(player, currency, carried, amount)
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.fiscal.exact_coins",
                        "Carry coins (or Numismatic purse balance) totaling %s (%s carried).",
                        amount, currency.value(carried)));
        return depositFromCarriedWithPurseChange(player, storeId, changeToPurse, purpose, ref);
    }

    /**
     * Breaks an indivisible carried denomination (such as {@code 1 gold_coin} when paying 50 silver) by
     * depositing exact-value {@code storeCoins}, removing {@code removedFromInventory}, and crediting the
     * exact bronze surplus into the player's Numismatic purse under the same save-confirmed evidence protocol.
     */
    public static UUID depositFromCarriedWithPurseChange(
            ServerPlayer player, UUID storeId,
            dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.PurseChangePayment plan,
            String purpose, UUID ref) {
        MinecraftServer server = player.getServer();
        List<Stack> storeGoods = plan.storeCoins();
        List<Stack> removed = plan.removedFromInventory();
        long purseCreditBronze = plan.purseCreditBronze();
        if (storeGoods.isEmpty() || removed.isEmpty() || purseCreditBronze <= 0) {
            throw new Stores.Refusal("realm.mcakingdoms.custody.nothing", "Nothing to hand over.");
        }
        if (!PlayerEvidence.room(player)) throw new Stores.Refusal("realm.mcakingdoms.custody.too_many_pending", "You have too many transfers waiting for your next save; wait a moment.");
        if (!Stack.contains(RealmItems.inventory(player.getInventory()), removed))
            throw new Stores.Refusal("realm.mcakingdoms.custody.not_carried", "You are not carrying those items.");
        var preRead = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readBalance(player);
        if (!preRead.isOk()) throw purseReadRefusal(preRead.status());
        UUID op = UUID.randomUUID();
        UUID expectedTaxpayer = null;
        if (purpose != null && (purpose.startsWith("TAX:") || purpose.startsWith("SEIZURE:"))) {
            try { expectedTaxpayer = UUID.fromString(purpose.substring(purpose.indexOf(':') + 1)); } catch (IllegalArgumentException ignored) { }
        }
        final UUID taxpayerRef = expectedTaxpayer;
        RealmService.store(server).commit(server, "deposit", st -> {
            Store store = st.stores.get(storeId);
            if (store == null || store.closed) throw new Stores.Refusal("realm.mcakingdoms.store.closed", "This store is closed.");
            long expectedVal = st.currencyOf(store.realm).value(storeGoods);
            Stores.depositPending(store, op, player.getUUID(), storeGoods, st.clock, purpose, ref);
            var u = store.unconfirmed.get(op);
            if (u != null) {
                u.expectedStoreGeneration = store.generation;
                u.expectedTaxpayer = taxpayerRef;
                u.expectedAmount = expectedVal;
            }
            Economy.CustodyOutcome co = new Economy.CustodyOutcome();
            co.operation = op;
            co.player = player.getUUID();
            co.store = storeId;
            co.storeGeneration = store.generation;
            co.direction = "DEPOSIT";
            co.purpose = purpose == null ? "" : purpose;
            co.ref = ref;
            co.expectedAmount = expectedVal;
            co.currencyId = st.currencyOf(store.realm).id;
            co.state = "PENDING";
            co.detail = "awaiting player save confirmation";
            co.updatedAt = st.clock;
            st.recordOutcome(co);
            return null;
        });
        if (!RealmItems.remove(player.getInventory(), removed)) {
            undoPendingDeposit(server, storeId, op);
            throw new Stores.Refusal("realm.mcakingdoms.custody.not_carried", "You are not carrying those items.");
        }
        var credit = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.modifyBalance(player, purseCreditBronze);
        if (!credit.isOk()) {
            boolean invOk = tryReturnInventory(player, removed);
            boolean storeOk = undoPendingDeposit(server, storeId, op);
            if (!invOk || !storeOk) {
                throw purseRecoveryRefusal(op, 0L, credit, new IllegalStateException("Failed to undo carried items or pending deposit"));
            }
            throw purseDebitRefusal(credit);
        }
        try {
            Runnable hook = postDebitHookForTests;
            if (hook != null) hook.run();
            CompoundTag detail = new CompoundTag();
            detail.putString("Kind", "realm_deposit");
            detail.putUUID("Store", storeId);
            PlayerEvidence.mark(player, op, detail);
            return op;
        } catch (RuntimeException failure) {
            var undoCredit = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.modifyBalance(player, -purseCreditBronze);
            boolean invOk = tryReturnInventory(player, removed);
            boolean storeOk = undoPendingDeposit(server, storeId, op);
            if (!undoCredit.isOk() || !invOk || !storeOk) {
                throw purseRecoveryRefusal(op, -purseCreditBronze, undoCredit, failure);
            }
            throw failure;
        }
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
        if (purseBronzeDelta > 0) {
            var preRead = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readBalance(player);
            if (!preRead.isOk()) throw purseReadRefusal(preRead.status());
            if (preRead.bronze() < purseBronzeDelta) {
                throw new Stores.Refusal("realm.mcakingdoms.purse.insufficient_generic", "Your Numismatic purse does not hold enough coins.");
            }
        }
        UUID op = UUID.randomUUID();
        UUID expectedTaxpayer = null;
        if (purpose != null && (purpose.startsWith("TAX:") || purpose.startsWith("SEIZURE:"))) {
            try { expectedTaxpayer = UUID.fromString(purpose.substring(purpose.indexOf(':') + 1)); } catch (IllegalArgumentException ignored) { }
        }
        final UUID taxpayerRef = expectedTaxpayer;
        RealmService.store(server).commit(server, "deposit", st -> {
            Store store = st.stores.get(storeId);
            if (store == null || store.closed) throw new Stores.Refusal("realm.mcakingdoms.store.closed", "This store is closed.");
            long expectedVal = st.currencyOf(store.realm).value(allGoods);
            Stores.depositPending(store, op, player.getUUID(), allGoods, st.clock, purpose, ref);
            var u = store.unconfirmed.get(op);
            if (u != null) {
                u.expectedStoreGeneration = store.generation;
                u.expectedTaxpayer = taxpayerRef;
                u.expectedAmount = expectedVal;
            }
            Economy.CustodyOutcome co = new Economy.CustodyOutcome();
            co.operation = op;
            co.player = player.getUUID();
            co.store = storeId;
            co.storeGeneration = store.generation;
            co.direction = "DEPOSIT";
            co.purpose = purpose == null ? "" : purpose;
            co.ref = ref;
            co.expectedAmount = expectedVal;
            co.currencyId = st.currencyOf(store.realm).id;
            co.state = "PENDING";
            co.detail = "awaiting player save confirmation";
            co.updatedAt = st.clock;
            st.recordOutcome(co);
            return null;
        });
        // Same tick: inventory and purse capability changes and marker save together with the player.
        if (!invCoins.isEmpty() && !RealmItems.remove(player.getInventory(), invCoins)) {
            undoPendingDeposit(server, storeId, op);
            throw new Stores.Refusal("realm.mcakingdoms.custody.not_carried", "You are not carrying those items.");
        }
        dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ModifyResult debit = null;
        if (purseBronzeDelta > 0) {
            debit = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.modifyBalance(player, -purseBronzeDelta);
            if (!debit.isOk()) {
                boolean invOk = invCoins.isEmpty() || tryReturnInventory(player, invCoins);
                boolean storeOk = undoPendingDeposit(server, storeId, op);
                if (!invOk || !storeOk) {
                    throw purseRecoveryRefusal(op, 0L, debit, new IllegalStateException("Failed to undo carried items or pending deposit"));
                }
                throw purseDebitRefusal(debit);
            }
        }
        try {
            Runnable hook = postDebitHookForTests;
            if (hook != null) hook.run();
            CompoundTag detail = new CompoundTag();
            detail.putString("Kind", "realm_deposit");
            detail.putUUID("Store", storeId);
            PlayerEvidence.mark(player, op, detail);
            return op;
        } catch (RuntimeException failure) {
            var restore = (purseBronzeDelta > 0 && debit != null)
                    ? dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.restoreBalance(player, debit.beforeBronze(), purseBronzeDelta)
                    : dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.ModifyResult.ok(0L, 0L);
            boolean invOk = invCoins.isEmpty() || tryReturnInventory(player, invCoins);
            boolean storeOk = undoPendingDeposit(server, storeId, op);
            if (!restore.isOk() || !invOk || !storeOk) {
                throw purseRecoveryRefusal(op, purseBronzeDelta, restore, failure);
            }
            throw failure;
        }
    }

    private static boolean tryReturnInventory(ServerPlayer player, List<Stack> coins) {
        try {
            RealmItems.add(player.getInventory(), coins);
            return true;
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] Failed to restore carried items to {}", player.getGameProfile().getName(), failure);
            return false;
        }
    }

    private static boolean undoPendingDeposit(MinecraftServer server, UUID storeId, UUID op) {
        try {
            RealmService.store(server).commit(server, "deposit-undo", st -> {
                var store = st.stores.get(storeId);
                if (store != null) store.unconfirmed.remove(op);
                var co = st.custodyOutcomes.get(op);
                if (co != null) {
                    co.state = "REVERSED";
                    co.detail = "rolled back before save";
                    co.updatedAt = st.clock;
                }
                return null;
            });
            return true;
        } catch (RuntimeException failure) {
            com.mojang.logging.LogUtils.getLogger().error("[MCA: Kingdoms] Failed to undo pending deposit {} on store {}", op, storeId, failure);
            return false;
        }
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
            var u = store.unconfirmed.get(op);
            long val = st.currencyOf(store.realm).value(goods);
            if (u != null) {
                u.expectedStoreGeneration = store.generation;
                u.expectedAmount = val;
            }
            Economy.CustodyOutcome co = new Economy.CustodyOutcome();
            co.operation = op;
            co.player = player.getUUID();
            co.store = storeId;
            co.storeGeneration = store.generation;
            co.direction = "WITHDRAWAL";
            co.purpose = purpose == null ? "" : purpose;
            co.ref = ref;
            co.expectedAmount = val;
            co.currencyId = st.currencyOf(store.realm).id;
            co.state = "PENDING";
            co.detail = "awaiting player save confirmation";
            co.updatedAt = st.clock;
            st.recordOutcome(co);
            st.record(store.realm, LedgerKind.WITHDRAWAL, store.kind.name().toLowerCase(Locale.ROOT), "player:" + player.getUUID(), goods, val, "", op, purpose);
            return null;
        });
        try {
            RealmItems.add(player.getInventory(), goods);
        } catch (RuntimeException failure) {
            RealmService.store(server).commit(server, "withdraw-undo", st -> {
                Store store = st.stores.get(storeId);
                if (store != null) Stores.settle(store, op, false);
                var co = st.custodyOutcomes.get(op);
                if (co != null) {
                    co.state = "REVERSED";
                    co.detail = "inventory add failed before save";
                    co.updatedAt = st.clock;
                }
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
        RealmService.requireAt(server, realm.id, settlement.id(), player, Polity.Power.STORE_MANAGE);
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
