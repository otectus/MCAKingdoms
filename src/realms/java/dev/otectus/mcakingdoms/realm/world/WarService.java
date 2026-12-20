package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Realm armies (handoff 14). An army is a roster of real residents who keep their identity; they are equipped from the
 * realm's real armoury (no conjured gear), march in travel custody for real time, and fight with their own native AI once
 * a battle is admitted by the gate. Casualties are real deaths observed from the game; equipment drops as it would; the
 * frozen consequence (occupation, an imposed charter or a bounded raid) applies once when the battle is won. Shortages
 * of food, weapons or soldiers are explained as readiness blockers. Demobilization returns surviving gear and restores
 * each soldier's former trade.
 *
 * <p>Recruits' own soldiers stay under the 0.3.x integration; this executor never commands a Recruits unit, so the two
 * never own the same combatant.
 */
public final class WarService {
    private WarService() {
    }

    static final ResourceLocation MCA_GUARD = ResourceLocation.fromNamespaceAndPath("mca", "guard");

    /** Readiness blockers, as translation keys, in the order a ruler should address them. */
    public static List<String> blockers(RealmState s, Army a) {
        List<String> out = new ArrayList<>();
        if (a.roster.isEmpty()) out.add("realm.mcakingdoms.army.block.soldiers");
        var armory = armory(s, a.home);
        long weapons = armory.map(st -> Stores.available(st).stream().filter(WarService::weapon).mapToLong(x -> x.count).sum()).orElse(0L);
        long issued = a.issued.size();
        if (weapons + issued < a.roster.size()) out.add("realm.mcakingdoms.army.block.weapons");
        if (PopulationService.foodDays(s, a.home) < 2) out.add("realm.mcakingdoms.army.block.food");
        if (a.commander == null) out.add("realm.mcakingdoms.army.block.commander");
        if (a.morale < 30) out.add("realm.mcakingdoms.army.block.morale");
        return out;
    }

    static boolean weapon(Stack st) {
        return st.item.endsWith("_sword") || st.item.endsWith("_axe") || st.item.equals("minecraft:bow") || st.item.equals("minecraft:crossbow") || st.item.equals("minecraft:trident");
    }

    static boolean armour(Stack st) {
        return st.item.endsWith("_helmet") || st.item.endsWith("_chestplate") || st.item.endsWith("_leggings") || st.item.endsWith("_boots");
    }

    static Optional<Economy.Store> armory(RealmState s, UUID settlement) {
        return RealmService.settlementStore(s, settlement, Economy.StoreKind.ARMORY).or(() -> RealmService.settlementStore(s, settlement, Economy.StoreKind.GENERAL));
    }

    /**
     * Raises an army of up to {@code size} free adults of {@code home}, leaving the civilian floor at work. Officials,
     * captives, children, travellers and anyone already leased are never conscripted; private Recruits are untouched.
     */
    public static boolean peacefulVeto(MinecraftServer server) {
        if (!dev.otectus.mcakingdoms.warfare.WarfareConfig.enabled()) {
            return true;
        }
        if (server != null) {
            try {
                return dev.otectus.mcakingdoms.warfare.service.WarfareCommandService.get(server)
                        .effectivePolicy().preset() == dev.otectus.mcakingdoms.warfare.WarfareConfig.Presets.WarfarePreset.PEACEFUL;
            } catch (RuntimeException ignored) {
                // Fall back to config preset if service lookup is unavailable off-thread.
            }
        }
        return dev.otectus.mcakingdoms.warfare.WarfareConfig.get(
                dev.otectus.mcakingdoms.warfare.WarfareConfig.Presets.PRESET,
                dev.otectus.mcakingdoms.warfare.WarfareConfig.Presets.WarfarePreset.LIVING_WORLD)
                == dev.otectus.mcakingdoms.warfare.WarfareConfig.Presets.WarfarePreset.PEACEFUL;
    }

    public static Army muster(RealmState s, UUID realm, UUID home, int size, UUID target, String doctrine) {
        return muster(null, s, realm, home, size, target, doctrine);
    }

