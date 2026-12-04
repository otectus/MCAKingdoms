package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * Durable records of Living Realms' cooperation with companion mods (docs/Living-Realms-Companion-Contracts.md). Each is
 * keyed by an operation id so a retried or replayed step never repeats its effect, and each names its state so a restart
 * reconciles what was intended with what happened, before the simulation continues.
 */
public final class Companions {
    private Companions() {
    }

    public enum ServeState { PENDING, APPLIED, REFUNDED }

    /** Food from a realm store given to one hungry Townstead villager (one per villager per settlement day). */
    public static final class ReliefServe {
        public String key = "";
        public UUID settlement;
        public UUID realm;
        public UUID person;
        public UUID store;
        public List<Stack> goods = new ArrayList<>();
        /** Townstead hunger points the food restores on Townstead's own scale. */
        public int restore;
        public ServeState state = ServeState.PENDING;
        public long at;
        public String detail = "";
    }

    /**
     * A Townstead schedule Kingdoms set aside while a person serves a Kingdoms lease (army, caravan, mission, building):
     * the schedule they had, restored once the lease ends and they are loaded.
     */
    public static final class ScheduleHold {
        public UUID person;
        public UUID lease;
        public String leaseKind = "";
        public String templateId = "";
        public boolean custom;
        public List<Integer> shifts = new ArrayList<>();
        public List<String> weekly = new ArrayList<>();
        /** HOLDING while the lease runs; RESTORING once it ended (removed after a successful restore). */
        public String state = "HOLDING";
        public long since;
    }

    /** Small per-companion counters for Server health (applied, refused, refunded ...). */
    public static final class Counters {
        public LinkedHashMap<String, Long> values = new LinkedHashMap<>();
    }

    public enum JobState { ACTIVE, SUSPENDED, COMPLETED, CANCELLED, ENDED }

    /**
     * A realm production order executed by a real Villager Workers worker (one executor per order): the worker, the
     * work area it was assigned to, and the area whose containers hold the job's inputs and outputs.
     */
    public static final class WorkerJob {
        public UUID id;
        public UUID realm;
        public UUID settlement;
        public UUID order;
        public String chain = "";
        public UUID worker;
        public UUID owner;
        public String workerType = "";
        public UUID workArea;
        public String areaKind = "";
        public UUID custodyArea;
        /** The worker's work area before Kingdoms assigned it, restored on cancellation. */
        public UUID previousArea;
        /** The Villager Workers craft order Kingdoms added for this job (workshops and kitchens), removed on cancellation. */
        public UUID craftOrder;
        public String dimension = "minecraft:overworld";
        public long anchor;
        public JobState state = JobState.ACTIVE;
        public String reason = "";
        public long createdAt;
        public long lastSeen;
        public int cyclesWanted = -1;
        public int cyclesCredited;
        /** Output units collected and not yet a whole cycle (exact carry between collections). */
        public long carry;
        public List<Stack> collected = new ArrayList<>();
        public List<Stack> supplied = new ArrayList<>();
        public UUID assignedBy;
    }

    public enum TransferState { PENDING, CONFIRMED, ROLLED_BACK }

    /**
     * Goods moved between a realm store (held in the records) and real containers in the world. IN leaves the store when
     * recorded and is put into the containers right after; OUT is taken from the containers right after it is recorded
     * and enters the store when confirmed. A save of the containers' level confirms both; a transfer still pending at the
     * next start never reached disk on the world side, so IN is refunded and OUT is dropped (the goods are still in the
     * containers). Nothing is ever counted on both sides.
     */
    public static final class CustodyTransfer {
        public UUID id;
        public UUID job;
        public String direction = "OUT";
        public UUID store;
        public String dimension = "minecraft:overworld";
        public List<Long> containers = new ArrayList<>();
        public List<Stack> goods = new ArrayList<>();
        public TransferState state = TransferState.PENDING;
        public long at;
        public String detail = "";
    }

    /**
     * A Recruits claim whose Governor works for a realm official, bound to the realm settlement it covers (Recruits 1.16
     * governor module). Overworld only: Recruits claims exist only there.
     */
    public static final class GovernedClaim {
        public UUID claim;
        public UUID realm;
        public UUID settlement;
        public UUID owner;
        public String name = "";
        public long boundAt;
        public long lastDay = -1;
        /** Money (minor units of the realm currency) an official asked to move into the Governor's treasury, not yet moved. */
        public long fundPending;
        public long funded;
        public int hired;
        public String state = "BOUND";
        public String reason = "";
    }
}
