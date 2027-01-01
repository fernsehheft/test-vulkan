package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.vulkan.VK10.VK_INDEX_TYPE_UINT16;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import io.github.fernsehheft.pyroclast.core.BlockSides;
import io.github.fernsehheft.pyroclast.core.PackedVertices;
import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionBuffers;
import net.minecraft.client.renderer.chunk.SectionMesh;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * Everything needed to draw one mesh of a section, close together in memory. Finding it out from the game's objects
 * takes many steps, and while the camera turns that happens for thousands of sections in every frame.
 */
public final class SectionDraws {
    private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();

    /** A mesh that keeps its draws until its buffers change. */
    public interface Holder {
        SectionDraws pyroclast$draws();

        /** See {@link Sided}. */
        int @Nullable [] pyroclast$sides(ChunkSectionLayer layer);

        boolean pyroclast$isPacked(ChunkSectionLayer layer);
    }

    /** New vertices whose quads may be grouped by {@link BlockSides}. */
    public interface Sided {
        /** The first quad of each group, or null if they are not grouped. */
        int @Nullable [] pyroclast$sides();

        void pyroclast$setSides(int[] sides);

        /** Whether these are {@link PackedVertices}. */
        boolean pyroclast$isPacked();

        void pyroclast$setPacked();
    }

    /** Groups the quads of a new mesh. Runs on the thread that builds it. */
    public static void groupSides(ChunkSectionLayer layer, MeshData mesh, BlockSides.Leaves leaves) {
        MeshData.DrawState state = mesh.drawState();
        // The order of translucent quads matters.
        if (layer.sortOnUpload() || mesh.indexBuffer() != null || state.mode() != VertexFormat.Mode.QUADS || state.format() != DefaultVertexFormat.BLOCK) return;
        long vertices = MemoryUtil.memAddress(mesh.vertexBuffer());
        int quads = state.vertexCount() / 4, stride = state.format().getVertexSize();
        ((Sided) mesh).pyroclast$setSides(layer != ChunkSectionLayer.CUTOUT ? BlockSides.sort(vertices, quads, stride)
                : BlockSides.sortLayered(vertices, quads, stride, EngineOptions.solidQuads ? WholeTextures.blocks() : null,
                        EngineOptions.skipInnerLeaves ? leaves : null));
    }

    /** Stores the vertices of a new mesh in less memory, if possible. Comes after everything else that reads them. */
    public static void pack(MeshData mesh) {
        MeshData.DrawState state = mesh.drawState();
        if (!VulkanDevice.packsTerrain() || state.mode() != VertexFormat.Mode.QUADS || state.format() != DefaultVertexFormat.BLOCK) return;
        if (PackedVertices.pack(MemoryUtil.memAddress(mesh.vertexBuffer()), state.vertexCount())) ((Sided) mesh).pyroclast$setPacked();
    }

    /** The part of the mesh in one layer. Without an index buffer it uses the shared quad indices. */
    record Part(int layer, VulkanBuffer vertices, int firstVertex, @Nullable VulkanBuffer indices, int firstIndex, int indexType, int indexCount,
            int @Nullable [] sides, boolean packed, @Nullable Part next) {}

    /** The last submission that draws a whole set of meshes. */
    static final class Use {
        long serial;
    }

    final @Nullable Part first;
    final boolean translucent;
    final boolean blockEntities;
    Use camera;
    /** The same for the shadows of a shader pack. */
    Use shadow;

    public SectionDraws(SectionMesh mesh) {
        Part part = null;
        for (int l = LAYERS.length - 1; l >= 0; l--) {
            SectionBuffers buffers = mesh.getBuffers(LAYERS[l]);
            if (buffers == null) continue;
            VulkanGpuBuffer vertex = (VulkanGpuBuffer) buffers.getVertexBuffer();
            VulkanGpuBuffer index = (VulkanGpuBuffer) buffers.getIndexBuffer();
            int type = index == null ? 0 : VulkanConst.indexType(buffers.getIndexType());
            boolean packed = mesh instanceof Holder holder && holder.pyroclast$isPacked(LAYERS[l]);
            part = new Part(l, vertex.memory, (int) (vertex.base / (packed ? PackedVertices.SIZE : VulkanDevice.ARENA_ALIGNMENT)), index == null ? null : index.memory,
                    index == null ? 0 : (int) (index.base / (type == VK_INDEX_TYPE_UINT16 ? 2 : 4)), type, buffers.getIndexCount(),
                    index == null && mesh instanceof Holder holder ? holder.pyroclast$sides(LAYERS[l]) : null, packed, part);
            keep(vertex);
            if (index != null) keep(index);
        }
        first = part;
        translucent = mesh.hasTranslucentGeometry();
        blockEntities = !mesh.getRenderableBlockEntities().isEmpty();
    }

    private void keep(VulkanGpuBuffer buffer) {
        // The buffer may still be in use from before the mesh changed.
        if (buffer.draws != null) {
            camera = later(camera, buffer.draws.camera);
            shadow = later(shadow, buffer.draws.shadow);
        }
        buffer.draws = this;
    }

    private static Use later(@Nullable Use a, @Nullable Use b) {
        return a == null || b != null && b.serial > a.serial ? b : a;
    }

    long lastUse() {
        return Math.max(camera == null ? 0 : camera.serial, shadow == null ? 0 : shadow.serial);
    }

    static @Nullable SectionDraws of(SectionMesh mesh) {
        return mesh instanceof Holder holder ? holder.pyroclast$draws() : null;
    }
}