    public static Army muster(MinecraftServer server, RealmState s, UUID realm, UUID home, int size, UUID target, String doctrine) {
        var nativeLeases = server == null ? java.util.Map.<UUID, dev.otectus.mcakingdoms.warfare.domain.FieldOrderModel.ResidentLease>of()
                : dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current().residentLeases;
        if (peacefulVeto(null)) {
            throw new Stores.Refusal("realm.mcakingdoms.army.peaceful", "Realm armies are turned off under Peaceful warfare settings.");
        }
        var life = s.life.get(home);
        int adults = life == null ? 0 : life.adults;
        int floor = adults * RealmConfig.get(RealmConfig.CIVILIAN_FLOOR_PERCENT, 60) / 100;
        int soldiers = (int)nativeLeases.values().stream().filter(l -> l.active() && home.equals(l.settlementId())).count();
        for (Person p : s.people.values()) if (home.equals(p.settlement) && p.status == PersonStatus.SOLDIER) soldiers++;
        int allowed = Math.max(0, Math.min(size, Math.min(RealmConfig.get(RealmConfig.MAX_SOLDIERS, 12), adults - floor - soldiers)));
        if (allowed <= 0) throw new Stores.Refusal("realm.mcakingdoms.army.floor", "Mustering more soldiers would take people from essential civilian work.");
        Army a = new Army();
        a.id = UUID.randomUUID();
        a.realm = realm;
        a.home = home;
        a.target = target;
        a.doctrine = doctrine == null ? "mcakingdoms:restrained" : doctrine;
        a.createdAt = s.clock;
        a.returnTo = home;
        a.name = "";
        for (Person p : s.people.values()) {
            if (a.roster.size() >= allowed) break;
            if (!home.equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT || !PopulationService.available(p)) continue;
            var nativeLease = nativeLeases.get(p.id);
            if (nativeLease != null && nativeLease.active()) continue;
            if (PopulationService.isOfficial(s, p.id)) continue;
            a.roster.add(p.id);
            a.previousProfession.put(p.id, p.profession);
            p.status = PersonStatus.SOLDIER;
            PopulationService.takeLease(s, p, a.id, "army");
        }
        var r = s.realms.get(realm);
        var marshal = r == null ? null : r.court.officials.get(Polity.Role.MARSHAL);
        a.commander = marshal != null ? marshal.id : a.roster.stream().findFirst().orElse(null);
        a.status = ArmyStatus.MUSTERING;
        a.blockers = blockers(s, a);
        s.armies.put(a.id, a);
        s.news(realm, "realm.mcakingdoms.news.muster", Visibility.REALM, "muster|" + a.id, a.roster.size(), r == null ? "?" : r.name);
        return a;
    }

    /** Equips loaded soldiers from the armoury (custody moves to the soldier) and gives them the guard trade. */
    static void equip(MinecraftServer server, RealmState s, Army a, Effects fx) {
        var armory = armory(s, a.home).orElse(null);
        if (armory == null) return;
        for (UUID soldier : a.roster) {
            if (a.issued.containsKey(soldier)) continue;
            Person p = s.people.get(soldier);
            if (p == null) continue;
            ServerLevel level = TravelService.level(server, p.lastDimension);
            Entity e = level == null ? null : level.getEntity(soldier);
            if (!(e instanceof Mob mob)) continue;
            List<Stack> kit = new ArrayList<>();
            for (Stack st : Stores.available(armory)) if (weapon(st)) { kit.add(st.withCount(1)); break; }
            if (kit.isEmpty()) continue;
            for (Stack st : Stores.available(armory)) if (armour(st) && st.item.endsWith("_chestplate")) { kit.add(st.withCount(1)); break; }
            Stores.take(armory, kit);
            a.issued.put(soldier, kit);
            s.record(a.realm, Economy.LedgerKind.TRANSFER, "armory", "soldier:" + soldier, kit, 0, "", a.id, "equipment issued");
            fx.changed();
            List<ItemStack> real = RealmItems.stacks(kit);
            fx.later(srv -> {
                for (ItemStack item : real) {
                    EquipmentSlot slot = item.getItem() instanceof ArmorItem armor ? armor.getEquipmentSlot() : EquipmentSlot.MAINHAND;
                    mob.setItemSlot(slot, item);
                    mob.setDropChance(slot, 1.0F);
                }
                if (mob instanceof Villager v) {
                    var prof = BuiltInRegistries.VILLAGER_PROFESSION.getOptional(MCA_GUARD).orElse(null);
                    if (prof != null) v.setVillagerData(v.getVillagerData().setProfession(prof));
                }
            });
        }
    }

