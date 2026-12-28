package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Major events, armies, covert missions, knowledge, favours, petitions, ruler minds and news (handoff sections 11,
 * 13-16). A major event is admitted once, durably, with a frozen consequence envelope, before any irreversible effect.
 */
public final class Conflict {
    private Conflict() {
    }

    public enum EventClass { BATTLE, SIEGE, RAID, UPRISING, SOVEREIGN_TRANSITION, KIDNAPPING, ASSASSINATION, SABOTAGE, CARGO_SEIZURE, ARMED_RESCUE, ARMED_SEIZURE }
    public enum EventStatus { PREPARING, WAITING, ADMITTED, RESOLVED, CANCELLED }

    public static final class Admission {
        public UUID player;
        public String playerName = "";
        /** RESIDENCE, OFFICE, SERVICE or ALLY, with the party it affiliates the player to. */
        public String affiliation = "";
        public UUID party;
        public long at;
        public int distance;
        public String dimension = "";
    }

    public static final class MajorEvent {
        public UUID id;
        public EventClass kind;
        public EventStatus status = EventStatus.PREPARING;
        public UUID sponsor;
        public LinkedHashSet<UUID> parties = new LinkedHashSet<>();
        public String objective = "";
        public String dimension = "minecraft:overworld";
        public long center;
        public int radius = 48;
        public long seed;
        public Admission admission;
        /** Effects this event may cause (frozen at admission); anything else needs a new event. */
        public LinkedHashSet<String> allowed = new LinkedHashSet<>();
        /** The political consequence decided in advance (e.g. {@code vassal:<charter>} or {@code occupy}); applied on completion. */
        public String consequence = "";
        public long createdAt;
        public long admittedAt = -1;
        public long deadline = -1;
        public long resolvedAt = -1;
        public String outcome = "";
        public String waiting = "";
        public UUID ref;
        public String refKind = "";
        public int steps;
        public int reinforcements;
        public int reinforcementLimit = 4;
        public LinkedHashMap<String, Integer> tallies = new LinkedHashMap<>();
        public boolean ticketHeld;
    }

    public enum ArmyStatus { MUSTERING, READY, MARCHING, ENGAGED, RETREATING, DEMOBILIZING, DISBANDED }

    /** Purpose/mode owned by each army so concurrent armies never overwrite one another (SPEC-06 / LR-04, LR-06). */
    public enum ArmyMode { CONQUER, RAID, VASSALIZE, DEFEND }

    public static final class Army {
        public UUID id;
        public UUID realm;
        public UUID home;
        public String name = "";
        public UUID commander;
        public LinkedHashSet<UUID> roster = new LinkedHashSet<>();
        /** Previous profession of each soldier, restored on demobilization. */
        public LinkedHashMap<UUID, String> previousProfession = new LinkedHashMap<>();
        /** Equipment issued from the armory per soldier (returned on demobilization if it survives). */
        public LinkedHashMap<UUID, List<Stack>> issued = new LinkedHashMap<>();
        public List<Stack> supplies = new ArrayList<>();
        public ArmyStatus status = ArmyStatus.MUSTERING;
        public UUID target;
        public UUID event;
        public int morale = 70;
        public long createdAt;
        public long rationedUntil;
        public List<String> blockers = new ArrayList<>();
        public int casualties;
        public String doctrine = "mcakingdoms:restrained";
        public UUID leaseOwner;
        public UUID returnTo;
        /** Army's own frozen war goal (SPEC-06 / MIG-08). */
        public String goal = "";
        /** Army's own mode (CONQUER, RAID, VASSALIZE, or DEFEND). */
        public ArmyMode mode = ArmyMode.CONQUER;
        /** Simulation tick when this army became ready or started waiting on missing soldiers. */
        public long readySince;
        /** Count of soldiers dropped because they could not be found after the home-load window. */
        public int missing;
        /** Requested muster size used to compute the minimum viable march roster. */
        public int requestedSize;
        /** Roster soldiers who actually entered travel or staged at the target (required before arrival). */
        public LinkedHashSet<UUID> departed = new LinkedHashSet<>();
        /**
         * Units another mod executes (Recruits), by entity UUID to their source ({@code recruits|<owner>}): Kingdoms
         * counts them in battle and records their deaths, and never moves, targets or travels them itself.
         */
        public LinkedHashMap<UUID, String> units = new LinkedHashMap<>();
        /** Recruits soldiers this army still asks a Recruits Governor to hire (1.16 governor module). */
        public int recruitsWanted;
    }

