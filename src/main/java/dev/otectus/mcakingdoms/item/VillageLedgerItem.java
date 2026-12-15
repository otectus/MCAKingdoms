package dev.otectus.mcakingdoms.item;

import dev.otectus.mcakingdoms.network.NetworkHandler;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

public final class VillageLedgerItem extends Item {
    public VillageLedgerItem(Properties properties) {
        super(properties);
    }

    @Override
    public void appendHoverText(
            net.minecraft.world.item.ItemStack stack,
            net.minecraft.world.level.Level level,
            java.util.List<net.minecraft.network.chat.Component> lines,
            net.minecraft.world.item.TooltipFlag flag) {
        lines.add(net.minecraft.network.chat.Component.translatableWithFallback(
                "tooltip.mcakingdoms.village_ledger",
                "Use to open the Known Settlements ledger.")
                .withStyle(net.minecraft.ChatFormatting.GRAY));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer serverPlayer) {
            NetworkHandler.openLedger(serverPlayer);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }
}
