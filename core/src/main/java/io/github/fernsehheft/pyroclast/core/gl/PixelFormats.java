package io.github.fernsehheft.pyroclast.core.gl;

import static org.lwjgl.opengl.GL33.*;
import static org.lwjgl.system.MemoryUtil.*;
import static org.lwjgl.vulkan.VK10.*;

/** What OpenGL texture formats become in Vulkan, and conversion between pixels in memory and texels. */
final class PixelFormats {
	private static final int[] RGBA = {0, 1, 2, 3};
	private static final int ONE = 5;

	/**
	 * @param components components the caller sees
	 * @param stored     which of the four logical components each stored one holds
	 * @param swizzle    how shaders get the logical components: a stored component, or 4 for zero and 5 for one
	 */
	record Storage(int format, int components, int[] stored, int[] swizzle) {
		Storage(int format, int components) {
			// RGB is stored as RGBA because three-component images are rarely supported.
			this(format, components, RGBA, components == 3 ? new int[] {0, 1, 2, ONE} : RGBA);
		}
	}

	private PixelFormats() {}

	/** Returns null for formats that are not supported. */
	static Storage storage(int internalFormat) {
		return switch (internalFormat) {
			case GL_RED, GL_R8, GL_COMPRESSED_RED, GL_COMPRESSED_RED_RGTC1 -> new Storage(VK_FORMAT_R8_UNORM, 1);
			case GL_RG, GL_RG8, GL_COMPRESSED_RG, GL_COMPRESSED_RG_RGTC2 -> new Storage(VK_FORMAT_R8G8_UNORM, 2);
			case GL_RGB, GL_RGB8, 3, GL_R3_G3_B2, GL_RGB4, GL_RGB5, GL_COMPRESSED_RGB, 0x83F0 /* DXT1 */ -> new Storage(VK_FORMAT_R8G8B8A8_UNORM, 3);
			case GL_RGBA, GL_RGBA8, 4, GL_BGRA, GL_RGBA2, GL_RGBA4, GL_RGB5_A1, GL_COMPRESSED_RGBA,
				0x83F1, 0x83F2, 0x83F3 /* DXT1 with alpha, DXT3, DXT5 */ -> new Storage(VK_FORMAT_R8G8B8A8_UNORM, 4);
			case GL_ALPHA, GL_ALPHA8 -> new Storage(VK_FORMAT_R8_UNORM, 4, new int[] {3}, new int[] {4, 4, 4, 0});
			case GL_LUMINANCE, GL_LUMINANCE8 -> new Storage(VK_FORMAT_R8_UNORM, 3, new int[] {0}, new int[] {0, 0, 0, ONE});
			case GL_INTENSITY, GL_INTENSITY8 -> new Storage(VK_FORMAT_R8_UNORM, 4, new int[] {0}, new int[] {0, 0, 0, 0});
			case GL_LUMINANCE_ALPHA, GL_LUMINANCE8_ALPHA8 -> new Storage(VK_FORMAT_R8G8_UNORM, 4, new int[] {0, 3}, new int[] {0, 0, 0, 1});
			case GL_SRGB, GL_SRGB8 -> new Storage(VK_FORMAT_R8G8B8A8_SRGB, 3);
			case GL_SRGB_ALPHA, GL_SRGB8_ALPHA8 -> new Storage(VK_FORMAT_R8G8B8A8_SRGB, 4);
			case GL_R8_SNORM -> new Storage(VK_FORMAT_R8_SNORM, 1);
			case GL_RG8_SNORM -> new Storage(VK_FORMAT_R8G8_SNORM, 2);
			case GL_RGB8_SNORM -> new Storage(VK_FORMAT_R8G8B8A8_SNORM, 3);
			case GL_RGBA8_SNORM -> new Storage(VK_FORMAT_R8G8B8A8_SNORM, 4);
			case GL_R16 -> new Storage(VK_FORMAT_R16_UNORM, 1);
			case GL_RG16 -> new Storage(VK_FORMAT_R16G16_UNORM, 2);
			case GL_RGB16, GL_RGB12 -> new Storage(VK_FORMAT_R16G16B16A16_UNORM, 3);
			case GL_RGBA16, GL_RGBA12 -> new Storage(VK_FORMAT_R16G16B16A16_UNORM, 4);
			case GL_R16F -> new Storage(VK_FORMAT_R16_SFLOAT, 1);
			case GL_RG16F -> new Storage(VK_FORMAT_R16G16_SFLOAT, 2);
			case GL_RGB16F, GL_R11F_G11F_B10F, GL_RGB9_E5 -> new Storage(VK_FORMAT_R16G16B16A16_SFLOAT, 3);
			case GL_RGBA16F -> new Storage(VK_FORMAT_R16G16B16A16_SFLOAT, 4);
			case GL_R32F -> new Storage(VK_FORMAT_R32_SFLOAT, 1);
			case GL_RG32F -> new Storage(VK_FORMAT_R32G32_SFLOAT, 2);
			case GL_RGB32F -> new Storage(VK_FORMAT_R32G32B32A32_SFLOAT, 3);
			case GL_RGBA32F -> new Storage(VK_FORMAT_R32G32B32A32_SFLOAT, 4);
			case GL_RGB10, GL_RGB10_A2 -> new Storage(VK_FORMAT_A2B10G10R10_UNORM_PACK32, internalFormat == GL_RGB10 ? 3 : 4);
			case GL_R8UI -> new Storage(VK_FORMAT_R8_UINT, 1);
			case GL_R8I -> new Storage(VK_FORMAT_R8_SINT, 1);
			case GL_RG8UI -> new Storage(VK_FORMAT_R8G8_UINT, 2);
			case GL_RG8I -> new Storage(VK_FORMAT_R8G8_SINT, 2);
			case GL_RGBA8UI -> new Storage(VK_FORMAT_R8G8B8A8_UINT, 4);
			case GL_RGBA8I -> new Storage(VK_FORMAT_R8G8B8A8_SINT, 4);
			case GL_R16UI -> new Storage(VK_FORMAT_R16_UINT, 1);
			case GL_R16I -> new Storage(VK_FORMAT_R16_SINT, 1);
			case GL_RG16UI -> new Storage(VK_FORMAT_R16G16_UINT, 2);
			case GL_RG16I -> new Storage(VK_FORMAT_R16G16_SINT, 2);
			case GL_RGBA16UI -> new Storage(VK_FORMAT_R16G16B16A16_UINT, 4);
			case GL_RGBA16I -> new Storage(VK_FORMAT_R16G16B16A16_SINT, 4);
			case GL_R32UI -> new Storage(VK_FORMAT_R32_UINT, 1);
			case GL_R32I -> new Storage(VK_FORMAT_R32_SINT, 1);
			case GL_RG32UI -> new Storage(VK_FORMAT_R32G32_UINT, 2);
			case GL_RG32I -> new Storage(VK_FORMAT_R32G32_SINT, 2);
			case GL_RGBA32UI -> new Storage(VK_FORMAT_R32G32B32A32_UINT, 4);
			case GL_RGBA32I -> new Storage(VK_FORMAT_R32G32B32A32_SINT, 4);
			case GL_DEPTH_COMPONENT, GL_DEPTH_COMPONENT16, GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT32, GL_DEPTH_COMPONENT32F ->
				new Storage(VK_FORMAT_D32_SFLOAT, 1);
			case GL_DEPTH_STENCIL, GL_DEPTH24_STENCIL8, GL_DEPTH32F_STENCIL8 -> new Storage(VK_FORMAT_D32_SFLOAT_S8_UINT, 1);
			default -> null;
		};
	}

