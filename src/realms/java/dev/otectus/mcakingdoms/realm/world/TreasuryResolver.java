package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

import java.util.*;
import java.util.function.Function;

/**
 * Single authoritative resolver and bounded repair service for realm hall treasuries (0.5.4 T2).
 * Separates political seat identity ({@link Polity.Realm#capital}) from the settlement currently hosting the
 * physical-custody hall treasury ({@link Polity.Realm#treasuryHostSettlement}). Reads stay side-effect-free;
 * missing unambiguous treasuries are created once inside a writable {@link RealmStore} transaction, proven pending
 * founding seeds are applied atomically at most once, and ambiguous/conflicting stores are preserved and quarantined
 * for authorized operator review.
 */
public final class TreasuryResolver {
    public static final long BACKFILL_VERSION = 1L;
    private static final String CURSOR_INDEX = "treasury.backfill.cursor";
    private static final String CURSOR_VERSION = "treasury.backfill.version";

    public enum Status {
        VALID,
        MISSING_REPAIRABLE,
        PENDING_NO_HOST,
        QUARANTINED,
        INACTIVE_REALM,
        UNKNOWN_REALM
    }

    public record Resolution(
            UUID realmId,
            Economy.Store store,
            UUID hostSettlement,
            Status status,
            String reasonKey,
            List<UUID> candidates,
            List<String> details) {
        public Optional<Economy.Store> validStore() {
            return (status == Status.VALID || status == Status.INACTIVE_REALM)
                    ? Optional.ofNullable(store)
                    : Optional.empty();
        }

        public boolean usableForPayment() {
            return (status == Status.VALID || status == Status.INACTIVE_REALM) && store != null && !store.closed;
        }
    }

    public record DiagnosticsReport(
            int totalRealms,
            int validRealms,
            int repairableRealms,
            int pendingNoHostRealms,
            int quarantinedRealms,
            int inactiveRealms,
            int heldCases,
            int pendingSeeds,
            List<Resolution> attention) {
    }

    private TreasuryResolver() {
    }

