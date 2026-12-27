package io.github.fernsehheft.pyroclast.entity;

import com.mojang.blaze3d.vertex.VertexFormat;

/** A vertex buffer that lets faster code write whole quads into its memory. */
public interface QuadMemory {
    /** @return address of the memory for the quads, which count as written, or 0 if the buffer has another format or is not ready */
    long pyroclast$reserveQuads(int quads, VertexFormat format);

    /** Block number to add to the light values, see BlockIdConsumer. */
    int pyroclast$lightBits();
}