	/** Bytes of one texel in a copy; for formats with stencil, of the depth part. */
	static int texelSize(int format) {
		return switch (format) {
			case VK_FORMAT_R8_UNORM, VK_FORMAT_R8_SNORM, VK_FORMAT_R8_UINT, VK_FORMAT_R8_SINT -> 1;
			case VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8_SINT,
				VK_FORMAT_R16_UNORM, VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16_UINT, VK_FORMAT_R16_SINT -> 2;
			case VK_FORMAT_R16G16B16A16_UNORM, VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_R16G16B16A16_SINT,
				VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32_SINT -> 8;
			case VK_FORMAT_R32G32B32A32_SFLOAT, VK_FORMAT_R32G32B32A32_UINT, VK_FORMAT_R32G32B32A32_SINT -> 16;
			default -> 4;
		};
	}

	/** Whether texels are one unsigned byte per component, which allows plain copies. */
	static boolean isBytes(int format) {
		return format == VK_FORMAT_R8_UNORM || format == VK_FORMAT_R8G8_UNORM || format == VK_FORMAT_R8G8B8A8_UNORM || format == VK_FORMAT_R8G8B8A8_SRGB;
	}

	/** The logical component behind each value of a pixel, or null for an unknown format. */
	private static int[] order(int format) {
		return switch (format) {
			case GL_RED, GL_RED_INTEGER, GL_DEPTH_COMPONENT, GL_DEPTH_STENCIL, GL_LUMINANCE -> new int[] {0};
			case GL_GREEN, GL_GREEN_INTEGER -> new int[] {1};
			case GL_BLUE, GL_BLUE_INTEGER -> new int[] {2};
			case GL_ALPHA -> new int[] {3};
			case GL_RG, GL_RG_INTEGER -> new int[] {0, 1};
			case GL_LUMINANCE_ALPHA -> new int[] {0, 3};
			case GL_RGB, GL_RGB_INTEGER -> new int[] {0, 1, 2};
			case GL_BGR, GL_BGR_INTEGER -> new int[] {2, 1, 0};
			case GL_RGBA, GL_RGBA_INTEGER -> RGBA;
			case GL_BGRA, GL_BGRA_INTEGER -> new int[] {2, 1, 0, 3};
			default -> null;
		};
	}

