package dev.otectus.mcakingdoms.api.realms;

import java.util.UUID;

/** The typed result of a request: its operation id, state, and a translation key explaining a refusal or wait. */
public record RequestResult(UUID operation, OperationStatus.State state, String reasonKey) { }
