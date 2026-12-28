package dev.otectus.mcakingdoms.client;

import dev.otectus.mcakingdoms.client.warfare.WarRoomV2Screen;
import dev.otectus.mcakingdoms.knowledge.SettlementKnowledge;
import dev.otectus.mcakingdoms.network.LedgerPagePacket;
import dev.otectus.mcakingdoms.network.NetworkHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Optional client-side cooperative presentation bridge (0.7.1+) for companion UI coordinators
 * such as MCA: Unified. Works identically in Full (Living Realms) and Standalone editions.
 */
public final class KingdomsPresentationHooks {
    private static volatile BooleanSupplier suppressPinnedHud;
    private static volatile BooleanSupplier openHubInterceptor;
    private static volatile BiConsumer<String, String> noticeForwarder;
    private static volatile String lastSettlementName = "";
    private static volatile String lastKingdomName = "";
    private static volatile LedgerPagePacket lastLedgerPage;

    private KingdomsPresentationHooks() {}

    public static void setSuppressPinnedHud(BooleanSupplier supplier) {
        suppressPinnedHud = supplier;
    }

    public static boolean isPinnedHudSuppressed() {
        BooleanSupplier s = suppressPinnedHud;
        return s != null && s.getAsBoolean();
    }

    public static void setOpenHubInterceptor(BooleanSupplier interceptor) {
        openHubInterceptor = interceptor;
    }

    public static boolean tryInterceptOpenHub() {
        BooleanSupplier i = openHubInterceptor;
        return i != null && i.getAsBoolean();
    }

    public static void setNoticeForwarder(BiConsumer<String, String> forwarder) {
        noticeForwarder = forwarder;
    }

    public static boolean tryForwardNotice(String title, String body) {
        BiConsumer<String, String> f = noticeForwarder;
        if (f != null) {
            f.accept(title == null ? "" : title, body == null ? "" : body);
            return true;
        }
        return false;
    }

    static void updateCurrentLocation(String settlementName, String kingdomName) {
        lastSettlementName = settlementName == null ? "" : settlementName;
        lastKingdomName = kingdomName == null ? "" : kingdomName;
    }

    static void updateLedgerPage(LedgerPagePacket page) {
        lastLedgerPage = page;
    }

    static void clearSessionState() {
        lastSettlementName = "";
        lastKingdomName = "";
        lastLedgerPage = null;
    }

    public static String currentSettlementName() {
        return lastSettlementName;
    }

    public static String currentKingdomName() {
        return lastKingdomName;
    }

    public static LedgerPagePacket lastLedgerPage() {
        return lastLedgerPage;
    }

    public static void requestLedgerRefresh() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.getConnection() != null) {
            NetworkHandler.requestLedgerPage(Optional.empty(), 0, 0L, "", SettlementKnowledge.Sort.NAME);
        }
    }

    public static void openKingdomHub(Screen parent) {
        InteractionClient.open(parent, "", "");
    }

    public static void openHomelandsMap(Screen parent) {
        Minecraft.getInstance().setScreen(new HomelandsMapScreen(parent));
    }

    public static void openWarRoom(Screen parent) {
        Minecraft.getInstance().setScreen(new WarRoomV2Screen(parent, null, ""));
    }
}
