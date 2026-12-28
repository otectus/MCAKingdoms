package dev.otectus.mcakingdoms.realm.world;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.compat.quests.RealmContractBridge;
import dev.otectus.mcakingdoms.realm.RealmConfig;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.RealmState;
import dev.otectus.mcakingdoms.realm.model.Society;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Realm jobs as MCA: Quests contracts (docs/COMPATIBILITY.md, MCA Quests; Quests'
 * {@code ExternalContractApi} 1). A job with goods to deliver that a player accepts near one of its settlement's
 * villagers becomes one quest in their journal, bound to the job's id, with the job's goods as its objectives and its
 * treasury-reserved reward as a reward line. From then on MCA: Quests is the only way the goods are handed over: Kingdom
 * Tasks refuses the native hand-over for it. Kingdoms credits each Quests delivery receipt once (keyed by receipt id)
 * into the job's store, completes the job when the goods are in, pays the reserved reward once the quest is turned in
 * at the giver (Quests' completion receipt), and reports the reward line's state back. An expired job is withdrawn from
 * the journal the next time its player is online. Polling runs outside the realm commits; every effect it reads is
 * applied in one commit with its idempotency key before it is acknowledged.
 */
public final class QuestContracts {
    private QuestContracts() {
    }

    static final int GIVER_RADIUS = 24;
    static final int POLL = 100;

    public static boolean active() {
        return RealmConfig.get(RealmConfig.QUEST_CONTRACTS, true) && RealmContractBridge.available();
    }

    public static String status(MinecraftServer server) {
        if (!RealmContractBridge.available()) return "no external-contract contract (needs MCA: Quests 1.9.1+); jobs stay in Kingdom Tasks";
        if (!RealmConfig.get(RealmConfig.QUEST_CONTRACTS, true)) return "contract 1 present, switched off by config";
        var s = RealmService.state(server);
        long active = s.jobs.values().stream().filter(j -> "ACTIVE".equals(j.questState)).count();
        return "contract 1: realm jobs in the quest journal (" + active + " active; consumer " + RealmContractBridge.CONSUMER + ")";
    }

    /** After a job was accepted (its commit is on disk): file it in the player's journal when it can be. */
    static void started(ServerPlayer player, UUID jobId) {
        if (!active()) return;
        MinecraftServer server = player.getServer();
        RealmState s = RealmService.state(server);
        Society.Job j = s.jobs.get(jobId);
        if (j == null || j.wanted.isEmpty() || !j.questState.isEmpty() || j.wanted.stream().anyMatch(st -> !st.nbt.isEmpty())) return;
        Entity giver = giver(player, s, j).orElse(null);
        if (giver == null) {
            player.sendSystemMessage(Component.translatableWithFallback("realm.mcakingdoms.job.no_journal_giver",
                    "No villager of the job's settlement is nearby, so this job stays in Kingdom Tasks."));
            return;
        }
        Map<String, Long> totals = new LinkedHashMap<>();
        for (Stack st : JobService.remaining(j)) totals.merge(st.item, st.count, Long::sum);
        List<Map<String, Object>> deliveries = new ArrayList<>();
        totals.forEach((item, count) -> deliveries.add(Map.of("item", item, "count", (int) Math.min(4096, count))));
        if (deliveries.isEmpty() || deliveries.size() > 6) return;
        List<Map<String, Object>> rewards = new ArrayList<>();
        var currency = s.currencyOf(j.realm);
        if (j.kind == Society.JobKind.WORK_OFF_TAX)
            rewards.add(Map.of("label", "{\"translate\":\"realm.mcakingdoms.job.reward_line.tax\"}", "amount", j.taxCredit, "unit", text(currency.unit)));
        else if (j.reward > 0)
            rewards.add(Map.of("label", "{\"translate\":\"realm.mcakingdoms.job.reward_line\"}", "amount", j.reward, "unit", text(currency.unit)));
        var result = RealmContractBridge.start(player, j.id.toString(), giver.getUUID(), "{\"translate\":" + quote(j.title) + "}", deliveries, rewards);
        if (!result.ok()) {
            LogUtils.getLogger().info("[MCA: Kingdoms] Job {} stays in Kingdom Tasks: MCA: Quests answered {} ({})", j.id, result.status(), result.detail());
            return;
        }
        try {
            RealmService.store(server).commit(server, "job-contract", st -> {
                Society.Job job = st.jobs.get(jobId);
                if (job != null && job.questState.isEmpty()) { job.questState = "ACTIVE"; job.questGiver = giver.getUUID(); job.questReward = rewards.isEmpty() ? "" : "reserved"; }
                return null;
            });
        } catch (RuntimeException failure) {
            // The journal entry exists without the record: withdraw it, so a job never has two hand-over paths.
            RealmContractBridge.cancel(player, jobId.toString());
        }
    }

    static String text(String literal) {
        return "{\"text\":" + quote(literal == null ? "" : literal) + "}";
    }

    static String quote(String value) {
        return new com.google.gson.JsonPrimitive(value == null ? "" : value).toString();
    }

    /** The nearest loaded villager who lives in the job's settlement, else any villager standing inside it. */
    static Optional<Entity> giver(ServerPlayer player, RealmState s, Society.Job j) {
        AABB box = player.getBoundingBox().inflate(GIVER_RADIUS);
        List<Villager> near = player.serverLevel().getEntitiesOfClass(Villager.class, box, v -> v.isAlive() && !v.isBaby());
        Comparator<Entity> closest = Comparator.comparingDouble(e -> e.distanceToSqr(player));
        Optional<Entity> resident = near.stream().filter(v -> {
            var p = s.people.get(v.getUUID());
            return p != null && j.settlement != null && j.settlement.equals(p.settlement) && p.status == Society.PersonStatus.RESIDENT;
        }).map(v -> (Entity) v).min(closest);
        if (resident.isPresent()) return resident;
        return near.stream().filter(v -> RealmService.settlementAt(player.serverLevel(), v.blockPosition()).map(x -> x.id().equals(j.settlement)).orElse(false))
                .map(v -> (Entity) v).min(closest);
    }

    // ---- polling (outside the realm commits) -------------------------------------------------------------------------

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        long kdTimed = dev.otectus.mcakingdoms.perf.KingdomsTiming.begin();
        try {
            tickTimed(event);
        } finally {
            dev.otectus.mcakingdoms.perf.KingdomsTiming.end(dev.otectus.mcakingdoms.perf.KingdomsTiming.Section.QUEST_CONTRACTS, kdTimed);
        }
    }

    private static void tickTimed(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.getServer().getTickCount() % POLL != 41 || !RealmContractBridge.available()) return;
        MinecraftServer server = event.getServer();
        dev.otectus.mcakingdoms.realm.RealmStore store;
        try { store = RealmService.store(server); } catch (RuntimeException notReady) { return; }
        if (!store.writable()) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            boolean involved = store.read().jobs.values().stream().anyMatch(j -> player.getUUID().equals(j.player) && !j.questState.isEmpty()
                    && !"CANCELLED".equals(j.questState) && !"SETTLED".equals(j.questState));
            if (!involved) continue;
            try { poll(server, player); }
            catch (RuntimeException failure) { LogUtils.getLogger().warn("[MCA: Kingdoms] Realm contracts of {} will be read again: {}", player.getGameProfile().getName(), failure.toString()); }
        }
    }

    static void poll(MinecraftServer server, ServerPlayer player) {
        var store = RealmService.store(server);
        // Withdrawals owed (expired or cancelled jobs).
        for (Society.Job j : List.copyOf(store.read().jobs.values())) {
            if (!player.getUUID().equals(j.player) || !"CANCEL".equals(j.questState)) continue;
            var r = RealmContractBridge.cancel(player, j.id.toString());
            if (!"ERROR".equals(r.status())) store.commit(server, "job-contract-cancelled", s -> { var x = s.jobs.get(j.id); if (x != null) x.questState = "CANCELLED"; return null; });
        }
        // Delivery receipts: goods MCA: Quests took from this player, durable in their file.
        for (RealmContractBridge.Delivery d : RealmContractBridge.deliveries(player, 32)) {
            UUID jobId;
            try { jobId = UUID.fromString(d.binding()); } catch (IllegalArgumentException foreign) { RealmContractBridge.acknowledgeDelivery(player, d.receiptId()); continue; }
            String key = "qdel|" + d.receiptId();
            boolean credited = store.commit(server, "job-contract-delivery", s -> {
                if (s.applied.containsKey(key)) return true;
                Society.Job j = s.jobs.get(jobId);
                Stack goods = RealmItems.stackOf(d.item().toString(), d.count());
                if (j == null) { s.markApplied(key); return true; }
                Economy.Store to = JobService.destination(s, j).map(s.stores::get).filter(x -> Stores.fits(x, List.of(goods)))
                        .or(() -> RealmService.settlementStores(s, j.settlement).stream().filter(x -> Stores.fits(x, List.of(goods))).findFirst()).orElse(null);
                if (to == null) return false; // stores full: the receipt waits in MCA: Quests until there is room
                Stores.put(to, List.of(goods));
                Society.JobStatus before = j.status;
                JobService.credited(s, j, to, List.of(goods), player.getUUID(), "job delivery (MCA: Quests receipt " + d.receiptId() + ")");
                if (before != Society.JobStatus.COMPLETED && j.status == Society.JobStatus.COMPLETED && j.player != null && j.realm != null) {
                    dev.otectus.mcakingdoms.factions.Consequences.dispatch(
                            player.getServer(), "mcakingdoms:realm_job_completed", j.player, RealmService.kingdomIdOf(s, j.realm), j.id);
                }
                s.markApplied(key);
                return true;
            });
            if (credited) RealmContractBridge.acknowledgeDelivery(player, d.receiptId());
        }
        // Completion receipts: the quest was turned in at the giver.
        for (RealmContractBridge.Completion c : RealmContractBridge.completions(player, 16)) {
            Optional<String> binding = RealmContractBridge.ownBinding(c.binding());
            if (binding.isEmpty()) { RealmContractBridge.acknowledgeCompletion(player, c.epoch(), c.receiptId()); continue; }
            UUID jobId;
            try { jobId = UUID.fromString(binding.get()); } catch (IllegalArgumentException malformed) { RealmContractBridge.acknowledgeCompletion(player, c.epoch(), c.receiptId()); continue; }
            String key = "qdone|" + c.receiptId();
            store.commit(server, "job-contract-completed", s -> {
                if (s.applied.containsKey(key)) return null;
                Society.Job j = s.jobs.get(jobId);
                if (j != null && "ACTIVE".equals(j.questState)) j.questState = "COMPLETED";
                s.markApplied(key);
                return null;
            });
            RealmContractBridge.acknowledgeCompletion(player, c.epoch(), c.receiptId());
        }
        // Rewards of turned-in contracts: paid from the reserved treasury coins, then reported.
        if (store.read().jobs.values().stream().anyMatch(j -> player.getUUID().equals(j.player) && "COMPLETED".equals(j.questState)
                && j.status == Society.JobStatus.COMPLETED && j.reward > j.rewardPaid && j.kind != Society.JobKind.WORK_OFF_TAX))
            JobService.claim(player);
        for (Society.Job j : List.copyOf(store.read().jobs.values())) {
            if (!player.getUUID().equals(j.player) || j.questReward.isEmpty()) continue;
            String state = rewardState(j);
            if (state.equals(j.questReward)) continue;
            if (RealmContractBridge.rewardProgress(player, j.id.toString(), 0, state))
                store.commit(server, "job-contract-reward", s -> {
                    var x = s.jobs.get(j.id);
                    if (x != null) { x.questReward = state; if ("COMPLETED".equals(x.questState) && "paid".equals(state)) x.questState = "SETTLED"; }
                    return null;
                });
        }
    }

    /** The reward line's state from the job's own records. */
    static String rewardState(Society.Job j) {
        if (j.status == Society.JobStatus.EXPIRED || j.status == Society.JobStatus.CANCELLED) return "failed";
        if (j.status != Society.JobStatus.COMPLETED) return "reserved";
        if (j.kind == Society.JobKind.WORK_OFF_TAX || j.rewardPaid >= j.reward) return "paid";
        return "COMPLETED".equals(j.questState) || "SETTLED".equals(j.questState) ? "waiting" : "payable";
    }
}
