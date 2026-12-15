package dev.otectus.mcakingdoms.compat.townstead;

import dev.otectus.mcakingdoms.api.townstead.KingdomsTownsteadApi;
import dev.otectus.mcakingdoms.api.townstead.TownsteadCapability;
import dev.otectus.mcakingdoms.api.townstead.TownsteadVillageLifeView;
import dev.otectus.mcakingdoms.api.townstead.TownsteadVillagerNeedsView;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What Living Realms (0.4.0) may ask of Townstead, through Townstead's public api.v1 only (no mixin, no internal class):
 * village welfare reads, one relative need write with a cause id, schedule reads and writes, active order outputs and a
 * resident's last record. Every call is total: without Townstead, without a session or without the capability it returns
 * an empty or refused answer, and the caller keeps its native behaviour. Server thread only.
 */
public final class TownsteadRealmBridge {
    /** The cause id Living Realms writes under, so Townstead (and its {@code denyApiSources} config) can tell them apart. */
    public static final ResourceLocation RELIEF = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "realm_relief");
    public static final ResourceLocation LEASE = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "realm_lease");

    private TownsteadRealmBridge() {
    }

    private static Optional<TownsteadBackend> backend(MinecraftServer server) {
        if (server == null) return Optional.empty();
        return TownsteadRuntime.session(server).map(s -> s.service().backendImpl());
    }

    public static boolean can(MinecraftServer server, TownsteadCapability capability) {
        return backend(server).map(b -> b.capabilities().contains(capability)).orElse(false);
    }

    /** {@code v1}, {@code legacy}, {@code mca} or {@code none}. */
    public static String backendId(MinecraftServer server) {
        return backend(server).map(TownsteadBackend::id).orElse("none");
    }

    public static Optional<TownsteadVillageLifeView> life(MinecraftServer server, UUID settlement) {
        try { return KingdomsTownsteadApi.get(server).villageLife(settlement); }
        catch (RuntimeException absent) { return Optional.empty(); }
    }

    public static Optional<TownsteadVillagerNeedsView> needs(MinecraftServer server, Entity villager) {
        try { return KingdomsTownsteadApi.get(server).villagerNeeds(villager); }
        catch (RuntimeException absent) { return Optional.empty(); }
    }

    public static TownsteadBackend.NeedWrite adjustNeed(MinecraftServer server, Entity villager, String need, int delta, ResourceLocation cause) {
        return backend(server).map(b -> b.adjustNeed(villager, need, delta, cause)).orElse(new TownsteadBackend.NeedWrite("UNAVAILABLE", 0, 0, 0));
    }

    public static Optional<TownsteadBackend.ScheduleState> schedule(MinecraftServer server, Entity villager) {
        return backend(server).flatMap(b -> b.scheduleState(villager));
    }

    public static boolean applySchedule(MinecraftServer server, Entity villager, TownsteadBackend.ScheduleState state, ResourceLocation cause) {
        return backend(server).map(b -> b.applySchedule(villager, state, cause)).orElse(false);
    }

    /** Item ids that active (unpaused) Townstead work orders of the settlement's villages produce. */
    public static Set<String> producedItems(MinecraftServer server, UUID settlement) {
        Set<String> out = new LinkedHashSet<>();
        var backend = backend(server).orElse(null);
        if (backend == null || !backend.capabilities().contains(TownsteadCapability.READ_WORK_ORDERS)) return out;
        try {
            for (var village : KingdomsTownsteadApi.get(server).villages(settlement))
                for (var site : backend.worksites(server, village.dimension(), village.villageId()))
                    for (var order : backend.orders(server, site.id()))
                        if (!order.paused()) out.add(order.product().orElse(order.output()).toString());
        } catch (RuntimeException unavailable) {
            return Set.of();
        }
        return out;
    }

    /** Townstead's last record of a resident: present-and-alive, present-and-dead, or empty when Townstead has none. */
    public static Optional<Boolean> alive(MinecraftServer server, UUID villager) {
        return backend(server).flatMap(b -> b.record(server, villager)).map(TownsteadBackend.ResidentRecord::alive);
    }
}
