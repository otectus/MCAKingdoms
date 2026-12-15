package dev.otectus.mcakingdoms.compat.waystones;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.bus.api.ICancellableEvent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Every Waystones and Balm member this integration uses, resolved by exact name and signature (WAY-01). Nothing here is
 * on the compile classpath, so the mod loads, and the rest of MCA: Kingdoms works, without Waystones; a missing or
 * changed member makes the binding fail with its name, and the integration then reports itself unsupported.
 *
 * <p>Contracts verified against Waystones 21.1.48 and Balm 21.0.68: {@code GenerateWaystoneNameEvent} fires after
 * Waystones resolved its own duplicates and before the name is stored; {@code WaystoneActivatedEvent} fires during
 * placement before the settings screen opens; a later rename is the native edit's own steps: set the backing record's
 * name, mark {@code WaystoneManagerImpl} dirty, send {@code sendWaystoneUpdateToAll}.
 */
final class WaystonesAccess {
    static final String API = "net.blay09.mods.waystones.api.";
    static final String CORE = "net.blay09.mods.waystones.core.";
    static final ResourceLocation NORMAL = ResourceLocation.fromNamespaceAndPath("waystones", "waystone");

    final Class<?> waystone, mutable, nameEvent, activatedEvent, teleportPre, teleportPost;
    private final Method uid, name, dimension, pos, type, hasName, visibility, setName,
            eventWaystone, eventName, eventSetName, activatedPlayer, activatedWaystone,
            byId, all, managerGet, syncAll, mayEdit, isAllowedVisibility, skipsPermissions, onEvent,
            preContext, postContext, contextEntity, contextTarget, preGetRequirements, preSetRequirements, reqIsEmpty,
            activatedList, isActivated, preSetCanceled;
    private final Constructor<?> xpReqCtor, combinedReqCtor;
    private final Object events, lowPriority;

    private WaystonesAccess() throws ReflectiveOperationException {
        waystone = Class.forName(API + "Waystone");
        mutable = Class.forName(API + "MutableWaystone");
        nameEvent = Class.forName(API + "event.GenerateWaystoneNameEvent");
        activatedEvent = Class.forName(API + "event.WaystoneActivatedEvent");
        teleportPre = Class.forName(API + "event.WaystoneTeleportEvent$Pre");
        teleportPost = Class.forName(API + "event.WaystoneTeleportEvent$Post");
        Class<?> context = Class.forName(API + "WaystoneTeleportContext");
        Class<?> warpReq = Class.forName(API + "requirement.WarpRequirement");
        xpReqCtor = Class.forName("net.blay09.mods.waystones.requirement.ExperienceLevelRequirement").getConstructor(int.class);
        combinedReqCtor = Class.forName("net.blay09.mods.waystones.requirement.CombinedRequirement").getConstructor(Collection.class);
        reqIsEmpty = warpReq.getMethod("isEmpty");
        preContext = teleportPre.getMethod("getContext");
        postContext = teleportPost.getMethod("getContext");
        contextEntity = context.getMethod("getEntity");
        contextTarget = context.getMethod("getTargetWaystone");
        preGetRequirements = teleportPre.getMethod("getRequirements");
        preSetRequirements = teleportPre.getMethod("setRequirements", warpReq);
        Method cancelMethod = null;
        try { cancelMethod = teleportPre.getMethod("setCanceled", boolean.class); } catch (NoSuchMethodException ignored) { }
        preSetCanceled = cancelMethod;
        uid = waystone.getMethod("getWaystoneUid");
        name = waystone.getMethod("getName");
        dimension = waystone.getMethod("getDimension");
        pos = waystone.getMethod("getPos");
        type = waystone.getMethod("getWaystoneType");
        hasName = waystone.getMethod("hasName");
        visibility = waystone.getMethod("getVisibility");
        setName = mutable.getMethod("setName", Component.class);
        eventWaystone = nameEvent.getMethod("getWaystone");
        eventName = nameEvent.getMethod("getName");
        eventSetName = nameEvent.getMethod("setName", Component.class);
        activatedPlayer = activatedEvent.getMethod("getPlayer");
        activatedWaystone = activatedEvent.getMethod("getWaystone");
        Class<?> api = Class.forName(API + "WaystonesAPI");
        byId = api.getMethod("getWaystone", MinecraftServer.class, UUID.class);
        all = api.getMethod("getAllWaystones", MinecraftServer.class);
        activatedList = api.getMethod("getActivatedWaystones", Player.class);
        isActivated = api.getMethod("isWaystoneActivated", Player.class, waystone);
        managerGet = Class.forName(CORE + "WaystoneManagerImpl").getMethod("get", MinecraftServer.class);
        syncAll = Class.forName(CORE + "WaystoneSyncManager").getMethod("sendWaystoneUpdateToAll", MinecraftServer.class, waystone);
        Class<?> perms = Class.forName(CORE + "WaystonePermissionManager");
        mayEdit = perms.getMethod("mayEditWaystone", ServerPlayer.class, waystone);
        isAllowedVisibility = perms.getMethod("isAllowedVisibility", Class.forName(API + "WaystoneVisibility"));
        skipsPermissions = perms.getMethod("skipsPermissions", ServerPlayer.class);
        Class<?> balm = Class.forName("net.blay09.mods.balm.api.Balm");
        Class<?> balmEvents = Class.forName("net.blay09.mods.balm.api.event.BalmEvents");
        Class<?> priority = Class.forName("net.blay09.mods.balm.api.event.EventPriority");
        onEvent = balmEvents.getMethod("onEvent", Class.class, Consumer.class, priority);
        events = balm.getMethod("getEvents").invoke(null);
        lowPriority = priority.getField("Low").get(null);
        if (events == null) throw new IllegalStateException("Balm events are not available yet");
        if (!SavedData.class.isAssignableFrom(managerGet.getReturnType())) throw new NoSuchMethodException("WaystoneManagerImpl is not saved data");
    }

