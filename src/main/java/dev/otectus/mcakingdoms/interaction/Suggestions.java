package dev.otectus.mcakingdoms.interaction;

import net.minecraft.server.level.ServerPlayer;

/**
 * Kingdom Tasks' start view entrypoint, delegating directly to {@link HubOverview} so {@code START} never requires
 * loading the full {@code INDEX} first.
 */
final class Suggestions {
    static final int LIMIT = HubOverview.SUGGESTION_LIMIT;

    private Suggestions() {
    }

    static InteractionNetwork.Reply start(ServerPlayer player, InteractionNetwork.Request request) {
        return HubOverview.start(player, request);
    }
}
