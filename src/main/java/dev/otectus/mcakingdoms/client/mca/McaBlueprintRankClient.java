package dev.otectus.mcakingdoms.client.mca;

import com.mojang.logging.LogUtils;
import dev.otectus.mcakingdoms.compat.mca.McaBlueprintDiagnostics;
import dev.otectus.mcakingdoms.compat.mca.McaRankPolicy;
import dev.otectus.mcakingdoms.network.BlueprintRankPacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Client presentation coordinator for MCA Blueprint office rank synchronization (R1-R3).
 *
 * <p>Displays earned vs office recognition without overlapping {@code TownsteadBlueprintHeader} (y=4..26) or MCA's
 * own stats/tasks/buttons, and swaps {@code BlueprintScreen.rank} to the unmodified earned MCA rank during
 * {@code renderTasks} so office rank never skips real milestone objectives or causes repeated top-rank prompts.
 */
public final class McaBlueprintRankClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String[] SCREEN_CLASSES = {
            "forge.net.conczin.mca.client.gui.BlueprintScreen",
            "forge.net.mca.client.gui.BlueprintScreen",
            "net.conczin.mca.client.gui.BlueprintScreen",
            "net.mca.client.gui.BlueprintScreen"
    };
    private static final AtomicBoolean REFLECTION_WARNED = new AtomicBoolean();
    private static final ThreadLocal<Object> SAVED_RANK = new ThreadLocal<>();

    private static volatile BlueprintRankPacket current;
    private static volatile boolean fieldsResolved;
    private static volatile Field pageField;
    private static volatile Field villageField;
    private static volatile Field rankField;
    private static volatile Method villageGetIdMethod;
    private static volatile Object[] rankConstants;

    private McaBlueprintRankClient() {
    }

    public static void init() {
        NetworkHandler.setBlueprintRankReceiver(McaBlueprintRankClient::receive);
        MinecraftForge.EVENT_BUS.register(McaBlueprintRankClient.class);
        McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_DISPLAY,
                McaBlueprintDiagnostics.Status.AVAILABLE, "client listener registered");
    }

    public static void receive(BlueprintRankPacket packet) {
        Minecraft mc = Minecraft.getInstance();
        if (packet == null || mc.player == null) return;
        // Discard packets from another dimension (late arrival after portal/dimension travel).
        if (!mc.player.level().dimension().location().equals(packet.dimension())) return;
        current = packet;
    }

    @SubscribeEvent
    public static void loggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        current = null;
    }

    @SubscribeEvent
    public static void closing(ScreenEvent.Closing event) {
        if (isBlueprint(event.getScreen())) {
            SAVED_RANK.remove();
        }
    }

    @SubscribeEvent
    public static void renderPost(ScreenEvent.Render.Post event) {
        Screen screen = event.getScreen();
        if (!isBlueprint(screen)) return;
        BlueprintRankPacket packet = activeForScreen(screen).orElse(null);
        if (packet == null) return;
        String page = currentPage(screen);
        if (!"rank".equals(page) && !"rules".equals(page)) return;

        var earned = McaRankPolicy.McaRank.fromOrdinal(packet.earnedOrdinal()).orElse(McaRankPolicy.McaRank.PEASANT);
        var effective = McaRankPolicy.McaRank.fromOrdinal(packet.effectiveOrdinal()).orElse(earned);
        boolean recognized = packet.officeOrdinal() >= 0 && packet.officeOrdinal() > packet.earnedOrdinal() && !packet.withheldOutlaw() && !packet.withheldSanction();

        if (!recognized && !packet.withheldOutlaw() && !packet.withheldSanction()) return;

        GuiGraphics graphics = event.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        Component primaryLine;
        Component secondaryLine;

        if (packet.withheldOutlaw()) {
            primaryLine = Component.translatableWithFallback("mca.mcakingdoms.rank.withheld_outlaw",
                    "Office recognition paused · MCA Outlaw here").withStyle(ChatFormatting.RED);
            secondaryLine = Component.translatableWithFallback("mca.mcakingdoms.rank.earned_here",
                    "Earned here · %s", rankName(earned)).withStyle(ChatFormatting.GRAY);
        } else if (packet.withheldSanction()) {
            primaryLine = Component.translatableWithFallback("mca.mcakingdoms.rank.withheld_sanction",
                    "Office recognition withheld · local sanction").withStyle(ChatFormatting.GOLD);
            secondaryLine = Component.translatableWithFallback("mca.mcakingdoms.rank.earned_here",
                    "Earned here · %s", rankName(earned)).withStyle(ChatFormatting.GRAY);
        } else {
            Component kingdom = packet.kingdomNameKey().isBlank()
                    ? Component.literal(packet.settlementName())
                    : Component.translatable(packet.kingdomNameKey());
            primaryLine = Component.translatableWithFallback("mca.mcakingdoms.rank.recognized",
                    "%s of %s · recognized by office", rankName(effective), kingdom);
            secondaryLine = Component.translatableWithFallback("mca.mcakingdoms.rank.earned_here",
                    "Earned here · %s", rankName(earned)).withStyle(ChatFormatting.GRAY);
        }

        if ("rank".equals(page)) {
            // Render cleanly above MCA's rank stats (height/2 - 50) and well below TownsteadBlueprintHeader (y=4..26).
            int x = screen.width / 2 - 70;
            int y = screen.height / 2 - 73;
            if (y < 30) {
                x = screen.width / 2 + 24;
                y = Math.max(30, screen.height / 2 - 50);
            }
            graphics.drawString(mc.font, primaryLine, x, y, 0xFFE8C868, false);
            graphics.drawString(mc.font, secondaryLine, x, y + 10, 0xFFBBBBBB, false);
        } else {
            int x = screen.width / 2 - 70;
            int y = Math.max(30, screen.height / 2 - 64);
            graphics.drawString(mc.font, primaryLine, x, y, 0xFFE8C868, false);
        }
    }

    /**
     * Called right before MCA's {@code BlueprintScreen.renderTasks(GuiGraphics)}: temporarily swaps the screen's rank
     * field to the earned rank so the milestone task list shows the player's next earned objective, or returns
     * {@code true} to suppress the promotion task list when the player has genuinely earned MONARCH.
     */
    public static boolean beforeRenderTasks(Object screen) {
        if (!(screen instanceof Screen gui) || !isBlueprint(gui)) return false;
        BlueprintRankPacket packet = activeForScreen(gui).orElse(null);
        if (packet == null) return false;
        ensureFields(gui.getClass());
        if (rankField == null || rankConstants == null) return false;
        try {
            Object currentRankObj = rankField.get(gui);
            int earnedIdx = packet.earnedOrdinal();
            if (earnedIdx < 0 || earnedIdx >= rankConstants.length) return false;
            if (earnedIdx == McaRankPolicy.McaRank.MONARCH.ordinal()) {
                return true; // Already at top earned rank: suppress redundant promotion objective list.
            }
            Object earnedEnum = rankConstants[earnedIdx];
            if (currentRankObj != earnedEnum) {
                SAVED_RANK.set(currentRankObj);
                rankField.set(gui, earnedEnum);
            }
        } catch (Throwable failure) {
            warnReflection(failure);
        }
        return false;
    }

    /** Restores the screen's effective rank field immediately after {@code renderTasks}. */
    public static void afterRenderTasks(Object screen) {
        Object original = SAVED_RANK.get();
        if (original == null) return;
        SAVED_RANK.remove();
        if (rankField != null) {
            try {
                rankField.set(screen, original);
            } catch (Throwable failure) {
                warnReflection(failure);
            }
        }
    }

    private static Component rankName(McaRankPolicy.McaRank rank) {
        return Component.translatableWithFallback(rank.mcaTranslationKey(), rank.fallbackLabel());
    }

    private static Optional<BlueprintRankPacket> activeForScreen(Screen screen) {
        BlueprintRankPacket pkt = current;
        Minecraft mc = Minecraft.getInstance();
        if (pkt == null || mc.player == null) return Optional.empty();
        ResourceLocation dim = mc.player.level().dimension().location();
        if (!dim.equals(pkt.dimension())) return Optional.empty();
        Optional<Integer> screenVillageId = villageId(screen);
        if (screenVillageId.isPresent() && screenVillageId.get() != pkt.villageId()) return Optional.empty();
        return Optional.of(pkt);
    }

    private static boolean isBlueprint(Screen screen) {
        if (screen == null) return false;
        String name = screen.getClass().getName();
        for (String c : SCREEN_CLASSES) if (c.equals(name)) return true;
        return false;
    }

    private static String currentPage(Screen screen) {
        ensureFields(screen.getClass());
        if (pageField == null) return "";
        try {
            Object val = pageField.get(screen);
            return val instanceof String s ? s : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Optional<Integer> villageId(Screen screen) {
        ensureFields(screen.getClass());
        if (villageField == null) return Optional.empty();
        try {
            Object village = villageField.get(screen);
            if (village == null) return Optional.empty();
            if (villageGetIdMethod == null) villageGetIdMethod = village.getClass().getMethod("getId");
            Object id = villageGetIdMethod.invoke(village);
            return id instanceof Number n && n.intValue() >= 0 ? Optional.of(n.intValue()) : Optional.empty();
        } catch (Throwable ignored) {
            return Optional.empty();
        }
    }

    private static void ensureFields(Class<?> screenClass) {
        if (fieldsResolved) return;
        try {
            pageField = screenClass.getDeclaredField("page");
            pageField.setAccessible(true);
            villageField = screenClass.getDeclaredField("village");
            villageField.setAccessible(true);
            rankField = screenClass.getDeclaredField("rank");
            rankField.setAccessible(true);
            Class<?> rankType = rankField.getType();
            if (rankType.isEnum()) {
                rankConstants = rankType.getEnumConstants();
            }
            fieldsResolved = true;
        } catch (Throwable failure) {
            warnReflection(failure);
            fieldsResolved = true;
            McaBlueprintDiagnostics.report(McaBlueprintDiagnostics.Capability.RANK_DISPLAY,
                    McaBlueprintDiagnostics.Status.UNSUPPORTED, failure.toString());
        }
    }

    private static void warnReflection(Throwable failure) {
        if (REFLECTION_WARNED.compareAndSet(false, true)) {
            LOGGER.warn("[MCA: Kingdoms] MCA Blueprint rank display hook fell back: {}", failure.toString());
        }
    }
}