    /**
     * Pure, write-free inspection of a realm's treasury resolution. Never mutates {@link RealmState}, never revives
     * dissolved realms, and never drops ambiguous or closed-with-history stores.
     */
    public static Resolution inspect(RealmState s, UUID realmId) {
        if (s == null || realmId == null) {
            return new Resolution(realmId, null, null, Status.UNKNOWN_REALM,
                    "realm.mcakingdoms.treasury.unknown_realm", List.of(), List.of("missing state or realm id"));
        }
        Polity.Realm realm = s.realms.get(realmId);
        if (realm == null) {
            return new Resolution(realmId, null, null, Status.UNKNOWN_REALM,
                    "realm.mcakingdoms.treasury.unknown_realm", List.of(), List.of("unknown realm"));
        }

        Economy.TreasuryQuarantine existingQuarantine = s.treasuryQuarantines.get(realmId);
        if (existingQuarantine != null && !existingQuarantine.resolved) {
            return new Resolution(realmId, null, null, Status.QUARANTINED,
                    "realm.mcakingdoms.treasury.quarantined",
                    List.copyOf(existingQuarantine.candidates),
                    List.of(existingQuarantine.reason.isEmpty() ? "quarantined pending operator review" : existingQuarantine.reason));
        }

        List<Economy.Store> openValid = new ArrayList<>();
        List<Economy.Store> contradictions = new ArrayList<>();
        List<Economy.Store> closedConflicts = new ArrayList<>();
        List<String> details = new ArrayList<>();
        Set<UUID> candidateIds = new LinkedHashSet<>();

        for (Economy.Store store : s.stores.values()) {
            boolean referencesRealm = realmId.equals(store.realm) || realmId.equals(store.owner);
            boolean primaryRef = store.id != null && store.id.equals(realm.primaryTreasuryId);
            if (!referencesRealm && !primaryRef) continue;

            if (store.kind != Economy.StoreKind.TREASURY) {
                if (primaryRef) {
                    candidateIds.add(store.id);
                    contradictions.add(store);
                    details.add("primaryTreasuryId points to non-treasury store " + store.id + " (" + store.kind + ")");
                }
                continue;
            }

            candidateIds.add(store.id);
            if (store.closed) {
                boolean hasState = hasHistoryOrPending(store);
                boolean coveredByResolution = existingQuarantine != null && existingQuarantine.resolved
                        && !store.id.equals(realm.primaryTreasuryId) && store.unconfirmed.isEmpty() && store.reservations.isEmpty();
                if ((hasState || primaryRef) && !coveredByResolution) {
                    closedConflicts.add(store);
                    details.add("closed treasury " + store.id + " retains contents, reservations, or pending transfers");
                }
                continue;
            }

            boolean validOwnership = store.ownerKind == Economy.OwnerKind.REALM
                    && realmId.equals(store.realm)
                    && realmId.equals(store.owner);
            boolean sovereignConflict = store.settlement != null
                    && s.sovereignty.containsKey(store.settlement)
                    && !realmId.equals(s.sovereignty.get(store.settlement));

            if (validOwnership && !sovereignConflict) {
                openValid.add(store);
            } else {
                contradictions.add(store);
                if (!validOwnership) {
                    details.add("treasury " + store.id + " has mismatched owner=" + store.owner + " ownerKind=" + store.ownerKind + " realm=" + store.realm);
                }
                if (sovereignConflict) {
                    details.add("treasury " + store.id + " host settlement " + store.settlement + " belongs to realm " + s.sovereignty.get(store.settlement));
                }
            }
        }

        if (!contradictions.isEmpty() || !closedConflicts.isEmpty() || openValid.size() > 1) {
            if (openValid.size() > 1) {
                details.add("multiple open treasuries (" + openValid.size() + ") exist for realm " + realmId);
            }
            if (openValid.stream().anyMatch(st -> !st.unconfirmed.isEmpty()) && openValid.size() > 1) {
                details.add("unconfirmed transfers exist across competing treasuries");
            }
            String key = openValid.size() > 1 ? "realm.mcakingdoms.treasury.duplicate"
                    : !closedConflicts.isEmpty() ? "realm.mcakingdoms.treasury.closed_conflict"
                    : "realm.mcakingdoms.treasury.contradiction";
            return new Resolution(realmId, null, null, Status.QUARANTINED, key, List.copyOf(candidateIds), List.copyOf(details));
        }

        if (realm.status != Polity.Status.ACTIVE) {
            Economy.Store existing = openValid.size() == 1 ? openValid.get(0) : null;
            return new Resolution(realmId, existing, existing == null ? null : existing.settlement,
                    Status.INACTIVE_REALM, "realm.mcakingdoms.treasury.inactive_realm",
                    List.copyOf(candidateIds), List.of("realm status is " + realm.status));
        }

        if (openValid.size() == 1) {
            Economy.Store valid = openValid.get(0);
            if (hasConflictingPendingSeed(s, realmId)) {
                return new Resolution(realmId, valid, valid.settlement, Status.VALID,
                        "realm.mcakingdoms.treasury.seed_conflict_review",
                        List.copyOf(candidateIds), List.of("unapplied pending seed conflicts with prior seed history"));
            }
            return new Resolution(realmId, valid, valid.settlement, Status.VALID,
                    "realm.mcakingdoms.treasury.ok", List.copyOf(candidateIds), List.of());
        }

        UUID host = chooseHost(s, realm);
        if (host == null) {
            return new Resolution(realmId, null, null, Status.PENDING_NO_HOST,
                    "realm.mcakingdoms.treasury.pending_no_host", List.copyOf(candidateIds),
                    List.of("no undisputed enrolled host settlement available yet"));
        }
        return new Resolution(realmId, null, host, Status.MISSING_REPAIRABLE,
                "realm.mcakingdoms.treasury.missing_repairable", List.copyOf(candidateIds),
                List.of("missing treasury can be created at host settlement " + host));
    }

