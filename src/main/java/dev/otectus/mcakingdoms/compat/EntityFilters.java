package dev.otectus.mcakingdoms.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ambient.AmbientCreature;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.WaterAnimal;
import net.minecraftforge.common.util.FakePlayer;

import java.lang.reflect.Field;
import java.util.Set;

/**
 * Excludes non-citizen proxy mobs (MCA: Mob Compatibility combat proxies and Forge {@link FakePlayer}s) from civic
 * residence registration, entity census, and villager pickers. Avoids allocating empty {@code persistentData} NBT tags
 * on passive mobs/fish/ambient entities during hot entity ticks.
 */
public final class EntityFilters {
    public static final String TAG_PROXY = "mcamobcompat_proxy";
    public static final String TAG_HOSTILE = "mcamobcompat_hostile";
    public static final String KEY_GUARD = "mcamobcompat:guard";
    public static final String KEY_PROXY = "mcamobcompat:proxy";
    public static final String KEY_DUTY = "mcakingdoms:duty";
    public static final String KEY_DUTY_STATE = "mcakingdoms:duty_state";

    private static volatile Field persistentDataField;
    private static volatile boolean persistentDataResolved;

    private EntityFilters() {
    }

    /**
     * Reads {@link Entity}'s existing {@code persistentData} compound without lazily allocating a new empty
     * {@link CompoundTag} on mobs that have never written persistent data. Falls back to {@link Entity#getPersistentData()}
     * if reflective field access is unavailable.
     */
    public static CompoundTag peekPersistentData(Entity entity) {
        if (entity == null) return null;
        Field f = resolvePersistentDataField();
        if (f != null) {
            try {
                return (CompoundTag) f.get(entity);
            } catch (IllegalAccessException | RuntimeException ignored) {
                // Fall back to standard getter below.
            }
        }
        return entity.getPersistentData();
    }

    private static Field resolvePersistentDataField() {
        if (persistentDataResolved) return persistentDataField;
        persistentDataResolved = true;
        try {
            Field f = Entity.class.getDeclaredField("persistentData");
            f.setAccessible(true);
            persistentDataField = f;
        } catch (Throwable ignored) {
            persistentDataField = null;
        }
        return persistentDataField;
    }

    public static boolean isExcluded(Entity entity) {
        if (entity == null || entity instanceof FakePlayer) return true;
        Set<String> tags = entity.getTags();
        if (tags.contains(TAG_PROXY) || tags.contains(TAG_HOSTILE)) return true;
        // Passive animals, fish, squid, and ambient creatures are never civic duty/proxy entities; skip persistent NBT access.
        if (entity instanceof Animal || entity instanceof WaterAnimal || entity instanceof AmbientCreature) {
            return false;
        }
        CompoundTag persistent = peekPersistentData(entity);
        if (persistent == null || persistent.isEmpty()) return false;
        // A live duty body must not acquire a second civic residence at the battle site.
        if (hasTrueOrObjectMarker(persistent, KEY_DUTY) || persistent.contains(KEY_DUTY_STATE, Tag.TAG_COMPOUND)) {
            return true;
        }
        return hasTrueOrObjectMarker(persistent, KEY_GUARD)
                || hasTrueOrObjectMarker(persistent, KEY_PROXY);
    }

    private static boolean hasTrueOrObjectMarker(CompoundTag persistent, String key) {
        if (!persistent.contains(key)) return false;
        return persistent.contains(key, Tag.TAG_BYTE) ? persistent.getBoolean(key) : true;
    }

    public static boolean isCivicNpc(Entity entity) {
        return entity instanceof LivingEntity && !isExcluded(entity);
    }
}
