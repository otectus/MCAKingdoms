package dev.otectus.mcakingdoms.core;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.List;

/**
 * Core registrations for the mediated custody blocks ({@code storehouse}, {@code strongbox}, {@code market_stall},
 * {@code detention_cell}) so worlds retain every registry ID and existing block even when the optional civic
 * module is physically excluded or disabled. All civic interactions delegate to {@link OptionalRealmsHook}.
 */
public final class CustodyCompatBlocks {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(McaKingdomsApi.MOD_ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(McaKingdomsApi.MOD_ID);

    public enum Kind { STOREHOUSE, STRONGBOX, MARKET_STALL }

    public static final DeferredBlock<Block> STOREHOUSE = BLOCKS.register("storehouse", () -> new StoreBlock(Kind.STOREHOUSE,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5F).sound(SoundType.WOOD).pushReaction(PushReaction.BLOCK)));
    public static final DeferredBlock<Block> STRONGBOX = BLOCKS.register("strongbox", () -> new StoreBlock(Kind.STRONGBOX,
            BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(4.0F).sound(SoundType.METAL).requiresCorrectToolForDrops().pushReaction(PushReaction.BLOCK)));
    public static final DeferredBlock<Block> MARKET_STALL = BLOCKS.register("market_stall", () -> new StoreBlock(Kind.MARKET_STALL,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.0F).sound(SoundType.WOOD).noOcclusion().pushReaction(PushReaction.BLOCK)));
    public static final DeferredBlock<Block> DETENTION_CELL = BLOCKS.register("detention_cell", () -> new CellBlock(
            BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(5.0F).sound(SoundType.STONE).requiresCorrectToolForDrops().pushReaction(PushReaction.BLOCK)));

    private static final class TooltipBlockItem extends BlockItem {
        private final String tooltipKey;
        private final String tooltipFallback;

        TooltipBlockItem(Block block, Item.Properties properties, String tooltipKey, String tooltipFallback) {
            super(block, properties);
            this.tooltipKey = tooltipKey;
            this.tooltipFallback = tooltipFallback;
        }

        @Override
        public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatableWithFallback(tooltipKey, tooltipFallback).withStyle(ChatFormatting.GRAY));
        }
    }

    public static final DeferredItem<Item> STOREHOUSE_ITEM = ITEMS.register("storehouse", () -> new TooltipBlockItem(
            STOREHOUSE.get(), new Item.Properties(),
            "tooltip.mcakingdoms.storehouse",
            "Settlement storehouse used by Living Realms. Breaking preserves stored records rather than dropping contents."));
    public static final DeferredItem<Item> STRONGBOX_ITEM = ITEMS.register("strongbox", () -> new TooltipBlockItem(
            STRONGBOX.get(), new Item.Properties(),
            "tooltip.mcakingdoms.strongbox",
            "Personal purse chest for Living Realms taxes and wages. Breaking preserves stored records rather than dropping contents."));
    public static final DeferredItem<Item> MARKET_STALL_ITEM = ITEMS.register("market_stall", () -> new TooltipBlockItem(
            MARKET_STALL.get(), new Item.Properties(),
            "tooltip.mcakingdoms.market_stall",
            "Civic trading stall used for settlement markets. Breaking preserves stored records rather than dropping contents."));
    public static final DeferredItem<Item> DETENTION_CELL_ITEM = ITEMS.register("detention_cell", () -> new TooltipBlockItem(
            DETENTION_CELL.get(), new Item.Properties(),
            "tooltip.mcakingdoms.detention_cell",
            "Custody cell for captured captives or criminals in Living Realms."));

    private CustodyCompatBlocks() {
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(CustodyCompatBlocks::tabs);
    }

    private static void tabs(BuildCreativeModeTabContentsEvent event) {
        if (!OptionalRealmsHook.get().isModulePresent()) {
            return;
        }
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(STOREHOUSE_ITEM);
            event.accept(STRONGBOX_ITEM);
            event.accept(MARKET_STALL_ITEM);
            event.accept(DETENTION_CELL_ITEM);
        }
    }

    public static final class StoreBlock extends HorizontalDirectionalBlock {
        public static final MapCodec<StoreBlock> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(
                        Codec.STRING.xmap(Kind::valueOf, Kind::name).fieldOf("kind").forGetter(b -> b.kind),
                        propertiesCodec()
                ).apply(instance, StoreBlock::new));
        public final Kind kind;

        public StoreBlock(Kind kind, Properties properties) {
            super(properties);
            this.kind = kind;
            registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
        }

        @Override
        protected MapCodec<? extends HorizontalDirectionalBlock> codec() {
            return CODEC;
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
            if (level instanceof ServerLevel sl && placer instanceof ServerPlayer sp) {
                OptionalRealmsHook.get().onStorePlaced(kind, sp, sl, pos);
            }
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
                OptionalRealmsHook.get().onStoreRemoved(sl.getServer(), sl, pos);
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (level.isClientSide()) return InteractionResult.SUCCESS;
            if (!(player instanceof ServerPlayer sp)) return InteractionResult.CONSUME;
            var result = OptionalRealmsHook.get().onStoreUse(kind, sp, (ServerLevel) level, pos);
            if (result != null) return result;
            sp.sendSystemMessage(Component.translatableWithFallback("realm.mcakingdoms.block.civic_inactive",
                    "Storage blocks require the Full edition of MCA: Kingdoms (Living Realms) to work.").withStyle(ChatFormatting.GRAY));
            return InteractionResult.CONSUME;
        }
    }

    public static final class CellBlock extends Block {
        public static final MapCodec<CellBlock> CODEC = simpleCodec(CellBlock::new);

        public CellBlock(Properties properties) {
            super(properties);
        }

        @Override
        protected MapCodec<? extends Block> codec() {
            return CODEC;
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
                OptionalRealmsHook.get().onCellRemoved(sl.getServer(), sl, pos);
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (level.isClientSide()) return InteractionResult.SUCCESS;
            if (!(player instanceof ServerPlayer sp)) return InteractionResult.CONSUME;
            var result = OptionalRealmsHook.get().onCellUse(sp, (ServerLevel) level, pos);
            if (result != null) return result;
            sp.sendSystemMessage(Component.translatableWithFallback("realm.mcakingdoms.block.civic_inactive",
                    "Storage blocks require the Full edition of MCA: Kingdoms (Living Realms) to work.").withStyle(ChatFormatting.GRAY));
            return InteractionResult.CONSUME;
        }
    }
}
