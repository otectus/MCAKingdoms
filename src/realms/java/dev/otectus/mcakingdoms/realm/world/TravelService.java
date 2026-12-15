package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.*;

/**
 * Travel custody of real people (handoff 7.5, 8.1): a person leaving on a long journey (emigration, a founding
 * expedition, a march) is handed over as their saved entity data and comes back as the same entity, with the same UUID,
 * name, family, inventory and memories. A journey is never a death and never a copy.
 *
 * <p>Every hand-over is journaled before the world changes and confirmed by a world save afterwards. A record that was
 * not confirmed when the server stopped is reconciled on the next run by looking for the entity where it would be:
 * found means the hand-over did not happen (the journey is cancelled, or the arrival already happened); absent means it
 * did (the journey continues, or the arrival is repeated from the saved data). One person is therefore in the world or
 * in custody, never both and never neither.
 */
public final class TravelService {
    private TravelService() {
    }

    public static final String PACKING = "PACKING", PACKED = "PACKED", ARRIVING = "ARRIVING", RECONCILE_ORIGIN = "RECONCILE_ORIGIN",
            RECONCILE_DESTINATION = "RECONCILE_DESTINATION", DONE = "DONE", CANCELLED = "CANCELLED";
    private static final TicketType<ChunkPos> TICKET = TicketType.create("mcakingdoms_travel", Comparator.comparingLong(ChunkPos::toLong), 600);

    /** Hands a loaded person over to travel custody: call inside a commit that already recorded {@code travel}. */
    public static void journal(RealmState s, Society.Travel travel, Mob entity) {
        CompoundTag tag = new CompoundTag();
        entity.save(tag);
        travel.entityNbt = tag.toString();
        travel.state = PACKING;
        travel.reason = travel.reason == null ? "" : travel.reason;
        s.travel.put(travel.person, travel);
        var p = s.people.get(travel.person);
        if (p != null) {
            p.status = Society.PersonStatus.TRAVELING;
            p.lastDimension = entity.level().dimension().location().toString();
            p.lastPos = entity.blockPosition().asLong();
        }
    }

    /** After the journal commit: the entity leaves the world (not killed; it is in custody). */
    public static void leave(Mob entity) {
        entity.stopRiding();
        entity.ejectPassengers();
        entity.discard();
    }

    /** A world save confirms journeys and arrivals recorded before it. */
    public static void confirmAfterSave(RealmState s) {
        confirmAfterSave(s, null);
    }

    /** A dimension save confirms journeys packed from that dimension and arrivals targeting it. */
    public static void confirmAfterSave(RealmState s, String dimension) {
        for (var t : s.travel.values()) {
            if (t.state.equals(PACKING)) {
                var person = s.people.get(t.person);
                String origin = person == null || person.lastDimension == null || person.lastDimension.isEmpty()
                        ? t.dimension : person.lastDimension;
                if (dimension == null || dimension.equals(origin)) t.state = PACKED;
            } else if (t.state.equals(ARRIVING)) {
                if (dimension == null || dimension.equals(t.dimension)) t.state = DONE;
            }
        }
        s.travel.values().removeIf(t -> t.state.equals(DONE) || t.state.equals(CANCELLED));
    }

    /** At server start, every unconfirmed hand-over is reconciled against the world before anything else uses it. */
    public static void startRun(RealmState s) {
        for (var t : s.travel.values()) {
            if (t.state.equals(PACKING)) t.state = RECONCILE_ORIGIN;
            else if (t.state.equals(ARRIVING)) t.state = RECONCILE_DESTINATION;
        }
    }

    public static boolean tick(MinecraftServer server, RealmState s) {
        return tick(server, s, null);
    }

    /** Due arrivals whose destination is loaded (or briefly ticketed) materialize; reconciliations resolve. Returns changes. */
    public static boolean tick(MinecraftServer server, RealmState s, Effects fx) {
        boolean changed = false;
        for (var t : new ArrayList<>(s.travel.values())) {
            switch (t.state) {
                case RECONCILE_ORIGIN -> changed |= reconcile(server, s, t, true);
                case RECONCILE_DESTINATION -> changed |= reconcile(server, s, t, false);
                case PACKED -> { if (s.clock >= t.arriveAt) changed |= arrive(server, s, t, fx); }
                default -> { }
            }
        }
        return changed;
    }

