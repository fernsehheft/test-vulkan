package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/**
 * Turns the stages of an OpenGL program from a shader pack, written for any GLSL version, into Vulkan GLSL.
 *
 * <p>Loose uniforms move into one std140 block, resources and stage interfaces get explicit numbers, and the fixed
 * names of old OpenGL are replaced by what the {@link Glue} supplies. The sources must be preprocessed.
 */
public final class GlslTransformer {
    public enum Stage { VERTEX, GEOMETRY, FRAGMENT, COMPUTE }

    public enum Kind { PACK_UNIFORMS, UNIFORM_BUFFER, STORAGE_BUFFER, TEXEL_BUFFER, SAMPLER, IMAGE, PACK_STORAGE }

    /** @param type the GLSL type for samplers and images, otherwise empty */
    public record Resource(String name, Kind kind, String type, int binding) {}

    public record Uniform(String name, GlslType type, int arrayLength, int offset) {}

    /**
     * @param outputs fragment output locations that the program writes
     * @param usesDraw whether the program reads the push constants
     */
    public record Result(Map<Stage, String> sources, List<Uniform> uniforms, int uniformSize, List<Resource> resources, Set<Integer> outputs) {}

    public static final String UNIFORM_BLOCK = "pyro_Uniforms";
    /** Values for each draw call. The size is {@link #DRAW_SIZE}. */
    private static final String DRAW_BLOCK = """
            layout(push_constant) uniform pyro_Draw {
                vec4 pyro_drawEntityColor;
                ivec4 pyro_drawIds;
                float pyro_alphaReference;
                uint pyro_vertexBase;
            };
            """;
    public static final int DRAW_SIZE = 40;

    private static final Set<String> QUALIFIERS = Set.of("uniform", "in", "out", "varying", "attribute", "buffer", "shared", "const", "flat",
            "smooth", "noperspective", "centroid", "invariant", "highp", "mediump", "lowp", "coherent", "volatile", "restrict", "readonly",
            "writeonly", "precise");
    /** Not usable as names in Vulkan GLSL, although OpenGL drivers accept them. */
    private static final Set<String> RESERVED = Set.of("input", "output", "filter", "common", "active", "partition", "half", "fixed", "this",
            "external", "interface", "cast", "resource", "sampler", "samplerShadow", "superp", "namespace", "using", "union", "enum", "template",
            "class", "public", "static", "extern", "inline", "noinline", "typedef", "unsigned", "long", "short", "goto", "sizeof");
    private static final Map<String, Integer> RESERVED_SINCE = Map.ofEntries(Map.entry("sample", 400), Map.entry("patch", 400),
            Map.entry("subroutine", 400), Map.entry("precise", 400), Map.entry("coherent", 420), Map.entry("volatile", 420), Map.entry("restrict", 420),
            Map.entry("readonly", 420), Map.entry("writeonly", 420), Map.entry("buffer", 430), Map.entry("shared", 430),
            Map.entry("flat", 130), Map.entry("smooth", 130), Map.entry("noperspective", 130), Map.entry("uint", 130));
    private static final Map<String, String> FUNCTIONS = Map.ofEntries(Map.entry("texture1D", "texture"), Map.entry("texture2D", "texture"),
            Map.entry("texture3D", "texture"), Map.entry("textureCube", "texture"), Map.entry("texture2DLod", "textureLod"), Map.entry("texture2DLodEXT", "textureLod"),
            Map.entry("texture3DLod", "textureLod"), Map.entry("textureCubeLod", "textureLod"), Map.entry("texture2DProj", "textureProj"),
            Map.entry("texture2DGrad", "textureGrad"), Map.entry("texture2DGradARB", "textureGrad"), Map.entry("texture2DGradEXT", "textureGrad"),
            Map.entry("texture2DOffset", "textureOffset"), Map.entry("texelFetch1D", "texelFetch"), Map.entry("texelFetch2D", "texelFetch"),
            Map.entry("texelFetch3D", "texelFetch"), Map.entry("textureSize2D", "textureSize"), Map.entry("shadow2D", "pyro_shadow2D"),
            Map.entry("shadow2DLod", "pyro_shadow2DLod"), Map.entry("shadow2DProj", "pyro_shadow2DProj"), Map.entry("ftransform", "pyro_ftransform"));
    private static final Map<String, String> BUILT_INS = Map.ofEntries(
            Map.entry("gl_Vertex", "pyro_Vertex"), Map.entry("gl_Color", "pyro_Color"), Map.entry("gl_Normal", "pyro_Normal"),
            Map.entry("gl_MultiTexCoord0", "pyro_TexCoord0"), Map.entry("gl_MultiTexCoord1", "pyro_TexCoord1"), Map.entry("gl_MultiTexCoord2", "pyro_TexCoord2"),
            Map.entry("gl_MultiTexCoord3", "vec4(0.0, 0.0, 0.0, 1.0)"), Map.entry("gl_MultiTexCoord4", "vec4(0.0, 0.0, 0.0, 1.0)"),
            Map.entry("gl_MultiTexCoord5", "vec4(0.0, 0.0, 0.0, 1.0)"), Map.entry("gl_MultiTexCoord6", "vec4(0.0, 0.0, 0.0, 1.0)"),
            Map.entry("gl_MultiTexCoord7", "vec4(0.0, 0.0, 0.0, 1.0)"),
            Map.entry("gl_ModelViewMatrix", "pyro_ModelView"), Map.entry("gl_ProjectionMatrix", "pyro_Projection"),
            Map.entry("gl_ModelViewProjectionMatrix", "(pyro_Projection * pyro_ModelView)"),
            Map.entry("gl_ModelViewMatrixInverse", "inverse(pyro_ModelView)"), Map.entry("gl_ProjectionMatrixInverse", "inverse(pyro_Projection)"),
            Map.entry("gl_ModelViewProjectionMatrixInverse", "inverse(pyro_Projection * pyro_ModelView)"),
            Map.entry("gl_NormalMatrix", "transpose(inverse(mat3(pyro_ModelView)))"), Map.entry("gl_TextureMatrix", "pyro_TextureMatrix"),
            Map.entry("gl_FrontColor", "pyro_FrontColor"), Map.entry("gl_BackColor", "pyro_BackColor"),
            Map.entry("gl_FogFragCoord", "pyro_FogFragCoord"), Map.entry("gl_TexCoord", "pyro_TexCoordArray"), Map.entry("gl_Fog", "pyro_Fog"),
            Map.entry("gl_VertexID", "gl_VertexIndex"), Map.entry("gl_InstanceID", "(gl_InstanceIndex - gl_BaseInstance)"));

