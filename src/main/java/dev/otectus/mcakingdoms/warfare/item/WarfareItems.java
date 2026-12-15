package dev.otectus.mcakingdoms.warfare.item;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import dev.otectus.mcakingdoms.warfare.sound.WarfareSounds;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Optional native convenience items for field commands and audio rallies.
 * Neither item is required to open commands or battle controls (§9).
 */
public final class WarfareItems {
    private static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, McaKingdomsApi.MOD_ID);

    public static final RegistryObject<Item> FIELD_JOURNAL = ITEMS.register("field_journal",
            () -> new FieldJournalItem(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> WAR_HORN = ITEMS.register("war_horn",
            () -> new WarHornItem(new Item.Properties().stacksTo(1)));

    private WarfareItems() {
    }

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        modBus.addListener(WarfareItems::tabs);
    }

    private static void tabs(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) {
            event.accept(FIELD_JOURNAL.get());
            event.accept(WAR_HORN.get());
        }
    }

    public static final class FieldJournalItem extends Item {
        public FieldJournalItem(Properties properties) {
            super(properties);
        }

        @Override
        public void appendHoverText(
                net.minecraft.world.item.ItemStack stack,
                net.minecraft.world.level.Level level,
                java.util.List<net.minecraft.network.chat.Component> lines,
                net.minecraft.world.item.TooltipFlag flag) {
            lines.add(net.minecraft.network.chat.Component.translatableWithFallback(
                    "tooltip.mcakingdoms.field_journal",
                    "Use to open the War Room or review field reports.")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (player instanceof ServerPlayer sp) {
                FieldCommandNetwork.sendOpenToPlayer(sp);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
    }

    public static final class WarHornItem extends Item {
        public WarHornItem(Properties properties) {
            super(properties);
        }

        @Override
        public void appendHoverText(
                net.minecraft.world.item.ItemStack stack,
                net.minecraft.world.level.Level level,
                java.util.List<net.minecraft.network.chat.Component> lines,
                net.minecraft.world.item.TooltipFlag flag) {
            lines.add(net.minecraft.network.chat.Component.translatableWithFallback(
                    "tooltip.mcakingdoms.war_horn",
                    "Sound to open Field Command for active soldiers nearby.")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (player instanceof ServerPlayer sp) {
                if (FieldCommandNetwork.sendOpenToPlayer(sp)) {
                    level.playSound(null, sp.blockPosition(), WarfareSounds.HORN_RALLY.get(),
                            SoundSource.PLAYERS, 1.0F, 1.0F);
                    sp.getCooldowns().addCooldown(this, 60);
                    sp.sendSystemMessage(Component.translatableWithFallback("warfare.mcakingdoms.horn.sounded",
                            "Sounded the rally horn across nearby companies."));
                }
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
    }
}