	/** Reads and writes pixels of one format and type. */
	static final class Pixels {
		private final int[] order;
		private final int type;
		private final boolean normalized;
		private final boolean luminance;
		/** Bit widths of a packed type from the first component to the last, or null. */
		private final int[] bits;
		/** Whether the first component is in the lowest bits. */
		private final boolean reversed;
		final int size;

		/** Throws for formats and types that do not exist. */
		Pixels(int format, int type) {
			order = order(format);
			if (order == null) throw new IllegalArgumentException("Unsupported pixel format 0x" + Integer.toHexString(format));
			this.type = type;
			luminance = format == GL_LUMINANCE || format == GL_LUMINANCE_ALPHA;
			normalized = switch (format) {
				case GL_RED_INTEGER, GL_GREEN_INTEGER, GL_BLUE_INTEGER, GL_RG_INTEGER, GL_RGB_INTEGER, GL_BGR_INTEGER,
					GL_RGBA_INTEGER, GL_BGRA_INTEGER -> false;
				default -> true;
			};
			bits = switch (type) {
				case GL_UNSIGNED_INT_8_8_8_8, GL_UNSIGNED_INT_8_8_8_8_REV -> new int[] {8, 8, 8, 8};
				case GL_UNSIGNED_SHORT_5_6_5, GL_UNSIGNED_SHORT_5_6_5_REV -> new int[] {5, 6, 5};
				case GL_UNSIGNED_SHORT_4_4_4_4, GL_UNSIGNED_SHORT_4_4_4_4_REV -> new int[] {4, 4, 4, 4};
				case GL_UNSIGNED_SHORT_5_5_5_1, GL_UNSIGNED_SHORT_1_5_5_5_REV -> new int[] {5, 5, 5, 1};
				case GL_UNSIGNED_INT_10_10_10_2, GL_UNSIGNED_INT_2_10_10_10_REV -> new int[] {10, 10, 10, 2};
				case GL_UNSIGNED_BYTE_3_3_2 -> new int[] {3, 3, 2};
				case GL_UNSIGNED_BYTE_2_3_3_REV -> new int[] {3, 3, 2};
				case GL_UNSIGNED_INT_24_8 -> new int[] {24, 8};
				default -> null;
			};
			reversed = switch (type) {
				case GL_UNSIGNED_INT_8_8_8_8_REV, GL_UNSIGNED_SHORT_5_6_5_REV, GL_UNSIGNED_SHORT_4_4_4_4_REV,
					GL_UNSIGNED_SHORT_1_5_5_5_REV, GL_UNSIGNED_INT_2_10_10_10_REV, GL_UNSIGNED_BYTE_2_3_3_REV -> true;
				default -> false;
			};
			if (bits != null) {
				int sum = 0;
				for (int b : bits) sum += b;
				size = sum / 8;
			} else if (type == GL_FLOAT_32_UNSIGNED_INT_24_8_REV) {
				size = 8;
			} else {
				size = order.length * componentSize(type);
			}
		}

