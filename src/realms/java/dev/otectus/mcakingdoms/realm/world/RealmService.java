package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalService;
import dev.otectus.mcakingdoms.api.politics.Politics;
import dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Polity.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Currency;

/**
 * Realms in the world (handoff 5.2-5.3, 20.1): automatic, resumable enrollment of recognized settlements, realm and
 * authority queries, and native courts with lawful succession. A settlement that belongs to an existing 0.3.1 kingdom
 * government joins that kingdom's realm, whose authority stays the government (no shadow government is created); other
 * settlements become independent realms by default, so two towns of one culture are two polities.
 */
public final class RealmService {
    private RealmService() {
    }

    public static final int ENROLLMENT_VERSION = 1;

    public static RealmStore store(MinecraftServer server) {
        return RealmStore.get(server);
    }

    public static RealmState state(MinecraftServer server) {
        return store(server).read();
    }

    // ---- enrollment -------------------------------------------------------------------------------------------------

    /** Enrolls up to {@code budget} recognized settlements not yet enrolled; returns how many were enrolled. */
    public static int enroll(MinecraftServer server, int budget) {
        var kingdoms = McaKingdomsApi.get(server);
        RealmState s = state(server);
        long offset = s.cursors.getOrDefault("enroll.offset", 0L);
        List<SettlementView> page = kingdoms.getSettlementPage(Optional.empty(), (int) Math.min(Integer.MAX_VALUE, offset), 64);
        List<SettlementView> pending = new ArrayList<>();
        for (SettlementView v : page) {
            if (pending.size() >= budget) break;
            UUID id = kingdoms.resolveSettlementId(v.id());
            if (!id.equals(v.id())) continue;
            if (!s.enrollment.containsKey(id) || s.enrollment.get(id).version < ENROLLMENT_VERSION) pending.add(v);
        }
        long nextOffset = page.size() < 64 ? 0 : offset + 64;
        if (pending.isEmpty()) {
            store(server).stage(st -> { st.cursors.put("enroll.offset", nextOffset); return null; });
            return 0;
        }
        var politics = politics(server);
        boolean newWorld = s.cursors.getOrDefault("newWorld", 0L) == 1L;
        // Enrolment creates records only (nothing outside the model follows it): written soon, with others (0.4.1).
        int done = store(server).commitSoon(server, "enroll", st -> {
            int n = 0;
            for (SettlementView v : pending) {
                if (st.enrollment.containsKey(v.id()) && st.enrollment.get(v.id()).version >= ENROLLMENT_VERSION) continue;
                enrollOne(server, st, v, politics, newWorld);
                n++;
            }
            st.cursors.put("enroll.offset", page.size() < 64 ? 0 : offset + pending.size());
            if (n > 0) FiscalService.processResidenceSync(server, st, null);
            return n;
        });
        return done;
    }

    static Optional<PoliticalService> politics(MinecraftServer server) {
        if (server == null) return Optional.empty();
        try { return Optional.ofNullable(KingdomsPoliticsApi.get(server)); } catch (RuntimeException absent) { return Optional.empty(); }
    }

    static void enrollOne(MinecraftServer server, RealmState s, SettlementView v, Optional<PoliticalService> politics, boolean newWorld) {
        String kingdom = v.kingdomId().toString();
        UUID realmId;
        String provenance;
        var govOpt = politics.flatMap(p -> p.government(kingdom));
        boolean activeLegacy = govOpt.filter(g -> g.state() != Politics.State.DORMANT && politics.get().isProfileAvailable(g.profileId())).isPresent();
        boolean existingLegacy = politics.isPresent() && s.legacyRealms.containsKey(kingdom);
        boolean governed = activeLegacy || existingLegacy;
        if (governed || RealmConfig.get(RealmConfig.POLITICAL_START, RealmConfig.PoliticalStart.INDEPENDENT) == RealmConfig.PoliticalStart.LEGACY_KINGDOMS) {
            realmId = s.legacyRealms.get(kingdom);
            if (realmId == null || !s.realms.containsKey(realmId)) {
                Realm r = newRealm(s, RealmState.stableId("realm", "legacy", kingdom), Origin.LEGACY_KINGDOM, kingdomName(server, kingdom), kingdom, v.id());
                r.legacyKingdom = kingdom;
                s.legacyRealms.put(kingdom, r.id);
                realmId = r.id;
                if (activeLegacy) {
                    govOpt.ifPresent(g -> r.capital = g.capital() == null ? v.id() : canonicalId(server, g.capital()));
                }
                publishDefaultOrdinance(s, r);
                if (newWorld) seedTreasury(s, r);
            } else if (activeLegacy) {
                Realm existing = s.realms.get(realmId);
                govOpt.filter(g -> g.state() == Politics.State.ACTIVE && g.capital() != null)
                        .ifPresent(g -> existing.capital = canonicalId(server, g.capital()));
            }
            provenance = activeLegacy ? "legacy-government:" + kingdom
                    : existingLegacy ? "legacy-dormant:" + kingdom : "legacy-culture:" + kingdom;
        } else if (seedFor(v).isPresent()) {
            var seed = seedFor(v).get();
            UUID id = RealmState.stableId("realm", "seed", seed.id().toString());
            Realm r = s.realms.get(id);
            if (r == null) {
                r = newRealm(s, id, Origin.SEEDED, seed.name(), seed.culture().isEmpty() ? kingdom : seed.culture(), null);
                r.external = seed.id().toString();
                if (!seed.preset().isEmpty()) {
                    var preset = dev.otectus.mcakingdoms.realm.RealmDefinitions.active().presets().get(net.minecraft.resources.ResourceLocation.tryParse(seed.preset()));
                    if (preset != null) { var terms = Fiscal.copy(preset.terms()); terms.currency = r.currency; Fiscal.publish(s, r.id, terms, s.clock, "seed:" + seed.id()); }
                }
                publishDefaultOrdinance(s, r);
            }
            realmId = r.id;
            if (seed.capital().equalsIgnoreCase(v.displayName())) r.capital = v.id();
            provenance = "seed:" + seed.id();
        } else {
            Realm r = newRealm(s, RealmState.stableId("realm", "native", v.id().toString()), Origin.NATIVE, v.displayName(), kingdom, v.id());
            realmId = r.id;
            publishDefaultOrdinance(s, r);
            if (newWorld) seedTreasury(s, r);
            provenance = "independent:" + v.id();
        }
        Realm realm = s.realms.get(realmId);
        realm.settlements.add(v.id());
        if (realm.capital == null) realm.capital = v.id();
        s.sovereignty.put(v.id(), realmId);
        ensureStores(s, v, realmId);
        if (realm.origin == Origin.SEEDED && v.id().equals(realm.capital)) applySeed(s, realm);
        Society.Life life = s.life.computeIfAbsent(v.id(), id -> { Society.Life l = new Society.Life(); l.settlement = id; return l; });
        life.nextAccounting = s.clock + RealmState.DAY / 4;
        Enrollment e = new Enrollment();
        e.settlement = v.id();
        e.version = ENROLLMENT_VERSION;
        e.phase = "enrolled";
        e.operation = UUID.randomUUID();
        e.at = s.clock;
        e.provenance = provenance;
        s.enrollment.put(v.id(), e);
        s.news(realmId, "realm.mcakingdoms.news.enrolled", Conflict.Visibility.PUBLIC, "enroll|" + v.id(), v.displayName(), realm.name);
    }

    /** The datapack realm seed that selects this settlement by name (selectors never overlap: the loader refuses that). */
    static Optional<dev.otectus.mcakingdoms.realm.RealmDefinitions.Seed> seedFor(SettlementView v) {
        for (var seed : dev.otectus.mcakingdoms.realm.RealmDefinitions.active().seeds().values())
            for (String name : seed.settlements()) if (name.equalsIgnoreCase(v.displayName())) return Optional.of(seed);
        return Optional.empty();
    }

