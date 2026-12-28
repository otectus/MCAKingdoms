package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Justice.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.phys.AABB;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Currency;

/**
 * The native civil-justice provider (handoff 10.5-10.6, 15.3). Warrants persist; responders act only on the real,
 * present player inside the realm's jurisdiction. Nobody is teleported on login, nobody is arrested in absentia, and debt
 * alone is never a death sentence: an arrest asks for surrender, detention needs a real valid cell, and every case keeps
 * routes to paying, appealing, surrendering and release. One custody record per person covers every legal reason.
 * With MCA: Crime installed, Crime keeps its own wanted and jail state; Kingdoms never writes it.
 */
public final class JusticeService {
    private JusticeService() {
    }

    /** A surrender demand made by a real guard to a present player (in memory: it is a moment, not a record). */
    record Demand(UUID warrant, UUID responder, long at) { }

    private static final Map<UUID, Demand> DEMANDS = new ConcurrentHashMap<>();
    private static final Set<UUID> PENDING_EXITS = ConcurrentHashMap.newKeySet();
    private static final long SURRENDER_WINDOW = 1200;

    public static void clear() {
        DEMANDS.clear();
        PENDING_EXITS.clear();
    }

    static void queueExit(UUID custodyId) {
        if (custodyId != null) PENDING_EXITS.add(custodyId);
    }

    static void flushExits(MinecraftServer server, RealmState s) {
        if (PENDING_EXITS.isEmpty()) return;
        for (UUID id : new ArrayList<>(PENDING_EXITS)) {
            Custody k = s.custody.get(id);
            PENDING_EXITS.remove(id);
            if (k != null) teleportOut(server, k);
        }
    }

    static void flushExits(MinecraftServer server, RealmState s, Effects fx) {
        if (PENDING_EXITS.isEmpty()) return;
        List<Custody> exits = new ArrayList<>();
        for (UUID id : new ArrayList<>(PENDING_EXITS)) {
            Custody k = s.custody.get(id);
            PENDING_EXITS.remove(id);
            if (k != null && k.cell != null) exits.add(k);
        }
        if (!exits.isEmpty()) fx.later(srv -> {
            for (Custody k : exits) teleportOut(srv, k);
        });
    }

    private static void teleportOut(MinecraftServer server, Custody k) {
        if (k.cell == null || k.dimension == null || k.dimension.isEmpty()) return;
        ServerLevel level = TravelService.level(server, k.dimension);
        if (level == null) return;
        Entity entity = k.player ? server.getPlayerList().getPlayer(k.person) : level.getEntity(k.person);
        if (entity == null || entity.level() != level) return;
        BlockPos cellPos = BlockPos.of(k.pos);
        if (entity.blockPosition().distSqr(cellPos) > 16) return;
        BlockPos exit = findExitOutsideLockup(server, level, cellPos, k.holderRealm);
        if (entity instanceof ServerPlayer sp) {
            sp.teleportTo(level, exit.getX() + 0.5, exit.getY(), exit.getZ() + 0.5, sp.getYRot(), sp.getXRot());
        } else {
            entity.teleportTo(exit.getX() + 0.5, exit.getY(), exit.getZ() + 0.5);
        }
    }

