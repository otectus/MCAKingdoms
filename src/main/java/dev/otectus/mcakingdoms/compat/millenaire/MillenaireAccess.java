package dev.otectus.mcakingdoms.compat.millenaire;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

import java.lang.reflect.Method;
import java.util.*;

/**
 * Every Millénaire member this integration reads, resolved by exact name and signature against the tested
 * {@code millenaire-9.1.1+mc1.20.1} jar (WORKPLAN 2026-11-30). Nothing here is on the compile classpath: without
 * Millénaire the class is never loaded, and a missing or changed member makes the binding fail with its name. Writes are
 * limited to one call, {@code PlayerCultureReputation.add}, used only by the opt-in standing mirror.
 */
final class MillenaireAccess {
    static final String VILLAGE = "org.millenaire.village.";
    private final Method savedGet, manager, allVillages, id, uuid, name, culture, type, center, bounds, active, lone, ownerName,
            combined, getCulture, getType, cultureName, typeName, typeRadius, labels, label, cultureRepGet, cultureRep, cultureRepAdd;

    private MillenaireAccess() throws ReflectiveOperationException {
        Class<?> saved = Class.forName(VILLAGE + "VillageSavedData");
        Class<?> villageManager = Class.forName(VILLAGE + "VillageManager");
        Class<?> village = Class.forName(VILLAGE + "Village");
        Class<?> villageId = Class.forName(VILLAGE + "VillageId");
        Class<?> cultures = Class.forName("org.millenaire.culture.ModCultures");
        Class<?> cultureType = Class.forName("org.millenaire.culture.Culture");
        Class<?> villageType = Class.forName("org.millenaire.culture.VillageType");
        Class<?> reputation = Class.forName(VILLAGE + "VillageReputation");
        Class<?> playerCulture = Class.forName(VILLAGE + "PlayerCultureReputation");
        savedGet = saved.getMethod("get", ServerLevel.class);
        manager = saved.getMethod("getVillageManager");
        allVillages = villageManager.getMethod("getAllVillages");
        id = village.getMethod("getId");
        uuid = villageId.getMethod("uuid");
        name = village.getMethod("getVillageName");
        culture = village.getMethod("getCultureId");
        type = village.getMethod("getVillageTypeId");
        center = village.getMethod("getCenter");
        bounds = village.getMethod("computeBounds");
        active = village.getMethod("isActive");
        lone = village.getMethod("isLoneBuilding");
        ownerName = village.getMethod("getOwnerName");
        combined = village.getMethod("getCombinedReputation", ServerLevel.class, UUID.class);
        getCulture = cultures.getMethod("getCulture", ResourceLocation.class);
        getType = cultures.getMethod("getVillageType", ResourceLocation.class);
        cultureName = cultureType.getMethod("displayName");
        typeName = villageType.getMethod("name");
        typeRadius = villageType.getMethod("radius");
        labels = cultures.getMethod("getReputationLabels", ResourceLocation.class);
        label = reputation.getMethod("getLabel", int.class, List.class);
        cultureRepGet = playerCulture.getMethod("get", ServerLevel.class);
        cultureRep = playerCulture.getMethod("get", UUID.class, ResourceLocation.class);
        cultureRepAdd = playerCulture.getMethod("add", UUID.class, ResourceLocation.class, int.class);
        if (bounds.getReturnType() != AABB.class || center.getReturnType() != BlockPos.class || typeRadius.getReturnType() != int.class)
            throw new NoSuchMethodException("Millénaire village shape changed");
    }

    record Bound(Optional<MillenaireAccess> access, String reason) { }

    static Bound bind() {
        try {
            return new Bound(Optional.of(new MillenaireAccess()), "");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            return new Bound(Optional.empty(), failure.getClass().getSimpleName() + ": " + failure.getMessage());
        }
    }

    private static Object call(Method method, Object target, Object... args) {
        try {
            return method.invoke(target, args);
        } catch (java.lang.reflect.InvocationTargetException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException("Millénaire failed in " + method.getName(), failure.getCause());
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("Millénaire member is not accessible: " + method.getName(), failure);
        }
    }

    /** Every village Millénaire keeps for {@code level}, in its own order. */
    Collection<?> villages(ServerLevel level) {
        Object data = call(savedGet, null, level);
        Object villageManager = data == null ? null : call(manager, data);
        return villageManager == null ? List.of() : (Collection<?>) call(allVillages, villageManager);
    }

    UUID id(Object village) { return (UUID) call(uuid, call(id, village)); }
    String name(Object village) { Object value = call(name, village); return value == null ? "" : (String) value; }
    ResourceLocation culture(Object village) { return (ResourceLocation) call(culture, village); }
    ResourceLocation type(Object village) { return (ResourceLocation) call(type, village); }
    BlockPos center(Object village) { return (BlockPos) call(center, village); }
    AABB bounds(Object village) { return (AABB) call(bounds, village); }
    boolean active(Object village) { return Boolean.TRUE.equals(call(active, village)); }
    boolean lone(Object village) { return Boolean.TRUE.equals(call(lone, village)); }
    String ownerName(Object village) { Object value = call(ownerName, village); return value == null ? "" : (String) value; }
    int reputation(Object village, ServerLevel level, UUID player) { return (Integer) call(combined, village, level, player); }

    String cultureName(ResourceLocation id) {
        Object value = id == null ? null : call(getCulture, null, id);
        return value == null ? "" : String.valueOf(call(cultureName, value));
    }

    /** The village type's name and planned radius, or empty when Millénaire does not know the type. */
    Optional<Map.Entry<String, Integer>> type(ResourceLocation id) {
        Object value = id == null ? null : call(getType, null, id);
        if (value == null) return Optional.empty();
        return Optional.of(Map.entry(String.valueOf(call(typeName, value)), (Integer) call(typeRadius, value)));
    }

    /** Millénaire's own label (a translation key) for a reputation with a culture's villages. */
    Optional<String> label(ResourceLocation culture, int value) {
        Object list = culture == null ? null : call(labels, null, culture);
        if (!(list instanceof List<?> found) || found.isEmpty()) return Optional.empty();
        Object text = call(label, null, value, found);
        return text == null ? Optional.empty() : Optional.of(String.valueOf(text));
    }

    int cultureReputation(ServerLevel level, UUID player, ResourceLocation culture) {
        return (Integer) call(cultureRep, call(cultureRepGet, null, level), player, culture);
    }

    void addCultureReputation(ServerLevel level, UUID player, ResourceLocation culture, int delta) {
        call(cultureRepAdd, call(cultureRepGet, null, level), player, culture, delta);
    }
}
