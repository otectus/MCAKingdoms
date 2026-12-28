package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.client.book.BookButton;
import dev.otectus.mcakingdoms.client.book.BookLayout;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import dev.otectus.mcakingdoms.config.EffectiveRulesService;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.*;

/**
 * Synced read-only Server Rules screen accessible from the Kingdom Hub and Settings (Section 8.7 / UI-05 / CF-01).
 *
 * <p>Always displays the server-synced {@link ClientRules#current()} snapshot (never reading local client config files).
 * Shows a clear waiting message if rules have not arrived yet. Operators see the config file/key and a "Copy path"
 * button without remote file editing.
 */
public final class ServerRulesScreen extends Screen {
    private final Screen parent;
    private BookLayout folio;
    private int topicIndex = 0;
    private int scroll = 0;
    private int maxScroll = 0;
    private List<String> topics = List.of();
    private List<EffectiveRulesService.RuleEntry> visibleEntries = List.of();
    private boolean copiedFeedback = false;

    public ServerRulesScreen(Screen parent) {
        super(t("title", "Server rules"));
        this.parent = parent;
    }

    private static Component t(String key, String fallback, Object... args) {
        return Component.translatableWithFallback("screen.mcakingdoms.rules." + key, fallback, args);
    }

    private boolean isOperator() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.hasPermissions(2);
    }

    @Override
    protected void init() {
        super.init();
        clearWidgets();
        folio = BookLayout.folio(width, height, 520, 360);
        int x = folio.x() + 18;
        int w = folio.width() - 36;
        int top = folio.y();

        var rulesOpt = ClientRules.current();
        if (rulesOpt.isPresent()) {
            Set<String> topicSet = new LinkedHashSet<>();
            for (var e : rulesOpt.get().entries()) {
                topicSet.add(e.topic().isBlank() ? "general" : e.topic());
            }
            topics = new ArrayList<>(topicSet);
            if (topics.isEmpty()) topics = List.of("general");
            topicIndex = Math.max(0, Math.min(topicIndex, topics.size() - 1));
            String selected = topics.get(topicIndex);
            visibleEntries = rulesOpt.get().entries().stream()
                    .filter(e -> selected.equals(e.topic().isBlank() ? "general" : e.topic()))
                    .toList();
        } else {
            topics = List.of();
            visibleEntries = List.of();
        }

        // Topic tabs across top of folio (wrap cleanly into 2 rows on compact viewports)
        if (!topics.isEmpty()) {
            int count = Math.min(topics.size(), 6);
            boolean twoRowTabs = count > 3 && w < 308;
            int cols = twoRowTabs ? (count + 1) / 2 : count;
            int tabW = Math.max(48, (w - (cols - 1) * 4) / cols);
            for (int i = 0; i < count; i++) {
                int idx = i;
                int col = twoRowTabs ? (i % cols) : i;
                int row = twoRowTabs ? (i / cols) : 0;
                String topic = topics.get(i);
                var btn = addRenderableWidget(BookButton.builder(topicLabel(topic), b -> {
                    topicIndex = idx;
                    scroll = 0;
                    copiedFeedback = false;
                    rebuildWidgets();
                }).bounds(x + col * (tabW + 4), top + 28 + row * 20, tabW, 18).build().selected(i == topicIndex));
                btn.active = i != topicIndex;
            }
        }

        // Operator "Copy path" button dynamically reading the current top-visible rule key
        int footerY = folio.bottom() - 28;
        if (isOperator() && !visibleEntries.isEmpty()) {
            String currentKey = currentSelectedKey();
            addRenderableWidget(BookButton.builder(
                    copiedFeedback ? t("copied", "Copied!") : t("copy_path", "Copy key"),
                    b -> {
                        if (minecraft != null && !visibleEntries.isEmpty()) {
                            minecraft.keyboardHandler.setClipboard(currentSelectedKey());
                            copiedFeedback = true;
                            rebuildWidgets();
                        }
                    }).bounds(x, footerY, 100, 20)
                    .tooltip(Tooltip.create(t("copy_path.help", "Copies the server config key to your clipboard: %s", currentKey)))
                    .build());
        }

        addRenderableWidget(BookButton.builder(t("back", "Back"), b -> onClose())
                .bounds(folio.x() + folio.width() - 98, footerY, 80, 20).build());
    }

    private String currentSelectedKey() {
        return visibleEntries.isEmpty() ? "" : visibleEntries.get(Math.max(0, Math.min(scroll, visibleEntries.size() - 1))).key();
    }

    private static Component topicLabel(String topic) {
        return Component.translatableWithFallback("screen.mcakingdoms.rules.topic." + topic.toLowerCase(Locale.ROOT),
                topic.substring(0, 1).toUpperCase(Locale.ROOT) + topic.substring(1));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        BookSkin.cover(g, folio.x(), folio.y(), folio.width(), folio.height(), false, BookSkin.Binding.TASKS);
        g.drawString(font, title, folio.x() + 18, folio.y() + 14, BookSkin.INK, false);

        int x = folio.x() + 18;
        int w = folio.width() - 36;
        boolean twoRowTabs = !topics.isEmpty() && Math.min(topics.size(), 6) > 3 && w < 308;
        int y = folio.y() + (twoRowTabs ? 74 : 56);
        int maxY = folio.bottom() - 36;

        if (ClientRules.current().isEmpty()) {
            g.drawWordWrap(font, t("waiting", "Rules have not arrived from the server yet."), x, y + 8, w, BookSkin.MUTED);
        } else if (visibleEntries.isEmpty()) {
            g.drawWordWrap(font, t("empty", "No server rules are listed under this topic."), x, y + 8, w, BookSkin.MUTED);
        } else {
            boolean op = isOperator();
            int rowH = op ? 38 : 30;
            int perPage = Math.max(1, (maxY - y) / rowH);
            maxScroll = Math.max(0, visibleEntries.size() - perPage);
            scroll = Math.max(0, Math.min(scroll, maxScroll));
            for (int i = scroll; i < Math.min(visibleEntries.size(), scroll + perPage); i++) {
                var e = visibleEntries.get(i);
                int ry = y + (i - scroll) * rowH;
                g.drawString(font, e.name(), x, ry, BookSkin.INK, false);
                String valText = e.value().getString();
                int valW = font.width(valText);
                g.drawString(font, e.value(), x + w - valW, ry, BookSkin.GOLD, false);
                String explain = e.explanation().getString();
                int maxExplainW = Math.max(40, w - 8);
                if (font.width(explain) > maxExplainW) {
                    explain = font.plainSubstrByWidth(explain, Math.max(16, maxExplainW - font.width("…"))) + "…";
                }
                g.drawString(font, Component.literal(explain), x + 4, ry + 11, BookSkin.MUTED, false);
                if (op) {
                    Component src = Component.translatableWithFallback(
                            "screen.mcakingdoms.rules.source." + e.source().name().toLowerCase(Locale.ROOT),
                            e.source().name());
                    g.drawString(font, t("op_key", "%s · %s", src, e.key()), x + 4, ry + 22, 0xFF6B5B4A, false);
                }
            }
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (maxScroll > 0) {
            int next = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(delta)));
            if (next != scroll) {
                scroll = next;
                copiedFeedback = false;
                if (isOperator()) rebuildWidgets();
            }
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_DOWN && scroll < maxScroll) {
            scroll++;
            copiedFeedback = false;
            if (isOperator()) rebuildWidgets();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP && scroll > 0) {
            scroll--;
            copiedFeedback = false;
            if (isOperator()) rebuildWidgets();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }
}
