package io.github.fernsehheft.pyroclast.core.shaderpack;

import java.util.Map;
import java.util.Set;

/** Simple programs for what a pack leaves out. */
final class DefaultPrograms {
    private static final Set<String> PLAIN = Set.of("gbuffers_basic", "gbuffers_line", "gbuffers_skybasic");
    private static final Set<String> UNLIT = Set.of("gbuffers_textured", "gbuffers_skytextured", "gbuffers_clouds", "gbuffers_beaconbeam",
            "gbuffers_armor_glint", "gbuffers_spidereyes", "gbuffers_lightning");

    static final String FULLSCREEN_VERTEX = """
            #version 120
            varying vec2 texcoord;
            void main() {
                gl_Position = ftransform();
                texcoord = gl_MultiTexCoord0.xy;
            }
            """;
    private static final String VERTEX = """
            #version 120
            varying vec2 pyroTexture;
            varying vec2 pyroLight;
            varying vec4 pyroColor;
            void main() {
                gl_Position = ftransform();
                pyroTexture = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
                pyroLight = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
                pyroColor = gl_Color;
            }
            """;
    private static final String FRAGMENT = """
            #version 120
            uniform sampler2D gtexture;
            uniform sampler2D lightmap;
            uniform vec4 entityColor;
            varying vec2 pyroTexture;
            varying vec2 pyroLight;
            varying vec4 pyroColor;
            void main() {
                vec4 color = pyroColor;
            #ifdef TEXTURED
                color *= texture2D(gtexture, pyroTexture);
                color.rgb = mix(color.rgb, entityColor.rgb, entityColor.a);
            #endif
            #ifdef LIT
                color *= texture2D(lightmap, pyroLight);
            #endif
                gl_FragData[0] = color;
            }
            """;

    private DefaultPrograms() {}

    static ShaderPack.Program geometry(String name) {
        Map<String, String> defines = PLAIN.contains(name) ? Map.of() : UNLIT.contains(name) || name.startsWith("shadow") ? Map.of("TEXTURED", "") : Map.of("TEXTURED", "", "LIT", "");
        return new ShaderPack.Program("built-in " + name, Map.of(GlslTransformer.Stage.VERTEX, Preprocessor.glsl(VERTEX, new java.util.HashMap<>(defines)),
                GlslTransformer.Stage.FRAGMENT, Preprocessor.glsl(FRAGMENT, new java.util.HashMap<>(defines))), new int[] {0}, Map.of());
    }
}
