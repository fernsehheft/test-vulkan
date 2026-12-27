package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.junit.jupiter.api.Assertions.*;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

class ShadowReachTest {
    private static final float DISTANCE = 128;

    private static Matrix4f projection() {
        return new Matrix4f().ortho(-DISTANCE, DISTANCE, -DISTANCE, DISTANCE, -256, 256);
    }

    private static Matrix4f view(double angle) {
        return new Matrix4f().rotateX((float) Math.PI / 2).rotateZ((float) angle).rotateX(-0.6f);
    }

    @Test
    void keepsTheChoiceForSmallChangesOnly() {
        ShadowReach reach = new ShadowReach();
        Object sections = new Object();
        assertTrue(reach.update(sections, 1, projection(), view(0.5), DISTANCE, 0, 70, 0));
        assertFalse(reach.update(sections, 1, projection(), view(0.5), DISTANCE, 3, 71, -3));
        assertFalse(reach.update(sections, 1, projection(), view(0.503), DISTANCE, 0, 70, 0));
        assertTrue(reach.update(sections, 1, projection(), view(0.52), DISTANCE, 0, 70, 0));
        assertTrue(reach.update(sections, 1, projection(), view(0.52), DISTANCE, 5, 70, 0));
        assertTrue(reach.update(sections, 2, projection(), view(0.52), DISTANCE, 5, 70, 0));
        assertTrue(reach.update(new Object(), 2, projection(), view(0.52), DISTANCE, 5, 70, 0));
    }

    /** Whatever is in the map after changes that keep the choice must have been chosen. */
    @Test
    void theChoiceCoversTheMapUntilTheNextOne() {
        ShadowReach reach = new ShadowReach();
        Object sections = new Object();
        reach.update(sections, 1, projection(), view(0.5), DISTANCE, 0, 70, 0);
        for (double angle = 0.49; angle < 0.51; angle += 0.001) {
            for (double x : new double[] {-3.9, 0, 3.9}) {
                Matrix4f projection = projection(), view = view(angle);
                if (reach.update(sections, 1, projection, view, DISTANCE, x, 73.9, -x)) {
                    reach.update(sections, 1, projection(), view(0.5), DISTANCE, 0, 70, 0);
                    continue;
                }
                Matrix4f toMap = projection.mul(view);
                for (int sx = -256; sx < 256; sx += 16) for (int sy = -64; sy < 320; sy += 16) for (int sz = -256; sz < 256; sz += 16) {
                    Vector4f p = toMap.transform(new Vector4f((float) (sx + 8 - x), sy + 8 - 73.9f, (float) (sz + 8 + x), 1));
                    float touches = 1 + 13.9f / DISTANCE;
                    if (Math.abs(p.x) <= touches && Math.abs(p.y) <= touches) assertTrue(reach.contains(sx, sy, sz), sx + " " + sy + " " + sz + " at " + angle);
                }
            }
        }
    }
}
