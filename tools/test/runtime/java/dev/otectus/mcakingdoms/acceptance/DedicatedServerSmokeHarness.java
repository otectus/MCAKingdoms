package dev.otectus.mcakingdoms.acceptance;

import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/** Packaged-server smoke harness for NeoForge 1.21.1; never bundled in release jars. */
@Mod("mcakingdoms_acceptance")
public final class DedicatedServerSmokeHarness {
    private MinecraftServer server;
    private long tick;
    private boolean finished;
    private final TreeMap<Long, List<Runnable>> scheduled = new TreeMap<>();

    public DedicatedServerSmokeHarness(IEventBus modBus, ModContainer container) {
        NeoForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void start(ServerStartedEvent event) {
        server = event.getServer();
        String phase = System.getProperty("mcakingdoms.acceptance.integration");
        if (phase == null) {
            finished = true;
            return;
        }
        try {
            if (phase.startsWith("politics")) {
                PoliticalSmokeScenario.run(
                        server,
                        phase,
                        (delay, action) -> scheduled.computeIfAbsent(tick + delay, ignored -> new ArrayList<>()).add(action),
                        this::finish
                );
                return;
            }
            throw new IllegalArgumentException("Unsupported NeoForge smoke phase: " + phase);
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    @SubscribeEvent
    public void tick(ServerTickEvent.Post event) {
        if (server == null || finished) {
            return;
        }
        tick++;
        try {
            while (!scheduled.isEmpty() && scheduled.firstKey() <= tick) {
                for (Runnable action : scheduled.pollFirstEntry().getValue()) {
                    action.run();
                }
            }
            if (tick > 650) {
                throw new IllegalStateException("NeoForge dedicated-server smoke timed out");
            }
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private void fail(Throwable failure) {
        failure.printStackTrace();
        finish("FAIL " + failure);
    }

    private void finish(String result) {
        if (finished) {
            return;
        }
        finished = true;
        try {
            Files.writeString(Path.of("mca-lifecycle-results.txt"), result + System.lineSeparator());
        } catch (Exception err) {
            throw new RuntimeException(err);
        }
        System.out.println(result);
        server.halt(false);
    }
}
