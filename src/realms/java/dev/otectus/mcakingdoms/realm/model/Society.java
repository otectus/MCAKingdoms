package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * People, needs, work, construction and movement (handoff sections 7-9). Every person is the canonical MCA person by UUID;
 * this model only records what Kingdoms knows about them (last seen, availability, one execution lease). It never keeps a
 * second copy of a person alive and never treats an unloaded or travelling person as dead.
 */
public final class Society {
    private Society() {
    }

    public enum PersonStatus { RESIDENT, TRAVELING, CAPTIVE, SOLDIER, DECEASED, EMIGRATED, MISSING, OPERATIVE }

    public static final class Person {
        public UUID id;
        public String name = "";
        public UUID settlement;
        public boolean adult = true;
        public boolean known;
        public String profession = "";
        public PersonStatus status = PersonStatus.RESIDENT;
        /** The one operation this person currently works for (work order, caravan, army, mission, project); null when free. */
        public UUID lease;
        public String leaseKind = "";
        public long leaseSince;
        public long lastSeen;
        public String lastDimension = "";
        public long lastPos;
        public LinkedHashMap<String, Integer> skills = new LinkedHashMap<>();
        /** Personal morale 0..100, separate from service satisfaction and political grievance. */
        public int morale = 60;
        public long rested;
        public long fedUntil;
        public long bornAt = -1;
        /** First simulation day this person was recorded (used for deterministic sibling ordering and unloaded aging, LR-17/LR-20). */
        public long firstSeenDay = -1;
        public boolean generated;
    }

    public enum GrievanceKind { SHORTAGE, THIRST, HOUSING, TAX_BURDEN, CORRUPTION, IGNORED_PETITION, FAILED_PROTECTION, WAR_LOSSES, BROKEN_PROMISE, OCCUPATION, UNJUST_DETENTION }

    public static final class Grievance {
        public GrievanceKind kind;
        public int weight;
        public long since;
        public long updated;
        public String detail = "";
        public UUID ref;
    }

    /** A settlement's shared living state: needs, wellbeing and grievances, each kept separately (handoff 8.3, 14.4). */
    public static final class Life {
        public UUID settlement;
        public int residents;
        public int adults;
        public int children;
        public int beds;
        /** 0 fed .. 100 starving (never lethal). */
        public int hunger;
        public int thirst;
        /** Satisfaction with public services 0..100. */
        public int services = 60;
        /** Political grievance 0..100. */
        public int grievance;
        public int warWeariness;
        public long lastAccounting = -1;
        public long nextAccounting;
        /** "internal", "townstead" or "disabled": the one owner of food/water consumption. */
        public String needsOwner = "internal";
        public int daysShort;
        public int emigrated;
        public int immigrated;
        public long immigrationBudgetResetAt;
        public int immigrationBudget = 2;
        public LinkedHashMap<GrievanceKind, Grievance> grievances = new LinkedHashMap<>();
        public int productivityPercent = 100;
        public long lastPopulationSurvey = -1;
        public int festivalUntilDay = -1;
    }

    public enum SiteKind {
        FARM, GROVE, QUARRY, MINE, FISHERY, PASTURE, WELL;

        public boolean takesNoBlocks() {
            return this == FISHERY || this == WELL || this == PASTURE;
        }
    }

    /** An official-marked gathering worksite (quarry or field) approved for a settlement (SPEC-01). */
    public static final class WorkArea {
        public UUID id;
        public UUID realm;
        public UUID settlement;
        public SiteKind kind = SiteKind.QUARRY;
        public String dimension = "minecraft:overworld";
        public long center;
        public int radius = 8;
        public UUID markedBy;
        public String markedByName = "";
        public long since;
    }

