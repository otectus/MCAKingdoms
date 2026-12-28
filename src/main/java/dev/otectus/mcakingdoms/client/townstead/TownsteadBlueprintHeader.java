package dev.otectus.mcakingdoms.client.townstead;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.client.HeraldryRenderer;
import dev.otectus.mcakingdoms.client.book.BookSkin;
import dev.otectus.mcakingdoms.compat.townstead.TownsteadIntegrationConfig;
import dev.otectus.mcakingdoms.compat.townstead.network.TownsteadCivicHeaderPacket;
import dev.otectus.mcakingdoms.compat.townstead.network.TownsteadCivicNetwork;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.bus.api.SubscribeEvent;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;

/** Soft Forge render hook for MCA/Townstead Blueprint screens. */
public final class TownsteadBlueprintHeader {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final long RETRY_MILLIS = 1_000L;
    private static final long REFRESH_MILLIS = 2_000L;
    private static final int MAX_HEADER_WIDTH = 230;
    private static final int MIN_HEADER_WIDTH = 96;
    private static final int HEADER_HEIGHT = 22;
    private static final int LEFT_CONTROL_EDGE = 29;
    private static final int RIGHT_CONTROL_WIDTH = 55;
    private static final int NAVIGATION_WIDTH = 46;
    private static final int HEADER_Y = 4;
    private static final int TITLE_CLEARANCE_Y = HEADER_Y + HEADER_HEIGHT + 4;
    private static final int CENTER_TITLE_HALF_WIDTH = 74;
    private static final String[] SCREEN_CLASSES = {
            "net.conczin.mca.client.gui.BlueprintScreen",
            "neoforge.net.conczin.mca.client.gui.BlueprintScreen",
            "forge.net.conczin.mca.client.gui.BlueprintScreen",
            "forge.net.mca.client.gui.BlueprintScreen",
            "net.mca.client.gui.BlueprintScreen"
    };
    private static final AtomicBoolean FAILURE_REPORTED = new AtomicBoolean();
    private static volatile Method cachedAddWidget;
    private static volatile boolean addWidgetResolved;
    private static volatile Class<?> cachedTitleScreenClass;
    private static volatile Method cachedLayoutTitleY;
    private static Screen activeScreen;
    private static Key activeKey;
    private static long requestId;
    private static long lastRequestMillis;
    private static boolean responseReceived;
    private static TownsteadCivicHeaderPacket.Header header;
    private static HeaderLayout lastLayout;
    /** A real widget, so the control is reachable by keyboard and read by narration; shown only with the header. */
    private static net.minecraft.client.gui.components.Button navigation;

    /** Pure layout record for unit-testing header placement across MCA 7.7.x and 7.8.5 compact GUI heights. */
    public record HeaderLayout(int x, int y, int width, int height, boolean showButton, int buttonX, int buttonY) {
        public boolean containsPoint(double mouseX, double mouseY) {
            return mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
        }

        public boolean buttonContainsPoint(double mouseX, double mouseY) {
            return showButton && mouseX >= buttonX && mouseX < buttonX + NAVIGATION_WIDTH
                    && mouseY >= buttonY && mouseY < buttonY + 12;
        }
    }

    private TownsteadBlueprintHeader() {
    }

    public static void init() {
        TownsteadCivicNetwork.setClientReceiver(TownsteadBlueprintHeader::receive);
        NeoForge.EVENT_BUS.register(TownsteadBlueprintHeader.class);
    }

