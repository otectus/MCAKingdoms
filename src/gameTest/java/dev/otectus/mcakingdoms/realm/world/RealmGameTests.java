package dev.otectus.mcakingdoms.realm.world;

import com.mojang.authlib.GameProfile;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementCandidate;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.persistence.PlayerEvidence;
import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.RealmStore;
import dev.otectus.mcakingdoms.realm.model.*;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Currency;

/**
 * Living Realms (0.4.0) in the real server: enrollment of same-culture towns as separate realms, save-confirmed custody,
 * production from real inputs and tools on a surveyed site, offline taxation through to seizure of a registered purse,
 * the major-event gate, staged construction from reserved materials, travel custody of a real villager, and the
 * deprivation guard. Each test works on the live realm records, as play does.
 */
@GameTestHolder("mcakingdoms")
@PrefixGameTestTemplate(false)
public class RealmGameTests {
    static void check(boolean condition, String message) { if (!condition) throw new GameTestAssertException(message); }

    static FakePlayer player(GameTestHelper helper, String name) {
        return new FakePlayer(helper.getLevel(), new GameProfile(UUID.randomUUID(), name));
    }

    @SuppressWarnings("unchecked")
    static void online(GameTestHelper helper, boolean listed, FakePlayer... players) {
        try {
            var field = net.minecraft.server.players.PlayerList.class.getDeclaredField("playersByUUID");
            field.setAccessible(true);
            var byId = (Map<UUID, net.minecraft.server.level.ServerPlayer>) field.get(helper.getLevel().getServer().getPlayerList());
            for (var p : players) { if (listed) byId.put(p.getUUID(), p); else byId.remove(p.getUUID()); }
            var list = net.minecraft.server.players.PlayerList.class.getDeclaredField("players");
            list.setAccessible(true);
            var all = (List<net.minecraft.server.level.ServerPlayer>) list.get(helper.getLevel().getServer().getPlayerList());
            for (var p : players) { if (listed) { if (!all.contains(p)) all.add(p); } else all.remove(p); }
        } catch (ReflectiveOperationException unavailable) {
            throw new GameTestAssertException("The test server's player list is unavailable: " + unavailable);
        }
    }

    /** A settlement around the test structure, on a stone floor, enrolled in its own realm. */
    static SettlementView settlement(GameTestHelper helper, String key) {
        for (int x = 0; x <= 8; x++) for (int z = 0; z <= 8; z++) {
            helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE.defaultBlockState());
            for (int y = 2; y <= 7; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
        }
        BlockPos anchor = helper.absolutePos(new BlockPos(4, 2, 4));
        var api = McaKingdomsApi.get(helper.getLevel().getServer());
        var made = api.registerCandidate(helper.getLevel(), SettlementCandidate.structure(helper.getLevel().dimension(), anchor, 8,
                ResourceLocation.parse("mcakingdoms:realm_test"), key + anchor, null));
        return api.setKingdom(made.id(), ResourceLocation.parse("mcakingdoms:madera"));
    }

    static Polity.Realm enrolled(MinecraftServer server, SettlementView v) {
        var store = RealmStore.get(server);
        if (!store.read().enrollment.containsKey(v.id())) store.commit(server, "test-enroll", s -> { RealmService.enrollOne(server, s, v, RealmService.politics(server), false); return null; });
        return RealmService.realmOf(server, v.id()).orElseThrow(() -> new GameTestAssertException("not enrolled"));
    }

    static UUID person(MinecraftServer server, UUID settlement, String profession) {
        UUID id = UUID.randomUUID();
        RealmStore.get(server).commit(server, "test-person", s -> {
            var p = new Society.Person();
            p.id = id; p.settlement = settlement; p.adult = true; p.profession = profession; p.name = "Worker " + id.toString().substring(0, 4); p.known = true;
            s.people.put(id, p);
            return null;
        });
        return id;
    }

    static Economy.Store store(MinecraftServer server, UUID settlement, Economy.StoreKind kind) {
        return RealmService.settlementStore(RealmService.state(server), settlement, kind).orElseThrow(() -> new GameTestAssertException("no " + kind + " store"));
    }