    /** A finite, surveyed resource site. Unsurveyed terrain produces nothing. */
    public static final class Site {
        public UUID id;
        public UUID settlement;
        public SiteKind kind;
        public String dimension = "minecraft:overworld";
        public long center;
        /** Plots, trees, ore blocks, fishable water, animals or water sources counted by the last survey. */
        public int capacity;
        /** Units still harvestable (trees or ore remaining; for farms, mature plots ready). */
        public int remaining;
        /** Farm plots harvested and waiting for seed / groves felled and waiting for saplings. */
        public int replantPending;
        public long lastSurvey;
        public long growthReadyAt;
        /** Positions the survey found, for loaded harvest and the world journal (bounded). */
        public List<Long> positions = new ArrayList<>();
        public String block = "";
        public UUID reservedBy;
        public long fingerprint;
        public boolean depleted;
        /** Guarded survey version: 0 for pre-0.6.3 sites needing a guarded re-survey (MIG-01); 1 for current. */
        public int guardVersion;
    }

    /**
     * A block change owed to the world for work done while its chunk was unloaded (applied before the chunk is used). Never
     * changed once kept (it is applied or dropped whole): the store caches its encoding (0.4.1).
     */
    public static final class WorldEdit {
        public UUID id;
        public UUID site;
        public UUID operation;
        public String dimension = "minecraft:overworld";
        public long pos;
        /** Registry id of the block the change expects; a different block means a player changed it and the edit is skipped. */
        public String expected = "";
        public String replacement = "minecraft:air";
        public long at;
    }

    public enum OrderStatus { ACTIVE, WAITING, DONE, CANCELLED }

    public static final class WorkOrder {
        public UUID id;
        public UUID settlement;
        public UUID realm;
        public String chain = "";
        public int cyclesWanted;
        public int cyclesDone;
        public OrderStatus status = OrderStatus.ACTIVE;
        public String waiting = "";
        public LinkedHashSet<UUID> workers = new LinkedHashSet<>();
        public long nextCycleAt;
        public int priority = 50;
        public String reason = "";
        public long createdAt;
        public UUID site;
        /** A companion job executing this order (Villager Workers); while set, Kingdoms runs no cycle of its own for it. */
        public UUID executorJob;
    }

    public enum FacilityFunction { HOUSING, GRANARY, FARM, WELL, WORKSHOP, BARRACKS, ADMINISTRATION, ARMORY, DETENTION, DEFENSE, ROAD, CROSSING, MARKET, SMITHY }

    public static final class Facility {
        public UUID id;
        public UUID settlement;
        public UUID project;
        public FacilityFunction function;
        public String dimension = "minecraft:overworld";
        public long pos;
        public int capacity;
        public boolean damaged;
        public long since;
        public String plan = "";
        public List<Long> functionalBlocks = new ArrayList<>();
        public List<String> functionalIds = new ArrayList<>();
    }

    public enum ProjectStatus { PROPOSED, SURVEYED, SUPPLIED, BUILDING, VALIDATING, COMPLETE, BLOCKED, CANCELLED }

    public static final class Project {
        public UUID id;
        public UUID realm;
        public UUID settlement;
        public String plan = "";
        public String variant = "";
        public String dimension = "minecraft:overworld";
        public long origin;
        public int rotation;
        public int stage;
        public int placed;
        public ProjectStatus status = ProjectStatus.PROPOSED;
        public String reason = "";
        public UUID reservation;
        public UUID store;
        public LinkedHashSet<UUID> builders = new LinkedHashSet<>();
        public List<Stack> consumed = new ArrayList<>();
        public long createdAt;
        public long nextStepAt;
        public String responsibleOffice = "MASTER_BUILDER";
        public UUID promise;
        public UUID repairOf;
        public String need = "";
        public UUID job;
        /** Consecutive blocked retries before relocating or prompting an official (SPEC-12 / LR-15). */
        public int blockedRetries;
        /** Human-readable obstacle description for the latest plot obstruction. */
        public String obstacleDesc = "";
        /** Packed BlockPos of the latest plot obstruction. */
        public long obstaclePos;
    }

    public enum CaravanStatus { LOADING, TRAVELING, WAITING, ARRIVED, INTERCEPTED, RETURNING, LOST, DELIVERED }

