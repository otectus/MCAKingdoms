package dev.otectus.mcakingdoms.warfare;

import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.bus.api.SubscribeEvent;

public final class WarfareNetworkCleanup {
    private WarfareNetworkCleanup() { }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) { WarfareNetwork.forget(event.getEntity().getUUID()); }
    @SubscribeEvent public static void stopped(ServerStoppedEvent event) { WarfareNetwork.clear(); }
}