    /** Starts the march: loaded soldiers enter travel custody toward the target's staging ground. */
    static void march(MinecraftServer server, RealmState s, Army a, Effects fx) {
        var target = McaKingdomsApi.get(server).getSettlement(a.target).orElse(null);
        if (target == null) return;
        BlockPos staging = target.anchor().offset(Math.max(24, target.radius() + 8), 0, 0);
        for (UUID soldier : a.roster) {
            if (TravelService.inTransit(s, soldier)) continue;
            Person p = s.people.get(soldier);
            if (p == null) continue;
            ServerLevel level = TravelService.level(server, p.lastDimension);
            Entity e = level == null ? null : level.getEntity(soldier);
            if (!(e instanceof Mob mob)) continue;
            if (e.blockPosition().distSqr(staging) < 48 * 48) continue;
            Travel t = new Travel();
            t.person = soldier;
            t.operation = a.id;
            t.dimension = target.dimension().location().toString();
            t.destination = staging.asLong();
            t.arriveAt = s.clock + Math.max(600, (long) (Math.sqrt(e.blockPosition().distSqr(staging)) / 0.12));
            t.reason = "march:" + a.id;
            TravelService.journal(s, t, mob);
            fx.later(srv -> TravelService.leave(mob));
            fx.changed();
        }
        a.status = ArmyStatus.MARCHING;
    }

    static boolean arrived(RealmState s, Army a) {
        for (UUID soldier : a.roster) if (TravelService.inTransit(s, soldier)) return false;
        // Recruits units travel under Recruits (its own simulated travel); the army waits for its own soldiers only.
        return !a.roster.isEmpty() || !a.units.isEmpty();
    }

