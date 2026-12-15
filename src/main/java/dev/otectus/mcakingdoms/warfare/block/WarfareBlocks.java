package dev.otectus.mcakingdoms.warfare.block;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.warfare.domain.MilitarySiteModel;
import dev.otectus.mcakingdoms.warfare.service.MilitarySiteService;
import dev.otectus.mcakingdoms.warfare.sound.WarfareSounds;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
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
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * Registers the 5 craftable native military site & fieldworks blocks.
 * Breaking any block marker preserves stored assets and logs a safe fallback (§6).
 */
public final class WarfareBlocks {
    private static final DeferredRegister.Blocks BLOCKS =
            DeferredRegister.createBlocks(McaKingdomsApi.MOD_ID);
    private static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(McaKingdomsApi.MOD_ID);

    public static final DeferredBlock<Block> COMMAND_STANDARD = registerBlock("command_standard",
            MilitarySiteModel.SiteFunction.COMMAND_STANDARD,
            BlockBehaviour.Properties.of().mapColor(MapColor.GOLD).strength(2.0F).sound(SoundType.WOOD).noOcclusion().pushReaction(PushReaction.DESTROY));
    public static final DeferredBlock<Block> MUSTER_POST = registerBlock("muster_post",
            MilitarySiteModel.SiteFunction.MUSTER_POINT,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5F).sound(SoundType.WOOD).noOcclusion().pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<Block> SUPPLY_DEPOT = registerBlock("supply_depot",
            MilitarySiteModel.SiteFunction.SUPPLY_DEPOT,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(2.5F).sound(SoundType.WOOD).pushReaction(PushReaction.BLOCK));
    public static final DeferredBlock<Block> FIELD_CAMP = registerBlock("field_camp",
            MilitarySiteModel.SiteFunction.FIELD_CAMP,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOL).strength(1.5F).sound(SoundType.WOOL).noOcclusion().pushReaction(PushReaction.DESTROY));
    public static final DeferredBlock<Block> FIELD_BARRICADE = registerBlock("field_barricade",
            MilitarySiteModel.SiteFunction.WATCH_POST,
            BlockBehaviour.Properties.of().mapColor(MapColor.WOOD).strength(3.0F).sound(SoundType.WOOD).noOcclusion().pushReaction(PushReaction.BLOCK));

    private WarfareBlocks() {
    }

    private static final class TooltipBlockItem extends BlockItem {
        private final String tooltipKey;
        private final String tooltipFallback;

        TooltipBlockItem(Block block, Item.Properties properties, String tooltipKey, String tooltipFallback) {
            super(block, properties);
            this.tooltipKey = tooltipKey;
            this.tooltipFallback = tooltipFallback;
        }

        @Override
        public void appendHoverText(
                ItemStack stack,
                Item.TooltipContext context,
                java.util.List<net.minecraft.network.chat.Component> lines,
                net.minecraft.world.item.TooltipFlag flag) {
            lines.add(net.minecraft.network.chat.Component.translatableWithFallback(tooltipKey, tooltipFallback)
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }
    }

    private static String tooltipFallback(String id) {
        return switch (id) {
            case "command_standard" -> "Marks a settlement field headquarters for command rally points.";
            case "muster_post" -> "Musters garrison and field-company recruits at a settlement.";
            case "supply_depot" -> "Stores and distributes rations and supplies to companies in the field.";
            case "field_camp" -> "Establishes a temporary campaign camp near active fronts.";
            case "field_barricade" -> "Defensive timber barricade erected along approaches and camps.";
            default -> "";
        };
    }

    private static DeferredBlock<Block> registerBlock(
            String id, MilitarySiteModel.SiteFunction function, BlockBehaviour.Properties props) {
        DeferredBlock<Block> block = BLOCKS.register(id, () -> new SiteMarkerBlock(id, function, props));
        String fallback = tooltipFallback(id);
        ITEMS.register(id, () -> new TooltipBlockItem(
                block.get(), new Item.Properties(), "tooltip.mcakingdoms." + id, fallback));
        return block;
    }

    public static void register(IEventBus modBus) {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        modBus.addListener(WarfareBlocks::tabs);
    }

    private static void tabs(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(COMMAND_STANDARD.get());
            event.accept(MUSTER_POST.get());
            event.accept(SUPPLY_DEPOT.get());
            event.accept(FIELD_CAMP.get());
            event.accept(FIELD_BARRICADE.get());
        }
    }

    public static final class SiteMarkerBlock extends HorizontalDirectionalBlock {
        public static final MapCodec<SiteMarkerBlock> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(
                        Codec.STRING.fieldOf("block_id").forGetter(b -> b.rawId),
                        Codec.STRING.xmap(MilitarySiteModel.SiteFunction::valueOf, MilitarySiteModel.SiteFunction::name)
                                .fieldOf("function").forGetter(b -> b.function),
                        propertiesCodec()
                ).apply(instance, SiteMarkerBlock::new));
        private final String rawId;
        private final String blockId;
        private final MilitarySiteModel.SiteFunction function;

        public SiteMarkerBlock(String blockId, MilitarySiteModel.SiteFunction function, Properties properties) {
            super(properties);
            this.rawId = blockId;
            this.blockId = blockId.contains(":") ? blockId : McaKingdomsApi.MOD_ID + ":" + blockId;
            this.function = function;
            this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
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
            return this.defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        }

        @Override
        public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack) {
            super.setPlacedBy(level, pos, state, placer, stack);
            if (level instanceof ServerLevel sl && placer instanceof ServerPlayer sp) {
                MilitarySiteService.onMarkerPlaced(sp, sl, pos, function, blockId);
                if (function == MilitarySiteModel.SiteFunction.COMMAND_STANDARD) {
                    sl.playSound(null, pos, WarfareSounds.STANDARD_PLANT.get(), SoundSource.BLOCKS, 1.0F, 1.0F);
                }
            }
        }

        @Override
        protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
            if (!state.is(newState.getBlock()) && level instanceof ServerLevel sl) {
                MilitarySiteService.onMarkerRemoved(sl.getServer(), sl, pos);
            }
            super.onRemove(state, level, pos, newState, movedByPiston);
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
            if (level.isClientSide()) return InteractionResult.SUCCESS;
            if (!(player instanceof ServerPlayer sp)) return InteractionResult.CONSUME;
            var msg = MilitarySiteService.inspectOrRegister(sp, (ServerLevel) level, pos, function, blockId);
            sp.sendSystemMessage(msg.copy().withStyle(ChatFormatting.GOLD));
            return InteractionResult.CONSUME;
        }
    }
}
