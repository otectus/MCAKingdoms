package dev.otectus.mcakingdoms.steward;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.api.SettlementView;
import dev.otectus.mcakingdoms.api.politics.*;
import dev.otectus.mcakingdoms.compat.EntityFilters;
import dev.otectus.mcakingdoms.core.OptionalRealmsHook;
import dev.otectus.mcakingdoms.interaction.InteractionNetwork;
import dev.otectus.mcakingdoms.politics.AuthorityResolver;
import dev.otectus.mcakingdoms.politics.GovernmentActionPolicy;
import dev.otectus.mcakingdoms.steward.StewardSavedData.BriefingState;
import dev.otectus.mcakingdoms.steward.StewardSavedData.GuidanceMode;
import dev.otectus.mcakingdoms.steward.StewardSavedData.TermRecord;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.schedule.Activity;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded, interruptible in-world approach goal for adult village stewards/clerks greeting newly committed
 * rulers/regents during safe daytime inside loaded settlements (S1.1-S1.3).
 *
 * <p>Never spawns, teleports, force-loads chunks, mutates professions, writes family data, or impersonates player
 * officeholders. Yields to combat, duty, custody, MCA FOLLOW, and Townstead work; falls back quietly to a council
 * letter on path failure, timeout, death, or departure.
 */
public final class StewardApproachManager {
    private static final int CHECK_INTERVAL = 10;
    private static final int PATH_TIMEOUT_TICKS = 200;
    private static final int MAX_ACTIVE = 128;
    private static final double GREETING_DIST_SQR = 48.0 * 48.0;
    private static final double STOP_DIST_SQR = 3.5 * 3.5;

    private record ApproachState(
            UUID playerId,
            UUID settlementId,
            String bodyKey,
            long startedTick,
            long termReceipt) { }

    private static final Map<UUID, ApproachState> ACTIVE = new ConcurrentHashMap<>();

    private StewardApproachManager() {
    }

    public static void clear() {
        ACTIVE.clear();
    }

    public static void tick(Villager villager) {
        if (villager == null || (villager.tickCount + villager.getId()) % CHECK_INTERVAL != 0) return;
        if (!(villager.level() instanceof ServerLevel level)) return;
        MinecraftServer server = level.getServer();
        if (server == null) return;

        ApproachState active = ACTIVE.get(villager.getUUID());
        if (active != null) {
            tickActive(server, level, villager, active);
            return;
        }
        if (ACTIVE.size() >= MAX_ACTIVE) return;
        if (!eligibleMessenger(level, villager)) return;

        Optional<SettlementView> settlementOpt = McaKingdomsApi.get(server).getSettlementAt(level, villager.blockPosition());
        if (settlementOpt.isEmpty()) return;
        SettlementView settlement = settlementOpt.get();
        UUID settlementId = settlement.id();

        StewardSavedData data = StewardSavedData.get(server);
        if (!data.writable()) return;
        long now = server.overworld() == null ? level.getGameTime() : server.overworld().getGameTime();

        OptionalRealmsHook.StewardBriefingData realms = OptionalRealmsHook.get().stewardBriefingData(server, settlementId);
        // Never use a villager if an explicit Realms/legacy NPC steward exists in this settlement, and never impersonate a player steward.
        UUID preferredNpc = realms.npcStewardId();
        if (preferredNpc == null) {
            preferredNpc = findLegacyNpcOfficial(server, settlement);
        }

        for (ServerPlayer player : level.players()) {
            if (player.isSpectator() || player.isDeadOrDying()) continue;
            if (player.getUUID().equals(villager.getUUID())) continue;
            if (villager.distanceToSqr(player) > GREETING_DIST_SQR) continue;
            if (data.guidance(player.getUUID()) != GuidanceMode.IN_PERSON) continue;

            AuthorityResolver.Snapshot auth = AuthorityResolver.resolve(server, player, settlementId);
            StewardService.reconcileViewer(server, player, auth);
            if (!StewardService.isBriefableRole(auth)) continue;

            String body = StewardService.bodyKey(auth);
            boolean isRegent = auth.actingRole() == AuthorityResolver.ActingRole.REGENT || auth.realms().viewerIsRegent();
            String regKey = body + "#regency";
            TermRecord tr = isRegent
                    ? data.term(player.getUUID(), regKey).or(() -> data.term(player.getUUID(), body)).orElse(null)
                    : data.term(player.getUUID(), body).orElse(null);
            if (tr == null || tr.deliveredViaLetter()) continue;
            boolean queuedOrDue = tr.state() == BriefingState.QUEUED
                    || (tr.state() == BriefingState.DEFERRED && tr.reminderAt() > 0L && now >= tr.reminderAt());
            if (!queuedOrDue) continue;
            if (tr.kind() == StewardSavedData.AssignmentKind.CATCHUP) {
                // Existing leaders get one catch-up letter silently via Journal without walking an NPC up to them.
                data.updateTerm(server, tr.withState(BriefingState.INVITED, 0L, null, true));
                continue;
            }
            if (realms.playerStewardHeld() && preferredNpc == null) {
                // Never send an unrelated villager to impersonate a player steward; deliver a quiet council letter instead.
                data.updateTerm(server, tr.withState(BriefingState.INVITED, 0L, null, true));
                continue;
            }
            if (preferredNpc != null && !preferredNpc.equals(villager.getUUID()) && level.getEntity(preferredNpc) instanceof Villager otherNpc && eligibleMessenger(level, otherNpc)) {
                continue;
            }
            // Avoid two villagers converging on the same player at once.
            if (ACTIVE.values().stream().anyMatch(s -> s.playerId().equals(player.getUUID()))) continue;

            ACTIVE.put(villager.getUUID(), new ApproachState(player.getUUID(), settlementId, tr.bodyKey(), now, tr.termReceipt()));
            villager.getNavigation().moveTo(player, 0.55D);
            return;
        }
    }