		private static int componentSize(int type) {
			return switch (type) {
				case GL_UNSIGNED_BYTE, GL_BYTE -> 1;
				case GL_UNSIGNED_SHORT, GL_SHORT, GL_HALF_FLOAT -> 2;
				case GL_UNSIGNED_INT, GL_INT, GL_FLOAT -> 4;
				default -> throw new IllegalArgumentException("Unsupported pixel type 0x" + Integer.toHexString(type));
			};
		}

		/** One byte per component in the order red, green, blue, alpha. */
		boolean isPlainBytes() {
			if (type != GL_UNSIGNED_BYTE && type != GL_UNSIGNED_INT_8_8_8_8_REV || !normalized || luminance) return false;
			for (int i = 0; i < order.length; i++) {
				if (order[i] != i) return false;
			}
			return true;
		}

		int components() {
			return order.length;
		}

		void read(long p, double[] c) {
			c[0] = c[1] = c[2] = 0;
			c[3] = 1;
			if (bits != null) {
				long value = size == 4 ? memGetInt(p) & 0xFFFFFFFFL : size == 2 ? memGetShort(p) & 0xFFFF : memGetByte(p) & 0xFF;
				int shift = reversed ? 0 : size * 8;
				for (int i = 0; i < bits.length; i++) {
					if (!reversed) shift -= bits[i];
					long max = (1L << bits[i]) - 1;
					long part = value >> shift & max;
					if (reversed) shift += bits[i];
					if (i < order.length) c[order[i]] = normalized ? (double) part / max : part;
				}
			} else if (type == GL_FLOAT_32_UNSIGNED_INT_24_8_REV) {
				c[0] = memGetFloat(p);
			} else {
				int step = componentSize(type);
				for (int i = 0; i < order.length; i++) c[order[i]] = component(p + (long) i * step);
			}
			if (luminance) c[1] = c[2] = c[0];
		}

		private double component(long p) {
			return switch (type) {
				case GL_UNSIGNED_BYTE -> (memGetByte(p) & 0xFF) / (normalized ? 255.0 : 1);
				case GL_BYTE -> normalized ? Math.max(-1, memGetByte(p) / 127.0) : memGetByte(p);
				case GL_UNSIGNED_SHORT -> (memGetShort(p) & 0xFFFF) / (normalized ? 65535.0 : 1);
				case GL_SHORT -> normalized ? Math.max(-1, memGetShort(p) / 32767.0) : memGetShort(p);
				case GL_UNSIGNED_INT -> (memGetInt(p) & 0xFFFFFFFFL) / (normalized ? 4294967295.0 : 1);
				case GL_INT -> normalized ? Math.max(-1, memGetInt(p) / 2147483647.0) : memGetInt(p);
				case GL_HALF_FLOAT -> halfToFloat(memGetShort(p));
				default -> memGetFloat(p);
			};
		}

