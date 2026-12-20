package showcase;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Opt-in client for a disposable local flat world. */
@Mod("mcakingdoms_showcase")
public class Gallery {
    static final Path ROOT = Path.of(System.getProperty("showcase.root"));
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    static int titleTicks, ticks, shotWait = -1;
    static boolean requested;
    static long lastControl;
    static String shotName, lastEvent = "boot";
    static final Deque<JsonObject> queue = new ArrayDeque<>();

    public Gallery() { MinecraftForge.EVENT_BUS.register(this); }

    @SubscribeEvent public void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            mc.options.pauseOnLostFocus = false;
            mc.options.bobView().set(false);
            mc.options.enableVsync().set(false);
            mc.options.framerateLimit().set(260);
            if (ticks++ % 10 == 0) control(mc);
            if (mc.player == null || mc.level == null) {
                if (mc.screen instanceof TitleScreen && !requested && ++titleTicks > 35) {
                    requested = true;
                    mc.options.renderDistance().set(10);
                    mc.options.simulationDistance().set(6);
                    mc.options.guiScale().set(3);
                    mc.getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
                    mc.resizeDisplay();
                    Path saved = Path.of(System.getProperty("showcase.world"));
                    if (Files.exists(saved)) { mc.createWorldOpenFlows().loadLevel(new TitleScreen(), Files.readString(saved).trim()); return; }
                    String name = "KingdomsShowcase-" + System.currentTimeMillis();
                    Files.writeString(saved, name);
                    long seed = Long.parseLong(System.getProperty("showcase.seed", "20261214"));
                    mc.createWorldOpenFlows().createFreshLevel(name,
                        new LevelSettings("Kingdoms Showcase", GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                        new WorldOptions(seed, true, false),
                        a -> a.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
                }
                return;
            }
            if (mc.getOverlay() != null) return;
            if (mc.screen != null && mc.screen.getClass().getSimpleName().equals("DestinyScreen")) mc.setScreen(null);
            if (shotWait < 0 && !queue.isEmpty()) apply(mc, queue.poll());
            if (shotWait >= 0 && --shotWait < 0 && shotName != null) {
                String file = shotName + ".png";
                Screenshot.grab(ROOT.resolve("captures").toFile(), file, mc.getMainRenderTarget(), m -> {});
                lastEvent = "saved " + file;
                System.out.println("GALLERY saved " + file + " screen=" + (mc.screen == null ? "none" : mc.screen.getClass().getSimpleName()));
            }
        } catch (Throwable ex) { lastEvent = "error " + ex; ex.printStackTrace(); }
    }

    static void control(Minecraft mc) throws Exception {
        Path file = ROOT.resolve("control.json");
        if (!Files.exists(file)) return;
        long modified = Files.getLastModifiedTime(file).toMillis();
        if (modified == lastControl) return;
        lastControl = modified;
        JsonElement root = JsonParser.parseString(Files.readString(file));
        if (root.isJsonArray()) for (var step : root.getAsJsonArray()) queue.add(step.getAsJsonObject());
        else queue.add(root.getAsJsonObject());
        lastEvent = "queued " + queue.size();
    }

    /** One step: any of stop, gui, fov, time, commands, chat, camera, screen, shot (shot waits for capture). */
    static void apply(Minecraft mc, JsonObject s) throws Exception {
        if (s.has("fps")) System.out.println("LINE FPS " + mc.getFps());
        if (s.has("reload")) mc.reloadResourcePacks();
        if (s.has("stop")) { mc.stop(); return; }
        if (s.has("gui")) mc.options.hideGui = !s.get("gui").getAsBoolean();
        if (s.has("scale")) { mc.options.guiScale().set(s.get("scale").getAsInt()); mc.resizeDisplay(); }
        if (s.has("fov")) mc.options.fov().set(s.get("fov").getAsInt());
        var server = mc.getSingleplayerServer();
        if (s.has("duty")) server.execute(() -> {
            try { Muster.step(server, s.get("duty").getAsString()); }
            catch (Throwable error) { error.printStackTrace(); }
        });
        if (s.has("commands")) {
            var commands = s.getAsJsonArray("commands");
            server.execute(() -> {
                var p = server.getPlayerList().getPlayers().get(0);
                for (var cmd : commands) {
                    int r = server.getCommands().performPrefixedCommand(p.createCommandSourceStack().withPermission(4), cmd.getAsString());
                    System.out.println("GALLERY cmd(" + r + ") " + cmd.getAsString());
                }
            });
        }
        if (s.has("chat")) for (var cmd : s.getAsJsonArray("chat")) mc.player.connection.sendCommand(cmd.getAsString());
        if (s.has("camera")) camera(mc, s.getAsJsonObject("camera"));
        if (s.has("shot")) { shotName = s.get("shot").getAsString(); shotWait = s.has("delay") ? s.get("delay").getAsInt() : 40; }
        else if (s.has("delay")) { shotName = null; shotWait = s.get("delay").getAsInt(); }
        lastEvent = "applied " + s.keySet();
    }


    static void camera(Minecraft mc, JsonObject s) {
        double x = s.get("x").getAsDouble(), y = s.get("y").getAsDouble(), z = s.get("z").getAsDouble();
        float yaw, pitch;
        if (s.has("tx")) {
            double tx = s.get("tx").getAsDouble(), ty = s.get("ty").getAsDouble(), tz = s.get("tz").getAsDouble();
            yaw = (float) Math.toDegrees(Math.atan2(-(tx - x), tz - z));
            pitch = (float) -Math.toDegrees(Math.atan2(ty - y, Math.hypot(tx - x, tz - z)));
        } else { yaw = s.get("yaw").getAsFloat(); pitch = s.get("pitch").getAsFloat(); }
        var server = mc.getSingleplayerServer();
        double eye = mc.player.getEyeHeight();
        server.execute(() -> {
            var p = server.getPlayerList().getPlayers().get(0);
            p.getAbilities().flying = true; p.onUpdateAbilities();
            p.teleportTo(server.overworld(), x, y - eye, z, yaw, pitch);
        });
        mc.player.getAbilities().flying = true;
        mc.player.setPos(x, y - eye, z);
        mc.player.setYRot(yaw); mc.player.yRotO = yaw; mc.player.setYHeadRot(yaw);
        mc.player.setXRot(pitch); mc.player.xRotO = pitch;
        mc.player.setDeltaMovement(0, 0, 0);
    }

}