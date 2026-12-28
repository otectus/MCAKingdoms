package dev.otectus.mcakingdoms.realm.world;

import dev.otectus.mcakingdoms.realm.model.*;
import dev.otectus.mcakingdoms.realm.model.Society.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;
import dev.otectus.mcakingdoms.realm.model.Currency;
import dev.otectus.mcakingdoms.realm.model.Stack;

/**
 * Correlated world contracts (handoff 16.1): every job is bound to one domain instance (a shortage, a project, a tax case,
 * a shipment, a captive) and its reward is reserved from the treasury before it is offered; an unfunded job is never
 * offered. Delivered goods move into the destination store once (the items actually handed over, confirmed by the
 * player's save), the reward is paid once, and work in lieu of tax credits its case instead of paying cash.
 */
public final class JobService {
    private JobService() {
    }

    /** Looks up the lowest-ID {@code domain_quest_templates} entry matching {@code kind} (SPEC-21 / LR-21). */
    public static Optional<dev.otectus.mcakingdoms.realm.RealmDefinitions.JobTemplate> templateFor(
            dev.otectus.mcakingdoms.realm.RealmDefinitions.Snapshot defs, JobKind kind) {
        if (defs == null || kind == null || defs.jobs().isEmpty()) return Optional.empty();
        return defs.jobs().values().stream()
                .filter(t -> t.kind() == kind)
                .min(Comparator.comparing(t -> t.id().toString()));
    }

    /** Offers a job with its reward reserved; returns empty (and records why on the caller's side) when unfunded. */
    public static Optional<Job> offer(RealmState s, UUID realm, UUID settlement, JobKind kind, UUID ref, String refKind, List<Stack> wanted,
                                      long reward, String title, String detail, long duration) {
        return offer(s, dev.otectus.mcakingdoms.realm.RealmDefinitions.active(),
                realm, settlement, kind, ref, refKind, wanted, reward, title, detail, duration);
    }

    /** Offers a job applying any matching datapack {@code domain_quest_templates} entry for {@code kind} (SPEC-21 / LR-21). */
    public static Optional<Job> offer(RealmState s, dev.otectus.mcakingdoms.realm.RealmDefinitions.Snapshot defs,
                                      UUID realm, UUID settlement, JobKind kind, UUID ref, String refKind, List<Stack> wanted,
                                      long reward, String title, String detail, long duration) {
        for (Job j : s.jobs.values())
            if (j.ref != null && j.ref.equals(ref) && j.kind == kind && (j.status == JobStatus.OPEN || j.status == JobStatus.ACCEPTED)) return Optional.of(j);
        Economy.Store treasury = RealmService.treasury(s, realm).orElse(null);
        if (treasury == null) return Optional.empty();
        String effTitle = title;
        String effDetail = detail;
        long effDuration = duration;
        long effReward = reward;
        var tplOpt = templateFor(defs, kind);
        if (tplOpt.isPresent()) {
            var tpl = tplOpt.get();
            if (tpl.titleKey() != null && !tpl.titleKey().isBlank()) effTitle = tpl.titleKey();
            if (tpl.detailKey() != null && !tpl.detailKey().isBlank()) effDetail = tpl.detailKey();
            if (tpl.deadlineTicks() > 0L) effDuration = tpl.deadlineTicks();
            if (!"posted".equals(refKind) && reward > 0L && tpl.rewardPerUnit() > 0L) {
                long units = Math.max(1L, Stack.totalCount(wanted == null ? List.of() : wanted));
                effReward = Math.multiplyExact(tpl.rewardPerUnit(), units);
            }
        }
        Currency currency = s.currencyOf(realm);
        UUID id = UUID.randomUUID();
        if (effReward > 0) {
            if (Stores.availableMoney(treasury, currency) < effReward) return Optional.empty();
            Stores.reserve(treasury, id, "job reward", id, List.of(), effReward, currency, s.clock, s.clock + effDuration);
        }
        Job j = new Job();
        j.id = id;
        j.kind = kind;
        j.realm = realm;
        j.settlement = settlement;
        j.ref = ref;
        j.refKind = refKind;
        j.wanted = Stack.copyAll(wanted);
        j.reward = effReward;
        j.rewardReservation = effReward > 0 ? id : null;
        j.rewardStore = treasury.id;
        j.createdAt = s.clock;
        j.expires = s.clock + effDuration;
        j.title = effTitle;
        j.detail = effDetail;
        s.jobs.put(id, j);
        return Optional.of(j);
    }

