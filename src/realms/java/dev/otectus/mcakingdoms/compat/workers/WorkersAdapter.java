package dev.otectus.mcakingdoms.compat.workers;

import dev.otectus.mcakingdoms.realm.world.WorkerPort;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.phys.AABB;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.*;

/**
 * Villager Workers behind {@link WorkerPort}, loaded via reflection from {@code WorkerJobs} only when Workers is installed
 * so NeoForge 1.21.1 builds never require an unavailable Workers jar at compile time or classload without it at runtime.
 */
public final class WorkersAdapter implements WorkerPort {
    public static final String TESTED = "2.1.0";
    private static final String PKG = "com.talhanation.workers.";

    private final Class<?> abstractWorker, farmer, lumberjack, miner, fisherman, animalFarmer, craftsman, cook;
    private final Class<?> abstractArea, cropArea, lumberArea, miningArea, fishingArea, animalPenArea, workshopArea, kitchenArea, storageArea;
    private final Class<?> craftOrder;

    public WorkersAdapter() throws ClassNotFoundException {
        abstractWorker = Class.forName(PKG + "entities.AbstractWorkerEntity");
        farmer = Class.forName(PKG + "entities.FarmerEntity");
        lumberjack = Class.forName(PKG + "entities.LumberjackEntity");
        miner = Class.forName(PKG + "entities.MinerEntity");
        fisherman = Class.forName(PKG + "entities.FishermanEntity");
        animalFarmer = Class.forName(PKG + "entities.AnimalFarmerEntity");
        craftsman = Class.forName(PKG + "entities.CraftsmanEntity");
        cook = Class.forName(PKG + "entities.CookEntity");
        abstractArea = Class.forName(PKG + "entities.workarea.AbstractWorkAreaEntity");
        cropArea = Class.forName(PKG + "entities.workarea.CropArea");
        lumberArea = Class.forName(PKG + "entities.workarea.LumberArea");
        miningArea = Class.forName(PKG + "entities.workarea.MiningArea");
        fishingArea = Class.forName(PKG + "entities.workarea.FishingArea");
        animalPenArea = Class.forName(PKG + "entities.workarea.AnimalPenArea");
        workshopArea = Class.forName(PKG + "entities.workarea.WorkshopArea");
        kitchenArea = Class.forName(PKG + "entities.workarea.KitchenArea");
        storageArea = Class.forName(PKG + "entities.workarea.StorageArea");
        craftOrder = Class.forName(PKG + "world.CraftOrder");
    }

    @Override
    public String provider() {
        return "workers " + ModList.get().getModContainerById("workers").map(m -> m.getModInfo().getVersion().toString()).orElse("?");
    }

    private static Object call(Object target, String method, Class<?>[] params, Object... args) {
        try {
            return target.getClass().getMethod(method, params).invoke(target, args);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Incompatible Workers API: " + method, e);
        }
    }

