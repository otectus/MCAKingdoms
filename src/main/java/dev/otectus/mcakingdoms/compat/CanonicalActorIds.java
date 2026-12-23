package dev.otectus.mcakingdoms.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;

/**
 * Canonical actor UUID resolver across native MCA villagers and {@code MCA: Mob Compatibility} proxy/host actors.
 *
 * <p>Uses cached reflection against {@code dev.otectus.mcamobcompat.api.MobCompatibilityAPI} (optional, never statically
 * linked) with persistent-tag and raw {@link Entity#getUUID()} fallbacks.
 */
public final class CanonicalActorIds {
    private static final UUID ZERO = new UUID(0L, 0L);
    private static final String API_CLASS = "dev.otectus.mcamobcompat.api.MobCompatibilityAPI";
    private static final String INFO_CLASS = "dev.otectus.mcamobcompat.api.CharacterInfo";
    public static final String KEY_CHARACTER_UUID = "mcamobcompat:character";
    public static final String KEY_GUARD_UUID = EntityFilters.KEY_GUARD;

    private static volatile boolean resolved;
    private static Method characterUuidMethod;
    private static Method characterInfoMethod;
    private static Method infoCharacterMethod;
    private static Method characterIdentityMethod;

    private CanonicalActorIds() {
    }

    /**
     * Resolves {@code entity} to its canonical character UUID when bridged by {@code mcamobcompat},
     * otherwise falls back to persistent MobCompat UUID tags and finally {@code entity.getUUID()}.
     */
    public static UUID of(Entity entity) {
        if (entity == null) return ZERO;
        Optional<UUID> fromApi = resolveViaApi(entity);
        if (fromApi.isPresent()) return fromApi.get();
        Optional<UUID> fromTag = fromPersistentData(EntityFilters.peekPersistentData(entity));
        if (fromTag.isPresent()) return fromTag.get();
        return entity.getUUID();
    }

    /** Returns {@code true} when {@code personId} matches either the canonical character UUID or raw entity UUID. */
    public static boolean matches(Entity entity, UUID personId) {
        if (entity == null || personId == null) return false;
        return personId.equals(entity.getUUID()) || personId.equals(of(entity));
    }

    /** Pure tag-based canonical actor UUID lookup for proxy/host entities when the optional API is absent. */
    public static Optional<UUID> fromPersistentData(CompoundTag persistent) {
        if (persistent == null || persistent.isEmpty()) return Optional.empty();
        if (persistent.hasUUID(KEY_CHARACTER_UUID)) {
            UUID id = persistent.getUUID(KEY_CHARACTER_UUID);
            if (!ZERO.equals(id)) return Optional.of(id);
        }
        if (persistent.hasUUID(KEY_GUARD_UUID)) {
            UUID id = persistent.getUUID(KEY_GUARD_UUID);
            if (!ZERO.equals(id)) return Optional.of(id);
        }
        return Optional.empty();
    }

    /** Testable resolver allowing callers/tests to supply an explicit API hook with persistent/raw fallbacks. */
    static UUID resolveWithFallback(UUID apiResult, CompoundTag persistent, UUID rawUuid) {
        if (apiResult != null && !ZERO.equals(apiResult)) return apiResult;
        Optional<UUID> fromTag = fromPersistentData(persistent);
        if (fromTag.isPresent()) return fromTag.get();
        return rawUuid != null ? rawUuid : ZERO;
    }

    private static Optional<UUID> resolveViaApi(Entity entity) {
        ensureResolved();
        if (characterUuidMethod != null) {
            try {
                Object result = characterUuidMethod.invoke(null, entity);
                if (result instanceof Optional<?> opt && opt.isPresent() && opt.get() instanceof UUID id && !ZERO.equals(id)) {
                    return Optional.of(id);
                }
            } catch (Throwable ignored) {
            }
        }
        if (characterInfoMethod != null && infoCharacterMethod != null) {
            try {
                Object optInfo = characterInfoMethod.invoke(null, entity);
                if (optInfo instanceof Optional<?> opt && opt.isPresent()) {
                    Object id = infoCharacterMethod.invoke(opt.get());
                    if (id instanceof UUID uuid && !ZERO.equals(uuid)) {
                        return Optional.of(uuid);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (characterIdentityMethod != null) {
            try {
                Object res = characterIdentityMethod.invoke(null, entity);
                if (res instanceof Optional<?> opt && opt.isPresent() && opt.get() instanceof Entity identity) {
                    return Optional.of(identity.getUUID());
                }
            } catch (Throwable ignored) {
            }
        }
        return Optional.empty();
    }

    private static void ensureResolved() {
        if (resolved) return;
        synchronized (CanonicalActorIds.class) {
            if (resolved) return;
            try {
                ClassLoader loader = CanonicalActorIds.class.getClassLoader();
                Class<?> api = Class.forName(API_CLASS, false, loader);
                characterUuidMethod = optionalMethod(api, "characterUuid", Entity.class);
                characterInfoMethod = optionalMethod(api, "characterInfo", Entity.class);
                characterIdentityMethod = optionalMethod(api, "characterIdentity", Entity.class);
                if (characterInfoMethod != null) {
                    Class<?> info = Class.forName(INFO_CLASS, false, loader);
                    infoCharacterMethod = optionalMethod(info, "character");
                }
            } catch (Throwable ignored) {
                characterUuidMethod = null;
                characterInfoMethod = null;
                infoCharacterMethod = null;
                characterIdentityMethod = null;
            }
            resolved = true;
        }
    }

    private static Method optionalMethod(Class<?> owner, String name, Class<?>... params) {
        try {
            return owner.getMethod(name, params);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
