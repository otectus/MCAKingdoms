package dev.otectus.mcakingdoms.interaction;

import dev.otectus.mcakingdoms.realm.RealmDefinitions;
import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.world.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Stack;

import static dev.otectus.mcakingdoms.interaction.ActionRegistry.*;

/**
 * Kingdom Tasks for Living Realms (0.4.0): the in-world equivalent of every player operation, with requirements, review
 * effects and typed outcomes. Every handler asks the owning service, which checks authority, custody, money and law
 * again on the server; the client only chooses among records it was allowed to see.
 */
public final class RealmTasks {
    private RealmTasks() {
    }

    static Component r(String key, String fallback, Object... args) {
        return tr("interaction.mcakingdoms.realm." + key, fallback, args);
    }

    static Outcome refused(Stores.Refusal refusal) {
        return Outcome.refused(Component.translatableWithFallback(refusal.key, refusal.getMessage(), refusal.args), "");
    }

    /** Runs a service call, turning a domain refusal into a refused outcome with its reason. */
    static Object guard(java.util.function.Supplier<Object> action) {
        try { return action.get(); } catch (Stores.Refusal refusal) { return refused(refusal); }
    }

    static RealmState state(Context c) {
        return RealmService.state(c.server());
    }

    static Optional<Polity.Realm> here(Context c) {
        try {
            dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(c.server()).ensureFreshIfStale();
        } catch (RuntimeException ignored) { }
        var found = RealmService.realmAt(c.player.serverLevel(), c.player.blockPosition());
        if (found.isPresent()) return found;
        if (!dev.otectus.mcakingdoms.realm.RealmConfig.enabled()) return Optional.empty();
        var settlement = RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition());
        return settlement.flatMap(v -> RealmService.ensureEnrolled(c.server(), v.id()));
    }

    static Polity.Realm hereOrRefuse(Context c) {
        return here(c).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.view.no_realm", "No realm governs this place."));
    }

    static UUID settlementHere(Context c) {
        return RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition()).map(v -> v.id())
                .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.view.no_realm", "No realm governs this place."));
    }

    static Choice choice(String value, Component label, Component detail) {
        return Choice.of(value, label, detail);
    }

    // ---- choices ------------------------------------------------------------------------------------------------------

    static List<Choice> publicStores(Context c) {
        var out = new ArrayList<Choice>();
        RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition()).ifPresent(v -> {
            for (var st : RealmService.settlementStores(state(c), v.id()))
                out.add(choice(st.id.toString(), RealmText.label(st.kind), r("store.detail", "%s of %s slots used", Stack.totalSlots(st.contents), st.slots)));
        });
        return out;
    }

    static List<Choice> ownStores(Context c, Economy.StoreKind kind) {
        var out = new ArrayList<Choice>();
        for (var st : state(c).stores.values())
            if (c.player.getUUID().equals(st.owner) && !st.closed && st.kind == kind) out.add(choice(st.id.toString(), Component.literal(st.name).append(" — ").append(RealmText.label(st.kind)),
                    r("store.detail", "%s of %s slots used", Stack.totalSlots(st.contents), st.slots)));
        return out;
    }

    static List<Choice> purseDepositTargets(Context c) {
        var out = new ArrayList<>(ownStores(c));
        RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition()).ifPresent(v -> {
            RealmState s = state(c);
            for (var st : RealmService.settlementStores(s, v.id())) {
                if (st.kind == Economy.StoreKind.TREASURY && out.stream().noneMatch(x -> x.value().equals(st.id.toString()))) {
                    out.add(choice(st.id.toString(), Component.literal(st.name).append(" — ").append(RealmText.label(st.kind)),
                            r("store.detail", "%s of %s slots used", Stack.totalSlots(st.contents), st.slots)));
                }
            }
        });
        return out;
    }

    static List<Choice> ownStores(Context c) {
        var out = new ArrayList<Choice>();
        for (var st : state(c).stores.values())
            if (c.player.getUUID().equals(st.owner) && !st.closed) out.add(choice(st.id.toString(), Component.literal(st.name).append(" — ").append(RealmText.label(st.kind)),
                    r("store.detail", "%s of %s slots used", Stack.totalSlots(st.contents), st.slots)));
        return out;
    }

    static List<Choice> itemsIn(Context c, String storeField) {
        var out = new ArrayList<Choice>();
        String id = c.text(storeField);
        if (id.isEmpty()) return out;
        var st = state(c).stores.get(UUID.fromString(id));
        if (st == null) return out;
        for (Stack s : Stores.available(st)) out.add(choice(s.kindKey(), RealmItems.describe(List.of(s)), Component.empty()));
        return out;
    }

    private static Component marketAmount(RealmState state, UUID realm, long amount) {
        var currency = state.currencyOf(realm);
        if ("mcakingdoms:emerald".equals(currency.id) && "emerald".equals(currency.unit)) {
            return amount == 1 ? r("market.emerald", "1 emerald") : r("market.emeralds", "%s emeralds", amount);
        }
        return r("market.amount", "%s %s", amount, RealmText.currencyUnit(currency));
    }

    static List<Choice> nearbyStalls(Context c) {
        var out = new ArrayList<Choice>();
        for (var st : state(c).stores.values()) {
            if (st.kind != Economy.StoreKind.BUSINESS || st.closed || !st.dimension.equals(c.player.level().dimension().location().toString())) continue;
            if (BlockPos.of(st.pos).distSqr(c.player.blockPosition()) > 64) continue;
            for (var offer : MarketService.offers(state(c), st)) {
                var goods = offer.stack();
                var item = RealmItems.item(goods.item).map(ItemStack::new);
                Component name = item.map(ItemStack::getHoverName).orElseGet(() -> Component.literal(goods.item));
                var label = r("market.stock", "%s · %s in stock", name, goods.count).copy();
                // Transmit only a plain item icon. Custom stack data stays on the server.
                item.ifPresent(stack -> label.withStyle(style -> style.withHoverEvent(
                        new HoverEvent(HoverEvent.Action.SHOW_ITEM, new HoverEvent.ItemStackInfo(stack)))));
                Component price = marketAmount(state(c), st.realm, offer.price());
                out.add(choice(st.id + "|" + goods.kindKey(), label, r("market.price", "%s each at %s", price, st.name)));
            }
        }
        return out;
    }

    static List<Choice> myOpenBills(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        String selectedTaxpayer = c.text("taxpayer");
        for (var a : s.assessments.values()) {
            if (!selectedTaxpayer.isEmpty() && !selectedTaxpayer.equals(String.valueOf(a.taxpayer))) continue;
            var t = a.taxpayer == null ? null : s.taxpayers.get(a.taxpayer);
            if (t == null || !c.player.getUUID().equals(t.player) || a.status == FiscalModel.AssessmentStatus.WAIVED || a.outstanding() == 0) continue;
            out.add(choice(a.id.toString(), r("bill.label", "%s, period %s: %s owed", RealmText.label(a.basis), a.period + 1, a.outstanding()), r("bill.detail", "due %s", RealmText.day(a.dueAt))));
        }
        return out;
    }

    static List<Choice> myBills(Context c) {
        var out = new ArrayList<Choice>();
        out.add(choice("", r("bill.oldest", "Oldest bill first (or prepaid credit)"), Component.empty()));
        out.addAll(myOpenBills(c));
        return out;
    }

    static List<Choice> musterTargets(Context c) {
        var out = new ArrayList<Choice>();
        out.add(choice("", r("target.none", "None (defend home)"), Component.empty()));
        var homeView = RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition()).orElse(null);
        RealmState s = state(c);
        UUID ownRealm = homeView == null ? null : s.sovereignty.get(homeView.id());
        String purpose = c.text("purpose");
        boolean defensive = "defend_here".equals(purpose) || "defend_ally".equals(purpose);
        Conflict.ArmyMode previewMode = switch (purpose) {
            case "defend_here", "defend_ally" -> Conflict.ArmyMode.DEFEND;
            case "raid" -> Conflict.ArmyMode.RAID;
            case "vassalize" -> Conflict.ArmyMode.VASSALIZE;
            default -> Conflict.ArmyMode.CONQUER;
        };
        var api = dev.otectus.mcakingdoms.api.McaKingdomsApi.get(c.server());
        for (var entry : s.sovereignty.entrySet()) {
            UUID sid = entry.getKey();
            UUID rid = entry.getValue();
            if (homeView != null && sid.equals(homeView.id()) && !"defend_here".equals(purpose)) continue;
            Polity.Realm targetRealm = s.realms.get(rid);
            if (targetRealm == null || targetRealm.status != Polity.Status.ACTIVE) continue;
            boolean friendly = ownRealm != null && WarService.isFriendlyOrChartered(s, ownRealm, rid);
            if ("defend_ally".equals(purpose) && !friendly) continue;
            if (!defensive && friendly) continue;
            var view = api.getSettlement(sid).orElse(null);
            if (view == null) continue;
            if (homeView != null && !view.dimension().equals(homeView.dimension())) continue;
            boolean isCapital = sid.equals(targetRealm.capital);
            String titleStr = isCapital ? view.displayName() + " ★" : view.displayName();
            StringBuilder detail = new StringBuilder();
            detail.append(targetRealm.name);
            if (targetRealm.liege != null && s.realms.containsKey(targetRealm.liege)) {
                detail.append(" · ").append(s.realms.get(targetRealm.liege).name);
            }
            if (homeView != null) {
                int dist = (int) Math.round(Math.sqrt(homeView.anchor().distSqr(view.anchor())));
                long travelTicks = Math.max(600L, (long) (dist / 0.12));
                detail.append(" · ").append(dist).append("m · ").append(Names.durationText(travelTicks).getString());
            }
            if (!defensive && ownRealm != null) {
                var check = WarService.checkOffensiveProtection(c.server(), s, ownRealm, sid, previewMode);
                if (!check.allowed()) {
                    detail.append(" · ").append(Component.translatableWithFallback(
                            check.reasonKey(), check.fallbackMessage(), check.reasonArgs().toArray()).getString());
                }
            }
            out.add(choice(sid.toString(), Component.literal(titleStr), Component.literal(detail.toString())));
        }
        return out;
    }

    static List<Choice> musterDoctrines(Context c) {
        var out = new ArrayList<Choice>();
        out.add(choice("mcakingdoms:restrained", r("doctrine.restrained", "Restrained (spares civilians)"), Component.empty()));
        if (dev.otectus.mcakingdoms.realm.RealmConfig.get(dev.otectus.mcakingdoms.realm.RealmConfig.CIVILIAN_CAPTURE, false)) {
            out.add(choice("mcakingdoms:harsh", r("doctrine.harsh", "Harsh (may capture civilians)"),
                    r("doctrine.harsh.warn", "Warning: capturing civilians harms standing and raises grievances.")));
        }
        return out;
    }

    static List<Choice> myTaxpayers(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        for (var t : s.taxpayers.values()) {
            long owed = Fiscal.outstanding(s, t);
            if (!c.player.getUUID().equals(t.player) || (t.closedAt >= 0 && owed <= 0)) continue;
            String realmName = Optional.ofNullable(s.realms.get(t.realm)).map(x -> x.name).orElse("?");
            String settName = t.settlement == null ? "?" : Names.settlement(c.server(), t.settlement);
            Component label = (t.closedAt >= 0 && t.kind == FiscalModel.TaxpayerKind.RESIDENT)
                    ? r("taxpayer.former", "Former residence in %s (%s)", realmName, settName)
                    : r("taxpayer.label", "%s in %s", RealmText.label(t.kind), realmName);
            out.add(choice(t.id.toString(), label, r("taxpayer.detail", "%s owed", owed)));
        }
        return out;
    }

    static List<Choice> knownRealms(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        for (var realm : s.realms.values()) if (realm.status == Polity.Status.ACTIVE)
            out.add(choice(realm.id.toString(), Component.literal(realm.name), RealmText.label(realm.origin)));
        return out;
    }

    static List<Choice> myRealms(Context c, Polity.Power power) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        for (UUID id : RealmService.officeRealms(c.server(), c.player.getUUID())) {
            var realm = s.realms.get(id);
            if (realm != null && RealmService.can(c.server(), id, c.player.getUUID(), power)) out.add(choice(id.toString(), Component.literal(realm.name), RealmText.label(realm.origin)));
        }
        return out;
    }

    static Component jobDestination(Context c, RealmState s, Society.Job j) {
        UUID storeId = JobService.destination(s, j).orElse(null);
        if (storeId == null) return r("job.no_destination_short", "Destination store unavailable");
        Economy.Store st = s.stores.get(storeId);
        UUID destSett = st != null && st.settlement != null ? st.settlement : j.settlement;
        String place = destSett == null ? "?" : Names.settlement(c.server(), destSett);
        if (st == null) return Component.literal(place);
        return r("job.destination_place", "%s in %s", RealmText.label(st.kind), place);
    }

    static List<Choice> acceptableJobs(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        UUID localSett = RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition())
                .map(v -> RealmService.canonicalId(c.server(), v.id())).orElse(null);
        var knowledge = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server());
        List<Society.Job> sorted = new ArrayList<>();
        for (var j : s.jobs.values()) {
            if (j.status != Society.JobStatus.OPEN || s.clock >= j.expires || JobService.destination(s, j).isEmpty()) continue;
            if (j.realm != null && JusticeService.outlaw(s, c.player.getUUID(), j.realm)) continue;
            UUID settId = j.settlement == null ? null : RealmService.canonicalId(c.server(), j.settlement);
            boolean isLocal = localSett != null && localSett.equals(settId);
            if (!isLocal && (settId == null || !knowledge.visible(c.player, settId))) continue;
            sorted.add(j);
        }
        sorted.sort(Comparator.comparing((Society.Job j) -> {
            UUID settId = j.settlement == null ? null : RealmService.canonicalId(c.server(), j.settlement);
            return localSett != null && localSett.equals(settId) ? 0 : 1;
        }).thenComparingLong(j -> j.expires).thenComparing(j -> j.id));
        for (var j : sorted) {
            Component title = j.title.isEmpty() ? RealmText.label(j.kind) : Component.translatableWithFallback(j.title, RealmText.words(j.kind.name()));
            out.add(choice(j.id.toString(), title, r("job.detail_dest", "%s · reward %s %s · deliver to %s (%s left) · %s",
                    RealmText.label(j.status), j.reward, s.currencyOf(j.realm).unit, jobDestination(c, s, j),
                    RealmText.day(j.expires), RealmItems.describe(JobService.remaining(j)))));
        }
        return out;
    }

    static List<Choice> deliverableJobs(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        for (var j : s.jobs.values()) {
            if (j.status != Society.JobStatus.ACCEPTED || !c.player.getUUID().equals(j.player)) continue;
            if (s.clock >= j.expires || "ACTIVE".equals(j.questState) || JobService.destination(s, j).isEmpty()) continue;
            Component title = j.title.isEmpty() ? RealmText.label(j.kind) : Component.translatableWithFallback(j.title, RealmText.words(j.kind.name()));
            out.add(choice(j.id.toString(), title, r("job.detail_dest", "%s · reward %s %s · deliver to %s (%s left) · %s",
                    RealmText.label(j.status), j.reward, s.currencyOf(j.realm).unit, jobDestination(c, s, j),
                    RealmText.day(j.expires), RealmItems.describe(JobService.remaining(j)))));
        }
        return out;
    }

    static List<Choice> openJobs(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        UUID localSett = RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition())
                .map(v -> RealmService.canonicalId(c.server(), v.id())).orElse(null);
        var knowledge = dev.otectus.mcakingdoms.knowledge.SettlementKnowledge.get(c.server());
        List<Society.Job> accepted = new ArrayList<>();
        List<Society.Job> localOpen = new ArrayList<>();
        List<Society.Job> remoteOpen = new ArrayList<>();
        for (var j : s.jobs.values()) {
            boolean mine = c.player.getUUID().equals(j.player);
            if (mine && ((j.status == Society.JobStatus.ACCEPTED && s.clock < j.expires)
                    || (j.status == Society.JobStatus.COMPLETED && j.rewardPaid < j.reward && j.kind != Society.JobKind.WORK_OFF_TAX))) {
                accepted.add(j);
                continue;
            }
            if (j.status != Society.JobStatus.OPEN || s.clock >= j.expires || JobService.destination(s, j).isEmpty()) continue;
            if (j.realm != null && JusticeService.outlaw(s, c.player.getUUID(), j.realm)) continue;
            UUID settId = j.settlement == null ? null : RealmService.canonicalId(c.server(), j.settlement);
            if (localSett != null && localSett.equals(settId)) localOpen.add(j);
            else if (settId != null && knowledge.visible(c.player, settId)) remoteOpen.add(j);
        }
        Comparator<Society.Job> order = Comparator.comparingLong((Society.Job j) -> j.expires).thenComparing(j -> j.id);
        accepted.sort(order);
        localOpen.sort(order);
        remoteOpen.sort(order);
        for (var j : accepted) {
            Component title = j.title.isEmpty() ? RealmText.label(j.kind) : Component.translatableWithFallback(j.title, RealmText.words(j.kind.name()));
            out.add(choice(j.id.toString(), r("job.scope.accepted", "[Accepted] %s", title),
                    r("job.detail_dest", "%s · reward %s %s · deliver to %s (%s left) · %s",
                            RealmText.label(j.status), j.reward, s.currencyOf(j.realm).unit, jobDestination(c, s, j),
                            RealmText.day(j.expires), RealmItems.describe(JobService.remaining(j)))));
        }
        for (var j : localOpen) {
            Component title = j.title.isEmpty() ? RealmText.label(j.kind) : Component.translatableWithFallback(j.title, RealmText.words(j.kind.name()));
            out.add(choice(j.id.toString(), r("job.scope.local", "[Local] %s", title),
                    r("job.detail_dest", "%s · reward %s %s · deliver to %s (%s left) · %s",
                            RealmText.label(j.status), j.reward, s.currencyOf(j.realm).unit, jobDestination(c, s, j),
                            RealmText.day(j.expires), RealmItems.describe(JobService.remaining(j)))));
        }
        for (var j : remoteOpen) {
            Component title = j.title.isEmpty() ? RealmText.label(j.kind) : Component.translatableWithFallback(j.title, RealmText.words(j.kind.name()));
            String place = j.settlement == null ? "?" : Names.settlement(c.server(), j.settlement);
            out.add(choice(j.id.toString(), r("job.scope.known", "[%s] %s", place, title),
                    r("job.detail_dest", "%s · reward %s %s · deliver to %s (%s left) · %s",
                            RealmText.label(j.status), j.reward, s.currencyOf(j.realm).unit, jobDestination(c, s, j),
                            RealmText.day(j.expires), RealmItems.describe(JobService.remaining(j)))));
        }
        return out;
    }

    static List<Choice> myMissions(Context c) {
        var out = new ArrayList<Choice>();
        for (var m : state(c).missions.values())
            if (m.operatives.contains(c.player.getUUID()) && m.stage.ordinal() < Conflict.MissionStage.RESOLVED.ordinal())
                out.add(choice(m.id.toString(), r("mission.label", "%s: %s", RealmText.label(m.type), m.target.name), RealmText.label(m.stage)));
        return out;
    }

    /** Targets the player (or their realm) actually knows of, filtered on the server; nothing else is listed. */
    static List<Choice> missionTargets(Context c) {
        var out = new ArrayList<Choice>();
        String type = c.text("type");
        if (type.isEmpty()) return out;
        RealmState s = state(c);
        var sponsor = CovertService.sponsor(c.server(), c.player);
        Set<UUID> mine = new HashSet<>(sponsor.map(Set::of).orElse(Set.of()));
        Conflict.MissionType mt = Conflict.MissionType.valueOf(type.toUpperCase(Locale.ROOT));
        for (var k : s.knowledge.values()) {
            boolean known = k.knownByPlayers.contains(c.player.getUUID()) || k.knownByRealms.stream().anyMatch(mine::contains);
            if (!known || (k.expires >= 0 && s.clock > k.expires)) continue;
            switch (mt) {
                case RESCUE -> { if (k.kind.equals("captive_location")) { var cu = s.custody.get(k.about); if (cu != null && RealmService.active(cu))
                    out.add(choice("custody|" + cu.id, Component.literal(cu.name), RealmText.stored(k.claim, k.args))); } }
                case SABOTAGE -> { if (k.kind.equals("armory")) RealmService.settlementStore(s, k.about, Economy.StoreKind.ARMORY).ifPresent(st ->
                        out.add(choice("store|" + st.id, RealmText.stored(k.claim, k.args), RealmText.day(k.observedAt)))); }
                case CARGO_THEFT -> { if (k.kind.equals("caravan")) { var v = s.caravans.get(k.about); if (v != null && (v.status == Society.CaravanStatus.TRAVELING || v.status == Society.CaravanStatus.WAITING))
                    out.add(choice("caravan|" + v.id, RealmText.stored(k.claim, k.args), RealmText.day(k.observedAt))); } }
                case KIDNAPPING, ASSASSINATION -> { if (k.kind.equals("court")) { var realm = s.realms.get(k.about); if (realm == null) continue;
                    var ruler = RealmService.ruler(c.server(), realm).orElse(null);
                    if (ruler != null && !ruler.player) out.add(choice("person|" + ruler.id + "|" + realm.id, Component.literal(ruler.name), r("target.ruler", "Ruler of %s", realm.name)));
                    realm.court.officials.forEach((role, p) -> { if (!p.player) out.add(choice("person|" + p.id + "|" + realm.id, Component.literal(p.name), r("target.official", "%s of %s", RealmText.label(role), realm.name))); }); } }
                default -> { }
            }
        }
        return out;
    }

    static Conflict.Target target(Context c, String value) {
        RealmState s = state(c);
        String[] parts = value.split("\\|");
        Conflict.Target t = new Conflict.Target();
        t.kind = parts[0];
        t.id = UUID.fromString(parts[1]);
        switch (parts[0]) {
            case "custody" -> { var k = s.custody.get(t.id); t.name = k.name; t.realm = k.holderRealm; t.dimension = k.dimension; t.pos = k.pos; }
            case "store" -> { var st = s.stores.get(t.id); t.name = st.name; t.realm = st.realm; t.dimension = st.dimension; t.pos = st.pos; }
            case "caravan" -> { var v = s.caravans.get(t.id); t.name = "caravan"; t.realm = v.fromRealm; t.dimension = v.dimension; }
            default -> { t.realm = UUID.fromString(parts[2]); t.name = RealmService.personNameFromState(s, t.id); }
        }
        return t;
    }

    static List<Choice> pendingCharters(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        Set<UUID> mine = RealmService.officeRealms(c.server(), c.player.getUUID());
        for (var ch : s.charters.values()) {
            if (ch.state != Diplomacy.CharterState.PROPOSED || (!mine.contains(ch.overlord) && !mine.contains(ch.vassal))) continue;
            out.add(choice(ch.id.toString(), r("charter.label", "%s over %s", name(s, ch.overlord), name(s, ch.vassal)),
                    r("charter.detail", "tribute %s + %s of receipts; aid %s; protection within %s days; term %s days", ch.clauses.tributeFixed,
                            RealmText.percent(ch.clauses.tributeShareBp), ch.clauses.aidSoldiers, ch.clauses.protectionResponseDays, ch.clauses.termDays), Map.of("hash", ch.termsHash)));
        }
        return out;
    }

    static List<Choice> activeCharters(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        Set<UUID> mine = RealmService.officeRealms(c.server(), c.player.getUUID());
        for (var ch : s.charters.values())
            if ((ch.state == Diplomacy.CharterState.ACTIVE || ch.state == Diplomacy.CharterState.DISPUTED) && (mine.contains(ch.overlord) || mine.contains(ch.vassal)))
                out.add(choice(ch.id.toString(), r("charter.label", "%s over %s", name(s, ch.overlord), name(s, ch.vassal)), RealmText.label(ch.state)));
        return out;
    }

    static Choice choice(String value, Component label, Component detail, Map<String, String> meta) {
        return Choice.of(value, label, detail, meta);
    }

    static String name(RealmState s, UUID realm) {
        return Optional.ofNullable(s.realms.get(realm)).map(x -> x.name).orElse("?");
    }

    static List<Choice> fromIds(Collection<ResourceLocation> ids) {
        return ids.stream().sorted().map(id -> Choice.of(id.toString(), Component.literal(RealmText.words(id.getPath())))).toList();
    }

    // ---- registration -------------------------------------------------------------------------------------------------

    static void read(String id, String category, String title, String help, java.util.function.Function<Context, List<Component>> lines) {
        add(new Task(id, category, title, help, false, false, List.of(), c -> "read", c -> {
            try { return new ArrayList<Object>(lines.apply(c)); } catch (Stores.Refusal refusal) { return refused(refusal); }
        }));
    }

    public static void init() {
        // Places: the realm here, its economy, news and budget.
        read("realm.overview", "Settlements", "This realm and settlement",
                "Who rules here, the officials, how the people fare, current work and buildings, and (for members) the stores and treasury. Read-only.",
                c -> { var realm = hereOrRefuse(c); var out = new ArrayList<>(RealmViews.realm(c.server(), c.player, realm)); out.addAll(RealmViews.settlement(c.server(), c.player, settlementHere(c))); return out; });
        read("realm.news", "Settlements", "Realm news", "Recent public news and the realm news you are entitled to read, newest first. Read-only.",
                c -> RealmViews.news(c.server(), c.player, 16));
        read("realm.budget", "Settlements", "Public budget", "The published ordinance, its service shares, money collected and what it was spent on. Read-only.",
                c -> RealmViews.budget(c.server(), hereOrRefuse(c)));

        add(new Task("economy.withdraw", "Settlements", "Take stock from a public store",
                "Officials with store authority take exact items from one of this settlement's public stores into their inventory; confirmed when your progress is saved.",
                false, true, List.of(pick("store", "Store", RealmTasks::publicStores), pick("item", "Item", c -> itemsIn(c, "store")).after("store"),
                number("count", "How many", 1, Constraint.range(1, 2304, "", 16))), c -> c.text("store") + "|" + c.text("item") + "|" + state(c).revision, c -> guard(() -> {
            var s = state(c);
            var store = s.stores.get(c.uuid("store"));
            if (store == null) throw new Stores.Refusal("realm.mcakingdoms.store.closed", "This store is closed.");
            RealmService.requireAt(c.server(), store.realm, store.settlement, c.player, Polity.Power.STORE_MANAGE);
            Stack kind = Stores.available(store).stream().filter(x -> x.kindKey().equals(c.text("item"))).findFirst().orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.short", "The store does not hold enough unreserved stock."));
            var op = CustodyService.withdraw(c.player, store.id, List.of(kind.withCount(c.number("count"))), "STOCK", null);
            return Outcome.pending(r("done.withdrawn", "Taken out; it counts once your progress is saved."), op.toString());
        })));
        ActionRegistry.probe("economy.withdraw", custodyProbe("check.withdrawn", "Settled. The items remain in your inventory."));

        final Constraint purseAmountBounds = Constraint.range(1, 100_000_000L, "", 10);
        ActionRegistry.requirements("economy.fund_purse", RealmTasks::fundPurseRequirements);
        ActionRegistry.effects("economy.fund_purse", RealmTasks::fundPurseEffects);
        ActionRegistry.applyLabel("economy.fund_purse", RealmTasks::fundPurseApplyLabel);
        add(new Task("economy.fund_purse", "Settlements", "Deposit from Numismatic purse",
                "Move money from your carried Numismatic Overhaul purse into your registered strongbox, market stall, or this settlement's treasury. Confirmed when your progress is saved.",
                false, true, List.of(pick("store", "Store", RealmTasks::purseDepositTargets), number("amount", "Amount", 1, purseAmountBounds)),
                c -> c.text("store") + "|" + c.text("amount") + "|" + state(c).revision + "|" + dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.balanceToken(c.player),
                c -> guard(() -> {
            long amount = c.number("amount", purseAmountBounds);
            var op = CustodyService.depositFromPurse(c.player, c.uuid("store"), amount);
            return Outcome.pending(r("done.funded_purse", "Transferred from purse; it counts once your progress is saved."), op.toString());
        })));
        ActionRegistry.probe("economy.fund_purse", custodyProbe("check.funded_purse", "Settled into the store."));

        add(new Task("economy.designate", "Settlements", "Designate a storehouse",
                "Set what the storehouse beside you keeps (granary, armoury, materials, relief). Officials with store authority only.",
                false, true, List.of(pick("kind", "Use", c -> enums(new Economy.StoreKind[]{Economy.StoreKind.GENERAL, Economy.StoreKind.GRANARY, Economy.StoreKind.ARMORY, Economy.StoreKind.MATERIALS, Economy.StoreKind.RELIEF}))),
                c -> c.text("kind") + "|" + state(c).revision, c -> guard(() -> {
            var level = c.player.serverLevel();
            BlockPos at = null;
            for (BlockPos p : BlockPos.betweenClosed(c.player.blockPosition().offset(-4, -2, -4), c.player.blockPosition().offset(4, 2, 4)))
                if (level.getBlockState(p).getBlock() instanceof dev.otectus.mcakingdoms.core.CustodyCompatBlocks.StoreBlock b && b.kind == dev.otectus.mcakingdoms.core.CustodyCompatBlocks.Kind.STOREHOUSE) { at = p.immutable(); break; }
            if (at == null) throw new Stores.Refusal("realm.mcakingdoms.store.none_near", "Stand within four blocks of a storehouse.");
            var store = CustodyService.storeAt(c.server(), level, at).orElseGet(() -> null);
            Economy.StoreKind kind = Economy.StoreKind.valueOf(c.text("kind").toUpperCase(Locale.ROOT));
            if (store == null) store = CustodyService.designateRealmStore(c.player, level, at, kind);
            RealmService.requireAt(c.server(), store.realm, store.settlement, c.player, Polity.Power.STORE_MANAGE);
            UUID id = store.id;
            RealmService.store(c.server()).commit(c.server(), "designate-kind", s -> { s.stores.get(id).kind = kind; return null; });
            return Outcome.applied(r("done.designated", "The storehouse now keeps %s.", RealmText.label(kind)), id.toString());
        })));

        // Price the review from the same validated store and quantity as the transaction.
        applyLabel("market.buy", c -> {
            String[] offer = c.text("offer").split("\\|", 2);
            var stall = state(c).stores.get(UUID.fromString(offer[0]));
            long total = Math.multiplyExact(stall.prices.get(offer[1]), c.number("count"));
            return r("market.pay", "Pay %s at %s", marketAmount(state(c), stall.realm, total), stall.name);
        });
        add(new Task("market.buy", "Settlements", "Buy from a market stall",
                "Buy priced goods from a registered stall beside you. You pay the stall's owner; you owe no tax as a visitor. Confirmed when your progress is saved.",
                false, true, List.of(pick("offer", "Goods", RealmTasks::nearbyStalls), number("count", "How many", 1, Constraint.range(1, 2304, "", 1))),
                RealmTasks::marketBuyVersion, c -> guard(() -> {
            String[] parts = c.text("offer").split("\\|", 2);
            var op = MarketService.buy(c.player, UUID.fromString(parts[0]), parts[1], c.number("count"));
            return Outcome.pending(r("done.bought", "Bought; the sale counts once your progress is saved."), op.toString());
        })));
        ActionRegistry.probe("market.buy", custodyProbe("check.bought", "Settled. The purchase and coins cleared on save."));
        add(new Task("market.price", "Settlements", "Set a stall price",
                "Set the price of one kind of goods in your market stall, in the realm's money per item (0 withdraws it from sale).",
                false, true, List.of(pick("store", "Stall", c -> ownStores(c, Economy.StoreKind.BUSINESS)),
                pick("item", "Goods", c -> itemsIn(c, "store")).after("store"), number("price", "Price per item", 1, Constraint.range(0, 1_000_000, "", 2))),
                c -> c.text("store") + "|" + c.text("item") + "|" + c.text("price") + "|" + state(c).revision, c -> guard(() -> {
            MarketService.setPrice(c.player, c.uuid("store"), c.text("item"), c.number("price"));
            return Outcome.applied(r("done.priced", "Price set."), c.text("store"));
        })));
        add(new Task("market.withdraw", "Settlements", "Take from my strongbox or stall",
                "Take exact items or money out of your own strongbox or market stall into your inventory.",
                false, true, List.of(pick("store", "Store", RealmTasks::ownStores), pick("item", "Item", c -> itemsIn(c, "store")).after("store"),
                number("count", "How many", 1, Constraint.range(1, 2304, "", 16))), c -> c.text("store") + "|" + c.text("item") + "|" + state(c).revision, c -> guard(() -> {
            var store = state(c).stores.get(c.uuid("store"));
            if (store == null || !c.player.getUUID().equals(store.owner)) throw new Stores.Refusal("realm.mcakingdoms.block.not_owner", "Only its owner can put items in here.");
            Stack kind = Stores.available(store).stream().filter(x -> x.kindKey().equals(c.text("item"))).findFirst().orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.store.short", "The store does not hold enough unreserved stock."));
            var op = CustodyService.withdraw(c.player, store.id, List.of(kind.withCount(c.number("count"))), "OWNER", null);
            return Outcome.pending(r("done.withdrawn", "Taken out; it counts once your progress is saved."), op.toString());
        })));
        ActionRegistry.probe("market.withdraw", custodyProbe("check.withdrawn", "Settled. The items remain in your inventory."));

        // Taxes and justice.
        read("taxes.status", "Settlements", "My taxes and obligations",
                "Your registrations, the ordinance in force, itemized bills, deadlines, autopay, case stage and notices. Taxes run while the server runs, online or not. Read-only.",
                c -> RealmViews.taxes(c.server(), c.player));
        add(new Task("taxes.register", "Settlements", "Register my residence for taxes",
                "Record your residence with its realm's tax roll. Dues start now and continue while the server runs, whether you are online or not. The review shows the terms first.",
                false, true, List.of(), c -> "register|" + state(c).revision, c -> guard(() -> {
            var t = FiscalService.registerResident(c.server(), c.player, false);
            return Outcome.applied(r("done.registered", "Registered. Your first period began now."), t.id.toString()).then("taxes.status", Map.of());
        })));
        ActionRegistry.effects("taxes.register", c -> {
            var lines = new ArrayList<Object>();
            RealmService.residence(c.player).flatMap(v -> RealmService.realmOf(c.server(), v.id())).ifPresentOrElse(realm -> {
                var o = Fiscal.inForce(state(c), realm.id, state(c).clock).orElse(null);
                if (o != null) lines.add(r("effect.terms", "%s charges %s every %s, due at the end of each period, with %s periods of grace; then a %s fine per missed interval (at most %s), then collection, seizure of registered assets, arrest and outlawry in that order.",
                        realm.name, o.residenceDue, RealmText.days(o.personalPeriod), o.graceIntervals, RealmText.percent(o.fineBp), RealmText.percent(o.fineCeilingBp)));
                lines.add(r("effect.offline", "Dues keep accruing while you are offline; nothing accrues while the server is stopped."));
            }, () -> lines.add(r("effect.no_residence", "You have no recorded residence in an enrolled realm yet.")));
            return lines;
        });
        ActionRegistry.requirements("taxes.pay", RealmTasks::taxesPayRequirements);
        ActionRegistry.effects("taxes.pay", RealmTasks::taxesPayEffects);
        ActionRegistry.applyLabel("taxes.pay", RealmTasks::taxesPayApplyLabel);
        add(new Task("taxes.pay", "Settlements", "Pay taxes",
                "Pay from money you carry: oldest bill first, or the bill you choose; anything extra becomes prepaid credit. Confirmed when your progress is saved.",
                false, true, List.of(pick("taxpayer", "Account", RealmTasks::myTaxpayers), number("amount", "Amount", 1, Constraint.range(1, 1_000_000, "", 1)),
                new Field("bill", "Bill (optional)", "interaction.mcakingdoms.help.pick", Kind.CHOICE, "", true, RealmTasks::myBills, "").after("taxpayer")),
                RealmTasks::taxesPayFingerprint, c -> guard(() -> {
            var quote = quoteForContext(c);
            if (quote.treasuryMissingRepairable()) {
                var repaired = TreasuryResolver.resolveOrRepair(c.server(), quote.realmId());
                return Outcome.refused(TreasuryResolver.reasonComponent(repaired), "")
                        .then("taxes.pay", prefillTaxPay(c));
            }
            var t = state(c).taxpayers.get(c.uuid("taxpayer"));
            if (t == null || !c.player.getUUID().equals(t.player)) throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
            UUID bill = c.text("bill").isEmpty() ? null : c.uuid("bill");
            long amount = c.number("amount");
            long totalOwed = Fiscal.outstanding(state(c), t);
            var op = FiscalService.payFromInventory(c.player, t, amount, bill, amount > totalOwed);
            return Outcome.pending(r("done.paid", "Your payment is awaiting a save. We'll update this receipt when it clears."), op.toString()).then("taxes.status", Map.of());
        })));
        ActionRegistry.probe("taxes.pay", custodyProbe("check.done", "Settled. See My taxes for the result."));
        ActionRegistry.effects("taxes.autopay", c -> {
            var lines = new ArrayList<Object>();
            var t = parseUuidOrNull(c.text("taxpayer")) == null ? null : state(c).taxpayers.get(parseUuidOrNull(c.text("taxpayer")));
            if (t != null && t.closedAt >= 0) {
                lines.add(r("autopay.former", "This is a former residence account; keep autopay enabled only while you intend it to settle remaining arrears."));
            }
            long cap = parseLongOrDefault(c.text("cap"), 4L);
            if (cap <= 0) lines.add(r("autopay.effect_off", "Turning cap to 0 disables autopay without requiring a replacement strongbox."));
            return lines;
        });
        add(new Task("taxes.autopay", "Settlements", "Set up tax autopay",
                "Let your realm draw your dues from your registered strongbox, up to a limit per period, even while you are offline. Nothing else of yours is ever touched.",
                false, true, List.of(pick("taxpayer", "Account", RealmTasks::myTaxpayers),
                new Field("purse", "Strongbox", "interaction.mcakingdoms.help.pick", Kind.CHOICE, "", true, c -> ownStores(c, Economy.StoreKind.PURSE), ""),
                number("cap", "Most per period (0 turns it off)", 4, Constraint.range(0, 100_000, "", 4))),
                RealmTasks::autopayFingerprint, c -> guard(() -> {
            UUID taxpayer = c.uuid("taxpayer");
            long cap = c.number("cap");
            if (cap > 0) {
                if (!dev.otectus.mcakingdoms.realm.RealmConfig.enabled() || !dev.otectus.mcakingdoms.realm.RealmConfig.get(dev.otectus.mcakingdoms.realm.RealmConfig.FISCAL, true)) {
                    throw new Stores.Refusal("realm.mcakingdoms.fiscal.autopay_disabled", "Taxation is turned off for new autopay setup; enter 0 to disable.");
                }
                if (c.text("purse").isBlank()) {
                    throw new Stores.Refusal("realm.mcakingdoms.fiscal.purse_required", "Select a registered strongbox to enable autopay, or enter 0 to turn it off.");
                }
            }
            UUID purse = c.text("purse").isBlank() ? null : c.uuid("purse");
            RealmService.store(c.server()).commit(c.server(), "autopay", s -> {
                var t = s.taxpayers.get(taxpayer);
                if (t == null || !c.player.getUUID().equals(t.player))
                    throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
                if (cap == 0) {
                    t.purse = null;
                    t.autopayCap = 0;
                    return null;
                }
                var st = s.stores.get(purse);
                if (st == null || st.closed || !c.player.getUUID().equals(st.owner) || st.kind != Economy.StoreKind.PURSE)
                    throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
                t.purse = purse;
                t.autopayCap = cap;
                t.assets.add(purse);
                return null;
            });
            return Outcome.applied(cap > 0 ? r("done.autopay", "Autopay set: up to %s per period from your strongbox.", cap) : r("done.autopay_off", "Autopay turned off."), taxpayer.toString());
        })));
        add(new Task("taxes.installments", "Settlements", "Ask for installments",
                "Spread what you owe over 2 to 12 payments, one per day; enforcement pauses while you keep up. Principal is never forgiven by this.",
                false, true, List.of(pick("taxpayer", "Account", RealmTasks::myTaxpayers), number("periods", "Payments", 4, Constraint.range(2, 12, "", 4))),
                RealmTasks::installmentsFingerprint, c -> guard(() -> {
            UUID taxpayer = c.uuid("taxpayer");
            int periods = c.integer("periods");
            var i = RealmService.store(c.server()).commit(c.server(), "installments", s -> {
                var t = s.taxpayers.get(taxpayer);
                if (t == null || !c.player.getUUID().equals(t.player)) throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
                return Fiscal.installments(s, Fiscal.openCase(s, t), periods, RealmState.DAY);
            });
            return Outcome.applied(r("done.installments", "Agreed: %s payments of %s, the first within a day.", i.periods, i.perPeriod), taxpayer.toString());
        })));
        add(new Task("taxes.appeal", "Settlements", "Appeal a tax bill",
                "Contest one bill. The magistrate decides from the records within a day: a business closed before the period, a duplicated receipt, or hardship. The bill waits while under appeal.",
                false, true, List.of(pick("bill", "Bill", RealmTasks::myOpenBills), pick("grounds", "Grounds", c -> List.of(
                        Choice.of("closed", r("grounds.closed", "Closed before the period began")), Choice.of("duplicate", r("grounds.duplicate", "A sale was counted twice")),
                        Choice.of("hardship", r("grounds.hardship", "Hardship")), Choice.of("other", r("grounds.other", "Other")))),
                text("evidence", "What the records should show", "", true)), RealmTasks::appealFingerprint, c -> guard(() -> {
            UUID bill = c.uuid("bill");
            String grounds = c.text("grounds"), evidence = c.text("evidence");
            RealmService.store(c.server()).commit(c.server(), "appeal", s -> {
                var a = s.assessments.get(bill);
                var t = a == null ? null : s.taxpayers.get(a.taxpayer);
                if (t == null || !c.player.getUUID().equals(t.player)) throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
                try { return Fiscal.file(s, Fiscal.openCase(s, t), a, grounds, evidence); }
                catch (IllegalArgumentException invalid) { throw new Stores.Refusal("realm.mcakingdoms.fiscal.appeal_refused", invalid.getMessage()); }
            });
            return Outcome.pending(r("done.appealed", "Appeal filed; a decision comes within a day."), bill.toString()).then("taxes.status", Map.of());
        })));
        ActionRegistry.probe("taxes.appeal", (c, operation) -> {
            try {
                UUID billId = UUID.fromString(operation);
                FiscalModel.Appeal latest = null;
                for (var fc : state(c).cases.values()) {
                    if (c.player.getUUID().equals(fc.player)) {
                        for (var ap : fc.appeals) if (billId.equals(ap.assessment)) latest = ap;
                    }
                }
                if (latest == null) return Optional.empty();
                return Optional.of(switch (latest.status) {
                    case UPHELD, ADJUSTED -> Outcome.applied(r("check.appeal_upheld", "Appeal decided in your favour."), operation);
                    case DENIED, WITHDRAWN -> Outcome.refused(r("check.appeal_denied", "The magistrate denied this appeal."), operation);
                    case FILED -> Outcome.pending(r("check.appeal_pending", "Your appeal is still awaiting the magistrate's decision."), operation);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        add(new Task("taxes.close", "Settlements", "Close a tax registration",
                "Stop future dues of a residence or business from now on. Bills already issued stay owed; closing never removes debt.",
                false, true, List.of(pick("taxpayer", "Account", RealmTasks::myTaxpayers)), RealmTasks::closeTaxpayerFingerprint, c -> guard(() -> {
            UUID taxpayer = c.uuid("taxpayer");
            RealmService.store(c.server()).commit(c.server(), "close", s -> {
                var t = s.taxpayers.get(taxpayer);
                if (t == null || !c.player.getUUID().equals(t.player)) throw new Stores.Refusal("realm.mcakingdoms.fiscal.not_yours", "That account is not yours.");
                Fiscal.close(s, t, "MANUAL");
                return null;
            });
            return Outcome.applied(r("done.closed", "Closed from today; earlier bills remain."), taxpayer.toString());
        })));
        add(new Task("justice.surrender", "Settlements", "Surrender to a warrant",
                "Give yourself up to an arrest warrant of the realm you stand in. You are held in one of its cells until you pay or your term is reviewed.",
                false, true, List.of(), c -> "surrender|" + state(c).revision, c -> guard(() -> {
            var k = JusticeService.surrender(c.player);
            return Outcome.applied(r("done.surrendered", "You surrendered. Pay %s to be released, or wait until %s.", k.releaseAmount, RealmText.day(k.releaseAt)), k.id.toString());
        })));
        add(new Task("justice.bail", "Settlements", "Pay to be released",
                "While detained for debt, pay what you owe from money you carry to be released.",
                false, true, List.of(), RealmTasks::bailFingerprint, c -> guard(() -> {
            var s = state(c);
            var k = s.custody.values().stream().filter(x -> x.person.equals(c.player.getUUID()) && RealmService.active(x)).findFirst()
                    .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.custody.not_held", "You are not held."));
            FiscalModel.Case bailCase = k.caseId == null ? null : s.cases.get(k.caseId);
            long owed = bailCase == null ? k.releaseAmount : Math.max(0L, Fiscal.outstanding(s, bailCase));
            if (owed <= 0L) {
                UUID custodyId = k.id;
                RealmService.store(c.server()).commit(c.server(), "bail-zero-debt", st -> {
                    var kc = st.custody.get(custodyId);
                    if (kc != null && RealmService.active(kc)) JusticeService.release(st, kc, "realm.mcakingdoms.custody.release.paid");
                    return null;
                });
                return Outcome.applied(r("done.bail_cleared", "Nothing remains owed; your release was recorded."), k.id.toString());
            }
            var treasury = TreasuryResolver.resolveOrRepair(c.server(), k.holderRealm);
            if (!treasury.usableForPayment()) {
                throw new Stores.Refusal("realm.mcakingdoms.treasury.none", "That realm has no registered treasury to receive payment.");
            }
            var currency = s.currencyOf(k.holderRealm);
            UUID op = CustodyService.depositExactOrPurse(c.player, treasury.store().id, currency, owed, "BAIL:" + k.id, k.id);
            return Outcome.pending(r("done.bail", "Payment handed over; you are released once your progress is saved."), op.toString());
        })));
        ActionRegistry.probe("justice.bail", custodyProbe("check.bail_paid", "Settled. Your custody release was recorded."));

        add(new Task("realm.pay_ransom", "Settlements", "Pay captive ransom",
                "Pay the assessed ransom to free an eligible war or covert captive (tax detainees use bail instead).",
                false, true, List.of(pick("captive", "Captive", RealmTasks::ransomableCaptives)),
                c -> c.text("captive") + "|" + state(c).revision, c -> guard(() -> {
            if (!dev.otectus.mcakingdoms.realm.RealmConfig.get(dev.otectus.mcakingdoms.realm.RealmConfig.PLAYER_RANSOM, true)) {
                throw new Stores.Refusal("realm.mcakingdoms.ransom.disabled", "Player ransom payments are disabled on this server.");
            }
            var s = state(c);
            UUID custodyId = c.uuid("captive");
            var k = s.custody.get(custodyId);
            if (k == null || !RealmService.active(k)) {
                throw new Stores.Refusal("realm.mcakingdoms.custody.not_held", "That captive is no longer held.");
            }
            if (k.basis == Justice.Basis.TAX_ARREST) {
                throw new Stores.Refusal("realm.mcakingdoms.ransom.use_bail", "Tax detainees use bail rather than ransom.");
            }
            long price = JusticeService.ransomPrice(s, k);
            var treasury = TreasuryResolver.resolveOrRepair(c.server(), k.holderRealm);
            if (!treasury.usableForPayment()) {
                throw new Stores.Refusal("realm.mcakingdoms.treasury.none", "That realm has no registered treasury to receive payment.");
            }
            var currency = s.currencyOf(k.holderRealm);
            UUID op = CustodyService.depositExactOrPurse(c.player, treasury.store().id, currency, price, "RANSOM:" + k.id, k.id);
            String holderName = s.realms.containsKey(k.holderRealm) ? s.realms.get(k.holderRealm).name : "the holder";
            return Outcome.pending(r("done.ransom", "Ransom of %s handed to %s for %s; release takes effect once saved.",
                    price, holderName, k.name), op.toString());
        })));
        ActionRegistry.probe("realm.pay_ransom", custodyProbe("check.ransom_paid", "Settled. The captive ransom was recorded."));

        // Jobs.
        read("jobs.list", "Guilds and jobs", "Realm jobs", "Open jobs bound to real needs (shortages, buildings, captives, shipments) with rewards already set aside, and your accepted jobs. Read-only.",
                c -> openJobs(c).stream().map(ch -> (Component) ch.shown().copy().append(" — ").append(ch.shownDetail())).toList());
        add(new Task("jobs.accept", "Guilds and jobs", "Accept a realm job", "Take on an open job. Its reward was reserved before it was offered; accepting puts you in the realm's service.",
                false, true, List.of(pick("job", "Job", RealmTasks::acceptableJobs)), c -> c.text("job") + "|" + state(c).revision, c -> guard(() -> {
            JobService.accept(c.player, c.uuid("job"));
            return Outcome.applied(r("done.accepted", "Accepted. Deliver what it needs to the settlement named in the job."), c.text("job"));
        })));
        add(new Task("jobs.deliver", "Guilds and jobs", "Deliver for a job", "Hand over the goods your accepted job still needs, from your inventory, into the destination store.",
                false, true, List.of(pick("job", "Job", RealmTasks::deliverableJobs)), c -> c.text("job") + "|" + state(c).revision, c -> guard(() -> {
            var op = JobService.deliver(c.player, c.uuid("job"));
            return Outcome.pending(r("done.delivered", "Delivered; it counts once your progress is saved."), op.toString());
        })));
        ActionRegistry.probe("jobs.deliver", custodyProbe("check.delivered", "Settled. The delivery was credited to your job."));
        add(new Task("jobs.claim", "Guilds and jobs", "Collect job rewards", "Collect rewards of jobs you completed (they were reserved in advance; nothing is minted).",
                false, true, List.of(), c -> "claim|" + state(c).revision, c -> guard(() -> {
            var ops = JobService.claim(c.player);
            if (ops.isEmpty()) return Outcome.refused(r("done.nothing_to_claim", "No reward is waiting, or your inventory is full."), "");
            String joined = String.join(",", ops.stream().map(UUID::toString).toList());
            return Outcome.pending(r("done.claimed_pending", "Collected %s reward(s); they count once your progress is saved.", ops.size()), joined);
        })));
        ActionRegistry.probe("jobs.claim", multiCustodyProbe("check.claimed", "Settled. Your job rewards remain in your inventory."));

        // Government (players holding realm offices).
        add(new Task("realm.preset", "Government", "Change fiscal policy",
                "Publish a new ordinance from a policy preset (Relief, Balanced, Civic Works, Mobilization). It takes effect at the next day; bills already issued keep their terms.",
                false, true, List.of(pick("realm", "Realm", c -> myRealms(c, Polity.Power.FISCAL_POLICY)), pick("preset", "Preset", c -> fromIds(RealmDefinitions.active().presets().keySet()))),
                c -> c.text("realm") + "|" + c.text("preset") + "|" + state(c).revision + "|" + authorityReviewStamp(c, parseUuidOrNull(c.text("realm")), null), c -> guard(() -> {
            UUID realm = c.uuid("realm");
            RealmService.require(c.server(), realm, c.player, Polity.Power.FISCAL_POLICY);
            var preset = RealmDefinitions.active().presets().get(c.id("preset"));
            if (preset == null) throw new Stores.Refusal("realm.mcakingdoms.fiscal.no_preset", "That policy preset is not loaded.");
            var o = RealmService.store(c.server()).commit(c.server(), "preset", s -> {
                var r = s.realms.get(realm);
                // SPEC-11 / LR-13: if charter restricts localTaxation, record 5-day overlord proposal and notify.
                if (DiplomacyService.requiresOverlordApproval(s, realm, "localTaxation")) {
                    return null;
                }
                var terms = Fiscal.copy(preset.terms());
                terms.currency = r.currency;
                terms.purpose = "realm.mcakingdoms.ordinance.purpose.player";
                if (terms.emergency) terms.expiresAt = (s.day() + 1) * RealmState.DAY + 20 * RealmState.DAY;
                return Fiscal.publish(s, realm, terms, (s.day() + 1) * RealmState.DAY, "player:" + c.player.getGameProfile().getName());
            });
            if (o == null) {
                return Outcome.pending(r("done.preset_overlord", "Your vassal charter requires overlord approval for tax changes; a five-day proposal was sent."), realm.toString());
            }
            return Outcome.applied(r("done.preset", "Ordinance v%s published; it takes effect on %s.", o.version, RealmText.day(o.effectiveFrom)), o.id.toString());
        })));
        ActionRegistry.requirements("realm.build", RealmTasks::realmBuildRequirements);
        ActionRegistry.effects("realm.build", RealmTasks::realmBuildEffects);
        add(new Task("realm.build", "Government", "Commission a building",
                "Start a functional building project in the settlement you stand in. Materials are reserved from real stores and a resident builds it stage by stage.",
                false, true, List.of(pick("plan", "Building", c -> fromIds(RealmDefinitions.active().plans().keySet()))),
                c -> c.text("plan") + "|" + state(c).revision + "|" + authorityReviewStampHere(c), c -> guard(() -> {
            dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(c.server()).ensureFreshIfStale();
            var realm = hereOrRefuse(c);
            UUID settlement = settlementHere(c);
            RealmService.requireAt(c.server(), realm.id, settlement, c.player, Polity.Power.BUILD);
            var p = RealmService.store(c.server()).commit(c.server(), "build", s -> ConstructionService.propose(s, realm.id, settlement, c.id("plan"), "commissioned", null, c.operationId()));
            return Outcome.pending(r("done.build", "Commissioned; surveying a plot and reserving materials."), p.id.toString());
        })));
        ActionRegistry.probe("realm.build", (c, operation) -> {
            try {
                var p = state(c).projects.get(UUID.fromString(operation));
                if (p == null) return Optional.empty();
                return Optional.of(switch (p.status) {
                    case COMPLETE -> Outcome.applied(r("check.build_done", "The building project is complete."), operation);
                    case CANCELLED -> Outcome.refused(r("check.build_cancelled", "The building project was cancelled."), operation);
                    case BLOCKED -> Outcome.pending(r("check.build_blocked", "Building project paused: %s.", p.reason.isEmpty() ? RealmText.label(p.status) : tr(p.reason, p.reason)), operation);
                    default -> Outcome.pending(r("check.build_pending", "Building project status: %s.", RealmText.label(p.status)), operation);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        add(new Task("realm.order", "Government", "Order production",
                "Order a number of production cycles in the settlement you stand in. Each cycle needs real workers, inputs, tools and a surveyed site.",
                false, true, List.of(pick("chain", "Work", c -> fromIds(RealmDefinitions.active().chains().keySet())), number("cycles", "Cycles", 4, Constraint.range(1, 64, "", 4))),
                c -> c.text("chain") + "|" + c.text("cycles") + "|" + state(c).revision + "|" + authorityReviewStampHere(c), c -> guard(() -> {
            var realm = hereOrRefuse(c);
            UUID settlement = settlementHere(c);
            RealmService.requireAt(c.server(), realm.id, settlement, c.player, Polity.Power.STORE_MANAGE);
            String chain = c.text("chain");
            int cycles = c.integer("cycles");
            var o = RealmService.store(c.server()).commit(c.server(), "order", s -> {
                UUID opId = c.operationId();
                var existing = s.orders.get(opId);
                if (existing != null) return existing;
                var order = new Society.WorkOrder();
                order.id = opId;
                order.settlement = settlement;
                order.realm = realm.id;
                order.chain = chain;
                order.cyclesWanted = cycles;
                order.priority = 80;
                order.createdAt = s.clock;
                order.nextCycleAt = s.clock;
                order.reason = "ordered by " + c.player.getGameProfile().getName();
                s.orders.put(order.id, order);
                return order;
            });
            return Outcome.pending(r("done.order", "Ordered %s cycles.", cycles), o.id.toString());
        })));
        ActionRegistry.probe("realm.order", (c, operation) -> {
            try {
                var o = state(c).orders.get(UUID.fromString(operation));
                if (o == null) return Optional.empty();
                return Optional.of(switch (o.status) {
                    case DONE -> Outcome.applied(r("check.order_done", "All %s ordered production cycles completed.", o.cyclesWanted), operation);
                    case CANCELLED -> Outcome.refused(r("check.order_cancelled", "The production order was cancelled."), operation);
                    default -> Outcome.pending(r("check.order_pending", "Production order %s: %s of %s cycles complete.", RealmText.label(o.status), o.cyclesDone, o.cyclesWanted), operation);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        add(new Task("realm.mark_worksite", "Government", "Mark a worksite",
                "Approve a quarry or field area centered where you stand so settlement workers may safely gather there without touching other builds.",
                false, true,
                List.of(
                        pick("kind", "Worksite kind", c -> List.of(
                                choice("QUARRY", r("worksite.quarry", "Quarry"), r("worksite.quarry.detail", "Natural or marked stone and ore digging")),
                                choice("FARM", r("worksite.farm", "Field"), r("worksite.farm.detail", "Crop harvesting and replanting")))),
                        number("radius", "Radius (blocks)", 8, Constraint.range(4, 16, "", 8))),
                c -> c.text("kind") + "|" + c.text("radius") + "|" + c.player.blockPosition().asLong() + "|" + state(c).revision,
                c -> guard(() -> {
                    Society.SiteKind kind = "FARM".equalsIgnoreCase(c.text("kind")) ? Society.SiteKind.FARM : Society.SiteKind.QUARRY;
                    int radius = c.integer("radius");
                    Society.WorkArea area = ProductionService.markWorksite(c.player, kind, radius);
                    BlockPos pos = BlockPos.of(area.center);
                    return Outcome.applied(r("done.mark_worksite", "Marked %s worksite at %s, %s, %s (radius %s).",
                            RealmText.label(area.kind), pos.getX(), pos.getY(), pos.getZ(), area.radius), area.id.toString());
                })));
        ActionRegistry.probe("realm.mark_worksite", (c, op) -> {
            try {
                var a = state(c).workAreas.get(UUID.fromString(op));
                return a == null ? Optional.empty()
                        : Optional.of(Outcome.applied(r("check.worksite_active", "Worksite is marked (radius %s).", a.radius), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        add(new Task("realm.clear_worksite", "Government", "Clear a worksite",
                "Remove a previously marked quarry or field worksite from this settlement.",
                false, true,
                List.of(pick("area", "Marked worksite", RealmTasks::markedWorksitesHere)),
                c -> c.text("area") + "|" + state(c).revision,
                c -> guard(() -> {
                    UUID areaId = parseUuidOrNull(c.text("area"));
                    if (areaId == null) throw new Stores.Refusal("realm.mcakingdoms.worksite.not_found", "That worksite is no longer marked.");
                    Society.WorkArea removed = ProductionService.clearWorksite(c.player, areaId);
                    return Outcome.applied(r("done.clear_worksite", "Cleared marked %s worksite.", RealmText.label(removed.kind)), removed.id.toString());
                })));
        ActionRegistry.probe("realm.clear_worksite", (c, op) -> {
            try {
                UUID id = UUID.fromString(op);
                return state(c).workAreas.containsKey(id) ? Optional.empty()
                        : Optional.of(Outcome.applied(r("check.worksite_cleared", "The marked worksite has been removed."), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        add(new Task("realm.answer_trade", "Government", "Answer a food trade offer",
                "Accept or decline a proposed purchase from a neighboring realm. Goods are reserved only when you accept.",
                false, true,
                List.of(
                        pick("contract", "Trade offer", RealmTasks::openTradeOffers),
                        pick("decision", "Decision", c -> List.of(
                                choice("accept", r("trade.accept", "Accept and sell"), r("trade.accept.detail", "Reserve goods and dispatch caravan")),
                                choice("decline", r("trade.decline", "Decline offer"), r("trade.decline.detail", "Keep goods in store"))))),
                c -> c.text("contract") + "|" + c.text("decision") + "|" + state(c).revision,
                c -> guard(() -> {
                    UUID contractId = parseUuidOrNull(c.text("contract"));
                    if (contractId == null) throw new Stores.Refusal("realm.mcakingdoms.trade.not_found", "That trade offer no longer exists.");
                    boolean accept = "accept".equalsIgnoreCase(c.text("decision"));
                    Society.TradeContract answered = TradeService.answer(c.server(), c.player, contractId, accept);
                    return Outcome.applied(accept
                            ? r("done.trade_accepted", "Trade offer accepted for %s. Goods reserved for dispatch.", answered.price)
                            : r("done.trade_declined", "Trade offer declined. No goods were reserved."), answered.id.toString());
                })));
        ActionRegistry.probe("realm.answer_trade", (c, op) -> {
            try {
                var tc = state(c).contracts.get(UUID.fromString(op));
                if (tc == null) return Optional.empty();
                return Optional.of(switch (tc.status) {
                    case PROPOSED -> Outcome.pending(r("check.trade_proposed", "Trade offer is still awaiting an answer."), op);
                    case ACCEPTED, IN_TRANSIT, DELIVERED, SETTLED -> Outcome.applied(r("check.trade_accepted", "Trade offer was accepted."), op);
                    default -> Outcome.applied(r("check.trade_declined", "Trade offer was declined or cancelled."), op);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        add(new Task("realm.job", "Government", "Post a supply job",
                "Ask for goods to be delivered to this settlement, with a reward set aside now from the treasury. An unfunded job is never posted.",
                false, true, List.of(text("item", "Item id (e.g. minecraft:bread)"), number("count", "How many", 16, Constraint.range(1, 2304, "", 16)),
                number("reward", "Reward", 4, Constraint.range(0, 100_000, "", 4))), c -> c.text("item") + "|" + c.text("count") + "|" + c.text("reward") + "|" + state(c).revision, c -> guard(() -> {
            var realm = hereOrRefuse(c);
            RealmService.require(c.server(), realm.id, c.player, Polity.Power.APPROPRIATE);
            UUID settlement = settlementHere(c);
            String item = c.text("item").strip();
            if (RealmItems.item(item).isEmpty()) throw new Stores.Refusal("realm.mcakingdoms.job.no_item", "That item does not exist.");
            long count = c.number("count"), reward = c.number("reward");
            var j = RealmService.store(c.server()).commit(c.server(), "post-job", s -> JobService.offer(s, realm.id, settlement, Society.JobKind.DELIVER, c.operationId(), "posted",
                    List.of(Stack.of(item, count)), reward, "realm.mcakingdoms.job.title.supply", "realm.mcakingdoms.job.detail.supply", 6 * RealmState.DAY)
                    .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.job.unfunded", "The treasury cannot set aside that reward.")));
            return Outcome.applied(r("done.job", "Job posted with its reward reserved."), j.id.toString());
        })));
        add(new Task("realm.muster", "Conflict", "Muster an army",
                "Raise soldiers from free adults of the settlement you stand in, equipped from its armoury; the civilian floor stays at work. Choose a purpose first, then a target settlement.",
                false, true, List.of(
                pick("purpose", "Purpose", c -> List.of(
                        Choice.of("defend_here", r("purpose.defend_here", "Defend here")),
                        Choice.of("defend_ally", r("purpose.defend_ally", "Help an ally")),
                        Choice.of("raid", r("goal.raid", "Raid supplies")),
                        Choice.of("vassalize", r("goal.vassalize", "Impose a protection charter")),
                        Choice.of("occupy", r("goal.occupy", "Occupy")))),
                new Field("target", "Target settlement (optional)", "interaction.mcakingdoms.help.pick", Kind.CHOICE, "", true, RealmTasks::musterTargets, ""),
                number("size", "Soldiers", 4, Constraint.range(1, 64, "", 4)),
                new Field("doctrine", "Doctrine (optional)", "interaction.mcakingdoms.help.pick", Kind.CHOICE, "mcakingdoms:restrained", true, RealmTasks::musterDoctrines, "")),
                c -> c.text("purpose") + "|" + c.text("target") + "|" + c.text("size") + "|" + c.text("doctrine") + "|" + state(c).revision, c -> guard(() -> {
            var realm = hereOrRefuse(c);
            RealmService.require(c.server(), realm.id, c.player, Polity.Power.MILITARY);
            UUID home = settlementHere(c);
            int maxAllowed = WarService.availableToMuster(c.server(), state(c), home);
            int size = c.integer("size");
            if (maxAllowed <= 0) {
                throw new Stores.Refusal("realm.mcakingdoms.army.floor", "Mustering more soldiers would take people from essential civilian work.");
            }
            if (size > maxAllowed) {
                throw new Stores.Refusal("realm.mcakingdoms.army.size_limit",
                        "At most %s soldiers can be raised here right now.", maxAllowed);
            }
            String purpose = c.text("purpose");
            if (purpose.isBlank()) purpose = "defend_here";
            String doctrine = c.text("doctrine");
            if (doctrine.isBlank()) doctrine = "mcakingdoms:restrained";
            UUID rawTarget = c.text("target").isEmpty() ? null : c.uuid("target");
            Conflict.ArmyMode mode = switch (purpose) {
                case "defend_here", "defend_ally" -> Conflict.ArmyMode.DEFEND;
                case "raid" -> Conflict.ArmyMode.RAID;
                case "vassalize" -> Conflict.ArmyMode.VASSALIZE;
                default -> Conflict.ArmyMode.CONQUER;
            };
            String goal = switch (mode) {
                case DEFEND -> "defend";
                case RAID -> "raid";
                case VASSALIZE -> "vassal:mcakingdoms:tributary";
                case CONQUER -> "occupy";
            };
            if (mode != Conflict.ArmyMode.DEFEND && rawTarget == null) {
                throw new Stores.Refusal("realm.mcakingdoms.army.target_required", "Choose a target settlement for an offensive march.");
            }
            final String finalDoctrine = doctrine;
            final UUID targetSettlement = "defend_here".equals(purpose) ? null : rawTarget;
            if (dev.otectus.mcakingdoms.warfare.WarfareConfig.usesNativeRealmArmies(c.server())) {
                throw new Stores.Refusal("warfare.mcakingdoms.company.use_native_warfare",
                        "This world uses Native Warfare companies for field forces; open the War Room or Raise a native company instead.");
            }
            var army = RealmService.store(c.server()).commit(c.server(), "muster", s -> {
                UUID resolvedTarget = targetSettlement;
                if (resolvedTarget != null && !s.sovereignty.containsKey(resolvedTarget) && s.realms.containsKey(resolvedTarget)) {
                    // Backward-compatible fallback if an older caller passed a realm ID instead of a settlement ID.
                    resolvedTarget = s.realms.get(resolvedTarget).capital;
                }
                return WarService.muster(c.server(), s, realm.id, home, size, resolvedTarget, mode, goal, finalDoctrine);
            });
            return Outcome.pending(r("done.muster", "%s soldiers mustering. A battle starts only when a player of either side is near.", army.roster.size()), army.id.toString());
        })));
        ActionRegistry.probe("realm.muster", (c, operation) -> {
            try {
                var army = state(c).armies.get(UUID.fromString(operation));
                if (army == null) return Optional.empty();
                return Optional.of(army.status == Conflict.ArmyStatus.DISBANDED
                        ? Outcome.applied(r("check.army_disbanded", "The army has disbanded and returned home."), operation)
                        : Outcome.pending(r("check.army_status", "Army status: %s (%s soldiers).", RealmText.label(army.status), army.roster.size()), operation));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        add(new Task("realm.army_home", "Conflict", "Bring an army home",
                "Order your realm's armies home: they withdraw, return surviving equipment to the armoury and resume their trades.",
                false, true, List.of(pick("realm", "Realm", c -> myRealms(c, Polity.Power.MILITARY))), RealmTasks::armyHomeVersion, c -> guard(() -> {
            UUID realm = c.uuid("realm");
            RealmService.require(c.server(), realm, c.player, Polity.Power.MILITARY);
            int n = RealmService.store(c.server()).commit(c.server(), "army-home", s -> {
                int count = 0;
                for (var a : s.armies.values()) if (realm.equals(a.realm) && a.status != Conflict.ArmyStatus.DISBANDED) { WarService.orderHome(s, a); count++; }
                return count;
            });
            return Outcome.applied(r("done.home", "%s armies ordered home.", n), realm.toString());
        })));
        ActionRegistry.probe("realm.army_home", (c, op) -> {
            try {
                UUID realm = UUID.fromString(op);
                long active = state(c).armies.values().stream().filter(a -> realm.equals(a.realm) && a.status != Conflict.ArmyStatus.DISBANDED).count();
                return Optional.of(active == 0 ? Outcome.applied(r("check.army_disbanded", "The army has disbanded and returned home."), op)
                        : Outcome.pending(r("done.home", "%s armies ordered home.", active), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });

        // Diplomacy and vassalage.
        add(new Task("realm.charter_propose", "Government", "Propose a vassal charter",
                "Propose a charter between your realm and another, from a template: tribute, aid, protection and autonomy are fixed in writing. The other realm decides; NPC rulers weigh it themselves.",
                false, true, List.of(pick("realm", "Your realm", c -> myRealms(c, Polity.Power.VASSALAGE)), pick("other", "Other realm", RealmTasks::knownRealms),
                pick("role", "Your realm will be", c -> List.of(Choice.of("overlord", r("role.overlord", "Overlord")), Choice.of("vassal", r("role.vassal", "Vassal")))),
                pick("template", "Terms", c -> fromIds(RealmDefinitions.active().charters().keySet()))),
                c -> c.text("realm") + "|" + c.text("other") + "|" + c.text("role") + "|" + c.text("template") + "|" + state(c).revision, c -> guard(() -> {
            UUID mine = c.uuid("realm"), other = c.uuid("other");
            RealmService.require(c.server(), mine, c.player, Polity.Power.VASSALAGE);
            boolean overlord = c.text("role").equals("overlord");
            var template = RealmDefinitions.active().charters().get(c.id("template"));
            if (template == null) throw new Stores.Refusal("realm.mcakingdoms.vassal.no_template", "Those charter terms are not loaded.");
            var ch = RealmService.store(c.server()).commit(c.server(), "charter", s -> {
                var charter = DiplomacyService.propose(s, overlord ? mine : other, overlord ? other : mine, template.clauses(), Diplomacy.Origin.NEGOTIATED, null, c.player.getGameProfile().getName(), c.player.getUUID());
                DiplomacyService.sign(s, charter, mine, c.player.getGameProfile().getName(), charter.termsHash);
                var otherRealm = s.realms.get(other);
                boolean npc = otherRealm != null && RealmService.npcRuled(c.server(), otherRealm);
                if (npc) {
                    boolean accepts = overlord ? DiplomacyService.vassalAccepts(s, charter, 20) : DiplomacyService.overlordAccepts(s, charter);
                    String signerName = RealmService.ruler(c.server(), otherRealm).map(r -> r.name).filter(n -> !n.isBlank()).orElse(otherRealm.name);
                    if (accepts) DiplomacyService.sign(s, charter, other, signerName, charter.termsHash);
                    else DiplomacyService.decline(s, charter, other, otherRealm.name);
                }
                return charter;
            });
            return switch (ch.state) {
                case ACTIVE -> Outcome.applied(r("done.charter_active", "Both realms signed; the charter is in effect."), ch.id.toString());
                case DECLINED -> Outcome.refused(r("done.charter_declined", "The other ruler declined these terms."), ch.id.toString());
                default -> Outcome.pending(r("done.charter_pending", "Proposed; waiting for the other realm's signature."), ch.id.toString());
            };
        })));
        ActionRegistry.probe("realm.charter_propose", charterProbe());
        add(new Task("realm.charter_sign", "Government", "Sign a vassal charter", "Sign a proposed charter between your realm and another, on the exact terms shown.",
                false, true, List.of(pick("charter", "Charter", RealmTasks::pendingCharters)), c -> c.text("charter") + "|" + state(c).revision, c -> guard(() -> {
            UUID id = c.uuid("charter");
            String hash = c.meta("charter", "hash");
            var ch = RealmService.store(c.server()).commit(c.server(), "charter-sign", s -> {
                var charter = s.charters.get(id);
                if (charter == null) throw new Stores.Refusal("realm.mcakingdoms.vassal.not_open", "This charter is not awaiting signatures.");
                UUID realm = RealmService.officeRealms(c.server(), c.player.getUUID()).stream().filter(r -> r.equals(charter.overlord) || r.equals(charter.vassal))
                        .filter(r -> RealmService.can(c.server(), r, c.player.getUUID(), Polity.Power.VASSALAGE)).findFirst()
                        .orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.refusal.power", "You do not hold an office of this realm that may do this (%s).", "vassalage"));
                DiplomacyService.sign(s, charter, realm, c.player.getGameProfile().getName(), hash);
                return charter;
            });
            return ch.state == Diplomacy.CharterState.ACTIVE ? Outcome.applied(r("done.charter_active", "Both realms signed; the charter is in effect."), id.toString())
                    : Outcome.pending(r("done.charter_pending", "Proposed; waiting for the other realm's signature."), id.toString());
        })));
        ActionRegistry.probe("realm.charter_sign", charterProbe());
        add(new Task("realm.charter_end", "Government", "Release a vassal or claim independence",
                "As overlord, release your vassal. As vassal, claim independence: it ends peacefully when the overlord breached the charter, and otherwise needs a war of independence.",
                false, true, List.of(pick("charter", "Charter", RealmTasks::activeCharters)), RealmTasks::charterVersion, c -> guard(() -> {
            UUID id = c.uuid("charter");
            boolean ended = RealmService.store(c.server()).commit(c.server(), "charter-end", s -> {
                var charter = s.charters.get(id);
                if (charter == null) throw new Stores.Refusal("realm.mcakingdoms.vassal.not_active", "This charter is not in effect.");
                if (RealmService.can(c.server(), charter.overlord, c.player.getUUID(), Polity.Power.VASSALAGE)) { DiplomacyService.release(s, charter, c.player.getGameProfile().getName()); return true; }
                if (RealmService.can(c.server(), charter.vassal, c.player.getUUID(), Polity.Power.VASSALAGE)) return DiplomacyService.claimIndependence(s, charter, c.player.getGameProfile().getName());
                throw new Stores.Refusal("realm.mcakingdoms.refusal.power", "You do not hold an office of this realm that may do this (%s).", "vassalage");
            });
            return ended ? Outcome.applied(r("done.charter_ended", "The charter has ended; each realm keeps what is its own."), id.toString())
                    : Outcome.refused(r("done.independence_war", "No recorded breach by the overlord: independence would need a war, which a battle near the realms must decide."), id.toString());
        })));
        ActionRegistry.probe("realm.charter_end", charterProbe());

        // Petitions and service.
        add(new Task("realm.petition", "Government", "Petition the ruler",
                "Ask the ruler of the realm you stand in for relief, lower taxes, an exemption, a building, food imports, protection or peace. Name an open post when applying for office, and choose a favour explicitly if you want to spend one.",
                false, true, List.of(
                        pick("kind", "Request", c -> enums(Conflict.PetitionKind.values())),
                        new Field("role", "Requested court post (optional)", "interaction.mcakingdoms.help.pick", Kind.CHOICE, "", true, RealmTasks::ordinaryRoleChoices, "").after("kind"),
                        new Field("favor", "Offer a favour (optional)", "interaction.mcakingdoms.help.pick", Kind.CHOICE, "", true, RealmTasks::availableFavorChoices, "").after("kind"),
                        text("text", "Your words", "", true)),
                RealmTasks::petitionVersion, c -> guard(() -> {
            var realm = hereOrRefuse(c);
            Polity.Role role = c.text("role").isBlank() ? null : Polity.Role.valueOf(c.text("role").toUpperCase(Locale.ROOT));
            UUID favorId = c.text("favor").isBlank() ? null : c.uuid("favor");
            var p = RealmService.store(c.server()).commit(c.server(), "petition", s -> RealmPetitions.file(c.server(), s, realm.id, c.player,
                    Conflict.PetitionKind.valueOf(c.text("kind").toUpperCase(Locale.ROOT)), c.text("text"), role, favorId));
            return p.status == Conflict.PetitionStatus.GRANTED ? Outcome.applied(PlayerWords.component(p.reason), p.id.toString())
                    : p.status == Conflict.PetitionStatus.REFUSED ? Outcome.refused(PlayerWords.component(p.reason), p.id.toString())
                    : Outcome.pending(r("done.petition", "Your petition is with the court."), p.id.toString());
        })));
        ActionRegistry.probe("realm.petition", (c, operation) -> {
            try {
                var p = state(c).petitions.get(UUID.fromString(operation));
                if (p == null) return Optional.empty();
                return Optional.of(switch (p.status) {
                    case GRANTED -> Outcome.applied(p.reason.isEmpty() ? r("check.petition_granted", "The court granted your petition.") : PlayerWords.component(p.reason), operation);
                    case REFUSED, WITHDRAWN -> Outcome.refused(p.reason.isEmpty() ? r("check.petition_refused", "The court declined your petition.") : PlayerWords.component(p.reason), operation);
                    case OPEN -> Outcome.pending(r("done.petition", "Your petition is with the court."), operation);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });

        // 0.6.0 Native court staffing & human-ruler petition resolution.
        add(new Task("realm.appoint_official", "Government", "Appoint a native court official",
                "Appoint an eligible adult resident or send a court offer to another player for a vacant ordinary court post (including Treasurer and Clerk).",
                false, true, List.of(
                        pick("realm", "Realm", c -> myRealms(c, Polity.Power.APPOINT)),
                        pick("role", "Court post", RealmTasks::vacantCourtRoles).after("realm"),
                        pick("person", "Candidate", "person")),
                RealmTasks::courtSeatVersion, c -> guard(() -> {
            UUID realmId = c.uuid("realm");
            Polity.Role role = Polity.Role.valueOf(c.text("role").toUpperCase(Locale.ROOT));
            var entity = BasicTargets.entity(c, "person");
            boolean isPlayer = entity instanceof net.minecraft.world.entity.player.Player;
            Polity.PersonRef incoming = new Polity.PersonRef(entity.getUUID(), isPlayer, entity.getName().getString());
            Polity.Realm realm = state(c).realms.get(realmId);
            long gen = realm == null ? 0L : RealmService.seatGeneration(realm.court, role);
            boolean inPerson = !isPlayer && entity.distanceToSqr(c.player) <= 64.0;
            String res = RealmService.appointOrReplaceOfficial(c.player, c.operationId(), realmId, role, null, incoming, gen, inPerson, "");
            return res.startsWith("offer:")
                    ? Outcome.pending(r("court.offer_sent", "Court offer sent; awaiting acceptance."), res.substring(6))
                    : Outcome.applied(r("court.committed", "Court appointment recorded."), realmId + ":" + role.name());
        })));
        add(new Task("realm.replace_official", "Government", "Replace a native court official",
                "Atomically replace the current holder of an ordinary court post, or send a replacement offer while the current holder remains in office.",
                false, true, List.of(
                        pick("realm", "Realm", c -> myRealms(c, Polity.Power.APPOINT)),
                        pick("role", "Occupied post", RealmTasks::occupiedCourtRoles).after("realm"),
                        pick("person", "Incoming candidate", "person")),
                RealmTasks::courtSeatVersion, c -> guard(() -> {
            UUID realmId = c.uuid("realm");
            Polity.Role role = Polity.Role.valueOf(c.text("role").toUpperCase(Locale.ROOT));
            var entity = BasicTargets.entity(c, "person");
            boolean isPlayer = entity instanceof net.minecraft.world.entity.player.Player;
            Polity.PersonRef incoming = new Polity.PersonRef(entity.getUUID(), isPlayer, entity.getName().getString());
            Polity.Realm realm = state(c).realms.get(realmId);
            Polity.PersonRef expected = realm == null ? null : realm.court.officials.get(role);
            long gen = realm == null ? 0L : RealmService.seatGeneration(realm.court, role);
            boolean inPerson = !isPlayer && entity.distanceToSqr(c.player) <= 64.0;
            String res = RealmService.appointOrReplaceOfficial(c.player, c.operationId(), realmId, role, expected, incoming, gen, inPerson, "");
            return res.startsWith("offer:")
                    ? Outcome.pending(r("court.offer_sent", "Court offer sent; awaiting acceptance."), res.substring(6))
                    : Outcome.applied(r("court.committed", "Court appointment recorded."), realmId + ":" + role.name());
        })));
        add(new Task("realm.dismiss_official", "Government", "Dismiss a native court official",
                "Relieve an ordinary court official of duty and pause automatic re-hiring for that seat for three days.",
                false, true, List.of(
                        pick("realm", "Realm", c -> myRealms(c, Polity.Power.APPOINT)),
                        pick("role", "Occupied post", RealmTasks::occupiedCourtRoles).after("realm")),
                RealmTasks::courtSeatVersion, c -> guard(() -> {
            UUID realmId = c.uuid("realm");
            Polity.Role role = Polity.Role.valueOf(c.text("role").toUpperCase(Locale.ROOT));
            RealmService.dismissOfficial(c.player, c.operationId(), realmId, role);
            return Outcome.applied(r("court.dismissed", "Official relieved of duty; automatic staffing paused for three days."), realmId + ":" + role.name());
        })));
        add(new Task("realm.resign_official", "Government", "Step down from a court post",
                "Resign from one ordinary native court post you currently hold.",
                false, true, List.of(
                        pick("realm", "Realm", RealmTasks::myHeldCourtRealms),
                        pick("role", "Your court post", RealmTasks::myHeldCourtRoles).after("realm")),
                RealmTasks::courtSeatVersion, c -> guard(() -> {
            UUID realmId = c.uuid("realm");
            Polity.Role role = Polity.Role.valueOf(c.text("role").toUpperCase(Locale.ROOT));
            RealmService.resignOfficial(c.player, c.operationId(), realmId, role);
            return Outcome.applied(r("court.resigned", "You stepped down from the court post."), realmId + ":" + role.name());
        })));
        add(new Task("realm.answer_offer", "Government", "Answer a court offer",
                "Accept or decline a pending native court appointment or replacement offer addressed to you.",
                false, true, List.of(
                        pick("offer", "Court offer", RealmTasks::myCourtOffers),
                        toggle("accept", "Accept this court post?")),
                RealmTasks::courtOfferVersion, c -> guard(() -> {
            UUID offerId = c.uuid("offer");
            boolean accept = c.bool("accept");
            String res = RealmService.answerCourtOffer(c.player, c.operationId(), offerId, accept);
            return Outcome.applied(accept ? r("court.offer_accepted", "You accepted the court post.")
                    : r("court.offer_declined", "You declined the court offer."), offerId.toString());
        })));
        add(new Task("realm.withdraw_offer", "Government", "Withdraw a court offer",
                "Withdraw a pending native court offer and release the seat's automation hold; any current holder remains in place.",
                false, true, List.of(pick("offer", "Court offer", RealmTasks::withdrawableCourtOffers)),
                RealmTasks::courtOfferVersion, c -> guard(() -> {
            UUID offerId = c.uuid("offer");
            RealmService.withdrawCourtOffer(c.player, c.operationId(), offerId);
            return Outcome.applied(r("court.offer_withdrawn", "Court offer withdrawn."), offerId.toString());
        })));
        add(new Task("realm.release_staffing_hold", "Government", "Let the ruler choose",
                "Release a post-dismissal hiring hold so automatic court staffing can fill vacant seats again.",
                false, true, List.of(
                        pick("realm", "Realm", c -> myRealms(c, Polity.Power.APPOINT)),
                        new Field("role", "Specific post (blank for all)", "interaction.mcakingdoms.help.pick", Kind.CHOICE, "", true, RealmTasks::ordinaryRoleChoices, "").after("realm")),
                RealmTasks::courtSeatVersion, c -> guard(() -> {
            UUID realmId = c.uuid("realm");
            Polity.Role role = c.text("role").isBlank() ? null : Polity.Role.valueOf(c.text("role").toUpperCase(Locale.ROOT));
            RealmService.releaseStaffingHold(c.player, c.operationId(), realmId, role);
            return Outcome.applied(r("court.hold_released", "Automatic staffing hold released."), realmId.toString());
        })));
        add(new Task("realm.decide_petition", "Government", "Hear a court petition",
                "Review and decide an open petition addressed to a realm you govern, applying its real effects or declining with a reason.",
                false, true, List.of(
                        pick("petition", "Open petition", RealmTasks::hearablePetitions),
                        toggle("grant", "Grant this petition?"),
                        text("reason", "Reason (optional)", "", true)),
                RealmTasks::singlePetitionVersion, c -> guard(() -> {
            UUID pid = c.uuid("petition");
            boolean grant = c.bool("grant");
            var p = RealmPetitions.decideByPlayer(c.server(), c.player, pid, grant, c.text("reason"));
            return grant ? Outcome.applied(tr(p.reason, p.reason), pid.toString())
                    : Outcome.applied(r("court.petition_declined", "Petition declined and recorded."), pid.toString());
        })));
        add(new Task("realm.withdraw_petition", "Government", "Withdraw my petition",
                "Withdraw one of your open court petitions and release any favour offered with it.",
                false, true, List.of(pick("petition", "Your open petition", RealmTasks::myOpenPetitions)),
                RealmTasks::singlePetitionVersion, c -> guard(() -> {
            UUID pid = c.uuid("petition");
            RealmPetitions.withdrawByPetitioner(c.server(), c.player, pid);
            return Outcome.applied(r("court.petition_withdrawn", "Petition withdrawn."), pid.toString());
        })));
        registerAdditionalProbes();

        // Covert operations.
        add(new Task("covert.scout", "Conflict", "Scout this settlement",
                "Observe the settlement you stand in: its realm and public court, its approximate guard strength, whether it keeps an armoury, caravans nearby and captives held here. Reports are dated and approximate.",
                false, true, List.of(), c -> "scout|" + state(c).revision, c -> guard(() -> {
            CovertService.scout(c.player);
            return Outcome.applied(r("done.scouted", "Your observations are recorded and shared with your realm."), "");
        })));
        add(new Task("covert.plan", "Conflict", "Plan a covert operation",
                "On your realm's authority, plan a rescue, sabotage, cargo theft, kidnapping or assassination against a target you know of. The act itself needs you there, the equipment, and the event gate.",
                false, true, List.of(pick("type", "Operation", c -> enums(new Conflict.MissionType[]{Conflict.MissionType.RESCUE, Conflict.MissionType.SABOTAGE, Conflict.MissionType.CARGO_THEFT, Conflict.MissionType.KIDNAPPING, Conflict.MissionType.ASSASSINATION})),
                pick("target", "Target", RealmTasks::missionTargets).after("type")), c -> c.text("type") + "|" + c.text("target") + "|" + state(c).revision, c -> guard(() -> {
            var m = CovertService.plan(c.player, Conflict.MissionType.valueOf(c.text("type").toUpperCase(Locale.ROOT)), target(c, c.text("target")));
            return Outcome.pending(r("done.planned", "Planned. Reach the target, then use Act on my operation. Equipment: %s.", RealmItems.describe(m.equipment)), m.id.toString());
        })));
        ActionRegistry.probe("covert.plan", missionProbe());
        add(new Task("covert.act", "Conflict", "Act on my operation",
                "Carry out your operation's act where you stand: free the captive, sabotage the armoury, take cargo, or seize the official. An assassination is your own fight.",
                false, true, List.of(pick("mission", "Operation", RealmTasks::myMissions)), c -> c.text("mission") + "|" + state(c).revision, c -> guard(() -> {
            var m = CovertService.act(c.player, c.uuid("mission"));
            return Outcome.pending(r("done.acted", "Done here. Now get out: %s.", RealmText.label(m.stage)), m.id.toString());
        })));
        ActionRegistry.probe("covert.act", missionProbe());
        add(new Task("covert.abort", "Conflict", "Abort my operation", "Call off your current operation; anyone you were escorting is let go.",
                false, true, List.of(pick("mission", "Operation", RealmTasks::myMissions)), c -> c.text("mission") + "|" + state(c).revision, c -> guard(() -> {
            CovertService.abort(c.player, c.uuid("mission"));
            return Outcome.applied(r("done.aborted", "Operation called off."), c.text("mission"));
        })));

        add(new Task("realm.diagnostics", "Administration", "Living Realms status",
                "Store health, simulation clock, queues, waiting events, unconfirmed transfers and paused subsystems. Operators only; read-only.",
                true, false, List.of(), c -> "status", c -> new ArrayList<Object>(RealmViews.status(c.server()))));
        add(new Task("realm.resolve_treasury", "Administration", "Resolve a quarantined treasury",
                "Choose the surviving hall treasury store for a realm held for review, closing empty duplicates without moving money or deleting history. Operators only.",
                true, true, List.of(
                        pick("realm", "Realm", RealmTasks::quarantinedRealms),
                        pick("store", "Surviving treasury store", RealmTasks::quarantineCandidateStores).after("realm"),
                        text("note", "Audit note", "", true)),
                c -> c.text("realm") + "|" + c.text("store") + "|" + state(c).revision,
                c -> guard(() -> {
                    var res = TreasuryResolver.resolveQuarantine(c.server(), c.uuid("realm"), c.uuid("store"), c.text("note"));
                    return Outcome.applied(r("done.treasury_resolved", "Treasury resolved and recorded for review."),
                            res.store() == null ? c.text("store") : res.store().id.toString());
                })));
    }

    private static List<Choice> quarantinedRealms(Context c) {
        var out = new ArrayList<Choice>();
        RealmState s = state(c);
        for (var realm : s.realms.values()) {
            var res = TreasuryResolver.inspect(s, realm.id);
            if (res.status() == TreasuryResolver.Status.QUARANTINED) {
                out.add(choice(realm.id.toString(), Component.literal(realm.name), Component.literal(res.reasonKey())));
            }
        }
        return out;
    }

    private static List<Choice> quarantineCandidateStores(Context c) {
        var out = new ArrayList<Choice>();
        String realmText = c.text("realm");
        if (realmText.isBlank()) return out;
        try {
            UUID realmId = UUID.fromString(realmText);
            RealmState s = state(c);
            var currency = s.currencyOf(realmId);
            for (var st : s.stores.values()) {
                if (st.kind != Economy.StoreKind.TREASURY || st.closed) continue;
                if (!realmId.equals(st.realm) && !realmId.equals(st.owner)) continue;
                out.add(choice(st.id.toString(),
                        Component.literal(st.name + " (" + st.id.toString().substring(0, 8) + ")"),
                        r("treasury.candidate_detail", "%s %s · settlement %s",
                                currency.value(st.contents), currency.unit, st.settlement)));
            }
        } catch (IllegalArgumentException ignored) { }
        return out;
    }

    private static List<Requirement> fundPurseRequirements(Context c) {
        var out = new ArrayList<Requirement>();
        var rawRead = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readBalance(c.player);
        String storeText = c.text("store");
        if (storeText.isBlank()) {
            Component detail;
            if (rawRead.isOk()) {
                detail = r("fund_purse.req.raw_bronze", "%s bronze", rawRead.bronze());
            } else {
                var refused = CustodyService.purseReadRefusal(rawRead.status());
                detail = Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args);
            }
            out.add(Requirement.of(rawRead.isOk(), r("fund_purse.req.purse", "Purse balance"), detail));
            return out;
        }
        try {
            var s = state(c);
            var store = s.stores.get(UUID.fromString(storeText));
            if (store == null || store.closed) return out;
            var currency = s.currencyOf(store.realm);
            var scale = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.bronzePerMinorUnit(currency);
            if (scale.isEmpty()) {
                out.add(new Requirement(r("fund_purse.req.currency", "Realm currency"), Requirement.Check.UNMET,
                        Component.translatableWithFallback("realm.mcakingdoms.purse.unsupported", "This realm's currency does not use Numismatic Overhaul coins.")));
                return out;
            }
            out.add(new Requirement(r("fund_purse.req.currency", "Realm currency"), Requirement.Check.MET,
                    r("fund_purse.req.currency_ok", "%s (%s bronze per unit)", currency.id, scale.getAsLong())));
            var mb = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.readMinorBalance(c.player, currency);
            if (!mb.isOk()) {
                var refused = CustodyService.purseReadRefusal(mb.status());
                out.add(new Requirement(r("fund_purse.req.purse", "Purse balance"), Requirement.Check.UNMET,
                        Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args)));
                return out;
            }
            long needed = 1L;
            if (!c.text("amount").isBlank()) {
                try { needed = Math.max(1L, Long.parseLong(c.text("amount").strip())); } catch (NumberFormatException ignored) { }
            }
            Component detail = mb.bronzeRemainder() > 0
                    ? r("fund_purse.req.balance_remainder", "%s %s (+ %s bronze below 1 unit)", mb.minorUnits(), currency.unit, mb.bronzeRemainder())
                    : r("fund_purse.req.balance", "%s %s (%s bronze)", mb.minorUnits(), currency.unit, mb.bronzeBalance());
            out.add(Requirement.of(mb.minorUnits() >= needed, r("fund_purse.req.purse", "Purse balance"), detail));
        } catch (IllegalArgumentException ignored) { }
        return out;
    }

    private static List<Object> fundPurseEffects(Context c) {
        var out = new ArrayList<Object>();
        try {
            var s = state(c);
            var store = s.stores.get(c.uuid("store"));
            if (store == null || store.closed) return out;
            var currency = s.currencyOf(store.realm);
            long amount = c.number("amount");
            if (amount <= 0) return out;
            var cost = dev.otectus.mcakingdoms.compat.currency.NumismaticPurseBridge.exactBronzeCost(amount, currency);
            if (cost.isEmpty()) return out;
            out.add(r("fund_purse.effect", "Debits %s bronze (%s %s) from your Numismatic purse into %s; any bronze remainder stays in your purse. Counts after your next save.",
                    cost.getAsLong(), amount, currency.unit, store.name));
        } catch (RuntimeException ignored) { }
        return out;
    }

    private static Component fundPurseApplyLabel(Context c) {
        long amount = c.number("amount");
        return r("fund_purse.apply", "Deposit %s from purse", amount);
    }

    private static ActionRegistry.Probe custodyProbe(String doneKey, String doneFallback) {
        return (c, operation) -> {
            try {
                UUID op = UUID.fromString(operation);
                var pending = CustodyService.pending(c.server(), op);
                if (pending.isPresent()) {
                    return Optional.of(Outcome.pending(r("check.pending", "Still waiting for your progress to be saved."), operation));
                }
                var outcome = state(c).custodyOutcomes.get(op);
                if (outcome != null && c.player.getUUID().equals(outcome.player)) {
                    return Optional.of(switch (outcome.state) {
                        case "CREDITED" -> Outcome.applied(r(doneKey, doneFallback), operation);
                        case "REVERSED" -> Outcome.refused(r("check.reversed",
                                "This transfer could not be confirmed and was returned to its source."), operation);
                        case "PENDING" -> Outcome.pending(r("check.pending", "Still waiting for your progress to be saved."), operation);
                        default -> Outcome.of(Outcome.State.UNKNOWN, r("check.unknown",
                                "The receipt for this operation could not be confirmed cleanly. Check your records before retrying."), operation);
                    });
                }
                return Optional.of(Outcome.of(Outcome.State.UNKNOWN, r("check.unknown",
                        "No confirmed receipt matches this operation yet. Check your records before retrying."), operation));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        };
    }

    private static ActionRegistry.Probe multiCustodyProbe(String doneKey, String doneFallback) {
        return (c, operation) -> {
            if (operation == null || operation.isBlank()) return Optional.empty();
            String[] parts = operation.split(",");
            boolean anyPending = false, anyReversed = false, anyUnknown = false, anyCredited = false;
            RealmState s = state(c);
            for (String raw : parts) {
                try {
                    UUID op = UUID.fromString(raw.strip());
                    if (CustodyService.pending(c.server(), op).isPresent()) { anyPending = true; continue; }
                    var co = s.custodyOutcomes.get(op);
                    if (co == null || !c.player.getUUID().equals(co.player)) { anyUnknown = true; continue; }
                    switch (co.state) {
                        case "CREDITED" -> anyCredited = true;
                        case "REVERSED" -> anyReversed = true;
                        case "PENDING" -> anyPending = true;
                        default -> anyUnknown = true;
                    }
                } catch (IllegalArgumentException bad) { return Optional.empty(); }
            }
            if (anyPending) return Optional.of(Outcome.pending(r("check.pending", "Still waiting for your progress to be saved."), operation));
            if (anyReversed && !anyCredited) return Optional.of(Outcome.refused(r("check.reversed",
                    "This transfer could not be confirmed and was returned to its source."), operation));
            if (anyCredited && !anyReversed && !anyUnknown) return Optional.of(Outcome.applied(r(doneKey, doneFallback), operation));
            return Optional.of(Outcome.of(Outcome.State.UNKNOWN, r("check.unknown",
                    "One or more receipts could not be confirmed cleanly. Check your records before retrying."), operation));
        };
    }

    private static String authorityReviewStampHere(Context c) {
        var settOpt = RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition());
        UUID sId = settOpt.map(dev.otectus.mcakingdoms.api.SettlementView::id).orElse(null);
        UUID rId = sId == null ? null : RealmService.realmOf(c.server(), sId).map(r -> r.id).orElse(null);
        return authorityReviewStamp(c, rId, sId);
    }

    private static String authorityReviewStamp(Context c, UUID realmId, UUID settlementId) {
        var server = c.server();
        var s = state(c);
        var realm = realmId == null ? null : s.realms.get(realmId);
        String kingdom = realm != null && realm.legacyKingdom != null && !realm.legacyKingdom.isBlank()
                ? realm.legacyKingdom
                : (settlementId == null ? "" : dev.otectus.mcakingdoms.api.McaKingdomsApi.get(server).getSettlement(settlementId).map(v -> v.kingdomId().toString()).orElse(""));
        String capFp = "";
        try {
            capFp = dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).authorityRevisionFingerprint(kingdom, settlementId);
        } catch (RuntimeException ignored) { }
        String rulerFp = realm == null ? "none" : RealmService.ruler(server, realm).map(r -> r.id + ":" + r.player).orElse("vacant");
        String powersFp = realm == null ? "[]" : RealmService.powers(server, realm, c.player.getUUID(), settlementId, true).toString();
        return realmId + "|" + settlementId + "|" + rulerFp + "|" + powersFp + "|" + capFp;
    }

    private static List<Requirement> realmBuildRequirements(Context c) {
        var out = new ArrayList<Requirement>();
        if (!dev.otectus.mcakingdoms.realm.RealmConfig.enabled()) {
            out.add(new Requirement(r("build.req.module", "Living Realms"), Requirement.Check.UNMET,
                    r("build.req.module_disabled", "Living Realms is disabled in server configuration.")));
            return out;
        }
        var server = c.server();
        try {
            dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).ensureFreshIfStale();
        } catch (RuntimeException ignored) { }
        var settOpt = RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition());
        if (settOpt.isEmpty()) {
            out.add(new Requirement(r("build.req.settlement", "Settlement"), Requirement.Check.UNMET,
                    r("build.req.no_settlement", "Stand inside a recognized settlement.")));
            return out;
        }
        var sett = settOpt.get();
        var realmOpt = RealmService.realmOf(server, sett.id());
        if (realmOpt.isEmpty()) {
            out.add(new Requirement(r("build.req.settlement", "Settlement"), Requirement.Check.UNMET,
                    r("build.req.not_enrolled", "%s is not enrolled in Living Realms yet.", sett.displayName())));
            return out;
        }
        var realm = realmOpt.get();
        var diag = RealmService.diagnosePower(server, realm.id, sett.id(), c.player.getUUID(), Polity.Power.BUILD);
        if (diag.allowed()) {
            var capOpt = dev.otectus.mcakingdoms.compat.capitals.CapitalsInterop.get(server).activeCapitalForSettlement(sett.id());
            boolean viaCapitals = capOpt.isPresent() && c.player.getUUID().equals(capOpt.get().effectiveSovereignId())
                    && capOpt.get().effectivePlayerSovereign(server);
            out.add(new Requirement(r("build.req.authority", "Build authority"), Requirement.Check.MET,
                    viaCapitals
                            ? r("build.req.authority_capitals", "Verified MCA Capitals sovereign of %s", sett.displayName())
                            : r("build.req.authority_native", "Authorized in %s (%s)", realm.name, sett.displayName())));
        } else {
            out.add(new Requirement(r("build.req.authority", "Build authority"),
                    diag.reason() == RealmService.PowerReason.CAPITALS_UNREADABLE ? Requirement.Check.UNKNOWN : Requirement.Check.UNMET,
                    Component.translatableWithFallback(diag.key(), diag.fallback(), diag.args())));
        }
        String rawPlan = c.text("plan");
        if (!rawPlan.isBlank()) {
            ResourceLocation planId = ResourceLocation.tryParse(rawPlan);
            var def = planId == null ? null : RealmDefinitions.active().plans().get(planId);
            if (def == null) {
                out.add(new Requirement(r("build.req.blueprint", "Blueprint"), Requirement.Check.UNMET,
                        r("build.req.no_blueprint", "That building plan is not loaded.")));
            } else {
                out.add(new Requirement(r("build.req.blueprint", "Blueprint"), Requirement.Check.MET,
                        r("build.req.blueprint_ok", "%s (%sx%s plot)", words(planId.getPath()), def.sizeX(), def.sizeZ())));
                boolean dup = state(c).projects.values().stream()
                        .anyMatch(p -> sett.id().equals(p.settlement) && p.plan.equals(planId.toString())
                                && p.status != Society.ProjectStatus.COMPLETE
                                && p.status != Society.ProjectStatus.CANCELLED);
                if (dup) {
                    out.add(new Requirement(r("build.req.duplicate", "Active project"), Requirement.Check.UNMET,
                            r("build.req.duplicate_detail", "A project for this building is already under way here.")));
                }
                int missingKinds = 0;
                var general = RealmService.settlementStore(state(c), sett.id(), dev.otectus.mcakingdoms.realm.model.Economy.StoreKind.GENERAL).orElse(null);
                for (var need : def.bill()) {
                    long have = general == null ? 0L : general.contents.stream()
                            .filter(st -> need.item.equals(st.item)).mapToLong(st -> st.count).sum();
                    if (have < need.count) missingKinds++;
                }
                out.add(new Requirement(r("build.req.materials", "Materials & plot"), Requirement.Check.NOTE,
                        missingKinds == 0
                                ? r("build.req.materials_ready", "Settlement stores currently cover the bill of materials; a builder will survey a clear %sx%s plot.", def.sizeX(), def.sizeZ())
                                : r("build.req.materials_short", "Settlement stores are short on %s material type(s); the project will queue and reserve items as supplies arrive and survey a clear plot.", missingKinds)));
            }
        }
        return out;
    }

    private static List<Object> realmBuildEffects(Context c) {
        var out = new ArrayList<Object>();
        String rawPlan = c.text("plan");
        if (rawPlan.isBlank()) return out;
        ResourceLocation planId = ResourceLocation.tryParse(rawPlan);
        var def = planId == null ? null : RealmDefinitions.active().plans().get(planId);
        if (def != null) {
            out.add(r("build.effect", "Queues a staged %s (%sx%s) in this settlement; materials are reserved from real stores without duplicating charges on retry.",
                    words(planId.getPath()), def.sizeX(), def.sizeZ()));
        }
        return out;
    }

    private static UUID parseUuidOrNull(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try { return UUID.fromString(raw.strip()); } catch (IllegalArgumentException ignored) { return null; }
    }

    private static long parseLongOrDefault(String raw, long fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try { return Long.parseLong(raw.strip()); } catch (NumberFormatException ignored) { return fallback; }
    }

    private static FiscalService.PaymentQuote quoteForContext(Context c) {
        UUID tp = parseUuidOrNull(c.text("taxpayer"));
        UUID bill = parseUuidOrNull(c.text("bill"));
        long amount = parseLongOrDefault(c.text("amount"), 0L);
        return FiscalService.quotePayment(c.player, tp, amount, bill);
    }

    private static Map<String, String> prefillTaxPay(Context c) {
        var m = new LinkedHashMap<String, String>();
        if (!c.text("taxpayer").isBlank()) m.put("taxpayer", c.text("taxpayer"));
        if (!c.text("bill").isBlank()) m.put("bill", c.text("bill"));
        if (!c.text("amount").isBlank()) m.put("amount", c.text("amount"));
        return m;
    }

    private static List<Requirement> taxesPayRequirements(Context c) {
        var out = new ArrayList<Requirement>();
        var q = quoteForContext(c);
        if (q.taxpayerId() == null) return out;
        if (q.blockKey().equals("realm.mcakingdoms.fiscal.not_yours") || q.blockKey().equals("realm.mcakingdoms.fiscal.invalid_bill")) {
            out.add(Requirement.of(false, r("taxes_pay.req.account", "Valid tax account and bill"), q.statusMessage()));
            return out;
        }
        boolean recipientOk = q.treasuryId() != null && !q.treasuryMissingRepairable();
        out.add(Requirement.of(recipientOk, r("taxes_pay.req.recipient", "Realm treasury for %s", q.realmName()),
                recipientOk ? Component.literal(q.realmName()) : q.statusMessage()));
        if (q.treasuryId() != null) {
            Component fundsDetail = q.hasPurseSupport()
                    ? r("taxes_pay.req.funds_with_purse", "%s %s carried + %s in purse", q.carriedMoney(), q.currencyUnit(), q.purseMoney())
                    : r("taxes_pay.req.funds_carried", "%s %s carried", q.carriedMoney(), q.currencyUnit());
            out.add(Requirement.of(q.canPayExact(), r("taxes_pay.req.funds", "Coins in inventory or purse"), fundsDetail));
        }
        return out;
    }

    private static List<Object> taxesPayEffects(Context c) {
        var lines = new ArrayList<Object>();
        var q = quoteForContext(c);
        if (q.taxpayerId() == null) return lines;
        lines.add(r("taxes_pay.effect.balance", "%s: owed %s %s (pending %s, credit %s).",
                q.realmName(), q.outstanding(), q.currencyUnit(), q.pendingPayment(), q.currentCredit()));
        if (q.requestedAmount() > 0) {
            lines.add(r("taxes_pay.effect.allocation", "Paying %s %s: %s applied to open bills.",
                    q.requestedAmount(), q.currencyUnit(), q.allocatedToBills()));
            if (q.excessCredit() > 0) {
                lines.add(r("taxes_pay.effect.credit", "%s %s held as prepaid credit.", q.excessCredit(), q.currencyUnit()));
            }
        }
        if (q.treasuryMissingRepairable()) {
            lines.add(r("taxes_pay.effect.missing_treasury", "%s cannot receive taxes yet. Confirming will attempt to prepare its treasury before debiting coins.", q.realmName()));
        }
        return lines;
    }

    private static Component taxesPayApplyLabel(Context c) {
        var q = quoteForContext(c);
        if (q.treasuryMissingRepairable()) return r("taxes_pay.apply_repair", "Prepare treasury of %s", q.realmName());
        long amt = q.requestedAmount() > 0 ? q.requestedAmount() : q.netPayable();
        if (amt <= 0) return r("taxes_pay.apply_plain", "Review bill");
        return r("taxes_pay.apply", "Pay %s %s to %s", amt, q.currencyUnit(), q.realmName());
    }

    private static String taxesPayFingerprint(Context c) {
        var q = quoteForContext(c);
        return Review.of(
                "taxpayer", String.valueOf(q.taxpayerId()),
                "bill", String.valueOf(q.chosenBill()),
                "owed", q.outstanding() + "|" + q.netPayable() + "|" + q.requestedAmount(),
                "waiting", Long.toString(q.pendingPayment()),
                "treasury", q.treasuryId() + "|" + q.treasuryGeneration() + "|" + q.treasuryMissingRepairable(),
                "hold", q.blockKey(),
                "inventory", q.carriedMoney() + "|" + q.purseMoney() + "|" + q.canPayExact());
    }

    private static String autopayFingerprint(Context c) {
        UUID tpId = parseUuidOrNull(c.text("taxpayer"));
        RealmState s = state(c);
        var t = tpId == null ? null : s.taxpayers.get(tpId);
        var st = parseUuidOrNull(c.text("purse")) == null ? null : s.stores.get(parseUuidOrNull(c.text("purse")));
        return Review.of(
                "taxpayer", tpId + "|" + (t == null ? -1L : t.closedAt),
                "autopay", (t == null ? "none" : t.purse + "|" + t.autopayCap) + "|" + c.text("cap"),
                "custody", st == null ? "none" : st.id + "|" + st.closed + "|" + st.generation);
    }

    private static String installmentsFingerprint(Context c) {
        UUID tpId = parseUuidOrNull(c.text("taxpayer"));
        RealmState s = state(c);
        var t = tpId == null ? null : s.taxpayers.get(tpId);
        var fc = t == null ? null : s.cases.values().stream().filter(x -> t.id.equals(x.taxpayer) && x.stage != FiscalModel.Stage.RESOLVED).findFirst().orElse(null);
        return Review.of(
                "taxpayer", String.valueOf(tpId),
                "owed", Long.toString(t == null ? 0L : Fiscal.outstanding(s, t)),
                "state", (fc == null ? "none" : fc.stage + "|" + (fc.installment != null)) + "|" + c.text("periods"));
    }

    private static String appealFingerprint(Context c) {
        UUID billId = parseUuidOrNull(c.text("bill"));
        RealmState s = state(c);
        var a = billId == null ? null : s.assessments.get(billId);
        return Review.of(
                "bill", String.valueOf(billId),
                "state", a == null ? "none" : a.status + "|" + a.outstanding() + "|" + c.text("grounds"));
    }

    private static String closeTaxpayerFingerprint(Context c) {
        UUID tpId = parseUuidOrNull(c.text("taxpayer"));
        RealmState s = state(c);
        var t = tpId == null ? null : s.taxpayers.get(tpId);
        return Review.of(
                "taxpayer", String.valueOf(tpId),
                "state", t == null ? "none" : t.closedAt + "|" + Fiscal.outstanding(s, t));
    }

    private static String bailFingerprint(Context c) {
        RealmState s = state(c);
        var k = s.custody.values().stream().filter(x -> x.person.equals(c.player.getUUID()) && RealmService.active(x)).findFirst().orElse(null);
        if (k == null) return Review.of("state", "none");
        FiscalModel.Case bailCase = k.caseId == null ? null : s.cases.get(k.caseId);
        long owed = bailCase == null ? k.releaseAmount : Math.max(0L, Fiscal.outstanding(s, bailCase));
        var tr = TreasuryResolver.inspect(s, k.holderRealm);
        return Review.of(
                "state", k.id + "|" + k.status,
                "owed", Long.toString(owed),
                "treasury", tr.store() == null ? tr.status().name() : tr.store().id + "|" + tr.store().generation);
    }

    private static List<Choice> ransomableCaptives(Context c) {
        RealmState s = state(c);
        var out = new ArrayList<Choice>();
        for (var k : s.custody.values()) {
            if (!RealmService.active(k) || k.basis == Justice.Basis.TAX_ARREST) continue;
            long price = JusticeService.ransomPrice(s, k);
            String holder = k.holderRealm != null && s.realms.containsKey(k.holderRealm)
                    ? s.realms.get(k.holderRealm).name : "?";
            String releasePlace = k.homeSettlement != null
                    ? dev.otectus.mcakingdoms.api.McaKingdomsApi.get(c.server()).getSettlement(k.homeSettlement).map(v -> v.displayName()).orElse("?")
                    : "?";
            out.add(Choice.of(k.id.toString(),
                    Component.literal(k.name + " (" + holder + ")"),
                    r("ransom.choice_detail", "Ransom: %s · Releases to %s", price, releasePlace)));
        }
        return out;
    }

    private static ActionRegistry.Probe charterProbe() {
        return (c, operation) -> {
            try {
                var ch = state(c).charters.get(UUID.fromString(operation));
                if (ch == null) return Optional.empty();
                return Optional.of(switch (ch.state) {
                    case ACTIVE -> Outcome.applied(r("done.charter_active", "Both realms signed; the charter is in effect."), operation);
                    case DECLINED -> Outcome.refused(r("done.charter_declined", "The other ruler declined these terms."), operation);
                    case RELEASED, BROKEN, EXPIRED -> Outcome.refused(r("done.charter_ended", "The charter has ended; each realm keeps what is its own."), operation);
                    default -> Outcome.pending(r("done.charter_pending", "Proposed; waiting for the other realm's signature."), operation);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        };
    }

    private static ActionRegistry.Probe missionProbe() {
        return (c, operation) -> {
            try {
                var m = state(c).missions.get(UUID.fromString(operation));
                if (m == null) return Optional.empty();
                return Optional.of(switch (m.stage) {
                    case RESOLVED -> Outcome.applied(r("check.mission_resolved", "The operation succeeded."), operation);
                    case ABORTED, CAPTURED, FAILED -> Outcome.refused(r("check.mission_failed", "The operation ended (%s).", RealmText.label(m.stage)), operation);
                    default -> Outcome.pending(r("check.mission_pending", "Operation stage: %s.", RealmText.label(m.stage)), operation);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        };
    }

    private static String marketBuyVersion(Context c) {
        RealmState s = state(c);
        String offer = c.text("offer");
        String[] parts = offer.split("\\|", 2);
        long price = 0L;
        long stock = 0L;
        if (parts.length == 2) {
            try {
                var store = s.stores.get(UUID.fromString(parts[0]));
                if (store != null) {
                    price = store.prices.getOrDefault(parts[1], 0L);
                    stock = Stores.available(store).stream().filter(st -> st.kindKey().equals(parts[1])).mapToLong(st -> st.count).sum();
                }
            } catch (IllegalArgumentException ignored) { }
        }
        return offer + "|" + c.text("count") + "|" + s.revision + "|" + price + "|" + stock;
    }

    private static void registerAdditionalProbes() {
        ActionRegistry.probe("jobs.accept", (c, op) -> {
            try {
                var j = state(c).jobs.get(UUID.fromString(op));
                if (j == null) return Optional.empty();
                return Optional.of(switch (j.status) {
                    case COMPLETED -> Outcome.applied(r("check.job_completed", "Job completed."), op);
                    case ACCEPTED -> Outcome.pending(r("conversation.job_accepted", "Job accepted."), op);
                    default -> Outcome.refused(r("job.closed", "This job is no longer open."), op);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        ActionRegistry.probe("taxes.installments", (c, op) -> {
            try {
                UUID tpId = UUID.fromString(op);
                var s = state(c);
                var t = s.taxpayers.get(tpId);
                if (t == null || !c.player.getUUID().equals(t.player)) return Optional.empty();
                return Optional.of(Outcome.applied(r("done.installments", "Installment schedule recorded."), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        ActionRegistry.probe("taxes.close", (c, op) -> {
            try {
                var tp = state(c).taxpayers.get(UUID.fromString(op));
                return tp == null ? Optional.empty() : Optional.of(tp.closedAt >= 0 ? Outcome.applied(r("done.closed", "Tax registration closed."), op) : Outcome.pending(r("done.closed", "Tax registration pending closure."), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        ActionRegistry.probe("justice.surrender", (c, op) -> Optional.of(Outcome.applied(r("done.surrendered", "Surrender recorded."), op)));
        ActionRegistry.probe("realm.preset", (c, op) -> Optional.of(Outcome.applied(r("done.preset", "Fiscal ordinance updated."), op)));
        ActionRegistry.probe("realm.job", (c, op) -> {
            try {
                var j = state(c).jobs.get(UUID.fromString(op));
                return j == null ? Optional.empty() : Optional.of(Outcome.applied(r("done.job", "Job posted with its reward reserved."), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        ActionRegistry.probe("realm.answer_offer", courtOfferProbe());
        ActionRegistry.probe("realm.withdraw_offer", courtOfferProbe());
        ActionRegistry.probe("realm.decide_petition", (c, op) -> {
            try {
                var p = state(c).petitions.get(UUID.fromString(op));
                if (p == null) return Optional.empty();
                return Optional.of(p.status == Conflict.PetitionStatus.OPEN
                        ? Outcome.pending(r("done.petition", "Your petition is with the court."), op)
                        : Outcome.applied(p.reason.isEmpty() ? r("check.petition_granted", "Petition decided.") : tr(p.reason, p.reason), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
        ActionRegistry.probe("realm.withdraw_petition", (c, op) -> {
            try {
                var p = state(c).petitions.get(UUID.fromString(op));
                return p == null ? Optional.empty() : Optional.of(Outcome.applied(r("court.petition_withdrawn", "Petition withdrawn."), op));
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        });
    }

    private static ActionRegistry.Probe courtOfferProbe() {
        return (c, op) -> {
            try {
                var o = state(c).courtOffers.get(UUID.fromString(op));
                if (o == null) return Optional.empty();
                return Optional.of(switch (o.status) {
                    case "ACCEPTED" -> Outcome.applied(r("court.offer_accepted", "You accepted the court post."), op);
                    case "DECLINED" -> Outcome.refused(r("court.offer_declined", "You declined the court offer."), op);
                    case "WITHDRAWN" -> Outcome.applied(r("court.offer_withdrawn", "Court offer withdrawn."), op);
                    case "PENDING" -> Outcome.pending(r("court.offer_sent", "Court offer sent; awaiting acceptance."), op);
                    default -> Outcome.refused(r("court.offer_closed", "That court offer is no longer open."), op);
                });
            } catch (IllegalArgumentException bad) { return Optional.empty(); }
        };
    }

    private static List<Choice> ordinaryRoleChoices(Context c) {
        return Polity.Role.ORDINARY.stream().map(role -> Choice.of(role.name().toLowerCase(Locale.ROOT), RealmText.label(role))).toList();
    }

    private static List<Choice> vacantCourtRoles(Context c) {
        UUID rid = parseUuidOrNull(c.text("realm"));
        var realm = rid == null ? null : state(c).realms.get(rid);
        if (realm == null || realm.origin == Polity.Origin.LEGACY_KINGDOM) return List.of();
        return Polity.Role.ORDINARY.stream()
                .filter(role -> realm.court.officials.get(role) == null)
                .map(role -> Choice.of(role.name().toLowerCase(Locale.ROOT), RealmText.label(role),
                        RealmService.hasOpenOfferForRole(state(c), rid, role)
                                ? r("court.offer_pending", "Offer pending")
                                : r("court.vacant", "Vacant")))
                .toList();
    }

    private static List<Choice> occupiedCourtRoles(Context c) {
        UUID rid = parseUuidOrNull(c.text("realm"));
        var realm = rid == null ? null : state(c).realms.get(rid);
        if (realm == null || realm.origin == Polity.Origin.LEGACY_KINGDOM) return List.of();
        var out = new ArrayList<Choice>();
        for (Polity.Role role : Polity.Role.ORDINARY) {
            var holder = realm.court.officials.get(role);
            if (holder != null) {
                out.add(Choice.of(role.name().toLowerCase(Locale.ROOT), RealmText.label(role),
                        r("court.held_by", "Held by %s", holder.name)));
            }
        }
        return out;
    }

    private static List<Choice> myHeldCourtRealms(Context c) {
        UUID pid = c.player.getUUID();
        var out = new ArrayList<Choice>();
        for (var realm : state(c).realms.values()) {
            if (realm.status != Polity.Status.ACTIVE || realm.origin == Polity.Origin.LEGACY_KINGDOM) continue;
            boolean holds = realm.court.officials.entrySet().stream()
                    .anyMatch(e -> e.getKey().isOrdinary() && e.getValue() != null && e.getValue().player && pid.equals(e.getValue().id));
            if (holds) out.add(Choice.of(realm.id.toString(), Component.literal(realm.name)));
        }
        return out;
    }

    private static List<Choice> myHeldCourtRoles(Context c) {
        UUID rid = parseUuidOrNull(c.text("realm"));
        UUID pid = c.player.getUUID();
        var realm = rid == null ? null : state(c).realms.get(rid);
        if (realm == null) return List.of();
        var out = new ArrayList<Choice>();
        for (var e : realm.court.officials.entrySet()) {
            if (e.getKey().isOrdinary() && e.getValue() != null && e.getValue().player && pid.equals(e.getValue().id)) {
                out.add(Choice.of(e.getKey().name().toLowerCase(Locale.ROOT), RealmText.label(e.getKey())));
            }
        }
        return out;
    }

    private static List<Choice> myCourtOffers(Context c) {
        UUID pid = c.player.getUUID();
        RealmState s = state(c);
        var out = new ArrayList<Choice>();
        for (var o : s.courtOffers.values()) {
            if (!o.open() || s.clock >= o.expiresAt) continue;
            if (o.candidate == null || !o.candidate.player || !pid.equals(o.candidate.id)) continue;
            var realm = s.realms.get(o.realm);
            Component kind = "REPLACE".equalsIgnoreCase(o.kind)
                    ? r("court.offer_kind.replace", "Replacement")
                    : r("court.offer_kind.appoint", "Appointment");
            out.add(Choice.of(o.id.toString(), r("court.offer_choice", "%s · %s", RealmText.label(o.role), realm == null ? "" : realm.name), kind));
        }
        return out;
    }

    private static List<Choice> withdrawableCourtOffers(Context c) {
        UUID pid = c.player.getUUID();
        RealmState s = state(c);
        var out = new ArrayList<Choice>();
        for (var o : s.courtOffers.values()) {
            if (!o.open() || s.clock >= o.expiresAt) continue;
            if (!pid.equals(o.issuer) && !RealmService.can(c.server(), o.realm, pid, Polity.Power.APPOINT)) continue;
            var realm = s.realms.get(o.realm);
            out.add(Choice.of(o.id.toString(), r("court.offer_choice", "%s · %s", RealmText.label(o.role), realm == null ? "" : realm.name),
                    r("court.candidate", "Candidate: %s", o.candidate == null ? "?" : o.candidate.name)));
        }
        return out;
    }

    private static List<Choice> availableFavorChoices(Context c) {
        RealmState s = state(c);
        var realm = RealmService.realmAt(c.player.serverLevel(), c.player.blockPosition()).orElse(null);
        if (realm == null) return List.of();
        return RealmPetitions.availableFavors(s, realm.id, c.player.getUUID()).stream()
                .map(f -> Choice.of(f.id.toString(), r("favor.choice", "Favour (%s)", f.origin),
                        r("favor.expires", "Expires %s", RealmText.day(f.expires))))
                .toList();
    }

    private static List<Choice> hearablePetitions(Context c) {
        RealmState s = state(c);
        UUID pid = c.player.getUUID();
        var out = new ArrayList<Choice>();
        for (var p : s.petitions.values()) {
            if (p.status != Conflict.PetitionStatus.OPEN) continue;
            if (!RealmService.can(c.server(), p.realm, pid, Polity.Power.GOVERN)) continue;
            var realm = s.realms.get(p.realm);
            out.add(Choice.of(p.id.toString(), r("court.offer_choice", "%s · %s", enumLabel(p.kind), p.playerName),
                    Component.literal((realm == null ? "" : realm.name + ": ") + p.text)));
        }
        return out;
    }

    private static List<Choice> myOpenPetitions(Context c) {
        RealmState s = state(c);
        UUID pid = c.player.getUUID();
        var out = new ArrayList<Choice>();
        for (var p : s.petitions.values()) {
            if (p.status != Conflict.PetitionStatus.OPEN || !pid.equals(p.player)) continue;
            var realm = s.realms.get(p.realm);
            out.add(Choice.of(p.id.toString(), r("court.offer_choice", "%s · %s", enumLabel(p.kind), realm == null ? "" : realm.name),
                    Component.literal(p.text)));
        }
        return out;
    }

    private static String armyHomeVersion(Context c) {
        UUID rid = parseUuidOrNull(c.text("realm"));
        long active = rid == null ? 0L : state(c).armies.values().stream()
                .filter(a -> rid.equals(a.realm) && a.status != Conflict.ArmyStatus.DISBANDED).count();
        return Review.of("state", rid + "|" + active);
    }

    private static String charterVersion(Context c) {
        UUID id = parseUuidOrNull(c.text("charter"));
        var ch = id == null ? null : state(c).charters.get(id);
        return Review.of("state", ch == null ? "none" : ch.state + "|" + ch.termsHash);
    }

    private static String petitionVersion(Context c) {
        var realm = RealmService.realmAt(c.player.serverLevel(), c.player.blockPosition()).orElse(null);
        return Review.of("state", c.text("kind") + "|" + c.text("role") + "|" + c.text("favor") + "|" + (realm == null ? "none" : realm.id + "|" + realm.revision));
    }

    private static String courtSeatVersion(Context c) {
        UUID rid = parseUuidOrNull(c.text("realm"));
        var realm = rid == null ? null : state(c).realms.get(rid);
        Polity.Role role = null;
        try { if (!c.text("role").isBlank()) role = Polity.Role.valueOf(c.text("role").toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ignored) { }
        long gen = realm == null || role == null ? 0L : RealmService.seatGeneration(realm.court, role);
        var holder = realm == null || role == null ? null : realm.court.officials.get(role);
        return Review.of("state", rid + "|" + role + "|" + gen + "|" + (holder == null ? "vacant" : holder.id));
    }

    private static String courtOfferVersion(Context c) {
        UUID id = parseUuidOrNull(c.text("offer"));
        var o = id == null ? null : state(c).courtOffers.get(id);
        return Review.of("state", o == null ? "none" : o.status + "|" + o.revision + "|" + o.seatGeneration);
    }

    private static String singlePetitionVersion(Context c) {
        UUID id = parseUuidOrNull(c.text("petition"));
        var p = id == null ? null : state(c).petitions.get(id);
        return Review.of("state", p == null ? "none" : p.status + "|" + p.decideAt);
    }

    private static List<Choice> markedWorksitesHere(Context c) {
        var settlement = RealmService.settlementAt(c.player.serverLevel(), c.player.blockPosition()).orElse(null);
        if (settlement == null) return List.of();
        RealmState s = state(c);
        var out = new ArrayList<Choice>();
        for (Society.WorkArea area : s.workAreas.values()) {
            if (!settlement.id().equals(area.settlement)) continue;
            BlockPos pos = BlockPos.of(area.center);
            out.add(choice(area.id.toString(),
                    r("worksite.choice", "%s at %s, %s, %s", RealmText.label(area.kind), pos.getX(), pos.getY(), pos.getZ()),
                    r("worksite.choice.detail", "Radius %s · marked by %s", area.radius, area.markedByName)));
        }
        return out;
    }

    private static List<Choice> openTradeOffers(Context c) {
        RealmState s = state(c);
        UUID pid = c.player.getUUID();
        var out = new ArrayList<Choice>();
        for (Society.TradeContract tc : s.contracts.values()) {
            if (tc.status != Society.ContractStatus.PROPOSED || s.clock >= tc.expires) continue;
            if (!TradeService.canAnswerTrade(c.server(), s, tc, pid)) continue;
            var buyer = s.realms.get(tc.buyer);
            String buyerName = buyer == null ? "?" : buyer.name;
            out.add(choice(tc.id.toString(),
                    r("trade.offer_choice", "%s wants %s items for %s", buyerName, Stack.totalCount(tc.goods), tc.price),
                    r("trade.offer_detail", "Expires %s", RealmText.day(tc.expires))));
        }
        return out;
    }
}
