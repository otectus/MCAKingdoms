package dev.otectus.mcakingdoms.client.book;

import dev.otectus.mcakingdoms.client.HeraldryRenderer;
import dev.otectus.mcakingdoms.presentation.KingdomSummary;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.narration.NarratedElementType;

/** A vanilla Button (focus, narration, tooltip and input) with high-contrast tooled leather. */
public final class BookButton extends Button {
    public enum Kind { CONTROL, INDEX, RIBBON }
    private Kind kind = Kind.CONTROL;
    private KingdomSummary crest;
    private Component trailing;
    private net.minecraft.world.item.ItemStack icon;
    private long pressedUntil;

    public BookButton crest(KingdomSummary value) { crest = value; return this; }
    public void offer(Component label, Component price) {
        trailing = price;
        // The generic picker supplies a tooltip. Only repeat visible columns when clipped.
        setTooltip(null);
        var hover = label.getStyle().getHoverEvent();
        if (hover != null) {
            var item = hover.getValue(net.minecraft.network.chat.HoverEvent.Action.SHOW_ITEM);
            if (item != null) icon = item.getItemStack();
        }
    }

    @Override public void onPress() {
        pressedUntil = System.nanoTime() + 90_000_000L;
        super.onPress();
    }

    private String glyph;
    private boolean selected;
    private Component overflowLabel;
    private Tooltip overflowTooltip;
    private int overflowWidth = -1;
    private net.minecraft.locale.Language overflowLanguage;
    private net.minecraft.client.gui.Font overflowFont;

    private BookButton(Button.Builder builder) { super(builder); }

    public BookButton kind(Kind value) { kind = value; return this; }
    /** The visible symbol can be short while the button keeps its full localized narration. */
    public BookButton glyph(String value) { glyph = value; return this; }
    public BookButton selected(boolean value) { selected = value; return this; }

    public static Builder builder(Component label, OnPress press) { return new Builder(label, press); }

    @Override public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partial) {
        boolean hover = active && isHovered();
        if (kind == Kind.RIBBON) {
            g.fill(getX() + 1, getY() + 2, getX() + width + 1, getY() + height + 1, 0x40000000);
            g.fill(getX(), getY(), getX() + width, getY() + height, 0xFF000000 | (hover ? 0x893C3F : BookSkin.RED));
            g.renderOutline(getX(), getY(), width, height, selected || hover ? 0xFF000000 | BookSkin.FOCUS : 0xFFBA9557);
            if (selected) g.fill(getX() + 2, getY() + height - 3, getX() + width - 2, getY() + height - 1, 0xFF000000 | BookSkin.FOCUS);
        } else BookSkin.button(g, getX(), getY(), width, height, active, hover, kind == Kind.INDEX, selected);
        boolean pressed = pressedUntil != 0 && System.nanoTime() < pressedUntil;
        if (pressed) g.fill(getX()+2, getY()+2, getX()+width-2, getY()+height-2, 0x60000000);
        var font = Minecraft.getInstance().font;
        boolean row = kind == Kind.INDEX;
        int inset = (row ? 10 : 6) + (icon != null || crest != null ? 20 : 0);
        int available = width - inset - (row ? 8 : 6);
        // Let a long translation use spare room before clipping either column.
        int column = 0;
        if (trailing != null && available >= 100) {
            int preferred = font.width(trailing);
            int spare = available - font.width(getMessage()) - 6;
            column = Math.min(preferred, Math.max(available / 2, spare));
        }
        if (column > 0) available -= column + 6;
        // Explicit help wins. Otherwise clipped/localized names remain available without waiting for scrolling text.
        if (glyph == null && (getTooltip() == null || getTooltip() == overflowTooltip)
                && (overflowWidth != width || overflowFont != font || overflowLanguage != net.minecraft.locale.Language.getInstance()
                || !getMessage().equals(overflowLabel))) {
            overflowFont = font;
            overflowLanguage = net.minecraft.locale.Language.getInstance();
            overflowWidth = width;
            overflowLabel = getMessage().copy();
            boolean clipped = font.width(getMessage()) > available || trailing != null && font.width(trailing) > column;
            overflowTooltip = !clipped ? null : Tooltip.create(trailing == null ? getMessage()
                    : getMessage().copy().append("\n").append(trailing));
            setTooltip(overflowTooltip);
        }
        int color = !active && !selected ? 0xA8AAAB : hover || isFocused() ? 0xF7F4E9 : BookSkin.CONTROL_TEXT;
        int y = getY() + (height - 8) / 2 + (pressed ? 1 : 0);
        if (glyph != null) {
            g.drawString(font, glyph, getX() + (width - font.width(glyph)) / 2, y, color, true);
        } else {
            int iconY = getY() + (height - 16) / 2;
            if (icon != null) g.renderItem(icon, getX() + 10, iconY);
            else if (crest != null) HeraldryRenderer.row(g, crest, getX() + 10, iconY);
            var language = net.minecraft.locale.Language.getInstance();
            if (column > 0) {
                var amount = language.getVisualOrder(font.ellipsize(trailing, column));
                int end = getX() + width - 8;
                g.drawString(font, BookSkin.label(amount, 0xE8CE93), end - font.width(amount), y, color, true);
            }
            var line = language.getVisualOrder(font.ellipsize(getMessage(), Math.max(0, available)));
            int x = row ? getX() + inset : getX() + (width - font.width(line)) / 2;
            g.drawString(font, BookSkin.label(line, color), x, y, color, true);
        }
        if (isFocused()) BookSkin.focus(g, getX(), getY(), width, height);
    }

    @Override public void updateWidgetNarration(NarrationElementOutput output) {
        super.updateWidgetNarration(output);
        if (selected) output.add(NarratedElementType.HINT, Component.translatable("menu.mcakingdoms.current_selection"));
    }

    public static final class Builder extends Button.Builder {
        private Builder(Component label, OnPress press) { super(label, press); }
        @Override public Builder bounds(int x, int y, int w, int h) { super.bounds(x, y, w, h); return this; }
        @Override public Builder tooltip(Tooltip tip) { super.tooltip(tip); return this; }
        @Override public Builder createNarration(CreateNarration narration) { super.createNarration(narration); return this; }
        @Override public BookButton build() { return (BookButton) super.build(BookButton::new); }
    }
}
