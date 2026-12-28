package dev.otectus.mcakingdoms.command;

import net.minecraft.server.MinecraftServer;

import java.security.SecureRandom;
import java.util.*;
import java.util.function.LongSupplier;

/**
 * Short-lived single-use confirmation tokens for destructive {@code /kingdoms admin} operations.
 * Tokens bind operator UUID, action key, target fingerprint, and optional server authority state revision,
 * expiring automatically and rejecting stale confirmations if underlying state changed after preview.
 */
public final class AdminConfirmationStore {
    public static final UUID CONSOLE_OPERATOR = new UUID(0L, 0L);
    public static final long DEFAULT_TTL_MILLIS = 60_000L;
    private static final int MAX_PENDING = 256;
    private static final int MAX_PENDING_PER_OPERATOR = 16;
    private static final Map<MinecraftServer, AdminConfirmationStore> INSTANCES = new WeakHashMap<>();

    public record Pending(String token, UUID operatorId, String action, String targetFingerprint,
                          String stateRevision, String summary, long expiresAtMillis) {
        /** Backward-compatible constructor without explicit stateRevision. */
        public Pending(String token, UUID operatorId, String action, String targetFingerprint,
                       String summary, long expiresAtMillis) {
            this(token, operatorId, action, targetFingerprint, "", summary, expiresAtMillis);
        }
    }

    public record Verification(boolean ok, String reasonKey, String fallbackMessage) {
        public static Verification valid() {
            return new Verification(true, "", "");
        }
        public static Verification fail(String key, String fallback) {
            return new Verification(false, key, fallback);
        }
    }

    private final LongSupplier clockMillis;
    private final long ttlMillis;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Pending> pending = new LinkedHashMap<>();

    public AdminConfirmationStore() {
        this(System::currentTimeMillis, DEFAULT_TTL_MILLIS);
    }

    public AdminConfirmationStore(LongSupplier clockMillis, long ttlMillis) {
        this.clockMillis = Objects.requireNonNull(clockMillis);
        this.ttlMillis = Math.max(1_000L, ttlMillis);
    }

    public static synchronized AdminConfirmationStore get(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        return INSTANCES.computeIfAbsent(server, ignored -> new AdminConfirmationStore());
    }

    public static synchronized void clear(MinecraftServer server) {
        if (server != null) INSTANCES.remove(server);
    }

    public static synchronized void clearAll() {
        INSTANCES.clear();
    }

    public synchronized Pending issue(UUID operatorId, String action, String targetFingerprint, String summary) {
        return issue(operatorId, action, targetFingerprint, "", summary);
    }

    public synchronized Pending issue(UUID operatorId, String action, String targetFingerprint,
                                      String stateRevision, String summary) {
        long now = clockMillis.getAsLong();
        pruneExpired(now);
        UUID op = operatorId == null ? CONSOLE_OPERATOR : operatorId;
        String safeAction = Objects.requireNonNull(action, "action");
        String safeTarget = targetFingerprint == null ? "" : targetFingerprint;
        String safeRev = stateRevision == null ? "" : stateRevision;
        String safeSummary = summary == null ? "" : summary;

        // Do not overwrite unexpired CONSOLE_OPERATOR tokens so concurrent console and RCON operators never collide.
        if (!CONSOLE_OPERATOR.equals(op)) {
            pending.values().removeIf(p -> p.operatorId().equals(op)
                    && p.action().equals(safeAction) && p.targetFingerprint().equals(safeTarget));
        }

        // Per-operator quota prevents one operator or RCON client from evicting another operator's pending token.
        int opCount = 0;
        for (Pending existing : pending.values()) {
            if (existing.operatorId().equals(op)) opCount++;
        }
        while (opCount >= MAX_PENDING_PER_OPERATOR) {
            boolean removed = false;
            for (Iterator<Map.Entry<String, Pending>> it = pending.entrySet().iterator(); it.hasNext(); ) {
                if (it.next().getValue().operatorId().equals(op)) {
                    it.remove();
                    opCount--;
                    removed = true;
                    break;
                }
            }
            if (!removed) break;
        }

        while (pending.size() >= MAX_PENDING) {
            Iterator<String> it = pending.keySet().iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }

        String token;
        do {
            token = String.format(Locale.ROOT, "%08x", random.nextInt());
        } while (pending.containsKey(token));

        Pending entry = new Pending(token, op, safeAction, safeTarget, safeRev, safeSummary, now + ttlMillis);
        pending.put(token, entry);
        return entry;
    }

    public synchronized Verification consume(UUID operatorId, String action, String targetFingerprint, String token) {
        return consume(operatorId, action, targetFingerprint, "", token);
    }

    public synchronized Verification consume(UUID operatorId, String action, String targetFingerprint,
                                             String currentStateRevision, String token) {
        long now = clockMillis.getAsLong();
        pruneExpired(now);
        if (token == null || token.isBlank()) {
            return Verification.fail("command.mcakingdoms.admin.confirm.missing",
                    "A confirmation token is required for this destructive operation.");
        }
        String normalized = token.trim().toLowerCase(Locale.ROOT);
        Pending entry = pending.get(normalized);
        if (entry == null) {
            return Verification.fail("command.mcakingdoms.admin.confirm.invalid",
                    "That confirmation token is invalid or has expired; run the command without confirm to generate a new token.");
        }
        UUID op = operatorId == null ? CONSOLE_OPERATOR : operatorId;
        if (!entry.operatorId().equals(op)) {
            return Verification.fail("command.mcakingdoms.admin.confirm.wrong_operator",
                    "That confirmation token belongs to another operator.");
        }
        String safeTarget = targetFingerprint == null ? "" : targetFingerprint;
        if (!entry.action().equals(action) || !entry.targetFingerprint().equals(safeTarget)) {
            return Verification.fail("command.mcakingdoms.admin.confirm.mismatch",
                    "That confirmation token was issued for a different administrative action or target.");
        }
        String safeCurrentRev = currentStateRevision == null ? "" : currentStateRevision;
        if (!entry.stateRevision().isEmpty() && !safeCurrentRev.isEmpty() && !entry.stateRevision().equals(safeCurrentRev)) {
            pending.remove(normalized);
            return Verification.fail("command.mcakingdoms.admin.confirm.stale",
                    "Authority state changed since this preview was issued; re-run the command to review current state before confirming.");
        }
        pending.remove(normalized);
        return Verification.valid();
    }

    private void pruneExpired(long now) {
        pending.values().removeIf(p -> now >= p.expiresAtMillis());
    }
}