    private static final Map<String, String> IMPLICIT = Map.ofEntries(Map.entry("modelViewMatrix", "mat4"), Map.entry("modelViewMatrixInverse", "mat4"),
            Map.entry("projectionMatrix", "mat4"), Map.entry("projectionMatrixInverse", "mat4"), Map.entry("normalMatrix", "mat3"),
            Map.entry("textureMatrix", "mat4"), Map.entry("vaPosition", "vec3"), Map.entry("vaColor", "vec4"), Map.entry("vaNormal", "vec3"),
            Map.entry("vaUV0", "vec2"), Map.entry("vaUV2", "ivec2"));

    private static final String HEADER = "#version 460\n#extension GL_EXT_control_flow_attributes : enable\n";
    private static final String LIBRARY = """
            vec4 pyro_shadow2D(sampler2DShadow s, vec3 p) { return vec4(texture(s, p)); }
            vec4 pyro_shadow2DLod(sampler2DShadow s, vec3 p, float lod) { return vec4(textureLod(s, p, lod)); }
            vec4 pyro_shadow2DProj(sampler2DShadow s, vec4 p) { return vec4(textureProj(s, p)); }
            """;

    private final Glue glue;
    private final boolean alphaTest;
    private final Map<String, Resource> resources = new LinkedHashMap<>();
    private final Map<String, Uniform> uniforms = new LinkedHashMap<>();
    private int uniformEnd;
    private final Set<Integer> outputs = new TreeSet<>();
    /** Locations of what the previous stage hands on. */
    private Map<String, Integer> previous = Map.of();
    private final Set<String> forwarded = new java.util.LinkedHashSet<>();

    private GlslTransformer(Glue glue, boolean alphaTest) {
        this.glue = glue;
        this.alphaTest = alphaTest;
    }

    /** @param alphaTest whether to discard fragments whose first output has an alpha below the draw's reference value */
    public static Result transform(Map<Stage, Preprocessor.Result> stages, Glue glue, boolean alphaTest) {
        GlslTransformer t = new GlslTransformer(glue, alphaTest);
        t.resources.put(UNIFORM_BLOCK, new Resource(UNIFORM_BLOCK, Kind.PACK_UNIFORMS, "", 0));
        for (Glue.Buffer buffer : glue.resources()) t.addBuffer(buffer);
        List<Unit> units = new ArrayList<>();
        for (Stage stage : Stage.values()) {
            Preprocessor.Result source = stages.get(stage);
            if (source != null) units.add(t.new Unit(stage, source, stages.containsKey(Stage.GEOMETRY)));
        }
        // What the fragment stage wants to know about its vertex decides what the vertex stage has to pass on.
        for (Unit unit : units) unit.collectForwarded();
        for (Unit unit : units) unit.translate();
        Map<Stage, String> sources = new LinkedHashMap<>();
        for (Unit unit : units) sources.put(unit.stage, unit.emit());
        return new Result(sources, List.copyOf(t.uniforms.values()), align(t.uniformEnd, 16), List.copyOf(t.resources.values()), t.outputs);
    }

    private static int align(int value, int alignment) {
        return (value + alignment - 1) / alignment * alignment;
    }

