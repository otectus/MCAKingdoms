package dev.otectus.mcakingdoms.compat.mca;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.api.DetectionSource;
import dev.otectus.mcakingdoms.api.SettlementBounds;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.slf4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Cached, loader-relocated access to the supported MCA 7.x village and residency capabilities. */
final class McaAccess {
    static final ResourceLocation SOURCE = new ResourceLocation("mcakingdoms", "mca");
    static final String EXTERNAL_REF = "mca";

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String[] CANDIDATE_ROOTS = {
            "forge.net.conczin.mca",
            "forge.net.mca",
            "net.conczin.mca",
            "net.mca"
    };
    private static final Resolved RESOLVED = resolve();
    private static final AtomicBoolean DETECTOR_ENABLED = new AtomicBoolean(RESOLVED.detectorMissing().isEmpty());
    private static final AtomicBoolean EVIDENCE_ENABLED = new AtomicBoolean(RESOLVED.evidenceMissing().isEmpty());
    private static final AtomicBoolean DETECTOR_FAILURE_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean EVIDENCE_FAILURE_REPORTED = new AtomicBoolean();
    private static final AtomicBoolean UNREADABLE_DATA_REPORTED = new AtomicBoolean();
    private static final ResourceLocation MCA_BLUEPRINT_ITEM_ID = new ResourceLocation("mca", "blueprint");

    private McaAccess() {
    }

    static boolean detectorAvailable() {
        return DETECTOR_ENABLED.get();
    }

    static boolean evidenceAvailable() {
        return EVIDENCE_ENABLED.get();
    }

    static String root() {
        return RESOLVED.root();
    }

    static List<String> detectorMissing() {
        return RESOLVED.detectorMissing();
    }

    static List<String> evidenceMissing() {
        return RESOLVED.evidenceMissing();
    }

    static boolean isVillager(Entity entity) {
        return evidenceAvailable() && RESOLVED.villager() != null && RESOLVED.villager().isInstance(entity);
    }

