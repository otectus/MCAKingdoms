package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/**
 * The native civil-justice provider (handoff 10.6, 15.3): warrants, one custody record per person across every legal
 * reason, detention cells, and scoped outlaw status. Without MCA: Crime this is the custody owner; with it, Crime keeps
 * its own wanted and jail state and Kingdoms never writes it.
 */
public final class Justice {
    private Justice() {
    }

    public enum WarrantKind { SEIZURE, ARREST }
    public enum WarrantStatus { ACTIVE, EXECUTED, REVOKED, EXPIRED, BLOCKED }

    public static final class Warrant {
        public UUID id;
        public UUID realm;
        public UUID caseId;
        public UUID subject;
        public String subjectName = "";
        public WarrantKind kind;
        /** Most this warrant may recover, in minor units. */
        public long ceiling;
        public LinkedHashSet<UUID> eligibleStores = new LinkedHashSet<>();
        public long issuedAt;
        public long expiresAt;
        public long reviewAt;
        public WarrantStatus status = WarrantStatus.ACTIVE;
        public String authority = "";
        public long recovered;
        public String reason = "";
        /** {@code ""} when Kingdoms enforces this warrant itself; {@code "mcacrime"} when MCA: Crime's guards enforce it. */
        public String provider = "";
        /** The operation id of the provider request (the provider's idempotency key). */
        public UUID providerOperation;
        /** What Kingdoms still has to ask the provider: {@code REQUEST}, {@code CANCEL}, {@code RELEASE}, or empty. */
        public String providerPending = "";
        /** The provider's last reported state ({@code ISSUED}, {@code CUSTODY_STARTED}, {@code SERVED} ...). */
        public String providerState = "";
        public java.util.List<UUID> providerDecrees = new java.util.ArrayList<>();
        public int providerAttempts;
    }

    public enum Basis { TAX_ARREST, WAR_PRISONER, KIDNAPPED, CRIME, CIVIL_DEBT }
    public enum CustodyStatus { TRANSPORT, DETAINED, ESCORTED, RELEASED, ESCAPED, EXCHANGED, RANSOMED, TRANSFERRED }

    public static final class Custody {
        public UUID id;
        public UUID person;
        public boolean player;
        public String name = "";
        public UUID holderRealm;
        public UUID homeRealm;
        public UUID homeSettlement;
        public Basis basis = Basis.TAX_ARREST;
        public UUID cell;
        public String dimension = "minecraft:overworld";
        public long pos;
        public String captor = "";
        public String responsible = "";
        public long since;
        public long reviewAt;
        public long releaseAt = -1;
        /** Amount that releases a tax detainee (the case's outstanding debt at detention). */
        public long releaseAmount;
        public UUID belongings;
        public CustodyStatus status = CustodyStatus.DETAINED;
        public UUID escort;
        public UUID mission;
        public UUID caseId;
        public UUID event;
        public long ransom;
        public UUID ransomOffer;
        public String officeHeld = "";
        public List<String> history = new ArrayList<>();
        public long transportUntil = -1;
        public UUID destinationRealm;
        /** {@code "mcacrime"} for custody MCA: Crime holds (its jail, its cell): Kingdoms records it and never polices it. */
        public String provider = "";
        public UUID providerRef;
        public UUID warrant;
        /** Simulation tick when this custody ended (release, escape, ransom, exchange), for retention pruning (MIG-09). */
        public long endedAt = -1;
    }

    public static final class Cell {
        public UUID id;
        public UUID realm;
        public UUID settlement;
        public String dimension = "minecraft:overworld";
        public long pos;
        public UUID occupant;
        public String registeredBy = "";
        public boolean valid = true;
        public long since;
        public UUID facility;
    }

    public enum OutlawStatus { ACTIVE, CLEARED }

    public static final class Outlaw {
        public UUID id;
        public UUID player;
        public UUID realm;
        public UUID caseId;
        public long since;
        public String reason = "";
        public String decidedBy = "";
        public OutlawStatus status = OutlawStatus.ACTIVE;
        public long clearedAt = -1;
    }

    /** A ransom or exchange offer: money or captives reserved before release, completed once. */
    public static final class Offer {
        public UUID id;
        public UUID custody;
        public UUID fromRealm;
        public UUID toRealm;
        public long money;
        public UUID reservation;
        public UUID exchangeCustody;
        public String status = "OFFERED";
        public long at;
        public long expires;
    }
}
