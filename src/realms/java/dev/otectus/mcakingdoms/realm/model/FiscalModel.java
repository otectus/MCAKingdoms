package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * Public finance records (handoff section 10). Ordinances are versioned and never edited after publication; an
 * assessment freezes the ordinance version it was issued under, so later changes apply only prospectively. Liability is
 * accumulated exactly in basis-point numerators, so many small sales owe what one large sale owes.
 */
public final class FiscalModel {
    private FiscalModel() {
    }

    /** One part of all minor units: rates are basis points (1/10,000). */
    public static final long BP = 10_000L;

    public enum Basis { NPC_PRODUCTION, NPC_TRADE, RESIDENCE_DUE, BUSINESS_RECEIPTS, BUSINESS_LICENSE, ASSET_LEVY }

    public static final class Ordinance {
        public UUID id;
        public UUID realm;
        public int version;
        public String preset = "";
        public String purpose = "";
        /** Simulation tick from which this version applies; earlier periods keep the version they were assessed under. */
        public long effectiveFrom;
        public long supersededAt = -1;
        /** Emergency levies carry an expiry; when reached, the previous non-emergency version applies again. */
        public long expiresAt = -1;
        public long reviewAt = -1;
        public boolean emergency;
        public long publishedAt;
        public String authority = "";
        public String currency = "mcakingdoms:emerald";
        public LinkedHashSet<Basis> liable = new LinkedHashSet<>();
        public long productionLevyBp = 1_000;
        public long tradeTaxBp = 500;
        public long businessTaxBp = 500;
        /** Fixed dues per personal period, in minor units. */
        public long residenceDue = 1;
        public long businessLicense;
        public long assetLevyBp;
        /** Personal dues interval in simulation ticks (default 24 days). */
        public long personalPeriod = 24L * 24_000L;
        /** NPC accounting period (default one day). */
        public long npcPeriod = 24_000L;
        /** Grace, in personal periods, after the due boundary. */
        public int graceIntervals = 2;
        /** Fine per missed enforcement interval, as a share of the unpaid principal; never compounding. */
        public long fineBp = 500;
        /** Ceiling of all fines on one assessment, as a share of its principal. */
        public long fineCeilingBp = 2_500;
        public long enforcementInterval = 24L * 24_000L;
        public boolean seizure = true;
        public boolean arrest = true;
        public boolean outlawry = true;
        /** Days of food the production levy never touches (seed and subsistence reserve). */
        public int essentialReserveDays = 2;
        public long appealWindow = 7L * 24_000L;
        public LinkedHashSet<UUID> exemptTaxpayers = new LinkedHashSet<>();
        public LinkedHashMap<String, Long> serviceShares = new LinkedHashMap<>();
    }

    public enum TaxpayerKind { RESIDENT, BUSINESS }

    public static final class Taxpayer {
        public UUID id;
        public UUID realm;
        public UUID settlement;
        public TaxpayerKind kind = TaxpayerKind.RESIDENT;
        public UUID player;
        public String playerName = "";
        public String businessName = "";
        public long registeredAt;
        /** First simulation tick of its first liable period (prospective; never before registration or 0.4.0). */
        public long liableFrom;
        public long closedAt = -1;
        /** Next personal period index whose fixed dues are not yet assessed. */
        public long nextPeriod;
        /** Start tick of the next fixed-dues period (-1 for pre-0.4.2 legacy records). */
        public long nextPeriodAt = -1;
        public UUID purse;
        /** Most autopay may draw per personal period (0: autopay off). */
        public long autopayCap;
        public UUID businessStore;
        public LinkedHashSet<UUID> assets = new LinkedHashSet<>();
        public boolean migrated;
        public String note = "";
        public String closeReason = "";
    }

    /** One taxable event, counted once by its id. Negative amounts are corrections of an earlier receipt. */
    public static final class Receipt {
        public UUID id;
        public UUID realm;
        public UUID taxpayer;
        public Basis basis;
        public long amount;
        public List<Stack> goods = new ArrayList<>();
        public long tick;
        public long period;
        public UUID ref;
        public boolean reversal;
        public String note = "";
    }

    /** Exact carry of a fractional liability between periods (numerator in minor units x BP). */
    public static final class Accumulator {
        public String key;
        public long numerator;
        public long lastPeriod = -1;
    }

    public enum AssessmentStatus { OPEN, PAID, APPEALED, CORRECTED, WAIVED, SETTLED_IN_KIND }

