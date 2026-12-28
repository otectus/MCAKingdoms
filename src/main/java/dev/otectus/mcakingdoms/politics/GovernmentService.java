package dev.otectus.mcakingdoms.politics;

import dev.otectus.mcakingdoms.interaction.Keyed;

import dev.otectus.mcakingdoms.api.*;
import dev.otectus.mcakingdoms.api.event.*;
import dev.otectus.mcakingdoms.api.politics.*;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition.*;
import dev.otectus.mcakingdoms.api.townstead.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.fml.ModList;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;

/** All mutations share one authenticated, revision-checked copy-on-write transaction path. */
public final class GovernmentService implements PoliticalService {
    private static final String LEADER = "mcakingdoms:leader";
    /** Replay receipts are kept for one game day; the expectedRevision check still rejects any later resend. */
    static final long RECEIPT_RETENTION = 24_000L;
    static final int RECEIPT_CAPACITY = 8192, RECEIPT_PRUNE_BATCH = 256;
    private final MinecraftServer server;
    private final KingdomsService kingdoms;
    private final PoliticalDefinitions definitions;
    private final PoliticalSavedData data;
    /** Who governs each kingdom's crown (C2): this mod, or MCA Capitals for the kingdoms it governs. */
    private final java.util.function.Function<String, Sovereignty> sovereignty;
    private final java.util.function.Predicate<UUID> knownPlayer;
    private final java.util.function.BooleanSupplier openFounding;
    private final java.util.function.BooleanSupplier institutionalServices;
    /** Most deadline transitions each maintenance pass commits per domain (agreements, petitions, elections, regencies). */
    static final int MAINTENANCE_BUDGET = 8;
    public static final long OFFER_EXPIRY_TICKS = 72_000L;
    public static final long DRAFT_EXPIRY_TICKS = 72_000L;
    public static final long ASSIGNMENT_EXPIRY_TICKS = 72_000L;

    public static long configuredOfferExpiryTicks() {
        try {
            return Math.max(1_200L, dev.otectus.mcakingdoms.config.McaKingdomsConfig.OFFER_EXPIRY_TICKS.get());
        } catch (IllegalStateException | NullPointerException unloaded) {
            return OFFER_EXPIRY_TICKS;
        }
    }

