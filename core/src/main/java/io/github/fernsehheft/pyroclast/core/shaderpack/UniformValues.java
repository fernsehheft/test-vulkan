package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

/**
 * The values of all uniforms by name. The game fills in what only it knows with {@link #set}; {@link #update} derives
 * the rest. An array returned by {@link #get} stays the same, so programs look their uniforms up only once.
 */
public final class UniformValues {
    private static final String[] MATRICES = {"gbufferModelView", "gbufferProjection", "shadowModelView", "shadowProjection"};
    private static final float SHADOW_NEAR = 0.05f;
    private static final float SHADOW_FAR = 256f;

    /** A value that follows another one with a delay. */
    private static final class Smooth {
        double value;
        boolean started;

        double follow(double target, double seconds, double halflifeUp, double halflifeDown) {
            if (!started) {
                started = true;
                return value = target;
            }
            double halflife = target > value ? halflifeUp : halflifeDown;
            double keep = halflife <= 0 ? 0 : Math.pow(0.5, seconds / halflife);
            return value = target + (value - target) * keep;
        }
    }

    private final Map<String, double[]> values = new HashMap<>();
    private final Map<String, Smooth> smooth = new HashMap<>();
    private final Map<String, Expression> custom = new LinkedHashMap<>();
    private final Map<String, Double> constants = new HashMap<>();

    public final Matrix4f modelView = new Matrix4f();
    public final Matrix4f projection = new Matrix4f();
    public final Matrix4f shadowModelView = new Matrix4f();
    public final Matrix4f shadowProjection = new Matrix4f();
    private double cameraX, cameraY, cameraZ;
    private boolean hasPrevious;
    private double seconds;
    private int frames;

    public double[] get(String name) {
        return values.computeIfAbsent(name, n -> new double[16]);
    }

    public double number(String name) {
        return get(name)[0];
    }

    public void set(String name, double x) {
        get(name)[0] = x;
    }

    public void set(String name, boolean x) {
        get(name)[0] = x ? 1 : 0;
    }

    public void set(String name, double x, double y) {
        double[] v = get(name);
        v[0] = x;
        v[1] = y;
    }

    public void set(String name, double x, double y, double z) {
        double[] v = get(name);
        v[0] = x;
        v[1] = y;
        v[2] = z;
    }

    public void set(String name, double x, double y, double z, double w) {
        set(name, x, y, z);
        get(name)[3] = w;
    }

    private void set(String name, Matrix4fc m) {
        double[] v = get(name);
        for (int c = 0; c < 4; c++) for (int r = 0; r < 4; r++) v[c * 4 + r] = m.get(c, r);
    }

    /** Names that only occur in expressions, such as BIOME_PLAINS. */
    public void constant(String name, double value) {
        constants.put(name, value);
    }

    Double constant(String name) {
        return constants.get(name);
    }

    /** Reads the custom uniforms of a pack. Returns a message for each one that is not understood. */
    public Map<String, String> define(PackProperties properties) {
        custom.clear();
        smooth.clear();
        Map<String, String> problems = new LinkedHashMap<>();
        properties.all().forEach((key, text) -> {
            String[] parts = key.split("\\.");
            if (parts.length != 3 || !parts[0].equals("uniform") && !parts[0].equals("variable")) return;
            try {
                custom.put(parts[2], Expression.parse(text, this));
            } catch (RuntimeException e) {
                problems.put(parts[2], String.valueOf(e.getMessage()));
            }
        });
        return problems;
    }

    double smooth(String id, double target, double up, double down) {
        // The fade times of smooth() are the time for about 99 percent, not half-lives.
        return smooth.computeIfAbsent(id, i -> new Smooth()).follow(target, seconds, up / 6.6, down / 6.6);
    }

    /** Forgets the previous frame, for example after a change of the dimension. */
    public void restart() {
        hasPrevious = false;
        smooth.clear();
    }

    public void camera(double x, double y, double z) {
        cameraX = x;
        cameraY = y;
        cameraZ = z;
    }

