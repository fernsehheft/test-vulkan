package io.github.fernsehheft.pyroclast.mc1201.gl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rewrites a desktop OpenGL vertex and fragment shader pair (GLSL 1.10 to 1.50,
 * as written by Minecraft and resource packs) into Vulkan GLSL.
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

	/** A member of the shared uniform block. {@code arrayLength} is 0 for non-arrays. */
	public record Uniform(String name, UniformType type, int arrayLength, int offset) {
		public int size() {
			return type.size(arrayLength);
		}
	}

	public record Sampler(String name, String type, int binding) {}

	public record Attribute(String name, String type, int location) {
		public boolean integer() {
			return type.startsWith("i") || type.startsWith("u");
		}
	}

	/**
	 * @param instanceLocation vertex attribute that replaces the per-instance
	 *                         uniform, or -1 when the shader does not use it
	 */
	public record Result(String vertex, String fragment, List<Uniform> uniforms, int uniformSize,
						 List<Sampler> samplers, List<Attribute> attributes, int instanceLocation) {}

	public static final class TranslationException extends Exception {
		public TranslationException(String message) {
			super(message);
		}
	}

	private record Declaration(String qualifiers, String type, String name, int arrayLength, String initializer) {}

	private static final Pattern STORAGE = Pattern.compile(
		"^((?:(?:layout\\s*\\([^)]*\\)|flat|smooth|noperspective|centroid|invariant|highp|mediump|lowp)\\s+|layout\\s*\\([^)]*\\)\\s*)*)"
			+ "(uniform|in|out|attribute|varying)\\s+((?:(?:highp|mediump|lowp|flat|smooth|noperspective|centroid)\\s+)*)(\\w+)\\s*(.*)$",
		Pattern.DOTALL);
	private static final Pattern DECLARATOR = Pattern.compile("^(\\w+)\\s*(?:\\[\\s*(\\w+)\\s*])?\\s*(?:=\\s*(.*))?$", Pattern.DOTALL);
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
	private int uniformEnd;
	private int nextVarying;
	private int instanceLocation = -1;

	private GlslTranslator(Map<String, Integer> attributeLocations, String instanceUniform) {
		this.attributeLocations = attributeLocations;
		this.instanceUniform = instanceUniform;
	}

	/**
	 * @param attributeLocations locations fixed by glBindAttribLocation
	 * @param instanceUniform    a vec3 uniform to turn into a per-instance vertex
	 *                           attribute so many draws can be batched, or null
	 */
	public static Result translate(String vertex, String fragment, Map<String, Integer> attributeLocations,
								   String instanceUniform) throws TranslationException {
		GlslTranslator t = new GlslTranslator(attributeLocations, instanceUniform);
		Stage vs = t.parse(vertex, true);
		Stage fs = t.parse(fragment, false);
		return new Result(t.emit(vs), t.emit(fs), List.copyOf(t.uniforms.values()), align(t.uniformEnd, 16),
			List.copyOf(t.samplers.values()), List.copyOf(t.attributes), t.instanceLocation);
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
			text = text.replaceAll("\\btexture2D\\b", "texture");
			if (!isVertex && text.contains("gl_FragColor")) {
				text = text.replaceAll("\\bgl_FragColor\\b", "pyro_FragColor");
				stage.legacyOutput = true;
			}
		}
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
				throw new TranslationException("Interface block '" + m.group(4) + "' is not supported");
			}
			String qualifiers = (m.group(1) + " " + m.group(3)).replaceAll("layout\\s*\\([^)]*\\)", "")
				.replaceAll("\\b(highp|mediump|lowp|invariant)\\b", "").strip();
			for (Declaration d : declarators(stage, qualifiers, m.group(4), m.group(5))) {
				declare(stage, m.group(2), d);
			}
			// Keep the line count so compiler messages still point at the source.
			stage.body.append("\n".repeat((int) statement.chars().filter(c -> c == '\n').count()));
		}
		return stage;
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

	private static List<Declaration> declarators(Stage stage, String qualifiers, String type, String rest)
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
			result.add(new Declaration(qualifiers, type, m.group(1), size == null ? 0 : arraySize(stage, size), m.group(3)));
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
			if (d.type.contains("sampler")) {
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
			int location = bound != null ? bound : freeAttribute(slots);
			attributes.add(new Attribute(d.name, d.type, location));
			stage.body.append("layout(location=").append(location).append(") in ");
		} else if (stage.isVertex) {
			varyings.put(d.name, nextVarying);
			stage.body.append("layout(location=").append(nextVarying).append(") ").append(d.qualifiers).append(" out ");
			nextVarying += slots;
		} else if (input) {
			Integer location = varyings.get(d.name);
			if (location == null) {
				// OpenGL allows an input the vertex stage never writes as long as its value does not matter.
				if (d.arrayLength > 0) throw new TranslationException("Input '" + d.name + "' is not written by the vertex shader");
				stage.body.append(d.type).append(' ').append(d.name).append(" = ").append(d.type).append("(0);");
				return;
			}
			stage.body.append("layout(location=").append(location).append(") ").append(d.qualifiers).append(" in ");
		} else {
			stage.body.append("layout(location=").append(stage.nextOutput).append(") out ");
			stage.nextOutput += slots;
		}
		stage.body.append(d.type).append(' ').append(d.name).append(array).append(';');
	}

	private static int slots(Declaration d) {
		UniformType type = UniformType.byName(d.type);
		return (type == null ? 1 : type.columns) * Math.max(1, d.arrayLength);
	}

	private int freeAttribute(int slots) {
		int location = 0;
		for (int used : attributeLocations.values()) location = Math.max(location, used + 1);
		for (Attribute used : attributes) location = Math.max(location, used.location + 1);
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
			.append("\nvoid main() {\n\tpyro_main();\n\tgl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n}\n").toString();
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