    public static long configuredAgreementProposalTicks() {
        try {
            return Math.max(24_000L, dev.otectus.mcakingdoms.config.McaKingdomsConfig.AGREEMENT_PROPOSAL_TICKS.get());
        } catch (IllegalStateException | NullPointerException unloaded) {
            return 720_000L;
        }
    }
    private static final Set<String> BUNDLED_CHARTERS = Set.of(
            "mcakingdoms:anemosia_charter", "mcakingdoms:lunari_charter", "mcakingdoms:madera_charter",
            "mcakingdoms:serenum_charter", "mcakingdoms:shimaguni_charter", "mcakingdoms:yew_charter");
    private final java.util.Deque<LivingDeathEvent> pendingDeaths = new java.util.ArrayDeque<>();
    /** Last evaluated proposal revision for civilian NPC agreement responses, preventing duplicate evaluation per revision. */
    private final Map<UUID, Long> evaluatedNpcProposals = new HashMap<>();
    private long lastConcernTick = -1L;
    private long lastClericalTick = -1L;
    public GovernmentService(MinecraftServer server, KingdomsService kingdoms, PoliticalDefinitions definitions) {
        this(server, kingdoms, definitions, PoliticalSavedData.get(server), false);
    }
    GovernmentService(MinecraftServer server, KingdomsService kingdoms, PoliticalDefinitions definitions,
                      PoliticalSavedData data, boolean conflict) {
        this(server, kingdoms, definitions, data, conflict, id -> server.getPlayerList().getPlayer(id) != null
                || server.getProfileCache() != null && server.getProfileCache().get(id).isPresent());
    }
    /** A service over {@code data} with an explicit known-player test; used by GameTests outside this package. */
    public GovernmentService(MinecraftServer server, KingdomsService kingdoms, PoliticalDefinitions definitions,
                      PoliticalSavedData data, boolean conflict, java.util.function.Predicate<UUID> knownPlayer) {
        this(server, kingdoms, definitions, data, conflict, knownPlayer,
                () -> dev.otectus.mcakingdoms.civic.CivicConfig.INSTITUTIONAL_SERVICES.get());
    }
    GovernmentService(MinecraftServer server, KingdomsService kingdoms, PoliticalDefinitions definitions,
                      PoliticalSavedData data, boolean conflict, java.util.function.Predicate<UUID> knownPlayer,
                      java.util.function.BooleanSupplier institutionalServices) {
        this(server, kingdoms, definitions, data, conflict, knownPlayer, institutionalServices,
                () -> dev.otectus.mcakingdoms.config.McaKingdomsConfig.OPEN_FOUNDING.get());
    }
    /** {@code openFounding} is the {@code politics.openFounding} setting; tests pass a fixed value instead of rewriting the config file. */
    GovernmentService(MinecraftServer server, KingdomsService kingdoms, PoliticalDefinitions definitions,
                      PoliticalSavedData data, boolean conflict, java.util.function.Predicate<UUID> knownPlayer,
                      java.util.function.BooleanSupplier institutionalServices, java.util.function.BooleanSupplier openFounding) {
        this.server = server; this.kingdoms = kingdoms; this.definitions = definitions;
        this.data = data; this.knownPlayer = knownPlayer;
        // conflict = true is the legacy all-read-only answer (tests and the ALL_READ_ONLY setting); otherwise per kingdom.
        this.sovereignty = conflict ? kingdom -> new Sovereignty(Sovereignty.Mode.UNSUPPORTED, "politics.mcakingdoms.sovereignty.capitals_all_read_only")
                : kingdom -> dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).sovereignty(kingdom);
        this.institutionalServices = institutionalServices; this.openFounding = openFounding;
    }
    private void thread() { if (!server.isSameThread()) throw new IllegalStateException("Politics requires the server thread"); }
    @Override public long revision() { thread(); return data.records().revision; }
    @Override public Optional<Government> government(String kingdom) {
        thread(); Objects.requireNonNull(kingdom); return Optional.ofNullable(data.records().governments.get(kingdom));
    }
    @Override public boolean isProfileAvailable(String definitionId) {
        thread();
        return definitionId != null && definitions.available(definitionId);
    }
    @Override public boolean isRegencyActive(String kingdom) {
        thread();
        return kingdom != null && activeRegency(kingdom);
    }
    @Override public Optional<Result> receipt(ServerPlayer actor, UUID requestId) {
        thread(); check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Receipt value = data.records().receipts.get(Objects.requireNonNull(requestId));
        return value != null && value.actor().equals(actor.getUUID()) ? Optional.of(value.result()) : Optional.empty();
    }
    @Override public List<ElectionView> elections(ServerPlayer viewer,int offset,int limit) {
        thread();check(offset>=0&&offset<=100000&&limit>0&&limit<=64,Keyed.text("politics.mcakingdoms.refusal.invalid_page","That page is not valid."));
        return data.records().elections.keySet().stream().sorted().map(id->election(viewer,id)).flatMap(Optional::stream).skip(offset).limit(limit).toList();
    }
    @Override public Optional<Rule> transitionRule(String kingdom) { thread(); return Optional.ofNullable(data.records().transitionRules.get(kingdom)); }
    @Override public Optional<Regency> regency(String kingdom) { thread(); return Optional.ofNullable(data.records().regencies.get(kingdom)); }
    @Override public Optional<ElectionView> election(ServerPlayer viewer, UUID id) {
        thread(); check(viewer.getServer() == server && !viewer.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Election value = data.records().elections.get(id); if (value == null) return Optional.empty();
        Government government = data.records().governments.get(value.kingdom()); boolean eligible = value.electorate().contains(viewer.getUUID());
        if (!eligible && !viewer.hasPermissions(2) && !permitted(viewer, government, Permission.APPOINT)) return Optional.empty();
        return Optional.of(new ElectionView(value.id(), value.kingdom(), value.candidates(), value.state(), value.electorate().size(), value.ballots().size(),
                eligible, value.ballots().containsKey(viewer.getUUID()), value.deadline(), value.graceUntil(), value.revision(), Optional.ofNullable(value.winner())));
    }

    @Override public Result adoptTransitionRule(ServerPlayer actor,UUID request,long expected,String kingdom,Rule rule) {
        Objects.requireNonNull(rule); return transition(actor, request, expected, kingdom, Action.ADOPT_TRANSITION_RULE, PoliticalSavedData.JSON.toJson(rule), state -> {
            Government government = state.governments.get(kingdom); authorize(actor, government, Permission.APPOINT);
            check(government.offices().get(LEADER) != null && government.offices().get(LEADER).holder().equals(new Person(actor.getUUID(), Kind.PLAYER)),
                    "politics.mcakingdoms.refusal.leader_only_rules");
            check(state.elections.values().stream().noneMatch(e->e.kingdom().equals(kingdom)&&(e.state()==ElectionState.OPEN||e.state()==ElectionState.GRACE)),"politics.mcakingdoms.refusal.close_election_first");
            Regency regency=state.regencies.get(kingdom);check(!unexpired(regency,now()),"politics.mcakingdoms.refusal.end_regency_first");
            state.transitionRules.put(kingdom, rule); return kingdom;
        });
    }
    @Override public Result openElection(ServerPlayer actor,UUID request,long expected,String kingdom,List<UUID> candidates) {
        List<UUID> frozen = List.copyOf(candidates); return transition(actor, request, expected, kingdom, Action.OPEN_ELECTION, frozen.toString(), state -> {
            Government government = state.governments.get(kingdom); authorize(actor, government, Permission.APPOINT);
            Rule rule = state.transitionRules.get(kingdom); check(rule != null && rule.elections(), "politics.mcakingdoms.refusal.no_elections");
            Set<UUID> nominees = new LinkedHashSet<>(frozen); check(nominees.size() >= 2 && nominees.size() <= rule.maxCandidates(), "politics.mcakingdoms.refusal.candidate_count");
            nominees.forEach(id -> person(new Person(id, Kind.PLAYER), kingdom, null));
            check(state.elections.values().stream().noneMatch(e -> e.kingdom().equals(kingdom) && (e.state() == ElectionState.OPEN || e.state() == ElectionState.GRACE)), "politics.mcakingdoms.refusal.election_open");
            Set<UUID> electorate = electorate(government, rule); Regency regent = state.regencies.get(kingdom); if (unexpired(regent,now())) electorate.add(regent.regent().id());
            check(!electorate.isEmpty() && electorate.size() <= 128, "politics.mcakingdoms.refusal.no_electorate");
            state.elections.put(request, new Election(request, kingdom, nominees, electorate, Map.of(), ElectionState.OPEN, now(), now()+rule.electionTicks(),
                    now()+rule.electionTicks()+rule.graceTicks(), state.revision, null)); return request.toString();
        });
    }
    @Override public Result castBallot(ServerPlayer actor,UUID request,long expected,UUID election,UUID candidate) {
        Election existing = data.records().elections.get(election); if (existing == null) return new Result(false,revision(),"politics.mcakingdoms.refusal.election_unavailable","");
        return transition(actor, request, expected, existing.kingdom(), Action.CAST_BALLOT, election+"|"+candidate, state -> {
            Election value = state.elections.get(election); check(value != null && (value.state()==ElectionState.OPEN || value.state()==ElectionState.GRACE) && now()<value.graceUntil(), "politics.mcakingdoms.refusal.election_closed");
            check(value.electorate().contains(actor.getUUID()), "politics.mcakingdoms.refusal.not_in_electorate"); check(value.candidates().contains(candidate), "politics.mcakingdoms.refusal.candidate_not_on_ballot");
            Map<UUID,UUID> ballots = new LinkedHashMap<>(value.ballots()); ballots.put(actor.getUUID(), candidate);
            state.elections.put(election, new Election(value.id(),value.kingdom(),value.candidates(),value.electorate(),ballots,value.state(),value.openedAt(),value.deadline(),value.graceUntil(),state.revision,null));
            return election.toString();
        });
    }
    @Override public Result closeElection(ServerPlayer actor,UUID request,long expected,UUID election) {
        Election existing = data.records().elections.get(election); if (existing == null) return new Result(false,revision(),"politics.mcakingdoms.refusal.election_unavailable","");
        return transition(actor, request, expected, existing.kingdom(), Action.CLOSE_ELECTION, election.toString(), state -> closeElection(actor,election,state));
    }
    @Override public Result appointRegent(ServerPlayer actor,UUID request,long expected,String kingdom,UUID regentId) {
        return transition(actor, request, expected, kingdom, Action.APPOINT_REGENT, regentId.toString(), state -> {
            Government government = state.governments.get(kingdom);
            boolean selfActingRegent = government.state() == State.INTERREGNUM
                    && InterregnumService.STAGE_ACTING_REGENT_OPEN.equals(state.interregnumStage.get(kingdom))
                    && actor.getUUID().equals(regentId)
                    && ElectorateService.activeResidentsOfKingdom(server, state, kingdom).contains(actor.getUUID());
            if (selfActingRegent) {
                InterregnumService.ensureActingRegencyRule(state, kingdom);
            }
            Rule rule = state.transitionRules.get(kingdom); check(rule != null && rule.regency(), "politics.mcakingdoms.refusal.no_regency");
            if (government.state()==State.ACTIVE) authorize(actor,government,Permission.APPOINT);
            else if (!selfActingRegent) check(actor.hasPermissions(2),"politics.mcakingdoms.refusal.regency_operator");
            Regency prior = state.regencies.get(kingdom); check(prior==null || !prior.active() || now()>=prior.expiresAt(),"politics.mcakingdoms.refusal.regency_active");
            Person regent = person(new Person(regentId,Kind.PLAYER),kingdom,null); UUID id = request;
            Set<Permission> perms = selfActingRegent ? InterregnumService.ACTING_REGENT_PERMISSIONS : rule.regentPermissions();
            long duration = selfActingRegent ? InterregnumService.ACTING_REGENT_TICKS : rule.regencyTicks();
            state.regencies.put(kingdom,new Regency(id,kingdom,regent,perms,government.successor(),now(),now()+duration,true,state.revision));
            if (selfActingRegent) {
                state.actingRegents.put(kingdom, regentId);
                state.interregnumStage.put(kingdom, InterregnumService.STAGE_ACTING_REGENT);
            }
            return id.toString();
        });
    }
    @Override public Result endRegency(ServerPlayer actor,UUID request,long expected,String kingdom) {
        return transition(actor, request, expected, kingdom, Action.END_REGENCY, kingdom, state -> {
            Government government=state.governments.get(kingdom);Regency value=state.regencies.get(kingdom);check(value!=null&&value.active(),"politics.mcakingdoms.refusal.no_active_regency");
            check(actor.hasPermissions(2)||value.regent().id().equals(actor.getUUID())||permitted(actor,government,Permission.APPOINT),"politics.mcakingdoms.refusal.end_regency_authority");
            state.regencies.put(kingdom,new Regency(value.id(),kingdom,value.regent(),value.permissions(),value.preservedSuccessor(),value.appointedAt(),value.expiresAt(),false,state.revision));return value.id().toString();
        });
    }

    private interface TransitionMutation { String apply(PoliticalSavedData.Records state); }
    private Result transition(ServerPlayer actor,UUID request,long expected,String kingdom,Action action,String detail,TransitionMutation mutation) {
        thread();check(actor.getServer()==server&&!actor.hasDisconnected(),Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));Objects.requireNonNull(request); Politics.bounded(kingdom,128);
        String fingerprint=hash(action+"|"+expected+"|"+kingdom+"|"+detail);Receipt replay=data.records().receipts.get(request);
        if(replay!=null)return replay.actor().equals(actor.getUUID())&&replay.fingerprint().equals(fingerprint)?replay.result():new Result(false,revision(),"politics.mcakingdoms.refusal.request_used","");
        try{check(data.writable(),data.diagnostic());Sovereignty crown=sovereignty.apply(kingdom);check(crown.native_(),crown.refusal());check(expected==revision(),"politics.mcakingdoms.refusal.state_changed");
            Government government=data.records().governments.get(kingdom);check(government!=null,"politics.mcakingdoms.refusal.no_government");
            check(definitions.available(government.profileId()),"politics.mcakingdoms.refusal.dormant");check(data.records().receipts.size()<RECEIPT_CAPACITY,"politics.mcakingdoms.refusal.receipts_full");
            var next=data.transaction();next.revision++;String record=mutation.apply(next);Result result=new Result(true,next.revision,Keyed.text("politics.mcakingdoms.result.transition","Constitutional transition recorded."),record);
            next.receipts.put(request,new Receipt(actor.getUUID(),fingerprint,result,now()));Notice notice=new Notice(request,kingdom,action,actor.getUUID(),record,now());append(next,notice,transitionFact(request,kingdom,action,actor.getUUID(),record,next));
            if(!data.commitDurably(server,next))return new Result(false,revision(),"politics.mcakingdoms.refusal.save_failed","");publish(notice);return result;
        }catch(IllegalArgumentException|IllegalStateException failure){return new Result(false,revision(),failure.getMessage()==null?Keyed.text("politics.mcakingdoms.refusal.transition_rejected","The constitutional transition was refused."):Keyed.text(failure),"");}
    }
    @Override public List<PoliticalFact> history(ServerPlayer viewer, int offset, int limit) {
        thread(); check(viewer.getServer() == server && !viewer.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        check(offset >= 0 && offset <= 100000 && limit > 0 && limit <= 50, Keyed.text("politics.mcakingdoms.refusal.invalid_history_page","That history page is not valid."));
        return visibleHistory(viewer).skip(offset).limit(limit).toList();
    }
    @Override public List<PoliticalFact> publicHistory(String kingdom, int limit) {
        thread();
        if (kingdom == null || kingdom.isBlank() || limit <= 0) return List.of();
        int bounded = Math.min(limit, 50);
        return data.records().facts.stream()
                .filter(f -> f.kingdom().equals(kingdom) && f.visibility() == PoliticalFact.Visibility.PUBLIC)
                .map(this::corrected)
                .sorted(Comparator.comparingLong(PoliticalFact::revision).thenComparingLong(PoliticalFact::gameTime)
                        .thenComparing(PoliticalFact::id).reversed())
                .limit(bounded)
                .toList();
    }
    private long now() { return server.overworld().getGameTime(); }
    private static UUID uuid(String value) { return UUID.fromString(value); }
    private static void check(boolean valid, String message) { if (!valid) throw Keyed.of(message); }
    private static Set<UUID> uniqueIds(UUID... ids) {
        Set<UUID> out = new LinkedHashSet<>();
        if (ids != null) for (UUID id : ids) if (id != null) out.add(id);
        return Set.copyOf(out);
    }

    public static String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    @Override public Result execute(ServerPlayer actor, Request request) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        String fingerprint = hash(PoliticalSavedData.JSON.toJson(request));
        Receipt receipt = data.records().receipts.get(request.requestId());
        if (receipt != null) {
            return receipt.actor().equals(actor.getUUID()) && receipt.fingerprint().equals(fingerprint)
                    ? receipt.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            // Crown actions of a kingdom MCA Capitals governs stay with Capitals (C2); its civic actions continue here.
            Sovereignty crown = sovereignty.apply(request.kingdom());
            boolean capitalsSovereignCivic = crown.mode() == Sovereignty.Mode.CAPITALS
                    && isCapitalsPlayerSovereign(actor.getUUID(), request.kingdom())
                    && (request.action() == Action.BOOTSTRAP
                    || request.action() == Action.AMEND_OFFICES
                    || request.action() == Action.ADOPT_NPC_RESPONSE_POLICY);
            check(crown.native_() || capitalsSovereignCivic || !Sovereignty.crown(request.action(), crownOffice(request)), crown.refusal());
            check(request.expectedRevision() == revision(), "politics.mcakingdoms.refusal.state_changed");
            check(kingdoms.getKingdom(new ResourceLocation(request.kingdom())).filter(KingdomView::defined).isPresent(),
                    "politics.mcakingdoms.refusal.kingdom_undefined");
            // Receipts retire after RECEIPT_RETENTION ticks; a later replay fails the expectedRevision check instead of re-executing.
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            String id = mutate(actor, request, next);
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.decision","Political decision recorded."), id);
            next.receipts.put(request.requestId(), new Receipt(actor.getUUID(), fingerprint, result, now()));
            Notice notice = new Notice(request.requestId(), request.kingdom(), request.action(), actor.getUUID(), id, now());
            append(next, notice, fact(request, result, next, actor.getUUID()));
            if (!data.commitDurably(server, next))
                return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            if (request.action() == Action.BOOTSTRAP) {
                try {
                    dev.otectus.mcakingdoms.politics.dynasty.DynastyService.get(server)
                            .ifPresent(d -> d.initializeDefaultLawForNewGovernment(request.kingdom()));
                } catch (RuntimeException ignored) { }
            }
            try {
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new PoliticalCommittedEvent(server, notice));
            } catch (RuntimeException listenerFailure) {
                com.mojang.logging.LogUtils.getLogger().error("Political state committed but a post-commit listener failed; no provider delivery is assumed", listenerFailure);
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    private PoliticalFact fact(Request request, Result result, PoliticalSavedData.Records records, UUID actor) {
        String recordId = result.recordId();
        Agreement agreement = parse(recordId).map(records.agreements::get).orElse(null);
        Petition petition = parse(recordId).map(records.petitions::get).orElse(null);
        PoliticalFact.Type type = switch (request.action()) {
            case BOOTSTRAP -> PoliticalFact.Type.GOVERNMENT_FOUNDED;
            case SEAT -> PoliticalFact.Type.CAPITAL_MOVED;
            case APPOINT -> PoliticalFact.Type.OFFICE_APPOINTED;
            case REMOVE_OFFICE -> PoliticalFact.Type.OFFICE_REMOVED;
            case DELEGATE -> PoliticalFact.Type.MANDATE_GRANTED;
            case REVOKE -> PoliticalFact.Type.MANDATE_REVOKED;
            case PROPOSE -> PoliticalFact.Type.AGREEMENT_PROPOSED;
            case SIGN -> PoliticalFact.Type.AGREEMENT_SIGNED;
            case DECLINE -> PoliticalFact.Type.AGREEMENT_DECLINED;
            case WITHDRAW -> petition == null ? PoliticalFact.Type.AGREEMENT_WITHDRAWN : PoliticalFact.Type.PETITION_WITHDRAWN;
            case TERMINATE -> PoliticalFact.Type.AGREEMENT_TERMINATED;
            case PETITION -> PoliticalFact.Type.PETITION_SUBMITTED;
            case REVIEW -> PoliticalFact.Type.PETITION_REVIEWED;
            case APPROVE -> PoliticalFact.Type.PETITION_APPROVED;
            case REJECT -> PoliticalFact.Type.PETITION_REJECTED;
            case RECOGNIZE -> PoliticalFact.Type.INSTITUTION_RECOGNIZED;
            case REVALIDATE -> PoliticalFact.Type.INSTITUTION_REVALIDATED;
            case SUSPEND_RECOGNITION -> PoliticalFact.Type.INSTITUTION_SUSPENDED;
            case HONOR -> PoliticalFact.Type.HONOR_GRANTED;
            case REVOKE_HONOR -> PoliticalFact.Type.HONOR_REVOKED;
            case ABDICATE -> PoliticalFact.Type.LEADER_ABDICATED;
            case NAME_SUCCESSOR -> PoliticalFact.Type.SUCCESSOR_NAMED;
            case SUCCEED -> PoliticalFact.Type.SUCCESSION_CONFIRMED;
            case HOUSE -> PoliticalFact.Type.HOUSE_UPDATED;
            case ADOPT_TRANSITION_RULE -> PoliticalFact.Type.TRANSITION_RULE_ADOPTED;
            case OPEN_ELECTION -> PoliticalFact.Type.ELECTION_OPENED;
            case CAST_BALLOT -> PoliticalFact.Type.BALLOT_CAST;
            case CLOSE_ELECTION -> PoliticalFact.Type.ELECTION_RESOLVED;
            case APPOINT_REGENT -> PoliticalFact.Type.REGENCY_APPOINTED;
            case END_REGENCY -> PoliticalFact.Type.REGENCY_ENDED;
            case REPLACE_OFFICE -> PoliticalFact.Type.OFFICE_REPLACED;
            case TRANSFER_OFFICE -> PoliticalFact.Type.OFFICE_TRANSFERRED;
            case RESIGN_OFFICE -> PoliticalFact.Type.OFFICE_RESIGNED;
            case OFFER_OFFICE -> PoliticalFact.Type.OFFICE_OFFER_CREATED;
            case ANSWER_OFFICE_OFFER -> PoliticalFact.Type.OFFICE_OFFER_DECLINED;
            case WITHDRAW_OFFICE_OFFER -> PoliticalFact.Type.OFFICE_OFFER_WITHDRAWN;
            case AMEND_OFFICES, ADOPT_NPC_RESPONSE_POLICY -> PoliticalFact.Type.CONSTITUTION_AMENDED;
        };
        Set<String> affectedKingdoms = new LinkedHashSet<>();
        affectedKingdoms.add(request.kingdom());
        Set<UUID> affectedPlayers = new LinkedHashSet<>();
        affectedPlayers.add(actor);
        if (request.person() != null) affectedPlayers.add(request.person().id());
        if (agreement != null) {
            affectedKingdoms.add(agreement.proposer()); affectedKingdoms.add(agreement.recipient());
            affectedPlayers.addAll(agreement.signatures().values());
        }
        if (petition != null) {
            affectedKingdoms.add(petition.kingdom()); affectedPlayers.add(petition.requester());
            if (petition.nominee() != null) affectedPlayers.add(petition.nominee().id());
            if (petition.decidedBy() != null) affectedPlayers.add(petition.decidedBy());
        }
        PoliticalFact.Visibility visibility;
        if (petition != null || request.action() == Action.PETITION) visibility = PoliticalFact.Visibility.PRIVATE;
        else if (agreement != null && agreement.state() != AgreementState.ACTIVE && agreement.state() != AgreementState.TERMINATED)
            visibility = PoliticalFact.Visibility.PARTIES;
        else if (Set.of(Action.DELEGATE, Action.REVOKE).contains(request.action())) visibility = PoliticalFact.Visibility.PARTIES;
        else visibility = PoliticalFact.Visibility.PUBLIC;
        return new PoliticalFact(request.requestId(), request.requestId(), result.revision(), now(), request.kingdom(),
                type, actor, recordId, affectedKingdoms, affectedPlayers, visibility,
                PoliticalFact.Correction.CURRENT, null, summary(type));
    }

    private static Optional<UUID> parse(String value) {
        try { return Optional.of(UUID.fromString(value)); }
        catch (IllegalArgumentException ignored) { return Optional.empty(); }
    }

    private static String summary(PoliticalFact.Type type) {
        String value = type.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    private static void append(PoliticalSavedData.Records records, Notice notice, PoliticalFact fact) {
        records.journal.add(notice); records.facts.add(fact);
        while (records.journal.stream().filter(n -> n.kingdom().equals(notice.kingdom())).count() > 256)
            removeFirst(records.journal, n -> n.kingdom().equals(notice.kingdom()));
        while (records.facts.stream().filter(value -> value.kingdom().equals(fact.kingdom())).count() > 256)
            removeFirst(records.facts, value -> value.kingdom().equals(fact.kingdom()));
    }

    private static <T> void removeFirst(List<T> values, java.util.function.Predicate<T> predicate) {
        for (int i = 0; i < values.size(); i++) if (predicate.test(values.get(i))) { values.remove(i); return; }
    }

    private java.util.stream.Stream<PoliticalFact> visibleHistory(ServerPlayer viewer) {
        return data.records().facts.stream().filter(fact -> visible(viewer, fact)).map(this::corrected)
                .sorted(Comparator.comparingLong(PoliticalFact::revision).thenComparingLong(PoliticalFact::gameTime)
                        .thenComparing(PoliticalFact::id).reversed());
    }

    private boolean visible(ServerPlayer viewer, PoliticalFact fact) {
        if (fact.visibility() == PoliticalFact.Visibility.PUBLIC || fact.affectedPlayers().contains(viewer.getUUID())) return true;
        boolean petition = petitionFact(fact.type());
        for (String kingdom : fact.affectedKingdoms()) {
            Government government = data.records().governments.get(kingdom);
            if (petition && permitted(viewer, government, Permission.REVIEW)) return true;
            if (fact.visibility() == PoliticalFact.Visibility.PARTIES
                    && (permitted(viewer, government, Permission.PROPOSE) || permitted(viewer, government, Permission.RATIFY))) return true;
        }
        return false;
    }

    private PoliticalFact corrected(PoliticalFact fact) {
        if (!lifecycleFact(fact.type()) || fact.type() == PoliticalFact.Type.AGREEMENT_EXPIRED
                || fact.type() == PoliticalFact.Type.PETITION_EXPIRED) return fact;
        PoliticalFact correction = data.records().facts.stream()
                .filter(other -> !other.id().equals(fact.id()) && other.recordId().equals(fact.recordId())
                        && other.revision() > fact.revision() && lifecycleFact(other.type()))
                .max(Comparator.comparingLong(PoliticalFact::revision).thenComparing(PoliticalFact::id)).orElse(null);
        boolean expired = correction != null && (correction.type() == PoliticalFact.Type.AGREEMENT_EXPIRED
                || correction.type() == PoliticalFact.Type.PETITION_EXPIRED);
        if (!expired) {
            Optional<UUID> id = parse(fact.recordId());
            Agreement agreement = id.map(data.records().agreements::get).orElse(null);
            Petition petition = id.map(data.records().petitions::get).orElse(null);
            expired = agreement != null && (agreement.state() == AgreementState.EXPIRED
                    || now() >= agreement.expiresAt() && (agreement.state() == AgreementState.PROPOSED || agreement.state() == AgreementState.ACTIVE))
                    || petition != null && (petition.state() == PetitionState.EXPIRED || now() >= petition.expiresAt() && open(petition));
        }
        if (correction == null && !expired) return fact;
        return new PoliticalFact(fact.id(), fact.sourceReceiptId(), fact.revision(), fact.gameTime(), fact.kingdom(), fact.type(),
                fact.actor(), fact.recordId(), fact.affectedKingdoms(), fact.affectedPlayers(), fact.visibility(),
                expired ? PoliticalFact.Correction.EXPIRED : PoliticalFact.Correction.SUPERSEDED,
                correction == null ? null : correction.id(), fact.summary());
    }

    private static boolean lifecycleFact(PoliticalFact.Type type) {
        return switch (type) {
            case AGREEMENT_PROPOSED, AGREEMENT_SIGNED, AGREEMENT_DECLINED, AGREEMENT_WITHDRAWN,
                    AGREEMENT_TERMINATED, AGREEMENT_EXPIRED, PETITION_SUBMITTED, PETITION_REVIEWED,
                    PETITION_APPROVED, PETITION_REJECTED, PETITION_WITHDRAWN, PETITION_EXPIRED -> true;
            default -> false;
        };
    }

    private static boolean petitionFact(PoliticalFact.Type type) {
        return switch (type) {
            case PETITION_SUBMITTED, PETITION_REVIEWED, PETITION_APPROVED, PETITION_REJECTED,
                    PETITION_WITHDRAWN, PETITION_EXPIRED -> true;
            default -> false;
        };
    }
    private String mutate(ServerPlayer actor, Request r, PoliticalSavedData.Records s) {
        Government g = s.governments.get(r.kingdom());
        if (r.action() == Action.BOOTSTRAP) {
            boolean capitalsSovereignBootstrap = sovereignty.apply(r.kingdom()).mode() == Sovereignty.Mode.CAPITALS
                    && isCapitalsPlayerSovereign(actor.getUUID(), r.kingdom());
            check(actor.hasPermissions(2) || capitalsSovereignBootstrap || residentFounder(actor, r),
                    Keyed.text("politics.mcakingdoms.refusal.founding_capital_resident","Founding needs an operator, or a civic resident of the capital naming themselves leader."));
            check(g == null, Keyed.text("politics.mcakingdoms.refusal.already_constituted","This kingdom already has a government."));
            Definition profile = definitions.get(r.definition(), "government");
            SettlementView seat;
            Person leader;
            if (capitalsSovereignBootstrap) {
                Person self = new Person(actor.getUUID(), Kind.PLAYER);
                check(r.person() == null || r.person().equals(self), sovereignty.apply(r.kingdom()).refusal());
                var capSett = activeCapitalsCrown(r.kingdom())
                        .flatMap(c -> dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).settlement(c))
                        .filter(sv -> r.kingdom().equals(sv.kingdomId().toString()));
                if (r.target().isEmpty() && capSett.isPresent()) {
                    seat = settlement(capSett.get().id().toString(), r.kingdom());
                } else {
                    seat = settlement(r.target(), r.kingdom());
                    if (capSett.isPresent()) {
                        check(seat.id().equals(kingdoms.resolveSettlementId(capSett.get().id())),
                                Keyed.text("politics.mcakingdoms.refusal.capitals_seat_mismatch", "This kingdom's capital seat is governed by MCA Capitals."));
                    }
                }
                leader = self;
            } else {
                seat = settlement(r.target(), r.kingdom());
                leader = person(r.person(), r.kingdom(), null);
                recordNonMcaNpcIfLoaded(s, leader);
            }
            check(profile.offices().contains(LEADER), Keyed.text("politics.mcakingdoms.refusal.no_leadership_office","This constitution has no leadership office."));
            Office office = new Office(LEADER, definitions.get(LEADER, "office"), leader, null, actor.getUUID(), now());
            s.governments.put(r.kingdom(), new Government(r.kingdom(), seat.id(), r.definition(), profile, State.ACTIVE,
                    Map.of(LEADER, office), Map.of(), null, s.revision));
            s.seatGenerations.put(seatGenKey(r.kingdom(), LEADER), 1L);
            if (BUNDLED_CHARTERS.contains(r.definition())) {
                s.npcAgreementResponse.put(r.kingdom(), true);
            }
            return r.kingdom();
        }
        if (r.action() == Action.PETITION) return petition(actor, r, s).toString();
        check(g != null, "politics.mcakingdoms.refusal.no_government");
        check(definitions.available(g.profileId()), "politics.mcakingdoms.refusal.dormant");
        if (InterregnumService.isActingRegent(s, g.kingdom(), actor.getUUID())
                && (r.action() == Action.SEAT || r.action() == Action.AMEND_OFFICES
                || r.action() == Action.ADOPT_TRANSITION_RULE || r.action() == Action.NAME_SUCCESSOR)) {
            throw Keyed.refuse("politics.mcakingdoms.refusal.acting_regent_restricted",
                    "An acting regent manages daily affairs only and cannot change the constitution, seat, or succession.");
        }
        switch (r.action()) {
            case SEAT -> {
                authorize(actor, g, Permission.SEAT);
                SettlementView seat = settlement(r.target(), r.kingdom());
                s.governments.put(g.kingdom(), government(g, seat.id(), g.offices(), g.mandates(), g.successor(), s.revision));
            }
            case APPOINT -> {
                UUID scope = r.target().isEmpty() ? null : settlement(r.target(), r.kingdom()).id();
                check(!GovernmentActionPolicy.isLocalOnlyOffice(r.definition()) || scope != null,
                        Keyed.text("politics.mcakingdoms.refusal.local_office_requires_scope", "This local office must be scoped to a settlement."));
                townsteadLocal(scope);
                GovernmentActionPolicy.require(facts(actor, g.kingdom(), g, s), Action.APPOINT, GovernmentActionPolicy.Target.office(officeKey(r.definition(), scope)));
                check(g.constitution().offices().contains(r.definition()), Keyed.text("politics.mcakingdoms.refusal.office_not_in_constitution","That office is not part of this constitution."));
                Definition office = definitions.get(r.definition(), "office");
                check(!r.definition().equals(LEADER) || scope == null, Keyed.text("politics.mcakingdoms.refusal.leadership_kingdom_wide","The leadership office is kingdom-wide; it cannot be limited to one settlement."));
                Person candidate = person(r.person(), r.kingdom(), scope);
                boolean interregnumOperatorRecovery = g.state() == State.INTERREGNUM && LEADER.equals(r.definition()) && actor.hasPermissions(2);
                if (candidate.kind() == Kind.PLAYER && !candidate.id().equals(actor.getUUID()) && !interregnumOperatorRecovery) {
                    throw Keyed.refuse("politics.mcakingdoms.refusal.offer_required",
                            "Another player must accept an appointment offer before taking office; send them an offer instead.");
                }
                check(g.offices().values().stream().filter(o -> o.holder().equals(candidate)).count() < g.constitution().maxOffices(), Keyed.text("politics.mcakingdoms.refusal.office_limit","That person already holds as many offices as this constitution allows."));
                String key = officeKey(r.definition(), scope);
                check(g.offices().values().stream().noneMatch(o -> o.definitionId().equals(r.definition())
                        && Objects.equals(scope, o.settlement() == null ? null : kingdoms.resolveSettlementId(o.settlement()))), "Office occupied; remove its holder explicitly first");
                Map<String, Office> offices = new LinkedHashMap<>(g.offices());
                offices.put(key, new Office(r.definition(), office, candidate, scope, actor.getUUID(), now()));
                recordNonMcaNpcIfLoaded(s, candidate);
                s.governments.put(g.kingdom(), government(g, g.capital(), offices, g.mandates(), g.successor(), s.revision));
                bumpSeatGeneration(s, g.kingdom(), key);
                invalidateSeatOffers(s, g.kingdom(), key, null);
            }
            case REMOVE_OFFICE, ABDICATE -> {
                UUID scope = null;
                if (r.action() != Action.ABDICATE && !r.target().isEmpty()) {
                    UUID resolved = kingdoms.findSettlement(r.target()).map(SettlementView::id)
                            .orElseGet(() -> kingdoms.resolveSettlementId(uuid(r.target())));
                    if (g.offices().containsKey(officeKey(r.definition(), resolved))) {
                        scope = resolved;
                    } else {
                        UUID literal = parse(r.target()).orElse(resolved);
                        scope = g.offices().containsKey(officeKey(r.definition(), literal)) ? literal : resolved;
                    }
                }
                String key = r.action() == Action.ABDICATE ? LEADER : officeKey(r.definition(), scope);
                GovernmentActionPolicy.require(facts(actor, g.kingdom(), g, s), r.action(), GovernmentActionPolicy.Target.office(key));
                Office office = g.offices().get(key);
                if (r.action() == Action.ABDICATE && elected(s, g.kingdom(), office.holder())) s.electedMandates.remove(g.kingdom());
                Map<String, Office> offices = new LinkedHashMap<>(g.offices()); offices.remove(key);
                Map<UUID, Set<Permission>> mandates = key.equals(LEADER) ? Map.of() : g.mandates();
                s.governments.put(g.kingdom(), government(g, g.capital(), offices, mandates, g.successor(), s.revision));
                bumpSeatGeneration(s, g.kingdom(), key);
                invalidateSeatOffers(s, g.kingdom(), key, null);
            }
            case DELEGATE, REVOKE -> {
                GovernmentActionPolicy.require(facts(actor, g.kingdom(), g, s), r.action(), GovernmentActionPolicy.Target.ANY);
                check(r.person() != null && r.person().kind() == Kind.PLAYER, "politics.mcakingdoms.refusal.mandate_player");
                Map<UUID, Set<Permission>> mandates = new LinkedHashMap<>(g.mandates());
                if (r.action() == Action.REVOKE) mandates.remove(r.person().id());
                else {
                    Permission permission = Permission.valueOf(r.definition().toUpperCase(Locale.ROOT));
                    check(permission != Permission.DELEGATE, "politics.mcakingdoms.refusal.redelegate");
                    Set<Permission> grant = new HashSet<>(mandates.getOrDefault(r.person().id(), Set.of())); grant.add(permission);
                    mandates.put(r.person().id(), grant);
                }
                s.governments.put(g.kingdom(), government(g, g.capital(), g.offices(), mandates, g.successor(), s.revision));
            }
            case PROPOSE -> { return propose(actor, r, s, g).toString(); }
            case SIGN, DECLINE, WITHDRAW, TERMINATE -> {
                if (r.action() == Action.WITHDRAW && s.petitions.containsKey(uuid(r.target()))) {
                    Petition p = s.petitions.get(uuid(r.target()));
                    check(p.requester().equals(actor.getUUID()) && p.kingdom().equals(r.kingdom()), Keyed.text("politics.mcakingdoms.refusal.petitioner_only","Only the petitioner can withdraw this petition."));
                    check(open(p), Keyed.text("politics.mcakingdoms.refusal.petition_closed","This petition is closed."));
                    s.petitions.put(p.id(), decision(p, PetitionState.WITHDRAWN, r.text(), actor.getUUID(), s.revision));
                } else agreement(actor, r, s, g);
            }
            case REVIEW, APPROVE, REJECT -> {
                authorize(actor, g, Permission.REVIEW);
                Petition p = s.petitions.get(uuid(r.target()));
                check(p != null && p.kingdom().equals(r.kingdom()), "Petition unavailable");
                check(open(p) && now() < p.expiresAt(), Keyed.text("politics.mcakingdoms.refusal.petition_expired","This petition is closed or has expired."));
                check(definitions.available(p.definitionId()), Keyed.text("politics.mcakingdoms.refusal.petition_definition","This petition's definition is no longer loaded."));
                if (p.terms().independentApproval()) check(!p.requester().equals(actor.getUUID())
                        && (p.nominee() == null || !p.nominee().id().equals(actor.getUUID())), Keyed.text("politics.mcakingdoms.refusal.independent_approver","An independent approver is required: not the petitioner or the nominee."));
                check(!r.text().isBlank(), Keyed.text("politics.mcakingdoms.refusal.decision_reason","Give a reason for the decision."));
                if (r.action() == Action.APPROVE) {
                    GovernmentActionPolicy.require(facts(actor, g.kingdom(), g, s), Action.APPROVE, GovernmentActionPolicy.Target.petition(p.definitionId()));
                    approvePetition(actor, p, s, g);
                }
                s.petitions.put(p.id(), decision(p, r.action() == Action.REVIEW ? PetitionState.UNDER_REVIEW
                        : r.action() == Action.APPROVE ? PetitionState.APPROVED : PetitionState.DECLINED,
                        r.text(), actor.getUUID(), s.revision));
            }
            case RECOGNIZE -> {
                Building evidence = building(actor.serverLevel(), new BlockPos(r.x(), r.y(), r.z()), g.kingdom());
                authorizeScoped(actor, g, Permission.RECOGNIZE, evidence.settlement());
                return recognize(actor, s, g.kingdom(), r.definition(), evidence).toString();
            }
            case SUSPEND_RECOGNITION -> {
                Recognition recognition = s.recognitions.get(uuid(r.target()));
                check(recognition != null && recognition.kingdom().equals(g.kingdom()), "Recognition unavailable");
                UUID scope = kingdoms.getSettlement(recognition.building().settlement()).orElseThrow().id();
                authorizeScoped(actor, g, Permission.RECOGNIZE, scope);
                s.recognitions.put(recognition.id(), new Recognition(recognition.id(), recognition.kingdom(), recognition.definitionId(), recognition.terms(), recognition.building(), actor.getUUID(), false, s.revision));
            }
            case REVALIDATE -> {
                Recognition recognition = s.recognitions.get(uuid(r.target()));
                check(recognition != null && recognition.kingdom().equals(g.kingdom()), "Recognition unavailable");
                authorizeScoped(actor, g, Permission.RECOGNIZE, settlement(recognition.building().settlement().toString(), g.kingdom()).id());
                check(definitions.available(recognition.definitionId()), Keyed.text("politics.mcakingdoms.refusal.charter_definition","The institution charter's definition is no longer loaded."));
                Building original = recognition.building();
                ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation(original.dimension())));
                check(level != null && dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, new BlockPos(original.x(), original.y(), original.z())), Keyed.text("politics.mcakingdoms.refusal.building_unloaded","The building's status is unknown because its location is not loaded."));
                var observed = townstead().buildingEvidenceAt(level, new BlockPos(original.x(), original.y(), original.z()));
                check(townstead().capabilities().contains(TownsteadCapability.READ_BUILDING), Keyed.text("politics.mcakingdoms.refusal.building_capability","Building records cannot be read on this server."));
                boolean valid = observed.filter(e -> e.building().villageId() == original.villageId() && e.building().buildingId() == original.buildingId()
                        && (e.building().type().equals(original.type()) || covers(recognition.definitionId(), recognition.terms(), e.building().type()))
                        && e.acceptsNewUse()).isPresent();
                s.recognitions.put(recognition.id(), new Recognition(recognition.id(), recognition.kingdom(), recognition.definitionId(), recognition.terms(), original, actor.getUUID(), valid, s.revision));
            }
            case HONOR -> {
                authorize(actor, g, Permission.HONOR);
                return honor(actor, s, g.kingdom(), r.definition(), person(r.person(), g.kingdom(), null), "Discretionary: " + r.text(), true).toString();
            }
            case REVOKE_HONOR -> {
                authorize(actor, g, Permission.HONOR);
                Honor h = s.honors.get(uuid(r.target())); check(h != null && h.kingdom().equals(g.kingdom()), "Honor unavailable");
                s.honors.put(h.id(), new Honor(h.id(), h.kingdom(), h.definitionId(), h.terms(), h.recipient(), actor.getUUID(), h.evidence(), h.discretionary(), false, s.revision));
            }
            case NAME_SUCCESSOR -> {
                GovernmentActionPolicy.require(facts(actor, g.kingdom(), g, s), Action.NAME_SUCCESSOR, GovernmentActionPolicy.Target.ANY);
                Regency prior = s.regencies.get(g.kingdom());
                if (prior != null && prior.active() && now() >= prior.expiresAt()) {
                    s.regencies.put(g.kingdom(), new Regency(prior.id(), prior.kingdom(), prior.regent(), prior.permissions(),
                            prior.preservedSuccessor(), prior.appointedAt(), prior.expiresAt(), false, s.revision));
                }
                Person successor = person(r.person(), g.kingdom(), null);
                s.governments.put(g.kingdom(), government(g, g.capital(), g.offices(), g.mandates(), successor, s.revision));
            }
            case SUCCEED -> {
                GovernmentActionPolicy.require(facts(actor, g.kingdom(), g, s), Action.SUCCEED, GovernmentActionPolicy.Target.ANY);
                Person successor = person(g.successor(), g.kingdom(), null);
                Map<String, Office> offices = new LinkedHashMap<>(g.offices());
                offices.put(LEADER, new Office(LEADER, definitions.get(LEADER, "office"), successor, null, actor.getUUID(), now()));
                s.governments.put(g.kingdom(), government(g, g.capital(), offices, Map.of(), null, s.revision));
                bumpSeatGeneration(s, g.kingdom(), LEADER);
                invalidateSeatOffers(s, g.kingdom(), LEADER, null);
                Regency regency=s.regencies.get(g.kingdom());if(regency!=null&&regency.active())s.regencies.put(g.kingdom(),new Regency(regency.id(),regency.kingdom(),regency.regent(),regency.permissions(),regency.preservedSuccessor(),regency.appointedAt(),regency.expiresAt(),false,s.revision));
            }
            case HOUSE -> {
                authorize(actor, g, Permission.APPOINT);
                Person member = person(r.person(), g.kingdom(), null);
                s.houses.put(g.kingdom(), new House(g.kingdom(), r.definition(), r.text(), Set.of(member)));
            }
            default -> throw Keyed.refuse("politics.mcakingdoms.refusal.unsupported_action", "That government action is not supported.");
        }
        return r.target().isEmpty() ? r.kingdom() : r.target();
    }
    private static String officeKey(String definition, UUID scope) { return scope == null ? definition : definition + "@" + scope; }
    /** The office a request appoints or removes, as the crown rule reads it: the leader's key only for the kingdom-wide leader. */
    private static String crownOffice(Request r) {
        if (r.action() != Action.APPOINT && r.action() != Action.REMOVE_OFFICE) return null;
        return r.definition().equals(LEADER) && r.target().isEmpty() ? LEADER : r.definition();
    }
    /** A person by name: online player, loaded entity, then MCA's family record; never a raw id. */
    private String personName(UUID id) {
        String known = dev.otectus.mcakingdoms.interaction.Names.person(server, id);
        return known.startsWith("an ") ? dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.name(server, id).orElse(known) : known;
    }
    /** Who governs {@code kingdom}'s crown now (C2). */
    public Sovereignty sovereignty(String kingdom) { thread(); return sovereignty.apply(kingdom); }
    /** The player whose current mandate in {@code kingdom} came from a resolved election, if any. */
    public Optional<UUID> electedHolder(String kingdom) { thread(); return Optional.ofNullable(data.records().electedMandates.get(kingdom)); }
    /** The players who sit on {@code kingdom}'s council: player office holders and mandate holders. */
    public Set<UUID> council(String kingdom) {
        thread();
        Set<UUID> out = new LinkedHashSet<>();
        activeCapitalsCrown(kingdom)
                .filter(c -> c.effectivePlayerSovereign(server) && c.effectiveSovereignId() != null)
                .ifPresent(c -> out.add(c.effectiveSovereignId()));
        Government g = data.records().governments.get(kingdom);
        if (g == null) return out;
        out.addAll(g.mandates().keySet());
        g.offices().values().stream().map(Office::holder).filter(p -> p.kind() == Kind.PLAYER).map(Person::id).forEach(out::add);
        return out;
    }
    /** Why {@code candidate} could not hold office in {@code kingdom} now (an encoded bundled message), or empty when they could. */
    public Optional<String> eligibility(Person candidate, String kingdom) {
        return eligibility(candidate, kingdom, null);
    }
    /** Why {@code candidate} could not hold an office scoped to {@code scope} (or kingdom-wide when null) in {@code kingdom}. */
    public Optional<String> eligibility(Person candidate, String kingdom, UUID scope) {
        thread();
        try { person(candidate, kingdom, scope == null ? null : kingdoms.resolveSettlementId(scope)); return Optional.empty(); }
        catch (IllegalArgumentException | IllegalStateException refused) { return Optional.of(refused.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : Keyed.text(refused)); }
    }
    /** Whether {@code id} is a player this service knows (connected, or in the server's profile cache): the test every player choice passes. */
    public boolean knownPlayer(UUID id) { return id != null && knownPlayer.test(id); }
    /** Whether {@code actor} holds {@code permission} in {@code kingdom} through an office, mandate, regency, or live MCA Capitals player sovereignty. */
    public boolean permitted(UUID actor, String kingdom, Permission permission) {
        thread();
        Government g = data.records().governments.get(kingdom);
        if (g == null) {
            return actor != null && data.writable()
                    && ResourceLocation.tryParse(kingdom) != null
                    && kingdoms.getKingdom(new ResourceLocation(kingdom)).filter(KingdomView::defined).isPresent()
                    && isCapitalsPlayerSovereign(actor, kingdom);
        }
        return permitted(actor, g, permission);
    }

    /**
     * Seats {@code heir} as leader of {@code kingdom} because its law of succession chose them (A2): a system write in
     * interregnum, on the kingdom's own crown only, with the same eligibility check as any succession. An elected
     * successor is never displaced: when one is named, only they can be seated. One commit per succession case; a
     * repeat returns the first result. Ends an active regency, once.
     */
    public Result succeedByLaw(String kingdom, Person heir, UUID caseId, UUID authorizedBy) {
        thread();
        UUID request = stable("succession-by-law", caseId, 0, kingdom);
        Receipt receipt = data.records().receipts.get(request);
        if (receipt != null) return receipt.result();
        try {
            check(data.writable(), data.diagnostic());
            Sovereignty crown = sovereignty.apply(kingdom); check(crown.native_(), crown.refusal());
            check(kingdoms.getKingdom(new ResourceLocation(kingdom)).filter(KingdomView::defined).isPresent(), "politics.mcakingdoms.refusal.kingdom_undefined");
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom);
            check(g != null && definitions.available(g.profileId()), "politics.mcakingdoms.refusal.no_government");
            check(g.state() == State.INTERREGNUM, "politics.mcakingdoms.refusal.no_succession");
            check(g.successor() == null || !elected(next, kingdom, g.successor()) || g.successor().equals(heir), "politics.mcakingdoms.refusal.elected_successor");
            Person seated = person(heir, kingdom, null);
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            UUID by = authorizedBy == null ? new UUID(0, 0) : authorizedBy;
            offices.put(LEADER, new Office(LEADER, definitions.get(LEADER, "office"), seated, null, by, now()));
            recordNonMcaNpcIfLoaded(next, seated);
            next.governments.put(kingdom, government(g, g.capital(), offices, Map.of(), null, next.revision));
            bumpSeatGeneration(next, kingdom, LEADER);
            invalidateSeatOffers(next, kingdom, LEADER, null);
            Regency regency = next.regencies.get(kingdom);
            if (regency != null && regency.active()) next.regencies.put(kingdom, new Regency(regency.id(), regency.kingdom(), regency.regent(), regency.permissions(),
                    regency.preservedSuccessor(), regency.appointedAt(), regency.expiresAt(), false, next.revision));
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.succession_by_law", "The heir was seated under the kingdom's law of succession."), kingdom);
            next.receipts.put(request, new Receipt(by, "succession-by-law|" + caseId, result, now()));
            Notice notice = new Notice(request, kingdom, Action.SUCCEED, by, kingdom, now());
            append(next, notice, new PoliticalFact(request, request, next.revision, now(), kingdom, PoliticalFact.Type.SUCCESSION_CONFIRMED, authorizedBy, kingdom,
                    Set.of(kingdom), Set.of(seated.id()), PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.SUCCESSION_CONFIRMED)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected", "The political action was refused.") : Keyed.text(failure), "");
        }
    }

    /**
     * Appoints {@code regent}, a minor heir's guardian, under the kingdom's transition rule while the heir grows up (A2):
     * the existing regency with its bounded term and permissions, preserving the heir as the named successor. Refused
     * without a rule that allows regencies, while one is active, or when it would displace an elected successor. One
     * commit per succession case.
     */
    public Result appointRegentByLaw(String kingdom, Person regent, Person heir, UUID caseId) {
        thread();
        Regency existing = data.records().regencies.get(kingdom);
        long epoch = existing != null && (!existing.active() || now() >= existing.expiresAt()) ? existing.expiresAt() : 0L;
        String heirKey = heir == null ? "" : heir.id().toString();
        UUID request = stable("regency-by-law", caseId, epoch, kingdom, heirKey);
        Receipt receipt = data.records().receipts.get(request);
        if (receipt != null) return receipt.result();
        try {
            check(data.writable(), data.diagnostic());
            Sovereignty crown = sovereignty.apply(kingdom); check(crown.native_(), crown.refusal());
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom); Rule rule = next.transitionRules.get(kingdom);
            check(g != null && g.state() == State.INTERREGNUM, "politics.mcakingdoms.refusal.no_succession");
            check(rule != null && rule.regency(), "politics.mcakingdoms.refusal.no_regency");
            Regency prior = next.regencies.get(kingdom); check(prior == null || !prior.active() || now() >= prior.expiresAt(), "politics.mcakingdoms.refusal.regency_active");
            Person guardian = person(regent, kingdom, null);
            check(guardian.kind() == Kind.PLAYER, "politics.mcakingdoms.refusal.regency_operator");
            // The regency preserves the named successor, so the minor heir becomes it; an elected successor is never displaced.
            check(g.successor() == null || !elected(next, kingdom, g.successor()) || g.successor().equals(heir), "politics.mcakingdoms.refusal.elected_successor");
            UUID id = stable("regency", caseId, epoch, kingdom, heirKey);
            next.governments.put(kingdom, government(g, g.capital(), g.offices(), g.mandates(), heir, next.revision));
            next.regencies.put(kingdom, new Regency(id, kingdom, guardian, rule.regentPermissions(), heir, now(), now() + rule.regencyTicks(), true, next.revision));
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.regency_by_law", "The heir's guardian governs as regent until the heir comes of age."), id.toString());
            next.receipts.put(request, new Receipt(new UUID(0, 0), "regency-by-law|" + caseId, result, now()));
            Notice notice = new Notice(request, kingdom, Action.APPOINT_REGENT, new UUID(0, 0), id.toString(), now());
            append(next, notice, new PoliticalFact(request, request, next.revision, now(), kingdom, PoliticalFact.Type.REGENCY_APPOINTED, null, id.toString(),
                    Set.of(kingdom), Set.of(guardian.id()), PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.REGENCY_APPOINTED)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected", "The political action was refused.") : Keyed.text(failure), "");
        }
    }
    private Government government(Government g, UUID capital, Map<String, Office> offices,
                                  Map<UUID, Set<Permission>> mandates, Person successor, long revision) {
        return new Government(g.kingdom(), capital, g.profileId(), g.constitution(), offices.containsKey(LEADER) ? State.ACTIVE : State.INTERREGNUM,
                offices, mandates, successor, revision);
    }
    private Set<UUID> electorate(Government government, Rule rule) {
        return ElectorateService.resolveServerElectorate(server, data.records(), government, rule);
    }

    /** Public maintenance trigger for GameTests testing survival interregnum recovery stages (T-17). */
    public void maintainInterregnumNow(long simulatedNow) {
        thread();
        InterregnumService.maintain(server, this, data, simulatedNow);
    }

    /** Current survival interregnum stage of {@code kingdom}, or {@code NONE}. */
    public String interregnumStage(String kingdom) {
        thread();
        return data.records().interregnumStage.getOrDefault(kingdom, InterregnumService.STAGE_NONE);
    }
    /** True when this player's current mandate in the kingdom came from a resolved election. */
    private static boolean elected(PoliticalSavedData.Records state, String kingdom, Person person) {
        return person != null && person.kind() == Kind.PLAYER && person.id().equals(state.electedMandates.get(kingdom));
    }
    private String closeElection(ServerPlayer actor,UUID id,PoliticalSavedData.Records state) {
        Election value=state.elections.get(id);check(value!=null&&(value.state()==ElectionState.OPEN||value.state()==ElectionState.GRACE),"politics.mcakingdoms.refusal.election_closed");
        Government government=state.governments.get(value.kingdom());check(value.electorate().contains(actor.getUUID())||actor.hasPermissions(2)||permitted(actor,government,Permission.APPOINT),"politics.mcakingdoms.refusal.close_authority");
        check(value.ballots().size()==value.electorate().size()||now()>=value.deadline(),"politics.mcakingdoms.refusal.ballot_still_open");
        ElectionState outcome=closureState(value,now());
        if(outcome!=ElectionState.RESOLVED){ElectionState phase=outcome;
            state.elections.put(id,new Election(value.id(),value.kingdom(),value.candidates(),value.electorate(),value.ballots(),phase,value.openedAt(),value.deadline(),value.graceUntil(),state.revision,null));return id.toString();}
        UUID winner=uniqueWinner(value).orElseThrow();Person elected=person(new Person(winner,Kind.PLAYER),value.kingdom(),null);Regency activeRegency=state.regencies.get(value.kingdom());
        check(!unexpired(activeRegency, now())||government.state()==State.INTERREGNUM,"politics.mcakingdoms.refusal.regency_preserves_successor");
        if(government.state()==State.INTERREGNUM){Map<String,Office> offices=new LinkedHashMap<>(government.offices());
            offices.put(LEADER,new Office(LEADER,definitions.get(LEADER,"office"),elected,null,actor.getUUID(),now()));
            state.governments.put(government.kingdom(),government(government,government.capital(),offices,Map.of(),null,state.revision));
            if(activeRegency!=null&&activeRegency.active())state.regencies.put(government.kingdom(),new Regency(activeRegency.id(),activeRegency.kingdom(),activeRegency.regent(),activeRegency.permissions(),activeRegency.preservedSuccessor(),activeRegency.appointedAt(),activeRegency.expiresAt(),false,state.revision));
        }else{
            if(activeRegency!=null&&activeRegency.active()&&now()>=activeRegency.expiresAt())state.regencies.put(government.kingdom(),new Regency(activeRegency.id(),activeRegency.kingdom(),activeRegency.regent(),activeRegency.permissions(),activeRegency.preservedSuccessor(),activeRegency.appointedAt(),activeRegency.expiresAt(),false,state.revision));
            state.governments.put(government.kingdom(),government(government,government.capital(),government.offices(),government.mandates(),elected,state.revision));
        }
        state.electedMandates.put(government.kingdom(), winner);
        state.elections.put(id,new Election(value.id(),value.kingdom(),value.candidates(),value.electorate(),value.ballots(),ElectionState.RESOLVED,value.openedAt(),value.deadline(),value.graceUntil(),state.revision,winner));return id.toString();
    }
    static Optional<UUID> uniqueWinner(Election value){Map<UUID,Long> counts=new TreeMap<>();value.candidates().forEach(candidate->counts.put(candidate,0L));
        value.ballots().values().forEach(candidate->counts.put(candidate,counts.get(candidate)+1));long highest=counts.values().stream().mapToLong(Long::longValue).max().orElse(0);
        if(highest==0)return Optional.empty();List<UUID>winners=counts.entrySet().stream().filter(e->e.getValue()==highest).map(Map.Entry::getKey).toList();return winners.size()==1?Optional.of(winners.get(0)):Optional.empty();}
    static ElectionState closureState(Election value,long time){if(time>=value.graceUntil())return ElectionState.EXPIRED;return uniqueWinner(value).isPresent()?ElectionState.RESOLVED:ElectionState.GRACE;}
    static boolean unexpired(Regency value,long time){return value!=null&&value.active()&&time<value.expiresAt();}
    private PoliticalFact transitionFact(UUID source,String kingdom,Action action,UUID actor,String record,PoliticalSavedData.Records state) {
        PoliticalFact.Type type=switch(action){case ADOPT_TRANSITION_RULE->PoliticalFact.Type.TRANSITION_RULE_ADOPTED;case OPEN_ELECTION->PoliticalFact.Type.ELECTION_OPENED;
            case CAST_BALLOT->PoliticalFact.Type.BALLOT_CAST;case CLOSE_ELECTION->{Election e=state.elections.get(parse(record).orElse(new UUID(0,0)));yield e!=null&&e.state()==ElectionState.EXPIRED?PoliticalFact.Type.ELECTION_EXPIRED:e!=null&&e.state()==ElectionState.GRACE?PoliticalFact.Type.ELECTION_GRACE:PoliticalFact.Type.ELECTION_RESOLVED;}
            case APPOINT_REGENT->PoliticalFact.Type.REGENCY_APPOINTED;case END_REGENCY->PoliticalFact.Type.REGENCY_ENDED;default->throw new IllegalArgumentException("Not a transition action");};
        PoliticalFact.Visibility visibility=action==Action.CAST_BALLOT?PoliticalFact.Visibility.PRIVATE:PoliticalFact.Visibility.PUBLIC;
        return new PoliticalFact(source,source,state.revision,now(),kingdom,type,actor,record,Set.of(kingdom),Set.of(actor),visibility,PoliticalFact.Correction.CURRENT,null,summary(type));
    }
    private boolean permitted(ServerPlayer actor, Government g, Permission permission) {
        return permitted(actor.getUUID(), g, permission);
    }
    private boolean activeRegency(String kingdom){return activeRegency(data.records(), kingdom);}
    private boolean activeRegency(PoliticalSavedData.Records records, String kingdom){Regency value=records.regencies.get(kingdom);return value!=null&&value.active()&&now()<value.expiresAt();}
    private boolean permitted(UUID actor, Government g, Permission permission) {
        return permitted(data.records(), actor, g, permission);
    }
    private Optional<dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView> activeCapitalsCrown(String kingdom) {
        if (kingdom == null || kingdom.isBlank() || dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.legacyAllReadOnly()) {
            return Optional.empty();
        }
        Sovereignty crown = sovereignty.apply(kingdom);
        if (crown.mode() == Sovereignty.Mode.UNSUPPORTED) return Optional.empty();
        return dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCrownOf(kingdom);
    }
    private boolean isCapitalsPlayerSovereign(UUID actor, String kingdom) {
        if (actor == null || kingdom == null || kingdom.isBlank()) return false;
        return activeCapitalsCrown(kingdom)
                .map(c -> c.effectivePlayerSovereign(server) && actor.equals(c.effectiveSovereignId()))
                .orElse(false);
    }
    private boolean permitted(PoliticalSavedData.Records records, UUID actor, Government g, Permission permission) {
        if (actor == null || g == null) return false;
        if (kingdoms.getKingdom(new ResourceLocation(g.kingdom())).filter(KingdomView::defined).isEmpty()) return false;
        Optional<dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView> cap = activeCapitalsCrown(g.kingdom());
        if (cap.isPresent() && cap.get().effectivePlayerSovereign(server)) {
            if (actor.equals(cap.get().effectiveSovereignId())) return true;
        }
        if (!definitions.available(g.profileId())) return false;
        Regency regency=records.regencies.get(g.kingdom());
        if(regency!=null&&regency.active()&&now()<regency.expiresAt()&&regency.regent().id().equals(actor)&&regency.permissions().contains(permission))return true;
        if(g.state()!=State.ACTIVE)return false;
        if (g.mandates().getOrDefault(actor, Set.of()).contains(permission)) return true;
        boolean capitalsDisplacedLeader = cap.isPresent() && cap.get().effectivePlayerSovereign(server)
                && !actor.equals(cap.get().effectiveSovereignId());
        return g.offices().values().stream().anyMatch(o -> o.settlement() == null && definitions.available(o.definitionId())
                && !(capitalsDisplacedLeader && LEADER.equals(o.definitionId()))
                && o.holder().equals(new Person(actor, Kind.PLAYER)) && o.terms().permissions().contains(permission));
    }
    private boolean permittedPrincipal(PoliticalSavedData.Records records, Person principal, Government g, Permission permission) {
        if (principal == null || g == null || !definitions.available(g.profileId())) return false;
        if (principal.kind() == Kind.PLAYER) return permitted(records, principal.id(), g, permission);
        if (g.state() != State.ACTIVE) return false;
        if (kingdoms.getKingdom(new ResourceLocation(g.kingdom())).filter(KingdomView::defined).isEmpty()) return false;
        return g.offices().values().stream().anyMatch(o -> o.settlement() == null && definitions.available(o.definitionId())
                && o.holder().equals(principal) && o.terms().permissions().contains(permission));
    }
    private Person signatoryOf(PoliticalSavedData.Records records, Agreement a, String party) {
        Map<String, Person> typed = records.agreementSignatories.get(a.id());
        if (typed != null && typed.containsKey(party)) return typed.get(party);
        UUID raw = a.signatures().get(party);
        return raw == null ? null : new Person(raw, Kind.PLAYER);
    }
    public Optional<Person> signatoryOf(UUID agreementId, String party) {
        thread();
        Agreement a = data.records().agreements.get(agreementId);
        return a == null ? Optional.empty() : Optional.ofNullable(signatoryOf(data.records(), a, party));
    }
    private void authorize(ServerPlayer actor, Government g, Permission permission) {
        check(permitted(actor, g, permission), GovernmentActionPolicy.permissionKey(permission));
    }
    private void authorizeScoped(ServerPlayer actor, Government g, Permission permission, UUID settlement) {
        townsteadLocal(settlement);
        if (permitted(actor, g, permission)) return;
        check(g.state() == State.ACTIVE && g.offices().values().stream().anyMatch(o -> o.settlement() != null
                && o.holder().equals(new Person(actor.getUUID(), Kind.PLAYER)) && definitions.available(o.definitionId())
                && o.terms().permissions().contains(permission) && kingdoms.getSettlement(o.settlement()).map(v -> v.id().equals(settlement) && v.kingdomId().toString().equals(g.kingdom())).orElse(false)),
                Keyed.text("politics.mcakingdoms.refusal.scoped_permission", "This needs the %s responsibility for this settlement.", permission));
    }
    /** A settlement whose local government an operator released to Townstead takes no new local offices or recognitions here (spec 4.2). */
    private void townsteadLocal(UUID settlement) {
        if (settlement == null) return;
        var refusal = dev.otectus.mcakingdoms.compat.townstead.TownsteadAuthority.localRefusal(server, settlement);
        if (refusal.isPresent()) throw refusal.get();
    }
    private SettlementView settlement(String id, String kingdom) {
        SettlementView result = kingdoms.findSettlement(id).orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.settlement_unavailable", "That settlement is no longer available."));
        check(result.kingdomId().toString().equals(kingdom), Keyed.text("politics.mcakingdoms.refusal.settlement_other_kingdom","That settlement belongs to another kingdom.")); return result;
    }
    private TownsteadService townstead() { return KingdomsTownsteadApi.get(server); }
    private Person person(Person candidate, String kingdom, UUID scope) {
        check(candidate != null, Keyed.text("politics.mcakingdoms.refusal.person_required","Choose a person."));
        if (candidate.kind() == Kind.PLAYER) {
            check(knownPlayer.test(candidate.id()), "Unknown player");
            return candidate;
        }
        Entity entity = null;
        for (ServerLevel level : server.getAllLevels()) { entity = level.getEntity(candidate.id()); if (entity != null) break; }
        check(entity instanceof LivingEntity && entity.isAlive() && !(entity instanceof ServerPlayer), Keyed.text("politics.mcakingdoms.refusal.npc_unloaded","That villager must be alive and loaded to be checked."));
        var identity = kingdoms.getCivicIdentity(entity).orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.no_residence","That villager has no known civic residence."));
        UUID residence = identity.residenceSettlement().orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.no_residence","That villager has no known civic residence."));
        SettlementView home = settlement(residence.toString(), kingdom);
        check(scope == null || scope.equals(home.id()), Keyed.text("politics.mcakingdoms.refusal.not_resident_here","That person does not live in this office's settlement."));
        // One adulthood rule for appointments, guild contacts and dynasty checks (spec 8.3): Townstead's Root life stage for
        // an MCA villager when Townstead is installed (a capability probe, never a version match), else MCA's or vanilla's age.
        var adulthood = dev.otectus.mcakingdoms.citizen.NpcAdulthood.evaluate(server, entity);
        switch (adulthood.reason()) {
            case TOWNSTEAD_UNREADABLE -> check(false, Keyed.text("politics.mcakingdoms.refusal.townstead_unreadable","Townstead's life stages cannot be read: its villager and origin data are unavailable."));
            case TOWNSTEAD_UNAVAILABLE -> check(false, Keyed.text("politics.mcakingdoms.refusal.townstead_unavailable","Townstead's life stage for this villager is unavailable."));
            case UNSUPPORTED_KIND, NOT_LOADED -> check(false, Keyed.text("politics.mcakingdoms.refusal.adult_unknown","Adulthood cannot be confirmed for this kind of villager."));
            default -> { }
        }
        check(adulthood.adult(), Keyed.text("politics.mcakingdoms.refusal.not_adult", "That villager is not confirmed as an adult (life stage %s).", adulthood.stage()));
        return candidate;
    }
    private Building building(ServerLevel level, BlockPos position, String kingdom) {
        check(dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, position), Keyed.text("politics.mcakingdoms.refusal.building_unloaded","The building's status is unknown because its location is not loaded."));
        // Townstead's building query, or MCA's own building list without it; either way a probed capability.
        check(townstead().capabilities().contains(TownsteadCapability.READ_BUILDING), Keyed.text("politics.mcakingdoms.refusal.building_capability","Building records cannot be read on this server."));
        var evidence = townstead().buildingEvidenceAt(level, position).orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.building_evidence","No building record was found at that position."));
        // A new recognition needs a finished building; a provider that cannot say keeps the 0.2.x rule (spec 7.2).
        check(evidence.acceptsNewUse(), Keyed.text("politics.mcakingdoms.refusal.building_incomplete", "This building is not complete yet; MCA counts it once it is finished."));
        TownsteadBuildingView b = evidence.building();
        SettlementView settlement = settlement(b.settlementId().toString(), kingdom);
        return new Building("townstead", b.dimension().toString(), b.villageId(), b.buildingId(), settlement.id(), b.type(), b.centerX(), b.centerY(), b.centerZ());
    }
    private UUID propose(ServerPlayer actor, Request r, PoliticalSavedData.Records s, Government g) {
        authorize(actor, g, Permission.PROPOSE);
        return proposeAuthorized(r.definition(), r.counterpart(), r.text(), 0L, null, s, g);
    }
    private UUID proposeAuthorized(String definitionId, String counterpart, String explanation, long customDurationTicks,
                                   UUID replacesAgreement, PoliticalSavedData.Records s, Government g) {
        Government other = s.governments.get(counterpart);
        check(other != null && !other.kingdom().equals(g.kingdom()) && other.state() == State.ACTIVE
                && definitions.available(other.profileId()), Keyed.text("politics.mcakingdoms.refusal.counterpart_unavailable","The other kingdom has no government."));
        Definition baseTerms = definitions.get(definitionId, "agreement");
        Definition terms = customDurationTicks > 0 && customDurationTicks != baseTerms.durationTicks()
                ? new Definition(baseTerms.schema(), baseTerms.kind(), baseTerms.title(), baseTerms.offices(),
                        baseTerms.permissions(), baseTerms.requires(), baseTerms.buildingTypes(), customDurationTicks,
                        baseTerms.maxOffices(), baseTerms.independentApproval(), baseTerms.commissionPool(), baseTerms.clauses())
                : baseTerms;
        for (String prerequisite : terms.requires()) check(s.agreements.values().stream().anyMatch(a -> a.involves(g.kingdom()) && a.involves(other.kingdom())
                && a.definitionId().equals(prerequisite) && active(a)), Keyed.text("politics.mcakingdoms.refusal.requires_prerequisite", "This needs an active %s first.",
                Optional.ofNullable(definitions.snapshot().get(prerequisite)).map(d -> definitionTitle(d.title())).orElse(net.minecraft.network.chat.Component.literal(prerequisite))));
        check(s.agreements.values().stream().noneMatch(a -> !a.id().equals(replacesAgreement)
                && a.involves(g.kingdom()) && a.involves(other.kingdom()) && a.definitionId().equals(definitionId)
                && (active(a) || a.state() == AgreementState.PROPOSED && now() < a.expiresAt())),
                Keyed.text("politics.mcakingdoms.refusal.agreement_exists","An agreement of this type is already pending or in force."));
        UUID id = UUID.randomUUID();
        String safeExplanation = explanation == null ? "" : explanation;
        String termsHash = hash(g.kingdom() + "|" + other.kingdom() + "|" + definitionId + "|" + PoliticalSavedData.JSON.toJson(terms) + "|" + safeExplanation);
        s.agreements.put(id, new Agreement(id, g.kingdom(), other.kingdom(), definitionId, terms, safeExplanation, termsHash,
                Map.of(), AgreementState.PROPOSED, now(), now() + configuredAgreementProposalTicks(), s.revision));
        return id;
    }
    private boolean active(Agreement a) { return a.state() == AgreementState.ACTIVE && now() < a.expiresAt(); }
    /** The agreements in force that {@code kingdom} signed, by id, for documents that seal them (B2). */
    public List<Agreement> activeAgreements(String kingdom) {
        thread();
        return data.records().agreements.values().stream().filter(a -> a.involves(kingdom) && active(a)).sorted(Comparator.comparing(a -> a.id().toString())).limit(64).toList();
    }
    /** A proposed agreement waiting for a signature this viewer may give, for one of the two governments. */
    public record AwaitingSignature(String kingdom, UUID agreement, net.minecraft.network.chat.Component title) { }
    /**
     * Proposals still open for signature where the viewer holds the ratify responsibility of a party that has not signed:
     * only the viewer's own duty, never other governments' pending business.
     */
    public List<AwaitingSignature> awaitingSignature(ServerPlayer viewer, int limit) {
        thread();
        if (!data.writable()) return List.of();
        PoliticalSavedData.Records s = data.records();
        List<AwaitingSignature> out = new ArrayList<>();
        for (Agreement a : s.agreements.values().stream().sorted(Comparator.comparingLong(Agreement::proposedAt).reversed()).toList()) {
            if (out.size() >= limit) break;
            if (a.state() != AgreementState.PROPOSED || now() >= a.expiresAt()) continue;
            for (String kingdom : List.of(a.proposer(), a.recipient()))
                if (!a.signatures().containsKey(kingdom) && permitted(viewer, s.governments.get(kingdom), Permission.RATIFY)) {
                    out.add(new AwaitingSignature(kingdom, a.id(), definitionTitle(a.terms().title())));
                    break;
                }
        }
        return out;
    }
    @Override public AgreementClauseView clause(String first, String second, Clause clause) {
        thread(); Objects.requireNonNull(clause);
        if (!data.writable())
            return new AgreementClauseView(clause, AgreementClauseView.Status.UNAVAILABLE, Optional.empty(), revision(), 0, "civic.agreement_unavailable");
        // PO-04 / SPEC-13: institutionalServices restricts hospitality, workshops and introductions — NOT civic aid or intelligence exchange!
        boolean institutionalClause = clause == Clause.HOSPITALITY || clause == Clause.WORKSHOP_ACCESS || clause == Clause.INTRODUCTIONS;
        if (institutionalClause && !institutionalServices.getAsBoolean())
            return new AgreementClauseView(clause, AgreementClauseView.Status.UNAVAILABLE, Optional.empty(), revision(), 0, "civic.agreement_unavailable");
        if (first.equals(second)) return new AgreementClauseView(clause, AgreementClauseView.Status.NOT_AGREED,
                Optional.empty(), revision(), 0, "civic.agreement_required");
        var state = data.records();
        var agreement = state.agreements.values().stream()
                .filter(a -> a.involves(first) && a.involves(second) && active(a) && a.signatures().size() == 2)
                .filter(a -> a.terms().clauses().contains(clause))
                .sorted(Comparator.comparing(Agreement::id)).findFirst();
        if (agreement.isEmpty()) return new AgreementClauseView(clause, AgreementClauseView.Status.NOT_AGREED,
                Optional.empty(), revision(), 0, "civic.agreement_required");
        var a = agreement.get();
        boolean supportedClause = clause == Clause.HOSPITALITY || clause == Clause.INTRODUCTIONS
                || clause == Clause.WORKSHOP_ACCESS || clause == Clause.CIVIC_AID || clause == Clause.INTELLIGENCE_EXCHANGE;
        boolean available = supportedClause && definitions.available(a.definitionId()) && java.util.stream.Stream.of(first, second).allMatch(id -> {
            var government = state.governments.get(id);
            return government != null && government.state() == State.ACTIVE && definitions.available(government.profileId())
                    && kingdoms.getKingdom(new ResourceLocation(id)).filter(KingdomView::defined).isPresent();
        });
        return new AgreementClauseView(clause, available ? AgreementClauseView.Status.ACTIVE : AgreementClauseView.Status.UNAVAILABLE,
                Optional.of(a.id()), revision(), a.expiresAt(), available ? "civic.agreement_active" : "civic.agreement_unavailable");
    }
    private void agreement(ServerPlayer actor, Request r, PoliticalSavedData.Records s, Government g) {
        Agreement a = s.agreements.get(uuid(r.target())); check(a != null && a.involves(g.kingdom()), "Agreement unavailable");
        authorize(actor, g, Permission.RATIFY);
        check(now() < a.expiresAt(), Keyed.text("politics.mcakingdoms.refusal.agreement_expired", "That agreement has expired."));
        check(definitions.available(a.definitionId()), Keyed.text("politics.mcakingdoms.refusal.agreement_dormant","This agreement's definition is no longer loaded; its kept terms are dormant."));
        Map<String, UUID> signatures = new LinkedHashMap<>(a.signatures());
        AgreementState state;
        long expires = a.expiresAt();
        if (r.action() == Action.SIGN) {
            check(a.state() == AgreementState.PROPOSED, Keyed.text("politics.mcakingdoms.refusal.agreement_not_pending","That agreement is not waiting for signatures."));
            check(a.termsHash().equals(r.termsHash()), Keyed.text("politics.mcakingdoms.refusal.terms_changed","The terms you reviewed are not the current terms; review the proposal again."));
            check(!signatures.containsKey(g.kingdom()), Keyed.text("politics.mcakingdoms.refusal.already_signed","This government has already signed."));
            for (var signature : signatures.entrySet()) {
                Person priorPrincipal = signatoryOf(s, a, signature.getKey());
                check(permittedPrincipal(s, priorPrincipal, s.governments.get(signature.getKey()), Permission.RATIFY),
                        Keyed.text("politics.mcakingdoms.refusal.signatory_lost","An earlier signer lost the ratification responsibility; withdraw it and submit a new proposal."));
            }
            for (String prerequisite : a.terms().requires()) check(s.agreements.values().stream().anyMatch(required -> required.involves(a.proposer())
                    && required.involves(a.recipient()) && required.definitionId().equals(prerequisite) && active(required)), Keyed.text("politics.mcakingdoms.refusal.prerequisite_inactive","The agreement it depends on is no longer in force."));
            signatures.put(g.kingdom(), actor.getUUID());
            Map<String, Person> typed = new LinkedHashMap<>(s.agreementSignatories.getOrDefault(a.id(), Map.of()));
            typed.put(g.kingdom(), new Person(actor.getUUID(), Kind.PLAYER));
            s.agreementSignatories.put(a.id(), typed);
            state = signatures.size() == 2 ? AgreementState.ACTIVE : AgreementState.PROPOSED;
            if (state == AgreementState.ACTIVE) {
                expires = now() + a.terms().durationTicks();
                // Supersede any older active agreement of the same instrument between these two parties (replacement draft).
                for (Agreement prior : List.copyOf(s.agreements.values())) {
                    if (!prior.id().equals(a.id()) && prior.definitionId().equals(a.definitionId())
                            && prior.involves(a.proposer()) && prior.involves(a.recipient()) && active(prior)) {
                        s.agreements.put(prior.id(), new Agreement(prior.id(), prior.proposer(), prior.recipient(),
                                prior.definitionId(), prior.terms(), prior.explanation(), prior.termsHash(),
                                prior.signatures(), AgreementState.TERMINATED, prior.proposedAt(), prior.expiresAt(), s.revision));
                    }
                }
            }
        } else if (r.action() == Action.TERMINATE) {
            check(active(a), Keyed.text("politics.mcakingdoms.refusal.agreement_inactive","That agreement is not in force.")); state = AgreementState.TERMINATED;
        } else {
            check(a.state() == AgreementState.PROPOSED, Keyed.text("politics.mcakingdoms.refusal.agreement_not_pending","That agreement is not waiting for signatures."));
            check(r.action() == Action.DECLINE ? a.recipient().equals(g.kingdom()) : a.proposer().equals(g.kingdom()), Keyed.text("politics.mcakingdoms.refusal.wrong_party","Your government is not the party that can do this."));
            state = r.action() == Action.DECLINE ? AgreementState.DECLINED : AgreementState.WITHDRAWN;
        }
        s.agreements.put(a.id(), new Agreement(a.id(), a.proposer(), a.recipient(), a.definitionId(), a.terms(), a.explanation(), a.termsHash(), signatures, state, a.proposedAt(), expires, s.revision));
    }
    private static boolean open(Petition p) { return p.state() == PetitionState.SUBMITTED || p.state() == PetitionState.UNDER_REVIEW; }
    private UUID petition(ServerPlayer actor, Request r, PoliticalSavedData.Records s) {
        Government g = s.governments.get(r.kingdom()); check(g != null && g.state() == State.ACTIVE && definitions.available(g.profileId()), "Government unavailable");
        Definition terms = definitions.get(r.definition(), "petition");
        check(Set.of("mcakingdoms:institution_petition", "mcakingdoms:honor_petition", "mcakingdoms:introduction_petition").contains(r.definition()),
                Keyed.text("politics.mcakingdoms.refusal.petition_handler","This petition type has no supported way to be handled."));
        check(s.petitions.values().stream().filter(p -> p.requester().equals(actor.getUUID()) && p.kingdom().equals(g.kingdom()) && open(p) && now() < p.expiresAt()).count() < 3, Keyed.text("politics.mcakingdoms.refusal.petition_limit","You may have at most three open petitions per kingdom."));
        check(!r.text().isBlank(), Keyed.text("politics.mcakingdoms.refusal.explain_request","Explain your request."));
        UUID settlement = r.target().isEmpty() ? g.capital() : settlement(r.target(), r.kingdom()).id();
        Building building = r.definition().equals("mcakingdoms:institution_petition") ? building(actor.serverLevel(), new BlockPos(r.x(), r.y(), r.z()), r.kingdom()) : null;
        if (r.definition().equals("mcakingdoms:honor_petition")) person(r.person(), r.kingdom(), null);
        if (r.definition().equals("mcakingdoms:introduction_petition")) check(s.governments.containsKey(r.counterpart()) && !r.counterpart().equals(r.kingdom()), Keyed.text("politics.mcakingdoms.refusal.counterpart_unavailable","The other kingdom has no government."));
        UUID id = UUID.randomUUID();
        s.petitions.put(id, new Petition(id, actor.getUUID(), r.kingdom(), r.definition(), terms, settlement, r.person(), building,
                r.counterpart(), r.text(), PetitionState.SUBMITTED, "", null, now(), now() + terms.durationTicks(), s.revision)); return id;
    }
    private Petition decision(Petition p, PetitionState state, String reason, UUID actor, long revision) {
        return new Petition(p.id(), p.requester(), p.kingdom(), p.definitionId(), p.terms(), p.settlement(), p.nominee(), p.building(), p.counterpart(), p.explanation(), state, reason, actor, p.submittedAt(), p.expiresAt(), revision);
    }
    private void approvePetition(ServerPlayer actor, Petition p, PoliticalSavedData.Records s, Government g) {
        settlement(p.settlement().toString(), g.kingdom());
        switch (p.definitionId()) {
            case "mcakingdoms:institution_petition" -> {
                authorize(actor, g, Permission.RECOGNIZE);
                Building b = p.building();
                ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation(b.dimension())));
                check(level != null, Keyed.text("politics.mcakingdoms.refusal.building_dimension","The building's dimension is not available."));
                Building observed = building(level, new BlockPos(b.x(), b.y(), b.z()), g.kingdom());
                check(observed.villageId() == b.villageId() && observed.buildingId() == b.buildingId(), Keyed.text("politics.mcakingdoms.refusal.institution_gone","The original institution no longer exists."));
                String definition = definitions.snapshot().entrySet().stream().filter(e -> e.getValue().kind().equals("institution") && covers(e.getKey(), e.getValue(), observed.type()))
                        .map(Map.Entry::getKey).sorted().findFirst().orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.no_charter_type","No institution charter covers this building type."));
                recognize(actor, s, g.kingdom(), definition, observed);
            }
            case "mcakingdoms:honor_petition" -> {
                authorize(actor, g, Permission.HONOR);
                honor(actor, s, g.kingdom(), petitionHonor(g.kingdom()), person(p.nominee(), g.kingdom(), null), "Discretionary petition " + p.id(), true);
            }
            case "mcakingdoms:introduction_petition" -> {
                Request proposal = new Request(UUID.randomUUID(), s.revision, Action.PROPOSE, g.kingdom(), "mcakingdoms:diplomatic_recognition", "", null, p.counterpart(), p.explanation(), "", 0, 0, 0);
                propose(actor, proposal, s, g);
            }
            default -> throw Keyed.refuse("politics.mcakingdoms.refusal.fulfillment_handler","This petition has no supported way to be fulfilled.");
        }
    }
    /** Kingdom definitions name the honor an approved honor petition grants; one that does not grants the open bell. */
    static final String PETITION_HONOR_METADATA = "petition_honor";
    static final String DEFAULT_PETITION_HONOR = "mcakingdoms:open_bell";
    private String petitionHonor(String kingdom) {
        ResourceLocation id = ResourceLocation.tryParse(kingdom);
        return id == null ? DEFAULT_PETITION_HONOR : petitionHonor(kingdoms.getKingdom(id).map(KingdomView::metadata).orElse(Map.of()));
    }
    static String petitionHonor(Map<String, String> metadata) {
        String configured = metadata.get(PETITION_HONOR_METADATA);
        return configured != null && ResourceLocation.tryParse(configured) != null ? configured : DEFAULT_PETITION_HONOR;
    }
    /** What the political pages can draw on right now, as the provider bridges report it. */
    private String providerStatus() {
        String receipts = switch (dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.capability()) {
            case "available" -> dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.institutionalCapability().equals("available")
                    ? "MCA: Quests completion receipts available; paid workshop commissions credit honors"
                    : "MCA: Quests completion receipts available for guild deeds; no paid workshop commissions";
            case "absent" -> "MCA: Quests absent, so there are no completion receipts or paid commissions";
            case "not_probed" -> "MCA: Quests not probed yet";
            default -> "MCA: Quests installed, but its completion receipts are unsupported";
        };
        return receipts + "; building evidence " + (townstead().capabilities().contains(TownsteadCapability.READ_BUILDING)
                ? "available" : "unavailable") + ".";
    }
    /**
     * Whether an institution charter covers a building type: its exact type, its family (any tier: {@code kitchen} covers
     * {@code kitchen_l3}, as the data-pack reference documents), or a Townstead mapping's families at its minimum tier.
     */
    static boolean covers(String charter, Definition terms, String type) {
        String family = TownsteadBuildingView.familyOf(type);
        if (terms.buildingTypes().contains(type) || terms.buildingTypes().contains(family)) return true;
        return dev.otectus.mcakingdoms.compat.townstead.TownsteadMappings.institution(charter)
                .filter(rule -> rule.families().contains(family) && TownsteadBuildingView.levelOf(type) >= rule.minimumTier()).isPresent();
    }
    private UUID recognize(ServerPlayer actor, PoliticalSavedData.Records s, String kingdom, String id, Building b) {
        Definition terms = definitions.get(id, "institution");
        check(covers(id, terms, b.type()), Keyed.text("politics.mcakingdoms.refusal.charter_type", "This charter does not cover the building type %s.", b.type()));
        check(s.recognitions.values().stream().noneMatch(v -> v.building().dimension().equals(b.dimension()) && v.building().villageId() == b.villageId() && v.building().buildingId() == b.buildingId()), Keyed.text("politics.mcakingdoms.refusal.already_recognized","This institution is already recognized; use Revalidate instead."));
        UUID record = UUID.randomUUID(); s.recognitions.put(record, new Recognition(record, kingdom, id, terms, b, actor.getUUID(), true, s.revision)); return record;
    }
    private UUID honor(ServerPlayer actor, PoliticalSavedData.Records s, String kingdom, String id, Person person, String evidence, boolean discretionary) {
        check(honorCapacity(s), Keyed.text("politics.mcakingdoms.refusal.honor_capacity","The remaining honor capacity is reserved for accepted institutional work."));
        Definition terms = definitions.get(id, "honor");
        check(s.honors.values().stream().noneMatch(h -> h.kingdom().equals(kingdom) && h.definitionId().equals(id) && h.recipient().equals(person)), Keyed.text("politics.mcakingdoms.refusal.honor_awarded","That honor has already been awarded to this person here."));
        UUID record = UUID.randomUUID(); s.honors.put(record, new Honor(record, kingdom, id, terms, person, actor.getUUID(), evidence, discretionary, true, s.revision)); return record;
    }
    private boolean honorCapacity(PoliticalSavedData.Records records) {
        int reserved=dev.otectus.mcakingdoms.civic.CivicRuntime.get(server).reservedHonorSlots(records.honors.keySet());
        return records.honors.size()+reserved<8192;
    }
    public boolean canPromiseCommissionHonor() { thread();return data.writable()&&honorCapacity(data.records()); }
    /** Internal recipient: frozen recognized-workshop authorization plus durable provider evidence. */
    public boolean recordCommissionHonor(ServerPlayer player, UUID epoch, UUID receipt) {
        thread();if(!data.writable()||player.getServer()!=server)return false;
        var proof=dev.otectus.mcakingdoms.civic.CivicRuntime.get(server).commissionHonor(player,epoch,receipt);
        if(proof.isEmpty())return false;
        var grant=proof.get();var prior=data.records().honors.get(grant.contract());
        String evidence="Verified workshop commission "+grant.contract()+"; provider "+epoch+"/"+receipt;
        if(prior!=null)return prior.recipient().equals(new Person(player.getUUID(),Kind.PLAYER))&&prior.evidence().equals(evidence);
        if(data.records().honors.size()>=8192)return false;
        var next=data.transaction();next.revision++;
        next.honors.put(grant.contract(),new Honor(grant.contract(),grant.kingdom(),grant.honor(),grant.terms(),
                new Person(player.getUUID(),Kind.PLAYER),grant.giver(),evidence,false,true,next.revision));
        // Personal receipt, not a public crime/quest announcement. Existing honor panel shows the award.
        if(!data.commitDurably(server,next))return false;
        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("civic.workshop_honor_awarded"));
        return true;
    }
    @Override public boolean canRecognize(ServerPlayer actor, UUID settlementId) {
        thread(); if (actor.getServer() != server || !data.writable()) return false;
        var settlement = kingdoms.getSettlement(settlementId);
        if (settlement.isEmpty()) return false;
        String kingdom = settlement.get().kingdomId().toString();
        Government government = data.records().governments.get(kingdom);
        if (government == null) {
            try {
                townsteadLocal(settlement.get().id());
                return isCapitalsPlayerSovereign(actor.getUUID(), kingdom);
            } catch (IllegalArgumentException failure) {
                return false;
            }
        }
        try { authorizeScoped(actor, government, Permission.RECOGNIZE, settlement.get().id()); return true; }
        catch (IllegalArgumentException failure) { return false; }
    }
    @Override public boolean authorized(ServerPlayer actor, String kingdom, Permission permission) {
        thread();
        return actor.getServer() == server && !actor.hasDisconnected() && data.writable()
                && permitted(actor.getUUID(), kingdom, permission);
    }
    @Override public boolean isCapital(UUID settlement) {
        thread();
        UUID place = kingdoms.resolveSettlementId(settlement);
        if (data.records().governments.values().stream().anyMatch(g -> kingdoms.resolveSettlementId(g.capital()).equals(place))) {
            return true;
        }
        return !dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.legacyAllReadOnly()
                && dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCapitalForSettlement(place).isPresent();
    }
    @Override public Optional<dev.otectus.mcakingdoms.api.politics.InstitutionView> institution(UUID id) {
        thread(); Recognition recognition = data.records().recognitions.get(id);
        if (recognition == null) return Optional.empty();
        var original = recognition.building();
        var settlement = kingdoms.getSettlement(original.settlement());
        if (settlement.isEmpty()) return Optional.empty();
        var status = dev.otectus.mcakingdoms.api.politics.InstitutionView.Status.AVAILABLE;
        ServerLevel level = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION,
                new ResourceLocation(original.dimension())));
        BlockPos position = new BlockPos(original.x(),original.y(),original.z());
        if (!recognition.active() || !settlement.get().kingdomId().toString().equals(recognition.kingdom()))
            status = dev.otectus.mcakingdoms.api.politics.InstitutionView.Status.SUSPENDED;
        else if (!data.writable() || !definitions.available(recognition.definitionId()))
            status = dev.otectus.mcakingdoms.api.politics.InstitutionView.Status.DEFINITION_UNAVAILABLE;
        else if (level == null || !dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, position))
            status = dev.otectus.mcakingdoms.api.politics.InstitutionView.Status.UNLOADED;
        else if (!townstead().capabilities().contains(TownsteadCapability.READ_BUILDING))
            status = dev.otectus.mcakingdoms.api.politics.InstitutionView.Status.PROVIDER_UNAVAILABLE;
        else {
            var evidence = townstead().buildingEvidenceAt(level,position);
            var current = evidence.map(dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingEvidence::building);
            if (current.isEmpty() || current.get().buildingId()!=original.buildingId()
                    || current.get().villageId()!=original.villageId()
                    || !(current.get().type().equals(original.type()) || covers(recognition.definitionId(), recognition.terms(), current.get().type()))
                    || !kingdoms.getSettlement(current.get().settlementId()).map(s -> s.id().equals(settlement.get().id())).orElse(false))
                status = dev.otectus.mcakingdoms.api.politics.InstitutionView.Status.BUILDING_CHANGED;
            // Suspended, not forgotten: the charter and its history stay and it works again once the building is finished.
            else if (evidence.get().completion() == dev.otectus.mcakingdoms.api.townstead.TownsteadBuildingEvidence.Completion.INCOMPLETE)
                status = dev.otectus.mcakingdoms.api.politics.InstitutionView.Status.BUILDING_INCOMPLETE;
        }
        return Optional.of(new dev.otectus.mcakingdoms.api.politics.InstitutionView(recognition.id(),
                settlement.get().kingdomId(),settlement.get().id(),new ResourceLocation(original.dimension()),position,
                original.type(),recognition.terms().title(),status,data.records().revision));
    }
    @Override public List<dev.otectus.mcakingdoms.api.politics.InstitutionView> knownInstitutions(ServerPlayer viewer,int offset,int limit) {
        thread(); check(viewer.getServer()==server,"Wrong server"); check(offset>=0&&offset<=4096&&limit>0&&limit<=32,Keyed.text("politics.mcakingdoms.refusal.invalid_institution_page","That institution page is not valid."));
        return data.records().recognitions.keySet().stream().sorted().map(this::institution).flatMap(Optional::stream)
                .filter(v -> dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(server).visible(viewer,v.settlement()))
                .skip(offset).limit(limit).toList();
    }
    @Override public Page page(ServerPlayer viewer, UUID requestId, String kingdom, String tab, int offset) {
        thread(); check(viewer.getServer() == server, "Wrong server");
        // Any offset: a reply cut to its byte budget continues from the first row it left out (H08).
        check(offset >= 0 && offset <= 100000, Keyed.text("politics.mcakingdoms.refusal.invalid_offset","That page is not valid."));
        PoliticalSavedData.Records s = data.records(); Government g = s.governments.get(kingdom);
        List<Row> rows = new ArrayList<>();
        // History filters ride in the tab name (H10): history:<group>:<days>:<visibility>, applied to the authorized facts before paging.
        var historyFilter = HistoryFilter.parse(tab);
        switch (historyFilter.isPresent() ? "history" : tab) {
            case "overview" -> {
                if (g == null) rows.add(new Row("", "UNORGANIZED", "An operator may explicitly constitute this kingdom at an existing settlement."));
                else {
                    rows.add(new Row(g.kingdom(), definitions.available(g.profileId()) ? g.state().name() : "DORMANT", g.profileId()));
                    rows.add(new Row(g.capital().toString(), "Capital seat", kingdoms.getSettlement(g.capital()).map(SettlementView::displayName).orElse("Unavailable")));
                    rows.add(new Row("", "Succession preview", g.successor() == null ? "No named successor; vacant leadership remains in interregnum" : successionPreview(g)));
                    House house = s.houses.get(kingdom); if (house != null) rows.add(new Row("", house.name(), house.motto()));
                }
                rows.add(new Row("", "Companion status", providerStatus()));
            }
            case "council" -> {
                var liveCap = activeCapitalsCrown(kingdom);
                if (g != null) {
                    g.offices().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
                        if (LEADER.equals(e.getKey()) && liveCap.isPresent()) {
                            UUID sovId = liveCap.get().effectiveSovereignId();
                            String label = sovId == null ? "vacant (MCA Capitals)" : liveCap.get().sovereignName(server) + " (MCA Capitals)";
                            rows.add(new Row(e.getKey(), e.getValue().terms().title(), label));
                        } else {
                            rows.add(new Row(e.getKey(), e.getValue().terms().title(),
                                    personLabel(e.getValue().holder()) + (e.getValue().settlement() == null ? "" : " at " + dev.otectus.mcakingdoms.interaction.Names.settlement(server, e.getValue().settlement()))));
                        }
                    });
                    if (!g.offices().containsKey(LEADER) && liveCap.isPresent() && liveCap.get().effectiveSovereignId() != null) {
                        rows.add(0, new Row("capitals:sovereign", "Sovereign (MCA Capitals)", liveCap.get().sovereignName(server)));
                    }
                } else if (liveCap.isPresent() && liveCap.get().effectiveSovereignId() != null) {
                    rows.add(new Row("capitals:sovereign", "Sovereign (MCA Capitals)", liveCap.get().sovereignName(server)));
                }
                if (g != null && permitted(viewer, g, Permission.DELEGATE)) g.mandates().forEach((id, permissions) -> rows.add(new Row(id.toString(), "Mandate", permissions.toString())));
            }
            case "agreements" -> s.agreements.values().stream().filter(a -> a.involves(kingdom))
                    .filter(a -> a.signatures().size() == 2 || permitted(viewer, s.governments.get(a.proposer()), Permission.PROPOSE)
                            || permitted(viewer, s.governments.get(a.proposer()), Permission.RATIFY) || permitted(viewer, s.governments.get(a.recipient()), Permission.PROPOSE)
                            || permitted(viewer, s.governments.get(a.recipient()), Permission.RATIFY))
                    .sorted(Comparator.comparing(a -> a.id().toString())).forEach(a -> rows.add(new Row(a.id().toString(), a.terms().title(),
                            (now() >= a.expiresAt() && (a.state() == AgreementState.PROPOSED || a.state() == AgreementState.ACTIVE) ? "EXPIRED" : a.state().name())
                                    + " " + a.proposer() + " ↔ " + a.recipient() + "; " + a.explanation()
                                    + "; signatures=" + a.signatures().keySet() + "; deadline=" + a.expiresAt() + " game ticks"
                                    + (definitions.available(a.definitionId()) ? "" : "; definition unavailable")
                                    + (a.terms().clauses().isEmpty() ? "; ceremonial terms; no operational clauses" : "; clauses=" + a.terms().clauses().stream().sorted().map(c -> c + ": " + (active(a) ? clause(a.proposer(), a.recipient(), c).status() : AgreementClauseView.Status.NOT_AGREED)).collect(Collectors.joining(", ")))
                                    + (a.terms().commissionPool().isEmpty() ? "" : "; opportunity=" + a.terms().commissionPool()), a.termsHash())));
            case "petitions" -> s.petitions.values().stream().filter(p -> p.kingdom().equals(kingdom))
                    .filter(p -> p.requester().equals(viewer.getUUID()) || permitted(viewer, g, Permission.REVIEW))
                    .sorted(Comparator.comparing(p -> p.id().toString())).forEach(p -> rows.add(new Row(p.id().toString(), p.definitionId(),
                            (open(p) && now() >= p.expiresAt() ? "EXPIRED" : p.state().name()) + "; " + p.explanation() + "; " + p.decision())));
            case "institutions" -> s.recognitions.values().stream().filter(r -> r.kingdom().equals(kingdom))
                    .filter(r -> kingdoms.getSettlement(r.building().settlement()).map(settlement ->
                            dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(server).visible(viewer, settlement.id())).orElse(false))
                    .forEach(r -> rows.add(new Row(r.id().toString(), r.terms().title(),
                    r.building().type() + " at " + r.building().x() + "," + r.building().y() + "," + r.building().z() + "; " + (r.active() ? "Recognized; current building eligibility requires revalidation" : "Suspended"))));
            case "honors" -> s.honors.values().stream().filter(h -> h.kingdom().equals(kingdom)).forEach(h -> rows.add(new Row(h.id().toString(), h.terms().title(),
                    h.recipient().id() + "; " + (h.active() ? "Awarded" : "Revoked") + "; " + h.evidence())));
            case "history" -> visibleHistory(viewer).filter(fact -> fact.affectedKingdoms().contains(kingdom))
                    .filter(fact -> historyFilter.map(filter -> filter.accepts(fact, now())).orElse(true))
                    .forEach(fact -> rows.add(new Row(fact.id().toString(), fact.summary(),
                            "Recorded on day " + (fact.gameTime() / 24000 + 1) + ". "
                                    + (fact.actor() == null ? "Government record." : "By " + dev.otectus.mcakingdoms.interaction.Names.player(server, fact.actor()) + ".")
                                    + " Status: " + fact.correction().name().toLowerCase(java.util.Locale.ROOT) + ".")));
            case "succession" -> rows.addAll(dev.otectus.mcakingdoms.politics.dynasty.DynastyPages.rows(dev.otectus.mcakingdoms.politics.dynasty.DynastyService.of(server, this), viewer, kingdom));
            case "development" -> rows.addAll(dev.otectus.mcakingdoms.development.DevelopmentPages.rows(dev.otectus.mcakingdoms.development.DevelopmentService.get(server), viewer, kingdom));
            default -> throw Keyed.refuse("politics.mcakingdoms.refusal.unknown_tab","That government page does not exist.");
        }
        Sovereignty crown = sovereignty.apply(kingdom);
        String diagnostic = !data.writable() ? data.diagnostic() : crown.native_() ? "" : crown.statusKey();
        int start = Math.min(offset, rows.size());
        return new Page(requestId, revision(), kingdom, tab, offset, rows.size() > start + 20,
                rows.subList(start, Math.min(start + 20, rows.size())), definitions.snapshot().entrySet().stream()
                        .sorted(Map.Entry.comparingByKey()).limit(128).map(e -> new Choice(e.getKey(), e.getValue().kind(), e.getValue().title())).toList(),
                actionDenials(viewer, kingdom, g), diagnostic);
    }
    /**
     * A page row as players read it: translated title and detail, naming people, places and kingdoms instead of ids, and
     * the same facts as labelled fields ("State", "Parties", "Signatures") for screens that show records as sections.
     */
    /** The committed fact with this id (the id a {@link PoliticalCommittedEvent}'s notice carries), for presentation (A02). */
    public Optional<PoliticalFact> committedFact(UUID id) {
        thread();
        for (int i = data.records().facts.size() - 1; i >= 0; i--) {
            PoliticalFact fact = data.records().facts.get(i);
            if (fact.id().equals(id)) return Optional.of(fact);
        }
        return Optional.empty();
    }

    /** One political record's current state for a task's Check (F07): {@code agreement}, {@code petition} or {@code election}. */
    public record RecordState(String kind, String state, String detail) { }
    /**
     * The state of the agreement, petition or election {@code recordId}, read without changing anything, when the viewer
     * may see it: a party or authorized official of an agreement (or anyone once it is in effect), the requester, nominee,
     * decider or a reviewing official of a petition, and the visibility rules of {@link #election} for an election.
     */
    public Optional<RecordState> recordState(ServerPlayer viewer, String recordId) {
        thread();
        Optional<UUID> id = parse(recordId);
        if (id.isEmpty()) return Optional.empty();
        var records = data.records();
        Agreement agreement = records.agreements.get(id.get());
        if (agreement != null) {
            boolean party = agreement.state() == AgreementState.ACTIVE || agreement.signatures().containsValue(viewer.getUUID())
                    || viewer.hasPermissions(2);
            for (String kingdom : List.of(agreement.proposer(), agreement.recipient())) {
                Government g = records.governments.get(kingdom);
                party |= permitted(viewer, g, Permission.PROPOSE) || permitted(viewer, g, Permission.RATIFY);
            }
            return party ? Optional.of(new RecordState("agreement", agreement.state().name(), Integer.toString(agreement.signatures().size()))) : Optional.empty();
        }
        Petition petition = records.petitions.get(id.get());
        if (petition != null) {
            boolean party = viewer.getUUID().equals(petition.requester()) || viewer.getUUID().equals(petition.decidedBy())
                    || petition.nominee() != null && viewer.getUUID().equals(petition.nominee().id())
                    || permitted(viewer, records.governments.get(petition.kingdom()), Permission.REVIEW) || viewer.hasPermissions(2);
            return party ? Optional.of(new RecordState("petition", petition.state().name(), petition.decision())) : Optional.empty();
        }
        return election(viewer, id.get()).map(e -> new RecordState("election", e.state().name(), Long.toString(e.graceUntil())));
    }

    public record PresentedRow(net.minecraft.network.chat.Component title, net.minecraft.network.chat.Component detail, List<Field> fields) {
        public PresentedRow { fields = List.copyOf(fields); }
        public PresentedRow(net.minecraft.network.chat.Component title, net.minecraft.network.chat.Component detail) { this(title, detail, List.of()); }
    }
    /** One labelled fact of a presented row. */
    public record Field(net.minecraft.network.chat.Component label, net.minecraft.network.chat.Component value) { }
    private static Field f(String key, String fallback, net.minecraft.network.chat.Component value) {
        return new Field(net.minecraft.network.chat.Component.translatableWithFallback("politics.mcakingdoms.field." + key, fallback), value);
    }

    private static net.minecraft.network.chat.Component p(String key, String fallback, Object... args) {
        return net.minecraft.network.chat.Component.translatableWithFallback("politics.mcakingdoms.row." + key, fallback, args);
    }
    private net.minecraft.network.chat.Component definitionTitle(String title) {
        return dev.otectus.mcakingdoms.interaction.PlayerWords.isKey(title)
                ? net.minecraft.network.chat.Component.translatableWithFallback(title, dev.otectus.mcakingdoms.interaction.PlayerWords.text(title))
                : net.minecraft.network.chat.Component.literal(title);
    }
    private net.minecraft.network.chat.Component kingdomName(String kingdom) {
        return kingdoms.getKingdom(ResourceLocation.tryParse(kingdom) == null ? new ResourceLocation("minecraft", "missing") : new ResourceLocation(kingdom))
                .map(k -> (net.minecraft.network.chat.Component) net.minecraft.network.chat.Component.translatableWithFallback(k.translationKey(), dev.otectus.mcakingdoms.interaction.PlayerWords.text(k.translationKey())))
                .orElse(net.minecraft.network.chat.Component.literal(kingdom));
    }
    private static net.minecraft.network.chat.Component enumWords(Enum<?> value) {
        return dev.otectus.mcakingdoms.interaction.ActionRegistry.enumLabel(value);
    }
    /** Each clause of {@code a} with its current state, in the reader's language. */
    private net.minecraft.network.chat.Component clauseWords(Agreement a) {
        var words = net.minecraft.network.chat.Component.empty();
        boolean first = true;
        for (Clause c : a.terms().clauses().stream().sorted().toList()) {
            if (!first) words.append(", ");
            first = false;
            var status = active(a) ? clause(a.proposer(), a.recipient(), c).status() : AgreementClauseView.Status.NOT_AGREED;
            words.append(p("clause", "%s (%s)", enumWords(c), enumWords(status)));
        }
        return words;
    }
    /**
     * Presents the rows of a page this viewer was already allowed to read. Each row's record is looked up by its id, so
     * no extra record can appear; the API's {@link Row} strings are left exactly as they were.
     */
    public List<PresentedRow> present(ServerPlayer viewer, Page page) {
        thread();
        if (page.tab().equals("succession"))
            return dev.otectus.mcakingdoms.politics.dynasty.DynastyPages.present(dev.otectus.mcakingdoms.politics.dynasty.DynastyService.of(server, this), viewer, page.kingdom(), page.rows());
        if (page.tab().equals("development"))
            return dev.otectus.mcakingdoms.development.DevelopmentPages.present(dev.otectus.mcakingdoms.development.DevelopmentService.get(server), viewer, page.rows());
        PoliticalSavedData.Records s = data.records(); Government g = s.governments.get(page.kingdom());
        List<PresentedRow> out = new ArrayList<>();
        for (Row row : page.rows()) {
            net.minecraft.network.chat.Component title = definitionTitle(row.title()), detail = net.minecraft.network.chat.Component.literal(row.detail());
            List<Field> fields = new ArrayList<>();
            Optional<UUID> id = parse(row.id());
            switch (HistoryFilter.parse(page.tab()).isPresent() ? "history" : page.tab()) {
                case "overview" -> {
                    if (row.title().equals("UNORGANIZED")) {
                        title = p("unorganized", "No government yet");
                        detail = openFounding.getAsBoolean()
                                ? p("unorganized.open", "An operator, or a player whose recorded residence is in this kingdom, can establish its first government with Establish a government.")
                                : p("unorganized.closed", "An operator can establish this kingdom's first government with Establish a government.");
                        fields.add(f("government", "Government", p("unorganized", "No government yet")));
                        fields.add(f("founding", "Who can found it", openFounding.getAsBoolean() ? p("founding.open", "An operator, or a resident of this kingdom naming themselves leader")
                                : p("founding.closed", "Only an operator")));
                    } else if (g != null && row.id().equals(g.kingdom())) {
                        title = p("overview.status", "Government status");
                        net.minecraft.network.chat.Component constitution = definitions.available(g.profileId()) ? definitionTitle(g.constitution().title()) : net.minecraft.network.chat.Component.literal(g.profileId());
                        detail = p("constitution", "Constitution: %s", constitution);
                        fields.add(f("state", "State", definitions.available(g.profileId()) ? enumWords(g.state()) : p("dormant", "Dormant")));
                        fields.add(f("constitution", "Constitution", constitution));
                    } else if (row.title().equals("Capital seat")) {
                        title = p("capital", "Capital seat");
                        fields.add(f("capital", "Capital", net.minecraft.network.chat.Component.literal(row.detail())));
                    } else if (row.title().equals("Succession preview")) {
                        title = p("succession", "Succession preview");
                        if (g != null && g.successor() == null) {
                            detail = p("succession.none", "No named successor; a vacant leadership stays in interregnum.");
                            fields.add(f("successor", "Named successor", p("successor.none", "None")));
                        } else if (g != null) {
                            net.minecraft.network.chat.Component who = net.minecraft.network.chat.Component.literal(personLabel(g.successor()));
                            if (elected(s, g.kingdom(), g.successor())) who = p("succession.elected", "%s (elected)", who);
                            String pending = "";
                            try { person(g.successor(), g.kingdom(), null); } catch (IllegalArgumentException unavailable) { pending = unavailable.getMessage(); }
                            detail = pending.isEmpty() ? p("succession.eligible", "%s; currently eligible; a confirmed vacancy is required.", who)
                                    : p("succession.pending", "%s; pending: %s", who, pending);
                            fields.add(f("successor", "Named successor", who));
                            fields.add(f("succession_status", "Status", pending.isEmpty() ? p("succession.status.eligible", "Eligible; takes office only after a confirmed vacancy")
                                    : p("succession.status.pending", "Pending: %s", pending)));
                        }
                    } else if (row.title().equals("Companion status")) {
                        title = p("providers", "Companion status");
                        detail = providerStatusComponent();
                        fields.add(f("providers", "Companion services", detail));
                    } else {
                        // A recorded house: its name and motto are player-authored and stay literal.
                        title = net.minecraft.network.chat.Component.literal(row.title());
                        fields.add(f("house", "Political house", title));
                        if (!row.detail().isBlank()) fields.add(f("motto", "Motto", net.minecraft.network.chat.Component.literal(row.detail())));
                    }
                }
                case "council" -> {
                    if (row.id().equals("capitals:sovereign")) {
                        title = net.minecraft.network.chat.Component.literal("♛ ").append(p("capitals.sovereign_title", "Sovereign (MCA Capitals)"));
                        detail = net.minecraft.network.chat.Component.literal(row.detail());
                        fields.add(f("office", "Office", title));
                        fields.add(f("holder", "Held by", detail));
                        fields.add(f("jurisdiction", "Where", p("jurisdiction.kingdom", "Kingdom-wide")));
                    } else if (row.title().equals("Mandate") && id.isPresent() && g != null) {
                        title = p("mandate", "Mandate: %s", dev.otectus.mcakingdoms.interaction.Names.player(server, id.get()));
                        var permissions = net.minecraft.network.chat.Component.empty(); boolean first = true;
                        for (Permission permission : g.mandates().getOrDefault(id.get(), Set.of()).stream().sorted().toList()) {
                            if (!first) permissions.append(", "); first = false; permissions.append(enumWords(permission));
                        }
                        detail = permissions;
                        fields.add(f("player", "Player", net.minecraft.network.chat.Component.literal(dev.otectus.mcakingdoms.interaction.Names.player(server, id.get()))));
                        fields.add(f("responsibilities", "Granted responsibilities", permissions));
                    } else if (g != null && g.offices().containsKey(row.id())) {
                        Office office = g.offices().get(row.id());
                        var liveCap = LEADER.equals(row.id()) ? activeCapitalsCrown(page.kingdom()) : Optional.<dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView>empty();
                        // A02: the same mark the office badge shows above the holder, so the list and the world agree.
                        title = net.minecraft.network.chat.Component.literal(row.id().equals(LEADER) || row.id().startsWith(LEADER + "@") ? "♛ " : "⚑ ").append(title);
                        String holderDisplay = liveCap.isPresent()
                                ? (liveCap.get().effectiveSovereignId() == null ? "vacant" : liveCap.get().sovereignName(server))
                                : personLabel(office.holder());
                        detail = office.settlement() == null ? p("holder", "%s", holderDisplay)
                                : p("holder.at", "%s at %s", holderDisplay, dev.otectus.mcakingdoms.interaction.Names.settlement(server, office.settlement()));
                        fields.add(f("office", "Office", title));
                        fields.add(f("holder", "Held by", net.minecraft.network.chat.Component.literal(holderDisplay)));
                        fields.add(f("jurisdiction", "Where", office.settlement() == null ? p("jurisdiction.kingdom", "Kingdom-wide")
                                : net.minecraft.network.chat.Component.literal(dev.otectus.mcakingdoms.interaction.Names.settlement(server, office.settlement()))));
                        var responsibilities = net.minecraft.network.chat.Component.empty(); boolean first = true;
                        for (Permission permission : office.terms().permissions().stream().sorted().toList()) {
                            if (!first) responsibilities.append(", "); first = false; responsibilities.append(enumWords(permission));
                        }
                        if (!first) fields.add(f("office_responsibilities", "Responsibilities", responsibilities));
                    }
                }
                case "agreements" -> {
                    Agreement a = id.map(s.agreements::get).orElse(null);
                    if (a != null) {
                        boolean expired = now() >= a.expiresAt() && (a.state() == AgreementState.PROPOSED || a.state() == AgreementState.ACTIVE);
                        var state = expired ? enumWords(AgreementState.EXPIRED) : enumWords(a.state());
                        var parties = p("parties", "%s and %s", kingdomName(a.proposer()), kingdomName(a.recipient()));
                        var signatures = p("signatures", "%s of 2 signatures", a.signatures().size());
                        var timing = expired ? p("expired", "expired") : p("expires", "expires in %s", dev.otectus.mcakingdoms.interaction.Names.remainingText(server, a.expiresAt()));
                        var clauses = a.terms().clauses().isEmpty() ? p("ceremonial", "ceremonial terms; no operational clauses") : p("clauses", "clauses: %s", clauseWords(a));
                        var text = net.minecraft.network.chat.Component.empty().append(state).append(" · ").append(parties).append(" · ").append(signatures).append(" · ").append(timing);
                        if (!definitions.available(a.definitionId())) text.append(" · ").append(p("definition_unavailable", "its definition is no longer loaded"));
                        text.append(" · ").append(clauses);
                        if (!a.explanation().isBlank()) text.append("\n").append(p("terms", "Terms: %s", Keyed.component(a.explanation())));
                        detail = text;
                        fields.add(f("agreement", "Agreement", title));
                        fields.add(f("state", "State", state));
                        fields.add(f("parties", "Parties", parties));
                        var signed = net.minecraft.network.chat.Component.empty(); boolean first = true;
                        for (String kingdom : a.signatures().keySet()) { if (!first) signed.append(", "); first = false; signed.append(kingdomName(kingdom)); }
                        fields.add(f("signatures", "Signatures", first ? signatures : p("signatures.by", "%s: %s", signatures, signed)));
                        if (a.state() == AgreementState.PROPOSED && !expired) {
                            var waiting = net.minecraft.network.chat.Component.empty(); boolean any = false;
                            for (String kingdom : List.of(a.proposer(), a.recipient())) if (!a.signatures().containsKey(kingdom)) { if (any) waiting.append(", "); any = true; waiting.append(kingdomName(kingdom)); }
                            fields.add(f("next", "Next step", p("next.sign", "Waiting for the signature of %s", waiting)));
                        }
                        fields.add(f("timing", "Timing", timing));
                        fields.add(f("clauses", "What it allows", clauses));
                        if (!a.explanation().isBlank()) fields.add(f("terms", "Terms", Keyed.component(a.explanation())));
                    }
                }
                case "petitions" -> {
                    Petition petition = id.map(s.petitions::get).orElse(null);
                    if (petition != null) {
                        title = definitionTitle(petition.terms().title());
                        boolean expired = open(petition) && now() >= petition.expiresAt();
                        var state = expired ? enumWords(PetitionState.EXPIRED) : enumWords(petition.state());
                        var requester = net.minecraft.network.chat.Component.literal(dev.otectus.mcakingdoms.interaction.Names.player(server, petition.requester()));
                        var text = net.minecraft.network.chat.Component.empty().append(state)
                                .append(" · ").append(p("requested_by", "requested by %s", requester));
                        if (!petition.explanation().isBlank()) text.append("\n").append(p("reason", "Reason: %s", Keyed.component(petition.explanation())));
                        if (!petition.decision().isBlank()) text.append("\n").append(p("decision", "Decision: %s", Keyed.component(petition.decision())));
                        detail = text;
                        fields.add(f("request", "Request", title));
                        fields.add(f("requester", "Requested by", requester));
                        fields.add(f("state", "State", state));
                        if (!petition.explanation().isBlank()) fields.add(f("reason_given", "Reason given", Keyed.component(petition.explanation())));
                        if (!petition.decision().isBlank()) fields.add(f("decision", "Decision", net.minecraft.network.chat.Component.literal(petition.decision())));
                        if (open(petition) && !expired) fields.add(f("next", "Next step", p("next.review", "Waiting for an official who holds the review responsibility")));
                    }
                }
                case "institutions" -> {
                    Recognition r = id.map(s.recognitions::get).orElse(null);
                    if (r != null) {
                        var status = r.active() ? p("recognized", "recognized; its building is checked again when revalidated") : p("suspended", "suspended");
                        detail = p("institution", "%s at %s; %s", r.building().type(), r.building().x() + ", " + r.building().y() + ", " + r.building().z(), status);
                        fields.add(f("institution", "Recognized for", title));
                        fields.add(f("building", "Building", net.minecraft.network.chat.Component.literal(r.building().type())));
                        fields.add(f("location", "Location", net.minecraft.network.chat.Component.literal(r.building().x() + ", " + r.building().y() + ", " + r.building().z())));
                        fields.add(f("verification", "Status", status));
                        fields.add(f("meaning", "What this means", p("institution.meaning", "Recognition lets civic services use this building. It does not build anything and does not guarantee a provider is available.")));
                    }
                }
                case "honors" -> {
                    Honor h = id.map(s.honors::get).orElse(null);
                    if (h != null) {
                        var status = h.active() ? p("awarded", "in force") : p("revoked", "revoked");
                        detail = p("honor", "Awarded to %s; %s%s", personLabel(h.recipient()), status,
                                h.evidence().isBlank() ? net.minecraft.network.chat.Component.empty() : p("evidence", ". Reason: %s", h.evidence()));
                        fields.add(f("honor", "Honor", title));
                        fields.add(f("recipient", "Awarded to", net.minecraft.network.chat.Component.literal(personLabel(h.recipient()))));
                        fields.add(f("status", "Status", status));
                        if (!h.evidence().isBlank()) fields.add(f("reason", "Reason", net.minecraft.network.chat.Component.literal(h.evidence())));
                        fields.add(f("meaning", "What this means", p("honor.meaning", "An honor records the kingdom's recognition. It is not an office and grants no permissions.")));
                    }
                }
                case "history" -> {
                    PoliticalFact fact = id.flatMap(value -> s.facts.stream().filter(fa -> fa.id().equals(value)).findFirst()).map(this::corrected).orElse(null);
                    if (fact != null) {
                        title = net.minecraft.network.chat.Component.translatableWithFallback("politics.mcakingdoms.fact." + fact.type().name().toLowerCase(Locale.ROOT), fact.summary());
                        var by = fact.actor() == null ? p("fact.government", "Government record.") : p("fact.by", "By %s.", dev.otectus.mcakingdoms.interaction.Names.player(server, fact.actor()));
                        detail = p("fact", "Recorded on day %s. %s Status: %s.", fact.gameTime() / 24000 + 1, by, enumWords(fact.correction()));
                        fields.add(f("event", "Event", title));
                        fields.add(f("when", "When", p("day", "Day %s", fact.gameTime() / 24000 + 1)));
                        fields.add(f("by", "Recorded by", fact.actor() == null ? p("fact.government.short", "The government")
                                : net.minecraft.network.chat.Component.literal(dev.otectus.mcakingdoms.interaction.Names.player(server, fact.actor()))));
                        fields.add(f("status", "Status", enumWords(fact.correction())));
                        fields.add(f("history_note", "Note", p("history.note", "History is a record of what happened; it cannot be replayed or undone from here.")));
                    }
                }
                default -> { }
            }
            out.add(new PresentedRow(title, detail, fields));
        }
        return out;
    }

    /**
     * The Kingdom page header for this viewer: government status, leader and capital, open elections and regency, and the
     * responsibilities the viewer holds here (their own only). Public facts and the viewer's own state; no ballots.
     */
    public List<net.minecraft.network.chat.Component> header(ServerPlayer viewer, String kingdom) {
        thread();
        List<net.minecraft.network.chat.Component> lines = new ArrayList<>();
        Sovereignty crown = sovereignty.apply(kingdom);
        boolean showedCapitalsSovereign = false;
        if (!crown.native_()) {
            // Read-through (C3): the crown as Capitals records it; only public court roles, no family ties or private records.
            lines.add(dev.otectus.mcakingdoms.interaction.PlayerWords.component(crown.statusKey()));
            if (crown.mode() == Sovereignty.Mode.CAPITALS || crown.mode() == Sovereignty.Mode.UNMAPPED) {
                var capOpt = activeCapitalsCrown(kingdom);
                if (capOpt.isPresent()) {
                    var capital = capOpt.get();
                    showedCapitalsSovereign = true;
                    UUID sovId = capital.effectiveSovereignId();
                    lines.add(p("header.capitals.sovereign", "Sovereign (MCA Capitals): %s",
                            sovId == null ? p("header.leader.vacant", "vacant") : net.minecraft.network.chat.Component.literal(capital.sovereignName(server))));
                    if (capital.heir() != null) lines.add(p("header.capitals.heir", "Heir (MCA Capitals): %s", net.minecraft.network.chat.Component.literal(personName(capital.heir()))));
                    if (capital.mourning()) lines.add(p("header.capitals.mourning", "The court is in mourning."));
                }
            }
        }
        PoliticalSavedData.Records s = data.records(); Government g = s.governments.get(kingdom);
        if (g == null) {
            if (!showedCapitalsSovereign) {
                lines.add(p("header.none", "No government yet."));
                lines.add(openFounding.getAsBoolean() ? p("header.none.open", "A resident of this kingdom, or an operator, can found its first government; Check whether you can found a government explains your case.")
                        : p("header.none.closed", "Only an operator can found its first government on this server."));
            } else {
                var held = Arrays.stream(Permission.values()).filter(permission -> permitted(viewer.getUUID(), kingdom, permission)).toList();
                if (!held.isEmpty()) {
                    lines.add(p("header.yours.heading", "Your responsibilities").copy().withStyle(net.minecraft.ChatFormatting.BOLD));
                    for (int i = 0; i < held.size(); i += 3) {
                        var line = net.minecraft.network.chat.Component.empty();
                        for (int j = i; j < Math.min(held.size(), i + 3); j++) {
                            if (j > i) line.append(" · ");
                            line.append(enumWords(held.get(j)));
                        }
                        lines.add(line);
                    }
                }
            }
            return lines;
        }
        Office leader = g.offices().get(LEADER);
        if (!showedCapitalsSovereign) {
            lines.add(p("header.leader.holder", "Leader: %s", leader == null ? p("header.leader.vacant", "vacant")
                    : net.minecraft.network.chat.Component.literal(personLabel(leader.holder()))));
        }
        if (leader != null) lines.add(p("header.leader.office", "Office: %s", definitionTitle(leader.terms().title())));
        lines.add(p("header.capital", "Capital: %s", kingdoms.getSettlement(g.capital()).map(v -> (net.minecraft.network.chat.Component) net.minecraft.network.chat.Component.literal(v.displayName()))
                .orElse(p("header.capital.unavailable", "unavailable"))));
        Regency regency = s.regencies.get(kingdom);
        if (regency != null && regency.active() && now() < regency.expiresAt())
            lines.add(p("header.regency", "Regency: %s, for %s more", personLabel(regency.regent()), dev.otectus.mcakingdoms.interaction.Names.remainingText(server, regency.expiresAt())));
        for (var election : elections(viewer, 0, 64)) {
            if (!election.kingdom().equals(kingdom) || election.state() != ElectionState.OPEN) continue;
            lines.add(p("header.election", "Election open: %s of %s ballots cast; closes in %s; %s", election.ballotsCast(), election.electorateSize(),
                    dev.otectus.mcakingdoms.interaction.Names.remainingText(server, election.deadline()),
                    election.viewerVoted() ? p("header.election.voted", "your vote is recorded") : election.viewerEligible() ? p("header.election.not_voted", "you may vote")
                            : p("header.election.not_eligible", "you are not in its electorate")));
        }
        if (crown.native_()) lines.addAll(dev.otectus.mcakingdoms.politics.dynasty.DynastyPages.header(dev.otectus.mcakingdoms.politics.dynasty.DynastyService.of(server, this), viewer, kingdom));
        var held = Arrays.stream(Permission.values()).filter(permission -> permitted(viewer.getUUID(), kingdom, permission)).toList();
        if (held.isEmpty()) lines.add(p("header.yours.none", "Your responsibilities here: none. You can read its public records and send petitions."));
        else {
            lines.add(p("header.yours.heading", "Your responsibilities").copy().withStyle(net.minecraft.ChatFormatting.BOLD));
            for (int i = 0; i < held.size(); i += 3) {
                var line = net.minecraft.network.chat.Component.empty();
                for (int j = i; j < Math.min(held.size(), i + 3); j++) {
                    if (j > i) line.append(" · ");
                    line.append(enumWords(held.get(j)));
                }
                lines.add(line);
            }
        }
        return lines;
    }
    private net.minecraft.network.chat.Component providerStatusComponent() {
        var receipts = switch (dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.capability()) {
            case "available" -> dev.otectus.mcakingdoms.compat.quests.receipts.QuestCompletionBridge.institutionalCapability().equals("available")
                    ? p("providers.quests", "MCA Quests completion receipts are available, so paid workshop commissions credit honors")
                    : p("providers.quests_receipts_only", "MCA Quests completion receipts are available for guild deeds; this MCA Quests build has no paid workshop commissions");
            case "absent" -> p("providers.no_quests", "MCA Quests is not installed, so there are no completion receipts or paid commissions");
            case "not_probed" -> p("providers.not_probed", "MCA Quests has not been checked yet");
            default -> p("providers.unsupported", "MCA Quests is installed, but its completion receipts are unsupported");
        };
        return p("providers.line", "%s; building evidence %s.", receipts, townstead().capabilities().contains(TownsteadCapability.READ_BUILDING)
                ? p("providers.available", "available") : p("providers.unavailable", "unavailable"));
    }
    private String successionPreview(Government government) {
        String label = personLabel(government.successor()) + (elected(data.records(), government.kingdom(), government.successor()) ? " (elected)" : "");
        try { person(government.successor(), government.kingdom(), null); return label + "; currently eligible; confirmed vacancy required"; }
        catch (IllegalArgumentException unavailable) { return label + "; pending: " + unavailable.getMessage(); }
    }
    /**
     * Open founding: the actor names themselves leader and their civic residence is the chosen capital. Both sides are
     * compared as current settlement ids, so a residence recorded before a merge still names the merged settlement.
     */
    private boolean residentFounder(ServerPlayer actor, Request r) {
        if (!openFounding.getAsBoolean() || r.person() == null || r.person().kind() != Kind.PLAYER || !r.person().id().equals(actor.getUUID())) return false;
        Optional<UUID> capital;
        try { capital = kingdoms.findSettlement(r.target()).map(SettlementView::id).map(kingdoms::resolveSettlementId); }
        catch (IllegalArgumentException ambiguous) { return false; }
        return capital.isPresent() && kingdoms.getCivicIdentity(actor).flatMap(dev.otectus.mcakingdoms.api.CivicIdentityView::residenceSettlement)
                .map(kingdoms::resolveSettlementId).map(capital.get()::equals).orElse(false);
    }
    /** Whether the viewer's recorded residence lies in {@code kingdom}, so resident founding could apply there. */
    private boolean residentOf(ServerPlayer viewer, String kingdom) {
        return kingdoms.getCivicIdentity(viewer).flatMap(dev.otectus.mcakingdoms.api.CivicIdentityView::residenceSettlement)
                .map(kingdoms::resolveSettlementId).flatMap(kingdoms::getSettlement).map(home -> home.kingdomId().toString().equals(kingdom)).orElse(false);
    }
    private String personLabel(Person person) {
        if (person.kind() == Kind.PLAYER) {
            var player = server.getPlayerList().getPlayer(person.id());
            if (player != null) return player.getName().getString();
        } else for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(person.id());
            if (entity != null) return entity.getName().getString();
        }
        return person.kind() == Kind.PLAYER ? dev.otectus.mcakingdoms.interaction.Names.player(server, person.id()) : "an absent " + dev.otectus.mcakingdoms.interaction.Names.lower(dev.otectus.mcakingdoms.interaction.Names.words(person.kind()));
    }
    /** The page's generic availability: each action's refusal for some target, from the one shared policy (H02). */
    private Map<Action, String> actionDenials(ServerPlayer viewer, String kingdom, Government g) {
        var facts = facts(viewer, kingdom, g, data.records());
        Map<Action, String> reasons = new EnumMap<>(Action.class);
        for (Action action : Action.values()) reasons.put(action, GovernmentActionPolicy.denial(facts, action, GovernmentActionPolicy.Target.ANY).orElse(""));
        return reasons;
    }
    /** The facts {@link GovernmentActionPolicy} decides from, read from {@code records} on the server thread. */
    private GovernmentActionPolicy.Facts facts(ServerPlayer actor, String kingdom, Government g, PoliticalSavedData.Records records) {
        String key = g == null ? kingdom : g.kingdom();
        boolean scopedRecognition = g != null && g.state() == State.ACTIVE && g.offices().values().stream()
                .anyMatch(o -> o.settlement() != null && o.holder().equals(new Person(actor.getUUID(), Kind.PLAYER))
                        && o.terms().permissions().contains(Permission.RECOGNIZE) && definitions.available(o.definitionId()));
        return new GovernmentActionPolicy.Facts(actor.getUUID(), actor.hasPermissions(2), data.writable(), sovereignty.apply(key), g,
                g != null && definitions.available(g.profileId()), records.electedMandates.get(key), g != null && activeRegency(g.kingdom()),
                permission -> permitted(actor, g, permission), scopedRecognition, openFounding.getAsBoolean(), g == null && residentOf(actor, kingdom),
                isCapitalsPlayerSovereign(actor.getUUID(), key));
    }
    /**
     * Why {@code viewer} cannot take {@code action} on {@code target} in {@code kingdom} now: the bundled key the mutation
     * would refuse with, or empty (H02). Previews ask this per target, so an elected leader's office is never offered for
     * removal; the mutation asks it again when it runs.
     */
    public Optional<String> actionDenial(ServerPlayer viewer, String kingdom, Action action, GovernmentActionPolicy.Target target) {
        thread();
        return GovernmentActionPolicy.denial(facts(viewer, kingdom, data.records().governments.get(kingdom), data.records()), action, target);
    }
    /** One occupied office as the removal form lists it: its key, holder and whether this viewer may vacate it (H02). */
    public record OccupiedOffice(String key, String definitionId, String title, Person holder, String holderName, UUID settlement, Optional<String> removal) {
        /** The scope part of the stored key, exactly as a removal request must name it (a pre-merge id stays as stored). */
        public String scope() { int at = key.indexOf('@'); return at < 0 ? "" : key.substring(at + 1); }
    }
    /** The kingdom's occupied offices in key order, each with this viewer's removal decision. Office holders are public. */
    public List<OccupiedOffice> occupiedOffices(ServerPlayer viewer, String kingdom) {
        thread();
        Government g = data.records().governments.get(kingdom);
        if (g == null) return List.of();
        var facts = facts(viewer, kingdom, g, data.records());
        return g.offices().entrySet().stream().sorted(Map.Entry.comparingByKey()).map(e -> new OccupiedOffice(e.getKey(), e.getValue().definitionId(),
                e.getValue().terms().title(), e.getValue().holder(), personLabel(e.getValue().holder()),
                e.getValue().settlement() == null ? null : kingdoms.resolveSettlementId(e.getValue().settlement()),
                GovernmentActionPolicy.denial(facts, Action.REMOVE_OFFICE, GovernmentActionPolicy.Target.office(e.getKey())))).toList();
    }
    @SubscribeEvent public void preflight(SettlementMutationPreflightEvent event) {
        if (event.server() != server) return;
        if (!data.writable()) { event.reject(Keyed.text("politics.mcakingdoms.refusal.merge.read_only","Political records are read-only, so settlement references cannot be checked.")); return; }
        UUID source = event.source().id();
        for (Government g : data.records().governments.values()) {
            boolean seat = kingdoms.getSettlement(g.capital()).map(v -> v.id().equals(source)).orElse(false);
            if (seat && !event.destinationKingdom().toString().equals(g.kingdom())) {
                event.reject(Keyed.text("politics.mcakingdoms.refusal.merge.capital","Choose another capital before changing this settlement's kingdom.")); return;
            }
        }
        if (event.mergeTarget().isPresent()) {
            UUID target = event.mergeTarget().get().id();
            for (Government g : data.records().governments.values()) {
                Set<String> sourceOffices = new HashSet<>();
                Set<String> targetOffices = new HashSet<>();
                for (Office office : g.offices().values()) if (office.settlement() != null) {
                    UUID scope = kingdoms.getSettlement(office.settlement()).orElseThrow().id();
                    if (scope.equals(source)) sourceOffices.add(office.definitionId());
                    if (scope.equals(target)) targetOffices.add(office.definitionId());
                }
                if (!Collections.disjoint(sourceOffices, targetOffices)) {
                    event.reject(Keyed.text("politics.mcakingdoms.refusal.merge.office","Both settlements have holders of the same local office; remove one appointment before merging.")); return;
                }
            }
            boolean sourceRecognition = data.records().recognitions.values().stream().anyMatch(r -> r.active() && kingdoms.getSettlement(r.building().settlement()).map(v -> v.id().equals(source)).orElse(false));
            boolean targetRecognition = data.records().recognitions.values().stream().anyMatch(r -> r.active() && kingdoms.getSettlement(r.building().settlement()).map(v -> v.id().equals(target)).orElse(false));
            if (sourceRecognition && targetRecognition) event.reject(Keyed.text("politics.mcakingdoms.refusal.merge.charters","Both settlements have active institution charters; suspend the source charters before merging."));
        }
        if (!event.source().kingdomId().equals(event.destinationKingdom())) {
            if (data.records().recognitions.values().stream()
                    .anyMatch(r -> r.active() && kingdoms.getSettlement(r.building().settlement()).map(v -> v.id().equals(source)).orElse(false))) {
                event.reject(Keyed.text("politics.mcakingdoms.refusal.reassign.charters","This settlement has active institution charters; suspend them before changing its kingdom."));
                return;
            }
            if (data.records().governments.values().stream().flatMap(g -> g.offices().values().stream())
                    .anyMatch(o -> o.settlement() != null && kingdoms.resolveSettlementId(o.settlement()).equals(source))) {
                event.reject(Keyed.text("politics.mcakingdoms.refusal.reassign.offices","This settlement has occupied local offices; vacate them before changing its kingdom."));
            }
        }
    }
    /** A government whose capital or local offices point to a retired settlement follows the survivor, in memory; idempotent. */
    private void carryCapital(UUID source, UUID target) {
        if (source.equals(target)) return;
        PoliticalSavedData.Records s = data.transaction(); boolean changed = false;
        for (Government g : List.copyOf(s.governments.values())) {
            UUID nextCapital = g.capital().equals(source) ? target : g.capital();
            Map<String, Office> nextOffices = new LinkedHashMap<>();
            boolean officeChanged = false;
            for (var entry : g.offices().entrySet()) {
                Office o = entry.getValue();
                if (o.settlement() != null && (o.settlement().equals(source) || kingdoms.resolveSettlementId(o.settlement()).equals(source))) {
                    String newKey = officeKey(o.definitionId(), target);
                    if (!g.offices().containsKey(newKey) && !nextOffices.containsKey(newKey)) {
                        nextOffices.put(newKey, new Office(o.definitionId(), o.terms(), o.holder(), target, o.appointedBy(), o.appointedAt()));
                        officeChanged = true;
                        continue;
                    }
                }
                nextOffices.put(entry.getKey(), o);
            }
            if (!nextCapital.equals(g.capital()) || officeChanged) {
                s.governments.put(g.kingdom(), government(g, nextCapital, nextOffices, g.mandates(), g.successor(), s.revision + 1));
                changed = true;
            }
        }
        // Remap scoped offers, concerns, limited assignments, and local priorities to surviving settlement.
        for (OfficeOffer offer : List.copyOf(s.officeOffers.values())) {
            if (offer.settlement() != null && (offer.settlement().equals(source) || kingdoms.resolveSettlementId(offer.settlement()).equals(source))) {
                String remappedKey = officeKey(offer.definitionId(), target);
                s.officeOffers.put(offer.id(), new OfficeOffer(offer.id(), offer.kind(), offer.kingdom(), remappedKey,
                        offer.definitionId(), target, offer.secondaryOfficeKey(), offer.expectedIncumbent(),
                        offer.expectedSecondaryIncumbent(), offer.seatGeneration(), offer.secondarySeatGeneration(),
                        offer.issuer(), offer.candidate(), offer.termsFingerprint(), offer.authorityFingerprint(),
                        offer.workRefs(), offer.createdAt(), offer.expiresAt(), offer.status(), s.revision + 1, offer.note()));
                changed = true;
            }
        }
        for (PublicConcern c : List.copyOf(s.publicConcerns.values())) {
            if (c.settlement().equals(source) || kingdoms.resolveSettlementId(c.settlement()).equals(source)) {
                s.publicConcerns.put(c.id(), new PublicConcern(c.id(), c.bodyKey(), c.kingdom(), target, c.sourceKind(),
                        c.sourceRef(), c.summaryKey(), c.summaryArgs(), c.state(), c.raisedBy(), c.sponsoredBy(),
                        c.assignedSeat(), c.resolutionRef(), c.reason(), c.evidenceHash(), c.createdAt(), now(), s.revision + 1));
                changed = true;
            }
        }
        for (LimitedAssignment la : List.copyOf(s.limitedAssignments.values())) {
            if (la.settlement().equals(source) || kingdoms.resolveSettlementId(la.settlement()).equals(source)) {
                s.limitedAssignments.put(la.id(), new LimitedAssignment(la.id(), la.bodyKey(), la.kingdom(), target,
                        la.issuingSeat(), la.issuer(), la.assignee(), la.taskKind(), la.sourceRef(), la.targetRef(),
                        la.summaryKey(), la.createdAt(), la.expiresAt(), la.status(), s.revision + 1));
                changed = true;
            }
        }
        String priorWork = s.localWorkPriorities.remove(source.toString());
        if (priorWork != null) {
            s.localWorkPriorities.putIfAbsent(target.toString(), priorWork);
            changed = true;
        }
        if (changed) { s.revision++; data.commit(s); }
    }

    /** The merge as it happens, for this service's own records; the identity outbox below makes it durable (AUD-01). */
    @SubscribeEvent public void merged(SettlementMergedEvent event) {
        if (event.server() != server || !data.writable()) return;
        carryCapital(event.source().id(), event.target().id());
    }

    /**
     * The identity outbox's political consumer (AUD-01): the capital follows the merge (if the event has not already moved
     * it) and the political records are on disk before it reports done. Returns false when they are read-only or could not
     * be written, so the merge stays pending for them and is retried.
     */
    public boolean settlementMerged(UUID source, UUID target) {
        if (!data.writable()) return false;
        carryCapital(source, target);
        return !data.isDirty() || dev.otectus.mcakingdoms.persistence.DurableSave.now(server, data, PoliticalSavedData.NAME);
    }
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public void deathObserved(LivingDeathEvent event) {
        if (event.getEntity().getServer() == server && pendingDeaths.size() < 8192
                && data.records().governments.values().stream().flatMap(g -> g.offices().values().stream())
                .anyMatch(o -> o.holder().kind() == Kind.NPC && o.holder().id().equals(event.getEntity().getUUID()))) pendingDeaths.addLast(event);
    }
    @SubscribeEvent public void tick(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            tickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.GOVERNMENT, kdTimed);
        }
    }

    private void tickTimed(net.minecraftforge.event.TickEvent.ServerTickEvent event) {
        if (event.getServer() != server || event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
        if (server.getTickCount() % 20 == 0) maintainDeadlines();
        if (server.getTickCount() % 200 == 0) InterregnumService.maintain(server, this, data, now());
        if (dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.installed()) dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).tick();
        for (int i = 0; i < 32 && !pendingDeaths.isEmpty(); i++) {
            LivingDeathEvent death = pendingDeaths.removeFirst();
            if (!death.isCanceled() && death.getEntity().isDeadOrDying() && !confirmedDeath(death)) {
                pendingDeaths.addFirst(death); break;
            }
        }
    }
    /**
     * Commits deadline transitions (F05). Each domain (agreements, petitions, elections, regencies) independently takes
     * its due records, oldest deadline first with the record id breaking ties, and transitions at most
     * {@link #MAINTENANCE_BUDGET} of them per pass, so one domain's size never delays another's. A record that came due
     * transitions within ceil(d / 8) passes, d being the records of its domain due no later than it: a record due later
     * always queues behind it, so nothing starves. There is no shared cursor to drift or overflow, and growing or
     * shrinking sets need no bookkeeping. Facts and notices commit once, in the same durable transaction, and are
     * published only after it. Receipt pruning keeps its own bounded batch.
     */
    private void maintainDeadlines() {
        if (!data.writable()) return;
        var current = data.records();
        long now = now();
        PoliticalSavedData.Records next = null;
        List<Notice> notices = new ArrayList<>();
        for (Agreement a : due(current.agreements.values(), value -> (value.state() == AgreementState.PROPOSED || value.state() == AgreementState.ACTIVE)
                && now >= value.expiresAt(), Agreement::expiresAt, Agreement::id)) {
            if (next == null) { next = data.transaction(); next.revision++; }
            UUID id = a.id();
            next.agreements.put(id, new Agreement(a.id(), a.proposer(), a.recipient(), a.definitionId(), a.terms(), a.explanation(), a.termsHash(),
                    a.signatures(), AgreementState.EXPIRED, a.proposedAt(), a.expiresAt(), next.revision));
            UUID source = stable("agreement-expired", id, a.expiresAt());
            Notice notice = new Notice(source, a.proposer(), Action.PROPOSE, new UUID(0, 0), id.toString(), now);
            append(next, notice, new PoliticalFact(source, source, next.revision, now, a.proposer(), PoliticalFact.Type.AGREEMENT_EXPIRED,
                    null, id.toString(), Set.of(a.proposer(), a.recipient()), new LinkedHashSet<>(a.signatures().values()),
                    a.state() == AgreementState.ACTIVE ? PoliticalFact.Visibility.PUBLIC : PoliticalFact.Visibility.PARTIES,
                    PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.AGREEMENT_EXPIRED)));
            notices.add(notice);
        }
        for (Petition p : due(current.petitions.values(), value -> open(value) && now >= value.expiresAt(), Petition::expiresAt, Petition::id)) {
            if (next == null) { next = data.transaction(); next.revision++; }
            UUID id = p.id();
            next.petitions.put(id, decision(p, PetitionState.EXPIRED, Keyed.text("politics.mcakingdoms.decision.deadline","The submission deadline passed."), null, next.revision));
            UUID source = stable("petition-expired", id, p.expiresAt());
            Notice notice = new Notice(source, p.kingdom(), Action.PETITION, new UUID(0, 0), id.toString(), now);
            Set<UUID> affected = new LinkedHashSet<>(); affected.add(p.requester());
            if (p.nominee() != null) affected.add(p.nominee().id());
            append(next, notice, new PoliticalFact(source, source, next.revision, now, p.kingdom(), PoliticalFact.Type.PETITION_EXPIRED,
                    null, id.toString(), Set.of(p.kingdom()), affected, PoliticalFact.Visibility.PRIVATE,
                    PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.PETITION_EXPIRED)));
            notices.add(notice);
        }
        for (Election election : due(current.elections.values(), value -> electionPhaseDue(value, now) != null, GovernmentService::electionTransitionAt, Election::id)) {
            ElectionState phase = electionPhaseDue(election, now);
            if (next == null) { next = data.transaction(); next.revision++; }
            UUID id = election.id();
            next.elections.put(id, new Election(election.id(), election.kingdom(), election.candidates(), election.electorate(), election.ballots(), phase,
                    election.openedAt(), election.deadline(), election.graceUntil(), next.revision, null));
            UUID source = stable("election-" + phase.name().toLowerCase(Locale.ROOT), id, phase == ElectionState.GRACE ? election.deadline() : election.graceUntil());
            Notice notice = new Notice(source, election.kingdom(), Action.CLOSE_ELECTION, new UUID(0, 0), id.toString(), now);
            PoliticalFact.Type type = phase == ElectionState.EXPIRED ? PoliticalFact.Type.ELECTION_EXPIRED : PoliticalFact.Type.ELECTION_GRACE;
            append(next, notice, new PoliticalFact(source, source, next.revision, now, election.kingdom(), type, null, id.toString(), Set.of(election.kingdom()),
                    election.candidates(), PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                    phase == ElectionState.EXPIRED ? "Election expired without a unique authorized result" : "Election entered neutral grace"));
            notices.add(notice);
        }
        for (Regency regency : due(current.regencies.values(), value -> value.active() && now >= value.expiresAt(), Regency::expiresAt, Regency::id)) {
            if (next == null) { next = data.transaction(); next.revision++; }
            next.regencies.put(regency.kingdom(), new Regency(regency.id(), regency.kingdom(), regency.regent(), regency.permissions(), regency.preservedSuccessor(),
                    regency.appointedAt(), regency.expiresAt(), false, next.revision));
            UUID source = stable("regency-expired", regency.id(), regency.expiresAt());
            Notice notice = new Notice(source, regency.kingdom(), Action.END_REGENCY, new UUID(0, 0), regency.id().toString(), now);
            append(next, notice, new PoliticalFact(source, source, next.revision, now, regency.kingdom(), PoliticalFact.Type.REGENCY_EXPIRED, null,
                    regency.id().toString(), Set.of(regency.kingdom()), Set.of(regency.regent().id()), PoliticalFact.Visibility.PUBLIC,
                    PoliticalFact.Correction.CURRENT, null, "Regency authority expired; named successor preserved"));
            notices.add(notice);
        }
        var expiredReceipts = expiredReceipts(current, now);
        if (!expiredReceipts.isEmpty()) {
            if (next == null) { next = data.transaction(); next.revision++; }
            expiredReceipts.forEach(next.receipts::remove);
        }
        // Expire overdue staffing offers (bounded per pass).
        for (OfficeOffer offer : due(current.officeOffers.values(), o -> o.open() && now >= o.expiresAt(), OfficeOffer::expiresAt, OfficeOffer::id)) {
            if (next == null) { next = data.transaction(); next.revision++; }
            next.officeOffers.put(offer.id(), withOfferStatus(offer, OfferStatus.EXPIRED, next.revision));
            UUID source = stable("office-offer-expired", offer.id(), offer.expiresAt());
            Notice notice = new Notice(source, offer.kingdom(), Action.WITHDRAW_OFFICE_OFFER, new UUID(0, 0), offer.id().toString(), now);
            Set<UUID> affected = new LinkedHashSet<>();
            affected.add(offer.issuer());
            affected.add(offer.candidate().id());
            if (offer.expectedIncumbent() != null) affected.add(offer.expectedIncumbent().id());
            append(next, notice, new PoliticalFact(source, source, next.revision, now, offer.kingdom(), PoliticalFact.Type.OFFICE_OFFER_EXPIRED,
                    null, offer.id().toString(), Set.of(offer.kingdom()), affected, PoliticalFact.Visibility.PRIVATE,
                    PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_OFFER_EXPIRED)));
            notices.add(notice);
        }
        // Expire overdue nonbinding diplomatic drafts.
        for (AgreementDraft draft : due(current.agreementDrafts.values(), d -> d.open() && now >= d.expiresAt(), AgreementDraft::expiresAt, AgreementDraft::id)) {
            if (next == null) { next = data.transaction(); next.revision++; }
            next.agreementDrafts.put(draft.id(), new AgreementDraft(draft.id(), draft.author(), draft.proposer(), draft.recipient(),
                    draft.definitionId(), draft.definitionVersion(), draft.replacesAgreement(), draft.explanation(), draft.durationTicks(),
                    draft.sent(), DraftState.EXPIRED, draft.returnReason(), draft.createdAt(), draft.expiresAt(), next.revision));
        }
        // Expire overdue limited assignments.
        for (LimitedAssignment assignment : due(current.limitedAssignments.values(), a -> a.active() && now >= a.expiresAt(), LimitedAssignment::expiresAt, LimitedAssignment::id)) {
            if (next == null) { next = data.transaction(); next.revision++; }
            next.limitedAssignments.put(assignment.id(), new LimitedAssignment(assignment.id(), assignment.bodyKey(), assignment.kingdom(),
                    assignment.settlement(), assignment.issuingSeat(), assignment.issuer(), assignment.assignee(), assignment.taskKind(),
                    assignment.sourceRef(), assignment.targetRef(), assignment.summaryKey(), assignment.createdAt(), assignment.expiresAt(),
                    AssignmentStatus.EXPIRED, next.revision));
        }
        // Opt-in civilian NPC agreement evaluation (0.6.0 §7.C), bounded once per proposal revision.
        if (dev.otectus.mcakingdoms.config.McaKingdomsConfig.CIVILIAN_NPC_RESPONSES.get()) {
            int npcEvaluated = 0;
            for (Agreement a : current.agreements.values().stream()
                    .filter(ag -> ag.state() == AgreementState.PROPOSED && now < ag.expiresAt())
                    .sorted(Comparator.comparingLong(Agreement::proposedAt).thenComparing(Agreement::id)).toList()) {
                if (npcEvaluated >= MAINTENANCE_BUDGET) break;
                if (Long.valueOf(a.revision()).equals(evaluatedNpcProposals.get(a.id()))) continue;
                evaluatedNpcProposals.put(a.id(), a.revision());
                if (evaluatedNpcProposals.size() > 4096) evaluatedNpcProposals.clear();
                for (String party : List.of(a.recipient(), a.proposer())) {
                    if (a.signatures().containsKey(party)) continue;
                    if (!current.npcAgreementResponse.getOrDefault(party, false)) continue;
                    Government partyGov = current.governments.get(party);
                    if (partyGov == null || partyGov.state() != State.ACTIVE || !definitions.available(partyGov.profileId())) continue;
                    if (!definitions.available(a.definitionId())) continue;
                    // Never sign for a human player: skip if any player currently holds RATIFY for this party.
                    if (hasHumanRatifier(current, partyGov)) continue;
                    Optional<Person> npcRatifier = findActiveNpcRatifier(partyGov);
                    if (npcRatifier.isEmpty()) continue;
                    if (!npcAcceptsAgreement(current, a, party)) continue;
                    if (next == null) { next = data.transaction(); next.revision++; }
                    Agreement latest = next.agreements.get(a.id());
                    if (latest == null || latest.state() != AgreementState.PROPOSED || latest.signatures().containsKey(party)) continue;
                    boolean prereqsOk = true;
                    for (String req : latest.terms().requires()) {
                        if (next.agreements.values().stream().noneMatch(r -> r.involves(latest.proposer()) && r.involves(latest.recipient())
                                && r.definitionId().equals(req) && active(r))) { prereqsOk = false; break; }
                    }
                    if (!prereqsOk) continue;
                    boolean priorSignersOk = true;
                    for (var sig : latest.signatures().entrySet()) {
                        Person prior = signatoryOf(next, latest, sig.getKey());
                        if (!permittedPrincipal(next, prior, next.governments.get(sig.getKey()), Permission.RATIFY)) { priorSignersOk = false; break; }
                    }
                    if (!priorSignersOk) continue;
                    Map<String, UUID> sigs = new LinkedHashMap<>(latest.signatures());
                    sigs.put(party, npcRatifier.get().id());
                    Map<String, Person> typed = new LinkedHashMap<>(next.agreementSignatories.getOrDefault(latest.id(), Map.of()));
                    typed.put(party, npcRatifier.get());
                    next.agreementSignatories.put(latest.id(), typed);
                    AgreementState nextState = sigs.size() == 2 ? AgreementState.ACTIVE : AgreementState.PROPOSED;
                    long nextExpires = nextState == AgreementState.ACTIVE ? now + latest.terms().durationTicks() : latest.expiresAt();
                    next.agreements.put(latest.id(), new Agreement(latest.id(), latest.proposer(), latest.recipient(), latest.definitionId(),
                            latest.terms(), latest.explanation(), latest.termsHash(), sigs, nextState, latest.proposedAt(), nextExpires, next.revision));
                    UUID source = stable("agreement-npc-ratified", latest.id(), next.revision, party);
                    Notice notice = new Notice(source, party, Action.SIGN, npcRatifier.get().id(), latest.id().toString(), now);
                    append(next, notice, new PoliticalFact(source, source, next.revision, now, party, PoliticalFact.Type.AGREEMENT_NPC_RATIFIED,
                            npcRatifier.get().id(), latest.id().toString(), Set.of(latest.proposer(), latest.recipient()),
                            new LinkedHashSet<>(sigs.values()),
                            nextState == AgreementState.ACTIVE ? PoliticalFact.Visibility.PUBLIC : PoliticalFact.Visibility.PARTIES,
                            PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.AGREEMENT_NPC_RATIFIED)));
                    notices.add(notice);
                    npcEvaluated++;
                    break;
                }
            }
        }
        // Bounded public concern reconciliation + NPC clerical duty maintenance (0.6.0 §4.3, §7.B).
        int concernInterval = Math.max(200, dev.otectus.mcakingdoms.config.McaKingdomsConfig.PUBLIC_CONCERN_INTERVAL.get());
        if (lastConcernTick < 0 || now - lastConcernTick >= concernInterval) {
            lastConcernTick = now;
            int reconciled = 0;
            for (PublicConcern c : current.publicConcerns.values()) {
                if (!c.active() || reconciled >= MAINTENANCE_BUDGET) continue;
                if (!PublicConcernService.sourceStillActive(server, kingdoms, c)) {
                    if (next == null) { next = data.transaction(); next.revision++; }
                    next.publicConcerns.put(c.id(), new PublicConcern(c.id(), c.bodyKey(), c.kingdom(), c.settlement(),
                            c.sourceKind(), c.sourceRef(), c.summaryKey(), c.summaryArgs(), ConcernState.RESOLVED,
                            c.raisedBy(), c.sponsoredBy(), c.assignedSeat(), c.resolutionRef(),
                            "politics.mcakingdoms.concern.resolved_by_source", c.evidenceHash(), c.createdAt(), now, next.revision));
                    reconciled++;
                }
            }
        }
        if (dev.otectus.mcakingdoms.config.McaKingdomsConfig.NPC_CLERICAL_DUTIES.get() && (lastClericalTick < 0 || now - lastClericalTick >= concernInterval)) {
            lastClericalTick = now;
            next = runNpcClericalPass(current, next, now, notices);
        }
        if (next != null && data.commitDurably(server, next)) notices.forEach(this::publish);
    }

    /** The phase an election moves to now, or null: OPEN past its deadline enters GRACE; GRACE past its grace expires. */
    static ElectionState electionPhaseDue(Election election, long now) {
        if (election.state() == ElectionState.OPEN && now >= election.deadline()) return ElectionState.GRACE;
        if (election.state() == ElectionState.GRACE && now >= election.graceUntil()) return ElectionState.EXPIRED;
        return null;
    }

    /** When an election's next transition falls due: its deadline while open, its grace end while in grace. */
    static long electionTransitionAt(Election election) {
        return election.state() == ElectionState.GRACE ? election.graceUntil() : election.deadline();
    }

    /**
     * One domain's work for this pass: the due records, oldest deadline first (ties by id), at most
     * {@link #MAINTENANCE_BUDGET}. Pure, so the fairness bound is tested without a server.
     */
    static <T> List<T> due(Collection<T> records, java.util.function.Predicate<T> isDue,
                           java.util.function.ToLongFunction<T> deadline, java.util.function.Function<T, UUID> id) {
        return records.stream().filter(isDue)
                .sorted(Comparator.comparingLong(deadline).thenComparing(id))
                .limit(MAINTENANCE_BUDGET).toList();
    }
    /** Oldest receipts past retention, bounded per pass. Their revision is behind, so a resend is refused, never re-run. */
    static List<UUID> expiredReceipts(PoliticalSavedData.Records records, long now) {
        return records.receipts.entrySet().stream().filter(e -> now - e.getValue().gameTime() > RECEIPT_RETENTION)
                .sorted(Comparator.comparingLong((Map.Entry<UUID, Receipt> e) -> e.getValue().gameTime()).thenComparing(e -> e.getKey()))
                .limit(RECEIPT_PRUNE_BATCH).map(Map.Entry::getKey).toList();
    }
    private boolean confirmedDeath(LivingDeathEvent event) {
        // Player respawn is not political death. Unload, absence and restart are not death signals.
        if (event.getEntity() instanceof net.minecraft.world.entity.player.Player || event.getEntity().getServer() != server || !data.writable()) return true;
        UUID id = event.getEntity().getUUID(); PoliticalSavedData.Records s = data.transaction(); boolean changed = false;
        List<Notice> notices = new ArrayList<>();
        for (Government g : List.copyOf(s.governments.values())) {
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            // A crown MCA Capitals governs is Capitals' to succeed: its kept leader record is history and is not vacated here.
            boolean crownElsewhere = !sovereignty.apply(g.kingdom()).native_();
            List<String> vacatedKeys = new ArrayList<>();
            for (var entry : g.offices().entrySet()) {
                if (entry.getValue().holder().kind() == Kind.NPC && entry.getValue().holder().id().equals(id)
                        && !(crownElsewhere && entry.getKey().equals(LEADER))) {
                    vacatedKeys.add(entry.getKey());
                }
            }
            boolean removed = !vacatedKeys.isEmpty();
            if (removed) {
                vacatedKeys.forEach(offices::remove);
                if (!changed) s.revision++;
                if (s.nonMcaNpcHolders != null) s.nonMcaNpcHolders.remove(id);
                Government updated = government(g, g.capital(), offices, offices.containsKey(LEADER) ? g.mandates() : Map.of(), g.successor(), s.revision);
                s.governments.put(g.kingdom(), updated);
                if (updated.state() == State.INTERREGNUM) {
                    s.vacancySince.putIfAbsent(g.kingdom(), now());
                    s.interregnumStage.putIfAbsent(g.kingdom(), InterregnumService.STAGE_NONE);
                }
                for (String vk : vacatedKeys) {
                    bumpSeatGeneration(s, g.kingdom(), vk);
                    invalidateSeatOffers(s, g.kingdom(), vk, null);
                }
                UUID source = stable("npc-office-vacated", id, now(), g.kingdom());
                Notice notice = new Notice(source, g.kingdom(), Action.REMOVE_OFFICE, id, id.toString(), now());
                append(s, notice, new PoliticalFact(source, source, s.revision, now(), g.kingdom(), PoliticalFact.Type.NPC_OFFICE_VACATED,
                        id, id.toString(), Set.of(g.kingdom()), Set.of(), PoliticalFact.Visibility.PUBLIC,
                        PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.NPC_OFFICE_VACATED)));
                notices.add(notice); changed = true;
            }
        }
        if (!changed) return true;
        if (!data.commitDurably(server, s)) return false;
        notices.forEach(this::publish); return true;
    }

    private static UUID stable(String kind, UUID record, long sequence, String... scope) {
        return UUID.nameUUIDFromBytes((kind + "|" + record + "|" + sequence + "|" + String.join("|", scope)).getBytes(StandardCharsets.UTF_8));
    }

    private void publish(Notice notice) {
        try { net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new PoliticalCommittedEvent(server, notice)); }
        catch (RuntimeException listenerFailure) {
            com.mojang.logging.LogUtils.getLogger().error("Political state committed but a post-commit listener failed; no provider delivery is assumed", listenerFailure);
        }
    }

    // ----------------------------------------------------------------------------------------- 0.6.0 Staffing, Offers, Amendments, Concerns & Diplomacy

    private static String seatGenKey(String kingdom, String officeKey) { return kingdom + "|" + officeKey; }

    private static long seatGeneration(PoliticalSavedData.Records records, String kingdom, String officeKey) {
        return records.seatGenerations.getOrDefault(seatGenKey(kingdom, officeKey), 1L);
    }

    private static long bumpSeatGeneration(PoliticalSavedData.Records records, String kingdom, String officeKey) {
        long next = seatGeneration(records, kingdom, officeKey) + 1L;
        records.seatGenerations.put(seatGenKey(kingdom, officeKey), next);
        return next;
    }

    private static OfficeOffer withOfferStatus(OfficeOffer o, OfferStatus status, long revision) {
        return new OfficeOffer(o.id(), o.kind(), o.kingdom(), o.officeKey(), o.definitionId(), o.settlement(),
                o.secondaryOfficeKey(), o.expectedIncumbent(), o.expectedSecondaryIncumbent(), o.seatGeneration(),
                o.secondarySeatGeneration(), o.issuer(), o.candidate(), o.termsFingerprint(), o.authorityFingerprint(),
                o.workRefs(), o.createdAt(), o.expiresAt(), status, revision, o.note());
    }

    private static void invalidateSeatOffers(PoliticalSavedData.Records records, String kingdom, String officeKey, UUID keepOfferId) {
        for (OfficeOffer o : List.copyOf(records.officeOffers.values())) {
            if (!o.open() || !o.kingdom().equals(kingdom)) continue;
            if (keepOfferId != null && keepOfferId.equals(o.id())) continue;
            if (o.officeKey().equals(officeKey) || officeKey.equals(o.secondaryOfficeKey())) {
                records.officeOffers.put(o.id(), withOfferStatus(o, OfferStatus.INVALIDATED, records.revision));
            }
        }
    }

    public long seatGeneration(String kingdom, String officeKey) {
        thread();
        return seatGeneration(data.records(), kingdom, officeKey);
    }

    public String seatTermsFingerprint(String kingdom, String officeDefinition, UUID scope) {
        thread();
        Government g = data.records().governments.get(kingdom);
        Definition def = definitions.snapshot().get(officeDefinition);
        UUID canonical = scope == null ? null : kingdoms.resolveSettlementId(scope);
        return hash(kingdom + "|" + officeDefinition + "|" + (canonical == null ? "" : canonical)
                + "|" + (def == null ? "missing" : PoliticalSavedData.JSON.toJson(def))
                + "|" + (g == null ? "none" : g.profileId() + "|" + g.constitution().maxOffices()));
    }

    public String authorityFingerprint(UUID actorId, String kingdom, String officeKey) {
        thread();
        Government g = data.records().governments.get(kingdom);
        boolean canAppoint = permitted(data.records(), actorId, g, Permission.APPOINT);
        Regency reg = data.records().regencies.get(kingdom);
        boolean isRegent = unexpired(reg, now()) && reg.regent().id().equals(actorId);
        Office leader = g == null ? null : g.offices().get(LEADER);
        String leaderPart = leader == null || leader.holder() == null ? "none" : leader.holder().id() + ":" + leader.holder().kind();
        String capitalsPart = "";
        try {
            capitalsPart = dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server)
                    .authorityRevisionFingerprint(kingdom, g == null ? null : g.capital());
        } catch (RuntimeException ignored) { }
        return hash(actorId + "|" + kingdom + "|" + officeKey + "|" + canAppoint + "|" + isRegent
                + "|" + sovereignty.apply(kingdom).mode() + "|" + leaderPart + "|" + capitalsPart);
    }

    public boolean npcResponseEnabled(String kingdom) {
        thread();
        return data.records().npcAgreementResponse.getOrDefault(kingdom, false);
    }

    public Optional<OfficeOffer> offer(UUID id) {
        thread();
        return Optional.ofNullable(data.records().officeOffers.get(id));
    }

    public List<OfficeOffer> openOffersForSeat(String kingdom, String officeKey) {
        thread();
        long now = now();
        return data.records().officeOffers.values().stream()
                .filter(o -> o.open() && now < o.expiresAt() && o.kingdom().equals(kingdom)
                        && (o.officeKey().equals(officeKey) || officeKey.equals(o.secondaryOfficeKey())))
                .sorted(Comparator.comparingLong(OfficeOffer::createdAt).thenComparing(OfficeOffer::id))
                .toList();
    }

    /** Viewer-filtered open offers: only offers where viewer is candidate, issuer, or authorized to appoint in that kingdom. */
    public List<OfficeOffer> openOffersForViewer(ServerPlayer viewer) {
        thread();
        if (!data.writable() || viewer == null) return List.of();
        long now = now();
        UUID id = viewer.getUUID();
        var records = data.records();
        return records.officeOffers.values().stream()
                .filter(o -> o.open() && now < o.expiresAt())
                .filter(o -> (o.candidate().kind() == Kind.PLAYER && o.candidate().id().equals(id))
                        || o.issuer().equals(id)
                        || permitted(records, id, records.governments.get(o.kingdom()), Permission.APPOINT))
                .sorted(Comparator.comparingLong(OfficeOffer::createdAt).reversed().thenComparing(OfficeOffer::id))
                .toList();
    }

    public List<PublicConcern> concernsForSettlement(UUID settlementId) {
        thread();
        UUID canonical = kingdoms.resolveSettlementId(settlementId);
        return data.records().publicConcerns.values().stream()
                .filter(c -> canonical.equals(kingdoms.resolveSettlementId(c.settlement())))
                .sorted(Comparator.comparingLong(PublicConcern::updatedAt).reversed().thenComparing(PublicConcern::id))
                .toList();
    }

    public List<PublicConcern> concernsForKingdom(String kingdom) {
        thread();
        return data.records().publicConcerns.values().stream()
                .filter(c -> kingdom.equals(c.kingdom()))
                .sorted(Comparator.comparingLong(PublicConcern::updatedAt).reversed().thenComparing(PublicConcern::id))
                .toList();
    }

    public List<AgreementDraft> draftsForViewer(ServerPlayer viewer) {
        thread();
        if (!data.writable() || viewer == null) return List.of();
        long now = now();
        var records = data.records();
        return records.agreementDrafts.values().stream()
                .filter(d -> d.open() && now < d.expiresAt())
                .filter(d -> d.author().equals(viewer.getUUID())
                        || (d.sent() && (permitted(records, viewer.getUUID(), records.governments.get(d.recipient()), Permission.PROPOSE)
                            || permitted(records, viewer.getUUID(), records.governments.get(d.recipient()), Permission.RATIFY)
                            || permitted(records, viewer.getUUID(), records.governments.get(d.proposer()), Permission.PROPOSE)
                            || permitted(records, viewer.getUUID(), records.governments.get(d.proposer()), Permission.RATIFY))))
                .sorted(Comparator.comparingLong(AgreementDraft::createdAt).reversed().thenComparing(AgreementDraft::id))
                .toList();
    }

    public List<LimitedAssignment> assignmentsForViewer(ServerPlayer viewer) {
        thread();
        if (!data.writable() || viewer == null) return List.of();
        long now = now();
        UUID id = viewer.getUUID();
        return data.records().limitedAssignments.values().stream()
                .filter(a -> a.active() && now < a.expiresAt())
                .filter(a -> a.issuer().equals(id) || (a.assignee().kind() == Kind.PLAYER && a.assignee().id().equals(id)))
                .sorted(Comparator.comparingLong(LimitedAssignment::createdAt).reversed().thenComparing(LimitedAssignment::id))
                .toList();
    }

    public Optional<String> localWorkPriority(UUID settlementId) {
        thread();
        if (settlementId == null) return Optional.empty();
        return Optional.ofNullable(data.records().localWorkPriorities.get(kingdoms.resolveSettlementId(settlementId).toString()));
    }

    public Optional<String> heraldNotice(String kingdom) {
        thread();
        return Optional.ofNullable(data.records().heraldNotices.get(kingdom));
    }

    public Optional<String> keeperIndex(String recordId) {
        thread();
        return Optional.ofNullable(data.records().keeperIndexes.get(recordId));
    }

    private Entity findEntity(UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) return entity;
        }
        return null;
    }

    private static Office findCanonicalOffice(KingdomsService kingdoms, Government g, String definitionId, UUID canonicalScope) {
        String direct = officeKey(definitionId, canonicalScope);
        if (g.offices().containsKey(direct)) return g.offices().get(direct);
        for (Office o : g.offices().values()) {
            if (!o.definitionId().equals(definitionId)) continue;
            UUID os = o.settlement() == null ? null : kingdoms.resolveSettlementId(o.settlement());
            if (Objects.equals(canonicalScope, os)) return o;
        }
        return null;
    }

    private static String findCanonicalOfficeKey(KingdomsService kingdoms, Government g, String definitionId, UUID canonicalScope) {
        String direct = officeKey(definitionId, canonicalScope);
        if (g.offices().containsKey(direct)) return direct;
        for (var entry : g.offices().entrySet()) {
            Office o = entry.getValue();
            if (!o.definitionId().equals(definitionId)) continue;
            UUID os = o.settlement() == null ? null : kingdoms.resolveSettlementId(o.settlement());
            if (Objects.equals(canonicalScope, os)) return entry.getKey();
        }
        return direct;
    }

    /**
     * Appoints directly (self-appointment or willing in-person NPC) or creates a durable pending offer/nomination
     * for another player or absent/third-party NPC (0.6.0 §3.4, §3.5).
     */
    public Result appointOrOffer(ServerPlayer actor, UUID requestId, long expectedRevision, String kingdom,
                                 String officeDefinition, UUID scope, Person candidate, long expectedSeatGeneration,
                                 boolean inPersonConfirmed, String note) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId);
        String safeNote = note == null ? "" : Politics.bounded(note, 256);
        String fingerprint = hash("appointOrOffer|" + expectedRevision + "|" + kingdom + "|" + officeDefinition + "|" + scope
                + "|" + candidate + "|" + expectedSeatGeneration + "|" + inPersonConfirmed + "|" + safeNote);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            UUID canonicalScope = scope == null ? null : settlement(scope.toString(), kingdom).id();
            check(!GovernmentActionPolicy.isLocalOnlyOffice(officeDefinition) || canonicalScope != null,
                    Keyed.text("politics.mcakingdoms.refusal.local_office_requires_scope", "This local office must be scoped to a settlement."));
            townsteadLocal(canonicalScope);
            String key = officeKey(officeDefinition, canonicalScope);
            Sovereignty crown = sovereignty.apply(kingdom);
            check(crown.native_() || !Sovereignty.crown(Action.APPOINT, key), crown.refusal());
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom);
            GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.APPOINT, GovernmentActionPolicy.Target.office(key));
            check(g.constitution().offices().contains(officeDefinition), Keyed.text("politics.mcakingdoms.refusal.office_not_in_constitution","That office is not part of this constitution."));
            check(!LEADER.equals(officeDefinition) || canonicalScope == null, Keyed.text("politics.mcakingdoms.refusal.leadership_kingdom_wide","The leadership office is kingdom-wide; it cannot be limited to one settlement."));
            Definition officeDef = definitions.get(officeDefinition, "office");
            check(findCanonicalOffice(kingdoms, g, officeDefinition, canonicalScope) == null, "politics.mcakingdoms.refusal.office_occupied");
            long currentGen = seatGeneration(next, kingdom, key);
            check(expectedSeatGeneration <= 0 || expectedSeatGeneration == currentGen,
                    Keyed.text("politics.mcakingdoms.refusal.seat_changed", "This office changed since you reviewed it; review it again."));
            Person verified = person(candidate, kingdom, canonicalScope);
            long heldCount = g.offices().values().stream().filter(o -> o.holder().equals(verified)).count();
            check(heldCount < g.constitution().maxOffices(), Keyed.text("politics.mcakingdoms.refusal.office_limit","That person already holds as many offices as this constitution allows."));

            boolean directCommit = (verified.kind() == Kind.PLAYER && verified.id().equals(actor.getUUID()))
                    || (verified.kind() == Kind.NPC && inPersonConfirmed);
            if (verified.kind() == Kind.NPC && inPersonConfirmed) {
                var eval = NpcWillingnessPolicy.evaluate(server, kingdoms, findEntity(verified.id()), g, officeDefinition, canonicalScope);
                check(eval.willing(), Keyed.text(eval.reasonKey(), eval.detailFallback()));
            }
            if (directCommit) {
                Map<String, Office> offices = new LinkedHashMap<>(g.offices());
                offices.put(key, new Office(officeDefinition, officeDef, verified, canonicalScope, actor.getUUID(), now()));
                recordNonMcaNpcIfLoaded(next, verified);
                next.governments.put(kingdom, government(g, g.capital(), offices, g.mandates(), g.successor(), next.revision));
                bumpSeatGeneration(next, kingdom, key);
                invalidateSeatOffers(next, kingdom, key, null);
                Result result = new Result(true, next.revision,
                        Keyed.text("politics.mcakingdoms.result.appointed", "Appointment recorded."), key);
                next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now()));
                Notice notice = new Notice(requestId, kingdom, Action.APPOINT, actor.getUUID(), key, now());
                append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now(), kingdom, PoliticalFact.Type.OFFICE_APPOINTED,
                        actor.getUUID(), key, Set.of(kingdom), uniqueIds(actor.getUUID(), verified.id()),
                        PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_APPOINTED)));
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
                publish(notice);
                return result;
            }
            check(dev.otectus.mcakingdoms.config.McaKingdomsConfig.APPOINTMENT_OFFERS.get(),
                    Keyed.text("politics.mcakingdoms.refusal.offers_disabled", "Creating new appointment offers is disabled on this server."));
            check(next.officeOffers.size() < 2048, Keyed.text("politics.mcakingdoms.refusal.offers_full", "Too many appointment offers are recorded."));
            long now = now();
            boolean seatBusy = next.officeOffers.values().stream()
                    .anyMatch(o -> o.open() && now < o.expiresAt() && o.kingdom().equals(kingdom) && o.officeKey().equals(key));
            check(!seatBusy, Keyed.text("politics.mcakingdoms.refusal.seat_offer_pending", "An offer for this seat is already pending; withdraw it first."));
            OfferKind offerKind = verified.kind() == Kind.NPC ? OfferKind.NOMINATION : OfferKind.APPOINTMENT;
            UUID offerId = UUID.randomUUID();
            OfficeOffer offer = new OfficeOffer(offerId, offerKind, kingdom, key, officeDefinition, canonicalScope, "",
                    null, null, currentGen, 0L, actor.getUUID(), verified,
                    seatTermsFingerprint(kingdom, officeDefinition, canonicalScope),
                    authorityFingerprint(actor.getUUID(), kingdom, key), List.of(), now, now + configuredOfferExpiryTicks(),
                    OfferStatus.PENDING, next.revision, safeNote);
            next.officeOffers.put(offerId, offer);
            Result result = new Result(true, next.revision,
                    Keyed.text("politics.mcakingdoms.result.offer_created", "Appointment offer recorded and awaiting acceptance."), offerId.toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            Notice notice = new Notice(requestId, kingdom, Action.OFFER_OFFICE, actor.getUUID(), offerId.toString(), now);
            append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.OFFICE_OFFER_CREATED,
                    actor.getUUID(), offerId.toString(), Set.of(kingdom), uniqueIds(actor.getUUID(), verified.id()),
                    PoliticalFact.Visibility.PRIVATE, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_OFFER_CREATED)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    /**
     * Atomically replaces an occupied non-crown office holder in one copy-on-write transaction (or creates a durable
     * replacement offer keeping the incumbent in place until the incoming holder consents) (0.6.0 §3.5).
     */
    public Result replaceOffice(ServerPlayer actor, UUID requestId, long expectedRevision, String kingdom,
                                String officeDefinition, UUID scope, Person expectedIncumbent, Person incoming,
                                long expectedSeatGeneration, boolean inPersonConfirmed, String note) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId);
        String safeNote = note == null ? "" : Politics.bounded(note, 256);
        String fingerprint = hash("replaceOffice|" + expectedRevision + "|" + kingdom + "|" + officeDefinition + "|" + scope
                + "|" + expectedIncumbent + "|" + incoming + "|" + expectedSeatGeneration + "|" + inPersonConfirmed + "|" + safeNote);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            UUID canonicalScope = scope == null ? null : settlement(scope.toString(), kingdom).id();
            check(!GovernmentActionPolicy.isLocalOnlyOffice(officeDefinition) || canonicalScope != null,
                    Keyed.text("politics.mcakingdoms.refusal.local_office_requires_scope", "This local office must be scoped to a settlement."));
            townsteadLocal(canonicalScope);
            check(!GovernmentActionPolicy.isLeaderOffice(officeDefinition), "politics.mcakingdoms.refusal.leader_no_swap");
            Sovereignty crown = sovereignty.apply(kingdom);
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom);
            check(g != null, "politics.mcakingdoms.refusal.no_government");
            String literalKey = findCanonicalOfficeKey(kingdoms, g, officeDefinition, canonicalScope);
            check(crown.native_() || !Sovereignty.crown(Action.REPLACE_OFFICE, literalKey), crown.refusal());
            // Validate removal and replace authority independently against the original state.
            GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.REPLACE_OFFICE, GovernmentActionPolicy.Target.office(literalKey));
            GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.REMOVE_OFFICE, GovernmentActionPolicy.Target.office(literalKey));
            Office current = g.offices().get(literalKey);
            check(current != null, "politics.mcakingdoms.refusal.office_vacant");
            check(expectedIncumbent == null || current.holder().equals(expectedIncumbent),
                    Keyed.text("politics.mcakingdoms.refusal.incumbent_changed", "The holder of this office changed since you reviewed it."));
            long currentGen = seatGeneration(next, kingdom, literalKey);
            check(expectedSeatGeneration <= 0 || expectedSeatGeneration == currentGen,
                    Keyed.text("politics.mcakingdoms.refusal.seat_changed", "This office changed since you reviewed it; review it again."));
            Person verified = person(incoming, kingdom, canonicalScope);
            check(!current.holder().equals(verified),
                    Keyed.text("politics.mcakingdoms.refusal.same_holder", "That person already holds this office."));
            check(g.constitution().offices().contains(officeDefinition), Keyed.text("politics.mcakingdoms.refusal.office_not_in_constitution","That office is not part of this constitution."));
            Definition officeDef = definitions.get(officeDefinition, "office");

            // Stage vacancy on a copy and validate APPOINT against the staged end state (never relaxing generic APPOINT).
            Map<String, Office> stagedVacant = new LinkedHashMap<>(g.offices());
            stagedVacant.remove(literalKey);
            Government stagedGov = government(g, g.capital(), stagedVacant, g.mandates(), g.successor(), next.revision);
            String canonicalKey = officeKey(officeDefinition, canonicalScope);
            GovernmentActionPolicy.require(facts(actor, kingdom, stagedGov, next), Action.APPOINT, GovernmentActionPolicy.Target.office(canonicalKey));
            long heldInEndState = stagedVacant.values().stream().filter(o -> o.holder().equals(verified)).count();
            check(heldInEndState < g.constitution().maxOffices(), Keyed.text("politics.mcakingdoms.refusal.office_limit","That person already holds as many offices as this constitution allows."));

            boolean directCommit = (verified.kind() == Kind.PLAYER && verified.id().equals(actor.getUUID()))
                    || (verified.kind() == Kind.NPC && inPersonConfirmed);
            if (verified.kind() == Kind.NPC && inPersonConfirmed) {
                var eval = NpcWillingnessPolicy.evaluate(server, kingdoms, findEntity(verified.id()), stagedGov, officeDefinition, canonicalScope);
                check(eval.willing(), Keyed.text(eval.reasonKey(), eval.detailFallback()));
            }
            long now = now();
            if (directCommit) {
                stagedVacant.put(canonicalKey, new Office(officeDefinition, officeDef, verified, canonicalScope, actor.getUUID(), now));
                next.governments.put(kingdom, government(g, g.capital(), stagedVacant, g.mandates(), g.successor(), next.revision));
                bumpSeatGeneration(next, kingdom, canonicalKey);
                if (!literalKey.equals(canonicalKey)) bumpSeatGeneration(next, kingdom, literalKey);
                invalidateSeatOffers(next, kingdom, literalKey, null);
                invalidateSeatOffers(next, kingdom, canonicalKey, null);
                Result result = new Result(true, next.revision,
                        Keyed.text("politics.mcakingdoms.result.replaced", "Office handover recorded."), canonicalKey);
                next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
                Notice notice = new Notice(requestId, kingdom, Action.REPLACE_OFFICE, actor.getUUID(), canonicalKey, now);
                Set<UUID> affected = new LinkedHashSet<>(List.of(actor.getUUID(), current.holder().id(), verified.id()));
                append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.OFFICE_REPLACED,
                        actor.getUUID(), canonicalKey, Set.of(kingdom), affected, PoliticalFact.Visibility.PUBLIC,
                        PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_REPLACED)));
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
                publish(notice);
                return result;
            }
            // Incumbent stays in office while offer or nomination is pending.
            check(dev.otectus.mcakingdoms.config.McaKingdomsConfig.APPOINTMENT_OFFERS.get(),
                    Keyed.text("politics.mcakingdoms.refusal.offers_disabled", "Creating new appointment offers is disabled on this server."));
            check(next.officeOffers.size() < 2048, Keyed.text("politics.mcakingdoms.refusal.offers_full", "Too many appointment offers are recorded."));
            boolean seatBusy = next.officeOffers.values().stream()
                    .anyMatch(o -> o.open() && now < o.expiresAt() && o.kingdom().equals(kingdom)
                            && (o.officeKey().equals(literalKey) || o.officeKey().equals(canonicalKey)));
            check(!seatBusy, Keyed.text("politics.mcakingdoms.refusal.seat_offer_pending", "An offer for this seat is already pending; withdraw it first."));
            OfferKind kind = verified.kind() == Kind.NPC ? OfferKind.NOMINATION : OfferKind.REPLACEMENT;
            UUID offerId = UUID.randomUUID();
            OfficeOffer offer = new OfficeOffer(offerId, kind, kingdom, literalKey, officeDefinition, canonicalScope, "",
                    current.holder(), null, currentGen, 0L, actor.getUUID(), verified,
                    seatTermsFingerprint(kingdom, officeDefinition, canonicalScope),
                    authorityFingerprint(actor.getUUID(), kingdom, literalKey), List.of(), now, now + configuredOfferExpiryTicks(),
                    OfferStatus.PENDING, next.revision, safeNote);
            next.officeOffers.put(offerId, offer);
            Result result = new Result(true, next.revision,
                    Keyed.text("politics.mcakingdoms.result.replacement_offered", "Replacement offer sent; the current holder remains in office until accepted."), offerId.toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            Notice notice = new Notice(requestId, kingdom, Action.OFFER_OFFICE, actor.getUUID(), offerId.toString(), now);
            Set<UUID> affected = new LinkedHashSet<>(List.of(actor.getUUID(), current.holder().id(), verified.id()));
            append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.OFFICE_OFFER_CREATED,
                    actor.getUUID(), offerId.toString(), Set.of(kingdom), affected, PoliticalFact.Visibility.PRIVATE,
                    PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_OFFER_CREATED)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    /**
     * Atomically transfers a holder from one ordinary seat to another within the same kingdom (optionally keeping both
     * when within {@code maxOffices}, or replacing an explicitly reviewed destination incumbent) (0.6.0 §3.1, A11).
     */
    public Result transferOffice(ServerPlayer actor, UUID requestId, long expectedRevision, String kingdom,
                                 String fromOfficeKey, String toOfficeDefinition, UUID toScope, Person expectedHolder,
                                 Person expectedDestinationIncumbent, long expectedFromGen, long expectedToGen,
                                 boolean keepBoth, boolean inPersonConfirmed, String note) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId);
        String safeNote = note == null ? "" : Politics.bounded(note, 256);
        String fingerprint = hash("transferOffice|" + expectedRevision + "|" + kingdom + "|" + fromOfficeKey + "|" + toOfficeDefinition
                + "|" + toScope + "|" + expectedHolder + "|" + expectedDestinationIncumbent + "|" + expectedFromGen + "|" + expectedToGen
                + "|" + keepBoth + "|" + inPersonConfirmed + "|" + safeNote);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            UUID canonicalToScope = toScope == null ? null : settlement(toScope.toString(), kingdom).id();
            check(!GovernmentActionPolicy.isLocalOnlyOffice(toOfficeDefinition) || canonicalToScope != null,
                    Keyed.text("politics.mcakingdoms.refusal.local_office_requires_scope", "This local office must be scoped to a settlement."));
            townsteadLocal(canonicalToScope);
            check(!GovernmentActionPolicy.isLeaderOffice(fromOfficeKey) && !GovernmentActionPolicy.isLeaderOffice(toOfficeDefinition),
                    "politics.mcakingdoms.refusal.leader_no_swap");
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom);
            check(g != null, "politics.mcakingdoms.refusal.no_government");
            Office fromOffice = g.offices().get(fromOfficeKey);
            check(fromOffice != null, "politics.mcakingdoms.refusal.office_vacant");
            check(expectedHolder == null || fromOffice.holder().equals(expectedHolder),
                    Keyed.text("politics.mcakingdoms.refusal.incumbent_changed", "The holder of this office changed since you reviewed it."));
            String toKey = findCanonicalOfficeKey(kingdoms, g, toOfficeDefinition, canonicalToScope);
            check(!fromOfficeKey.equals(toKey), Keyed.text("politics.mcakingdoms.refusal.same_seat", "Choose a different destination office."));
            long fromGen = seatGeneration(next, kingdom, fromOfficeKey);
            long toGen = seatGeneration(next, kingdom, toKey);
            check(expectedFromGen <= 0 || expectedFromGen == fromGen,
                    Keyed.text("politics.mcakingdoms.refusal.seat_changed", "This office changed since you reviewed it; review it again."));
            check(expectedToGen <= 0 || expectedToGen == toGen,
                    Keyed.text("politics.mcakingdoms.refusal.seat_changed", "This office changed since you reviewed it; review it again."));
            GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.TRANSFER_OFFICE, GovernmentActionPolicy.Target.office(fromOfficeKey));
            if (!keepBoth) {
                GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.REMOVE_OFFICE, GovernmentActionPolicy.Target.office(fromOfficeKey));
            }
            Office destExisting = g.offices().get(toKey);
            if (destExisting != null) {
                check(expectedDestinationIncumbent != null && destExisting.holder().equals(expectedDestinationIncumbent),
                        Keyed.text("politics.mcakingdoms.refusal.destination_occupied", "The destination office is occupied; review replacing its holder explicitly."));
                GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.REMOVE_OFFICE, GovernmentActionPolicy.Target.office(toKey));
            }
            check(g.constitution().offices().contains(toOfficeDefinition), Keyed.text("politics.mcakingdoms.refusal.office_not_in_constitution","That office is not part of this constitution."));
            Definition toDef = definitions.get(toOfficeDefinition, "office");
            Person mover = person(fromOffice.holder(), kingdom, canonicalToScope);
            Map<String, Office> staged = new LinkedHashMap<>(g.offices());
            if (!keepBoth) staged.remove(fromOfficeKey);
            if (destExisting != null) staged.remove(toKey);
            Government stagedGov = government(g, g.capital(), staged, g.mandates(), g.successor(), next.revision);
            String canonicalToKey = officeKey(toOfficeDefinition, canonicalToScope);
            GovernmentActionPolicy.require(facts(actor, kingdom, stagedGov, next), Action.APPOINT, GovernmentActionPolicy.Target.office(canonicalToKey));
            long endCount = staged.values().stream().filter(o -> o.holder().equals(mover)).count();
            check(endCount < g.constitution().maxOffices(), Keyed.text("politics.mcakingdoms.refusal.office_limit","That person already holds as many offices as this constitution allows."));

            boolean directCommit = (mover.kind() == Kind.PLAYER && mover.id().equals(actor.getUUID()))
                    || (mover.kind() == Kind.NPC && inPersonConfirmed);
            if (mover.kind() == Kind.NPC && inPersonConfirmed) {
                var eval = NpcWillingnessPolicy.evaluate(server, kingdoms, findEntity(mover.id()), stagedGov, toOfficeDefinition, canonicalToScope);
                check(eval.willing(), Keyed.text(eval.reasonKey(), eval.detailFallback()));
            }
            long now = now();
            if (directCommit) {
                staged.put(canonicalToKey, new Office(toOfficeDefinition, toDef, mover, canonicalToScope, actor.getUUID(), now));
                next.governments.put(kingdom, government(g, g.capital(), staged, g.mandates(), g.successor(), next.revision));
                if (!keepBoth) {
                    bumpSeatGeneration(next, kingdom, fromOfficeKey);
                    invalidateSeatOffers(next, kingdom, fromOfficeKey, null);
                }
                bumpSeatGeneration(next, kingdom, canonicalToKey);
                invalidateSeatOffers(next, kingdom, toKey, null);
                invalidateSeatOffers(next, kingdom, canonicalToKey, null);
                Result result = new Result(true, next.revision,
                        Keyed.text("politics.mcakingdoms.result.transferred", "Reassignment recorded."), canonicalToKey);
                next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
                Notice notice = new Notice(requestId, kingdom, Action.TRANSFER_OFFICE, actor.getUUID(), canonicalToKey, now);
                Set<UUID> affected = new LinkedHashSet<>(List.of(actor.getUUID(), mover.id()));
                if (destExisting != null) affected.add(destExisting.holder().id());
                append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.OFFICE_TRANSFERRED,
                        actor.getUUID(), canonicalToKey, Set.of(kingdom), affected, PoliticalFact.Visibility.PUBLIC,
                        PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_TRANSFERRED)));
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
                publish(notice);
                return result;
            }
            check(dev.otectus.mcakingdoms.config.McaKingdomsConfig.APPOINTMENT_OFFERS.get(),
                    Keyed.text("politics.mcakingdoms.refusal.offers_disabled", "Creating new appointment offers is disabled on this server."));
            check(next.officeOffers.size() < 2048, Keyed.text("politics.mcakingdoms.refusal.offers_full", "Too many appointment offers are recorded."));
            UUID offerId = UUID.randomUUID();
            OfficeOffer offer = new OfficeOffer(offerId, OfferKind.TRANSFER, kingdom, canonicalToKey, toOfficeDefinition, canonicalToScope,
                    keepBoth ? "" : fromOfficeKey, destExisting == null ? null : destExisting.holder(), mover,
                    toGen, fromGen, actor.getUUID(), mover,
                    seatTermsFingerprint(kingdom, toOfficeDefinition, canonicalToScope),
                    authorityFingerprint(actor.getUUID(), kingdom, canonicalToKey), List.of(), now, now + configuredOfferExpiryTicks(),
                    OfferStatus.PENDING, next.revision, safeNote);
            next.officeOffers.put(offerId, offer);
            Result result = new Result(true, next.revision,
                    Keyed.text("politics.mcakingdoms.result.transfer_offered", "Reassignment offer sent; current posts stay unchanged until accepted."), offerId.toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            Notice notice = new Notice(requestId, kingdom, Action.OFFER_OFFICE, actor.getUUID(), offerId.toString(), now);
            append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.OFFICE_OFFER_CREATED,
                    actor.getUUID(), offerId.toString(), Set.of(kingdom), uniqueIds(actor.getUUID(), mover.id()),
                    PoliticalFact.Visibility.PRIVATE, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_OFFER_CREATED)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    /** Lets a serving player step down from one named non-crown seat without requiring APPOINT permission. */
    public Result resignOffice(ServerPlayer actor, UUID requestId, long expectedRevision, String kingdom, String officeKey) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId);
        String fingerprint = hash("resignOffice|" + expectedRevision + "|" + kingdom + "|" + officeKey);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom);
            GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.RESIGN_OFFICE, GovernmentActionPolicy.Target.office(officeKey));
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            offices.remove(officeKey);
            next.governments.put(kingdom, government(g, g.capital(), offices, g.mandates(), g.successor(), next.revision));
            bumpSeatGeneration(next, kingdom, officeKey);
            invalidateSeatOffers(next, kingdom, officeKey, null);
            long now = now();
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.resigned", "You stepped down from office."), officeKey);
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            Notice notice = new Notice(requestId, kingdom, Action.RESIGN_OFFICE, actor.getUUID(), officeKey, now);
            append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.OFFICE_RESIGNED,
                    actor.getUUID(), officeKey, Set.of(kingdom), Set.of(actor.getUUID()),
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_RESIGNED)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    /**
     * Answers a pending staffing offer (player accepting/declining their own offer, works even when issuer is offline
     * if issuer authority still verifies from persisted records) (0.6.0 §3.4, §3.5).
     */
    public Result answerOfficeOffer(ServerPlayer responder, UUID requestId, long expectedRevision, UUID offerId, boolean accept, String note) {
        thread();
        check(responder.getServer() == server && !responder.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(offerId);
        String fingerprint = hash("answerOfficeOffer|" + expectedRevision + "|" + offerId + "|" + accept + "|" + (note == null ? "" : note));
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(responder.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            OfficeOffer offer = next.officeOffers.get(offerId);
            check(offer != null && offer.status() == OfferStatus.PENDING, Keyed.text("politics.mcakingdoms.refusal.offer_closed", "That offer is no longer open."));
            long now = now();
            check(now < offer.expiresAt(), Keyed.text("politics.mcakingdoms.refusal.offer_expired", "That offer has expired."));
            check(offer.candidate().kind() == Kind.PLAYER && offer.candidate().id().equals(responder.getUUID()),
                    Keyed.text("politics.mcakingdoms.refusal.offer_not_yours", "Only the invited candidate can answer this offer."));

            if (!accept) {
                next.officeOffers.put(offerId, withOfferStatus(offer, OfferStatus.DECLINED, next.revision));
                Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.offer_declined", "Offer declined; the seat remains unchanged."), offerId.toString());
                next.receipts.put(requestId, new Receipt(responder.getUUID(), fingerprint, result, now));
                Notice notice = new Notice(requestId, offer.kingdom(), Action.ANSWER_OFFICE_OFFER, responder.getUUID(), offerId.toString(), now);
                append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, offer.kingdom(), PoliticalFact.Type.OFFICE_OFFER_DECLINED,
                        responder.getUUID(), offerId.toString(), Set.of(offer.kingdom()), uniqueIds(responder.getUUID(), offer.issuer()),
                        PoliticalFact.Visibility.PRIVATE, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_OFFER_DECLINED)));
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
                publish(notice);
                return result;
            }
            // Accept: revalidate government, seat generation, incumbent, terms fingerprint, and issuer's persisted authority.
            Government g = next.governments.get(offer.kingdom());
            if (g == null || g.state() != State.ACTIVE || !definitions.available(g.profileId())
                    || !definitions.available(offer.definitionId()) || !g.constitution().offices().contains(offer.definitionId())) {
                next.officeOffers.put(offerId, withOfferStatus(offer, OfferStatus.INVALIDATED, next.revision));
                data.commitDurably(server, next);
                return new Result(false, revision(), Keyed.text("politics.mcakingdoms.refusal.offer_changed", "The office or its terms changed since the offer was issued; request a new offer."), offerId.toString());
            }
            UUID canonicalScope = offer.settlement() == null ? null : kingdoms.resolveSettlementId(offer.settlement());
            if (canonicalScope != null) townsteadLocal(canonicalScope);
            long currentGen = seatGeneration(next, offer.kingdom(), offer.officeKey());
            Office currentHeld = g.offices().get(offer.officeKey());
            boolean incumbentMatches = (offer.expectedIncumbent() == null && currentHeld == null)
                    || (offer.expectedIncumbent() != null && currentHeld != null && currentHeld.holder().equals(offer.expectedIncumbent()));
            String currentTerms = seatTermsFingerprint(offer.kingdom(), offer.definitionId(), canonicalScope);
            if (currentGen != offer.seatGeneration() || !incumbentMatches || !currentTerms.equals(offer.termsFingerprint())) {
                next.officeOffers.put(offerId, withOfferStatus(offer, OfferStatus.INVALIDATED, next.revision));
                data.commitDurably(server, next);
                return new Result(false, revision(), Keyed.text("politics.mcakingdoms.refusal.offer_changed", "The office or its terms changed since the offer was issued; request a new offer."), offerId.toString());
            }
            if (!offer.secondaryOfficeKey().isEmpty()) {
                long curSecGen = seatGeneration(next, offer.kingdom(), offer.secondaryOfficeKey());
                Office secOffice = g.offices().get(offer.secondaryOfficeKey());
                if (curSecGen != offer.secondarySeatGeneration() || secOffice == null || !secOffice.holder().equals(offer.candidate())) {
                    next.officeOffers.put(offerId, withOfferStatus(offer, OfferStatus.INVALIDATED, next.revision));
                    data.commitDurably(server, next);
                    return new Result(false, revision(), Keyed.text("politics.mcakingdoms.refusal.offer_changed", "The office or its terms changed since the offer was issued; request a new offer."), offerId.toString());
                }
            }
            // Verify issuer authority from persisted records (allows offline completion if still authorized!).
            boolean issuerStillAuthorized = permitted(next, offer.issuer(), g, Permission.APPOINT);
            if (!issuerStillAuthorized) {
                next.officeOffers.put(offerId, withOfferStatus(offer, OfferStatus.INVALIDATED, next.revision));
                data.commitDurably(server, next);
                return new Result(false, revision(), Keyed.text("politics.mcakingdoms.refusal.issuer_lost_authority", "The person who sent this offer no longer has authority to appoint."), offerId.toString());
            }
            // Commit atomically!
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            if (!offer.secondaryOfficeKey().isEmpty()) offices.remove(offer.secondaryOfficeKey());
            if (currentHeld != null) offices.remove(offer.officeKey());
            long endHeld = offices.values().stream().filter(o -> o.holder().equals(offer.candidate())).count();
            check(endHeld < g.constitution().maxOffices(), Keyed.text("politics.mcakingdoms.refusal.office_limit","That person already holds as many offices as this constitution allows."));
            String canonicalKey = officeKey(offer.definitionId(), canonicalScope);
            Definition officeDef = definitions.get(offer.definitionId(), "office");
            offices.put(canonicalKey, new Office(offer.definitionId(), officeDef, offer.candidate(), canonicalScope, offer.issuer(), now));
            next.governments.put(offer.kingdom(), government(g, g.capital(), offices, g.mandates(), g.successor(), next.revision));
            next.officeOffers.put(offerId, withOfferStatus(offer, OfferStatus.ACCEPTED, next.revision));
            bumpSeatGeneration(next, offer.kingdom(), canonicalKey);
            if (!offer.officeKey().equals(canonicalKey)) bumpSeatGeneration(next, offer.kingdom(), offer.officeKey());
            if (!offer.secondaryOfficeKey().isEmpty()) {
                bumpSeatGeneration(next, offer.kingdom(), offer.secondaryOfficeKey());
                invalidateSeatOffers(next, offer.kingdom(), offer.secondaryOfficeKey(), offerId);
            }
            invalidateSeatOffers(next, offer.kingdom(), offer.officeKey(), offerId);
            invalidateSeatOffers(next, offer.kingdom(), canonicalKey, offerId);

            PoliticalFact.Type factType = !offer.secondaryOfficeKey().isEmpty() ? PoliticalFact.Type.OFFICE_TRANSFERRED
                    : currentHeld != null ? PoliticalFact.Type.OFFICE_REPLACED : PoliticalFact.Type.OFFICE_APPOINTED;
            Action action = !offer.secondaryOfficeKey().isEmpty() ? Action.TRANSFER_OFFICE
                    : currentHeld != null ? Action.REPLACE_OFFICE : Action.APPOINT;
            Result result = new Result(true, next.revision,
                    Keyed.text("politics.mcakingdoms.result.offer_accepted", "You accepted the office."), canonicalKey);
            next.receipts.put(requestId, new Receipt(responder.getUUID(), fingerprint, result, now));
            Notice notice = new Notice(requestId, offer.kingdom(), action, offer.issuer(), canonicalKey, now);
            Set<UUID> affected = new LinkedHashSet<>(List.of(offer.issuer(), responder.getUUID()));
            if (currentHeld != null) affected.add(currentHeld.holder().id());
            append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, offer.kingdom(), factType,
                    offer.issuer(), canonicalKey, Set.of(offer.kingdom()), affected, PoliticalFact.Visibility.PUBLIC,
                    PoliticalFact.Correction.CURRENT, null, summary(factType)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    /** Completes a pending NPC nomination once the issuer meets the nominated villager in person (0.6.0 §3.4 step 6). */
    public Result confirmNominationInPerson(ServerPlayer issuer, UUID requestId, long expectedRevision, UUID offerId) {
        thread();
        check(issuer.getServer() == server && !issuer.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        OfficeOffer offer = data.records().officeOffers.get(Objects.requireNonNull(offerId));
        if (offer == null || offer.status() != OfferStatus.PENDING || offer.kind() != OfferKind.NOMINATION) {
            return new Result(false, revision(), Keyed.text("politics.mcakingdoms.refusal.offer_closed", "That offer is no longer open."), "");
        }
        if (now() >= offer.expiresAt()) {
            return new Result(false, revision(), Keyed.text("politics.mcakingdoms.refusal.offer_expired", "That offer has expired."), "");
        }
        if (offer.expectedIncumbent() != null) {
            return replaceOffice(issuer, requestId, expectedRevision, offer.kingdom(), offer.definitionId(), offer.settlement(),
                    offer.expectedIncumbent(), offer.candidate(), offer.seatGeneration(), true, offer.note());
        }
        return appointOrOffer(issuer, requestId, expectedRevision, offer.kingdom(), offer.definitionId(), offer.settlement(),
                offer.candidate(), offer.seatGeneration(), true, offer.note());
    }

    /** Withdraws a pending offer or nomination; retains any incumbent unchanged. */
    public Result withdrawOfficeOffer(ServerPlayer actor, UUID requestId, long expectedRevision, UUID offerId) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(offerId);
        String fingerprint = hash("withdrawOfficeOffer|" + expectedRevision + "|" + offerId);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            OfficeOffer offer = next.officeOffers.get(offerId);
            check(offer != null && offer.open(), Keyed.text("politics.mcakingdoms.refusal.offer_closed", "That offer is no longer open."));
            Government g = next.governments.get(offer.kingdom());
            check(offer.issuer().equals(actor.getUUID()) || permitted(next, actor.getUUID(), g, Permission.APPOINT),
                    Keyed.text("politics.mcakingdoms.refusal.withdraw_offer_authority", "Only the issuer or an appointing official can withdraw this offer."));
            next.officeOffers.put(offerId, withOfferStatus(offer, OfferStatus.WITHDRAWN, next.revision));
            long now = now();
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.offer_withdrawn", "Appointment offer withdrawn."), offerId.toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            Notice notice = new Notice(requestId, offer.kingdom(), Action.WITHDRAW_OFFICE_OFFER, actor.getUUID(), offerId.toString(), now);
            append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, offer.kingdom(), PoliticalFact.Type.OFFICE_OFFER_WITHDRAWN,
                    actor.getUUID(), offerId.toString(), Set.of(offer.kingdom()), uniqueIds(actor.getUUID(), offer.issuer(), offer.candidate().id()),
                    PoliticalFact.Visibility.PRIVATE, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.OFFICE_OFFER_WITHDRAWN)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    /**
     * Narrowly bounded constitutional amendment for existing worlds to adopt the 0.6.0 local offices
     * ({@code registrar}, {@code works_reeve}, {@code commons_speaker}) and/or opt into civilian NPC agreement responses
     * (0.6.0 §4.1, §7.C). Never alters {@code maxOffices}, other offices, or custom charter rules automatically.
     */
    public Result amendLocalOffices(ServerPlayer actor, UUID requestId, long expectedRevision, String kingdom,
                                    Set<String> officeIds, Boolean npcAgreementResponse) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId);
        Set<String> requested = officeIds == null ? Set.of() : new TreeSet<>(officeIds);
        String fingerprint = hash("amendLocalOffices|" + expectedRevision + "|" + kingdom + "|" + requested + "|" + npcAgreementResponse);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            Sovereignty crown = sovereignty.apply(kingdom);
            boolean capitalsSovereign = crown.mode() == Sovereignty.Mode.CAPITALS && isCapitalsPlayerSovereign(actor.getUUID(), kingdom);
            check(crown.native_() || capitalsSovereign, crown.refusal());
            check(data.records().receipts.size() < RECEIPT_CAPACITY, "politics.mcakingdoms.refusal.receipts_full");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom);
            GovernmentActionPolicy.require(facts(actor, kingdom, g, next), Action.AMEND_OFFICES, GovernmentActionPolicy.Target.ANY);
            for (String officeId : requested) {
                check(GovernmentActionPolicy.isLocalOnlyOffice(officeId),
                        Keyed.text("politics.mcakingdoms.refusal.amend_unsupported_office", "Only the bundled local offices can be adopted through this amendment."));
                definitions.get(officeId, "office");
            }
            List<String> updatedOffices = new ArrayList<>(g.constitution().offices());
            boolean changed = false;
            for (String officeId : requested) {
                if (!updatedOffices.contains(officeId)) {
                    updatedOffices.add(officeId);
                    changed = true;
                }
            }
            if (npcAgreementResponse != null) {
                Boolean current = next.npcAgreementResponse.getOrDefault(kingdom, false);
                if (!npcAgreementResponse.equals(current)) {
                    next.npcAgreementResponse.put(kingdom, npcAgreementResponse);
                    changed = true;
                }
            }
            check(changed, Keyed.text("politics.mcakingdoms.refusal.amend_no_change", "Those local offices and policies are already adopted in this constitution."));
            Definition oldC = g.constitution();
            Definition nextC = new Definition(oldC.schema(), oldC.kind(), oldC.title(), updatedOffices, oldC.permissions(),
                    oldC.requires(), oldC.buildingTypes(), oldC.durationTicks(), oldC.maxOffices(), oldC.independentApproval(),
                    oldC.commissionPool(), oldC.clauses());
            next.governments.put(kingdom, new Government(g.kingdom(), g.capital(), g.profileId(), nextC, g.state(),
                    g.offices(), g.mandates(), g.successor(), next.revision));
            long now = now();
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.constitution_amended", "Constitutional amendment adopted."), kingdom);
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            Notice notice = new Notice(requestId, kingdom, Action.AMEND_OFFICES, actor.getUUID(), kingdom, now);
            append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.CONSTITUTION_AMENDED,
                    actor.getUUID(), kingdom, Set.of(kingdom), Set.of(actor.getUUID()),
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.CONSTITUTION_AMENDED)));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            publish(notice);
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    // --- Nonbinding civilian agreement counter-drafts (0.6.0 §6.2) -------------------------------------------------

    public Result createOrUpdateDraft(ServerPlayer actor, UUID requestId, long expectedRevision, String proposer,
                                      String recipient, String definitionId, UUID replacesAgreement, String explanation,
                                      long durationTicks, boolean sendNow) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId);
        String fingerprint = hash("draft|" + expectedRevision + "|" + proposer + "|" + recipient + "|" + definitionId + "|" + replacesAgreement + "|" + explanation + "|" + durationTicks + "|" + sendNow);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(proposer);
            Government other = next.governments.get(recipient);
            check(g != null && g.state() == State.ACTIVE && definitions.available(g.profileId()), "politics.mcakingdoms.refusal.no_government");
            check(other != null && !other.kingdom().equals(proposer) && other.state() == State.ACTIVE && definitions.available(other.profileId()),
                    Keyed.text("politics.mcakingdoms.refusal.counterpart_unavailable","The other kingdom has no government."));
            authorize(actor, g, Permission.PROPOSE);
            Definition def = definitions.get(definitionId, "agreement");
            long boundedDuration = durationTicks <= 0 ? def.durationTicks() : Math.min(durationTicks, 2_400_000_000L);
            String defVersion = hash(PoliticalSavedData.JSON.toJson(def));
            long now = now();
            // Enforce one live draft per author + pair + instrument (updates existing draft cleanly).
            String pair = proposer.compareTo(recipient) < 0 ? proposer + "|" + recipient : recipient + "|" + proposer;
            UUID draftId = next.agreementDrafts.values().stream()
                    .filter(d -> d.open() && now < d.expiresAt() && d.author().equals(actor.getUUID())
                            && d.pairKey().equals(pair) && d.definitionId().equals(definitionId))
                    .map(AgreementDraft::id).findFirst().orElseGet(UUID::randomUUID);
            check(next.agreementDrafts.containsKey(draftId) || next.agreementDrafts.size() < 1024,
                    Keyed.text("politics.mcakingdoms.refusal.drafts_full", "Too many open agreement drafts."));
            AgreementDraft draft = new AgreementDraft(draftId, actor.getUUID(), proposer, recipient, definitionId, defVersion,
                    replacesAgreement, Politics.bounded(explanation == null ? "" : explanation, 512), boundedDuration,
                    sendNow, sendNow ? DraftState.SENT : DraftState.DRAFT, "", now, now + configuredOfferExpiryTicks(), next.revision);
            next.agreementDrafts.put(draftId, draft);
            Result result = new Result(true, next.revision,
                    sendNow ? Keyed.text("politics.mcakingdoms.result.draft_sent", "Nonbinding draft sent to the counterpart for review.")
                            : Keyed.text("politics.mcakingdoms.result.draft_saved", "Private nonbinding draft saved."), draftId.toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    public Result respondToDraft(ServerPlayer actor, UUID requestId, long expectedRevision, UUID draftId, String actionKind, String reason) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(draftId);
        String fingerprint = hash("respondDraft|" + expectedRevision + "|" + draftId + "|" + actionKind + "|" + (reason == null ? "" : reason));
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            AgreementDraft d = next.agreementDrafts.get(draftId);
            check(d != null && d.open() && now() < d.expiresAt(), Keyed.text("politics.mcakingdoms.refusal.draft_closed", "That draft is no longer open."));
            Definition liveDef = definitions.snapshot().get(d.definitionId());
            boolean definitionChanged = liveDef == null || !hash(PoliticalSavedData.JSON.toJson(liveDef)).equals(d.definitionVersion());
            long now = now();
            Result result;
            switch (actionKind) {
                case "send" -> {
                    check(d.author().equals(actor.getUUID()), Keyed.text("politics.mcakingdoms.refusal.draft_author_only", "Only the author or an authorized envoy can manage this draft."));
                    check(!definitionChanged, Keyed.text("politics.mcakingdoms.refusal.draft_terms_changed", "The agreement definition changed; review and save a fresh draft."));
                    next.agreementDrafts.put(draftId, new AgreementDraft(d.id(), d.author(), d.proposer(), d.recipient(), d.definitionId(),
                            d.definitionVersion(), d.replacesAgreement(), d.explanation(), d.durationTicks(), true, DraftState.SENT, "", d.createdAt(), d.expiresAt(), next.revision));
                    result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.draft_sent", "Nonbinding draft sent to the counterpart for review."), draftId.toString());
                }
                case "return" -> {
                    Government rec = next.governments.get(d.recipient());
                    check(d.sent() && (permitted(next, actor.getUUID(), rec, Permission.PROPOSE) || permitted(next, actor.getUUID(), rec, Permission.RATIFY)),
                            Keyed.text("politics.mcakingdoms.refusal.wrong_party", "Your government is not the party that can do this."));
                    next.agreementDrafts.put(draftId, new AgreementDraft(d.id(), d.author(), d.proposer(), d.recipient(), d.definitionId(),
                            d.definitionVersion(), d.replacesAgreement(), d.explanation(), d.durationTicks(), true, DraftState.RETURNED,
                            Politics.bounded(reason == null ? "" : reason, 256), d.createdAt(), d.expiresAt(), next.revision));
                    result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.draft_returned", "Draft returned with comments."), draftId.toString());
                }
                case "withdraw" -> {
                    Government prop = next.governments.get(d.proposer());
                    check(d.author().equals(actor.getUUID()) || permitted(next, actor.getUUID(), prop, Permission.PROPOSE),
                            Keyed.text("politics.mcakingdoms.refusal.draft_author_only", "Only the author or an authorized envoy can manage this draft."));
                    next.agreementDrafts.put(draftId, new AgreementDraft(d.id(), d.author(), d.proposer(), d.recipient(), d.definitionId(),
                            d.definitionVersion(), d.replacesAgreement(), d.explanation(), d.durationTicks(), d.sent(), DraftState.WITHDRAWN,
                            d.returnReason(), d.createdAt(), d.expiresAt(), next.revision));
                    result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.draft_withdrawn", "Draft withdrawn."), draftId.toString());
                }
                case "accept_as_proposal" -> {
                    check(!definitionChanged, Keyed.text("politics.mcakingdoms.refusal.draft_terms_changed", "The agreement definition changed; review and save a fresh draft."));
                    Government prop = next.governments.get(d.proposer());
                    Government rec = next.governments.get(d.recipient());
                    boolean canProposer = prop != null && (permitted(next, actor.getUUID(), prop, Permission.PROPOSE)
                            || permitted(next, actor.getUUID(), prop, Permission.RATIFY));
                    boolean canRecipient = d.sent() && rec != null && (permitted(next, actor.getUUID(), rec, Permission.PROPOSE)
                            || permitted(next, actor.getUUID(), rec, Permission.RATIFY));
                    check(canRecipient || canProposer, Keyed.text("politics.mcakingdoms.refusal.wrong_party", "Your government is not the party that can do this."));
                    boolean recipientAccepting = canRecipient && (!canProposer || !d.author().equals(actor.getUUID()));
                    Government initiator = recipientAccepting ? rec : prop;
                    String counterpart = recipientAccepting ? d.proposer() : d.recipient();
                    UUID proposalId = proposeAuthorized(d.definitionId(), counterpart, d.explanation(),
                            d.durationTicks(), d.replacesAgreement(), next, initiator);
                    next.agreementDrafts.put(draftId, new AgreementDraft(d.id(), d.author(), d.proposer(), d.recipient(), d.definitionId(),
                            d.definitionVersion(), d.replacesAgreement(), d.explanation(), d.durationTicks(), true, DraftState.ACCEPTED_FOR_PROPOSAL,
                            d.returnReason(), d.createdAt(), d.expiresAt(), next.revision));
                    result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.draft_proposed", "Fresh formal agreement proposal submitted for signatures."), proposalId.toString());
                }
                default -> throw Keyed.refuse("politics.mcakingdoms.refusal.unknown_draft_action", "That draft action is not recognized.");
            }
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    // --- Grounded public concerns (0.6.0 §7.B) --------------------------------------------------------------------

    public Result raiseConcern(ServerPlayer actor, UUID requestId, long expectedRevision, UUID settlementId, String sourceKind, String sourceRef) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(settlementId);
        String fingerprint = hash("raiseConcern|" + expectedRevision + "|" + settlementId + "|" + sourceKind + "|" + sourceRef);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            UUID canonical = kingdoms.resolveSettlementId(settlementId);
            SettlementView seat = kingdoms.getSettlement(canonical).orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.settlement_unavailable", "That settlement is no longer available."));
            List<PublicConcernService.CandidateIssue> issues = PublicConcernService.discoverIssues(server, kingdoms, canonical);
            PublicConcernService.CandidateIssue match = issues.stream()
                    .filter(i -> i.sourceKind().equals(sourceKind) && i.sourceRef().equals(sourceRef))
                    .findFirst().orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.concern_unverified",
                            "No verified public issue matches that record in this settlement."));
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            String kingdom = seat.kingdomId().toString();
            String bodyKey = next.governments.containsKey(kingdom) ? kingdom : "settlement:" + canonical;
            Optional<PublicConcern> existing = next.publicConcerns.values().stream()
                    .filter(c -> c.bodyKey().equals(bodyKey) && c.sourceKind().equals(sourceKind) && c.sourceRef().equals(sourceRef))
                    .findFirst();
            long now = now();
            if (existing.isPresent()) {
                PublicConcern c = existing.get();
                if (c.active()) {
                    return new Result(true, revision(), Keyed.text("politics.mcakingdoms.result.concern_already_open", "This public concern is already before the settlement."), c.id().toString());
                }
                check(PublicConcernService.canReopen(c, match.evidenceHash()),
                        Keyed.text("politics.mcakingdoms.refusal.concern_no_new_evidence", "This concern was dismissed and has no new material evidence."));
            }
            check(next.publicConcerns.size() < 2048, Keyed.text("politics.mcakingdoms.refusal.concerns_full", "Too many public concerns are recorded."));
            UUID id = existing.map(PublicConcern::id).orElseGet(UUID::randomUUID);
            PublicConcern concern = new PublicConcern(id, bodyKey, next.governments.containsKey(kingdom) ? kingdom : "",
                    canonical, match.sourceKind(), match.sourceRef(), match.summaryKey(), match.summaryArgs(),
                    ConcernState.RAISED, actor.getUUID(), null, "", "", "", match.evidenceHash(), now, now, next.revision);
            next.publicConcerns.put(id, concern);
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.concern_raised", "Public concern placed on the local record."), id.toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            if (next.governments.containsKey(kingdom)) {
                Notice notice = new Notice(requestId, kingdom, Action.PETITION, actor.getUUID(), id.toString(), now);
                append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, kingdom, PoliticalFact.Type.CONCERN_RAISED,
                        actor.getUUID(), id.toString(), Set.of(kingdom), Set.of(actor.getUUID()),
                        PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.CONCERN_RAISED)));
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
                publish(notice);
            } else {
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    public Result updateConcern(ServerPlayer actor, UUID requestId, long expectedRevision, UUID concernId, ConcernState nextState, String reason, String assignedSeat) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(concernId); Objects.requireNonNull(nextState);
        String fingerprint = hash("updateConcern|" + expectedRevision + "|" + concernId + "|" + nextState + "|" + reason + "|" + assignedSeat);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            PublicConcern c = next.publicConcerns.get(concernId);
            check(c != null && c.active(), Keyed.text("politics.mcakingdoms.refusal.concern_closed", "That public concern is already closed."));
            Government g = c.kingdom().isEmpty() ? null : next.governments.get(c.kingdom());
            Person self = new Person(actor.getUUID(), Kind.PLAYER);
            boolean isSpeaker = OfficeDutyPolicy.permitted(g, self, OfficeDutyPolicy.DutyAction.SPEAKER_SPONSOR_CONCERN, c.settlement(), kingdoms::resolveSettlementId, definitions::available);
            boolean isCouncil = g != null && (permitted(next, actor.getUUID(), g, Permission.REVIEW) || permitted(next, actor.getUUID(), g, Permission.APPOINT));
            if (nextState == ConcernState.SPONSORED) {
                check(isSpeaker || isCouncil, Keyed.text("politics.mcakingdoms.refusal.concern_authority", "Only the Speaker for the Commons or an authorized council official can act on this concern."));
                // Enforce one active priority (SPONSORED/REFERRED) per settlement: supersede older sponsored priority cleanly.
                for (PublicConcern other : List.copyOf(next.publicConcerns.values())) {
                    if (!other.id().equals(c.id()) && other.settlement().equals(c.settlement()) && other.state() == ConcernState.SPONSORED) {
                        next.publicConcerns.put(other.id(), new PublicConcern(other.id(), other.bodyKey(), other.kingdom(), other.settlement(),
                                other.sourceKind(), other.sourceRef(), other.summaryKey(), other.summaryArgs(), ConcernState.SUPERSEDED,
                                other.raisedBy(), other.sponsoredBy(), other.assignedSeat(), other.resolutionRef(),
                                "politics.mcakingdoms.concern.superseded_priority", other.evidenceHash(), other.createdAt(), now(), next.revision));
                    }
                }
            } else if (nextState == ConcernState.REFERRED || nextState == ConcernState.DISMISSED) {
                check(isSpeaker || isCouncil, Keyed.text("politics.mcakingdoms.refusal.concern_authority", "Only the Speaker for the Commons or an authorized council official can act on this concern."));
                if (nextState == ConcernState.DISMISSED) {
                    check(reason != null && !reason.isBlank(), Keyed.text("politics.mcakingdoms.refusal.decision_reason", "Give a reason for the decision."));
                }
            } else if (nextState == ConcernState.RESOLVED) {
                check(!PublicConcernService.sourceStillActive(server, kingdoms, c),
                        Keyed.text("politics.mcakingdoms.refusal.concern_still_unresolved", "The underlying need is still unresolved; complete the remedy first."));
            }
            long now = now();
            PublicConcern updated = new PublicConcern(c.id(), c.bodyKey(), c.kingdom(), c.settlement(), c.sourceKind(),
                    c.sourceRef(), c.summaryKey(), c.summaryArgs(), nextState, c.raisedBy(),
                    nextState == ConcernState.SPONSORED ? actor.getUUID() : c.sponsoredBy(),
                    assignedSeat != null && !assignedSeat.isBlank() ? assignedSeat : c.assignedSeat(),
                    c.resolutionRef(), reason == null ? c.reason() : reason, c.evidenceHash(), c.createdAt(), now, next.revision);
            next.publicConcerns.put(c.id(), updated);
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.concern_updated", "Public concern updated."), c.id().toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now));
            if (g != null) {
                Notice notice = new Notice(requestId, g.kingdom(), Action.REVIEW, actor.getUUID(), c.id().toString(), now);
                append(next, notice, new PoliticalFact(requestId, requestId, next.revision, now, g.kingdom(), PoliticalFact.Type.CONCERN_UPDATED,
                        actor.getUUID(), c.id().toString(), Set.of(g.kingdom()), Set.of(actor.getUUID()),
                        PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null, summary(PoliticalFact.Type.CONCERN_UPDATED)));
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
                publish(notice);
            } else {
                if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            if (nextState == ConcernState.RESOLVED) {
                String standingKingdom = dev.otectus.mcakingdoms.factions.Consequences.resolveTargetKingdom(
                        server, "mcakingdoms:public_concern_resolved", c.settlement(), c.kingdom());
                dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                        server, "mcakingdoms:public_concern_resolved", actor.getUUID(), standingKingdom, c.id());
                if (dev.otectus.mcakingdoms.immersion.VillageFeelingService.governanceHeartsEnabled()) {
                    long simDay = now / 24_000L;
                    kingdoms.getSettlement(c.settlement()).ifPresent(sv -> {
                        ServerLevel lvl = server.getLevel(sv.dimension());
                        if (lvl != null && dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(lvl, sv.anchor())) {
                            int r = Math.max(24, Math.min(64, sv.radius()));
                            List<Villager> residents = lvl.getEntitiesOfClass(Villager.class,
                                    new net.minecraft.world.phys.AABB(sv.anchor()).inflate(r, 16, r),
                                    v -> v.isAlive() && !v.isBaby());
                            for (int i = 0; i < Math.min(4, residents.size()); i++) {
                                dev.otectus.mcakingdoms.immersion.VillageFeelingService.rewardGovernanceHearts(
                                        residents.get(i), actor.getUUID(), 1, simDay);
                            }
                        }
                    });
                }
            }
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    // --- Bounded limited assignments for small settlements (0.6.0 §4.2) --------------------------------------------

    public Result issueLimitedAssignment(ServerPlayer issuer, UUID requestId, long expectedRevision, String kingdom,
                                         UUID settlementId, String issuingSeat, Person assignee, String taskKind,
                                         String sourceRef, String targetRef, String summaryKey) {
        thread();
        check(issuer.getServer() == server && !issuer.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(settlementId); Objects.requireNonNull(assignee);
        String fingerprint = hash("limitedAssign|" + expectedRevision + "|" + kingdom + "|" + settlementId + "|" + issuingSeat + "|" + assignee + "|" + taskKind + "|" + sourceRef + "|" + targetRef);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(issuer.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            UUID canonical = kingdoms.resolveSettlementId(settlementId);
            SettlementView seat = kingdoms.getSettlement(canonical).orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.settlement_unavailable", "That settlement is no longer available."));
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            check(next.limitedAssignments.size() < 1024, Keyed.text("politics.mcakingdoms.refusal.assignments_full", "Too many limited assignments are active."));
            if (kingdom != null && !kingdom.isBlank() && next.governments.containsKey(kingdom)) {
                Government g = next.governments.get(kingdom);
                Person self = new Person(issuer.getUUID(), Kind.PLAYER);
                boolean holdsSeat = g.offices().values().stream().anyMatch(o -> o.holder().equals(self));
                check(holdsSeat || permitted(next, issuer.getUUID(), g, Permission.APPOINT),
                        Keyed.text("politics.mcakingdoms.refusal.assignment_authority", "Only a serving official can delegate a bounded task."));
            }
            if (assignee.kind() == Kind.NPC) {
                person(assignee, seat.kingdomId().toString(), null);
            } else {
                check(knownPlayer.test(assignee.id()), "Unknown player");
            }
            long now = now();
            UUID id = UUID.randomUUID();
            LimitedAssignment assignment = new LimitedAssignment(id, kingdom == null || kingdom.isBlank() ? "settlement:" + canonical : kingdom,
                    kingdom == null ? "" : kingdom, canonical, issuingSeat == null ? "local" : issuingSeat, issuer.getUUID(),
                    assignee, taskKind, sourceRef, targetRef == null ? "" : targetRef, summaryKey, now, now + configuredOfferExpiryTicks(),
                    AssignmentStatus.ACTIVE, next.revision);
            next.limitedAssignments.put(id, assignment);
            Result result = new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.assignment_issued", "Limited assignment recorded."), id.toString());
            next.receipts.put(requestId, new Receipt(issuer.getUUID(), fingerprint, result, now));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    public Result resolveLimitedAssignment(ServerPlayer actor, UUID requestId, long expectedRevision, UUID assignmentId, boolean deliver, String recipientRef) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(assignmentId);
        String fingerprint = hash("resolveAssign|" + expectedRevision + "|" + assignmentId + "|" + deliver + "|" + recipientRef);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            LimitedAssignment a = next.limitedAssignments.get(assignmentId);
            check(a != null && a.active() && now() < a.expiresAt(), Keyed.text("politics.mcakingdoms.refusal.assignment_closed", "That assignment is no longer active."));
            boolean isAssignee = a.assignee().kind() == Kind.PLAYER && a.assignee().id().equals(actor.getUUID());
            boolean isIssuer = a.issuer().equals(actor.getUUID());
            check(isAssignee || isIssuer, Keyed.text("politics.mcakingdoms.refusal.assignment_participant", "Only the assignee or issuer can complete or return this assignment."));
            if (deliver && !a.targetRef().isEmpty()) {
                check(a.targetRef().equals(recipientRef),
                        Keyed.text("politics.mcakingdoms.refusal.assignment_wrong_recipient", "Deliver this directly to the intended recipient."));
            }
            AssignmentStatus nextStatus = deliver ? AssignmentStatus.DELIVERED : (isIssuer && !isAssignee ? AssignmentStatus.CANCELLED : AssignmentStatus.RETURNED);
            next.limitedAssignments.put(a.id(), new LimitedAssignment(a.id(), a.bodyKey(), a.kingdom(), a.settlement(),
                    a.issuingSeat(), a.issuer(), a.assignee(), a.taskKind(), a.sourceRef(), a.targetRef(), a.summaryKey(),
                    a.createdAt(), a.expiresAt(), nextStatus, next.revision));
            Result result = new Result(true, next.revision,
                    deliver ? Keyed.text("politics.mcakingdoms.result.assignment_delivered", "Assignment delivered and verified.")
                            : Keyed.text("politics.mcakingdoms.result.assignment_returned", "Assignment returned without penalty."), a.id().toString());
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now()));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    // --- Bounded office duties (0.6.0 §4.1) ------------------------------------------------------------------------

    public Result performOfficeDuty(ServerPlayer actor, UUID requestId, long expectedRevision, String kingdom, UUID scope,
                                    OfficeDutyPolicy.DutyAction duty, String targetRef, String detail) {
        thread();
        check(actor.getServer() == server && !actor.hasDisconnected(), Keyed.text("politics.mcakingdoms.refusal.disconnected","You must be connected to this server."));
        Objects.requireNonNull(requestId); Objects.requireNonNull(duty);
        String fingerprint = hash("duty|" + expectedRevision + "|" + kingdom + "|" + scope + "|" + duty + "|" + targetRef + "|" + detail);
        Receipt replay = data.records().receipts.get(requestId);
        if (replay != null) {
            return replay.actor().equals(actor.getUUID()) && replay.fingerprint().equals(fingerprint)
                    ? replay.result() : new Result(false, revision(), "politics.mcakingdoms.refusal.request_used", "");
        }
        try {
            check(data.writable(), data.diagnostic());
            check(expectedRevision == revision(), "politics.mcakingdoms.refusal.state_changed");
            UUID canonicalScope = scope == null ? null : settlement(scope.toString(), kingdom).id();
            PoliticalSavedData.Records next = data.transaction();
            next.revision++;
            Government g = next.governments.get(kingdom);
            check(g != null && g.state() == State.ACTIVE, "politics.mcakingdoms.refusal.no_government");
            Person self = new Person(actor.getUUID(), Kind.PLAYER);
            check(OfficeDutyPolicy.permitted(g, self, duty, canonicalScope, kingdoms::resolveSettlementId, definitions::available),
                    Keyed.text("politics.mcakingdoms.refusal.office_duty_authority", "You do not hold the required office in this jurisdiction."));
            String safeTarget = Politics.bounded(targetRef == null ? "" : targetRef, 128);
            String safeDetail = Politics.bounded(detail == null ? "" : detail, 256);
            Result result;
            switch (duty) {
                case REGISTRAR_GUIDE -> {
                    result = new Result(true, next.revision,
                            Keyed.text("politics.mcakingdoms.result.registrar_guide", "Verified residence registration procedure attached."), canonicalScope.toString());
                }
                case REEVE_PRIORITIZE_WORK -> {
                    check(!safeTarget.isBlank(), Keyed.text("politics.mcakingdoms.refusal.work_required", "Choose an active local public work."));
                    UUID projectId = uuid(safeTarget);
                    var project = dev.otectus.mcakingdoms.development.DevelopmentSavedData.get(server).records().project(projectId);
                    check(project.isPresent() && project.get().state().open()
                                    && canonicalScope.equals(kingdoms.resolveSettlementId(project.get().settlement())),
                            Keyed.text("politics.mcakingdoms.refusal.work_unavailable", "That public work is not active in this settlement."));
                    next.localWorkPriorities.put(canonicalScope.toString(), projectId.toString());
                    result = new Result(true, next.revision,
                            Keyed.text("politics.mcakingdoms.result.reeve_prioritized", "Local public work priority updated."), projectId.toString());
                }
                case REEVE_CLEAR_PRIORITY -> {
                    next.localWorkPriorities.remove(canonicalScope.toString());
                    result = new Result(true, next.revision,
                            Keyed.text("politics.mcakingdoms.result.reeve_cleared", "Local public work priority cleared."), canonicalScope.toString());
                }
                case SPEAKER_SPONSOR_CONCERN -> {
                    return updateConcern(actor, requestId, expectedRevision, uuid(safeTarget), ConcernState.SPONSORED, safeDetail, officeKey(OfficeDutyPolicy.COMMONS_SPEAKER, canonicalScope));
                }
                case SPEAKER_RETURN_CONCERN -> {
                    return updateConcern(actor, requestId, expectedRevision, uuid(safeTarget), ConcernState.DISMISSED,
                            safeDetail.isBlank() ? "Returned by Speaker for the Commons." : safeDetail, officeKey(OfficeDutyPolicy.COMMONS_SPEAKER, canonicalScope));
                }
                case HERALD_PUBLISH_NOTICE -> {
                    UUID factId = uuid(safeTarget);
                    boolean validPublic = next.facts.stream().anyMatch(f -> f.id().equals(factId) && f.kingdom().equals(kingdom)
                            && f.visibility() == PoliticalFact.Visibility.PUBLIC);
                    check(validPublic, Keyed.text("politics.mcakingdoms.refusal.herald_public_only", "Heralds may only announce committed public records of this kingdom."));
                    next.heraldNotices.put(kingdom, factId.toString());
                    result = new Result(true, next.revision,
                            Keyed.text("politics.mcakingdoms.result.herald_published", "Public decision selected for today's announcement."), factId.toString());
                }
                case HERALD_RETIRE_NOTICE -> {
                    next.heraldNotices.remove(kingdom);
                    result = new Result(true, next.revision,
                            Keyed.text("politics.mcakingdoms.result.herald_retired", "Active herald announcement retired."), kingdom);
                }
                case KEEPER_INDEX_RECORD -> {
                    UUID factId = uuid(safeTarget);
                    boolean validPublic = next.facts.stream().anyMatch(f -> f.id().equals(factId) && f.kingdom().equals(kingdom)
                            && f.visibility() == PoliticalFact.Visibility.PUBLIC);
                    check(validPublic, Keyed.text("politics.mcakingdoms.refusal.keeper_public_only", "Only public records of this kingdom can be indexed."));
                    check(next.keeperIndexes.size() < 2048 || next.keeperIndexes.containsKey(factId.toString()),
                            Keyed.text("politics.mcakingdoms.refusal.keeper_full", "The public record index is at capacity."));
                    next.keeperIndexes.put(factId.toString(), safeDetail.isBlank() ? "indexed" : safeDetail);
                    result = new Result(true, next.revision,
                            Keyed.text("politics.mcakingdoms.result.keeper_indexed", "Public record indexed in the kingdom archive."), factId.toString());
                }
                default -> throw Keyed.refuse("politics.mcakingdoms.refusal.unsupported_duty", "That clerical duty is not supported.");
            }
            next.receipts.put(requestId, new Receipt(actor.getUUID(), fingerprint, result, now()));
            if (!data.commitDurably(server, next)) return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            return result;
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? Keyed.text("politics.mcakingdoms.refusal.action_rejected","The political action was refused.") : Keyed.text(failure), "");
        }
    }

    // --- Civilian NPC agreement policy & NPC clerical pass helpers -------------------------------------------------

    private boolean hasHumanRatifier(PoliticalSavedData.Records records, Government g) {
        if (g == null) return false;
        if (g.offices().values().stream().anyMatch(o -> o.settlement() == null && o.holder().kind() == Kind.PLAYER
                && definitions.available(o.definitionId()) && o.terms().permissions().contains(Permission.RATIFY))) return true;
        if (g.mandates().values().stream().anyMatch(perms -> perms.contains(Permission.RATIFY))) return true;
        Regency reg = records.regencies.get(g.kingdom());
        return unexpired(reg, now()) && reg.regent().kind() == Kind.PLAYER && reg.permissions().contains(Permission.RATIFY);
    }

    private Optional<Person> findActiveNpcRatifier(Government g) {
        if (g == null || g.state() != State.ACTIVE) return Optional.empty();
        return g.offices().values().stream()
                .filter(o -> o.settlement() == null && o.holder().kind() == Kind.NPC
                        && definitions.available(o.definitionId()) && o.terms().permissions().contains(Permission.RATIFY))
                .map(Office::holder)
                .sorted(Comparator.comparing(p -> p.id().toString()))
                .findFirst();
    }

    /** Outcome of the SPEC-13 / PO-03 NPC agreement acceptance score (never exposing raw numeric score to players). */
    public record AgreementEvaluation(boolean accepted, int score, String strongestReasonKey) { }

    /**
     * Exact SPEC-13 / PO-03 NPC agreement acceptance formula:
     * {@code 50 + standing/20 + 10*(sharedEnemy) + 5*min(3, yearsClean) - 20*(breachInLastYear) - 40*(activeWar) + clauseValue + rulerBias >= 50}.
     */
    public static AgreementEvaluation evaluateNpcAgreementScore(
            int standing,
            boolean sharedEnemy,
            int yearsWithoutBreach,
            boolean breachInLastYear,
            boolean activeWar,
            Set<Clause> clauses,
            int rulerBias) {
        int standingTerm = standing / 20;
        int enemyTerm = sharedEnemy ? 10 : 0;
        int cleanTerm = 5 * Math.max(0, Math.min(3, yearsWithoutBreach));
        int breachTerm = breachInLastYear ? -20 : 0;
        int warTerm = activeWar ? -40 : 0;
        int clauseRaw = 0;
        if (clauses != null) {
            for (Clause c : clauses) {
                clauseRaw += switch (c) {
                    case CIVIC_AID -> 10;
                    case INTELLIGENCE_EXCHANGE -> -10;
                    case WORKSHOP_ACCESS -> 5;
                    case HOSPITALITY, INTRODUCTIONS -> 0;
                };
            }
        }
        int clauseValue = Math.max(-20, Math.min(20, clauseRaw));
        int bias = Math.max(-10, Math.min(10, rulerBias));
        int total = 50 + standingTerm + enemyTerm + cleanTerm + breachTerm + warTerm + clauseValue + bias;
        boolean accepted = total >= 50;

        String strongestKey;
        if (!accepted) {
            if (warTerm < 0) strongestKey = "politics.mcakingdoms.agreement.reason.active_war";
            else if (breachTerm < 0) strongestKey = "politics.mcakingdoms.agreement.reason.recent_breach";
            else if (standingTerm <= clauseValue && standingTerm < 0) strongestKey = "politics.mcakingdoms.agreement.reason.low_standing";
            else if (clauseValue < 0) strongestKey = "politics.mcakingdoms.agreement.reason.unbalanced_terms";
            else strongestKey = "politics.mcakingdoms.agreement.reason.cautious_council";
        } else {
            if (enemyTerm > 0 && enemyTerm >= Math.max(standingTerm, Math.max(cleanTerm, clauseValue)))
                strongestKey = "politics.mcakingdoms.agreement.reason.shared_enemy";
            else if (standingTerm > 0 && standingTerm >= Math.max(cleanTerm, clauseValue))
                strongestKey = "politics.mcakingdoms.agreement.reason.good_standing";
            else if (cleanTerm > 0 && cleanTerm >= clauseValue)
                strongestKey = "politics.mcakingdoms.agreement.reason.clean_record";
            else
                strongestKey = "politics.mcakingdoms.agreement.reason.mutually_useful";
        }
        return new AgreementEvaluation(accepted, total, strongestKey);
    }

    private boolean npcAcceptsAgreement(PoliticalSavedData.Records records, Agreement a, String party) {
        String other = a.proposer().equals(party) ? a.recipient() : a.proposer();
        Government myGov = records.governments.get(party);
        Government otherGov = records.governments.get(other);
        if (myGov == null || otherGov == null || myGov.state() != State.ACTIVE || otherGov.state() != State.ACTIVE) return false;
        if (!definitions.available(myGov.profileId()) || !definitions.available(otherGov.profileId())) return false;
        // Require prerequisites active.
        for (String prereq : a.terms().requires()) {
            boolean ok = records.agreements.values().stream().anyMatch(r -> r.involves(party) && r.involves(other)
                    && r.definitionId().equals(prereq) && active(r));
            if (!ok) return false;
        }
        // For hospitality/workshop clauses, require at least one active recognized institution on one participating side.
        if (a.terms().clauses().contains(Clause.HOSPITALITY) || a.terms().clauses().contains(Clause.WORKSHOP_ACCESS)) {
            boolean hasInst = records.recognitions.values().stream()
                    .anyMatch(r -> r.active() && (r.kingdom().equals(party) || r.kingdom().equals(other)));
            if (!hasInst) return false;
        }
        long yearTicks = 96L * 24_000L;
        long nowTick = now();
        boolean activeWar = hasActiveWarBetweenKingdoms(party, other);
        // Compute breach history between these two kingdoms from terminated/revoked agreements.
        long latestBreachTick = -1L;
        for (Agreement past : records.agreements.values()) {
            if (past.involves(party) && past.involves(other) && past.state() == AgreementState.TERMINATED) {
                latestBreachTick = Math.max(latestBreachTick, past.proposedAt());
            }
        }
        boolean breachInLastYear = latestBreachTick >= 0 && (nowTick - latestBreachTick) < yearTicks;
        int yearsClean = breachInLastYear ? 0 : (int) Math.min(3L, Math.max(0L, (nowTick - Math.max(0L, latestBreachTick)) / yearTicks));
        int standing = 0;
        UUID proposerId = a.signatures().get(a.proposer());
        if (server != null && proposerId != null) {
            try {
                ResourceLocation partyRl = ResourceLocation.tryParse(party);
                if (partyRl != null) {
                    standing = dev.otectus.mcakingdoms.api.factions.KingdomsFactionsApi.get(server)
                            .getStanding(proposerId, partyRl).map(s -> s.score()).orElse(0);
                }
            } catch (RuntimeException ignored) { }
        }
        int rulerBias = Math.floorMod(party.hashCode() ^ other.hashCode(), 11) - 5;
        return evaluateNpcAgreementScore(standing, false, yearsClean, breachInLastYear, activeWar,
                a.terms().clauses(), rulerBias).accepted();
    }

    private boolean hasActiveWarBetweenKingdoms(String kingdomA, String kingdomB) {
        if (server == null || kingdomA == null || kingdomB == null) return false;
        try {
            var wf = dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current();
            for (var war : wf.wars.values()) {
                if (war.phase() == dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.WarPhase.CLOSED
                        || war.phase() == dev.otectus.mcakingdoms.warfare.domain.DiplomacyModel.WarPhase.RECOVERY_TRUCE) {
                    continue;
                }
                var att = wf.polities.get(war.primaryAttackerId());
                var def = wf.polities.get(war.primaryDefenderId());
                if (att == null || def == null) continue;
                boolean match = (kingdomA.equals(att.kingdomId()) && kingdomB.equals(def.kingdomId()))
                        || (kingdomB.equals(att.kingdomId()) && kingdomA.equals(def.kingdomId()));
                if (match) return true;
            }
        } catch (RuntimeException ignored) { }
        return false;
    }

    /**
     * Bounded NPC clerical pass (0.6.0 §4.3): picks at most one relevant item per NPC role
     * ({@code works_reeve}, {@code commons_speaker}, {@code herald}) without spawning entities or forcing chunks.
     */
    private PoliticalSavedData.Records runNpcClericalPass(PoliticalSavedData.Records current, PoliticalSavedData.Records next,
                                                          long now, List<Notice> notices) {
        int handled = 0;
        for (Government g : current.governments.values()) {
            if (g.state() != State.ACTIVE || handled >= MAINTENANCE_BUDGET) continue;
            for (Office office : g.offices().values()) {
                if (office.holder().kind() != Kind.NPC || handled >= MAINTENANCE_BUDGET) continue;
                if (OfficeDutyPolicy.WORKS_REEVE.equals(office.definitionId()) && office.settlement() != null) {
                    UUID canonical = kingdoms.resolveSettlementId(office.settlement());
                    String sKey = canonical.toString();
                    var oldestOpen = dev.otectus.mcakingdoms.development.DevelopmentSavedData.get(server).records().projects().stream()
                            .filter(p -> canonical.equals(kingdoms.resolveSettlementId(p.settlement()))
                                    && p.state() == dev.otectus.mcakingdoms.development.DevelopmentSavedData.State.APPROVED && !p.funded())
                            .min(Comparator.comparingLong(dev.otectus.mcakingdoms.development.DevelopmentSavedData.Project::createdAt));
                    String existing = current.localWorkPriorities.get(sKey);
                    String desired = oldestOpen.map(p -> p.id().toString()).orElse(null);
                    if (!Objects.equals(existing, desired)) {
                        if (next == null) { next = data.transaction(); next.revision++; }
                        if (desired == null) next.localWorkPriorities.remove(sKey);
                        else next.localWorkPriorities.put(sKey, desired);
                        handled++;
                    }
                } else if (OfficeDutyPolicy.HERALD.equals(office.definitionId())) {
                    var newestPublic = current.facts.stream()
                            .filter(f -> f.kingdom().equals(g.kingdom()) && f.visibility() == PoliticalFact.Visibility.PUBLIC)
                            .max(Comparator.comparingLong(PoliticalFact::revision));
                    String existing = current.heraldNotices.get(g.kingdom());
                    String desired = newestPublic.map(f -> f.id().toString()).orElse(null);
                    if (!Objects.equals(existing, desired)) {
                        if (next == null) { next = data.transaction(); next.revision++; }
                        if (desired == null) next.heraldNotices.remove(g.kingdom());
                        else next.heraldNotices.put(g.kingdom(), desired);
                        handled++;
                    }
                } else if (OfficeDutyPolicy.COMMONS_SPEAKER.equals(office.definitionId()) && office.settlement() != null) {
                    UUID canonical = kingdoms.resolveSettlementId(office.settlement());
                    boolean hasSponsored = current.publicConcerns.values().stream()
                            .anyMatch(c -> c.settlement().equals(canonical) && c.state() == ConcernState.SPONSORED);
                    if (!hasSponsored) {
                        var oldestRaised = current.publicConcerns.values().stream()
                                .filter(c -> c.settlement().equals(canonical) && c.state() == ConcernState.RAISED)
                                .min(Comparator.comparingLong(PublicConcern::createdAt));
                        if (oldestRaised.isPresent()) {
                            PublicConcern c = oldestRaised.get();
                            if (next == null) { next = data.transaction(); next.revision++; }
                            next.publicConcerns.put(c.id(), new PublicConcern(c.id(), c.bodyKey(), c.kingdom(), c.settlement(),
                                    c.sourceKind(), c.sourceRef(), c.summaryKey(), c.summaryArgs(), ConcernState.SPONSORED,
                                    c.raisedBy(), office.holder().id(), officeKey(OfficeDutyPolicy.COMMONS_SPEAKER, canonical),
                                    c.resolutionRef(), c.reason(), c.evidenceHash(), c.createdAt(), now, next.revision));
                            handled++;
                        }
                    }
                }
            }
        }
        return next;
    }

    // --- MCA Capitals reconciliation & operator administrative mutations -------------------------------------------

    /**
     * Synchronizes existing political governments with live governing MCA Capitals crowns (updating sovereign leader
     * offices, vacating on Capitals interregnum, and aligning capital seats) and removes provably deceased NPC leaders
     * from native governments. Safe and idempotent; returns the number of updated governments.
     */
    public int reconcileCapitals() {
        thread();
        if (!data.writable()) return 0;
        var current = data.records();
        if (current.governments.isEmpty()) return 0;
        Definition leaderDef = definitions.available(LEADER) ? definitions.get(LEADER, "office") : null;
        var interop = dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server);
        if (interop.isReadDegraded()) return 0;
        PoliticalSavedData.Records next = null;
        List<Notice> notices = new ArrayList<>();
        int updated = 0;
        long now = now();
        for (Government g : List.copyOf(current.governments.values())) {
            String kingdom = g.kingdom();
            Optional<dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.CapitalView> capOpt = activeCapitalsCrown(kingdom);
            if (capOpt.isPresent()) {
                var cap = capOpt.get();
                UUID sovId = cap.effectiveSovereignId();
                Person desired = sovId == null ? null : new Person(sovId, cap.effectivePlayerSovereign(server) ? Kind.PLAYER : Kind.NPC);
                UUID desiredCapital = interop.settlement(cap)
                        .filter(sv -> kingdom.equals(sv.kingdomId().toString()))
                        .map(sv -> kingdoms.resolveSettlementId(sv.id()))
                        .orElse(g.capital());
                Office currentLeader = g.offices().get(LEADER);
                boolean leaderDiffers = desired == null
                        ? currentLeader != null
                        : (currentLeader == null || !desired.equals(currentLeader.holder()));
                boolean capitalDiffers = desiredCapital != null && !desiredCapital.equals(g.capital());
                if (!leaderDiffers && !capitalDiffers) continue;
                if (desired != null && leaderDef == null) continue;
                if (next == null) { next = data.transaction(); next.revision++; }
                Government live = next.governments.get(kingdom);
                Map<String, Office> offices = new LinkedHashMap<>(live.offices());
                if (desired == null) {
                    offices.remove(LEADER);
                } else {
                    offices.put(LEADER, new Office(LEADER, leaderDef, desired, null, new UUID(0, 0), now));
                    deactivateRegency(next, kingdom);
                    next.actingRegents.remove(kingdom);
                    next.interregnumStage.remove(kingdom);
                    next.vacancySince.remove(kingdom);
                }
                next.governments.put(kingdom, government(live, desiredCapital, offices,
                        offices.containsKey(LEADER) ? live.mandates() : Map.of(), live.successor(), next.revision));
                bumpSeatGeneration(next, kingdom, LEADER);
                invalidateSeatOffers(next, kingdom, LEADER, null);
                UUID noticeId = stable("capitals-sync", desired == null ? cap.id() : desired.id(), next.revision, kingdom);
                Notice notice = new Notice(noticeId, kingdom, desired == null ? Action.REMOVE_OFFICE : Action.APPOINT,
                        new UUID(0, 0), LEADER, now);
                notices.add(notice);
                updated++;
            } else if (definitions.available(g.profileId()) && sovereignty.apply(kingdom).native_()) {
                Office currentLeader = g.offices().get(LEADER);
                if (currentLeader != null && currentLeader.holder().kind() == Kind.NPC) {
                    UUID npcId = currentLeader.holder().id();
                    if ((current.nonMcaNpcHolders == null || !current.nonMcaNpcHolders.contains(npcId))
                            && findEntity(npcId) != null
                            && dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.record(server, npcId).isEmpty()) {
                        if (next == null) { next = data.transaction(); next.revision++; }
                        recordNonMcaNpcIfLoaded(next, currentLeader.holder());
                    } else if (isDeadOrGhostNpcLeader(npcId, current)) {
                        if (next == null) { next = data.transaction(); next.revision++; }
                        Government live = next.governments.get(kingdom);
                        Map<String, Office> offices = new LinkedHashMap<>(live.offices());
                        offices.remove(LEADER);
                        next.governments.put(kingdom, government(live, live.capital(), offices, Map.of(), live.successor(), next.revision));
                        bumpSeatGeneration(next, kingdom, LEADER);
                        invalidateSeatOffers(next, kingdom, LEADER, null);
                        UUID source = stable("npc-office-vacated", npcId, now, kingdom);
                        Notice notice = new Notice(source, kingdom, Action.REMOVE_OFFICE, npcId, npcId.toString(), now);
                        append(next, notice, new PoliticalFact(source, source, next.revision, now, kingdom,
                                PoliticalFact.Type.NPC_OFFICE_VACATED, npcId, npcId.toString(), Set.of(kingdom), Set.of(),
                                PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                                summary(PoliticalFact.Type.NPC_OFFICE_VACATED)));
                        notices.add(notice);
                        updated++;
                    }
                }
            }
        }
        if (next != null && data.commitDurably(server, next)) {
            notices.forEach(this::publish);
            return updated;
        }
        return 0;
    }

    private void recordNonMcaNpcIfLoaded(PoliticalSavedData.Records records, Person holder) {
        if (records == null || holder == null || holder.kind() != Kind.NPC || holder.id() == null) return;
        if (findEntity(holder.id()) == null) return;
        if (dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.record(server, holder.id()).isPresent()) return;
        if (records.nonMcaNpcHolders == null) records.nonMcaNpcHolders = new LinkedHashSet<>();
        if (records.nonMcaNpcHolders.size() < 4096) {
            records.nonMcaNpcHolders.add(holder.id());
        }
    }

    /**
     * Returns true only when an NPC leader is confirmed dead in MCA or provably nonexistent (never loaded, not a known
     * player or verified non-MCA villager, and absent from MCA's complete family tree while MCA evidence is active).
     * Never clears unloaded living MCA or vanilla villagers, or offline players.
     */
    private boolean isDeadOrGhostNpcLeader(UUID npcId, PoliticalSavedData.Records records) {
        if (npcId == null) return false;
        if (dev.otectus.mcakingdoms.compat.capitals.CapitalsBridge.isKnownPlayer(server, npcId)) return false;
        var fam = dev.otectus.mcakingdoms.compat.mca.McaFamilyEvidence.record(server, npcId);
        if (fam.isPresent()) return fam.get().deceased();
        if (records != null && records.nonMcaNpcHolders != null && records.nonMcaNpcHolders.contains(npcId)) return false;
        if (!dev.otectus.mcakingdoms.compat.mca.McaCompat.status().evidence()) return false;
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(npcId) != null) return false;
        }
        return true;
    }

    private static void deactivateRegency(PoliticalSavedData.Records records, String kingdom) {
        Regency regency = records.regencies.get(kingdom);
        if (regency != null && regency.active()) {
            records.regencies.put(kingdom, new Regency(regency.id(), regency.kingdom(), regency.regent(),
                    regency.permissions(), regency.preservedSuccessor(), regency.appointedAt(), regency.expiresAt(),
                    false, records.revision));
        }
    }

    public List<String> availableGovernmentProfiles() {
        thread();
        return definitions.snapshot().entrySet().stream()
                .filter(e -> "government".equals(e.getValue().kind()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    public List<String> availableOfficeDefinitions() {
        thread();
        return definitions.snapshot().entrySet().stream()
                .filter(e -> "office".equals(e.getValue().kind()))
                .map(Map.Entry::getKey)
                .sorted()
                .toList();
    }

    public Optional<String> defaultProfileIdFor(String kingdom) {
        thread();
        if (kingdom != null) {
            String candidate = kingdom + "_charter";
            if (definitions.available(candidate) && "government".equals(definitions.snapshot().get(candidate).kind())) {
                return Optional.of(candidate);
            }
        }
        return availableGovernmentProfiles().stream().findFirst();
    }

    /** Operator administrative mutation: establish or replace a kingdom government, bypassing normal founding requirements. */
    public Result adminEstablishGovernment(UUID operatorId, String kingdom, UUID capitalSettlement, String profileId,
                                           Person leader, boolean replaceExisting) {
        thread();
        try {
            check(data.writable(), data.diagnostic());
            check(ResourceLocation.tryParse(kingdom) != null
                    && kingdoms.getKingdom(new ResourceLocation(kingdom)).filter(KingdomView::defined).isPresent(),
                    "politics.mcakingdoms.refusal.kingdom_undefined");
            UUID canonicalCapital = kingdoms.resolveSettlementId(Objects.requireNonNull(capitalSettlement));
            SettlementView seat = settlement(canonicalCapital.toString(), kingdom);
            String resolvedProfile = (profileId == null || profileId.isBlank())
                    ? defaultProfileIdFor(kingdom).orElseThrow(() -> Keyed.refuse("politics.mcakingdoms.refusal.no_charter_loaded", "No government charter definition is loaded."))
                    : profileId;
            Definition profile = definitions.get(resolvedProfile, "government");
            check(profile.offices().contains(LEADER), Keyed.text("politics.mcakingdoms.refusal.no_leadership_office", "This constitution has no leadership office."));

            PoliticalSavedData.Records next = data.transaction();
            Government existing = next.governments.get(kingdom);
            if (!replaceExisting && existing != null) {
                throw Keyed.refuse("politics.mcakingdoms.refusal.already_constituted", "This kingdom already has a government.");
            }
            next.revision++;
            long now = now();
            UUID actor = operatorId == null ? new UUID(0, 0) : operatorId;
            Map<String, Office> offices = new LinkedHashMap<>();
            if (existing != null && replaceExisting) {
                for (var entry : existing.offices().entrySet()) {
                    if (!LEADER.equals(entry.getKey()) && profile.offices().contains(entry.getValue().definitionId())) {
                        offices.put(entry.getKey(), entry.getValue());
                    }
                }
            }
            if (leader != null) {
                offices.put(LEADER, new Office(LEADER, definitions.get(LEADER, "office"), leader, null, actor, now));
                recordNonMcaNpcIfLoaded(next, leader);
            } else if (existing != null && replaceExisting && existing.offices().containsKey(LEADER)) {
                offices.put(LEADER, existing.offices().get(LEADER));
            }
            State st = offices.containsKey(LEADER) ? State.ACTIVE : State.INTERREGNUM;
            next.governments.put(kingdom, new Government(kingdom, seat.id(), resolvedProfile, profile, st,
                    offices, Map.of(), null, next.revision));
            deactivateRegency(next, kingdom);
            next.electedMandates.remove(kingdom);
            next.actingRegents.remove(kingdom);
            next.interregnumStage.remove(kingdom);
            next.vacancySince.remove(kingdom);
            bumpSeatGeneration(next, kingdom, LEADER);
            invalidateSeatOffers(next, kingdom, LEADER, null);
            if (BUNDLED_CHARTERS.contains(resolvedProfile)) {
                next.npcAgreementResponse.put(kingdom, true);
            }
            UUID eventId = UUID.randomUUID();
            Notice notice = new Notice(eventId, kingdom, Action.BOOTSTRAP, actor, kingdom, now);
            Set<UUID> affected = new LinkedHashSet<>();
            affected.add(actor);
            if (leader != null) affected.add(leader.id());
            append(next, notice, new PoliticalFact(eventId, eventId, next.revision, now, kingdom,
                    PoliticalFact.Type.GOVERNMENT_FOUNDED, actor, kingdom, Set.of(kingdom), affected,
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                    summary(PoliticalFact.Type.GOVERNMENT_FOUNDED)));
            if (!data.commitDurably(server, next)) {
                return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            try {
                dev.otectus.mcakingdoms.politics.dynasty.DynastyService.get(server)
                        .ifPresent(d -> d.initializeDefaultLawForNewGovernment(kingdom));
            } catch (RuntimeException ignored) { }
            publish(notice);
            return new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.decision", "Political decision recorded."), kingdom);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : Keyed.text(failure), "");
        }
    }

    /** Operator administrative mutation: dissolve a kingdom's government and clear dependent transition records cleanly. */
    public Result adminDissolveGovernment(UUID operatorId, String kingdom) {
        thread();
        try {
            check(data.writable(), data.diagnostic());
            PoliticalSavedData.Records next = data.transaction();
            Government existing = next.governments.remove(kingdom);
            check(existing != null, "politics.mcakingdoms.refusal.no_government");
            next.revision++;
            next.transitionRules.remove(kingdom);
            next.electedMandates.remove(kingdom);
            next.regencies.remove(kingdom);
            next.elections.values().removeIf(e -> kingdom.equals(e.kingdom()));
            next.actingRegents.remove(kingdom);
            next.interregnumStage.remove(kingdom);
            next.vacancySince.remove(kingdom);
            for (OfficeOffer offer : List.copyOf(next.officeOffers.values())) {
                if (offer.open() && kingdom.equals(offer.kingdom())) {
                    next.officeOffers.put(offer.id(), withOfferStatus(offer, OfferStatus.INVALIDATED, next.revision));
                }
            }
            UUID actor = operatorId == null ? new UUID(0, 0) : operatorId;
            long now = now();
            UUID eventId = UUID.randomUUID();
            Notice notice = new Notice(eventId, kingdom, Action.REMOVE_OFFICE, actor, kingdom, now);
            append(next, notice, new PoliticalFact(eventId, eventId, next.revision, now, kingdom,
                    PoliticalFact.Type.OFFICE_REMOVED, actor, kingdom, Set.of(kingdom), Set.of(actor),
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                    summary(PoliticalFact.Type.OFFICE_REMOVED)));
            if (!data.commitDurably(server, next)) {
                return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            publish(notice);
            return new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.decision", "Political decision recorded."), kingdom);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : Keyed.text(failure), "");
        }
    }

    /** Operator administrative mutation: assign or replace a kingdom's leader directly (bypasses offers, elections, and Capitals blocks). */
    public Result adminSetLeader(UUID operatorId, String kingdom, Person leader) {
        thread();
        try {
            check(data.writable(), data.diagnostic());
            check(leader != null && leader.id() != null, "politics.mcakingdoms.refusal.person_required");
            PoliticalSavedData.Records next = data.transaction();
            Government g = next.governments.get(kingdom);
            check(g != null, "politics.mcakingdoms.refusal.no_government");
            Definition leaderDef = definitions.get(LEADER, "office");
            next.revision++;
            long now = now();
            UUID actor = operatorId == null ? new UUID(0, 0) : operatorId;
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            offices.put(LEADER, new Office(LEADER, leaderDef, leader, null, actor, now));
            recordNonMcaNpcIfLoaded(next, leader);
            next.governments.put(kingdom, government(g, g.capital(), offices, g.mandates(), null, next.revision));
            deactivateRegency(next, kingdom);
            next.electedMandates.remove(kingdom);
            next.actingRegents.remove(kingdom);
            next.interregnumStage.remove(kingdom);
            next.vacancySince.remove(kingdom);
            bumpSeatGeneration(next, kingdom, LEADER);
            invalidateSeatOffers(next, kingdom, LEADER, null);
            UUID eventId = UUID.randomUUID();
            Notice notice = new Notice(eventId, kingdom, Action.APPOINT, actor, LEADER, now);
            append(next, notice, new PoliticalFact(eventId, eventId, next.revision, now, kingdom,
                    PoliticalFact.Type.OFFICE_APPOINTED, actor, LEADER, Set.of(kingdom), uniqueIds(actor, leader.id()),
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                    summary(PoliticalFact.Type.OFFICE_APPOINTED)));
            if (!data.commitDurably(server, next)) {
                return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            publish(notice);
            return new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.decision", "Political decision recorded."), LEADER);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : Keyed.text(failure), "");
        }
    }

    /** Operator administrative mutation: vacate a kingdom's leader seat (places government in INTERREGNUM). */
    public Result adminRemoveLeader(UUID operatorId, String kingdom) {
        thread();
        try {
            check(data.writable(), data.diagnostic());
            PoliticalSavedData.Records next = data.transaction();
            Government g = next.governments.get(kingdom);
            check(g != null, "politics.mcakingdoms.refusal.no_government");
            next.revision++;
            long now = now();
            UUID actor = operatorId == null ? new UUID(0, 0) : operatorId;
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            offices.remove(LEADER);
            next.governments.put(kingdom, government(g, g.capital(), offices, Map.of(), g.successor(), next.revision));
            next.electedMandates.remove(kingdom);
            bumpSeatGeneration(next, kingdom, LEADER);
            invalidateSeatOffers(next, kingdom, LEADER, null);
            UUID eventId = UUID.randomUUID();
            Notice notice = new Notice(eventId, kingdom, Action.REMOVE_OFFICE, actor, LEADER, now);
            append(next, notice, new PoliticalFact(eventId, eventId, next.revision, now, kingdom,
                    PoliticalFact.Type.OFFICE_REMOVED, actor, LEADER, Set.of(kingdom), Set.of(actor),
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                    summary(PoliticalFact.Type.OFFICE_REMOVED)));
            if (!data.commitDurably(server, next)) {
                return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            publish(notice);
            return new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.decision", "Political decision recorded."), LEADER);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : Keyed.text(failure), "");
        }
    }

    /** Operator administrative mutation: assign any political office (kingdom-wide or settlement-scoped) directly. */
    public Result adminAssignOffice(UUID operatorId, String kingdom, String officeDefId, UUID scope, Person holder) {
        thread();
        try {
            check(data.writable(), data.diagnostic());
            check(holder != null && holder.id() != null, "politics.mcakingdoms.refusal.person_required");
            if (LEADER.equals(officeDefId)) {
                check(scope == null, "politics.mcakingdoms.refusal.leadership_kingdom_wide");
                return adminSetLeader(operatorId, kingdom, holder);
            }
            PoliticalSavedData.Records next = data.transaction();
            Government g = next.governments.get(kingdom);
            check(g != null, "politics.mcakingdoms.refusal.no_government");
            Definition officeDef = definitions.get(officeDefId, "office");
            UUID canonicalScope = scope == null ? null : settlement(kingdoms.resolveSettlementId(scope).toString(), kingdom).id();
            check(!GovernmentActionPolicy.isLocalOnlyOffice(officeDefId) || canonicalScope != null,
                    "politics.mcakingdoms.refusal.local_office_requires_scope");
            next.revision++;
            long now = now();
            UUID actor = operatorId == null ? new UUID(0, 0) : operatorId;
            String key = officeKey(officeDefId, canonicalScope);
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            String existingKey = findCanonicalOfficeKey(kingdoms, g, officeDefId, canonicalScope);
            offices.remove(existingKey);
            offices.put(key, new Office(officeDefId, officeDef, holder, canonicalScope, actor, now));
            recordNonMcaNpcIfLoaded(next, holder);
            // If constitution didn't list this office yet, add it so admin assignment stays consistent with the charter.
            Definition constitution = g.constitution();
            if (!constitution.offices().contains(officeDefId)) {
                List<String> updatedOffices = new ArrayList<>(constitution.offices());
                updatedOffices.add(officeDefId);
                constitution = new Definition(constitution.schema(), constitution.kind(), constitution.title(), updatedOffices,
                        constitution.permissions(), constitution.requires(), constitution.buildingTypes(),
                        constitution.durationTicks(), constitution.maxOffices(), constitution.independentApproval(),
                        constitution.commissionPool(), constitution.clauses());
            }
            next.governments.put(kingdom, new Government(g.kingdom(), g.capital(), g.profileId(), constitution,
                    offices.containsKey(LEADER) ? State.ACTIVE : State.INTERREGNUM, offices, g.mandates(), g.successor(), next.revision));
            bumpSeatGeneration(next, kingdom, key);
            invalidateSeatOffers(next, kingdom, existingKey, null);
            invalidateSeatOffers(next, kingdom, key, null);
            UUID eventId = UUID.randomUUID();
            Notice notice = new Notice(eventId, kingdom, Action.APPOINT, actor, key, now);
            append(next, notice, new PoliticalFact(eventId, eventId, next.revision, now, kingdom,
                    PoliticalFact.Type.OFFICE_APPOINTED, actor, key, Set.of(kingdom), uniqueIds(actor, holder.id()),
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                    summary(PoliticalFact.Type.OFFICE_APPOINTED)));
            if (!data.commitDurably(server, next)) {
                return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            publish(notice);
            return new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.decision", "Political decision recorded."), key);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : Keyed.text(failure), "");
        }
    }

    /** Operator administrative mutation: vacate any political office directly. */
    public Result adminRemoveOffice(UUID operatorId, String kingdom, String officeDefId, UUID scope) {
        thread();
        try {
            check(data.writable(), data.diagnostic());
            if (LEADER.equals(officeDefId) && scope == null) {
                return adminRemoveLeader(operatorId, kingdom);
            }
            PoliticalSavedData.Records next = data.transaction();
            Government g = next.governments.get(kingdom);
            check(g != null, "politics.mcakingdoms.refusal.no_government");
            UUID canonicalScope = scope == null ? null : kingdoms.resolveSettlementId(scope);
            String key = findCanonicalOfficeKey(kingdoms, g, officeDefId, canonicalScope);
            check(g.offices().containsKey(key), "politics.mcakingdoms.refusal.office_vacant");
            next.revision++;
            long now = now();
            UUID actor = operatorId == null ? new UUID(0, 0) : operatorId;
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            offices.remove(key);
            next.governments.put(kingdom, government(g, g.capital(), offices, g.mandates(), g.successor(), next.revision));
            bumpSeatGeneration(next, kingdom, key);
            invalidateSeatOffers(next, kingdom, key, null);
            UUID eventId = UUID.randomUUID();
            Notice notice = new Notice(eventId, kingdom, Action.REMOVE_OFFICE, actor, key, now);
            append(next, notice, new PoliticalFact(eventId, eventId, next.revision, now, kingdom,
                    PoliticalFact.Type.OFFICE_REMOVED, actor, key, Set.of(kingdom), Set.of(actor),
                    PoliticalFact.Visibility.PUBLIC, PoliticalFact.Correction.CURRENT, null,
                    summary(PoliticalFact.Type.OFFICE_REMOVED)));
            if (!data.commitDurably(server, next)) {
                return new Result(false, revision(), "politics.mcakingdoms.refusal.save_failed", "");
            }
            publish(notice);
            return new Result(true, next.revision, Keyed.text("politics.mcakingdoms.result.decision", "Political decision recorded."), key);
        } catch (IllegalArgumentException | IllegalStateException failure) {
            return new Result(false, revision(), failure.getMessage() == null ? "politics.mcakingdoms.refusal.action_rejected" : Keyed.text(failure), "");
        }
    }

    /** Clears local offices/recognitions anchored at {@code settlementId} and re-seats capital if needed before forced transfer. */
    public void adminPrepareSettlementTransfer(UUID operatorId, UUID settlementId, String targetKingdom) {
        thread();
        if (!data.writable()) return;
        UUID canonical = kingdoms.resolveSettlementId(settlementId);
        PoliticalSavedData.Records next = null;
        for (Government g : List.copyOf(data.records().governments.values())) {
            boolean changed = false;
            UUID capital = g.capital();
            if (kingdoms.resolveSettlementId(capital).equals(canonical) && !g.kingdom().equals(targetKingdom)) {
                Optional<SettlementView> fallback = kingdoms.getSettlements(new ResourceLocation(g.kingdom())).stream()
                        .filter(s -> !kingdoms.resolveSettlementId(s.id()).equals(canonical))
                        .findFirst();
                if (fallback.isPresent()) {
                    capital = fallback.get().id();
                    changed = true;
                } else {
                    // No settlements remain in the old kingdom: dissolve its government cleanly so transfer succeeds.
                    if (next == null) { next = data.transaction(); next.revision++; }
                    next.governments.remove(g.kingdom());
                    next.transitionRules.remove(g.kingdom());
                    next.electedMandates.remove(g.kingdom());
                    next.regencies.remove(g.kingdom());
                    next.elections.values().removeIf(e -> g.kingdom().equals(e.kingdom()));
                    next.actingRegents.remove(g.kingdom());
                    next.interregnumStage.remove(g.kingdom());
                    next.vacancySince.remove(g.kingdom());
                    for (Office o : g.offices().values()) {
                        bumpSeatGeneration(next, g.kingdom(), officeKey(o.definitionId(), o.settlement()));
                    }
                    for (OfficeOffer offer : List.copyOf(next.officeOffers.values())) {
                        if (offer.open() && g.kingdom().equals(offer.kingdom())) {
                            next.officeOffers.put(offer.id(), withOfferStatus(offer, OfferStatus.INVALIDATED, next.revision));
                        }
                    }
                    continue;
                }
            }
            Map<String, Office> offices = new LinkedHashMap<>(g.offices());
            List<String> removedKeys = new ArrayList<>();
            offices.entrySet().removeIf(e -> {
                if (e.getValue().settlement() != null && kingdoms.resolveSettlementId(e.getValue().settlement()).equals(canonical)) {
                    removedKeys.add(e.getKey());
                    return true;
                }
                return false;
            });
            boolean removedLocal = !removedKeys.isEmpty();
            boolean invalidatedScopedOffers = false;
            for (OfficeOffer offer : data.records().officeOffers.values()) {
                if (offer.open() && g.kingdom().equals(offer.kingdom()) && offer.settlement() != null
                        && kingdoms.resolveSettlementId(offer.settlement()).equals(canonical)) {
                    invalidatedScopedOffers = true;
                    break;
                }
            }
            if (changed || removedLocal || invalidatedScopedOffers) {
                if (next == null) { next = data.transaction(); next.revision++; }
                for (String rk : removedKeys) {
                    bumpSeatGeneration(next, g.kingdom(), rk);
                    invalidateSeatOffers(next, g.kingdom(), rk, null);
                }
                for (OfficeOffer offer : List.copyOf(next.officeOffers.values())) {
                    if (offer.open() && g.kingdom().equals(offer.kingdom()) && offer.settlement() != null
                            && kingdoms.resolveSettlementId(offer.settlement()).equals(canonical)) {
                        next.officeOffers.put(offer.id(), withOfferStatus(offer, OfferStatus.INVALIDATED, next.revision));
                    }
                }
                Government live = next.governments.get(g.kingdom());
                if (live != null && (changed || removedLocal)) {
                    next.governments.put(g.kingdom(), government(live, capital, offices, live.mandates(), live.successor(), next.revision));
                }
            }
        }
        for (Recognition r : List.copyOf(data.records().recognitions.values())) {
            if (r.active() && kingdoms.resolveSettlementId(r.building().settlement()).equals(canonical)) {
                if (next == null) { next = data.transaction(); next.revision++; }
                next.recognitions.put(r.id(), new Recognition(r.id(), r.kingdom(), r.definitionId(), r.terms(),
                        r.building(), operatorId == null ? new UUID(0, 0) : operatorId, false, next.revision));
            }
        }
        if (next != null) {
            data.commitDurably(server, next);
        }
    }

    /** Restores a pre-mutation {@link Government} snapshot captured before an operator transfer/claim rollback. */
    public boolean adminRestoreGovernmentSnapshot(UUID operatorId, String kingdom, String governmentJson) {
        thread();
        if (!data.writable() || kingdom == null || kingdom.isBlank()) return false;
        PoliticalSavedData.Records next = data.transaction();
        next.revision++;
        if (governmentJson == null || governmentJson.isBlank()) {
            next.governments.remove(kingdom);
        } else {
            Government snap = PoliticalSavedData.JSON.fromJson(governmentJson, Government.class);
            if (snap == null || !kingdom.equals(snap.kingdom())) return false;
            next.governments.put(kingdom, new Government(snap.kingdom(), snap.capital(), snap.profileId(),
                    snap.constitution(), snap.state(), snap.offices(), snap.mandates(), snap.successor(), next.revision));
        }
        return data.commitDurably(server, next);
    }

    /** Diagnostics for {@code /kingdoms admin conflicts}: stale capitals, dead/mismatched leaders, or broken seats. */
    public List<String> adminCollectConflicts() {
        thread();
        List<String> out = new ArrayList<>();
        if (!data.writable()) {
            out.add("Politics store read-only: " + data.diagnostic());
            return out;
        }
        for (Government g : data.records().governments.values()) {
            UUID cap = kingdoms.resolveSettlementId(g.capital());
            var seatOpt = kingdoms.getSettlement(cap);
            if (seatOpt.isEmpty()) {
                out.add("Government " + g.kingdom() + " references missing capital settlement " + g.capital());
            } else if (!g.kingdom().equals(seatOpt.get().kingdomId().toString())) {
                out.add("Government " + g.kingdom() + " capital " + seatOpt.get().displayName() + " belongs to " + seatOpt.get().kingdomId());
            }
            Office leader = g.offices().get(LEADER);
            var capCrown = activeCapitalsCrown(g.kingdom());
            if (capCrown.isPresent()) {
                UUID capSov = capCrown.get().effectiveSovereignId();
                boolean capIsPlayer = capCrown.get().effectivePlayerSovereign(server);
                boolean mismatch = capSov == null ? leader != null
                        : (leader == null || !capSov.equals(leader.holder().id())
                        || (leader.holder().kind() == Kind.PLAYER) != capIsPlayer);
                if (mismatch) {
                    out.add("Government " + g.kingdom() + " leader (" + (leader == null ? "vacant" : personLabel(leader.holder()))
                            + ") disagrees with MCA Capitals sovereign (" + (capSov == null ? "vacant" : capCrown.get().sovereignName(server)) + ")");
                }
            } else if (leader != null && leader.holder().kind() == Kind.NPC && isDeadOrGhostNpcLeader(leader.holder().id(), data.records())) {
                out.add("Government " + g.kingdom() + " leader is deceased/nonexistent NPC " + personLabel(leader.holder()));
            }
        }
        return out;
    }
}
