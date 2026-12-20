package dev.otectus.mcakingdoms.warfare.entity;

import dev.otectus.mcakingdoms.heraldry.Heraldry;
import dev.otectus.mcakingdoms.warfare.domain.RoleCatalog;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

/** Only presentation hints travel to the tracking client. */
public interface Uniform {
    String uniform();
    void uniform(String value);

    /** Issued stock is presented separately from the villager's trade inventory. */
    static Item issued(RoleCatalog.RoleFamily role) {
        return switch (role) {
            case LOCAL_WATCH -> Items.STONE_SWORD;
            case RANGED_GUARD -> Items.BOW;
            case ENGINEER -> Items.IRON_AXE;
            case SCOUT_COURIER -> Items.SPYGLASS;
            case QUARTERMASTER_CARRIER -> Items.CHEST;
            case MEDIC_BEARER -> Items.GLISTERING_MELON_SLICE;
            case OFFICER_STANDARD, LINE_GUARD, MOUNTED_PATROL -> Items.IRON_SWORD;
        };
    }

    static String describe(MinecraftServer server, String kingdom, String role, int tier) {
        var profile = RoleCatalog.profile(role, tier);
        String prefix = profile.family().key + "," + profile.tier() + "," + kingdom + ",";
        return Heraldry.of(server, kingdom)
                .map(h -> prefix + h.primary() + "," + h.secondary() + "," + h.icon())
                .orElse(prefix + "13024615,3950431,mcakingdoms:external");
    }
}
