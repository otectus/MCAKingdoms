package dev.otectus.mcakingdoms.api.event;

import net.neoforged.bus.api.Event;

public final class KingdomDefinitionsReloadedEvent extends Event {
    private final long revision;

    public KingdomDefinitionsReloadedEvent(long revision) {
        this.revision = revision;
    }

    public long revision() {
        return revision;
    }
}
