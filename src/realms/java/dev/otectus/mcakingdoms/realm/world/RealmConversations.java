package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.realm.model.Authority;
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
 * Political conversation with a realm's people (docs/COMPATIBILITY.md, MCA Conversations): the
 * service behind {@code api/realms/RealmConversationApi} (v1 contract preserved).
 *
 * <p>0.6.0 fixes: separates speaker office/residence from physical standing location, recognizes regents and
 * {@code LEGACY_KINGDOM} charter officeholders, resolves explicit favours before evaluation (eliminating double
 * redemption), and writes operation receipts inside the same atomic {@code RealmStore.commit} transaction.
 */
public final class RealmConversations {
    private RealmConversations() {
    }

    public static final int MAX_OPERATIONS = 2_000;

    /**
     * The realm the speaker represents (official seat or confirmed residence), falling back to physical location
     * only when no office or residence links the speaker.
     */
    public static Optional<Polity.Realm> realmOf(MinecraftServer server, RealmState s, Entity speaker) {
        UUID speakerId = speaker.getUUID();
        // 1. Live ruler (including Capitals / legacy sovereign) or native/seeded/founded court holder.
        for (Polity.Realm r : s.realms.values()) {
            if (r.status != Polity.Status.ACTIVE) continue;
            var liveRuler = server != null ? RealmService.ruler(server, r).orElse(null) : r.court.ruler;
            if (liveRuler != null && speakerId.equals(liveRuler.id)) return Optional.of(r);
            if (r.court.regent != null && speakerId.equals(r.court.regent.id)) return Optional.of(r);
            for (var o : r.court.officials.values()) if (o != null && speakerId.equals(o.id)) return Optional.of(r);
        }
        // 2. LEGACY_KINGDOM charter officeholder.
        if (server != null) {
            var politics = KingdomsPoliticsApi.get(server);
            for (Polity.Realm r : s.realms.values()) {
                if (r.status != Polity.Status.ACTIVE || r.origin != Polity.Origin.LEGACY_KINGDOM || r.legacyKingdom.isEmpty()) continue;
                var gov = politics.government(r.legacyKingdom);
                if (gov.isPresent() && gov.get().offices().values().stream().anyMatch(o -> o.holder().id().equals(speakerId))) {
                    return Optional.of(r);
                }
            }
        }
        // 3. Confirmed residence in realm population.
        var person = s.people.get(speakerId);
        if (person != null && person.settlement != null && s.sovereignty.containsKey(person.settlement))
            return Optional.ofNullable(s.realms.get(s.sovereignty.get(person.settlement)));
        // 4. Location fallback (for public context/directions only; role stays "resident").
        if (speaker.level() instanceof net.minecraft.server.level.ServerLevel level) return RealmService.realmAt(level, speaker.blockPosition());
        return Optional.empty();
    }

    static String role(Polity.Realm r, UUID speaker) {
        return role(null, r, speaker);
    }

    public static String role(MinecraftServer server, Polity.Realm r, UUID speaker) {
        if (server != null) {
            var liveRuler = RealmService.ruler(server, r).orElse(null);
            if (liveRuler != null && speaker.equals(liveRuler.id)) return "ruler";
        }
        if (r.origin == Polity.Origin.LEGACY_KINGDOM && server != null && !r.legacyKingdom.isEmpty()) {
            var gov = KingdomsPoliticsApi.get(server).government(r.legacyKingdom);
            if (gov.isPresent()) {
                for (var office : gov.get().offices().values()) {
                    if (!office.holder().id().equals(speaker)) continue;
                    Polity.Role mapped = Authority.legacyRole(office.definitionId());
                    if (mapped == Polity.Role.RULER) return "ruler";
                    if (mapped != null) return "official:" + mapped.name().toLowerCase(Locale.ROOT);
                    return "official:" + office.definitionId();
                }
            }
            return "resident";
        }
        if (r.court.ruler != null && speaker.equals(r.court.ruler.id)) return "ruler";
        if (r.court.regent != null && speaker.equals(r.court.regent.id)) return "regent";
        for (var e : r.court.officials.entrySet())
            if (e.getValue() != null && speaker.equals(e.getValue().id)) return "official:" + e.getKey().name().toLowerCase(Locale.ROOT);
        return "resident";
    }

