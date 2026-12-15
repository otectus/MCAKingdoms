package dev.otectus.mcakingdoms.client.warfare;

import dev.otectus.mcakingdoms.client.book.BookButton;
import dev.otectus.mcakingdoms.warfare.FieldCommandNetwork;
import dev.otectus.mcakingdoms.warfare.domain.FieldOrderModel;
import dev.otectus.mcakingdoms.warfare.domain.ForceModel;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.HitResult;
import org.lwjgl.glfw.GLFW;

import java.util.List;
import java.util.UUID;

/**
 * Accessible Field Command wheel and full keyboard list screen (§9).
 * Uses server-issued short-lived selection handles and preview coordinates before confirming orders.
 */
public final class FieldCommandWheelScreen extends Screen {
    private static final List<ForceModel.Formation> FORMATIONS = List.of(
            ForceModel.Formation.LINE,
            ForceModel.Formation.COLUMN,
            ForceModel.Formation.LOOSE_SPACING,
            ForceModel.Formation.COMPACT_GUARD,
            ForceModel.Formation.RING);

    private static final List<FieldOrderModel.OrderKind> WHEEL_ORDERS = List.of(
            FieldOrderModel.OrderKind.MOVE,
            FieldOrderModel.OrderKind.HOLD,
            FieldOrderModel.OrderKind.FOLLOW,
            FieldOrderModel.OrderKind.GUARD_SITE,
            FieldOrderModel.OrderKind.DEFEND,
            FieldOrderModel.OrderKind.ESCORT,
            FieldOrderModel.OrderKind.WITHDRAW,
            FieldOrderModel.OrderKind.RETURN_STANDING);

    private final Screen parent;
    private FieldCommandNetwork.OpenWheelPacket snapshot;
    private int formationIndex = 0;
    private boolean listMode = false;
    private int listScroll = 0;
    private int visibleListRows = 9;
    private BlockPos previewTarget = BlockPos.ZERO;
    private float previewYaw = 0.0F;

    public FieldCommandWheelScreen(FieldCommandNetwork.OpenWheelPacket snapshot) {
        this(null, snapshot);
    }

    public FieldCommandWheelScreen(Screen parent, FieldCommandNetwork.OpenWheelPacket snapshot) {
        super(Component.translatableWithFallback("screen.mcakingdoms.field_command.title", "Field Command"));
        this.parent = parent;
        this.snapshot = snapshot;
    }

    public static void openFromPacket(FieldCommandNetwork.OpenWheelPacket pkt) {
        openFromPacket(pkt, null);
    }

    public static void openFromPacket(FieldCommandNetwork.OpenWheelPacket pkt, Screen parent) {
        Minecraft.getInstance().setScreen(new FieldCommandWheelScreen(parent, pkt));
    }

    @Override
    protected void init() {
        super.init();
        clearWidgets();
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            previewYaw = mc.player.getYRot();
            if (mc.hitResult != null && mc.hitResult.getType() == HitResult.Type.BLOCK) {
                var pos = ((net.minecraft.world.phys.BlockHitResult) mc.hitResult).getBlockPos();
                previewTarget = pos.above();
            } else {
                previewTarget = mc.player.blockPosition();
            }
        }

        int cx = width / 2;
        int cy = height / 2;

