package io.github.fernsehheft.pyroclast.core.gl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites a desktop OpenGL vertex and fragment shader pair (GLSL 1.10 and newer,
 * as written by Minecraft, resource packs and mods) into Vulkan GLSL.
 *
 * <p>Loose uniforms move into one std140 block that both stages share, samplers
 * and stage inputs and outputs get explicit bindings, and clip space depth is
 * converted from [-w, w] to [0, w]. Images keep OpenGL's bottom-up row order, so
 * no Y flip is needed here.
 */
public final class GlslTranslator {
	/** Everything lives in descriptor set 0: the uniform block first, then the samplers. */
	public static final int UNIFORM_BINDING = 0;
	public static final int FIRST_SAMPLER_BINDING = 1;
	/** Uniform blocks of the shaders themselves. */
	public static final int FIRST_BLOCK_BINDING = 32;

	/** A member of the shared uniform block. {@code arrayLength} is 0 for non-arrays. */
	public record Uniform(String name, UniformType type, int arrayLength, int offset) {
		public int size() {
			return type.size(arrayLength);
		}
	}

	public record Sampler(String name, String type, int binding) {
		boolean isBuffer() {
			return type.endsWith("Buffer");
		}

		boolean isArray() {
			return type.endsWith("Array");
		}

		boolean isVolume() {
			return type.endsWith("3D");
		}
	}

	/** A uniform block of the shader, filled from a uniform buffer. */
	public record Block(String name, int binding, int size, int defaultPoint) {}

	/**
	 * Vertex shader outputs to write to buffers.
	 *
	 * @param interleaved whether all go to one buffer, or each to its own
	 */
	public record Feedback(List<String> outputs, boolean interleaved) {}

	public record Attribute(String name, String type, int location) {
		public int slots() {
			UniformType known = UniformType.byName(type);
			return known == null ? 1 : known.columns;
		}

		public boolean integer() {
			return type.startsWith("i") || type.startsWith("u");
		}
	}

	/**
	 * @param instanceLocation vertex attribute that replaces the per-instance
	 *                         uniform, or -1 when the shader does not use it
	 */
	public record Result(String vertex, String fragment, List<Uniform> uniforms, int uniformSize,
						 List<Sampler> samplers, List<Block> blocks, List<Attribute> attributes, int instanceLocation, int[] feedbackStrides) {}

	public static final class TranslationException extends Exception {
		public TranslationException(String message) {
			super(message);
		}
	}

	private record Declaration(String qualifiers, String type, String name, int arrayLength, String initializer, int location) {}