    /**
     * Applies a realm seed's finite founding provision once, recorded by a receipt: reloading the datapack, restarting or
     * re-enrolling never grants its treasury or stock again.
     */
    static void applySeed(RealmState s, Realm realm) {
        String seedId = realm.external;
        if (seedId.isEmpty() || s.seeds.containsKey(seedId)) return;
        var seed = dev.otectus.mcakingdoms.realm.RealmDefinitions.active().seeds().get(net.minecraft.resources.ResourceLocation.tryParse(seedId));
        if (seed == null) return;
        Currency c = s.currency(realm.currency);
        TreasuryResolver.inspect(s, realm.id).validStore().ifPresent(t -> {
            if (seed.treasury() > 0) {
                Stores.put(t, c.breakdown(seed.treasury()));
                s.markApplied("seed-applied|" + realm.id);
                s.record(realm.id, Economy.LedgerKind.SEED, "realm seed " + seedId, "treasury", List.of(), seed.treasury(), c.id, null, "one-time realm seed");
            }
        });
        if (!seed.stock().isEmpty()) settlementStore(s, realm.capital, Economy.StoreKind.GENERAL).ifPresent(g -> {
            try { Stores.put(g, seed.stock()); s.record(realm.id, Economy.LedgerKind.SEED, "realm seed " + seedId, "settlement stores", seed.stock(), 0, "", null, "one-time realm seed"); }
            catch (Stores.Refusal full) { /* a provision that does not fit is not granted elsewhere */ }
        });
        if (!seed.rulerName().isEmpty())
            for (var p : s.people.values()) if (p.adult && seed.rulerName().equalsIgnoreCase(p.name)) { realm.court.ruler = new PersonRef(p.id, false, p.name); break; }
        Polity.SeedReceipt receipt = new Polity.SeedReceipt();
        receipt.seed = seedId;
        receipt.realm = realm.id;
        receipt.at = s.clock;
        receipt.fingerprint = Long.toHexString(seed.hashCode());
        s.seeds.put(seedId, receipt);
    }

    static String kingdomName(MinecraftServer server, String kingdom) {
        if (server == null) return kingdom;
        var view = McaKingdomsApi.get(server).getKingdom(net.minecraft.resources.ResourceLocation.parse(kingdom));
        return view.map(k -> Component.translatable(k.translationKey()).getString()).orElse(kingdom);
    }

    static Realm newRealm(RealmState s, UUID id, Origin origin, String name, String culture, UUID capital) {
        Realm r = s.realms.get(id);
        if (r != null) return r;
        r = new Realm();
        r.id = id;
        r.origin = origin;
        r.name = name == null ? "" : name;
        r.culture = culture;
        r.capital = capital;
        r.createdAt = s.clock;
        r.traits = Traits.seeded(id.getMostSignificantBits() ^ id.getLeastSignificantBits());
        var currency = CurrencyResolver.resolve().currency();
        s.currencies.putIfAbsent(currency.id, currency);
        r.currency = currency.id;
        s.realms.put(id, r);
        Conflict.Mind mind = new Conflict.Mind();
        mind.realm = id;
        mind.seed = id.getLeastSignificantBits();
        mind.nextThought = s.clock + RealmState.DAY / 2;
        s.minds.put(id, mind);
        return r;
    }

    /** The initial published ordinance, from the server's starting defaults, effective now (prospective by construction). */
    public static void publishDefaultOrdinance(RealmState s, Realm r) {
        if (!Fiscal.versions(s, r.id).isEmpty()) return;
        FiscalModel.Ordinance o = defaultOrdinance(r);
        Fiscal.publish(s, r.id, o, s.clock, "system:enrollment");
    }

    public static FiscalModel.Ordinance defaultOrdinance(Realm r) {
        FiscalModel.Ordinance o = new FiscalModel.Ordinance();
        o.preset = "mcakingdoms:balanced";
        o.purpose = "realm.mcakingdoms.ordinance.purpose.default";
        o.currency = r.currency;
        o.liable.addAll(List.of(FiscalModel.Basis.NPC_PRODUCTION, FiscalModel.Basis.NPC_TRADE, FiscalModel.Basis.RESIDENCE_DUE,
                FiscalModel.Basis.BUSINESS_RECEIPTS, FiscalModel.Basis.BUSINESS_LICENSE));
        o.productionLevyBp = RealmConfig.get(RealmConfig.PRODUCTION_LEVY_BP, 1000);
        o.tradeTaxBp = RealmConfig.get(RealmConfig.TRADE_TAX_BP, 500);
        o.businessTaxBp = RealmConfig.get(RealmConfig.BUSINESS_TAX_BP, 500);
        o.residenceDue = RealmConfig.get(RealmConfig.RESIDENCE_DUE, 1);
        o.businessLicense = RealmConfig.get(RealmConfig.BUSINESS_LICENSE, 0);
        o.personalPeriod = RealmConfig.get(RealmConfig.PERSONAL_PERIOD_DAYS, 24) * RealmState.DAY;
        o.enforcementInterval = o.personalPeriod;
        o.graceIntervals = RealmConfig.get(RealmConfig.GRACE_INTERVALS, 2);
        o.fineBp = RealmConfig.get(RealmConfig.FINE_BP, 500);
        o.fineCeilingBp = RealmConfig.get(RealmConfig.FINE_CEILING_BP, 2500);
        o.seizure = RealmConfig.get(RealmConfig.SEIZURE, true);
        o.arrest = RealmConfig.get(RealmConfig.ARREST, true);
        o.outlawry = RealmConfig.get(RealmConfig.OUTLAWRY, true);
        o.essentialReserveDays = RealmConfig.get(RealmConfig.ESSENTIAL_RESERVE_DAYS, 2);
        o.serviceShares.put("FOOD_RESERVE", 2_000L);
        o.serviceShares.put("MAINTENANCE", 2_000L);
        o.serviceShares.put("PUBLIC_WORKS", 2_500L);
        o.serviceShares.put("MILITARY", 1_500L);
        o.serviceShares.put("RELIEF", 2_000L);
        return o;
    }

    /** A new realm in a new world receives its finite founding treasury once (never on reload, never in upgraded worlds). */
    static void seedTreasury(RealmState s, Realm r) {
        long amount = RealmConfig.get(RealmConfig.NEW_WORLD_TREASURY_SEED, 16);
        if (amount <= 0 || !s.markApplied("seed-treasury|" + r.id)) return;
        s.cursors.put("seed-pending|" + r.id, amount);
        Economy.Store treasury = treasury(s, r.id).orElse(null);
        if (treasury != null) {
            TreasuryResolver.applyPendingSeedIfProven(s, r, treasury);
        }
    }

    static void ensureStores(RealmState s, SettlementView v, UUID realmId) {
        long anchor = v.anchor().asLong();
        String dim = v.dimension().location().toString();
        int slots = RealmConfig.get(RealmConfig.STORE_SLOTS, 54);
        storeFor(s, v.id(), realmId, Economy.StoreKind.GENERAL, dim, anchor, slots, v.displayName());
        storeFor(s, v.id(), realmId, Economy.StoreKind.GRANARY, dim, anchor, slots, v.displayName());
        TreasuryResolver.reconcileInTransaction(s, realmId, id -> id.equals(v.id()) ? Optional.of(v) : Optional.empty());
    }

    static Economy.Store storeFor(RealmState s, UUID settlement, UUID realm, Economy.StoreKind kind, String dim, long pos, int slots, String name) {
        UUID legacyId = RealmState.stableId("store", String.valueOf(settlement), kind.name(), "hall");
        Economy.Store store = s.stores.get(legacyId);
        if (store != null) {
            boolean matchesOwner = store.kind == kind && store.ownerKind == Economy.OwnerKind.REALM
                    && Objects.equals(realm, store.realm) && Objects.equals(realm, store.owner) && !store.closed;
            if (matchesOwner) return store;
        }
        UUID id = store == null
                ? legacyId
                : RealmState.stableId("store", String.valueOf(settlement), String.valueOf(realm), kind.name(), "hall");
        store = s.stores.get(id);
        if (store != null) {
            boolean matchesOwner = store.kind == kind && store.ownerKind == Economy.OwnerKind.REALM
                    && Objects.equals(realm, store.realm) && Objects.equals(realm, store.owner) && !store.closed;
            if (matchesOwner) return store;
            id = RealmState.stableId("store", String.valueOf(settlement), String.valueOf(realm), kind.name(), Long.toString(s.clock), UUID.randomUUID().toString());
        }
        store = new Economy.Store();
        store.id = id;
        store.kind = kind;
        store.ownerKind = Economy.OwnerKind.REALM;
        store.owner = realm;
        store.realm = realm;
        store.settlement = settlement;
        store.dimension = dim;
        store.pos = pos;
        store.slots = slots;
        store.name = name;
        store.createdAt = s.clock;
        store.anchorPresent = false;
        s.stores.put(id, store);
        return store;
    }

