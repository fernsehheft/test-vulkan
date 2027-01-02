package io.github.fernsehheft.pyroclast.shaders;

import java.util.ArrayList;
import java.util.List;

/** Passes the number of the current block on to all layers of the section that is being built. */
public final class BlockIdMarker {
    private final List<BlockIdConsumer> layers = new ArrayList<>(4);
    private int bits;

    public void block(int lightBits) {
        if (bits == lightBits) return;
        bits = lightBits;
        for (BlockIdConsumer layer : layers) layer.pyroclast$setLightBits(lightBits);
    }

    public void layer(BlockIdConsumer layer) {
        if (layers.contains(layer)) return;
        layers.add(layer);
        layer.pyroclast$setLightBits(bits);
    }
}