    public static void accept(ServerPlayer player, UUID jobId) {
        MinecraftServer server = player.getServer();
        RealmService.store(server).commit(server, "job-accept", s -> {
            Job j = s.jobs.get(jobId);
            if (j == null || j.status != JobStatus.OPEN || s.clock >= j.expires) throw new Stores.Refusal("realm.mcakingdoms.job.closed", "This job is no longer open.");
            if (j.realm != null && JusticeService.outlaw(s, player.getUUID(), j.realm)) throw new Stores.Refusal("realm.mcakingdoms.job.outlaw", "This realm has declared you an outlaw; settle your case first.");
            j.player = player.getUUID();
            j.status = JobStatus.ACCEPTED;
            return null;
        });
        QuestContracts.started(player, jobId);
    }

    /** Hands over goods the job wants (exactly what is carried, up to what is still wanted). */
    public static UUID deliver(ServerPlayer player, UUID jobId) {
        MinecraftServer server = player.getServer();
        RealmState s = RealmService.state(server);
        Job j = s.jobs.get(jobId);
        if (j == null || j.status != JobStatus.ACCEPTED || !player.getUUID().equals(j.player)) throw new Stores.Refusal("realm.mcakingdoms.job.not_yours", "Accept this job first.");
        if ("ACTIVE".equals(j.questState)) throw new Stores.Refusal("realm.mcakingdoms.job.in_journal", "This job is in your quest journal: hand the goods to %s there.", RealmService.personNameFromState(s, j.questGiver));
        UUID destination = destination(s, j).orElseThrow(() -> new Stores.Refusal("realm.mcakingdoms.job.no_destination", "The job's destination store is closed."));
        List<Stack> carried = RealmItems.inventory(player.getInventory());
        List<Stack> give = new ArrayList<>();
        for (Stack want : remaining(j)) {
            long have = 0;
            for (Stack c : carried) if (c.item.equals(want.item)) {
                long take = Math.min(c.count, want.count - have);
                if (take > 0) { Stack.merge(give, List.of(c.withCount(take))); have += take; }
            }
        }
        if (give.isEmpty()) throw new Stores.Refusal("realm.mcakingdoms.job.nothing_wanted", "You carry nothing this job still needs.");
        return CustodyService.deposit(player, destination, give, "JOB:" + j.id, j.id);
    }

    public static Optional<UUID> destination(RealmState s, Job j) {
        if (j.kind == JobKind.SUPPLY_ARMY) {
            var army = s.armies.get(j.ref);
            if (army != null) return RealmService.settlementStore(s, army.home, Economy.StoreKind.ARMORY).or(() -> RealmService.settlementStore(s, army.home, Economy.StoreKind.GENERAL)).map(x -> x.id);
        }
        if (j.kind == JobKind.BUILD || j.kind == JobKind.REPAIR || j.kind == JobKind.WORK_OFF_TAX) {
            var project = s.projects.get(j.ref);
            if (project != null && project.store != null) return Optional.of(project.store);
        }
        Economy.StoreKind kind = j.wanted.stream().anyMatch(st -> RealmItems.nutrition(st) > 0) ? Economy.StoreKind.GRANARY : Economy.StoreKind.GENERAL;
        return RealmService.settlementStore(s, j.settlement, kind).or(() -> RealmService.settlementStore(s, j.settlement, Economy.StoreKind.GENERAL)).map(x -> x.id);
    }

    public static List<Stack> remaining(Job j) {
        List<Stack> out = new ArrayList<>();
        long delivered = j.delivered;
        for (Stack want : j.wanted) {
            long left = Math.max(0, want.count - delivered);
            delivered = Math.max(0, delivered - want.count);
            if (left > 0) out.add(want.withCount(left));
        }
        return out;
    }

