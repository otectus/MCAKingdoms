package dev.otectus.mcakingdoms.clienttest;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.client.maps.ClientMapPoints;
import dev.otectus.mcakingdoms.client.maps.MapWaypoints;
import dev.otectus.mcakingdoms.compat.maps.MapPoints;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * Client acceptance of the client-side map integrations (0.4.0), one map mod per run ({@code mcakingdoms.clientTest.maps}
 * = {@code journeymap} or {@code xaero}). In a fresh flat world the player discovers a settlement 24 blocks away; its point
 * must reach the client, JourneyMap must draw it as a marker (journeymap), and the Ledger's "Add as map waypoint" must add
 * a waypoint the map mod then lists (both). A screenshot of the HUD (with the minimap) is kept.
 */
public final class MapClientHarness {
    static final String NAME = "Cartographer's Rest";
    private final Path output = Path.of(System.getProperty("mcakingdoms.clientTest.output"));
    private final String mode = System.getProperty("mcakingdoms.clientTest.maps", "journeymap");
    private final long started = System.currentTimeMillis();
    private final StringBuilder report = new StringBuilder();
    private boolean opening, prepared, added, done;
    private int settled, waited, shotIn = -1, confirmIn = -1;
    private volatile UUID settlement;
    private volatile BlockPos anchor;

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || done) return;
        Minecraft mc = Minecraft.getInstance();
        try {
            if (System.currentTimeMillis() - started > 600_000) throw new IllegalStateException("Map client run timed out at " + mc.screen + "; " + report);
            if (!opening && mc.screen instanceof TitleScreen) {
                opening = true;
                mc.options.pauseOnLostFocus = false;
                mc.createWorldOpenFlows().createFreshLevel("map-acceptance-" + started,
                        new LevelSettings("Map acceptance", GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                        new WorldOptions(8675309, false, false),
                        registry -> registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
            }
            if (mc.player == null || mc.getSingleplayerServer() == null) return;
            if (mc.screen != null && settled < 100) mc.setScreen(null);
            if (!prepared && ++settled > 160) { prepared = true; prepare(mc); }
            if (settlement == null) return;
            var point = ClientMapPoints.point(settlement);
            if (point.isEmpty()) { if (++waited > 400) throw new AssertionError("The settlement's map point never reached the client"); return; }
            if (mode.equals("atlas")) { atlas(mc); return; }
            if (!added) {
                added = true;
                report.append("PASS map point on the client: ").append(point.get()).append('\n');
                if (mode.equals("journeymap")) {
                    int markers = dev.otectus.mcakingdoms.client.maps.journeymap.JourneyMapMarkers.shown();
                    if (!dev.otectus.mcakingdoms.client.maps.journeymap.JourneyMapMarkers.attached() || markers < 1)
                        throw new AssertionError("JourneyMap did not attach or drew no marker: attached=" + dev.otectus.mcakingdoms.client.maps.journeymap.JourneyMapMarkers.attached() + " shown=" + markers);
                    report.append("PASS JourneyMap plugin attached; markers drawn: ").append(markers).append('\n');
                }
                var target = MapWaypoints.target();
                if (!target.name().toLowerCase().startsWith(mode.equals("xaero") ? "xaero" : "journeymap"))
                    throw new AssertionError("Expected the " + mode + " waypoint target, got " + target);
                var result = MapWaypoints.add(point.get().name(), point.get().pos(), point.get().dimension(), point.get().color());
                var expected = mode.equals("xaero") ? MapWaypoints.Result.CONFIRM : MapWaypoints.Result.ADDED;
                if (result != expected) throw new AssertionError("The map mod answered " + result + ", expected " + expected);
                report.append("PASS \"Add as map waypoint\" accepted by ").append(target).append(": ").append(result).append('\n');
                shotIn = mode.equals("xaero") ? -1 : 60;
                confirmIn = mode.equals("xaero") ? 40 : -1;
                return;
            }
            if (confirmIn > 0 && --confirmIn == 0) confirmXaero(mc);
            if (shotIn > 0 && --shotIn == 0) {
                Screenshot.grab(mc.gameDirectory, "maps-" + mode + ".png", mc.getMainRenderTarget(), message -> { });
                var names = mode.equals("journeymap") ? dev.otectus.mcakingdoms.client.maps.journeymap.JourneyMapMarkers.waypointNames() : XaeroProbe.names();
                if (!names.contains(NAME)) throw new AssertionError("The map mod does not list the waypoint: " + names);
                report.append("PASS the waypoint is listed by ").append(mode).append(": ").append(names).append('\n');
                complete(mc);
            }
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private int atlasStep, atlasWait, reportMark = -1;

    /**
     * Antique Atlas 4 (under Sinytra Connector): the settlement's Surveyor landmark reaches this client, Antique Atlas picks
     * MCA: Kingdoms' marker texture for it, and its atlas screen opens (screenshot).
     */
    private void atlas(Minecraft mc) throws Exception {
        atlasStep++;
        if (atlasStep == 1) report.append("PASS map point on the client (atlas run)\n");
        Object summary = Class.forName("folk.sisby.surveyor.WorldSummary").getMethod("of", net.minecraft.world.level.Level.class).invoke(null, mc.level);
        Object landmarks = summary.getClass().getMethod("landmarks").invoke(summary);
        var id = dev.otectus.mcakingdoms.compat.maps.SurveyorLandmarks.id(settlement);
        UUID owner = (UUID) Class.forName("folk.sisby.surveyor.client.SurveyorClient").getMethod("getClientUuid").invoke(null);
        boolean present = landmarks != null && Boolean.TRUE.equals(landmarks.getClass().getMethod("contains", UUID.class, ResourceLocation.class).invoke(landmarks, owner, id));
        if (!present) { if (atlasStep > 600) throw new AssertionError("The settlement's landmark never reached the client's Surveyor"); return; }
        if (shotIn < 0 && !added) {
            added = true;
            if (reportMark < 0) reportMark = report.length();
            report.append("PASS the landmark ").append(id).append(" reached the client's Surveyor\n");
            Object landmark = landmarks.getClass().getMethod("get", UUID.class, ResourceLocation.class).invoke(landmarks, owner, id);
            Class<?> textures = Class.forName("folk.sisby.antique_atlas.reloader.MarkerTextures");
            Object texture = textures.getMethod("fromLandmark", Class.forName("folk.sisby.surveyor.landmark.Landmark")).invoke(textures.getMethod("getInstance").invoke(null), landmark);
            Object textureId = texture.getClass().getMethod("id").invoke(texture);
            if (!String.valueOf(textureId).startsWith("mcakingdoms:")) throw new AssertionError("Antique Atlas does not use the settlement marker: " + textureId);
            report.append("PASS Antique Atlas draws it with ").append(textureId).append('\n');
            Class<?> data = Class.forName("folk.sisby.antique_atlas.WorldAtlasData");
            Object atlas = data.getMethod("getOrCreate", net.minecraft.resources.ResourceKey.class).invoke(null, mc.level.dimension());
            var visibleAt = new java.util.ArrayList<Integer>();
            for (int zoom = 0; zoom <= 6; zoom++) {
                var markers = (java.util.Map<?, ?>) data.getMethod("getAllMarkers", int.class).invoke(atlas, zoom);
                for (Object key : markers.keySet())
                    if (String.valueOf(key.getClass().getMethod("id").invoke(key)).equals(id.toString())) visibleAt.add(zoom);
            }
            if (visibleAt.size() < 7) {
                if (++atlasWait > 400) {
                    var worlds = (java.util.Map<?, ?>) data.getField("WORLDS").get(null);
                    var field = data.getDeclaredField("landmarkMarkers"); field.setAccessible(true);
                    var lines = new StringBuilder();
                    for (var e : worlds.entrySet()) lines.append(e.getKey()).append(" -> ").append(field.get(e.getValue())).append("; ");
                    throw new AssertionError("Antique Atlas does not list the settlement marker at every zoom: " + visibleAt + "; worlds: " + lines
                            + "; exploration: " + explorationDebug(landmarks)
                            + "; client summary is server summary: " + (summary == Class.forName("folk.sisby.surveyor.WorldSummary").getMethod("of", net.minecraft.world.level.Level.class).invoke(null, mc.getSingleplayerServer().overworld())));
                }
                added = false;
                report.setLength(reportMark);
                return;
            }
            report.append("PASS Antique Atlas lists the settlement marker at zoom levels ").append(visibleAt).append('\n');
            var screen = (net.minecraft.client.gui.screens.Screen) Class.forName("folk.sisby.antique_atlas.gui.AtlasScreen").getConstructor().newInstance();
            screen.getClass().getMethod("prepareToOpen").invoke(screen);
            mc.setScreen(screen);
            shotIn = 200;
            return;
        }
        if (shotIn > 0 && --shotIn == 0) {
            Screenshot.grab(mc.gameDirectory, "maps-atlas.png", mc.getMainRenderTarget(), message -> { });
            report.append("PASS the atlas screen opened\n");
            complete(mc);
        }
    }

    private static String explorationDebug(Object landmarks) {
        try {
            Object exploration = Class.forName("folk.sisby.surveyor.client.SurveyorClient").getMethod("getExploration").invoke(null);
            Object personal = Class.forName("folk.sisby.surveyor.client.SurveyorClient").getMethod("getPersonalExploration").invoke(null);
            Class<?> type = Class.forName("folk.sisby.surveyor.SurveyorExploration");
            Object keys = landmarks.getClass().getMethod("keySet", type).invoke(landmarks, exploration);
            Object all = landmarks.getClass().getMethod("keySet", type).invoke(landmarks, (Object) null);
            return exploration.getClass().getSimpleName() + " shared=" + type.getMethod("sharedPlayers").invoke(exploration)
                    + " personalShared=" + type.getMethod("sharedPlayers").invoke(personal) + " known=" + keys + " all=" + all
                    + " client uuid=" + Class.forName("folk.sisby.surveyor.client.SurveyorClient").getMethod("getClientUuid").invoke(null);
        } catch (Exception failure) {
            return "unreadable: " + failure;
        }
    }

    /**
     * Xaero's opened its own "Add Waypoint" screen, pre-filled: a screenshot of it, the name field checked, then the
     * player's confirmation (its Confirm button).
     */
    private void confirmXaero(Minecraft mc) {
        var screen = mc.screen;
        if (screen == null || !screen.getClass().getName().equals("xaero.common.gui.GuiAddWaypoint"))
            throw new AssertionError("Xaero's add-waypoint screen is not open: " + screen);
        Screenshot.grab(mc.gameDirectory, "maps-xaero-add-screen.png", mc.getMainRenderTarget(), message -> { });
        String confirm = net.minecraft.network.chat.Component.translatable("gui.xaero_confirm").getString();
        net.minecraft.client.gui.components.Button button = null;
        boolean prefilled = false;
        for (var child : screen.children()) {
            if (child instanceof net.minecraft.client.gui.components.Button b && b.getMessage().getString().equals(confirm)) button = b;
            if (child instanceof net.minecraft.client.gui.components.EditBox box && box.getValue().equals(NAME)) prefilled = true;
        }
        if (!prefilled) throw new AssertionError("Xaero's screen is not pre-filled with the settlement's name");
        if (button == null) throw new AssertionError("Xaero's screen has no " + confirm + " button");
        report.append("PASS Xaero's add-waypoint screen opened, pre-filled with ").append(NAME).append('\n');
        button.onPress();
        shotIn = 60;
    }

    /** On the integrated server: a settlement 24 blocks east of the player, discovered by them, and their points sent. */
    private void prepare(Minecraft mc) {
        var server = mc.getSingleplayerServer();
        UUID player = mc.player.getUUID();
        server.execute(() -> {
            try {
                var serverPlayer = server.getPlayerList().getPlayer(player);
                var level = server.overworld();
                BlockPos at = serverPlayer.blockPosition().offset(24, 0, 0);
                var view = McaKingdomsApi.get(server).registerCandidate(level, SettlementCandidate.manual(level.dimension(), at, 16,
                        new ResourceLocation("mcakingdoms_client_test:maps"), "maps-" + started, NAME));
                McaKingdomsApi.get(server).setKingdom(view.id(), new ResourceLocation("mcakingdoms:yew"));
                SettlementKnowledge.get(server).discover(player, view.id());
                MapPoints.refresh(serverPlayer, true);
                anchor = view.anchor();
                settlement = view.id();
                report.append("Settlement ").append(view.displayName()).append(" at ").append(anchor.toShortString()).append('\n');
            } catch (Throwable failure) {
                fail(failure);
            }
        });
    }

    private void complete(Minecraft mc) throws Exception {
        Files.writeString(output.resolve("MAPS_" + mode.toUpperCase() + "_PASS.txt"), report);
        done = true;
        mc.execute(() -> {
            if (mc.level != null) mc.level.disconnect();
            mc.clearLevel();
            mc.stop();
        });
    }

    private void fail(Throwable failure) {
        failure.printStackTrace();
        done = true;
        try {
            Files.writeString(output.resolve("MAPS_" + mode.toUpperCase() + "_FAIL.txt"), failure + "\n" + report);
        } catch (Exception ignored) {
        }
        Minecraft.getInstance().execute(() -> Minecraft.getInstance().stop());
    }

    /** Reads back Xaero's current waypoint set, the way the minimap's waypoint menu reads it. */
    static final class XaeroProbe {
        static java.util.List<String> names() throws Exception {
            Object minimap = Class.forName("xaero.hud.minimap.BuiltInHudModules").getField("MINIMAP").get(null);
            Object session = minimap.getClass().getMethod("getCurrentSession").invoke(minimap);
            Object world = session.getClass().getMethod("getWorldManager").invoke(session);
            Object current = world.getClass().getMethod("getCurrentWorld").invoke(world);
            Object set = current.getClass().getMethod("getCurrentWaypointSet").invoke(current);
            var out = new java.util.ArrayList<String>();
            for (Object waypoint : (Iterable<?>) set.getClass().getMethod("getWaypoints").invoke(set))
                out.add((String) waypoint.getClass().getMethod("getName").invoke(waypoint));
            return out;
        }
    }
}
