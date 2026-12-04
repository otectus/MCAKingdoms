package dev.otectus.mcakingdoms.acceptance;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.compat.maps.MapPoints;
import dev.otectus.mcakingdoms.compat.maps.SurveyorLandmarks;
import dev.otectus.mcakingdoms.core.KingdomsServiceImpl;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.settlement.VillageFootprints;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.structure.Structure;

import java.nio.file.Files;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static dev.otectus.mcakingdoms.acceptance.WaystonesScenario.*;

/**
 * Packaged acceptance of the map and village-pack integrations (0.4.0). Phase {@code village-packs} (Towns and Towers 1.12
 * + Cristel Lib, CTOV 3.4.14 + Lithostitched): their villages are generated villages for MCA: Kingdoms, including the
 * piglin village only in {@code #towns_and_towers:town}, and a style rule gives a kingdom where no biome rule answers (the
 * Nether). Phase {@code journeymap} (JourneyMap 1.20.1-6.0.8 on a dedicated server): the server starts with the plugin
 * present and map points are built. Phase {@code surveyor} (Surveyor under Sinytra Connector and Forgified Fabric API):
 * a player's discovered settlements become their Surveyor landmarks with name and colour; {@code surveyor-restart}: they
 * were saved, and a settlement the player no longer sees has its landmark swept.
 */
final class MapsScenario {
    static final UUID MAPPER = UUID.fromString("5a0e3e9e-31f1-4b8c-9c51-0d2b7e2c9a07");

    private MapsScenario() {
    }

    static void run(MinecraftServer server, String phase, BiConsumer<Long, Runnable> schedule, Consumer<String> finish) {
        schedule.accept(5L, () -> {
            try {
                switch (phase) {
                    case "village-packs" -> villagePacks(server, finish);
                    case "journeymap" -> journeymap(server, finish);
                    case "surveyor" -> surveyor(server, finish);
                    case "surveyor-restart" -> surveyorRestart(server, finish);
                    default -> finish.accept("FAIL integration: unknown maps phase " + phase);
                }
            } catch (Throwable failure) {
                failure.printStackTrace();
                finish.accept("FAIL integration " + phase + ": " + failure);
            }
        });
    }

    static int checks;

    static void ok(boolean condition, String message) {
        check(condition, message);
        checks++;
    }

    // ---- village packs ----

    static void villagePacks(MinecraftServer server, Consumer<String> finish) {
        var registry = server.registryAccess().registryOrThrow(Registries.STRUCTURE);
        for (String id : List.of("ctov:small/village_plains", "ctov:large/village_desert", "towns_and_towers:village_meadow",
                "towns_and_towers:exclusives/village_tudor", "towns_and_towers:exclusives/village_piglin")) {
            Structure structure = registry.get(new ResourceLocation(id));
            ok(structure != null, "the structure " + id + " is registered");
            ok(VillageFootprints.village(registry, structure), id + " counts as a generated village");
        }
        var piglin = registry.getHolderOrThrow(ResourceKey.create(Registries.STRUCTURE, new ResourceLocation("towns_and_towers:exclusives/village_piglin")));
        ok(piglin.is(VillageFootprints.SETTLEMENT_STRUCTURES), "the piglin village is in #mcakingdoms:settlement_structures (it is not in #minecraft:village)");
        ok(!piglin.is(net.minecraft.tags.StructureTags.VILLAGE), "the piglin village is indeed outside #minecraft:village");
        ServerLevel nether = server.getLevel(Level.NETHER);
        ok(nether != null, "the Nether is loaded");
        var impl = (KingdomsServiceImpl) McaKingdomsApi.get(server);
        BlockPos at = new BlockPos(64, 70, 64);
        var resolved = impl.previewResolution(nether, SettlementCandidate.structure(Level.NETHER, at, 32, new ResourceLocation("mcakingdoms_acceptance:maps"),
                "ctov-mushroom", new ResourceLocation("ctov:small/village_mushroom")));
        ok(resolved.kingdomId().equals(new ResourceLocation("mcakingdoms:shimaguni")) && resolved.source() == dev.otectus.mcakingdoms.api.AssignmentSource.STRUCTURE_STYLE,
                "where no biome rule answers, a CTOV mushroom village takes Shimaguni by its style: " + resolved.kingdomId() + " " + resolved.source());
        var tnt = impl.previewResolution(nether, SettlementCandidate.structure(Level.NETHER, at, 32, new ResourceLocation("mcakingdoms_acceptance:maps"),
                "tnt-snowy", new ResourceLocation("towns_and_towers:village_snowy_taiga")));
        ok(tnt.kingdomId().equals(new ResourceLocation("mcakingdoms:lunari")), "a Towns and Towers snowy taiga village takes Lunari by its style: " + tnt.kingdomId());
        finish.accept("PASS integration village-packs: " + checks + " checks; registered, recognized as villages, piglin village by tag, kingdoms by style");
    }

    // ---- JourneyMap on a dedicated server ----

