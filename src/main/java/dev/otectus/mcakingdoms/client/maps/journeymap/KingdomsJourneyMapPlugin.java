package dev.otectus.mcakingdoms.client.maps.journeymap;

import journeymap.api.v2.client.IClientAPI;
import journeymap.api.v2.client.IClientPlugin;
import journeymap.api.v2.common.JourneyMapPlugin;

/**
 * The JourneyMap plugin (API v2, verified against JourneyMap 1.20.1-6.0.8 and its API 2.0.0). JourneyMap finds it by
 * its annotation and instantiates it on either side before checking that it is a client plugin, so this class holds no
 * client type: everything happens in {@link JourneyMapMarkers}, from {@link #initialize}, on the client only. Without
 * JourneyMap the class is never loaded.
 */
@JourneyMapPlugin(apiVersion = "2.0.0")
public final class KingdomsJourneyMapPlugin implements IClientPlugin {
    @Override
    public String getModId() {
        return "mcakingdoms";
    }

    @Override
    public void initialize(IClientAPI api) {
        JourneyMapMarkers.attach(api);
    }
}
