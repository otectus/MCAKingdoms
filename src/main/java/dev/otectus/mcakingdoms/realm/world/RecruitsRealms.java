package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.realm.model.Companions;
import dev.otectus.mcakingdoms.realm.model.Conflict;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.Polity;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.fml.ModList;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Living Realms and Recruits (docs/Living-Realms-Companion-Contracts.md, Recruits). One executor per unit: a Recruits
 * soldier lent to a realm army stays under Recruits' command (its AI, its orders, its own simulated travel); Kingdoms
 * counts it for presence and holding in an admitted battle and records its death as a casualty, and never moves, targets
 * or packs it into Kingdoms' travel custody.
 *
 * <ul>
 *   <li><b>Recruits 1.15.2 and later:</b> a realm official lends their own soldiers to a realm army, and takes them back.</li>
 *   <li><b>Recruits 1.16 (governor module {@code mcakingdoms:realm}, when Recruits publishes {@code api.governor}):</b> a
 *   Recruits claim whose Governor works for an official of the realm governing the settlement at the claim's centre is
 *   bound to that settlement. The realm asks the Governor to hire the soldiers its armies still want (Recruits pays from
 *   its treasury within its daily budget, and the hired units join the army), an official moves realm money into the
 *   Governor's treasury as a durable custody transfer, and the Governor's daily report carries the realm's lines. A
 *   claim conquered in Recruits ends the binding and is recorded as a loss with a grievance; it never moves a settlement's
 *   sovereignty by itself. Recruits claims, and so this module, exist only in the Overworld.</li>
 * </ul>
 */
public final class RecruitsRealms {
    private RecruitsRealms() {
    }

    static final String UNITS = "dev.otectus.mcakingdoms.compat.recruits.RecruitsUnits";
    static final String GOVERNOR_API = "com.talhanation.recruits.api.governor.GovernorModules";
    static final String GOVERNOR_MODULE = "dev.otectus.mcakingdoms.compat.recruits.governor.KingdomsGovernorModule";
    static final int LEND_RADIUS = 16;
    private static UnitPort port;
    private static boolean governor;
    private static String unavailable = "Recruits is not installed";

    public static synchronized void install() {
        if (port != null || ModList.get() == null || !ModList.get().isLoaded("recruits")) return;
        try {
            port = (UnitPort) Class.forName(UNITS).getConstructor().newInstance();
            unavailable = "";
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            unavailable = "the installed Recruits has no usable soldier entity (" + failure + ")";
            LogUtils.getLogger().warn("[MCA: Kingdoms] Recruits units are unavailable for realm armies: {}", unavailable);
            return;
        }
        try {
            Class.forName(GOVERNOR_API, false, RecruitsRealms.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError absent) {
            return; // Recruits 1.15.x: no governor module API; lending still works.
        }
        try {
            Class.forName(GOVERNOR_MODULE).getMethod("register").invoke(null);
            governor = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] Recruits publishes api.governor, but the realm governor module could not register: {}", failure.toString());
        }
    }

    public static void installForTests(UnitPort test, boolean governorModule) {
        port = test;
        governor = governorModule;
        unavailable = test == null ? "no provider" : "";
    }

    public static Optional<UnitPort> port() {
        return Optional.ofNullable(port);
    }

    public static boolean governorModule() {
        return governor;
    }

    public static String status(MinecraftServer server) {
        if (port == null) return unavailable;
        long claims = server == null ? 0 : RealmService.state(server).governedClaims.values().stream().filter(c -> "BOUND".equals(c.state)).count();
        return port.provider() + ": lent units in realm armies" + (governor ? "; governor module mcakingdoms:realm (" + claims + " bound claim(s), Overworld only)"
                : "; no governor module (needs Recruits with api.governor, 1.16+)");
    }

    static Stores.Refusal refuse(String key, String text, Object... args) {
        return new Stores.Refusal(key, text, args);
    }

    // ---- lending (any supported Recruits) --------------------------------------------------------------------------------