    public static void onSettlementRenamed(MinecraftServer server, UUID settlementId, String oldName, String newName) {
        if (server == null || !server.isSameThread() || settlementId == null || newName == null || newName.isBlank()) {
            return;
        }
        RealmStore store = store(server);
        if (!store.writable() || !needsSettlementRename(store.read(), settlementId, oldName, newName)) {
            return;
        }
        store.commitSoon(server, "rename", s -> syncSettlementRename(s, settlementId, oldName, newName));
    }

    private static boolean needsSettlementRename(RealmState s, UUID settlementId, String oldName, String newName) {
        for (Realm realm : s.realms.values()) {
            if (shouldRenameRealm(realm, settlementId, oldName, newName)) return true;
        }
        for (Economy.Store store : s.stores.values()) {
            if (shouldRenameStore(store, settlementId, oldName, newName)) return true;
        }
        return false;
    }

    public static boolean syncSettlementRename(RealmState s, UUID settlementId, String oldName, String newName) {
        if (s == null || settlementId == null || newName == null || newName.isBlank()) return false;
        boolean changed = false;
        for (Realm realm : s.realms.values()) {
            if (shouldRenameRealm(realm, settlementId, oldName, newName)) {
                realm.name = newName;
                changed = true;
            }
        }
        for (Economy.Store store : s.stores.values()) {
            if (shouldRenameStore(store, settlementId, oldName, newName)) {
                store.name = newName;
                changed = true;
            }
        }
        return changed;
    }

    private static boolean shouldRenameRealm(Realm realm, UUID settlementId, String oldName, String newName) {
        if (realm == null || realm.origin != Origin.NATIVE || newName.equals(realm.name)) return false;
        boolean matchesSeat = settlementId.equals(realm.capital)
                || (realm.settlements.size() == 1 && realm.settlements.contains(settlementId));
        if (!matchesSeat) return false;
        return oldName == null || oldName.isBlank() || realm.name.isBlank() || realm.name.equals(oldName);
    }

    private static boolean shouldRenameStore(Economy.Store store, UUID settlementId, String oldName, String newName) {
        if (store == null || !settlementId.equals(store.settlement) || newName.equals(store.name)) return false;
        if (store.kind == Economy.StoreKind.GENERAL || store.kind == Economy.StoreKind.GRANARY) {
            return true;
        }
        return store.kind == Economy.StoreKind.TREASURY
                && (store.name.isBlank() || (oldName != null && !oldName.isBlank() && store.name.equals(oldName)));
    }

    public static Optional<Economy.Store> treasury(RealmState s, UUID realm) {
        return TreasuryResolver.inspect(s, realm).validStore();
    }

    public static List<Economy.Store> settlementStores(RealmState s, UUID settlement) {
        List<Economy.Store> out = new ArrayList<>();
        for (var store : s.stores.values())
            if (settlement.equals(store.settlement) && store.ownerKind == Economy.OwnerKind.REALM && !store.closed) out.add(store);
        return out;
    }

    public static Optional<Economy.Store> settlementStore(RealmState s, UUID settlement, Economy.StoreKind kind) {
        for (var store : settlementStores(s, settlement)) if (store.kind == kind) return Optional.of(store);
        return Optional.empty();
    }

    // ---- queries ------------------------------------------------------------------------------------------------------

    public static Optional<Realm> realmOf(MinecraftServer server, UUID settlement) {
        if (settlement == null) return Optional.empty();
        RealmState s = state(server);
        UUID canonical = McaKingdomsApi.get(server).resolveSettlementId(settlement);
        return Optional.ofNullable(s.sovereignty.get(canonical)).map(s.realms::get);
    }

    public static Optional<SettlementView> settlementAt(ServerLevel level, BlockPos pos) {
        return McaKingdomsApi.get(level.getServer()).getSettlementAt(level, pos);
    }

    public static Optional<Realm> realmAt(ServerLevel level, BlockPos pos) {
        return settlementAt(level, pos).flatMap(v -> realmOf(level.getServer(), v.id()));
    }

    public static Optional<SettlementView> residence(ServerPlayer player) {
        return McaKingdomsApi.get(player.getServer()).getResidence(player);
    }

    public static Set<UUID> residenceRealms(ServerPlayer player) {
        Set<UUID> out = new LinkedHashSet<>();
        residence(player).flatMap(v -> realmOf(player.getServer(), v.id())).ifPresent(r -> out.add(r.id));
        return out;
    }

    /** Realms in which the player holds any active role at realm-wide or any enrolled settlement scope. */
    public static Set<UUID> officeRealms(MinecraftServer server, UUID player) {
        Set<UUID> out = new LinkedHashSet<>();
        for (Realm r : state(server).realms.values()) {
            if (r.status != Status.ACTIVE) continue;
            if (!playerRoles(server, r, player, null).isEmpty()
                    || r.settlements.stream().anyMatch(sid -> !playerRoles(server, r, player, sid).isEmpty())) {
                out.add(r.id);
            }
        }
        return out;
    }

    /** Realms in which the player holds any active role at the given settlement scope (or realm-wide when null). */
    public static Set<UUID> officeRealmsAt(MinecraftServer server, UUID player, UUID settlementScope) {
        Set<UUID> out = new LinkedHashSet<>();
        for (Realm r : state(server).realms.values()) {
            if (r.status == Status.ACTIVE && !playerRoles(server, r, player, settlementScope).isEmpty()) out.add(r.id);
        }
        return out;
    }

    /** Realms the player serves under an accepted, active service contract (jobs, missions or army service). */
    public static Set<UUID> serviceRealms(MinecraftServer server, UUID player) {
        Set<UUID> out = new LinkedHashSet<>();
        RealmState s = state(server);
        for (var job : s.jobs.values()) if (player.equals(job.player) && job.status == Society.JobStatus.ACCEPTED && job.realm != null) out.add(job.realm);
        for (var m : s.missions.values())
            if (m.operatives.contains(player) && m.sponsor != null && m.stage.ordinal() < Conflict.MissionStage.RESOLVED.ordinal()) out.add(m.sponsor);
        return out;
    }

    private static final Set<Power> LOCAL_SCOPED_POWERS = EnumSet.of(
            Power.STORE_MANAGE, Power.TRADE, Power.BUILD, Power.ASSESS, Power.COLLECT, Power.SPEND_RELIEF);

    public static UUID canonicalId(MinecraftServer server, UUID id) {
        if (id == null || server == null) return id;
        try { return McaKingdomsApi.get(server).resolveSettlementId(id); } catch (RuntimeException unavailable) { return id; }
    }

    private static long serverGameTime(MinecraftServer server) {
        try { return server != null && server.overworld() != null ? server.overworld().getGameTime() : 0L; }
        catch (RuntimeException unavailable) { return 0L; }
    }

    private static boolean externalLocalRefused(MinecraftServer server, UUID settlementId) {
        if (server == null || settlementId == null) return false;
        try { return TownsteadAuthority.localRefusal(server, canonicalId(server, settlementId)).isPresent(); }
        catch (RuntimeException unavailable) { return false; }
    }

