package dev.arena.stasis;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Block layout of one ender-pearl stasis chamber, relative to its base block
 * (the air block directly above the surface block at the chosen column).
 * <pre>
 *  side view (looking west, +z is to the right / front)
 *   dy3  G T G             T = open waterlogged trapdoor (holds the pearl)
 *   dy2  G ~ G . .         ~ = upward bubble column, pearl floats here
 *   dy1  G ~ C B .         C = crying obsidian, B = button on its front face
 *   dy0  G S G . A         S = soul sand, A = arrival spot (feet), . = kept clear
 *   -1   O O O O O         O = obsidian foundation
 * </pre>
 */
public final class ChamberLayout {
    public enum Part { FOUNDATION, WALL, BUTTON_SUPPORT, SOUL_SAND, BUBBLE_COLUMN, TRAPDOOR, BUTTON, CLEAR }

    public record Placement(int dx, int dy, int dz, Part part) {}

    public static final int HEIGHT = 4;
    /** Feet position of a player arriving through the chamber (in front of the button). */
    public static final int ARRIVAL_DX = 0, ARRIVAL_DY = 0, ARRIVAL_DZ = 3;
    public static final int BUTTON_DX = 0, BUTTON_DY = 1, BUTTON_DZ = 2;
    public static final int TRAPDOOR_DY = 3;
    /** Height (relative to base) at which the floating pearl is displayed. */
    public static final double PEARL_DY = 2.45;

    private static final List<Placement> PLACEMENTS;

    static {
        List<Placement> list = new ArrayList<>();
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                list.add(new Placement(dx, -1, dz, Part.FOUNDATION));
        list.add(new Placement(0, -1, 2, Part.FOUNDATION));
        list.add(new Placement(0, -1, 3, Part.FOUNDATION));
        for (int dy = 0; dy < HEIGHT; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    boolean support = dx == 0 && dz == 1 && dy == BUTTON_DY;
                    list.add(new Placement(dx, dy, dz, support ? Part.BUTTON_SUPPORT : Part.WALL));
                }
            }
        }
        list.add(new Placement(0, 0, 0, Part.SOUL_SAND));
        list.add(new Placement(0, 1, 0, Part.BUBBLE_COLUMN));
        list.add(new Placement(0, 2, 0, Part.BUBBLE_COLUMN));
        list.add(new Placement(0, TRAPDOOR_DY, 0, Part.TRAPDOOR));
        list.add(new Placement(0, 0, 2, Part.CLEAR));
        list.add(new Placement(0, 2, 2, Part.CLEAR));
        list.add(new Placement(ARRIVAL_DX, ARRIVAL_DY, ARRIVAL_DZ, Part.CLEAR));
        list.add(new Placement(ARRIVAL_DX, ARRIVAL_DY + 1, ARRIVAL_DZ, Part.CLEAR));
        list.add(new Placement(ARRIVAL_DX, ARRIVAL_DY + 2, ARRIVAL_DZ, Part.CLEAR));
        list.add(new Placement(BUTTON_DX, BUTTON_DY, BUTTON_DZ, Part.BUTTON));
        PLACEMENTS = Collections.unmodifiableList(list);
    }

    private ChamberLayout() {}

    public static List<Placement> placements() { return PLACEMENTS; }
}
