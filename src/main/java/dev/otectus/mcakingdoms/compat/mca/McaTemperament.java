package dev.otectus.mcakingdoms.compat.mca;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.*;

/**
 * Cached read-only reflection adapter for MCA Reborn villager personality, hearts, and mood (SPEC-15 / IM-01).
 *
 * <p>CRITICAL INVARIANT: {@link #hearts(Entity, UUID)} reads {@code getMemories()} directly and NEVER invokes
 * {@code getMemoriesForPlayer(UUID)} on reads, guaranteeing that inspecting villager feelings never mutates
 * MCA saved data. All handles are cached once at class load and degrade cleanly to empty when MCA is absent
 * or lacks a method.
 */
public final class McaTemperament {
    private static final Resolved HANDLES = resolve();

    private McaTemperament() {
    }

    /** Returns the villager's normalized personality ID (e.g. {@code mca:greedy}), or empty if unavailable. */
    public static Optional<ResourceLocation> personality(Entity villager) {
        if (villager == null || !HANDLES.available() || !HANDLES.villagerClass.isInstance(villager)) {
            return Optional.empty();
        }
        try {
            Object brain = HANDLES.getBrain == null ? null : HANDLES.getBrain.invoke(villager);
            if (brain == null || HANDLES.getPersonality == null) return Optional.empty();
            Object p = HANDLES.getPersonality.invoke(brain);
            if (p == null) return Optional.empty();
            if (HANDLES.personalityId != null) {
                Object id = HANDLES.personalityId.invoke(p);
                if (id instanceof ResourceLocation rl) return Optional.of(rl);
                if (id != null) {
                    Optional<ResourceLocation> parsed = mapPersonalityName(id.toString());
                    if (parsed.isPresent()) return parsed;
                }
            }
            if (p instanceof Enum<?> en) {
                return mapPersonalityName(en.name());
            }
            return mapPersonalityName(p.toString());
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    /**
     * Reads the player's current hearts with {@code villager} without creating or modifying any MCA memory entry.
     * Returns empty if the player has no existing memory entry or MCA is unavailable.
     */
    public static OptionalInt hearts(Entity villager, UUID player) {
        if (villager == null || player == null || !HANDLES.available() || !HANDLES.villagerClass.isInstance(villager)) {
            return OptionalInt.empty();
        }
        try {
            Object brain = HANDLES.getBrain == null ? null : HANDLES.getBrain.invoke(villager);
            if (brain == null || HANDLES.getMemoriesMap == null) return OptionalInt.empty();
            Object mapObj = HANDLES.getMemoriesMap.invoke(brain);
            if (!(mapObj instanceof Map<?, ?> map)) return OptionalInt.empty();
            Object mem = map.get(player);
            if (mem == null) return OptionalInt.empty();
            return readHeartsFromMemory(mem);
        } catch (Throwable ignored) {
            return OptionalInt.empty();
        }
    }

    /** Reads the villager's current mood value without mutating MCA state. */
    public static OptionalInt mood(Entity villager) {
        if (villager == null || !HANDLES.available() || !HANDLES.villagerClass.isInstance(villager)) {
            return OptionalInt.empty();
        }
        try {
            Object brain = HANDLES.getBrain == null ? null : HANDLES.getBrain.invoke(villager);
            if (brain == null || HANDLES.getMoodValue == null) return OptionalInt.empty();
            Object val = HANDLES.getMoodValue.invoke(brain);
            if (val instanceof Number n) return OptionalInt.of(n.intValue());
            return OptionalInt.empty();
        } catch (Throwable ignored) {
            return OptionalInt.empty();
        }
    }

    /**
     * Opt-in positive-only heart boost (gated on {@code immersion.mcaHeartsFromGovernance=true} and <= +3/day).
     * Never removes hearts and never creates new memory entries if none exists yet.
     */
    public static boolean addPositiveGovernanceHearts(Entity villager, UUID player, int delta) {
        if (delta <= 0 || villager == null || player == null || !HANDLES.available() || !HANDLES.villagerClass.isInstance(villager)) {
            return false;
        }
        int clamped = Math.min(3, delta);
        try {
            Object brain = HANDLES.getBrain == null ? null : HANDLES.getBrain.invoke(villager);
            if (brain == null || HANDLES.getMemoriesMap == null) return false;
            Object mapObj = HANDLES.getMemoriesMap.invoke(brain);
            if (!(mapObj instanceof Map<?, ?> map)) return false;
            Object mem = map.get(player);
            if (mem == null) return false;
            Method mod = mem.getClass().getMethod("modHearts", int.class);
            mod.invoke(mem, clamped);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Normalizes an MCA personality name or ID into a namespaced {@link ResourceLocation} (supports 7.7.6 & 7.8.5). */
    public static Optional<ResourceLocation> mapPersonalityName(String raw) {
        if (raw == null || raw.isBlank()) return Optional.empty();
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (!norm.contains(":")) norm = "mca:" + norm;
        ResourceLocation rl = ResourceLocation.tryParse(norm);
        return Optional.ofNullable(rl);
    }

    private static OptionalInt readHeartsFromMemory(Object mem) {
        try {
            Method m = mem.getClass().getMethod("getHearts");
            Object val = m.invoke(mem);
            if (val instanceof Number n) return OptionalInt.of(n.intValue());
        } catch (Throwable ignored) { }
        return OptionalInt.empty();
    }

    private record Resolved(
            Class<?> villagerClass,
            MethodHandle getBrain,
            MethodHandle getPersonality,
            MethodHandle personalityId,
            MethodHandle getMemoriesMap,
            MethodHandle getMoodValue) {
        boolean available() {
            return villagerClass != null && getBrain != null;
        }
    }

    private static Resolved resolve() {
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        String[] roots = {"neoforge.net.conczin.mca", "neoforge.net.mca", "forge.net.conczin.mca", "forge.net.mca", "net.conczin.mca", "net.mca"};
        for (String root : roots) {
            try {
                Class<?> villager = Class.forName(root + ".entity.VillagerEntityMCA");
                Method brainMethod = villager.getMethod("getVillagerBrain");
                MethodHandle getBrain = lookup.unreflect(brainMethod);
                Class<?> brainClass = brainMethod.getReturnType();
                MethodHandle getPersonality = findHandle(lookup, brainClass, "getPersonality");
                MethodHandle personalityId = null;
                if (getPersonality != null) {
                    Class<?> pClass = brainClass.getMethod("getPersonality").getReturnType();
                    personalityId = findHandle(lookup, pClass, "getPersonalityId");
                    if (personalityId == null) personalityId = findHandle(lookup, pClass, "getId");
                }
                MethodHandle getMemories = findHandle(lookup, brainClass, "getMemories");
                MethodHandle getMood = findHandle(lookup, brainClass, "getMoodValue");
                return new Resolved(villager, getBrain, getPersonality, personalityId, getMemories, getMood);
            } catch (Throwable ignored) {
            }
        }
        return new Resolved(null, null, null, null, null, null);
    }

    private static MethodHandle findHandle(MethodHandles.Lookup lookup, Class<?> owner, String methodName) {
        try {
            return lookup.unreflect(owner.getMethod(methodName));
        } catch (Throwable ignored) {
            return null;
        }
    }
}
