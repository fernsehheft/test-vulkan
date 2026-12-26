package io.github.fernsehheft.pyroclast.core.gl;

import java.util.Map;

/** GLSL types that can appear outside opaque uniforms, with their std140 layout. */
public enum UniformType {
	FLOAT(1, 1, false), VEC2(1, 2, false), VEC3(1, 3, false), VEC4(1, 4, false),
	INT(1, 1, true), IVEC2(1, 2, true), IVEC3(1, 3, true), IVEC4(1, 4, true),
	UINT(1, 1, true), UVEC2(1, 2, true), UVEC3(1, 3, true), UVEC4(1, 4, true),
	BOOL(1, 1, true),
	MAT2(2, 2, false), MAT3(3, 3, false), MAT4(4, 4, false);

	private static final Map<String, UniformType> BY_NAME = new java.util.HashMap<>();

	static {
		for (UniformType type : values()) {
			BY_NAME.put(type.glsl(), type);
		}
	}

	public final int columns;
	public final int rows;
	public final boolean integer;

	UniformType(int columns, int rows, boolean integer) {
		this.columns = columns;
		this.rows = rows;
		this.integer = integer;
	}

	public static UniformType byName(String name) {
		return BY_NAME.get(name);
	}

	public String glsl() {
		return name().toLowerCase(java.util.Locale.ROOT);
	}

	public int glType() {
		return switch (this) {
			case FLOAT -> 0x1406;
			case INT -> 0x1404;
			case UINT -> 0x1405;
			case BOOL -> 0x8B56;
			case VEC2, VEC3, VEC4 -> 0x8B50 + rows - 2;
			case IVEC2, IVEC3, IVEC4 -> 0x8B53 + rows - 2;
			case UVEC2, UVEC3, UVEC4 -> 0x8DC6 + rows - 2;
			case MAT2, MAT3, MAT4 -> 0x8B5A + rows - 2;
		};
	}

	/** std140 base alignment in bytes; matrices and arrays align their columns to 16. */
	public int alignment(boolean array) {
		if (array || columns > 1) return 16;
		return rows == 1 ? 4 : rows == 2 ? 8 : 16;
	}

	/** Bytes from one array element to the next. */
	public int stride() {
		return 16 * columns;
	}

	public int size(int arrayLength) {
		if (arrayLength > 0) return stride() * arrayLength;
		return columns > 1 ? 16 * columns : 4 * rows;
	}
}
