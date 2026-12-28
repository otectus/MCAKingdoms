package dev.otectus.mcakingdoms.api.conversation;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.*;

/**
 * Versioned, reflection-friendly server-side conversational governance facade (0.6.0 §9.1).
 *
 * <p>All parameters and returned payloads use primitives, {@link String}, {@link UUID}, and deeply immutable
 * {@link List}/{@link Map} structures with zero implementation class exposure so companion mods (such as
 * MCA: Conversations) can bind by exact method descriptors without static linkage.
 *
 * <p>Providers attach and detach per {@link MinecraftServer} instance to remain safe across integrated-server restarts.
 */
public final class KingdomAudienceApi {
    public static final int CONTRACT_VERSION = 1;
    /** Contract 2 adds serialized {@code Component} JSON fields ({@code speakerLineJson}, {@code labelJson}, {@code disabledReasonJson}, {@code tone}, {@code urgency}) while preserving every v1 string field. */
    public static final int CONTRACT_VERSION_LOCALIZED = 2;

    public interface Provider {
        Map<String, Object> capabilities(MinecraftServer server);
        Map<String, Object> open(ServerPlayer viewer, Entity speaker, UUID session);
        Map<String, Object> choose(ServerPlayer viewer, Entity speaker, UUID session,
                                   long pageRevision, UUID choice, String input);
        Map<String, Object> check(ServerPlayer viewer, UUID operation);
        void close(ServerPlayer viewer, UUID session);
        default List<Map<String, Object>> activeDebates(ServerLevel level, String settlementId) { return List.of(); }
        default Map<String, Object> warfareStatus(ServerLevel level, String settlementId) { return Map.of(); }
        default Map<String, Object> attentionSignal(ServerPlayer viewer, Entity speaker) { return Map.of(); }
    }

    private static final Map<MinecraftServer, Provider> PROVIDERS = new WeakHashMap<>();

    private KingdomAudienceApi() { }

    public static int contractVersion() {
        return CONTRACT_VERSION;
    }

    public static List<Integer> supportedContractVersions() {
        return List.of(CONTRACT_VERSION, CONTRACT_VERSION_LOCALIZED);
    }