    /**
     * Reconciles a realm's treasury inside a caller-owned writable transaction.
     * Creates at most one missing treasury on unambiguous active realms and applies any proven unapplied pending seed
     * atomically once. Never revives dissolved realms or alters unrelated sovereignty.
     */
    public static Resolution reconcileInTransaction(RealmState s, UUID realmId, Function<UUID, Optional<SettlementView>> settlementLookup) {
        Resolution pre = inspect(s, realmId);
        Polity.Realm realm = s == null ? null : s.realms.get(realmId);
        if (realm == null) return pre;

        switch (pre.status()) {
            case UNKNOWN_REALM, INACTIVE_REALM, PENDING_NO_HOST -> {
                return pre;
            }
            case QUARANTINED -> {
                recordQuarantineOnce(s, realm, pre);
                return pre;
            }
            case VALID -> {
                Economy.Store treasury = pre.store();
                if (treasury != null) {
                    if (!Objects.equals(realm.primaryTreasuryId, treasury.id)) realm.primaryTreasuryId = treasury.id;
                    if (treasury.settlement != null && !Objects.equals(realm.treasuryHostSettlement, treasury.settlement)) {
                        realm.treasuryHostSettlement = treasury.settlement;
                    }
                    applyPendingSeedIfProven(s, realm, treasury);
                }
                return inspect(s, realmId);
            }
            case MISSING_REPAIRABLE -> {
                UUID host = pre.hostSettlement();
                if (host == null) return inspect(s, realmId);
                Economy.Store created = createTreasuryStore(s, realm, host, settlementLookup == null ? Optional.empty() : settlementLookup.apply(host));
                realm.treasuryHostSettlement = host;
                realm.primaryTreasuryId = created.id;
                applyPendingSeedIfProven(s, realm, created);
                LogUtils.getLogger().info("[MCA: Kingdoms] Created/restored treasury {} for realm {} ('{}') hosted at settlement {}",
                        created.id, realm.id, realm.name, host);
                return inspect(s, realmId);
            }
        }
        return pre;
    }

    /**
     * Explicit server-side repair entrypoint for payment and interactive paths: opens a writable commit ONLY when
     * {@link #inspect} reports {@link Status#MISSING_REPAIRABLE} or an unapplied proven seed waiting on disk.
     */
    public static Resolution resolveOrRepair(MinecraftServer server, UUID realmId) {
        if (server == null || realmId == null) return inspect(null, realmId);
        RealmStore store = RealmStore.get(server);
        RealmState current = store.read();
        Resolution inspected = inspect(current, realmId);
        boolean needsSeed = inspected.status() == Status.VALID && hasApplicablePendingSeed(current, realmId);
        boolean needsLinks = inspected.status() == Status.VALID && inspected.store() != null
                && !Objects.equals(current.realms.get(realmId).primaryTreasuryId, inspected.store().id);
        if (inspected.status() != Status.MISSING_REPAIRABLE
                && inspected.status() != Status.QUARANTINED
                && !needsSeed && !needsLinks) {
            return inspected;
        }
        if (inspected.status() == Status.QUARANTINED && current.treasuryQuarantines.containsKey(realmId)) {
            return inspected;
        }
        if (!store.writable()) {
            return new Resolution(realmId, inspected.store(), inspected.hostSettlement(), inspected.status(),
                    "realm.mcakingdoms.treasury.store_readonly", inspected.candidates(),
                    List.of(store.diagnostic()));
        }
        var kingdoms = McaKingdomsApi.get(server);
        return store.commit(server, "resolve-treasury", s -> reconcileInTransaction(s, realmId, kingdoms::getSettlement));
    }

