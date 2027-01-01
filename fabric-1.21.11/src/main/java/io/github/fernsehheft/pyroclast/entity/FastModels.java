package io.github.fernsehheft.pyroclast.entity;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.fernsehheft.pyroclast.core.entity.Box;
import io.github.fernsehheft.pyroclast.core.entity.QuadWriter;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import io.github.fernsehheft.pyroclast.mixin.SpriteCoordinateExpanderAccessor;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.SpriteCoordinateExpander;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.ARGB;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/** Writes the boxes of models with all corners at once, where the game goes through several calls for each corner. */
public final class FastModels {
    private static final Vector3f NORMAL = new Vector3f();
    private static final int[] NORMALS = new int[6];
    private static final float[] CORNERS = new float[QuadWriter.QUAD];

    private FastModels() {}

    /** Returns null if the box has other shapes than quads along the axes. */
    public static @Nullable Box bake(ModelPart.Cube cube) {
        float[] quads = new float[cube.polygons.length * QuadWriter.QUAD], normals = new float[cube.polygons.length * 3];
        int at = 0, normal = 0;
        for (ModelPart.Polygon polygon : cube.polygons) {
            if (polygon == null || polygon.vertices().length != 4) return null;
            normals[normal++] = polygon.normal().x();
            normals[normal++] = polygon.normal().y();
            normals[normal++] = polygon.normal().z();
            for (ModelPart.Vertex vertex : polygon.vertices()) {
                quads[at++] = vertex.worldX();
                quads[at++] = vertex.worldY();
                quads[at++] = vertex.worldZ();
                quads[at++] = vertex.u();
                quads[at++] = vertex.v();
            }
        }
        return Box.of(quads, normals);
    }

    /** @return false if the game has to draw the box */
    public static boolean draw(Box box, PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay, int abgr) {
        if (!Shortcut.FAST_MODELS.isEnabled() || !RenderSystem.isOnRenderThread()) return false;
        float u = 0, width = 1, v = 0, height = 1;
        if (consumer.getClass() == SpriteCoordinateExpander.class) {
            SpriteCoordinateExpanderAccessor expander = (SpriteCoordinateExpanderAccessor) consumer;
            TextureAtlasSprite sprite = expander.pyroclast$sprite();
            u = sprite.getU0();
            width = sprite.getU1() - u;
            v = sprite.getV0();
            height = sprite.getV1() - v;
            consumer = expander.pyroclast$delegate();
        }
        if (!(consumer instanceof QuadMemory memory)) return false;
        long to = memory.pyroclast$reserveQuads(box.quads(), DefaultVertexFormat.NEW_ENTITY);
        if (to == 0) return false;
        for (int axis = 0; axis < 3; axis++) {
            if ((box.axes() >> axis & 1) == 0) continue;
            Vector3f normal = pose.transformNormal(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0, NORMAL);
            NORMALS[axis] = QuadWriter.packNormal(normal.x, normal.y, normal.z);
            NORMALS[axis + 3] = QuadWriter.packNormal(-normal.x, -normal.y, -normal.z);
        }
        box.write(to, pose.pose(), NORMALS, u, width, v, height, abgr, overlay, light | memory.pyroclast$lightBits());
        return true;
    }

    /** Writes one side of an item or block. @return false if the game has to draw it */
    public static boolean draw(BakedQuad quad, PoseStack.Pose pose, VertexConsumer consumer, float red, float green, float blue, float alpha, int light, int overlay) {
        if (!Shortcut.FAST_MODELS.isEnabled() || !RenderSystem.isOnRenderThread() || !(consumer instanceof QuadMemory memory)) return false;
        long to = memory.pyroclast$reserveQuads(1, DefaultVertexFormat.NEW_ENTITY);
        if (to == 0) return false;
        for (int i = 0, at = 0; i < 4; i++) {
            Vector3fc position = quad.position(i);
            long uv = quad.packedUV(i);
            CORNERS[at++] = position.x();
            CORNERS[at++] = position.y();
            CORNERS[at++] = position.z();
            CORNERS[at++] = UVPair.unpackU(uv);
            CORNERS[at++] = UVPair.unpackV(uv);
        }
        Vector3f normal = pose.transformNormal(quad.direction().getUnitVec3f(), NORMAL);
        QuadWriter.entity(to, pose.pose(), CORNERS, 0, 0, 1, 0, 1, ARGB.toABGR(ARGB.colorFromFloat(alpha, red, green, blue)), overlay,
            LightTexture.lightCoordsWithEmission(light, quad.lightEmission()) | memory.pyroclast$lightBits(), QuadWriter.packNormal(normal.x, normal.y, normal.z));
        return true;
    }
}
