package io.github.fernsehheft.pyroclast.entity;

import io.github.fernsehheft.pyroclast.backend.ParticleRenderer;
import io.github.fernsehheft.pyroclast.core.entity.Shortcut;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.jspecify.annotations.Nullable;

/**
 * The plain particles of one group. Their state changes 20 times per second, so it is written once per tick, and the
 * graphics card works out where they are in each frame. The other particles go through the game's own code.
 */
public final class ParticleBatch {
    /**
     * Bytes per particle: position and size at the previous tick, the same at the latest tick, texture (u0, v0, u1, v1),
     * color, light, and the rotation at both ticks.
     */
    public static final int SIZE = 64;

    /** The particles of one layer, {@code first} counts particles. */
    public record Part(SingleQuadParticle.Layer layer, int first, int count) {}

    private static final class Sorted {
        final SingleQuadParticle.Layer layer;
        final List<TickedParticle> particles = new ArrayList<>();

        Sorted(SingleQuadParticle.Layer layer) {
            this.layer = layer;
        }
    }

    private static int tick;

    public final List<Part> parts = new ArrayList<>();
    public int count;
    /** Where the written data is, owned by {@link ParticleRenderer}. */
    public ParticleRenderer.@Nullable Memory memory;
    /** From the camera to the point that the written positions are relative to. */
    public float offsetX, offsetY, offsetZ;
    public float partialTick;
    public final Quaternionf rotation = new Quaternionf();
    private final List<Sorted> sorted = new ArrayList<>();
    private final Queue<SingleQuadParticle> others = new ArrayDeque<>();
    private double originX, originY, originZ;
    private int writtenTick = -1;
    private int writtenSize;

    /** Called before particles change. */
    public static void changed() {
        tick++;
    }

    public static int tick() {
        return tick;
    }

    /** Prepares a frame. Returns the particles that the game has to draw. */
    public Queue<SingleQuadParticle> prepare(Queue<SingleQuadParticle> all, Camera camera, float partialTick) {
        if (!Shortcut.FAST_PARTICLES.isEnabled() || !ParticleRenderer.isAvailable()) {
            count = 0;
            writtenTick = -1;
            return all;
        }
        Vec3 position = camera.position();
        if (writtenTick != tick || writtenSize != all.size()) {
            originX = position.x;
            originY = position.y;
            originZ = position.z;
            write(all);
            writtenTick = tick;
            writtenSize = all.size();
        }
        offsetX = (float) (originX - position.x);
        offsetY = (float) (originY - position.y);
        offsetZ = (float) (originZ - position.z);
        this.partialTick = partialTick;
        rotation.set(camera.rotation());
        return others;
    }

    private void write(Queue<SingleQuadParticle> all) {
        others.clear();
        parts.clear();
        count = 0;
        Sorted last = null;
        for (SingleQuadParticle particle : all) {
            TickedParticle ticked = (TickedParticle) particle;
            SingleQuadParticle.Layer layer;
            if (!ticked.pyroclast$isPlain() || !ParticleRenderer.canDraw(layer = ticked.pyroclast$layer())) {
                others.add(particle);
                continue;
            }
            if (last == null || last.layer != layer) last = sorted(layer);
            last.particles.add(ticked);
            count++;
        }
        if (count > 0) {
            memory = ParticleRenderer.allocate((long) count * SIZE);
            long to = memory.address();
            int first = 0;
            for (Sorted group : sorted) {
                int size = group.particles.size();
                if (size == 0) continue;
                for (int i = 0; i < size; i++, to += SIZE) group.particles.get(i).pyroclast$write(to, originX, originY, originZ);
                parts.add(new Part(group.layer, first, size));
                first += size;
            }
            memory.written((long) count * SIZE);
        }
        for (Sorted group : sorted) group.particles.clear();
    }

    private Sorted sorted(SingleQuadParticle.Layer layer) {
        for (Sorted group : sorted) {
            if (group.layer.equals(layer)) return group;
        }
        Sorted group = new Sorted(layer);
        sorted.add(group);
        return group;
    }

    /** Lets a render state of the game carry the batch of its group. */
    public interface Holder {
        void pyroclast$setBatch(@Nullable ParticleBatch batch);
    }
}
