package dev.otectus.mcakingdoms.compat.minecolonies;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.lang.reflect.Method;
import java.util.*;

/**
 * The MineColonies members this integration reads, resolved by name and signature from MineColonies' public
 * {@code com.minecolonies.api} package (verified against 1.20.1-1.1.1318, WORKPLAN 2026-11-30). Nothing here is on the
 * compile classpath; a missing member fails the binding with its name and the integration stays off. Read-only.
 */
final class MinecoloniesAccess {
    private static final String API = "com.minecolonies.api.colony.";
    private final Method instance, colonies, id, name, center, dimension, inColony, active, permissions, ownerName, officerRank, byRank, playerName;

    private MinecoloniesAccess() throws ReflectiveOperationException {
        Class<?> manager = Class.forName(API + "IColonyManager");
        Class<?> colony = Class.forName(API + "IColony");
        Class<?> perms = Class.forName(API + "permissions.IPermissions");
        Class<?> rank = Class.forName(API + "permissions.Rank");
        Class<?> player = Class.forName(API + "permissions.ColonyPlayer");
        instance = manager.getMethod("getInstance");
        colonies = manager.getMethod("getColonies", Level.class);
        id = colony.getMethod("getID");
        name = colony.getMethod("getName");
        center = colony.getMethod("getCenter");
        dimension = colony.getMethod("getDimension");
        inColony = colony.getMethod("isCoordInColony", Level.class, BlockPos.class);
        active = colony.getMethod("isActive");
        permissions = colony.getMethod("getPermissions");
        ownerName = perms.getMethod("getOwnerName");
        officerRank = perms.getMethod("getRankOfficer");
        byRank = perms.getMethod("getPlayersByRank", rank);
        playerName = player.getMethod("getName");
        if (id.getReturnType() != int.class || center.getReturnType() != BlockPos.class) throw new NoSuchMethodException("MineColonies colony shape changed");
    }

    record Bound(Optional<MinecoloniesAccess> access, String reason) { }

    static Bound bind() {
        try {
            return new Bound(Optional.of(new MinecoloniesAccess()), "");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return new Bound(Optional.empty(), failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    private static Object call(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException("MineColonies failed in " + method.getName(), failure.getCause());
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("MineColonies member is not accessible: " + method.getName(), failure);
        }
    }

    List<?> colonies(Level level) {
        Object manager = call(instance, null);
        Object list = manager == null ? null : call(colonies, manager, level);
        return list instanceof List<?> found ? found : List.of();
    }

    int id(Object colony) { return (Integer) call(id, colony); }
    String name(Object colony) { Object value = call(name, colony); return value == null ? "" : (String) value; }
    BlockPos center(Object colony) { return (BlockPos) call(center, colony); }
    @SuppressWarnings("unchecked") ResourceKey<Level> dimension(Object colony) { return (ResourceKey<Level>) call(dimension, colony); }
    boolean contains(Object colony, Level level, BlockPos pos) { return Boolean.TRUE.equals(call(inColony, colony, level, pos)); }
    boolean active(Object colony) { return Boolean.TRUE.equals(call(active, colony)); }

    String owner(Object colony) {
        Object perms = call(permissions, colony);
        Object value = perms == null ? null : call(ownerName, perms);
        return value == null ? "" : (String) value;
    }

    /** The colony's officers' names, as MineColonies records them, sorted. */
    List<String> officers(Object colony) {
        Object perms = call(permissions, colony);
        if (perms == null) return List.of();
        Object rank = call(officerRank, perms);
        Object players = rank == null ? null : call(byRank, perms, rank);
        if (!(players instanceof Collection<?> found)) return List.of();
        var out = new TreeSet<String>();
        for (Object player : found) { Object n = call(playerName, player); if (n != null) out.add((String) n); }
        return List.copyOf(out);
    }

    /** The owner's UUID from the permissions, or null. */
    UUID ownerId(Object colony) {
        try {
            Object perms = call(permissions, colony);
            Method owner = perms.getClass().getMethod("getOwner");
            return (UUID) owner.invoke(perms);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            return null;
        }
    }
}
