package dev.otectus.kdbench;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.AttributeKey;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.network.NetworkConstants;

import java.util.ArrayList;
import java.util.List;

/**
 * Benchmark players: real {@link ServerPlayer}s joined through {@code PlayerList.placeNewPlayer} on an in-memory channel,
 * so they load and track chunks, tick, and receive (discarded) packets exactly like connected players. Each follows a
 * route of waypoints at a fixed speed; the harness plays the client's part by moving the player and calling
 * {@code doTick} once per server tick, as the play packet listener would. Packet encoding happens on Netty threads in a
 * real server and is skipped here; packet construction on the server thread is not.
 */
public final class Bots {
    private Bots() {
    }

    static final class Bot {
        final ServerPlayer player;
        final List<double[]> route;
        final double speed;
        final boolean loop;
        int next = 1;
        double x, y, z;
        boolean finished;

        Bot(ServerPlayer player, List<double[]> route, double speed, boolean loop) {
            this.player = player;
            this.route = route;
            this.speed = speed;
            this.loop = loop;
        }
    }

    static final List<Bot> BOTS = new ArrayList<>();

    static ServerPlayer join(MinecraftServer server, String name, String dimension, List<double[]> route, double speed, boolean loop) {
        GameProfile profile = new GameProfile(UUIDUtil.createOfflinePlayerUUID(name), name);
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION, new ResourceLocation(dimension)));
        if (level == null) throw new IllegalArgumentException("Unknown dimension " + dimension);
        ServerPlayer player = new ServerPlayer(server, server.overworld(), profile);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel channel = new EmbeddedChannel(new ChannelOutboundHandlerAdapter() {
            @Override
            public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
                ReferenceCountUtil.release(msg);
                promise.setSuccess();
            }

            @Override
            public void flush(ChannelHandlerContext ctx) {
            }
        }, connection);
        channel.attr(AttributeKey.<String>valueOf("fml:netversion")).set(NetworkConstants.NETVERSION);
        server.getPlayerList().placeNewPlayer(connection, player);
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().flying = true;
        player.getAbilities().invulnerable = true;
        player.onUpdateAbilities();
        double[] first = route.get(0);
        double y = surface(level, first[0], first[1], 120);
        if (player.serverLevel() != level) player.teleportTo(level, first[0], y, first[1], 0, 0);
        else player.teleportTo(first[0], y, first[1]);
        Bot bot = new Bot(player, route, speed, loop);
        bot.x = first[0];
        bot.y = y;
        bot.z = first[1];
        BOTS.add(bot);
        return player;
    }

    static double surface(ServerLevel level, double x, double z, double fallback) {
        int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
        if (!level.hasChunk(bx >> 4, bz >> 4)) return fallback;
        if (level.dimensionType().hasCeiling()) return 70;
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING, bx, bz) + 3;
    }

    static void clear() {
        BOTS.clear();
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.START || BOTS.isEmpty()) return;
        for (Bot bot : BOTS) {
            ServerPlayer player = bot.player;
            if (player.isRemoved() || player.hasDisconnected()) continue;
            if (!bot.finished && bot.speed > 0 && bot.route.size() > 1) step(bot);
            ServerLevel level = player.serverLevel();
            bot.y = surface(level, bot.x, bot.z, bot.y);
            player.absMoveTo(bot.x, bot.y, bot.z, player.getYRot(), player.getXRot());
            level.getChunkSource().move(player);
            player.doTick();
        }
    }

    private static void step(Bot bot) {
        double remaining = bot.speed;
        while (remaining > 0 && !bot.finished) {
            double[] target = bot.route.get(bot.next);
            double dx = target[0] - bot.x, dz = target[1] - bot.z;
            double distance = Math.sqrt(dx * dx + dz * dz);
            if (distance <= remaining) {
                bot.x = target[0];
                bot.z = target[1];
                remaining -= distance;
                bot.next++;
                if (bot.next >= bot.route.size()) {
                    if (bot.loop) bot.next = 0;
                    else bot.finished = true;
                }
            } else {
                bot.x += dx / distance * remaining;
                bot.z += dz / distance * remaining;
                remaining = 0;
            }
        }
    }
}
