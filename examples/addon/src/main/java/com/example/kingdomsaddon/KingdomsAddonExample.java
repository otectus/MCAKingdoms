package com.example.kingdomsaddon;

import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;

/**
 * A minimal addon that treats MCA: Kingdoms as optional. Nothing here touches an MCA: Kingdoms class unless that mod is
 * loaded, so this addon also runs without it; all API use lives in {@link KingdomsBridge}.
 */
@Mod(KingdomsAddonExample.MOD_ID)
public final class KingdomsAddonExample {
    public static final String MOD_ID = "kingdomsaddon";

    public KingdomsAddonExample() {
        if (ModList.get().isLoaded("mcakingdoms")) {
            NeoForge.EVENT_BUS.register(new KingdomsBridge());
            NeoForge.EVENT_BUS.register(new RealmsBridge());
        }
    }
}
