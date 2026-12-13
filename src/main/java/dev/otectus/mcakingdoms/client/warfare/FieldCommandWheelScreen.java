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
import net.minecraft.world.phys.HitResult;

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

    private FieldCommandNetwork.OpenWheelPacket snapshot;
    private int formationIndex = 0;
    private boolean listMode = false;
    private boolean reducedMotion = false;
    private BlockPos previewTarget = BlockPos.ZERO;
    private float previewYaw = 0.0F;

    public FieldCommandWheelScreen(FieldCommandNetwork.OpenWheelPacket snapshot) {
        super(Component.translatableWithFallback("screen.mcakingdoms.field_command.title", "Field Command"));
        this.snapshot = snapshot;
    }

    public static void openFromPacket(FieldCommandNetwork.OpenWheelPacket pkt) {
        Minecraft.getInstance().setScreen(new FieldCommandWheelScreen(pkt));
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

        // Top accessible mode toggle, formation selector, and quiet-HUD toggle
        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback(
                        listMode ? "screen.mcakingdoms.field_command.mode.wheel" : "screen.mcakingdoms.field_command.mode.list",
                        listMode ? "Wheel View" : "List View"),
                b -> { listMode = !listMode; init(); })
                .bounds(Math.max(8, cx - 150), 14, 96, 20).build());

        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback("screen.mcakingdoms.field_command.formation", "Form: %s",
                        FORMATIONS.get(formationIndex).name()),
                b -> { formationIndex = (formationIndex + 1) % FORMATIONS.size(); init(); })
                .bounds(cx - 48, 14, 110, 20).build());

        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback("screen.mcakingdoms.field_command.hud_toggle",
                        FieldHudOverlay.isQuietMode() ? "HUD: Quiet" : "HUD: Normal"),
                b -> { FieldHudOverlay.setQuietMode(!FieldHudOverlay.isQuietMode()); init(); })
                .bounds(Math.min(width - 98, cx + 68), 14, 90, 20).build());

        if (listMode || width < 320 || height < 240) {
            int startY = 48;
            int btnW = Math.min(200, Math.max(120, width - 32));
            for (int i = 0; i < WHEEL_ORDERS.size(); i++) {
                FieldOrderModel.OrderKind kind = WHEEL_ORDERS.get(i);
                int y = startY + i * 22;
                if (y + 20 > height - 28) break;
                addRenderableWidget(BookButton.builder(orderLabel(kind), b -> submitOrder(kind))
                        .bounds(cx - btnW / 2, y, btnW, 20).build());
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

        addRenderableWidget(BookButton.builder(
                CommonComponents.GUI_DONE,
                b -> onClose())
                .bounds(Math.max(4, cx - 96), Math.max(4, height - 26), 88, 20).build());
        addRenderableWidget(BookButton.builder(
                Component.translatableWithFallback("screen.mcakingdoms.field_command.war_room", "War Room"),
                b -> {
                    if (minecraft != null) minecraft.setScreen(new WarRoomV2Screen(this, null, ""));
                })
                .bounds(Math.min(Math.max(4, width - 100), cx + 8), Math.max(4, height - 26), 96, 20).build());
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
    public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick) {
        renderBackground(gfx);
        super.render(gfx, mouseX, mouseY, partialTick);
        int cx = width / 2;
        String companyInfo = snapshot == null || snapshot.companies().isEmpty()
                ? Component.translatableWithFallback("screen.mcakingdoms.field_command.no_company",
                        "No company selected — enlist or muster first.").getString()
                : snapshot.companies().get(0).name() + " · " + snapshot.companies().size() + " company(ies)";
        gfx.drawCenteredString(font, companyInfo, cx, 37, 0xF5E7C1);
        String previewLine = Component.translatableWithFallback("screen.mcakingdoms.field_command.preview",
                "Target (%s, %s, %s) · %s", previewTarget.getX(), previewTarget.getY(), previewTarget.getZ(),
                FORMATIONS.get(formationIndex).name()).getString();
        gfx.drawCenteredString(font, previewLine, cx, height - 40, 0xC8D8B0);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
