package dev.otectus.mcakingdoms.realm;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.realm.model.Economy;
import dev.otectus.mcakingdoms.realm.model.Stack;
import dev.otectus.mcakingdoms.realm.model.Stores;
import dev.otectus.mcakingdoms.realm.world.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.List;

/**
 * The physical anchors of Living Realms custody (handoff 7.1, 10.6, 17): a public storehouse, a player's strongbox
 * (purse), a market stall (a registered business), and a detention cell marker. The blocks hold nothing themselves: their
 * contents are mediated custody in the realm records, so breaking one never drops its stock and never duplicates it,
 * and a new block placed later never inherits the old custody.
 */
public final class RealmBlocks {
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, McaKingdomsApi.MOD_ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, McaKingdomsApi.MOD_ID);

    public enum Kind { STOREHOUSE, STRONGBOX, MARKET_STALL }

    public static final RegistryObject<Block> STOREHOUSE = BLOCKS.register("storehouse", () -> new StoreBlock(Kind.STOREHOUSE,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5F).sound(SoundType.WOOD).pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)));
    public static final RegistryObject<Block> STRONGBOX = BLOCKS.register("strongbox", () -> new StoreBlock(Kind.STRONGBOX,
            BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(4.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)));
    public static final RegistryObject<Block> MARKET_STALL = BLOCKS.register("market_stall", () -> new StoreBlock(Kind.MARKET_STALL,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.0F).sound(SoundType.WOOD).noOcclusion().pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)));
    public static final RegistryObject<Block> DETENTION_CELL = BLOCKS.register("detention_cell", () -> new CellBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(5.0F).sound(SoundType.STONE).requiresCorrectToolForDrops().pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)));

    public static final RegistryObject<Item> STOREHOUSE_ITEM = ITEMS.register("storehouse", () -> new BlockItem(STOREHOUSE.get(), new Item.Properties()));
    public static final RegistryObject<Item> STRONGBOX_ITEM = ITEMS.register("strongbox", () -> new BlockItem(STRONGBOX.get(), new Item.Properties()));
    public static final RegistryObject<Item> MARKET_STALL_ITEM = ITEMS.register("market_stall", () -> new BlockItem(MARKET_STALL.get(), new Item.Properties()));
    public static final RegistryObject<Item> DETENTION_CELL_ITEM = ITEMS.register("detention_cell", () -> new BlockItem(DETENTION_CELL.get(), new Item.Properties()));

    private RealmBlocks() {
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(RealmBlocks::tabs);
    }

    private static void tabs(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(STOREHOUSE_ITEM);
            event.accept(STRONGBOX_ITEM);
            event.accept(MARKET_STALL_ITEM);
            event.accept(DETENTION_CELL_ITEM);
        }
    }

    static net.minecraft.network.chat.MutableComponent t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback(key, fallback, args);
    }

    /** A custody anchor: registered on placement (owner) or first use by an official (storehouse); use deposits the held stack. */
    public static final class StoreBlock extends HorizontalDirectionalBlock {
        public final Kind kind;

        public StoreBlock(Kind kind, Properties properties) {
            super(properties);
            this.kind = kind;
            registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(FACING);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        @Override
        public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
            super.setPlacedBy(level, pos, state, placer, stack);
            if (!(level instanceof ServerLevel server) || !(placer instanceof ServerPlayer player)) return;
            try {
                switch (kind) {
                    case STRONGBOX -> {
                        CustodyService.registerPlayerStore(player, server, pos, Economy.StoreKind.PURSE, player.getGameProfile().getName());
                        player.sendSystemMessage(t("realm.mcakingdoms.block.strongbox.registered",
                                "Your strongbox is registered as your purse. Use it while holding money to deposit; register it for autopay in Kingdom Tasks › My taxes."));
                    }
                    case MARKET_STALL -> {
                        var store = CustodyService.registerPlayerStore(player, server, pos, Economy.StoreKind.BUSINESS, player.getGameProfile().getName());
                        player.sendSystemMessage(t("realm.mcakingdoms.block.stall.registered",
                                "Your market stall is registered. Use it while holding goods to stock it, set prices in Kingdom Tasks › Set a stall price. Inside a realm, its sales are your taxable business receipts."));
                        if (store.realm != null) FiscalService.registerBusiness(player.getServer(), player, store.id, player.getGameProfile().getName());
                    }
                    case STOREHOUSE -> {
                        CustodyService.designateRealmStore(player, server, pos, Economy.StoreKind.GENERAL);
                        player.sendSystemMessage(t("realm.mcakingdoms.block.storehouse.registered",
                                "This storehouse now holds public stock of the realm. Change its use in Kingdom Tasks › Designate a storehouse."));
                    }
                }
            } catch (Stores.Refusal refused) {
                player.sendSystemMessage(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args).withStyle(ChatFormatting.YELLOW));
            } catch (RuntimeException failure) {
                player.sendSystemMessage(t("realm.mcakingdoms.block.failed", "The realm records could not register this block: %s", failure.getMessage()).withStyle(ChatFormatting.RED));
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
                CustodyService.anchorBroken(sl.getServer(), sl, pos);
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }

        @Override
        public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
            if (level.isClientSide()) return InteractionResult.SUCCESS;
            if (!(player instanceof ServerPlayer sp) || hand != InteractionHand.MAIN_HAND) return InteractionResult.CONSUME;
            ServerLevel server = (ServerLevel) level;
            var store = CustodyService.storeAt(server.getServer(), server, pos).orElse(null);
            if (store == null) {
                sp.sendSystemMessage(t("realm.mcakingdoms.block.unregistered", "This block is not registered with a realm or an owner yet.").withStyle(ChatFormatting.GRAY));
                return InteractionResult.CONSUME;
            }
            ItemStack held = sp.getMainHandItem();
            try {
                if (held.isEmpty() || sp.isShiftKeyDown()) {
                    sp.sendSystemMessage(CustodyService.describe(server.getServer(), store));
                    if (kind == Kind.MARKET_STALL && !sp.getUUID().equals(store.owner)) {
                        var offers = MarketService.offers(RealmService.state(server.getServer()), store);
                        for (var o : offers.subList(0, Math.min(6, offers.size())))
                            sp.sendSystemMessage(t("realm.mcakingdoms.market.offer", "• %s: %s each", RealmItems.describe(List.of(o.stack())), o.price()));
                        sp.sendSystemMessage(t("realm.mcakingdoms.market.how_to_buy", "Buy in Kingdom Tasks › Buy from a market stall, standing here."));
                    }
                    return InteractionResult.CONSUME;
                }
                boolean owner = sp.getUUID().equals(store.owner);
                String purpose;
                if (store.ownerKind == Economy.OwnerKind.PLAYER) {
                    if (!owner) { sp.sendSystemMessage(t("realm.mcakingdoms.block.not_owner", "Only its owner can put items in here.").withStyle(ChatFormatting.YELLOW)); return InteractionResult.CONSUME; }
                    purpose = kind == Kind.MARKET_STALL ? "BUSINESS_STOCK" : "PURSE";
                } else {
                    purpose = RealmService.can(server.getServer(), store.realm, sp.getUUID(), dev.otectus.mcakingdoms.realm.model.Polity.Power.STORE_MANAGE) ? "STOCK" : "DONATION";
                }
                Stack stack = RealmItems.of(held);
                CustodyService.deposit(sp, store.id, List.of(stack), purpose, null);
                sp.sendSystemMessage(t("realm.mcakingdoms.block.deposited", "Handed over %s; it counts once your progress is saved.", RealmItems.describe(List.of(stack))));
            } catch (Stores.Refusal refused) {
                sp.sendSystemMessage(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args).withStyle(ChatFormatting.YELLOW));
            }
            return InteractionResult.CONSUME;
        }
    }

    /** Marks the floor of a detention cell; an official registers it by using it (the space must really be enclosed). */
    public static final class CellBlock extends Block {
        public CellBlock(Properties properties) {
            super(properties);
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
                JusticeService.cellBroken(sl.getServer(), sl, pos);
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }

        @Override
        public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
            if (level.isClientSide()) return InteractionResult.SUCCESS;
            if (!(player instanceof ServerPlayer sp) || hand != InteractionHand.MAIN_HAND) return InteractionResult.CONSUME;
            try {
                JusticeService.registerCell(sp, (ServerLevel) level, pos);
                sp.sendSystemMessage(t("realm.mcakingdoms.cell.registered", "This cell is registered with the realm's justice."));
            } catch (Stores.Refusal refused) {
                sp.sendSystemMessage(Component.translatableWithFallback(refused.key, refused.getMessage(), refused.args).withStyle(ChatFormatting.YELLOW));
            }
            return InteractionResult.CONSUME;
        }
    }
}
