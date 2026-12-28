package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.McaCommunityRef;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.compat.crime.FiscalEnforcementBridge;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Fiscal;
import dev.otectus.mcakingdoms.realm.model.Justice;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Fiscal arrest warrants enforced by MCA: Crime's guards (docs/COMPATIBILITY.md, MCA: Crime;
 * Crime's {@code FiscalEnforcementApi} contract 1). With the contract present, a case reaching arrest still gets its
 * Kingdoms warrant record, but the warrant is executed by Crime: Kingdoms asks once (keyed by operation), Crime's guards
 * challenge, arrest and jail through Crime's own pipeline, and Kingdoms follows from Crime's committed receipts. Kingdoms
 * never writes Crime's wanted or jail state and never polices Crime's cells; Crime never takes the debt.
 *
 * <ul>
 *   <li>{@code CUSTODY_STARTED} records one Kingdoms custody of the debtor held by Crime (so every legal reason still has
 *   one custody record per person), and, with the seizure permission, Kingdoms seizes realm money the debtor carries
 *   through its own save-confirmed transfer.</li>
 *   <li>{@code CUSTODY_INTERRUPTED} is an escape: the custody ends as escaped and the warrant stands again.</li>
 *   <li>{@code SERVED}, {@code RELEASED}, {@code WITHDRAWN}, {@code EXPIRED} and {@code VOIDED} end the custody and the
 *   warrant as recorded.</li>
 *   <li>A case resolved by payment asks Crime to release the debtor (clemency) or cancel the warrant.</li>
 * </ul>
 * Receipts are applied in sequence inside one commit with the cursor, then acknowledged, so a receipt is applied once even
 * when the acknowledgement is lost.
 */
public final class CrimeEnforcement {
    private CrimeEnforcement() {
    }

    public static final String PROVIDER = "mcacrime";
    static final String CURSOR = "crime.receipts";
    static final int MAX_ATTEMPTS = 20;

    public static boolean active() {
        return RealmConfig.get(RealmConfig.CRIME_ENFORCEMENT, true) && FiscalEnforcementBridge.available();
    }

    public static String status(MinecraftServer server) {
        if (!FiscalEnforcementBridge.available()) return "no fiscal-enforcement contract (needs MCA: Crime 0.8.2+); Kingdoms enforces its own warrants";
        if (!RealmConfig.get(RealmConfig.CRIME_ENFORCEMENT, true)) return "contract 1 present, switched off by config; Kingdoms enforces its own warrants";
        var s = RealmService.state(server);
        long active = s.warrants.values().stream().filter(w -> PROVIDER.equals(w.provider) && w.status == Justice.WarrantStatus.ACTIVE).count();
        long pending = s.warrants.values().stream().filter(w -> PROVIDER.equals(w.provider) && !w.providerPending.isEmpty()).count();
        long gap = FiscalEnforcementBridge.gap(server);
        return "contract 1: arrest warrants enforced by Crime's guards (" + active + " active, " + pending + " request(s) waiting; receipts through "
                + s.cursors.getOrDefault(CURSOR, 0L) + (gap > 0 ? "; RECEIPT GAP at " + gap : "") + ")";
    }