    private void addBuffer(Glue.Buffer buffer) {
        resource(buffer.name(), switch (buffer.kind()) {
            case UNIFORM -> Kind.UNIFORM_BUFFER;
            case STORAGE -> Kind.STORAGE_BUFFER;
            case TEXEL -> Kind.TEXEL_BUFFER;
            case TEXTURE -> Kind.SAMPLER;
        }, buffer.kind() == Glue.BufferKind.TEXTURE ? "sampler2D" : "");
    }

    private int resource(String name, Kind kind, String type) {
        return resources.computeIfAbsent(name, n -> new Resource(n, kind, type, resources.size())).binding();
    }

    private Uniform uniform(String name, GlslType type, int arrayLength) {
        // The stages may declare a uniform with different types, for example int and float.
        Uniform known = uniforms.get(name);
        String key = known != null && (known.type != type || known.arrayLength != arrayLength) ? name + ":" + type + arrayLength : name;
        return uniforms.computeIfAbsent(key, k -> {
            int offset = align(uniformEnd, type.alignment(arrayLength > 0));
            uniformEnd = offset + type.size(arrayLength);
            return new Uniform(name, type, arrayLength, offset);
        });
    }

    /** One stage of the program. */
    private final class Unit {
        final Stage stage;
        final int version;
        final boolean hasGeometry;
        final List<List<String>> statements;
        final StringBuilder body = new StringBuilder();
        final StringBuilder interfaces = new StringBuilder();
        /** Uniforms that this stage declares, by their position in the block. */
        final Set<Uniform> used = new HashSet<>();
        final Set<String> declared = new HashSet<>();
        final Map<String, Integer> constants = new HashMap<>();
        final Map<String, Integer> handedOn = new HashMap<>();
        final Map<String, Integer> structures = new HashMap<>();
        /** Every word outside of the declarations of uniforms. */
        final Set<String> mentioned = new HashSet<>();
        int nextLocation;
        int nextOutput;
        boolean pulls;
        String firstOutput;

        Unit(Stage stage, Preprocessor.Result source, boolean hasGeometry) {
            this.stage = stage;
            this.version = source.version();
            this.hasGeometry = hasGeometry;
            List<String> tokens = new ArrayList<>();
            for (String token : Preprocessor.tokenize(source.text())) {
                if (!token.startsWith("//")) tokens.add(token.startsWith("/*") ? " " : token);
            }
            rename(tokens);
            this.statements = split(tokens);
        }

        private boolean isLast() {
            return stage == Stage.GEOMETRY || stage == Stage.VERTEX && !hasGeometry;
        }

        // ---- names ----

        private void rename(List<String> tokens) {
            for (int i = 0; i < tokens.size(); i++) {
                String token = tokens.get(i);
                if (!Preprocessor.isIdentifier(token)) continue;
                int next = skipSpace(tokens, i + 1);
                boolean call = next < tokens.size() && tokens.get(next).equals("(");
                String replacement = null;
                if (token.startsWith("gl_")) replacement = builtIn(tokens, i, token, next);
                else if (call && FUNCTIONS.containsKey(token)) replacement = FUNCTIONS.get(token);
                else if (token.equals("texture") && !call || RESERVED.contains(token)) replacement = "pyro_" + token;
                else if (version < RESERVED_SINCE.getOrDefault(token, 0) && !isOldQualifier(token) && !qualifiesImage(tokens, token, next)) replacement = "pyro_" + token;
                else if (token.equals("EmitVertex") && stage == Stage.GEOMETRY) replacement = "pyro_EmitVertex";
                if (replacement != null) tokens.set(i, replacement);
            }
        }

        /** Extensions make these available in old versions, so they are only names if they are used like one. */
        private boolean isOldQualifier(String token) {
            return version >= 120 && (token.equals("flat") || token.equals("smooth") || token.equals("noperspective") || token.equals("uint"))
                    || version >= 330 && (token.equals("readonly") || token.equals("writeonly"));
        }

        /** "writeonly uniform image3D": an extension makes these words available in every version. */
        private static boolean qualifiesImage(List<String> tokens, String token, int next) {
            return List.of("coherent", "volatile", "restrict", "readonly", "writeonly").contains(token) && next < tokens.size()
                    && (QUALIFIERS.contains(tokens.get(next)) || tokens.get(next).matches("[iu]?image\\w+"));
        }