		void write(long p, double[] c) {
			if (bits != null) {
				long value = 0;
				int shift = reversed ? 0 : size * 8;
				for (int i = 0; i < bits.length; i++) {
					if (!reversed) shift -= bits[i];
					long max = (1L << bits[i]) - 1;
					double v = i < order.length ? c[order[i]] : 0;
					value |= Math.max(0, Math.min(max, Math.round(normalized ? v * max : v))) << shift;
					if (reversed) shift += bits[i];
				}
				if (size == 4) memPutInt(p, (int) value);
				else if (size == 2) memPutShort(p, (short) value);
				else memPutByte(p, (byte) value);
				return;
			}
			if (type == GL_FLOAT_32_UNSIGNED_INT_24_8_REV) {
				memPutFloat(p, (float) c[0]);
				memPutInt(p + 4, 0);
				return;
			}
			int step = componentSize(type);
			for (int i = 0; i < order.length; i++) {
				double v = c[order[i]];
				long at = p + (long) i * step;
				switch (type) {
					case GL_UNSIGNED_BYTE -> memPutByte(at, (byte) scale(v, 0, 255));
					case GL_BYTE -> memPutByte(at, (byte) scale(v, -127, 127));
					case GL_UNSIGNED_SHORT -> memPutShort(at, (short) scale(v, 0, 65535));
					case GL_SHORT -> memPutShort(at, (short) scale(v, -32767, 32767));
					case GL_UNSIGNED_INT -> memPutInt(at, (int) scale(v, 0, 4294967295L));
					case GL_INT -> memPutInt(at, (int) scale(v, -2147483647, 2147483647));
					case GL_HALF_FLOAT -> memPutShort(at, floatToHalf((float) v));
					default -> memPutFloat(at, (float) v);
				}
			}
		}

		private long scale(double v, long min, long max) {
			return Math.max(min, Math.min(max, Math.round(normalized ? v * max : v)));
		}
	}

	/** Reads the stored components of a texel. */
	static void readTexel(long p, int format, double[] c) {
		c[0] = c[1] = c[2] = 0;
		c[3] = 1;
		switch (format) {
			case VK_FORMAT_R8_UNORM, VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8B8A8_SRGB -> {
				for (int i = 0; i < texelSize(format); i++) c[i] = (memGetByte(p + i) & 0xFF) / 255.0;
			}
			case VK_FORMAT_R8_SNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8B8A8_SNORM -> {
				for (int i = 0; i < texelSize(format); i++) c[i] = Math.max(-1, memGetByte(p + i) / 127.0);
			}
			case VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8A8_UINT -> {
				for (int i = 0; i < texelSize(format); i++) c[i] = memGetByte(p + i) & 0xFF;
			}
			case VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8A8_SINT -> {
				for (int i = 0; i < texelSize(format); i++) c[i] = memGetByte(p + i);
			}
			case VK_FORMAT_R16_UNORM, VK_FORMAT_R16G16_UNORM, VK_FORMAT_R16G16B16A16_UNORM -> {
				for (int i = 0; i < texelSize(format) / 2; i++) c[i] = (memGetShort(p + 2L * i) & 0xFFFF) / 65535.0;
			}
			case VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16B16A16_UINT -> {
				for (int i = 0; i < texelSize(format) / 2; i++) c[i] = memGetShort(p + 2L * i) & 0xFFFF;
			}
			case VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16B16A16_SINT -> {
				for (int i = 0; i < texelSize(format) / 2; i++) c[i] = memGetShort(p + 2L * i);
			}
			case VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16G16_SFLOAT, VK_FORMAT_R16G16B16A16_SFLOAT -> {
				for (int i = 0; i < texelSize(format) / 2; i++) c[i] = halfToFloat(memGetShort(p + 2L * i));
			}
			case VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32A32_UINT -> {
				for (int i = 0; i < texelSize(format) / 4; i++) c[i] = memGetInt(p + 4L * i) & 0xFFFFFFFFL;
			}
			case VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32A32_SINT -> {
				for (int i = 0; i < texelSize(format) / 4; i++) c[i] = memGetInt(p + 4L * i);
			}
			case VK_FORMAT_A2B10G10R10_UNORM_PACK32 -> {
				int v = memGetInt(p);
				for (int i = 0; i < 3; i++) c[i] = (v >>> 10 * i & 1023) / 1023.0;
				c[3] = (v >>> 30) / 3.0;
			}
			default -> {
				for (int i = 0; i < texelSize(format) / 4; i++) c[i] = memGetFloat(p + 4L * i);
			}
		}
	}

