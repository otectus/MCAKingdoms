package dev.otectus.mcakingdoms.api.realms;

import java.util.UUID;

/** Where one operation stands (handoff 18): never inferred from message text. */
public record OperationStatus(UUID operation, State state, String detail) {
    public enum State { COMMITTED, PENDING_ACKNOWLEDGEMENT, BLOCKED, REJECTED, RECOVERY_REQUIRED, UNKNOWN }
}
