package dev.otectus.mcakingdoms.warfare.domain;

import java.util.ArrayList;
import java.util.List;

/**
 * Computes deterministic, non-reshuffling formation coordinates across all 5 tactical formations
 * plus automatic single-file compression for narrow terrain/doors (§9).
 */
public final class FormationEngine {
    private FormationEngine() {
    }

    public record FormationSlot(int slotIndex, double dx, double dz, boolean leaderSlot) {
    }

    public static ForceModel.Formation normalize(ForceModel.Formation formation) {
        if (formation == null) return ForceModel.Formation.LINE;
        return switch (formation) {
            case SKIRMISH -> ForceModel.Formation.LOOSE_SPACING;
            case SHIELD_WALL -> ForceModel.Formation.COMPACT_GUARD;
            default -> formation;
        };
    }

    public static List<FormationSlot> computeSlots(
            ForceModel.Formation requestedFormation,
            int count,
            double yawDegrees,
            double spacing,
            boolean narrowPass) {
        if (count <= 0) return List.of();
        ForceModel.Formation formation = narrowPass ? ForceModel.Formation.COLUMN : normalize(requestedFormation);
        double step = Math.max(1.0, Math.min(4.0, spacing));
        double rad = Math.toRadians(yawDegrees);
        double forwardX = -Math.sin(rad);
        double forwardZ = Math.cos(rad);
        double rightX = -forwardZ;
        double rightZ = forwardX;

        List<FormationSlot> slots = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double localRight = 0.0;
            double localForward = 0.0;
            boolean leader = (i == 0);

            switch (formation) {
                case COLUMN -> {
                    if (narrowPass) {
                        localRight = 0.0;
                        localForward = -i * step;
                    } else {
                        int col = i % 2;
                        int row = i / 2;
                        localRight = (col == 0 ? -0.5 : 0.5) * step;
                        localForward = -row * step;
                    }
                }
                case LINE, COMPACT_GUARD -> {
                    double unit = formation == ForceModel.Formation.COMPACT_GUARD ? Math.max(0.95, step * 0.72) : step;
                    int cols = Math.min(8, Math.max(2, (int) Math.ceil(Math.sqrt(count * 2.0))));
                    int row = i / cols;
                    int col = i % cols;
                    localRight = (col - (cols - 1) / 2.0) * unit;
                    localForward = -row * (unit * 1.1);
                }
                case LOOSE_SPACING -> {
                    double wide = step * 1.8;
                    int cols = Math.min(6, Math.max(2, count / 2 + 1));
                    int row = i / cols;
                    int col = i % cols;
                    localRight = (col - (cols - 1) / 2.0) * wide + (row % 2 == 1 ? wide * 0.45 : 0.0);
                    localForward = -row * (wide * 0.9);
                }
                case RING -> {
                    if (i == 0) {
                        localRight = 0.0;
                        localForward = 0.0;
                    } else {
                        int perimeter = count - 1;
                        double angle = (2.0 * Math.PI * (i - 1)) / Math.max(1, perimeter);
                        double radius = Math.max(2.0, (perimeter * step) / (2.0 * Math.PI));
                        localRight = Math.cos(angle) * radius;
                        localForward = Math.sin(angle) * radius;
                    }
                }
                case WEDGE -> {
                    if (i == 0) {
                        localRight = 0.0;
                        localForward = 0.0;
                    } else {
                        int row = (i + 1) / 2;
                        boolean left = (i % 2 == 1);
                        localRight = (left ? -1.0 : 1.0) * row * (step * 0.95);
                        localForward = -row * step;
                    }
                }
                default -> {
                    localRight = (i - (count - 1) / 2.0) * step;
                    localForward = 0.0;
                }
            }

            double worldDx = rightX * localRight + forwardX * localForward;
            double worldDz = rightZ * localRight + forwardZ * localForward;
            slots.add(new FormationSlot(i, worldDx, worldDz, leader));
        }
        return List.copyOf(slots);
    }
}
