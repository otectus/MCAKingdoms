package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Functional staged construction (handoff 9.2-9.3). A building plan is surveyed onto a safe plot, its exact bill of
 * materials is reserved from real stores, a real resident works as builder, and the plan's stages are placed block by
 * block, each placement consuming one reserved item. Completion requires the plan's functional blocks to be standing;
 * only then is the facility registered (beds, a granary store, a well, cells, a crossing). A building that later loses
 * its function is damaged until a repair consumes new materials. Private builds are never overwritten: a plot that
 * changed blocks the project instead.
 */
public final class ConstructionService {
    private ConstructionService() {
    }

    private static final TicketType<ChunkPos> TICKET = TicketType.create("mcakingdoms_construction", Comparator.comparingLong(ChunkPos::toLong), 400);

    public static Project propose(RealmState s, UUID realm, UUID settlement, ResourceLocation plan, String need, UUID repairOf) {
        return propose(s, realm, settlement, plan, need, repairOf, null);
    }

    /** Proposes a building project with optional operation-ID idempotency (retrying the same operationId returns the existing project). */
    public static Project propose(RealmState s, UUID realm, UUID settlement, ResourceLocation plan, String need, UUID repairOf, UUID operationId) {
        if (operationId != null) {
            Project existing = s.projects.get(operationId);
            if (existing != null && settlement.equals(existing.settlement) && existing.plan.equals(plan.toString())) {
                return existing;
            }
        }
        var def = RealmDefinitions.active().plans().get(plan);
        if (def == null) throw new Stores.Refusal("realm.mcakingdoms.build.no_plan", "That building plan is not loaded.");
        for (Project p : s.projects.values())
            if (settlement.equals(p.settlement) && p.plan.equals(plan.toString()) && p.status != ProjectStatus.COMPLETE && p.status != ProjectStatus.CANCELLED)
                throw new Stores.Refusal("realm.mcakingdoms.build.duplicate", "A project for that building is already under way here.");
        Project p = new Project();
        p.id = operationId != null && !s.projects.containsKey(operationId) ? operationId : UUID.randomUUID();
        p.realm = realm;
        p.settlement = settlement;
        p.plan = plan.toString();
        p.need = need == null ? "" : need;
        p.repairOf = repairOf;
        p.createdAt = s.clock;
        p.status = ProjectStatus.PROPOSED;
        s.projects.put(p.id, p);
        s.news(realm, "realm.mcakingdoms.news.project_proposed", Conflict.Visibility.REALM, "proj|" + p.id, plan.getPath(), need == null ? "" : need);
        return p;
    }

    public static Optional<RealmDefinitions.Plan> plan(Project p) {
        return Optional.ofNullable(RealmDefinitions.active().plans().get(ResourceLocation.tryParse(p.plan)));
    }

