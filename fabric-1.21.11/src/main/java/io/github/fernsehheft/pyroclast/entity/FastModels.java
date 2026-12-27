package io.github.fernsehheft.pyroclast.entity;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Writes the boxes of models with all corners at once, where the game goes through several calls for each corner. */
public final class FastModels {
    private static final Vector3f NORMAL = new Vector3f();
    private static final float[] CORNERS = new float[QuadWriter.QUAD];

    private FastModels() {}

    /** The corners of a box in the order of {@link QuadWriter#QUAD}, or null if it has other shapes than quads. */
    public static float[] bake(ModelPart.Cube cube) {
        float[] quads = new float[cube.polygons.length * QuadWriter.QUAD];
        int at = 0;
        for (ModelPart.Polygon polygon : cube.polygons) {
            if (polygon == null || polygon.vertices().length != 4) return null;
            for (ModelPart.Vertex vertex : polygon.vertices()) {
                quads[at++] = vertex.worldX();
                quads[at++] = vertex.worldY();
                quads[at++] = vertex.worldZ();
                quads[at++] = vertex.u();
                quads[at++] = vertex.v();
            }
        }
        return quads;
    }

    /** @return false if the game has to draw the box */
    public static boolean draw(ModelPart.Cube cube, float[] quads, PoseStack.Pose pose, VertexConsumer consumer, int light, int overlay, int abgr) {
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
        int count = cube.polygons.length;
        long to = memory.pyroclast$reserveQuads(count, DefaultVertexFormat.NEW_ENTITY);
        if (to == 0) return false;
        light |= memory.pyroclast$lightBits();
        Matrix4f matrix = pose.pose();
        for (int i = 0; i < count; i++) {
            Vector3f normal = pose.transformNormal(cube.polygons[i].normal(), NORMAL);
            QuadWriter.entity(to, matrix, quads, i * QuadWriter.QUAD, u, width, v, height, abgr, overlay, light, QuadWriter.packNormal(normal.x, normal.y, normal.z));
            to += 4 * QuadWriter.ENTITY_VERTEX;
        }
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
