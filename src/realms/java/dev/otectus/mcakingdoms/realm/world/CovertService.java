package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import dev.otectus.mcakingdoms.realm.model.Justice.Custody;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Covert operations (handoff 15). A mission has a sponsor realm whose spymaster or ruler authorized it, a target the
 * operative actually knows of, real equipment, and physical stages: reach the target, act within reach, and get out.
 * Every hostile act (rescue, sabotage, cargo theft, kidnapping, assassination) is a major event admitted through the
 * gate before it happens; preparation and scouting are not. There is no remote button: a kidnapping needs the operative
 * beside the official, an assassination needs the target to die by the operative's hand, a theft takes only what the
 * operative can carry. Witnesses produce evidence about the operative, never automatically about the sponsor.
 */
public final class CovertService {
    private CovertService() {
    }

    static final int REACH = 6, NEAR = 48;

    // ---- knowledge ----------------------------------------------------------------------------------------------------

    /** Records one dated, sourced fact known to a realm and/or a player; repeating a rumour never upgrades it. */
    public static Knowledge learn(RealmState s, String kind, UUID subjectRealm, UUID about, String claim, Confidence confidence, String provenance,
                                  UUID knownByRealm, UUID knownByPlayer, boolean secret, Object... args) {
        for (Knowledge k : s.knowledge.values()) {
            if (k.kind.equals(kind) && Objects.equals(k.about, about) && k.claim.equals(claim)) {
                if (knownByRealm != null) k.knownByRealms.add(knownByRealm);
                if (knownByPlayer != null) k.knownByPlayers.add(knownByPlayer);
                if (confidence.ordinal() > k.confidence.ordinal() && !provenance.startsWith("rumour")) k.confidence = confidence;
                k.observedAt = s.clock;
                return k;
            }
        }
        Knowledge k = new Knowledge();
        k.id = UUID.randomUUID();
        k.kind = kind;
        k.subjectRealm = subjectRealm;
        k.about = about;
        k.claim = claim;
        for (Object a : args) k.args.add(String.valueOf(a));
        k.provenance = provenance;
        k.observedAt = s.clock;
        k.confidence = confidence;
        k.secret = secret;
        if (knownByRealm != null) k.knownByRealms.add(knownByRealm);
        if (knownByPlayer != null) k.knownByPlayers.add(knownByPlayer);
        k.expires = s.clock + 30 * RealmState.DAY;
        s.knowledge.put(k.id, k);
        while (s.knowledge.size() > RealmState.KNOWLEDGE) s.knowledge.remove(s.knowledge.keySet().iterator().next());
        return k;
    }

    public static boolean knows(RealmState s, UUID player, Set<UUID> realms, String kind, UUID about) {
        for (Knowledge k : s.knowledge.values()) {
            if (!k.kind.equals(kind) || !Objects.equals(k.about, about) || (k.expires >= 0 && s.clock > k.expires)) continue;
            if (k.knownByPlayers.contains(player)) return true;
            for (UUID r : realms) if (k.knownByRealms.contains(r)) return true;
        }
        return false;
    }