    public static Optional<Map<String, Object>> context(ServerPlayer viewer, Entity speaker) {
        if (viewer == null || speaker == null || viewer.getServer() == null) return Optional.empty();
        var access = dev.otectus.mcakingdoms.config.McaKingdomsConfig.conversationAccess();
        if (access == dev.otectus.mcakingdoms.config.McaKingdomsConfig.ConversationAccess.OFF) return Optional.empty();
        MinecraftServer server = viewer.getServer();
        RealmState s = RealmService.state(server);
        Polity.Realm r = realmOf(server, s, speaker).orElse(null);
        if (r == null) return Optional.empty();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", 1);
        out.put("realm", r.id.toString());
        out.put("realmName", r.name);
        out.put("speakerRole", role(server, r, speaker.getUUID()));
        boolean resident = RealmService.residenceRealms(viewer).contains(r.id);
        boolean outlaw = JusticeService.outlaw(s, viewer.getUUID(), r.id);
        long favours = s.favors.values().stream().filter(f -> r.id.equals(f.debtorRealm) && viewer.getUUID().equals(f.creditor) && !f.redeemed && s.clock < f.expires).count();
        long open = s.petitions.values().stream().filter(p -> r.id.equals(p.realm) && viewer.getUUID().equals(p.player) && p.status == Conflict.PetitionStatus.OPEN).count();
        out.put("resident", resident);
        out.put("outlaw", outlaw);
        out.put("favours", (int) favours);
        out.put("openPetitions", (int) open);
        out.put("actions", access == dev.otectus.mcakingdoms.config.McaKingdomsConfig.ConversationAccess.READ_ONLY
                ? List.of() : actions(server, s, r, viewer, speaker, outlaw, favours > 0));
        out.put("evidence", evidence(s, r, viewer, resident));
        return Optional.of(out);
    }

    static List<String> actions(RealmState s, Polity.Realm r, ServerPlayer viewer, Entity speaker, boolean outlaw, boolean favour) {
        return actions(null, s, r, viewer, speaker, outlaw, favour);
    }

