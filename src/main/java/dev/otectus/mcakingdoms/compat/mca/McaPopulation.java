package dev.otectus.mcakingdoms.compat.mca;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

/**
 * Reads MCA's own resident list for one village (0.4.0 Living Realms): the canonical people MCA keeps for the village
 * even while its chunks are unloaded, its population and its bed capacity. Read-only and reflective like the rest of
 * this package; any mismatch fails closed (empty) and is reported once.
 */
public final class McaPopulation {
    private static final AtomicBoolean REPORTED = new AtomicBoolean();
    private static volatile Method residents, population, maxPopulation;

    private McaPopulation() {
    }

    public record Snapshot(int villageId, List<UUID> residents, int population, int beds) { }

    /** MCA's record of village {@code villageId} in {@code level}, or empty when MCA is absent or its shape differs. */
    public static Optional<Snapshot> village(ServerLevel level, int villageId) {
        try {
            for (Object village : McaAccess.villages(level)) {
                Method getId = village.getClass().getMethod("getId");
                if ((int) getId.invoke(village) != villageId) continue;
                return Optional.of(read(village, villageId));
            }
            return Optional.empty();
        } catch (ReflectiveOperationException | RuntimeException failure) {
            if (REPORTED.compareAndSet(false, true))
                LogUtils.getLogger().warn("[MCA: Kingdoms] MCA's resident list could not be read; Living Realms counts only observed people: {}", failure.toString());
            return Optional.empty();
        }
    }

    @SuppressWarnings("unchecked")
    private static Snapshot read(Object village, int id) throws ReflectiveOperationException {
        Class<?> type = village.getClass();
        if (residents == null) residents = type.getMethod("getResidentsUUIDs");
        if (population == null) population = type.getMethod("getPopulation");
        if (maxPopulation == null) maxPopulation = type.getMethod("getMaxPopulation");
        List<UUID> people = new ArrayList<>();
        Object stream = residents.invoke(village);
        if (stream instanceof Stream<?> s) s.forEach(o -> { if (o instanceof UUID u) people.add(u); });
        return new Snapshot(id, List.copyOf(people), (int) population.invoke(village), (int) maxPopulation.invoke(village));
    }

    /** The village id in an {@code mca} external reference ({@code <dimension>#<id>}), or empty. */
    public static Optional<Integer> villageId(String externalRef) {
        if (externalRef == null) return Optional.empty();
        int hash = externalRef.lastIndexOf('#');
        if (hash < 0) return Optional.empty();
        try {
            return Optional.of(Integer.parseInt(externalRef.substring(hash + 1)));
        } catch (NumberFormatException malformed) {
            return Optional.empty();
        }
    }

    public static boolean isMcaVillager(net.minecraft.world.entity.Entity entity) {
        return McaAccess.isVillager(entity);
    }
}