    /** Lends the player's own soldiers within 16 blocks to a realm army; returns how many joined. */
    public static int lend(ServerPlayer player, UUID armyId) {
        UnitPort p = port().orElseThrow(() -> refuse("realm.mcakingdoms.recruits.unavailable", "Recruits units are unavailable: %s", unavailable));
        MinecraftServer server = player.getServer();
        var army = RealmService.state(server).armies.get(armyId);
        if (army == null) throw refuse("realm.mcakingdoms.army.none", "There is no such army.");
        RealmService.require(server, army.realm, player, Polity.Power.MILITARY);
        List<UnitPort.Unit> units = p.ownedNear(player.serverLevel(), player.getUUID(), player.blockPosition(), LEND_RADIUS);
        if (units.isEmpty()) throw refuse("realm.mcakingdoms.recruits.none_near", "None of your Recruits soldiers stand within 16 blocks.");
        return RealmService.store(server).commit(server, "recruits-lend", s -> {
            var a = s.armies.get(armyId);
            if (a.status == Conflict.ArmyStatus.DISBANDED || a.status == Conflict.ArmyStatus.RETREATING || a.status == Conflict.ArmyStatus.DEMOBILIZING)
                throw refuse("realm.mcakingdoms.recruits.army_closed", "That army is going home and takes no more soldiers.");
            int added = 0;
            for (UnitPort.Unit u : units) {
                if (lentElsewhere(s, u.id(), armyId)) continue;
                if (a.units.putIfAbsent(u.id(), "recruits|" + player.getUUID()) == null) added++;
            }
            if (added > 0) {
                s.companionCounters.merge("recruits.lent", (long) added, Long::sum);
                s.news(a.realm, "realm.mcakingdoms.news.recruits_lent", Conflict.Visibility.REALM, "lend|" + armyId + "|" + s.clock, player.getGameProfile().getName(), added);
            }
            return added;
        });
    }

    static boolean lentElsewhere(RealmState s, UUID unit, UUID army) {
        for (var a : s.armies.values()) if (!a.id.equals(army) && a.units.containsKey(unit) && a.status != Conflict.ArmyStatus.DISBANDED) return true;
        return false;
    }

    /** Takes the player's lent soldiers back from an army (always allowed for the owner). */
    public static int recall(ServerPlayer player, UUID armyId) {
        MinecraftServer server = player.getServer();
        String tag = "recruits|" + player.getUUID();
        return RealmService.store(server).commit(server, "recruits-recall", s -> {
            var a = s.armies.get(armyId);
            if (a == null) throw refuse("realm.mcakingdoms.army.none", "There is no such army.");
            int before = a.units.size();
            a.units.values().removeIf(tag::equals);
            return before - a.units.size();
        });
    }

    // ---- governor module (Recruits 1.16) -------------------------------------------------------------------------------

    /** How many soldiers an army should still ask a bound Governor to hire (an official's order). */
    public static void want(ServerPlayer player, UUID armyId, int count) {
        if (!governor) throw refuse("realm.mcakingdoms.recruits.no_governor", "Hiring through a Governor needs Recruits with the governor module (1.16 or later).");
        MinecraftServer server = player.getServer();
        var army = RealmService.state(server).armies.get(armyId);
        if (army == null) throw refuse("realm.mcakingdoms.army.none", "There is no such army.");
        RealmService.require(server, army.realm, player, Polity.Power.MILITARY);
        RealmService.store(server).commit(server, "recruits-want", s -> { s.armies.get(armyId).recruitsWanted = Math.max(0, Math.min(64, count)); return null; });
    }

    /** Asks for {@code amount} (realm minor units) to be moved into the bound Governor's treasury at its next interval. */
    public static void fund(ServerPlayer player, UUID claim, long amount) {
        MinecraftServer server = player.getServer();
        var bound = RealmService.state(server).governedClaims.get(claim);
        if (bound == null || !"BOUND".equals(bound.state)) throw refuse("realm.mcakingdoms.recruits.no_claim", "That Recruits claim is not bound to a realm.");
        RealmService.require(server, bound.realm, player, Polity.Power.APPROPRIATE);
        RealmService.store(server).commit(server, "recruits-fund", s -> {
            var c = s.governedClaims.get(claim);
            c.fundPending = Math.max(0, Math.min(1_000_000L, c.fundPending + amount));
            return null;
        });
    }

