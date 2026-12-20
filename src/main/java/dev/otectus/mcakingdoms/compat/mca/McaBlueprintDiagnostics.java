package dev.otectus.mcakingdoms.compat.mca;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Separate, bounded diagnostic reporting for each MCA Blueprint synchronization capability (R3).
 * Logs at most one diagnostic warning per incompatibility and never advertises synchronization when partial.
 */
public final class McaBlueprintDiagnostics {
    private static final Logger LOGGER = LogUtils.getLogger();

    public enum Capability {
        VILLAGE_LINKING,
        RANK_READ,
        RANK_DISPLAY,
        RULE_AUTHORIZATION
    }

    public enum Status {
        UNPROBED,
        AVAILABLE,
        DISABLED,
        UNSUPPORTED,
        ABSENT
    }

    public record Entry(Capability capability, Status status, String detail) { }

    private static final Map<Capability, Entry> STATE = new ConcurrentHashMap<>();
    private static final Map<Capability, AtomicBoolean> WARNED = new EnumMap<>(Capability.class);

    static {
        for (Capability cap : Capability.values()) {
            STATE.put(cap, new Entry(cap, Status.UNPROBED, ""));
            WARNED.put(cap, new AtomicBoolean());
        }
    }

    private McaBlueprintDiagnostics() {
    }

    public static void report(Capability capability, Status status, String detail) {
        if (capability == null || status == null) return;
        String safeDetail = detail == null ? "" : detail;
        STATE.put(capability, new Entry(capability, status, safeDetail));
        if (status == Status.UNSUPPORTED && WARNED.get(capability).compareAndSet(false, true)) {
            LOGGER.warn("[MCA: Kingdoms] MCA Blueprint {} unsupported; keeping native MCA behavior ({})",
                    capability.name().toLowerCase(java.util.Locale.ROOT), safeDetail);
        }
    }

    public static Entry get(Capability capability) {
        return STATE.getOrDefault(capability, new Entry(capability, Status.UNPROBED, ""));
    }

    public static Map<Capability, Entry> snapshot() {
        return Map.copyOf(STATE);
    }

    public static void resetForTests() {
        for (Capability cap : Capability.values()) {
            STATE.put(cap, new Entry(cap, Status.UNPROBED, ""));
            WARNED.get(cap).set(false);
        }
    }

    public static String summaryLine() {
        StringBuilder sb = new StringBuilder();
        for (Capability cap : Capability.values()) {
            Entry e = get(cap);
            if (e.status() == Status.UNPROBED || e.status() == Status.ABSENT) continue;
            if (!sb.isEmpty()) sb.append(", ");
            sb.append(cap.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(e.status().name().toLowerCase(java.util.Locale.ROOT));
        }
        return sb.toString();
    }

    public static String diagnosticLine() {
        StringBuilder sb = new StringBuilder();
        for (Capability cap : Capability.values()) {
            Entry e = get(cap);
            if (e.status() == Status.UNSUPPORTED && !e.detail().isEmpty()) {
                if (!sb.isEmpty()) sb.append("; ");
                sb.append(cap.name().toLowerCase(java.util.Locale.ROOT)).append(": ").append(e.detail());
            }
        }
        return sb.toString();
    }
}
