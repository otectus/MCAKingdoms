package dev.otectus.kdbench;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs {@code kdbench.json} from the server folder, if present: joins the bots, sets their residence, prepares a mob pen
 * and point-of-interest waves, waits for warm-up, then records equal windows (each written to
 * {@code kdbench-results/window-N.csv} and {@code window-N.json}) and stops the server. Timing in Kingdoms is reset at
 * every window start when present. Ticks are counted from server start, so every run of a scenario measures the same ticks.
 */
public final class Scenario {
    private Scenario() {
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static JsonObject config;
    private static Path results;
    private static int window = -1, windows, windowTicks, firstWindowTick;
    private static JsonObject windowStart;
    private static final List<int[]> waves = new ArrayList<>();
    private static boolean done;

    static void load(MinecraftServer server) {
        Path file = server.getServerDirectory().toPath().resolve("kdbench.json");
        if (!Files.isRegularFile(file)) return;
        try {
            config = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        } catch (IOException failure) {
            throw new IllegalStateException("kdbench.json unreadable", failure);
        }
        results = server.getServerDirectory().toPath().resolve("kdbench-results");
        windows = config.get("windows").getAsInt();
        windowTicks = config.get("windowTicks").getAsInt();
        firstWindowTick = config.get("firstWindowTick").getAsInt();
        LOGGER.info("kdbench: scenario {} loaded; windows {}x{} from tick {}; Kingdoms timing {}", config.get("label").getAsString(),
                windows, windowTicks, firstWindowTick, Recorder.kingdomsTimingPresent() ? "available" : "absent");
        if (config.has("perf") && config.get("perf").getAsBoolean()) timing("start");
    }

    private static void timing(String method) {
        try {
            Class.forName("dev.otectus.mcakingdoms.perf.KingdomsTiming").getMethod(method).invoke(null);
        } catch (ReflectiveOperationException | LinkageError absent) {
            // The old build has no timing; total server time is still recorded.
        }
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void tick(TickEvent.ServerTickEvent event) {
        if (config == null || done) return;
        MinecraftServer server = event.getServer();
        int tick = server.getTickCount();
        if (event.phase == TickEvent.Phase.START) {
            try {
                startTick(server, tick);
            } catch (RuntimeException failure) {
                LOGGER.error("kdbench: scenario step failed at tick {}", tick, failure);
                fail(server, failure);
            }
            return;
        }
        // END: window boundaries are handled after the recorder's END handler (LOWEST) on the next tick's START.
    }

    private static void startTick(MinecraftServer server, int tick) {
        if (config.has("setup") && tick == config.get("setupTick").getAsInt()) setup(server);
        for (JsonElement c : array("commands")) {
            JsonObject command = c.getAsJsonObject();
            if (command.get("tick").getAsInt() == tick) run(server, command.get("command").getAsString());
        }
        for (int[] wave : waves) if (tick >= wave[0] && tick < wave[1] && (tick - wave[0]) % wave[2] == 0) wave(server, wave);
        if (config.has("saveAllEvery")) {
            int every = config.get("saveAllEvery").getAsInt(), offset = config.get("saveAllOffset").getAsInt();
            if (tick >= firstWindowTick && (tick - offset) % every == 0) {
                Recorder.flag(Recorder.FLAG_SAVE_ALL);
                run(server, "save-all");
            }
        }
        int boundary = tick - firstWindowTick;
        if (boundary >= 0 && boundary % windowTicks == 0) {
            int index = boundary / windowTicks;
            if (window >= 0) closeWindow(server);
            if (index < windows) openWindow(server, index);
            else finish(server);
        }
    }

    private static void openWindow(MinecraftServer server, int index) {
        window = index;
        timing("reset");
        windowStart = Probe.snapshot(server);
        Recorder.begin(windowTicks);
        LOGGER.info("kdbench: window {} started at tick {}", index, server.getTickCount());
    }

    private static void closeWindow(MinecraftServer server) {
        try {
            Recorder.end(results.resolve("window-" + window + ".csv"));
            JsonObject summary = new JsonObject();
            summary.add("start", windowStart);
            summary.add("end", Probe.snapshot(server));
            Files.writeString(results.resolve("window-" + window + ".json"), GSON.toJson(summary), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
        LOGGER.info("kdbench: window {} ended at tick {}", window, server.getTickCount());
    }

    private static void finish(MinecraftServer server) {
        done = true;
        try {
            Files.createDirectories(results);
            Files.writeString(results.resolve("done.txt"), "PASS kdbench " + config.get("label").getAsString() + " windows " + windows + "\n");
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
        LOGGER.info("kdbench: DONE");
        if (!config.has("stop") || config.get("stop").getAsBoolean()) server.halt(false);
    }

    private static void fail(MinecraftServer server, RuntimeException failure) {
        done = true;
        try {
            Files.createDirectories(results);
            Files.writeString(results.resolve("done.txt"), "FAIL " + failure + "\n");
        } catch (IOException ignored) {
        }
        server.halt(false);
    }

    private static JsonArray array(String key) {
        return config.has(key) ? config.getAsJsonArray(key) : new JsonArray();
    }

    private static void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    private static void setup(MinecraftServer server) {
        JsonObject setup = config.getAsJsonObject("setup");
        for (JsonElement b : setup.has("bots") ? setup.getAsJsonArray("bots") : new JsonArray()) {
            JsonObject bot = b.getAsJsonObject();
            List<double[]> route = new ArrayList<>();
            for (JsonElement p : bot.getAsJsonArray("route")) route.add(new double[]{p.getAsJsonArray().get(0).getAsDouble(), p.getAsJsonArray().get(1).getAsDouble()});
            ServerPlayer player = Bots.join(server, bot.get("name").getAsString(), bot.get("dim").getAsString(), route,
                    bot.get("speed").getAsDouble(), !bot.has("loop") || bot.get("loop").getAsBoolean());
            if (bot.has("op") && bot.get("op").getAsBoolean()) server.getPlayerList().op(player.getGameProfile());
            if (bot.has("residence")) {
                JsonArray at = bot.getAsJsonArray("residence");
                var api = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server);
                var found = api.getSettlementAt(server.overworld(), new BlockPos(at.get(0).getAsInt(), 64, at.get(1).getAsInt()));
                if (found.isPresent()) api.setResidence(player, found.get().id());
                else LOGGER.warn("kdbench: no settlement at {} for {}'s residence", at, bot.get("name").getAsString());
            }
        }
        for (JsonElement m : setup.has("pens") ? setup.getAsJsonArray("pens") : new JsonArray()) pen(server, m.getAsJsonObject());
        for (JsonElement w : setup.has("poiWaves") ? setup.getAsJsonArray("poiWaves") : new JsonArray()) {
            JsonObject wave = w.getAsJsonObject();
            waves.add(new int[]{wave.get("from").getAsInt(), wave.get("to").getAsInt(), wave.get("every").getAsInt(),
                    wave.get("x").getAsInt(), wave.get("z").getAsInt(), wave.get("count").getAsInt(), 0});
        }
        LOGGER.info("kdbench: setup done at tick {} with {} bot(s)", server.getTickCount(), Bots.BOTS.size());
    }

    /** A walled pen of unrelated living mobs (a mob farm stand-in), kept loaded by a forced chunk. */
    private static void pen(MinecraftServer server, JsonObject pen) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation(pen.get("dim").getAsString())));
        int x = pen.get("x").getAsInt(), z = pen.get("z").getAsInt(), count = pen.get("count").getAsInt();
        EntityType<?> type = EntityType.byString(pen.get("type").getAsString()).orElseThrow();
        level.setChunkForced(x >> 4, z >> 4, true);
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1;
        for (int dx = -1; dx <= 16; dx++) for (int dz = -1; dz <= 16; dz++) {
            boolean wall = dx == -1 || dz == -1 || dx == 16 || dz == 16;
            level.setBlock(new BlockPos((x & ~15) + dx, y - 1, (z & ~15) + dz), Blocks.STONE.defaultBlockState(), 2);
            for (int dy = 0; dy < 3; dy++)
                level.setBlock(new BlockPos((x & ~15) + dx, y + dy, (z & ~15) + dz), wall ? Blocks.GLASS.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
        }
        var random = level.getRandom();
        for (int i = 0; i < count; i++) {
            BlockPos at = new BlockPos((x & ~15) + 1 + random.nextInt(14), y, (z & ~15) + 1 + random.nextInt(14));
            var entity = type.spawn(level, at, MobSpawnType.COMMAND);
            if (entity instanceof net.minecraft.world.entity.Mob mob) mob.setPersistenceRequired();
        }
    }

    /**
     * One step of a point-of-interest wave: beds are placed or broken in a strip beside a settlement, each posted as the
     * block event a player's edit would raise, so Kingdoms' own handlers see exactly what play would show them.
     */
    private static void wave(MinecraftServer server, int[] wave) {
        ServerLevel level = server.overworld();
        ServerPlayer actor = Bots.BOTS.isEmpty() ? null : Bots.BOTS.get(0).player;
        boolean place = (wave[6] & 1) == 0;
        for (int i = 0; i < wave[5]; i++) {
            int bx = wave[3] + (i % 16) * 2, bz = wave[4] + (i / 16) * 3;
            if (!level.hasChunk(bx >> 4, bz >> 4)) continue;
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            BlockPos pos = new BlockPos(bx, place ? y : y - 1, bz);
            // The head half is the bed's point of interest.
            BlockState bed = Blocks.WHITE_BED.defaultBlockState().setValue(net.minecraft.world.level.block.BedBlock.PART, net.minecraft.world.level.block.state.properties.BedPart.HEAD);
            if (place) {
                if (!level.getBlockState(pos).isAir()) continue;
                level.setBlock(pos, bed, 3);
                if (actor != null) MinecraftForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(BlockSnapshot.create(level.dimension(), level, pos), level.getBlockState(pos.below()), actor));
            } else {
                BlockState state = level.getBlockState(pos);
                if (!state.is(net.minecraft.tags.BlockTags.BEDS)) continue;
                if (actor != null) MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, actor));
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
            }
        }
        wave[6]++;
    }
}