    static void put(MinecraftServer server, UUID store, List<Stack> goods) {
        RealmStore.get(server).commit(server, "test-put", s -> { Stores.put(s.stores.get(store), goods); return null; });
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms")
    public static void sameCultureTownsAreSeparateRealms(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var first = settlement(helper, "realm-a");
        var api = McaKingdomsApi.get(server);
        BlockPos far = first.anchor().offset(120, 0, 0);
        var second = api.setKingdom(api.registerCandidate(helper.getLevel(), SettlementCandidate.structure(helper.getLevel().dimension(), far, 8,
                ResourceLocation.parse("mcakingdoms:realm_test"), "realm-b" + far, null)).id(), ResourceLocation.parse("mcakingdoms:madera"));
        var a = enrolled(server, first);
        var b = enrolled(server, second);
        check(!a.id.equals(b.id), "two independent towns of one culture shared a realm");
        check(a.culture.equals(b.culture), "both towns keep their culture");
        check(a.origin == Polity.Origin.NATIVE && b.origin == Polity.Origin.NATIVE, "towns without a government must be independent realms");
        check(RealmService.treasury(RealmService.state(server), a.id).isPresent() && RealmService.treasury(RealmService.state(server), b.id).isPresent(), "each realm keeps its own treasury");
        int before = RealmService.state(server).realms.size();
        RealmStore.get(server).commit(server, "test-reenroll", s -> { RealmService.enrollOne(server, s, first, RealmService.politics(server), false); return null; });
        check(RealmService.state(server).realms.size() == before, "enrolling a settlement twice created another realm");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms")
    public static void depositsCountOnlyOnceThePlayerIsSaved(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "realm-custody");
        enrolled(server, v);
        var general = store(server, v.id(), Economy.StoreKind.GENERAL);
        var donor = player(helper, "RealmDonor");
        donor.getInventory().add(new ItemStack(Items.WHEAT, 10));
        UUID op = CustodyService.deposit(donor, general.id, List.of(Stack.of("minecraft:wheat", 10)), "DONATION", null);
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:wheat") == 0, "an unconfirmed deposit counted as stock");
        check(donor.getInventory().countItem(Items.WHEAT) == 0, "the wheat left the inventory in the same tick");
        check(PlayerEvidence.marker(donor, op).isPresent(), "the deposit has no marker in the player's data");
        CustodyService.settle(donor, true);
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:wheat") == 10, "a saved deposit did not join the stock");
        CustodyService.settle(donor, true);
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:wheat") == 10, "a deposit was settled twice");
        // A withdrawal whose save never happened returns to custody at login.
        var keeper = player(helper, "RealmKeeper");
        UUID out = CustodyService.withdraw(keeper, general.id, List.of(Stack.of("minecraft:wheat", 4)), "STOCK", null);
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:wheat") == 6, "the withdrawal did not leave custody");
        PlayerEvidence.clear(keeper, out); // the copy loaded at login does not hold the change
        CustodyService.settle(keeper, false);
        check(Stack.countItem(store(server, v.id(), Economy.StoreKind.GENERAL).contents, "minecraft:wheat") == 10, "a lost withdrawal did not return to custody");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms")
    public static void productionUsesRealInputsToolsAndSites(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "realm-farm");
        var realm = enrolled(server, v);
        List<Long> plots = new ArrayList<>();
        for (int x = 1; x <= 4; x++) {
            helper.setBlock(new BlockPos(x, 1, 1), Blocks.FARMLAND.defaultBlockState());
            helper.setBlock(new BlockPos(x, 2, 1), ((CropBlock) Blocks.WHEAT).getStateForAge(7));
            plots.add(helper.absolutePos(new BlockPos(x, 2, 1)).asLong());
        }
        UUID farmer = person(server, v.id(), "minecraft:farmer");
        var granary = store(server, v.id(), Economy.StoreKind.GRANARY);
        put(server, granary.id, List.of(Stack.of("minecraft:wheat_seeds", 8), new Stack("minecraft:iron_hoe", "", 1, 1, 250)));
        var chain = RealmDefinitions.active().chains().get(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "wheat_fields"));
        check(chain != null, "the shipped wheat chain is loaded");
        RealmStore.get(server).commit(server, "test-site", s -> {
            var site = new Society.Site();
            site.id = UUID.randomUUID(); site.settlement = v.id(); site.kind = Society.SiteKind.FARM; site.dimension = helper.getLevel().dimension().location().toString();
            site.capacity = 4; site.remaining = 4; site.positions = new ArrayList<>(plots); site.block = "minecraft:wheat"; site.lastSurvey = s.clock;
            s.sites.put(site.id, site);
            // Authorize the synthetic empty-template farm plot as an official worksite under HarvestGuard (SPEC-01).
            var area = new Society.WorkArea();
            area.id = UUID.randomUUID(); area.realm = realm.id; area.settlement = v.id(); area.kind = Society.SiteKind.FARM;
            area.dimension = site.dimension; area.center = plots.get(0); area.radius = 8; area.since = s.clock;
            s.workAreas.put(area.id, area);
            return null;
        });
        Effects fx = RealmStore.get(server).commit(server, "test-cycle", s -> {
            var order = new Society.WorkOrder();
            order.id = UUID.randomUUID(); order.settlement = v.id(); order.realm = realm.id; order.chain = chain.id().toString(); order.cyclesWanted = 1; order.nextCycleAt = s.clock;
            s.orders.put(order.id, order);
            Effects effects = new Effects();
            String waiting = ProductionService.cycle(server, s, order, chain, effects);
            if (waiting != null) throw new GameTestAssertException("the cycle waited: " + waiting);
            return effects;
        });
        fx.run(server);
        var after = store(server, v.id(), Economy.StoreKind.GRANARY);
        check(Stack.countItem(after.contents, "minecraft:wheat") + Stack.countItem(RealmService.treasury(RealmService.state(server), realm.id).orElseThrow().contents, "minecraft:wheat") == 8,
                "the harvest must be eight wheat in total (granary plus any levy)");
        check(Stack.countItem(after.contents, "minecraft:wheat_seeds") == 8 - 4 + 5, "seed was not consumed and returned as declared");
        var hoe = after.contents.stream().filter(st -> st.item.equals("minecraft:iron_hoe")).findFirst().orElseThrow(() -> new GameTestAssertException("the hoe vanished"));
        var realHoe = RealmItems.stacks(hoe);
        check(Valuation.damage(hoe.nbt) == 4 && !realHoe.isEmpty() && realHoe.get(0).getDamageValue() == 4,
                "the hoe did not wear onto the materialized ItemStack: " + hoe.nbt);
        check(RealmService.state(server).people.get(farmer).skills.getOrDefault("food", 0) == 1, "verified work did not train the worker");
        check(helper.getLevel().getBlockState(BlockPos.of(plots.get(0))).getBlock() instanceof CropBlock crop
                && !crop.isMaxAge(helper.getLevel().getBlockState(BlockPos.of(plots.get(0)))), "the loaded field was not harvested and replanted");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "realms")
    public static void offlineTaxesAccrueAndSeizeOnlyARegisteredPurse(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "realm-tax");
        var realm = enrolled(server, v);
        UUID absent = UUID.randomUUID();
        UUID collector = person(server, v.id(), "minecraft:none");
        UUID purse = UUID.randomUUID();
        var treasury = RealmService.treasury(RealmService.state(server), realm.id).orElseThrow();
        Currency emeralds = RealmService.state(server).currencyOf(realm.id);
        long start = emeralds.value(treasury.contents);
        UUID taxpayer = RealmStore.get(server).commit(server, "test-taxpayer", s -> {
            var r = s.realms.get(realm.id);
            r.court.ruler = new Polity.PersonRef(collector, false, "Collector");
            var p = new Economy.Store();
            p.id = purse; p.kind = Economy.StoreKind.PURSE; p.ownerKind = Economy.OwnerKind.PLAYER; p.owner = absent; p.realm = realm.id; p.slots = 27; p.anchorPresent = false;
            Stores.put(p, List.of(Stack.of("minecraft:emerald", 30)));
            s.stores.put(p.id, p);
            var t = Fiscal.register(s, realm.id, v.id(), FiscalModel.TaxpayerKind.RESIDENT, absent, "Absentee", null, "", s.clock);
            t.assets.add(purse);
            return t.id;
        });
        var o = Fiscal.inForce(RealmService.state(server), realm.id, RealmService.state(server).clock).orElseThrow();
        // The player never logs in: eight personal periods pass on the simulation clock.
        RealmStore.get(server).commit(server, "test-time", s -> { s.clock += 8 * o.personalPeriod; return null; });
        for (int pass = 0; pass < 40; pass++) {
            Effects fx = RealmStore.get(server).pass(server, s -> {
                Effects effects = new Effects();
                for (var t : s.taxpayers.values()) if (t.id.equals(taxpayer)) Fiscal.issueFixedDues(s, t, 4);
                for (var c : new ArrayList<>(s.cases.values())) if (taxpayer.equals(c.taxpayer)) FiscalService.review(server, s, c, effects);
                effects.changed();
                return effects;
            });
            fx.run(server);
        }
        RealmState s = RealmService.state(server);
        long bills = s.assessments.values().stream().filter(a -> taxpayer.equals(a.taxpayer)).count();
        check(bills == 9, "periods 0..8 must each be billed once while offline, got " + bills);
        var purseAfter = s.stores.get(purse);
        long seized = 30 - emeralds.value(purseAfter.contents);
        long collected = emeralds.value(RealmService.treasury(s, realm.id).orElseThrow().contents) - start;
        check(seized > 0, "the registered purse was not seized at the seizure stage");
        check(seized == collected, "money was not conserved between the purse and the treasury: " + seized + " vs " + collected);
        check(s.notices.values().stream().anyMatch(n -> absent.equals(n.player) && n.key.endsWith("seizure_warrant")), "no seizure notice was served to the offline player");
        check(s.notices.values().stream().noneMatch(n -> absent.equals(n.player) && n.delivered), "a notice claims delivery to a player who never logged in");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms")
    public static void majorEventsWaitForAnAffiliatedPlayerAndThenContinue(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "realm-gate");
        var realm = enrolled(server, v);
        UUID event = RealmStore.get(server).commit(server, "test-event", s -> EventGate.prepare(s, Conflict.EventClass.SIEGE, null, List.of(realm.id), "siege:test",
                v.dimension().location().toString(), v.anchor(), 48, List.of("casualties"), "occupy", UUID.randomUUID(), "test").id);
        var stranger = player(helper, "RealmStranger");
        stranger.moveTo(v.anchor().getX(), v.anchor().getY(), v.anchor().getZ());
        online(helper, true, stranger);
        try {
            RealmStore.get(server).pass(server, s -> { Effects fx = new Effects(); EventGate.pass(server, s, fx); return fx; });
            check(RealmService.state(server).events.get(event).status == Conflict.EventStatus.WAITING, "an unaffiliated bystander admitted a major event");
            McaKingdomsApi.get(server).setResidence(stranger, v.id());
            RealmStore.get(server).pass(server, s -> { Effects fx = new Effects(); EventGate.pass(server, s, fx); return fx; }).run(server);
            var e = RealmService.state(server).events.get(event);
            check(e.status == Conflict.EventStatus.ADMITTED && e.admission != null && "RESIDENCE".equals(e.admission.affiliation), "a nearby resident did not admit the event");
        } finally {
            online(helper, false, stranger);
        }
        RealmStore.get(server).pass(server, s -> { Effects fx = new Effects(); EventGate.pass(server, s, fx); return fx; });
        check(RealmService.state(server).events.get(event).status == Conflict.EventStatus.ADMITTED, "an admitted event stopped when its witness left");
        RealmStore.get(server).commit(server, "test-close", s -> { EventGate.resolve(s, s.events.get(event), "realm.mcakingdoms.event.outcome.withdrawal", new Effects()); return null; });
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 1200, batch = "realms")
    public static void aCottageIsBuiltFromReservedMaterials(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "realm-build");
        var realm = enrolled(server, v);
        person(server, v.id(), "minecraft:mason");
        var plan = RealmDefinitions.active().plans().get(ResourceLocation.fromNamespaceAndPath("mcakingdoms", "cottage"));
        check(plan != null, "the shipped cottage plan is loaded");
        var general = store(server, v.id(), Economy.StoreKind.GENERAL);
        put(server, general.id, plan.bill());
        BlockPos origin = helper.absolutePos(new BlockPos(2, 2, 2));
        UUID project = RealmStore.get(server).commit(server, "test-project", s -> {
            var p = ConstructionService.propose(s, realm.id, v.id(), plan.id(), "test", null);
            p.origin = origin.asLong();
            p.dimension = v.dimension().location().toString();
            p.status = Society.ProjectStatus.SURVEYED;
            return p.id;
        });
        helper.onEachTick(() -> {
            var p = RealmService.state(server).projects.get(project);
            if (p.status == Society.ProjectStatus.COMPLETE) return;
            RealmStore.get(server).pass(server, s -> { Effects fx = new Effects(); s.projects.get(project).nextStepAt = 0; ConstructionService.pass(server, s, fx); return fx; }).run(server);
        });
        helper.succeedWhen(() -> {
            var s = RealmService.state(server);
            var p = s.projects.get(project);
            check(p.status == Society.ProjectStatus.COMPLETE, "the cottage is still " + p.status + " " + p.reason);
            check(helper.getLevel().getBlockState(origin.offset(1, 1, 1)).is(Blocks.RED_BED), "the bed was not placed");
            check(s.facilities.values().stream().anyMatch(f -> project.equals(f.project) && f.function == Society.FacilityFunction.HOUSING), "no housing facility was registered");
            var left = store(server, v.id(), Economy.StoreKind.GENERAL);
            check(Stack.countItem(left.contents, "minecraft:red_bed") == 0, "beds were not consumed (or were charged twice)");
            check(left.reservations.isEmpty(), "the project's reservation was not released");
        });
    }

    @SuppressWarnings("unchecked")
    static EntityType<? extends Villager> residentVillagerType() {
        if (net.neoforged.fml.ModList.get().isLoaded("mca")) {
            var mca = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                    .getOptional(ResourceLocation.fromNamespaceAndPath("mca", "male_villager")).orElse(null);
            if (mca != null) return (EntityType<? extends Villager>) mca;
        }
        return EntityType.VILLAGER;
    }

    @GameTest(template = "empty", timeoutTicks = 400, batch = "realms")
    public static void aTravellerArrivesAsTheSamePerson(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "realm-travel");
        enrolled(server, v);
        var villagerType = residentVillagerType();
        Villager villager = helper.spawn(villagerType, new BlockPos(1, 2, 1));
        villager.setCustomName(net.minecraft.network.chat.Component.literal("Wanderer"));
        UUID id = villager.getUUID();
        RealmStore.get(server).commit(server, "test-travel", s -> {
            var p = new Society.Person();
            p.id = id; p.settlement = v.id(); p.adult = true; p.name = "Wanderer"; p.lastDimension = helper.getLevel().dimension().location().toString();
            p.lastPos = villager.blockPosition().asLong();
            s.people.put(id, p);
            var t = new Society.Travel();
            t.person = id; t.operation = UUID.randomUUID(); t.dimension = p.lastDimension; t.destination = helper.absolutePos(new BlockPos(6, 2, 6)).asLong();
            t.arriveAt = s.clock + 40; t.reason = "resettle:" + v.id();
            TravelService.journal(s, t, villager);
            TravelService.confirmAfterSave(s);
            return null;
        });
        TravelService.leave(villager);
        helper.runAfterDelay(60, () -> RealmStore.get(server).pass(server, s -> { Effects fx = new Effects(); if (TravelService.tick(server, s)) fx.changed(); return fx; }));
        helper.succeedWhen(() -> {
            var back = helper.getLevel().getEntity(id);
            check(back instanceof Villager, "the traveller has not arrived");
            check("Wanderer".equals(back.getCustomName() == null ? "" : back.getCustomName().getString()), "a different person arrived");
            check(helper.getLevel().getEntities(villagerType, x -> x.getUUID().equals(id)).size() == 1, "two bodies of one person exist");
            check(RealmService.state(server).people.get(id).status == Society.PersonStatus.RESIDENT, "the traveller is not resident again");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100, batch = "realms")
    public static void deprivationNeverKillsAManagedPerson(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var v = settlement(helper, "realm-starve");
        enrolled(server, v);
        Villager villager = helper.spawn(EntityType.VILLAGER, new BlockPos(2, 2, 2));
        UUID id = villager.getUUID();
        RealmStore.get(server).commit(server, "test-starve", s -> {
            var p = new Society.Person();
            p.id = id; p.settlement = v.id(); p.adult = true;
            s.people.put(id, p);
            return null;
        });
        float health = villager.getHealth();
        villager.hurt(helper.getLevel().damageSources().starve(), 100F);
        check(villager.isAlive() && villager.getHealth() == health, "starvation harmed a managed person");
        villager.invulnerableTime = 0;
        villager.hurt(helper.getLevel().damageSources().generic(), 2F);
        check(villager.getHealth() < health, "ordinary damage was wrongly cancelled");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "realms")
    public static void splitTownsHaveIndependentTreasuriesAndPaymentHoldPausesEnforcement(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var api = McaKingdomsApi.get(server);
        var a = settlement(helper, "realm-split-a");
        BlockPos anchorB = helper.absolutePos(new BlockPos(128, 2, 4));
        var madeB = api.registerCandidate(helper.getLevel(), SettlementCandidate.structure(helper.getLevel().dimension(), anchorB, 8,
                ResourceLocation.fromNamespaceAndPath("mcakingdoms", "realm_test"), "realm-split-b" + anchorB, null));
        var b = api.setKingdom(madeB.id(), ResourceLocation.fromNamespaceAndPath("mcakingdoms", "madera"));

        var realmA = enrolled(server, a);
        var realmB = enrolled(server, b);
        check(!realmA.id.equals(realmB.id), "Split same-culture towns must enroll as independent realms");

        UUID taxpayer = RealmStore.get(server).commit(server, "test-split-treasury", s -> {
            var resA = TreasuryResolver.inspect(s, realmA.id);
            var resB = TreasuryResolver.inspect(s, realmB.id);
            check(resA.validStore().isPresent() && resB.validStore().isPresent(), "Both realms must have valid treasuries");
            check(!resA.validStore().get().id.equals(resB.validStore().get().id), "Split towns must not share one treasury store");
            check(a.id().equals(resA.hostSettlement()) && b.id().equals(resB.hostSettlement()), "Treasury host settlement mismatch");
            long beforeA = s.currencyOf(realmA.id).value(resA.validStore().get().contents);
            Stores.put(resB.validStore().get(), List.of(Stack.of("minecraft:emerald", 5)));
            long afterA = s.currencyOf(realmA.id).value(resA.validStore().get().contents);
            check(beforeA == afterA, "Depositing to B changed A's treasury balance");

            var t = Fiscal.register(s, realmB.id, b.id(), FiscalModel.TaxpayerKind.RESIDENT, UUID.randomUUID(), "HoldTester", null, "", s.clock);
            Fiscal.issueFixedDues(s, t, 4);
            resB.validStore().get().closed = true;
            return t.id;
        });

        var o = Fiscal.inForce(RealmService.state(server), realmB.id, RealmService.state(server).clock).orElseThrow();
        RealmStore.get(server).commit(server, "test-hold-advance", s -> { s.clock += 3 * o.personalPeriod; return null; });
        Effects fx = RealmStore.get(server).pass(server, s -> {
            Effects effects = new Effects();
            var t = s.taxpayers.get(taxpayer);
            FiscalHoldService.syncHold(s, t, effects);
            for (var c : new ArrayList<>(s.cases.values())) {
                if (taxpayer.equals(c.taxpayer)) FiscalService.review(server, s, c, effects);
            }
            return effects;
        });
        fx.run(server);

        RealmState s = RealmService.state(server);
        check(FiscalHoldService.isHeld(s, taxpayer), "Closed/missing treasury must place taxpayer under a payment hold");
        var tp = s.taxpayers.get(taxpayer);
        check(s.assessments.values().stream().filter(ax -> taxpayer.equals(ax.taxpayer)).allMatch(ax -> ax.fines == 0),
                "Payment hold must not accrue additional fines while blocked");
        check(s.warrants.values().stream().noneMatch(w -> tp.player.equals(w.subject)),
                "Payment hold must not issue arrest warrants while blocked");
        helper.succeed();
    }
}
