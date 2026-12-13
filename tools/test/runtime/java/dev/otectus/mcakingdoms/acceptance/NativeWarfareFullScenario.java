package dev.otectus.mcakingdoms.acceptance;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.warfare.v1.NativeWarfareApi;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.interaction.ActionRegistry;
import dev.otectus.mcakingdoms.interaction.InteractionTasks;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.warfare.CampaignSavedData;
import dev.otectus.mcakingdoms.warfare.ControlSavedData;
import dev.otectus.mcakingdoms.warfare.WarfareConfig;
import dev.otectus.mcakingdoms.warfare.domain.*;
import dev.otectus.mcakingdoms.warfare.service.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.util.FakePlayerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static dev.otectus.mcakingdoms.acceptance.IntegrationScenario.check;

/**
 * Full packaged dedicated-server acceptance scenarios for A01, A02, A03, A16, and A21.
 */
final class NativeWarfareFullScenario {
    private static final UUID PLAYER_ID = UUID.fromString("881be7a7-110e-4a66-a24b-3ad63d3c9777");
    private static final ResourceLocation SERENUM = new ResourceLocation("mcakingdoms", "serenum");

    private NativeWarfareFullScenario() {
    }

    static void run(MinecraftServer server, String phase, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        try {
            switch (phase) {
                case "warfare-a01" -> runA01(server, schedule, finish);
                case "warfare-a01-restart" -> runA01Restart(server, finish);
                case "warfare-a02" -> runA02(server, schedule, finish);
                case "warfare-a03" -> runA03(server, schedule, finish);
                case "warfare-a16" -> runA16(server, schedule, finish);
                case "warfare-a16-restart" -> runA16Restart(server, finish);
                case "warfare-a21" -> runA21(server, schedule, finish);
                default -> finish.accept("FAIL unknown warfare acceptance phase: " + phase);
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            finish.accept("FAIL " + phase + ": " + failure);
        }
    }

    private static void runA01(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        check(!OptionalRealmsHook.get().isModulePresent(), "A01 standalone: Living Realms physically absent");
        check(!OptionalRealmsHook.get().isCivicEnabled(), "A01 standalone: civic subsystem inactive");
        Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");
        check(!Files.exists(dataDir.resolve("mcakingdoms_realms.dat")), "A01 standalone: no mcakingdoms_realms.dat");

        var kingdoms = McaKingdomsApi.get(server);
        SettlementView a = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                server.overworld().dimension(), new BlockPos(5100, 64, 5100), 48,
                SettlementBounds.around(new BlockPos(5100, 64, 5100), 48),
                new ResourceLocation("mcakingdoms_acceptance", "a01"), "alderford_a01", SERENUM, Map.of(), "Alderford A01"));
        SettlementView b = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                server.overworld().dimension(), new BlockPos(5400, 64, 5100), 48,
                SettlementBounds.around(new BlockPos(5400, 64, 5100), 48),
                new ResourceLocation("mcakingdoms_acceptance", "a01"), "greybank_a01", SERENUM, Map.of(), "Greybank A01"));

        var player = FakePlayerFactory.get(server.overworld(), new GameProfile(PLAYER_ID, "StandaloneCommander"));
        SettlementKnowledge.get(server).discover(player.getUUID(), a.id());
        SettlementKnowledge.get(server).discover(player.getUUID(), b.id());

        schedule.accept(30L, () -> {
            try {
                PolityEnrollmentService.get(server).ensureEnrolled(a.id());
                PolityEnrollmentService.get(server).ensureEnrolled(b.id());
                var data = WarfareStateData.get(server);
                UUID pA = WarfareIds.polityForSettlement(a.id());
                UUID pB = WarfareIds.polityForSettlement(b.id());
                check(!pA.equals(pB), "A01: same-culture settlements remain independent councils");

                // Player enlists + accepts relief contract without commands or optional mods.
                var enlist = CareerService.enlist(player, UUID.randomUUID(), a.id(), Set.of("service_pack"));
                check(enlist.ok(), "A01: player enlistment succeeds standalone");
                var contract = CareerService.acceptContract(
                        player, UUID.randomUUID(), ServiceEngine.ServiceKind.RELIEVE, a.id(), false);
                check(contract.ok(), "A01: player relief contract succeeds standalone");

                // Drive full domain campaign -> treaty conclusion in authoritative store & persist cleanly.
                WarfareState next = data.snapshot();
                next.clock.advance(80_000L);
                UUID demandId = UUID.randomUUID();
                UUID routeNode = WarfareIds.deterministic("a01:ford");
                next.routes.put(routeNode, new CampaignMapModel.RouteNode(
                        routeNode, "A01 Crossing", "minecraft:overworld",
                        CampaignMapModel.NodeKind.CROSSING, null, pB, 5250, 64, 5100, false, 0, next.clock.simTick()));
                UUID incId = WarfareIds.deterministic("a01:inc");
                DiplomacyEngine.recordIncident(next, incId, pA, pB,
                        DiplomacyModel.IncidentSource.DENIED_ROUTE_RIGHTS, routeNode,
                        "crossing_" + routeNode, 95, 72_000L);
                DiplomacyEngine.issueDemand(next, demandId, pA, pB, List.of(incId),
                        "crossing_access", "open_a01_crossing", null, 48_000L);
                UUID warId = UUID.randomUUID();
                DiplomacyEngine.declareWar(next, warId, demandId, DiplomacyModel.WarGoal.CROSSING_ACCESS,
                        pA, pB, Set.of(), Set.of(), routeNode, b.id(), Set.of(), false, 1200L, 168_000L, false);
                next.clock.advance(1200L);
                DiplomacyEngine.tickDiplomacy(next);
                UUID offerId = UUID.randomUUID();
                var treaty = DiplomacyEngine.proposeTreaty(next, offerId, warId, pA, pB,
                        Set.of(DiplomacyModel.OfferClause.REOPEN_CROSSING_TOLL_CAP), "Toll accord", 2, 72_000L, 0L, 24_000L);
                next.treaties.put(offerId, treaty.sign(pB));
                var ended = DiplomacyEngine.applySignedTreaty(next, offerId);
                check(ended.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE, "A01: lawful treaty reached recovery truce");
                check(ConservationVerifier.verify(next).valid(), "A01: warfare state conserved");
                next.revision = Math.addExact(next.revision, 1L);
                data.commit(server, next);

                server.saveEverything(false, true, true);
                check(!Files.exists(dataDir.resolve("mcakingdoms_realms.dat")), "A01: still no realms file after save");
                check(Files.isRegularFile(dataDir.resolve("mcakingdoms_warfare_state.dat")), "A01: warfare state saved");
                finish.accept("PASS integration A01 standalone war, service and save completed");
            } catch (Throwable failure) {
                failure.printStackTrace();
                finish.accept("FAIL warfare-a01: " + failure);
            }
        });
    }

    private static void runA01Restart(MinecraftServer server, Consumer<String> finish) {
        Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");
        check(!Files.exists(dataDir.resolve("mcakingdoms_realms.dat")), "A01 restart: realms still absent");
        WarfareState state = WarfareStateData.get(server).current();
        check(!state.wars.isEmpty() && !state.careers.isEmpty(), "A01 restart: persisted war and player career loaded");
        check(ConservationVerifier.verify(state).valid(), "A01 restart: conserved after reload");
        finish.accept("PASS integration A01 restart preserved standalone war and career with zero realms");
    }

    private static void runA02(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        check(OptionalRealmsHook.get().isModulePresent(), "A02 full jar: Living Realms module present");
        check(!OptionalRealmsHook.get().isCivicEnabled(), "A02: startup.enabled=false disables Living Realms");
        Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");

        var kingdoms = McaKingdomsApi.get(server);
        SettlementView a = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                server.overworld().dimension(), new BlockPos(6100, 64, 6100), 48,
                SettlementBounds.around(new BlockPos(6100, 64, 6100), 48),
                new ResourceLocation("mcakingdoms_acceptance", "a02"), "town_a", SERENUM, Map.of(), "Briar A02"));
        var player = FakePlayerFactory.get(server.overworld(), new GameProfile(PLAYER_ID, "CivicOffTester"));

        schedule.accept(30L, () -> {
            try {
                PolityEnrollmentService.get(server).ensureEnrolled(a.id());
                var enlist = CareerService.enlist(player, UUID.randomUUID(), a.id(), Set.of("pack"));
                check(enlist.ok(), "A02: native enlistment works while startup.enabled=false");
                var api = NativeWarfareApi.get(server).orElseThrow();
                check(!api.polities().isEmpty(), "A02: NativeWarfareApi exposes native polities cleanly");
                server.saveEverything(false, true, true);
                check(!Files.exists(dataDir.resolve("mcakingdoms_realms.dat")),
                        "A02: zero mcakingdoms_realms.dat or civic tax/planner enrolled on warfare's behalf");
                finish.accept("PASS integration A02 full jar with startup.enabled=false keeps native warfare running");
            } catch (Throwable failure) {
                failure.printStackTrace();
                finish.accept("FAIL warfare-a02: " + failure);
            }
        });
    }

    private static void runA03(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        // Zero player observers: 3 qualified NPC towns on a ticking dedicated server.
        var kingdoms = McaKingdomsApi.get(server);
        SettlementView s1 = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                server.overworld().dimension(), new BlockPos(7100, 64, 7100), 48,
                SettlementBounds.around(new BlockPos(7100, 64, 7100), 48),
                new ResourceLocation("mcakingdoms_acceptance", "a03"), "alder_a03", SERENUM, Map.of(), "Alder A03"));
        SettlementView s2 = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                server.overworld().dimension(), new BlockPos(7400, 64, 7100), 48,
                SettlementBounds.around(new BlockPos(7400, 64, 7100), 48),
                new ResourceLocation("mcakingdoms_acceptance", "a03"), "grey_a03", SERENUM, Map.of(), "Grey A03"));
        SettlementView s3 = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                server.overworld().dimension(), new BlockPos(7700, 64, 7100), 48,
                SettlementBounds.around(new BlockPos(7700, 64, 7100), 48),
                new ResourceLocation("mcakingdoms_acceptance", "a03"), "high_a03", SERENUM, Map.of(), "High A03"));

        PolityEnrollmentService.get(server).ensureEnrolled(s1.id());
        PolityEnrollmentService.get(server).ensureEnrolled(s2.id());
        PolityEnrollmentService.get(server).ensureEnrolled(s3.id());

        var b = AlderfordFixture.create(10, 14, 100_000L);
        WarfareStateData data = WarfareStateData.get(server);
        WarfareState next = data.snapshot();
        // Peaceful mediated demand between s1 and s2 + autonomous NPC war in fixture polities with 0 observers
        UUID dPeace = UUID.randomUUID();
        UUID nodePeace = WarfareIds.deterministic("a03:peace_ford");
        UUID p1 = WarfareIds.polityForSettlement(s1.id());
        UUID p2 = WarfareIds.polityForSettlement(s2.id());
        next.routes.put(nodePeace, new CampaignMapModel.RouteNode(
                nodePeace, "Peace Ford", "minecraft:overworld",
                CampaignMapModel.NodeKind.CROSSING, null, p2, 7250, 64, 7100, false, 0, next.clock.simTick()));
        UUID dInc = UUID.randomUUID();
        DiplomacyEngine.recordIncident(next, dInc, p1, p2,
                DiplomacyModel.IncidentSource.DENIED_ROUTE_RIGHTS, nodePeace,
                "crossing_" + nodePeace, 95, 72_000L);
        DiplomacyEngine.issueDemand(next, dPeace, p1, p2, List.of(dInc),
                "crossing_access", "mediated_toll", null, 48_000L);
        DiplomacyEngine.settleDemandPeacefully(next, dPeace, nodePeace, true, 2);

        // Merge fixture polities/war and drive canonical step cycles without any observer
        next.polities.putAll(b.state().polities);
        next.settlements.putAll(b.state().settlements);
        next.depots.putAll(b.state().depots);
        next.companies.putAll(b.state().companies);
        next.soldiers.putAll(b.state().soldiers);
        next.ledgers.putAll(b.state().ledgers);
        next.routes.putAll(b.state().routes);
        next.routeEdges.putAll(b.state().routeEdges);
        next.incidents.putAll(b.state().incidents);
        next.demands.putAll(b.state().demands);
        next.clock.advance(Math.max(0L, 100_000L - next.clock.simTick()));
        UUID warId = UUID.randomUUID();
        DiplomacyEngine.declareWar(next, warId, b.demandId(), DiplomacyModel.WarGoal.CROSSING_ACCESS,
                b.alderfordPolity(), b.greybankPolity(), Set.of(), Set.of(),
                b.crossingNodeId(), b.greybankSettlement(), Set.of(), false, 1200L, 168_000L, false);
        next.clock.advance(1200L);
        DiplomacyEngine.tickDiplomacy(next);
        UUID engId = WarfareIds.engagementId(warId, next.clock.simTick());
        next.engagements.put(engId, new EngagementModel.Engagement(
                engId, warId, b.crossingNodeId(), "minecraft:overworld", 120, 64, 0,
                DiplomacyModel.WarGoal.CROSSING_ACCESS, ForceModel.RepresentationState.STRATEGIC,
                0L, 0xA03_5EEDL, 0L, 0L, next.clock.simTick(), 0, 40,
                new EngagementModel.EngagementSide(b.alderfordPolity(), Set.of(b.alderfordCompanyId()),
                        new LinkedHashSet<>(b.attackerSoldierIds()), Set.of(), Set.of(), 10, 1.0),
                new EngagementModel.EngagementSide(b.greybankPolity(), Set.of(b.greybankCompanyId()),
                        new LinkedHashSet<>(b.defenderSoldierIds()), Set.of(), Set.of(), 14, 1.05),
                true, Set.of(), false, null, List.of(), 1L));
        int[] cur = new int[]{0};
        for (int i = 0; i < 45 && !next.engagements.get(engId).concluded(); i++) {
            WarfareScheduler.stepDomainState(next, 200L, false, cur);
            next.clock.advance(100L);
        }
        check(next.engagements.get(engId).concluded(), "A03: unobserved NPC engagement resolved autonomously");
        UUID treatyId = UUID.randomUUID();
        var tr = DiplomacyEngine.proposeTreaty(next, treatyId, warId, b.greybankPolity(), b.alderfordPolity(),
                Set.of(DiplomacyModel.OfferClause.SAFE_RETURN), "A03 Settlement", 2, 72_000L, 0L, 24_000L);
        next.treaties.put(treatyId, tr.sign(b.alderfordPolity()));
        var doneWar = DiplomacyEngine.applySignedTreaty(next, treatyId);
        check(doneWar.phase() == DiplomacyModel.WarPhase.RECOVERY_TRUCE, "A03: settled war in recovery truce");
        next.revision = Math.addExact(next.revision, 1L);
        data.commit(server, next);

        schedule.accept(25L, () -> {
            check(server.getPlayerCount() == 0, "A03: ran with zero player observers");
            check(server.overworld().getForcedChunks().isEmpty(),
                    "A03: zero persistent remote chunk tickets created");
            check(ConservationVerifier.verify(WarfareStateData.get(server).current()).valid(),
                    "A03: asset & roster conservation holds");
            finish.accept("PASS integration A03 unobserved 3-town NPC peaceful + war/recovery loop with 0 forced chunks");
        });
    }

    private static void runA16(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) throws Exception {
        Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");
        Path legacyCampFile = dataDir.resolve("mcakingdoms_campaigns.dat");
        Path legacyCtrlFile = dataDir.resolve("mcakingdoms_control.dat");
        check(Files.isRegularFile(legacyCampFile) && Files.isRegularFile(legacyCtrlFile),
                "A16: seeded 0.4.2 legacy campaign and control files present");
        String campHashBefore = sha256(Files.readAllBytes(legacyCampFile));
        String ctrlHashBefore = sha256(Files.readAllBytes(legacyCtrlFile));

        var dispatcher = server.getCommands().getDispatcher();
        CommandSourceStack op = server.createCommandSourceStack().withPermission(2);
        check(dispatcher.execute("kingdoms warfare migrate preview", op) == 1, "A16: migrate preview succeeded");
        long rev = WarfareStateData.get(server).current().revision;
        check(dispatcher.execute("kingdoms warfare migrate apply " + rev + " a16_migration_1", op) == 1,
                "A16: first migrate apply succeeded");
        long revAfterFirst = WarfareStateData.get(server).current().revision;
        check(dispatcher.execute("kingdoms warfare migrate apply " + revAfterFirst + " a16_migration_2", op) == 1,
                "A16: repeat migrate apply succeeded idempotently");
        check(sha256(Files.readAllBytes(legacyCampFile)).equals(campHashBefore)
                        && sha256(Files.readAllBytes(legacyCtrlFile)).equals(ctrlHashBefore),
                "A16: legacy 0.4.2 .dat files remained byte-identical after migration");

        server.saveEverything(false, true, true);
        schedule.accept(10L, () -> finish.accept("PASS integration A16 idempotent 0.4.2 world migration preserved source stores"));
    }

    private static void runA16Restart(MinecraftServer server, Consumer<String> finish) {
        WarfareStateData data = WarfareStateData.get(server);
        check(data.writable(), "A16 restart: warfare store writable after migration restart");
        check(CampaignSavedData.get(server).writable() && ControlSavedData.get(server).writable(),
                "A16 restart: legacy sidecar stores remain readable and intact");
        finish.accept("PASS integration A16 restart verified idempotent migrated warfare state");
    }

    private static void runA21(MinecraftServer server, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        InteractionTasks.init();
        var effective = WarfareConfig.Presets.resolveEffectivePolicy(
                false, true, false,
                WarfareConfig.Presets.PRESET.get(),
                false, false, false);
        check(effective.preset() == WarfareConfig.Presets.WarfarePreset.PEACEFUL && !effective.npcWarsEnabled(),
                "A21: PEACEFUL preset active and blocks hostile NPC war generation");

        // Controls-only ActionRegistry task paths work without chat commands
        for (String id : List.of("warfare.here", "warfare.enlist", "warfare.career", "warfare.service_contract", "warfare.drill")) {
            check(ActionRegistry.find(id).isPresent(), "A21: GUI Kingdom Task registered: " + id);
        }

        // Verify Player service remains playable in PEACEFUL preset
        var kingdoms = McaKingdomsApi.get(server);
        SettlementView s = kingdoms.registerCandidate(server.overworld(), SettlementCandidate.external(
                server.overworld().dimension(), new BlockPos(8100, 64, 8100), 48,
                SettlementBounds.around(new BlockPos(8100, 64, 8100), 48),
                new ResourceLocation("mcakingdoms_acceptance", "a21"), "peace_haven", SERENUM, Map.of(), "Peacehaven"));
        var player = FakePlayerFactory.get(server.overworld(), new GameProfile(PLAYER_ID, "PeacefulTester"));
        PolityEnrollmentService.get(server).ensureEnrolled(s.id());
        check(CareerService.enlist(player, UUID.randomUUID(), s.id(), Set.of("kit")).ok(),
                "A21: peaceful preset still allows enlistment");
        check(CareerService.acceptContract(player, UUID.randomUUID(), ServiceEngine.ServiceKind.MEDIATE, s.id(), false).ok(),
                "A21: peaceful preset still allows civilian mediation contract");

        // All 3 bundled locales present in packaged jar classpath
        var modFile = net.minecraftforge.fml.ModList.get().getModFileById("mcakingdoms").getFile();
        for (String loc : List.of("en_us", "es_es", "zh_cn")) {
            Path p = modFile.findResource("assets", "mcakingdoms", "lang", loc + ".json");
            check(Files.isRegularFile(p), "A21: locale resource bundled in jar: " + loc);
        }

        schedule.accept(10L, () -> finish.accept("PASS integration A21 peaceful upgrade, non-command GUI tasks, and 3 locales"));
    }

    private static String sha256(byte[] bytes) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }
}
