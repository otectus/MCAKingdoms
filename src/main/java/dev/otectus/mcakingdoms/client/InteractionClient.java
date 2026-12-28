package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.interaction.InteractionNetwork;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid="mcakingdoms",value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class InteractionClient {
    /** The Kingdom Tasks key, K by default, in its own MCA: Kingdoms section of Controls (bindings are saved by name, not category). */
    private static final KeyMapping OPEN=new KeyMapping("key.mcakingdoms.actions",GLFW.GLFW_KEY_K,"key.categories.mcakingdoms");
    @SubscribeEvent public static void keys(RegisterKeyMappingsEvent event){event.register(OPEN);}
    public static void init(){
        InteractionNetwork.receive(KingdomActionsScreen::receive);
        InteractionNetwork.onOpenTask(p -> {
            if ("__war_room__".equals(p.task())) {
                java.util.UUID sid = null;
                if (p.prefill() != null && !p.prefill().isBlank()) {
                    try { sid = java.util.UUID.fromString(p.prefill().strip()); } catch (IllegalArgumentException ignored) { }
                }
                Minecraft.getInstance().setScreen(new dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen(
                        Minecraft.getInstance().screen, sid, p.search() == null ? "" : p.search()));
                return;
            }
            open(Minecraft.getInstance().screen, p.task(), p.search(), p.prefill());
        });
    }
    public static void open(Screen parent,String task,String search){open(parent,task,search,"");}
    /** Opens a task with context from the calling screen; {@code prefill} is a JSON object of field key to value (for example the shown settlement). */
    public static void open(Screen parent,String task,String search,String prefill){Minecraft.getInstance().setScreen(new KingdomActionsScreen(parent,task,search,prefill));}
    public static String prefill(String key,Object value){if(value==null)return "";var json=new com.google.gson.JsonObject();json.addProperty(key,String.valueOf(value));return json.toString();}
    static Component hubKeyHint() {
        return OPEN.isUnbound()
                ? Component.translatable("overlay.mcakingdoms.hub_unbound")
                : Component.translatable("overlay.mcakingdoms.hub_cue", OPEN.getTranslatedKeyMessage());
    }

    static void tickKeys(){while(OPEN.consumeClick())if(Minecraft.getInstance().player!=null&&Minecraft.getInstance().screen==null&&!KingdomsPresentationHooks.tryInterceptOpenHub())open(null,"","");}
    private InteractionClient(){}
}
