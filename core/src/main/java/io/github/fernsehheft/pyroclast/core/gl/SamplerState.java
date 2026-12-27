package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL33.*;

/** Filter and wrap settings, of a texture or of a sampler object that replaces them. */
final class SamplerState {
	private int minFilter = GL_NEAREST_MIPMAP_LINEAR;
	private int magFilter = GL_LINEAR;
	private int wrapS = GL_REPEAT;
	private int wrapT = GL_REPEAT;
	private int wrapR = GL_REPEAT;
	private int minLod = -1000;
	private int maxLod = 1000;
	private float lodBias;

	private long sampler;
	private int samplerLevels;

	/** Returns whether this is a parameter that belongs here. */
	boolean set(int parameter, float value) {
		int v = (int) value;
		switch (parameter) {
			case GL_TEXTURE_MIN_FILTER -> minFilter = v;
			case GL_TEXTURE_MAG_FILTER -> magFilter = v;
			case GL_TEXTURE_WRAP_S -> wrapS = v;
			case GL_TEXTURE_WRAP_T -> wrapT = v;
			case GL_TEXTURE_WRAP_R -> wrapR = v;
			case GL_TEXTURE_MIN_LOD -> minLod = v;
			case GL_TEXTURE_MAX_LOD -> maxLod = v;
			case GL_TEXTURE_LOD_BIAS -> lodBias = value;
			default -> {
				return false;
			}
		}
		sampler = 0;
		return true;
	}

	int get(int parameter) {
		return switch (parameter) {
			case GL_TEXTURE_MIN_FILTER -> minFilter;
			case GL_TEXTURE_MAG_FILTER -> magFilter;
			case GL_TEXTURE_WRAP_S -> wrapS;
			case GL_TEXTURE_WRAP_T -> wrapT;
			case GL_TEXTURE_WRAP_R -> wrapR;
			case GL_TEXTURE_MIN_LOD -> minLod;
			case GL_TEXTURE_MAX_LOD -> maxLod;
			case GL_TEXTURE_COMPARE_FUNC -> GL_LEQUAL;
			default -> 0;
		};
	}

	/** @param maxLevel the last level of the texture it is used with */
	long sampler(int maxLevel) {
		if (sampler == 0 || samplerLevels != maxLevel) {
			sampler = sampler(maxLevel, 0);
			samplerLevels = maxLevel;
		}
		return sampler;
	}

	/** @param bias is added to the mip level */
	long sampler(int maxLevel, float bias) {
		return Samplers.get(minFilter, magFilter, wrapS, wrapT, wrapR, Math.max(0, minLod), Math.min(maxLod, maxLevel), lodBias + bias);
	}
}