    /**
     * Resumable batched repair across saved realms, using persisted cursor/version in {@link RealmState#cursors}.
     * Safe to re-run endlessly: once all active repairable realms are reconciled, zero writes or seed grants happen.
     */
    public static int backfillPassInCommit(MinecraftServer server, RealmState s, int budget, Effects fx) {
        if (s == null || s.realms.isEmpty() || budget <= 0) return 0;
        long cursor = s.cursors.getOrDefault(CURSOR_INDEX, 0L);
        long version = s.cursors.getOrDefault(CURSOR_VERSION, 0L);
        List<UUID> ids = new ArrayList<>(s.realms.keySet());
        if (ids.isEmpty()) return 0;
        if (version >= BACKFILL_VERSION && cursor == 0L && !anyNeedsReconcile(s, ids)) {
            return 0;
        }
        var kingdoms = server == null ? null : McaKingdomsApi.get(server);
        Function<UUID, Optional<SettlementView>> lookup = kingdoms == null ? id -> Optional.empty() : kingdoms::getSettlement;
        int checked = Math.min(budget, ids.size());
        int repaired = 0;
        for (int i = 0; i < checked; i++) {
            UUID realmId = ids.get((int) ((cursor + i) % ids.size()));
            Resolution before = inspect(s, realmId);
            boolean quarantineNeeded = before.status() == Status.QUARANTINED && !s.treasuryQuarantines.containsKey(realmId);
            boolean needsRepair = before.status() == Status.MISSING_REPAIRABLE || quarantineNeeded
                    || (before.status() == Status.VALID && (hasApplicablePendingSeed(s, realmId)
                    || before.store() != null && !Objects.equals(s.realms.get(realmId).primaryTreasuryId, before.store().id)));
            if (!needsRepair) continue;
            reconcileInTransaction(s, realmId, lookup);
            repaired++;
        }
        long nextCursor = (cursor + checked) % ids.size();
        if (cursor + checked >= ids.size()) {
            nextCursor = 0L;
            if (!anyNeedsReconcile(s, ids)) {
                s.cursors.put(CURSOR_VERSION, BACKFILL_VERSION);
            }
        }
        s.cursors.put(CURSOR_INDEX, nextCursor);
        if (repaired > 0 && fx != null) fx.changed();
        return repaired;
    }

    /**
     * Operator recovery for a quarantined realm: sets the chosen store as primary, closes empty/duplicate
     * non-selected open treasuries only if confirmed, preserves stores with history unless closed-empty, and appends
     * an audit line to {@link RealmState#corrections}.
     */
    public static Resolution resolveQuarantine(MinecraftServer server, UUID realmId, UUID chosenStoreId, String note) {
        if (server == null || realmId == null || chosenStoreId == null) {
            throw new Stores.Refusal("realm.mcakingdoms.treasury.invalid_target", "Choose both a realm and a valid treasury store.");
        }
        RealmStore store = RealmStore.get(server);
        if (!store.writable()) {
            throw new Stores.Refusal("realm.mcakingdoms.store.read_only", "The realm store is read-only: %s", store.diagnostic());
        }
        return store.commit(server, "resolve-treasury-quarantine", s -> {
            Polity.Realm realm = s.realms.get(realmId);
            Economy.Store chosen = s.stores.get(chosenStoreId);
            if (realm == null) throw new Stores.Refusal("realm.mcakingdoms.treasury.unknown_realm", "Unknown realm.");
            if (chosen == null || chosen.kind != Economy.StoreKind.TREASURY || chosen.closed) {
                throw new Stores.Refusal("realm.mcakingdoms.treasury.invalid_store", "Choose an open treasury store belonging to this realm.");
            }
            if (chosen.ownerKind != Economy.OwnerKind.REALM || !realmId.equals(chosen.realm)) {
                throw new Stores.Refusal("realm.mcakingdoms.treasury.foreign_store", "That store does not belong to this realm.");
            }
            if (chosen.settlement != null && s.sovereignty.containsKey(chosen.settlement)
                    && !realmId.equals(s.sovereignty.get(chosen.settlement))) {
                throw new Stores.Refusal("realm.mcakingdoms.treasury.wrong_sovereignty",
                        "That store is hosted in a settlement no longer governed by this realm.");
            }
            for (Economy.Store other : s.stores.values()) {
                if (other.id.equals(chosen.id) || other.kind != Economy.StoreKind.TREASURY || other.closed) continue;
                boolean touches = realmId.equals(other.realm) || realmId.equals(other.owner);
                if (!touches) continue;
                if (!other.unconfirmed.isEmpty() || !other.reservations.isEmpty() || !other.contents.isEmpty()) {
                    throw new Stores.Refusal("realm.mcakingdoms.treasury.duplicate_not_empty",
                            "Store %s still holds contents, reservations or pending transfers; clear or settle them before retiring it.", other.id);
                }
                other.closed = true;
            }
            chosen.ownerKind = Economy.OwnerKind.REALM;
            chosen.owner = realmId;
            chosen.realm = realmId;
            realm.primaryTreasuryId = chosen.id;
            if (chosen.settlement != null) realm.treasuryHostSettlement = chosen.settlement;
            Economy.TreasuryQuarantine q = s.treasuryQuarantines.computeIfAbsent(realmId, id -> {
                Economy.TreasuryQuarantine created = new Economy.TreasuryQuarantine();
                created.realm = realmId;
                created.detectedAt = s.clock;
                return created;
            });
            q.resolved = true;
            q.resolution = "primary=" + chosen.id + (note == null || note.isBlank() ? "" : "; " + note);
            s.corrections.add(s.clock + " resolve-treasury realm=" + realmId + " store=" + chosen.id
                    + (note == null || note.isBlank() ? "" : " note=" + note));
            while (s.corrections.size() > RealmState.CORRECTIONS) s.corrections.remove(0);
            return inspect(s, realmId);
        });
    }