    static ServerLevel level(MinecraftServer server, String dimension) {
        ResourceLocation id = ResourceLocation.tryParse(dimension);
        return id == null ? null : server.getLevel(ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, id));
    }

    /** Looks for the person where the unconfirmed step left them; loads that chunk briefly when needed. */
    static boolean reconcile(MinecraftServer server, RealmState s, Society.Travel t, boolean origin) {
        var person = s.people.get(t.person);
        String dimension = origin ? (person == null ? t.dimension : person.lastDimension) : t.dimension;
        long pos = origin ? (person == null ? t.destination : person.lastPos) : t.destination;
        ServerLevel level = level(server, dimension);
        if (level == null) return false;
        ChunkPos chunk = new ChunkPos(BlockPos.of(pos));
        level.getChunkSource().addRegionTicket(TICKET, chunk, 1, chunk);
        if (!level.areEntitiesLoaded(chunk.toLong())) return false;
        boolean present = level.getEntity(t.person) != null;
        if (origin) {
            if (present) {
                t.state = CANCELLED;
                if (person != null) person.status = Society.PersonStatus.RESIDENT;
                LogUtils.getLogger().info("[MCA: Kingdoms] A journey of {} had not left before the server stopped; it was cancelled", t.person);
            } else {
                t.state = PACKED;
            }
        } else {
            if (present) {
                t.state = DONE;
                finish(s, t);
            } else {
                t.state = PACKED;
                t.arriveAt = s.clock;
            }
        }
        return true;
    }

    static boolean arrive(MinecraftServer server, RealmState s, Society.Travel t, Effects fx) {
        ServerLevel level = level(server, t.dimension);
        if (level == null) return false;
        BlockPos target = BlockPos.of(t.destination);
        ChunkPos chunk = new ChunkPos(target);
        level.getChunkSource().addRegionTicket(TICKET, chunk, 1, chunk);
        if (!level.areEntitiesLoaded(chunk.toLong())) return false;
        if (level.getEntity(t.person) != null) {
            // Already here (an earlier arrival was saved): never create a second body.
            t.state = DONE;
            finish(s, t);
            return true;
        }
        try {
            TagParser.parseTag(t.entityNbt);
            String dim = t.dimension;
            UUID person = t.person;
            String nbt = t.entityNbt;
            long dest = t.destination;
            if (fx != null) {
                t.state = ARRIVING;
                t.materializedAt = s.clock;
                finish(s, t);
                fx.later(srv -> spawnArrival(srv, dim, person, nbt, dest));
                return true;
            }
            if (!spawnArrival(server, dim, person, nbt, dest)) {
                t.reason = "the saved person could not be restored; kept for operator recovery";
                return false;
            }
            t.state = ARRIVING;
            t.materializedAt = s.clock;
            finish(s, t);
            return true;
        } catch (Exception failure) {
            t.reason = "arrival failed: " + failure.getMessage();
            return false;
        }
    }

    private static boolean spawnArrival(MinecraftServer server, String dimension, UUID personId, String entityNbt, long destination) {
        ServerLevel level = level(server, dimension);
        if (level == null) return false;
        if (level.getEntity(personId) != null) return true;
        try {
            CompoundTag tag = TagParser.parseTag(entityNbt);
            BlockPos target = BlockPos.of(destination);
            BlockPos ground = SafeGround.find(level, target, 4).orElse(null);
            if (ground == null) return false;
            Entity entity = EntityType.loadEntityRecursive(tag, level, e -> { e.moveTo(ground.getX() + 0.5, ground.getY(), ground.getZ() + 0.5, e.getYRot(), e.getXRot()); return e; });
            if (entity == null || !entity.getUUID().equals(personId)) return false;
            level.addFreshEntity(entity);
            return true;
        } catch (Exception failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] Arrival spawn failed for {}: {}", personId, failure.toString());
            return false;
        }
    }

    static void finish(RealmState s, Society.Travel t) {
        var p = s.people.get(t.person);
        if (p == null) return;
        if (t.reason.startsWith("emigration:")) {
            p.status = Society.PersonStatus.RESIDENT;
            p.settlement = UUID.fromString(t.reason.substring("emigration:".length()));
        } else if (t.reason.startsWith("expedition:")) {
            p.status = Society.PersonStatus.RESIDENT; // at the camp; their settlement changes when the camp is recognized
        } else if (t.reason.startsWith("resettle:") || t.reason.startsWith("return:")) {
            p.status = Society.PersonStatus.RESIDENT;
            String rest = t.reason.substring(t.reason.indexOf(':') + 1);
            try { p.settlement = UUID.fromString(rest); } catch (IllegalArgumentException unknown) { /* settlement assigned when founded */ }
        } else if (t.reason.startsWith("march:")) {
            p.status = Society.PersonStatus.SOLDIER;
        }
        p.lastDimension = t.dimension;
        p.lastPos = t.destination;
    }

    public static boolean inTransit(RealmState s, UUID person) {
        var t = s.travel.get(person);
        return t != null && !t.state.equals(DONE) && !t.state.equals(CANCELLED);
    }
}