        private String builtIn(List<String> tokens, int i, String token, int next) {
            if (token.equals("gl_FragColor") && stage == Stage.FRAGMENT) return fragData(0);
            if (token.equals("gl_FragData") && stage == Stage.FRAGMENT) {
                int close = next;
                StringBuilder index = new StringBuilder();
                while (++close < tokens.size() && !tokens.get(close).equals("]")) index.append(tokens.get(close));
                String number = index.toString().strip().replaceAll("[uU]$", "");
                if (!number.matches("\\d+")) throw new ShaderPackException("gl_FragData needs a constant index, not '" + number + "'");
                for (int j = i + 1; j <= close; j++) tokens.set(j, " ");
                return fragData(Integer.parseInt(number));
            }
            if (token.equals("gl_Color") && stage == Stage.FRAGMENT) return legacyVarying("pyro_FrontColor", "vec4", 1);
            if (token.equals("gl_TextureMatrix") && next < tokens.size()) {
                int index = skipSpace(tokens, next + 1);
                boolean first = tokens.get(index).equals("0");
                boolean light = tokens.get(index).equals("1") || tokens.get(index).equals("2");
                int close = skipSpace(tokens, index + 1);
                for (int j = i + 1; j <= close; j++) tokens.set(j, " ");
                // The light map matrix turns 0..240 into texture coordinates.
                return first ? "pyro_TextureMatrix0" : light ? "pyro_LightMatrix" : "mat4(1.0)";
            }
            if (token.equals("gl_FrontColor") || token.equals("gl_BackColor")) return legacyVarying("pyro_FrontColor", "vec4", 1);
            if (token.equals("gl_FogFragCoord")) return legacyVarying("pyro_FogFragCoord", "float", 1);
            if (token.equals("gl_TexCoord")) return legacyVarying("pyro_TexCoordArray", "vec4", 4);
            return BUILT_INS.get(token);
        }

        private String fragData(int index) {
            String name = "pyro_FragData" + index;
            if (declared.add(name)) {
                interfaces.append("layout(location = ").append(index).append(") out vec4 ").append(name).append(";\n");
                outputs.add(index);
                if (index == 0) firstOutput = name;
            }
            return name;
        }

        /** Fixed-function values between the stages; their locations are far behind all others. */
        private String legacyVarying(String name, String type, int count) {
            if (declared.add(name)) {
                int location = switch (name) {
                    case "pyro_FrontColor" -> 24;
                    case "pyro_FogFragCoord" -> 25;
                    default -> 26;
                };
                interfaces.append("layout(location = ").append(location).append(stage == Stage.FRAGMENT ? ") in " : ") out ").append(type).append(' ')
                        .append(name).append(count > 1 ? "[" + count + "]" : "").append(";\n");
            }
            return name;
        }

        // ---- declarations ----

        void collectForwarded() {
            if (stage != Stage.FRAGMENT || hasGeometry) return;
            for (List<String> statement : statements) {
                Declaration d = parse(statement);
                if (d == null || !d.qualifiers.contains("uniform")) continue;
                for (Declarator v : d.declarators) if (glue.vertexValues().containsKey(v.name)) forwarded.add(v.name);
            }
        }

        /** Some packs use these names without a declaration, and mods for shader packs add it. */
        private void declareMissing() {
            Set<String> used = new java.util.HashSet<>();
            Set<String> known = new java.util.HashSet<>();
            for (List<String> statement : statements) {
                used.addAll(statement);
                Declaration d = parse(statement);
                if (d != null && d.declarators != null) for (Declarator v : d.declarators) known.add(v.name);
            }
            IMPLICIT.forEach((name, type) -> {
                if (!used.contains(name) || known.contains(name)) return;
                String expression = glue.uniforms().get(name);
                if (expression == null && stage == Stage.VERTEX) expression = glue.attributes().get(name);
                if (expression != null) global(type, name, expression);
            });
        }

        void translate() {
            declareMissing();
            for (List<String> statement : statements) {
                int start = skipSpace(statement, 0);
                if (start < statement.size() && statement.get(start).equals("struct")) rememberStructure(statement);
                Declaration d = parse(statement);
                if (d == null || !declare(d)) statement.forEach(body::append);
                else body.append("\n".repeat((int) String.join("", statement).chars().filter(c -> c == '\n').count()));
            }
            if (stage == Stage.VERTEX) {
                int location = 20;
                for (String name : forwarded) {
                    String type = forwardedType(name);
                    interfaces.append("layout(location = ").append(location++).append(") flat out ").append(type).append(" pyro_out_").append(name).append(";\n");
                }
            }
            if (stage != Stage.FRAGMENT) previous = handedOn;
        }

        private static String forwardedType(String name) {
            return name.equals("entityColor") ? "vec4" : "int";
        }

        /** Returns false if the statement is no declaration of an interface and stays as it is. */
        private boolean declare(Declaration d) {
            if (d.qualifiers.contains("const")) {
                rememberConstants(d);
                return false;
            }
            if (d.qualifiers.contains("shared")) return false;
            if (d.qualifiers.contains("uniform") || d.qualifiers.contains("buffer")) {
                if (d.block != null) declareBlock(d);
                else for (Declarator v : d.declarators) declareUniform(d, v);
                return true;
            }
            boolean input = d.qualifiers.contains("in") || d.qualifiers.contains("attribute") || d.qualifiers.contains("varying") && stage == Stage.FRAGMENT;
            boolean output = d.qualifiers.contains("out") || d.qualifiers.contains("varying") && stage != Stage.FRAGMENT;
            if (!input && !output) return d.type == null && d.qualifiers.contains("invariant");
            // "layout(triangles) in;" and "layout(local_size_x = 8) in;"
            if (d.type == null) return false;
            if (d.block != null) {
                declareInterfaceBlock(d, input);
                return true;
            }
            for (Declarator v : d.declarators) {
                if (stage == Stage.VERTEX && input) attribute(d.type, v);
                else if (stage == Stage.FRAGMENT && output) fragmentOutput(d, v);
                else varying(d, v, input);
            }
            return true;
        }

