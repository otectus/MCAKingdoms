package dev.otectus.mcakingdoms.warfare;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;

@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class WarfareM4GameTests {

    @GameTest(template = "empty")
    public static void coalitionMultipleFrontsSeparatePeacePetitionAndFogOfWar(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var server = level.getServer();
        var data = WarfareStateData.get(server);
        if (!data.writable()) throw new GameTestAssertException("Warfare store must be writable");

        // 1. Register a standalone settlement, enroll without realms, submit petition -> council deliberates & approves.
        BlockPos anchor = helper.absolutePos(new BlockPos(5, 2, 5));
        var town = McaKingdomsApi.get(server).registerCandidate(level, SettlementCandidate.external(
                level.dimension(), anchor, 6, SettlementBounds.around(anchor, 6),
                ResourceLocation.tryParse("mcakingdoms:gametest"), "m4_council_" + anchor.asLong(),
                ResourceLocation.tryParse("mcakingdoms:serenum"), Map.of(), "Briarford"));
        PolityEnrollmentService.get(server).ensureEnrolled(town.id());

        WarfareState s = data.snapshot();
        UUID petitioner = UUID.randomUUID();
        var councilDecision = CoalitionEngine.submitAndDeliberatePetition(
                s, UUID.randomUUID(), town.id(), petitioner, "Elder Soren",
                "mutual_defense_charter", 25, 40, false);
        if (!councilDecision.approved()) {
            throw new GameTestAssertException("Standalone council petition approval failed: " + councilDecision.reasonKey());
        }

        // 2. Build multi-town coalition on active world state: Alderford + Highmere vs Greybank + Stonebridge, plus hidden town.
        var b = AlderfordFixture.create(4, 4, Math.max(80_000L, s.clock.simTick()));
        WarfareState world = b.state();

        UUID secretSettlement = UUID.randomUUID();
        UUID secretPolity = WarfareIds.polityForSettlement(secretSettlement);
        world.polities.put(secretPolity, new PolityModel.Polity(
                secretPolity, "Hidden Keep", PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                "mcakingdoms:yew", "", secretSettlement, Set.of(secretSettlement),
                WarfareIds.councilLeaderId(secretSettlement), "Warden Hidden", true,
                PolityModel.SuccessionRule.COUNCIL_ELECTION, null, "mcakingdoms:balanced",
                "mcakingdoms:default", Set.of(), null, List.of(), PolityModel.ControlMode.SOVEREIGN,
                PolityModel.ProtectionFlags.none(), 0L, 1L));
        world.settlements.put(secretSettlement, new PolityModel.SettlementMilitaryProfile(
                secretSettlement, "minecraft:overworld", 4242, 64, -7777, 32, secretPolity, null,
                "mcakingdoms:yew", "", "", false, false, false,
                new PolityModel.CensusSnapshot(true, 10, 8, 2, 100L, 0L, "m4", world.clock.simTick()),
                PolityModel.ProtectionFlags.none(), Set.of(), List.of(), world.clock.simTick(), 1L));

        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(world, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(b.highmerePolity()), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1_200L, 168_000L, false);
        world.clock.advance(1_200L);
        DiplomacyEngine.tickDiplomacy(world);

        // Separate peace by Highmere leaves primary belligerents intact while entering recovery check
        var afterSep = CoalitionEngine.negotiateSeparatePeace(
                world, warId, b.highmerePolity(), Set.of(DiplomacyModel.OfferClause.WHITE_PEACE), 0L);
        if (afterSep.attackerAllies().contains(b.highmerePolity()) || afterSep.phase() != DiplomacyModel.WarPhase.ACTIVE) {
            throw new GameTestAssertException("Separate peace failed to exit ally cleanly");
        }

        // Persist through WarfareStateData and verify packet-level viewer fog-of-war hides 4242, -7777!
        WarfareState beforeM4 = data.snapshot();
        data.commit(server, world);
        try {
            var opposingPlayer = FakePlayerFactory.get(level, new GameProfile(UUID.randomUUID(), "M4Observer"));
            IntelSnapshot.ViewerMapSnapshot opponentSnapshot = FieldCommandNetwork.buildViewerMapSnapshot(
                    opposingPlayer, b.alderfordPolity(), false);
            if (opponentSnapshot.settlements().stream().anyMatch(m -> m.x() == 4242 || m.z() == -7777)) {
                throw new GameTestAssertException("Opposing client map snapshot leaked undiscovered coordinates!");
            }
        } finally {
            data.commit(server, beforeM4);
        }
        helper.succeed();
    }
}
