package dev.otectus.mcakingdoms.presentation;

import java.util.*;

/**
 * Pure notice throttling & routine bundling engine (Section 8.8 / UI-06):
 * - Combines routine notices sharing the same town and topic for 30 seconds.
 * - Caps display to at most one banner and one chat summary per 10 seconds except urgent danger.
 * - Legal notices (bills, warrants, elections, pending replies) are NEVER filtered or suppressed.
 */
public final class NoticeThrottler {
    public static final long ROUTINE_BUNDLE_MS = 30_000L;
    public static final long RATE_CAP_MS = 10_000L;

    public enum Importance {
        ROUTINE(0),
        NOTABLE(1),
        URGENT(2);

        public final int rank;

        Importance(int rank) {
            this.rank = rank;
        }
    }

    public enum Route {
        CHAT_ONLY,
        BANNER_ONLY,
        CHAT_AND_BANNER
    }

    public record Decision(boolean showNow, boolean bundled, int bundledCount) {
    }

    public record Digest(String topicKey, String samplePayload, int extraCount, boolean initialWasSuppressed) {
    }

    private static final class Bucket {
        long windowStartMs;
        boolean shownInitial;
        int count;
        int extraCount;
        String samplePayload = "";
    }

    private final Map<String, Bucket> routineBuckets = new LinkedHashMap<>();
    private long lastChatShownMs = -RATE_CAP_MS;
    private long lastBannerShownMs = -RATE_CAP_MS;

    /**
     * Evaluates whether a notice should display immediately, be bundled into a 30s routine digest,
     * or be filtered below {@code minimumImportance}. Legal notices ALWAYS show immediately.
     */
    public synchronized Decision evaluate(
            Importance importance,
            Importance minimumImportance,
            boolean legalNotice,
            boolean wantsBanner,
            String townTopicKey,
            long nowMs) {
        return evaluate(importance, minimumImportance, legalNotice,
                wantsBanner ? Route.CHAT_AND_BANNER : Route.CHAT_ONLY, townTopicKey, "", nowMs);
    }

    public synchronized Decision evaluate(
            Importance importance,
            Importance minimumImportance,
            boolean legalNotice,
            Route route,
            String townTopicKey,
            String samplePayload,
            long nowMs) {
        Route effRoute = route == null ? Route.CHAT_ONLY : route;
        if (legalNotice) {
            return new Decision(true, false, 1);
        }
        Importance imp = importance == null ? Importance.ROUTINE : importance;
        Importance min = minimumImportance == null ? Importance.ROUTINE : minimumImportance;
        if (imp.rank < min.rank) {
            return new Decision(false, false, 0);
        }
        if (imp == Importance.URGENT) {
            if (effRoute != Route.BANNER_ONLY) lastChatShownMs = nowMs;
            if (effRoute != Route.CHAT_ONLY) lastBannerShownMs = nowMs;
            return new Decision(true, false, 1);
        }
        boolean rateCapped = switch (effRoute) {
            case CHAT_ONLY -> (nowMs - lastChatShownMs) < RATE_CAP_MS;
            case BANNER_ONLY -> (nowMs - lastBannerShownMs) < RATE_CAP_MS;
            case CHAT_AND_BANNER -> (nowMs - lastChatShownMs) < RATE_CAP_MS || (nowMs - lastBannerShownMs) < RATE_CAP_MS;
        };
        if (imp == Importance.ROUTINE) {
            String key = (townTopicKey == null || townTopicKey.isBlank()) ? "general" : townTopicKey;
            Bucket b = routineBuckets.get(key);
            if (b != null && (nowMs - b.windowStartMs) < ROUTINE_BUNDLE_MS) {
                if (b.shownInitial || rateCapped) {
                    b.count++;
                    b.extraCount++;
                    if (samplePayload != null && !samplePayload.isEmpty()) b.samplePayload = samplePayload;
                    return new Decision(false, true, b.count);
                }
                // Rate cap cleared on a previously rate-capped bucket: promote to initial display now!
                b.shownInitial = true;
                b.count++;
                b.extraCount = 0;
                if (effRoute != Route.BANNER_ONLY) lastChatShownMs = nowMs;
                if (effRoute != Route.CHAT_ONLY) lastBannerShownMs = nowMs;
                return new Decision(true, false, 1);
            }
            if (rateCapped) {
                if (samplePayload != null && !samplePayload.isEmpty()) {
                    if (routineBuckets.size() > 128) routineBuckets.clear();
                    Bucket deferred = new Bucket();
                    deferred.windowStartMs = nowMs;
                    deferred.shownInitial = false;
                    deferred.count = 1;
                    deferred.extraCount = 1;
                    deferred.samplePayload = samplePayload;
                    routineBuckets.put(key, deferred);
                }
                return new Decision(false, true, 1);
            }
            if (routineBuckets.size() > 128) routineBuckets.clear();
            Bucket fresh = new Bucket();
            fresh.windowStartMs = nowMs;
            fresh.shownInitial = true;
            fresh.count = 1;
            fresh.extraCount = 0;
            fresh.samplePayload = samplePayload == null ? "" : samplePayload;
            routineBuckets.put(key, fresh);
        } else if (rateCapped) {
            return new Decision(false, true, 1);
        }
        if (effRoute != Route.BANNER_ONLY) lastChatShownMs = nowMs;
        if (effRoute != Route.CHAT_ONLY) lastBannerShownMs = nowMs;
        return new Decision(true, false, 1);
    }

    /**
     * Drains expired 30-second routine buckets (or rate-capped buckets once the 10-second rate cap clears)
     * that accumulated bundled notices, respecting the 10-second chat rate cap between flushed summaries.
     */
    public synchronized List<Digest> drainReadyDigests(long nowMs) {
        if (routineBuckets.isEmpty() || (nowMs - lastChatShownMs) < RATE_CAP_MS) return List.of();
        List<Digest> out = new ArrayList<>();
        Iterator<Map.Entry<String, Bucket>> it = routineBuckets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Bucket> entry = it.next();
            Bucket b = entry.getValue();
            long elapsed = nowMs - b.windowStartMs;
            boolean expired = elapsed >= ROUTINE_BUNDLE_MS || (!b.shownInitial && elapsed >= RATE_CAP_MS);
            if (!expired) continue;
            it.remove();
            if (b.extraCount > 0 && b.samplePayload != null && !b.samplePayload.isEmpty()) {
                out.add(new Digest(entry.getKey(), b.samplePayload, b.extraCount, !b.shownInitial));
                lastChatShownMs = nowMs;
                break; // Enforce <= 1 chat summary per 10 seconds
            }
        }
        return out;
    }

    public synchronized void clear() {
        routineBuckets.clear();
        lastChatShownMs = -RATE_CAP_MS;
        lastBannerShownMs = -RATE_CAP_MS;
    }
}