    /** Dry-run diagnostics across every realm without mutating state. */
    public static DiagnosticsReport diagnoseAll(RealmState s) {
        int valid = 0, repairable = 0, pending = 0, quarantined = 0, inactive = 0;
        List<Resolution> attention = new ArrayList<>();
        for (UUID realmId : s.realms.keySet()) {
            Resolution res = inspect(s, realmId);
            switch (res.status()) {
                case VALID -> {
                    valid++;
                    if (hasConflictingPendingSeed(s, realmId) || hasApplicablePendingSeed(s, realmId)) {
                        attention.add(res);
                    }
                }
                case MISSING_REPAIRABLE -> {
                    repairable++;
                    attention.add(res);
                }
                case PENDING_NO_HOST -> {
                    pending++;
                    attention.add(res);
                }
                case QUARANTINED -> {
                    quarantined++;
                    attention.add(res);
                }
                case INACTIVE_REALM -> {
                    inactive++;
                }
                case UNKNOWN_REALM -> {
                }
            }
        }
        int heldCases = 0;
        for (FiscalModel.Case c : s.cases.values()) {
            if (c.stage != FiscalModel.Stage.RESOLVED && !RealmService.treasury(s, c.realm).isPresent()) {
                heldCases++;
            }
        }
        int pendingSeeds = 0;
        for (String key : s.cursors.keySet()) {
            if (key.startsWith("seed-pending|") && s.cursors.getOrDefault(key, 0L) > 0) pendingSeeds++;
        }
        return new DiagnosticsReport(s.realms.size(), valid, repairable, pending, quarantined, inactive, heldCases, pendingSeeds, attention);
    }

