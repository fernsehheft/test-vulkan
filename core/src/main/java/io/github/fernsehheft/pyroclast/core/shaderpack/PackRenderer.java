package io.github.fernsehheft.pyroclast.core.shaderpack;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.MemoryUtil.memGetFloat;
import static org.lwjgl.vulkan.VK13.*;

import io.github.fernsehheft.pyroclast.core.Commands;
import io.github.fernsehheft.pyroclast.core.ShaderCompiler;
import io.github.fernsehheft.pyroclast.core.VulkanBuffer;
import io.github.fernsehheft.pyroclast.core.VulkanContext;
import io.github.fernsehheft.pyroclast.core.VulkanImage;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Draws frames the way a pack wants in one dimension. The game calls, in this order: {@link #begin}, then if
 * {@link #hasShadow} {@link #beginShadow}, {@link #splitShadow} and {@link #endShadow}, then {@link #beginGeometry},
 * {@link #beforeHand}, {@link #beforeTranslucent} and {@link #finish}. In between it draws geometry with {@link #use}.
 */
public final class PackRenderer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
    private static final Pattern LOCAL_SIZE = Pattern.compile("local_size_([xyz])\\s*=\\s*(\\d+)");
    private static final int DEPTH = VK_FORMAT_D32_SFLOAT;
    private static final GpuProgram.State FULLSCREEN = new GpuProgram.State(GpuProgram.VertexInput.NONE, VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP,
            false, false, false, VK_COMPARE_OP_ALWAYS, 0, 0, null, 15, false);
    private static final float[] NO_COLOR = new float[4];
    private static final int[] NO_IDS = new int[4];

    private enum Phase { PASSES, SHADOW, GEOMETRY }

    /** The two images of a color buffer. */
    private final class Pair {
        final Target[] sides = new Target[2];
        final boolean[] mipsReady = new boolean[2];
        final PackFormat format;
        final int width;
        final int height;
        final int index;
        int current;

        Pair(int index) {
            this.index = index;
            format = PackFormat.of(settings.format(index));
            float[] size = sizeOf(index);
            width = Math.max(1, Math.round(size[0]));
            height = Math.max(1, Math.round(size[1]));
        }

        Target side(int side) {
            if (sides[side] == null) {
                sides[side] = new Target(ctx, format, width, height, 1, mentions("colortex" + index + "MipmapEnabled") || oldMip(index), mentions("colorimg" + index));
                clearNew(sides[side], clearColor(index));
            }
            return sides[side];
        }

        Target now() {
            return side(current);
        }

        void release() {
            for (Target t : sides) if (t != null) t.release(commands);
        }
    }

    private record Readback(VulkanBuffer buffer, long serial) {}

    /** A 2D or 3D image from an "image." property. */
    private record PackImage(String sampler, PackFormat format, boolean clear, boolean relative, float x, float y, int z) {}

    public final UniformValues values;
    public final ShaderPack.Dimension dimension;
    private final VulkanContext ctx;
    private final Commands commands;
    private final ShaderCompiler compiler;
    private final long pipelineCache;
    private final ShaderPack pack;
    private final PackProperties properties;
    private final Settings settings;
    private final PackTextures textures;
    private final Map<String, GpuProgram> programs = new HashMap<>();
    private final Set<String> names = new HashSet<>();
    private final Pair[] colors = new Pair[Settings.BUFFERS];
    private final Target[] depths = new Target[3];
    private final Target[] shadowDepths = new Target[2];
    private final Target[] shadowColors = new Target[Settings.SHADOW_COLORS];
    private final Map<String, PackImage> images = new LinkedHashMap<>();
    private final Map<String, Target> imageTargets = new HashMap<>();
    private final Map<String, VulkanBuffer> storage = new HashMap<>();
    private final ArrayDeque<Readback> readbacks = new ArrayDeque<>();
    private final ArrayDeque<VulkanBuffer> freeReadbacks = new ArrayDeque<>();
    /** What the pack draws. With upscaling, this is smaller than the window. */
    private int width;
    private int height;
    private Upscaling upscaling = Upscaling.OFF;
    private Upscaler upscaler;
    /** The picture of the pack before it is enlarged. */
    private Target small;
    private boolean isSetUp;
    private long version;
    private float[] fogColor = {0, 0, 0, 1};
    private Phase phase = Phase.PASSES;
    private VkCommandBuffer cmd;
    private List<Target> scope;
    /** Counts the scopes for geometry. What programs read stays the same within one. */
    private long scopeNumber;
    private boolean handDepth;
    private final Set<GpuProgram> settled = new HashSet<>();
    /** Geometry that no program could be compiled for. */
    private final Set<String> unusable = new HashSet<>();

    /** @param game finds textures of the game by name; may return null */
    public PackRenderer(VulkanContext ctx, Commands commands, ShaderCompiler compiler, long pipelineCache, ShaderPack pack, String dimension,
            UniformValues values, java.util.function.Function<String, GpuProgram.Sampled> game) {
        this.ctx = ctx;
        this.commands = commands;
        this.compiler = compiler;
        this.pipelineCache = pipelineCache;
        this.pack = pack;
        this.values = values;
        this.properties = pack.properties();
        this.dimension = pack.dimension(dimension);
        this.settings = this.dimension.settings;
        for (ShaderPack.Program program : this.dimension.all()) {
            for (Preprocessor.Result stage : program.stages().values()) {
                for (String token : Preprocessor.tokenize(stage.text())) if (Preprocessor.isIdentifier(token)) names.add(token);
            }
        }
        readImages();
        this.textures = new PackTextures(ctx, commands, pack, (int) settings.number("noiseTextureResolution", 256), game::apply);
        values.define(properties).forEach((name, problem) -> LOGGER.warn("Shader pack {}: uniform {}: {}", pack.name, name, problem));
    }

    private boolean mentions(String name) {
        return names.contains(name);
    }

    private boolean oldMip(int index) {
        for (String name : names) if (name.endsWith("MipmapEnabled") && Settings.buffer(name.substring(0, name.length() - 13)) == index) return true;
        return false;
    }

    // ---- programs ----

    /**
     * Compiles all full-screen passes, so that mistakes show up before the first frame.
     *
     * @throws ShaderPackException if the pack does not work
     */
    public void compilePasses() {
        for (String kind : new String[] {"setup", "begin", "shadowcomp", "prepare", "deferred", "composite", "final"}) {
            for (String name : dimension.passes(kind)) {
                Map<GlslTransformer.Stage, Preprocessor.Result> stages = dimension.exact(name).stages();
                if (stages.containsKey(GlslTransformer.Stage.COMPUTE)) compute(name);
                if (stages.containsKey(GlslTransformer.Stage.FRAGMENT)) fullscreen(name);
            }
        }
    }

    private GpuProgram compile(String name, ShaderPack.Program source, Map<GlslTransformer.Stage, Preprocessor.Result> stages, Glue glue, boolean alphaTest) {
        try {
            return new GpuProgram(ctx, compiler, pipelineCache, name, source, stages, glue, alphaTest, values, properties);
        } catch (RuntimeException e) {
            throw new ShaderPackException(source.replaced() + ": " + e.getMessage());
        }
    }

    private GpuProgram fullscreen(String name) {
        return programs.computeIfAbsent(name, n -> {
            ShaderPack.Program source = dimension.exact(n);
            Map<GlslTransformer.Stage, Preprocessor.Result> stages = new java.util.EnumMap<>(source.stages());
            stages.remove(GlslTransformer.Stage.COMPUTE);
            stages.computeIfAbsent(GlslTransformer.Stage.VERTEX, s -> Preprocessor.glsl(DefaultPrograms.FULLSCREEN_VERTEX, Map.of()));
            GpuProgram program = compile(n, source, stages, Glue.FULLSCREEN, false);
            if (n.startsWith("shadowcomp")) program.colorFormats = shadowFormats(source.targets());
            else program.colorFormats = colorFormats(source.targets());
            return program;
        });
    }

    private GpuProgram compute(String name) {
        return programs.computeIfAbsent(name + " compute", n -> {
            ShaderPack.Program source = dimension.exact(name);
            return compile(name, source, Map.of(GlslTransformer.Stage.COMPUTE, source.stages().get(GlslTransformer.Stage.COMPUTE)), Glue.FULLSCREEN, false);
        });
    }

    /**
     * The program for a kind of geometry.
     *
     * @param name such as "gbuffers_terrain" or "shadow"
     * @return null if not even the built-in program works with these vertices, so that they cannot be drawn
     */
    public GpuProgram geometry(String name, Glue glue) {
        String key = name + " " + glue.name();
        GpuProgram known = programs.get(key);
        if (known != null || unusable.contains(key)) return known;
        ShaderPack.Program source = dimension.geometry(name);
        if (source == null) source = DefaultPrograms.geometry(name);
        GpuProgram program;
        try {
            program = compile(name, source, source.stages(), glue, true);
        } catch (ShaderPackException e) {
            LOGGER.error("Shader pack {} cannot draw {} ({}), so this looks plain: {}", pack.name, name, glue.name(), e.getMessage());
            source = DefaultPrograms.geometry(name);
            try {
                program = compile(name, source, source.stages(), glue, true);
            } catch (ShaderPackException builtIn) {
                LOGGER.error("Nothing can draw {} ({}), so it stays invisible: {}", name, glue.name(), builtIn.getMessage());
                unusable.add(key);
                return null;
            }
        }
        program.colorFormats = name.startsWith("shadow") ? shadowFormats(source.targets()) : colorFormats(source.targets());
        program.depthFormat = DEPTH;
        programs.put(key, program);
        return program;
    }

    private List<Integer> colorFormats(int[] targets) {
        return Arrays.stream(targets).limit(ctx.maxColorAttachments).map(t -> PackFormat.of(settings.format(t)).vulkan()).boxed().toList();
    }

    private List<Integer> shadowFormats(int[] targets) {
        return Arrays.stream(targets).limit(ctx.maxColorAttachments).map(t -> usesShadowColor(t) ? shadowFormat(t).vulkan() : 0).boxed().toList();
    }

    private PackFormat shadowFormat(int index) {
        return PackFormat.of(settings.text("shadowcolor" + index + "Format", "RGBA8"));
    }

    private boolean usesShadowColor(int index) {
        return index < Settings.SHADOW_COLORS && (mentions("shadowcolor" + index) || mentions("shadowcolorimg" + index) || index == 0 && mentions("shadowcolor"));
    }

    // ---- images ----

    private float[] sizeOf(int buffer) {
        for (Map.Entry<String, String> e : properties.below("size.buffer.").entrySet()) {
            if (Settings.buffer(e.getKey()) != buffer) continue;
            String[] parts = e.getValue().split("\\s+");
            if (parts.length < 2) break;
            // Numbers with a decimal point are relative to the screen.
            return new float[] {length(parts[0], width), length(parts[1], height)};
        }
        return new float[] {width, height};
    }

    private static float length(String text, int full) {
        float value = Float.parseFloat(text);
        return text.contains(".") ? value * full : value;
    }

    private float[] clearColor(int buffer) {
        float[] color = settings.clearColor(buffer);
        if (color != null) return color;
        return buffer == 0 ? fogColor : buffer == 1 ? new float[] {1, 1, 1, 1} : new float[4];
    }

    /** New images are filled ahead of everything recorded so far, which works in the middle of a rendering scope. */
    private void clearNew(Target target, float[] color) {
        VkCommandBuffer upload = commands.uploadCmd();
        target.clear(upload, color[0], color[1], color[2], color[3]);
        target.read(upload);
    }

    private Pair color(int index) {
        if (colors[index] == null) colors[index] = new Pair(index);
        return colors[index];
    }

    private Target depth(int index) {
        if (depths[index] == null) {
            depths[index] = Target.depth(ctx, width, height, false);
            clearNew(depths[index], new float[] {1, 0, 0, 0});
        }
        return depths[index];
    }

    public int shadowSize() {
        return Math.max(16, Math.min((int) settings.number("shadowMapResolution", 1024), ctx.maxTextureSize));
    }

    private Target shadowDepth(int index) {
        if (shadowDepths[index] == null) {
            boolean mips = shadowFlag(index, "Mipmap") || settings.flag("generateShadowMipmap", false);
            shadowDepths[index] = Target.depth(ctx, shadowSize(), shadowSize(), mips);
            clearNew(shadowDepths[index], new float[] {1, 0, 0, 0});
        }
        return shadowDepths[index];
    }

    private boolean shadowFlag(int index, String suffix) {
        return settings.flag("shadowtex" + index + suffix, index == 0 && settings.flag("shadowtex" + suffix, false));
    }

    private float[] shadowClear(int index) {
        float[] color = Settings.color(settings.text("shadowcolor" + index + "ClearColor", null));
        return color == null ? new float[] {1, 1, 1, 1} : color;
    }

    private Target shadowColor(int index) {
        if (shadowColors[index] == null) {
            boolean mips = settings.flag("shadowcolor" + index + "Mipmap", settings.flag("shadowColor" + index + "Mipmap", settings.flag("generateShadowColorMipmap", false)));
            shadowColors[index] = new Target(ctx, shadowFormat(index), shadowSize(), shadowSize(), 1, mips, mentions("shadowcolorimg" + index));
            clearNew(shadowColors[index], shadowClear(index));
        }
        return shadowColors[index];
    }

    private void readImages() {
        properties.below("image.").forEach((name, text) -> {
            String[] p = text.split("\\s+");
            try {
                images.put(name, new PackImage(p[0], PackFormat.of(p[2]), p[4].equals("true"), p[5].equals("true"),
                        Float.parseFloat(p[6]), p.length > 7 ? Float.parseFloat(p[7]) : 1, p.length > 8 ? Integer.parseInt(p[8]) : 1));
            } catch (IndexOutOfBoundsException | NumberFormatException e) {
                LOGGER.warn("Shader pack {}: cannot understand image.{} = {}", pack.name, name, text);
            }
        });
    }

    private Target image(String name) {
        return imageTargets.computeIfAbsent(name, n -> {
            PackImage image = images.get(n);
            if (image == null) throw new ShaderPackException("The pack uses the image '" + n + "' without describing it");
            int w = Math.max(1, Math.round(image.relative ? image.x * width : image.x));
            int h = Math.max(1, Math.round(image.relative ? image.y * height : image.y));
            Target target = new Target(ctx, image.format, w, h, image.z, false, true);
            clearNew(target, new float[4]);
            return target;
        });
    }

    long imageView(String name) {
        return imageTarget(name).attachment;
    }

    private Target imageTarget(String name) {
        if (name.matches("colorimg\\d+")) return color(Integer.parseInt(name.substring(8))).now();
        if (name.matches("shadowcolorimg\\d+")) return shadowColor(Integer.parseInt(name.substring(14)));
        return image(name);
    }

    long storageBuffer(String slot) {
        return storage.computeIfAbsent(slot, s -> {
            String text = properties.get("bufferObject." + s);
            if (text == null) throw new ShaderPackException("The pack uses the buffer " + s + " without describing it");
            String[] p = text.split("\\s+");
            long size = Long.parseLong(p[0]);
            if (p.length > 3 && p[1].equals("true")) size = (long) (size * Double.parseDouble(p[2]) * width * Double.parseDouble(p[3]) * height);
            VulkanBuffer buffer = new VulkanBuffer(ctx, Math.max(16, size + 3 & ~3), VK_BUFFER_USAGE_STORAGE_BUFFER_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT, VulkanBuffer.Memory.DEVICE);
            vkCmdFillBuffer(commands.uploadCmd(), buffer.handle, 0, VK_WHOLE_SIZE, 0);
            return buffer;
        }).handle;
    }

    // ---- samplers ----

    /** The image of the pack behind a sampler, or null if it is something else. */
    private Target target(GpuProgram program, String name) {
        int buffer = Settings.buffer(name);
        if (buffer >= 0) {
            Pair pair = color(buffer);
            boolean drawsToIt = phase == Phase.GEOMETRY && Arrays.stream(program.source.targets()).anyMatch(t -> t == buffer);
            return drawsToIt ? pair.side(1 - pair.current) : pair.now();
        }
        boolean twoShadows = mentions("watershadow");
        switch (name) {
            case "depthtex0", "gdepthtex":
                return depth(phase == Phase.GEOMETRY ? 1 : 0);
            case "depthtex1":
                return depth(1);
            case "depthtex2":
                return depth(2);
            case "shadowtex0", "shadowtex0HW", "watershadow":
                return shadowDepth(phase == Phase.SHADOW ? 1 : 0);
            case "shadow":
                return shadowDepth(twoShadows || phase == Phase.SHADOW ? 1 : 0);
            case "shadowtex1", "shadowtex1HW":
                return shadowDepth(1);
            case "shadowcolor":
                return shadowColor(0);
            default:
        }
        if (name.length() == 12 && name.startsWith("shadowcolor") && name.charAt(11) >= '0' && name.charAt(11) <= '7') return shadowColor(name.charAt(11) - '0');
        for (Map.Entry<String, PackImage> image : images.entrySet()) if (image.getValue().sampler.equals(name)) return image(image.getKey());
        return null;
    }

    private static String stageOf(String program) {
        for (String kind : new String[] {"setup", "begin", "shadowcomp", "prepare", "deferred"}) if (program.startsWith(kind)) return kind;
        return program.startsWith("gbuffers") || program.startsWith("shadow") ? "gbuffers" : "composite";
    }

    /** A texture that the pack sets in place of a buffer counts only until a pass of the same kind has drawn into that buffer. */
    private GpuProgram.Sampled custom(GpuProgram program, GlslTransformer.Resource resource) {
        String sampler = resource.name();
        String stage = stageOf(program.name);
        if (!stage.equals("gbuffers") && drawn.contains(Settings.buffer(sampler))) return null;
        return textures.custom(stage, sampler, resource.type());
    }

    GpuProgram.Sampled sampled(GpuProgram program, GlslTransformer.Resource resource) {
        String name = resource.name();
        GpuProgram.Sampled custom = custom(program, resource);
        if (custom != null) return custom;
        if (name.equals("noisetex")) return textures.noise();
        Target target = target(program, name);
        if (target == null) return textures.substitute(name, resource.type());
        // A shadow map that is being drawn cannot be read.
        if (phase == Phase.SHADOW && scope != null && scope.contains(target)) return textures.substitute(name, resource.type());
        boolean linear = !target.integer;
        boolean mips = false;
        boolean compare = resource.type().endsWith("Shadow");
        if (name.startsWith("depthtex") || name.equals("gdepthtex")) {
            linear = false;
        } else if (target == shadowDepths[0] || target == shadowDepths[1]) {
            int index = target == shadowDepths[0] ? 0 : 1;
            linear = compare || !(shadowFlag(index, "Nearest") || settings.flag("shadow" + index + "MinMagNearest", false));
            mips = target.image.mipLevels > 1;
        } else if (name.startsWith("shadowcolor")) {
            int index = name.length() > 11 ? name.charAt(11) - '0' : 0;
            linear &= !settings.flag("shadowcolor" + index + "Nearest", settings.flag("shadowColor" + index + "Nearest", false));
            mips = target.image.mipLevels > 1;
        } else if (Settings.buffer(name) >= 0) {
            Pair pair = colors[Settings.buffer(name)];
            mips = pair.mipsReady[target == pair.sides[0] ? 0 : 1];
        }
        return new GpuProgram.Sampled(target.view, textures.sampler(linear, mips, true, compare), target.readLayout());
    }

    /** Brings all images that a program reads into the right state. Not possible while a scope is open. */
    private void settle(GpuProgram program) {
        for (GlslTransformer.Resource resource : program.translated.resources()) {
            Target target = imageOf(program, resource);
            if (target != null) target.read(cmd);
        }
        if (program.writesStorage) storageBarrier();
    }

    private Target imageOf(GpuProgram program, GlslTransformer.Resource resource) {
        return switch (resource.kind()) {
            case SAMPLER -> custom(program, resource) != null ? null : target(program, resource.name());
            case IMAGE -> imageTarget(resource.name().substring("image ".length()));
            default -> null;
        };
    }

    private boolean isSettled(GpuProgram program) {
        for (GlslTransformer.Resource resource : program.translated.resources()) {
            Target target = imageOf(program, resource);
            if (target != null && target.image.layout() != target.readLayout() && !scope.contains(target)) return false;
        }
        return true;
    }

    private void storageBarrier() {
        try (MemoryStack stack = stackPush()) {
            VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default()
                    .srcStageMask(Target.READ_STAGES).srcAccessMask(VK_ACCESS_2_SHADER_WRITE_BIT)
                    .dstStageMask(Target.READ_STAGES).dstAccessMask(VK_ACCESS_2_SHADER_READ_BIT | VK_ACCESS_2_SHADER_WRITE_BIT);
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(barrier));
        }
    }

    // ---- scopes ----

    /** Ends rendering, for example because the game wants to copy something. The next {@link #use} continues. */
    public void endScope() {
        if (scope != null) {
            vkCmdEndRendering(cmd);
            scope = null;
            settled.clear();
        }
        // The game may have submitted its work since the last call.
        cmd = commands.cmd();
    }

    /** @param attachments color images, null where the program's output goes nowhere */
    private void openScope(List<Target> attachments, Target depth, int areaWidth, int areaHeight) {
        for (Target target : attachments) if (target != null) target.render(cmd);
        if (depth != null) depth.render(cmd);
        try (MemoryStack stack = stackPush()) {
            VkRenderingInfo info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
            info.renderArea().extent().set(areaWidth, areaHeight);
            if (!attachments.isEmpty()) {
                VkRenderingAttachmentInfo.Buffer colors = VkRenderingAttachmentInfo.calloc(attachments.size(), stack);
                for (int i = 0; i < attachments.size(); i++) {
                    colors.get(i).sType$Default().imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL).loadOp(VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
                    if (attachments.get(i) != null) colors.get(i).imageView(attachments.get(i).attachment);
                }
                info.pColorAttachments(colors);
            }
            if (depth != null) {
                info.pDepthAttachment(VkRenderingAttachmentInfo.calloc(stack).sType$Default().imageView(depth.attachment)
                        .imageLayout(VK_IMAGE_LAYOUT_DEPTH_ATTACHMENT_OPTIMAL).loadOp(VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE));
            }
            vkCmdBeginRendering(cmd, info);
        }
    }

    private void viewport(float x, float y, float w, float h, float near, float far) {
        try (MemoryStack stack = stackPush()) {
            vkCmdSetViewport(cmd, 0, VkViewport.calloc(1, stack).x(x).y(y).width(w).height(h).minDepth(near).maxDepth(far));
            VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
            scissor.offset().set(Math.max(0, (int) x), Math.max(0, (int) y));
            scissor.extent().set(Math.max(1, (int) Math.ceil(w)), Math.max(1, (int) Math.ceil(h)));
            vkCmdSetScissor(cmd, 0, scissor);
        }
    }

    /** Whether geometry can be drawn with {@link #use} right now. */
    public boolean isDrawing() {
        return phase != Phase.PASSES;
    }

    /** What to add to the mip level of the game's textures, so that they stay as sharp as without upscaling. */
    public float mipBias() {
        return (float) (-Math.log(upscaling.factor) / Math.log(2));
    }

    /** A sampler for the texture with all blocks, or 0 if the game's own is right. */
    public long blockSampler() {
        return upscaling == Upscaling.OFF ? 0 : textures.blockSampler(mipBias());
    }

    /** The command buffer that {@link #use} recorded to. */
    public VkCommandBuffer cmd() {
        return cmd;
    }

    public PackProperties properties() {
        return properties;
    }

    public boolean isShadow() {
        return phase == Phase.SHADOW;
    }

    /**
     * Prepares everything for draw calls with this program: images, rendering scope, pipeline and descriptors. Values
     * for the draw call itself follow with {@link GpuProgram#push}. Vertex and index buffers are up to the caller.
     */
    public void use(GpuProgram program, GpuProgram.State state, GpuProgram.Binder binder) {
        if (phase == Phase.PASSES) throw new IllegalStateException("Nothing can be drawn between the passes of a shader pack");
        boolean shadow = phase == Phase.SHADOW;
        List<Target> wanted = new ArrayList<>(program.colorFormats.size() + 1);
        for (int i = 0; i < program.colorFormats.size(); i++) {
            int index = program.source.targets()[i];
            wanted.add(shadow ? program.colorFormats.get(i) == 0 ? null : shadowColor(index) : color(index).now());
        }
        Target depth = shadow ? shadowDepth(0) : depth(0);
        wanted.add(depth);
        if (scope != null && (!scope.equals(wanted) || !settled.contains(program) && (program.writesStorage || !isSettled(program)))) endScope();
        if (scope == null) {
            cmd = commands.cmd();
            settle(program);
            int w = shadow ? shadowSize() : width;
            int h = shadow ? shadowSize() : height;
            for (Target target : wanted) {
                if (target == null) continue;
                w = Math.min(w, target.image.width);
                h = Math.min(h, target.image.height);
            }
            openScope(wanted.subList(0, wanted.size() - 1), depth, w, h);
            if (!shadow) for (int index : program.source.targets()) color(index).mipsReady[color(index).current] = false;
            scope = wanted;
            scopeNumber++;
            geometryViewport();
        }
        settled.add(program);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, program.pipeline(state));
        program.bind(cmd, commands, version, this, binder, scopeNumber);
    }

    private void geometryViewport() {
        if (phase == Phase.SHADOW) viewport(0, 0, shadowSize(), shadowSize(), 0, 1);
        // The hand keeps its shape but is squeezed into a thin slice of depth, as packs expect (MC_HAND_DEPTH).
        else viewport(0, 0, width, height, handDepth ? 0.4375f : 0, handDepth ? 0.5625f : 1);
    }

    /** Switches between the hand and the world. */
    public void hand(boolean on) {
        if (handDepth == on) return;
        handDepth = on;
        if (scope != null) geometryViewport();
    }

    // ---- frame ----

    /**
     * Starts a frame. The game has set its uniform values and the matrices of {@link #values} before.
     *
     * @param width    of the window
     * @param skyAngle the position of the sun from 0 (noon) to 1
     */
    public void begin(int width, int height, Upscaling upscaling, double seconds, float skyAngle, float[] fogColor) {
        this.cmd = commands.cmd();
        this.scope = null;
        this.phase = Phase.PASSES;
        this.handDepth = false;
        this.fogColor = fogColor;
        this.upscaling = upscaling;
        width = upscaling.scale(width);
        height = upscaling.scale(height);
        if (this.width != width || this.height != height) {
            releaseScreen();
            this.width = width;
            this.height = height;
            isSetUp = false;
        }
        while (!readbacks.isEmpty() && commands.isComplete(readbacks.peek().serial)) {
            VulkanBuffer buffer = readbacks.poll().buffer;
            buffer.invalidate(0, 4);
            values.set("centerDepth", memGetFloat(buffer.mapped));
            freeReadbacks.add(buffer);
        }
        values.set("viewWidth", width);
        values.set("viewHeight", height);
        values.set("aspectRatio", (double) width / height);
        values.update(seconds, skyAngle, settings);
        version++;
        for (int i = 0; i < colors.length; i++) {
            if (colors[i] == null || !settings.clears(i)) continue;
            float[] c = clearColor(i);
            // Programs may read the side that nothing was drawn to yet.
            for (Target side : colors[i].sides) if (side != null) side.clear(cmd, c[0], c[1], c[2], c[3]);
        }
        depth(0).clear(cmd, 1, 0, 0, 0);
        for (PackImageEntry entry : clearedImages()) entry.target.clear(cmd, 0, 0, 0, 0);
        if (!isSetUp) {
            isSetUp = true;
            run("setup");
        }
        run("begin");
    }

    private record PackImageEntry(Target target) {}

    private List<PackImageEntry> clearedImages() {
        List<PackImageEntry> result = new ArrayList<>();
        images.forEach((name, image) -> {
            if (image.clear && imageTargets.containsKey(name)) result.add(new PackImageEntry(imageTargets.get(name)));
        });
        return result;
    }

    public boolean hasShadow() {
        if (dimension.geometry("shadow") == null || !properties.flag("shadow.enabled", true)) return false;
        for (String name : new String[] {"shadowtex0", "shadowtex1", "shadow", "watershadow", "shadowtex0HW", "shadowtex1HW", "shadowcolor", "shadowcolor0", "shadowcolor1"}) {
            if (mentions(name)) return true;
        }
        return false;
    }

    /** How far from the camera the shadow map reaches, in blocks. */
    public float shadowDistance() {
        return settings.number("shadowDistance", 160);
    }

    public void beginShadow() {
        endScope();
        phase = Phase.SHADOW;
        shadowDepth(0).clear(cmd, 1, 0, 0, 0);
        for (int i = 0; i < shadowColors.length; i++) {
            if (!usesShadowColor(i) || !settings.flag("shadowcolor" + i + "Clear", true)) continue;
            float[] c = shadowClear(i);
            shadowColor(i).clear(cmd, c[0], c[1], c[2], c[3]);
        }
    }

    /** Remembers the shadow map before translucent geometry is drawn to it. */
    public void splitShadow() {
        endScope();
        Target.copy(cmd, shadowDepth(0).image, shadowDepth(1).image);
    }

    public void endShadow() {
        endScope();
        for (Target t : shadowDepths) if (t != null) t.generateMips(cmd);
        for (Target t : shadowColors) if (t != null) t.generateMips(cmd);
        phase = Phase.PASSES;
        run("shadowcomp");
    }

    public void beginGeometry() {
        endScope();
        run("prepare");
        phase = Phase.GEOMETRY;
    }

    /** Called when everything opaque except the hand is drawn. */
    public void beforeHand() {
        endScope();
        Target.copy(cmd, depth(0).image, depth(2).image);
    }

    /** Called when everything opaque is drawn. */
    public void beforeTranslucent() {
        endScope();
        hand(false);
        Target.copy(cmd, depth(0).image, depth(1).image);
        phase = Phase.PASSES;
        if (SHOW_PASSES) for (int i = 0; i < 8; i++) if (colors[i] != null) show("solid", i);
        run("deferred");
        phase = Phase.GEOMETRY;
    }

    /**
     * Runs the remaining passes and writes the picture.
     *
     * @param output an image of the size of the window that can be a color attachment and a blit target
     * @param view   a view of its first mip level
     */
    public void finish(VulkanImage output, long view) {
        endScope();
        phase = Phase.PASSES;
        if (mentions("centerDepthSmooth")) readCenterDepth();
        if (SHOW_PASSES) for (int i = 0; i < 8; i++) if (colors[i] != null) show("translucent", i);
        run("composite");
        if (upscaling == Upscaling.OFF) {
            drawPicture(output, view);
            return;
        }
        if (small == null) small = Target.color(ctx, output.format, width, height);
        drawPicture(small.image, small.attachment);
        if (upscaler == null) upscaler = new Upscaler(ctx, compiler, pipelineCache, output.format);
        upscaler.run(cmd, commands, small, output, view);
    }

    /** For finding mistakes: what every pass has drawn, as small pictures from the top left to the bottom right. */
    private static final boolean SHOW_PASSES = Boolean.getBoolean("pyroclast.showPasses");
    private static final int TILES = 6;
    private Target overview;
    private final List<String> shown = new ArrayList<>();
    private boolean isShownLogged;

    private void show(String pass, int buffer) {
        Target from = color(buffer).now();
        if (from.integer || shown.size() == TILES * TILES) return;
        if (overview == null) overview = Target.color(ctx, VK_FORMAT_R8G8B8A8_UNORM, width, height);
        int tile = shown.size();
        int w = width / TILES;
        int h = height / TILES;
        // The pictures of passes are upside down compared with the screen.
        blit(from, overview.image, tile % TILES * w, height - tile / TILES * h - h, w, h);
        from.read(cmd);
        shown.add(pass + ":" + buffer);
    }

    private void drawPicture(VulkanImage output, long view) {
        if (overview != null) {
            if (!isShownLogged) LOGGER.info("Shader pack {}: the pictures show {}", pack.name, shown);
            isShownLogged = true;
            shown.clear();
            blit(overview, output, 0, 0, output.width, output.height);
            return;
        }
        if (dimension.exact("final") != null) {
            for (String name : dimension.passes("final")) if (dimension.exact(name).stages().containsKey(GlslTransformer.Stage.COMPUTE)) dispatch(name);
            if (dimension.exact("final").stages().containsKey(GlslTransformer.Stage.FRAGMENT)) {
                drawFinal(output, view);
                return;
            }
        }
        blit(color(0).now(), output);
    }

    private void drawFinal(VulkanImage output, long view) {
        GpuProgram program = fullscreen("final");
        program.colorFormats = List.of(output.format);
        generateMips(program);
        settle(program);
        Target.attach(cmd, output);
        try (MemoryStack stack = stackPush()) {
            VkRenderingInfo info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
            info.renderArea().extent().set(output.width, output.height);
            info.pColorAttachments(VkRenderingAttachmentInfo.calloc(1, stack).sType$Default().imageView(view)
                    .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL).loadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE).storeOp(VK_ATTACHMENT_STORE_OP_STORE));
            vkCmdBeginRendering(cmd, info);
        }
        viewport(0, 0, output.width, output.height, 0, 1);
        drawFullscreen(program);
        vkCmdEndRendering(cmd);
    }

    private void blit(Target from, VulkanImage to) {
        blit(from, to, 0, 0, to.width, to.height);
    }

    private void blit(Target from, VulkanImage to, int x, int y, int w, int h) {
        from.image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
        to.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
        try (MemoryStack stack = stackPush()) {
            VkImageBlit.Buffer region = VkImageBlit.calloc(1, stack);
            region.srcSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.srcOffsets(1).set(from.image.width, from.image.height, 1);
            region.dstSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.dstOffsets(0).set(x, y, 0);
            region.dstOffsets(1).set(x + w, y + h, 1);
            vkCmdBlitImage(cmd, from.image.handle, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, to.handle, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK_FILTER_LINEAR);
        }
    }

    private void readCenterDepth() {
        VulkanBuffer buffer = freeReadbacks.isEmpty() ? new VulkanBuffer(ctx, 4, VK_BUFFER_USAGE_TRANSFER_DST_BIT, VulkanBuffer.Memory.READBACK) : freeReadbacks.poll();
        VulkanImage image = depth(0).image;
        image.transition(cmd, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
        try (MemoryStack stack = stackPush()) {
            VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
            region.imageSubresource().set(VK_IMAGE_ASPECT_DEPTH_BIT, 0, 0, 1);
            region.imageOffset().set(width / 2, height / 2, 0);
            region.imageExtent().set(1, 1, 1);
            vkCmdCopyImageToBuffer(cmd, image.handle, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, buffer.handle, region);
            VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT).srcAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_HOST_BIT).dstAccessMask(VK_ACCESS_2_HOST_READ_BIT);
            vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(barrier));
        }
        readbacks.add(new Readback(buffer, commands.currentSerial()));
    }

    // ---- passes ----

    /** The color buffers that the passes of the current kind have drawn into so far. */
    private final Set<Integer> drawn = new HashSet<>();

    private void run(String kind) {
        drawn.clear();
        List<String> passes = dimension.passes(kind);
        for (int i = 0; i < passes.size(); ) {
            // composite1, composite1_a and so on belong together: the compute programs run first.
            String base = passes.get(i).replaceFirst("_[a-z]$", "");
            int end = i;
            while (end < passes.size() && passes.get(end).replaceFirst("_[a-z]$", "").equals(base)) end++;
            for (String name : passes.subList(i, end)) if (dimension.exact(name).stages().containsKey(GlslTransformer.Stage.COMPUTE)) dispatch(name);
            for (String name : passes.subList(i, end)) if (dimension.exact(name).stages().containsKey(GlslTransformer.Stage.FRAGMENT)) draw(name);
            i = end;
        }
    }

    private void dispatch(String name) {
        GpuProgram program = compute(name);
        generateMips(program);
        settle(program);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, program.computePipeline());
        program.bind(cmd, commands, version, this, null);
        program.push(cmd, NO_COLOR, NO_IDS, 0, 0);
        int[] groups = {1, 1, 1};
        float[] fixed = vector(program.source.constants().get("workGroups"));
        float[] relative = vector(program.source.constants().get("workGroupsRender"));
        if (fixed != null) {
            for (int i = 0; i < Math.min(3, fixed.length); i++) groups[i] = Math.max(1, (int) fixed[i]);
        } else {
            int[] local = {1, 1, 1};
            Matcher m = LOCAL_SIZE.matcher(program.source.stages().get(GlslTransformer.Stage.COMPUTE).text());
            while (m.find()) local[m.group(1).charAt(0) - 'x'] = Integer.parseInt(m.group(2));
            float x = relative == null ? 1 : relative[0];
            float y = relative == null ? 1 : relative[Math.min(1, relative.length - 1)];
            groups[0] = Math.max(1, (int) Math.ceil(Math.ceil(width * x) / local[0]));
            groups[1] = Math.max(1, (int) Math.ceil(Math.ceil(height * y) / local[1]));
        }
        vkCmdDispatch(cmd, groups[0], groups[1], groups[2]);
        storageBarrier();
    }

    private static float[] vector(String text) {
        if (text == null || text.indexOf('(') < 0) return null;
        String[] parts = text.substring(text.indexOf('(') + 1, text.lastIndexOf(')')).split(",");
        float[] result = new float[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) result[i] = (float) Preprocessor.number(parts[i].strip());
        } catch (NumberFormatException e) {
            return null;
        }
        return result;
    }

    private void draw(String name) {
        GpuProgram program = fullscreen(name);
        boolean shadow = name.startsWith("shadowcomp");
        generateMips(program);
        List<Target> attachments = new ArrayList<>();
        int w = Integer.MAX_VALUE;
        int h = Integer.MAX_VALUE;
        for (int i = 0; i < program.colorFormats.size(); i++) {
            int index = program.source.targets()[i];
            Target target;
            if (shadow) {
                target = program.colorFormats.get(i) == 0 ? null : shadowColor(index);
            } else {
                Pair pair = color(index);
                target = pair.side(1 - pair.current);
                pair.mipsReady[1 - pair.current] = false;
                // Outputs that the program does not write must not lose the picture when the sides change.
                if (!program.translated.outputs().contains(i)) Target.copy(cmd, pair.now().image, target.image);
            }
            attachments.add(target);
            if (target != null) {
                w = Math.min(w, target.image.width);
                h = Math.min(h, target.image.height);
            }
        }
        if (w == Integer.MAX_VALUE) return;
        // Only now, because copying leaves the images in another state.
        settle(program);
        openScope(attachments, null, w, h);
        String scale = properties.get("scale." + name);
        float[] s = {1, 0, 0};
        if (scale != null) {
            String[] parts = scale.split("\\s+");
            for (int i = 0; i < Math.min(3, parts.length); i++) s[i] = Float.parseFloat(parts[i]);
        }
        viewport(s[1] * w, s[2] * h, s[0] * w, s[0] * h, 0, 1);
        drawFullscreen(program);
        vkCmdEndRendering(cmd);
        if (program.writesStorage) storageBarrier();
        if (shadow) return;
        Set<Integer> flipped = new HashSet<>();
        for (int i = 0; i < program.colorFormats.size(); i++) flipped.add(program.source.targets()[i]);
        properties.below("flip." + name + ".").forEach((buffer, text) -> {
            int index = Settings.buffer(buffer);
            if (index < 0) return;
            if (text.equals("true")) flipped.add(index);
            else flipped.remove(index);
        });
        for (int index : flipped) color(index).current ^= 1;
        drawn.addAll(flipped);
        if (SHOW_PASSES) for (int i = 0; i < program.colorFormats.size(); i++) show(name, program.source.targets()[i]);
    }

    private void drawFullscreen(GpuProgram program) {
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, program.pipeline(FULLSCREEN));
        program.bind(cmd, commands, version, this, null);
        program.push(cmd, NO_COLOR, NO_IDS, 0, 0);
        vkCmdDraw(cmd, 4, 1, 0, 0);
    }

    private void generateMips(GpuProgram program) {
        program.source.constants().forEach((name, value) -> {
            if (!name.endsWith("MipmapEnabled") || !value.equals("true")) return;
            int index = Settings.buffer(name.substring(0, name.length() - 13));
            if (index < 0 || color(index).mipsReady[color(index).current]) return;
            Pair pair = color(index);
            pair.now().generateMips(cmd);
            pair.mipsReady[pair.current] = true;
        });
    }

    // ---- end ----

    private void releaseScreen() {
        for (int i = 0; i < colors.length; i++) {
            if (colors[i] != null) colors[i].release();
            colors[i] = null;
        }
        for (int i = 0; i < depths.length; i++) {
            if (depths[i] != null) depths[i].release(commands);
            depths[i] = null;
        }
        if (small != null) small.release(commands);
        small = null;
        imageTargets.values().forEach(t -> t.release(commands));
        imageTargets.clear();
        storage.values().forEach(b -> commands.defer(b::destroy));
        storage.clear();
    }

    /** Frees everything as soon as the GPU no longer needs it. */
    public void close() {
        endScope();
        releaseScreen();
        for (Target t : shadowDepths) if (t != null) t.release(commands);
        for (Target t : shadowColors) if (t != null) t.release(commands);
        if (upscaler != null) upscaler.close(commands);
        textures.close();
        programs.values().forEach(p -> commands.defer(p::destroy));
        readbacks.forEach(r -> commands.defer(r.buffer::destroy));
        freeReadbacks.forEach(b -> commands.defer(b::destroy));
    }
}