    private static void tickActive(MinecraftServer server, ServerLevel level, Villager villager, ApproachState state) {
        long now = server.overworld() == null ? level.getGameTime() : server.overworld().getGameTime();
        StewardSavedData data = StewardSavedData.get(server);
        TermRecord tr = data.term(state.playerId(), state.bodyKey()).orElse(null);

        ServerPlayer player = server.getPlayerList().getPlayer(state.playerId());
        if (tr == null || tr.termReceipt() != state.termReceipt()
                || (tr.state() != BriefingState.QUEUED && tr.state() != BriefingState.DEFERRED)
                || player == null || player.level() != level || !eligibleMessenger(level, villager)) {
            fallbackToLetter(server, villager, data, tr);
            return;
        }

        AuthorityResolver.Snapshot auth = AuthorityResolver.resolve(server, player, state.settlementId());
        if (!StewardService.isBriefableRole(auth)) {
            ACTIVE.remove(villager.getUUID());
            villager.getNavigation().stop();
            data.updateTerm(server, tr.withState(BriefingState.EXPIRED, 0L, tr.messengerId(), tr.deliveredViaLetter()));
            return;
        }

        double distSqr = villager.distanceToSqr(player);
        if (distSqr <= STOP_DIST_SQR && villager.hasLineOfSight(player)) {
            ACTIVE.remove(villager.getUUID());
            villager.getNavigation().stop();
            villager.getLookControl().setLookAt(player, 30.0F, 30.0F);
            emitGreeting(server, player, villager, auth, data, tr);
            return;
        }

        if (now - state.startedTick() >= PATH_TIMEOUT_TICKS || distSqr > GREETING_DIST_SQR * 1.5) {
            fallbackToLetter(server, villager, data, tr);
            return;
        }
        villager.getNavigation().moveTo(player, 0.55D);
    }

