package dev.otectus.mcakingdoms.clienttest;

import dev.otectus.mcakingdoms.client.*;
import dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Opt-in NeoForge 1.21.1 client harness verifying essential screen scenarios (Hub, form & review,
 * War Room, settings, and Homelands map) across required scaled viewports (SPEC-22 / PA-02).
 * Never shipped in release jars.
 */
@Mod("mcakingdoms_client_test")
public final class NeoForgeClientHarness {
    public enum Scenario {
        HUB,
        FORM_AND_REVIEW,
        WAR_ROOM,
        SETTINGS,
        HOMELANDS_MAP
    }

    private final List<Scenario> scenarios = List.of(Scenario.values());
    private final int[][] viewports = new int[][] { { 320, 240 }, { 427, 240 }, { 640, 360 } };
    private int index;
    private int ticks;
    private boolean finished;

    public NeoForgeClientHarness(IEventBus modBus) {
        if (Boolean.getBoolean("mcakingdoms.clientTest.capitalsCharter")) {
            NeoForge.EVENT_BUS.register(new CapitalsCharterClientHarness());
        } else if (Boolean.getBoolean("mcakingdoms.clientTest.enabled")) {
            NeoForge.EVENT_BUS.register(this);
        }
    }

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) {
        if (finished) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof TitleScreen || mc.player == null) return;
        ticks++;
        if (ticks < 10) return;

        int totalSteps = scenarios.size() * viewports.length;
        if (index >= totalSteps) {
            finished = true;
            writeSummary("PASS (" + totalSteps + " scenario/viewport checks)");
            return;
        }
        Scenario scenario = scenarios.get(index % scenarios.size());
        int[] vp = viewports[index / scenarios.size()];
        Screen screen = buildScreen(scenario);
        screen.init(mc, vp[0], vp[1]);
        assertWidgetsClean(scenario + "@" + vp[0] + "x" + vp[1], screen, vp[0], vp[1]);
        index++;
        ticks = 0;
    }

    public static Screen buildScreen(Scenario scenario) {
        return switch (scenario) {
            case HUB -> new KingdomActionsScreen(null, "", "");
            case FORM_AND_REVIEW -> new KingdomActionsScreen(null, "realm.muster", "");
            case WAR_ROOM -> new WarRoomV2Screen(null, UUID.randomUUID(), "Test Town");
            case SETTINGS -> new KingdomsSettingsScreen(null);
            case HOMELANDS_MAP -> new HomelandsMapScreen(null);
        };
    }

    /** Verifies every visible widget fits inside the viewport and no two visible interactive widgets overlap. */
    public static void assertWidgetsClean(String label, Screen screen, int width, int height) {
        List<AbstractWidget> visible = new ArrayList<>();
        for (GuiEventListener child : screen.children()) {
            if (child instanceof AbstractWidget w && w.visible && w.getWidth() > 0 && w.getHeight() > 0) {
                if (w.getX() < 0 || w.getY() < 0 || w.getX() + w.getWidth() > width + 2 || w.getY() + w.getHeight() > height + 2) {
                    throw new AssertionError(label + ": widget out of bounds (" + w.getMessage().getString()
                            + " at " + w.getX() + "," + w.getY() + " " + w.getWidth() + "x" + w.getHeight()
                            + " in " + width + "x" + height + ")");
                }
                visible.add(w);
            }
        }
        for (int i = 0; i < visible.size(); i++) {
            AbstractWidget a = visible.get(i);
            for (int j = i + 1; j < visible.size(); j++) {
                AbstractWidget b = visible.get(j);
                boolean overlap = a.getX() < b.getX() + b.getWidth()
                        && a.getX() + a.getWidth() > b.getX()
                        && a.getY() < b.getY() + b.getHeight()
                        && a.getY() + a.getHeight() > b.getY();
                if (overlap) {
                    throw new AssertionError(label + ": widgets overlap: '"
                            + a.getMessage().getString() + "' and '" + b.getMessage().getString() + "'");
                }
            }
        }
    }

    private static void writeSummary(String line) {
        String out = System.getProperty("mcakingdoms.clientTest.output");
        if (out == null || out.isBlank()) return;
        try {
            Path dir = Path.of(out);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("result.txt"), line + "\n");
        } catch (Exception ignored) { }
    }
}
