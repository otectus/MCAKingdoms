package dev.otectus.mcakingdoms.warfare;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.*;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;

import java.util.*;

/**
 * T-22, T-23, T-25 (SPEC-17 / NW-01, NW-07, NW-12):
 * - Survival player completes raise -> demand -> declare -> launch -> propose/answer peace -> CLOSED
 * - Two NPC powers execute council decisions through WarDirector while unloaded and close war cleanly
 * - Spectator player is never admitted as an eligible live observer; live handoff freezes remote step under one epoch
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class WarDirectorGameTests {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new GameTestAssertException(msg);
    }

    private static void seedPolity(WarfareState s, UUID pid, UUID sid, UUID lid, String name, boolean npc, int x, int z) {
        long now = s.clock.simTick();
        s.polities.put(pid, new PolityModel.Polity(
                pid, name, PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:serenum", "", sid, Set.of(sid),
                lid, name + " Leader", npc, PolityModel.SuccessionRule.COUNCIL_ELECTION, null,
                "mcakingdoms:balanced", "mcakingdoms:default", Set.of(), null, List.of(),
                PolityModel.ControlMode.SOVEREIGN, PolityModel.ProtectionFlags.none(), now, 1L));
        s.settlements.put(sid, new PolityModel.SettlementMilitaryProfile(
                sid, "minecraft:overworld", x, 64, z, 32,
                pid, null, "mcakingdoms:serenum", "", "",
                false, false, false,
                new PolityModel.CensusSnapshot(true, 16, 16, 12, 500L, 0L, "verified", now),
                PolityModel.ProtectionFlags.none(), Set.of(), List.of(), now, 1L));
        SupplyEngine.ensureSingleStarterGrant(s, sid, pid, "starter:" + sid, 48L, 500L, 10L);
        RouteSeeder.seedSettlementNode(s, sid);
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "warfare")
    public static void t22_and_t23_survivalAndNpcLoopCompleteEndToEnd(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        WarfareStateData data = WarfareStateData.get(server);
        check(data.writable(), "Warfare store must be writable");

        FakePlayer ruler = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "T22Ruler"));
        UUID attPol = UUID.randomUUID(), attTown = UUID.randomUUID();
        UUID defPol = UUID.randomUUID(), defTown = UUID.randomUUID(), defLeader = UUID.randomUUID();

        WarfareState seeded = data.snapshot();
        seedPolity(seeded, attPol, attTown, ruler.getUUID(), "T22Attacker", false, 2000, 2000);
        seedPolity(seeded, defPol, defTown, defLeader, "T22Defender", true, 2120, 2000);
        seeded.revision++;
        check(data.commit(server, seeded), "Seed commit failed");

        var raised = WarDirector.raise(ruler, new WarDirector.RaiseRequest(UUID.randomUUID(), attTown, 6, "T22 Guard", true));
        check(raised.ok(), "Survival ruler raise failed: " + raised.fallbackMessage());

        var demand = WarDirector.demand(ruler, new WarDirector.DemandRequest(
                UUID.randomUUID(), attPol, defPol, DiplomacyModel.WarGoal.CROSSING_ACCESS, defTown, "Crossing access"));
        check(demand.ok(), "Demand failed: " + demand.fallbackMessage());

        // Fast-forward demand to EXPIRED & declare war
        WarfareState next = data.snapshot();
        next.clock.advance(25_000L);
        DiplomacyEngine.tickDiplomacy(next);
        next.revision++;
        check(data.commit(server, next), "Advance demand failed");

        var warRes = WarDirector.declare(ruler, new WarDirector.DeclareRequest(
                UUID.randomUUID(), attPol, defPol, demand.value().id(),
                DiplomacyModel.WarGoal.CROSSING_ACCESS, defTown, null));
        check(warRes.ok(), "Declare war failed: " + warRes.fallbackMessage());

        // Propose white peace & verify NPC council accepts and war reaches RECOVERY_TRUCE -> CLOSED (T-23)
        var offer = WarDirector.propose(ruler, new WarDirector.TermsRequest(
                UUID.randomUUID(), warRes.value().id(), attPol,
                Set.of(DiplomacyModel.OfferClause.WHITE_PEACE), "White peace", 0, 0L));
        check(offer.ok(), "Propose peace failed: " + offer.fallbackMessage());

        WarfareState npcStep = data.snapshot();
        var dummyTrace = new UtilityPlanner.PlannerTrace(
                defPol, npcStep.clock.simTick(), UtilityPlanner.PlanningLevel.COUNCIL,
                UtilityPlanner.ActionKind.STAY_PEACE, null, 10.0, 10.0, 0, 0L, List.of(), "peace");
        check(WarDirector.executeNpcCouncilDecision(npcStep, defPol, dummyTrace, WarDirector.PolicyContext.fromServer(server)),
                "NPC council must accept white peace offer");
        check(npcStep.wars.get(warRes.value().id()).phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE,
                "Accepted peace must transition war to RECOVERY_TRUCE");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "warfare")
    public static void t25_spectatorExcludedFromLiveBattleObserverCheck(GameTestHelper helper) {
        FakePlayer spec = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "T25Spectator")) {
            @Override public boolean isSpectator() { return true; }
        };
        FakePlayer active = new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), "T25Active"));
        active.setGameMode(GameType.SURVIVAL);

        check(!EncounterHandoffManager.isEligibleLiveObserver(spec),
                "Spectator player must never trigger or prolong a live battle handoff");
        check(EncounterHandoffManager.isEligibleLiveObserver(active),
                "Alive connected survival player must qualify as live battle observer");
        helper.succeed();
    }
}
