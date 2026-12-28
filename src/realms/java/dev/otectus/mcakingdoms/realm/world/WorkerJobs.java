package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.model.Companions;
import dev.otectus.mcakingdoms.realm.model.Companions.CustodyTransfer;
import dev.otectus.mcakingdoms.realm.model.Companions.JobState;
import dev.otectus.mcakingdoms.realm.model.Companions.TransferState;
import dev.otectus.mcakingdoms.realm.model.Companions.WorkerJob;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Realm production executed by real Villager Workers (docs/COMPATIBILITY.md, Workers). A realm
 * official assigns one of their own workers, a work area and the area holding its goods to a production chain of the
 * settlement. From then on that worker is the order's only executor: Kingdoms runs no cycle of its own for it, stocks
 * the chain's inputs into the custody area's containers from the settlement's stores, and collects the chain's outputs
 * from them into the stores. Each move is a {@link CustodyTransfer} keyed by operation, confirmed by the next save of
 * the level the containers are in; cycles, the production levy and completion count only confirmed output.
 *
 * <p>Assign, cancel and query are the whole surface; a cancelled or ended job restores the worker's previous assignment
 * and removes the craft order Kingdoms added, and Kingdoms' own cycle resumes. A worker that dies ends its job; one not
 * seen for three days while its custody area is loaded suspends it.
 */
public final class WorkerJobs {
    private WorkerJobs() {
    }

    static final String ADAPTER = "dev.otectus.mcakingdoms.compat.workers.WorkersAdapter";
    static final long INTERVAL = 600;
    static final long MISSING = 3 * RealmState.DAY;
    static final int BUFFER_CYCLES = 2;
    private static WorkerPort port;
    private static String unavailable = "Villager Workers is not installed";

    /** Installs the Villager Workers adapter when Workers is present (called once at common setup). */
    public static synchronized void install() {
        if (port != null || ModList.get() == null || !ModList.get().isLoaded("workers")) return;
        String version = ModList.get().getModContainerById("workers").map(m -> m.getModInfo().getVersion().toString()).orElse("");
        if (!version.startsWith("2.1.")) {
            // mods.toml accepts the 2.1 line; the adapter was audited against 2.1.0 and binds only to 2.1.x.
            unavailable = "Villager Workers " + version + " is not the audited 2.1 line";
            LogUtils.getLogger().warn("[MCA: Kingdoms] Villager Workers jobs are unavailable: {}", unavailable);
            return;
        }
        try {
            port = (WorkerPort) Class.forName(ADAPTER).getConstructor().newInstance();
            unavailable = "";
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            unavailable = "the installed Villager Workers does not match the 2.1.0 contract (" + failure + ")";
            LogUtils.getLogger().warn("[MCA: Kingdoms] Villager Workers jobs are unavailable: {}", unavailable);
        }
    }

    /** For tests: installs a port directly. */
    public static void installForTests(WorkerPort test) {
        port = test;
        unavailable = test == null ? "no provider" : "";
    }

    public static Optional<WorkerPort> port() {
        return Optional.ofNullable(port);
    }

    public static String status() {
        return port == null ? unavailable : port.provider() + " (assign, cancel, query; custody by level save)";
    }

    /** The work-area kind a chain needs: its site's gatherers, or a workshop or kitchen for crafted goods. */
    static Set<WorkerPort.AreaKind> kindsFor(RealmDefinitions.Chain chain) {
        if (chain.site() == null) return "food".equals(chain.category()) ? Set.of(WorkerPort.AreaKind.KITCHEN, WorkerPort.AreaKind.WORKSHOP) : Set.of(WorkerPort.AreaKind.WORKSHOP);
        return switch (chain.site()) {
            case FARM -> Set.of(WorkerPort.AreaKind.FARM);
            case GROVE -> Set.of(WorkerPort.AreaKind.GROVE);
            case MINE, QUARRY -> Set.of(WorkerPort.AreaKind.MINE);
            case FISHERY -> Set.of(WorkerPort.AreaKind.FISHERY);
            case PASTURE -> Set.of(WorkerPort.AreaKind.PASTURE);
            case WELL -> Set.of();
        };
    }

    static Stores.Refusal refuse(String key, String text, Object... args) {
        return new Stores.Refusal(key, text, args);
    }