	static void writeTexel(long p, int format, double[] c) {
		switch (format) {
			case VK_FORMAT_R8_UNORM, VK_FORMAT_R8G8_UNORM, VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8G8B8A8_SRGB -> {
				for (int i = 0; i < texelSize(format); i++) memPutByte(p + i, (byte) Math.round(Math.max(0, Math.min(1, c[i])) * 255));
			}
			case VK_FORMAT_R8_SNORM, VK_FORMAT_R8G8_SNORM, VK_FORMAT_R8G8B8A8_SNORM -> {
				for (int i = 0; i < texelSize(format); i++) memPutByte(p + i, (byte) Math.round(Math.max(-1, Math.min(1, c[i])) * 127));
			}
			case VK_FORMAT_R8_UINT, VK_FORMAT_R8G8_UINT, VK_FORMAT_R8G8B8A8_UINT, VK_FORMAT_R8_SINT, VK_FORMAT_R8G8_SINT, VK_FORMAT_R8G8B8A8_SINT -> {
				for (int i = 0; i < texelSize(format); i++) memPutByte(p + i, (byte) (long) c[i]);
			}
			case VK_FORMAT_R16_UNORM, VK_FORMAT_R16G16_UNORM, VK_FORMAT_R16G16B16A16_UNORM -> {
				for (int i = 0; i < texelSize(format) / 2; i++) memPutShort(p + 2L * i, (short) Math.round(Math.max(0, Math.min(1, c[i])) * 65535));
			}
			case VK_FORMAT_R16_UINT, VK_FORMAT_R16G16_UINT, VK_FORMAT_R16G16B16A16_UINT,
				VK_FORMAT_R16_SINT, VK_FORMAT_R16G16_SINT, VK_FORMAT_R16G16B16A16_SINT -> {
				for (int i = 0; i < texelSize(format) / 2; i++) memPutShort(p + 2L * i, (short) (long) c[i]);
			}
			case VK_FORMAT_R16_SFLOAT, VK_FORMAT_R16G16_SFLOAT, VK_FORMAT_R16G16B16A16_SFLOAT -> {
				for (int i = 0; i < texelSize(format) / 2; i++) memPutShort(p + 2L * i, floatToHalf((float) c[i]));
			}
			case VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32A32_UINT,
				VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32A32_SINT -> {
				for (int i = 0; i < texelSize(format) / 4; i++) memPutInt(p + 4L * i, (int) (long) c[i]);
			}
			case VK_FORMAT_A2B10G10R10_UNORM_PACK32 -> {
				int v = (int) Math.round(Math.max(0, Math.min(1, c[3])) * 3) << 30;
				for (int i = 0; i < 3; i++) v |= (int) Math.round(Math.max(0, Math.min(1, c[i])) * 1023) << 10 * i;
				memPutInt(p, v);
			}
			default -> {
				for (int i = 0; i < texelSize(format) / 4; i++) memPutFloat(p + 4L * i, (float) c[i]);
			}
		}
	}

