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
    public static final int MAX_SESSIONS_PER_VIEWER = 4;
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

    public static final class TaskDraft {
        public final String taskId;
        public final String returnCategoryId;
        public final String returnSubjectKey;
        public final Map<String, String> values = new LinkedHashMap<>();
        public final Set<String> multiSelection = new LinkedHashSet<>();
        public int fieldIndex;
        public int page;
        public String search = "";
        public TaskWorkflowService.ReviewSnapshot review;
        public boolean editingSingleField;

        public TaskDraft(String taskId, String returnCategoryId, String returnSubjectKey, Map<String, String> prefill) {
            this.taskId = Objects.requireNonNull(taskId);
            this.returnCategoryId = returnCategoryId == null ? "" : returnCategoryId;
            this.returnSubjectKey = returnSubjectKey == null ? "root" : returnSubjectKey;
            if (prefill != null) {
                this.values.putAll(prefill);
            }
        }
    }

    public static final class Session {
        public final UUID sessionId;
        public final UUID viewerId;
        public final UUID speakerId;
        public final String dimension;
        public long pageRevision;
        public long lastActiveTick;
        public String activeCategoryId = "";
        public String activeSubjectKey = "root";
        public Map<String, String> activeParams = Map.of();
        public UUID focusedSettlementId;
        public TaskDraft activeTask;
        public final Deque<NavState> history = new ArrayDeque<>();
        public final Map<UUID, BoundChoice> choices = new LinkedHashMap<>();
        public long prevSwitchRevision = -1L;
        public final Map<UUID, BoundChoice> prevSwitchChoices = new LinkedHashMap<>();
        public final Set<UUID> committedOperations = new LinkedHashSet<>();

        public Session(UUID sessionId, UUID viewerId, UUID speakerId, String dimension, long now) {
            this.sessionId = sessionId;
            this.viewerId = viewerId;
            this.speakerId = speakerId;
            this.dimension = dimension;
            this.lastActiveTick = now;
        }

        public boolean markCommitted(UUID opId) {
            if (opId == null) return true;
            if (!committedOperations.add(opId)) return false;
            while (committedOperations.size() > 128) {
                var it = committedOperations.iterator();
                it.next();
                it.remove();
            }
            return true;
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

    public synchronized Session openOrReset(UUID viewerId, UUID speakerId, UUID sessionId, String dimension, long now) {
        totalOpens.incrementAndGet();
        pruneExpired(now);
        String k = key(viewerId, sessionId);
        if (!sessions.containsKey(k)) {
            enforceViewerCap(viewerId);
            if (sessions.size() >= MAX_SESSIONS_PER_SERVER) {
                pruneExpiredAll(now);
                while (sessions.size() >= MAX_SESSIONS_PER_SERVER) {
                    evictOldest(null);
                }
            }
        }
        // One transient audience per active conversation per viewer+session.
        Session s = new Session(sessionId, viewerId, speakerId, dimension, now);
        s.pageRevision = 1L;
        sessions.put(k, s);
        return s;
    }

    public Session get(UUID viewerId, UUID sessionId) {
        return sessions.get(key(viewerId, sessionId));
    }

    public Session get(UUID viewerId, UUID sessionId, long now) {
        String k = key(viewerId, sessionId);
        Session s = sessions.get(k);
        if (s != null && now >= s.lastActiveTick && now - s.lastActiveTick > SESSION_TTL_TICKS) {
            sessions.remove(k, s);
            return null;
        }
        return s;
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
        pruneExpiredAll(now);
    }

    private void pruneExpiredAll(long now) {
        sessions.entrySet().removeIf(e -> now >= e.getValue().lastActiveTick
                && now - e.getValue().lastActiveTick > SESSION_TTL_TICKS);
    }

    private void enforceViewerCap(UUID viewerId) {
        if (viewerId == null) return;
        int count = 0;
        for (Session existing : sessions.values()) {
            if (viewerId.equals(existing.viewerId)) count++;
        }
        while (count >= MAX_SESSIONS_PER_VIEWER) {
            if (!evictOldest(viewerId)) break;
            count--;
        }
    }

    private boolean evictOldest(UUID viewerFilter) {
        String oldestKey = null;
        long oldestTick = Long.MAX_VALUE;
        for (var entry : sessions.entrySet()) {
            Session s = entry.getValue();
            if (viewerFilter != null && !viewerFilter.equals(s.viewerId)) continue;
            if (oldestKey == null || s.lastActiveTick < oldestTick) {
                oldestKey = entry.getKey();
                oldestTick = s.lastActiveTick;
            }
        }
        if (oldestKey == null) return false;
        sessions.remove(oldestKey);
        return true;
    }
}
