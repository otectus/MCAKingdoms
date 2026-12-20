package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

public final class HeraldryRenderer {
    private HeraldryRenderer() {
    }

    public static void render(GuiGraphics graphics, KingdomSummary kingdom, int x, int y, int size) {
        render(graphics, kingdom.heraldryIcon(), kingdom.uiColor(), x, y, size);
    }

    public static void render(GuiGraphics graphics, ResourceLocation logical, int uiColor,
                              int x, int y, int size) {
        renderInBook(graphics, logical, x, y, size);
        graphics.fill(x - 2, y - 2, x, y + size + 2, 0xFF000000 | uiColor);
    }

    public static void row(GuiGraphics graphics, KingdomSummary realm, int x, int y) {
        graphics.fill(x, y, x + 16, y + 16, 0xFFE5CEA2);
        graphics.fill(x, y, x + 2, y + 16, 0xFF000000 | realm.uiColor());
        draw(graphics, realm.heraldryIcon(), x + 2, y + 2, 12);
    }

    public static void renderInBook(GuiGraphics graphics, ResourceLocation logical, int x, int y, int size) {
        graphics.fill(x - 3, y - 3, x + size + 3, y + size + 3, 0xFFE5CEA2);
        graphics.renderOutline(x - 3, y - 3, size + 6, size + 6, 0xFF000000 | BookSkin.GOLD);
        draw(graphics, logical, x, y, size);
    }

    private static final java.util.Map<ResourceLocation, ResourceLocation> textures = new java.util.HashMap<>();

    static void invalidate() { textures.clear(); }

    public static ResourceLocation texture(ResourceLocation logical) {
        return textures.computeIfAbsent(logical, HeraldryRenderer::resolve);
    }

    private static ResourceLocation resolve(ResourceLocation logical) {
        ResourceLocation fallback = ResourceLocation.fromNamespaceAndPath("mcakingdoms", "textures/gui/heraldry/external.png");
        ResourceLocation texture = logical == null ? fallback
                : ResourceLocation.fromNamespaceAndPath(logical.getNamespace(), "textures/gui/heraldry/" + logical.getPath() + ".png");
        var mc = net.minecraft.client.Minecraft.getInstance();
        if (mc != null && mc.getResourceManager().getResource(texture).isEmpty()) texture = fallback;
        return texture;
    }

    private static void draw(GuiGraphics graphics, ResourceLocation logical, int x, int y, int size) {
        ResourceLocation texture = texture(logical);
        graphics.blit(texture, x, y, 0.0F, 0.0F, size, size, size, size);
    }
}