    private Worker viewWorker(Entity w) {
        UUID owner = (UUID) call(w, "getOwnerUUID", new Class<?>[0]);
        UUID area = (UUID) call(w, "getAssignedWorkArea", new Class<?>[0]);
        return new Worker(w.getUUID(), owner, String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(w.getType())),
                works(w), area, w.blockPosition(), w.isAlive());
    }

    private AreaKind kind(Entity area) {
        if (cropArea.isInstance(area)) return AreaKind.FARM;
        if (lumberArea.isInstance(area)) return AreaKind.GROVE;
        if (miningArea.isInstance(area)) return AreaKind.MINE;
        if (fishingArea.isInstance(area)) return AreaKind.FISHERY;
        if (animalPenArea.isInstance(area)) return AreaKind.PASTURE;
        if (workshopArea.isInstance(area)) return AreaKind.WORKSHOP;
        if (kitchenArea.isInstance(area)) return AreaKind.KITCHEN;
        if (storageArea.isInstance(area)) return AreaKind.STORAGE;
        return AreaKind.OTHER;
    }

    private Area viewArea(Entity a) {
        AABB box = (AABB) call(a, "getArea", new Class<?>[0]);
        if (box == null) box = a.getBoundingBox();
        UUID owner = (UUID) call(a, "getPlayerUUID", new Class<?>[0]);
        String team = (String) call(a, "getTeamStringID", new Class<?>[0]);
        BlockPos origin = (BlockPos) call(a, "getOriginPos", new Class<?>[0]);
        return new Area(a.getUUID(), owner, team, kind(a), origin,
                BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ));
    }

    @Override
    public Optional<Worker> worker(ServerLevel level, UUID id) {
        Entity e = level.getEntity(id);
        return abstractWorker.isInstance(e) ? Optional.of(viewWorker(e)) : Optional.empty();
    }

    @Override
    public Optional<Area> area(ServerLevel level, UUID id) {
        Entity e = level.getEntity(id);
        return abstractArea.isInstance(e) ? Optional.of(viewArea(e)) : Optional.empty();
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<Area> areasNear(ServerLevel level, BlockPos pos, int radius) {
        try {
            List<?> near = (List<?>) abstractArea.getMethod("getNearbyAreas", ServerLevel.class, BlockPos.class, int.class).invoke(null, level, pos, radius);
            List<Area> out = new ArrayList<>();
            for (Object a : near) out.add(viewArea((Entity) a));
            return out;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Incompatible Workers API: getNearbyAreas", e);
        }
    }

    @Override
    public List<Worker> workersNear(ServerLevel level, BlockPos pos, int radius) {
        List<Worker> out = new ArrayList<>();
        for (Entity e : level.getEntities((Entity) null, new AABB(pos).inflate(radius), abstractWorker::isInstance)) {
            out.add(viewWorker(e));
        }
        return out;
    }

    private AreaKind works(Entity w) {
        if (farmer.isInstance(w)) return AreaKind.FARM;
        if (lumberjack.isInstance(w)) return AreaKind.GROVE;
        if (miner.isInstance(w)) return AreaKind.MINE;
        if (fisherman.isInstance(w)) return AreaKind.FISHERY;
        if (animalFarmer.isInstance(w)) return AreaKind.PASTURE;
        if (craftsman.isInstance(w)) return AreaKind.WORKSHOP;
        if (cook.isInstance(w)) return AreaKind.KITCHEN;
        return AreaKind.OTHER;
    }

    @Override
    public boolean assign(ServerLevel level, UUID worker, UUID area) {
        Entity w = level.getEntity(worker);
        if (!abstractWorker.isInstance(w)) return false;
        call(w, "setAssignedWorkArea", new Class<?>[]{UUID.class}, area);
        return Objects.equals(call(w, "getAssignedWorkArea", new Class<?>[0]), area);
    }

    @Override
    public Optional<UUID> addCraftOrder(ServerLevel level, UUID area, ResourceLocation output, String sourceKey) {
        Entity e = level.getEntity(area);
        if (!workshopArea.isInstance(e)) return Optional.empty();
        try {
            Object existing = e.getClass().getMethod("findOrder", String.class).invoke(e, sourceKey);
            if (existing != null) return Optional.of((UUID) existing.getClass().getField("uuid").get(existing));
            Recipe<?> recipe = recipeFor(level, output).orElse(null);
            if (recipe == null) return Optional.empty();
            Method fromRecipe;
            Object order;
            try {
                fromRecipe = craftOrder.getMethod("fromRecipe", Recipe.class, HolderLookup.Provider.class);
                order = fromRecipe.invoke(null, recipe, level.registryAccess());
            } catch (NoSuchMethodException fallback) {
                fromRecipe = craftOrder.getMethod("fromRecipe", Recipe.class, net.minecraft.core.RegistryAccess.class);
                order = fromRecipe.invoke(null, recipe, level.registryAccess());
            }
            craftOrder.getField("sourceKey").set(order, sourceKey);
            @SuppressWarnings({"unchecked", "rawtypes"})
            Class<? extends Enum> modeEnum = (Class<? extends Enum>) Class.forName(PKG + "world.CraftOrder$Mode");
            craftOrder.getField("mode").set(order, Enum.valueOf(modeEnum, "STOCK"));
            int maxAmount = craftOrder.getField("MAX_AMOUNT").getInt(null);
            ItemStack result = (ItemStack) craftOrder.getField("result").get(order);
            craftOrder.getField("amount").setInt(order, Math.max(1, Math.min(maxAmount, result.getMaxStackSize() * 2)));
            craftOrder.getField("enabled").setBoolean(order, true);
            craftOrder.getMethod("clampValues").invoke(order);
            boolean added = (boolean) e.getClass().getMethod("addOrUpdateOrder", craftOrder).invoke(e, order);
            return added ? Optional.of((UUID) craftOrder.getField("uuid").get(order)) : Optional.empty();
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Incompatible Workers API: addCraftOrder", ex);
        }
    }

    /** A crafting recipe, else a smelting recipe, whose result is {@code output} (the lowest recipe id wins, for determinism). */
    static Optional<Recipe<?>> recipeFor(ServerLevel level, ResourceLocation output) {
        var item = BuiltInRegistries.ITEM.getOptional(output).orElse(null);
        if (item == null) return Optional.empty();
        var manager = level.getRecipeManager();
        Optional<Recipe<?>> crafting = manager.getAllRecipesFor(RecipeType.CRAFTING).stream()
                .filter(h -> h.value().getResultItem(level.registryAccess()).is(item))
                .sorted(Comparator.comparing(h -> h.id().toString()))
                .<Recipe<?>>map(RecipeHolder::value).findFirst();
        if (crafting.isPresent()) return crafting;
        return manager.getAllRecipesFor(RecipeType.SMELTING).stream()
                .filter(h -> h.value().getResultItem(level.registryAccess()).is(item))
                .sorted(Comparator.comparing(h -> h.id().toString()))
                .<Recipe<?>>map(RecipeHolder::value).findFirst();
    }

    @Override
    public boolean removeCraftOrder(ServerLevel level, UUID area, UUID order) {
        Entity e = level.getEntity(area);
        return workshopArea.isInstance(e) && Boolean.TRUE.equals(call(e, "removeOrder", new Class<?>[]{UUID.class}, order));
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<BlockPos> containers(ServerLevel level, UUID area) {
        Entity e = level.getEntity(area);
        List<BlockPos> out = new ArrayList<>();
        try {
            if (storageArea.isInstance(e)) {
                e.getClass().getMethod("scanStorageBlocks").invoke(e);
                Map<BlockPos, ?> map = (Map<BlockPos, ?>) e.getClass().getField("storageMap").get(e);
                out.addAll(map.keySet());
            } else if (workshopArea.isInstance(e) || kitchenArea.isInstance(e)) {
                e.getClass().getMethod("scanArea").invoke(e);
                Map<BlockPos, ?> map = (Map<BlockPos, ?>) e.getClass().getField("containerMap").get(e);
                out.addAll(map.keySet());
            }
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Incompatible Workers API: containers", ex);
        }
        out.sort(Comparator.comparingLong(BlockPos::asLong));
        return out;
    }
}