    static void journeymap(MinecraftServer server, Consumer<String> finish) {
        ok(net.minecraftforge.fml.ModList.get().isLoaded("journeymap"), "JourneyMap is installed on the dedicated server");
        ServerLevel level = server.overworld();
        BlockPos center = ground(level, new BlockPos(5000, 0, -5000));
        var settlement = McaKingdomsApi.get(server).registerCandidate(level, SettlementCandidate.manual(level.dimension(), center, 24,
                new ResourceLocation("mcakingdoms_acceptance:maps"), "maps-jm", "Journey's End"));
        var player = player(level, MAPPER, "MapJourney");
        SettlementKnowledge.get(server).discover(MAPPER, settlement.id());
        var points = MapPoints.of(player);
        ok(points.stream().anyMatch(p -> p.id().equals(settlement.id()) && p.name().equals("Journey's End")), "the player's map points hold the settlement they discovered");
        ok(MapPoints.of(player(level, UUID.randomUUID(), "MapStranger")).stream().noneMatch(p -> p.id().equals(settlement.id())), "a player who has not found it gets no point");
        finish.accept("PASS integration journeymap: " + checks + " checks; the dedicated server started with the JourneyMap plugin present; points per player");
    }

    // ---- Surveyor (Antique Atlas 4) ----

    static Object worldLandmarks(ServerLevel level) throws Exception {
        Object summary = call(cls("folk.sisby.surveyor.WorldSummary"), "of", level);
        return call(summary, "landmarks");
    }

    static void surveyor(MinecraftServer server, Consumer<String> finish) throws Exception {
        ok(SurveyorLandmarks.status().isEmpty(), "the Surveyor landmark bridge is bound: '" + SurveyorLandmarks.status() + "'");
        ServerLevel level = server.overworld();
        var api = McaKingdomsApi.get(server);
        BlockPos a = ground(level, new BlockPos(6000, 0, 6000)), b = ground(level, new BlockPos(6400, 0, 6000));
        var kept = api.registerCandidate(level, SettlementCandidate.manual(level.dimension(), a, 24, new ResourceLocation("mcakingdoms_acceptance:maps"), "maps-kept", "Atlas Keep"));
        var merged = api.registerCandidate(level, SettlementCandidate.manual(level.dimension(), b, 24, new ResourceLocation("mcakingdoms_acceptance:maps"), "maps-merged", "Atlas Ford"));
        api.setKingdom(kept.id(), new ResourceLocation("mcakingdoms:yew"));
        var player = player(level, MAPPER, "MapAtlas");
        SettlementKnowledge.get(server).discover(MAPPER, kept.id());
        SettlementKnowledge.get(server).discover(MAPPER, merged.id());
        SurveyorLandmarks.update(player, MapPoints.of(player));
        Object world = worldLandmarks(level);
        ok(world != null, "Surveyor tracks landmarks in the Overworld");
        var keptId = SurveyorLandmarks.id(kept.id());
        ok(Boolean.TRUE.equals(call(world, "contains", MAPPER, keptId)), "the discovered settlement is the player's Surveyor landmark " + keptId);
        Object landmark = call(world, "get", MAPPER, keptId);
        ok(String.valueOf(call(landmark, "toText")).contains("Atlas Keep"), "the landmark carries the settlement's name: " + call(landmark, "toText"));
        ok(SurveyorLandmarks.put(MAPPER).size() == 2, "both discovered settlements were put");
        ok(!Boolean.TRUE.equals(call(world, "contains", UUID.randomUUID(), keptId)), "no other player owns the landmark");
        Files.writeString(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("maps-fixture.txt"), kept.id() + "\n" + merged.id() + "\n");
        // The second settlement is merged away while nobody looks; the next session sweeps its saved landmark.
        api.merge(merged.id(), kept.id());
        server.saveEverything(true, false, true);
        finish.accept("PASS integration surveyor: " + checks + " checks; landmarks per player with name, saved by Surveyor");
    }

    static void surveyorRestart(MinecraftServer server, Consumer<String> finish) throws Exception {
        var lines = Files.readAllLines(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("maps-fixture.txt"));
        UUID kept = UUID.fromString(lines.get(0)), merged = UUID.fromString(lines.get(1));
        ServerLevel level = server.overworld();
        Object world = worldLandmarks(level);
        ok(Boolean.TRUE.equals(call(world, "contains", MAPPER, SurveyorLandmarks.id(kept))), "Surveyor kept the landmark across a restart");
        ok(Boolean.TRUE.equals(call(world, "contains", MAPPER, SurveyorLandmarks.id(merged))), "the merged-away settlement's landmark is still saved before the sweep");
        var player = player(level, MAPPER, "MapAtlas");
        SurveyorLandmarks.update(player, MapPoints.of(player));
        ok(!Boolean.TRUE.equals(call(world, "contains", MAPPER, SurveyorLandmarks.id(merged))), "the first update this session swept the landmark of a settlement the player no longer sees");
        ok(Boolean.TRUE.equals(call(world, "contains", MAPPER, SurveyorLandmarks.id(kept))), "the landmark of a settlement still seen stays");
        finish.accept("PASS integration surveyor-restart: " + checks + " checks; saved across a restart, stale landmark swept");
    }
}