    /** Cached reflection check for MCA villager FOLLOW movement state (avoids per-tick Class#getMethod allocations). */
    public static boolean isVillagerFollowing(Entity entity) {
        if (!isVillager(entity) || RESOLVED.getVillagerBrain() == null || RESOLVED.brainGetMoveState() == null) {
            return false;
        }
        try {
            Object brain = RESOLVED.getVillagerBrain().invoke(entity);
            if (brain == null) return false;
            return "FOLLOW".equals(String.valueOf(RESOLVED.brainGetMoveState().invoke(brain)));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Returns {@code true} when MCA 7.8.5+ reports that its village saved data could not be read cleanly. */
    static boolean hasUnreadableSavedData(ServerLevel level) {
        if (level == null || RESOLVED.managerGet() == null || RESOLVED.managerHasUnreadable() == null) {
            return false;
        }
        try {
            Object manager = RESOLVED.managerGet().invoke(level);
            return checkUnreadableSavedData(manager, RESOLVED.managerHasUnreadable());
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean checkUnreadableSavedData(Object manager, MethodHandle getter) {
        if (manager == null || getter == null) return false;
        try {
            boolean unreadable = Boolean.TRUE.equals(getter.invoke(manager));
            if (unreadable && UNREADABLE_DATA_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("[MCA: Kingdoms] MCA VillageManager reported unreadable saved data; pausing destructive MCA village reconciliation.");
            }
            return unreadable;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static Optional<Object> homeVillage(Entity entity) {
        if (!isVillager(entity)) {
            return Optional.empty();
        }
        try {
            Object residency = RESOLVED.getResidency().invoke(entity);
            Object result = RESOLVED.getHomeVillage().invoke(residency);
            if (result instanceof Optional<?> optional) {
                return optional.map(Object.class::cast);
            }
            return failEvidence("Residency#getHomeVillage returned a non-Optional value", null);
        } catch (Throwable throwable) {
            return failEvidence("MCA home-village lookup failed", throwable);
        }
    }

    static Optional<Object> findVillage(ServerLevel level, int villageId) {
        if ((!detectorAvailable() && !evidenceAvailable()) || villageId < 0 || RESOLVED.managerGet() == null) {
            return Optional.empty();
        }
        try {
            Object manager = RESOLVED.managerGet().invoke(level);
            if (checkUnreadableSavedData(manager, RESOLVED.managerHasUnreadable())) {
                return Optional.empty();
            }
            if (RESOLVED.managerGetOrEmpty() != null) {
                Object result = RESOLVED.managerGetOrEmpty().invoke(manager, villageId);
                if (result instanceof Optional<?> optional) {
                    return optional.map(Object.class::cast);
                }
            }
            if (manager instanceof Iterable<?> iterable) {
                for (Object village : iterable) {
                    if (RESOLVED.village().isInstance(village)
                            && (int) RESOLVED.villageGetId().invoke(village) == villageId) {
                        return Optional.of(village);
                    }
                }
            }
            return Optional.empty();
        } catch (Throwable throwable) {
            LOGGER.debug("[MCA: Kingdoms] Failed to look up MCA village {}: {}", villageId, throwable.toString());
            return Optional.empty();
        }
    }

    static Optional<String> villageName(Object village) {
        if (village == null || RESOLVED.village() == null || !RESOLVED.village().isInstance(village)
                || RESOLVED.villageGetName() == null) {
            return Optional.empty();
        }
        try {
            Object result = RESOLVED.villageGetName().invoke(village);
            if (result instanceof String raw) {
                String clean = raw.strip();
                return clean.isEmpty() ? Optional.empty() : Optional.of(clean);
            }
            return Optional.empty();
        } catch (Throwable throwable) {
            LOGGER.debug("[MCA: Kingdoms] Failed to read MCA village name: {}", throwable.toString());
            return Optional.empty();
        }
    }

    static Optional<BlockPos> villageCenter(Object village) {
        if (village == null || RESOLVED.village() == null || !RESOLVED.village().isInstance(village)
                || RESOLVED.villageGetCenter() == null) {
            return Optional.empty();
        }
        try {
            Vec3i center = (Vec3i) RESOLVED.villageGetCenter().invoke(village);
            return center == null ? Optional.empty() : Optional.of(new BlockPos(center.getX(), center.getY(), center.getZ()));
        } catch (Throwable throwable) {
            return Optional.empty();
        }
    }

    static boolean setVillageName(ServerLevel level, Object village, String name) {
        if (level == null || village == null || RESOLVED.village() == null || !RESOLVED.village().isInstance(village)
                || RESOLVED.villageSetName() == null || RESOLVED.managerGet() == null) {
            return false;
        }
        String clean = McaVillageNameSync.toMcaVillageName(name);
        if (clean.isEmpty()) {
            return false;
        }
        try {
            RESOLVED.villageSetName().invoke(village, clean);
            if (RESOLVED.villageMarkDirty() != null) {
                RESOLVED.villageMarkDirty().invoke(village);
            }
            Object manager = RESOLVED.managerGet().invoke(level);
            if (manager instanceof net.minecraft.world.level.saveddata.SavedData savedData) {
                savedData.setDirty();
            } else if (manager != null && RESOLVED.managerSetDirty() != null) {
                RESOLVED.managerSetDirty().invoke(manager);
            }
            return true;
        } catch (Throwable throwable) {
            LOGGER.warn("[MCA: Kingdoms] Failed to update MCA village name to '{}': {}", clean, throwable.toString());
            return false;
        }
    }

    static Optional<Object> nearestVillage(ServerLevel level, BlockPos center, int margin) {
        if (!detectorAvailable()) {
            return Optional.empty();
        }
        try {
            Object manager = RESOLVED.managerGet().invoke(level);
            if (checkUnreadableSavedData(manager, RESOLVED.managerHasUnreadable())) {
                return Optional.empty();
            }
            Object result = RESOLVED.managerFindNearest().invoke(manager, center, margin);
            if (result instanceof Optional<?> optional) {
                return optional.map(Object.class::cast);
            }
            return failDetector("VillageManager#findNearestVillage returned a non-Optional value", null);
        } catch (Throwable throwable) {
            return failDetector("MCA nearest-village lookup failed", throwable);
        }
    }

    static List<Object> villages(ServerLevel level) {
        if (!detectorAvailable()) {
            return List.of();
        }
        try {
            Object manager = RESOLVED.managerGet().invoke(level);
            if (checkUnreadableSavedData(manager, RESOLVED.managerHasUnreadable())) {
                return List.of();
            }
            if (!(manager instanceof Iterable<?> iterable)) {
                failDetector("VillageManager is no longer Iterable", null);
                return List.of();
            }
            List<Object> villages = new ArrayList<>();
            iterable.forEach(villages::add);
            return List.copyOf(villages);
        } catch (Throwable throwable) {
            failDetector("MCA village iteration failed", throwable);
            return List.of();
        }
    }

    /**
     * The {@code mca} references of every village MCA still holds in {@code level}, whether or not it is large enough
     * to count as a village yet; empty when the village list cannot be read, so nothing is mistaken for retired.
     */
    static Optional<java.util.Set<String>> liveReferences(ServerLevel level) {
        if (!detectorAvailable()) {
            return Optional.empty();
        }
        try {
            Object manager = RESOLVED.managerGet().invoke(level);
            if (checkUnreadableSavedData(manager, RESOLVED.managerHasUnreadable())) {
                return Optional.empty();
            }
            if (!(manager instanceof Iterable<?> iterable)) {
                return Optional.empty();
            }
            java.util.Set<String> live = new java.util.HashSet<>();
            for (Object village : iterable) {
                if (RESOLVED.village().isInstance(village)) {
                    live.add(level.dimension().location() + "#" + (int) RESOLVED.villageGetId().invoke(village));
                }
            }
            return Optional.of(java.util.Set.copyOf(live));
        } catch (Throwable throwable) {
            failDetector("MCA village listing failed", throwable);
            return Optional.empty();
        }
    }

    static Optional<SettlementCandidate> candidate(ServerLevel level, Object village) {
        if ((!detectorAvailable() && !evidenceAvailable())
                || village == null || !RESOLVED.village().isInstance(village)) {
            return Optional.empty();
        }
        try {
            if (!((boolean) RESOLVED.villageIsVillage().invoke(village))) {
                return Optional.empty();
            }
            int id = (int) RESOLVED.villageGetId().invoke(village);
            Vec3i center = (Vec3i) RESOLVED.villageGetCenter().invoke(village);
            BoundingBox box = (BoundingBox) RESOLVED.villageGetBox().invoke(village);
            if (center == null || box == null || box.minX() > box.maxX() || box.minZ() > box.maxZ()) {
                return Optional.empty();
            }
            BlockPos anchor = new BlockPos(center.getX(), center.getY(), center.getZ());
            SettlementBounds bounds = new SettlementBounds(box.minX(), box.minZ(), box.maxX(), box.maxZ());
            int radius = Math.max(
                    Math.max(Math.abs(anchor.getX() - bounds.minX()), Math.abs(bounds.maxX() - anchor.getX())),
                    Math.max(Math.abs(anchor.getZ() - bounds.minZ()), Math.abs(bounds.maxZ() - anchor.getZ())));
            String external = level.dimension().location() + "#" + id;
            return Optional.of(new SettlementCandidate(
                    level.dimension(), anchor, radius, bounds, SOURCE, external, DetectionSource.EXTERNAL,
                    Optional.empty(), Optional.empty(), Map.of(EXTERNAL_REF, external), Optional.empty()));
        } catch (Throwable throwable) {
            return failShared("MCA village conversion failed", throwable);
        }
    }

    private static Resolved resolve() {
        String root = null;
        Class<?> villager = null;
        for (String candidate : CANDIDATE_ROOTS) {
            villager = type(candidate + ".entity.VillagerEntityMCA");
            if (villager != null) {
                root = candidate;
                break;
            }
        }
        if (root == null) {
            List<String> absent = List.of("class <known MCA root>.entity.VillagerEntityMCA");
            return new Resolved("unresolved", null, null, null, null, null, null, null, null, null, null,
                    null, null, null, null, null, null, null, null, absent, absent);
        }

        List<String> sharedMissing = new ArrayList<>();
        Class<?> village = requiredType(sharedMissing, root + ".server.world.data.Village");
        MethodHandle villageGetId = method(sharedMissing, village, "getId");
        MethodHandle villageGetCenter = method(sharedMissing, village, "getCenter");
        MethodHandle villageGetBox = method(sharedMissing, village, "getBox");
        MethodHandle villageIsVillage = method(sharedMissing, village, "isVillage");
        MethodHandle villageGetName = optionalMethod(village, "getName");
        MethodHandle villageSetName = optionalMethod(village, "setName", String.class);
        MethodHandle villageMarkDirty = optionalMethod(village, "markDirty");

        List<String> detectorMissing = new ArrayList<>(sharedMissing);
        Class<?> manager = requiredType(detectorMissing, root + ".server.world.data.VillageManager");
        MethodHandle managerGet = method(detectorMissing, manager, "get", ServerLevel.class);
        MethodHandle managerFindNearest = method(detectorMissing, manager, "findNearestVillage", BlockPos.class, int.class);
        MethodHandle managerGetOrEmpty = optionalMethod(manager, "getOrEmpty", int.class);
        MethodHandle managerSetDirty = optionalMethod(manager, "setDirty");
        MethodHandle managerHasUnreadable = optionalMethod(manager, "hasUnreadableSavedData");

        List<String> evidenceMissing = new ArrayList<>(sharedMissing);
        Class<?> residency = requiredType(evidenceMissing, root + ".entity.ai.Residency");
        MethodHandle getResidency = method(evidenceMissing, villager, "getResidency");
        MethodHandle getHomeVillage = method(evidenceMissing, residency, "getHomeVillage");
        MethodHandle getVillagerBrain = optionalMethod(villager, "getVillagerBrain");
        MethodHandle brainGetMoveState = getVillagerBrain != null
                ? optionalMethod(getVillagerBrain.type().returnType(), "getMoveState") : null;
        return new Resolved(
                root,
                villager,
                village,
                getResidency,
                getHomeVillage,
                getVillagerBrain,
                brainGetMoveState,
                villageGetId,
                villageGetCenter,
                villageGetBox,
                villageIsVillage,
                villageGetName,
                villageSetName,
                villageMarkDirty,
                managerGet,
                managerFindNearest,
                managerGetOrEmpty,
                managerSetDirty,
                managerHasUnreadable,
                List.copyOf(detectorMissing),
                List.copyOf(evidenceMissing));
    }

    private static Class<?> type(String name) {
        try {
            return Class.forName(name, false, McaAccess.class.getClassLoader());
        } catch (Throwable throwable) {
            return null;
        }
    }

    private static Class<?> requiredType(List<String> missing, String name) {
        Class<?> type = type(name);
        if (type == null) missing.add("class " + name);
        return type;
    }

    private static MethodHandle method(List<String> missing, Class<?> owner, String name, Class<?>... parameters) {
        if (owner == null) {
            return null;
        }
        try {
            Method method = owner.getMethod(name, parameters);
            return MethodHandles.publicLookup().unreflect(method);
        } catch (Throwable throwable) {
            missing.add(owner.getName() + "#" + name);
            return null;
        }
    }

    private static MethodHandle optionalMethod(Class<?> owner, String name, Class<?>... parameters) {
        if (owner == null) {
            return null;
        }
        try {
            Method method = owner.getMethod(name, parameters);
            return MethodHandles.publicLookup().unreflect(method);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static <T> Optional<T> failDetector(String message, Throwable throwable) {
        DETECTOR_ENABLED.set(false);
        reportFailure(DETECTOR_FAILURE_REPORTED, "MCA settlement detection", message, throwable);
        return Optional.empty();
    }

    private static <T> Optional<T> failEvidence(String message, Throwable throwable) {
        EVIDENCE_ENABLED.set(false);
        reportFailure(EVIDENCE_FAILURE_REPORTED, "MCA civic evidence", message, throwable);
        return Optional.empty();
    }

    private static <T> Optional<T> failShared(String message, Throwable throwable) {
        DETECTOR_ENABLED.set(false);
        EVIDENCE_ENABLED.set(false);
        reportFailure(DETECTOR_FAILURE_REPORTED, "MCA settlement detection", message, throwable);
        reportFailure(EVIDENCE_FAILURE_REPORTED, "MCA civic evidence", message, throwable);
        return Optional.empty();
    }

    private static void reportFailure(AtomicBoolean reported, String capability, String message, Throwable throwable) {
        if (reported.compareAndSet(false, true)) {
            if (throwable == null) {
                LOGGER.error("[MCA: Kingdoms] {}; disabling {}", message, capability);
            } else {
                LOGGER.error("[MCA: Kingdoms] {}; disabling {}", message, capability, throwable);
            }
        }
    }

    private record Resolved(
            String root,
            Class<?> villager,
            Class<?> village,
            MethodHandle getResidency,
            MethodHandle getHomeVillage,
            MethodHandle getVillagerBrain,
            MethodHandle brainGetMoveState,
            MethodHandle villageGetId,
            MethodHandle villageGetCenter,
            MethodHandle villageGetBox,
            MethodHandle villageIsVillage,
            MethodHandle villageGetName,
            MethodHandle villageSetName,
            MethodHandle villageMarkDirty,
            MethodHandle managerGet,
            MethodHandle managerFindNearest,
            MethodHandle managerGetOrEmpty,
            MethodHandle managerSetDirty,
            MethodHandle managerHasUnreadable,
            List<String> detectorMissing,
            List<String> evidenceMissing
    ) {
    }

    // ---- Lazy MCA 7.x Rank & Blueprint handles (never classloads MCA during pure unit tests) -----------------

    private static volatile RankResolved RANK_RESOLVED;
    private static final AtomicBoolean RANK_FAILURE_REPORTED = new AtomicBoolean();

    private static RankResolved rankResolved() {
        RankResolved current = RANK_RESOLVED;
        if (current != null) return current;
        RankResolved built = resolveRankHandles();
        RANK_RESOLVED = built;
        return built;
    }

    private static RankResolved resolveRankHandles() {
        String root = RESOLVED.root();
        if (root == null || "unresolved".equals(root)) {
            McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_READ,
                    McaBlueprintDiagnostics.Status.ABSENT, "MCA not installed");
            McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RULE_AUTHORIZATION,
                    McaBlueprintDiagnostics.Status.ABSENT, "MCA not installed");
            return RankResolved.ABSENT;
        }
        List<String> missingRead = new ArrayList<>();
        List<String> missingWrite = new ArrayList<>();
        try {
            Class<?> village = RESOLVED.village();
            if (village == null) missingRead.add("Village");
            Class<?> rankClass = requiredType(missingRead, root + ".resources.Rank");
            Class<?> tasksClass = requiredType(missingRead, root + ".resources.Tasks");
            Class<?> graveyardClass = requiredType(missingRead, root + ".server.world.data.GraveyardManager");
            Class<?> respClass = requiredType(missingRead, root + ".network.s2c.GetVillageResponse");
            Class<?> failRespClass = requiredType(missingRead, root + ".network.s2c.GetVillageFailedResponse");
            Class<?> saveMsgClass = type(root + ".network.c2s.SaveVillageMessage");

            MethodHandle findNearest = method(missingRead, village, "findNearest", Entity.class);
            MethodHandle getRep = method(missingRead, village, "getReputation", Player.class);
            MethodHandle updateMaxPop = optionalMethod(village, "updateMaxPopulation");
            MethodHandle getMaxPop = optionalMethod(village, "getMaxPopulation");
            if (updateMaxPop == null && getMaxPop == null) missingRead.add("Village#updateMaxPopulation");

            MethodHandle tasksGetRank = (tasksClass != null && village != null)
                    ? method(missingRead, tasksClass, "getRank", village, ServerPlayer.class) : null;
            MethodHandle tasksGetCompleted = (tasksClass != null && village != null)
                    ? method(missingRead, tasksClass, "getCompletedIds", village, ServerPlayer.class) : null;
            MethodHandle graveyardGet = method(missingRead, graveyardClass, "get", ServerLevel.class);
            MethodHandle graveyardReport = method(missingRead, graveyardClass, "reportToVillageManager", Entity.class);

            MethodHandle respCtor = null;
            MethodHandle failCtor = null;
            if (respClass != null && village != null && rankClass != null) {
                try {
                    respCtor = MethodHandles.publicLookup().unreflectConstructor(
                            respClass.getConstructor(village, rankClass, int.class, boolean.class, Set.class));
                } catch (Throwable t) {
                    missingRead.add("GetVillageResponse#<init>");
                }
            }
            if (failRespClass != null) {
                try {
                    failCtor = MethodHandles.publicLookup().unreflectConstructor(failRespClass.getConstructor());
                } catch (Throwable t) {
                    missingRead.add("GetVillageFailedResponse#<init>");
                }
            }

            // Forge 7.7.5 NetworkHandler vs NeoForge 7.8.4 Network
            MethodHandle sendToPlayer = null;
            Class<?> forgeNet = type(root + ".cobalt.network.NetworkHandler");
            Class<?> forgeMsg = type(root + ".cobalt.network.Message");
            if (forgeNet != null && forgeMsg != null) {
                sendToPlayer = optionalMethod(forgeNet, "sendToPlayer", forgeMsg, ServerPlayer.class);
            }
            if (sendToPlayer == null) missingRead.add("cobalt.network.NetworkHandler#sendToPlayer");

            Object[] rankConstants = rankClass != null && rankClass.isEnum() ? rankClass.getEnumConstants() : null;
            if (rankConstants == null || rankConstants.length < 6) missingRead.add("Rank.values");

            // Rule write handles: support both Forge 7.7.x whole-form fields AND optional 7.8.x per-field SaveVillageMessage#field/applyTo
            MethodHandle getTaxes = method(missingWrite, village, "getTaxes");
            MethodHandle setTaxes = method(missingWrite, village, "setTaxes", float.class);
            MethodHandle getPop = method(missingWrite, village, "getPopulationThreshold");
            MethodHandle setPop = method(missingWrite, village, "setPopulationThreshold", float.class);
            MethodHandle getMar = method(missingWrite, village, "getMarriageThreshold");
            MethodHandle setMar = method(missingWrite, village, "setMarriageThreshold", float.class);
            MethodHandle saveFieldMethod = optionalMethod(saveMsgClass, "field");
            MethodHandle saveApplyTo = (saveMsgClass != null && village != null && rankClass != null)
                    ? optionalMethod(saveMsgClass, "applyTo", village, rankClass) : null;
            MethodHandle saveVillageIdMethod = optionalMethod(saveMsgClass, "villageId");
            Field saveId = saveFieldMethod != null ? optionalField(saveMsgClass, "id") : field(missingWrite, saveMsgClass, "id");
            Field saveTaxes = saveFieldMethod != null ? optionalField(saveMsgClass, "taxes") : field(missingWrite, saveMsgClass, "taxes");
            Field savePop = saveFieldMethod != null ? optionalField(saveMsgClass, "populationThreshold") : field(missingWrite, saveMsgClass, "populationThreshold");
            Field saveMar = saveFieldMethod != null ? optionalField(saveMsgClass, "marriageThreshold") : field(missingWrite, saveMsgClass, "marriageThreshold");
            Class<?> reportBuildingClass = type(root + ".network.c2s.ReportBuildingMessage");
            MethodHandle reportCanUseBlueprint = optionalMethod(reportBuildingClass, "canUseBlueprint", ServerPlayer.class);

            if (missingRead.isEmpty()) {
                McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_READ,
                        McaBlueprintDiagnostics.Status.AVAILABLE, root);
            } else {
                McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_READ,
                        McaBlueprintDiagnostics.Status.UNSUPPORTED, String.join(", ", missingRead));
            }
            if (missingWrite.isEmpty() && missingRead.isEmpty()) {
                McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RULE_AUTHORIZATION,
                        McaBlueprintDiagnostics.Status.AVAILABLE, root);
            } else {
                List<String> allWriteMissing = new ArrayList<>(missingRead);
                allWriteMissing.addAll(missingWrite);
                McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RULE_AUTHORIZATION,
                        McaBlueprintDiagnostics.Status.UNSUPPORTED, String.join(", ", allWriteMissing));
            }

            return new RankResolved(missingRead.isEmpty(), missingWrite.isEmpty() && missingRead.isEmpty(),
                    rankConstants, findNearest, getRep, updateMaxPop, getMaxPop,
                    tasksGetRank, tasksGetCompleted, graveyardGet, graveyardReport,
                    respCtor, failCtor, sendToPlayer,
                    getTaxes, setTaxes, getPop, setPop, getMar, setMar,
                    saveId, saveTaxes, savePop, saveMar,
                    saveFieldMethod, saveApplyTo, saveVillageIdMethod, reportCanUseBlueprint);
        } catch (Throwable failure) {
            McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_READ,
                    McaBlueprintDiagnostics.Status.UNSUPPORTED, failure.toString());
            McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RULE_AUTHORIZATION,
                    McaBlueprintDiagnostics.Status.UNSUPPORTED, failure.toString());
            return RankResolved.ABSENT;
        }
    }