    /**
     * Assigns {@code workerId} (owned by {@code player}) to {@code areaId} for {@code chainId} in the settlement the area
     * is in, holding goods in {@code custodyId} (the area itself for workshops and kitchens). {@code cycles} is how many
     * cycles to deliver, or -1 for a standing order.
     */
    public static WorkerJob assign(ServerPlayer player, UUID workerId, UUID areaId, UUID custodyId, ResourceLocation chainId, int cycles) {
        WorkerPort p = port().orElseThrow(() -> refuse("realm.mcakingdoms.workers.unavailable", "Villager Workers jobs are unavailable: %s", unavailable));
        MinecraftServer server = player.getServer();
        ServerLevel level = player.serverLevel();
        var chain = RealmDefinitions.active().chains().get(chainId);
        if (chain == null) throw refuse("realm.mcakingdoms.workers.no_chain", "There is no production chain %s.", chainId);
        Set<WorkerPort.AreaKind> kinds = kindsFor(chain);
        if (kinds.isEmpty()) throw refuse("realm.mcakingdoms.workers.chain_unsupported", "No Villager Workers worker can run %s.", chainId);
        var worker = p.worker(level, workerId).orElseThrow(() -> refuse("realm.mcakingdoms.workers.no_worker", "That worker is not here (it must be loaded in your dimension)."));
        if (!player.getUUID().equals(worker.owner())) throw refuse("realm.mcakingdoms.workers.not_owner", "Only a worker's owner may lend it to a realm.");
        var area = p.area(level, areaId).orElseThrow(() -> refuse("realm.mcakingdoms.workers.no_area", "That work area is not here."));
        if (!player.getUUID().equals(area.owner())) throw refuse("realm.mcakingdoms.workers.area_owner", "Use a work area you own.");
        if (!kinds.contains(area.kind())) throw refuse("realm.mcakingdoms.workers.area_kind", "That area is a %s; %s needs %s.", area.kind(), chainId, kinds);
        if (worker.works() != area.kind()) throw refuse("realm.mcakingdoms.workers.worker_kind", "That worker does not work a %s.", area.kind());
        UUID custodyArea = area.kind() == WorkerPort.AreaKind.WORKSHOP || area.kind() == WorkerPort.AreaKind.KITCHEN ? area.id() : custodyId;
        var custody = p.area(level, custodyArea).orElseThrow(() -> refuse("realm.mcakingdoms.workers.no_storage", "That storage area is not here."));
        if (custodyArea != area.id()) {
            if (custody.kind() != WorkerPort.AreaKind.STORAGE || !player.getUUID().equals(custody.owner()))
                throw refuse("realm.mcakingdoms.workers.storage_kind", "Choose a storage area you own for the job's goods.");
            if (custody.origin().distSqr(area.origin()) > 64 * 64) throw refuse("realm.mcakingdoms.workers.storage_far", "The storage area must be within 64 blocks of the work area.");
        }
        if (p.containers(level, custodyArea).isEmpty()) throw refuse("realm.mcakingdoms.workers.no_containers", "The job's storage holds no containers yet.");
        var settlement = RealmService.settlementAt(level, area.origin()).orElseThrow(() -> refuse("realm.mcakingdoms.workers.outside", "The work area must be inside a recognized settlement."));
        if (RealmService.settlementAt(level, custody.origin()).map(v -> !v.id().equals(settlement.id())).orElse(true))
            throw refuse("realm.mcakingdoms.workers.storage_outside", "The storage area must be in the same settlement.");
        var realm = RealmService.realmOf(server, settlement.id()).orElseThrow(() -> refuse("realm.mcakingdoms.store.unenrolled", "This settlement is not enrolled in a realm yet."));
        RealmService.requireAt(server, realm.id, settlement.id(), player, Polity.Power.STORE_MANAGE);
        // Section 9.3: gatherer work areas must pass HarvestGuard so Villager Workers cannot clear player builds or homes.
        if (chain.site() != null && !chain.site().takesNoBlocks()) {
            RealmState live = RealmService.state(server);
            HarvestGuard.Verdict verdict = HarvestGuard.check(level, live, settlement, chain.site(), area.origin());
            if (verdict != HarvestGuard.Verdict.ALLOWED) {
                throw refuse("realm.mcakingdoms.workers.area_protected",
                        "That work area cannot be assigned because its location is protected (%s).", verdict.name().toLowerCase(Locale.ROOT));
            }
        }
        UUID previous = worker.assignedArea();
        WorkerJob job = RealmService.store(server).commit(server, "worker-assign", s -> {
            for (WorkerJob j : s.workerJobs.values())
                if (j.state == JobState.ACTIVE && (workerId.equals(j.worker) || areaId.equals(j.workArea)))
                    throw refuse("realm.mcakingdoms.workers.busy", "That worker or area already runs a realm job.");
            Society.WorkOrder order = null;
            for (Society.WorkOrder o : s.orders.values())
                if (settlement.id().equals(o.settlement) && o.chain.equals(chainId.toString()) && (o.status == Society.OrderStatus.ACTIVE || o.status == Society.OrderStatus.WAITING)) order = o;
            if (order != null && order.executorJob != null && s.workerJobs.containsKey(order.executorJob) && s.workerJobs.get(order.executorJob).state == JobState.ACTIVE)
                throw refuse("realm.mcakingdoms.workers.order_taken", "Another worker already runs that order here.");
            if (order == null) {
                order = new Society.WorkOrder();
                order.id = UUID.randomUUID();
                order.settlement = settlement.id();
                order.realm = realm.id;
                order.chain = chainId.toString();
                order.cyclesWanted = cycles;
                order.priority = chain.priority();
                order.createdAt = s.clock;
                order.nextCycleAt = s.clock;
                order.reason = "workers";
                s.orders.put(order.id, order);
            }
            ProductionService.releaseWorkers(s, order);
            WorkerJob j = new WorkerJob();
            j.id = UUID.randomUUID();
            j.realm = realm.id;
            j.settlement = settlement.id();
            j.order = order.id;
            j.chain = chainId.toString();
            j.worker = workerId;
            j.owner = player.getUUID();
            j.workerType = worker.type();
            j.workArea = areaId;
            j.areaKind = area.kind().name();
            j.custodyArea = custodyArea;
            j.previousArea = previous;
            j.dimension = level.dimension().location().toString();
            j.anchor = area.origin().asLong();
            j.createdAt = s.clock;
            j.lastSeen = s.clock;
            j.cyclesWanted = cycles;
            j.assignedBy = player.getUUID();
            order.executorJob = j.id;
            order.status = Society.OrderStatus.ACTIVE;
            order.waiting = "";
            s.workerJobs.put(j.id, j);
            s.companionCounters.merge("workers.assigned", 1L, Long::sum);
            s.news(realm.id, "realm.mcakingdoms.news.worker_assigned", Conflict.Visibility.REALM, "worker|" + j.id, player.getGameProfile().getName(), chainId.getPath(), settlement.displayName());
            return j;
        });
        // The provider's own assignment and craft order follow the durable record (a refusal here is reported, not undone).
        p.assign(level, workerId, areaId);
        if ((area.kind() == WorkerPort.AreaKind.WORKSHOP || area.kind() == WorkerPort.AreaKind.KITCHEN) && !chain.outputs().isEmpty()) {
            var output = ResourceLocation.tryParse(chain.outputs().get(0).item());
            Optional<UUID> order = output == null ? Optional.empty() : p.addCraftOrder(level, areaId, output, "mcakingdoms:" + job.id);
            if (order.isPresent()) {
                UUID id = order.get();
                RealmService.store(server).commit(server, "worker-order", s -> { var j = s.workerJobs.get(job.id); if (j != null) j.craftOrder = id; return null; });
                job.craftOrder = id;
            }
        }
        return job;
    }

