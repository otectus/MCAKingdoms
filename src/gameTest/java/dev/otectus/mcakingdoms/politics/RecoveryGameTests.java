package dev.otectus.mcakingdoms.politics;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.McaKingdoms;
import dev.otectus.mcakingdoms.api.KingdomsService;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.PoliticalTransition;
import dev.otectus.mcakingdoms.api.politics.Politics.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.*;

/**
 * T-16 and T-17 (SPEC-13 / PO-01, PO-02, MIG-12): verifies that an offline active registered resident is
 * captured in a fixed election electorate and can cast a ballot after logging in, and that a vacant native
 * kingdom recovers in survival without an operator through an acting regent with restricted daily powers.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class RecoveryGameTests {
    private static final String SERENUM = "mcakingdoms:shimaguni";

    private static void check(boolean cond, String msg) {
        if (!cond) throw new GameTestAssertException(msg);
    }

    private static FakePlayer operator(GameTestHelper helper, String name) {
        return new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), name)) {
            @Override public boolean hasPermissions(int level) { return level <= 2; }
        };
    }

    private static SettlementView settlement(GameTestHelper helper, KingdomsService service, String key, int lane) {
        BlockPos pos = helper.absolutePos(new BlockPos(0, 2, 2)).offset(0, 0, 68_000 + lane * 48);
        var reg = service.registerCandidate(helper.getLevel(), SettlementCandidate.structure(
                helper.getLevel().dimension(), pos, 4,
                new ResourceLocation("mcakingdoms:recovery_politics"), key + pos, null));
        return service.setKingdom(reg.id(), new ResourceLocation(SERENUM));
    }

    private static Request req(GovernmentService service, Action action, String def, String target, Person person) {
        return new Request(UUID.randomUUID(), service.revision(), action, SERENUM, def, target, person, "", "", "", 0, 0, 0);
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void t16_offlineEligibleResidentVotesAfterLogin(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var identity = McaKingdomsApi.get(server);
        var data = new PoliticalSavedData();
        var politics = new GovernmentService(server, identity, McaKingdoms.POLITICS, data, false, id -> true);
        var ruler = operator(helper, "T16Ruler");
        UUID offlineVoterId = UUID.randomUUID();
        UUID cand2Id = UUID.randomUUID();
        var seat = settlement(helper, identity, "t16-seat", 0);

        var boot = politics.execute(ruler, req(politics, Action.BOOTSTRAP, SERENUM + "_charter", seat.id().toString(),
                new Person(ruler.getUUID(), Kind.PLAYER)));
        check(boot.success(), "Bootstrap failed: " + boot.message());

        // Persist offline voter's residence & recent activity, plus a RESIDENTS election rule.
        var tx = data.transaction();
        tx.playerResidences.put(offlineVoterId, seat.id());
        tx.playerLastSeenMillis.put(offlineVoterId, System.currentTimeMillis() - 3_600_000L);
        tx.transitionRules.put(SERENUM, new PoliticalTransition.Rule(
                true, true, 72_000L, 12_000L, 240_000L, 8,
                Set.of(Permission.REVIEW), PoliticalTransition.Electorate.RESIDENTS));
        tx.revision++;
        check(data.commitDurably(server, tx), "Commit setup failed");

        // Open election while offlineVoterId is NOT online.
        UUID electionId = UUID.randomUUID();
        var opened = politics.openElection(ruler, electionId, politics.revision(), SERENUM,
                List.of(ruler.getUUID(), cand2Id));
        check(opened.success(), "openElection refused: " + opened.message());
        var election = data.records().elections.get(electionId);
        check(election != null && election.electorate().contains(offlineVoterId),
                "Offline active resident must be included in the fixed election electorate");

        // Now the resident logs in and casts a ballot.
        ServerPlayer returningVoter = FakePlayerFactory.get(helper.getLevel(), new GameProfile(offlineVoterId, "T16Voter"));
        var voted = politics.castBallot(returningVoter, UUID.randomUUID(), politics.revision(), electionId, cand2Id);
        check(voted.success(), "Returning offline resident must be allowed to vote: " + voted.message());
        check(cand2Id.equals(data.records().elections.get(electionId).ballots().get(offlineVoterId)),
                "Ballot must be recorded for returning resident");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void t17_vacantKingdomRecoversViaActingRegentWithoutOperator(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var identity = McaKingdomsApi.get(server);
        var data = new PoliticalSavedData();
        var politics = new GovernmentService(server, identity, McaKingdoms.POLITICS, data, false, id -> true);
        var founder = operator(helper, "T17Founder");
        var resident = FakePlayerFactory.get(helper.getLevel(), new GameProfile(UUID.randomUUID(), "T17Resident"));
        var seat = settlement(helper, identity, "t17-seat", 1);

        check(politics.execute(founder, req(politics, Action.BOOTSTRAP, SERENUM + "_charter", seat.id().toString(),
                new Person(founder.getUUID(), Kind.PLAYER))).success(), "Bootstrap failed");
        check(politics.execute(founder, req(politics, Action.ABDICATE, "", "", null)).success(), "Abdicate failed");

        // Register one active non-operator survival resident and age vacancy past the grace window.
        long now = server.overworld().getGameTime();
        long futureNow = now + InterregnumService.graceTicks() + 200L;
        var tx = data.transaction();
        tx.playerResidences.put(resident.getUUID(), seat.id());
        tx.playerLastSeenMillis.put(resident.getUUID(), System.currentTimeMillis() - 1_000L);
        tx.vacancySince.put(SERENUM, now);
        tx.interregnumStage.put(SERENUM, InterregnumService.STAGE_NONE);
        tx.revision++;
        check(data.commitDurably(server, tx), "Commit vacancy setup failed");

        // Run interregnum maintenance -> only 1 resident so it opens acting regent slot directly.
        InterregnumService.maintain(server, politics, data, futureNow);
        check(InterregnumService.STAGE_ACTING_REGENT_OPEN.equals(data.records().interregnumStage.get(SERENUM)),
                "Single-resident vacant kingdom must advance to ACTING_REGENT_OPEN");

        // Non-operator survival resident claims acting regent without operator permissions.
        var claimed = politics.appointRegent(resident, UUID.randomUUID(), politics.revision(), SERENUM, resident.getUUID());
        check(claimed.success(), "Active resident must be able to claim acting regent without operator: " + claimed.message());
        check(InterregnumService.isActingRegent(data.records(), SERENUM, resident.getUUID()),
                "Resident must now be recorded as active acting regent");
        var regency = data.records().regencies.get(SERENUM);
        check(regency != null && regency.permissions().equals(InterregnumService.ACTING_REGENT_PERMISSIONS),
                "Acting regent must receive only restricted daily administration permissions");
        helper.succeed();
    }
}
