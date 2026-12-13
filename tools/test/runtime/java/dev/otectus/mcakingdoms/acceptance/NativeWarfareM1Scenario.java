package dev.otectus.mcakingdoms.acceptance;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.warfare.CampaignService;
import dev.otectus.mcakingdoms.warfare.domain.PolityModel;
import dev.otectus.mcakingdoms.warfare.domain.WarfareIds;
import dev.otectus.mcakingdoms.warfare.service.PolityEnrollmentService;
import dev.otectus.mcakingdoms.warfare.service.WarfareCommandService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.util.FakePlayerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static dev.otectus.mcakingdoms.acceptance.IntegrationScenario.check;

/**
 * M1 standalone exit scenario: verifies clean boot of mcakingdoms-standalone without Living Realms or optional
 * companions, independent enrollment of same-culture towns, persistent clock/polities across restart, and War Room output.
 */
final class NativeWarfareM1Scenario {
    private static final UUID VIEWER_ID = UUID.fromString("721be7a7-110e-4a66-a24b-3ad63d3c9501");
    private static final ResourceLocation SERENUM = new ResourceLocation("mcakingdoms", "serenum");

    private NativeWarfareM1Scenario() {
    }

    static void run(MinecraftServer server, String phase, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        check(!OptionalRealmsHook.get().isModulePresent(), "Optional Living Realms module is physically absent");
        check(!OptionalRealmsHook.get().isCivicEnabled(), "Civic realms subsystem is inactive in standalone jar");

        Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");
        check(!Files.exists(dataDir.resolve("mcakingdoms_realms.dat")), "mcakingdoms_realms.dat must not exist");

        var kingdoms = McaKingdomsApi.get(server);
        var player = FakePlayerFactory.get(server.overworld(), new GameProfile(VIEWER_ID, "WarfareStandaloneTester"));

        if ("warfare-standalone".equals(phase)) {
            BlockPos pos1 = new BlockPos(4200, 64, 4200);
            BlockPos pos2 = new BlockPos(4450, 64, 4200);
            SettlementView alderford = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                    server.overworld().dimension(), pos1, 48, SettlementBounds.around(pos1, 48),
                    new ResourceLocation("mcakingdoms_acceptance", "m1"), "alderford", SERENUM,
                    Map.of("standalone_fixture", "alderford"), "Alderford"));
            SettlementView greybank = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                    server.overworld().dimension(), pos2, 48, SettlementBounds.around(pos2, 48),
                    new ResourceLocation("mcakingdoms_acceptance", "m1"), "greybank", SERENUM,
                    Map.of("standalone_fixture", "greybank"), "Greybank"));

            SettlementKnowledge.get(server).discover(player.getUUID(), alderford.id());
            SettlementKnowledge.get(server).discover(player.getUUID(), greybank.id());
            player.moveTo(pos1.getX() + 0.5, pos1.getY() + 1.0, pos1.getZ() + 0.5);

            schedule.accept(45L, () -> {
                try {
                    PolityEnrollmentService.get(server).processBatch();
                    var commands = WarfareCommandService.get(server);
                    var o1 = commands.queryOverview(player, alderford.id()).orElseThrow();
                    var o2 = commands.queryOverview(player, greybank.id()).orElseThrow();
                    check(!o1.polityId().equals(o2.polityId()),
                            "Same-culture settlements enroll as independent councils, not a grouped superstate");
                    check(o1.origin() == PolityModel.PolityOrigin.INDEPENDENT_COUNCIL
                            && o2.origin() == PolityModel.PolityOrigin.INDEPENDENT_COUNCIL,
                            "Standalone polities default to persistent independent councils");
                    check(o1.foundingProtected() && o2.foundingProtected(),
                            "Newly enrolled settlements receive 3-day founding protection");
                    check(o1.simTick() >= 40L, "Monotonic warfare clock advanced on server ticks: " + o1.simTick());

                    Map<String, List<Component>> room = CampaignService.get(server).roomSections(player, alderford.id());
                    String joined = room.getOrDefault("control", List.of()).stream()
                            .map(Component::getString).reduce("", (a, b) -> a + "\n" + b);
                    check(joined.contains("Alderford") && joined.contains("Council"),
                            "War Room control section renders native polity & council: " + joined);
                    check(!Files.exists(dataDir.resolve("mcakingdoms_realms.dat")),
                            "mcakingdoms_realms.dat was never created during native tick or War Room query");

                    server.saveEverything(false, true, true);
                    check(Files.isRegularFile(dataDir.resolve("mcakingdoms_warfare_state.dat")),
                            "mcakingdoms_warfare_state.dat saved durably on disk");
                    finish.accept("PASS integration standalone M1 boot, independent enrollment and War Room query");
                } catch (Throwable failure) {
                    failure.printStackTrace();
                    finish.accept("FAIL standalone M1: " + failure);
                }
            });
            return;
        }

        if ("warfare-standalone-restart".equals(phase)) {
            SettlementView alderford = kingdoms.findSettlement("Alderford").orElseThrow();
            SettlementView greybank = kingdoms.findSettlement("Greybank").orElseThrow();
            player.moveTo(alderford.anchor().getX() + 0.5, alderford.anchor().getY() + 1.0, alderford.anchor().getZ() + 0.5);

            var commands = WarfareCommandService.get(server);
            var o1 = commands.queryOverview(player, alderford.id()).orElseThrow();
            var o2 = commands.queryOverview(player, greybank.id()).orElseThrow();
            check(o1.polityId().equals(WarfareIds.polityForSettlement(alderford.id())),
                    "Alderford polity ID preserved deterministically across restart");
            check(o2.polityId().equals(WarfareIds.polityForSettlement(greybank.id())),
                    "Greybank polity ID preserved deterministically across restart");
            check(o1.simTick() >= 40L, "Simulation clock persisted across save and restart: " + o1.simTick());
            check(commands.healthReport().writable(), "Warfare state loaded cleanly as writable after restart");
            Map<String, List<Component>> room = CampaignService.get(server).roomSections(player, alderford.id());
            check(room.getOrDefault("control", List.of()).stream().anyMatch(c -> c.getString().contains("Alderford")),
                    "War Room control section still resolves after restart");
            check(!Files.exists(dataDir.resolve("mcakingdoms_realms.dat")),
                    "mcakingdoms_realms.dat remains absent after restart");
            finish.accept("PASS integration standalone M1 restart preserved polities, clock and War Room");
            return;
        }

        finish.accept("FAIL unknown standalone phase: " + phase);
    }
}