    /** A confirmed delivery (inside the settling commit): counted once; completion pays or credits once. */
    static void deliveryConfirmed(MinecraftServer server, RealmState s, Economy.Store store, Economy.Unconfirmed u) {
        Job j = s.jobs.get(UUID.fromString(u.purpose.substring(4)));
        if (j == null) return;
        JobStatus before = j.status;
        credited(s, j, store, u.goods, u.player, "job delivery");
        if (before != JobStatus.COMPLETED && j.status == JobStatus.COMPLETED && server != null && j.player != null && j.realm != null) {
            dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                    server, "mcakingdoms:realm_job_completed", j.player, RealmService.kingdomIdOf(s, j.realm), j.id);
        }
    }

    /** Goods that reached the job's store (a confirmed hand-over here, or an MCA: Quests delivery receipt): counted once. */
    static void credited(RealmState s, Job j, Economy.Store store, List<Stack> goods, UUID player, String note) {
        long count = Stack.totalCount(goods);
        j.delivered += count;
        Currency currency = s.currencyOf(j.realm);
        s.record(j.realm, Economy.LedgerKind.DEPOSIT, "player:" + player, store.kind.name().toLowerCase(Locale.ROOT), goods, 0, currency.id, j.id, note);
        long wanted = Stack.totalCount(j.wanted);
        if (j.delivered < wanted || j.status != JobStatus.ACCEPTED) return;
        j.status = JobStatus.COMPLETED;
        if (j.kind == JobKind.WORK_OFF_TAX && j.taxCase != null) {
            var c = s.cases.get(j.taxCase);
            var t = c == null ? null : s.taxpayers.get(c.taxpayer);
            if (t != null && j.taxCredit > 0) {
                Fiscal.pay(s, t, j.taxCredit, FiscalModel.PaymentSource.WORK, j.id, null);
                FiscalService.afterPayment(s, t);
                Fiscal.notice(s, t.player, j.realm, "realm.mcakingdoms.notice.work_credited", j.id, Long.toString(j.taxCredit));
            }
        }
        var project = s.projects.get(j.ref);
        if (project != null) ConstructionService.materialsArrived(s, project);
        if (j.player != null && j.realm != null) RealmPetitions.grantFavor(s, j.realm, j.player, "job:" + j.kind.name().toLowerCase(Locale.ROOT), j.id);
        s.news(j.realm, "realm.mcakingdoms.news.job_done", Conflict.Visibility.REALM, "job|" + j.id, RealmService.personNameFromState(s, j.player));
    }

    /** Pays out completed rewards the player is owed (all-or-nothing per job, confirmed at their save). */
    public static List<UUID> claim(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        RealmState s = RealmService.state(server);
        record Claimed(UUID op, UUID storeId, List<Stack> coins, long owed) {}
        List<UUID> ops = new ArrayList<>();
        for (Job candidate : new ArrayList<>(s.jobs.values())) {
            if (!player.getUUID().equals(candidate.player) || candidate.status != JobStatus.COMPLETED
                    || candidate.reward <= candidate.rewardPaid || candidate.kind == JobKind.WORK_OFF_TAX) continue;
            if (!dev.otectus.mcakingdoms.persistence.PlayerEvidence.room(player)) break;
            UUID jobId = candidate.id;
            Claimed claimed = RealmService.store(server).commit(server, "reward", st -> {
                Job job = st.jobs.get(jobId);
                if (job == null || !player.getUUID().equals(job.player) || job.status != JobStatus.COMPLETED
                        || job.reward <= job.rewardPaid || job.kind == JobKind.WORK_OFF_TAX) return null;
                Economy.Store tr = st.stores.get(job.rewardStore);
                if (tr == null) return null;
                Currency currency = st.currencyOf(job.realm);
                long owed = job.reward - job.rewardPaid;
                long reservedByJob = job.rewardReservation == null ? 0
                        : Optional.ofNullable(tr.reservations.get(job.rewardReservation)).map(r -> r.money).orElse(0L);
                if (Stores.availableMoney(tr, currency) + reservedByJob < owed) return null;
                List<Stack> coins = currency.plan(Stores.available(tr).stream().filter(currency::isMoney).toList(), List.of(), owed)
                        .filter(p -> p.change().isEmpty()).map(Currency.Plan::paid).orElse(List.of());
                if (coins.isEmpty() || !RealmItems.representable(coins) || !RealmItems.fits(player.getInventory(), coins)) return null;
                if (job.rewardReservation != null) Stores.release(tr, job.rewardReservation);
                UUID op = UUID.randomUUID();
                Stores.withdrawPending(tr, op, player.getUUID(), coins, st.clock, "REWARD:" + jobId, jobId);
                var u = tr.unconfirmed.get(op);
                if (u != null) {
                    u.expectedStoreGeneration = tr.generation;
                    u.expectedAmount = owed;
                }
                Economy.CustodyOutcome co = new Economy.CustodyOutcome();
                co.operation = op;
                co.player = player.getUUID();
                co.store = tr.id;
                co.storeGeneration = tr.generation;
                co.direction = "WITHDRAWAL";
                co.purpose = "REWARD:" + jobId;
                co.ref = jobId;
                co.expectedAmount = owed;
                co.currencyId = currency.id;
                co.state = "PENDING";
                co.detail = "awaiting player save confirmation";
                co.updatedAt = st.clock;
                st.recordOutcome(co);
                job.rewardPaid = job.reward;
                st.record(job.realm, Economy.LedgerKind.WITHDRAWAL, tr.kind.name().toLowerCase(Locale.ROOT), "player:" + player.getUUID(),
                        coins, currency.value(coins), currency.id, op, "REWARD:" + jobId);
                st.record(job.realm, Economy.LedgerKind.REWARD, "treasury", "player:" + player.getUUID(), coins, owed, currency.id, job.id, "job reward");
                return new Claimed(op, tr.id, coins, owed);
            });
            if (claimed == null) continue;
            try {
                RealmItems.add(player.getInventory(), claimed.coins());
            } catch (RuntimeException failure) {
                RealmService.store(server).commit(server, "reward-undo", st -> {
                    Economy.Store tr = st.stores.get(claimed.storeId());
                    if (tr != null) Stores.settle(tr, claimed.op(), false);
                    Job job = st.jobs.get(jobId);
                    if (job != null) job.rewardPaid = Math.max(0, job.rewardPaid - claimed.owed());
                    var co = st.custodyOutcomes.get(claimed.op());
                    if (co != null) {
                        co.state = "REVERSED";
                        co.detail = "inventory delivery failed before save";
                        co.updatedAt = st.clock;
                    }
                    return null;
                });
                throw failure;
            }
            net.minecraft.nbt.CompoundTag detail = new net.minecraft.nbt.CompoundTag();
            detail.putString("Kind", "realm_withdrawal");
            detail.putUUID("Store", claimed.storeId());
            dev.otectus.mcakingdoms.persistence.PlayerEvidence.mark(player, claimed.op(), detail);
            ops.add(claimed.op());
        }
        return ops;
    }

    /** Expired open jobs release their reserved reward; accepted ones get a grace day before they expire too. */
    static void pass(RealmState s, Effects fx) {
        for (Job j : s.jobs.values()) {
            if ((j.status == JobStatus.OPEN && s.clock >= j.expires) || (j.status == JobStatus.ACCEPTED && s.clock >= j.expires + RealmState.DAY)) {
                j.status = JobStatus.EXPIRED;
                if ("ACTIVE".equals(j.questState)) j.questState = "CANCEL";
                Economy.Store tr = s.stores.get(j.rewardStore);
                if (tr != null && j.rewardReservation != null) Stores.release(tr, j.rewardReservation);
                fx.changed();
            }
        }
        s.jobs.values().removeIf(j -> (j.status == JobStatus.EXPIRED || j.status == JobStatus.CANCELLED || (j.status == JobStatus.COMPLETED && j.rewardPaid >= j.reward))
                && s.clock - j.expires > 30 * RealmState.DAY);
    }
}