    public static synchronized void attach(MinecraftServer server, Provider provider) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(provider, "provider");
        PROVIDERS.put(server, provider);
    }

    public static synchronized void detach(MinecraftServer server) {
        if (server != null) PROVIDERS.remove(server);
    }

    private static synchronized Provider provider(MinecraftServer server) {
        return server == null ? null : PROVIDERS.get(server);
    }

    public static Map<String, Object> capabilities(MinecraftServer server) {
        if (server == null || !server.isSameThread()) return unavailableCapabilities("server_thread_required");
        Provider p = provider(server);
        if (p == null) return unavailableCapabilities("provider_unavailable");
        try {
            return freezeMap(p.capabilities(server));
        } catch (RuntimeException failure) {
            return unavailableCapabilities("capability_error");
        }
    }

    public static Map<String, Object> open(ServerPlayer viewer, Entity speaker, UUID session) {
        if (viewer == null || speaker == null || session == null || viewer.getServer() == null) {
            return refusedPage("invalid_arguments", "Audience request is missing a valid speaker or session.");
        }
        MinecraftServer server = viewer.getServer();
        if (!server.isSameThread()) return refusedPage("server_thread_required", "Audience requires the server thread.");
        Provider p = provider(server);
        if (p == null) return refusedPage("provider_unavailable", "Kingdom conversational governance is unavailable.");
        try {
            return freezeMap(p.open(viewer, speaker, session));
        } catch (RuntimeException failure) {
            return refusedPage("audience_error", "Could not open kingdom affairs right now.");
        }
    }

    public static Map<String, Object> choose(ServerPlayer viewer, Entity speaker, UUID session,
                                             long pageRevision, UUID choice, String input) {
        if (viewer == null || speaker == null || session == null || choice == null || viewer.getServer() == null) {
            return refusedPage("invalid_arguments", "Choice submission is missing required identifiers.");
        }
        MinecraftServer server = viewer.getServer();
        if (!server.isSameThread()) return refusedPage("server_thread_required", "Audience requires the server thread.");
        Provider p = provider(server);
        if (p == null) return refusedPage("provider_unavailable", "Kingdom conversational governance is unavailable.");
        String boundedInput = input == null ? "" : (input.length() > 256 ? input.substring(0, 256) : input);
        try {
            return freezeMap(p.choose(viewer, speaker, session, pageRevision, choice, boundedInput));
        } catch (RuntimeException failure) {
            return refusedPage("audience_error", "Could not process that selection right now.");
        }
    }

    public static Map<String, Object> check(ServerPlayer viewer, UUID operation) {
        if (viewer == null || operation == null || viewer.getServer() == null) {
            return Map.of("outcome", "UNKNOWN", "reasonKey", "invalid_arguments", "message", "No operation to check.");
        }
        MinecraftServer server = viewer.getServer();
        if (!server.isSameThread()) {
            return Map.of("outcome", "UNKNOWN", "reasonKey", "server_thread_required", "message", "Check requires the server thread.");
        }
        Provider p = provider(server);
        if (p == null) {
            return Map.of("outcome", "UNKNOWN", "reasonKey", "provider_unavailable", "message", "Kingdom service is unavailable.");
        }
        try {
            return freezeMap(p.check(viewer, operation));
        } catch (RuntimeException failure) {
            return Map.of("outcome", "UNKNOWN", "reasonKey", "check_error", "message", "Could not verify operation status.");
        }
    }

    public static void close(ServerPlayer viewer, UUID session) {
        if (viewer == null || session == null || viewer.getServer() == null) return;
        MinecraftServer server = viewer.getServer();
        if (!server.isSameThread()) return;
        Provider p = provider(server);
        if (p == null) return;
        try {
            p.close(viewer, session);
        } catch (RuntimeException ignored) { }
    }

    /** Public, viewer-less settlement/realm council debate summary for ambient social dialogue SPIs. */
    public static List<Map<String, Object>> activeDebates(ServerLevel level, String settlementId) {
        if (level == null || level.getServer() == null || !level.getServer().isSameThread()) return List.of();
        Provider p = provider(level.getServer());
        if (p == null) return List.of();
        try {
            List<Map<String, Object>> raw = p.activeDebates(level, settlementId == null ? "" : settlementId);
            if (raw == null || raw.isEmpty()) return List.of();
            List<Map<String, Object>> frozen = new ArrayList<>(raw.size());
            for (Map<String, Object> row : raw) {
                if (row != null) frozen.add(freezeMap(row));
            }
            return Collections.unmodifiableList(frozen);
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    /** Public, viewer-less settlement warfare and route-alert summary for ambient social dialogue SPIs. */
    public static Map<String, Object> warfareStatus(ServerLevel level, String settlementId) {
        if (level == null || level.getServer() == null || !level.getServer().isSameThread()) return Map.of();
        Provider p = provider(level.getServer());
        if (p == null) return Map.of();
        try {
            return freezeMap(p.warfareStatus(level, settlementId == null ? "" : settlementId));
        } catch (RuntimeException ignored) {
            return Map.of();
        }
    }

    /** Read-only per-viewer attention peek for overhead conversational prompts (never mutates state). */
    public static Map<String, Object> attentionSignal(ServerPlayer viewer, Entity speaker) {
        if (viewer == null || speaker == null || viewer.getServer() == null || !viewer.getServer().isSameThread()) {
            return Map.of();
        }
        Provider p = provider(viewer.getServer());
        if (p == null) return Map.of();
        try {
            return freezeMap(p.attentionSignal(viewer, speaker));
        } catch (RuntimeException ignored) {
            return Map.of();
        }
    }

    private static Map<String, Object> unavailableCapabilities(String reason) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contractVersion", CONTRACT_VERSION);
        out.put("supportedContractVersions", supportedContractVersions());
        out.put("available", false);
        out.put("access", "OFF");
        out.put("reason", reason);
        out.put("categories", List.of());
        return Collections.unmodifiableMap(out);
    }

    private static Map<String, Object> refusedPage(String reasonKey, String message) {
        String safeJson = "{\"text\":\"" + message.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", false);
        out.put("contractVersion", CONTRACT_VERSION);
        out.put("supportedContractVersions", supportedContractVersions());
        out.put("outcome", "REFUSED");
        out.put("reasonKey", reasonKey);
        out.put("refusal", message);
        out.put("refusalJson", safeJson);
        out.put("speakerLine", message);
        out.put("speakerLineJson", safeJson);
        out.put("tone", "official");
        out.put("urgency", "normal");
        out.put("categories", List.of());
        out.put("choices", List.of());
        return Collections.unmodifiableMap(out);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> freezeMap(Map<String, Object> raw) {
        if (raw == null || raw.isEmpty()) return Map.of();
        Map<String, Object> copy = new LinkedHashMap<>();
        for (var e : raw.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            copy.put(e.getKey(), freezeValue(e.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    @SuppressWarnings("unchecked")
    private static Object freezeValue(Object value) {
        if (value instanceof String || value instanceof Boolean || value instanceof Number || value instanceof UUID) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (var e : map.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    copy.put(String.valueOf(e.getKey()), freezeValue(e.getValue()));
                }
            }
            return Collections.unmodifiableMap(copy);
        }
        if (value instanceof Collection<?> col) {
            List<Object> list = new ArrayList<>(col.size());
            for (Object item : col) {
                if (item != null) list.add(freezeValue(item));
            }
            return Collections.unmodifiableList(list);
        }
        return String.valueOf(value);
    }
}