    /** Reconciles legacy realms when a government activates, changes capital seat, or expires a transition. */
    public static void reconcilePolitics(MinecraftServer server, String kingdomFilter) {
        if (server == null || (!RealmStore.existsOnDisk(server) && !RealmConfig.enabled())) return;
        RealmStore store;
        try { store = store(server); } catch (RuntimeException unavailable) { return; }
        if (!store.writable()) return;
        var polOpt = politics(server);
        if (polOpt.isEmpty()) return;
        PoliticalService pol = polOpt.get();
        var api = McaKingdomsApi.get(server);
        RealmState current = store.read();
        boolean anyWork = false;
        for (var entry : current.legacyRealms.entrySet()) {
            String kingdom = entry.getKey();
            if (kingdomFilter != null && !kingdomFilter.equals(kingdom)) continue;
            if (current.realms.containsKey(entry.getValue())) { anyWork = true; break; }
        }
        if (!anyWork) return;
        store.commit(server, "reconcile-politics", st -> {
            for (var entry : st.legacyRealms.entrySet()) {
                String kingdom = entry.getKey();
                if (kingdomFilter != null && !kingdomFilter.equals(kingdom)) continue;
                Realm realm = st.realms.get(entry.getValue());
                if (realm == null) continue;
                Politics.Government g = pol.government(kingdom).orElse(null);
                if (g == null || g.state() == Politics.State.DORMANT || !pol.isProfileAvailable(g.profileId())) continue;
                if (g.capital() != null) {
                    UUID newCapital = api.resolveSettlementId(g.capital());
                    var capView = api.getSettlement(newCapital);
                    if (realm.settlements.contains(newCapital) || capView.map(v -> kingdom.equals(v.kingdomId().toString())).orElse(false)) {
                        realm.capital = newCapital;
                    }
                }
                TreasuryResolver.reconcileInTransaction(st, realm.id, api::getSettlement);
            }
            return null;
        });
    }

    /** The roles {@code person} holds at realm-wide scope (both player and NPC holders). */
    public static Set<Role> roles(MinecraftServer server, Realm realm, UUID person) {
        return roles(server, realm, person, null);
    }

    /** Effective roles at {@code settlementScope} (or realm-wide when {@code null}), for either player or NPC holders. */
    public static Set<Role> roles(MinecraftServer server, Realm realm, UUID person, UUID settlementScope) {
        return roles(politics(server).orElse(null), serverGameTime(server), realm, person, settlementScope,
                id -> canonicalId(server, id), id -> externalLocalRefused(server, id), false);
    }

    /** Effective roles for a {@code ServerPlayer} actor at {@code settlementScope}, rejecting NPC holders or dormant/out-of-scope offices. */
    public static Set<Role> playerRoles(MinecraftServer server, Realm realm, UUID playerUuid, UUID settlementScope) {
        return roles(politics(server).orElse(null), serverGameTime(server), realm, playerUuid, settlementScope,
                id -> canonicalId(server, id), id -> externalLocalRefused(server, id), true);
    }

    public static Set<Role> roles(PoliticalService politics, long gameTime, Realm realm, UUID person, UUID settlementScope,
                                    Function<UUID, UUID> canonicalResolver, Predicate<UUID> externalLocalRefusal, boolean requirePlayerKind) {
        if (realm == null || person == null || realm.status != Status.ACTIVE) return Set.of();
        if (realm.origin == Origin.LIVING_VILLAGES) return Set.of();
        if (realm.origin == Origin.LEGACY_KINGDOM) {
            if (politics == null || realm.legacyKingdom == null || realm.legacyKingdom.isBlank()) return Set.of();
            Politics.Government g = politics.government(realm.legacyKingdom).orElse(null);
            if (g == null || g.state() == Politics.State.DORMANT || !politics.isProfileAvailable(g.profileId())) return Set.of();
            UUID queryScope = settlementScope == null ? null : canonicalResolver.apply(settlementScope);
            Set<Role> out = EnumSet.noneOf(Role.class);
            for (Politics.Office office : g.offices().values()) {
                if (office.holder() == null || !person.equals(office.holder().id())) continue;
                if (requirePlayerKind && office.holder().kind() != Politics.Kind.PLAYER) continue;
                if (office.definitionId() == null || !politics.isProfileAvailable(office.definitionId())) continue;
                if (office.settlement() != null) {
                    if (queryScope == null) continue;
                    UUID officeScope = canonicalResolver.apply(office.settlement());
                    if (!queryScope.equals(officeScope)) continue;
                    if (externalLocalRefusal.test(queryScope)) continue;
                }
                Role role = Authority.legacyRole(office.definitionId());
                if (role != null) out.add(role);
            }
            politics.regency(realm.legacyKingdom).ifPresent(reg -> {
                if (reg.active() && gameTime < reg.expiresAt() && reg.regent() != null && person.equals(reg.regent().id())
                        && (!requirePlayerKind || reg.regent().kind() == Politics.Kind.PLAYER)) {
                    out.add(Role.REGENT);
                }
            });
            return out;
        }
        Set<Role> nativeRoles = Authority.courtRoles(realm, person);
        if (!requirePlayerKind) return nativeRoles;
        Set<Role> verified = EnumSet.noneOf(Role.class);
        if (realm.court.ruler != null && realm.court.ruler.player && person.equals(realm.court.ruler.id)) verified.add(Role.RULER);
        if (realm.court.regent != null && realm.court.regent.player && person.equals(realm.court.regent.id)) verified.add(Role.REGENT);
        for (var e : realm.court.officials.entrySet()) {
            if (e.getValue() != null && e.getValue().player && person.equals(e.getValue().id)) verified.add(e.getKey());
        }
        return verified;
    }

    public static Set<Power> powers(MinecraftServer server, Realm realm, UUID person) {
        return powers(server, realm, person, null, false);
    }

    public static Set<Power> powers(MinecraftServer server, Realm realm, UUID person, UUID settlementScope, boolean requirePlayerKind) {
        return powers(politics(server).orElse(null), serverGameTime(server), realm, person, settlementScope,
                id -> canonicalId(server, id), id -> externalLocalRefused(server, id), requirePlayerKind);
    }

    public static Set<Power> powers(PoliticalService politics, long gameTime, Realm realm, UUID person, UUID settlementScope,
                                      Function<UUID, UUID> canonicalResolver, Predicate<UUID> externalLocalRefusal, boolean requirePlayerKind) {
        Set<Role> realmWideRoles = roles(politics, gameTime, realm, person, null, canonicalResolver, externalLocalRefusal, requirePlayerKind);
        Set<Power> out = Authority.powersOf(realmWideRoles);
        if (settlementScope != null && realm != null && realm.origin == Origin.LEGACY_KINGDOM) {
            Set<Role> scopedRoles = roles(politics, gameTime, realm, person, settlementScope, canonicalResolver, externalLocalRefusal, requirePlayerKind);
            for (Role role : scopedRoles) {
                if (realmWideRoles.contains(role)) continue;
                for (Power p : Authority.powers(role)) {
                    if (LOCAL_SCOPED_POWERS.contains(p)) out.add(p);
                }
            }
        }
        return out;
    }

    public static boolean can(MinecraftServer server, UUID realm, UUID person, Power power) {
        return canAt(server, realm, null, person, power);
    }

    public static boolean canAt(MinecraftServer server, UUID realm, UUID settlementScope, UUID person, Power power) {
        if (realm == null || person == null || power == null) return false;
        Realm r = state(server).realms.get(realm);
        return r != null && r.status == Status.ACTIVE && powers(server, r, person, settlementScope, true).contains(power);
    }

    public static void require(MinecraftServer server, UUID realm, ServerPlayer player, Power power) {
        requireAt(server, realm, null, player, power);
    }

    public static void requireAt(MinecraftServer server, UUID realm, UUID settlementScope, ServerPlayer player, Power power) {
        if (player == null || !canAt(server, realm, settlementScope, player.getUUID(), power))
            throw new Stores.Refusal("realm.mcakingdoms.refusal.power", "You do not hold an office of this realm that may do this (%s).", power.name().toLowerCase(Locale.ROOT).replace('_', ' '));
    }

