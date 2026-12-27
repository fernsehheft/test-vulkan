package io.github.fernsehheft.pyroclast.core.shaderpack;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

/**
 * Tells which sections of terrain reach the shadow map. The answer covers a little more than the map, so that it stays
 * right while the sun and the player move a bit, and the sections need not be looked through in every frame.
 */
public final class ShadowReach {
    /** Half the diagonal of a section. */
    private static final float SECTION = 13.9f;
    /** How far the player moves before the sections are chosen again. */
    private static final float MOVE = 4;
    /** The change of a direction that moves what is far away by about two blocks. */
    private static final float TURN = 0.005f;
    /** Covers both, and the steps in which packs move the map. */
    private static final float SLACK = 12;

    private final Matrix4f toMap = new Matrix4f();
    private final Matrix4f next = new Matrix4f();
    private final Vector4f point = new Vector4f();
    private Object sections;
    private int version;
    private float distance;
    private double x, y, z;

    /**
     * Whether the sections have to be chosen again, which is then done with {@link #contains}.
     *
     * @param sections the array with all sections
     * @param version  a number that changes with the meshes
     */
    public boolean update(Object sections, int version, Matrix4fc projection, Matrix4fc modelView, float distance, double x, double y, double z) {
        next.set(projection).mul(modelView);
        if (sections == this.sections && version == this.version && distance == this.distance && Math.abs(x - this.x) < MOVE && Math.abs(y - this.y) < MOVE
                && Math.abs(z - this.z) < MOVE && isClose()) return false;
        toMap.set(next);
        this.sections = sections;
        this.version = version;
        this.distance = distance;
        this.x = x;
        this.y = y;
        this.z = z;
        return true;
    }

    /** Lets the next {@link #update} choose again. */
    public void reset() {
        sections = null;
    }

    private boolean isClose() {
        float limit = TURN / distance;
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 2; row++) if (Math.abs(next.get(column, row) - toMap.get(column, row)) > limit) return false;
        }
        return true;
    }

    /** Whether a section with this origin may throw a shadow into the map. */
    public boolean contains(int originX, int originY, int originZ) {
        float reach = 1 + (SECTION + SLACK) / distance;
        toMap.transform(point.set((float) (originX + 8 - x), (float) (originY + 8 - y), (float) (originZ + 8 - z), 1));
        return Math.abs(point.x) <= reach && Math.abs(point.y) <= reach;
    }
}
