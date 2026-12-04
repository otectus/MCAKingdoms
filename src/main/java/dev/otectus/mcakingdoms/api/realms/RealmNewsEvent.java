package dev.otectus.mcakingdoms.api.realms;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;

import java.util.List;
import java.util.UUID;

/**
 * Posted on the Forge bus, on the server thread, after a public realm news entry was committed (once per entry).
 * {@code key} is a translation key and {@code args} its arguments. Private and realm-only entries are not posted.
 */
public final class RealmNewsEvent extends Event {
    private final MinecraftServer server;
    private final UUID realm, id;
    private final String key;
    private final List<String> args;

    public RealmNewsEvent(MinecraftServer server, UUID id, UUID realm, String key, List<String> args) {
        this.server = server;
        this.id = id;
        this.realm = realm;
        this.key = key;
        this.args = List.copyOf(args);
    }

    public MinecraftServer server() { return server; }
    public UUID id() { return id; }
    public UUID realm() { return realm; }
    public String key() { return key; }
    public List<String> args() { return args; }
}
