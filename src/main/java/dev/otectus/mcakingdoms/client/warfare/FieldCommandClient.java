package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.api.McaKingdomsApi;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;

/**
 * Registers the rebindable Field Command keybinding and HUD overlay on the MOD client bus.
 */
@Mod.EventBusSubscriber(modid = McaKingdomsApi.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class FieldCommandClient {
    public static final KeyMapping FIELD_COMMAND_KEY = new KeyMapping(
            "key.mcakingdoms.field_command", GLFW.GLFW_KEY_V, "key.categories.mcakingdoms");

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
                FieldCommandWheelScreen::openFromPacket,
                FieldHudOverlay::receive);
        FieldCommandNetwork.setMapReceiver(WarRoomV2Screen::onMapSnapshot);
    }

    public static void tickKeys() {
        while (FIELD_COMMAND_KEY.consumeClick()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.player != null && mc.screen == null) {
                mc.setScreen(new FieldCommandWheelScreen(
                        new FieldCommandNetwork.OpenWheelPacket(new UUID(0L, 0L), List.of(), 1L, 0L)));
            }
        }
    }
}
