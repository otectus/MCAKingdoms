package dev.otectus.mcakingdoms.item;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.persistence.LegacyRename;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class ModItems {
    private static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(McaKingdomsApi.MOD_ID);

    public static final DeferredItem<Item> VILLAGE_LEDGER = ITEMS.register("village_ledger",
            () -> new VillageLedgerItem(new Item.Properties().stacksTo(1)));
    public static final DeferredItem<Item> BOOK_OF_KINGDOMS = ITEMS.register("book_of_kingdoms",
            () -> new BookOfKingdomsItem(new Item.Properties().stacksTo(1)));
    // Physical heraldry (B1): the blocks are in heraldry/HeraldicBlocks; ids are stable.
    public static final DeferredItem<Item> KINGDOM_BANNER = ITEMS.register("kingdom_banner",
            () -> new HeraldicBlockItem(dev.otectus.mcakingdoms.heraldry.HeraldicBlocks.KINGDOM_BANNER.get(), new Item.Properties().stacksTo(16)));
    public static final DeferredItem<Item> HERALDIC_SHIELD = ITEMS.register("heraldic_shield",
            () -> new HeraldicBlockItem(dev.otectus.mcakingdoms.heraldry.HeraldicBlocks.HERALDIC_SHIELD.get(), new Item.Properties().stacksTo(16)));
    public static final DeferredItem<Item> COURT_NOTICEBOARD = ITEMS.register("court_noticeboard",
            () -> new HeraldicBlockItem(dev.otectus.mcakingdoms.heraldry.HeraldicBlocks.COURT_NOTICEBOARD.get(), new Item.Properties().stacksTo(16)));
    public static final DeferredItem<Item> SEAL_PRESS = ITEMS.register("seal_press",
            () -> new BlockItem(dev.otectus.mcakingdoms.heraldry.HeraldicBlocks.SEAL_PRESS.get(), new Item.Properties()));
    public static final DeferredItem<Item> KINGDOM_CHARTER = ITEMS.register("kingdom_charter",
            () -> new KingdomCharterItem(new Item.Properties().stacksTo(1)));

    static {
        ITEMS.addAlias(
                ResourceLocation.fromNamespaceAndPath(LegacyRename.LEGACY_NAMESPACE, "village_ledger"),
                ResourceLocation.fromNamespaceAndPath(McaKingdomsApi.MOD_ID, "village_ledger"));
        ITEMS.addAlias(
                ResourceLocation.fromNamespaceAndPath(LegacyRename.LEGACY_NAMESPACE, "book_of_kingdoms"),
                ResourceLocation.fromNamespaceAndPath(McaKingdomsApi.MOD_ID, "book_of_kingdoms"));
    }

    private ModItems() {
    }

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        modBus.addListener(ModItems::addCreativeTabContents);
    }

    private static void addCreativeTabContents(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(VILLAGE_LEDGER);
            event.accept(BOOK_OF_KINGDOMS);
            event.accept(KINGDOM_CHARTER);
        }
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(SEAL_PRESS);
            event.accept(COURT_NOTICEBOARD);
        }
        if (event.getTabKey() == CreativeModeTabs.COLORED_BLOCKS) {
            event.accept(KINGDOM_BANNER);
            event.accept(HERALDIC_SHIELD);
        }
    }
}