    private static BlockPos findExitOutsideLockup(MinecraftServer server, ServerLevel level, BlockPos cellPos, UUID holderRealm) {
        for (int radius = 3; radius <= 8; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    for (int dy = -2; dy <= 3; dy++) {
                        BlockPos candidate = cellPos.offset(dx, dy, dz);
                        if (!SafeGround.isSafeStand(level, candidate)) continue;
                        if (level.canSeeSky(candidate.above()) || !level.getBlockState(candidate.above(2)).blocksMotion()) {
                            return candidate;
                        }
                    }
                }
            }
        }
        var realm = holderRealm == null ? null : RealmService.state(server).realms.get(holderRealm);
        if (realm != null && realm.capital != null) {
            var anchor = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).getSettlement(realm.capital)
                    .filter(v -> v.dimension().equals(level.dimension()))
                    .map(v -> SafeGround.find(level, v.anchor(), 4).orElse(v.anchor())).orElse(null);
            if (anchor != null) return anchor;
        }
        return SafeGround.find(level, cellPos, 6).orElse(cellPos.offset(4, 1, 0));
    }

    // ---- release ------------------------------------------------------------------------------------------------------

    public static void release(RealmState s, Custody k, String why) {
        if (!RealmService.active(k)) return;
        k.status = CustodyStatus.RELEASED;
        k.endedAt = s.clock;
        k.history.add(s.clock + " released: " + why);
        if (k.cell != null) {
            Cell cell = s.cells.get(k.cell);
            if (cell != null && k.person.equals(cell.occupant)) cell.occupant = null;
            queueExit(k.id);
        }
        var p = s.people.get(k.person);
        if (p != null && p.status == Society.PersonStatus.CAPTIVE) p.status = Society.PersonStatus.RESIDENT;
        if (!"realm.mcakingdoms.custody.release.rescued".equals(why)) {
            CovertService.custodyLost(s, k, new Effects());
        }
        if (k.player) Fiscal.notice(s, k.person, k.holderRealm, "realm.mcakingdoms.notice.released", k.id);
        else s.news(k.homeRealm, "realm.mcakingdoms.news.captive_released", Conflict.Visibility.PUBLIC, "release|" + k.id, k.name);
    }

    static void escaped(RealmState s, Custody k, String how) {
        if (!RealmService.active(k)) return;
        k.status = CustodyStatus.ESCAPED;
        k.endedAt = s.clock;
        k.history.add(s.clock + " escaped: " + how);
        if (k.cell != null) {
            Cell cell = s.cells.get(k.cell);
            if (cell != null && k.person.equals(cell.occupant)) cell.occupant = null;
            queueExit(k.id);
        }
        var p = s.people.get(k.person);
        if (p != null && p.status == Society.PersonStatus.CAPTIVE) p.status = Society.PersonStatus.RESIDENT;
        if (k.player && k.caseId != null) {
            var c = s.cases.get(k.caseId);
            if (c != null) { c.evasions++; c.history.add(s.clock + " escaped detention"); }
        }
        s.news(k.holderRealm, "realm.mcakingdoms.news.escape", Conflict.Visibility.REALM, "escape|" + k.id, k.name);
    }

    /**
     * Exact player-ransom price formula (SPEC-10 / LR-11):
     * {@code min(ceil(max(4, custody.ransom) * rank), 25% of captive realm treasury + 40)},
     * with rank = 1.0 resident, 1.5 official, 2.5 ruler.
     */
    public static long ransomPrice(RealmState s, Custody k) {
        if (k == null) return 4L;
        long base = Math.max(4L, k.ransom);
        double rank = 1.0D;
        Polity.Realm home = k.homeRealm == null ? null : s.realms.get(k.homeRealm);
        if (home != null && home.court.ruler != null && k.person != null && k.person.equals(home.court.ruler.id)) {
            rank = 2.5D;
        } else if (k.officeHeld != null && !k.officeHeld.isBlank()) {
            rank = 1.5D;
        }
        long scaled = (long) Math.ceil(base * rank);
        long homeTreasury = home == null ? 0L : RealmService.treasury(s, home.id)
                .map(tr -> Stores.availableMoney(tr, s.currencyOf(home.id))).orElse(0L);
        long cap = (homeTreasury / 4L) + 40L;
        return Math.max(4L, Math.min(scaled, cap));
    }

    /** A confirmed ransom or bail payment releases the captive once (inside the settling commit). Returns false if refunded. */
    static boolean releasePaymentConfirmed(MinecraftServer server, RealmState s, Economy.Store store, Economy.Unconfirmed u) {
        UUID custody = UUID.fromString(u.purpose.substring(u.purpose.indexOf(':') + 1));
        Custody k = s.custody.get(custody);
        Currency currency = s.currencyOf(store.realm);
        long paid = currency.value(u.goods);
        if (u.purpose.startsWith("BAIL:") && k != null && k.caseId != null) {
            s.record(store.realm, Economy.LedgerKind.RANSOM, "player:" + u.player, "treasury", u.goods, paid, currency.id, custody, u.purpose);
            var c = s.cases.get(k.caseId);
            var t = c == null ? null : s.taxpayers.get(c.taxpayer);
            if (t != null && paid > 0) {
                Fiscal.pay(s, t, paid, FiscalModel.PaymentSource.INVENTORY, u.operation, null);
                FiscalService.afterPayment(s, t);
            }
            if (!RealmService.active(k)) {
                s.corrections.add(s.clock + " bail-after-release custody=" + custody + " paid=" + paid);
                while (s.corrections.size() > RealmState.CORRECTIONS) s.corrections.remove(0);
                return true;
            }
            release(s, k, "realm.mcakingdoms.custody.release.bail");
            return true;
        }
        // SPEC-10 / LR-11: if captive already left or payment is short, NEVER keep payment — refund in full!
        long required = k == null ? Long.MAX_VALUE : ransomPrice(s, k);
        if (k == null || !RealmService.active(k) || k.basis == Basis.TAX_ARREST || paid < required) {
            String refundReason = (k == null || !RealmService.active(k))
                    ? "realm.mcakingdoms.notice.ransom_refund_released"
                    : "realm.mcakingdoms.notice.ransom_refund_short";
            refundRansomPayment(s, store, u, paid, currency, custody, refundReason);
            return false;
        }
        s.record(store.realm, Economy.LedgerKind.RANSOM, "player:" + u.player, "treasury", u.goods, paid, currency.id, custody, u.purpose);
        k.status = CustodyStatus.RANSOMED;
        k.endedAt = s.clock;
        k.history.add(s.clock + " ransomed for " + paid + " by player:" + u.player);
        if (k.cell != null) { Cell cell = s.cells.get(k.cell); if (cell != null && k.person.equals(cell.occupant)) cell.occupant = null; queueExit(k.id); }
        var p = s.people.get(k.person);
        if (p != null) p.status = Society.PersonStatus.RESIDENT;
        CovertService.custodyLost(s, k, new Effects());
        s.news(k.homeRealm != null ? k.homeRealm : store.realm, "realm.mcakingdoms.news.ransomed", Conflict.Visibility.PUBLIC, "ransom|" + k.id, k.name);
        if (u.player != null) {
            Fiscal.notice(s, u.player, store.realm, "realm.mcakingdoms.notice.ransom_paid", k.id, k.name, Long.toString(paid));
        }
        return true;
    }

    private static void refundRansomPayment(
            RealmState s, Economy.Store store, Economy.Unconfirmed u, long paid, Currency currency, UUID custody, String noticeKey) {
        // Move deposited coins back out of treasury into the payer's registered purse (or player escrow belongings store).
        Economy.Store target = null;
        if (u.player != null) {
            for (Economy.Store st : s.stores.values()) {
                if (st.ownerKind == Economy.OwnerKind.PLAYER && u.player.equals(st.owner) && st.kind == Economy.StoreKind.PURSE && !st.closed) {
                    target = st;
                    break;
                }
            }
            if (target == null) {
                UUID refundStoreId = RealmState.stableId("refund_purse", u.player.toString());
                target = s.stores.computeIfAbsent(refundStoreId, id -> {
                    Economy.Store st = new Economy.Store();
                    st.id = id;
                    st.kind = Economy.StoreKind.PURSE;
                    st.ownerKind = Economy.OwnerKind.PLAYER;
                    st.owner = u.player;
                    st.realm = store.realm;
                    st.name = "Ransom Refund";
                    st.slots = 54;
                    st.anchorPresent = false;
                    st.createdAt = s.clock;
                    return st;
                });
            }
        }
        if (target != null && Stack.contains(store.contents, u.goods) && Stores.fits(target, u.goods)) {
            Stack.remove(store.contents, u.goods);
            Stack.merge(target.contents, u.goods);
            s.record(store.realm, Economy.LedgerKind.REFUND, "treasury", "player:" + u.player, u.goods, paid, currency.id, custody, "ransom refunded: " + noticeKey);
        } else {
            s.corrections.add(s.clock + " ransom-refund-pending custody=" + custody + " paid=" + paid);
            while (s.corrections.size() > RealmState.CORRECTIONS) s.corrections.remove(0);
        }
        if (u.player != null) {
            Fiscal.notice(s, u.player, store.realm, noticeKey, custody, Long.toString(paid));
        }
    }

    // ---- cells ------------------------------------------------------------------------------------------------------

    /** A real cell: two blocks of standing room with a solid floor, closed on all four sides (walls, bars or a door). */
    public static boolean enclosed(ServerLevel level, BlockPos pos) {
        if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, pos)) return false;
        if (!level.getBlockState(pos.below()).isSolid()) return false;
        if (level.getBlockState(pos.above()).isSolid()) return false;
        for (var dir : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            BlockPos side = pos.relative(dir);
            var state = level.getBlockState(side);
            var up = level.getBlockState(side.above());
            boolean closed = state.isSolid() || state.getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock || state.getBlock() instanceof net.minecraft.world.level.block.DoorBlock;
            boolean closedUp = up.isSolid() || up.getBlock() instanceof net.minecraft.world.level.block.IronBarsBlock || up.getBlock() instanceof net.minecraft.world.level.block.DoorBlock;
            if (!closed || !closedUp) return false;
        }
        return true;
    }

    public static Cell registerCell(ServerPlayer player, ServerLevel level, BlockPos pos) {
        MinecraftServer server = player.getServer();
        var settlement = RealmService.settlementAt(level, pos).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.cell.outside", "A detention cell must be inside a recognized settlement."));
        var realm = RealmService.realmOf(server, settlement.id()).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.unenrolled", "This settlement is not enrolled in a realm yet."));
        if (!RealmService.can(server, realm.id, player.getUUID(), Polity.Power.DETAIN) && !RealmService.can(server, realm.id, player.getUUID(), Polity.Power.JUSTICE))
            throw new Stores.Refusal("realm.mcakingdoms.refusal.power", "You do not hold an office of this realm that may do this (%s).", "detain");
        BlockPos standing = pos.above();
        if (!enclosed(level, standing)) throw new Stores.Refusal("realm.mcakingdoms.cell.not_enclosed", "Place the cell marker on the floor of an enclosed space two blocks high, walled by solid blocks, bars or a door.");
        return RealmService.store(server).commit(server, "cell", s -> {
            String dim = level.dimension().location().toString();
            for (Cell c : s.cells.values()) if (c.pos == standing.asLong() && c.dimension.equals(dim)) { c.valid = true; return c; }
            Cell c = new Cell();
            c.id = UUID.randomUUID();
            c.realm = realm.id;
            c.settlement = settlement.id();
            c.dimension = dim;
            c.pos = standing.asLong();
            c.registeredBy = player.getGameProfile().getName();
            c.since = s.clock;
            s.cells.put(c.id, c);
            return c;
        });
    }

    public static void cellBroken(MinecraftServer server, ServerLevel level, BlockPos markerPos) {
        long standing = markerPos.above().asLong();
        String dim = level.dimension().location().toString();
        RealmState state = RealmService.state(server);
        if (state.cells.values().stream().noneMatch(c -> c.pos == standing && c.dimension.equals(dim))) return;
        RealmService.store(server).commit(server, "cell-broken", s -> {
            for (Cell c : s.cells.values()) {
                if (c.pos != standing || !c.dimension.equals(dim)) continue;
                c.valid = false;
                // A destroyed cell releases its occupant into a real escape outcome, never an invisible prisoner.
                for (Custody k : s.custody.values()) if (c.id.equals(k.cell) && RealmService.active(k)) escaped(s, k, "cell destroyed");
            }
            return null;
        });
    }

    static Optional<Cell> freeCell(RealmState s, UUID realm) {
        return freeCell(s, realm, null);
    }

    static Optional<Cell> freeCell(RealmState s, UUID realm, String preferredDimension) {
        if (preferredDimension != null && !preferredDimension.isEmpty()) {
            for (Cell c : s.cells.values())
                if (realm.equals(c.realm) && c.valid && c.occupant == null && preferredDimension.equals(c.dimension)) return Optional.of(c);
        }
        for (Cell c : s.cells.values()) if (realm.equals(c.realm) && c.valid && c.occupant == null) return Optional.of(c);
        return Optional.empty();
    }

    // ---- arrest -------------------------------------------------------------------------------------------------------

    /** A real responder near {@code player}: an MCA or vanilla guard-profession villager, an iron golem, or a realm soldier. */
    static Optional<Mob> responder(ServerPlayer player, RealmState s, UUID realm) {
        int range = RealmConfig.get(RealmConfig.ARREST_RANGE, 16);
        AABB box = player.getBoundingBox().inflate(range);
        Set<UUID> soldiers = new HashSet<>();
        for (var army : s.armies.values()) if (realm.equals(army.realm)) soldiers.addAll(army.roster);
        for (Entity e : player.serverLevel().getEntities(player, box, x -> x instanceof Mob && x.isAlive())) {
            if (e instanceof IronGolem golem && !golem.isPlayerCreated()) return Optional.of(golem);
            if (soldiers.contains(e.getUUID())) return Optional.of((Mob) e);
            if (e instanceof Villager v) {
                String prof = BuiltInRegistries.VILLAGER_PROFESSION.getKey(v.getVillagerData().getProfession()).getPath();
                if ((prof.equals("guard") || prof.equals("archer")) && player.hasLineOfSight(v)) return Optional.of(v);
            }
        }
        return Optional.empty();
    }

    /** Active arrest warrants against {@code player} in the realm whose jurisdiction they stand in. */
    static Optional<Warrant> arrestWarrant(RealmState s, UUID player, UUID realm) {
        for (Warrant w : s.warrants.values()) {
            if (w.kind == WarrantKind.ARREST && w.status == WarrantStatus.ACTIVE && w.provider.isEmpty() && player.equals(w.subject) && realm.equals(w.realm) && s.clock < w.expiresAt) {
                if (w.caseId != null && FiscalHoldService.isCaseHeld(s, s.cases.get(w.caseId))) continue;
                return Optional.of(w);
            }
        }
        return Optional.empty();
    }

    public static boolean outlaw(RealmState s, UUID player, UUID realm) {
        for (Outlaw o : s.outlaws.values()) if (player.equals(o.player) && realm.equals(o.realm) && o.status == OutlawStatus.ACTIVE) return true;
        return false;
    }

    static Component formatArrestDemand(Component guardName, String realmName) {
        return Component.empty()
                .append(guardName.copy())
                .append(": ")
                .append(Component.translatableWithFallback("realm.mcakingdoms.arrest.demand",
                        "In the name of %s, you are under a warrant for unpaid taxes. Surrender (Kingdom Tasks › Surrender to a warrant), pay what you owe, appeal, or leave the town.",
                        realmName).withStyle(ChatFormatting.GRAY));
    }

    /**
     * Each pass: players with an arrest warrant who stand in that realm's jurisdiction near a real responder are asked to
     * surrender; ignoring the demand for a minute while staying is resistance (recorded, and escalated; guards attack only
     * when forceful arrest is configured). Detained players who leave their cell have escaped.
     */
    static void pass(MinecraftServer server, RealmState s, Effects fx) {
        boolean arrestAllowed = RealmConfig.get(RealmConfig.ARREST, true);
        if (!arrestAllowed) {
            DEMANDS.clear();
        } else {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (player.isSpectator() || !player.isAlive()) continue;
                var realm = RealmService.realmAt(player.serverLevel(), player.blockPosition());
                if (realm.isEmpty()) { DEMANDS.remove(player.getUUID()); continue; }
                var ord = Fiscal.inForce(s, realm.get().id, s.clock).orElse(null);
                if (!LawPolicy.effective(ord).arrest()) { DEMANDS.remove(player.getUUID()); continue; }
                var warrant = arrestWarrant(s, player.getUUID(), realm.get().id);
                if (warrant.isEmpty() || detained(s, player.getUUID())) { DEMANDS.remove(player.getUUID()); continue; }
                var guard = responder(player, s, realm.get().id);
                Demand demand = DEMANDS.get(player.getUUID());
                if (guard.isEmpty()) continue;
                if (demand == null || !demand.warrant().equals(warrant.get().id)) {
                    DEMANDS.put(player.getUUID(), new Demand(warrant.get().id, guard.get().getUUID(), s.clock));
                    Component text = formatArrestDemand(guard.get().getDisplayName(), realm.get().name);
                    fx.later(srv -> { var p = srv.getPlayerList().getPlayer(player.getUUID()); if (p != null) p.sendSystemMessage(text); });
                } else if (s.clock - demand.at() > SURRENDER_WINDOW) {
                    DEMANDS.remove(player.getUUID());
                    var c = s.cases.get(warrant.get().caseId);
                    if (c != null && !c.resisted) {
                        c.resisted = true;
                        c.evasions++;
                        c.history.add(s.clock + " ignored a guard's lawful demand to surrender");
                        Fiscal.notice(s, player.getUUID(), realm.get().id, "realm.mcakingdoms.notice.resisted", c.id);
                        fx.changed();
                    }
                    if (RealmConfig.get(RealmConfig.FORCEFUL_ARREST, false)) {
                        UUID guardId = guard.get().getUUID();
                        fx.later(srv -> { var p = srv.getPlayerList().getPlayer(player.getUUID()); if (p != null && p.serverLevel().getEntity(guardId) instanceof Mob m) m.setTarget(p); });
                    }
                }
            }
        }
        // Detention: leaving the cell is escape; served terms end in release (always runs even when new arrests are off).
        for (Custody k : new ArrayList<>(s.custody.values())) {
            if (k.status != CustodyStatus.DETAINED || !k.provider.isEmpty()) continue; // MCA: Crime polices its own cells
            if (k.releaseAt >= 0 && s.clock >= k.releaseAt) {
                long maxAllowed = k.since + RealmConfig.get(RealmConfig.DETENTION_MAX_DAYS, 3) * RealmState.DAY;
                if (s.clock > maxAllowed + RealmState.DAY && k.holderRealm != null) {
                    var holder = s.realms.get(k.holderRealm);
                    if (holder != null && holder.capital != null) {
                        var life = s.life.get(holder.capital);
                        if (life != null) PopulationService.raise(s, life, Society.GrievanceKind.UNJUST_DETENTION, 10, "overdetained:" + k.id);
                        PopulationService.adjustLegitimacyOnce(s, holder.id, "unjust_detention:" + k.id, -3);
                    }
                }
                release(s, k, "realm.mcakingdoms.custody.release.served");
                fx.changed();
                continue;
            }
            Cell cell = k.cell == null ? null : s.cells.get(k.cell);
            if (cell == null || !cell.valid) { escaped(s, k, "no valid cell"); fx.changed(); continue; }
            ServerLevel level = TravelService.level(server, cell.dimension);
            if (level == null) continue;
            BlockPos at = BlockPos.of(cell.pos);
            if (!dev.otectus.mcakingdoms.settlement.LoadedChunks.ready(level, at)) continue;
            Entity entity = k.player ? server.getPlayerList().getPlayer(k.person) : level.getEntity(k.person);
            if (entity == null || entity.level() != level) {
                if (k.player && entity != null) { escaped(s, k, "left the dimension"); fx.changed(); }
                continue;
            }
            double distance = entity.position().distanceTo(net.minecraft.world.phys.Vec3.atBottomCenterOf(at));
            if (distance > 6) {
                if (k.player) { escaped(s, k, "left the cell"); fx.changed(); }
                else if (entity instanceof Mob mob) {
                    // Restraint: a captive who wandered is returned to their cell while it is loaded (guards are present).
                    fx.later(srv -> mob.teleportTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5));
                }
            }
        }
        escorts(server, s, fx);
        flushExits(server, s, fx);
        pruneCustodyHistory(s, fx);
    }

    /** Prunes finished custody records older than {@code law.custodyHistoryDays} when unreferenced (SPEC-10 / MIG-09). */
    static int pruneCustodyHistory(RealmState s, Effects fx) {
        int days = RealmConfig.get(RealmConfig.CUSTODY_HISTORY_DAYS, 30);
        long cutoff = s.clock - days * RealmState.DAY;
        if (cutoff <= 0 || s.custody.isEmpty()) return 0;
        int removed = 0;
        for (var it = s.custody.values().iterator(); it.hasNext() && removed < 32; ) {
            Custody k = it.next();
            if (RealmService.active(k)) continue;
            long finishedAt = k.endedAt >= 0 ? k.endedAt : (k.releaseAt >= 0 ? k.releaseAt : k.since);
            if (finishedAt >= cutoff) continue;
            if (k.caseId != null) {
                var c = s.cases.get(k.caseId);
                if (c != null && c.stage != FiscalModel.Stage.RESOLVED) continue;
            }
            if (k.cell != null) {
                Cell cell = s.cells.get(k.cell);
                if (cell != null && k.person != null && k.person.equals(cell.occupant)) continue;
            }
            if (k.belongings != null) {
                Economy.Store store = s.stores.get(k.belongings);
                if (store != null && !store.contents.isEmpty()) continue;
            }
            it.remove();
            removed++;
            if (fx != null) fx.changed();
        }
        return removed;
    }

    static boolean detained(RealmState s, UUID person) {
        return s.custody.values().stream().anyMatch(k -> k.person.equals(person) && RealmService.active(k));
    }

    /**
     * The player gives themselves up to an arrest warrant while inside its jurisdiction. Detention needs a free valid cell;
     * without one the warrant stays, the player is told why, and paying or appealing remains open. The player walks into
     * custody by their own action, so moving them into the cell is not a login teleport.
     */
    public static Custody surrender(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        var realm = RealmService.realmAt(player.serverLevel(), player.blockPosition()).orElseThrow(() ->
                new Stores.Refusal("realm.mcakingdoms.arrest.outside", "Surrender inside a settlement of the realm that issued the warrant."));
        Custody k = RealmService.store(server).commit(server, "surrender", s -> {
            Warrant w = arrestWarrant(s, player.getUUID(), realm.id).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.arrest.no_warrant", "No arrest warrant of this realm names you."));
            Cell cell = freeCell(s, realm.id, player.serverLevel().dimension().location().toString()).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.arrest.no_cell",
                    "This realm has no free valid cell, so you cannot be detained now. The warrant stays: you can pay, appeal or negotiate."));
            var c = s.cases.get(w.caseId);
            Custody custody = new Custody();
            custody.id = UUID.randomUUID();
            custody.person = player.getUUID();
            custody.player = true;
            custody.name = player.getGameProfile().getName();
            custody.holderRealm = realm.id;
            custody.basis = Basis.TAX_ARREST;
            custody.cell = cell.id;
            custody.dimension = cell.dimension;
            custody.pos = cell.pos;
            custody.captor = "warrant";
            custody.since = s.clock;
            custody.caseId = w.caseId;
            custody.releaseAmount = c == null ? 0 : Fiscal.outstanding(s, c);
            custody.releaseAt = s.clock + RealmConfig.get(RealmConfig.DETENTION_MAX_DAYS, 3) * RealmState.DAY;
            custody.reviewAt = custody.releaseAt;
            custody.history.add(s.clock + " surrendered to warrant " + w.id);
            cell.occupant = player.getUUID();
            w.status = WarrantStatus.EXECUTED;
            s.custody.put(custody.id, custody);
            Fiscal.notice(s, player.getUUID(), realm.id, "realm.mcakingdoms.notice.detained", custody.id, Long.toString(custody.releaseAmount), Long.toString(custody.releaseAt / RealmState.DAY + 1));
            return custody;
        });
        DEMANDS.remove(player.getUUID());
        BlockPos at = BlockPos.of(k.pos);
        ServerLevel targetLevel = Optional.ofNullable(TravelService.level(server, k.dimension)).orElse(player.serverLevel());
        player.teleportTo(targetLevel, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, player.getYRot(), player.getXRot());
        return k;
    }

    // ---- captives and escorts (kidnapping, rescue, war prisoners) ------------------------------------------------------

    /** Establishes custody of an NPC (war prisoner, kidnapped official) escorted by a player toward a realm's cell. */
    public static Custody capture(RealmState s, UUID person, String name, UUID holderRealm, UUID homeRealm, UUID homeSettlement, Basis basis, UUID escort, UUID mission, UUID event) {
        for (Custody existing : s.custody.values())
            if (existing.person.equals(person) && RealmService.active(existing)) throw new Stores.Refusal("realm.mcakingdoms.custody.already", "That person is already held.");
        Custody k = new Custody();
        k.id = UUID.randomUUID();
        k.person = person;
        k.name = name;
        k.holderRealm = holderRealm;
        k.homeRealm = homeRealm;
        k.homeSettlement = homeSettlement;
        k.basis = basis;
        k.status = escort == null ? CustodyStatus.TRANSPORT : CustodyStatus.ESCORTED;
        k.escort = escort;
        k.mission = mission;
        k.event = event;
        k.since = s.clock;
        k.captor = escort == null ? "" : escort.toString();
        var p = s.people.get(person);
        if (p != null) {
            p.status = Society.PersonStatus.CAPTIVE;
            var realm = homeRealm == null ? null : s.realms.get(homeRealm);
            if (realm != null) {
                for (var e : realm.court.officials.entrySet()) if (e.getValue() != null && person.equals(e.getValue().id)) k.officeHeld = e.getKey().name();
                if (realm.court.ruler != null && person.equals(realm.court.ruler.id)) k.officeHeld = "RULER";
            }
        }
        k.history.add(s.clock + " captured (" + basis + ")");
        s.custody.put(k.id, k);
        return k;
    }

    /**
     * Escorted captives follow their escort; reaching a free cell of the holding realm detains them, reaching a settlement
     * of the captive's own realm (a rescue) frees them, and an escort who falls too far behind or leaves loses them.
     */
    static void escorts(MinecraftServer server, RealmState s, Effects fx) {
        for (Custody k : new ArrayList<>(s.custody.values())) {
            if (k.status != CustodyStatus.ESCORTED || k.escort == null) continue;
            ServerPlayer escort = server.getPlayerList().getPlayer(k.escort);
            Entity captive = escort == null ? null : escort.serverLevel().getEntity(k.person);
            if (escort == null || captive == null || captive.distanceTo(escort) > 32) {
                escaped(s, k, escort == null ? "escort left" : "escort lost them");
                CovertService.custodyLost(s, k, fx);
                fx.changed();
                continue;
            }
            if (captive instanceof Mob mob && captive.distanceTo(escort) > 3) fx.later(srv -> mob.getNavigation().moveTo(escort, 1.1D));
            var here = RealmService.realmAt(escort.serverLevel(), escort.blockPosition());
            if (here.isEmpty()) continue;
            if (CovertService.isRescue(s, k)) {
                // A rescue ends in safety, never back in a cell.
                if (CovertService.safeFor(s, k, here.get().id)) {
                    release(s, k, "realm.mcakingdoms.custody.release.rescued");
                    CovertService.custodyDelivered(s, k, fx);
                    fx.changed();
                }
                continue;
            }
            if (here.get().id.equals(k.holderRealm)) {
                String escortDim = escort.serverLevel().dimension().location().toString();
                Optional<Cell> cell = freeCell(s, k.holderRealm, escortDim);
                if (cell.isPresent() && escortDim.equals(cell.get().dimension)) {
                    BlockPos at = BlockPos.of(cell.get().pos);
                    if (captive.blockPosition().distSqr(at) <= 64 || escort.blockPosition().distSqr(at) <= 64) {
                        k.status = CustodyStatus.DETAINED;
                        k.cell = cell.get().id;
                        k.dimension = cell.get().dimension;
                        k.pos = cell.get().pos;
                        cell.get().occupant = k.person;
                        k.history.add(s.clock + " detained");
                        CovertService.custodyDelivered(s, k, fx);
                        if (captive instanceof Mob mob) fx.later(srv -> mob.teleportTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5));
                        fx.changed();
                    }
                }
            }
        }
    }

    public static Component describe(RealmState s, Custody k) {
        String holder = Optional.ofNullable(s.realms.get(k.holderRealm)).map(r -> r.name).orElse("?");
        return Component.translatableWithFallback("realm.mcakingdoms.custody.line", "%s, held by %s (%s, %s) since %s.", k.name, holder,
                RealmText.label(k.basis), RealmText.label(k.status), RealmText.day(k.since));
    }
}