    public static final class Caravan {
        public UUID id;
        public String purpose = "TRADE";
        public UUID ref;
        public UUID fromRealm;
        public UUID toRealm;
        public UUID fromSettlement;
        public UUID toSettlement;
        public UUID toStore;
        public String dimension = "minecraft:overworld";
        public long fromPos;
        public long toPos;
        public long departAt;
        public long arriveAt;
        public long pausedAt = -1;
        public long pausedTotal;
        public List<Stack> cargo = new ArrayList<>();
        public List<Stack> stolen = new ArrayList<>();
        public LinkedHashSet<UUID> crew = new LinkedHashSet<>();
        public CaravanStatus status = CaravanStatus.LOADING;
        public String reason = "";
        public UUID route;
        public UUID escortJob;
        public int capacitySlots = 27;
    }

    public static final class Route {
        public UUID id;
        public UUID from;
        public UUID to;
        public List<UUID> crossings = new ArrayList<>();
        public boolean open = true;
        public String reason = "";
    }

    public enum ContractStatus { PROPOSED, ACCEPTED, IN_TRANSIT, DELIVERED, SETTLED, CANCELLED, LOST, DISPUTED }

    /** A trade agreement: exact goods for exact money, reserved on both sides before anything moves. */
    public static final class TradeContract {
        public UUID id;
        public UUID seller;
        public UUID buyer;
        public UUID sellerSettlement;
        public UUID buyerSettlement;
        public List<Stack> goods = new ArrayList<>();
        public long price;
        public String currency = "";
        public UUID sellerReservation;
        public UUID buyerReservation;
        public UUID sellerStore;
        public UUID buyerStore;
        public UUID caravan;
        public long createdAt;
        public long expires;
        public ContractStatus status = ContractStatus.PROPOSED;
        public String loss = "buyer_bears_after_departure";
        public String reason = "";
    }

    public enum JobKind { DELIVER, ESCORT, REPAIR, BUILD, RELIEF, RESCUE, RECOVER_CARGO, INVESTIGATE, WORK_OFF_TAX, SUPPLY_ARMY, RESETTLE }
    public enum JobStatus { OPEN, ACCEPTED, COMPLETED, EXPIRED, CANCELLED }

    /** A correlated world contract (handoff 16.1), bound to one domain instance, with a reward reserved before it is offered. */
    public static final class Job {
        public UUID id;
        public JobKind kind;
        public UUID realm;
        public UUID settlement;
        public UUID ref;
        public String refKind = "";
        public List<Stack> wanted = new ArrayList<>();
        public long delivered;
        public long reward;
        public UUID rewardReservation;
        public UUID rewardStore;
        public UUID taxCase;
        public long taxCredit;
        public UUID player;
        public JobStatus status = JobStatus.OPEN;
        public long createdAt;
        public long expires;
        public String title = "";
        public String detail = "";
        public long rewardPaid;
        /**
         * An MCA: Quests external contract carrying this job (ExternalContractApi 1): the giver it was started at and its
         * state ({@code ACTIVE}, {@code COMPLETED}, {@code CANCEL}: to withdraw when the player is next online,
         * {@code CANCELLED}); empty for a job handled by Kingdom Tasks alone.
         */
        public UUID questGiver;
        public String questState = "";
        public String questReward = "";
    }

    /** A founding expedition: real people and supplies leaving for a surveyed site. */
    public static final class Expedition {
        public UUID id;
        public UUID realm;
        public UUID from;
        public String dimension = "minecraft:overworld";
        public long site;
        public LinkedHashSet<UUID> migrants = new LinkedHashSet<>();
        public List<Stack> supplies = new ArrayList<>();
        public UUID caravan;
        public String status = "PLANNED";
        public UUID founded;
        public long createdAt;
        public String reason = "";
        public String name = "";
    }

    /** A person in travel custody: their saved entity data while they are between places (never a death). */
    public static final class Travel {
        public UUID person;
        public UUID operation;
        public String entityNbt = "";
        public String dimension = "minecraft:overworld";
        public long destination;
        public long arriveAt;
        public String state = "PACKED";
        public long materializedAt = -1;
        public String reason = "";
    }
}