    /** Applies a proven unapplied founding treasury seed at most once and records its ledger line atomically. */
    public static boolean applyPendingSeedIfProven(RealmState s, Polity.Realm realm, Economy.Store treasury) {
        if (s == null || realm == null || treasury == null || treasury.closed) return false;
        String pendingKey = "seed-pending|" + realm.id;
        Long pending = s.cursors.get(pendingKey);
        if (pending == null || pending <= 0L) {
            return false;
        }
        if (hasConflictingPendingSeed(s, realm.id)) {
            s.cursors.remove(pendingKey);
            s.cursors.put("seed-quarantined|" + realm.id, pending);
            s.corrections.add(s.clock + " quarantine-seed realm=" + realm.id + " pending=" + pending + " (conflicting history)");
            while (s.corrections.size() > RealmState.CORRECTIONS) s.corrections.remove(0);
            LogUtils.getLogger().warn("[MCA: Kingdoms] Skipped conflicting pending seed ({}) for realm {} ('{}'); flagged for review",
                    pending, realm.id, realm.name);
            return false;
        }
        s.cursors.remove(pendingKey);
        s.markApplied("seed-applied|" + realm.id);
        Currency c = s.currencyOf(realm.id);
        Stores.put(treasury, c.breakdown(pending));
        s.record(realm.id, Economy.LedgerKind.SEED, "new-world founding provision", "treasury",
                List.of(), pending, c.id, null, "one-time new-world provision");
        return true;
    }

    static boolean hasApplicablePendingSeed(RealmState s, UUID realmId) {
        long pending = s.cursors.getOrDefault("seed-pending|" + realmId, 0L);
        return pending > 0L && !hasConflictingPendingSeed(s, realmId);
    }

    static boolean hasConflictingPendingSeed(RealmState s, UUID realmId) {
        long pending = s.cursors.getOrDefault("seed-pending|" + realmId, 0L);
        if (pending <= 0L) return false;
        if (!s.wasApplied("seed-treasury|" + realmId) || s.wasApplied("seed-applied|" + realmId)) return true;
        for (Economy.LedgerEntry entry : s.ledger) {
            if (realmId.equals(entry.realm) && entry.kind == Economy.LedgerKind.SEED) return true;
        }
        for (Polity.SeedReceipt receipt : s.seeds.values()) {
            if (realmId.equals(receipt.realm)) return true;
        }
        return false;
    }

    private static boolean anyNeedsReconcile(RealmState s, List<UUID> ids) {
        for (UUID realmId : ids) {
            Resolution res = inspect(s, realmId);
            if (res.status() == Status.MISSING_REPAIRABLE) return true;
            if (res.status() == Status.QUARANTINED && !s.treasuryQuarantines.containsKey(realmId)) return true;
            if (res.status() == Status.VALID && (hasApplicablePendingSeed(s, realmId)
                    || res.store() != null && !Objects.equals(s.realms.get(realmId).primaryTreasuryId, res.store().id))) {
                return true;
            }
        }
        return false;
    }

    private static void recordQuarantineOnce(RealmState s, Polity.Realm realm, Resolution res) {
        Economy.TreasuryQuarantine existing = s.treasuryQuarantines.get(realm.id);
        if (existing != null && !existing.resolved && Objects.equals(existing.candidates, res.candidates())) {
            return;
        }
        Economy.TreasuryQuarantine q = existing == null ? new Economy.TreasuryQuarantine() : existing;
        q.realm = realm.id;
        q.reason = String.join("; ", res.details());
        q.candidates = new ArrayList<>(res.candidates());
        q.detectedAt = s.clock;
        q.resolved = false;
        q.resolution = "";
        s.treasuryQuarantines.put(realm.id, q);
        LogUtils.getLogger().warn("[MCA: Kingdoms] Quarantined ambiguous treasury for realm {} ('{}'): {}",
                realm.id, realm.name, q.reason);
    }