    /**
     * The usual way to assign: the player's own worker nearest them (within 8 blocks) that can run the chain, the area it
     * already works if that fits (else the player's nearest fitting area within 32 blocks), and the player's storage area
     * nearest that area (for gatherers).
     */
    public static WorkerJob assignNearby(ServerPlayer player, ResourceLocation chainId, int cycles) {
        WorkerPort p = port().orElseThrow(() -> refuse("realm.mcakingdoms.workers.unavailable", "Villager Workers jobs are unavailable: %s", unavailable));
        ServerLevel level = player.serverLevel();
        var chain = RealmDefinitions.active().chains().get(chainId);
        if (chain == null) throw refuse("realm.mcakingdoms.workers.no_chain", "There is no production chain %s.", chainId);
        Set<WorkerPort.AreaKind> kinds = kindsFor(chain);
        var worker = p.workersNear(level, player.blockPosition(), 8).stream()
                .filter(w -> player.getUUID().equals(w.owner()) && kinds.contains(w.works()))
                .min(java.util.Comparator.comparingDouble(w -> w.pos().distSqr(player.blockPosition())))
                .orElseThrow(() -> refuse("realm.mcakingdoms.workers.none_near", "Stand next to one of your workers who can run %s.", chainId));
        var area = worker.assignedArea() == null ? Optional.<WorkerPort.Area>empty() : p.area(level, worker.assignedArea())
                .filter(a -> player.getUUID().equals(a.owner()) && a.kind() == worker.works());
        if (area.isEmpty()) area = p.areasNear(level, worker.pos(), 32).stream()
                .filter(a -> player.getUUID().equals(a.owner()) && a.kind() == worker.works())
                .min(java.util.Comparator.comparingDouble(a -> a.origin().distSqr(worker.pos())));
        var work = area.orElseThrow(() -> refuse("realm.mcakingdoms.workers.no_area_near", "Set up a %s area of yours near the worker first.", worker.works()));
        UUID custody = work.id();
        if (work.kind() != WorkerPort.AreaKind.WORKSHOP && work.kind() != WorkerPort.AreaKind.KITCHEN)
            custody = p.areasNear(level, work.origin(), 64).stream()
                    .filter(a -> a.kind() == WorkerPort.AreaKind.STORAGE && player.getUUID().equals(a.owner()))
                    .min(java.util.Comparator.comparingDouble(a -> a.origin().distSqr(work.origin())))
                    .map(WorkerPort.Area::id)
                    .orElseThrow(() -> refuse("realm.mcakingdoms.workers.no_storage_near", "Set up a storage area of yours within 64 blocks of the work area first."));
        return assign(player, worker.id(), work.id(), custody, chainId, cycles);
    }