        // Top accessible mode toggle, formation selector, and quiet-HUD toggle sized proportionally within width
        int topBarW = Math.min(Math.max(168, width - 16), 330);
        int topLeft = cx - topBarW / 2;
        int topW = (topBarW - 8) / 3;
        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback(
                        listMode ? "screen.mcakingdoms.field_command.mode.wheel" : "screen.mcakingdoms.field_command.mode.list",
                        listMode ? "Wheel View" : "List View"),
                b -> { listMode = !listMode; listScroll = 0; init(); })
                .bounds(topLeft, 14, topW, 20).build());

        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback("screen.mcakingdoms.field_command.formation", "Form: %s",
                        FieldHudOverlay.formatFormation(FORMATIONS.get(formationIndex).name())),
                b -> { formationIndex = (formationIndex + 1) % FORMATIONS.size(); init(); })
                .bounds(topLeft + topW + 4, 14, topW, 20).build());

        boolean quiet = FieldHudOverlay.isQuietMode();
        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback(
                        quiet ? "screen.mcakingdoms.field_command.hud_quiet" : "screen.mcakingdoms.field_command.hud_normal",
                        quiet ? "HUD: Quiet" : "HUD: Normal"),
                b -> { FieldHudOverlay.setQuietMode(!FieldHudOverlay.isQuietMode()); init(); })
                .bounds(topLeft + 2 * (topW + 4), 14, topBarW - 2 * (topW + 4), 20).build());

        if (compactList()) {
            int listTop = 52;
            int listBottom = Math.max(listTop + 22, height - 48);
            visibleListRows = Math.max(1, (listBottom - listTop) / 22);
            int totalEntries = WHEEL_ORDERS.size() + 1;
            int maxScroll = Math.max(0, totalEntries - visibleListRows);
            listScroll = Mth.clamp(listScroll, 0, maxScroll);
            int btnW = Math.min(200, Math.max(100, width - (maxScroll > 0 ? 58 : 32)));
            int rowLeft = cx - btnW / 2 - (maxScroll > 0 ? 10 : 0);
            for (int slot = 0; slot < visibleListRows && listScroll + slot < totalEntries; slot++) {
                int entryIdx = listScroll + slot;
                int y = listTop + slot * 22;
                if (entryIdx < WHEEL_ORDERS.size()) {
                    FieldOrderModel.OrderKind kind = WHEEL_ORDERS.get(entryIdx);
                    Component label = Component.literal((entryIdx + 1) + ". ").append(orderLabel(kind));
                    addRenderableWidget(BookButton.builder(label, b -> submitOrder(kind))
                            .bounds(rowLeft, y, btnW, 20).build());
                } else {
                    addRenderableWidget(BookButton.builder(
                            Component.translatableWithFallback("screen.mcakingdoms.field_command.cancel_all", "Cancel"),
                            b -> cancelOrder())
                            .bounds(rowLeft, y, btnW, 20).build());
                }
            }
            if (maxScroll > 0) {
                int sx = Math.min(width - 24, rowLeft + btnW + 4);
                var up = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_up"),
                        b -> { listScroll = Math.max(0, listScroll - 1); init(); })
                        .bounds(sx, listTop, 20, 20).build());
                up.active = listScroll > 0;
                var down = addRenderableWidget(BookButton.builder(Component.translatable("gui.mcakingdoms.scroll_down"),
                        b -> { listScroll = Math.min(maxScroll, listScroll + 1); init(); })
                        .bounds(sx, Math.max(listTop + 22, listTop + visibleListRows * 22 - 20), 20, 20).build());
                down.active = listScroll < maxScroll;
            }
        } else {
            int rx = Math.min(110, width / 4);
            int ry = Math.min(72, height / 4);
            for (int i = 0; i < WHEEL_ORDERS.size(); i++) {
                FieldOrderModel.OrderKind kind = WHEEL_ORDERS.get(i);
                double angle = -Math.PI / 2.0 + (2.0 * Math.PI * i) / WHEEL_ORDERS.size();
                int bx = (int) Math.round(cx + Math.cos(angle) * rx) - 46;
                int by = (int) Math.round(cy + Math.sin(angle) * ry) - 10;
                addRenderableWidget(BookButton.builder(orderLabel(kind), b -> submitOrder(kind))
                        .bounds(bx, by, 92, 20).build());
            }
            addRenderableWidget(BookButton.builder(
                    Component.translatableWithFallback("screen.mcakingdoms.field_command.cancel_all", "Cancel"),
                    b -> cancelOrder())
                    .bounds(cx - 40, cy - 10, 80, 20).build());
        }

        int barW = Math.min(width - 16, 204);
        int pairW = Math.max(60, (barW - 8) / 2);
        int fy = Math.max(4, height - 26);
        addRenderableWidget(BookButton.builder(
                CommonComponents.GUI_DONE,
                b -> onClose())
                .bounds(cx - pairW - 4, fy, pairW, 20).build());
        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback("screen.mcakingdoms.field_command.war_room", "War Room"),
                b -> {
                    if (minecraft != null) minecraft.setScreen(new WarRoomV2Screen(this, null, ""));
                })
                .bounds(cx + 4, fy, pairW, 20).build());
    }

    private boolean compactList() {
        return listMode || width < 320 || height < 240;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double delta) {
        if (compactList() && delta != 0) {
            int totalEntries = WHEEL_ORDERS.size() + 1;
            int maxScroll = Math.max(0, totalEntries - visibleListRows);
            if (maxScroll > 0) {
                listScroll = Mth.clamp(listScroll + (delta > 0 ? -1 : 1), 0, maxScroll);
                init();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, delta);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (FieldCommandClient.FIELD_COMMAND_KEY.matches(keyCode, scanCode)) {
            onClose();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_LEFT && (Screen.hasAltDown() || (modifiers & GLFW.GLFW_MOD_ALT) != 0)) {
            onClose();
            return true;
        }
        if (compactList() && (keyCode == GLFW.GLFW_KEY_PAGE_UP || keyCode == GLFW.GLFW_KEY_PAGE_DOWN)) {
            int totalEntries = WHEEL_ORDERS.size() + 1;
            int maxScroll = Math.max(0, totalEntries - visibleListRows);
            if (maxScroll > 0) {
                int step = Math.max(1, visibleListRows);
                listScroll = Mth.clamp(listScroll + (keyCode == GLFW.GLFW_KEY_PAGE_DOWN ? step : -step), 0, maxScroll);
                init();
                return true;
            }
        }
        int numIdx = -1;
        if (keyCode >= GLFW.GLFW_KEY_1 && keyCode <= GLFW.GLFW_KEY_8) numIdx = keyCode - GLFW.GLFW_KEY_1;
        else if (keyCode >= GLFW.GLFW_KEY_KP_1 && keyCode <= GLFW.GLFW_KEY_KP_8) numIdx = keyCode - GLFW.GLFW_KEY_KP_1;
        if (numIdx >= 0 && numIdx < WHEEL_ORDERS.size()) {
            submitOrder(WHEEL_ORDERS.get(numIdx));
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_0 || keyCode == GLFW.GLFW_KEY_KP_0 || keyCode == GLFW.GLFW_KEY_DELETE) {
            cancelOrder();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private Component orderLabel(FieldOrderModel.OrderKind kind) {
        return Component.translatableWithFallback("warfare.mcakingdoms.order.kind." + kind.name().toLowerCase(),
                kind.name().replace('_', ' '));
    }

    private void submitOrder(FieldOrderModel.OrderKind kind) {
        UUID handleId = snapshot != null && snapshot.handleId() != null ? snapshot.handleId() : new UUID(0L, 0L);
        FieldOrderModel.OrderMode mode = kind == FieldOrderModel.OrderKind.RETURN_STANDING
                ? FieldOrderModel.OrderMode.RETURN_STANDING : FieldOrderModel.OrderMode.REPLACE;
        FieldCommandNetwork.sendToServer(new FieldCommandNetwork.SubmitOrderPacket(
                UUID.randomUUID(), handleId, kind.name(), mode.name(),
                FORMATIONS.get(formationIndex).name(),
                previewTarget.getX(), previewTarget.getY(), previewTarget.getZ(), previewYaw));
        onClose();
    }

    private void cancelOrder() {
        UUID handleId = snapshot != null && snapshot.handleId() != null ? snapshot.handleId() : new UUID(0L, 0L);
        FieldCommandNetwork.sendToServer(new FieldCommandNetwork.SubmitOrderPacket(
                UUID.randomUUID(), handleId,
                FieldOrderModel.OrderKind.HOLD.name(),
                FieldOrderModel.OrderMode.CANCEL.name(),
                FORMATIONS.get(formationIndex).name(),
                previewTarget.getX(), previewTarget.getY(), previewTarget.getZ(), previewYaw));
        onClose();
    }

    @Override
    public void renderBackground(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        renderTransparentBackground(gfx);
        int cx = width / 2;
        int cy = height / 2;

        int barW = Math.min(width - 12, 320);
        int barX = cx - barW / 2;
        drawWalnutPlaque(gfx, barX, 10, barW, 39);
        drawWalnutPlaque(gfx, barX, Math.max(46, height - 45), barW, 41);
        if (!listMode && width >= 320 && height >= 240) {
            drawWalnutPlaque(gfx, cx - 44, cy - 14, 88, 28);
        }

        super.render(gfx, mouseX, mouseY, partialTick);
        String companyInfo = snapshot == null || snapshot.companies().isEmpty()
                ? Component.translatableWithFallback("screen.mcakingdoms.field_command.no_company",
                        "No company selected — enlist or muster first.").getString()
                : Component.translatableWithFallback("screen.mcakingdoms.field_command.companies", "%s (%s)",
                        snapshot.companies().get(0).name(), snapshot.companies().size()).getString();
        gfx.drawCenteredString(font, companyInfo, cx, 37, 0xFFE3DFD4);
        String previewLine = Component.translatableWithFallback("screen.mcakingdoms.field_command.preview",
                "Target (%s, %s, %s) · %s", previewTarget.getX(), previewTarget.getY(), previewTarget.getZ(),
                FieldHudOverlay.formatFormation(FORMATIONS.get(formationIndex).name()).getString()).getString();
        gfx.drawCenteredString(font, previewLine, cx, height - 40, 0xFFBDBAB1);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(parent);
        }
    }

    private static void drawWalnutPlaque(GuiGraphics gfx, int x, int y, int w, int h) {
        gfx.fill(x, y, x + w, y + h, 0xF2242629);
        gfx.renderOutline(x, y, w, h, 0xFF111315);
        gfx.renderOutline(x + 1, y + 1, Math.max(1, w - 2), Math.max(1, h - 2), 0xFF55595C);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
