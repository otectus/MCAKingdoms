package dev.otectus.mcakingdoms.warfare;

import dev.otectus.mcakingdoms.api.warfare.v1.NativeWarfareApi;
import dev.otectus.mcakingdoms.warfare.compat.CompanionHealthService;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import dev.otectus.mcakingdoms.warfare.service.WarfareStateData;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public final class WarfareM6GameTests {

    @GameTest(template = "empty")
    public static void nativeApiAndOperatorCommandsExecuteAudited(GameTestHelper helper) throws Exception {
        var server = helper.getLevel().getServer();
        WarfareCommandService.get(server);
        var api = NativeWarfareApi.get(server)
                .orElseThrow(() -> new GameTestAssertException("NativeWarfareApi v1 not attached"));
        api.polities();
        api.activeWars();

        var companions = CompanionHealthService.auditAll(server);
        if (companions.isEmpty()) {
            throw new GameTestAssertException("CompanionHealthService returned empty audit list");
        }

        var dispatcher = server.getCommands().getDispatcher();
        CommandSourceStack op = server.createCommandSourceStack().withPermission(2);

        if (dispatcher.execute("kingdoms warfare validate", op) != 1) {
            throw new GameTestAssertException("/kingdoms warfare validate failed");
        }
        if (dispatcher.execute("kingdoms warfare companions", op) != 1) {
            throw new GameTestAssertException("/kingdoms warfare companions failed");
        }
        if (dispatcher.execute("kingdoms warfare migrate preview", op) != 1) {
            throw new GameTestAssertException("/kingdoms warfare migrate preview failed");
        }
        if (dispatcher.execute("kingdoms warfare pause", op) != 1) {
            throw new GameTestAssertException("/kingdoms warfare pause failed");
        }
        if (!WarfareStateData.get(server).current().clock.paused()) {
            throw new GameTestAssertException("Warfare clock failed to pause");
        }
        if (dispatcher.execute("kingdoms warfare resume", op) != 1) {
            throw new GameTestAssertException("/kingdoms warfare resume failed");
        }
        if (WarfareStateData.get(server).current().clock.paused()) {
            throw new GameTestAssertException("Warfare clock failed to resume");
        }
        long rev = WarfareStateData.get(server).current().revision;
        if (dispatcher.execute("kingdoms warfare reconcile " + rev + " m6_audit_test", op) != 1) {
            throw new GameTestAssertException("/kingdoms warfare reconcile failed");
        }

        helper.succeed();
    }
}
