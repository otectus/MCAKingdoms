package dev.otectus.mcakingdoms.perf;

import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * Tick boundaries and the operator command of {@link KingdomsTiming}: {@code /kingdoms maintenance perf start|stop|report|reset}
 * (permission level 3). The report is the same figures the benchmark reads; nothing is written to disk.
 */
public final class PerfEvents {
    private PerfEvents() {
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void aboutToStart(ServerAboutToStartEvent event) {
        KingdomsTiming.serverStarting();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) KingdomsTiming.tickBoundary();
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        // The maintenance node keeps the requirement of whichever registration creates it first (Brigadier merges children
        // only), so it states MaintenanceCommands' operator level too.
        event.getDispatcher().register(Commands.literal("kingdoms").then(Commands.literal("maintenance").requires(source -> source.hasPermission(2)).then(Commands.literal("perf")
                .requires(source -> source.hasPermission(3))
                .then(Commands.literal("start").executes(c -> {
                    KingdomsTiming.start();
                    c.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.perf.started", "MCA: Kingdoms timing started (figures reset)."), true);
                    return 1;
                }))
                .then(Commands.literal("stop").executes(c -> {
                    KingdomsTiming.stop();
                    c.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.perf.stopped", "MCA: Kingdoms timing stopped; the figures are kept until reset."), true);
                    return 1;
                }))
                .then(Commands.literal("reset").executes(c -> {
                    KingdomsTiming.reset();
                    c.getSource().sendSuccess(() -> Component.translatableWithFallback("command.mcakingdoms.perf.reset", "MCA: Kingdoms timing figures reset."), false);
                    return 1;
                }))
                .then(Commands.literal("report").executes(c -> {
                    for (String line : KingdomsTiming.summary()) c.getSource().sendSuccess(() -> Component.literal(line), false);
                    return 1;
                }))
                .then(Commands.literal("dump").executes(c -> {
                    String json = KingdomsTiming.dump();
                    c.getSource().sendSuccess(() -> Component.literal(json), false);
                    return 1;
                })))));
    }
}
