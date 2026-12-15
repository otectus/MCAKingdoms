package dev.otectus.mcakingdoms.item;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;

import java.util.List;

/** A banner, shield or noticeboard item; when it was placed before, it names the kingdom it stands for (B3). */
public final class HeraldicBlockItem extends BlockItem {
    public HeraldicBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    private static CompoundTag heraldryTag(ItemStack stack) {
        CompoundTag custom = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        if (custom.contains("Heraldry", Tag.TAG_COMPOUND)) return custom.getCompound("Heraldry");
        CompoundTag be = stack.getOrDefault(DataComponents.BLOCK_ENTITY_DATA, CustomData.EMPTY).copyTag();
        return be.contains("Heraldry", Tag.TAG_COMPOUND) ? be.getCompound("Heraldry") : null;
    }

    /** The kingdom an earlier placement gave this item, or empty. */
    public static String kingdom(ItemStack stack) {
        CompoundTag tag = heraldryTag(stack);
        String kingdom = tag == null ? "" : tag.getString("Kingdom");
        return ResourceLocation.tryParse(kingdom) == null ? "" : kingdom;
    }

    /** A colour a placed object handed to its item (server-written), or {@code fallback}. */
    public static int colour(ItemStack stack, String key, int fallback) {
        CompoundTag tag = heraldryTag(stack);
        return tag != null && tag.contains(key) ? tag.getInt(key) & 0xFFFFFF : fallback;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        String kingdom = kingdom(stack);
        var id = ResourceLocation.tryParse(kingdom);
        if (id == null || kingdom.isEmpty()) {
            lines.add(Component.translatableWithFallback("item.mcakingdoms.heraldic.unbound", "Stands for the kingdom where it is placed.").withStyle(ChatFormatting.GRAY));
            return;
        }
        lines.add(Component.translatableWithFallback("item.mcakingdoms.heraldic.bound", "Of %s", Component.translatable("kingdom." + id.getNamespace() + "." + id.getPath())).withStyle(ChatFormatting.GRAY));
    }
}
