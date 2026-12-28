package dev.otectus.mcakingdoms.realm.model;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The whole Living Realms model, persisted as one store so the simulation clock, period cursors, custody, fiscal records
 * and obligations always commit together (handoff 6): a restored file can never hold assessments newer than its clock.
 *
 * <p>The model is plain Java with no Minecraft registry access. It is written as JSON inside the NBT file through
 * {@link #toJson()} and read with {@link #fromJson(String)}, then {@link #validate()}d; anything invalid keeps the file
 * read-only and unchanged.
 */
public final class RealmState {
    public static final int SCHEMA = 2;
    /** One simulation day. */
    public static final long DAY = 24_000L;

    public int schema = SCHEMA;
    public long revision;
    /** Monotonic simulation ticks, advanced only while the server ticks. */
    public long clock;
    /** Simulation tick at which 0.4.0 first ran in this world: nothing before it is ever assessed. */
    public long epoch = -1;
    public String currencyDefault = "mcakingdoms:emerald";

    public LinkedHashMap<String, Currency> currencies = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Polity.Realm> realms = new LinkedHashMap<>();
    public LinkedHashMap<String, UUID> legacyRealms = new LinkedHashMap<>();
    public LinkedHashMap<UUID, UUID> sovereignty = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Polity.Occupation> occupations = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Polity.Enrollment> enrollment = new LinkedHashMap<>();
    public LinkedHashMap<String, Polity.SeedReceipt> seeds = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Polity.CourtOffer> courtOffers = new LinkedHashMap<>();

    public LinkedHashMap<UUID, Economy.Store> stores = new LinkedHashMap<>();
    public List<Economy.LedgerEntry> ledger = new ArrayList<>();
    public LinkedHashMap<String, Economy.BudgetPeriod> budgets = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Economy.TreasuryQuarantine> treasuryQuarantines = new LinkedHashMap<>();

    public LinkedHashMap<UUID, Society.Person> people = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Life> life = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Site> sites = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.WorkArea> workAreas = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.WorldEdit> worldEdits = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.WorkOrder> orders = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Facility> facilities = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Project> projects = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Caravan> caravans = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Route> routes = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.TradeContract> contracts = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Job> jobs = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Expedition> expeditions = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Society.Travel> travel = new LinkedHashMap<>();

    public LinkedHashMap<UUID, FiscalModel.Ordinance> ordinances = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.Taxpayer> taxpayers = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.Receipt> receipts = new LinkedHashMap<>();
    public LinkedHashMap<String, FiscalModel.Accumulator> accumulators = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.Assessment> assessments = new LinkedHashMap<>();
    public LinkedHashMap<String, UUID> assessmentKeys = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.Payment> payments = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.Case> cases = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.Notice> notices = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.Exemption> exemptions = new LinkedHashMap<>();
    /** Prepaid credit by taxpayer, minor units. */
    public LinkedHashMap<UUID, Long> credits = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.ResidenceSyncRequest> residenceSync = new LinkedHashMap<>();
    public LinkedHashMap<UUID, FiscalModel.FiscalHold> fiscalHolds = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Economy.CustodyOutcome> custodyOutcomes = new LinkedHashMap<>();

    public LinkedHashMap<UUID, Justice.Warrant> warrants = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Justice.Custody> custody = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Justice.Cell> cells = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Justice.Outlaw> outlaws = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Justice.Offer> offers = new LinkedHashMap<>();

    public LinkedHashMap<UUID, Diplomacy.Charter> charters = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Diplomacy.Obligation> obligations = new LinkedHashMap<>();
    public List<Diplomacy.Breach> breaches = new ArrayList<>();

    public LinkedHashMap<UUID, Conflict.MajorEvent> events = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Conflict.Army> armies = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Conflict.Mission> missions = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Conflict.Knowledge> knowledge = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Conflict.Favor> favors = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Conflict.Petition> petitions = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Conflict.Mind> minds = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Conflict.Uprising> uprisings = new LinkedHashMap<>();
    public List<Conflict.News> news = new ArrayList<>();
    /** Companion cooperation (docs/COMPATIBILITY.md), keyed by operation for idempotency. */
    public LinkedHashMap<String, Companions.ReliefServe> relief = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Companions.ScheduleHold> scheduleHolds = new LinkedHashMap<>();
    public LinkedHashMap<String, Long> companionCounters = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Companions.WorkerJob> workerJobs = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Companions.CustodyTransfer> custodyTransfers = new LinkedHashMap<>();
    public LinkedHashMap<UUID, Companions.GovernedClaim> governedClaims = new LinkedHashMap<>();
    /** Conversation operations already answered (RealmConversationApi idempotency): op -> state|reason|commitment. */
    public LinkedHashMap<UUID, String> conversationOps = new LinkedHashMap<>();
    /** Provider force reservations for cross-store Native Warfare sagas (Section 10.2). */
    public LinkedHashMap<UUID, ProviderOp> providerOps = new LinkedHashMap<>();
    /** Operation ids already applied (idempotency for player requests and provider receipts). */
    public LinkedHashMap<String, Long> applied = new LinkedHashMap<>();
    /** Round-robin cursors for fair scheduling. */
    public LinkedHashMap<String, Long> cursors = new LinkedHashMap<>();
    /** Corrections made through privileged recovery, with their previews (never deleted). */
    public List<String> corrections = new ArrayList<>();
    /** Verified non-MCA living villager UUIDs (e.g. vanilla Villager) so chunk unload never treats them as ghost rulers. */
    public java.util.LinkedHashSet<UUID> nonMcaVerifiedNpcs = new java.util.LinkedHashSet<>();

    // ---- bounds (defensive limits; records in use are never dropped to make room) ---------------------------------------
    public static final int LEDGER = 20_000, NEWS = 2_000, NOTICES = 8_000, APPLIED = 20_000, RECEIPTS = 40_000, KNOWLEDGE = 4_000,
            EDITS = 50_000, PEOPLE = 50_000, BREACHES = 4_000, CORRECTIONS = 1_000, CUSTODY_OUTCOMES = 4_000;

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeSpecialFloatingPointValues()
            .registerTypeAdapterFactory(new RecordEncodingCache()).create();

    public String toJson() {
        return GSON.toJson(this);
    }

    public static RealmState fromJson(String json) {
        RealmState state = GSON.fromJson(json, RealmState.class);
        if (state == null) throw new IllegalArgumentException("empty realm state");
        state.repairNulls();
        return state;
    }

    public RealmState copy() {
        return fromJson(toJson());
    }

    /** Splits JSON into NBT-safe string parts (each part stays far below the 65,535-byte modified-UTF limit). */
    public static List<String> split(String json) {
        List<String> parts = new ArrayList<>();
        int step = 12_000;
        for (int i = 0; i < json.length(); i += step) parts.add(json.substring(i, Math.min(json.length(), i + step)));
        if (parts.isEmpty()) parts.add("");
        return parts;
    }

    public static String join(List<String> parts) {
        return String.join("", parts);
    }

    public static int bytes(String json) {
        return json.getBytes(StandardCharsets.UTF_8).length;
    }

    public static final class ProviderOp {
        public UUID operationId;
        public UUID realm;
        public UUID settlement;
        public List<UUID> residents = new ArrayList<>();
        public UUID foodStoreId;
        public UUID foodReservationId;
        public long nutritionReserved;
        public UUID treasuryStoreId;
        public long moneyReserved;
        public String stage = "RESERVED"; // RESERVED, CONSUMED, COMPLETED, RELEASED
        public long createdAt;
        public long updatedAt;
        public String note = "";
    }

    /** Gson leaves fields absent from older files null; give every collection its empty default. */
    void repairNulls() {
        if (currencies == null) currencies = new LinkedHashMap<>();
        if (realms == null) realms = new LinkedHashMap<>();
        if (legacyRealms == null) legacyRealms = new LinkedHashMap<>();
        if (sovereignty == null) sovereignty = new LinkedHashMap<>();
        if (occupations == null) occupations = new LinkedHashMap<>();
        if (enrollment == null) enrollment = new LinkedHashMap<>();
        if (seeds == null) seeds = new LinkedHashMap<>();
        if (stores == null) stores = new LinkedHashMap<>();
        if (ledger == null) ledger = new ArrayList<>();
        if (budgets == null) budgets = new LinkedHashMap<>();
        if (treasuryQuarantines == null) treasuryQuarantines = new LinkedHashMap<>();
        for (var q : treasuryQuarantines.values()) if (q.candidates == null) q.candidates = new ArrayList<>();
        if (people == null) people = new LinkedHashMap<>();
        if (life == null) life = new LinkedHashMap<>();
        if (sites == null) sites = new LinkedHashMap<>();
        if (workAreas == null) workAreas = new LinkedHashMap<>();
        if (worldEdits == null) worldEdits = new LinkedHashMap<>();
        if (orders == null) orders = new LinkedHashMap<>();
        if (facilities == null) facilities = new LinkedHashMap<>();
        if (projects == null) projects = new LinkedHashMap<>();
        if (caravans == null) caravans = new LinkedHashMap<>();
        if (routes == null) routes = new LinkedHashMap<>();
        if (contracts == null) contracts = new LinkedHashMap<>();
        if (jobs == null) jobs = new LinkedHashMap<>();
        if (expeditions == null) expeditions = new LinkedHashMap<>();
        if (travel == null) travel = new LinkedHashMap<>();
        if (ordinances == null) ordinances = new LinkedHashMap<>();
        if (taxpayers == null) taxpayers = new LinkedHashMap<>();
        if (receipts == null) receipts = new LinkedHashMap<>();
        if (accumulators == null) accumulators = new LinkedHashMap<>();
        if (assessments == null) assessments = new LinkedHashMap<>();
        if (assessmentKeys == null) assessmentKeys = new LinkedHashMap<>();
        if (payments == null) payments = new LinkedHashMap<>();
        if (cases == null) cases = new LinkedHashMap<>();
        if (notices == null) notices = new LinkedHashMap<>();
        if (exemptions == null) exemptions = new LinkedHashMap<>();
        if (credits == null) credits = new LinkedHashMap<>();
        if (residenceSync == null) residenceSync = new LinkedHashMap<>();
        if (fiscalHolds == null) fiscalHolds = new LinkedHashMap<>();
        if (custodyOutcomes == null) custodyOutcomes = new LinkedHashMap<>();
        if (warrants == null) warrants = new LinkedHashMap<>();
        if (custody == null) custody = new LinkedHashMap<>();
        if (cells == null) cells = new LinkedHashMap<>();
        if (outlaws == null) outlaws = new LinkedHashMap<>();
        if (offers == null) offers = new LinkedHashMap<>();
        if (charters == null) charters = new LinkedHashMap<>();
        if (obligations == null) obligations = new LinkedHashMap<>();
        if (breaches == null) breaches = new ArrayList<>();
        if (events == null) events = new LinkedHashMap<>();
        if (armies == null) armies = new LinkedHashMap<>();
        if (missions == null) missions = new LinkedHashMap<>();
        if (knowledge == null) knowledge = new LinkedHashMap<>();
        if (favors == null) favors = new LinkedHashMap<>();
        if (petitions == null) petitions = new LinkedHashMap<>();
        if (minds == null) minds = new LinkedHashMap<>();
        if (uprisings == null) uprisings = new LinkedHashMap<>();
        if (news == null) news = new ArrayList<>();
        if (relief == null) relief = new LinkedHashMap<>();
        if (scheduleHolds == null) scheduleHolds = new LinkedHashMap<>();
        if (companionCounters == null) companionCounters = new LinkedHashMap<>();
        if (workerJobs == null) workerJobs = new LinkedHashMap<>();
        if (custodyTransfers == null) custodyTransfers = new LinkedHashMap<>();
        if (governedClaims == null) governedClaims = new LinkedHashMap<>();
        if (conversationOps == null) conversationOps = new LinkedHashMap<>();
        if (providerOps == null) providerOps = new LinkedHashMap<>();
        if (courtOffers == null) courtOffers = new LinkedHashMap<>();
        for (var r : realms.values()) {
            if (r.court == null) r.court = new Polity.Court();
            if (r.court.officials == null) r.court.officials = new LinkedHashMap<>();
            if (r.court.seatGenerations == null) r.court.seatGenerations = new LinkedHashMap<>();
            if (r.court.dismissalHolds == null) r.court.dismissalHolds = new LinkedHashMap<>();
            if (r.court.seatDailySpent == null) r.court.seatDailySpent = new LinkedHashMap<>();
            if (r.court.recentlyDismissedUntil == null) r.court.recentlyDismissedUntil = new LinkedHashMap<>();
        }
        for (var p : petitions.values()) {
            if (p.resultRef == null) p.resultRef = "";
        }
        for (var a : armies.values()) {
            if (a.units == null) a.units = new LinkedHashMap<>();
            if (a.departed == null) a.departed = new java.util.LinkedHashSet<>();
            if (a.mode == null) a.mode = Conflict.ArmyMode.CONQUER;
            if (a.goal == null) a.goal = "";
        }
        for (var ch : charters.values()) {
            if (ch.pendingOverlordAction == null) ch.pendingOverlordAction = "";
        }
        for (var pr : projects.values()) {
            if (pr.obstacleDesc == null) pr.obstacleDesc = "";
        }
        for (var wa : workAreas.values()) {
            if (wa.markedByName == null) wa.markedByName = "";
            if (wa.dimension == null || wa.dimension.isEmpty()) wa.dimension = "minecraft:overworld";
        }
        for (var n : notices.values()) if (n.noticeClass == null || n.noticeClass.isEmpty()) n.noticeClass = "LEGAL";
        for (var w : warrants.values()) { if (w.provider == null) w.provider = ""; if (w.providerPending == null) w.providerPending = ""; if (w.providerState == null) w.providerState = ""; if (w.providerDecrees == null) w.providerDecrees = new ArrayList<>(); }
        for (var k : custody.values()) if (k.provider == null) k.provider = "";
        for (var j : jobs.values()) { if (j.questState == null) j.questState = ""; if (j.questReward == null) j.questReward = ""; }
        if (applied == null) applied = new LinkedHashMap<>();
        if (cursors == null) cursors = new LinkedHashMap<>();
        if (corrections == null) corrections = new ArrayList<>();
        if (nonMcaVerifiedNpcs == null) nonMcaVerifiedNpcs = new java.util.LinkedHashSet<>();
        if (currencyDefault == null) currencyDefault = "mcakingdoms:emerald";
    }

    /** Additive schema 1 -> 2 migration: seed occupied seat generations and give legacy open petitions a 7-day grace window. */
    public void migrateFromV1() {
        repairNulls();
        for (var r : realms.values()) {
            for (var role : r.court.officials.keySet()) {
                r.court.seatGenerations.putIfAbsent(role, 1L);
            }
        }
        for (var p : petitions.values()) {
            if (p.status == Conflict.PetitionStatus.OPEN && p.expiresAt <= 0) {
                p.expiresAt = clock + 7 * DAY;
            }
        }
        schema = SCHEMA;
    }

    /**
     * Structural checks run on load and before every commit: schema, clock, references between records, stack counts,
     * the liege graph and custody ownership. A failure names the first problem; the caller refuses to write.
     */
    public void validate() {
        if (schema != SCHEMA) throw new IllegalStateException("realm schema " + schema + " is not " + SCHEMA);
        if (clock < 0 || revision < 0) throw new IllegalStateException("negative clock or revision");
        for (var store : stores.values()) {
            for (Stack s : store.contents) if (s.count <= 0) throw new IllegalStateException("empty stack in store " + store.id);
            if (store.ownerKind == Economy.OwnerKind.REALM && store.realm != null && !realms.containsKey(store.realm))
                throw new IllegalStateException("store " + store.id + " names unknown realm " + store.realm);
        }
        for (var entry : sovereignty.entrySet())
            if (!realms.containsKey(entry.getValue())) throw new IllegalStateException("settlement " + entry.getKey() + " bound to unknown realm");
        for (var realm : realms.values()) {
            if (realm.liege != null && !realms.containsKey(realm.liege)) throw new IllegalStateException("realm " + realm.id + " has unknown liege");
            int depth = 0;
            UUID cursor = realm.liege;
            while (cursor != null) {
                if (cursor.equals(realm.id)) throw new IllegalStateException("liege cycle at realm " + realm.id);
                if (++depth > 16) throw new IllegalStateException("liege chain too deep at realm " + realm.id);
                var next = realms.get(cursor);
                cursor = next == null ? null : next.liege;
            }
        }
        Map<UUID, UUID> custodyByPerson = new LinkedHashMap<>();
        for (var c : custody.values()) {
            if (c.status == Justice.CustodyStatus.RELEASED || c.status == Justice.CustodyStatus.ESCAPED
                    || c.status == Justice.CustodyStatus.EXCHANGED || c.status == Justice.CustodyStatus.RANSOMED) continue;
            UUID previous = custodyByPerson.put(c.person, c.id);
            if (previous != null) throw new IllegalStateException("person " + c.person + " is held by two custody records");
        }
        for (var a : assessments.values())
            if (a.principal < 0 || a.fines < 0 || a.paid < 0 || a.credits < 0) throw new IllegalStateException("negative assessment " + a.id);
    }

    // ---- small helpers -----------------------------------------------------------------------------------------------

    public static UUID stableId(String... parts) {
        return UUID.nameUUIDFromBytes(String.join("|", parts).getBytes(StandardCharsets.UTF_8));
    }

    public long day() {
        return clock / DAY;
    }

    public Currency currency(String id) {
        Currency c = currencies.get(id);
        if (c != null) return c;
        Currency fallback = currencies.get(currencyDefault);
        if (fallback != null) return fallback;
        Currency emeralds = Currency.emeralds();
        currencies.put(emeralds.id, emeralds);
        return emeralds;
    }

    public Currency currencyOf(UUID realm) {
        var r = realms.get(realm);
        return currency(r == null ? currencyDefault : r.currency);
    }

    public java.util.Optional<UUID> realmOf(UUID settlement) {
        return java.util.Optional.ofNullable(settlement == null ? null : sovereignty.get(settlement));
    }

    public void news(UUID realm, String key, Conflict.Visibility visibility, String dedupe, Object... args) {
        if (dedupe != null && !dedupe.isEmpty()) {
            for (int i = news.size() - 1, seen = 0; i >= 0 && seen < 64; i--, seen++)
                if (dedupe.equals(news.get(i).dedupe)) return;
        }
        Conflict.News n = new Conflict.News();
        n.id = UUID.randomUUID();
        n.tick = clock;
        n.realm = realm;
        n.key = key;
        for (Object a : args) n.args.add(String.valueOf(a));
        n.visibility = visibility;
        n.dedupe = dedupe == null ? "" : dedupe;
        news.add(n);
        while (news.size() > NEWS) news.remove(0);
    }

    public Economy.LedgerEntry record(UUID realm, Economy.LedgerKind kind, String from, String to, List<Stack> goods, long money, String currency, UUID ref, String note) {
        Economy.LedgerEntry e = new Economy.LedgerEntry();
        e.id = UUID.randomUUID();
        e.tick = clock;
        e.realm = realm;
        e.kind = kind;
        e.from = from == null ? "" : from;
        e.to = to == null ? "" : to;
        if (goods != null) e.goods = Stack.copyAll(goods);
        e.money = money;
        e.currency = currency == null ? "" : currency;
        e.ref = ref;
        e.note = note == null ? "" : note;
        ledger.add(e);
        while (ledger.size() > LEDGER) ledger.remove(0);
        return e;
    }

    /** Records an applied operation id; false when it was already applied (so the caller must not apply it again). */
    public boolean markApplied(String operation) {
        if (applied.containsKey(operation)) return false;
        applied.put(operation, clock);
        while (applied.size() > APPLIED) applied.remove(applied.keySet().iterator().next());
        return true;
    }

    public boolean wasApplied(String operation) {
        return applied.containsKey(operation);
    }

    /** Records a player custody operation outcome cleanly, evicting oldest terminal rows past the bound. */
    public void recordOutcome(Economy.CustodyOutcome outcome) {
        if (outcome == null || outcome.operation == null) return;
        custodyOutcomes.put(outcome.operation, outcome);
        if (custodyOutcomes.size() <= CUSTODY_OUTCOMES) return;
        var it = custodyOutcomes.entrySet().iterator();
        while (it.hasNext() && custodyOutcomes.size() > CUSTODY_OUTCOMES) {
            if (!"PENDING".equals(it.next().getValue().state)) it.remove();
        }
    }
}