    /** The binding, or the reason it could not be made. */
    record Bound(Optional<WaystonesAccess> access, String reason) { }

    static Bound bind() {
        try {
            return new Bound(Optional.of(new WaystonesAccess()), "");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return new Bound(Optional.empty(), failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    private static Object call(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException("Waystones failed in " + method.getName(), failure.getCause());
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("Waystones member is not accessible: " + method.getName(), failure);
        }
    }

    // ---- events ----

    /** Registers a handler with Balm's own event API at low priority, so other mods' naming runs first. */
    void listen(Class<?> event, Consumer<Object> handler) {
        call(onEvent, events, event, handler, lowPriority);
    }

    Object nameEventWaystone(Object event) { return call(eventWaystone, event); }
    String nameEventName(Object event) { Object v = call(eventName, event); return v instanceof Component c ? c.getString() : ""; }
    void nameEventSetName(Object event, String value) { call(eventSetName, event, Component.literal(value == null ? "" : value)); }
    Player activatedPlayer(Object event) { return (Player) call(activatedPlayer, event); }
    Object activatedWaystone(Object event) { return call(activatedWaystone, event); }

    Object preTarget(Object event) { return call(contextTarget, call(preContext, event)); }
    Object preEntity(Object event) { return call(contextEntity, call(preContext, event)); }
    Object postTarget(Object event) { return call(contextTarget, call(postContext, event)); }
    Object postEntity(Object event) { return call(contextEntity, call(postContext, event)); }

    void preAddXpCost(Object event, int extraLevels) {
        if (extraLevels <= 0) return;
        try {
            Object extra = xpReqCtor.newInstance(extraLevels);
            Object current = call(preGetRequirements, event);
            if (current == null || Boolean.TRUE.equals(call(reqIsEmpty, current))) {
                call(preSetRequirements, event, extra);
            } else {
                call(preSetRequirements, event, combinedReqCtor.newInstance(List.of(current, extra)));
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Waystones failed adding XP surcharge", failure);
        }
    }

    /** Cancels Waystones' Pre event cleanly before any XP, item, or cooldown cost is consumed. */
    void preStay(Object event) {
        if (event instanceof ICancellableEvent cancellable) {
            cancellable.setCanceled(true);
        } else if (preSetCanceled != null) {
            call(preSetCanceled, event, true);
        }
    }

    /** The waystones {@code player} has activated (Waystones' own list). */
    List<?> activated(Player player) {
        Object list = call(activatedList, null, player);
        return list instanceof Collection<?> found ? List.copyOf(found) : List.of();
    }

    boolean activated(Player player, Object stone) { return Boolean.TRUE.equals(call(isActivated, null, player, stone)); }

    // ---- stones ----

    UUID id(Object stone) { return (UUID) call(uid, stone); }
    String name(Object stone) { Object value = call(name, stone); return value instanceof Component c ? c.getString() : ""; }
    boolean hasName(Object stone) { return (Boolean) call(hasName, stone); }
    @SuppressWarnings("unchecked") ResourceKey<Level> dimension(Object stone) { return (ResourceKey<Level>) call(dimension, stone); }
    BlockPos pos(Object stone) { return (BlockPos) call(pos, stone); }
    ResourceLocation type(Object stone) { return (ResourceLocation) call(type, stone); }
    boolean normal(Object stone) { return NORMAL.equals(type(stone)); }

    Optional<Object> stone(MinecraftServer server, UUID id) {
        return ((Optional<?>) call(byId, null, server, id)).map(found -> (Object) found);
    }

    @SuppressWarnings("unchecked")
    Stream<Object> all(MinecraftServer server) {
        return ((Stream<Object>) call(all, null, server));
    }

    /** Whether Waystones' own rules let {@code player} edit {@code stone} (owner, creative and visibility rules). */
    boolean mayEdit(ServerPlayer player, Object stone) {
        Optional<?> error = (Optional<?>) call(mayEdit, null, player, stone);
        if (error.isPresent()) return false;
        Object vis = call(visibility, stone);
        return Boolean.TRUE.equals(call(isAllowedVisibility, null, vis))
                || Boolean.TRUE.equals(call(skipsPermissions, null, player));
    }

    /**
     * Names a stone the way Waystones' own edit does: the backing record's name, its manager marked dirty so the next
     * save writes it, and the native update to every client that knows the stone. Activation state, owner, the global flag,
     * costs and cooldowns are untouched.
     */
    void rename(MinecraftServer server, Object stone, String value) {
        Object backing = backing(stone);
        if (!mutable.isInstance(backing)) throw new IllegalStateException("That waystone's record cannot be renamed");
        call(setName, backing, Component.literal(value == null ? "" : value));
        ((SavedData) call(managerGet, null, server)).setDirty();
        call(syncAll, null, server, backing);
    }

    /** The name only, during activation: Waystones itself marks the record dirty and sends it to the player right after. */
    void nameDuringActivation(MinecraftServer server, Object stone, String value) {
        Object backing = backing(stone);
        if (!mutable.isInstance(backing)) throw new IllegalStateException("That waystone's record cannot be renamed");
        call(setName, backing, Component.literal(value == null ? "" : value));
        ((SavedData) call(managerGet, null, server)).setDirty();
    }

    private static Object backing(Object stone) {
        Object current = unwrap(stone, "getBackingWaystone");
        if (current == stone) current = unwrap(stone, "getDelegate");
        return current;
    }

    private static Object unwrap(Object stone, String accessor) {
        try {
            Method getter = stone.getClass().getMethod(accessor);
            Object inner = getter.invoke(stone);
            return inner == null ? stone : inner;
        } catch (NoSuchMethodException notWrapped) {
            return stone;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Waystones failed in " + accessor, failure);
        }
    }

    /** The level a stone is in, or empty when that dimension is not loaded. */
    static Optional<ServerLevel> level(MinecraftServer server, ResourceKey<Level> dimension) {
        return Optional.ofNullable(server.getLevel(dimension));
    }
}
