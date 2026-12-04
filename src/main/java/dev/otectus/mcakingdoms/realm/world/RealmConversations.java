package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.model.Stores;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Political conversation with a realm's people (docs/Living-Realms-Companion-Contracts.md, MCA Conversations): the
 * service behind {@code api/realms/RealmConversationApi}. Everything is decided from the records and the viewer's
 * verified standing, never from dialogue text, and goes through the same checks as Kingdom Tasks:
 * <ul>
 *   <li><b>Context</b> filtered by viewer: the realm the speaker serves, the speaker's role, the viewer's residence,
 *   outlaw status, favours and open petitions, and the actions open to this viewer with this speaker.</li>
 *   <li><b>Actions</b> keyed by operation id (a repeated operation answers with the first result and does nothing):
 *   {@code audience}, {@code petition:<kind>}, {@code redeem_favor:<kind>} (a petition that spends a favour the realm
 *   owes the viewer, once, when it is granted), {@code accept_job} (the speaker's settlement's oldest open job).</li>
 *   <li><b>Evidence</b>: what the viewer may hear from this speaker: news the viewer was told, and realm knowledge the
 *   speaker's realm holds that is not secret, only for the realm's own residents.</li>
 *   <li><b>Commitments</b>: an undecided petition is the court's promise to decide it; an accepted job is the viewer's
 *   promise to do it. {@link #commitment} reports {@code PENDING}, {@code KEPT}, {@code BROKEN}, {@code VOID} or
 *   {@code UNKNOWN}, from the records, safely repeatable.</li>
 * </ul>
 */
public final class RealmConversations {
    private RealmConversations() {
    }

    public static final int MAX_OPERATIONS = 2_000;

    /** The realm the speaker serves: a court member's realm, else the realm governing the settlement they live or stand in. */
    static Optional<Polity.Realm> realmOf(MinecraftServer server, RealmState s, Entity speaker) {
        for (Polity.Realm r : s.realms.values()) {
            if (r.court.ruler != null && speaker.getUUID().equals(r.court.ruler.id)) return Optional.of(r);
            for (var o : r.court.officials.values()) if (o != null && speaker.getUUID().equals(o.id)) return Optional.of(r);
        }
        var person = s.people.get(speaker.getUUID());
        if (person != null && person.settlement != null && s.sovereignty.containsKey(person.settlement))
            return Optional.ofNullable(s.realms.get(s.sovereignty.get(person.settlement)));
        if (speaker.level() instanceof net.minecraft.server.level.ServerLevel level) return RealmService.realmAt(level, speaker.blockPosition());
        return Optional.empty();
    }

    static String role(Polity.Realm r, UUID speaker) {
        if (r.court.ruler != null && speaker.equals(r.court.ruler.id)) return "ruler";
        if (r.court.regent != null && speaker.equals(r.court.regent.id)) return "regent";
        for (var e : r.court.officials.entrySet()) if (e.getValue() != null && speaker.equals(e.getValue().id)) return "official:" + e.getKey().name().toLowerCase(Locale.ROOT);
        return "resident";
    }

    public static Optional<Map<String, Object>> context(ServerPlayer viewer, Entity speaker) {
        if (viewer == null || speaker == null || viewer.getServer() == null) return Optional.empty();
        MinecraftServer server = viewer.getServer();
        RealmState s = RealmService.state(server);
        Polity.Realm r = realmOf(server, s, speaker).orElse(null);
        if (r == null) return Optional.empty();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", 1);
        out.put("realm", r.id.toString());
        out.put("realmName", r.name);
        out.put("speakerRole", role(r, speaker.getUUID()));
        boolean resident = RealmService.residenceRealms(viewer).contains(r.id);
        boolean outlaw = JusticeService.outlaw(s, viewer.getUUID(), r.id);
        long favours = s.favors.values().stream().filter(f -> r.id.equals(f.debtorRealm) && viewer.getUUID().equals(f.creditor) && !f.redeemed && s.clock < f.expires).count();
        long open = s.petitions.values().stream().filter(p -> r.id.equals(p.realm) && viewer.getUUID().equals(p.player) && p.status == Conflict.PetitionStatus.OPEN).count();
        out.put("resident", resident);
        out.put("outlaw", outlaw);
        out.put("favours", (int) favours);
        out.put("openPetitions", (int) open);
        out.put("actions", actions(s, r, viewer, speaker, outlaw, favours > 0));
        out.put("evidence", evidence(s, r, viewer, resident));
        return Optional.of(out);
    }

    static List<String> actions(RealmState s, Polity.Realm r, ServerPlayer viewer, Entity speaker, boolean outlaw, boolean favour) {
        List<String> out = new ArrayList<>();
        if (outlaw) return out; // an outlaw is heard by no court until their case is settled
        boolean court = !role(r, speaker.getUUID()).equals("resident");
        if (court) out.add("audience");
        for (Conflict.PetitionKind k : Conflict.PetitionKind.values()) {
            if (k == Conflict.PetitionKind.AUDIENCE) continue;
            if (!court && k == Conflict.PetitionKind.APPOINT_OFFICIAL) continue;
            out.add("petition:" + k.name().toLowerCase(Locale.ROOT));
            if (favour && court) out.add("redeem_favor:" + k.name().toLowerCase(Locale.ROOT));
        }
        if (openJob(s, r, speaker).isPresent()) out.add("accept_job");
        return out;
    }

    static Optional<Society.Job> openJob(RealmState s, Polity.Realm r, Entity speaker) {
        var person = s.people.get(speaker.getUUID());
        UUID settlement = person == null ? null : person.settlement;
        return s.jobs.values().stream().filter(j -> j.status == Society.JobStatus.OPEN && r.id.equals(j.realm) && s.clock < j.expires
                        && (settlement == null || settlement.equals(j.settlement)))
                .min(java.util.Comparator.comparingLong(j -> j.createdAt));
    }

    static List<Map<String, Object>> evidence(RealmState s, Polity.Realm r, ServerPlayer viewer, boolean resident) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Conflict.Knowledge k : s.knowledge.values()) {
            if (out.size() >= 8) break;
            if (k.expires >= 0 && s.clock >= k.expires) continue;
            boolean told = k.knownByPlayers.contains(viewer.getUUID());
            boolean shareable = resident && !k.secret && k.knownByRealms.contains(r.id);
            if (!told && !shareable) continue;
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("id", k.id.toString());
            e.put("claim", k.claim);
            e.put("args", List.copyOf(k.args));
            e.put("confidence", k.confidence.name().toLowerCase(Locale.ROOT));
            e.put("contested", k.contested);
            out.add(e);
        }
        return out;
    }

    /** One action; repeating {@code operation} returns the first result. */
    public static Map<String, Object> act(ServerPlayer viewer, Entity speaker, String action, UUID operation) {
        if (viewer == null || speaker == null || action == null || operation == null) return answer("REJECTED", "realm.mcakingdoms.conversation.invalid", "");
        MinecraftServer server = viewer.getServer();
        RealmState read = RealmService.state(server);
        String recorded = read.conversationOps.get(operation);
        if (recorded != null) return decode(recorded);
        Polity.Realm realm = realmOf(server, read, speaker).orElse(null);
        if (realm == null) return answer("REJECTED", "realm.mcakingdoms.view.no_realm", "");
        if (speaker.distanceToSqr(viewer) > 8 * 8) return answer("REJECTED", "realm.mcakingdoms.conversation.too_far", "");
        Map<String, Object> ctx = context(viewer, speaker).orElse(Map.of());
        @SuppressWarnings("unchecked") List<String> allowed = (List<String>) ctx.getOrDefault("actions", List.of());
        if (!allowed.contains(action)) return remember(server, operation, answer("REJECTED", Boolean.TRUE.equals(ctx.get("outlaw"))
                ? "realm.mcakingdoms.petition.refused.outlaw" : "realm.mcakingdoms.conversation.not_allowed", ""));
        Map<String, Object> result;
        try {
            if (action.equals("accept_job")) {
                Society.Job job = openJob(read, realm, speaker).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.job.closed", "This job is no longer open."));
                JobService.accept(viewer, job.id);
                result = answer("COMMITTED", "realm.mcakingdoms.conversation.job_accepted", "job:" + job.id);
            } else {
                boolean redeem = action.startsWith("redeem_favor:");
                String kindName = action.substring(action.indexOf(':') + 1).toUpperCase(Locale.ROOT);
                Conflict.PetitionKind kind = action.equals("audience") ? Conflict.PetitionKind.AUDIENCE : Conflict.PetitionKind.valueOf(kindName);
                Conflict.Petition p = RealmService.store(server).commit(server, "conversation-petition", s -> {
                    Conflict.Petition filed = RealmPetitions.file(server, s, realm.id, viewer, kind, "");
                    if (redeem) {
                        var favour = RealmPetitions.favor(s, realm.id, viewer.getUUID()).orElse(null);
                        if (favour == null) throw new Stores.Refusal("realm.mcakingdoms.conversation.no_favor", "This realm owes you no favour.");
                        filed.favor = favour.id;
                        if (filed.status == Conflict.PetitionStatus.GRANTED && !favour.redeemed) { favour.redeemed = true; favour.redemption = kind.name(); }
                    }
                    return filed;
                });
                String state = switch (p.status) {
                    case GRANTED -> "COMMITTED";
                    case REFUSED, WITHDRAWN -> "REJECTED";
                    case OPEN -> "PENDING_ACKNOWLEDGEMENT";
                };
                result = answer(state, p.reason.isEmpty() ? "realm.mcakingdoms.conversation.petition_heard" : p.reason, p.status == Conflict.PetitionStatus.OPEN ? "petition:" + p.id : "");
            }
        } catch (Stores.Refusal refused) {
            result = answer("REJECTED", refused.key, "");
        } catch (IllegalArgumentException unknown) {
            result = answer("REJECTED", "realm.mcakingdoms.api.unknown_kind", "");
        } catch (IllegalStateException unwritable) {
            return answer("BLOCKED", "realm.mcakingdoms.store.read_only", "");
        }
        return remember(server, operation, result);
    }

    static Map<String, Object> answer(String state, String reason, String commitment) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", state);
        out.put("reason", reason == null ? "" : reason);
        out.put("commitment", commitment == null ? "" : commitment);
        return out;
    }

    static Map<String, Object> remember(MinecraftServer server, UUID operation, Map<String, Object> result) {
        String encoded = result.get("state") + "|" + result.get("reason") + "|" + result.get("commitment");
        try {
            RealmService.store(server).commit(server, "conversation-op", s -> {
                s.conversationOps.put(operation, encoded);
                while (s.conversationOps.size() > MAX_OPERATIONS) s.conversationOps.remove(s.conversationOps.keySet().iterator().next());
                return null;
            });
        } catch (RuntimeException failure) {
            // The action itself is already durable; a lost memo only means a retried operation is answered afresh.
        }
        return result;
    }

    static Map<String, Object> decode(String recorded) {
        String[] parts = recorded.split("\\|", -1);
        Map<String, Object> out = answer(parts[0], parts.length > 1 ? parts[1] : "", parts.length > 2 ? parts[2] : "");
        out.put("duplicate", true);
        return out;
    }

    /** {@code petition:<id>} or {@code job:<id>}: {@code PENDING}, {@code KEPT}, {@code BROKEN}, {@code VOID} or {@code UNKNOWN}. */
    public static String commitment(MinecraftServer server, String ref) {
        if (server == null || ref == null) return "UNKNOWN";
        RealmState s = RealmService.state(server);
        try {
            if (ref.startsWith("petition:")) {
                var p = s.petitions.get(UUID.fromString(ref.substring(9)));
                if (p == null) return "UNKNOWN";
                return switch (p.status) {
                    case OPEN -> "PENDING";
                    case GRANTED, REFUSED -> "KEPT"; // the court's promise was to decide it
                    case WITHDRAWN -> "VOID";
                };
            }
            if (ref.startsWith("job:")) {
                var j = s.jobs.get(UUID.fromString(ref.substring(4)));
                if (j == null) return "UNKNOWN";
                return switch (j.status) {
                    case OPEN, ACCEPTED -> "PENDING";
                    case COMPLETED -> "KEPT";
                    case EXPIRED -> "BROKEN";
                    case CANCELLED -> "VOID";
                };
            }
        } catch (IllegalArgumentException malformed) {
            return "UNKNOWN";
        }
        return "UNKNOWN";
    }
}