        private void rememberConstants(Declaration d) {
            if (!"int".equals(d.type)) return;
            for (Declarator v : d.declarators) {
                if (v.initializer == null) continue;
                Integer value = constant(v.initializer);
                if (value != null) constants.put(v.name, value);
            }
        }

        private Integer constant(String expression) {
            String e = expression.strip();
            if (e.matches("\\d+[uU]?")) return Integer.parseInt(e.replaceAll("[uU]", ""));
            if (constants.containsKey(e)) return constants.get(e);
            StringBuilder resolved = new StringBuilder();
            for (String token : Preprocessor.tokenize(e)) {
                if (Preprocessor.isIdentifier(token)) {
                    if (!constants.containsKey(token)) return null;
                    resolved.append(constants.get(token));
                } else {
                    resolved.append(token);
                }
            }
            // A comparison is the only way to get a number out of a condition.
            for (int i = 0; i <= 256; i++) if (Preprocessor.condition("(" + resolved + ") == " + i, Map.of())) return i;
            return null;
        }

        private int arrayLength(String array) {
            if (array == null) return 0;
            Integer value = constant(array);
            if (value == null) throw new ShaderPackException("Unknown array size '" + array + "'");
            return value;
        }

        private void declareUniform(Declaration d, Declarator v) {
            if (!declared.add("uniform " + v.name)) return;
            String expression = glue.uniforms().get(v.name);
            if (expression != null) {
                global(d.type, v.name, expression);
                return;
            }
            if (glue.vertexValues().containsKey(v.name) && !hasGeometry) {
                if (stage == Stage.VERTEX) {
                    global(d.type, v.name, glue.vertexValues().get(v.name));
                } else if (forwarded.contains(v.name)) {
                    int location = 20 + new ArrayList<>(forwarded).indexOf(v.name);
                    interfaces.append("layout(location = ").append(location).append(") flat in ").append(forwardedType(v.name)).append(" pyro_in_").append(v.name).append(";\n");
                    global(d.type, v.name, "pyro_in_" + v.name);
                }
                return;
            }
            if (d.type.contains("sampler") || d.type.contains("image")) {
                // Packs declare everything everywhere, but the number of textures of a program is limited.
                if (!isUsed(v.name)) return;
                boolean image = d.type.contains("image");
                String name = v.name.equals("pyro_texture") ? "texture" : v.name;
                // Shadow maps are bound with a comparing sampler only if the program asks for it.
                int binding = resource(image ? "image " + name : name, image ? Kind.IMAGE : Kind.SAMPLER, d.type);
                StringBuilder qualifiers = new StringBuilder();
                for (String q : d.qualifiers) if (!q.equals("uniform")) qualifiers.append(q).append(' ');
                String format = image ? imageFormat(d.layout) : "";
                body.append("layout(").append(format.isEmpty() ? "" : format + ", ").append("set = 0, binding = ").append(binding).append(") uniform ")
                        .append(qualifiers).append(d.type).append(' ').append(v.name).append(v.array == null ? "" : "[" + v.array + "]").append(';');
                return;
            }
            GlslType type = GlslType.of(d.type);
            if (type == null) throw new ShaderPackException("Uniform '" + v.name + "' has unsupported type " + d.type);
            used.add(uniform(v.name, type, arrayLength(v.array)));
        }

        private boolean isUsed(String name) {
            if (mentioned.isEmpty()) {
                for (List<String> statement : statements) {
                    Declaration d = parse(statement);
                    if (d == null || d.block != null || !d.qualifiers.contains("uniform")) mentioned.addAll(statement);
                }
            }
            return mentioned.contains(name);
        }

        private static String imageFormat(String layout) {
            if (layout == null) return "";
            for (String part : layout.split(",")) {
                String p = part.strip();
                if (p.matches("(rgba|rg|r)\\d+\\w*|r11f_g11f_b10f|rgb10_a2(ui)?")) return p;
            }
            return "";
        }

        private void global(String type, String name, String expression) {
            if (expression.contains("pyro_pull")) pulls = true;
            body.append(type).append(' ').append(name).append(" = ").append(type).append('(').append(expression).append(");");
        }