    /**
     * Binds (or keeps, or ends) a claim's tie to the realm settlement at its centre: the Governor's owner must hold an
     * office of the realm that governs that settlement. Returns the binding when bound.
     */
    public static Optional<Companions.GovernedClaim> bind(MinecraftServer server, UUID claim, String name, UUID owner, BlockPos center) {
        ServerLevel overworld = server.overworld();
        var settlement = overworld.isLoaded(center) ? RealmService.settlementAt(overworld, center) : Optional.<dev.otectus.mcakingdoms.api.SettlementView>empty();
        var realm = settlement.flatMap(v -> RealmService.realmOf(server, v.id()));
        boolean official = owner != null && realm.isPresent() && RealmService.officeRealms(server, owner).contains(realm.get().id);
        var current = RealmService.state(server).governedClaims.get(claim);
        if (!official) {
            if (current != null && "BOUND".equals(current.state) && overworld.isLoaded(center)) {
                RealmService.store(server).commit(server, "governor-unbind", s -> {
                    var c = s.governedClaims.get(claim);
                    c.state = "UNBOUND";
                    c.reason = realm.isEmpty() ? "no realm settlement at the claim's centre" : "the Governor's owner holds no office of the realm";
                    return null;
                });
            }
            return Optional.empty();
        }
        UUID realmId = realm.get().id, settlementId = settlement.get().id();
        if (current != null && "BOUND".equals(current.state) && realmId.equals(current.realm) && settlementId.equals(current.settlement) && owner.equals(current.owner))
            return Optional.of(current);
        return Optional.of(RealmService.store(server).commit(server, "governor-bind", s -> {
            var c = s.governedClaims.computeIfAbsent(claim, k -> new Companions.GovernedClaim());
            c.claim = claim;
            c.realm = realmId;
            c.settlement = settlementId;
            c.owner = owner;
            c.name = name == null ? "" : name;
            c.state = "BOUND";
            c.reason = "";
            c.boundAt = s.clock;
            s.companionCounters.merge("recruits.claims_bound", 1L, Long::sum);
            return c;
        }));
    }

    /** Armies of the bound settlement that still want soldiers, with how many. */
    public static Map<UUID, Integer> hiresWanted(MinecraftServer server, UUID claim) {
        Map<UUID, Integer> out = new LinkedHashMap<>();
        RealmState s = RealmService.state(server);
        var c = s.governedClaims.get(claim);
        if (c == null || !"BOUND".equals(c.state)) return out;
        for (var a : s.armies.values())
            if (c.settlement.equals(a.home) && a.realm.equals(c.realm) && a.recruitsWanted > 0
                    && (a.status == Conflict.ArmyStatus.MUSTERING || a.status == Conflict.ArmyStatus.READY)) out.put(a.id, a.recruitsWanted);
        return out;
    }

