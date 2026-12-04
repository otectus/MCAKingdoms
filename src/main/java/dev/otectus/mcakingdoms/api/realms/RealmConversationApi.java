package dev.otectus.mcakingdoms.api.realms;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The political conversation contract (version {@value #CONTRACT_VERSION}, MCA: Kingdoms 0.4.0) for dialogue mods
 * (MCA: Conversations 1.8.4+). Map-shaped so a caller can use it by reflection without linking any Kingdoms type.
 * Server thread only; every method is total.
 *
 * <ul>
 *   <li>{@link #context}: what this viewer may know talking to this speaker, or empty when the speaker serves no realm.
 *   Keys: {@code version}, {@code realm} (UUID string), {@code realmName}, {@code speakerRole} ({@code ruler},
 *   {@code regent}, {@code official:<role>}, {@code resident}), {@code resident}, {@code outlaw}, {@code favours},
 *   {@code openPetitions}, {@code actions} (list of action ids open to the viewer now) and {@code evidence} (list of maps
 *   {@code id, claim (translation key), args, confidence, contested}: only what the viewer was told, or what the
 *   speaker's realm knows and may share with its own residents; never a secret).</li>
 *   <li>{@link #act}: one action ({@code audience}, {@code petition:<kind>}, {@code redeem_favor:<kind>},
 *   {@code accept_job}), decided from the records under the same checks as Kingdom Tasks. Keyed by {@code operation}: a
 *   repeat returns the first answer with {@code duplicate=true}. Answer keys: {@code state} ({@code COMMITTED},
 *   {@code PENDING_ACKNOWLEDGEMENT}, {@code REJECTED}, {@code BLOCKED}), {@code reason} (translation key) and
 *   {@code commitment} (a reference to observe, or empty).</li>
 *   <li>{@link #commitment}: a commitment's state, {@code PENDING}, {@code KEPT}, {@code BROKEN}, {@code VOID} or
 *   {@code UNKNOWN}. A petition reference is the court's promise to decide; a job reference is the viewer's promise to
 *   do the job.</li>
 * </ul>
 */
public final class RealmConversationApi {
    public static final int CONTRACT_VERSION = 1;

    /** The implementation, installed by MCA: Kingdoms at common setup. */
    public interface Provider {
        Optional<Map<String, Object>> context(ServerPlayer viewer, Entity speaker);

        Map<String, Object> act(ServerPlayer viewer, Entity speaker, String action, UUID operation);

        String commitment(MinecraftServer server, String reference);
    }

    private static volatile Provider provider;

    private RealmConversationApi() {
    }

    public static void install(Provider implementation) {
        provider = implementation;
    }

    public static int contractVersion() {
        return CONTRACT_VERSION;
    }

    public static Optional<Map<String, Object>> context(ServerPlayer viewer, Entity speaker) {
        try { return requireThread(viewer) && provider != null ? provider.context(viewer, speaker) : Optional.empty(); }
        catch (RuntimeException unavailable) { return Optional.empty(); }
    }

    public static Map<String, Object> act(ServerPlayer viewer, Entity speaker, String action, UUID operation) {
        try {
            if (!requireThread(viewer)) return Map.of("state", "BLOCKED", "reason", "realm.mcakingdoms.conversation.thread", "commitment", "");
            if (provider == null) return Map.of("state", "BLOCKED", "reason", "realm.mcakingdoms.conversation.unavailable", "commitment", "");
            return provider.act(viewer, speaker, action, operation);
        } catch (RuntimeException failure) {
            return Map.of("state", "BLOCKED", "reason", "realm.mcakingdoms.conversation.unavailable", "commitment", "");
        }
    }

    public static String commitment(MinecraftServer server, String reference) {
        try { return server != null && server.isSameThread() && provider != null ? provider.commitment(server, reference) : "UNKNOWN"; }
        catch (RuntimeException unavailable) { return "UNKNOWN"; }
    }

    private static boolean requireThread(ServerPlayer viewer) {
        return viewer != null && viewer.getServer() != null && viewer.getServer().isSameThread();
    }
}