        private void declareBlock(Declaration d) {
            boolean storage = d.qualifiers.contains("buffer");
            String slot = "0";
            StringBuilder layout = new StringBuilder();
            if (d.layout != null) {
                for (String part : d.layout.split(",")) {
                    String p = part.strip();
                    if (p.startsWith("binding")) slot = p.substring(p.indexOf('=') + 1).strip();
                    else if (!p.startsWith("set")) layout.append(p).append(", ");
                }
            }
            if (!storage) throw new ShaderPackException("Uniform block '" + d.type + "' is not supported");
            int binding = resource("storage " + slot, Kind.PACK_STORAGE, "");
            StringBuilder qualifiers = new StringBuilder();
            for (String q : d.qualifiers) if (!q.equals("buffer")) qualifiers.append(q).append(' ');
            body.append("layout(").append(layout).append("set = 0, binding = ").append(binding).append(") ").append(qualifiers).append("buffer ")
                    .append(d.type).append(' ').append(d.block).append(d.instance == null ? "" : " " + d.instance).append(';');
        }

        private void attribute(String type, Declarator v) {
            if (!declared.add("in " + v.name)) return;
            String expression = glue.attributes().get(v.name);
            global(type, v.name, expression == null ? "0" : expression);
        }

        private void fragmentOutput(Declaration d, Declarator v) {
            int length = Math.max(1, arrayLength(v.array));
            int location = nextOutput;
            if (d.layout != null) {
                for (String part : d.layout.split(",")) {
                    if (part.strip().startsWith("location")) location = arrayLength(part.substring(part.indexOf('=') + 1));
                }
            }
            nextOutput = location + length;
            for (int i = 0; i < length; i++) outputs.add(location + i);
            if (location == 0 && d.type.equals("vec4")) firstOutput = v.array == null ? v.name : v.name + "[0]";
            body.append("layout(location = ").append(location).append(") out ").append(d.type).append(' ').append(v.name)
                    .append(v.array == null ? "" : "[" + v.array + "]").append(';');
        }

        private void varying(Declaration d, Declarator v, boolean input) {
            if (!declared.add((input ? "in " : "out ") + v.name)) return;
            boolean perVertex = input && stage == Stage.GEOMETRY;
            int length = perVertex || v.array == null ? 1 : arrayLength(v.array);
            GlslType type = GlslType.of(d.type);
            int slots = slots(d.type) * length;
            boolean integer = type != null && !type.isFloat;
            String array = v.array == null ? "" : "[" + v.array + "]";
            Integer location;
            if (input) {
                location = previous.get(v.name);
                if (location == null) {
                    // Undefined in OpenGL, but only an error if the value matters.
                    if (type != null && v.array == null) body.append(d.type).append(' ').append(v.name).append(" = ").append(d.type).append("(0);");
                    else body.append(d.type).append(' ').append(v.name).append(array).append(';');
                    return;
                }
            } else {
                location = nextLocation;
                nextLocation += slots;
                handedOn.put(v.name, location);
            }
            StringBuilder qualifiers = new StringBuilder();
            for (String q : List.of("flat", "smooth", "noperspective", "centroid")) if (d.qualifiers.contains(q)) qualifiers.append(q).append(' ');
            if (integer && !d.qualifiers.contains("flat")) qualifiers.append("flat ");
            body.append("layout(location = ").append(location).append(") ").append(qualifiers).append(input ? "in " : "out ")
                    .append(d.type).append(' ').append(v.name).append(array).append(';');
        }

        /** How many locations a value takes between the stages: one for each column of a matrix and each member of a structure. */
        private int slots(String type) {
            if (type.matches("mat[234](x[234])?")) return type.charAt(3) - '0';
            return structures.getOrDefault(type, 1);
        }

        /** Remembers the size of "struct Name { ... };". */
        private void rememberStructure(List<String> statement) {
            int name = skipSpace(statement, skipSpace(statement, 0) + 1);
            int open = statement.indexOf("{");
            int close = statement.lastIndexOf("}");
            if (open <= name || close < open) return;
            int slots = 0;
            for (List<String> member : split(statement.subList(open + 1, close))) {
                Declaration m = parseMember(member);
                if (m != null) for (Declarator v : m.declarators) slots += slots(m.type) * Math.max(1, arrayLength(v.array));
            }
            structures.put(statement.get(name), Math.max(1, slots));
        }

        private void declareInterfaceBlock(Declaration d, boolean input) {
            int slots = 0;
            List<String> inner = Preprocessor.tokenize(d.block.substring(1, d.block.length() - 1));
            for (List<String> member : split(inner)) {
                Declaration m = parseMember(member);
                if (m == null) continue;
                for (Declarator v : m.declarators) slots += slots(m.type) * Math.max(1, arrayLength(v.array));
            }
            Integer location = input ? previous.get("block " + d.type) : Integer.valueOf(nextLocation);
            if (location == null) throw new ShaderPackException("Input block '" + d.type + "' is not written by the previous stage");
            if (!input) {
                handedOn.put("block " + d.type, location);
                nextLocation += slots;
            }
            body.append("layout(location = ").append(location).append(") ").append(input ? "in " : "out ").append(d.type).append(' ').append(d.block)
                    .append(d.instance == null ? "" : " " + d.instance).append(';');
        }

