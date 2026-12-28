package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.Admission;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import java.util.*;

/**
 * The one major-event gate (handoff 13), shared by armies, uprisings, covert missions, imposed charters and the Recruits
 * siege hook. A new battle, siege, raid, uprising, forced sovereign transition or hostile covert act starts only when an
 * alive, connected, non-spectating player with server-verified residence, office or service for a participating realm
 * stands within the admission radius in the same dimension. Admission is written durably, with the event's frozen
 * allowed effects and consequence, before anything irreversible happens; from then on the event continues when the
 * player leaves (its area is held loaded by a bounded ticket, re-acquired after a restart) and ends in one committed
 * outcome. The next event needs its own admission. Routine production, taxes, law and planning never pass through here.
 */
public final class EventGate {
    private EventGate() {
    }

    private static final TicketType<ChunkPos> TICKET = TicketType.create("mcakingdoms_event", Comparator.comparingLong(ChunkPos::toLong));
    private static final Map<UUID, Long> LAST_AFFILIATED_SEEN = new java.util.concurrent.ConcurrentHashMap<>();

    public static void clear() {
        LAST_AFFILIATED_SEEN.clear();
    }

    public static MajorEvent prepare(RealmState s, EventClass kind, UUID sponsor, Collection<UUID> parties, String objective, String dimension, BlockPos center,
                                     int radius, Collection<String> allowed, String consequence, UUID ref, String refKind) {
        for (MajorEvent e : s.events.values())
            if (ref != null && ref.equals(e.ref) && (e.status == EventStatus.WAITING || e.status == EventStatus.PREPARING || e.status == EventStatus.ADMITTED)) return e;
        MajorEvent e = new MajorEvent();
        e.id = UUID.randomUUID();
        e.kind = kind;
        e.status = EventStatus.WAITING;
        e.sponsor = sponsor;
        e.parties.addAll(parties);
        if (sponsor != null) e.parties.add(sponsor);
        e.objective = objective;
        e.dimension = dimension;
        e.center = center.asLong();
        e.radius = Math.max(16, Math.min(radius, 128));
        e.allowed.addAll(allowed);
        e.consequence = consequence == null ? "" : consequence;
        e.ref = ref;
        e.refKind = refKind == null ? "" : refKind;
        e.createdAt = s.clock;
        e.seed = e.id.getMostSignificantBits() ^ s.clock;
        e.waiting = "realm.mcakingdoms.event.wait.presence";
        s.events.put(e.id, e);
        return e;
    }