    static List<String> actions(MinecraftServer server, RealmState s, Polity.Realm r, ServerPlayer viewer, Entity speaker, boolean outlaw, boolean favour) {
        List<String> out = new ArrayList<>();
        if (outlaw) return out;
        boolean court = !role(server, r, speaker.getUUID()).equals("resident");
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

    private static void recordOpInTx(RealmState s, UUID operation, Map<String, Object> result) {
        String encoded = result.get("state") + "|" + result.get("reason") + "|" + result.get("commitment");
        s.conversationOps.put(operation, encoded);
        while (s.conversationOps.size() > MAX_OPERATIONS) {
            s.conversationOps.remove(s.conversationOps.keySet().iterator().next());
        }
    }

    /** One action; repeating {@code operation} returns the first result. Persists effect and receipt atomically in one commit. */
    public static Map<String, Object> act(ServerPlayer viewer, Entity speaker, String action, UUID operation) {
        if (viewer == null || speaker == null || action == null || operation == null)
            return answer("REJECTED", "realm.mcakingdoms.conversation.invalid", "");
        var access = dev.otectus.mcakingdoms.config.McaKingdomsConfig.conversationAccess();
        if (access == dev.otectus.mcakingdoms.config.McaKingdomsConfig.ConversationAccess.OFF)
            return answer("REJECTED", "realm.mcakingdoms.conversation.disabled", "");
        if (access == dev.otectus.mcakingdoms.config.McaKingdomsConfig.ConversationAccess.READ_ONLY)
            return answer("REJECTED", "realm.mcakingdoms.conversation.read_only", "");
        MinecraftServer server = viewer.getServer();
        RealmState read = RealmService.state(server);
        String recorded = read.conversationOps.get(operation);
        if (recorded != null) return decode(recorded);
        Polity.Realm realm = realmOf(server, read, speaker).orElse(null);
        if (realm == null) return answer("REJECTED", "realm.mcakingdoms.view.no_realm", "");
        if (speaker.distanceToSqr(viewer) > 8 * 8) return answer("REJECTED", "realm.mcakingdoms.conversation.too_far", "");
        Map<String, Object> ctx = context(viewer, speaker).orElse(Map.of());
        @SuppressWarnings("unchecked") List<String> allowed = (List<String>) ctx.getOrDefault("actions", List.of());
        if (!allowed.contains(action)) {
            Map<String, Object> denied = answer("REJECTED", Boolean.TRUE.equals(ctx.get("outlaw"))
                    ? "realm.mcakingdoms.petition.refused.outlaw" : "realm.mcakingdoms.conversation.not_allowed", "");
            return remember(server, operation, denied);
        }
        try {
            if (action.equals("accept_job")) {
                final UUID[] acceptedJob = new UUID[1];
                Map<String, Object> res = RealmService.store(server).commit(server, "conversation-job", s -> {
                    String again = s.conversationOps.get(operation);
                    if (again != null) return decode(again);
                    Polity.Realm liveRealm = s.realms.get(realm.id);
                    Society.Job job = liveRealm == null ? null : openJob(s, liveRealm, speaker).orElse(null);
                    if (job == null) throw new Stores.Refusal("realm.mcakingdoms.job.closed", "This job is no longer open.");
                    if (JusticeService.outlaw(s, viewer.getUUID(), job.realm))
                        throw new Stores.Refusal("realm.mcakingdoms.job.outlaw", "Outlaws may not take realm jobs.");
                    job.status = Society.JobStatus.ACCEPTED;
                    job.player = viewer.getUUID();
                    acceptedJob[0] = job.id;
                    Map<String, Object> out = answer("COMMITTED", "realm.mcakingdoms.conversation.job_accepted", "job:" + job.id);
                    recordOpInTx(s, operation, out);
                    return out;
                });
                if (acceptedJob[0] != null) QuestContracts.started(viewer, acceptedJob[0]);
                return res;
            }
            boolean redeem = action.startsWith("redeem_favor:");
            String kindName = action.substring(action.indexOf(':') + 1).toUpperCase(Locale.ROOT);
            Conflict.PetitionKind kind = action.equals("audience") ? Conflict.PetitionKind.AUDIENCE : Conflict.PetitionKind.valueOf(kindName);
            return RealmService.store(server).commit(server, "conversation-petition", s -> {
                String again = s.conversationOps.get(operation);
                if (again != null) return decode(again);
                UUID favorId = null;
                if (redeem) {
                    var favour = RealmPetitions.favor(s, realm.id, viewer.getUUID()).orElse(null);
                    if (favour == null) throw new Stores.Refusal("realm.mcakingdoms.conversation.no_favor", "This realm owes you no favour.");
                    favorId = favour.id;
                }
                Conflict.Petition p = RealmPetitions.file(server, s, realm.id, viewer, kind, "", null, favorId);
                String state = switch (p.status) {
                    case GRANTED -> "COMMITTED";
                    case REFUSED, WITHDRAWN -> "REJECTED";
                    case OPEN -> "PENDING_ACKNOWLEDGEMENT";
                };
                Map<String, Object> out = answer(state, p.reason.isEmpty() ? "realm.mcakingdoms.conversation.petition_heard" : p.reason,
                        p.status == Conflict.PetitionStatus.OPEN ? "petition:" + p.id : "");
                recordOpInTx(s, operation, out);
                return out;
            });
        } catch (Stores.Refusal refused) {
            return remember(server, operation, answer("REJECTED", refused.key, ""));
        } catch (IllegalArgumentException unknown) {
            return remember(server, operation, answer("REJECTED", "realm.mcakingdoms.api.unknown_kind", ""));
        } catch (IllegalStateException unwritable) {
            return answer("BLOCKED", "realm.mcakingdoms.conversation.store_read_only", "");
        }
    }

    static Map<String, Object> answer(String state, String reason, String commitment) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("state", state);
        out.put("reason", reason == null ? "" : reason);
        out.put("commitment", commitment == null ? "" : commitment);
        return out;
    }

    static Map<String, Object> remember(MinecraftServer server, UUID operation, Map<String, Object> result) {
        try {
            RealmService.store(server).commit(server, "conversation-op", s -> {
                recordOpInTx(s, operation, result);
                return null;
            });
        } catch (RuntimeException ignored) { }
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
                    case GRANTED, REFUSED -> "KEPT";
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