    /** Ends a job (by its assigning player, the worker's owner, or anyone holding store management in the realm). */
    public static WorkerJob cancel(MinecraftServer server, ServerPlayer actor, UUID jobId, String reason) {
        RealmState state = RealmService.state(server);
        WorkerJob current = state.workerJobs.get(jobId);
        if (current == null) throw refuse("realm.mcakingdoms.workers.no_job", "There is no such realm worker job.");
        if (actor != null && !actor.getUUID().equals(current.owner) && !RealmService.canAt(server, current.realm, current.settlement, actor.getUUID(), Polity.Power.STORE_MANAGE))
            throw refuse("realm.mcakingdoms.refusal.power", "You do not hold an office of this realm that may do this (%s).", "store_manage");
        WorkerJob done = RealmService.store(server).commit(server, "worker-cancel", s -> {
            WorkerJob j = s.workerJobs.get(jobId);
            if (j.state != JobState.ACTIVE && j.state != JobState.SUSPENDED) return j;
            end(s, j, JobState.CANCELLED, reason);
            return j;
        });
        release(server, done);
        return done;
    }

    /** What a job is doing now (a copy; safe to call repeatedly). */
    public static Optional<WorkerJob> query(MinecraftServer server, UUID jobId) {
        WorkerJob j = RealmService.state(server).workerJobs.get(jobId);
        if (j == null) return Optional.empty();
        var gson = new com.google.gson.Gson();
        return Optional.of(gson.fromJson(gson.toJson(j), WorkerJob.class));
    }

    static void end(RealmState s, WorkerJob j, JobState to, String reason) {
        j.state = to;
        j.reason = reason == null ? "" : reason;
        Society.WorkOrder o = s.orders.get(j.order);
        if (o != null && j.id.equals(o.executorJob)) {
            o.executorJob = null;
            if (to == JobState.COMPLETED) o.status = Society.OrderStatus.DONE;
        }
        s.companionCounters.merge("workers." + to.name().toLowerCase(Locale.ROOT), 1L, Long::sum);
    }

    /** Undoes what Kingdoms changed in the provider (only while the entities are loaded; otherwise there is nothing to undo yet). */
    static void release(MinecraftServer server, WorkerJob j) {
        if (port == null) return;
        ServerLevel level = TravelService.level(server, j.dimension);
        if (level == null) return;
        port.worker(level, j.worker).ifPresent(w -> { if (j.workArea.equals(w.assignedArea())) port.assign(level, j.worker, j.previousArea); });
        if (j.craftOrder != null) port.removeCraftOrder(level, j.workArea, j.craftOrder);
    }