    /**
     * Scouting where the player stands: the settlement's realm, its public court, approximate visible strength, whether
     * it keeps an armoury, nearby caravans and the captives held here. Approximate and dated; never exact stock counts.
     */
    public static List<Knowledge> scout(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        var settlement = RealmService.settlementAt(player.serverLevel(), player.blockPosition())
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.covert.scout_outside", "Scout from inside a settlement."));
        var realm = RealmService.realmOf(server, settlement.id()).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.unenrolled", "This settlement is not enrolled in a realm yet."));
        Set<UUID> mine = new HashSet<>(RealmService.residenceRealms(player));
        mine.addAll(RealmService.officeRealms(server, player.getUUID()));
        mine.addAll(RealmService.serviceRealms(server, player.getUUID()));
        UUID reportTo = mine.stream().filter(r -> !r.equals(realm.id)).findFirst().orElse(null);
        var level = player.serverLevel();
        int guards = 0;
        for (Entity e : level.getEntities(player, player.getBoundingBox().inflate(NEAR), x -> x instanceof Villager v && v.isAlive())) {
            String prof = net.minecraft.core.registries.BuiltInRegistries.VILLAGER_PROFESSION.getKey(((Villager) e).getVillagerData().getProfession()).getPath();
            if (prof.equals("guard") || prof.equals("archer")) guards++;
        }
        int approx = guards == 0 ? 0 : guards <= 3 ? 3 : guards <= 8 ? 8 : 15;
        return RealmService.store(server).commit(server, "scout", s -> {
            List<Knowledge> found = new ArrayList<>();
            var r = s.realms.get(realm.id);
            found.add(learn(s, "court", realm.id, realm.id, "realm.mcakingdoms.knowledge.court", Confidence.CONFIRMED, "observation", reportTo, player.getUUID(), false,
                    r.name, RealmService.ruler(server, r).map(p -> p.name).filter(n -> !n.isBlank()).orElse("?")));
            found.add(learn(s, "strength", realm.id, settlement.id(), "realm.mcakingdoms.knowledge.strength", Confidence.REPORTED, "observation", reportTo, player.getUUID(), true,
                    settlement.displayName(), approx));
            if (RealmService.settlementStore(s, settlement.id(), Economy.StoreKind.ARMORY).isPresent())
                found.add(learn(s, "armory", realm.id, settlement.id(), "realm.mcakingdoms.knowledge.armory", Confidence.CONFIRMED, "observation", reportTo, player.getUUID(), true, settlement.displayName()));
            for (Custody k : s.custody.values()) {
                if (!RealmService.active(k) || k.cell == null) continue;
                var cell = s.cells.get(k.cell);
                if (cell != null && settlement.id().equals(cell.settlement))
                    found.add(learn(s, "captive_location", realm.id, k.id, "realm.mcakingdoms.knowledge.captive", Confidence.CONFIRMED, "observation", reportTo, player.getUUID(), true, k.name, settlement.displayName()));
            }
            for (var v : s.caravans.values()) {
                if (v.status != Society.CaravanStatus.TRAVELING && v.status != Society.CaravanStatus.WAITING) continue;
                if (TradeService.position(s, v).distSqr(player.blockPosition()) <= 160 * 160)
                    found.add(learn(s, "caravan", v.fromRealm, v.id, "realm.mcakingdoms.knowledge.caravan", Confidence.CONFIRMED, "observation", reportTo, player.getUUID(), true,
                            Optional.ofNullable(s.realms.get(v.fromRealm)).map(x -> x.name).orElse("?")));
            }
            return found;
        });
    }

    // ---- missions -----------------------------------------------------------------------------------------------------

    /** The realm on whose authority {@code player} may run a covert mission: one where they hold intelligence power, or serve its spymaster. */
    public static Optional<UUID> sponsor(MinecraftServer server, ServerPlayer player) {
        for (UUID r : RealmService.officeRealms(server, player.getUUID())) if (RealmService.can(server, r, player.getUUID(), Polity.Power.INTELLIGENCE)) return Optional.of(r);
        RealmState s = RealmService.state(server);
        for (UUID r : RealmService.residenceRealms(player)) {
            var realm = s.realms.get(r);
            if (realm != null && realm.court.officials.containsKey(Polity.Role.SPYMASTER)) return Optional.of(r);
        }
        for (var j : s.jobs.values()) if (player.getUUID().equals(j.player) && j.status == Society.JobStatus.ACCEPTED && j.kind == Society.JobKind.RESCUE) return Optional.of(j.realm);
        return Optional.empty();
    }

    /** Realms a sponsor may act against: not itself, its liege, its vassals or a realm it shares an active charter with. */
    static boolean hostileTarget(RealmState s, UUID sponsor, UUID target) {
        if (sponsor.equals(target)) return false;
        var sr = s.realms.get(sponsor);
        var tr = s.realms.get(target);
        if (sr == null || tr == null) return false;
        return !Objects.equals(sr.liege, target) && !Objects.equals(tr.liege, sponsor);
    }