    /** The ruler as the realm's one authority records it (active non-dormant leader for legacy realms, court ruler otherwise). */
    public static Optional<PersonRef> ruler(MinecraftServer server, Realm realm) {
        if (realm == null || realm.status != Status.ACTIVE) return Optional.empty();
        if (realm.origin == Origin.LEGACY_KINGDOM) {
            var polOpt = politics(server);
            if (polOpt.isEmpty() || realm.legacyKingdom == null || realm.legacyKingdom.isBlank()) return Optional.empty();
            PoliticalService pol = polOpt.get();
            return pol.government(realm.legacyKingdom)
                    .filter(g -> g.state() == Politics.State.ACTIVE && pol.isProfileAvailable(g.profileId()))
                    .flatMap(g -> Optional.ofNullable(g.offices().get("mcakingdoms:leader")))
                    .filter(o -> o.holder() != null && o.settlement() == null && pol.isProfileAvailable(o.definitionId()))
                    .map(o -> new PersonRef(o.holder().id(), o.holder().kind() == Politics.Kind.PLAYER, personName(server, o.holder().id())));
        }
        return Optional.ofNullable(realm.court.ruler);
    }

    /** Whether the realm's ruler is an NPC, so its own planner governs (a player ruler decides through tasks). */
    public static boolean npcRuled(MinecraftServer server, Realm realm) {
        return ruler(server, realm).map(r -> !r.player).orElse(false);
    }

    public static String personName(MinecraftServer server, UUID id) {
        if (id == null) return "";
        var online = server.getPlayerList().getPlayer(id);
        if (online != null) return online.getGameProfile().getName();
        var person = state(server).people.get(id);
        if (person != null && !person.name.isEmpty()) return person.name;
        var profile = server.getProfileCache() == null ? Optional.<com.mojang.authlib.GameProfile>empty() : server.getProfileCache().get(id);
        if (profile.isPresent()) return profile.get().getName();
        return dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.name(server, id).orElse("?");
    }

    /** A person's name from the realm records alone (no server lookups), for records written inside commits. */
    public static String personNameFromState(RealmState s, UUID id) {
        if (id == null) return "";
        var p = s.people.get(id);
        if (p != null && !p.name.isEmpty()) return p.name;
        for (var t : s.taxpayers.values()) if (id.equals(t.player) && !t.playerName.isEmpty()) return t.playerName;
        return id.toString().substring(0, 8);
    }

    public static Component realmName(RealmState s, UUID realm) {
        var r = s.realms.get(realm);
        return Component.literal(r == null ? "?" : r.name);
    }

    // ---- native courts and succession ---------------------------------------------------------------------------------

    /**
     * Keeps a native realm's court lawful: a dead ruler is succeeded under its law (adult child, then spouse, then the
     * senior official, then the most senior resident); a captive ruler keeps the crown while a regent acts; empty roles
     * are filled by the ruler from adult residents. Never invents people and never deletes anyone.
     */
    public static void maintainCourt(MinecraftServer server, RealmState s, Realm realm) {
        if (realm.origin == Origin.LEGACY_KINGDOM || realm.origin == Origin.LIVING_VILLAGES || realm.status != Status.ACTIVE) return;
        Court court = realm.court;
        PersonRef ruler = court.ruler;
        if (ruler != null && deceased(server, s, ruler.id)) {
            PersonRef heir = heir(server, s, realm, ruler.id);
            s.news(realm.id, "realm.mcakingdoms.news.ruler_died", Conflict.Visibility.PUBLIC, "death|" + ruler.id, ruler.name, realm.name);
            court.officials.values().removeIf(p -> p != null && p.id.equals(heir == null ? null : heir.id));
            court.ruler = heir;
            court.regent = null;
            court.successions++;
            court.rulerSince = s.clock;
            if (heir == null) court.vacantSince = s.clock;
            else s.news(realm.id, "realm.mcakingdoms.news.succession", Conflict.Visibility.PUBLIC, "succ|" + heir.id, heir.name, realm.name);
            realm.legitimacy = Math.max(20, realm.legitimacy - (heir == null ? 20 : 5));
            ruler = heir;
        }
        if (ruler == null) {
            PersonRef chosen = senior(s, realm, Set.of());
            if (chosen != null) {
                court.ruler = chosen;
                court.vacantSince = -1;
                court.rulerSince = s.clock;
                court.officials.values().removeIf(p -> p != null && p.id.equals(chosen.id));
                s.news(realm.id, "realm.mcakingdoms.news.ruler_chosen", Conflict.Visibility.PUBLIC, "chosen|" + chosen.id, chosen.name, realm.name);
            }
            return;
        }
        boolean captive = s.custody.values().stream().anyMatch(c -> c.person.equals(court.ruler.id) && active(c));
        if (captive && court.regent == null) {
            PersonRef regent = heir(server, s, realm, court.ruler.id);
            court.regent = regent;
            if (regent != null) s.news(realm.id, "realm.mcakingdoms.news.regency", Conflict.Visibility.PUBLIC, "regent|" + regent.id + "|" + s.day(), regent.name, court.ruler.name);
        } else if (!captive && court.regent != null) {
            court.regent = null;
        }
        // Expire overdue court offers, dismissal holds, and unanswered petitions cleanly.
        for (Polity.CourtOffer offer : s.courtOffers.values()) {
            if (offer.open() && realm.id.equals(offer.realm) && s.clock >= offer.expiresAt) {
                offer.status = "EXPIRED";
                offer.revision = s.revision;
            }
        }
        court.dismissalHolds.entrySet().removeIf(e -> e.getValue() == null || s.clock >= e.getValue());
        court.recentlyDismissedUntil.entrySet().removeIf(e -> e.getValue() == null || s.clock >= e.getValue());
        for (Conflict.Petition p : s.petitions.values()) {
            if (p.status == Conflict.PetitionStatus.OPEN && realm.id.equals(p.realm) && p.expiresAt > 0 && s.clock >= p.expiresAt) {
                p.status = Conflict.PetitionStatus.WITHDRAWN;
                p.reason = "realm.mcakingdoms.petition.expired";
                p.decideAt = s.clock;
            }
        }
        // Reset per-seat daily spend only when the simulation day advances (never on holder replacement).
        long today = s.day();
        if (court.seatSpentDay != today) {
            court.seatDailySpent.clear();
            court.seatSpentDay = today;
        }
        // Only confirmed dead NPC officials vacate their posts; never treat unloaded NPCs or disconnected players as dead.
        List<Role> deceasedRoles = new ArrayList<>();
        for (var entry : court.officials.entrySet()) {
            if (entry.getValue() == null || (!entry.getValue().player && deceased(server, s, entry.getValue().id))) {
                deceasedRoles.add(entry.getKey());
            }
        }
        for (Role dr : deceasedRoles) {
            court.officials.remove(dr);
            bumpSeatGeneration(court, dr);
            invalidateCourtOffers(s, realm.id, dr, null);
        }
        Set<UUID> used = new HashSet<>();
        used.add(court.ruler.id);
        court.officials.values().forEach(p -> used.add(p.id));
        // Exclude recently dismissed NPCs from immediate automatic re-hiring.
        used.addAll(court.recentlyDismissedUntil.keySet());
        for (Role role : List.of(Role.STEWARD, Role.COLLECTOR, Role.MARSHAL, Role.QUARTERMASTER, Role.MAGISTRATE, Role.MASTER_BUILDER, Role.ENVOY, Role.SPYMASTER, Role.WARDEN)) {
            if (court.officials.containsKey(role)) continue;
            // Respect pending offers and explicit post-dismissal hiring holds (0.6.0 §3.5, A07).
            if (hasOpenOfferForRole(s, realm.id, role)) continue;
            if (court.dismissalHolds.containsKey(role)) continue;
            PersonRef pick = senior(s, realm, used);
            if (pick == null) break;
            court.officials.put(role, pick);
            bumpSeatGeneration(court, role);
            used.add(pick.id);
        }
    }

    public static final long COURT_OFFER_EXPIRY = 3 * RealmState.DAY;
    public static final long DISMISSAL_HOLD_TICKS = 3 * RealmState.DAY;

    public static long seatGeneration(Court court, Role role) {
        return court == null || role == null ? 1L : court.seatGenerations.getOrDefault(role, 1L);
    }

    static long bumpSeatGeneration(Court court, Role role) {
        long next = seatGeneration(court, role) + 1L;
        court.seatGenerations.put(role, next);
        return next;
    }

    public static boolean hasOpenOfferForRole(RealmState s, UUID realmId, Role role) {
        return s.courtOffers.values().stream()
                .anyMatch(o -> o.open() && s.clock < o.expiresAt && realmId.equals(o.realm) && role == o.role);
    }

