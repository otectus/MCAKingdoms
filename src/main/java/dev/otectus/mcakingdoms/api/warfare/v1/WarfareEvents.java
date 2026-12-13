package dev.otectus.mcakingdoms.api.warfare.v1;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.eventbus.api.Event;

import java.util.UUID;

/**
 * Forge event bus notifications emitted on the server thread after durable warfare transitions (§10).
 */
public final class WarfareEvents {
    private WarfareEvents() {
    }

    public static final class WarDeclaredEvent extends Event {
        private final MinecraftServer server;
        private final UUID warId;
        private final UUID attackerPolityId;
        private final UUID defenderPolityId;
        private final String goalName;

        public WarDeclaredEvent(MinecraftServer server, UUID warId, UUID attackerPolityId, UUID defenderPolityId, String goalName) {
            this.server = server;
            this.warId = warId;
            this.attackerPolityId = attackerPolityId;
            this.defenderPolityId = defenderPolityId;
            this.goalName = goalName;
        }

        public MinecraftServer server() { return server; }
        public UUID warId() { return warId; }
        public UUID attackerPolityId() { return attackerPolityId; }
        public UUID defenderPolityId() { return defenderPolityId; }
        public String goalName() { return goalName; }
    }

    public static final class TreatyRatifiedEvent extends Event {
        private final MinecraftServer server;
        private final UUID warId;
        private final UUID treatyId;
        private final String summaryTerms;

        public TreatyRatifiedEvent(MinecraftServer server, UUID warId, UUID treatyId, String summaryTerms) {
            this.server = server;
            this.warId = warId;
            this.treatyId = treatyId;
            this.summaryTerms = summaryTerms;
        }

        public MinecraftServer server() { return server; }
        public UUID warId() { return warId; }
        public UUID treatyId() { return treatyId; }
        public String summaryTerms() { return summaryTerms; }
    }

    public static final class SiegeConcludedEvent extends Event {
        private final MinecraftServer server;
        private final UUID siegeId;
        private final UUID settlementId;
        private final boolean attackerCaptured;
        private final String reasonKey;

        public SiegeConcludedEvent(MinecraftServer server, UUID siegeId, UUID settlementId, boolean attackerCaptured, String reasonKey) {
            this.server = server;
            this.siegeId = siegeId;
            this.settlementId = settlementId;
            this.attackerCaptured = attackerCaptured;
            this.reasonKey = reasonKey;
        }

        public MinecraftServer server() { return server; }
        public UUID siegeId() { return siegeId; }
        public UUID settlementId() { return settlementId; }
        public boolean attackerCaptured() { return attackerCaptured; }
        public String reasonKey() { return reasonKey; }
    }
}