    public static final class Assessment {
        public UUID id;
        public String key = "";
        public UUID realm;
        public UUID taxpayer;
        public Basis basis;
        public long period;
        public int ordinanceVersion;
        public UUID ordinance;
        public long principal;
        public long fines;
        public int finesApplied;
        public long credits;
        public long paid;
        public long issuedAt;
        public long dueAt;
        public long graceUntil;
        public AssessmentStatus status = AssessmentStatus.OPEN;
        public List<UUID> receipts = new ArrayList<>();
        public List<Stack> inKind = new ArrayList<>();
        public String currency = "";
        public long basisAmount;
        public long carriedIn;
        public long carriedOut;
        public String note = "";

        public long outstanding() {
            return Math.max(0, principal + fines - credits - paid);
        }
    }

    public enum PaymentSource { INVENTORY, PURSE, AUTOPAY, SEIZURE, WORK, CORRECTION, RELIEF }

    public static final class Payment {
        public UUID id;
        public UUID taxpayer;
        public UUID realm;
        public long amount;
        public LinkedHashMap<UUID, Long> allocations = new LinkedHashMap<>();
        public PaymentSource source = PaymentSource.INVENTORY;
        public long at;
        public UUID operation;
        public UUID ledger;
        /** Prepaid amount held as credit against future assessments. */
        public long credit;
    }

    public enum Stage { ISSUED, DUE, GRACE, DELINQUENT, COLLECTION_AUTHORIZED, SEIZURE, ARREST_ELIGIBLE, OUTLAW, RESOLVED }

    public static final class Installment {
        public long perPeriod;
        public long paidTotal;
        public long startsAt;
        public int periods;
        public int paidPeriods;
        public long nextDueAt;
        public long interval;
        public boolean defaulted;
    }

    public enum AppealStatus { FILED, UPHELD, ADJUSTED, DENIED, WITHDRAWN }

    public static final class Appeal {
        public UUID id;
        public UUID assessment;
        public String grounds = "";
        public String evidence = "";
        public long filedAt;
        public long decideAt;
        public AppealStatus status = AppealStatus.FILED;
        public String reason = "";
        public long adjustment;
        public String decidedBy = "";
    }

    public static final class Case {
        public UUID id;
        public UUID realm;
        public UUID taxpayer;
        public UUID player;
        public Stage stage = Stage.ISSUED;
        public LinkedHashSet<UUID> assessments = new LinkedHashSet<>();
        public long opened;
        public long stageSince;
        public long nextReviewAt;
        public List<UUID> warrants = new ArrayList<>();
        public Installment installment;
        public List<Appeal> appeals = new ArrayList<>();
        public List<String> history = new ArrayList<>();
        public String resolution = "";
        public long resolvedAt = -1;
        public int evasions;
        public boolean resisted;
    }

    /** A durable civic-inbox notice: issued and served on the simulation clock whether or not the recipient is online. */
    public static final class Notice {
        public UUID id;
        public UUID player;
        public UUID realm;
        public long tick;
        public String key = "";
        public List<String> args = new ArrayList<>();
        public boolean delivered;
        public long deliveredAt = -1;
        public String channel = "inbox";
        /** Notice class: LEGAL (never suppressed by ambient filters), POLITICAL, or AMBIENT (SPEC-04). */
        public String noticeClass = "LEGAL";
        public int contentVersion = 1;
        public UUID ref;
    }

    /** A recorded exemption or forgiveness: who, what, why, by whom, and what it cost. */
    public static final class Exemption {
        public UUID id;
        public UUID realm;
        public UUID taxpayer;
        public String scope = "";
        public String reason = "";
        public String grantedBy = "";
        public long from;
        public long until = -1;
        public long cost;
    }

    /** Durable idempotent residence-to-taxpayer synchronization request keyed by player and civic revision (0.5.4 T3). */
    public static final class ResidenceSyncRequest {
        public UUID player;
        public String playerName = "";
        public UUID targetSettlement;
        public long civicRevision;
        public long requestedAt;
        public boolean migrated;
        public boolean applied;
        public String status = "";
    }

    /** Persisted payment hold pausing new dues/fines/enforcement while the server cannot lawfully accept payment (0.5.4 T4). */
    public static final class FiscalHold {
        public UUID taxpayer;
        public UUID realm;
        public String reasonKey = "";
        public long startedAt = -1;
        public long lastBlockedAt = -1;
        public long totalBlockedTicks;
        public long recoveryBoundary = -1;
        public boolean active;
        public boolean notifiedHold;
        public boolean notifiedLifted;
    }
}