    static void invalidateCourtOffers(RealmState s, UUID realmId, Role role, UUID keepId) {
        for (Polity.CourtOffer o : s.courtOffers.values()) {
            if (!o.open() || !realmId.equals(o.realm) || o.role != role) continue;
            if (keepId != null && keepId.equals(o.id)) continue;
            o.status = "INVALIDATED";
            o.revision = s.revision;
        }
    }

    public static boolean isRulerIncapacitated(RealmState s, Realm realm) {
        if (realm == null || realm.court == null || realm.court.ruler == null) return false;
        return s.custody.values().stream().anyMatch(c -> realm.court.ruler.id.equals(c.person) && active(c));
    }

    private static String courtTermsFingerprint(Realm realm, Role role) {
        Authority.RoleTerms terms = Authority.table().get(role);
        return dev.otectus.mcakingdoms.politics.GovernmentService.hash(
                realm.id + "|" + role + "|" + (terms == null ? "" : terms.powers() + "|" + terms.dailyLimit()));
    }

    /**
     * Atomically appoints or replaces an ordinary native court role (all 11 roles including {@code TREASURER} and
     * {@code CLERK}), or issues a durable private offer for another player or third-party NPC nomination (0.6.0 §3.5, §4.2).
     * Never writes a shadow court for {@code LEGACY_KINGDOM} realms and preserves per-seat daily spending across swaps.
     */
    public static String appointOrReplaceOfficial(ServerPlayer actor, UUID operationId, UUID realmId, Role role,
                                                  PersonRef expectedIncumbent, PersonRef incoming, long expectedSeatGen,
                                                  boolean inPersonConfirmed, String note) {
        MinecraftServer server = actor.getServer();
        String opKey = "court-staff:" + operationId;
        return store(server).commit(server, "court-staffing", s -> {
            if (s.wasApplied(opKey)) return "already_applied";
            Realm realm = s.realms.get(realmId);
            if (realm == null || realm.status != Status.ACTIVE)
                throw new Stores.Refusal("realm.mcakingdoms.view.no_realm", "No active realm governs this place.");
            if (realm.origin == Origin.LEGACY_KINGDOM)
                throw new Stores.Refusal("realm.mcakingdoms.court.use_charter", "This realm is governed by a charter government; appoint through its charter council.");
            if (realm.origin == Origin.LIVING_VILLAGES)
                throw new Stores.Refusal("realm.mcakingdoms.court.external_owner", "This realm's court is owned by Living Villages.");
            if (role == null || !role.isOrdinary())
                throw new Stores.Refusal("realm.mcakingdoms.court.crown_protected", "Ruler and regent seats cannot be changed through an ordinary appointment.");
            require(server, realm.id, actor, Power.APPOINT);
            // If the ruler is incapacitated in custody, only an acting regent with APPOINT may staff the court.
            if (isRulerIncapacitated(s, realm) && realm.court.ruler != null && realm.court.ruler.id.equals(actor.getUUID())) {
                throw new Stores.Refusal("realm.mcakingdoms.court.ruler_incapacitated", "An incapacitated ruler cannot appoint officials while in custody.");
            }
            if (incoming == null || incoming.id == null)
                throw new Stores.Refusal("realm.mcakingdoms.court.candidate_required", "Choose a candidate.");
            PersonRef current = realm.court.officials.get(role);
            if (expectedIncumbent == null && current != null)
                throw new Stores.Refusal("realm.mcakingdoms.court.seat_occupied", "That court post is occupied; use replacement instead.");
            if (expectedIncumbent != null && (current == null || !current.id.equals(expectedIncumbent.id)))
                throw new Stores.Refusal("realm.mcakingdoms.court.incumbent_changed", "The holder of that court post changed since you reviewed it.");
            if (current != null && current.id.equals(incoming.id))
                throw new Stores.Refusal("realm.mcakingdoms.court.same_holder", "That person already holds this post.");
            long curGen = seatGeneration(realm.court, role);
            if (expectedSeatGen > 0 && expectedSeatGen != curGen)
                throw new Stores.Refusal("realm.mcakingdoms.court.seat_changed", "That court post changed since you reviewed it.");
            // Verify candidate eligibility, custody, and 1-ordinary-post native cap (excluding acting regency).
            if (s.custody.values().stream().anyMatch(c -> incoming.id.equals(c.person) && active(c)))
                throw new Stores.Refusal("realm.mcakingdoms.court.candidate_custody", "That candidate is currently in custody.");
            if (!incoming.player) {
                var p = s.people.get(incoming.id);
                if (p == null || !p.adult || p.status == Society.PersonStatus.DECEASED || !realm.settlements.contains(p.settlement)) {
                    throw new Stores.Refusal("realm.mcakingdoms.court.candidate_ineligible", "That villager must be an eligible adult resident of this realm.");
                }
            } else if (JusticeService.outlaw(s, incoming.id, realm.id)) {
                throw new Stores.Refusal("realm.mcakingdoms.court.candidate_outlaw", "An outlaw cannot be appointed to the court.");
            }
            long heldOrdinary = realm.court.officials.entrySet().stream()
                    .filter(e -> e.getKey() != role && e.getKey().isOrdinary() && e.getValue() != null && incoming.id.equals(e.getValue().id))
                    .count();
            if (heldOrdinary >= 1) {
                throw new Stores.Refusal("realm.mcakingdoms.court.office_limit", "Native court officials may hold one ordinary post at a time.");
            }

            boolean directCommit = (incoming.player && incoming.id.equals(actor.getUUID()))
                    || (!incoming.player && inPersonConfirmed);
            if (directCommit) {
                realm.court.officials.put(role, incoming.copy());
                realm.court.dismissalHolds.remove(role);
                realm.court.recentlyDismissedUntil.remove(incoming.id);
                bumpSeatGeneration(realm.court, role);
                invalidateCourtOffers(s, realm.id, role, null);
                s.markApplied(opKey);
                if (current != null) {
                    s.news(realm.id, "realm.mcakingdoms.news.official_replaced", Conflict.Visibility.PUBLIC,
                            "rep|" + realm.id + "|" + role + "|" + curGen, incoming.name, current.name, role.name().toLowerCase(Locale.ROOT), realm.name);
                    return "replaced:" + role.name().toLowerCase(Locale.ROOT);
                }
                s.news(realm.id, "realm.mcakingdoms.news.official_appointed", Conflict.Visibility.PUBLIC,
                        "app|" + realm.id + "|" + role + "|" + curGen, incoming.name, role.name().toLowerCase(Locale.ROOT), realm.name);
                return "appointed:" + role.name().toLowerCase(Locale.ROOT);
            }
            if (!dev.otectus.mcakingdoms.config.McaKingdomsConfig.APPOINTMENT_OFFERS.get())
                throw new Stores.Refusal("politics.mcakingdoms.refusal.offers_disabled", "Creating new appointment offers is disabled on this server.");
            if (hasOpenOfferForRole(s, realm.id, role))
                throw new Stores.Refusal("realm.mcakingdoms.court.offer_pending", "An offer for this court post is already pending; withdraw it first.");
            if (s.courtOffers.size() >= 1_024)
                throw new Stores.Refusal("realm.mcakingdoms.court.offers_full", "Too many court offers are recorded.");
            Polity.CourtOffer offer = new Polity.CourtOffer();
            offer.id = UUID.randomUUID();
            offer.realm = realm.id;
            offer.role = role;
            offer.kind = !incoming.player ? "NOMINATION" : (current != null ? "REPLACEMENT" : "APPOINTMENT");
            offer.expectedIncumbent = current == null ? null : current.copy();
            offer.seatGeneration = curGen;
            offer.issuer = actor.getUUID();
            offer.candidate = incoming.copy();
            offer.termsFingerprint = courtTermsFingerprint(realm, role);
            offer.authorityFingerprint = dev.otectus.mcakingdoms.politics.GovernmentService.hash(actor.getUUID() + "|" + realm.id + "|" + role);
            offer.createdAt = s.clock;
            offer.expiresAt = s.clock + COURT_OFFER_EXPIRY;
            offer.status = "PENDING";
            offer.note = note == null ? "" : (note.length() > 256 ? note.substring(0, 256) : note);
            offer.revision = s.revision;
            s.courtOffers.put(offer.id, offer);
            s.markApplied(opKey);
            return "offer:" + offer.id;
        });
    }

