package dev.otectus.mcakingdoms.compat.workers;

import com.talhanation.workers.entities.AbstractWorkerEntity;
import com.talhanation.workers.entities.AnimalFarmerEntity;
import com.talhanation.workers.entities.CookEntity;
import com.talhanation.workers.entities.CraftsmanEntity;
import com.talhanation.workers.entities.FarmerEntity;
import com.talhanation.workers.entities.FishermanEntity;
import com.talhanation.workers.entities.LumberjackEntity;
import com.talhanation.workers.entities.MinerEntity;
import com.talhanation.workers.entities.workarea.AbstractWorkAreaEntity;
import com.talhanation.workers.entities.workarea.AnimalPenArea;
import com.talhanation.workers.entities.workarea.CropArea;
import com.talhanation.workers.entities.workarea.FishingArea;
import com.talhanation.workers.entities.workarea.KitchenArea;
import com.talhanation.workers.entities.workarea.LumberArea;
import com.talhanation.workers.entities.workarea.MiningArea;
import com.talhanation.workers.entities.workarea.StorageArea;
import com.talhanation.workers.entities.workarea.WorkshopArea;
import com.talhanation.workers.world.CraftOrder;
import dev.otectus.mcakingdoms.realm.world.WorkerPort;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Villager Workers 2.1.0 behind {@link WorkerPort}: compiled against the published jar (libs/companions, pinned) and
 * loaded by reflection from {@code WorkerJobs} only when Workers is installed, so no Kingdoms class links a Workers type
 * otherwise. It uses Workers' own assignment ({@code setAssignedWorkArea}), its craft orders ({@code CraftOrder.fromRecipe}
 * with a {@code sourceKey}), and the containers its storage, workshop and kitchen areas scanned. Nothing here drives a
 * worker's AI: Workers does the work; Kingdoms supplies inputs and collects outputs.
 */
public final class WorkersAdapter implements WorkerPort {
    /** The release this adapter was written and tested against. */
    public static final String TESTED = "2.1.0";

    public WorkersAdapter() {
        // Touch the classes this adapter links so an incompatible jar fails here, at install, not mid-game.
        AbstractWorkerEntity.class.getName();
        WorkshopArea.class.getName();
        CraftOrder.class.getName();
    }

    @Override
    public String provider() {
        return "workers " + ModList.get().getModContainerById("workers").map(m -> m.getModInfo().getVersion().toString()).orElse("?");
    }

    private static Worker view(AbstractWorkerEntity w) {
        return new Worker(w.getUUID(), w.getOwnerUUID(), String.valueOf(ForgeRegistries.ENTITY_TYPES.getKey(w.getType())), works(w),
                w.getAssignedWorkArea(), w.blockPosition(), w.isAlive());
    }

    private static AreaKind kind(AbstractWorkAreaEntity area) {
        if (area instanceof CropArea) return AreaKind.FARM;
        if (area instanceof LumberArea) return AreaKind.GROVE;
        if (area instanceof MiningArea) return AreaKind.MINE;
        if (area instanceof FishingArea) return AreaKind.FISHERY;
        if (area instanceof AnimalPenArea) return AreaKind.PASTURE;
        if (area instanceof WorkshopArea) return AreaKind.WORKSHOP;
        if (area instanceof KitchenArea) return AreaKind.KITCHEN;
        if (area instanceof StorageArea) return AreaKind.STORAGE;
        return AreaKind.OTHER;
    }

