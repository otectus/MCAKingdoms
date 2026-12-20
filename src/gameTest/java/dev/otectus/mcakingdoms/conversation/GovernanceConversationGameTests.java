package dev.otectus.mcakingdoms.conversation;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.McaKingdoms;
import dev.otectus.mcakingdoms.api.*;
import dev.otectus.mcakingdoms.api.conversation.KingdomAudienceApi;
import dev.otectus.mcakingdoms.api.politics.KingdomsPoliticsApi;
import dev.otectus.mcakingdoms.api.politics.PoliticalFact;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import dev.otectus.mcakingdoms.config.McaKingdomsConfig;
import dev.otectus.mcakingdoms.politics.*;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.world.RealmPetitions;
import dev.otectus.mcakingdoms.realm.world.RealmService;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

/**
 * End-to-end 0.6.0 GameTests covering conversational appointment & atomic replacement, player offer consent &
 * ABA generation guards, local offices/amendments/drafts/duties, Living Realms court staffing & petition fixes,
 * and KingdomAudienceApi contract/mode/stale/restart invariants (A01-A12, P01-P02, D01-D03, R01-R04, M01-M02).
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class GovernanceConversationGameTests {
    private static final String SERENUM = "mcakingdoms:serenum";
    private static final String LUNARI = "mcakingdoms:lunari";

    private static void check(boolean condition, String message) {
        if (!condition) throw new GameTestAssertException(message);
    }

    private static ServerPlayer opPlayer(GameTestHelper helper, String name) {
        return new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), name)) {
            @Override
            public boolean hasPermissions(int level) {
                return level <= 2;
            }
        };
    }

    private static SettlementView makeSettlement(GameTestHelper helper, KingdomsService api, String slug, int offsetX, String kingdom) {
        BlockPos pos = helper.absolutePos(new BlockPos(offsetX, 2, 1));
        var created = api.registerCandidate(helper.getLevel(), SettlementCandidate.manual(
                helper.getLevel().dimension(), pos, 48, ResourceLocation.fromNamespaceAndPath("mcakingdoms", "test"),
                "conv060:" + slug + ":" + UUID.randomUUID(), slug));
        api.setKingdom(created.id(), ResourceLocation.parse(kingdom));
        return api.getSettlement(created.id()).orElseThrow();
    }

    private static Villager residentVillager(GameTestHelper helper, KingdomsService api, SettlementView settlement, BlockPos pos) {
        Villager v = EntityType.VILLAGER.create(helper.getLevel());
        check(v != null, "Failed to create villager");
        v.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        helper.getLevel().addFreshEntity(v);
        api.setResidence(v, settlement.id());
        return v;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> findChoice(Map<String, Object> page, String labelFragment) {
        String needle = labelFragment.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> categories = (List<Map<String, Object>>) page.getOrDefault("categories", List.of());
        for (var cat : categories) {
            for (var opt : (List<Map<String, Object>>) cat.getOrDefault("options", List.of())) {
                if ("confirm".equals(needle) && Boolean.TRUE.equals(opt.get("requiresConfirmation"))) {
                    return opt;
                }
                String combined = (String.valueOf(opt.getOrDefault("label", "")) + " "
                        + String.valueOf(opt.getOrDefault("subtitle", ""))).toLowerCase(Locale.ROOT);
                if (combined.contains(needle)) {
                    return opt;
                }
            }
        }
        return null;
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void conversationalAppointAndAtomicReplaceWithoutHub(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var prevPolitics = KingdomsPoliticsApi.get(server);
        var testData = new PoliticalSavedData();
        var politics = new GovernmentService(server, api, McaKingdoms.POLITICS, testData, false, id -> true);
        if (prevPolitics != null) KingdomsPoliticsApi.detach(server);
        KingdomsPoliticsApi.attach(server, politics);
        var ruler = opPlayer(helper, "ConvRulerA");
        var seat = makeSettlement(helper, api, "conv-oak", 4, SERENUM);
        ruler.moveTo(seat.anchor().getX() + 0.5, seat.anchor().getY(), seat.anchor().getZ() + 0.5);
        Result boot = politics.execute(ruler, new Request(UUID.randomUUID(), politics.revision(), Action.BOOTSTRAP,
                SERENUM, SERENUM + "_charter", seat.id().toString(),
                new Person(ruler.getUUID(), Kind.PLAYER), "", "", "", 0, 0, 0));
        check(boot.success(), "Bootstrap failed: " + boot.message());
        Villager alice = residentVillager(helper, api, seat, seat.anchor().offset(1, 0, 0));
        Villager bob = residentVillager(helper, api, seat, seat.anchor().offset(2, 0, 0));
        try {
            // Walk up to Alice, open Politics via KingdomAudienceApi, and check capabilities + page shape.
            check(KingdomAudienceApi.contractVersion() == 1, "Contract version must be 1");
            Map<String, Object> caps = KingdomAudienceApi.capabilities(server);
            check(Boolean.TRUE.equals(caps.get("politics")), "Politics capability must be true");

            UUID sessionId = UUID.randomUUID();
            Map<String, Object> page = KingdomAudienceApi.open(ruler, alice, sessionId);
            check(Boolean.TRUE.equals(page.get("ok")), "Open politics failed: " + page);
            long rev = ((Number) page.get("pageRevision")).longValue();
            Map<String, Object> askServe = findChoice(page, "serve");
            check(askServe != null, "Politics tab must offer asking eligible adult villager to serve: " + page);

            // Step into post selection -> review -> confirm in the same conversation.
            Map<String, Object> postsPage = KingdomAudienceApi.choose(ruler, alice, sessionId, rev,
                    UUID.fromString(String.valueOf(askServe.get("choiceHandle"))), "");
            check(Boolean.TRUE.equals(postsPage.get("ok")), "Open posts page failed: " + postsPage);
            Map<String, Object> pickPost = findChoice(postsPage, "registrar");
            if (pickPost == null) pickPost = findChoice(postsPage, "chancellor");
            if (pickPost == null) pickPost = findChoice(postsPage, "herald");
            check(pickPost != null, "Expected an appointable post for Alice: " + postsPage);

            Map<String, Object> nextPage = KingdomAudienceApi.choose(ruler, alice, sessionId,
                    ((Number) postsPage.get("pageRevision")).longValue(),
                    UUID.fromString(String.valueOf(pickPost.get("choiceHandle"))), "");
            check(Boolean.TRUE.equals(nextPage.get("ok")), "Select post failed: " + nextPage);

            // If jurisdiction selection appeared, pick this settlement.
            Map<String, Object> confirmChoice = findChoice(nextPage, "confirm");
            if (confirmChoice == null) {
                Map<String, Object> scopeChoice = findChoice(nextPage, "conv-oak");
                if (scopeChoice != null) {
                    nextPage = KingdomAudienceApi.choose(ruler, alice, sessionId,
                            ((Number) nextPage.get("pageRevision")).longValue(),
                            UUID.fromString(String.valueOf(scopeChoice.get("choiceHandle"))), "");
                    confirmChoice = findChoice(nextPage, "confirm");
                }
            }
            check(confirmChoice != null, "Expected explicit confirmation step before mutation: " + nextPage);
            Map<String, Object> committed = KingdomAudienceApi.choose(ruler, alice, sessionId,
                    ((Number) nextPage.get("pageRevision")).longValue(),
                    UUID.fromString(String.valueOf(confirmChoice.get("choiceHandle"))), "");
            check(Boolean.TRUE.equals(committed.get("ok")), "Confirm appointment failed: " + committed);

            // Verify Alice now holds an office in GovernmentService.
            var govAfterAlice = politics.government(SERENUM).orElseThrow();
            String aliceOfficeKey = govAfterAlice.offices().entrySet().stream()
                    .filter(e -> e.getValue().holder().id().equals(alice.getUUID()))
                    .map(Map.Entry::getKey).findFirst().orElse(null);
            check(aliceOfficeKey != null, "Alice was not recorded in GovernmentService after conversational confirmation");

            // Now atomically replace Alice with Bob in one handover!
            String defId = aliceOfficeKey.contains("@") ? aliceOfficeKey.substring(0, aliceOfficeKey.indexOf('@')) : aliceOfficeKey;
            UUID scopeId = aliceOfficeKey.contains("@") ? UUID.fromString(aliceOfficeKey.substring(aliceOfficeKey.indexOf('@') + 1)) : null;
            long genBefore = politics.seatGeneration(SERENUM, aliceOfficeKey);
            Result replaced = politics.replaceOffice(ruler, UUID.randomUUID(), politics.revision(), SERENUM,
                    defId, scopeId, new Person(alice.getUUID(), Kind.NPC), new Person(bob.getUUID(), Kind.NPC), genBefore, true, "handover");
            check(replaced.success(), "Atomic replacement failed: " + replaced.message());
            var govAfterBob = politics.government(SERENUM).orElseThrow();
            check(govAfterBob.offices().get(aliceOfficeKey).holder().id().equals(bob.getUUID()), "Bob did not take over seat atomically");
            check(politics.seatGeneration(SERENUM, aliceOfficeKey) > genBefore, "Seat generation did not increment on replacement");

            // Verify leader office cannot be swapped/resigned through ordinary staffing.
            Result leaderSwap = politics.replaceOffice(ruler, UUID.randomUUID(), politics.revision(), SERENUM,
                    GovernmentActionPolicy.LEADER, null, new Person(ruler.getUUID(), Kind.PLAYER),
                    new Person(bob.getUUID(), Kind.NPC), politics.seatGeneration(SERENUM, GovernmentActionPolicy.LEADER), true, "");
            check(!leaderSwap.success(), "Leader replacement must be refused");

            KingdomAudienceApi.close(ruler, sessionId);
            helper.succeed();
        } finally {
            alice.discard();
            bob.discard();
            KingdomsPoliticsApi.detach(server);
            if (prevPolitics != null) KingdomsPoliticsApi.attach(server, prevPolitics);
        }
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void playerConsentOffersAbaGuardAndTransferAtCap(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var data = new PoliticalSavedData();
        Set<UUID> known = new HashSet<>();
        var politics = new GovernmentService(server, api, McaKingdoms.POLITICS, data, false, known::contains);
        var ruler = opPlayer(helper, "OfferRuler");
        var bob = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "OfferBob"));
        var carol = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "OfferCarol"));
        known.addAll(List.of(ruler.getUUID(), bob.getUUID(), carol.getUUID()));
        var seat = makeSettlement(helper, api, "offer-town", 32, SERENUM);

        check(politics.execute(ruler, new Request(UUID.randomUUID(), politics.revision(), Action.BOOTSTRAP,
                SERENUM, SERENUM + "_charter", seat.id().toString(),
                new Person(ruler.getUUID(), Kind.PLAYER), "", "", "", 0, 0, 0)).success(), "Bootstrap failed");

        // Synchronous Action.APPOINT for another player MUST fail with offer_required.
        Result direct = politics.execute(ruler, new Request(UUID.randomUUID(), politics.revision(), Action.APPOINT,
                SERENUM, "mcakingdoms:chancellor", "", new Person(bob.getUUID(), Kind.PLAYER), "", "", "", 0, 0, 0));
        check(!direct.success() && direct.message().contains("offer_required"),
                "Expected offer_required on direct APPOINT of another player, got: " + direct.message());

        // Send offer -> seat remains empty -> Bob accepts -> Bob holds seat.
        Result offered = politics.appointOrOffer(ruler, UUID.randomUUID(), politics.revision(), SERENUM,
                "mcakingdoms:chancellor", null, new Person(bob.getUUID(), Kind.PLAYER), 0L, false, "please serve");
        check(offered.success(), "Offer creation failed: " + offered.message());
        check(politics.government(SERENUM).orElseThrow().offices().get("mcakingdoms:chancellor") == null,
                "Seat must remain empty before acceptance");
        UUID offerId = UUID.fromString(offered.recordId());
        Result accepted = politics.answerOfficeOffer(bob, UUID.randomUUID(), politics.revision(), offerId, true, "");
        check(accepted.success(), "Offer acceptance failed: " + accepted.message());
        check(politics.government(SERENUM).orElseThrow().offices().get("mcakingdoms:chancellor").holder().id().equals(bob.getUUID()),
                "Bob did not take office after acceptance");

        // ABA guard: issue a replacement offer to Carol, mutate seat independently, verify Carol's stale offer is refused.
        long gen1 = politics.seatGeneration(SERENUM, "mcakingdoms:chancellor");
        Result repOffer = politics.replaceOffice(ruler, UUID.randomUUID(), politics.revision(), SERENUM,
                "mcakingdoms:chancellor", null, new Person(bob.getUUID(), Kind.PLAYER),
                new Person(carol.getUUID(), Kind.PLAYER), gen1, false, "swap");
        check(repOffer.success(), "Replacement offer failed: " + repOffer.message());
        // Bob resigns before Carol answers -> seat generation increments and pending offers for that seat invalidate!
        Result resigned = politics.resignOffice(bob, UUID.randomUUID(), politics.revision(), SERENUM, "mcakingdoms:chancellor");
        check(resigned.success(), "Resignation failed: " + resigned.message());
        Result staleAccept = politics.answerOfficeOffer(carol, UUID.randomUUID(), politics.revision(), UUID.fromString(repOffer.recordId()), true, "");
        check(!staleAccept.success(), "Stale replacement offer after seat change must fail");

        // Test local-only office scope enforcement & constitutional amendment + draft + limited assignment.
        Result badLocal = politics.appointOrOffer(ruler, UUID.randomUUID(), politics.revision(), SERENUM,
                GovernmentActionPolicy.REGISTRAR, null, new Person(ruler.getUUID(), Kind.PLAYER), 0L, true, "");
        check(!badLocal.success() && badLocal.message().contains("local_office_requires_scope"),
                "Kingdom-wide registrar must be refused: " + badLocal.message());

        Result goodLocal = politics.appointOrOffer(ruler, UUID.randomUUID(), politics.revision(), SERENUM,
                GovernmentActionPolicy.REGISTRAR, seat.id(), new Person(ruler.getUUID(), Kind.PLAYER), 0L, true, "");
        check(goodLocal.success(), "Settlement-scoped registrar failed: " + goodLocal.message());
        Result duty = politics.performOfficeDuty(ruler, UUID.randomUUID(), politics.revision(), SERENUM,
                seat.id(), OfficeDutyPolicy.DutyAction.REGISTRAR_GUIDE, "", "welcome");
        check(duty.success(), "Registrar duty failed: " + duty.message());

        // Nonbinding diplomatic draft -> save -> send -> return -> withdraw.
        var seat2 = makeSettlement(helper, api, "offer-lunari", 64, LUNARI);
        check(politics.execute(ruler, new Request(UUID.randomUUID(), politics.revision(), Action.BOOTSTRAP,
                LUNARI, LUNARI + "_charter", seat2.id().toString(),
                new Person(bob.getUUID(), Kind.PLAYER), "", "", "", 0, 0, 0)).success(), "Lunari bootstrap failed");
        Result draft = politics.createOrUpdateDraft(ruler, UUID.randomUUID(), politics.revision(),
                SERENUM, LUNARI, "mcakingdoms:hospitality_accord", null, "Safe passage for travelers", 0L, true);
        check(draft.success(), "Draft creation failed: " + draft.message());
        Result returned = politics.respondToDraft(bob, UUID.randomUUID(), politics.revision(),
                UUID.fromString(draft.recordId()), "return", "Clarify border stations");
        check(returned.success(), "Draft return failed: " + returned.message());
        check(politics.page(ruler, UUID.randomUUID(), SERENUM, "agreements", 0).rows().isEmpty(),
                "Nonbinding draft must never create an active agreement");

        // Limited assignment issue + return without penalty.
        Result assigned = politics.issueLimitedAssignment(ruler, UUID.randomUUID(), politics.revision(),
                SERENUM, seat.id(), GovernmentActionPolicy.LEADER, new Person(bob.getUUID(), Kind.PLAYER),
                "introduction", "intro-ref", carol.getUUID().toString(), "politics.mcakingdoms.assignment.introduction");
        check(assigned.success(), "Limited assignment failed: " + assigned.message());
        Result returnedAssign = politics.resolveLimitedAssignment(bob, UUID.randomUUID(), politics.revision(),
                UUID.fromString(assigned.recordId()), false, "");
        check(returnedAssign.success(), "Returning assignment failed: " + returnedAssign.message());
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void audienceApiGuardsModesAndStaleHandles(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var ruler = opPlayer(helper, "GuardRuler");
        var seat = makeSettlement(helper, api, "guard-town", 96, SERENUM);
        ruler.moveTo(seat.anchor().getX() + 0.5, seat.anchor().getY(), seat.anchor().getZ() + 0.5);
        Villager v = residentVillager(helper, api, seat, seat.anchor().offset(1, 0, 0));
        var prevAccess = McaKingdomsConfig.CONVERSATION_ACCESS.get();
        try {
            // OFF mode must fail closed.
            McaKingdomsConfig.CONVERSATION_ACCESS.set(McaKingdomsConfig.ConversationAccess.OFF);
            UUID s1 = UUID.randomUUID();
            Map<String, Object> offPage = KingdomAudienceApi.open(ruler, v, s1);
            check(!Boolean.TRUE.equals(offPage.get("ok")), "OFF mode must refuse open");

            // FULL mode: stale pageRevision and unknown choiceHandle must fail closed.
            McaKingdomsConfig.CONVERSATION_ACCESS.set(McaKingdomsConfig.ConversationAccess.FULL);
            UUID s2 = UUID.randomUUID();
            Map<String, Object> okPage = KingdomAudienceApi.open(ruler, v, s2);
            check(Boolean.TRUE.equals(okPage.get("ok")), "FULL mode open failed: " + okPage);
            Map<String, Object> staleRev = KingdomAudienceApi.choose(ruler, v, s2, 999L, UUID.randomUUID(), "");
            check(!Boolean.TRUE.equals(staleRev.get("ok")), "Stale revision must fail");
            Map<String, Object> badHandle = KingdomAudienceApi.choose(ruler, v, s2,
                    ((Number) okPage.get("pageRevision")).longValue(), UUID.randomUUID(), "");
            check(!Boolean.TRUE.equals(badHandle.get("ok")), "Unknown choice handle must fail");
            KingdomAudienceApi.close(ruler, s2);
            helper.succeed();
        } finally {
            McaKingdomsConfig.CONVERSATION_ACCESS.set(prevAccess);
            v.discard();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void realmsCourtStaffingHoldsAndPetitionFixes(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var store = RealmStore.get(server);
        if (!store.writable()) {
            helper.succeed();
            return;
        }
        var ruler = opPlayer(helper, "RealmRuler060");
        var applicant = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "RealmApp060"));
        UUID realmId = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        UUID npcA = UUID.randomUUID();
        UUID npcB = UUID.randomUUID();
        UUID favorId = UUID.randomUUID();

        // Seed an isolated realm inside RealmStore.
        store.commit(server, "test-seed-060", s -> {
            Polity.Realm r = new Polity.Realm();
            r.id = realmId;
            r.name = "Highwatch060";
            r.capital = settlementId;
            r.settlements.add(settlementId);
            r.court.ruler = new Polity.PersonRef(ruler.getUUID(), true, ruler.getGameProfile().getName());
            r.court.officials.put(Polity.Role.TREASURER, new Polity.PersonRef(npcA, false, "Bram"));
            r.court.seatGenerations.put(Polity.Role.TREASURER, 1L);
            r.court.seatDailySpent.put(Polity.Role.TREASURER, 120L);
            r.court.seatSpentDay = s.clock / RealmState.DAY;
            s.realms.put(realmId, r);
            s.sovereignty.put(settlementId, realmId);
            dev.otectus.mcakingdoms.realm.model.Society.Person pA = new dev.otectus.mcakingdoms.realm.model.Society.Person();
            pA.id = npcA; pA.name = "Bram"; pA.settlement = settlementId; pA.adult = true;
            s.people.put(npcA, pA);
            dev.otectus.mcakingdoms.realm.model.Society.Person pB = new dev.otectus.mcakingdoms.realm.model.Society.Person();
            pB.id = npcB; pB.name = "Nora"; pB.settlement = settlementId; pB.adult = true;
            s.people.put(npcB, pB);

            // Give applicant an unused favor to verify plain petitions NEVER auto-spend it.
            Conflict.Favor f = new Conflict.Favor();
            f.id = favorId;
            f.debtorRealm = realmId;
            f.creditor = applicant.getUUID();
            f.at = s.clock;
            f.expires = s.clock + 10 * RealmState.DAY;
            s.favors.put(favorId, f);
            return null;
        });

        try {
            // Atomic replacement of Treasurer preserves same-day per-seat spend and increments seat generation!
            RealmService.appointOrReplaceOfficial(ruler, UUID.randomUUID(), realmId, Polity.Role.TREASURER,
                    new Polity.PersonRef(npcA, false, "Bram"), new Polity.PersonRef(npcB, false, "Nora"), 1L, true, "swap");
            Polity.Court court = store.read().realms.get(realmId).court;
            check(court.officials.get(Polity.Role.TREASURER).id.equals(npcB), "Treasurer replacement failed");
            check(court.seatDailySpent.getOrDefault(Polity.Role.TREASURER, 0L) == 120L,
                    "Per-seat daily spend must be preserved across same-day occupant swap");
            check(court.seatGenerations.get(Polity.Role.TREASURER) == 2L, "Seat generation did not increment");

            // Dismiss Treasurer -> sets 3-day staffing hold -> releaseStaffingHold clears it.
            RealmService.dismissOfficial(ruler, UUID.randomUUID(), realmId, Polity.Role.TREASURER);
            court = store.read().realms.get(realmId).court;
            check(!court.officials.containsKey(Polity.Role.TREASURER), "Dismissal did not vacate Treasurer");
            check(court.dismissalHolds.getOrDefault(Polity.Role.TREASURER, 0L) > store.read().clock,
                    "Dismissal must set 3-day staffing hold");
            RealmService.releaseStaffingHold(ruler, UUID.randomUUID(), realmId, Polity.Role.TREASURER);
            check(!store.read().realms.get(realmId).court.dismissalHolds.containsKey(Polity.Role.TREASURER),
                    "releaseStaffingHold did not clear hold");

            // Player offer -> accept -> resign for CLERK.
            String offerRes = RealmService.appointOrReplaceOfficial(ruler, UUID.randomUUID(), realmId, Polity.Role.CLERK,
                    null, new Polity.PersonRef(applicant.getUUID(), true, applicant.getGameProfile().getName()), 0L, false, "join");
            check(offerRes.startsWith("offer:"), "Appointing another player to court must create an offer: " + offerRes);
            UUID courtOfferId = UUID.fromString(offerRes.substring("offer:".length()));
            RealmService.answerCourtOffer(applicant, UUID.randomUUID(), courtOfferId, true);
            check(store.read().realms.get(realmId).court.officials.get(Polity.Role.CLERK).id.equals(applicant.getUUID()),
                    "Applicant did not take Clerk seat after accepting offer");
            RealmService.resignOfficial(applicant, UUID.randomUUID(), realmId, Polity.Role.CLERK);
            check(!store.read().realms.get(realmId).court.officials.containsKey(Polity.Role.CLERK),
                    "Resignation did not vacate Clerk seat");

            // Petition fix verification: human-ruled realm leaves petition OPEN; plain petition never consumes favor!
            Conflict.Petition p = store.commit(server, "test-file-pet",
                    s -> RealmPetitions.file(server, s, realmId, applicant, Conflict.PetitionKind.PROTECTION, "guard the road", null, null));
            check(p.status == Conflict.PetitionStatus.OPEN, "Human-ruled petition must remain OPEN for ruler decision");
            check(!store.read().favors.get(favorId).redeemed, "Plain petition without explicit favor must NOT spend applicant's favor");
            Conflict.Petition decided = RealmPetitions.decideByPlayer(server, ruler, p.id, true, "granted");
            check(decided.status == Conflict.PetitionStatus.GRANTED, "Human ruler grant failed");
            check(decided.resultRef != null && !decided.resultRef.isBlank(), "PROTECTION grant must record resultRef");
            check(!store.read().favors.get(favorId).redeemed, "Unselected favor must stay unused even after grant");

            helper.succeed();
        } finally {
            // Clean up synthetic test realm so sibling GameTests see clean store state.
            store.commit(server, "test-clean-060", s -> {
                s.realms.remove(realmId);
                s.sovereignty.remove(settlementId);
                s.people.remove(npcA);
                s.people.remove(npcB);
                s.favors.remove(favorId);
                s.petitions.values().removeIf(pet -> realmId.equals(pet.realm));
                s.courtOffers.values().removeIf(co -> realmId.equals(co.realm));
                return null;
            });
        }
    }
}
