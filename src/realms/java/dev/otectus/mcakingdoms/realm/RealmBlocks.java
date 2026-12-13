package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.core.CustodyCompatBlocks;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.RegistryObject;

/**
 * Compatibility facade preserving {@link RealmBlocks} field names for Living Realms code while the canonical
 * Forge {@code DeferredRegister}s live in {@link CustodyCompatBlocks} so standalone installations preserve all block
 * and item IDs cleanly.
 */
public final class RealmBlocks {
    public static final RegistryObject<Block> STOREHOUSE = CustodyCompatBlocks.STOREHOUSE;
    public static final RegistryObject<Block> STRONGBOX = CustodyCompatBlocks.STRONGBOX;
    public static final RegistryObject<Block> MARKET_STALL = CustodyCompatBlocks.MARKET_STALL;
    public static final RegistryObject<Block> DETENTION_CELL = CustodyCompatBlocks.DETENTION_CELL;

    public static final RegistryObject<Item> STOREHOUSE_ITEM = CustodyCompatBlocks.STOREHOUSE_ITEM;
    public static final RegistryObject<Item> STRONGBOX_ITEM = CustodyCompatBlocks.STRONGBOX_ITEM;
    public static final RegistryObject<Item> MARKET_STALL_ITEM = CustodyCompatBlocks.MARKET_STALL_ITEM;
    public static final RegistryObject<Item> DETENTION_CELL_ITEM = CustodyCompatBlocks.DETENTION_CELL_ITEM;

    private RealmBlocks() {
    }

    public static void register(IEventBus modBus) {
        // Registrations are owned by CustodyCompatBlocks.
    }

    static net.minecraft.network.chat.MutableComponent t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(key, fallback, args);
    }
}
