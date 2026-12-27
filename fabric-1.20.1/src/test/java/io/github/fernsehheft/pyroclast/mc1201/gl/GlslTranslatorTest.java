package io.github.fernsehheft.pyroclast.core.gl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

class GlslTranslatorTest {
	/** Every shader the game ships must translate and compile for Vulkan. */
	@Test
	void translatesAllVanillaShaders() throws Exception {
		URI jar = getClass().getResource("/assets/minecraft/shaders/core/position.json").toURI();
		List<String> errors = new ArrayList<>();
		int count = 0;
		try (FileSystem fs = FileSystems.newFileSystem(jar, Map.of())) {
			Path root = fs.getPath("/assets/minecraft/shaders");
			for (String kind : List.of("core", "program")) {
				List<Path> files;
				try (Stream<Path> list = Files.list(root.resolve(kind))) {
					files = list.filter(p -> p.toString().endsWith(".json")).toList();
				}
				for (Path file : files) {
					count++;
					try {
						compile(root, kind, JsonParser.parseString(Files.readString(file)).getAsJsonObject());
					} catch (GlslTranslator.TranslationException | IllegalStateException e) {
						errors.add(file + ": " + e.getMessage());
					}
				}
			}
		}
		assertTrue(count > 80, "found only " + count + " shaders");
		if (!errors.isEmpty()) fail(String.join("\n", errors));
	}

	@Test
	void laysOutUniformsAsStd140() throws Exception {
		GlslTranslator.Result r = GlslTranslator.translate(
			"#version 150\nuniform float A; uniform vec3 B; uniform float C; uniform mat4 D, E; void main(){gl_Position=vec4(A+C)+D[0]+E[0]+vec4(B,1);}",
			"#version 150\nuniform float F[3]; uniform vec2 G; out vec4 c; void main(){c=vec4(F[1]+G.x);}", Map.of(), null);
		Map<String, Integer> offsets = new HashMap<>();
		r.uniforms().forEach(u -> offsets.put(u.name(), u.offset()));
		assertEquals(Map.of("A", 0, "B", 16, "C", 28, "D", 32, "E", 96, "F", 160, "G", 208), offsets);
		assertEquals(224, r.uniformSize());
		check(r);
	}

	@Test
	void turnsChunkOffsetIntoInstanceAttribute() throws Exception {
		GlslTranslator.Result r = GlslTranslator.translate(
			"#version 150\nin vec3 Position; in vec4 Color; uniform vec3 ChunkOffset; void main(){gl_Position=vec4(Position+ChunkOffset,1)+Color;}",
			"#version 150\nout vec4 c; void main(){c=vec4(1);}", Map.of("Position", 0, "Color", 1, "Normal", 4), "ChunkOffset");
		assertEquals(5, r.instanceLocation());
		assertTrue(r.uniforms().isEmpty());
		check(r);
	}

	@Test
	void acceptsLegacySyntaxAndReservedWords() throws Exception {
		GlslTranslator.Result r = GlslTranslator.translate(
			"#version 110\nattribute vec4 Position; varying vec2 uv; /* ; { */ void main(){uv=Position.xy; gl_Position=Position;}",
			"#version 110\nuniform sampler2D Tex; varying vec2 uv; // }\nvoid main(){vec4 sample=texture2D(Tex,uv); gl_FragColor=sample;}",
			Map.of(), null);
		assertFalse(r.fragment().contains("gl_FragColor"));
		check(r);
	}

	@Test
	void keepsBuiltInVariables() throws Exception {
		check(GlslTranslator.translate("#version 330\nvoid main(){gl_Position=vec4(gl_VertexID);}",
			"#version 330\nlayout (depth_greater) out float gl_FragDepth;\nout vec4 c; void main(){c=vec4(1); gl_FragDepth=gl_FragCoord.z;}", Map.of(), null));
	}

	private static void compile(Path root, String kind, JsonObject json) throws Exception {
		Map<String, Integer> locations = new HashMap<>();
		JsonArray attributes = json.getAsJsonArray("attributes");
		for (int i = 0; attributes != null && i < attributes.size(); i++) {
			locations.put(attributes.get(i).getAsString(), i);
		}
		check(GlslTranslator.translate(read(root, kind, json.get("vertex").getAsString() + ".vsh"),
			read(root, kind, json.get("fragment").getAsString() + ".fsh"), locations, "ChunkOffset"));
	}

	/** Resolves imports with the game's own preprocessor, which also inserts #line directives. */
	private static String read(Path root, String dir, String name) throws IOException {
		Set<String> imported = new HashSet<>();
		return String.join("", new GlslPreprocessor() {
			@Override
			public String applyImport(boolean relative, String file) {
				if (!imported.add(file)) return null;
				try {
					return Files.readString(root.resolve("include").resolve(file));
				} catch (IOException e) {
					throw new UncheckedIOException(e);
				}
			}
		}.process(Files.readString(root.resolve(dir).resolve(name))));
	}

	private static void check(GlslTranslator.Result r) {
		long compiler = Shaderc.shaderc_compiler_initialize();
		long options = Shaderc.shaderc_compile_options_initialize();
		Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan, Shaderc.shaderc_env_version_vulkan_1_2);
		try {
			for (int kind : new int[] {Shaderc.shaderc_glsl_vertex_shader, Shaderc.shaderc_glsl_fragment_shader}) {
				String source = kind == Shaderc.shaderc_glsl_vertex_shader ? r.vertex() : r.fragment();
				long result = Shaderc.shaderc_compile_into_spv(compiler, source, kind, "test", "main", options);
				int status = Shaderc.shaderc_result_get_compilation_status(result);
				String message = Shaderc.shaderc_result_get_error_message(result);
				Shaderc.shaderc_result_release(result);
				if (status != Shaderc.shaderc_compilation_status_success) {
					throw new IllegalStateException(message + "\n" + source);
				}
			}
		} finally {
			Shaderc.shaderc_compile_options_release(options);
			Shaderc.shaderc_compiler_release(compiler);
		}
	}
}
