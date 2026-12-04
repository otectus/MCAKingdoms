package com.example.kingdomsaddon;

import dev.otectus.mcakingdoms.api.realms.KingdomsRealmsApi;
import dev.otectus.mcakingdoms.api.realms.LivingRealms;
import dev.otectus.mcakingdoms.api.realms.OperationStatus;
import dev.otectus.mcakingdoms.api.realms.RealmNewsEvent;
import dev.otectus.mcakingdoms.api.realms.RequestResult;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.eventbus.api.SubscribeEvent;

import java.util.UUID;

/**
 * Living Realms (0.4.0) from an add-on: an observer of committed public news, an authorized request (a petition) with its
 * typed result, a pending-result lookup by operation id, and refusal handling. Server thread only, like every Kingdoms API.
 */
final class RealmsBridge {
    /** Observer: called once per committed public news entry, after it is on disk. */
    @SubscribeEvent
    public void news(RealmNewsEvent event) {
        if (event.key().equals("realm.mcakingdoms.news.ruler_died")) {
            // React to a succession, e.g. refresh a cached court. event.args() holds the ruler's name and the realm's name.
        }
    }

    /** An authorized request: the service checks everything again and answers with a typed state and a reason key. */
    static void askForRelief(ServerPlayer player, UUID realm) {
        LivingRealms realms;
        try {
            realms = KingdomsRealmsApi.get(player.getServer());
        } catch (IllegalStateException notRunning) {
            return; // Living Realms is switched off or not installed in this version: carry on without it.
        }
        if (realms.version() < 1) return;
        RequestResult result = realms.petition(player, realm, "relief", "The harvest failed.");
        switch (result.state()) {
            case COMMITTED -> player.sendSystemMessage(Component.translatable(result.reasonKey()));
            case REJECTED, BLOCKED -> player.sendSystemMessage(Component.translatable(result.reasonKey())); // refusal: show the reason, never retry blindly
            case PENDING_ACKNOWLEDGEMENT -> remember(result.operation());
            default -> { }
        }
    }

    private static UUID pending;

    static void remember(UUID operation) {
        pending = operation;
    }

    /** Pending-result lookup: safe to repeat, and it never repeats the operation itself. */
    static OperationStatus.State check(ServerPlayer player) {
        if (pending == null) return OperationStatus.State.UNKNOWN;
        return KingdomsRealmsApi.get(player.getServer()).operation(pending).state();
    }
}
