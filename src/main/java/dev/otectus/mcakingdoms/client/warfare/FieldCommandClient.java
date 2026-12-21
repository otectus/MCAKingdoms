package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Registers the rebindable Field Command keybinding and HUD overlay on the MOD client bus.
 */
@EventBusSubscriber(modid = McaKingdomsApi.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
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
    public static void overlays(RegisterGuiLayersEvent event) {
        event.registerAboveAll(
                ResourceLocation.fromNamespaceAndPath(McaKingdomsApi.MOD_ID, "warfare_field_hud"),
                FieldHudOverlay::render);
    }

    public static void init() {
        FieldCommandNetwork.setClientReceivers(
                FieldCommandClient::openWheel,
                FieldHudOverlay::receive);
        FieldCommandNetwork.setMapReceiver(WarRoomV2Screen::onMapSnapshot);
        FieldCommandNetwork.setV2Receiver(WarRoomV2Screen::onV2Snapshot);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) -> pendingWheelParent = null);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.client.event.ScreenEvent.Closing e) -> {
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
