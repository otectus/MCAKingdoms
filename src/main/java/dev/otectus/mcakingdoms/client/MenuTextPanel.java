package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.client.rich.Pieces;
import dev.otectus.mcakingdoms.client.rich.RichPanel;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Task and confirmation copy presented in the same measured pane as other manuscript content. */
public final class MenuTextPanel extends RichPanel {
    private boolean showHeading = true;

    public MenuTextPanel(int x, int y, int width, int height, Component heading) {
        super(x, y, width, height, heading);
    }

    @Override public MenuTextPanel manuscript() {
        super.manuscript();
        return this;
    }

    /** A screen that already prints the title can use the pane label for narration alone. */
    public MenuTextPanel beneathTitle() {
        showHeading = false;
        return this;
    }

    public void setContent(List<Component> paragraphs) {
        var pieces = new ArrayList<Piece>();
        if (showHeading) pieces.add(Pieces.heading("title", getMessage()));
        for (int i = 0; i < paragraphs.size(); i++) {
            Component paragraph = paragraphs.get(i);
            String id = "paragraph_" + i;
            pieces.add(isSection(paragraph) ? Pieces.heading(id, paragraph) : Pieces.text(id, paragraph));
        }
        setPieces(pieces);
    }

    private static boolean isSection(Component paragraph) {
        if (paragraph.getStyle().isBold() && paragraph.getStyle().getColor() != null
                && paragraph.getStyle().getColor().getValue() == ChatFormatting.GOLD.getColor()) return true;
        if (paragraph.getSiblings().size() != 1) return false;
        Component child = paragraph.getSiblings().get(0);
        return paragraph.getString().equals(child.getString()) && isSection(child);
    }
}