    public static void dismissOfficial(ServerPlayer actor, UUID operationId, UUID realmId, Role role) {
        MinecraftServer server = actor.getServer();
        String opKey = "court-dismiss:" + operationId;
        store(server).commit(server, "court-dismiss", s -> {
            if (s.wasApplied(opKey)) return null;
            Realm realm = s.realms.get(realmId);
            if (realm == null || realm.status != Status.ACTIVE || realm.origin == Origin.LEGACY_KINGDOM || realm.origin == Origin.LIVING_VILLAGES)
                throw new Stores.Refusal("realm.mcakingdoms.court.use_charter", "Cannot dismiss through the native court here.");
            if (role == null || !role.isOrdinary())
                throw new Stores.Refusal("realm.mcakingdoms.court.crown_protected", "Ruler and regent seats cannot be dismissed here.");
            require(server, realm.id, actor, Power.APPOINT);
            PersonRef removed = realm.court.officials.remove(role);
            if (removed == null)
                throw new Stores.Refusal("realm.mcakingdoms.court.seat_vacant", "That court post is already vacant.");
            bumpSeatGeneration(realm.court, role);
            invalidateCourtOffers(s, realm.id, role, null);
            realm.court.dismissalHolds.put(role, s.clock + DISMISSAL_HOLD_TICKS);
            if (!removed.player) realm.court.recentlyDismissedUntil.put(removed.id, s.clock + DISMISSAL_HOLD_TICKS);
            s.markApplied(opKey);
            return null;
        });
    }

    public static void resignOfficial(ServerPlayer actor, UUID operationId, UUID realmId, Role role) {
        MinecraftServer server = actor.getServer();
        String opKey = "court-resign:" + operationId;
        store(server).commit(server, "court-resign", s -> {
            if (s.wasApplied(opKey)) return null;
            Realm realm = s.realms.get(realmId);
            if (realm == null || realm.status != Status.ACTIVE || realm.origin == Origin.LEGACY_KINGDOM)
                throw new Stores.Refusal("realm.mcakingdoms.court.use_charter", "Cannot resign through the native court here.");
            if (role == null || !role.isOrdinary())
                throw new Stores.Refusal("realm.mcakingdoms.court.crown_protected", "Use abdication for the ruler seat.");
            PersonRef held = realm.court.officials.get(role);
            if (held == null || !held.player || !held.id.equals(actor.getUUID()))
                throw new Stores.Refusal("realm.mcakingdoms.court.not_holder", "You do not hold that court post.");
            realm.court.officials.remove(role);
            bumpSeatGeneration(realm.court, role);
            invalidateCourtOffers(s, realm.id, role, null);
            s.markApplied(opKey);
            return null;
        });
    }

    public static String answerCourtOffer(ServerPlayer responder, UUID operationId, UUID offerId, boolean accept) {
        MinecraftServer server = responder.getServer();
        String opKey = "court-offer-answer:" + operationId;
        return store(server).commit(server, "court-offer-answer", s -> {
            if (s.wasApplied(opKey)) return "already_applied";
            Polity.CourtOffer offer = s.courtOffers.get(offerId);
            if (offer == null || !offer.open())
                throw new Stores.Refusal("realm.mcakingdoms.court.offer_closed", "That court offer is no longer open.");
            if (s.clock >= offer.expiresAt) {
                offer.status = "EXPIRED";
                throw new Stores.Refusal("realm.mcakingdoms.court.offer_expired", "That court offer has expired.");
            }
            if (!offer.candidate.player || !offer.candidate.id.equals(responder.getUUID()))
                throw new Stores.Refusal("realm.mcakingdoms.court.offer_not_yours", "Only the invited player can answer this offer.");
            if (!accept) {
                offer.status = "DECLINED";
                offer.revision = s.revision;
                s.markApplied(opKey);
                return "declined";
            }
            Realm realm = s.realms.get(offer.realm);
            if (realm == null || realm.status != Status.ACTIVE || realm.origin == Origin.LEGACY_KINGDOM) {
                offer.status = "INVALIDATED";
                throw new Stores.Refusal("realm.mcakingdoms.court.offer_changed", "The realm changed; a fresh offer is needed.");
            }
            long curGen = seatGeneration(realm.court, offer.role);
            PersonRef current = realm.court.officials.get(offer.role);
            boolean incumbentMatch = (offer.expectedIncumbent == null && current == null)
                    || (offer.expectedIncumbent != null && current != null && offer.expectedIncumbent.id.equals(current.id));
            if (curGen != offer.seatGeneration || !incumbentMatch || !courtTermsFingerprint(realm, offer.role).equals(offer.termsFingerprint)) {
                offer.status = "INVALIDATED";
                throw new Stores.Refusal("realm.mcakingdoms.court.offer_changed", "That court post changed while your offer was waiting; request a fresh offer.");
            }
            // Verify issuer authority from persisted court records (works with issuer offline!).
            Set<Power> issuerPowers = Authority.powersOf(Authority.courtRoles(realm, offer.issuer));
            if (!issuerPowers.contains(Power.APPOINT) || (isRulerIncapacitated(s, realm) && realm.court.ruler != null && realm.court.ruler.id.equals(offer.issuer))) {
                offer.status = "INVALIDATED";
                throw new Stores.Refusal("realm.mcakingdoms.court.issuer_lost_authority", "The issuer no longer has authority to appoint.");
            }
            if (JusticeService.outlaw(s, responder.getUUID(), realm.id))
                throw new Stores.Refusal("realm.mcakingdoms.court.candidate_outlaw", "An outlaw cannot take a court seat.");
            long heldOrdinary = realm.court.officials.entrySet().stream()
                    .filter(e -> e.getKey() != offer.role && e.getKey().isOrdinary() && e.getValue() != null && responder.getUUID().equals(e.getValue().id))
                    .count();
            if (heldOrdinary >= 1)
                throw new Stores.Refusal("realm.mcakingdoms.court.office_limit", "You already hold an ordinary post in this court.");
            realm.court.officials.put(offer.role, new PersonRef(responder.getUUID(), true, responder.getGameProfile().getName()));
            realm.court.dismissalHolds.remove(offer.role);
            bumpSeatGeneration(realm.court, offer.role);
            offer.status = "ACCEPTED";
            offer.revision = s.revision;
            invalidateCourtOffers(s, realm.id, offer.role, offer.id);
            s.markApplied(opKey);
            return "accepted:" + offer.role.name().toLowerCase(Locale.ROOT);
        });
    }

    public static void withdrawCourtOffer(ServerPlayer actor, UUID operationId, UUID offerId) {
        MinecraftServer server = actor.getServer();
        String opKey = "court-offer-withdraw:" + operationId;
        store(server).commit(server, "court-offer-withdraw", s -> {
            if (s.wasApplied(opKey)) return null;
            Polity.CourtOffer offer = s.courtOffers.get(offerId);
            if (offer == null || !offer.open())
                throw new Stores.Refusal("realm.mcakingdoms.court.offer_closed", "That court offer is no longer open.");
            Realm realm = s.realms.get(offer.realm);
            if (!offer.issuer.equals(actor.getUUID()) && (realm == null || !can(server, realm.id, actor.getUUID(), Power.APPOINT)))
                throw new Stores.Refusal("realm.mcakingdoms.refusal.power", "You do not have authority to withdraw this offer.");
            offer.status = "WITHDRAWN";
            offer.revision = s.revision;
            s.markApplied(opKey);
            return null;
        });
    }