    @SubscribeEvent
    public static void render(ScreenEvent.Render.Post event) {
        if (!TownsteadIntegrationConfig.ENABLE_BLUEPRINT_HEADER.get() || !isBlueprint(event.getScreen())) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null) return;
        Optional<Integer> villageId = villageId(event.getScreen());
        if (villageId.isEmpty()) return;
        ResourceLocation dimension = minecraft.player.level().dimension().location();
        Key key = new Key(dimension, villageId.get());
        if (activeScreen != event.getScreen() || !key.equals(activeKey)) {
            activeScreen = event.getScreen();
            activeKey = key;
            header = null;
            responseReceived = false;
            sendRequest(dimension, villageId.get());
        } else {
            long interval = responseReceived ? REFRESH_MILLIS : RETRY_MILLIS;
            if (System.currentTimeMillis() - lastRequestMillis >= interval) {
                sendRequest(dimension, villageId.get());
            }
        }
        boolean shown = header != null && !isTownsteadPage(event.getScreen());
        if (shown) {
            ensureAttached(event.getScreen());
            draw(event.getGuiGraphics(), event.getScreen(), header);
            // The plaque is painted after the screen's own widgets, so the control is painted again on top of it.
            if (navigation != null && navigation.visible) navigation.render(event.getGuiGraphics(), event.getMouseX(), event.getMouseY(), event.getPartialTick());
        } else {
            lastLayout = null;
            if (navigation != null) navigation.visible = false;
        }
    }

    @SubscribeEvent
    public static void init(ScreenEvent.Init.Post event) {
        if (!TownsteadIntegrationConfig.ENABLE_BLUEPRINT_HEADER.get() || !isBlueprint(event.getScreen())) return;
        Screen screen = event.getScreen();
        navigation = buildNavigationButton(screen);
        navigation.visible = false;
        event.addListener(navigation);
    }

    /**
     * Called from {@code BlueprintScreen#setPage} after MCA's {@code clearWidgets()} removes listeners:
     * re-attaches the Services button so keyboard focus, narration, and mouse input stay alive.
     */
    public static void onBlueprintPageChanged(Object screenObj) {
        if (!(screenObj instanceof Screen screen) || !TownsteadIntegrationConfig.ENABLE_BLUEPRINT_HEADER.get()
                || !isBlueprint(screen)) {
            return;
        }
        if (navigation == null) {
            navigation = buildNavigationButton(screen);
            navigation.visible = false;
        }
        ensureAttached(screen);
    }

    @SubscribeEvent
    public static void mouseClicked(ScreenEvent.MouseButtonPressed.Pre event) {
        if (event.getButton() != 0 || !TownsteadIntegrationConfig.ENABLE_BLUEPRINT_HEADER.get()) return;
        Screen screen = event.getScreen();
        if (!isBlueprint(screen) || header == null || isTownsteadPage(screen)) return;
        HeaderLayout layout = lastLayout;
        if (layout == null) return;
        double mx = event.getMouseX();
        double my = event.getMouseY();
        if (navigation != null && navigation.visible && navigation.active
                && layout.buttonContainsPoint(mx, my)) {
            openManagementScreen(screen, header);
            event.setCanceled(true);
            return;
        }
        if (!layout.showButton() && layout.containsPoint(mx, my)) {
            openManagementScreen(screen, header);
            event.setCanceled(true);
        }
    }

    private static net.minecraft.client.gui.components.Button buildNavigationButton(Screen screen) {
        return dev.otectus.mcakingdoms.client.book.BookButton.builder(Component.translatable("townstead.mcakingdoms.header.services"), button -> {
                    var shown = header;
                    if (shown != null) openManagementScreen(screen, shown);
                }).bounds(0, 0, NAVIGATION_WIDTH, 12)
                .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("townstead.mcakingdoms.header.services_help"))).build();
    }

    private static void openManagementScreen(Screen screen, TownsteadCivicHeaderPacket.Header shown) {
        if (shown == null) return;
        dev.otectus.mcakingdoms.client.InteractionClient.open(screen, "townstead.government", "",
                dev.otectus.mcakingdoms.client.InteractionClient.prefill("settlement", shown.settlement()));
    }

    /** Re-attaches {@link #navigation} to {@code screen} if {@code BlueprintScreen#setPage} cleared widgets. */
    static boolean ensureAttached(Screen screen) {
        if (screen == null || navigation == null) return false;
        if (screen.children().contains(navigation)) return true;
        Method addWidget = resolveAddWidget();
        if (addWidget == null) return false;
        try {
            addWidget.invoke(screen, navigation);
            return screen.children().contains(navigation);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Method resolveAddWidget() {
        if (addWidgetResolved) return cachedAddWidget;
        addWidgetResolved = true;
        for (String name : new String[]{"addWidget", "addEventWidget"}) {
            try {
                Method m = Screen.class.getDeclaredMethod(name, GuiEventListener.class);
                m.setAccessible(true);
                cachedAddWidget = m;
                return m;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    @SubscribeEvent
    public static void keyPressed(ScreenEvent.KeyPressed.Post event) {
        if (event.getScreen() == activeScreen && isBlueprint(event.getScreen())
                && (event.getKeyCode() == 257 || event.getKeyCode() == 335)) {
            scheduleSoonRefresh();
        }
    }

    @SubscribeEvent
    public static void mouseReleased(ScreenEvent.MouseButtonReleased.Post event) {
        if (event.getScreen() == activeScreen && isBlueprint(event.getScreen())) {
            scheduleSoonRefresh();
        }
    }

    private static void scheduleSoonRefresh() {
        lastRequestMillis = Math.min(lastRequestMillis, System.currentTimeMillis() - REFRESH_MILLIS + 150L);
    }

    @SubscribeEvent
    public static void closing(ScreenEvent.Closing event) {
        if (event.getScreen() == activeScreen || isBlueprint(event.getScreen())) {
            clearState();
        }
    }

    @SubscribeEvent
    public static void loggingOut(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event) {
        clearState();
    }

    private static void clearState() {
        activeScreen = null;
        activeKey = null;
        header = null;
        lastLayout = null;
        requestId = 0;
        lastRequestMillis = 0;
        responseReceived = false;
        navigation = null;
    }

    private static void receive(TownsteadCivicHeaderPacket packet) {
        Key key = new Key(packet.dimension(), packet.villageId());
        if (packet.requestId() == requestId && key.equals(activeKey)) {
            responseReceived = true;
            header = packet.header().orElse(null);
        }
    }

    private static void sendRequest(ResourceLocation dimension, int villageId) {
        responseReceived = false;
        requestId = TownsteadCivicNetwork.request(dimension, villageId);
        lastRequestMillis = System.currentTimeMillis();
    }

    /**
     * Computes header plaque and button geometry. On MCA 7.8.5 compact GUI heights where {@code layoutTitleY()} places
     * the village title at y=7..28, anchors the header cleanly into the top-right margin (or bottom-right fallback)
     * so it never overlaps the village title.
     */
    public static HeaderLayout computeLayout(int screenWidth, int screenHeight, OptionalInt layoutTitleY, boolean hasNavigation) {
        int availableWidth = screenWidth - LEFT_CONTROL_EDGE - RIGHT_CONTROL_WIDTH;
        if (availableWidth < MIN_HEADER_WIDTH) return null;

        boolean titleCollision = layoutTitleY.isPresent() && layoutTitleY.getAsInt() < TITLE_CLEARANCE_Y;
        int x;
        int y;
        int width;
        if (titleCollision) {
            int rightZoneStart = screenWidth / 2 + CENTER_TITLE_HALF_WIDTH;
            int rightZoneWidth = screenWidth - rightZoneStart - 4;
            if (rightZoneWidth >= MIN_HEADER_WIDTH) {
                width = Math.min(MAX_HEADER_WIDTH, rightZoneWidth);
                x = screenWidth - width - 4;
                y = HEADER_Y;
            } else {
                width = Math.min(MAX_HEADER_WIDTH, availableWidth);
                x = Math.max(LEFT_CONTROL_EDGE,
                        Math.min((screenWidth - width) / 2, screenWidth - RIGHT_CONTROL_WIDTH - width));
                y = Math.max(TITLE_CLEARANCE_Y, screenHeight - HEADER_HEIGHT - 4);
            }
        } else {
            width = Math.min(MAX_HEADER_WIDTH, availableWidth);
            x = Math.max(LEFT_CONTROL_EDGE,
                    Math.min((screenWidth - width) / 2, screenWidth - RIGHT_CONTROL_WIDTH - width));
            y = HEADER_Y;
        }
        boolean showButton = hasNavigation && width - 29 - NAVIGATION_WIDTH - 4 >= 60;
        return new HeaderLayout(x, y, width, HEADER_HEIGHT, showButton, x + width - NAVIGATION_WIDTH - 3, y + 9);
    }

    private static OptionalInt probeLayoutTitleY(Screen screen) {
        if (screen == null) return OptionalInt.empty();
        Class<?> cls = screen.getClass();
        if (cachedTitleScreenClass != cls) {
            cachedTitleScreenClass = cls;
            try {
                Method m = cls.getDeclaredMethod("layoutTitleY");
                m.setAccessible(true);
                cachedLayoutTitleY = m;
            } catch (Throwable ignored) {
                cachedLayoutTitleY = null;
            }
        }
        Method m = cachedLayoutTitleY;
        if (m == null) return OptionalInt.empty();
        try {
            Object val = m.invoke(screen);
            return val instanceof Number n ? OptionalInt.of(n.intValue()) : OptionalInt.empty();
        } catch (Throwable ignored) {
            return OptionalInt.empty();
        }
    }

    private static void draw(GuiGraphics graphics, Screen screen, TownsteadCivicHeaderPacket.Header value) {
        Minecraft minecraft = Minecraft.getInstance();
        HeaderLayout layout = computeLayout(screen.width, screen.height, probeLayoutTitleY(screen), navigation != null);
        lastLayout = layout;
        if (layout == null) {
            if (navigation != null) navigation.visible = false;
            return;
        }
        int x = layout.x();
        int y = layout.y();
        int width = layout.width();
        graphics.flush();
        BookSkin.plaque(graphics, x, y, width, HEADER_HEIGHT, BookSkin.Binding.LEDGER);
        HeraldryRenderer.render(graphics, value.heraldryIcon(), value.uiColor(), x + 6, y + 3, 16);
        Component kingdom = Component.translatable(value.kingdomNameKey());
        int textWidth = width - 29;
        Component title = fit(minecraft,
                Component.literal(value.settlementName()).append(" · ").append(kingdom), textWidth);
        graphics.drawString(minecraft.font,
                title, x + 25, y + 2, BookSkin.INK, false);
        Component second = Component.translatable("menu.mcakingdoms.header.standing", formatStanding(value.standingTier()));
        if (!value.authorityKey().isBlank()) second = Component.empty().append(second).append(" · ").append(Component.translatable(value.authorityKey()));
        boolean button = layout.showButton();
        int secondWidth = button ? textWidth - NAVIGATION_WIDTH - 4 : textWidth;
        graphics.drawString(minecraft.font, fit(minecraft, second, secondWidth), x + 25, y + 11, BookSkin.MUTED, false);
        if (navigation != null) {
            // Only where it fits inside the plaque; a narrow window keeps the header text and drops the control.
            navigation.visible = button;
            navigation.setPosition(layout.buttonX(), layout.buttonY());
        }
    }

    private static Component fit(Minecraft minecraft, Component value, int maxWidth) {
        String text = value.getString();
        if (minecraft.font.width(text) <= maxWidth) return value;
        String ellipsis = "...";
        int contentWidth = Math.max(0, maxWidth - minecraft.font.width(ellipsis));
        return Component.literal(minecraft.font.plainSubstrByWidth(text, contentWidth) + ellipsis);
    }

    private static Component formatStanding(String raw) {
        if (raw == null || raw.isBlank()) return Component.translatableWithFallback("faction.mcakingdoms.tier.neutral", "Neutral");
        int localIdx = raw.indexOf(" / local ");
        String base = localIdx >= 0 ? raw.substring(0, localIdx).strip() : raw.strip();
        Component tier = Component.translatableWithFallback(
                "faction.mcakingdoms.tier." + base.toLowerCase(java.util.Locale.ROOT), display(base));
        if (localIdx < 0) return tier;
        String localVal = raw.substring(localIdx + " / local ".length()).strip();
        return Component.empty().append(tier).append(
                Component.translatableWithFallback("menu.mcakingdoms.header.local_standing", " / local %s", localVal));
    }

    private static String display(String value) {
        String text = value.replace('_', ' ');
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static boolean isBlueprint(Screen screen) {
        String name = screen.getClass().getName();
        for (String candidate : SCREEN_CLASSES) if (candidate.equals(name)) return true;
        return false;
    }

    private static boolean isTownsteadPage(Screen screen) {
        try {
            Field field = screen.getClass().getDeclaredField("page");
            field.setAccessible(true);
            Object value = field.get(screen);
            return value instanceof String page && page.startsWith("townstead_");
        } catch (ReflectiveOperationException ignored) {
            return false;
        }
    }

    private static Optional<Integer> villageId(Screen screen) {
        try {
            Object village;
            try {
                Method accessor = screen.getClass().getMethod("townstead$getVillage");
                village = accessor.invoke(screen);
            } catch (ReflectiveOperationException noAccessor) {
                Field field = screen.getClass().getDeclaredField("village");
                field.setAccessible(true);
                village = field.get(screen);
            }
            if (village == null) return Optional.empty();
            Object id = village.getClass().getMethod("getId").invoke(village);
            return id instanceof Number number && number.intValue() >= 0
                    ? Optional.of(number.intValue()) : Optional.empty();
        } catch (Throwable throwable) {
            if (FAILURE_REPORTED.compareAndSet(false, true)) {
                LOGGER.warn("[MCA: Kingdoms] Townstead Blueprint civic header probe failed; server integration remains active",
                        throwable);
            }
            return Optional.empty();
        }
    }

    private record Key(ResourceLocation dimension, int villageId) {
    }
}
