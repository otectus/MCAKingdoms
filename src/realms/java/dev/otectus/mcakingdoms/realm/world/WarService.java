package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.core.conflict.ConflictRules;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Conflict.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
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

    static final ResourceLocation MCA_GUARD = new ResourceLocation("mca", "guard");
    static final long HOME_LOAD_WINDOW_TICKS = 200L;
    static final int MAX_HOME_TICKET_REALMS = 4;

    private static final TicketType<ChunkPos> HOME_TICKET =
            TicketType.create("mcakingdoms_muster", Comparator.comparingLong(ChunkPos::toLong));

    private record HomeTicket(String dimension, ChunkPos chunk, long expiresAtTick) { }

    private static final Map<UUID, HomeTicket> HOME_TICKETS = new ConcurrentHashMap<>();

    public static void clear(MinecraftServer server) {
        if (server != null) {
            for (HomeTicket ht : HOME_TICKETS.values()) {
                ServerLevel level = TravelService.level(server, ht.dimension());
                if (level != null) {
                    level.getChunkSource().removeRegionTicket(HOME_TICKET, ht.chunk(), 2, ht.chunk());
                }
            }
        }
        HOME_TICKETS.clear();
    }

    private static void holdHomeTicket(MinecraftServer server, UUID realmId, UUID settlementId, long nowTick) {
        if (server == null || realmId == null || settlementId == null) return;
        HomeTicket existing = HOME_TICKETS.get(realmId);
        if (existing != null) {
            if (nowTick >= existing.expiresAtTick()) {
                releaseHomeTicket(server, realmId);
            }
            return;
        }
        if (HOME_TICKETS.size() >= MAX_HOME_TICKET_REALMS) return;
        var view = McaKingdomsApi.get(server).getSettlement(settlementId).orElse(null);
        if (view == null) return;
        ServerLevel level = server.getLevel(view.dimension());
        if (level == null) return;
        ChunkPos chunk = new ChunkPos(view.anchor());
        level.getChunkSource().addRegionTicket(HOME_TICKET, chunk, 2, chunk);
        HOME_TICKETS.put(realmId, new HomeTicket(view.dimension().location().toString(), chunk, nowTick + HOME_LOAD_WINDOW_TICKS));
    }

    private static void releaseHomeTicket(MinecraftServer server, UUID realmId) {
        HomeTicket removed = HOME_TICKETS.remove(realmId);
        if (removed != null && server != null) {
            ServerLevel level = TravelService.level(server, removed.dimension());
            if (level != null) {
                level.getChunkSource().removeRegionTicket(HOME_TICKET, removed.chunk(), 2, removed.chunk());
            }
        }
    }

    static void expireHomeTickets(MinecraftServer server, long nowTick) {
        for (Map.Entry<UUID, HomeTicket> entry : new ArrayList<>(HOME_TICKETS.entrySet())) {
            if (nowTick >= entry.getValue().expiresAtTick()) {
                releaseHomeTicket(server, entry.getKey());
            }
        }
    }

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
        ArmyMode inferredMode = target == null ? ArmyMode.DEFEND : inferLegacyMode(s, realm);
        String inferredGoal = target == null ? "defend" : inferLegacyGoal(s, realm, inferredMode);
        return muster(server, s, realm, home, size, target, inferredMode, inferredGoal, doctrine);
    }

    public static Army muster(
            MinecraftServer server,
            RealmState s,
            UUID realm,
            UUID home,
            int size,
            UUID target,
            ArmyMode mode,
            String goal,
            String doctrine) {
        ArmyMode effectiveMode = mode == null ? (target == null ? ArmyMode.DEFEND : ArmyMode.CONQUER) : mode;
        String effectiveGoal = (goal == null || goal.isBlank()) ? defaultGoalForMode(effectiveMode) : goal;

        var nativeLeases = server == null ? java.util.Map.<UUID, dev.otectus.mcakingdoms.warfare.domain.FieldOrderModel.ResidentLease>of()
                : dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current().residentLeases;
        if (peacefulVeto(server)) {
            throw new Stores.Refusal("realm.mcakingdoms.army.peaceful", "Realm armies are turned off under Peaceful warfare settings.");
        }
        String effectiveDoctrine = doctrine == null || doctrine.isBlank() ? "mcakingdoms:restrained" : doctrine;
        if ("mcakingdoms:harsh".equals(effectiveDoctrine) && !RealmConfig.get(RealmConfig.CIVILIAN_CAPTURE, false)) {
            throw new Stores.Refusal("realm.mcakingdoms.army.harsh_disabled",
                    "Harsh doctrine requires warfare.civilianCapture to be enabled on this server.");
        }
        if (effectiveMode == ArmyMode.DEFEND) {
            if (target != null) {
                UUID targetRealm = s.sovereignty.get(target);
                if (targetRealm != null && !targetRealm.equals(realm)) {
                    if (!isFriendlyOrChartered(s, realm, targetRealm)) {
                        throw new Stores.Refusal("realm.mcakingdoms.army.defend_unfriendly",
                                "You can only station a defensive army in your own, an overlord's, or a vassal's town.");
                    }
                    // SPEC-11: an overlord garrisoning a vassal town without an active protection call requires the garrison clause.
                    var ch = DiplomacyService.charterOf(s, targetRealm).orElse(null);
                    if (ch != null && realm.equals(ch.overlord) && DiplomacyService.enforcedNow(ch) && !ch.clauses.garrison) {
                        boolean protectionCall = s.obligations.values().stream().anyMatch(o ->
                                ch.id.equals(o.charter) && o.kind == Diplomacy.ObligationKind.PROTECTION
                                        && o.status == Diplomacy.ObligationStatus.ASSESSED);
                        if (!protectionCall) {
                            throw new Stores.Refusal("realm.mcakingdoms.charter.garrison_not_granted",
                                    "The vassal charter does not grant garrison rights in this town outside an active protection call.");
                        }
                    }
                }
            }
        } else if (target != null) {
            ConflictRules.Decision protection = checkOffensiveProtection(server, s, realm, target, effectiveMode);
            if (!protection.allowed()) {
                throw new Stores.Refusal(protection.reasonKey(), protection.fallbackMessage(), protection.reasonArgs().toArray());
            }
        }
        var life = s.life.get(home);
        int adults = life == null ? 0 : life.adults;
        int floor = adults * RealmConfig.get(RealmConfig.CIVILIAN_FLOOR_PERCENT, 60) / 100;
        int soldiers = (int) nativeLeases.values().stream().filter(l -> l.active() && home.equals(l.settlementId())).count();
        for (Person p : s.people.values()) if (home.equals(p.settlement) && p.status == PersonStatus.SOLDIER) soldiers++;
        int allowed = Math.max(0, Math.min(size, Math.min(RealmConfig.get(RealmConfig.MAX_SOLDIERS, 12), adults - floor - soldiers)));
        if (allowed <= 0) throw new Stores.Refusal("realm.mcakingdoms.army.floor", "Mustering more soldiers would take people from essential civilian work.");
        Army a = new Army();
        a.id = UUID.randomUUID();
        a.realm = realm;
        a.home = home;
        a.target = target;
        a.mode = effectiveMode;
        a.goal = effectiveGoal;
        a.doctrine = effectiveDoctrine;
        a.createdAt = s.clock;
        a.readySince = s.clock;
        a.requestedSize = allowed;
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

    /** Computes how many free adults at {@code home} can currently be mustered without breaching the civilian floor or realm cap. */
    public static int availableToMuster(MinecraftServer server, RealmState s, UUID home) {
        if (s == null || home == null) return 0;
        var nativeLeases = server == null ? java.util.Map.<UUID, dev.otectus.mcakingdoms.warfare.domain.FieldOrderModel.ResidentLease>of()
                : dev.otectus.mcakingdoms.warfare.service.WarfareStateData.get(server).current().residentLeases;
        var life = s.life.get(home);
        int adults = life == null ? 0 : life.adults;
        int floor = adults * RealmConfig.get(RealmConfig.CIVILIAN_FLOOR_PERCENT, 60) / 100;
        int soldiers = (int) nativeLeases.values().stream().filter(l -> l.active() && home.equals(l.settlementId())).count();
        for (Person p : s.people.values()) if (home.equals(p.settlement) && p.status == PersonStatus.SOLDIER) soldiers++;
        int cap = Math.max(0, Math.min(RealmConfig.get(RealmConfig.MAX_SOLDIERS, 12), adults - floor - soldiers));
        int free = 0;
        for (Person p : s.people.values()) {
            if (!home.equals(p.settlement) || !p.adult || p.status != PersonStatus.RESIDENT || !PopulationService.available(p)) continue;
            var lease = nativeLeases.get(p.id);
            if (lease != null && lease.active()) continue;
            if (PopulationService.isOfficial(s, p.id)) continue;
            free++;
        }
        return Math.min(cap, free);
    }

    /** Evaluates shared {@link ConflictRules} for an offensive realm army against {@code targetSettlement} (SPEC-06 / LR-19). */
    public static ConflictRules.Decision checkOffensiveProtection(
            MinecraftServer server, RealmState s, UUID attackerRealmId, UUID targetSettlement, ArmyMode mode) {
        if (mode == ArmyMode.DEFEND) return ConflictRules.Decision.allow();
        UUID defenderRealmId = targetSettlement == null ? null : s.sovereignty.get(targetSettlement);
        if (defenderRealmId != null && defenderRealmId.equals(attackerRealmId)) {
            return ConflictRules.Decision.deny(
                    "realm.mcakingdoms.army.self",
                    "An army cannot attack its own realm.",
                    "realm.mcakingdoms.army.next.defend",
                    "Choose Defend here to garrison your own town.");
        }
        // SPEC-16 / CO-01: enforce single conflict & longest truce across all warfare systems.
        if (server != null && attackerRealmId != null && defenderRealmId != null) {
            String pA = attackerRealmId.toString();
            String pB = defenderRealmId.toString();
            var existing = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.active(server, pA, pB);
            if (existing.isPresent()) {
                String provider = existing.get().providerId();
                return ConflictRules.Decision.denyWithArg(
                        "realm.mcakingdoms.army.conflict_already_active",
                        "A conflict between these two powers is already active (" + provider + ").",
                        provider,
                        "realm.mcakingdoms.army.next.view_war",
                        "Open the War Room to manage the active conflict.");
            }
            var truce = dev.otectus.mcakingdoms.core.conflict.ConflictLedger.truce(server, pA, pB);
            if (truce.isPresent()) {
                return ConflictRules.Decision.deny(
                        "realm.mcakingdoms.army.truce_active",
                        "A truce still prevents hostilities between these powers.",
                        "realm.mcakingdoms.army.next.wait_truce",
                        "Wait for the truce window to expire before marching.");
            }
        }
        String charterReasonKey = "";
        String charterFallback = "";
        if (defenderRealmId != null && isFriendlyOrChartered(s, attackerRealmId, defenderRealmId)) {
            charterReasonKey = "realm.mcakingdoms.army.charter_protected";
            charterFallback = "An active vassal charter forbids attacking this realm.";
        }
        Polity.Realm defenderRealm = defenderRealmId == null ? null : s.realms.get(defenderRealmId);
        Polity.Realm attackerRealm = attackerRealmId == null ? null : s.realms.get(attackerRealmId);
        boolean realmCapital = defenderRealm != null && targetSettlement != null && targetSettlement.equals(defenderRealm.capital);
        boolean defenderPlayerLed = defenderRealm != null && RealmService.playerLed(server, defenderRealm);
        boolean attackerPlayerLed = attackerRealm != null && RealmService.playerLed(server, attackerRealm);
        boolean defenderOnline = !defenderPlayerLed || isRealmDefenderOnline(server, s, defenderRealmId);
        ConflictRules.WarIntent intent = switch (mode) {
            case RAID -> ConflictRules.WarIntent.RAID;
            case VASSALIZE -> ConflictRules.WarIntent.VASSALIZE;
            case DEFEND -> ConflictRules.WarIntent.DEFEND;
            case CONQUER -> ConflictRules.WarIntent.OCCUPY;
        };
        return ConflictRules.offensive(
                server,
                new ConflictRules.PowerRef(attackerRealmId, "realm", attackerPlayerLed),
                targetSettlement,
                intent,
                charterReasonKey,
                charterFallback,
                realmCapital,
                defenderPlayerLed,
                defenderOnline);
    }

    public static boolean isFriendlyOrChartered(RealmState s, UUID realmA, UUID realmB) {
        if (s == null || realmA == null || realmB == null) return false;
        if (realmA.equals(realmB)) return true;
        Polity.Realm a = s.realms.get(realmA);
        Polity.Realm b = s.realms.get(realmB);
        if (a != null && realmB.equals(a.liege)) return true;
        if (b != null && realmA.equals(b.liege)) return true;
        for (Diplomacy.Charter c : s.charters.values()) {
            if (c.state != Diplomacy.CharterState.ACTIVE) continue;
            if ((realmA.equals(c.overlord) && realmB.equals(c.vassal))
                    || (realmB.equals(c.overlord) && realmA.equals(c.vassal))) {
                return true;
            }
        }
        return false;
    }

    static boolean isRealmDefenderOnline(MinecraftServer server, RealmState s, UUID realmId) {
        if (server == null || realmId == null) return true;
        for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
            if (sp.isSpectator() || sp.hasDisconnected()) continue;
            if (RealmService.officeRealms(server, sp.getUUID()).contains(realmId)
                    || RealmService.residenceRealms(sp).contains(realmId)
                    || RealmService.serviceRealms(server, sp.getUUID()).contains(realmId)) {
                return true;
            }
        }
        return false;
    }

    private static ArmyMode inferLegacyMode(RealmState s, UUID realm) {
        var mind = s.minds.get(realm);
        if (mind != null && mind.plan != null) {
            if (mind.plan.startsWith("vassalize:")) return ArmyMode.VASSALIZE;
            if (mind.plan.startsWith("raid:")) return ArmyMode.RAID;
        }
        return ArmyMode.CONQUER;
    }

    private static String inferLegacyGoal(RealmState s, UUID realm, ArmyMode mode) {
        if (mode == ArmyMode.DEFEND) return "defend";
        var mind = s.minds.get(realm);
        if (mind != null && mind.plan != null && mind.plan.startsWith("vassalize:")) {
            return "vassal:" + mind.plan.substring("vassalize:".length());
        }
        if (mode == ArmyMode.VASSALIZE) return "vassal:mcakingdoms:tributary";
        if (mode == ArmyMode.RAID) return "raid";
        return "occupy";
    }

    private static String defaultGoalForMode(ArmyMode mode) {
        return switch (mode) {
            case DEFEND -> "defend";
            case RAID -> "raid";
            case VASSALIZE -> "vassal:mcakingdoms:tributary";
            case CONQUER -> "occupy";
        };
    }

    /** MIG-08: migrates a pre-0.6.3 army without a saved goal/mode once from its realm's legacy mind.plan. */
    public static void ensureArmyGoal(RealmState s, Army a) {
        if (a == null) return;
        if (a.mode == null) {
            a.mode = a.target == null ? ArmyMode.DEFEND : inferLegacyMode(s, a.realm);
        }
        if (a.goal == null || a.goal.isBlank()) {
            a.goal = a.target == null ? "defend" : inferLegacyGoal(s, a.realm, a.mode);
        }
        if (a.requestedSize <= 0) {
            a.requestedSize = Math.max(1, a.roster.size() + a.units.size());
        }
        if (a.departed == null) {
            a.departed = new LinkedHashSet<>();
        }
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

    /** Starts the march: loaded soldiers enter travel custody toward the target's staging ground (SPEC-06 / LR-03). */
    static void march(MinecraftServer server, RealmState s, Army a, Effects fx) {
        ensureArmyGoal(s, a);
        var target = a.target == null ? null : McaKingdomsApi.get(server).getSettlement(a.target).orElse(null);
        if (target == null) return;
        BlockPos staging = target.anchor().offset(Math.max(24, target.radius() + 8), 0, 0);
        boolean anyMissing = false;
        for (UUID soldier : new ArrayList<>(a.roster)) {
            if (TravelService.inTransit(s, soldier) || a.departed.contains(soldier)) continue;
            Person p = s.people.get(soldier);
            if (p == null) continue;
            ServerLevel level = TravelService.level(server, p.lastDimension);
            Entity e = level == null ? null : level.getEntity(soldier);
            if (!(e instanceof Mob mob)) {
                anyMissing = true;
                continue;
            }
            if (e.blockPosition().distSqr(staging) < 48 * 48) {
                a.departed.add(soldier);
                fx.changed();
                continue;
            }
            Travel t = new Travel();
            t.person = soldier;
            t.operation = a.id;
            t.dimension = target.dimension().location().toString();
            t.destination = staging.asLong();
            t.arriveAt = s.clock + Math.max(600, (long) (Math.sqrt(e.blockPosition().distSqr(staging)) / 0.12));
            t.reason = "march:" + a.id;
            TravelService.journal(s, t, mob);
            a.departed.add(soldier);
            fx.later(srv -> TravelService.leave(mob));
            fx.changed();
        }
        if (anyMissing) {
            if (a.readySince <= 0L) a.readySince = s.clock;
            if (s.clock - a.readySince < HOME_LOAD_WINDOW_TICKS) {
                holdHomeTicket(server, a.realm, a.home, s.clock);
            } else {
                // Window elapsed: drop soldiers that were never found and release their leases cleanly.
                releaseHomeTicket(server, a.realm);
                for (var it = a.roster.iterator(); it.hasNext(); ) {
                    UUID soldier = it.next();
                    if (!a.departed.contains(soldier) && !TravelService.inTransit(s, soldier)) {
                        it.remove();
                        a.missing++;
                        Person p = s.people.get(soldier);
                        if (p != null) {
                            if (p.status == PersonStatus.SOLDIER) p.status = PersonStatus.RESIDENT;
                            if (a.id.equals(p.lease)) { p.lease = null; p.leaseKind = ""; }
                        }
                        fx.changed();
                    }
                }
            }
        } else {
            releaseHomeTicket(server, a.realm);
        }
        a.status = ArmyStatus.MARCHING;
    }

    /** True only when no soldier is still in transit AND at least one roster soldier or Recruits unit actually completed travel (LR-03). */
    public static boolean arrived(RealmState s, Army a) {
        if (a == null) return false;
        for (UUID soldier : a.roster) {
            if (TravelService.inTransit(s, soldier)) return false;
        }
        boolean anyDepartedPresent = false;
        if (a.departed != null) {
            for (UUID soldier : a.roster) {
                if (a.departed.contains(soldier)) {
                    anyDepartedPresent = true;
                    break;
                }
            }
        }
        return anyDepartedPresent || !a.units.isEmpty();
    }

    public static int minimumMarchSize(Army a) {
        int req = Math.max(1, a.requestedSize > 0 ? a.requestedSize : (a.roster.size() + a.units.size()));
        return req <= 1 ? 1 : Math.max(2, req / 2);
    }

    /** Each pass: muster, equip, march, wait for admission, fight, retreat or demobilize. */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        expireHomeTickets(server, s.clock);
        boolean peaceful = peacefulVeto(server);
        if (!RealmConfig.get(RealmConfig.ARMIES, true) && !peaceful) return;
        boolean civicOn = RealmConfig.enabled() && RealmConfig.get(RealmConfig.ARMIES, true) && !peaceful;
        if (!civicOn && s.armies.isEmpty()) return;
        for (Army a : new ArrayList<>(s.armies.values())) {
            ensureArmyGoal(s, a);
            if (!civicOn && a.status != ArmyStatus.DISBANDED && a.status != ArmyStatus.RETREATING && a.status != ArmyStatus.DEMOBILIZING) {
                orderHome(s, a);
                fx.changed();
            }
            for (var it = a.roster.iterator(); it.hasNext(); ) {
                UUID id = it.next();
                Person p = s.people.get(id);
                if (p == null || p.status == PersonStatus.DECEASED || p.status == PersonStatus.CAPTIVE) {
                    it.remove();
                    a.departed.remove(id);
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
                        a.readySince = s.clock;
                        if (a.target == null || a.target.equals(a.home)) {
                            a.mode = ArmyMode.DEFEND;
                            a.goal = "defend";
                            a.status = ArmyStatus.READY;
                        } else {
                            a.status = ArmyStatus.MARCHING;
                        }
                        fx.changed();
                    } else if (s.clock - a.createdAt > 3 * RealmState.DAY) {
                        demobilize(s, a, "realm.mcakingdoms.army.lapsed", fx);
                    }
                }
                case MARCHING -> {
                    if (a.target == null) { a.status = ArmyStatus.READY; fx.changed(); break; }
                    if (a.event == null && s.clock - a.createdAt > 3 * RealmState.DAY) {
                        releaseHomeTicket(server, a.realm);
                        demobilize(s, a, "realm.mcakingdoms.army.lapsed", fx);
                        break;
                    }
                    march(server, s, a, fx);
                    int activeCount = a.roster.size() + a.units.size();
                    if (activeCount < minimumMarchSize(a)) {
                        releaseHomeTicket(server, a.realm);
                        demobilize(s, a, "realm.mcakingdoms.army.below_minimum", fx);
                        break;
                    }
                    if (arrived(s, a) && a.event == null) {
                        var target = McaKingdomsApi.get(server).getSettlement(a.target).orElse(null);
                        UUID defender = s.sovereignty.get(a.target);
                        if (target == null || defender == null) {
                            demobilize(s, a, "realm.mcakingdoms.army.target_gone", fx);
                            break;
                        }
                        // Friendly/allied/vassal target -> station defensively; NEVER create a siege (LR-06).
                        if (a.mode == ArmyMode.DEFEND || isFriendlyOrChartered(s, a.realm, defender)) {
                            a.mode = ArmyMode.DEFEND;
                            a.goal = "defend";
                            a.status = ArmyStatus.READY;
                            fx.changed();
                            break;
                        }
                        // Re-check shared protection rules on arrival (SPEC-06 / LR-19).
                        ConflictRules.Decision arrivalCheck = checkOffensiveProtection(server, s, a.realm, a.target, a.mode);
                        if (!arrivalCheck.allowed()) {
                            demobilize(s, a, arrivalCheck.reasonKey(), fx);
                            break;
                        }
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
                    // Rations: an army waiting in the field eats from home stores each day (occupation garrisons are fed by OccupationService).
                    boolean occupationGarrison = s.occupations.values().stream().anyMatch(occ -> a.id.equals(occ.garrisonArmy));
                    if (!occupationGarrison && s.clock >= a.rationedUntil) { ration(s, a); a.rationedUntil = s.clock + RealmState.DAY; fx.changed(); }
                }
                case ENGAGED -> battle(server, s, a, fx);
                case RETREATING, DEMOBILIZING -> returnHome(server, s, a, fx);
                default -> { }
            }
        }
        s.armies.values().removeIf(a -> a.status == ArmyStatus.DISBANDED && s.clock - a.createdAt > 30 * RealmState.DAY);
    }

    /** The political consequence frozen into the battle at preparation, owned by this army (SPEC-06 / LR-04 / MIG-08). */
    public static String consequence(RealmState s, Army a) {
        ensureArmyGoal(s, a);
        return a.goal;
    }

    static void ration(RealmState s, Army a) {
        int need = a.roster.size() * 6;
        if (need <= 0) return;
        int eaten = 0;
        // SPEC-11: an overlord DEFEND garrison stationed in a vassal town may use vassal stores above subsistenceDays.
        if (a.mode == ArmyMode.DEFEND && a.target != null) {
            var chOpt = DiplomacyService.storeUseCharter(s, a.realm, a.target);
            if (chOpt.isPresent()) {
                var life = s.life.get(a.target);
                int dailyNeed = life == null ? 12 : Math.max(1, PopulationService.dailyNutrition(life));
                double foodDays = PopulationService.foodDays(s, a.target);
                double spareDays = foodDays - chOpt.get().clauses.subsistenceDays;
                if (spareDays > 0) {
                    int allowed = Math.min(need, (int) Math.floor(spareDays * dailyNeed));
                    if (allowed > 0) {
                        eaten += PopulationService.consumeFood(s, a.target, a.realm, allowed);
                    }
                }
            }
        }
        if (eaten < need) {
            eaten += PopulationService.consumeFood(s, a.home, a.realm, need - eaten);
        }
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
        for (Army d : s.armies.values()) {
            if (d.status == ArmyStatus.DISBANDED) continue;
            boolean defending = defender != null && (defender.equals(d.realm)
                    || (d.mode == ArmyMode.DEFEND && isFriendlyOrChartered(s, defender, d.realm)
                    && (Objects.equals(d.target, a.target) || Objects.equals(d.home, a.target))));
            if (defending) {
                defenderSoldiers.addAll(d.roster);
                defenderSoldiers.addAll(d.units.keySet());
            }
        }
        for (LivingEntity le : level.getEntitiesOfClass(LivingEntity.class, box, x -> x.isAlive() && !(x instanceof net.minecraft.world.entity.player.Player))) {
            if (a.roster.contains(le.getUUID()) || a.units.containsKey(le.getUUID())) continue;
            boolean guard = le instanceof Villager v && BuiltInRegistries.VILLAGER_PROFESSION.getKey(v.getVillagerData().getProfession()).getPath().matches("guard|archer");
            if (guard || defenderSoldiers.contains(le.getUUID()) || (le instanceof net.minecraft.world.entity.animal.IronGolem golem && !golem.isPlayerCreated())) defenders.add(le);
        }
        // Fighting non-spectator players affiliated with the defender count as defenders in range (SPEC-06).
        List<ServerPlayer> playerDefenders = new ArrayList<>();
        if (defender != null) {
            for (ServerPlayer sp : level.getEntitiesOfClass(ServerPlayer.class, box,
                    p -> p.isAlive() && !p.isSpectator() && !p.hasDisconnected())) {
                if (RealmService.residenceRealms(sp).contains(defender)
                        || RealmService.officeRealms(server, sp.getUUID()).contains(defender)
                        || RealmService.serviceRealms(server, sp.getUUID()).contains(defender)
                        || isAlliedPlayer(server, s, sp, defender)) {
                    playerDefenders.add(sp);
                }
            }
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
        boolean defendersNear = defenders.stream().anyMatch(d -> d.blockPosition().distSqr(center) <= 24 * 24)
                || playerDefenders.stream().anyMatch(p -> p.blockPosition().distSqr(center) <= 24 * 24);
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
        if (defender != null) {
            weariness(s, defender, e.tallies.getOrDefault("defender_dead", 0));
            if (!won) {
                PopulationService.adjustLegitimacyOnce(s, defender, "defend:" + e.id, 3);
            }
        }
        EventGate.resolve(s, e, outcome, fx);
        Polity.Occupation established = a.target == null ? null : s.occupations.get(a.target);
        if (established != null && a.id.equals(established.garrisonArmy)) {
            a.mode = ArmyMode.DEFEND;
            a.goal = "defend";
            a.status = ArmyStatus.READY;
            a.event = null;
        } else {
            a.status = ArmyStatus.RETREATING;
            a.event = null;
            a.target = null;
        }
    }

    private static boolean isAlliedPlayer(MinecraftServer server, RealmState s, ServerPlayer sp, UUID defender) {
        for (UUID r : RealmService.officeRealms(server, sp.getUUID())) {
            if (isFriendlyOrChartered(s, r, defender)) return true;
        }
        for (UUID r : RealmService.residenceRealms(sp)) {
            if (isFriendlyOrChartered(s, r, defender)) return true;
        }
        return false;
    }

    static void occupy(RealmState s, Army a, MajorEvent e) {
        int total = a.roster.size() + a.units.size();
        int garrisonCount = Math.max(1, (int) Math.ceil(total / 3.0));
        Polity.Occupation o = new Polity.Occupation();
        o.settlement = a.target;
        o.occupier = a.realm;
        o.event = e.id;
        o.since = s.clock;
        o.startedDay = s.day();
        o.lastPassDay = s.day();
        o.garrison = garrisonCount;
        if (total > 0) {
            if (garrisonCount >= total) {
                o.garrisonArmy = a.id;
            } else {
                Army g = new Army();
                g.id = UUID.randomUUID();
                g.realm = a.realm;
                g.home = a.home;
                g.target = a.target;
                g.mode = ArmyMode.DEFEND;
                g.goal = "defend";
                g.status = ArmyStatus.READY;
                g.doctrine = a.doctrine;
                g.requestedSize = garrisonCount;
                g.createdAt = s.clock;
                g.readySince = s.clock;
                g.rationedUntil = s.clock + RealmState.DAY;
                int remaining = garrisonCount;
                for (var it = a.roster.iterator(); it.hasNext() && remaining > 0; ) {
                    UUID soldier = it.next();
                    it.remove();
                    remaining--;
                    g.roster.add(soldier);
                    if (a.departed.remove(soldier)) g.departed.add(soldier);
                    List<Stack> kit = a.issued.remove(soldier);
                    if (kit != null) g.issued.put(soldier, kit);
                    String prevProf = a.previousProfession.remove(soldier);
                    if (prevProf != null) g.previousProfession.put(soldier, prevProf);
                    Person p = s.people.get(soldier);
                    if (p != null && a.id.equals(p.lease)) p.lease = g.id;
                }
                for (var it = a.units.entrySet().iterator(); it.hasNext() && remaining > 0; ) {
                    var entry = it.next();
                    it.remove();
                    remaining--;
                    g.units.put(entry.getKey(), entry.getValue());
                }
                s.armies.put(g.id, g);
                o.garrisonArmy = g.id;
            }
        }
        s.occupations.put(a.target, o);
        var life = s.life.get(a.target);
        if (life != null) PopulationService.raise(s, life, GrievanceKind.OCCUPATION, 30, s.realms.get(a.realm).name);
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
