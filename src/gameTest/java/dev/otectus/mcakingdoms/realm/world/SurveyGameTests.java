package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.Society;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Optional;

/**
 * 0.4.1: a site survey spread over several settlement turns, a bounded number of columns each, finds exactly the site a
 * survey in one go finds (same positions in the same order, counts, block and fingerprint), for every kind of site.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class SurveyGameTests {
    static void check(boolean condition, String message) { if (!condition) throw new GameTestAssertException(message); }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms")
    public static void aSurveyInStepsFindsWhatASurveyInOneGoFinds(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = RealmGameTests.settlement(helper, "survey-steps");
        for (int x = 1; x <= 6; x++) {
            helper.setBlock(new BlockPos(x, 1, 6), Blocks.FARMLAND.defaultBlockState());
            helper.setBlock(new BlockPos(x, 2, 6), ((CropBlock) Blocks.WHEAT).getStateForAge(x % 2 == 0 ? 7 : 3));
        }
        for (int y = 2; y <= 5; y++) helper.setBlock(new BlockPos(7, y, 1), Blocks.OAK_LOG.defaultBlockState());
        helper.setBlock(new BlockPos(7, 6, 1), Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.WATER.defaultBlockState());
        var s = RealmService.state(server);
        for (Society.SiteKind kind : Society.SiteKind.values()) {
            Optional<Society.Site> whole = ProductionService.survey(helper.getLevel(), v, kind, s);
            Optional<Optional<Society.Site>> step;
            int turns = 0;
            do {
                step = ProductionService.surveyStep(helper.getLevel(), v, kind, s, 37);
                turns++;
            } while (step.isEmpty() && turns < 10_000);
            Optional<Society.Site> parts = step.orElseThrow(() -> new GameTestAssertException("the survey in steps never finished"));
            check(whole.isPresent() == parts.isPresent(), kind + ": one survey found a site and the other did not");
            if (whole.isEmpty()) continue;
            var a = whole.get();
            var b = parts.get();
            check(a.positions.equals(b.positions), kind + ": different positions");
            check(a.capacity == b.capacity && a.remaining == b.remaining && a.block.equals(b.block) && a.fingerprint == b.fingerprint && a.id.equals(b.id),
                    kind + ": different site records");
            if (kind == Society.SiteKind.FARM) check(turns > 1, "the farm survey did not take several turns at 37 columns each");
        }
        helper.succeed();
    }
}