	private static final Pattern STORAGE = Pattern.compile(
		"^((?:(?:layout\\s*\\([^)]*\\)|flat|smooth|noperspective|centroid|invariant|highp|mediump|lowp)\\s+|layout\\s*\\([^)]*\\)\\s*)*)"
			+ "(uniform|in|out|attribute|varying)\\s+((?:(?:highp|mediump|lowp|flat|smooth|noperspective|centroid)\\s+)*)(\\w+)\\s*(.*)$",
		Pattern.DOTALL);
	private static final Pattern DECLARATOR = Pattern.compile("^(\\w+)\\s*(?:\\[\\s*(\\w+)\\s*])?\\s*(?:=\\s*(.*))?$", Pattern.DOTALL);
	private static final Pattern FIXED_INPUT = Pattern.compile("layout\\s*\\([^)]*\\blocation\\s*=\\s*(\\d+)[^)]*\\)\\s*in\\s+(mat)?");
	private static final Pattern OUTPUT = Pattern.compile("\\b(?:out|varying)\\s+(?:(?:highp|mediump|lowp)\\s+)?(\\w+)\\s+(\\w+(?:\\s*,\\s*\\w+)*)\\s*;");
	private static final Pattern LOCATION = Pattern.compile("\\blocation\\s*=\\s*(\\d+)");
	private static final Pattern BINDING = Pattern.compile("\\bbinding\\s*=\\s*(\\d+)");
	private static final Pattern BLOCK_BODY = Pattern.compile("^\\{(.*)}\\s*(\\w+)?\\s*$", Pattern.DOTALL);
	private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)");
	private static final Pattern DEFINE_INT = Pattern.compile("^#\\s*define\\s+(\\w+)\\s+\\(?(\\d+)\\)?\\s*$");
	private static final Pattern VERSION = Pattern.compile("(?m)^\\s*#\\s*version\\s+(\\d+).*$");
	/** Identifiers that are legal in GLSL 1.50 but reserved in 4.50. */
	private static final Pattern RESERVED = Pattern.compile(
		"\\b(sample|patch|buffer|shared|coherent|volatile|restrict|readonly|writeonly|precise|subroutine|resource)\\b");

	private final Map<String, Integer> attributeLocations;
	private final String instanceUniform;
	private final Map<String, Uniform> uniforms = new LinkedHashMap<>();
	private final Map<String, Sampler> samplers = new LinkedHashMap<>();
	private final Map<String, Integer> varyings = new HashMap<>();
	private final List<Attribute> attributes = new ArrayList<>();
	private final Map<String, Block> blocks = new LinkedHashMap<>();
	private final Map<String, Integer> outputLocations;
	private final Map<String, String> feedbackLayouts = new HashMap<>();
	private final Feedback feedback;
	private int[] feedbackStrides = {};
	private int reservedAttributes;
	private int uniformEnd;
	private int nextVarying;
	private int instanceLocation = -1;

	private GlslTranslator(Map<String, Integer> attributeLocations, Map<String, Integer> outputLocations, String instanceUniform, Feedback feedback) {
		this.attributeLocations = attributeLocations;
		this.outputLocations = outputLocations;
		this.feedback = feedback;
		this.instanceUniform = instanceUniform;
	}

	/**
	 * @param attributeLocations locations fixed by glBindAttribLocation
	 * @param instanceUniform    a vec3 uniform to turn into a per-instance vertex
	 *                           attribute so many draws can be batched, or null
	 */
	public static Result translate(String vertex, String fragment, Map<String, Integer> attributeLocations,
								   String instanceUniform) throws TranslationException {
		return translate(vertex, fragment, attributeLocations, Map.of(), instanceUniform, null);
	}

	/**
	 * @param fragment        may be null when only the feedback of the vertex shader matters
	 * @param outputLocations locations fixed by glBindFragDataLocation
	 * @param feedback        or null
	 */
	public static Result translate(String vertex, String fragment, Map<String, Integer> attributeLocations, Map<String, Integer> outputLocations,
								   String instanceUniform, Feedback feedback) throws TranslationException {
		GlslTranslator t = new GlslTranslator(attributeLocations, outputLocations, instanceUniform, feedback);
		Matcher fixed = FIXED_INPUT.matcher(stripComments(vertex));
		while (fixed.find()) t.reservedAttributes = Math.max(t.reservedAttributes, Integer.parseInt(fixed.group(1)) + (fixed.group(2) != null ? 4 : 1));
		if (feedback != null) t.layOutFeedback(stripComments(vertex));
		Stage vs = t.parse(vertex, true);
		Stage fs = fragment == null ? null : t.parse(fragment, false);
		return new Result(t.emit(vs), fs == null ? null : t.emit(fs), List.copyOf(t.uniforms.values()), align(t.uniformEnd, 16),
			List.copyOf(t.samplers.values()), List.copyOf(t.blocks.values()), List.copyOf(t.attributes), t.instanceLocation, t.feedbackStrides);
	}

	private void layOutFeedback(String vertex) throws TranslationException {
		Map<String, UniformType> types = new HashMap<>();
		Matcher output = OUTPUT.matcher(vertex);
		while (output.find()) {
			UniformType type = UniformType.byName(output.group(1));
			if (type != null) {
				for (String name : output.group(2).split(",")) types.put(name.strip(), type);
			}
		}
		List<Integer> strides = new ArrayList<>();
		List<String> buffers = new ArrayList<>();
		int offset = 0;
		for (String name : feedback.outputs) {
			if (name.startsWith("gl_SkipComponents")) {
				offset += 4 * Integer.parseInt(name.substring("gl_SkipComponents".length()));
				continue;
			}
			if (name.equals("gl_NextBuffer")) {
				strides.add(offset);
				offset = 0;
				continue;
			}
			UniformType type = types.get(name);
			if (type == null) throw new TranslationException("Cannot capture output '" + name + "'");
			feedbackLayouts.put(name, ", xfb_buffer=" + strides.size() + ", xfb_offset=" + offset);
			buffers.add(name);
			offset += 4 * type.columns * type.rows;
			if (!feedback.interleaved) {
				strides.add(offset);
				offset = 0;
			}
		}
		if (feedback.interleaved) strides.add(offset);
		feedbackStrides = strides.stream().mapToInt(i -> i).toArray();
		for (String name : buffers) {
			String layout = feedbackLayouts.get(name);
			int buffer = Integer.parseInt(layout.substring(layout.indexOf('=') + 1, layout.indexOf(',', 2)));
			feedbackLayouts.put(name, layout + ", xfb_stride=" + feedbackStrides[buffer]);
		}
	}

	private final class Stage {
		final boolean isVertex;
		final StringBuilder body = new StringBuilder();
		final java.util.Set<String> used = new java.util.HashSet<>();
		final Map<String, Integer> constants = new HashMap<>();
		int nextOutput;
		boolean legacyOutput;

		Stage(boolean isVertex) {
			this.isVertex = isVertex;
		}
	}

	private Stage parse(String source, boolean isVertex) throws TranslationException {
		Stage stage = new Stage(isVertex);
		String text = stripComments(source);
		Matcher version = VERSION.matcher(text);
		boolean legacy = !version.find() || Integer.parseInt(version.group(1)) < 130;
		text = RESERVED.matcher(text).replaceAll("pyro_$1");
		text = text.replaceAll("\\bgl_VertexID\\b", "gl_VertexIndex").replaceAll("\\bgl_InstanceID\\b", "gl_InstanceIndex");
		if (legacy) {
			if (!isVertex && text.contains("gl_FragColor")) {
				text = text.replaceAll("\\bgl_FragColor\\b", "pyro_FragColor");
				stage.legacyOutput = true;
			}
		}
		text = text.replaceAll("\\btexture2D(Lod|Proj|Grad|LodOffset|Offset)?\\b", "texture$1");
		for (String statement : split(text)) {
			String trimmed = statement.strip();
			if (trimmed.startsWith("#")) {
				directive(stage, trimmed);
				continue;
			}
			String declaration = trimmed.endsWith(";") ? trimmed.substring(0, trimmed.length() - 1).strip() : trimmed;
			Matcher m = STORAGE.matcher(declaration);
			if (!trimmed.endsWith(";") || !m.matches()) {
				stage.body.append(statement);
				continue;
			}
			if (m.group(5).startsWith("{")) {
				block(stage, m.group(1), m.group(2), m.group(4), m.group(5));
				continue;
			}
			if (m.group(5).startsWith("gl_")) {
				// A built-in variable declared again. Only the promise about its depth has a meaning in Vulkan.
				if (m.group(1).contains("depth_")) stage.body.append(statement);
				continue;
			}
			Matcher fixed = LOCATION.matcher(m.group(1));
			int location = fixed.find() ? Integer.parseInt(fixed.group(1)) : -1;
			String qualifiers = (m.group(1) + " " + m.group(3)).replaceAll("layout\\s*\\([^)]*\\)", "")
				.replaceAll("\\b(highp|mediump|lowp|invariant)\\b", "").strip();
			for (Declaration d : declarators(stage, qualifiers, m.group(4), m.group(5), location)) {
				declare(stage, m.group(2), d);
			}
			// Keep the line count so compiler messages still point at the source.
			stage.body.append("\n".repeat((int) statement.chars().filter(c -> c == '\n').count()));
		}
		return stage;
	}

	private void block(Stage stage, String qualifiers, String storage, String name, String rest) throws TranslationException {
		Matcher m = BLOCK_BODY.matcher(rest);
		if (!m.matches()) throw new TranslationException("Interface block '" + name + "' is not supported");
		if (storage.equals("uniform")) {
			int size = 0;
			for (String member : m.group(1).split(";")) {
				if (member.isBlank()) continue;
				String[] words = member.strip().replaceAll("layout\\s*\\([^)]*\\)|\\b(highp|mediump|lowp)\\b", "").strip().split("\\s+", 2);
				UniformType type = UniformType.byName(words[0]);
				if (type == null || words.length < 2) { // A structure: whoever fills the buffer knows its size.
					size = 0;
					break;
				}
				for (Declaration d : declarators(stage, "", words[0], words[1], -1)) {
					size = align(size, type.alignment(d.arrayLength > 0)) + type.size(d.arrayLength);
				}
			}
			Matcher fixed = BINDING.matcher(qualifiers);
			int point = fixed.find() ? Integer.parseInt(fixed.group(1)) : 0;
			int blockSize = align(size, 16);
			Block block = blocks.computeIfAbsent(name, n -> new Block(n, FIRST_BLOCK_BINDING + blocks.size(), blockSize, point));
			stage.body.append("layout(std140").append(qualifiers.contains("row_major") ? ", row_major" : "").append(", set=0, binding=")
				.append(block.binding).append(") uniform ");
		} else {
			boolean input = !storage.equals("out");
			if (stage.isVertex == input) throw new TranslationException("Interface block '" + name + "' is not supported");
			int slots = 0;
			for (String member : m.group(1).split(";")) {
				String[] words = member.strip().replaceAll("\\b(highp|mediump|lowp|flat|smooth|noperspective|centroid)\\b", "").strip().split("\\s+", 2);
				if (words.length < 2) continue;
				for (Declaration d : declarators(stage, "", words[0], words[1], -1)) slots += slots(d);
			}
			Integer location = nextVarying;
			if (input) {
				location = varyings.get("{" + name);
				if (location == null) throw new TranslationException("Block '" + name + "' is not written by the vertex shader");
			} else {
				varyings.put("{" + name, nextVarying);
				nextVarying += slots;
			}
			stage.body.append("layout(location=").append(location).append(") ").append(storage).append(' ');
		}
		stage.body.append(name).append(' ').append(rest).append(";");
	}

	private static void directive(Stage stage, String line) {
		// Whatever precedes the directive on its line may have been rewritten without a line break.
		int length = stage.body.length();
		if (length > 0 && stage.body.charAt(length - 1) != '\n') stage.body.append('\n');
		if (line.matches("(?s)#\\s*(version|extension).*")) {
			stage.body.append('\n');
			return;
		}
		Matcher define = DEFINE_INT.matcher(line);
		if (define.matches()) stage.constants.put(define.group(1), Integer.parseInt(define.group(2)));
		stage.body.append(line).append('\n');
	}

	private static List<Declaration> declarators(Stage stage, String qualifiers, String type, String rest, int location)
		throws TranslationException {
		List<Declaration> result = new ArrayList<>();
		String typeArray = null;
		if (rest.startsWith("[")) { // "uniform float[4] name"
			int end = rest.indexOf(']');
			typeArray = rest.substring(1, end).strip();
			rest = rest.substring(end + 1).strip();
		}
		for (String part : splitTopLevel(rest)) {
			Matcher m = DECLARATOR.matcher(part.strip());
			if (!m.matches()) throw new TranslationException("Cannot parse declaration '" + type + " " + part.strip() + "'");
			String size = m.group(2) != null ? m.group(2) : typeArray;
			result.add(new Declaration(qualifiers, type, m.group(1), size == null ? 0 : arraySize(stage, size), m.group(3), location));
		}
		return result;
	}

	private static int arraySize(Stage stage, String size) throws TranslationException {
		if (size.matches("\\d+")) return Integer.parseInt(size);
		Integer constant = stage.constants.get(size);
		if (constant == null) throw new TranslationException("Unknown array size '" + size + "'");
		return constant;
	}

	private void declare(Stage stage, String storage, Declaration d) throws TranslationException {
		if (storage.equals("uniform")) {
			if (d.type.contains("sampler") || d.type.contains("image")) {
				if (!d.type.matches("[iu]?sampler(2D|2DArray|3D|Buffer)")) throw new TranslationException("Uniform '" + d.name + "' has unsupported type " + d.type);
				Sampler sampler = samplers.computeIfAbsent(d.name, n -> new Sampler(n, d.type, FIRST_SAMPLER_BINDING + samplers.size()));
				stage.body.append("layout(set=0, binding=").append(sampler.binding)
					.append(") uniform ").append(d.type).append(' ').append(d.name).append(';');
			} else if (stage.isVertex && d.name.equals(instanceUniform) && d.type.equals("vec3") && d.arrayLength == 0) {
				instanceLocation = freeAttribute(1);
				stage.body.append("layout(location=").append(instanceLocation).append(") in vec3 ").append(d.name).append(';');
			} else {
				addUniform(d);
				stage.used.add(d.name);
			}
			return;
		}
		boolean input = storage.equals("in") || storage.equals("attribute") || storage.equals("varying") && !stage.isVertex;
		int slots = slots(d);
		String array = d.arrayLength > 0 ? "[" + d.arrayLength + "]" : "";
		if (stage.isVertex && input) {
			Integer bound = attributeLocations.get(d.name);
			int location = d.location >= 0 ? d.location : bound != null ? bound : freeAttribute(slots);
			attributes.add(new Attribute(d.name, d.type, location));
			stage.body.append("layout(location=").append(location).append(") in ");
		} else if (stage.isVertex) {
			// Outputs and inputs with a fixed location match by it and may have different names.
			varyings.put(d.location >= 0 ? "#" + d.location : d.name, nextVarying);
			stage.body.append("layout(location=").append(nextVarying).append(feedbackLayouts.getOrDefault(d.name, "")).append(") ")
				.append(d.qualifiers).append(" out ");
			nextVarying += slots;
		} else if (input) {
			Integer location = varyings.get(d.location >= 0 ? "#" + d.location : d.name);
			if (location == null) {
				// OpenGL allows an input the vertex stage never writes as long as its value does not matter.
				if (d.arrayLength > 0) throw new TranslationException("Input '" + d.name + "' is not written by the vertex shader");
				stage.body.append(d.type).append(' ').append(d.name).append(" = ").append(d.type).append("(0);");
				return;
			}
			stage.body.append("layout(location=").append(location).append(") ").append(d.qualifiers).append(" in ");
		} else {
			int location = d.location >= 0 ? d.location : outputLocations.getOrDefault(d.name, stage.nextOutput);
			stage.body.append("layout(location=").append(location).append(") out ");
			stage.nextOutput = Math.max(stage.nextOutput, location + slots);
		}
		stage.body.append(d.type).append(' ').append(d.name).append(array).append(';');
	}

	private static int slots(Declaration d) {
		UniformType type = UniformType.byName(d.type);
		return (type == null ? 1 : type.columns) * Math.max(1, d.arrayLength);
	}

	private int freeAttribute(int slots) {
		int location = reservedAttributes;
		for (int used : attributeLocations.values()) location = Math.max(location, used + 1);
		for (Attribute used : attributes) location = Math.max(location, used.location + used.slots());
		if (instanceLocation >= 0) location = Math.max(location, instanceLocation + 1);
		return location;
	}

	private void addUniform(Declaration d) throws TranslationException {
		UniformType type = UniformType.byName(d.type);
		if (type == null) throw new TranslationException("Uniform '" + d.name + "' has unsupported type " + d.type);
		Uniform existing = uniforms.get(d.name);
		if (existing != null) {
			if (existing.type != type || existing.arrayLength != d.arrayLength) {
				throw new TranslationException("Uniform '" + d.name + "' is declared differently in the two stages");
			}
			return;
		}
		int offset = align(uniformEnd, type.alignment(d.arrayLength > 0));
		uniforms.put(d.name, new Uniform(d.name, type, d.arrayLength, offset));
		uniformEnd = offset + type.size(d.arrayLength);
	}

	private String emit(Stage stage) throws TranslationException {
		StringBuilder out = new StringBuilder("#version 450\n");
		if (stage.isVertex && !feedbackLayouts.isEmpty()) out.append("#extension GL_ARB_enhanced_layouts : enable\n");
		if (!stage.used.isEmpty()) {
			out.append("layout(std140, set=0, binding=").append(UNIFORM_BINDING).append(") uniform PyroUniforms {\n");
			for (Uniform u : uniforms.values()) {
				// Members this stage never declared could clash with its own names.
				String name = stage.used.contains(u.name) ? u.name : "pyro_unused_" + u.name;
				out.append("  layout(offset=").append(u.offset).append(") ").append(u.type.glsl()).append(' ').append(name);
				if (u.arrayLength > 0) out.append('[').append(u.arrayLength).append(']');
				out.append(";\n");
			}
			out.append("};\n");
		}
		if (stage.legacyOutput) out.append("layout(location=0) out vec4 pyro_FragColor;\n");
		out.append("#line 1\n");
		if (!stage.isVertex) return out.append(stage.body).toString();

		Matcher main = MAIN.matcher(stage.body);
		if (!main.find()) throw new TranslationException("Vertex shader has no main function");
		return out.append(main.replaceFirst("void pyro_main()"))
			.append("\nvoid main() {\n\tgl_PointSize = 1.0;\n\tpyro_main();\n\tgl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n}\n").toString();
	}

	static int align(int value, int alignment) {
		return (value + alignment - 1) / alignment * alignment;
	}

	private static String stripComments(String s) {
		StringBuilder out = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
			if (c == '/' && next == '/') {
				while (i < s.length() && s.charAt(i) != '\n') i++;
				if (i < s.length()) out.append('\n');
			} else if (c == '/' && next == '*') {
				i += 2;
				while (i < s.length() && !(s.charAt(i) == '*' && i + 1 < s.length() && s.charAt(i + 1) == '/')) {
					if (s.charAt(i) == '\n') out.append('\n');
					i++;
				}
				i++;
				out.append(' ');
			} else if (c != '\r' && c != 0) {
				out.append(c);
			}
		}
		return out.toString();
	}

	/** Splits into preprocessor lines, statements ending in ';' and function definitions ending in '}'. */
	private static List<String> split(String s) {
		List<String> parts = new ArrayList<>();
		int start = 0;
		int braces = 0;
		int parens = 0;
		boolean blank = true; // only whitespace since start
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (blank && c == '#') {
				int end = i;
				while (end < s.length() && (s.charAt(end) != '\n' || s.charAt(end - 1) == '\\')) end++;
				parts.add(s.substring(start, end));
				start = Math.min(end + 1, s.length());
				i = start - 1;
				continue;
			}
			if (!Character.isWhitespace(c)) blank = false;
			switch (c) {
				case '(' -> parens++;
				case ')' -> parens--;
				case '{' -> braces++;
				case '}' -> braces--;
				default -> { }
			}
			boolean functionEnd = c == '}' && braces == 0 && parens == 0
				&& !s.substring(start, i).strip().matches("(?s)(layout|uniform|in\\b|out\\b|struct|const).*");
			if (braces == 0 && parens == 0 && (c == ';' || functionEnd)) {
				parts.add(s.substring(start, i + 1));
				start = i + 1;
				blank = true;
			}
		}
		if (start < s.length()) parts.add(s.substring(start));
		return parts;
	}

	private static List<String> splitTopLevel(String s) {
		List<String> parts = new ArrayList<>();
		int depth = 0;
		int start = 0;
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c == '(' || c == '{' || c == '[') depth++;
			else if (c == ')' || c == '}' || c == ']') depth--;
			else if (c == ',' && depth == 0) {
				parts.add(s.substring(start, i));
				start = i + 1;
			}
		}
		parts.add(s.substring(start));
		return parts;
	}
}