    public static Mission plan(ServerPlayer player, MissionType type, Target target) {
        MinecraftServer server = player.getServer();
        if (!RealmConfig.get(RealmConfig.MISSIONS, true)) throw new Stores.Refusal("realm.mcakingdoms.covert.disabled", "Covert operations are off on this server.");
        UUID sponsor = sponsor(server, player).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.covert.no_sponsor",
                "No realm has authorized you: hold an intelligence office, live in a realm with a spymaster, or accept a rescue contract."));
        return RealmService.store(server).commit(server, "mission", s -> {
            if (type != MissionType.RESCUE && type != MissionType.SCOUTING && !hostileTarget(s, sponsor, target.realm))
                throw new Stores.Refusal("realm.mcakingdoms.covert.not_hostile", "Your realm will not act against its own liege, vassal or itself.");
            Set<UUID> sponsorRealms = Set.of(sponsor);
            String knowledge = switch (type) {
                case RESCUE -> "captive_location";
                case SABOTAGE -> "armory";
                case CARGO_THEFT -> "caravan";
                case KIDNAPPING, ASSASSINATION -> "court";
                case SCOUTING -> "";
            };
            UUID about = type == MissionType.KIDNAPPING || type == MissionType.ASSASSINATION ? target.realm : target.id;
            if (!knowledge.isEmpty() && !knows(s, player.getUUID(), sponsorRealms, knowledge, about))
                throw new Stores.Refusal("realm.mcakingdoms.covert.unknown_target", "You know nothing reliable about that target yet. Scout it first.");
            if ((type == MissionType.KIDNAPPING || type == MissionType.ASSASSINATION)) {
                var p = s.people.get(target.id);
                if (p != null && !p.adult) throw new Stores.Refusal("realm.mcakingdoms.covert.minor", "Children are never targets.");
                if (!PopulationService.isOfficial(s, target.id) && s.realms.values().stream().noneMatch(r -> RealmService.roles(server, r, target.id).size() > 0))
                    throw new Stores.Refusal("realm.mcakingdoms.covert.not_figure", "Only political or military figures can be targeted, never ordinary civilians.");
            }
            for (Mission m : s.missions.values())
                if (m.operatives.contains(player.getUUID()) && m.stage.ordinal() < MissionStage.RESOLVED.ordinal())
                    throw new Stores.Refusal("realm.mcakingdoms.covert.busy", "Finish or abort your current mission first.");
            Mission m = new Mission();
            m.id = UUID.randomUUID();
            m.type = type;
            m.sponsor = sponsor;
            var spymaster = s.realms.get(sponsor).court.officials.get(Polity.Role.SPYMASTER);
            m.handler = spymaster == null ? player.getGameProfile().getName() : spymaster.name;
            m.operatives.add(player.getUUID());
            m.target = target;
            m.target.seenAt = s.clock;
            m.stage = MissionStage.TRAVELING;
            m.seed = m.id.getLeastSignificantBits();
            m.createdAt = s.clock;
            m.stageSince = s.clock;
            var def = definition(type);
            m.deadline = s.clock + def.map(RealmDefinitions.MissionDef::deadlineTicks).orElse(3 * RealmState.DAY);
            def.ifPresent(d -> m.equipment = Stack.copyAll(d.equipment()));
            m.knownFacts.add("target known through " + knowledge);
            s.missions.put(m.id, m);
            return m;
        });
    }

    static Optional<RealmDefinitions.MissionDef> definition(MissionType type) {
        return RealmDefinitions.active().missions().values().stream().filter(d -> d.type() == type).findFirst();
    }

    static EventClass eventClass(MissionType type) {
        return switch (type) {
            case RESCUE -> EventClass.ARMED_RESCUE;
            case SABOTAGE -> EventClass.SABOTAGE;
            case CARGO_THEFT -> EventClass.CARGO_SEIZURE;
            case KIDNAPPING -> EventClass.KIDNAPPING;
            case ASSASSINATION -> EventClass.ASSASSINATION;
            case SCOUTING -> null;
        };
    }

    /**
     * The operative acts at the target. Requires reach and the declared equipment, then admission (the operative's own
     * service affiliation, verified by the server, satisfies it when they are there). Returns the mission.
     */
    public static Mission act(ServerPlayer player, UUID missionId) {
        MinecraftServer server = player.getServer();
        RealmState state = RealmService.state(server);
        Mission view = state.missions.get(missionId);
        if (view == null || !view.operatives.contains(player.getUUID()) || view.stage.ordinal() >= MissionStage.RESOLVED.ordinal())
            throw new Stores.Refusal("realm.mcakingdoms.covert.not_yours", "That mission is not yours or has ended.");
        if (!Stack.contains(RealmItems.inventory(player.getInventory()), view.equipment))
            throw new Stores.Refusal("realm.mcakingdoms.covert.equipment", "You lack the equipment this operation needs: %s.", RealmItems.describe(view.equipment));
        ServerLevel level = player.serverLevel();
        Entity targetEntity = view.target.id == null ? null : level.getEntity(view.target.id);
        BlockPos at = switch (view.type) {
            case CARGO_THEFT -> Optional.ofNullable(state.caravans.get(view.target.id)).map(v -> TradeService.position(state, v)).orElse(BlockPos.ZERO);
            case SABOTAGE -> BlockPos.of(view.target.pos);
            case RESCUE -> Optional.ofNullable(state.custody.get(view.target.id)).map(k -> BlockPos.of(k.pos)).orElse(BlockPos.ZERO);
            default -> targetEntity == null ? BlockPos.ZERO : targetEntity.blockPosition();
        };
        int reach = view.type == MissionType.CARGO_THEFT ? 16 : REACH;
        if (view.type == MissionType.ASSASSINATION) throw new Stores.Refusal("realm.mcakingdoms.covert.assassination_physical", "An assassination is not an action here: confront the target yourself. The gate admits it when you are close.");
        if (at.equals(BlockPos.ZERO) || player.blockPosition().distSqr(at) > (double) reach * reach)
            throw new Stores.Refusal("realm.mcakingdoms.covert.too_far", "You must be within %s blocks of the target to act.", reach);
        Mission done = RealmService.store(server).commit(server, "mission-act", s -> {
            Mission m = s.missions.get(missionId);
            MajorEvent e = admitNow(server, s, m, player, at);
            Effects fx = new Effects();
            switch (m.type) {
                case RESCUE -> {
                    Custody k = s.custody.get(m.target.id);
                    if (k == null || k.status != Justice.CustodyStatus.DETAINED) throw new Stores.Refusal("realm.mcakingdoms.covert.no_captive", "The captive is no longer held there.");
                    k.status = Justice.CustodyStatus.ESCORTED;
                    k.escort = player.getUUID();
                    k.mission = m.id;
                    if (k.cell != null) { var cell = s.cells.get(k.cell); if (cell != null) cell.occupant = null; }
                    k.history.add(s.clock + " freed from the cell by an operative");
                    m.custody = k.id;
                    m.stage = MissionStage.EXTRACTING;
                }
                case KIDNAPPING -> {
                    Society.Person p = person(s, m.target.id);
                    UUID home = p == null ? m.target.realm : s.sovereignty.get(p.settlement);
                    Custody k = JusticeService.capture(s, m.target.id, m.target.name, m.sponsor, home, p == null ? null : p.settlement, Justice.Basis.KIDNAPPED, player.getUUID(), m.id, e.id);
                    m.custody = k.id;
                    m.stage = MissionStage.EXTRACTING;
                    s.news(home, "realm.mcakingdoms.news.abducted", Visibility.PUBLIC, "abduct|" + k.id, m.target.name);
                }
                case SABOTAGE -> {
                    Economy.Store armory = s.stores.get(m.target.id);
                    if (armory == null) throw new Stores.Refusal("realm.mcakingdoms.covert.no_target", "The target no longer exists.");
                    List<Stack> ruined = new ArrayList<>();
                    for (Stack st : Stores.available(armory)) {
                        if (!WarService.weapon(st) && !WarService.armour(st) && !st.item.equals("minecraft:arrow")) continue;
                        long n = Math.max(1, st.count / 4);
                        Stack.merge(ruined, List.of(st.withCount(n)));
                    }
                    if (!ruined.isEmpty()) Stores.take(armory, ruined);
                    s.record(armory.realm, Economy.LedgerKind.SABOTAGE, "armory", "destroyed", ruined, 0, "", m.id, "sabotage");
                    m.stage = MissionStage.EXTRACTING;
                    m.outcome = "realm.mcakingdoms.covert.outcome.sabotaged";
                    s.news(armory.realm, "realm.mcakingdoms.news.sabotage", Visibility.REALM, "sab|" + m.id, Stack.totalCount(ruined));
                    EventGate.resolve(s, e, m.outcome, fx);
                }
                case CARGO_THEFT -> {
                    var v = s.caravans.get(m.target.id);
                    if (v == null || v.cargo.isEmpty()) throw new Stores.Refusal("realm.mcakingdoms.covert.no_target", "The target no longer exists.");
                    if (!dev.otectus.mcakingdoms.persistence.PlayerEvidence.room(player))
                        throw new Stores.Refusal("realm.mcakingdoms.custody.too_many_pending", "You have too many transfers waiting for your next save; wait a moment.");
                    long free = player.getInventory().items.stream().filter(net.minecraft.world.item.ItemStack::isEmpty).count();
                    List<Stack> taken = TradeService.steal(s, v, free);
                    if (!taken.isEmpty() && (!RealmItems.representable(taken) || !RealmItems.fits(player.getInventory(), taken)))
                        throw new Stores.Refusal("realm.mcakingdoms.custody.no_room", "Make room in your inventory first.");
                    Economy.Store pocket = pocket(s, m, player.getUUID());
                    Stores.put(pocket, taken);
                    m.carried = Stack.copyAll(taken);
                    m.stage = MissionStage.EXTRACTING;
                    m.outcome = "realm.mcakingdoms.covert.outcome.stolen";
                    s.record(v.fromRealm, Economy.LedgerKind.THEFT, "caravan:" + v.id, "unknown", taken, 0, "", m.id, "cargo stolen in transit");
                    learn(s, "missing_shipment", v.fromRealm, v.id, "realm.mcakingdoms.knowledge.missing_shipment", Confidence.CONFIRMED, "manifest", v.fromRealm, null, false, Stack.totalCount(taken));
                    // The owner opens a recovery job for what is missing (funded if it can be).
                    JobService.offer(s, v.toRealm != null && v.status != Society.CaravanStatus.LOST ? v.fromRealm : v.fromRealm, v.fromSettlement, Society.JobKind.RECOVER_CARGO, v.id, "caravan",
                            taken, Math.max(1, Stack.totalCount(taken) / 8), "realm.mcakingdoms.job.title.recover", "realm.mcakingdoms.job.detail.recover", 6 * RealmState.DAY);
                    EventGate.resolve(s, e, m.outcome, fx);
                }
                default -> { }
            }
            witnesses(s, level, player, m);
            m.stageSince = s.clock;
            m.event = e.id;
            return m;
        });
        RealmItems.remove(player.getInventory(), done.equipment);
        if (done.type == MissionType.CARGO_THEFT && !done.carried.isEmpty()) {
            Economy.Store pocket = RealmService.state(server).stores.get(RealmState.stableId("pocket", done.id.toString()));
            if (pocket != null) CustodyService.withdraw(player, pocket.id, done.carried, "MISSION:" + done.id, done.id);
        }
        return done;
    }

    static Society.Person person(RealmState s, UUID id) {
        return s.people.get(id);
    }

    /** A temporary store holding what an operative took, so the hand-over to their inventory follows the evidence protocol. */
    static Economy.Store pocket(RealmState s, Mission m, UUID player) {
        UUID id = RealmState.stableId("pocket", m.id.toString());
        return s.stores.computeIfAbsent(id, k -> {
            Economy.Store st = new Economy.Store();
            st.id = k;
            st.kind = Economy.StoreKind.BELONGINGS;
            st.ownerKind = Economy.OwnerKind.PLAYER;
            st.owner = player;
            st.name = "mission";
            st.slots = 36;
            st.anchorPresent = false;
            return st;
        });
    }

    /** Admits the mission's hostile act now, with the operative's verified affiliation, or refuses with the reason. */
    static MajorEvent admitNow(MinecraftServer server, RealmState s, Mission m, ServerPlayer operative, BlockPos at) {
        MajorEvent e = EventGate.prepare(s, eventClass(m.type), m.sponsor, m.target.realm == null ? List.of() : List.of(m.target.realm), "mission:" + m.type.name().toLowerCase(Locale.ROOT),
                operative.level().dimension().location().toString(), at, 32, List.of(m.type.name().toLowerCase(Locale.ROOT)), "", m.id, "mission");
        if (e.status == EventStatus.ADMITTED) return e;
        var candidates = EventGate.candidates(server);
        var found = dev.otectus.mcakingdoms.realm.model.Admission.eligible(candidates, new dev.otectus.mcakingdoms.realm.model.Admission.Footprint(e.dimension, at.getX(), at.getY(), at.getZ(), RealmConfig.get(RealmConfig.EVENT_RADIUS, 192)), e.parties, Set.of());
        if (found.isEmpty()) throw new Stores.Refusal("realm.mcakingdoms.covert.not_admitted", "This act cannot begin: no player affiliated with a party is close enough.");
        EventGate.admit(s, e, found.get());
        m.stage = MissionStage.EXECUTING;
        return e;
    }

    /** Villagers who saw the operative act become witnesses: the target realm learns who acted, not who sent them. */
    static void witnesses(RealmState s, ServerLevel level, ServerPlayer operative, Mission m) {
        int seen = 0;
        for (Entity e : level.getEntities(operative, operative.getBoundingBox().inflate(16), x -> x instanceof Villager v && v.isAlive() && !v.isBaby())) {
            if (((LivingEntity) e).hasLineOfSight(operative)) seen++;
        }
        if (seen == 0 || m.target.realm == null) return;
        m.exposed = true;
        learn(s, "operative", m.target.realm, operative.getUUID(), "realm.mcakingdoms.knowledge.operative_seen", Confidence.CONFIRMED, "witnesses:" + seen, m.target.realm, null, false,
                operative.getGameProfile().getName(), m.type.name().toLowerCase(Locale.ROOT));
        applyExposureConsequences(level.getServer(), s, m.target.realm, operative.getUUID(), operative.getGameProfile().getName(), m);
    }

    /**
     * Applies SPEC-10 / LR-12 exposure consequences when {@code law.covertConsequences=true}:
     * - Named warrant in target realm, -25 faction standing, and surrender/restitution/appeal notice if agent identified.
     * - 20-day diplomatic incident usable as war cause (never revealing the hidden sponsor to players).
     * - If agent is unidentified (null), records only the diplomatic incident.
     */
    public static void applyExposureConsequences(
            MinecraftServer server, RealmState s, UUID targetRealmId, UUID operativeId, String operativeName, Mission m) {
        if (s == null || targetRealmId == null || m == null) return;
        if (!RealmConfig.get(RealmConfig.COVERT_CONSEQUENCES, true)) return;
        Polity.Realm targetRealm = s.realms.get(targetRealmId);
        if (targetRealm == null) return;

        // 1. Always record a 20-day diplomatic incident when a realm sponsored the mission (never leaking hidden sponsor).
        long incidentUntil = s.clock + 20L * RealmState.DAY;
        if (m.sponsor != null && !m.sponsor.equals(targetRealmId)) {
            s.cursors.put("covert_incident|" + targetRealmId + "|" + m.sponsor, incidentUntil);
            s.cursors.put("provocation|" + targetRealmId + "|" + m.sponsor, incidentUntil);
        }

        // 2. If agent could not be identified, record only the incident (SPEC-10).
        if (operativeId == null) {
            s.news(targetRealmId, "realm.mcakingdoms.news.covert_incident", Visibility.REALM,
                    "cov-inc|" + m.id, targetRealm.name, m.type.name().toLowerCase(Locale.ROOT));
            return;
        }

        // 3. Issue a named arrest warrant in the target realm (once per mission).
        UUID warrantId = RealmState.stableId("covert_warrant", m.id.toString());
        if (!s.warrants.containsKey(warrantId)) {
            Justice.Warrant w = new Justice.Warrant();
            w.id = warrantId;
            w.realm = targetRealmId;
            w.subject = operativeId;
            w.subjectName = operativeName == null ? "" : operativeName;
            w.kind = Justice.WarrantKind.ARREST;
            w.ceiling = 25L;
            w.issuedAt = s.clock;
            w.expiresAt = incidentUntil;
            w.reviewAt = s.clock + 3L * RealmState.DAY;
            w.status = Justice.WarrantStatus.ACTIVE;
            w.authority = targetRealm.name;
            w.reason = "realm.mcakingdoms.warrant.covert_exposure";
            s.warrants.put(w.id, w);
        }

        // 4. Send one legal notice offering surrender, restitution, or appeal.
        Fiscal.notice(s, operativeId, targetRealmId, "realm.mcakingdoms.notice.covert_exposed",
                warrantId, targetRealm.name, m.type.name().toLowerCase(Locale.ROOT));

        // 5. Apply standing penalty via data-driven StandingRules (receipt-idempotent per mission ID, SPEC-14).
        if (server != null) {
            String kingdomId = RealmService.kingdomIdOf(s, targetRealmId);
            UUID receipt = RealmState.stableId("covert_standing", m.id.toString());
            dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                    server, "mcakingdoms:covert_exposed", operativeId, kingdomId, receipt);
        }
    }

    /** An assassination target died at the operative's hand: genuine death, recorded once; succession follows existing law. */
    public static void killed(RealmState s, UUID victim, UUID killer, Effects fx) {
        for (Mission m : s.missions.values()) {
            if (m.type != MissionType.ASSASSINATION || m.stage.ordinal() >= MissionStage.RESOLVED.ordinal() || !victim.equals(m.target.id)) continue;
            if (killer == null || !m.operatives.contains(killer)) continue;
            m.stage = MissionStage.EXTRACTING;
            m.outcome = "realm.mcakingdoms.covert.outcome.killed";
            m.stageSince = s.clock;
            MajorEvent e = m.event == null ? null : s.events.get(m.event);
            if (e != null) EventGate.resolve(s, e, m.outcome, fx);
            Society.Person p = s.people.get(victim);
            if (p != null) p.status = Society.PersonStatus.DECEASED;
            s.news(m.target.realm, "realm.mcakingdoms.news.assassinated", Visibility.PUBLIC, "assass|" + victim, m.target.name);
            fx.changed();
        }
        for (Mission m : s.missions.values()) {
            if (m.stage.ordinal() >= MissionStage.RESOLVED.ordinal() || !m.operatives.contains(victim)) continue;
            m.stage = MissionStage.FAILED;
            m.outcome = "realm.mcakingdoms.covert.outcome.operative_fell";
            if (m.event != null) {
                MajorEvent e = s.events.get(m.event);
                if (e != null) EventGate.resolve(s, e, m.outcome, fx);
            }
            if (m.custody != null) { var k = s.custody.get(m.custody); if (k != null && k.status == Justice.CustodyStatus.ESCORTED) JusticeService.escaped(s, k, "escort fell"); }
            fx.changed();
        }
    }

    /**
     * Each pass: assassination missions get admitted when the operative is near the target (the strike itself is the
     * operative's own); extraction succeeds once the operative has left the target realm's settlements; deadlines fail.
     */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        for (Mission m : s.missions.values()) {
            if (m.stage.ordinal() >= MissionStage.RESOLVED.ordinal()) continue;
            UUID op = m.operatives.stream().findFirst().orElse(null);
            ServerPlayer operative = op == null ? null : server.getPlayerList().getPlayer(op);
            if (s.clock > m.deadline && m.stage != MissionStage.EXTRACTING) {
                m.stage = MissionStage.FAILED;
                m.outcome = "realm.mcakingdoms.covert.outcome.timed_out";
                if (m.event != null) {
                    MajorEvent e = s.events.get(m.event);
                    if (e != null) EventGate.resolve(s, e, m.outcome, fx);
                }
                fx.changed();
                continue;
            }
            if (operative == null) continue;
            if (m.type == MissionType.ASSASSINATION && m.stage == MissionStage.TRAVELING) {
                Entity target = operative.serverLevel().getEntity(m.target.id);
                if (target != null && target.distanceTo(operative) <= 24) {
                    try {
                        MajorEvent e = admitNow(server, s, m, operative, target.blockPosition());
                        m.event = e.id;
                        m.stage = MissionStage.EXECUTING;
                        m.stageSince = s.clock;
                        fx.changed();
                    } catch (Stores.Refusal waiting) { m.reason = waiting.key; }
                }
            }
            if (m.type == MissionType.ASSASSINATION && m.stage == MissionStage.EXECUTING && s.clock - m.stageSince > 6_000) {
                m.stage = MissionStage.ABORTED;
                m.outcome = "realm.mcakingdoms.covert.outcome.window_closed";
                MajorEvent e = m.event == null ? null : s.events.get(m.event);
                if (e != null) EventGate.resolve(s, e, m.outcome, fx);
                fx.changed();
            }
            if (m.stage == MissionStage.EXTRACTING && m.custody == null) {
                var here = RealmService.realmAt(operative.serverLevel(), operative.blockPosition());
                if (here.isEmpty() || !here.get().id.equals(m.target.realm)) {
                    m.stage = MissionStage.RESOLVED;
                    if (m.outcome.isEmpty()) m.outcome = "realm.mcakingdoms.covert.outcome.extracted";
                    s.news(m.sponsor, "realm.mcakingdoms.news.mission_done", Visibility.PRIVATE, "mission|" + m.id, m.type.name().toLowerCase(Locale.ROOT));
                    s.news.get(s.news.size() - 1).audience.addAll(m.operatives);
                    fx.changed();
                }
            }
        }
    }

    public static void abort(ServerPlayer player, UUID missionId) {
        MinecraftServer server = player.getServer();
        MajorEvent releaseEvent = RealmService.store(server).commit(server, "mission-abort", s -> {
            Mission m = s.missions.get(missionId);
            if (m == null || !m.operatives.contains(player.getUUID())) throw new Stores.Refusal("realm.mcakingdoms.covert.not_yours", "That mission is not yours or has ended.");
            if (m.stage.ordinal() >= MissionStage.RESOLVED.ordinal()) return null;
            m.stage = MissionStage.ABORTED;
            m.outcome = "realm.mcakingdoms.covert.outcome.aborted";
            if (m.custody != null) { var k = s.custody.get(m.custody); if (k != null && k.status == Justice.CustodyStatus.ESCORTED) JusticeService.escaped(s, k, "operative let them go"); }
            if (m.event != null) {
                MajorEvent e = s.events.get(m.event);
                if (e != null && e.status == EventStatus.ADMITTED) {
                    e.status = EventStatus.RESOLVED;
                    e.outcome = m.outcome;
                    e.resolvedAt = s.clock;
                    e.ticketHeld = false;
                    return e;
                }
            }
            return null;
        });
        if (releaseEvent != null) EventGate.release(server, releaseEvent);
    }

    static void custodyLost(RealmState s, Custody k, Effects fx) {
        if (k.mission == null) return;
        Mission m = s.missions.get(k.mission);
        if (m != null && m.stage.ordinal() < MissionStage.RESOLVED.ordinal()) {
            m.stage = MissionStage.FAILED;
            m.outcome = "realm.mcakingdoms.covert.outcome.lost_custody";
            if (m.event != null) {
                MajorEvent e = s.events.get(m.event);
                if (e != null) EventGate.resolve(s, e, m.outcome, fx);
            }
        }
    }

    static void custodyDelivered(RealmState s, Custody k, Effects fx) {
        if (k.mission == null) return;
        Mission m = s.missions.get(k.mission);
        if (m == null || m.stage.ordinal() >= MissionStage.RESOLVED.ordinal()) return;
        m.stage = MissionStage.RESOLVED;
        m.outcome = m.type == MissionType.RESCUE ? "realm.mcakingdoms.covert.outcome.rescued" : "realm.mcakingdoms.covert.outcome.detained";
        MajorEvent e = m.event == null ? null : s.events.get(m.event);
        if (e != null) EventGate.resolve(s, e, m.outcome, fx);
        for (var j : s.jobs.values()) if (j.kind == Society.JobKind.RESCUE && k.id.equals(j.ref) && j.status == Society.JobStatus.ACCEPTED) { j.status = Society.JobStatus.COMPLETED; j.delivered = 1; }
        if (m.type == MissionType.RESCUE) s.news(k.homeRealm, "realm.mcakingdoms.news.rescued", Visibility.PUBLIC, "rescued|" + k.id, k.name);
    }

    static boolean isRescue(RealmState s, Custody k) {
        Mission m = k.mission == null ? null : s.missions.get(k.mission);
        return m != null && m.type == MissionType.RESCUE && m.sponsor != null;
    }

    /** The realm a rescued captive is safe in: their own, or the rescue's sponsor. */
    static boolean safeFor(RealmState s, Custody k, UUID realm) {
        Mission m = k.mission == null ? null : s.missions.get(k.mission);
        return realm.equals(k.homeRealm) || (m != null && realm.equals(m.sponsor));
    }

    public static Optional<String> name(MinecraftServer server, UUID settlement) {
        return McaKingdomsApi.get(server).getSettlement(settlement).map(v -> v.displayName());
    }
}