    private static void emitGreeting(
            MinecraftServer server,
            ServerPlayer player,
            Villager villager,
            AuthorityResolver.Snapshot auth,
            StewardSavedData data,
            TermRecord tr) {
        String speaker = villager.getName().getString();
        data.updateTerm(server, tr.withState(BriefingState.INVITED, 0L, villager.getUUID(), false));
        Component prompt = Component.translatableWithFallback(
                        "steward.mcakingdoms.approach.greeting",
                        "%s: “May I share the council's briefing for %s?” ",
                        speaker, auth.settlementName())
                .copy().withStyle(ChatFormatting.GOLD)
                .append(InteractionNetwork.openLink(
                        Component.translatableWithFallback("steward.mcakingdoms.approach.hear", "[Hear the report]"),
                        "steward.briefing"))
                .append(" ")
                .append(InteractionNetwork.openLink(
                        Component.translatableWithFallback("steward.mcakingdoms.approach.later", "[Later]"),
                        "steward.defer"));
        player.sendSystemMessage(prompt);
    }

    private static void fallbackToLetter(MinecraftServer server, Villager villager, StewardSavedData data, TermRecord tr) {
        ACTIVE.remove(villager.getUUID());
        villager.getNavigation().stop();
        if (tr != null && (tr.state() == BriefingState.QUEUED || tr.state() == BriefingState.DEFERRED)) {
            data.updateTerm(server, tr.withState(BriefingState.INVITED, 0L, villager.getUUID(), true));
        }
    }

    /** Pure eligibility predicate checked at idle and every active tick: safe ground, adult, peaceful, non-duty, non-FOLLOW. */
    public static boolean eligibleMessenger(ServerLevel level, Villager v) {
        if (v == null || level == null || !level.isDay()) return false;
        if (!v.isAlive() || v.isBaby() || v.isTrading() || v.isSleeping()
                || v.isPassenger() || v.isVehicle() || v.isNoAi() || v.isLeashed()) {
            return false;
        }
        if (v.getTarget() != null || v.getLastHurtByMob() != null || v.hurtTime > 0) return false;
        if (EntityFilters.isExcluded(v)
                || v.getPersistentData().getBoolean("mcakingdoms:companion")
                || v.getPersistentData().getBoolean("mcakingdoms:military_lease")
                || v.getPersistentData().contains("mcakingdoms:detained")
                || v.getPersistentData().contains("mcakingdoms:lv_kept")) {
            return false;
        }
        var activityBrain = v.getBrain();
        if (activityBrain.isActive(Activity.FIGHT) || activityBrain.isActive(Activity.PANIC)
                || activityBrain.isActive(Activity.HIDE) || activityBrain.isActive(Activity.REST)) {
            return false;
        }
        // Safe ground & non-liquid
        if (v.isInWaterOrBubble() || v.isInLava()) return false;
        String ns = BuiltInRegistries.ENTITY_TYPE.getKey(v.getType()).getNamespace();
        if ("mca".equals(ns)) {
            try {
                var brain = v.getClass().getMethod("getVillagerBrain").invoke(v);
                if ("FOLLOW".equals(String.valueOf(brain.getClass().getMethod("getMoveState").invoke(brain)))) {
                    return false;
                }
            } catch (ReflectiveOperationException ignored) { }
        }
        return true;
    }

    private static UUID findLegacyNpcOfficial(MinecraftServer server, SettlementView settlement) {
        if (settlement == null || settlement.kingdomId() == null) return null;
        try {
            var pol = KingdomsPoliticsApi.get(server);
            var govOpt = pol.government(settlement.kingdomId().toString());
            if (govOpt.isEmpty() || govOpt.get().state() == Politics.State.DORMANT) return null;
            for (var entry : govOpt.get().offices().entrySet()) {
                if (GovernmentActionPolicy.LEADER.equals(entry.getKey())) continue;
                var off = entry.getValue();
                if (off.holder() == null || off.holder().kind() != Politics.Kind.NPC) continue;
                if (off.settlement() != null && !off.settlement().equals(settlement.id())) continue;
                return off.holder().id();
            }
        } catch (RuntimeException ignored) { }
        return null;
    }
}