    /** A Governor hired a unit for an army: it joins the army (executed by Recruits) and the army wants one fewer. */
    public static void hired(MinecraftServer server, UUID claim, UUID armyId, UUID unit, UUID owner) {
        try {
            RealmService.store(server).commit(server, "governor-hired", s -> {
                var a = s.armies.get(armyId);
                var c = s.governedClaims.get(claim);
                if (a == null || a.status == Conflict.ArmyStatus.DISBANDED) return null;
                if (a.units.putIfAbsent(unit, "recruits|" + owner) == null) {
                    a.recruitsWanted = Math.max(0, a.recruitsWanted - 1);
                    if (c != null) c.hired++;
                    s.companionCounters.merge("recruits.hired", 1L, Long::sum);
                }
                return null;
            });
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] A unit a Governor hired for realm army {} could not be recorded ({}); it stays the owner's own soldier", armyId, failure.toString());
        }
    }

    /**
     * Moves pending realm money into the Governor's treasury chest (loaded, server thread): coins of the Recruits currency
     * item only, as one durable custody transfer confirmed by the next Overworld save. Returns the minor units moved.
     */
    public static long transferFunds(MinecraftServer server, UUID claim, BlockPos treasury, String currencyItem) {
        ServerLevel overworld = server.overworld();
        if (treasury == null || !overworld.isLoaded(treasury) || WorldContainers.at(overworld, treasury) == null) return 0;
        RealmState state = RealmService.state(server);
        var c = state.governedClaims.get(claim);
        if (c == null || !"BOUND".equals(c.state) || c.fundPending <= 0) return 0;
        var currency = state.currencyOf(c.realm);
        var denomination = currency.denominations.stream().filter(d -> d.item.equals(currencyItem) && d.nbt.isEmpty()).findFirst().orElse(null);
        if (denomination == null) return 0;
        UUID id = UUID.randomUUID();
        List<Stack> goods = RealmService.store(server).commit(server, "governor-fund", s -> {
            var gc = s.governedClaims.get(claim);
            Economy.Store store = RealmService.treasury(s, gc.realm).orElse(null);
            if (store == null) return List.<Stack>of();
            long coins = Math.min(gc.fundPending / denomination.value, Stack.countItem(Stores.available(store), currencyItem));
            coins = Math.min(coins, 27L * 64);
            if (coins <= 0) return List.<Stack>of();
            List<Stack> move = List.of(denomination.stack(coins));
            Stores.take(store, move);
            Companions.CustodyTransfer t = new Companions.CustodyTransfer();
            t.id = id;
            t.direction = "IN";
            t.store = store.id;
            t.dimension = Level.OVERWORLD.location().toString();
            t.containers.add(treasury.asLong());
            t.goods = new ArrayList<>(move);
            t.at = s.clock;
            s.custodyTransfers.put(id, t);
            gc.fundPending -= coins * denomination.value;
            gc.funded += coins * denomination.value;
            s.record(gc.realm, Economy.LedgerKind.APPROPRIATION, "treasury", "Recruits Governor " + gc.name, move, coins * denomination.value, currency.id, claim, "garrison funding");
            return move;
        });
        if (goods.isEmpty()) return 0;
        List<Stack> left = WorldContainers.insert(overworld, List.of(treasury), goods);
        if (!left.isEmpty()) {
            RealmService.store(server).commit(server, "governor-fund-refund", s -> {
                var t = s.custodyTransfers.get(id);
                var back = t == null ? null : s.stores.get(t.store);
                if (t == null || back == null || t.state != Companions.TransferState.PENDING) return null;
                Stack.remove(t.goods, left);
                Stores.put(back, left);
                var gc = s.governedClaims.get(claim);
                long refunded = Stack.totalCount(left) * denomination.value;
                if (gc != null) { gc.funded -= refunded; gc.fundPending += refunded; }
                t.detail = "treasury chest full: part refunded";
                return null;
            });
        }
        return (Stack.totalCount(goods) - Stack.totalCount(left)) * denomination.value;
    }

    /** A bound claim was conquered in Recruits: the binding ends, the loss is news and a grievance; sovereignty is untouched. */
    public static void lost(MinecraftServer server, UUID claim, UUID newOwner) {
        var c = RealmService.state(server).governedClaims.get(claim);
        if (c == null || !"BOUND".equals(c.state)) return;
        try {
            RealmService.store(server).commit(server, "governor-lost", s -> {
                var gc = s.governedClaims.get(claim);
                gc.state = "LOST";
                gc.reason = "claim conquered" + (newOwner == null ? "" : " by " + RealmService.personNameFromState(s, newOwner));
                var life = s.life.get(gc.settlement);
                if (life != null) PopulationService.grievance(s, life, Society.GrievanceKind.WAR_LOSSES, 20, "recruits claim lost");
                s.news(gc.realm, "realm.mcakingdoms.news.claim_lost", Conflict.Visibility.REALM, "claim-lost|" + claim + "|" + s.clock, gc.name);
                return null;
            });
        } catch (RuntimeException failure) {
            LogUtils.getLogger().warn("[MCA: Kingdoms] A conquered Recruits claim could not be recorded ({})", failure.toString());
        }
    }

    /** Lines for the Governor's daily report (at most three). */
    public static List<String> report(MinecraftServer server, UUID claim) {
        RealmState s = RealmService.state(server);
        var c = s.governedClaims.get(claim);
        List<String> out = new ArrayList<>();
        if (c == null || !"BOUND".equals(c.state)) return out;
        var realm = s.realms.get(c.realm);
        out.add("MCA: Kingdoms — serving " + (realm == null ? "?" : realm.name) + "; " + c.hired + " soldier(s) hired for realm armies");
        int wanted = hiresWanted(server, claim).values().stream().mapToInt(Integer::intValue).sum();
        if (wanted > 0) out.add("Realm armies still want " + wanted + " soldier(s)");
        if (c.fundPending > 0) out.add("Realm funding waiting for the treasury chest: " + c.fundPending);
        return out;
    }
}
