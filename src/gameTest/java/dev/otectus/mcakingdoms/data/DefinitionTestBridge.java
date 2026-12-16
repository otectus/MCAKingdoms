package dev.otectus.mcakingdoms.data;

import dev.otectus.mcakingdoms.McaKingdoms;
import dev.otectus.mcakingdoms.kingdom.BiomeRule;
import dev.otectus.mcakingdoms.kingdom.KingdomDefinition;
import dev.otectus.mcakingdoms.kingdom.StructureStyleRule;
import dev.otectus.mcakingdoms.naming.NamePool;
import net.minecraft.resources.ResourceLocation;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** GameTest bridge to simulate missing/restored kingdom definitions without mutating disk datapacks. */
public final class DefinitionTestBridge {
    private DefinitionTestBridge() {
    }

    public static DefinitionSnapshot currentSnapshot() {
        return McaKingdoms.DEFINITIONS.snapshot();
    }

    @SuppressWarnings("unchecked")
    public static void installSnapshotWithoutKingdom(ResourceLocation omittedKingdom) {
        DefinitionSnapshot current = McaKingdoms.DEFINITIONS.snapshot();
        try {
            Map<ResourceLocation, KingdomDefinition> kingdoms = new LinkedHashMap<>(
                    (Map<ResourceLocation, KingdomDefinition>) field(current, "kingdoms"));
            kingdoms.remove(omittedKingdom);
            Map<ResourceLocation, NamePool> pools = (Map<ResourceLocation, NamePool>) field(current, "namePools");
            List<BiomeRule> biomeRules = (List<BiomeRule>) field(current, "biomeRules");
            List<StructureStyleRule> styleRules = (List<StructureStyleRule>) field(current, "styleRules");
            ResourceLocation fallback = (ResourceLocation) field(current, "fallbackKingdom");
            if (omittedKingdom.equals(fallback) && !kingdoms.isEmpty()) {
                fallback = kingdoms.keySet().iterator().next();
            }
            DefinitionSnapshot filtered = new DefinitionSnapshot(
                    kingdoms, pools, biomeRules, styleRules, fallback, current.revision() + 1L);
            activeRef().set(filtered);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void restoreSnapshot(DefinitionSnapshot original) {
        try {
            activeRef().set(original);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(target);
    }

    @SuppressWarnings("unchecked")
    private static AtomicReference<DefinitionSnapshot> activeRef() throws ReflectiveOperationException {
        Field f = DefinitionRegistry.class.getDeclaredField("active");
        f.setAccessible(true);
        return (AtomicReference<DefinitionSnapshot>) f.get(McaKingdoms.DEFINITIONS);
    }
}
