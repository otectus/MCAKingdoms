package dev.otectus.kdbench;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Benchmark harness for MCA: Kingdoms server performance (0.4.1). Loaded beside either Kingdoms jar under test; the
 * runtime driver ({@link Recorder}, {@link Bots}, {@link Scenario}) uses only Minecraft, Forge, Kingdoms' public API and
 * reflection, so the same harness binary measures the old and the new build. {@link Fixture} prepares saves and links to
 * Kingdoms internals; it is run only when preparing a fixture.
 */
@Mod("kdbench")
public final class KdBench {
    public KdBench() {
        MinecraftForge.EVENT_BUS.register(Recorder.class);
        MinecraftForge.EVENT_BUS.register(Bots.class);
        MinecraftForge.EVENT_BUS.register(Scenario.class);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void started(ServerStartedEvent event) {
        Scenario.load(event.getServer());
    }

    @SubscribeEvent
    public void commands(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("kdbench").requires(s -> s.hasPermission(4))
                .then(Commands.literal("fixture")
                        .then(Commands.argument("settlements", IntegerArgumentType.integer(1, 64))
                                .then(Commands.argument("residents", IntegerArgumentType.integer(1, 64))
                                        .then(Commands.argument("background", IntegerArgumentType.integer(0, 32))
                                                .then(Commands.argument("ageTicks", IntegerArgumentType.integer(0, 1_000_000))
                                                        .executes(c -> {
                                                            Fixture.start(c.getSource().getServer(), IntegerArgumentType.getInteger(c, "settlements"),
                                                                    IntegerArgumentType.getInteger(c, "residents"), IntegerArgumentType.getInteger(c, "background"),
                                                                    IntegerArgumentType.getInteger(c, "ageTicks"));
                                                            c.getSource().sendSuccess(() -> Component.literal("kdbench: fixture started"), false);
                                                            return 1;
                                                        }))))))
                .then(Commands.literal("inflate")
                        .then(Commands.argument("ledger", IntegerArgumentType.integer(0, 20_000))
                                .then(Commands.argument("news", IntegerArgumentType.integer(0, 2_000))
                                        .then(Commands.argument("applied", IntegerArgumentType.integer(0, 20_000))
                                                .then(Commands.argument("formerPeople", IntegerArgumentType.integer(0, 40_000))
                                                        .then(Commands.argument("edits", IntegerArgumentType.integer(0, 50_000))
                                                                .executes(c -> {
                                                                    String result = Fixture.inflate(c.getSource().getServer(), IntegerArgumentType.getInteger(c, "ledger"),
                                                                            IntegerArgumentType.getInteger(c, "news"), IntegerArgumentType.getInteger(c, "applied"),
                                                                            IntegerArgumentType.getInteger(c, "formerPeople"), IntegerArgumentType.getInteger(c, "edits"));
                                                                    c.getSource().getServer().saveEverything(false, true, true);
                                                                    c.getSource().sendSuccess(() -> Component.literal("kdbench: inflated: " + result), false);
                                                                    return 1;
                                                                })))))))
                .then(Commands.literal("addsettlements").then(Commands.argument("count", IntegerArgumentType.integer(1, 20_000)).executes(c -> {
                    String result = Fixture.addSettlements(c.getSource().getServer(), IntegerArgumentType.getInteger(c, "count"));
                    c.getSource().getServer().saveEverything(false, true, true);
                    c.getSource().sendSuccess(() -> Component.literal("kdbench: added settlements: " + result), false);
                    return 1;
                })))
                .then(Commands.literal("probe").executes(c -> {
                    c.getSource().sendSuccess(() -> Component.literal(Probe.snapshot(c.getSource().getServer()).toString()), false);
                    return 1;
                })));
    }
}