    public enum MissionType { RESCUE, SABOTAGE, CARGO_THEFT, KIDNAPPING, ASSASSINATION, SCOUTING }
    public enum MissionStage { PLANNED, RESOURCED, TRAVELING, INFILTRATING, AWAITING_ADMISSION, EXECUTING, EXTRACTING, RESOLVED, ABORTED, CAPTURED, FAILED, RECOVERY_REQUIRED }

    public static final class Target {
        public String kind = "";
        public UUID id;
        public String name = "";
        public UUID realm;
        public String dimension = "";
        public long pos;
        public long seenAt;
    }

    public static final class Mission {
        public UUID id;
        public MissionType type;
        public UUID sponsor;
        public String handler = "";
        public LinkedHashSet<UUID> operatives = new LinkedHashSet<>();
        public boolean playerOperative = true;
        public Target target = new Target();
        public MissionStage stage = MissionStage.PLANNED;
        public long seed;
        public int progress;
        public UUID event;
        public String outcome = "";
        public List<Stack> equipment = new ArrayList<>();
        public long createdAt;
        public long deadline;
        public List<String> knownFacts = new ArrayList<>();
        public UUID custody;
        public List<Stack> carried = new ArrayList<>();
        public boolean exposed;
        public String reason = "";
        public long stageSince;
    }

    public enum Confidence { RUMOR, REPORTED, CONFIRMED }

    /** One piece of knowledge: what is claimed, who observed it, when, how sure, and who may know it. */
    public static final class Knowledge {
        public UUID id;
        public String kind = "";
        public UUID subjectRealm;
        public UUID about;
        public String claim = "";
        public List<String> args = new ArrayList<>();
        public String provenance = "";
        public long observedAt;
        public Confidence confidence = Confidence.REPORTED;
        public boolean contested;
        public LinkedHashSet<UUID> knownByRealms = new LinkedHashSet<>();
        public LinkedHashSet<UUID> knownByPlayers = new LinkedHashSet<>();
        public long expires = -1;
        public boolean secret;
        public boolean disclosed;
    }

    public static final class Favor {
        public UUID id;
        public UUID debtorRealm;
        public UUID debtorPerson;
        public UUID creditor;
        public String origin = "";
        public UUID originRef;
        public String allows = "AUDIENCE,CONSIDERATION,CONCESSION";
        public long at;
        public long expires;
        public boolean redeemed;
        public String redemption = "";
    }

    public enum PetitionKind { LOWER_TAX, EXEMPTION, PROJECT, RELIEF, AGAINST_WAR, PROTECTION, IMPORT_FOOD, APPOINT_OFFICIAL, AUDIENCE, GRIEVANCE }
    public enum PetitionStatus { OPEN, GRANTED, REFUSED, WITHDRAWN }

    public static final class Petition {
        public UUID id;
        public UUID realm;
        public UUID player;
        public String playerName = "";
        public PetitionKind kind;
        public String text = "";
        public UUID evidence;
        public UUID favor;
        public Polity.Role requestedRole;
        public PetitionStatus status = PetitionStatus.OPEN;
        public String reason = "";
        public long filedAt;
        public long expiresAt = -1;
        public long decideAt;
        public UUID decidedBy;
        public UUID result;
        public String resultRef = "";
    }

    public static final class Decision {
        public long tick;
        public String kind = "";
        public String reasonKey = "";
        public List<String> args = new ArrayList<>();
        public UUID ref;
    }

    /** A ruler's persistent planning memory: seed, cooldowns, hysteresis and recent decisions with reasons. */
    public static final class Mind {
        public UUID realm;
        public long seed;
        public long nextThought;
        public LinkedHashMap<String, Long> cooldowns = new LinkedHashMap<>();
        public String plan = "";
        public long planSince;
        public List<Decision> decisions = new ArrayList<>();
        public LinkedHashMap<String, Integer> failures = new LinkedHashMap<>();
    }

    /** An organized uprising: real supporters, leaders and grievance; it starts only through admission. */
    public static final class Uprising {
        public UUID id;
        public UUID realm;
        public UUID settlement;
        public UUID leader;
        public LinkedHashSet<UUID> supporters = new LinkedHashSet<>();
        public String cause = "";
        public String demand = "";
        public String status = "ORGANIZING";
        public UUID event;
        public long since;
        public long concededAt = -1L;
        public String claimant = "";
    }

    public enum Visibility { PUBLIC, REALM, PRIVATE }

    public static final class News {
        public UUID id;
        public long tick;
        public UUID realm;
        public String key = "";
        public List<String> args = new ArrayList<>();
        public Visibility visibility = Visibility.PUBLIC;
        public LinkedHashSet<UUID> audience = new LinkedHashSet<>();
        public String dedupe = "";
    }
}