        // ---- output ----

        String emit() {
            StringBuilder out = new StringBuilder(HEADER);
            out.append(DRAW_BLOCK);
            String fog = body.indexOf("pyro_Fog") >= 0 ? fog() : "";
            if (!used.isEmpty() || !fog.isEmpty()) {
                out.append("layout(std140, set = 0, binding = 0) uniform ").append(UNIFORM_BLOCK).append(" {\n");
                for (Uniform u : uniforms.values()) {
                    String name = blockName(u);
                    out.append("    layout(offset = ").append(u.offset).append(") ").append(u.type.glsl).append(' ').append(name)
                            .append(u.arrayLength > 0 ? "[" + u.arrayLength + "]" : "").append(";\n");
                }
                out.append("};\n");
            }
            if (stage != Stage.COMPUTE) {
                out.append(bindings(glue.common()));
                out.append("#define pyro_LightMatrix mat4(0.00390625,0.0,0.0,0.0, 0.0,0.00390625,0.0,0.0, 0.0,0.0,0.00390625,0.0, 0.03125,0.03125,0.03125,1.0)\n");
            }
            if (stage == Stage.VERTEX) {
                out.append(bindings(glue.vertex()));
                if (pulls) {
                    glue.pulledResources().forEach(GlslTransformer.this::addBuffer);
                    out.append(bindings(glue.pulled()));
                }
                out.append("vec4 pyro_ftransform() { return pyro_Projection * (pyro_ModelView * pyro_Vertex); }\n");
            }
            out.append(fog);
            out.append(LIBRARY).append(interfaces);
            if (stage == Stage.GEOMETRY) {
                out.append("void pyro_EmitVertex() { gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5; EmitVertex(); }\n");
            }
            out.append("#line 1\n");

            String text = body.toString();
            boolean fixDepth = stage == Stage.VERTEX && !hasGeometry;
            boolean testAlpha = stage == Stage.FRAGMENT && alphaTest && firstOutput != null;
            if (stage == Stage.VERTEX || testAlpha) {
                String renamed = text.replaceFirst("\\bvoid\\s+main\\s*\\(\\s*(void)?\\s*\\)", (fixDepth && glue != Glue.FULLSCREEN ? "invariant gl_Position;" : "") + "void pyro_main()");
                if (renamed.equals(text)) throw new ShaderPackException("The " + stage + " stage has no main function");
                out.append(renamed).append("\nvoid main() {\n    pyro_main();\n");
                if (stage == Stage.VERTEX) {
                    for (String name : forwarded) out.append("    pyro_out_").append(name).append(" = ").append(forwardedType(name)).append('(').append(glue.vertexValues().get(name)).append(");\n");
                }
                if (fixDepth) out.append("    gl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n");
                if (testAlpha) out.append("    if (!(").append(firstOutput).append(".a > pyro_alphaReference)) discard;\n");
                out.append("}\n");
            } else {
                out.append(text);
            }
            return out.toString();
        }

        /** What old OpenGL knows about the fog, from the values of this frame. */
        private String fog() {
            String start = blockName(uniform("fogStart", GlslType.FLOAT, 0));
            String end = blockName(uniform("fogEnd", GlslType.FLOAT, 0));
            return "struct pyro_FogParameters { vec4 color; float density; float start; float end; float scale; };\n"
                    + "pyro_FogParameters pyro_Fog = pyro_FogParameters(vec4(" + blockName(uniform("fogColor", GlslType.VEC3, 0)) + ", 1.0), "
                    + blockName(uniform("fogDensity", GlslType.FLOAT, 0)) + ", " + start + ", " + end + ", 1.0 / max(" + end + " - " + start + ", 0.0001));\n";
        }

        /** Values that this stage does not declare itself must not take a name away from it. */
        private String blockName(Uniform uniform) {
            return used.contains(uniform) ? uniform.name : "pyro_unused" + new ArrayList<>(uniforms.values()).indexOf(uniform);
        }

        private String bindings(String text) {
            for (Resource r : resources.values()) text = text.replace("@" + r.name + "@", "set = 0, binding = " + r.binding);
            return text;
        }
    }

    // ---- parsing ----

    private record Declarator(String name, String array, String initializer) {}

    /**
     * @param type  the type, or the name of a block, or null for statements that only consist of qualifiers
     * @param block the members of a block including the braces, or null
     */
    private record Declaration(String layout, List<String> qualifiers, String type, List<Declarator> declarators, String block, String instance) {}

    private static int skipSpace(List<String> tokens, int i) {
        while (i < tokens.size() && Preprocessor.isSpace(tokens.get(i))) i++;
        return i;
    }