    private static Field field(List<String> missing, Class<?> owner, String name) {
        if (owner == null) { missing.add("<null>#" + name); return null; }
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable t) {
            missing.add(owner.getSimpleName() + "." + name);
            return null;
        }
    }

    public static boolean rankReadAvailable() {
        return rankResolved().readReady();
    }

    public static boolean ruleAuthAvailable() {
        return rankResolved().writeReady();
    }

    /** Reads MCA's own unmodified earned rank for {@code player} at {@code village} without global overrides. */
    public static Optional<McaRankPolicy.McaRank> readEarnedRank(ServerLevel level, int villageId, ServerPlayer player) {
        if (level == null || player == null || !rankReadAvailable()) return Optional.empty();
        return findVillage(level, villageId).flatMap(v -> earnedRankOf(v, player));
    }

    /** Reads MCA's own unmodified earned rank for {@code player} at their nearest MCA village without global overrides. */
    public static Optional<McaRankPolicy.McaRank> readEarnedRank(ServerPlayer player) {
        if (player == null || !rankReadAvailable()) return Optional.empty();
        return nearestVillageForEntity(player).flatMap(v -> earnedRankOf(v, player));
    }

    static Optional<Object> nearestVillageForEntity(Entity entity) {
        RankResolved r = rankResolved();
        if (!r.readReady() || entity == null || r.findNearest() == null) return Optional.empty();
        try {
            Object res = r.findNearest().invoke(entity);
            if (res instanceof Optional<?> opt) return opt.map(Object.class::cast);
        } catch (Throwable failure) {
            if (RANK_FAILURE_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("[MCA: Kingdoms] Failed Village.findNearest invocation: {}", failure.toString());
            }
        }
        return Optional.empty();
    }

    static int villageId(Object village) {
        if (village == null || RESOLVED.villageGetId() == null) return -1;
        try { return (int) RESOLVED.villageGetId().invoke(village); }
        catch (Throwable ignored) { return -1; }
    }

    static boolean villageIsVillage(Object village) {
        if (village == null || RESOLVED.villageIsVillage() == null) return false;
        try { return (boolean) RESOLVED.villageIsVillage().invoke(village); }
        catch (Throwable ignored) { return false; }
    }

    static int villageReputation(Object village, Player player) {
        RankResolved r = rankResolved();
        if (!r.readReady() || village == null || player == null) return 0;
        try { return (int) r.getRep().invoke(village, player); }
        catch (Throwable ignored) { return 0; }
    }

    static Optional<McaRankPolicy.McaRank> earnedRankOf(Object village, ServerPlayer player) {
        RankResolved r = rankResolved();
        if (!r.readReady() || village == null || player == null) return Optional.empty();
        try {
            Object rankObj = r.tasksGetRank().invoke(village, player);
            if (rankObj instanceof Enum<?> e) return McaRankPolicy.McaRank.fromOrdinal(e.ordinal());
        } catch (Throwable failure) {
            if (RANK_FAILURE_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("[MCA: Kingdoms] Failed Tasks.getRank invocation: {}", failure.toString());
            }
        }
        return Optional.empty();
    }

    private static Field optionalField(Class<?> owner, String name) {
        if (owner == null) return null;
        try {
            Field f = owner.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean canUseBlueprint(ServerPlayer player) {
        if (player == null || player.isSpectator()) return false;
        RankResolved r = rankResolved();
        if (r.reportCanUseBlueprint() != null) {
            try {
                return Boolean.TRUE.equals(r.reportCanUseBlueprint().invoke(player));
            } catch (Throwable ignored) {
                // Fall back to direct item check.
            }
        }
        Optional<Item> blueprint = BuiltInRegistries.ITEM.getOptional(MCA_BLUEPRINT_ITEM_ID);
        return blueprint.map(player::isHolding).orElse(true);
    }

    /** Wraps task id sets into {@link HashSet} so MCA 7.7.2+ {@code PacketFilter} accepts Java serialization. */
    static Set<String> toFilterSafeSet(Set<String> ids) {
        return ids == null || ids.isEmpty() ? new HashSet<>() : new HashSet<>(ids);
    }

    @SuppressWarnings("unchecked")
    static Set<String> completedTaskIds(Object village, ServerPlayer player) {
        RankResolved r = rankResolved();
        if (!r.readReady() || village == null || player == null) return new HashSet<>();
        try {
            Object res = r.tasksGetCompleted().invoke(village, player);
            return res instanceof Set<?> set ? toFilterSafeSet((Set<String>) set) : new HashSet<>();
        } catch (Throwable failure) {
            return new HashSet<>();
        }
    }

    static void reportGraveyardAndPopulation(ServerPlayer player, Object village) {
        RankResolved r = rankResolved();
        if (!r.readReady() || player == null || village == null) return;
        try {
            Object gm = r.graveyardGet().invoke(player.serverLevel());
            if (gm != null) r.graveyardReport().invoke(gm, player);
            if (r.updateMaxPop() != null) r.updateMaxPop().invoke(village);
            else if (r.getMaxPop() != null) r.getMaxPop().invoke(village);
        } catch (Throwable failure) {
            if (RANK_FAILURE_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("[MCA: Kingdoms] Failed MCA village refresh step: {}", failure.toString());
            }
        }
    }

    static Object mcaRankEnum(McaRankPolicy.McaRank rank) {
        RankResolved r = rankResolved();
        if (!r.readReady() || rank == null || r.rankConstants() == null) return null;
        int ord = rank.ordinal();
        return ord >= 0 && ord < r.rankConstants().length ? r.rankConstants()[ord] : null;
    }

    static boolean sendGetVillageResponse(ServerPlayer player, Object village, McaRankPolicy.McaRank rank, int rep, boolean isVillage, Set<String> ids) {
        RankResolved r = rankResolved();
        Object rankEnum = mcaRankEnum(rank);
        if (!r.readReady() || rankEnum == null || player == null || village == null) return false;
        try {
            Object msg = r.respCtor().invoke(village, rankEnum, rep, isVillage, toFilterSafeSet(ids));
            r.sendToPlayer().invoke(msg, player);
            return true;
        } catch (Throwable failure) {
            McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_READ,
                    McaBlueprintDiagnostics.Status.UNSUPPORTED, "GetVillageResponse send failed: " + failure);
            return false;
        }
    }

    static boolean sendGetVillageFailed(ServerPlayer player) {
        RankResolved r = rankResolved();
        if (!r.readReady() || player == null) return false;
        try {
            Object msg = r.failCtor().invoke();
            r.sendToPlayer().invoke(msg, player);
            return true;
        } catch (Throwable failure) {
            return false;
        }
    }

    record PerFieldSave(int villageId, McaRankPolicy.RuleField field) { }

    /** Reads MCA 7.8.x-style per-field SaveVillageMessage when present on newer MCA Forge builds. */
    static Optional<PerFieldSave> readPerFieldSave(Object msg) {
        RankResolved r = rankResolved();
        if (!r.writeReady() || msg == null || r.saveFieldMethod() == null || r.saveApplyTo() == null) {
            return Optional.empty();
        }
        try {
            int id = r.saveVillageIdMethod() != null
                    ? (int) r.saveVillageIdMethod().invoke(msg)
                    : (r.saveId() != null ? r.saveId().getInt(msg) : -1);
            Object fieldObj = r.saveFieldMethod().invoke(msg);
            if (!(fieldObj instanceof Enum<?> e)) return Optional.empty();
            McaRankPolicy.RuleField mapped = switch (e.name()) {
                case "TAXES" -> McaRankPolicy.RuleField.TAXES;
                case "POPULATION_THRESHOLD", "POPULATION" -> McaRankPolicy.RuleField.POPULATION;
                case "MARRIAGE_THRESHOLD", "MARRIAGE" -> McaRankPolicy.RuleField.MARRIAGE;
                default -> null;
            };
            return mapped == null ? Optional.empty() : Optional.of(new PerFieldSave(id, mapped));
        } catch (Throwable failure) {
            return Optional.empty();
        }
    }

    /** Invokes MCA's own {@code SaveVillageMessage#applyTo(Village, Rank)} when available, marking village/manager dirty. */
    static boolean applyPerFieldSave(Object msg, Object village, ServerLevel level, McaRankPolicy.McaRank effectiveRank) {
        RankResolved r = rankResolved();
        Object rankEnum = mcaRankEnum(effectiveRank);
        if (!r.writeReady() || msg == null || village == null || level == null || rankEnum == null || r.saveApplyTo() == null) {
            return false;
        }
        try {
            boolean applied = Boolean.TRUE.equals(r.saveApplyTo().invoke(msg, village, rankEnum));
            if (applied) {
                markVillageAndManagerDirty(village, level);
            }
            return applied;
        } catch (Throwable failure) {
            return false;
        }
    }

    record ForgeSaveValues(int id, float taxes, float populationThreshold, float marriageThreshold) { }

    static Optional<ForgeSaveValues> readForgeSave(Object msg) {
        RankResolved r = rankResolved();
        if (!r.writeReady() || msg == null || r.saveId() == null || r.saveTaxes() == null
                || r.savePop() == null || r.saveMar() == null) return Optional.empty();
        try {
            return Optional.of(new ForgeSaveValues(
                    r.saveId().getInt(msg),
                    r.saveTaxes().getFloat(msg),
                    r.savePop().getFloat(msg),
                    r.saveMar().getFloat(msg)));
        } catch (Throwable failure) {
            return Optional.empty();
        }
    }

    static Optional<ForgeSaveValues> readVillageRules(Object village) {
        RankResolved r = rankResolved();
        if (!r.writeReady() || village == null) return Optional.empty();
        try {
            return Optional.of(new ForgeSaveValues(
                    villageId(village),
                    (float) r.getTaxes().invoke(village),
                    (float) r.getPop().invoke(village),
                    (float) r.getMar().invoke(village)));
        } catch (Throwable failure) {
            return Optional.empty();
        }
    }

    /**
     * Applies one validated rule field under NeoForge's {@code SaveVillageMessage#applyTo(Village, Rank)} contract:
     * requires the effective rank to satisfy MCA's per-field rank gate ({@code MERCHANT}/{@code NOBLE}/{@code MAYOR}),
     * clamps to {@code [0, 1]}, and marks both the village and its {@code VillageManager} dirty.
     */
    static boolean applyForgeRuleField(Object village, ServerLevel level, McaRankPolicy.RuleField field, float value,
                                       McaRankPolicy.McaRank effectiveRank) {
        RankResolved r = rankResolved();
        if (!r.writeReady() || village == null || level == null || field == null || effectiveRank == null
                || !Float.isFinite(value)) {
            return false;
        }
        if (!effectiveRank.isAtLeast(field.minimum())) {
            return false;
        }
        float clamped = Math.max(0f, Math.min(1f, value));
        try {
            switch (field) {
                case TAXES -> r.setTaxes().invoke(village, clamped);
                case POPULATION -> r.setPop().invoke(village, clamped);
                case MARRIAGE -> r.setMar().invoke(village, clamped);
            }
            markVillageAndManagerDirty(village, level);
            return true;
        } catch (Throwable failure) {
            return false;
        }
    }

    private static void markVillageAndManagerDirty(Object village, ServerLevel level) throws Throwable {
        if (RESOLVED.villageMarkDirty() != null) RESOLVED.villageMarkDirty().invoke(village);
        Object manager = RESOLVED.managerGet().invoke(level);
        if (manager instanceof net.minecraft.world.level.saveddata.SavedData sd) sd.setDirty();
        else if (manager != null && RESOLVED.managerSetDirty() != null) RESOLVED.managerSetDirty().invoke(manager);
    }

    private record RankResolved(
            boolean readReady,
            boolean writeReady,
            Object[] rankConstants,
            MethodHandle findNearest,
            MethodHandle getRep,
            MethodHandle updateMaxPop,
            MethodHandle getMaxPop,
            MethodHandle tasksGetRank,
            MethodHandle tasksGetCompleted,
            MethodHandle graveyardGet,
            MethodHandle graveyardReport,
            MethodHandle respCtor,
            MethodHandle failCtor,
            MethodHandle sendToPlayer,
            MethodHandle getTaxes,
            MethodHandle setTaxes,
            MethodHandle getPop,
            MethodHandle setPop,
            MethodHandle getMar,
            MethodHandle setMar,
            Field saveId,
            Field saveTaxes,
            Field savePop,
            Field saveMar,
            MethodHandle saveFieldMethod,
            MethodHandle saveApplyTo,
            MethodHandle saveVillageIdMethod,
            MethodHandle reportCanUseBlueprint) {
        static final RankResolved ABSENT = new RankResolved(false, false, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null);
    }
}