    /** Server-verified affiliation of every online player (never from the client). */
    static List<Admission.Candidate> candidates(MinecraftServer server) {
        List<Admission.Candidate> out = new ArrayList<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            Set<UUID> service = new HashSet<>(RealmService.serviceRealms(server, p.getUUID()));
            // Membership of a native (Recruits) faction team affiliates the player with that faction's side of a native siege.
            if (p.getTeam() != null) service.add(factionParty(p.getTeam().getName()));
            out.add(new Admission.Candidate(p.getUUID(), p.getGameProfile().getName(), p.isAlive(), !p.hasDisconnected(), p.isSpectator(),
                    p.level().dimension().location().toString(), p.getX(), p.getY(), p.getZ(), RealmService.residenceRealms(p),
                    RealmService.officeRealms(server, p.getUUID()), service));
        }
        return out;
    }

    /** The party id standing for a native faction team in events (never a realm id). */
    public static UUID factionParty(String team) {
        return RealmState.stableId("faction-party", team);
    }

    /**
     * The gate for a native siege (Recruits claim warfare): allowed only while an admitted event covers this campaign;
     * otherwise a waiting siege event is prepared (once) so the reason is visible, and the siege is refused for now.
     */
    public static boolean nativeSiege(MinecraftServer server, UUID campaign, UUID settlement, String attackerTeam, String defenderTeam) {
        var store = RealmService.store(server);
        if (!store.writable()) return false;
        RealmState s = store.read();
        for (MajorEvent e : s.events.values()) if (campaign.equals(e.ref) && e.status == EventStatus.ADMITTED) return true;
        boolean waiting = s.events.values().stream().anyMatch(e -> campaign.equals(e.ref) && e.status == EventStatus.WAITING);
        if (!waiting) {
            var view = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).getSettlement(settlement).orElse(null);
            if (view == null) return false;
            List<UUID> parties = new ArrayList<>(List.of(factionParty(attackerTeam), factionParty(defenderTeam)));
            s.sovereignty.entrySet().stream().filter(x -> x.getKey().equals(settlement)).findFirst().ifPresent(x -> parties.add(x.getValue()));
            try {
                store.stage(st -> prepare(st, EventClass.SIEGE, null, parties, "siege:" + view.displayName(), view.dimension().location().toString(), view.anchor(),
                        Math.max(48, view.radius()), List.of("casualties", "occupy"), "native", campaign, "recruits_campaign"));
            } catch (RuntimeException refused) {
                return false;
            }
        }
        return false;
    }

    /** Recorded allies participating in an event: realms in an active charter with a party (overlord defending its vassal). */
    static Set<UUID> allies(RealmState s, MajorEvent e) {
        Set<UUID> out = new HashSet<>();
        for (var c : s.charters.values()) {
            if (c.state != dev.otectus.mcakingdoms.realm.model.Diplomacy.CharterState.ACTIVE) continue;
            if (e.parties.contains(c.vassal)) out.add(c.overlord);
        }
        out.removeAll(e.parties);
        return out;
    }

    /** Admits waiting events whose footprint has an eligible affiliated player; expires stale ones and releases idle tickets. */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        List<Admission.Candidate> candidates = null;
        int radius = RealmConfig.get(RealmConfig.EVENT_RADIUS, Admission.DEFAULT_RADIUS);
        long ticketTicks = RealmConfig.get(RealmConfig.EVENT_TICKET_MINUTES, 12) * 1200L;
        for (MajorEvent e : s.events.values()) {
            if (e.status == EventStatus.WAITING) {
                if (s.clock - e.createdAt > 14 * RealmState.DAY) {
                    e.status = EventStatus.CANCELLED;
                    e.outcome = "realm.mcakingdoms.event.outcome.lapsed";
                    LAST_AFFILIATED_SEEN.remove(e.id);
                    fx.changed();
                    continue;
                }
                if (candidates == null) candidates = candidates(server);
                BlockPos c = BlockPos.of(e.center);
                var found = Admission.eligible(candidates, new Admission.Footprint(e.dimension, c.getX(), c.getY(), c.getZ(), radius), e.parties, allies(s, e));
                if (found.isEmpty()) continue;
                admit(s, e, found.get());
                LAST_AFFILIATED_SEEN.put(e.id, s.clock);
                fx.changed();
                UUID id = e.id;
                fx.later(srv -> hold(srv, RealmService.state(srv).events.get(id)));
            } else if (e.status == EventStatus.ADMITTED) {
                if (e.deadline > 0 && s.clock >= e.deadline && isOrphanedOrNativeSiege(s, e)) {
                    resolve(s, e, "realm.mcakingdoms.event.outcome.lapsed", fx);
                    LAST_AFFILIATED_SEEN.remove(e.id);
                    continue;
                }
                if (!e.ticketHeld) continue;
                if (candidates == null) candidates = candidates(server);
                BlockPos c = BlockPos.of(e.center);
                var found = Admission.eligible(candidates, new Admission.Footprint(e.dimension, c.getX(), c.getY(), c.getZ(), radius), e.parties, allies(s, e));
                if (found.isPresent()) {
                    LAST_AFFILIATED_SEEN.put(e.id, s.clock);
                } else {
                    long lastSeen = Math.max(e.admittedAt, LAST_AFFILIATED_SEEN.getOrDefault(e.id, e.admittedAt));
                    if (s.clock - lastSeen >= ticketTicks) {
                        e.ticketHeld = false;
                        fx.changed();
                        UUID id = e.id;
                        fx.later(srv -> release(srv, RealmService.state(srv).events.get(id)));
                    }
                }
            }
        }
    }

    private static boolean isOrphanedOrNativeSiege(RealmState s, MajorEvent e) {
        if ("recruits_campaign".equals(e.refKind)) return true;
        boolean armyRef = s.armies.values().stream().anyMatch(a -> e.id.equals(a.event) && a.status != ArmyStatus.DISBANDED);
        boolean uprisingRef = s.uprisings.values().stream().anyMatch(u -> e.id.equals(u.event)
                && !"RESOLVED".equals(u.status) && !"CONCEDED".equals(u.status) && !"ENDED".equals(u.status));
        boolean missionRef = s.missions.values().stream().anyMatch(m -> e.id.equals(m.event) && m.stage.ordinal() < MissionStage.RESOLVED.ordinal());
        return !armyRef && !uprisingRef && !missionRef;
    }

    static void admit(RealmState s, MajorEvent e, Admission.Eligible who) {
        var a = new Conflict.Admission();
        a.player = who.candidate().player();
        a.playerName = who.candidate().name();
        a.affiliation = who.affiliation();
        a.party = who.party();
        a.at = s.clock;
        a.distance = who.distance();
        a.dimension = who.candidate().dimension();
        e.admission = a;
        e.status = EventStatus.ADMITTED;
        e.admittedAt = s.clock;
        e.deadline = s.clock + RealmConfig.get(RealmConfig.BATTLE_MINUTES, 10) * 1200L;
        e.waiting = "";
        e.ticketHeld = true;
        s.news(e.sponsor, "realm.mcakingdoms.news.event_admitted", Conflict.Visibility.REALM, "admit|" + e.id, objective(e));
    }

    /** The event's objective as readers see it: the place or person named after its kind's prefix. */
    static String objective(MajorEvent e) {
        int colon = e.objective.indexOf(':');
        return colon < 0 ? e.objective : e.objective.substring(colon + 1);
    }

    /** Holds the event's area loaded (bounded) so it continues after the admitting player leaves. */
    public static void hold(MinecraftServer server, MajorEvent e) {
        if (e == null || e.status != EventStatus.ADMITTED || !e.ticketHeld) return;
        ServerLevel level = TravelService.level(server, e.dimension);
        if (level == null) return;
        ChunkPos chunk = new ChunkPos(BlockPos.of(e.center));
        level.getChunkSource().addRegionTicket(TICKET, chunk, Math.max(1, e.radius / 16), chunk);
    }

    public static void release(MinecraftServer server, MajorEvent e) {
        if (e == null) return;
        ServerLevel level = TravelService.level(server, e.dimension);
        if (level == null) return;
        ChunkPos chunk = new ChunkPos(BlockPos.of(e.center));
        level.getChunkSource().removeRegionTicket(TICKET, chunk, Math.max(1, e.radius / 16), chunk);
        try {
            RealmState s = RealmService.state(server);
            for (MajorEvent other : s.events.values()) {
                if (!Objects.equals(e.id, other.id) && other.status == EventStatus.ADMITTED
                        && other.ticketHeld && Objects.equals(e.dimension, other.dimension)) {
                    hold(server, other);
                }
            }
        } catch (RuntimeException ignored) {
            // RealmStore unavailable during teardown.
        }
    }

    /** After a restart, admitted events whose ticket had not yet expired resume holding their area. */
    public static void resume(MinecraftServer server, RealmState s) {
        for (MajorEvent e : s.events.values()) if (e.status == EventStatus.ADMITTED && e.ticketHeld) hold(server, e);
    }

    /** Ends an admitted event with one committed outcome and lets its area unload. */
    public static void resolve(RealmState s, MajorEvent e, String outcome, Effects fx) {
        if (e.status == EventStatus.RESOLVED || e.status == EventStatus.CANCELLED) return;
        e.status = EventStatus.RESOLVED;
        e.outcome = outcome;
        e.resolvedAt = s.clock;
        e.ticketHeld = false;
        LAST_AFFILIATED_SEEN.remove(e.id);
        fx.changed();
        fx.later(srv -> release(srv, e));
        s.news(e.sponsor, outcome, Conflict.Visibility.REALM, "resolved|" + e.id, objective(e));
    }

    public static void cancel(RealmState s, MajorEvent e, String why, Effects fx) {
        if (e.status == EventStatus.ADMITTED) { resolve(s, e, why, fx); return; }
        e.status = EventStatus.CANCELLED;
        e.outcome = why;
        fx.changed();
    }

    /** Whether an effect was frozen into the event at admission (anything else needs a new event). */
    public static boolean allows(MajorEvent e, String effect) {
        return e != null && e.status == EventStatus.ADMITTED && e.allowed.contains(effect);
    }

    /**
     * The gate for the Recruits siege hook and other native entry points: true only while an admitted event covers the
     * position for one of {@code parties}; otherwise a waiting event is prepared so the reason can be shown.
     */
    public static boolean admittedAt(RealmState s, String dimension, BlockPos pos, EventClass kind) {
        for (MajorEvent e : s.events.values()) {
            if (e.status != EventStatus.ADMITTED || !e.dimension.equals(dimension)) continue;
            if (BlockPos.of(e.center).distSqr(pos) <= (double) e.radius * e.radius * 4 && (kind == null || e.kind == kind)) return true;
        }
        return false;
    }
}