    /** Splits into statements that end in a semicolon and functions that end in a brace. */
    private static List<List<String>> split(List<String> tokens) {
        List<List<String>> result = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int depth = 0;
        String first = null;
        boolean isFunction = false;
        for (String token : tokens) {
            current.add(token);
            if (first == null && !Preprocessor.isSpace(token)) first = token;
            switch (token) {
                case "{" -> {
                    if (depth == 0) isFunction = lastBefore(current).equals(")");
                    depth++;
                }
                case "(", "[" -> depth++;
                case ")", "]", "}" -> depth--;
                default -> { }
            }
            if (depth == 0 && (token.equals(";") || token.equals("}") && isFunction)) {
                result.add(current);
                current = new ArrayList<>();
                first = null;
                isFunction = false;
            }
        }
        if (!current.isEmpty()) result.add(current);
        return result;
    }

    private static String lastBefore(List<String> tokens) {
        int i = tokens.size() - 2;
        while (i >= 0 && Preprocessor.isSpace(tokens.get(i))) i--;
        return i < 0 ? "" : tokens.get(i);
    }

    private static Declaration parseMember(List<String> statement) {
        List<String> marked = new ArrayList<>(List.of("in", " "));
        marked.addAll(statement);
        return parse(marked);
    }

    /** Parses a declaration that starts with a qualifier. Returns null for everything else. */
    private static Declaration parse(List<String> statement) {
        List<String> t = new ArrayList<>();
        for (String token : statement) if (!Preprocessor.isSpace(token)) t.add(token);
        if (t.isEmpty() || !t.get(t.size() - 1).equals(";")) return null;
        int[] at = {0};
        BooleanSupplier more = () -> at[0] < t.size() - 1;
        List<String> qualifiers = new ArrayList<>();
        StringBuilder layout = null;
        while (more.getAsBoolean()) {
            String token = t.get(at[0]);
            if (token.equals("layout")) {
                if (layout == null) layout = new StringBuilder();
                else layout.append(", ");
                at[0] += 2;
                int depth = 1;
                while (more.getAsBoolean()) {
                    String part = t.get(at[0]++);
                    if (part.equals("(")) depth++;
                    if (part.equals(")") && --depth == 0) break;
                    layout.append(part);
                }
            } else if (QUALIFIERS.contains(token)) {
                qualifiers.add(token);
                at[0]++;
            } else {
                break;
            }
        }
        if (qualifiers.isEmpty()) return null;
        String layoutText = layout == null ? null : layout.toString();
        if (!more.getAsBoolean()) return new Declaration(layoutText, qualifiers, null, List.of(), null, null);
        String type = t.get(at[0]++);
        if (more.getAsBoolean() && t.get(at[0]).equals("{")) {
            StringBuilder block = new StringBuilder();
            int depth = 0;
            while (more.getAsBoolean()) {
                String part = t.get(at[0]++);
                block.append(part).append(' ');
                if (part.equals("{")) depth++;
                if (part.equals("}") && --depth == 0) break;
            }
            StringBuilder instance = new StringBuilder();
            while (more.getAsBoolean()) instance.append(t.get(at[0]++));
            return new Declaration(layoutText, qualifiers, type, List.of(), block.toString().strip(), instance.length() == 0 ? null : instance.toString());
        }
        String typeArray = null;
        if (more.getAsBoolean() && t.get(at[0]).equals("[")) typeArray = bracket(t, at);
        List<Declarator> declarators = new ArrayList<>();
        while (more.getAsBoolean()) {
            String name = t.get(at[0]++);
            if (!Preprocessor.isIdentifier(name)) return null;
            String array = typeArray;
            if (more.getAsBoolean() && t.get(at[0]).equals("[")) array = bracket(t, at);
            StringBuilder initializer = null;
            if (more.getAsBoolean() && t.get(at[0]).equals("=")) {
                at[0]++;
                initializer = new StringBuilder();
                int depth = 0;
                while (more.getAsBoolean()) {
                    String part = t.get(at[0]);
                    if (depth == 0 && part.equals(",")) break;
                    if (part.equals("(") || part.equals("{") || part.equals("[")) depth++;
                    if (part.equals(")") || part.equals("}") || part.equals("]")) depth--;
                    initializer.append(part);
                    at[0]++;
                }
            }
            declarators.add(new Declarator(name, array, initializer == null ? null : initializer.toString()));
            if (more.getAsBoolean() && !t.get(at[0]++).equals(",")) return null;
        }
        return new Declaration(layoutText, qualifiers, type, declarators, null, null);
    }

    private static String bracket(List<String> t, int[] at) {
        StringBuilder text = new StringBuilder();
        at[0]++;
        int depth = 1;
        while (at[0] < t.size()) {
            String part = t.get(at[0]++);
            if (part.equals("[")) depth++;
            if (part.equals("]") && --depth == 0) break;
            text.append(part);
        }
        return text.toString();
    }
}
