package io.github.fernsehheft.pyroclast.core.shaderpack;

/** Types a loose uniform or a stage input can have, with their std140 layout. */
public enum GlslType {
    FLOAT("float", 'f', 1, 1), INT("int", 'i', 1, 1), UINT("uint", 'i', 1, 1), BOOL("bool", 'i', 1, 1),
    VEC2("vec2", 'f', 1, 2), VEC3("vec3", 'f', 1, 3), VEC4("vec4", 'f', 1, 4),
    IVEC2("ivec2", 'i', 1, 2), IVEC3("ivec3", 'i', 1, 3), IVEC4("ivec4", 'i', 1, 4),
    UVEC2("uvec2", 'i', 1, 2), UVEC3("uvec3", 'i', 1, 3), UVEC4("uvec4", 'i', 1, 4),
    BVEC2("bvec2", 'i', 1, 2), BVEC3("bvec3", 'i', 1, 3), BVEC4("bvec4", 'i', 1, 4),
    MAT2("mat2", 'f', 2, 2), MAT3("mat3", 'f', 3, 3), MAT4("mat4", 'f', 4, 4);

    public final String glsl;
    public final boolean isFloat;
    public final int columns;
    public final int rows;

    GlslType(String glsl, char base, int columns, int rows) {
        this.glsl = glsl;
        this.isFloat = base == 'f';
        this.columns = columns;
        this.rows = rows;
    }

    public static GlslType of(String name) {
        for (GlslType type : values()) if (type.glsl.equals(name)) return type;
        return null;
    }

    int alignment(boolean array) {
        return array || columns > 1 || rows > 2 ? 16 : 4 * rows;
    }

    int size(int arrayLength) {
        int one = columns > 1 ? 16 * columns : 4 * rows;
        return arrayLength == 0 ? one : (one + 15) / 16 * 16 * arrayLength;
    }
}
