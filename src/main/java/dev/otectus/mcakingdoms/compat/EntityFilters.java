package dev.otectus.mcakingdoms.compat;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.neoforge.common.util.FakePlayer;

import java.util.Set;

/**
 * Excludes non-citizen proxy mobs (MCA: Mob Compatibility combat proxies and NeoForge {@link FakePlayer}s) from civic
 * residence registration, entity census, and villager pickers.
 */
public final class EntityFilters {
    public static final String TAG_PROXY = "mcamobcompat_proxy";
    public static final String TAG_HOSTILE = "mcamobcompat_hostile";
    public static final String KEY_GUARD = "mcamobcompat:guard";
    public static final String KEY_PROXY = "mcamobcompat:proxy";

    private EntityFilters() {
    }

    public static boolean isExcluded(Entity entity) {
        if (entity == null || entity instanceof FakePlayer) return true;
        // A live duty body must not acquire a second civic residence at the battle site.
        if (entity.getPersistentData().contains("mcakingdoms:duty")) return true;
        Set<String> tags = entity.getTags();
        if (tags.contains(TAG_PROXY) || tags.contains(TAG_HOSTILE)) return true;
        return hasTrueOrObjectMarker(entity.getPersistentData(), KEY_GUARD)
                || hasTrueOrObjectMarker(entity.getPersistentData(), KEY_PROXY);
    }

    private static boolean hasTrueOrObjectMarker(CompoundTag persistent, String key) {
        if (!persistent.contains(key)) return false;
        return persistent.contains(key, Tag.TAG_BYTE) ? persistent.getBoolean(key) : true;
    }

    public static boolean isCivicNpc(Entity entity) {
        return entity instanceof LivingEntity && !isExcluded(entity);
    }
}
