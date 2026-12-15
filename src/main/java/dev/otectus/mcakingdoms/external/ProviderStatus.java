package dev.otectus.mcakingdoms.external;

/** Whether an optional settlement provider works here, the installed version, and the reason when it does not. */
public record ProviderStatus(String mod, Readiness readiness, String version, String reason) {
    public enum Readiness { ABSENT, READY, UNSUPPORTED, DISABLED }

    public boolean ready() {
        return readiness == Readiness.READY;
    }

    public static ProviderStatus absent(String mod) {
        return new ProviderStatus(mod, Readiness.ABSENT, "", mod + " is not installed");
    }
}