    /** Each pass: muster, equip, march, wait for admission, fight, retreat or demobilize. */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        boolean peaceful = peacefulVeto(server);
        if (!RealmConfig.get(RealmConfig.ARMIES, true) && !peaceful) return;
        boolean civicOn = RealmConfig.enabled() && RealmConfig.get(RealmConfig.ARMIES, true) && !peaceful;
        if (!civicOn && s.armies.isEmpty()) return;
        for (Army a : new ArrayList<>(s.armies.values())) {
            if (!civicOn && a.status != ArmyStatus.DISBANDED && a.status != ArmyStatus.RETREATING && a.status != ArmyStatus.DEMOBILIZING) {
                orderHome(s, a);
                fx.changed();
            }
            for (var it = a.roster.iterator(); it.hasNext(); ) {
                UUID id = it.next();
                Person p = s.people.get(id);
                if (p == null || p.status == PersonStatus.DECEASED || p.status == PersonStatus.CAPTIVE) {
                    it.remove();
                    if (p != null && p.status == PersonStatus.CAPTIVE && a.id.equals(p.lease)) {
                        p.lease = null;
                        p.leaseKind = "";
                    }
                    a.issued.remove(id);
                }
            }
            switch (a.status) {
                case MUSTERING -> {
                    equip(server, s, a, fx);
                    a.blockers = blockers(s, a);
                    if (a.blockers.isEmpty() || (a.issued.size() >= Math.max(1, a.roster.size() / 2) && !a.blockers.contains("realm.mcakingdoms.army.block.food"))) {
                        a.status = a.target == null ? ArmyStatus.READY : ArmyStatus.MARCHING;
                        fx.changed();
                    } else if (s.clock - a.createdAt > 3 * RealmState.DAY) {
                        demobilize(s, a, "realm.mcakingdoms.army.lapsed", fx);
                    }
                }
                case MARCHING -> {
                    if (a.target == null) { a.status = ArmyStatus.READY; fx.changed(); break; }
                    if (a.event == null && s.clock - a.createdAt > 3 * RealmState.DAY) { demobilize(s, a, "realm.mcakingdoms.army.lapsed", fx); break; }
                    march(server, s, a, fx);
                    if (arrived(s, a) && a.event == null) {
                        var target = McaKingdomsApi.get(server).getSettlement(a.target).orElse(null);
                        UUID defender = s.sovereignty.get(a.target);
                        if (target == null || defender == null) { demobilize(s, a, "realm.mcakingdoms.army.target_gone", fx); break; }
                        var e = EventGate.prepare(s, EventClass.SIEGE, a.realm, List.of(defender), "siege:" + target.displayName(), target.dimension().location().toString(),
                                target.anchor(), Math.max(48, target.radius()), List.of("casualties", "capture_supplies", "occupy", "damage_defenses"), consequence(s, a), a.id, "army");
                        a.event = e.id;
                        a.status = ArmyStatus.READY;
                        fx.changed();
                    }
                }
                case READY -> {
                    MajorEvent e = a.event == null ? null : s.events.get(a.event);
                    if (e != null && e.status == EventStatus.ADMITTED) { a.status = ArmyStatus.ENGAGED; fx.changed(); }
                    else if (e != null && e.status == EventStatus.CANCELLED) { demobilize(s, a, "realm.mcakingdoms.army.lapsed", fx); }
                    // Rations: an army waiting in the field eats from home stores each day.
                    if (s.clock >= a.rationedUntil) { ration(s, a); a.rationedUntil = s.clock + RealmState.DAY; fx.changed(); }
                }
                case ENGAGED -> battle(server, s, a, fx);
                case RETREATING, DEMOBILIZING -> returnHome(server, s, a, fx);
                default -> { }
            }
        }
        s.armies.values().removeIf(a -> a.status == ArmyStatus.DISBANDED && s.clock - a.createdAt > 30 * RealmState.DAY);
    }

    /** The political consequence frozen into the battle at preparation, from the ruler's recorded war goal. */
    static String consequence(RealmState s, Army a) {
        var mind = s.minds.get(a.realm);
        if (mind != null && mind.plan.startsWith("vassalize:")) return "vassal:" + mind.plan.substring("vassalize:".length());
        if (mind != null && mind.plan.startsWith("raid:")) return "raid";
        return "occupy";
    }

    static void ration(RealmState s, Army a) {
        int need = a.roster.size() * 6;
        int eaten = PopulationService.consumeFood(s, a.home, a.realm, need);
        if (eaten < need) a.morale = Math.max(0, a.morale - 10);
    }

    /**
     * One step of an admitted battle. Attackers and defenders are given each other as targets (native AI fights);
     * deaths are observed by {@link #death}. The attacker wins by holding the settlement's centre with no defender left
     * near it for a sustained time; loses when it has no soldiers; retreats when morale breaks; and the event's deadline
     * ends it in withdrawal. No casualty is invented for a soldier the world did not kill.
     */
    static void battle(MinecraftServer server, RealmState s, Army a, Effects fx) {
        if (peacefulVeto(server)) {
            demobilize(s, a, "realm.mcakingdoms.army.lapsed", fx);
            return;
        }
        MajorEvent e = s.events.get(a.event);
        if (e == null || e.status != EventStatus.ADMITTED) { a.status = ArmyStatus.RETREATING; fx.changed(); return; }
        ServerLevel level = TravelService.level(server, e.dimension);
        if (level == null) return;
        BlockPos center = BlockPos.of(e.center);
        if (!level.isLoaded(center)) return; // the ticket is being re-acquired after a restart
        UUID defender = e.parties.stream().filter(p -> !p.equals(a.realm)).findFirst().orElse(null);
        List<Mob> attackers = new ArrayList<>();
        for (UUID id : a.roster) if (level.getEntity(id) instanceof Mob m && m.isAlive()) attackers.add(m);
        // Units another mod executes count for presence and holding, but Kingdoms never gives them targets.
        List<Mob> allied = new ArrayList<>();
        for (UUID id : a.units.keySet()) if (level.getEntity(id) instanceof Mob m && m.isAlive()) allied.add(m);
        List<LivingEntity> defenders = new ArrayList<>();
        AABB box = new AABB(center).inflate(e.radius, 24, e.radius);
        Set<UUID> defenderSoldiers = new HashSet<>();
        for (Army d : s.armies.values()) if (defender != null && defender.equals(d.realm)) { defenderSoldiers.addAll(d.roster); defenderSoldiers.addAll(d.units.keySet()); }
        for (LivingEntity le : level.getEntitiesOfClass(LivingEntity.class, box, x -> x.isAlive() && !(x instanceof net.minecraft.world.entity.player.Player))) {
            if (a.roster.contains(le.getUUID()) || a.units.containsKey(le.getUUID())) continue;
            boolean guard = le instanceof Villager v && BuiltInRegistries.VILLAGER_PROFESSION.getKey(v.getVillagerData().getProfession()).getPath().matches("guard|archer");
            if (guard || defenderSoldiers.contains(le.getUUID()) || (le instanceof net.minecraft.world.entity.animal.IronGolem golem && !golem.isPlayerCreated())) defenders.add(le);
        }
        int dead = e.tallies.getOrDefault("attacker_dead", 0);
        int start = Math.max(1, e.tallies.computeIfAbsent("attackers", k -> a.roster.size() + a.units.size() + dead));
        if (attackers.isEmpty() && allied.isEmpty() && a.roster.isEmpty() && a.units.isEmpty()) {
            finish(server, s, a, e, "realm.mcakingdoms.event.outcome.defenders_held", false, fx);
            return;
        }
        if (dead * 2 > start) {
            a.morale = Math.max(0, a.morale - 30);
            finish(server, s, a, e, "realm.mcakingdoms.event.outcome.attackers_retreated", false, fx);
            return;
        }
        if (s.clock >= e.deadline) {
            finish(server, s, a, e, "realm.mcakingdoms.event.outcome.withdrawal", false, fx);
            return;
        }
        // Targeting: restrained doctrine never targets civilians; only armed defenders and soldiers.
        List<Mob> atk = List.copyOf(attackers);
        Set<UUID> defenderUnits = new HashSet<>();
        for (Army d : s.armies.values()) if (defender != null && defender.equals(d.realm)) defenderUnits.addAll(d.units.keySet());
        List<LivingEntity> def = List.copyOf(defenders);
        fx.later(srv -> {
            for (Mob m : atk) {
                if (m.getTarget() != null && m.getTarget().isAlive()) continue;
                def.stream().min(Comparator.comparingDouble(d -> d.distanceToSqr(m))).ifPresent(m::setTarget);
                if (def.isEmpty() && m.distanceToSqr(center.getX(), center.getY(), center.getZ()) > 36) m.getNavigation().moveTo(center.getX() + 0.5, center.getY(), center.getZ() + 0.5, 1.0);
            }
            for (LivingEntity d : def) if (d instanceof Mob dm && !defenderUnits.contains(dm.getUUID()) && (dm.getTarget() == null || !dm.getTarget().isAlive()))
                atk.stream().min(Comparator.comparingDouble(x -> x.distanceToSqr(dm))).ifPresent(dm::setTarget);
        });
        boolean defendersNear = defenders.stream().anyMatch(d -> d.blockPosition().distSqr(center) <= 24 * 24);
        boolean holding = attackers.stream().anyMatch(m -> m.blockPosition().distSqr(center) <= 16 * 16)
                || allied.stream().anyMatch(m -> m.blockPosition().distSqr(center) <= 16 * 16);
        int held = e.tallies.getOrDefault("held", 0);
        if (holding && !defendersNear) {
            e.tallies.put("held", held + 1);
            if (held + 1 >= 30) finish(server, s, a, e, "realm.mcakingdoms.event.outcome.attackers_won", true, fx);
        } else if (held != 0) e.tallies.put("held", 0);
        e.steps++;
    }

    /** Commits the battle's outcome once and applies its frozen consequence when the attacker won. */
    static void finish(MinecraftServer server, RealmState s, Army a, MajorEvent e, String outcome, boolean won, Effects fx) {
        UUID defender = e.parties.stream().filter(p -> !p.equals(a.realm)).findFirst().orElse(null);
        if (won && defender != null && a.target != null) {
            String consequence = e.consequence;
            if (consequence.startsWith("vassal") && EventGate.allows(e, "occupy")) {
                var template = RealmDefinitionsBridge.charter(consequence.contains(":") ? consequence.substring(consequence.indexOf(':') + 1) : "mcakingdoms:tributary");
                try {
                    var charter = DiplomacyService.propose(s, a.realm, defender, template, Diplomacy.Origin.IMPOSED, e.id, "victory", null);
                    DiplomacyService.sign(s, charter, a.realm, "victory", charter.termsHash);
                } catch (Stores.Refusal impossible) {
                    occupy(s, a, e);
                }
            } else if (consequence.equals("raid") && EventGate.allows(e, "capture_supplies")) {
                raid(server, s, a, defender);
            } else if (EventGate.allows(e, "occupy")) {
                occupy(s, a, e);
            }
            if (!peacefulVeto(server) && RealmConfig.get(RealmConfig.PROPERTY_DAMAGE, true) && EventGate.allows(e, "damage_defenses")) {
                for (Facility f : s.facilities.values()) if (a.target.equals(f.settlement) && f.function == FacilityFunction.DEFENSE && !f.damaged) { f.damaged = true; break; }
            }
            var doc = dev.otectus.mcakingdoms.realm.RealmDefinitions.active().militaryDoctrines().get(ResourceLocation.tryParse(a.doctrine));
            if (!peacefulVeto(server) && RealmConfig.get(RealmConfig.CIVILIAN_CAPTURE, true) && doc != null && doc.captureCivilians() && !doc.spareCivilians()) {
                var cell = JusticeService.freeCell(s, a.realm).orElse(null);
                if (cell != null) {
                    for (Person p : s.people.values()) {
                        if (!a.target.equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT || PopulationService.isOfficial(s, p.id)) continue;
                        if (JusticeService.detained(s, p.id)) continue;
                        var k = JusticeService.capture(s, p.id, p.name, a.realm, defender, a.target, Justice.Basis.WAR_PRISONER, null, null, e.id);
                        k.status = Justice.CustodyStatus.DETAINED;
                        k.cell = cell.id;
                        k.dimension = cell.dimension;
                        k.pos = cell.pos;
                        cell.occupant = p.id;
                        BlockPos cellAt = BlockPos.of(cell.pos);
                        UUID captiveId = p.id;
                        String cellDim = cell.dimension;
                        String srcDim = p.lastDimension;
                        fx.later(srv -> {
                            ServerLevel src = TravelService.level(srv, srcDim);
                            ServerLevel dst = TravelService.level(srv, cellDim);
                            Entity ent = src == null ? null : src.getEntity(captiveId);
                            if (ent instanceof Mob m && dst != null) m.teleportTo(cellAt.getX() + 0.5, cellAt.getY(), cellAt.getZ() + 0.5);
                        });
                        break;
                    }
                }
            }
        }
        weariness(s, a.realm, e.tallies.getOrDefault("attacker_dead", 0));
        if (defender != null) weariness(s, defender, e.tallies.getOrDefault("defender_dead", 0));
        EventGate.resolve(s, e, outcome, fx);
        a.status = ArmyStatus.RETREATING;
        a.event = null;
        a.target = null;
    }

    static void occupy(RealmState s, Army a, MajorEvent e) {
        Polity.Occupation o = new Polity.Occupation();
        o.settlement = a.target;
        o.occupier = a.realm;
        o.event = e.id;
        o.since = s.clock;
        o.garrison = Math.max(1, a.roster.size() / 3);
        s.occupations.put(a.target, o);
        var life = s.life.get(a.target);
        if (life != null) PopulationService.grievance(s, life, GrievanceKind.OCCUPATION, 30, s.realms.get(a.realm).name);
        s.news(a.realm, "realm.mcakingdoms.news.occupied", Visibility.PUBLIC, "occ|" + e.id, s.realms.get(a.realm).name);
    }

    /** A bounded raid: what the army can carry from the target's general stores goes home as captured supplies. */
    static void raid(MinecraftServer server, RealmState s, Army a, UUID defender) {
        var from = RealmService.settlementStore(s, a.target, Economy.StoreKind.GENERAL).orElse(null);
        if (from == null) return;
        List<Stack> taken = new ArrayList<>();
        long slots = a.roster.size() * 3L;
        for (Stack st : Stores.available(from)) {
            if (slots <= 0) break;
            long n = Math.min(st.count, slots * st.max);
            Stack take = st.withCount(n);
            Stack.merge(taken, List.of(take));
            slots -= take.slots();
        }
        if (taken.isEmpty()) return;
        Stores.take(from, taken);
        s.record(defender, Economy.LedgerKind.CAPTURE, "store:" + from.id, "realm:" + a.realm, taken, 0, "", a.id, "taken in a raid");
        UUID home = RealmService.settlementStore(s, a.home, Economy.StoreKind.GENERAL).map(x -> x.id).orElse(null);
        TradeService.caravan(server, s, "PLUNDER", a.id, defender, a.realm, a.target, a.home, home, taken);
    }

    static void weariness(RealmState s, UUID realm, int dead) {
        var r = s.realms.get(realm);
        if (r == null) return;
        r.warWeariness = Math.min(100, r.warWeariness + 5 + dead * 4);
        if (dead > 0 && r.capital != null) {
            var life = s.life.get(r.capital);
            if (life != null) PopulationService.grievance(s, life, GrievanceKind.WAR_LOSSES, dead * 6, Integer.toString(dead));
        }
    }

    /** Called when a roster soldier, a defender or anyone in a battle dies: a real, observed casualty, recorded once. */
    public static void death(RealmState s, UUID dead) {
        for (Army a : s.armies.values()) {
            if (a.units.remove(dead) != null) {
                a.casualties++;
                MajorEvent e = a.event == null ? null : s.events.get(a.event);
                if (e != null) e.tallies.merge("attacker_dead", 1, Integer::sum);
                for (MajorEvent other : s.events.values())
                    if (other.status == EventStatus.ADMITTED && other != e && other.parties.contains(a.realm) && !a.realm.equals(other.sponsor))
                        other.tallies.merge("defender_dead", 1, Integer::sum);
                continue;
            }
            if (!a.roster.remove(dead)) continue;
            a.casualties++;
            a.issued.remove(dead); // the soldier's equipment dropped with them in the world
            MajorEvent e = a.event == null ? null : s.events.get(a.event);
            if (e != null) e.tallies.merge("attacker_dead", 1, Integer::sum);
        }
        for (MajorEvent e : s.events.values()) {
            if (e.status != EventStatus.ADMITTED) continue;
            var p = s.people.get(dead);
            if (p != null && p.settlement != null && e.parties.contains(s.sovereignty.get(p.settlement)) && !java.util.Objects.equals(e.sponsor, s.sovereignty.get(p.settlement)))
                e.tallies.merge("defender_dead", 1, Integer::sum);
        }
    }

    /** Soldiers march home; returned equipment goes back to the armoury; trades are restored; leases end. */
    static void returnHome(MinecraftServer server, RealmState s, Army a, Effects fx) {
        var home = McaKingdomsApi.get(server).getSettlement(a.home).orElse(null);
        if (home == null) { disband(s, a); fx.changed(); return; }
        boolean allHome = true;
        for (UUID soldier : List.copyOf(a.roster)) {
            Person p = s.people.get(soldier);
            if (p == null) continue;
            if (TravelService.inTransit(s, soldier)) { allHome = false; continue; }
            ServerLevel level = TravelService.level(server, p.lastDimension);
            Entity e = level == null ? null : level.getEntity(soldier);
            if (e instanceof Mob mob && e.blockPosition().distSqr(home.anchor()) > 64 * 64) {
                Travel t = new Travel();
                t.person = soldier;
                t.operation = a.id;
                t.dimension = home.dimension().location().toString();
                t.destination = home.anchor().asLong();
                t.arriveAt = s.clock + Math.max(600, (long) (Math.sqrt(e.blockPosition().distSqr(home.anchor())) / 0.12));
                t.reason = "return:" + a.home;
                TravelService.journal(s, t, mob);
                fx.later(srv -> TravelService.leave(mob));
                allHome = false;
                fx.changed();
            } else if (e instanceof Mob mob) {
                // Home: return surviving equipment to the armoury and restore the soldier's trade.
                List<Stack> back = new ArrayList<>();
                List<Stack> issuedForSoldier = List.copyOf(a.issued.getOrDefault(soldier, List.of()));
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    ItemStack item = mob.getItemBySlot(slot);
                    if (!item.isEmpty() && issuedForSoldier.stream().anyMatch(k -> k.item.equals(String.valueOf(BuiltInRegistries.ITEM.getKey(item.getItem()))))) back.add(RealmItems.of(item));
                }
                var armory = armory(s, a.home).orElse(null);
                if (armory != null && !back.isEmpty() && Stores.fits(armory, back)) {
                    Stores.put(armory, back);
                    s.record(a.realm, Economy.LedgerKind.TRANSFER, "soldier:" + soldier, "armory", back, 0, "", a.id, "equipment returned");
                    fx.later(srv -> {
                        for (EquipmentSlot slot : EquipmentSlot.values()) {
                            ItemStack held = mob.getItemBySlot(slot);
                            if (!held.isEmpty() && issuedForSoldier.stream().anyMatch(k -> k.item.equals(String.valueOf(BuiltInRegistries.ITEM.getKey(held.getItem()))))) {
                                mob.setItemSlot(slot, ItemStack.EMPTY);
                            }
                        }
                    });
                }
                String previous = a.previousProfession.getOrDefault(soldier, "minecraft:none");
                fx.later(srv -> {
                    if (mob instanceof Villager v) BuiltInRegistries.VILLAGER_PROFESSION.getOptional(ResourceLocation.tryParse(previous))
                            .ifPresent(prof -> v.setVillagerData(v.getVillagerData().setProfession(prof)));
                });
                a.roster.remove(soldier);
                a.issued.remove(soldier);
                p.status = PersonStatus.RESIDENT;
                if (a.id.equals(p.lease)) { p.lease = null; p.leaseKind = ""; }
                fx.changed();
            } else {
                allHome = false;
            }
        }
        if (allHome && a.roster.isEmpty()) disband(s, a);
    }

    static void demobilize(RealmState s, Army a, String why, Effects fx) {
        a.status = ArmyStatus.DEMOBILIZING;
        a.blockers = List.of(why);
        fx.changed();
    }

    static void disband(RealmState s, Army a) {
        for (UUID soldier : a.roster) {
            Person p = s.people.get(soldier);
            if (p != null) { p.status = PersonStatus.RESIDENT; if (a.id.equals(p.lease)) { p.lease = null; p.leaseKind = ""; } }
        }
        a.roster.clear();
        a.units.clear(); // lent Recruits units simply return to their owner's command
        a.recruitsWanted = 0;
        a.status = ArmyStatus.DISBANDED;
        var r = s.realms.get(a.realm);
        if (r != null) r.warWeariness = Math.max(0, r.warWeariness - 10);
    }

    /** Ordered by a ruler or player with military power: the army goes home and disbands. */
    public static void orderHome(RealmState s, Army a) {
        if (a.status == ArmyStatus.ENGAGED) {
            MajorEvent e = a.event == null ? null : s.events.get(a.event);
            if (e != null) e.deadline = Math.min(e.deadline, s.clock);
            return;
        }
        a.status = ArmyStatus.DEMOBILIZING;
        a.target = null;
    }

    /** Bridge to charter templates loaded by {@link dev.otectus.mcakingdoms.realm.RealmDefinitions}. */
    static final class RealmDefinitionsBridge {
        static Diplomacy.Clauses charter(String id) {
            var key = ResourceLocation.tryParse(id);
            var template = key == null ? null : dev.otectus.mcakingdoms.realm.RealmDefinitions.active().charters().get(key);
            return template == null ? new Diplomacy.Clauses() : template.clauses();
        }
    }
}
