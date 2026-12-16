package dev.otectus.mcakingdoms.territory;

import dev.otectus.mcakingdoms.api.AssignmentSource;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Persistence contracts for Schema 1 vs Schema 2, HomelandProfile, PlacementPoint,
 * HomelandEvidence, SeedCheck mismatch detection, and strict fail-closed loading.
 * (Populated SettlementRecord.load() round-trip tests run in GameTests where Registries are bootstrapped.)
 */
class HomelandPersistenceTest {
    private static final ResourceKey<Level> OVERWORLD = levelKey("minecraft:overworld");

    @SuppressWarnings("unchecked")
    private static ResourceKey<Level> levelKey(String id) {
        try {
            Constructor<ResourceKey> ctor = ResourceKey.class.getDeclaredConstructor(ResourceLocation.class, ResourceLocation.class);
            ctor.setAccessible(true);
            return (ResourceKey<Level>) ctor.newInstance(ResourceLocation.fromNamespaceAndPath("minecraft", "dimension"), ResourceLocation.parse(id));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static CompoundTag emptyRoot(int schema) {
        CompoundTag root = new CompoundTag();
        root.putInt("Schema", schema);
        root.putLong("Revision", 5L);
        root.putInt("Reconciled", 1);
        root.put("Settlements", new ListTag());
        root.put("Redirects", new ListTag());
        return root;
    }

    private static Object newSavedDataWithSingleRecord(UUID id) throws Exception {
        Class<?> dataCls = Class.forName("dev.otectus.mcakingdoms.core.SettlementSavedData");
        Class<?> recCls = Class.forName("dev.otectus.mcakingdoms.core.SettlementRecord");
        Constructor<?> dataCtor = dataCls.getDeclaredConstructor();
        dataCtor.setAccessible(true);
        Object data = dataCtor.newInstance();

        Constructor<?> recCtor = recCls.getDeclaredConstructor();
        recCtor.setAccessible(true);
        Object rec = recCtor.newInstance();

        BlockPos anchor = new BlockPos(120, 64, -80);
        setField(recCls, rec, "id", id);
        setField(recCls, rec, "dimension", OVERWORLD);
        setField(recCls, rec, "anchor", anchor);
        setField(recCls, rec, "radius", 64);
        setField(recCls, rec, "bounds", SettlementBounds.around(anchor, 64));
        setField(recCls, rec, "kingdomId", ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"));
        setField(recCls, rec, "displayName", "Oakford");
        setField(recCls, rec, "slug", ResourceLocation.fromNamespaceAndPath("mcakingdoms", "oakford"));
        setField(recCls, rec, "biomeAtCreation", ResourceLocation.fromNamespaceAndPath("minecraft", "plains"));
        setField(recCls, rec, "assignmentSource", AssignmentSource.EXACT_BIOME);
        setField(recCls, rec, "detectionSource", DetectionSource.STRUCTURE);
        setField(recCls, rec, "nameLocked", true);
        setField(recCls, rec, "kingdomLocked", false);
        setField(recCls, rec, "sourceId", ResourceLocation.fromNamespaceAndPath("mcakingdoms", "village_structure"));
        setField(recCls, rec, "sourceKey", "minecraft:overworld:minecraft:village_plains:7:-5");

        Method addMethod = dataCls.getDeclaredMethod("add", recCls);
        addMethod.setAccessible(true);
        addMethod.invoke(data, rec);
        return data;
    }

    private static void setField(Class<?> cls, Object target, String fieldName, Object value) throws Exception {
        Field f = cls.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Object loadSavedData(CompoundTag tag) throws Exception {
        Class<?> cls = Class.forName("dev.otectus.mcakingdoms.core.SettlementSavedData");
        Method m = cls.getDeclaredMethod("load", CompoundTag.class);
        m.setAccessible(true);
        return m.invoke(null, tag);
    }

    private static CompoundTag saveSavedData(Object data) throws Exception {
        Class<?> cls = Class.forName("dev.otectus.mcakingdoms.core.SettlementSavedData");
        Method m = cls.getMethod("save", CompoundTag.class);
        m.setAccessible(true);
        return (CompoundTag) m.invoke(data, new CompoundTag());
    }

    private static boolean isRefused(Object data) throws Exception {
        Class<?> cls = Class.forName("dev.otectus.mcakingdoms.core.SettlementSavedData");
        Method m = cls.getDeclaredMethod("refused");
        m.setAccessible(true);
        return (boolean) m.invoke(data);
    }

    @Test
    void schemaOneRemainsIntactWithoutHomelandsProfile() throws Exception {
        CompoundTag loadedEmpty = saveSavedData(loadSavedData(emptyRoot(1)));
        assertEquals(1, loadedEmpty.getInt("Schema"));
        assertFalse(loadedEmpty.contains("Homelands"));

        UUID id = UUID.randomUUID();
        Object data = newSavedDataWithSingleRecord(id);
        CompoundTag resaved = saveSavedData(data);
        assertEquals(1, resaved.getInt("Schema"));
        assertFalse(resaved.contains("Homelands"));
        CompoundTag rec = resaved.getList("Settlements", Tag.TAG_COMPOUND).getCompound(0);
        assertEquals(id, rec.getUUID("Id"));
        assertEquals("mcakingdoms:yew", rec.getString("Kingdom"));
        assertEquals("Oakford", rec.getString("DisplayName"));
        assertFalse(rec.contains("Placement"));
        assertFalse(rec.contains("HomelandEvidence"));
    }

    @Test
    void schemaTwoUpgradesCleanlyAndPreservesEveryExistingField() throws Exception {
        UUID id = UUID.randomUUID();
        Object data = newSavedDataWithSingleRecord(id);
        CompoundTag savedV1 = saveSavedData(data);
        assertEquals(1, savedV1.getInt("Schema"));

        HomelandProfile profile = HomelandProfile.createV1(
                1L, 128, -256, 3072,
                List.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"), ResourceLocation.fromNamespaceAndPath("mcakingdoms", "serenum")),
                42L);
        Method setProfile = data.getClass().getDeclaredMethod("setHomelandProfile", HomelandProfile.class);
        setProfile.setAccessible(true);
        setProfile.invoke(data, profile);

        CompoundTag savedV2 = saveSavedData(data);
        assertEquals(2, savedV2.getInt("Schema"));
        assertTrue(savedV2.contains("Homelands", Tag.TAG_COMPOUND));
        CompoundTag beforeRec = savedV1.getList("Settlements", Tag.TAG_COMPOUND).getCompound(0);
        CompoundTag afterRec = savedV2.getList("Settlements", Tag.TAG_COMPOUND).getCompound(0);
        assertEquals(beforeRec, afterRec, "Upgrading root to Schema 2 must not rewrite existing settlement fields");

        CompoundTag emptyV2 = emptyRoot(2);
        emptyV2.put("Homelands", profile.save());
        Object reloadedV2 = loadSavedData(emptyV2);
        assertFalse(isRefused(reloadedV2));
        HomelandProfile decoded = HomelandProfile.load(savedV2.getCompound("Homelands"));
        assertEquals(profile, decoded);
        assertTrue(decoded.matchesSeed(42L));
        assertFalse(decoded.matchesSeed(43L));
    }

    @Test
    void failClosedOnSchemaAndProfileViolations() throws Exception {
        // Schema 2 missing Homelands
        CompoundTag missingHomelands = emptyRoot(2);
        assertTrue(isRefused(loadSavedData(missingHomelands)));

        // Schema 1 containing Homelands
        CompoundTag v1WithHomelands = emptyRoot(1);
        HomelandProfile profile = HomelandProfile.createV1(1L, 0, 0, 3072,
                List.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew")), 42L);
        v1WithHomelands.put("Homelands", profile.save());
        assertTrue(isRefused(loadSavedData(v1WithHomelands)));

        // Future Schema 99 rejected fail-closed
        CompoundTag future = emptyRoot(99);
        assertTrue(isRefused(loadSavedData(future)));

        // Corrupt SeedCheck rejected
        CompoundTag badSeedCheck = profile.save();
        badSeedCheck.putString("SeedCheck", "not-a-sha256");
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.load(badSeedCheck));

        // Unsorted / duplicate roster rejected
        CompoundTag unsorted = profile.save();
        ListTag roster = new ListTag();
        roster.add(StringTag.valueOf("mcakingdoms:yew"));
        roster.add(StringTag.valueOf("mcakingdoms:anemosia"));
        unsorted.put("KingdomIds", roster);
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.load(unsorted));

        // Spacing bounds enforced
        CompoundTag badSpacing = profile.save();
        badSpacing.putInt("Spacing", 256);
        assertThrows(IllegalArgumentException.class, () -> HomelandProfile.load(badSpacing));
    }

    @Test
    void seedCheckUsesEightBigEndianBytesAndNeverMatchesRawSeedString() {
        HomelandProfile p = HomelandProfile.createV1(
                1L, 0, 0, 3072, List.of(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew")), 1234567890123L);
        String nbt = p.save().toString();
        assertFalse(nbt.contains("1234567890123"));
        assertTrue(p.matchesSeed(1234567890123L));
        assertFalse(p.matchesSeed(-1234567890123L));
    }

    @Test
    void malformedPlacementOrEvidenceTagsRefused() {
        CompoundTag emptyPlacement = new CompoundTag();
        assertThrows(IllegalArgumentException.class, () -> PlacementPoint.load(emptyPlacement));

        CompoundTag badKind = new PlacementPoint(PlacementPoint.Kind.ANCHOR, 10, 20).save();
        badKind.putString("Kind", "NOT_A_KIND");
        assertThrows(IllegalArgumentException.class, () -> PlacementPoint.load(badKind));

        HomelandEvidence valid = new HomelandEvidence(
                1, 2L, ResourceLocation.fromNamespaceAndPath("minecraft", "overworld"), 10, 20,
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "yew"), false);

        CompoundTag badAlgo = valid.save();
        badAlgo.putInt("Algorithm", 99);
        assertThrows(IllegalArgumentException.class, () -> HomelandEvidence.load(badAlgo));

        CompoundTag badRevision = valid.save();
        badRevision.putLong("LayoutRevision", 0L);
        assertThrows(IllegalArgumentException.class, () -> HomelandEvidence.load(badRevision));

        CompoundTag badDim = valid.save();
        badDim.putString("Dimension", "NOT A VALID RL!");
        assertThrows(IllegalArgumentException.class, () -> HomelandEvidence.load(badDim));

        CompoundTag badKingdom = valid.save();
        badKingdom.putString("KingdomId", "INVALID RL!");
        assertThrows(IllegalArgumentException.class, () -> HomelandEvidence.load(badKingdom));

        CompoundTag missingKingdom = valid.save();
        missingKingdom.remove("KingdomId");
        assertThrows(IllegalArgumentException.class, () -> HomelandEvidence.load(missingKingdom));
    }
}
