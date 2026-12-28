package dev.otectus.mcakingdoms.core.conflict;

import net.minecraft.server.MinecraftServer;

import java.util.*;

/**
 * Narrow core interface bridging Native Warfare company funding/supplies/residents with the optional
 * Living Realms module without importing {@code realm.*} into core (Section 10.1 & 10.2 / SPEC-16).
 */
public interface RealmForceAdapter {
    record ForceQuote(
            boolean available,
            UUID settlementId,
            int requestedSoldiers,
            int availableSoldiers,
            int foodDays,
            long nutritionRequired,
            long moneyRequired,
            String reasonKey,
            String fallbackMessage) {
        public static ForceQuote unavailable(UUID settlementId, String reasonKey, String fallback) {
            return new ForceQuote(false, settlementId, 0, 0, 0, 0L, 0L, reasonKey, fallback);
        }
    }

    record Reservation(
            boolean ok,
            UUID operationId,
            UUID settlementId,
            List<UUID> residentIds,
            long reservedNutrition,
            long reservedMoney,
            String reasonKey,
            String fallbackMessage) {
        public static Reservation denied(UUID operationId, UUID settlementId, String reasonKey, String fallback) {
            return new Reservation(false, operationId, settlementId, List.of(), 0L, 0L, reasonKey, fallback);
        }
    }

    /** True when Living Realms is active and owns supplies/treasury for this settlement. */
    boolean managesSettlement(MinecraftServer server, UUID settlementId);

    /** Quotes available soldiers, food and money in realm stores without mutating state. */
    ForceQuote quote(MinecraftServer server, UUID settlementId, int soldiers, int foodDays, long costPerSoldier);

    /** Step 1 of the Section 10.2 saga: reserve people, goods and money under {@code operationId} and save. */
    Reservation reserve(MinecraftServer server, UUID operationId, ForceQuote quote);

    /** Step 3 of the Section 10.2 saga: consume the reservation once Warfare has committed its company. */
    boolean commit(MinecraftServer server, UUID operationId);

    /** Releases or refunds an uncommitted or failed reservation idempotently under {@code operationId}. */
    void release(MinecraftServer server, UUID operationId, String reason);

    /** Returns unused food and releases resident leases when a realm-supplied company disbands. */
    void returnDisbanded(MinecraftServer server, UUID operationId, UUID settlementId, long unusedNutrition, Collection<UUID> residentIds);

    /** Startup & 1200-tick saga reconciler (at most {@code maxOps} per pass, Section 10.2). */
    int reconcile(MinecraftServer server, int maxOps);

    final class Holder {
        private static final RealmForceAdapter NOOP = new RealmForceAdapter() {
            @Override public boolean managesSettlement(MinecraftServer server, UUID settlementId) { return false; }
            @Override public ForceQuote quote(MinecraftServer server, UUID settlementId, int soldiers, int foodDays, long costPerSoldier) {
                return ForceQuote.unavailable(settlementId, "warfare.mcakingdoms.adapter.unavailable", "Living Realms force adapter is not installed.");
            }
            @Override public Reservation reserve(MinecraftServer server, UUID operationId, ForceQuote quote) {
                return Reservation.denied(operationId, quote == null ? null : quote.settlementId(),
                        "warfare.mcakingdoms.adapter.unavailable", "Living Realms force adapter is not installed.");
            }
            @Override public boolean commit(MinecraftServer server, UUID operationId) { return false; }
            @Override public void release(MinecraftServer server, UUID operationId, String reason) { }
            @Override public void returnDisbanded(MinecraftServer server, UUID operationId, UUID settlementId, long unusedNutrition, Collection<UUID> residentIds) { }
            @Override public int reconcile(MinecraftServer server, int maxOps) { return 0; }
        };

        private static volatile RealmForceAdapter active = NOOP;

        private Holder() {
        }

        public static void register(RealmForceAdapter adapter) {
            active = adapter == null ? NOOP : adapter;
        }

        public static void clear() {
            active = NOOP;
        }

        public static RealmForceAdapter get() {
            return active;
        }
    }
}
