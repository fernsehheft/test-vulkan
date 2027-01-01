package io.github.fernsehheft.pyroclast.entity;

import java.lang.reflect.Method;
import net.minecraft.client.Camera;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.QuadParticleRenderState;
import org.joml.Quaternionf;

/** Knows which kinds of particles have drawing code of their own. */
public final class PlainParticles {
    private static final ClassValue<Boolean> PLAIN = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                for (Class<?> c = type; c != SingleQuadParticle.class; c = c.getSuperclass()) {
                    for (Method method : c.getDeclaredMethods()) {
                        if (draws(method.getParameterTypes())) return false;
                    }
                }
                return true;
            } catch (LinkageError e) {
                return false;
            }
        }
    };

    private PlainParticles() {}

    public static boolean isPlain(Class<?> type) {
        return PLAIN.get(type);
    }

    /** Recognizes the methods by their parameters, because their names differ outside of development. */
    private static boolean draws(Class<?>[] parameters) {
        return parameters.length > 1 && parameters[0] == QuadParticleRenderState.class
                && (parameters[1] == Camera.class || parameters[1] == Quaternionf.class);
    }
}