    private static Area view(AbstractWorkAreaEntity a) {
        AABB box = a.getArea() == null ? a.getBoundingBox() : a.getArea();
        return new Area(a.getUUID(), a.getPlayerUUID(), a.getTeamStringID(), kind(a), a.getOriginPos(),
                BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX, box.maxY, box.maxZ));
    }

    @Override
    public Optional<Worker> worker(ServerLevel level, UUID id) {
        Entity e = level.getEntity(id);
        return e instanceof AbstractWorkerEntity w ? Optional.of(view(w)) : Optional.empty();
    }

    @Override
    public Optional<Area> area(ServerLevel level, UUID id) {
        Entity e = level.getEntity(id);
        return e instanceof AbstractWorkAreaEntity a ? Optional.of(view(a)) : Optional.empty();
    }

    @Override
    public List<Area> areasNear(ServerLevel level, BlockPos pos, int radius) {
        List<Area> out = new ArrayList<>();
        for (AbstractWorkAreaEntity a : AbstractWorkAreaEntity.getNearbyAreas(level, pos, radius)) out.add(view(a));
        return out;
    }

    @Override
    public List<Worker> workersNear(ServerLevel level, BlockPos pos, int radius) {
        List<Worker> out = new ArrayList<>();
        for (AbstractWorkerEntity w : level.getEntitiesOfClass(AbstractWorkerEntity.class, new AABB(pos).inflate(radius))) out.add(view(w));
        return out;
    }

    /** The area kind each worker class works. */
    private static AreaKind works(AbstractWorkerEntity w) {
        if (w instanceof FarmerEntity) return AreaKind.FARM;
        if (w instanceof LumberjackEntity) return AreaKind.GROVE;
        if (w instanceof MinerEntity) return AreaKind.MINE;
        if (w instanceof FishermanEntity) return AreaKind.FISHERY;
        if (w instanceof AnimalFarmerEntity) return AreaKind.PASTURE;
        if (w instanceof CraftsmanEntity) return AreaKind.WORKSHOP;
        if (w instanceof CookEntity) return AreaKind.KITCHEN;
        return AreaKind.OTHER;
    }

    @Override
    public boolean assign(ServerLevel level, UUID worker, UUID area) {
        if (!(level.getEntity(worker) instanceof AbstractWorkerEntity w)) return false;
        w.setAssignedWorkArea(area);
        return java.util.Objects.equals(w.getAssignedWorkArea(), area);
    }

    @Override
    public Optional<UUID> addCraftOrder(ServerLevel level, UUID area, ResourceLocation output, String sourceKey) {
        if (!(level.getEntity(area) instanceof WorkshopArea workshop)) return Optional.empty();
        CraftOrder existing = workshop.findOrder(sourceKey);
        if (existing != null) return Optional.of(existing.uuid);
        Recipe<?> recipe = recipeFor(level, output).orElse(null);
        if (recipe == null) return Optional.empty();
        CraftOrder order = CraftOrder.fromRecipe(recipe, level.registryAccess());
        order.sourceKey = sourceKey;
        order.mode = CraftOrder.Mode.STOCK;
        order.amount = Math.max(1, Math.min(CraftOrder.MAX_AMOUNT, order.result.getMaxStackSize() * 2));
        order.enabled = true;
        order.clampValues();
        return workshop.addOrUpdateOrder(order) ? Optional.of(order.uuid) : Optional.empty();
    }

    /** A crafting recipe, else a smelting recipe, whose result is {@code output} (the lowest recipe id wins, for determinism). */
    static Optional<Recipe<?>> recipeFor(ServerLevel level, ResourceLocation output) {
        var item = ForgeRegistries.ITEMS.getValue(output);
        if (item == null) return Optional.empty();
        var manager = level.getRecipeManager();
        Optional<Recipe<?>> crafting = manager.getAllRecipesFor(RecipeType.CRAFTING).stream()
                .filter(r -> r.getResultItem(level.registryAccess()).is(item))
                .sorted(java.util.Comparator.comparing(r -> r.getId().toString())).<Recipe<?>>map(r -> r).findFirst();
        if (crafting.isPresent()) return crafting;
        return manager.getAllRecipesFor(RecipeType.SMELTING).stream()
                .filter(r -> r.getResultItem(level.registryAccess()).is(item))
                .sorted(java.util.Comparator.comparing(r -> r.getId().toString())).<Recipe<?>>map(r -> r).findFirst();
    }

    @Override
    public boolean removeCraftOrder(ServerLevel level, UUID area, UUID order) {
        return level.getEntity(area) instanceof WorkshopArea workshop && workshop.removeOrder(order);
    }

    @Override
    public List<BlockPos> containers(ServerLevel level, UUID area) {
        Entity e = level.getEntity(area);
        List<BlockPos> out = new ArrayList<>();
        if (e instanceof StorageArea storage) {
            storage.scanStorageBlocks();
            out.addAll(storage.storageMap.keySet());
        } else if (e instanceof WorkshopArea workshop) {
            workshop.scanArea();
            out.addAll(workshop.containerMap.keySet());
        } else if (e instanceof KitchenArea kitchen) {
            kitchen.scanArea();
            out.addAll(kitchen.containerMap.keySet());
        }
        out.sort(java.util.Comparator.comparingLong(BlockPos::asLong));
        return out;
    }
}
