package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.compat.crime.FiscalEnforcementBridge;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static dev.otectus.mcakingdoms.realm.world.RealmGameTests.*;

/**
 * The Living Realms companion contracts in the real server, with provider ports standing in for the mods themselves:
 * Villager Workers custody (collected output enters the store only once a save confirms it, cycles are credited once,
 * unconfirmed transfers are reconciled at start), Townstead relief reconciliation, MCA: Crime receipt mirroring (one
 * custody record per person, an escape restores the warrant, native guards never act on a Crime warrant), conversation
 * commitments read from the records, and Recruits units counted as casualties and released on disbanding.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class CompanionContractGameTests {

    /** A Villager Workers stand-in: one loaded worker and one storage area whose only container is a real chest. */
    record Port(UUID worker, UUID area, BlockPos chest) implements WorkerPort {
        @Override public String provider() { return "test"; }
        @Override public Optional<Worker> worker(ServerLevel level, UUID id) {
            return id.equals(worker) ? Optional.of(new Worker(worker, null, "workers:test", AreaKind.WORKSHOP, area, chest, true)) : Optional.empty();
        }
        @Override public Optional<Area> area(ServerLevel level, UUID id) {
            return id.equals(area) ? Optional.of(new Area(area, null, "", AreaKind.WORKSHOP, chest, chest, chest)) : Optional.empty();
        }
        @Override public List<Area> areasNear(ServerLevel level, BlockPos pos, int radius) { return List.of(); }
        @Override public List<Worker> workersNear(ServerLevel level, BlockPos pos, int radius) { return List.of(); }
        @Override public boolean assign(ServerLevel level, UUID worker, UUID area) { return true; }
        @Override public Optional<UUID> addCraftOrder(ServerLevel level, UUID area, ResourceLocation output, String sourceKey) { return Optional.empty(); }
        @Override public boolean removeCraftOrder(ServerLevel level, UUID area, UUID order) { return true; }
        @Override public List<BlockPos> containers(ServerLevel level, UUID area) { return List.of(chest); }
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "companions")
    public static void workerOutputIsCountedOnlyOnceItsSaveConfirmsIt(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "companion-workers");
        var realm = enrolled(server, v);
        BlockPos chest = helper.absolutePos(new BlockPos(2, 2, 2));
        helper.getLevel().setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
        Container box = WorldContainers.at(helper.getLevel(), chest);
        check(box != null, "the test chest is not a container");
        box.setItem(0, new ItemStack(Items.OAK_PLANKS, 16));
        var general = store(server, v.id(), Economy.StoreKind.GENERAL);
        put(server, general.id, List.of(Stack.of("minecraft:oak_log", 10)));
        Port port = new Port(UUID.randomUUID(), UUID.randomUUID(), chest);
        WorkerJobs.installForTests(port);
        try {
            UUID jobId = UUID.randomUUID();
            String dim = helper.getLevel().dimension().location().toString();
            RealmStore.get(server).commit(server, "test-worker-job", s -> {
                var j = new Companions.WorkerJob();
                j.id = jobId; j.realm = realm.id; j.settlement = v.id(); j.chain = "mcakingdoms:sawpit"; j.worker = port.worker();
                j.workArea = port.area(); j.custodyArea = port.area(); j.dimension = dim; j.anchor = chest.asLong();
                j.createdAt = s.clock; j.lastSeen = s.clock; j.cyclesWanted = 2;
                var o = new Society.WorkOrder();
                o.id = UUID.randomUUID(); o.settlement = v.id(); o.realm = realm.id; o.chain = j.chain; o.cyclesWanted = 2; o.executorJob = jobId;
                s.orders.put(o.id, o);
                j.order = o.id;
                s.workerJobs.put(jobId, j);
                return null;
            });
            Effects fx = RealmStore.get(server).pass(server, s -> { Effects e = new Effects(); WorkerJobs.pass(server, s, e); return e; });
            fx.run(server);
            var state = RealmService.state(server);
            var chain = RealmDefinitions.active().chains().get(ResourceLocation.parse("mcakingdoms:sawpit"));
            UUID output = WorkerJobs.outputStore(state, state.workerJobs.get(jobId), chain).orElseThrow().id;
            check(box.countItem(Items.OAK_PLANKS) == 0, "the output was not taken from the chest");
            check(Stack.countItem(state.stores.get(output).contents, "minecraft:oak_planks") == 0, "unconfirmed output counted as stock");
            check(box.countItem(Items.OAK_LOG) == 4, "the chest was not stocked with two cycles of inputs (found " + box.countItem(Items.OAK_LOG) + ")");
            check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:oak_log") == 6, "the supplied inputs did not leave the store");
            check(state.custodyTransfers.values().stream().allMatch(t -> t.state == Companions.TransferState.PENDING), "transfers settled before a save");
            RealmStore.get(server).commit(server, "test-confirm", s -> { WorkerJobs.confirm(s, dim); return null; });
            var after = RealmService.state(server);
            StringBuilder why = new StringBuilder();
            for (var t : after.custodyTransfers.values()) why.append(t.direction).append(' ').append(t.state).append(' ').append(t.goods).append(" store=")
                    .append(after.stores.get(t.store) == null ? "?" : after.stores.get(t.store).kind).append(" detail=").append(t.detail).append("; ");
            // The published production levy takes its share of confirmed output into the treasury, as for native work.
            long planks = Stack.countItem(after.stores.get(output).contents, "minecraft:oak_planks")
                    + RealmService.treasury(after, realm.id).map(t -> Stack.countItem(t.contents, "minecraft:oak_planks")).orElse(0L);
            check(planks == 16, "confirmed output did not enter the realm's stores (" + planks + "): " + why);
            var job = RealmService.state(server).workerJobs.get(jobId);
            check(job.cyclesCredited == 2 && job.state == Companions.JobState.COMPLETED, "16 planks are two sawpit cycles; got " + job.cyclesCredited + " " + job.state);
            RealmStore.get(server).commit(server, "test-confirm-again", s -> { WorkerJobs.confirm(s, dim); return null; });
            var again = RealmService.state(server);
            long twice = Stack.countItem(again.stores.get(output).contents, "minecraft:oak_planks")
                    + RealmService.treasury(again, realm.id).map(t -> Stack.countItem(t.contents, "minecraft:oak_planks")).orElse(0L);
            check(twice == 16, "a transfer was confirmed twice (" + twice + ")");
            // An IN transfer still pending at start never reached the world: its goods go back to the store.
            RealmStore.get(server).commit(server, "test-pending-in", s -> {
                var t = new Companions.CustodyTransfer();
                t.id = UUID.randomUUID(); t.job = jobId; t.direction = "IN"; t.store = general.id; t.dimension = dim; t.goods = List.of(Stack.of("minecraft:oak_log", 3));
                Stores.take(s.stores.get(general.id), t.goods);
                s.custodyTransfers.put(t.id, t);
                return null;
            });
            RealmStore.get(server).commit(server, "test-reconcile", s -> { WorkerJobs.reconcileAtStart(s); return null; });
            check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:oak_log") == 6, "a pending IN transfer was not refunded at start");
        } finally {
            WorkerJobs.installForTests(null);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "companions")
    public static void townsteadReliefPendingAtStartIsRefunded(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "companion-relief");
        var realm = enrolled(server, v);
        var general = store(server, v.id(), Economy.StoreKind.GENERAL);
        put(server, general.id, List.of(Stack.of("minecraft:bread", 5)));
        RealmStore.get(server).commit(server, "test-relief", s -> {
            var r = new Companions.ReliefServe();
            r.key = "test|relief"; r.settlement = v.id(); r.realm = realm.id; r.person = UUID.randomUUID(); r.store = general.id;
            r.goods = List.of(Stack.of("minecraft:bread", 3)); r.restore = 30; r.at = s.clock;
            Stores.take(s.stores.get(general.id), r.goods);
            s.relief.put(r.key, r);
            return null;
        });
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:bread") == 2, "the serving did not leave the store");
        RealmStore.get(server).commit(server, "test-relief-reconcile", s -> { TownsteadCooperation.reconcileAtStart(s); return null; });
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:bread") == 5, "a serving Townstead never applied was not refunded");
        check(RealmService.state(server).relief.get("test|relief").state == Companions.ServeState.REFUNDED, "the serving is not recorded as refunded");
        RealmStore.get(server).commit(server, "test-relief-reconcile-again", s -> { TownsteadCooperation.reconcileAtStart(s); return null; });
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:bread") == 5, "a serving was refunded twice");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "companions")
    public static void crimeReceiptsMirrorOneCustodyAndAnEscapeRestoresTheWarrant(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "companion-crime");
        var realm = enrolled(server, v);
        UUID debtor = UUID.randomUUID(), warrantId = UUID.randomUUID(), op = UUID.randomUUID();
        RealmStore.get(server).commit(server, "test-warrant", s -> {
            var w = new Justice.Warrant();
            w.id = warrantId; w.realm = realm.id; w.subject = debtor; w.subjectName = "Debtor"; w.kind = Justice.WarrantKind.ARREST;
            w.issuedAt = s.clock; w.expiresAt = s.clock + 10 * RealmState.DAY; w.provider = CrimeEnforcement.PROVIDER;
            s.warrants.put(w.id, w);
            return null;
        });
        check(JusticeService.arrestWarrant(RealmService.state(server), debtor, realm.id).isEmpty(), "Kingdoms' own guards would act on a warrant MCA: Crime executes");
        var started = new FiscalEnforcementBridge.Receipt(1, "CUSTODY_STARTED", warrantId, op, UUID.randomUUID(), debtor, "minecraft:overworld/1", 0,
                "sentence=" + UUID.randomUUID() + ";seizure=true");
        RealmStore.get(server).commit(server, "test-receipt", s -> { CrimeEnforcement.apply(server, s, started); CrimeEnforcement.apply(server, s, started); return null; });
        var state = RealmService.state(server);
        long held = state.custody.values().stream().filter(k -> debtor.equals(k.person) && RealmService.active(k)).count();
        check(held == 1, "custody was mirrored " + held + " times");
        check(state.warrants.get(warrantId).status == Justice.WarrantStatus.EXECUTED, "the warrant is not executed while Crime holds the debtor");
        var interrupted = new FiscalEnforcementBridge.Receipt(2, "CUSTODY_INTERRUPTED", warrantId, op, null, debtor, "minecraft:overworld/1", 0, "escaped");
        RealmStore.get(server).commit(server, "test-receipt-escape", s -> { CrimeEnforcement.apply(server, s, interrupted); return null; });
        state = RealmService.state(server);
        check(state.custody.values().stream().noneMatch(k -> debtor.equals(k.person) && RealmService.active(k)), "an escape left the debtor held");
        check(state.warrants.get(warrantId).status == Justice.WarrantStatus.ACTIVE, "an escape did not restore the warrant");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "companions")
    public static void conversationCommitmentsAreReadFromTheRecords(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "companion-conversation");
        var realm = enrolled(server, v);
        UUID petition = UUID.randomUUID(), job = UUID.randomUUID();
        RealmStore.get(server).commit(server, "test-commitments", s -> {
            var p = new Conflict.Petition();
            p.id = petition; p.realm = realm.id; p.player = UUID.randomUUID(); p.kind = Conflict.PetitionKind.RELIEF; p.filedAt = s.clock;
            s.petitions.put(p.id, p);
            var j = new Society.Job();
            j.id = job; j.realm = realm.id; j.settlement = v.id(); j.kind = Society.JobKind.DELIVER; j.status = Society.JobStatus.ACCEPTED; j.expires = s.clock + RealmState.DAY;
            s.jobs.put(j.id, j);
            return null;
        });
        check(RealmConversations.commitment(server, "petition:" + petition).equals("PENDING"), "an undecided petition is the court's open promise");
        check(RealmConversations.commitment(server, "job:" + job).equals("PENDING"), "an accepted job is the player's open promise");
        RealmStore.get(server).commit(server, "test-commitments-settle", s -> {
            s.petitions.get(petition).status = Conflict.PetitionStatus.REFUSED;
            s.jobs.get(job).status = Society.JobStatus.EXPIRED;
            return null;
        });
        check(RealmConversations.commitment(server, "petition:" + petition).equals("KEPT"), "a decided petition keeps the court's promise, whatever the decision");
        check(RealmConversations.commitment(server, "job:" + job).equals("BROKEN"), "an expired job breaks the player's promise");
        check(RealmConversations.commitment(server, "job:not-a-uuid").equals("UNKNOWN"), "a malformed reference is not judged");
        check(QuestContracts.rewardState(RealmService.state(server).jobs.get(job)).equals("failed"), "an expired job's reward line must read failed");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "companions")
    public static void lentRecruitsAreCasualtiesAndGoHomeOnDisbanding(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "companion-recruits");
        var realm = enrolled(server, v);
        UUID unit = UUID.randomUUID(), owner = UUID.randomUUID(), armyId = UUID.randomUUID();
        RealmStore.get(server).commit(server, "test-army", s -> {
            var a = new Conflict.Army();
            a.id = armyId; a.realm = realm.id; a.home = v.id(); a.createdAt = s.clock; a.status = Conflict.ArmyStatus.READY;
            a.units.put(unit, "recruits|" + owner);
            a.units.put(UUID.randomUUID(), "recruits|" + owner);
            s.armies.put(a.id, a);
            return null;
        });
        check(WarService.arrived(RealmService.state(server), RealmService.state(server).armies.get(armyId)), "an army of lent units alone never counts as arrived");
        RealmStore.get(server).commit(server, "test-unit-death", s -> { WarService.death(s, unit); WarService.death(s, unit); return null; });
        var army = RealmService.state(server).armies.get(armyId);
        check(army.casualties == 1 && !army.units.containsKey(unit), "a lent unit's death was not one casualty (" + army.casualties + ")");
        RealmStore.get(server).commit(server, "test-disband", s -> { WarService.disband(s, s.armies.get(armyId)); return null; });
        check(RealmService.state(server).armies.get(armyId).units.isEmpty(), "disbanding kept lent units");
        helper.succeed();
    }
}
