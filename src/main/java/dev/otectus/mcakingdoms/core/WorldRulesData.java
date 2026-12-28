package dev.otectus.mcakingdoms.core;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.McaKingdoms;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Per-world baseline and one-time migration receipts ({@code mcakingdoms_world_rules.dat}, Section 11.2).
 *
 * <p>Determines whether a world already had Kingdoms data BEFORE creating this store so upgraded worlds keep
 * {@code REALMS} as their {@code AUTO} realm-army baseline while newly created worlds default to {@code NATIVE}.
 */
public final class WorldRulesData extends SavedData {
    public static final String NAME = "mcakingdoms_world_rules";
    public static final String BASELINE_REALMS = "REALMS";
    public static final String BASELINE_NATIVE = "NATIVE";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String[] PREEXISTING_STORES = {
            "mcakingdoms_settlements.dat",
            "mcakingdoms_warfare_state.dat",
            "mcakingdoms_politics.dat",
            "mcakingdoms_realms.dat",
            "mcakingdoms_campaigns.dat",
            "mcakingdoms_factions.dat"
    };

    private String firstKingdomsVersion;
    private String realmArmyBaseline;
    private final LinkedHashSet<String> completedMigrations = new LinkedHashSet<>();
    private boolean upgradeSummaryShown;

    public WorldRulesData(String firstKingdomsVersion, String realmArmyBaseline) {
        this.firstKingdomsVersion = firstKingdomsVersion == null || firstKingdomsVersion.isBlank()
                ? currentModVersion() : firstKingdomsVersion;
        this.realmArmyBaseline = BASELINE_NATIVE.equals(realmArmyBaseline) ? BASELINE_NATIVE : BASELINE_REALMS;
    }

    public static WorldRulesData get(MinecraftServer server) {
        if (!server.isSameThread()) {
            throw new IllegalStateException("WorldRulesData requires server thread");
        }
        String detectedBaseline = detectBaseline(server);
        String version = currentModVersion();
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(
                        () -> {
                            WorldRulesData created = new WorldRulesData(version, detectedBaseline);
                            created.setDirty();
                            LOGGER.info("[MCA: Kingdoms] Initialized world rules (version={}, realmArmyBaseline={})",
                                    created.firstKingdomsVersion, created.realmArmyBaseline);
                            return created;
                        },
                        WorldRulesData::load),
                NAME);
    }

    private static String detectBaseline(MinecraftServer server) {
        try {
            Path dataDir = server.getWorldPath(LevelResource.ROOT).resolve("data");
            if (!Files.isDirectory(dataDir)) {
                return BASELINE_NATIVE;
            }
            for (String file : PREEXISTING_STORES) {
                if (Files.exists(dataDir.resolve(file))) {
                    return BASELINE_REALMS;
                }
            }
            return BASELINE_NATIVE;
        } catch (RuntimeException ex) {
            return BASELINE_REALMS;
        }
    }

    private static String currentModVersion() {
        try {
            return net.neoforged.fml.ModList.get().getModContainerById(dev.otectus.mcakingdoms.api.McaKingdomsApi.MOD_ID)
                    .map(c -> c.getModInfo().getVersion().toString())
                    .orElse("0.7.0");
        } catch (RuntimeException ignored) {
            return "0.7.0";
        }
    }

    public static WorldRulesData load(CompoundTag tag, HolderLookup.Provider provider) {
        String version = tag.contains("FirstKingdomsVersion", Tag.TAG_STRING)
                ? tag.getString("FirstKingdomsVersion") : "0.7.0";
        String baseline = tag.contains("RealmArmyBaseline", Tag.TAG_STRING)
                ? tag.getString("RealmArmyBaseline") : BASELINE_REALMS;
        WorldRulesData data = new WorldRulesData(version, baseline);
        data.upgradeSummaryShown = tag.getBoolean("UpgradeSummaryShown");
        if (tag.contains("CompletedMigrations", Tag.TAG_LIST)) {
            ListTag list = tag.getList("CompletedMigrations", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                String id = list.getString(i);
                if (!id.isBlank()) data.completedMigrations.add(id);
            }
        }
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putString("FirstKingdomsVersion", firstKingdomsVersion);
        tag.putString("RealmArmyBaseline", realmArmyBaseline);
        tag.putBoolean("UpgradeSummaryShown", upgradeSummaryShown);
        ListTag list = new ListTag();
        for (String id : completedMigrations) {
            list.add(StringTag.valueOf(id));
        }
        tag.put("CompletedMigrations", list);
        return tag;
    }

    public String firstKingdomsVersion() {
        return firstKingdomsVersion;
    }

    public String realmArmyBaseline() {
        return realmArmyBaseline;
    }

    public boolean isNativeBaseline() {
        return BASELINE_NATIVE.equals(realmArmyBaseline);
    }

    public boolean hasMigration(String id) {
        return id != null && completedMigrations.contains(id);
    }

    public boolean markMigration(String id) {
        if (id == null || id.isBlank()) return false;
        if (completedMigrations.add(id)) {
            setDirty();
            return true;
        }
        return false;
    }

    public Set<String> completedMigrations() {
        return Collections.unmodifiableSet(completedMigrations);
    }

    public boolean upgradeSummaryShown() {
        return upgradeSummaryShown;
    }

    public void markUpgradeSummaryShown() {
        if (!upgradeSummaryShown) {
            upgradeSummaryShown = true;
            setDirty();
        }
    }
}