    // ---- pass ------------------------------------------------------------------------------------------------------------

    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        if (s.workerJobs.isEmpty()) return;
        // Orders whose job is gone or no longer active get Kingdoms' own cycle back.
        for (Society.WorkOrder o : s.orders.values()) {
            if (o.executorJob == null) continue;
            WorkerJob j = s.workerJobs.get(o.executorJob);
            if (j == null || j.state != JobState.ACTIVE) o.executorJob = null;
        }
        if (port == null) return;
        for (WorkerJob j : new ArrayList<>(s.workerJobs.values())) {
            if (j.state != JobState.ACTIVE) continue;
            String cursor = "workers|" + j.id;
            if (s.clock - s.cursors.getOrDefault(cursor, -INTERVAL) < INTERVAL) continue;
            ServerLevel level = TravelService.level(server, j.dimension);
            if (level == null || !dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, BlockPos.of(j.anchor))) continue;
            s.cursors.put(cursor, s.clock);
            var custody = port.area(level, j.custodyArea);
            if (custody.isEmpty()) continue;
            if (port.worker(level, j.worker).isPresent()) j.lastSeen = s.clock;
            else if (s.clock - j.lastSeen > MISSING) {
                end(s, j, JobState.SUSPENDED, "worker not seen for three days");
                fx.changed();
                continue;
            }
            var chain = RealmDefinitions.active().chains().get(ResourceLocation.tryParse(j.chain));
            if (chain == null) { end(s, j, JobState.ENDED, "chain removed"); fx.changed(); continue; }
            List<BlockPos> containers = port.containers(level, j.custodyArea);
            if (containers.isEmpty()) continue;
            collect(s, j, chain, level, containers, fx);
            supply(s, j, chain, level, containers, fx);
        }
    }

    static Set<String> inputItems(RealmDefinitions.Chain chain) {
        Set<String> out = new HashSet<>();
        for (var ing : chain.inputs()) if (ing.item() != null) out.add(ing.item());
        for (var ing : chain.fuel()) if (ing.item() != null) out.add(ing.item());
        return out;
    }

    /** Output kinds Kingdoms collects: the chain's outputs that are not also its inputs (seed stays with the farmer). */
    static Set<String> collectable(RealmDefinitions.Chain chain) {
        Set<String> inputs = inputItems(chain);
        Set<String> out = new HashSet<>();
        for (var o : chain.outputs()) if (o.item() != null && !inputs.contains(o.item())) out.add(o.item());
        return out;
    }

    static long unitsPerCycle(RealmDefinitions.Chain chain) {
        Set<String> kinds = collectable(chain);
        long n = 0;
        for (var o : chain.outputs()) if (kinds.contains(o.item())) n += Math.max(1, o.count());
        return Math.max(1, n);
    }

    static Optional<Economy.Store> outputStore(RealmState s, WorkerJob j, RealmDefinitions.Chain chain) {
        return RealmService.settlementStore(s, j.settlement, chain.store()).or(() -> RealmService.settlementStore(s, j.settlement, Economy.StoreKind.GENERAL));
    }

    static void collect(RealmState s, WorkerJob j, RealmDefinitions.Chain chain, ServerLevel level, List<BlockPos> containers, Effects fx) {
        Set<String> kinds = collectable(chain);
        if (kinds.isEmpty()) return;
        Economy.Store store = outputStore(s, j, chain).orElse(null);
        if (store == null) return;
        // Goods already on their way into the store count against its room.
        List<Stack> incoming = new ArrayList<>();
        for (CustodyTransfer t : s.custodyTransfers.values())
            if (t.state == TransferState.PENDING && "OUT".equals(t.direction) && store.id.equals(t.store)) Stack.merge(incoming, t.goods);
        List<Stack> found = WorldContainers.contents(level, containers, st -> kinds.contains(st.item));
        List<Stack> take = new ArrayList<>();
        for (Stack st : found) {
            List<Stack> trial = Stack.copyAll(take);
            Stack.merge(trial, List.of(st));
            List<Stack> all = Stack.copyAll(incoming);
            Stack.merge(all, trial);
            if (Stores.fits(store, all)) take = trial;
        }
        if (take.isEmpty()) return;
        CustodyTransfer t = new CustodyTransfer();
        t.id = UUID.randomUUID();
        t.job = j.id;
        t.direction = "OUT";
        t.store = store.id;
        t.dimension = j.dimension;
        for (BlockPos pos : containers) t.containers.add(pos.asLong());
        t.goods = take;
        t.at = s.clock;
        s.custodyTransfers.put(t.id, t);
        UUID id = t.id;
        List<Stack> wanted = Stack.copyAll(take);
        fx.later(server -> {
            List<Stack> moved = WorldContainers.take(level, containers, wanted);
            if (Stack.sameMultiset(moved, wanted)) return;
            // The world held less than read a moment ago: the records follow what actually moved.
            RealmService.store(server).commit(server, "custody-shortfall", st -> {
                CustodyTransfer x = st.custodyTransfers.get(id);
                if (x != null && x.state == TransferState.PENDING) { x.goods = moved; x.detail = "shortfall"; }
                return null;
            });
        });
    }

    static void supply(RealmState s, WorkerJob j, RealmDefinitions.Chain chain, ServerLevel level, List<BlockPos> containers, Effects fx) {
        List<RealmDefinitions.Ingredient> needs = ProductionService.concat(chain.inputs(), chain.fuel());
        if (needs.isEmpty()) return;
        List<Stack> present = WorldContainers.contents(level, containers, st -> true);
        for (CustodyTransfer t : s.custodyTransfers.values())
            if (t.state == TransferState.PENDING && "IN".equals(t.direction) && j.id.equals(t.job)) Stack.merge(present, t.goods);
        List<Economy.Store> stores = RealmService.settlementStores(s, j.settlement);
        for (var ing : needs) {
            long have = 0;
            for (Stack st : present) if (ing.matches(st.item, tag -> ProductionService.inTag(st.item, tag))) have += st.count;
            long want = (long) ing.count() * BUFFER_CYCLES - have;
            if (want <= 0) continue;
            for (Economy.Store from : stores) {
                var picked = ProductionService.pick(Stores.available(from), ing, Math.min(want, Stack.totalCount(Stores.available(from).stream()
                        .filter(st -> ing.matches(st.item, tag -> ProductionService.inTag(st.item, tag))).toList())));
                if (picked.isEmpty() || picked.get().isEmpty()) continue;
                List<Stack> goods = picked.get();
                Stores.take(from, goods);
                CustodyTransfer t = new CustodyTransfer();
                t.id = UUID.randomUUID();
                t.job = j.id;
                t.direction = "IN";
                t.store = from.id;
                t.dimension = j.dimension;
                for (BlockPos pos : containers) t.containers.add(pos.asLong());
                t.goods = goods;
                t.at = s.clock;
                s.custodyTransfers.put(t.id, t);
                Stack.merge(j.supplied, goods);
                s.record(j.realm, Economy.LedgerKind.TRANSFER, from.kind.name().toLowerCase(Locale.ROOT), "worker job " + j.id, goods, 0, "", j.id, "inputs for " + j.chain);
                UUID id = t.id;
                fx.later(server -> {
                    List<Stack> left = WorldContainers.insert(level, containers, goods);
                    if (left.isEmpty()) return;
                    // What did not fit never left custody: it goes back to the store at once.
                    RealmService.store(server).commit(server, "custody-refund", st -> {
                        CustodyTransfer x = st.custodyTransfers.get(id);
                        Economy.Store back = x == null ? null : st.stores.get(x.store);
                        if (x == null || x.state != TransferState.PENDING || back == null) return null;
                        Stack.remove(x.goods, left);
                        Stores.put(back, left);
                        x.detail = "partly refunded: did not fit";
                        return null;
                    });
                });
                break;
            }
        }
    }

    /** A save of {@code dimension} confirms the transfers recorded before it. */
    static void confirm(RealmState s, String dimension) {
        for (CustodyTransfer t : s.custodyTransfers.values()) {
            if (t.state != TransferState.PENDING || !t.dimension.equals(dimension)) continue;
            t.state = TransferState.CONFIRMED;
            if (!"OUT".equals(t.direction) || t.goods.isEmpty()) continue;
            Economy.Store store = s.stores.get(t.store);
            WorkerJob j = s.workerJobs.get(t.job);
            if (store == null || j == null) continue;
            if (!Stores.fits(store, t.goods)) { t.detail = "store full at confirmation; kept as evidence"; continue; }
            Stores.put(store, t.goods);
            Stack.merge(j.collected, t.goods);
            s.record(j.realm, Economy.LedgerKind.PRODUCTION, "worker job " + j.id, store.kind.name().toLowerCase(Locale.ROOT), t.goods, 0, "", j.id, "Villager Workers output, " + j.chain);
            var chain = RealmDefinitions.active().chains().get(ResourceLocation.tryParse(j.chain));
            Society.WorkOrder o = s.orders.get(j.order);
            if (chain == null || o == null) continue;
            j.carry += Stack.totalCount(t.goods);
            long per = unitsPerCycle(chain);
            int cycles = (int) Math.min(Integer.MAX_VALUE, j.carry / per);
            j.carry -= (long) cycles * per;
            if (cycles <= 0) continue;
            j.cyclesCredited += cycles;
            o.cyclesDone += cycles;
            ProductionService.levy(s, o, store, t.goods, List.of());
            if (j.cyclesWanted > 0 && j.cyclesCredited >= j.cyclesWanted && j.state == JobState.ACTIVE) {
                end(s, j, JobState.COMPLETED, "delivered " + j.cyclesCredited + " cycles");
                s.news(j.realm, "realm.mcakingdoms.news.worker_job_done", Conflict.Visibility.REALM, "worker-done|" + j.id, j.chain, j.cyclesCredited);
            }
        }
        s.custodyTransfers.values().removeIf(t -> t.state != TransferState.PENDING && s.clock - t.at > 7 * RealmState.DAY);
    }

    /** At start: transfers never confirmed by a save never happened on the world side. */
    public static void reconcileAtStart(RealmState s) {
        for (CustodyTransfer t : s.custodyTransfers.values()) {
            if (t.state != TransferState.PENDING) continue;
            t.state = TransferState.ROLLED_BACK;
            if ("IN".equals(t.direction)) {
                Economy.Store store = s.stores.get(t.store);
                if (store != null && Stores.fits(store, t.goods)) Stores.put(store, t.goods);
                t.detail = "refunded at start: the containers were never saved with these goods";
            } else t.detail = "dropped at start: the goods are still in the containers";
            s.companionCounters.merge("workers.transfer_rolled_back", 1L, Long::sum);
        }
    }

    // ---- world hooks (FORGE bus) ---------------------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void saved(LevelEvent.Save event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            savedTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.SAVE_HOOKS, kdTimed);
        }
    }

    private static void savedTimed(LevelEvent.Save event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        MinecraftServer server = level.getServer();
        dev.otectus.mcakingdoms.realm.RealmStore store;
        try { store = RealmService.store(server); } catch (RuntimeException notReady) { return; }
        if (!store.writable()) return;
        String dim = level.dimension().location().toString();
        if (store.read().custodyTransfers.values().stream().noneMatch(t -> t.state == TransferState.PENDING && t.dimension.equals(dim))) return;
        try { store.commitSoon(server, "custody-confirmed", s -> { confirm(s, dim); return null; }); }
        catch (RuntimeException failure) { LogUtils.getLogger().warn("[MCA: Kingdoms] Worker custody could not be confirmed after a save ({}); the next save confirms it", failure.toString()); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void died(LivingDeathEvent event) {
        if (event.isCanceled() || !(event.getEntity().level() instanceof ServerLevel level)) return;
        UUID dead = event.getEntity().getUUID();
        MinecraftServer server = level.getServer();
        dev.otectus.mcakingdoms.realm.RealmStore store;
        try { store = RealmService.store(server); } catch (RuntimeException notReady) { return; }
        if (!store.writable() || store.read().workerJobs.values().stream().noneMatch(j -> dead.equals(j.worker) && j.state == JobState.ACTIVE)) return;
        try {
            store.commit(server, "worker-died", s -> {
                for (WorkerJob j : s.workerJobs.values()) if (dead.equals(j.worker) && j.state == JobState.ACTIVE) end(s, j, JobState.ENDED, "the worker died");
                return null;
            });
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] A dead worker's realm job could not be ended now ({}); the job suspends when the worker stays missing", failure.toString());
        }
    }
}
