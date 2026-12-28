package dev.otectus.mcakingdoms.realm.model;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.UUID;

/**
 * Political realms (handoff 5.2): a stable identity separate from culture. Two towns of one culture can be two realms with
 * their own governments, treasuries and diplomacy. A realm that grew from an existing 0.3.1 kingdom government keeps that
 * government as its single authority ({@link Origin#LEGACY_KINGDOM}); a native realm keeps its own court.
 */
public final class Polity {
    private Polity() {
    }

    public enum Origin {
        /** Represents an existing kingdom government (GovernmentService) for {@code legacyKingdom}; that government is its authority. */
        LEGACY_KINGDOM,
        /** An independent settlement realm with its own court. */
        NATIVE,
        /** Established by a datapack realm seed (applied once, with a receipt). */
        SEEDED,
        /** Founded by a recorded founding expedition from a parent realm. */
        FOUNDED,
        /** A Recruits: Living Villages realm; its provider owns its government and military state. */
        LIVING_VILLAGES
    }

    public enum Status { ACTIVE, DISSOLVED, ANNEXED }

    public enum Role {
        RULER, REGENT, STEWARD, TREASURER, CLERK, COLLECTOR, QUARTERMASTER, MARSHAL, ENVOY, SPYMASTER, MAGISTRATE, MASTER_BUILDER, WARDEN;

        public static final java.util.List<Role> ORDINARY = java.util.List.of(
                STEWARD, TREASURER, CLERK, COLLECTOR, QUARTERMASTER, MARSHAL, ENVOY, SPYMASTER, MAGISTRATE, MASTER_BUILDER, WARDEN);

        public boolean isOrdinary() {
            return this != RULER && this != REGENT;
        }
    }

    public enum Power {
        GOVERN, FISCAL_POLICY, ASSESS, COLLECT, ENFORCE, APPROPRIATE, SPEND_RELIEF, STORE_MANAGE, TRADE, BUILD, MILITARY,
        DIPLOMACY, VASSALAGE, INTELLIGENCE, JUSTICE, PARDON, APPOINT, DETAIN
    }

    /** One person as a political actor: an MCA person or a player, by UUID. */
    public static final class PersonRef {
        public UUID id;
        public boolean player;
        public String name = "";

        public PersonRef() {
        }

        public PersonRef(UUID id, boolean player, String name) {
            this.id = id;
            this.player = player;
            this.name = name == null ? "" : name;
        }

        public PersonRef copy() {
            return new PersonRef(id, player, name);
        }
    }

    /** Persistent ruler disposition (0..100 each), seeded from the realm id once and never rerolled on load. */
    public static final class Traits {
        public int ambition = 50, caution = 50, generosity = 50, promiseKeeping = 50, martial = 50, familyTies = 50;

        public static Traits seeded(long seed) {
            var random = new java.util.SplittableRandom(seed);
            Traits t = new Traits();
            t.ambition = 15 + random.nextInt(71);
            t.caution = 15 + random.nextInt(71);
            t.generosity = 15 + random.nextInt(71);
            t.promiseKeeping = 25 + random.nextInt(66);
            t.martial = 10 + random.nextInt(71);
            t.familyTies = 20 + random.nextInt(71);
            return t;
        }
    }

    /** A native realm's court: its ruler, officials by role, and how succession works. */
    public static final class Court {
        public PersonRef ruler;
        public PersonRef regent;
        /** Officials by role; a role may have one holder (the ruler holds every unfilled role's power). */
        public LinkedHashMap<Role, PersonRef> officials = new LinkedHashMap<>();
        /** Monotonic per-seat generation preventing ABA stale confirmations (0.6.0 §3.5). */
        public LinkedHashMap<Role, Long> seatGenerations = new LinkedHashMap<>();
        /** Bounded automation hiring hold expiry tick per role after explicit dismissal (0.6.0 §3.5). */
        public LinkedHashMap<Role, Long> dismissalHolds = new LinkedHashMap<>();
        /** Per-seat daily spending total preserved across holder replacement (0.6.0 §3.5). */
        public LinkedHashMap<Role, Long> seatDailySpent = new LinkedHashMap<>();
        public long seatSpentDay = -1;
        /** Recently dismissed NPCs excluded from immediate automatic re-hiring until tick. */
        public LinkedHashMap<UUID, Long> recentlyDismissedUntil = new LinkedHashMap<>();
        /** {@code family}: an adult child, then the spouse, then senior official; {@code council}: senior official, then selection. */
        public String succession = "family";
        public long vacantSince = -1;
        public long rulerSince;
        public int successions;
    }