    static BlockState state(String block) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK.asLookup(), block, false).blockState();
        } catch (Exception invalid) {
            return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
        }
    }

    static boolean replaceable(BlockState state) {
        return state.isAir() || state.canBeReplaced() || state.is(net.minecraft.tags.BlockTags.FLOWERS) || state.is(net.minecraft.tags.BlockTags.SAPLINGS);
    }

    /** Finds a safe plot in loaded chunks near the settlement: all cells free, solid ground under the base, clear of other projects. */
    static Optional<BlockPos> surveyPlot(ServerLevel level, SettlementView v, RealmDefinitions.Plan plan, RealmState s, long seed) {
        var random = new SplittableRandom(seed);
        int radius = Math.max(12, v.radius());
        for (int attempt = 0; attempt < 24; attempt++) {
            int dx = random.nextInt(-radius, radius + 1), dz = random.nextInt(-radius, radius + 1);
            if (dx * dx + dz * dz < 64) continue;
            int x = v.anchor().getX() + dx, z = v.anchor().getZ() + dz;
            if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, x >> 4, z >> 4) || !dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, (x + plan.sizeX()) >> 4, (z + plan.sizeZ()) >> 4)) continue;
            Optional<BlockPos> safe = SafeGround.find(level, new BlockPos(x, v.anchor().getY(), z), 0);
            if (safe.isEmpty()) continue;
            BlockPos origin = safe.get();
            if (fits(level, origin, plan) && clearOfProjects(s, level.dimension().location().toString(), origin, plan)) return Optional.of(origin);
        }
        return Optional.empty();
    }

    static boolean fits(ServerLevel level, BlockPos origin, RealmDefinitions.Plan plan) {
        // SPEC-12 / LR-15 #6: reject farmland, path blocks, and any constructed player build within 3 blocks.
        if (HarvestGuard.constructedWithin(level, origin, 3)) return false;
        BlockPos farCorner = origin.offset(Math.max(0, plan.sizeX() - 1), 0, Math.max(0, plan.sizeZ() - 1));
        if (HarvestGuard.constructedWithin(level, farCorner, 3)) return false;
        for (int x = 0; x < plan.sizeX(); x++) for (int z = 0; z < plan.sizeZ(); z++) {
            BlockPos base = origin.offset(x, -1, z);
            if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, base)) return false;
            BlockState baseState = level.getBlockState(base);
            if (!baseState.isSolid()) return false;
            if (baseState.getBlock() instanceof net.minecraft.world.level.block.FarmBlock
                    || baseState.getBlock() instanceof net.minecraft.world.level.block.DirtPathBlock) return false;
            for (int y = 0; y < plan.sizeY(); y++) {
                BlockPos cell = origin.offset(x, y, z);
                BlockState cur = level.getBlockState(cell);
                if (cur.getBlock() instanceof net.minecraft.world.level.block.FarmBlock
                        || cur.getBlock() instanceof net.minecraft.world.level.block.DirtPathBlock) return false;
                if (!replaceable(cur)) return false;
            }
        }
        return true;
    }

    static boolean clearOfProjects(RealmState s, String dimension, BlockPos origin, RealmDefinitions.Plan plan) {
        // Also reject overlapping marked worksites or other projects (SPEC-12 #6).
        for (WorkArea area : s.workAreas.values()) {
            if (!dimension.equals(area.dimension)) continue;
            BlockPos c = BlockPos.of(area.center);
            if (Math.abs(c.getX() - origin.getX()) <= area.radius + plan.sizeX()
                    && Math.abs(c.getZ() - origin.getZ()) <= area.radius + plan.sizeZ()) return false;
        }
        for (Project other : s.projects.values()) {
            if (other.status == ProjectStatus.CANCELLED || other.status == ProjectStatus.PROPOSED) continue;
            if (!dimension.equals(other.dimension)) continue;
            BlockPos o = BlockPos.of(other.origin);
            if (Math.abs(o.getX() - origin.getX()) < plan.sizeX() + 16 && Math.abs(o.getZ() - origin.getZ()) < plan.sizeZ() + 16) return false;
        }
        return true;
    }

    /** One pass over projects: survey, supply, staff, place, validate. */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        for (Project p : new ArrayList<>(s.projects.values())) {
            if (p.status == ProjectStatus.COMPLETE || p.status == ProjectStatus.CANCELLED) continue;
            var def = plan(p).orElse(null);
            if (def == null) { p.status = ProjectStatus.BLOCKED; p.reason = "realm.mcakingdoms.build.wait.plan"; continue; }
            if (s.clock < p.nextStepAt) continue;
            var view = McaKingdomsApi.get(server).getSettlement(p.settlement).orElse(null);
            ServerLevel level = view == null ? null : server.getLevel(view.dimension());
            if (view == null || level == null) continue;
            switch (p.status) {
                case PROPOSED, BLOCKED -> {
                    if (p.origin == 0 || p.status == ProjectStatus.PROPOSED) {
                        if (p.repairOf != null) {
                            Facility f = s.facilities.get(p.repairOf);
                            if (f != null) { p.origin = s.projects.containsKey(f.project) ? s.projects.get(f.project).origin : f.pos; p.dimension = f.dimension; }
                        } else {
                            var plot = surveyPlot(level, view, def, s, p.id.getLeastSignificantBits() ^ s.clock);
                            if (plot.isEmpty()) { block(p, s, "realm.mcakingdoms.build.wait.plot"); fx.changed(); continue; }
                            p.origin = plot.get().asLong();
                            p.dimension = view.dimension().location().toString();
                        }
                        p.status = ProjectStatus.SURVEYED;
                        fx.changed();
                    } else {
                        p.status = ProjectStatus.SURVEYED;
                    }
                }
                case SURVEYED -> {
                    // SPEC-12 / LR-15 #1: compute remaining bill = missing blocks minus goods still reserved; reserve ONLY the difference!
                    List<Stack> needed = p.repairOf == null && p.stage == 0 && p.placed == 0 && p.consumed.isEmpty()
                            ? def.bill() : missing(level, p, def);
                    Economy.Store existingStore = p.store == null ? null : s.stores.get(p.store);
                    Economy.Reservation existingRes = (existingStore == null || p.reservation == null)
                            ? null : existingStore.reservations.get(p.reservation);
                    List<Stack> alreadyReserved = existingRes == null ? List.of() : existingRes.goods;
                    List<Stack> delta = subtractBill(needed, alreadyReserved);
                    if (delta.isEmpty() && existingRes != null) {
                        p.status = ProjectStatus.SUPPLIED;
                        fx.changed();
                        continue;
                    }
                    Economy.Store store = (existingStore != null && Stack.contains(Stores.available(existingStore), delta))
                            ? existingStore
                            : supplyStore(s, p.settlement, delta).orElse(null);
                    if (store == null) {
                        block(p, s, "realm.mcakingdoms.build.wait.materials");
                        offerSupplyJob(s, p, delta);
                        fx.changed();
                        continue;
                    }
                    p.store = store.id;
                    if (p.reservation == null) p.reservation = RealmState.stableId("project", p.id.toString());
                    if (existingRes != null && store.id.equals(existingStore.id)) {
                        // Top up existing reservation by the delta only (never double-reserving the full bill!).
                        Stack.merge(existingRes.goods, Stack.copyAll(delta));
                        existingRes.expires = Math.max(existingRes.expires, s.clock + 30 * RealmState.DAY);
                    } else {
                        List<Stack> totalForStore = existingRes != null ? needed : delta;
                        if (existingStore != null && existingRes != null) Stores.release(existingStore, p.reservation);
                        if (!Stack.contains(Stores.available(store), totalForStore)) {
                            block(p, s, "realm.mcakingdoms.build.wait.materials");
                            offerSupplyJob(s, p, totalForStore);
                            fx.changed();
                            continue;
                        }
                        Stores.reserve(store, p.reservation, "construction", p.id, totalForStore, 0, s.currencyOf(p.realm), s.clock, s.clock + 30 * RealmState.DAY);
                    }
                    p.status = ProjectStatus.SUPPLIED;
                    fx.changed();
                }
                case SUPPLIED -> {
                    Person builder = ensureLiveBuilder(s, p);
                    if (builder == null) { block(p, s, "realm.mcakingdoms.build.wait.builder"); p.status = ProjectStatus.SUPPLIED; fx.changed(); continue; }
                    p.status = ProjectStatus.BUILDING;
                    fx.changed();
                }
                case BUILDING -> { step(server, s, p, def, level, fx); }
                case VALIDATING -> { validate(server, s, p, def, level, fx); }
                default -> { }
            }
        }
        damage(server, s, fx);
    }

    static void block(Project p, RealmState s, String why) {
        p.status = ProjectStatus.BLOCKED;
        p.reason = why;
        p.nextStepAt = s.clock + 2_400;
    }

    static Optional<Economy.Store> supplyStore(RealmState s, UUID settlement, List<Stack> bill) {
        for (Economy.StoreKind kind : List.of(Economy.StoreKind.MATERIALS, Economy.StoreKind.GENERAL))
            for (Economy.Store st : RealmService.settlementStores(s, settlement))
                if (st.kind == kind && Stack.contains(Stores.available(st), bill)) return Optional.of(st);
        return Optional.empty();
    }

    /** What a repair needs: the plan's blocks that are no longer standing. */
    static List<Stack> missing(ServerLevel level, Project p, RealmDefinitions.Plan def) {
        List<Stack> out = new ArrayList<>();
        BlockPos origin = BlockPos.of(p.origin);
        for (var stage : def.stages()) for (var b : stage.blocks()) {
            if (b.block().equals("minecraft:air") || !RealmDefinitions.consumesItem(b.block())) continue;
            BlockPos at = origin.offset(b.x(), b.y(), b.z());
            if (dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, at) && !level.getBlockState(at).is(state(b.block()).getBlock()))
                Stack.merge(out, List.of(RealmItems.stackOf(RealmDefinitions.itemFor(b.block()), 1)));
        }
        return out;
    }

    /** Offers a funded supply job for missing materials (once per project), so players can deliver real goods. */
    static void offerSupplyJob(RealmState s, Project p, List<Stack> bill) {
        Economy.Store any = RealmService.settlementStore(s, p.settlement, Economy.StoreKind.GENERAL).orElse(null);
        if (any == null) return;
        List<Stack> short_ = new ArrayList<>();
        List<Stack> have = Stores.available(any);
        for (Stack need : bill) {
            long gap = need.count - Stack.count(have, need);
            if (gap > 0) short_.add(need.withCount(gap));
        }
        if (short_.isEmpty()) return;
        p.store = any.id;
        long reward = Math.max(1, short_.stream().mapToLong(st -> Valuation.value(st, st.count, s.currencyOf(p.realm))).sum() / 2);
        JobService.offer(s, p.realm, p.settlement, JobKind.BUILD, p.id, "project", short_.subList(0, Math.min(3, short_.size())), reward,
                "realm.mcakingdoms.job.title.build", "realm.mcakingdoms.job.detail.build", 6 * RealmState.DAY).ifPresent(j -> p.job = j.id);
    }

    /** Called when a delivery for this project's job is confirmed. */
    static void materialsArrived(RealmState s, Project p) {
        if (p.status == ProjectStatus.BLOCKED && "realm.mcakingdoms.build.wait.materials".equals(p.reason)) { p.status = ProjectStatus.SURVEYED; p.nextStepAt = s.clock; }
    }

    /** Places the next blocks of the current stage, consuming one reserved item per block. */
    static void step(MinecraftServer server, RealmState s, Project p, RealmDefinitions.Plan def, ServerLevel level, Effects fx) {
        // SPEC-12 #5: verify builder is alive and holds the project lease before each step; reassign if not.
        if (ensureLiveBuilder(s, p) == null) {
            block(p, s, "realm.mcakingdoms.build.wait.builder");
            p.status = ProjectStatus.SUPPLIED;
            fx.changed();
            return;
        }
        BlockPos origin = BlockPos.of(p.origin);
        ChunkPos chunk = new ChunkPos(origin);
        level.getChunkSource().addRegionTicket(TICKET, chunk, 1, chunk);
        if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, origin)) { p.nextStepAt = s.clock + 20; return; }
        Economy.Store store = s.stores.get(p.store);
        if (store == null) { block(p, s, "realm.mcakingdoms.build.wait.materials"); fx.changed(); return; }
        int perStep = Math.max(2, p.builders.size() * 4);
        var stage = def.stages().get(p.stage);
        List<Runnable> placements = new ArrayList<>();
        int done = 0;
        while (done < perStep && p.placed < stage.blocks().size()) {
            var b = stage.blocks().get(p.placed);
            BlockPos at = origin.offset(b.x(), b.y(), b.z());
            BlockState target = state(b.block());
            BlockState now = level.getBlockState(at);
            if (now.equals(target)) { p.placed++; continue; }
            if (!replaceable(now)) {
                handlePlotObstruction(server, s, p, def, level, at, now, fx);
                return;
            }
            if (!target.isAir() && RealmDefinitions.consumesItem(b.block())) {
                Stack item = RealmItems.stackOf(RealmDefinitions.itemFor(b.block()), 1);
                var r = store.reservations.get(p.reservation);
                if (r == null || Stack.count(r.goods, item) < 1 || Stack.count(store.contents, item) < 1) { block(p, s, "realm.mcakingdoms.build.wait.materials"); fx.changed(); return; }
                Stores.takeReserved(store, p.reservation, List.of(item));
                Stack.merge(p.consumed, List.of(item));
            }
            placements.add(() -> level.setBlock(at, target, 3));
            p.placed++;
            done++;
        }
        p.blockedRetries = 0;
        p.obstacleDesc = "";
        fx.later(srv -> placements.forEach(Runnable::run));
        if (p.placed >= stage.blocks().size()) {
            p.stage++;
            p.placed = 0;
            if (p.stage >= def.stages().size()) p.status = ProjectStatus.VALIDATING;
        }
        p.nextStepAt = s.clock + def.stepTicks();
        fx.changed();
    }

    /** Computes missing items minus still-reserved items so resuming never reserves a second full bill (SPEC-12 #1). */
    public static List<Stack> subtractBill(List<Stack> needed, List<Stack> reserved) {
        List<Stack> out = new ArrayList<>();
        for (Stack need : needed) {
            long gap = need.count - Stack.count(reserved, need);
            if (gap > 0) out.add(need.withCount(gap));
        }
        return out;
    }

    /** Verifies an assigned builder is still alive and leased to {@code p}; reassigns an available resident if not (SPEC-12 #5). */
    static Person ensureLiveBuilder(RealmState s, Project p) {
        p.builders.removeIf(bid -> {
            Person person = s.people.get(bid);
            return person == null || person.status != PersonStatus.RESIDENT || !p.id.equals(person.lease);
        });
        if (!p.builders.isEmpty()) {
            return s.people.get(p.builders.iterator().next());
        }
        for (Person person : s.people.values()) {
            if (p.settlement.equals(person.settlement) && person.adult && person.status == PersonStatus.RESIDENT
                    && (PopulationService.available(person) || p.id.equals(person.lease))) {
                PopulationService.takeLease(s, person, p.id, "construction");
                p.builders.add(person.id);
                return person;
            }
        }
        return null;
    }

    /** Handles blocked construction cells: auto-relocates after 3 retries if 0 blocks placed, else reports obstacle to officials (SPEC-12 #2). */
    private static void handlePlotObstruction(
            MinecraftServer server, RealmState s, Project p, RealmDefinitions.Plan def,
            ServerLevel level, BlockPos at, BlockState blocking, Effects fx) {
        p.blockedRetries++;
        p.obstaclePos = at.asLong();
        p.obstacleDesc = blocking.getBlock().getName().getString();
        boolean nothingPlacedYet = p.stage == 0 && p.placed == 0 && p.consumed.isEmpty();
        if (p.blockedRetries >= 3 && nothingPlacedYet && p.repairOf == null) {
            var view = McaKingdomsApi.get(server).getSettlement(p.settlement).orElse(null);
            if (view != null) {
                var newPlot = surveyPlot(level, view, def, s, p.id.getLeastSignificantBits() ^ s.clock ^ p.blockedRetries);
                if (newPlot.isPresent()) {
                    relocate(s, p.id, newPlot.get(), level.dimension().location().toString());
                    fx.changed();
                    return;
                }
            }
        }
        block(p, s, "realm.mcakingdoms.build.wait.plot_changed");
        if (p.blockedRetries >= 3 || nothingPlacedYet) {
            s.news(p.realm, "realm.mcakingdoms.news.build_obstructed", Conflict.Visibility.REALM,
                    "build-obs|" + p.id + "|" + p.blockedRetries,
                    RealmText.words(def.function().name()), p.obstacleDesc,
                    at.getX(), at.getY(), at.getZ());
        }
        fx.changed();
    }

    /** Relocates a project keeping already-placed blocks intact and transferring its unused reservation (SPEC-12 #3). */
    public static boolean relocate(RealmState s, UUID projectId, BlockPos newOrigin, String dimension) {
        Project p = projectId == null ? null : s.projects.get(projectId);
        if (p == null || newOrigin == null || p.status == ProjectStatus.COMPLETE || p.status == ProjectStatus.CANCELLED) return false;
        p.origin = newOrigin.asLong();
        if (dimension != null && !dimension.isBlank()) p.dimension = dimension;
        p.stage = 0;
        p.placed = 0;
        p.blockedRetries = 0;
        p.obstacleDesc = "";
        p.obstaclePos = 0L;
        p.reason = "";
        p.status = ProjectStatus.SURVEYED;
        p.nextStepAt = s.clock;
        return true;
    }

    /** Cancels a project, returning unused reserved materials and releasing leased builders cleanly (SPEC-12 #4). */
    public static boolean cancel(RealmState s, UUID projectId) {
        Project p = projectId == null ? null : s.projects.get(projectId);
        if (p == null || p.status == ProjectStatus.COMPLETE || p.status == ProjectStatus.CANCELLED) return false;
        Economy.Store store = p.store == null ? null : s.stores.get(p.store);
        if (store != null && p.reservation != null) {
            Stores.release(store, p.reservation);
        }
        for (UUID b : p.builders) {
            Person person = s.people.get(b);
            if (person != null && p.id.equals(person.lease)) {
                person.lease = null;
                person.leaseKind = "";
            }
        }
        p.builders.clear();
        if (p.job != null) {
            Society.Job job = s.jobs.get(p.job);
            if (job != null && job.status == Society.JobStatus.OPEN) {
                job.status = Society.JobStatus.CANCELLED;
                if (job.rewardStore != null && job.rewardReservation != null) {
                    Economy.Store rs = s.stores.get(job.rewardStore);
                    if (rs != null) Stores.release(rs, job.rewardReservation);
                }
            }
        }
        p.status = ProjectStatus.CANCELLED;
        p.reason = "realm.mcakingdoms.build.cancelled";
        return true;
    }

    /** Completion needs the functional blocks standing; then the facility and its services are registered. */
    static void validate(MinecraftServer server, RealmState s, Project p, RealmDefinitions.Plan def, ServerLevel level, Effects fx) {
        BlockPos origin = BlockPos.of(p.origin);
        List<Long> functional = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (var stage : def.stages()) for (var b : stage.blocks()) {
            if (def.functional().stream().noneMatch(b.block()::startsWith)) continue;
            BlockPos at = origin.offset(b.x(), b.y(), b.z());
            if (!level.getBlockState(at).is(state(b.block()).getBlock())) { block(p, s, "realm.mcakingdoms.build.wait.validation"); p.status = ProjectStatus.SURVEYED; fx.changed(); return; }
            int bracket = b.block().indexOf('[');
            String blockId = bracket < 0 ? b.block() : b.block().substring(0, bracket);
            functional.add(at.asLong());
            ids.add(blockId);
        }
        p.status = ProjectStatus.COMPLETE;
        for (UUID b : p.builders) { Person person = s.people.get(b); if (person != null && p.id.equals(person.lease)) { person.lease = null; person.leaseKind = ""; } }
        Economy.Store store = s.stores.get(p.store);
        if (store != null && p.reservation != null) Stores.release(store, p.reservation);
        level.getChunkSource().removeRegionTicket(TICKET, new ChunkPos(origin), 1, new ChunkPos(origin));
        Facility f = p.repairOf == null ? new Facility() : s.facilities.getOrDefault(p.repairOf, new Facility());
        if (f.id == null) f.id = UUID.randomUUID();
        f.settlement = p.settlement;
        f.project = p.id;
        f.function = def.function();
        f.dimension = p.dimension;
        f.pos = p.origin;
        f.capacity = def.capacity();
        f.damaged = false;
        f.since = s.clock;
        f.plan = p.plan;
        f.functionalBlocks = functional;
        f.functionalIds = ids;
        s.facilities.put(f.id, f);
        register(s, f, def, origin);
        s.record(p.realm, Economy.LedgerKind.CONSTRUCTION, "store:" + p.store, "built", p.consumed, 0, "", p.id, p.plan);
        s.news(p.realm, "realm.mcakingdoms.news.project_complete", Conflict.Visibility.PUBLIC, "done|" + p.id, ResourceLocation.tryParse(p.plan).getPath(),
                Optional.ofNullable(s.realms.get(p.realm)).map(r -> r.name).orElse("?"));
        var life = s.life.get(p.settlement);
        if (life != null) life.services = Math.min(100, life.services + 5);
        fx.changed();
    }

    /** The service a completed facility provides, registered once. */
    static void register(RealmState s, Facility f, RealmDefinitions.Plan def, BlockPos origin) {
        switch (f.function) {
            case GRANARY, ARMORY, MARKET -> {
                Economy.StoreKind kind = f.function == FacilityFunction.GRANARY ? Economy.StoreKind.GRANARY : f.function == FacilityFunction.ARMORY ? Economy.StoreKind.ARMORY : Economy.StoreKind.GENERAL;
                UUID id = RealmState.stableId("facility-store", f.id.toString());
                if (!s.stores.containsKey(id)) {
                    Economy.Store st = new Economy.Store();
                    st.id = id;
                    st.kind = kind;
                    st.ownerKind = Economy.OwnerKind.REALM;
                    st.realm = s.sovereignty.get(f.settlement);
                    st.owner = st.realm;
                    st.settlement = f.settlement;
                    st.dimension = f.dimension;
                    st.pos = origin.asLong();
                    st.slots = Math.max(27, f.capacity);
                    st.name = def.id().getPath();
                    st.anchorPresent = false;
                    st.createdAt = s.clock;
                    s.stores.put(id, st);
                }
            }
            case DETENTION -> {
                for (long pos : f.functionalBlocks) {
                    long standing = BlockPos.of(pos).above().asLong();
                    if (s.cells.values().stream().anyMatch(c -> c.pos == standing && c.dimension.equals(f.dimension))) continue;
                    Justice.Cell c = new Justice.Cell();
                    c.id = UUID.randomUUID();
                    c.realm = s.sovereignty.get(f.settlement);
                    c.settlement = f.settlement;
                    c.dimension = f.dimension;
                    c.pos = standing;
                    c.registeredBy = "construction";
                    c.since = s.clock;
                    c.facility = f.id;
                    s.cells.put(c.id, c);
                }
            }
            case CROSSING -> {
                for (Route r : s.routes.values()) if ((f.settlement.equals(r.from) || f.settlement.equals(r.to)) && !r.crossings.contains(f.id)) r.crossings.add(f.id);
            }
            default -> { }
        }
    }

    /** A loaded facility whose functional blocks are mostly gone is damaged: its service stops until repaired. */
    static void damage(MinecraftServer server, RealmState s, Effects fx) {
        for (Facility f : s.facilities.values()) {
            if (f.damaged || f.functionalBlocks.isEmpty()) continue;
            ServerLevel level = TravelService.level(server, f.dimension);
            if (level == null) continue;
            BlockPos first = BlockPos.of(f.functionalBlocks.get(0));
            if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, first)) continue;
            int missing = 0;
            for (int i = 0; i < f.functionalBlocks.size(); i++) {
                BlockPos at = BlockPos.of(f.functionalBlocks.get(i));
                String id = i < f.functionalIds.size() ? f.functionalIds.get(i) : "";
                String blockKey = String.valueOf(BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()));
                if (!blockKey.equals(id) && !(id.equals("minecraft:water_bucket") && blockKey.equals("minecraft:water"))) missing++;
            }
            if (missing * 3 >= f.functionalBlocks.size()) {
                f.damaged = true;
                var life = s.life.get(f.settlement);
                if (life != null) life.services = Math.max(0, life.services - 10);
                s.news(s.sovereignty.get(f.settlement), "realm.mcakingdoms.news.facility_damaged", Conflict.Visibility.PUBLIC, "dmg|" + f.id + "|" + s.day(), RealmText.words(f.function.name()));
                fx.changed();
            }
        }
    }

    // ---- founding expeditions -----------------------------------------------------------------------------------------

    /**
     * Sends real migrants and supplies from a crowded settlement toward a surveyed site. The migrants travel in custody,
     * the supplies in a caravan; at the site a camp store receives the supplies and a housing project starts there.
     */
    public static Optional<Expedition> expedition(MinecraftServer server, RealmState s, UUID realm, UUID from, BlockPos site, String name, Effects fx) {
        var view = McaKingdomsApi.get(server).getSettlement(from).orElse(null);
        ServerLevel level = view == null ? null : server.getLevel(view.dimension());
        if (level == null) return Optional.empty();
        List<Person> migrants = new ArrayList<>();
        for (Person p : s.people.values()) {
            if (migrants.size() >= 3) break;
            if (from.equals(p.settlement) && p.adult && p.status == PersonStatus.RESIDENT && PopulationService.available(p) && !PopulationService.isOfficial(s, p.id)
                    && level.getEntity(p.id) instanceof net.minecraft.world.entity.Mob) migrants.add(p);
        }
        if (migrants.size() < 2) return Optional.empty();
        List<Stack> supplies = new ArrayList<>();
        var general = RealmService.settlementStore(s, from, Economy.StoreKind.GENERAL).orElse(null);
        var granary = RealmService.settlementStore(s, from, Economy.StoreKind.GRANARY).orElse(null);
        for (var st : List.of(granary, general)) {
            if (st == null) continue;
            for (Stack item : Stores.available(st)) {
                if (Stack.totalSlots(supplies) >= 18) break;
                long n = Math.min(item.count, item.max * 2L);
                if (RealmItems.nutrition(item) > 0 || item.item.endsWith("_planks") || item.item.endsWith("_log") || item.item.endsWith("_bed") || item.item.equals("minecraft:bell")) {
                    Stack take = item.withCount(n);
                    Stores.take(st, List.of(take));
                    Stack.merge(supplies, List.of(take));
                }
            }
        }
        Expedition e = new Expedition();
        e.id = UUID.randomUUID();
        e.realm = realm;
        e.from = from;
        e.dimension = view.dimension().location().toString();
        e.site = site.asLong();
        e.supplies = Stack.copyAll(supplies);
        e.createdAt = s.clock;
        e.name = name;
        e.status = "TRAVELING";
        var camp = new Economy.Store();
        camp.id = RealmState.stableId("camp", e.id.toString());
        camp.kind = Economy.StoreKind.GENERAL;
        camp.ownerKind = Economy.OwnerKind.REALM;
        camp.owner = realm;
        camp.realm = realm;
        camp.dimension = e.dimension;
        camp.pos = site.asLong();
        camp.slots = 54;
        camp.name = name;
        camp.anchorPresent = false;
        s.stores.put(camp.id, camp);
        var caravan = TradeService.caravan(server, s, "EXPEDITION", e.id, realm, realm, from, from, camp.id, supplies);
        caravan.toPos = site.asLong();
        caravan.arriveAt = s.clock + Math.max(2_400, (long) (Math.sqrt(view.anchor().distSqr(site)) / TradeService.SPEED));
        e.caravan = caravan.id;
        for (Person p : migrants) {
            var entity = (net.minecraft.world.entity.Mob) level.getEntity(p.id);
            Travel t = new Travel();
            t.person = p.id;
            t.operation = e.id;
            t.dimension = e.dimension;
            t.destination = site.asLong();
            t.arriveAt = caravan.arriveAt;
            t.reason = "expedition:" + e.id;
            TravelService.journal(s, t, entity);
            fx.later(srv -> TravelService.leave(entity));
            e.migrants.add(p.id);
        }
        s.expeditions.put(e.id, e);
        s.record(realm, Economy.LedgerKind.TRANSFER, "settlement stores", "expedition:" + e.id, supplies, 0, "", e.id, "founding expedition supplies");
        s.news(realm, "realm.mcakingdoms.news.expedition", Conflict.Visibility.PUBLIC, "exp|" + e.id, name, e.migrants.size());
        fx.changed();
        return Optional.of(e);
    }

    /** The supplies reached the site: a housing project starts at the camp; the camp becomes a settlement only when recognized. */
    static void expeditionArrived(MinecraftServer server, RealmState s, Caravan v) {
        Expedition e = s.expeditions.get(v.ref);
        if (e == null) return;
        e.status = "CAMP";
        var housing = RealmDefinitions.active().plans().keySet().stream().filter(id -> id.getPath().contains("house")).findFirst();
        if (housing.isEmpty()) return;
        Project p = new Project();
        p.id = UUID.randomUUID();
        p.realm = e.realm;
        p.settlement = e.from;
        p.plan = housing.get().toString();
        p.dimension = e.dimension;
        p.origin = e.site;
        p.status = ProjectStatus.SURVEYED;
        p.store = RealmState.stableId("camp", e.id.toString());
        p.need = "founding:" + e.id;
        p.createdAt = s.clock;
        s.projects.put(p.id, p);
    }

    /** Camps whose site is now recognized by settlement discovery become settlements of their realm (once). */
    static void foundings(MinecraftServer server, RealmState s, Effects fx) {
        for (Expedition e : s.expeditions.values()) {
            if (!e.status.equals("CAMP")) continue;
            ServerLevel level = TravelService.level(server, e.dimension);
            if (level == null) continue;
            BlockPos site = BlockPos.of(e.site);
            if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, site)) continue;
            var found = McaKingdomsApi.get(server).getSettlementAt(level, site);
            if (found.isEmpty()) {
                fx.later(srv -> McaKingdomsApi.get(srv).discover(level, site, 2));
                continue;
            }
            UUID settlement = found.get().id();
            if (settlement.equals(e.from)) continue;
            e.status = "FOUNDED";
            e.founded = settlement;
            var realm = s.realms.get(e.realm);
            if (realm != null && !s.sovereignty.containsKey(settlement)) {
                realm.settlements.add(settlement);
                s.sovereignty.put(settlement, realm.id);
                var en = new Polity.Enrollment();
                en.settlement = settlement;
                en.version = RealmService.ENROLLMENT_VERSION;
                en.phase = "founded";
                en.operation = e.id;
                en.at = s.clock;
                en.provenance = "expedition:" + e.id;
                s.enrollment.put(settlement, en);
                RealmService.ensureStores(s, found.get(), realm.id);
                var camp = s.stores.get(RealmState.stableId("camp", e.id.toString()));
                var hall = RealmService.settlementStore(s, settlement, Economy.StoreKind.GENERAL).orElse(null);
                if (camp != null && hall != null && Stores.fits(hall, Stores.available(camp))) { Stores.move(camp, hall, Stores.available(camp)); camp.closed = camp.contents.isEmpty(); }
                Life life = new Life();
                life.settlement = settlement;
                life.nextAccounting = s.clock + RealmState.DAY / 4;
                s.life.putIfAbsent(settlement, life);
            }
            for (UUID m : e.migrants) { Person p = s.people.get(m); if (p != null) p.settlement = settlement; }
            s.news(e.realm, "realm.mcakingdoms.news.founded", Conflict.Visibility.PUBLIC, "founded|" + e.id, found.get().displayName());
            fx.changed();
        }
    }
}
