package dev.otectus.mcakingdoms.conversation;

import dev.otectus.mcakingdoms.interaction.TaskWorkflowService;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bounded server-side state for active conversational audiences, opaque single-page choice handles, read-only
 * operation check handles, and aggregate health counters (0.6.0 §9.1, §10).
 *
 * <p>Never stores raw player dialogue, covert roles, individual ballots, tax details, or hidden locations in logs.
 */
public final class AudienceSessionStore {
    public static final int MAX_SESSIONS_PER_SERVER = 512;
    public static final int MAX_CHECKS = 2048;
    public static final long SESSION_TTL_TICKS = 6_000L;

    public record BoundChoice(
            UUID handle,
            String categoryId,
            String actionKind,
            Map<String, String> params,
            TaskWorkflowService.ReviewSnapshot review,
            UUID operationId,
            boolean requiresConfirmation
    ) {
        public BoundChoice(UUID handle, String categoryId, String actionKind, Map<String, String> params) {
            this(handle, categoryId, actionKind, params, null, null, false);
        }
    }

    public record CheckHandle(UUID operationId, UUID viewerId, String ownerKind, String taskId, String recordRef, String summary) { }

    public static final class Session {
        public final UUID sessionId;
        public final UUID viewerId;
        public final UUID speakerId;
        public final String dimension;
        public long pageRevision;
        public long lastActiveTick;
        public String activeCategoryId = "";
        public String activeSubjectKey = "root";
        public final Deque<NavState> history = new ArrayDeque<>();
        public final Map<UUID, BoundChoice> choices = new LinkedHashMap<>();

        public Session(UUID sessionId, UUID viewerId, UUID speakerId, String dimension, long now) {
            this.sessionId = sessionId;
            this.viewerId = viewerId;
            this.speakerId = speakerId;
            this.dimension = dimension;
            this.lastActiveTick = now;
        }
    }

    public record NavState(String categoryId, String subjectKey, Map<String, String> params) { }

    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, CheckHandle> checks = new LinkedHashMap<>();
    private final AtomicLong totalOpens = new AtomicLong();
    private final AtomicLong totalCommits = new AtomicLong();
    private final AtomicLong staleRejections = new AtomicLong();
    private final AtomicLong refusals = new AtomicLong();

    private static String key(UUID viewerId, UUID sessionId) {
        return viewerId + "|" + sessionId;
    }

    public Session openOrReset(UUID viewerId, UUID speakerId, UUID sessionId, String dimension, long now) {
        totalOpens.incrementAndGet();
        pruneExpired(now);
        // One transient audience per active conversation per viewer+session.
        Session s = new Session(sessionId, viewerId, speakerId, dimension, now);
        s.pageRevision = 1L;
        sessions.put(key(viewerId, sessionId), s);
        return s;
    }

    public Session get(UUID viewerId, UUID sessionId) {
        return sessions.get(key(viewerId, sessionId));
    }

    public void close(UUID viewerId, UUID sessionId) {
        sessions.remove(key(viewerId, sessionId));
    }

    public void invalidateForViewer(UUID viewerId) {
        if (viewerId == null) return;
        String prefix = viewerId + "|";
        sessions.keySet().removeIf(k -> k.startsWith(prefix));
    }

    public void invalidateAll() {
        sessions.clear();
    }

    public void recordCommit() { totalCommits.incrementAndGet(); }
    public void recordStale() { staleRejections.incrementAndGet(); }
    public void recordRefusal() { refusals.incrementAndGet(); }

    public synchronized void recordCheck(CheckHandle handle) {
        if (handle == null || handle.operationId() == null) return;
        checks.put(handle.operationId(), handle);
        while (checks.size() > MAX_CHECKS) {
            checks.remove(checks.keySet().iterator().next());
        }
    }

    public synchronized Optional<CheckHandle> findCheck(UUID viewerId, UUID operationId) {
        CheckHandle h = checks.get(operationId);
        if (h == null || !h.viewerId().equals(viewerId)) return Optional.empty();
        return Optional.of(h);
    }

    public Map<String, Object> diagnostics() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activeSessions", sessions.size());
        out.put("totalOpens", totalOpens.get());
        out.put("totalCommits", totalCommits.get());
        out.put("staleRejections", staleRejections.get());
        out.put("refusals", refusals.get());
        return Collections.unmodifiableMap(out);
    }

    private void pruneExpired(long now) {
        if (sessions.size() < MAX_SESSIONS_PER_SERVER / 2) return;
        sessions.entrySet().removeIf(e -> now - e.getValue().lastActiveTick > SESSION_TTL_TICKS);
    }
}