    /** Durable pending offer or third-party nomination for a native court seat (0.6.0 §3.5). */
    public static final class CourtOffer {
        public UUID id;
        public UUID realm;
        public Role role;
        public String kind = "APPOINTMENT";
        public PersonRef expectedIncumbent;
        public long seatGeneration = 1L;
        public UUID issuer;
        public PersonRef candidate;
        public String termsFingerprint = "";
        public String authorityFingerprint = "";
        public long createdAt;
        public long expiresAt;
        public String status = "PENDING";
        public String note = "";
        public long revision;

        public boolean open() {
            return "PENDING".equals(status);
        }
    }

    public static final class Realm {
        public UUID id;
        public String name = "";
        /** The cultural definition (kingdom definition id) this realm's people, architecture and heraldry draw on. */
        public String culture = "";
        public Origin origin = Origin.NATIVE;
        /** For {@link Origin#LEGACY_KINGDOM}: the kingdom key whose government is this realm's authority. */
        public String legacyKingdom = "";
        /** For {@link Origin#SEEDED}: the seed id; for {@link Origin#LIVING_VILLAGES}: the provider faction id. */
        public String external = "";
        public UUID capital;
        /** Settlement currently hosting this realm's hall treasury (may differ from political capital when capital is separately governed). */
        public UUID treasuryHostSettlement;
        /** Canonical treasury store id when resolved cleanly. */
        public UUID primaryTreasuryId;
        public LinkedHashSet<UUID> settlements = new LinkedHashSet<>();
        /** Direct liege (mirrors the active vassal charter; never set otherwise). */
        public UUID liege;
        public UUID liegeCharter;
        public Status status = Status.ACTIVE;
        public Court court = new Court();
        public Traits traits = new Traits();
        /** The fiscal preset/doctrine id currently in force (display); the ordinance holds the actual numbers. */
        public String doctrine = "mcakingdoms:balanced";
        /** The id of the frozen currency this realm accounts in. */
        public String currency = "mcakingdoms:emerald";
        public long createdAt;
        public long revision;
        /** Legitimacy 0..100: lawful authority, fulfilled promises, perceived justice. */
        public int legitimacy = 60;
        /** Public war weariness 0..100. */
        public int warWeariness;
        public String dissolvedReason = "";
        /** When non-null, the MCA Capitals capital UUID currently synchronized with this realm's crown. */
        public UUID capitalsCapitalId;
        /** True when {@code court.ruler} was synchronized from MCA Capitals. */
        public boolean capitalsSyncedSovereign;
        /** Persisted administrative override preventing automatic court/Capitals reconciliation from reverting manual ops. */
        public AdminOverride adminOverride;
    }

    /** Persisted operator governance override for one Living Realm (additive JSON record). */
    public static final class AdminOverride {
        public boolean rulerPinned;
        public boolean ignoreCapitals;
        public UUID operatorId;
        public String operatorName = "";
        public long at;
        public String reason = "";

        public AdminOverride() {
        }

        public AdminOverride(boolean rulerPinned, boolean ignoreCapitals, UUID operatorId, String operatorName, long at, String reason) {
            this.rulerPinned = rulerPinned;
            this.ignoreCapitals = ignoreCapitals;
            this.operatorId = operatorId;
            this.operatorName = operatorName == null ? "" : operatorName;
            this.at = at;
            this.reason = reason == null ? "" : reason;
        }
    }

    /** Military control of a settlement, kept apart from sovereignty and property titles. */
    public static final class Occupation {
        public UUID settlement;
        public UUID occupier;
        public UUID event;
        public long since;
        public int resistance;
        public int garrison;
        /** Simulation day the occupation started counting toward occupationDays (-1 for pre-0.6.3 saves -> MIG-07). */
        public long startedDay = -1;
        /** Last simulated day OccupationService ran for this settlement. */
        public long lastPassDay = -1;
        /** Stationed defensive army detached at capture to hold this occupation (null on legacy/synthetic records). */
        public UUID garrisonArmy;
        /** Non-null when Native Warfare owns this occupation's lifecycle (SPEC-07). */
        public UUID nativeOccupationId;
    }

    /** One settlement's enrollment in the Living Realms simulation (resumable, versioned). */
    public static final class Enrollment {
        public UUID settlement;
        public int version;
        public String phase = "pending";
        public UUID operation;
        public long at;
        public String provenance = "";
    }

    /** A realm seed applied once: reload never reapplies its founding stock or ruler. */
    public static final class SeedReceipt {
        public String seed;
        public UUID realm;
        public long at;
        public String fingerprint = "";
    }
}