	static float halfToFloat(short half) {
		int exponent = half >> 10 & 0x1F;
		int mantissa = half & 0x3FF;
		float magnitude;
		if (exponent == 0) magnitude = mantissa * 0x1p-24f;
		else if (exponent == 31) magnitude = mantissa == 0 ? Float.POSITIVE_INFINITY : Float.NaN;
		else magnitude = Float.intBitsToFloat(exponent + 112 << 23 | mantissa << 13);
		return half < 0 ? -magnitude : magnitude;
	}

	static short floatToHalf(float value) {
		int bits = Float.floatToRawIntBits(value);
		int sign = bits >>> 16 & 0x8000;
		float magnitude = Math.abs(value);
		if (Float.isNaN(value)) return (short) (sign | 0x7E00);
		if (magnitude >= 65520) return (short) (sign | 0x7C00);
		if (magnitude < 0x1p-14f) return (short) (sign | Math.round(magnitude * 0x1p24f));
		// Rounding may carry into the exponent, which is exactly right.
		return (short) (sign | ((bits & 0x7FFFFFFF) - (112 << 23) + 0xFFF + (bits >>> 13 & 1) >>> 13));
	}

	/** Decodes the S3TC formats to RGBA bytes. */
	static void decodeS3tc(int internalFormat, long source, int width, int height, long target) {
		boolean dxt1 = internalFormat == 0x83F0 || internalFormat == 0x83F1;
		int[] palette = new int[4];
		int[] alphas = new int[8];
		for (int by = 0; by < height; by += 4) {
			for (int bx = 0; bx < width; bx += 4) {
				long alphaBits = 0;
				if (!dxt1) {
					alphaBits = memGetLong(source);
					source += 8;
					if (internalFormat == 0x83F3) {
						int a0 = alphas[0] = (int) (alphaBits & 0xFF);
						int a1 = alphas[1] = (int) (alphaBits >> 8 & 0xFF);
						if (a0 > a1) {
							for (int i = 1; i < 7; i++) alphas[i + 1] = ((7 - i) * a0 + i * a1) / 7;
						} else {
							for (int i = 1; i < 5; i++) alphas[i + 1] = ((5 - i) * a0 + i * a1) / 5;
							alphas[6] = 0;
							alphas[7] = 255;
						}
						alphaBits >>>= 16;
					}
				}
				int c0 = memGetShort(source) & 0xFFFF;
				int c1 = memGetShort(source + 2) & 0xFFFF;
				int indices = memGetInt(source + 4);
				source += 8;
				palette[0] = rgb565(c0);
				palette[1] = rgb565(c1);
				if (!dxt1 || c0 > c1) {
					palette[2] = mix(palette[0], palette[1], 2, 1);
					palette[3] = mix(palette[0], palette[1], 1, 2);
				} else {
					palette[2] = mix(palette[0], palette[1], 1, 1);
					palette[3] = internalFormat == 0x83F1 ? 0 : 0xFF000000;
				}
				for (int i = 0; i < 16; i++) {
					int x = bx + (i & 3);
					int y = by + (i >> 2);
					if (x >= width || y >= height) continue;
					int color = palette[indices >>> 2 * i & 3];
					if (internalFormat == 0x83F2) color = color & 0xFFFFFF | (int) (alphaBits >>> 4 * i & 15) * 17 << 24;
					else if (internalFormat == 0x83F3) color = color & 0xFFFFFF | alphas[(int) (alphaBits >>> 3 * i & 7)] << 24;
					memPutInt(target + 4L * (y * (long) width + x), color);
				}
			}
		}
	}

	private static int rgb565(int c) {
		int r = c >> 11;
		int g = c >> 5 & 63;
		int b = c & 31;
		return 0xFF000000 | (b << 3 | b >> 2) << 16 | (g << 2 | g >> 4) << 8 | r << 3 | r >> 2;
	}

	private static int mix(int a, int b, int weightA, int weightB) {
		int result = 0xFF000000;
		for (int shift = 0; shift < 24; shift += 8) {
			result |= ((a >> shift & 255) * weightA + (b >> shift & 255) * weightB) / (weightA + weightB) << shift;
		}
		return result;
	}
}
