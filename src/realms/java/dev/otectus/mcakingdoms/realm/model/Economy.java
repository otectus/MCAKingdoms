package dev.otectus.mcakingdoms.realm.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/**
 * Physical custody (handoff 7.1): Kingdoms-owned mediated stores anchored to a block in the world. Their contents are
 * exact stacks held in the Living Realms model, so they work identically loaded and unloaded. A reservation earmarks
 * stock or money for one operation; it never creates stock. Deposits from a player's inventory stay unconfirmed until
 * the player's saved data proves the inventory change, and unconfirmed stock never funds irreversible work.
 */
public final class Economy {
    private Economy() {
    }

    public enum StoreKind {
        /** Ordinary settlement supplies. */
        GENERAL,
        /** Food and seed reserves. */
        GRANARY,
        /** Weapons, armour, ammunition and military rations. */
        ARMORY,
        /** Building materials. */
        MATERIALS,
        /** The realm's money (and in-kind fiscal receipts). */
        TREASURY,
        /** Relief supplies earmarked for hardship. */
        RELIEF,
        /** Seized or contested goods held by the realm pending a decision. */
        ESCROW,
        /** A player's registered purse (autopay source and payment account). */
        PURSE,
        /** A player's registered business stock and till. */
        BUSINESS,
        /** Belongings of a detained person. */
        BELONGINGS
    }

    public enum OwnerKind { REALM, PLAYER }

    public static final class Reservation {
        public UUID id;
        public String purpose = "";
        public UUID operation;
        public List<Stack> goods = new ArrayList<>();
        /** Money reserved, in minor units of the store's realm currency. */
        public long money;
        public long created;
        public long expires;
    }

    /** Goods handed in from a player's inventory, counted once their save confirms the inventory change. */
    public static final class Unconfirmed {
        public UUID operation;
        public UUID player;
        public List<Stack> goods = new ArrayList<>();
        public long at;
        /** DEPOSIT: goods enter on confirmation; WITHDRAWAL: goods left custody and return if the player's save lacks them. */
        public String direction = "DEPOSIT";
        public String purpose = "";
        public UUID ref;
        public long expectedStoreGeneration = -1;
        public UUID expectedTaxpayer;
        public long expectedAmount;
    }

    public static final class Store {
        public UUID id;
        public String name = "";
        public StoreKind kind = StoreKind.GENERAL;
        public OwnerKind ownerKind = OwnerKind.REALM;
        /** The realm for realm stores; the player for purses and businesses. */
        public UUID owner;
        public UUID realm;
        public UUID settlement;
        public String dimension = "minecraft:overworld";
        public long pos;
        /** Inventory slots; contents may never occupy more. */
        public int slots = 54;
        public List<Stack> contents = new ArrayList<>();
        public LinkedHashMap<UUID, Reservation> reservations = new LinkedHashMap<>();
        public LinkedHashMap<UUID, Unconfirmed> unconfirmed = new LinkedHashMap<>();
        /** Bumped when the anchor block is replaced: a new block never inherits the old custody automatically. */
        public long generation;
        public boolean anchorPresent = true;
        public long createdAt;
        /** Business price list: kind key to price in minor units per item. */
        public LinkedHashMap<String, Long> prices = new LinkedHashMap<>();
        public boolean closed;
    }

    public enum LedgerKind {
        DEPOSIT, WITHDRAWAL, TAX, TRANSFER, PAYROLL, TRADE, GIFT, FINE, COMPENSATION, REFUND, TRIBUTE, PRODUCTION, CONSUMPTION,
        SEIZURE, SALE, WAGE, RELIEF, CONSTRUCTION, SABOTAGE, THEFT, CAPTURE, RANSOM, REWARD, APPROPRIATION, LOSS, SEED
    }

    /**
     * One accountable movement. Taxes, transfers, payroll, trade, gifts, fines, compensation and refunds stay apart. Never
     * changed once recorded ({@link RealmState#record}): the store caches its encoding (0.4.1).
     */
    public static final class LedgerEntry {
        public UUID id;
        public long tick;
        public UUID realm;
        public LedgerKind kind = LedgerKind.TRANSFER;
        public String from = "";
        public String to = "";
        public List<Stack> goods = new ArrayList<>();
        public long money;
        public String currency = "";
        public UUID ref;
        public String note = "";
    }

    /** A budget line: money of the treasury earmarked for one use (a reservation on actual coins). */
    public enum Appropriation { FOOD_RESERVE, MAINTENANCE, PAYROLL, PUBLIC_WORKS, MILITARY, RELIEF, TREATY }

    /** What a realm's government spent and collected by period, for the public budget page. */
    public static final class BudgetPeriod {
        public long period;
        public long collectedMoney;
        public long collectedInKindItems;
        public LinkedHashMap<String, Long> spentByUse = new LinkedHashMap<>();
        public LinkedHashMap<String, Long> receivedByBasis = new LinkedHashMap<>();
    }

    /** Ambiguous or conflicting treasury routing held safely until an operator reviews it (0.5.4 T2). */
    public static final class TreasuryQuarantine {
        public UUID realm;
        public String reason = "";
        public List<UUID> candidates = new ArrayList<>();
        public long detectedAt;
        public boolean resolved;
        public String resolution = "";
    }

    /** Durable per-operation settlement outcome, keyed by operation id and owned by the initiating player (0.5.4 T5). */
    public static final class CustodyOutcome {
        public UUID operation;
        public UUID player;
        public UUID store;
        public long storeGeneration;
        public String direction = "DEPOSIT";
        public String purpose = "";
        public UUID ref;
        public long expectedAmount;
        public String currencyId = "";
        /** PENDING, CREDITED, REVERSED, UNKNOWN */
        public String state = "PENDING";
        public String detail = "";
        public long updatedAt;
    }
}