    private static Economy.Store createTreasuryStore(RealmState s, Polity.Realm realm, UUID hostSettlement, Optional<SettlementView> view) {
        int slots = RealmConfig.get(RealmConfig.STORE_SLOTS, 54);
        String dim = view.map(v -> v.dimension().location().toString()).orElse("minecraft:overworld");
        long anchor = view.map(v -> v.anchor().asLong()).orElse(0L);
        if (view.isEmpty()) {
            Economy.Store sibling = RealmService.settlementStore(s, hostSettlement, Economy.StoreKind.GENERAL).orElse(null);
            if (sibling != null) {
                dim = sibling.dimension;
                anchor = sibling.pos;
                slots = sibling.slots;
            }
        }
        // Preserve legacy capital-hall ID only when unoccupied by any other realm; otherwise use realm-specific ID.
        UUID legacyHallId = RealmState.stableId("store", String.valueOf(hostSettlement), Economy.StoreKind.TREASURY.name(), "hall");
        UUID id = !s.stores.containsKey(legacyHallId)
                ? legacyHallId
                : RealmState.stableId("store", "treasury", realm.id.toString(), hostSettlement.toString());
        if (s.stores.containsKey(id)) {
            id = RealmState.stableId("store", "treasury", realm.id.toString(), hostSettlement.toString(), Long.toString(s.clock));
        }
        Economy.Store store = new Economy.Store();
        store.id = id;
        store.kind = Economy.StoreKind.TREASURY;
        store.ownerKind = Economy.OwnerKind.REALM;
        store.owner = realm.id;
        store.realm = realm.id;
        store.settlement = hostSettlement;
        store.dimension = dim;
        store.pos = anchor;
        store.slots = slots;
        store.name = realm.name;
        store.createdAt = s.clock;
        store.anchorPresent = false;
        s.stores.put(id, store);
        return store;
    }

    private static UUID chooseHost(RealmState s, Polity.Realm realm) {
        if (isLawfulHost(s, realm.id, realm.capital) && realm.settlements.contains(realm.capital)) {
            return realm.capital;
        }
        if (isLawfulHost(s, realm.id, realm.treasuryHostSettlement) && realm.settlements.contains(realm.treasuryHostSettlement)) {
            return realm.treasuryHostSettlement;
        }
        List<UUID> enrolled = new ArrayList<>();
        List<UUID> members = new ArrayList<>();
        for (UUID settlement : realm.settlements) {
            if (!isLawfulHost(s, realm.id, settlement)) continue;
            members.add(settlement);
            if (s.enrollment.containsKey(settlement)) enrolled.add(settlement);
        }
        enrolled.sort(Comparator.naturalOrder());
        if (!enrolled.isEmpty()) return enrolled.get(0);
        members.sort(Comparator.naturalOrder());
        if (!members.isEmpty()) return members.get(0);
        List<UUID> sovereignOnly = new ArrayList<>();
        for (var e : s.sovereignty.entrySet()) {
            if (realm.id.equals(e.getValue())) sovereignOnly.add(e.getKey());
        }
        sovereignOnly.sort(Comparator.naturalOrder());
        return sovereignOnly.isEmpty() ? null : sovereignOnly.get(0);
    }

    private static boolean isLawfulHost(RealmState s, UUID realmId, UUID settlement) {
        return settlement != null && realmId.equals(s.sovereignty.get(settlement));
    }

    private static boolean hasHistoryOrPending(Economy.Store st) {
        return !st.contents.isEmpty() || !st.reservations.isEmpty() || !st.unconfirmed.isEmpty();
    }

    public static Component reasonComponent(Resolution res) {
        return switch (res.status()) {
            case VALID -> Component.translatableWithFallback("realm.mcakingdoms.treasury.ok", "Treasury is active.");
            case MISSING_REPAIRABLE -> Component.translatableWithFallback("realm.mcakingdoms.treasury.missing_repairable",
                    "This realm's treasury is missing and can be restored.");
            case PENDING_NO_HOST -> Component.translatableWithFallback("realm.mcakingdoms.treasury.pending_no_host",
                    "This realm cannot host a treasury yet while settlements finish enrolling.");
            case QUARANTINED -> Component.translatableWithFallback("realm.mcakingdoms.treasury.quarantined",
                    "This realm's treasury routing is held for operator review.");
            case INACTIVE_REALM -> Component.translatableWithFallback("realm.mcakingdoms.treasury.inactive_realm",
                    "This realm is no longer active.");
            case UNKNOWN_REALM -> Component.translatableWithFallback("realm.mcakingdoms.treasury.unknown_realm",
                    "This realm could not be found.");
        };
    }
}
