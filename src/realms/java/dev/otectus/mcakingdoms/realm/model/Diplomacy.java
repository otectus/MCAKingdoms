package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * Vassal charters and their reciprocal obligations (handoff section 12). The vassal keeps its realm id, ruler,
 * government, culture, people, treasury, debts and history; the overlord gains only what the frozen clauses grant.
 */
public final class Diplomacy {
    private Diplomacy() {
    }

    public enum Origin { NEGOTIATED, IMPOSED }
    public enum CharterState { PROPOSED, ACTIVE, SUSPENDED, DISPUTED, RELEASED, BROKEN, EXPIRED, DECLINED }

    /** The frozen clauses. Every number is bounded by validation; nothing here grants confiscation. */
    public static final class Clauses {
        /** Fixed tribute per period, minor units. */
        public long tributeFixed;
        /** Share of eligible collected local fiscal receipts, basis points. */
        public long tributeShareBp = 1_000;
        /** Supplies delivered each period (exact kinds). */
        public List<Stack> supplies = new ArrayList<>();
        /** Never take more than this share of the period's collected receipts in total (basis points). */
        public long maxExtractionBp = 3_000;
        /** No tribute falls due while the vassal's food would last fewer than this many days. */
        public int subsistenceDays = 2;
        public int aidSoldiers = 4;
        public String aidConditions = "defensive";
        /** Days the overlord has to answer an attack on the vassal with aid or relief. */
        public int protectionResponseDays = 3;
        public long reliefPerIncident;
        public boolean localTaxation = true;
        public boolean localOffices = true;
        public boolean localLaw = true;
        public boolean localSuccession = true;
        public boolean transit = true;
        public boolean garrison;
        public boolean storeUse;
        public boolean noSeparateAlliances = true;
        public boolean consultBeforeWar = true;
        public int termDays = 96;
        public int reviewDays = 24;
        public long periodTicks = 24L * 24_000L;
        public int breachesBeforeDispute = 2;
        public String independence = "after_term_or_unremedied_protection_failure";
    }

    public static final class Charter {
        public UUID id;
        public UUID overlord;
        public UUID vassal;
        public Origin origin = Origin.NEGOTIATED;
        public UUID event;
        public Clauses clauses = new Clauses();
        public CharterState state = CharterState.PROPOSED;
        public String proposedBy = "";
        public UUID proposer;
        public LinkedHashMap<UUID, String> signatures = new LinkedHashMap<>();
        public long proposedAt;
        public long effectiveAt = -1;
        public long expiresAt = -1;
        public long nextReviewAt = -1;
        public long nextPeriodAt = -1;
        public long period;
        public UUID document;
        public String termsHash = "";
        public List<String> history = new ArrayList<>();
        public int breaches;
        public String endReason = "";
        /** Unpaid tribute accumulated without interest (SPEC-11 / LR-14). */
        public long tributeArrears;
        /** Consecutive missed tribute periods excluding hardship waivers. */
        public int missedTributePeriods;
        /** Last tick a breach was recorded (used for 60-day quiet breach expiry). */
        public long lastBreachAt = -1;
        /** True once signed under 0.6.3+ or after its first review on upgraded worlds (SPEC-11). */
        public boolean reviewedOnce;
        /** True once the 7-day pre-review notice has been sent for an upgraded charter. */
        public boolean reviewNoticeSent;
        /** Pending overlord approval proposal (5-day window when local* clause is false). */
        public String pendingOverlordAction = "";
        public long pendingOverlordDeadline = -1;
    }

    public enum ObligationKind { TRIBUTE, SUPPLY, AID, PROTECTION }
    public enum ObligationStatus { ASSESSED, RESERVED, SHIPPED, RECEIVED, LATE, DISPUTED, WAIVED, INABILITY, REFUSED, FULFILLED, FAILED }

    public static final class Obligation {
        public UUID id;
        public UUID charter;
        public ObligationKind kind;
        public UUID debtor;
        public UUID creditor;
        public long period;
        /** The collected receipts this period's share was computed from (frozen). */
        public long base;
        public long amountDue;
        public List<Stack> goodsDue = new ArrayList<>();
        public long amountDelivered;
        public List<Stack> goodsDelivered = new ArrayList<>();
        public ObligationStatus status = ObligationStatus.ASSESSED;
        public UUID caravan;
        public long dueAt;
        public long settledAt = -1;
        public String note = "";
        public UUID event;
        public List<UUID> receiptIds = new ArrayList<>();
    }

    public static final class Breach {
        public UUID id;
        public UUID charter;
        public UUID party;
        public String kind = "";
        public String evidence = "";
        public long at;
        public UUID ref;
    }
}
