package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/**
 * Registers the rebindable Field Command keybinding and HUD overlay on the MOD client bus.
 */
@Mod.EventBusSubscriber(modid = McaKingdomsApi.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class FieldCommandClient {
    public static final KeyMapping FIELD_COMMAND_KEY = new KeyMapping(
            "key.mcakingdoms.field_command", GLFW.GLFW_KEY_V, "key.categories.mcakingdoms");
    private static Screen pendingWheelParent;

    private FieldCommandClient() {
    }

    @SubscribeEvent
    public static void keys(RegisterKeyMappingsEvent event) {
        event.register(FIELD_COMMAND_KEY);
    }

    @SubscribeEvent
    public static void overlays(RegisterGuiOverlaysEvent event) {
        event.registerAboveAll("warfare_field_hud", FieldHudOverlay::render);
    }

    public static void init() {
        FieldCommandNetwork.setClientReceivers(
                FieldCommandClient::openWheel,
                FieldHudOverlay::receive);
        FieldCommandNetwork.setMapReceiver(WarRoomV2Screen::onMapSnapshot);
        FieldCommandNetwork.setV2Receiver(WarRoomV2Screen::onV2Snapshot);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> pendingWheelParent = null);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(
                (net.minecraftforge.client.event.ScreenEvent.Closing e) -> {
                    if (e.getScreen() == pendingWheelParent) pendingWheelParent = null;
                });
    }

    public static void requestOpenWheelFrom(Screen parent) {
        pendingWheelParent = parent;
        FieldCommandNetwork.requestOpenWheel();
    }

    private static void openWheel(FieldCommandNetwork.OpenWheelPacket pkt) {
        Screen parent = pendingWheelParent;
        pendingWheelParent = null;
        FieldCommandWheelScreen.openFromPacket(pkt, parent);
    }

    public static void tickKeys() {
        while (FIELD_COMMAND_KEY.consumeClick()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.screen == null) {
                pendingWheelParent = null;
                FieldCommandNetwork.requestOpenWheel();
            }
        }
    }
}