    public static void releaseStaffingHold(ServerPlayer actor, UUID operationId, UUID realmId, Role role) {
        MinecraftServer server = actor.getServer();
        String opKey = "court-release-hold:" + operationId;
        store(server).commit(server, "court-release-hold", s -> {
            if (s.wasApplied(opKey)) return null;
            Realm realm = s.realms.get(realmId);
            if (realm == null || realm.status != Status.ACTIVE || realm.origin == Origin.LEGACY_KINGDOM)
                throw new Stores.Refusal("realm.mcakingdoms.view.no_realm", "No native realm here.");
            require(server, realm.id, actor, Power.APPOINT);
            if (role == null) realm.court.dismissalHolds.clear();
            else realm.court.dismissalHolds.remove(role);
            s.markApplied(opKey);
            return null;
        });
    }

    public static boolean active(Justice.Custody c) {
        return c.status == Justice.CustodyStatus.DETAINED || c.status == Justice.CustodyStatus.TRANSPORT || c.status == Justice.CustodyStatus.ESCORTED;
    }

    static boolean deceased(MinecraftServer server, RealmState s, UUID person) {
        var known = s.people.get(person);
        if (known != null && known.status == Society.PersonStatus.DECEASED) return true;
        return dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.record(server, person).map(r -> r.deceased()).orElse(false);
    }

    static PersonRef heir(MinecraftServer server, RealmState s, Realm realm, UUID ruler) {
        var family = dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.record(server, ruler);
        if (realm.court.succession.equals("family") && family.isPresent()) {
            List<UUID> children = new ArrayList<>(family.get().children());
            children.sort(Comparator.naturalOrder());
            for (UUID child : children) {
                var p = s.people.get(child);
                if (p != null && p.adult && p.status != Society.PersonStatus.DECEASED && realm.settlements.contains(p.settlement)) return new PersonRef(child, false, p.name);
            }
            UUID partner = family.get().partner();
            if (partner != null) {
                var p = s.people.get(partner);
                if (p != null && p.status != Society.PersonStatus.DECEASED && realm.settlements.contains(p.settlement)) return new PersonRef(partner, false, p.name);
            }
        }
        for (Role role : List.of(Role.STEWARD, Role.MARSHAL, Role.MAGISTRATE, Role.QUARTERMASTER)) {
            PersonRef official = realm.court.officials.get(role);
            if (official != null && !official.player && !deceased(server, s, official.id)) return official.copy();
        }
        return senior(s, realm, Set.of(ruler));
    }

    /** The longest-known adult resident of the realm who is free (not captive, travelling or deceased), deterministic. */
    static PersonRef senior(RealmState s, Realm realm, Set<UUID> excluded) {
        Society.Person best = null;
        for (Society.Person p : s.people.values()) {
            if (!p.adult || excluded.contains(p.id) || !realm.settlements.contains(p.settlement)) continue;
            if (p.status != Society.PersonStatus.RESIDENT && p.status != Society.PersonStatus.SOLDIER) continue;
            if (best == null || p.bornAt < best.bornAt || (p.bornAt == best.bornAt && p.id.compareTo(best.id) < 0)) best = p;
        }
        return best == null ? null : new PersonRef(best.id, false, best.name);
    }

    // ---- identity changes ---------------------------------------------------------------------------------------------

    /** Carries every realm record of a merged settlement to the surviving record, once (identity outbox consumer). */
    public static boolean settlementMerged(MinecraftServer server, UUID source, UUID target) {
        RealmStore store = store(server);
        RealmState s = store.read();
        boolean touches = s.sovereignty.containsKey(source) || s.life.containsKey(source)
                || s.stores.values().stream().anyMatch(x -> source.equals(x.settlement))
                || s.people.values().stream().anyMatch(p -> source.equals(p.settlement))
                || s.routes.values().stream().anyMatch(x -> source.equals(x.from) || source.equals(x.to))
                || s.contracts.values().stream().anyMatch(x -> source.equals(x.sellerSettlement) || source.equals(x.buyerSettlement))
                || s.expeditions.values().stream().anyMatch(x -> source.equals(x.from) || source.equals(x.founded))
                || s.relief.values().stream().anyMatch(x -> source.equals(x.settlement))
                || s.workerJobs.values().stream().anyMatch(x -> source.equals(x.settlement))
                || s.governedClaims.values().stream().anyMatch(x -> source.equals(x.settlement))
                || s.travel.values().stream().anyMatch(x -> x.reason != null && (x.reason.equals("emigration:" + source) || x.reason.equals("return:" + source) || x.reason.equals("resettle:" + source)));
        if (!touches) return true;
        try {
            store.commit(server, "merge", st -> {
                UUID sourceRealm = st.sovereignty.remove(source);
                UUID targetRealm = st.sovereignty.get(target);
                if (targetRealm == null && sourceRealm != null) { st.sovereignty.put(target, sourceRealm); targetRealm = sourceRealm; }
                for (Realm r : st.realms.values()) {
                    if (r.settlements.remove(source) && targetRealm != null && r.id.equals(targetRealm)) r.settlements.add(target);
                    if (source.equals(r.capital)) r.capital = target;
                }
                st.enrollment.remove(source);
                Society.Life old = st.life.remove(source);
                if (old != null && !st.life.containsKey(target)) { old.settlement = target; st.life.put(target, old); }
                for (var x : st.stores.values()) if (source.equals(x.settlement)) {
                    boolean foreignTreasury = x.kind == Economy.StoreKind.TREASURY && targetRealm != null && x.realm != null && !x.realm.equals(targetRealm);
                    if (foreignTreasury) continue;
                    x.settlement = target;
                    if (targetRealm != null && x.ownerKind == Economy.OwnerKind.REALM) { x.realm = targetRealm; x.owner = targetRealm; }
                }
                for (var p : st.people.values()) if (source.equals(p.settlement)) p.settlement = target;
                for (var x : st.sites.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.orders.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.facilities.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.projects.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.caravans.values()) { if (source.equals(x.fromSettlement)) x.fromSettlement = target; if (source.equals(x.toSettlement)) x.toSettlement = target; }
                for (var x : st.routes.values()) { if (source.equals(x.from)) x.from = target; if (source.equals(x.to)) x.to = target; }
                for (var x : st.contracts.values()) { if (source.equals(x.sellerSettlement)) x.sellerSettlement = target; if (source.equals(x.buyerSettlement)) x.buyerSettlement = target; }
                for (var x : st.expeditions.values()) { if (source.equals(x.from)) x.from = target; if (source.equals(x.founded)) x.founded = target; }
                for (var x : st.relief.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.workerJobs.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.governedClaims.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.travel.values()) if (x.reason != null && (x.reason.equals("emigration:" + source) || x.reason.equals("return:" + source) || x.reason.equals("resettle:" + source))) {
                    x.reason = x.reason.substring(0, x.reason.indexOf(':') + 1) + target;
                }
                for (var x : st.taxpayers.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var req : st.residenceSync.values()) if (source.equals(req.targetSettlement)) req.targetSettlement = target;
                for (var x : st.cells.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.custody.values()) if (source.equals(x.homeSettlement)) x.homeSettlement = target;
                for (var x : st.jobs.values()) if (source.equals(x.settlement)) x.settlement = target;
                for (var x : st.armies.values()) { if (source.equals(x.home)) x.home = target; if (source.equals(x.target)) x.target = target; }
                for (var x : st.occupations.entrySet().stream().filter(e -> e.getKey().equals(source)).toList()) {
                    st.occupations.remove(source);
                    x.getValue().settlement = target;
                    st.occupations.putIfAbsent(target, x.getValue());
                }
                for (var x : st.uprisings.values()) if (source.equals(x.settlement)) x.settlement = target;
                Set<UUID> touchedRealms = new LinkedHashSet<>();
                if (sourceRealm != null) touchedRealms.add(sourceRealm);
                if (targetRealm != null) touchedRealms.add(targetRealm);
                for (Realm r : st.realms.values()) {
                    if (source.equals(r.treasuryHostSettlement)) { r.treasuryHostSettlement = target; touchedRealms.add(r.id); }
                    if (target.equals(r.capital)) touchedRealms.add(r.id);
                }
                var api = McaKingdomsApi.get(server);
                for (UUID rId : touchedRealms) {
                    TreasuryResolver.reconcileInTransaction(st, rId, api::getSettlement);
                }
                FiscalService.processResidenceSync(server, st, null);
                return null;
            });
            return true;
        } catch (RuntimeException failure) {
            return false;
        }
    }
}