    /**
     * Computes everything that follows from the values the game has set for this frame.
     *
     * @param skyAngle the position of the sun from 0 (noon) to 1
     */
    public void update(double frameSeconds, float skyAngle, Settings settings) {
        seconds = frameSeconds;
        frames = (frames + 1) % 720720;
        set("frameCounter", frames);
        set("frameTime", seconds);
        set("frameTimeCounter", (number("frameTimeCounter") + seconds) % 3600);

        for (String name : MATRICES) {
            if (!name.startsWith("gbuffer")) continue;
            copy(name, name.replace("gbuffer", "gbufferPrevious"));
        }
        copy("cameraPosition", "previousCameraPosition");
        copy("cameraPositionInt", "previousCameraPositionInt");
        copy("cameraPositionFract", "previousCameraPositionFract");

        float sunAngle = skyAngle < 0.75f ? skyAngle + 0.25f : skyAngle - 0.75f;
        float shadowAngle = sunAngle <= 0.5f ? sunAngle : sunAngle - 0.5f;
        float tilt = (float) Math.toRadians(settings.number("sunPathRotation", 0));
        set("sunAngle", sunAngle);
        set("shadowAngle", shadowAngle);
        Matrix4f sky = new Matrix4f(modelView).rotateY((float) Math.toRadians(-90)).rotateZ(tilt).rotateX(skyAngle * (float) (Math.PI * 2));
        Vector4f sun = sky.transform(new Vector4f(0, 100, 0, 0));
        set("sunPosition", sun.x, sun.y, sun.z);
        set("moonPosition", -sun.x, -sun.y, -sun.z);
        float side = sunAngle <= 0.5f ? 1 : -1;
        set("shadowLightPosition", side * sun.x, side * sun.y, side * sun.z);
        Vector4f up = modelView.transform(new Vector4f(0, 100, 0, 0));
        set("upPosition", up.x, up.y, up.z);

        float distance = settings.number("shadowDistance", 160);
        float fov = settings.number("shadowMapFov", 0);
        if (fov > 0) shadowProjection.setPerspective((float) Math.toRadians(fov), 1, SHADOW_NEAR, SHADOW_FAR);
        else shadowProjection.setOrtho(-distance, distance, -distance, distance, SHADOW_NEAR, SHADOW_FAR);
        float angle = shadowAngle < 0.25f ? shadowAngle + 0.75f : shadowAngle - 0.25f;
        shadowModelView.translation(0, 0, -100).rotateX((float) Math.toRadians(90)).rotateZ(angle * (float) (Math.PI * -2)).rotateX(tilt);
        // Moving in steps keeps the edges of shadows from crawling.
        float interval = settings.number("shadowIntervalSize", 2);
        if (interval > 0) {
            shadowModelView.translate((float) (cameraX % interval) - interval / 2, (float) (cameraY % interval) - interval / 2, (float) (cameraZ % interval) - interval / 2);
        }

        Matrix4f[] matrices = {modelView, projection, shadowModelView, shadowProjection};
        for (int i = 0; i < matrices.length; i++) {
            set(MATRICES[i], matrices[i]);
            set(MATRICES[i] + "Inverse", matrices[i].invert(new Matrix4f()));
        }
        set("cameraPosition", cameraX, cameraY, cameraZ);
        set("cameraPositionInt", Math.floor(cameraX), Math.floor(cameraY), Math.floor(cameraZ));
        set("cameraPositionFract", cameraX - Math.floor(cameraX), cameraY - Math.floor(cameraY), cameraZ - Math.floor(cameraZ));
        if (!hasPrevious) {
            hasPrevious = true;
            copy("gbufferModelView", "gbufferPreviousModelView");
            copy("gbufferProjection", "gbufferPreviousProjection");
            copy("cameraPosition", "previousCameraPosition");
            copy("cameraPositionInt", "previousCameraPositionInt");
            copy("cameraPositionFract", "previousCameraPositionFract");
        }

        // The half-lives are given in tenths of a second.
        double eye = settings.number("eyeBrightnessHalflife", 10) / 10;
        double[] brightness = get("eyeBrightness");
        set("eyeBrightnessSmooth", smooth.computeIfAbsent(" eyeX", i -> new Smooth()).follow(brightness[0], seconds, eye, eye),
                smooth.computeIfAbsent(" eyeY", i -> new Smooth()).follow(brightness[1], seconds, eye, eye));
        set("wetness", smooth.computeIfAbsent(" wetness", i -> new Smooth()).follow(number("rainStrength"), seconds,
                settings.number("wetnessHalflife", 600) / 10, settings.number("drynessHalflife", 200) / 10));
        double center = settings.number("centerDepthHalflife", 1) / 10;
        set("centerDepthSmooth", smooth.computeIfAbsent(" center", i -> new Smooth()).follow(number("centerDepth"), seconds, center, center));

        custom.forEach((name, expression) -> expression.store(get(name)));
    }

    private void copy(String from, String to) {
        System.arraycopy(get(from), 0, get(to), 0, 16);
    }
}