    // ---- authority ------------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void started(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        if (!FiscalEnforcementBridge.available()) return;
        FiscalEnforcementBridge.register(server, (warrant, dimension, village) -> lawful(server, warrant, dimension, village));
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        FiscalEnforcementBridge.unregister(event.getServer());
    }

    /** A Crime village may enforce a Kingdoms warrant while it is active and the village's settlement belongs to the warrant's realm. */
    static boolean lawful(MinecraftServer server, UUID warrant, net.minecraft.resources.ResourceLocation dimension, int village) {
        RealmState s;
        try { s = RealmService.state(server); } catch (RuntimeException notReady) { return false; }
        Justice.Warrant w = s.warrants.get(warrant);
        if (w == null || w.status != Justice.WarrantStatus.ACTIVE || !PROVIDER.equals(w.provider) || s.clock >= w.expiresAt) return false;
        if (!LawPolicy.effective(Fiscal.inForce(s, w.realm, s.clock).orElse(null)).arrest()) return false;
        if (w.caseId != null && FiscalHoldService.isCaseHeld(s, s.cases.get(w.caseId))) return false;
        return McaKingdomsApi.get(server).getSettlementForMcaVillage(dimension, village)
                .map(v -> w.realm.equals(s.sovereignty.get(v.id()))).orElse(false);
    }

    /** Marks a new arrest warrant as Crime's to execute (inside the escalating commit). */
    static void adopt(RealmState s, Justice.Warrant w) {
        if (!active() || w.kind != Justice.WarrantKind.ARREST || !w.provider.isEmpty()) return;
        if (!LawPolicy.effective(Fiscal.inForce(s, w.realm, s.clock).orElse(null)).arrest()) return;
        if (w.caseId != null && FiscalHoldService.isCaseHeld(s, s.cases.get(w.caseId))) return;
        w.provider = PROVIDER;
        w.providerOperation = RealmState.stableId("crime-request", w.id.toString());
        w.providerPending = "REQUEST";
    }

    /** A resolved case ends its Crime warrants: clemency for a debtor Crime holds, a cancellation otherwise. */
    static void resolved(RealmState s, Justice.Warrant w) {
        if (!PROVIDER.equals(w.provider)) return;
        boolean held = s.custody.values().stream().anyMatch(k -> w.id.equals(k.warrant) && RealmService.active(k));
        w.providerPending = held ? "RELEASE" : "CANCEL";
        w.providerAttempts = 0;
    }

    // ---- pass -------------------------------------------------------------------------------------------------------------

    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        if (!FiscalEnforcementBridge.available()) return;
        for (Justice.Warrant w : s.warrants.values()) {
            if (!PROVIDER.equals(w.provider) || w.providerPending.isEmpty() || w.providerAttempts >= MAX_ATTEMPTS) continue;
            if ("REQUEST".equals(w.providerPending) && !LawPolicy.effective(Fiscal.inForce(s, w.realm, s.clock).orElse(null)).arrest()) continue;
            if ("REQUEST".equals(w.providerPending) && w.caseId != null && FiscalHoldService.isCaseHeld(s, s.cases.get(w.caseId))) continue;
            UUID id = w.id;
            String action = w.providerPending;
            var request = action.equals("REQUEST") ? requestFor(server, s, w) : null;
            if (action.equals("REQUEST") && request == null) {
                w.providerPending = "";
                w.provider = "";
                w.reason = "no MCA village in the realm: Kingdoms enforces it";
                fx.changed();
                continue;
            }
            fx.later(srv -> act(srv, id, action, request));
        }
        // Reading Crime's receipts depends on nothing this pass decided and commits on its own, so it must not make every
        // pass durable (0.4.1: it forced a full write of the realm records every second while MCA: Crime was installed).
        fx.poll(CrimeEnforcement::receipts);
    }

    record Request(List<FiscalEnforcementBridge.Community> communities, long expiresAt, long custodyTicks, String realmName) { }

    static Request requestFor(MinecraftServer server, RealmState s, Justice.Warrant w) {
        List<FiscalEnforcementBridge.Community> out = new ArrayList<>();
        var kingdoms = McaKingdomsApi.get(server);
        for (var e : s.sovereignty.entrySet()) {
            if (!w.realm.equals(e.getValue()) || out.size() >= 16) continue;
            kingdoms.getSettlement(e.getKey()).map(v -> v.externalRefs().get(McaCommunityRef.EXTERNAL_REF_NAMESPACE)).flatMap(McaCommunityRef::parse)
                    .ifPresent(ref -> out.add(new FiscalEnforcementBridge.Community(ref.dimension(), ref.villageId())));
        }
        if (out.isEmpty()) return null;
        long expires = server.overworld().getGameTime() + Math.max(RealmState.DAY, w.expiresAt - s.clock);
        long custody = RealmConfig.get(RealmConfig.DETENTION_MAX_DAYS, 3) * RealmState.DAY;
        var realm = s.realms.get(w.realm);
        return new Request(out, expires, custody, realm == null ? "the realm" : realm.name);
    }

    static void act(MinecraftServer server, UUID warrantId, String action, Request request) {
        RealmState s = RealmService.state(server);
        Justice.Warrant w = s.warrants.get(warrantId);
        if (w == null || !action.equals(w.providerPending)) return;
        UUID operation = switch (action) {
            case "REQUEST" -> w.providerOperation;
            case "CANCEL" -> RealmState.stableId("crime-cancel", w.id.toString());
            default -> RealmState.stableId("crime-release", w.id.toString());
        };
        FiscalEnforcementBridge.Result result = switch (action) {
            case "REQUEST" -> FiscalEnforcementBridge.request(server, operation, w.id, w.realm, w.caseId, w.subject, w.subjectName,
                    request.communities(), request.realmName(), "unpaid_taxes", request.expiresAt(), request.custodyTicks(), true);
            case "CANCEL" -> FiscalEnforcementBridge.cancel(server, operation, w.id, "debt resolved");
            // Clemency refused because nobody is held (they escaped meanwhile) still has to end the warrant: cancel instead.
            default -> {
                var released = FiscalEnforcementBridge.release(server, operation, w.id, "debt resolved");
                yield "INVALID_STATE".equals(released.status()) ? FiscalEnforcementBridge.cancel(server, RealmState.stableId("crime-cancel", w.id.toString()), w.id, "debt resolved") : released;
            }
        };
        try {
            RealmService.store(server).commit(server, "crime-" + action.toLowerCase(java.util.Locale.ROOT), st -> {
                Justice.Warrant x = st.warrants.get(warrantId);
                if (x == null || !action.equals(x.providerPending)) return null;
                boolean done = result.successful() || (!action.equals("REQUEST") && "NO_MATCH".equals(result.status()));
                if (done) {
                    x.providerPending = "";
                    if (action.equals("REQUEST")) for (UUID d : result.decrees()) if (!x.providerDecrees.contains(d)) x.providerDecrees.add(d);
                } else if (action.equals("REQUEST") && ("NOT_ALLOWED".equals(result.status()) || "DISABLED".equals(result.status()) || "NO_MATCH".equals(result.status()))) {
                    // Crime refused the warrant outright (decrees off, authority not registered): Kingdoms enforces it itself.
                    x.provider = "";
                    x.providerPending = "";
                    x.reason = "Crime refused (" + result.status() + "): Kingdoms enforces it";
                } else {
                    x.providerAttempts++;
                    if (x.providerAttempts >= MAX_ATTEMPTS) x.reason = "Crime did not answer (" + result.status() + "); recovery required";
                }
                return null;
            });
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] The answer of MCA: Crime to {} of warrant {} could not be recorded ({}); it is asked again (the operation id makes that safe)",
                    action, warrantId, failure.toString());
        }
    }

    /** Reads Crime's receipts after the cursor, applies them and the cursor in one commit, then acknowledges. */
    static void receipts(MinecraftServer server) {
        long after = RealmService.state(server).cursors.getOrDefault(CURSOR, 0L);
        List<FiscalEnforcementBridge.Receipt> batch = FiscalEnforcementBridge.receipts(server, after, 64);
        if (batch.isEmpty()) return;
        long through;
        try {
            through = RealmService.store(server).commit(server, "crime-receipts", s -> {
                long cursor = s.cursors.getOrDefault(CURSOR, 0L);
                for (FiscalEnforcementBridge.Receipt r : batch) {
                    if (r.sequence() <= cursor) continue;
                    apply(server, s, r);
                    cursor = r.sequence();
                }
                s.cursors.put(CURSOR, cursor);
                return cursor;
            });
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] MCA: Crime receipts could not be recorded now ({}); they are read again", failure.toString());
            return;
        }
        FiscalEnforcementBridge.acknowledge(server, through);
        // Seizures follow the commit: the debtor's inventory moves through Kingdoms' save-confirmed custody.
        for (FiscalEnforcementBridge.Receipt r : batch) if ("CUSTODY_STARTED".equals(r.kind()) && r.detail().contains("seizure=true")) seize(server, r.subject(), r.warrant());
    }

    static void apply(MinecraftServer server, RealmState s, FiscalEnforcementBridge.Receipt r) {
        Justice.Warrant w = s.warrants.get(r.warrant());
        if (w == null) return;
        w.providerState = r.kind();
        if (r.decree() != null && !w.providerDecrees.contains(r.decree())) w.providerDecrees.add(r.decree());
        var c = s.cases.get(w.caseId);
        if (c != null) c.history.add(s.clock + " MCA: Crime " + r.kind().toLowerCase(java.util.Locale.ROOT) + (r.detail().isEmpty() ? "" : " (" + r.detail() + ")"));
        Justice.Custody held = s.custody.values().stream().filter(k -> w.id.equals(k.warrant) && RealmService.active(k)).findFirst().orElse(null);
        switch (r.kind()) {
            case "CUSTODY_STARTED" -> {
                if (held != null) return;
                for (Justice.Custody other : s.custody.values()) if (other.person.equals(r.subject()) && RealmService.active(other)) return;
                Justice.Custody k = new Justice.Custody();
                k.id = UUID.randomUUID();
                k.person = r.subject();
                k.player = true;
                k.name = w.subjectName;
                k.holderRealm = w.realm;
                k.basis = Justice.Basis.TAX_ARREST;
                k.captor = PROVIDER;
                k.provider = PROVIDER;
                k.warrant = w.id;
                k.providerRef = sentenceOf(r.detail());
                k.since = s.clock;
                k.caseId = w.caseId;
                k.releaseAmount = c == null ? 0 : Fiscal.outstanding(s, c);
                k.status = Justice.CustodyStatus.DETAINED;
                k.history.add(s.clock + " held by MCA: Crime on warrant " + w.id);
                s.custody.put(k.id, k);
                w.status = Justice.WarrantStatus.EXECUTED;
                Fiscal.notice(s, r.subject(), w.realm, "realm.mcakingdoms.notice.detained_crime", k.id, Long.toString(k.releaseAmount));
            }
            case "CUSTODY_INTERRUPTED" -> {
                if (held != null) JusticeService.escaped(s, held, "MCA: Crime " + r.detail());
                if (w.status == Justice.WarrantStatus.EXECUTED) w.status = Justice.WarrantStatus.ACTIVE;
            }
            case "SERVED" -> {
                if (held != null) JusticeService.release(s, held, "realm.mcakingdoms.custody.release.served");
                w.status = Justice.WarrantStatus.EXECUTED;
            }
            case "RELEASED", "WITHDRAWN" -> {
                if (held != null) JusticeService.release(s, held, "realm.mcakingdoms.custody.release.paid");
                if (w.status == Justice.WarrantStatus.ACTIVE) w.status = Justice.WarrantStatus.REVOKED;
            }
            case "EXPIRED" -> {
                if (w.status == Justice.WarrantStatus.ACTIVE) w.status = Justice.WarrantStatus.EXPIRED;
            }
            case "VOIDED" -> {
                if (w.status == Justice.WarrantStatus.ACTIVE) { w.status = Justice.WarrantStatus.BLOCKED; w.reason = "voided by MCA: Crime"; }
            }
            default -> { }
        }
        s.companionCounters.merge("crime.receipt." + r.kind().toLowerCase(java.util.Locale.ROOT), 1L, Long::sum);
    }

    static UUID sentenceOf(String detail) {
        for (String part : detail.split(";")) {
            if (!part.startsWith("sentence=")) continue;
            try { return UUID.fromString(part.substring(9)); } catch (IllegalArgumentException ignored) { }
        }
        return null;
    }

    /** Seizes realm money the detained debtor carries, up to what the case still owes (Kingdoms' own custody transfer). */
    static void seize(MinecraftServer server, UUID subject, UUID warrantId) {
        ServerPlayer player = server.getPlayerList().getPlayer(subject);
        RealmState s = RealmService.state(server);
        Justice.Warrant w = s.warrants.get(warrantId);
        if (player == null || w == null) return;
        if (!LawPolicy.effective(Fiscal.inForce(s, w.realm, s.clock).orElse(null)).seizure()) return;
        var c = s.cases.get(w.caseId);
        var treasury = RealmService.treasury(s, w.realm).orElse(null);
        if (c == null || treasury == null || FiscalHoldService.isCaseHeld(s, c)) return;
        long owed = Math.max(0L, Fiscal.outstanding(s, c) - Fiscal.pendingTaxPayment(s, c.taxpayer));
        if (owed <= 0) return;
        var currency = s.currencyOf(w.realm);
        List<Stack> carried = RealmItems.inventory(player.getInventory()).stream().filter(currency::isMoney).toList();
        var hybrid = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.planSeizure(player, currency, carried, owed);
        try {
            if (hybrid.isPresent()) {
                CustodyService.depositFromCarriedAndPurse(player, treasury.id, hybrid.get().inventoryCoins(),
                        hybrid.get().purseCoins(), hybrid.get().purseBronzeDelta(), "SEIZURE:" + c.taxpayer, c.id);
                return;
            }
            Optional<List<Stack>> take = currency.plan(carried, List.of(), owed).map(p -> p.paid())
                    .or(() -> Optional.of(carried).filter(l -> currency.value(l) <= owed && !l.isEmpty()));
            if (take.isEmpty() || take.get().isEmpty()) return;
            CustodyService.deposit(player, treasury.id, take.get(), "SEIZURE:" + c.taxpayer, c.id);
        } catch (Stores.Refusal refused) {
            LogUtils.getLogger().info("[MCA: Kingdoms] Seizure from {} on warrant {} refused: {}", player.getGameProfile().getName(), warrantId, refused.getMessage());
        }
    }

    /** The confirmed seizure (inside the settling commit): credited to the case at face value, once. */
    static void seizureConfirmed(RealmState s, dev.otectus.mcakingdoms.realm.model.Economy.Store store, dev.otectus.mcakingdoms.realm.model.Economy.Unconfirmed u) {
        UUID taxpayer = UUID.fromString(u.purpose.substring("SEIZURE:".length()));
        var t = s.taxpayers.get(taxpayer);
        var currency = s.currencyOf(store.realm);
        long value = currency.value(u.goods);
        if (t == null || value <= 0) return;
        // u.ref holds the Case UUID, never an Assessment UUID; allocate oldest enforceable debt first for this taxpayer.
        var payment = Fiscal.pay(s, t, value, dev.otectus.mcakingdoms.realm.model.FiscalModel.PaymentSource.SEIZURE, u.operation, null);
        s.record(t.realm, dev.otectus.mcakingdoms.realm.model.Economy.LedgerKind.SEIZURE, "player:" + u.player, "treasury", u.goods, value, currency.id, payment.id,
                "seized in MCA: Crime custody");
        FiscalService.afterPayment(s, t);
        s.news(t.realm, "realm.mcakingdoms.news.seized_in_custody", Conflict.Visibility.REALM, "seize|" + u.operation, RealmService.personNameFromState(s, t.player));
    }
}
